package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

enum TokenStatus(val value: String):
  case Active extends TokenStatus("ACTIVE")
  case Expired extends TokenStatus("EXPIRED")
  case Revoked extends TokenStatus("REVOKED")
  case Exhausted extends TokenStatus("EXHAUSTED")

enum TokenUsageMode(val value: String):
  case SingleUse extends TokenUsageMode("SINGLE_USE")
  case MultiUse extends TokenUsageMode("MULTI_USE")

final case class EnrollmentToken(
    id: UUID,
    projectId: Option[UUID],
    tenantId: Option[UUID],
    enrollmentScope: String,
    secretHash: Array[Byte],
    usageMode: String,
    maxUses: Int,
    usageCount: Int,
    status: String,
    requestedCpuCores: Double,
    requestedRamMb: Long,
    requestedDiskStorageMb: Int,
    label: Option[String],
    expiresAt: Instant,
    createdBy: UUID,
    createdAt: Instant
)
