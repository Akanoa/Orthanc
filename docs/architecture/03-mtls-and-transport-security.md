# mTLS and Transport Security

This document describes the mutual TLS (mTLS) architecture used for authenticated communication between node agents and the control plane. It covers the certificate hierarchy, the dual-port deployment model, and the end-to-end trust chain.

---

## Dual-Port Architecture

The control plane exposes two network listeners, each serving a distinct protocol with different security properties.

```
                         +----------------------------------+
                         |        Control Plane JVM          |
                         |                                   |
  Browser/REST --443--->  |  :8080  REST (Tapir) + health     |  <-- HTTP reverse proxy
  Node enroll  --443--->  |         + gRPC enrollment         |      (TLS by platform)
                         |         plain HTTP                |
                         |                                   |
  Node heartbeat 5526->  |  :4040  gRPC (native HTTP/2)      |  <-- Raw TCP redirection
                         |         in-app TLS termination    |      (no proxy)
                         |         mTLS: client cert required|
                         +----------------------------------+
```

**Port 8080 -- REST API + gRPC enrollment.** Serves the browser-facing REST API, Swagger UI, static assets, the health endpoint, and gRPC enrollment for node agents. Runs plain HTTP behind the platform reverse proxy (e.g. Clever Cloud), which handles TLS termination and presents a Let's Encrypt certificate on port 443. Enrollment requests arrive as gRPC-Web over HTTP/1.1; non-gRPC requests fall through to the REST handler.

**Port 4040 -- gRPC with mTLS.** Serves native gRPC (HTTP/2) for node agent heartbeat (and enrollment as a fallback). The control plane terminates TLS itself on this port, using an ephemeral server certificate signed by the Orthanc CA. Client certificates are required -- the TLS handshake rejects any client that does not present a certificate signed by the same CA.

On Clever Cloud, a TCP redirection maps an external port (e.g. 5526) directly to internal port 4040, bypassing the HTTP reverse proxy entirely. This preserves the raw TCP stream so that mTLS client certificates reach the application.

---

## Certificate Hierarchy

All certificates are signed by a single self-signed CA. No public certificate authorities are involved on the gRPC port.

```
Orthanc CA  (self-signed, EC P-256)
  Subject:  CN=Orthanc Dev CA, O=orthanc
  KeyUsage: keyCertSign, cRLSign
  Validity: 1 year
  Held by:  control plane (ca-key.pem + ca-cert.pem)
     |
     +-- Ephemeral server cert  (issued at each boot)
     |     Subject:  CN=orthanc-grpc-server, O=orthanc
     |     SAN:      DNS:<ORTHANC_GRPC_SERVER_NAME>
     |     KeyUsage: digitalSignature, keyEncipherment
     |     ExtKeyUsage: serverAuth
     |     BasicConstraints: CA:FALSE
     |     Validity: 90 days
     |     Held by:  control plane (in-memory only)
     |
     +-- Node client cert  (issued during enrollment)
           Subject:  CN=node-<nodeId>, OU=project-<projectId>, O=orthanc
           KeyUsage: digitalSignature
           Validity: 90 days
           Held by:  node agent (~/.orthanc/credentials/<project>/)
```

### CA Certificate

The Orthanc CA is a self-signed EC P-256 certificate with `BasicConstraints: CA:TRUE`. It exists solely to sign server and client certificates within the Orthanc deployment. The CA key and cert are loaded by `CertificateService` at startup from files (`ca-key.pem`, `ca-cert.pem`) or inline environment variables (`ORTHANC_CA_KEY`, `ORTHANC_CA_CERT`).

### Ephemeral Server Certificate

At startup, `CertificateService.buildGrpcSslContext(serverName)` generates a fresh EC P-256 keypair and issues a server certificate signed by the CA. The certificate includes a Subject Alternative Name (SAN) DNS entry matching the configured server name (e.g. `orthanc.laforge.works`). The server name value is sanitized (trimmed, surrounding quotes stripped) before being embedded. This certificate is never written to disk -- it lives only in the JVM `SSLContext`. Node agents trust it because they hold a copy of the CA certificate (received during enrollment).

### Node Client Certificates

During enrollment, `CertificateService.issueCertificate()` generates a per-node EC P-256 keypair and signs a client certificate. The certificate, private key, and CA certificate are returned to the node agent in the `EnrollNodeResponse`. The control plane stores only the certificate serial and SHA-256 fingerprint in the `node_credentials` database table -- the private key is never retained server-side.

---

## Enrollment Flow

Enrollment uses port 8080 via gRPC-Web through the platform reverse proxy. No client certificate is required -- authentication is token-based. The node agent uses bundled Mozilla root certificates (via `webpki-roots`) to verify the platform's Let's Encrypt certificate.

```
Node Agent                                Control Plane (:8080)
    |                                          |
    |-- EnrollNodeRequest(token) ------------>|   gRPC-Web over HTTPS
    |   (no client cert, token-in-body auth)   |   (TLS by reverse proxy)
    |                                          |
    |   Validates token (SHA-256 hash lookup)  |
    |   Generates node keypair (EC P-256)      |
    |   Issues client cert signed by CA        |
    |                                          |
    |<-- EnrollNodeResponse ------------------|
    |    +- client_certificate  (PEM bytes)    |
    |    +- client_private_key  (PEM bytes)    |
    |    +- ca_certificate      (PEM bytes)    |
    |                                          |
    Stores in ~/.orthanc/credentials/<project>/
      +- client-cert.pem
      +- client-key.pem
      +- ca-cert.pem
      +- enrollment.json (node_id, project_id, url)
```

The enrollment token is a one-time secret (or multi-use, depending on configuration). The raw token is hashed with SHA-256 before storage, so the control plane never holds the cleartext token after creation.

**Important:** The `ORTHANC_CA_CERT` environment variable is *not* used for enrollment TLS verification. It contains the internal Orthanc CA certificate, which is irrelevant for verifying the platform's public TLS certificate. The node agent uses bundled Mozilla roots instead.

---

## Heartbeat mTLS Handshake

After enrollment, the node agent connects to the gRPC port (4040) using native gRPC over HTTP/2 with mutual TLS. The connection uses `ORTHANC_GRPC_URL` (e.g. `https://orthanc.laforge.works:5526`), which is separate from the enrollment URL.

```
Node Agent                                Control Plane (:4040)
    |                                          |
    |-- TLS ClientHello ---------------------->|
    |                                          |
    |<-- ServerHello + ephemeral server cert --|
    |                                          |
    |  Verifies server cert using stored       |
    |  ca-cert.pem (SAN must match hostname)   |
    |                                          |
    |-- Client cert (client-cert.pem) -------->|
    |                                          |
    |  Verifies client cert using Orthanc CA   |
    |  in SSLContext TrustManager              |
    |  (setNeedClientAuth = true)              |
    |                                          |
    |== mTLS session established ==============|
    |                                          |
    |-- HeartbeatRequest (gRPC/HTTP2) -------->|
    |<-- HeartbeatResponse -------------------|
```

The node agent uses `tonic::transport::Channel` with `ClientTlsConfig` for native gRPC+TLS. The stored CA certificate is used as the trust anchor, and the stored client certificate + key provide the client identity. If the client does not present a certificate, or presents one not signed by the Orthanc CA, the TLS handshake fails and no gRPC traffic is exchanged.

---

## Trust Model

| Connection | Server trust | Client trust |
|---|---|---|
| Browser -> :443 -> :8080 | Let's Encrypt (platform proxy) | Session cookie (WebAuthn) |
| Node enrollment -> :443 -> :8080 | Let's Encrypt (platform proxy) + webpki-roots | Enrollment token |
| Node heartbeat -> :5526 -> :4040 | Orthanc CA (ephemeral server cert with SAN) | Orthanc CA (node client cert) |

The gRPC port operates a **closed PKI** -- both sides of the TLS connection trust the same Orthanc CA, and no external certificate authority is involved. This means:

- A compromised public CA cannot impersonate the gRPC server
- Only nodes that completed enrollment (and received a cert from this CA) can connect
- Revoking a node requires revoking its certificate in the `node_credentials` table

---

## Credential Storage

### Control Plane

| Item | Storage | Format |
|---|---|---|
| CA private key | File or env var (`ORTHANC_CA_KEY`) | EC P-256 PEM |
| CA certificate | File or env var (`ORTHANC_CA_CERT`) | X.509 PEM |
| Ephemeral server cert + key | JVM heap (SSLContext) | In-memory only |
| Node cert serial + fingerprint | PostgreSQL `node_credentials` table | hex string + SHA-256 bytes |

### Node Agent

| Item | Storage | Permissions |
|---|---|---|
| Client certificate | `~/.orthanc/credentials/<project>/client-cert.pem` | 0600 |
| Client private key | `~/.orthanc/credentials/<project>/client-key.pem` | 0600 |
| CA certificate | `~/.orthanc/credentials/<project>/ca-cert.pem` | 0600 |
| Enrollment metadata | `~/.orthanc/credentials/<project>/enrollment.json` | 0600 |

Directory permissions are set to 0700 on Unix. On Windows, filesystem ACLs are used instead.

---

## Configuration Reference

### Control Plane

| Config key | Env var | Default | Description |
|---|---|---|---|
| `orthanc.grpc.host` | `ORTHANC_GRPC_HOST` | `0.0.0.0` | gRPC listen address |
| `orthanc.grpc.port` | `ORTHANC_GRPC_PORT` | `4040` | gRPC listen port |
| `orthanc.grpc.server-name` | `ORTHANC_GRPC_SERVER_NAME` | `localhost` | DNS name for ephemeral server cert SAN |
| `orthanc.ca.key-path` | `ORTHANC_CA_KEY_PATH` | `./ca-key.pem` | CA private key file |
| `orthanc.ca.cert-path` | `ORTHANC_CA_CERT_PATH` | `./ca-cert.pem` | CA certificate file |
| `orthanc.ca.key-pem` | `ORTHANC_CA_KEY` | -- | Inline CA key PEM (takes precedence) |
| `orthanc.ca.cert-pem` | `ORTHANC_CA_CERT` | -- | Inline CA cert PEM (takes precedence) |

### Node Agent

| Flag | Env var | Description |
|---|---|---|
| `--control-plane-url` | `ORTHANC_CONTROL_PLANE_URL` | Enrollment endpoint (e.g. `https://host`, port 443) |
| `--grpc-url` | `ORTHANC_GRPC_URL` | Heartbeat mTLS endpoint (e.g. `https://host:5526`) |
| `--ca-cert` | -- | CA cert file for custom enrollment TLS (rarely needed) |
| `--ca-cert-pem` | -- | Inline CA cert PEM for custom enrollment TLS (rarely needed) |
| `--credential-dir` | `ORTHANC_CREDENTIAL_DIR` | Credential storage directory |

**URL resolution for heartbeat:** `ORTHANC_GRPC_URL` > `--control-plane-url` > stored enrollment URL.

**TLS root certificates:** For enrollment (port 443), the node agent uses bundled Mozilla root certificates (`webpki-roots`) supplemented by native OS certs. The `ORTHANC_CA_CERT` env var is not used for enrollment TLS -- it is only loaded by the control plane for certificate issuance.

---

## Related Documents

- [00-overview.md](00-overview.md) -- System architecture overview
- [ADR-0017](../ADR/0017-node-enrollment.md) -- Node enrollment protocol
- [ADR-0006](../ADR/0006-inter-node-transport.md) -- Inter-node transport decisions
