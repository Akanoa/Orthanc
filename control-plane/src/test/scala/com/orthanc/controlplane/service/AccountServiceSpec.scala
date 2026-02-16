package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.TenantRole
import com.orthanc.controlplane.repository.{
  AccountRepository,
  AuditRepository,
  CredentialRepository,
  MembershipRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class AccountServiceSpec extends PostgresSpec:

  private val accountRepository = AccountRepository()
  private val credentialRepository = CredentialRepository()
  private val membershipRepository = MembershipRepository()
  private val auditRepository = AuditRepository()

  private val service = AccountService(
    accountRepository,
    credentialRepository,
    membershipRepository,
    auditRepository
  )

  "AccountService.getAccount" should {

    "return account when it exists" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
        }

        val result = service.getAccount(accountId)
        result.isRight shouldBe true
        result.toOption.get.id shouldBe accountId
      }
    }

    "return Left for missing account" in {
      withContainers { _ =>
        val result = service.getAccount(UUID.randomUUID())
        result shouldBe Left("Account not found")
      }
    }
  }

  "AccountService.deactivateAccount" should {

    "succeed when not sole owner of any tenant" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
        }

        val result = service.deactivateAccount(accountId)
        result.isRight shouldBe true
        result.toOption.get.isActive shouldBe false
      }
    }

    "succeed when owner of tenant with multiple owners" in {
      withContainers { _ =>
        val ownerId1 = UUID.randomUUID()
        val ownerId2 = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId1)
          TestDataFactory.createAccount(ownerId2)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId1, "Multi-Owner")
          TestDataFactory.addMember(ownerId2, tenant.id, TenantRole.Owner)
        }

        val result = service.deactivateAccount(ownerId1)
        result.isRight shouldBe true
      }
    }

    "fail when sole owner of a tenant" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createTenantWithOwner(ownerId, "Sole Owner Tenant")
        }

        val result = service.deactivateAccount(ownerId)
        result.isLeft shouldBe true
        result.left.toOption.get should include("sole owner")
      }
    }

    "fail if already deactivated" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId, isActive = false)
        }

        val result = service.deactivateAccount(accountId)
        result shouldBe Left("Account is already deactivated")
      }
    }

    "fail for non-existent account" in {
      withContainers { _ =>
        val result = service.deactivateAccount(UUID.randomUUID())
        result shouldBe Left("Account not found")
      }
    }

    "create audit entry on deactivation" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
        }

        service.deactivateAccount(accountId)

        val auditCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM audit_entries
                WHERE actor_id = ${accountId.toString}::uuid
                  AND action = 'ACCOUNT_DEACTIVATED'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        auditCount shouldBe 1L
      }
    }
  }

  "AccountService.reactivateAccount" should {

    "succeed for deactivated account" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId, isActive = false)
        }

        val result = service.reactivateAccount(accountId)
        result.isRight shouldBe true
        result.toOption.get.isActive shouldBe true
      }
    }

    "fail if already active" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
        }

        val result = service.reactivateAccount(accountId)
        result shouldBe Left("Account is already active")
      }
    }

    "fail for non-existent account" in {
      withContainers { _ =>
        val result = service.reactivateAccount(UUID.randomUUID())
        result shouldBe Left("Account not found")
      }
    }
  }

  "AccountService.updateCredentialNickname" should {

    "succeed for own credential" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        val credId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
          TestDataFactory.createCredential(accountId, credId)
        }

        val result =
          service.updateCredentialNickname(accountId, credId, Some("My Key"))
        result shouldBe Right(())
      }
    }

    "fail for credential belonging to another account" in {
      withContainers { _ =>
        val account1 = UUID.randomUUID()
        val account2 = UUID.randomUUID()
        val credId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(account1)
          TestDataFactory.createAccount(account2)
          TestDataFactory.createCredential(account1, credId)
        }

        val result =
          service.updateCredentialNickname(account2, credId, Some("Stolen"))
        result shouldBe Left("Credential not found")
      }
    }

    "fail for non-existent credential" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
        }

        val result = service.updateCredentialNickname(
          accountId,
          UUID.randomUUID(),
          Some("Ghost")
        )
        result shouldBe Left("Credential not found")
      }
    }
  }

  "AccountService.deleteCredential" should {

    "succeed when multiple credentials exist" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        val credId1 = UUID.randomUUID()
        val credId2 = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
          TestDataFactory.createCredential(accountId, credId1)
          TestDataFactory.createCredential(accountId, credId2)
        }

        val result = service.deleteCredential(accountId, credId1)
        result shouldBe Right(())
      }
    }

    "fail when it is the last credential" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        val credId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
          TestDataFactory.createCredential(accountId, credId)
        }

        val result = service.deleteCredential(accountId, credId)
        result shouldBe Left("Cannot delete the last credential")
      }
    }

    "fail for credential belonging to another account" in {
      withContainers { _ =>
        val account1 = UUID.randomUUID()
        val account2 = UUID.randomUUID()
        val credId = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(account1)
          TestDataFactory.createAccount(account2)
          TestDataFactory.createCredential(account1, credId)
        }

        val result = service.deleteCredential(account2, credId)
        result shouldBe Left("Credential not found")
      }
    }

    "create audit entry on deletion" in {
      withContainers { _ =>
        val accountId = UUID.randomUUID()
        val credId1 = UUID.randomUUID()
        val credId2 = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(accountId)
          TestDataFactory.createCredential(accountId, credId1)
          TestDataFactory.createCredential(accountId, credId2)
        }

        service.deleteCredential(accountId, credId1)

        val auditCount = DB.readOnly { implicit session =>
          sql"""SELECT COUNT(*) AS cnt FROM audit_entries
                WHERE actor_id = ${accountId.toString}::uuid
                  AND action = 'CREDENTIAL_REVOKED'"""
            .map(_.long("cnt"))
            .single
            .apply()
            .getOrElse(0L)
        }
        auditCount shouldBe 1L
      }
    }
  }
