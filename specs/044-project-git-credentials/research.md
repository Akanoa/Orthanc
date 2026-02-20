# Research: Project Git Repository Credentials

## R1: Symmetric Encryption Library

**Decision**: Use `javax.crypto` (AES-256-GCM) from the JDK, which is already available via BouncyCastle provider.

**Rationale**: The control-plane already depends on BouncyCastle (`bcpkix-jdk18on` 1.83, `bcprov-jdk18on` 1.83) for X.509 certificate generation. `javax.crypto.Cipher` with `AES/GCM/NoPadding` is the standard JDK approach. AES-256-GCM provides authenticated encryption (confidentiality + integrity). No new dependencies needed.

**Alternatives considered**:
- **Google Tink**: Higher-level API, but adds a new dependency for a single use case. Over-engineered for this scope.
- **BouncyCastle direct API**: More verbose than `javax.crypto`, no advantage since JDK already supports AES-GCM.

## R2: Encryption Key Management

**Decision**: Load a 256-bit encryption key from environment variable `ORTHANC_ENCRYPTION_KEY` (Base64-encoded). Application refuses to start if missing. Store a SHA-256 fingerprint of the key in a `system_settings` table on first use and verify on subsequent startups.

**Rationale**: Environment variables are the established pattern for secrets in this project (CA key, database password). Clever Cloud supports environment variables natively. The key fingerprint prevents silent data corruption when the key changes.

**Alternatives considered**:
- **HashiCorp Vault / AWS KMS**: External dependency, more complex deployment. Unnecessary for a single-instance deployment.
- **Derived from CA private key**: Couples encryption lifecycle to certificate lifecycle. If CA key rotates, all credentials become unreadable.

## R3: Encryption Scheme Details

**Decision**: AES-256-GCM with per-row 12-byte random IV (nonce). Store as `iv || ciphertext || auth_tag` in a single `BYTEA` column. Each credential field (token, private_key, passphrase) is encrypted individually.

**Rationale**: GCM provides authenticated encryption (detects tampering). Per-row IV ensures identical plaintext values produce different ciphertexts. 12-byte IV is the recommended length for AES-GCM. Storing IV+ciphertext+tag together simplifies the schema.

**Alternatives considered**:
- **AES-CBC + HMAC**: Two-step (encrypt then MAC), more error-prone. GCM combines both in one operation.
- **ChaCha20-Poly1305**: Excellent algorithm but less standard in JDK ecosystem. AES-GCM has hardware acceleration on most CPUs.

## R4: Database Schema Strategy

**Decision**: Create a new `project_repositories` table (V019) with FK to `projects`. Credentials stored as encrypted `BYTEA` columns. A `system_settings` table stores the encryption key fingerprint.

**Rationale**: Dedicated table follows the spec requirement (FR-017) and supports multiple repositories per project. Separating from the `projects` table keeps the schema clean and avoids wide-row performance issues with large encrypted blobs.

**Alternatives considered**:
- **Add columns to `projects` table**: Would only support one repo per project, contradicts the multi-repo requirement.
- **Separate `project_credentials` table**: Extra join for every query. Better to co-locate URL + credentials in one row since they always travel together.

## R5: API Design

**Decision**: New REST endpoints under `/api/v1/projects/{project_id}/repositories` following existing Tapir patterns. CRUD operations on project repositories. A separate `POST .../test-connection` endpoint for optional validation.

**Rationale**: Follows the existing endpoint structure (project-scoped resources). Tapir + Circe JSON serialization matches the established pattern. Authorization reuses `ProjectEndpoints` patterns (session cookie + tenant membership + ownership check).

**Alternatives considered**:
- **Extend existing PUT /projects/{id}**: Would conflate project rename with repository management. Violates single-responsibility.
- **gRPC-only**: UI needs REST. gRPC is for node-to-control-plane communication.

## R6: Test Connection Implementation

**Decision**: The control-plane executes `git ls-remote` equivalent via JGit library or a subprocess call to validate credentials. Returns success/failure without cloning the repository.

**Rationale**: `git ls-remote` is the lightest-weight way to verify credentials — it only queries refs without downloading objects. JGit (pure Java) avoids requiring git binary on the server, but a subprocess call is simpler and the server already has git installed.

**Alternatives considered**:
- **Full clone**: Too slow and resource-intensive for a validation check.
- **HTTP HEAD request**: Doesn't verify git protocol or credentials, only URL reachability.
- **Skip entirely**: Decided against per clarification — optional button is a good UX compromise.

## R7: Credential Masking Strategy

**Decision**: API responses include `credential_type` ("HTTPS" or "SSH"), masked `username` (full value — not a secret), and for SSH keys a fingerprint (SHA-256 of the public key derived from the private key). Tokens and private keys are never returned.

**Rationale**: The username is needed for display and editing. The token/key must never leave the server except during provisioning to agents over mTLS. SSH key fingerprint helps users identify which key is configured.

**Alternatives considered**:
- **Return last 4 chars of token**: Could leak information. Unnecessary since tokens are opaque.
- **Return nothing**: Poor UX — user can't tell what's configured.
