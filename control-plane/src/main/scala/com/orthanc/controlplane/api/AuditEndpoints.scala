package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission}
import com.orthanc.controlplane.repository.AuditRepository
import com.typesafe.scalalogging.LazyLogging
import io.circe.{Encoder, Decoder, Json}
import io.circe.generic.semiauto.*
import io.circe.parser.{parse => parseJson}
import org.apache.pekko.http.scaladsl.server.Route
import scalikejdbc.*
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

// --- Response models ---

final case class AuditEntryResponse(
    id: UUID,
    actorId: UUID,
    action: String,
    resourceType: String,
    resourceId: UUID,
    details: Option[Json],
    createdAt: Instant
)
object AuditEntryResponse:
  given Encoder[AuditEntryResponse] = deriveEncoder
  given Decoder[AuditEntryResponse] = deriveDecoder
  given Schema[AuditEntryResponse] = Schema.derived

final case class AuditPageResponse(
    entries: List[AuditEntryResponse],
    total: Long,
    limit: Int,
    offset: Int
)
object AuditPageResponse:
  given Encoder[AuditPageResponse] = deriveEncoder
  given Decoder[AuditPageResponse] = deriveDecoder
  given Schema[AuditPageResponse] = Schema.derived

class AuditEndpoints(
    auditRepository: AuditRepository,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val sessionCookieInput = cookie[Option[String]]("session")

  // --- GET /api/v1/tenants/{tenant_id}/audit ---

  val listAuditEndpoint: PublicEndpoint[
    (
        Option[String],
        UUID,
        Option[String],
        Option[String],
        Option[Int],
        Option[Int]
    ),
    ErrorResponse,
    AuditPageResponse,
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "audit")
      .in(query[Option[String]]("resource_type"))
      .in(query[Option[String]]("action"))
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[AuditPageResponse])
      .summary("List audit entries for a tenant (Admin/Owner)")
      .tag("Audit")

  val listAuditRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listAuditEndpoint.serverLogic {
        (sessionCookie, tenantId, resourceType, action, limitOpt, offsetOpt) =>
          Future {
            for _ <- AuthDirectives.authorizeForTenant(
                sessionManager,
                authorizationService,
                sessionCookie,
                tenantId,
                Permission.ViewAudit
              )
            yield
              val limit = limitOpt.getOrElse(50).min(200).max(1)
              val offset = offsetOpt.getOrElse(0).max(0)
              val (entries, total) = DB.readOnly { implicit session =>
                auditRepository.findByTenantId(
                  tenantId,
                  resourceType,
                  action,
                  limit,
                  offset
                )
              }
              AuditPageResponse(
                entries = entries.map { e =>
                  AuditEntryResponse(
                    id = e.id,
                    actorId = e.actorId,
                    action = e.action,
                    resourceType = e.resourceType,
                    resourceId = e.resourceId,
                    details = e.details.flatMap(parseJson(_).toOption),
                    createdAt = e.createdAt
                  )
                },
                total = total,
                limit = limit,
                offset = offset
              )
          }
      }
    )

  val endpoints: List[AnyEndpoint] = List(listAuditEndpoint)

  val routes: List[Route] = List(listAuditRoute)
