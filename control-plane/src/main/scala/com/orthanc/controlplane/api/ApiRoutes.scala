package com.orthanc.controlplane.api

import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.apache.pekko.http.scaladsl.server.{ExceptionHandler, RejectionHandler, Route}
import com.orthanc.controlplane.model.ErrorResponse
import io.circe.syntax.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter
import sttp.tapir.swagger.bundle.SwaggerInterpreter
import sttp.tapir.AnyEndpoint
import com.typesafe.scalalogging.LazyLogging

import scala.concurrent.{ExecutionContext, Future}

object ApiRoutes extends LazyLogging:

  private def errorJson(status: Int, error: String, message: String): HttpEntity.Strict =
    HttpEntity(
      ContentTypes.`application/json`,
      ErrorResponse(status, error, message).asJson.noSpaces
    )

  private val rejectionHandler: RejectionHandler =
    RejectionHandler.newBuilder()
      .handleNotFound {
        complete(HttpResponse(
          StatusCodes.NotFound,
          entity = errorJson(404, "Not Found", "The requested resource was not found")
        ))
      }
      .result()

  private val exceptionHandler: ExceptionHandler =
    ExceptionHandler { case ex: Throwable =>
      logger.error("Unhandled exception during request processing", ex)
      complete(HttpResponse(
        StatusCodes.InternalServerError,
        entity = errorJson(500, "Internal Server Error", "An unexpected error occurred")
      ))
    }

  def create(
    endpointRoutes: List[Route],
    allEndpoints: List[AnyEndpoint]
  )(using ec: ExecutionContext): Route =
    val swaggerRoutes = SwaggerInterpreter()
      .fromEndpoints[Future](allEndpoints, "Orthanc Control-Plane API", "0.1.0")
    val swaggerPekkoRoutes = PekkoHttpServerInterpreter().toRoute(swaggerRoutes)

    extractRequest { request =>
      val startTime = System.nanoTime()
      mapResponse { response =>
        val duration = (System.nanoTime() - startTime) / 1_000_000.0
        logger.info(s"${request.method.value} ${request.uri.path} ${response.status.intValue} ${f"$duration%.1f"}ms")
        response
      } {
        handleRejections(rejectionHandler) {
          handleExceptions(exceptionHandler) {
            concat(
              (endpointRoutes :+ swaggerPekkoRoutes)*
            )
          }
        }
      }
    }
