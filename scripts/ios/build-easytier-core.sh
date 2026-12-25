#!/usr/bin/env bash
# Build EasyTierCore.xcframework (device + Apple Silicon simulator slices) for the
# NetBox iOS Network Extension, using the official easytier-contrib/easytier-ios crate.
#
# Requirements: macOS + Xcode, Rust 1.95 (rust-toolchain.toml), network access.
# Usage: ./scripts/ios/build-easytier-core.sh [output-dir]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
OUT_DIR="${1:-$ROOT_DIR/iosApp/Framework}"
EASYTIER_TAG="${EASYTIER_TAG:-v2.7.2}"
SRC_DIR="${EASYTIER_SRC_DIR:-$ROOT_DIR/dist/easytier-ios/EasyTier}"
HEADERS_DIR="$ROOT_DIR/dist/easytier-ios/Headers"

if [[ "$(uname)" != "Darwin" ]]; then
  echo "error: build-easytier-core.sh must run on macOS (needs Apple SDK, cargo, xcodebuild)." >&2
  exit 1
fi

for tool in cargo rustup xcodebuild xcrun; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "error: '$tool' is required. Install Rust (https://rustup.rs) and Xcode first." >&2
    exit 1
  fi
done

if [[ ! -d "$SRC_DIR/.git" ]]; then
  mkdir -p "$(dirname "$SRC_DIR")"
  # A CI cache may restore only the cargo target directory, leaving $SRC_DIR
  # without .git. Clone into a temp dir and merge so the cached target survives.
  if [[ -d "$SRC_DIR" && -n "$(ls -A "$SRC_DIR" 2>/dev/null)" ]]; then
    echo "==> cloning EasyTier $EASYTIER_TAG (preserving cached target dir)"
    TMP_CLONE="${SRC_DIR}.clone.$$"
    rm -rf "$TMP_CLONE"
    git clone --depth 1 --branch "$EASYTIER_TAG" https://github.com/EasyTier/EasyTier.git "$TMP_CLONE"
    cp -R "$TMP_CLONE"/. "$SRC_DIR"/
    rm -rf "$TMP_CLONE"
  else
    echo "==> cloning EasyTier $EASYTIER_TAG"
    git clone --depth 1 --branch "$EASYTIER_TAG" https://github.com/EasyTier/EasyTier.git "$SRC_DIR"
  fi
else
  echo "==> reusing EasyTier source at $SRC_DIR"
fi

cd "$SRC_DIR"

echo "==> installing Rust targets (toolchain from rust-toolchain.toml)"
rustup target add aarch64-apple-ios aarch64-apple-ios-sim

# Rust iOS targets emit a `___chkstk_darwin` stack-probe call but do not link the
# compiler-rt archive that provides it. Point the linker at Xcode's archive.
CLANG_BIN="$(xcrun --find clang)"
TOOLCHAIN_USR="${CLANG_BIN%/bin/clang}"
CLANG_RT_DIR="$(cd "${TOOLCHAIN_USR}/lib/clang" && cd "$(ls | sort -V | tail -1)/lib/darwin" && pwd)"
BASE_RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-L${CLANG_RT_DIR}"
echo "==> using libclang_rt from ${CLANG_RT_DIR}"

echo "==> building aarch64-apple-ios (device)"
RUSTFLAGS="${BASE_RUSTFLAGS} -C link-arg=-lclang_rt.ios" \
  cargo build -p easytier-ios --release --target aarch64-apple-ios

echo "==> building aarch64-apple-ios-sim (Apple Silicon simulator)"
SIM_SDK="$(xcrun --sdk iphonesimulator --show-sdk-path)"
BINDGEN_EXTRA_CLANG_ARGS="--target=arm64-apple-ios17.0-simulator -isysroot ${SIM_SDK}" \
  RUSTFLAGS="${BASE_RUSTFLAGS} -C link-arg=-lclang_rt.iossim" \
  cargo build -p easytier-ios --release --target aarch64-apple-ios-sim

rm -rf "$HEADERS_DIR"
mkdir -p "$HEADERS_DIR"
cp "$SRC_DIR/easytier-contrib/easytier-ios/easytier-ios.h" "$HEADERS_DIR/easytier-ios.h"
cat > "$HEADERS_DIR/module.modulemap" <<'EOF'
module EasyTierCore {
    header "easytier-ios.h"
    export *
}
EOF

DEVICE_LIB="$SRC_DIR/target/aarch64-apple-ios/release/libeasytier_ios.a"
SIM_LIB="$SRC_DIR/target/aarch64-apple-ios-sim/release/libeasytier_ios.a"
test -f "$DEVICE_LIB"
test -f "$SIM_LIB"

mkdir -p "$OUT_DIR"
rm -rf "$OUT_DIR/EasyTierCore.xcframework"
echo "==> creating EasyTierCore.xcframework"
xcodebuild -create-xcframework \
  -library "$DEVICE_LIB" -headers "$HEADERS_DIR" \
  -library "$SIM_LIB" -headers "$HEADERS_DIR" \
  -output "$OUT_DIR/EasyTierCore.xcframework"

echo "==> done: $OUT_DIR/EasyTierCore.xcframework"
