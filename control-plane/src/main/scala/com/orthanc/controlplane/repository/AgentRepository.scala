package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.AgentEntity
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class AgentRepository:

  def insert(
      projectId: UUID,
      roleId: UUID,
      providerId: UUID,
      personaName: String,
      createdBy: UUID
  )(implicit session: DBSession): AgentEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO project_agents
          (id, project_id, role_id, provider_id, persona_name, created_by)
          VALUES (
            ${id.toString}::uuid,
            ${projectId.toString}::uuid,
            ${roleId.toString}::uuid,
            ${providerId.toString}::uuid,
            $personaName,
            ${createdBy.toString}::uuid
          )"""
      .update
      .apply()

    AgentEntity(
      id = id,
      projectId = projectId,
      roleId = roleId,
      providerId = providerId,
      personaName = personaName,
      createdBy = createdBy,
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )

  def findByProjectId(projectId: UUID)(implicit session: DBSession): List[AgentEntity] =
    sql"""SELECT id, project_id, role_id, provider_id, persona_name, created_by, created_at, updated_at
          FROM project_agents
          WHERE project_id = ${projectId.toString}::uuid
          ORDER BY persona_name"""
      .map(toEntity)
      .list
      .apply()

  def findById(id: UUID)(implicit session: DBSession): Option[AgentEntity] =
    sql"""SELECT id, project_id, role_id, provider_id, persona_name, created_by, created_at, updated_at
          FROM project_agents
          WHERE id = ${id.toString}::uuid"""
      .map(toEntity)
      .single
      .apply()

  def findByProjectIdAndPersonaName(projectId: UUID, personaName: String)(implicit session: DBSession): Option[AgentEntity] =
    sql"""SELECT id, project_id, role_id, provider_id, persona_name, created_by, created_at, updated_at
          FROM project_agents
          WHERE project_id = ${projectId.toString}::uuid AND persona_name = $personaName"""
      .map(toEntity)
      .single
      .apply()

  def findByRoleId(roleId: UUID)(implicit session: DBSession): List[AgentEntity] =
    sql"""SELECT id, project_id, role_id, provider_id, persona_name, created_by, created_at, updated_at
          FROM project_agents
          WHERE role_id = ${roleId.toString}::uuid
          ORDER BY persona_name"""
      .map(toEntity)
      .list
      .apply()

  def findByProviderId(providerId: UUID)(implicit session: DBSession): List[AgentEntity] =
    sql"""SELECT id, project_id, role_id, provider_id, persona_name, created_by, created_at, updated_at
          FROM project_agents
          WHERE provider_id = ${providerId.toString}::uuid
          ORDER BY persona_name"""
      .map(toEntity)
      .list
      .apply()

  def update(id: UUID, personaName: String, providerId: Option[UUID] = None)(implicit session: DBSession): Int =
    providerId match
      case Some(pid) =>
        sql"""UPDATE project_agents
              SET persona_name = $personaName,
                  provider_id = ${pid.toString}::uuid,
                  updated_at = now()
              WHERE id = ${id.toString}::uuid"""
          .update
          .apply()
      case None =>
        sql"""UPDATE project_agents
              SET persona_name = $personaName,
                  updated_at = now()
              WHERE id = ${id.toString}::uuid"""
          .update
          .apply()

  def delete(id: UUID)(implicit session: DBSession): Int =
    sql"""DELETE FROM project_agents WHERE id = ${id.toString}::uuid"""
      .update
      .apply()

  private def toEntity(rs: WrappedResultSet): AgentEntity =
    AgentEntity(
      id = UUID.fromString(rs.string("id")),
      projectId = UUID.fromString(rs.string("project_id")),
      roleId = UUID.fromString(rs.string("role_id")),
      providerId = UUID.fromString(rs.string("provider_id")),
      personaName = rs.string("persona_name"),
      createdBy = UUID.fromString(rs.string("created_by")),
      createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now()),
      updatedAt = rs.timestampOpt("updated_at").map(_.toInstant).getOrElse(Instant.now())
    )
