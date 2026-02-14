#!/usr/bin/env bash
# Downloads tla2tools.jar (TLC model checker) from the latest TLA+ release.
#
# Usage:
#   ./docs/verification/download-tla2tools.sh
#
# The JAR is placed in docs/verification/tlaplus/ (gitignored via *.jar).
# Requires: curl (or wget), java 11+

set -euo pipefail

DEST_DIR="$(cd "$(dirname "$0")/tlaplus" && pwd)"
JAR="$DEST_DIR/tla2tools.jar"
RELEASE_URL="https://github.com/tlaplus/tlaplus/releases/latest/download/tla2tools.jar"

# Check Java
if ! command -v java &>/dev/null; then
    echo "ERROR: Java is not installed. TLC requires Java 11+." >&2
    echo "       Install from https://adoptium.net/ or https://www.oracle.com/java/technologies/downloads/" >&2
    exit 1
fi

JAVA_VERSION=$(java -version 2>&1 | head -1 | sed 's/.*"\([0-9]\+\).*/\1/')
if [ "$JAVA_VERSION" -lt 11 ] 2>/dev/null; then
    echo "ERROR: Java 11+ required, found Java $JAVA_VERSION." >&2
    exit 1
fi

# Download
if [ -f "$JAR" ]; then
    echo "tla2tools.jar already exists at $JAR"
    echo "Re-downloading to get the latest version..."
fi

echo "Downloading tla2tools.jar from $RELEASE_URL ..."
if command -v curl &>/dev/null; then
    curl -fSL -o "$JAR" "$RELEASE_URL"
elif command -v wget &>/dev/null; then
    wget -q -O "$JAR" "$RELEASE_URL"
else
    echo "ERROR: Neither curl nor wget found." >&2
    exit 1
fi

# Verify (TLC -h exits with code 1, so we suppress the error)
echo "Verifying TLC..."
TLC_OUTPUT=$(java -cp "$JAR" tlc2.TLC -h 2>&1 || true)
VERSION=$(echo "$TLC_OUTPUT" | sed -n 's/.*Version \([0-9.]*\).*/\1/p' | head -1)
if [ -n "$VERSION" ]; then
    echo "OK: TLC Version $VERSION installed at $JAR"
else
    echo "ERROR: Downloaded file does not appear to be a valid tla2tools.jar" >&2
    exit 1
fi
