package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.NodeRegistrationRepository
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.{Duration, Instant}
import scala.concurrent.duration.FiniteDuration

class StalenessService(
    registrationRepository: NodeRegistrationRepository
) extends LazyLogging:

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

  private def formatDuration(d: Duration): String =
    val totalSeconds = d.getSeconds
    if totalSeconds < 60 then s"${totalSeconds}s"
    else if totalSeconds < 3600 then s"${totalSeconds / 60}m ${totalSeconds % 60}s"
    else s"${totalSeconds / 3600}h ${(totalSeconds % 3600) / 60}m"
