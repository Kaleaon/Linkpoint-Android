#!/usr/bin/env python3
"""Git three-way key-level merge driver for sharded CI ratchet allowlist files.

Invoked by Git via .gitattributes (`merge=ci-ratchet-allowlist`) with:
    python3 tools/ci/merge_ratchet_allowlist.py %O %A %B %L

Parses leading header comments and `<repo-relative-path>::<function_name> <max_lines>`
entries, merges entries by key in canonical alphabetical order so disjoint-key
edits across parallel branches merge cleanly, and emits standard Git conflict
markers around only conflicting entries (exit code 1).

Falls back safely to `git merge-file` when any input cannot be read as UTF-8,
contains malformed entries, has mid-body comments, contains duplicate keys within
a single version, or has conflicting header edits.
"""

from __future__ import annotations

from pathlib import Path
import sys

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from xml_merge_common import (  # noqa: E402
    DEFAULT_MARKER_SIZE,
    fallback_git_merge_file,
    merge_keyed_blocks,
    merge_scalar,
    normalize_newlines,
    read_merge_inputs,
    run_merge_driver_cli,
)


def _parse_allowlist(
    raw_text: str,
    file_path: Path,
    *,
    allow_empty: bool = False,
) -> tuple[str | None, dict[str, str]]:
    """Parse a ratchet allowlist file into `(header_text, {key: canonical_line})`.

    Raises `ValueError` on malformed lines, comments after entries start,
    non-positive integer limits, or duplicate keys within the same input.
    """
    normalized = normalize_newlines(raw_text)
    if allow_empty and normalized == "":
        return None, {}

    header_lines: list[str] = []
    entries: dict[str, str] = {}
    seen_entry = False

    for line_no, raw_line in enumerate(normalized.splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped:
            if not seen_entry:
                header_lines.append("")
            continue
        if stripped.startswith("#"):
            if seen_entry:
                raise ValueError(
                    f"{file_path}:{line_no}: comment line appears after allowlist entries."
                )
            header_lines.append(raw_line.rstrip(" \t"))
            continue

        seen_entry = True
        parts = stripped.split()
        if len(parts) != 2 or "::" not in parts[0]:
            raise ValueError(
                f"{file_path}:{line_no}: malformed allowlist entry {raw_line!r}."
            )
        key, raw_limit = parts
        try:
            limit = int(raw_limit)
        except ValueError as exc:
            raise ValueError(
                f"{file_path}:{line_no}: invalid integer line cap {raw_limit!r} for {key}."
            ) from exc
        if limit <= 0:
            raise ValueError(
                f"{file_path}:{line_no}: line cap for {key} must be positive (got {limit})."
            )
        if key in entries:
            raise ValueError(f"{file_path}:{line_no}: duplicate allowlist key {key!r}.")
        entries[key] = f"{key} {limit}"

    while header_lines and header_lines[-1] == "":
        header_lines.pop()
    header_text = "\n".join(header_lines)
    return header_text, entries


def merge_ratchet_allowlists(
    base_path: Path,
    ours_path: Path,
    theirs_path: Path,
    *,
    marker_size: int = DEFAULT_MARKER_SIZE,
) -> int:
    """Perform a three-way key-level merge of ratchet allowlist files into `ours_path`.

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
        base_header, base_map = _parse_allowlist(base_raw, base_path, allow_empty=True)
        ours_header, ours_map = _parse_allowlist(ours_raw, ours_path)
        theirs_header, theirs_map = _parse_allowlist(theirs_raw, theirs_path)
    except ValueError:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    assert ours_header is not None and theirs_header is not None
    merged_header = merge_scalar(base_header, ours_header, theirs_header)
    if merged_header is None:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    merged_blocks, has_conflict = merge_keyed_blocks(
        base_map, ours_map, theirs_map, marker_size
    )

    output_parts: list[str] = []
    if merged_header:
        output_parts.append(merged_header)
    output_parts.extend(merged_blocks)
    merged_text = ("\n".join(output_parts) + "\n") if output_parts else ""
    ours_path.write_text(merged_text, encoding="utf-8", newline="\n")
    return 1 if has_conflict else 0


def main(argv: list[str] | None = None) -> int:
    return run_merge_driver_cli(
        description="Git three-way key-level merge driver for sharded CI ratchet allowlist files.",
        merge_fn=merge_ratchet_allowlists,
        argv=argv,
    )


if __name__ == "__main__":
    raise SystemExit(main())
