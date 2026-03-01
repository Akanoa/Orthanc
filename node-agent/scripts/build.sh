#!/usr/bin/env bash
# Build orthanc-agent and orthanc-askpass binaries.
#
# Usage:
#   ./scripts/build.sh              # release build
#   ./scripts/build.sh --debug      # debug build
#   ./scripts/build.sh --output /opt/orthanc  # custom output directory

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

PROFILE="release"
OUTPUT_DIR=""

while [[ $# -gt 0 ]]; do
    case "$1" in
        --debug)
            PROFILE="dev"
            shift
            ;;
        --output)
            OUTPUT_DIR="$2"
            shift 2
            ;;
        -h|--help)
            echo "Usage: $0 [--debug] [--output DIR]"
            echo ""
            echo "Options:"
            echo "  --debug       Build in debug mode (default: release)"
            echo "  --output DIR  Copy binaries to DIR after build"
            echo "  -h, --help    Show this help"
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            exit 1
            ;;
    esac
done

if [[ "$PROFILE" == "dev" ]]; then
    TARGET_DIR="$PROJECT_DIR/target/debug"
    CARGO_FLAGS=""
else
    TARGET_DIR="$PROJECT_DIR/target/release"
    CARGO_FLAGS="--release"
fi

echo "Building orthanc-agent + orthanc-askpass ($PROFILE)..."
cd "$PROJECT_DIR"
cargo build $CARGO_FLAGS --workspace

# Determine binary extension
EXT=""
if [[ "$(uname -s)" == *MINGW* ]] || [[ "$(uname -s)" == *MSYS* ]] || [[ "$(uname -s)" == *NT* ]]; then
    EXT=".exe"
fi

AGENT="$TARGET_DIR/orthanc-agent${EXT}"
ASKPASS="$TARGET_DIR/orthanc-askpass${EXT}"

# Verify both binaries exist
if [[ ! -f "$AGENT" ]]; then
    echo "ERROR: orthanc-agent not found at $AGENT" >&2
    exit 1
fi
if [[ ! -f "$ASKPASS" ]]; then
    echo "ERROR: orthanc-askpass not found at $ASKPASS" >&2
    exit 1
fi

echo "Built:"
echo "  $AGENT"
echo "  $ASKPASS"

# Copy to output directory if specified
if [[ -n "$OUTPUT_DIR" ]]; then
    mkdir -p "$OUTPUT_DIR"
    cp "$AGENT" "$OUTPUT_DIR/"
    cp "$ASKPASS" "$OUTPUT_DIR/"
    echo "Copied to $OUTPUT_DIR/"
fi
