# Research: OpenAPI Endpoint

**Feature**: 024-openapi-endpoint | **Date**: 2026-02-17

## R1: Tapir securityIn Migration (cookie-based auth)

**Decision**: Use `auth.apiKey(cookie[String]("session"))` via `.securityIn()` on all authenticated endpoints. Use non-optional `String` (not `Option[String]`) so the OpenAPI spec marks endpoints as *requiring* authentication.

**Rationale**: `auth.apiKey` is the correct Tapir wrapper for cookie-based API keys. It generates an OpenAPI `securityScheme` with `type: apiKey`, `in: cookie`, `name: session`. Using `String` (non-optional) produces a single security requirement on the endpoint; using `Option[String]` produces *two* requirements (one empty = unauthenticated allowed, one with the scheme), which is incorrect for endpoints that truly require auth.

**Alternatives considered**:
- `auth.bearer(...)` — wrong: reads from `Authorization` header, not cookies.
- `auth.httpBasic(...)` — wrong: HTTP Basic scheme, not applicable.
- Keep `Option[String]` in `securityIn` — rejected: produces misleading "optional auth" in OpenAPI spec.

**Implementation pattern**: Define a shared `PartialServerEndpoint` via `serverSecurityLogic` that validates the session cookie and returns an `AuthContext`. Each endpoint class extends this base instead of defining its own cookie input. The existing `AuthDirectives` logic moves into the `serverSecurityLogic` block.

```scala
// Type signature change per endpoint:
// Before: PublicEndpoint[(Option[String], ...), ErrorResponse, Output, Any]
// After:  Endpoint[String, Input, ErrorResponse, Output, Any]
//
// serverLogic change:
// Before: .serverLogic { case (maybeCookie, input) => ... }
// After:  .serverLogic { (ctx: AuthContext) => (input) => ... }
```

## R2: CORS on OpenAPI Document Endpoints

**Decision**: Add `pekko-http-cors` dependency and apply `cors()` directive selectively to the OpenAPI document routes only.

**Rationale**: `pekko-http-cors` is the official CORS module for Pekko HTTP, published alongside the main library. It handles preflight (`OPTIONS`) requests, `Vary: Origin`, and credential negotiation correctly. Wrapping only the doc endpoints ensures no CORS headers leak onto the authenticated API routes.

**Alternatives considered**:
- Manual `respondWithHeaders` — rejected: does not handle preflight negotiation per the CORS spec; only suitable for trivial `Access-Control-Allow-Origin: *` cases.
- CORS on all routes — rejected: out of scope; only the OpenAPI doc endpoints need cross-origin access (FR-012).
- No CORS — rejected: spec requires it (FR-012, clarification session).

**Dependency**:
```scala
"org.apache.pekko" %% "pekko-http-cors" % PekkoHttpVersion  // 1.1.0
```

**Usage**: `cors(corsSettings) { openApiJsonRoute ~ openApiYamlRoute }`

## R3: Raw OpenAPI Document Endpoints (JSON + YAML)

**Decision**: Generate the OpenAPI document once at startup using `OpenAPIDocsInterpreter`, serialize to both JSON and YAML strings, and serve them from dedicated `GET /openapi.json` and `GET /openapi.yaml` endpoints. Additionally, configure `SwaggerInterpreter` to rename the embedded YAML path from `docs.yaml` to `openapi.yaml`.

**Rationale**: `SwaggerInterpreter` already serves raw YAML at `/docs/docs.yaml` but does not serve JSON. For client generation, both formats are needed at predictable, well-known URLs outside the `/docs` Swagger UI prefix. Generating once at startup (as a `val` or `lazy val`) avoids CPU cost on every request — the spec is static.

**Alternatives considered**:
- Rely solely on SwaggerInterpreter's built-in YAML — rejected: no JSON support, path is nested under `/docs/`.
- Generate per request — rejected: CPU-intensive for 38+ endpoints; the spec doesn't change at runtime.
- Static file checked into VCS — rejected: violates FR-011 (must stay in sync automatically).

**Implementation**:
```scala
val openApiDocs: OpenAPI = OpenAPIDocsInterpreter()
  .toOpenAPI(allEndpoints, "Orthanc Control-Plane API", "0.1.0")
val jsonString: String = Printer.spaces2.print(openApiDocs.asJson)
val yamlString: String = openApiDocs.toYaml
```

## R4: Swagger UI Customisation

**Decision**: Customise `SwaggerInterpreter` with enriched `Info` metadata (description, version) and rename `yamlName` to `openapi.yaml` for consistency. Keep the default `/docs` path prefix.

**Rationale**: The current `SwaggerInterpreter()` call uses bare strings for title and version with no description, contact, or license info. Adding these makes the interactive documentation more professional and useful.

**Alternatives considered**:
- Change path prefix to `/api/docs` — rejected: adds complexity without value; `/docs` is the standard convention.
- Add `servers` to the OpenAPI info — deferred: server URLs are deployment-specific and not part of the current spec scope.

## R5: Endpoint Descriptions

**Decision**: Add `.description(...)` to all 38 endpoints. Only `HealthEndpoint` and `VersionEndpoint` currently have descriptions; the remaining 36 have only `.summary()`.

**Rationale**: FR-006 requires every endpoint to include a human-readable description. Descriptions provide longer context than summaries and are essential for generated documentation quality. Summaries remain as-is (they serve as the short-form label in Swagger UI).

**No alternatives to consider**: This is a straightforward annotation task with no design tradeoffs.
