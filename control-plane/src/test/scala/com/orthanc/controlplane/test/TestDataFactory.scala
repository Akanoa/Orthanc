package com.orthanc.controlplane.test

import com.orthanc.controlplane.model.*
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

/** Helper factory for creating test data in the database. All methods require
  * an implicit DBSession (typically from DB.localTx or DB.autoCommit).
  */
object TestDataFactory:

  def createAccount(
      id: UUID = UUID.randomUUID(),
      isActive: Boolean = true
  )(using DBSession): Account =
    val userHandle = id.toString.getBytes("UTF-8")
    val now = Instant.now()
    sql"""INSERT INTO accounts (id, user_handle, is_active, created_at, updated_at)
          VALUES (${id.toString}::uuid, $userHandle, $isActive, $now, $now)""".update
      .apply()
    Account(id, userHandle, isActive, now, now)

  def createCredential(
      accountId: UUID,
      id: UUID = UUID.randomUUID(),
      nickname: Option[String] = None
  )(using DBSession): Credential =
    val credentialId = id.toString.getBytes("UTF-8")
    val publicKeyCose = Array.fill[Byte](32)(0)
    val now = Instant.now()
    sql"""INSERT INTO credentials (id, account_id, credential_id, public_key_cose, sign_count, nickname, is_discoverable, created_at)
          VALUES (${id.toString}::uuid, ${accountId.toString}::uuid, $credentialId, $publicKeyCose,
                  0, $nickname, true, $now)""".update
      .apply()
    Credential(
      id,
      accountId,
      credentialId,
      publicKeyCose,
      0,
      nickname,
      true,
      now,
      None
    )

  def createTenant(
      createdBy: UUID,
      name: String = "Test Tenant",
      id: UUID = UUID.randomUUID()
  )(using DBSession): Tenant =
    val now = Instant.now()
    sql"""INSERT INTO tenants (id, name, created_by, created_at, updated_at)
          VALUES (${id.toString}::uuid, $name, ${createdBy.toString}::uuid, $now, $now)""".update
      .apply()
    Tenant(id, name, createdBy, now, now)

  def createTenantWithOwner(
      accountId: UUID,
      name: String = "Test Tenant"
  )(using DBSession): (Tenant, TenantMembership) =
    val tenant = createTenant(accountId, name)
    val membership = addMember(accountId, tenant.id, TenantRole.Owner)
    (tenant, membership)

  def addMember(
      accountId: UUID,
      tenantId: UUID,
      role: TenantRole,
      displayName: Option[String] = None,
      id: UUID = UUID.randomUUID()
  )(using DBSession): TenantMembership =
    val now = Instant.now()
    sql"""INSERT INTO tenant_memberships (id, account_id, tenant_id, role, display_name, joined_at)
          VALUES (${id.toString}::uuid, ${accountId.toString}::uuid, ${tenantId.toString}::uuid,
                  ${role.toString.toUpperCase}, $displayName, $now)""".update
      .apply()
    TenantMembership(id, accountId, tenantId, role, displayName, now, None)

  def createProject(
      tenantId: UUID,
      ownerId: UUID,
      name: String = "Test Project",
      id: UUID = UUID.randomUUID()
  )(using DBSession): Project =
    val now = Instant.now()
    sql"""INSERT INTO projects (id, tenant_id, name, owner_id, created_at, updated_at)
          VALUES (${id.toString}::uuid, ${tenantId.toString}::uuid, $name,
                  ${ownerId.toString}::uuid, $now, $now)""".update
      .apply()
    Project(id, tenantId, name, ownerId, now, now)

  def createEnrolledNode(
      tenantId: UUID,
      projectId: Option[UUID] = None,
      scope: String = "TENANT",
      status: String = "ENROLLED",
      id: UUID = UUID.randomUUID()
  )(using DBSession): UUID =
    val projectIdStr = projectId.map(_.toString).orNull
    sql"""INSERT INTO node_registrations (id, tenant_id, project_id, enrollment_scope, status)
          VALUES (${id.toString}::uuid, ${tenantId.toString}::uuid,
                  ${projectIdStr}::uuid, $scope, $status)""".update
      .apply()
    id
