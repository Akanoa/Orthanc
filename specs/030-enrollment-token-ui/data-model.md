# Data Model: Enrollment Token Creation UI

## Existing Entities (no changes)

### Enrollment Token

Already defined in the backend. The UI consumes the existing REST API response.

| Field | Type | Description |
|-------|------|-------------|
| tokenId | UUID | Unique identifier for the token |
| tokenSecret | String | Base64url-encoded secret, returned only at creation time |

### Create Token Request

Already defined in the backend.

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| label | String | No | Optional human-readable label for the token |

## No New Entities

This feature adds no new data model entities, database tables, or API contracts. It purely adds a frontend UI layer on top of the existing `POST /api/v1/projects/{projectId}/enrollment-tokens` endpoint.

## UI State (transient, in-memory only)

| State | Type | Description |
|-------|------|-------------|
| tokenResult | Object or null | Holds `{ tokenId, tokenSecret }` after creation. Cleared on dismiss. Never persisted. |
| canCreateToken | Boolean | Derived from tenant role (OWNER or ADMIN). Controls button visibility. |
