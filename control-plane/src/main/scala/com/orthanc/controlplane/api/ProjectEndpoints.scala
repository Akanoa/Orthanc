package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission}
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

  private val sessionCookieInput = cookie[Option[String]]("session")

  // --- POST /api/v1/tenants/{tenant_id}/projects ---

  val createProjectEndpoint: PublicEndpoint[
    (Option[String], UUID, CreateProjectRequest),
    ErrorResponse,
    ProjectResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "projects")
      .in(jsonBody[CreateProjectRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[ProjectResponse])
      .summary("Create a project in a tenant (Member+)")
      .tag("Projects")

  val createProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createProjectEndpoint.serverLogic { (sessionCookie, tenantId, req) =>
        Future {
          for
            membership <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.CreateProject
            )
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
      }
    )

  // --- GET /api/v1/tenants/{tenant_id}/projects ---

  val listProjectsEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    List[ProjectResponse],
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "projects")
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[List[ProjectResponse]])
      .summary("List projects in a tenant (requires membership)")
      .tag("Projects")

  val listProjectsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listProjectsEndpoint.serverLogic { (sessionCookie, tenantId) =>
        Future {
          for _ <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.ViewProjects
            )
          yield projectService.listProjects(tenantId).map { p =>
            ProjectResponse(p.id, p.tenantId, p.name, p.ownerId, p.createdAt)
          }
        }
      }
    )

  // --- GET /api/v1/projects/{project_id} ---

  val getProjectEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    ProjectResponse,
    Any
  ] =
    endpoint.get
      .in("api" / "v1" / "projects")
      .in(sessionCookieInput)
      .in(path[UUID]("project_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[ProjectResponse])
      .summary("Get project details (requires membership in project's tenant)")
      .tag("Projects")

  val getProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getProjectEndpoint.serverLogic { (sessionCookie, projectId) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            // Look up the project first to find its tenant
            project <- projectService
              .getProjectForAuth(projectId)
              .left
              .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
            // Verify membership in that tenant
            _ <- AuthDirectives.requireTenantMembership(
              sessionManager,
              authorizationService,
              sessionCookie,
              project.tenantId
            )
          yield ProjectResponse(
            project.id,
            project.tenantId,
            project.name,
            project.ownerId,
            project.createdAt
          )
        }
      }
    )

  // --- PUT /api/v1/projects/{project_id} ---

  val updateProjectEndpoint: PublicEndpoint[
    (Option[String], UUID, UpdateProjectRequest),
    ErrorResponse,
    ProjectResponse,
    Any
  ] =
    endpoint.put
      .in("api" / "v1" / "projects")
      .in(sessionCookieInput)
      .in(path[UUID]("project_id"))
      .in(jsonBody[UpdateProjectRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[ProjectResponse])
      .summary("Update project (project owner or Admin/Owner)")
      .tag("Projects")

  val updateProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateProjectEndpoint.serverLogic { (sessionCookie, projectId, req) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            project <- projectService
              .getProjectForAuth(projectId)
              .left
              .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
            membership <- AuthDirectives.requireTenantMembership(
              sessionManager,
              authorizationService,
              sessionCookie,
              project.tenantId
            )
            hasManageAny = com.orthanc.controlplane.model.TenantRole
              .hasPermission(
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
      }
    )

  // --- DELETE /api/v1/projects/{project_id} ---

  val deleteProjectEndpoint: PublicEndpoint[
    (Option[String], UUID),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.delete
      .in("api" / "v1" / "projects")
      .in(sessionCookieInput)
      .in(path[UUID]("project_id"))
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Delete project (project owner or Admin/Owner)")
      .tag("Projects")

  val deleteProjectRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteProjectEndpoint.serverLogic { (sessionCookie, projectId) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            project <- projectService
              .getProjectForAuth(projectId)
              .left
              .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
            membership <- AuthDirectives.requireTenantMembership(
              sessionManager,
              authorizationService,
              sessionCookie,
              project.tenantId
            )
            hasManageAny = com.orthanc.controlplane.model.TenantRole
              .hasPermission(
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
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    createProjectEndpoint,
    listProjectsEndpoint,
    getProjectEndpoint,
    updateProjectEndpoint,
    deleteProjectEndpoint
  )

  val routes: List[Route] = List(
    createProjectRoute,
    listProjectsRoute,
    getProjectRoute,
    updateProjectRoute,
    deleteProjectRoute
  )
