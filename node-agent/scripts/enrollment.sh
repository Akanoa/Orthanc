#!/bin/sh
# enrollment.sh — Conditional enrollment script for orthanc-agent containers.
# Checks ORTHANC_ENROLL_TOKEN; if set, attempts enrollment.
# If enrollment fails or token is absent, exits silently with success.
set -e

ORTHANC_AGENT_BIN="${ORTHANC_AGENT_BIN:-orthanc-agent}"

log() {
    echo "[orthanc-enrollment] $1" >&2
}

# Expand environment variable references in ORTHANC_CREDENTIAL_DIR.
# Deployment platforms may inject paths like "${APP_HOME}/credentials/node1"
# as literal strings (no shell expansion at injection time).
if [ -n "${ORTHANC_CREDENTIAL_DIR:-}" ]; then
    _original_dir="$ORTHANC_CREDENTIAL_DIR"
    eval ORTHANC_CREDENTIAL_DIR="\"$ORTHANC_CREDENTIAL_DIR\"" 2>/dev/null || ORTHANC_CREDENTIAL_DIR="$_original_dir"
    export ORTHANC_CREDENTIAL_DIR
    if [ "$ORTHANC_CREDENTIAL_DIR" != "$_original_dir" ]; then
        log "expanded ORTHANC_CREDENTIAL_DIR: $_original_dir => $ORTHANC_CREDENTIAL_DIR"
    fi
fi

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
