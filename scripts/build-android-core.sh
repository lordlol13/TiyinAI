#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
source "$SCRIPT_DIR/env.sh"

cd "$REPO_ROOT"

FEATURE_FLAGS="${ARGON_CARGO_FEATURES:-}"
ANDROID_ABIS="${ARGON_ANDROID_ABIS:-arm64-v8a}"
NDK_DIR="${ANDROID_NDK_HOME:-${NDK_HOME:-}}"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "ERROR: cargo-ndk is required to cross-compile Android JNI libraries." >&2
  exit 1
fi
if [[ -z "$NDK_DIR" ]]; then
  echo "ERROR: ANDROID_NDK_HOME (or NDK_HOME) must be configured." >&2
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
  echo "ERROR: No working python3 or python interpreter found." >&2
  exit 1
fi

LLVM_STRIP=""
if command -v llvm-strip >/dev/null 2>&1; then
  LLVM_STRIP="$(command -v llvm-strip)"
else
  LLVM_STRIP="$(find "$NDK_DIR/toolchains/llvm/prebuilt" -maxdepth 3 -type f \( -name 'llvm-strip' -o -name 'llvm-strip.exe' \) 2>/dev/null | head -n 1 || true)"
fi

echo "==> [1/4] Cross-compiling Android JNI .so (ABIs: $ANDROID_ABIS, features: ${FEATURE_FLAGS:-default MVP features})..."
PRIMARY_UNSTRIPPED_SO=""
for abi in $ANDROID_ABIS; do
  if [[ "$abi" == "arm64-v8a" ]]; then
    RUST_TARGET="aarch64-linux-android"
    export GGML_CPU_KLEIDIAI="${GGML_CPU_KLEIDIAI:-ON}"
    export GGML_CPU_ARM_ARCH="${GGML_CPU_ARM_ARCH:-armv8.2-a+dotprod}"
  elif [[ "$abi" == "armeabi-v7a" ]]; then
    RUST_TARGET="armv7-linux-androideabi"
    unset GGML_CPU_KLEIDIAI || true
    unset GGML_CPU_ARM_ARCH || true
  elif [[ "$abi" == "x86_64" ]]; then
    RUST_TARGET="x86_64-linux-android"
    unset GGML_CPU_KLEIDIAI || true
    unset GGML_CPU_ARM_ARCH || true
  else
    echo "ERROR: Unsupported Android ABI: $abi" >&2
    exit 1
  fi

  CARGO_NDK_ARGS=(-t "$abi" -P "${ANDROID_API_LEVEL:-26}" -o android/app/src/main/jniLibs build --locked --lib --release -p argon-core)
  if [[ -n "$FEATURE_FLAGS" ]]; then
    CARGO_NDK_ARGS+=(--features "$FEATURE_FLAGS")
  fi

  CARGO_PROFILE_RELEASE_STRIP=none cargo ndk "${CARGO_NDK_ARGS[@]}"

  BUILT_SO="target/$RUST_TARGET/release/libargon_core.so"
  if [[ ! -f "$BUILT_SO" ]]; then
    echo "ERROR: Expected compiled library not found at $BUILT_SO" >&2
    exit 1
  fi

  SO_PATH="android/app/src/main/jniLibs/$abi/libargon_core.so"
  SYM_DIR="target/android-symbols/$abi"
  UNSTRIPPED_SO="$SYM_DIR/libargon_core.unstripped.so"
  mkdir -p "$SYM_DIR" "$(dirname "$SO_PATH")"
  cp "$BUILT_SO" "$UNSTRIPPED_SO"
  cp "$BUILT_SO" "$SO_PATH"
  if [[ "$abi" == "arm64-v8a" || -z "$PRIMARY_UNSTRIPPED_SO" ]]; then
    PRIMARY_UNSTRIPPED_SO="$UNSTRIPPED_SO"
  fi

  BEFORE_BYTES=$(wc -c < "$SO_PATH" | tr -d ' ')
  if [[ -n "$LLVM_STRIP" ]]; then
    "$LLVM_STRIP" --strip-unneeded "$SO_PATH"
    AFTER_BYTES=$(wc -c < "$SO_PATH" | tr -d ' ')
    echo "    Stripped $SO_PATH: ${BEFORE_BYTES} B -> ${AFTER_BYTES} B (unstripped saved in $UNSTRIPPED_SO)"
  else
    echo "    WARNING: llvm-strip not found; kept unstripped $SO_PATH (${BEFORE_BYTES} B)" >&2
  fi
done

if [[ -z "$PRIMARY_UNSTRIPPED_SO" || ! -f "$PRIMARY_UNSTRIPPED_SO" ]]; then
  echo "ERROR: No unstripped Android library available for UniFFI binding generation." >&2
  exit 1
fi

echo "==> [2/4] Generating canonical Kotlin UniFFI bindings from $PRIMARY_UNSTRIPPED_SO..."
mkdir -p android/app/src/main/java/uniffi/argon_core
cargo run --locked --release -p argon-core --no-default-features --features uniffi-cli --bin uniffi-bindgen -- generate \
  --library "$PRIMARY_UNSTRIPPED_SO" \
  --language kotlin \
  --out-dir android/app/src/main/java \
  --metadata-no-deps \
  --no-format

BINDING_FILE="android/app/src/main/java/uniffi/argon_core/argon_core.kt"
if grep -qE '^[[:space:]]*java\.lang\.ref\.Reference\.reachabilityFence\(this\)[[:space:]]*$' "$BINDING_FILE"; then
  tmp_kt="$(mktemp)"
  trap 'rm -f "$tmp_kt"' EXIT
  awk '{
    if ($0 ~ /^[[:space:]]*java\.lang\.ref\.Reference\.reachabilityFence\(this\)[[:space:]]*$/) {
      match($0, /^[[:space:]]*/)
      indent = substr($0, RSTART, RLENGTH)
      print indent "if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {"
      print indent "    java.lang.ref.Reference.reachabilityFence(this)"
      print indent "}"
    } else {
      print
    }
  }' "$BINDING_FILE" > "$tmp_kt"
  chmod 0644 "$tmp_kt"
  mv "$tmp_kt" "$BINDING_FILE"
  trap - EXIT
fi
echo "    Updated $BINDING_FILE"

if [[ "${ARGON_ANDROID_ABIS:-arm64-v8a}" == *"arm64-v8a"* ]] && [[ -f "android/app/src/main/jniLibs/arm64-v8a/libargon_core.so" ]]; then
  echo "==> [3/4] Verifying Kotlin UniFFI bindings match packaged arm64-v8a library..."
  "$PYTHON_BIN" "$SCRIPT_DIR/check_uniffi_bindings.py" --root "$REPO_ROOT"

  echo "==> [4/4] Updating source-hash stamp..."
  STAMP_PATH="android/app/src/main/jniLibs/arm64-v8a/libargon_core.so.source-sha256"
  "$PYTHON_BIN" "$SCRIPT_DIR/core_source_fingerprint.py" --root "$REPO_ROOT" > "$STAMP_PATH"
  echo "    Updated $STAMP_PATH"
fi

echo "    Built Android JNI libraries and verified UniFFI bindings."
