package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.repository.{
  AgentRepository,
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository,
  AuditRepository,
  EnrollmentTokenRepository,
  MembershipRepository,
  NodeRegistrationRepository,
  ProjectRepository
}
import com.orthanc.controlplane.service.{AgentRoleService, AgentService, ProjectService}
import com.orthanc.controlplane.test.{PostgresSetup, TestDataFactory}
import io.circe.parser.*
import org.apache.pekko.http.scaladsl.model.{ContentTypes, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.Cookie
import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scalikejdbc.*

import java.util.UUID

class AgentEndpointsSpec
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

  private val agentRoleService = AgentRoleService(agentRoleRepository, projectRepository, auditRepository)
  private val projectService = ProjectService(
    projectRepository, membershipRepository, auditRepository,
    tokenRepository, registrationRepository, agentRoleService
  )
  private val agentService = AgentService(agentRepository, agentRoleRepository, aiProviderRepository)

  private val endpoints = AgentEndpoints(
    agentService,
    projectService,
    sessionManager,
    authorizationService
  )(using executor)

  private val createRoute = endpoints.createAgentRoute
  private val listRoute = endpoints.listAgentsRoute
  private val updateRoute = endpoints.updateAgentRoute
  private val deleteRoute = endpoints.deleteAgentRoute

  private def createSession(accountId: UUID): String =
    sessionManager.create(accountId)

  /** Creates account + tenant + project + role + credential + provider. Returns (accountId, projectId, roleId, providerId, sessionToken). */
  private def setupProject(): (UUID, UUID, UUID, UUID, String) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (projectId, roleId, providerId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Agent EP Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Agent EP Proj $suffix")
      val role = agentRoleRepository.insert(project.id, s"test-role-$suffix", Some("Test prompt"), accountId)
      val cred = aiCredentialRepository.insert(project.id, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepository.insert(project.id, "test-provider", cred.id, Some("llama2"), accountId)
      (project.id, role.id, provider.id)
    }
    val sessionToken = createSession(accountId)
    (accountId, projectId, roleId, providerId, sessionToken)

  "POST /api/v1/projects/{projectId}/agents" should {
    "return 201 with created agent" in {
      val (_, projectId, roleId, providerId, sessionToken) = setupProject()

      val body = s"""{"role_id":"$roleId","provider_id":"$providerId","persona_name":"Alice"}"""

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.Created
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          json.hcursor.downField("persona_name").as[String].toOption.get shouldBe "Alice"
          json.hcursor.downField("role_id").as[String].toOption.get shouldBe roleId.toString
          json.hcursor.downField("provider_id").as[String].toOption.get shouldBe providerId.toString
        }
    }

    "return 201 with auto-assigned name when persona_name omitted" in {
      val (_, projectId, roleId, providerId, sessionToken) = setupProject()

      val body = s"""{"role_id":"$roleId","provider_id":"$providerId"}"""

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.Created
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          json.hcursor.downField("persona_name").as[String].toOption.get should not be empty
        }
    }

    "return 400 on persona name exceeding 50 characters" in {
      val (_, projectId, roleId, providerId, sessionToken) = setupProject()

      val longName = "x" * 51
      val body = s"""{"role_id":"$roleId","provider_id":"$providerId","persona_name":"$longName"}"""

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.BadRequest
        }
    }

    "return 409 on duplicate persona name" in {
      val (_, projectId, roleId, providerId, sessionToken) = setupProject()

      val body = s"""{"role_id":"$roleId","provider_id":"$providerId","persona_name":"Alice"}"""

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.Created
        }

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.Conflict
        }
    }

    "return 404 on nonexistent role" in {
      val (_, projectId, _, providerId, sessionToken) = setupProject()
      val fakeRoleId = UUID.randomUUID()

      val body = s"""{"role_id":"$fakeRoleId","provider_id":"$providerId","persona_name":"Alice"}"""

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.NotFound
        }
    }

    "return 401 without session cookie" in {
      val (_, projectId, roleId, providerId, _) = setupProject()
      val body = s"""{"role_id":"$roleId","provider_id":"$providerId","persona_name":"Alice"}"""

      Post(s"/api/v1/projects/$projectId/agents")
        .withEntity(ContentTypes.`application/json`, body) ~>
        createRoute ~> check {
          status shouldBe StatusCodes.Unauthorized
        }
    }
  }

  "GET /api/v1/projects/{projectId}/agents" should {
    "return 200 with agent list" in {
      val (accountId, projectId, roleId, providerId, sessionToken) = setupProject()

      // Create some agents
      agentService.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))
      agentService.createAgent(accountId, projectId, roleId, providerId, Some("Bob"))

      Get(s"/api/v1/projects/$projectId/agents") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        listRoute ~> check {
          status shouldBe StatusCodes.OK
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          val agents = json.as[List[io.circe.Json]]
          agents.toOption.get should have length 2
        }
    }

    "return 200 with empty list for project with no agents" in {
      val (_, projectId, _, _, sessionToken) = setupProject()

      Get(s"/api/v1/projects/$projectId/agents") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        listRoute ~> check {
          status shouldBe StatusCodes.OK
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          val agents = json.as[List[io.circe.Json]]
          agents.toOption.get shouldBe empty
        }
    }

    "return 404 for nonexistent project" in {
      val (_, _, _, _, sessionToken) = setupProject()
      val fakeProjectId = UUID.randomUUID()

      Get(s"/api/v1/projects/$fakeProjectId/agents") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        listRoute ~> check {
          status shouldBe StatusCodes.NotFound
        }
    }
  }

  "PUT /api/v1/projects/{projectId}/agents/{agentId}" should {
    "return 200 with updated agent" in {
      val (accountId, projectId, roleId, providerId, sessionToken) = setupProject()

      val created = agentService.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      val body = """{"persona_name":"Alicia"}"""

      Put(s"/api/v1/projects/$projectId/agents/${created.id}")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        updateRoute ~> check {
          status shouldBe StatusCodes.OK
          val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
          json.hcursor.downField("persona_name").as[String].toOption.get shouldBe "Alicia"
        }
    }

    "return 409 on duplicate persona name" in {
      val (accountId, projectId, roleId, providerId, sessionToken) = setupProject()

      agentService.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))
      val bob = agentService.createAgent(accountId, projectId, roleId, providerId, Some("Bob")).toOption.get

      val body = """{"persona_name":"Alice"}"""

      Put(s"/api/v1/projects/$projectId/agents/${bob.id}")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        updateRoute ~> check {
          status shouldBe StatusCodes.Conflict
        }
    }

    "return 404 for nonexistent agent" in {
      val (_, projectId, _, _, sessionToken) = setupProject()
      val fakeAgentId = UUID.randomUUID()

      val body = """{"persona_name":"Alice"}"""

      Put(s"/api/v1/projects/$projectId/agents/$fakeAgentId")
        .withEntity(ContentTypes.`application/json`, body) ~>
        addHeader(Cookie("session", sessionToken)) ~>
        updateRoute ~> check {
          status shouldBe StatusCodes.NotFound
        }
    }
  }

  "DELETE /api/v1/projects/{projectId}/agents/{agentId}" should {
    "return 204 on successful deletion" in {
      val (accountId, projectId, roleId, providerId, sessionToken) = setupProject()

      val created = agentService.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      Delete(s"/api/v1/projects/$projectId/agents/${created.id}") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        deleteRoute ~> check {
          status shouldBe StatusCodes.NoContent
        }
    }

    "return 404 for nonexistent agent" in {
      val (_, projectId, _, _, sessionToken) = setupProject()
      val fakeAgentId = UUID.randomUUID()

      Delete(s"/api/v1/projects/$projectId/agents/$fakeAgentId") ~>
        addHeader(Cookie("session", sessionToken)) ~>
        deleteRoute ~> check {
          status shouldBe StatusCodes.NotFound
        }
    }
  }
