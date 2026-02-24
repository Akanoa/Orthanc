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

/** Fetch seeded roles for a project (auto-created on project creation). */
async function listRolesViaApi(
  request: any,
  cookie: string,
  projectId: string,
): Promise<{ id: string; label: string; [key: string]: any }[]> {
  const res = await request.get(
    `/api/v1/projects/${projectId}/agent-roles`,
    { headers: { Cookie: `session=${cookie}` } },
  );
  expect(res.ok()).toBeTruthy();
  return await res.json();
}

/** Find a seeded role by label. */
async function findRoleByLabel(
  request: any,
  cookie: string,
  projectId: string,
  label: string,
): Promise<{ id: string; label: string; [key: string]: any }> {
  const roles = await listRolesViaApi(request, cookie, projectId);
  const match = roles.find((r) => r.label === label);
  expect(match).toBeTruthy();
  return match!;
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

async function createEnrollmentTokenViaApi(
  request: any,
  cookie: string,
  projectId: string,
): Promise<{ tokenId: string; tokenSecret: string }> {
  const res = await request.post(
    `/api/v1/projects/${projectId}/enrollment-tokens`,
    {
      headers: { Cookie: `session=${cookie}` },
      data: {},
    },
  );
  expect(res.status()).toBe(201);
  const body = await res.json();
  return { tokenId: body.id, tokenSecret: body.tokenSecret };
}

/** Bypass the enrollment gate for tests that focus on role/provider steps. */
async function bypassEnrollmentGate(page: Page) {
  await page.evaluate(() => {
    (window as any).__orthanc_test.skipEnrollmentCheck = true;
  });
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

      // Use seeded "Analyst" role (auto-created on project creation)
      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");

      // Seed: credential + provider linked to the seeded role
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "test-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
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
        await bypassEnrollmentGate(page);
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

      await test.step("New provider fields are hidden for existing provider", async () => {
        await expect(page.locator("#wizNewProviderFields")).toBeHidden();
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

      // Use seeded "Developer" role + credential + provider
      const devRole = await findRoleByLabel(request, cookie!, projectId, "Developer");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "nr-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      await createProviderViaApi(request, cookie!, projectId, {
        label: "nr-provider",
        credential_id: cred.id,
        role_ids: [devRole.id],
      });

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await bypassEnrollmentGate(page);
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Select __new__ role shows name input", async () => {
        await page.locator("#wizRoleSelect").selectOption("__new__");
        await expect(page.locator("#wizNewRoleFields")).toBeVisible();
        // Name input is empty (placeholder only, no pre-fill to avoid clash with seeded roles)
        await expect(page.locator("#wizRoleName")).toHaveValue("");
      });

      await test.step("Provider dropdown shows all providers for new role", async () => {
        // For new role, all providers are shown
        const providerVal = await page.locator("#wizProviderSelect").inputValue();
        expect(providerVal).not.toBe("__new__");
      });

      await test.step("Submit creates role and links to provider, opens chat", async () => {
        // Use a unique name that doesn't clash with seeded roles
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

      // Seed: credential only (seeded roles exist but no provider linked to them)
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "np-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await bypassEnrollmentGate(page);
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("No providers match role — placeholder shown, new-provider fields hidden", async () => {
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

      await test.step("Model section visible with free-text fallback (unreachable cred)", async () => {
        await expect(page.locator("#wizModelContainer")).toBeVisible();
        // Unreachable credential → models API returns empty → free-text input
        const modelEl = page.locator("#wizProvModel");
        await expect(modelEl).toBeVisible();
        await expect(modelEl).toHaveAttribute("type", "text", { timeout: 5_000 });
        await modelEl.fill("claude-sonnet-4-5-20250514");
      });

      await test.step("Create Provider and start chatting", async () => {
        await page.locator("#wizCreateProviderBtn").click();
        // Provider created → dropdown updated, new-provider fields hidden
        await expect(page.locator("#wizNewProviderFields")).toBeHidden({ timeout: 5_000 });
        const providerVal = await page.locator("#wizProviderSelect").inputValue();
        expect(providerVal).not.toBe("__new__");
        // Now start chatting
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 4. New provider + new credential: create cred first, then provider
  // -------------------------------------------------------------------------
  test("New provider + new credential — create credential then provider", async ({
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

      // Seeded roles exist, no credentials, no providers

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await bypassEnrollmentGate(page);
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Provider placeholder shown, new-provider fields hidden", async () => {
        await expect(page.locator("#wizProviderSelect")).toBeVisible();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden();
      });

      await test.step("Select new provider → credential placeholder, new-cred fields hidden", async () => {
        await page.locator("#wizProviderSelect").selectOption("__new__");
        await expect(page.locator("#wizNewProviderFields")).toBeVisible();
        await expect(page.locator("#wizNewCredFields")).toBeHidden();
        // Model hidden until credential is created
        await expect(page.locator("#wizModelContainer")).toBeHidden();
      });

      await test.step("Select new credential → cred fields and Create Credential button appear", async () => {
        await page.locator("#wizProvCredential").selectOption("__new__");
        await expect(page.locator("#wizNewCredFields")).toBeVisible();
        await expect(page.locator("#wizCreateCredBtn")).toBeVisible();
        // Model still hidden — credential not saved yet
        await expect(page.locator("#wizModelContainer")).toBeHidden();
      });

      await test.step("Fill credential fields and create credential", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("New Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizCreateCredBtn").click();
        // Credential created → cred fields hidden, model appears
        await expect(page.locator("#wizNewCredFields")).toBeHidden({ timeout: 5_000 });
        await expect(page.locator("#wizModelContainer")).toBeVisible();
        // Unreachable Ollama → free-text fallback
        const modelEl = page.locator("#wizProvModel");
        await expect(modelEl).toHaveAttribute("type", "text", { timeout: 5_000 });
        await modelEl.fill("llama3");
      });

      await test.step("Fill provider and create, then start chatting", async () => {
        await page.locator("#wizProvLabel").fill("New Provider");
        await page.locator("#wizCreateProviderBtn").click();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden({ timeout: 5_000 });
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 5. Cold start (no credentials/providers — seeded roles always exist)
  // -------------------------------------------------------------------------
  test("Cold start — seeded roles, new provider + new credential", async ({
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

      // No additional seeding — project has seeded roles but no credentials/providers

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await bypassEnrollmentGate(page);
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Analyst role is pre-selected from seeded roles", async () => {
        const roleSelect = page.locator("#wizRoleSelect");
        const selectedText = await roleSelect.locator("option:checked").textContent();
        expect(selectedText).toBe("Analyst");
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

      await test.step("Select new credential → cred fields appear, model hidden", async () => {
        await page.locator("#wizProvCredential").selectOption("__new__");
        await expect(page.locator("#wizNewCredFields")).toBeVisible();
        await expect(page.locator("#wizModelContainer")).toBeHidden();
      });

      await test.step("Create credential → model appears as free-text", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Cold Start Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizCreateCredBtn").click();
        await expect(page.locator("#wizNewCredFields")).toBeHidden({ timeout: 5_000 });
        await expect(page.locator("#wizModelContainer")).toBeVisible();
        // Unreachable Ollama → free-text fallback
        const modelEl = page.locator("#wizProvModel");
        await expect(modelEl).toHaveAttribute("type", "text", { timeout: 5_000 });
        await modelEl.fill("llama3");
      });

      await test.step("Create provider and start chatting", async () => {
        await page.locator("#wizProvLabel").fill("Cold Start Provider");
        await page.locator("#wizCreateProviderBtn").click();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden({ timeout: 5_000 });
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

      // Use seeded roles
      const roleAnalyst = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const roleDev = await findRoleByLabel(request, cookie!, projectId, "Developer");

      // Seed: credential + 2 providers each linked to different role
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "filter-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      await createProviderViaApi(request, cookie!, projectId, {
        label: "Provider for Analyst",
        credential_id: cred.id,
        role_ids: [roleAnalyst.id],
      });
      await createProviderViaApi(request, cookie!, projectId, {
        label: "Provider for Developer",
        credential_id: cred.id,
        role_ids: [roleDev.id],
      });

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await bypassEnrollmentGate(page);
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Analyst selected → only Analyst provider shown", async () => {
        await page.locator("#wizRoleSelect").selectOption(roleAnalyst.id);
        // Provider dropdown should have Provider for Analyst + __new__
        const options = await page.locator("#wizProviderSelect option").allTextContents();
        expect(options).toContain("Provider for Analyst");
        expect(options).not.toContain("Provider for Developer");
        expect(options).toContain("+ New provider\u2026");
      });

      await test.step("Switch to Developer → only Developer provider shown", async () => {
        await page.locator("#wizRoleSelect").selectOption(roleDev.id);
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
  // 9. Validation errors
  // -------------------------------------------------------------------------
  test("Validation — missing provider shows error, create flow works", async ({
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

      // Seeded roles exist, no credentials/providers
      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });
      await bypassEnrollmentGate(page);
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Submit button disabled without provider", async () => {
        // Provider placeholder is selected — button should be disabled
        await expect(page.locator("#wizardSubmitBtn")).toBeDisabled();
      });

      await test.step("Submit button still disabled with __new__ provider", async () => {
        await page.locator("#wizProviderSelect").selectOption("__new__");
        await expect(page.locator("#wizardSubmitBtn")).toBeDisabled();
      });

      await test.step("Create credential with missing API key shows error", async () => {
        await page.locator("#wizProvCredential").selectOption("__new__");
        // Default type is Anthropic which requires API key
        await page.locator("#wizCreateCredBtn").click();
        await expect(page.locator("#credentialError")).toContainText("API key is required");
      });

      await test.step("Switch to Ollama, create credential, create provider, start chatting", async () => {
        await page.locator("#wizCredProviderType").selectOption("ollama");
        await page.locator("#wizCredLabel").fill("Retry Cred");
        await page.locator("#wizCredEndpoint").fill("http://localhost:11434");
        await page.locator("#wizCreateCredBtn").click();
        await expect(page.locator("#wizNewCredFields")).toBeHidden({ timeout: 5_000 });
        await expect(page.locator("#wizModelContainer")).toBeVisible();
        // Free-text fallback for unreachable credential
        const modelEl = page.locator("#wizProvModel");
        await expect(modelEl).toHaveAttribute("type", "text", { timeout: 5_000 });
        await modelEl.fill("llama3");
        await page.locator("#wizProvLabel").fill("Retry Provider");
        await page.locator("#wizCreateProviderBtn").click();
        await expect(page.locator("#wizNewProviderFields")).toBeHidden({ timeout: 5_000 });
        await expect(page.locator("#wizardSubmitBtn")).toBeEnabled();
        await page.locator("#wizardSubmitBtn").click();
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 10. Enrollment: shows enrollment section with generate token button
  // -------------------------------------------------------------------------
  test("Enrollment — shows enrollment section with generate token button when no nodes exist", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizEnrollOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizEnrollProject");

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });

      // Do NOT bypass enrollment — this test verifies enrollment UI
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Enrollment section visible with generate token button", async () => {
        await expect(page.locator("#enrollmentSection")).toBeVisible();
        await expect(page.locator("#wizGenTokenBtn")).toBeVisible();
        await expect(page.locator("#enrollmentStatus")).toContainText("No nodes enrolled");
      });

      await test.step("Role and provider sections are hidden", async () => {
        await expect(page.locator("#roleSection")).toBeHidden();
        await expect(page.locator("#providerSection")).toBeHidden();
      });

      await test.step("Submit button is disabled", async () => {
        await expect(page.locator("#wizardSubmitBtn")).toBeDisabled();
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 11. Enrollment: generates token and displays command with copy button
  // -------------------------------------------------------------------------
  test("Enrollment — generates token and displays enrollment command", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizTokenOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizTokenProject");

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });

      // Do NOT bypass enrollment
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Click generate token", async () => {
        await page.locator("#wizGenTokenBtn").click();
        // Wait for token result to appear
        await expect(page.locator("#wizTokenResult")).toBeVisible({ timeout: 10_000 });
      });

      await test.step("Token secret and enrollment command displayed", async () => {
        await expect(page.locator("#wizTokenSecret")).toBeVisible();
        const tokenSecret = await page.locator("#wizTokenSecret").textContent();
        expect(tokenSecret).toBeTruthy();
        expect(tokenSecret!.length).toBeGreaterThan(0);

        const enrollCommand = await page.locator("#wizEnrollCommand").textContent();
        expect(enrollCommand).toContain("orthanc-agent enroll");
        expect(enrollCommand).toContain("--token");
        expect(enrollCommand).toContain("--control-plane-url");
      });

      await test.step("Copy button and waiting indicator visible", async () => {
        await expect(page.locator("#wizCopyCommandBtn")).toBeVisible();
        await expect(page.locator("#wizPollingIndicator")).toBeVisible();
        await expect(page.locator("#wizPollingIndicator")).toContainText("Waiting for node enrollment");
      });

      await test.step("Submit button still disabled (no enrolled node)", async () => {
        await expect(page.locator("#wizardSubmitBtn")).toBeDisabled();
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 12. Enrollment: submit disabled without enrolled nodes despite valid role/provider
  // -------------------------------------------------------------------------
  test("Enrollment gate — submit disabled without enrolled nodes even with seeded role and provider", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "WizGateOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "WizGateProject");

      // Seed: role + credential + provider (but NO nodes)
      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "gate-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      await createProviderViaApi(request, cookie!, projectId, {
        label: "gate-provider",
        credential_id: cred.id,
        role_ids: [role.id],
      });

      await resetStartupState(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".startup-cta")).toBeVisible({ timeout: 10_000 });

      // Do NOT bypass enrollment — verify the gate works
      await page.locator("#startProjectBtn").click();
      await expect(page.locator(".startup-form")).toBeVisible({ timeout: 5_000 });

      await test.step("Enrollment section shown, role/provider hidden", async () => {
        await expect(page.locator("#enrollmentSection")).toBeVisible();
        await expect(page.locator("#roleSection")).toBeHidden();
        await expect(page.locator("#providerSection")).toBeHidden();
      });

      await test.step("Submit button disabled despite valid role/provider data existing", async () => {
        await expect(page.locator("#wizardSubmitBtn")).toBeDisabled();
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });
});
