package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.{AggregatedReservations, NodeRegistration}
import scalikejdbc.*

import java.time.Instant
import java.util.UUID

/** Details of a node transitioned from ACTIVE to STALE by the sweep. */
case class StalenessTransition(
    nodeId: UUID,
    projectId: UUID,
    lastHeartbeatAt: Option[Instant],
    enrolledAt: Instant
)

/** Details of a DRAINING node auto-decommissioned by the sweep. */
case class DrainingDecommissionTransition(
    nodeId: UUID,
    projectId: UUID,
    tenantId: Option[UUID],
    lastHeartbeatAt: Option[Instant],
    enrolledAt: Instant
)

class NodeRegistrationRepository:

  def insert(registration: NodeRegistration)(using DBSession): Unit =
    sql"""INSERT INTO node_registrations (id, project_id, tenant_id, enrollment_scope,
            enrollment_token_id, status, reserved_cpu_cores, reserved_ram_mb,
            reserved_disk_storage_mb, node_hostname, node_os, node_agent_version,
            last_heartbeat_at, enrolled_at, decommissioned_at, created_at)
          VALUES (${registration.id.toString}::uuid, ${registration.projectId.toString}::uuid,
                  ${registration.tenantId.map(_.toString).orNull}::uuid,
                  ${registration.enrollmentScope},
                  ${registration.enrollmentTokenId.toString}::uuid, ${registration.status},
                  ${registration.reservedCpuCores}, ${registration.reservedRamMb},
                  ${registration.reservedDiskStorageMb}, ${registration.nodeHostname},
                  ${registration.nodeOs.orNull}, ${registration.nodeAgentVersion.orNull},
                  ${registration.lastHeartbeatAt.orNull},
                  ${registration.enrolledAt}, ${registration.decommissionedAt.orNull},
                  ${registration.createdAt})""".update.apply()

  def findById(id: UUID)(using DBSession): Option[NodeRegistration] =
    sql"""SELECT * FROM node_registrations WHERE id = ${id.toString}::uuid"""
      .map(toNodeRegistration)
      .single
      .apply()

  def findByIdAndProject(nodeId: UUID, projectId: UUID)(using
      DBSession
  ): Option[NodeRegistration] =
    sql"""SELECT * FROM node_registrations
          WHERE id = ${nodeId.toString}::uuid AND project_id = ${projectId.toString}::uuid"""
      .map(toNodeRegistration)
      .single
      .apply()

  def listByProjectId(projectId: UUID, statusFilter: Option[String] = None)(
      using DBSession
  ): List[NodeRegistration] =
    val baseWhere = sqls"WHERE project_id = ${projectId.toString}::uuid"
    val statusWhere =
      statusFilter.map(s => sqls"AND status = $s").getOrElse(sqls"")
    sql"SELECT * FROM node_registrations $baseWhere $statusWhere ORDER BY enrolled_at DESC"
      .map(toNodeRegistration)
      .list
      .apply()

  def listByProjectIdExcluding(projectId: UUID, excludeStatus: String)(using
      DBSession
  ): List[NodeRegistration] =
    sql"""SELECT * FROM node_registrations
          WHERE project_id = ${projectId.toString}::uuid AND status != $excludeStatus
          ORDER BY enrolled_at DESC"""
      .map(toNodeRegistration)
      .list
      .apply()

  def findActiveByProjectAndHostname(projectId: UUID, hostname: String)(using
      DBSession
  ): Option[NodeRegistration] =
    sql"""SELECT * FROM node_registrations
          WHERE project_id = ${projectId.toString}::uuid
            AND node_hostname = $hostname
            AND status IN ('ACTIVE', 'STALE', 'DRAINING')
          LIMIT 1"""
      .map(toNodeRegistration)
      .single
      .apply()

  def sumReservationsByHostname(hostname: String)(using
      DBSession
  ): AggregatedReservations =
    sql"""SELECT COALESCE(SUM(reserved_cpu_cores), 0) AS total_cpu,
                 COALESCE(SUM(reserved_ram_mb), 0) AS total_ram,
                 COALESCE(SUM(reserved_disk_storage_mb), 0) AS total_disk
          FROM node_registrations
          WHERE node_hostname = $hostname
            AND status IN ('ACTIVE', 'STALE', 'DRAINING')"""
      .map { rs =>
        AggregatedReservations(
          cpuCores = rs.double("total_cpu"),
          ramMb = rs.long("total_ram"),
          diskStorageMb = rs.int("total_disk")
        )
      }
      .single
      .apply()
      .getOrElse(AggregatedReservations(0.0, 0L, 0))

  def updateStatus(id: UUID, status: String)(using DBSession): Int =
    sql"""UPDATE node_registrations SET status = $status
          WHERE id = ${id.toString}::uuid""".update.apply()

  def updateStatusWithDecommission(
      id: UUID,
      status: String,
      decommissionedAt: Instant
  )(using
      DBSession
  ): Int =
    sql"""UPDATE node_registrations SET status = $status, decommissioned_at = $decommissionedAt
          WHERE id = ${id.toString}::uuid""".update.apply()

  def updateLastHeartbeat(id: UUID, timestamp: Instant)(using DBSession): Int =
    sql"""UPDATE node_registrations SET last_heartbeat_at = $timestamp
          WHERE id = ${id.toString}::uuid""".update.apply()

  def updateStatusAndHeartbeat(id: UUID, status: String, heartbeatAt: Instant)(
      using DBSession
  ): Int =
    sql"""UPDATE node_registrations SET status = $status, last_heartbeat_at = $heartbeatAt
          WHERE id = ${id.toString}::uuid""".update.apply()

  def markStaleNodes(thresholdTime: Instant)(using
      DBSession
  ): List[StalenessTransition] =
    sql"""UPDATE node_registrations
          SET status = 'STALE'
          WHERE status = 'ACTIVE'
            AND (
              (last_heartbeat_at IS NOT NULL AND last_heartbeat_at < $thresholdTime)
              OR
              (last_heartbeat_at IS NULL AND enrolled_at < $thresholdTime)
            )
          RETURNING id, project_id, last_heartbeat_at, enrolled_at"""
      .map { rs =>
        StalenessTransition(
          nodeId = UUID.fromString(rs.string("id")),
          projectId = UUID.fromString(rs.string("project_id")),
          lastHeartbeatAt =
            rs.timestampOpt("last_heartbeat_at").map(_.toInstant),
          enrolledAt = rs
            .timestampOpt("enrolled_at")
            .map(_.toInstant)
            .getOrElse(Instant.now())
        )
      }
      .list
      .apply()

  def markDrainingAsDecommissioned(thresholdTime: Instant)(using
      DBSession
  ): List[DrainingDecommissionTransition] =
    sql"""UPDATE node_registrations
          SET status = 'DECOMMISSIONED', decommissioned_at = now()
          WHERE status = 'DRAINING'
            AND (
              (last_heartbeat_at IS NOT NULL AND last_heartbeat_at < $thresholdTime)
              OR
              (last_heartbeat_at IS NULL AND enrolled_at < $thresholdTime)
            )
          RETURNING id, project_id, tenant_id, last_heartbeat_at, enrolled_at"""
      .map { rs =>
        DrainingDecommissionTransition(
          nodeId = UUID.fromString(rs.string("id")),
          projectId = UUID.fromString(rs.string("project_id")),
          tenantId = rs.stringOpt("tenant_id").map(UUID.fromString),
          lastHeartbeatAt =
            rs.timestampOpt("last_heartbeat_at").map(_.toInstant),
          enrolledAt = rs
            .timestampOpt("enrolled_at")
            .map(_.toInstant)
            .getOrElse(Instant.now())
        )
      }
      .list
      .apply()

  def drainProjectScopedNodes(projectId: UUID)(using DBSession): List[UUID] =
    sql"""UPDATE node_registrations SET status = 'DRAINING'
          WHERE project_id = ${projectId.toString}::uuid
            AND enrollment_scope = 'PROJECT'
            AND status IN ('ACTIVE', 'STALE')
          RETURNING id"""
      .map(rs => UUID.fromString(rs.string("id")))
      .list
      .apply()

  def restoreDrainingToActive(projectId: UUID)(using DBSession): Int =
    sql"""UPDATE node_registrations SET status = 'ACTIVE'
          WHERE project_id = ${projectId.toString}::uuid
            AND enrollment_scope = 'PROJECT'
            AND status = 'DRAINING'""".update.apply()

  def countNonDecommissionedByProject(projectId: UUID)(using DBSession): Long =
    sql"""SELECT COUNT(*) AS cnt FROM node_registrations
          WHERE project_id = ${projectId.toString}::uuid
            AND enrollment_scope = 'PROJECT'
            AND status != 'DECOMMISSIONED'"""
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

  private def toNodeRegistration(rs: WrappedResultSet): NodeRegistration =
    NodeRegistration(
      id = UUID.fromString(rs.string("id")),
      projectId = UUID.fromString(rs.string("project_id")),
      tenantId = rs.stringOpt("tenant_id").map(UUID.fromString),
      enrollmentScope = rs.string("enrollment_scope"),
      enrollmentTokenId = UUID.fromString(rs.string("enrollment_token_id")),
      status = rs.string("status"),
      reservedCpuCores = rs.double("reserved_cpu_cores"),
      reservedRamMb = rs.long("reserved_ram_mb"),
      reservedDiskStorageMb = rs.int("reserved_disk_storage_mb"),
      nodeHostname = rs.string("node_hostname"),
      nodeOs = rs.stringOpt("node_os"),
      nodeAgentVersion = rs.stringOpt("node_agent_version"),
      lastHeartbeatAt = rs.timestampOpt("last_heartbeat_at").map(_.toInstant),
      enrolledAt = rs
        .timestampOpt("enrolled_at")
        .map(_.toInstant)
        .getOrElse(Instant.now()),
      decommissionedAt = rs.timestampOpt("decommissioned_at").map(_.toInstant),
      createdAt =
        rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now())
    )
