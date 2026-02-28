# Quickstart: Web Fetch Capability

## Prerequisites

- Rust stable toolchain
- PostgreSQL with Flyway migrations applied (through V028)
- Node agent binary built with `cargo build`

## Quick Verification

### 1. Build and Test (Rust — node-agent)

```bash
cd node-agent
cargo build
cargo test -- web_fetch
```

Expected: All web_fetch unit tests pass (HTML-to-Markdown conversion, SSRF blocking, URL validation, content-type routing, truncation).

### 2. Verify Permission Migration (Control Plane)

```bash
cd control-plane
sbt compile
```

Check that V028 migration runs cleanly by verifying the `platform_permissions` table:

```sql
SELECT * FROM platform_permissions WHERE id = 'web_fetch';
-- Expected: 1 row (id=web_fetch, label=Web Fetch, category=operational)
```

### 3. Manual Integration Test

Start the node agent with web_fetch capability enabled, then test via the AI chat interface:

**Test 1: Fetch a public HTML page**
- Ask the agent: "Fetch the content of https://example.com and summarize it"
- Expected: Agent calls `web_fetch` with URL, receives Markdown content, summarizes it

**Test 2: Fetch a JSON API endpoint**
- Ask the agent: "Fetch https://httpbin.org/json and tell me what it contains"
- Expected: Agent receives raw JSON, describes the content

**Test 3: SSRF protection**
- Ask the agent: "Fetch http://169.254.169.254/latest/meta-data/"
- Expected: Agent receives an error about blocked private/internal addresses

**Test 4: Binary content rejection**
- Ask the agent: "Fetch https://www.google.com/images/branding/googlelogo/2x/googlelogo_color_272x92dp.png"
- Expected: Agent receives an error about unsupported content type

**Test 5: Permission gating**
- Assign a Designer role (no `web_fetch` permission) to an agent
- Ask the agent to fetch a URL
- Expected: `web_fetch` tool is not available in the agent's tool list

### 4. Verify Documentation

- Check `docs/ADR/0015-capability-model.md` mentions `web_fetch`
- Check `docs/architecture/06-internet-search.md` documents the `web_fetch` tool
