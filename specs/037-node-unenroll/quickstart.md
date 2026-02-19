# Quickstart: Node Unenroll from Project (037)

## What this feature adds

A REST endpoint and UI action that lets project operators (OWNER/ADMIN) unenroll a node from a project through the web interface.

## Prerequisites

- Control plane running (`sbt run` from `control-plane/`)
- At least one node enrolled in a project
- Logged in as a user with OWNER or ADMIN role on the tenant

## How to use

1. Navigate to a project's node list in the UI (`#/tenants/{tenantId}/projects/{projectId}`)
2. Find a node card with ACTIVE or STALE status
3. Click the **Unenroll** button on the node card
4. Confirm the action in the confirmation dialog
5. The node card updates to show DRAINING status

## REST API usage

```bash
# Unenroll a node (requires session cookie)
curl -X DELETE \
  http://localhost:8080/api/v1/projects/{projectId}/nodes/{nodeId} \
  -H "Content-Type: application/json" \
  -b "session=<session-token>" \
  -d '{"reason": "Node hardware decommissioned"}'

# Response: {"message": "Node unenrolled"}
```

## Files changed

| File | Change |
|------|--------|
| `api/EnrollmentEndpoints.scala` | New `DELETE` endpoint + route + `UnenrollNodeRequest` model |
| `static/js/api.js` | New `unenrollNode()` function |
| `static/js/views/nodes.js` | Unenroll button, confirmation dialog, STALE badge CSS class |
| `test/.../EnrollmentEndpointsSpec.scala` | New or extended test for unenroll endpoint |

## What happens after unenroll

1. The node's database status changes to `DRAINING`
2. On the node's next heartbeat (within ~10s), the control plane includes a `DIRECTIVE_UNENROLL_PROJECT` directive in the heartbeat response
3. The node agent receives the directive, deletes its credentials, and stops heartbeating
4. The node eventually appears as `DECOMMISSIONED` (handled by existing decommission logic, out of scope for this feature)
