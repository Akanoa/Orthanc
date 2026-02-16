package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission}
import com.orthanc.controlplane.service.MembershipService
import com.typesafe.scalalogging.LazyLogging
import io.circe.{Encoder, Decoder}
import io.circe.generic.semiauto.*
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

// --- Request / Response models ---

final case class CreateInvitationRequest(inviteeAccountId: UUID)
object CreateInvitationRequest:
  given Encoder[CreateInvitationRequest] = deriveEncoder
  given Decoder[CreateInvitationRequest] = deriveDecoder
  given Schema[CreateInvitationRequest] = Schema.derived

final case class InvitationResponse(
    id: UUID,
    tenantId: UUID,
    inviterId: UUID,
    inviteeId: UUID,
    state: String,
    createdAt: Instant,
    expiresAt: Instant
)
object InvitationResponse:
  given Encoder[InvitationResponse] = deriveEncoder
  given Decoder[InvitationResponse] = deriveDecoder
  given Schema[InvitationResponse] = Schema.derived

class InvitationEndpoints(
    membershipService: MembershipService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val sessionCookieInput = cookie[Option[String]]("session")

  private def toResponse(
      inv: com.orthanc.controlplane.model.Invitation
  ): InvitationResponse =
    InvitationResponse(
      inv.id,
      inv.tenantId,
      inv.inviterId,
      inv.inviteeId,
      inv.state.value,
      inv.createdAt,
      inv.expiresAt
    )

  // --- POST /api/v1/tenants/{tenant_id}/invitations ---

  val createInvitationEndpoint: PublicEndpoint[
    (Option[String], UUID, CreateInvitationRequest),
    ErrorResponse,
    InvitationResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "invitations")
      .in(jsonBody[CreateInvitationRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[InvitationResponse])
      .summary("Invite a user to a tenant (Owner/Admin)")
      .tag("Invitations")

  val createInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createInvitationEndpoint.serverLogic { (sessionCookie, tenantId, req) =>
        Future {
          for
            membership <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.InviteMembers
            )
            invitation <- membershipService
              .inviteUser(
                membership.accountId,
                tenantId,
                req.inviteeAccountId
              )
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield toResponse(invitation)
        }
      }
    )

  // --- GET /api/v1/tenants/{tenant_id}/invitations ---

  val listTenantInvitationsEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    List[InvitationResponse],
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "invitations")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[List[InvitationResponse]])
      .summary("List invitations for a tenant (Owner/Admin)")
      .tag("Invitations")

  val listTenantInvitationsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listTenantInvitationsEndpoint.serverLogic { (sessionCookie, tenantId) =>
        Future {
          for _ <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.InviteMembers
            )
          yield membershipService
            .listInvitationsForTenant(tenantId)
            .map(toResponse)
        }
      }
    )

  // --- DELETE /api/v1/tenants/{tenant_id}/invitations/{invitation_id} ---

  val revokeInvitationEndpoint: PublicEndpoint[
    (Option[String], UUID, UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.delete
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "invitations" / path[UUID]("invitation_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Revoke an invitation (Owner/Admin)")
      .tag("Invitations")

  val revokeInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      revokeInvitationEndpoint.serverLogic {
        (sessionCookie, tenantId, invitationId) =>
          Future {
            for
              membership <- AuthDirectives.authorizeForTenant(
                sessionManager,
                authorizationService,
                sessionCookie,
                tenantId,
                Permission.InviteMembers
              )
              _ <- membershipService
                .revokeInvitation(
                  membership.accountId,
                  tenantId,
                  invitationId
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Invitation revoked")
          }
      }
    )

  // --- GET /api/v1/invitations (invitee's pending invitations) ---

  val listMyInvitationsEndpoint: PublicEndpoint[
    Option[String],
    ErrorResponse,
    List[InvitationResponse],
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "invitations")
      .in(sessionCookieInput)
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[List[InvitationResponse]])
      .summary("List pending invitations for current user")
      .tag("Invitations")

  val listMyInvitationsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listMyInvitationsEndpoint.serverLogic { sessionCookie =>
        Future {
          for accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
          yield membershipService
            .listPendingInvitationsForInvitee(accountId)
            .map(toResponse)
        }
      }
    )

  // --- POST /api/v1/invitations/{invitation_id}/accept ---

  val acceptInvitationEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "invitations")
      .in(sessionCookieInput)
      .in(path[UUID]("invitation_id") / "accept")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Accept an invitation")
      .tag("Invitations")

  val acceptInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      acceptInvitationEndpoint.serverLogic { (sessionCookie, invitationId) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            _ <- membershipService
              .acceptInvitation(accountId, invitationId)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield MessageResponse("Invitation accepted")
        }
      }
    )

  // --- POST /api/v1/invitations/{invitation_id}/decline ---

  val declineInvitationEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "invitations")
      .in(sessionCookieInput)
      .in(path[UUID]("invitation_id") / "decline")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Decline an invitation")
      .tag("Invitations")

  val declineInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      declineInvitationEndpoint.serverLogic { (sessionCookie, invitationId) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            _ <- membershipService
              .declineInvitation(accountId, invitationId)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield MessageResponse("Invitation declined")
        }
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    createInvitationEndpoint,
    listTenantInvitationsEndpoint,
    revokeInvitationEndpoint,
    listMyInvitationsEndpoint,
    acceptInvitationEndpoint,
    declineInvitationEndpoint
  )

  val routes: List[Route] = List(
    createInvitationRoute,
    listTenantInvitationsRoute,
    revokeInvitationRoute,
    listMyInvitationsRoute,
    acceptInvitationRoute,
    declineInvitationRoute
  )
