package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AiCredentialEntity,
  AiCredentialResponse,
  AiProviderListModelsResponse,
  AuditAction,
  ResourceType
}
import com.orthanc.controlplane.repository.{
  AiCredentialRepository,
  AiCredentialRow,
  AuditRepository
}
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.syntax.*
import scalikejdbc.*

import java.util.UUID

class AiCredentialService(
    aiCredentialRepository: AiCredentialRepository,
    projectRepository: com.orthanc.controlplane.repository.ProjectRepository,
    encryptionService: EncryptionService,
    aiModelQuery: AiModelQuery,
    auditRepository: AuditRepository
) extends LazyLogging:

  private val UrlPattern = "^https?://".r

  private def validateLabel(label: String): Either[String, Unit] =
    if label.trim.isEmpty then Left("Label must not be empty")
    else if label.length > 100 then Left("Label must be 100 characters or fewer")
    else Right(())

  private def validateUrl(url: String): Either[String, Unit] =
    if url.trim.isEmpty then Left("Endpoint URL must not be empty")
    else if UrlPattern.findFirstIn(url).isEmpty then Left("Endpoint URL must start with http:// or https://")
    else Right(())

  private def rowToResponse(row: AiCredentialRow, providerCount: Int): AiCredentialResponse =
    AiCredentialResponse(
      id = row.entity.id,
      project_id = row.entity.projectId,
      label = row.entity.label,
      provider_type = row.entity.providerType,
      endpoint_url = row.entity.endpointUrl,
      has_api_key = row.encryptedApiKey.isDefined,
      provider_count = providerCount,
      created_at = row.entity.createdAt,
      updated_at = row.entity.updatedAt
    )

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
        if hasManageAnyProject || project.ownerId == accountId then Right(())
        else Left("Not authorized: project owner or ManageAnyProject permission required")

  // --- CRUD operations ---

  def addCredential(
      accountId: UUID,
      projectId: UUID,
      tenantId: UUID,
      label: String,
      providerType: String,
      endpointUrl: String,
      apiKey: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, AiCredentialResponse] =
    for
      _ <- validateLabel(label)
      _ <- validateUrl(endpointUrl)
      _ <- if providerType.trim.isEmpty then Left("Provider type must not be empty") else Right(())
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            aiCredentialRepository.findByProjectIdAndLabel(projectId, label) match
              case Some(_) => Left(s"AI credential with label '$label' already exists in this project")
              case None =>
                val encryptedKey = apiKey.filter(_.nonEmpty).map(k => encryptionService.encryptString(k))
                val entity = aiCredentialRepository.insert(
                  projectId, label, providerType.trim, endpointUrl.trim,
                  encryptedKey, accountId
                )
                auditRepository.insert(
                  accountId, Some(tenantId),
                  AuditAction.ProjectUpdated.value,
                  ResourceType.Project.value,
                  projectId,
                  Some(Json.obj("action" -> "ai_credential_added".asJson, "label" -> label.asJson).noSpaces)
                )
                Right(AiCredentialResponse(
                  id = entity.id,
                  project_id = entity.projectId,
                  label = entity.label,
                  provider_type = entity.providerType,
                  endpoint_url = entity.endpointUrl,
                  has_api_key = encryptedKey.isDefined,
                  provider_count = 0,
                  created_at = entity.createdAt,
                  updated_at = entity.updatedAt
                ))
      }
    yield result

  def listCredentials(
      projectId: UUID,
      tenantId: UUID
  ): Either[String, List[AiCredentialResponse]] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId => Left("Project not found")
        case Some(_) =>
          val rows = aiCredentialRepository.findByProjectId(projectId)
          Right(rows.map { row =>
            val count = aiCredentialRepository.countProvidersByCredentialId(row.entity.id)
            rowToResponse(row, count)
          })
    }

  def updateCredential(
      accountId: UUID,
      projectId: UUID,
      credentialId: UUID,
      tenantId: UUID,
      label: Option[String],
      endpointUrl: Option[String],
      apiKey: Option[String],
      hasManageAnyProject: Boolean
  ): Either[String, AiCredentialResponse] =
    for
      _ <- label.map(validateLabel).getOrElse(Right(()))
      _ <- endpointUrl.map(validateUrl).getOrElse(Right(()))
      result <- DB.localTx { implicit session =>
        checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
          case Left(err) => Left(err)
          case Right(_) =>
            aiCredentialRepository.findById(credentialId) match
              case None => Left("AI credential not found")
              case Some(row) if row.entity.projectId != projectId => Left("AI credential not found")
              case Some(row) =>
                val newLabel = label.getOrElse(row.entity.label)
                // Check label uniqueness if changed
                val labelCheck =
                  if newLabel != row.entity.label then
                    aiCredentialRepository.findByProjectIdAndLabel(projectId, newLabel) match
                      case Some(_) => Left(s"AI credential with label '$newLabel' already exists in this project")
                      case None => Right(())
                  else Right(())

                labelCheck match
                  case Left(err) => Left(err)
                  case Right(_) =>
                    val newUrl = endpointUrl.getOrElse(row.entity.endpointUrl)
                    // Merge API key: None = keep existing, Some("") = clear, Some(value) = encrypt new
                    val newEncryptedKey = apiKey match
                      case None => row.encryptedApiKey
                      case Some("") => None
                      case Some(key) => Some(encryptionService.encryptString(key))

                    aiCredentialRepository.update(
                      credentialId, newLabel, newUrl.trim, newEncryptedKey, accountId
                    )

                    auditRepository.insert(
                      accountId, Some(tenantId),
                      AuditAction.ProjectUpdated.value,
                      ResourceType.Project.value,
                      projectId,
                      Some(Json.obj(
                        "action" -> "ai_credential_updated".asJson,
                        "label" -> newLabel.asJson,
                        "credential_id" -> credentialId.toString.asJson
                      ).noSpaces)
                    )

                    val updated = aiCredentialRepository.findById(credentialId)
                    val count = aiCredentialRepository.countProvidersByCredentialId(credentialId)
                    updated match
                      case Some(r) => Right(rowToResponse(r, count))
                      case None => Right(rowToResponse(row, count))
      }
    yield result

  def deleteCredential(
      accountId: UUID,
      projectId: UUID,
      credentialId: UUID,
      tenantId: UUID,
      hasManageAnyProject: Boolean
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      checkProjectOwnership(accountId, projectId, tenantId, hasManageAnyProject) match
        case Left(err) => Left(err)
        case Right(_) =>
          aiCredentialRepository.findById(credentialId) match
            case None => Left("AI credential not found")
            case Some(row) if row.entity.projectId != projectId => Left("AI credential not found")
            case Some(row) =>
              val linkedProviders = aiCredentialRepository.findProviderLabelsByCredentialId(credentialId)
              if linkedProviders.nonEmpty then
                Left(s"Cannot delete credential '${row.entity.label}': still referenced by providers: ${linkedProviders.mkString(", ")}")
              else
                aiCredentialRepository.delete(credentialId)
                auditRepository.insert(
                  accountId, Some(tenantId),
                  AuditAction.ProjectUpdated.value,
                  ResourceType.Project.value,
                  projectId,
                  Some(Json.obj(
                    "action" -> "ai_credential_removed".asJson,
                    "label" -> row.entity.label.asJson,
                    "credential_id" -> credentialId.toString.asJson
                  ).noSpaces)
                )
                Right(())
    }

  def listModels(
      projectId: UUID,
      credentialId: UUID,
      tenantId: UUID
  ): Either[String, AiProviderListModelsResponse] =
    DB.readOnly { implicit session =>
      projectRepository.findById(projectId) match
        case None => Left("Project not found")
        case Some(project) if project.tenantId != tenantId => Left("Project not found")
        case Some(_) =>
          aiCredentialRepository.findById(credentialId) match
            case None => Left("AI credential not found")
            case Some(row) if row.entity.projectId != projectId => Left("AI credential not found")
            case Some(row) =>
              val (_, _, models) =
                aiModelQuery.queryProviderModels(row.entity.endpointUrl, row.encryptedApiKey, row.entity.providerType)
              Right(AiProviderListModelsResponse(models = models))
    }
