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

/** Extract cookies from the browser context for use in API requests. */
async function getSessionCookie(page: Page): Promise<string | undefined> {
  const cookies = await page.context().cookies();
  return cookies.find((c) => c.name === "session")?.value;
}

test.describe("Node agent enrollment e2e", () => {
  test("enroll node agent via CLI using REST-created token", async ({
    page,
    request,
  }) => {
    // Preflight
    const healthRes = await request.get("/health");
    expect(healthRes.ok()).toBeTruthy();

    const { cdpSession, authenticatorId } = await setupAndRegister(page);
    const credentialDir = fs.mkdtempSync(
      path.join(os.tmpdir(), "orthanc-e2e-creds-"),
    );

    try {
      let tenantId: string;
      let projectId: string;
      let tokenSecret: string;

      // --- Step 1: Create tenant via REST ---
      await test.step("Create tenant via REST API", async () => {
        const cookie = await getSessionCookie(page);
        expect(cookie).toBeDefined();

        const res = await request.post("/api/v1/tenants", {
          headers: { Cookie: `session=${cookie}` },
          data: { name: "E2E Enrollment Org" },
        });
        expect(res.ok()).toBeTruthy();

        const body = await res.json();
        tenantId = body.id;
        expect(tenantId).toBeDefined();
      });

      // --- Step 2: Create project via REST ---
      await test.step("Create project via REST API", async () => {
        const cookie = await getSessionCookie(page);
        const res = await request.post(
          `/api/v1/tenants/${tenantId!}/projects`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { name: "E2E Enrollment Project" },
          },
        );
        expect(res.ok()).toBeTruthy();

        const body = await res.json();
        projectId = body.id;
        expect(projectId).toBeDefined();
      });

      // --- Step 3: Create enrollment token via REST ---
      await test.step("Create enrollment token via REST API", async () => {
        const cookie = await getSessionCookie(page);
        const res = await request.post(
          `/api/v1/projects/${projectId!}/enrollment-tokens`,
          {
            headers: { Cookie: `session=${cookie}` },
            data: { label: "e2e-test-token" },
          },
        );
        expect(res.ok()).toBeTruthy();

        const body = await res.json();
        expect(body.tokenId).toBeDefined();
        expect(body.tokenSecret).toBeDefined();
        tokenSecret = body.tokenSecret;
      });

      // --- Step 4: Enroll node agent via CLI ---
      await test.step("Enroll node agent via orthanc-agent CLI", async () => {
        const result = execFileSync(
          AGENT_BIN,
          [
            "enroll",
            "--control-plane-url",
            GRPC_URL,
            "--token",
            tokenSecret!,
            "--ca-cert",
            "/dev/null",
            "--credential-dir",
            credentialDir,
            "--hostname",
            "e2e-test-node",
          ],
          {
            timeout: 30_000,
            encoding: "utf-8",
          },
        );
        // execFileSync throws on non-zero exit code
      });

      // --- Step 5: Verify credential files on disk ---
      await test.step("Verify credential files exist on disk", async () => {
        const entries = fs.readdirSync(credentialDir);
        expect(entries.length).toBe(1); // one project directory

        const projectDir = path.join(credentialDir, entries[0]);
        const files = fs.readdirSync(projectDir);
        expect(files).toContain("enrollment.json");
        expect(files).toContain("client-cert.pem");
        expect(files).toContain("client-key.pem");
        expect(files).toContain("ca-cert.pem");

        const metaRaw = fs.readFileSync(
          path.join(projectDir, "enrollment.json"),
          "utf-8",
        );
        const meta = JSON.parse(metaRaw);
        expect(meta.project_id).toBe(projectId!);
        expect(meta.node_id).toBeDefined();
        expect(meta.control_plane_url).toBe(GRPC_URL);
      });

      // --- Step 6: Verify orthanc-agent status ---
      await test.step("Verify orthanc-agent status output", async () => {
        const output = execFileSync(
          AGENT_BIN,
          ["status", "--credential-dir", credentialDir],
          {
            timeout: 10_000,
            encoding: "utf-8",
          },
        );
        expect(output).toContain(projectId!);
        expect(output).toContain("1 project(s) enrolled");
      });

      // --- Step 7: Verify enrolled node appears in the web UI ---
      await test.step("Verify enrolled node visible in project nodes view", async () => {
        await page.goto(`/#/tenants/${tenantId!}/projects/${projectId!}/settings`);
        // Wait for data load to finish (section count means setupSectionCollapse has run)
        await expect(
          page.locator('.section[data-section="nodes"] .section-count'),
        ).toContainText("(1)", { timeout: 15_000 });
        // Expand Enrolled Nodes section (collapsed by default)
        const nodesSection = page.locator('.section[data-section="nodes"]');
        await nodesSection.locator(".section-header").click();
        await expect(nodesSection).not.toHaveClass(/collapsed/);
        await expect(page.locator(".node-card")).toBeVisible({
          timeout: 10_000,
        });
        await expect(page.locator(".node-hostname")).toContainText(
          "e2e-test-node",
        );
        await expect(page.locator(".badge-active")).toBeVisible();
      });

      // --- Step 8: Create enrollment token via UI ---
      await test.step("Create enrollment token via UI button", async () => {
        // The nodes page should already be loaded from Step 7
        const createBtn = page.locator("#createTokenBtn");
        await expect(createBtn).toBeVisible({ timeout: 5_000 });
        await createBtn.click();

        // Fill optional label and confirm
        await page.locator("#tokenLabelInput").fill("e2e-ui-token");
        await page.locator("#confirmCreateTokenBtn").click();

        // Verify token result banner appears
        await expect(page.locator(".token-result")).toBeVisible({
          timeout: 10_000,
        });
        await expect(page.locator(".token-warning")).toContainText(
          "only be shown once",
        );
        await expect(page.locator(".token-secret")).not.toBeEmpty();
        await expect(page.locator(".enroll-command code")).toContainText(
          "orthanc-agent enroll",
        );
        await expect(page.locator(".enroll-command code")).toContainText(
          "--token",
        );

        // Dismiss the banner
        await page.locator("#dismissTokenBtn").click();
        await expect(page.locator(".token-result")).not.toBeVisible();
      });
    } finally {
      // Cleanup
      fs.rmSync(credentialDir, { recursive: true, force: true });
      await cleanup(cdpSession, authenticatorId);
    }
  });
});
