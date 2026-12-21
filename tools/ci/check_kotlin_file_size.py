#!/usr/bin/env python3
"""CI ratchet guardrail preventing oversized Kotlin production source files.

Scans app/src/main/kotlin/**/*.kt, core/src/main/kotlin/**/*.kt, and
wear/src/main/kotlin/**/*.kt for Kotlin files exceeding the configured line
threshold (default: 2500 lines), enforces per-file ceilings from
tools/ci/kotlin_file_size_allowlist.txt for legacy files, rejects unlisted
oversized Kotlin files, and rejects stale allowlist entries so the allowlist
ratchets downward over time.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

DEFAULT_MAX_LINES = 2500
ALLOWLIST_REL_PATH = Path("tools/ci/kotlin_file_size_allowlist.txt")
SOURCE_ROOT_REL_PATHS: tuple[Path, ...] = (
    Path("app/src/main/kotlin"),
    Path("core/src/main/kotlin"),
    Path("wear/src/main/kotlin"),
)

ALLOWLIST_HEADER = """# Allowlist of legacy production Kotlin files exceeding the 2500-line ceiling.
# Do NOT add new entries or increase ceilings here; extract domain delegates
# into focused sibling files and tighten or remove entries as files shrink.
#
# Format: <repo-relative-path> <max_lines>
"""


def count_file_lines(path: Path) -> int:
    """Return the line count of a UTF-8 Kotlin source file."""
    return len(path.read_text(encoding="utf-8").splitlines())


def scan_source_tree(repo_root: Path, max_lines: int = DEFAULT_MAX_LINES) -> dict[str, int]:
    """Scan configured Kotlin source roots and return {rel_path: line_count} for files > max_lines."""
    oversized: dict[str, int] = {}
    for rel_root in SOURCE_ROOT_REL_PATHS:
        source_root = repo_root / rel_root
        if not source_root.is_dir():
            continue

        for kt_file in sorted(source_root.rglob("*.kt")):
            rel_path = kt_file.relative_to(repo_root).as_posix()
            line_count = count_file_lines(kt_file)
            if line_count > max_lines:
                oversized[rel_path] = line_count
    return oversized


def parse_allowlist(allowlist_path: Path) -> tuple[dict[str, int], list[str]]:
    """Parse allowlist entries and return (entries_map, format_errors)."""
    errors: list[str] = []
    entries: dict[str, int] = {}
    ordered_keys: list[str] = []

    if not allowlist_path.is_file():
        errors.append(f"allowlist file '{ALLOWLIST_REL_PATH.as_posix()}' is missing.")
        return entries, errors

    for line_no, raw_line in enumerate(
        allowlist_path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split()
        if len(parts) != 2:
            errors.append(
                f"{ALLOWLIST_REL_PATH.as_posix()}:{line_no}: expected '<path> <ceiling>', got {raw_line!r}"
            )
            continue
        key, raw_ceiling = parts
        if not key.endswith(".kt"):
            errors.append(
                f"{ALLOWLIST_REL_PATH.as_posix()}:{line_no}: key '{key}' must be a '.kt' file path"
            )
            continue
        if not raw_ceiling.isdigit() or int(raw_ceiling) <= 0:
            errors.append(
                f"{ALLOWLIST_REL_PATH.as_posix()}:{line_no}: ceiling for '{key}' must be a positive integer, got {raw_ceiling!r}"
            )
            continue
        if key in entries:
            errors.append(
                f"{ALLOWLIST_REL_PATH.as_posix()}:{line_no}: duplicate allowlist entry '{key}'"
            )
            continue
        entries[key] = int(raw_ceiling)
        ordered_keys.append(key)

    if ordered_keys != sorted(ordered_keys):
        errors.append(
            f"{ALLOWLIST_REL_PATH.as_posix()}: entries must be sorted alphabetically."
        )

    return entries, errors


def check_kotlin_file_sizes(
    repo_root: Path,
    max_lines: int = DEFAULT_MAX_LINES,
) -> tuple[list[str], dict[str, int], dict[str, int]]:
    """Validate oversized Kotlin production files against the ratchet allowlist."""
    allowlist_path = repo_root / ALLOWLIST_REL_PATH
    allowlist, errors = parse_allowlist(allowlist_path)
    oversized = scan_source_tree(repo_root, max_lines=max_lines)

    for key, line_count in sorted(oversized.items()):
        if key not in allowlist:
            errors.append(
                f"unlisted oversized Kotlin file '{key}' is {line_count} lines (max {max_lines}). "
                f"Extract domain delegates into focused sibling files <= {max_lines} lines."
            )
        elif line_count > allowlist[key]:
            errors.append(
                f"oversized Kotlin file '{key}' grew to {line_count} lines "
                f"(allowlist ceiling is {allowlist[key]}). Extract domain delegates instead of growing it."
            )

    for key in sorted(allowlist):
        if key not in oversized:
            errors.append(
                f"stale allowlist entry '{key}' is now <= {max_lines} lines (or removed). "
                f"Remove it from {ALLOWLIST_REL_PATH.as_posix()} to lock in progress."
            )

    return errors, oversized, allowlist


def format_allowlist(oversized: dict[str, int]) -> str:
    """Format an allowlist file from scanned oversized Kotlin files."""
    body = "".join(f"{key} {count}\n" for key, count in sorted(oversized.items()))
    return ALLOWLIST_HEADER + body


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce the Kotlin production file line-count ratchet allowlist."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory (defaults to two levels above this script).",
    )
    parser.add_argument(
        "--max-lines",
        type=int,
        default=DEFAULT_MAX_LINES,
        help=f"Maximum allowed lines for non-allowlisted Kotlin files (default: {DEFAULT_MAX_LINES}).",
    )
    parser.add_argument(
        "--write-allowlist",
        action="store_true",
        help="Rewrite tools/ci/kotlin_file_size_allowlist.txt from the current source tree.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    if args.write_allowlist:
        oversized = scan_source_tree(repo_root, max_lines=args.max_lines)
        allowlist_path = repo_root / ALLOWLIST_REL_PATH
        allowlist_path.write_text(format_allowlist(oversized), encoding="utf-8")
        print(
            f"[check_kotlin_file_size] Wrote {len(oversized)} legacy Kotlin file entries "
            f"(>{args.max_lines} lines) to {ALLOWLIST_REL_PATH.as_posix()}."
        )
        return 0

    errors, oversized, allowlist = check_kotlin_file_sizes(
        repo_root, max_lines=args.max_lines
    )
    if errors:
        for err in errors:
            sys.stderr.write(f"check_kotlin_file_size error: {err}\n")
        return 1

    print(
        f"[check_kotlin_file_size] OK: {len(oversized)} allowlisted legacy Kotlin file(s) "
        f"within ceilings (threshold={args.max_lines} lines, 0 unlisted, 0 stale)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
