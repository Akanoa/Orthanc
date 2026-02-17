# Quickstart: Post-Login Tenant & Project Dashboard

**Feature**: 025-tenant-project-ui
**Date**: 2026-02-17

## Prerequisites

- Running control-plane with PostgreSQL (`cd control-plane && sbt run`)
- Modern browser with WebAuthn support (Chrome, Firefox, Safari, Edge)

## Verification Steps

### 1. Login Flow

1. Open `http://localhost:8080`
2. Click "Register" to create a passkey account (first time) or "Sign in" to authenticate
3. After successful authentication, the UI should automatically navigate to the tenant landing page

**Expected**: Tenant list view with "Create Tenant" button and invitations section

### 2. Empty State (New User)

1. Register a fresh account
2. Verify the tenant list shows an empty state message
3. Verify "Create Tenant" action is visible
4. Verify invitations section shows "No pending invitations" or is hidden

**Expected**: Clear guidance for the new user on how to get started

### 3. Create Tenant

1. Click "Create Tenant"
2. Enter a tenant name (e.g., "My Company")
3. Submit the form
4. Verify you're redirected to the tenant's project list (empty)
5. Navigate back to tenant list
6. Verify the new tenant appears with role "Owner"

**Expected**: Tenant created, user is Owner, project list is empty

### 4. Pending Invitations

1. Using a second account (or via API), create an invitation for the first user
   ```bash
   curl -b "session=<admin-token>" -X POST \
     http://localhost:8080/api/v1/tenants/<tenant-id>/invitations \
     -H "Content-Type: application/json" \
     -d '{"inviteeId": "<user-account-id>", "role": "Member"}'
   ```
2. Refresh the first user's tenant landing page
3. Verify the invitation appears with the tenant name
4. Click "Accept"
5. Verify the tenant appears in the tenant list

**Expected**: Invitation displayed with tenant name, accept adds tenant to list

### 5. Project List

1. Navigate into a tenant
2. Verify the project list loads (empty for new tenant)
3. If your role is Member or above, verify "Create Project" is visible
4. Click "Create Project", enter a name, submit
5. Verify the project appears in the list

**Expected**: Project created and visible in list

### 6. Navigation

1. From a project list, click "Back to tenants"
2. Verify you return to the tenant landing page
3. Use browser back button from a tenant's project list
4. Verify browser back works correctly
5. Click "Logout"
6. Verify you return to the login screen

**Expected**: Linear navigation works forward and backward

### 7. Error Handling

1. Let your session expire (wait 24h or manually delete the cookie)
2. Try to load the tenant list
3. Verify you're redirected to the login screen

**Expected**: 401 responses redirect to login gracefully

## Automated Testing

Run the E2E tests:
```bash
cd e2e && npx playwright test dashboard.spec.ts
```

These tests cover the full flow: register -> create tenant -> create project -> navigate -> logout.
