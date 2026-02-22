import { test, expect, Page } from "@playwright/test";

// ---------------------------------------------------------------------------
// Shared helpers (same pattern as other e2e specs)
// ---------------------------------------------------------------------------

async function setupAndRegister(page: Page) {
  const cdpSession = await page.context().newCDPSession(page);
  await cdpSession.send("WebAuthn.enable");
  const { authenticatorId } = await cdpSession.send(
    "WebAuthn.addVirtualAuthenticator",
    {
      options: {
        protocol: "ctap2",
        transport: "internal",
        hasResidentKey: true,
        hasUserVerification: true,
        isUserVerified: true,
      },
    },
  );

  await page.goto("/");
  await expect(page.locator("#registerBtn")).toBeVisible({ timeout: 5_000 });
  await page.locator("#registerBtn").click();
  await expect(page.locator("h1")).toContainText("My Tenants", {
    timeout: 15_000,
  });

  return { cdpSession, authenticatorId };
}

async function cleanup(cdpSession: any, authenticatorId: string) {
  await cdpSession.send("WebAuthn.removeVirtualAuthenticator", {
    authenticatorId,
  });
  await cdpSession.detach();
}

async function getSessionCookie(page: Page): Promise<string | undefined> {
  const cookies = await page.context().cookies();
  return cookies.find((c) => c.name === "session")?.value;
}

async function createTenantViaApi(
  request: any,
  cookie: string,
  name: string,
): Promise<string> {
  const res = await request.post("/api/v1/tenants", {
    headers: { Cookie: `session=${cookie}` },
    data: { name },
  });
  expect(res.ok()).toBeTruthy();
  return (await res.json()).id;
}

async function createProjectViaApi(
  request: any,
  cookie: string,
  tenantId: string,
  name: string,
): Promise<string> {
  const res = await request.post(
    `/api/v1/tenants/${tenantId}/projects`,
    {
      headers: { Cookie: `session=${cookie}` },
      data: { name },
    },
  );
  expect(res.ok()).toBeTruthy();
  return (await res.json()).id;
}

async function createCredentialViaApi(
  request: any,
  cookie: string,
  projectId: string,
  data: {
    label: string;
    provider_type: string;
    endpoint_url: string;
    api_key?: string;
  },
): Promise<{ id: string; [key: string]: any }> {
  const res = await request.post(
    `/api/v1/projects/${projectId}/ai-credentials`,
    {
      headers: { Cookie: `session=${cookie}` },
      data,
    },
  );
  expect(res.status()).toBe(201);
  return await res.json();
}

async function expandAiSection(page: Page) {
  const aiSection = page.locator('.section[data-section="ai"]');
  if (await aiSection.evaluate((el) => el.classList.contains("collapsed"))) {
    await aiSection.locator(".section-header").click();
    await expect(aiSection).not.toHaveClass(/collapsed/);
  }
}

// ===========================================================================
// AI Credential CRUD via REST API
// ===========================================================================

test.describe("AI credential CRUD via API", () => {
  test("full credential lifecycle: add, list, update, remove", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Cred Lifecycle Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Cred Lifecycle Project");

    let credentialId: string;

    await test.step("Add Ollama credential returns 201", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/ai-credentials`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "local-ollama-cred",
            provider_type: "ollama",
            endpoint_url: "http://localhost:11434",
            api_key: "test-bearer-token",
          },
        },
      );
      expect(res.status()).toBe(201);
      const body = await res.json();
      credentialId = body.id;
      expect(body.label).toBe("local-ollama-cred");
      expect(body.provider_type).toBe("ollama");
      expect(body.endpoint_url).toBe("http://localhost:11434");
      expect(body.has_api_key).toBe(true);
      expect(body.provider_count).toBe(0);
      expect(body.api_key).toBeUndefined();
      expect(typeof body.id).toBe("string");
      expect(body.created_at).toBeDefined();
      expect(body.updated_at).toBeDefined();
    });

    await test.step("List credentials returns the added credential", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/ai-credentials`,
        { headers: { Cookie: `session=${cookie}` } },
      );
      expect(res.ok()).toBeTruthy();
      const creds = await res.json();
      expect(creds.length).toBe(1);
      expect(creds[0].label).toBe("local-ollama-cred");
      expect(creds[0].has_api_key).toBe(true);
      expect(creds[0].api_key).toBeUndefined();
    });

    await test.step("Update credential label and rotate API key", async () => {
      const res = await request.put(
        `/api/v1/projects/${projectId}/ai-credentials/${credentialId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "renamed-cred",
            api_key: "new-rotated-key",
          },
        },
      );
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.label).toBe("renamed-cred");
      expect(body.has_api_key).toBe(true);
    });

    await test.step("Delete credential returns 204", async () => {
      const res = await request.delete(
        `/api/v1/projects/${projectId}/ai-credentials/${credentialId!}`,
        { headers: { Cookie: `session=${cookie}` } },
      );
      expect(res.status()).toBe(204);
    });

    await test.step("List after deletion returns empty", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/ai-credentials`,
        { headers: { Cookie: `session=${cookie}` } },
      );
      expect(res.ok()).toBeTruthy();
      const creds = await res.json();
      expect(creds.length).toBe(0);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("duplicate credential label returns 409", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Cred Dup Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Cred Dup Project");

    await createCredentialViaApi(request, cookie!, projectId, {
      label: "same-label",
      provider_type: "ollama",
      endpoint_url: "http://localhost:11434",
    });

    const res2 = await request.post(
      `/api/v1/projects/${projectId}/ai-credentials`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "same-label",
          provider_type: "openai",
          endpoint_url: "https://api.openai.com",
        },
      },
    );
    expect(res2.status()).toBe(409);

    await cleanup(cdpSession, authenticatorId);
  });

  test("invalid credential URL returns 400", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Cred BadURL Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Cred BadURL Project");

    const res = await request.post(
      `/api/v1/projects/${projectId}/ai-credentials`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "bad-url",
          provider_type: "ollama",
          endpoint_url: "not-a-valid-url",
        },
      },
    );
    expect(res.status()).toBe(400);

    await cleanup(cdpSession, authenticatorId);
  });

  test("delete credential blocked when providers are linked", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Cred Block Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Cred Block Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "referenced-cred",
      provider_type: "ollama",
      endpoint_url: "http://localhost:11434",
    });

    // Create a provider referencing this credential
    const provRes = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "linked-provider", credential_id: cred.id },
      },
    );
    expect(provRes.status()).toBe(201);

    // Try to delete credential — should be blocked
    const delRes = await request.delete(
      `/api/v1/projects/${projectId}/ai-credentials/${cred.id}`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    expect(delRes.status()).toBe(409);

    await cleanup(cdpSession, authenticatorId);
  });

  test("credential models endpoint returns models list", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Cred Models Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Cred Models Project");

    // Create credential with unreachable endpoint
    const credRes = await request.post(
      `/api/v1/projects/${projectId}/ai-credentials`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "unreachable-cred",
          provider_type: "ollama",
          endpoint_url: "http://192.0.2.1:11434",
        },
      },
    );
    expect(credRes.status()).toBe(201);
    const cred = await credRes.json();

    // Fetch models — should return empty list (unreachable)
    const modelsRes = await request.post(
      `/api/v1/projects/${projectId}/ai-credentials/${cred.id}/models`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    expect(modelsRes.status()).toBe(200);
    const modelsBody = await modelsRes.json();
    expect(modelsBody.models).toBeDefined();
    expect(Array.isArray(modelsBody.models)).toBe(true);

    // Non-existent credential returns 404
    const badRes = await request.post(
      `/api/v1/projects/${projectId}/ai-credentials/00000000-0000-0000-0000-000000000000/models`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    expect(badRes.status()).toBe(404);

    await cleanup(cdpSession, authenticatorId);
  });
});

// ===========================================================================
// AI Provider CRUD via REST API (credential-based)
// ===========================================================================

test.describe("AI provider CRUD via API", () => {
  test("full provider lifecycle with shared credential", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "AI Provider E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "AI Provider Project");

    // Create credential first
    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Ollama Cred",
      provider_type: "ollama",
      endpoint_url: "http://localhost:11434",
      api_key: "test-bearer-token",
    });

    let providerId: string;

    await test.step("Add provider referencing credential returns 201", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/ai-providers`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "local-ollama",
            credential_id: cred.id,
            default_model: "llama3",
          },
        },
      );
      expect(res.status()).toBe(201);
      const body = await res.json();
      providerId = body.id;
      expect(body.label).toBe("local-ollama");
      expect(body.credential_id).toBe(cred.id);
      expect(body.credential_label).toBe("Ollama Cred");
      expect(body.provider_type).toBe("ollama");
      expect(body.endpoint_url).toBe("http://localhost:11434");
      expect(body.has_api_key).toBe(true);
      expect(body.default_model).toBe("llama3");
      expect(body.api_key).toBeUndefined();
      expect(typeof body.id).toBe("string");
      expect(typeof body.project_id).toBe("string");
      expect(body.created_at).toBeDefined();
      expect(body.updated_at).toBeDefined();
    });

    await test.step("List providers returns credential metadata", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/ai-providers`,
        { headers: { Cookie: `session=${cookie}` } },
      );
      expect(res.ok()).toBeTruthy();
      const providers = await res.json();
      expect(providers.length).toBe(1);
      expect(providers[0].label).toBe("local-ollama");
      expect(providers[0].credential_id).toBe(cred.id);
      expect(providers[0].credential_label).toBe("Ollama Cred");
      expect(providers[0].has_api_key).toBe(true);
      expect(providers[0].api_key).toBeUndefined();
    });

    await test.step("Update provider label and default model", async () => {
      const res = await request.put(
        `/api/v1/projects/${projectId}/ai-providers/${providerId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "renamed-ollama",
            default_model: "codellama",
          },
        },
      );
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.label).toBe("renamed-ollama");
      expect(body.default_model).toBe("codellama");
      // Credential should be unchanged
      expect(body.credential_id).toBe(cred.id);
    });

    await test.step("Switch provider to different credential", async () => {
      const cred2 = await createCredentialViaApi(request, cookie!, projectId, {
        label: "Second Cred",
        provider_type: "openai",
        endpoint_url: "https://api.openai.com",
        api_key: "sk-test",
      });
      const res = await request.put(
        `/api/v1/projects/${projectId}/ai-providers/${providerId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: { credential_id: cred2.id },
        },
      );
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.credential_id).toBe(cred2.id);
      expect(body.credential_label).toBe("Second Cred");
      expect(body.provider_type).toBe("openai");
    });

    await test.step("Delete provider returns 204", async () => {
      const res = await request.delete(
        `/api/v1/projects/${projectId}/ai-providers/${providerId!}`,
        { headers: { Cookie: `session=${cookie}` } },
      );
      expect(res.status()).toBe(204);
    });

    await test.step("List after deletion returns empty", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/ai-providers`,
        { headers: { Cookie: `session=${cookie}` } },
      );
      expect(res.ok()).toBeTruthy();
      const providers = await res.json();
      expect(providers.length).toBe(0);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("duplicate provider label returns 409", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "AI Dup Label E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "AI Dup Label Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Shared Cred",
      provider_type: "ollama",
      endpoint_url: "http://localhost:11434",
    });

    const res1 = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "same-label", credential_id: cred.id },
      },
    );
    expect(res1.status()).toBe(201);

    const res2 = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "same-label", credential_id: cred.id },
      },
    );
    expect(res2.status()).toBe(409);

    await cleanup(cdpSession, authenticatorId);
  });

  test("two providers sharing same credential", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Shared Cred Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Shared Cred Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Shared Key",
      provider_type: "openai",
      endpoint_url: "https://api.openai.com",
      api_key: "sk-shared",
    });

    // Create two providers using the same credential
    const res1 = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "GPT-4 Provider", credential_id: cred.id, default_model: "gpt-4" },
      },
    );
    expect(res1.status()).toBe(201);

    const res2 = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "GPT-3.5 Provider", credential_id: cred.id, default_model: "gpt-3.5-turbo" },
      },
    );
    expect(res2.status()).toBe(201);

    // Verify credential provider_count
    const credRes = await request.get(
      `/api/v1/projects/${projectId}/ai-credentials`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    const creds = await credRes.json();
    expect(creds[0].provider_count).toBe(2);

    await cleanup(cdpSession, authenticatorId);
  });
});

// ===========================================================================
// Multi-provider type tests via credentials (features 051/052)
// ===========================================================================

test.describe("Multi-provider types via API", () => {
  test("add Anthropic credential and provider", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Anthropic E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Anthropic Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Claude Key",
      provider_type: "anthropic",
      endpoint_url: "https://api.anthropic.com",
      api_key: "sk-ant-test-key",
    });
    expect(cred.provider_type).toBe("anthropic");
    expect(cred.has_api_key).toBe(true);
    expect(cred.api_key).toBeUndefined();

    const provRes = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "Claude API", credential_id: cred.id },
      },
    );
    expect(provRes.status()).toBe(201);
    const prov = await provRes.json();
    expect(prov.provider_type).toBe("anthropic");
    expect(prov.endpoint_url).toBe("https://api.anthropic.com");

    await cleanup(cdpSession, authenticatorId);
  });

  test("add OpenAI credential and provider", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "OpenAI E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "OpenAI Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "OpenAI Key",
      provider_type: "openai",
      endpoint_url: "https://api.openai.com",
      api_key: "sk-test-key",
    });

    const provRes = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "GPT API", credential_id: cred.id },
      },
    );
    expect(provRes.status()).toBe(201);
    const prov = await provRes.json();
    expect(prov.provider_type).toBe("openai");
    expect(prov.has_api_key).toBe(true);

    await cleanup(cdpSession, authenticatorId);
  });

  test("add Azure OpenAI credential with custom URL", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Azure E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Azure Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Azure Key",
      provider_type: "azure_openai",
      endpoint_url: "https://myresource.openai.azure.com",
      api_key: "azure-key",
    });

    const provRes = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "Azure GPT", credential_id: cred.id },
      },
    );
    expect(provRes.status()).toBe(201);
    const prov = await provRes.json();
    expect(prov.provider_type).toBe("azure_openai");
    expect(prov.endpoint_url).toBe("https://myresource.openai.azure.com");

    await cleanup(cdpSession, authenticatorId);
  });

  test("add Gemini credential and provider with default model", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Gemini E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Gemini Project");

    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Gemini Key",
      provider_type: "gemini",
      endpoint_url: "https://generativelanguage.googleapis.com",
      api_key: "AIzaSy-test-key",
    });
    expect(cred.provider_type).toBe("gemini");
    expect(cred.has_api_key).toBe(true);

    const provRes = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "Google Gemini", credential_id: cred.id },
      },
    );
    expect(provRes.status()).toBe(201);

    // Update with default model
    const prov = await provRes.json();
    const updateRes = await request.put(
      `/api/v1/projects/${projectId}/ai-providers/${prov.id}`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { default_model: "gemini-2.0-flash" },
      },
    );
    expect(updateRes.status()).toBe(200);
    const updated = await updateRes.json();
    expect(updated.default_model).toBe("gemini-2.0-flash");

    // Verify persistence
    const listRes = await request.get(
      `/api/v1/projects/${projectId}/ai-providers`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    const providers = await listRes.json();
    expect(providers.find((p: any) => p.id === prov.id).default_model).toBe("gemini-2.0-flash");

    await cleanup(cdpSession, authenticatorId);
  });
});

// ===========================================================================
// AI Provider UI tests
// ===========================================================================

test.describe("AI provider UI", () => {
  test("add provider via credential dropdown, card appears without reload", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "AI UI E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "AI UI Project");

    // Pre-create a credential via API
    const cred = await createCredentialViaApi(request, cookie!, projectId, {
      label: "UI Test Cred",
      provider_type: "ollama",
      endpoint_url: "http://localhost:11434",
    });

    // Navigate to project detail page
    await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
    await expect(page.locator("h2").filter({ hasText: "AI Providers" })).toBeVisible({
      timeout: 10_000,
    });
    await expandAiSection(page);

    // Click "Add Provider"
    await page.locator("#showAddAiBtn").click();
    await expect(page.locator("#add-ai-form")).toBeVisible();

    // Select credential from dropdown
    await page.locator("#aiCredentialSelect").selectOption(cred.id);

    // Fill provider label
    await page.locator("#aiLabelInput").fill("E2E Provider");

    // Submit
    await page.locator("#saveAiBtn").click();

    // Verify provider card appears immediately (no reload needed)
    await expect(
      page.locator(".repo-card .card-title").filter({ hasText: "E2E Provider" }),
    ).toBeVisible({ timeout: 5_000 });

    // Verify form is hidden
    await expect(page.locator("#add-ai-form")).toBeHidden();

    // Verify provider card shows credential label
    const card = page.locator(".repo-card").filter({ hasText: "E2E Provider" });
    await expect(card.locator(".repo-card-url")).toContainText("UI Test Cred");

    await cleanup(cdpSession, authenticatorId);
  });

  test("add provider with inline new credential via __new__ option", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "AI Inline Cred Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "AI Inline Cred Project");

    await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
    await expect(page.locator("h2").filter({ hasText: "AI Providers" })).toBeVisible({
      timeout: 10_000,
    });
    await expandAiSection(page);

    // Click "Add Provider"
    await page.locator("#showAddAiBtn").click();
    await expect(page.locator("#add-ai-form")).toBeVisible();

    // Select "New credential..." from dropdown
    await page.locator("#aiCredentialSelect").selectOption("__new__");

    // Inline credential fields should appear
    await expect(page.locator("#aiNewCredFields")).toBeVisible();

    // Fill inline credential fields
    await page.locator("#aiNewCredLabelInput").fill("Inline Ollama Cred");
    // Provider type defaults to ollama, endpoint shows for ollama
    await page.locator("#aiNewCredEndpointInput").fill("http://localhost:11434");

    // Fill provider label
    await page.locator("#aiLabelInput").fill("Provider via Inline");

    // Submit — should create credential first, then provider
    await page.locator("#saveAiBtn").click();

    // Verify provider card appears
    await expect(
      page.locator(".repo-card .card-title").filter({ hasText: "Provider via Inline" }),
    ).toBeVisible({ timeout: 5_000 });

    // Verify credential was also created (check credential list)
    const credRes = await request.get(
      `/api/v1/projects/${projectId}/ai-credentials`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    const creds = await credRes.json();
    expect(creds.some((c: any) => c.label === "Inline Ollama Cred")).toBe(true);

    await cleanup(cdpSession, authenticatorId);
  });

  test("edit provider shows populated credential dropdown", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "AI Edit Dropdown Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "AI Edit Dropdown Project");

    // Create two credentials
    const cred1 = await createCredentialViaApi(request, cookie!, projectId, {
      label: "First Cred",
      provider_type: "ollama",
      endpoint_url: "http://localhost:11434",
    });
    const cred2 = await createCredentialViaApi(request, cookie!, projectId, {
      label: "Second Cred",
      provider_type: "openai",
      endpoint_url: "https://api.openai.com",
      api_key: "sk-test",
    });

    // Create provider referencing first credential
    await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: { label: "Edit Target", credential_id: cred1.id },
      },
    );

    await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
    await expect(page.locator("h2").filter({ hasText: "AI Providers" })).toBeVisible({
      timeout: 10_000,
    });
    await expandAiSection(page);

    // Click Edit on the provider card
    const editBtn = page.locator(".edit-ai-btn").filter({ hasText: "Edit" });
    await editBtn.click();
    await expect(page.locator("#add-ai-form")).toBeVisible();

    // Verify credential dropdown is populated and has correct selection
    const select = page.locator("#aiCredentialSelect");
    const options = select.locator("option");
    // Should have: placeholder, First Cred, Second Cred, + New credential...
    await expect(options).toHaveCount(4);
    await expect(select).toHaveValue(cred1.id);

    // Verify we can see both credential options
    await expect(options.filter({ hasText: "First Cred" })).toHaveCount(1);
    await expect(options.filter({ hasText: "Second Cred" })).toHaveCount(1);

    await cleanup(cdpSession, authenticatorId);
  });

  test("Gemini credential hides URL field in inline new credential form", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Gemini UI E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Gemini UI Project");

    await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
    await expect(page.locator("h2").filter({ hasText: "AI Providers" })).toBeVisible({
      timeout: 10_000,
    });
    await expandAiSection(page);

    // Open add provider form
    await page.locator("#showAddAiBtn").click();
    await expect(page.locator("#add-ai-form")).toBeVisible();

    // Select "New credential..."
    await page.locator("#aiCredentialSelect").selectOption("__new__");
    await expect(page.locator("#aiNewCredFields")).toBeVisible();

    // Select Gemini as provider type in inline form
    await page.locator("#aiNewCredTypeSelect").selectOption("gemini");

    // Verify endpoint URL field is hidden for cloud provider
    await expect(page.locator("#aiNewCredEndpointRow")).toBeHidden();

    // Fill form
    await page.locator("#aiNewCredLabelInput").fill("E2E Gemini Cred");
    await page.locator("#aiNewCredApiKeyInput").fill("AIzaSy-test-key");
    await page.locator("#aiLabelInput").fill("E2E Gemini Provider");

    // Submit
    await page.locator("#saveAiBtn").click();

    // Verify provider card appears
    await expect(
      page.locator(".repo-card .card-title").filter({ hasText: "E2E Gemini Provider" }),
    ).toBeVisible({ timeout: 5_000 });

    await cleanup(cdpSession, authenticatorId);
  });
});
