import { test, expect, Page } from "@playwright/test";

/** Setup a virtual authenticator and register a new account. Returns the CDP session and authenticator ID. */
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

async function cleanup(
  cdpSession: any,
  authenticatorId: string,
) {
  await cdpSession.send("WebAuthn.removeVirtualAuthenticator", {
    authenticatorId,
  });
  await cdpSession.detach();
}

test.describe("Dashboard tenant and project flows", () => {
  test("create tenant, navigate to projects, create project, navigate back, logout", async ({
    page,
    request,
  }) => {
    // Preflight
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    // --- Step 1: Empty tenant list ---
    await test.step("New account sees empty tenant list", async () => {
      await expect(page.locator(".empty-state")).toBeVisible({ timeout: 5_000 });
      await expect(page.locator("#showCreateBtn")).toBeVisible();
    });

    // --- Step 2: Create a tenant ---
    await test.step("Create a new tenant", async () => {
      await page.locator("#showCreateBtn").click();
      await expect(page.locator("#tenantNameInput")).toBeVisible();

      await page.locator("#tenantNameInput").fill("Test Org");
      await page.locator("#createBtn").click();

      // Should navigate to project list for the new tenant
      await expect(page.locator("h1")).toContainText("Test Org", {
        timeout: 10_000,
      });
    });

    // --- Step 3: Empty project list ---
    await test.step("New tenant has empty project list", async () => {
      await expect(page.locator(".empty-state")).toBeVisible({ timeout: 5_000 });
      await expect(page.locator("#showCreateProjectBtn")).toBeVisible();
    });

    // --- Step 4: Create a project ---
    await test.step("Create a new project", async () => {
      await page.locator("#showCreateProjectBtn").click();
      await expect(page.locator("#projectNameInput")).toBeVisible();

      await page.locator("#projectNameInput").fill("My Project");
      await page.locator("#createProjectBtn").click();

      // Project should appear in the list
      await expect(page.locator(".card-title")).toContainText("My Project", {
        timeout: 10_000,
      });
    });

    // --- Step 5: Navigate back to tenants ---
    await test.step("Navigate back to tenant list", async () => {
      await page.locator("#backBtn").click();

      await expect(page.locator("h1")).toContainText("My Tenants", {
        timeout: 5_000,
      });

      // The tenant we created should appear
      await expect(page.locator(".card-title")).toContainText("Test Org");
      // Owner badge should be visible
      await expect(page.locator(".badge-owner")).toBeVisible();
    });

    // --- Step 6: Click into tenant again ---
    await test.step("Navigate back into tenant project list", async () => {
      await page.locator(".card").first().click();

      await expect(page.locator("h1")).toContainText("Test Org", {
        timeout: 5_000,
      });
      await expect(page.locator(".card-title")).toContainText("My Project");
    });

    // --- Step 7: Logout ---
    await test.step("Navigate back and logout", async () => {
      await page.locator("#backBtn").click();
      await expect(page.locator("#logoutBtn")).toBeVisible({ timeout: 5_000 });

      await page.locator("#logoutBtn").click();

      // Should return to login view
      await expect(page.locator("#registerBtn")).toBeVisible({ timeout: 5_000 });
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("tenant name validation rejects empty name", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    await page.locator("#showCreateBtn").click();
    await page.locator("#createBtn").click();

    // Should show validation error
    await expect(page.locator("#create-error")).toContainText(
      "cannot be empty",
      { timeout: 5_000 },
    );

    await cleanup(cdpSession, authenticatorId);
  });
});
