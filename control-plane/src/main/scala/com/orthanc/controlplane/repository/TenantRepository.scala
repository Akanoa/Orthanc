package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.{Tenant, TenantRole}
import scalikejdbc.*

import java.util.UUID

class TenantRepository:

  def findById(id: UUID)(using DBSession): Option[Tenant] =
    sql"""SELECT id, name, created_by, created_at, updated_at, deleted_at
          FROM tenants WHERE id = ${id.toString}::uuid AND deleted_at IS NULL"""
      .map(toTenant)
      .single
      .apply()

  def findByName(name: String)(using DBSession): Option[Tenant] =
    sql"""SELECT id, name, created_by, created_at, updated_at, deleted_at
          FROM tenants WHERE name = $name AND deleted_at IS NULL"""
      .map(toTenant)
      .single
      .apply()

  def insert(tenant: Tenant)(using DBSession): Unit =
    sql"""INSERT INTO tenants (id, name, created_by, created_at, updated_at)
          VALUES (${tenant.id.toString}::uuid, ${tenant.name},
                  ${tenant.createdBy.toString}::uuid,
                  ${tenant.createdAt}, ${tenant.updatedAt})""".update.apply()

  def update(id: UUID, name: String)(using DBSession): Int =
    sql"UPDATE tenants SET name = $name, updated_at = now() WHERE id = ${id.toString}::uuid".update
      .apply()

  def softDelete(id: UUID)(using DBSession): Int =
    sql"UPDATE tenants SET deleted_at = now() WHERE id = ${id.toString}::uuid AND deleted_at IS NULL".update
      .apply()

  def listByAccountId(accountId: UUID)(using DBSession): List[Tenant] =
    sql"""SELECT t.id, t.name, t.created_by, t.created_at, t.updated_at, t.deleted_at
          FROM tenants t
          JOIN tenant_memberships tm ON tm.tenant_id = t.id
          WHERE tm.account_id = ${accountId.toString}::uuid
            AND t.deleted_at IS NULL
          ORDER BY t.name"""
      .map(toTenant)
      .list
      .apply()

  def listByAccountIdWithRole(
      accountId: UUID
  )(using DBSession): List[(Tenant, TenantRole)] =
    sql"""SELECT t.id, t.name, t.created_by, t.created_at, t.updated_at, t.deleted_at,
                 tm.role
          FROM tenants t
          JOIN tenant_memberships tm ON tm.tenant_id = t.id
          WHERE tm.account_id = ${accountId.toString}::uuid
            AND t.deleted_at IS NULL
          ORDER BY t.name"""
      .map(rs =>
        (
          toTenant(rs),
          TenantRole
            .fromString(rs.string("role"))
            .getOrElse(TenantRole.Viewer)
        )
      )
      .list
      .apply()

  private def toTenant(rs: WrappedResultSet): Tenant =
    Tenant(
      id = UUID.fromString(rs.string("id")),
      name = rs.string("name"),
      createdBy = UUID.fromString(rs.string("created_by")),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      updatedAt = rs
        .timestampOpt("updated_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      deletedAt = rs.timestampOpt("deleted_at").map(_.toInstant)
    )
