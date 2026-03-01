package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{
  AgentResponse,
  CreateAgentRequest,
  ErrorResponse,
  UpdateAgentRequest
}
import com.orthanc.controlplane.service.{AgentService, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class AgentEndpoints(
    agentService: AgentService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  private def mapServiceError(msg: String): ErrorResponse =
    if msg.contains("already used") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("must not be empty") || msg.contains("must be") then
      ErrorResponse(400, "Bad Request", msg)
    else if msg.contains("not found") then
      ErrorResponse(404, "Not Found", msg)
    else ErrorResponse(400, "Bad Request", msg)

  // --- POST /api/v1/projects/{projectId}/agents ---

  val createAgentEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("projectId") / "agents")
      .in(jsonBody[CreateAgentRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[AgentResponse]))
      .summary("Create a new agent")
      .description(
        "Creates an agent instance for the project from a role and AI provider. " +
          "Optionally specify a persona name (1-50 chars, unique per project). " +
          "If omitted, a name is auto-assigned from the persona pool."
      )
      .tag("Agents")

  val createAgentRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createAgentEndpoint.serverLogic(ctx =>
        (projectId, req) =>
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
              result <- agentService
                .createAgent(
                  ctx.accountId,
                  projectId,
                  req.role_id,
                  req.provider_id,
                  req.persona_name
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- GET /api/v1/projects/{projectId}/agents ---

  val listAgentsEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("projectId") / "agents")
      .out(jsonBody[List[AgentResponse]])
      .summary("List agents for a project")
      .description(
        "Returns all agents for the project with role and provider labels."
      )
      .tag("Agents")

  val listAgentsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listAgentsEndpoint.serverLogic(ctx =>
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
            yield agentService.listAgents(projectId)
          }
      )
    )

  // --- PUT /api/v1/projects/{projectId}/agents/{agentId} ---

  val updateAgentEndpoint =
    base.put
      .in("api" / "v1" / "projects")
      .in(path[UUID]("projectId") / "agents" / path[UUID]("agentId"))
      .in(jsonBody[UpdateAgentRequest])
      .out(jsonBody[AgentResponse])
      .summary("Update an agent")
      .description(
        "Updates the agent's persona name and/or AI provider. " +
        "All fields are optional — omit to keep existing values."
      )
      .tag("Agents")

  val updateAgentRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateAgentEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, agentId, req) = input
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
              result <- agentService
                .updateAgent(ctx.accountId, projectId, agentId, req.persona_name, req.provider_id)
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- DELETE /api/v1/projects/{projectId}/agents/{agentId} ---

  val deleteAgentEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("projectId") / "agents" / path[UUID]("agentId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete an agent")
      .description(
        "Deletes the agent and its conversation (cascade)."
      )
      .tag("Agents")

  val deleteAgentRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteAgentEndpoint.serverLogic(ctx =>
        (projectId, agentId) =>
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
              _ <- agentService
                .deleteAgent(ctx.accountId, projectId, agentId)
                .left
                .map(mapServiceError)
            yield ()
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    createAgentEndpoint.endpoint,
    listAgentsEndpoint.endpoint,
    updateAgentEndpoint.endpoint,
    deleteAgentEndpoint.endpoint
  )

  val routes: List[Route] = List(
    createAgentRoute,
    listAgentsRoute,
    updateAgentRoute,
    deleteAgentRoute
  )
