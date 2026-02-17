# Quickstart: Enrollment Token Creation UI

## Prerequisites

- Control plane running locally (`sbt run` in `control-plane/`)
- A registered user account (passkey authentication)
- An existing tenant and project

## Steps

1. **Navigate to a project's nodes page**
   - Log in at `http://localhost:8080`
   - Click on a tenant, then click on a project
   - You should see the "Enrolled Nodes" page

2. **Create an enrollment token**
   - Click the "Create Enrollment Token" button (visible only to OWNER/ADMIN users)
   - Optionally enter a label (e.g., "my-dev-node")
   - Click "Create"

3. **Copy the enrollment command**
   - The token secret and a pre-filled `orthanc-agent enroll` command are displayed
   - Click the copy button next to the command
   - The secret is shown only once — copy it before dismissing

4. **Enroll a node agent**
   - Paste the copied command in a terminal on the target node
   - The command includes `--token`, `--control-plane-url`, and `--credential-dir`
   - Adjust the URL if your control plane is on a different host

5. **Verify enrollment**
   - Refresh the nodes page
   - The newly enrolled node should appear in the list

## Verification

```bash
# From the e2e directory
npx playwright test enrollment.spec.ts
```
