# Quickstart: Node Agent Liveness Probe

**Feature**: 031-node-agent-liveness-probe

## Running the Agent with Health Check

```bash
# Default: health endpoint on port 8080
orthanc-agent run

# Custom port
orthanc-agent run --health-port 3000

# Via environment variable (useful for PaaS)
ORTHANC_HEALTH_PORT=3000 orthanc-agent run
```

## Verifying the Liveness Probe

```bash
# Basic check
curl -v http://localhost:8080/
# Expected: HTTP/1.1 200 OK, body: OK

# Any HTTP method works
curl -X POST http://localhost:8080/
# Expected: HTTP/1.1 200 OK

# Non-root paths return 404
curl -v http://localhost:8080/health
# Expected: HTTP/1.1 404 Not Found
```

## Hosting Provider Configuration

Configure your hosting provider's health check to:
- **Protocol**: HTTP
- **Port**: The value of `--health-port` (default `8080`)
- **Path**: `/`
- **Expected status**: `200`
