package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.ConversationEntity
import scalikejdbc.*
import java.time.Instant
import java.util.UUID

class ConversationRepository:

  def findByProjectAndAgent(projectId: UUID, agentId: UUID)(implicit session: DBSession): Option[ConversationEntity] =
    sql"""SELECT id, project_id, agent_id, created_by, created_at, updated_at
          FROM project_conversations
          WHERE project_id = ${projectId.toString}::uuid
            AND agent_id = ${agentId.toString}::uuid"""
      .map(toEntity)
      .single
      .apply()

  def insert(projectId: UUID, agentId: UUID, createdBy: UUID)(implicit session: DBSession): ConversationEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_conversations (id, project_id, agent_id, created_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            ${agentId.toString}::uuid,
            ${createdBy.toString}::uuid
          )"""
      .update
      .apply()

    ConversationEntity(
      id = id,
      projectId = projectId,
      agentId = agentId,
      createdBy = createdBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findOrCreate(projectId: UUID, agentId: UUID, createdBy: UUID)(implicit session: DBSession): ConversationEntity =
    // INSERT ON CONFLICT DO NOTHING then SELECT ensures idempotency
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_conversations (id, project_id, agent_id, created_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            ${agentId.toString}::uuid,
            ${createdBy.toString}::uuid
          )
          ON CONFLICT (project_id, agent_id) DO NOTHING"""
      .update
      .apply()

    // Always SELECT to get the actual row (may be newly inserted or pre-existing)
    findByProjectAndAgent(projectId, agentId).get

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
      agentId = UUID.fromString(rs.string("agent_id")),
      createdBy = UUID.fromString(rs.string("created_by")),
      createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
      updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
    )

object ConversationRepository:
  def apply(): ConversationRepository = new ConversationRepository
