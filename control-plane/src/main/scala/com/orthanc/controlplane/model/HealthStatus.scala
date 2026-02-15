package com.orthanc.controlplane.model

import io.circe.{Encoder, Decoder}
import sttp.tapir.Schema

enum HealthStatus:
  case Healthy, Degraded, Starting

object HealthStatus:
  given Schema[HealthStatus] = Schema.derivedEnumeration[HealthStatus](encode = Some {
    case HealthStatus.Healthy  => "healthy"
    case HealthStatus.Degraded => "degraded"
    case HealthStatus.Starting => "starting"
  })

  given Encoder[HealthStatus] = Encoder.encodeString.contramap {
    case HealthStatus.Healthy  => "healthy"
    case HealthStatus.Degraded => "degraded"
    case HealthStatus.Starting => "starting"
  }

  given Decoder[HealthStatus] = Decoder.decodeString.emap {
    case "healthy"  => Right(HealthStatus.Healthy)
    case "degraded" => Right(HealthStatus.Degraded)
    case "starting" => Right(HealthStatus.Starting)
    case other      => Left(s"Unknown health status: $other")
  }
