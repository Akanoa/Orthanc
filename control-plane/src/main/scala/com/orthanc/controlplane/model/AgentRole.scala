package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

import java.time.Instant
import java.util.UUID

/** Domain model for a project agent role. */
final case class AgentRoleEntity(
    id: UUID,
    projectId: UUID,
    label: String,
    personaName: String,
    defaultContext: Option[String],
    updatedBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)

/** API response model for a role (includes provider usage count, spawn targets, and permissions). */
final case class AgentRoleResponse(
    id: UUID,
    project_id: UUID,
    label: String,
    persona_name: String,
    default_context: Option[String],
    provider_count: Int,
    spawn_targets: List[AgentRoleSummary] = List.empty,
    permissions: List[String] = List.empty,
    created_at: Instant,
    updated_at: Instant
)

object AgentRoleResponse:
  given Encoder[AgentRoleResponse] = deriveEncoder
  given Decoder[AgentRoleResponse] = deriveDecoder
  given Schema[AgentRoleResponse] = Schema.derived

/** Lightweight role summary embedded in provider responses (id + label only). */
final case class AgentRoleSummary(
    id: UUID,
    label: String
)

object AgentRoleSummary:
  given Encoder[AgentRoleSummary] = deriveEncoder
  given Decoder[AgentRoleSummary] = deriveDecoder
  given Schema[AgentRoleSummary] = Schema.derived

/** Add-role request. */
final case class AddAgentRoleRequest(
    label: String,
    persona_name: Option[String] = None,
    default_context: Option[String] = None,
    spawn_target_ids: Option[List[UUID]] = None,
    permission_ids: Option[List[String]] = None
)

object AddAgentRoleRequest:
  given Encoder[AddAgentRoleRequest] = deriveEncoder
  given Decoder[AddAgentRoleRequest] = deriveDecoder
  given Schema[AddAgentRoleRequest] = Schema.derived

/** Update-role request (all fields optional). */
final case class UpdateAgentRoleRequest(
    label: Option[String] = None,
    persona_name: Option[String] = None,
    default_context: Option[String] = None,
    spawn_target_ids: Option[List[UUID]] = None,
    permission_ids: Option[List[String]] = None
)

object UpdateAgentRoleRequest:
  given Encoder[UpdateAgentRoleRequest] = deriveEncoder
  given Decoder[UpdateAgentRoleRequest] = deriveDecoder
  given Schema[UpdateAgentRoleRequest] = Schema.derived

/** Summary of a provider linked to a role (for provider selector dropdown). */
final case class RoleProviderSummary(
    id: UUID,
    label: String,
    provider_type: String,
    default_model: String
)

object RoleProviderSummary:
  given Encoder[RoleProviderSummary] = deriveEncoder
  given Decoder[RoleProviderSummary] = deriveDecoder
  given Schema[RoleProviderSummary] = Schema.derived

/** API response model for a platform permission (from the global catalog). */
final case class PlatformPermissionResponse(
    id: String,
    label: String,
    description: String,
    category: String
)

object PlatformPermissionResponse:
  given Encoder[PlatformPermissionResponse] = deriveEncoder
  given Decoder[PlatformPermissionResponse] = deriveDecoder
  given Schema[PlatformPermissionResponse] = Schema.derived
