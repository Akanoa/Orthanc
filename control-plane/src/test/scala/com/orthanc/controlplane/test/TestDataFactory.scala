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
    Project(id = id, tenantId = tenantId, name = name, ownerId = ownerId, createdAt = now, updatedAt = now)

  def createEnrollmentToken(
      projectId: UUID,
      createdBy: UUID,
      secretHash: Array[Byte] = Array.fill[Byte](32)(0),
      tenantId: Option[UUID] = None,
      enrollmentScope: String = "PROJECT",
      usageMode: String = "SINGLE_USE",
      maxUses: Int = 1,
      usageCount: Int = 0,
      status: String = "ACTIVE",
      requestedCpuCores: Int = 2,
      requestedRamMb: Long = 4096,
      requestedDiskStorageMb: Int = 100,
      label: Option[String] = None,
      expiresAt: Instant = Instant.now().plusSeconds(86400),
      id: UUID = UUID.randomUUID()
  )(using DBSession): EnrollmentToken =
    val now = Instant.now()
    sql"""INSERT INTO enrollment_tokens (id, project_id, tenant_id, enrollment_scope,
            secret_hash, usage_mode, max_uses, usage_count, status, requested_cpu_cores,
            requested_ram_mb, requested_disk_storage_mb, label, expires_at, created_by, created_at)
          VALUES (${id.toString}::uuid, ${projectId.toString}::uuid,
                  ${tenantId.map(_.toString).orNull}::uuid, $enrollmentScope,
                  $secretHash, $usageMode, $maxUses, $usageCount, $status,
                  $requestedCpuCores, $requestedRamMb, $requestedDiskStorageMb,
                  $label, $expiresAt, ${createdBy.toString}::uuid, $now)""".update
      .apply()
    EnrollmentToken(
      id,
      Some(projectId),
      tenantId,
      enrollmentScope,
      secretHash,
      usageMode,
      maxUses,
      usageCount,
      status,
      requestedCpuCores,
      requestedRamMb,
      requestedDiskStorageMb,
      label,
      expiresAt,
      createdBy,
      now
    )

  def createNodeRegistration(
      projectId: UUID,
      enrollmentTokenId: UUID,
      tenantId: Option[UUID] = None,
      enrollmentScope: String = "PROJECT",
      status: String = "ACTIVE",
      reservedCpuCores: Int = 2,
      reservedRamMb: Long = 4096,
      reservedDiskStorageMb: Int = 100,
      nodeHostname: String = "test-node",
      nodeOs: Option[String] = Some("Linux"),
      nodeAgentVersion: Option[String] = Some("0.1.0"),
      id: UUID = UUID.randomUUID()
  )(using DBSession): NodeRegistration =
    val now = Instant.now()
    sql"""INSERT INTO node_registrations (id, project_id, tenant_id, enrollment_scope,
            enrollment_token_id, status, reserved_cpu_cores, reserved_ram_mb,
            reserved_disk_storage_mb, node_hostname, node_os, node_agent_version,
            enrolled_at, created_at)
          VALUES (${id.toString}::uuid, ${projectId.toString}::uuid,
                  ${tenantId.map(_.toString).orNull}::uuid, $enrollmentScope,
                  ${enrollmentTokenId.toString}::uuid, $status, $reservedCpuCores,
                  $reservedRamMb, $reservedDiskStorageMb, $nodeHostname,
                  ${nodeOs.orNull}, ${nodeAgentVersion.orNull}, $now, $now)""".update
      .apply()
    NodeRegistration(
      id,
      projectId,
      tenantId,
      enrollmentScope,
      enrollmentTokenId,
      status,
      reservedCpuCores,
      reservedRamMb,
      reservedDiskStorageMb,
      nodeHostname,
      nodeOs,
      nodeAgentVersion,
      None,
      now,
      None,
      now
    )

  /** Backward-compatible helper for existing tests. Creates a full enrollment
    * chain (dummy project if needed → enrollment token → node registration).
    * Maps old status "ENROLLED" to new "ACTIVE". Returns the node_registration
    * id.
    */
  def createEnrolledNode(
      tenantId: UUID,
      projectId: Option[UUID] = None,
      scope: String = "TENANT",
      status: String = "ACTIVE",
      id: UUID = UUID.randomUUID(),
      hostname: String = s"compat-test-node-${UUID.randomUUID().toString.take(8)}"
  )(using DBSession): UUID =
    // Create a dummy project if none provided (old tests didn't always have one)
    val resolvedProjectId = projectId.getOrElse {
      val dummyProjectId = UUID.randomUUID()
      // Use a dummy owner — the tenant's created_by should exist as an account
      val ownerId =
        sql"SELECT created_by FROM tenants WHERE id = ${tenantId.toString}::uuid"
          .map(rs => UUID.fromString(rs.string("created_by")))
          .single
          .apply()
          .getOrElse(throw new IllegalStateException("Tenant not found"))
      sql"""INSERT INTO projects (id, tenant_id, name, owner_id, created_at, updated_at)
            VALUES (${dummyProjectId.toString}::uuid, ${tenantId.toString}::uuid,
                    'dummy-project', ${ownerId.toString}::uuid, now(), now())""".update
        .apply()
      dummyProjectId
    }
    // Create a dummy enrollment token
    val tokenId = UUID.randomUUID()
    val dummyCreatedBy =
      sql"SELECT created_by FROM tenants WHERE id = ${tenantId.toString}::uuid"
        .map(rs => UUID.fromString(rs.string("created_by")))
        .single
        .apply()
        .getOrElse(throw new IllegalStateException("Tenant not found"))
    val dummyHash = UUID.randomUUID().toString.getBytes.padTo(32, 0.toByte).take(32)
    sql"""INSERT INTO enrollment_tokens (id, project_id, tenant_id, enrollment_scope,
            secret_hash, usage_mode, max_uses, usage_count, status,
            requested_cpu_cores, requested_ram_mb, requested_disk_storage_mb,
            expires_at, created_by)
          VALUES (${tokenId.toString}::uuid, ${resolvedProjectId.toString}::uuid,
                  ${tenantId.toString}::uuid, $scope, $dummyHash,
                  'SINGLE_USE', 1, 1, 'EXHAUSTED', 0, 0, 0,
                  now() + interval '1 day', ${dummyCreatedBy.toString}::uuid)""".update
      .apply()
    // Map old status values to new schema
    val mappedStatus = if status == "ENROLLED" then "ACTIVE" else status
    sql"""INSERT INTO node_registrations (id, project_id, tenant_id, enrollment_scope,
            enrollment_token_id, status, reserved_cpu_cores, reserved_ram_mb,
            reserved_disk_storage_mb, node_hostname)
          VALUES (${id.toString}::uuid, ${resolvedProjectId.toString}::uuid,
                  ${tenantId.toString}::uuid, $scope, ${tokenId.toString}::uuid,
                  $mappedStatus, 0, 0, 0, $hostname)""".update.apply()
    id

  def createNodeCredential(
      nodeRegistrationId: UUID,
      certificateSerial: String = UUID.randomUUID().toString,
      certificateFingerprint: Array[Byte] = Array.fill[Byte](32)(0),
      status: String = "ACTIVE",
      id: UUID = UUID.randomUUID()
  )(using DBSession): NodeCredential =
    val now = Instant.now()
    sql"""INSERT INTO node_credentials (id, node_registration_id, certificate_serial,
            certificate_fingerprint, status, issued_at)
          VALUES (${id.toString}::uuid, ${nodeRegistrationId.toString}::uuid,
                  $certificateSerial, $certificateFingerprint, $status, $now)""".update
      .apply()
    NodeCredential(
      id,
      nodeRegistrationId,
      certificateSerial,
      certificateFingerprint,
      status,
      now,
      None,
      None,
      None
    )
