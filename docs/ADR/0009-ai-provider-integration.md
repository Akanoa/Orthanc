# 0009: AI Provider Integration -- Custom Adapter Trait

**Status**: Accepted
**Date**: 2026-02-09

## Context

Orthanc orchestrates multiple AI agent providers: Claude Code,
Gemini, Mistral, Ollama, and potentially others. The constitution
mandates (Principle IV, Technology Agnosticism): "AI provider
integrations MUST implement a common adapter interface; no
provider-specific types may leak into orchestration logic."

Neither Rust nor Scala has official SDKs from major AI providers.
Both ecosystems require custom HTTP adapters.

Candidates evaluated:
- **Custom adapter trait + HTTP client**: Full control, provider
  types isolated behind trait boundary
- **langchain4j** (JVM): Too opinionated, couples to its own
  abstractions, violates Principle IV
- **Direct provider SDK/HTTP calls**: Leaks provider-specific types
  into orchestration logic

## Decision

**Custom adapter trait** with per-provider implementations:

- **Control plane (Scala)**: Adapter trait using sttp as the HTTP
  client. sttp is backend-agnostic with streaming support (SSE for
  AI responses).
- **Node agents (Rust)**: Adapter trait using reqwest as the HTTP
  client. Nodes call LLM providers directly for lower latency
  (no control plane bottleneck).

```
trait AgentProvider:
  def complete(prompt: Prompt): Future[Response]
  def stream(prompt: Prompt): Source[Chunk, _]
  def models(): Future[Seq[ModelInfo]]
```

Each provider (Anthropic, OpenAI, Google, Ollama) implements this
trait. Provider-specific types (API keys, model IDs, response
formats) are confined to the adapter implementation.

## Consequences

**What becomes easier:**
- Adding a new provider means implementing one trait -- no changes
  to orchestration logic
- Provider-specific concerns (auth, rate limiting, response parsing)
  are fully encapsulated
- Testing: mock adapters for unit tests, real adapters for integration
- Streaming (SSE) support via sttp/reqwest

**What becomes harder:**
- No official SDKs means maintaining custom HTTP adapters per provider
- SSE streaming parsing requires boilerplate for each provider's
  response format
- API changes from providers require adapter updates without SDK
  buffer

**Constitution compliance:**
- Principle IV: Provider-specific code isolated behind adapter trait.
  No Anthropic/OpenAI/etc. types in orchestration layer.
