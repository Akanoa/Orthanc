# Data Model: Uruk Tool Context Definitions

**Feature**: 066-uruk-tool-context
**Date**: 2026-02-26

## Note

This feature produces an ADR document only — no database tables, no proto contracts, no implementation code. The "data model" here describes the conceptual structures that the ADR will formally define.

## ToolDefinition

A complete description of a callable tool presented to the AI during prompt assembly (Component 5 of ADR-0019).

| Field | Type | Description |
|-------|------|-------------|
| `name` | string | Unique snake_case identifier matching `Capability::name()` |
| `description` | string | Human-readable text for AI consumption; includes security constraints where applicable |
| `input_schema` | JSON Schema object | Defines expected arguments; AI uses this to produce valid tool calls |
| `output_schema` | JSON Schema object | Defines the structure of the tool result returned to the AI |

## ToolCallValidationError

Structured error returned to the AI when arguments fail schema validation (ADR-0019 Section 12).

| Field | Type | Description |
|-------|------|-------------|
| `error` | string | Always `"schema_validation_failed"` |
| `capability` | string | Which tool was called |
| `violations` | array of Violation | List of schema violations |
| `expected_schema` | JSON Schema object | The full input_schema for reference |

### Violation

| Field | Type | Description |
|-------|------|-------------|
| `path` | string | JSON path to the violating field (e.g., `$.files`) |
| `message` | string | Human-readable description of the violation |

## Built-In Tool Catalog (6 entries)

The ADR will define complete schemas for these tools:

1. **`git_read`** — Read file contents from the task's git repository
2. **`git_commit`** — Stage files and commit to the task's assigned branch
3. **`file_write`** — Write content to a file within the task's scoped workspace
4. **`shell_exec`** — Execute a shell command in a sandboxed environment
5. **`spawn_child`** — Create child tasks (organizer-grade only)
6. **`task_complete`** — Signal task completion (always available, schema from ADR-0019 Section 4)

## Relationships

- **ToolDefinition → Capability** (1:1): Each ToolDefinition maps to exactly one registered Capability in the CapabilityRegistry.
- **ToolDefinition → AI Prompt** (N:1): Multiple ToolDefinitions are assembled into a single prompt's Component 5, filtered by the Uruk's capability whitelist.
- **ToolCallValidationError → ToolDefinition** (N:1): Validation errors reference the ToolDefinition whose schema was violated.
