package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

enum InvitationState(val value: String):
  case Pending extends InvitationState("PENDING")
  case Accepted extends InvitationState("ACCEPTED")
  case Declined extends InvitationState("DECLINED")
  case Expired extends InvitationState("EXPIRED")
  case Revoked extends InvitationState("REVOKED")

object InvitationState:
  def fromString(s: String): Option[InvitationState] = s.toUpperCase match
    case "PENDING"  => Some(Pending)
    case "ACCEPTED" => Some(Accepted)
    case "DECLINED" => Some(Declined)
    case "EXPIRED"  => Some(Expired)
    case "REVOKED"  => Some(Revoked)
    case _          => None

final case class Invitation(
    id: UUID,
    tenantId: UUID,
    inviterId: UUID,
    inviteeId: UUID,
    state: InvitationState,
    createdAt: Instant,
    expiresAt: Instant,
    respondedAt: Option[Instant],
    revokedBy: Option[UUID],
    revokedAt: Option[Instant]
)
