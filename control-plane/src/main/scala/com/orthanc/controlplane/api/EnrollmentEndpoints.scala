package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission, TenantRole}
import com.orthanc.controlplane.service.{
  EnrollmentScopeService,
  EnrollmentService,
  ProjectService
}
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

final case class CreateEnrollmentTokenRequest(
    label: Option[String],
    requestedCpuCores: Option[Double],
    requestedRamMb: Option[Long],
    requestedDiskStorageMb: Option[Int]
)
object CreateEnrollmentTokenRequest:
  given Encoder[CreateEnrollmentTokenRequest] = deriveEncoder
  given Decoder[CreateEnrollmentTokenRequest] = deriveDecoder
  given Schema[CreateEnrollmentTokenRequest] = Schema.derived

final case class EnrollmentTokenResponse(tokenId: UUID, tokenSecret: String)
object EnrollmentTokenResponse:
  given Encoder[EnrollmentTokenResponse] = deriveEncoder
  given Decoder[EnrollmentTokenResponse] = deriveDecoder
  given Schema[EnrollmentTokenResponse] = Schema.derived

final case class NarrowScopeRequest(projectId: UUID)
object NarrowScopeRequest:
  given Encoder[NarrowScopeRequest] = deriveEncoder
  given Decoder[NarrowScopeRequest] = deriveDecoder
  given Schema[NarrowScopeRequest] = Schema.derived

final case class UnenrollNodeRestRequest(reason: Option[String])
object UnenrollNodeRestRequest:
  given Encoder[UnenrollNodeRestRequest] = deriveEncoder
  given Decoder[UnenrollNodeRestRequest] = deriveDecoder
  given Schema[UnenrollNodeRestRequest] = Schema.derived

final case class EnrolledNodeResponse(
    nodeId: UUID,
    projectId: UUID,
    hostname: String,
    status: String,
    reservedCpuCores: Double,
    reservedRamMb: Long,
    agentVersion: Option[String],
    enrolledAt: Instant,
    lastHeartbeatAt: Option[Instant],
    decommissionedAt: Option[Instant],
    nodeTotalReservedCpuCores: Double,
    nodeTotalReservedRamMb: Long,
    nodeTotalReservedDiskStorageMb: Int
)
object EnrolledNodeResponse:
  given Encoder[EnrolledNodeResponse] = deriveEncoder
  given Decoder[EnrolledNodeResponse] = deriveDecoder
  given Schema[EnrolledNodeResponse] = Schema.derived

class EnrollmentEndpoints(
    enrollmentScopeService: EnrollmentScopeService,
    enrollmentService: EnrollmentService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- POST /api/v1/tenants/{tenant_id}/enrollment-tokens ---

  val createTenantTokenEndpoint =
    base.post
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "enrollment-tokens")
      .in(jsonBody[CreateEnrollmentTokenRequest])
      .out(jsonBody[EnrollmentTokenResponse])
      .summary("Create tenant-scoped enrollment token (Admin/Owner)")
      .description(
        "Creates a tenant-scoped enrollment token for registering new node agents. Requires the CreateTenantEnrollmentToken permission (Admin or Owner role)."
      )
      .tag("Enrollment")

  val createTenantTokenRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createTenantTokenEndpoint.serverLogic(ctx =>
        (tenantId, req) =>
          Future {
            for
              membership <- authorizationService
                .authorize(
                  ctx.accountId,
                  tenantId,
                  Permission.CreateTenantEnrollmentToken
                )
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              result <- enrollmentScopeService
                .createTenantScopedToken(
                  membership.accountId,
                  tenantId,
                  req.label,
                  req.requestedCpuCores.getOrElse(0.0),
                  req.requestedRamMb.getOrElse(0L),
                  req.requestedDiskStorageMb.getOrElse(0)
                )
                .left
                .map(msg => ErrorResponse(500, "Internal Server Error", msg))
            yield EnrollmentTokenResponse(result._1, result._2)
          }
      )
    )

  // --- POST /api/v1/projects/{project_id}/enrollment-tokens ---

  val createProjectTokenEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "enrollment-tokens")
      .in(jsonBody[CreateEnrollmentTokenRequest])
      .out(jsonBody[EnrollmentTokenResponse])
      .summary(
        "Create project-scoped enrollment token (project owner or Admin/Owner)"
      )
      .description(
        "Creates a project-scoped enrollment token for registering node agents restricted to a specific project. Requires the CreateProjectEnrollmentToken permission and either project ownership or ManageAnyProject permission."
      )
      .tag("Enrollment")

  val createProjectTokenRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createProjectTokenEndpoint.serverLogic(ctx =>
        (projectId, req) =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              membership <- authorizationService
                .authorize(
                  ctx.accountId,
                  project.tenantId,
                  Permission.CreateProjectEnrollmentToken
                )
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              _ <-
                if project.ownerId == membership.accountId ||
                  TenantRole.hasPermission(
                    membership.role,
                    Permission.ManageAnyProject
                  )
                then Right(())
                else
                  Left(
                    ErrorResponse(
                      404,
                      "Not Found",
                      "Resource not found"
                    )
                  )
              result <- enrollmentScopeService
                .createProjectScopedToken(
                  membership.accountId,
                  projectId,
                  project.tenantId,
                  req.label,
                  req.requestedCpuCores.getOrElse(0.0),
                  req.requestedRamMb.getOrElse(0L),
                  req.requestedDiskStorageMb.getOrElse(0)
                )
                .left
                .map(msg => ErrorResponse(500, "Internal Server Error", msg))
            yield EnrollmentTokenResponse(result._1, result._2)
          }
      )
    )

  // --- POST /api/v1/nodes/{node_id}/narrow-scope ---

  val narrowScopeEndpoint =
    base.post
      .in("api" / "v1" / "nodes")
      .in(path[UUID]("node_id") / "narrow-scope")
      .in(jsonBody[NarrowScopeRequest])
      .out(jsonBody[MessageResponse])
      .summary("Narrow node scope from TENANT to PROJECT (Admin/Owner)")
      .description(
        "Narrows a tenant-scoped node's scope to a specific project. Requires the ManageNodes permission (Admin or Owner role). The node must currently be tenant-scoped."
      )
      .tag("Enrollment")

  val narrowScopeRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      narrowScopeEndpoint.serverLogic(ctx =>
        (nodeId, req) =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(req.projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              membership <- authorizationService
                .authorize(
                  ctx.accountId,
                  project.tenantId,
                  Permission.ManageNodes
                )
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              _ <- enrollmentScopeService
                .narrowNodeScope(
                  membership.accountId,
                  nodeId,
                  req.projectId,
                  project.tenantId
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Node scope narrowed to project")
          }
      )
    )

  // --- GET /api/v1/projects/{project_id}/nodes ---

  val listEnrolledNodesEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "nodes")
      .out(jsonBody[List[EnrolledNodeResponse]])
      .summary(
        "List enrolled nodes for a project (requires tenant membership)"
      )
      .description(
        "Returns all enrolled node agents for the specified project. Requires the ViewNodes permission (any tenant role). Nodes are sorted by enrollment date (most recent first)."
      )
      .tag("Enrollment")

  val listEnrolledNodesRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listEnrolledNodesEndpoint.serverLogic(ctx =>
        projectId =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              _ <- authorizationService
                .authorize(
                  ctx.accountId,
                  project.tenantId,
                  Permission.ViewNodes
                )
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              enrichedNodes <- enrollmentService
                .listEnrolledNodes(projectId, None)
                .left
                .map(msg => ErrorResponse(500, "Internal Server Error", msg))
            yield enrichedNodes
              .sortBy(_.registration.enrolledAt)(using Ordering[Instant].reverse)
              .map(en =>
                val n = en.registration
                val total = en.totalReserved
                EnrolledNodeResponse(
                  nodeId = n.id,
                  projectId = n.projectId,
                  hostname = n.nodeHostname,
                  status = n.status,
                  reservedCpuCores = n.reservedCpuCores,
                  reservedRamMb = n.reservedRamMb,
                  agentVersion = n.nodeAgentVersion,
                  enrolledAt = n.enrolledAt,
                  lastHeartbeatAt = n.lastHeartbeatAt,
                  decommissionedAt = n.decommissionedAt,
                  nodeTotalReservedCpuCores = total.cpuCores,
                  nodeTotalReservedRamMb = total.ramMb,
                  nodeTotalReservedDiskStorageMb = total.diskStorageMb
                )
              )
          }
      )
    )

  // --- DELETE /api/v1/projects/{project_id}/nodes/{node_id} ---

  val unenrollNodeEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "nodes" / path[UUID]("node_id"))
      .in(jsonBody[UnenrollNodeRestRequest])
      .out(jsonBody[MessageResponse])
      .summary("Unenroll a node from a project (Admin/Owner)")
      .description(
        "Initiates the unenroll process for a node in a project, transitioning its status from ACTIVE or STALE to DRAINING. " +
          "The node agent will receive a DIRECTIVE_UNENROLL_PROJECT on its next heartbeat. " +
          "Requires the ManageNodes permission (Admin or Owner role)."
      )
      .tag("Enrollment")

  val unenrollNodeRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      unenrollNodeEndpoint.serverLogic(ctx =>
        (projectId, nodeId, req) =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              membership <- authorizationService
                .authorize(
                  ctx.accountId,
                  project.tenantId,
                  Permission.ManageNodes
                )
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              _ <- enrollmentService
                .unenrollNode(
                  nodeId,
                  projectId,
                  req.reason.getOrElse(""),
                  membership.accountId
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Node unenrolled")
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    createTenantTokenEndpoint.endpoint,
    createProjectTokenEndpoint.endpoint,
    narrowScopeEndpoint.endpoint,
    listEnrolledNodesEndpoint.endpoint,
    unenrollNodeEndpoint.endpoint
  )

  val routes: List[Route] = List(
    createTenantTokenRoute,
    createProjectTokenRoute,
    narrowScopeRoute,
    listEnrolledNodesRoute,
    unenrollNodeRoute
  )
