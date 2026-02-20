package com.orthanc.controlplane.config

import com.typesafe.config.Config
import com.typesafe.scalalogging.LazyLogging
import scala.concurrent.duration.{DurationLong, FiniteDuration}

final case class DbConfig(
    host: String,
    port: Int,
    name: String,
    user: String,
    password: String
):
  def jdbcUrl: String = s"jdbc:postgresql://$host:$port/$name"

final case class WebAuthnConfig(
    rpId: String,
    rpName: String
):
  def origin: String =
    if rpId == "localhost" then "http://localhost:8080"
    else s"https://$rpId"

final case class GrpcConfig(
    host: String,
    port: Int,
    serverName: String
)

final case class CaConfig(
    keyPath: String,
    certPath: String,
    keyPem: Option[String],
    certPem: Option[String]
)

final case class EncryptionConfig(key: Option[String])

final case class StalenessConfig(
    threshold: FiniteDuration,
    sweepInterval: FiniteDuration,
    drainingDecommissionThreshold: FiniteDuration
)

final case class AppConfig(
    httpHost: String,
    httpPort: Int,
    grpc: GrpcConfig,
    shutdownTimeout: FiniteDuration,
    db: DbConfig,
    webauthn: WebAuthnConfig,
    ca: CaConfig,
    encryption: EncryptionConfig,
    staleness: StalenessConfig
)

object AppConfig extends LazyLogging:
  def load(config: Config): AppConfig =
    val orthanc = config.getConfig("orthanc")

    AppConfig(
      httpHost = orthanc.getString("http.host"),
      httpPort = orthanc.getInt("http.port"),
      grpc = GrpcConfig(
        host = orthanc.getString("grpc.host"),
        port = orthanc.getInt("grpc.port"),
        serverName = orthanc.getString("grpc.server-name")
      ),
      shutdownTimeout = orthanc.getDuration("shutdown.timeout").toMillis.millis,
      db = DbConfig(
        host = orthanc.getString("db.host"),
        port = orthanc.getInt("db.port"),
        name = orthanc.getString("db.name"),
        user = orthanc.getString("db.user"),
        password = orthanc.getString("db.password")
      ),
      webauthn = WebAuthnConfig(
        rpId = orthanc.getString("webauthn.rp-id"),
        rpName = orthanc.getString("webauthn.rp-name")
      ),
      ca = CaConfig(
        keyPath = orthanc.getString("ca.key-path"),
        certPath = orthanc.getString("ca.cert-path"),
        keyPem =
          if orthanc.hasPath("ca.key-pem") then
            Some(orthanc.getString("ca.key-pem"))
          else None,
        certPem =
          if orthanc.hasPath("ca.cert-pem") then
            Some(orthanc.getString("ca.cert-pem"))
          else None
      ),
      encryption = EncryptionConfig(
        key =
          if orthanc.hasPath("encryption.key") then
            Some(orthanc.getString("encryption.key"))
          else None
      ),
      staleness = StalenessConfig(
        threshold = orthanc.getDuration("staleness.threshold").toMillis.millis,
        sweepInterval = orthanc.getDuration("staleness.sweep-interval").toMillis.millis,
        drainingDecommissionThreshold = orthanc.getDuration("staleness.draining-decommission-threshold").toMillis.millis
      )
    )
