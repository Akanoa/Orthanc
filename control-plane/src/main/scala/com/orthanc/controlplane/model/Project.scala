package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

final case class Project(
    id: UUID,
    tenantId: UUID,
    name: String,
    ownerId: UUID,
    status: String = "ACTIVE",
    deletionRequestedAt: Option[Instant] = None,
    deletionRequestedBy: Option[UUID] = None,
    deletedAt: Option[Instant] = None,
    createdAt: Instant,
    updatedAt: Instant
)
