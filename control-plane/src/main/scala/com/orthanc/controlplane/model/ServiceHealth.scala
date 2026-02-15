package com.orthanc.controlplane.model

import io.circe.{Encoder, Decoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

final case class ServiceHealth(
  status: HealthStatus,
  serviceName: String,
  version: String
)

object ServiceHealth:
  given Encoder[ServiceHealth] = deriveEncoder
  given Decoder[ServiceHealth] = deriveDecoder
  given Schema[ServiceHealth] = Schema.derived
