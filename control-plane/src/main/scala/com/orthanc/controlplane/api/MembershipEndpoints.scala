package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission, TenantRole}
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

final case class MemberResponse(
    id: UUID,
    accountId: UUID,
    role: String,
    displayName: Option[String],
    joinedAt: Instant
)
object MemberResponse:
  given Encoder[MemberResponse] = deriveEncoder
  given Decoder[MemberResponse] = deriveDecoder
  given Schema[MemberResponse] = Schema.derived

final case class ChangeRoleRequest(role: String)
object ChangeRoleRequest:
  given Encoder[ChangeRoleRequest] = deriveEncoder
  given Decoder[ChangeRoleRequest] = deriveDecoder
  given Schema[ChangeRoleRequest] = Schema.derived

final case class UpdateDisplayNameRequest(displayName: Option[String])
object UpdateDisplayNameRequest:
  given Encoder[UpdateDisplayNameRequest] = deriveEncoder
  given Decoder[UpdateDisplayNameRequest] = deriveDecoder
  given Schema[UpdateDisplayNameRequest] = Schema.derived

class MembershipEndpoints(
    membershipService: MembershipService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- GET /api/v1/tenants/{tenant_id}/members ---

  val listMembersEndpoint =
    base.get
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "members")
      .out(jsonBody[List[MemberResponse]])
      .summary("List tenant members (requires membership)")
      .description(
        "Returns all members of the specified tenant with their roles, display names, and join dates. Requires active membership in the tenant."
      )
      .tag("Members")

  val listMembersRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listMembersEndpoint.serverLogic(ctx =>
        tenantId =>
          Future {
            for _ <- authorizationService
                .requireMembership(ctx.accountId, tenantId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
            yield membershipService.listMembers(tenantId).map { m =>
              MemberResponse(
                m.id,
                m.accountId,
                m.role.toString,
                m.displayName,
                m.joinedAt
              )
            }
          }
      )
    )

  // --- PUT /api/v1/tenants/{tenant_id}/members/{account_id}/role ---

  val changeRoleEndpoint =
    base.put
      .in("api" / "v1" / "tenants")
      .in(
        path[UUID]("tenant_id") / "members" / path[UUID](
          "account_id"
        ) / "role"
      )
      .in(jsonBody[ChangeRoleRequest])
      .out(jsonBody[MessageResponse])
      .summary("Change member role (Owner/Admin)")
      .description(
        "Changes the role of a tenant member. Valid roles: Owner, Admin, Member, Viewer. Requires the ManageMembers permission (Owner or Admin role)."
      )
      .tag("Members")

  val changeRoleRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      changeRoleEndpoint.serverLogic(ctx =>
        (tenantId, targetAccountId, req) =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.ManageMembers)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              newRole <- TenantRole
                .fromString(req.role)
                .toRight(
                  ErrorResponse(
                    400,
                    "Bad Request",
                    s"Invalid role: ${req.role}"
                  )
                )
              _ <- membershipService
                .changeMemberRole(
                  membership.accountId,
                  tenantId,
                  targetAccountId,
                  newRole
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Role updated")
          }
      )
    )

  // --- PUT /api/v1/tenants/{tenant_id}/members/me/display-name ---

  val updateDisplayNameEndpoint =
    base.put
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "members" / "me" / "display-name")
      .in(jsonBody[UpdateDisplayNameRequest])
      .out(jsonBody[MessageResponse])
      .summary("Update your display name in a tenant")
      .description(
        "Updates the authenticated user's display name within a tenant. Any tenant member can update their own display name. Set to null to clear."
      )
      .tag("Members")

  val updateDisplayNameRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateDisplayNameEndpoint.serverLogic(ctx =>
        (tenantId, req) =>
          Future {
            for
              membership <- authorizationService
                .requireMembership(ctx.accountId, tenantId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              _ <- membershipService
                .updateMemberDisplayName(
                  membership.accountId,
                  tenantId,
                  req.displayName
                )
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield MessageResponse("Display name updated")
          }
      )
    )

  // --- DELETE /api/v1/tenants/{tenant_id}/members/{account_id} ---

  val removeMemberEndpoint =
    base.delete
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "members" / path[UUID]("account_id"))
      .out(jsonBody[MessageResponse])
      .summary("Remove a member from tenant (Owner/Admin)")
      .description(
        "Removes a member from the tenant. Requires the ManageMembers permission (Owner or Admin role). Cannot remove the sole Owner."
      )
      .tag("Members")

  val removeMemberRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      removeMemberEndpoint.serverLogic(ctx =>
        (tenantId, targetAccountId) =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.ManageMembers)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              _ <- membershipService
                .removeMember(
                  membership.accountId,
                  tenantId,
                  targetAccountId
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Member removed")
          }
      )
    )

  // --- POST /api/v1/tenants/{tenant_id}/leave ---

  val leaveTenantEndpoint =
    base.post
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "leave")
      .out(jsonBody[MessageResponse])
      .summary("Leave a tenant (cannot leave as sole Owner)")
      .description(
        "Removes the authenticated user from the tenant. Cannot leave if you are the sole Owner — transfer ownership first."
      )
      .tag("Members")

  val leaveTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      leaveTenantEndpoint.serverLogic(ctx =>
        tenantId =>
          Future {
            membershipService
              .leaveTenant(ctx.accountId, tenantId)
              .map(_ => MessageResponse("Left the tenant"))
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    listMembersEndpoint.endpoint,
    changeRoleEndpoint.endpoint,
    updateDisplayNameEndpoint.endpoint,
    removeMemberEndpoint.endpoint,
    leaveTenantEndpoint.endpoint
  )

  val routes: List[Route] = List(
    listMembersRoute,
    changeRoleRoute,
    updateDisplayNameRoute,
    removeMemberRoute,
    leaveTenantRoute
  )
