# Data Model: Node Agent Liveness Probe

**Feature**: 031-node-agent-liveness-probe  
**Date**: 2026-02-18

## Overview

This feature introduces no new persistent entities, database tables, or domain objects. The liveness probe is a stateless HTTP endpoint — it holds no data and requires no storage.

## Configuration Extension

The existing `AgentConfig` struct gains one field:

### AgentConfig (extended)

| Field            | Type       | Source                          | Default  |
|------------------|------------|---------------------------------|----------|
| credential_dir   | PathBuf    | `--credential-dir` / env        | `~/.orthanc/credentials` |
| control_plane_url| Option     | `--control-plane-url` / env     | enrollment metadata |
| heartbeat_interval| Duration  | `--heartbeat-interval`          | 10s      |
| **health_port**  | **u16**    | **`--health-port` / `ORTHANC_HEALTH_PORT`** | **8080** |

No new entities, relationships, or state transitions are introduced.
