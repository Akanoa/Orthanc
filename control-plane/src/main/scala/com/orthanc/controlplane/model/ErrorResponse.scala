package com.orthanc.controlplane.model

import io.circe.{Encoder, Decoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

final case class ErrorResponse(
  status: Int,
  error: String,
  message: String
)

object ErrorResponse:
  given Encoder[ErrorResponse] = deriveEncoder
  given Decoder[ErrorResponse] = deriveDecoder
  given Schema[ErrorResponse] = Schema.derived
