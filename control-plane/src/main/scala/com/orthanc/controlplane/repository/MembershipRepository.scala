package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.{TenantMembership, TenantRole}
import scalikejdbc.*

import java.util.UUID

class MembershipRepository:

  def findByAccountAndTenant(accountId: UUID, tenantId: UUID)(using
      DBSession
  ): Option[TenantMembership] =
    sql"""SELECT id, account_id, tenant_id, role, display_name, joined_at, role_changed_at
          FROM tenant_memberships
          WHERE account_id = ${accountId.toString}::uuid
            AND tenant_id = ${tenantId.toString}::uuid"""
      .map(toMembership)
      .single
      .apply()

  def findByTenantId(tenantId: UUID)(using DBSession): List[TenantMembership] =
    sql"""SELECT id, account_id, tenant_id, role, display_name, joined_at, role_changed_at
          FROM tenant_memberships
          WHERE tenant_id = ${tenantId.toString}::uuid
          ORDER BY joined_at"""
      .map(toMembership)
      .list
      .apply()

  def insert(membership: TenantMembership)(using DBSession): Unit =
    sql"""INSERT INTO tenant_memberships (id, account_id, tenant_id, role, display_name, joined_at, role_changed_at)
          VALUES (${membership.id.toString}::uuid, ${membership.accountId.toString}::uuid,
                  ${membership.tenantId.toString}::uuid, ${membership.role.toString.toUpperCase},
                  ${membership.displayName}, ${membership.joinedAt}, ${membership.roleChangedAt})""".update
      .apply()

  def updateRole(id: UUID, role: TenantRole)(using DBSession): Int =
    sql"UPDATE tenant_memberships SET role = ${role.toString.toUpperCase}, role_changed_at = now() WHERE id = ${id.toString}::uuid".update
      .apply()

  def updateDisplayName(
      accountId: UUID,
      tenantId: UUID,
      displayName: Option[String]
  )(using DBSession): Int =
    sql"""UPDATE tenant_memberships SET display_name = $displayName
          WHERE account_id = ${accountId.toString}::uuid
            AND tenant_id = ${tenantId.toString}::uuid""".update.apply()

  def delete(id: UUID)(using DBSession): Int =
    sql"DELETE FROM tenant_memberships WHERE id = ${id.toString}::uuid".update
      .apply()

  def countOwnersByTenantId(tenantId: UUID)(using DBSession): Long =
    sql"""SELECT COUNT(*) AS cnt FROM tenant_memberships
          WHERE tenant_id = ${tenantId.toString}::uuid AND role = 'OWNER'"""
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

  def findByAccountId(accountId: UUID)(using
      DBSession
  ): List[TenantMembership] =
    sql"""SELECT id, account_id, tenant_id, role, display_name, joined_at, role_changed_at
          FROM tenant_memberships
          WHERE account_id = ${accountId.toString}::uuid
          ORDER BY joined_at"""
      .map(toMembership)
      .list
      .apply()

  private def toMembership(rs: WrappedResultSet): TenantMembership =
    TenantMembership(
      id = UUID.fromString(rs.string("id")),
      accountId = UUID.fromString(rs.string("account_id")),
      tenantId = UUID.fromString(rs.string("tenant_id")),
      role = TenantRole
        .fromString(rs.string("role"))
        .getOrElse(TenantRole.Viewer),
      displayName = rs.stringOpt("display_name"),
      joinedAt = rs
        .timestampOpt("joined_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      roleChangedAt = rs.timestampOpt("role_changed_at").map(_.toInstant)
    )
