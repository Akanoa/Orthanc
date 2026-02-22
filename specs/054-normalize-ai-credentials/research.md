# Research: Normalize AI Provider Credentials

**Feature**: 054-normalize-ai-credentials
**Date**: 2026-02-22

## R1: Migration Strategy — Deduplication Feasibility

**Decision**: One credential per existing provider (no deduplication during migration)

**Rationale**: The existing `encrypted_api_key` column stores AES-256-GCM ciphertext with a random 12-byte IV per encryption. The same plaintext API key produces different ciphertext each time. This makes byte-level comparison of encrypted keys impossible in pure SQL. Deduplication would require either:
- A Java/Scala-based Flyway migration (decrypts, compares, re-encrypts) — fragile and complex
- A post-migration application startup hook — adds operational risk

Neither is justified for a migration that will typically involve 1–5 providers per project. Creating one credential per existing provider is safe, simple, and keeps the migration in pure SQL. Users can consolidate duplicate credentials manually after migration.

**Alternatives considered**:
1. Group by `(project_id, provider_type, endpoint_url)` and pick one key — dangerous if two providers share type+URL but have different keys (one key lost)
2. Java-based Flyway migration with decryption — too complex for the benefit
3. Application-level migration on startup — operational risk, hard to make idempotent

## R2: Credential Label Generation During Migration

**Decision**: Reuse the existing provider's label as the credential label (e.g., provider "My Claude" → credential "My Claude")

**Rationale**: Since `(project_id, label)` is unique on `project_ai_providers`, and we create exactly one credential per provider, the labels are guaranteed unique within each project. This avoids generating synthetic labels and preserves the user's naming intent. Users can rename credentials after migration.

**Alternatives considered**:
1. `{ProviderType} Key ({label})` — verbose, adds noise
2. Numbered labels ("Credential 1", "Credential 2") — poor UX
3. Provider type only ("Anthropic Key") — collides when multiple providers share a type

## R3: Provider Response — Credential Data Inclusion

**Decision**: Include credential metadata (label, provider_type, endpoint_url, has_api_key) denormalized in the provider list response via a SQL JOIN

**Rationale**: The frontend needs credential info to display provider cards (type badge, URL, key status, credential name). A separate API call per provider to fetch its credential would cause N+1 requests. Including the credential metadata in the provider response eliminates this and matches the existing response shape closely (same fields, just sourced from the credential now).

**Alternatives considered**:
1. Separate `/ai-credentials/{id}` call per provider — N+1 problem
2. Return only `credential_id`, frontend fetches credential list once — viable but adds frontend complexity for no benefit
3. GraphQL-style field selection — over-engineered for this use case

## R4: Endpoint URL on Credential — Cloud Provider Defaults

**Decision**: Cloud provider URLs (Anthropic, OpenAI, Gemini) are auto-filled on the credential form using `AI_PROVIDER_CONFIG.defaultUrl`, same as today. The adaptive form logic (show/hide URL field) moves from the provider form to the credential form.

**Rationale**: Since `endpoint_url` is now on the credential, the adaptive UI behavior must follow. When a user selects "anthropic" as provider type on the credential form, the URL field hides and auto-fills with `https://api.anthropic.com`. For "ollama" and "azure_openai", the URL field shows for manual entry. This is identical to current behavior, just on a different form.

## R5: Provider Type Immutability After Creation

**Decision**: Provider type on a credential is immutable after creation. The update endpoint and UI do not allow changing it. Users who need a different provider type create a new credential.

**Rationale**: Changing the provider type would invalidate the connectivity logic for all linked providers (different auth headers, different model endpoints, different response formats). Making it permanently immutable (rather than conditionally blocked) simplifies the contract (no `provider_type` in `UpdateAiCredentialRequest`), the service logic (no conditional check), and the UI (no conditional enable/disable). The cost is negligible — creating a new credential is trivial.

## R6: Flyway Version Number

**Decision**: Use V021 for the migration

**Rationale**: V020 is the latest existing migration (`V020__project_ai_providers.sql`). The next available version is V021.
