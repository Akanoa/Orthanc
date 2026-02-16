val PekkoVersion = "1.1.3"
val PekkoHttpVersion = "1.1.0"
val TapirVersion = "1.11.11"
val LogbackVersion = "1.5.16"
val ScalikeJdbcVersion = "4.3.2"
val FlywayVersion = "11.3.0"

lazy val root = (project in file("."))
  .enablePlugins(BuildInfoPlugin, JavaAppPackaging)
  .settings(
    name := "orthanc-control-plane",
    version := "0.1.0",
    organization := "com.orthanc",
    scalaVersion := "3.3.4",

    scalacOptions ++= Seq(
      "-encoding",
      "utf-8",
      "-deprecation",
      "-feature",
      "-unchecked",
      "-explain",
      "-Xmax-inlines",
      "64"
    ),

    // BuildInfo plugin — injects version, build time, etc. at compile time
    buildInfoKeys := Seq[BuildInfoKey](
      name,
      version,
      scalaVersion,
      sbtVersion,
      "gitCommitHash" -> scala.sys.process
        .Process("git rev-parse --short HEAD")
        .!!
        .trim
    ),
    buildInfoPackage := "com.orthanc.controlplane",

    // Fork the JVM for `sbt run` so that Ctrl+C triggers a clean SIGTERM
    // instead of sbt interrupting its own background thread
    run / fork := true,
    run / javaOptions ++= {
      val base = Seq("-Dslf4j.internal.verbosity=ERROR")
      // JDK 24+ deprecates sun.misc.Unsafe; suppress the warning if supported
      val jdkVersion = try { sys.props("java.specification.version").toInt }
      catch { case _: Exception => 0 }
      if (jdkVersion >= 24) base :+ "--sun-misc-unsafe-memory-access=allow"
      else base
    },

    libraryDependencies ++= Seq(
      // Pekko
      "org.apache.pekko" %% "pekko-actor-typed" % PekkoVersion,
      "org.apache.pekko" %% "pekko-stream" % PekkoVersion,
      "org.apache.pekko" %% "pekko-http" % PekkoHttpVersion,

      // Tapir
      "com.softwaremill.sttp.tapir" %% "tapir-pekko-http-server" % TapirVersion,
      "com.softwaremill.sttp.tapir" %% "tapir-json-circe" % TapirVersion,
      "com.softwaremill.sttp.tapir" %% "tapir-swagger-ui-bundle" % TapirVersion,

      // WebAuthn
      "com.yubico" % "webauthn-server-core" % "2.8.1",

      // Database
      "org.scalikejdbc" %% "scalikejdbc" % ScalikeJdbcVersion,
      "org.scalikejdbc" %% "scalikejdbc-config" % ScalikeJdbcVersion,
      "org.postgresql" % "postgresql" % "42.7.5",
      "org.flywaydb" % "flyway-core" % FlywayVersion,
      "org.flywaydb" % "flyway-database-postgresql" % FlywayVersion,

      // Logging
      "ch.qos.logback" % "logback-classic" % LogbackVersion,
      "com.typesafe.scala-logging" %% "scala-logging" % "3.9.5",
      "net.logstash.logback" % "logstash-logback-encoder" % "8.0",

      // Test
      "org.apache.pekko" %% "pekko-http-testkit" % PekkoHttpVersion % Test,
      "org.apache.pekko" %% "pekko-stream-testkit" % PekkoVersion % Test,
      "org.apache.pekko" %% "pekko-testkit" % PekkoVersion % Test,
      "org.scalatest" %% "scalatest" % "3.2.19" % Test
    )
  )
