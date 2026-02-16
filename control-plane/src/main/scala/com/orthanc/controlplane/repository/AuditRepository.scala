package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.AuditEntry
import scalikejdbc.*

import java.util.UUID

class AuditRepository:

  def insert(entry: AuditEntry)(using DBSession): Unit =
    sql"""INSERT INTO audit_entries (id, actor_id, tenant_id, action, resource_type, resource_id, details, created_at)
          VALUES (${entry.id.toString}::uuid, ${entry.actorId.toString}::uuid,
                  ${entry.tenantId.map(_.toString + "::uuid").orNull},
                  ${entry.action}, ${entry.resourceType}, ${entry.resourceId.toString}::uuid,
                  ${entry.details}::jsonb, ${entry.createdAt})""".update.apply()

  def insert(
      actorId: UUID,
      tenantId: Option[UUID],
      action: String,
      resourceType: String,
      resourceId: UUID,
      details: Option[String] = None
  )(using DBSession): Unit =
    val id = UUID.randomUUID()
    val tenantIdStr = tenantId.map(_.toString).orNull
    sql"""INSERT INTO audit_entries (id, actor_id, tenant_id, action, resource_type, resource_id, details)
          VALUES (${id.toString}::uuid, ${actorId.toString}::uuid, ${tenantIdStr}::uuid,
                  $action, $resourceType, ${resourceId.toString}::uuid, ${details}::jsonb)""".update
      .apply()

  def findByTenantId(
      tenantId: UUID,
      resourceType: Option[String] = None,
      action: Option[String] = None,
      limit: Int = 50,
      offset: Int = 0
  )(using DBSession): (List[AuditEntry], Long) =
    val baseWhere = sqls"WHERE tenant_id = ${tenantId.toString}::uuid"
    val typeFilter =
      resourceType.map(rt => sqls"AND resource_type = $rt").getOrElse(sqls"")
    val actionFilter = action.map(a => sqls"AND action = $a").getOrElse(sqls"")
    val where = sqls"$baseWhere $typeFilter $actionFilter"

    val total = sql"SELECT COUNT(*) AS cnt FROM audit_entries $where"
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

    val entries =
      sql"""SELECT id, actor_id, tenant_id, action, resource_type, resource_id, details, created_at
                        FROM audit_entries $where ORDER BY created_at DESC LIMIT $limit OFFSET $offset"""
        .map(toAuditEntry)
        .list
        .apply()

    (entries, total)

  private def toAuditEntry(rs: WrappedResultSet): AuditEntry =
    AuditEntry(
      id = UUID.fromString(rs.string("id")),
      actorId = UUID.fromString(rs.string("actor_id")),
      tenantId = rs.stringOpt("tenant_id").map(UUID.fromString),
      action = rs.string("action"),
      resourceType = rs.string("resource_type"),
      resourceId = UUID.fromString(rs.string("resource_id")),
      details = rs.stringOpt("details"),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now())
    )
