#!/usr/bin/env python3
"""Parse structured JSON benchmark reports, compare against a versioned baseline,
and publish:
- GitHub Actions `::warning` annotations for soft threshold regressions
- GitHub Actions `::error` annotations for hard threshold regressions, missing
  baseline benchmark cases, or malformed JSON reports
- Markdown summary table to `$GITHUB_STEP_SUMMARY`
- Optional refreshed baseline JSON file via `--write-baseline`

Uses only the Python standard library and works with `permissions: contents: read`.
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import glob
import hashlib
import json
import math
import os
import re
import sys
from typing import Any, Sequence

_CI_DIR = os.path.dirname(os.path.abspath(__file__))
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)
from kotlin_lexing_helpers import strip_kotlin_comments as _strip_kotlin_comments
from perfetto_trace_catalog import (
    ALL_VIEWPORT_RENDERER_TRACE_METRICS,
    CORE_VIEWPORT_RENDERER_TRACE_METRICS,
    REQUIRED_VIEWPORT_RENDERER_TRACE_METRICS,
    SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS,
)
from strict_json import (
    HEX_COMMIT_SHA_RE as _HEX_SHA_RE,
    RUN_ID_RE as _RUN_ID_RE,
    is_valid_commit_sha,
    is_valid_run_id,
    load_json_strict,
    parse_refresh_workflow_defaults,
    validate_threshold_workflow_alignment,
)

GIT_COMMIT_SHA_RE = re.compile(r"^[0-9a-f]{40}$")
_SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")

DEFAULT_SOFT_THRESHOLD_PCT = 25.0
DEFAULT_HARD_THRESHOLD_PCT = 100.0
DEFAULT_P95_SOFT_THRESHOLD_PCT = 50.0
DEFAULT_P95_HARD_THRESHOLD_PCT = 150.0
DEFAULT_MIN_DELTA_ABS = 0.05
DEFAULT_MIN_DELTA_REL_CAP = 0.15
MAX_UNCAPPED_NOISE_FLOOR_REL_CAP = 1.0
DEFAULT_MIN_SAMPLES = 15
MIN_ENTRY_MIN_SAMPLES = 5
DEFAULT_MAX_P95_TO_MEDIAN_RATIO = 4.0
DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS = 14.0
DEFAULT_MIN_DELTA_ABS_BY_UNIT: dict[str, float] = {
    "ms": 0.05,
    "us": 0.5,
    "us/pass": 2.0,
    "us/frame": 0.5,
    "us/upload": 0.05,
    "bytes": 0.0,
    "MiB": 0.25,
    "ratio": 0.05,
    "percent": 0.5,
}
SCHEMA_VERSION = 1
EXECUTION_MODE_HEADLESS_JVM_PROTOCOL = "headless-jvm-protocol"
EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING = "android-device-frame-timing"
CANONICAL_WORKLOADS_REL_PATH = "tools/ci/canonical_workloads.json"
CANONICAL_WORKLOADS_SCHEMA_VERSION = 1
_CANONICAL_WORKLOADS_PATH = os.path.join(_CI_DIR, "canonical_workloads.json")
_MACROBENCHMARK_TIER_PATTERNS: tuple[tuple[str, str], ...] = (
    ("sparsebaseline", "sparse-baseline"),
    ("densepbr", "dense-pbr"),
    ("crowdedavatars", "crowded-avatars"),
    ("teleportchurn", "teleport-churn"),
    ("heavycombined", "heavy-combined"),
    ("regioncrossing", "region-crossing"),
)


def load_canonical_workloads(path: str | os.PathLike[str] | None = None) -> dict[str, Any]:
    manifest_path = _CANONICAL_WORKLOADS_PATH if path is None else os.fspath(path)
    data = load_json_strict(manifest_path)
    if (
        not isinstance(data, dict)
        or isinstance(data.get("schemaVersion"), bool)
        or data.get("schemaVersion") != CANONICAL_WORKLOADS_SCHEMA_VERSION
    ):
        raise ValueError(
            f"Invalid canonical workloads manifest {manifest_path!r}: "
            f"expected schemaVersion={CANONICAL_WORKLOADS_SCHEMA_VERSION}"
        )
    tiers = data.get("tiers")
    if not isinstance(tiers, list) or not tiers:
        raise ValueError(
            f"Canonical workloads manifest {manifest_path!r} must define a non-empty 'tiers' list"
        )
    for tier in tiers:
        if not isinstance(tier, dict) or not isinstance(tier.get("id"), str) or not tier["id"].strip():
            raise ValueError(
                f"Canonical workloads manifest {manifest_path!r} contains a tier missing a valid 'id'"
            )
    return data


def compute_canonical_tier_fingerprints(manifest: dict[str, Any] | None = None) -> dict[str, str]:
    data = load_canonical_workloads() if manifest is None else manifest
    fingerprints: dict[str, str] = {}
    for tier in data["tiers"]:
        canonical = json.dumps(tier, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
        fingerprints[tier["id"]] = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
    return fingerprints


def compute_canonical_manifest_sha256(manifest: dict[str, Any] | None = None) -> str:
    data = load_canonical_workloads() if manifest is None else manifest
    canonical = json.dumps(data, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def build_canonical_workload_contract(
    manifest_path: str | os.PathLike[str] | None = None,
) -> dict[str, Any]:
    manifest = load_canonical_workloads(manifest_path)
    return {
        "manifest": CANONICAL_WORKLOADS_REL_PATH,
        "schemaVersion": manifest["schemaVersion"],
        "manifestSha256": compute_canonical_manifest_sha256(manifest),
        "tierFingerprints": compute_canonical_tier_fingerprints(manifest),
    }


def validate_workload_contract(
    contract: Any,
    *,
    manifest_path: str | os.PathLike[str] | None = None,
    allow_pending_calibration: bool = False,
    required_tiers: Sequence[str] | None = None,
    warnings: list[dict[str, str]] | None = None,
    source: str = "<baseline>",
    strict_pending_calibration: bool = False,
    max_pending_calibration_age_days: float | None = None,
    now_utc: datetime | None = None,
) -> dict[str, Any]:
    if not isinstance(contract, dict):
        raise ValueError(f"Baseline file {source!r} is missing a valid 'workloadContract' JSON object")
    manifest = load_canonical_workloads(manifest_path)
    expected_manifest_sha = compute_canonical_manifest_sha256(manifest)
    all_expected_fingerprints = compute_canonical_tier_fingerprints(manifest)
    if required_tiers is None:
        expected_fingerprints = all_expected_fingerprints
    else:
        expected_fingerprints = {}
        for tier_id in required_tiers:
            if tier_id not in all_expected_fingerprints:
                raise ValueError(
                    f"Unknown required canonical workload tier {tier_id!r} for baseline file {source!r}"
                )
            expected_fingerprints[tier_id] = all_expected_fingerprints[tier_id]

    if contract.get("manifest") != CANONICAL_WORKLOADS_REL_PATH:
        raise ValueError(
            f"Baseline file {source!r} workloadContract.manifest must be "
            f"{CANONICAL_WORKLOADS_REL_PATH!r} (got {contract.get('manifest')!r})"
        )
    contract_version = contract.get("schemaVersion")
    if (
        isinstance(contract_version, bool)
        or not isinstance(contract_version, int)
        or contract_version != manifest["schemaVersion"]
    ):
        raise ValueError(
            f"Baseline file {source!r} workloadContract.schemaVersion must be "
            f"{manifest['schemaVersion']} (got {contract_version!r})"
        )

    manifest_sha = contract.get("manifestSha256")
    if not is_valid_sha256_hex(manifest_sha):
        raise ValueError(
            f"Baseline file {source!r} workloadContract.manifestSha256 must be a 64-character "
            f"lowercase hexadecimal SHA-256 digest (got {manifest_sha!r})"
        )

    tier_fingerprints = contract.get("tierFingerprints")
    if not isinstance(tier_fingerprints, dict):
        raise ValueError(
            f"Baseline file {source!r} workloadContract.tierFingerprints must be a JSON object"
        )
    has_pending = "pendingCalibration" in contract
    if has_pending:
        if not tier_fingerprints or not set(tier_fingerprints.keys()).issubset(set(expected_fingerprints.keys())):
            raise ValueError(
                f"Baseline file {source!r} workloadContract.tierFingerprints keys "
                f"{sorted(tier_fingerprints.keys())} must be a non-empty subset of canonical tiers "
                f"{sorted(expected_fingerprints.keys())} while pendingCalibration is active"
            )
    elif set(tier_fingerprints.keys()) != set(expected_fingerprints.keys()):
        raise ValueError(
            f"Baseline file {source!r} workloadContract.tierFingerprints keys "
            f"{sorted(tier_fingerprints.keys())} do not match canonical tiers "
            f"{sorted(expected_fingerprints.keys())}"
        )
    for tier_id, digest in tier_fingerprints.items():
        if not is_valid_sha256_hex(digest):
            raise ValueError(
                f"Baseline file {source!r} workloadContract.tierFingerprints[{tier_id!r}] must be a "
                f"64-character lowercase hexadecimal SHA-256 digest (got {digest!r})"
            )

    if has_pending:
        if not allow_pending_calibration:
            raise ValueError(
                f"Baseline file {source!r} workloadContract must not contain 'pendingCalibration'; "
                "recalibrate and regenerate the candidate baseline against tools/ci/canonical_workloads.json"
            )
        pending = contract["pendingCalibration"]
        if not isinstance(pending, dict):
            raise ValueError(
                f"Baseline file {source!r} workloadContract.pendingCalibration must be a JSON object"
            )
        target_manifest_sha = pending.get("targetManifestSha256")
        if not is_valid_sha256_hex(target_manifest_sha):
            raise ValueError(
                f"Baseline file {source!r} workloadContract.pendingCalibration.targetManifestSha256 "
                f"must be a 64-character lowercase hexadecimal SHA-256 digest (got {target_manifest_sha!r})"
            )
        if target_manifest_sha != expected_manifest_sha:
            raise ValueError(
                f"Baseline file {source!r} workloadContract.pendingCalibration.targetManifestSha256 "
                f"({target_manifest_sha}) is stale; does not match "
                f"tools/ci/canonical_workloads.json ({expected_manifest_sha})"
            )
        if "targetTierFingerprints" in pending:
            target_tier_fps = pending["targetTierFingerprints"]
            if not isinstance(target_tier_fps, dict):
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration.targetTierFingerprints "
                    "must be a JSON object"
                )
            if required_tiers is None and set(target_tier_fps.keys()) != set(expected_fingerprints.keys()):
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration.targetTierFingerprints keys "
                    f"{sorted(target_tier_fps.keys())} do not match canonical tiers "
                    f"{sorted(expected_fingerprints.keys())}"
                )
            for tier_id, expected_digest in expected_fingerprints.items():
                target_digest = target_tier_fps.get(tier_id)
                if not is_valid_sha256_hex(target_digest):
                    raise ValueError(
                        f"Baseline file {source!r} workloadContract.pendingCalibration."
                        f"targetTierFingerprints[{tier_id!r}] must be a 64-character lowercase "
                        f"hexadecimal SHA-256 digest (got {target_digest!r})"
                    )
                if target_digest != expected_digest:
                    raise ValueError(
                        f"Baseline file {source!r} workloadContract.pendingCalibration."
                        f"targetTierFingerprints[{tier_id!r}] ({target_digest}) is stale; "
                        f"expected {expected_digest}"
                    )
        effective_strict_pending = strict_pending_calibration or (
            max_pending_calibration_age_days is not None
        )
        if effective_strict_pending:
            max_age_days = (
                float(max_pending_calibration_age_days)
                if max_pending_calibration_age_days is not None
                else DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS
            )
            if (
                isinstance(max_pending_calibration_age_days, bool)
                or not math.isfinite(max_age_days)
                or max_age_days < 0.0
            ):
                raise ValueError(
                    "max_pending_calibration_age_days must be a non-negative finite number "
                    f"(got {max_pending_calibration_age_days!r})"
                )
            current_time = (
                datetime.now(timezone.utc)
                if now_utc is None
                else (
                    now_utc.astimezone(timezone.utc)
                    if now_utc.tzinfo is not None
                    else now_utc.replace(tzinfo=timezone.utc)
                )
            )
            created_raw = pending.get("createdAtUtc")
            created_ts = _parse_utc_timestamp(created_raw)
            if created_ts is None:
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration.createdAtUtc "
                    f"({created_raw!r}) must be a valid ISO-8601 UTC timestamp"
                )
            expires_raw = pending.get("expiresAtUtc")
            expires_ts = _parse_utc_timestamp(expires_raw)
            if expires_ts is None:
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration.expiresAtUtc "
                    f"({expires_raw!r}) must be a valid ISO-8601 UTC timestamp"
                )
            if expires_ts <= created_ts:
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration.expiresAtUtc "
                    f"({expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}) must be after "
                    f"createdAtUtc ({created_ts.strftime('%Y-%m-%dT%H:%M:%SZ')})"
                )
            window_days = (expires_ts - created_ts).total_seconds() / 86400.0
            if window_days > max_age_days:
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration window "
                    f"({window_days:.1f} days from {created_ts.strftime('%Y-%m-%dT%H:%M:%SZ')} to "
                    f"{expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}) exceeds {max_age_days:.1f}-day limit"
                )
            if current_time > expires_ts:
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration expired at "
                    f"{expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')} "
                    f"(current UTC: {current_time.strftime('%Y-%m-%dT%H:%M:%SZ')})"
                )
            age_days = (current_time - created_ts).total_seconds() / 86400.0
            if age_days > max_age_days:
                raise ValueError(
                    f"Baseline file {source!r} workloadContract.pendingCalibration is stale "
                    f"({age_days:.1f} days old since {created_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}, "
                    f"exceeds {max_age_days:.1f}-day limit)"
                )
        if warnings is not None:
            reason = str(pending.get("reason") or "").strip()
            reason_suffix = f" ({reason})" if reason else ""
            warnings.append({
                "key": f"{os.path.basename(source)}::workloadContract",
                "message": (
                    f"Baseline file {source!r} carries active workloadContract.pendingCalibration"
                    f"{reason_suffix}; recalibrate and promote against tools/ci/canonical_workloads.json."
                ),
            })
        return contract

    if manifest_sha != expected_manifest_sha:
        raise ValueError(
            f"Baseline file {source!r} workloadContract.manifestSha256 ({manifest_sha}) does not match "
            f"tools/ci/canonical_workloads.json ({expected_manifest_sha})"
        )
    if tier_fingerprints != expected_fingerprints:
        mismatched = [
            tier_id
            for tier_id, expected_digest in expected_fingerprints.items()
            if tier_fingerprints.get(tier_id) != expected_digest
        ]
        raise ValueError(
            f"Baseline file {source!r} workloadContract.tierFingerprints does not match "
            f"tools/ci/canonical_workloads.json for tier(s): {', '.join(mismatched)}"
        )
    return contract


def _covers_canonical_workload_tiers(
    records: dict[str, dict[str, Any]],
    existing_baseline: dict[str, Any] | None = None,
    *,
    manifest_path: str | os.PathLike[str] | None = None,
) -> bool:
    manifest = load_canonical_workloads(manifest_path)
    canonical_tier_ids = {tier["id"] for tier in manifest["tiers"]}
    for rec in records.values():
        if not isinstance(rec, dict):
            continue
        suite_name = str(rec.get("suite") or "").strip()
        if suite_name in canonical_tier_ids:
            return True
        tier_id = str(rec.get("tierId") or rec.get("workloadTier") or "").strip()
        if tier_id in canonical_tier_ids:
            return True
        inferred = _infer_macrobenchmark_tier_id(str(rec.get("metric") or ""))
        if inferred in canonical_tier_ids:
            return True
    if isinstance(existing_baseline, dict) and isinstance(existing_baseline.get("workloadContract"), dict):
        return True
    return False


def _load_canonical_manifest_version() -> int:
    try:
        with open(_CANONICAL_WORKLOADS_PATH, encoding="utf-8") as fh:
            data = json.load(fh)
        version = data.get("schemaVersion")
        if isinstance(version, int) and not isinstance(version, bool) and version >= 1:
            return version
    except (OSError, json.JSONDecodeError, AttributeError):
        pass
    return SCHEMA_VERSION


def _infer_macrobenchmark_tier_id(test_name: str) -> str | None:
    lowered = str(test_name or "").lower()
    for token, tier_id in _MACROBENCHMARK_TIER_PATTERNS:
        if token in lowered:
            return tier_id
    return None

STATUS_OK = "OK"
STATUS_IMPROVED = "IMPROVED"
STATUS_NEW = "NEW"
STATUS_WARN = "WARN"
STATUS_FAIL = "FAIL"
STATUS_MISSING = "MISSING"

REGRESSION_FAILURE_KINDS = ("regression", "p95_regression", "p05_regression")

_STATUS_SEVERITY = {
    STATUS_OK: 0,
    STATUS_IMPROVED: 0,
    STATUS_NEW: 1,
    STATUS_WARN: 2,
    STATUS_FAIL: 3,
    STATUS_MISSING: 4,
}

OPENSIM_WORKLOAD_METRICS: tuple[tuple[str, str, str], ...] = (
    ("loginDurationMs", "ms", "lower_is_better"),
    ("streamSettleDurationMs", "ms", "lower_is_better"),
    ("primGeometryBuildMs", "ms", "lower_is_better"),
    ("textureDecodeTotalMs", "ms", "lower_is_better"),
    ("meshDecodeTotalMs", "ms", "lower_is_better"),
    ("sculptDecodeTotalMs", "ms", "lower_is_better"),
    ("materialDecodeTotalMs", "ms", "lower_is_better"),
    ("teleportAvgDurationMs", "ms", "lower_is_better"),
    ("borderCrossingAvgDurationMs", "ms", "lower_is_better"),
    ("bomBakeDurationMs", "ms", "lower_is_better"),
    ("heapDeltaMb", "MiB", "lower_is_better"),
)

OPENSIM_WORKLOAD_METRICS_BY_PROFILE: dict[str, frozenset[str]] = {
    "sparse-baseline": frozenset({
        "loginDurationMs",
        "streamSettleDurationMs",
        "primGeometryBuildMs",
        "textureDecodeTotalMs",
        "heapDeltaMb",
    }),
    "dense-pbr": frozenset({
        "loginDurationMs",
        "streamSettleDurationMs",
        "primGeometryBuildMs",
        "textureDecodeTotalMs",
        "meshDecodeTotalMs",
        "sculptDecodeTotalMs",
        "materialDecodeTotalMs",
        "heapDeltaMb",
    }),
    "crowded-avatars": frozenset({
        "loginDurationMs",
        "streamSettleDurationMs",
        "primGeometryBuildMs",
        "textureDecodeTotalMs",
        "meshDecodeTotalMs",
        "bomBakeDurationMs",
        "heapDeltaMb",
    }),
    "teleport-churn": frozenset({
        "loginDurationMs",
        "streamSettleDurationMs",
        "primGeometryBuildMs",
        "textureDecodeTotalMs",
        "meshDecodeTotalMs",
        "teleportAvgDurationMs",
        "heapDeltaMb",
    }),
    "heavy-combined": frozenset({
        "loginDurationMs",
        "streamSettleDurationMs",
        "primGeometryBuildMs",
        "textureDecodeTotalMs",
        "meshDecodeTotalMs",
        "sculptDecodeTotalMs",
        "materialDecodeTotalMs",
        "bomBakeDurationMs",
        "heapDeltaMb",
    }),
    "region-crossing": frozenset({
        "loginDurationMs",
        "streamSettleDurationMs",
        "primGeometryBuildMs",
        "textureDecodeTotalMs",
        "meshDecodeTotalMs",
        "borderCrossingAvgDurationMs",
        "heapDeltaMb",
    }),
}

_OPENSIM_METRIC_COUNT_GUARDS: dict[str, str] = {
    "meshDecodeTotalMs": "meshesRequested",
    "sculptDecodeTotalMs": "sculptsRequested",
    "materialDecodeTotalMs": "materialsRequested",
    "teleportAvgDurationMs": "teleportCount",
    "borderCrossingAvgDurationMs": "borderCrossingCount",
    "bomBakeDurationMs": "bomWearablesBakedCount",
}


def _is_ci_environment() -> bool:
    return (
        os.environ.get("CI", "").strip().lower() in ("1", "true", "yes")
        or os.environ.get("GITHUB_ACTIONS", "").strip().lower() == "true"
    )


ALLOWED_PROVENANCE_REFS = frozenset({"main", "refs/heads/main"})


def is_valid_main_branch_ref(value: Any) -> bool:
    return isinstance(value, str) and value.strip() in ALLOWED_PROVENANCE_REFS


def is_valid_sha256_hex(value: Any) -> bool:
    return isinstance(value, str) and bool(_SHA256_HEX_RE.fullmatch(value.strip()))


def compute_benchmarks_digest(benchmarks: dict[str, Any]) -> str:
    """Return a deterministic SHA-256 hex digest of a baseline's benchmarks mapping."""
    canonical = json.dumps(benchmarks, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def _default_env_commit() -> dict[str, str]:
    sha = os.environ.get("GITHUB_SHA", "").strip()
    ref = os.environ.get("GITHUB_REF_NAME", "").strip()
    if sha:
        return {
            "sha": sha,
            "ref": ref or "unknown",
            "timestampUtc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        }
    return {"sha": "unknown", "ref": "unknown", "timestampUtc": ""}


def _merge_unit_floors(raw: Any) -> dict[str, float]:
    merged = dict(DEFAULT_MIN_DELTA_ABS_BY_UNIT)
    if isinstance(raw, dict):
        for unit, val in raw.items():
            if isinstance(unit, str) and isinstance(val, (int, float)) and not isinstance(val, bool) and math.isfinite(float(val)):
                merged[unit] = max(0.0, float(val))
    return merged


def resolve_noise_floor(
    base_value: float,
    unit: str,
    *,
    metric_override: float | None = None,
    default_min_abs: float = DEFAULT_MIN_DELTA_ABS,
    min_delta_abs_by_unit: dict[str, float] | None = None,
    min_delta_rel_cap: float = DEFAULT_MIN_DELTA_REL_CAP,
    allow_uncapped: bool = False,
) -> float:
    """Resolve the effective absolute noise floor for a metric.

    Uses a per-metric ``minDeltaAbs`` override if provided, or otherwise a
    unit-aware floor from ``minDeltaAbsByUnit`` (falling back to
    ``default_min_abs``). For non-zero ``base_value`` when
    ``min_delta_rel_cap > 0`` and ``allow_uncapped`` is ``False``, the floor is
    capped by ``abs(base_value) * min_delta_rel_cap`` so stale overrides or
    unit defaults never blind regression gates. Zero-median metrics, baselines
    with ``minDeltaRelCap == 0``, and explicit ``allowUncappedNoiseFloor``
    opt-out entries retain their uncapped absolute floor.
    """
    if metric_override is not None:
        base_floor = max(0.0, float(metric_override))
    else:
        unit_map = min_delta_abs_by_unit if min_delta_abs_by_unit is not None else DEFAULT_MIN_DELTA_ABS_BY_UNIT
        base_floor = max(0.0, float(unit_map.get(unit, default_min_abs)))
    if base_value != 0.0:
        if not allow_uncapped and min_delta_rel_cap > 0.0:
            return min(base_floor, abs(base_value) * min_delta_rel_cap)
        if allow_uncapped and MAX_UNCAPPED_NOISE_FLOOR_REL_CAP > 0.0:
            return min(base_floor, abs(base_value) * MAX_UNCAPPED_NOISE_FLOOR_REL_CAP)
    return base_floor


def _raw_delta_pct(actual: float, baseline: float) -> float:
    if baseline != 0.0:
        return ((actual - baseline) / abs(baseline)) * 100.0
    if actual == 0.0:
        return 0.0
    return 100.0 if actual > 0.0 else -100.0


def _merge_status(current: str, candidate: str) -> str:
    if _STATUS_SEVERITY.get(candidate, 0) > _STATUS_SEVERITY.get(current, 0):
        return candidate
    return current


def _is_opensim_workload_report(payload: Any) -> bool:
    return (
        isinstance(payload, dict)
        and isinstance(payload.get("profile"), str)
        and bool(payload["profile"].strip())
        and any(metric in payload for metric, _, _ in OPENSIM_WORKLOAD_METRICS)
    )


_OPENSIM_BASE_METRICS: frozenset[str] = frozenset({
    "loginDurationMs",
    "streamSettleDurationMs",
    "primGeometryBuildMs",
    "textureDecodeTotalMs",
    "heapDeltaMb",
})


def _expected_opensim_metrics_for_canonical_tier(tier: dict[str, Any]) -> frozenset[str]:
    expected = set(_OPENSIM_BASE_METRICS)
    if int(tier.get("meshCount") or 0) > 0:
        expected.add("meshDecodeTotalMs")
    if int(tier.get("sculptCount") or 0) > 0:
        expected.add("sculptDecodeTotalMs")
    if int(tier.get("pbrMaterialCount") or 0) > 0:
        expected.add("materialDecodeTotalMs")
    if (
        tier.get("bomAppearanceMode") == "wearable_baked_visual_params"
        or int(tier.get("bomWearableCount") or 0) > 0
    ):
        expected.add("bomBakeDurationMs")
    if tier.get("transitionMode") == "border-crossing":
        expected.add("borderCrossingAvgDurationMs")
    elif int(tier.get("regionCount") or 1) >= 2:
        expected.add("teleportAvgDurationMs")
    return frozenset(expected)


def _canonical_opensim_metrics_by_profile(
    manifest_path: str | os.PathLike[str] | None = None,
) -> dict[str, frozenset[str]]:
    manifest = load_canonical_workloads(manifest_path)
    return {
        tier["id"]: _expected_opensim_metrics_for_canonical_tier(tier)
        for tier in manifest["tiers"]
    }


def _extract_opensim_workload_samples(
    payload: dict[str, Any],
) -> list[tuple[str, str, str, str, float, dict[str, Any] | None]]:
    profile = str(payload.get("profile") or "").strip()
    if not profile:
        raise ValueError("OpenSim workload report missing non-empty 'profile' field")
    commit = payload.get("commit") if isinstance(payload.get("commit"), dict) else None
    canonical_required_metrics = _canonical_opensim_metrics_by_profile().get(profile)
    allowed_metrics = (
        canonical_required_metrics
        if canonical_required_metrics is not None
        else OPENSIM_WORKLOAD_METRICS_BY_PROFILE.get(profile)
    )
    samples: list[tuple[str, str, str, str, float, dict[str, Any] | None]] = []
    for metric_name, unit, direction in OPENSIM_WORKLOAD_METRICS:
        if allowed_metrics is not None and metric_name not in allowed_metrics:
            continue
        count_field = _OPENSIM_METRIC_COUNT_GUARDS.get(metric_name)
        if count_field is not None and count_field in payload:
            count_val = payload[count_field]
            if isinstance(count_val, (int, float)) and not isinstance(count_val, bool) and count_val <= 0:
                if canonical_required_metrics is not None and metric_name in canonical_required_metrics:
                    raise ValueError(
                        f"OpenSim workload report {profile}::{metric_name} is required by "
                        f"{CANONICAL_WORKLOADS_REL_PATH} but {count_field}={count_val!r} (expected > 0)"
                    )
                continue
        if metric_name not in payload:
            continue
        raw_val = payload[metric_name]
        if raw_val is None:
            continue
        if not isinstance(raw_val, (int, float)) or isinstance(raw_val, bool) or not math.isfinite(float(raw_val)):
            raise ValueError(f"OpenSim workload report {profile}::{metric_name} has invalid numeric value {raw_val!r}")
        samples.append((profile, metric_name, unit, direction, float(raw_val), commit))
    return samples


def _aggregate_opensim_workload_samples(
    grouped: dict[str, dict[str, Any]],
) -> list[dict[str, Any]]:
    cases: list[dict[str, Any]] = []
    for key in sorted(grouped.keys()):
        bucket = grouped[key]
        values: list[float] = bucket["values"]
        commit = bucket["commit"] or _default_env_commit()
        case_payload: dict[str, Any] = {
            "suite": bucket["suite"],
            "metric": bucket["metric"],
            "unit": bucket["unit"],
            "direction": bucket["direction"],
            "sampleCount": len(values),
            "median": _percentile(values, 50.0),
            "p05": _percentile(values, 5.0),
            "p95": _percentile(values, 95.0),
            "min": min(values),
            "max": max(values),
            "manifestVersion": bucket.get("manifestVersion", _load_canonical_manifest_version()),
            "tierId": bucket.get("tierId") or bucket["suite"],
            "executionMode": bucket.get("executionMode") or EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
        }
        cases.append(
            _normalize_case(
                case_payload,
                fallback_suite=bucket["suite"],
                fallback_commit=commit,
            )
        )
    return cases


def escape_annotation_value(value: str) -> str:
    return (
        value.replace("%", "%25")
        .replace("\r", "%0D")
        .replace("\n", "%0A")
    )


def escape_annotation_property(value: str) -> str:
    return (
        escape_annotation_value(value)
        .replace(":", "%3A")
        .replace(",", "%2C")
    )


def discover_json_files(results_paths: Any) -> list[str]:
    if isinstance(results_paths, (str, os.PathLike)):
        entries = [os.fspath(results_paths)]
    else:
        entries = [os.fspath(p) for p in (results_paths or []) if p]

    seen: dict[str, str] = {}
    for entry in entries:
        candidates: list[str] = []
        if os.path.isdir(entry):
            candidates = glob.glob(os.path.join(entry, "**", "*.json"), recursive=True)
        elif os.path.isfile(entry):
            candidates = [entry]
        else:
            for match in glob.glob(entry, recursive=True):
                if os.path.isdir(match):
                    candidates.extend(glob.glob(os.path.join(match, "**", "*.json"), recursive=True))
                elif os.path.isfile(match):
                    candidates.append(match)

        for path in candidates:
            if not os.path.isfile(path):
                continue
            key = os.path.abspath(path)
            if key not in seen:
                seen[key] = os.path.normpath(path)

    return sorted(seen.values())


def _normalize_case(raw: Any, fallback_suite: str = "", fallback_commit: dict[str, Any] | None = None) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raise ValueError("Benchmark case entry must be a JSON object")

    suite = str(raw.get("suite") or fallback_suite or "").strip()
    metric = str(raw.get("metric") or "").strip()
    unit = str(raw.get("unit") or "").strip()
    direction = str(raw.get("direction") or "lower_is_better").strip()
    if not suite:
        raise ValueError("Benchmark case missing required 'suite' field")
    if not metric:
        raise ValueError(f"Benchmark case in suite {suite!r} missing required 'metric' field")
    if not unit:
        raise ValueError(f"Benchmark case {suite}::{metric} missing required 'unit' field")
    if direction not in ("lower_is_better", "higher_is_better"):
        raise ValueError(f"Benchmark case {suite}::{metric} has invalid direction {direction!r}")

    sample_count = raw.get("sampleCount")
    if not isinstance(sample_count, int) or isinstance(sample_count, bool) or sample_count < 1:
        raise ValueError(f"Benchmark case {suite}::{metric} has invalid sampleCount {sample_count!r}")

    median = raw.get("median")
    p05_raw = raw.get("p05")
    p95 = raw.get("p95")
    if not isinstance(median, (int, float)) or isinstance(median, bool) or not math.isfinite(float(median)):
        raise ValueError(f"Benchmark case {suite}::{metric} has invalid median {median!r}")
    p05: float | None = None
    if p05_raw is not None:
        if not isinstance(p05_raw, (int, float)) or isinstance(p05_raw, bool) or not math.isfinite(float(p05_raw)):
            raise ValueError(f"Benchmark case {suite}::{metric} has invalid p05 {p05_raw!r}")
        p05 = float(p05_raw)
    if not isinstance(p95, (int, float)) or isinstance(p95, bool) or not math.isfinite(float(p95)):
        raise ValueError(f"Benchmark case {suite}::{metric} has invalid p95 {p95!r}")

    commit = raw.get("commit") if isinstance(raw.get("commit"), dict) else (fallback_commit or {})
    normalized: dict[str, Any] = {
        "key": f"{suite}::{metric}",
        "suite": suite,
        "metric": metric,
        "unit": unit,
        "direction": direction,
        "sampleCount": int(sample_count),
        "median": float(median),
        "p95": float(p95),
        "min": float(raw["min"]) if isinstance(raw.get("min"), (int, float)) and not isinstance(raw.get("min"), bool) else float(median),
        "max": float(raw["max"]) if isinstance(raw.get("max"), (int, float)) and not isinstance(raw.get("max"), bool) else float(p95),
        "commit": {
            "sha": str(commit.get("sha") or "unknown"),
            "ref": str(commit.get("ref") or "unknown"),
            "timestampUtc": str(commit.get("timestampUtc") or ""),
        },
    }
    if p05 is not None:
        normalized["p05"] = p05
    if isinstance(raw.get("manifestVersion"), int) and not isinstance(raw.get("manifestVersion"), bool):
        normalized["manifestVersion"] = int(raw["manifestVersion"])
    if isinstance(raw.get("tierId"), str) and raw["tierId"].strip():
        normalized["tierId"] = raw["tierId"].strip()
    if isinstance(raw.get("executionMode"), str) and raw["executionMode"].strip():
        normalized["executionMode"] = raw["executionMode"].strip()
    return normalized


MACROBENCHMARK_TIMING_METRICS = (
    "timeToInitialDisplayMs",
    "timeToFullDisplayMs",
    "timeToFirst3DFrameMs",
    "sceneRez90Ms",
    "sceneRez100Ms",
)
SCENE_REZ_REQUIRED_METRICS = (
    "timeToFirst3DFrameMs",
    "sceneRez90Ms",
    "sceneRez100Ms",
)
SCENE_REZ_REQUIRED_WARM_CASE_TOKENS = (
    "WarmLogin",
    "WarmReturnTeleport",
)
# Derived from tools/ci/perfetto_trace_catalog.json via perfetto_trace_catalog.py.
# Candidate-only validation until measured emulator/physical runs supply all trace metrics.
# Never derive committed measurements from CPU timing percentiles. Enable --fail-on-new
# on the comparison workflows only after provenance-verified candidate baselines land.
MACROBENCHMARK_SAMPLED_METRICS = (
    "frameDurationCpuMs",
    "frameOverrunMs",
    *ALL_VIEWPORT_RENDERER_TRACE_METRICS,
)
MACROBENCHMARK_PERCENTILES = ("P50", "P95", "P99")


def _is_viewport_renderer_trace_metric(metric: str) -> bool:
    parts = str(metric or "").split(".")
    return any(part in ALL_VIEWPORT_RENDERER_TRACE_METRICS for part in parts)


def _finite_float(value: Any, context: str) -> float:
    if not isinstance(value, (int, float)) or isinstance(value, bool) or not math.isfinite(float(value)):
        raise ValueError(f"{context} has invalid numeric value {value!r}")
    return float(value)


def _percentile(values: list[float], pct: float) -> float:
    ordered = sorted(values)
    if len(ordered) == 1:
        return ordered[0]
    rank = (pct / 100.0) * (len(ordered) - 1)
    low = math.floor(rank)
    high = math.ceil(rank)
    if low == high:
        return ordered[low]
    weight = rank - low
    return ordered[low] + (ordered[high] - ordered[low]) * weight


def _flatten_numeric_runs(raw_runs: Any) -> list[float]:
    values: list[float] = []
    if not isinstance(raw_runs, list):
        return values
    for item in raw_runs:
        if isinstance(item, list):
            for sub in item:
                if isinstance(sub, (int, float)) and not isinstance(sub, bool) and math.isfinite(float(sub)):
                    values.append(float(sub))
        elif isinstance(item, (int, float)) and not isinstance(item, bool) and math.isfinite(float(item)):
            values.append(float(item))
    return values


def _finite_number_or_none(value: Any) -> float | None:
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        numeric = float(value)
        if math.isfinite(numeric):
            return numeric
    return None


def _detect_numeric_macrobenchmark_cpu_fallback(bench: Any) -> bool | None:
    """Detect CPU-only fallback from numeric macrobenchmark timing flags.

    Inspects `frameTimingCpuFallback` (`maximum`, `median`, or `runs` > 0.0) and
    `frameTimingGpuBacked` (`minimum`, `median`, or `runs` < 0.5) across both
    `metrics` and `sampledMetrics`. Returns:
      - `True` if any valid numeric flag indicates CPU-only fallback.
      - `False` if at least one valid numeric flag is present and none indicate fallback.
      - `None` if neither numeric flag contains valid numeric values.
    """
    if not isinstance(bench, dict):
        return None

    containers = [
        container
        for container in (bench.get("metrics"), bench.get("sampledMetrics"))
        if isinstance(container, dict)
    ]

    cpu_fallback_signal: bool | None = None
    gpu_backed_fallback_signal: bool | None = None

    for container in containers:
        raw_fallback = container.get("frameTimingCpuFallback")
        if isinstance(raw_fallback, dict):
            values = _flatten_numeric_runs(raw_fallback.get("runs"))
            for field in ("maximum", "median"):
                val = _finite_number_or_none(raw_fallback.get(field))
                if val is not None:
                    values.append(val)
            if values:
                if any(v > 0.0 for v in values):
                    cpu_fallback_signal = True
                elif cpu_fallback_signal is None:
                    cpu_fallback_signal = False

        raw_gpu_backed = container.get("frameTimingGpuBacked")
        if isinstance(raw_gpu_backed, dict):
            values = _flatten_numeric_runs(raw_gpu_backed.get("runs"))
            for field in ("minimum", "median"):
                val = _finite_number_or_none(raw_gpu_backed.get(field))
                if val is not None:
                    values.append(val)
            if values:
                if any(v < 0.5 for v in values):
                    gpu_backed_fallback_signal = True
                elif gpu_backed_fallback_signal is None:
                    gpu_backed_fallback_signal = False

    if cpu_fallback_signal is True or gpu_backed_fallback_signal is True:
        return True
    if cpu_fallback_signal is False or gpu_backed_fallback_signal is False:
        return False
    return None


def is_macrobenchmark_cpu_fallback(bench: Any) -> bool:
    """Return True when a macrobenchmark entry indicates CPU-only fallback timing.

    Prefers numeric `frameTimingCpuFallback` / `frameTimingGpuBacked` metrics
    across `metrics` and `sampledMetrics`, and falls back to the legacy check
    for missing `frameOverrunMs` or a literal `cpu_only_fallback` marker when
    numeric flags are absent.
    """
    if not isinstance(bench, dict):
        return False
    numeric_fallback = _detect_numeric_macrobenchmark_cpu_fallback(bench)
    if numeric_fallback is not None:
        return numeric_fallback
    metrics = bench.get("metrics")
    sampled = bench.get("sampledMetrics")
    metrics_dict = metrics if isinstance(metrics, dict) else {}
    sampled_dict = sampled if isinstance(sampled, dict) else {}
    has_sf = "frameOverrunMs" in metrics_dict or "frameOverrunMs" in sampled_dict
    raw_str = json.dumps(bench, default=str)
    return "cpu_only_fallback" in raw_str.lower() or not has_sf


def _parse_macrobenchmark_payload(payload: dict[str, Any]) -> list[dict[str, Any]]:
    """Parse an AndroidX Macrobenchmark benchmarkData.json payload into normalized records."""
    raw_benchmarks = payload.get("benchmarks")
    if not isinstance(raw_benchmarks, list):
        raise ValueError("Macrobenchmark payload missing 'benchmarks' list")

    commit_meta = {
        "sha": os.environ.get("GITHUB_SHA", "unknown") or "unknown",
        "ref": os.environ.get("GITHUB_REF_NAME", "unknown") or "unknown",
        "timestampUtc": "",
    }
    manifest_version = _load_canonical_manifest_version()
    records: list[dict[str, Any]] = []

    for idx, entry in enumerate(raw_benchmarks):
        if not isinstance(entry, dict):
            raise ValueError(f"Macrobenchmark entry at index {idx} must be a JSON object")

        raw_class = str(entry.get("className") or "").strip()
        suite = raw_class.rsplit(".", 1)[-1] if raw_class else "Macrobenchmark"
        test_name = str(entry.get("name") or "").strip()
        if not test_name:
            raise ValueError(f"Macrobenchmark entry in {suite!r} missing required 'name' field")

        params = entry.get("params")
        if isinstance(params, dict) and params:
            param_suffix = ",".join(f"{k}={params[k]}" for k in sorted(params.keys()))
            if param_suffix not in test_name:
                test_name = f"{test_name}[{param_suffix}]"

        repeat_iterations = entry.get("repeatIterations")
        fallback_samples = (
            int(repeat_iterations)
            if isinstance(repeat_iterations, int) and not isinstance(repeat_iterations, bool) and repeat_iterations >= 1
            else 1
        )

        timing_mode: str | None = None
        metrics_map = entry.get("metrics")
        numeric_fallback = _detect_numeric_macrobenchmark_cpu_fallback(entry)
        timing_source: str | None = (
            ("cpu_only_fallback" if numeric_fallback else "surfaceflinger_frametimeline")
            if numeric_fallback is not None
            else None
        )
        if isinstance(metrics_map, dict):
            gpu_backed_raw = metrics_map.get("frameTimingGpuBacked")
            if isinstance(gpu_backed_raw, dict):
                gpu_runs = _flatten_numeric_runs(gpu_backed_raw.get("runs"))
                gpu_val = (
                    _finite_float(gpu_backed_raw["median"], f"{suite}::{test_name}.frameTimingGpuBacked.median")
                    if "median" in gpu_backed_raw
                    else (_percentile(gpu_runs, 50.0) if gpu_runs else None)
                )
                if gpu_val is not None:
                    timing_mode = (
                        "SurfaceFlinger FrameTimeline (GPU-backed)"
                        if gpu_val >= 0.5
                        else "CPU-only emulator fallback (Choreographer+RenderThread)"
                    )
            for metric_name in MACROBENCHMARK_TIMING_METRICS:
                raw_metric = metrics_map.get(metric_name)
                if raw_metric is None:
                    continue
                if not isinstance(raw_metric, dict):
                    raise ValueError(f"Macrobenchmark {suite}::{test_name}.{metric_name} must be a JSON object")
                runs = _flatten_numeric_runs(raw_metric.get("runs"))
                median = (
                    _finite_float(raw_metric["median"], f"{suite}::{test_name}.{metric_name}.median")
                    if "median" in raw_metric
                    else (_percentile(runs, 50.0) if runs else _finite_float(None, f"{suite}::{test_name}.{metric_name}.median"))
                )
                min_val = (
                    _finite_float(raw_metric["minimum"], f"{suite}::{test_name}.{metric_name}.minimum")
                    if "minimum" in raw_metric
                    else (min(runs) if runs else median)
                )
                max_val = (
                    _finite_float(raw_metric["maximum"], f"{suite}::{test_name}.{metric_name}.maximum")
                    if "maximum" in raw_metric
                    else (max(runs) if runs else median)
                )
                p95_val = _percentile(runs, 95.0) if runs else max_val
                sample_count = len(runs) if runs else fallback_samples
                full_metric = f"{test_name}.{metric_name}"
                tier_id = _infer_macrobenchmark_tier_id(test_name)
                timing_record: dict[str, Any] = {
                    "key": f"{suite}::{full_metric}",
                    "suite": suite,
                    "metric": full_metric,
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": sample_count,
                    "median": median,
                    "p95": p95_val,
                    "min": min_val,
                    "max": max_val,
                    "commit": dict(commit_meta),
                    "manifestVersion": manifest_version,
                    "executionMode": EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING,
                }
                if tier_id is not None:
                    timing_record["tierId"] = tier_id
                records.append(timing_record)

        sampled_map = entry.get("sampledMetrics")
        if isinstance(sampled_map, dict):
            for metric_name in MACROBENCHMARK_SAMPLED_METRICS:
                raw_metric = sampled_map.get(metric_name)
                if raw_metric is None:
                    continue
                if not isinstance(raw_metric, dict):
                    raise ValueError(f"Macrobenchmark {suite}::{test_name}.{metric_name} must be a JSON object")
                runs = _flatten_numeric_runs(raw_metric.get("runs"))
                sample_count = len(runs) if runs else fallback_samples
                p50_val = (
                    _finite_float(raw_metric["P50"], f"{suite}::{test_name}.{metric_name}.P50")
                    if "P50" in raw_metric
                    else None
                )
                p95_val = (
                    _finite_float(raw_metric["P95"], f"{suite}::{test_name}.{metric_name}.P95")
                    if "P95" in raw_metric
                    else None
                )
                min_val = min(runs) if runs else (p50_val if p50_val is not None else 0.0)
                max_val = max(runs) if runs else (p95_val if p95_val is not None else min_val)

                for pct_key in MACROBENCHMARK_PERCENTILES:
                    if pct_key not in raw_metric:
                        continue
                    pct_val = _finite_float(
                        raw_metric[pct_key],
                        f"{suite}::{test_name}.{metric_name}.{pct_key}",
                    )
                    full_metric = f"{test_name}.{metric_name}.{pct_key}"
                    tier_id = _infer_macrobenchmark_tier_id(test_name)
                    record: dict[str, Any] = {
                        "key": f"{suite}::{full_metric}",
                        "suite": suite,
                        "metric": full_metric,
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": sample_count,
                        "median": pct_val,
                        "p95": p95_val if (pct_key == "P50" and p95_val is not None) else pct_val,
                        "min": min_val,
                        "max": max_val,
                        "commit": dict(commit_meta),
                        "manifestVersion": manifest_version,
                        "executionMode": EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING,
                    }
                    if tier_id is not None:
                        record["tierId"] = tier_id
                    if timing_mode is not None:
                        record["timingMode"] = timing_mode
                    if timing_source is not None:
                        record["timingSource"] = timing_source
                    records.append(record)

    if not records:
        raise ValueError("Macrobenchmark JSON contained no supported startup or frame-timing metrics")
    return records


def parse_benchmark_reports(results_paths: Any) -> tuple[dict[str, dict[str, Any]], list[dict[str, str]], int]:
    """Parse JSON benchmark reports and return (records_by_key, parse_errors, file_count)."""
    json_files = discover_json_files(results_paths)
    records: dict[str, dict[str, Any]] = {}
    opensim_grouped: dict[str, dict[str, Any]] = {}
    parse_errors: list[dict[str, str]] = []

    for path in json_files:
        try:
            with open(path, encoding="utf-8") as fh:
                payload = json.load(fh)
        except (OSError, json.JSONDecodeError) as exc:
            parse_errors.append({
                "file": path,
                "message": f"Failed to parse benchmark JSON: {exc}",
            })
            continue

        try:
            extracted: list[dict[str, Any]] = []
            is_opensim = False
            if isinstance(payload, list):
                for item in payload:
                    extracted.append(_normalize_case(item))
            elif isinstance(payload, dict) and isinstance(payload.get("cases"), list):
                fallback_suite = str(payload.get("suite") or "").strip()
                fallback_commit = payload.get("commit") if isinstance(payload.get("commit"), dict) else None
                for item in payload["cases"]:
                    extracted.append(_normalize_case(item, fallback_suite=fallback_suite, fallback_commit=fallback_commit))
            elif isinstance(payload, dict) and isinstance(payload.get("benchmarks"), list):
                extracted.extend(_parse_macrobenchmark_payload(payload))
            elif isinstance(payload, dict) and "metric" in payload:
                extracted.append(_normalize_case(payload))
            elif _is_opensim_workload_report(payload):
                is_opensim = True
                raw_manifest_ver = payload.get("manifestVersion")
                report_manifest_ver = (
                    int(raw_manifest_ver)
                    if isinstance(raw_manifest_ver, int) and not isinstance(raw_manifest_ver, bool) and raw_manifest_ver >= 1
                    else _load_canonical_manifest_version()
                )
                report_tier_id = str(payload.get("tierId") or payload.get("profile") or "").strip()
                report_exec_mode = str(payload.get("executionMode") or EXECUTION_MODE_HEADLESS_JVM_PROTOCOL).strip()
                for profile, metric_name, unit, direction, val, commit in _extract_opensim_workload_samples(payload):
                    key = f"{profile}::{metric_name}"
                    bucket = opensim_grouped.get(key)
                    if bucket is None:
                        opensim_grouped[key] = {
                            "suite": profile,
                            "metric": metric_name,
                            "unit": unit,
                            "direction": direction,
                            "values": [val],
                            "commit": commit,
                            "manifestVersion": report_manifest_ver,
                            "tierId": report_tier_id or profile,
                            "executionMode": report_exec_mode or EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
                        }
                    else:
                        bucket["values"].append(val)
                        if commit and not bucket["commit"]:
                            bucket["commit"] = commit
            else:
                raise ValueError(
                    "Unsupported benchmark JSON structure (expected envelope with 'cases', "
                    "AndroidX Macrobenchmark 'benchmarks' list, list, single record, or OpenSim workload report)"
                )

            if not is_opensim:
                for rec in extracted:
                    records[rec["key"]] = rec
        except ValueError as exc:
            parse_errors.append({
                "file": path,
                "message": str(exc),
            })

    for rec in _aggregate_opensim_workload_samples(opensim_grouped):
        records[rec["key"]] = rec

    return records, parse_errors, len(json_files)


_BENCHMARK_REPORTER_RECORD_RE = re.compile(r"\bBenchmarkReporter\.record\w*\s*\(")
_BENCHMARK_BLACKHOLE_RE = re.compile(r"\bBenchmarkBlackhole\b")
_CPP_SUITE_NAME_RE = re.compile(r'\bkSuiteName\b[^=;\n]*=\s*"((?:\\.|[^"\\])*)"')
_CPP_BLACKHOLE_RE = re.compile(r"\blinkpoint::bench::Blackhole\b")
_CPP_WRITE_REPORT_RE = re.compile(r"\bwrite_suite_report_json\s*\(")
_CPP_SUMMARIZE_NANOS_RE = re.compile(r"(?:linkpoint::bench::)?\bsummarize_nanos\s*\(")
_NAMED_STRING_ARG_RE = re.compile(r'^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*"((?:\\.|[^"\\])*)"$')
_PLAIN_STRING_LITERAL_RE = re.compile(r'^"((?:\\.|[^"\\])*)"$')
_KOTLIN_FUN_DECL_RE = re.compile(
    r"\bfun\s+(?:<[^>{}()=]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_]*\.)?(?:`([^`]+)`|([A-Za-z_][A-Za-z0-9_]*))\s*\("
)
_KOTLIN_CALL_RE = re.compile(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*(?:<[^>{}()=]+>\s*)?[({]")
_KOTLIN_TEST_ANNOTATION_RE = re.compile(r"@(?:[A-Za-z_][A-Za-z0-9_.]*\.)?Test\b")
_KOTLIN_TOP_LEVEL_BOUNDARY_RE = re.compile(
    r"^\s*(?:@|fun\b|private\b|internal\b|public\b|protected\b|override\b|suspend\b|"
    r"inline\b|open\b|final\b|val\b|var\b|const\b|class\b|object\b|companion\b|"
    r"interface\b|data\b|enum\b|sealed\b|\})"
)


def _split_top_level_args(args_str: str) -> list[str]:
    """Split a Kotlin argument list on top-level commas, respecting quotes and nested brackets."""
    parts: list[str] = []
    cur: list[str] = []
    depth = 0
    in_string = False
    escaped = False
    for ch in args_str:
        if in_string:
            cur.append(ch)
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
            continue
        if ch == '"':
            in_string = True
            cur.append(ch)
        elif ch in "([{":
            depth += 1
            cur.append(ch)
        elif ch in ")]}":
            depth = max(0, depth - 1)
            cur.append(ch)
        elif ch == "," and depth == 0:
            part = "".join(cur).strip()
            if part:
                parts.append(part)
            cur = []
        else:
            cur.append(ch)
    tail = "".join(cur).strip()
    if tail:
        parts.append(tail)
    return parts


def _unescape_static_kotlin_string(raw_inner: str) -> str | None:
    """Return literal string value if it contains no unescaped Kotlin $ interpolation."""
    i = 0
    n = len(raw_inner)
    chars: list[str] = []
    while i < n:
        ch = raw_inner[i]
        if ch == "\\":
            if i + 1 >= n:
                return None
            nxt = raw_inner[i + 1]
            chars.append(nxt)
            i += 2
        elif ch == "$":
            return None
        else:
            chars.append(ch)
            i += 1
    value = "".join(chars).strip()
    return value if value else None


def extract_static_benchmark_metrics(source: str, default_suite: str) -> list[tuple[str, str]]:
    """Extract statically resolvable `(suite, metric)` pairs from `BenchmarkReporter.record*()` calls.

    Dynamic or string-interpolated metric names (containing `$` or non-literal expressions) are
    skipped so only exact literal metric keys are returned.
    """
    cleaned = _strip_kotlin_comments(source)
    seen: set[tuple[str, str]] = set()
    results: list[tuple[str, str]] = []

    for match in _BENCHMARK_REPORTER_RECORD_RE.finditer(cleaned):
        start = match.end()
        depth = 1
        i = start
        n = len(cleaned)
        in_string = False
        escaped = False
        while i < n and depth > 0:
            ch = cleaned[i]
            if in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
            else:
                if ch == '"':
                    in_string = True
                elif ch == "(":
                    depth += 1
                elif ch == ")":
                    depth -= 1
            i += 1
        if depth != 0:
            continue

        args = _split_top_level_args(cleaned[start : i - 1])
        suite_val = default_suite
        metric_val: str | None = None
        has_named_metric = False
        for arg in args:
            named_match = _NAMED_STRING_ARG_RE.match(arg)
            if named_match:
                arg_name, raw_val = named_match.group(1), named_match.group(2)
                if arg_name == "suite":
                    resolved_suite = _unescape_static_kotlin_string(raw_val)
                    if resolved_suite:
                        suite_val = resolved_suite
                elif arg_name == "metric":
                    has_named_metric = True
                    metric_val = _unescape_static_kotlin_string(raw_val)
            elif re.match(r"^metric\s*=", arg):
                has_named_metric = True

        if not has_named_metric and len(args) >= 2:
            if not re.match(r"^[A-Za-z_][A-Za-z0-9_]*\s*=", args[0]):
                first_lit = _PLAIN_STRING_LITERAL_RE.match(args[0])
                if first_lit:
                    resolved_suite = _unescape_static_kotlin_string(first_lit.group(1))
                    if resolved_suite:
                        suite_val = resolved_suite
            if not re.match(r"^[A-Za-z_][A-Za-z0-9_]*\s*=", args[1]):
                second_lit = _PLAIN_STRING_LITERAL_RE.match(args[1])
                if second_lit:
                    metric_val = _unescape_static_kotlin_string(second_lit.group(1))

        if metric_val:
            pair = (suite_val, metric_val)
            if pair not in seen:
                seen.add(pair)
                results.append(pair)

    return results


def discover_jvm_benchmark_suites(repo_root: str) -> dict[str, str]:
    """Discover all `*/src/benchmarkTest/kotlin/**/*BenchmarkTest.kt` suites under repo_root.

    Returns a sorted mapping of `{suite_name: relative_posix_path}`.
    """
    root = os.path.abspath(repo_root)
    pattern = os.path.join(root, "*", "src", "benchmarkTest", "kotlin", "**", "*BenchmarkTest.kt")
    matches = sorted(glob.glob(pattern, recursive=True))
    suites: dict[str, str] = {}
    for path in matches:
        if not os.path.isfile(path):
            continue
        rel = os.path.relpath(path, root).replace(os.sep, "/")
        suite_name = os.path.splitext(os.path.basename(path))[0]
        suites[suite_name] = rel
    return suites


def _strip_cpp_comments(source: str) -> str:
    """Strip C/C++ // line comments and /* ... */ block comments while preserving string/char literals."""
    out: list[str] = []
    i = 0
    n = len(source)
    in_string = False
    in_char = False
    escaped = False
    in_block_comment = False
    while i < n:
        if in_block_comment:
            if source[i : i + 2] == "*/":
                in_block_comment = False
                i += 2
            else:
                if source[i] == "\n":
                    out.append("\n")
                i += 1
            continue
        if in_string:
            ch = source[i]
            out.append(ch)
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
            i += 1
            continue
        if in_char:
            ch = source[i]
            out.append(ch)
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == "'":
                in_char = False
            i += 1
            continue
        if source[i : i + 2] == "//":
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            continue
        if source[i : i + 2] == "/*":
            in_block_comment = True
            i += 2
            continue
        # Handle C++ raw string literals: R"delim(...)delim"
        if source[i : i + 2] == 'R"' and (i == 0 or not (source[i - 1].isalnum() or source[i - 1] == "_")):
            paren_idx = source.find("(", i + 2)
            if paren_idx != -1:
                delim = source[i + 2 : paren_idx]
                if len(delim) <= 16 and not any(c in " ()\\\t\r\n" for c in delim):
                    close_seq = f"){delim}\""
                    end_idx = source.find(close_seq, paren_idx + 1)
                    if end_idx != -1:
                        out.append(source[i : end_idx + len(close_seq)])
                        i = end_idx + len(close_seq)
                        continue
        ch = source[i]
        if ch == '"':
            in_string = True
        elif ch == "'":
            in_char = True
        out.append(ch)
        i += 1
    return "".join(out)


def _unescape_static_cpp_string(raw_inner: str) -> str | None:
    """Return unescaped C++ string literal contents, or None if empty."""
    i = 0
    n = len(raw_inner)
    chars: list[str] = []
    while i < n:
        ch = raw_inner[i]
        if ch == "\\":
            if i + 1 >= n:
                return None
            chars.append(raw_inner[i + 1])
            i += 2
        else:
            chars.append(ch)
            i += 1
    value = "".join(chars).strip()
    return value if value else None


def _parse_cpp_suite_name(cleaned_cpp: str) -> str | None:
    """Parse `kSuiteName` string literal from comment-stripped C++ source."""
    match = _CPP_SUITE_NAME_RE.search(cleaned_cpp)
    if not match:
        return None
    return _unescape_static_cpp_string(match.group(1))


def discover_native_benchmark_suites(repo_root: str) -> dict[str, str]:
    """Discover all `*/src/test/cpp/*_benchmark.cpp` native suites under repo_root.

    Parses `kSuiteName` from comment-stripped C++ source (falling back to the file
    stem if `kSuiteName` is absent so broken suites are still surfaced for validation).
    Returns a sorted mapping of `{suite_name: relative_posix_path}`.
    """
    root = os.path.abspath(repo_root)
    pattern = os.path.join(root, "*", "src", "test", "cpp", "*_benchmark.cpp")
    matches = sorted(glob.glob(pattern))
    suites: dict[str, str] = {}
    for path in matches:
        if not os.path.isfile(path):
            continue
        rel = os.path.relpath(path, root).replace(os.sep, "/")
        fallback_name = os.path.splitext(os.path.basename(path))[0]
        suite_name = fallback_name
        try:
            with open(path, encoding="utf-8") as fh:
                cleaned = _strip_cpp_comments(fh.read())
            parsed = _parse_cpp_suite_name(cleaned)
            if parsed:
                suite_name = parsed
        except OSError:
            pass
        suites[suite_name] = rel
    return dict(sorted(suites.items()))


def extract_static_native_benchmark_metrics(source: str, default_suite: str) -> list[tuple[str, str]]:
    """Extract statically resolvable `(suite, metric)` pairs from C++ `summarize_nanos()` calls."""
    cleaned = _strip_cpp_comments(source)
    seen: set[tuple[str, str]] = set()
    results: list[tuple[str, str]] = []

    for match in _CPP_SUMMARIZE_NANOS_RE.finditer(cleaned):
        start = match.end()
        depth = 1
        i = start
        n = len(cleaned)
        in_string = False
        in_char = False
        escaped = False
        while i < n and depth > 0:
            ch = cleaned[i]
            if in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
            elif in_char:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == "'":
                    in_char = False
            else:
                if ch == '"':
                    in_string = True
                elif ch == "'":
                    in_char = True
                elif ch == "(":
                    depth += 1
                elif ch == ")":
                    depth -= 1
            i += 1
        if depth != 0:
            continue

        args = _split_top_level_args(cleaned[start : i - 1])
        if len(args) < 2:
            continue

        suite_val = default_suite
        first_lit = _PLAIN_STRING_LITERAL_RE.match(args[0])
        if first_lit:
            resolved_suite = _unescape_static_cpp_string(first_lit.group(1))
            if resolved_suite:
                suite_val = resolved_suite

        metric_val: str | None = None
        second_lit = _PLAIN_STRING_LITERAL_RE.match(args[1])
        if second_lit:
            metric_val = _unescape_static_cpp_string(second_lit.group(1))

        if metric_val:
            pair = (suite_val, metric_val)
            if pair not in seen:
                seen.add(pair)
                results.append(pair)

    return results


def _mask_kotlin_strings(cleaned: str) -> str:
    """Replace Kotlin string and char literal contents with spaces while preserving length and newlines."""
    out: list[str] = []
    i = 0
    n = len(cleaned)
    while i < n:
        if cleaned[i : i + 3] == '"""':
            out.append("   ")
            i += 3
            while i < n:
                if cleaned[i : i + 3] == '"""':
                    out.append("   ")
                    i += 3
                    break
                out.append("\n" if cleaned[i] == "\n" else " ")
                i += 1
            continue
        ch = cleaned[i]
        if ch in ('"', "'"):
            quote = ch
            out.append(" ")
            i += 1
            escaped = False
            while i < n:
                c = cleaned[i]
                out.append("\n" if c == "\n" else " ")
                i += 1
                if escaped:
                    escaped = False
                elif c == "\\":
                    escaped = True
                elif c == quote:
                    break
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def _find_matching_delimiter(masked: str, open_idx: int, open_ch: str, close_ch: str) -> int:
    """Return index of matching closing delimiter in masked Kotlin source, or -1 if unmatched."""
    depth = 0
    n = len(masked)
    i = open_idx
    while i < n:
        ch = masked[i]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _has_test_annotation_before(masked: str, fun_start: int) -> bool:
    """Return True if a @Test annotation immediately precedes the function declaration at fun_start."""
    i = fun_start - 1
    paren_depth = 0
    bracket_depth = 0
    while i >= 0:
        ch = masked[i]
        if ch == ")":
            paren_depth += 1
        elif ch == "(":
            if paren_depth == 0:
                break
            paren_depth -= 1
        elif ch == "]":
            bracket_depth += 1
        elif ch == "[":
            if bracket_depth == 0:
                break
            bracket_depth -= 1
        elif paren_depth == 0 and bracket_depth == 0 and ch in "{};":
            break
        i -= 1
    prefix = masked[i + 1 : fun_start]
    return bool(_KOTLIN_TEST_ANNOTATION_RE.search(prefix))


def _extract_kotlin_functions(cleaned: str) -> tuple[list[tuple[str, str]], dict[str, list[str]]]:
    """Extract `@Test` function bodies and same-file helper bodies from comment-stripped Kotlin source."""
    masked = _mask_kotlin_strings(cleaned)
    n = len(masked)
    test_funcs: list[tuple[str, str]] = []
    helper_bodies: dict[str, list[str]] = {}

    for match in _KOTLIN_FUN_DECL_RE.finditer(masked):
        name = match.group(1) or match.group(2)
        if not name:
            continue
        is_test = _has_test_annotation_before(masked, match.start())
        lparen_idx = match.end() - 1
        rparen_idx = _find_matching_delimiter(masked, lparen_idx, "(", ")")
        if rparen_idx < 0:
            continue

        # Scan past optional return type / where-clause to '{' or '=' at depth 0.
        i = rparen_idx + 1
        angle_depth = 0
        paren_depth = 0
        bracket_depth = 0
        body_start = -1
        body_kind = ""
        while i < n:
            ch = masked[i]
            if ch == "<":
                angle_depth += 1
            elif ch == ">" and angle_depth > 0:
                angle_depth -= 1
            elif ch == "(":
                paren_depth += 1
            elif ch == ")" and paren_depth > 0:
                paren_depth -= 1
            elif ch == "[":
                bracket_depth += 1
            elif ch == "]" and bracket_depth > 0:
                bracket_depth -= 1
            elif angle_depth == 0 and paren_depth == 0 and bracket_depth == 0:
                if ch == "{":
                    body_start = i
                    body_kind = "block"
                    break
                if ch == "=":
                    body_start = i + 1
                    body_kind = "expr"
                    break
                if ch in "};":
                    break
            i += 1

        if body_start < 0:
            continue

        if body_kind == "block":
            body_end = _find_matching_delimiter(masked, body_start, "{", "}")
            if body_end < 0:
                continue
            body = cleaned[body_start : body_end + 1]
        else:
            # Expression body (e.g. `= runBlocking { ... }` or `= helper(...)`).
            pos = body_start
            b_depth = 0
            p_depth = 0
            k_depth = 0
            while pos < n:
                ch = masked[pos]
                if ch == "{":
                    b_depth += 1
                elif ch == "}":
                    if b_depth == 0:
                        break
                    b_depth -= 1
                elif ch == "(":
                    p_depth += 1
                elif ch == ")" and p_depth > 0:
                    p_depth -= 1
                elif ch == "[":
                    k_depth += 1
                elif ch == "]" and k_depth > 0:
                    k_depth -= 1
                elif ch == "\n" and b_depth == 0 and p_depth == 0 and k_depth == 0:
                    next_pos = pos + 1
                    while next_pos < n and masked[next_pos] in " \t\r\n":
                        next_pos += 1
                    if next_pos >= n:
                        pos = next_pos
                        break
                    line_end = masked.find("\n", next_pos)
                    next_line = masked[next_pos:] if line_end < 0 else masked[next_pos:line_end]
                    if _KOTLIN_TOP_LEVEL_BOUNDARY_RE.match(next_line):
                        break
                pos += 1
            body = cleaned[body_start:pos]

        if is_test:
            test_funcs.append((name, body))
        else:
            helper_bodies.setdefault(name, []).append(body)

    return test_funcs, helper_bodies


def _test_body_records_metrics(body: str, helper_bodies: dict[str, list[str]]) -> bool:
    """Return True if `body` or any transitively called same-file helper calls BenchmarkReporter.record*()."""
    queue: list[str] = [body]
    visited_helpers: set[str] = set()
    while queue:
        chunk = queue.pop()
        if _BENCHMARK_REPORTER_RECORD_RE.search(chunk):
            return True
        if not helper_bodies:
            continue
        masked_chunk = _mask_kotlin_strings(chunk)
        for call_match in _KOTLIN_CALL_RE.finditer(masked_chunk):
            callee = call_match.group(1)
            if callee in helper_bodies and callee not in visited_helpers:
                visited_helpers.add(callee)
                queue.extend(helper_bodies[callee])
    return False


def validate_benchmark_suite_sources(repo_root: str) -> list[dict[str, str]]:
    """Verify every discovered JVM (`*BenchmarkTest.kt`) and native C++ (`*_benchmark.cpp`) suite
    records structured metrics and consumes outputs via a Blackhole."""
    root = os.path.abspath(repo_root)
    errors: list[dict[str, str]] = []
    for suite_name, rel_path in discover_jvm_benchmark_suites(root).items():
        abs_path = os.path.join(root, rel_path)
        try:
            with open(abs_path, encoding="utf-8") as fh:
                content = fh.read()
        except OSError as exc:
            errors.append({"file": rel_path, "message": f"Unable to read benchmark suite '{suite_name}': {exc}"})
            continue
        cleaned = _strip_kotlin_comments(content)
        test_funcs, helper_bodies = _extract_kotlin_functions(cleaned)
        if not test_funcs:
            if not _BENCHMARK_REPORTER_RECORD_RE.search(cleaned):
                errors.append({
                    "file": rel_path,
                    "message": (
                        f"Benchmark suite '{suite_name}' does not record structured metrics via "
                        f"BenchmarkReporter.record*(); add BenchmarkReporter.recordNanos/recordSamples/recordValue"
                    ),
                })
            continue

        for test_name, body in test_funcs:
            if not _test_body_records_metrics(body, helper_bodies):
                errors.append({
                    "file": rel_path,
                    "message": (
                        f"Benchmark test '{suite_name}.{test_name}' does not record structured metrics via "
                        f"BenchmarkReporter.record*(); add BenchmarkReporter.recordNanos/recordSamples/recordValue"
                    ),
                })

        if not _BENCHMARK_BLACKHOLE_RE.search(cleaned):
            errors.append({
                "file": rel_path,
                "message": (
                    f"Benchmark suite '{suite_name}' does not use BenchmarkBlackhole to prevent "
                    f"JIT dead-code elimination; consume timed outputs with BenchmarkBlackhole"
                ),
            })

    for suite_name, rel_path in discover_native_benchmark_suites(root).items():
        abs_path = os.path.join(root, rel_path)
        try:
            with open(abs_path, encoding="utf-8") as fh:
                content = fh.read()
        except OSError as exc:
            errors.append({"file": rel_path, "message": f"Unable to read native benchmark suite '{suite_name}': {exc}"})
            continue
        cleaned = _strip_cpp_comments(content)
        if _parse_cpp_suite_name(cleaned) is None:
            errors.append({
                "file": rel_path,
                "message": (
                    f"Native benchmark suite '{suite_name}' does not define a string literal kSuiteName"
                ),
            })
        if not _CPP_BLACKHOLE_RE.search(cleaned):
            errors.append({
                "file": rel_path,
                "message": (
                    f"Native benchmark suite '{suite_name}' does not use linkpoint::bench::Blackhole to prevent "
                    f"compiler dead-code elimination; consume timed outputs with linkpoint::bench::Blackhole"
                ),
            })
        if not _CPP_WRITE_REPORT_RE.search(cleaned):
            errors.append({
                "file": rel_path,
                "message": (
                    f"Native benchmark suite '{suite_name}' does not emit JSON reports via "
                    f"write_suite_report_json()"
                ),
            })
    return errors


def validate_benchmark_suite_completeness(
    repo_root: str,
    *,
    reported_suites: set[str] | None = None,
    baseline_doc: dict[str, Any] | None = None,
    require_static_metrics: bool = False,
) -> list[dict[str, str]]:
    """Validate that all discovered JVM and native C++ benchmark suites emit metrics and reports."""
    jvm_suites = discover_jvm_benchmark_suites(repo_root)
    native_suites = discover_native_benchmark_suites(repo_root)
    suites = dict(sorted({**jvm_suites, **native_suites}.items()))
    errors = validate_benchmark_suite_sources(repo_root)

    if reported_suites is not None:
        for suite_name, rel_path in suites.items():
            if suite_name not in reported_suites:
                is_native = suite_name in native_suites
                runner_hint = (
                    "ensure its native host benchmark binary runs and emits write_suite_report_json JSON"
                    if is_native
                    else "ensure its module benchmarkTest task runs and emits BenchmarkReporter JSON"
                )
                errors.append({
                    "file": rel_path,
                    "message": (
                        f"Benchmark suite '{suite_name}' produced no JSON benchmark report "
                        f"({runner_hint})"
                    ),
                })

    if baseline_doc is not None:
        baseline_suites: set[str] = set()
        baseline_keys: set[str] = set()
        benchmarks = baseline_doc.get("benchmarks")
        if isinstance(benchmarks, dict):
            for key, entry in benchmarks.items():
                if isinstance(key, str) and key.strip():
                    baseline_keys.add(key.strip())
                if isinstance(entry, dict) and isinstance(entry.get("suite"), str) and entry["suite"].strip():
                    baseline_suites.add(entry["suite"].strip())
                    if isinstance(entry.get("metric"), str) and entry["metric"].strip():
                        baseline_keys.add(f"{entry['suite'].strip()}::{entry['metric'].strip()}")
                elif isinstance(key, str) and "::" in key:
                    baseline_suites.add(key.split("::", 1)[0].strip())
        root = os.path.abspath(repo_root)
        for suite_name, rel_path in suites.items():
            if suite_name not in baseline_suites:
                errors.append({
                    "file": rel_path,
                    "message": (
                        f"Benchmark suite '{suite_name}' has no entries in baseline JSON "
                        f"(refresh tools/ci/benchmark_baseline.json to track this suite)"
                    ),
                })
                continue
            if not require_static_metrics:
                continue
            abs_path = os.path.join(root, rel_path)
            try:
                with open(abs_path, encoding="utf-8") as fh:
                    content = fh.read()
            except OSError:
                continue
            extracted_metrics = (
                extract_static_native_benchmark_metrics(content, suite_name)
                if suite_name in native_suites
                else extract_static_benchmark_metrics(content, suite_name)
            )
            for metric_suite, metric_name in extracted_metrics:
                metric_key = f"{metric_suite}::{metric_name}"
                if metric_key not in baseline_keys:
                    errors.append({
                        "file": rel_path,
                        "message": (
                            f"Benchmark metric '{metric_key}' is missing from baseline JSON "
                            f"(refresh tools/ci/benchmark_baseline.json to track this metric)"
                        ),
                    })

    return errors


def _require_finite_number(value: Any, label: str, *, non_negative: bool = False) -> float:
    if not isinstance(value, (int, float)) or isinstance(value, bool) or not math.isfinite(float(value)):
        raise ValueError(f"{label} must be a finite number (got {value!r})")
    num = float(value)
    if non_negative and num < 0.0:
        raise ValueError(f"{label} must be non-negative (got {value!r})")
    return num


def validate_baseline_document(
    data: Any,
    source: str = "<baseline>",
    *,
    require_commit: bool = False,
    require_run_provenance: bool = False,
    require_max_spread: bool = False,
    require_renderer_trace_baselines: bool = False,
    require_scene_rez_baselines: bool = False,
    spread_warnings: list[dict[str, str]] | None = None,
    workload_contract_warnings: list[dict[str, str]] | None = None,
    allow_pending_workload_calibration: bool = True,
    manifest_path: str | os.PathLike[str] | None = None,
    strict_pending_calibration: bool = False,
    max_pending_calibration_age_days: float | None = None,
    now_utc: datetime | None = None,
) -> dict[str, Any]:
    """Strictly validate a benchmark baseline JSON document and return it."""
    if not isinstance(data, dict):
        raise ValueError(f"Baseline file {source!r} must be a JSON object")

    schema_version = data.get("schemaVersion")
    if not isinstance(schema_version, int) or isinstance(schema_version, bool) or schema_version != SCHEMA_VERSION:
        raise ValueError(
            f"Baseline file {source!r} has unsupported schemaVersion {schema_version!r} "
            f"(expected {SCHEMA_VERSION})"
        )

    if "workloadContract" in data:
        validate_workload_contract(
            data.get("workloadContract"),
            manifest_path=manifest_path,
            allow_pending_calibration=allow_pending_workload_calibration,
            warnings=workload_contract_warnings,
            source=source,
            strict_pending_calibration=strict_pending_calibration,
            max_pending_calibration_age_days=max_pending_calibration_age_days,
            now_utc=now_utc,
        )

    if require_run_provenance:
        require_commit = True

    if "commit" in data or require_commit:
        commit_info = data.get("commit")
        if not isinstance(commit_info, dict):
            raise ValueError(f"Baseline file {source!r} must contain a 'commit' JSON object")
        sha_val = commit_info.get("sha")
        if require_commit and not is_valid_commit_sha(sha_val):
            raise ValueError(
                f"Baseline file {source!r} commit.sha must be a 40-character hexadecimal Git commit SHA "
                f"(got {sha_val!r})"
            )
        if require_commit:
            ref_val = commit_info.get("ref")
            if not is_valid_main_branch_ref(ref_val):
                raise ValueError(
                    f"Baseline file {source!r} commit.ref must be a main-branch ref "
                    f"('main' or 'refs/heads/main') "
                    f"(got {ref_val!r}); run .github/workflows/benchmark-baseline-refresh.yml on main"
                )
        if "workflow" in commit_info or require_run_provenance:
            workflow_val = commit_info.get("workflow")
            if not isinstance(workflow_val, str) or not workflow_val.strip():
                raise ValueError(
                    f"Baseline file {source!r} commit.workflow must be a non-empty string "
                    f"(got {workflow_val!r})"
                )
        if "runId" in commit_info or require_run_provenance:
            run_id_val = commit_info.get("runId")
            if not is_valid_run_id(run_id_val):
                raise ValueError(
                    f"Baseline file {source!r} commit.runId must be a positive integer GitHub Actions run ID string "
                    f"(got {run_id_val!r})"
                )
        if "benchmarksSha256" in commit_info or require_run_provenance:
            digest_val = commit_info.get("benchmarksSha256")
            if not is_valid_sha256_hex(digest_val):
                raise ValueError(
                    f"Baseline file {source!r} commit.benchmarksSha256 must be a 64-character lowercase "
                    f"hexadecimal SHA-256 digest (got {digest_val!r})"
                )

    defaults = data.get("defaults")
    if not isinstance(defaults, dict):
        raise ValueError(f"Baseline file {source!r} must contain a 'defaults' JSON object")

    default_soft = _require_finite_number(
        defaults.get("softThresholdPct"),
        f"Baseline file {source!r} defaults.softThresholdPct",
        non_negative=True,
    )
    default_hard = _require_finite_number(
        defaults.get("hardThresholdPct"),
        f"Baseline file {source!r} defaults.hardThresholdPct",
        non_negative=True,
    )
    default_min_abs = _require_finite_number(
        defaults.get("minDeltaAbs"),
        f"Baseline file {source!r} defaults.minDeltaAbs",
        non_negative=True,
    )
    if default_soft > default_hard:
        raise ValueError(
            f"Baseline file {source!r} defaults.softThresholdPct ({default_soft}) "
            f"must be <= defaults.hardThresholdPct ({default_hard})"
        )

    default_p95_soft = DEFAULT_P95_SOFT_THRESHOLD_PCT
    if "p95SoftThresholdPct" in defaults:
        default_p95_soft = _require_finite_number(
            defaults["p95SoftThresholdPct"],
            f"Baseline file {source!r} defaults.p95SoftThresholdPct",
            non_negative=True,
        )
    default_p95_hard = DEFAULT_P95_HARD_THRESHOLD_PCT
    if "p95HardThresholdPct" in defaults:
        default_p95_hard = _require_finite_number(
            defaults["p95HardThresholdPct"],
            f"Baseline file {source!r} defaults.p95HardThresholdPct",
            non_negative=True,
        )
    if default_p95_soft > default_p95_hard:
        raise ValueError(
            f"Baseline file {source!r} defaults.p95SoftThresholdPct ({default_p95_soft}) "
            f"must be <= defaults.p95HardThresholdPct ({default_p95_hard})"
        )
    default_min_rel_cap = DEFAULT_MIN_DELTA_REL_CAP
    if "minDeltaRelCap" in defaults:
        default_min_rel_cap = _require_finite_number(
            defaults["minDeltaRelCap"],
            f"Baseline file {source!r} defaults.minDeltaRelCap",
            non_negative=True,
        )
    if "minDeltaAbsByUnit" in defaults:
        unit_floors_raw = defaults["minDeltaAbsByUnit"]
        if not isinstance(unit_floors_raw, dict):
            raise ValueError(
                f"Baseline file {source!r} defaults.minDeltaAbsByUnit must be a JSON object"
            )
        for unit_key, floor_val in unit_floors_raw.items():
            if not isinstance(unit_key, str) or not unit_key.strip():
                raise ValueError(
                    f"Baseline file {source!r} defaults.minDeltaAbsByUnit contains invalid unit key {unit_key!r}"
                )
            _require_finite_number(
                floor_val,
                f"Baseline file {source!r} defaults.minDeltaAbsByUnit[{unit_key!r}]",
                non_negative=True,
            )
    default_min_samples: int | None = None
    unit_floors = _merge_unit_floors(defaults.get("minDeltaAbsByUnit"))
    if "minSamples" in defaults:
        default_min_samples = defaults["minSamples"]
        if not isinstance(default_min_samples, int) or isinstance(default_min_samples, bool) or default_min_samples < 1:
            raise ValueError(
                f"Baseline file {source!r} defaults.minSamples has invalid value {default_min_samples!r} "
                "(expected positive integer)"
            )
    default_max_spread: float | None = None
    if "maxP95ToMedianRatio" in defaults:
        default_max_spread = _require_finite_number(
            defaults["maxP95ToMedianRatio"],
            f"Baseline file {source!r} defaults.maxP95ToMedianRatio",
            non_negative=True,
        )
        if default_max_spread <= 1.0:
            raise ValueError(
                f"Baseline file {source!r} defaults.maxP95ToMedianRatio ({default_max_spread}) "
                "must be > 1.0"
            )
    elif require_max_spread:
        raise ValueError(
            f"Baseline file {source!r} defaults must declare 'maxP95ToMedianRatio' (> 1.0)"
        )

    benchmarks = data.get("benchmarks")
    if not isinstance(benchmarks, dict) or not benchmarks:
        raise ValueError(
            f"Baseline file {source!r} must contain a non-empty 'benchmarks' mapping"
        )

    for key, entry in benchmarks.items():
        if not isinstance(key, str) or not key.strip():
            raise ValueError(f"Baseline file {source!r} contains an invalid benchmark key {key!r}")
        if not isinstance(entry, dict):
            raise ValueError(f"Baseline entry {key!r} in {source!r} must be a JSON object")

        suite = entry.get("suite")
        metric = entry.get("metric")
        unit = entry.get("unit")
        direction = entry.get("direction")

        if not isinstance(suite, str) or not suite.strip():
            raise ValueError(f"Baseline entry {key!r} missing required non-empty string 'suite'")
        if not isinstance(metric, str) or not metric.strip():
            raise ValueError(f"Baseline entry {key!r} missing required non-empty string 'metric'")
        expected_key = f"{suite.strip()}::{metric.strip()}"
        if key != expected_key:
            raise ValueError(
                f"Baseline entry key {key!r} does not match suite::metric ({expected_key!r})"
            )
        if not isinstance(unit, str) or not unit.strip():
            raise ValueError(f"Baseline entry {key!r} missing required non-empty string 'unit'")
        if unit not in unit_floors:
            raise ValueError(
                f"Baseline entry {key!r} uses unit {unit!r} which is absent from effective "
                f"minDeltaAbsByUnit ({', '.join(sorted(unit_floors))}); "
                f"add an explicit floor to defaults.minDeltaAbsByUnit or DEFAULT_MIN_DELTA_ABS_BY_UNIT."
            )
        if not isinstance(direction, str) or direction not in ("lower_is_better", "higher_is_better"):
            raise ValueError(
                f"Baseline entry {key!r} has invalid direction {direction!r} "
                "(expected 'lower_is_better' or 'higher_is_better')"
            )

        sample_count = entry.get("sampleCount")
        if not isinstance(sample_count, int) or isinstance(sample_count, bool) or sample_count < 1:
            raise ValueError(
                f"Baseline entry {key!r} has invalid sampleCount {sample_count!r} "
                "(expected positive integer)"
            )

        entry_median = _require_finite_number(entry.get("median"), f"Baseline entry {key!r} median")
        if "p05" in entry:
            _require_finite_number(entry.get("p05"), f"Baseline entry {key!r} p05")
        entry_p95 = _require_finite_number(entry.get("p95"), f"Baseline entry {key!r} p95")

        entry_soft = default_soft
        if "softThresholdPct" in entry:
            entry_soft = _require_finite_number(
                entry["softThresholdPct"],
                f"Baseline entry {key!r} softThresholdPct",
                non_negative=True,
            )
        entry_hard = default_hard
        if "hardThresholdPct" in entry:
            entry_hard = _require_finite_number(
                entry["hardThresholdPct"],
                f"Baseline entry {key!r} hardThresholdPct",
                non_negative=True,
            )
        entry_min_delta_abs: float | None = None
        if "minDeltaAbs" in entry:
            entry_min_delta_abs = _require_finite_number(
                entry["minDeltaAbs"],
                f"Baseline entry {key!r} minDeltaAbs",
                non_negative=True,
            )
        allow_uncapped = False
        if "allowUncappedNoiseFloor" in entry:
            raw_allow_uncapped = entry["allowUncappedNoiseFloor"]
            if not isinstance(raw_allow_uncapped, bool):
                raise ValueError(
                    f"Baseline entry {key!r} allowUncappedNoiseFloor must be a boolean "
                    f"(got {raw_allow_uncapped!r})"
                )
            allow_uncapped = raw_allow_uncapped
        if entry_soft > entry_hard:
            raise ValueError(
                f"Baseline entry {key!r} softThresholdPct ({entry_soft}) "
                f"must be <= hardThresholdPct ({entry_hard})"
            )

        if entry_median != 0.0 and not allow_uncapped:
            soft_abs = abs(entry_median) * (entry_soft / 100.0)
            if entry_min_delta_abs is not None and entry_min_delta_abs > 0.0 and entry_min_delta_abs >= soft_abs:
                raise ValueError(
                    f"Baseline entry {key!r} has blinding minDeltaAbs ({entry_min_delta_abs}) "
                    f">= soft threshold delta ({soft_abs:.6g}, {entry_soft:.1f}% of median {entry_median}); "
                    f"remove the stale override or set 'allowUncappedNoiseFloor': true."
                )
            effective_floor = resolve_noise_floor(
                entry_median,
                unit,
                metric_override=entry_min_delta_abs,
                default_min_abs=default_min_abs,
                min_delta_abs_by_unit=unit_floors,
                min_delta_rel_cap=default_min_rel_cap,
                allow_uncapped=False,
            )
            if effective_floor > 0.0 and effective_floor >= soft_abs:
                raise ValueError(
                    f"Baseline entry {key!r} has blinding effective noise floor ({effective_floor:.6g}) "
                    f">= soft threshold delta ({soft_abs:.6g}, {entry_soft:.1f}% of median {entry_median}); "
                    f"lower minDeltaRelCap/noise floor or set 'allowUncappedNoiseFloor': true."
                )
            unit_floor = unit_floors.get(unit, 0.0)
            if (
                "workloadContract" not in data
                and (require_max_spread or default_max_spread is not None)
                and entry_min_delta_abs is None
                and unit_floor > 0.0
                and abs(entry_median) < unit_floor
            ):
                raise ValueError(
                    f"Baseline entry {key!r} has median ({entry_median} {unit}) below "
                    f"minDeltaAbsByUnit[{unit!r}] ({unit_floor} {unit}); "
                    f"switch to a finer unit (e.g. 'us'), increase per-sample batching, "
                    f"or set 'allowUncappedNoiseFloor': true."
                )

        entry_p95_soft = default_p95_soft
        if "p95SoftThresholdPct" in entry:
            entry_p95_soft = _require_finite_number(
                entry["p95SoftThresholdPct"],
                f"Baseline entry {key!r} p95SoftThresholdPct",
                non_negative=True,
            )
        entry_p95_hard = default_p95_hard
        if "p95HardThresholdPct" in entry:
            entry_p95_hard = _require_finite_number(
                entry["p95HardThresholdPct"],
                f"Baseline entry {key!r} p95HardThresholdPct",
                non_negative=True,
            )
        if entry_p95_soft > entry_p95_hard:
            raise ValueError(
                f"Baseline entry {key!r} p95SoftThresholdPct ({entry_p95_soft}) "
                f"must be <= p95HardThresholdPct ({entry_p95_hard})"
            )
        effective_min_samples = default_min_samples
        if "minSamples" in entry:
            entry_min_samples = entry["minSamples"]
            if (
                not isinstance(entry_min_samples, int)
                or isinstance(entry_min_samples, bool)
                or entry_min_samples < MIN_ENTRY_MIN_SAMPLES
            ):
                raise ValueError(
                    f"Baseline entry {key!r} has invalid minSamples {entry_min_samples!r} "
                    f"(expected integer >= {MIN_ENTRY_MIN_SAMPLES})"
                )
            effective_min_samples = entry_min_samples
        if effective_min_samples is not None and sample_count < effective_min_samples:
            raise ValueError(
                f"Baseline entry {key!r} has sampleCount ({sample_count}) "
                f"< effective minSamples ({effective_min_samples})"
            )

        allow_bimodal_spread = False
        if "allowBimodalSpread" in entry:
            raw_allow_bimodal = entry["allowBimodalSpread"]
            if not isinstance(raw_allow_bimodal, bool):
                raise ValueError(
                    f"Baseline entry {key!r} allowBimodalSpread must be a boolean "
                    f"(got {raw_allow_bimodal!r})"
                )
            allow_bimodal_spread = raw_allow_bimodal

        effective_max_spread = default_max_spread
        if "maxP95ToMedianRatio" in entry:
            entry_max_spread = _require_finite_number(
                entry["maxP95ToMedianRatio"],
                f"Baseline entry {key!r} maxP95ToMedianRatio",
                non_negative=True,
            )
            if entry_max_spread <= 1.0:
                raise ValueError(
                    f"Baseline entry {key!r} maxP95ToMedianRatio ({entry_max_spread}) must be > 1.0"
                )
            effective_max_spread = entry_max_spread

        if (
            effective_max_spread is not None
            and not allow_bimodal_spread
            and entry_median > 0.0
            and entry_p95 > 0.0
        ):
            spread_ratio = entry_p95 / entry_median
            if spread_ratio > effective_max_spread:
                spread_msg = (
                    f"Baseline entry {key!r} has bimodal/noisy p95-to-median spread ratio "
                    f"({spread_ratio:.2f}x = {entry_p95:.6g} / {entry_median:.6g}) "
                    f"> maxP95ToMedianRatio ({effective_max_spread:.2f}x); "
                    f"split mixed paths, improve warmup/sampling, or set 'allowBimodalSpread': true."
                )
                if spread_warnings is not None:
                    spread_warnings.append({"key": key, "message": spread_msg})
                else:
                    raise ValueError(spread_msg)

    dense_prefetch_key = "AvatarPrefetchBenchmarkTest::dense_15k_prefetch_pass"
    sparse_prefetch_key = "AvatarPrefetchBenchmarkTest::sparse_prefetch_pass"
    if dense_prefetch_key in benchmarks and sparse_prefetch_key in benchmarks:
        dense_entry = benchmarks[dense_prefetch_key]
        sparse_entry = benchmarks[sparse_prefetch_key]
        if (
            float(dense_entry["median"]) == float(sparse_entry["median"])
            and float(dense_entry["p95"]) == float(sparse_entry["p95"])
        ):
            raise ValueError(
                f"Baseline file {source!r} has identical copied (median, p95) values for "
                f"{dense_prefetch_key!r} and {sparse_prefetch_key!r} "
                f"(median={dense_entry['median']}, p95={dense_entry['p95']}); "
                f"record distinct empirically measured distributions."
            )

    if require_renderer_trace_baselines:
        viewport_cases: set[tuple[str, str]] = set()
        for entry in benchmarks.values():
            suite_name = str(entry["suite"]).strip()
            metric_name = str(entry["metric"]).strip()
            parts = metric_name.split(".")
            if len(parts) >= 2 and parts[0].startswith("viewport"):
                viewport_cases.add((suite_name, parts[0]))
        if not viewport_cases:
            raise ValueError(
                f"Baseline file {source!r} contains no viewport benchmark cases to satisfy "
                "--require-renderer-trace-baselines"
            )
        missing_renderer_keys: list[str] = []
        for suite_name, case_name in sorted(viewport_cases):
            for trace_metric in CORE_VIEWPORT_RENDERER_TRACE_METRICS:
                for pct in MACROBENCHMARK_PERCENTILES:
                    expected_renderer_key = f"{suite_name}::{case_name}.{trace_metric}.{pct}"
                    if expected_renderer_key not in benchmarks:
                        missing_renderer_keys.append(expected_renderer_key)
        if missing_renderer_keys:
            preview = ", ".join(missing_renderer_keys[:10])
            suffix = (
                f" (and {len(missing_renderer_keys) - 10} more)"
                if len(missing_renderer_keys) > 10
                else ""
            )
            raise ValueError(
                f"Baseline file {source!r} is missing {len(missing_renderer_keys)} required "
                f"renderer trace baseline(s): {preview}{suffix}"
            )

    if require_scene_rez_baselines:
        scene_rez_cases: set[tuple[str, str]] = set()
        for entry in benchmarks.values():
            suite_name = str(entry["suite"]).strip()
            metric_name = str(entry["metric"]).strip()
            parts = metric_name.split(".")
            if suite_name == "SceneRezBenchmark" and len(parts) >= 2 and parts[0]:
                scene_rez_cases.add((suite_name, parts[0]))
        if not scene_rez_cases:
            raise ValueError(
                f"Baseline file {source!r} contains no SceneRezBenchmark cases to satisfy "
                "--require-scene-rez-baselines"
            )
        missing_warm_tokens = [
            token
            for token in SCENE_REZ_REQUIRED_WARM_CASE_TOKENS
            if not any(token in case_name for _, case_name in scene_rez_cases)
        ]
        if missing_warm_tokens:
            raise ValueError(
                f"Baseline file {source!r} is missing required warm SceneRezBenchmark case(s) "
                f"matching {', '.join(missing_warm_tokens)} to satisfy --require-scene-rez-baselines"
            )
        missing_scene_rez_keys: list[str] = []
        for suite_name, case_name in sorted(scene_rez_cases):
            for rez_metric in SCENE_REZ_REQUIRED_METRICS:
                expected_rez_key = f"{suite_name}::{case_name}.{rez_metric}"
                if expected_rez_key not in benchmarks:
                    missing_scene_rez_keys.append(expected_rez_key)
        if missing_scene_rez_keys:
            preview = ", ".join(missing_scene_rez_keys[:10])
            suffix = (
                f" (and {len(missing_scene_rez_keys) - 10} more)"
                if len(missing_scene_rez_keys) > 10
                else ""
            )
            raise ValueError(
                f"Baseline file {source!r} is missing {len(missing_scene_rez_keys)} required "
                f"SceneRezBenchmark baseline(s): {preview}{suffix}"
            )

    commit_info = data.get("commit")
    if isinstance(commit_info, dict) and (
        require_run_provenance or "benchmarksSha256" in commit_info
    ):
        expected_digest = str(commit_info.get("benchmarksSha256") or "").strip()
        actual_digest = compute_benchmarks_digest(benchmarks)
        if expected_digest != actual_digest:
            raise ValueError(
                f"Baseline file {source!r} commit.benchmarksSha256 ({expected_digest}) "
                f"does not match computed benchmarks digest ({actual_digest}); "
                f"regenerate via benchmark-baseline-refresh.yml instead of hand-patching entries."
            )

    return data


def validate_baseline_workflow_alignment(
    baseline_doc: dict[str, Any],
    workflow_path: str,
    *,
    baseline_source: str = "<baseline>",
) -> None:
    """Verify baseline defaults match a baseline-refresh workflow's input defaults and env fallbacks."""
    is_opensim_baseline = "opensim" in os.path.basename(baseline_source).lower()
    if is_opensim_baseline:
        job_names: tuple[str, ...] = ("refresh-opensim-baseline",)
        job_label = "jobs.refresh-opensim-baseline"
        required_mappings: tuple[tuple[str, str, str, type], ...] = (
            ("softThresholdPct", "opensim_soft_threshold_pct", "OPENSIM_SOFT_THRESHOLD_PCT", float),
            ("hardThresholdPct", "opensim_hard_threshold_pct", "OPENSIM_HARD_THRESHOLD_PCT", float),
            ("p95HardThresholdPct", "opensim_p95_hard_threshold_pct", "OPENSIM_P95_HARD_THRESHOLD_PCT", float),
        )
        optional_mappings: tuple[tuple[str, str, str, type], ...] = (
            ("minSamples", "opensim_samples", "OPENSIM_SAMPLES", int),
        )
    else:
        if os.path.basename(workflow_path) == "physical-device-lab.yml":
            job_names = ("report-macrobenchmark",)
            job_label = "jobs.report-macrobenchmark"
        else:
            job_names = ("refresh-baseline", "refresh-macrobenchmark-baseline")
            job_label = "jobs.refresh-baseline"
        required_mappings = (
            ("softThresholdPct", "soft_threshold_pct", "SOFT_THRESHOLD_PCT", float),
            ("hardThresholdPct", "hard_threshold_pct", "HARD_THRESHOLD_PCT", float),
            ("p95HardThresholdPct", "p95_hard_threshold_pct", "P95_HARD_THRESHOLD_PCT", float),
        )
        optional_mappings = (
            ("p95SoftThresholdPct", "p95_soft_threshold_pct", "P95_SOFT_THRESHOLD_PCT", float),
            ("minSamples", "min_samples", "MIN_SAMPLES", int),
        )

    validate_threshold_workflow_alignment(
        baseline_doc,
        workflow_path,
        baseline_source=baseline_source,
        job_id=job_names,
        expected_mappings=required_mappings,
        optional_mappings=optional_mappings,
        job_label=job_label,
    )

    if is_opensim_baseline:
        _validate_opensim_workload_workflow_parity(
            workflow_path,
            baseline_source=baseline_source,
        )
    elif os.path.basename(workflow_path) == "benchmark-baseline-refresh.yml":
        with open(os.path.abspath(workflow_path), encoding="utf-8") as fh:
            refresh_active = _strip_yaml_comment_lines(fh.read())
        if re.search(r"--warn-on-spread\b", refresh_active):
            raise ValueError(
                f"Benchmark refresh workflow {workflow_path!r} (checked against {baseline_source!r}) "
                f"must not pass --warn-on-spread; candidate spread violations must fail closed after reruns."
            )


def _strip_yaml_comment_lines(text: str) -> str:
    return "\n".join(
        line for line in text.splitlines() if not line.lstrip().startswith("#")
    )


def _extract_workflow_dispatch_choice_options(workflow_text: str, input_name: str) -> list[str]:
    """Extract YAML list items under workflow_dispatch.inputs.<input_name>.options."""
    options: list[str] = []
    in_workflow_dispatch = False
    in_inputs = False
    in_target_input = False
    in_options = False
    options_indent = -1

    for raw_line in workflow_text.splitlines():
        line = raw_line.rstrip("\r\n")
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(line) - len(line.lstrip(" "))

        if indent == 0:
            in_workflow_dispatch = False
            in_inputs = False
            in_target_input = False
            in_options = False
            continue

        if indent == 2:
            in_workflow_dispatch = stripped == "workflow_dispatch:"
            in_inputs = False
            in_target_input = False
            in_options = False
        elif in_workflow_dispatch and indent == 4:
            in_inputs = stripped == "inputs:"
            in_target_input = False
            in_options = False
        elif in_inputs and indent == 6 and stripped.endswith(":"):
            in_target_input = stripped[:-1].strip() == input_name
            in_options = False
        elif in_target_input and indent == 8:
            in_options = stripped == "options:"
            options_indent = indent
        elif in_options:
            if indent <= options_indent:
                in_options = False
            elif stripped.startswith("-"):
                item = stripped[1:].strip()
                if len(item) >= 2 and item[0] == item[-1] and item[0] in ("'", '"'):
                    item = item[1:-1]
                if item:
                    options.append(item)

    return options


def _validate_opensim_workload_workflow_parity(
    workflow_path: str,
    *,
    baseline_source: str = "<baseline>",
    manifest_path: str | os.PathLike[str] | None = None,
) -> None:
    """Verify OpenSim workload workflows cover all canonical tiers and fail closed."""
    resolved_workflow = os.path.abspath(workflow_path)
    workflows_dir = os.path.dirname(resolved_workflow)

    if manifest_path is None:
        candidate_manifest = os.path.join(
            os.path.dirname(os.path.dirname(workflows_dir)),
            "tools",
            "ci",
            "canonical_workloads.json",
        )
        effective_manifest: str | os.PathLike[str] | None = (
            candidate_manifest if os.path.isfile(candidate_manifest) else None
        )
    else:
        effective_manifest = manifest_path

    manifest = load_canonical_workloads(effective_manifest)
    canonical_tiers = [str(tier["id"]).strip() for tier in manifest["tiers"]]

    with open(resolved_workflow, encoding="utf-8") as fh:
        refresh_text = fh.read()
    refresh_active = _strip_yaml_comment_lines(refresh_text)

    if re.search(r"--allow-missing-metrics\b", refresh_active):
        raise ValueError(
            f"OpenSim refresh workflow {workflow_path!r} (checked against {baseline_source!r}) "
            f"must not pass --allow-missing-metrics; incomplete candidates must fail closed."
        )

    uses_dynamic_matrix = (
        "tools/ci/canonical_workload_matrix.py" in refresh_active
        and "fromJson(" in refresh_active
    )
    if not uses_dynamic_matrix:
        missing_refresh_tiers = [
            tier_id for tier_id in canonical_tiers
            if not re.search(rf"(?<![A-Za-z0-9_-]){re.escape(tier_id)}(?![A-Za-z0-9_-])", refresh_active)
        ]
        if missing_refresh_tiers:
            raise ValueError(
                f"OpenSim refresh workflow {workflow_path!r} is missing canonical workload tier(s): "
                f"{', '.join(missing_refresh_tiers)} (from {CANONICAL_WORKLOADS_REL_PATH})."
            )

    has_fail_closed_candidate_check = (
        "tools/ci/promote_device_baselines.py" in refresh_active
        and bool(re.search(r"--scope\s+['\"]?opensim-workload['\"]?\b", refresh_active))
        and "--opensim-workload-candidate" in refresh_active
        and "--dry-run" in refresh_active
    )
    if not has_fail_closed_candidate_check:
        raise ValueError(
            f"OpenSim refresh workflow {workflow_path!r} must verify the generated candidate fail-closed "
            f"via 'tools/ci/promote_device_baselines.py --scope opensim-workload --opensim-workload-candidate ... --dry-run'."
        )

    reusable_path = os.path.join(workflows_dir, "reusable-opensim-live.yml")
    if os.path.isfile(reusable_path):
        with open(reusable_path, encoding="utf-8") as fh:
            reusable_active = _strip_yaml_comment_lines(fh.read())
        reusable_dynamic = (
            "tools/ci/canonical_workload_matrix.py" in reusable_active
            and "fromJson(" in reusable_active
            and "opensim-live-gate.outputs.workload_profiles" in reusable_active
        )
        if not reusable_dynamic:
            missing_reusable_tiers = [
                tier_id for tier_id in canonical_tiers
                if not re.search(rf"(?<![A-Za-z0-9_-]){re.escape(tier_id)}(?![A-Za-z0-9_-])", reusable_active)
            ]
            if missing_reusable_tiers:
                raise ValueError(
                    f"OpenSim live workflow {reusable_path!r} is missing canonical workload tier(s): "
                    f"{', '.join(missing_reusable_tiers)} (from {CANONICAL_WORKLOADS_REL_PATH})."
                )

    live_path = os.path.join(workflows_dir, "opensim-live.yml")
    if os.path.isfile(live_path):
        with open(live_path, encoding="utf-8") as fh:
            live_text = fh.read()
        dispatch_options = _extract_workflow_dispatch_choice_options(live_text, "workload_profile")
        missing_dispatch_tiers = [tier_id for tier_id in canonical_tiers if tier_id not in dispatch_options]
        if missing_dispatch_tiers:
            raise ValueError(
                f"OpenSim live workflow {live_path!r} workflow_dispatch.inputs.workload_profile.options "
                f"is missing canonical workload tier(s): {', '.join(missing_dispatch_tiers)} "
                f"(from {CANONICAL_WORKLOADS_REL_PATH})."
            )


def load_baseline(
    baseline_path: str | None,
    *,
    require_commit: bool = False,
    require_run_provenance: bool = False,
    require_max_spread: bool = False,
    require_renderer_trace_baselines: bool = False,
    require_scene_rez_baselines: bool = False,
    spread_warnings: list[dict[str, str]] | None = None,
    workload_contract_warnings: list[dict[str, str]] | None = None,
    allow_pending_workload_calibration: bool = True,
    manifest_path: str | os.PathLike[str] | None = None,
    strict_pending_calibration: bool = False,
    max_pending_calibration_age_days: float | None = None,
    now_utc: datetime | None = None,
) -> dict[str, Any] | None:
    if not baseline_path:
        return None
    if not os.path.isfile(baseline_path):
        raise FileNotFoundError(f"Baseline file not found: {baseline_path}")
    data = load_json_strict(baseline_path)
    return validate_baseline_document(
        data,
        source=baseline_path,
        require_commit=require_commit,
        require_run_provenance=require_run_provenance,
        require_max_spread=require_max_spread,
        require_renderer_trace_baselines=require_renderer_trace_baselines,
        require_scene_rez_baselines=require_scene_rez_baselines,
        spread_warnings=spread_warnings,
        workload_contract_warnings=workload_contract_warnings,
        allow_pending_workload_calibration=allow_pending_workload_calibration,
        manifest_path=manifest_path,
        strict_pending_calibration=strict_pending_calibration,
        max_pending_calibration_age_days=max_pending_calibration_age_days,
        now_utc=now_utc,
    )


def compute_regression_pct(actual: float, baseline: float, direction: str) -> float:
    """Return regression percentage (positive = worse, negative = better)."""
    if baseline == 0.0:
        if actual == 0.0:
            return 0.0
        if direction == "higher_is_better":
            return 100.0 if actual < 0.0 else -100.0
        return 100.0 if actual > 0.0 else -100.0

    if direction == "higher_is_better":
        return ((baseline - actual) / abs(baseline)) * 100.0
    return ((actual - baseline) / abs(baseline)) * 100.0


def _parse_utc_timestamp(raw: Any) -> datetime | None:
    """Parse an ISO-8601 UTC timestamp ('Z' or '+00:00') into a timezone-aware datetime."""
    if not isinstance(raw, str):
        return None
    text = raw.strip()
    if not text or not (text.endswith("Z") or text.endswith("+00:00")):
        return None
    normalized = text[:-1] + "+00:00" if text.endswith("Z") else text
    try:
        parsed = datetime.fromisoformat(normalized)
    except ValueError:
        return None
    if parsed.tzinfo is None:
        return None
    return parsed.astimezone(timezone.utc)


def _evaluate_pending_calibration_strict(
    baseline: dict[str, Any],
    rec_suite: str,
    *,
    max_age_days: float,
    now_utc: datetime | None = None,
    manifest_path: str | os.PathLike[str] | None = None,
) -> str | None:
    """Return a failure reason if workloadContract.pendingCalibration is stale or lacks an active promotion target."""
    contract = baseline.get("workloadContract")
    pending = contract.get("pendingCalibration") if isinstance(contract, dict) else None
    if not isinstance(pending, dict):
        return "workloadContract.pendingCalibration is missing or not an object"

    reason = str(pending.get("reason") or "").strip()
    if not reason:
        return "workloadContract.pendingCalibration lacks a non-empty 'reason'"

    target_manifest_sha = pending.get("targetManifestSha256")
    if not is_valid_sha256_hex(target_manifest_sha):
        return (
            "workloadContract.pendingCalibration lacks a valid 'targetManifestSha256' "
            "promotion target"
        )

    target_tiers = pending.get("targetTierFingerprints")
    if not isinstance(target_tiers, dict) or not target_tiers:
        return (
            "workloadContract.pendingCalibration lacks a non-empty 'targetTierFingerprints' "
            "promotion target"
        )

    target_tier_sha = target_tiers.get(rec_suite)
    if not is_valid_sha256_hex(target_tier_sha):
        return (
            f"workloadContract.pendingCalibration.targetTierFingerprints[{rec_suite!r}] "
            "lacks a valid SHA-256 promotion target"
        )

    try:
        manifest = load_canonical_workloads(manifest_path)
    except (OSError, ValueError) as exc:
        return f"unable to verify active promotion target against canonical_workloads.json: {exc}"

    expected_manifest_sha = compute_canonical_manifest_sha256(manifest)
    if target_manifest_sha != expected_manifest_sha:
        return (
            f"workloadContract.pendingCalibration.targetManifestSha256 ({target_manifest_sha[:12]}...) "
            f"does not match active canonical_workloads.json ({expected_manifest_sha[:12]}...)"
        )

    expected_tier_fps = compute_canonical_tier_fingerprints(manifest)
    expected_tier_sha = expected_tier_fps.get(rec_suite)
    if expected_tier_sha is None:
        return (
            f"suite {rec_suite!r} is not an active canonical workload tier in "
            "tools/ci/canonical_workloads.json"
        )
    if target_tier_sha != expected_tier_sha:
        return (
            f"workloadContract.pendingCalibration.targetTierFingerprints[{rec_suite!r}] "
            f"({target_tier_sha[:12]}...) does not match active canonical tier fingerprint "
            f"({expected_tier_sha[:12]}...)"
        )

    current_time = (
        datetime.now(timezone.utc)
        if now_utc is None
        else (now_utc.astimezone(timezone.utc) if now_utc.tzinfo else now_utc.replace(tzinfo=timezone.utc))
    )

    expires_raw = pending.get("expiresAtUtc")
    expires_ts: datetime | None = None
    if expires_raw is not None:
        expires_ts = _parse_utc_timestamp(expires_raw)
        if expires_ts is None:
            return (
                f"workloadContract.pendingCalibration.expiresAtUtc ({expires_raw!r}) "
                "is not a valid ISO-8601 UTC timestamp"
            )
        if current_time > expires_ts:
            return (
                f"workloadContract.pendingCalibration expired at {expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')} "
                f"(current UTC: {current_time.strftime('%Y-%m-%dT%H:%M:%SZ')})"
            )

    commit_info = baseline.get("commit") if isinstance(baseline.get("commit"), dict) else {}
    marker_raw = (
        pending.get("createdAtUtc")
        or pending.get("markedAtUtc")
        or commit_info.get("timestampUtc")
    )
    marker_ts = _parse_utc_timestamp(marker_raw)
    if marker_ts is None:
        return (
            "workloadContract.pendingCalibration has no valid UTC timestamp "
            "(pendingCalibration.createdAtUtc / markedAtUtc or commit.timestampUtc) "
            "to bound calibration staleness"
        )

    age_days = (current_time - marker_ts).total_seconds() / 86400.0
    if age_days > max_age_days:
        return (
            f"workloadContract.pendingCalibration is stale ({age_days:.1f} days old since "
            f"{marker_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}, exceeds {max_age_days:.1f}-day limit)"
        )

    return None


def compare_against_baseline(
    records: dict[str, dict[str, Any]],
    baseline: dict[str, Any] | None,
    *,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    p95_soft_threshold_pct: float | None = None,
    p95_hard_threshold_pct: float | None = None,
    min_delta_abs: float | None = None,
    min_delta_rel_cap: float | None = None,
    min_samples: int | None = None,
    max_p95_to_median_ratio: float | None = None,
    in_ci: bool | None = None,
    tier: str | None = None,
    suites: list[str] | set[str] | None = None,
    require_gpu_backed: bool = False,
    fail_on_new: bool = False,
    fail_on_new_renderer_traces: bool = False,
    strict_pending_calibration: bool = False,
    max_pending_calibration_age_days: float | None = None,
    now_utc: datetime | None = None,
    manifest_path: str | os.PathLike[str] | None = None,
) -> dict[str, Any]:
    """Compare measured benchmark records against a baseline with two-tier median and p95 thresholds."""
    effective_strict_pending = strict_pending_calibration or (
        max_pending_calibration_age_days is not None
    )
    resolved_max_pending_age_days = (
        float(max_pending_calibration_age_days)
        if max_pending_calibration_age_days is not None
        else DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS
    )
    if effective_strict_pending and (
        not math.isfinite(resolved_max_pending_age_days)
        or resolved_max_pending_age_days < 0.0
    ):
        raise ValueError(
            "max_pending_calibration_age_days must be a non-negative finite number "
            f"(got {max_pending_calibration_age_days!r})"
        )
    defaults = baseline.get("defaults", {}) if isinstance(baseline, dict) else {}
    default_soft = (
        float(soft_threshold_pct)
        if soft_threshold_pct is not None
        else float(defaults.get("softThresholdPct", DEFAULT_SOFT_THRESHOLD_PCT))
    )
    default_hard = (
        float(hard_threshold_pct)
        if hard_threshold_pct is not None
        else float(defaults.get("hardThresholdPct", DEFAULT_HARD_THRESHOLD_PCT))
    )
    default_p95_soft = (
        float(p95_soft_threshold_pct)
        if p95_soft_threshold_pct is not None
        else float(defaults.get("p95SoftThresholdPct", DEFAULT_P95_SOFT_THRESHOLD_PCT))
    )
    default_p95_hard = (
        float(p95_hard_threshold_pct)
        if p95_hard_threshold_pct is not None
        else float(defaults.get("p95HardThresholdPct", DEFAULT_P95_HARD_THRESHOLD_PCT))
    )
    default_min_abs = (
        float(min_delta_abs)
        if min_delta_abs is not None
        else float(defaults.get("minDeltaAbs", DEFAULT_MIN_DELTA_ABS))
    )
    default_min_rel_cap = (
        float(min_delta_rel_cap)
        if min_delta_rel_cap is not None
        else float(defaults.get("minDeltaRelCap", DEFAULT_MIN_DELTA_REL_CAP))
    )
    default_min_samples = (
        int(min_samples)
        if min_samples is not None
        else int(defaults.get("minSamples", DEFAULT_MIN_SAMPLES))
    )
    default_max_spread = (
        float(max_p95_to_median_ratio)
        if max_p95_to_median_ratio is not None
        else (
            float(defaults["maxP95ToMedianRatio"])
            if defaults.get("maxP95ToMedianRatio") is not None
            else None
        )
    )
    unit_floors = _merge_unit_floors(defaults.get("minDeltaAbsByUnit"))
    if min_delta_abs is not None:
        # Explicit CLI override replaces fallback floor; keep unit map capped by it if lower.
        unit_floors = {u: float(min_delta_abs) for u in unit_floors}

    ci_active = _is_ci_environment() if in_ci is None else bool(in_ci)

    suite_filter = {s.strip() for s in (suites or []) if str(s).strip()}

    baseline_map: dict[str, dict[str, Any]] = {}
    if isinstance(baseline, dict) and isinstance(baseline.get("benchmarks"), dict):
        for key, entry in baseline["benchmarks"].items():
            if suite_filter:
                entry_suite = str(entry.get("suite") or key.split("::", 1)[0]) if isinstance(entry, dict) else key.split("::", 1)[0]
                if entry_suite not in suite_filter:
                    continue
            baseline_map[key] = entry

    filtered_records = (
        {key: rec for key, rec in records.items() if rec["suite"] in suite_filter}
        if suite_filter
        else records
    )

    all_keys = sorted(set(filtered_records.keys()) | set(baseline_map.keys()))
    rows: list[dict[str, Any]] = []
    warnings: list[dict[str, str]] = []
    failures: list[dict[str, str]] = []
    unbaselined_renderer_trace_keys: list[str] = []
    flagged_renderer_trace_cases: set[tuple[str, str]] = set()

    pending_uncalibrated_suites: set[str] = set()
    if isinstance(baseline, dict):
        contract = baseline.get("workloadContract")
        if isinstance(contract, dict):
            calibrated_tiers = (
                set(contract["tierFingerprints"].keys())
                if isinstance(contract.get("tierFingerprints"), dict)
                else set()
            )
            pending = contract.get("pendingCalibration")
            if isinstance(pending, dict):
                target_tiers = pending.get("targetTierFingerprints")
                if isinstance(target_tiers, dict):
                    pending_uncalibrated_suites = {
                        str(tier_id).strip()
                        for tier_id in target_tiers.keys()
                        if str(tier_id).strip() and str(tier_id).strip() not in calibrated_tiers
                    }

    if isinstance(baseline, dict) and isinstance(baseline.get("commit"), dict) and isinstance(baseline.get("benchmarks"), dict):
        recorded_digest_raw = baseline["commit"].get("benchmarksSha256")
        if recorded_digest_raw is not None:
            recorded_digest = str(recorded_digest_raw).strip()
            actual_digest = compute_benchmarks_digest(baseline["benchmarks"])
            if recorded_digest != actual_digest:
                warnings.append({
                    "key": "benchmark_baseline",
                    "kind": "baseline_provenance_mismatch",
                    "message": (
                        f"Committed benchmark baseline 'benchmarks' payload digest ({actual_digest[:12]}...) "
                        f"diverges from commit.benchmarksSha256 ({recorded_digest[:12]}...); "
                        f"entries appear hand-patched outside a CI refresh. Refresh via benchmark-baseline-refresh.yml."
                    ),
                })

    if ci_active and isinstance(baseline, dict):
        commit_info = baseline.get("commit")
        if not isinstance(commit_info, dict):
            warnings.append({
                "key": "benchmark_baseline",
                "kind": "uncalibrated_baseline",
                "message": (
                    "Committed benchmark baseline is missing 'commit' metadata; "
                    "refresh from an ubuntu-latest CI run via benchmark-baseline-refresh.yml."
                ),
            })
        else:
            sha_raw = str(commit_info.get("sha") or "").strip()
            ref_raw = str(commit_info.get("ref") or "").strip()
            if sha_raw.lower() == "local" or ref_raw.lower() == "local":
                warnings.append({
                    "key": "benchmark_baseline",
                    "kind": "local_baseline",
                    "message": (
                        f"Committed benchmark baseline has local commit metadata "
                        f"(sha={commit_info.get('sha')!r}, ref={commit_info.get('ref')!r}); "
                        f"refresh from an ubuntu-latest CI run via benchmark-baseline-refresh.yml."
                    ),
                })
            elif not is_valid_commit_sha(sha_raw):
                warnings.append({
                    "key": "benchmark_baseline",
                    "kind": "invalid_baseline_commit",
                    "message": (
                        f"Committed benchmark baseline has non-SHA commit metadata "
                        f"(sha={commit_info.get('sha')!r}, ref={commit_info.get('ref')!r}); "
                        f"expected a 40-character hexadecimal git commit SHA from a calibrated run."
                    ),
                })
            elif not is_valid_main_branch_ref(ref_raw):
                failures.append({
                    "key": "benchmark_baseline",
                    "kind": "non_main_baseline_ref",
                    "message": (
                        f"Committed benchmark baseline records non-main branch ref "
                        f"(sha={commit_info.get('sha')!r}, ref={commit_info.get('ref')!r}); "
                        f"expected 'main' or 'refs/heads/main' from a calibrated CI refresh on main."
                    ),
                })

    for key in all_keys:
        rec = filtered_records.get(key)
        base = baseline_map.get(key)

        if rec is None and base is not None:
            if tier == "pr" and str(base.get("tier") or "").strip().lower() == "full":
                continue
            suite = str(base.get("suite") or key.split("::", 1)[0])
            metric = str(base.get("metric") or (key.split("::", 1)[1] if "::" in key else key))
            unit = str(base.get("unit") or "")
            direction = str(base.get("direction") or "lower_is_better")
            base_median = float(base.get("median", 0.0))
            base_p95 = float(base["p95"]) if isinstance(base.get("p95"), (int, float)) and not isinstance(base.get("p95"), bool) else None
            msg = f"Expected benchmark case {key} (baseline={base_median:.4f} {unit}) was missing from this run."
            rows.append({
                "key": key,
                "suite": suite,
                "metric": metric,
                "unit": unit,
                "direction": direction,
                "sampleCount": 0,
                "baselineMedian": base_median,
                "actualMedian": None,
                "baselineP95": base_p95,
                "actualP95": None,
                "deltaPct": None,
                "p95DeltaPct": None,
                "status": STATUS_MISSING,
                "softThresholdPct": float(base.get("softThresholdPct", default_soft)),
                "hardThresholdPct": float(base.get("hardThresholdPct", default_hard)),
                "p95SoftThresholdPct": float(base.get("p95SoftThresholdPct", default_p95_soft)),
                "p95HardThresholdPct": float(base.get("p95HardThresholdPct", default_p95_hard)),
            })
            failures.append({"key": key, "kind": "missing", "message": msg})
            continue

        assert rec is not None
        if base is None:
            new_status = STATUS_NEW
            is_renderer_trace = _is_viewport_renderer_trace_metric(rec["metric"])
            if fail_on_new_renderer_traces and is_renderer_trace:
                new_status = STATUS_FAIL
                case_name = str(rec["metric"]).split(".", 1)[0]
                flagged_renderer_trace_cases.add((str(rec["suite"]), case_name))
                failures.append({
                    "key": key,
                    "kind": "unbaselined_renderer_trace",
                    "message": (
                        f"Unbaselined 3D renderer trace metric {key} "
                        f"(median={rec['median']:.4f} {rec['unit']}, p95={rec['p95']:.4f} {rec['unit']}) "
                        f"is missing from the baseline file (--fail-on-new-renderer-traces is active); "
                        f"promote calibrated renderer trace baselines before merging."
                    ),
                })
            elif fail_on_new:
                rec_suite = str(rec.get("suite") or "").strip()
                if rec_suite in pending_uncalibrated_suites:
                    strict_failure_reason: str | None = None
                    if effective_strict_pending and isinstance(baseline, dict):
                        strict_failure_reason = _evaluate_pending_calibration_strict(
                            baseline,
                            rec_suite,
                            max_age_days=resolved_max_pending_age_days,
                            now_utc=now_utc,
                            manifest_path=manifest_path,
                        )
                    if strict_failure_reason is not None:
                        new_status = STATUS_FAIL
                        failures.append({
                            "key": key,
                            "kind": "unbaselined_stale_pending_calibration",
                            "message": (
                                f"Unbaselined benchmark metric {key} "
                                f"(median={rec['median']:.4f} {rec['unit']}, p95={rec['p95']:.4f} {rec['unit']}) "
                                f"cannot downgrade --fail-on-new under strict pendingCalibration enforcement: "
                                f"{strict_failure_reason}; promote a calibrated baseline before merging."
                            ),
                        })
                    else:
                        new_status = _merge_status(new_status, STATUS_WARN)
                        warnings.append({
                            "key": key,
                            "kind": "unbaselined_pending_calibration",
                            "message": (
                                f"Unbaselined benchmark metric {key} "
                                f"(median={rec['median']:.4f} {rec['unit']}, p95={rec['p95']:.4f} {rec['unit']}) "
                                f"belongs to canonical workload suite {rec_suite!r} listed in "
                                f"workloadContract.pendingCalibration.targetTierFingerprints; "
                                f"warning until a calibrated 6-tier baseline is promoted."
                            ),
                        })
                else:
                    new_status = STATUS_FAIL
                    failures.append({
                        "key": key,
                        "kind": "unbaselined",
                        "message": (
                            f"Unbaselined benchmark metric {key} "
                            f"(median={rec['median']:.4f} {rec['unit']}, p95={rec['p95']:.4f} {rec['unit']}) "
                            f"is missing from the baseline file; add a calibrated baseline entry before merging."
                        ),
                    })
            elif baseline is not None and is_renderer_trace:
                unbaselined_renderer_trace_keys.append(key)
            if rec["sampleCount"] < default_min_samples:
                new_status = _merge_status(new_status, STATUS_WARN)
                warnings.append({
                    "key": key,
                    "kind": "insufficient_samples",
                    "message": (
                        f"Insufficient sample count in {key}: sampleCount={rec['sampleCount']} "
                        f"< minSamples={default_min_samples} (median and p95 are unreliable)."
                    ),
                })
            if (
                default_max_spread is not None
                and rec["median"] > 0.0
                and rec["p95"] > 0.0
                and (rec["p95"] / rec["median"]) > default_max_spread
            ):
                spread_ratio = rec["p95"] / rec["median"]
                new_status = _merge_status(new_status, STATUS_WARN)
                warnings.append({
                    "key": key,
                    "kind": "bimodal_spread",
                    "message": (
                        f"Bimodal/noisy spread in {key}: p95/median={spread_ratio:.2f}x "
                        f"(p95={rec['p95']:.4f}, median={rec['median']:.4f} {rec['unit']}) "
                        f"> maxP95ToMedianRatio={default_max_spread:.2f}x."
                    ),
                })
            rows.append({
                "key": key,
                "suite": rec["suite"],
                "metric": rec["metric"],
                "unit": rec["unit"],
                "direction": rec["direction"],
                "sampleCount": rec["sampleCount"],
                "baselineMedian": None,
                "actualMedian": rec["median"],
                "baselineP95": None,
                "actualP95": rec["p95"],
                "deltaPct": None,
                "p95DeltaPct": None,
                "status": new_status,
                "softThresholdPct": default_soft,
                "hardThresholdPct": default_hard,
                "p95SoftThresholdPct": default_p95_soft,
                "p95HardThresholdPct": default_p95_hard,
                **({"timingMode": rec["timingMode"]} if "timingMode" in rec else {}),
            })
            continue

        base_median = float(base.get("median", 0.0))
        base_p05_raw = base.get("p05")
        base_p05 = (
            float(base_p05_raw)
            if isinstance(base_p05_raw, (int, float))
            and not isinstance(base_p05_raw, bool)
            and math.isfinite(float(base_p05_raw))
            else None
        )
        base_p95_raw = base.get("p95")
        base_p95 = (
            float(base_p95_raw)
            if isinstance(base_p95_raw, (int, float))
            and not isinstance(base_p95_raw, bool)
            and math.isfinite(float(base_p95_raw))
            else None
        )
        direction = str(base.get("direction") or rec["direction"] or "lower_is_better")
        soft_pct = float(base.get("softThresholdPct", default_soft))
        hard_pct = float(base.get("hardThresholdPct", default_hard))
        p95_soft_pct = float(base.get("p95SoftThresholdPct", default_p95_soft))
        p95_hard_pct = float(base.get("p95HardThresholdPct", default_p95_hard))
        metric_min_samples = int(base.get("minSamples", default_min_samples))
        metric_min_abs_override = float(base["minDeltaAbs"]) if "minDeltaAbs" in base else None
        allow_uncapped = bool(base.get("allowUncappedNoiseFloor", False))

        median_noise_floor = resolve_noise_floor(
            base_median,
            rec["unit"],
            metric_override=metric_min_abs_override,
            default_min_abs=default_min_abs,
            min_delta_abs_by_unit=unit_floors,
            min_delta_rel_cap=default_min_rel_cap,
            allow_uncapped=allow_uncapped,
        )

        actual_median = rec["median"]
        abs_diff = abs(actual_median - base_median)
        regression_pct = compute_regression_pct(actual_median, base_median, direction)
        raw_delta_pct = _raw_delta_pct(actual_median, base_median)

        if abs_diff < median_noise_floor:
            status = STATUS_OK
        elif regression_pct >= hard_pct:
            status = STATUS_FAIL
            failures.append({
                "key": key,
                "kind": "regression",
                "message": (
                    f"Hard regression in {key}: median={actual_median:.4f} {rec['unit']} "
                    f"vs baseline={base_median:.4f} {rec['unit']} "
                    f"({regression_pct:+.1f}% regression, hard threshold={hard_pct:.1f}%)."
                ),
            })
        elif regression_pct >= soft_pct:
            status = STATUS_WARN
            warnings.append({
                "key": key,
                "kind": "soft_regression",
                "message": (
                    f"Soft regression in {key}: median={actual_median:.4f} {rec['unit']} "
                    f"vs baseline={base_median:.4f} {rec['unit']} "
                    f"({regression_pct:+.1f}% regression, soft threshold={soft_pct:.1f}%)."
                ),
            })
        elif regression_pct <= -soft_pct:
            status = STATUS_IMPROVED
        else:
            status = STATUS_OK

        actual_p05_raw = rec.get("p05")
        actual_p05 = (
            float(actual_p05_raw)
            if isinstance(actual_p05_raw, (int, float))
            and not isinstance(actual_p05_raw, bool)
            and math.isfinite(float(actual_p05_raw))
            else None
        )
        p05_delta_pct: float | None = None
        p05_regression_pct: float | None = None
        if base_p05 is not None and actual_p05 is not None:
            p05_regression_pct = compute_regression_pct(actual_p05, base_p05, direction)
            p05_delta_pct = _raw_delta_pct(actual_p05, base_p05)

        actual_p95 = rec["p95"]
        p95_delta_pct: float | None = None
        p95_regression_pct: float | None = None
        if base_p95 is not None:
            p95_regression_pct = compute_regression_pct(actual_p95, base_p95, direction)
            p95_delta_pct = _raw_delta_pct(actual_p95, base_p95)

        use_p05_tail = direction == "higher_is_better" and base_p05 is not None and actual_p05 is not None
        if use_p05_tail:
            assert base_p05 is not None and actual_p05 is not None and p05_regression_pct is not None
            p05_noise_floor = resolve_noise_floor(
                base_p05,
                rec["unit"],
                metric_override=metric_min_abs_override,
                default_min_abs=default_min_abs,
                min_delta_abs_by_unit=unit_floors,
                min_delta_rel_cap=default_min_rel_cap,
                allow_uncapped=allow_uncapped,
            )
            p05_abs_diff = abs(actual_p05 - base_p05)
            if p05_abs_diff >= p05_noise_floor:
                if p05_regression_pct >= p95_hard_pct:
                    status = _merge_status(status, STATUS_FAIL)
                    failures.append({
                        "key": key,
                        "kind": "p05_regression",
                        "message": (
                            f"Hard p05 regression in {key}: p05={actual_p05:.4f} {rec['unit']} "
                            f"vs baseline p05={base_p05:.4f} {rec['unit']} "
                            f"({p05_regression_pct:+.1f}% regression, hard threshold={p95_hard_pct:.1f}%)."
                        ),
                    })
                elif p05_regression_pct >= p95_soft_pct:
                    status = _merge_status(status, STATUS_WARN)
                    warnings.append({
                        "key": key,
                        "kind": "p05_soft_regression",
                        "message": (
                            f"Soft p05 regression in {key}: p05={actual_p05:.4f} {rec['unit']} "
                            f"vs baseline p05={base_p05:.4f} {rec['unit']} "
                            f"({p05_regression_pct:+.1f}% regression, soft threshold={p95_soft_pct:.1f}%)."
                        ),
                    })
        elif base_p95 is not None:
            assert p95_regression_pct is not None
            p95_noise_floor = resolve_noise_floor(
                base_p95,
                rec["unit"],
                metric_override=metric_min_abs_override,
                default_min_abs=default_min_abs,
                min_delta_abs_by_unit=unit_floors,
                min_delta_rel_cap=default_min_rel_cap,
                allow_uncapped=allow_uncapped,
            )
            p95_abs_diff = abs(actual_p95 - base_p95)
            if p95_abs_diff >= p95_noise_floor:
                if p95_regression_pct >= p95_hard_pct:
                    status = _merge_status(status, STATUS_FAIL)
                    failures.append({
                        "key": key,
                        "kind": "p95_regression",
                        "message": (
                            f"Hard p95 regression in {key}: p95={actual_p95:.4f} {rec['unit']} "
                            f"vs baseline p95={base_p95:.4f} {rec['unit']} "
                            f"({p95_regression_pct:+.1f}% regression, hard threshold={p95_hard_pct:.1f}%)."
                        ),
                    })
                elif p95_regression_pct >= p95_soft_pct:
                    status = _merge_status(status, STATUS_WARN)
                    warnings.append({
                        "key": key,
                        "kind": "p95_soft_regression",
                        "message": (
                            f"Soft p95 regression in {key}: p95={actual_p95:.4f} {rec['unit']} "
                            f"vs baseline p95={base_p95:.4f} {rec['unit']} "
                            f"({p95_regression_pct:+.1f}% regression, soft threshold={p95_soft_pct:.1f}%)."
                        ),
                    })

        if rec["sampleCount"] < metric_min_samples:
            status = _merge_status(status, STATUS_WARN)
            warnings.append({
                "key": key,
                "kind": "insufficient_samples",
                "message": (
                    f"Insufficient sample count in {key}: sampleCount={rec['sampleCount']} "
                    f"< minSamples={metric_min_samples} (median and p95 are unreliable)."
                ),
            })

        metric_allow_bimodal = bool(base.get("allowBimodalSpread", False))
        metric_max_spread = (
            float(base["maxP95ToMedianRatio"])
            if base.get("maxP95ToMedianRatio") is not None
            else default_max_spread
        )
        if (
            metric_max_spread is not None
            and not metric_allow_bimodal
            and actual_median > 0.0
            and actual_p95 > 0.0
            and (actual_p95 / actual_median) > metric_max_spread
        ):
            spread_ratio = actual_p95 / actual_median
            status = _merge_status(status, STATUS_WARN)
            warnings.append({
                "key": key,
                "kind": "bimodal_spread",
                "message": (
                    f"Bimodal/noisy spread in {key}: p95/median={spread_ratio:.2f}x "
                    f"(p95={actual_p95:.4f}, median={actual_median:.4f} {rec['unit']}) "
                    f"> maxP95ToMedianRatio={metric_max_spread:.2f}x."
                ),
            })

        row: dict[str, Any] = {
            "key": key,
            "suite": rec["suite"],
            "metric": rec["metric"],
            "unit": rec["unit"],
            "direction": direction,
            "sampleCount": rec["sampleCount"],
            "baselineMedian": base_median,
            "actualMedian": actual_median,
            "baselineP05": base_p05,
            "actualP05": actual_p05,
            "baselineP95": base_p95,
            "actualP95": actual_p95,
            "deltaPct": raw_delta_pct,
            "regressionPct": regression_pct,
            "p05DeltaPct": p05_delta_pct,
            "p05RegressionPct": p05_regression_pct,
            "p95DeltaPct": p95_delta_pct,
            "p95RegressionPct": p95_regression_pct,
            "tailMetric": "p05" if use_p05_tail else "p95",
            "effectiveNoiseFloor": median_noise_floor,
            "status": status,
            "softThresholdPct": soft_pct,
            "hardThresholdPct": hard_pct,
            "p95SoftThresholdPct": p95_soft_pct,
            "p95HardThresholdPct": p95_hard_pct,
        }
        if "timingMode" in rec:
            row["timingMode"] = rec["timingMode"]
        if "timingSource" in rec:
            row["timingSource"] = rec["timingSource"]
        rows.append(row)

    frame_timing_cases: dict[tuple[str, str], dict[str, Any]] = {}
    for rec in filtered_records.values():
        suite = str(rec.get("suite") or "")
        if suite != "FrameTimingBenchmark" and "timingSource" not in rec and "timingMode" not in rec:
            continue
        metric_name = str(rec.get("metric") or "")
        parts = metric_name.split(".")
        case_name = parts[0] if parts else metric_name
        sampled_metric = parts[1] if len(parts) >= 2 else ""
        case_state = frame_timing_cases.setdefault(
            (suite, case_name),
            {"cpu_fallback": False, "gpu_backed": False, "metrics": set()},
        )
        if sampled_metric:
            case_state["metrics"].add(sampled_metric)
        if (
            rec.get("timingSource") == "cpu_only_fallback"
            or rec.get("timingMode") == "CPU-only emulator fallback (Choreographer+RenderThread)"
        ):
            case_state["cpu_fallback"] = True
        if (
            rec.get("timingSource") == "surfaceflinger_frametimeline"
            or rec.get("timingMode") == "SurfaceFlinger FrameTimeline (GPU-backed)"
        ):
            case_state["gpu_backed"] = True

    for (suite, case_name) in sorted(frame_timing_cases.keys()):
        case_state = frame_timing_cases[(suite, case_name)]
        case_key = f"{suite}::{case_name}"
        if require_gpu_backed and (case_state["cpu_fallback"] or not case_state["gpu_backed"]):
            failures.append({
                "key": case_key,
                "kind": "cpu_only_fallback_rejected",
                "message": (
                    f"Frame timing case {case_key} did not report GPU-backed SurfaceFlinger "
                    f"FrameTimeline metrics (--require-gpu-backed is active)."
                ),
            })
        elif case_state["cpu_fallback"] and case_name.startswith("viewport"):
            missing_trace_metrics = [
                m for m in REQUIRED_VIEWPORT_RENDERER_TRACE_METRICS
                if m not in case_state["metrics"]
            ]
            if missing_trace_metrics:
                failures.append({
                    "key": case_key,
                    "kind": "missing_renderer_trace_metrics",
                    "message": (
                        f"Viewport benchmark {case_key} ran in cpu_only_fallback mode without "
                        f"required renderer-thread trace metric(s): {', '.join(missing_trace_metrics)}."
                    ),
                })
        if (
            fail_on_new_renderer_traces
            and baseline is not None
            and case_name.startswith("viewport")
            and (suite, case_name) not in flagged_renderer_trace_cases
        ):
            missing_baseline_keys = [
                f"{suite}::{case_name}.{trace_metric}.{pct}"
                for trace_metric in CORE_VIEWPORT_RENDERER_TRACE_METRICS
                for pct in ("P50", "P95", "P99")
                if f"{suite}::{case_name}.{trace_metric}.{pct}" not in baseline_map
            ]
            if missing_baseline_keys:
                preview = ", ".join(missing_baseline_keys[:6])
                suffix = (
                    f" (and {len(missing_baseline_keys) - 6} more)"
                    if len(missing_baseline_keys) > 6
                    else ""
                )
                failures.append({
                    "key": case_key,
                    "kind": "unbaselined_renderer_trace",
                    "message": (
                        f"Viewport benchmark {case_key} is missing {len(missing_baseline_keys)} "
                        f"required 3D renderer trace baseline entry/entries "
                        f"(--fail-on-new-renderer-traces is active): {preview}{suffix}."
                    ),
                })

    return {
        "rows": rows,
        "warnings": warnings,
        "failures": failures,
        "unbaselinedRendererTraceKeys": unbaselined_renderer_trace_keys,
        "defaults": {
            "softThresholdPct": default_soft,
            "hardThresholdPct": default_hard,
            "p95SoftThresholdPct": default_p95_soft,
            "p95HardThresholdPct": default_p95_hard,
            "minDeltaAbs": default_min_abs,
            "minDeltaRelCap": default_min_rel_cap,
            "minDeltaAbsByUnit": unit_floors,
            "minSamples": default_min_samples,
            **(
                {"maxP95ToMedianRatio": default_max_spread}
                if default_max_spread is not None
                else {}
            ),
        },
    }


def extract_regression_rerun_suites(
    comparison: dict[str, Any],
    parse_errors: list[dict[str, str]],
    file_count: int,
) -> list[str]:
    """Return sorted unique suite names when failures are exclusively hard regressions (median, p95, or p05)."""
    if file_count == 0 or parse_errors:
        return []
    failures = comparison.get("failures") or []
    if not failures:
        return []
    if any(item.get("kind") not in REGRESSION_FAILURE_KINDS for item in failures):
        return []
    rows_by_key = {row["key"]: row for row in (comparison.get("rows") or []) if "key" in row}
    suites: set[str] = set()
    for item in failures:
        key = str(item.get("key") or "")
        row = rows_by_key.get(key)
        suite = str(row["suite"]) if row and row.get("suite") else key.split("::", 1)[0]
        if suite:
            suites.add(suite)
    return sorted(suites)


def extract_p95_only_rerun_suites(
    comparison: dict[str, Any],
    parse_errors: list[dict[str, str]],
    file_count: int,
) -> list[str]:
    """Backward-compatible alias for extract_regression_rerun_suites."""
    return extract_regression_rerun_suites(comparison, parse_errors, file_count)


def extract_spread_rerun_suites(
    records: dict[str, dict[str, Any]],
    existing_baseline: dict[str, Any] | None = None,
    *,
    max_p95_to_median_ratio: float | None = None,
    parse_errors: list[dict[str, str]] | None = None,
    file_count: int = 1,
) -> list[str]:
    """Return sorted unique suite names whose candidate entries breach maxP95ToMedianRatio without allowBimodalSpread."""
    if file_count == 0 or parse_errors or not records:
        return []

    existing_defaults = existing_baseline.get("defaults", {}) if isinstance(existing_baseline, dict) else {}
    existing_benchmarks = existing_baseline.get("benchmarks", {}) if isinstance(existing_baseline, dict) else {}
    default_max_spread = (
        float(max_p95_to_median_ratio)
        if max_p95_to_median_ratio is not None
        else (
            float(existing_defaults["maxP95ToMedianRatio"])
            if existing_defaults.get("maxP95ToMedianRatio") is not None
            else None
        )
    )

    suites: set[str] = set()
    for key, rec in records.items():
        prev = existing_benchmarks.get(key)
        allow_bimodal = bool(prev.get("allowBimodalSpread", False)) if isinstance(prev, dict) else False
        if allow_bimodal:
            continue

        effective_max_spread = (
            float(prev["maxP95ToMedianRatio"])
            if isinstance(prev, dict) and prev.get("maxP95ToMedianRatio") is not None
            else default_max_spread
        )
        if effective_max_spread is None:
            continue

        entry_median = round(float(rec["median"]), 6)
        entry_p95 = round(float(rec["p95"]), 6)
        if entry_median > 0.0 and entry_p95 > 0.0 and (entry_p95 / entry_median) > effective_max_spread:
            suite = str(rec.get("suite") or key.split("::", 1)[0])
            if suite:
                suites.add(suite)
    return sorted(suites)


def merge_rerun_suite_records(
    records: dict[str, dict[str, Any]],
    rerun_records: dict[str, dict[str, Any]],
) -> dict[str, dict[str, Any]]:
    """Return a merged record map replacing only suites present in rerun_records."""
    if not rerun_records:
        return dict(records)
    rerun_suites = {
        str(rec.get("suite") or key.split("::", 1)[0])
        for key, rec in rerun_records.items()
    }
    merged = {
        key: rec
        for key, rec in records.items()
        if str(rec.get("suite") or key.split("::", 1)[0]) not in rerun_suites
    }
    merged.update(rerun_records)
    return merged


def _optional_finite_float(val: Any) -> float | None:
    if isinstance(val, (int, float)) and not isinstance(val, bool):
        fval = float(val)
        if math.isfinite(fval):
            return fval
    return None


def apply_p95_confirmation(
    comparison: dict[str, Any],
    confirm_records: dict[str, dict[str, Any]],
    baseline: dict[str, Any] | None,
    *,
    hard_threshold_pct: float | None = None,
    p95_hard_threshold_pct: float | None = None,
    min_delta_abs: float | None = None,
    min_delta_rel_cap: float | None = None,
) -> None:
    """Reconcile pass-1 hard regression failures (median, p95, p05) against targeted confirmation rerun records.

    Clears a pass-1 hard regression in REGRESSION_FAILURE_KINDS to a WARN entry (recording both
    pass-1 and confirmation values) only when the confirmation record passes both median and tail
    hard thresholds (or within their noise floors) for that metric. Repeated median or tail hard
    breaches, missing confirmation reports, and non-regression failures (missing metrics,
    unbaselined metrics, parse errors) remain FAIL.
    """
    failures = comparison.get("failures")
    if not failures:
        return
    if not isinstance(baseline, dict) or not isinstance(baseline.get("benchmarks"), dict):
        return

    defaults = comparison.get("defaults", {})
    default_hard = (
        float(hard_threshold_pct)
        if hard_threshold_pct is not None
        else float(defaults.get("hardThresholdPct", DEFAULT_HARD_THRESHOLD_PCT))
    )
    default_p95_hard = (
        float(p95_hard_threshold_pct)
        if p95_hard_threshold_pct is not None
        else float(defaults.get("p95HardThresholdPct", DEFAULT_P95_HARD_THRESHOLD_PCT))
    )
    default_min_abs = (
        float(min_delta_abs)
        if min_delta_abs is not None
        else float(defaults.get("minDeltaAbs", DEFAULT_MIN_DELTA_ABS))
    )
    default_min_rel_cap = (
        float(min_delta_rel_cap)
        if min_delta_rel_cap is not None
        else float(defaults.get("minDeltaRelCap", DEFAULT_MIN_DELTA_REL_CAP))
    )
    unit_floors = _merge_unit_floors(defaults.get("minDeltaAbsByUnit"))
    if min_delta_abs is not None:
        unit_floors = {u: float(min_delta_abs) for u in unit_floors}

    baseline_benchmarks = baseline["benchmarks"]
    rows_by_key = {row["key"]: row for row in comparison.get("rows", []) if "key" in row}
    warnings = comparison.setdefault("warnings", [])

    remaining_failures: list[dict[str, str]] = []
    cleared_keys: set[str] = set()

    for item in failures:
        failure_kind = item.get("kind")
        if failure_kind not in REGRESSION_FAILURE_KINDS:
            remaining_failures.append(item)
            continue

        key = str(item.get("key") or "")
        row = rows_by_key.get(key)
        base = baseline_benchmarks.get(key)
        confirm_rec = confirm_records.get(key)

        if row is None or not isinstance(base, dict):
            remaining_failures.append(item)
            continue

        unit = str(row.get("unit") or base.get("unit") or "")
        direction = str(row.get("direction") or base.get("direction") or "lower_is_better")
        # A healthy-looking number is not evidence that the failed metric recovered
        # unless its measurement contract and sample reliability match the baseline.
        if isinstance(confirm_rec, dict):
            if (
                confirm_rec.get("unit") != unit
                or confirm_rec.get("direction") != direction
                or base.get("unit") != unit
                or base.get("direction") != direction
            ):
                remaining_failures.append({
                    "key": key,
                    "kind": failure_kind,
                    "message": f"{item['message']} Confirmation metric metadata does not match baseline/pass 1 for {key}; keeping FAIL.",
                })
                continue
            min_samples = int(base.get("minSamples", defaults.get("minSamples", DEFAULT_MIN_SAMPLES)))
            sample_count = confirm_rec.get("sampleCount")
            if not isinstance(sample_count, int) or isinstance(sample_count, bool) or sample_count < min_samples:
                remaining_failures.append({
                    "key": key,
                    "kind": failure_kind,
                    "message": (
                        f"{item['message']} Confirmation sample count {sample_count!r} is below the required "
                        f"minimum {min_samples} for {key}; keeping FAIL."
                    ),
                })
                continue
        base_median = _optional_finite_float(base.get("median"))
        if base_median is None:
            remaining_failures.append(item)
            continue

        hard_pct = float(base.get("hardThresholdPct", default_hard))
        p95_hard_pct = float(base.get("p95HardThresholdPct", default_p95_hard))
        metric_min_abs_override = float(base["minDeltaAbs"]) if "minDeltaAbs" in base else None
        allow_uncapped = bool(base.get("allowUncappedNoiseFloor", False))

        base_p05 = _optional_finite_float(base.get("p05"))
        base_p95 = _optional_finite_float(base.get("p95"))

        if failure_kind == "regression":
            use_p05_tail = direction == "higher_is_better" and base_p05 is not None
            tail_label = "p05" if use_p05_tail else ("p95" if base_p95 is not None else None)
            base_tail = base_p05 if use_p05_tail else base_p95

            confirm_median = _optional_finite_float(confirm_rec.get("median")) if isinstance(confirm_rec, dict) else None
            if confirm_rec is None or confirm_median is None:
                remaining_failures.append({
                    "key": key,
                    "kind": failure_kind,
                    "message": (
                        f"{item['message']} "
                        f"Confirmation rerun did not produce a median report for {key}; keeping FAIL."
                    ),
                })
                continue

            confirm_tail: float | None = None
            if tail_label is not None:
                confirm_tail = _optional_finite_float(confirm_rec.get(tail_label))
                if confirm_tail is None:
                    remaining_failures.append({
                        "key": key,
                        "kind": failure_kind,
                        "message": (
                            f"{item['message']} "
                            f"Confirmation rerun did not produce a {tail_label} report for {key}; keeping FAIL."
                        ),
                    })
                    continue

            median_noise_floor = resolve_noise_floor(
                base_median,
                unit,
                metric_override=metric_min_abs_override,
                default_min_abs=default_min_abs,
                min_delta_abs_by_unit=unit_floors,
                min_delta_rel_cap=default_min_rel_cap,
                allow_uncapped=allow_uncapped,
            )
            confirm_med_abs_diff = abs(confirm_median - base_median)
            confirm_med_reg = compute_regression_pct(confirm_median, base_median, direction)
            confirm_med_delta = _raw_delta_pct(confirm_median, base_median)
            confirm_med_breached = confirm_med_abs_diff >= median_noise_floor and confirm_med_reg >= hard_pct

            row["confirmMedian"] = confirm_median
            row["confirmMedianDeltaPct"] = confirm_med_delta

            confirm_tail_breached = False
            confirm_tail_reg = 0.0
            if tail_label is not None and base_tail is not None and confirm_tail is not None:
                tail_noise_floor = resolve_noise_floor(
                    base_tail,
                    unit,
                    metric_override=metric_min_abs_override,
                    default_min_abs=default_min_abs,
                    min_delta_abs_by_unit=unit_floors,
                    min_delta_rel_cap=default_min_rel_cap,
                    allow_uncapped=allow_uncapped,
                )
                confirm_tail_abs_diff = abs(confirm_tail - base_tail)
                confirm_tail_reg = compute_regression_pct(confirm_tail, base_tail, direction)
                confirm_tail_delta = _raw_delta_pct(confirm_tail, base_tail)
                confirm_tail_breached = (
                    confirm_tail_abs_diff >= tail_noise_floor and confirm_tail_reg >= p95_hard_pct
                )
                if tail_label == "p05":
                    row["confirmP05"] = confirm_tail
                    row["confirmP05DeltaPct"] = confirm_tail_delta
                else:
                    row["confirmP95"] = confirm_tail
                    row["confirmP95DeltaPct"] = confirm_tail_delta

            pass1_med = row.get("actualMedian")
            pass1_med_reg = row.get("regressionPct")
            pass1_med_str = f"{float(pass1_med):.4f} {unit}".strip() if pass1_med is not None else "n/a"
            pass1_med_reg_str = f"{float(pass1_med_reg):+.1f}%" if pass1_med_reg is not None else "n/a"

            if not confirm_med_breached and not confirm_tail_breached:
                cleared_keys.add(key)
                warnings.append({
                    "key": key,
                    "kind": "median_confirmation_cleared",
                    "message": (
                        f"Transient median spike in {key} cleared on confirmation rerun: "
                        f"pass1 median={pass1_med_str} ({pass1_med_reg_str}), "
                        f"confirm median={confirm_median:.4f} {unit} ({confirm_med_reg:+.1f}%) "
                        f"vs baseline median={base_median:.4f} {unit} (hard threshold={hard_pct:.1f}%)."
                    ),
                })
            else:
                reason = (
                    f"confirm {tail_label}={confirm_tail:.4f} {unit} ({confirm_tail_reg:+.1f}%, hard threshold={p95_hard_pct:.1f}%)"
                    if confirm_tail_breached and not confirm_med_breached and tail_label is not None and confirm_tail is not None
                    else f"confirm median={confirm_median:.4f} {unit} ({confirm_med_reg:+.1f}%, hard threshold={hard_pct:.1f}%)"
                )
                remaining_failures.append({
                    "key": key,
                    "kind": failure_kind,
                    "message": (
                        f"Confirmed hard median regression in {key}: "
                        f"pass1 median={pass1_med_str} ({pass1_med_reg_str}), "
                        f"{reason} vs baseline median={base_median:.4f} {unit}."
                    ),
                })
            continue

        is_p05 = failure_kind == "p05_regression"
        tail_label = "p05" if is_p05 else "p95"
        base_tail = base_p05 if is_p05 else base_p95
        if base_tail is None:
            remaining_failures.append(item)
            continue

        pass1_tail = row.get("actualP05" if is_p05 else "actualP95")
        pass1_tail_reg = row.get("p05RegressionPct" if is_p05 else "p95RegressionPct")

        confirm_tail = _optional_finite_float(confirm_rec.get(tail_label)) if isinstance(confirm_rec, dict) else None
        confirm_median = _optional_finite_float(confirm_rec.get("median")) if isinstance(confirm_rec, dict) else None
        if confirm_rec is None or confirm_tail is None or confirm_median is None:
            missing_label = "median" if (confirm_rec is not None and confirm_tail is not None and confirm_median is None) else tail_label
            remaining_failures.append({
                "key": key,
                "kind": failure_kind,
                "message": (
                    f"{item['message']} "
                    f"Confirmation rerun did not produce a {missing_label} report for {key}; keeping FAIL."
                ),
            })
            continue

        tail_noise_floor = resolve_noise_floor(
            base_tail,
            unit,
            metric_override=metric_min_abs_override,
            default_min_abs=default_min_abs,
            min_delta_abs_by_unit=unit_floors,
            min_delta_rel_cap=default_min_rel_cap,
            allow_uncapped=allow_uncapped,
        )
        median_noise_floor = resolve_noise_floor(
            base_median,
            unit,
            metric_override=metric_min_abs_override,
            default_min_abs=default_min_abs,
            min_delta_abs_by_unit=unit_floors,
            min_delta_rel_cap=default_min_rel_cap,
            allow_uncapped=allow_uncapped,
        )
        confirm_tail_abs_diff = abs(confirm_tail - base_tail)
        confirm_tail_reg = compute_regression_pct(confirm_tail, base_tail, direction)
        confirm_tail_delta = _raw_delta_pct(confirm_tail, base_tail)
        confirm_med_abs_diff = abs(confirm_median - base_median)
        confirm_med_reg = compute_regression_pct(confirm_median, base_median, direction)
        confirm_med_delta = _raw_delta_pct(confirm_median, base_median)

        row["confirmMedian"] = confirm_median
        row["confirmMedianDeltaPct"] = confirm_med_delta
        if is_p05:
            row["confirmP05"] = confirm_tail
            row["confirmP05DeltaPct"] = confirm_tail_delta
        else:
            row["confirmP95"] = confirm_tail
            row["confirmP95DeltaPct"] = confirm_tail_delta

        pass1_tail_str = f"{float(pass1_tail):.4f} {unit}".strip() if pass1_tail is not None else "n/a"
        pass1_reg_str = f"{float(pass1_tail_reg):+.1f}%" if pass1_tail_reg is not None else "n/a"

        confirm_tail_breached = confirm_tail_abs_diff >= tail_noise_floor and confirm_tail_reg >= p95_hard_pct
        confirm_med_breached = confirm_med_abs_diff >= median_noise_floor and confirm_med_reg >= hard_pct

        if not confirm_tail_breached and not confirm_med_breached:
            cleared_keys.add(key)
            warnings.append({
                "key": key,
                "kind": f"{tail_label}_confirmation_cleared",
                "message": (
                    f"Transient {tail_label} spike in {key} cleared on confirmation rerun: "
                    f"pass1 {tail_label}={pass1_tail_str} ({pass1_reg_str}), "
                    f"confirm {tail_label}={confirm_tail:.4f} {unit} ({confirm_tail_reg:+.1f}%) "
                    f"vs baseline {tail_label}={base_tail:.4f} {unit} (hard threshold={p95_hard_pct:.1f}%)."
                ),
            })
        else:
            reason = (
                f"confirm median={confirm_median:.4f} {unit} ({confirm_med_reg:+.1f}%, hard threshold={hard_pct:.1f}%)"
                if confirm_med_breached and not confirm_tail_breached
                else f"confirm {tail_label}={confirm_tail:.4f} {unit} ({confirm_tail_reg:+.1f}%, hard threshold={p95_hard_pct:.1f}%)"
            )
            remaining_failures.append({
                "key": key,
                "kind": failure_kind,
                "message": (
                    f"Confirmed hard {tail_label} regression in {key}: "
                    f"pass1 {tail_label}={pass1_tail_str} ({pass1_reg_str}), "
                    f"{reason} vs baseline {tail_label}={base_tail:.4f} {unit}."
                ),
            })

    comparison["failures"] = remaining_failures
    remaining_failure_keys = {item["key"] for item in remaining_failures}
    for key in cleared_keys:
        row = rows_by_key.get(key)
        if row is not None and key not in remaining_failure_keys:
            row["status"] = STATUS_WARN


apply_regression_confirmation = apply_p95_confirmation


def build_baseline_document(
    records: dict[str, dict[str, Any]],
    existing_baseline: dict[str, Any] | None = None,
    *,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    p95_soft_threshold_pct: float | None = None,
    p95_hard_threshold_pct: float | None = None,
    min_delta_abs: float | None = None,
    min_delta_rel_cap: float | None = None,
    min_samples: int | None = None,
    max_p95_to_median_ratio: float | None = None,
    provenance_workflow: str | None = None,
    provenance_run_id: str | None = None,
) -> dict[str, Any]:
    existing_defaults = existing_baseline.get("defaults", {}) if isinstance(existing_baseline, dict) else {}
    existing_benchmarks = existing_baseline.get("benchmarks", {}) if isinstance(existing_baseline, dict) else {}

    defaults = {
        "softThresholdPct": float(
            soft_threshold_pct
            if soft_threshold_pct is not None
            else existing_defaults.get("softThresholdPct", DEFAULT_SOFT_THRESHOLD_PCT)
        ),
        "hardThresholdPct": float(
            hard_threshold_pct
            if hard_threshold_pct is not None
            else existing_defaults.get("hardThresholdPct", DEFAULT_HARD_THRESHOLD_PCT)
        ),
        "p95SoftThresholdPct": float(
            p95_soft_threshold_pct
            if p95_soft_threshold_pct is not None
            else existing_defaults.get("p95SoftThresholdPct", DEFAULT_P95_SOFT_THRESHOLD_PCT)
        ),
        "p95HardThresholdPct": float(
            p95_hard_threshold_pct
            if p95_hard_threshold_pct is not None
            else existing_defaults.get("p95HardThresholdPct", DEFAULT_P95_HARD_THRESHOLD_PCT)
        ),
        "minDeltaAbs": float(
            min_delta_abs
            if min_delta_abs is not None
            else existing_defaults.get("minDeltaAbs", DEFAULT_MIN_DELTA_ABS)
        ),
        "minDeltaRelCap": float(
            min_delta_rel_cap
            if min_delta_rel_cap is not None
            else existing_defaults.get("minDeltaRelCap", DEFAULT_MIN_DELTA_REL_CAP)
        ),
        "minDeltaAbsByUnit": _merge_unit_floors(existing_defaults.get("minDeltaAbsByUnit")),
        "minSamples": int(
            min_samples
            if min_samples is not None
            else existing_defaults.get("minSamples", DEFAULT_MIN_SAMPLES)
        ),
    }
    resolved_max_spread = (
        float(max_p95_to_median_ratio)
        if max_p95_to_median_ratio is not None
        else (
            float(existing_defaults["maxP95ToMedianRatio"])
            if existing_defaults.get("maxP95ToMedianRatio") is not None
            else None
        )
    )
    if resolved_max_spread is not None:
        defaults["maxP95ToMedianRatio"] = resolved_max_spread

    commit_meta = {"sha": "local", "ref": "local", "timestampUtc": ""}
    for key in sorted(records.keys()):
        commit_meta = dict(records[key].get("commit", commit_meta))
        break
    if not is_valid_commit_sha(commit_meta.get("sha")):
        env_commit = _default_env_commit()
        if is_valid_commit_sha(env_commit.get("sha")):
            commit_meta = env_commit
    if not str(commit_meta.get("timestampUtc") or "").strip() and is_valid_commit_sha(commit_meta.get("sha")):
        commit_meta["timestampUtc"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    workflow_name = (
        (provenance_workflow or "").strip()
        or os.environ.get("GITHUB_WORKFLOW", "").strip()
    )
    run_id = (
        (provenance_run_id or "").strip()
        or os.environ.get("GITHUB_RUN_ID", "").strip()
    )
    if workflow_name:
        commit_meta["workflow"] = workflow_name
    if run_id:
        commit_meta["runId"] = run_id

    benchmarks: dict[str, dict[str, Any]] = {}
    for key in sorted(records.keys()):
        rec = records[key]
        entry: dict[str, Any] = {
            "suite": rec["suite"],
            "metric": rec["metric"],
            "unit": rec["unit"],
            "direction": rec["direction"],
            "sampleCount": rec["sampleCount"],
            "median": round(rec["median"], 6),
            **(
                {"p05": round(rec["p05"], 6)}
                if rec.get("p05") is not None
                else {}
            ),
            "p95": round(rec["p95"], 6),
        }
        prev = existing_benchmarks.get(key)
        if isinstance(prev, dict):
            for override_key in (
                "softThresholdPct",
                "hardThresholdPct",
                "p95SoftThresholdPct",
                "p95HardThresholdPct",
                "maxP95ToMedianRatio",
                "allowBimodalSpread",
                "tier",
                "allowUncappedNoiseFloor",
            ):
                if override_key in prev:
                    entry[override_key] = prev[override_key]
            if "minSamples" in prev:
                raw_prev_min_samples = prev["minSamples"]
                default_min_samples_val = int(defaults["minSamples"])
                if (
                    isinstance(raw_prev_min_samples, int)
                    and not isinstance(raw_prev_min_samples, bool)
                    and raw_prev_min_samples >= MIN_ENTRY_MIN_SAMPLES
                    and (
                        raw_prev_min_samples > default_min_samples_val
                        or int(rec["sampleCount"]) < default_min_samples_val
                    )
                ):
                    entry["minSamples"] = raw_prev_min_samples
            if "minDeltaAbs" in prev:
                allow_uncapped = bool(prev.get("allowUncappedNoiseFloor", False))
                prev_floor = float(prev["minDeltaAbs"])
                entry_median = float(entry["median"])
                if allow_uncapped or entry_median == 0.0:
                    entry["minDeltaAbs"] = prev["minDeltaAbs"]
                else:
                    rel_cap = float(defaults["minDeltaRelCap"])
                    entry_soft = float(entry.get("softThresholdPct", defaults["softThresholdPct"]))
                    soft_abs = abs(entry_median) * (entry_soft / 100.0)
                    exceeds_rel_cap = rel_cap > 0.0 and prev_floor > abs(entry_median) * rel_cap
                    blinds_soft = prev_floor > 0.0 and prev_floor >= soft_abs
                    if not exceeds_rel_cap and not blinds_soft:
                        entry["minDeltaAbs"] = prev["minDeltaAbs"]
        if "tier" not in entry:
            metric_parts = str(rec["metric"]).split(".")
            if (
                len(metric_parts) == 3
                and metric_parts[1] in ALL_VIEWPORT_RENDERER_TRACE_METRICS
            ):
                case_name, _metric_name, pct_name = metric_parts
                for sibling_pct in (pct_name, "P50"):
                    sibling_key = f"{rec['suite']}::{case_name}.frameDurationCpuMs.{sibling_pct}"
                    sibling_entry = existing_benchmarks.get(sibling_key)
                    if isinstance(sibling_entry, dict) and "tier" in sibling_entry:
                        entry["tier"] = sibling_entry["tier"]
                        break
        benchmarks[key] = entry

    commit_meta["benchmarksSha256"] = compute_benchmarks_digest(benchmarks)

    out_doc: dict[str, Any] = {
        "schemaVersion": SCHEMA_VERSION,
    }
    if isinstance(existing_baseline, dict):
        for meta_key in ("environment", "notes"):
            if isinstance(existing_baseline.get(meta_key), str) and existing_baseline[meta_key].strip():
                out_doc[meta_key] = existing_baseline[meta_key]
    if _covers_canonical_workload_tiers(records, existing_baseline=existing_baseline):
        out_doc["workloadContract"] = build_canonical_workload_contract()
    out_doc["defaults"] = defaults
    out_doc["commit"] = commit_meta
    out_doc["benchmarks"] = benchmarks
    return out_doc


def emit_annotations(
    warnings: list[dict[str, str]],
    failures: list[dict[str, str]],
    parse_errors: list[dict[str, str]],
    stream=None,
    *,
    downgrade_regression_errors: bool = False,
    downgrade_missing_errors: bool = False,
) -> None:
    out = stream or sys.stdout
    for err in parse_errors:
        title = escape_annotation_property(os.path.basename(err["file"]))
        body = escape_annotation_value(err["message"])
        print(f"::error title={title}::{body}", file=out)
    for item in failures:
        title = escape_annotation_property(item["key"])
        body = escape_annotation_value(item["message"])
        kind = item.get("kind")
        is_downgraded = (
            (downgrade_regression_errors and kind in REGRESSION_FAILURE_KINDS)
            or (downgrade_missing_errors and kind == "missing")
        )
        level = "warning" if is_downgraded else "error"
        print(f"::{level} title={title}::{body}", file=out)
    for item in warnings:
        title = escape_annotation_property(item["key"])
        body = escape_annotation_value(item["message"])
        print(f"::warning title={title}::{body}", file=out)


def _fmt_num(val: float | None, unit: str) -> str:
    if val is None:
        return "—"
    if abs(val) >= 100.0:
        return f"{val:.2f} {unit}".strip()
    if abs(val) >= 1.0:
        return f"{val:.3f} {unit}".strip()
    return f"{val:.4f} {unit}".strip()


def render_markdown(
    comparison: dict[str, Any],
    parse_errors: list[dict[str, str]],
    file_count: int,
    *,
    title: str = "JVM Benchmark Report",
    baseline_path: str = "",
    write_baseline_path: str = "",
    step_outcome: str = "",
) -> str:
    rows = comparison["rows"]
    warnings = comparison["warnings"]
    failures = comparison["failures"]
    defaults = comparison["defaults"]

    normalized_outcome = (step_outcome or "").strip().lower()
    upstream_failed = bool(normalized_outcome) and normalized_outcome != "success"

    display_rows = (
        [row for row in rows if row.get("status") != STATUS_MISSING]
        if upstream_failed
        else rows
    )
    display_failures = (
        [item for item in failures if item.get("kind") != "missing"]
        if upstream_failed
        else failures
    )

    lines = [f"## {title}", ""]

    if upstream_failed:
        overall = f"SKIPPED (upstream benchmark step outcome: {normalized_outcome})"
    elif parse_errors or failures:
        overall = f"FAILED ({len(failures)} regression/missing, {len(parse_errors)} parse error(s))"
    elif warnings:
        overall = f"WARN ({len(warnings)} soft regression(s))"
    elif file_count == 0:
        overall = "FAILED (no benchmark JSON reports found)"
    else:
        overall = "PASSED"

    lines.append(f"**Status:** `{overall}`")
    spread_clause = (
        f", max p95/median spread `{defaults['maxP95ToMedianRatio']:.2f}x`"
        if defaults.get("maxP95ToMedianRatio") is not None
        else ""
    )
    lines.append(
        f"**Thresholds:** median soft `+{defaults['softThresholdPct']:.0f}%` / hard `+{defaults['hardThresholdPct']:.0f}%`, "
        f"p95 soft `+{defaults['p95SoftThresholdPct']:.0f}%` / hard `+{defaults['p95HardThresholdPct']:.0f}%`, "
        f"min samples `{defaults['minSamples']}`{spread_clause}, "
        f"noise floor `unit-aware (cap {defaults['minDeltaRelCap'] * 100:.0f}% of baseline)`"
    )
    if baseline_path:
        lines.append(f"**Baseline:** `{baseline_path}`")
    timing_modes = sorted({str(row["timingMode"]) for row in display_rows if row.get("timingMode")})
    if timing_modes:
        lines.append(f"**Frame Timing Mode:** {', '.join(f'`{m}`' for m in timing_modes)}")
    if write_baseline_path and not upstream_failed:
        lines.append(f"**Refreshed baseline candidate written to:** `{write_baseline_path}`")
    cpu_fallback_cases = sorted({
        row["metric"].split(".", 1)[0]
        for row in display_rows
        if row.get("timingSource") == "cpu_only_fallback"
    })
    sf_cases = sorted({
        row["metric"].split(".", 1)[0]
        for row in display_rows
        if row.get("timingSource") == "surfaceflinger_frametimeline"
    })
    if cpu_fallback_cases:
        lines.append(
            f"**Frame Timing Source:** `cpu_only_fallback` (SurfaceFlinger FrameTimeline unavailable; "
            f"GPU/presentation latency excluded) for {len(cpu_fallback_cases)} case(s): "
            f"{', '.join(f'`{c}`' for c in cpu_fallback_cases)}"
        )
    elif sf_cases:
        lines.append(
            f"**Frame Timing Source:** `surfaceflinger_frametimeline` "
            f"(GPU and presentation latency included) for {len(sf_cases)} case(s)."
        )
    lines.append("")

    unbaselined_renderer_trace_keys = list(
        comparison.get("unbaselinedRendererTraceKeys") or []
    )
    if not unbaselined_renderer_trace_keys and baseline_path:
        unbaselined_renderer_trace_keys = [
            str(row["key"])
            for row in display_rows
            if row.get("status") == STATUS_NEW
            and _is_viewport_renderer_trace_metric(str(row.get("metric") or ""))
        ]
    if not upstream_failed and unbaselined_renderer_trace_keys:
        observed_trace_metrics = [
            metric_name
            for metric_name in ALL_VIEWPORT_RENDERER_TRACE_METRICS
            if any(
                metric_name in key.split("::", 1)[-1].split(".")
                for key in unbaselined_renderer_trace_keys
            )
        ]
        metric_list = ", ".join(f"`{m}`" for m in observed_trace_metrics)
        lines.append("> [!WARNING]")
        lines.append(
            f"> **Unbaselined renderer trace metrics (`STATUS_NEW`):** "
            f"{len(unbaselined_renderer_trace_keys)} viewport renderer trace entry/entries "
            f"({metric_list}) were reported as `STATUS_NEW` against the committed baseline and "
            f"are not currently regression-gated. Promote calibrated baselines via "
            f"`.github/workflows/promote-device-baselines.yml` (`emulator-macrobenchmark` / "
            f"`physical`) to activate `--fail-on-new`."
        )
        lines.append("")

    if upstream_failed:
        if file_count == 0 or not display_rows:
            lines.append(
                f"Baseline comparison was skipped because the upstream benchmark step ended with outcome "
                f"`{normalized_outcome}` and produced no benchmark results."
            )
            lines.append("")
        else:
            lines.append(
                f"Baseline comparison was skipped because the upstream benchmark step ended with outcome "
                f"`{normalized_outcome}`. Partial benchmark results collected before failure are listed below "
                f"(missing baseline cases omitted):"
            )
            lines.append("")
            lines.extend([
                "| Suite | Metric | Samples | Baseline | Median | Delta | Baseline p95 | p95 | p95 Delta | Status |",
                "| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |",
            ])
            for row in display_rows:
                unit = row["unit"]
                base_str = _fmt_num(row["baselineMedian"], unit)
                med_str = _fmt_num(row["actualMedian"], unit)
                delta_str = f"{row['deltaPct']:+.1f}%" if row["deltaPct"] is not None else "—"
                base_p95_str = _fmt_num(row.get("baselineP95"), unit)
                p95_str = _fmt_num(row["actualP95"], unit)
                p95_delta_str = f"{row['p95DeltaPct']:+.1f}%" if row.get("p95DeltaPct") is not None else "—"
                lines.append(
                    f"| `{row['suite']}` | `{row['metric']}` | {row['sampleCount']} "
                    f"| {base_str} | {med_str} | {delta_str} "
                    f"| {base_p95_str} | {p95_str} | {p95_delta_str} | **{row['status']}** |"
                )
            lines.append("")
    elif file_count == 0:
        lines.append("No JSON benchmark reports were found in the configured report directories.")
        lines.append("")
    else:
        lines.extend([
            "| Suite | Metric | Samples | Baseline | Median | Delta | Baseline p95 | p95 | p95 Delta | Status |",
            "| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |",
        ])
        for row in display_rows:
            unit = row["unit"]
            base_str = _fmt_num(row["baselineMedian"], unit)
            med_str = _fmt_num(row["actualMedian"], unit)
            delta_str = f"{row['deltaPct']:+.1f}%" if row["deltaPct"] is not None else "—"
            base_p95_str = _fmt_num(row.get("baselineP95"), unit)
            p95_str = _fmt_num(row["actualP95"], unit)
            p95_delta_str = f"{row['p95DeltaPct']:+.1f}%" if row.get("p95DeltaPct") is not None else "—"
            lines.append(
                f"| `{row['suite']}` | `{row['metric']}` | {row['sampleCount']} "
                f"| {base_str} | {med_str} | {delta_str} "
                f"| {base_p95_str} | {p95_str} | {p95_delta_str} | **{row['status']}** |"
            )
        lines.append("")

    if parse_errors:
        lines.append("### JSON Parse Errors")
        lines.append("")
        for err in parse_errors:
            lines.append(f"- `{err['file']}`: {err['message']}")
        lines.append("")

    if display_failures:
        lines.append("### Hard Regressions & Missing Benchmarks")
        lines.append("")
        for item in display_failures:
            lines.append(f"- **`{item['key']}`**: {item['message']}")
        lines.append("")

    if warnings:
        lines.append("### Soft Threshold Warnings")
        lines.append("")
        for item in warnings:
            lines.append(f"- **`{item['key']}`**: {item['message']}")
        lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def build_arg_parser() -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(
        description="Compare structured JSON JVM benchmark reports against a versioned baseline."
    )
    ap.add_argument(
        "--title",
        default="JVM Benchmark Report",
        help="Markdown heading for the step summary section.",
    )
    ap.add_argument(
        "--results-dir",
        "--results",
        dest="results",
        action="append",
        default=[],
        help="Directory, JSON file, or glob pattern to scan (may be repeated).",
    )
    ap.add_argument(
        "paths",
        nargs="*",
        help="Optional positional JSON report directories, files, or glob patterns.",
    )
    ap.add_argument(
        "--baseline",
        default="",
        help="Optional path to versioned benchmark baseline JSON file.",
    )
    ap.add_argument(
        "--validate-baseline",
        default="",
        help="Validate a versioned benchmark baseline JSON file without benchmark report inputs and exit.",
    )
    ap.add_argument(
        "--check-refresh-workflow",
        default="",
        help="When used with --validate-baseline, verify baseline defaults match the given baseline-refresh workflow.",
    )
    ap.add_argument(
        "--require-commit",
        action="store_true",
        help="Require a valid 40-character hexadecimal Git commit SHA in baseline commit.sha.",
    )
    ap.add_argument(
        "--require-run-provenance",
        action="store_true",
        help="When used with --validate-baseline, require commit.workflow, commit.runId, and 40-char commit.sha.",
    )
    ap.add_argument(
        "--require-max-spread",
        action="store_true",
        help="When used with --validate-baseline, require defaults.maxP95ToMedianRatio to be configured.",
    )
    ap.add_argument(
        "--require-renderer-trace-baselines",
        action="store_true",
        help=(
            "When used with --validate-baseline, require every viewport case in a macrobenchmark "
            "baseline to define rendererFrameDurationMs, rendererRenderDurationMs, and "
            "rendererGpuSubmitSwapDurationMs across P50, P95, and P99."
        ),
    )
    ap.add_argument(
        "--require-scene-rez-baselines",
        action="store_true",
        help=(
            "When used with --validate-baseline, require SceneRezBenchmark cases (including "
            "warm WarmLogin and WarmReturnTeleport cases) in a macrobenchmark baseline and "
            "require every SceneRezBenchmark case to define timeToFirst3DFrameMs, sceneRez90Ms, "
            "and sceneRez100Ms."
        ),
    )
    ap.add_argument(
        "--warn-on-spread",
        action="store_true",
        help=(
            "When used with --validate-baseline, emit ::warning annotations for entries "
            "exceeding maxP95ToMedianRatio instead of failing validation (intended for "
            "nightly candidate refresh artifacts only)."
        ),
    )
    ap.add_argument(
        "--provenance-workflow",
        default="",
        help="Source workflow name to record in commit.workflow when using --write-baseline.",
    )
    ap.add_argument(
        "--provenance-run-id",
        default="",
        help="GitHub Actions run ID to record in commit.runId when using --write-baseline.",
    )
    ap.add_argument(
        "--suite",
        dest="suites",
        action="append",
        default=[],
        help="Optional suite/profile name filter (may be repeated) to scope baseline comparison.",
    )
    ap.add_argument(
        "--soft-threshold-pct",
        type=float,
        default=None,
        help="Override default soft warning regression threshold percentage.",
    )
    ap.add_argument(
        "--hard-threshold-pct",
        type=float,
        default=None,
        help="Override default hard failure regression threshold percentage.",
    )
    ap.add_argument(
        "--p95-soft-threshold-pct",
        type=float,
        default=None,
        help="Override default p95 soft warning regression threshold percentage.",
    )
    ap.add_argument(
        "--p95-hard-threshold-pct",
        type=float,
        default=None,
        help="Override default p95 hard failure regression threshold percentage.",
    )
    ap.add_argument(
        "--min-delta-abs",
        type=float,
        default=None,
        help="Override default minimum absolute delta required before flagging regressions.",
    )
    ap.add_argument(
        "--min-delta-rel-cap",
        type=float,
        default=None,
        help="Override maximum relative fraction of baseline for the default noise floor.",
    )
    ap.add_argument(
        "--min-samples",
        type=int,
        default=None,
        help="Override minimum required sampleCount per benchmark metric.",
    )
    ap.add_argument(
        "--max-p95-to-median-ratio",
        type=float,
        default=None,
        help="Override maximum allowed p95-to-median spread ratio per benchmark metric.",
    )
    ap.add_argument(
        "--write-baseline",
        default="",
        help="Write a refreshed baseline JSON document from the discovered reports to this path.",
    )
    ap.add_argument(
        "--write-p95-rerun-suites",
        "--write-regression-rerun-suites",
        dest="write_p95_rerun_suites",
        default="",
        help=(
            "Write sorted suite names (one per line) to this path when hard failures are "
            "exclusively hard regressions (median, p95, or p05) with zero missing/unbaselined "
            "metrics or parse errors; otherwise write an empty file."
        ),
    )
    ap.add_argument(
        "--write-spread-rerun-suites",
        default="",
        help=(
            "Write sorted suite names (one per line) to this path when candidate entries breach "
            "maxP95ToMedianRatio without allowBimodalSpread; otherwise write an empty file."
        ),
    )
    ap.add_argument(
        "--confirm-results-dir",
        dest="confirm_results",
        action="append",
        default=[],
        help=(
            "Directory, JSON file, or glob pattern containing targeted confirmation rerun "
            "reports (may be repeated). Clears pass-1 median or tail hard regression failures "
            "to WARN only when the confirmation pass passes both median and tail hard thresholds."
        ),
    )
    ap.add_argument(
        "--merge-results-dir",
        dest="merge_results",
        action="append",
        default=[],
        help=(
            "Directory, JSON file, or glob pattern containing targeted rerun reports (may be "
            "repeated). Replaces only matching suite records before comparison and candidate "
            "baseline generation."
        ),
    )
    ap.add_argument(
        "--tier",
        choices=("pr", "full"),
        default=None,
        help="Optional baseline tier filter ('pr' skips missing 'full'-only baseline entries; default requires all).",
    )
    ap.add_argument(
        "--require-gpu-backed",
        action="store_true",
        help="Fail if any frame-timing benchmark falls back to CPU-only timing instead of SurfaceFlinger FrameTimeline.",
    )
    ap.add_argument(
        "--fail-on-new",
        action="store_true",
        help="Treat reported benchmark metrics absent from the baseline file as hard failures instead of non-failing STATUS_NEW.",
    )
    ap.add_argument(
        "--strict-pending-calibration",
        action="store_true",
        help=(
            "Enforce bounded workloadContract.pendingCalibration expiry (valid ISO-8601 UTC "
            "createdAtUtc and expiresAtUtc within the allowed window) during --validate-baseline, "
            "and when used with --fail-on-new reject unbaselined suites instead of downgrading to "
            "a warning if pendingCalibration exceeds the bounded staleness window or lacks an "
            "active canonical promotion target."
        ),
    )
    ap.add_argument(
        "--max-pending-calibration-age-days",
        type=float,
        default=None,
        help=(
            "Maximum allowed window/age in days for workloadContract.pendingCalibration during "
            "--validate-baseline and --fail-on-new (implies --strict-pending-calibration; "
            f"default {DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS:.0f} days when "
            "--strict-pending-calibration is set)."
        ),
    )
    ap.add_argument(
        "--fail-on-new-renderer-traces",
        action="store_true",
        help=(
            "Treat unbaselined 3D viewport renderer trace metrics (rendererFrameDurationMs, "
            "rendererRenderDurationMs, rendererGpuSubmitSwapDurationMs) or viewport cases "
            "omitting renderer trace baselines as hard failures."
        ),
    )
    ap.add_argument(
        "--check-suites-root",
        default="",
        help=(
            "Repository root directory to scan for `*/src/benchmarkTest/kotlin/**/*BenchmarkTest.kt` "
            "suites. Fails if any suite omits BenchmarkReporter or produces no JSON report/baseline entry."
        ),
    )
    ap.add_argument(
        "--no-fail-on-regression",
        action="store_true",
        help=(
            "Do not exit non-zero on median, p95, or p05 regression failures and downgrade "
            "their annotations to warnings (missing benchmarks, missing renderer trace metrics, "
            "CPU-only fallback rejections, and parse errors still fail)."
        ),
    )
    ap.add_argument(
        "--require-static-benchmark-metrics",
        action="store_true",
        help="Require literal metric coverage when validating a freshly measured JVM candidate with --check-suites-root. Enable for committed baselines only after reviewed promotion.",
    )
    ap.add_argument(
        "--allow-missing-metrics",
        action="store_true",
        help=(
            "Do not exit non-zero on missing baseline benchmark cases and downgrade "
            "their annotations to warnings (refresh-mode flag for renamed or removed "
            "benchmarks; normal verification runs must omit this flag)."
        ),
    )
    ap.add_argument(
        "--step-outcome",
        default="",
        help="Optional GitHub Actions step outcome label (e.g. success, failure, skipped).",
    )
    ap.add_argument(
        "--summary-file",
        default=os.environ.get("GITHUB_STEP_SUMMARY", ""),
        help="Path to append Markdown summary (defaults to $GITHUB_STEP_SUMMARY).",
    )
    return ap


def main(argv: list[str] | None = None) -> int:
    ap = build_arg_parser()
    args = ap.parse_args(argv)

    if args.max_pending_calibration_age_days is not None and (
        not math.isfinite(args.max_pending_calibration_age_days)
        or args.max_pending_calibration_age_days < 0.0
    ):
        ap.error("--max-pending-calibration-age-days must be a non-negative finite number.")

    if args.validate_baseline:
        spread_warnings: list[dict[str, str]] | None = [] if args.warn_on_spread else None
        workload_contract_warnings: list[dict[str, str]] = []
        try:
            baseline_doc = load_baseline(
                args.validate_baseline,
                require_commit=True,
                require_run_provenance=args.require_run_provenance,
                require_max_spread=args.require_max_spread,
                require_renderer_trace_baselines=args.require_renderer_trace_baselines,
                require_scene_rez_baselines=args.require_scene_rez_baselines,
                spread_warnings=spread_warnings,
                workload_contract_warnings=workload_contract_warnings,
                strict_pending_calibration=args.strict_pending_calibration,
                max_pending_calibration_age_days=args.max_pending_calibration_age_days,
            )
            assert baseline_doc is not None
            if args.check_refresh_workflow:
                validate_baseline_workflow_alignment(
                    baseline_doc,
                    args.check_refresh_workflow,
                    baseline_source=args.validate_baseline,
                )
            if args.check_suites_root:
                suite_errors = validate_benchmark_suite_completeness(
                    args.check_suites_root,
                    baseline_doc=baseline_doc,
                    require_static_metrics=args.require_static_benchmark_metrics,
                )
                if suite_errors:
                    details = "; ".join(f"{e['file']}: {e['message']}" for e in suite_errors)
                    raise ValueError(f"Benchmark suite completeness check failed: {details}")
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(f"Baseline validation failed for {args.validate_baseline}: {exc}", file=sys.stderr)
            return 1
        if spread_warnings:
            for item in spread_warnings:
                title = escape_annotation_property(item["key"])
                body = escape_annotation_value(item["message"])
                print(f"::warning title={title}::{body}")
        if workload_contract_warnings:
            for item in workload_contract_warnings:
                title = escape_annotation_property(item["key"])
                body = escape_annotation_value(item["message"])
                print(f"::warning title={title}::{body}")
        extra = (
            f", aligned with {args.check_refresh_workflow}"
            if args.check_refresh_workflow
            else ""
        )
        warn_suffix = (
            f", {len(spread_warnings)} spread warning(s)"
            if spread_warnings
            else ""
        )
        print(
            f"[report_benchmarks] OK: validated {args.validate_baseline} "
            f"({len(baseline_doc['benchmarks'])} benchmark case(s), "
            f"schemaVersion={baseline_doc['schemaVersion']}{extra}{warn_suffix})."
        )
        return 0

    result_inputs = list(args.results) + list(args.paths)
    records, parse_errors, file_count = parse_benchmark_reports(result_inputs)

    normalized_step_outcome = (args.step_outcome or "").strip().lower()
    upstream_failed = bool(normalized_step_outcome) and normalized_step_outcome != "success"

    if args.merge_results and not upstream_failed:
        merge_records, merge_parse_errors, _ = parse_benchmark_reports(list(args.merge_results))
        parse_errors.extend(merge_parse_errors)
        records = merge_rerun_suite_records(records, merge_records)

    baseline_data: dict[str, Any] | None = None
    workload_contract_warnings: list[dict[str, str]] = []
    if args.baseline:
        try:
            baseline_data = load_baseline(
                args.baseline,
                workload_contract_warnings=workload_contract_warnings,
            )
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            parse_errors.append({"file": args.baseline, "message": str(exc)})

    if args.max_pending_calibration_age_days is not None and (
        not math.isfinite(args.max_pending_calibration_age_days)
        or args.max_pending_calibration_age_days < 0.0
    ):
        ap.error("--max-pending-calibration-age-days must be a non-negative finite number.")

    comparison = compare_against_baseline(
        records,
        baseline_data,
        soft_threshold_pct=args.soft_threshold_pct,
        hard_threshold_pct=args.hard_threshold_pct,
        p95_soft_threshold_pct=args.p95_soft_threshold_pct,
        p95_hard_threshold_pct=args.p95_hard_threshold_pct,
        min_delta_abs=args.min_delta_abs,
        min_delta_rel_cap=args.min_delta_rel_cap,
        min_samples=args.min_samples,
        max_p95_to_median_ratio=args.max_p95_to_median_ratio,
        tier=args.tier,
        suites=args.suites,
        require_gpu_backed=args.require_gpu_backed,
        fail_on_new=args.fail_on_new,
        fail_on_new_renderer_traces=args.fail_on_new_renderer_traces,
        strict_pending_calibration=args.strict_pending_calibration,
        max_pending_calibration_age_days=args.max_pending_calibration_age_days,
    )

    if args.check_suites_root and not upstream_failed and not args.suites:
        reported_suites = {str(rec.get("suite") or "").strip() for rec in records.values()}
        parse_errors.extend(
            validate_benchmark_suite_completeness(
                args.check_suites_root,
                reported_suites=reported_suites,
            )
        )
    if args.confirm_results and not upstream_failed:
        confirm_records, confirm_parse_errors, _ = parse_benchmark_reports(list(args.confirm_results))
        parse_errors.extend(confirm_parse_errors)
        apply_p95_confirmation(
            comparison,
            confirm_records,
            baseline_data,
            hard_threshold_pct=args.hard_threshold_pct,
            p95_hard_threshold_pct=args.p95_hard_threshold_pct,
            min_delta_abs=args.min_delta_abs,
            min_delta_rel_cap=args.min_delta_rel_cap,
        )

    if args.write_p95_rerun_suites:
        rerun_suites = (
            []
            if upstream_failed
            else extract_p95_only_rerun_suites(comparison, parse_errors, file_count)
        )
        rerun_parent = os.path.dirname(os.path.abspath(args.write_p95_rerun_suites))
        if rerun_parent:
            os.makedirs(rerun_parent, exist_ok=True)
        with open(args.write_p95_rerun_suites, "w", encoding="utf-8") as fh:
            if rerun_suites:
                fh.write("\n".join(rerun_suites) + "\n")

    if args.write_spread_rerun_suites:
        spread_rerun_suites = (
            []
            if upstream_failed
            else extract_spread_rerun_suites(
                records,
                existing_baseline=baseline_data,
                max_p95_to_median_ratio=args.max_p95_to_median_ratio,
                parse_errors=parse_errors,
                file_count=file_count,
            )
        )
        spread_parent = os.path.dirname(os.path.abspath(args.write_spread_rerun_suites))
        if spread_parent:
            os.makedirs(spread_parent, exist_ok=True)
        with open(args.write_spread_rerun_suites, "w", encoding="utf-8") as fh:
            if spread_rerun_suites:
                fh.write("\n".join(spread_rerun_suites) + "\n")

    if args.write_baseline and records and not upstream_failed:
        out_doc = build_baseline_document(
            records,
            existing_baseline=baseline_data,
            soft_threshold_pct=args.soft_threshold_pct,
            hard_threshold_pct=args.hard_threshold_pct,
            p95_soft_threshold_pct=args.p95_soft_threshold_pct,
            p95_hard_threshold_pct=args.p95_hard_threshold_pct,
            min_delta_abs=args.min_delta_abs,
            min_delta_rel_cap=args.min_delta_rel_cap,
            min_samples=args.min_samples,
            max_p95_to_median_ratio=args.max_p95_to_median_ratio,
            provenance_workflow=args.provenance_workflow or None,
            provenance_run_id=args.provenance_run_id or None,
        )
        out_parent = os.path.dirname(os.path.abspath(args.write_baseline))
        if out_parent:
            os.makedirs(out_parent, exist_ok=True)
        with open(args.write_baseline, "w", encoding="utf-8") as fh:
            json.dump(out_doc, fh, indent=2, sort_keys=False)
            fh.write("\n")

    if not upstream_failed:
        emit_annotations(
            comparison["warnings"] + workload_contract_warnings,
            comparison["failures"],
            parse_errors,
            downgrade_regression_errors=args.no_fail_on_regression,
            downgrade_missing_errors=args.allow_missing_metrics,
        )

    markdown = render_markdown(
        comparison,
        parse_errors,
        file_count,
        title=args.title,
        baseline_path=args.baseline,
        write_baseline_path="" if upstream_failed else args.write_baseline,
        step_outcome=normalized_step_outcome,
    )

    if args.summary_file:
        summary_parent = os.path.dirname(os.path.abspath(args.summary_file))
        if summary_parent:
            os.makedirs(summary_parent, exist_ok=True)
        with open(args.summary_file, "a", encoding="utf-8") as fh:
            fh.write(markdown)
    else:
        print(markdown)

    if upstream_failed:
        return 0
    if file_count == 0 or parse_errors:
        return 1
    if comparison["failures"]:
        exempt_kinds: set[str] = set()
        if args.no_fail_on_regression:
            exempt_kinds.update(REGRESSION_FAILURE_KINDS)
        if args.allow_missing_metrics:
            exempt_kinds.add("missing")
        has_blocking_failure = any(
            item.get("kind") not in exempt_kinds
            for item in comparison["failures"]
        )
        if has_blocking_failure:
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
