package com.orthanc.controlplane

import org.apache.pekko.actor.CoordinatedShutdown
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import com.orthanc.controlplane.api.{ApiRoutes, HealthEndpoint, VersionEndpoint}
import com.orthanc.controlplane.config.AppConfig
import com.orthanc.controlplane.model.HealthStatus
import com.typesafe.scalalogging.LazyLogging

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
    val healthStatus = new AtomicReference[HealthStatus](HealthStatus.Healthy)

    val healthEndpoint = HealthEndpoint(healthStatus)
    val versionEndpoint = VersionEndpoint()

    val allEndpoints = List(healthEndpoint.endpoint, versionEndpoint.endpoint)
    val allRoutes = List(healthEndpoint.route, versionEndpoint.route)
    val routes = ApiRoutes.create(allRoutes, allEndpoints)

    Http()
      .newServerAt(config.httpHost, config.httpPort)
      .bind(routes)
      .onComplete {
        case Success(binding) =>
          val address = binding.localAddress
          logger.info(s"Orthanc control-plane started on http://${address.getHostString}:${address.getPort}")

          val classicSystem = system.classicSystem

          // Register HTTP server with CoordinatedShutdown for graceful drain
          binding.addToCoordinatedShutdown(config.shutdownTimeout)(classicSystem)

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
