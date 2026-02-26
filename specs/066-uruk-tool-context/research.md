# Research: Uruk Tool Context Definitions

**Feature**: 066-uruk-tool-context
**Date**: 2026-02-26

## R1: ADR Numbering and Placement

**Decision**: The new ADR will be numbered **ADR-0026** and placed at `docs/ADR/0026-uruk-tool-definitions.md`.
**Rationale**: Current highest ADR is 0025. Follows sequential numbering convention. Title matches the feature's purpose: formally cataloging all tool definitions with schemas.
**Alternatives**: Amending ADR-0019 (rejected — ADR-0019 defines the interaction loop, not the tool catalog; mixing concerns violates single-responsibility).

## R2: Built-In Capability Details from ADR-0015

**Decision**: Use ADR-0015's built-in capabilities table as the authoritative source for each capability's purpose and security scope.
**Findings**:

| Capability | Input | Output | Security Scope |
|---|---|---|---|
| `ai_complete` | Prompt text, model params | AI response text | Internal only — excluded from tool definitions |
| `git_commit` | File paths, commit message | Commit SHA | Write to task's assigned branch only |
| `git_read` | File path, git ref | File contents | Read from task's assigned repository |
| `file_write` | Path, content | Written path | Write to task's scoped workspace only |
| `shell_exec` | Command, args, timeout | stdout, stderr, exit code | No network, restricted FS, configurable timeout |
| `spawn_child` | Role, task definition, context | Child task IDs | Organizer-grade only, subject to task tree quota |

ADR-0015 already includes a JSON Schema example for `git_commit`. The new ADR expands this to all 5 user-facing capabilities plus `task_complete`.

## R3: Git Capability Details from ADR-0021

**Decision**: Incorporate ADR-0021's workspace provisioning details into `git_read` and `git_commit` descriptions.
**Findings**:
- `git_read` operates within a lazy-provisioned workspace (clone on first use).
- `git_commit` is scoped to the task's assigned branch — cannot access other branches.
- Git ref parameter allows reading from specific commits.
- Workspace configuration (repo URL, branch, commit ref) comes from `AssignTaskRequest.WorkspaceConfig`.

## R4: `task_complete` Schema from ADR-0019

**Decision**: Reuse ADR-0019 Section 4's schema verbatim — it is already fully specified.
**Findings**: `task_complete` has `summary` (required string), `artifacts` (optional string array), `status` (required enum: success/partial/blocked), `blockers` (optional string array). Output schema is not applicable — `task_complete` is a signaling mechanism that exits the ReAct loop, not a capability that returns a result to the AI.

## R5: Provider-Agnostic Tool Definition Format

**Decision**: Document tool definitions using the standard JSON Schema format that maps to all 3 major provider conventions.
**Findings**:
- Claude: `tool_use` content blocks with `name`, `description`, `input_schema`
- GPT: function definitions with `name`, `description`, `parameters` (= input_schema)
- Gemini: `functionDeclaration` with `name`, `description`, `parameters`

All three accept JSON Schema objects for parameter definitions. The ADR's format is directly translatable by the adapter trait (ADR-0009).

## R6: Validation Error Format

**Decision**: Define a structured JSON format for schema validation errors returned to the AI.
**Rationale**: ADR-0019 Section 12 requires returning "validation error to AI" but doesn't specify format. A structured format helps the AI self-correct.
**Format**:
```json
{
  "error": "schema_validation_failed",
  "capability": "git_commit",
  "violations": [
    { "path": "$.files", "message": "required field missing" }
  ],
  "expected_schema": { ... }
}
```

## R7: `spawn_child` Parameters

**Decision**: Derive `spawn_child` input schema from ADR-0016 (task tree) and ADR-0015 (capability model).
**Findings**: `spawn_child` needs:
- `role` (string): Agent role from ADR-0011 taxonomy
- `task_definition` (string): Natural language task description
- `context_documents` (array of objects): Scoped context to pass to child
- `capability_whitelist` (array of strings): Capabilities the child may use
Output is `child_task_ids` (array of strings).
