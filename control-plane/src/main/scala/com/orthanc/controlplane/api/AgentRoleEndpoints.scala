package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{
  AddAgentRoleRequest,
  AgentRoleResponse,
  ErrorResponse,
  Permission,
  TenantRole,
  UpdateAgentRoleRequest
}
import com.orthanc.controlplane.service.{AgentRoleService, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class AgentRoleEndpoints(
    agentRoleService: AgentRoleService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  private def mapServiceError(msg: String): ErrorResponse =
    if msg.contains("already exists") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("already used by role") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("still assigned") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("dependent agents") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("must be") || msg.contains("must not") || msg.contains("cannot spawn") || msg.contains("Invalid spawn target") || msg.contains("Invalid permission IDs") then ErrorResponse(400, "Bad Request", msg)
    else ErrorResponse(404, "Not Found", msg)

  // --- POST /api/v1/projects/{project_id}/agent-roles ---

  val addRoleEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "agent-roles")
      .in(jsonBody[AddAgentRoleRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[AgentRoleResponse]))
      .summary("Create a new agent role")
      .description(
        "Creates a named agent role scoped to the project with an optional default context " +
        "describing the agent's persona and purpose. Labels must be unique within the project."
      )
      .tag("Agent Roles")

  val addRoleRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      addRoleEndpoint.serverLogic(ctx =>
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
              result <- agentRoleService
                .addRole(
                  ctx.accountId, projectId, project.tenantId,
                  req.label, req.default_context, req.spawn_target_ids, req.permission_ids, hasManageAny
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- GET /api/v1/projects/{project_id}/agent-roles ---

  val listRolesEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "agent-roles")
      .out(jsonBody[List[AgentRoleResponse]])
      .summary("List agent roles for a project")
      .description(
        "Returns all agent roles scoped to the project, sorted alphabetically by label. " +
        "Each role includes a provider_count indicating how many providers have it assigned."
      )
      .tag("Agent Roles")

  val listRolesRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listRolesEndpoint.serverLogic(ctx =>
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
              roles <- agentRoleService
                .listRoles(projectId, project.tenantId)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield roles
          }
      )
    )

  // --- PUT /api/v1/projects/{project_id}/agent-roles/{role_id} ---

  val updateRoleEndpoint =
    base.put
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "agent-roles" / path[UUID]("role_id"))
      .in(jsonBody[UpdateAgentRoleRequest])
      .out(jsonBody[AgentRoleResponse])
      .summary("Update an agent role")
      .description(
        "Updates the label and/or default context of an existing role. " +
        "All fields are optional — omit to keep existing values. " +
        "To clear the context, send an empty string."
      )
      .tag("Agent Roles")

  val updateRoleRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateRoleEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, roleId, req) = input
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
              result <- agentRoleService
                .updateRole(
                  ctx.accountId, projectId, roleId, project.tenantId,
                  req.label, req.default_context, req.spawn_target_ids, req.permission_ids, hasManageAny
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- DELETE /api/v1/projects/{project_id}/agent-roles/{role_id} ---

  val deleteRoleEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "agent-roles" / path[UUID]("role_id"))
      .in(query[Option[Boolean]]("confirm"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete an agent role")
      .description(
        "Deletes the role. Returns 409 if the role has dependent agents — " +
        "pass ?confirm=true to force deletion (cascades to agents and conversations)."
      )
      .tag("Agent Roles")

  val deleteRoleRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteRoleEndpoint.serverLogic(ctx =>
        (projectId, roleId, confirm) =>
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
              _ <- agentRoleService
                .deleteRole(
                  ctx.accountId, projectId, roleId, project.tenantId, hasManageAny,
                  confirm = confirm.getOrElse(false)
                )
                .left
                .map(mapServiceError)
            yield ()
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    addRoleEndpoint.endpoint,
    listRolesEndpoint.endpoint,
    updateRoleEndpoint.endpoint,
    deleteRoleEndpoint.endpoint
  )

  val routes: List[Route] = List(
    addRoleRoute,
    listRolesRoute,
    updateRoleRoute,
    deleteRoleRoute
  )
