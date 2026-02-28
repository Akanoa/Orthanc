# Research: SearXNG Search Provider

## Decision 1: SearXNG JSON API Format

**Decision**: Use the SearXNG JSON API at `/search?format=json&q=<query>`.

**Rationale**: SearXNG provides a native JSON output format when enabled in `settings.yml`. The response contains a `results` array with `title`, `url`, and `content` (snippet) fields — mapping directly to our `SearchResult` struct. No HTML parsing needed (unlike DuckDuckGo).

**Key details**:
- Endpoint: `GET /search?q=<query>&format=json&categories=general&pageno=1`
- JSON output must be enabled in SearXNG's `settings.yml` (`search.formats: [html, json]`). Disabled by default → returns 403 if not enabled.
- Response structure:
  ```json
  {
    "query": "...",
    "number_of_results": 42,
    "results": [
      { "title": "...", "url": "...", "content": "...", "engine": "...", "score": 1.0, ... }
    ],
    "suggestions": [...],
    "corrections": [...]
  }
  ```
- The snippet field is named `content` (not `snippet` or `description`).
- Results may have optional fields: `publishedDate`, `thumbnail`, `img_src`, `author`.
- We only need: `title`, `url`, `content` (mapped to `snippet`).

**Alternatives considered**:
- RSS format (`format=rss`): Less structured, harder to parse.
- HTML scraping: Fragile, unnecessary when JSON is available.

## Decision 2: Authentication Strategy

**Decision**: Use an nginx reverse proxy with Bearer token validation via `Authorization: Bearer <key>` header. The token is injected via `SEARXNG_SECRET_KEY` environment variable at container startup.

**Rationale**: SearXNG has no native API key authentication. An nginx reverse proxy is the standard approach for adding auth to SearXNG. Using `envsubst` to inject the secret into the nginx config at startup is the simplest Docker-native approach (no Lua/njs modules needed).

**Key details**:
- nginx `map` directive matches `$http_authorization` against `"Bearer ${BEARER_SECRET}"`.
- If `SEARXNG_SECRET_KEY` is empty/unset, auth is bypassed (all requests pass through) — convenient for local dev.
- `envsubst` only substitutes `${BEARER_SECRET}` to avoid clobbering nginx variables like `$host`.
- The entrypoint script runs `envsubst`, then starts both SearXNG and nginx.

**Alternatives considered**:
- SearXNG's built-in limiter: Requires Redis, rate-limit only (not auth), too heavy.
- Lua/OpenResty: More powerful but adds unnecessary complexity.
- njs module: Middle ground but still overkill for a simple Bearer check.
- IP whitelisting: Not portable across deployments.

## Decision 3: Docker Image Architecture

**Decision**: Single multi-process Docker image using `supervisord` to run both SearXNG (uwsgi on port 8888) and nginx (port 8080). Based on `searxng/searxng` official image with nginx added.

**Rationale**: A single image is simpler to deploy than a docker-compose setup with two containers. The official `searxng/searxng` image already runs SearXNG via uwsgi. We add nginx as a lightweight auth proxy in front of it. `supervisord` (already available in Alpine) manages both processes.

**Key details**:
- Base: `searxng/searxng:latest`
- nginx installed via `apk add nginx`
- SearXNG listens on `127.0.0.1:8888` (internal only)
- nginx listens on `0.0.0.0:8080` (external-facing)
- Entrypoint: custom script that runs `envsubst` then `exec`s supervisord
- SearXNG `settings.yml` patched to enable JSON format

**Alternatives considered**:
- Two separate containers (docker-compose): More operational complexity for the user.
- Building SearXNG from source: Unnecessary — official image is well-maintained.
- nginx-only image proxying external SearXNG: Requires managing two deployment targets.

## Decision 4: Environment Variables

**Decision**: Three env vars for the Rust provider, one for the Docker image.

| Variable | Used by | Required | Description |
|----------|---------|----------|-------------|
| `SEARCH_PROVIDER` | Rust factory | No | Set to `searxng` to select this provider |
| `SEARXNG_URL` | Rust provider | Yes (when using searxng) | Base URL of the SearXNG instance (e.g., `http://searxng:8080`) |
| `SEARXNG_API_KEY` | Rust provider | No | Bearer token sent in `Authorization` header |
| `SEARXNG_SECRET_KEY` | Docker image | No | Secret for nginx auth proxy. Empty = no auth. |

**Rationale**: Follows the same pattern as `BRAVE_SEARCH_API_KEY` — separate URL and key. `SEARXNG_API_KEY` (Rust side) and `SEARXNG_SECRET_KEY` (Docker side) are intentionally different variable names to make it clear they serve different roles, but their values should match in production.

## Decision 5: Provider Factory Auto-Detection

**Decision**: Add SearXNG as a fallback in auto-detection, after Brave but before DuckDuckGo.

**Priority order** (when `SEARCH_PROVIDER` is not set):
1. Brave (if `BRAVE_SEARCH_API_KEY` is set)
2. SearXNG (if `SEARXNG_URL` is set)
3. DuckDuckGo (default fallback)

**Rationale**: Brave is a managed API (most reliable). SearXNG is self-hosted (reliable if configured). DuckDuckGo scraping is the least reliable fallback. Explicit `SEARCH_PROVIDER` always overrides auto-detection.
