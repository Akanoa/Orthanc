package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{AiCredentialRepository, AiProviderRepository, AuditRepository}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.{Base64, UUID}

class AiCredentialServiceSpec extends PostgresSpec:

  private val aiCredentialRepository = AiCredentialRepository()
  private val aiProviderRepository = AiProviderRepository()
  private val projectRepository = com.orthanc.controlplane.repository.ProjectRepository()
  private val auditRepository = AuditRepository()
  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)
  private val aiModelQuery = AiModelQuery(encryptionService)
  private val service = AiCredentialService(
    aiCredentialRepository,
    projectRepository,
    encryptionService,
    aiModelQuery,
    auditRepository
  )
  private val providerService = AiProviderService(
    aiProviderRepository,
    aiCredentialRepository,
    projectRepository,
    aiModelQuery,
    auditRepository
  )

  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"Cred Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"Cred Proj $suffix")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

  // --- Add credential tests ---

  "AiCredentialService.addCredential" should {
    "create an Ollama credential without API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "Local Ollama", "ollama", "http://localhost:11434",
        None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val cred = result.toOption.get
      cred.label shouldBe "Local Ollama"
      cred.provider_type shouldBe "ollama"
      cred.endpoint_url shouldBe "http://localhost:11434"
      cred.has_api_key shouldBe false
      cred.provider_count shouldBe 0
    }

    "create a credential with API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "OpenAI Key", "openai", "https://api.openai.com",
        Some("sk-test-key"), hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val cred = result.toOption.get
      cred.has_api_key shouldBe true
    }

    "reject empty label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "", "ollama", "http://localhost:11434",
        None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "reject label exceeding 100 characters" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "x" * 101, "ollama", "http://localhost:11434",
        None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("100 characters")
    }

    "reject invalid URL (no scheme)" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "Bad URL", "ollama", "localhost:11434",
        None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must start with")
    }

    "reject empty provider type" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "Test", "", "http://localhost:11434",
        None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "reject duplicate label within same project" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addCredential(
        accountId, projectId, tenantId,
        "Dup Label", "ollama", "http://localhost:11434",
        None, hasManageAnyProject = false
      )
      val result = service.addCredential(
        accountId, projectId, tenantId,
        "Dup Label", "openai", "https://api.openai.com",
        None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "encrypt API key in database" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(
        accountId, projectId, tenantId,
        "Encrypted Key", "openai", "https://api.openai.com",
        Some("sk-secret-key-123"), hasManageAnyProject = false
      ).toOption.get

      // Read raw encrypted bytes from DB
      val row = DB.readOnly { implicit session =>
        aiCredentialRepository.findById(cred.id)
      }
      row.isDefined shouldBe true
      row.get.encryptedApiKey.isDefined shouldBe true
      val decrypted = encryptionService.decryptString(row.get.encryptedApiKey.get)
      decrypted shouldBe "sk-secret-key-123"
    }

    "create audit entry on add" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addCredential(
        accountId, projectId, tenantId,
        "Audited Cred", "ollama", "http://localhost:11434",
        None, hasManageAnyProject = false
      )
      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%ai_credential_added%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- List credentials tests ---

  "AiCredentialService.listCredentials" should {
    "return all credentials for a project" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addCredential(accountId, projectId, tenantId, "Cred A", "ollama", "http://localhost:11434", None, hasManageAnyProject = false)
      service.addCredential(accountId, projectId, tenantId, "Cred B", "openai", "https://api.openai.com", Some("key"), hasManageAnyProject = false)

      val result = service.listCredentials(projectId, tenantId)
      result.isRight shouldBe true
      result.toOption.get should have length 2
    }

    "return has_api_key based on encrypted key presence" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addCredential(accountId, projectId, tenantId, "No Key", "ollama", "http://localhost:11434", None, hasManageAnyProject = false)
      service.addCredential(accountId, projectId, tenantId, "With Key", "openai", "https://api.openai.com", Some("sk-key"), hasManageAnyProject = false)

      val creds = service.listCredentials(projectId, tenantId).toOption.get
      val noKey = creds.find(_.label == "No Key").get
      val withKey = creds.find(_.label == "With Key").get
      noKey.has_api_key shouldBe false
      withKey.has_api_key shouldBe true
    }

    "return provider_count for credentials" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Shared Key", "ollama", "http://localhost:11434", None, hasManageAnyProject = false).toOption.get

      // Add two providers referencing this credential
      providerService.addProvider(accountId, projectId, tenantId, "Provider A", cred.id, None, hasManageAnyProject = false)
      providerService.addProvider(accountId, projectId, tenantId, "Provider B", cred.id, None, hasManageAnyProject = false)

      val creds = service.listCredentials(projectId, tenantId).toOption.get
      creds.head.provider_count shouldBe 2
    }

    "return empty list for project with no credentials" in {
      val (_, tenantId, projectId) = setupProject()
      val result = service.listCredentials(projectId, tenantId)
      result.isRight shouldBe true
      result.toOption.get shouldBe empty
    }
  }

  // --- Update credential tests ---

  "AiCredentialService.updateCredential" should {
    "update label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Old Label", "ollama", "http://localhost:11434", None, hasManageAnyProject = false).toOption.get

      val result = service.updateCredential(
        accountId, projectId, cred.id, tenantId,
        Some("New Label"), None, None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.label shouldBe "New Label"
    }

    "rotate API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Key Rotation", "openai", "https://api.openai.com", Some("old-key"), hasManageAnyProject = false).toOption.get

      val result = service.updateCredential(
        accountId, projectId, cred.id, tenantId,
        None, None, Some("new-key"), hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.has_api_key shouldBe true

      val row = DB.readOnly { implicit session =>
        aiCredentialRepository.findById(cred.id)
      }
      val decrypted = encryptionService.decryptString(row.get.encryptedApiKey.get)
      decrypted shouldBe "new-key"
    }

    "clear API key when empty string provided" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Clear Key", "openai", "https://api.openai.com", Some("to-be-cleared"), hasManageAnyProject = false).toOption.get

      val result = service.updateCredential(
        accountId, projectId, cred.id, tenantId,
        None, None, Some(""), hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.has_api_key shouldBe false
    }

    "preserve API key when None provided" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Keep Key", "openai", "https://api.openai.com", Some("preserved-key"), hasManageAnyProject = false).toOption.get

      val result = service.updateCredential(
        accountId, projectId, cred.id, tenantId,
        Some("Renamed"), None, None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.has_api_key shouldBe true
    }

    "reject duplicate label on update" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addCredential(accountId, projectId, tenantId, "First", "ollama", "http://localhost:11434", None, hasManageAnyProject = false)
      val second = service.addCredential(accountId, projectId, tenantId, "Second", "ollama", "http://other:11434", None, hasManageAnyProject = false).toOption.get

      val result = service.updateCredential(
        accountId, projectId, second.id, tenantId,
        Some("First"), None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "return error for non-existent credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.updateCredential(
        accountId, projectId, UUID.randomUUID(), tenantId,
        Some("New Label"), None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }

  // --- Delete credential tests ---

  "AiCredentialService.deleteCredential" should {
    "delete a credential with no linked providers" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "To Delete", "ollama", "http://localhost:11434", None, hasManageAnyProject = false).toOption.get

      val result = service.deleteCredential(
        accountId, projectId, cred.id, tenantId, hasManageAnyProject = false
      )
      result.isRight shouldBe true

      val creds = service.listCredentials(projectId, tenantId).toOption.get
      creds shouldBe empty
    }

    "reject deletion when providers are linked" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Referenced", "ollama", "http://localhost:11434", None, hasManageAnyProject = false).toOption.get

      providerService.addProvider(accountId, projectId, tenantId, "Linked Provider", cred.id, None, hasManageAnyProject = false)

      val result = service.deleteCredential(
        accountId, projectId, cred.id, tenantId, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("still referenced")
      result.left.toOption.get should include("Linked Provider")
    }

    "create audit entry on delete" in {
      val (accountId, tenantId, projectId) = setupProject()
      val cred = service.addCredential(accountId, projectId, tenantId, "Audit Delete", "ollama", "http://localhost:11434", None, hasManageAnyProject = false).toOption.get

      service.deleteCredential(accountId, projectId, cred.id, tenantId, hasManageAnyProject = false)

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%ai_credential_removed%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }

    "return error for non-existent credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.deleteCredential(
        accountId, projectId, UUID.randomUUID(), tenantId, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }

  // --- Cascade delete test ---

  "AiCredentialService cascade delete" should {
    "delete credentials when parent project is deleted" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addCredential(accountId, projectId, tenantId, "Cascade Test", "ollama", "http://localhost:11434", None, hasManageAnyProject = false)

      DB.autoCommit { implicit session =>
        sql"DELETE FROM projects WHERE id = ${projectId.toString}::uuid".update.apply()
      }

      val count = DB.readOnly { implicit session =>
        sql"SELECT COUNT(*) AS cnt FROM project_ai_credentials WHERE project_id = ${projectId.toString}::uuid"
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      count shouldBe 0L
    }
  }
