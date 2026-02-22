# Feature Specification: Normalize AI Provider Credentials

**Feature Branch**: `054-normalize-ai-credentials`
**Created**: 2026-02-22
**Status**: Draft
**Input**: User description: "We want to be able to duplicate an AI provider to not have to re-enter api key for each model definition. These ease the project AI provider configuration for the user. We can either normalize the AI provider credentials in a separated table or duplicate the row, I have to say that I prefer the normalization over the duplication."

## Clarifications

### Session 2026-02-22

- Q: Fundamental approach — Normalize credentials into a separate table, or add a simpler "Duplicate" button on existing providers? → A: Normalize (Option A). Key rotation is the deciding factor — centralized credentials allow rotating once instead of N times. Credentials management lives as a subsection within the AI Providers UI section.
- Q: Should endpoint URL live on the credential or on the provider configuration? → A: URL on credential (Option A). Credential holds provider type + URL + key together. Different servers = different credentials.
- Q: When creating a provider, can users create a credential inline or must they create credentials separately first? → A: Inline + separate (Option B). The credential dropdown includes a "New credential..." option that expands an inline form. The credential subsection still exists for management (edit, delete, key rotation).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Create a Shared Credential (Priority: P1)

A project administrator wants to store their Anthropic API key once and reuse it across multiple provider configurations (e.g., one for Claude Sonnet with a specific default model, another for Claude Opus). They navigate to the project's AI Providers section, create a named credential (e.g., "My Anthropic Key"), entering the API key once. This credential is now available for selection when adding or editing provider configurations.

**Why this priority**: This is the foundational capability. Without shared credentials, the entire feature has no value. Users currently have to re-enter the same API key for every provider configuration targeting the same service, which is tedious and error-prone.

**Independent Test**: Can be fully tested by creating a credential, verifying it appears in the credential list, and confirming the API key is stored (indicated by a "has key" status). Delivers immediate value by centralizing credential management.

**Acceptance Scenarios**:

1. **Given** a project with no credentials, **When** the user creates a new credential with a label, provider type, endpoint URL, and API key, **Then** the credential is saved and displayed in the credentials list with a "has key" indicator.
2. **Given** an existing credential, **When** the user views the credentials list, **Then** the API key is never displayed — only a boolean indicator shows whether a key is configured.
3. **Given** a credential with label "My Anthropic Key" already exists in the project, **When** the user tries to create another credential with the same label, **Then** the system rejects it with a duplicate label error.

---

### User Story 2 - Add Provider Configuration Using a Shared Credential (Priority: P1)

A project administrator wants to add a new AI provider configuration (e.g., "Claude Sonnet for Code Review") that references an existing shared credential instead of entering an API key directly. When adding a provider, they select a credential from a dropdown, then only need to specify the label and default model. The endpoint URL and provider type are inherited from the credential.

**Why this priority**: This is the core workflow that eliminates repeated key entry. Without linking providers to credentials, the normalization has no practical benefit.

**Independent Test**: Can be tested by creating a credential, then adding a provider configuration that references it. Verify the provider appears in the list and can successfully test connectivity using the linked credential's API key.

**Acceptance Scenarios**:

1. **Given** an existing credential "My Anthropic Key", **When** the user adds a new provider and selects that credential from the dropdown, **Then** the provider type and endpoint URL fields are auto-filled from the credential and the user only needs to provide a label and optional default model.
2. **Given** no credentials exist yet, **When** the user adds a new provider and selects "New credential..." from the credential dropdown, **Then** an inline credential form expands where they can enter the credential label, provider type, endpoint URL, and API key, and upon saving both the credential and provider are created together.
3. **Given** a provider linked to a credential, **When** the user tests the connection, **Then** the system uses the credential's decrypted API key for the connectivity test and returns available models.
4. **Given** a provider linked to a credential, **When** the user views the provider list, **Then** the provider displays which credential it uses (by credential label).

---

### User Story 3 - Edit and Delete Credentials (Priority: P2)

A project administrator wants to rotate an API key. They edit an existing credential and provide the new key. All provider configurations linked to that credential automatically use the updated key — no need to update each provider individually. They can also delete unused credentials.

**Why this priority**: Key rotation is a common operational need. Centralizing credentials means rotating once instead of N times. Important for security but not required for initial functionality.

**Independent Test**: Can be tested by creating a credential, linking two providers to it, updating the credential's API key, and verifying both providers can still connect using the new key. Delete can be tested by removing an unlinked credential.

**Acceptance Scenarios**:

1. **Given** a credential linked to three provider configurations, **When** the user updates the credential's API key, **Then** all three providers use the new key for subsequent connectivity tests without any per-provider changes.
2. **Given** a credential linked to at least one provider, **When** the user attempts to delete it, **Then** the system prevents deletion and informs the user which providers still reference it.
3. **Given** a credential with no linked providers, **When** the user deletes it, **Then** the credential is removed and no longer appears in the list.
4. **Given** an existing credential, **When** the user edits its label, **Then** the new label is reflected in all provider configurations that reference it.

---

### User Story 4 - Migrate Existing Inline Credentials (Priority: P2)

When this feature is deployed, existing provider configurations that have inline API keys should continue to work seamlessly. The system automatically migrates inline credentials to the new normalized structure during the database migration, creating one credential per existing provider (no deduplication, since AES-GCM random IVs make encrypted key comparison impossible in SQL).

**Why this priority**: Backward compatibility is essential for a smooth upgrade. Existing users must not lose access to their configured providers.

**Independent Test**: Can be tested by setting up providers with inline keys before migration, running the migration, and verifying that providers still function and new credential entities exist.

**Acceptance Scenarios**:

1. **Given** two existing Anthropic providers with inline API keys, **When** the migration runs, **Then** each provider gets its own credential (one credential per provider, no deduplication — AES-GCM random IV makes encrypted key comparison impossible in SQL). Users can consolidate duplicate credentials manually after migration.
2. **Given** an existing provider with an inline API key, **When** the migration runs and the user subsequently tests the connection, **Then** connectivity works identically to before migration.
3. **Given** existing providers with different provider types (Anthropic, OpenAI), **When** the migration runs, **Then** separate credentials are created for each provider type.

---

### Edge Cases

- What happens when a user wants to change a credential's provider type? Provider type is immutable after creation. Users must create a new credential with the desired provider type and reassign their providers to it.
- What happens when all providers linked to a credential are deleted? The credential remains available for future use (orphaned credentials are allowed).
- What happens during migration with multiple providers of the same type? Each existing provider gets its own credential (one-to-one), reusing the provider's label. No deduplication is attempted because AES-GCM encryption with random IVs makes byte-level key comparison impossible in SQL. Users can consolidate duplicate credentials manually after migration.
- What happens when a user creates a provider without selecting a credential? The system requires a credential selection — inline API keys on provider configurations are no longer supported after migration.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST support creating named credentials scoped to a project, each storing a label, provider type, endpoint URL, and an encrypted API key.
- **FR-002**: System MUST enforce unique credential labels within a project.
- **FR-003**: System MUST allow provider configurations to reference a shared credential instead of storing their own API key.
- **FR-004**: System MUST auto-fill provider type and endpoint URL from the selected credential when creating or editing a provider configuration.
- **FR-005**: System MUST use the linked credential's API key when testing provider connectivity or fetching models.
- **FR-006**: System MUST propagate credential updates (API key rotation, label change) to all linked provider configurations without requiring per-provider edits.
- **FR-007**: System MUST prevent deletion of credentials that are still referenced by at least one provider configuration, displaying which providers depend on it.
- **FR-008**: System MUST treat provider type as immutable after credential creation. The provider type is set once during creation and cannot be changed via update. Users who need a different provider type must create a new credential.
- **FR-009**: System MUST automatically migrate existing inline API keys to the normalized credential structure during deployment, preserving full backward compatibility.
- **FR-010**: System MUST never expose raw API keys in responses, logs, or the UI — only a boolean "has key" indicator.
- **FR-011**: System MUST allow editing a credential's label, endpoint URL, and API key.
- **FR-012**: System MUST display the linked credential's label on each provider configuration in the UI.
- **FR-013**: System MUST require a credential selection when creating a new provider configuration (no more inline API keys).
- **FR-014**: System MUST offer a "New credential..." option in the credential dropdown when adding a provider, expanding an inline credential creation form so users can create a credential without leaving the provider creation flow.

### Key Entities

- **Credential**: A named, project-scoped container for API access information. Holds a label, provider type (anthropic, openai, gemini, etc.), endpoint URL, and an encrypted API key. Multiple provider configurations can reference the same credential.
- **Provider Configuration**: A project-scoped AI provider setup that specifies a label, a default model, and a reference to a credential. No longer stores its own API key or endpoint URL — these are inherited from the linked credential.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can configure multiple AI providers sharing the same API key by entering the key only once.
- **SC-002**: Rotating an API key for N provider configurations requires exactly one edit operation (updating the shared credential), not N edits.
- **SC-003**: Existing provider configurations continue to function identically after the migration with no user intervention required.
- **SC-004**: Adding a new provider configuration that reuses an existing credential takes fewer steps than the current flow (no key entry, no endpoint entry, no provider type selection).
- **SC-005**: All credential data remains encrypted at rest and is never exposed through the API or UI.

## Security Considerations

This feature does not introduce new attack surface beyond what the existing AI provider feature (050) already exposed. The security posture remains identical:

- **Encryption at rest**: All API keys are encrypted with AES-256-GCM via the existing `EncryptionService` before storage. Keys are only decrypted in-memory for connectivity tests — never persisted in plaintext.
- **No key exposure**: API keys are never included in API responses, logs, or error messages. Responses include only a `has_api_key` boolean indicator.
- **Authentication**: All credential and provider endpoints require session-cookie authentication (passkey-based). No unauthenticated access.
- **Authorization**: Credential mutations (create, update, delete) require project ownership or `ManageAnyProject` permission. List operations require tenant membership.
- **Referential integrity**: Credentials cannot be deleted while providers reference them, preventing accidental loss of shared keys.
- **Migration safety**: The Flyway migration operates on encrypted bytes directly — no plaintext keys are materialized during migration.

## Assumptions

- The existing AES-256-GCM encryption mechanism (`EncryptionService`) will be reused for credential storage — no new encryption infrastructure is needed.
- The adaptive UI behavior (hiding URL fields for cloud providers, provider-specific labels) will move from the provider form to the credential form, since those fields now live on the credential.
- The migration creates one credential per existing provider (no deduplication). AES-GCM encryption uses a random 12-byte IV per encryption, making byte-level comparison of encrypted keys impossible in pure SQL. Users can consolidate duplicate credentials manually after migration.
- Provider configurations will retain their `label` and `default_model` fields. Only `encrypted_api_key`, `provider_type`, and `endpoint_url` move to the credential entity.
