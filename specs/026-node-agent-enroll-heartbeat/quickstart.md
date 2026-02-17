# Quickstart: Control-Plane gRPC Endpoints for Node Enrollment & Heartbeat

## Prerequisites

- JDK 21+
- sbt 1.10.7+
- PostgreSQL 16+ (running, with `orthanc` database)
- Bouncy Castle jars (pulled automatically by sbt)

## Build

```bash
cd control-plane
sbt compile
```

This generates ScalaPB message classes AND Pekko gRPC service handler traits from the proto files at `../proto/`.

## Run

```bash
cd control-plane
sbt run
```

The control plane starts two servers:
- **REST API**: `http://localhost:8080` (existing Tapir/Pekko HTTP endpoints)
- **gRPC API**: `http://localhost:9090` (new enrollment and heartbeat endpoints)

## Configuration

Environment variables (with defaults from `application.conf`):

| Variable | Default | Description |
|----------|---------|-------------|
| `ORTHANC_GRPC_HOST` | `0.0.0.0` | gRPC server bind address |
| `ORTHANC_GRPC_PORT` | `9090` | gRPC server port |
| `ORTHANC_CA_KEY_PATH` | `./ca-key.pem` | Path to CA private key (auto-generated if absent) |
| `ORTHANC_CA_CERT_PATH` | `./ca-cert.pem` | Path to CA certificate (auto-generated if absent) |

## Test

```bash
cd control-plane
sbt test
```

Tests include:
- **Unit tests**: Service logic (EnrollmentService, HeartbeatService, CertificateService)
- **Integration tests**: Full gRPC round-trip (EnrollNode, Heartbeat via generated client stubs)

## gRPC Client Testing (manual)

Using `grpcurl` (install from https://github.com/fullstorydev/grpcurl):

```bash
# List available services
grpcurl -plaintext localhost:9090 list

# Create an enrollment token (requires session auth — use metadata)
grpcurl -plaintext \
  -d '{"project_id": "<project-uuid>", "usage_mode": "TOKEN_USAGE_MODE_SINGLE_USE"}' \
  localhost:9090 orthanc.enrollment.v1.NodeEnrollmentService/CreateEnrollmentToken

# Enroll a node
grpcurl -plaintext \
  -d '{"token_secret": "<base64url-token>", "node_hostname": "test-node", "node_capacity": {"total_cpu_cores": 8, "total_ram_mb": 16384}}' \
  localhost:9090 orthanc.enrollment.v1.NodeEnrollmentService/EnrollNode

# Send a heartbeat
grpcurl -plaintext \
  -d '{"node_id": "<node-uuid>", "project_id": "<project-uuid>", "resource_usage": {"cpu_usage_percent": 45.2, "memory_used_mb": 4096}}' \
  localhost:9090 orthanc.uruk.v1.ObservabilityService/Heartbeat
```

## Key Architecture Notes

1. **gRPC server runs on a separate port** from REST to allow independent TLS configuration (mTLS for nodes vs session cookies for humans).
2. **Proto codegen is part of `sbt compile`** via the `PekkoGrpcPlugin`. Generated sources appear in `target/scala-3.3.4/src_managed/main/`.
3. **Self-signed CA**: On first startup, if no CA key/cert exists at the configured paths, the server generates a self-signed root CA and writes it to disk. This CA signs all node enrollment certificates.
4. **Enrollment flow**: Create token (REST or gRPC) → Give token to node operator → Node calls `EnrollNode` → Receives mTLS cert → Uses cert for `Heartbeat` calls.
