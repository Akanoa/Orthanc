package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.{AuthorizationService, SessionManager}
import com.orthanc.controlplane.model.{RegistrationStatus, TenantRole}
import com.orthanc.controlplane.repository.{
  AgentRoleRepository,
  AuditRepository,
  EnrollmentTokenRepository,
  MembershipRepository,
  NodeCredentialRepository,
  NodeRegistrationRepository,
  ProjectRepository
}
import com.orthanc.controlplane.service.{
  AgentRoleService,
  EnrollmentScopeService,
  EnrollmentService,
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

import java.util.UUID

class EnrollmentEndpointsSpec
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
           conversation_messages, project_conversations
           CASCADE"""
      ).execute.apply()
    }

  private val sessionManager = SessionManager()
  private val authorizationService = AuthorizationService()
  private val projectRepository = ProjectRepository()
  private val membershipRepository = MembershipRepository()
  private val auditRepository = AuditRepository()
  private val tokenRepository = EnrollmentTokenRepository()
  private val registrationRepository = NodeRegistrationRepository()
  private val credentialRepository = NodeCredentialRepository()

  private val agentRoleRepository = AgentRoleRepository()
  private val agentRoleService = AgentRoleService(agentRoleRepository, projectRepository, auditRepository)
  private val projectService =
    ProjectService(projectRepository, membershipRepository, auditRepository, tokenRepository, registrationRepository, agentRoleService)
  private val enrollmentService =
    EnrollmentService(
      tokenRepository,
      registrationRepository,
      credentialRepository,
      auditRepository
    )
  private val enrollmentScopeService =
    EnrollmentScopeService(auditRepository)

  private val endpoints = EnrollmentEndpoints(
    enrollmentScopeService,
    enrollmentService,
    projectService,
    sessionManager,
    authorizationService
  )(using executor)

  private val unenrollRoute = endpoints.unenrollNodeRoute

  private def createSession(accountId: UUID): String =
    sessionManager.create(accountId)

  /** Setup: account + tenant (OWNER) + project + ACTIVE node. */
  private def setupNodeForUnenroll(): (UUID, UUID, UUID, UUID, String) =
    val accountId = UUID.randomUUID()
    val (tenantId, projectId, nodeId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, "Unenroll Org")
      val project =
        TestDataFactory.createProject(tenant.id, accountId, "Unenroll Project")
      val token = TestDataFactory.createEnrollmentToken(
        project.id,
        accountId,
        tenantId = Some(tenant.id)
      )
      val node = TestDataFactory.createNodeRegistration(
        project.id,
        token.id,
        tenantId = Some(tenant.id),
        nodeHostname = "test-node-01"
      )
      (tenant.id, project.id, node.id)
    }
    val sessionToken = createSession(accountId)
    (accountId, tenantId, projectId, nodeId, sessionToken)

  "DELETE /api/v1/projects/{projectId}/nodes/{nodeId}" should {

    "return 200 and transition ACTIVE node to DRAINING" in {
      val (_, _, projectId, nodeId, sessionToken) = setupNodeForUnenroll()

      Delete(s"/api/v1/projects/$projectId/nodes/$nodeId")
        .withEntity(
          ContentTypes.`application/json`,
          """{"reason":"scaling down"}"""
        ) ~> addHeader(
        Cookie("session", sessionToken)
      ) ~> unenrollRoute ~> check {
        status shouldBe StatusCodes.OK
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        json.asObject
          .flatMap(_("message"))
          .flatMap(_.asString) shouldBe Some("Node unenrolled")
      }

      val nodeStatus = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
      }
      nodeStatus shouldBe Some("DRAINING")
    }

    "return 200 for STALE node" in {
      val (_, _, projectId, nodeId, sessionToken) = setupNodeForUnenroll()

      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Stale.value
        )
      }

      Delete(s"/api/v1/projects/$projectId/nodes/$nodeId")
        .withEntity(ContentTypes.`application/json`, "{}") ~> addHeader(
        Cookie("session", sessionToken)
      ) ~> unenrollRoute ~> check {
        status shouldBe StatusCodes.OK
      }

      val nodeStatus = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
      }
      nodeStatus shouldBe Some("DRAINING")
    }

    "return 409 when node is already DRAINING" in {
      val (accountId, _, projectId, nodeId, sessionToken) =
        setupNodeForUnenroll()

      enrollmentService.unenrollNode(nodeId, projectId, "first", accountId)

      Delete(s"/api/v1/projects/$projectId/nodes/$nodeId")
        .withEntity(
          ContentTypes.`application/json`,
          """{"reason":"second attempt"}"""
        ) ~> addHeader(
        Cookie("session", sessionToken)
      ) ~> unenrollRoute ~> check {
        status shouldBe StatusCodes.Conflict
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        json.asObject
          .flatMap(_("message"))
          .flatMap(_.asString)
          .get should include("Cannot unenroll")
      }
    }

    "return 409 when node does not exist in project" in {
      val (_, _, projectId, _, sessionToken) = setupNodeForUnenroll()
      val fakeNodeId = UUID.randomUUID()

      Delete(s"/api/v1/projects/$projectId/nodes/$fakeNodeId")
        .withEntity(ContentTypes.`application/json`, "{}") ~> addHeader(
        Cookie("session", sessionToken)
      ) ~> unenrollRoute ~> check {
        status shouldBe StatusCodes.Conflict
      }
    }

    "return 404 when project does not exist" in {
      val (_, _, _, _, sessionToken) = setupNodeForUnenroll()
      val fakeProjectId = UUID.randomUUID()
      val fakeNodeId = UUID.randomUUID()

      Delete(s"/api/v1/projects/$fakeProjectId/nodes/$fakeNodeId")
        .withEntity(ContentTypes.`application/json`, "{}") ~> addHeader(
        Cookie("session", sessionToken)
      ) ~> unenrollRoute ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "return 404 when user lacks ManageNodes permission" in {
      val (_, tenantId, projectId, nodeId, _) = setupNodeForUnenroll()

      val memberId = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(memberId)
        TestDataFactory.addMember(memberId, tenantId, TenantRole.Member)
      }
      val memberSession = createSession(memberId)

      Delete(s"/api/v1/projects/$projectId/nodes/$nodeId")
        .withEntity(ContentTypes.`application/json`, "{}") ~> addHeader(
        Cookie("session", memberSession)
      ) ~> unenrollRoute ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "reject request without session cookie" in {
      Delete(
        s"/api/v1/projects/${UUID.randomUUID()}/nodes/${UUID.randomUUID()}"
      ).withEntity(ContentTypes.`application/json`, "{}") ~>
        unenrollRoute ~> check {
          status shouldBe StatusCodes.Unauthorized
        }
    }
  }
