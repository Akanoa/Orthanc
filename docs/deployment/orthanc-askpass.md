# orthanc-askpass Deployment Guide

## Overview

`orthanc-askpass` is a lightweight `GIT_ASKPASS` helper binary that bridges git credential prompts to the orthanc credential broker. When git needs authentication during clone/fetch, it invokes this binary, which connects to the credential broker via IPC (Unix domain socket) and returns the stored credentials.

```
git clone ─── GIT_ASKPASS ──► orthanc-askpass ─── IPC ──► credential broker (in orthanc-agent)
```

## How It Works

1. `orthanc-agent` receives a chat task with `workspace_config` (repo URL, branch)
2. The agent fetches git credentials from the control plane via gRPC and stores them in the in-memory credential broker
3. The broker starts an IPC listener (Unix domain socket) for the task
4. When git clone/fetch runs, `GIT_ASKPASS=orthanc-askpass` is set in the environment
5. Git calls `orthanc-askpass "Username for 'https://gitlab.com': "` (or `Password for ...`)
6. `orthanc-askpass` reads `ORTHANC_CRED_SOCKET`, connects to the broker, and prints the credential to stdout
7. Git uses the credential and proceeds

## Build

`orthanc-askpass` is a workspace member of the node-agent crate. Building the workspace produces both binaries:

```bash
cd node-agent
cargo build --release
# Produces:
#   target/release/orthanc-agent
#   target/release/orthanc-askpass
```

To build only `orthanc-askpass`:

```bash
cargo build --release -p orthanc-askpass
```

## Deployment

### Requirement

`orthanc-askpass` must be deployed **alongside `orthanc-agent`** on every node. The agent locates it using this search order:

1. **Same directory as the running `orthanc-agent` binary** (preferred)
2. **`PATH` lookup** (fallback)

### Clever Cloud

On Clever Cloud, `cargo build` produces both binaries in `target/release/`. The `default-run = "orthanc-agent"` setting in `Cargo.toml` tells Clever Cloud which binary to start, but both are built and available.

Since `orthanc-agent` resolves `orthanc-askpass` relative to its own executable path (`current_exe().with_file_name("orthanc-askpass")`), no additional configuration is needed -- both binaries land in the same `target/release/` directory.

### Manual / VM Deployment

Copy both binaries to the same directory:

```bash
cp target/release/orthanc-agent /usr/local/bin/
cp target/release/orthanc-askpass /usr/local/bin/
```

Or place `orthanc-askpass` anywhere on `PATH`.

### Docker

In a Dockerfile, copy both binaries from the build stage:

```dockerfile
FROM rust:1.93 AS builder
WORKDIR /src
COPY node-agent/ .
RUN cargo build --release

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y git ca-certificates && rm -rf /var/lib/apt/lists/*
COPY --from=builder /src/target/release/orthanc-agent /usr/local/bin/
COPY --from=builder /src/target/release/orthanc-askpass /usr/local/bin/
```

**Important**: The runtime image must have `git` installed (the agent shells out to `git` for clone/fetch operations).

## Environment Variables

| Variable | Set by | Description |
|----------|--------|-------------|
| `GIT_ASKPASS` | `orthanc-agent` | Path to `orthanc-askpass` binary. Set automatically per git operation. |
| `ORTHANC_CRED_SOCKET` | `orthanc-agent` | IPC socket path for the credential broker. Set automatically per task. |
| `GIT_TERMINAL_PROMPT=0` | `orthanc-agent` | Disables interactive git prompts (safety net). |

These are all set automatically by the agent's `GitCli` wrapper -- no manual configuration is needed.

## Verification

To verify `orthanc-askpass` is correctly deployed alongside the agent:

```bash
# Check both binaries exist in the same directory
ls -la $(dirname $(which orthanc-agent))/orthanc-askpass

# Or check the agent can find it
orthanc-agent --version  # starts normally without askpass warnings
```

## Troubleshooting

| Symptom | Cause | Fix |
|---------|-------|-----|
| `Failed to provision git workspace: authentication required` | `orthanc-askpass` not found | Ensure it's in the same directory as `orthanc-agent` or on `PATH` |
| `orthanc-askpass: ORTHANC_CRED_SOCKET environment variable not set` | Binary invoked outside agent context | Normal -- only works when called by the agent via `GIT_ASKPASS` |
| `failed to connect to credential broker` | IPC socket not running | Check agent logs for credential broker startup errors |
| `git: command not found` | Git not installed on the node | Install `git` in the runtime environment |

## Security Notes

- Credentials are held in memory only, protected by `SecretString` (zeroize-on-drop)
- The IPC socket is scoped per-task and cleaned up on task completion
- Credentials have a TTL and are wiped after the task ends
- `orthanc-askpass` has zero dependencies (only `std`) to minimize attack surface
- The credential broker never logs credential values
