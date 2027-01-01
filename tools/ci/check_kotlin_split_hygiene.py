#!/usr/bin/env python3
"""Scoped split hygiene helper for Kotlin modularity splits.

Designed to be run right after extracting a Compose section or Kotlin file:
  1. Checks (or with ``--fix``, prunes) unused imports in the scoped Kotlin files.
  2. Validates literal ``>= 4.dp`` ``Spacer(...)`` counts in scoped UI/widget
     files against ``legacy_literal_spacer_allowlist`` in
     ``tools/ci/ui_ratcheted_token_allowlists.json``:
       - Reports unallowlisted literal spacers (never auto-adds new files to
         the legacy allowlist; extracted files must use
         ``LocalLinkpointDensity.current`` spacing tokens).
       - Reports over-budget counts (never auto-raises budgets).
       - Reports over-sized or zero-hit stale allowlist entries for scoped
         files, and with ``--fix`` ratchets them down (or removes 0-hit entries)
         deterministically.

Only inspects explicitly specified files, ``--staged`` files, ``--base-ref``
changed files, or working-tree modified/untracked Kotlin files so unrelated
modules are never rewritten.
"""

from __future__ import annotations

import argparse
from collections.abc import Sequence
from dataclasses import dataclass
import json
from pathlib import Path
import subprocess
import sys

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_unused_kotlin_imports import (  # noqa: E402
    find_unused_import_violations,
    prune_unused_imports,
)
from ui_semantic_token_invariants import (  # noqa: E402
    DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
    UI_RATCHETED_TOKEN_ALLOWLISTS_REL_PATH,
    UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
    WIDGETS_KOTLIN_REL_PATH,
    find_literal_spacer_violations,
    load_ui_ratcheted_token_allowlists,
    load_ui_token_exemption_manifest,
)

_PRESENCE_WIDGET_REL = (WIDGETS_KOTLIN_REL_PATH / "PresenceGlanceWidget.kt").as_posix()


@dataclass(frozen=True)
class SplitHygieneResult:
    files_scanned: int
    imports_removed: int
    allowlist_ratchets: tuple[str, ...]
    violations: tuple[str, ...]


def _run_git_lines(repo_root: Path, args: Sequence[str]) -> list[str]:
    proc = subprocess.run(
        ["git", "-c", "core.quotepath=false", *args],
        cwd=repo_root,
        capture_output=True,
        text=True,
        check=True,
    )
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


def discover_changed_kotlin_files(
    repo_root: Path,
    *,
    staged: bool = False,
    base_ref: str | None = None,
) -> list[Path]:
    """Discover scoped Kotlin files via git diff/status under *repo_root*."""
    rel_paths: set[str] = set()
    if staged:
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["diff", "--cached", "--name-only", "--diff-filter=ACMR"],
            )
        )
    elif base_ref:
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["diff", "--name-only", "--diff-filter=ACMR", f"{base_ref}...HEAD"],
            )
        )
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["diff", "--name-only", "--diff-filter=ACMR"],
            )
        )
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["diff", "--cached", "--name-only", "--diff-filter=ACMR"],
            )
        )
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["ls-files", "--others", "--exclude-standard"],
            )
        )
    else:
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["diff", "--name-only", "--diff-filter=ACMR"],
            )
        )
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["diff", "--cached", "--name-only", "--diff-filter=ACMR"],
            )
        )
        rel_paths.update(
            _run_git_lines(
                repo_root,
                ["ls-files", "--others", "--exclude-standard"],
            )
        )

    files: list[Path] = []
    for rel in sorted(rel_paths):
        candidate = (repo_root / rel).resolve()
        if (
            candidate.is_file()
            and candidate.suffix == ".kt"
            and not candidate.name.startswith("GeneratedCanonical")
        ):
            files.append(candidate)
    return files


def _resolve_explicit_kotlin_files(repo_root: Path, files: Sequence[Path]) -> list[Path]:
    resolved_files: list[Path] = []
    seen: set[Path] = set()
    for raw_path in files:
        candidate = raw_path if raw_path.is_absolute() else (repo_root / raw_path)
        resolved = candidate.resolve()
        if (
            resolved in seen
            or not resolved.is_file()
            or resolved.suffix != ".kt"
            or resolved.name.startswith("GeneratedCanonical")
        ):
            continue
        seen.add(resolved)
        resolved_files.append(resolved)
    resolved_files.sort(key=lambda p: p.as_posix())
    return resolved_files


def _load_ui_source_roots(repo_root: Path) -> tuple[str, ...]:
    manifest_path = repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
    if manifest_path.is_file():
        manifest, errors = load_ui_token_exemption_manifest(manifest_path)
        if not errors and manifest.ui_kotlin_source_roots:
            return tuple(manifest.ui_kotlin_source_roots)
    return DEFAULT_UI_KOTLIN_SOURCE_ROOTS


def resolve_spacer_allowlist_key(
    repo_rel_path: str,
    ui_source_roots: Sequence[str],
) -> str | None:
    """Return the legacy_literal_spacer_allowlist key for *repo_rel_path*, or None if not guarded."""
    normalized = repo_rel_path.replace("\\", "/")
    if normalized == _PRESENCE_WIDGET_REL:
        return "widgets/PresenceGlanceWidget.kt"
    for root in ui_source_roots:
        prefix = root.rstrip("/") + "/"
        if normalized.startswith(prefix):
            return normalized[len(prefix) :]
    return None


def _ratchet_spacer_allowlist_file(
    allowlists_path: Path,
    updates: dict[str, int],
) -> list[str]:
    """Apply downward ratchets (or 0-hit deletions) to legacy_literal_spacer_allowlist."""
    raw = json.loads(allowlists_path.read_text(encoding="utf-8"))
    spacer_map = dict(raw.get("legacy_literal_spacer_allowlist", {}))
    actions: list[str] = []
    for key, new_count in sorted(updates.items()):
        old_budget = spacer_map.get(key)
        if old_budget is None or new_count >= old_budget:
            continue
        if new_count == 0:
            del spacer_map[key]
            actions.append(
                f"removed stale legacy_literal_spacer_allowlist entry '{key}' (was {old_budget})"
            )
        else:
            spacer_map[key] = new_count
            actions.append(
                f"ratcheted legacy_literal_spacer_allowlist '{key}': {old_budget} -> {new_count}"
            )
    if actions:
        raw["legacy_literal_spacer_allowlist"] = dict(sorted(spacer_map.items()))
        allowlists_path.write_text(json.dumps(raw, indent=2) + "\n", encoding="utf-8")
    return actions


def run_split_hygiene(
    repo_root: Path,
    files: Sequence[Path],
    *,
    fix: bool = False,
) -> SplitHygieneResult:
    """Run unused-import and literal-spacer allowlist hygiene on *files*."""
    resolved_root = repo_root.resolve()
    target_files = _resolve_explicit_kotlin_files(resolved_root, files)
    if not target_files:
        return SplitHygieneResult(
            files_scanned=0,
            imports_removed=0,
            allowlist_ratchets=(),
            violations=(),
        )

    violations: list[str] = []
    imports_removed = 0
    allowlist_ratchets: list[str] = []

    ui_source_roots = _load_ui_source_roots(resolved_root)
    allowlists_path = resolved_root / UI_RATCHETED_TOKEN_ALLOWLISTS_REL_PATH
    allowlists, allowlist_errors = load_ui_ratcheted_token_allowlists(allowlists_path)
    if allowlists_path.is_file() and allowlist_errors:
        violations.extend(allowlist_errors)

    spacer_allowlist = allowlists.legacy_literal_spacer_allowlist
    pending_ratchets: dict[str, int] = {}

    for kt_file in target_files:
        try:
            rel_path = kt_file.relative_to(resolved_root).as_posix()
        except ValueError:
            rel_path = kt_file.as_posix()

        source = kt_file.read_text(encoding="utf-8")

        # 1. Unused imports check / autofix.
        if fix:
            updated, removed = prune_unused_imports(source)
            if removed:
                kt_file.write_text(updated, encoding="utf-8")
                source = updated
                imports_removed += len(removed)
        else:
            violations.extend(find_unused_import_violations(source, rel_path))

        # 2. Literal >= 4.dp Spacer(...) allowlist validation / downward ratcheting.
        allowlist_key = resolve_spacer_allowlist_key(rel_path, ui_source_roots)
        if allowlist_key is None:
            continue

        spacer_hits = find_literal_spacer_violations(source, rel_path)
        actual = len(spacer_hits)
        budget = spacer_allowlist.get(allowlist_key)

        if budget is None:
            if actual > 0:
                violations.extend(spacer_hits)
        elif actual > budget:
            violations.append(
                f"{rel_path}:1: literal >= 4.dp Spacer(...) count exceeded "
                f"legacy_literal_spacer_allowlist budget ({budget} -> {actual}; "
                f"replace moved/new spacers with LocalLinkpointDensity.current spacing tokens)"
            )
            violations.extend(spacer_hits)
        elif actual < budget:
            if fix and allowlists_path.is_file() and not allowlist_errors:
                pending_ratchets[allowlist_key] = actual
            elif actual == 0:
                violations.append(
                    f"{rel_path}:1: stale legacy_literal_spacer_allowlist entry "
                    f"(0 remaining literal >= 4.dp Spacer(...) sites, budget was {budget}; "
                    f"remove entry from {UI_RATCHETED_TOKEN_ALLOWLISTS_REL_PATH.as_posix()})"
                )
            else:
                violations.append(
                    f"{rel_path}:1: over-sized legacy_literal_spacer_allowlist budget "
                    f"(actual {actual} < budget {budget}; ratchet down in "
                    f"{UI_RATCHETED_TOKEN_ALLOWLISTS_REL_PATH.as_posix()})"
                )

    if pending_ratchets:
        allowlist_ratchets.extend(
            _ratchet_spacer_allowlist_file(allowlists_path, pending_ratchets)
        )

    return SplitHygieneResult(
        files_scanned=len(target_files),
        imports_removed=imports_removed,
        allowlist_ratchets=tuple(allowlist_ratchets),
        violations=tuple(violations),
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Scoped split hygiene helper: prune unused imports in touched Kotlin files "
            "and validate/ratchet legacy_literal_spacer_allowlist counts."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    parser.add_argument(
        "--fix",
        action="store_true",
        help=(
            "Prune unused imports in-place and ratchet down stale/over-sized "
            "legacy_literal_spacer_allowlist entries for scoped files."
        ),
    )
    scope_group = parser.add_mutually_exclusive_group()
    scope_group.add_argument(
        "--staged",
        action="store_true",
        help="Inspect only git-staged Kotlin files.",
    )
    scope_group.add_argument(
        "--base-ref",
        type=str,
        default=None,
        help="Inspect Kotlin files changed since <base-ref> plus local working-tree edits.",
    )
    parser.add_argument(
        "files",
        nargs="*",
        type=Path,
        help=(
            "Explicit Kotlin file paths to inspect (relative to --repo-root or absolute). "
            "When omitted, discovers modified/staged/untracked Kotlin files via git."
        ),
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    if args.files:
        target_files = args.files
    else:
        try:
            target_files = discover_changed_kotlin_files(
                repo_root,
                staged=args.staged,
                base_ref=args.base_ref,
            )
        except subprocess.CalledProcessError as exc:
            sys.stderr.write(f"check_kotlin_split_hygiene error: git discovery failed: {exc.stderr.strip()}\n")
            return 2

    result = run_split_hygiene(repo_root, target_files, fix=args.fix)

    if args.fix and (result.imports_removed or result.allowlist_ratchets):
        if result.imports_removed:
            print(
                f"[check_kotlin_split_hygiene] Removed {result.imports_removed} unused import(s) "
                f"across {result.files_scanned} Kotlin file(s)."
            )
        for action in result.allowlist_ratchets:
            print(f"[check_kotlin_split_hygiene] {action}")

    if result.violations:
        for err in result.violations:
            sys.stderr.write(f"check_kotlin_split_hygiene error: {err}\n")
        return 1

    print(
        f"[check_kotlin_split_hygiene] OK: {result.files_scanned} Kotlin file(s) clean."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
