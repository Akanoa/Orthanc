package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{SessionManager, WebAuthnService}
import com.orthanc.controlplane.model.ErrorResponse
import com.orthanc.controlplane.service.AccountService
import com.typesafe.scalalogging.LazyLogging
import io.circe.{Encoder, Decoder, Json}
import io.circe.generic.semiauto.*
import io.circe.parser.parse as parseJson
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

// --- Response models ---

final case class AccountResponse(
    accountId: UUID,
    isActive: Boolean,
    createdAt: Instant
)
object AccountResponse:
  given Encoder[AccountResponse] = deriveEncoder
  given Decoder[AccountResponse] = deriveDecoder
  given Schema[AccountResponse] = Schema.derived

final case class CredentialResponse(
    id: UUID,
    nickname: Option[String],
    isDiscoverable: Boolean,
    createdAt: Instant,
    lastUsedAt: Option[Instant]
)
object CredentialResponse:
  given Encoder[CredentialResponse] = deriveEncoder
  given Decoder[CredentialResponse] = deriveDecoder
  given Schema[CredentialResponse] = Schema.derived

final case class UpdateCredentialRequest(nickname: Option[String])
object UpdateCredentialRequest:
  given Encoder[UpdateCredentialRequest] = deriveEncoder
  given Decoder[UpdateCredentialRequest] = deriveDecoder
  given Schema[UpdateCredentialRequest] = Schema.derived

final case class AddCredentialRequest(challengeId: String, credential: Json)
object AddCredentialRequest:
  given Encoder[AddCredentialRequest] = deriveEncoder
  given Decoder[AddCredentialRequest] = deriveDecoder
  given Schema[AddCredentialRequest] = Schema.derived

final case class AddCredentialBeginResponse(
    challengeId: String,
    publicKeyCredentialCreationOptions: Json
)
object AddCredentialBeginResponse:
  given Encoder[AddCredentialBeginResponse] = deriveEncoder
  given Decoder[AddCredentialBeginResponse] = deriveDecoder
  given Schema[AddCredentialBeginResponse] = Schema.derived

final case class MessageResponse(message: String)
object MessageResponse:
  given Encoder[MessageResponse] = deriveEncoder
  given Decoder[MessageResponse] = deriveDecoder
  given Schema[MessageResponse] = Schema.derived

class AccountEndpoints(
    accountService: AccountService,
    webAuthnService: WebAuthnService,
    sessionManager: SessionManager
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val sessionCookieInput = cookie[Option[String]]("session")

  // --- GET /api/v1/account ---

  val getAccountEndpoint
      : PublicEndpoint[Option[String], ErrorResponse, AccountResponse, Any] =
    endpoint.get
      .in("api" / "v1" / "account")
      .in(sessionCookieInput)
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[AccountResponse])
      .summary("Get current account info")
      .tag("Account")

  val getAccountRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getAccountEndpoint.serverLogic { sessionCookie =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            account <- accountService
              .getAccount(accountId)
              .left
              .map(msg => ErrorResponse(404, "Not Found", msg))
          yield AccountResponse(
            account.id,
            account.isActive,
            account.createdAt
          )
        }
      }
    )

  // --- POST /api/v1/account/deactivate ---

  val deactivateAccountEndpoint
      : PublicEndpoint[Option[String], ErrorResponse, MessageResponse, Any] =
    endpoint.post
      .in("api" / "v1" / "account" / "deactivate")
      .in(sessionCookieInput)
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Deactivate current account")
      .tag("Account")

  val deactivateAccountRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deactivateAccountEndpoint.serverLogic { sessionCookie =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            _ <- accountService
              .deactivateAccount(accountId)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield MessageResponse("Account deactivated")
        }
      }
    )

  // --- GET /api/v1/account/credentials ---

  val getCredentialsEndpoint: PublicEndpoint[Option[
    String
  ], ErrorResponse, List[CredentialResponse], Any] =
    endpoint.get
      .in("api" / "v1" / "account" / "credentials")
      .in(sessionCookieInput)
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[List[CredentialResponse]])
      .summary("List credentials for current account")
      .tag("Account")

  val getCredentialsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getCredentialsEndpoint.serverLogic { sessionCookie =>
        Future {
          for accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
          yield accountService.getCredentials(accountId).map { cred =>
            CredentialResponse(
              cred.id,
              cred.nickname,
              cred.isDiscoverable,
              cred.createdAt,
              cred.lastUsedAt
            )
          }
        }
      }
    )

  // --- POST /api/v1/account/credentials/begin ---

  val beginAddCredentialEndpoint: PublicEndpoint[
    Option[String],
    ErrorResponse,
    AddCredentialBeginResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "account" / "credentials" / "begin")
      .in(sessionCookieInput)
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[AddCredentialBeginResponse])
      .summary("Begin adding a new credential to current account")
      .tag("Account")

  val beginAddCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      beginAddCredentialEndpoint.serverLogic { sessionCookie =>
        Future {
          for accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
          yield
            val (challengeId, optionsJson) =
              webAuthnService.beginAddCredential(accountId)
            val optionsJsonParsed = parseJson(optionsJson).getOrElse(Json.Null)
            AddCredentialBeginResponse(challengeId, optionsJsonParsed)
        }
      }
    )

  // --- POST /api/v1/account/credentials/finish ---

  val finishAddCredentialEndpoint: PublicEndpoint[
    (Option[String], AddCredentialRequest),
    ErrorResponse,
    CredentialResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "account" / "credentials" / "finish")
      .in(sessionCookieInput)
      .in(jsonBody[AddCredentialRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[CredentialResponse])
      .summary("Finish adding a new credential to current account")
      .tag("Account")

  val finishAddCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      finishAddCredentialEndpoint.serverLogic { (sessionCookie, req) =>
        Future {
          for accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
          yield
            val credentialJson = req.credential.noSpaces
            val credId = webAuthnService.finishAddCredential(
              accountId,
              req.challengeId,
              credentialJson
            )
            val creds = accountService.getCredentials(accountId)
            val cred = creds.find(_.id == credId).get
            CredentialResponse(
              cred.id,
              cred.nickname,
              cred.isDiscoverable,
              cred.createdAt,
              cred.lastUsedAt
            )
        }
      }
    )

  // --- PUT /api/v1/account/credentials/{credential_id} ---

  val updateCredentialEndpoint: PublicEndpoint[
    (Option[String], UUID, UpdateCredentialRequest),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.put
      .in("api" / "v1" / "account" / "credentials")
      .in(sessionCookieInput)
      .in(path[UUID]("credential_id"))
      .in(jsonBody[UpdateCredentialRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Update credential nickname")
      .tag("Account")

  val updateCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateCredentialEndpoint.serverLogic {
        (sessionCookie, credentialId, req) =>
          Future {
            for
              accountId <- AuthDirectives.authenticateSession(
                sessionManager,
                sessionCookie
              )
              _ <- accountService
                .updateCredentialNickname(accountId, credentialId, req.nickname)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield MessageResponse("Credential updated")
          }
      }
    )

  // --- DELETE /api/v1/account/credentials/{credential_id} ---

  val deleteCredentialEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.delete
      .in("api" / "v1" / "account" / "credentials")
      .in(sessionCookieInput)
      .in(path[UUID]("credential_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Delete a credential (cannot delete last one)")
      .tag("Account")

  val deleteCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteCredentialEndpoint.serverLogic { (sessionCookie, credentialId) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            _ <- accountService
              .deleteCredential(accountId, credentialId)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield MessageResponse("Credential deleted")
        }
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    getAccountEndpoint,
    deactivateAccountEndpoint,
    getCredentialsEndpoint,
    beginAddCredentialEndpoint,
    finishAddCredentialEndpoint,
    updateCredentialEndpoint,
    deleteCredentialEndpoint
  )

  val routes: List[Route] = List(
    getAccountRoute,
    deactivateAccountRoute,
    getCredentialsRoute,
    beginAddCredentialRoute,
    finishAddCredentialRoute,
    updateCredentialRoute,
    deleteCredentialRoute
  )
