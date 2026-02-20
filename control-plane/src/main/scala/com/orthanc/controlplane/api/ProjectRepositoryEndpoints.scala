package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{
  AddRepositoryRequest,
  ErrorResponse,
  Permission,
  ProjectRepositoryResponse,
  TenantRole,
  TestConnectionResponse,
  UpdateRepositoryRequest
}
import com.orthanc.controlplane.service.{ProjectRepositoryService, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class ProjectRepositoryEndpoints(
    projectRepositoryService: ProjectRepositoryService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- POST /api/v1/projects/{project_id}/repositories ---

  val addRepositoryEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "repositories")
      .in(jsonBody[AddRepositoryRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[ProjectRepositoryResponse]))
      .summary("Add a git repository to a project (project owner or Admin/Owner)")
      .description(
        "Registers a new labeled git repository with encrypted credentials on the project. " +
        "The label must be unique within the project. Credentials are encrypted at rest using AES-256-GCM. " +
        "The credential secret (token or private key) is never returned in the response."
      )
      .tag("Project Repositories")

  val addRepositoryRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      addRepositoryEndpoint.serverLogic(ctx =>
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
              result <- projectRepositoryService
                .addRepository(
                  ctx.accountId, projectId, project.tenantId,
                  req.label, req.repository_url, req.credential_type,
                  req.username, req.token, req.private_key, req.passphrase,
                  hasManageAny
                )
                .left
                .map { msg =>
                  if msg.contains("already exists") then ErrorResponse(409, "Conflict", msg)
                  else if msg.contains("must be") || msg.contains("required") || msg.contains("must not") then ErrorResponse(400, "Bad Request", msg)
                  else ErrorResponse(404, "Not Found", msg)
                }
            yield result
          }
      )
    )

  // --- GET /api/v1/projects/{project_id}/repositories ---

  val listRepositoriesEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "repositories")
      .out(jsonBody[List[ProjectRepositoryResponse]])
      .summary("List git repositories for a project (any project member)")
      .description(
        "Returns all registered git repositories for the project. Credentials are masked: " +
        "tokens are not returned, SSH keys show only their fingerprint."
      )
      .tag("Project Repositories")

  val listRepositoriesRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listRepositoriesEndpoint.serverLogic(ctx =>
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
              repos <- projectRepositoryService
                .listRepositories(projectId, project.tenantId)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield repos
          }
      )
    )

  // --- PUT /api/v1/projects/{project_id}/repositories/{repository_id} ---

  val updateRepositoryEndpoint =
    base.put
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "repositories" / path[UUID]("repository_id"))
      .in(jsonBody[UpdateRepositoryRequest])
      .out(jsonBody[ProjectRepositoryResponse])
      .summary("Update a git repository registration (project owner or Admin/Owner)")
      .description(
        "Updates the label, URL, or credentials of an existing repository registration. " +
        "Label, URL, and credential type are required. " +
        "Credential secrets (token, private key, passphrase) are optional on update — " +
        "omit or leave blank to keep existing encrypted values."
      )
      .tag("Project Repositories")

  val updateRepositoryRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateRepositoryEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, repositoryId, req) = input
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
              result <- projectRepositoryService
                .updateRepository(
                  ctx.accountId, projectId, repositoryId, project.tenantId,
                  req.label, req.repository_url, req.credential_type,
                  req.username, req.token, req.private_key, req.passphrase,
                  hasManageAny
                )
                .left
                .map { msg =>
                  if msg.contains("already exists") then ErrorResponse(409, "Conflict", msg)
                  else if msg.contains("must be") || msg.contains("required") || msg.contains("must not") then ErrorResponse(400, "Bad Request", msg)
                  else ErrorResponse(404, "Not Found", msg)
                }
            yield result
          }
      )
    )

  // --- DELETE /api/v1/projects/{project_id}/repositories/{repository_id} ---

  val deleteRepositoryEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "repositories" / path[UUID]("repository_id"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Remove a git repository registration (project owner or Admin/Owner)")
      .description(
        "Removes the repository registration and its encrypted credentials. " +
        "This is a hard delete — the data cannot be recovered."
      )
      .tag("Project Repositories")

  val deleteRepositoryRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteRepositoryEndpoint.serverLogic(ctx =>
        (projectId, repositoryId) =>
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
              _ <- projectRepositoryService
                .removeRepository(
                  ctx.accountId, projectId, repositoryId, project.tenantId, hasManageAny
                )
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield ()
          }
      )
    )

  // --- POST /api/v1/projects/{project_id}/repositories/{repository_id}/test-connection ---

  val testConnectionEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "repositories" / path[UUID]("repository_id") / "test-connection")
      .out(jsonBody[TestConnectionResponse])
      .summary("Test git repository connection (project owner or Admin/Owner)")
      .description(
        "Attempts to connect to the remote repository using the stored credentials. " +
        "Performs a lightweight operation (equivalent to git ls-remote) to verify access. " +
        "Does not modify any data. This is an optional validation action."
      )
      .tag("Project Repositories")

  val testConnectionRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      testConnectionEndpoint.serverLogic(ctx =>
        (projectId, repositoryId) =>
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
              result <- projectRepositoryService
                .testConnection(
                  ctx.accountId, projectId, repositoryId, project.tenantId, hasManageAny
                )
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield result
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    addRepositoryEndpoint.endpoint,
    listRepositoriesEndpoint.endpoint,
    updateRepositoryEndpoint.endpoint,
    deleteRepositoryEndpoint.endpoint,
    testConnectionEndpoint.endpoint
  )

  val routes: List[Route] = List(
    addRepositoryRoute,
    listRepositoriesRoute,
    updateRepositoryRoute,
    deleteRepositoryRoute,
    testConnectionRoute
  )
