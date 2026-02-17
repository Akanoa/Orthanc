# Research: Project Enrolled Nodes Display

## R1: REST endpoint design for listing enrolled nodes

**Decision**: Add `GET /api/v1/projects/{project_id}/nodes` to `EnrollmentEndpoints.scala`

**Rationale**: 
- Follows existing pattern: project-scoped resources use `/api/v1/projects/{project_id}/...`
- The gRPC `ListEnrolledNodes` already exists in `NodeEnrollmentServiceImpl` — the REST endpoint delegates to the same `EnrollmentService.listEnrolledNodes(projectId, statusFilter)` method
- Authorization uses `ViewNodes` permission (available to all tenant roles including Viewer)
- Response shape mirrors `EnrolledNodeInfo` from the proto, adapted for JSON

**Alternatives considered**:
- Using gRPC from the browser (rejected: requires grpc-web proxy, adds complexity for a simple read)
- Creating a separate `NodeEndpoints.scala` file (rejected: node listing is part of enrollment scope, keep with existing `EnrollmentEndpoints`)

## R2: Frontend view architecture

**Decision**: Create `js/views/nodes.js` with `renderNodes(app, params)` function following the established view pattern

**Rationale**:
- All existing views follow the same pattern: `export async function renderXxx(app, params)` that replaces `app.innerHTML`
- The router in `index.html` registers routes with `onRoute(pattern, handler)`
- New route: `#/tenants/:tenantId/projects/:projectId` → `renderNodes(app, params)`
- The `tenantId` param is needed for the back button navigation

**Alternatives considered**:
- Extending `projects.js` with an inline detail section (rejected: violates single-responsibility; projects.js handles the list, nodes.js handles the detail)
- Using a modal/overlay (rejected: inconsistent with the full-page navigation pattern used everywhere else)

## R3: Making project cards clickable

**Decision**: Modify `projects.js` to wrap project cards in clickable elements that navigate to `#/tenants/{tenantId}/projects/{projectId}`

**Rationale**:
- Currently, project cards use `card-static` CSS class (non-clickable). Need to switch to `card` class (clickable, with hover effect) and add click handlers
- This mirrors how tenant cards in `tenants.js` navigate to the projects list

**Alternatives considered**:
- Adding a "View" button inside each card (rejected: inconsistent with tenant card pattern where the whole card is clickable)

## R4: Authorization model

**Decision**: Use `ViewNodes` permission with `authorizationService.authorize(accountId, tenantId, Permission.ViewNodes)`

**Rationale**:
- `ViewNodes` is available to all roles (Owner, Admin, Member, Viewer) per `TenantRole` model
- The endpoint first resolves the project to get its `tenantId`, then checks membership — same pattern as `getProjectRoute`
- No new permissions needed

**Alternatives considered**:
- No authorization / public endpoint (rejected: violates Constitution Principle III)
- Project-level authorization (rejected: authorization is tenant-scoped in the current model)
