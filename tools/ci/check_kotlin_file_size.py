#!/usr/bin/env python3
"""CI guardrail enforcing a line-count ceiling on production and test Kotlin source files.

Scans production Kotlin source roots (`discover_production_kotlin_roots`) strictly against
the configured line ceiling (default: 2,000 lines), and scans test Kotlin source roots
(`discover_source_scraping_test_roots`) against the same ceiling backed by a shrinking
ratchet allowlist (`tools/ci/test_kotlin_file_size_allowlist.txt`) for legacy oversized
test files. Any new test file over the ceiling, any allowlisted test file that grows above
its recorded line count, or any stale allowlist entry fails CI.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_source_roots import (
    discover_production_kotlin_roots,
    discover_source_scraping_test_roots,
)

DEFAULT_MAX_LINES = 2000
DEFAULT_TEST_ALLOWLIST_REL = "tools/ci/test_kotlin_file_size_allowlist.txt"

TEST_ALLOWLIST_HEADER: tuple[str, ...] = (
    "# Ratchet allowlist of legacy oversized Kotlin test files (> 2,000 lines).",
    "# Format: <repo-relative-path>:<max-lines>",
    "# Do NOT add new entries or increase any recorded line count.",
    "# When a file is split or shrunk to <= 2,000 lines (or moved/deleted), remove its",
    "# stale entry (or run check_kotlin_file_size.py --write-test-allowlist) to lock in progress.",
)


def count_file_lines(path: Path) -> int:
    """Count lines in a UTF-8 Kotlin source file using splitlines() semantics."""
    return len(path.read_text(encoding="utf-8").splitlines())


def _iter_kotlin_files_in_roots(repo_root: Path, rel_roots: list[Path]) -> list[Path]:
    files: list[Path] = []
    seen: set[str] = set()
    for rel_root in rel_roots:
        abs_root = repo_root / rel_root
        if not abs_root.is_dir():
            continue
        for path in abs_root.rglob("*.kt"):
            if path.is_file():
                rel = path.relative_to(repo_root)
                key = rel.as_posix()
                if key not in seen:
                    seen.add(key)
                    files.append(rel)
    files.sort(key=lambda p: p.as_posix())
    return files


def iter_main_kotlin_files(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative paths of all production `.kt` source files."""
    return _iter_kotlin_files_in_roots(repo_root, discover_production_kotlin_roots(repo_root))


def iter_test_kotlin_files(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative paths of all test `.kt` source files."""
    main_set = {p.as_posix() for p in iter_main_kotlin_files(repo_root)}
    test_files = _iter_kotlin_files_in_roots(
        repo_root,
        discover_source_scraping_test_roots(repo_root),
    )
    return [p for p in test_files if p.as_posix() not in main_set]


def load_test_allowlist(allowlist_path: Path) -> tuple[dict[str, int], list[str]]:
    """Parse `<repo-relative-path>:<max-lines>` entries from the test-size ratchet allowlist."""
    if not allowlist_path.is_file():
        return {}, []
    entries: dict[str, int] = {}
    errors: list[str] = []
    for line_no, raw_line in enumerate(
        allowlist_path.read_text(encoding="utf-8").splitlines(),
        start=1,
    ):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if ":" not in line:
            errors.append(
                f"{allowlist_path.name}:{line_no}: malformed allowlist entry {line!r} "
                "(expected '<repo-relative-path>:<max-lines>')."
            )
            continue
        rel_str, raw_limit = line.rsplit(":", 1)
        rel_str = rel_str.strip()
        try:
            limit = int(raw_limit.strip())
        except ValueError:
            errors.append(
                f"{allowlist_path.name}:{line_no}: non-integer line ceiling in {line!r}."
            )
            continue
        if not rel_str or limit <= 0:
            errors.append(
                f"{allowlist_path.name}:{line_no}: invalid allowlist entry {line!r}."
            )
            continue
        if rel_str in entries:
            errors.append(
                f"{allowlist_path.name}:{line_no}: duplicate allowlist entry for {rel_str}."
            )
            continue
        entries[rel_str] = limit
    return entries, errors


def write_test_allowlist(allowlist_path: Path, oversized_test_files: dict[str, int]) -> None:
    """Write a sorted ratchet allowlist of oversized test files."""
    body = [f"{rel}:{count}" for rel, count in sorted(oversized_test_files.items())]
    allowlist_path.parent.mkdir(parents=True, exist_ok=True)
    allowlist_path.write_text("\n".join([*TEST_ALLOWLIST_HEADER, *body]) + "\n", encoding="utf-8")


def find_oversized_test_files(
    repo_root: Path,
    max_lines: int = DEFAULT_MAX_LINES,
) -> dict[str, int]:
    """Return `{repo_rel_path: line_count}` for all test Kotlin files exceeding `max_lines`."""
    oversized: dict[str, int] = {}
    for rel_path in iter_test_kotlin_files(repo_root):
        line_count = count_file_lines(repo_root / rel_path)
        if line_count > max_lines:
            oversized[rel_path.as_posix()] = line_count
    return oversized


def check_kotlin_file_sizes(
    repo_root: Path,
    max_lines: int = DEFAULT_MAX_LINES,
    *,
    include_tests: bool = True,
    test_allowlist_rel: str = DEFAULT_TEST_ALLOWLIST_REL,
) -> tuple[list[str], int]:
    """Validate main and (optionally) test Kotlin files against `max_lines`.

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

    total_files = len(main_files)
    if not include_tests:
        return violations, total_files

    test_files = iter_test_kotlin_files(repo_root)
    total_files += len(test_files)
    allowlist_path = repo_root / test_allowlist_rel
    allowlist, parse_errors = load_test_allowlist(allowlist_path)
    violations.extend(parse_errors)

    test_line_counts: dict[str, int] = {}
    for rel_path in test_files:
        rel_str = rel_path.as_posix()
        line_count = count_file_lines(repo_root / rel_path)
        test_line_counts[rel_str] = line_count
        if line_count > max_lines:
            ceiling = allowlist.get(rel_str)
            if ceiling is None:
                violations.append(
                    f"{rel_str}: {line_count} lines exceeds the {max_lines}-line ceiling for test files. "
                    f"Split tests into cohesive same-package or owning-module files under {max_lines} lines."
                )
            elif line_count > ceiling:
                violations.append(
                    f"{rel_str}: {line_count} lines exceeds its ratcheted ceiling of {ceiling} lines in "
                    f"{test_allowlist_rel}. Do not grow legacy oversized test files; split under {max_lines} lines."
                )

    for rel_str, ceiling in sorted(allowlist.items()):
        actual = test_line_counts.get(rel_str)
        if actual is None:
            violations.append(
                f"stale entry in {test_allowlist_rel}: {rel_str} "
                f"(file was moved or deleted; remove it from the allowlist to lock in progress)."
            )
        elif actual <= max_lines or ceiling <= max_lines:
            violations.append(
                f"stale entry in {test_allowlist_rel}: {rel_str} "
                f"({actual} lines is within the {max_lines}-line ceiling; remove it from the allowlist to lock in progress)."
            )

    return violations, total_files


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce a line-count ceiling on production and test Kotlin source files."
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
        help=f"Maximum allowed lines for .kt files (default: {DEFAULT_MAX_LINES}).",
    )
    parser.add_argument(
        "--test-allowlist",
        default=DEFAULT_TEST_ALLOWLIST_REL,
        help=f"Repo-relative path to the test-file size ratchet allowlist (default: {DEFAULT_TEST_ALLOWLIST_REL}).",
    )
    parser.add_argument(
        "--write-test-allowlist",
        action="store_true",
        help="Regenerate the test-file size ratchet allowlist from currently oversized test files and exit 0.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    if args.write_test_allowlist:
        oversized = find_oversized_test_files(repo_root, max_lines=args.max_lines)
        allowlist_path = repo_root / args.test_allowlist
        write_test_allowlist(allowlist_path, oversized)
        print(
            f"[check_kotlin_file_size] Wrote {len(oversized)} legacy oversized test file(s) "
            f"to {args.test_allowlist}."
        )
        return 0

    violations, total_files = check_kotlin_file_sizes(
        repo_root=repo_root,
        max_lines=args.max_lines,
        include_tests=True,
        test_allowlist_rel=args.test_allowlist,
    )
    if violations:
        for violation in violations:
            sys.stderr.write(f"check_kotlin_file_size error: {violation}\n")
        return 1

    allowlist, _ = load_test_allowlist(repo_root / args.test_allowlist)
    print(
        f"[check_kotlin_file_size] OK: {total_files} Kotlin file(s) (production + test) checked against "
        f"{args.max_lines}-line ceiling ({len(allowlist)} legacy oversized test file(s) ratcheted)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
