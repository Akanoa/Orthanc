package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema
import java.time.Instant
import java.util.UUID

final case class ConversationEntity(
    id: UUID,
    projectId: UUID,
    agentId: UUID,
    createdBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)

final case class ConversationResponse(
    id: UUID,
    project_id: UUID,
    agent_id: UUID,
    created_at: Instant,
    updated_at: Instant
)

object ConversationResponse:
  given Encoder[ConversationResponse] = deriveEncoder
  given Decoder[ConversationResponse] = deriveDecoder
  given Schema[ConversationResponse] = Schema.derived
