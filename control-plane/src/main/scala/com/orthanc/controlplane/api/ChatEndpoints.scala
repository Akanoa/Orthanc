package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{
  ConversationMessageResponse,
  ErrorResponse,
  MessagesResponse,
  SendMessageRequest
}
import com.orthanc.controlplane.service.{ChatService, ChatStreamManager, ProjectService}
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent
import org.apache.pekko.http.scaladsl.marshalling.sse.EventStreamMarshalling.*
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Source
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.*

class ChatEndpoints(
    chatService: ChatService,
    chatStreamManager: ChatStreamManager,
    projectService: ProjectService,
    sessionManager: SessionManager,
    authorizationService: AuthorizationService
)(using ec: ExecutionContext, mat: Materializer)
    extends LazyLogging:

  private val base = AuthEndpointSecurity.securedEndpoint(sessionManager)

  private def mapServiceError(msg: String): ErrorResponse =
    if msg.contains("already processing") then
      ErrorResponse(409, "Conflict", msg)
    else if msg.contains("must not be empty") || msg.contains("must be") then
      ErrorResponse(400, "Bad Request", msg)
    else if msg.contains("No active nodes") then
      ErrorResponse(503, "Service Unavailable", msg)
    else if msg.contains("not configured") || msg.contains("no API key") then
      ErrorResponse(404, "Not Found", msg)
    else if msg.contains("not linked to this role") then
      ErrorResponse(400, "Bad Request", msg)
    else ErrorResponse(400, "Bad Request", msg)

  // --- GET /api/v1/projects/{projectId}/chat/{roleId}/messages ---

  val getMessagesEndpoint =
    base.get
      .in("api" / "v1" / "projects")
      .in(
        path[UUID]("projectId") / "chat" / path[UUID]("roleId") / "messages"
      )
      .in(query[Option[Int]]("limit"))
      .in(query[Option[UUID]]("before"))
      .out(jsonBody[MessagesResponse])
      .summary("Get chat messages")
      .description(
        "Returns paginated messages for the conversation between the user and the specified agent role. " +
          "Use `before` (message UUID) for cursor-based pagination."
      )
      .tag("Chat")

  val getMessagesRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      getMessagesEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, roleId, limitOpt, beforeOpt) = input
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ =>
                  ErrorResponse(404, "Not Found", "Project not found")
                )
              _ <- authorizationService
                .requireMembership(ctx.accountId, project.tenantId)
                .left
                .map(_ =>
                  ErrorResponse(404, "Not Found", "Resource not found")
                )
              result <- chatService
                .getMessages(
                  projectId,
                  roleId,
                  limitOpt.getOrElse(50),
                  beforeOpt
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- POST /api/v1/projects/{projectId}/chat/{roleId}/messages ---

  val sendMessageEndpoint =
    base.post
      .in("api" / "v1" / "projects")
      .in(
        path[UUID]("projectId") / "chat" / path[UUID]("roleId") / "messages"
      )
      .in(jsonBody[SendMessageRequest])
      .in(query[Option[UUID]]("provider_id"))
      .out(
        statusCode(StatusCode.Created)
          .and(jsonBody[ConversationMessageResponse])
      )
      .summary("Send a chat message")
      .description(
        "Sends a message to the specified agent role. The agent's response will be streamed " +
          "via the SSE endpoint. Returns the persisted user message. " +
          "Optionally specify provider_id to route through a specific AI provider."
      )
      .tag("Chat")

  val sendMessageRoute: Route =
    PekkoHttpServerInterpreter().toRoute(
      sendMessageEndpoint.serverLogic(ctx =>
        input =>
          val (projectId, roleId, req, providerId) = input
          Future {
            for
              project <- projectService
                .getProjectForAuth(projectId)
                .left
                .map(_ =>
                  ErrorResponse(404, "Not Found", "Project not found")
                )
              _ <- authorizationService
                .requireMembership(ctx.accountId, project.tenantId)
                .left
                .map(_ =>
                  ErrorResponse(404, "Not Found", "Resource not found")
                )
              result <- chatService
                .sendMessage(
                  ctx.accountId,
                  "User",
                  projectId,
                  roleId,
                  req.content,
                  providerId
                )
                .left
                .map(mapServiceError)
            yield result
          }
      )
    )

  // --- SSE GET /api/v1/projects/{projectId}/chat/{roleId}/stream ---

  val sseRoute: Route =
    import Directives.*
    path(
      "api" / "v1" / "projects" / JavaUUID / "chat" / JavaUUID / "stream"
    ) { (projectId, roleId) =>
      get {
        optionalCookie("session") { cookieOpt =>
          AuthDirectives.authenticateSession(
            sessionManager,
            cookieOpt.map(_.value)
          ) match
            case Left(_) =>
              complete(StatusCodes.Unauthorized)
            case Right(accountId) =>
              projectService.getProjectForAuth(projectId) match
                case Left(_) =>
                  complete(StatusCodes.NotFound)
                case Right(project) =>
                  authorizationService.requireMembership(
                    accountId,
                    project.tenantId
                  ) match
                    case Left(_) =>
                      complete(StatusCodes.NotFound)
                    case Right(_) =>
                      val (source, queueId) =
                        chatStreamManager.subscribe(projectId, roleId)
                      val heartbeat = Source.tick(
                        30.seconds,
                        30.seconds,
                        ServerSentEvent(
                          data = "",
                          eventType = Some("heartbeat")
                        )
                      )
                      val merged = source
                        .merge(heartbeat)
                        .watchTermination() { (_, done) =>
                          done.onComplete(_ =>
                            chatStreamManager
                              .unsubscribe(projectId, roleId, queueId)
                          )
                          org.apache.pekko.NotUsed
                        }
                      complete(merged)
        }
      }
    }

  // --- SSE docs-only endpoint (OpenAPI documentation, no server logic) ---

  val sseStreamDocsEndpoint =
    base.get
      .in(
        "api" / "v1" / "projects" / path[UUID]("projectId") / "chat" / path[
          UUID
        ]("roleId") / "stream"
      )
      .out(stringBody.description("text/event-stream"))
      .summary("Stream agent responses (SSE)")
      .description(
        "Server-Sent Events stream for real-time agent responses. " +
          "Event types: token (partial text), message (finalized agent message), " +
          "chat_error (error with retryable flag), heartbeat (keep-alive every 30s). " +
          "Use EventSource on the client side."
      )
      .tag("Chat")

  val endpoints: List[AnyEndpoint] = List(
    getMessagesEndpoint.endpoint,
    sendMessageEndpoint.endpoint,
    sseStreamDocsEndpoint.endpoint
  )

  val routes: List[Route] = List(
    getMessagesRoute,
    sendMessageRoute
  )
