# Data Model: gRPC mTLS Certificate Identity Validation

## Entities

### PeerIdentity (transient — not persisted)

Extracted from the mTLS peer certificate's X.509 distinguished name fields on each gRPC request.

| Field     | Type   | Source                  | Description                                      |
|-----------|--------|-------------------------|--------------------------------------------------|
| nodeId    | UUID   | Certificate CN field    | Parsed from `CN=node-<uuid>` (strip `node-` prefix) |
| projectId | UUID   | Certificate OU field    | Parsed from `OU=project-<uuid>` (strip `project-` prefix) |

**Validation rules**:
- CN MUST match pattern `node-<valid-uuid>`
- OU MUST match pattern `project-<valid-uuid>`
- Both fields MUST be present in the certificate
- UUID parsing MUST succeed (valid UUID format)

### Certificate DN Format (reference)

The node agent certificates are issued by `CertificateService.issueCertificate` with the following DN:

```
CN=node-<nodeId>, OU=project-<projectId>, O=orthanc
```

Where:
- `nodeId` is the `node_registrations.id` UUID
- `projectId` is the `node_registrations.project_id` UUID
- `O=orthanc` is a static organization field (not used for identity validation)

## Relationships

```
PeerIdentity (from cert)  ──validates──>  Self-reported identity (from protobuf)
                                           ├── NodeReady.nodeId + NodeReady.projectId (ChatChannel)
                                           └── HeartbeatRequest.nodeId + HeartbeatRequest.projectId
```

## State Transitions

No state transitions. `PeerIdentity` is stateless — extracted fresh from each request's TLS session. No persistence, no caching.
