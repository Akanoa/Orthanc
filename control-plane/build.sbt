val PekkoVersion = "1.1.3"
val PekkoHttpVersion = "1.1.0"
val TapirVersion = "1.11.11"
val LogbackVersion = "1.5.16"
val ScalikeJdbcVersion = "4.3.2"
val FlywayVersion = "11.3.0"
val BouncyCastleVersion = "1.83"

lazy val root = (project in file("."))
  .enablePlugins(BuildInfoPlugin, JavaAppPackaging)
  .settings(
    name := "orthanc-control-plane",
    version := "0.1.0",
    organization := "com.orthanc",
    scalaVersion := "3.3.4",
    Compile / mainClass := Some("com.orthanc.controlplane.Main"),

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

    // Integration tests share a single PostgreSQL database — run sequentially
    // to avoid cross-suite truncation races in beforeEach
    Test / parallelExecution := false,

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
      "org.apache.pekko" %% "pekko-http-cors" % PekkoHttpVersion,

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

      // ScalaPB runtime (proto message classes)
      // The "protobuf" config extracts google/protobuf/*.proto well-known types for protoc
      "com.thesamet.scalapb" %% "scalapb-runtime" % scalapb.compiler.Version.scalapbVersion % "compile;protobuf",
      "com.thesamet.scalapb" %% "scalapb-runtime-grpc" % scalapb.compiler.Version.scalapbVersion,

      // gRPC (Netty transport for gRPC server)
      "io.grpc" % "grpc-netty-shaded" % scalapb.compiler.Version.grpcJavaVersion,
      "io.grpc" % "grpc-services" % scalapb.compiler.Version.grpcJavaVersion,

      // Bouncy Castle (X.509 certificate generation for node enrollment)
      "org.bouncycastle" % "bcpkix-jdk18on" % BouncyCastleVersion,
      "org.bouncycastle" % "bcprov-jdk18on" % BouncyCastleVersion,

      // Test
      "org.apache.pekko" %% "pekko-http-testkit" % PekkoHttpVersion % Test,
      "org.apache.pekko" %% "pekko-stream-testkit" % PekkoVersion % Test,
      "org.apache.pekko" %% "pekko-testkit" % PekkoVersion % Test,
      "org.scalatest" %% "scalatest" % "3.2.19" % Test
    ),

    // ScalaPB proto codegen — generate Scala case classes + gRPC service stubs
    // Generated sources live in src/main/scala-protobuf/ (gitignored, regenerated on Linux/CI).
    // Windows: sbt-protoc's JVM code generator plugin fails due to path issues.
    // Regenerate via Docker when proto files change:
    //   docker run --rm -v "//f/Projets/Lab/Rust/orthanc:/workspace" -w //workspace/control-plane \
    //     eclipse-temurin:21-jdk-jammy bash -c "apt-get update -qq && apt-get install -y -qq curl git > /dev/null 2>&1 && \
    //     curl -fsSL 'https://github.com/sbt/sbt/releases/download/v1.10.7/sbt-1.10.7.tgz' | tar xz -C /usr/local && \
    //     ln -s /usr/local/sbt/bin/sbt /usr/local/bin/sbt && sbt 'Compile / protocGenerate'"
    // On Linux (CI), protoc runs and overwrites src/main/scala-protobuf/ during compilation.
    Compile / unmanagedSourceDirectories += baseDirectory.value / "src" / "main" / "scala-protobuf",
    Compile / PB.targets := {
      if (sys.props("os.name").toLowerCase.contains("win"))
        Nil // Skip on Windows; use Docker to regenerate
      else
        Seq(
          scalapb
            .gen() -> baseDirectory.value / "src" / "main" / "scala-protobuf"
        )
    },
    Compile / PB.protoSources := Seq(
      baseDirectory.value / ".." / "proto"
    )
  )
