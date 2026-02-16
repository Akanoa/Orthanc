package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

final case class Account(
    id: UUID,
    userHandle: Array[Byte],
    isActive: Boolean,
    createdAt: Instant,
    updatedAt: Instant
)
