package com.orthanc.controlplane.config

import com.typesafe.config.Config

final case class AppConfig(
  httpHost: String,
  httpPort: Int
)

object AppConfig:
  def load(config: Config): AppConfig =
    val orthanc = config.getConfig("orthanc")
    AppConfig(
      httpHost = orthanc.getString("http.host"),
      httpPort = orthanc.getInt("http.port")
    )
