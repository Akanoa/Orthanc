# Contract: Observability Extension for Git Operations

**Proto file**: `proto/orthanc/uruk/v1/uruk_observability.proto`
**Direction**: Node Agent → Control Plane (via ReportEvent RPC)

## Modified Enum

### UrukEventType — add git operation type

```protobuf
enum UrukEventType {
  // ... existing values 0-14, 20-22 ...

  // NEW: Git operation event (ADR-0021 §12)
  EVENT_TYPE_GIT_OPERATION = 24;
}
```

## Event Payload Format

`GitOperationEvent` data is serialized as JSON in `UrukEvent.details`:

### FETCH event (clone/fetch)

```json
{
  "operation_id": "uuid",
  "operation_type": "FETCH",
  "uruk_id": "uuid",
  "agent_role": "developer",
  "task_id": "uuid",
  "correlation_id": "uuid",
  "branch": "main",
  "project_id": "uuid",
  "outcome": "SUCCESS",
  "started_at": "2026-03-01T10:00:00Z",
  "completed_at": "2026-03-01T10:00:03Z",
  "error_message": ""
}
```

### READ event

```json
{
  "operation_id": "uuid",
  "operation_type": "READ",
  "uruk_id": "uuid",
  "agent_role": "developer",
  "task_id": "uuid",
  "correlation_id": "uuid",
  "branch": "main",
  "project_id": "uuid",
  "outcome": "SUCCESS",
  "started_at": "2026-03-01T10:00:05Z",
  "completed_at": "2026-03-01T10:00:05Z",
  "details": {
    "ref": "HEAD",
    "file_paths": ["src/main.rs"]
  }
}
```

## Node Agent Behavior

1. After each clone/fetch: emit `UrukEvent` with type 24, details = FETCH JSON
2. After each `git_read`: emit `UrukEvent` with type 24, details = READ JSON
3. READ events MAY be sampled under high volume (configurable)
4. Events sent via existing `ObservabilityService.ReportEvent` RPC

## Control Plane Behavior

1. Receive `UrukEvent` with `event_type = 24`
2. Parse `details` as JSON git operation event
3. Store for audit (existing event storage pipeline)
