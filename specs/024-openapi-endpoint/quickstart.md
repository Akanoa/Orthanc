# Quickstart: OpenAPI Endpoint

**Feature**: 024-openapi-endpoint | **Date**: 2026-02-17

## What This Feature Does

Exposes the Orthanc control-plane API specification as a downloadable OpenAPI 3.x document at well-known URLs, and improves the existing Swagger UI with accurate security annotations and endpoint descriptions.

## Implementation Steps (High-Level)

### Step 1: Add pekko-http-cors dependency

Add `"org.apache.pekko" %% "pekko-http-cors" % PekkoHttpVersion` to `build.sbt`.

### Step 2: Define shared security input

Create `AuthEndpointSecurity.scala` with a `PartialServerEndpoint` that uses `auth.apiKey(cookie[String]("session"))` and `serverSecurityLogic` to validate the session and produce an `AuthContext(accountId: UUID)`.

### Step 3: Migrate authenticated endpoints

For each of the 34 authenticated endpoints:
1. Replace `.in(cookie[Option[String]]("session"))` with the shared security base
2. Change `serverLogic` to accept `(AuthContext) => (Input) => ...` pattern
3. Add `.description("...")` text

### Step 4: Add descriptions to public endpoints

Add `.description("...")` to the 4 WebAuthn endpoints (health and version already have descriptions).

### Step 5: Create raw OpenAPI document endpoints

Create `OpenApiEndpoints.scala` with:
- `GET /openapi.json` — serves pre-generated JSON
- `GET /openapi.yaml` — serves pre-generated YAML
- Generate the OpenAPI doc once at startup using `OpenAPIDocsInterpreter`

### Step 6: Wire CORS and new routes

In `ApiRoutes.scala`:
- Wrap the OpenAPI document routes with `cors()` directive
- Add new endpoints to the route concatenation
- Optionally customize `SwaggerInterpreter` with richer `Info` metadata

### Step 7: Test

- Unit test: validate the generated OpenAPI document against OpenAPI 3.x schema
- Unit test: verify all 38+ endpoints are present in the document
- Unit test: verify authenticated endpoints have security requirements
- Unit test: verify public endpoints have no security requirements
- Integration test: run openapi-generator-cli on the document and verify output compiles

## Key Files to Modify

| File | Change |
|------|--------|
| `build.sbt` | Add pekko-http-cors dependency |
| `AuthEndpointSecurity.scala` | **NEW** — shared securityIn + serverSecurityLogic |
| `SessionEndpoints.scala` | Migrate to securityIn, add descriptions |
| `AccountEndpoints.scala` | Migrate to securityIn, add descriptions |
| `TenantEndpoints.scala` | Migrate to securityIn, add descriptions |
| `InvitationEndpoints.scala` | Migrate to securityIn, add descriptions |
| `MembershipEndpoints.scala` | Migrate to securityIn, add descriptions |
| `ProjectEndpoints.scala` | Migrate to securityIn, add descriptions |
| `EnrollmentEndpoints.scala` | Migrate to securityIn, add descriptions |
| `AuditEndpoints.scala` | Migrate to securityIn, add descriptions |
| `WebAuthnEndpoints.scala` | Add descriptions only |
| `OpenApiEndpoints.scala` | **NEW** — raw JSON/YAML serving endpoints |
| `ApiRoutes.scala` | CORS directive, SwaggerInterpreter customization |
| `Main.scala` | Wire new endpoints |
| `OpenApiSpec.scala` | **NEW** — tests |

## Verification

After implementation, run:
```bash
sbt test
```

Then start the server and verify:
- `GET /openapi.json` returns valid OpenAPI JSON
- `GET /openapi.yaml` returns valid OpenAPI YAML
- `GET /docs` shows Swagger UI with padlock icons on authenticated endpoints
- CORS headers present on `/openapi.json` and `/openapi.yaml` responses
