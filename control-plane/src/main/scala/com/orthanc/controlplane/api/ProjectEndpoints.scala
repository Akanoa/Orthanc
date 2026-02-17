package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission, TenantRole}
import com.orthanc.controlplane.service.ProjectService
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

final case class CreateProjectRequest(name: String)
object CreateProjectRequest:
  given Encoder[CreateProjectRequest] = deriveEncoder
  given Decoder[CreateProjectRequest] = deriveDecoder
  given Schema[CreateProjectRequest] = Schema.derived

final case class UpdateProjectRequest(name: String)
object UpdateProjectRequest:
  given Encoder[UpdateProjectRequest] = deriveEncoder
  given Decoder[UpdateProjectRequest] = deriveDecoder
  given Schema[UpdateProjectRequest] = Schema.derived

final case class ProjectResponse(
    id: UUID,
    tenantId: UUID,
    name: String,
    ownerId: UUID,
    createdAt: Instant
)
object ProjectResponse:
  given Encoder[ProjectResponse] = deriveEncoder
  given Decoder[ProjectResponse] = deriveDecoder
  given Schema[ProjectResponse] = Schema.derived

class ProjectEndpoints(
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- POST /api/v1/tenants/{tenant_id}/projects ---

  val createProjectEndpoint =
    base.post
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "projects")
      .in(jsonBody[CreateProjectRequest])
      .out(jsonBody[ProjectResponse])
      .summary("Create a project in a tenant (Member+)")
      .description(
        "Creates a new project within the specified tenant. The authenticated user becomes the project owner. Requires the CreateProject permission (Member role or above)."
      )
      .tag("Projects")

  val createProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createProjectEndpoint.serverLogic(ctx =>
        (tenantId, req) =>
          Future {
            for
              membership <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.CreateProject)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              project <- projectService
                .createProject(membership.accountId, tenantId, req.name)
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield ProjectResponse(
              project.id,
              project.tenantId,
              project.name,
              project.ownerId,
              project.createdAt
            )
          }
      )
    )

  // --- GET /api/v1/tenants/{tenant_id}/projects ---

  val listProjectsEndpoint =
    base.get
      .in("api" / "v1" / "tenants")
      .in(path[UUID]("tenant_id") / "projects")
      .out(jsonBody[List[ProjectResponse]])
      .summary("List projects in a tenant (requires membership)")
      .description(
        "Returns all projects in the specified tenant. Requires the ViewProjects permission (any role)."
      )
      .tag("Projects")

  val listProjectsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listProjectsEndpoint.serverLogic(ctx =>
        tenantId =>
          Future {
            for _ <- authorizationService
                .authorize(ctx.accountId, tenantId, Permission.ViewProjects)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
            yield projectService.listProjects(tenantId).map { p =>
              ProjectResponse(p.id, p.tenantId, p.name, p.ownerId, p.createdAt)
            }
          }
      )
    )

  // --- GET /api/v1/projects/{project_id} ---

  val getProjectEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id"))
      .out(jsonBody[ProjectResponse])
      .summary("Get project details (requires membership in project's tenant)")
      .description(
        "Returns details for a specific project. Requires active membership in the project's parent tenant."
      )
      .tag("Projects")

  val getProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getProjectEndpoint.serverLogic(ctx =>
        projectId =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              _ <- authorizationService
                .requireMembership(ctx.accountId, project.tenantId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
            yield ProjectResponse(
              project.id,
              project.tenantId,
              project.name,
              project.ownerId,
              project.createdAt
            )
          }
      )
    )

  // --- PUT /api/v1/projects/{project_id} ---

  val updateProjectEndpoint =
    base.put
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id"))
      .in(jsonBody[UpdateProjectRequest])
      .out(jsonBody[ProjectResponse])
      .summary("Update project (project owner or Admin/Owner)")
      .description(
        "Updates the project name. Allowed for the project owner, or tenant Admin/Owner with ManageAnyProject permission."
      )
      .tag("Projects")

  val updateProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateProjectEndpoint.serverLogic(ctx =>
        (projectId, req) =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              membership <- authorizationService
                .requireMembership(ctx.accountId, project.tenantId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              hasManageAny = TenantRole.hasPermission(
                membership.role,
                Permission.ManageAnyProject
              )
              updated <- projectService
                .updateProject(
                  membership.accountId,
                  projectId,
                  project.tenantId,
                  req.name,
                  hasManageAny
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield ProjectResponse(
              updated.id,
              updated.tenantId,
              updated.name,
              updated.ownerId,
              updated.createdAt
            )
          }
      )
    )

  // --- DELETE /api/v1/projects/{project_id} ---

  val deleteProjectEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id"))
      .out(jsonBody[MessageResponse])
      .summary("Delete project (project owner or Admin/Owner)")
      .description(
        "Deletes the project. Allowed for the project owner, or tenant Admin/Owner with ManageAnyProject permission."
      )
      .tag("Projects")

  val deleteProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteProjectEndpoint.serverLogic(ctx =>
        projectId =>
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
              membership <- authorizationService
                .requireMembership(ctx.accountId, project.tenantId)
                .left
                .map(_ => ErrorResponse(404, "Not Found", "Resource not found"))
              hasManageAny = TenantRole.hasPermission(
                membership.role,
                Permission.ManageAnyProject
              )
              _ <- projectService
                .deleteProject(
                  membership.accountId,
                  projectId,
                  project.tenantId,
                  hasManageAny
                )
                .left
                .map(msg => ErrorResponse(409, "Conflict", msg))
            yield MessageResponse("Project deleted")
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    createProjectEndpoint.endpoint,
    listProjectsEndpoint.endpoint,
    getProjectEndpoint.endpoint,
    updateProjectEndpoint.endpoint,
    deleteProjectEndpoint.endpoint
  )

  val routes: List[Route] = List(
    createProjectRoute,
    listProjectsRoute,
    getProjectRoute,
    updateProjectRoute,
    deleteProjectRoute
  )
