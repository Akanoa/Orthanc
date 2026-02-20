package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.ProjectRepositoryEntity
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

/** Encrypted credential fields stored alongside the repository entity. */
final case class EncryptedCredentials(
    encryptedUsername: Option[Array[Byte]] = None,
    encryptedToken: Option[Array[Byte]] = None,
    encryptedPrivateKey: Option[Array[Byte]] = None,
    encryptedPassphrase: Option[Array[Byte]] = None
)

/** Raw DB row including encrypted BYTEA columns. */
final case class ProjectRepositoryRow(
    entity: ProjectRepositoryEntity,
    encryptedUsername: Option[Array[Byte]],
    encryptedToken: Option[Array[Byte]],
    encryptedPrivateKey: Option[Array[Byte]],
    encryptedPassphrase: Option[Array[Byte]]
)

class ProjectRepositoryRepository:

  def insert(
      projectId: UUID,
      label: String,
      repositoryUrl: String,
      credentialType: String,
      credentials: EncryptedCredentials,
      updatedBy: UUID
  )(implicit session: DBSession): ProjectRepositoryEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_repositories
          (id, project_id, label, repository_url, credential_type,
           encrypted_username, encrypted_token, encrypted_private_key, encrypted_passphrase,
           updated_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            $label,
            $repositoryUrl,
            $credentialType,
            ${credentials.encryptedUsername},
            ${credentials.encryptedToken},
            ${credentials.encryptedPrivateKey},
            ${credentials.encryptedPassphrase},
            ${updatedBy.toString}::uuid
          )"""
      .update
      .apply()

    ProjectRepositoryEntity(
      id = id,
      projectId = projectId,
      label = label,
      repositoryUrl = repositoryUrl,
      credentialType = credentialType,
      updatedBy = updatedBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findByProjectId(projectId: UUID)(implicit session: DBSession): List[ProjectRepositoryRow] =
    sql"""SELECT id, project_id, label, repository_url, credential_type,
                 encrypted_username, encrypted_token, encrypted_private_key, encrypted_passphrase,
                 updated_by, created_at, updated_at
          FROM project_repositories
          WHERE project_id = ${projectId.toString}::uuid
          ORDER BY created_at"""
      .map(toRow)
      .list
      .apply()

  def findById(id: UUID)(implicit session: DBSession): Option[ProjectRepositoryRow] =
    sql"""SELECT id, project_id, label, repository_url, credential_type,
                 encrypted_username, encrypted_token, encrypted_private_key, encrypted_passphrase,
                 updated_by, created_at, updated_at
          FROM project_repositories
          WHERE id = ${id.toString}::uuid"""
      .map(toRow)
      .single
      .apply()

  def findByProjectIdAndLabel(projectId: UUID, label: String)(implicit session: DBSession): Option[ProjectRepositoryRow] =
    sql"""SELECT id, project_id, label, repository_url, credential_type,
                 encrypted_username, encrypted_token, encrypted_private_key, encrypted_passphrase,
                 updated_by, created_at, updated_at
          FROM project_repositories
          WHERE project_id = ${projectId.toString}::uuid AND label = $label"""
      .map(toRow)
      .single
      .apply()

  def update(
      id: UUID,
      label: String,
      repositoryUrl: String,
      credentialType: String,
      credentials: EncryptedCredentials,
      updatedBy: UUID
  )(implicit session: DBSession): Int =
    sql"""UPDATE project_repositories
          SET label = $label,
              repository_url = $repositoryUrl,
              credential_type = $credentialType,
              encrypted_username = ${credentials.encryptedUsername},
              encrypted_token = ${credentials.encryptedToken},
              encrypted_private_key = ${credentials.encryptedPrivateKey},
              encrypted_passphrase = ${credentials.encryptedPassphrase},
              updated_by = ${updatedBy.toString}::uuid,
              updated_at = now()
          WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  def delete(id: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_repositories WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  private def toRow(rs: WrappedResultSet): ProjectRepositoryRow =
    ProjectRepositoryRow(
      entity = ProjectRepositoryEntity(
        id = UUID.fromString(rs.string("id")),
        projectId = UUID.fromString(rs.string("project_id")),
        label = rs.string("label"),
        repositoryUrl = rs.string("repository_url"),
        credentialType = rs.string("credential_type"),
        updatedBy = UUID.fromString(rs.string("updated_by")),
        createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
        updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
      ),
      encryptedUsername = rs.bytesOpt("encrypted_username"),
      encryptedToken = rs.bytesOpt("encrypted_token"),
      encryptedPrivateKey = rs.bytesOpt("encrypted_private_key"),
      encryptedPassphrase = rs.bytesOpt("encrypted_passphrase")
    )
