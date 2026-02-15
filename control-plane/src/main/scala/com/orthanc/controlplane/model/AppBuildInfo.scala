package com.orthanc.controlplane.model

import io.circe.{Encoder, Decoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema

final case class AppBuildInfo(
  version: String,
  buildTimestamp: String,
  scalaVersion: String,
  sbtVersion: String,
  jvmVersion: String
)

object AppBuildInfo:
  given Encoder[AppBuildInfo] = deriveEncoder
  given Decoder[AppBuildInfo] = deriveDecoder
  given Schema[AppBuildInfo] = Schema.derived

  def current: AppBuildInfo = AppBuildInfo(
    version = com.orthanc.controlplane.BuildInfo.version,
    buildTimestamp = com.orthanc.controlplane.BuildInfo.buildTimestamp,
    scalaVersion = com.orthanc.controlplane.BuildInfo.scalaVersion,
    sbtVersion = com.orthanc.controlplane.BuildInfo.sbtVersion,
    jvmVersion = System.getProperty("java.version")
  )
