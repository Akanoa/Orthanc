# Quickstart: SearXNG Search Provider

## Prerequisites

- Docker installed and running
- Rust toolchain (for building node-agent)
- A project with an agent role that has `internet_search` permission

## Step 1: Build and Run the SearXNG Docker Container

```bash
# Build the image
docker build -f docker/searxng.Dockerfile -t orthanc-searxng .

# Run with authentication enabled
docker run -d --name searxng \
  -e SEARXNG_SECRET_KEY=my-test-secret \
  -p 8080:8080 \
  orthanc-searxng

# Wait for startup (SearXNG takes a few seconds to initialize)
sleep 5
```

## Step 2: Verify the SearXNG Instance

```bash
# Should return 403 (no auth header)
curl -s -o /dev/null -w "%{http_code}" http://localhost:8080/search?q=test&format=json
# Expected: 403

# Should return 200 with search results
curl -s -H "Authorization: Bearer my-test-secret" \
  "http://localhost:8080/search?q=rust+programming&format=json" | jq '.results[:2]'
# Expected: JSON array with search results
```

## Step 3: Configure the Node Agent

Set these environment variables for the node agent:

```bash
export SEARCH_PROVIDER=searxng
export SEARXNG_URL=http://localhost:8080
export SEARXNG_API_KEY=my-test-secret
```

Or, for auto-detection (without explicit `SEARCH_PROVIDER`):

```bash
export SEARXNG_URL=http://localhost:8080
export SEARXNG_API_KEY=my-test-secret
# SEARCH_PROVIDER is not set — factory auto-detects SearXNG
```

## Step 4: Test via Chat UI

1. Open the Orthanc web UI
2. Navigate to a project with an enrolled node
3. Select an agent role that has `internet_search` permission
4. Ask the agent: "Search the internet for Rust async runtime"
5. The agent should use the internet search tool and return results from SearXNG

## Step 5: Verify Without Authentication (Local Dev)

```bash
# Stop the authenticated container
docker stop searxng && docker rm searxng

# Run without auth (no SEARXNG_SECRET_KEY)
docker run -d --name searxng -p 8080:8080 orthanc-searxng

# All requests pass through without auth
curl -s "http://localhost:8080/search?q=test&format=json" | jq '.results | length'
# Expected: number > 0
```

## Manual Verification Checklist

- [ ] Docker image builds without errors
- [ ] Authenticated requests return search results
- [ ] Unauthenticated requests are rejected when `SEARXNG_SECRET_KEY` is set
- [ ] Unauthenticated requests succeed when `SEARXNG_SECRET_KEY` is not set
- [ ] Node agent with `SEARCH_PROVIDER=searxng` successfully performs searches
- [ ] Auto-detection works (set `SEARXNG_URL` without `SEARCH_PROVIDER`)
- [ ] Existing Brave/DuckDuckGo providers still work when `SEARCH_PROVIDER` is set accordingly
- [ ] `cargo test` passes all unit tests for the SearXNG provider
- [ ] `cargo fmt --check` and `cargo clippy` pass
