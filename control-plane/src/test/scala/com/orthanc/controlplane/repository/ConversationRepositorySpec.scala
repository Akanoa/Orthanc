package com.orthanc.controlplane.repository

import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class ConversationRepositorySpec extends PostgresSpec:

  private val repo = ConversationRepository()
  private val agentRoleRepo = AgentRoleRepository()

  /** Creates account + tenant + project + agent role. Returns (accountId, projectId, roleId). */
  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (projectId, roleId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Conv Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Conv Proj $suffix")
      val role = agentRoleRepo.insert(project.id, s"test-role-$suffix", s"TestBot$suffix", None, accountId)
      (project.id, role.id)
    }
    (accountId, projectId, roleId)

  "ConversationRepository.insert" should {
    "create a new conversation" in {
      val (accountId, projectId, roleId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, accountId)
      }

      conv.projectId shouldBe projectId
      conv.roleId shouldBe roleId
      conv.createdBy shouldBe accountId
    }
  }

  "ConversationRepository.findByProjectAndRole" should {
    "return None when no conversation exists" in {
      val (_, projectId, roleId) = setupProject()
      // Use a different roleId that doesn't exist — but findByProjectAndRole just does a SELECT, no FK issue
      val result = DB.readOnly { implicit session =>
        repo.findByProjectAndRole(projectId, UUID.randomUUID())
      }
      result shouldBe None
    }

    "return the conversation when it exists" in {
      val (accountId, projectId, roleId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, accountId)
      }

      val found = DB.readOnly { implicit session =>
        repo.findByProjectAndRole(projectId, roleId)
      }
      found shouldBe defined
      found.get.id shouldBe conv.id
    }
  }

  "ConversationRepository.findOrCreate" should {
    "create a conversation if none exists" in {
      val (accountId, projectId, roleId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, roleId, accountId)
      }
      conv.projectId shouldBe projectId
      conv.roleId shouldBe roleId
    }

    "return existing conversation on second call (idempotent)" in {
      val (accountId, projectId, roleId) = setupProject()

      val first = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, roleId, accountId)
      }
      val second = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, roleId, accountId)
      }

      first.id shouldBe second.id
    }
  }

  "ConversationRepository.updateTimestamp" should {
    "update the updated_at field" in {
      val (accountId, projectId, roleId) = setupProject()

      val conv = DB.autoCommit { implicit session =>
        repo.findOrCreate(projectId, roleId, accountId)
      }
      val originalUpdatedAt = conv.updatedAt

      Thread.sleep(50)
      DB.autoCommit { implicit session =>
        repo.updateTimestamp(conv.id)
      }

      val updated = DB.readOnly { implicit session =>
        repo.findByProjectAndRole(projectId, roleId)
      }
      updated shouldBe defined
      updated.get.updatedAt should not be originalUpdatedAt
    }
  }

  "UNIQUE constraint on (project_id, role_id)" should {
    "prevent duplicate conversations" in {
      val (accountId, projectId, roleId) = setupProject()

      DB.autoCommit { implicit session =>
        repo.insert(projectId, roleId, accountId)
      }

      an[Exception] should be thrownBy {
        DB.autoCommit { implicit session =>
          repo.insert(projectId, roleId, accountId)
        }
      }
    }
  }
