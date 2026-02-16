package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

final case class Project(
    id: UUID,
    tenantId: UUID,
    name: String,
    ownerId: UUID,
    createdAt: Instant,
    updatedAt: Instant
)
