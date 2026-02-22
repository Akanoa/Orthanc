package com.orthanc.controlplane.service

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class PermissionCatalogSpec extends AnyWordSpec with Matchers:

  "PermissionCatalog" should {

    "contain exactly 28 permissions" in {
      PermissionCatalog.all.size shouldBe 28
    }

    "have no duplicate IDs" in {
      val ids = PermissionCatalog.all.map(_.id)
      ids.distinct.size shouldBe ids.size
    }

    "have allIds set matching all entries" in {
      PermissionCatalog.allIds shouldBe PermissionCatalog.all.map(_.id).toSet
    }

    "cover all six categories" in {
      val categories = PermissionCatalog.all.map(_.category).toSet
      categories should contain allOf ("channel", "git", "file_io", "operational", "spawn", "authority")
    }

    "have at least one entry per category" in {
      val byCat = PermissionCatalog.all.groupBy(_.category)
      byCat.foreach { (cat, perms) =>
        withClue(s"Category '$cat' should have at least 1 entry:") {
          perms.size should be >= 1
        }
      }
    }

    "have non-empty labels and descriptions for all entries" in {
      PermissionCatalog.all.foreach { p =>
        withClue(s"Permission '${p.id}':") {
          p.label should not be empty
          p.description should not be empty
        }
      }
    }

    "define default permissions for all 5 seeded roles" in {
      PermissionCatalog.defaultPermissionsForRole.keys should contain allOf (
        "Analyst", "Architect", "Designer", "Merge Master", "Developer"
      )
    }

    "have all seed role default permission IDs present in the catalog" in {
      PermissionCatalog.defaultPermissionsForRole.foreach { (role, permIds) =>
        permIds.foreach { pid =>
          withClue(s"Role '$role' references permission '$pid':") {
            PermissionCatalog.allIds should contain(pid)
          }
        }
      }
    }

    "assign at least one permission to each seeded role" in {
      PermissionCatalog.defaultPermissionsForRole.foreach { (role, permIds) =>
        withClue(s"Role '$role':") {
          permIds should not be empty
        }
      }
    }

    "assign 7 permissions to Analyst" in {
      PermissionCatalog.defaultPermissionsForRole("Analyst").size shouldBe 7
    }

    "assign 10 permissions to Architect" in {
      PermissionCatalog.defaultPermissionsForRole("Architect").size shouldBe 10
    }

    "assign 4 permissions to Designer" in {
      PermissionCatalog.defaultPermissionsForRole("Designer").size shouldBe 4
    }

    "assign 8 permissions to Merge Master" in {
      PermissionCatalog.defaultPermissionsForRole("Merge Master").size shouldBe 8
    }

    "assign 5 permissions to Developer" in {
      PermissionCatalog.defaultPermissionsForRole("Developer").size shouldBe 5
    }
  }
