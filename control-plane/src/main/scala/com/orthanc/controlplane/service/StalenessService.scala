package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{AuditAction, ResourceType}
import com.orthanc.controlplane.repository.{AuditRepository, NodeRegistrationRepository, ProjectRepository}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.{Duration, Instant}
import java.util.UUID
import scala.concurrent.duration.FiniteDuration

class StalenessService(
    registrationRepository: NodeRegistrationRepository,
    auditRepository: AuditRepository,
    projectRepository: ProjectRepository
) extends LazyLogging:

  private val systemActorId: UUID = UUID.fromString("00000000-0000-0000-0000-000000000000")

  /** Sweep all ACTIVE nodes whose heartbeat (or enrollment time) has exceeded
    * the threshold, transitioning them to STALE. Returns the count of
    * transitioned nodes.
    */
  def sweepStaleNodes(threshold: FiniteDuration): Int =
    val thresholdTime = Instant.now().minus(java.time.Duration.ofMillis(threshold.toMillis))
    val transitions = DB.localTx { implicit session =>
      registrationRepository.markStaleNodes(thresholdTime)
    }
    transitions.foreach { t =>
      val lastSeen = t.lastHeartbeatAt.getOrElse(t.enrolledAt)
      val staleDuration = Duration.between(lastSeen, Instant.now())
      logger.debug(
        "Node {} in project {} transitioned ACTIVE → STALE (last heartbeat {} ago)",
        t.nodeId,
        t.projectId,
        formatDuration(staleDuration)
      )
    }
    transitions.size

  /** Sweep all DRAINING nodes whose heartbeat (or enrollment time) has exceeded
    * the threshold, transitioning them to DECOMMISSIONED. Creates an audit
    * entry for each transition. Returns the count of decommissioned nodes.
    */
  def sweepDrainingNodes(threshold: FiniteDuration): Int =
    val thresholdTime = Instant.now().minus(java.time.Duration.ofMillis(threshold.toMillis))
    val transitions = DB.localTx { implicit session =>
      val results = registrationRepository.markDrainingAsDecommissioned(thresholdTime)
      results.foreach { t =>
        auditRepository.insert(
          actorId = systemActorId,
          tenantId = t.tenantId,
          action = AuditAction.NodeDecommissioned.value,
          resourceType = ResourceType.Node.value,
          resourceId = t.nodeId,
          details = Some(s"""{"project_id":"${t.projectId}","trigger":"auto_decommission_silent"}""")
        )
      }
      results
    }
    transitions.foreach { t =>
      val lastSeen = t.lastHeartbeatAt.getOrElse(t.enrolledAt)
      val silentDuration = Duration.between(lastSeen, Instant.now())
      logger.info(
        "Node {} in project {} auto-decommissioned: DRAINING → DECOMMISSIONED (silent for {})",
        t.nodeId,
        t.projectId,
        formatDuration(silentDuration)
      )
    }
    transitions.size

  /** Sweep all PENDING_DELETION projects that have no remaining
    * non-decommissioned project-scoped nodes, transitioning them to DELETED.
    * Returns the count of soft-deleted projects.
    */
  def sweepPendingDeletionProjects(): Int =
    val finalized = DB.localTx { implicit session =>
      val results =
        sql"""UPDATE projects SET status = 'DELETED', deleted_at = now(), updated_at = now()
              WHERE status = 'PENDING_DELETION'
                AND id NOT IN (
                  SELECT DISTINCT project_id FROM node_registrations
                  WHERE enrollment_scope = 'PROJECT'
                    AND status != 'DECOMMISSIONED'
                )
              RETURNING id, tenant_id"""
          .map(rs =>
            (
              UUID.fromString(rs.string("id")),
              UUID.fromString(rs.string("tenant_id"))
            )
          )
          .list
          .apply()
      results.foreach { case (projectId, tenantId) =>
        auditRepository.insert(
          actorId = systemActorId,
          tenantId = Some(tenantId),
          action = AuditAction.ProjectSoftDeleted.value,
          resourceType = ResourceType.Project.value,
          resourceId = projectId,
          details = Some("""{"trigger":"sweep_all_nodes_decommissioned"}""")
        )
      }
      results
    }
    finalized.foreach { case (projectId, _) =>
      logger.info(
        "Project {} auto-finalized: PENDING_DELETION → DELETED (all nodes decommissioned)",
        projectId
      )
    }
    finalized.size

  private def formatDuration(d: Duration): String =
    val totalSeconds = d.getSeconds
    if totalSeconds < 60 then s"${totalSeconds}s"
    else if totalSeconds < 3600 then s"${totalSeconds / 60}m ${totalSeconds % 60}s"
    else s"${totalSeconds / 3600}h ${(totalSeconds % 3600) / 60}m"
