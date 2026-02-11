# Contracts: Human-Workflow Interaction

This directory contains the contract definitions for the human-workflow interaction feature.

## Files

- `interaction.proto` — Defines the `InteractionService` gRPC service and all messages for the interaction domain. Also documents backward-compatible extensions to existing `orthanc.uruk.v1` proto files.

## New Proto Package

This feature introduces a new proto package: `orthanc.interaction.v1`

This is the first feature to introduce a domain outside the Uruk execution layer. The interaction domain spans the control plane (where interaction requests are persisted and routed) and node agents (where Uruks create requests and receive responses). The separate package keeps the interaction contract independent of the Uruk execution contracts.

## Relationship to Existing Contracts

| Canonical File | Extension |
|----------------|-----------|
| `uruk_task.proto` | New `WaitReason` enum; new `ENTRY_TYPE_HUMAN_DECISION` value in `WorkingMemoryEntryType` |
| `uruk_observability.proto` | New `DIRECTIVE_HUMAN_INTERVENTION` value in `DirectiveType`; 4 new `UrukEventType` values (20–23) |

## New gRPC Service

| Service | Package | RPCs |
|---------|---------|------|
| `InteractionService` | `orthanc.interaction.v1` | `RequestInteraction`, `DeliverInteractionResponse`, `AcknowledgeInteraction`, `ResolveInteraction` |

## Proto Package Hierarchy (after this feature)

```
proto/orthanc/
├── enrollment/v1/       # Node enrollment (ADR-0017)
├── interaction/v1/      # Human-workflow interaction (ADR-0020) [NEW]
│   └── interaction.proto
├── node/v1/             # Node-internal routing (ADR-0018)
└── uruk/v1/             # Uruk execution, tasks, observability (ADR-0013–0019)
```
