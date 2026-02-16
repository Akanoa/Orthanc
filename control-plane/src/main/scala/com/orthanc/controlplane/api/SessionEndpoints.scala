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
    identityId: UUID,
    displayName: String,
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

  // --- Get Session ---

  val getSessionEndpoint
      : PublicEndpoint[Option[String], ErrorResponse, SessionInfo, Any] =
    endpoint.get
      .in("session")
      .in(cookie[Option[String]]("session"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[SessionInfo])
      .summary("Get current session info")
      .tag("Session")

  val getSessionRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getSessionEndpoint.serverLogic { maybeCookie =>
        Future {
          maybeCookie.flatMap(sessionManager.validate) match
            case Some(data) =>
              Right(
                SessionInfo(data.identityId, data.displayName, data.expiresAt)
              )
            case None =>
              Left(ErrorResponse(401, "Unauthorized", "Not authenticated"))
        }
      }
    )

  // --- Logout ---

  val logoutEndpoint: PublicEndpoint[Option[
    String
  ], ErrorResponse, (LogoutResponse, CookieValueWithMeta), Any] =
    endpoint.post
      .in("session" / "logout")
      .in(cookie[Option[String]]("session"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[LogoutResponse])
      .out(setCookie("session"))
      .summary("Invalidate the current session")
      .tag("Session")

  val logoutRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      logoutEndpoint.serverLogic { maybeCookie =>
        Future {
          maybeCookie.foreach(sessionManager.invalidate)
          val clearCookie = CookieValueWithMeta.unsafeApply(
            value = "",
            path = Some("/"),
            httpOnly = true,
            maxAge = Some(0L)
          )
          Right((LogoutResponse("Session invalidated"), clearCookie))
        }
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    getSessionEndpoint,
    logoutEndpoint
  )

  val routes: List[Route] = List(
    getSessionRoute,
    logoutRoute
  )
