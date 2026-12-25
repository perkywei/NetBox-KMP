#!/usr/bin/env bash
# Build MihomoCore.xcframework for the NetBox iOS Network Extension.
# Requirements: macOS + Xcode, Go 1.25+, network access for Go modules.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
BRIDGE_DIR="$ROOT_DIR/iosApp/Go/mihomo-bridge"
OUT_DIR="${1:-$ROOT_DIR/iosApp/Framework}"

export PATH="$HOME/go/bin:$PATH"

if ! command -v go >/dev/null 2>&1; then
  echo "error: Go 1.25+ is required. Install from https://go.dev/dl/." >&2
  exit 1
fi

if ! command -v gomobile >/dev/null 2>&1; then
  echo "==> installing gomobile / gobind"
  go install golang.org/x/mobile/cmd/gomobile@v0.0.0-20260217195705-b56b3793a9c4
  go install golang.org/x/mobile/cmd/gobind@v0.0.0-20260217195705-b56b3793a9c4
fi

if ! command -v xcodebuild >/dev/null 2>&1; then
  echo "error: Xcode command line tools are required (run on macOS)." >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
cd "$BRIDGE_DIR"

echo "==> go mod tidy"
go mod tidy

echo "==> gomobile init"
gomobile init

echo "==> building MihomoCore.xcframework (ios + iossimulator)"
gomobile bind \
  -target=ios,iossimulator \
  -o "$OUT_DIR/MihomoCore.xcframework" \
  -iosversion=15.0 \
  -trimpath \
  -tags=ios,with_gvisor,no_easytier \
  -ldflags="-s -w" \
  .

echo "==> done: $OUT_DIR/MihomoCore.xcframework"
