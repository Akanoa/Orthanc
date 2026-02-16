package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.AuditRepository
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class EnrollmentScopeServiceSpec extends PostgresSpec:

  override protected def createEnrollmentBaseTables: Boolean = true

  private val auditRepository = AuditRepository()
  private val service = EnrollmentScopeService(auditRepository)

  "EnrollmentScopeService.createTenantScopedToken" should {

    "create a tenant-scoped enrollment token" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        val result =
          service.createTenantScopedToken(accountId, tenantId, Some("Label"))
        result.isRight shouldBe true

        // Verify token in DB
        val tokenCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM enrollment_tokens
                WHERE tenant_id = ${tenantId.toString}::uuid
                  AND enrollment_scope = 'TENANT'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        tokenCount shouldBe 1L
      }
    }

    "create audit entry" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()

        service.createTenantScopedToken(accountId, tenantId)

        val auditCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM audit_entries
                WHERE actor_id = ${accountId.toString}::uuid
                  AND action = 'ENROLLMENT_TOKEN_CREATED'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        auditCount shouldBe 1L
      }
    }
  }

  "EnrollmentScopeService.createProjectScopedToken" should {

    "create a project-scoped enrollment token" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()
        val projectId = DB.autoCommit { implicit session =>
          TestDataFactory.createProject(tenantId, accountId, "Token Project").id
        }

        val result = service.createProjectScopedToken(
          accountId,
          projectId,
          tenantId,
          Some("Project Token")
        )
        result.isRight shouldBe true

        val tokenCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM enrollment_tokens
                WHERE project_id = ${projectId.toString}::uuid
                  AND enrollment_scope = 'PROJECT'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        tokenCount shouldBe 1L
      }
    }
  }

  "EnrollmentScopeService.narrowNodeScope" should {

    "narrow TENANT to PROJECT scope" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()
        val projectId = DB.autoCommit { implicit session =>
          TestDataFactory
            .createProject(tenantId, accountId, "Narrow Project")
            .id
        }

        val nodeId = DB.autoCommit { implicit session =>
          TestDataFactory.createEnrolledNode(tenantId, scope = "TENANT")
        }

        val result =
          service.narrowNodeScope(accountId, nodeId, projectId, tenantId)
        result shouldBe Right(())

        // Verify scope changed
        val newScope = DB.readOnly { implicit session =>
          sql"""SELECT enrollment_scope FROM node_registrations
                WHERE id = ${nodeId.toString}::uuid"""
            .map(_.string("enrollment_scope"))
            .single
            .apply()
        }
        newScope shouldBe Some("PROJECT")
      }
    }

    "reject narrowing already PROJECT-scoped node" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()
        val projectId = DB.autoCommit { implicit session =>
          TestDataFactory
            .createProject(tenantId, accountId, "Already Narrow")
            .id
        }

        val nodeId = DB.autoCommit { implicit session =>
          TestDataFactory.createEnrolledNode(
            tenantId,
            projectId = Some(projectId),
            scope = "PROJECT"
          )
        }

        val result =
          service.narrowNodeScope(accountId, nodeId, projectId, tenantId)
        result shouldBe Left("Node is already project-scoped")
      }
    }

    "fail for non-existent node" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()
        val projectId = DB.autoCommit { implicit session =>
          TestDataFactory.createProject(tenantId, accountId, "Ghost Node").id
        }

        val result = service.narrowNodeScope(
          accountId,
          UUID.randomUUID(),
          projectId,
          tenantId
        )
        result shouldBe Left("Node not found")
      }
    }

    "create audit entry on scope narrowing" in {
      withContainers { _ =>
        val (accountId, tenantId) = setupTenant()
        val projectId = DB.autoCommit { implicit session =>
          TestDataFactory.createProject(tenantId, accountId, "Audit Narrow").id
        }

        val nodeId = DB.autoCommit { implicit session =>
          TestDataFactory.createEnrolledNode(tenantId, scope = "TENANT")
        }

        service.narrowNodeScope(accountId, nodeId, projectId, tenantId)

        val auditCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM audit_entries
                WHERE actor_id = ${accountId.toString}::uuid
                  AND action = 'NODE_SCOPE_NARROWED'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        auditCount shouldBe 1L
      }
    }
  }

  // --- Helpers ---

  private def setupTenant(): (UUID, UUID) =
    val accountId = UUID.randomUUID()
    val tenantId = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(
          accountId,
          "Enrollment Test Org"
        )
      tenant.id
    }
    (accountId, tenantId)
