package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

import java.time.Instant
import java.util.UUID

/** Domain model for a project AI provider configuration.
  * Encrypted credential fields are NOT stored in this model —
  * they are handled by EncryptionService during read/write.
  */
final case class AiProviderEntity(
    id: UUID,
    projectId: UUID,
    label: String,
    providerType: String,
    endpointUrl: String,
    defaultModel: Option[String],
    updatedBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)

/** API response model — API key is masked to a boolean indicator. */
final case class AiProviderResponse(
    id: UUID,
    project_id: UUID,
    label: String,
    provider_type: String,
    endpoint_url: String,
    default_model: Option[String],
    has_api_key: Boolean,
    created_at: Instant,
    updated_at: Instant
)

object AiProviderResponse:
  given Encoder[AiProviderResponse] = deriveEncoder
  given Decoder[AiProviderResponse] = deriveDecoder
  given Schema[AiProviderResponse] = Schema.derived

/** Add-provider request. */
final case class AddAiProviderRequest(
    label: String,
    provider_type: String,
    endpoint_url: String,
    api_key: Option[String] = None,
    default_model: Option[String] = None
)

object AddAiProviderRequest:
  given Encoder[AddAiProviderRequest] = deriveEncoder
  given Decoder[AddAiProviderRequest] = deriveDecoder
  given Schema[AddAiProviderRequest] = Schema.derived

/** Update-provider request (all fields optional). */
final case class UpdateAiProviderRequest(
    label: Option[String] = None,
    endpoint_url: Option[String] = None,
    api_key: Option[String] = None,
    default_model: Option[String] = None
)

object UpdateAiProviderRequest:
  given Encoder[UpdateAiProviderRequest] = deriveEncoder
  given Decoder[UpdateAiProviderRequest] = deriveDecoder
  given Schema[UpdateAiProviderRequest] = Schema.derived

/** Connectivity test result with optional model list. */
final case class AiProviderTestConnectionResponse(
    success: Boolean,
    message: String,
    models: Option[List[String]] = None
)

object AiProviderTestConnectionResponse:
  given Encoder[AiProviderTestConnectionResponse] = deriveEncoder
  given Decoder[AiProviderTestConnectionResponse] = deriveDecoder
  given Schema[AiProviderTestConnectionResponse] = Schema.derived

/** Model listing response. */
final case class AiProviderListModelsResponse(
    models: List[String]
)

object AiProviderListModelsResponse:
  given Encoder[AiProviderListModelsResponse] = deriveEncoder
  given Decoder[AiProviderListModelsResponse] = deriveDecoder
  given Schema[AiProviderListModelsResponse] = Schema.derived
