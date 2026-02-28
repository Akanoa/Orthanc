package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.MessageEntity
import scalikejdbc.*
import java.time.Instant
import java.util.UUID

class ConversationMessageRepository:

  def insert(
      conversationId: UUID,
      senderType: String,
      senderName: String,
      content: String
  )(implicit session: DBSession): MessageEntity =
    val id = UUID.randomUUID()
    sql"""INSERT INTO conversation_messages (id, conversation_id, sender_type, sender_name, content)
          VALUES (
            ${id.toString}::uuid,
            ${conversationId.toString}::uuid,
            $senderType,
            $senderName,
            $content
          )"""
      .update
      .apply()

    MessageEntity(
      id = id,
      conversationId = conversationId,
      senderType = senderType,
      senderName = senderName,
      content = content,
      createdAt = Instant.now()
    )

  def findByConversation(
      conversationId: UUID,
      limit: Int,
      beforeId: Option[UUID]
  )(implicit session: DBSession): List[MessageEntity] =
    val rows = beforeId match
      case Some(cursorId) =>
        sql"""SELECT id, conversation_id, sender_type, sender_name, content, created_at
              FROM conversation_messages
              WHERE conversation_id = ${conversationId.toString}::uuid
                AND created_at < (
                  SELECT created_at FROM conversation_messages WHERE id = ${cursorId.toString}::uuid
                )
              ORDER BY created_at DESC
              LIMIT $limit"""
          .map(toEntity)
          .list
          .apply()
      case None =>
        sql"""SELECT id, conversation_id, sender_type, sender_name, content, created_at
              FROM conversation_messages
              WHERE conversation_id = ${conversationId.toString}::uuid
              ORDER BY created_at DESC
              LIMIT $limit"""
          .map(toEntity)
          .list
          .apply()
    rows.reverse

  def countByConversation(conversationId: UUID)(implicit session: DBSession): Long =
    sql"""SELECT COUNT(*) AS cnt
          FROM conversation_messages
          WHERE conversation_id = ${conversationId.toString}::uuid"""
      .map(_.long("cnt"))
      .single
      .apply()
      .getOrElse(0L)

  private def toEntity(rs: WrappedResultSet): MessageEntity =
    MessageEntity(
      id = UUID.fromString(rs.string("id")),
      conversationId = UUID.fromString(rs.string("conversation_id")),
      senderType = rs.string("sender_type"),
      senderName = rs.string("sender_name"),
      content = rs.string("content"),
      createdAt = rs.timestampOpt("created_at").map(_.toInstant).getOrElse(Instant.now())
    )

object ConversationMessageRepository:
  def apply(): ConversationMessageRepository = new ConversationMessageRepository
