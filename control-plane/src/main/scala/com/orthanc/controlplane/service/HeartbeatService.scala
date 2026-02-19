package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.RegistrationStatus
import com.orthanc.controlplane.repository.NodeRegistrationRepository
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.{Duration, Instant}
import java.util.UUID

case class HeartbeatResult(
    acknowledged: Boolean,
    directives: List[HeartbeatDirective]
)

enum HeartbeatDirective:
  case UnenrollProject(projectId: String)

/** Service for processing node heartbeats. */
class HeartbeatService(
    registrationRepository: NodeRegistrationRepository
) extends LazyLogging:

  /** Process a heartbeat from a node (FR-006, FR-007). */
  def processHeartbeat(
      nodeId: UUID,
      projectId: UUID
  ): Either[String, HeartbeatResult] =
    DB.localTx { implicit session =>
      registrationRepository.findByIdAndProject(nodeId, projectId) match
        case None      => Left("Node not found in project")
        case Some(reg) =>
          reg.status match
            case s if s == RegistrationStatus.Decommissioned.value =>
              Left("Node is decommissioned")
            case s if s == RegistrationStatus.Stale.value =>
              // STALE → ACTIVE recovery: atomic status + heartbeat update (FR-003, FR-009)
              registrationRepository.updateStatusAndHeartbeat(
                nodeId,
                RegistrationStatus.Active.value,
                Instant.now()
              )
              val lastSeen = reg.lastHeartbeatAt.getOrElse(reg.enrolledAt)
              val staleDuration = Duration.between(lastSeen, Instant.now())
              val durationStr =
                val s = staleDuration.getSeconds
                if s < 60 then s"${s}s"
                else if s < 3600 then s"${s / 60}m ${s % 60}s"
                else s"${s / 3600}h ${(s % 3600) / 60}m"
              logger.debug(
                "Node {} in project {} transitioned STALE → ACTIVE (was stale for {})",
                nodeId,
                projectId,
                durationStr
              )
              Right(
                HeartbeatResult(
                  acknowledged = true,
                  directives = Nil
                )
              )
            case s if s == RegistrationStatus.Draining.value =>
              // Update heartbeat timestamp even for draining nodes
              registrationRepository.updateLastHeartbeat(nodeId, Instant.now())
              // Return unenroll directive (FR-007)
              Right(
                HeartbeatResult(
                  acknowledged = true,
                  directives =
                    List(HeartbeatDirective.UnenrollProject(projectId.toString))
                )
              )
            case _ =>
              registrationRepository.updateLastHeartbeat(nodeId, Instant.now())
              Right(
                HeartbeatResult(
                  acknowledged = true,
                  directives = Nil
                )
              )
    }
