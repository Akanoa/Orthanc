# Environment Variables

All environment variables used by Orthanc components. Variables without a default are required (or conditionally required as noted).

## Control Plane

### HTTP Server

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_HTTP_HOST` | HTTP server bind address (serves both REST and gRPC enrollment) | `0.0.0.0` |
| `ORTHANC_HTTP_PORT` | HTTP server port | `8080` |
| `ORTHANC_SHUTDOWN_TIMEOUT` | Graceful shutdown timeout | `30s` |

### Database (PostgreSQL)

| Variable | Description | Default |
|----------|-------------|---------|
| `POSTGRESQL_ADDON_HOST` | PostgreSQL host | `localhost` |
| `POSTGRESQL_ADDON_PORT` | PostgreSQL port | `5432` |
| `POSTGRESQL_ADDON_DB` | PostgreSQL database name | `orthanc` |
| `POSTGRESQL_ADDON_USER` | PostgreSQL user | `postgres` |
| `POSTGRESQL_ADDON_PASSWORD` | PostgreSQL password | `postgres` |

> The `POSTGRESQL_ADDON_*` naming follows the Clever Cloud convention for PostgreSQL add-ons.

### WebAuthn (Passkey Authentication)

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_WEBAUTHN_RP_ID` | WebAuthn Relying Party ID | `localhost` |
| `ORTHANC_WEBAUTHN_RP_NAME` | WebAuthn Relying Party display name | `Orthanc` |

### Certificate Authority (Node mTLS)

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_CA_KEY_PATH` | Path to CA private key PEM file | `./ca-key.pem` |
| `ORTHANC_CA_CERT_PATH` | Path to CA certificate PEM file | `./ca-cert.pem` |
| `ORTHANC_CA_KEY` | Inline CA private key PEM content (takes precedence over file path) | — |
| `ORTHANC_CA_CERT` | Inline CA certificate PEM content (takes precedence over file path) | — |

### gRPC Server (mTLS)

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_GRPC_HOST` | gRPC server bind address | `0.0.0.0` |
| `ORTHANC_GRPC_PORT` | gRPC server port (mTLS, node-facing) | `4040` |
| `ORTHANC_GRPC_SERVER_NAME` | TLS server name for the gRPC certificate | `localhost` |

### Node Staleness Detection

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_STALENESS_THRESHOLD` | Duration after the last heartbeat before an ACTIVE node is marked STALE | `5 minutes` |
| `ORTHANC_STALENESS_SWEEP_INTERVAL` | How often the staleness sweep runs | `1 minute` |

> Values use HOCON duration syntax (e.g., `5 minutes`, `30s`, `500ms`).

### Pekko Cluster

| Variable | Description | Default |
|----------|-------------|---------|
| `PEKKO_REMOTE_HOSTNAME` | Pekko Artery canonical hostname (used for cluster node identity) | `127.0.0.1` |
| `PEKKO_REMOTE_PORT` | Pekko Artery canonical port | `25520` |
| `PEKKO_CLUSTER_SEED_NODES` | Comma-separated list of seed node addresses | `pekko://orthanc-control-plane@127.0.0.1:25520` |

> For single-instance deployments the defaults work out of the box (self-join). For multi-instance deployments, set `PEKKO_CLUSTER_SEED_NODES` to at least two stable nodes.

## Node Agent

### Core

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_CONTROL_PLANE_URL` | gRPC URL of the control plane | — |
| `ORTHANC_ENROLL_TOKEN` | Enrollment token for `enroll` command | — |
| `ORTHANC_CA_CERT` | Inline CA certificate PEM content (takes precedence over `--ca-cert` file path) | — |
| `ORTHANC_CREDENTIAL_DIR` | Directory for storing enrollment credentials | `~/.orthanc` |
| `ORTHANC_HEALTH_PORT` | HTTP liveness probe port (for hosting provider health checks) | `8080` |
| `ORTHANC_LOG_FORMAT` | Log output format (`text` or `json`) | `text` |
| `ORTHANC_AGENT_BIN` | Path to the `orthanc-agent` binary (used by enrollment script) | `orthanc-agent` |

### Internet Search

| Variable | Description | Default |
|----------|-------------|---------|
| `SEARCH_PROVIDER` | Search backend to use: `brave`, `duckduckgo`, or `searxng` | Auto-detect (Brave if API key set, else DuckDuckGo) |
| `BRAVE_SEARCH_API_KEY` | Brave Search API key (from https://api.search.brave.com) | — |

> DuckDuckGo may be rate-limited on datacenter IPs. Brave Search is recommended for cloud-hosted nodes.

### Enrollment Entrypoint Script

The script `node-agent/scripts/enrollment.sh` conditionally enrolls the node agent using environment variables. It is intended to run before the daemon starts (e.g., in a container entrypoint or init script):

- If `ORTHANC_ENROLL_TOKEN` is set and non-empty, the script attempts enrollment via `orthanc-agent enroll`.
- If `ORTHANC_ENROLL_TOKEN` is unset or empty, the script does nothing.
- Enrollment failure is logged but does not cause a non-zero exit.

```bash
ORTHANC_ENROLL_TOKEN="tok_..." ORTHANC_CONTROL_PLANE_URL="https://..." enrollment.sh
```
