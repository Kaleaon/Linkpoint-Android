#!/usr/bin/env python3
"""Verify that tools/ci/helper_test_shard_timings.json stays in sync with helper test suites.

Checks:
1. Manifest schema (schemaVersion == 1, sorted keys, finite non-negative durations,
   accurate moduleCount, testCaseCount, totalModuleSeconds, and totalTestCaseSeconds).
2. Optional or required provenance metadata (workflow, runId, commitSha).
3. Zero stale entries (every module and test case key in the manifest maps to an
   existing discovered helper test module/method under tools/ci and tools/opensim).
4. Unlisted helper test modules and test cases stay strictly below the configured
   drift threshold (default: 5.0%).
"""

from __future__ import annotations

import argparse
import ast
import fnmatch
import json
import math
import os
from pathlib import Path
import sys
from typing import Sequence

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from run_helper_tests import (  # noqa: E402
    DEFAULT_PATTERN,
    DEFAULT_SUITES,
    DEFAULT_TIMINGS_MANIFEST_REL,
    TIMINGS_MANIFEST_SCHEMA_VERSION,
)
from strict_json import (  # noqa: E402
    is_valid_commit_sha,
    is_valid_run_id,
    load_json_strict,
)

DEFAULT_MANIFEST_REL = DEFAULT_TIMINGS_MANIFEST_REL
DEFAULT_MAX_UNLISTED_PCT = 5.0
_TOTAL_TOLERANCE_SECONDS = 0.05


def discover_helper_tests(
    repo_root: Path,
    suites: Sequence[str] = DEFAULT_SUITES,
    pattern: str = DEFAULT_PATTERN,
) -> tuple[set[str], set[str], list[str]]:
    """Discover helper test modules and test cases via AST parsing.

    Returns ``(discovered_modules, discovered_cases, present_suites)`` where module
    keys are POSIX paths relative to ``repo_root`` and test case keys have the form
    ``<module_rel_path>::<module_dotted>.<ClassName>.<method_name>``.
    """
    resolved_root = repo_root.resolve()
    discovered_modules: set[str] = set()
    discovered_cases: set[str] = set()
    present_suites: list[str] = []
    seen_rel_paths: set[str] = set()

    for suite in suites:
        suite_path = resolved_root / suite
        if not suite_path.is_dir():
            continue
        present_suites.append(suite)

        for dirpath, dirnames, filenames in os.walk(suite_path):
            dirnames[:] = sorted(
                d for d in dirnames if d != "__pycache__" and not d.startswith(".")
            )
            current_dir = Path(dirpath)
            for filename in sorted(filenames):
                if not filename.endswith(".py"):
                    continue
                if not fnmatch.fnmatch(filename, pattern):
                    continue
                file_path = current_dir / filename
                rel_path = file_path.relative_to(resolved_root).as_posix()
                if rel_path in seen_rel_paths:
                    continue
                seen_rel_paths.add(rel_path)
                discovered_modules.add(rel_path)

                try:
                    source_text = file_path.read_text(encoding="utf-8", errors="ignore")
                    tree = ast.parse(source_text, filename=str(file_path))
                except (OSError, SyntaxError):
                    continue

                rel_to_suite = file_path.relative_to(suite_path).with_suffix("")
                mod_dotted = ".".join(rel_to_suite.parts)
                for node in tree.body:
                    if isinstance(node, ast.ClassDef):
                        for item in node.body:
                            if (
                                isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef))
                                and item.name.startswith("test")
                            ):
                                discovered_cases.add(
                                    f"{rel_path}::{mod_dotted}.{node.name}.{item.name}"
                                )

    return discovered_modules, discovered_cases, present_suites


def validate_manifest_provenance(doc: dict[str, object], manifest_rel: str) -> list[str]:
    """Validate the optional/required measurement provenance block on a helper timing manifest."""
    errors: list[str] = []
    provenance = doc.get("provenance")
    if not isinstance(provenance, dict):
        return [
            f"{manifest_rel}: missing or invalid 'provenance' object "
            f"(expected workflow, runId, and commitSha)."
        ]
    workflow = provenance.get("workflow")
    if not isinstance(workflow, str) or not workflow.strip():
        errors.append(
            f"{manifest_rel}: provenance.workflow must be a non-empty string (got {workflow!r})."
        )
    run_id = provenance.get("runId")
    if not isinstance(run_id, str) or not is_valid_run_id(run_id):
        errors.append(
            f"{manifest_rel}: provenance.runId must be a positive integer string (got {run_id!r})."
        )
    commit_sha = provenance.get("commitSha")
    if not isinstance(commit_sha, str) or not is_valid_commit_sha(commit_sha):
        errors.append(
            f"{manifest_rel}: provenance.commitSha must be a 40-character hexadecimal commit SHA "
            f"(got {commit_sha!r})."
        )
    if "shardCount" in provenance:
        shard_count = provenance.get("shardCount")
        if isinstance(shard_count, bool) or not isinstance(shard_count, int) or shard_count < 1:
            errors.append(
                f"{manifest_rel}: provenance.shardCount must be a positive integer (got {shard_count!r})."
            )
    if "shardIndex" in provenance:
        shard_index = provenance.get("shardIndex")
        if isinstance(shard_index, bool) or not isinstance(shard_index, int) or shard_index < 0:
            errors.append(
                f"{manifest_rel}: provenance.shardIndex must be a non-negative integer (got {shard_index!r})."
            )
    return errors


def _validate_timing_map(
    raw_map: object,
    *,
    field_name: str,
    manifest_rel: str,
    require_case_separator: bool = False,
) -> tuple[list[str], set[str], float]:
    errors: list[str] = []
    if not isinstance(raw_map, dict) or not raw_map:
        return [f"{manifest_rel}: '{field_name}' must be a non-empty JSON object."], set(), 0.0

    raw_keys = list(raw_map.keys())
    if raw_keys != sorted(raw_keys):
        errors.append(f"{manifest_rel}: '{field_name}' keys must be sorted alphabetically.")

    valid_keys: set[str] = set()
    computed_total = 0.0
    for key, value in raw_map.items():
        if not isinstance(key, str) or not key.strip():
            errors.append(f"{manifest_rel}: invalid {field_name} key {key!r}.")
            continue
        if require_case_separator and "::" not in key:
            errors.append(
                f"{manifest_rel}: test case key {key!r} must use '<module_rel_path>::<case_id>' format."
            )
        valid_keys.add(key)
        if (
            isinstance(value, bool)
            or not isinstance(value, (int, float))
            or not math.isfinite(float(value))
            or float(value) < 0.0
        ):
            errors.append(
                f"{manifest_rel}: {field_name}[{key!r}] has invalid duration {value!r} "
                f"(expected finite non-negative number)."
            )
        else:
            computed_total += float(value)

    return errors, valid_keys, computed_total


def check_manifest_drift(
    repo_root: Path,
    *,
    manifest_rel: str = DEFAULT_MANIFEST_REL,
    suites: Sequence[str] = DEFAULT_SUITES,
    pattern: str = DEFAULT_PATTERN,
    max_unlisted_pct: float = DEFAULT_MAX_UNLISTED_PCT,
    require_provenance: bool = False,
) -> tuple[list[str], dict[str, object]]:
    """Validate the helper test shard timing manifest against discovered helper tests."""
    discovered_modules, discovered_cases, present_suites = discover_helper_tests(
        repo_root,
        suites=suites,
        pattern=pattern,
    )
    if not present_suites:
        return [], {
            "skipped": True,
            "reason": f"none of {', '.join(suites)} present",
        }
    if not discovered_modules:
        return [], {
            "skipped": True,
            "reason": f"no test modules matching '{pattern}' under {', '.join(present_suites)}",
        }

    manifest_path = Path(manifest_rel)
    if not manifest_path.is_absolute():
        manifest_path = repo_root / manifest_rel

    if not manifest_path.is_file():
        return [f"{manifest_rel}: required helper test shard timing manifest is missing."], {}

    try:
        doc = load_json_strict(str(manifest_path))
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        return [f"{manifest_rel}: failed to parse JSON: {exc}"], {}

    if not isinstance(doc, dict):
        return [f"{manifest_rel}: top-level JSON value must be an object."], {}

    errors: list[str] = []
    schema_version = doc.get("schemaVersion")
    if (
        isinstance(schema_version, bool)
        or not isinstance(schema_version, int)
        or schema_version != TIMINGS_MANIFEST_SCHEMA_VERSION
    ):
        errors.append(
            f"{manifest_rel}: unsupported schemaVersion {schema_version!r} "
            f"(expected {TIMINGS_MANIFEST_SCHEMA_VERSION})."
        )

    has_provenance = "provenance" in doc and doc.get("provenance") is not None
    if require_provenance or has_provenance:
        errors.extend(validate_manifest_provenance(doc, manifest_rel))

    mod_errors, manifest_modules, computed_mod_total = _validate_timing_map(
        doc.get("moduleTimingsSeconds"),
        field_name="moduleTimingsSeconds",
        manifest_rel=manifest_rel,
    )
    errors.extend(mod_errors)

    case_errors, manifest_cases, computed_case_total = _validate_timing_map(
        doc.get("testCaseTimingsSeconds"),
        field_name="testCaseTimingsSeconds",
        manifest_rel=manifest_rel,
        require_case_separator=True,
    )
    errors.extend(case_errors)

    raw_modules = doc.get("moduleTimingsSeconds")
    raw_cases = doc.get("testCaseTimingsSeconds")
    if isinstance(raw_modules, dict):
        module_count = doc.get("moduleCount")
        if (
            isinstance(module_count, bool)
            or not isinstance(module_count, int)
            or module_count != len(raw_modules)
        ):
            errors.append(
                f"{manifest_rel}: moduleCount ({module_count!r}) does not match "
                f"len(moduleTimingsSeconds) ({len(raw_modules)})."
            )
        total_mod_seconds = doc.get("totalModuleSeconds")
        if (
            isinstance(total_mod_seconds, bool)
            or not isinstance(total_mod_seconds, (int, float))
            or not math.isfinite(float(total_mod_seconds))
            or abs(float(total_mod_seconds) - round(computed_mod_total, 4)) > _TOTAL_TOLERANCE_SECONDS
        ):
            errors.append(
                f"{manifest_rel}: totalModuleSeconds ({total_mod_seconds!r}) does not match sum of "
                f"moduleTimingsSeconds ({round(computed_mod_total, 4)})."
            )

    if isinstance(raw_cases, dict):
        test_case_count = doc.get("testCaseCount")
        if (
            isinstance(test_case_count, bool)
            or not isinstance(test_case_count, int)
            or test_case_count != len(raw_cases)
        ):
            errors.append(
                f"{manifest_rel}: testCaseCount ({test_case_count!r}) does not match "
                f"len(testCaseTimingsSeconds) ({len(raw_cases)})."
            )
        total_case_seconds = doc.get("totalTestCaseSeconds")
        if (
            isinstance(total_case_seconds, bool)
            or not isinstance(total_case_seconds, (int, float))
            or not math.isfinite(float(total_case_seconds))
            or abs(float(total_case_seconds) - round(computed_case_total, 4)) > _TOTAL_TOLERANCE_SECONDS
        ):
            errors.append(
                f"{manifest_rel}: totalTestCaseSeconds ({total_case_seconds!r}) does not match sum of "
                f"testCaseTimingsSeconds ({round(computed_case_total, 4)})."
            )

    if not manifest_modules or not manifest_cases:
        return errors, {}

    refresh_hint = (
        f"Refresh with python3 tools/ci/run_helper_tests.py --merge-timings-manifests "
        f"<shard-0.json> <shard-1.json> <shard-2.json> <shard-3.json> "
        f"--write-timings-manifest {manifest_rel} (or --write-timings-manifest {manifest_rel} locally)."
    )

    stale_modules = sorted(manifest_modules - discovered_modules)
    unlisted_modules = sorted(discovered_modules - manifest_modules)
    unlisted_modules_pct = (len(unlisted_modules) / len(discovered_modules)) * 100.0

    stale_cases = sorted(manifest_cases - discovered_cases)
    unlisted_cases = sorted(discovered_cases - manifest_cases)
    unlisted_cases_pct = (
        (len(unlisted_cases) / len(discovered_cases)) * 100.0
        if discovered_cases
        else 0.0
    )

    if stale_modules:
        sample = ", ".join(stale_modules[:10])
        suffix = f" (+{len(stale_modules) - 10} more)" if len(stale_modules) > 10 else ""
        errors.append(
            f"{manifest_rel}: found {len(stale_modules)} stale module entr"
            f"{'y' if len(stale_modules) == 1 else 'ies'}: {sample}{suffix}. {refresh_hint}"
        )

    if stale_cases:
        sample = ", ".join(stale_cases[:10])
        suffix = f" (+{len(stale_cases) - 10} more)" if len(stale_cases) > 10 else ""
        errors.append(
            f"{manifest_rel}: found {len(stale_cases)} stale test case entr"
            f"{'y' if len(stale_cases) == 1 else 'ies'}: {sample}{suffix}. {refresh_hint}"
        )

    if unlisted_modules_pct >= max_unlisted_pct:
        sample = ", ".join(unlisted_modules[:10])
        suffix = f" (+{len(unlisted_modules) - 10} more)" if len(unlisted_modules) > 10 else ""
        errors.append(
            f"{manifest_rel}: {len(unlisted_modules)}/{len(discovered_modules)} "
            f"({unlisted_modules_pct:.2f}%) helper test modules are unlisted "
            f"(must stay below {max_unlisted_pct:.2f}%): {sample}{suffix}. {refresh_hint}"
        )

    if discovered_cases and unlisted_cases_pct >= max_unlisted_pct:
        sample = ", ".join(unlisted_cases[:10])
        suffix = f" (+{len(unlisted_cases) - 10} more)" if len(unlisted_cases) > 10 else ""
        errors.append(
            f"{manifest_rel}: {len(unlisted_cases)}/{len(discovered_cases)} "
            f"({unlisted_cases_pct:.2f}%) helper test cases are unlisted "
            f"(must stay below {max_unlisted_pct:.2f}%): {sample}{suffix}. {refresh_hint}"
        )

    stats: dict[str, object] = {
        "skipped": False,
        "discovered_modules": len(discovered_modules),
        "covered_modules": len(discovered_modules) - len(unlisted_modules),
        "unlisted_modules": len(unlisted_modules),
        "unlisted_modules_pct": unlisted_modules_pct,
        "stale_modules": len(stale_modules),
        "discovered_cases": len(discovered_cases),
        "covered_cases": len(discovered_cases) - len(unlisted_cases),
        "unlisted_cases": len(unlisted_cases),
        "unlisted_cases_pct": unlisted_cases_pct,
        "stale_cases": len(stale_cases),
        "has_provenance": has_provenance,
    }
    return errors, stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify tools/ci/helper_test_shard_timings.json coverage, provenance, and staleness."
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Repository root directory.",
    )
    parser.add_argument(
        "--manifest",
        default=DEFAULT_MANIFEST_REL,
        help=f"Relative or absolute path to helper shard timing manifest (default: {DEFAULT_MANIFEST_REL}).",
    )
    parser.add_argument(
        "--suite",
        action="append",
        dest="suites",
        default=None,
        help="Relative suite directory to discover tests in (repeatable; default: tools/ci and tools/opensim).",
    )
    parser.add_argument(
        "--pattern",
        default=DEFAULT_PATTERN,
        help=f"Filename glob pattern for test discovery (default: {DEFAULT_PATTERN}).",
    )
    parser.add_argument(
        "--max-unlisted-pct",
        type=float,
        default=DEFAULT_MAX_UNLISTED_PCT,
        help=f"Exclusive upper bound percentage of unlisted modules/test cases (default: {DEFAULT_MAX_UNLISTED_PCT}).",
    )
    parser.add_argument(
        "--require-provenance",
        action="store_true",
        help="Require valid provenance (workflow, runId, commitSha).",
    )
    args = parser.parse_args(argv)

    suites = tuple(args.suites) if args.suites else DEFAULT_SUITES
    errors, stats = check_manifest_drift(
        Path(args.repo_root).resolve(),
        manifest_rel=args.manifest,
        suites=suites,
        pattern=args.pattern,
        max_unlisted_pct=args.max_unlisted_pct,
        require_provenance=args.require_provenance,
    )
    if errors:
        for err in errors:
            sys.stderr.write(f"check_helper_test_shard_timings_manifest error: {err}\n")
        return 1

    if stats.get("skipped"):
        print(
            f"[check_helper_test_shard_timings_manifest] OK: skipped ({stats.get('reason')})."
        )
        return 0

    print(
        "[check_helper_test_shard_timings_manifest] OK: "
        f"{stats['covered_modules']}/{stats['discovered_modules']} modules "
        f"({stats['unlisted_modules_pct']:.2f}% unlisted < {args.max_unlisted_pct:.2f}%), "
        f"{stats['covered_cases']}/{stats['discovered_cases']} test cases "
        f"({stats['unlisted_cases_pct']:.2f}% unlisted < {args.max_unlisted_pct:.2f}%), "
        f"{stats['stale_modules']} stale modules, {stats['stale_cases']} stale test cases."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
