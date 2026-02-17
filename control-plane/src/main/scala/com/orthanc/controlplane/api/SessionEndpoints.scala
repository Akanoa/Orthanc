package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.SessionManager
import com.orthanc.controlplane.model.ErrorResponse
import com.typesafe.scalalogging.LazyLogging
import io.circe.{Encoder, Decoder}
import io.circe.generic.semiauto.*
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.headers.{CookieValueWithMeta, CookieWithMeta}
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

final case class SessionInfo(
    accountId: UUID,
    expiresAt: Instant
)
object SessionInfo:
  given Encoder[SessionInfo] = deriveEncoder
  given Decoder[SessionInfo] = deriveDecoder
  given Schema[SessionInfo] = Schema.derived

final case class LogoutResponse(message: String)
object LogoutResponse:
  given Encoder[LogoutResponse] = deriveEncoder
  given Decoder[LogoutResponse] = deriveDecoder
  given Schema[LogoutResponse] = Schema.derived

class SessionEndpoints(
    sessionManager: SessionManager
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- Get Session ---

  val getSessionEndpoint =
    base.get
      .in("session")
      .out(jsonBody[SessionInfo])
      .summary("Get current session info")
      .description(
        "Returns the account ID and expiration time of the current session. Requires a valid session cookie."
      )
      .tag("Session")

  val getSessionRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getSessionEndpoint.serverLogic(ctx =>
        _ =>
          Future.successful(
            Right(SessionInfo(ctx.accountId, ctx.expiresAt))
          )
      )
    )

  // --- Logout ---

  val logoutEndpoint =
    base.post
      .in("session" / "logout")
      .out(jsonBody[LogoutResponse])
      .out(setCookie("session"))
      .summary("Invalidate the current session")
      .description(
        "Invalidates the current session and clears the session cookie. After logout, the session token can no longer be used for authentication."
      )
      .tag("Session")

  val logoutRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      logoutEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            sessionManager.invalidate(ctx.token)
            val clearCookie = CookieValueWithMeta.unsafeApply(
              value = "",
              path = Some("/"),
              httpOnly = true,
              maxAge = Some(0L)
            )
            Right((LogoutResponse("Session invalidated"), clearCookie))
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    getSessionEndpoint.endpoint,
    logoutEndpoint.endpoint
  )

  val routes: List[Route] = List(
    getSessionRoute,
    logoutRoute
  )
