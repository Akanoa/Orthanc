# Contracts: Uruk–AI Agent Interaction

This directory contains the contract extensions for the Uruk–AI interaction feature.

## Files

- `uruk_ai_interaction.proto` — Documentation-only extension contract defining new messages and configuration types for AI interaction. Like `node_comms_ext.proto` (005-node-comms), these fields will be added to canonical proto files during implementation.

## Relationship to Existing Contracts

This contract **extends** the existing Uruk data-plane contracts from `specs/003-uruk-data-plane/contracts/`:

| Canonical File | Extension |
|----------------|-----------|
| `uruk_task.proto` | `SummarizationConfig` added to `AssignTaskRequest` |
| `uruk_execution.proto` | `ConversationTurnReport` added to `StepCompletionReport` |
| `uruk_observability.proto` | New event types for summarization and conversation lifecycle |

No new gRPC services are introduced. All new messages are extensions of existing services and RPCs.
