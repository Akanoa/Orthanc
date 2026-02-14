# Research: ADR Meta-Analysis Remediation

**Date**: 2026-02-14
**Feature**: 009-adr-remediation

This document captures the exact changes needed for each ADR, organized by the resolution order from the meta-analysis summary.

## 1. Uruk Lifecycle: Dual-Mode Model (FR-001, FR-002, FR-003, FR-004)

### Decision

Introduce dual-mode Uruk lifecycle: **task-scoped executor** (current default) + **long-lived organizer** (new mode for Architect, Analyst roles).

### Rationale

ADR-0021 already assumes long-lived organizer Uruks (lines 85-87, 350-353) but ADR-0013/0014/0018 describe only task-scoped Uruks. The project owner confirmed that organizers need state persistence across tasks to maintain architectural context and workspace continuity.

### Alternatives Considered

- **Keep task-scoped only** (update ADR-0021): Rejected -- organizer roles lose workspace continuity, forcing re-clone and re-contextualization per task.
- **All Uruks long-lived**: Rejected -- executor Uruks (Developer) have no need for cross-task persistence and would waste resources.

### Changes Required

#### ADR-0013 (uruk-execution-model.md)

1. **Line 11**: Fix broken link `0002-rust-node-agents.md` → `0002-primary-languages.md` (FR-013).

2. **Lines 30-39** (Stateless Worker Principle): Currently states "receives a task assignment... executes... and exits." Add qualification: executor Uruks exit after task completion; organizer Uruks remain active and receive subsequent assignments via the same signal channel.

3. **Line 88**: Currently says "Each Uruk is implemented as a long-lived Tokio task." Clarify: organizer Uruks are long-lived (persist across task assignments); executor Uruks are task-scoped (exit on completion).

4. **Lines 95-123** (Uruk Lifecycle): Add a subsection or branching note:
   - **Executor lifecycle**: Spawn → Execute → Complete/Fail → Exit (current behavior, unchanged).
   - **Organizer lifecycle**: Spawn → Execute → Complete → Idle (await next assignment) → Execute → ... → Decommission. Organizer Uruks do not exit on task completion; they transition to an idle state and await the next `AssignTaskRequest` on their signal channel.

5. **Lines 259-264** (Concurrency Bounding): Clarify that executor Uruks release their Semaphore permit on task exit; organizer Uruks hold their permit for their full session lifetime and release it only on decommission or crash.

#### ADR-0014 (task-state-and-working-memory.md)

1. **Line 33**: Currently says "Uruks are stateless between tasks." Add qualification: "Executor Uruks are stateless between tasks. Organizer Uruks retain their workspace and Uruk-level context across task boundaries, but task-specific working memory is still scoped to each individual task and persisted in the control plane per the redistribution model."

2. **Redistribution section** (~lines 419-457): Add a note that redistribution of an organizer Uruk's task follows the same checkpoint-based model -- the task is reassigned to a new Uruk (potentially a new organizer instance), and the new Uruk reconstructs workspace from the last checkpoint. Organizer-specific state (workspace, local clone) is not transferred; it is reconstructed.

3. **Fencing token model** (~lines 165-186): No change needed. Fencing tokens are per-task-assignment, which works for both executor and organizer Uruks. An organizer Uruk receiving a new task gets a new fencing token for that task.

#### ADR-0018 (node-comms.md)

1. **Lines 49-61** (Routing Table Lifecycle): Currently describes entry creation per `AssignTask` and entry removal when Uruk terminates. Add: for organizer Uruks, routing table entries are updated (not created/removed) when a new task is assigned to an existing Uruk. The `(project_id, task_id)` key changes but the Uruk signal channel remains the same. Old task entries are removed; new task entry is created pointing to the same channel.

#### ADR-0021 (agent-git-interaction.md)

1. **Lines 85-87**: Replace the independent lifecycle definition with a reference: "Workspace lifecycle is tied to the Uruk. Organizer Uruks (Architect, Analyst) are long-lived per the dual-mode lifecycle defined in ADR-0013 and retain their workspace across task assignments. Executor Uruks have task-scoped workspaces cleaned up on exit (ADR-0013)."

2. **Lines 350-353**: Keep the FileScope per-task semantics but reference ADR-0013 for the dual-mode lifecycle rather than defining it locally.

---

## 2. Completion Signaling: `task_complete` Tool Only (FR-005, FR-006)

### Decision

`task_complete` tool invocation is the sole mechanism for signaling task completion. ADR-0019 supersedes ADR-0015's "final text response" completion rule.

### Rationale

ADR-0019 provides extensive rationale (lines 207-208, 534-542): text-only responses are ambiguous (AI thinks aloud, summarizes); special markers are fragile (appear in code). Explicit tool call is unambiguous and structured.

### Alternatives Considered

- **Allow both text and tool completion**: Rejected -- reintroduces the ambiguity ADR-0019 was designed to eliminate.

### Changes Required

#### ADR-0015 (capability-model.md)

1. **Lines 191-195** (ReAct Loop Step 2): Currently says AI responds with "(b) A final text response (signaling completion)." Change to: "(b) A text-only response (no tool calls). Note: text-only responses do not signal task completion; see ADR-0019 for completion semantics."

2. **Lines 209-215** (Step 6 - Loop or Terminate): Currently says "If the AI signaled completion (final text response): done." Change to: "If the AI signaled completion via `task_complete` tool (ADR-0019): done."

3. **Lines 262-265** (Structural Template Constraints): Currently mentions "specific output patterns that signal completion." Remove this clause or qualify it: "specific output patterns may trigger guardrail actions (stuck loop detection), but do not constitute task completion. Task completion is signaled exclusively via `task_complete` (ADR-0019)."

4. **Add metadata**: Add `**Superseded by** (partial): ADR-0019 (completion signaling semantics)` to the header.

#### ADR-0019 (uruk-ai-interaction.md)

1. **Header** (lines 1-7): Add `**Supersedes** (partial): ADR-0015 (completion signaling — §ReAct Loop steps 2 and 6)` after the `Depends on` line.

---

## 3. Protected Tag Policy (FR-007, FR-016)

### Decision

Tags on protected branches require `human_approved = true`. ADR-0012 is the canonical source; ADR-0021 aligns.

### Rationale

ADR-0012's protection policy table already requires human approval for tags on protected branches. The validation rules section was incomplete (only mentioned merge). ADR-0021 contradicted the table.

### Alternatives Considered

- **Exempt tags from protection**: Rejected -- weakens release security. The project owner confirmed tags should require human approval.

### Changes Required

#### ADR-0012 (communication-channels.md)

1. **Lines 122-124** (Validation Rules): Currently only enforces merge:
   ```
   - If `protected = true` and `operation = merge`, `human_approved`
     must be `true`. The system blocks the operation until a human
     approves.
   ```
   Extend to:
   ```
   - If `protected = true` and `operation ∈ {merge, tag}`, `human_approved`
     must be `true`. The system blocks the operation until a human
     approves.
   ```

#### ADR-0021 (agent-git-interaction.md)

1. **Lines 567-573**: Currently says "Tags follow the project's versioning convention and are not subject to branch protection rules (they are metadata, not branch modifications)." Replace with: "Tags follow the project's versioning convention. On protected branches, tag creation requires `human_approved = true` per the branch protection policy in ADR-0012."

---

## 4. Human Interaction Redistribution: Fencing Token Rebinding (FR-008)

### Decision

On task redistribution, pending `InteractionRequest` fencing tokens are rebound to the new assignment's fencing token. Human responses are preserved across redistribution.

### Rationale

The project owner chose this to avoid forcing humans to re-approve after infrastructure failures they didn't cause.

### Alternatives Considered

- **Invalidate and force new request**: Rejected -- poor UX, especially for time-consuming approvals (security reviews, design sign-offs).

### Changes Required

#### ADR-0020 (human-workflow-interaction.md)

1. **Lines 200-205** (Crash Recovery): Keep the current text ("When the human responds, the control plane delivers it to the new Uruk on the new node. No special handling is needed.") but add: "During redistribution, the control plane rebinds all pending InteractionRequests for the redistributed task to the new fencing token (see Fencing Token Rebinding below)."

2. **Lines 344-349** (Fencing Validation Step 1): Currently rejects on fencing token mismatch unconditionally. Add an exception: "If the interaction request's `fencing_token` was rebound during redistribution (token matches the *current* assignment), the response is accepted." Or more precisely, restructure the validation to check against `task.current_fencing_token` which, after rebinding, will match.

   The simplest approach: add a subsection **"Fencing Token Rebinding"** that describes the rebinding step during redistribution:
   - When the control plane redistributes a task (new `AssignTaskRequest` with new `fencing_token`):
     1. Update `task.current_fencing_token` to the new value.
     2. For each pending `InteractionRequest` associated with the task: update `interaction.fencing_token` to the new value.
   - This ensures step 1 of the validation passes for rebound requests.
   - Rejected/expired interactions (already resolved) are not rebound.

3. **Lines 649-652** (Consequences): Currently says "the human's response is rejected (fencing token mismatch)." Replace with: "Pending interaction requests are rebound to the new fencing token during redistribution, so valid human responses are preserved. Only responses to interactions that were already resolved before redistribution are rejected."

---

## 5. Ambiguity Resolutions (FR-009, FR-010, FR-011, FR-012)

### 5a. Role Permissions vs Git Capability Gating (FR-009)

**Decision**: `git_branch` capability is available to any role with the `create_branch` permission per ADR-0011, not limited to Architects.

**Rationale**: ADR-0011 explicitly grants `create_branch` to Developers, Merge Masters, and Architects. The capability model should follow the permission model.

**Changes Required** (ADR-0021):
- **Lines 531-533**: Clarify that branch creation is gated by the `create_branch` permission (ADR-0011), which is available to Developer, Merge Master, and Architect roles. Remove any implication that it is organizer-only.

### 5b. Local Workspace State vs Stateless Recovery (FR-010)

**Decision**: Non-checkpointed local git state is discarded on task reassignment, consistent with the stateless recovery model.

**Rationale**: The checkpoint-based redistribution model (ADR-0014) requires that recovery happens from the last checkpoint. Local-only state (uncommitted changes, staged files) is inherently non-durable.

**Changes Required** (ADR-0021):
- **Lines 745-748 area**: Add explicit guidance: "On task reassignment (redistribution), uncommitted local git state is discarded. The new Uruk reconstructs its workspace from the remote repository state and the last checkpoint. This is consistent with the stateless recovery model in ADR-0014: at most one in-progress step of work is lost."

### 5c. WaitReason Enum Coverage (FR-011)

**Decision**: `WAIT_REASON_UNSPECIFIED` covers AI-response waiting and any other pre-existing WAITING causes not explicitly enumerated. Add a clarifying note.

**Rationale**: Adding explicit values for every waiting cause would require frequent proto changes. The unspecified default is appropriate for non-differentiated waiting.

**Changes Required** (ADR-0020):
- **Lines 185-187**: Add a note after the enum table: "Note: `WAIT_REASON_UNSPECIFIED` is the default for WAITING causes not explicitly enumerated (e.g., AI provider response, internal timer). New values are added only when the control plane or human-facing surfaces need to distinguish the waiting cause for routing, display, or escalation purposes."

### 5d. Directive Idempotency for Human Intervention (FR-012)

**Decision**: Uruks deduplicate `DIRECTIVE_HUMAN_INTERVENTION` by directive ID before appending to working memory.

**Rationale**: ADR-0018 already has directive deduplication via `applied_directives` set (line 224). Human intervention directives should follow the same pattern to prevent duplicate guidance in working memory.

**Changes Required** (ADR-0020):
- **Lines 580-585** (Intervention Handling): Add: "Before recording the `WorkingMemoryEntry`, the Uruk checks its `applied_directives` set (ADR-0018). If the `directive_id` has already been applied, the directive is silently dropped (idempotent replay). This prevents duplicate guidance entries in working memory after reconnection."

---

## 6. Document Governance and Reference Hygiene (FR-013, FR-014, FR-015)

### 6a. Broken Link (FR-013)

**Change**: ADR-0013, line 11: `0002-rust-node-agents.md` → `0002-primary-languages.md`.

### 6b. Supersession Metadata (FR-014)

**Decision**: Add explicit `Supersedes`/`Superseded by` metadata to all ADR pairs with behavioral supersession.

**Identified pairs**:
1. ADR-0019 supersedes ADR-0015 (completion signaling semantics -- partial).

**Changes**:
- ADR-0015 header: Add `**Superseded by** (partial): ADR-0019 (completion signaling — §ReAct Loop steps 2 and 6)`
- ADR-0019 header: Add `**Supersedes** (partial): ADR-0015 (completion signaling — §ReAct Loop steps 2 and 6)`

Note: The other conflicts (lifecycle, tag protection, redistribution) are resolved by *aligning* text rather than superseding. No additional supersession metadata is needed for those -- the ADRs are brought into agreement, not one overriding another.

### 6c. Pre-Merge Checklist (FR-015)

**Change**: Add to `docs/ADR/README.md` a new section "## ADR Pre-Merge Checklist" with items:

1. **Cross-reference validation**: All `[ADR-NNNN](NNNN-filename.md)` links resolve to existing files.
2. **Policy consistency**: Any table listing operations/permissions aligns with the validation rules text in the same ADR.
3. **Supersession declaration**: If the new/modified ADR changes runtime semantics previously defined in another ADR, add explicit `Supersedes`/`Superseded by` metadata with section-level granularity.
4. **Proto enum conflict check**: Any new proto enum values do not collide with values claimed by other ADRs (check the highest claimed value in dependent ADRs).

---

## Summary: Files Modified and Change Count

| File | FRs Addressed | Change Count |
|------|---------------|-------------|
| `docs/ADR/0013-uruk-execution-model.md` | FR-001, FR-013 | 5 edits (lifecycle, stateless qualifier, broken link, concurrency, line 88) |
| `docs/ADR/0014-task-state-and-working-memory.md` | FR-002 | 2 edits (stateless qualifier, redistribution note) |
| `docs/ADR/0018-node-comms.md` | FR-003 | 1 edit (routing table for organizer Uruks) |
| `docs/ADR/0015-capability-model.md` | FR-005, FR-014 | 4 edits (steps 2, 6, templates, supersession metadata) |
| `docs/ADR/0019-uruk-ai-interaction.md` | FR-006, FR-014 | 1 edit (supersession metadata) |
| `docs/ADR/0012-communication-channels.md` | FR-016 | 1 edit (validation rules for tags) |
| `docs/ADR/0021-agent-git-interaction.md` | FR-004, FR-007, FR-009, FR-010 | 4 edits (lifecycle ref, tag policy, permissions, stateless recovery) |
| `docs/ADR/0020-human-workflow-interaction.md` | FR-008, FR-011, FR-012 | 4 edits (rebinding section, fencing validation, consequences, WaitReason note, dedup) |
| `docs/ADR/README.md` | FR-015 | 1 edit (pre-merge checklist section) |
| **Total** | **16 FRs** | **23 edits across 9 files** |
