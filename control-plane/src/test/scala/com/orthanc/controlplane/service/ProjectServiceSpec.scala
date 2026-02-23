package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.TenantRole
import com.orthanc.controlplane.repository.{
  AgentRoleRepository,
  AuditRepository,
  EnrollmentTokenRepository,
  MembershipRepository,
  NodeRegistrationRepository,
  ProjectRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class ProjectServiceSpec extends PostgresSpec:

  private val projectRepository = ProjectRepository()
  private val membershipRepository = MembershipRepository()
  private val auditRepository = AuditRepository()
  private val enrollmentTokenRepository = EnrollmentTokenRepository()
  private val nodeRegistrationRepository = NodeRegistrationRepository()
  private val agentRoleRepository = AgentRoleRepository()
  private val agentRoleService = AgentRoleService(
    agentRoleRepository,
    projectRepository,
    auditRepository
  )

  private val service = ProjectService(
    projectRepository,
    membershipRepository,
    auditRepository,
    enrollmentTokenRepository,
    nodeRegistrationRepository,
    agentRoleService
  )

  "ProjectService.createProject" should {

    "create a project" in {
      val (accountId, tenantId) = setupTenant()

      val result = service.createProject(accountId, tenantId, "My Project")
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "My Project"
      result.toOption.get.ownerId shouldBe accountId
      result.toOption.get.tenantId shouldBe tenantId
      result.toOption.get.status shouldBe "ACTIVE"
    }

    "reject duplicate project name in same tenant" in {
      val (accountId, tenantId) = setupTenant()

      service.createProject(accountId, tenantId, "Duplicate")
      val result = service.createProject(accountId, tenantId, "Duplicate")
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "allow same project name in different tenants" in {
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

    "create audit entry" in {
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

    "seed default agent roles after creation" in {
      val (accountId, tenantId) = setupTenant()

      val project = service.createProject(accountId, tenantId, "Seeded Project").toOption.get
      val roles = agentRoleService.listRoles(project.id, tenantId).toOption.get
      roles.map(_.label).sorted shouldBe List("Analyst", "Architect", "Designer", "Developer", "Merge Master")
    }
  }

  "ProjectService.getProject" should {

    "return project in correct tenant" in {
      val (accountId, tenantId) = setupTenant()

      val project =
        service.createProject(accountId, tenantId, "Get Test").toOption.get
      val result = service.getProject(project.id, tenantId)
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "Get Test"
    }

    "fail for project in wrong tenant" in {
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

    "fail for non-existent project" in {
      val (_, tenantId) = setupTenant()

      val result = service.getProject(UUID.randomUUID(), tenantId)
      result shouldBe Left("Project not found")
    }
  }

  "ProjectService.updateProject" should {

    "succeed for project owner" in {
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

    "succeed for user with ManageAnyProject" in {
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

    "fail for non-owner without ManageAnyProject" in {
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

    "reject duplicate project name" in {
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

    "reject empty name" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Non Empty")
        .toOption
        .get
      val result = service.updateProject(
        accountId,
        project.id,
        tenantId,
        "   ",
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "reject name longer than 255 characters" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Short Name")
        .toOption
        .get
      val longName = "a" * 256
      val result = service.updateProject(
        accountId,
        project.id,
        tenantId,
        longName,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("at most 255")
    }

    "reject rename of PENDING_DELETION project" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Will Be Pending")
        .toOption
        .get

      // Create a node to trigger PENDING_DELETION path
      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = true)

      val result = service.updateProject(
        accountId,
        project.id,
        tenantId,
        "New Name",
        hasManageAnyProject = true
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("pending deletion or deleted")
    }

    "reject rename of DELETED project" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Will Be Deleted")
        .toOption
        .get
      // No nodes → immediate soft-delete
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val result = service.updateProject(
        accountId,
        project.id,
        tenantId,
        "New Name",
        hasManageAnyProject = true
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("pending deletion or deleted")
    }
  }

  "ProjectService.deleteProject" should {

    "soft-delete immediately when no project-scoped nodes" in {
      val (accountId, tenantId) = setupTenant()

      val project =
        service.createProject(accountId, tenantId, "To Delete").toOption.get
      val result = service.deleteProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.outcome shouldBe DeleteOutcome.Deleted

      // Project still exists but is DELETED
      val fetched = service.getProject(project.id, tenantId)
      fetched.isRight shouldBe true
      fetched.toOption.get.status shouldBe "DELETED"
      fetched.toOption.get.deletedAt shouldBe defined
    }

    "transition to PENDING_DELETION when project has nodes" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Node Project")
        .toOption
        .get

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
      result.isRight shouldBe true
      result.toOption.get.outcome shouldBe DeleteOutcome.PendingDeletion
      result.toOption.get.drainingNodeCount shouldBe 1

      // Verify project status
      val fetched = service.getProject(project.id, tenantId)
      fetched.isRight shouldBe true
      fetched.toOption.get.status shouldBe "PENDING_DELETION"
      fetched.toOption.get.deletionRequestedAt shouldBe defined

      // Verify node is DRAINING
      val nodeStatus = DB.readOnly { implicit session =>
        sql"""SELECT status FROM node_registrations
              WHERE project_id = ${project.id.toString}::uuid AND enrollment_scope = 'PROJECT'"""
          .map(_.string("status"))
          .list
          .apply()
      }
      nodeStatus should contain only "DRAINING"
    }

    "suspend active tokens when deleting" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Token Project")
        .toOption
        .get

      // Create an active enrollment token
      DB.autoCommit { implicit session =>
        val tokenSecretHash = UUID.randomUUID().toString.getBytes.padTo(32, 0.toByte)
        TestDataFactory.createEnrollmentToken(
          project.id,
          accountId,
          secretHash = tokenSecretHash
        )
      }

      // No nodes → immediate soft-delete, but tokens should still be suspended
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val tokenStatuses = DB.readOnly { implicit session =>
        sql"""SELECT status FROM enrollment_tokens
              WHERE project_id = ${project.id.toString}::uuid"""
          .map(_.string("status"))
          .list
          .apply()
      }
      tokenStatuses should contain only "SUSPENDED"
    }

    "be idempotent for PENDING_DELETION project" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Idempotent Delete")
        .toOption
        .get

      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }

      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = true)
      val result = service.deleteProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = true
      )
      result.isRight shouldBe true
      result.toOption.get.outcome shouldBe DeleteOutcome.AlreadyPending
    }

    "reject delete on already DELETED project" in {
      val (accountId, tenantId) = setupTenant()

      val project =
        service.createProject(accountId, tenantId, "Already Gone").toOption.get
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val result = service.deleteProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already deleted")
    }

    "fail for non-owner without ManageAnyProject" in {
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

    "only drain project-scoped nodes, not tenant-scoped" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Mixed Scope")
        .toOption
        .get

      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "TENANT"
        )
      }

      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = true)

      val statuses = DB.readOnly { implicit session =>
        sql"""SELECT enrollment_scope, status FROM node_registrations
              WHERE project_id = ${project.id.toString}::uuid"""
          .map(rs => (rs.string("enrollment_scope"), rs.string("status")))
          .list
          .apply()
      }
      val projectNode = statuses.find(_._1 == "PROJECT")
      val tenantNode = statuses.find(_._1 == "TENANT")
      projectNode.get._2 shouldBe "DRAINING"
      tenantNode.get._2 shouldBe "ACTIVE"
    }

    "succeed for Admin/Owner with ManageAnyProject" in {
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
      result.isRight shouldBe true
    }

    "create audit entry for soft-delete" in {
      val (accountId, tenantId) = setupTenant()

      val project =
        service.createProject(accountId, tenantId, "Audit Delete").toOption.get
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val auditAction = DB.readOnly { implicit session =>
        sql"""SELECT action FROM audit_entries
              WHERE resource_id = ${project.id.toString}::uuid
                AND action = 'PROJECT_SOFT_DELETED'"""
          .map(_.string("action"))
          .single
          .apply()
      }
      auditAction shouldBe Some("PROJECT_SOFT_DELETED")
    }
  }

  "ProjectService.cancelDeletion" should {

    "restore PENDING_DELETION project to ACTIVE" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Cancel Me")
        .toOption
        .get

      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }

      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = true)
      val result = service.cancelDeletion(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = true
      )
      result.isRight shouldBe true
      result.toOption.get.status shouldBe "ACTIVE"
      result.toOption.get.deletionRequestedAt shouldBe None

      // Verify node is back to ACTIVE
      val nodeStatus = DB.readOnly { implicit session =>
        sql"""SELECT status FROM node_registrations
              WHERE project_id = ${project.id.toString}::uuid AND enrollment_scope = 'PROJECT'"""
          .map(_.string("status"))
          .list
          .apply()
      }
      nodeStatus should contain only "ACTIVE"
    }

    "reactivate suspended tokens on cancellation" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Token Cancel")
        .toOption
        .get

      DB.autoCommit { implicit session =>
        val tokenSecretHash = UUID.randomUUID().toString.getBytes.padTo(32, 0.toByte)
        TestDataFactory.createEnrollmentToken(
          project.id,
          accountId,
          secretHash = tokenSecretHash
        )
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }

      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = true)

      // Verify the explicitly created ACTIVE token is now SUSPENDED
      val beforeCancel = DB.readOnly { implicit session =>
        sql"""SELECT status FROM enrollment_tokens
              WHERE project_id = ${project.id.toString}::uuid AND status = 'SUSPENDED'"""
          .map(_.string("status"))
          .list
          .apply()
      }
      beforeCancel should not be empty

      service.cancelDeletion(accountId, project.id, tenantId, hasManageAnyProject = true)

      // After cancellation, suspended tokens should be reactivated
      val afterCancel = DB.readOnly { implicit session =>
        sql"""SELECT status FROM enrollment_tokens
              WHERE project_id = ${project.id.toString}::uuid AND status = 'SUSPENDED'"""
          .map(_.string("status"))
          .list
          .apply()
      }
      afterCancel shouldBe empty
    }

    "reject cancellation for non-PENDING_DELETION project" in {
      val (accountId, tenantId) = setupTenant()

      val project =
        service.createProject(accountId, tenantId, "Not Pending").toOption.get
      val result = service.cancelDeletion(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = true
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not pending deletion")
    }

    "reject cancellation for non-owner without ManageAnyProject" in {
      val ownerId = UUID.randomUUID()
      val memberId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(ownerId)
        TestDataFactory.createAccount(memberId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(ownerId, "No Cancel Org")
        TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
        tenant.id
      }

      val project = service
        .createProject(ownerId, tenantId, "No Cancel Project")
        .toOption
        .get

      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }

      service.deleteProject(ownerId, project.id, tenantId, hasManageAnyProject = true)

      val result = service.cancelDeletion(
        memberId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("project owner")
    }

    "create audit entry for cancellation" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Audit Cancel")
        .toOption
        .get

      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }

      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = true)
      service.cancelDeletion(accountId, project.id, tenantId, hasManageAnyProject = true)

      val auditAction = DB.readOnly { implicit session =>
        sql"""SELECT action FROM audit_entries
              WHERE resource_id = ${project.id.toString}::uuid
                AND action = 'PROJECT_DELETION_CANCELLED'"""
          .map(_.string("action"))
          .single
          .apply()
      }
      auditAction shouldBe Some("PROJECT_DELETION_CANCELLED")
    }
  }

  "ProjectService.restoreProject" should {

    "restore DELETED project to ACTIVE" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Restore Me")
        .toOption
        .get
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val result = service.restoreProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.status shouldBe "ACTIVE"
      result.toOption.get.deletedAt shouldBe None
      result.toOption.get.deletionRequestedAt shouldBe None
    }

    "reject restore when name conflicts with existing project" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Conflict Name")
        .toOption
        .get
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      // Create a new project with the same name
      service.createProject(accountId, tenantId, "Conflict Name")

      val result = service.restoreProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "reject restore of non-DELETED project" in {
      val (accountId, tenantId) = setupTenant()

      val project =
        service.createProject(accountId, tenantId, "Still Active").toOption.get
      val result = service.restoreProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("Only deleted projects")
    }

    "reject restore for non-owner without ManageAnyProject" in {
      val ownerId = UUID.randomUUID()
      val memberId = UUID.randomUUID()
      val tenantId = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(ownerId)
        TestDataFactory.createAccount(memberId)
        val (tenant, _) =
          TestDataFactory.createTenantWithOwner(ownerId, "No Restore Org")
        TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
        tenant.id
      }

      val project = service
        .createProject(ownerId, tenantId, "No Restore Project")
        .toOption
        .get
      service.deleteProject(ownerId, project.id, tenantId, hasManageAnyProject = true)

      val result = service.restoreProject(
        memberId,
        project.id,
        tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("project owner")
    }

    "create audit entry for restore" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Audit Restore")
        .toOption
        .get
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)
      service.restoreProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val auditAction = DB.readOnly { implicit session =>
        sql"""SELECT action FROM audit_entries
              WHERE resource_id = ${project.id.toString}::uuid
                AND action = 'PROJECT_RESTORED'"""
          .map(_.string("action"))
          .single
          .apply()
      }
      auditAction shouldBe Some("PROJECT_RESTORED")
    }
  }

  "ProjectService.listProjects" should {

    "return non-deleted projects by default" in {
      val (accountId, tenantId) = setupTenant()

      service.createProject(accountId, tenantId, "Project 1")
      service.createProject(accountId, tenantId, "Project 2")
      val project3 = service.createProject(accountId, tenantId, "Project 3").toOption.get
      service.deleteProject(accountId, project3.id, tenantId, hasManageAnyProject = false)

      val result = service.listProjects(tenantId)
      result.length shouldBe 2
      result.map(_.name) should contain allOf ("Project 1", "Project 2")
    }

    "return all projects with includeDeleted" in {
      val (accountId, tenantId) = setupTenant()

      service.createProject(accountId, tenantId, "Active")
      val deleted = service.createProject(accountId, tenantId, "Deleted").toOption.get
      service.deleteProject(accountId, deleted.id, tenantId, hasManageAnyProject = false)

      val result = service.listProjects(tenantId, includeDeleted = true)
      result.length shouldBe 2
    }

    "return empty list for tenant with no projects" in {
      val (_, tenantId) = setupTenant()

      val result = service.listProjects(tenantId)
      result shouldBe empty
    }
  }

  "ProjectService - name reuse after delete" should {

    "allow creating a project with same name as a DELETED project" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Reuse Name")
        .toOption
        .get
      service.deleteProject(accountId, project.id, tenantId, hasManageAnyProject = false)

      val result = service.createProject(accountId, tenantId, "Reuse Name")
      result.isRight shouldBe true
    }

    "allow creating a project with same name as a PENDING_DELETION project" in {
      val (accountId, tenantId) = setupTenant()

      val project = service
        .createProject(accountId, tenantId, "Pending Name")
        .toOption
        .get

      // Create a node so delete goes to PENDING_DELETION
      DB.autoCommit { implicit session =>
        TestDataFactory.createEnrolledNode(
          tenantId,
          projectId = Some(project.id),
          scope = "PROJECT"
        )
      }

      val deleteResult = service.deleteProject(
        accountId,
        project.id,
        tenantId,
        hasManageAnyProject = true
      )
      deleteResult.toOption.get.outcome shouldBe DeleteOutcome.PendingDeletion

      val result = service.createProject(accountId, tenantId, "Pending Name")
      result.isRight shouldBe true
    }
  }

  // --- Helpers ---

  private def setupTenant(): (UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val tenantId = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, s"Project Test Org $suffix")
      tenant.id
    }
    (accountId, tenantId)
