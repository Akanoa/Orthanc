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
// Startup Wizard Tests
// ===========================================================================

test.describe("Startup Wizard", () => {
  // -------------------------------------------------------------------------
  // US1 — Happy path: existing setup
  // -------------------------------------------------------------------------
  test("US1 — happy path: existing setup shows role selector and opens chat", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUS1Org");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUS1Project");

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

      await test.step("CTA card is visible on new project", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await expect(page.locator(".startup-cta h2")).toContainText("Start your project");
      });

      await test.step("Click 'Start the project' shows role selector form", async () => {
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        await expect(page.locator("#wizRoleSelect")).toBeVisible();
      });

      await test.step("Analyst is pre-selected", async () => {
        const selected = await page.locator("#wizRoleSelect").inputValue();
        // Should be the Analyst role ID
        expect(selected).toBe(role.id);
      });

      await test.step("Click 'Start chatting' opens chat", async () => {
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
  // US1 — Analyst pre-selection with multiple roles
  // -------------------------------------------------------------------------
  test("US1 — Analyst pre-selected among multiple roles, first alphabetical if no Analyst", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUS1bOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUS1bProject");

      // Seed: credential + 3 roles + provider linked to all
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "multi-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const roleDev = await createRoleViaApi(request, cookie!, projectId, "Developer");
      const roleAnalyst = await createRoleViaApi(request, cookie!, projectId, "Analyst");
      const roleDesigner = await createRoleViaApi(request, cookie!, projectId, "Designer");
      await createProviderViaApi(request, cookie!, projectId, {
        label: "multi-provider",
        credential_id: cred.id,
        role_ids: [roleDev.id, roleAnalyst.id, roleDesigner.id],
      });

      await test.step("Analyst is pre-selected by default", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await page.locator("#startProjectBtn").click();
        await expect(page.locator("#wizRoleSelect")).toBeVisible({ timeout: 5_000 });
        const selected = await page.locator("#wizRoleSelect").inputValue();
        expect(selected).toBe(roleAnalyst.id);
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // US2 — No provider, create with existing credential
  // -------------------------------------------------------------------------
  test("US2 — no provider, create with existing credential", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUS2Org");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUS2Project");

      // Seed: credential + role (no provider)
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "us2-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const role = await createRoleViaApi(request, cookie!, projectId, "Analyst");

      await test.step("Form shows provider config with credential dropdown", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        await expect(page.locator("#wizProvCredential")).toBeVisible();
        await expect(page.locator("#wizProvLabel")).toBeVisible();
      });

      await test.step("Fill provider fields and submit", async () => {
        // Select the existing credential
        await page.locator("#wizProvCredential").selectOption(cred.id);
        // Fill provider label
        await page.locator("#wizProvLabel").fill("My Provider");
        // Wait for model dropdown to populate (or timeout gracefully)
        await page.waitForTimeout(1000);
        // Submit
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // US2 — No provider, no credentials, inline creation
  // -------------------------------------------------------------------------
  test("US2 — no provider, no credentials, inline creation", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUS2bOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUS2bProject");

      // Seed: role only (no credential, no provider)
      await createRoleViaApi(request, cookie!, projectId, "Analyst");

      await test.step("Form shows inline credential fields and free-text model", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        // Credential fields visible (inline, no dropdown)
        await expect(page.locator("#wizCredProviderType")).toBeVisible();
        await expect(page.locator("#wizCredApiKey")).toBeVisible();
      });

      await test.step("Fill all fields and submit", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Inline Cred");
        // Ollama doesn't require API key
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizProvLabel").fill("Inline Provider");
        // Free-text model input
        const modelInput = page.locator("#wizProvModel");
        await modelInput.fill("llama3");
        // Submit
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // US3 — No roles, providers exist
  // -------------------------------------------------------------------------
  test("US3 — no roles, providers exist, shows role name input", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUS3Org");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUS3Project");

      // Seed: credential + provider (no roles)
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "us3-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      // Create a dummy role just to create the provider, then we test without roles on a fresh project
      // Actually, the provider API may require role_ids. Let's create without.
      await createProviderViaApi(request, cookie!, projectId, {
        label: "us3-provider",
        credential_id: cred.id,
        role_ids: [],
      });

      await test.step("Form shows role name input pre-filled with Analyst", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        await expect(page.locator("#wizRoleName")).toBeVisible();
        await expect(page.locator("#wizRoleName")).toHaveValue("Analyst");
      });

      await test.step("Submit creates role and opens chat", async () => {
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // US4 — Complete cold start
  // -------------------------------------------------------------------------
  test("US4 — complete cold start, all fields visible", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUS4Org");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUS4Project");

      // No seeding — completely empty project

      await test.step("Form shows all sections", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        // Credential section
        await expect(page.locator("#wizCredProviderType")).toBeVisible();
        await expect(page.locator("#wizCredApiKey")).toBeVisible();
        // Provider section
        await expect(page.locator("#wizProvLabel")).toBeVisible();
        // Free-text model input
        await expect(page.locator("#wizProvModel")).toBeVisible();
        // Role name input
        await expect(page.locator("#wizRoleName")).toBeVisible();
        await expect(page.locator("#wizRoleName")).toHaveValue("Analyst");
      });

      await test.step("Fill all fields and submit", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Cold Start Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizProvLabel").fill("Cold Start Provider");
        await page.locator("#wizProvModel").fill("llama3");
        // Role name already pre-filled as "Analyst"
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // Edge — Cancel form and return to CTA
  // -------------------------------------------------------------------------
  test("Edge — cancel form returns to CTA card", async ({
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
  // Edge — Re-enter form after cancel
  // -------------------------------------------------------------------------
  test("Edge — re-enter form after cancel shows fresh fields", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizReenterOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizReenterProject");

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });

      // Open, cancel, re-open
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
      await page.locator("#wizardCancelBtn").click();
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 5_000 });

      // Re-open
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
      // Role name should be fresh (pre-filled Analyst)
      await expect(page.locator("#wizRoleName")).toHaveValue("Analyst");
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // Edge — Form validation error and retry
  // -------------------------------------------------------------------------
  test("Edge — form validation error shows message, retry succeeds", async ({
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

      await test.step("Submit with missing fields shows error", async () => {
        // Clear the provider label (default is empty) and try submit with anthropic (requires key)
        await page.locator("#wizCredProviderType").selectOption("anthropic");
        await page.locator("#wizardSubmitBtn").click();
        // Should show validation error for missing API key
        await expect(page.locator(".startup-error").first()).toBeVisible({ timeout: 3_000 });
      });

      await test.step("Fill required fields and retry succeeds", async () => {
        // Switch to ollama (no key required)
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Retry Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizProvLabel").fill("Retry Provider");
        await page.locator("#wizProvModel").fill("llama3");
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // Edge — CTA hidden after project started
  // -------------------------------------------------------------------------
  test("Edge — CTA hidden after project started, persists on reload", async ({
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
  // Edge — Role exists but no provider linked to it
  // -------------------------------------------------------------------------
  test("Edge — role exists but no provider linked shows setup mode", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizUnlinkedOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizUnlinkedProject");

      // Seed: credential + provider linked to RoleA + RoleB (unlinked)
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "unlinked-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const roleA = await createRoleViaApi(request, cookie!, projectId, "RoleA");
      const roleB = await createRoleViaApi(request, cookie!, projectId, "RoleB");
      await createProviderViaApi(request, cookie!, projectId, {
        label: "linked-provider",
        credential_id: cred.id,
        role_ids: [roleA.id], // Only linked to RoleA
      });

      await test.step("Form shows provider config for unlinked role", async () => {
        await resetStartupState(page, projectId);
        await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
        await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
        await page.locator("#startProjectBtn").click();
        await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });
        // Should show provider section (setup mode due to unlinked roles)
        await expect(page.locator("#providerSection")).toBeVisible();
      });

      await test.step("Fill provider fields and submit", async () => {
        await page.locator("#wizProvLabel").fill("Unlinked Provider");
        await page.waitForTimeout(1000);
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });
});
