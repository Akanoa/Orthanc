# Quickstart: gRPC-Web Transport

**Feature**: 034-grpc-web-transport
**Date**: 2026-02-18

## Prerequisites

- Control plane running locally (`sbt run` or staged binary)
- Node agent built (`cargo build` in `node-agent/`)
- Optional: nginx or similar HTTP/1.1 reverse proxy for integration testing

## Scenario 1: Enrollment via gRPC-Web (Local, No Proxy)

1. Start the control plane:
   ```bash
   cd control-plane
   sbt run
   # Logs: "Orthanc control-plane started on http://0.0.0.0:8080 (REST + gRPC-Web on single port)"
   ```

2. Create an enrollment token (REST API):
   ```bash
   curl -X POST http://localhost:8080/api/v1/projects/{project-id}/enrollment-tokens \
     -H "Cookie: session-token=<your-session>" \
     -H "Content-Type: application/json" \
     -d '{"label": "test-node", "usageMode": "SINGLE_USE"}'
   ```

3. Enroll the node agent (gRPC-Web transport):
   ```bash
   cd node-agent
   cargo run -- enroll \
     --control-plane-url http://localhost:8080 \
     --token <token-secret> \
     --hostname test-node
   ```

4. Verify enrollment succeeded:
   ```bash
   cargo run -- status
   # Should show enrolled project with credentials
   ```

## Scenario 2: Enrollment via gRPC-Web (Through HTTP/1.1 Proxy)

1. Start nginx as HTTP/1.1 reverse proxy:
   ```nginx
   server {
       listen 9090;
       location / {
           proxy_pass http://localhost:8080;
           proxy_http_version 1.1;
           proxy_set_header Host $host;
           proxy_set_header X-Real-IP $remote_addr;
       }
   }
   ```

2. Enroll through the proxy:
   ```bash
   cargo run -- enroll \
     --control-plane-url http://localhost:9090 \
     --token <token-secret> \
     --hostname test-node
   ```

3. Verify enrollment works identically to direct connection.

## Scenario 3: Heartbeat via gRPC-Web

1. After successful enrollment, start the agent:
   ```bash
   cargo run -- run --heartbeat-interval 5
   ```

2. Verify heartbeats reach the control plane (check control plane logs for heartbeat receipt).

## Scenario 4: REST Endpoints Unaffected

1. With gRPC-Web enabled, verify REST still works:
   ```bash
   curl http://localhost:8080/api/health
   # Should return 200 OK

   curl http://localhost:8080/api/v1/accounts/me
   # Should return account info (with valid session)
   ```

## Validation Checklist

- [ ] Enrollment completes via gRPC-Web (direct)
- [ ] Enrollment completes via gRPC-Web (through HTTP/1.1 proxy)
- [ ] Heartbeat loop runs successfully via gRPC-Web
- [ ] REST health endpoint returns 200
- [ ] REST API endpoints return expected responses
- [ ] Existing e2e tests pass without modification
