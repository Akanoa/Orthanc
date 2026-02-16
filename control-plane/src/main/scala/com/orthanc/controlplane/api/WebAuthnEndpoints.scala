package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{
  CeremonyException,
  SessionManager,
  WebAuthnService
}
import com.orthanc.controlplane.model.ErrorResponse
import com.typesafe.scalalogging.LazyLogging
import io.circe.{Encoder, Decoder, Json}
import io.circe.generic.semiauto.*
import io.circe.parser.parse as parseJson
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.headers.CookieValueWithMeta
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

// --- Request / Response models ---

final case class BeginRegistrationRequest(displayName: Option[String])
object BeginRegistrationRequest:
  given Encoder[BeginRegistrationRequest] = deriveEncoder
  given Decoder[BeginRegistrationRequest] = deriveDecoder
  given Schema[BeginRegistrationRequest] = Schema.derived

final case class BeginRegistrationResponse(
    challengeId: String,
    publicKeyCredentialCreationOptions: Json
)
object BeginRegistrationResponse:
  given Encoder[BeginRegistrationResponse] = deriveEncoder
  given Decoder[BeginRegistrationResponse] = deriveDecoder
  given Schema[BeginRegistrationResponse] = Schema.derived

final case class FinishRegistrationRequest(
    challengeId: String,
    credential: Json
)
object FinishRegistrationRequest:
  given Encoder[FinishRegistrationRequest] = deriveEncoder
  given Decoder[FinishRegistrationRequest] = deriveDecoder
  given Schema[FinishRegistrationRequest] = Schema.derived

final case class RegistrationSuccessResponse(
    identityId: UUID,
    displayName: String
)
object RegistrationSuccessResponse:
  given Encoder[RegistrationSuccessResponse] = deriveEncoder
  given Decoder[RegistrationSuccessResponse] = deriveDecoder
  given Schema[RegistrationSuccessResponse] = Schema.derived

final case class BeginAuthenticationResponse(
    challengeId: String,
    publicKeyCredentialRequestOptions: Json
)
object BeginAuthenticationResponse:
  given Encoder[BeginAuthenticationResponse] = deriveEncoder
  given Decoder[BeginAuthenticationResponse] = deriveDecoder
  given Schema[BeginAuthenticationResponse] = Schema.derived

final case class FinishAuthenticationRequest(
    challengeId: String,
    credential: Json
)
object FinishAuthenticationRequest:
  given Encoder[FinishAuthenticationRequest] = deriveEncoder
  given Decoder[FinishAuthenticationRequest] = deriveDecoder
  given Schema[FinishAuthenticationRequest] = Schema.derived

final case class AuthenticationSuccessResponse(
    identityId: UUID,
    displayName: String
)
object AuthenticationSuccessResponse:
  given Encoder[AuthenticationSuccessResponse] = deriveEncoder
  given Decoder[AuthenticationSuccessResponse] = deriveDecoder
  given Schema[AuthenticationSuccessResponse] = Schema.derived

class WebAuthnEndpoints(
    webAuthnService: WebAuthnService,
    sessionManager: SessionManager
)(using ec: ExecutionContext)
    extends LazyLogging:

  private def sessionCookie(token: String): CookieValueWithMeta =
    CookieValueWithMeta.unsafeApply(
      value = token,
      path = Some("/"),
      httpOnly = true,
      maxAge = Some(86400L)
    )

  // --- Begin Registration ---

  val beginRegistrationEndpoint: PublicEndpoint[Option[
    BeginRegistrationRequest
  ], ErrorResponse, BeginRegistrationResponse, Any] =
    endpoint.post
      .in("webauthn" / "register" / "begin")
      .in(jsonBody[Option[BeginRegistrationRequest]])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[BeginRegistrationResponse])
      .summary("Start a new passkey registration ceremony")
      .tag("WebAuthn")

  val beginRegistrationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      beginRegistrationEndpoint.serverLogic { maybeReq =>
        Future {
          try
            val displayName = maybeReq.flatMap(_.displayName)
            val (challengeId, optionsJson) =
              webAuthnService.beginRegistration(displayName)
            val optionsJsonParsed = parseJson(optionsJson).getOrElse(Json.Null)
            Right(BeginRegistrationResponse(challengeId, optionsJsonParsed))
          catch
            case ex: Exception =>
              logger.error("Begin registration failed", ex)
              Left(
                ErrorResponse(
                  500,
                  "Internal Server Error",
                  s"Failed to start registration ceremony: ${ex.getClass.getSimpleName}: ${ex.getMessage}"
                )
              )
        }
      }
    )

  // --- Finish Registration ---

  val finishRegistrationEndpoint: PublicEndpoint[
    FinishRegistrationRequest,
    ErrorResponse,
    (RegistrationSuccessResponse, CookieValueWithMeta),
    Any
  ] =
    endpoint.post
      .in("webauthn" / "register" / "finish")
      .in(jsonBody[FinishRegistrationRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[RegistrationSuccessResponse])
      .out(setCookie("session"))
      .summary("Complete a passkey registration ceremony")
      .tag("WebAuthn")

  val finishRegistrationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      finishRegistrationEndpoint.serverLogic { req =>
        Future {
          try
            val credentialJson = req.credential.noSpaces
            val identityId = webAuthnService.finishRegistration(
              req.challengeId,
              credentialJson
            )
            val displayName = {
              import scalikejdbc.*
              DB.readOnly { implicit session =>
                sql"SELECT display_name FROM identities WHERE id = ${identityId.toString}::uuid"
                  .map(_.string("display_name"))
                  .single
                  .apply()
              }.getOrElse("Orthanc User")
            }
            val token = sessionManager.create(identityId, displayName)
            Right(
              (
                RegistrationSuccessResponse(identityId, displayName),
                sessionCookie(token)
              )
            )
          catch
            case ex: CeremonyException =>
              logger.warn("Registration ceremony failed: {}", ex.getMessage)
              Left(ErrorResponse(400, "Bad Request", ex.getMessage))
            case ex: Exception =>
              logger.error("Finish registration failed", ex)
              Left(
                ErrorResponse(
                  500,
                  "Internal Server Error",
                  s"Failed to complete registration ceremony: ${ex.getClass.getSimpleName}: ${ex.getMessage}"
                )
              )
        }
      }
    )

  // --- Begin Authentication ---

  val beginAuthenticationEndpoint
      : PublicEndpoint[Unit, ErrorResponse, BeginAuthenticationResponse, Any] =
    endpoint.post
      .in("webauthn" / "authenticate" / "begin")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[BeginAuthenticationResponse])
      .summary("Start a passkey authentication ceremony")
      .tag("WebAuthn")

  val beginAuthenticationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      beginAuthenticationEndpoint.serverLogic { _ =>
        Future {
          try
            val (challengeId, optionsJson) =
              webAuthnService.beginAuthentication()
            val optionsJsonParsed = parseJson(optionsJson).getOrElse(Json.Null)
            Right(BeginAuthenticationResponse(challengeId, optionsJsonParsed))
          catch
            case ex: Exception =>
              logger.error("Begin authentication failed", ex)
              Left(
                ErrorResponse(
                  500,
                  "Internal Server Error",
                  s"Failed to start authentication ceremony: ${ex.getClass.getSimpleName}: ${ex.getMessage}"
                )
              )
        }
      }
    )

  // --- Finish Authentication ---

  val finishAuthenticationEndpoint: PublicEndpoint[
    FinishAuthenticationRequest,
    ErrorResponse,
    (AuthenticationSuccessResponse, CookieValueWithMeta),
    Any
  ] =
    endpoint.post
      .in("webauthn" / "authenticate" / "finish")
      .in(jsonBody[FinishAuthenticationRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[AuthenticationSuccessResponse])
      .out(setCookie("session"))
      .summary("Complete a passkey authentication ceremony")
      .tag("WebAuthn")

  val finishAuthenticationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      finishAuthenticationEndpoint.serverLogic { req =>
        Future {
          try
            val credentialJson = req.credential.noSpaces
            val (identityId, displayName) = webAuthnService
              .finishAuthentication(req.challengeId, credentialJson)
            val token = sessionManager.create(identityId, displayName)
            Right(
              (
                AuthenticationSuccessResponse(identityId, displayName),
                sessionCookie(token)
              )
            )
          catch
            case ex: CeremonyException =>
              logger.warn("Authentication ceremony failed: {}", ex.getMessage)
              Left(ErrorResponse(401, "Unauthorized", ex.getMessage))
            case ex: Exception =>
              logger.error("Finish authentication failed", ex)
              Left(
                ErrorResponse(
                  500,
                  "Internal Server Error",
                  s"Failed to complete authentication ceremony: ${ex.getClass.getSimpleName}: ${ex.getMessage}"
                )
              )
        }
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    beginRegistrationEndpoint,
    finishRegistrationEndpoint,
    beginAuthenticationEndpoint,
    finishAuthenticationEndpoint
  )

  val routes: List[Route] = List(
    beginRegistrationRoute,
    finishRegistrationRoute,
    beginAuthenticationRoute,
    finishAuthenticationRoute
  )
