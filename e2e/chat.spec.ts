import { test, expect, Page } from "@playwright/test";
import { Client } from "pg";

// --- Helpers (same pattern as startup-wizard.spec.ts) ---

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

async function createAgentViaApi(
  request: any,
  cookie: string,
  projectId: string,
  data: {
    role_id: string;
    provider_id: string;
    persona_name?: string;
  },
): Promise<{ id: string; persona_name: string; [key: string]: any }> {
  const res = await request.post(
    `/api/v1/projects/${projectId}/agents`,
    {
      headers: { Cookie: `session=${cookie}` },
      data,
    },
  );
  expect(res.status()).toBe(201);
  return await res.json();
}

/** Mark project as started in localStorage so wizard is bypassed. */
async function markProjectStarted(page: Page, projectId: string) {
  await page.evaluate(
    (id) => localStorage.setItem("orthanc-started-" + id, "true"),
    projectId,
  );
}

/** Seed messages directly into PostgreSQL for pagination testing. */
async function seedMessages(
  projectId: string,
  agentId: string,
  createdBy: string,
  count: number,
): Promise<{ conversationId: string; messageContents: string[] }> {
  const client = new Client({
    host: process.env.POSTGRESQL_ADDON_HOST || "localhost",
    port: parseInt(process.env.POSTGRESQL_ADDON_PORT || "5432", 10),
    database: process.env.POSTGRESQL_ADDON_DB || "orthanc",
    user: process.env.POSTGRESQL_ADDON_USER || "orthanc",
    password: process.env.POSTGRESQL_ADDON_PASSWORD || "orthanc",
  });
  await client.connect();

  try {
    // Insert conversation (ON CONFLICT to handle existing)
    const convId = crypto.randomUUID();
    await client.query(
      `INSERT INTO project_conversations (id, project_id, agent_id, created_by)
       VALUES ($1::uuid, $2::uuid, $3::uuid, $4::uuid)
       ON CONFLICT (project_id, agent_id) DO NOTHING`,
      [convId, projectId, agentId, createdBy],
    );

    // Retrieve the actual conversation ID (may differ if it already existed)
    const convResult = await client.query(
      `SELECT id FROM project_conversations WHERE project_id = $1::uuid AND agent_id = $2::uuid`,
      [projectId, agentId],
    );
    const conversationId = convResult.rows[0].id;

    // Insert messages with 1-second gaps for deterministic ordering
    const messageContents: string[] = [];
    const baseTime = new Date("2026-01-01T00:00:00Z");
    for (let i = 1; i <= count; i++) {
      const content = `Message ${i}`;
      const senderType = i % 2 === 1 ? "user" : "agent";
      const senderName = senderType === "user" ? "User" : "Analyst";
      const createdAt = new Date(baseTime.getTime() + i * 1000);
      await client.query(
        `INSERT INTO conversation_messages (id, conversation_id, sender_type, sender_name, content, created_at)
         VALUES (gen_random_uuid(), $1::uuid, $2, $3, $4, $5)`,
        [conversationId, senderType, senderName, content, createdAt],
      );
      messageContents.push(content);
    }

    return { conversationId, messageContents };
  } finally {
    await client.end();
  }
}

// ===========================================================================
// Agent Chat Tests
// ===========================================================================

test.describe("Agent Chat", () => {
  // -------------------------------------------------------------------------
  // 1. Chat UI renders with empty state
  // -------------------------------------------------------------------------
  test("Chat UI renders with empty state for new conversation", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatEmptyOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatEmptyProject");

      // Seed credential + provider + agent
      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "chat-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "chat-provider",
        credential_id: cred.id,
      });
      const agent = await createAgentViaApi(request, cookie!, projectId, {
        role_id: role.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });

      await markProjectStarted(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);

      await test.step("Chat container is visible", async () => {
        await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
      });

      await test.step("Empty state shown", async () => {
        await expect(page.locator(".empty-state")).toBeVisible({ timeout: 5_000 });
        await expect(page.locator(".empty-state")).toContainText("No messages yet");
      });

      await test.step("Agent selector has agent selected", async () => {
        const select = page.locator("#agentSelect");
        await expect(select).toBeVisible();
        const selectedText = await select.locator("option:checked").textContent();
        expect(selectedText).toBe("Alice (Analyst)");
      });

      await test.step("Chat input and send button are visible", async () => {
        await expect(page.locator("#chatInput")).toBeVisible();
        await expect(page.locator("#sendBtn")).toBeVisible();
      });

      await test.step("Connection status shows connected", async () => {
        await expect(page.locator("#statusLabel")).toContainText("Connected", { timeout: 10_000 });
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 2. Sending message without active nodes shows error
  // -------------------------------------------------------------------------
  test("Error — sending message without active nodes returns 503", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatNoNodeOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatNoNodeProject");

      // Seed role + provider + agent but NO node
      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "no-node-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "no-node-provider",
        credential_id: cred.id,
      });
      const agent = await createAgentViaApi(request, cookie!, projectId, {
        role_id: role.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });

      await markProjectStarted(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });

      await test.step("Send message via API returns 503", async () => {
        const res = await request.post(
          `/api/v1/projects/${projectId}/chat/${agent.id}/messages`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { content: "Hello" },
          },
        );
        expect(res.status()).toBe(503);
        const body = await res.json();
        expect(body.message).toContain("No active nodes");
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 3. Role switching resets chat
  // -------------------------------------------------------------------------
  test("Role switching — clears messages and reconnects", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatRoleSwitchOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatRoleSwitchProject");

      // Seed 2 agents with different roles
      const roleAnalyst = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const roleDev = await findRoleByLabel(request, cookie!, projectId, "Developer");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "switch-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "switch-provider",
        credential_id: cred.id,
      });
      const agentAnalyst = await createAgentViaApi(request, cookie!, projectId, {
        role_id: roleAnalyst.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });
      const agentDev = await createAgentViaApi(request, cookie!, projectId, {
        role_id: roleDev.id,
        provider_id: provider.id,
        persona_name: "Bruno",
      });

      await markProjectStarted(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });

      await test.step("Initial agent is Alice (Analyst) with empty state", async () => {
        await expect(page.locator(".empty-state")).toBeVisible({ timeout: 5_000 });
        const avatarText = await page.locator("#chatAvatar").textContent();
        expect(avatarText).toBe("AL");
      });

      await test.step("Switch to Bruno (Developer) clears chat and updates avatar", async () => {
        await page.locator("#agentSelect").selectOption(agentDev.id);
        // Wait for messages to reload
        await expect(page.locator(".empty-state")).toBeVisible({ timeout: 5_000 });
        const avatarText = await page.locator("#chatAvatar").textContent();
        expect(avatarText).toBe("BR");
      });

      await test.step("Switch back to Alice (Analyst)", async () => {
        await page.locator("#agentSelect").selectOption(agentAnalyst.id);
        await expect(page.locator(".empty-state")).toBeVisible({ timeout: 5_000 });
        const avatarText = await page.locator("#chatAvatar").textContent();
        expect(avatarText).toBe("AL");
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 4. GET messages API returns correct responses
  // -------------------------------------------------------------------------
  test("API — GET messages returns empty for new conversation", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatApiOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatApiProject");

      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "api-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "api-provider",
        credential_id: cred.id,
      });
      const agent = await createAgentViaApi(request, cookie!, projectId, {
        role_id: role.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });

      await test.step("GET messages returns empty array", async () => {
        const res = await request.get(
          `/api/v1/projects/${projectId}/chat/${agent.id}/messages`,
          { headers: { Cookie: `session=${cookie}` } },
        );
        expect(res.ok()).toBeTruthy();
        const body = await res.json();
        expect(body.messages).toEqual([]);
        expect(body.has_more).toBe(false);
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 5. POST message validation
  // -------------------------------------------------------------------------
  test("API — POST message validation errors", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatValidOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatValidProject");

      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "valid-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "valid-provider",
        credential_id: cred.id,
      });
      const agent = await createAgentViaApi(request, cookie!, projectId, {
        role_id: role.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });

      await test.step("Empty content returns 400", async () => {
        const res = await request.post(
          `/api/v1/projects/${projectId}/chat/${agent.id}/messages`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { content: "" },
          },
        );
        expect(res.status()).toBe(400);
      });

      await test.step("Unauthorized without session returns 401", async () => {
        const res = await request.post(
          `/api/v1/projects/${projectId}/chat/${agent.id}/messages`,
          { data: { content: "hello" } },
        );
        expect(res.status()).toBe(401);
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 6. Newest messages displayed on initial load (pagination)
  // -------------------------------------------------------------------------
  test("Pagination — newest messages are displayed on initial load", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      // Get account ID from session
      const sessionRes = await request.get("/session", {
        headers: { Cookie: `session=${cookie}` },
      });
      expect(sessionRes.ok()).toBeTruthy();
      const session = await sessionRes.json();
      const accountId = session.accountId;

      const tenantId = await createTenantViaApi(request, cookie!, "ChatPaginationOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatPaginationProject");

      // Seed credential + provider + agent
      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "pagination-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "pagination-provider",
        credential_id: cred.id,
      });
      const agent = await createAgentViaApi(request, cookie!, projectId, {
        role_id: role.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });

      // Seed 60 messages directly into DB
      await seedMessages(projectId, agent.id, accountId, 60);

      await markProjectStarted(page, projectId);
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });

      await test.step("Newest messages are visible", async () => {
        // Wait for messages to load (no empty state)
        await expect(page.locator(".empty-state")).not.toBeVisible({ timeout: 5_000 });
        // The newest messages (Message 60, 59, etc.) should be visible
        const messagesContainer = page.locator("#chatMessages");
        await expect(messagesContainer).toContainText("Message 60", { timeout: 5_000 });
        await expect(messagesContainer).toContainText("Message 59");
      });

      await test.step("Oldest messages are NOT visible (only newest 50 loaded)", async () => {
        const messagesContainer = page.locator("#chatMessages");
        const content = await messagesContainer.textContent();
        // Messages 1-10 should NOT be in the DOM (only 11-60 are loaded)
        expect(content).not.toContain("Message 1\n");
        // More precise: check that "Message 1" as a standalone message is not present
        // by verifying the bubble content
        const messageBubbles = page.locator(".message-content");
        const allTexts = await messageBubbles.allTextContents();
        const hasMessage1 = allTexts.some((t) => t.trim() === "Message 1");
        const hasMessage10 = allTexts.some((t) => t.trim() === "Message 10");
        expect(hasMessage1).toBe(false);
        expect(hasMessage10).toBe(false);
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  // -------------------------------------------------------------------------
  // 7. SSE stream endpoint authentication
  // -------------------------------------------------------------------------
  test("API — SSE stream requires authentication", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatSSEOrg");
      const projectId = await createProjectViaApi(request, cookie!, tenantId, "ChatSSEProject");

      const role = await findRoleByLabel(request, cookie!, projectId, "Analyst");
      const cred = await createCredentialViaApi(request, cookie!, projectId, {
        label: "sse-cred",
        provider_type: "ollama",
        endpoint_url: "http://localhost:11434",
      });
      const provider = await createProviderViaApi(request, cookie!, projectId, {
        label: "sse-provider",
        credential_id: cred.id,
      });
      const agent = await createAgentViaApi(request, cookie!, projectId, {
        role_id: role.id,
        provider_id: provider.id,
        persona_name: "Alice",
      });

      await test.step("SSE stream without auth returns 401", async () => {
        const res = await request.get(
          `/api/v1/projects/${projectId}/chat/${agent.id}/stream`,
        );
        expect(res.status()).toBe(401);
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });
});
