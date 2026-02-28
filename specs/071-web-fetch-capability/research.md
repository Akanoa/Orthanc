# Research: Web Fetch Capability

## Decision 1: HTML-to-Markdown Library

**Decision**: Use `fast_html2md` with the `stream` feature.

**Rationale**:
- Built on Cloudflare's `lol_html` streaming HTML rewriter — 5-6 KB memory regardless of input size
- Automatically strips `<script>` and `<style>` tags (no configuration needed)
- Produces Markdown tables from `<table>` elements
- Supports async streaming via `stream` feature flag (`rewrite_html_streaming()`)
- Lightweight dependencies (lol_html, regex, url, percent-encoding)
- Correctly extracts content across diverse page structures in benchmarks (tested against 13 Rust crates)
- Simple API: `html2md::rewrite_html(html, false)` or async `html2md::rewrite_html_streaming(html, false).await`

**Alternatives considered**:
- `dom_smoothie` (Readability.js port): Better at stripping boilerplate but heavier memory (130-500 KB), uses html5ever DOM parsing. Better as a future enhancement for article extraction mode.
- `html2text`: Produces plain text, not Markdown. Loses structure (links, tables).
- `htmd`: Viable but less battle-tested than fast_html2md.
- `html2md`: Produces output 100x larger than source due to whitespace bloat — unusable.

**Known limitations**:
- Complex tables (nested, colspan/rowspan) may not convert perfectly — acceptable for LLM consumption
- No option to preserve `<script>` or `<style>` (desired behavior for our use case)

## Decision 2: SSRF Protection Strategy

**Decision**: Use `std::net::IpAddr` classification methods with DNS pre-resolution via `reqwest`'s `resolve()` or manual DNS lookup before the HTTP call.

**Rationale**:
- Rust's standard library provides `IpAddr::is_loopback()`, `Ipv4Addr::is_private()`, `Ipv4Addr::is_link_local()`, and `Ipv6Addr` equivalents
- Check the resolved IP *after* DNS resolution to catch DNS rebinding (e.g., `internal.attacker.com` resolving to `127.0.0.1`)
- `reqwest` supports `resolve()` to pin hostname → IP, allowing us to resolve first, check, then connect

**Implementation approach**:
1. Parse URL, extract hostname
2. Resolve hostname to IP via `tokio::net::lookup_host()`
3. Check all resolved IPs against blocklist (loopback, private, link-local, metadata)
4. If any IP is blocked, return `InvalidInput` error
5. If all IPs pass, use `reqwest` with `resolve()` to pin the verified IP (prevents TOCTOU race)

**Blocked IP ranges**:
- `127.0.0.0/8` (loopback v4)
- `::1` (loopback v6)
- `10.0.0.0/8` (private class A)
- `172.16.0.0/12` (private class B)
- `192.168.0.0/16` (private class C)
- `169.254.0.0/16` (link-local v4, includes cloud metadata `169.254.169.254`)
- `fe80::/10` (link-local v6)
- `0.0.0.0/8` (unspecified)

## Decision 3: Control Plane Integration

**Decision**: Add `web_fetch` permission via Flyway migration V028 and update `PermissionCatalog.scala` + `RoleSeedDefinitions.scala`.

**Rationale**:
- Follows the established pattern from V024/V025 migrations
- `PermissionCatalog.scala` defines permission constants (id, label, description, category)
- `RoleSeedDefinitions.scala` maps roles to their default permissions
- Next available migration: V028

**Changes needed**:
1. `V028__add_web_fetch_permission.sql` — INSERT into `platform_permissions`, INSERT into `project_agent_role_permissions` for Analyst and Developer roles
2. `PermissionCatalog.scala` — Add `WebFetch` permission definition (category: "operational"), add to `all` list, add to Analyst and Developer in `defaultPermissionsForRole`

## Decision 4: Content-Type Handling Strategy

**Decision**: Inspect `Content-Type` header to determine handling:
- `text/html` → Convert to Markdown via fast_html2md
- `text/plain`, `text/csv`, `text/xml`, `application/json`, `application/xml` → Return as-is
- Everything else (binary) → Reject with descriptive error

**Rationale**: Text-based formats are already compact and LLM-friendly. Converting them to Markdown would lose structure (JSON indentation, XML hierarchy). Binary formats are meaningless to LLMs.

## Decision 5: Download Size Enforcement

**Decision**: Use reqwest's streaming response body with a counting reader that aborts at 5 MB.

**Rationale**: Don't download the entire body into memory before checking size. Stream the response and count bytes as they arrive. Abort early if the limit is exceeded. This prevents memory spikes from large pages.
