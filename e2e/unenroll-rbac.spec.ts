import { test, expect, Page } from "@playwright/test";
import { execFileSync } from "child_process";
import * as fs from "fs";
import * as os from "os";
import * as path from "path";

const AGENT_BIN =
  process.env.ORTHANC_AGENT_BIN ||
  path.resolve(__dirname, "../node-agent/target/release/orthanc-agent");

const GRPC_URL = process.env.ORTHANC_GRPC_URL || "http://localhost:8080";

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

test.describe("Unenroll RBAC: regular member cannot unenroll a node", () => {
  test("member sees nodes but no unenroll button and API rejects unenroll", async ({
    page,
    request,
    browser,
  }) => {
    // Preflight
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const credentialDir = fs.mkdtempSync(
      path.join(os.tmpdir(), "orthanc-e2e-rbac-"),
    );

    // --- Owner context ---
    const owner = await setupAndRegister(page);
    const ownerCookie = await getSessionCookie(page);
    expect(ownerCookie).toBeDefined();

    let tenantId: string;
    let projectId: string;

    // Step 1: Owner creates tenant
    await test.step("Owner creates tenant", async () => {
      const res = await request.post("/api/v1/tenants", {
        headers: { Cookie: `session=${ownerCookie}` },
        data: { name: "RBAC Unenroll Org" },
      });
      expect(res.ok()).toBeTruthy();
      tenantId = (await res.json()).id;
    });

    // Step 2: Owner creates project
    await test.step("Owner creates project", async () => {
      const res = await request.post(
        `/api/v1/tenants/${tenantId!}/projects`,
        {
          headers: { Cookie: `session=${ownerCookie}` },
          data: { name: "RBAC Unenroll Project" },
        },
      );
      expect(res.ok()).toBeTruthy();
      projectId = (await res.json()).id;
    });

    // Step 3: Owner creates enrollment token and enrolls a node
    let nodeHostname: string;
    await test.step("Owner enrolls a node via CLI", async () => {
      const tokenRes = await request.post(
        `/api/v1/projects/${projectId!}/enrollment-tokens`,
        {
          headers: { Cookie: `session=${ownerCookie}` },
          data: { label: "rbac-test-token" },
        },
      );
      expect(tokenRes.ok()).toBeTruthy();
      const tokenSecret = (await tokenRes.json()).tokenSecret;

      nodeHostname = "rbac-test-node";
      execFileSync(
        AGENT_BIN,
        [
          "enroll",
          "--control-plane-url",
          GRPC_URL,
          "--token",
          tokenSecret,
          "--ca-cert",
          "/dev/null",
          "--credential-dir",
          credentialDir,
          "--hostname",
          nodeHostname,
        ],
        { timeout: 30_000, encoding: "utf-8" },
      );
    });

    // Step 4: Owner verifies unenroll button IS visible for them
    await test.step("Owner sees unenroll button", async () => {
      await page.goto(`/#/tenants/${tenantId!}/projects/${projectId!}/settings`);
      // Wait for data load to finish (section count means setupSectionCollapse has run)
      await expect(
        page.locator('.section[data-section="nodes"] .section-count'),
      ).toContainText("(1)", { timeout: 15_000 });
      // Expand Enrolled Nodes section (collapsed by default)
      const nodesSection = page.locator('.section[data-section="nodes"]');
      await nodesSection.locator(".section-header").click();
      await expect(nodesSection).not.toHaveClass(/collapsed/);
      await expect(page.locator(".node-card")).toBeVisible({ timeout: 10_000 });
      await expect(page.locator(".node-hostname")).toContainText(nodeHostname!);
      await expect(page.locator(".unenroll-btn")).toBeVisible();
    });

    // --- Member context: new browser context + new WebAuthn identity ---
    const memberContext = await browser.newContext();
    const memberPage = await memberContext.newPage();

    const member = await setupAndRegister(memberPage);
    const memberCookie = await getSessionCookie(memberPage);
    expect(memberCookie).toBeDefined();

    // Step 5: Owner invites member to tenant
    let invitationId: string;
    await test.step("Owner invites member to tenant", async () => {
      // Get member's account ID via the account endpoint
      const accountRes = await request.get("/api/v1/account", {
        headers: { Cookie: `session=${memberCookie}` },
      });
      expect(accountRes.ok()).toBeTruthy();
      const memberAccountId = (await accountRes.json()).accountId;
      expect(memberAccountId).toBeDefined();

      // Owner creates invitation
      const invRes = await request.post(
        `/api/v1/tenants/${tenantId!}/invitations`,
        {
          headers: { Cookie: `session=${ownerCookie}` },
          data: { inviteeAccountId: memberAccountId },
        },
      );
      expect(invRes.ok()).toBeTruthy();
      invitationId = (await invRes.json()).id;
    });

    // Step 6: Member accepts invitation
    await test.step("Member accepts invitation", async () => {
      const res = await request.post(
        `/api/v1/invitations/${invitationId!}/accept`,
        {
          headers: { Cookie: `session=${memberCookie}` },
        },
      );
      expect(res.ok()).toBeTruthy();
    });

    // Step 7: Member navigates to the project nodes view
    await test.step(
      "Member sees node but no unenroll button and no create token button",
      async () => {
        await memberPage.goto(
          `/#/tenants/${tenantId!}/projects/${projectId!}/settings`,
        );
        // Wait for data load to finish (section count means setupSectionCollapse has run)
        await expect(
          memberPage.locator('.section[data-section="nodes"] .section-count'),
        ).toContainText("(1)", { timeout: 15_000 });
        // Expand Enrolled Nodes section (collapsed by default)
        const memberNodesSection = memberPage.locator('.section[data-section="nodes"]');
        await memberNodesSection.locator(".section-header").click();
        await expect(memberNodesSection).not.toHaveClass(/collapsed/);
        await expect(memberPage.locator(".node-card")).toBeVisible({
          timeout: 10_000,
        });
        await expect(memberPage.locator(".node-hostname")).toContainText(
          nodeHostname!,
        );
        await expect(memberPage.locator(".badge-active")).toBeVisible();

        // The unenroll button must NOT be visible for a member
        await expect(memberPage.locator(".unenroll-btn")).not.toBeVisible();

        // The create token button must NOT be visible for a member
        await expect(memberPage.locator("#createTokenBtn")).not.toBeVisible();
      },
    );

    // Step 8: Member tries unenroll via API directly — should get 404
    await test.step("Member API call to unenroll returns 404", async () => {
      // Get the node ID from the owner's nodes list
      const nodesRes = await request.get(
        `/api/v1/projects/${projectId!}/nodes`,
        {
          headers: { Cookie: `session=${ownerCookie}` },
        },
      );
      expect(nodesRes.ok()).toBeTruthy();
      const nodes = await nodesRes.json();
      expect(nodes.length).toBeGreaterThan(0);
      const nodeId = nodes[0].nodeId;

      // Member attempts to unenroll
      const unenrollRes = await request.delete(
        `/api/v1/projects/${projectId!}/nodes/${nodeId}`,
        {
          headers: {
            Cookie: `session=${memberCookie}`,
            "Content-Type": "application/json",
          },
          data: { reason: "unauthorized attempt" },
        },
      );
      // ManageNodes permission denied → 404 (cross-tenant isolation pattern)
      expect(unenrollRes.status()).toBe(404);
    });

    // Cleanup
    fs.rmSync(credentialDir, { recursive: true, force: true });
    await cleanup(member.cdpSession, member.authenticatorId);
    await memberPage.close();
    await memberContext.close();
    await cleanup(owner.cdpSession, owner.authenticatorId);
  });
});
