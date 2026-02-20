import { test, expect, Page } from "@playwright/test";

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

test.describe("Project CRUD lifecycle", () => {
  test("rename, soft-delete, restore full lifecycle via API", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    let tenantId: string;
    let projectId: string;

    // Step 1: Create tenant
    await test.step("Create tenant", async () => {
      const res = await request.post("/api/v1/tenants", {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Project CRUD E2E Org" },
      });
      expect(res.ok()).toBeTruthy();
      tenantId = (await res.json()).id;
    });

    // Step 2: Create project
    await test.step("Create project with ACTIVE status", async () => {
      const res = await request.post(
        `/api/v1/tenants/${tenantId!}/projects`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: { name: "E2E CRUD Project" },
        },
      );
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      projectId = body.id;
      expect(body.name).toBe("E2E CRUD Project");
      expect(body.status).toBe("ACTIVE");
      expect(body.deletedAt).toBeNull();
      expect(body.deletionRequestedAt).toBeNull();
    });

    // Step 3: Rename project
    await test.step("Rename project", async () => {
      const res = await request.put(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Renamed Project" },
      });
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.name).toBe("Renamed Project");
      expect(body.status).toBe("ACTIVE");
    });

    // Step 4: Get project to verify rename
    await test.step("Get project reflects new name", async () => {
      const res = await request.get(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
      });
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.name).toBe("Renamed Project");
    });

    // Step 5: List projects shows the project
    await test.step("List projects includes the project", async () => {
      const res = await request.get(
        `/api/v1/tenants/${tenantId!}/projects`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const projects = await res.json();
      expect(projects.length).toBe(1);
      expect(projects[0].name).toBe("Renamed Project");
    });

    // Step 6: Delete project (no nodes → immediate soft-delete)
    await test.step("Delete project returns deleted outcome", async () => {
      const res = await request.delete(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
      });
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.outcome).toBe("deleted");
      expect(body.drainingNodeCount).toBe(0);
    });

    // Step 7: Project is gone from default listing
    await test.step("Deleted project hidden from default listing", async () => {
      const res = await request.get(
        `/api/v1/tenants/${tenantId!}/projects`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const projects = await res.json();
      expect(projects.length).toBe(0);
    });

    // Step 8: Project visible with include_deleted
    await test.step(
      "Deleted project visible with include_deleted=true",
      async () => {
        const res = await request.get(
          `/api/v1/tenants/${tenantId!}/projects?include_deleted=true`,
          {
            headers: { Cookie: `session=${cookie}` },
          },
        );
        expect(res.ok()).toBeTruthy();
        const projects = await res.json();
        expect(projects.length).toBe(1);
        expect(projects[0].status).toBe("DELETED");
        expect(projects[0].deletedAt).not.toBeNull();
      },
    );

    // Step 9: Get project still works (shows DELETED)
    await test.step("Get deleted project shows DELETED status", async () => {
      const res = await request.get(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
      });
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.status).toBe("DELETED");
      expect(body.deletedAt).not.toBeNull();
    });

    // Step 10: Rename rejected for deleted project
    await test.step("Rename rejected for DELETED project", async () => {
      const res = await request.put(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Should Fail" },
      });
      expect(res.status()).toBe(409);
    });

    // Step 11: Restore project
    await test.step("Restore project to ACTIVE", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId!}/restore`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.status).toBe("ACTIVE");
      expect(body.deletedAt).toBeNull();
      expect(body.deletionRequestedAt).toBeNull();
    });

    // Step 12: Project back in listing
    await test.step(
      "Restored project appears in default listing",
      async () => {
        const res = await request.get(
          `/api/v1/tenants/${tenantId!}/projects`,
          {
            headers: { Cookie: `session=${cookie}` },
          },
        );
        expect(res.ok()).toBeTruthy();
        const projects = await res.json();
        expect(projects.length).toBe(1);
        expect(projects[0].status).toBe("ACTIVE");
      },
    );

    // Step 13: Rename works again after restore
    await test.step("Rename works after restore", async () => {
      const res = await request.put(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Restored And Renamed" },
      });
      expect(res.ok()).toBeTruthy();
      expect((await res.json()).name).toBe("Restored And Renamed");
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("name reuse after deletion", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    let tenantId: string;

    await test.step("Setup tenant", async () => {
      const res = await request.post("/api/v1/tenants", {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Name Reuse E2E Org" },
      });
      expect(res.ok()).toBeTruthy();
      tenantId = (await res.json()).id;
    });

    await test.step(
      "Create project, delete it, create new one with same name",
      async () => {
        // Create
        const createRes = await request.post(
          `/api/v1/tenants/${tenantId!}/projects`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { name: "Reusable Name" },
          },
        );
        expect(createRes.ok()).toBeTruthy();
        const projectId = (await createRes.json()).id;

        // Delete
        const deleteRes = await request.delete(
          `/api/v1/projects/${projectId}`,
          {
            headers: { Cookie: `session=${cookie}` },
          },
        );
        expect(deleteRes.ok()).toBeTruthy();

        // Create again with same name
        const recreateRes = await request.post(
          `/api/v1/tenants/${tenantId!}/projects`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { name: "Reusable Name" },
          },
        );
        expect(recreateRes.ok()).toBeTruthy();
        expect((await recreateRes.json()).name).toBe("Reusable Name");
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("restore rejected when name conflicts", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    let tenantId: string;

    await test.step("Setup tenant", async () => {
      const res = await request.post("/api/v1/tenants", {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Restore Conflict E2E Org" },
      });
      expect(res.ok()).toBeTruthy();
      tenantId = (await res.json()).id;
    });

    await test.step(
      "Delete project, create new with same name, restore fails",
      async () => {
        // Create and delete
        const createRes = await request.post(
          `/api/v1/tenants/${tenantId!}/projects`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { name: "Conflict Name" },
          },
        );
        expect(createRes.ok()).toBeTruthy();
        const deletedProjectId = (await createRes.json()).id;

        await request.delete(`/api/v1/projects/${deletedProjectId}`, {
          headers: { Cookie: `session=${cookie}` },
        });

        // Create new project with same name
        const newRes = await request.post(
          `/api/v1/tenants/${tenantId!}/projects`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { name: "Conflict Name" },
          },
        );
        expect(newRes.ok()).toBeTruthy();

        // Restore should fail (name conflict)
        const restoreRes = await request.post(
          `/api/v1/projects/${deletedProjectId}/restore`,
          {
            headers: { Cookie: `session=${cookie}` },
          },
        );
        expect(restoreRes.status()).toBe(409);
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("validation rejects empty and overlong names", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    let tenantId: string;
    let projectId: string;

    await test.step("Setup tenant and project", async () => {
      const tenantRes = await request.post("/api/v1/tenants", {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "Validation E2E Org" },
      });
      expect(tenantRes.ok()).toBeTruthy();
      tenantId = (await tenantRes.json()).id;

      const projRes = await request.post(
        `/api/v1/tenants/${tenantId!}/projects`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: { name: "Valid Project" },
        },
      );
      expect(projRes.ok()).toBeTruthy();
      projectId = (await projRes.json()).id;
    });

    await test.step("Reject rename to empty name", async () => {
      const res = await request.put(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "   " },
      });
      expect(res.status()).toBe(409);
    });

    await test.step("Reject rename to overlong name", async () => {
      const res = await request.put(`/api/v1/projects/${projectId!}`, {
        headers: { Cookie: `session=${cookie}` },
        data: { name: "a".repeat(256) },
      });
      expect(res.status()).toBe(409);
    });

    await cleanup(cdpSession, authenticatorId);
  });
});
