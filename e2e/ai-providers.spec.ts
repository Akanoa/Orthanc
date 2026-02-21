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

// ===========================================================================
// AI Provider CRUD via REST API
// ===========================================================================

test.describe("AI provider CRUD via API", () => {
  test("full Ollama provider lifecycle: add, list, update, remove", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "AI Provider E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "AI Provider Project",
    );

    let providerId: string;

    // Step 1: Add Ollama provider
    await test.step("Add Ollama provider returns 201", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/ai-providers`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "local-ollama",
            provider_type: "ollama",
            endpoint_url: "http://localhost:11434",
            api_key: "test-bearer-token",
            default_model: "llama3",
          },
        },
      );
      expect(res.status()).toBe(201);
      const body = await res.json();
      providerId = body.id;
      expect(body.label).toBe("local-ollama");
      expect(body.provider_type).toBe("ollama");
      expect(body.endpoint_url).toBe("http://localhost:11434");
      expect(body.has_api_key).toBe(true);
      expect(body.default_model).toBe("llama3");
      // API key must NOT be returned in the response
      expect(body.api_key).toBeUndefined();
      // Verify response schema (contract assertion)
      expect(typeof body.id).toBe("string");
      expect(typeof body.project_id).toBe("string");
      expect(typeof body.has_api_key).toBe("boolean");
      expect(body.created_at).toBeDefined();
      expect(body.updated_at).toBeDefined();
    });

    // Step 2: List providers
    await test.step("List providers returns the added provider", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/ai-providers`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const providers = await res.json();
      expect(providers.length).toBe(1);
      expect(providers[0].label).toBe("local-ollama");
      expect(providers[0].has_api_key).toBe(true);
      // API key must not leak in list
      expect(providers[0].api_key).toBeUndefined();
    });

    // Step 3: Update provider URL (without re-entering API key)
    await test.step(
      "Update URL without api_key preserves credentials",
      async () => {
        const res = await request.put(
          `/api/v1/projects/${projectId}/ai-providers/${providerId!}`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: {
              endpoint_url: "http://new-host:11434",
            },
          },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        expect(body.endpoint_url).toBe("http://new-host:11434");
        expect(body.has_api_key).toBe(true); // key preserved
        expect(body.label).toBe("local-ollama"); // unchanged
      },
    );

    // Step 4: Update label and default model
    await test.step("Update label and default model", async () => {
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
    });

    // Step 5: Delete provider
    await test.step("Delete provider returns 204", async () => {
      const res = await request.delete(
        `/api/v1/projects/${projectId}/ai-providers/${providerId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.status()).toBe(204);
    });

    // Step 6: List confirms deletion
    await test.step("List after deletion returns empty", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/ai-providers`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const providers = await res.json();
      expect(providers.length).toBe(0);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("duplicate label returns 409 Conflict", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "AI Dup Label E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "AI Dup Label Project",
    );

    // Add first provider
    const res1 = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "same-label",
          provider_type: "ollama",
          endpoint_url: "http://localhost:11434",
        },
      },
    );
    expect(res1.status()).toBe(201);

    // Add second provider with same label
    const res2 = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "same-label",
          provider_type: "ollama",
          endpoint_url: "http://other:11434",
        },
      },
    );
    expect(res2.status()).toBe(409);

    await cleanup(cdpSession, authenticatorId);
  });

  test("invalid URL returns 400 Bad Request", async ({ page, request }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "AI Bad URL E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "AI Bad URL Project",
    );

    const res = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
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
});

// ===========================================================================
// AI Provider UI tests
// ===========================================================================

test.describe("AI provider UI", () => {
  test("add provider via UI form, verify card appears", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "AI UI E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "AI UI Project",
    );

    // Navigate to project detail page
    await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
    await expect(page.locator("h2").filter({ hasText: "AI Providers" })).toBeVisible({
      timeout: 10_000,
    });

    // Expand the AI section (collapsed by default)
    const aiSection = page.locator('.section[data-section="ai"]');
    if (await aiSection.evaluate((el) => el.classList.contains("collapsed"))) {
      await aiSection.locator(".section-header").click();
      await expect(aiSection).not.toHaveClass(/collapsed/);
    }

    // Click "Add AI Provider"
    await page.locator("#showAddAiBtn").click();
    await expect(page.locator("#add-ai-form")).toBeVisible();

    // Fill form
    await page.locator("#aiLabelInput").fill("E2E Ollama");
    await page.locator("#aiEndpointInput").fill("http://localhost:11434");

    // Submit
    await page.locator("#saveAiBtn").click();

    // Verify card appears
    await expect(
      page.locator(".repo-card .card-title").filter({ hasText: "E2E Ollama" }),
    ).toBeVisible({ timeout: 5_000 });

    // Verify form is hidden
    await expect(page.locator("#add-ai-form")).toBeHidden();

    await cleanup(cdpSession, authenticatorId);
  });
});

// ===========================================================================
// Multi-provider type tests (feature 051)
// ===========================================================================

test.describe("Multi-provider types via API", () => {
  test("add Anthropic provider with auto-filled URL", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Anthropic E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Anthropic Project");

    const res = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "Claude API",
          provider_type: "anthropic",
          endpoint_url: "https://api.anthropic.com",
          api_key: "sk-ant-test-key",
        },
      },
    );
    expect(res.status()).toBe(201);
    const body = await res.json();
    expect(body.provider_type).toBe("anthropic");
    expect(body.endpoint_url).toBe("https://api.anthropic.com");
    expect(body.has_api_key).toBe(true);
    expect(body.api_key).toBeUndefined();

    await cleanup(cdpSession, authenticatorId);
  });

  test("add OpenAI provider with auto-filled URL", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "OpenAI E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "OpenAI Project");

    const res = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "GPT API",
          provider_type: "openai",
          endpoint_url: "https://api.openai.com",
          api_key: "sk-test-key",
        },
      },
    );
    expect(res.status()).toBe(201);
    const body = await res.json();
    expect(body.provider_type).toBe("openai");
    expect(body.endpoint_url).toBe("https://api.openai.com");
    expect(body.has_api_key).toBe(true);

    await cleanup(cdpSession, authenticatorId);
  });

  test("add Azure OpenAI provider with custom URL", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Azure E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Azure Project");

    const res = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "Azure GPT",
          provider_type: "azure_openai",
          endpoint_url: "https://myresource.openai.azure.com",
          api_key: "azure-key",
        },
      },
    );
    expect(res.status()).toBe(201);
    const body = await res.json();
    expect(body.provider_type).toBe("azure_openai");
    expect(body.endpoint_url).toBe("https://myresource.openai.azure.com");

    await cleanup(cdpSession, authenticatorId);
  });

  test("add Gemini provider with auto-filled URL", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Gemini E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Gemini Project");

    const res = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "Google Gemini",
          provider_type: "gemini",
          endpoint_url: "https://generativelanguage.googleapis.com",
          api_key: "AIzaSy-test-key",
        },
      },
    );
    expect(res.status()).toBe(201);
    const body = await res.json();
    expect(body.provider_type).toBe("gemini");
    expect(body.endpoint_url).toBe("https://generativelanguage.googleapis.com");
    expect(body.has_api_key).toBe(true);
    expect(body.api_key).toBeUndefined();

    await cleanup(cdpSession, authenticatorId);
  });

  test("Gemini model selection flow: add, set default model, verify persistence", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Gemini Model E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Gemini Model Project");

    // Add Gemini provider
    const addRes = await request.post(
      `/api/v1/projects/${projectId}/ai-providers`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "Gemini Models",
          provider_type: "gemini",
          endpoint_url: "https://generativelanguage.googleapis.com",
          api_key: "AIzaSy-test-key",
        },
      },
    );
    expect(addRes.status()).toBe(201);
    const provider = await addRes.json();

    // Update provider with default model
    const updateRes = await request.put(
      `/api/v1/projects/${projectId}/ai-providers/${provider.id}`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          default_model: "gemini-2.0-flash",
        },
      },
    );
    expect(updateRes.status()).toBe(200);
    const updated = await updateRes.json();
    expect(updated.default_model).toBe("gemini-2.0-flash");

    // Verify persistence via GET
    const listRes = await request.get(
      `/api/v1/projects/${projectId}/ai-providers`,
      { headers: { Cookie: `session=${cookie}` } },
    );
    expect(listRes.status()).toBe(200);
    const providers = await listRes.json();
    const gemini = providers.find((p: any) => p.id === provider.id);
    expect(gemini).toBeDefined();
    expect(gemini.default_model).toBe("gemini-2.0-flash");

    await cleanup(cdpSession, authenticatorId);
  });
});

// ===========================================================================
// Gemini provider UI tests (feature 052)
// ===========================================================================

test.describe("Gemini provider UI", () => {
  test("Gemini dropdown hides URL field and card shows no URL", async ({
    page,
    request,
  }) => {
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(request, cookie!, "Gemini UI E2E Org");
    const projectId = await createProjectViaApi(request, cookie!, tenantId, "Gemini UI Project");

    // Navigate to project detail page
    await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
    await expect(page.locator("h2").filter({ hasText: "AI Providers" })).toBeVisible({
      timeout: 10_000,
    });

    // Expand the AI section (collapsed by default)
    const aiSection = page.locator('.section[data-section="ai"]');
    if (await aiSection.evaluate((el) => el.classList.contains("collapsed"))) {
      await aiSection.locator(".section-header").click();
      await expect(aiSection).not.toHaveClass(/collapsed/);
    }

    // Open add form
    await page.locator("#showAddAiBtn").click();
    await expect(page.locator("#add-ai-form")).toBeVisible();

    // Select Gemini provider type
    await page.locator("#aiProviderTypeSelect").selectOption("gemini");

    // Verify URL field is hidden
    await expect(page.locator("#aiEndpointRow")).toBeHidden();

    // Fill form (no URL needed)
    await page.locator("#aiLabelInput").fill("E2E Gemini");
    await page.locator("#aiApiKeyInput").fill("AIzaSy-test-key");

    // Submit
    await page.locator("#saveAiBtn").click();

    // Verify card appears
    await expect(
      page.locator(".repo-card .card-title").filter({ hasText: "E2E Gemini" }),
    ).toBeVisible({ timeout: 5_000 });

    // Verify card does NOT show URL row (cloud provider)
    const card = page.locator(".repo-card").filter({ hasText: "E2E Gemini" });
    await expect(card.locator(".repo-card-url")).toHaveCount(0);

    // Verify form is hidden
    await expect(page.locator("#add-ai-form")).toBeHidden();

    await cleanup(cdpSession, authenticatorId);
  });
});
