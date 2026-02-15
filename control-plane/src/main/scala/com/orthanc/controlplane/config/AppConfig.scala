package com.orthanc.controlplane.config

import com.typesafe.config.Config
import scala.concurrent.duration.{DurationLong, FiniteDuration}

final case class AppConfig(
  httpHost: String,
  httpPort: Int,
  shutdownTimeout: FiniteDuration
)

object AppConfig:
  def load(config: Config): AppConfig =
    val orthanc = config.getConfig("orthanc")
    AppConfig(
      httpHost = orthanc.getString("http.host"),
      httpPort = orthanc.getInt("http.port"),
      shutdownTimeout = orthanc.getDuration("shutdown.timeout").toMillis.millis
    )
