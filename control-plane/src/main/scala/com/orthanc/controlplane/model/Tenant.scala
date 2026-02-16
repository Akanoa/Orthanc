package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

final case class Tenant(
    id: UUID,
    name: String,
    createdBy: UUID,
    createdAt: Instant,
    updatedAt: Instant,
    deletedAt: Option[Instant] = None
)
