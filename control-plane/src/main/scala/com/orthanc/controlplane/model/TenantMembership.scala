package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

final case class TenantMembership(
    id: UUID,
    accountId: UUID,
    tenantId: UUID,
    role: TenantRole,
    displayName: Option[String],
    joinedAt: Instant,
    roleChangedAt: Option[Instant]
)
