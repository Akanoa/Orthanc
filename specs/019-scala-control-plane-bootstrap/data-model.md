# Data Model: Scala Control-Plane Bootstrap

**Date**: 2026-02-15

## Entities

### ServiceHealth

Represents the current health state of the control-plane service.

| Field       | Type   | Description                                        |
|-------------|--------|----------------------------------------------------|
| status      | enum   | One of: `healthy`, `degraded`, `starting`          |
| serviceName | string | Canonical service name (e.g., "orthanc-control-plane") |
| version     | string | Application version from build info                |

**State transitions**:
- `starting` → `healthy` (all subsystems initialized)
- `healthy` → `degraded` (a subsystem reports unhealthy)
- `degraded` → `healthy` (subsystem recovers)

For this bootstrap, only `starting` → `healthy` is implemented (no subsystem checks yet).

### BuildInfo

Metadata about the running build, injected at compile time.

| Field          | Type   | Description                              |
|----------------|--------|------------------------------------------|
| version        | string | Semantic version from build definition   |
| buildTimestamp  | string | ISO 8601 timestamp of build time         |
| scalaVersion   | string | Scala compiler version used              |
| sbtVersion     | string | sbt version used                         |
| jvmVersion     | string | JVM version at runtime (detected)        |

### ErrorResponse

Standard error payload for failed requests.

| Field   | Type   | Description                          |
|---------|--------|--------------------------------------|
| status  | int    | HTTP status code                     |
| error   | string | Human-readable error category        |
| message | string | Specific error description           |

## Relationships

```
ServiceHealth ---uses---> BuildInfo.version (for the version field)
```

No database persistence — all models are runtime-only for this bootstrap.
