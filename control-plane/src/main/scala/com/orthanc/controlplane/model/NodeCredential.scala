package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

enum CredentialStatus(val value: String):
  case Active extends CredentialStatus("ACTIVE")
  case GracePeriod extends CredentialStatus("GRACE_PERIOD")
  case Revoked extends CredentialStatus("REVOKED")

final case class NodeCredential(
    id: UUID,
    nodeRegistrationId: UUID,
    certificateSerial: String,
    certificateFingerprint: Array[Byte],
    status: String,
    issuedAt: Instant,
    graceDeadline: Option[Instant],
    revokedAt: Option[Instant],
    replacedBy: Option[UUID]
)
