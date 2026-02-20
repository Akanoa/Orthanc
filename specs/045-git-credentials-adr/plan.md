# Implementation Plan: ADR — Git Credential Sharing

**Branch**: `045-git-credentials-adr` | **Date**: 2026-02-20 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/045-git-credentials-adr/spec.md`

## Summary

Write ADR-0024 formalizing how git repository credentials flow from the control-plane (where they are stored encrypted via AES-256-GCM, feature 044) to node agents and ultimately to git processes invoked by Uruks. ADR-0021 §5 defined the GIT_ASKPASS broker concept; this ADR refines the delivery protocol, lifecycle (provision → use → renew → drain-revoke), multi-repository dispatch, and cross-platform broker design. The deliverable is a single ADR document — no code.

## Technical Context

**Language/Version**: N/A — ADR document only (Markdown)
**Primary Dependencies**: ADR-0017 (Node Enrollment/mTLS), ADR-0018 (Node-to-Control-Plane Communication), ADR-0021 §5 (Credential Injection)
**Storage**: N/A (references existing `project_repositories` table from V019)
**Testing**: N/A — document review only
**Target Platform**: N/A
**Project Type**: Documentation (ADR)
**Performance Goals**: N/A
**Constraints**: Must follow existing ADR template format (docs/ADR/README.md)
**Scale/Scope**: Single ADR file at `docs/ADR/0024-git-credential-sharing.md`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | ADR is self-contained, no code dependencies. Delivers a ratified design document. |
| II. Contract-First Design | PASS | Refines semantics of `CredentialService` gRPC contract from ADR-0021. Wire format unchanged — no breaking change, no version bump needed. No new REST endpoints. |
| III. Security by Default | PASS | Core topic of this ADR — credential protection is the primary concern. |
| IV. Technology Agnosticism | PASS | ADR describes protocol-level design; implementation details are in existing Scala/Rust ADRs. |
| V. Distributed Resilience | PASS | ADR addresses failure modes (control-plane unreachable, node crash, credential expiry). |
| VI. Formal Verification | PASS (de minimis) | This ADR does not alter protocol state transitions — it refines credential delivery within the existing dispatch pipeline. No new TLA+ specs required. |

## Project Structure

### Documentation (this feature)

```text
specs/045-git-credentials-adr/
├── plan.md              # This file
├── research.md          # Phase 0 output — alternative analysis
├── data-model.md        # Phase 1 output — credential lease model
├── quickstart.md        # Phase 1 output — ADR writing guide
└── tasks.md             # Phase 2 output (from /speckit.tasks)
```

### Source Code (repository root)

```text
docs/ADR/
└── 0024-git-credential-sharing.md   # The ADR deliverable
```

**Structure Decision**: Single ADR file. No code changes, no migrations, no proto changes. The `CredentialService` proto contract is already defined in ADR-0021; this ADR refines the protocol semantics without changing the wire format.

## Complexity Tracking

No violations. The feature is a single documentation artifact.
