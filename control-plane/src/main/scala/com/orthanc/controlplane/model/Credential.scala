package com.orthanc.controlplane.model

import java.time.Instant
import java.util.UUID

final case class Credential(
    id: UUID,
    accountId: UUID,
    credentialId: Array[Byte],
    publicKeyCose: Array[Byte],
    signCount: Long,
    nickname: Option[String],
    isDiscoverable: Boolean,
    createdAt: Instant,
    lastUsedAt: Option[Instant]
)
