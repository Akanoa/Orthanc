import { test, expect, Page } from "@playwright/test";

// --- Helpers (same pattern as other test files) ---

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
  const body = await res.json();
  return body.id;
}

async function createProjectViaApi(
  request: any,
  cookie: string,
  tenantId: string,
  name: string,
): Promise<string> {
  const res = await request.post(`/api/v1/tenants/${tenantId}/projects`, {
    headers: { Cookie: `session=${cookie}` },
    data: { name },
  });
  expect(res.ok()).toBeTruthy();
  const body = await res.json();
  return body.id;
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

async function createRoleViaApi(
  request: any,
  cookie: string,
  projectId: string,
  label: string,
  defaultContext?: string,
): Promise<{ id: string; label: string; [key: string]: any }> {
  const res = await request.post(
    `/api/v1/projects/${projectId}/agent-roles`,
    {
      headers: { Cookie: `session=${cookie}` },
      data: { label, default_context: defaultContext },
    },
  );
  expect(res.status()).toBe(201);
  return await res.json();
}

async function createProviderViaApi(
  request: any,
  cookie: string,
  projectId: string,
  data: {
    label: string;
    credential_id: string;
    default_model?: string;
    role_ids?: string[];
  },
): Promise<{ id: string; [key: string]: any }> {
  const res = await request.post(
    `/api/v1/projects/${projectId}/ai-providers`,
    {
      headers: { Cookie: `session=${cookie}` },
      data,
    },
  );
  expect(res.status()).toBe(201);
  return await res.json();
}

async function resetStartupState(page: Page, projectId: string) {
  await page.evaluate(
    (id) => localStorage.removeItem("orthanc-started-" + id),
    projectId,
  );
}

// ===========================================================================
// Startup Wizard Tests — Sequential Role → Provider → Model Flow
// ===========================================================================

test.describe("Startup Wizard", () => {
  // -------------------------------------------------------------------------
  // 1. Happy path: roles + providers + credentials exist
  // -------------------------------------------------------------------------
  test("Happy path — select role, select filtered provider, start chatting", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizHappyOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizHappyProject");

      // Seed: credential + role + provider (linked)
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "test-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const role = await createRoleViaApi(request, cookie!, projectId, "Analyst");
      await createProviderViaApi(request, cookie!, projectId, {
        label: "test-provider",
        credential_id: cred.id,
        role_ids: [role.id],
      });

      await test.step("CTA card is visible", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await expect(page.locator(".startup-cta h2")).toContainText("Start your project");
      });

      await test.step("Form shows role and provider dropdowns", async () => {
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        await expect(page.locator("#wizRoleSelect")).toBeVisible();
        await expect(page.locator("#wizProviderSelect")).toBeVisible();
      });

      await test.step("Analyst is pre-selected, provider filtered", async () => {
        const selectedRole = await page.locator("#wizRoleSelect").inputValue();
        expect(selectedRole).toBe(role.id);
        // Provider dropdown should have the linked provider
        const providerVal = await page.locator("#wizProviderSelect").inputValue();
        expect(providerVal).not.toBe("__new__");
      });

      await test.step("Model section is hidden for existing provider", async () => {
        await expect(page.locator("#wizModelContainer")).toBeHidden();
      });

      await test.step("Start chatting opens chat", async () => {
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });

      await test.step("CTA gone on reload", async () => {
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
        await expect(page.locator(".startup-cta")).toBeHidden();
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 2. New role: select __new__ role, type name, select existing provider
  // -------------------------------------------------------------------------
  test("New role — inline creation with existing provider", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizNewRoleOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizNewRoleProject");

      // Seed: credential + provider + existing role
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "nr-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const existingRole = await createRoleViaApi(request, cookie!, projectId, "Developer");
      await createProviderViaApi(request, cookie!, projectId, {
        label: "nr-provider",
        credential_id: cred.id,
        role_ids: [existingRole.id],
      });

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Select __new__ role shows name input", async () => {
        await page.locator("#wizRoleSelect").selectOption("__new__");
        await expect(page.locator("#wizNewRoleFields")).toBeVisible();
        await expect(page.locator("#wizRoleName")).toHaveValue("Analyst");
      });

      await test.step("Provider dropdown shows all providers for new role", async () => {
        // For new role, all providers are shown
        const providerVal = await page.locator("#wizProviderSelect").inputValue();
        expect(providerVal).not.toBe("__new__");
      });

      await test.step("Submit creates role and links to provider, opens chat", async () => {
        await page.locator("#wizRoleName").fill("QA Engineer");
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 3. New provider: select role → __new__ provider, existing credential
  // -------------------------------------------------------------------------
  test("New provider — existing role, existing credential, model loads", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizNewProvOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizNewProvProject");

      // Seed: credential + role (no provider linked to role)
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "np-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      await createRoleViaApi(request, cookie!, projectId, "Analyst");

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("No providers match role — placeholder shown, new-provider fields hidden", async () => {
        // Provider dropdown has "Select a provider..." placeholder
        await expect(page.locator("#wizProviderSelect")).toBeVisible();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden();
      });

      await test.step("Select new provider, fill fields with existing credential", async () => {
        await page.locator("#wizProviderSelect").selectOption("__new__");
        await expect(page.locator("#wizNewProviderFields")).toBeVisible();
        await page.locator("#wizProvLabel").fill("My New Provider");
        // Credential dropdown should have the existing credential
        await page.locator("#wizProvCredential").selectOption(cred.id);
        // Wait for model dropdown to try loading
        await page.waitForTimeout(1000);
      });

      await test.step("Model section is visible", async () => {
        await expect(page.locator("#wizModelContainer")).toBeVisible();
      });

      await test.step("Submit creates provider and opens chat", async () => {
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 4. New provider + new credential: free-text model
  // -------------------------------------------------------------------------
  test("New provider + new credential — free-text model input", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizNewCredOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizNewCredProject");

      // Seed: role only (no credential, no provider)
      await createRoleViaApi(request, cookie!, projectId, "Analyst");

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Provider placeholder shown, new-provider fields hidden", async () => {
        // No providers → placeholder "Select a provider..." shown
        await expect(page.locator("#wizProviderSelect")).toBeVisible();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden();
      });

      await test.step("Select new provider → credential placeholder, new-cred fields hidden", async () => {
        await page.locator("#wizProviderSelect").selectOption("__new__");
        await expect(page.locator("#wizNewProviderFields")).toBeVisible();
        // No credentials → placeholder "Select a credential..." shown
        await expect(page.locator("#wizNewCredFields")).toBeHidden();
        // Model hidden until credential chosen
        await expect(page.locator("#wizModelContainer")).toBeHidden();
      });

      await test.step("Select new credential → free-text model appears", async () => {
        await page.locator("#wizProvCredential").selectOption("__new__");
        await expect(page.locator("#wizNewCredFields")).toBeVisible();
        await expect(page.locator("#wizModelContainer")).toBeVisible();
        const modelEl = page.locator("#wizProvModel");
        // Should be a text input, not a select
        await expect(modelEl).toHaveAttribute("type", "text");
      });

      await test.step("Fill all fields and submit", async () => {
        await page.locator("#wizProvLabel").fill("New Provider");
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("New Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizProvModel").fill("llama3");
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 5. Full cold start: __new__ everything
  // -------------------------------------------------------------------------
  test("Full cold start — new role + new provider + new credential", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizColdOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizColdProject");

      // No seeding — completely empty project

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Only __new__ role available, shows name input", async () => {
        expect(await page.locator("#wizRoleSelect").inputValue()).toBe("__new__");
        await expect(page.locator("#wizNewRoleFields")).toBeVisible();
        await expect(page.locator("#wizRoleName")).toHaveValue("Analyst");
      });

      await test.step("Provider section visible with placeholder, fields hidden", async () => {
        await expect(page.locator("#providerSection")).toBeVisible();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden();
      });

      await test.step("Select new provider → credential placeholder shown", async () => {
        await page.locator("#wizProviderSelect").selectOption("__new__");
        await expect(page.locator("#wizNewProviderFields")).toBeVisible();
        await expect(page.locator("#wizNewCredFields")).toBeHidden();
      });

      await test.step("Select new credential → cred fields and model appear", async () => {
        await page.locator("#wizProvCredential").selectOption("__new__");
        await expect(page.locator("#wizNewCredFields")).toBeVisible();
        await expect(page.locator("#wizModelContainer")).toBeVisible();
      });

      await test.step("Fill all fields and submit", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Cold Start Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizProvLabel").fill("Cold Start Provider");
        await page.locator("#wizProvModel").fill("llama3");
        // Role name already "Analyst"
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 6. Provider filtering: providers filtered by role
  // -------------------------------------------------------------------------
  test("Provider filtering — changing role updates provider dropdown", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizFilterOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizFilterProject");

      // Seed: 2 roles, 2 providers each linked to different role
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "filter-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const roleA = await createRoleViaApi(request, cookie!, projectId, "Analyst");
      const roleB = await createRoleViaApi(request, cookie!, projectId, "Developer");
      const provA = await createProviderViaApi(request, cookie!, projectId, {
        label: "Provider for Analyst",
        credential_id: cred.id,
        role_ids: [roleA.id],
      });
      const provB = await createProviderViaApi(request, cookie!, projectId, {
        label: "Provider for Developer",
        credential_id: cred.id,
        role_ids: [roleB.id],
      });

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Analyst selected → only Analyst provider shown", async () => {
        await page.locator("#wizRoleSelect").selectOption(roleA.id);
        // Provider dropdown should have Provider for Analyst + __new__
        const options = await page.locator("#wizProviderSelect option").allTextContents();
        expect(options).toContain("Provider for Analyst");
        expect(options).not.toContain("Provider for Developer");
        expect(options).toContain("+ New provider\u2026");
      });

      await test.step("Switch to Developer → only Developer provider shown", async () => {
        await page.locator("#wizRoleSelect").selectOption(roleB.id);
        const options = await page.locator("#wizProviderSelect option").allTextContents();
        expect(options).toContain("Provider for Developer");
        expect(options).not.toContain("Provider for Analyst");
      });

      await test.step("Switch to __new__ role → all providers shown", async () => {
        await page.locator("#wizRoleSelect").selectOption("__new__");
        const options = await page.locator("#wizProviderSelect option").allTextContents();
        expect(options).toContain("Provider for Analyst");
        expect(options).toContain("Provider for Developer");
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 7. Cancel: returns to CTA
  // -------------------------------------------------------------------------
  test("Cancel — returns to CTA card", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizCancelOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizCancelProject");

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });

      // Open form
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      // Cancel
      await page.locator("#wizardCancelBtn").click();
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 5_000 });
      await expect(page.locator(".startup-form")).toBeHidden();
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 8. CTA hidden after started
  // -------------------------------------------------------------------------
  test("CTA hidden after project started — persists on reload", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizHiddenOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizHiddenProject");

      // Set startup complete via localStorage
      await page.evaluate(
        (id) => localStorage.setItem("orthanc-started-" + id, "true"),
        projectId,
      );

      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      await expect(page.locator(".startup-cta")).toBeHidden();

      // Navigate away and back
      await page.goto(`/#/tenants/${tenantId}/projects`);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      await expect(page.locator(".startup-cta")).toBeHidden();
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 9. Validation error and retry
  // -------------------------------------------------------------------------
  test("Validation — missing API key shows error, retry succeeds", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizValidOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizValidProject");

      // Empty project — cold start
      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Submit without selecting provider shows error", async () => {
        // Provider placeholder is selected — submit should fail
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".startup-error").first()).toBeVisible({ timeout: 3_000 });
      });

      await test.step("Select new provider + new credential, submit with Anthropic (no key) shows error", async () => {
        await page.locator("#wizProviderSelect").selectOption("__new__");
        await page.locator("#wizProvCredential").selectOption("__new__");
        await page.locator("#wizProvLabel").fill("Test Provider");
        // Default credential type is Anthropic which requires API key
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator("#credentialError")).toContainText("API key is required");
      });

      await test.step("Switch to Ollama, fill fields, retry succeeds", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Retry Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizProvModel").fill("llama3");
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });
});
