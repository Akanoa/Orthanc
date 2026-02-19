package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

enum RegistrationStatus(val value: String):
  case Active extends RegistrationStatus("ACTIVE")
  case Draining extends RegistrationStatus("DRAINING")
  case Decommissioned extends RegistrationStatus("DECOMMISSIONED")
  case Stale extends RegistrationStatus("STALE")

/** Aggregated resource reservations for a hostname across all active enrollments. */
final case class AggregatedReservations(
    cpuCores: Double,
    ramMb: Long,
    diskStorageMb: Int
)

final case class NodeRegistration(
    id: UUID,
    projectId: UUID,
    tenantId: Option[UUID],
    enrollmentScope: String,
    enrollmentTokenId: UUID,
    status: String,
    reservedCpuCores: Double,
    reservedRamMb: Long,
    reservedDiskStorageMb: Int,
    nodeHostname: String,
    nodeOs: Option[String],
    nodeAgentVersion: Option[String],
    lastHeartbeatAt: Option[Instant],
    enrolledAt: Instant,
    decommissionedAt: Option[Instant],
    createdAt: Instant
)
