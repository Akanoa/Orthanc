package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.AiProviderEntity
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

/** Raw DB row including the encrypted API key. */
final case class AiProviderRow(
    entity: AiProviderEntity,
    encryptedApiKey: Option[Array[Byte]]
)

class AiProviderRepository:

  def insert(
      projectId: UUID,
      label: String,
      providerType: String,
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]],
      defaultModel: Option[String],
      updatedBy: UUID
  )(implicit session: DBSession): AiProviderEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_ai_providers
          (id, project_id, label, provider_type, endpoint_url,
           encrypted_api_key, default_model, updated_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            $label,
            $providerType,
            $endpointUrl,
            $encryptedApiKey,
            $defaultModel,
            ${updatedBy.toString}::uuid
          )"""
      .update
      .apply()

    AiProviderEntity(
      id = id,
      projectId = projectId,
      label = label,
      providerType = providerType,
      endpointUrl = endpointUrl,
      defaultModel = defaultModel,
      updatedBy = updatedBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findByProjectId(projectId: UUID)(implicit session: DBSession): List[AiProviderRow] =
    sql"""SELECT id, project_id, label, provider_type, endpoint_url,
                 encrypted_api_key, default_model, updated_by, created_at, updated_at
          FROM project_ai_providers
          WHERE project_id = ${projectId.toString}::uuid
          ORDER BY created_at"""
      .map(toRow)
      .list
      .apply()

  def findById(id: UUID)(implicit session: DBSession): Option[AiProviderRow] =
    sql"""SELECT id, project_id, label, provider_type, endpoint_url,
                 encrypted_api_key, default_model, updated_by, created_at, updated_at
          FROM project_ai_providers
          WHERE id = ${id.toString}::uuid"""
      .map(toRow)
      .single
      .apply()

  def findByProjectIdAndLabel(projectId: UUID, label: String)(implicit session: DBSession): Option[AiProviderRow] =
    sql"""SELECT id, project_id, label, provider_type, endpoint_url,
                 encrypted_api_key, default_model, updated_by, created_at, updated_at
          FROM project_ai_providers
          WHERE project_id = ${projectId.toString}::uuid AND label = $label"""
      .map(toRow)
      .single
      .apply()

  def update(
      id: UUID,
      label: String,
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]],
      defaultModel: Option[String],
      updatedBy: UUID
  )(implicit session: DBSession): Int =
    sql"""UPDATE project_ai_providers
          SET label = $label,
              endpoint_url = $endpointUrl,
              encrypted_api_key = $encryptedApiKey,
              default_model = $defaultModel,
              updated_by = ${updatedBy.toString}::uuid,
              updated_at = now()
          WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  def delete(id: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_ai_providers WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  private def toRow(rs: WrappedResultSet): AiProviderRow =
    AiProviderRow(
      entity = AiProviderEntity(
        id = UUID.fromString(rs.string("id")),
        projectId = UUID.fromString(rs.string("project_id")),
        label = rs.string("label"),
        providerType = rs.string("provider_type"),
        endpointUrl = rs.string("endpoint_url"),
        defaultModel = rs.stringOpt("default_model"),
        updatedBy = UUID.fromString(rs.string("updated_by")),
        createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
        updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
      ),
      encryptedApiKey = rs.bytesOpt("encrypted_api_key")
    )
