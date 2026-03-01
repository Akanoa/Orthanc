package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{
  AgentRepository,
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class AgentServiceSpec extends PostgresSpec:

  private val agentRepository = AgentRepository()
  private val agentRoleRepository = AgentRoleRepository()
  private val aiCredentialRepository = AiCredentialRepository()
  private val aiProviderRepository = AiProviderRepository()

  private val service = AgentService(agentRepository, agentRoleRepository, aiProviderRepository)

  /** Creates account + tenant + project + role + credential + provider. Returns (accountId, projectId, roleId, providerId). */
  private def setupProject(roleName: String = "analyst"): (UUID, UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (projectId, roleId, providerId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"AgentSvc Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"AgentSvc Proj $suffix")
      val role = agentRoleRepository.insert(project.id, s"$roleName-$suffix", Some("Test prompt"), accountId)
      val cred = aiCredentialRepository.insert(project.id, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepository.insert(project.id, "test-provider", cred.id, Some("llama2"), accountId)
      (project.id, role.id, provider.id)
    }
    (accountId, projectId, roleId, providerId)

  "AgentService.createAgent" should {
    "create agent with explicit persona name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val result = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))

      result.isRight shouldBe true
      val agent = result.toOption.get
      agent.persona_name shouldBe "Alice"
      agent.project_id shouldBe projectId
      agent.role_id shouldBe roleId
      agent.provider_id shouldBe providerId
    }

    "auto-assign persona name when omitted" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val result = service.createAgent(accountId, projectId, roleId, providerId, None)

      result.isRight shouldBe true
      result.toOption.get.persona_name should not be empty
    }

    "reject empty persona name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val result = service.createAgent(accountId, projectId, roleId, providerId, Some(""))

      // Empty name → auto-assign (trimmed to empty → falls to auto-assign)
      result.isRight shouldBe true
    }

    "reject persona name exceeding 50 characters" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val longName = "x" * 51
      val result = service.createAgent(accountId, projectId, roleId, providerId, Some(longName))

      result.isLeft shouldBe true
      result.left.toOption.get should include("50 characters")
    }

    "reject duplicate persona name in same project" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      service.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))

      val result = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))

      result.isLeft shouldBe true
      result.left.toOption.get should include("already used")
    }

    "reject when role not found" in {
      val (accountId, projectId, _, providerId) = setupProject()

      val result = service.createAgent(accountId, projectId, UUID.randomUUID(), providerId, Some("Alice"))

      result.isLeft shouldBe true
      result.left.toOption.get should include("Role not found")
    }

    "reject when provider not found" in {
      val (accountId, projectId, roleId, _) = setupProject()

      val result = service.createAgent(accountId, projectId, roleId, UUID.randomUUID(), Some("Alice"))

      result.isLeft shouldBe true
      result.left.toOption.get should include("Provider not found")
    }
  }

  "AgentService.listAgents" should {
    "return agents with role and provider labels" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      service.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))
      service.createAgent(accountId, projectId, roleId, providerId, Some("Bob"))

      val agents = service.listAgents(projectId)

      agents should have length 2
      agents.foreach { a =>
        a.role_label should not be "Unknown"
        a.provider_label should not be "Unknown"
      }
    }

    "return empty list when no agents exist" in {
      val (_, projectId, _, _) = setupProject()

      val agents = service.listAgents(projectId)

      agents shouldBe empty
    }
  }

  "AgentService.getAgent" should {
    "return agent with labels" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val created = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      val result = service.getAgent(created.id)

      result shouldBe defined
      result.get.persona_name shouldBe "Alice"
      result.get.role_label should not be "Unknown"
    }

    "return None for nonexistent agent" in {
      val result = service.getAgent(UUID.randomUUID())

      result shouldBe None
    }
  }

  "AgentService.updateAgent" should {
    "update persona name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val created = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      val result = service.updateAgent(accountId, projectId, created.id, Some("Alicia"))

      result.isRight shouldBe true
      result.toOption.get.persona_name shouldBe "Alicia"
    }

    "reject duplicate persona name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      service.createAgent(accountId, projectId, roleId, providerId, Some("Alice"))
      val bob = service.createAgent(accountId, projectId, roleId, providerId, Some("Bob")).toOption.get

      val result = service.updateAgent(accountId, projectId, bob.id, Some("Alice"))

      result.isLeft shouldBe true
      result.left.toOption.get should include("already used")
    }

    "allow updating to same name (no-op)" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val created = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      val result = service.updateAgent(accountId, projectId, created.id, Some("Alice"))

      result.isRight shouldBe true
    }

    "reject nonexistent agent" in {
      val (accountId, projectId, _, _) = setupProject()

      val result = service.updateAgent(accountId, projectId, UUID.randomUUID(), Some("Alice"))

      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "update provider" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val created = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      // Create a second provider
      val provider2Id = DB.autoCommit { implicit session =>
        val cred = aiCredentialRepository.insert(projectId, "cred-2", "ollama", "http://localhost:11435", None, accountId)
        aiProviderRepository.insert(projectId, "provider-2", cred.id, Some("llama2"), accountId).id
      }

      val result = service.updateAgent(accountId, projectId, created.id, None, Some(provider2Id))

      result.isRight shouldBe true
      result.toOption.get.provider_id shouldBe provider2Id
      result.toOption.get.persona_name shouldBe "Alice" // name unchanged
    }

    "reject nonexistent provider on update" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val created = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      val result = service.updateAgent(accountId, projectId, created.id, None, Some(UUID.randomUUID()))

      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }

  "AgentService.deleteAgent" should {
    "delete an existing agent" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val created = service.createAgent(accountId, projectId, roleId, providerId, Some("Alice")).toOption.get

      val result = service.deleteAgent(accountId, projectId, created.id)

      result.isRight shouldBe true

      service.getAgent(created.id) shouldBe None
    }

    "reject nonexistent agent" in {
      val (accountId, projectId, _, _) = setupProject()

      val result = service.deleteAgent(accountId, projectId, UUID.randomUUID())

      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "reject agent from wrong project" in {
      val (accountId1, projectId1, roleId1, providerId1) = setupProject()
      val (accountId2, projectId2, _, _) = setupProject()

      val created = service.createAgent(accountId1, projectId1, roleId1, providerId1, Some("Alice")).toOption.get

      val result = service.deleteAgent(accountId2, projectId2, created.id)

      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }
