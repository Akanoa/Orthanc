# Implementation Plan: Web Fetch Capability

**Branch**: `071-web-fetch-capability` | **Date**: 2026-02-28 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/071-web-fetch-capability/spec.md`

## Summary

Add a `web_fetch` capability to the node agent that fetches a URL and returns page content converted to Markdown (or raw for text-based types like JSON/XML). Includes SSRF protection, download size limits, content truncation, control-plane permission registration (Analyst + Developer roles), and ADR/architecture doc updates.

## Technical Context

**Language/Version**: Rust stable (node-agent), Scala 3.5+/JVM 21 (control plane — permission catalog only)
**Primary Dependencies**: reqwest 0.12 (existing), fast_html2md (new — streaming HTML-to-Markdown via lol_html), async-trait (existing), serde_json (existing), tokio (existing)
**Storage**: PostgreSQL (Flyway migration V028 — permission catalog INSERT only)
**Testing**: `cargo test` (Rust unit tests), `sbt test` (Scala compilation check)
**Target Platform**: Linux server (node agent)
**Project Type**: Existing multi-project (node-agent Rust + control-plane Scala)
**Performance Goals**: 15s request timeout, 5 MB raw download limit, 100 KB extracted content limit
**Constraints**: SSRF protection (block private/reserved IPs after DNS resolution), no JavaScript rendering

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained capability, no dependencies on unimplemented features. MVP = US1 (fetch + convert). |
| II. Contract-First Design | PASS | Tool input/output JSON Schema defined in contracts/web-fetch-tool.md. No new cross-boundary APIs. |
| III. Security by Default | PASS | SSRF protection (FR-015), permission gating (FR-010/011), scheme validation (FR-006). |
| IV. Technology Agnosticism | PASS | Capability trait is provider-agnostic. fast_html2md is an implementation detail behind the trait. |
| V. Distributed Resilience | PASS | Stateless capability — no persistence, no distributed coordination. Failure modes well-defined. |
| VI. Formal Verification | N/A | Not a distributed protocol. No state machine transitions. De minimis exception applies. |

## Project Structure

### Documentation (this feature)

```text
specs/071-web-fetch-capability/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   └── web-fetch-tool.md
└── tasks.md
```

### Source Code (repository root)

```text
node-agent/
├── src/capability/
│   ├── mod.rs                    # CapabilityRegistry (add web_fetch registration)
│   ├── builtin.rs                # WebFetchCapability struct + Capability impl
│   └── fetch/
│       ├── mod.rs                # URL validation, SSRF check, content-type routing
│       └── ssrf.rs               # IP blocklist check (is_blocked_ip function)
├── tests/
│   └── capability_test.rs        # WebFetch unit tests (existing test file, add tests)
└── Cargo.toml                    # Add fast_html2md dependency

control-plane/
├── src/main/scala/.../service/
│   └── PermissionCatalog.scala   # Add WebFetch permission + role mapping
└── src/main/resources/db/migration/
    └── V028__add_web_fetch_permission.sql

docs/
├── ADR/0015-capability-model.md  # Add web_fetch to capability table
└── architecture/06-internet-search.md  # Rename → 06-web-capabilities.md or add web_fetch section
```

**Structure Decision**: The `web_fetch` capability follows the same pattern as `internet_search` in `builtin.rs`. A new `fetch/` module provides URL validation and SSRF protection, similar to how `search/` provides provider abstraction. No new top-level directories.
