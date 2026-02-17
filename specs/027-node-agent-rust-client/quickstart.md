# Quickstart: 027 — Node Agent Rust Client

## Prerequisites

- Rust stable toolchain (edition 2024, MSRV 1.85)
- `protoc` (Protocol Buffers compiler) installed:
  - macOS: `brew install protobuf`
  - Ubuntu/Debian: `apt-get install -y protobuf-compiler`
- A running control plane instance with gRPC on port 9090
- A CA certificate file (`ca-cert.pem`) for the control plane
- An enrollment token (created via the control plane REST API or gRPC)

## Build

```bash
cd node-agent
cargo build
```

## Enroll

```bash
# Enroll the agent to a project
cargo run -- enroll \
  --control-plane-url https://localhost:9090 \
  --token <your-enrollment-token> \
  --ca-cert /path/to/ca-cert.pem

# Verify enrollment
ls ~/.orthanc/credentials/
# Should show a directory named with the project UUID
```

## Run

```bash
# Start the heartbeat daemon
cargo run -- run

# Or with custom settings
cargo run -- run \
  --heartbeat-interval 5 \
  --log-level debug
```

## Status

```bash
cargo run -- status
# Prints enrolled projects, connection state, last heartbeat
```

## Environment Variables

| Variable | Description | Used by |
|----------|-------------|---------|
| `ORTHANC_ENROLL_TOKEN` | Enrollment token (alternative to `--token`) | `enroll` |
| `ORTHANC_CONTROL_PLANE_URL` | Override control plane URL | `enroll`, `run` |
| `ORTHANC_CREDENTIAL_DIR` | Override credential directory | `enroll`, `run`, `status` |
| `RUST_LOG` | Log level filter (e.g., `info`, `debug`, `trace`) | all |

## Development

```bash
# Run tests
cargo test

# Lint
cargo clippy -- -D warnings

# Format
cargo fmt --check
```

## CI Integration

The integration tests require a running control plane with PostgreSQL.
See `.gitlab-ci.yml` for the CI job configuration. Integration tests
are skipped locally (gated by `#[cfg(feature = "integration")]` or
similar).
