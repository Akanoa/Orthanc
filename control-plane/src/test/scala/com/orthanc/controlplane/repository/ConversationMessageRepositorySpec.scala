package com.orthanc.controlplane.repository

import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class ConversationMessageRepositorySpec extends PostgresSpec:

  private val conversationRepo = ConversationRepository()
  private val messageRepo = ConversationMessageRepository()
  private val agentRoleRepo = AgentRoleRepository()
  private val agentRepo = AgentRepository()
  private val aiCredentialRepo = AiCredentialRepository()
  private val aiProviderRepo = AiProviderRepository()

  /** Creates account + tenant + project + role + provider + agent + conversation. Returns conversationId. */
  private def setupConversation(): UUID =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Msg Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Msg Proj $suffix")
      val role = agentRoleRepo.insert(project.id, s"test-role-$suffix", None, accountId)
      val cred = aiCredentialRepo.insert(project.id, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepo.insert(project.id, "test-provider", cred.id, None, accountId)
      val agent = agentRepo.insert(project.id, role.id, provider.id, s"TestBot$suffix", accountId)
      val conv = conversationRepo.findOrCreate(project.id, agent.id, accountId)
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
    "return messages in chronological order (ASC display order)" in {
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

    "return the newest messages when limit is less than total" in {
      val convId = setupConversation()

      DB.autoCommit { implicit session =>
        for i <- 1 to 10 do
          messageRepo.insert(convId, "user", "Alice", s"Message $i")
      }

      val messages = DB.readOnly { implicit session =>
        messageRepo.findByConversation(convId, 5, None)
      }

      // DESC query returns newest 5, reversed to ASC display order
      messages should have length 5
      messages.head.content shouldBe "Message 6"
      messages.last.content shouldBe "Message 10"
    }

    "return newest messages with has_more detection via limit+1 pattern" in {
      val convId = setupConversation()

      DB.autoCommit { implicit session =>
        for i <- 1 to 60 do
          messageRepo.insert(convId, "user", "Alice", s"Message $i")
      }

      // Simulate service layer: fetch limit+1 to detect has_more
      val messages = DB.readOnly { implicit session =>
        messageRepo.findByConversation(convId, 51, None)
      }

      // Should get 51 messages (the 51 newest), proving has_more
      messages should have length 51
      // After reverse, messages are in ASC order: oldest of the batch first
      messages.head.content shouldBe "Message 10"
      messages.last.content shouldBe "Message 60"

      // Service would drop(1) to get the 50 newest in ASC order
      val resultMessages = messages.drop(1)
      resultMessages should have length 50
      resultMessages.head.content shouldBe "Message 11"
      resultMessages.last.content shouldBe "Message 60"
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

      // Should return messages 1-3 (before the 4th) in chronological order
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
