package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.Project
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class ProjectRepository:

  def findById(id: UUID)(using DBSession): Option[Project] =
    sql"""SELECT id, tenant_id, name, owner_id, status,
            deletion_requested_at, deletion_requested_by, deleted_at,
            created_at, updated_at
          FROM projects WHERE id = ${id.toString}::uuid"""
      .map(toProject)
      .single
      .apply()

  def findByTenantId(tenantId: UUID)(using DBSession): List[Project] =
    sql"""SELECT id, tenant_id, name, owner_id, status,
            deletion_requested_at, deletion_requested_by, deleted_at,
            created_at, updated_at
          FROM projects WHERE tenant_id = ${tenantId.toString}::uuid
            AND status != 'DELETED'
          ORDER BY name"""
      .map(toProject)
      .list
      .apply()

  def findByTenantIdIncludeDeleted(tenantId: UUID)(using DBSession): List[Project] =
    sql"""SELECT id, tenant_id, name, owner_id, status,
            deletion_requested_at, deletion_requested_by, deleted_at,
            created_at, updated_at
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
    sql"""UPDATE projects SET name = $name, updated_at = now()
          WHERE id = ${id.toString}::uuid AND status = 'ACTIVE'""".update
      .apply()

  def delete(id: UUID)(using DBSession): Int =
    sql"DELETE FROM projects WHERE id = ${id.toString}::uuid".update.apply()

  def countByTenantId(tenantId: UUID)(using DBSession): Long =
    sql"SELECT COUNT(*) AS cnt FROM projects WHERE tenant_id = ${tenantId.toString}::uuid"
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

  def requestDeletion(id: UUID, requestedBy: UUID)(using DBSession): Option[UUID] =
    sql"""UPDATE projects
          SET status = 'PENDING_DELETION', deletion_requested_at = now(),
              deletion_requested_by = ${requestedBy.toString}::uuid, updated_at = now()
          WHERE id = ${id.toString}::uuid AND status = 'ACTIVE'
          RETURNING id"""
      .map(rs => UUID.fromString(rs.string("id")))
      .single
      .apply()

  def cancelDeletion(id: UUID)(using DBSession): Option[UUID] =
    sql"""UPDATE projects
          SET status = 'ACTIVE', deletion_requested_at = NULL,
              deletion_requested_by = NULL, updated_at = now()
          WHERE id = ${id.toString}::uuid AND status = 'PENDING_DELETION'
          RETURNING id"""
      .map(rs => UUID.fromString(rs.string("id")))
      .single
      .apply()

  def softDelete(id: UUID)(using DBSession): Option[(UUID, UUID)] =
    sql"""UPDATE projects
          SET status = 'DELETED', deleted_at = now(), updated_at = now()
          WHERE id = ${id.toString}::uuid AND status = 'PENDING_DELETION'
          RETURNING id, tenant_id"""
      .map(rs => (UUID.fromString(rs.string("id")), UUID.fromString(rs.string("tenant_id"))))
      .single
      .apply()

  def softDeleteImmediate(id: UUID, requestedBy: UUID)(using DBSession): Option[UUID] =
    sql"""UPDATE projects
          SET status = 'DELETED', deleted_at = now(), deletion_requested_at = now(),
              deletion_requested_by = ${requestedBy.toString}::uuid, updated_at = now()
          WHERE id = ${id.toString}::uuid AND status = 'ACTIVE'
          RETURNING id"""
      .map(rs => UUID.fromString(rs.string("id")))
      .single
      .apply()

  def restore(id: UUID)(using DBSession): Option[UUID] =
    sql"""UPDATE projects
          SET status = 'ACTIVE', deleted_at = NULL, deletion_requested_at = NULL,
              deletion_requested_by = NULL, updated_at = now()
          WHERE id = ${id.toString}::uuid AND status = 'DELETED'
          RETURNING id"""
      .map(rs => UUID.fromString(rs.string("id")))
      .single
      .apply()

  private def toProject(rs: WrappedResultSet): Project =
    Project(
      id = UUID.fromString(rs.string("id")),
      tenantId = UUID.fromString(rs.string("tenant_id")),
      name = rs.string("name"),
      ownerId = UUID.fromString(rs.string("owner_id")),
      status = rs.string("status"),
      deletionRequestedAt =
        rs.timestampOpt("deletion_requested_at").map(_.toInstant),
      deletionRequestedBy =
        rs.stringOpt("deletion_requested_by").map(UUID.fromString),
      deletedAt = rs.timestampOpt("deleted_at").map(_.toInstant),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(Instant.now()),
      updatedAt = rs
        .timestampOpt("updated_at")
        .map(_.toInstant)
        .getOrElse(Instant.now())
    )
