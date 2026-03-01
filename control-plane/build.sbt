val PekkoVersion = "1.1.3"
val PekkoHttpVersion = "1.1.0"
val PekkoGrpcVersion = "1.1.1"
val TapirVersion = "1.11.11"
val LogbackVersion = "1.5.16"
val ScalikeJdbcVersion = "4.3.2"
val FlywayVersion = "11.3.0"
val BouncyCastleVersion = "1.83"

lazy val root = (project in file("."))
  .enablePlugins(BuildInfoPlugin, JavaAppPackaging, PekkoGrpcPlugin)
  .settings(
    name := "orthanc-control-plane",
    version := "0.1.0",
    organization := "com.orthanc",
    scalaVersion := "3.3.4",
    Compile / mainClass := Some("com.orthanc.controlplane.Main"),
    // Prevent GenerateCa from being packaged as a second binary by native-packager.
    // Clever Cloud picks the first binary alphabetically, which would be generate-ca.
    Compile / discoveredMainClasses := Seq("com.orthanc.controlplane.Main"),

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

      // Pekko Cluster (Cluster Singleton for staleness sweep — feature 036)
      "org.apache.pekko" %% "pekko-cluster-typed" % PekkoVersion,

      // pekko-discovery: pekko-grpc-runtime pulls 1.1.2 transitively;
      // pin to PekkoVersion to satisfy Pekko's same-version check.
      "org.apache.pekko" %% "pekko-discovery" % PekkoVersion,

      // Pekko gRPC runtime (explicit dep ensures classpath availability
      // even when codegen is skipped on Windows)
      "org.apache.pekko" %% "pekko-grpc-runtime" % PekkoGrpcVersion,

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

      // Bouncy Castle (X.509 certificate generation for node enrollment)
      "org.bouncycastle" % "bcpkix-jdk18on" % BouncyCastleVersion,
      "org.bouncycastle" % "bcprov-jdk18on" % BouncyCastleVersion,

      // Test
      "org.apache.pekko" %% "pekko-http-testkit" % PekkoHttpVersion % Test,
      "org.apache.pekko" %% "pekko-stream-testkit" % PekkoVersion % Test,
      "org.apache.pekko" %% "pekko-testkit" % PekkoVersion % Test,
      "org.scalatest" %% "scalatest" % "3.2.19" % Test
    ),

    // Pekko gRPC settings — generates Scala service handlers for Pekko HTTP integration
    // Server Power APIs enable Metadata access in service implementations
    pekkoGrpcGeneratedSources := Seq(PekkoGrpc.Server),
    pekkoGrpcGeneratedLanguages := Seq(PekkoGrpc.Scala),
    pekkoGrpcCodeGeneratorSettings += "server_power_apis",

    // Proto sources live in the shared proto/ directory at repo root
    Compile / PB.protoSources := Seq(
      baseDirectory.value / ".." / "proto"
    ),

    // Pekko gRPC codegen — generated sources in src/main/scala-protobuf/ (gitignored).
    // Windows: pekko-grpc codegen may fail due to path issues.
    // Regenerate via Docker when proto files change:
    //   docker run --rm -v "//f/Projets/Lab/Rust/orthanc:/workspace" -w //workspace/control-plane \
    //     eclipse-temurin:21-jdk-jammy bash -c "apt-get update -qq && apt-get install -y -qq curl git > /dev/null 2>&1 && \
    //     curl -fsSL 'https://github.com/sbt/sbt/releases/download/v1.10.7/sbt-1.10.7.tgz' | tar xz -C /usr/local && \
    //     ln -s /usr/local/sbt/bin/sbt /usr/local/bin/sbt && sbt compile"
    // On Linux (CI), pekko-grpc runs codegen automatically during compilation.
    // On Windows: use hand-written stubs from scala-protobuf/ (codegen skipped).
    // On Linux: pekko-grpc generates code automatically — exclude scala-protobuf/ to avoid duplicates.
    Compile / unmanagedSourceDirectories := {
      val dirs = (Compile / unmanagedSourceDirectories).value
      if (sys.props("os.name").toLowerCase.contains("win"))
        dirs :+ (baseDirectory.value / "src" / "main" / "scala-protobuf")
      else
        dirs
    },

    // Skip codegen on Windows — use Docker to regenerate.
    // On Linux, pekko-grpc plugin injects its own PB.targets automatically.
    Compile / PB.targets ~= { targets =>
      if (sys.props("os.name").toLowerCase.contains("win")) Nil
      else targets
    }
  )
