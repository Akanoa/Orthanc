package com.orthanc.controlplane.model

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.*
import sttp.tapir.Schema
import java.time.Instant
import java.util.UUID

final case class MessageEntity(
    id: UUID,
    conversationId: UUID,
    senderType: String,
    senderName: String,
    content: String,
    createdAt: Instant
)

final case class ConversationMessageResponse(
    id: UUID,
    conversation_id: UUID,
    sender_type: String,
    sender_name: String,
    content: String,
    timestamp: Instant
)

object ConversationMessageResponse:
  given Encoder[ConversationMessageResponse] = deriveEncoder
  given Decoder[ConversationMessageResponse] = deriveDecoder
  given Schema[ConversationMessageResponse] = Schema.derived

final case class MessagesResponse(
    messages: List[ConversationMessageResponse],
    has_more: Boolean
)

object MessagesResponse:
  given Encoder[MessagesResponse] = deriveEncoder
  given Decoder[MessagesResponse] = deriveDecoder
  given Schema[MessagesResponse] = Schema.derived

final case class SendMessageRequest(
    content: String
)

object SendMessageRequest:
  given Encoder[SendMessageRequest] = deriveEncoder
  given Decoder[SendMessageRequest] = deriveDecoder
  given Schema[SendMessageRequest] = Schema.derived
