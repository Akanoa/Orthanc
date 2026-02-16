package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission}
import com.orthanc.controlplane.service.TenantService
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

final case class CreateTenantRequest(name: String)
object CreateTenantRequest:
  given Encoder[CreateTenantRequest] = deriveEncoder
  given Decoder[CreateTenantRequest] = deriveDecoder
  given Schema[CreateTenantRequest] = Schema.derived

final case class UpdateTenantRequest(name: String)
object UpdateTenantRequest:
  given Encoder[UpdateTenantRequest] = deriveEncoder
  given Decoder[UpdateTenantRequest] = deriveDecoder
  given Schema[UpdateTenantRequest] = Schema.derived

final case class TenantResponse(
    id: UUID,
    name: String,
    createdBy: UUID,
    createdAt: Instant
)
object TenantResponse:
  given Encoder[TenantResponse] = deriveEncoder
  given Decoder[TenantResponse] = deriveDecoder
  given Schema[TenantResponse] = Schema.derived

class TenantEndpoints(
    tenantService: TenantService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val sessionCookieInput = cookie[Option[String]]("session")

  // --- POST /api/v1/tenants ---

  val createTenantEndpoint: PublicEndpoint[
    (Option[String], CreateTenantRequest),
    ErrorResponse,
    TenantResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(jsonBody[CreateTenantRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[TenantResponse])
      .summary("Create a new tenant (caller becomes Owner)")
      .tag("Tenants")

  val createTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createTenantEndpoint.serverLogic { (sessionCookie, req) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            tenant <- tenantService
              .createTenant(accountId, req.name)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield TenantResponse(
            tenant.id,
            tenant.name,
            tenant.createdBy,
            tenant.createdAt
          )
        }
      }
    )

  // --- GET /api/v1/tenants ---

  val listTenantsEndpoint: PublicEndpoint[
    Option[String],
    ErrorResponse,
    List[TenantResponse],
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[List[TenantResponse]])
      .summary("List tenants the current user belongs to")
      .tag("Tenants")

  val listTenantsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listTenantsEndpoint.serverLogic { sessionCookie =>
        Future {
          for accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
          yield tenantService.listTenantsForAccount(accountId).map { t =>
            TenantResponse(t.id, t.name, t.createdBy, t.createdAt)
          }
        }
      }
    )

  // --- GET /api/v1/tenants/{tenant_id} ---

  val getTenantEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    TenantResponse,
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[TenantResponse])
      .summary("Get tenant details (requires membership)")
      .tag("Tenants")

  val getTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getTenantEndpoint.serverLogic { (sessionCookie, tenantId) =>
        Future {
          for
            _ <- AuthDirectives.requireTenantMembership(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId
            )
            tenant <- tenantService
              .getTenant(tenantId)
              .toRight(
                ErrorResponse(404, "Not Found", "Tenant not found")
              )
          yield TenantResponse(
            tenant.id,
            tenant.name,
            tenant.createdBy,
            tenant.createdAt
          )
        }
      }
    )

  // --- PUT /api/v1/tenants/{tenant_id} ---

  val updateTenantEndpoint: PublicEndpoint[
    (Option[String], UUID, UpdateTenantRequest),
    ErrorResponse,
    TenantResponse,
    Any
  ] =
    endpoint.put
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id"))
      .in(jsonBody[UpdateTenantRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[TenantResponse])
      .summary("Update tenant (Owner only)")
      .tag("Tenants")

  val updateTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateTenantEndpoint.serverLogic { (sessionCookie, tenantId, req) =>
        Future {
          for
            membership <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.ManageTenant
            )
            tenant <- tenantService
              .updateTenant(membership.accountId, tenantId, req.name)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield TenantResponse(
            tenant.id,
            tenant.name,
            tenant.createdBy,
            tenant.createdAt
          )
        }
      }
    )

  // --- DELETE /api/v1/tenants/{tenant_id} ---

  val deleteTenantEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.delete
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Delete tenant (Owner only, no active projects/nodes)")
      .tag("Tenants")

  val deleteTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteTenantEndpoint.serverLogic { (sessionCookie, tenantId) =>
        Future {
          for
            membership <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.ManageTenant
            )
            _ <- tenantService
              .deleteTenant(membership.accountId, tenantId)
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          yield MessageResponse("Tenant deleted")
        }
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    createTenantEndpoint,
    listTenantsEndpoint,
    getTenantEndpoint,
    updateTenantEndpoint,
    deleteTenantEndpoint
  )

  val routes: List[Route] = List(
    createTenantRoute,
    listTenantsRoute,
    getTenantRoute,
    updateTenantRoute,
    deleteTenantRoute
  )
