# Quickstart: Wizard Node Enrollment Step

**Date**: 2026-02-24
**Feature**: 061-wizard-node-enrollment

## What This Feature Does

Adds a "Node Enrollment" section as the first step of the project startup wizard. Users must have at least one active (enrolled + heartbeating) node before they can configure a role and AI provider to start chatting with an agent.

## Files to Modify

| File | Change |
|------|--------|
| `control-plane/src/main/resources/static/js/views/chat.js` | Add `listEnrolledNodes` to readiness `Promise.all`; pass `nodes` in readiness object |
| `control-plane/src/main/resources/static/js/views/startup-wizard.js` | Add enrollment section HTML, token generation handler, polling logic, submit button gate |
| `e2e/startup-wizard.spec.ts` | Add tests for token generation, enrollment status display, submit button gate |

## Key Implementation Steps

1. **`chat.js`**: Import `listEnrolledNodes` from `api.js`. Add it as the 4th promise in the `Promise.all`. Destructure as `nodes`. Pass `{ credentials, providers, roles, nodes }` to `renderStartupWizard`. Update catch block to include `nodes: []`.

2. **`startup-wizard.js`**:
   - Import `createProjectEnrollmentToken` and `listEnrolledNodes` from `api.js`
   - Add enrollment section HTML before the role section in `renderForm()`
   - Check `readiness.nodes` for ACTIVE nodes on load — if found, pre-complete enrollment step
   - Wire "Generate enrollment token" button → calls `createProjectEnrollmentToken(projectId)` → displays token secret + enrollment command
   - Add copy-to-clipboard handler for enrollment command
   - Start 5s polling (`setInterval`) after token generation → calls `listEnrolledNodes(projectId)` → checks for ACTIVE status → clears interval on detection
   - Extend `updateSubmitButton()` to require enrollment completion
   - Clean up interval on cancel/navigation

3. **`startup-wizard.spec.ts`**:
   - Add helper `createEnrollmentTokenViaApi(request, cookie, projectId)`
   - Add test: token generation displays command with copy button
   - Add test: submit button disabled without enrolled nodes
   - Add test: pre-enrolled node skips enrollment waiting

## Enrollment Command Template

```
orthanc-agent enroll --control-plane-url http://<hostname>:9090 --token <tokenSecret> --credential-dir ~/.orthanc/credentials
```

Where `<hostname>` = `window.location.hostname` and `<tokenSecret>` = API response `tokenSecret`.

## Testing Locally

```bash
# Run existing e2e tests to verify no regressions
cd e2e && npx playwright test startup-wizard.spec.ts

# Manual testing: open wizard on a project with no nodes
# 1. Click "Generate enrollment token"
# 2. Verify token secret and command are displayed
# 3. Run the enrollment command on a node machine
# 4. Verify wizard detects the node within ~10s
```
