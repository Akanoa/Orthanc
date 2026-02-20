# Research: SSH Repository Connection Testing

**Date**: 2026-02-20
**Status**: Complete — no unknowns to resolve

## SSH Connection Test Approach

### Decision
Use `git ls-remote --exit-code` with `GIT_SSH_COMMAND` environment variable, mirroring the existing HTTPS test-connection pattern.

### Rationale
The HTTPS test-connection already uses `git ls-remote` via `ProcessBuilder`. Using the same approach for SSH ensures consistency, reuses the same git binary (guaranteed available in the runtime), and validates the full SSH connection chain (DNS, TCP, SSH handshake, authentication, git protocol). Alternative approaches (JSch, Apache MINA SSHD) would add a new dependency and test a different code path than what agents actually use.

### Alternatives Considered
- **JSch (Java SSH library)**: Pure Java, no temp files needed for key material, but adds a new dependency and doesn't test the same `git` binary that agents use. Rejected for consistency.
- **Apache MINA SSHD**: Similar to JSch — pure Java SSH, heavyweight dependency. Rejected.
- **`ssh -T git@host`**: Tests SSH connectivity but not git repository access specifically. Rejected for incomplete validation.

## Passphrase Handling

### Decision
Use `SSH_ASKPASS` mechanism with a temporary script that echoes the passphrase.

### Rationale
When an SSH key is passphrase-protected, `ssh` needs the passphrase non-interactively. The `SSH_ASKPASS` env var points to a program that `ssh` invokes to get the passphrase. Combined with `SSH_ASKPASS_REQUIRE=force` and `DISPLAY=""`, this works reliably in headless environments (CI, server). The askpass script is a temp file cleaned up alongside the key file.

### Key Constraints
- `BatchMode=yes` MUST NOT be used when a passphrase is needed (it disables ASKPASS)
- `BatchMode=yes` SHOULD be used when no passphrase is present (prevents any interactive prompt)
- `SSH_ASKPASS_REQUIRE=force` requires OpenSSH 8.4+ (available in the CI Docker image based on Ubuntu noble)
- `DISPLAY=""` must be set for SSH_ASKPASS to work when no X11 display is available

### Alternatives Considered
- **ssh-agent + ssh-add**: More complex (spawn agent, add key, set socket, kill agent), but functionally equivalent. Rejected for unnecessary complexity in a one-shot test scenario.
- **expect/sshpass**: External dependencies not guaranteed in the runtime. Rejected.

## Host Key Verification

### Decision
Disable strict host key checking for the connection test: `-o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null`.

### Rationale
The connection test validates connectivity and authentication, not host identity. The control plane has no persistent `known_hosts` file, and requiring one would mean the first test always fails. This is acceptable because: (1) the test is user-initiated and informational, (2) agents will have their own host key policy configured at task execution time, (3) the HTTPS test similarly doesn't validate TLS certificates beyond what git defaults provide.

### Alternatives Considered
- **StrictHostKeyChecking=accept-new**: Auto-accepts on first connect but rejects changes. Requires a persistent known_hosts file. Rejected — adds state management complexity with no user benefit for a connectivity test.

## Timeout

### Decision
30-second timeout using `process.waitFor(30, TimeUnit.SECONDS)`. If timeout expires, destroy the process and return a failure.

### Rationale
SC-002 requires completion within 30 seconds. SSH connections to unreachable hosts can hang for minutes (TCP SYN timeout is typically 75+ seconds). A 30-second timeout provides adequate time for legitimate connections while preventing indefinite hangs. The existing HTTPS test has no explicit timeout (uses blocking `process.waitFor()`), but SSH hosts are more likely to be unreachable or firewalled.

## Temporary File Security

### Decision
Use `Files.createTempFile()` with `PosixFilePermissions.fromString("rw-------")` (0600) for key files and `"rwx------"` (0700) for askpass scripts. Clean up in `finally` block.

### Rationale
Private keys must be readable only by the owning process. The `finally` block ensures cleanup even on exceptions or timeouts. Using `Files.createTempFile()` generates unique filenames, avoiding race conditions.

### Edge Case: Windows
The control plane runs on Linux in production and CI. `PosixFilePermissions` throws on Windows. Since the HTTPS test also uses `ProcessBuilder` with `git`, and `git` is a Linux-native tool in this context, this is acceptable. If Windows support is needed later, a `#[cfg]`-style conditional can be added (but this is out of scope).

## Error Message Sanitization

### Decision
Capture `git ls-remote` stderr/stdout output and return it in the error message, but never include the private key path, passphrase, or key content. The temp file path is acceptable (it's an opaque temp path, not credential material).

### Rationale
FR-007 requires no credential secrets in responses. Git error messages may include the repository URL (which contains the host and path, not credentials for SSH) and SSH error codes, which are safe to return to the user.
