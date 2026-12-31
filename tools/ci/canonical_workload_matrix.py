#!/usr/bin/env python3
"""Emit canonical workload tier IDs from tools/ci/canonical_workloads.json.

Produces a compact JSON array suitable for GitHub Actions ``fromJson(...)``
execution matrices and dynamic input-filter validation.

Uses only the Python standard library and requires only ``contents: read``.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
from typing import Sequence

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from strict_json import load_json_strict  # noqa: E402

DEFAULT_MANIFEST_PATH = Path(__file__).resolve().parent / "canonical_workloads.json"


def load_canonical_workload_tier_ids(
    manifest_path: str | Path = DEFAULT_MANIFEST_PATH,
) -> list[str]:
    """Return ordered, unique canonical workload tier IDs from canonical_workloads.json."""
    resolved = Path(manifest_path)
    data = load_json_strict(str(resolved))
    if not isinstance(data, dict):
        raise ValueError(f"Canonical workload manifest {str(resolved)!r} must be a JSON object")

    schema_version = data.get("schemaVersion")
    if not isinstance(schema_version, int) or isinstance(schema_version, bool):
        raise ValueError(
            f"Canonical workload manifest {str(resolved)!r} has invalid schemaVersion {schema_version!r}"
        )

    tiers = data.get("tiers")
    if not isinstance(tiers, list) or not tiers:
        raise ValueError(
            f"Canonical workload manifest {str(resolved)!r} must define a non-empty 'tiers' list"
        )

    tier_ids: list[str] = []
    seen: set[str] = set()
    for index, tier in enumerate(tiers):
        if not isinstance(tier, dict):
            raise ValueError(
                f"Canonical workload manifest {str(resolved)!r} tiers[{index}] must be a JSON object"
            )
        raw_id = tier.get("id")
        if not isinstance(raw_id, str) or not raw_id.strip():
            raise ValueError(
                f"Canonical workload manifest {str(resolved)!r} tiers[{index}] is missing a non-empty string 'id'"
            )
        tier_id = raw_id.strip()
        if tier_id in seen:
            raise ValueError(
                f"Canonical workload manifest {str(resolved)!r} contains duplicate tier id {tier_id!r}"
            )
        seen.add(tier_id)
        tier_ids.append(tier_id)

    return tier_ids


def build_workload_list(
    *,
    manifest_path: str | Path = DEFAULT_MANIFEST_PATH,
    extra: Sequence[str] = (),
    append: Sequence[str] = (),
) -> list[str]:
    """Return canonical tier IDs with optional prepended (extra) and appended entries."""
    result: list[str] = []
    seen: set[str] = set()

    def _add(raw_value: str, label: str) -> None:
        value = raw_value.strip()
        if not value:
            raise ValueError(f"{label} value must be a non-empty string")
        if value not in seen:
            seen.add(value)
            result.append(value)

    for value in extra:
        _add(value, "--extra")
    for tier_id in load_canonical_workload_tier_ids(manifest_path):
        _add(tier_id, "tier")
    for value in append:
        _add(value, "--append")

    return result


def format_compact_json_array(values: Sequence[str]) -> str:
    """Format a sequence of strings as a compact JSON array for GitHub Actions fromJson."""
    return json.dumps(list(values), separators=(",", ":"), ensure_ascii=True)


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Emit canonical workload tier IDs as a compact JSON array for GitHub Actions.",
    )
    parser.add_argument(
        "--manifest",
        default=str(DEFAULT_MANIFEST_PATH),
        help="Path to canonical_workloads.json (default: tools/ci/canonical_workloads.json).",
    )
    parser.add_argument(
        "--extra",
        action="append",
        default=[],
        help="Value to prepend before canonical tier IDs (repeatable, e.g. --extra all --extra local).",
    )
    parser.add_argument(
        "--append",
        action="append",
        default=[],
        help="Value to append after canonical tier IDs (repeatable, e.g. --append none).",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        values = build_workload_list(
            manifest_path=args.manifest,
            extra=args.extra,
            append=args.append,
        )
    except (OSError, ValueError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    print(format_compact_json_array(values))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
