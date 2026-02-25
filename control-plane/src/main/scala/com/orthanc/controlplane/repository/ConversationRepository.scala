package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.ConversationEntity
import scalikejdbc.*
import java.time.Instant
import java.util.UUID

class ConversationRepository:

  def findByProjectAndRole(projectId: UUID, roleId: UUID)(implicit session: DBSession): Option[ConversationEntity] =
    sql"""SELECT id, project_id, role_id, created_by, created_at, updated_at
          FROM project_conversations
          WHERE project_id = ${projectId.toString}::uuid
            AND role_id = ${roleId.toString}::uuid"""
      .map(toEntity)
      .single
      .apply()

  def insert(projectId: UUID, roleId: UUID, createdBy: UUID)(implicit session: DBSession): ConversationEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_conversations (id, project_id, role_id, created_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            ${roleId.toString}::uuid,
            ${createdBy.toString}::uuid
          )"""
      .update
      .apply()

    ConversationEntity(
      id = id,
      projectId = projectId,
      roleId = roleId,
      createdBy = createdBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findOrCreate(projectId: UUID, roleId: UUID, createdBy: UUID)(implicit session: DBSession): ConversationEntity =
    // INSERT ON CONFLICT DO NOTHING then SELECT ensures idempotency
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_conversations (id, project_id, role_id, created_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            ${roleId.toString}::uuid,
            ${createdBy.toString}::uuid
          )
          ON CONFLICT (project_id, role_id) DO NOTHING"""
      .update
      .apply()

    // Always SELECT to get the actual row (may be newly inserted or pre-existing)
    findByProjectAndRole(projectId, roleId).get

  def updateTimestamp(id: UUID)(implicit session: DBSession): Int =
    sql"""UPDATE project_conversations
          SET updated_at = now()
          WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  private def toEntity(rs: WrappedResultSet): ConversationEntity =
    ConversationEntity(
      id = UUID.fromString(rs.string("id")),
      projectId = UUID.fromString(rs.string("project_id")),
      roleId = UUID.fromString(rs.string("role_id")),
      createdBy = UUID.fromString(rs.string("created_by")),
      createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
      updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
    )

object ConversationRepository:
  def apply(): ConversationRepository = new ConversationRepository
