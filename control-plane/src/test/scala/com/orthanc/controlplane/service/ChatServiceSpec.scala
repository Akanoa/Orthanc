package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{
  AgentRepository,
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository,
  AuditRepository,
  ConversationMessageRepository,
  ConversationRepository,
  NodeRegistrationRepository,
  ProjectRepository,
  ProjectRepositoryRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.{Base64, UUID}

class ChatServiceSpec extends PostgresSpec:

  private val conversationRepository = ConversationRepository()
  private val messageRepository = ConversationMessageRepository()
  private val agentRoleRepository = AgentRoleRepository()
  private val agentRepository = AgentRepository()
  private val aiProviderRepository = AiProviderRepository()
  private val aiCredentialRepository = AiCredentialRepository()
  private val nodeRegistrationRepository = NodeRegistrationRepository()

  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)
  private val aiChatService = AiChatService(encryptionService, testMode = true)
  private val chatStreamManager = ChatStreamManager()
  private val chatNodeManager = ChatNodeManager()
  private val projectRepositoryService = ProjectRepositoryService(
    ProjectRepositoryRepository(), ProjectRepository(), encryptionService, AuditRepository()
  )

  private given scala.concurrent.ExecutionContext =
    scala.concurrent.ExecutionContext.global

  private val chatService = ChatService(
    conversationRepository,
    messageRepository,
    aiChatService,
    chatStreamManager,
    chatNodeManager,
    agentRepository,
    aiProviderRepository,
    agentRoleRepository,
    nodeRegistrationRepository,
    encryptionService,
    projectRepositoryService
  )

  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Chat Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Chat Proj $suffix")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

  private def setupActiveNode(projectId: UUID, accountId: UUID): UUID =
    DB.autoCommit { implicit session =>
      val tokenId = UUID.randomUUID()
      TestDataFactory.createEnrollmentToken(projectId, accountId, id = tokenId)
      val node = TestDataFactory.createNodeRegistration(projectId, tokenId, status = "ACTIVE")
      node.id
    }

  /** Creates role + credential + provider + agent. Returns agentId. */
  private def setupAgent(projectId: UUID, accountId: UUID): UUID =
    DB.autoCommit { implicit session =>
      val role = agentRoleRepository.insert(projectId, "analyst", Some("You are a test analyst."), accountId)
      val credRow = aiCredentialRepository.insert(projectId, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepository.insert(projectId, "test-provider", credRow.id, Some("llama2"), accountId)
      val agent = agentRepository.insert(projectId, role.id, provider.id, "Alice", accountId)
      agent.id
    }

  "ChatService.sendMessage" should {
    "reject empty content" in {
      val (accountId, _, projectId) = setupProject()
      val result = chatService.sendMessage(accountId, "User", projectId, UUID.randomUUID(), "")
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "reject content exceeding 10,000 characters" in {
      val (accountId, _, projectId) = setupProject()
      val longContent = "x" * 10001
      val result = chatService.sendMessage(accountId, "User", projectId, UUID.randomUUID(), longContent)
      result.isLeft shouldBe true
      result.left.toOption.get should include("10,000 characters")
    }

    "reject when no active nodes exist" in {
      val (accountId, _, projectId) = setupProject()
      val agentId = UUID.randomUUID()
      val result = chatService.sendMessage(accountId, "User", projectId, agentId, "hello")
      result.isLeft shouldBe true
      result.left.toOption.get should include("No active nodes")
    }

    "reject when agent not found" in {
      val (accountId, _, projectId) = setupProject()
      setupActiveNode(projectId, accountId)
      val agentId = UUID.randomUUID()
      val result = chatService.sendMessage(accountId, "User", projectId, agentId, "hello")
      result.isLeft shouldBe true
      result.left.toOption.get should include("Agent not found")
    }
  }

  "ChatService.getMessages" should {
    "return empty list for non-existent conversation" in {
      val (_, _, projectId) = setupProject()
      val result = chatService.getMessages(projectId, UUID.randomUUID(), 50, None)
      result.isRight shouldBe true
      result.toOption.get.messages shouldBe empty
      result.toOption.get.has_more shouldBe false
    }

    "return messages for existing conversation" in {
      val (accountId, _, projectId) = setupProject()

      val agentId = DB.autoCommit { implicit session =>
        val role = agentRoleRepository.insert(projectId, "test-role", None, accountId)
        val cred = aiCredentialRepository.insert(projectId, "test-cred", "ollama", "http://localhost:11434", None, accountId)
        val provider = aiProviderRepository.insert(projectId, "test-provider", cred.id, None, accountId)
        agentRepository.insert(projectId, role.id, provider.id, "TestBot", accountId).id
      }

      val conversation = DB.autoCommit { implicit session =>
        conversationRepository.findOrCreate(projectId, agentId, accountId)
      }
      DB.autoCommit { implicit session =>
        messageRepository.insert(conversation.id, "user", "User", "Hello")
        messageRepository.insert(conversation.id, "agent", "Agent", "Hi there!")
      }

      val result = chatService.getMessages(projectId, agentId, 50, None)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.messages should have length 2
      resp.messages.head.sender_type shouldBe "user"
      resp.messages.last.sender_type shouldBe "agent"
      resp.has_more shouldBe false
    }

    "respect limit and set has_more" in {
      val (accountId, _, projectId) = setupProject()

      val agentId = DB.autoCommit { implicit session =>
        val role = agentRoleRepository.insert(projectId, "paginate-role", None, accountId)
        val cred = aiCredentialRepository.insert(projectId, "page-cred", "ollama", "http://localhost:11434", None, accountId)
        val provider = aiProviderRepository.insert(projectId, "page-provider", cred.id, None, accountId)
        agentRepository.insert(projectId, role.id, provider.id, "PageBot", accountId).id
      }

      val conversation = DB.autoCommit { implicit session =>
        conversationRepository.findOrCreate(projectId, agentId, accountId)
      }
      DB.autoCommit { implicit session =>
        for i <- 1 to 5 do
          messageRepository.insert(conversation.id, "user", "User", s"Message $i")
      }

      val result = chatService.getMessages(projectId, agentId, 3, None)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.messages should have length 3
      resp.has_more shouldBe true
    }
  }
