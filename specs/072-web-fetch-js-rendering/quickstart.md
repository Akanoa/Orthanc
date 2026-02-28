# Quickstart: Web Fetch JS Rendering

**Feature**: 072-web-fetch-js-rendering
**Date**: 2026-02-28

## Prerequisites

- Rust stable toolchain
- Docker (for Browserless container)
- Existing node-agent codebase compiles (`cargo build`)

## Setup

### 1. Start Browserless Container

```bash
docker run -d \
  --name browserless \
  -p 3000:3000 \
  -e MAX_CONCURRENT_SESSIONS=5 \
  -e TIMEOUT=30000 \
  ghcr.io/browserless/chromium
```

### 2. Configure Environment Variables

```bash
export RENDER_PROVIDER=browserless
export BROWSERLESS_URL=http://localhost:3000
# Optional: export BROWSERLESS_TOKEN=your-token-here
```

### 3. Build and Run

```bash
cd node-agent
cargo build
cargo test
```

## Validation Scenarios

### Scenario 1: JS-Rendered Page Returns Full Content

```text
Tool call: web_fetch
Input:     { "url": "https://news.ycombinator.com" }
Expected:  Content contains actual news headlines (not just "Loading..." or empty body)
           rendered: true
```

### Scenario 2: Static HTML Page Still Works

```text
Tool call: web_fetch
Input:     { "url": "https://example.com" }
Expected:  Content contains "Example Domain" heading
           rendered: true (rendering was applied, but page was already static)
```

### Scenario 3: Rendering Disabled Returns Raw HTML

```text
Tool call: web_fetch
Input:     { "url": "https://news.ycombinator.com", "render": false }
Expected:  Content may be incomplete (JS not executed)
           rendered: false
```

### Scenario 4: Non-HTML Content Unaffected

```text
Tool call: web_fetch
Input:     { "url": "https://httpbin.org/json" }
Expected:  JSON content returned as-is
           rendered: false (rendering never attempted for non-HTML)
```

### Scenario 5: Fallback When Rendering Service Down

```text
Setup:     Stop the Browserless container (docker stop browserless)
Tool call: web_fetch
Input:     { "url": "https://news.ycombinator.com" }
Expected:  Content returned (raw HTML→Markdown, may be incomplete)
           rendered: false (fallback to raw fetch)
           No error returned — graceful degradation
```

### Scenario 6: Rendering Service Unconfigured

```text
Setup:     Unset BROWSERLESS_URL and RENDER_PROVIDER env vars
Tool call: web_fetch
Input:     { "url": "https://example.com" }
Expected:  Content returned via raw fetch (current v1 behavior)
           rendered: false
           No error — behaves exactly like feature 071
```

## Integration Test Approach

Integration tests for rendering require a running Browserless instance. Tests should:

1. Check for `BROWSERLESS_URL` env var — skip if not set (CI without Docker)
2. Use a predictable test page (could be a local HTML file served via a test HTTP server, or a stable public page)
3. Verify `rendered: true` in output when service is available
4. Verify `rendered: false` with no error when service is unavailable

## Docker Compose (Development)

```yaml
services:
  browserless:
    image: ghcr.io/browserless/chromium
    ports:
      - "3000:3000"
    environment:
      MAX_CONCURRENT_SESSIONS: 5
      TIMEOUT: 30000
```
