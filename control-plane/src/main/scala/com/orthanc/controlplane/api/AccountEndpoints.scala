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

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- GET /api/v1/account ---

  val getAccountEndpoint =
    base.get
      .in("api" / "v1" / "account")
      .out(jsonBody[AccountResponse])
      .summary("Get current account info")
      .description(
        "Returns the account ID, active status, and creation timestamp for the authenticated account."
      )
      .tag("Account")

  val getAccountRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getAccountEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            accountService
              .getAccount(ctx.accountId)
              .map(account =>
                AccountResponse(
                  account.id,
                  account.isActive,
                  account.createdAt
                )
              )
              .left
              .map(msg => ErrorResponse(404, "Not Found", msg))
          }
      )
    )

  // --- POST /api/v1/account/deactivate ---

  val deactivateAccountEndpoint =
    base.post
      .in("api" / "v1" / "account" / "deactivate")
      .out(jsonBody[MessageResponse])
      .summary("Deactivate current account")
      .description(
        "Soft-deactivates the authenticated account. The account can no longer be used for authentication after deactivation."
      )
      .tag("Account")

  val deactivateAccountRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deactivateAccountEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            accountService
              .deactivateAccount(ctx.accountId)
              .map(_ => MessageResponse("Account deactivated"))
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          }
      )
    )

  // --- GET /api/v1/account/credentials ---

  val getCredentialsEndpoint =
    base.get
      .in("api" / "v1" / "account" / "credentials")
      .out(jsonBody[List[CredentialResponse]])
      .summary("List credentials for current account")
      .description(
        "Returns all passkey credentials registered for the authenticated account, including nickname, discoverability, and last-used timestamp."
      )
      .tag("Account")

  val getCredentialsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getCredentialsEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            Right(
              accountService.getCredentials(ctx.accountId).map { cred =>
                CredentialResponse(
                  cred.id,
                  cred.nickname,
                  cred.isDiscoverable,
                  cred.createdAt,
                  cred.lastUsedAt
                )
              }
            )
          }
      )
    )

  // --- POST /api/v1/account/credentials/begin ---

  val beginAddCredentialEndpoint =
    base.post
      .in("api" / "v1" / "account" / "credentials" / "begin")
      .out(jsonBody[AddCredentialBeginResponse])
      .summary("Begin adding a new credential to current account")
      .description(
        "Starts a WebAuthn credential registration ceremony for the authenticated account. Returns challenge options that must be passed to the browser's navigator.credentials.create() API."
      )
      .tag("Account")

  val beginAddCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      beginAddCredentialEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            val (challengeId, optionsJson) =
              webAuthnService.beginAddCredential(ctx.accountId)
            val optionsJsonParsed = parseJson(optionsJson).getOrElse(Json.Null)
            Right(AddCredentialBeginResponse(challengeId, optionsJsonParsed))
          }
      )
    )

  // --- POST /api/v1/account/credentials/finish ---

  val finishAddCredentialEndpoint =
    base.post
      .in("api" / "v1" / "account" / "credentials" / "finish")
      .in(jsonBody[AddCredentialRequest])
      .out(jsonBody[CredentialResponse])
      .summary("Finish adding a new credential to current account")
      .description(
        "Completes the WebAuthn credential registration ceremony. Registers the new passkey credential for the authenticated account."
      )
      .tag("Account")

  val finishAddCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      finishAddCredentialEndpoint.serverLogic(ctx =>
        req =>
          Future {
            val credentialJson = req.credential.noSpaces
            val credId = webAuthnService.finishAddCredential(
              ctx.accountId,
              req.challengeId,
              credentialJson
            )
            val creds = accountService.getCredentials(ctx.accountId)
            val cred = creds.find(_.id == credId).get
            Right(
              CredentialResponse(
                cred.id,
                cred.nickname,
                cred.isDiscoverable,
                cred.createdAt,
                cred.lastUsedAt
              )
            )
          }
      )
    )

  // --- PUT /api/v1/account/credentials/{credential_id} ---

  val updateCredentialEndpoint =
    base.put
      .in("api" / "v1" / "account" / "credentials")
      .in(path[UUID]("credential_id"))
      .in(jsonBody[UpdateCredentialRequest])
      .out(jsonBody[MessageResponse])
      .summary("Update credential nickname")
      .description(
        "Updates the human-readable nickname for a passkey credential owned by the authenticated account."
      )
      .tag("Account")

  val updateCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateCredentialEndpoint.serverLogic(ctx =>
        (credentialId, req) =>
          Future {
            accountService
              .updateCredentialNickname(
                ctx.accountId,
                credentialId,
                req.nickname
              )
              .map(_ => MessageResponse("Credential updated"))
              .left
              .map(msg => ErrorResponse(404, "Not Found", msg))
          }
      )
    )

  // --- DELETE /api/v1/account/credentials/{credential_id} ---

  val deleteCredentialEndpoint =
    base.delete
      .in("api" / "v1" / "account" / "credentials")
      .in(path[UUID]("credential_id"))
      .out(jsonBody[MessageResponse])
      .summary("Delete a credential (cannot delete last one)")
      .description(
        "Deletes a passkey credential from the authenticated account. The last remaining credential cannot be deleted to prevent account lockout."
      )
      .tag("Account")

  val deleteCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteCredentialEndpoint.serverLogic(ctx =>
        credentialId =>
          Future {
            accountService
              .deleteCredential(ctx.accountId, credentialId)
              .map(_ => MessageResponse("Credential deleted"))
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    getAccountEndpoint.endpoint,
    deactivateAccountEndpoint.endpoint,
    getCredentialsEndpoint.endpoint,
    beginAddCredentialEndpoint.endpoint,
    finishAddCredentialEndpoint.endpoint,
    updateCredentialEndpoint.endpoint,
    deleteCredentialEndpoint.endpoint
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
