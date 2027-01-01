#!/usr/bin/env python3
"""Deterministically amalgamate vendored OpenJPEG 2.5.x C sources into parallel C shards.

Produces eleven files in the output directory:
  - openjp2_internal.h       (common internal headers + input SHA-256 manifest)
  - openjp2_amalgam_01.c ..  (7 balanced deterministic C shards covering all 22 OpenJPEG TUs,
    openjp2_amalgam_07.c      with t1.c split across shards 06 and 07)
  - openjpeg.h               (public OpenJPEG header)
  - opj_config.h             (pinned OpenJPEG version header)
  - LICENSE                  (OpenJPEG BSD-2-Clause license)

Usage:
  python3 tools/j2k/amalgamate_openjpeg.py \\
    --source-dir /path/to/openjpeg-2.5.3/src/lib/openjp2 \\
    --license /path/to/openjpeg-2.5.3/LICENSE \\
    --output-dir app/src/main/cpp/third_party/openjpeg

  python3 tools/j2k/amalgamate_openjpeg.py \\
    --from-amalgam app/src/main/cpp/third_party/openjpeg/openjp2_amalgam.c \\
    --output-dir app/src/main/cpp/third_party/openjpeg

  python3 tools/j2k/amalgamate_openjpeg.py \\
    --from-shards app/src/main/cpp/third_party/openjpeg \\
    --output-dir app/src/main/cpp/third_party/openjpeg
"""

from __future__ import annotations

import argparse
import hashlib
import re
import sys
from pathlib import Path

DEFAULT_VERSION = "2.5.3"

# Canonical sorted list of OpenJPEG 2.5.x translation units required by Linkpoint.
OPENJPEG_C_SOURCES: tuple[str, ...] = (
    "bio.c",
    "cio.c",
    "dwt.c",
    "event.c",
    "function_list.c",
    "ht_dec.c",
    "image.c",
    "invert.c",
    "j2k.c",
    "jp2.c",
    "mct.c",
    "mqc.c",
    "openjpeg.c",
    "opj_clock.c",
    "opj_malloc.c",
    "pi.c",
    "sparse_array.c",
    "t1.c",
    "t2.c",
    "tcd.c",
    "tgt.c",
    "thread.c",
)

T1_PART_DECODE_CLN_AND_DRIVER = "t1.c#decode_cln_and_driver"
T1_PART_SIG_REF_AND_ENCODE = "t1.c#sig_ref_and_encode"

# Deterministic balanced shard assignment across 7 parallel translation units.
# t1.c is split across shards 06 and 07 to eliminate the Tier-1 compile tail in clang and gcc.
OPENJPEG_SHARDS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("openjp2_amalgam_01.c", ("j2k.c",)),
    ("openjp2_amalgam_02.c", ("dwt.c", "jp2.c")),
    ("openjp2_amalgam_03.c", ("ht_dec.c",)),
    ("openjp2_amalgam_04.c", ("tcd.c", "pi.c", "t2.c", "tgt.c")),
    (
        "openjp2_amalgam_05.c",
        (
            "bio.c",
            "cio.c",
            "event.c",
            "function_list.c",
            "image.c",
            "invert.c",
            "mct.c",
            "mqc.c",
            "openjpeg.c",
            "opj_clock.c",
            "opj_malloc.c",
            "sparse_array.c",
            "thread.c",
        ),
    ),
    ("openjp2_amalgam_06.c", (T1_PART_DECODE_CLN_AND_DRIVER,)),
    ("openjp2_amalgam_07.c", (T1_PART_SIG_REF_AND_ENCODE,)),
)

_EXPECTED_SHARD_UNITS: tuple[str, ...] = tuple(
    unit
    for src in OPENJPEG_C_SOURCES
    for unit in (
        (T1_PART_DECODE_CLN_AND_DRIVER, T1_PART_SIG_REF_AND_ENCODE) if src == "t1.c" else (src,)
    )
)
_SHARD_SOURCE_LIST = [src for _, srcs in OPENJPEG_SHARDS for src in srcs]
assert len(_SHARD_SOURCE_LIST) == len(_EXPECTED_SHARD_UNITS) and set(_SHARD_SOURCE_LIST) == set(
    _EXPECTED_SHARD_UNITS
), "OPENJPEG_SHARDS must partition OPENJPEG_C_SOURCES (with t1.c split into 2 parts) exactly"

# Functions exclusive to openjp2_amalgam_06.c (t1.c cleanup decode pass, lifecycle, and decode driver).
T1_DECODE_CLN_AND_DRIVER_FUNCS: frozenset[str] = frozenset(
    {
        "opj_t1_dec_clnpass_step",
        "opj_t1_dec_clnpass_check_segsym",
        "opj_t1_dec_clnpass_64x64_novsc",
        "opj_t1_dec_clnpass_64x64_vsc",
        "opj_t1_dec_clnpass_generic_novsc",
        "opj_t1_dec_clnpass_generic_vsc",
        "opj_t1_dec_clnpass",
        "opj_t1_create",
        "opj_t1_destroy",
        "opj_t1_clbl_decode_processor",
        "opj_t1_decode_cblks",
        "opj_t1_decode_cblk",
    }
)

# Functions exclusive to openjp2_amalgam_07.c (t1.c sig/ref decode passes and all Tier-1 encode routines).
T1_SIG_REF_AND_ENCODE_FUNCS: frozenset[str] = frozenset(
    {
        "opj_t1_getnmsedec_sig",
        "opj_t1_getnmsedec_ref",
        "opj_t1_dec_sigpass_step_raw",
        "opj_t1_dec_sigpass_step_mqc",
        "opj_t1_enc_sigpass",
        "opj_t1_dec_sigpass_raw",
        "opj_t1_dec_sigpass_mqc_64x64_novsc",
        "opj_t1_dec_sigpass_mqc_64x64_vsc",
        "opj_t1_dec_sigpass_mqc_generic_novsc",
        "opj_t1_dec_sigpass_mqc_generic_vsc",
        "opj_t1_dec_sigpass_mqc",
        "opj_t1_dec_refpass_step_raw",
        "opj_t1_dec_refpass_step_mqc",
        "opj_t1_enc_refpass",
        "opj_t1_dec_refpass_raw",
        "opj_t1_dec_refpass_mqc_64x64",
        "opj_t1_dec_refpass_mqc_generic",
        "opj_t1_dec_refpass_mqc",
        "opj_t1_enc_clnpass",
        "opj_t1_getwmsedec",
        "opj_t1_cblk_encode_processor",
        "opj_t1_encode_cblks",
        "opj_t1_enc_is_term_pass",
        "opj_t1_encode_cblk",
    }
)

# Pass-level entry points defined in shard 07 and called from opj_t1_decode_cblk in shard 06.
T1_CROSS_SHARD_PASS_FUNCS: tuple[str, ...] = (
    "opj_t1_dec_sigpass_raw",
    "opj_t1_dec_sigpass_mqc",
    "opj_t1_dec_refpass_raw",
    "opj_t1_dec_refpass_mqc",
)

T1_CROSS_SHARD_EXTERN_DECLS = (
    "/* [amalgam] Cross-shard Tier-1 pass entry points defined in openjp2_amalgam_07.c */\n"
    "extern void opj_t1_dec_sigpass_raw(opj_t1_t *t1, OPJ_INT32 bpno, OPJ_INT32 cblksty);\n"
    "extern void opj_t1_dec_sigpass_mqc(opj_t1_t *t1, OPJ_INT32 bpno, OPJ_INT32 cblksty);\n"
    "extern void opj_t1_dec_refpass_raw(opj_t1_t *t1, OPJ_INT32 bpno);\n"
    "extern void opj_t1_dec_refpass_mqc(opj_t1_t *t1, OPJ_INT32 bpno);\n"
)

# Public headers kept as standalone files in the output directory so C/C++ callers
# (such as app/src/main/cpp/linkpoint_j2k.cpp) can `#include "openjpeg.h"` directly.
EXTERNAL_PUBLIC_HEADERS: frozenset[str] = frozenset({"openjpeg.h", "opj_config.h"})

# Optional upstream headers guarded by #ifdef USE_JPIP / #ifdef USE_JPWL that are not
# built or vendored in Linkpoint.
OPTIONAL_ABSENT_HEADERS: frozenset[str] = frozenset(
    {
        "cidx_manager.h",
        "indexbox_manager.h",
        "openjpwl/jpwl.h",
    }
)

# File-local static symbols that share a name across separate upstream .c files and
# must be renamed in one translation unit when amalgamated.
STATIC_SYMBOL_RENAMES: dict[str, tuple[tuple[str, str], ...]] = {
    "ht_dec.c": (("opj_t1_allocate_buffers", "opj_ht_dec_t1_allocate_buffers"),),
}

# Macros that must remain defined across the amalgamated translation unit.
PRESERVED_MACROS: frozenset[str] = frozenset(
    {
        "OPJ_SKIP_POISON",
        "OPJ_UNUSED",
        "SIZE_MAX",
    }
)

LOCAL_INCLUDE_RE = re.compile(r'^(\s*)#\s*include\s*"([^"]+)"(.*)$')
DEFINE_RE = re.compile(r"^\s*#\s*define\s+([A-Za-z_][A-Za-z0-9_]*)")
SKIP_POISON_DEFINE_RE = re.compile(r"^\s*#\s*define\s+OPJ_SKIP_POISON\b")
MALLOC_POISON_PRAGMA_RE = re.compile(
    r"^\s*#\s*pragma\s+GCC\s+poison\s+.*\bmalloc\b"
)
PI_UINT32_OVERRIDE_RE = re.compile(
    r"^\s*#\s*define\s+OPJ_UINT32_SEMANTICALLY_BUT_INT32\b"
)
VERSION_DEFINE_RE = re.compile(
    r"^\s*#\s*define\s+OPJ_VERSION_(MAJOR|MINOR|BUILD)\s+(\d+)\b",
    re.MULTILINE,
)


def _render_default_opj_config_h(version: str) -> str:
    parts = version.split(".")
    if len(parts) != 3 or not all(p.isdigit() for p in parts):
        raise ValueError(f"Expected semantic version MAJOR.MINOR.BUILD, got '{version}'")
    major, minor, build = parts
    return (
        "#ifndef OPJ_CONFIG_H_INCLUDED\n"
        "#define OPJ_CONFIG_H_INCLUDED\n"
        "\n"
        f"/* OpenJPEG {version} vendored configuration for Linkpoint Android & host builds. */\n"
        f"#define OPJ_VERSION_MAJOR {major}\n"
        f"#define OPJ_VERSION_MINOR {minor}\n"
        f"#define OPJ_VERSION_BUILD {build}\n"
        "\n"
        "#endif\n"
    )


def _render_default_opj_config_private_h(version: str) -> str:
    return (
        "#ifndef OPJ_CONFIG_PRIVATE_H_INCLUDED\n"
        "#define OPJ_CONFIG_PRIVATE_H_INCLUDED\n"
        "\n"
        f"/* OpenJPEG {version} vendored private configuration for Android NDK & POSIX hosts. */\n"
        f'#define OPJ_PACKAGE_VERSION "{version}"\n'
        "\n"
        "#define _LARGEFILE_SOURCE\n"
        "#define _FILE_OFFSET_BITS 64\n"
        "#define OPJ_HAVE_FSEEKO 1\n"
        "\n"
        "#if defined(__linux__) || defined(__ANDROID__)\n"
        "#define OPJ_HAVE_MALLOC_H 1\n"
        "#endif\n"
        "\n"
        "#if defined(__unix__) || defined(__APPLE__) || defined(__ANDROID__)\n"
        "#define OPJ_HAVE_POSIX_MEMALIGN 1\n"
        "#endif\n"
        "\n"
        "#if defined(_WIN32)\n"
        "#define OPJ_HAVE__ALIGNED_MALLOC 1\n"
        "#endif\n"
        "\n"
        "#if !defined(_POSIX_C_SOURCE) && !defined(_WIN32)\n"
        "#if defined(OPJ_HAVE_FSEEKO) || defined(OPJ_HAVE_POSIX_MEMALIGN)\n"
        "#define _POSIX_C_SOURCE 200112L\n"
        "#endif\n"
        "#endif\n"
        "\n"
        "#if defined(__BYTE_ORDER__) && defined(__ORDER_BIG_ENDIAN__)\n"
        "#if __BYTE_ORDER__ == __ORDER_BIG_ENDIAN__\n"
        "#define OPJ_BIG_ENDIAN 1\n"
        "#endif\n"
        "#elif defined(__BIG_ENDIAN__)\n"
        "#define OPJ_BIG_ENDIAN 1\n"
        "#endif\n"
        "\n"
        "#endif\n"
    )


def _normalize_newlines(text: str) -> str:
    return text.replace("\r\n", "\n").replace("\r", "\n")


def _sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def _detect_version(opj_config_text: str) -> str | None:
    found = dict(VERSION_DEFINE_RE.findall(opj_config_text))
    if {"MAJOR", "MINOR", "BUILD"} <= found.keys():
        return f"{found['MAJOR']}.{found['MINOR']}.{found['BUILD']}"
    return None


def _read_source_text(
    source_dir: Path,
    rel_name: str,
    virtual_files: dict[str, str],
) -> str:
    if rel_name in virtual_files:
        return virtual_files[rel_name]
    path = source_dir / rel_name
    if not path.is_file():
        raise FileNotFoundError(f"Required OpenJPEG source file not found: {path}")
    return _normalize_newlines(path.read_text(encoding="utf-8"))


def _inline_header(
    header_name: str,
    source_dir: Path,
    virtual_files: dict[str, str],
    inlined_headers: set[str],
    checksums: dict[str, str],
) -> list[str]:
    if header_name in inlined_headers:
        return [f"/* [amalgam] already included: {header_name} */\n"]

    inlined_headers.add(header_name)
    text = _read_source_text(source_dir, header_name, virtual_files)
    checksums[header_name] = _sha256_text(text)

    out: list[str] = [f"/* ===== BEGIN HEADER: {header_name} ===== */\n"]
    for line in text.splitlines(keepends=True):
        m = LOCAL_INCLUDE_RE.match(line)
        if m:
            inc_name = m.group(2)
            if inc_name in EXTERNAL_PUBLIC_HEADERS:
                out.append(line)
            elif inc_name in OPTIONAL_ABSENT_HEADERS:
                out.append(line)
            else:
                out.extend(
                    _inline_header(
                        inc_name,
                        source_dir,
                        virtual_files,
                        inlined_headers,
                        checksums,
                    )
                )
        else:
            out.append(line)
    if out and not out[-1].endswith("\n"):
        out.append("\n")
    out.append(f"/* ===== END HEADER: {header_name} ===== */\n")
    return out


def _find_top_level_c_functions(lines: list[str]) -> list[tuple[str, int, int]]:
    """Return (name, start_idx, end_idx) for top-level C function definitions in lines."""
    funcs: list[tuple[str, int, int]] = []
    i = 0
    n = len(lines)
    while i < n:
        line = lines[i]
        if line.startswith(("static ", "OPJ_", "void ", "opj_t1_t*")) and not line.startswith(
            "static const "
        ):
            sig_start = i
            j = i
            buf = ""
            while j < n:
                buf += lines[j]
                if ";" in lines[j] and "{" not in buf:
                    break
                if "{" in lines[j]:
                    break
                j += 1
            if "{" in buf:
                k = j
                while k < n and not lines[k].startswith("}"):
                    k += 1
                if k >= n:
                    raise ValueError(f"Unterminated function starting at line {sig_start + 1}")
                match = re.search(r"([A-Za-z_][A-Za-z0-9_]*)\s*\(", buf)
                if match:
                    funcs.append((match.group(1), sig_start, k))
                i = k + 1
                continue
        i += 1
    return funcs


def _split_t1_source_block(t1_block: str) -> dict[str, str]:
    """Deterministically split the amalgamated t1.c block into two balanced translation units."""
    lines = t1_block.splitlines(keepends=True)
    funcs = _find_top_level_c_functions(lines)
    found_names = {name for name, _, _ in funcs}
    expected_names = T1_DECODE_CLN_AND_DRIVER_FUNCS | T1_SIG_REF_AND_ENCODE_FUNCS
    missing = sorted(expected_names - found_names)
    if missing:
        raise ValueError(
            "Cannot split t1.c: expected function definition(s) not found: " + ", ".join(missing)
        )

    def _build_part(
        *,
        part_name: str,
        drop_funcs: frozenset[str],
        insert_cross_externs: bool,
        promote_cross_defs: bool,
    ) -> str:
        drop_ranges = [(start, end) for name, start, end in funcs if name in drop_funcs]
        kept_lines = [
            line
            for idx, line in enumerate(lines)
            if not any(start <= idx <= end for start, end in drop_ranges)
        ]
        text = "".join(kept_lines)

        # Strip static forward declarations for functions that live only in the other shard.
        for fn_name in sorted(drop_funcs):
            text = re.sub(
                rf"^static\s+[^;{{]*\b{re.escape(fn_name)}\s*\([^;{{]*;\n",
                "",
                text,
                flags=re.MULTILINE,
            )

        if insert_cross_externs:
            anchor = "static INLINE OPJ_BYTE opj_t1_getctxno_zc("
            if anchor not in text:
                raise ValueError(f"Could not find anchor '{anchor}' while building {part_name}")
            text = text.replace(anchor, T1_CROSS_SHARD_EXTERN_DECLS + anchor, 1)

        if promote_cross_defs:
            for fn_name in T1_CROSS_SHARD_PASS_FUNCS:
                text, count = re.subn(
                    rf"^static\s+(void\s+{re.escape(fn_name)}\s*\()",
                    r"\1",
                    text,
                    flags=re.MULTILINE,
                )
                if count == 0:
                    raise ValueError(
                        f"Could not promote cross-shard function '{fn_name}' in {part_name}"
                    )

        begin_src = "/* ===== BEGIN SOURCE: t1.c ===== */\n"
        end_src = "/* ===== END SOURCE: t1.c ===== */\n"
        if begin_src not in text or end_src not in text:
            raise ValueError(f"Missing t1.c source block markers while building {part_name}")
        text = text.replace(begin_src, f"/* ===== BEGIN SOURCE: {part_name} ===== */\n", 1)
        text = text.replace(end_src, f"/* ===== END SOURCE: {part_name} ===== */\n", 1)
        return text

    return {
        T1_PART_DECODE_CLN_AND_DRIVER: _build_part(
            part_name=T1_PART_DECODE_CLN_AND_DRIVER,
            drop_funcs=T1_SIG_REF_AND_ENCODE_FUNCS,
            insert_cross_externs=True,
            promote_cross_defs=False,
        ),
        T1_PART_SIG_REF_AND_ENCODE: _build_part(
            part_name=T1_PART_SIG_REF_AND_ENCODE,
            drop_funcs=T1_DECODE_CLN_AND_DRIVER_FUNCS,
            insert_cross_externs=False,
            promote_cross_defs=True,
        ),
    }


def _expand_split_source_blocks(source_blocks: dict[str, str]) -> dict[str, str]:
    """Expand unsplit t1.c into its two balanced shard blocks when present."""
    expanded = dict(source_blocks)
    if "t1.c" in expanded:
        t1_block = expanded.pop("t1.c")
        expanded.update(_split_t1_source_block(t1_block))
    return expanded


def _resolve_license(source_dir: Path, license_arg: Path | None) -> Path:
    candidates: list[Path] = []
    if license_arg is not None:
        candidates.append(license_arg)
    else:
        candidates.extend(
            [
                source_dir / "LICENSE",
                source_dir.parent / "LICENSE",
                source_dir.parent.parent / "LICENSE",
                source_dir.parent.parent.parent / "LICENSE",
            ]
        )
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    raise FileNotFoundError(
        "Could not locate OpenJPEG LICENSE file. Pass --license /path/to/LICENSE."
    )


def amalgamate_openjpeg(
    source_dir: Path,
    output_dir: Path,
    *,
    license_path: Path | None = None,
    version: str | None = None,
) -> dict[str, str]:
    """Generate amalgamated OpenJPEG outputs in output_dir and return output SHA-256 digests."""
    resolved_source = source_dir.resolve()
    resolved_output = output_dir.resolve()

    resolved_license = _resolve_license(resolved_source, license_path)
    license_text = _normalize_newlines(resolved_license.read_text(encoding="utf-8"))

    openjpeg_h_path = resolved_source / "openjpeg.h"
    if not openjpeg_h_path.is_file():
        raise FileNotFoundError(f"Required public header not found: {openjpeg_h_path}")
    openjpeg_h_text = _normalize_newlines(openjpeg_h_path.read_text(encoding="utf-8"))

    opj_config_h_path = resolved_source / "opj_config.h"
    if opj_config_h_path.is_file():
        opj_config_h_text = _normalize_newlines(opj_config_h_path.read_text(encoding="utf-8"))
        detected = _detect_version(opj_config_h_text)
        effective_version = version or detected or DEFAULT_VERSION
        if version is not None and detected is not None and detected != version:
            opj_config_h_text = _render_default_opj_config_h(version)
    else:
        effective_version = version or DEFAULT_VERSION
        opj_config_h_text = _render_default_opj_config_h(effective_version)

    virtual_files: dict[str, str] = {}
    opj_config_private_path = resolved_source / "opj_config_private.h"
    if not opj_config_private_path.is_file():
        virtual_files["opj_config_private.h"] = _render_default_opj_config_private_h(
            effective_version
        )

    checksums: dict[str, str] = {
        "LICENSE": _sha256_text(license_text),
        "opj_config.h": _sha256_text(opj_config_h_text),
        "openjpeg.h": _sha256_text(openjpeg_h_text),
    }

    inlined_headers: set[str] = set()
    header_lines = _inline_header(
        "opj_includes.h",
        resolved_source,
        virtual_files,
        inlined_headers,
        checksums,
    )

    header_macros: set[str] = set(PRESERVED_MACROS)
    for line in header_lines:
        m = DEFINE_RE.match(line)
        if m:
            header_macros.add(m.group(1))
    for line in openjpeg_h_text.splitlines():
        m = DEFINE_RE.match(line)
        if m:
            header_macros.add(m.group(1))
    for line in opj_config_h_text.splitlines():
        m = DEFINE_RE.match(line)
        if m:
            header_macros.add(m.group(1))

    source_blocks: dict[str, str] = {}
    for c_name in OPENJPEG_C_SOURCES:
        c_text = _read_source_text(resolved_source, c_name, virtual_files)
        checksums[c_name] = _sha256_text(c_text)

        renames = STATIC_SYMBOL_RENAMES.get(c_name, ())
        local_macros: list[str] = []
        seen_local_macros: set[str] = set()
        # Track file-local headers independently per source so each shard is self-contained.
        source_inlined_headers = set(inlined_headers)

        block_lines: list[str] = [f"\n/* ===== BEGIN SOURCE: {c_name} ===== */\n"]
        for orig_sym, renamed_sym in renames:
            block_lines.append(f"#define {orig_sym} {renamed_sym}\n")

        for line in c_text.splitlines(keepends=True):
            if SKIP_POISON_DEFINE_RE.match(line):
                block_lines.append("/* [amalgam] OPJ_SKIP_POISON defined in openjp2_internal.h */\n")
                continue

            if MALLOC_POISON_PRAGMA_RE.match(line):
                block_lines.append(
                    "/* [amalgam] omitted #pragma GCC poison for amalgamated TU */\n"
                )
                continue

            if PI_UINT32_OVERRIDE_RE.match(line):
                block_lines.append(
                    "/* [amalgam] OPJ_UINT32_SEMANTICALLY_BUT_INT32 already set by openjpeg.h */\n"
                )
                continue

            inc_match = LOCAL_INCLUDE_RE.match(line)
            if inc_match:
                inc_name = inc_match.group(2)
                if inc_name in source_inlined_headers:
                    block_lines.append(f"/* [amalgam] already included: {inc_name} */\n")
                    continue
                if inc_name in EXTERNAL_PUBLIC_HEADERS or inc_name in OPTIONAL_ABSENT_HEADERS:
                    block_lines.append(line)
                    continue
                lut_lines = _inline_header(
                    inc_name,
                    resolved_source,
                    virtual_files,
                    source_inlined_headers,
                    checksums,
                )
                block_lines.extend(lut_lines)
                continue

            def_match = DEFINE_RE.match(line)
            if def_match:
                macro_name = def_match.group(1)
                if macro_name not in header_macros and macro_name not in seen_local_macros:
                    seen_local_macros.add(macro_name)
                    local_macros.append(macro_name)

            block_lines.append(line)

        if block_lines and not block_lines[-1].endswith("\n"):
            block_lines.append("\n")

        for macro_name in reversed(local_macros):
            block_lines.append(f"#undef {macro_name}\n")
        for orig_sym, _ in reversed(renames):
            block_lines.append(f"#undef {orig_sym}\n")

        block_lines.append(f"/* ===== END SOURCE: {c_name} ===== */\n")
        source_blocks[c_name] = "".join(block_lines)

    banner_lines = [
        "/*\n",
        f" * OpenJPEG {effective_version} deterministic sharded amalgamation for Linkpoint-Android.\n",
        " *\n",
        " * Generated by: tools/j2k/amalgamate_openjpeg.py\n",
        " * License: BSD-2-Clause (see LICENSE in this directory)\n",
        " *\n",
        " * Input file SHA-256 manifest:\n",
    ]
    for name in sorted(checksums):
        banner_lines.append(f" *   {checksums[name]}  {name}\n")
    banner_lines.extend(
        [
            " */\n",
            "\n",
            "#ifndef OPENJP2_INTERNAL_H_INCLUDED\n",
            "#define OPENJP2_INTERNAL_H_INCLUDED\n",
            "\n",
            "/* Prevent #pragma GCC poison from blocking opj_malloc.c / dwt.c / t1.c in this TU. */\n",
            "#ifndef OPJ_SKIP_POISON\n",
            "#define OPJ_SKIP_POISON 1\n",
            "#endif\n",
            "\n",
        ]
    )

    internal_h_text = (
        "".join(banner_lines)
        + "".join(header_lines)
        + "\n#endif /* OPENJP2_INTERNAL_H_INCLUDED */\n"
    )

    shard_blocks = _expand_split_source_blocks(source_blocks)

    resolved_output.mkdir(parents=True, exist_ok=True)
    outputs: dict[str, str] = {
        "LICENSE": license_text,
        "opj_config.h": opj_config_h_text,
        "openjpeg.h": openjpeg_h_text,
        "openjp2_internal.h": internal_h_text,
    }
    for shard_name, shard_sources in OPENJPEG_SHARDS:
        shard_banner = (
            "/*\n"
            f" * OpenJPEG {effective_version} deterministic amalgamation shard ({shard_name}).\n"
            " * Generated by: tools/j2k/amalgamate_openjpeg.py\n"
            f" * Sources: {', '.join(shard_sources)}\n"
            " * Full input SHA-256 manifest: see openjp2_internal.h\n"
            " */\n"
            "\n"
            '#include "openjp2_internal.h"\n'
        )
        outputs[shard_name] = shard_banner + "".join(shard_blocks[src] for src in shard_sources)

    output_digests: dict[str, str] = {}
    for filename, content in outputs.items():
        target = resolved_output / filename
        target.write_text(content, encoding="utf-8", newline="\n")
        output_digests[filename] = _sha256_text(content)

    return output_digests


def split_existing_openjpeg_amalgam(
    amalgam_path: Path,
    output_dir: Path,
) -> dict[str, str]:
    """Deterministically split an existing monolithic openjp2_amalgam.c into openjp2_internal.h + shards."""
    text = _normalize_newlines(amalgam_path.read_text(encoding="utf-8"))
    header_end_marker = "/* ===== END HEADER: opj_includes.h ===== */\n"
    header_end_idx = text.find(header_end_marker)
    if header_end_idx < 0:
        raise ValueError(f"Could not find '{header_end_marker.strip()}' in {amalgam_path}")
    header_prefix = text[: header_end_idx + len(header_end_marker)]
    version_match = re.search(r"OpenJPEG\s+(\d+\.\d+\.\d+)", header_prefix)
    effective_version = version_match.group(1) if version_match else DEFAULT_VERSION

    # Wrap the extracted banner + opj_includes.h in an include guard.
    banner_end_idx = header_prefix.find("*/\n")
    if banner_end_idx < 0:
        raise ValueError(f"Could not locate top banner comment in {amalgam_path}")
    banner_part = header_prefix[: banner_end_idx + len("*/\n")]
    rest_header_part = header_prefix[banner_end_idx + len("*/\n") :]
    internal_h_text = (
        banner_part
        + "\n#ifndef OPENJP2_INTERNAL_H_INCLUDED\n#define OPENJP2_INTERNAL_H_INCLUDED\n"
        + rest_header_part
        + "\n#endif /* OPENJP2_INTERNAL_H_INCLUDED */\n"
    )

    body_text = text[header_end_idx + len(header_end_marker) :]
    source_blocks: dict[str, str] = {}
    for c_name in OPENJPEG_C_SOURCES:
        begin_marker = f"/* ===== BEGIN SOURCE: {c_name} ===== */\n"
        end_marker = f"/* ===== END SOURCE: {c_name} ===== */\n"
        start_idx = body_text.find(begin_marker)
        if start_idx < 0:
            raise ValueError(f"Missing source block '{c_name}' in {amalgam_path}")
        end_idx = body_text.find(end_marker, start_idx)
        if end_idx < 0:
            raise ValueError(f"Unterminated source block '{c_name}' in {amalgam_path}")
        source_blocks[c_name] = "\n" + body_text[start_idx : end_idx + len(end_marker)]

    shard_blocks = _expand_split_source_blocks(source_blocks)

    resolved_output = output_dir.resolve()
    resolved_output.mkdir(parents=True, exist_ok=True)
    outputs: dict[str, str] = {"openjp2_internal.h": internal_h_text}
    for shard_name, shard_sources in OPENJPEG_SHARDS:
        shard_banner = (
            "/*\n"
            f" * OpenJPEG {effective_version} deterministic amalgamation shard ({shard_name}).\n"
            " * Generated by: tools/j2k/amalgamate_openjpeg.py\n"
            f" * Sources: {', '.join(shard_sources)}\n"
            " * Full input SHA-256 manifest: see openjp2_internal.h\n"
            " */\n"
            "\n"
            '#include "openjp2_internal.h"\n'
        )
        outputs[shard_name] = shard_banner + "".join(shard_blocks[src] for src in shard_sources)

    output_digests: dict[str, str] = {}
    for filename, content in outputs.items():
        target = resolved_output / filename
        target.write_text(content, encoding="utf-8", newline="\n")
        output_digests[filename] = _sha256_text(content)
    return output_digests


def reshard_existing_openjpeg_shards(
    shards_dir: Path,
    output_dir: Path,
) -> dict[str, str]:
    """Deterministically re-shard existing openjp2_amalgam_*.c files according to OPENJPEG_SHARDS."""
    resolved_shards = shards_dir.resolve()
    shard_paths = sorted(resolved_shards.glob("openjp2_amalgam_*.c"))
    if not shard_paths:
        raise FileNotFoundError(
            f"No existing openjp2_amalgam_*.c shards found in {resolved_shards}"
        )

    effective_version = DEFAULT_VERSION
    internal_h_path = resolved_shards / "openjp2_internal.h"
    if internal_h_path.is_file():
        internal_h_text = _normalize_newlines(internal_h_path.read_text(encoding="utf-8"))
        version_match = re.search(r"OpenJPEG\s+(\d+\.\d+\.\d+)", internal_h_text)
        if version_match:
            effective_version = version_match.group(1)

    searchable_units = tuple(
        dict.fromkeys(
            (*OPENJPEG_C_SOURCES, T1_PART_DECODE_CLN_AND_DRIVER, T1_PART_SIG_REF_AND_ENCODE)
        )
    )
    source_blocks: dict[str, str] = {}
    for shard_path in shard_paths:
        text = _normalize_newlines(shard_path.read_text(encoding="utf-8"))
        for unit_name in searchable_units:
            begin_marker = f"/* ===== BEGIN SOURCE: {unit_name} ===== */\n"
            end_marker = f"/* ===== END SOURCE: {unit_name} ===== */\n"
            start_idx = text.find(begin_marker)
            if start_idx < 0:
                continue
            end_idx = text.find(end_marker, start_idx)
            if end_idx < 0:
                raise ValueError(f"Unterminated source block '{unit_name}' in {shard_path}")
            if unit_name in source_blocks:
                raise ValueError(f"Duplicate source block '{unit_name}' found in {shard_path}")
            source_blocks[unit_name] = "\n" + text[start_idx : end_idx + len(end_marker)]

    shard_blocks = _expand_split_source_blocks(source_blocks)
    missing = [unit for unit in _EXPECTED_SHARD_UNITS if unit not in shard_blocks]
    if missing:
        raise ValueError(
            f"Missing OpenJPEG source block(s) in {resolved_shards}: {', '.join(missing)}"
        )

    resolved_output = output_dir.resolve()
    resolved_output.mkdir(parents=True, exist_ok=True)
    outputs: dict[str, str] = {}
    for shard_name, shard_sources in OPENJPEG_SHARDS:
        shard_banner = (
            "/*\n"
            f" * OpenJPEG {effective_version} deterministic amalgamation shard ({shard_name}).\n"
            " * Generated by: tools/j2k/amalgamate_openjpeg.py\n"
            f" * Sources: {', '.join(shard_sources)}\n"
            " * Full input SHA-256 manifest: see openjp2_internal.h\n"
            " */\n"
            "\n"
            '#include "openjp2_internal.h"\n'
        )
        outputs[shard_name] = shard_banner + "".join(shard_blocks[src] for src in shard_sources)

    output_digests: dict[str, str] = {}
    for filename, content in outputs.items():
        target = resolved_output / filename
        target.write_text(content, encoding="utf-8", newline="\n")
        output_digests[filename] = _sha256_text(content)
    return output_digests


def main(argv: list[str] | None = None) -> int:
    repo_root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(
        prog="amalgamate_openjpeg",
        description="Deterministically amalgamate OpenJPEG 2.5.x sources into parallel C shards.",
    )
    source_group = parser.add_mutually_exclusive_group(required=True)
    source_group.add_argument(
        "--source-dir",
        type=Path,
        help="Directory containing upstream OpenJPEG src/lib/openjp2 .c and .h files.",
    )
    source_group.add_argument(
        "--from-amalgam",
        type=Path,
        help="Existing monolithic openjp2_amalgam.c to split into openjp2_internal.h and parallel C shards.",
    )
    source_group.add_argument(
        "--from-shards",
        type=Path,
        help="Directory containing existing openjp2_amalgam_*.c shards to deterministically re-shard.",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=repo_root / "app/src/main/cpp/third_party/openjpeg",
        help="Destination directory for amalgamated OpenJPEG outputs.",
    )
    parser.add_argument(
        "--license",
        type=Path,
        default=None,
        help="Optional explicit path to the OpenJPEG LICENSE file.",
    )
    parser.add_argument(
        "--version",
        default=None,
        help="Optional OpenJPEG version override (MAJOR.MINOR.BUILD).",
    )
    args = parser.parse_args(argv)

    try:
        if args.from_amalgam is not None:
            digests = split_existing_openjpeg_amalgam(
                amalgam_path=args.from_amalgam,
                output_dir=args.output_dir,
            )
        elif args.from_shards is not None:
            digests = reshard_existing_openjpeg_shards(
                shards_dir=args.from_shards,
                output_dir=args.output_dir,
            )
        else:
            digests = amalgamate_openjpeg(
                source_dir=args.source_dir,
                output_dir=args.output_dir,
                license_path=args.license,
                version=args.version,
            )
    except (FileNotFoundError, ValueError, OSError) as exc:
        print(f"amalgamate_openjpeg error: {exc}", file=sys.stderr)
        return 1

    print(f"[amalgamate_openjpeg] Wrote {len(digests)} files to {args.output_dir}:")
    for name in sorted(digests):
        print(f"  {digests[name]}  {name}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
