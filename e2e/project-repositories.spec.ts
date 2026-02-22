import { test, expect, Page, Dialog } from "@playwright/test";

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

/** Create a tenant via API. */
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

// ===========================================================================
// T017: Repository CRUD via REST API
// ===========================================================================

test.describe("Project repository CRUD via API", () => {
  test("full HTTPS repository lifecycle: add, list, update, remove", async ({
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
      "Repo CRUD E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Repo CRUD Project",
    );

    let repoId: string;

    // Step 1: Add HTTPS repository
    await test.step("Add HTTPS repository returns 201", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "main-repo",
            repository_url: "https://github.com/example/repo.git",
            credential_type: "HTTPS",
            username: "deploy-user",
            token: "ghp_secret_token_12345",
          },
        },
      );
      expect(res.status()).toBe(201);
      const body = await res.json();
      repoId = body.id;
      expect(body.label).toBe("main-repo");
      expect(body.repository_url).toBe(
        "https://github.com/example/repo.git",
      );
      expect(body.credential_type).toBe("HTTPS");
      expect(body.username).toBe("deploy-user");
      // Token must NOT be returned in the response
      expect(body.token).toBeUndefined();
    });

    // Step 2: List repositories
    await test.step("List repositories returns the added repo", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(1);
      expect(repos[0].label).toBe("main-repo");
      expect(repos[0].username).toBe("deploy-user");
      // Token must not leak in list either
      expect(repos[0].token).toBeUndefined();
    });

    // Step 3: Update repository (with new credentials)
    await test.step("Update repository label and URL", async () => {
      const res = await request.put(
        `/api/v1/projects/${projectId}/repositories/${repoId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "updated-repo",
            repository_url: "https://gitlab.com/example/updated.git",
            credential_type: "HTTPS",
            username: "new-user",
            token: "glpat_new_token_67890",
          },
        },
      );
      expect(res.ok()).toBeTruthy();
      const body = await res.json();
      expect(body.label).toBe("updated-repo");
      expect(body.repository_url).toBe(
        "https://gitlab.com/example/updated.git",
      );
      expect(body.username).toBe("new-user");
    });

    // Step 4: Update without re-entering token (should preserve existing)
    await test.step(
      "Update label without token preserves credentials",
      async () => {
        const res = await request.put(
          `/api/v1/projects/${projectId}/repositories/${repoId!}`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: {
              label: "renamed-repo",
              repository_url: "https://gitlab.com/example/updated.git",
              credential_type: "HTTPS",
              username: "new-user",
            },
          },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        expect(body.label).toBe("renamed-repo");
        expect(body.username).toBe("new-user");
      },
    );

    // Step 5: Verify update persisted
    await test.step("List reflects updated repository", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(1);
      expect(repos[0].label).toBe("renamed-repo");
    });

    // Step 5: Remove repository
    await test.step("Remove repository returns 204", async () => {
      const res = await request.delete(
        `/api/v1/projects/${projectId}/repositories/${repoId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.status()).toBe(204);
    });

    // Step 6: Verify removal
    await test.step("List returns empty after removal", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(0);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("add SSH repository and verify fingerprint in list", async ({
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
      "SSH Repo E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH Repo Project",
    );

    await test.step("Add SSH repository", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "ssh-deploy",
            repository_url: "git@github.com:example/repo.git",
            credential_type: "SSH",
            private_key:
              "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
          },
        },
      );
      expect(res.status()).toBe(201);
      const body = await res.json();
      expect(body.label).toBe("ssh-deploy");
      expect(body.credential_type).toBe("SSH");
      // SSH key fingerprint should be present (SHA256: prefix)
      expect(body.ssh_key_fingerprint).toBeDefined();
      expect(body.ssh_key_fingerprint).toMatch(/^SHA256:/);
      // Private key must NOT be returned
      expect(body.private_key).toBeUndefined();
    });

    await test.step("List shows SSH fingerprint", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(1);
      expect(repos[0].ssh_key_fingerprint).toMatch(/^SHA256:/);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("duplicate label is rejected with 409", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "Dup Label E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Dup Label Project",
    );

    const repoData = {
      label: "same-label",
      repository_url: "https://github.com/example/repo.git",
      credential_type: "HTTPS",
      username: "user",
      token: "token123",
    };

    await test.step("First add succeeds", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: repoData,
        },
      );
      expect(res.status()).toBe(201);
    });

    await test.step("Second add with same label returns 409", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: { ...repoData, repository_url: "https://other.com/repo.git" },
        },
      );
      expect(res.status()).toBe(409);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("invalid URL is rejected with 400", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "Invalid URL E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Invalid URL Project",
    );

    await test.step("http:// URL rejected", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "bad-url",
            repository_url: "http://insecure.com/repo.git",
            credential_type: "HTTPS",
            username: "user",
            token: "token",
          },
        },
      );
      expect(res.status()).toBe(400);
    });

    await test.step("file:// URL rejected", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "local-file",
            repository_url: "file:///etc/passwd",
            credential_type: "HTTPS",
            username: "user",
            token: "token",
          },
        },
      );
      expect(res.status()).toBe(400);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("non-member gets 404 on repository operations", async ({
    page,
    request,
    browser,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    // Owner creates tenant + project + repo
    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const ownerCookie = await getSessionCookie(page);
    expect(ownerCookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      ownerCookie!,
      "RBAC Repo E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      ownerCookie!,
      tenantId,
      "RBAC Repo Project",
    );

    await test.step("Owner adds a repository", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${ownerCookie}` },
          data: {
            label: "owner-repo",
            repository_url: "https://github.com/owner/repo.git",
            credential_type: "HTTPS",
            username: "owner",
            token: "owner-token",
          },
        },
      );
      expect(res.status()).toBe(201);
    });

    // Register a second user (not a member of the tenant)
    const ctx2 = await browser.newContext();
    const page2 = await ctx2.newPage();
    const { cdpSession: cdp2, authenticatorId: auth2 } =
      await setupAndRegister(page2);
    const nonMemberCookie = await getSessionCookie(page2);
    expect(nonMemberCookie).toBeDefined();

    await test.step("Non-member cannot list repositories", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${nonMemberCookie}` },
        },
      );
      expect(res.status()).toBe(404);
    });

    await test.step("Non-member cannot add repository", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${nonMemberCookie}` },
          data: {
            label: "intruder-repo",
            repository_url: "https://github.com/intruder/repo.git",
            credential_type: "HTTPS",
            username: "intruder",
            token: "intruder-token",
          },
        },
      );
      expect(res.status()).toBe(404);
    });

    await cleanup(cdp2, auth2);
    await ctx2.close();
    await cleanup(cdpSession, authenticatorId);
  });

  test("test-connection endpoint returns a result", async ({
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
      "Test Conn E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Test Conn Project",
    );

    let repoId: string;

    await test.step("Add repo for test-connection", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "test-conn",
            repository_url: "https://github.com/example/nonexistent.git",
            credential_type: "HTTPS",
            username: "user",
            token: "fake-token",
          },
        },
      );
      expect(res.status()).toBe(201);
      repoId = (await res.json()).id;
    });

    await test.step(
      "Test-connection returns a response with success field",
      async () => {
        const res = await request.post(
          `/api/v1/projects/${projectId}/repositories/${repoId!}/test-connection`,
          {
            headers: { Cookie: `session=${cookie}` },
          },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        // The endpoint should return a response (success or failure depending on git availability)
        expect(body).toHaveProperty("success");
        expect(body).toHaveProperty("message");
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("full SSH repository lifecycle: add, list, update, remove", async ({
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
      "SSH Lifecycle E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH Lifecycle Project",
    );

    let repoId: string;
    let originalFingerprint: string;

    // Step 1: Add SSH repository with private key + passphrase
    await test.step("Add SSH repository returns 201", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "ssh-lifecycle",
            repository_url: "git@github.com:example/lifecycle.git",
            credential_type: "SSH",
            private_key:
              "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
            passphrase: "test-passphrase",
          },
        },
      );
      expect(res.status()).toBe(201);
      const body = await res.json();
      repoId = body.id;
      expect(body.label).toBe("ssh-lifecycle");
      expect(body.repository_url).toBe(
        "git@github.com:example/lifecycle.git",
      );
      expect(body.credential_type).toBe("SSH");
      expect(body.ssh_key_fingerprint).toBeDefined();
      expect(body.ssh_key_fingerprint).toMatch(/^SHA256:/);
      originalFingerprint = body.ssh_key_fingerprint;
      // Private key must NOT be returned
      expect(body.private_key).toBeUndefined();
      expect(body.passphrase).toBeUndefined();
    });

    // Step 2: List repositories
    await test.step("List returns SSH repo with fingerprint", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(1);
      expect(repos[0].label).toBe("ssh-lifecycle");
      expect(repos[0].ssh_key_fingerprint).toBe(originalFingerprint);
      expect(repos[0].private_key).toBeUndefined();
    });

    // Step 3: Update label/URL without re-entering key
    await test.step(
      "Update label without key preserves credentials",
      async () => {
        const res = await request.put(
          `/api/v1/projects/${projectId}/repositories/${repoId!}`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: {
              label: "ssh-updated",
              repository_url: "git@gitlab.com:example/updated.git",
              credential_type: "SSH",
            },
          },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        expect(body.label).toBe("ssh-updated");
        expect(body.repository_url).toBe(
          "git@gitlab.com:example/updated.git",
        );
        // Fingerprint should be preserved
        expect(body.ssh_key_fingerprint).toBe(originalFingerprint);
      },
    );

    // Step 4: Update with a new private key
    await test.step(
      "Update with new key changes fingerprint",
      async () => {
        const res = await request.put(
          `/api/v1/projects/${projectId}/repositories/${repoId!}`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: {
              label: "ssh-updated",
              repository_url: "git@gitlab.com:example/updated.git",
              credential_type: "SSH",
              private_key:
                "-----BEGIN OPENSSH PRIVATE KEY-----\ndifferent-key-content-for-update-test\n-----END OPENSSH PRIVATE KEY-----",
            },
          },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        expect(body.ssh_key_fingerprint).toBeDefined();
        expect(body.ssh_key_fingerprint).toMatch(/^SHA256:/);
        // Fingerprint should change with new key
        expect(body.ssh_key_fingerprint).not.toBe(originalFingerprint);
      },
    );

    // Step 5: Verify update persisted
    await test.step("List reflects updated SSH repository", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(1);
      expect(repos[0].label).toBe("ssh-updated");
      expect(repos[0].ssh_key_fingerprint).not.toBe(originalFingerprint);
    });

    // Step 6: Remove repository
    await test.step("Remove SSH repository returns 204", async () => {
      const res = await request.delete(
        `/api/v1/projects/${projectId}/repositories/${repoId!}`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.status()).toBe(204);
    });

    // Step 7: Verify removal
    await test.step("List returns empty after removal", async () => {
      const res = await request.get(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
      const repos = await res.json();
      expect(repos.length).toBe(0);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("SSH test-connection returns not-yet-supported", async ({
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
      "SSH TestConn E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH TestConn Project",
    );

    let repoId: string;

    await test.step("Add SSH repo for test-connection", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "ssh-conn-test",
            repository_url: "git@github.com:example/conn-test.git",
            credential_type: "SSH",
            private_key:
              "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
          },
        },
      );
      expect(res.status()).toBe(201);
      repoId = (await res.json()).id;
    });

    await test.step(
      "Test-connection returns real connection result for SSH",
      async () => {
        const res = await request.post(
          `/api/v1/projects/${projectId}/repositories/${repoId!}/test-connection`,
          {
            headers: { Cookie: `session=${cookie}` },
          },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        expect(body.success).toBe(false);
        expect(body.message).not.toContain("not yet supported");
        expect(body.message.length).toBeGreaterThan(0);
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("SSH validation rejects empty private key", async ({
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
      "SSH Validation E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH Validation Project",
    );

    await test.step("Empty private key is rejected with 400", async () => {
      const res = await request.post(
        `/api/v1/projects/${projectId}/repositories`,
        {
          headers: { Cookie: `session=${cookie}` },
          data: {
            label: "empty-key",
            repository_url: "git@github.com:example/repo.git",
            credential_type: "SSH",
            private_key: "",
          },
        },
      );
      expect(res.status()).toBe(400);
    });

    await test.step(
      "Passphrase without private key is rejected with 400",
      async () => {
        const res = await request.post(
          `/api/v1/projects/${projectId}/repositories`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: {
              label: "no-key",
              repository_url: "git@github.com:example/repo.git",
              credential_type: "SSH",
              passphrase: "orphan-passphrase",
            },
          },
        );
        expect(res.status()).toBe(400);
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });
});

// ===========================================================================
// T018: Repository management via UI
// ===========================================================================

/** Navigate to a project detail page (which shows the Git Repositories section). */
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
    page.getByRole("heading", { name: "Git Repositories" }),
  ).toBeVisible({
    timeout: 10_000,
  });
  // Expand the repos section (collapsed by default)
  const reposSection = page.locator('.section[data-section="repos"]');
  if (await reposSection.evaluate((el) => el.classList.contains("collapsed"))) {
    await reposSection.locator(".section-header").click();
    await expect(reposSection).not.toHaveClass(/collapsed/);
  }
}

test.describe("Project repository management via UI", () => {
  test("add HTTPS repository via form and verify list rendering", async ({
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
      "Repo UI Add E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Repo UI Add Project",
    );

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Empty state shows no repositories message", async () => {
      await expect(page.locator("#repo-list .empty-state")).toBeVisible({
        timeout: 10_000,
      });
      await expect(page.locator("#repo-list")).toContainText(
        "No git repositories configured",
      );
    });

    await test.step("Add Repository button is visible", async () => {
      await expect(page.locator("#showAddRepoBtn")).toBeVisible();
    });

    await test.step("Fill and submit the add repository form", async () => {
      // Open the form
      await page.locator("#showAddRepoBtn").click();
      await expect(page.locator("#add-repo-form")).toBeVisible();

      // Fill HTTPS credentials
      await page.locator("#repoLabelInput").fill("e2e-main");
      await page.locator("#repoUrlInput").fill(
        "https://github.com/e2e/test-repo.git",
      );
      // HTTPS is the default credential type, so no need to change it
      await page.locator("#repoUsernameInput").fill("e2e-user");
      await page.locator("#repoTokenInput").fill("e2e-secret-token");

      // Submit
      await page.locator("#saveRepoBtn").click();

      // Wait for the form to close and list to reload
      await expect(page.locator("#add-repo-form")).toBeHidden({
        timeout: 10_000,
      });
    });

    await test.step(
      "Repository card appears with correct details",
      async () => {
        // Wait for the repo card to appear
        await expect(page.locator("#repo-list .repo-card")).toHaveCount(1, {
          timeout: 10_000,
        });

        // Verify label
        await expect(page.locator("#repo-list .card-title")).toContainText("e2e-main");

        // Verify URL is shown
        await expect(page.locator("#repo-list .repo-card")).toContainText(
          "https://github.com/e2e/test-repo.git",
        );

        // Verify credential type badge
        await expect(page.locator("#repo-list .repo-card")).toContainText("HTTPS");

        // Verify action buttons
        await expect(page.locator(".edit-repo-btn")).toBeVisible();
        await expect(page.locator(".test-conn-btn")).toBeVisible();
        await expect(page.locator(".remove-repo-btn")).toBeVisible();
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("edit repository via form", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "Repo UI Edit E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Repo UI Edit Project",
    );

    // Add a repo via API first
    await request.post(`/api/v1/projects/${projectId}/repositories`, {
      headers: { Cookie: `session=${cookie}` },
      data: {
        label: "to-edit",
        repository_url: "https://github.com/old/repo.git",
        credential_type: "HTTPS",
        username: "old-user",
        token: "old-token",
      },
    });

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Click edit button populates form", async () => {
      await expect(page.locator(".edit-repo-btn")).toBeVisible({
        timeout: 10_000,
      });
      await page.locator(".edit-repo-btn").click();
      await expect(page.locator("#add-repo-form")).toBeVisible();

      // Form should be pre-filled with current values
      await expect(page.locator("#repoLabelInput")).toHaveValue("to-edit");
      await expect(page.locator("#repoUrlInput")).toHaveValue(
        "https://github.com/old/repo.git",
      );
    });

    await test.step("Update label without re-entering token", async () => {
      await page.locator("#repoLabelInput").fill("edited-repo");
      await page.locator("#repoUrlInput").fill(
        "https://github.com/new/repo.git",
      );
      // Leave token blank — placeholder should say "Leave blank to keep current"
      await expect(page.locator("#repoTokenInput")).toHaveAttribute(
        "placeholder",
        "Leave blank to keep current",
      );

      await page.locator("#saveRepoBtn").click();
      await expect(page.locator("#add-repo-form")).toBeHidden({
        timeout: 10_000,
      });
    });

    await test.step("Card shows updated values", async () => {
      await expect(page.locator("#repo-list .card-title")).toContainText("edited-repo", {
        timeout: 10_000,
      });
      await expect(page.locator("#repo-list .repo-card")).toContainText(
        "https://github.com/new/repo.git",
      );
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("remove repository with confirmation dialog", async ({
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
      "Repo UI Remove E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Repo UI Remove Project",
    );

    // Add a repo via API
    await request.post(`/api/v1/projects/${projectId}/repositories`, {
      headers: { Cookie: `session=${cookie}` },
      data: {
        label: "doomed-repo",
        repository_url: "https://github.com/doomed/repo.git",
        credential_type: "HTTPS",
        username: "user",
        token: "token",
      },
    });

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Remove button triggers confirm dialog", async () => {
      await expect(page.locator(".remove-repo-btn")).toBeVisible({
        timeout: 10_000,
      });

      // Accept the confirm dialog
      page.once("dialog", async (dialog: Dialog) => {
        expect(dialog.type()).toBe("confirm");
        expect(dialog.message()).toContain("doomed-repo");
        await dialog.accept();
      });

      await page.locator(".remove-repo-btn").click();
    });

    await test.step("Repository disappears from list", async () => {
      await expect(page.locator("#repo-list .empty-state")).toBeVisible({
        timeout: 10_000,
      });
      await expect(page.locator("#repo-list")).toContainText(
        "No git repositories configured",
      );
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("test connection button shows result", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "Repo UI TestConn E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "Repo UI TestConn Project",
    );

    // Add a repo via API (with fake credentials, so test-connection will likely fail)
    const addRes = await request.post(
      `/api/v1/projects/${projectId}/repositories`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "conn-test-repo",
          repository_url: "https://github.com/example/nonexistent.git",
          credential_type: "HTTPS",
          username: "user",
          token: "fake",
        },
      },
    );
    const repoId = (await addRes.json()).id;

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Click test connection shows a message", async () => {
      await expect(page.locator(".test-conn-btn")).toBeVisible({
        timeout: 10_000,
      });
      await page.locator(".test-conn-btn").click();

      // Wait for a message to appear on the card (success or error)
      const msgLocator = page.locator(`[data-msg-for="${repoId}"]`);
      await expect(msgLocator).not.toBeEmpty({ timeout: 15_000 });
      // The message should contain some text (either success or failure info)
      const text = await msgLocator.textContent();
      expect(text!.length).toBeGreaterThan(0);
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("add SSH repository via form and verify list rendering", async ({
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
      "SSH UI Add E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH UI Add Project",
    );

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Empty state shows no repositories message", async () => {
      await expect(page.locator("#repo-list .empty-state")).toBeVisible({
        timeout: 10_000,
      });
    });

    await test.step(
      "Fill and submit the SSH add repository form",
      async () => {
        await page.locator("#showAddRepoBtn").click();
        await expect(page.locator("#add-repo-form")).toBeVisible();

        // Switch to SSH credential type
        await page.locator("#repoCredTypeSelect").selectOption("SSH");
        // Verify SSH fields visible, HTTPS fields hidden
        await expect(page.locator("#repo-ssh-fields")).toBeVisible();
        await expect(page.locator("#repo-https-fields")).toBeHidden();

        // Fill SSH credentials
        await page.locator("#repoLabelInput").fill("e2e-ssh-repo");
        await page
          .locator("#repoUrlInput")
          .fill("git@github.com:e2e/ssh-test.git");
        await page
          .locator("#repoPrivateKeyInput")
          .fill(
            "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
          );
        await page.locator("#repoPassphraseInput").fill("e2e-passphrase");

        // Submit
        await page.locator("#saveRepoBtn").click();
        await expect(page.locator("#add-repo-form")).toBeHidden({
          timeout: 10_000,
        });
      },
    );

    await test.step(
      "SSH repository card appears with correct details",
      async () => {
        await expect(page.locator("#repo-list .repo-card")).toHaveCount(1, {
          timeout: 10_000,
        });

        // Verify label
        await expect(page.locator("#repo-list .card-title")).toContainText(
          "e2e-ssh-repo",
        );

        // Verify URL is shown
        await expect(page.locator("#repo-list .repo-card")).toContainText(
          "git@github.com:e2e/ssh-test.git",
        );

        // Verify credential type badge shows SSH
        await expect(page.locator("#repo-list .repo-card")).toContainText("SSH");

        // Verify fingerprint is displayed (Key: SHA256:...)
        await expect(page.locator("#repo-list .repo-card")).toContainText("Key: SHA256:");

        // Verify private key does NOT appear in card text
        const cardText = await page.locator("#repo-list .repo-card").textContent();
        expect(cardText).not.toContain("BEGIN OPENSSH PRIVATE KEY");
        expect(cardText).not.toContain("fake-key-content");

        // Verify action buttons
        await expect(page.locator(".edit-repo-btn")).toBeVisible();
        await expect(page.locator(".test-conn-btn")).toBeVisible();
        await expect(page.locator(".remove-repo-btn")).toBeVisible();
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("edit SSH repository via form", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const cookie = await getSessionCookie(page);
    expect(cookie).toBeDefined();

    const tenantId = await createTenantViaApi(
      request,
      cookie!,
      "SSH UI Edit E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH UI Edit Project",
    );

    // Add an SSH repo via API first
    await request.post(`/api/v1/projects/${projectId}/repositories`, {
      headers: { Cookie: `session=${cookie}` },
      data: {
        label: "ssh-to-edit",
        repository_url: "git@github.com:old/ssh-repo.git",
        credential_type: "SSH",
        private_key:
          "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
        passphrase: "old-passphrase",
      },
    });

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step(
      "Click edit opens form with SSH fields visible",
      async () => {
        await expect(page.locator(".edit-repo-btn")).toBeVisible({
          timeout: 10_000,
        });
        await page.locator(".edit-repo-btn").click();
        await expect(page.locator("#add-repo-form")).toBeVisible();

        // Credential type should be set to SSH
        await expect(page.locator("#repoCredTypeSelect")).toHaveValue("SSH");
        // SSH fields visible, HTTPS hidden
        await expect(page.locator("#repo-ssh-fields")).toBeVisible();
        await expect(page.locator("#repo-https-fields")).toBeHidden();

        // Form pre-filled with label and URL
        await expect(page.locator("#repoLabelInput")).toHaveValue(
          "ssh-to-edit",
        );
        await expect(page.locator("#repoUrlInput")).toHaveValue(
          "git@github.com:old/ssh-repo.git",
        );

        // Private key should be empty with placeholder
        await expect(page.locator("#repoPrivateKeyInput")).toHaveValue("");
        await expect(page.locator("#repoPrivateKeyInput")).toHaveAttribute(
          "placeholder",
          "Leave blank to keep current",
        );

        // Passphrase should be empty with placeholder
        await expect(page.locator("#repoPassphraseInput")).toHaveValue("");
        await expect(page.locator("#repoPassphraseInput")).toHaveAttribute(
          "placeholder",
          "Leave blank to keep current",
        );
      },
    );

    await test.step(
      "Update label without re-entering key preserves fingerprint",
      async () => {
        // Get original fingerprint from card before editing
        const originalCard = await page.locator("#repo-list .repo-card").textContent();
        const fpMatch = originalCard?.match(/Key: (SHA256:\S+)/);
        const originalFingerprint = fpMatch ? fpMatch[1] : "";
        expect(originalFingerprint).toMatch(/^SHA256:/);

        await page.locator("#repoLabelInput").fill("ssh-edited");
        // Leave private key and passphrase blank
        await page.locator("#saveRepoBtn").click();
        await expect(page.locator("#add-repo-form")).toBeHidden({
          timeout: 10_000,
        });

        // Verify card shows new label
        await expect(page.locator("#repo-list .card-title")).toContainText("ssh-edited", {
          timeout: 10_000,
        });

        // Verify fingerprint is preserved
        await expect(page.locator("#repo-list .repo-card")).toContainText(
          originalFingerprint,
        );
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });

  test("remove SSH repository with confirmation dialog", async ({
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
      "SSH UI Remove E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH UI Remove Project",
    );

    // Add an SSH repo via API
    await request.post(`/api/v1/projects/${projectId}/repositories`, {
      headers: { Cookie: `session=${cookie}` },
      data: {
        label: "ssh-doomed",
        repository_url: "git@github.com:doomed/ssh-repo.git",
        credential_type: "SSH",
        private_key:
          "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
      },
    });

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step("Remove button triggers confirm dialog", async () => {
      await expect(page.locator(".remove-repo-btn")).toBeVisible({
        timeout: 10_000,
      });

      page.once("dialog", async (dialog: Dialog) => {
        expect(dialog.type()).toBe("confirm");
        expect(dialog.message()).toContain("ssh-doomed");
        await dialog.accept();
      });

      await page.locator(".remove-repo-btn").click();
    });

    await test.step("Repository disappears from list", async () => {
      await expect(page.locator("#repo-list .empty-state")).toBeVisible({
        timeout: 10_000,
      });
      await expect(page.locator("#repo-list")).toContainText(
        "No git repositories configured",
      );
    });

    await cleanup(cdpSession, authenticatorId);
  });

  test("test connection button shows not-yet-supported for SSH", async ({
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
      "SSH UI ConnTest E2E Org",
    );
    const projectId = await createProjectViaApi(
      request,
      cookie!,
      tenantId,
      "SSH UI ConnTest Project",
    );

    // Add an SSH repo via API
    const addRes = await request.post(
      `/api/v1/projects/${projectId}/repositories`,
      {
        headers: { Cookie: `session=${cookie}` },
        data: {
          label: "ssh-conn-ui",
          repository_url: "git@github.com:example/conn-ui.git",
          credential_type: "SSH",
          private_key:
            "-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----",
        },
      },
    );
    const repoId = (await addRes.json()).id;

    await navigateToProjectDetail(page, tenantId, projectId);

    await test.step(
      "Click test connection shows real connection result for SSH",
      async () => {
        await expect(page.locator(".test-conn-btn")).toBeVisible({
          timeout: 10_000,
        });
        await page.locator(".test-conn-btn").click();

        const msgLocator = page.locator(`[data-msg-for="${repoId}"]`);
        // Wait for the loading state to pass and real result to appear
        await expect(msgLocator).not.toContainText("not yet supported", {
          timeout: 15_000,
        });
        await expect(msgLocator).not.toContainText("Testing...", {
          timeout: 15_000,
        });
        const text = await msgLocator.textContent();
        expect(text!.length).toBeGreaterThan(0);
      },
    );

    await cleanup(cdpSession, authenticatorId);
  });
});
