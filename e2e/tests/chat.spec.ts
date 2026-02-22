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

async function createAgentRoleViaApi(
  request: any,
  cookie: string,
  projectId: string,
  label: string,
): Promise<string> {
  const res = await request.post(
    `/api/v1/projects/${projectId}/agent-roles`,
    {
      headers: { Cookie: `session=${cookie}` },
      data: { label, defaultContext: "" },
    },
  );
  expect(res.ok()).toBeTruthy();
  const body = await res.json();
  return body.id;
}

async function navigateToChatView(
  page: Page,
  tenantId: string,
  projectId: string,
  agentRole: string,
) {
  await page.goto(
    `/#/tenants/${tenantId}/projects/${projectId}/chat/${encodeURIComponent(agentRole)}`,
  );
  // Wait for chat container to be visible
  await expect(page.locator(".chat-container")).toBeVisible({ timeout: 10_000 });
}

// --- Tests ---

test.describe("Chat UI", () => {
  test("chat view loads with mock history, send message, receive agent response", async ({
    page,
    request,
  }) => {
    // Preflight health check
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    // Setup auth
    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      // Create tenant, project, and agent role
      const tenantId = await createTenantViaApi(request, cookie!, "ChatTestOrg");
      const projectId = await createProjectViaApi(
        request,
        cookie!,
        tenantId,
        "ChatTestProject",
      );
      await createAgentRoleViaApi(request, cookie!, projectId, "Analyst");

      // Step 1: Navigate to project detail and verify Chat button exists
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator("h1")).toContainText("Enrolled Nodes", {
        timeout: 10_000,
      });

      // Wait for roles section to load and expand
      const rolesSection = page.locator('.section[data-section="roles"]');
      await expect(rolesSection).toBeVisible({ timeout: 5_000 });
      const chatBtn = rolesSection.locator(".chat-role-btn").first();
      await expect(chatBtn).toBeVisible({ timeout: 5_000 });
      await expect(chatBtn).toHaveText("Chat");

      // Step 2: Click Chat button to navigate to chat view
      await chatBtn.click();
      await expect(page.locator(".chat-container")).toBeVisible({
        timeout: 10_000,
      });

      // Step 3: Verify chat header shows agent name
      await expect(page.locator(".chat-header-name")).toContainText("Analyst");

      // Step 4: Verify mock history loaded (should have initial messages)
      const messages = page.locator(".message");
      await expect(messages.first()).toBeVisible({ timeout: 5_000 });
      const messageCount = await messages.count();
      expect(messageCount).toBeGreaterThan(0);

      // Step 5: Verify connection indicator shows connected
      await expect(page.locator("#statusDot")).toHaveClass(/connected/, {
        timeout: 5_000,
      });
      await expect(page.locator("#statusLabel")).toContainText("Connected");

      // Step 6: Verify send button is disabled when input is empty
      await expect(page.locator("#sendBtn")).toBeDisabled();

      // Step 7: Type a message
      const input = page.locator("#chatInput");
      await input.fill("Hello, can you help me?");
      await expect(page.locator("#sendBtn")).toBeEnabled();

      // Step 8: Send the message
      await page.locator("#sendBtn").click();

      // Step 9: Verify user message appears in thread (right-aligned blue bubble)
      const userMessage = page.locator(".message-user").last();
      await expect(userMessage).toBeVisible({ timeout: 3_000 });
      await expect(userMessage.locator(".message-content")).toContainText(
        "Hello, can you help me?",
      );

      // Step 10: Verify input is cleared after send
      await expect(input).toHaveValue("");
      await expect(page.locator("#sendBtn")).toBeDisabled();

      // Step 11: Wait for agent response (mock layer sends after 1-3s)
      const agentMessages = page.locator(".message-agent");
      const initialAgentCount = await agentMessages.count();
      await expect(agentMessages).toHaveCount(initialAgentCount + 1, {
        timeout: 5_000,
      });

      // Step 12: Verify agent response has markdown rendering (check for formatted content)
      const lastAgentMsg = agentMessages.last();
      await expect(lastAgentMsg).toBeVisible();
      // Agent messages should have sender name
      await expect(lastAgentMsg.locator(".message-sender")).toBeVisible();

      // Step 13: Verify markdown renders in agent messages (check for code blocks or formatted text)
      // The mock agent responses contain code blocks, bold, lists, etc.
      const agentBubbles = page.locator(".message-bubble-agent");
      const hasFormattedContent = await agentBubbles
        .last()
        .locator("strong, pre, ul, ol, code, a, blockquote, table")
        .count();
      expect(hasFormattedContent).toBeGreaterThan(0);

      // Step 14: Verify "Back to project" button navigates back
      await page.locator("#chatBackBtn").click();
      await expect(page.locator("h1")).toContainText("Enrolled Nodes", {
        timeout: 10_000,
      });
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  test("empty and whitespace-only input prevents sending", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(
        request,
        cookie!,
        "ChatEmptyOrg",
      );
      const projectId = await createProjectViaApi(
        request,
        cookie!,
        tenantId,
        "ChatEmptyProject",
      );
      await createAgentRoleViaApi(request, cookie!, projectId, "Architect");

      await navigateToChatView(page, tenantId, projectId, "Architect");

      const input = page.locator("#chatInput");
      const sendBtn = page.locator("#sendBtn");

      // Empty input — button disabled
      await expect(sendBtn).toBeDisabled();

      // Spaces only — button still disabled
      await input.fill("   ");
      await expect(sendBtn).toBeDisabled();

      // Actual text — button enabled
      await input.fill("Real message");
      await expect(sendBtn).toBeEnabled();

      // Clear — button disabled again
      await input.fill("");
      await expect(sendBtn).toBeDisabled();
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });

  test("system messages display centered", async ({ page, request }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(
        request,
        cookie!,
        "ChatSysOrg",
      );
      const projectId = await createProjectViaApi(
        request,
        cookie!,
        tenantId,
        "ChatSysProject",
      );
      await createAgentRoleViaApi(request, cookie!, projectId, "Designer");

      await navigateToChatView(page, tenantId, projectId, "Designer");

      // Mock history includes a system message ("Connection established")
      const systemMsg = page.locator(".message-system").first();
      await expect(systemMsg).toBeVisible({ timeout: 5_000 });
      await expect(systemMsg.locator(".message-bubble-system")).toContainText(
        "Connection established",
      );
    } finally {
      await cleanup(cdpSession, authenticatorId);
    }
  });
});
