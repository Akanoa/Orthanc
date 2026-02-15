#!/usr/bin/env bash
# Downloads Dafny 4.11.0 (verifier + compiler + Z3 solver) for the
# contributor's platform.
#
# Usage:
#   ./docs/verification/download-dafny.sh
#
# Dafny is extracted to docs/verification/dafny/dafny/ (gitignored).
# Add the extracted directory to your PATH to use `dafny` directly.
# Requires: curl (or wget), unzip

set -euo pipefail

DAFNY_VERSION="4.11.0"
DEST_DIR="$(cd "$(dirname "$0")/dafny" && pwd)"
INSTALL_DIR="$DEST_DIR/dafny"
BASE_URL="https://github.com/dafny-lang/dafny/releases/download/v${DAFNY_VERSION}"

# Detect platform
detect_platform() {
    local os arch
    os="$(uname -s)"
    arch="$(uname -m)"

    case "$os" in
        Linux)
            echo "x64-ubuntu-22.04"
            ;;
        Darwin)
            case "$arch" in
                arm64|aarch64)
                    echo "arm64-macos-13"
                    ;;
                *)
                    echo "x64-macos-13"
                    ;;
            esac
            ;;
        MINGW*|MSYS*|CYGWIN*)
            echo "x64-windows-2022"
            ;;
        *)
            echo "ERROR: Unsupported OS: $os" >&2
            exit 1
            ;;
    esac
}

PLATFORM=$(detect_platform)
ARCHIVE="dafny-${DAFNY_VERSION}-${PLATFORM}.zip"
DOWNLOAD_URL="${BASE_URL}/${ARCHIVE}"

# Check unzip
if ! command -v unzip &>/dev/null; then
    echo "ERROR: unzip is not installed." >&2
    exit 1
fi

# Download
if [ -d "$INSTALL_DIR" ]; then
    echo "Dafny already exists at $INSTALL_DIR"
    echo "Re-downloading to get a fresh copy..."
    rm -rf "$INSTALL_DIR"
fi

echo "Downloading Dafny ${DAFNY_VERSION} for ${PLATFORM}..."
echo "  URL: $DOWNLOAD_URL"

TMPFILE="$(mktemp)"
trap 'rm -f "$TMPFILE"' EXIT

if command -v curl &>/dev/null; then
    curl -fSL -o "$TMPFILE" "$DOWNLOAD_URL"
elif command -v wget &>/dev/null; then
    wget -q -O "$TMPFILE" "$DOWNLOAD_URL"
else
    echo "ERROR: Neither curl nor wget found." >&2
    exit 1
fi

# Extract
echo "Extracting to $DEST_DIR ..."
unzip -q -o "$TMPFILE" -d "$DEST_DIR"

# Verify
if [ ! -f "$INSTALL_DIR/dafny" ] && [ ! -f "$INSTALL_DIR/Dafny.dll" ]; then
    echo "ERROR: Extraction failed -- dafny binary not found in $INSTALL_DIR" >&2
    exit 1
fi

# Make executable on Unix
if [ -f "$INSTALL_DIR/dafny" ]; then
    chmod +x "$INSTALL_DIR/dafny"
fi

# Test
echo "Verifying Dafny..."
DAFNY_OUTPUT=$("$INSTALL_DIR/dafny" --version 2>&1 || true)
if echo "$DAFNY_OUTPUT" | grep -q "$DAFNY_VERSION"; then
    echo "OK: Dafny $DAFNY_VERSION installed at $INSTALL_DIR"
    echo "    Add to PATH: export PATH=\"$INSTALL_DIR:\$PATH\""
else
    echo "ERROR: Dafny verification failed. Output: $DAFNY_OUTPUT" >&2
    exit 1
fi
