# Implementation Plan: Internet Search Capability

**Branch**: `068-internet-search-capability` | **Date**: 2026-02-28 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/068-internet-search-capability/spec.md`

## Summary

Add the `internet_search` capability to the node-agent's capability registry, enabling AI agents (especially the Analyst role) to perform web searches during chat tasks. The implementation uses a pluggable `SearchProvider` trait with a DuckDuckGo HTML scraper as the initial backend. A SearXNG adapter is stubbed for future implementation. No control-plane changes required — the `internet_search` permission already exists in the database (feature 057) and the capability whitelist is already role-driven (feature 067).

## Technical Context

**Language/Version**: Rust stable (node-agent only — no control-plane changes)
**Primary Dependencies**: reqwest 0.12 (existing), scraper (new — HTML parsing), serde_json 1 (existing), async-trait (existing), tokio 1 (existing)
**Storage**: N/A (stateless capability, no database changes)
**Testing**: `cargo test` — unit tests with mock search provider
**Target Platform**: Linux server (node-agent)
**Project Type**: Single (node-agent Rust crate)
**Performance Goals**: Search results returned within 15 seconds; <5KB response payload per invocation
**Constraints**: Keyless providers only for this feature; DuckDuckGo HTML scraping as default
**Scale/Scope**: SearchProvider trait + DuckDuckGo impl + capability struct + tests

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained: adds one capability to existing registry. DuckDuckGo works out of the box. SearXNG stubbed for later. |
| II. Contract-First Design | PASS | Tool input/output schemas defined in data-model.md. SearchProvider trait is the internal contract. No new REST endpoints. |
| III. Security by Default | PASS | Security Considerations section in spec. Sanitization strategy in research.md. No secrets (keyless). |
| IV. Technology Agnosticism | PASS | SearchProvider trait abstracts the backend. DuckDuckGo is adapter #1; SearXNG, Brave, etc. plug in via same trait. |
| V. Distributed Resilience | PASS | Timeout (15s), retryable vs permanent error classification. Search failure = graceful error, not crash. |
| VI. Formal Verification | PASS (exempt) | De minimis: no protocol state transitions or algorithm invariants. Simple request/response capability. |
| Code formatting | PASS | `cargo fmt` will be run before pushing. |
| Testing discipline | PASS | Unit tests for capability struct, SearchProvider trait (mock), DuckDuckGo HTML parsing, sanitization, error handling. |

## Project Structure

### Documentation (this feature)

```text
specs/068-internet-search-capability/
├── plan.md              # This file
├── research.md          # Phase 0: provider architecture, DDG parsing, sanitization
├── data-model.md        # Phase 1: Rust types, JSON schemas
├── quickstart.md        # Phase 1: setup and test scenarios
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/
├── Cargo.toml                       # Add `scraper` dependency
├── src/
│   ├── capability/
│   │   ├── mod.rs                   # Existing — re-export search types
│   │   ├── builtin.rs               # Existing — add InternetSearchCapability, register it
│   │   └── search/                  # NEW module
│   │       ├── mod.rs               # SearchProvider trait, SearchResult, SearchError
│   │       ├── duckduckgo.rs        # DuckDuckGoProvider implementation
│   │       └── searxng.rs           # SearxngProvider stub (not yet implemented)
│   └── ...
└── tests/
    └── capability_test.rs           # Existing — add internet_search tests
```

**Structure Decision**: Search provider logic gets its own `search/` submodule under `capability/` to keep provider implementations isolated. The `InternetSearchCapability` struct in `builtin.rs` delegates to the `SearchProvider` trait. One new dependency (`scraper`) for HTML parsing.

## Design Decisions

### D1: SearchProvider trait (open-closed principle)

The `InternetSearchCapability` struct holds a `Box<dyn SearchProvider>`. New backends are added by implementing the trait — no modification to existing code. Shipped adapters:
- `DuckDuckGoProvider` — implemented, default
- `SearxngProvider` — stubbed with `unimplemented!()`, for future

### D2: Provider selection via environment variable

`SEARCH_PROVIDER` env var selects the backend:
- Unset or `duckduckgo` → `DuckDuckGoProvider` (default, no config needed)
- `searxng` → `SearxngProvider` (requires `SEARXNG_URL`, not yet implemented)

### D3: DuckDuckGo HTML scraping with `scraper` crate

Parse `https://html.duckduckgo.com/html/?q={query}` using CSS selectors (`.result__a`, `.result__snippet`). Requires browser-like `User-Agent` header. Handle HTTP 202 as rate-limit signal.

### D4: Default max_results = 5 (not 10)

The spec says max 10, but the default is 5 to keep token consumption low. The AI can request up to 10 via the `max_results` input parameter.

### D5: Snippet truncation at 500 chars, HTML stripped

Balances usefulness with token economy. HTML tags stripped before truncation (DuckDuckGo returns HTML fragments in snippets). 10 results × 500 chars = ~5KB worst case.

### D6: InternetSearchCapability holds state (unlike other builtins)

Other builtins are unit structs. `InternetSearchCapability` holds `Box<dyn SearchProvider>` because the provider is selected at startup and reused. This is the minimal state needed — the provider itself is stateless per invocation.

## Post-Design Constitution Re-Check

All gates still pass. No violations introduced during design phase. The `scraper` dependency is justified by the HTML parsing requirement — no simpler alternative exists for CSS selector-based extraction.
