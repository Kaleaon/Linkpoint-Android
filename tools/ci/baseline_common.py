#!/usr/bin/env python3
"""Shared baseline validation, provenance, CLI orchestration, and hardware soak fidelity
helpers for instrumentation soak CI scripts (`report_pss_soak.py` and
`verify_thermal_stability_report.py`).

Uses only the Python standard library and works with `permissions: contents: read`.
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
import re
import sys
from typing import Any, Callable, Sequence

_CI_DIR = os.path.dirname(os.path.abspath(__file__))
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)
from strict_json import (
    is_valid_run_id,
    load_json_strict,
    require_valid_commit_sha,
)

SCHEMA_VERSION = 1
DEFAULT_DEVICE_PROFILE = "pixel6Api34Atd"
DEFAULT_GPU_MODE = "swiftshader_indirect"
DEFAULT_MIN_DELTA_REL_CAP = 0.08
DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS = 14.0
MAX_UNCAPPED_NOISE_FLOOR_REL_CAP = 1.0
HARDWARE_SOAK_CLASSIFICATION = "hardware_soak"
EMULATOR_FUNCTIONAL_CLASSIFICATION = "emulator_functional"
EMULATOR_SHORTCUT_VIEWPORT_PX = 512
CANONICAL_WORKLOADS_MANIFEST_REPO_PATH = "tools/ci/canonical_workloads.json"
CANONICAL_WORKLOADS_PATH = os.path.join(_CI_DIR, "canonical_workloads.json")
_SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")


def _canonical_sha256_hex(obj: Any) -> str:
    encoded = json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=True).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def load_canonical_workload_contract(
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> dict[str, Any]:
    """Load tools/ci/canonical_workloads.json and compute deterministic manifest and tier hashes."""
    data = load_json_strict(manifest_path)
    if not isinstance(data, dict):
        raise ValueError(f"Canonical workload manifest {manifest_path!r} must be a JSON object")
    schema_version = data.get("schemaVersion")
    if not isinstance(schema_version, int) or isinstance(schema_version, bool):
        raise ValueError(f"Canonical workload manifest {manifest_path!r} has invalid schemaVersion {schema_version!r}")
    tiers = data.get("tiers")
    if not isinstance(tiers, list) or not tiers:
        raise ValueError(f"Canonical workload manifest {manifest_path!r} must define a non-empty 'tiers' list")
    tier_fingerprints: dict[str, str] = {}
    for tier in tiers:
        if not isinstance(tier, dict) or not isinstance(tier.get("id"), str) or not tier["id"].strip():
            raise ValueError(f"Canonical workload manifest {manifest_path!r} contains a tier missing string 'id'")
        tier_id = tier["id"].strip()
        tier_fingerprints[tier_id] = _canonical_sha256_hex(tier)
    return {
        "manifest": CANONICAL_WORKLOADS_MANIFEST_REPO_PATH,
        "schemaVersion": schema_version,
        "manifestSha256": _canonical_sha256_hex(data),
        "tierFingerprints": tier_fingerprints,
    }


def build_baseline_workload_contract(
    required_tiers: Sequence[str],
    *,
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> dict[str, Any]:
    """Build a fresh baseline workloadContract aligned to the current canonical manifest."""
    canonical = load_canonical_workload_contract(manifest_path)
    tier_fingerprints: dict[str, str] = {}
    for tier_id in required_tiers:
        if tier_id not in canonical["tierFingerprints"]:
            raise ValueError(f"Unknown canonical workload tier {tier_id!r} in {manifest_path!r}")
        tier_fingerprints[tier_id] = canonical["tierFingerprints"][tier_id]
    return {
        "manifest": canonical["manifest"],
        "schemaVersion": canonical["schemaVersion"],
        "manifestSha256": canonical["manifestSha256"],
        "tierFingerprints": tier_fingerprints,
    }


def build_report_workload_contract(
    tier_id: str,
    *,
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> dict[str, Any]:
    """Build a report workloadContract object for a single canonical workload tier."""
    canonical = load_canonical_workload_contract(manifest_path)
    if tier_id not in canonical["tierFingerprints"]:
        raise ValueError(f"Unknown canonical workload tier {tier_id!r} in {manifest_path!r}")
    return {
        "manifest": canonical["manifest"],
        "schemaVersion": canonical["schemaVersion"],
        "tierId": tier_id,
        "manifestSha256": canonical["manifestSha256"],
        "tierFingerprint": canonical["tierFingerprints"][tier_id],
    }


def _require_sha256_hex(value: Any, context: str) -> str:
    if not isinstance(value, str) or not _SHA256_HEX_RE.match(value):
        raise ValueError(f"{context} must be a 64-character lowercase SHA-256 hex digest (got {value!r})")
    return value


def _is_valid_sha256_hex(value: Any) -> bool:
    return isinstance(value, str) and bool(_SHA256_HEX_RE.match(value))


def parse_utc_timestamp(raw: Any) -> datetime | None:
    """Parse an ISO-8601 UTC timestamp ('Z' or '+00:00') into a timezone-aware UTC datetime."""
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


def get_pending_uncalibrated_tiers(baseline: dict[str, Any] | None) -> set[str]:
    """Return canonical tier IDs listed in pendingCalibration.targetTierFingerprints and absent from tierFingerprints."""
    if not isinstance(baseline, dict):
        return set()
    contract = baseline.get("workloadContract")
    if not isinstance(contract, dict):
        return set()
    calibrated_tiers = (
        {str(tier_id).strip() for tier_id in contract["tierFingerprints"].keys() if str(tier_id).strip()}
        if isinstance(contract.get("tierFingerprints"), dict)
        else set()
    )
    pending = contract.get("pendingCalibration")
    if not isinstance(pending, dict):
        return set()
    target_tiers = pending.get("targetTierFingerprints")
    if not isinstance(target_tiers, dict):
        return set()
    return {
        str(tier_id).strip()
        for tier_id in target_tiers.keys()
        if str(tier_id).strip() and str(tier_id).strip() not in calibrated_tiers
    }


def evaluate_pending_calibration_strict(
    baseline: dict[str, Any],
    tier_id: str,
    *,
    max_age_days: float = DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
    now_utc: datetime | None = None,
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> str | None:
    """Return a failure reason if workloadContract.pendingCalibration is stale or lacks an active promotion target.

    Mirrors ``_evaluate_pending_calibration_strict`` in ``tools/ci/report_benchmarks.py``.
    """
    contract = baseline.get("workloadContract")
    pending = contract.get("pendingCalibration") if isinstance(contract, dict) else None
    if not isinstance(pending, dict):
        return "workloadContract.pendingCalibration is missing or not an object"

    reason = str(pending.get("reason") or "").strip()
    if not reason:
        return "workloadContract.pendingCalibration lacks a non-empty 'reason'"

    target_manifest_sha = pending.get("targetManifestSha256")
    if not _is_valid_sha256_hex(target_manifest_sha):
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

    target_tier_sha = target_tiers.get(tier_id)
    if not _is_valid_sha256_hex(target_tier_sha):
        return (
            f"workloadContract.pendingCalibration.targetTierFingerprints[{tier_id!r}] "
            "lacks a valid SHA-256 promotion target"
        )

    try:
        canonical = load_canonical_workload_contract(manifest_path)
    except (OSError, ValueError) as exc:
        return f"unable to verify active promotion target against canonical_workloads.json: {exc}"

    expected_manifest_sha = canonical["manifestSha256"]
    if target_manifest_sha != expected_manifest_sha:
        return (
            f"workloadContract.pendingCalibration.targetManifestSha256 ({target_manifest_sha[:12]}...) "
            f"does not match active canonical_workloads.json ({expected_manifest_sha[:12]}...)"
        )

    expected_tier_sha = canonical["tierFingerprints"].get(tier_id)
    if expected_tier_sha is None:
        return (
            f"tier {tier_id!r} is not an active canonical workload tier in "
            "tools/ci/canonical_workloads.json"
        )
    if target_tier_sha != expected_tier_sha:
        return (
            f"workloadContract.pendingCalibration.targetTierFingerprints[{tier_id!r}] "
            f"({target_tier_sha[:12]}...) does not match active canonical tier fingerprint "
            f"({expected_tier_sha[:12]}...)"
        )

    current_time = (
        datetime.now(timezone.utc)
        if now_utc is None
        else (now_utc.astimezone(timezone.utc) if now_utc.tzinfo else now_utc.replace(tzinfo=timezone.utc))
    )

    expires_raw = pending.get("expiresAtUtc")
    if expires_raw is not None:
        expires_ts = parse_utc_timestamp(expires_raw)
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

    provenance_info = baseline.get("provenance") if isinstance(baseline.get("provenance"), dict) else {}
    commit_info = baseline.get("commit") if isinstance(baseline.get("commit"), dict) else {}
    marker_raw = (
        pending.get("createdAtUtc")
        or pending.get("markedAtUtc")
        or provenance_info.get("timestampUtc")
        or commit_info.get("timestampUtc")
    )
    marker_ts = parse_utc_timestamp(marker_raw)
    if marker_ts is None:
        return (
            "workloadContract.pendingCalibration has no valid UTC timestamp "
            "(pendingCalibration.createdAtUtc / markedAtUtc or provenance.timestampUtc) "
            "to bound calibration staleness"
        )

    age_days = (current_time - marker_ts).total_seconds() / 86400.0
    if age_days > max_age_days:
        return (
            f"workloadContract.pendingCalibration is stale ({age_days:.1f} days old since "
            f"{marker_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}, exceeds {max_age_days:.1f}-day limit)"
        )

    return None


def validate_baseline_workload_contract(
    data: dict[str, Any],
    source: str,
    *,
    required_tiers: Sequence[str],
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
    allow_pending_calibration: bool = True,
) -> dict[str, Any]:
    """Validate a baseline document's workloadContract (and optional pendingCalibration) against canonical_workloads.json."""
    canonical = load_canonical_workload_contract(manifest_path)
    contract = data.get("workloadContract")
    if not isinstance(contract, dict):
        raise ValueError(f"Baseline file {source!r} must contain a 'workloadContract' JSON object")

    manifest_ref = require_non_empty_str(contract, "manifest", f"Baseline {source!r} workloadContract")
    if manifest_ref != canonical["manifest"]:
        raise ValueError(
            f"Baseline {source!r} workloadContract.manifest is {manifest_ref!r} (expected {canonical['manifest']!r})"
        )
    schema_version = contract.get("schemaVersion")
    if (
        not isinstance(schema_version, int)
        or isinstance(schema_version, bool)
        or schema_version != canonical["schemaVersion"]
    ):
        raise ValueError(
            f"Baseline {source!r} workloadContract.schemaVersion is {schema_version!r} "
            f"(expected {canonical['schemaVersion']})"
        )

    manifest_sha = _require_sha256_hex(
        contract.get("manifestSha256"),
        f"Baseline {source!r} workloadContract.manifestSha256",
    )
    tier_fps = contract.get("tierFingerprints")
    if not isinstance(tier_fps, dict):
        raise ValueError(f"Baseline {source!r} workloadContract.tierFingerprints must be a JSON object")

    for tier_id in required_tiers:
        if tier_id not in canonical["tierFingerprints"]:
            raise ValueError(f"Unknown required canonical tier {tier_id!r}")

    required_tier_set = set(required_tiers)
    pending = contract.get("pendingCalibration")
    if not allow_pending_calibration and pending is not None:
        raise ValueError(
            f"Baseline {source!r} workloadContract must not contain 'pendingCalibration'; "
            f"recalibrate against {canonical['manifest']}"
        )

    if pending is not None:
        if not tier_fps or not set(tier_fps.keys()).issubset(required_tier_set):
            raise ValueError(
                f"Baseline {source!r} workloadContract.tierFingerprints keys "
                f"{sorted(tier_fps.keys())} must be a non-empty subset of required tiers "
                f"{sorted(required_tier_set)} while pendingCalibration is active"
            )
    else:
        for tier_id in required_tiers:
            if tier_id not in tier_fps:
                raise ValueError(
                    f"Baseline {source!r} workloadContract.tierFingerprints missing required tier {tier_id!r}"
                )
        extra_tiers = sorted(set(tier_fps.keys()) - required_tier_set)
        if extra_tiers:
            raise ValueError(
                f"Baseline {source!r} workloadContract.tierFingerprints contains unexpected tiers {extra_tiers}"
            )

    for tier_id, digest in tier_fps.items():
        _require_sha256_hex(
            digest,
            f"Baseline {source!r} workloadContract.tierFingerprints[{tier_id!r}]",
        )

    matches_current = manifest_sha == canonical["manifestSha256"] and all(
        tier_fps.get(tier_id) == canonical["tierFingerprints"][tier_id]
        for tier_id in required_tiers
    )

    if matches_current:
        if pending is not None:
            raise ValueError(
                f"Baseline {source!r} workloadContract already matches {canonical['manifest']} "
                "but still carries a stale 'pendingCalibration' block; remove pendingCalibration."
            )
        return contract

    if not allow_pending_calibration or not isinstance(pending, dict):
        raise ValueError(
            f"Baseline {source!r} workloadContract does not match current {canonical['manifest']} "
            f"(baseline manifestSha256={manifest_sha}, current={canonical['manifestSha256']}) "
            "and has no valid 'pendingCalibration' block."
        )

    require_non_empty_str(pending, "reason", f"Baseline {source!r} workloadContract.pendingCalibration")
    target_manifest_sha = _require_sha256_hex(
        pending.get("targetManifestSha256"),
        f"Baseline {source!r} workloadContract.pendingCalibration.targetManifestSha256",
    )
    if target_manifest_sha != canonical["manifestSha256"]:
        raise ValueError(
            f"Baseline {source!r} workloadContract.pendingCalibration.targetManifestSha256 "
            f"({target_manifest_sha}) is stale; current {canonical['manifest']} is {canonical['manifestSha256']}"
        )
    target_tier_fps = pending.get("targetTierFingerprints")
    if not isinstance(target_tier_fps, dict):
        raise ValueError(
            f"Baseline {source!r} workloadContract.pendingCalibration.targetTierFingerprints must be a JSON object"
        )
    for tier_id in required_tiers:
        target_fp = _require_sha256_hex(
            target_tier_fps.get(tier_id),
            f"Baseline {source!r} workloadContract.pendingCalibration.targetTierFingerprints[{tier_id!r}]",
        )
        expected_fp = canonical["tierFingerprints"][tier_id]
        if target_fp != expected_fp:
            raise ValueError(
                f"Baseline {source!r} workloadContract.pendingCalibration.targetTierFingerprints[{tier_id!r}] "
                f"({target_fp}) is stale; expected {expected_fp}"
            )

    return contract


def validate_report_workload_contract(
    payload: dict[str, Any],
    context: str,
    *,
    expected_tier_id: str,
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> list[str]:
    """Validate a report's workloadContract block against the current canonical manifest."""
    canonical = load_canonical_workload_contract(manifest_path)
    if expected_tier_id not in canonical["tierFingerprints"]:
        return [f"{context}: unknown expected canonical workload tier {expected_tier_id!r}"]

    contract = payload.get("workloadContract")
    if not isinstance(contract, dict):
        return [f"{context}: missing or non-object 'workloadContract' block"]

    errors: list[str] = []
    manifest_ref = contract.get("manifest")
    if manifest_ref != canonical["manifest"]:
        errors.append(
            f"{context}: workloadContract.manifest is {manifest_ref!r} (expected {canonical['manifest']!r})"
        )
    schema_version = contract.get("schemaVersion")
    if (
        not isinstance(schema_version, int)
        or isinstance(schema_version, bool)
        or schema_version != canonical["schemaVersion"]
    ):
        errors.append(
            f"{context}: workloadContract.schemaVersion is {schema_version!r} "
            f"(expected {canonical['schemaVersion']})"
        )
    tier_id = contract.get("tierId")
    if tier_id != expected_tier_id:
        errors.append(
            f"{context}: workloadContract.tierId is {tier_id!r} (expected {expected_tier_id!r})"
        )
    manifest_sha = contract.get("manifestSha256")
    if manifest_sha != canonical["manifestSha256"]:
        errors.append(
            f"{context}: workloadContract.manifestSha256 is {manifest_sha!r} "
            f"(expected {canonical['manifestSha256']!r})"
        )
    expected_tier_fp = canonical["tierFingerprints"][expected_tier_id]
    tier_fp = contract.get("tierFingerprint")
    if tier_fp != expected_tier_fp:
        errors.append(
            f"{context}: workloadContract.tierFingerprint for {expected_tier_id!r} is {tier_fp!r} "
            f"(expected {expected_tier_fp!r})"
        )
    return errors


def is_finite_number(value: Any) -> bool:
    """Return True iff value is a finite int or float (excluding bool)."""
    return (
        isinstance(value, (int, float))
        and not isinstance(value, bool)
        and math.isfinite(float(value))
    )


def require_finite_number(container: dict[str, Any], field: str, context: str) -> float:
    """Require container[field] to be a finite numeric value and return it as float."""
    raw = container.get(field)
    if not is_finite_number(raw):
        raise ValueError(f"{context} has invalid numeric field '{field}': {raw!r}")
    return float(raw)


def require_non_empty_str(container: dict[str, Any], field: str, context: str) -> str:
    """Require container[field] to be a non-empty string and return it stripped."""
    raw = container.get(field)
    if not isinstance(raw, str) or not raw.strip():
        raise ValueError(f"{context} must contain a non-empty string '{field}'")
    return raw.strip()


def validate_utc_timestamp(raw: str, context: str) -> None:
    """Validate that raw is an ISO-8601 UTC timestamp ending in 'Z' or '+00:00'."""
    if not (raw.endswith("Z") or raw.endswith("+00:00")):
        raise ValueError(
            f"{context} field 'timestampUtc' must be an ISO-8601 UTC timestamp (got {raw!r})"
        )
    normalized = raw[:-1] + "+00:00" if raw.endswith("Z") else raw
    try:
        datetime.fromisoformat(normalized)
    except ValueError as exc:
        raise ValueError(
            f"{context} field 'timestampUtc' is not valid ISO-8601 ({raw!r}): {exc}"
        ) from exc


def validate_baseline_header(
    data: Any,
    source: str = "<baseline>",
    *,
    expected_schema_version: int = SCHEMA_VERSION,
    require_run_provenance: bool = False,
) -> tuple[dict[str, Any], dict[str, Any], float, float]:
    """Validate shared baseline schemaVersion, provenance, and defaults blocks.

    Returns ``(provenance, defaults, soft_threshold_pct, hard_threshold_pct)``.
    """
    if not isinstance(data, dict):
        raise ValueError(f"Baseline file {source!r} must be a JSON object")

    schema_version = data.get("schemaVersion")
    if (
        not isinstance(schema_version, int)
        or isinstance(schema_version, bool)
        or schema_version != expected_schema_version
    ):
        raise ValueError(
            f"Baseline file {source!r} has unsupported schemaVersion {schema_version!r} "
            f"(expected {expected_schema_version})"
        )

    provenance = data.get("provenance")
    if not isinstance(provenance, dict):
        raise ValueError(f"Baseline file {source!r} must contain a 'provenance' JSON object")
    require_valid_commit_sha(
        provenance.get("commitSha"),
        f"Baseline {source!r} provenance.commitSha",
    )
    ts_utc = require_non_empty_str(provenance, "timestampUtc", f"Baseline {source!r} provenance")
    validate_utc_timestamp(ts_utc, f"Baseline {source!r} provenance")
    require_non_empty_str(provenance, "deviceProfile", f"Baseline {source!r} provenance")
    require_non_empty_str(provenance, "gpuMode", f"Baseline {source!r} provenance")
    if "workflow" in provenance or require_run_provenance:
        require_non_empty_str(provenance, "workflow", f"Baseline {source!r} provenance")
    if "runId" in provenance or require_run_provenance:
        run_id_val = provenance.get("runId")
        if not is_valid_run_id(run_id_val):
            raise ValueError(
                f"Baseline {source!r} provenance.runId must be a positive integer GitHub Actions run ID string "
                f"(got {run_id_val!r})"
            )

    defaults = data.get("defaults")
    if not isinstance(defaults, dict):
        raise ValueError(f"Baseline file {source!r} must contain a 'defaults' JSON object")

    soft = require_finite_number(defaults, "softThresholdPct", f"Baseline {source!r} defaults")
    hard = require_finite_number(defaults, "hardThresholdPct", f"Baseline {source!r} defaults")
    if soft < 0.0:
        raise ValueError(
            f"Baseline {source!r} defaults.softThresholdPct must be non-negative (got {soft!r})"
        )
    if hard < 0.0:
        raise ValueError(
            f"Baseline {source!r} defaults.hardThresholdPct must be non-negative (got {hard!r})"
        )
    if soft > hard:
        raise ValueError(
            f"Baseline {source!r} defaults.softThresholdPct ({soft}) must be <= hardThresholdPct ({hard})"
        )

    min_delta_abs = defaults.get("minDeltaAbs")
    if not isinstance(min_delta_abs, dict):
        raise ValueError(f"Baseline {source!r} defaults.minDeltaAbs must be a JSON object")
    for metric_key, raw_val in min_delta_abs.items():
        if not is_finite_number(raw_val) or float(raw_val) < 0.0:
            raise ValueError(
                f"Baseline {source!r} defaults.minDeltaAbs[{metric_key!r}] must be a non-negative finite number"
            )

    if "minDeltaRelCap" in defaults:
        raw_rel_cap = defaults["minDeltaRelCap"]
        if not is_finite_number(raw_rel_cap) or float(raw_rel_cap) < 0.0:
            raise ValueError(
                f"Baseline {source!r} defaults.minDeltaRelCap must be a non-negative finite number "
                f"(got {raw_rel_cap!r})"
            )

    if "allowUncappedNoiseFloor" in defaults:
        raw_allow_uncapped = defaults["allowUncappedNoiseFloor"]
        if not isinstance(raw_allow_uncapped, bool):
            raise ValueError(
                f"Baseline {source!r} defaults.allowUncappedNoiseFloor must be a boolean "
                f"(got {raw_allow_uncapped!r})"
            )

    if "allowUncappedNoiseFloorByMetric" in defaults:
        raw_by_metric = defaults["allowUncappedNoiseFloorByMetric"]
        if not isinstance(raw_by_metric, dict):
            raise ValueError(
                f"Baseline {source!r} defaults.allowUncappedNoiseFloorByMetric must be a JSON object"
            )
        for metric_key, raw_flag in raw_by_metric.items():
            if not isinstance(metric_key, str) or not metric_key.strip():
                raise ValueError(
                    f"Baseline {source!r} defaults.allowUncappedNoiseFloorByMetric has invalid metric key {metric_key!r}"
                )
            if not isinstance(raw_flag, bool):
                raise ValueError(
                    f"Baseline {source!r} defaults.allowUncappedNoiseFloorByMetric[{metric_key!r}] "
                    f"must be a boolean (got {raw_flag!r})"
                )

    return provenance, defaults, soft, hard


def resolve_min_delta_rel_cap(
    *,
    existing_defaults: dict[str, Any] | None = None,
    min_delta_rel_cap: float | None = None,
    default_min_delta_rel_cap: float = DEFAULT_MIN_DELTA_REL_CAP,
) -> float:
    """Resolve defaults.minDeltaRelCap for baseline comparison or document generation."""
    existing = existing_defaults if isinstance(existing_defaults, dict) else {}
    if min_delta_rel_cap is not None:
        return float(min_delta_rel_cap)
    raw = existing.get("minDeltaRelCap")
    if is_finite_number(raw) and float(raw) >= 0.0:
        return float(raw)
    return float(default_min_delta_rel_cap)


def is_metric_uncapped_noise_floor(defaults: dict[str, Any] | None, metric_key: str) -> bool:
    """Return True if defaults opts out of noise-floor capping globally or for ``metric_key``."""
    if not isinstance(defaults, dict):
        return False
    if defaults.get("allowUncappedNoiseFloor") is True:
        return True
    by_metric = defaults.get("allowUncappedNoiseFloorByMetric")
    if isinstance(by_metric, dict) and by_metric.get(metric_key) is True:
        return True
    metric_thresholds = defaults.get("metricThresholds")
    if isinstance(metric_thresholds, dict):
        override = metric_thresholds.get(metric_key)
        if isinstance(override, dict) and override.get("allowUncappedNoiseFloor") is True:
            return True
    return False


def resolve_noise_floor(
    base_value: float,
    *,
    min_delta_abs: float = 0.0,
    min_delta_rel_cap: float = DEFAULT_MIN_DELTA_REL_CAP,
    allow_uncapped: bool = False,
) -> float:
    """Resolve the effective absolute noise floor for a baseline metric.

    Mirrors ``resolve_noise_floor`` in ``tools/ci/report_benchmarks.py``.
    For non-zero ``base_value`` when ``min_delta_rel_cap > 0`` and
    ``allow_uncapped`` is ``False``, the floor is capped by
    ``abs(base_value) * min_delta_rel_cap`` so oversized ``minDeltaAbs``
    values never blind regression gates. Explicit ``allowUncappedNoiseFloor``
    opt-outs remain bounded by ``MAX_UNCAPPED_NOISE_FLOOR_REL_CAP``. Zero
    baselines and baselines with ``minDeltaRelCap == 0`` (when not opted out)
    retain their uncapped ``min_delta_abs`` floor.
    """
    base_floor = max(0.0, float(min_delta_abs))
    base_val = float(base_value)
    rel_cap = float(min_delta_rel_cap)
    if base_val != 0.0:
        if not allow_uncapped and rel_cap > 0.0:
            return min(base_floor, abs(base_val) * rel_cap)
        if allow_uncapped and MAX_UNCAPPED_NOISE_FLOOR_REL_CAP > 0.0:
            return min(base_floor, abs(base_val) * MAX_UNCAPPED_NOISE_FLOOR_REL_CAP)
    return base_floor


def validate_noise_floor_not_blinding(
    *,
    base_value: float,
    min_delta_abs: float,
    soft_threshold_pct: float,
    context: str,
    min_delta_rel_cap: float = DEFAULT_MIN_DELTA_REL_CAP,
    allow_uncapped: bool = False,
) -> float:
    """Reject a non-zero baseline metric whose effective noise floor blinds ``soft_threshold_pct``.

    Returns the resolved effective noise floor.
    """
    effective_floor = resolve_noise_floor(
        base_value,
        min_delta_abs=min_delta_abs,
        min_delta_rel_cap=min_delta_rel_cap,
        allow_uncapped=allow_uncapped,
    )
    base_val = float(base_value)
    if base_val != 0.0 and not allow_uncapped:
        soft_abs = abs(base_val) * (float(soft_threshold_pct) / 100.0)
        if effective_floor > 0.0 and effective_floor >= soft_abs:
            raise ValueError(
                f"{context} has blinding effective noise floor ({effective_floor:.6g}) "
                f">= soft threshold delta ({soft_abs:.6g}, {float(soft_threshold_pct):.1f}% "
                f"of baseline {base_val:.6g}); lower defaults.minDeltaRelCap/minDeltaAbs "
                "or set 'allowUncappedNoiseFloor': true."
            )
    return effective_floor


def load_baseline(
    baseline_path: str | None,
    validator: Callable[..., dict[str, Any]],
    *,
    require_run_provenance: bool = False,
) -> dict[str, Any] | None:
    """Load a baseline JSON file strictly and validate it with ``validator``."""
    if not baseline_path:
        return None
    if not os.path.isfile(baseline_path):
        raise FileNotFoundError(f"Baseline file not found: {baseline_path}")
    data = load_json_strict(baseline_path)
    return validator(
        data,
        source=baseline_path,
        require_run_provenance=require_run_provenance,
    )


def build_baseline_provenance(
    *,
    existing_provenance: dict[str, Any] | None = None,
    commit_sha: str | None = None,
    timestamp_utc: str | None = None,
    device_profile: str | None = None,
    gpu_mode: str | None = None,
    workflow: str | None = None,
    run_id: str | None = None,
    default_device_profile: str = DEFAULT_DEVICE_PROFILE,
    default_gpu_mode: str = DEFAULT_GPU_MODE,
) -> dict[str, str]:
    """Assemble a baseline provenance object from CLI args, GitHub env vars, and existing baseline."""
    existing = existing_provenance if isinstance(existing_provenance, dict) else {}

    resolved_commit_sha = (
        (commit_sha or "").strip()
        or os.environ.get("GITHUB_SHA", "").strip()
        or str(existing.get("commitSha") or "").strip()
        or "unknown"
    )
    resolved_timestamp_utc = (
        (timestamp_utc or "").strip()
        or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    )
    resolved_device_profile = (
        (device_profile or "").strip()
        or str(existing.get("deviceProfile") or "").strip()
        or default_device_profile
    )
    resolved_gpu_mode = (
        (gpu_mode or "").strip()
        or str(existing.get("gpuMode") or "").strip()
        or default_gpu_mode
    )
    resolved_workflow = (
        (workflow or "").strip()
        or os.environ.get("GITHUB_WORKFLOW", "").strip()
    )
    resolved_run_id = (
        (run_id or "").strip()
        or os.environ.get("GITHUB_RUN_ID", "").strip()
    )

    provenance_doc: dict[str, str] = {
        "commitSha": resolved_commit_sha,
        "timestampUtc": resolved_timestamp_utc,
        "deviceProfile": resolved_device_profile,
        "gpuMode": resolved_gpu_mode,
    }
    if resolved_workflow:
        provenance_doc["workflow"] = resolved_workflow
    if resolved_run_id:
        provenance_doc["runId"] = resolved_run_id
    return provenance_doc


def resolve_threshold_defaults(
    *,
    existing_defaults: dict[str, Any] | None = None,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    default_soft_threshold_pct: float,
    default_hard_threshold_pct: float,
) -> tuple[float, float]:
    """Resolve soft and hard regression threshold defaults for baseline document generation."""
    existing = existing_defaults if isinstance(existing_defaults, dict) else {}
    soft = float(
        soft_threshold_pct
        if soft_threshold_pct is not None
        else existing.get("softThresholdPct", default_soft_threshold_pct)
    )
    hard = float(
        hard_threshold_pct
        if hard_threshold_pct is not None
        else existing.get("hardThresholdPct", default_hard_threshold_pct)
    )
    return soft, hard


def validate_hardware_soak_fidelity_errors(
    *,
    subject: str,
    soak_classification: Any,
    used_software_gl_fallback: Any,
    viewport_width_px: Any,
    viewport_height_px: Any,
    expected_classification: str = HARDWARE_SOAK_CLASSIFICATION,
    min_shortcut_viewport_px: int = EMULATOR_SHORTCUT_VIEWPORT_PX,
) -> list[str]:
    """Validate common physical hardware soak fidelity invariants.

    Requires:
    - ``soakClassification == "hardware_soak"``
    - ``usedSoftwareGlFallback is False``
    - positive integer ``viewportWidthPx`` and ``viewportHeightPx`` larger than 512x512
    """
    errors: list[str] = []

    if isinstance(soak_classification, str):
        normalized_classification: Any = soak_classification.strip() or None
    else:
        normalized_classification = soak_classification

    if normalized_classification != expected_classification:
        errors.append(
            f"{subject}: hardware soak required, expected soakClassification="
            f"{expected_classification!r}, got {normalized_classification!r}"
        )

    if used_software_gl_fallback is not False:
        errors.append(
            f"{subject}: hardware soak required, expected usedSoftwareGlFallback=false, "
            f"got usedSoftwareGlFallback={used_software_gl_fallback!r}"
        )

    if (
        not isinstance(viewport_width_px, int)
        or isinstance(viewport_width_px, bool)
        or not isinstance(viewport_height_px, int)
        or isinstance(viewport_height_px, bool)
        or viewport_width_px <= 0
        or viewport_height_px <= 0
    ):
        errors.append(
            f"{subject}: hardware soak required, missing or non-positive viewport dimensions "
            f"(viewportWidthPx={viewport_width_px!r}, viewportHeightPx={viewport_height_px!r})"
        )
    elif (
        viewport_width_px <= min_shortcut_viewport_px
        and viewport_height_px <= min_shortcut_viewport_px
    ):
        errors.append(
            f"{subject}: hardware soak required, viewport {viewport_width_px}x{viewport_height_px} "
            f"indicates a {min_shortcut_viewport_px}x{min_shortcut_viewport_px} shortcut surface "
            "instead of a full-viewport MATCH_PARENT physical surface"
        )

    return errors


def run_validate_baseline_cli(
    baseline_path: str,
    *,
    label: str,
    load_fn: Callable[..., dict[str, Any] | None],
    require_run_provenance: bool = False,
    check_refresh_workflow: str = "",
    validate_workflow_fn: Callable[..., None] | None = None,
) -> int:
    """Execute standard ``--validate-baseline`` CLI orchestration and return exit code."""
    try:
        doc = load_fn(
            baseline_path,
            require_run_provenance=require_run_provenance,
        )
        assert doc is not None
        if check_refresh_workflow and validate_workflow_fn is not None:
            validate_workflow_fn(
                doc,
                check_refresh_workflow,
                baseline_source=baseline_path,
            )
        extra = f", aligned with {check_refresh_workflow}" if check_refresh_workflow else ""
        print(
            f"OK: validated {label} baseline {baseline_path} "
            f"({len(doc['backends'])} backend(s){extra})."
        )
        return 0
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


def extract_provenance_kwargs(args: argparse.Namespace) -> dict[str, str | None]:
    """Extract optional provenance keyword arguments from parsed CLI args."""
    return {
        "provenance_commit_sha": args.provenance_commit_sha or None,
        "provenance_timestamp_utc": args.provenance_timestamp_utc or None,
        "provenance_device_profile": args.provenance_device_profile or None,
        "provenance_gpu_mode": args.provenance_gpu_mode or None,
        "provenance_workflow": args.provenance_workflow or None,
        "provenance_run_id": args.provenance_run_id or None,
    }


def write_baseline_file(path: str, document: dict[str, Any]) -> None:
    """Create parent directories as needed and write a formatted baseline JSON file."""
    out_parent = os.path.dirname(os.path.abspath(path))
    if out_parent:
        os.makedirs(out_parent, exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(document, fh, indent=2, sort_keys=False)
        fh.write("\n")
