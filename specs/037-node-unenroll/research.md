# Research: Node Unenroll from Project (037)

## R1: REST Endpoint Design

**Decision**: Add `DELETE /api/v1/projects/{projectId}/nodes/{nodeId}` to `EnrollmentEndpoints` class, following the existing Tapir endpoint pattern.

**Rationale**: The unenroll operation is enrollment-related (it reverses enrollment). Grouping it with other enrollment endpoints (`POST .../enrollment-tokens`, `POST .../narrow-scope`, `GET .../nodes`) keeps the API surface cohesive. Adding a separate `NodeEndpoints` class for a single endpoint would add unnecessary wiring in `Main.scala`.

**Alternatives considered**:
- **Separate `NodeEndpoints` class**: Clean separation but requires new wiring in `Main.scala` (instantiation, endpoint/route aggregation). Over-engineering for one endpoint. Rejected.
- **`POST /api/v1/projects/{projectId}/nodes/{nodeId}/unenroll`**: More explicit action name, but `DELETE` on the resource is more RESTful (the node is being removed from the project's active fleet). Rejected.
- **`PATCH` with status body**: Would be appropriate for a generic status transition endpoint, but unenroll is a specific business action with side effects (audit entry, directive to agent). `DELETE` better communicates the intent. Rejected.

**Implementation details**:
- Request body: `{ "reason": "optional string" }` — uses new `UnenrollNodeRequest` case class with Circe codecs and Tapir Schema.
- Response on success: `MessageResponse("Node unenrolled")` (200 OK) — reuses existing `MessageResponse`.
- Error responses: 404 (node or project not found, also for permission denied to avoid leaking existence), 409 (wrong status — node already DRAINING/DECOMMISSIONED).
- Auth: `AuthEndpointSecurity.securedEndpoint` + `Permission.ManageNodes` via `AuthorizationService.authorize`.

---

## R2: Authorization Pattern

**Decision**: Reuse the existing `projectService.getProjectForAuth` → `authorizationService.authorize(ManageNodes)` pattern, identical to `narrowScopeRoute`.

**Rationale**: The narrow-scope endpoint already demonstrates the correct authorization flow for a node management action: look up the project to get `tenantId`, then check `ManageNodes` permission against the tenant. The unenroll endpoint has identical authorization requirements.

**Alternatives considered**:
- **Direct node lookup then tenant check**: Would require a `findById` that returns `tenantId` from the node, then authorize against that. Works but less consistent with existing patterns — all project-scoped endpoints start with `projectService.getProjectForAuth`. Rejected.
- **Separate RBAC permission (`UnenrollNode`)**: Too granular for the current role model. `ManageNodes` already covers admin node management actions. Rejected.

---

## R3: Frontend UI Pattern

**Decision**: Add an "Unenroll" button to each node card for ACTIVE and STALE nodes, visible only to OWNER/ADMIN users. Use a browser `confirm()` dialog for the confirmation step, and a toast-style notification for feedback.

**Rationale**: The existing frontend is a vanilla JS SPA with no component library or modal framework. Using `confirm()` is the simplest approach that delivers the confirmation UX without introducing a modal framework. The existing code already gates the "Create Enrollment Token" button behind `canCreateToken` (OWNER/ADMIN check) — the same guard applies to the unenroll button.

**Alternatives considered**:
- **Custom modal dialog**: Richer UX but requires building a modal from scratch (overlay, focus trap, backdrop, escape key handler). Over-engineering for a PoC frontend. Rejected for now — can be upgraded when a proper UI framework is adopted (RFC-0008).
- **Inline confirmation (click → "Are you sure?" → confirm/cancel buttons replacing the original button)**: Clean pattern but more complex DOM manipulation. The `confirm()` dialog is universally understood and blocks execution, making the control flow simpler. Rejected.

**Implementation details**:
- Button placement: Inside `.node-card-header`, next to the status badge.
- Button visibility: Only when `canCreateToken` is true (OWNER/ADMIN) AND node status is ACTIVE or STALE.
- Confirm text: `"Unenroll node [hostname] from this project? This will initiate draining."`
- API call: `api.unenrollNode(projectId, nodeId)` → `DELETE /api/v1/projects/{projectId}/nodes/${nodeId}`.
- On success: Reload the node list to show updated status.
- On error: `alert(error.message)` — consistent with how the existing code displays errors (no toast system exists yet).

---

## R4: STALE Status Badge CSS

**Decision**: Add a `badge-stale` CSS class for the STALE status, and update the `statusClass()` function to handle it.

**Rationale**: The current `statusClass()` function maps STALE to the `"decommissioned"` fallback (grey badge), which is misleading. STALE should have a distinct visual indicator (e.g., amber/warning color) to differentiate it from DECOMMISSIONED.

**Implementation**: Add `case "STALE": return "stale";` to `statusClass()` and a `.badge-stale` CSS rule.

---

## R5: Error Response Mapping

**Decision**: Map `EnrollmentService.unenrollNode` `Left` errors to HTTP 409 Conflict.

**Rationale**: The service returns `Left("Cannot unenroll node in status DRAINING")` or `Left("Node not found in project")`. The "not found" case is ambiguous — it could be a genuine 404 or a 409 (node exists but in wrong project). To keep it simple and consistent with the narrow-scope endpoint (which maps service errors to 409), use 409 for all service-layer rejections. The project/permission 404s are handled before the service call.

**Implementation**:
- `projectService.getProjectForAuth` failure → 404
- `authorizationService.authorize` failure → 404
- `enrollmentService.unenrollNode` Left → 409
