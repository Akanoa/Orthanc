package com.orthanc.controlplane.service

import com.orthanc.controlplane.repository.{AiCredentialRepository, AiProviderRepository, AuditRepository}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.{Base64, UUID}

class AiProviderServiceSpec extends PostgresSpec:

  private val aiProviderRepository = AiProviderRepository()
  private val aiCredentialRepository = AiCredentialRepository()
  private val projectRepository = com.orthanc.controlplane.repository.ProjectRepository()
  private val auditRepository = AuditRepository()
  private val testKeyBase64 = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
  private val encryptionService = EncryptionService(testKeyBase64)
  private val aiModelQuery = AiModelQuery(encryptionService)
  private val credentialService = AiCredentialService(
    aiCredentialRepository,
    projectRepository,
    encryptionService,
    aiModelQuery,
    auditRepository
  )
  private val service = AiProviderService(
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
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"AI Test Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"AI Proj $suffix")
      (tenant.id, project.id)
    }
    (accountId, tenantId, projectId)

  /** Helper: create a credential and return its ID */
  private def createCredential(
      accountId: UUID, projectId: UUID, tenantId: UUID,
      label: String, providerType: String, endpointUrl: String,
      apiKey: Option[String] = None
  ): UUID =
    credentialService.addCredential(
      accountId, projectId, tenantId,
      label, providerType, endpointUrl,
      apiKey, hasManageAnyProject = false
    ).toOption.get.id

  // --- Add + List tests ---

  "AiProviderService.addProvider" should {
    "add a provider referencing an Ollama credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Ollama Cred", "ollama", "http://localhost:11434")

      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Local Ollama", credId, None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.label shouldBe "Local Ollama"
      provider.provider_type shouldBe "ollama"
      provider.endpoint_url shouldBe "http://localhost:11434"
      provider.has_api_key shouldBe false
      provider.default_model shouldBe None
      provider.credential_id shouldBe credId
      provider.credential_label shouldBe "Ollama Cred"
    }

    "add a provider with default model" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "OAI Cred", "openai", "https://api.openai.com", Some("sk-key"))

      val result = service.addProvider(
        accountId, projectId, tenantId,
        "GPT Provider", credId, Some("gpt-4"), hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val provider = result.toOption.get
      provider.has_api_key shouldBe true
      provider.default_model shouldBe Some("gpt-4")
    }

    "reject duplicate label within same project" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")

      service.addProvider(accountId, projectId, tenantId, "Ollama", credId, None, hasManageAnyProject = false)
      val result = service.addProvider(accountId, projectId, tenantId, "Ollama", credId, None, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "reject non-existent credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.addProvider(
        accountId, projectId, tenantId,
        "Bad Cred", UUID.randomUUID(), None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("credential not found")
    }

    "reject empty label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")

      val result = service.addProvider(
        accountId, projectId, tenantId,
        "", credId, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("must not be empty")
    }

    "create audit entry on add" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")

      service.addProvider(accountId, projectId, tenantId, "Audited Provider", credId, None, hasManageAnyProject = false)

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
    "return providers with credential metadata" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "My Cred", "openai", "https://api.openai.com", Some("key"))

      service.addProvider(accountId, projectId, tenantId, "Provider 1", credId, None, hasManageAnyProject = false)

      val result = service.listProviders(projectId, tenantId)
      result.isRight shouldBe true
      val providers = result.toOption.get
      providers should have length 1
      providers.head.credential_label shouldBe "My Cred"
      providers.head.provider_type shouldBe "openai"
      providers.head.has_api_key shouldBe true
    }

    "return empty list for project with no providers" in {
      val (_, tenantId, projectId) = setupProject()
      val result = service.listProviders(projectId, tenantId)
      result.isRight shouldBe true
      result.toOption.get shouldBe empty
    }
  }

  // --- Update tests ---

  "AiProviderService.updateProvider" should {
    "update label" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")
      val added = service.addProvider(accountId, projectId, tenantId, "Old Label", credId, None, hasManageAnyProject = false).toOption.get

      val result = service.updateProvider(
        accountId, projectId, added.id, tenantId,
        Some("New Label"), None, None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      result.toOption.get.label shouldBe "New Label"
    }

    "switch credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId1 = createCredential(accountId, projectId, tenantId, "Cred 1", "ollama", "http://localhost:11434")
      val credId2 = createCredential(accountId, projectId, tenantId, "Cred 2", "openai", "https://api.openai.com", Some("key"))
      val added = service.addProvider(accountId, projectId, tenantId, "Switch Test", credId1, None, hasManageAnyProject = false).toOption.get

      val result = service.updateProvider(
        accountId, projectId, added.id, tenantId,
        None, Some(credId2), None, hasManageAnyProject = false
      )
      result.isRight shouldBe true
      val updated = result.toOption.get
      updated.credential_id shouldBe credId2
      updated.credential_label shouldBe "Cred 2"
      updated.provider_type shouldBe "openai"
      updated.has_api_key shouldBe true
    }

    "reject non-existent credential on update" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")
      val added = service.addProvider(accountId, projectId, tenantId, "Test", credId, None, hasManageAnyProject = false).toOption.get

      val result = service.updateProvider(
        accountId, projectId, added.id, tenantId,
        None, Some(UUID.randomUUID()), None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("credential not found")
    }

    "reject duplicate label on update" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")

      service.addProvider(accountId, projectId, tenantId, "First", credId, None, hasManageAnyProject = false)
      val second = service.addProvider(accountId, projectId, tenantId, "Second", credId, None, hasManageAnyProject = false).toOption.get

      val result = service.updateProvider(
        accountId, projectId, second.id, tenantId,
        Some("First"), None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("already exists")
    }

    "return error for non-existent provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.updateProvider(
        accountId, projectId, UUID.randomUUID(), tenantId,
        Some("New Label"), None, None, hasManageAnyProject = false
      )
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }
  }

  // --- Delete tests ---

  "AiProviderService.deleteProvider" should {
    "delete an existing provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")
      val added = service.addProvider(accountId, projectId, tenantId, "To Delete", credId, None, hasManageAnyProject = false).toOption.get

      val result = service.deleteProvider(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true

      val providers = service.listProviders(projectId, tenantId).toOption.get
      providers shouldBe empty
    }

    "return error for non-existent provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.deleteProvider(accountId, projectId, UUID.randomUUID(), tenantId, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "create audit entry on delete" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")
      val added = service.addProvider(accountId, projectId, tenantId, "Audit Delete", credId, None, hasManageAnyProject = false).toOption.get

      service.deleteProvider(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)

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

  // --- Cascade delete test ---

  "AiProviderService cascade delete" should {
    "delete providers when parent project is deleted" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://localhost:11434")
      service.addProvider(accountId, projectId, tenantId, "Cascade Test", credId, None, hasManageAnyProject = false)

      DB.autoCommit { implicit session =>
        sql"DELETE FROM projects WHERE id = ${projectId.toString}::uuid".update.apply()
      }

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

  // --- Connectivity test (service-level, no mock HTTP — tests error paths) ---

  "AiProviderService.testConnection" should {
    "return failure for unreachable endpoint" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Unreachable Cred", "ollama", "http://192.0.2.1:11434")
      val added = service.addProvider(accountId, projectId, tenantId, "Unreachable", credId, None, hasManageAnyProject = false).toOption.get

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      val response = result.toOption.get
      response.success shouldBe false
      response.message should not be empty
      response.models shouldBe None
    }

    "return error for non-existent provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val result = service.testConnection(accountId, projectId, UUID.randomUUID(), tenantId, hasManageAnyProject = false)
      result.isLeft shouldBe true
      result.left.toOption.get should include("not found")
    }

    "never include API key in error messages" in {
      val (accountId, tenantId, projectId) = setupProject()
      val secretKey = "super-secret-api-key-12345"
      val credId = createCredential(accountId, projectId, tenantId, "Secret Cred", "ollama", "http://192.0.2.1:11434", Some(secretKey))
      val added = service.addProvider(accountId, projectId, tenantId, "Key Leak Test", credId, None, hasManageAnyProject = false).toOption.get

      val result = service.testConnection(accountId, projectId, added.id, tenantId, hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.message should not include secretKey
    }
  }

  // --- Model listing tests ---

  "AiProviderService.listModels" should {
    "return empty list for unreachable provider" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Cred", "ollama", "http://192.0.2.1:11434")
      val added = service.addProvider(accountId, projectId, tenantId, "No Models", credId, None, hasManageAnyProject = false).toOption.get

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

  // --- Provider type tests via different credentials ---

  "AiProviderService with different credential types" should {
    "work with Anthropic credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Anthropic Key", "anthropic", "https://api.anthropic.com", Some("sk-ant-test"))
      val result = service.addProvider(accountId, projectId, tenantId, "Claude", credId, None, hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.provider_type shouldBe "anthropic"
    }

    "work with OpenAI credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "OpenAI Key", "openai", "https://api.openai.com", Some("sk-test"))
      val result = service.addProvider(accountId, projectId, tenantId, "GPT", credId, None, hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.provider_type shouldBe "openai"
    }

    "work with Gemini credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Gemini Key", "gemini", "https://generativelanguage.googleapis.com", Some("AIzaSy-test"))
      val result = service.addProvider(accountId, projectId, tenantId, "Gemini", credId, None, hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.provider_type shouldBe "gemini"
    }

    "work with Azure OpenAI credential" in {
      val (accountId, tenantId, projectId) = setupProject()
      val credId = createCredential(accountId, projectId, tenantId, "Azure Key", "azure_openai", "https://myresource.openai.azure.com", Some("azure-key"))
      val result = service.addProvider(accountId, projectId, tenantId, "Azure GPT", credId, None, hasManageAnyProject = false)
      result.isRight shouldBe true
      result.toOption.get.provider_type shouldBe "azure_openai"
    }
  }
