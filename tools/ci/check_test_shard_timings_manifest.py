#!/usr/bin/env python3
"""Verify that tools/ci/app_test_shard_timings.json stays in sync with app/src/test/kotlin.

Checks:
1. Manifest schema (schemaVersion == 1, sorted canonical keys, finite non-negative
   durations, accurate classCount and totalSeconds).
2. Zero stale entries (every key in classTimingsSeconds maps to an existing
   `*Test.kt` file under `app/src/test/kotlin`, excluding `*BenchmarkTest.kt`).
3. Unlisted `*Test.kt` files stay strictly below the configured drift threshold
   (default: 5.0% of discovered `*Test.kt` files).
"""

from __future__ import annotations

import argparse
from collections import Counter
import json
import math
from pathlib import Path
import sys

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from report_junit import (  # noqa: E402
    SHARD_TIMINGS_SCHEMA_VERSION,
    canonical_test_shard_key,
    discover_kotlin_test_keys,
    is_roborazzi_test_shard_key,
    is_valid_run_id,
)
from strict_json import is_valid_commit_sha, load_json_strict  # noqa: E402

DEFAULT_MANIFEST_REL = "tools/ci/app_test_shard_timings.json"
DEFAULT_TEST_SRC_REL = "app/src/test/kotlin"
DEFAULT_MAX_UNLISTED_PCT = 5.0
DEFAULT_MAX_SYNTHETIC_PCT = 25.0
MIN_CLASSES_FOR_SYNTHETIC_CHECK = 10
SYNTHETIC_LINEAR_GRIDS: tuple[tuple[float, float], ...] = (
    (0.2, 0.3),
    (0.04, 0.015),
    (0.55, 0.14),
    (0.2, 0.06),
)
FLAT_FALLBACK_WEIGHTS: tuple[float, ...] = (0.5, 3.0)
_GRID_TOLERANCE = 1e-6


def _matches_linear_grid(value: float, offset: float, step: float) -> bool:
    if value + _GRID_TOLERANCE < offset:
        return False
    steps = (value - offset) / step
    nearest = round(steps)
    if nearest < 0:
        return False
    return abs(value - (offset + nearest * step)) <= _GRID_TOLERANCE


def is_synthetic_or_fallback_weight(value: float) -> bool:
    """Return True if a duration matches a known synthetic step grid or flat fallback constant."""
    for flat in FLAT_FALLBACK_WEIGHTS:
        if abs(value - flat) <= _GRID_TOLERANCE:
            return True
    for offset, step in SYNTHETIC_LINEAR_GRIDS:
        if _matches_linear_grid(value, offset, step):
            return True
    return False


def analyze_synthetic_timings(class_timings: dict[str, float]) -> dict[str, object]:
    """Measure how many entries match synthetic linear grids, flat fallbacks, or a dominant constant."""
    total = len(class_timings)
    if total == 0:
        return {
            "total": 0,
            "synthetic_count": 0,
            "synthetic_pct": 0.0,
            "dominant_value": None,
            "dominant_count": 0,
            "dominant_pct": 0.0,
        }
    synthetic_count = 0
    non_zero_counts: Counter[float] = Counter()
    for raw_val in class_timings.values():
        val = round(float(raw_val), 3)
        if is_synthetic_or_fallback_weight(val):
            synthetic_count += 1
        if val > 0.0:
            non_zero_counts[val] += 1

    dominant_value: float | None = None
    dominant_count = 0
    if non_zero_counts:
        dominant_value, dominant_count = non_zero_counts.most_common(1)[0]

    return {
        "total": total,
        "synthetic_count": synthetic_count,
        "synthetic_pct": (synthetic_count / total) * 100.0,
        "dominant_value": dominant_value,
        "dominant_count": dominant_count,
        "dominant_pct": (dominant_count / total) * 100.0,
    }


def validate_manifest_provenance(doc: dict[str, object], manifest_rel: str) -> list[str]:
    """Validate the optional/required measurement provenance block on a shard timing manifest."""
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
            f"{manifest_rel}: provenance.commitSha must be a 40-character lowercase hex commit SHA "
            f"(got {commit_sha!r})."
        )
    return errors


def check_manifest_drift(
    repo_root: Path,
    *,
    manifest_rel: str = DEFAULT_MANIFEST_REL,
    test_src_rel: str = DEFAULT_TEST_SRC_REL,
    max_unlisted_pct: float = DEFAULT_MAX_UNLISTED_PCT,
    require_provenance: bool = False,
    reject_synthetic: bool = False,
    max_synthetic_pct: float = DEFAULT_MAX_SYNTHETIC_PCT,
) -> tuple[list[str], dict[str, object]]:
    """Validate the shard timing manifest against discovered non-Roborazzi `*Test.kt` files."""
    manifest_path = Path(manifest_rel)
    if not manifest_path.is_absolute():
        manifest_path = repo_root / manifest_rel
    test_src_dir = repo_root / test_src_rel

    if not test_src_dir.is_dir():
        return [], {
            "skipped": True,
            "reason": f"{test_src_rel} not present",
        }

    errors: list[str] = []
    if not manifest_path.is_file():
        return [f"{manifest_rel}: required shard timing manifest is missing."], {}

    try:
        doc = load_json_strict(str(manifest_path))
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        return [f"{manifest_rel}: failed to parse JSON: {exc}"], {}

    if not isinstance(doc, dict):
        return [f"{manifest_rel}: top-level JSON value must be an object."], {}

    schema_version = doc.get("schemaVersion")
    if (
        not isinstance(schema_version, int)
        or isinstance(schema_version, bool)
        or schema_version != SHARD_TIMINGS_SCHEMA_VERSION
    ):
        errors.append(
            f"{manifest_rel}: unsupported schemaVersion {schema_version!r} "
            f"(expected {SHARD_TIMINGS_SCHEMA_VERSION})."
        )

    has_provenance = "provenance" in doc and doc.get("provenance") is not None
    if require_provenance or has_provenance:
        errors.extend(validate_manifest_provenance(doc, manifest_rel))

    raw_timings = doc.get("classTimingsSeconds")
    if not isinstance(raw_timings, dict) or not raw_timings:
        errors.append(f"{manifest_rel}: 'classTimingsSeconds' must be a non-empty JSON object.")
        return errors, {}

    raw_keys = list(raw_timings.keys())
    if raw_keys != sorted(raw_keys):
        errors.append(f"{manifest_rel}: 'classTimingsSeconds' keys must be sorted alphabetically.")

    manifest_keys: set[str] = set()
    numeric_timings: dict[str, float] = {}
    roborazzi_keys: list[str] = []
    computed_total = 0.0
    for key, value in raw_timings.items():
        if not isinstance(key, str) or not key.strip():
            errors.append(f"{manifest_rel}: invalid manifest key {key!r}.")
            continue
        canonical = canonical_test_shard_key(key)
        if canonical != key:
            errors.append(
                f"{manifest_rel}: key {key!r} is not in canonical '<pkg>/<OuterClass>' form "
                f"(expected {canonical!r})."
            )
        manifest_keys.add(canonical)
        if is_roborazzi_test_shard_key(canonical):
            roborazzi_keys.append(canonical)
        if (
            not isinstance(value, (int, float))
            or isinstance(value, bool)
            or not math.isfinite(float(value))
            or float(value) < 0.0
        ):
            errors.append(
                f"{manifest_rel}: key {key!r} has invalid duration {value!r} "
                f"(expected finite non-negative number)."
            )
        else:
            fval = float(value)
            numeric_timings[canonical] = fval
            computed_total += fval

    if roborazzi_keys:
        sample = ", ".join(sorted(roborazzi_keys)[:5])
        errors.append(
            f"{manifest_rel}: found {len(roborazzi_keys)} excluded Roborazzi snapshot "
            f"entr{'y' if len(roborazzi_keys) == 1 else 'ies'}: {sample}. "
            f"Refresh with tools/ci/report_junit.py --write-shard-timings {manifest_rel} "
            f"--test-src-dir {test_src_rel}."
        )

    class_count = doc.get("classCount")
    if (
        not isinstance(class_count, int)
        or isinstance(class_count, bool)
        or class_count != len(raw_timings)
    ):
        errors.append(
            f"{manifest_rel}: classCount ({class_count!r}) does not match "
            f"len(classTimingsSeconds) ({len(raw_timings)})."
        )

    total_seconds = doc.get("totalSeconds")
    if (
        not isinstance(total_seconds, (int, float))
        or isinstance(total_seconds, bool)
        or not math.isfinite(float(total_seconds))
        or abs(float(total_seconds) - round(computed_total, 3)) > 0.05
    ):
        errors.append(
            f"{manifest_rel}: totalSeconds ({total_seconds!r}) does not match sum of "
            f"classTimingsSeconds ({round(computed_total, 3)})."
        )

    synthetic_analysis = analyze_synthetic_timings(numeric_timings)
    enforce_synthetic = reject_synthetic or require_provenance or has_provenance
    if enforce_synthetic and len(numeric_timings) >= MIN_CLASSES_FOR_SYNTHETIC_CHECK:
        synthetic_pct = float(synthetic_analysis["synthetic_pct"])
        if synthetic_pct >= max_synthetic_pct:
            errors.append(
                f"{manifest_rel}: {synthetic_analysis['synthetic_count']}/{synthetic_analysis['total']} "
                f"({synthetic_pct:.2f}%) class timings match synthetic linear step grids or flat "
                f"fallback constants (must stay below {max_synthetic_pct:.2f}%). Replace with measured "
                f"4-shard CI JUnit timings via tools/ci/report_junit.py --write-shard-timings "
                f"(without --merge-existing-shard-timings)."
            )
        dominant_pct = float(synthetic_analysis["dominant_pct"])
        if dominant_pct >= 50.0:
            errors.append(
                f"{manifest_rel}: {synthetic_analysis['dominant_count']}/{synthetic_analysis['total']} "
                f"({dominant_pct:.2f}%) class timings share the identical constant "
                f"{synthetic_analysis['dominant_value']}s (must stay below 50.00%)."
            )

    discovered_keys = discover_kotlin_test_keys(str(test_src_dir), exclude_roborazzi=True)
    if not discovered_keys:
        return errors, {
            "skipped": True,
            "reason": f"no *Test.kt files under {test_src_rel}",
        }

    stale_keys = sorted(manifest_keys - discovered_keys)
    unlisted_keys = sorted(discovered_keys - manifest_keys)
    unlisted_pct = (len(unlisted_keys) / len(discovered_keys)) * 100.0

    if stale_keys:
        sample = ", ".join(stale_keys[:10])
        suffix = f" (+{len(stale_keys) - 10} more)" if len(stale_keys) > 10 else ""
        errors.append(
            f"{manifest_rel}: found {len(stale_keys)} stale manifest entr"
            f"{'y' if len(stale_keys) == 1 else 'ies'} not matching any *Test.kt file under "
            f"{test_src_rel}: {sample}{suffix}. "
            f"Refresh with tools/ci/report_junit.py --write-shard-timings {manifest_rel} "
            f"--test-src-dir {test_src_rel}."
        )

    if unlisted_pct >= max_unlisted_pct:
        sample = ", ".join(unlisted_keys[:10])
        suffix = f" (+{len(unlisted_keys) - 10} more)" if len(unlisted_keys) > 10 else ""
        errors.append(
            f"{manifest_rel}: {len(unlisted_keys)}/{len(discovered_keys)} "
            f"({unlisted_pct:.2f}%) *Test.kt files under {test_src_rel} are unlisted "
            f"(must stay below {max_unlisted_pct:.2f}%): {sample}{suffix}. "
            f"Refresh with tools/ci/report_junit.py --write-shard-timings {manifest_rel} "
            f"--test-src-dir {test_src_rel}."
        )

    stats: dict[str, object] = {
        "skipped": False,
        "discovered": len(discovered_keys),
        "covered": len(discovered_keys) - len(unlisted_keys),
        "unlisted": len(unlisted_keys),
        "unlisted_pct": unlisted_pct,
        "stale": len(stale_keys),
        "roborazzi": len(roborazzi_keys),
        "has_provenance": has_provenance,
        "synthetic_count": synthetic_analysis["synthetic_count"],
        "synthetic_pct": synthetic_analysis["synthetic_pct"],
    }
    return errors, stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify tools/ci/app_test_shard_timings.json coverage, provenance, and staleness."
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Repository root directory.",
    )
    parser.add_argument(
        "--manifest",
        default=DEFAULT_MANIFEST_REL,
        help=f"Relative or absolute path to shard timing manifest (default: {DEFAULT_MANIFEST_REL}).",
    )
    parser.add_argument(
        "--test-src-dir",
        default=DEFAULT_TEST_SRC_REL,
        help=f"Relative path to app test Kotlin sources (default: {DEFAULT_TEST_SRC_REL}).",
    )
    parser.add_argument(
        "--max-unlisted-pct",
        type=float,
        default=DEFAULT_MAX_UNLISTED_PCT,
        help=f"Exclusive upper bound percentage of unlisted *Test.kt files (default: {DEFAULT_MAX_UNLISTED_PCT}).",
    )
    parser.add_argument(
        "--require-provenance",
        action="store_true",
        help="Require valid provenance (workflow, runId, commitSha) and reject synthetic/fallback timing grids.",
    )
    parser.add_argument(
        "--reject-synthetic",
        action="store_true",
        help="Reject manifests dominated by synthetic linear step grids or flat fallback constants.",
    )
    parser.add_argument(
        "--max-synthetic-pct",
        type=float,
        default=DEFAULT_MAX_SYNTHETIC_PCT,
        help=f"Exclusive upper bound percentage of synthetic/fallback weights when enforced (default: {DEFAULT_MAX_SYNTHETIC_PCT}).",
    )
    args = parser.parse_args(argv)

    errors, stats = check_manifest_drift(
        Path(args.repo_root).resolve(),
        manifest_rel=args.manifest,
        test_src_rel=args.test_src_dir,
        max_unlisted_pct=args.max_unlisted_pct,
        require_provenance=args.require_provenance,
        reject_synthetic=args.reject_synthetic,
        max_synthetic_pct=args.max_synthetic_pct,
    )
    if errors:
        for err in errors:
            sys.stderr.write(f"check_test_shard_timings_manifest error: {err}\n")
        return 1

    if stats.get("skipped"):
        print(
            f"[check_test_shard_timings_manifest] OK: skipped ({stats.get('reason')})."
        )
        return 0

    print(
        "[check_test_shard_timings_manifest] OK: "
        f"{stats['covered']}/{stats['discovered']} *Test.kt files covered "
        f"({stats['unlisted_pct']:.2f}% unlisted < {args.max_unlisted_pct:.2f}%), "
        f"{stats['stale']} stale entries."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
