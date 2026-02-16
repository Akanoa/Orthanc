package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{
  AuditAction,
  ResourceType,
  Tenant,
  TenantMembership,
  TenantRole
}
import com.orthanc.controlplane.repository.{
  AuditRepository,
  MembershipRepository,
  ProjectRepository,
  TenantRepository
}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class TenantService(
    tenantRepository: TenantRepository,
    membershipRepository: MembershipRepository,
    projectRepository: ProjectRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  /** Create a tenant and atomically assign the creator as Owner (FR-007). */
  def createTenant(accountId: UUID, name: String): Either[String, Tenant] =
    DB.localTx { implicit session =>
      tenantRepository.findByName(name) match
        case Some(_) => Left("A tenant with this name already exists")
        case None    =>
          val now = Instant.now()
          val tenantId = UUID.randomUUID()
          val tenant = Tenant(
            id = tenantId,
            name = name,
            createdBy = accountId,
            createdAt = now,
            updatedAt = now
          )
          tenantRepository.insert(tenant)

          val membership = TenantMembership(
            id = UUID.randomUUID(),
            accountId = accountId,
            tenantId = tenantId,
            role = TenantRole.Owner,
            displayName = None,
            joinedAt = now,
            roleChangedAt = None
          )
          membershipRepository.insert(membership)

          auditRepository.insert(
            actorId = accountId,
            tenantId = Some(tenantId),
            action = AuditAction.TenantCreated.value,
            resourceType = ResourceType.Tenant.value,
            resourceId = tenantId
          )

          Right(tenant)
    }

  def getTenant(tenantId: UUID): Option[Tenant] =
    DB.readOnly { implicit session =>
      tenantRepository.findById(tenantId)
    }

  def listTenantsForAccount(accountId: UUID): List[Tenant] =
    DB.readOnly { implicit session =>
      tenantRepository.listByAccountId(accountId)
    }

  /** Update tenant name. Requires Owner role (checked by caller). */
  def updateTenant(
      accountId: UUID,
      tenantId: UUID,
      name: String
  ): Either[String, Tenant] =
    DB.localTx { implicit session =>
      tenantRepository.findById(tenantId) match
        case None         => Left("Tenant not found")
        case Some(tenant) =>
          // Check for name conflict
          tenantRepository.findByName(name) match
            case Some(existing) if existing.id != tenantId =>
              Left("A tenant with this name already exists")
            case _ =>
              tenantRepository.update(tenantId, name)
              auditRepository.insert(
                actorId = accountId,
                tenantId = Some(tenantId),
                action = AuditAction.TenantUpdated.value,
                resourceType = ResourceType.Tenant.value,
                resourceId = tenantId,
                details =
                  Some(s"""{"old_name":"${tenant.name}","new_name":"$name"}""")
              )
              Right(tenant.copy(name = name, updatedAt = Instant.now()))
    }

  /** Delete a tenant. Requires Owner role. Guards: no active projects or
    * enrolled nodes (FR-010). ProjectRepository check added in T043. Node
    * registration check added in T050 (conditional — ADR-0017 tables may not
    * exist).
    */
  def deleteTenant(
      accountId: UUID,
      tenantId: UUID
  ): Either[String, Unit] =
    DB.localTx { implicit session =>
      tenantRepository.findById(tenantId) match
        case None    => Left("Tenant not found")
        case Some(_) =>
          // FR-010 guard: no active projects
          val projectCount = projectRepository.countByTenantId(tenantId)
          if projectCount > 0 then
            Left(
              s"Cannot delete tenant: $projectCount active project(s) exist. Delete projects first."
            )
          else
            // FR-010 guard: no enrolled nodes (ADR-0017 tables may not exist)
            val enrolledNodeCount = countEnrolledNodesForTenant(tenantId)
            if enrolledNodeCount > 0 then
              Left(
                s"Cannot delete tenant: $enrolledNodeCount enrolled node(s) exist. Decommission nodes first."
              )
            else
              // Clean up all FK-referencing records before deleting tenant
              deleteDecommissionedNodesForTenant(tenantId)
              deleteTenantDependencies(tenantId)
              tenantRepository.delete(tenantId)

              // Audit with tenant_id = None since tenant no longer exists
              auditRepository.insert(
                actorId = accountId,
                tenantId = None,
                action = AuditAction.TenantDeleted.value,
                resourceType = ResourceType.Tenant.value,
                resourceId = tenantId,
                details = Some(s"""{"deleted_tenant_id":"$tenantId"}""")
              )
              Right(())
    }

  /** Count enrolled (non-decommissioned) nodes scoped to this tenant. Returns 0
    * if the node_registrations table does not exist (ADR-0017 not yet
    * implemented).
    */
  private def countEnrolledNodesForTenant(tenantId: UUID)(using
      DBSession
  ): Int =
    try
      sql"""SELECT COUNT(*) AS cnt FROM node_registrations
            WHERE tenant_id = ${tenantId.toString}::uuid
              AND status != 'DECOMMISSIONED'"""
        .map(_.int("cnt"))
        .single
        .apply()
        .getOrElse(0)
    catch case _: java.sql.SQLException => 0

  /** Delete all dependent records that reference a tenant via FK. Called before
    * tenant deletion after all guard checks have passed.
    */
  private def deleteTenantDependencies(tenantId: UUID)(using
      DBSession
  ): Unit =
    // Order matters: delete children before parents
    sql"DELETE FROM audit_entries WHERE tenant_id = ${tenantId.toString}::uuid".update
      .apply()
    sql"DELETE FROM invitations WHERE tenant_id = ${tenantId.toString}::uuid".update
      .apply()
    sql"DELETE FROM tenant_memberships WHERE tenant_id = ${tenantId.toString}::uuid".update
      .apply()

  /** Delete decommissioned node registrations for a tenant so the tenant can be
    * deleted without FK violations. Safe no-op if the table doesn't exist.
    */
  private def deleteDecommissionedNodesForTenant(tenantId: UUID)(using
      DBSession
  ): Unit =
    try
      sql"""DELETE FROM node_registrations
            WHERE tenant_id = ${tenantId.toString}::uuid
              AND status = 'DECOMMISSIONED'""".update
        .apply()
    catch case _: java.sql.SQLException => ()
