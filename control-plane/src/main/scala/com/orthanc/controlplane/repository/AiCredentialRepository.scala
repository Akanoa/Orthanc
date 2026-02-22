package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.AiCredentialEntity
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

/** Raw DB row including the encrypted API key. */
final case class AiCredentialRow(
    entity: AiCredentialEntity,
    encryptedApiKey: Option[Array[Byte]]
)

class AiCredentialRepository:

  def insert(
      projectId: UUID,
      label: String,
      providerType: String,
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]],
      updatedBy: UUID
  )(implicit session: DBSession): AiCredentialEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_ai_credentials
          (id, project_id, label, provider_type, endpoint_url,
           encrypted_api_key, updated_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            $label,
            $providerType,
            $endpointUrl,
            $encryptedApiKey,
            ${updatedBy.toString}::uuid
          )"""
      .update
      .apply()

    AiCredentialEntity(
      id = id,
      projectId = projectId,
      label = label,
      providerType = providerType,
      endpointUrl = endpointUrl,
      updatedBy = updatedBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findByProjectId(projectId: UUID)(implicit session: DBSession): List[AiCredentialRow] =
    sql"""SELECT id, project_id, label, provider_type, endpoint_url,
                 encrypted_api_key, updated_by, created_at, updated_at
          FROM project_ai_credentials
          WHERE project_id = ${projectId.toString}::uuid
          ORDER BY created_at"""
      .map(toRow)
      .list
      .apply()

  def findById(id: UUID)(implicit session: DBSession): Option[AiCredentialRow] =
    sql"""SELECT id, project_id, label, provider_type, endpoint_url,
                 encrypted_api_key, updated_by, created_at, updated_at
          FROM project_ai_credentials
          WHERE id = ${id.toString}::uuid"""
      .map(toRow)
      .single
      .apply()

  def findByProjectIdAndLabel(projectId: UUID, label: String)(implicit session: DBSession): Option[AiCredentialRow] =
    sql"""SELECT id, project_id, label, provider_type, endpoint_url,
                 encrypted_api_key, updated_by, created_at, updated_at
          FROM project_ai_credentials
          WHERE project_id = ${projectId.toString}::uuid AND label = $label"""
      .map(toRow)
      .single
      .apply()

  def update(
      id: UUID,
      label: String,
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]],
      updatedBy: UUID
  )(implicit session: DBSession): Int =
    sql"""UPDATE project_ai_credentials
          SET label = $label,
              endpoint_url = $endpointUrl,
              encrypted_api_key = $encryptedApiKey,
              updated_by = ${updatedBy.toString}::uuid,
              updated_at = now()
          WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  def delete(id: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_ai_credentials WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  /** Count how many providers reference this credential. */
  def countProvidersByCredentialId(credentialId: UUID)(implicit session: DBSession): Int =
    sql"""SELECT COUNT(*) AS cnt FROM project_ai_providers
          WHERE credential_id = ${credentialId.toString}::uuid"""
      .map(rs => rs.int("cnt"))
      .single
      .apply()
      .getOrElse(0)

  /** Find provider labels that reference this credential (for deletion error messages). */
  def findProviderLabelsByCredentialId(credentialId: UUID)(implicit session: DBSession): List[String] =
    sql"""SELECT label FROM project_ai_providers
          WHERE credential_id = ${credentialId.toString}::uuid
          ORDER BY label"""
      .map(rs => rs.string("label"))
      .list
      .apply()

  private def toRow(rs: WrappedResultSet): AiCredentialRow =
    AiCredentialRow(
      entity = AiCredentialEntity(
        id = UUID.fromString(rs.string("id")),
        projectId = UUID.fromString(rs.string("project_id")),
        label = rs.string("label"),
        providerType = rs.string("provider_type"),
        endpointUrl = rs.string("endpoint_url"),
        updatedBy = UUID.fromString(rs.string("updated_by")),
        createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
        updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
      ),
      encryptedApiKey = rs.bytesOpt("encrypted_api_key")
    )
