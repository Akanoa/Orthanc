package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.{ConversationMessageResponse, MessageEntity, MessagesResponse}
import com.orthanc.controlplane.repository.{
  AiProviderRepository,
  AgentRoleRepository,
  ConversationMessageRepository,
  ConversationRepository,
  NodeRegistrationRepository
}
import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.syntax.*
import org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent
import scalikejdbc.*

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class ChatService(
    conversationRepository: ConversationRepository,
    messageRepository: ConversationMessageRepository,
    aiChatService: AiChatService,
    chatStreamManager: ChatStreamManager,
    aiProviderRepository: AiProviderRepository,
    agentRoleRepository: AgentRoleRepository,
    nodeRegistrationRepository: NodeRegistrationRepository
)(using ec: ExecutionContext)
    extends LazyLogging:

  // Track in-flight AI calls per conversation to prevent concurrent streaming
  private val activeConversations =
    java.util.concurrent.ConcurrentHashMap.newKeySet[UUID]()

  def sendMessage(
      accountId: UUID,
      accountDisplayName: String,
      projectId: UUID,
      roleId: UUID,
      content: String
  ): Either[String, ConversationMessageResponse] =
    // 1. Validate content
    if content.trim.isEmpty then
      return Left("Message content must not be empty")
    if content.length > 10000 then
      return Left("Message content must be 10,000 characters or fewer")

    // 2. Validate at least one ACTIVE node exists
    val activeNodes = DB.readOnly { implicit session =>
      nodeRegistrationRepository.listByProjectId(projectId, statusFilter = Some("ACTIVE"))
    }
    if activeNodes.isEmpty then
      return Left(
        "No active nodes are enrolled for this project. Please check your node enrollment."
      )

    // 3. Find provider linked to the role
    val pwc = DB.readOnly { implicit session =>
      aiProviderRepository.findByRoleId(projectId, roleId)
    } match
      case None =>
        return Left(
          "No AI provider is configured for this role. Please link a provider in Settings."
        )
      case Some(p) =>
        if p.encryptedApiKey.isEmpty && p.credential.providerType != "ollama" then
          return Left("The AI credential has no API key configured.")
        if p.credential.endpointUrl == null || p.credential.endpointUrl.trim.isEmpty then
          return Left("The AI provider endpoint URL is not configured.")
        p

    // 4. Find or create conversation
    val conversation = DB.autoCommit { implicit session =>
      conversationRepository.findOrCreate(projectId, roleId, accountId)
    }

    // Check for in-flight AI call
    if !activeConversations.add(conversation.id) then
      return Left("Agent is already processing a message")

    // 5. Persist user message
    val userMessage = DB.autoCommit { implicit session =>
      messageRepository.insert(
        conversation.id,
        "user",
        accountDisplayName,
        content.trim
      )
    }

    // 6. Look up role for system prompt
    val role = DB.readOnly { implicit session =>
      agentRoleRepository.findById(roleId)
    }
    val systemPrompt = role
      .flatMap(_.defaultContext)
      .getOrElse("You are a helpful AI assistant.")
    val roleName = role.map(_.label).getOrElse("Agent")
    val model = pwc.provider.defaultModel.getOrElse("claude-sonnet-4-20250514")

    // 7. Build conversation history (last 100 messages for AI context)
    val history = DB.readOnly { implicit session =>
      messageRepository
        .findByConversation(conversation.id, limit = 100, beforeId = None)
        .collect {
          case m if m.senderType == "user"  => ChatMessage("user", m.content)
          case m if m.senderType == "agent" => ChatMessage("assistant", m.content)
        }
    }

    // 8. Trigger async AI call
    Future {
      try
        aiChatService.streamResponse(
          endpointUrl = pwc.credential.endpointUrl,
          encryptedApiKey = pwc.encryptedApiKey,
          providerType = pwc.credential.providerType,
          model = model,
          messages = history,
          systemPrompt = systemPrompt,
          onToken = token =>
            val tokenJson =
              Json.obj("token" -> Json.fromString(token)).noSpaces
            val event = ServerSentEvent(
              data = tokenJson,
              eventType = Some("token")
            )
            chatStreamManager.publish(projectId, roleId, event),
          onDone = fullResponse =>
            val agentMessage = DB.autoCommit { implicit session =>
              val msg = messageRepository.insert(
                conversation.id,
                "agent",
                roleName,
                fullResponse
              )
              conversationRepository.updateTimestamp(conversation.id)
              msg
            }
            import com.orthanc.controlplane.model.ConversationMessageResponse.given
            val response = toResponse(agentMessage)
            val event = ServerSentEvent(
              data = response.asJson.noSpaces,
              eventType = Some("message")
            )
            chatStreamManager.publish(projectId, roleId, event)
            activeConversations.remove(conversation.id)
            logger.debug(
              s"AI response completed for conversation ${conversation.id}"
            ),
          onError = errorMsg =>
            val errorJson = Json
              .obj(
                "error" -> Json.fromString(errorMsg),
                "retryable" -> Json.fromBoolean(true)
              )
              .noSpaces
            val event = ServerSentEvent(
              data = errorJson,
              eventType = Some("chat_error")
            )
            chatStreamManager.publish(projectId, roleId, event)
            DB.autoCommit { implicit session =>
              messageRepository.insert(
                conversation.id,
                "system",
                "System",
                errorMsg
              )
            }
            activeConversations.remove(conversation.id)
            logger.warn(
              s"AI provider error for conversation ${conversation.id}: $errorMsg"
            )
        )
      catch
        case e: Exception =>
          activeConversations.remove(conversation.id)
          logger.error(
            s"Unexpected error in AI streaming for conversation ${conversation.id}",
            e
          )
    }

    // 9. Return user message response
    Right(toResponse(userMessage))

  def getMessages(
      projectId: UUID,
      roleId: UUID,
      limit: Int,
      beforeId: Option[UUID]
  ): Either[String, MessagesResponse] =
    val effectiveLimit =
      if limit <= 0 then 50 else Math.min(limit, 200)

    DB.readOnly { implicit session =>
      conversationRepository.findByProjectAndRole(projectId, roleId) match
        case None =>
          Right(MessagesResponse(messages = List.empty, has_more = false))
        case Some(conversation) =>
          val messages = messageRepository.findByConversation(
            conversation.id,
            effectiveLimit + 1,
            beforeId
          )
          val hasMore = messages.size > effectiveLimit
          val resultMessages =
            if hasMore then messages.take(effectiveLimit) else messages
          Right(
            MessagesResponse(
              messages = resultMessages.map(toResponse),
              has_more = hasMore
            )
          )
    }

  private def toResponse(msg: MessageEntity): ConversationMessageResponse =
    ConversationMessageResponse(
      id = msg.id,
      conversation_id = msg.conversationId,
      sender_type = msg.senderType,
      sender_name = msg.senderName,
      content = msg.content,
      timestamp = msg.createdAt
    )
