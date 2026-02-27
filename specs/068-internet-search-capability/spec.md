# Feature Specification: Internet Search Capability

**Feature Branch**: `068-internet-search-capability`
**Created**: 2026-02-27
**Status**: Draft
**Input**: User description: "There's a missing important tool not yet implemented for agents: internet_search. Without it the Analyst role can't perform its research."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent performs a web search during a chat task (Priority: P1)

A user sends a message to an Analyst agent asking it to research a topic (e.g., "What are the latest trends in Rust async runtimes?"). The agent recognizes it needs external information, invokes the `internet_search` tool with a search query, receives search results, and synthesizes the findings into its response.

**Why this priority**: This is the core value of the feature. Without the ability to actually execute a web search and return results, the Analyst role cannot fulfill its primary purpose of performing research tasks.

**Independent Test**: Can be fully tested by sending a research question to an Analyst agent on a node with internet access, and verifying the response contains information sourced from web search results.

**Acceptance Scenarios**:

1. **Given** an Analyst agent with the `internet_search` permission assigned, **When** the agent decides to invoke the `internet_search` tool with a query, **Then** the system performs a web search and returns a structured list of results (title, URL, snippet) to the agent.
2. **Given** an agent without the `internet_search` permission, **When** a chat task is assigned, **Then** the `internet_search` tool is not included in the tool definitions sent to the AI provider.
3. **Given** an Analyst agent performing a search, **When** the search completes, **Then** the agent can read the results and incorporate them into its conversational response.

---

### User Story 2 - Agent handles search failures gracefully (Priority: P2)

When a web search fails (network error, rate limiting, provider outage), the agent receives a clear error and can either retry, adjust its query, or inform the user that it could not retrieve external information rather than crashing or hanging.

**Why this priority**: Robustness is essential for a good user experience. Search providers are external dependencies that can fail, and the agent must handle these failures gracefully within the multi-turn tool-use loop.

**Independent Test**: Can be tested by simulating search provider failures (unreachable endpoint, HTTP 429, timeout) and verifying the agent receives a retryable or permanent error and continues the conversation.

**Acceptance Scenarios**:

1. **Given** an agent invoking `internet_search`, **When** the search provider returns an error (HTTP 4xx/5xx), **Then** the tool returns a structured error with a human-readable message and a retryable/permanent classification.
2. **Given** an agent invoking `internet_search`, **When** the network request times out, **Then** the tool returns a retryable error within a bounded time (no indefinite hang).
3. **Given** an agent that received a search error, **When** the agent continues the conversation, **Then** it can inform the user about the failed search or try an alternative query.

---

### User Story 3 - Search results are bounded and relevant (Priority: P2)

Search results returned to the agent are limited in number and content size to avoid overwhelming the AI context window. Each result contains enough information (title, URL, text snippet) for the agent to determine relevance without fetching full page content.

**Why this priority**: AI providers have finite context windows. Unbounded search results would consume the token budget and degrade response quality. Proper result formatting is critical for the agent to produce useful research summaries.

**Independent Test**: Can be tested by performing a search and verifying the result count is bounded, each result contains the required fields, and total payload size stays within defined limits.

**Acceptance Scenarios**:

1. **Given** a search query that matches many results, **When** the tool returns results, **Then** at most 10 results are returned.
2. **Given** search results, **When** the agent reads the output, **Then** each result contains a title, URL, and text snippet.
3. **Given** search results, **When** snippets are included, **Then** each snippet is truncated to a reasonable length to avoid excessive token consumption.

---

### Edge Cases

- What happens when the search query is empty or whitespace-only? The tool MUST return a validation error.
- What happens when the search provider returns zero results? The tool MUST return an empty results list with a message indicating no results were found.
- What happens when the node has no internet access? The tool MUST return a permanent error (not retryable) indicating network unreachability.
- What happens when multiple search calls are made in the same multi-turn loop? Each call MUST be independent and stateless.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST provide an `internet_search` capability that performs web searches and returns structured results.
- **FR-002**: The `internet_search` tool MUST accept a search query string as its primary input parameter.
- **FR-003**: The tool MUST return results as a structured list where each entry contains a title, a URL, and a text snippet.
- **FR-004**: The tool MUST limit the number of results returned per invocation to a configurable maximum (default: 10).
- **FR-005**: The tool MUST validate the input query and reject empty or whitespace-only queries with a clear error.
- **FR-006**: The tool MUST enforce a timeout on search requests to prevent indefinite hangs (default: 15 seconds).
- **FR-007**: The tool MUST classify errors as retryable (network timeouts, rate limits) or permanent (invalid query, authentication failure) so the agent can decide whether to retry.
- **FR-008**: The tool MUST be registered in the capability registry alongside existing built-in capabilities and MUST only be included in tool definitions when the role has the `internet_search` permission.
- **FR-009**: The tool MUST work within the existing multi-turn tool-use loop without requiring changes to the chat orchestration flow.
- **FR-010**: The tool MUST sanitize search results to prevent prompt injection from malicious web content.

### Key Entities

- **Search Query**: The user-facing query string submitted by the agent, with optional parameters (result count, language).
- **Search Result**: A single result entry containing title, URL, and text snippet. Returned as part of a result list.
- **Search Provider**: The external web search service used to execute queries. The system uses a pluggable provider interface to allow swapping search backends.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Analyst agents can answer research questions by citing external sources found via web search.
- **SC-002**: Search results are returned to the agent within 15 seconds of invocation under normal conditions.
- **SC-003**: When the search provider is unavailable, the agent receives an error and continues the conversation without crashing or hanging.
- **SC-004**: The `internet_search` tool appears in the Analyst's tool definitions but not in roles that lack the permission (e.g., Designer).
- **SC-005**: Search result payloads stay within a bounded size, ensuring the agent's context window is not overwhelmed.

## Clarifications

### Session 2026-02-27

- Q: How does the node agent get search provider credentials (API key, endpoint)? → A: Start with a keyless/free search provider (no credentials needed, no control-plane changes). Gated/keyed providers (Brave Search, SerpAPI, etc.) will be added in a follow-up feature.
- Q: Should we require SearXNG as an external dependency? → A: No. Use a pluggable SearchProvider trait with DuckDuckGo HTML scraping as the default (zero external deps). SearXNG adapter stubbed for future. This keeps the open-closed principle while shipping something that works immediately.

## Assumptions

- The node agent has outbound internet access (HTTPS) on the host where it runs. Nodes behind restrictive firewalls may not be able to use this capability.
- The default search provider (DuckDuckGo HTML scraping) requires no API key, no credentials, and no external services. No control-plane changes are required.
- A pluggable `SearchProvider` trait allows adding new backends (SearXNG, Brave, Google) without modifying existing code. SearXNG is stubbed but not implemented in this feature.
- One new crate dependency: `scraper` (HTML parsing with CSS selectors for DuckDuckGo response parsing).
- The `internet_search` permission already exists in the database and is already assigned to the Analyst role by default (feature 057).
- The capability follows the same `Capability` trait pattern as existing built-ins (`git_read`, `file_write`, etc.), except it holds a `Box<dyn SearchProvider>` instead of being a unit struct.

## Dependencies

- Feature 067 (tool definition injection) — provides the capability registry and multi-turn tool-use loop that this feature builds upon.
- Feature 057 (role permissions) — provides the `internet_search` permission already seeded in the database.

## Security Considerations

- Search results originate from the open internet and MUST be treated as untrusted input. Results MUST be sanitized to prevent prompt injection attacks.
- No API key handling is required for this feature (keyless provider). Credential management for gated providers will be addressed in a follow-up feature.
- The search capability MUST NOT expose internal system information (node IP, project IDs, etc.) in outbound search requests.
- Rate limiting SHOULD be considered to prevent agents from making excessive search requests that could trigger provider bans or IP-level blocks.
