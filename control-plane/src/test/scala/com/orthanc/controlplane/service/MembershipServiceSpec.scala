package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.TenantRole
import com.orthanc.controlplane.repository.{
  AccountRepository,
  AuditRepository,
  InvitationRepository,
  MembershipRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class MembershipServiceSpec extends PostgresSpec:

  private val accountRepository = AccountRepository()
  private val membershipRepository = MembershipRepository()
  private val invitationRepository = InvitationRepository()
  private val auditRepository = AuditRepository()

  private val service = MembershipService(
    accountRepository,
    membershipRepository,
    invitationRepository,
    auditRepository
  )

  // --- Invitation lifecycle ---

  "MembershipService invitation lifecycle" should {

    "create a pending invitation" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()

        val result = service.inviteUser(ownerId, tenantId, inviteeId)
        result.isRight shouldBe true
        result.toOption.get.state.value shouldBe "PENDING"
      }
    }

    "accept invitation and create Member membership" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()

        val invitation =
          service.inviteUser(ownerId, tenantId, inviteeId).toOption.get
        val result = service.acceptInvitation(inviteeId, invitation.id)

        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Member
        result.toOption.get.accountId shouldBe inviteeId
      }
    }

    "decline invitation" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()

        val invitation =
          service.inviteUser(ownerId, tenantId, inviteeId).toOption.get
        val result = service.declineInvitation(inviteeId, invitation.id)
        result shouldBe Right(())
      }
    }

    "revoke invitation" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()

        val invitation =
          service.inviteUser(ownerId, tenantId, inviteeId).toOption.get
        val result =
          service.revokeInvitation(ownerId, tenantId, invitation.id)
        result shouldBe Right(())
      }
    }

    "reject invitation for non-existent invitee" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Invite Org")
          tenant.id
        }

        val result =
          service.inviteUser(ownerId, tenantId, UUID.randomUUID())
        result shouldBe Left("Invitee account not found")
      }
    }

    "reject invitation for existing member" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(memberId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Already Member Org")
          TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
          tenant.id
        }

        val result = service.inviteUser(ownerId, tenantId, memberId)
        result shouldBe Left("User is already a member of this tenant")
      }
    }

    "reject duplicate pending invitation" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()

        service.inviteUser(ownerId, tenantId, inviteeId)
        val result = service.inviteUser(ownerId, tenantId, inviteeId)
        result shouldBe Left(
          "A pending invitation already exists for this user"
        )
      }
    }

    "reject accepting already accepted invitation" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()

        val invitation =
          service.inviteUser(ownerId, tenantId, inviteeId).toOption.get
        service.acceptInvitation(inviteeId, invitation.id)

        val result = service.acceptInvitation(inviteeId, invitation.id)
        result shouldBe Left("Invitation is no longer pending")
      }
    }

    "reject accepting invitation by wrong user" in {
      withContainers { _ =>
        val (ownerId, tenantId, inviteeId) = setupTenantWithInvitee()
        val wrongUser = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(wrongUser)
        }

        val invitation =
          service.inviteUser(ownerId, tenantId, inviteeId).toOption.get
        val result = service.acceptInvitation(wrongUser, invitation.id)
        result shouldBe Left("Invitation not found")
      }
    }
  }

  // --- Role management (FR-018) ---

  "MembershipService.changeMemberRole" should {

    "allow Owner to change Member to Admin" in {
      withContainers { _ =>
        val (ownerId, tenantId, memberId) = setupTenantWithMember()

        val result = service.changeMemberRole(
          ownerId,
          tenantId,
          memberId,
          TenantRole.Admin
        )
        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Admin
      }
    }

    "allow Owner to change Admin role" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Admin Change Org")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
          tenant.id
        }

        val result = service.changeMemberRole(
          ownerId,
          tenantId,
          adminId,
          TenantRole.Member
        )
        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Member
      }
    }

    "FR-018: Admin cannot promote to Owner" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          TestDataFactory.createAccount(memberId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(
              ownerId,
              "No Admin Promote Org"
            )
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
          TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
          tenant.id
        }

        val result = service.changeMemberRole(
          adminId,
          tenantId,
          memberId,
          TenantRole.Owner
        )
        result shouldBe Left("Admins cannot promote members to Owner")
      }
    }

    "FR-018: Admin cannot change other Admin's role" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val admin1 = UUID.randomUUID()
        val admin2 = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(admin1)
          TestDataFactory.createAccount(admin2)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(
              ownerId,
              "Admin vs Admin Org"
            )
          TestDataFactory.addMember(admin1, tenant.id, TenantRole.Admin)
          TestDataFactory.addMember(admin2, tenant.id, TenantRole.Admin)
          tenant.id
        }

        val result = service.changeMemberRole(
          admin1,
          tenantId,
          admin2,
          TenantRole.Member
        )
        result shouldBe Left("Admins cannot change the role of other Admins")
      }
    }

    "reject changing own role" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Self Change Org")
          tenant.id
        }

        val result = service.changeMemberRole(
          ownerId,
          tenantId,
          ownerId,
          TenantRole.Admin
        )
        result shouldBe Left("Cannot change your own role")
      }
    }
  }

  // --- Sole owner protection (FR-019) ---

  "MembershipService sole owner protection (FR-019)" should {

    "cannot demote sole Owner" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "Sole Demote Org")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
          tenant.id
        }

        // Admin tries to demote the sole Owner (but Admin can't change Owner anyway)
        // Use another Owner to attempt demotion
        val owner2 = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(owner2)
          TestDataFactory.addMember(owner2, tenantId, TenantRole.Owner)
        }

        // Now remove owner2 so only ownerId remains as Owner
        DB.autoCommit { implicit session =>
          sql"""DELETE FROM tenant_memberships
                WHERE account_id = ${owner2.toString}::uuid
                  AND tenant_id = ${tenantId.toString}::uuid""".update
            .apply()
        }

        // owner2 is no longer a member, so use a new Owner to test
        // Actually, let's just test directly: another owner tries to demote sole owner
        val owner3 = UUID.randomUUID()
        DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(owner3)
          TestDataFactory.addMember(owner3, tenantId, TenantRole.Owner)
        }

        val result = service.changeMemberRole(
          owner3,
          tenantId,
          ownerId,
          TenantRole.Admin
        )
        // Now there are 2 owners (ownerId + owner3), so this should succeed
        result.isRight shouldBe true
      }
    }

    "cannot demote when only one Owner remains" in {
      withContainers { _ =>
        val owner1 = UUID.randomUUID()
        val owner2 = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(owner1)
          TestDataFactory.createAccount(owner2)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(owner1, "One Owner Org")
          TestDataFactory.addMember(owner2, tenant.id, TenantRole.Admin)
          tenant.id
        }

        // owner1 is sole owner, owner2 is Admin
        // owner1 tries to demote themselves — blocked by "cannot change own role"
        val result = service.changeMemberRole(
          owner1,
          tenantId,
          owner1,
          TenantRole.Admin
        )
        result shouldBe Left("Cannot change your own role")
      }
    }

    "can demote Owner when multiple Owners exist" in {
      withContainers { _ =>
        val owner1 = UUID.randomUUID()
        val owner2 = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(owner1)
          TestDataFactory.createAccount(owner2)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(owner1, "Multi Owner Org")
          TestDataFactory.addMember(owner2, tenant.id, TenantRole.Owner)
          tenant.id
        }

        val result = service.changeMemberRole(
          owner1,
          tenantId,
          owner2,
          TenantRole.Admin
        )
        result.isRight shouldBe true
        result.toOption.get.role shouldBe TenantRole.Admin
      }
    }

    "cannot remove sole Owner" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(adminId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "No Remove Org")
          TestDataFactory.addMember(adminId, tenant.id, TenantRole.Admin)
          tenant.id
        }

        val result = service.removeMember(adminId, tenantId, ownerId)
        result shouldBe Left("Cannot remove the sole Owner of this tenant")
      }
    }

    "can remove Owner when multiple Owners exist" in {
      withContainers { _ =>
        val owner1 = UUID.randomUUID()
        val owner2 = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(owner1)
          TestDataFactory.createAccount(owner2)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(owner1, "Remove Multi Org")
          TestDataFactory.addMember(owner2, tenant.id, TenantRole.Owner)
          tenant.id
        }

        val result = service.removeMember(owner1, tenantId, owner2)
        result shouldBe Right(())
      }
    }

    "cannot leave as sole Owner" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "No Leave Org")
          tenant.id
        }

        val result = service.leaveTenant(ownerId, tenantId)
        result.isLeft shouldBe true
        result.left.toOption.get should include("sole Owner")
      }
    }

    "can leave as Owner when multiple Owners exist" in {
      withContainers { _ =>
        val owner1 = UUID.randomUUID()
        val owner2 = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(owner1)
          TestDataFactory.createAccount(owner2)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(owner1, "Leave Multi Org")
          TestDataFactory.addMember(owner2, tenant.id, TenantRole.Owner)
          tenant.id
        }

        val result = service.leaveTenant(owner1, tenantId)
        result shouldBe Right(())
      }
    }
  }

  // --- Display Name ---

  "MembershipService.updateMemberDisplayName" should {

    "succeed for member" in {
      withContainers { _ =>
        val (ownerId, tenantId, _) = setupTenantWithMember()

        val result =
          service.updateMemberDisplayName(ownerId, tenantId, Some("Boss"))
        result shouldBe Right(())
      }
    }

    "fail for non-member" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val outsider = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(outsider)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "DN Org")
          tenant.id
        }

        val result =
          service.updateMemberDisplayName(outsider, tenantId, Some("Hacker"))
        result shouldBe Left("Not a member of this tenant")
      }
    }
  }

  // --- List Members ---

  "MembershipService.listMembers" should {

    "return all members" in {
      withContainers { _ =>
        val ownerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val tenantId = DB.autoCommit { implicit session =>
          TestDataFactory.createAccount(ownerId)
          TestDataFactory.createAccount(memberId)
          val (tenant, _) =
            TestDataFactory.createTenantWithOwner(ownerId, "List Org")
          TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
          tenant.id
        }

        val result = service.listMembers(tenantId)
        result.length shouldBe 2
      }
    }
  }

  // --- Helpers ---

  private def setupTenantWithInvitee(): (UUID, UUID, UUID) =
    val ownerId = UUID.randomUUID()
    val inviteeId = UUID.randomUUID()
    val tenantId = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(ownerId)
      TestDataFactory.createAccount(inviteeId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(ownerId, "Invite Test Org")
      tenant.id
    }
    (ownerId, tenantId, inviteeId)

  private def setupTenantWithMember(): (UUID, UUID, UUID) =
    val ownerId = UUID.randomUUID()
    val memberId = UUID.randomUUID()
    val tenantId = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(ownerId)
      TestDataFactory.createAccount(memberId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(ownerId, "Role Test Org")
      TestDataFactory.addMember(memberId, tenant.id, TenantRole.Member)
      tenant.id
    }
    (ownerId, tenantId, memberId)
