# Node Enrollment Contracts

Protobuf service definitions for the node enrollment feature (004-node-enrollment).

## Files

| File | Service | RPCs | Description |
|------|---------|------|-------------|
| `node_enrollment.proto` | `NodeEnrollmentService` | 8 | Token lifecycle, enrollment, unenrollment, credential management |

## Package

`orthanc.enrollment.v1` — separate from the existing `orthanc.uruk.v1` package to maintain clean boundaries between the enrollment subsystem and the Uruk execution subsystem.

## Relationship to Existing Contracts

The enrollment service is a **prerequisite** for the existing Uruk services:
- A node must be enrolled (via `EnrollNode`) before it can receive `AssignTask` calls
- The per-project mTLS credential issued at enrollment authenticates all subsequent `TaskService`, `ExecutionService`, and `ObservabilityService` RPCs
- The `project_id` from enrollment scopes which tasks the node can receive

## Out of Scope

**Project CRUD RPCs** (CreateProject, GetProject, UpdateProject, DeleteProject) are intentionally absent from this package. The Project entity is introduced here only as the enrollment scope — its full lifecycle management (team membership, RBAC, billing) will be defined in a dedicated `orthanc.project.v1` package by a future feature.

## Finalization

After all analysis passes, these contracts will be copied to `proto/orthanc/enrollment/v1/` as finalized production contracts.
