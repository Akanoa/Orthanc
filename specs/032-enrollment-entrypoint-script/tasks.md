# Tasks: Enrollment Entrypoint Script

**Input**: Design documents from `/specs/032-enrollment-entrypoint-script/`
**Prerequisites**: plan.md, spec.md, research.md, quickstart.md

**Tests**: Not explicitly requested in spec. Script is tested via manual scenario validation described in quickstart.md.

**Organization**: Tasks grouped by user story. Since this is a single-file deliverable, phases are lightweight.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Create directory structure and initial script file

- [x] T001 Create the `node-agent/scripts/` directory and the script file `node-agent/scripts/enrollment.sh` with POSIX shebang (`#!/bin/sh`), `set -e`, and a placeholder comment describing the script purpose
- [x] T002 Mark `node-agent/scripts/enrollment.sh` as executable (`chmod +x`)

---

## Phase 2: Foundational

**Purpose**: Binary validation — must be in place before enrollment or daemon logic

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 Implement `orthanc-agent` binary check using `command -v orthanc-agent` at the top of `node-agent/scripts/enrollment.sh`. If the binary is not found, log `[orthanc-enrollment] ERROR: orthanc-agent not found in PATH` to stderr and exit 1

**Checkpoint**: Script validates its runtime prerequisites before proceeding

---

## Phase 3: User Story 1 — Conditional Enrollment on Container Start (Priority: P1)

**Goal**: The script conditionally enrolls the agent based on `ORTHANC_ENROLL_TOKEN`, then starts the daemon regardless of enrollment outcome.

**Independent Test**: Run the script with `ORTHANC_ENROLL_TOKEN` set and verify enrollment is attempted. Run without the token and verify the daemon starts directly. Run with an invalid token and verify the daemon still starts after logging the failure.

### Implementation for User Story 1

- [x] T004 [US1] Add enrollment check in `node-agent/scripts/enrollment.sh`: if `ORTHANC_ENROLL_TOKEN` is set and non-empty (`[ -n "${ORTHANC_ENROLL_TOKEN:-}" ]`), execute the enrollment block; otherwise skip to daemon start
- [x] T005 [US1] Implement the enrollment block in `node-agent/scripts/enrollment.sh`: invoke `orthanc-agent enroll --control-plane-url "$ORTHANC_CONTROL_PLANE_URL"` (token and other flags are picked up via env vars automatically by clap). Capture the exit code. If enrollment fails (non-zero exit code), log the failure but do NOT exit the script (disable `set -e` for this command or use `|| true` pattern)
- [x] T006 [US1] Implement daemon start at the end of `node-agent/scripts/enrollment.sh`: use `exec orthanc-agent run "$@"` to replace the shell process with the daemon. This ensures signals are delivered directly to the daemon and the exit code propagates automatically

**Checkpoint**: Script handles all four scenarios: no token, successful enrollment, failed enrollment, already enrolled. Daemon always starts.

---

## Phase 4: User Story 2 — Logging Visibility (Priority: P2)

**Goal**: The script produces clear, prefixed log messages for each step so operators can diagnose issues from hosting provider log viewers.

**Independent Test**: Run the script in each scenario and verify the expected `[orthanc-enrollment]` prefixed messages appear on stderr.

### Implementation for User Story 2

- [x] T007 [US2] Add a `log()` helper function at the top of `node-agent/scripts/enrollment.sh` that prints `[orthanc-enrollment] <message>` to stderr
- [x] T008 [US2] Add log messages at each decision point in `node-agent/scripts/enrollment.sh`: "enrollment skipped: ORTHANC_ENROLL_TOKEN not set" (when token absent), "attempting enrollment..." (before enroll command), "enrollment succeeded" (on zero exit code), "enrollment failed (exit code N), continuing to start daemon" (on non-zero exit code), "starting agent daemon..." (before exec)
- [x] T009 [US2] Verify that `ORTHANC_ENROLL_TOKEN` value is NEVER included in any log message in `node-agent/scripts/enrollment.sh` — only reference the variable name, never its content

**Checkpoint**: All log messages match the convention defined in plan.md. Token value never appears in output.

---

## Phase 5: Polish & Cross-Cutting Concerns

**Purpose**: Documentation and final validation

- [x] T010 Document `enrollment.sh` usage in `README.md` under the Node Agent section: add the script path, purpose, and list of environment variables it uses
- [x] T011 Run quickstart.md scenarios manually to validate all four usage scenarios work as documented in `specs/032-enrollment-entrypoint-script/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (script file must exist)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (binary check must be in place)
- **User Story 2 (Phase 4)**: Depends on Phase 3 (enrollment logic must exist to add log messages to)
- **Polish (Phase 5)**: Depends on Phase 3 and 4

### User Story Dependencies

- **User Story 1 (P1)**: Independent of other stories. Core enrollment + daemon logic.
- **User Story 2 (P2)**: Depends on US1 (adds log messages to existing control flow).

### Within Each User Story

- US1: T004 → T005 → T006 (sequential — each builds on previous)
- US2: T007 → T008 → T009 (sequential — helper first, then messages, then security audit)

### Parallel Opportunities

- T001 and T002 could be combined but are separated for clarity
- US1 and US2 share the same file — must be sequential
- T010 and T011 in Phase 5 are independent and can run in parallel

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: Foundational (T003)
3. Complete Phase 3: User Story 1 (T004-T006)
4. **STOP and VALIDATE**: Test enrollment skip, enrollment success, enrollment failure scenarios
5. Script is usable at this point

### Incremental Delivery

1. Setup + Foundational → Script shell ready
2. User Story 1 → Core functionality works (MVP)
3. User Story 2 → Operator-friendly logging added
4. Polish → Documentation updated, quickstart validated

---

## Notes

- Single file deliverable: `node-agent/scripts/enrollment.sh`
- All tasks are sequential (same file) — no parallel opportunities within user stories
- POSIX shell only — no bashisms
- `exec` replaces the shell process — no signal trap needed
- Token security is a cross-cutting concern verified in T009
