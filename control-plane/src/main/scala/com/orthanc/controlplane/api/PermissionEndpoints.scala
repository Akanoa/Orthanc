package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.SessionManager
import com.orthanc.controlplane.model.PlatformPermissionResponse
import com.orthanc.controlplane.repository.AgentRoleRepository
import org.apache.pekko.http.scaladsl.server.Route
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import scala.concurrent.{ExecutionContext, Future}

class PermissionEndpoints(
    agentRoleRepository: AgentRoleRepository,
    sessionManager: SessionManager
)(using ec: ExecutionContext):

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  // --- GET /api/v1/permissions ---

  val listPermissionsEndpoint =
    base.get
      .in("api" / "v1" / "permissions")
      .out(jsonBody[List[PlatformPermissionResponse]])
      .summary("List all platform permissions")
      .description(
        "Returns the full platform permission catalog. Permissions are platform-defined constants " +
        "that can be assigned to agent roles. They cannot be created, modified, or deleted by users."
      )
      .tag("Permissions")

  val listPermissionsRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      listPermissionsEndpoint.serverLogic(_ =>
        _ =>
          Future {
            import scalikejdbc.*
            Right(DB.readOnly { implicit session =>
              agentRoleRepository.findAllPermissions()
            })
          }
      )
    )

  val endpoints: List[AnyEndpoint] = List(
    listPermissionsEndpoint.endpoint
  )

  val routes: List[Route] = List(
    listPermissionsRoute
  )
