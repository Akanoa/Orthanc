package com.orthanc.controlplane.repository

import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class ConversationMessageRepositorySpec extends PostgresSpec:

  private val conversationRepo = ConversationRepository()
  private val messageRepo = ConversationMessageRepository()
  private val agentRoleRepo = AgentRoleRepository()

  /** Creates account + tenant + project + agent role + conversation. Returns conversationId. */
  private def setupConversation(): UUID =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Msg Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Msg Proj $suffix")
      val role = agentRoleRepo.insert(project.id, s"test-role-$suffix", None, accountId)
      val conv = conversationRepo.findOrCreate(project.id, role.id, accountId)
      conv.id
    }

  "ConversationMessageRepository.insert" should {
    "create a message and return it" in {
      val convId = setupConversation()

      val msg = DB.autoCommit { implicit session =>
        messageRepo.insert(convId, "user", "Alice", "Hello")
      }

      msg.conversationId shouldBe convId
      msg.senderType shouldBe "user"
      msg.senderName shouldBe "Alice"
      msg.content shouldBe "Hello"
    }
  }

  "ConversationMessageRepository.findByConversation" should {
    "return messages ordered by created_at ASC" in {
      val convId = setupConversation()

      DB.autoCommit { implicit session =>
        messageRepo.insert(convId, "user", "Alice", "First")
        messageRepo.insert(convId, "agent", "Bot", "Second")
        messageRepo.insert(convId, "user", "Alice", "Third")
      }

      val messages = DB.readOnly { implicit session =>
        messageRepo.findByConversation(convId, 50, None)
      }

      messages should have length 3
      messages.head.content shouldBe "First"
      messages(1).content shouldBe "Second"
      messages.last.content shouldBe "Third"
    }

    "respect limit" in {
      val convId = setupConversation()

      DB.autoCommit { implicit session =>
        for i <- 1 to 10 do
          messageRepo.insert(convId, "user", "Alice", s"Message $i")
      }

      val messages = DB.readOnly { implicit session =>
        messageRepo.findByConversation(convId, 5, None)
      }

      messages should have length 5
    }

    "support cursor pagination with beforeId" in {
      val convId = setupConversation()

      val allMessages = DB.autoCommit { implicit session =>
        (1 to 5).map { i =>
          messageRepo.insert(convId, "user", "Alice", s"Message $i")
        }.toList
      }

      // Get messages before the 4th message
      val cursorId = allMessages(3).id
      val messages = DB.readOnly { implicit session =>
        messageRepo.findByConversation(convId, 50, Some(cursorId))
      }

      // Should return messages 1-3 (before the 4th)
      messages should have length 3
      messages.head.content shouldBe "Message 1"
      messages.last.content shouldBe "Message 3"
    }

    "return empty list for conversation with no messages" in {
      val convId = setupConversation()

      val messages = DB.readOnly { implicit session =>
        messageRepo.findByConversation(convId, 50, None)
      }

      messages shouldBe empty
    }
  }

  "ConversationMessageRepository.countByConversation" should {
    "return correct count" in {
      val convId = setupConversation()

      DB.autoCommit { implicit session =>
        messageRepo.insert(convId, "user", "Alice", "One")
        messageRepo.insert(convId, "agent", "Bot", "Two")
        messageRepo.insert(convId, "user", "Alice", "Three")
      }

      val count = DB.readOnly { implicit session =>
        messageRepo.countByConversation(convId)
      }

      count shouldBe 3
    }

    "return 0 for empty conversation" in {
      val convId = setupConversation()

      val count = DB.readOnly { implicit session =>
        messageRepo.countByConversation(convId)
      }

      count shouldBe 0
    }
  }
