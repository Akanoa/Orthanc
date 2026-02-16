package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{ErrorResponse, Permission, TenantRole}
import com.orthanc.controlplane.service.{EnrollmentScopeService, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import io.circe.{Encoder, Decoder}
import io.circe.generic.semiauto.*
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

// --- Request / Response models ---

final case class CreateEnrollmentTokenRequest(label: Option[String])
object CreateEnrollmentTokenRequest:
  given Encoder[CreateEnrollmentTokenRequest] = deriveEncoder
  given Decoder[CreateEnrollmentTokenRequest] = deriveDecoder
  given Schema[CreateEnrollmentTokenRequest] = Schema.derived

final case class EnrollmentTokenResponse(tokenId: UUID)
object EnrollmentTokenResponse:
  given Encoder[EnrollmentTokenResponse] = deriveEncoder
  given Decoder[EnrollmentTokenResponse] = deriveDecoder
  given Schema[EnrollmentTokenResponse] = Schema.derived

final case class NarrowScopeRequest(projectId: UUID)
object NarrowScopeRequest:
  given Encoder[NarrowScopeRequest] = deriveEncoder
  given Decoder[NarrowScopeRequest] = deriveDecoder
  given Schema[NarrowScopeRequest] = Schema.derived

class EnrollmentEndpoints(
    enrollmentScopeService: EnrollmentScopeService,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext)
    extends LazyLogging:

  private val sessionCookieInput = cookie[Option[String]]("session")

  // --- POST /api/v1/tenants/{tenant_id}/enrollment-tokens ---

  val createTenantTokenEndpoint: PublicEndpoint[
    (Option[String], UUID, CreateEnrollmentTokenRequest),
    ErrorResponse,
    EnrollmentTokenResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "tenants")
      .in(sessionCookieInput)
      .in(path[UUID]("tenant_id") / "enrollment-tokens")
      .in(jsonBody[CreateEnrollmentTokenRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[EnrollmentTokenResponse])
      .summary("Create tenant-scoped enrollment token (Admin/Owner)")
      .tag("Enrollment")

  val createTenantTokenRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createTenantTokenEndpoint.serverLogic { (sessionCookie, tenantId, req) =>
        Future {
          for
            membership <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              tenantId,
              Permission.CreateTenantEnrollmentToken
            )
            tokenId <- enrollmentScopeService
              .createTenantScopedToken(
                membership.accountId,
                tenantId,
                req.label
              )
              .left
              .map(msg => ErrorResponse(500, "Internal Server Error", msg))
          yield EnrollmentTokenResponse(tokenId)
        }
      }
    )

  // --- POST /api/v1/projects/{project_id}/enrollment-tokens ---

  val createProjectTokenEndpoint: PublicEndpoint[
    (Option[String], UUID, CreateEnrollmentTokenRequest),
    ErrorResponse,
    EnrollmentTokenResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "projects")
      .in(sessionCookieInput)
      .in(path[UUID]("project_id") / "enrollment-tokens")
      .in(jsonBody[CreateEnrollmentTokenRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[EnrollmentTokenResponse])
      .summary(
        "Create project-scoped enrollment token (project owner or Admin/Owner)"
      )
      .tag("Enrollment")

  val createProjectTokenRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      createProjectTokenEndpoint.serverLogic {
        (sessionCookie, projectId, req) =>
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
              // Require CreateProjectEnrollmentToken (blocks Viewer)
              membership <- AuthDirectives.authorizeForTenant(
                sessionManager,
                authorizationService,
                sessionCookie,
                project.tenantId,
                Permission.CreateProjectEnrollmentToken
              )
              // Members can only create tokens for projects they own;
              // Admin/Owner can create for any project (ManageAnyProject)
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
              tokenId <- enrollmentScopeService
                .createProjectScopedToken(
                  membership.accountId,
                  projectId,
                  project.tenantId,
                  req.label
                )
                .left
                .map(msg => ErrorResponse(500, "Internal Server Error", msg))
            yield EnrollmentTokenResponse(tokenId)
          }
      }
    )

  // --- POST /api/v1/nodes/{node_id}/narrow-scope ---

  val narrowScopeEndpoint: PublicEndpoint[
    (Option[String], UUID, NarrowScopeRequest),
    ErrorResponse,
    MessageResponse,
    Any
  ] =
    endpoint.post
      .in("api" / "v1" / "nodes")
      .in(sessionCookieInput)
      .in(path[UUID]("node_id") / "narrow-scope")
      .in(jsonBody[NarrowScopeRequest])
      .errorOut(jsonBody[ErrorResponse])
      .out(jsonBody[MessageResponse])
      .summary("Narrow node scope from TENANT to PROJECT (Admin/Owner)")
      .tag("Enrollment")

  val narrowScopeRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      narrowScopeEndpoint.serverLogic { (sessionCookie, nodeId, req) =>
        Future {
          for
            accountId <- AuthDirectives.authenticateSession(
              sessionManager,
              sessionCookie
            )
            // Look up the project to find its tenant
            project <- projectService
              .getProjectForAuth(req.projectId)
              .left
              .map(_ => ErrorResponse(404, "Not Found", "Project not found"))
            membership <- AuthDirectives.authorizeForTenant(
              sessionManager,
              authorizationService,
              sessionCookie,
              project.tenantId,
              Permission.ManageNodes
            )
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
      }
    )

  val endpoints: List[AnyEndpoint] = List(
    createTenantTokenEndpoint,
    createProjectTokenEndpoint,
    narrowScopeEndpoint
  )

  val routes: List[Route] = List(
    createTenantTokenRoute,
    createProjectTokenRoute,
    narrowScopeRoute
  )
