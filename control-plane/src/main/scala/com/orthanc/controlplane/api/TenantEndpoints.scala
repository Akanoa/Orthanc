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
    createdAt: Instant,
    role: String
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

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- POST /api/v1/tenants ---

  val createTenantEndpoint =
    base.post
      .in("api" / "v1" / "tenants")
      .in(jsonBody[CreateTenantRequest])
      .out(jsonBody[TenantResponse])
      .summary("Create a new tenant (caller becomes Owner)")
      .description(
        "Creates a new tenant organization. The authenticated user automatically becomes the Owner with full administrative privileges."
      )
      .tag("Tenants")

  val createTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createTenantEndpoint.serverLogic(ctx =>
        req =>
          Future {
            tenantService
              .createTenant(ctx.accountId, req.name)
              .map(tenant =>
                TenantResponse(
                  tenant.id,
                  tenant.name,
                  tenant.createdBy,
                  tenant.createdAt,
                  "Owner"
                )
              )
              .left
              .map(msg => ErrorResponse(409, "Conflict", msg))
          }
      )
    )

  // --- GET /api/v1/tenants ---

  val listTenantsEndpoint =
    base.get
      .in("api" / "v1" / "tenants")
      .out(jsonBody[List[TenantResponse]])
      .summary("List tenants the current user belongs to")
      .description(
        "Returns all tenants where the authenticated user has an active membership, regardless of role."
      )
      .tag("Tenants")

  val listTenantsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listTenantsEndpoint.serverLogic(ctx =>
        _ =>
          Future {
            Right(
              tenantService
                .listTenantsWithRoleForAccount(ctx.accountId)
                .map { (t, role) =>
                  TenantResponse(
                    t.id,
                    t.name,
                    t.createdBy,
                    t.createdAt,
                    role.toString
                  )
                }
            )
          }
      )
    )

  // --- GET /api/v1/tenants/{tenant_id} ---

  val getTenantEndpoint =
    base.get
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id"))
      .out(jsonBody[TenantResponse])
      .summary("Get tenant details (requires membership)")
      .description(
        "Returns details for a specific tenant. Requires active membership in the tenant; non-members receive 404 to avoid leaking tenant existence."
      )
      .tag("Tenants")

  val getTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getTenantEndpoint.serverLogic(ctx =>
        tenantId =>
          Future {
            for
              membership <- authorizationService
                .requireMembership(ctx.accountId, tenantId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              tenant <- tenantService
                .getTenant(tenantId)
                .toRight(
                  ErrorResponse(404, "Not Found", "Tenant not found")
                )
            yield TenantResponse(
              tenant.id,
              tenant.name,
              tenant.createdBy,
              tenant.createdAt,
              membership.role.toString
            )
          }
      )
    )

  // --- PUT /api/v1/tenants/{tenant_id} ---

  val updateTenantEndpoint =
    base.put
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id"))
      .in(jsonBody[UpdateTenantRequest])
      .out(jsonBody[TenantResponse])
      .summary("Update tenant (Owner only)")
      .description(
        "Updates the tenant name. Requires the ManageTenant permission (Owner role only)."
      )
      .tag("Tenants")

  val updateTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateTenantEndpoint.serverLogic(ctx =>
        (tenantId, req) =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.ManageTenant)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              tenant <- tenantService
                .updateTenant(membership.accountId, tenantId, req.name)
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield TenantResponse(
              tenant.id,
              tenant.name,
              tenant.createdBy,
              tenant.createdAt,
              membership.role.toString
            )
          }
      )
    )

  // --- DELETE /api/v1/tenants/{tenant_id} ---

  val deleteTenantEndpoint =
    base.delete
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id"))
      .out(jsonBody[MessageResponse])
      .summary("Delete tenant (Owner only, no active projects/nodes)")
      .description(
        "Soft-deletes the tenant. Requires the ManageTenant permission (Owner role only). Fails if the tenant has active projects or enrolled nodes."
      )
      .tag("Tenants")

  val deleteTenantRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteTenantEndpoint.serverLogic(ctx =>
        tenantId =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.ManageTenant)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              _ <- tenantService
                .deleteTenant(membership.accountId, tenantId)
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Tenant deleted")
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    createTenantEndpoint.endpoint,
    listTenantsEndpoint.endpoint,
    getTenantEndpoint.endpoint,
    updateTenantEndpoint.endpoint,
    deleteTenantEndpoint.endpoint
  )

  val routes: List[Route] = List(
    createTenantRoute,
    listTenantsRoute,
    getTenantRoute,
    updateTenantRoute,
    deleteTenantRoute
  )
