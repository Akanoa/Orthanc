#!/bin/sh
# enrollment.sh — Conditional enrollment script for orthanc-agent containers.
# Checks ORTHANC_ENROLL_TOKEN; if set, attempts enrollment.
# If enrollment fails or token is absent, exits silently with success.
set -e

ORTHANC_AGENT_BIN="${ORTHANC_AGENT_BIN:-orthanc-agent}"

log() {
    echo "[orthanc-enrollment] $1" >&2
}

# Check that the agent binary is available
if ! command -v "$ORTHANC_AGENT_BIN" >/dev/null 2>&1; then
    log "ERROR: $ORTHANC_AGENT_BIN not found in PATH"
    exit 1
fi

# Conditional enrollment
if [ -n "${ORTHANC_ENROLL_TOKEN:-}" ]; then
    log "attempting enrollment..."
    if "$ORTHANC_AGENT_BIN" enroll --control-plane-url "$ORTHANC_CONTROL_PLANE_URL"; then
        log "enrollment succeeded"
    else
        log "enrollment failed (exit code $?)"
    fi
else
    log "enrollment skipped: ORTHANC_ENROLL_TOKEN not set"
fi
