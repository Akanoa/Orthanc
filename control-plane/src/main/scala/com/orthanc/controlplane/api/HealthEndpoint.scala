package com.orthanc.controlplane.api

import com.orthanc.controlplane.model.{AppBuildInfo, HealthStatus, ServiceHealth}
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import scala.concurrent.{ExecutionContext, Future}

class HealthEndpoint(using ec: ExecutionContext):
  val endpoint: PublicEndpoint[Unit, Unit, ServiceHealth, Any] =
    sttp.tapir.endpoint.get
      .in("health")
      .out(jsonBody[ServiceHealth])
      .summary("Health check")
      .description("Returns the current health status of the control-plane service.")
      .tag("Operations")

  val route: Route =
    PekkoHttpServerInterpreter().toRoute(
      endpoint.serverLogicSuccess { _ =>
        Future.successful(
          ServiceHealth(
            status = HealthStatus.Healthy,
            serviceName = "orthanc-control-plane",
            version = AppBuildInfo.current.version
          )
        )
      }
    )
