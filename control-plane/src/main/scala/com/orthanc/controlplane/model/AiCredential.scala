package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

import java.time.Instant
import java.util.UUID

/** Domain model for a project AI credential (no encrypted key). */
final case class AiCredentialEntity(
    id: UUID,
    projectId: UUID,
    label: String,
    providerType: String,
    endpointUrl: String,
    updatedBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)

/** API response model — API key is masked to a boolean indicator. */
final case class AiCredentialResponse(
    id: UUID,
    project_id: UUID,
    label: String,
    provider_type: String,
    endpoint_url: String,
    has_api_key: Boolean,
    provider_count: Int,
    created_at: Instant,
    updated_at: Instant
)

object AiCredentialResponse:
  given Encoder[AiCredentialResponse] = deriveEncoder
  given Decoder[AiCredentialResponse] = deriveDecoder
  given Schema[AiCredentialResponse] = Schema.derived

/** Add-credential request. */
final case class AddAiCredentialRequest(
    label: String,
    provider_type: String,
    endpoint_url: String,
    api_key: Option[String] = None
)

object AddAiCredentialRequest:
  given Encoder[AddAiCredentialRequest] = deriveEncoder
  given Decoder[AddAiCredentialRequest] = deriveDecoder
  given Schema[AddAiCredentialRequest] = Schema.derived

/** Update-credential request (all fields optional; provider_type is immutable). */
final case class UpdateAiCredentialRequest(
    label: Option[String] = None,
    endpoint_url: Option[String] = None,
    api_key: Option[String] = None
)

object UpdateAiCredentialRequest:
  given Encoder[UpdateAiCredentialRequest] = deriveEncoder
  given Decoder[UpdateAiCredentialRequest] = deriveDecoder
  given Schema[UpdateAiCredentialRequest] = Schema.derived
