package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AuditAction,
  ProjectRepositoryEntity,
  ProjectRepositoryResponse,
  ResourceType,
  TestConnectionResponse
}
import com.orthanc.controlplane.repository.{
  AuditRepository,
  EncryptedCredentials,
  ProjectRepositoryRepository,
  ProjectRepositoryRow
}
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.syntax.*
import scalikejdbc.*

import java.io.{BufferedReader, File, InputStreamReader}
import java.security.MessageDigest
import java.util.UUID
import scala.util.{Try, Using}

/** Decrypted credential payload for agent delivery. */
final case class DecryptedProjectRepository(
    label: String,
    repositoryUrl: String,
    credentialType: String,
    username: Option[String] = None,
    token: Option[String] = None,
    privateKey: Option[String] = None,
    passphrase: Option[String] = None
)

class ProjectRepositoryService(
    projectRepositoryRepository: ProjectRepositoryRepository,
    projectRepository: com.orthanc.controlplane.repository.ProjectRepository,
    encryptionService: EncryptionService,
    auditRepository: AuditRepository
) extends LazyLogging:

  private val HttpsUrlPattern = "^https://".r
  private val SshUrlPattern = "^git@[^:]+:.+".r

  def addRepository(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: String,
      repositoryUrl: String,
      credentialType: String,
      username: Option[String],
      token: Option[String],
      privateKey: Option[String],
      passphrase: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, ProjectRepositoryResponse] =
    for
      _ <- validateUrl(repositoryUrl)
      _ <- validateCredentialFields(credentialType, username, token, privateKey)
      _ <- validateLabel(label)
      result <- DB.localTx { implicit session =>
        // Check project exists and is owned by this user (or user has ManageAnyProject)
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            // Check duplicate label
            projectRepositoryRepository.findByProjectIdAndLabel(projectId, label) match
              case Some(_) => Left(s"Repository with label '$label' already exists in this project")
              case None =>
                val credentials = encryptCredentials(credentialType, username, token, privateKey, passphrase)
                val entity = projectRepositoryRepository.insert(
                  projectId, label, repositoryUrl, credentialType, credentials, accountId
                )
                auditRepository.insert(
                  accountId, Some(tenantId),
                  AuditAction.ProjectUpdated.value,
                  ResourceType.Project.value,
                  projectId,
                  Some(Json.obj("action" -> "repository_added".asJson, "label" -> label.asJson).noSpaces)
                )
                Right(toResponse(entity, credentialType, username, privateKey))
      }
    yield result

  def listRepositories(
      projectId: UUID,
      tenantId: UUID
  ): Either[String, List[ProjectRepositoryResponse]] =
    DB.readOnly { implicit session =>
      // Verify project exists in this tenant
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId => Left("Project not found")
        case Some(_) =>
          val rows = projectRepositoryRepository.findByProjectId(projectId)
          Right(rows.map(rowToResponse))
    }

  def updateRepository(
      accountId: UUID,
      projectId: UUID,
      repositoryId: UUID,
      tenantId: UUID,
      label: String,
      repositoryUrl: String,
      credentialType: String,
      username: Option[String],
      token: Option[String],
      privateKey: Option[String],
      passphrase: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, ProjectRepositoryResponse] =
    for
      _ <- validateUrl(repositoryUrl)
      _ <- validateCredentialFields(credentialType, username, token, privateKey, isUpdate = true)
      _ <- validateLabel(label)
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            projectRepositoryRepository.findById(repositoryId) match
              case None => Left("Repository not found")
              case Some(row) if row.entity.projectId != projectId => Left("Repository not found")
              case Some(row) =>
                // Check label uniqueness (allow keeping same label on same repo)
                projectRepositoryRepository.findByProjectIdAndLabel(projectId, label) match
                  case Some(existing) if existing.entity.id != repositoryId =>
                    Left(s"Repository with label '$label' already exists in this project")
                  case _ =>
                    val newCredentials = encryptCredentials(credentialType, username, token, privateKey, passphrase)
                    // Merge: keep existing encrypted credentials when new ones are not provided
                    val credentials = mergeCredentials(newCredentials, row, credentialType)
                    projectRepositoryRepository.update(
                      repositoryId, label, repositoryUrl, credentialType, credentials, accountId
                    )
                    auditRepository.insert(
                      accountId, Some(tenantId),
                      AuditAction.ProjectUpdated.value,
                      ResourceType.Project.value,
                      projectId,
                      Some(Json.obj("action" -> "repository_updated".asJson, "label" -> label.asJson, "repository_id" -> repositoryId.toString.asJson).noSpaces)
                    )
                    // Re-read to get updated timestamps
                    projectRepositoryRepository.findById(repositoryId) match
                      case Some(updated) => Right(rowToResponse(updated))
                      case None => Left("Repository not found after update")
      }
    yield result

  def removeRepository(
      accountId: UUID,
      projectId: UUID,
      repositoryId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
        case Left(err) => Left(err)
        case Right(_) =>
          projectRepositoryRepository.findById(repositoryId) match
            case None => Left("Repository not found")
            case Some(row) if row.entity.projectId != projectId => Left("Repository not found")
            case Some(row) =>
              projectRepositoryRepository.delete(repositoryId)
              auditRepository.insert(
                accountId, Some(tenantId),
                AuditAction.ProjectUpdated.value,
                ResourceType.Project.value,
                projectId,
                Some(Json.obj("action" -> "repository_removed".asJson, "label" -> row.entity.label.asJson, "repository_id" -> repositoryId.toString.asJson).noSpaces)
              )
              Right(())
    }

  def testConnection(
      accountId: UUID,
      projectId: UUID,
      repositoryId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, TestConnectionResponse] =
    DB.readOnly { implicit session =>
      checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
        case Left(err) => Left(err)
        case Right(_) =>
          projectRepositoryRepository.findById(repositoryId) match
            case None => Left("Repository not found")
            case Some(row) if row.entity.projectId != projectId => Left("Repository not found")
            case Some(row) =>
              val result = row.entity.credentialType match
                case "HTTPS" =>
                  val user = row.encryptedUsername.map(encryptionService.decryptString).getOrElse("")
                  val tok = row.encryptedToken.map(encryptionService.decryptString).getOrElse("")
                  testHttpsConnection(row.entity.repositoryUrl, user, tok)
                case "SSH" =>
                  // SSH test-connection is more complex (requires temp key file);
                  // for now, return a descriptive message
                  Right(TestConnectionResponse(false, "SSH connection testing is not yet supported"))
                case _ =>
                  Left("Unknown credential type")
              result
    }

  /** Get decrypted credentials for agent delivery (US2). */
  def getDecryptedCredentials(projectId: UUID): List[DecryptedProjectRepository] =
    DB.readOnly { implicit session =>
      // Only deliver credentials for ACTIVE projects
      projectRepository.findById(projectId) match
        case Some(project) if project.status == "ACTIVE" =>
          val rows = projectRepositoryRepository.findByProjectId(projectId)
          rows.map { row =>
            row.entity.credentialType match
              case "HTTPS" =>
                DecryptedProjectRepository(
                  label = row.entity.label,
                  repositoryUrl = row.entity.repositoryUrl,
                  credentialType = "HTTPS",
                  username = row.encryptedUsername.map(encryptionService.decryptString),
                  token = row.encryptedToken.map(encryptionService.decryptString)
                )
              case "SSH" =>
                DecryptedProjectRepository(
                  label = row.entity.label,
                  repositoryUrl = row.entity.repositoryUrl,
                  credentialType = "SSH",
                  privateKey = row.encryptedPrivateKey.map(encryptionService.decryptString),
                  passphrase = row.encryptedPassphrase.map(encryptionService.decryptString)
                )
              case other =>
                DecryptedProjectRepository(
                  label = row.entity.label,
                  repositoryUrl = row.entity.repositoryUrl,
                  credentialType = other
                )
          }
        case _ => List.empty
    }

  // --- Private helpers ---

  private def validateUrl(url: String): Either[String, Unit] =
    if url.isBlank then Left("Repository URL must not be empty")
    else if HttpsUrlPattern.findFirstIn(url).isDefined then Right(())
    else if SshUrlPattern.findFirstIn(url).isDefined then Right(())
    else Left("Repository URL must be an HTTPS URL (https://...) or SSH URL (git@host:path)")

  private def validateCredentialFields(
      credentialType: String,
      username: Option[String],
      token: Option[String],
      privateKey: Option[String],
      isUpdate: Boolean = false
  ): Either[String, Unit] =
    credentialType match
      case "HTTPS" =>
        if username.forall(_.isBlank) then Left("Username is required for HTTPS credentials")
        else if !isUpdate && token.forall(_.isBlank) then Left("Token is required for HTTPS credentials")
        else Right(())
      case "SSH" =>
        if !isUpdate && privateKey.forall(_.isBlank) then Left("Private key is required for SSH credentials")
        else Right(())
      case _ => Left("Credential type must be 'HTTPS' or 'SSH'")

  private def validateLabel(label: String): Either[String, Unit] =
    if label.isBlank then Left("Label must not be empty")
    else if label.length > 100 then Left("Label must be at most 100 characters")
    else Right(())

  private def checkProjectOwnership(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  )(implicit session: DBSession): Either[String, Unit] =
    projectRepository.findById(projectId) match
      case None => Left("Project not found")
      case Some(project) if project.tenantId != tenantId => Left("Project not found")
      case Some(project) =>
        if project.ownerId == accountId || hasManageAnyProject then Right(())
        else Left("Only the project owner or Admin/Owner can manage repositories")

  private def encryptCredentials(
      credentialType: String,
      username: Option[String],
      token: Option[String],
      privateKey: Option[String],
      passphrase: Option[String]
  ): EncryptedCredentials =
    credentialType match
      case "HTTPS" =>
        EncryptedCredentials(
          encryptedUsername = username.filter(_.nonEmpty).map(encryptionService.encryptString),
          encryptedToken = token.filter(_.nonEmpty).map(encryptionService.encryptString)
        )
      case "SSH" =>
        EncryptedCredentials(
          encryptedPrivateKey = privateKey.filter(_.nonEmpty).map(encryptionService.encryptString),
          encryptedPassphrase = passphrase.filter(_.nonEmpty).map(encryptionService.encryptString)
        )
      case _ => EncryptedCredentials()

  /** Merge new encrypted credentials with existing ones from the database row.
    * If a new credential field is None (not provided), keep the existing encrypted value. */
  private def mergeCredentials(
      newCreds: EncryptedCredentials,
      existingRow: ProjectRepositoryRow,
      credentialType: String
  ): EncryptedCredentials =
    credentialType match
      case "HTTPS" =>
        EncryptedCredentials(
          encryptedUsername = newCreds.encryptedUsername.orElse(existingRow.encryptedUsername),
          encryptedToken = newCreds.encryptedToken.orElse(existingRow.encryptedToken)
        )
      case "SSH" =>
        EncryptedCredentials(
          encryptedPrivateKey = newCreds.encryptedPrivateKey.orElse(existingRow.encryptedPrivateKey),
          encryptedPassphrase = newCreds.encryptedPassphrase.orElse(existingRow.encryptedPassphrase)
        )
      case _ => newCreds

  private def toResponse(
      entity: ProjectRepositoryEntity,
      credentialType: String,
      username: Option[String],
      privateKey: Option[String]
  ): ProjectRepositoryResponse =
    ProjectRepositoryResponse(
      id = entity.id,
      project_id = entity.projectId,
      label = entity.label,
      repository_url = entity.repositoryUrl,
      credential_type = credentialType,
      username = if credentialType == "HTTPS" then username else None,
      ssh_key_fingerprint = if credentialType == "SSH" then privateKey.map(computeSshFingerprint) else None,
      created_at = entity.createdAt,
      updated_at = entity.updatedAt
    )

  private def rowToResponse(row: ProjectRepositoryRow): ProjectRepositoryResponse =
    val username = row.entity.credentialType match
      case "HTTPS" => row.encryptedUsername.map(encryptionService.decryptString)
      case _ => None
    val fingerprint = row.entity.credentialType match
      case "SSH" => row.encryptedPrivateKey.map(d => computeSshFingerprint(encryptionService.decryptString(d)))
      case _ => None
    ProjectRepositoryResponse(
      id = row.entity.id,
      project_id = row.entity.projectId,
      label = row.entity.label,
      repository_url = row.entity.repositoryUrl,
      credential_type = row.entity.credentialType,
      username = username,
      ssh_key_fingerprint = fingerprint,
      created_at = row.entity.createdAt,
      updated_at = row.entity.updatedAt
    )

  private def computeSshFingerprint(pemKey: String): String =
    // Compute a simple SHA-256 hash of the key content for display purposes
    val digest = MessageDigest.getInstance("SHA-256")
    val hash = digest.digest(pemKey.getBytes("UTF-8"))
    val encoded = java.util.Base64.getEncoder.encodeToString(hash)
    s"SHA256:$encoded"

  private def testHttpsConnection(url: String, username: String, token: String): Either[String, TestConnectionResponse] =
    Try {
      // Build authenticated URL for git ls-remote
      val authUrl = url.replaceFirst("https://", s"https://$username:$token@")
      val processBuilder = new ProcessBuilder("git", "ls-remote", "--exit-code", authUrl)
      processBuilder.redirectErrorStream(true)
      processBuilder.environment().put("GIT_TERMINAL_PROMPT", "0")
      val process = processBuilder.start()
      val exitCode = process.waitFor()
      if exitCode == 0 then
        TestConnectionResponse(true, "Successfully connected to remote repository")
      else
        val errorOutput = Using.resource(new BufferedReader(new InputStreamReader(process.getInputStream))) { reader =>
          val sb = new StringBuilder
          var line = reader.readLine()
          while line != null do
            sb.append(line).append("\n")
            line = reader.readLine()
          sb.toString().trim
        }
        TestConnectionResponse(false, s"Connection failed (exit code $exitCode): $errorOutput")
    }.toEither.left.map(e => s"Connection test error: ${e.getMessage}")
