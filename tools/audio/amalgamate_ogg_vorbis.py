#!/usr/bin/env python3
"""Deterministically amalgamate vendored Xiph.org libogg 1.3.x and libvorbis 1.3.x C sources.

Produces four files in each output directory (matching tools/j2k/amalgamate_openjpeg.py):
  ogg_dir:
    - ogg_amalgam.c    (bitwise.c + framing.c + crctable.h)
    - ogg/ogg.h        (public Ogg header)
    - ogg/os_types.h   (portable <stdint.h> Ogg integer typedefs)
    - LICENSE          (BSD-3-Clause COPYING from libogg)
  vorbis_dir:
    - vorbis_internal.h  (shared internal headers + input SHA-256 manifest)
    - vorbis_amalgam_01.c .. vorbis_amalgam_04.c (4 balanced parallel C shards)
    - vorbis/codec.h     (public Vorbis codec header)
    - vorbis/vorbisenc.h (public Vorbis encoder header)
    - LICENSE            (BSD-3-Clause COPYING from libvorbis)

Usage:
  python3 tools/audio/amalgamate_ogg_vorbis.py \\
    --ogg-source /path/to/libogg-1.3.5 \\
    --vorbis-source /path/to/libvorbis-1.3.7 \\
    --ogg-output app/src/main/cpp/third_party/ogg \\
    --vorbis-output app/src/main/cpp/third_party/vorbis
"""

from __future__ import annotations

import argparse
import hashlib
import re
import sys
from pathlib import Path

OGG_C_SOURCES: tuple[str, ...] = (
    "bitwise.c",
    "framing.c",
)

# Canonical ordered list of libvorbis + libvorbisenc translation units (from upstream lib/CMakeLists.txt).
VORBIS_C_SOURCES: tuple[str, ...] = (
    "mdct.c",
    "smallft.c",
    "block.c",
    "envelope.c",
    "window.c",
    "lsp.c",
    "lpc.c",
    "analysis.c",
    "synthesis.c",
    "psy.c",
    "info.c",
    "floor1.c",
    "floor0.c",
    "res0.c",
    "mapping0.c",
    "registry.c",
    "codebook.c",
    "sharedbook.c",
    "lookup.c",
    "bitrate.c",
    "vorbisenc.c",
)

# Shared internal headers placed in vorbis_internal.h in dependency order.
VORBIS_SHARED_HEADERS: tuple[str, ...] = (
    "os.h",
    "mdct.h",
    "smallft.h",
    "codec_internal.h",
    "window.h",
    "lpc.h",
    "registry.h",
    "scales.h",
    "lsp.h",
    "lookup.h",
)

# Deterministic balanced shard assignment across 4 parallel translation units.
VORBIS_SHARDS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("vorbis_amalgam_01.c", ("smallft.c", "envelope.c", "window.c")),
    (
        "vorbis_amalgam_02.c",
        ("mdct.c", "lsp.c", "lpc.c", "analysis.c", "synthesis.c", "psy.c", "info.c"),
    ),
    (
        "vorbis_amalgam_03.c",
        (
            "floor1.c",
            "floor0.c",
            "res0.c",
            "mapping0.c",
            "registry.c",
            "codebook.c",
            "sharedbook.c",
            "lookup.c",
            "bitrate.c",
        ),
    ),
    ("vorbis_amalgam_04.c", ("block.c", "vorbisenc.c")),
)

_VORBIS_SHARD_SOURCE_LIST = [src for _, srcs in VORBIS_SHARDS for src in srcs]
assert len(_VORBIS_SHARD_SOURCE_LIST) == len(VORBIS_C_SOURCES) and set(
    _VORBIS_SHARD_SOURCE_LIST
) == set(VORBIS_C_SOURCES), "VORBIS_SHARDS must partition VORBIS_C_SOURCES exactly"

# File-local static symbols that collide across separate upstream .c files when amalgamated.
VORBIS_STATIC_RENAMES: dict[str, tuple[tuple[str, str], ...]] = {
    "codebook.c": (("bitreverse", "vorbis_codebook_bitreverse"),),
    "floor0.c": (("ilog", "vorbis_floor0_ilog"),),
    "floor1.c": (("ilog", "vorbis_floor1_ilog"), ("ilog2", "vorbis_floor1_ilog2")),
    "info.c": (("ilog2", "vorbis_info_ilog2"),),
    "lsp.c": (("comp", "vorbis_lsp_comp"),),
    "mapping0.c": (("ilog", "vorbis_mapping0_ilog"),),
    "psy.c": (
        ("attenuate_curve", "vorbis_psy_attenuate_curve"),
        ("FLOOR1_fromdB_LOOKUP", "vorbis_psy_FLOOR1_fromdB_LOOKUP"),
    ),
    "res0.c": (("ilog", "vorbis_res0_ilog"), ("icount", "vorbis_res0_icount")),
}

LOCAL_INCLUDE_RE = re.compile(r'^(\s*)#\s*include\s*"([^"]+)"(.*)$')
DEFINE_RE = re.compile(r"^\s*#\s*define\s+([A-Za-z_][A-Za-z0-9_]*)")
SOURCE_BEGIN_RE = re.compile(r"^/\* ===== BEGIN SOURCE: ([^ ]+) ===== \*/\n", re.MULTILINE)


def _normalize_newlines(text: str) -> str:
    return text.replace("\r\n", "\n").replace("\r", "\n")


def _sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def _render_portable_os_types_h() -> str:
    return """/********************************************************************
 *                                                                  *
 * THIS FILE IS PART OF THE OggVorbis SOFTWARE CODEC SOURCE CODE.   *
 * USE, DISTRIBUTION AND REPRODUCTION OF THIS LIBRARY SOURCE IS     *
 * GOVERNED BY A BSD-STYLE SOURCE LICENSE INCLUDED WITH THIS SOURCE *
 * IN 'COPYING'. PLEASE READ THESE TERMS BEFORE DISTRIBUTING.       *
 *                                                                  *
 * THE OggVorbis SOURCE CODE IS (C) COPYRIGHT 1994-2002             *
 * by the Xiph.Org Foundation http://www.xiph.org/                  *
 *                                                                  *
 ********************************************************************

 function: Define a consistent set of types on each platform.

 ********************************************************************/
#ifndef _OS_TYPES_H
#define _OS_TYPES_H

#include <stdint.h>

/* make it easy on the folks that want to compile the libs with a
   different malloc than stdlib */
#define _ogg_malloc  malloc
#define _ogg_calloc  calloc
#define _ogg_realloc realloc
#define _ogg_free    free

typedef int16_t  ogg_int16_t;
typedef uint16_t ogg_uint16_t;
typedef int32_t  ogg_int32_t;
typedef uint32_t ogg_uint32_t;
typedef int64_t  ogg_int64_t;
typedef uint64_t ogg_uint64_t;

#endif  /* _OS_TYPES_H */
"""


def _apply_word_renames(text: str, renames: tuple[tuple[str, str], ...]) -> str:
    for old_name, new_name in renames:
        text = re.sub(rf"\b{re.escape(old_name)}\b", new_name, text)
    return text


def _inline_local_includes(
    file_path: Path,
    base_dir: Path,
    included_once: set[str],
    manifest: dict[str, str],
    allow_multiple: bool = False,
) -> str:
    rel = file_path.relative_to(base_dir).as_posix()
    text = _normalize_newlines(file_path.read_text(encoding="utf-8", errors="replace"))
    manifest[rel] = _sha256_text(text)

    out_lines: list[str] = []
    for line in text.splitlines(keepends=True):
        m = LOCAL_INCLUDE_RE.match(line)
        if not m:
            out_lines.append(line)
            continue
        inc_target = m.group(2)
        candidate = (file_path.parent / inc_target).resolve()
        if not candidate.is_file():
            candidate = (base_dir / inc_target).resolve()
        if not candidate.is_file():
            out_lines.append(line)
            continue
        inc_rel = candidate.relative_to(base_dir).as_posix()
        # Codebooks and mode tables under books/ and modes/ are static data headers
        # included by vorbisenc.c and may be included once each cleanly.
        if not allow_multiple and inc_rel in included_once:
            out_lines.append(f"/* [amalgam] already included: {inc_rel} */\n")
            continue
        if not allow_multiple:
            included_once.add(inc_rel)
        out_lines.append(f"/* ===== BEGIN HEADER: {inc_rel} ===== */\n")
        out_lines.append(
            _inline_local_includes(
                candidate,
                base_dir,
                included_once,
                manifest,
                allow_multiple=allow_multiple,
            )
        )
        out_lines.append(f"/* ===== END HEADER: {inc_rel} ===== */\n")
    return "".join(out_lines)


def amalgamate_ogg(ogg_source: Path, ogg_output: Path) -> None:
    src_dir = ogg_source / "src"
    inc_dir = ogg_source / "include" / "ogg"
    license_path = ogg_source / "COPYING"

    license_text = _normalize_newlines(license_path.read_text(encoding="utf-8"))
    ogg_h_text = _normalize_newlines((inc_dir / "ogg.h").read_text(encoding="utf-8"))
    os_types_h_text = _render_portable_os_types_h()

    manifest: dict[str, str] = {
        "COPYING": _sha256_text(license_text),
        "include/ogg/ogg.h": _sha256_text(ogg_h_text),
    }
    included_once: set[str] = set()
    body_parts: list[str] = []

    for c_name in OGG_C_SOURCES:
        c_path = src_dir / c_name
        inlined = _inline_local_includes(c_path, src_dir, included_once, manifest)
        body_parts.append(f"/* ===== BEGIN SOURCE: {c_name} ===== */\n")
        body_parts.append(inlined)
        body_parts.append(f"\n/* ===== END SOURCE: {c_name} ===== */\n\n")

    header_lines = [
        "/*\n",
        " * libogg 1.3.5 deterministic amalgamation for Linkpoint-Android.\n",
        " *\n",
        " * Generated by: tools/audio/amalgamate_ogg_vorbis.py\n",
        " * License: BSD-3-Clause (see LICENSE in this directory)\n",
        " *\n",
        " * Input file SHA-256 manifest:\n",
    ]
    for rel in sorted(manifest):
        header_lines.append(f" *   {manifest[rel]}  {rel}\n")
    header_lines.append(" */\n\n")

    amalgam_text = "".join(header_lines) + "".join(body_parts)

    (ogg_output / "ogg").mkdir(parents=True, exist_ok=True)
    (ogg_output / "LICENSE").write_text(license_text, encoding="utf-8")
    (ogg_output / "ogg" / "ogg.h").write_text(ogg_h_text, encoding="utf-8")
    (ogg_output / "ogg" / "os_types.h").write_text(os_types_h_text, encoding="utf-8")
    (ogg_output / "ogg_amalgam.c").write_text(amalgam_text, encoding="utf-8")


def amalgamate_vorbis(vorbis_source: Path, vorbis_output: Path) -> None:
    lib_dir = vorbis_source / "lib"
    inc_dir = vorbis_source / "include" / "vorbis"
    license_path = vorbis_source / "COPYING"

    license_text = _normalize_newlines(license_path.read_text(encoding="utf-8"))
    codec_h_text = _normalize_newlines((inc_dir / "codec.h").read_text(encoding="utf-8"))
    vorbisenc_h_text = _normalize_newlines((inc_dir / "vorbisenc.h").read_text(encoding="utf-8"))

    manifest: dict[str, str] = {
        "COPYING": _sha256_text(license_text),
        "include/vorbis/codec.h": _sha256_text(codec_h_text),
        "include/vorbis/vorbisenc.h": _sha256_text(vorbisenc_h_text),
    }

    # Inline shared internal headers once into vorbis_internal.h so all shards see identical types/macros.
    shared_included: set[str] = set()
    shared_header_parts: list[str] = [
        "#include <stdio.h>\n",
        "#include <stdlib.h>\n",
        "#include <string.h>\n",
        "#include <math.h>\n",
        "#include <ogg/ogg.h>\n",
        '#include "vorbis/codec.h"\n',
        '#include "vorbis/vorbisenc.h"\n\n',
    ]
    for hdr_name in VORBIS_SHARED_HEADERS:
        hdr_path = lib_dir / hdr_name
        if hdr_name in shared_included:
            continue
        shared_included.add(hdr_name)
        shared_header_parts.append(f"/* ===== BEGIN HEADER: {hdr_name} ===== */\n")
        shared_header_parts.append(
            _inline_local_includes(hdr_path, lib_dir, shared_included, manifest)
        )
        shared_header_parts.append(f"\n/* ===== END HEADER: {hdr_name} ===== */\n")

    source_blocks: dict[str, str] = {}
    for c_name in VORBIS_C_SOURCES:
        c_path = lib_dir / c_name
        # Each source gets a fresh copy of shared_included so file-local headers (e.g. masking.h, books/*)
        # remain isolated within that shard.
        source_included = set(shared_included)
        inlined = _inline_local_includes(c_path, lib_dir, source_included, manifest)
        renames = VORBIS_STATIC_RENAMES.get(c_name, ())
        if renames:
            inlined = _apply_word_renames(inlined, renames)
        source_blocks[c_name] = (
            f"/* ===== BEGIN SOURCE: {c_name} ===== */\n"
            + inlined
            + f"\n/* ===== END SOURCE: {c_name} ===== */\n\n"
        )

    header_lines = [
        "/*\n",
        " * libvorbis + libvorbisenc 1.3.7 deterministic sharded amalgamation for Linkpoint-Android.\n",
        " *\n",
        " * Generated by: tools/audio/amalgamate_ogg_vorbis.py\n",
        " * License: BSD-3-Clause (see LICENSE in this directory)\n",
        " *\n",
        " * Input file SHA-256 manifest:\n",
    ]
    for rel in sorted(manifest):
        header_lines.append(f" *   {manifest[rel]}  {rel}\n")
    header_lines.extend(
        [
            " */\n\n",
            "#ifndef VORBIS_INTERNAL_H_INCLUDED\n",
            "#define VORBIS_INTERNAL_H_INCLUDED\n\n",
        ]
    )

    internal_h_text = (
        "".join(header_lines)
        + "".join(shared_header_parts)
        + "\n#endif /* VORBIS_INTERNAL_H_INCLUDED */\n"
    )

    (vorbis_output / "vorbis").mkdir(parents=True, exist_ok=True)
    (vorbis_output / "LICENSE").write_text(license_text, encoding="utf-8", newline="\n")
    (vorbis_output / "vorbis" / "codec.h").write_text(codec_h_text, encoding="utf-8", newline="\n")
    (vorbis_output / "vorbis" / "vorbisenc.h").write_text(
        vorbisenc_h_text, encoding="utf-8", newline="\n"
    )
    (vorbis_output / "vorbis_internal.h").write_text(
        internal_h_text, encoding="utf-8", newline="\n"
    )
    _write_vorbis_shards(vorbis_output, source_blocks)


def _write_vorbis_shards(vorbis_output: Path, source_blocks: dict[str, str]) -> None:
    vorbis_output.mkdir(parents=True, exist_ok=True)
    for shard_name, shard_sources in VORBIS_SHARDS:
        shard_banner = (
            "/*\n"
            f" * libvorbis + libvorbisenc 1.3.7 deterministic amalgamation shard ({shard_name}).\n"
            " * Generated by: tools/audio/amalgamate_ogg_vorbis.py\n"
            f" * Sources: {', '.join(shard_sources)}\n"
            " * Full input SHA-256 manifest: see vorbis_internal.h\n"
            " */\n\n"
            '#include "vorbis_internal.h"\n\n'
        )
        shard_text = shard_banner + "".join(source_blocks[src] for src in shard_sources)
        (vorbis_output / shard_name).write_text(shard_text, encoding="utf-8", newline="\n")


def _extract_and_strip_header(text: str, header_name: str) -> tuple[str, str]:
    """Extract a `BEGIN HEADER`..`END HEADER` block from text and replace it with an already-included marker."""
    begin_marker = f"/* ===== BEGIN HEADER: {header_name} ===== */\n"
    end_marker = f"/* ===== END HEADER: {header_name} ===== */\n"
    start_idx = text.find(begin_marker)
    if start_idx < 0:
        raise ValueError(f"Could not find header block '{header_name}'")
    end_idx = text.find(end_marker, start_idx)
    if end_idx < 0:
        raise ValueError(f"Unterminated header block '{header_name}'")
    extracted = text[start_idx : end_idx + len(end_marker)]
    replaced = (
        text[:start_idx]
        + f"/* [amalgam] already included: {header_name} */\n"
        + text[end_idx + len(end_marker) :]
    )
    return extracted, replaced


def split_existing_vorbis_amalgam(amalgam_path: Path, vorbis_output: Path) -> None:
    """Deterministically split an existing monolithic vorbis_amalgam.c into vorbis_internal.h + shards."""
    text = _normalize_newlines(amalgam_path.read_text(encoding="utf-8"))
    first_src_marker = f"/* ===== BEGIN SOURCE: {VORBIS_C_SOURCES[0]} ===== */\n"
    first_src_idx = text.find(first_src_marker)
    if first_src_idx < 0:
        raise ValueError(f"Could not locate '{first_src_marker.strip()}' in {amalgam_path}")
    banner_part = text[:first_src_idx]
    body_text = text[first_src_idx:]

    source_blocks: dict[str, str] = {}
    for c_name in VORBIS_C_SOURCES:
        begin_marker = f"/* ===== BEGIN SOURCE: {c_name} ===== */\n"
        end_marker = f"/* ===== END SOURCE: {c_name} ===== */\n"
        start_idx = body_text.find(begin_marker)
        if start_idx < 0:
            raise ValueError(f"Missing source block '{c_name}' in {amalgam_path}")
        end_idx = body_text.find(end_marker, start_idx)
        if end_idx < 0:
            raise ValueError(f"Unterminated source block '{c_name}' in {amalgam_path}")
        source_blocks[c_name] = body_text[start_idx : end_idx + len(end_marker)] + "\n"

    # Extract each shared internal header from the source block where it was originally inlined.
    extracted_headers: dict[str, str] = {}
    for hdr_name in VORBIS_SHARED_HEADERS:
        found = False
        for c_name in VORBIS_C_SOURCES:
            if f"/* ===== BEGIN HEADER: {hdr_name} ===== */\n" in source_blocks[c_name]:
                extracted, stripped = _extract_and_strip_header(source_blocks[c_name], hdr_name)
                extracted_headers[hdr_name] = extracted
                source_blocks[c_name] = stripped
                found = True
                break
        if not found:
            raise ValueError(f"Could not find shared header '{hdr_name}' in {amalgam_path}")

    shared_header_parts: list[str] = [
        banner_part,
        "#ifndef VORBIS_INTERNAL_H_INCLUDED\n",
        "#define VORBIS_INTERNAL_H_INCLUDED\n\n",
        "#include <stdio.h>\n",
        "#include <stdlib.h>\n",
        "#include <string.h>\n",
        "#include <math.h>\n",
        "#include <ogg/ogg.h>\n",
        '#include "vorbis/codec.h"\n',
        '#include "vorbis/vorbisenc.h"\n\n',
    ]
    for hdr_name in VORBIS_SHARED_HEADERS:
        shared_header_parts.append(extracted_headers[hdr_name])
    shared_header_parts.append("\n#endif /* VORBIS_INTERNAL_H_INCLUDED */\n")

    vorbis_output.mkdir(parents=True, exist_ok=True)
    (vorbis_output / "vorbis_internal.h").write_text(
        "".join(shared_header_parts), encoding="utf-8", newline="\n"
    )
    _write_vorbis_shards(vorbis_output, source_blocks)


def reshard_existing_vorbis_shards(vorbis_output: Path) -> None:
    """Deterministically redistribute existing vorbis_amalgam_*.c source blocks using VORBIS_SHARDS."""
    shard_paths = sorted(vorbis_output.glob("vorbis_amalgam_*.c"))
    if not shard_paths:
        raise ValueError(f"No existing vorbis_amalgam_*.c shards found in {vorbis_output}")

    expected_sources = set(VORBIS_C_SOURCES)
    source_blocks: dict[str, str] = {}
    for shard_path in shard_paths:
        text = _normalize_newlines(shard_path.read_text(encoding="utf-8"))
        for match in SOURCE_BEGIN_RE.finditer(text):
            c_name = match.group(1)
            if c_name not in expected_sources:
                raise ValueError(f"Unexpected source block '{c_name}' in {shard_path}")
            if c_name in source_blocks:
                raise ValueError(f"Duplicate source block '{c_name}' found in {shard_path}")
            end_marker = f"/* ===== END SOURCE: {c_name} ===== */\n"
            end_idx = text.find(end_marker, match.end())
            if end_idx < 0:
                raise ValueError(f"Unterminated source block '{c_name}' in {shard_path}")
            source_blocks[c_name] = text[match.start() : end_idx + len(end_marker)] + "\n"

    missing = [src for src in VORBIS_C_SOURCES if src not in source_blocks]
    if missing:
        raise ValueError(
            f"Missing source block(s) in {vorbis_output}: {', '.join(missing)}"
        )

    _write_vorbis_shards(vorbis_output, source_blocks)


def main(argv: list[str] | None = None) -> int:
    repo_root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(
        prog="amalgamate_ogg_vorbis",
        description="Deterministically amalgamate libogg and libvorbis/libvorbisenc for Linkpoint-Android.",
    )
    parser.add_argument("--ogg-source", type=Path, default=None)
    parser.add_argument("--vorbis-source", type=Path, default=None)
    parser.add_argument(
        "--from-vorbis-amalgam",
        type=Path,
        default=None,
        help="Existing monolithic vorbis_amalgam.c to split into vorbis_internal.h and parallel C shards.",
    )
    parser.add_argument(
        "--reshard-existing",
        action="store_true",
        help="Read existing vorbis_amalgam_*.c shards in --vorbis-output and rewrite them using VORBIS_SHARDS.",
    )
    parser.add_argument(
        "--ogg-output",
        type=Path,
        default=repo_root / "app/src/main/cpp/third_party/ogg",
    )
    parser.add_argument(
        "--vorbis-output",
        type=Path,
        default=repo_root / "app/src/main/cpp/third_party/vorbis",
    )
    args = parser.parse_args(argv)

    if args.reshard_existing:
        if (
            args.from_vorbis_amalgam is not None
            or args.ogg_source is not None
            or args.vorbis_source is not None
        ):
            parser.error(
                "--reshard-existing cannot be combined with --from-vorbis-amalgam, --ogg-source, or --vorbis-source."
            )
        reshard_existing_vorbis_shards(args.vorbis_output.resolve())
        print(
            f"[amalgamate_ogg_vorbis] Resharded existing Vorbis shards in {args.vorbis_output}"
        )
        return 0

    if args.from_vorbis_amalgam is not None:
        split_existing_vorbis_amalgam(
            args.from_vorbis_amalgam.resolve(), args.vorbis_output.resolve()
        )
        print(
            f"[amalgamate_ogg_vorbis] Split {args.from_vorbis_amalgam} into parallel shards in {args.vorbis_output}"
        )
        return 0

    if args.ogg_source is None or args.vorbis_source is None:
        parser.error(
            "Either --reshard-existing, --from-vorbis-amalgam, or both --ogg-source and --vorbis-source are required."
        )

    amalgamate_ogg(args.ogg_source.resolve(), args.ogg_output.resolve())
    amalgamate_vorbis(args.vorbis_source.resolve(), args.vorbis_output.resolve())
    print(f"[amalgamate_ogg_vorbis] Wrote libogg to {args.ogg_output} and libvorbis to {args.vorbis_output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
