# Contract: gRPC-Web Transport Layer

**Feature**: 034-grpc-web-transport
**Date**: 2026-02-18
**Boundary**: Node Agent (Rust) <-> Control Plane (Scala) via HTTP/1.1 reverse proxy

## Contract Overview

This contract defines the gRPC-Web wire protocol behavior between the Rust node agent and the Scala control plane when communication passes through an HTTP/1.1 reverse proxy.

No new proto service methods are added. The existing `NodeEnrollmentService` and `ObservabilityService` RPCs are served over gRPC-Web in addition to native gRPC.

## Wire Protocol

### Request Format

| Header | Value | Required |
|--------|-------|----------|
| `Content-Type` | `application/grpc-web` or `application/grpc-web+proto` | Yes |
| `HTTP Method` | `POST` | Yes |
| `HTTP Version` | `HTTP/1.1` | Yes (downgraded by GrpcWebClientLayer) |
| `session-token` | `<session-token-value>` | For authenticated management RPCs |
| `x-grpc-web` | `1` | Optional (some clients send this) |

### Response Format

| Header | Value |
|--------|-------|
| `Content-Type` | `application/grpc-web` or `application/grpc-web+proto` |
| `grpc-status` | Standard gRPC status code (in trailers, encoded in body for gRPC-Web) |
| `grpc-message` | Error message (in trailers) |

### CORS Preflight

| Request Header | Value |
|----------------|-------|
| `Method` | `OPTIONS` |
| `Access-Control-Request-Method` | `POST` |
| `Access-Control-Request-Headers` | `content-type, x-grpc-web, x-user-agent, session-token` |

| Response Header | Value |
|-----------------|-------|
| `Access-Control-Allow-Origin` | `*` (or specific origin) |
| `Access-Control-Allow-Methods` | `POST, OPTIONS` |
| `Access-Control-Allow-Headers` | `content-type, x-grpc-web, x-user-agent, session-token` |
| `Access-Control-Expose-Headers` | `grpc-status, grpc-message` |
| `Access-Control-Allow-Credentials` | `true` |
| `Access-Control-Max-Age` | `1800` |

## Service Method Compatibility

### NodeEnrollmentService

| RPC | Type | gRPC-Web Support | Status |
|-----|------|-------------------|--------|
| `CreateEnrollmentToken` | Unary | Supported | Implemented |
| `ListEnrollmentTokens` | Unary | Supported | Implemented |
| `RevokeEnrollmentToken` | Unary | Supported | Implemented |
| `EnrollNode` | Unary | Supported | Implemented |
| `UnenrollNode` | Unary | Supported | Implemented |
| `ListEnrolledNodes` | Unary | Supported | Implemented |
| `RotateCredential` | Unary | Supported | Unimplemented |
| `RevokeCredential` | Unary | Supported | Unimplemented |

### ObservabilityService

| RPC | Type | gRPC-Web Support | Status |
|-----|------|-------------------|--------|
| `Heartbeat` | Unary | Supported | Implemented |
| `ReportEvent` | Unary | Supported | Unimplemented |
| `StreamEvents` | Client-streaming | Not supported (use `ReportEvent` per-event) | Unimplemented |
| `GetNodeStatus` | Unary | Supported | Unimplemented |
| `GetFleetStatus` | Unary | Supported | Unimplemented |
| `SubscribeFleetStatus` | Server-streaming | Supported | Unimplemented |

## Contract Tests

### CT-001: Unary RPC over gRPC-Web
- **Given** a control plane serving gRPC-Web
- **When** a client sends `EnrollNode` with `Content-Type: application/grpc-web`
- **Then** the response has `Content-Type: application/grpc-web` and contains valid enrollment data

### CT-002: CORS Preflight
- **Given** a control plane serving gRPC-Web
- **When** a client sends an OPTIONS request to a gRPC service path
- **Then** the response includes correct CORS headers (Allow-Origin, Allow-Methods, Allow-Headers)

### CT-003: Session Authentication over gRPC-Web
- **Given** a control plane serving gRPC-Web
- **When** a client sends `CreateEnrollmentToken` with `session-token` header via gRPC-Web
- **Then** the session is validated and the token is created

### CT-004: Invalid Content Type
- **Given** a control plane serving gRPC-Web
- **When** a client sends a request to a gRPC path with `Content-Type: application/json`
- **Then** the server responds with 415 Unsupported Media Type

### CT-005: REST Endpoint Unaffected
- **Given** a control plane serving gRPC-Web + REST on the same port
- **When** a REST client calls `GET /api/health`
- **Then** the response is 200 OK with the standard health response
