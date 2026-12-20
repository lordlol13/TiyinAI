#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
STAMP_FILE="$REPO_ROOT/android/app/src/main/jniLibs/arm64-v8a/libargon_core.so.source-sha256"

cd "$REPO_ROOT"

if [[ ! -f "$STAMP_FILE" ]]; then
  echo "FAIL [Native Drift]: Missing source hash stamp $STAMP_FILE" >&2
  exit 1
fi

if command -v shasum >/dev/null 2>&1; then
  ACTUAL_SHA="$(git ls-tree -r HEAD crates/argon-core/src crates/argon-core/Cargo.toml Cargo.lock | shasum -a 256 | awk '{print $1}')"
elif command -v sha256sum >/dev/null 2>&1; then
  ACTUAL_SHA="$(git ls-tree -r HEAD crates/argon-core/src crates/argon-core/Cargo.toml Cargo.lock | sha256sum | awk '{print $1}')"
else
  echo "ERROR: Neither shasum nor sha256sum found" >&2
  exit 1
fi

EXPECTED_SHA="$(tr -d '[:space:]' < "$STAMP_FILE")"

if [[ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]]; then
  echo "FAIL [Native Drift]: Rust core sources changed since libargon_core.so was last stamped." >&2
  echo "  Expected (stamp): $EXPECTED_SHA" >&2
  echo "  Actual (HEAD):    $ACTUAL_SHA" >&2
  echo "  Rebuild libargon_core.so via scripts/build-android-core.sh and commit the updated .so + .source-sha256." >&2
  exit 1
fi

echo "Native library source-hash stamp verified: $ACTUAL_SHA"
