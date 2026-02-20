package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{
  AuditRepository,
  ProjectRepositoryRepository
}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.{Base64, UUID}

class ProjectRepositoryServiceSpec extends PostgresSpec:

  private val projectRepositoryRepository = ProjectRepositoryRepository()
  private val projectRepository = com.orthanc.controlplane.repository.ProjectRepository()
  private val auditRepository = AuditRepository()

  // Deterministic test encryption key (32 bytes = 256 bits)
  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)

  private val service = ProjectRepositoryService(
    projectRepositoryRepository,
    projectRepository,
    encryptionService,
    auditRepository
  )

  "ProjectRepositoryService.addRepository" should {

    "add an HTTPS repository" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("deploy-token"), Some("glpat-xxxxxx"), None, None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val repo = result.toOption.get
      repo.label shouldBe "main"
      repo.repository_url shouldBe "https://gitlab.com/org/repo.git"
      repo.credential_type shouldBe "HTTPS"
      repo.username shouldBe Some("deploy-token")
      repo.ssh_key_fingerprint shouldBe None
    }

    "add an SSH repository" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "config", "git@gitlab.com:org/config.git", "SSH",
        None, None, Some("-----BEGIN OPENSSH PRIVATE KEY-----\ntest\n-----END OPENSSH PRIVATE KEY-----"), None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val repo = result.toOption.get
      repo.credential_type shouldBe "SSH"
      repo.username shouldBe None
      repo.ssh_key_fingerprint shouldBe defined
      repo.ssh_key_fingerprint.get should startWith("SHA256:")
    }

    "reject duplicate label" in {
      val (accountId, tenantId, projectId) = setupProject()

      service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )
      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/other.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "reject invalid URL (http://)" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "http://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("HTTPS URL")
    }

    "reject invalid URL (file://)" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "file:///etc/passwd", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
    }

    "accept HTTPS URL" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://github.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
    }

    "accept SSH URL (git@)" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "git@github.com:org/repo.git", "SSH",
        None, None, Some("-----BEGIN OPENSSH PRIVATE KEY-----\ntest\n-----END OPENSSH PRIVATE KEY-----"), None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
    }

    "reject missing HTTPS credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        None, None, None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("required")
    }

    "reject missing SSH private key" in {
      val (accountId, tenantId, projectId) = setupProject()

      val result = service.addRepository(
        accountId, projectId, tenantId,
        "main", "git@gitlab.com:org/repo.git", "SSH",
        None, None, None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("required")
    }

    "reject non-owner without ManageAnyProject" in {
      val ownerId = UUID.randomUUID()
      val memberId = UUID.randomUUID()
      val (tenantId, projectId) = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(ownerId)
        TestDataFactory.createAccount(memberId)
        val suffix = UUID.randomUUID().toString.take(8)
        val (tenant, _) = TestDataFactory.createTenantWithOwner(ownerId, s"Repo Test Org $suffix")
        val project = TestDataFactory.createProject(tenant.id, ownerId, s"Repo Proj $suffix")
        (tenant.id, project.id)
      }

      val result = service.addRepository(
        memberId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("owner")
    }

    "allow Admin/Owner with ManageAnyProject" in {
      val ownerId = UUID.randomUUID()
      val adminId = UUID.randomUUID()
      val (tenantId, projectId) = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(ownerId)
        TestDataFactory.createAccount(adminId)
        val suffix = UUID.randomUUID().toString.take(8)
        val (tenant, _) = TestDataFactory.createTenantWithOwner(ownerId, s"Admin Repo Org $suffix")
        val project = TestDataFactory.createProject(tenant.id, ownerId, s"Admin Proj $suffix")
        (tenant.id, project.id)
      }

      val result = service.addRepository(
        adminId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = true
      )
      result.isRight shouldBe true
    }

    "create audit entry" in {
      val (accountId, tenantId, projectId) = setupProject()

      service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%repository_added%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }

    "store credentials encrypted (not plaintext)" in {
      val (accountId, tenantId, projectId) = setupProject()

      service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("deploy-token"), Some("super-secret-token"), None, None,
        hasManageAnyProject = false
      )

      val rawToken = DB.readOnly { implicit session =>
        sql"""SELECT encrypted_token FROM project_repositories
              WHERE project_id = ${projectId.toString}::uuid"""
          .map(_.bytes("encrypted_token"))
          .single
          .apply()
      }
      rawToken shouldBe defined
      // The raw bytes should NOT contain the plaintext token
      val tokenStr = new String(rawToken.get, "UTF-8")
      tokenStr should not include "super-secret-token"
    }
  }

  "ProjectRepositoryService.listRepositories" should {

    "list repositories with masked credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("deploy-token"), Some("secret-token"), None, None,
        hasManageAnyProject = false
      )

      val result = service.listRepositories(projectId, tenantId)
      result.isRight shouldBe true
      val repos = result.toOption.get
      repos should have length 1
      repos.head.username shouldBe Some("deploy-token")
      // Token should NOT be present in the response at all
    }

    "return empty list for project with no repos" in {
      val (_, tenantId, projectId) = setupProject()

      val result = service.listRepositories(projectId, tenantId)
      result.isRight shouldBe true
      result.toOption.get shouldBe empty
    }
  }

  "ProjectRepositoryService.updateRepository" should {

    "update repository credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      val added = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("old-user"), Some("old-token"), None, None,
        hasManageAnyProject = false
      ).toOption.get

      val result = service.updateRepository(
        accountId, projectId, added.id, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("new-user"), Some("new-token"), None, None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.username shouldBe Some("new-user")
    }

    "update label without re-entering HTTPS token preserves credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      val added = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("deploy-user"), Some("secret-token"), None, None,
        hasManageAnyProject = false
      ).toOption.get

      // Update only label and URL — leave token blank
      val result = service.updateRepository(
        accountId, projectId, added.id, tenantId,
        "renamed", "https://gitlab.com/org/new-repo.git", "HTTPS",
        Some("deploy-user"), None, None, None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.label shouldBe "renamed"
      result.toOption.get.username shouldBe Some("deploy-user")

      // Verify the original token is still decryptable
      val creds = service.getDecryptedCredentials(projectId)
      creds should have length 1
      creds.head.token shouldBe Some("secret-token")
    }

    "update label without re-entering SSH key preserves credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      val pemKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nmy-ssh-key\n-----END OPENSSH PRIVATE KEY-----"
      val added = service.addRepository(
        accountId, projectId, tenantId,
        "deploy", "git@gitlab.com:org/repo.git", "SSH",
        None, None, Some(pemKey), Some("my-passphrase"),
        hasManageAnyProject = false
      ).toOption.get

      // Update only label — leave private key and passphrase blank
      val result = service.updateRepository(
        accountId, projectId, added.id, tenantId,
        "renamed-ssh", "git@gitlab.com:org/repo.git", "SSH",
        None, None, None, None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.label shouldBe "renamed-ssh"

      // Verify the original SSH credentials are still decryptable
      val creds = service.getDecryptedCredentials(projectId)
      creds should have length 1
      creds.head.privateKey shouldBe Some(pemKey)
      creds.head.passphrase shouldBe Some("my-passphrase")
    }

    "reject update by non-owner" in {
      val ownerId = UUID.randomUUID()
      val memberId = UUID.randomUUID()
      val (tenantId, projectId) = DB.autoCommit { implicit session =>
        TestDataFactory.createAccount(ownerId)
        TestDataFactory.createAccount(memberId)
        val suffix = UUID.randomUUID().toString.take(8)
        val (tenant, _) = TestDataFactory.createTenantWithOwner(ownerId, s"Update Org $suffix")
        val project = TestDataFactory.createProject(tenant.id, ownerId, s"Update Proj $suffix")
        (tenant.id, project.id)
      }

      val added = service.addRepository(
        ownerId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      ).toOption.get

      val result = service.updateRepository(
        memberId, projectId, added.id, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("hacked"), Some("hacked"), None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("owner")
    }

    "create audit entry for update" in {
      val (accountId, tenantId, projectId) = setupProject()

      val added = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      ).toOption.get

      service.updateRepository(
        accountId, projectId, added.id, tenantId,
        "main", "https://gitlab.com/org/new-repo.git", "HTTPS",
        Some("user"), Some("new-token"), None, None,
        hasManageAnyProject = false
      )

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%repository_updated%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  "ProjectRepositoryService.removeRepository" should {

    "remove a repository" in {
      val (accountId, tenantId, projectId) = setupProject()

      val added = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      ).toOption.get

      val result = service.removeRepository(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true

      val repos = service.listRepositories(projectId, tenantId).toOption.get
      repos shouldBe empty
    }

    "create audit entry for removal" in {
      val (accountId, tenantId, projectId) = setupProject()

      val added = service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      ).toOption.get

      service.removeRepository(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%repository_removed%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  "ProjectRepositoryService.getDecryptedCredentials" should {

    "decrypt HTTPS credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("deploy-token"), Some("glpat-secret123"), None, None,
        hasManageAnyProject = false
      )

      val creds = service.getDecryptedCredentials(projectId)
      creds should have length 1
      creds.head.credentialType shouldBe "HTTPS"
      creds.head.username shouldBe Some("deploy-token")
      creds.head.token shouldBe Some("glpat-secret123")
    }

    "decrypt SSH credentials" in {
      val (accountId, tenantId, projectId) = setupProject()

      val pemKey = "-----BEGIN OPENSSH PRIVATE KEY-----\ntest-key-content\n-----END OPENSSH PRIVATE KEY-----"
      service.addRepository(
        accountId, projectId, tenantId,
        "config", "git@gitlab.com:org/config.git", "SSH",
        None, None, Some(pemKey), Some("my-passphrase"),
        hasManageAnyProject = false
      )

      val creds = service.getDecryptedCredentials(projectId)
      creds should have length 1
      creds.head.credentialType shouldBe "SSH"
      creds.head.privateKey shouldBe Some(pemKey)
      creds.head.passphrase shouldBe Some("my-passphrase")
    }

    "return empty list for non-ACTIVE project" in {
      val (accountId, tenantId, projectId) = setupProject()

      service.addRepository(
        accountId, projectId, tenantId,
        "main", "https://gitlab.com/org/repo.git", "HTTPS",
        Some("user"), Some("token"), None, None,
        hasManageAnyProject = false
      )

      // Soft-delete the project
      DB.autoCommit { implicit session =>
        sql"""UPDATE projects SET status = 'DELETED', deleted_at = now()
              WHERE id = ${projectId.toString}::uuid"""
          .update.apply()
      }

      val creds = service.getDecryptedCredentials(projectId)
      creds shouldBe empty
    }

    "return empty list for project with no repos" in {
      val (_, _, projectId) = setupProject()

      val creds = service.getDecryptedCredentials(projectId)
      creds shouldBe empty
    }
  }

  "ProjectRepositoryService.testConnection" should {

    "return connection error for SSH repo with fake key" in {
      val (accountId, tenantId, projectId) = setupProject()

      val pemKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-for-test\n-----END OPENSSH PRIVATE KEY-----"
      val added = service.addRepository(
        accountId, projectId, tenantId,
        "ssh-test", "git@github.com:example/nonexistent.git", "SSH",
        None, None, Some(pemKey), None,
        hasManageAnyProject = false
      ).toOption.get

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.success shouldBe false
      resp.message should not include "not yet supported"
      resp.message should not be empty
    }

    "return failure when SSH private key is missing" in {
      val (accountId, tenantId, projectId) = setupProject()

      val pemKey = "-----BEGIN OPENSSH PRIVATE KEY-----\ntemp-key\n-----END OPENSSH PRIVATE KEY-----"
      val added = service.addRepository(
        accountId, projectId, tenantId,
        "ssh-no-key", "git@github.com:example/repo.git", "SSH",
        None, None, Some(pemKey), None,
        hasManageAnyProject = false
      ).toOption.get

      // Set the encrypted private key to an empty byte array (simulates missing/cleared key)
      // Cannot set to NULL due to DB CHECK constraint, but empty decrypts to ""
      DB.autoCommit { implicit session =>
        sql"""UPDATE project_repositories SET encrypted_private_key = ${encryptionService.encryptString("")}
              WHERE id = ${added.id.toString}::uuid"""
          .update.apply()
      }

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.success shouldBe false
      resp.message should include("No SSH private key")
    }

    "not expose private key content in error message" in {
      val (accountId, tenantId, projectId) = setupProject()

      val secretKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nSUPER-SECRET-KEY-CONTENT-12345\n-----END OPENSSH PRIVATE KEY-----"
      val added = service.addRepository(
        accountId, projectId, tenantId,
        "ssh-secret", "git@github.com:example/nonexistent.git", "SSH",
        None, None, Some(secretKey), Some("my-secret-passphrase"),
        hasManageAnyProject = false
      ).toOption.get

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.message should not include "SUPER-SECRET-KEY-CONTENT-12345"
      resp.message should not include "my-secret-passphrase"
    }

    "not corrupt error message when no passphrase is set" in {
      val (accountId, tenantId, projectId) = setupProject()

      val pemKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nno-passphrase-key\n-----END OPENSSH PRIVATE KEY-----"
      val added = service.addRepository(
        accountId, projectId, tenantId,
        "ssh-no-pass", "git@github.com:example/nonexistent.git", "SSH",
        None, None, Some(pemKey), None,
        hasManageAnyProject = false
      ).toOption.get

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.success shouldBe false
      // Regression: String.replace("", "<askpass>") was inserting <askpass> between every character
      resp.message should not include "<askpass>"
    }

    "handle SSH URL with non-standard port" in {
      val (accountId, tenantId, projectId) = setupProject()

      val pemKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nport-test-key\n-----END OPENSSH PRIVATE KEY-----"
      val added = service.addRepository(
        accountId, projectId, tenantId,
        "ssh-port", "ssh://git@example.com:2222/repo.git", "SSH",
        None, None, Some(pemKey), None,
        hasManageAnyProject = false
      ).toOption.get

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      val resp = result.toOption.get
      resp.success shouldBe false
      resp.message should not include "not yet supported"
    }
  }

  // --- Helpers ---

  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Repo Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Repo Proj $suffix")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)
