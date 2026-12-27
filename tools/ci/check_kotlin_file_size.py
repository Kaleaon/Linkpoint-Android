#!/usr/bin/env python3
"""CI guardrail enforcing a line-count ceiling on main Kotlin source files.

Scans production Kotlin source roots across the repository for `.kt` files
exceeding the configured line ceiling (default: 2,000 lines), enforces a
shrinking ratchet allowlist in `tools/ci/kotlin_file_size_allowlist.txt` for
remaining legacy oversized files, rejects unlisted oversized files, rejects
budget growth on allowlisted files, and rejects stale allowlist entries once
files drop to or below the ceiling.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

DEFAULT_MAX_LINES = 2000
ALLOWLIST_REL_PATH = Path("tools/ci/kotlin_file_size_allowlist.txt")

MAIN_KOTLIN_ROOT_REL_PATHS: tuple[Path, ...] = (
    Path("app/src/main/kotlin"),
    Path("core/src/main/kotlin"),
    Path("world/src/main/kotlin"),
    Path("viewer-contracts/src/main/kotlin"),
    Path("viewer-data/src/main/kotlin"),
    Path("viewer-host/src/main/kotlin"),
    Path("viewer-theme/src/main/kotlin"),
    Path("viewer-ui-state/src/main/kotlin"),
    Path("media-audio/src/main/kotlin"),
    Path("mockgrid/src/main/kotlin"),
    Path("wear/src/main/kotlin"),
    Path("macrobenchmark/src/main/kotlin"),
    Path("build-logic/src/main/kotlin"),
)

ALLOWLIST_HEADER = """# Shrinking ratchet allowlist of legacy main Kotlin source files exceeding
# 2,000 lines.
# Do NOT add new files or increase line budgets here; instead split new or
# growing declarations into cohesive same-package domain files under 2,000
# lines, and remove entries once a legacy file drops to <= 2,000 lines.
#
# Format: <repo-relative-path> <max_lines>
"""


def count_file_lines(path: Path) -> int:
    """Count lines in a UTF-8 Kotlin source file using splitlines() semantics."""
    return len(path.read_text(encoding="utf-8").splitlines())


def iter_main_kotlin_files(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative paths of all main `.kt` source files."""
    files: list[Path] = []
    for rel_root in MAIN_KOTLIN_ROOT_REL_PATHS:
        abs_root = repo_root / rel_root
        if not abs_root.is_dir():
            continue
        for path in abs_root.rglob("*.kt"):
            if path.is_file():
                files.append(path.relative_to(repo_root))
    files.sort(key=lambda p: p.as_posix())
    return files


def load_allowlist(allowlist_path: Path, max_lines: int) -> tuple[dict[str, int], list[str]]:
    """Parse `<repo-relative-path> <max_lines>` allowlist entries."""
    entries: dict[str, int] = {}
    errors: list[str] = []
    if not allowlist_path.is_file():
        return entries, [f"missing allowlist file: {allowlist_path}"]

    for line_no, raw_line in enumerate(allowlist_path.read_text(encoding="utf-8").splitlines(), 1):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = stripped.split()
        if len(parts) != 2:
            errors.append(
                f"{allowlist_path}:{line_no}: malformed allowlist line (expected '<path> <max_lines>'): {raw_line!r}"
            )
            continue
        rel_path, raw_budget = parts
        try:
            budget = int(raw_budget)
        except ValueError:
            errors.append(
                f"{allowlist_path}:{line_no}: invalid integer line budget for '{rel_path}': {raw_budget!r}"
            )
            continue
        if budget <= max_lines:
            errors.append(
                f"{allowlist_path}:{line_no}: allowlist budget {budget} for '{rel_path}' is <= ceiling {max_lines}; remove this entry."
            )
            continue
        if rel_path in entries:
            errors.append(f"{allowlist_path}:{line_no}: duplicate allowlist entry for '{rel_path}'.")
            continue
        entries[rel_path] = budget

    return entries, errors


def check_kotlin_file_sizes(
    repo_root: Path,
    allowlist_path: Path | None = None,
    max_lines: int = DEFAULT_MAX_LINES,
) -> tuple[list[str], int, int]:
    """Validate all main Kotlin files against `max_lines` and the ratchet allowlist.

    Returns `(violations, total_files_scanned, allowlisted_count)`.
    """
    resolved_allowlist = allowlist_path if allowlist_path is not None else repo_root / ALLOWLIST_REL_PATH
    allowlist, parse_errors = load_allowlist(resolved_allowlist, max_lines)
    violations: list[str] = list(parse_errors)

    main_files = iter_main_kotlin_files(repo_root)
    actual_counts: dict[str, int] = {}
    for rel_path in main_files:
        rel_str = rel_path.as_posix()
        line_count = count_file_lines(repo_root / rel_path)
        actual_counts[rel_str] = line_count

        if line_count > max_lines:
            budget = allowlist.get(rel_str)
            if budget is None:
                violations.append(
                    f"{rel_str}: {line_count} lines exceeds the {max_lines}-line ceiling "
                    f"(not allowlisted). Split declarations into cohesive same-package domain files "
                    f"under {max_lines} lines."
                )
            elif line_count > budget:
                violations.append(
                    f"{rel_str}: {line_count} lines exceeds its ratchet budget of {budget} lines "
                    f"(+{line_count - budget}). Place new code in a cohesive same-package domain file "
                    f"instead of expanding this legacy file."
                )

    for rel_str, budget in sorted(allowlist.items()):
        actual = actual_counts.get(rel_str)
        if actual is None:
            violations.append(
                f"{rel_str}: stale allowlist entry (file no longer exists under main Kotlin source roots). "
                f"Remove it from {ALLOWLIST_REL_PATH.as_posix()}."
            )
        elif actual <= max_lines:
            violations.append(
                f"{rel_str}: stale allowlist entry ({actual} lines <= {max_lines}-line ceiling; budget was {budget}). "
                f"Remove it from {ALLOWLIST_REL_PATH.as_posix()} to lock in the improvement."
            )

    return violations, len(main_files), len(allowlist)


def write_allowlist(repo_root: Path, allowlist_path: Path, max_lines: int) -> int:
    """Write a sorted allowlist containing all current main `.kt` files exceeding `max_lines`."""
    rows: list[str] = []
    for rel_path in iter_main_kotlin_files(repo_root):
        line_count = count_file_lines(repo_root / rel_path)
        if line_count > max_lines:
            rows.append(f"{rel_path.as_posix()} {line_count}\n")
    allowlist_path.write_text(ALLOWLIST_HEADER + "".join(rows), encoding="utf-8")
    return len(rows)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce a line-count ceiling on main Kotlin source files with a shrinking ratchet allowlist."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to the repository root (defaults to the repo containing this script).",
    )
    parser.add_argument(
        "--allowlist",
        type=Path,
        default=None,
        help="Optional override path to the ratchet allowlist file.",
    )
    parser.add_argument(
        "--max-lines",
        type=int,
        default=DEFAULT_MAX_LINES,
        help=f"Maximum allowed lines for non-allowlisted main .kt files (default: {DEFAULT_MAX_LINES}).",
    )
    parser.add_argument(
        "--write-allowlist",
        action="store_true",
        help="Regenerate the allowlist file from current main .kt files exceeding --max-lines.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()
    allowlist_path = args.allowlist.resolve() if args.allowlist is not None else repo_root / ALLOWLIST_REL_PATH

    if args.write_allowlist:
        count = write_allowlist(repo_root, allowlist_path, args.max_lines)
        print(
            f"[check_kotlin_file_size] Wrote {count} allowlisted file(s) exceeding "
            f"{args.max_lines} lines to {allowlist_path}."
        )
        return 0

    violations, total_files, allowlisted_count = check_kotlin_file_sizes(
        repo_root=repo_root,
        allowlist_path=allowlist_path,
        max_lines=args.max_lines,
    )
    if violations:
        for violation in violations:
            sys.stderr.write(f"check_kotlin_file_size error: {violation}\n")
        return 1

    print(
        f"[check_kotlin_file_size] OK: {total_files} main Kotlin file(s) checked against "
        f"{args.max_lines}-line ceiling ({allowlisted_count} legacy allowlisted file(s) within budget, 0 stale)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
