package com.orthanc.controlplane.api

import com.orthanc.controlplane.model.AppBuildInfo
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import scala.concurrent.{ExecutionContext, Future}

class VersionEndpoint(using ec: ExecutionContext):
  val endpoint: PublicEndpoint[Unit, Unit, AppBuildInfo, Any] =
    sttp.tapir.endpoint.get
      .in("version")
      .out(jsonBody[AppBuildInfo])
      .summary("Build and version information")
      .description("Returns metadata about the running build including version, build timestamp, and runtime versions.")
      .tag("Operations")

  val route: Route =
    PekkoHttpServerInterpreter().toRoute(
      endpoint.serverLogicSuccess { _ =>
        Future.successful(AppBuildInfo.current)
      }
    )
