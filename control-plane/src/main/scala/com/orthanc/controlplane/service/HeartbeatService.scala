package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{AuditAction, RegistrationStatus, ResourceType}
import com.orthanc.controlplane.repository.{AuditRepository, NodeRegistrationRepository}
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
  case DecommissionConfirmed(projectId: String)

/** Service for processing node heartbeats. */
class HeartbeatService(
    registrationRepository: NodeRegistrationRepository,
    auditRepository: AuditRepository
) extends LazyLogging:

  // System actor ID for audit entries triggered by heartbeat (not a human action)
  private val systemActorId: UUID = UUID.fromString("00000000-0000-0000-0000-000000000000")

  /** Process a heartbeat from a node (FR-006, FR-007, FR-001, FR-003). */
  def processHeartbeat(
      nodeId: UUID,
      projectId: UUID,
      drainComplete: Boolean = false
  ): Either[String, HeartbeatResult] =
    DB.localTx { implicit session =>
      registrationRepository.findByIdAndProject(nodeId, projectId) match
        case None      => Left("Node not found in project")
        case Some(reg) =>
          reg.status match
            case s if s == RegistrationStatus.Decommissioned.value =>
              // FR-003: Return decommission-confirmed directive (idempotent)
              Right(
                HeartbeatResult(
                  acknowledged = true,
                  directives =
                    List(HeartbeatDirective.DecommissionConfirmed(projectId.toString))
                )
              )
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
              registrationRepository.updateLastHeartbeat(nodeId, Instant.now())
              if drainComplete then
                // FR-001: DRAINING → DECOMMISSIONED transition
                registrationRepository.updateStatusWithDecommission(
                  nodeId,
                  RegistrationStatus.Decommissioned.value,
                  Instant.now()
                )
                // FR-008: Audit entry
                auditRepository.insert(
                  actorId = systemActorId,
                  tenantId = reg.tenantId,
                  action = AuditAction.NodeDecommissioned.value,
                  resourceType = ResourceType.Node.value,
                  resourceId = nodeId,
                  details = Some(s"""{"project_id":"$projectId"}""")
                )
                logger.info(
                  "Node {} in project {} transitioned DRAINING → DECOMMISSIONED",
                  nodeId,
                  projectId
                )
                Right(
                  HeartbeatResult(
                    acknowledged = true,
                    directives =
                      List(HeartbeatDirective.DecommissionConfirmed(projectId.toString))
                  )
                )
              else
                // Still draining — return unenroll directive (FR-007)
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
