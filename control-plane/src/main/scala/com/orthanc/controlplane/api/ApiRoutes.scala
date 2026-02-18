package com.orthanc.controlplane.api

import org.apache.pekko.http.scaladsl.model.{
  ContentTypes,
  HttpEntity,
  HttpRequest,
  HttpResponse,
  StatusCodes
}
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.apache.pekko.http.scaladsl.server.{
  ExceptionHandler,
  RejectionHandler,
  Route
}
import org.apache.pekko.http.cors.scaladsl.CorsDirectives.cors
import org.apache.pekko.http.cors.scaladsl.settings.CorsSettings
import org.apache.pekko.http.scaladsl.model.HttpMethods
import com.orthanc.controlplane.model.ErrorResponse
import io.circe.syntax.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter
import sttp.tapir.swagger.bundle.SwaggerInterpreter
import sttp.tapir.AnyEndpoint
import com.typesafe.scalalogging.LazyLogging

import scala.concurrent.{ExecutionContext, Future}

object ApiRoutes extends LazyLogging:

  private def errorJson(
      status: Int,
      error: String,
      message: String
  ): HttpEntity.Strict =
    HttpEntity(
      ContentTypes.`application/json`,
      ErrorResponse(status, error, message).asJson.noSpaces
    )

  private val rejectionHandler: RejectionHandler =
    RejectionHandler
      .newBuilder()
      .handleNotFound {
        complete(
          HttpResponse(
            StatusCodes.NotFound,
            entity = errorJson(
              404,
              "Not Found",
              "The requested resource was not found"
            )
          )
        )
      }
      .result()

  private val exceptionHandler: ExceptionHandler =
    ExceptionHandler { case ex: Throwable =>
      logger.error("Unhandled exception during request processing", ex)
      complete(
        HttpResponse(
          StatusCodes.InternalServerError,
          entity = errorJson(
            500,
            "Internal Server Error",
            "An unexpected error occurred"
          )
        )
      )
    }

  /** CORS settings for OpenAPI doc endpoints only — allows all origins, GET and
    * OPTIONS.
    */
  @annotation.nowarn("msg=deprecated")
  private val openApiCorsSettings: CorsSettings =
    CorsSettings.defaultSettings
      .withAllowedMethods(
        scala.collection.immutable.Seq(HttpMethods.GET, HttpMethods.OPTIONS)
      )

  def create(
      endpointRoutes: List[Route],
      allEndpoints: List[AnyEndpoint],
      openApiRoutes: List[Route] = Nil,
      grpcHandler: Option[HttpRequest => Future[HttpResponse]] = None
  )(using ec: ExecutionContext): Route =
    val swaggerRoutes = SwaggerInterpreter()
      .fromEndpoints[Future](allEndpoints, "Orthanc Control-Plane API", "0.1.0")
    val swaggerPekkoRoutes = PekkoHttpServerInterpreter().toRoute(swaggerRoutes)

    // Wrap OpenAPI doc routes with CORS
    val corsWrappedOpenApiRoutes: List[Route] =
      openApiRoutes.map(route => cors(openApiCorsSettings)(route))

    // gRPC handler as a Pekko HTTP Route (if provided)
    val grpcRoute: List[Route] = grpcHandler.toList.map(h => handle(h))

    extractRequest { request =>
      val startTime = System.nanoTime()
      mapResponse { response =>
        val duration = (System.nanoTime() - startTime) / 1_000_000.0
        logger.info(
          s"${request.method.value} ${request.uri.path} ${response.status.intValue} ${f"$duration%.1f"}ms"
        )
        response
      } {
        handleRejections(rejectionHandler) {
          handleExceptions(exceptionHandler) {
            concat(
              (grpcRoute ++ corsWrappedOpenApiRoutes ++ endpointRoutes :+ swaggerPekkoRoutes)*
            )
          }
        }
      }
    }
