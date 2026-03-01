package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

import java.time.Instant
import java.util.UUID

/** Domain model for a project agent (instance of a role with a specific provider). */
final case class AgentEntity(
    id: UUID,
    projectId: UUID,
    roleId: UUID,
    providerId: UUID,
    personaName: String,
    createdBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)

/** API response model for an agent (includes role and provider labels). */
final case class AgentResponse(
    id: UUID,
    project_id: UUID,
    role_id: UUID,
    role_label: String,
    provider_id: UUID,
    provider_label: String,
    persona_name: String,
    created_at: Instant,
    updated_at: Instant
)

object AgentResponse:
  given Encoder[AgentResponse] = deriveEncoder
  given Decoder[AgentResponse] = deriveDecoder
  given Schema[AgentResponse] = Schema.derived

/** Request to create an agent. */
final case class CreateAgentRequest(
    role_id: UUID,
    provider_id: UUID,
    persona_name: Option[String] = None
)

object CreateAgentRequest:
  given Encoder[CreateAgentRequest] = deriveEncoder
  given Decoder[CreateAgentRequest] = deriveDecoder
  given Schema[CreateAgentRequest] = Schema.derived

/** Request to update an agent. */
final case class UpdateAgentRequest(
    persona_name: Option[String] = None,
    provider_id: Option[UUID] = None
)

object UpdateAgentRequest:
  given Encoder[UpdateAgentRequest] = deriveEncoder
  given Decoder[UpdateAgentRequest] = deriveDecoder
  given Schema[UpdateAgentRequest] = Schema.derived
