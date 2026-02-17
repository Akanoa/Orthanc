# Research: CA Credentials via Environment Variables

## R1: PEM Content in Environment Variables

**Decision**: Accept PEM-armored content directly in `ORTHANC_CA_KEY` and `ORTHANC_CA_CERT` environment variables, with `\n` escape sequence normalization.

**Rationale**: PEM is the standard text encoding for X.509 certificates and private keys. Most PaaS platforms (Clever Cloud, Heroku, Fly.io, Railway) support multi-line env var values but some inject them with literal `\n` instead of actual newlines. Normalizing `\n` to real newlines before parsing covers both cases.

**Alternatives considered**:
- Base64-encoded DER: More compact but less operator-friendly (not human-readable, harder to debug). PEM is already base64-wrapped with headers, so double-encoding adds complexity.
- JSON-escaped strings: Non-standard, requires extra parsing layer.
- File path only (status quo): Requires file provisioning, which is the problem we're solving.

## R2: Precedence Order

**Decision**: Inline env vars > file path env vars > default file paths.

**Rationale**: The inline env vars represent the most explicit operator intent. If someone sets `ORTHANC_CA_KEY` with PEM content, they clearly want to use that over any file. This follows the "most specific wins" convention used by most configuration systems.

**Precedence chain**:
1. `ORTHANC_CA_KEY` / `ORTHANC_CA_CERT` (inline PEM content) -- highest priority
2. `ORTHANC_CA_KEY_PATH` / `ORTHANC_CA_CERT_PATH` (file paths) -- fallback
3. `./ca-key.pem` / `./ca-cert.pem` (default paths) -- lowest priority

## R3: BouncyCastle PEMParser from String

**Decision**: Use `StringReader` instead of `FileReader` when inline PEM content is provided. BouncyCastle's `PEMParser` accepts any `Reader`, so switching from `FileReader` to `StringReader` is trivial.

**Rationale**: The existing `loadCaKeyPair` method uses `PEMParser(new FileReader(path))`. For inline content, we use `PEMParser(new StringReader(pemContent))`. The parsing logic (PEMKeyPair extraction, X509CertificateHolder extraction) remains identical.

**Implementation approach**: Refactor `loadCaKeyPair` to accept a `Reader` for key and cert (factory method), then provide either `FileReader` or `StringReader` based on configuration.

## R4: Validation at Startup

**Decision**: Validate PEM content at `CertificateService` construction time (startup). Fail fast with descriptive error messages.

**Rationale**: The current behavior already fails at startup if files are missing or malformed (constructor calls `loadCaKeyPair` eagerly). The same approach applies to inline content -- parse during construction, throw on failure.

**Validation checks**:
1. If only one of `ORTHANC_CA_KEY`/`ORTHANC_CA_CERT` is set, fail with message indicating both must be provided together.
2. If PEM content cannot be parsed (bad headers, corrupt base64), fail with message naming which variable is invalid.
3. Key/cert mismatch detection: verify the cert's public key matches the private key's public component.
