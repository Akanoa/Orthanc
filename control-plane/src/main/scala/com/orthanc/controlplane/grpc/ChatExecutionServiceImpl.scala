package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.model.ConversationMessageResponse
import com.orthanc.controlplane.repository.ConversationMessageRepository
import com.orthanc.controlplane.service.{ChatNodeManager, ChatStreamManager}
import com.orthanc.uruk.v1.*
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.syntax.*
import org.apache.pekko.NotUsed
import org.apache.pekko.grpc.scaladsl.Metadata
import org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.stream.{Materializer, OverflowStrategy}
import scalikejdbc.*

import java.time.{Duration, Instant}
import java.util.UUID
import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success}

/** gRPC implementation of ChatExecutionService (pekko-grpc Power API).
  *
  * Handles the bidirectional ChatChannel stream:
  * - Node sends NodeReady -> register in ChatNodeManager
  * - Node sends ChatToken -> publish SSE token event via ChatStreamManager
  * - Node sends ChatComplete -> persist agent message + publish SSE message event
  * - Node sends ChatError -> publish SSE error event
  * - Stream closes -> unregister node, clean up in-flight tasks
  */
class ChatExecutionServiceImpl(
    chatNodeManager: ChatNodeManager,
    chatStreamManager: ChatStreamManager,
    messageRepository: ConversationMessageRepository,
    activeConversations: java.util.concurrent.ConcurrentHashMap.KeySetView[UUID, java.lang.Boolean]
)(using ec: ExecutionContext, mat: Materializer)
    extends ChatExecutionServicePowerApi
    with LazyLogging:

  override def chatChannel(
      in: Source[NodeChatEvent, NotUsed],
      metadata: Metadata
  ): Source[ControlPlaneChatEvent, NotUsed] =
    // Create outgoing (CP -> node) channel via a Source.queue
    val (queue, outgoing) =
      Source.queue[ControlPlaneChatEvent](64, OverflowStrategy.dropHead).preMaterialize()

    // Track registration state for this stream
    var registeredNodeId: Option[UUID] = None
    var registeredProjectId: Option[UUID] = None

    // Process incoming events from the node
    in.runForeach { event =>
      event.event match
        case NodeChatEvent.Event.Ready(ready) =>
          val nodeId = UUID.fromString(ready.nodeId)
          val projectId = UUID.fromString(ready.projectId)

          // Validate claimed identity against peer certificate (FR-003)
          val certNodeId = metadata.getText("x-peer-node-id")
          val certProjectId = metadata.getText("x-peer-project-id")
          val identityValid = (certNodeId, certProjectId) match
            case (Some(cn), Some(cp)) =>
              cn == ready.nodeId && cp == ready.projectId
            case (None, None) =>
              // No cert headers = non-mTLS port (e.g., enrollment). Allow.
              true
            case _ =>
              false

          if !identityValid then
            logger.warn(
              s"Chat channel identity mismatch: claimed node=${ready.nodeId} project=${ready.projectId}, " +
                s"cert node=${certNodeId.getOrElse("?")} project=${certProjectId.getOrElse("?")}"
            )
            queue.complete()
          else
            registeredNodeId = Some(nodeId)
            registeredProjectId = Some(projectId)

            chatNodeManager.registerNode(
              nodeId,
              projectId,
              cpEvent => queue.offer(cpEvent)
            )
            logger.debug(s"Chat channel: node $nodeId registered for project $projectId")

        case NodeChatEvent.Event.Token(token) =>
          handleToken(event.taskId, token)

        case NodeChatEvent.Event.Complete(complete) =>
          handleComplete(event.taskId, complete)

        case NodeChatEvent.Event.Error(error) =>
          handleError(event.taskId, error)

        case NodeChatEvent.Event.Empty =>
          logger.debug("Received empty node chat event")
    }.onComplete { result =>
      result match
        case Failure(e) =>
          logger.warn(s"Chat channel stream error: ${e.getMessage}")
        case Success(_) =>
          logger.debug("Chat channel stream completed")

      // Stream closed - clean up
      for
        nodeId <- registeredNodeId
        projectId <- registeredProjectId
      do
        logger.info(s"Chat channel closed: node=$nodeId project=$projectId")
        chatNodeManager.unregisterNode(nodeId, projectId)

        // Check for in-flight tasks and publish errors
        val orphanedTasks = chatNodeManager.getActiveTasksForNode(nodeId)
        orphanedTasks.foreach { task =>
          chatNodeManager.removeActiveTask(task.taskId)
          val errorJson = Json
            .obj(
              "error" -> Json.fromString("Node disconnected during AI processing"),
              "retryable" -> Json.fromBoolean(true)
            )
            .noSpaces
          val sseEvent = ServerSentEvent(data = errorJson, eventType = Some("chat_error"))
          chatStreamManager.publish(task.projectId, task.agentId, sseEvent)

          activeConversations.remove(task.conversationId)
          logger.warn(s"Orphaned chat task cleaned up: task=${task.taskId} node=$nodeId")
        }

      queue.complete()
    }

    outgoing

  private def handleToken(taskIdStr: String, token: ChatToken): Unit =
    val taskId = UUID.fromString(taskIdStr)
    chatNodeManager.touchTask(taskId)
    chatNodeManager.getActiveTask(taskId).foreach { task =>
      if !task.firstTokenLogged then
        task.firstTokenLogged = true
        val elapsed = Duration.between(task.assignedAt, Instant.now()).toMillis
        logger.debug(s"First token received: task=$taskId first_token_ms=$elapsed")

      val tokenJson = Json.obj("token" -> Json.fromString(token.token)).noSpaces
      val sseEvent = ServerSentEvent(data = tokenJson, eventType = Some("token"))
      chatStreamManager.publish(task.projectId, task.agentId, sseEvent)
    }

  private def handleComplete(taskIdStr: String, complete: ChatComplete): Unit =
    val taskId = UUID.fromString(taskIdStr)
    chatNodeManager.removeActiveTask(taskId).foreach { task =>
      // Persist the agent response message
      val agentMessage = DB.autoCommit { implicit session =>
        val msg = messageRepository.insert(
          task.conversationId,
          "agent",
          task.agentName,
          complete.fullResponse
        )
        msg
      }

      import com.orthanc.controlplane.model.ConversationMessageResponse.given
      val response = ConversationMessageResponse(
        id = agentMessage.id,
        conversation_id = agentMessage.conversationId,
        sender_type = agentMessage.senderType,
        sender_name = agentMessage.senderName,
        content = agentMessage.content,
        timestamp = agentMessage.createdAt
      )
      val sseEvent = ServerSentEvent(
        data = response.asJson.noSpaces,
        eventType = Some("message")
      )
      chatStreamManager.publish(task.projectId, task.agentId, sseEvent)

      // Release concurrency guard
      activeConversations.remove(task.conversationId)
      val elapsed = Duration.between(task.assignedAt, Instant.now()).toMillis
      logger.debug(s"Chat task completed: task=$taskId conversation=${task.conversationId} duration_ms=$elapsed")
    }

  private def handleError(taskIdStr: String, error: ChatError): Unit =
    val taskId = UUID.fromString(taskIdStr)
    chatNodeManager.removeActiveTask(taskId).foreach { task =>
      val errorJson = Json
        .obj(
          "error" -> Json.fromString(error.errorMessage),
          "retryable" -> Json.fromBoolean(error.retryable)
        )
        .noSpaces
      val sseEvent = ServerSentEvent(data = errorJson, eventType = Some("chat_error"))
      chatStreamManager.publish(task.projectId, task.agentId, sseEvent)

      // Persist error as system message
      DB.autoCommit { implicit session =>
        messageRepository.insert(
          task.conversationId,
          "system",
          "System",
          error.errorMessage
        )
      }

      // Release concurrency guard
      activeConversations.remove(task.conversationId)
      logger.warn(s"Chat task error: task=$taskId message=${error.errorMessage}")
    }
