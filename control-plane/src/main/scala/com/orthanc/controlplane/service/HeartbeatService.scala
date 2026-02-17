package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.RegistrationStatus
import com.orthanc.controlplane.repository.NodeRegistrationRepository
import com.typesafe.scalalogging.LazyLogging
import scalikejdbc.*

import java.time.Instant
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
