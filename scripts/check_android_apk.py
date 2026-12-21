"""Check an Android wallet build against the repository's release requirements."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))
from check_uniffi_bindings import verify_so_bytes_against_kotlin


ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "android/app/src/main"


def check_apk(apk: Path, signer: Path | None, certificate: str | None) -> None:
    size = apk.stat().st_size
    if not 0 < size <= 80_000_000:
        raise ValueError(f"APK outside 80 MB budget: {size}")
    native = "lib/arm64-v8a/libargon_core.so"
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if len(set(names)) != len(names) or archive.testzip() is not None:
            raise ValueError("Duplicate or damaged APK entries")
        bundled = archive.read(native)
        if bundled != (MAIN / "jniLibs/arm64-v8a/libargon_core.so").read_bytes():
            raise ValueError("APK contains an outdated Rust library")
        if bundled[:5] != b"\x7fELF\x02" or bundled[18:20] != b"\xb7\x00":
            raise ValueError("Expected an ARM64 ELF library")
        verify_so_bytes_against_kotlin(
            bundled,
            MAIN / "java/uniffi/argon_core/argon_core.kt",
            f"{apk}!{native}",
        )
        for library in ["libjnidispatch.so", "libsherpa-onnx-jni.so", "libonnxruntime.so"]:
            archive.getinfo(f"lib/arm64-v8a/{library}")
        for source in (MAIN / "assets/config").glob("*.json"):
            packed = archive.read(f"assets/config/{source.name}")
            if json.loads(packed) != json.loads((ROOT / "config" / source.name).read_bytes()):
                raise ValueError(f"Configuration differs: {source.name}")
    print(f"APK payload OK: {size} bytes, native SHA256 {hashlib.sha256(bundled).hexdigest()}")
    if signer is None:
        print("Payload check only. Signing identity not verified.")
        return
    result = subprocess.run(
        [str(signer), "verify", "--verbose", "--print-certs", str(apk)],
        capture_output=True, text=True, check=True,
    )
    digests = [line.split(": ", 1)[1].strip().lower()
               for line in result.stdout.splitlines()
               if line.startswith("Signer #") and " certificate SHA-256 digest: " in line]
    if not certificate or digests != [certificate.lower().replace(":", "")]:
        raise ValueError("APK signing identity differs from the expected release certificate")
    print("APK signature and expected certificate verified.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--apksigner", type=Path)
    parser.add_argument("--certificate-sha256")
    args = parser.parse_args()
    if bool(args.apksigner) != bool(args.certificate_sha256):
        parser.error("Supply both --apksigner and --certificate-sha256 for signed releases")
    check_apk(args.apk, args.apksigner, args.certificate_sha256)
