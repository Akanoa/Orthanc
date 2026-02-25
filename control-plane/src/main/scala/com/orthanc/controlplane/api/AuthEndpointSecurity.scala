package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.SessionManager
import com.orthanc.controlplane.model.ErrorResponse
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.PartialServerEndpoint

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Authenticated account context extracted from the session cookie. */
final case class AuthContext(
    accountId: UUID,
    token: String,
    expiresAt: java.time.Instant
)

/** Shared security infrastructure for all authenticated endpoints.
  *
  * Provides a `PartialServerEndpoint` that extracts the session cookie via
  * `securityIn(auth.apiKey(...))`, validates it through `SessionManager`, and
  * yields an `AuthContext` on success or an `ErrorResponse(401)` on failure.
  *
  * Endpoint classes extend this base with additional `.in()` / `.out()` calls
  * and supply their business logic via `.serverLogic(ctx => input => ...)`.
  */
object AuthEndpointSecurity:

  /** Tapir security scheme: session cookie extracted as an API key. */
  private val sessionCookieSecurity: EndpointInput[String] =
    auth.apiKey(cookie[String]("session"))

  /** Build a `PartialServerEndpoint` whose security logic validates the session
    * cookie and returns `AuthContext(accountId)`.
    */
  def securedEndpoint(
      sessionManager: SessionManager
  )(using
      ec: ExecutionContext
  ): PartialServerEndpoint[
    String,
    AuthContext,
    Unit,
    ErrorResponse,
    Unit,
    Any,
    Future
  ] =
    endpoint
      .securityIn(sessionCookieSecurity)
      .errorOut(
        oneOf[ErrorResponse](
          oneOfVariantValueMatcher(StatusCode.BadRequest, jsonBody[ErrorResponse]) {
            case ErrorResponse(400, _, _) => true
          },
          oneOfVariantValueMatcher(StatusCode.Unauthorized, jsonBody[ErrorResponse]) {
            case ErrorResponse(401, _, _) => true
          },
          oneOfVariantValueMatcher(StatusCode.NotFound, jsonBody[ErrorResponse]) {
            case ErrorResponse(404, _, _) => true
          },
          oneOfVariantValueMatcher(StatusCode.Conflict, jsonBody[ErrorResponse]) {
            case ErrorResponse(409, _, _) => true
          },
          oneOfVariantValueMatcher(StatusCode.ServiceUnavailable, jsonBody[ErrorResponse]) {
            case ErrorResponse(503, _, _) => true
          },
          oneOfVariantValueMatcher(StatusCode.InternalServerError, jsonBody[ErrorResponse]) {
            case ErrorResponse(500, _, _) => true
          },
          oneOfDefaultVariant(jsonBody[ErrorResponse])
        )
      )
      .serverSecurityLogic { token =>
        Future {
          sessionManager.validate(token) match
            case Some(data) =>
              Right(AuthContext(data.accountId, token, data.expiresAt))
            case None =>
              Left(ErrorResponse(401, "Unauthorized", "Not authenticated"))
        }
      }
