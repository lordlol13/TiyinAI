#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="${ARGON_REPO_ROOT:-$(cd "$SCRIPT_DIR/.." && pwd)}"
STAMP_FILE="$REPO_ROOT/android/app/src/main/jniLibs/arm64-v8a/libargon_core.so.source-sha256"
FINGERPRINT_SCRIPT="$SCRIPT_DIR/core_source_fingerprint.py"

if [[ ! -f "$STAMP_FILE" ]]; then
  echo "FAIL [Native Drift]: Missing source hash stamp $STAMP_FILE" >&2
  exit 1
fi

PYTHON_BIN=""
for cand in python3 python; do
  if command -v "$cand" >/dev/null 2>&1 && "$cand" -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="$cand"
    break
  fi
done
if [[ -z "$PYTHON_BIN" ]]; then
  echo "ERROR: No working python3 or python interpreter found" >&2
  exit 1
fi

ACTUAL_SHA="$("$PYTHON_BIN" "$FINGERPRINT_SCRIPT" --root "$REPO_ROOT" | tr -d '[:space:]')"
EXPECTED_SHA="$(tr -d '[:space:]' < "$STAMP_FILE")"

if [[ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]]; then
  echo "FAIL [Native Drift]: Rust core build inputs changed since libargon_core.so was last stamped." >&2
  echo "  Expected (stamp): $EXPECTED_SHA" >&2
  echo "  Actual (tree):    $ACTUAL_SHA" >&2
  echo "  Rebuild libargon_core.so via scripts/build-android-core.sh to refresh the .so and .source-sha256." >&2
  exit 1
fi

echo "Native library source-hash stamp verified: $ACTUAL_SHA"
