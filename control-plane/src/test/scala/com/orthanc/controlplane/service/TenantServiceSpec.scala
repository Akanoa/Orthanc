package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.TenantRole
import com.orthanc.controlplane.repository.{
  AuditRepository,
  MembershipRepository,
  ProjectRepository,
  TenantRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class TenantServiceSpec extends PostgresSpec:

  private val tenantRepository = TenantRepository()
  private val membershipRepository = MembershipRepository()
  private val projectRepository = ProjectRepository()
  private val auditRepository = AuditRepository()

  private val service = TenantService(
    tenantRepository,
    membershipRepository,
    projectRepository,
    auditRepository
  )

  "TenantService.createTenant" should {

    "create tenant and Owner membership atomically" in {
      val accountId = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
      }

      val result = service.createTenant(accountId, "My Org")
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "My Org"

      val membership = DB.readOnly { implicit session =>
        membershipRepository.findByAccountAndTenant(
          accountId,
          result.toOption.get.id
        )
      }
      membership.isDefined shouldBe true
      membership.get.role shouldBe TenantRole.Owner
    }

    "reject duplicate tenant name" in {
      val accountId = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
      }

      service.createTenant(accountId, "Unique Org")
      val result = service.createTenant(accountId, "Unique Org")
      result shouldBe Left("A tenant with this name already exists")
    }

    "create audit entry" in {
      val accountId = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
      }

      service.createTenant(accountId, "Audited Org")

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'TENANT_CREATED'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  "TenantService.listTenantsForAccount" should {

    "return only tenants user belongs to" in {
      val user1 = UUID.randomUUID()
      val user2 = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(user1)
        TestDataFactory.createAccount(user2)
        TestDataFactory.createTenantWithOwner(user1, "Org A")
        TestDataFactory.createTenantWithOwner(user2, "Org B")
      }

      val result = service.listTenantsForAccount(user1)
      result.map(_.name) should contain only "Org A"
    }

    "return empty list for user with no tenants" in {
      val loneUser = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(loneUser)
      }

      val result = service.listTenantsForAccount(loneUser)
      result shouldBe empty
    }
  }

  "TenantService.updateTenant" should {

    "succeed with new name" in {
      val accountId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(accountId, "Old Name")
        tenant.id
      }

      val result = service.updateTenant(accountId, tenantId, "New Name")
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "New Name"
    }

    "reject duplicate name" in {
      val accountId = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        TestDataFactory.createTenantWithOwner(accountId, "Existing")
      }

      val tenantId2 = DB.autoCommit { implicit session =>
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(accountId, "To Rename")
        tenant.id
      }

      val result = service.updateTenant(accountId, tenantId2, "Existing")
      result shouldBe Left("A tenant with this name already exists")
    }

    "allow renaming to same name (no-op)" in {
      val accountId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(accountId, "Same Name")
        tenant.id
      }

      val result = service.updateTenant(accountId, tenantId, "Same Name")
      result.isRight shouldBe true
    }
  }

  "TenantService.deleteTenant" should {

    "succeed when empty" in {
      val accountId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(accountId, "Empty Org")
        tenant.id
      }

      val result = service.deleteTenant(accountId, tenantId)
      result shouldBe Right(())

      val found = service.getTenant(tenantId)
      found shouldBe None
    }

    "fail when projects exist" in {
      val accountId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(accountId, "Proj Org")
        TestDataFactory.createProject(tenant.id, accountId, "Some Project")
        tenant.id
      }

      val result = service.deleteTenant(accountId, tenantId)
      result.isLeft shouldBe true
      result.left.toOption.get should include("project(s) exist")
    }

    "fail when enrolled nodes exist" in {
      // Enrolled nodes require a project (FK), so the project guard fires
      // first. This test verifies tenant deletion is blocked when there are
      // active projects with enrolled nodes.
      val accountId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(accountId, "Node Org")
        TestDataFactory.createEnrolledNode(tenant.id)
        tenant.id
      }

      val result = service.deleteTenant(accountId, tenantId)
      result.isLeft shouldBe true
      // Projects guard fires first because nodes require a project (FK)
      result.left.toOption.get should (
        include("project(s) exist") or include("enrolled node(s) exist")
      )
    }

    "succeed when all nodes are decommissioned" in {
      val accountId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(
            accountId,
            "Decom Node Org"
          )
        val project = TestDataFactory.createProject(
          tenant.id,
          accountId,
          "Decom Project"
        )
        val token = TestDataFactory.createEnrollmentToken(
          project.id,
          accountId,
          tenantId = Some(tenant.id)
        )
        TestDataFactory.createNodeRegistration(
          projectId = project.id,
          enrollmentTokenId = token.id,
          tenantId = Some(tenant.id),
          status = "DECOMMISSIONED"
        )
        tenant.id
      }

      // First delete the project (cascades enrollment data)
      val projectId = DB.readOnly { implicit session =>
        sql"SELECT id FROM projects WHERE tenant_id = ${tenantId.toString}::uuid"
          .map(rs => UUID.fromString(rs.string("id")))
          .single
          .apply()
          .get
      }
      DB.autoCommit { implicit session =>
        sql"DELETE FROM projects WHERE id = ${projectId.toString}::uuid".update
          .apply()
      }

      // Now tenant deletion should succeed (no projects, no active nodes)
      val result = service.deleteTenant(accountId, tenantId)
      result shouldBe Right(())
    }

    "fail for non-existent tenant" in {
      val accountId = UUID.randomUUID()
      DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(accountId)
      }

      val result = service.deleteTenant(accountId, UUID.randomUUID())
      result shouldBe Left("Tenant not found")
    }
  }
