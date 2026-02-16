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

  private val sessionCookieInput = cookie[Option[String]]("session")

  // --- GET /api/v1/tenants/{tenant_id}/members ---

  val listMembersEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    List[MemberResponse],
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "members")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[List[MemberResponse]])
      .summary("List tenant members (requires membership)")
      .tag("Members")

  val listMembersRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listMembersEndpoint.serverLogic { (sessionCookie, tenantId) =>
        Future {
          for _ <- AuthDirectives.requireTenantMembership(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId
            )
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
      }
    )

  // --- PUT /api/v1/tenants/{tenant_id}/members/{account_id}/role ---

  val changeRoleEndpoint: PublicEndpoint[
    (Option[String], UUID, UUID, ChangeRoleRequest),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.put
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(
        path[UUID]("tenant_id") / "members" / path[UUID](
          "account_id"
        ) / "role"
      )
      .in(jsonBody[ChangeRoleRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Change member role (Owner/Admin)")
      .tag("Members")

  val changeRoleRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      changeRoleEndpoint.serverLogic {
        (sessionCookie, tenantId, targetAccountId, req) =>
          Future {
            for
              membership <- AuthDirectives.authorizeForTenant(
                sessionManager,
                authorizationService,
                sessionCookie,
                tenantId,
                Permission.ManageMembers
              )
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
      }
    )

  // --- PUT /api/v1/tenants/{tenant_id}/members/me/display-name ---

  val updateDisplayNameEndpoint: PublicEndpoint[
    (Option[String], UUID, UpdateDisplayNameRequest),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.put
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "members" / "me" / "display-name")
      .in(jsonBody[UpdateDisplayNameRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Update your display name in a tenant")
      .tag("Members")

  val updateDisplayNameRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateDisplayNameEndpoint.serverLogic { (sessionCookie, tenantId, req) =>
        Future {
          for
            membership <- AuthDirectives.requireTenantMembership(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId
            )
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
      }
    )

  // --- DELETE /api/v1/tenants/{tenant_id}/members/{account_id} ---

  val removeMemberEndpoint: PublicEndpoint[
    (Option[String], UUID, UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.delete
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "members" / path[UUID]("account_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Remove a member from tenant (Owner/Admin)")
      .tag("Members")

  val removeMemberRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      removeMemberEndpoint.serverLogic {
        (sessionCookie, tenantId, targetAccountId) =>
          Future {
            for
              membership <- AuthDirectives.authorizeForTenant(
                sessionManager,
                authorizationService,
                sessionCookie,
                tenantId,
                Permission.ManageMembers
              )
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
      }
    )

  // --- POST /api/v1/tenants/{tenant_id}/leave ---

  val leaveTenantEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "leave")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Leave a tenant (cannot leave as sole Owner)")
      .tag("Members")

  val leaveTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      leaveTenantEndpoint.serverLogic { (sessionCookie, tenantId) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            _ <- membershipService
              .leaveTenant(accountId, tenantId)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield MessageResponse("Left the tenant")
        }
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    listMembersEndpoint,
    changeRoleEndpoint,
    updateDisplayNameEndpoint,
    removeMemberEndpoint,
    leaveTenantEndpoint
  )

  val routes: List[Route] = List(
    listMembersRoute,
    changeRoleRoute,
    updateDisplayNameRoute,
    removeMemberRoute,
    leaveTenantRoute
  )
