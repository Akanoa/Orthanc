package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.TenantRole
import com.orthanc.controlplane.repository.{
  AgentRepository,
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository,
  AuditRepository,
  ConversationMessageRepository,
  ConversationRepository,
  EnrollmentTokenRepository,
  MembershipRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository,
  ProjectRepository,
  ProjectRepositoryRepository
}
import com.orthanc.controlplane.service.{
  AgentRoleService,
  AiChatService,
  ChatNodeManager,
  ChatService,
  ChatStreamManager,
  EncryptionService,
  ProjectRepositoryService,
  ProjectService
}
import com.orthanc.controlplane.test.{PostgresSetup, TestDataFactory}
import io.circe.parser.*
import org.apache.pekko.http.scaladsl.model.{ContentTypes, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.Cookie
import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scalikejdbc.*

import java.util.{Base64, UUID}

class ChatEndpointsSpec
    extends AnyWordSpec
    with Matchers
    with ScalatestRouteTest
    with BeforeAndAfterAll
    with BeforeAndAfterEach:

  override def beforeAll(): Unit =
    super.beforeAll()
    GlobalSettings.loggingSQLAndTime = LoggingSQLAndTimeSettings(enabled = false)
    PostgresSetup.ensureMigrated()

  override def beforeEach(): Unit =
    super.beforeEach()
    DB.autoCommit { implicit session =>
      SQL(
        """TRUNCATE audit_entries, invitations, projects,
           tenant_memberships, tenants, credentials, accounts,
           node_credentials, node_registrations, enrollment_tokens,
           conversation_messages, project_conversations,
           project_ai_providers, project_ai_credentials, system_settings,
           project_agents, project_agent_roles
           CASCADE"""
      ).execute.apply()
      SQL(
        """INSERT INTO accounts (id, user_handle, is_active)
           VALUES ('00000000-0000-0000-0000-000000000000'::uuid,
                   '\x00000000000000000000000000000000'::bytea, true)
           ON CONFLICT (id) DO NOTHING"""
      ).execute.apply()
    }

  private val sessionManager = SessionManager()
  private val authorizationService = AuthorizationService()
  private val projectRepository = ProjectRepository()
  private val membershipRepository = MembershipRepository()
  private val auditRepository = AuditRepository()
  private val tokenRepository = EnrollmentTokenRepository()
  private val registrationRepository = NodeRegistrationRepository()
  private val agentRoleRepository = AgentRoleRepository()
  private val agentRepository = AgentRepository()
  private val aiProviderRepository = AiProviderRepository()
  private val aiCredentialRepository = AiCredentialRepository()
  private val conversationRepository = ConversationRepository()
  private val messageRepository = ConversationMessageRepository()

  private val agentRoleService = AgentRoleService(agentRoleRepository, projectRepository, auditRepository)
  private val projectService = ProjectService(
    projectRepository, membershipRepository, auditRepository,
    tokenRepository, registrationRepository, agentRoleService
  )

  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)
  private val aiChatService = AiChatService(encryptionService, testMode = true)
  private val chatStreamManager = ChatStreamManager()
  private val chatNodeManager = ChatNodeManager()
  private val projectRepositoryService = ProjectRepositoryService(
    ProjectRepositoryRepository(), projectRepository, encryptionService, auditRepository
  )

  private given org.apache.pekko.stream.Materializer =
    org.apache.pekko.stream.Materializer(system)

  private val chatService = ChatService(
    conversationRepository,
    messageRepository,
    aiChatService,
    chatStreamManager,
    chatNodeManager,
    agentRepository,
    aiProviderRepository,
    agentRoleRepository,
    registrationRepository,
    encryptionService,
    projectRepositoryService
  )

  private val endpoints = ChatEndpoints(
    chatService,
    chatStreamManager,
    projectService,
    sessionManager,
    authorizationService
  )(using executor, org.apache.pekko.stream.Materializer(system))

  private val getRoute = endpoints.getMessagesRoute
  private val postRoute = endpoints.sendMessageRoute

  private def createSession(accountId: UUID): String =
    sessionManager.create(accountId)

  private def setupProject(): (UUID, UUID, UUID, String) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Chat EP Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Chat EP Proj $suffix")
      (tenant.id, project.id)
    }
    val sessionToken = createSession(accountId)
    (accountId, tenantId, projectId, sessionToken)

  private def setupWithNode(accountId: UUID, projectId: UUID): UUID =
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
      val cred = aiCredentialRepository.insert(projectId, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepository.insert(projectId, "test-provider", cred.id, Some("llama2"), accountId)
      val agent = agentRepository.insert(projectId, role.id, provider.id, "Alice", accountId)
      agent.id
    }

  "GET /api/v1/projects/{projectId}/chat/{agentId}/messages" should {
    "return 200 with empty messages for new conversation" in {
      val (_, _, projectId, sessionToken) = setupProject()
      val agentId = UUID.randomUUID()

      Get(s"/api/v1/projects/$projectId/chat/$agentId/messages") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        getRoute ~> check {
          status shouldBe StatusCodes.OK
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          val messages = json.hcursor.downField("messages").as[List[io.circe.Json]]
          messages.toOption.get shouldBe empty
          json.hcursor.downField("has_more").as[Boolean].toOption.get shouldBe false
        }
    }

    "return 200 with existing messages" in {
      val (accountId, _, projectId, sessionToken) = setupProject()

      val agentId = DB.autoCommit { implicit session =>
        val role = agentRoleRepository.insert(projectId, "msg-test-role", None, accountId)
        val cred = aiCredentialRepository.insert(projectId, "test-cred", "ollama", "http://localhost:11434", None, accountId)
        val provider = aiProviderRepository.insert(projectId, "test-provider", cred.id, None, accountId)
        agentRepository.insert(projectId, role.id, provider.id, "TestBot", accountId).id
      }

      val conv = DB.autoCommit { implicit session =>
        conversationRepository.findOrCreate(projectId, agentId, accountId)
      }
      DB.autoCommit { implicit session =>
        messageRepository.insert(conv.id, "user", "User", "Hello")
        messageRepository.insert(conv.id, "agent", "Agent", "Hi there")
      }

      Get(s"/api/v1/projects/$projectId/chat/$agentId/messages") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        getRoute ~> check {
          status shouldBe StatusCodes.OK
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          val messages = json.hcursor.downField("messages").as[List[io.circe.Json]]
          messages.toOption.get should have length 2
        }
    }

    "return 401 without session cookie" in {
      val (_, _, projectId, _) = setupProject()
      val agentId = UUID.randomUUID()

      Get(s"/api/v1/projects/$projectId/chat/$agentId/messages") ~>
        getRoute ~> check {
          status shouldBe StatusCodes.Unauthorized
        }
    }

    "return 404 for nonexistent project" in {
      val (_, _, _, sessionToken) = setupProject()
      val fakeProjectId = UUID.randomUUID()
      val agentId = UUID.randomUUID()

      Get(s"/api/v1/projects/$fakeProjectId/chat/$agentId/messages") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        getRoute ~> check {
          status shouldBe StatusCodes.NotFound
        }
    }
  }

  "POST /api/v1/projects/{projectId}/chat/{agentId}/messages" should {
    "return 201 with user message on valid send" in {
      val (accountId, _, projectId, sessionToken) = setupProject()
      setupWithNode(accountId, projectId)
      val agentId = setupAgent(projectId, accountId)

      Post(s"/api/v1/projects/$projectId/chat/$agentId/messages")
        .withEntity(ContentTypes.`application/json`, """{"content":"Hello agent"}""") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        postRoute ~> check {
          status shouldBe StatusCodes.Created
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          json.hcursor.downField("sender_type").as[String].toOption.get shouldBe "user"
          json.hcursor.downField("content").as[String].toOption.get shouldBe "Hello agent"
        }
    }

    "return 400 on empty content" in {
      val (accountId, _, projectId, sessionToken) = setupProject()
      setupWithNode(accountId, projectId)
      val agentId = setupAgent(projectId, accountId)

      Post(s"/api/v1/projects/$projectId/chat/$agentId/messages")
        .withEntity(ContentTypes.`application/json`, """{"content":""}""") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        postRoute ~> check {
          status shouldBe StatusCodes.BadRequest
        }
    }

    "return 401 without session cookie" in {
      val (_, _, projectId, _) = setupProject()
      val agentId = UUID.randomUUID()

      Post(s"/api/v1/projects/$projectId/chat/$agentId/messages")
        .withEntity(ContentTypes.`application/json`, """{"content":"hello"}""") ~>
        postRoute ~> check {
          status shouldBe StatusCodes.Unauthorized
        }
    }

    "return 404 for nonexistent project" in {
      val (_, _, _, sessionToken) = setupProject()
      val fakeProjectId = UUID.randomUUID()
      val agentId = UUID.randomUUID()

      Post(s"/api/v1/projects/$fakeProjectId/chat/$agentId/messages")
        .withEntity(ContentTypes.`application/json`, """{"content":"hello"}""") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        postRoute ~> check {
          status shouldBe StatusCodes.NotFound
        }
    }

    "return 503 when no active nodes" in {
      val (accountId, _, projectId, sessionToken) = setupProject()
      val agentId = setupAgent(projectId, accountId)
      // No node enrolled

      Post(s"/api/v1/projects/$projectId/chat/$agentId/messages")
        .withEntity(ContentTypes.`application/json`, """{"content":"hello"}""") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        postRoute ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
        }
    }
  }
