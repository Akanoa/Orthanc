package com.orthanc.controlplane.api

import com.orthanc.controlplane.model.{AppBuildInfo, HealthStatus, ServiceHealth}
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{ExecutionContext, Future}

class HealthEndpoint(healthStatus: AtomicReference[HealthStatus])(using ec: ExecutionContext):
  val endpoint: PublicEndpoint[Unit, ServiceHealth, ServiceHealth, Any] =
    sttp.tapir.endpoint.get
      .in("health")
      .errorOut(statusCode(sttp.model.StatusCode.ServiceUnavailable).and(jsonBody[ServiceHealth]))
      .out(jsonBody[ServiceHealth])
      .summary("Health check")
      .description("Returns the current health status of the control-plane service.")
      .tag("Operations")

  val route: Route =
    PekkoHttpServerInterpreter().toRoute(
      endpoint.serverLogic { _ =>
        val status = healthStatus.get()
        val health = ServiceHealth(
          status = status,
          serviceName = "orthanc-control-plane",
          version = AppBuildInfo.current.version
        )
        Future.successful(
          if status == HealthStatus.ShuttingDown then Left(health)
          else Right(health)
        )
      }
    )
