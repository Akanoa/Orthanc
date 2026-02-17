# Data Model: OpenAPI Endpoint

**Feature**: 024-openapi-endpoint | **Date**: 2026-02-17

## Overview

This feature introduces no new persistent entities (no database tables, no migrations). All data is derived at runtime from existing Tapir endpoint definitions. The "data model" for this feature is the structure of the OpenAPI document itself and the security scheme declaration.

## Entities

### OpenAPI Document (runtime, non-persistent)

The machine-readable API specification generated at application startup from Tapir endpoint definitions.

| Field | Type | Description |
|-------|------|-------------|
| openapi | String | OpenAPI spec version (e.g., "3.1.0") |
| info.title | String | API title: "Orthanc Control-Plane API" |
| info.version | String | API version: "0.1.0" |
| info.description | String | Human-readable API description |
| paths | Map[String, PathItem] | All REST endpoint definitions |
| components.securitySchemes | Map[String, SecurityScheme] | Authentication scheme declarations |
| components.schemas | Map[String, Schema] | Request/response body schemas |
| tags | List[Tag] | Endpoint grouping tags |

**Lifecycle**: Created once at application startup. Immutable for the lifetime of the process. Regenerated on restart (reflects any code changes).

### Security Scheme: SessionCookie

Declared in `components.securitySchemes` of the OpenAPI document.

| Field | Value | Description |
|-------|-------|-------------|
| type | apiKey | OpenAPI security scheme type |
| in | cookie | Location of the credential |
| name | session | Name of the cookie |

**Applied to**: All endpoints that require authentication (accounts, tenants, members, invitations, projects, enrollment, audit).

**Not applied to**: Public endpoints (health, version, WebAuthn ceremonies, the OpenAPI document itself).

### AuthContext (runtime, non-persistent)

The authenticated principal returned by `serverSecurityLogic` after validating the session cookie. Replaces the current ad-hoc cookie extraction pattern.

| Field | Type | Description |
|-------|------|-------------|
| accountId | UUID | The authenticated user's account identifier |

**Lifecycle**: Created per request during security logic evaluation. Passed to the main `serverLogic` handler. Discarded after request completion.

## Relationships

```
Endpoint definitions (code) ──generates──> OpenAPI Document (runtime)
                                              │
                                              ├── paths (all 38+ endpoints)
                                              ├── components.securitySchemes (SessionCookie)
                                              └── components.schemas (request/response types)

AuthContext ──produced by──> serverSecurityLogic (validates session cookie)
           ──consumed by──> serverLogic (each authenticated endpoint handler)
```

## State Transitions

None. This feature has no stateful entities. The OpenAPI document is immutable once generated, and `AuthContext` is a per-request value object.
