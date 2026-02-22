package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{
  AddAiCredentialRequest,
  AiCredentialResponse,
  AiProviderListModelsResponse,
  ErrorResponse,
  Permission,
  TenantRole,
  UpdateAiCredentialRequest
}
import com.orthanc.controlplane.service.{AiCredentialService, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.server.Route
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class AiCredentialEndpoints(
    aiCredentialService: AiCredentialService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  private def mapServiceError(msg: String): ErrorResponse =
    if msg.contains("already exists") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("still referenced") then ErrorResponse(409, "Conflict", msg)
    else if msg.contains("must be") || msg.contains("must not") || msg.contains("must start") then ErrorResponse(400, "Bad Request", msg)
    else ErrorResponse(404, "Not Found", msg)

  // --- POST /api/v1/projects/{project_id}/ai-credentials ---

  val addCredentialEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-credentials")
      .in(jsonBody[AddAiCredentialRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[AiCredentialResponse]))
      .summary("Create a new AI credential")
      .description(
        "Creates a named credential scoped to the project, storing provider type, " +
        "endpoint URL, and an encrypted API key. The credential can then be referenced " +
        "by multiple provider configurations. Labels must be unique within the project."
      )
      .tag("AI Credentials")

  val addCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      addCredentialEndpoint.serverLogic(ctx =>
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
              result <- aiCredentialService
                .addCredential(
                  ctx.accountId, projectId, project.tenantId,
                  req.label, req.provider_type, req.endpoint_url,
                  req.api_key, hasManageAny
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- GET /api/v1/projects/{project_id}/ai-credentials ---

  val listCredentialsEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-credentials")
      .out(jsonBody[List[AiCredentialResponse]])
      .summary("List AI credentials for a project")
      .description(
        "Returns all AI credentials scoped to the project. " +
        "API keys are masked: only a boolean indicator (has_api_key) is returned."
      )
      .tag("AI Credentials")

  val listCredentialsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listCredentialsEndpoint.serverLogic(ctx =>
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
              credentials <- aiCredentialService
                .listCredentials(projectId, project.tenantId)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield credentials
          }
      )
    )

  // --- PUT /api/v1/projects/{project_id}/ai-credentials/{credential_id} ---

  val updateCredentialEndpoint =
    base.put
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-credentials" / path[UUID]("credential_id"))
      .in(jsonBody[UpdateAiCredentialRequest])
      .out(jsonBody[AiCredentialResponse])
      .summary("Update an AI credential")
      .description(
        "Updates the label, endpoint URL, or API key of an existing credential. " +
        "Provider type is immutable after creation. " +
        "All fields are optional — omit to keep existing values. " +
        "To clear the API key, send an empty string."
      )
      .tag("AI Credentials")

  val updateCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      updateCredentialEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, credentialId, req) = input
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
              result <- aiCredentialService
                .updateCredential(
                  ctx.accountId, projectId, credentialId, project.tenantId,
                  req.label, req.endpoint_url, req.api_key, hasManageAny
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- DELETE /api/v1/projects/{project_id}/ai-credentials/{credential_id} ---

  val deleteCredentialEndpoint =
    base.delete
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-credentials" / path[UUID]("credential_id"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete an AI credential")
      .description(
        "Deletes the credential. Fails with 409 if any provider configurations " +
        "still reference it — returns the list of dependent providers."
      )
      .tag("AI Credentials")

  val deleteCredentialRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      deleteCredentialEndpoint.serverLogic(ctx =>
        (projectId, credentialId) =>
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
              _ <- aiCredentialService
                .deleteCredential(
                  ctx.accountId, projectId, credentialId, project.tenantId, hasManageAny
                )
                .left
                .map(mapServiceError)
            yield ()
          }
      )
    )

  // --- POST /api/v1/projects/{project_id}/ai-credentials/{credential_id}/models ---

  val listModelsEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(path[UUID]("project_id") / "ai-credentials" / path[UUID]("credential_id") / "models")
      .out(jsonBody[AiProviderListModelsResponse])
      .summary("List available models from an AI credential")
      .description(
        "Fetches the list of available models from the provider using the credential's " +
        "API key. Returns an empty list on failure."
      )
      .tag("AI Credentials")

  val listModelsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listModelsEndpoint.serverLogic(ctx =>
        (projectId, credentialId) =>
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
              result <- aiCredentialService
                .listModels(projectId, credentialId, project.tenantId)
                .left
                .map(msg => ErrorResponse(404, "Not Found", msg))
            yield result
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    addCredentialEndpoint.endpoint,
    listCredentialsEndpoint.endpoint,
    updateCredentialEndpoint.endpoint,
    deleteCredentialEndpoint.endpoint,
    listModelsEndpoint.endpoint
  )

  val routes: List[Route] = List(
    addCredentialRoute,
    listCredentialsRoute,
    updateCredentialRoute,
    deleteCredentialRoute,
    listModelsRoute
  )
