package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.TenantRole
import com.orthanc.controlplane.repository.{
  AuditRepository,
  MembershipRepository,
  ProjectRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class ProjectServiceSpec extends PostgresSpec:

  override protected def createEnrollmentBaseTables: Boolean = true

  private val projectRepository = ProjectRepository()
  private val membershipRepository = MembershipRepository()
  private val auditRepository = AuditRepository()

  private val service = ProjectService(
    projectRepository,
    membershipRepository,
    auditRepository
  )

  "ProjectService.createProject" should {

    "create a project" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        val result = service.createProject(accountId, tenantId, "My Project")
        result.isRight shouldBe true
        result.toOption.get.name shouldBe "My Project"
        result.toOption.get.ownerId shouldBe accountId
        result.toOption.get.tenantId shouldBe tenantId
      }
    }

    "reject duplicate project name in same tenant" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        service.createProject(accountId, tenantId, "Duplicate")
        val result = service.createProject(accountId, tenantId, "Duplicate")
        result.isLeft shouldBe true
        result.left.toOption.get should include("already exists")
      }
    }

    "allow same project name in different tenants" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        val (tenantId1, tenantId2) = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
          val (t1, _) =
            TestDataFactory.createTenantWithOwner(accountId, "Org A")
          val (t2, _) =
            TestDataFactory.createTenantWithOwner(accountId, "Org B")
          (t1.id, t2.id)
        }

        val r1 = service.createProject(accountId, tenantId1, "Same Name")
        val r2 = service.createProject(accountId, tenantId2, "Same Name")
        r1.isRight shouldBe true
        r2.isRight shouldBe true
      }
    }

    "create audit entry" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        service.createProject(accountId, tenantId, "Audited Project")

        val auditCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM audit_entries
                WHERE actor_id = ${accountId.toString}::uuid
                  AND action = 'PROJECT_CREATED'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        auditCount shouldBe 1L
      }
    }
  }

  "ProjectService.getProject" should {

    "return project in correct tenant" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        val project =
          service.createProject(accountId, tenantId, "Get Test").toOption.get
        val result = service.getProject(project.id, tenantId)
        result.isRight shouldBe true
        result.toOption.get.name shouldBe "Get Test"
      }
    }

    "fail for project in wrong tenant" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        val (tenantId1, tenantId2) = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
          val (t1, _) =
            TestDataFactory.createTenantWithOwner(accountId, "Get Org A")
          val (t2, _) =
            TestDataFactory.createTenantWithOwner(accountId, "Get Org B")
          (t1.id, t2.id)
        }

        val project =
          service
            .createProject(accountId, tenantId1, "Wrong Tenant")
            .toOption
            .get
        val result = service.getProject(project.id, tenantId2)
        result shouldBe Left("Project not found")
      }
    }

    "fail for non-existent project" in {
      withContainers { _ =>
        val (_, tenantId) = setupTenant()

        val result = service.getProject(UUID.randomUUID(), tenantId)
        result shouldBe Left("Project not found")
      }
    }
  }

  "ProjectService.updateProject" should {

    "succeed for project owner" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        val project = service
          .createProject(accountId, tenantId, "Before Update")
          .toOption
          .get
        val result = service.updateProject(
          accountId,
          project.id,
          tenantId,
          "After Update",
          hasManageAnyProject = false
        )
        result.isRight shouldBe true
        result.toOption.get.name shouldBe "After Update"
      }
    }

    "succeed for user with ManageAnyProject" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Admin Update Org")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
          tenant.id
        }

        val project = service
          .createProject(ownerId, tenantId, "Admin Can Update")
          .toOption
          .get
        val result = service.updateProject(
          adminId,
          project.id,
          tenantId,
          "Admin Updated",
          hasManageAnyProject = true
        )
        result.isRight shouldBe true
        result.toOption.get.name shouldBe "Admin Updated"
      }
    }

    "fail for non-owner without ManageAnyProject" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(memberId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "No Update Org")
          TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
          tenant.id
        }

        val project = service
          .createProject(ownerId, tenantId, "No Update Project")
          .toOption
          .get
        val result = service.updateProject(
          memberId,
          project.id,
          tenantId,
          "Hacked Name",
          hasManageAnyProject = false
        )
        result.isLeft shouldBe true
        result.left.toOption.get should include("project owner")
      }
    }

    "reject duplicate project name" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        service.createProject(accountId, tenantId, "Existing Project")
        val project2 = service
          .createProject(accountId, tenantId, "Will Rename")
          .toOption
          .get
        val result = service.updateProject(
          accountId,
          project2.id,
          tenantId,
          "Existing Project",
          hasManageAnyProject = true
        )
        result.isLeft shouldBe true
        result.left.toOption.get should include("already exists")
      }
    }
  }

  "ProjectService.deleteProject" should {

    "succeed for project owner" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        val project =
          service.createProject(accountId, tenantId, "To Delete").toOption.get
        val result = service.deleteProject(
          accountId,
          project.id,
          tenantId,
          hasManageAnyProject = false
        )
        result shouldBe Right(())

        // Verify project is gone
        val getResult = service.getProject(project.id, tenantId)
        getResult shouldBe Left("Project not found")
      }
    }

    "fail for non-owner without ManageAnyProject" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(memberId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "No Delete Org")
          TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
          tenant.id
        }

        val project = service
          .createProject(ownerId, tenantId, "No Delete Project")
          .toOption
          .get
        val result = service.deleteProject(
          memberId,
          project.id,
          tenantId,
          hasManageAnyProject = false
        )
        result.isLeft shouldBe true
        result.left.toOption.get should include("project owner")
      }
    }

    "decommission project-scoped nodes on delete" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        val project = service
          .createProject(accountId, tenantId, "Node Project")
          .toOption
          .get

        // Create project-scoped enrolled node
        DB.autoCommit { implicit session =>
          TestDataFactory.createEnrolledNode(
            tenantId,
            projectId = Some(project.id),
            scope = "PROJECT"
          )
        }

        val result = service.deleteProject(
          accountId,
          project.id,
          tenantId,
          hasManageAnyProject = true
        )
        result shouldBe Right(())

        // Verify node is decommissioned
        val nodeStatus = DB.readOnly { implicit session =>
          sql"""SELECT status FROM node_registrations
                WHERE project_id = ${project.id.toString}::uuid"""
            .map(_.string("status"))
            .single
            .apply()
        }
        nodeStatus shouldBe Some("DECOMMISSIONED")
      }
    }

    "succeed for Admin/Owner with ManageAnyProject" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Admin Delete Org")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
          tenant.id
        }

        val project = service
          .createProject(ownerId, tenantId, "Admin Delete Project")
          .toOption
          .get
        val result = service.deleteProject(
          adminId,
          project.id,
          tenantId,
          hasManageAnyProject = true
        )
        result shouldBe Right(())
      }
    }
  }

  "ProjectService.listProjects" should {

    "return all projects in tenant" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        service.createProject(accountId, tenantId, "Project 1")
        service.createProject(accountId, tenantId, "Project 2")
        service.createProject(accountId, tenantId, "Project 3")

        val result = service.listProjects(tenantId)
        result.length shouldBe 3
      }
    }

    "return empty list for tenant with no projects" in {
      withContainers { _ =>
        val (_, tenantId) = setupTenant()

        val result = service.listProjects(tenantId)
        result shouldBe empty
      }
    }
  }

  // --- Helpers ---

  private def setupTenant(): (UUID, UUID) =
    val accountId = UUID.randomUUID()
    val tenantId = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, "Project Test Org")
      tenant.id
    }
    (accountId, tenantId)
