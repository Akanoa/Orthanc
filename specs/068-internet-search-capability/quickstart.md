# Quickstart: Internet Search Capability

**Feature**: 068-internet-search-capability

## Prerequisites

1. A running Orthanc node-agent enrolled in a project
2. Outbound HTTPS access from the node (to reach DuckDuckGo)

No additional services or API keys are required for the default DuckDuckGo provider.

## Default Setup (DuckDuckGo)

```bash
# No additional configuration needed — DuckDuckGo is the default provider.
# Just start the node agent as usual:
orthanc-agent --config ~/.orthanc/credentials/config.toml
```

## Optional: SearXNG Provider (future)

```bash
# Start a SearXNG instance
docker run -d --name searxng -p 8080:8080 searxng/searxng:latest

# Configure the node agent to use SearXNG
export SEARCH_PROVIDER=searxng
export SEARXNG_URL=http://localhost:8080

# Start the node agent
orthanc-agent --config ~/.orthanc/credentials/config.toml
```

Note: The SearXNG provider is stubbed but not yet implemented. This is reserved for a future iteration.

## Test Scenarios

### Scenario 1: Analyst performs a search

1. Log into Orthanc control plane
2. Navigate to a project with an enrolled node
3. Open chat with an Analyst role
4. Send: "Search the web for the latest Rust async runtime benchmarks"
5. The agent should invoke `internet_search`, receive results, and summarize them

### Scenario 2: Verify permission gating

1. Open chat with a Designer role (does not have `internet_search` permission)
2. Send: "Search the web for UI design trends"
3. The agent should NOT have access to the `internet_search` tool
4. It should respond using only its own knowledge (no tool call)

### Scenario 3: Search with no results

1. Open chat with an Analyst role
2. Send: "Search for xyzzyfoobarbaz12345"
3. The agent should report that no results were found

### Scenario 4: Rate limit handling

1. Open chat with an Analyst role
2. Send several research requests in rapid succession
3. If DuckDuckGo rate-limits (HTTP 202), the agent should receive a retryable error
4. The agent should inform the user and can retry after a delay

## Verification Commands

```bash
# Run capability unit tests
cargo test internet_search

# Run all node-agent tests
cargo test

# Check formatting
cargo fmt -- --check
```
