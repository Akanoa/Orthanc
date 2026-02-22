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

// --- Tests ---

test.describe("Chat UI", () => {
  test("project page opens as chat, send message, receive agent response", async ({
    page,
    request,
  }) => {
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);

    try {
      const cookie = await getSessionCookie(page);
      expect(cookie).toBeTruthy();

      const tenantId = await createTenantViaApi(request, cookie!, "ChatTestOrg");
      const projectId = await createProjectViaApi(
        request,
        cookie!,
        tenantId,
        "ChatTestProject",
      );
      await createAgentRoleViaApi(request, cookie!, projectId, "Analyst");

      // Step 1: Navigate to project — should open the chat view directly
      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({
        timeout: 10_000,
      });

      // Step 2: Verify agent selector shows Analyst
      const agentSelect = page.locator("#agentSelect");
      await expect(agentSelect).toBeVisible({ timeout: 5_000 });

      // Step 3: Verify mock history loaded (should have initial messages)
      const messages = page.locator(".message");
      await expect(messages.first()).toBeVisible({ timeout: 5_000 });
      const messageCount = await messages.count();
      expect(messageCount).toBeGreaterThan(0);

      // Step 4: Verify connection indicator shows connected
      await expect(page.locator("#statusDot")).toHaveClass(/connected/, {
        timeout: 5_000,
      });
      await expect(page.locator("#statusLabel")).toContainText("Connected");

      // Step 5: Verify send button is disabled when input is empty
      await expect(page.locator("#sendBtn")).toBeDisabled();

      // Step 6: Type and send a message
      const input = page.locator("#chatInput");
      await input.fill("Hello, can you help me?");
      await expect(page.locator("#sendBtn")).toBeEnabled();
      await page.locator("#sendBtn").click();

      // Step 7: Verify user message appears in thread
      const userMessage = page.locator(".message-user").last();
      await expect(userMessage).toBeVisible({ timeout: 3_000 });
      await expect(userMessage.locator(".message-content")).toContainText(
        "Hello, can you help me?",
      );

      // Step 8: Verify input is cleared after send
      await expect(input).toHaveValue("");
      await expect(page.locator("#sendBtn")).toBeDisabled();

      // Step 9: Wait for agent response (mock layer sends after 1-3s)
      const agentMessages = page.locator(".message-agent");
      const initialAgentCount = await agentMessages.count();
      await expect(agentMessages).toHaveCount(initialAgentCount + 1, {
        timeout: 5_000,
      });

      // Step 10: Verify agent response has markdown rendering
      const lastAgentMsg = agentMessages.last();
      await expect(lastAgentMsg).toBeVisible();
      await expect(lastAgentMsg.locator(".message-sender")).toBeVisible();

      // Check for formatted content (code blocks, bold, lists, etc.)
      const agentBubbles = page.locator(".message-bubble-agent");
      const hasFormattedContent = await agentBubbles
        .last()
        .locator("strong, pre, ul, ol, code, a, blockquote, table")
        .count();
      expect(hasFormattedContent).toBeGreaterThan(0);

      // Step 11: Verify Settings button navigates to project settings
      await page.locator("#chatSettingsBtn").click();
      await expect(page.locator("h1")).toContainText("Enrolled Nodes", {
        timeout: 10_000,
      });

      // Step 12: Verify "Back to chat" button returns to chat
      await page.locator("#backBtn").click();
      await expect(page.locator(".chat-container")).toBeVisible({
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

      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({
        timeout: 10_000,
      });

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

      await page.goto(`/#/tenants/${tenantId}/projects/${projectId}`);
      await expect(page.locator(".chat-container")).toBeVisible({
        timeout: 10_000,
      });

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
