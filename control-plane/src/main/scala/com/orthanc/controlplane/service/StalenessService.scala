package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{AuditAction, ResourceType}
import com.orthanc.controlplane.repository.{AuditRepository, NodeRegistrationRepository}
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.{Duration, Instant}
import java.util.UUID
import scala.concurrent.duration.FiniteDuration

class StalenessService(
    registrationRepository: NodeRegistrationRepository,
    auditRepository: AuditRepository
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

  private def formatDuration(d: Duration): String =
    val totalSeconds = d.getSeconds
    if totalSeconds < 60 then s"${totalSeconds}s"
    else if totalSeconds < 3600 then s"${totalSeconds / 60}m ${totalSeconds % 60}s"
    else s"${totalSeconds / 3600}h ${(totalSeconds % 3600) / 60}m"
