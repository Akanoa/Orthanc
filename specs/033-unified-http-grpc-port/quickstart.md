# Quickstart: Unified HTTP/gRPC Port

## Prerequisites

- JDK 21+
- sbt 1.10+
- PostgreSQL running (for control plane)
- `orthanc-agent` binary (for gRPC client testing)

## Verification Scenarios

### Scenario 1: REST endpoint on unified port

```bash
# Start the control plane (single port)
cd control-plane && sbt run

# Verify REST works
curl http://localhost:8080/health
# Expected: {"status":"healthy","service":"orthanc-control-plane","version":"0.1.0"}

curl http://localhost:8080/version
# Expected: {"version":"0.1.0","gitCommitHash":"...","scalaVersion":"3.3.4",...}
```

### Scenario 2: gRPC endpoint on same port

```bash
# Verify gRPC works on the same port (requires grpcurl)
grpcurl -plaintext localhost:8080 list
# Expected: lists NodeEnrollmentService, ObservabilityService

grpcurl -plaintext localhost:8080 grpc.reflection.v1alpha.ServerReflection/ServerReflectionInfo
# Expected: reflection response
```

### Scenario 3: Node agent enrollment on unified port

```bash
# Enroll a node agent against the unified port
ORTHANC_ENROLL_TOKEN="tok_..." orthanc-agent enroll --control-plane-url http://localhost:8080
# Expected: enrollment succeeds on the same port as REST
```

### Scenario 4: Concurrent REST + gRPC

```bash
# In terminal 1: continuous REST polling
while true; do curl -s http://localhost:8080/health; sleep 0.1; done

# In terminal 2: gRPC heartbeat
orthanc-agent run --control-plane-url http://localhost:8080
# Expected: both work without interference
```

### Scenario 5: Deprecated config warning

```bash
# Set the old gRPC port env var
ORTHANC_GRPC_PORT=9090 sbt run
# Expected: warning log "Deprecated config 'orthanc.grpc' detected; gRPC is now served on the HTTP port. Remove ORTHANC_GRPC_HOST/ORTHANC_GRPC_PORT from your configuration."
# Expected: application starts normally, serving everything on port 8080
```

### Scenario 6: Graceful shutdown

```bash
# Start the server, then send SIGTERM
sbt run &
sleep 5
kill $!
# Expected: "Shutting down Orthanc control-plane..." log, clean exit
```

## Configuration (after migration)

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_HTTP_HOST` | Bind address for all traffic (REST + gRPC) | `0.0.0.0` |
| `ORTHANC_HTTP_PORT` | Port for all traffic (REST + gRPC) | `8080` |

**Removed**:
- `ORTHANC_GRPC_HOST` (deprecated, ignored with warning)
- `ORTHANC_GRPC_PORT` (deprecated, ignored with warning)
