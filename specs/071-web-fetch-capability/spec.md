# Feature Specification: Web Fetch Capability

**Feature Branch**: `071-web-fetch-capability`
**Created**: 2026-02-28
**Status**: Draft
**Input**: User description: "implement the web_fetch tools. Don't forget to add it control plane side and associated it to the right pre-seeded roles. Actualize ADR to reflect this new tool too."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent Fetches a Web Page (Priority: P1)

An AI agent working on a task needs to read the full content of a specific web page. The agent already knows the URL (from a previous internet search or from the user's instructions) and wants to extract the readable text content — not just a search snippet. The agent calls the `web_fetch` tool with the URL and receives the page's content converted to readable text, which it can then analyze, summarize, or extract data from.

**Why this priority**: This is the core value proposition. Without it, agents can only see short search snippets and cannot access the detailed information they need from web pages (e.g., documentation tables, pricing pages, benchmark data, API references).

**Independent Test**: Give an agent a task that requires reading a specific web page (e.g., "What are the latest LLM benchmark scores from llm-stats.com?"). With `web_fetch` available, the agent fetches the page and returns accurate, detailed data. Without it, the agent can only return shallow search snippets.

**Acceptance Scenarios**:

1. **Given** an agent with `web_fetch` permission, **When** it calls `web_fetch` with a valid URL, **Then** it receives the page content converted to Markdown — preserving headings, links, tables, and lists in a compact, LLM-friendly format.
2. **Given** an agent with `web_fetch` permission, **When** it calls `web_fetch` with a URL that returns a redirect, **Then** redirects are followed automatically and the final page content is returned.
3. **Given** an agent with `web_fetch` permission, **When** it calls `web_fetch` with a URL that times out, **Then** it receives a transient error indicating the page could not be reached.
4. **Given** an agent with `web_fetch` permission, **When** it calls `web_fetch` with an invalid URL, **Then** it receives an input validation error explaining the URL is malformed.
5. **Given** an agent with `web_fetch` permission, **When** the fetched page exceeds the maximum allowed content size, **Then** the content is truncated to the limit and the agent is informed the content was truncated.

---

### User Story 2 - Permission-Gated Access (Priority: P2)

The `web_fetch` tool is only available to agents whose role includes the `web_fetch` permission. An operator assigns the permission to roles that need web access (e.g., Analyst, Developer). Agents in roles without the permission do not see `web_fetch` in their available tools.

**Why this priority**: Permission gating is required by the capability model (ADR-0015). Without it, all agents could fetch arbitrary URLs, which is a security concern. This integrates with the existing control-plane role/permission system.

**Independent Test**: Create two agents — one with `web_fetch` permission, one without. Verify the first sees `web_fetch` in its tool list and can use it, while the second does not see it and cannot call it.

**Acceptance Scenarios**:

1. **Given** an Analyst role agent, **When** the tool list is generated, **Then** `web_fetch` appears in the available tools.
2. **Given** a Developer role agent, **When** the tool list is generated, **Then** `web_fetch` appears in the available tools.
3. **Given** a Designer role agent (no `web_fetch` permission), **When** the tool list is generated, **Then** `web_fetch` does not appear in the available tools.

---

### User Story 3 - Architecture Documentation (Priority: P3)

The architecture documentation and ADR are updated to reflect the new `web_fetch` capability, ensuring future developers understand the tool's purpose, behavior, and how it fits into the capability system.

**Why this priority**: Documentation is essential for maintainability but does not block feature delivery.

**Independent Test**: Review the updated ADR and architecture docs to confirm they accurately describe the `web_fetch` tool, its input/output contract, and its place in the capability registry.

**Acceptance Scenarios**:

1. **Given** the capability model ADR, **When** a developer reads it, **Then** `web_fetch` is listed among the built-in capabilities with a description of its purpose.
2. **Given** the internet search architecture doc, **When** a developer reads it, **Then** the `web_fetch` tool is documented alongside the search tools with its input/output contract and environment variables.

---

### Edge Cases

- What happens when the target URL returns a non-HTML content type (e.g., PDF, image, binary)?
  The system returns an error indicating the content type is not supported for text extraction.
- What happens when the target URL requires authentication (HTTP 401/403)?
  The system returns a transient error with a message indicating the page requires authentication.
- What happens when the target URL returns an empty page?
  The system returns an empty content string with a note that no content was extracted.
- What happens when the DNS resolution fails?
  The system returns a transient error indicating the domain could not be resolved.
- What happens when the page content is extremely large (>1 MB of text)?
  The content is truncated at a configurable maximum (default 100 KB of extracted text) and the response indicates truncation occurred.
- What happens when the URL uses a non-HTTP scheme (e.g., `ftp://`, `file://`)?
  The system rejects it with an input validation error — only `http://` and `https://` are accepted.
- What happens when the URL resolves to a private/reserved IP address (e.g., `http://internal-service.local`, `http://169.254.169.254/metadata`)?
  The system blocks the request with an error indicating that private/internal addresses are not allowed (SSRF protection).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST provide a `web_fetch` tool that accepts a URL and returns the page content converted to Markdown format, optimized for LLM consumption (compact, structured, minimal token usage).
- **FR-002**: The system MUST convert HTML to Markdown, preserving meaningful structure: headings (`#`), links (`[text](url)`), tables (`| col |`), lists (`- item`), code blocks, and paragraphs. Scripts, styles, navigation, and ads MUST be stripped.
- **FR-003**: The system MUST follow HTTP redirects automatically (up to a reasonable limit) and return the final page content.
- **FR-004**: The system MUST enforce a request timeout (default 15 seconds) to prevent agents from blocking on slow pages.
- **FR-005**: The system MUST truncate extracted content that exceeds the maximum allowed size (default 100 KB of text), and include a truncation indicator in the response.
- **FR-016**: The system MUST enforce a maximum raw HTML download size of 5 MB. Downloads exceeding this limit MUST be aborted before conversion, and a transient error returned indicating the page is too large.
- **FR-006**: The system MUST reject URLs that do not use HTTP or HTTPS schemes.
- **FR-007**: The system MUST identify itself with a descriptive user-agent string.
- **FR-008**: The system MUST handle HTTP error status codes gracefully: 4xx errors as permanent failures (except 429 as transient), 5xx errors as transient failures.
- **FR-009**: The system MUST reject binary content types (images, video, PDF, octet-stream) with a descriptive error. Text-based content types (JSON, XML, CSV, plain text) MUST be returned as-is without Markdown conversion. Only HTML content MUST be converted to Markdown.
- **FR-015**: The system MUST block requests to private and reserved IP ranges to prevent SSRF attacks: localhost (127.0.0.0/8, ::1), private networks (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16), link-local (169.254.0.0/16, fe80::/10), and cloud metadata endpoints (169.254.169.254). The resolved IP address MUST be checked after DNS resolution (not just the hostname).
- **FR-010**: The system MUST register `web_fetch` as a platform permission in the control plane.
- **FR-011**: The system MUST assign the `web_fetch` permission to the Analyst and Developer pre-seeded roles.
- **FR-012**: The system MUST update the capability model ADR to include `web_fetch` in the built-in capability list.
- **FR-013**: The system MUST update the internet search architecture document to cover the `web_fetch` tool.
- **FR-014**: The system MUST include unit tests for HTML-to-Markdown conversion covering common page structures (tables, lists, nested elements, scripts/styles stripped, links preserved).

### Key Entities

- **WebFetchCapability**: A capability that fetches a URL and returns content converted to Markdown. Inputs: URL (required), maximum content length. Outputs: Markdown content, final URL (after redirects), content type, truncation flag.
- **Platform Permission — `web_fetch`**: A new entry in the permission catalog (category: "Operational") that gates access to the `web_fetch` tool.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An agent can retrieve and read the full text content of any public web page within 15 seconds.
- **SC-002**: Extracted Markdown preserves the structure of the original page (tables render as Markdown tables, headings use `#` notation, links are preserved, lists are formatted) while being significantly more compact than raw HTML.
- **SC-003**: Content truncation at the size limit produces a coherent partial result (not cut mid-word or mid-sentence where feasible).
- **SC-004**: Only agents with the `web_fetch` permission can see and use the tool — others cannot.
- **SC-005**: Architecture documentation is updated and accurately reflects the new capability within the existing documentation structure.

## Assumptions

- The `web_fetch` tool targets public web pages. Pages behind authentication (login walls) are out of scope — the tool reports an error for 401/403 responses.
- JavaScript-rendered content (SPAs) is out of scope for the initial implementation. The tool fetches the raw HTML response and extracts text from it.
- The tool does not cache responses. Each call fetches fresh content.
- HTML-to-Markdown conversion should use a streaming approach for memory efficiency. The `fast_html2md` crate (built on Cloudflare's `lol_html`) is a strong candidate — it uses only 5-6 KB of memory regardless of input size and correctly extracts content across diverse page structures. For article-heavy pages, `dom_smoothie` (Rust port of Mozilla Readability.js) can optionally strip boilerplate (nav, ads, footers) before conversion.
- The Analyst and Developer roles are the appropriate default recipients of `web_fetch` permission, matching the pattern where Analyst has `internet_search` and Developer has `file_read`.

## Clarifications

### Session 2026-02-28

- Q: Should the tool block requests to private/reserved IP ranges to prevent SSRF? → A: Yes — block localhost, private networks, link-local, and cloud metadata IPs. Check resolved IP after DNS resolution.
- Q: What should the maximum raw HTML download size be before conversion? → A: 5 MB — covers 99%+ of real-world pages while preventing memory/bandwidth abuse.
- Q: How should the tool handle non-HTML text content types (JSON, XML, CSV, plain text)? → A: Return them as-is without Markdown conversion. Only reject truly binary types.

## Out of Scope

- JavaScript rendering / headless browser execution
- PDF, image, or binary file content extraction
- Page caching or deduplication
- Authentication (cookies, sessions, API keys) for target pages
- Rate limiting of fetch requests (operators control this via role permissions)
