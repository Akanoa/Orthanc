package com.orthanc.controlplane.auth

import com.orthanc.controlplane.model.{Permission, TenantRole}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class AuthorizationServiceSpec extends PostgresSpec:

  private val authService = AuthorizationService()

  "AuthorizationService.authorize" should {

    "return Right for member with correct permission" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(accountId)
          TestDataFactory.createTenantWithOwner(accountId, "Auth Tenant")
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'Auth Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result =
          authService.authorize(accountId, tenant, Permission.ManageTenant)
        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Owner
      }
    }

    "return Left for member without required permission" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val viewerId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(viewerId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Perm Tenant")
          TestDataFactory.addMember(viewerId, tenant.id, TenantRole.Viewer)
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'Perm Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result =
          authService.authorize(viewerId, tenant, Permission.ManageTenant)
        result shouldBe Left("Insufficient permissions")
      }
    }

    "return Left for non-member" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val outsiderId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(outsiderId)
          TestDataFactory.createTenantWithOwner(ownerId, "No Access Tenant")
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'No Access Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result =
          authService.authorize(outsiderId, tenant, Permission.ViewProjects)
        result shouldBe Left("Not a member of this tenant")
      }
    }

    "return Right for Admin with Admin-level permission" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Admin Tenant")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'Admin Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result =
          authService.authorize(adminId, tenant, Permission.ManageMembers)
        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Admin
      }
    }

    "return Left for Admin with Owner-only permission" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Admin Perm Tenant")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'Admin Perm Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result =
          authService.authorize(
            adminId,
            tenant,
            Permission.TransferOwnership
          )
        result shouldBe Left("Insufficient permissions")
      }
    }
  }

  "AuthorizationService.requireMembership" should {

    "return Right for any role member" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val viewerId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(viewerId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Membership Tenant")
          TestDataFactory.addMember(viewerId, tenant.id, TenantRole.Viewer)
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'Membership Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result = authService.requireMembership(viewerId, tenant)
        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Viewer
      }
    }

    "return Left for non-member" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val outsiderId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(outsiderId)
          TestDataFactory.createTenantWithOwner(ownerId, "No Member Tenant")
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'No Member Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result = authService.requireMembership(outsiderId, tenant)
        result shouldBe Left("Not a member of this tenant")
      }
    }

    "return membership info with displayName" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        DB.localTx { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(memberId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "DN Tenant")
          TestDataFactory.addMember(
            memberId,
            tenant.id,
            TenantRole.Member,
            displayName = Some("Alice")
          )
        }

        val tenant = DB.readOnly { implicit session =>
          sql"SELECT id FROM tenants WHERE name = 'DN Tenant'"
            .map(rs => UUID.fromString(rs.string("id")))
            .single
            .apply()
            .get
        }

        val result = authService.requireMembership(memberId, tenant)
        result.isRight shouldBe true
        result.toOption.get.displayName shouldBe Some("Alice")
      }
    }
  }
