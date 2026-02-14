# Implementation Plan: Agent-Git Interaction

**Branch**: `008-agent-git-interaction` | **Date**: 2026-02-14 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/008-agent-git-interaction/spec.md`

## Summary

Define the architecture for agent-git interaction: how Uruks (agents) clone repositories, commit changes, read files, coordinate on shared branches, and merge feature branches. The primary deliverable is ADR-0021 capturing key decisions (workspace provisioning, divergence handling, credential injection, provider abstraction), supported by Protobuf contract extensions and this spec as detailed reference. This is a design-phase feature — no implementation code is produced.

## Technical Context

**Language/Version**: Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002)
**Primary Dependencies**: Tokio, tonic/prost (Rust gRPC); Pekko Cluster, ScalaPB (Scala gRPC); git2-rs (local reads) and git CLI (network ops, rebase, merge) — hybrid strategy per research R-001 — per ADR-0003/0006
**Storage**: PostgreSQL (control plane — branch policies, merge request state, git operation audit log) — per ADR-0005
**Testing**: Contract tests for proto definitions; design review for ADR
**Target Platform**: Linux server (node agents), JVM 21 (control plane)
**Project Type**: Design/specification (no source code yet — proto contracts + ADR)
**Performance Goals**: N/A for design phase. Operational targets deferred to planning of implementation feature.
**Constraints**: Git operations execute on node agent side (not control plane). Workspace provisioning via `git clone` (not worktrees — Uruks are distributed, don't share filesystems). Shallow clones for executor roles, full clones for Architect/Merge Master.
**Scale/Scope**: Supports concurrent agents on same branch; serialized merge operations to same target branch.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| **I. Incremental Complexity** | PASS | Feature is self-contained: ADR + proto extensions. Does not depend on unimplemented features to be testable (contract tests only). MVP checkpoint = ADR-0021 ratified + proto contracts compilable. |
| **II. Contract-First Design** | PASS | This feature IS a contract definition. Proto extensions define the git capability boundary. Contract tests will be required before implementation. |
| **III. Security by Default** | PASS | FR-012 addresses credential injection without exposure. FR-008 enforces branch protection. FR-003 scopes write operations. Security considerations embedded in the design. |
| **IV. Technology Agnosticism** | PASS | FR-013 abstracts git hosting provider behind capability interface. Git operations defined in language-agnostic terms (proto contracts) before implementation. |
| **V. Distributed Resilience** | PASS | Workspace tied to Uruk lifecycle (survives task failures). Divergence handling via fetch+rebase with organizer escalation. Retry with backoff for network partitions. Atomic operations (FR-011). |

All gates pass. No violations to justify.

## Project Structure

### Documentation (this feature)

```text
specs/008-agent-git-interaction/
├── spec.md              # Feature specification (already exists)
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (proto extensions)
│   └── git_operations.proto
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
docs/ADR/
└── 0021-agent-git-interaction.md    # Primary deliverable

proto/orthanc/
└── git/v1/
    └── git_operations.proto         # Canonical proto (promoted from contracts/)
```

**Structure Decision**: This feature produces design artifacts only (ADR + proto contracts), following the established pattern of previous features (004-node-enrollment, 005-node-comms, 006-uruk-ai-interaction). No `src/` changes.

## Complexity Tracking

No violations detected. No justifications needed.
