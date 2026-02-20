import { test, expect, Page, Dialog } from "@playwright/test";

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

/** Create a tenant via API and navigate to its project list without full reload. */
async function createTenantAndNavigate(
  page: Page,
  request: any,
  cookie: string,
  tenantName: string,
): Promise<string> {
  const res = await request.post("/api/v1/tenants", {
    headers: { Cookie: `session=${cookie}` },
    data: { name: tenantName },
  });
  expect(res.ok()).toBeTruthy();
  const tenantId = (await res.json()).id;

  // Navigate via hash change (no full reload) to the projects view
  await page.evaluate(
    (id) => {
      window.location.hash = `#/tenants/${id}/projects`;
    },
    tenantId,
  );
  await expect(page.locator("h1")).toContainText(tenantName, {
    timeout: 10_000,
  });

  return tenantId;
}

/** Refresh the current projects view by navigating away and back. */
async function refreshProjectsView(page: Page, tenantId: string) {
  await page.evaluate(() => {
    window.location.hash = "#/tenants";
  });
  await expect(page.locator("h1")).toContainText("My Tenants", {
    timeout: 10_000,
  });
  await page.evaluate(
    (id) => {
      window.location.hash = `#/tenants/${id}/projects`;
    },
    tenantId,
  );
}

/** Create a project via API. */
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

test.describe("Project CRUD UI interactions", () => {
  test("rename project via prompt dialog", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantAndNavigate(
      page,
      request,
      cookie!,
      "Rename UI E2E Org",
    );
    await createProjectViaApi(request, cookie!, tenantId, "Original Name");

    // Refresh the project list to see the API-created project
    await refreshProjectsView(page, tenantId);
    await expect(page.locator(".card-title")).toContainText("Original Name", {
      timeout: 10_000,
    });

    await test.step("Active badge is visible", async () => {
      await expect(page.locator(".badge-active")).toBeVisible();
      await expect(page.locator(".badge-active")).toContainText("Active");
    });

    await test.step("Rename button visible for owner", async () => {
      await expect(page.locator(".rename-btn")).toBeVisible();
    });

    await test.step("Rename via prompt dialog updates the name", async () => {
      // Set up dialog handler before clicking
      page.once("dialog", async (dialog: Dialog) => {
        expect(dialog.type()).toBe("prompt");
        expect(dialog.defaultValue()).toBe("Original Name");
        await dialog.accept("Renamed Via UI");
      });

      await page.locator(".rename-btn").click();

      // Wait for the project list to reload with the new name
      await expect(page.locator(".card-title")).toContainText(
        "Renamed Via UI",
        { timeout: 10_000 },
      );
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("delete project via confirm dialog and show-deleted toggle", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantAndNavigate(
      page,
      request,
      cookie!,
      "Delete UI E2E Org",
    );
    await createProjectViaApi(request, cookie!, tenantId, "Doomed Project");

    await refreshProjectsView(page, tenantId);
    await expect(page.locator(".card-title")).toContainText("Doomed Project", {
      timeout: 10_000,
    });

    await test.step("Delete button visible for owner", async () => {
      await expect(page.locator(".delete-btn")).toBeVisible();
    });

    await test.step("Delete via confirm dialog removes project from list", async () => {
      // Accept the confirm dialog
      page.once("dialog", async (dialog: Dialog) => {
        expect(dialog.type()).toBe("confirm");
        await dialog.accept();
      });

      // The delete also triggers an alert for "pending_deletion" outcome,
      // but with no nodes it returns "deleted" and no alert is shown
      await page.locator(".delete-btn").click();

      // Project should disappear from default listing
      await expect(page.locator(".card")).toHaveCount(0, { timeout: 10_000 });
      await expect(page.locator(".empty-state")).toBeVisible();
    });

    await test.step("Show deleted toggle reveals deleted project", async () => {
      await page.locator("#showDeletedToggle").check();

      // Deleted project should appear with Deleted badge
      await expect(page.locator(".card")).toHaveCount(1, { timeout: 10_000 });
      await expect(page.locator(".card-title")).toContainText("Doomed Project");
      await expect(page.locator(".badge-decommissioned")).toBeVisible();
      await expect(page.locator(".badge-decommissioned")).toContainText(
        "Deleted",
      );
    });

    await test.step("Restore button visible on deleted project", async () => {
      await expect(page.locator(".restore-btn")).toBeVisible();
    });

    await test.step("Restore brings project back to active", async () => {
      await page.locator(".restore-btn").click();

      // After restore, the project should show Active badge
      await expect(page.locator(".badge-active")).toBeVisible({
        timeout: 10_000,
      });
      await expect(page.locator(".card-title")).toContainText("Doomed Project");
    });

    await test.step("Uncheck show-deleted keeps restored project visible", async () => {
      await page.locator("#showDeletedToggle").uncheck();

      // Active project should still be visible
      await expect(page.locator(".card")).toHaveCount(1, { timeout: 10_000 });
      await expect(page.locator(".badge-active")).toBeVisible();
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("cancel delete dialog does not delete project", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantAndNavigate(
      page,
      request,
      cookie!,
      "Cancel Delete UI E2E Org",
    );
    await createProjectViaApi(request, cookie!, tenantId, "Survivor Project");

    await refreshProjectsView(page, tenantId);
    await expect(page.locator(".card-title")).toContainText(
      "Survivor Project",
      { timeout: 10_000 },
    );

    await test.step("Dismiss confirm dialog keeps project", async () => {
      // Dismiss (cancel) the confirm dialog
      page.once("dialog", async (dialog: Dialog) => {
        expect(dialog.type()).toBe("confirm");
        await dialog.dismiss();
      });

      await page.locator(".delete-btn").click();

      // Project should still be there
      await expect(page.locator(".card-title")).toContainText(
        "Survivor Project",
      );
      await expect(page.locator(".badge-active")).toBeVisible();
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("cancel rename dialog does not rename project", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantAndNavigate(
      page,
      request,
      cookie!,
      "Cancel Rename UI E2E Org",
    );
    await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Unchanged Project",
    );

    await refreshProjectsView(page, tenantId);
    await expect(page.locator(".card-title")).toContainText(
      "Unchanged Project",
      { timeout: 10_000 },
    );

    await test.step("Dismiss prompt dialog keeps original name", async () => {
      // Dismiss (cancel) the prompt dialog
      page.once("dialog", async (dialog: Dialog) => {
        expect(dialog.type()).toBe("prompt");
        await dialog.dismiss();
      });

      await page.locator(".rename-btn").click();

      // Name should be unchanged
      await expect(page.locator(".card-title")).toContainText(
        "Unchanged Project",
      );
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("clicking active project card navigates to project detail", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantAndNavigate(
      page,
      request,
      cookie!,
      "Nav UI E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Clickable Project",
    );

    await refreshProjectsView(page, tenantId);
    await expect(page.locator(".card-title")).toContainText(
      "Clickable Project",
      { timeout: 10_000 },
    );

    await test.step("Click on active project card navigates to detail", async () => {
      // Click the card body (not a button)
      await page.locator(".card-title").click();

      // Should navigate to project detail (nodes view)
      await expect(page).toHaveURL(
        new RegExp(`#/tenants/${tenantId}/projects/${projectId}`),
        { timeout: 10_000 },
      );
    });

    await cleanup(cdpSession, authenticatorId);
  });
});
