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

async function navigateToProjectDetail(
  page: Page,
  tenantId: string,
  projectId: string,
) {
  await page.evaluate(
    ({ tid, pid }) => {
      window.location.hash = `#/tenants/${tid}/projects/${pid}/settings`;
    },
    { tid: tenantId, pid: projectId },
  );
  // Wait for the Git Repositories heading to appear
  await expect(
    page.getByRole("heading", { name: /Git Repositories/ }),
  ).toBeVisible({
    timeout: 10_000,
  });
}

// ===========================================================================
// T006: Section collapse/expand E2E
// ===========================================================================

test.describe("Foldable project sections", () => {
  test("collapse and expand sections independently", async ({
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
      "Foldable E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Foldable Project",
    );

    await navigateToProjectDetail(page, tenantId, projectId);

    // All 3 sections should be collapsed by default
    await test.step("All sections collapsed by default with right chevrons", async () => {
      const sections = page.locator(".section[data-section]");
      await expect(sections).toHaveCount(3);

      for (const key of ["repos", "ai", "nodes"]) {
        const section = page.locator(`.section[data-section="${key}"]`);
        await expect(section).toHaveClass(/collapsed/);
        const chevron = section.locator(".section-chevron");
        await expect(chevron).toHaveText("▸");
      }
    });

    // Expand Git Repositories
    await test.step("Expand Git Repositories section", async () => {
      const header = page.locator('.section[data-section="repos"] .section-header');
      await header.click();

      const section = page.locator('.section[data-section="repos"]');
      await expect(section).not.toHaveClass(/collapsed/);

      const chevron = section.locator(".section-chevron");
      await expect(chevron).toHaveText("▾");
    });

    // Other sections remain collapsed
    await test.step("Other sections remain collapsed", async () => {
      const aiSection = page.locator('.section[data-section="ai"]');
      await expect(aiSection).toHaveClass(/collapsed/);

      const nodesSection = page.locator('.section[data-section="nodes"]');
      await expect(nodesSection).toHaveClass(/collapsed/);
    });

    // Collapse Git Repositories back
    await test.step("Collapse Git Repositories section back", async () => {
      const header = page.locator('.section[data-section="repos"] .section-header');
      await header.click();

      const section = page.locator('.section[data-section="repos"]');
      await expect(section).toHaveClass(/collapsed/);

      const chevron = section.locator(".section-chevron");
      await expect(chevron).toHaveText("▸");
    });

    await cleanup(cdpSession, authenticatorId);
  });

  // ===========================================================================
  // T007: Persistence E2E
  // ===========================================================================

  test("section collapse state persists across navigation", async ({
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
      "Persist E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Persist Project",
    );

    await navigateToProjectDetail(page, tenantId, projectId);

    // Expand AI Providers section (default is collapsed)
    await test.step("Expand AI Providers section", async () => {
      const header = page.locator('.section[data-section="ai"] .section-header');
      await header.click();

      const section = page.locator('.section[data-section="ai"]');
      await expect(section).not.toHaveClass(/collapsed/);
    });

    // Navigate away to projects list
    await test.step("Navigate away and back", async () => {
      // Back button in settings goes to chat, then back to projects
      await page.locator("#backBtn").click();
      await expect(page.locator(".chat-container")).toBeVisible({ timeout: 5_000 });
      await page.locator("#chatBackBtn").click();
      await expect(page.locator("h1")).toContainText("Persist E2E Org", {
        timeout: 5_000,
      });

      // Navigate back to the same project settings
      await navigateToProjectDetail(page, tenantId, projectId);
    });

    // Verify expand state persisted
    await test.step("AI Providers section is still expanded after navigation", async () => {
      const aiSection = page.locator('.section[data-section="ai"]');
      await expect(aiSection).not.toHaveClass(/collapsed/);

      // Other sections should still be collapsed (default)
      const reposSection = page.locator('.section[data-section="repos"]');
      await expect(reposSection).toHaveClass(/collapsed/);

      const nodesSection = page.locator('.section[data-section="nodes"]');
      await expect(nodesSection).toHaveClass(/collapsed/);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  // ===========================================================================
  // T008: Item count E2E
  // ===========================================================================

  test("collapsed section shows item count", async ({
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
      "Count E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Count Project",
    );

    // Add a repository via API
    const addRepoRes = await request.post(
      `/api/v1/projects/${projectId}/repositories`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "test-repo",
          repository_url: "https://github.com/example/repo.git",
          credential_type: "HTTPS",
          username: "user",
          token: "ghp_test",
        },
      },
    );
    expect(addRepoRes.status()).toBe(201);

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Section heading shows item count", async () => {
      const countEl = page.locator('.section[data-section="repos"] .section-count');
      await expect(countEl).toContainText("(1)");

      // AI providers should show (0) since none configured
      const aiCount = page.locator('.section[data-section="ai"] .section-count');
      await expect(aiCount).toContainText("(0)");
    });

    await cleanup(cdpSession, authenticatorId);
  });

  // ===========================================================================
  // T009: Form cancellation on collapse E2E
  // ===========================================================================

  test("collapsing a section cancels open form", async ({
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
      "FormCancel E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "FormCancel Project",
    );

    await navigateToProjectDetail(page, tenantId, projectId);

    // Expand Git Repositories section first (default is collapsed)
    await test.step("Expand Git Repositories section", async () => {
      const header = page.locator('.section[data-section="repos"] .section-header');
      await header.click();
      const section = page.locator('.section[data-section="repos"]');
      await expect(section).not.toHaveClass(/collapsed/);
    });

    // Open the Add Repository form
    await test.step("Open Add Repository form", async () => {
      await expect(page.locator("#showAddRepoBtn")).toBeVisible({ timeout: 10_000 });
      await page.locator("#showAddRepoBtn").click();
      await expect(page.locator("#add-repo-form")).not.toHaveClass(/hidden/);
      await expect(page.locator("#showAddRepoBtn")).toHaveClass(/hidden/);
    });

    // Collapse the Git Repositories section
    await test.step("Collapse section with open form", async () => {
      const header = page.locator('.section[data-section="repos"] .section-header');
      await header.click();

      const section = page.locator('.section[data-section="repos"]');
      await expect(section).toHaveClass(/collapsed/);
    });

    // Expand section and verify form is closed
    await test.step("Expand section - form should be cancelled", async () => {
      const header = page.locator('.section[data-section="repos"] .section-header');
      await header.click();

      const section = page.locator('.section[data-section="repos"]');
      await expect(section).not.toHaveClass(/collapsed/);

      // Form should be hidden (cancelled)
      await expect(page.locator("#add-repo-form")).toHaveClass(/hidden/);
      // Add button should be visible again
      await expect(page.locator("#showAddRepoBtn")).not.toHaveClass(/hidden/);
    });

    await cleanup(cdpSession, authenticatorId);
  });
});
