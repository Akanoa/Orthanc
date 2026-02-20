package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.EnrollmentToken
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

class EnrollmentTokenRepository:

  def insert(token: EnrollmentToken)(using DBSession): Unit =
    sql"""INSERT INTO enrollment_tokens (id, project_id, tenant_id, enrollment_scope, secret_hash,
            usage_mode, max_uses, usage_count, status, requested_cpu_cores, requested_ram_mb,
            requested_disk_storage_mb, label, expires_at, created_by, created_at)
          VALUES (${token.id.toString}::uuid, ${token.projectId
        .map(_.toString)
        .orNull}::uuid,
                  ${token.tenantId
        .map(_.toString)
        .orNull}::uuid, ${token.enrollmentScope},
                  ${token.secretHash}, ${token.usageMode}, ${token.maxUses}, ${token.usageCount},
                  ${token.status}, ${token.requestedCpuCores}, ${token.requestedRamMb},
                  ${token.requestedDiskStorageMb}, ${token.label}, ${token.expiresAt},
                  ${token.createdBy.toString}::uuid, ${token.createdAt})""".update
      .apply()

  def findBySecretHash(
      hash: Array[Byte]
  )(using DBSession): Option[EnrollmentToken] =
    sql"""SELECT * FROM enrollment_tokens WHERE secret_hash = $hash"""
      .map(toEnrollmentToken)
      .single
      .apply()

  def findById(id: UUID)(using DBSession): Option[EnrollmentToken] =
    sql"""SELECT * FROM enrollment_tokens WHERE id = ${id.toString}::uuid"""
      .map(toEnrollmentToken)
      .single
      .apply()

  def listByProjectId(projectId: UUID, statusFilter: Option[String] = None)(
      using DBSession
  ): List[EnrollmentToken] =
    val baseWhere = sqls"WHERE project_id = ${projectId.toString}::uuid"
    val statusWhere =
      statusFilter.map(s => sqls"AND status = $s").getOrElse(sqls"")
    sql"SELECT * FROM enrollment_tokens $baseWhere $statusWhere ORDER BY created_at DESC"
      .map(toEnrollmentToken)
      .list
      .apply()

  def updateStatus(id: UUID, status: String)(using DBSession): Int =
    sql"""UPDATE enrollment_tokens SET status = $status
          WHERE id = ${id.toString}::uuid""".update.apply()

  /** Atomically increment usage_count. Returns true if the increment succeeded
    * (i.e. usage_count was still below max_uses).
    */
  def incrementUsageCount(id: UUID)(using DBSession): Boolean =
    sql"""UPDATE enrollment_tokens
          SET usage_count = usage_count + 1
          WHERE id = ${id.toString}::uuid
            AND usage_count < max_uses
            AND status = 'ACTIVE'""".update.apply() > 0

  def suspendByProjectId(projectId: UUID)(using DBSession): Int =
    sql"""UPDATE enrollment_tokens SET status = 'SUSPENDED'
          WHERE project_id = ${projectId.toString}::uuid AND status = 'ACTIVE'""".update.apply()

  def reactivateByProjectId(projectId: UUID)(using DBSession): Int =
    sql"""UPDATE enrollment_tokens SET status = 'ACTIVE'
          WHERE project_id = ${projectId.toString}::uuid AND status = 'SUSPENDED'""".update.apply()

  private def toEnrollmentToken(rs: WrappedResultSet): EnrollmentToken =
    EnrollmentToken(
      id = UUID.fromString(rs.string("id")),
      projectId = rs.stringOpt("project_id").map(UUID.fromString),
      tenantId = rs.stringOpt("tenant_id").map(UUID.fromString),
      enrollmentScope = rs.string("enrollment_scope"),
      secretHash = rs.bytes("secret_hash"),
      usageMode = rs.string("usage_mode"),
      maxUses = rs.int("max_uses"),
      usageCount = rs.int("usage_count"),
      status = rs.string("status"),
      requestedCpuCores = rs.double("requested_cpu_cores"),
      requestedRamMb = rs.long("requested_ram_mb"),
      requestedDiskStorageMb = rs.int("requested_disk_storage_mb"),
      label = rs.stringOpt("label"),
      expiresAt =
        rs.timestampOpt("expires_at").map(_.toInstant).getOrElse(Instant.now()),
      createdBy = UUID.fromString(rs.string("created_by")),
      createdAt =
        rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now())
    )
