package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{AiProviderRepository, AuditRepository}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.{Base64, UUID}

class AiProviderServiceSpec extends PostgresSpec:

  private val aiProviderRepository = AiProviderRepository()
  private val projectRepository = com.orthanc.controlplane.repository.ProjectRepository()
  private val auditRepository = AuditRepository()
  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)
  private val service = AiProviderService(
    aiProviderRepository,
    projectRepository,
    encryptionService,
    auditRepository
  )

  private def setupProject(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"AI Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"AI Proj $suffix")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

  // --- T011: Add + List tests ---

  "AiProviderService.addProvider" should {
    "add an Ollama provider without API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Local Ollama", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.label shouldBe "Local Ollama"
      provider.provider_type shouldBe "ollama"
      provider.endpoint_url shouldBe "http://localhost:11434"
      provider.has_api_key shouldBe false
      provider.default_model shouldBe None
    }

    "add a provider with API key and default model" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Secured Ollama", "ollama", "https://ollama.example.com",
        Some("secret-bearer-token"), Some("llama3"), hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.has_api_key shouldBe true
      provider.default_model shouldBe Some("llama3")
    }

    "reject duplicate label within same project" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addProvider(
        accountId, projectId, tenantId,
        "Ollama", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Ollama", "ollama", "http://other:11434",
        None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "reject invalid URL (no scheme)" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Bad URL", "ollama", "localhost:11434",
        None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must start with")
    }

    "reject empty label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "reject empty provider type" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Test", "", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "create audit entry on add" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addProvider(
        accountId, projectId, tenantId,
        "Audited Provider", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )
      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%ai_provider_added%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  "AiProviderService.listProviders" should {
    "return masked responses (has_api_key but no raw key)" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addProvider(
        accountId, projectId, tenantId,
        "Provider With Key", "ollama", "http://localhost:11434",
        Some("my-secret-key"), None, hasManageAnyProject = false
      )
      val result = service.listProviders(projectId, tenantId)
      result.isRight shouldBe true
      val providers = result.toOption.get
      providers should have length 1
      providers.head.has_api_key shouldBe true
      // Verify the response type doesn't contain the raw key (it's a boolean, not a string)
    }

    "return empty list for project with no providers" in {
      val (_, tenantId, projectId) = setupProject()
      val result = service.listProviders(projectId, tenantId)
      result.isRight shouldBe true
      result.toOption.get shouldBe empty
    }
  }

  // --- T015: Update tests ---

  "AiProviderService.updateProvider" should {
    "update URL while preserving API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Update Test", "ollama", "http://old:11434",
        Some("secret-key"), None, hasManageAnyProject = false
      ).toOption.get

      val result = service.updateProvider(
        accountId, projectId, added.id, tenantId,
        None, Some("http://new:11434"), None, None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val updated = result.toOption.get
      updated.endpoint_url shouldBe "http://new:11434"
      updated.has_api_key shouldBe true // API key preserved
    }

    "replace API key when new one provided" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Key Rotation", "ollama", "http://localhost:11434",
        Some("old-key"), None, hasManageAnyProject = false
      ).toOption.get

      val result = service.updateProvider(
        accountId, projectId, added.id, tenantId,
        None, None, Some("new-key"), None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.has_api_key shouldBe true

      // Verify the encrypted key changed by reading raw DB
      val row = DB.readOnly { implicit session =>
        aiProviderRepository.findById(added.id)
      }
      row.isDefined shouldBe true
      val decrypted = encryptionService.decryptString(row.get.encryptedApiKey.get)
      decrypted shouldBe "new-key"
    }

    "clear API key when empty string provided" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Clear Key", "ollama", "http://localhost:11434",
        Some("to-be-cleared"), None, hasManageAnyProject = false
      ).toOption.get

      val result = service.updateProvider(
        accountId, projectId, added.id, tenantId,
        None, None, Some(""), None,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.has_api_key shouldBe false
    }

    "reject duplicate label on update" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addProvider(
        accountId, projectId, tenantId,
        "First", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )
      val second = service.addProvider(
        accountId, projectId, tenantId,
        "Second", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      ).toOption.get

      val result = service.updateProvider(
        accountId, projectId, second.id, tenantId,
        Some("First"), None, None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "return error for non-existent provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.updateProvider(
        accountId, projectId, UUID.randomUUID(), tenantId,
        Some("New Label"), None, None, None,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }

  // --- T019: Delete tests ---

  "AiProviderService.deleteProvider" should {
    "delete an existing provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "To Delete", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      ).toOption.get

      val result = service.deleteProvider(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true

      // Verify it's gone
      val providers = service.listProviders(projectId, tenantId).toOption.get
      providers shouldBe empty
    }

    "return error for non-existent provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.deleteProvider(
        accountId, projectId, UUID.randomUUID(), tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "create audit entry on delete" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Audit Delete", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      ).toOption.get

      service.deleteProvider(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )

      val auditCount = DB.readOnly { implicit session =>
        sql"""SELECT COUNT(*) AS cnt FROM audit_entries
              WHERE actor_id = ${accountId.toString}::uuid
                AND action = 'PROJECT_UPDATED'
                AND details::text LIKE '%ai_provider_removed%'"""
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      auditCount shouldBe 1L
    }
  }

  // --- T011 (FR-007): Cascade delete test ---

  "AiProviderService cascade delete" should {
    "delete providers when parent project is deleted" in {
      val (accountId, tenantId, projectId) = setupProject()
      service.addProvider(
        accountId, projectId, tenantId,
        "Cascade Test", "ollama", "http://localhost:11434",
        None, None, hasManageAnyProject = false
      )

      // Delete the project directly
      DB.autoCommit { implicit session =>
        sql"DELETE FROM projects WHERE id = ${projectId.toString}::uuid".update.apply()
      }

      // Verify providers are gone (cascade)
      val count = DB.readOnly { implicit session =>
        sql"SELECT COUNT(*) AS cnt FROM project_ai_providers WHERE project_id = ${projectId.toString}::uuid"
          .map(_.long("cnt"))
          .single
          .apply()
          .getOrElse(0L)
      }
      count shouldBe 0L
    }
  }

  // --- T023: Connectivity test (service-level, no mock HTTP — tests error paths) ---

  "AiProviderService.testConnection" should {
    "return failure for unreachable endpoint" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Unreachable", "ollama", "http://192.0.2.1:11434",
        None, None, hasManageAnyProject = false
      ).toOption.get

      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val response = result.toOption.get
      response.success shouldBe false
      response.message should not be empty
      response.models shouldBe None
    }

    "return error for non-existent provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.testConnection(
        accountId, projectId, UUID.randomUUID(), tenantId,
        hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "never include API key in error messages" in {
      val (accountId, tenantId, projectId) = setupProject()
      val secretKey = "super-secret-api-key-12345"
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Key Leak Test", "ollama", "http://192.0.2.1:11434",
        Some(secretKey), None, hasManageAnyProject = false
      ).toOption.get

      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val response = result.toOption.get
      response.message should not include secretKey
    }
  }

  // --- T027: Model listing tests ---

  "AiProviderService.listModels" should {
    "return empty list for unreachable provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "No Models", "ollama", "http://192.0.2.1:11434",
        None, None, hasManageAnyProject = false
      ).toOption.get

      val result = service.listModels(projectId, added.id, tenantId)
      result.isRight shouldBe true
      result.toOption.get.models shouldBe empty
    }

    "return error for non-existent provider" in {
      val (_, tenantId, projectId) = setupProject()
      val result = service.listModels(projectId, UUID.randomUUID(), tenantId)
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }

  // --- T006: Anthropic provider tests ---

  "AiProviderService with Anthropic provider" should {
    "add an Anthropic provider with auto-filled URL" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Claude API", "anthropic", "https://api.anthropic.com",
        Some("sk-ant-test-key"), None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.provider_type shouldBe "anthropic"
      provider.endpoint_url shouldBe "https://api.anthropic.com"
      provider.has_api_key shouldBe true
    }

    "return failure for unreachable Anthropic endpoint" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Bad Anthropic", "anthropic", "http://192.0.2.1:443",
        Some("sk-ant-fake"), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.success shouldBe false
    }

    "not leak API key in Anthropic error messages" in {
      val (accountId, tenantId, projectId) = setupProject()
      val secretKey = "sk-ant-super-secret-key-99"
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Anthropic Leak Test", "anthropic", "http://192.0.2.1:443",
        Some(secretKey), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.message should not include secretKey
    }
  }

  // --- T008: OpenAI provider tests ---

  "AiProviderService with OpenAI provider" should {
    "add an OpenAI provider with auto-filled URL" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "GPT API", "openai", "https://api.openai.com",
        Some("sk-test-key"), None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.provider_type shouldBe "openai"
      provider.has_api_key shouldBe true
    }

    "return failure for unreachable OpenAI endpoint" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Bad OpenAI", "openai", "http://192.0.2.1:443",
        Some("sk-fake"), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.success shouldBe false
    }

    "not leak API key in OpenAI error messages" in {
      val (accountId, tenantId, projectId) = setupProject()
      val secretKey = "sk-openai-super-secret-key-42"
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "OpenAI Leak Test", "openai", "http://192.0.2.1:443",
        Some(secretKey), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.message should not include secretKey
    }
  }

  // --- Gemini provider tests (feature 052) ---

  "AiProviderService with Gemini provider" should {
    "add a Gemini provider with auto-filled URL and API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Google Gemini", "gemini", "https://generativelanguage.googleapis.com",
        Some("AIzaSy-test-key"), None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.provider_type shouldBe "gemini"
      provider.endpoint_url shouldBe "https://generativelanguage.googleapis.com"
      provider.has_api_key shouldBe true
    }

    "add a Gemini provider without API key" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Gemini No Key", "gemini", "https://generativelanguage.googleapis.com",
        None, None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.provider_type shouldBe "gemini"
      provider.has_api_key shouldBe false
    }

    "return failure for unreachable Gemini endpoint" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Bad Gemini", "gemini", "http://192.0.2.1:443",
        Some("AIzaSy-fake"), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.success shouldBe false
    }

    "not leak API key in Gemini error messages" in {
      val (accountId, tenantId, projectId) = setupProject()
      val secretKey = "AIzaSy-super-secret-gemini-key-88"
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Gemini Leak Test", "gemini", "http://192.0.2.1:443",
        Some(secretKey), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.message should not include secretKey
    }
  }

  // --- T010: Azure OpenAI provider tests ---

  "AiProviderService with Azure OpenAI provider" should {
    "add an Azure OpenAI provider with custom URL" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Azure GPT", "azure_openai", "https://myresource.openai.azure.com",
        Some("azure-key"), None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.provider_type shouldBe "azure_openai"
      provider.endpoint_url shouldBe "https://myresource.openai.azure.com"
    }

    "return failure for unreachable Azure endpoint" in {
      val (accountId, tenantId, projectId) = setupProject()
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Bad Azure", "azure_openai", "http://192.0.2.1:443",
        Some("azure-fake"), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.success shouldBe false
    }

    "not leak API key in Azure error messages" in {
      val (accountId, tenantId, projectId) = setupProject()
      val secretKey = "azure-super-secret-key-77"
      val added = service.addProvider(
        accountId, projectId, tenantId,
        "Azure Leak Test", "azure_openai", "http://192.0.2.1:443",
        Some(secretKey), None, hasManageAnyProject = false
      ).toOption.get
      val result = service.testConnection(
        accountId, projectId, added.id, tenantId,
        hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.message should not include secretKey
    }
  }
