"""Shared three-way XML merge, conflict formatting, fallback, and CLI helpers.

Used by `tools/ci/merge_strings_xml.py` and `tools/ci/merge_verification_metadata_xml.py`
to keep the `%O %A %B %L` Git merge driver contract, conflict marker formatting,
keyed-block three-way merge semantics, and `git merge-file` fallback identical
across both drivers.
"""

from __future__ import annotations

import argparse
from collections.abc import Callable, Mapping
from pathlib import Path
import subprocess
from typing import Any

DEFAULT_MARKER_SIZE = 7


def normalize_newlines(text: str) -> str:
    """Normalize CRLF and CR line endings to LF."""
    return text.replace("\r\n", "\n").replace("\r", "\n")


def merge_scalar(base: str | None, ours: str, theirs: str) -> str | None:
    """Three-way merge a scalar/wrapper string (`prefix`, `suffix`, container tags).

    Returns `None` if both sides changed the value differently (or `base` is `None`
    and `ours != theirs`).
    """
    if ours == theirs:
        return ours
    if base is None:
        return None
    if ours == base:
        return theirs
    if theirs == base:
        return ours
    return None


def format_conflict(
    ours_block: str | None,
    theirs_block: str | None,
    marker_size: int,
) -> str:
    """Format a standard Git conflict block with the requested marker length."""
    lines = [f"{'<' * marker_size} ours"]
    if ours_block is not None:
        lines.append(ours_block)
    lines.append("=" * marker_size)
    if theirs_block is not None:
        lines.append(theirs_block)
    lines.append(f"{'>' * marker_size} theirs")
    return "\n".join(lines)


def merge_keyed_blocks(
    base_map: Mapping[Any, str],
    ours_map: Mapping[Any, str],
    theirs_map: Mapping[Any, str],
    marker_size: int,
) -> tuple[list[str], bool]:
    """Three-way merge keyed XML blocks in canonical sorted key order.

    Returns `(merged_blocks, has_conflict)`.
    """
    all_keys = sorted(base_map.keys() | ours_map.keys() | theirs_map.keys())
    merged_blocks: list[str] = []
    has_conflict = False

    for key in all_keys:
        b = base_map.get(key)
        o = ours_map.get(key)
        t = theirs_map.get(key)

        if o == t:
            if o is not None:
                merged_blocks.append(o)
        elif o == b:
            if t is not None:
                merged_blocks.append(t)
        elif t == b:
            if o is not None:
                merged_blocks.append(o)
        else:
            has_conflict = True
            merged_blocks.append(format_conflict(o, t, marker_size))

    return merged_blocks, has_conflict


def fallback_git_merge_file(
    base_path: Path,
    ours_path: Path,
    theirs_path: Path,
    marker_size: int,
) -> int:
    """Fall back to `git merge-file` in place on `ours_path` and return its exit code."""
    cmd = [
        "git",
        "merge-file",
        f"--marker-size={marker_size}",
        "-L",
        "ours",
        "-L",
        "base",
        "-L",
        "theirs",
        str(ours_path),
        str(base_path),
        str(theirs_path),
    ]
    result = subprocess.run(cmd, check=False)
    return result.returncode


def read_merge_inputs(
    base_path: Path,
    ours_path: Path,
    theirs_path: Path,
    *,
    marker_size: int = DEFAULT_MARKER_SIZE,
) -> tuple[int, tuple[str, str, str] | None]:
    """Clamp `marker_size` and read the three merge inputs as UTF-8.

    Returns `(effective_marker_size, (base_raw, ours_raw, theirs_raw))`, or
    `(effective_marker_size, None)` if any input cannot be read as UTF-8.
    """
    effective_marker_size = marker_size if marker_size >= 1 else DEFAULT_MARKER_SIZE
    try:
        base_raw = base_path.read_text(encoding="utf-8")
        ours_raw = ours_path.read_text(encoding="utf-8")
        theirs_raw = theirs_path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return effective_marker_size, None
    return effective_marker_size, (base_raw, ours_raw, theirs_raw)


def parse_marker_size(raw: str | None) -> int:
    """Parse an optional `%L` marker-size argument, clamping invalid values to `DEFAULT_MARKER_SIZE`."""
    if raw is None:
        return DEFAULT_MARKER_SIZE
    try:
        parsed = int(raw)
    except ValueError:
        return DEFAULT_MARKER_SIZE
    return parsed if parsed >= 1 else DEFAULT_MARKER_SIZE


def run_merge_driver_cli(
    description: str,
    merge_fn: Callable[..., int],
    argv: list[str] | None = None,
) -> int:
    """Parse the `%O %A %B %L` Git merge driver CLI arguments and invoke `merge_fn`."""
    parser = argparse.ArgumentParser(description=description)
    parser.add_argument("base", type=Path, help="Path to common ancestor version (%%O).")
    parser.add_argument(
        "ours", type=Path, help="Path to current/ours version (%%A), overwritten in place."
    )
    parser.add_argument("theirs", type=Path, help="Path to other/theirs version (%%B).")
    parser.add_argument(
        "marker_size",
        nargs="?",
        default=None,
        help="Optional conflict marker length (%%L, default: 7).",
    )
    args = parser.parse_args(argv)
    return merge_fn(
        args.base,
        args.ours,
        args.theirs,
        marker_size=parse_marker_size(args.marker_size),
    )
