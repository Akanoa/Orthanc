# Quickstart: Uruk Tool Context Definitions

**Feature**: 066-uruk-tool-context
**Date**: 2026-02-26

## What This Feature Produces

A single ADR document: `docs/ADR/0026-uruk-tool-definitions.md`

No implementation code, no proto contracts, no database changes.

## How to Verify

1. **Read the ADR** — Confirm it contains complete tool definitions for all 6 user-facing tools:
   - `git_read`, `git_commit`, `file_write`, `shell_exec`, `spawn_child`, `task_complete`

2. **Validate schemas** — Each tool definition includes `input_schema` and `output_schema` as valid JSON Schema objects. Validate using any JSON Schema validator (e.g., `ajv`, `jsonschema`).

3. **Check examples** — Each capability has at least one valid and one invalid example that can be tested against the schema.

4. **Provider mapping** — Confirm the tool definition format maps cleanly to Claude (`tool_use`), GPT (`function`), and Gemini (`functionDeclaration`) conventions.

5. **Constitution compliance** — The ADR follows the standard format (Context, Decision, Consequences, Alternatives) and references dependent ADRs.

## Prerequisites

- Familiarity with ADR-0015 (Capability Model) and ADR-0019 (Uruk-AI Interaction)
- Understanding of JSON Schema for tool-calling formats

## What Comes Next

After this ADR is accepted, a follow-up feature implements:
- Proto contract (`ToolDefinition` message) for cross-language interop
- Rust `Capability` trait implementations with the schemas defined in this ADR
- Schema validation logic in the ReAct loop
- Integration with prompt assembly pipeline (Component 5)
