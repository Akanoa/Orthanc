import { test, expect } from "@playwright/test";

test.describe("WebAuthn passkey flow", () => {
  test("full registration, session, sign-out, sign-in round-trip", async ({
    page,
    request,
  }) => {
    // --- Preflight: verify the server is running ---
    const healthRes = await request.get("/health");
    expect(
      healthRes.ok(),
      "Control-plane must be running on localhost:8080",
    ).toBeTruthy();

    // --- Setup CDP virtual authenticator ---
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

    // --- Step 1: Registration ---
    await test.step("Register a new account via passkey", async () => {
      await page.goto("/");

      // Should start on the login view
      await expect(page.locator("#registerBtn")).toBeVisible({
        timeout: 5_000,
      });
      await expect(page.locator("#signinBtn")).toBeVisible();

      await page.locator("#registerBtn").click();

      // After registration, should redirect to tenant list
      await expect(page.locator("h1")).toContainText("My Tenants", {
        timeout: 15_000,
      });
    });

    // --- Step 2: Session persistence ---
    await test.step("Session persists after registration (redirects to tenants)", async () => {
      await page.reload();

      // Should still be on the tenants view (session cookie persists)
      await expect(page.locator("h1")).toContainText("My Tenants", {
        timeout: 5_000,
      });

      // Logout button should be visible
      await expect(page.locator("#logoutBtn")).toBeVisible();
    });

    // --- Step 3: Sign out ---
    await test.step("Sign out returns to login view", async () => {
      await page.locator("#logoutBtn").click();

      // Should return to login view
      await expect(page.locator("#registerBtn")).toBeVisible({
        timeout: 5_000,
      });
      await expect(page.locator("#signinBtn")).toBeVisible();
    });

    // --- Step 4: Sign in ---
    await test.step("Sign in with existing passkey returns to tenants", async () => {
      await page.locator("#signinBtn").click();

      // After sign-in, should redirect to tenant list
      await expect(page.locator("h1")).toContainText("My Tenants", {
        timeout: 15_000,
      });
    });

    // --- Step 5: Round-trip verification ---
    await test.step("Tenants view is functional after sign-in", async () => {
      // Should see the tenants view with logout
      await expect(page.locator("#logoutBtn")).toBeVisible();

      // Empty state should show (new account, no tenants)
      await expect(page.locator(".empty-state")).toBeVisible({
        timeout: 5_000,
      });
    });

    // --- Cleanup ---
    await cdpSession.send("WebAuthn.removeVirtualAuthenticator", {
      authenticatorId,
    });
    await cdpSession.detach();
  });
});
