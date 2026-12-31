#!/usr/bin/env python3
"""Git three-way key-level XML merge driver for Android string catalogs.

Invoked by Git via .gitattributes (`merge=android-strings`) with:
    python3 tools/ci/merge_strings_xml.py %O %A %B %L

Reuses the lossless XML extraction and canonical `(name, tag)` alphabetical
sorting contract from `tools/ci/sort_string_catalogs.py` so disjoint-key
changes across parallel branches merge cleanly without line-level conflicts,
while genuine same-key conflicts emit standard conflict markers around only
the conflicting entry and return exit code 1.

Falls back safely to `git merge-file` when any input is malformed XML, uses
an unsupported root/child structure, contains duplicate keys within a single
version, or has conflicting `<resources>` wrapper edits.
"""

from __future__ import annotations

import sys
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from sort_string_catalogs import extract_entries  # noqa: E402
from xml_merge_common import (  # noqa: E402
    DEFAULT_MARKER_SIZE,
    fallback_git_merge_file,
    merge_keyed_blocks,
    merge_scalar,
    normalize_newlines,
    read_merge_inputs,
    run_merge_driver_cli,
)


def _parse_catalog(
    raw_text: str,
    file_path: Path,
    *,
    allow_empty: bool = False,
) -> tuple[str | None, dict[tuple[str, str], str], str | None]:
    """Parse an Android string catalog into `(prefix, {(name, tag): block}, suffix)`.

    Raises `ValueError` on malformed XML, unsupported structure, or duplicate
    `(name, tag)` keys within the same input file.
    """
    normalized = normalize_newlines(raw_text)
    if allow_empty and normalized == "":
        return None, {}, None

    prefix, entries, suffix = extract_entries(normalized, file_path)
    entry_map: dict[tuple[str, str], str] = {}
    for name, tag, raw_block in entries:
        key = (name, tag)
        if key in entry_map:
            raise ValueError(f"{file_path}: duplicate key {tag}:{name!r}")
        entry_map[key] = raw_block.rstrip(" \t\r\n")

    normalized_suffix = suffix.rstrip("\r\n") + "\n"
    return prefix, entry_map, normalized_suffix


def merge_string_catalogs(
    base_path: Path,
    ours_path: Path,
    theirs_path: Path,
    *,
    marker_size: int = DEFAULT_MARKER_SIZE,
) -> int:
    """Perform a three-way key-level XML merge, writing the result to `ours_path`.

    Returns `0` on clean merge, `1` on key-level conflict, or the exit code of
    `git merge-file` on fallback.
    """
    marker_size, raw_inputs = read_merge_inputs(
        base_path, ours_path, theirs_path, marker_size=marker_size
    )
    if raw_inputs is None:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)
    base_raw, ours_raw, theirs_raw = raw_inputs

    try:
        base_prefix, base_map, base_suffix = _parse_catalog(
            base_raw, base_path, allow_empty=True
        )
        ours_prefix, ours_map, ours_suffix = _parse_catalog(ours_raw, ours_path)
        theirs_prefix, theirs_map, theirs_suffix = _parse_catalog(theirs_raw, theirs_path)
    except ValueError:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    assert ours_prefix is not None and theirs_prefix is not None
    assert ours_suffix is not None and theirs_suffix is not None

    merged_prefix = merge_scalar(base_prefix, ours_prefix, theirs_prefix)
    merged_suffix = merge_scalar(base_suffix, ours_suffix, theirs_suffix)
    if merged_prefix is None or merged_suffix is None:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    merged_blocks, has_conflict = merge_keyed_blocks(
        base_map, ours_map, theirs_map, marker_size
    )

    if merged_blocks:
        formatted_body = "\n" + "\n".join(merged_blocks) + "\n"
    else:
        formatted_body = "\n"

    merged_text = merged_prefix + formatted_body + merged_suffix
    ours_path.write_text(merged_text, encoding="utf-8", newline="\n")
    return 1 if has_conflict else 0


def main(argv: list[str] | None = None) -> int:
    return run_merge_driver_cli(
        description="Git three-way key-level XML merge driver for Android string catalogs.",
        merge_fn=merge_string_catalogs,
        argv=argv,
    )


if __name__ == "__main__":
    raise SystemExit(main())
