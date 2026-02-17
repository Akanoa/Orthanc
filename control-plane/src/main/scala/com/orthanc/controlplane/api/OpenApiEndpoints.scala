package com.orthanc.controlplane.api

import io.circe.Printer
import io.circe.syntax.*
import org.apache.pekko.http.scaladsl.server.Route
import sttp.apispec.openapi.OpenAPI
import sttp.apispec.openapi.circe.*
import sttp.apispec.openapi.circe.yaml.*
import sttp.tapir.*
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import scala.concurrent.{ExecutionContext, Future}

/** Serves the raw OpenAPI specification as JSON and YAML.
  *
  * The OpenAPI document is generated once at construction time from the full
  * list of endpoints and cached as pre-serialized strings.
  */
class OpenApiEndpoints(allEndpoints: List[AnyEndpoint])(using
    ec: ExecutionContext
):

  private val openApiDocs: OpenAPI =
    OpenAPIDocsInterpreter()
      .toOpenAPI(allEndpoints, "Orthanc Control-Plane API", "0.1.0")

  private val openApiJson: String =
    Printer.spaces2.print(openApiDocs.asJson)

  private val openApiYaml: String =
    openApiDocs.toYaml

  // --- GET /openapi.json ---

  val jsonEndpoint: PublicEndpoint[Unit, Unit, String, Any] =
    endpoint.get
      .in("openapi.json")
      .out(stringBody.and(header("content-type", "application/json")))
      .summary("Download OpenAPI specification (JSON)")
      .description(
        "Returns the complete OpenAPI 3.x specification for the Orthanc Control-Plane API in JSON format. " +
          "This endpoint is public and does not require authentication."
      )
      .tag("OpenAPI")

  val jsonRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      jsonEndpoint.serverLogicSuccess(_ => Future.successful(openApiJson))
    )

  // --- GET /openapi.yaml ---

  val yamlEndpoint: PublicEndpoint[Unit, Unit, String, Any] =
    endpoint.get
      .in("openapi.yaml")
      .out(stringBody.and(header("content-type", "application/x-yaml")))
      .summary("Download OpenAPI specification (YAML)")
      .description(
        "Returns the complete OpenAPI 3.x specification for the Orthanc Control-Plane API in YAML format. " +
          "This endpoint is public and does not require authentication."
      )
      .tag("OpenAPI")

  val yamlRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      yamlEndpoint.serverLogicSuccess(_ => Future.successful(openApiYaml))
    )

  val endpoints: List[AnyEndpoint] = List(jsonEndpoint, yamlEndpoint)

  val routes: List[Route] = List(jsonRoute, yamlRoute)
