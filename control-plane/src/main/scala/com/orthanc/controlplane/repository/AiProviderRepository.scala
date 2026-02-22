package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.{AiProviderEntity, AiProviderWithCredential}
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class AiProviderRepository:

  def insert(
      projectId: UUID,
      label: String,
      credentialId: UUID,
      defaultModel: Option[String],
      updatedBy: UUID
  )(implicit session: DBSession): AiProviderEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_ai_providers
          (id, project_id, label, credential_id, default_model, updated_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            $label,
            ${credentialId.toString}::uuid,
            $defaultModel,
            ${updatedBy.toString}::uuid
          )"""
      .update
      .apply()

    AiProviderEntity(
      id = id,
      projectId = projectId,
      label = label,
      credentialId = credentialId,
      defaultModel = defaultModel,
      updatedBy = updatedBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findByProjectId(projectId: UUID)(implicit session: DBSession): List[AiProviderWithCredential] =
    sql"""SELECT p.id, p.project_id, p.label, p.credential_id, p.default_model,
                 p.updated_by, p.created_at, p.updated_at,
                 c.label AS credential_label, c.provider_type, c.endpoint_url,
                 c.encrypted_api_key IS NOT NULL AS has_api_key
          FROM project_ai_providers p
          JOIN project_ai_credentials c ON p.credential_id = c.id
          WHERE p.project_id = ${projectId.toString}::uuid
          ORDER BY p.created_at"""
      .map(toProviderWithCredential)
      .list
      .apply()

  def findById(id: UUID)(implicit session: DBSession): Option[AiProviderWithCredential] =
    sql"""SELECT p.id, p.project_id, p.label, p.credential_id, p.default_model,
                 p.updated_by, p.created_at, p.updated_at,
                 c.label AS credential_label, c.provider_type, c.endpoint_url,
                 c.encrypted_api_key IS NOT NULL AS has_api_key
          FROM project_ai_providers p
          JOIN project_ai_credentials c ON p.credential_id = c.id
          WHERE p.id = ${id.toString}::uuid"""
      .map(toProviderWithCredential)
      .single
      .apply()

  def findByProjectIdAndLabel(projectId: UUID, label: String)(implicit session: DBSession): Option[AiProviderEntity] =
    sql"""SELECT id, project_id, label, credential_id, default_model,
                 updated_by, created_at, updated_at
          FROM project_ai_providers
          WHERE project_id = ${projectId.toString}::uuid AND label = $label"""
      .map(toEntity)
      .single
      .apply()

  def findByCredentialId(credentialId: UUID)(implicit session: DBSession): List[AiProviderEntity] =
    sql"""SELECT id, project_id, label, credential_id, default_model,
                 updated_by, created_at, updated_at
          FROM project_ai_providers
          WHERE credential_id = ${credentialId.toString}::uuid"""
      .map(toEntity)
      .list
      .apply()

  def update(
      id: UUID,
      label: String,
      credentialId: UUID,
      defaultModel: Option[String],
      updatedBy: UUID
  )(implicit session: DBSession): Int =
    sql"""UPDATE project_ai_providers
          SET label = $label,
              credential_id = ${credentialId.toString}::uuid,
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

  private def toEntity(rs: WrappedResultSet): AiProviderEntity =
    AiProviderEntity(
      id = UUID.fromString(rs.string("id")),
      projectId = UUID.fromString(rs.string("project_id")),
      label = rs.string("label"),
      credentialId = UUID.fromString(rs.string("credential_id")),
      defaultModel = rs.stringOpt("default_model"),
      updatedBy = UUID.fromString(rs.string("updated_by")),
      createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
      updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
    )

  private def toProviderWithCredential(rs: WrappedResultSet): AiProviderWithCredential =
    AiProviderWithCredential(
      provider = toEntity(rs),
      credentialLabel = rs.string("credential_label"),
      providerType = rs.string("provider_type"),
      endpointUrl = rs.string("endpoint_url"),
      hasApiKey = rs.boolean("has_api_key")
    )
