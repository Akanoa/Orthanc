import { test, expect } from '@playwright/test';

test.describe('WebAuthn passkey flow', () => {
  test('full registration, session, sign-out, sign-in round-trip', async ({
    page,
    request,
  }) => {
    // --- Preflight: verify the server is running ---
    const healthRes = await request.get('/health');
    expect(
      healthRes.ok(),
      'Control-plane must be running on localhost:8080',
    ).toBeTruthy();

    // --- Setup CDP virtual authenticator ---
    const cdpSession = await page.context().newCDPSession(page);
    await cdpSession.send('WebAuthn.enable');
    const { authenticatorId } = await cdpSession.send(
      'WebAuthn.addVirtualAuthenticator',
      {
        options: {
          protocol: 'ctap2',
          transport: 'internal',
          hasResidentKey: true,
          hasUserVerification: true,
          isUserVerified: true,
        },
      },
    );

    let identityId: string;

    // --- Step 1: Registration ---
    await test.step('Register a new identity via passkey', async () => {
      await page.goto('/');

      // Verify we start logged out
      await expect(page.locator('#logged-out')).toBeVisible();
      await expect(page.locator('#status')).toContainText('Not authenticated');

      await page.locator('#registerBtn').click();

      const successEl = page.locator('#success');
      await expect(successEl).toContainText('Registered! Identity:', {
        timeout: 15_000,
      });

      const text = await successEl.textContent();
      identityId = text!.replace('Registered! Identity: ', '').trim();

      // Validate it looks like a UUID
      expect(identityId).toMatch(
        /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/,
      );
    });

    // --- Step 2: Session persistence ---
    await test.step('Session persists after registration', async () => {
      await page.reload();

      const statusEl = page.locator('#status');
      await expect(statusEl).toContainText('Authenticated as:', {
        timeout: 5_000,
      });
      await expect(statusEl).toContainText(identityId);

      await expect(page.locator('#logged-in')).toBeVisible();
      await expect(page.locator('#logged-out')).toBeHidden();
    });

    // --- Step 3: Sign out ---
    await test.step('Sign out clears session', async () => {
      await page.locator('#signoutBtn').click();

      await expect(page.locator('#success')).toContainText('Signed out');
      await expect(page.locator('#status')).toContainText('Not authenticated');

      await expect(page.locator('#logged-out')).toBeVisible();
      await expect(page.locator('#logged-in')).toBeHidden();
    });

    // --- Step 4: Sign in ---
    await test.step(
      'Sign in with existing passkey returns same identity',
      async () => {
        await page.locator('#signinBtn').click();

        const successEl = page.locator('#success');
        await expect(successEl).toContainText('Authenticated! Identity:', {
          timeout: 15_000,
        });

        const text = await successEl.textContent();
        const signInId = text!.replace('Authenticated! Identity: ', '').trim();

        // Must be the SAME identity as registration
        expect(signInId).toBe(identityId);
      },
    );

    // --- Step 5: Round-trip verification ---
    await test.step('Status shows same identity after sign-in', async () => {
      const statusEl = page.locator('#status');
      await expect(statusEl).toContainText('Authenticated as:', {
        timeout: 5_000,
      });
      await expect(statusEl).toContainText(identityId);
      await expect(statusEl).toContainText('Display name:');

      await expect(page.locator('#logged-in')).toBeVisible();
      await expect(page.locator('#logged-out')).toBeHidden();
    });

    // --- Cleanup ---
    await cdpSession.send('WebAuthn.removeVirtualAuthenticator', {
      authenticatorId,
    });
    await cdpSession.detach();
  });
});
