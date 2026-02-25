# Research: Node-Agent AI Chat Execution

## Decision 1: gRPC Communication Pattern

**Decision**: Bidirectional streaming RPC on a new `ChatExecutionService`

**Rationale**: The node agent initiates all connections to the control plane (node→CP direction) — this works through NATs and firewalls. A bidirectional stream allows the CP to push task assignments and the node to push tokens back in real time over a single persistent connection. Unary-per-token would be too chatty (~1000 RPCs per response). Server-streaming (CP→node for tasks) + client-streaming (node→CP for tokens) would require correlating two separate streams.

**Alternatives considered**:
- **Unary RPC per token**: Rejected — too much overhead for real-time streaming
- **Two separate streams (server + client)**: Rejected — more complex, requires cross-stream correlation
- **Heartbeat directive mechanism**: Rejected — heartbeat interval introduces latency (seconds)
- **CP connects to node-agent gRPC server**: Rejected — nodes may be behind NAT, reverses connection model
- **Reuse TaskService/ExecutionService protos**: Rejected — those are designed for full Uruk process model (complex checkpoint/spawn protocol), overkill for simple chat delegation

## Decision 2: New Proto Service vs Extending Existing

**Decision**: New `ChatExecutionService` proto in `proto/orthanc/uruk/v1/uruk_chat.proto`

**Rationale**: The existing `ObservabilityService` handles heartbeat only. `TaskService` and `ExecutionService` are designed for the full Uruk process model with fencing tokens, checkpoints, and spawn trees — far more complex than needed. A dedicated lightweight chat service keeps the scope minimal and doesn't interfere with future Uruk implementation.

**Alternatives considered**:
- **Extend ObservabilityService with chat methods**: Rejected — mixes concerns (health monitoring vs task execution)
- **Implement full TaskService for chat**: Rejected — premature abstraction, would need to implement checkpoint/fencing/spawn machinery that's out of scope

## Decision 3: HTTP Client for Rust AI Provider Calls

**Decision**: `reqwest` with async streaming response support

**Rationale**: reqwest is the de facto Rust HTTP client, already uses tokio (matching the node agent's runtime). It supports streaming response bodies via `bytes_stream()` which is needed for SSE/NDJSON parsing from AI providers. The node agent currently has no HTTP client dependency — this is the first outbound HTTP feature.

**Alternatives considered**:
- **hyper directly**: Rejected — too low-level for HTTP client use, reqwest wraps it with a better API
- **ureq (blocking)**: Rejected — doesn't fit the async tokio architecture
- **surf**: Rejected — less mature ecosystem, less community support

## Decision 4: Per-Project Chat Channel Streams

**Decision**: One ChatChannel bidirectional stream per enrolled project (consistent with per-project heartbeat loops)

**Rationale**: The node agent already manages per-project mTLS channels and heartbeat loops. Adding a per-project chat channel maintains the same isolation model. Each project has its own credentials, so the mTLS identity inherently scopes the stream.

**Alternatives considered**:
- **Single global chat channel per node**: Rejected — would need explicit project scoping in messages, doesn't match existing per-project credential model

## Decision 5: AI Provider Adapter Architecture in Rust

**Decision**: Trait-based adapter pattern mirroring the Scala `AiChatAdapter` trait, with one implementation per provider type

**Rationale**: The Scala side has 6 adapters (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI, OpenAI Compatible) sharing a common trait. The Rust side should mirror this exactly to ensure identical behavior. The trait interface: `build_url`, `build_auth_headers`, `build_request_body`, `parse_token_from_line`, `is_done`.

**Alternatives considered**:
- **Single generic adapter with config**: Rejected — providers have genuinely different URL patterns, auth mechanisms, and response formats that can't be parameterized cleanly
- **Implement only OpenAI-compatible**: Rejected — SC-002 requires all 6 provider types to work

## Decision 6: Chat Channel Lifecycle

**Decision**: Chat channel opens when node daemon starts (alongside heartbeat), stays open persistently, reconnects on failure with backoff

**Rationale**: The heartbeat loop already has reconnection logic with exponential backoff. The chat channel should follow the same pattern. Opening the channel at daemon start (not on-demand) ensures the CP knows which nodes are available for chat before any user interaction.

**Alternatives considered**:
- **Open channel on-demand (when first chat task arrives)**: Rejected — CP wouldn't know which nodes are ready; adds latency to first message
