# Research: E2E SSH Repository Test Coverage

**Date**: 2026-02-20
**Status**: Complete — no unknowns to resolve

## Existing Test Patterns

### Decision
Follow the exact same patterns as the existing HTTPS tests in `e2e/project-repositories.spec.ts`.

### Rationale
The file already has well-established conventions: shared helpers (`setupAndRegister`, `cleanup`, `getSessionCookie`, `createTenantViaApi`, `createProjectViaApi`, `navigateToProjectDetail`), step-based test structure via `test.step()`, WebAuthn CDP emulation setup/teardown. SSH tests should be structurally identical to their HTTPS counterparts with only the credential fields changed.

### Key Patterns Observed
- Each test creates its own tenant + project (isolation)
- WebAuthn authenticator is set up per test via CDP
- API tests use `request` fixture directly; UI tests use `page` + API for setup
- Steps use descriptive names matching what they verify
- Assertions check both positive (expected data) and negative (secrets not leaked)

## SSH API Behavior (Current)

### Decision
Test the existing SSH behavior as-is, no backend changes.

### Findings
- **Add SSH repo**: POST with `{ credential_type: "SSH", private_key: "...", passphrase: "..." }` → 201, response includes `ssh_key_fingerprint` (SHA256:...), no `private_key` field
- **Update without key**: PUT with only `label`, `repository_url`, `credential_type` (omitting `private_key`/`passphrase`) → 200, existing encrypted credentials preserved
- **Update with new key**: PUT with new `private_key` → 200, `ssh_key_fingerprint` changes
- **Remove**: DELETE → 204
- **Test-connection**: POST → `{ success: false, message: "SSH connection testing is not yet supported" }`

## SSH UI Behavior (Current)

### Decision
Test the existing SSH form flow as-is, no frontend changes.

### Findings
- **Credential type dropdown**: `#repoCredTypeSelect` with options "HTTPS (token)" and "SSH (private key)"
- **Toggle**: `toggleCredFields()` shows `#repo-ssh-fields` / hides `#repo-https-fields` (and vice versa)
- **SSH form fields**: `#repoPrivateKeyInput` (textarea), `#repoPassphraseInput` (password input)
- **Edit mode**: Private key and passphrase cleared, placeholder set to "Leave blank to keep current"
- **Card display**: SSH repos show `Key: {ssh_key_fingerprint}` instead of `User: ... · Token: ********`
- **Credential type badge**: Shows "SSH" in badge

## Alternatives Considered

None — this is a test coverage gap fill, not an architectural decision. The approach is determined by the existing test patterns.
