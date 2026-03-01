package com.orthanc.controlplane.repository

import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class ConversationRepositorySpec extends PostgresSpec:

  private val repo = ConversationRepository()
  private val agentRoleRepo = AgentRoleRepository()
  private val agentRepo = AgentRepository()
  private val aiCredentialRepo = AiCredentialRepository()
  private val aiProviderRepo = AiProviderRepository()

  /** Creates account + tenant + project + role + provider + agent. Returns (accountId, projectId, agentId). */
  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (projectId, agentId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Conv Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Conv Proj $suffix")
      val role = agentRoleRepo.insert(project.id, s"test-role-$suffix", None, accountId)
      val cred = aiCredentialRepo.insert(project.id, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepo.insert(project.id, "test-provider", cred.id, None, accountId)
      val agent = agentRepo.insert(project.id, role.id, provider.id, s"TestBot$suffix", accountId)
      (project.id, agent.id)
    }
    (accountId, projectId, agentId)

  "ConversationRepository.insert" should {
    "create a new conversation" in {
      val (accountId, projectId, agentId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.insert(projectId, agentId, accountId)
      }

      conv.projectId shouldBe projectId
      conv.agentId shouldBe agentId
      conv.createdBy shouldBe accountId
    }
  }

  "ConversationRepository.findByProjectAndAgent" should {
    "return None when no conversation exists" in {
      val (_, projectId, _) = setupProject()
      val result = DB.readOnly { implicit session =>
        repo.findByProjectAndAgent(projectId, UUID.randomUUID())
      }
      result shouldBe None
    }

    "return the conversation when it exists" in {
      val (accountId, projectId, agentId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.insert(projectId, agentId, accountId)
      }

      val found = DB.readOnly { implicit session =>
        repo.findByProjectAndAgent(projectId, agentId)
      }
      found shouldBe defined
      found.get.id shouldBe conv.id
    }
  }

  "ConversationRepository.findOrCreate" should {
    "create a conversation if none exists" in {
      val (accountId, projectId, agentId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, agentId, accountId)
      }
      conv.projectId shouldBe projectId
      conv.agentId shouldBe agentId
    }

    "return existing conversation on second call (idempotent)" in {
      val (accountId, projectId, agentId) = setupProject()

      val first = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, agentId, accountId)
      }
      val second = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, agentId, accountId)
      }

      first.id shouldBe second.id
    }
  }

  "ConversationRepository.updateTimestamp" should {
    "update the updated_at field" in {
      val (accountId, projectId, agentId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, agentId, accountId)
      }
      val originalUpdatedAt = conv.updatedAt

      Thread.sleep(50)
      DB.autoCommit { implicit session =>
        repo.updateTimestamp(conv.id)
      }

      val updated = DB.readOnly { implicit session =>
        repo.findByProjectAndAgent(projectId, agentId)
      }
      updated shouldBe defined
      updated.get.updatedAt should not be originalUpdatedAt
    }
  }

  "UNIQUE constraint on (project_id, agent_id)" should {
    "prevent duplicate conversations" in {
      val (accountId, projectId, agentId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, agentId, accountId)
      }

      an[Exception] should be thrownBy {
        DB.autoCommit { implicit session =>
          repo.insert(projectId, agentId, accountId)
        }
      }
    }
  }
