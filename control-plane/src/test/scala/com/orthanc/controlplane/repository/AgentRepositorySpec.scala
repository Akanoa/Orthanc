package com.orthanc.controlplane.repository

import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class AgentRepositorySpec extends PostgresSpec:

  private val repo = AgentRepository()
  private val agentRoleRepo = AgentRoleRepository()
  private val aiCredentialRepo = AiCredentialRepository()
  private val aiProviderRepo = AiProviderRepository()

  /** Creates account + tenant + project + role + credential + provider. Returns (accountId, projectId, roleId, providerId). */
  private def setupProject(): (UUID, UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (projectId, roleId, providerId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Agent Repo Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Agent Repo Proj $suffix")
      val role = agentRoleRepo.insert(project.id, s"test-role-$suffix", None, accountId)
      val cred = aiCredentialRepo.insert(project.id, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepo.insert(project.id, "test-provider", cred.id, None, accountId)
      (project.id, role.id, provider.id)
    }
    (accountId, projectId, roleId, providerId)

  "AgentRepository.insert" should {
    "create an agent and return it" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val agent = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      agent.projectId shouldBe projectId
      agent.roleId shouldBe roleId
      agent.providerId shouldBe providerId
      agent.personaName shouldBe "Alice"
      agent.createdBy shouldBe accountId
    }
  }

  "AgentRepository.findByProjectId" should {
    "return agents ordered by persona_name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Zara", accountId)
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
        repo.insert(projectId, roleId, providerId, "Maya", accountId)
      }

      val agents = DB.readOnly { implicit session =>
        repo.findByProjectId(projectId)
      }

      agents should have length 3
      agents.head.personaName shouldBe "Alice"
      agents(1).personaName shouldBe "Maya"
      agents.last.personaName shouldBe "Zara"
    }

    "return empty list for project with no agents" in {
      val (_, projectId, _, _) = setupProject()

      val agents = DB.readOnly { implicit session =>
        repo.findByProjectId(projectId)
      }

      agents shouldBe empty
    }
  }

  "AgentRepository.findById" should {
    "return agent when it exists" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val agent = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      val found = DB.readOnly { implicit session =>
        repo.findById(agent.id)
      }

      found shouldBe defined
      found.get.id shouldBe agent.id
      found.get.personaName shouldBe "Alice"
    }

    "return None when agent does not exist" in {
      val found = DB.readOnly { implicit session =>
        repo.findById(UUID.randomUUID())
      }

      found shouldBe None
    }
  }

  "AgentRepository.findByProjectIdAndPersonaName" should {
    "return agent with matching name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      val found = DB.readOnly { implicit session =>
        repo.findByProjectIdAndPersonaName(projectId, "Alice")
      }

      found shouldBe defined
      found.get.personaName shouldBe "Alice"
    }

    "return None when no matching name" in {
      val (_, projectId, _, _) = setupProject()

      val found = DB.readOnly { implicit session =>
        repo.findByProjectIdAndPersonaName(projectId, "Nonexistent")
      }

      found shouldBe None
    }
  }

  "AgentRepository.findByRoleId" should {
    "return agents for a specific role" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
        repo.insert(projectId, roleId, providerId, "Bob", accountId)
      }

      val agents = DB.readOnly { implicit session =>
        repo.findByRoleId(roleId)
      }

      agents should have length 2
    }
  }

  "AgentRepository.findByProviderId" should {
    "return agents for a specific provider" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      val agents = DB.readOnly { implicit session =>
        repo.findByProviderId(providerId)
      }

      agents should have length 1
      agents.head.personaName shouldBe "Alice"
    }
  }

  "AgentRepository.update" should {
    "update the persona name" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val agent = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      val updated = DB.autoCommit { implicit session =>
        repo.update(agent.id, "Alicia")
      }

      updated shouldBe 1

      val found = DB.readOnly { implicit session =>
        repo.findById(agent.id)
      }

      found.get.personaName shouldBe "Alicia"
    }
  }

  "AgentRepository.delete" should {
    "remove the agent" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val agent = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      val deleted = DB.autoCommit { implicit session =>
        repo.delete(agent.id)
      }

      deleted shouldBe 1

      val found = DB.readOnly { implicit session =>
        repo.findById(agent.id)
      }

      found shouldBe None
    }
  }

  "UNIQUE constraint on (project_id, persona_name)" should {
    "prevent duplicate persona names within same project" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      an[Exception] should be thrownBy {
        DB.autoCommit { implicit session =>
          repo.insert(projectId, roleId, providerId, "Alice", accountId)
        }
      }
    }

    "allow same persona name in different projects" in {
      val (accountId1, projectId1, roleId1, providerId1) = setupProject()
      val (accountId2, projectId2, roleId2, providerId2) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId1, roleId1, providerId1, "Alice", accountId1)
        repo.insert(projectId2, roleId2, providerId2, "Alice", accountId2)
      }

      // No exception means test passes
    }
  }

  "CASCADE on role deletion" should {
    "delete agents when role is deleted" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      val agent = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      // Delete the role
      DB.autoCommit { implicit session =>
        agentRoleRepo.delete(roleId)
      }

      val found = DB.readOnly { implicit session =>
        repo.findById(agent.id)
      }

      found shouldBe None
    }
  }

  "RESTRICT on provider deletion" should {
    "prevent deletion of provider that has agents" in {
      val (accountId, projectId, roleId, providerId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, providerId, "Alice", accountId)
      }

      an[Exception] should be thrownBy {
        DB.autoCommit { implicit session =>
          aiProviderRepo.delete(providerId)
        }
      }
    }
  }
