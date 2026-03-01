# Quickstart: Agent Git Workspace Provisioning

**Feature**: 076-agent-git-workspace

## Prerequisites

- Node agent enrolled in a project (`orthanc-agent enroll ...`)
- Project has at least one git repository configured (`project_repositories` table)
- Git >= 2.30 available on PATH
- `orthanc-askpass` binary built and available alongside `orthanc-agent`

## Scenario 1: Agent reads a file from git

**Setup**:
1. Project has repository `https://gitlab.com/org/app.git` with HTTPS credentials stored
2. Agent has `git_read` in its capability whitelist
3. User sends a chat message: "Read the README.md file from the repository"

**Flow**:
1. Control plane creates `ChatTaskAssignment` with `workspace_config`:
   ```
   workspace_config: {
     repository_url: "https://gitlab.com/org/app.git",
     branch: "main",
     clone_depth: 1
   }
   ```
2. Node agent receives assignment, calls `FetchProjectCredentials`:
   ```
   request: { project_id: "...", node_id: "...", task_id: "...", fencing_token: 42 }
   response: {
     credentials: [{
       repository_url: "https://gitlab.com/org/app.git",
       https: { username: "git", token: "glpat-xxxxx", expires_at: "..." }
     }]
   }
   ```
3. Credentials stored in broker, IPC socket created
4. AI agent decides to call `git_read(path="README.md")`
5. Workspace not provisioned → lazy clone:
   ```bash
   GIT_ASKPASS=/path/to/orthanc-askpass \
   ORTHANC_CRED_SOCKET=/tmp/orthanc-cred-{uruk_id} \
   GIT_TRACE=0 \
   GIT_TERMINAL_PROMPT=0 \
   git clone --depth 1 --branch main https://gitlab.com/org/app.git /path/to/workspace
   ```
6. Git calls askpass → broker serves credentials → clone succeeds
7. `git_read` reads `README.md` via git2-rs → returns contents to AI agent
8. GitOperationEvent (FETCH) emitted to control plane
9. GitOperationEvent (READ) emitted to control plane

**Verify**: File contents appear in AI agent response.

## Scenario 2: Credential renewal during long-running task

**Setup**: Same as Scenario 1, but credential has `expires_at` = now + 60 seconds.

**Flow**:
1. Clone succeeds with initial credential
2. At 48 seconds (80% of TTL), broker initiates proactive renewal:
   ```
   RenewCredentials(uruk_id, task_id, fencing_token, repository_url)
   → RenewCredentialsResponse { https: { token: "glpat-fresh", ... } }
   ```
3. Broker replaces cached credential (old credential zeroized)
4. Subsequent git operations use fresh credential transparently

**Verify**: No authentication errors occur; broker logs show renewal at debug level.

## Scenario 3: Workspace branch switch

**Setup**: Agent has provisioned workspace on `main`, receives new task for branch `feature-x`.

**Flow**:
1. New `ChatTaskAssignment` arrives with `workspace_config.branch = "feature-x"`
2. Workspace already exists → branch switch:
   ```bash
   git fetch origin
   git checkout feature-x
   ```
3. `git_read` reads files from `feature-x`

**Verify**: Files reflect `feature-x` branch content, not `main`.

## Scenario 4: Workspace cleanup on Uruk exit

**Setup**: Agent has provisioned workspace and active credential lease.

**Flow**:
1. Task completes (or drain directive received)
2. Workspace manager removes workspace directory
3. Credential broker wipes all leases for the Uruk (zeroized via `secrecy`)
4. IPC socket removed

**Verify**: Workspace directory no longer exists; IPC socket file removed; no credential material in process memory.

## Test Verification Commands

```bash
# Check git is available
git --version  # Must be >= 2.30

# Check askpass binary
orthanc-askpass --version  # Should print version

# Check workspace directory after clone
ls ~/.orthanc/workspaces/{uruk_id}/

# Check IPC socket exists (Linux)
ls -la /tmp/orthanc-cred-{uruk_id}
# Should show srw------- (socket, owner-only)

# Verify no credentials in logs
grep -r "glpat-" /path/to/logs/  # Should find nothing
```
