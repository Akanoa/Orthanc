package com.orthanc.controlplane.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class TenantRoleSpec extends AnyWordSpec with Matchers:

  "Permission enum" should {
    "have exactly 12 values" in {
      Permission.values.length shouldBe 12
    }
  }

  "TenantRole.Owner" should {
    "have all permissions" in {
      TenantRole.Owner.permissions shouldBe Permission.values.toSet
    }
  }

  "TenantRole.Admin" should {
    "have exactly 10 permissions" in {
      TenantRole.Admin.permissions.size shouldBe 10
    }

    "not have ManageTenant" in {
      TenantRole.Admin.permissions should not contain Permission.ManageTenant
    }

    "not have TransferOwnership" in {
      TenantRole.Admin.permissions should not contain Permission.TransferOwnership
    }

    "have ManageMembers" in {
      TenantRole.Admin.permissions should contain(Permission.ManageMembers)
    }

    "have InviteMembers" in {
      TenantRole.Admin.permissions should contain(Permission.InviteMembers)
    }

    "have ViewAudit" in {
      TenantRole.Admin.permissions should contain(Permission.ViewAudit)
    }
  }

  "TenantRole.Member" should {
    "have exactly 4 permissions" in {
      TenantRole.Member.permissions.size shouldBe 4
    }

    "have CreateProject" in {
      TenantRole.Member.permissions should contain(Permission.CreateProject)
    }

    "have CreateProjectEnrollmentToken" in {
      TenantRole.Member.permissions should contain(
        Permission.CreateProjectEnrollmentToken
      )
    }

    "have ViewProjects" in {
      TenantRole.Member.permissions should contain(Permission.ViewProjects)
    }

    "have ViewNodes" in {
      TenantRole.Member.permissions should contain(Permission.ViewNodes)
    }

    "not have ManageMembers" in {
      TenantRole.Member.permissions should not contain Permission.ManageMembers
    }

    "not have ViewAudit" in {
      TenantRole.Member.permissions should not contain Permission.ViewAudit
    }
  }

  "TenantRole.Viewer" should {
    "have exactly 2 permissions" in {
      TenantRole.Viewer.permissions.size shouldBe 2
    }

    "have ViewProjects" in {
      TenantRole.Viewer.permissions should contain(Permission.ViewProjects)
    }

    "have ViewNodes" in {
      TenantRole.Viewer.permissions should contain(Permission.ViewNodes)
    }

    "not have CreateProject" in {
      TenantRole.Viewer.permissions should not contain Permission.CreateProject
    }
  }

  "TenantRole.hasPermission" should {
    "return true for Owner with ManageTenant" in {
      TenantRole.hasPermission(
        TenantRole.Owner,
        Permission.ManageTenant
      ) shouldBe true
    }

    "return false for Admin with ManageTenant" in {
      TenantRole.hasPermission(
        TenantRole.Admin,
        Permission.ManageTenant
      ) shouldBe false
    }

    "return true for Member with CreateProject" in {
      TenantRole.hasPermission(
        TenantRole.Member,
        Permission.CreateProject
      ) shouldBe true
    }

    "return false for Viewer with CreateProject" in {
      TenantRole.hasPermission(
        TenantRole.Viewer,
        Permission.CreateProject
      ) shouldBe false
    }
  }

  "TenantRole.fromString" should {
    "parse OWNER" in {
      TenantRole.fromString("OWNER") shouldBe Some(TenantRole.Owner)
    }

    "parse admin (case-insensitive)" in {
      TenantRole.fromString("admin") shouldBe Some(TenantRole.Admin)
    }

    "parse Member" in {
      TenantRole.fromString("Member") shouldBe Some(TenantRole.Member)
    }

    "parse VIEWER" in {
      TenantRole.fromString("VIEWER") shouldBe Some(TenantRole.Viewer)
    }

    "return None for invalid role" in {
      TenantRole.fromString("superadmin") shouldBe None
    }

    "return None for empty string" in {
      TenantRole.fromString("") shouldBe None
    }
  }
