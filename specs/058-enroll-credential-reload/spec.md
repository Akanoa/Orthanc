# Feature Specification: Enrollment Credential Hot-Reload

**Feature Branch**: `058-enroll-credential-reload`
**Created**: 2026-02-22
**Status**: Draft
**Input**: User description: "when using enroll subcommand on running node-agent, the node-agent isn't aware of new credentials and new grpc pipe to create toward control plane"

## Clarifications

### Session 2026-02-22

- Q: Should the `enroll` subcommand actively signal the running daemon for near-instant detection, or rely purely on periodic filesystem scanning? → A: Signal-assisted detection with polling fallback — enroll signals the daemon for instant pickup; periodic polling serves as a safety net.
- Q: When the daemon detects rotated credentials for an already-active project, how should it transition? → A: Wait for the current heartbeat cycle to complete, then reconnect with new credentials. No in-flight data loss; negligible delay since a heartbeat cycle is a single request-response.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Enroll a New Project on a Running Node (Priority: P1)

An operator has a node-agent already running as a daemon (via `orthanc-agent run`), heartbeating to one or more projects. The operator enrolls the node into an additional project by running `orthanc-agent enroll` in a separate terminal. After enrollment completes, the running daemon automatically detects the new credentials and starts a heartbeat loop for the newly enrolled project — without requiring a daemon restart. When both processes run on the same host, detection is near-instant via a signal from the enrollment process; periodic polling serves as a fallback if the signal is missed.

**Why this priority**: This is the core problem. Today, enrollment writes credentials to disk but the running daemon never picks them up. Operators must restart the daemon after every enrollment, which disrupts existing project heartbeats and any in-flight tasks.

**Independent Test**: Can be fully tested by enrolling into a new project while the daemon is running and verifying that a heartbeat stream appears for the new project within seconds (signal path) or within the polling interval (fallback path).

**Acceptance Scenarios**:

1. **Given** a node-agent daemon is running and heartbeating to Project A, **When** the operator enrolls the node into Project B via `orthanc-agent enroll`, **Then** the daemon detects the new credentials near-instantly (via signal) and begins heartbeating to Project B without any manual intervention or restart.
2. **Given** a node-agent daemon is running with no enrolled projects, **When** the operator enrolls the node into Project A, **Then** the daemon detects the new credentials and begins heartbeating to Project A.
3. **Given** a node-agent daemon is running and heartbeating to Project A, **When** the operator enrolls the node into Project B and the control plane is temporarily unreachable, **Then** the daemon detects the new credentials and retries the heartbeat connection using the standard exponential backoff strategy.
4. **Given** a node-agent daemon is running but the signal delivery fails (e.g., daemon PID unknown), **When** the operator enrolls the node into Project B, **Then** the daemon still detects the new credentials on the next periodic polling cycle (within the configured interval).

---

### User Story 2 - Re-Enroll an Existing Project on a Running Node (Priority: P2)

An operator re-enrolls a node into a project it is already heartbeating to (e.g., after credential rotation or a forced re-enrollment). The running daemon detects that credentials for an already-active project have changed. It gracefully transitions to the new credentials without duplicating the heartbeat loop.

**Why this priority**: Credential rotation is a security operation. If the daemon doesn't pick up rotated credentials, the node continues using stale certificates that may soon expire or be revoked, causing unexpected disconnection.

**Independent Test**: Can be tested by re-enrolling into an already-active project and verifying that the heartbeat continues uninterrupted with the new credentials (observable via control-plane logs showing the new certificate fingerprint).

**Acceptance Scenarios**:

1. **Given** a node-agent daemon is heartbeating to Project A with certificate C1, **When** the operator re-enrolls into Project A (producing certificate C2), **Then** the daemon transitions to using C2 for Project A's heartbeat without creating a duplicate heartbeat loop.
2. **Given** a node-agent daemon is heartbeating to Project A, **When** re-enrollment writes new credentials and rotates old ones to `.bak`, **Then** the daemon waits for the current heartbeat cycle to complete, gracefully closes the old connection, and establishes a new one with the rotated credentials.
3. **Given** a node-agent daemon is mid-heartbeat (processing a directive from the response) for Project A, **When** rotated credentials are detected, **Then** the daemon finishes processing the current heartbeat response before transitioning to the new credentials.

---

### User Story 3 - Daemon Ignores Incomplete or Corrupt Credential Directories (Priority: P3)

During enrollment, credential files are written sequentially (client-cert, client-key, ca-cert, enrollment.json). If the daemon's detection mechanism fires mid-write, it should not attempt to load a half-written credential set.

**Why this priority**: Prevents spurious connection failures and confusing error logs caused by race conditions between the enrollment writer and the daemon's credential detection.

**Independent Test**: Can be tested by simulating a partial credential directory (missing one or more files) and verifying the daemon skips it without errors, then completes loading once all files are present.

**Acceptance Scenarios**:

1. **Given** a daemon is running, **When** a new project directory appears in the credentials folder but only contains `client-cert.pem` (other files not yet written), **Then** the daemon does not attempt to start a heartbeat loop for that project.
2. **Given** a daemon previously skipped an incomplete credential directory, **When** the remaining files are written (completing the set), **Then** the daemon detects the now-complete credentials and starts the heartbeat loop on the next detection cycle.

---

### Edge Cases

- What happens if the operator deletes a credential directory while the daemon is running? The daemon should not crash; existing heartbeat loops for other projects continue unaffected. The deleted project's heartbeat loop is already handled by the `DIRECTIVE_DECOMMISSION_CONFIRMED` / `PermissionDenied` path — manual deletion is not a supported decommission method.
- What happens if two `enroll` commands run concurrently for different projects? Each writes to a separate project directory; the daemon should detect and start heartbeat loops for both (each enroll sends its own signal; polling catches any missed).
- What happens if the credentials directory itself does not exist at daemon startup? The daemon should create it (or tolerate its absence) and begin detecting credentials once the directory appears after the first enrollment.
- What happens if the daemon detects a credential directory whose `project_id` is not a valid UUID? It should skip it silently (current `load_all()` behavior already filters by valid UUIDs).
- What happens if the signal arrives before the enrollment process finishes writing all credential files? The daemon must still validate completeness (all four files present) before loading, regardless of how detection was triggered.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The running daemon MUST periodically scan the credentials directory for new or changed credential sets as a fallback detection mechanism.
- **FR-002**: When a new, complete credential set is detected (all four files present: `client-cert.pem`, `client-key.pem`, `ca-cert.pem`, `enrollment.json`), the daemon MUST spawn a new heartbeat loop for that project.
- **FR-003**: When credentials for an already-active project are detected as changed (different file content or modification timestamp), the daemon MUST wait for the current heartbeat cycle to complete, then gracefully replace the existing heartbeat loop with one using the new credentials.
- **FR-004**: The daemon MUST NOT attempt to load incomplete credential sets (missing one or more of the four required files).
- **FR-005**: The detection mechanism MUST NOT interfere with the enrollment writer — no file locking that could block `orthanc-agent enroll`.
- **FR-006**: The polling interval MUST be configurable, with a reasonable default that balances responsiveness and resource usage.
- **FR-007**: The daemon MUST log a clear message when it detects and activates new or rotated credentials, including the project ID.
- **FR-008**: The daemon MUST NOT create duplicate heartbeat loops for the same project ID.
- **FR-009**: The `enroll` subcommand MUST signal the running daemon after successfully writing credentials to disk, enabling near-instant detection.
- **FR-010**: If the signal cannot be delivered (daemon not running, PID unknown, or signal delivery fails), enrollment MUST still succeed — the signal is best-effort, not a hard dependency.
- **FR-011**: The daemon MUST validate credential completeness after receiving a signal, the same way it does during periodic polling, to guard against race conditions.

### Key Entities

- **Credential Set**: A complete set of four files (`client-cert.pem`, `client-key.pem`, `ca-cert.pem`, `enrollment.json`) in a project-specific subdirectory, representing a node's enrollment into one project.
- **Heartbeat Loop**: A long-lived async task that maintains a gRPC connection to the control plane for a specific project, sending periodic heartbeats and processing directives.
- **Credential Watcher**: A component that detects new or changed credentials via two paths: (1) signal-triggered immediate scan when notified by the enroll process, and (2) periodic polling as a fallback.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: After enrollment completes on the same host, the daemon begins heartbeating to the new project within seconds (signal path) or within the configured polling interval (fallback path), without operator intervention.
- **SC-002**: Re-enrollment into an active project transitions to new credentials without producing duplicate heartbeat connections visible to the control plane.
- **SC-003**: Incomplete credential sets (fewer than four files) are never loaded — zero spurious connection attempts from partial writes, regardless of whether detection was signal-triggered or polling-triggered.
- **SC-004**: The credential detection mechanism adds negligible overhead to the running daemon (periodic directory scan at configurable interval, not continuous filesystem polling).
- **SC-005**: Enrollment always succeeds even when the daemon is not running or signal delivery fails — the signal is best-effort and never blocks enrollment.

## Security Considerations

- **PID file permissions**: The daemon PID file is written with restrictive permissions (`0600`) so only the file owner can read it. This prevents unauthorized processes from discovering the daemon PID and sending spurious reload signals.
- **SIGHUP handler scope**: Receiving SIGHUP only triggers a credential directory scan — no arbitrary code execution, no configuration file parsing, no network requests. The blast radius of a spoofed signal is a single redundant directory scan.
- **Credential file permissions preserved**: The watcher reads credentials using the same code path as initial startup (`CredentialStore::load()`), which already enforces `0600`/`0700` permission conventions from ADR-0017.
- **No new network surface**: The IPC between enroll and daemon is via kernel signals and filesystem — zero new ports, sockets, or endpoints exposed.
- **Stale PID safety**: Before sending SIGHUP, the enroll process validates the target PID is alive. Even if the PID has been recycled, SIGHUP is non-destructive to well-behaved daemons (default behavior is to reload configuration, not terminate).

## Assumptions

- The enrollment CLI (`orthanc-agent enroll`) and the daemon (`orthanc-agent run`) share the same credentials directory path. This is already the case via the `--credential-dir` flag and its default (`~/.orthanc/credentials`).
- File writes from the enrollment process are atomic at the individual file level (standard POSIX/Windows behavior for `write` + `close`). The completeness check (all four files present) is sufficient to avoid reading mid-write content.
- The `enrollment.json` file is the last file written during enrollment (or can be made the last), serving as a natural "commit marker" for a complete credential set.
- Filesystem modification timestamps have sufficient resolution to detect credential rotation (same project, new files). If not, file content hashing can be used as a fallback.
- The signal mechanism is platform-dependent (Unix signals on Linux, alternative on other platforms). The node-agent primarily targets Linux hosts.
