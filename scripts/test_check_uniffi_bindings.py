#!/usr/bin/env python3
"""Unit tests for scripts/check_uniffi_bindings.py."""
from __future__ import annotations

from pathlib import Path
import struct
import tempfile
import unittest

import check_uniffi_bindings as checker


def _movz_w0(imm16: int) -> int:
    return 0x52800000 | ((imm16 & 0xFFFF) << 5)


def _ret() -> int:
    return 0xD65F03C0


def _build_synthetic_aarch64_so(contract_version: int, checksums: dict[str, int], include_meta: bool = True) -> bytes:
    """Build a minimal ELF64 little-endian AArch64 shared object for testing."""
    ehdr_size = 64
    shdr_size = 64
    text_offset = ehdr_size
    text_vaddr = 0x1000

    text_chunks: list[bytes] = []
    sym_funcs: list[tuple[str, int, int]] = []
    cur = 0

    def add_func(name: str, value: int) -> None:
        nonlocal cur
        code = struct.pack("<II", _movz_w0(value), _ret())
        text_chunks.append(code)
        sym_funcs.append((name, text_vaddr + cur, len(code)))
        cur += len(code)

    add_func(checker.CONTRACT_SYMBOL, contract_version)
    for name, value in sorted(checksums.items()):
        add_func(name, value)

    text_bytes = b"".join(text_chunks)

    dynstr = bytearray(b"\x00")
    str_offsets: dict[str, int] = {}

    def intern(name: str) -> int:
        if name not in str_offsets:
            str_offsets[name] = len(dynstr)
            dynstr.extend(name.encode("utf-8") + b"\x00")
        return str_offsets[name]

    dynsym = bytearray(struct.pack("<IBBHQQ", 0, 0, 0, 0, 0, 0))
    for name, vaddr, size in sym_funcs:
        st_info = (checker.STB_GLOBAL << 4) | checker.STT_FUNC
        dynsym.extend(struct.pack("<IBBHQQ", intern(name), st_info, 0, 1, vaddr, size))
    if include_meta:
        st_info = (checker.STB_GLOBAL << 4) | 1
        dynsym.extend(struct.pack("<IBBHQQ", intern(f"{checker.METADATA_PREFIX}DUMMY"), st_info, 0, 1, text_vaddr, 1))

    dynstr_bytes = bytes(dynstr)
    dynsym_bytes = bytes(dynsym)

    dynstr_offset = text_offset + len(text_bytes)
    dynsym_offset = dynstr_offset + len(dynstr_bytes)
    shoff = dynsym_offset + len(dynsym_bytes)

    e_ident = b"\x7fELF" + bytes([checker.ELFCLASS64, checker.ELFDATA2LSB, 1, 0]) + b"\x00" * 8
    ehdr = struct.pack(
        "<16sHHIQQQIHHHHHH",
        e_ident,
        3,
        checker.EM_AARCH64,
        1,
        0,
        0,
        shoff,
        0,
        ehdr_size,
        0,
        0,
        shdr_size,
        4,
        0,
    )

    sh_null = struct.pack("<IIQQQQIIQQ", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
    sh_text = struct.pack("<IIQQQQIIQQ", 0, 1, 6, text_vaddr, text_offset, len(text_bytes), 0, 0, 4, 0)
    sh_dynstr = struct.pack("<IIQQQQIIQQ", 0, 3, 2, 0, dynstr_offset, len(dynstr_bytes), 0, 0, 1, 0)
    sh_dynsym = struct.pack("<IIQQQQIIQQ", 0, checker.SHT_DYNSYM, 2, 0, dynsym_offset, len(dynsym_bytes), 2, 1, 8, 24)

    return ehdr + text_bytes + dynstr_bytes + dynsym_bytes + sh_null + sh_text + sh_dynstr + sh_dynsym


def _build_kotlin_binding(
    contract_version: int,
    checksums: dict[str, int],
    call_checksums: bool = True,
) -> str:
    checksum_calls = "    uniffiCheckApiChecksums(this)\n" if call_checksums else ""
    checks = "\n".join(
        f'    if ((lib.{sym}() and 0xFFFF) != {val}) {{\n'
        '        throw RuntimeException("UniFFI API checksum mismatch")\n'
        '    }'
        for sym, val in sorted(checksums.items())
    )
    return (
        "init {\n"
        "    uniffiCheckContractApiVersion(this)\n"
        f"{checksum_calls}"
        "}\n"
        "private fun uniffiCheckContractApiVersion(lib: IntegrityCheckingUniffiLib) {\n"
        f"    val bindings_contract_version = {contract_version}\n"
        "}\n"
        "private fun uniffiCheckApiChecksums(lib: IntegrityCheckingUniffiLib) {\n"
        f"{checks}\n"
        "}\n"
    )


class CheckUniffiBindingsTests(unittest.TestCase):
    def _verify(self, so_bytes: bytes, kt_text: str) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            kt_path = Path(tmp) / "argon_core.kt"
            kt_path.write_text(kt_text, encoding="utf-8")
            checker.verify_so_bytes_against_kotlin(so_bytes, kt_path, "synthetic.so")

    def test_matching_contract_and_checksums_pass(self) -> None:
        sums = {
            "uniffi_argon_core_checksum_method_argoncore_accept_captured_credit": 194,
            "uniffi_argon_core_checksum_method_argoncore_analyze_message_with_llm_ru": 43891,
        }
        self._verify(_build_synthetic_aarch64_so(33, sums), _build_kotlin_binding(33, sums))

    def test_detects_analyze_message_checksum_mismatch(self) -> None:
        so_sums = {
            "uniffi_argon_core_checksum_method_argoncore_analyze_message_with_llm_ru": 43891,
        }
        kt_sums = {
            "uniffi_argon_core_checksum_method_argoncore_analyze_message_with_llm_ru": 10956,
        }
        with self.assertRaisesRegex(
            ValueError,
            r"uniffi_argon_core_checksum_method_argoncore_analyze_message_with_llm_ru: kt=10956 vs so=43891",
        ):
            self._verify(_build_synthetic_aarch64_so(33, so_sums), _build_kotlin_binding(33, kt_sums))

    def test_detects_missing_and_extra_symbols(self) -> None:
        so_sums = {"uniffi_argon_core_checksum_a": 1, "uniffi_argon_core_checksum_b": 2}
        kt_sums = {"uniffi_argon_core_checksum_a": 1, "uniffi_argon_core_checksum_c": 3}
        with self.assertRaises(ValueError) as ctx:
            self._verify(_build_synthetic_aarch64_so(33, so_sums), _build_kotlin_binding(33, kt_sums))
        msg = str(ctx.exception)
        self.assertIn("uniffi_argon_core_checksum_c", msg)
        self.assertIn("uniffi_argon_core_checksum_b", msg)

    def test_detects_contract_version_mismatch(self) -> None:
        sums = {"uniffi_argon_core_checksum_a": 1}
        with self.assertRaisesRegex(ValueError, r"Contract version mismatch: kt=32 vs so=33"):
            self._verify(_build_synthetic_aarch64_so(33, sums), _build_kotlin_binding(32, sums))

    def test_rejects_disabled_checksum_check_call(self) -> None:
        sums = {"uniffi_argon_core_checksum_a": 1}
        with self.assertRaisesRegex(ValueError, r"does not invoke uniffiCheckApiChecksums"):
            self._verify(
                _build_synthetic_aarch64_so(33, sums),
                _build_kotlin_binding(33, sums, call_checksums=False),
            )

    def test_rejects_missing_metadata_symbols(self) -> None:
        sums = {"uniffi_argon_core_checksum_a": 1}
        with self.assertRaisesRegex(ValueError, r"missing UNIFFI_META_ARGON_CORE_\* symbols"):
            self._verify(
                _build_synthetic_aarch64_so(33, sums, include_meta=False),
                _build_kotlin_binding(33, sums),
            )


if __name__ == "__main__":
    unittest.main()
