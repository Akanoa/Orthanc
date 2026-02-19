# Contract Changes: Protobuf (node_enrollment.proto)

## Breaking Change: CPU type uint32 → double

This is a **wire-incompatible** change. `uint32` (wire type 0/varint) and `double` (wire type 1/64-bit) use different wire encodings. Old clients cannot decode new messages and vice versa.

**Mitigation**: Both control-plane and node-agent are deployed together. There is no rolling upgrade scenario. Both sides are updated in the same release.

## Changed Messages

### ResourceEnvelopeRequest

```protobuf
message ResourceEnvelopeRequest {
  double cpu_cores = 1;        // CHANGED: was uint32
  uint64 ram_mb = 2;           // unchanged
  uint32 disk_io_mbps = 3;     // unchanged
}
```

### NodeCapacityDeclaration

```protobuf
message NodeCapacityDeclaration {
  double total_cpu_cores = 1;  // CHANGED: was uint32
  uint64 total_ram_mb = 2;     // unchanged
  uint32 total_disk_io_mbps = 3; // unchanged
}
```

### EnrollNodeResponse

```protobuf
message EnrollNodeResponse {
  bool accepted = 1;
  string rejection_reason = 2;
  string node_id = 3;
  string project_id = 4;
  bytes client_certificate = 5;
  bytes client_private_key = 6;
  bytes ca_certificate = 7;
  ResourceEnvelopeRequest reserved_resources = 8;
  ResourceEnvelopeRequest existing_reservations = 9;  // NEW: aggregated non-decommissioned reservations on same hostname
}
```

### EnrolledNodeInfo

```protobuf
message EnrolledNodeInfo {
  string node_id = 1;
  string project_id = 2;
  RegistrationStatus status = 3;
  ResourceEnvelopeRequest reserved_resources = 4;
  string node_hostname = 5;
  string node_agent_version = 6;
  google.protobuf.Timestamp enrolled_at = 7;
  google.protobuf.Timestamp last_heartbeat_at = 8;
  uint32 active_uruks = 9;
  string enrollment_token_id = 10;
  google.protobuf.Timestamp decommissioned_at = 11;
  ResourceEnvelopeRequest node_total_reserved = 12;  // NEW: aggregated reserved across all projects on this hostname
}
```

## REST API Changes

### POST /api/v1/projects/{project_id}/enrollment-tokens

**Request body change**: `requested_cpu_cores` accepts fractional values (was integer).

```json
{
  "requested_cpu_cores": 2.5,
  "requested_ram_mb": 4096,
  "requested_disk_io_mbps": 100,
  "usage_mode": "SINGLE_USE",
  "max_uses": 1,
  "expires_at": "2026-02-20T00:00:00Z"
}
```

### GET /api/v1/projects/{project_id}/nodes

**Response change**: Each node includes `node_total_reserved` with aggregated resource data across all projects on the same hostname.

```json
[
  {
    "node_id": "...",
    "project_id": "...",
    "status": "ACTIVE",
    "reserved_cpu_cores": 2.5,
    "reserved_ram_mb": 4096,
    "reserved_disk_io_mbps": 100,
    "node_hostname": "worker-01",
    "node_total_reserved": {
      "cpu_cores": 4.0,
      "ram_mb": 8192,
      "disk_io_mbps": 200
    },
    "enrolled_at": "...",
    "last_heartbeat_at": "..."
  }
]
```
