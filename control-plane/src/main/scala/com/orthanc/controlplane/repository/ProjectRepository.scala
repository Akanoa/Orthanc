package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.Project
import scalikejdbc.*

import java.util.UUID

class ProjectRepository:

  def findById(id: UUID)(using DBSession): Option[Project] =
    sql"""SELECT id, tenant_id, name, owner_id, created_at, updated_at
          FROM projects WHERE id = ${id.toString}::uuid"""
      .map(toProject)
      .single
      .apply()

  def findByTenantId(tenantId: UUID)(using DBSession): List[Project] =
    sql"""SELECT id, tenant_id, name, owner_id, created_at, updated_at
          FROM projects WHERE tenant_id = ${tenantId.toString}::uuid
          ORDER BY name"""
      .map(toProject)
      .list
      .apply()

  def insert(project: Project)(using DBSession): Unit =
    sql"""INSERT INTO projects (id, tenant_id, name, owner_id, created_at, updated_at)
          VALUES (${project.id.toString}::uuid, ${project.tenantId.toString}::uuid,
                  ${project.name}, ${project.ownerId.toString}::uuid,
                  ${project.createdAt}, ${project.updatedAt})""".update.apply()

  def update(id: UUID, name: String)(using DBSession): Int =
    sql"UPDATE projects SET name = $name, updated_at = now() WHERE id = ${id.toString}::uuid".update
      .apply()

  def delete(id: UUID)(using DBSession): Int =
    sql"DELETE FROM projects WHERE id = ${id.toString}::uuid".update.apply()

  def countByTenantId(tenantId: UUID)(using DBSession): Long =
    sql"SELECT COUNT(*) AS cnt FROM projects WHERE tenant_id = ${tenantId.toString}::uuid"
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

  private def toProject(rs: WrappedResultSet): Project =
    Project(
      id = UUID.fromString(rs.string("id")),
      tenantId = UUID.fromString(rs.string("tenant_id")),
      name = rs.string("name"),
      ownerId = UUID.fromString(rs.string("owner_id")),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      updatedAt = rs
        .timestampOpt("updated_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now())
    )
