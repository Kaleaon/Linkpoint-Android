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
)
from strict_json import load_json_strict  # noqa: E402

DEFAULT_MANIFEST_REL = "tools/ci/app_test_shard_timings.json"
DEFAULT_TEST_SRC_REL = "app/src/test/kotlin"
DEFAULT_MAX_UNLISTED_PCT = 5.0


def check_manifest_drift(
    repo_root: Path,
    *,
    manifest_rel: str = DEFAULT_MANIFEST_REL,
    test_src_rel: str = DEFAULT_TEST_SRC_REL,
    max_unlisted_pct: float = DEFAULT_MAX_UNLISTED_PCT,
) -> tuple[list[str], dict[str, object]]:
    """Validate the shard timing manifest against discovered `*Test.kt` files."""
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

    raw_timings = doc.get("classTimingsSeconds")
    if not isinstance(raw_timings, dict) or not raw_timings:
        errors.append(f"{manifest_rel}: 'classTimingsSeconds' must be a non-empty JSON object.")
        return errors, {}

    raw_keys = list(raw_timings.keys())
    if raw_keys != sorted(raw_keys):
        errors.append(f"{manifest_rel}: 'classTimingsSeconds' keys must be sorted alphabetically.")

    manifest_keys: set[str] = set()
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
            computed_total += float(value)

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

    discovered_keys = discover_kotlin_test_keys(str(test_src_dir))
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
            f"--merge-existing-shard-timings --test-src-dir {test_src_rel}."
        )

    if unlisted_pct >= max_unlisted_pct:
        sample = ", ".join(unlisted_keys[:10])
        suffix = f" (+{len(unlisted_keys) - 10} more)" if len(unlisted_keys) > 10 else ""
        errors.append(
            f"{manifest_rel}: {len(unlisted_keys)}/{len(discovered_keys)} "
            f"({unlisted_pct:.2f}%) *Test.kt files under {test_src_rel} are unlisted "
            f"(must stay below {max_unlisted_pct:.2f}%): {sample}{suffix}. "
            f"Refresh with tools/ci/report_junit.py --write-shard-timings {manifest_rel} "
            f"--merge-existing-shard-timings --test-src-dir {test_src_rel}."
        )

    stats: dict[str, object] = {
        "skipped": False,
        "discovered": len(discovered_keys),
        "covered": len(discovered_keys) - len(unlisted_keys),
        "unlisted": len(unlisted_keys),
        "unlisted_pct": unlisted_pct,
        "stale": len(stale_keys),
    }
    return errors, stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify tools/ci/app_test_shard_timings.json coverage and staleness."
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Repository root directory.",
    )
    parser.add_argument(
        "--manifest",
        default=DEFAULT_MANIFEST_REL,
        help=f"Relative path to shard timing manifest (default: {DEFAULT_MANIFEST_REL}).",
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
    args = parser.parse_args(argv)

    errors, stats = check_manifest_drift(
        Path(args.repo_root).resolve(),
        manifest_rel=args.manifest,
        test_src_rel=args.test_src_dir,
        max_unlisted_pct=args.max_unlisted_pct,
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
