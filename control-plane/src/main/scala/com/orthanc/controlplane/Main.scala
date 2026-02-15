package com.orthanc.controlplane

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import com.orthanc.controlplane.api.{ApiRoutes, HealthEndpoint, VersionEndpoint}
import com.orthanc.controlplane.config.AppConfig
import com.typesafe.scalalogging.LazyLogging

import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.Duration
import scala.util.{Failure, Success}

object Main extends LazyLogging:
  def main(args: Array[String]): Unit =
    val system = ActorSystem[Nothing](Behaviors.empty, "orthanc-control-plane")
    given ActorSystem[Nothing] = system
    given ExecutionContext = system.executionContext

    val config = AppConfig.load(system.settings.config)

    val healthEndpoint = HealthEndpoint()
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

          sys.addShutdownHook {
            logger.info("Shutting down Orthanc control-plane...")
            binding.unbind().onComplete { _ =>
              system.terminate()
              logger.info("Orthanc control-plane stopped.")
            }
          }

        case Failure(ex) =>
          logger.error(s"Failed to bind HTTP server: ${ex.getMessage}", ex)
          system.terminate()
      }

    Await.result(system.whenTerminated, Duration.Inf)
