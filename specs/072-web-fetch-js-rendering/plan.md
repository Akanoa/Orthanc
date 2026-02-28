# Implementation Plan: Web Fetch JS Rendering

**Branch**: `072-web-fetch-js-rendering` | **Date**: 2026-02-28 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/072-web-fetch-js-rendering/spec.md`

## Summary

The existing `web_fetch` capability returns raw HTML which is mostly blank for JavaScript-rendered pages (SPAs, lazy-loaded content). This feature adds transparent JS rendering by delegating to an external headless browser service (Browserless) via HTTP API, following the established provider pattern (like SearXNG for search). HTML pages are rendered by default; the rendering service is an optional dependency that falls back gracefully to raw HTML when unavailable.

## Technical Context

**Language/Version**: Rust stable (node agent only — no control-plane changes)
**Primary Dependencies**: reqwest 0.12 (existing), serde_json 1 (existing), async-trait (existing), tokio 1 (existing), html2md (existing via fast_html2md crate)
**Storage**: N/A (stateless — no database changes)
**Testing**: cargo test (unit), integration tests with Browserless container (CI)
**Target Platform**: Linux server (node agent runtime), Docker (Browserless container)
**Project Type**: Single Rust crate (node-agent)
**Performance Goals**: Full render cycle within 15s for 95% of pages; static pages no regression
**Constraints**: Rendering timeout 15s (subset of overall 30s budget); 5 MB download limit preserved
**Scale/Scope**: Single new provider module, modifications to 2–3 existing files

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained increment; extends existing `web_fetch` with optional rendering. No unimplemented dependencies. MVP: Browserless provider + fallback. |
| II. Contract-First Design | PASS | Contracts defined: `RenderProvider` trait (`contracts/render-provider.md`), updated `web_fetch` tool (`contracts/web-fetch-tool-v2.md`). |
| III. Security by Default | PASS | SSRF check on initial URL before passing to renderer. Rendering service is network-isolated container. No new secrets in logs. `BROWSERLESS_TOKEN` is optional auth. |
| IV. Technology Agnosticism | PASS | `RenderProvider` trait abstracts rendering backend. Browserless is one implementation; others (Steel, Prerender) can be added without changing orchestration. |
| V. Distributed Resilience | PASS | Rendering service is optional — graceful fallback to raw HTML. No single-point-of-failure introduced. Node agent functions without rendering service. |
| VI. Formal Verification | EXEMPT | No distributed protocols or safety-critical algorithms. Stateless request/response with fallback — de minimis exception applies. |

**Post-Phase 1 Re-check**: All gates still pass. No new violations introduced by design artifacts.

## Project Structure

### Documentation (this feature)

```text
specs/072-web-fetch-js-rendering/
├── spec.md
├── plan.md                          # This file
├── research.md                      # Phase 0 output
├── data-model.md                    # Phase 1 output
├── quickstart.md                    # Phase 1 output
├── contracts/
│   ├── web-fetch-tool-v2.md         # Updated web_fetch tool contract
│   └── render-provider.md           # RenderProvider trait contract
└── tasks.md                         # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/src/capability/
├── mod.rs                           # Existing: add `pub mod render;`
├── builtin.rs                       # Modify: inject RenderProvider into WebFetchCapability
├── fetch/
│   ├── mod.rs                       # Modify: add render parameter, call provider, fallback
│   └── ssrf.rs                      # No changes
├── render/
│   ├── mod.rs                       # NEW: RenderProvider trait, factory, types
│   └── browserless.rs               # NEW: Browserless HTTP provider
└── search/                          # No changes (reference pattern only)

docker/
└── browserless.Dockerfile           # NEW: Optional Browserless container setup (or docker-compose)
```

**Structure Decision**: All changes are within the existing `node-agent` Rust crate. A new `render` submodule under `capability/` houses the provider trait and Browserless implementation, mirroring the `search/` module structure.

## Complexity Tracking

No constitution violations. No complexity justifications needed.
