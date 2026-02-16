package com.orthanc.controlplane

import org.apache.pekko.actor.CoordinatedShutdown
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.server.Directives.*
import com.orthanc.controlplane.api.{
  ApiRoutes,
  HealthEndpoint,
  SessionEndpoints,
  VersionEndpoint,
  WebAuthnEndpoints
}
import com.orthanc.controlplane.auth.{
  ChallengeStore,
  IdentityRepository,
  SessionManager,
  WebAuthnService
}
import com.orthanc.controlplane.config.AppConfig
import com.orthanc.controlplane.model.HealthStatus
import com.typesafe.scalalogging.LazyLogging
import org.flywaydb.core.Flyway
import scalikejdbc.{ConnectionPool, ConnectionPoolSettings}

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.Duration
import scala.util.{Failure, Success}

object Main extends LazyLogging:
  def main(args: Array[String]): Unit =
    val system = ActorSystem[Nothing](Behaviors.empty, "orthanc-control-plane")
    given ActorSystem[Nothing] = system
    given ExecutionContext = system.executionContext

    val config = AppConfig.load(system.settings.config)

    // Database initialization
    ConnectionPool.singleton(
      config.db.jdbcUrl,
      config.db.user,
      config.db.password,
      ConnectionPoolSettings(
        initialSize = 2,
        maxSize = 10,
        connectionTimeoutMillis = 3000L
      )
    )
    logger.info("Database connection pool initialized")

    // Run Flyway migrations
    val flyway = Flyway
      .configure()
      .dataSource(config.db.jdbcUrl, config.db.user, config.db.password)
      .locations("classpath:db/migration")
      .load()
    val migrationsApplied = flyway.migrate()
    logger.info(
      "Flyway migrations applied: {} new",
      migrationsApplied.migrationsExecuted
    )

    val healthStatus = new AtomicReference[HealthStatus](HealthStatus.Healthy)

    // Auth infrastructure
    val identityRepository = IdentityRepository()
    val sessionManager = SessionManager()
    val challengeStore = ChallengeStore()
    val webAuthnService =
      WebAuthnService(config.webauthn, identityRepository, challengeStore)

    val healthEndpoint = HealthEndpoint(healthStatus)
    val versionEndpoint = VersionEndpoint()
    val webAuthnEndpoints = WebAuthnEndpoints(webAuthnService, sessionManager)
    val sessionEndpoints = SessionEndpoints(sessionManager)

    val allEndpoints = List(
      healthEndpoint.endpoint,
      versionEndpoint.endpoint
    ) ++ webAuthnEndpoints.endpoints ++ sessionEndpoints.endpoints
    val allRoutes = List(
      healthEndpoint.route,
      versionEndpoint.route
    ) ++ webAuthnEndpoints.routes ++ sessionEndpoints.routes

    // Static file serving for the PoC HTML page
    val staticRoute = pathEndOrSingleSlash {
      getFromResource("static/index.html")
    } ~ getFromResourceDirectory("static")

    val routes = staticRoute ~ ApiRoutes.create(allRoutes, allEndpoints)

    Http()
      .newServerAt(config.httpHost, config.httpPort)
      .bind(routes)
      .onComplete {
        case Success(binding) =>
          val address = binding.localAddress
          logger.info(
            s"Orthanc control-plane started on http://${address.getHostString}:${address.getPort}"
          )

          val classicSystem = system.classicSystem

          // Register HTTP server with CoordinatedShutdown for graceful drain
          binding.addToCoordinatedShutdown(config.shutdownTimeout)(
            classicSystem
          )

          // Close DB connection pool on shutdown
          CoordinatedShutdown(classicSystem).addTask(
            CoordinatedShutdown.PhaseBeforeActorSystemTerminate,
            "close-db-pool"
          ) { () =>
            logger.info("Closing database connection pool...")
            ConnectionPool.closeAll()
            Future.successful(org.apache.pekko.Done)
          }

          // Set health status to ShuttingDown before unbinding
          CoordinatedShutdown(classicSystem).addTask(
            CoordinatedShutdown.PhaseBeforeServiceUnbind,
            "health-status-shutting-down"
          ) { () =>
            logger.info("Shutting down Orthanc control-plane...")
            healthStatus.set(HealthStatus.ShuttingDown)
            Future.successful(org.apache.pekko.Done)
          }

        case Failure(ex) =>
          logger.error(s"Failed to bind HTTP server: ${ex.getMessage}", ex)
          system.terminate()
      }

    Await.result(system.whenTerminated, Duration.Inf)
