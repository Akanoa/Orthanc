package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{
  AddAiProviderRequest,
  AiProviderListModelsResponse,
  AiProviderResponse,
  AiProviderTestConnectionResponse,
  ErrorResponse,
  Permission,
  TenantRole,
  UpdateAiProviderRequest
}
import com.orthanc.controlplane.service.{AiProviderService, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class AiProviderEndpoints(
    aiProviderService: AiProviderService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  private def mapServiceError(msg: String): ErrorResponse =
    if msg.contains("already exists") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("must be") || msg.contains("must not") || msg.contains("must start") then ErrorResponse(400, "Bad Request", msg)
    else ErrorResponse(404, "Not Found", msg)

  // --- POST /api/v1/projects/{project_id}/ai-providers ---

  val addProviderEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-providers")
      .in(jsonBody[AddAiProviderRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[AiProviderResponse]))
      .summary("Add an AI provider to a project")
      .description(
        "Registers a new AI provider configuration linked to an existing credential. " +
        "The provider inherits provider type, endpoint URL, and API key from the credential. " +
        "Only label and default model are specified here."
      )
      .tag("AI Providers")

  val addProviderRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      addProviderEndpoint.serverLogic(ctx =>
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
              result <- aiProviderService
                .addProvider(
                  ctx.accountId, projectId, project.tenantId,
                  req.label, req.credential_id, req.default_model,
                  hasManageAny
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- GET /api/v1/projects/{project_id}/ai-providers ---

  val listProvidersEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-providers")
      .out(jsonBody[List[AiProviderResponse]])
      .summary("List AI providers for a project")
      .description(
        "Returns all AI provider configurations for the project with credential metadata " +
        "denormalized (provider_type, endpoint_url, has_api_key, credential_label)."
      )
      .tag("AI Providers")

  val listProvidersRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listProvidersEndpoint.serverLogic(ctx =>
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
              providers <- aiProviderService
                .listProviders(projectId, project.tenantId)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield providers
          }
      )
    )

  // --- PUT /api/v1/projects/{project_id}/ai-providers/{provider_id} ---

  val updateProviderEndpoint =
    base.put
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-providers" / path[UUID]("provider_id"))
      .in(jsonBody[UpdateAiProviderRequest])
      .out(jsonBody[AiProviderResponse])
      .summary("Update an AI provider configuration")
      .description(
        "Updates the label, credential reference, or default model of an existing AI provider. " +
        "All fields are optional — omit to keep existing values."
      )
      .tag("AI Providers")

  val updateProviderRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateProviderEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, providerId, req) = input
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
              result <- aiProviderService
                .updateProvider(
                  ctx.accountId, projectId, providerId, project.tenantId,
                  req.label, req.credential_id, req.default_model,
                  hasManageAny
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- DELETE /api/v1/projects/{project_id}/ai-providers/{provider_id} ---

  val deleteProviderEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-providers" / path[UUID]("provider_id"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Remove an AI provider configuration")
      .description(
        "Removes the AI provider configuration. " +
        "Does not affect the linked credential."
      )
      .tag("AI Providers")

  val deleteProviderRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteProviderEndpoint.serverLogic(ctx =>
        (projectId, providerId) =>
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
              _ <- aiProviderService
                .deleteProvider(
                  ctx.accountId, projectId, providerId, project.tenantId, hasManageAny
                )
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield ()
          }
      )
    )

  // --- POST /api/v1/projects/{project_id}/ai-providers/{provider_id}/test-connection ---

  val testConnectionEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-providers" / path[UUID]("provider_id") / "test-connection")
      .out(jsonBody[AiProviderTestConnectionResponse])
      .summary("Test AI provider connectivity")
      .description(
        "Tests connectivity using the linked credential's API key. " +
        "Returns the connection status and available model names on success."
      )
      .tag("AI Providers")

  val testConnectionRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      testConnectionEndpoint.serverLogic(ctx =>
        (projectId, providerId) =>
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
              result <- aiProviderService
                .testConnection(
                  ctx.accountId, projectId, providerId, project.tenantId, hasManageAny
                )
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield result
          }
      )
    )

  // --- POST /api/v1/projects/{project_id}/ai-providers/{provider_id}/models ---

  val listModelsEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-providers" / path[UUID]("provider_id") / "models")
      .out(jsonBody[AiProviderListModelsResponse])
      .summary("List available models from an AI provider")
      .description(
        "Fetches the list of available models from the AI provider using the linked " +
        "credential's API key. Returns an empty list on failure."
      )
      .tag("AI Providers")

  val listModelsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listModelsEndpoint.serverLogic(ctx =>
        (projectId, providerId) =>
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
              result <- aiProviderService
                .listModels(projectId, providerId, project.tenantId)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield result
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    addProviderEndpoint.endpoint,
    listProvidersEndpoint.endpoint,
    updateProviderEndpoint.endpoint,
    deleteProviderEndpoint.endpoint,
    testConnectionEndpoint.endpoint,
    listModelsEndpoint.endpoint
  )

  val routes: List[Route] = List(
    addProviderRoute,
    listProvidersRoute,
    updateProviderRoute,
    deleteProviderRoute,
    testConnectionRoute,
    listModelsRoute
  )
