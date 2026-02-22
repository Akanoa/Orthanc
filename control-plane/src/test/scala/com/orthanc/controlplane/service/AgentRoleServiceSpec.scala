package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{AgentRoleRepository, AiCredentialRepository, AiProviderRepository, AuditRepository}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.{Base64, UUID}

class AgentRoleServiceSpec extends PostgresSpec:

  private val agentRoleRepository = AgentRoleRepository()
  private val aiCredentialRepository = AiCredentialRepository()
  private val aiProviderRepository = AiProviderRepository()
  private val projectRepository = com.orthanc.controlplane.repository.ProjectRepository()
  private val auditRepository = AuditRepository()
  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)
  private val aiModelQuery = AiModelQuery(encryptionService)
  private val service = AgentRoleService(
    agentRoleRepository,
    projectRepository,
    auditRepository
  )
  private val credentialService = AiCredentialService(
    aiCredentialRepository,
    projectRepository,
    encryptionService,
    aiModelQuery,
    auditRepository
  )
  private val providerService = AiProviderService(
    aiProviderRepository,
    aiCredentialRepository,
    projectRepository,
    aiModelQuery,
    auditRepository
  )

  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Role Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Role Proj $suffix")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

  /** Helper: create a credential and provider for assignment tests. */
  private def setupProviderInProject(accountId: UUID, tenantId: UUID, projectId: UUID, providerLabel: String): UUID =
    val cred = credentialService.addCredential(
      accountId, projectId, tenantId, s"Cred-$providerLabel", "ollama", "http://localhost:11434",
      None, hasManageAnyProject = false
    ).toOption.get
    providerService.addProvider(
      accountId, projectId, tenantId, providerLabel, cred.id, None, hasManageAnyProject = false
    ).toOption.get.id

  // --- Add role tests ---

  "AgentRoleService.addRole" should {
    "create a role without context" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addRole(accountId, projectId, tenantId, "Architect", None, hasManageAnyProject = false)
      result.isRight shouldBe true
      val role = result.toOption.get
      role.label shouldBe "Architect"
      role.default_context shouldBe None
      role.provider_count shouldBe 0
    }

    "create a role with context" in {
      val (accountId, tenantId, projectId) = setupProject()
      val ctx = "You are a software architect responsible for system design."
      val result = service.addRole(accountId, projectId, tenantId, "Architect", Some(ctx), hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.default_context shouldBe Some(ctx)
    }

    "reject empty label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addRole(accountId, projectId, tenantId, "", None, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "reject label exceeding 100 characters" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addRole(accountId, projectId, tenantId, "x" * 101, None, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("100 characters")
    }

    "reject context exceeding 5000 characters" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addRole(accountId, projectId, tenantId, "Test", Some("x" * 5001), hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("5000 characters")
    }

    "reject duplicate label within same project" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addRole(accountId, projectId, tenantId, "Developer", None, hasManageAnyProject = false)
      val result = service.addRole(accountId, projectId, tenantId, "Developer", None, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "create audit entry on add" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addRole(accountId, projectId, tenantId, "Audited Role", None, hasManageAnyProject = false)
      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%agent_role_added%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- List roles tests ---

  "AgentRoleService.listRoles" should {
    "return roles sorted alphabetically" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addRole(accountId, projectId, tenantId, "Developer", None, hasManageAnyProject = false)
      service.addRole(accountId, projectId, tenantId, "Architect", None, hasManageAnyProject = false)
      service.addRole(accountId, projectId, tenantId, "Analyst", None, hasManageAnyProject = false)

      val result = service.listRoles(projectId, tenantId)
      result.isRight shouldBe true
      val labels = result.toOption.get.map(_.label)
      labels shouldBe List("Analyst", "Architect", "Developer")
    }

    "return empty list for project with no roles" in {
      val (_, tenantId, projectId) = setupProject()
      val result = service.listRoles(projectId, tenantId)
      result.isRight shouldBe true
      result.toOption.get shouldBe empty
    }

    "return provider_count for roles" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Developer", None, hasManageAnyProject = false).toOption.get
      val providerId = setupProviderInProject(accountId, tenantId, projectId, "Provider A")

      // Manually insert assignment
      DB.autoCommit { implicit session =>
        agentRoleRepository.insertAssignment(providerId, role.id)
      }

      val roles = service.listRoles(projectId, tenantId).toOption.get
      roles.head.provider_count shouldBe 1
    }
  }

  // --- Update role tests ---

  "AgentRoleService.updateRole" should {
    "update label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Old Label", None, hasManageAnyProject = false).toOption.get

      val result = service.updateRole(accountId, projectId, role.id, tenantId, Some("New Label"), None, hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.label shouldBe "New Label"
    }

    "update context" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Architect", None, hasManageAnyProject = false).toOption.get

      val result = service.updateRole(accountId, projectId, role.id, tenantId, None, Some("New context"), hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.default_context shouldBe Some("New context")
    }

    "clear context with empty string" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Architect", Some("Has context"), hasManageAnyProject = false).toOption.get

      val result = service.updateRole(accountId, projectId, role.id, tenantId, None, Some(""), hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.default_context shouldBe None
    }

    "reject duplicate label on update" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addRole(accountId, projectId, tenantId, "First", None, hasManageAnyProject = false)
      val second = service.addRole(accountId, projectId, tenantId, "Second", None, hasManageAnyProject = false).toOption.get

      val result = service.updateRole(accountId, projectId, second.id, tenantId, Some("First"), None, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "return error for non-existent role" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.updateRole(accountId, projectId, UUID.randomUUID(), tenantId, Some("New"), None, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "create audit entry on update" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Audit Update", None, hasManageAnyProject = false).toOption.get
      service.updateRole(accountId, projectId, role.id, tenantId, Some("Updated"), None, hasManageAnyProject = false)

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%agent_role_updated%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- Delete role tests ---

  "AgentRoleService.deleteRole" should {
    "delete an unassigned role" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "To Delete", None, hasManageAnyProject = false).toOption.get

      val result = service.deleteRole(accountId, projectId, role.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true

      val roles = service.listRoles(projectId, tenantId).toOption.get
      roles shouldBe empty
    }

    "reject deletion when role is assigned to providers" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Referenced", None, hasManageAnyProject = false).toOption.get
      val providerId = setupProviderInProject(accountId, tenantId, projectId, "Linked Provider")

      DB.autoCommit { implicit session =>
        agentRoleRepository.insertAssignment(providerId, role.id)
      }

      val result = service.deleteRole(accountId, projectId, role.id, tenantId, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("still assigned")
      result.left.toOption.get should include("Linked Provider")
    }

    "return error for non-existent role" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.deleteRole(accountId, projectId, UUID.randomUUID(), tenantId, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "create audit entry on delete" in {
      val (accountId, tenantId, projectId) = setupProject()
      val role = service.addRole(accountId, projectId, tenantId, "Audit Delete", None, hasManageAnyProject = false).toOption.get
      service.deleteRole(accountId, projectId, role.id, tenantId, hasManageAnyProject = false)

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%agent_role_removed%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- Cascade delete test ---

  "AgentRoleService cascade delete" should {
    "delete roles when parent project is deleted" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addRole(accountId, projectId, tenantId, "Cascade Test", None, hasManageAnyProject = false)

      DB.autoCommit { implicit session =>
        sql"DELETE FROM projects WHERE id = ${projectId.toString}::uuid".update.apply()
      }

      val count = DB.readOnly { implicit session =>
        sql"SELECT COUNT(*) AS cnt FROM project_agent_roles WHERE project_id = ${projectId.toString}::uuid"
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      count shouldBe 0L
    }
  }
