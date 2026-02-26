# Tasks: Uruk Tool Context Definitions

**Input**: Design documents from `/specs/066-uruk-tool-context/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md, quickstart.md

**Tests**: Not applicable — this feature produces an ADR document only, no implementation code.

**Organization**: Tasks are grouped by user story to enable independent authoring and review of each ADR section.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different sections, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Path Conventions

- **Deliverable**: `docs/ADR/0026-uruk-tool-definitions.md`
- **Specs**: `specs/066-uruk-tool-context/`

---

## Phase 1: Setup

**Purpose**: Create ADR file scaffold with metadata and Context section

- [x] T001 Create ADR file at docs/ADR/0026-uruk-tool-definitions.md with standard header (Status: Accepted, Date, Feature: 066-uruk-tool-context, Depends on: ADR-0009, ADR-0015, ADR-0019, ADR-0021) and Context section explaining the gap: ADR-0015 defines the Capability trait and 6 built-in capabilities, ADR-0019 defines the prompt assembly pipeline requiring tool definitions (Component 5), but neither provides the concrete JSON Schemas for user-facing capabilities.

---

## Phase 2: User Story 1 — Complete Tool Definitions in AI Prompt (Priority: P1)

**Goal**: Define the standard tool definition format and the complete catalog of all 6 user-facing tool definitions with input/output JSON Schemas.

**Independent Test**: Validate that each JSON Schema in the ADR is well-formed and that the provided examples pass/fail validation as expected.

- [x] T002 [US1] Write Section 1 "Tool Definition Format" in docs/ADR/0026-uruk-tool-definitions.md — define the standard ToolDefinition structure (name, description, input_schema, output_schema), explain that `input_schema` and `description` are sent to AI providers while `output_schema` is used for result interpretation. Include the provider mapping table (Claude tool_use, GPT function, Gemini functionDeclaration).
- [x] T003 [P] [US1] Write Section 2.1 "git_read" tool definition in docs/ADR/0026-uruk-tool-definitions.md — name, description (mention: read-only access to task's assigned repository), input_schema JSON Schema (file_path: required string, git_ref: optional string default "HEAD"), output_schema (content: string, encoding: string "utf-8"|"base64"). Include one valid example and one invalid example (missing file_path).
- [x] T004 [P] [US1] Write Section 2.2 "git_commit" tool definition in docs/ADR/0026-uruk-tool-definitions.md — name, description (mention: write access to task's assigned branch only), input_schema (files: required array of strings, message: required string), output_schema (sha: string). Include valid and invalid examples. Reference ADR-0021 for workspace provisioning context.
- [x] T005 [P] [US1] Write Section 2.3 "file_write" tool definition in docs/ADR/0026-uruk-tool-definitions.md — name, description (mention: write access to task's scoped workspace only via ScopedFileSystem), input_schema (path: required string, content: required string), output_schema (written_path: string, bytes_written: integer). Include valid and invalid examples.
- [x] T006 [P] [US1] Write Section 2.4 "shell_exec" tool definition in docs/ADR/0026-uruk-tool-definitions.md — name, description (MUST state security constraints: no network access, restricted filesystem, configurable timeout), input_schema (command: required string, args: optional array of strings, timeout_seconds: optional integer default 30, working_directory: optional string), output_schema (stdout: string, stderr: string, exit_code: integer). Include valid and invalid examples.
- [x] T007 [P] [US1] Write Section 2.5 "spawn_child" tool definition in docs/ADR/0026-uruk-tool-definitions.md — name, description (mention: organizer-grade only, subject to task tree quota per ADR-0016), input_schema (role: required string from ADR-0011 taxonomy, task_definition: required string, context_documents: optional array of {path: string, type: string, content: string}, capability_whitelist: optional array of strings), output_schema (child_task_ids: array of strings). Include valid and invalid examples.
- [x] T008 [US1] Write Section 2.6 "task_complete" tool definition in docs/ADR/0026-uruk-tool-definitions.md — reuse schema verbatim from ADR-0019 Section 4 (summary: required string, status: required enum success|partial|blocked, artifacts: optional array of strings, blockers: optional array of strings). Note: no output_schema — this is a signaling mechanism that exits the ReAct loop. Include valid and invalid examples.

**Checkpoint**: All 6 user-facing tool definitions are fully specified with JSON Schemas and examples.

---

## Phase 3: User Story 2 — Document Input Schemas for All Built-In Capabilities (Priority: P1)

**Goal**: Add cross-cutting ADR sections for validation errors, protected content rules, ai_complete exclusion, and extensibility.

**Independent Test**: Verify the ADR covers all functional requirements (FR-001 through FR-009) from the spec.

- [x] T009 [US2] Write Section 3 "Validation Error Format" in docs/ADR/0026-uruk-tool-definitions.md — define the structured JSON error format returned to the AI when tool call arguments fail schema validation: { error: "schema_validation_failed", capability: string, violations: [{path: string, message: string}], expected_schema: object }. Reference ADR-0019 Section 12.
- [x] T010 [US2] Write Section 4 "ai_complete Exclusion" in docs/ADR/0026-uruk-tool-definitions.md — explain that ai_complete is an internal capability wrapping the AI provider call (ADR-0009) and MUST NOT appear in tool definitions to prevent recursive self-calls. Document that whitelist enforcement (ADR-0019 Section 12) rejects fabricated calls.
- [x] T011 [US2] Write Section 5 "Protected Content and Extensibility" in docs/ADR/0026-uruk-tool-definitions.md — (a) tool definitions are protected prompt content, never eligible for summarization (consistent with system message and task definition per ADR-0019 Section 6); (b) new capabilities are added via CapabilityRegistry.register() and automatically appear in prompt Component 5 filtered by whitelist; (c) behavior when whitelist references an unregistered capability (omit with warning).

**Checkpoint**: All cross-cutting rules are documented. ADR covers all 9 functional requirements.

---

## Phase 4: Polish & Cross-Cutting Concerns

**Purpose**: Add Consequences, Alternatives, Constitution compliance, and final validation.

- [x] T012 Write "Consequences" section in docs/ADR/0026-uruk-tool-definitions.md — what becomes easier (AI can invoke tools correctly, schema validation is unambiguous, provider-agnostic format) and harder (tool definition size contributes to fixed prompt overhead, schemas must be maintained when capabilities evolve).
- [x] T013 Write "Alternatives Considered" section in docs/ADR/0026-uruk-tool-definitions.md — (1) amending ADR-0019 instead of a new ADR (rejected: separate concerns), (2) free-form descriptions without JSON Schema (rejected: no automated validation), (3) provider-specific tool formats (rejected: violates technology agnosticism principle).
- [x] T014 Write "Constitution Compliance" table in docs/ADR/0026-uruk-tool-definitions.md — map each constitution principle to pass/N/A with evidence (same as plan.md constitution check).
- [x] T015 Review complete ADR for internal consistency — verify all capability names match across sections, all JSON Schema examples are valid, all ADR cross-references (0009, 0015, 0019, 0021) are accurate, and the Success Criteria traceability table maps each SC to its ADR section.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — creates the ADR scaffold
- **US1 (Phase 2)**: Depends on T001 (ADR scaffold must exist)
- **US2 (Phase 3)**: Depends on Phase 2 completion (references tool definitions)
- **Polish (Phase 4)**: Depends on Phases 2 and 3

### Within Phase 2 (US1)

- T002 must complete first (defines the format used by T003-T008)
- T003, T004, T005, T006, T007 can all run in parallel (independent tool definitions)
- T008 can run in parallel with T003-T007

### Parallel Opportunities

```text
# After T002 completes, launch all tool definitions in parallel:
T003 [P] git_read definition
T004 [P] git_commit definition
T005 [P] file_write definition
T006 [P] shell_exec definition
T007 [P] spawn_child definition
T008     task_complete definition (can also run in parallel)

# After Phase 2, US2 tasks are sequential (same section of document):
T009 → T010 → T011
```

---

## Implementation Strategy

### MVP First (Phase 1 + Phase 2)

1. T001: Create ADR scaffold
2. T002: Define tool definition format
3. T003-T008: Write all 6 tool definitions (parallel where marked)
4. **STOP and VALIDATE**: All tool definitions are complete with schemas and examples
5. This alone delivers the core value — AI can see what tools are available

### Incremental Delivery

1. Phase 1 → ADR exists with context
2. Phase 2 → All tool definitions specified (MVP!)
3. Phase 3 → Cross-cutting rules documented
4. Phase 4 → ADR is publication-ready with consequences and alternatives

---

## Notes

- This is an ADR-only feature — no code, no tests, no proto contracts
- Total tasks: 15
- Phase 2 (US1): 7 tasks (6 tool definitions + format section)
- Phase 3 (US2): 3 tasks (validation, exclusion, extensibility)
- Phase 4 (Polish): 4 tasks (consequences, alternatives, compliance, review)
- Parallel opportunities: T003-T008 can all run concurrently after T002
- Suggested MVP scope: Phase 1 + Phase 2 (tool definitions are the core deliverable)
