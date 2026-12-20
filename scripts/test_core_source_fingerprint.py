#!/usr/bin/env python3
"""Isolated tests for scripts/core_source_fingerprint.py and scripts/check_core_source_hash.sh."""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

from core_source_fingerprint import compute_fingerprint

SCRIPT_DIR = Path(__file__).resolve().parent
CHECK_SCRIPT = SCRIPT_DIR / "check_core_source_hash.sh"


def find_bash() -> str:
    git_bash = Path(r"C:\Program Files\Git\bin\bash.exe")
    if git_bash.is_file():
        return str(git_bash)
    found = shutil.which("bash")
    if not found:
        raise RuntimeError("bash not found")
    return found


def make_fixture_repo(root: Path) -> Path:
    (root / "crates/argon-core/src").mkdir(parents=True)
    (root / "crates/argon-core/tests").mkdir(parents=True)
    (root / "docs").mkdir(parents=True)
    stamp_dir = root / "android/app/src/main/jniLibs/arm64-v8a"
    stamp_dir.mkdir(parents=True)

    (root / "Cargo.toml").write_text("[workspace]\nmembers = [\"crates/argon-core\"]\n", encoding="utf-8")
    (root / "Cargo.lock").write_text("version = 3\n", encoding="utf-8")
    (root / "crates/argon-core/Cargo.toml").write_text("[package]\nname = \"argon-core\"\n", encoding="utf-8")
    (root / "crates/argon-core/src/lib.rs").write_text("pub fn ok() -> bool { true }\n", encoding="utf-8")
    (root / "crates/argon-core/tests/t.rs").write_text("#[test] fn t() {}\n", encoding="utf-8")
    (root / "docs/note.md").write_text("hello\n", encoding="utf-8")

    stamp_file = stamp_dir / "libargon_core.so.source-sha256"
    stamp_file.write_text(compute_fingerprint(root) + "\n", encoding="utf-8")
    return stamp_file


def run_check_script(root: Path) -> subprocess.CompletedProcess[str]:
    env = os.environ.copy()
    env["ARGON_REPO_ROOT"] = str(root)
    return subprocess.run(
        [find_bash(), str(CHECK_SCRIPT)],
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )


class CoreSourceFingerprintTests(unittest.TestCase):
    def test_unchanged_tree_passes(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            make_fixture_repo(root)
            res = run_check_script(root)
            self.assertEqual(res.returncode, 0, res.stderr)

    def test_uncommitted_source_edit_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            make_fixture_repo(root)
            (root / "crates/argon-core/src/lib.rs").write_text("pub fn ok() -> bool { false }\n", encoding="utf-8")
            res = run_check_script(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("Native Drift", res.stderr)

    def test_added_source_file_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            make_fixture_repo(root)
            (root / "crates/argon-core/src/extra.rs").write_text("pub fn extra() {}\n", encoding="utf-8")
            res = run_check_script(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("Native Drift", res.stderr)

    def test_deleted_source_file_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            make_fixture_repo(root)
            (root / "crates/argon-core/src/lib.rs").unlink()
            res = run_check_script(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("Native Drift", res.stderr)

    def test_unrelated_file_edits_keep_stamp_valid(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            make_fixture_repo(root)
            (root / "docs/note.md").write_text("changed docs\n", encoding="utf-8")
            (root / "docs/new.md").write_text("extra doc\n", encoding="utf-8")
            (root / "crates/argon-core/tests/t.rs").write_text("#[test] fn changed() {}\n", encoding="utf-8")
            res = run_check_script(root)
            self.assertEqual(res.returncode, 0, res.stderr)

    def test_crlf_and_lf_produce_identical_fingerprint(self) -> None:
        with tempfile.TemporaryDirectory() as td_lf, tempfile.TemporaryDirectory() as td_crlf:
            root_lf = Path(td_lf)
            root_crlf = Path(td_crlf)
            make_fixture_repo(root_lf)
            make_fixture_repo(root_crlf)
            (root_crlf / "crates/argon-core/src/lib.rs").write_bytes(b"pub fn ok() -> bool { true }\r\n")
            self.assertEqual(compute_fingerprint(root_lf), compute_fingerprint(root_crlf))


if __name__ == "__main__":
    unittest.main()
