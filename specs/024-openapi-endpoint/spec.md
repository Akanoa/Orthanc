# Feature Specification: OpenAPI Endpoint

**Feature Branch**: `024-openapi-endpoint`  
**Created**: 2026-02-17  
**Status**: Draft  
**Input**: User description: "to ease the documentation and creation of client, we need a openapi endpoint"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Download the OpenAPI specification (Priority: P1)

A developer building a client application for Orthanc needs to retrieve the machine-readable API specification. They navigate to a well-known URL and download the complete OpenAPI document describing all available endpoints, their inputs, outputs, authentication requirements, and error responses. They then feed this document into a code generator (e.g., openapi-generator, oapi-codegen, or a language-specific tool) to produce a typed client SDK.

**Why this priority**: This is the core value of the feature. Without a downloadable, accurate specification document, no client generation or external documentation tooling is possible.

**Independent Test**: Can be fully tested by requesting the OpenAPI endpoint and validating the returned document against the OpenAPI 3.x JSON Schema. Delivers immediate value for client generation.

**Acceptance Scenarios**:

1. **Given** the control-plane is running, **When** a user sends a GET request to the OpenAPI document URL, **Then** the system returns a valid OpenAPI 3.x document with a 200 status code.
2. **Given** the control-plane is running, **When** a user requests the OpenAPI document, **Then** the document contains definitions for all publicly registered API endpoints.
3. **Given** the control-plane is running, **When** a user requests the OpenAPI document in JSON format, **Then** the response Content-Type is `application/json`.
4. **Given** the control-plane is running, **When** a user requests the OpenAPI document in YAML format, **Then** the response Content-Type is `application/x-yaml` (or `text/yaml`).

---

### User Story 2 - Browse interactive API documentation (Priority: P2)

A developer or operator wants to explore the API interactively. They open the Swagger UI in a browser, browse available endpoints grouped by domain (accounts, tenants, projects, etc.), read descriptions, see required parameters, and try out requests directly from the UI. Endpoints that require authentication are clearly marked.

**Why this priority**: Interactive documentation improves developer experience significantly, but it depends on having a correct and complete OpenAPI document (P1). The Swagger UI already exists in the current codebase; this story focuses on improving its quality and accuracy.

**Independent Test**: Can be tested by opening the Swagger UI URL in a browser and verifying that endpoints are grouped, described, and show authentication requirements.

**Acceptance Scenarios**:

1. **Given** the control-plane is running, **When** a developer opens the interactive documentation URL in a browser, **Then** a browsable API documentation interface is displayed.
2. **Given** the interactive documentation is open, **When** a developer views an authenticated endpoint, **Then** the endpoint clearly indicates that authentication (session cookie) is required.
3. **Given** the interactive documentation is open, **When** a developer views any endpoint, **Then** the endpoint displays a human-readable description of its purpose, parameters, request body, and response formats.

---

### User Story 3 - Generate a typed API client from the specification (Priority: P3)

A developer downloads the OpenAPI document and uses a standard code generation tool to produce a typed client library in their language of choice. The generated client correctly handles all endpoint paths, HTTP methods, request/response bodies, query parameters, path parameters, and authentication headers without manual adjustment.

**Why this priority**: This is the ultimate goal motivating the feature, but it is downstream of having a correct and complete OpenAPI document. If the spec is accurate and complete, client generation works out of the box.

**Independent Test**: Can be tested by downloading the OpenAPI document, running a standard code generator against it, and verifying the generated client compiles and matches the API surface.

**Acceptance Scenarios**:

1. **Given** a developer has downloaded the OpenAPI document, **When** they run a standard OpenAPI code generator, **Then** the generator produces a client without errors or warnings.
2. **Given** a generated client exists, **When** the developer inspects the client, **Then** every documented endpoint has a corresponding typed method with correct parameters and return types.

---

### Edge Cases

- What happens when a client requests the OpenAPI document with an unsupported `Accept` header? The system should return the default format (JSON) rather than failing.
- What happens when new endpoints are added to the control-plane? The OpenAPI document must automatically reflect them without manual synchronization.
- What happens if the OpenAPI document URL is accessed concurrently by many clients? The document should be served efficiently without regeneration on every request.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST expose a dedicated endpoint that returns the complete OpenAPI 3.x specification document for the control-plane API.
- **FR-002**: The OpenAPI document MUST be available in JSON format.
- **FR-003**: The OpenAPI document MUST be available in YAML format (via content negotiation or a separate URL).
- **FR-004**: The OpenAPI document MUST include all registered API endpoints with their HTTP methods, paths, and operation summaries.
- **FR-005**: The OpenAPI document MUST declare authentication/security requirements on endpoints that require a session, so that generated clients and documentation accurately reflect which endpoints are public and which require authentication.
- **FR-006**: Each endpoint in the OpenAPI document MUST include a human-readable description explaining its purpose and behavior.
- **FR-007**: The OpenAPI document MUST include request body schemas, response schemas, and error response schemas for all endpoints.
- **FR-008**: The OpenAPI document MUST group endpoints by domain using tags (e.g., Account, Tenants, Members, Invitations, Projects, Enrollment, Audit, WebAuthn, Session, Operations).
- **FR-009**: The OpenAPI document MUST be accessible without authentication (it is public documentation).
- **FR-010**: The interactive API documentation (Swagger UI) MUST remain available and use the improved OpenAPI document as its data source.
- **FR-011**: The OpenAPI document MUST automatically stay in sync with endpoint definitions — adding or modifying an endpoint in code must be reflected in the document without manual steps.
- **FR-012**: The OpenAPI document endpoint(s) MUST include CORS headers allowing access from any origin, so that browser-based developer tools and external OpenAPI viewers can fetch the specification cross-origin.

### Key Entities

- **OpenAPI Document**: The machine-readable API specification conforming to the OpenAPI 3.x standard. Contains metadata (title, version, description), server URLs, endpoint paths, schemas, and security definitions.
- **Security Scheme**: A declaration in the OpenAPI document describing the authentication mechanism (cookie-based session) used by protected endpoints.

## Security Considerations

The OpenAPI document endpoints (`/openapi.json`, `/openapi.yaml`) are explicitly public (FR-009). This is justified: the document describes the API surface and contains no secrets, credentials, or user data. The Swagger UI at `/docs` is similarly public. No new attack surface is introduced by this feature.

The securityIn migration improves security posture by making authentication requirements visible in the OpenAPI specification — previously, all endpoints appeared unauthenticated in the generated documentation despite requiring session cookies at runtime.

CORS is scoped exclusively to the OpenAPI document endpoints (FR-012). No CORS headers are added to authenticated API endpoints.

## Clarifications

### Session 2026-02-17

- Q: Should the OpenAPI document endpoint support CORS for cross-origin browser access? → A: Enable CORS on the OpenAPI document endpoint(s) only (allow all origins).

## Assumptions

- The OpenAPI document is generated at runtime from endpoint definitions (not maintained as a separate static file), ensuring it is always in sync.
- JSON is the default format; YAML is a secondary format.
- The Swagger UI path and OpenAPI document path follow standard conventions (e.g., `/docs` for Swagger UI, `/docs/openapi.json` and `/docs/openapi.yaml` for the raw specification).
- No API versioning of the OpenAPI endpoint itself is needed — it describes the current API version.
- The OpenAPI document does not expose internal/private endpoints (e.g., cluster-internal gRPC services are excluded).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The OpenAPI document is retrievable at a well-known URL and passes validation against the official OpenAPI 3.x JSON Schema with zero errors.
- **SC-002**: 100% of the control-plane REST endpoints are represented in the OpenAPI document with correct paths, methods, and parameter definitions.
- **SC-003**: All authenticated endpoints in the OpenAPI document declare a security requirement, and all public endpoints do not — enabling accurate client generation.
- **SC-004**: A standard code generator (e.g., openapi-generator-cli) can consume the document and produce a compilable client library without manual fixes.
- **SC-005**: Every endpoint in the document includes a human-readable description (no empty or placeholder descriptions).
- **SC-006**: Developers can access the interactive API documentation and the raw OpenAPI document within 2 seconds of page load under normal conditions.
