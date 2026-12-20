#!/usr/bin/env python3
"""Deterministic SHA-256 fingerprint of actual argon-core working-tree build inputs."""

from __future__ import annotations

import argparse
import hashlib
from pathlib import Path

TEXT_SUFFIXES = {
    ".rs",
    ".toml",
    ".lock",
    ".sql",
    ".gbnf",
    ".txt",
    ".json",
    ".md",
    ".udl",
}
IGNORED_NAMES = {".DS_Store", "Thumbs.db"}
IGNORED_SUFFIXES = {".swp", ".orig", ".pyc"}
IGNORED_DIRS = {"__pycache__", ".git"}

SINGLE_FILES = (
    "Cargo.toml",
    "Cargo.lock",
    "crates/argon-core/Cargo.toml",
    "crates/argon-core/uniffi.toml",
    "crates/argon-core/build.rs",
)


def _should_include(path: Path) -> bool:
    if any(part in IGNORED_DIRS for part in path.parts):
        return False
    if path.name in IGNORED_NAMES:
        return False
    if path.suffix.lower() in IGNORED_SUFFIXES:
        return False
    return True


def _normalized_bytes(path: Path) -> bytes:
    raw = path.read_bytes()
    if path.suffix.lower() in TEXT_SUFFIXES or path.name == "Cargo.lock":
        raw = raw.replace(b"\r\n", b"\n")
    return raw


def compute_fingerprint(repo_root: Path) -> str:
    root = repo_root.resolve()
    rel_paths: list[str] = []

    for rel in SINGLE_FILES:
        candidate = root / rel
        if candidate.is_file():
            rel_paths.append(rel)

    src_dir = root / "crates" / "argon-core" / "src"
    if src_dir.is_dir():
        for entry in src_dir.rglob("*"):
            if entry.is_file() and _should_include(entry):
                rel_paths.append(entry.relative_to(root).as_posix())

    rel_paths = sorted(set(rel_paths))
    hasher = hashlib.sha256()
    for rel in rel_paths:
        data = _normalized_bytes(root / rel)
        rel_bytes = rel.encode("utf-8")
        hasher.update(len(rel_bytes).to_bytes(4, "big"))
        hasher.update(rel_bytes)
        hasher.update(len(data).to_bytes(8, "big"))
        hasher.update(data)
    return hasher.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parents[1],
        help="Repository root directory (defaults to parent of scripts/).",
    )
    args = parser.parse_args()
    print(compute_fingerprint(args.root))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
