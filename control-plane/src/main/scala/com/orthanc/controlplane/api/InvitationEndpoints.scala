package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission}
import com.orthanc.controlplane.service.{MembershipService, TenantService}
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
    expiresAt: Instant,
    tenantName: String
)
object InvitationResponse:
  given Encoder[InvitationResponse] = deriveEncoder
  given Decoder[InvitationResponse] = deriveDecoder
  given Schema[InvitationResponse] = Schema.derived

class InvitationEndpoints(
    membershipService: MembershipService,
    tenantService: TenantService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  private def toResponse(
      inv: com.orthanc.controlplane.model.Invitation,
      tenantName: String
  ): InvitationResponse =
    InvitationResponse(
      inv.id,
      inv.tenantId,
      inv.inviterId,
      inv.inviteeId,
      inv.state.value,
      inv.createdAt,
      inv.expiresAt,
      tenantName
    )

  // --- POST /api/v1/tenants/{tenant_id}/invitations ---

  val createInvitationEndpoint =
    base.post
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "invitations")
      .in(jsonBody[CreateInvitationRequest])
      .out(jsonBody[InvitationResponse])
      .summary("Invite a user to a tenant (Owner/Admin)")
      .description(
        "Creates a pending invitation for the specified account to join the tenant. Requires the InviteMembers permission (Owner or Admin role)."
      )
      .tag("Invitations")

  val createInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createInvitationEndpoint.serverLogic(ctx =>
        (tenantId, req) =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.InviteMembers)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              invitation <- membershipService
                .inviteUser(
                  membership.accountId,
                  tenantId,
                  req.inviteeAccountId
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
              tenantName = tenantService
                .getTenant(tenantId)
                .map(_.name)
                .getOrElse("")
            yield toResponse(invitation, tenantName)
          }
      )
    )

  // --- GET /api/v1/tenants/{tenant_id}/invitations ---

  val listTenantInvitationsEndpoint =
    base.get
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "invitations")
      .out(jsonBody[List[InvitationResponse]])
      .summary("List invitations for a tenant (Owner/Admin)")
      .description(
        "Returns all invitations (pending, accepted, declined, revoked) for the specified tenant. Requires the InviteMembers permission."
      )
      .tag("Invitations")

  val listTenantInvitationsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listTenantInvitationsEndpoint.serverLogic(ctx =>
        tenantId =>
          Future {
            for _ <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.InviteMembers)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
            yield
              val tenantName = tenantService
                .getTenant(tenantId)
                .map(_.name)
                .getOrElse("")
              membershipService
                .listInvitationsForTenant(tenantId)
                .map(inv => toResponse(inv, tenantName))
          }
      )
    )

  // --- DELETE /api/v1/tenants/{tenant_id}/invitations/{invitation_id} ---

  val revokeInvitationEndpoint =
    base.delete
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "invitations" / path[UUID]("invitation_id"))
      .out(jsonBody[MessageResponse])
      .summary("Revoke an invitation (Owner/Admin)")
      .description(
        "Revokes a pending invitation, preventing the invitee from accepting it. Requires the InviteMembers permission."
      )
      .tag("Invitations")

  val revokeInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      revokeInvitationEndpoint.serverLogic(ctx =>
        (tenantId, invitationId) =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.InviteMembers)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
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
      )
    )

  // --- GET /api/v1/invitations (invitee's pending invitations) ---

  val listMyInvitationsEndpoint =
    base.get
      .in("api" / "v1" / "invitations")
      .out(jsonBody[List[InvitationResponse]])
      .summary("List pending invitations for current user")
      .description(
        "Returns all pending invitations addressed to the authenticated user across all tenants."
      )
      .tag("Invitations")

  val listMyInvitationsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listMyInvitationsEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            val invitations = membershipService
              .listPendingInvitationsForInvitee(ctx.accountId)
            val tenantNames = invitations
              .map(_.tenantId)
              .distinct
              .flatMap(tid =>
                tenantService.getTenant(tid).map(t => tid -> t.name)
              )
              .toMap
            Right(
              invitations.map(inv =>
                toResponse(inv, tenantNames.getOrElse(inv.tenantId, ""))
              )
            )
          }
      )
    )

  // --- POST /api/v1/invitations/{invitation_id}/accept ---

  val acceptInvitationEndpoint =
    base.post
      .in("api" / "v1" / "invitations")
      .in(path[UUID]("invitation_id") / "accept")
      .out(jsonBody[MessageResponse])
      .summary("Accept an invitation")
      .description(
        "Accepts a pending invitation. The authenticated user must be the invitee. Creates a new membership with the Member role in the tenant."
      )
      .tag("Invitations")

  val acceptInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      acceptInvitationEndpoint.serverLogic(ctx =>
        invitationId =>
          Future {
            membershipService
              .acceptInvitation(ctx.accountId, invitationId)
              .map(_ => MessageResponse("Invitation accepted"))
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          }
      )
    )

  // --- POST /api/v1/invitations/{invitation_id}/decline ---

  val declineInvitationEndpoint =
    base.post
      .in("api" / "v1" / "invitations")
      .in(path[UUID]("invitation_id") / "decline")
      .out(jsonBody[MessageResponse])
      .summary("Decline an invitation")
      .description(
        "Declines a pending invitation. The authenticated user must be the invitee. The invitation transitions to the declined state."
      )
      .tag("Invitations")

  val declineInvitationRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      declineInvitationEndpoint.serverLogic(ctx =>
        invitationId =>
          Future {
            membershipService
              .declineInvitation(ctx.accountId, invitationId)
              .map(_ => MessageResponse("Invitation declined"))
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    createInvitationEndpoint.endpoint,
    listTenantInvitationsEndpoint.endpoint,
    revokeInvitationEndpoint.endpoint,
    listMyInvitationsEndpoint.endpoint,
    acceptInvitationEndpoint.endpoint,
    declineInvitationEndpoint.endpoint
  )

  val routes: List[Route] = List(
    createInvitationRoute,
    listTenantInvitationsRoute,
    revokeInvitationRoute,
    listMyInvitationsRoute,
    acceptInvitationRoute,
    declineInvitationRoute
  )
