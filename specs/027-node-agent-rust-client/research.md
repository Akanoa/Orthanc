# Research: 027 — Node Agent Rust Client

## R1: gRPC Client Framework (tonic mTLS)

**Decision**: tonic 0.14 with `tls-ring` feature flag

**Rationale**:
- ADR-0002 mandates tonic + prost for Rust gRPC
- tonic 0.14 has first-class rustls support via `tls-ring` feature
- `ClientTlsConfig` provides `.ca_certificate()` + `.identity()` for mTLS
- `Certificate::from_pem()` and `Identity::from_pem()` load PEM files directly
- rustls is pure Rust — no C dependency, cross-compiles cleanly to Linux + macOS

**Alternatives considered**:
- `tls-aws-lc` — only needed for FIPS compliance, unnecessary here
- `native-tls` — not natively supported by tonic (requires third-party `tonic-tls` crate)
- `tls-native-roots` — uses system CA store; we want explicit CA cert per project instead

**Key API pattern**:
```rust
let tls = ClientTlsConfig::new()
    .ca_certificate(Certificate::from_pem(ca_pem))
    .identity(Identity::from_pem(client_cert, client_key));
let channel = Channel::from_shared(url)?.tls_config(tls)?.connect().await?;
```

## R2: Proto Codegen (tonic-build)

**Decision**: tonic-build 0.14 in `build.rs`, referencing repo root `proto/` directory

**Rationale**:
- tonic-build 0.14 is version-matched to tonic 0.14
- `proto_path` can point to relative `../proto` from the `node-agent/` crate
- Generated code goes to `OUT_DIR` (not committed to git)
- Only two proto files needed: `node_enrollment.proto` and `uruk_observability.proto`
- google/protobuf well-known types are bundled with prost-types

**Alternatives considered**:
- Shared proto crate — overkill for a single consumer; revisit when multiple Rust crates exist
- Pre-generated code committed to git — rejected per project convention (control-plane gitignores generated ScalaPB)

**build.rs pattern**:
```rust
fn main() -> Result<(), Box<dyn std::error::Error>> {
    tonic_build::configure()
        .build_server(false) // client only
        .compile_protos(
            &[
                "../proto/orthanc/enrollment/v1/node_enrollment.proto",
                "../proto/orthanc/uruk/v1/uruk_observability.proto",
            ],
            &["../proto"],
        )?;
    Ok(())
}
```

## R3: Async Runtime (Tokio)

**Decision**: tokio 1 with `full` feature set

**Rationale**:
- ADR-0002 mandates Tokio as async runtime
- `full` feature includes: rt-multi-thread, io, net, time, signal, sync, fs, macros
- `tokio::signal::unix::signal(SignalKind::terminate())` for SIGTERM handling on unix
- `tokio::select!` for combining heartbeat interval + shutdown signal + reconnect

**Alternatives considered**:
- Minimal feature set — would need to manually list rt, net, time, signal, macros anyway; `full` is simpler

## R4: CLI Framework (clap)

**Decision**: clap 4 with `derive` feature

**Rationale**:
- Derive macro provides type-safe argument parsing with minimal boilerplate
- Subcommand pattern (`enroll`, `run`, `status`) maps directly to clap's `#[derive(Subcommand)]`
- Environment variable fallback built-in via `#[arg(env = "ORTHANC_ENROLL_TOKEN")]`

**Alternatives considered**:
- clap builder API — more verbose, no advantage for this use case
- argh — lighter but less ecosystem support, no env var integration

## R5: Structured Logging (tracing)

**Decision**: tracing 0.1 + tracing-subscriber 0.3 with `env-filter` feature

**Rationale**:
- De-facto Rust standard for structured, async-aware logging
- `env-filter` allows `RUST_LOG=info` or `--log-level` to control verbosity
- JSON output via `tracing-subscriber::fmt::json()` for production
- Integrates with tokio tracing spans for request correlation

**Alternatives considered**:
- log + env_logger — no structured output, no async span support
- slog — less ecosystem adoption, more complex API

## R6: Reconnection Strategy

**Decision**: Custom exponential backoff loop with jitter, no external crate

**Rationale**:
- The reconnection logic is simple: retry interval = min(2^attempt * 1s, 60s) ± 20% jitter
- No external crate needed — `tokio::time::sleep` + `rand` (or simple XorShift) suffices
- tonic `Channel` can be lazily connected; a new `Channel::connect()` on each retry
- Connection health is detected by heartbeat RPC failure (gRPC status UNAVAILABLE/DEADLINE_EXCEEDED)

**Alternatives considered**:
- `backoff` crate — adds a dependency for 15 lines of logic
- `tower::retry` — works at the tower layer but harder to control per-project lifecycle
- tonic built-in reconnect — `Endpoint::connect_lazy()` reconnects automatically but doesn't give us control over backoff timing or per-project state transitions

## R7: Credential File I/O

**Decision**: Direct `std::fs` with unix permissions via `std::os::unix::fs::PermissionsExt`

**Rationale**:
- PEM files are small (2-4KB each) — no need for async I/O
- `std::fs::set_permissions` with mode `0o600` for private keys, `0o700` for directories
- `serde_json` for enrollment.json serialization/deserialization
- `.bak` rotation: rename existing files before writing new ones (atomic per-file via `std::fs::rename`)

**Alternatives considered**:
- tokio::fs — unnecessary for small files written once at enrollment
- directories crate — for XDG base dirs; overkill when we use `~/.orthanc/credentials` with a CLI override

## R8: Protoc Binary for CI

**Decision**: Use `protoc` from CI image or install via `apt`/`brew`; tonic-build requires protoc

**Rationale**:
- tonic-build shells out to `protoc` for proto compilation
- CI images (Ubuntu/Alpine) can `apt-get install -y protobuf-compiler` or use pre-built binary
- On macOS dev machines: `brew install protobuf`
- No vendored protoc — keep build simple

**Alternatives considered**:
- `protobuf-src` crate — compiles protoc from source; slow, unnecessary
- `prost-build` without protoc — prost-build 0.14 still requires protoc for full proto3 support
