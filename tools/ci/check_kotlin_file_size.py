#!/usr/bin/env python3
"""CI guardrail enforcing a line-count ceiling on main Kotlin source files.

Scans production Kotlin source roots across the repository for `.kt` files
exceeding the configured line ceiling (default: 2,000 lines) and fails with
guidance to split declarations into cohesive same-package domain files.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_source_roots import discover_production_kotlin_roots

DEFAULT_MAX_LINES = 2000


def count_file_lines(path: Path) -> int:
    """Count lines in a UTF-8 Kotlin source file using splitlines() semantics."""
    return len(path.read_text(encoding="utf-8").splitlines())


def iter_main_kotlin_files(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative paths of all production `.kt` source files."""
    files: list[Path] = []
    for rel_root in discover_production_kotlin_roots(repo_root):
        abs_root = repo_root / rel_root
        if not abs_root.is_dir():
            continue
        for path in abs_root.rglob("*.kt"):
            if path.is_file():
                files.append(path.relative_to(repo_root))
    files.sort(key=lambda p: p.as_posix())
    return files


def check_kotlin_file_sizes(
    repo_root: Path,
    max_lines: int = DEFAULT_MAX_LINES,
) -> tuple[list[str], int]:
    """Validate all main Kotlin files against `max_lines`.

    Returns `(violations, total_files_scanned)`.
    """
    violations: list[str] = []
    main_files = iter_main_kotlin_files(repo_root)
    for rel_path in main_files:
        line_count = count_file_lines(repo_root / rel_path)
        if line_count > max_lines:
            violations.append(
                f"{rel_path.as_posix()}: {line_count} lines exceeds the {max_lines}-line ceiling. "
                f"Split declarations into cohesive same-package domain files under {max_lines} lines."
            )

    return violations, len(main_files)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce a line-count ceiling on main Kotlin source files."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to the repository root (defaults to the repo containing this script).",
    )
    parser.add_argument(
        "--max-lines",
        type=int,
        default=DEFAULT_MAX_LINES,
        help=f"Maximum allowed lines for main .kt files (default: {DEFAULT_MAX_LINES}).",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, total_files = check_kotlin_file_sizes(
        repo_root=repo_root,
        max_lines=args.max_lines,
    )
    if violations:
        for violation in violations:
            sys.stderr.write(f"check_kotlin_file_size error: {violation}\n")
        return 1

    print(
        f"[check_kotlin_file_size] OK: {total_files} main Kotlin file(s) checked against "
        f"{args.max_lines}-line ceiling."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
