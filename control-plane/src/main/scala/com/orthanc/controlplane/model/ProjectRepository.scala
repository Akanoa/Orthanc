package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder, HCursor, Json}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

import java.time.Instant
import java.util.UUID

/** Domain model for a project git repository registration.
  * Encrypted credential fields are NOT stored in this model —
  * they are handled by EncryptionService during read/write.
  */
final case class ProjectRepositoryEntity(
    id: UUID,
    projectId: UUID,
    label: String,
    repositoryUrl: String,
    credentialType: String,
    updatedBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)

/** API response model — secrets are never included. */
final case class ProjectRepositoryResponse(
    id: UUID,
    project_id: UUID,
    label: String,
    repository_url: String,
    credential_type: String,
    username: Option[String],
    ssh_key_fingerprint: Option[String],
    created_at: Instant,
    updated_at: Instant
)

object ProjectRepositoryResponse:
  given Encoder[ProjectRepositoryResponse] = deriveEncoder
  given Decoder[ProjectRepositoryResponse] = deriveDecoder
  given Schema[ProjectRepositoryResponse] = Schema.derived

/** Unified add-repository request (HTTPS or SSH). */
final case class AddRepositoryRequest(
    label: String,
    repository_url: String,
    credential_type: String,
    username: Option[String] = None,
    token: Option[String] = None,
    private_key: Option[String] = None,
    passphrase: Option[String] = None
)

object AddRepositoryRequest:
  given Encoder[AddRepositoryRequest] = deriveEncoder
  given Decoder[AddRepositoryRequest] = deriveDecoder
  given Schema[AddRepositoryRequest] = Schema.derived

/** Unified update-repository request (HTTPS or SSH). */
final case class UpdateRepositoryRequest(
    label: String,
    repository_url: String,
    credential_type: String,
    username: Option[String] = None,
    token: Option[String] = None,
    private_key: Option[String] = None,
    passphrase: Option[String] = None
)

object UpdateRepositoryRequest:
  given Encoder[UpdateRepositoryRequest] = deriveEncoder
  given Decoder[UpdateRepositoryRequest] = deriveDecoder
  given Schema[UpdateRepositoryRequest] = Schema.derived

/** Test connection result. */
final case class TestConnectionResponse(
    success: Boolean,
    message: String
)

object TestConnectionResponse:
  given Encoder[TestConnectionResponse] = deriveEncoder
  given Decoder[TestConnectionResponse] = deriveDecoder
  given Schema[TestConnectionResponse] = Schema.derived
