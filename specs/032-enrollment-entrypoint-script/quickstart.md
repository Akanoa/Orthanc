# Quickstart: Enrollment Entrypoint Script

## Prerequisites

- `orthanc-agent` binary in PATH
- A running control plane instance (for enrollment)

## Usage Scenarios

### Scenario 1: First Boot with Enrollment Token

```sh
export ORTHANC_ENROLL_TOKEN="tok_abc123..."
export ORTHANC_CONTROL_PLANE_URL="https://control.example.com:50051"
export ORTHANC_HEALTH_PORT=8080

./node-agent/scripts/enrollment.sh
```

Expected output:
```
[orthanc-enrollment] attempting enrollment...
[orthanc-enrollment] enrollment succeeded
[orthanc-enrollment] starting agent daemon...
```

### Scenario 2: Restart Without Token (Already Enrolled)

```sh
# ORTHANC_ENROLL_TOKEN is NOT set
export ORTHANC_HEALTH_PORT=8080

./node-agent/scripts/enrollment.sh
```

Expected output:
```
[orthanc-enrollment] enrollment skipped: ORTHANC_ENROLL_TOKEN not set
[orthanc-enrollment] starting agent daemon...
```

### Scenario 3: Enrollment Failure (Invalid Token)

```sh
export ORTHANC_ENROLL_TOKEN="invalid_token"
export ORTHANC_CONTROL_PLANE_URL="https://control.example.com:50051"

./node-agent/scripts/enrollment.sh
```

Expected output:
```
[orthanc-enrollment] attempting enrollment...
[orthanc-enrollment] enrollment failed (exit code 1), continuing to start daemon
[orthanc-enrollment] starting agent daemon...
```

### Scenario 4: Container Entrypoint (Dockerfile)

```dockerfile
FROM rust:1-slim AS builder
# ... build orthanc-agent ...

FROM debian:bookworm-slim
COPY --from=builder /usr/local/bin/orthanc-agent /usr/local/bin/
COPY node-agent/scripts/enrollment.sh /usr/local/bin/enrollment.sh
RUN chmod +x /usr/local/bin/enrollment.sh

ENTRYPOINT ["enrollment.sh"]
```

Deploy with:
```sh
docker run -e ORTHANC_ENROLL_TOKEN="tok_abc..." \
           -e ORTHANC_CONTROL_PLANE_URL="https://control.example.com:50051" \
           -e ORTHANC_HEALTH_PORT=8080 \
           orthanc-agent
```

## Environment Variables

| Variable | Required | Purpose |
|----------|----------|---------|
| `ORTHANC_ENROLL_TOKEN` | No | If set, triggers enrollment attempt |
| `ORTHANC_CONTROL_PLANE_URL` | Only if enrolling | Control plane gRPC URL |
| `ORTHANC_CA_CERT` | No | Inline CA certificate PEM |
| `ORTHANC_CREDENTIAL_DIR` | No | Override credential directory (default: `~/.orthanc/credentials`) |
| `ORTHANC_HEALTH_PORT` | No | Health endpoint port (default: `8080`) |
| `ORTHANC_LOG_FORMAT` | No | Log format: `text` or `json` (default: `text`) |
