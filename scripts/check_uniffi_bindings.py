#!/usr/bin/env python3
"""Verify UniFFI Kotlin bindings match the packaged ARM64 libargon_core.so."""
from __future__ import annotations

import argparse
from pathlib import Path
import re
import struct
import sys
import zipfile


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_SO = ROOT / "android/app/src/main/jniLibs/arm64-v8a/libargon_core.so"
DEFAULT_KOTLIN = ROOT / "android/app/src/main/java/uniffi/argon_core/argon_core.kt"
NATIVE_ENTRY = "lib/arm64-v8a/libargon_core.so"

ELF_MAGIC = b"\x7fELF"
ELFCLASS64 = 2
ELFDATA2LSB = 1
EM_AARCH64 = 183
SHT_DYNSYM = 11
SHN_UNDEF = 0
STT_FUNC = 2
STB_GLOBAL = 1
STB_WEAK = 2

CONTRACT_SYMBOL = "ffi_argon_core_uniffi_contract_version"
CHECKSUM_PREFIX = "uniffi_argon_core_checksum_"
METADATA_PREFIX = "UNIFFI_META_ARGON_CORE_"

INSN_BTI_C = 0xD503245F
INSN_NOP = 0xD503201F
INSN_RET = 0xD65F03C0
INSN_MOV_W0_WZR = 0x2A1F03E0


def _read_cstr(buf: bytes, offset: int) -> str:
    end = buf.find(b"\x00", offset)
    if end == -1:
        raise ValueError(f"Unterminated ELF string at offset {offset}")
    return buf[offset:end].decode("utf-8", errors="replace")


def _decode_aarch64_const_u32(so_bytes: bytes, file_offset: int, sym_name: str, sym_size: int) -> int:
    max_insns = max(4, sym_size // 4) if sym_size > 0 else 4
    insns: list[int] = []
    for idx in range(max_insns):
        pos = file_offset + idx * 4
        if pos + 4 > len(so_bytes):
            break
        insns.append(struct.unpack_from("<I", so_bytes, pos)[0])

    i = 0
    while i < len(insns) and insns[i] in (INSN_BTI_C, INSN_NOP):
        i += 1

    if i >= len(insns):
        raise ValueError(f"Symbol {sym_name} ended before returning a constant")

    insn = insns[i]
    if insn == INSN_MOV_W0_WZR:
        value = 0
        i += 1
    elif (insn & 0xFFE0001F) == 0x52800000:
        value = (insn >> 5) & 0xFFFF
        i += 1
        if i < len(insns) and (insns[i] & 0xFFE0001F) == 0x72A00000:
            value |= ((insns[i] >> 5) & 0xFFFF) << 16
            i += 1
    else:
        raise ValueError(f"Unsupported instruction sequence in {sym_name}: 0x{insn:08x}")

    if i >= len(insns) or insns[i] != INSN_RET:
        next_insn = f"0x{insns[i]:08x}" if i < len(insns) else "EOF"
        raise ValueError(f"Expected RET after constant load in {sym_name}, got {next_insn}")
    return value


def extract_so_uniffi_api(so_bytes: bytes) -> tuple[int, dict[str, int], int]:
    """Return (contract_version, checksums_by_symbol, metadata_symbol_count)."""
    if len(so_bytes) < 64 or so_bytes[:4] != ELF_MAGIC:
        raise ValueError("Input is not a valid ELF file")
    if so_bytes[4] != ELFCLASS64 or so_bytes[5] != ELFDATA2LSB:
        raise ValueError("Expected a 64-bit little-endian ELF library")
    e_machine = struct.unpack_from("<H", so_bytes, 18)[0]
    if e_machine != EM_AARCH64:
        raise ValueError(f"Expected AArch64 ELF (e_machine=183), got {e_machine}")

    e_shoff = struct.unpack_from("<Q", so_bytes, 40)[0]
    e_shentsize, e_shnum = struct.unpack_from("<HH", so_bytes, 58)
    if e_shoff == 0 or e_shnum == 0 or e_shentsize < 64:
        raise ValueError("ELF file is missing valid section headers")

    sections: list[dict[str, int]] = []
    for idx in range(e_shnum):
        off = e_shoff + idx * e_shentsize
        if off + 64 > len(so_bytes):
            raise ValueError("Truncated ELF section header table")
        sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, _sh_info, _sh_align, sh_entsize = (
            struct.unpack_from("<IIQQQQIIQQ", so_bytes, off)
        )
        sections.append(
            {
                "name": sh_name,
                "type": sh_type,
                "flags": sh_flags,
                "addr": sh_addr,
                "offset": sh_offset,
                "size": sh_size,
                "link": sh_link,
                "entsize": sh_entsize,
            }
        )

    dynsym_sec = next((s for s in sections if s["type"] == SHT_DYNSYM), None)
    if dynsym_sec is None:
        raise ValueError("ELF file is missing .dynsym section")
    if dynsym_sec["entsize"] < 24:
        raise ValueError("Invalid .dynsym entry size")
    if dynsym_sec["link"] >= len(sections):
        raise ValueError("Invalid .dynsym string table link")

    str_sec = sections[dynsym_sec["link"]]
    dynstr = so_bytes[str_sec["offset"] : str_sec["offset"] + str_sec["size"]]

    contract_version: int | None = None
    checksums: dict[str, int] = {}
    meta_count = 0

    sym_start = dynsym_sec["offset"]
    sym_end = sym_start + dynsym_sec["size"]
    entsize = dynsym_sec["entsize"]
    for pos in range(sym_start, sym_end, entsize):
        if pos + 24 > len(so_bytes):
            raise ValueError("Truncated .dynsym entry")
        st_name, st_info, _st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", so_bytes, pos)
        if st_shndx == SHN_UNDEF or st_shndx >= len(sections):
            continue
        name = _read_cstr(dynstr, st_name)
        if name.startswith(METADATA_PREFIX):
            meta_count += 1
            continue
        if name != CONTRACT_SYMBOL and not name.startswith(CHECKSUM_PREFIX):
            continue
        bind = st_info >> 4
        sym_type = st_info & 0x0F
        if bind not in (STB_GLOBAL, STB_WEAK) or sym_type != STT_FUNC:
            continue
        sec = sections[st_shndx]
        if st_value < sec["addr"]:
            raise ValueError(f"Symbol {name} address 0x{st_value:x} precedes section base 0x{sec['addr']:x}")
        file_offset = sec["offset"] + (st_value - sec["addr"])
        value = _decode_aarch64_const_u32(so_bytes, file_offset, name, st_size)
        if name == CONTRACT_SYMBOL:
            contract_version = value
        else:
            checksums[name] = value & 0xFFFF

    if contract_version is None:
        raise ValueError(f"Missing exported symbol {CONTRACT_SYMBOL}")
    if not checksums:
        raise ValueError(f"No exported {CHECKSUM_PREFIX}* symbols found")
    return contract_version, checksums, meta_count


def extract_kotlin_uniffi_api(kotlin_text: str) -> tuple[int, dict[str, int]]:
    """Return (bindings_contract_version, expected_checksums_by_symbol)."""
    if not re.search(r"^\s*uniffiCheckContractApiVersion\s*\(\s*this\s*\)", kotlin_text, re.MULTILINE):
        raise ValueError("Kotlin binding does not invoke uniffiCheckContractApiVersion(this)")
    if not re.search(r"^\s*uniffiCheckApiChecksums\s*\(\s*this\s*\)", kotlin_text, re.MULTILINE):
        raise ValueError("Kotlin binding does not invoke uniffiCheckApiChecksums(this)")

    contract_match = re.search(r"\bbindings_contract_version\s*=\s*(\d+)\b", kotlin_text)
    if not contract_match:
        raise ValueError("Kotlin binding is missing bindings_contract_version declaration")
    contract_version = int(contract_match.group(1))

    fn_match = re.search(r"private\s+fun\s+uniffiCheckApiChecksums\s*\([^)]*\)\s*\{", kotlin_text)
    if not fn_match:
        raise ValueError("Kotlin binding is missing uniffiCheckApiChecksums definition")
    body = kotlin_text[fn_match.end() :]
    depth = 1
    end_idx = -1
    for i, ch in enumerate(body):
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                end_idx = i
                break
    if end_idx != -1:
        body = body[:end_idx]

    checksum_entries = re.findall(
        r"\(\s*lib\.(uniffi_argon_core_checksum_\w+)\s*\(\s*\)\s+and\s+0xFFFF\s*\)\s*!=\s*(\d+)",
        body,
    )
    if not checksum_entries:
        raise ValueError("No checksum assertions found inside uniffiCheckApiChecksums")

    checksums: dict[str, int] = {}
    for sym, expected_str in checksum_entries:
        if sym in checksums:
            raise ValueError(f"Duplicate checksum assertion in Kotlin binding: {sym}")
        checksums[sym] = int(expected_str)
    return contract_version, checksums


def verify_so_bytes_against_kotlin(so_bytes: bytes, kotlin_path: Path, source_label: str) -> None:
    if not kotlin_path.is_file():
        raise ValueError(f"Missing Kotlin UniFFI binding: {kotlin_path}")
    so_contract, so_checksums, meta_count = extract_so_uniffi_api(so_bytes)
    if meta_count == 0:
        raise ValueError(f"{source_label} is missing {METADATA_PREFIX}* symbols in .dynsym")

    kt_contract, kt_checksums = extract_kotlin_uniffi_api(kotlin_path.read_text(encoding="utf-8"))
    errors: list[str] = []

    if kt_contract != so_contract:
        errors.append(
            f"Contract version mismatch: kt={kt_contract} vs so={so_contract}"
        )

    only_kt = sorted(set(kt_checksums) - set(so_checksums))
    only_so = sorted(set(so_checksums) - set(kt_checksums))
    if only_kt:
        errors.append(f"Symbols only in Kotlin ({len(only_kt)}): {', '.join(only_kt)}")
    if only_so:
        errors.append(f"Symbols only in library ({len(only_so)}): {', '.join(only_so)}")

    mismatches = [
        (sym, kt_checksums[sym], so_checksums[sym])
        for sym in sorted(set(kt_checksums) & set(so_checksums))
        if kt_checksums[sym] != so_checksums[sym]
    ]
    if mismatches:
        errors.append(f"Checksum mismatches ({len(mismatches)}):")
        for sym, kv, sv in mismatches:
            errors.append(f"  {sym}: kt={kv} vs so={sv}")

    if errors:
        raise ValueError(
            f"UniFFI binding mismatch between {source_label} and {kotlin_path}:\n"
            + "\n".join(errors)
        )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--so", type=Path)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--kotlin", type=Path)
    args = parser.parse_args(argv)

    if args.so and args.apk:
        parser.error("Supply at most one of --so or --apk")

    kotlin_path = args.kotlin or (args.root / "android/app/src/main/java/uniffi/argon_core/argon_core.kt")
    if args.apk:
        with zipfile.ZipFile(args.apk) as archive:
            so_bytes = archive.read(NATIVE_ENTRY)
        label = f"{args.apk}!{NATIVE_ENTRY}"
    else:
        so_path = args.so or (args.root / "android/app/src/main/jniLibs/arm64-v8a/libargon_core.so")
        so_bytes = so_path.read_bytes()
        label = str(so_path)

    try:
        verify_so_bytes_against_kotlin(so_bytes, kotlin_path, label)
    except Exception as exc:
        print(f"FAIL [UniFFI ABI]: {exc}", file=sys.stderr)
        return 1

    so_contract, so_checksums, meta_count = extract_so_uniffi_api(so_bytes)
    print(
        f"UniFFI bindings OK: contract={so_contract}, "
        f"checksums={len(so_checksums)}/{len(so_checksums)}, "
        f"metadata_symbols={meta_count}, source={label}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
