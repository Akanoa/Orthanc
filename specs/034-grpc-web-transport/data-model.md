# Data Model: gRPC-Web Transport

**Feature**: 034-grpc-web-transport
**Date**: 2026-02-18

## Overview

This feature is a transport-layer change. No new database entities, tables, or persistent data structures are introduced. The gRPC-Web protocol is handled entirely at the HTTP layer by pekko-grpc's `WebHandler` (server) and tonic-web's `GrpcWebClientLayer` (client).

## Configuration Entities

### Transport Mode (Node Agent)

The node agent's connection module gains awareness of gRPC-Web transport. This is a runtime configuration, not a persisted entity.

| Field | Type | Default | Description |
|-------|------|---------|-------------|
| `transport` | enum: `grpc-web`, `grpc-native` | `grpc-web` | Wire protocol for control plane communication |
| `control_plane_url` | string | (required) | Base URL of control plane |
| `ca_cert` | bytes | (optional) | CA certificate for TLS validation |

**Notes**:
- `grpc-web` uses HTTP/1.1 with `application/grpc-web` content type (works through any reverse proxy)
- `grpc-native` uses HTTP/2 with `application/grpc+proto` content type (requires end-to-end HTTP/2)
- Default is `grpc-web` because most production deployments sit behind HTTP/1.1 reverse proxies

### CORS Configuration (Control Plane)

CORS settings are provided by `WebHandler.defaultCorsSettings` and can be overridden via `pekko-http-cors` configuration. No database storage needed.

| Setting | Default | Description |
|---------|---------|-------------|
| `allowed-origins` | `*` | Origins permitted for gRPC-Web calls |
| `allowed-methods` | `POST, OPTIONS` | HTTP methods for gRPC-Web |
| `allow-credentials` | `true` | Whether credentials (cookies, auth headers) are allowed |
| `max-age` | `1800` | Preflight cache duration in seconds |

## Existing Entities (Unchanged)

The following entities are used by gRPC services but are not modified by this feature:

- **EnrollmentToken**: Used by `EnrollNode` RPC (unary, works over gRPC-Web as-is)
- **NodeRegistration**: Used by enrollment and heartbeat RPCs (unary, works over gRPC-Web as-is)
- **Session**: Used by `GrpcSessionInterceptor` via `session-token` metadata header (works over gRPC-Web as-is, metadata becomes HTTP headers)
