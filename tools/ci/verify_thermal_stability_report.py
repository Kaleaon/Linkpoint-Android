#!/usr/bin/env python3
"""Validate on-device thermal stability summary JSON reports and captured SceneDiagnostics
snapshots emitted by ThermalStabilityInstrumentationTest.

Uses only the Python standard library. Verifies:
- Schema completeness of thermal-stability-report-*.json files (phases, governorRamp,
  live_renderer provenance, oscillation bounds, passed flag)
- Schema completeness of thermalGovernor blocks inside thermal-stability-diagnostics-*.json
  SceneDiagnostics snapshots
- Live tier step-down (elevated -> BALANCED/CONSERVE, throttling -> CONSERVE) and live
  recovery (recovery -> BALANCED/FULL)
- Per-phase frame-pacing budgets (finalEmaFrameTimeMs / targetFrameTimeMs <= maxPacingRatio)
- Optional versioned CI baseline gating (--baseline, --validate-baseline, --write-baseline)
  with soft warning and hard failure thresholds and noise-floor tolerances
- Publishes a Markdown summary table to $GITHUB_STEP_SUMMARY when configured.
"""

from __future__ import annotations

import argparse
from datetime import datetime
import glob
import json
import math
import os
import sys
from typing import Any

_CI_DIR = os.path.dirname(os.path.abspath(__file__))
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)
from baseline_common import (
    CANONICAL_WORKLOADS_PATH,
    DEFAULT_DEVICE_PROFILE,
    DEFAULT_GPU_MODE,
    DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
    DEFAULT_MIN_DELTA_REL_CAP,
    EMULATOR_FUNCTIONAL_CLASSIFICATION,
    EMULATOR_SHORTCUT_VIEWPORT_PX,
    HARDWARE_SOAK_CLASSIFICATION,
    SCHEMA_VERSION,
    build_baseline_provenance,
    build_baseline_workload_contract,
    evaluate_pending_calibration_strict,
    extract_provenance_kwargs,
    get_pending_uncalibrated_tiers,
    is_finite_number as _is_finite_number,
    is_metric_uncapped_noise_floor,
    load_baseline as _load_baseline_common,
    require_non_empty_str as _require_non_empty_str,
    resolve_min_delta_rel_cap,
    resolve_noise_floor,
    resolve_threshold_defaults,
    run_validate_baseline_cli,
    validate_baseline_header,
    validate_baseline_workload_contract,
    validate_hardware_soak_fidelity_errors,
    validate_noise_floor_not_blinding,
    validate_report_workload_contract,
    validate_utc_timestamp as _validate_utc_timestamp,
    write_baseline_file,
)
from strict_json import (
    HEX_COMMIT_SHA_RE as _HEX_SHA_RE,
    RUN_ID_RE as _RUN_ID_RE,
    is_valid_commit_sha,
    is_valid_run_id,
    load_json_strict,
    require_valid_commit_sha,
    validate_threshold_workflow_alignment,
)

REPORT_GLOB = "thermal-stability-report-*.json"
DIAGNOSTICS_GLOB = "thermal-stability-diagnostics-*.json"
REGION_CROSSING_REPORT_GLOB = "thermal-stability-region-crossing-report-*.json"
REGION_CROSSING_DIAGNOSTICS_GLOB = "thermal-stability-region-crossing-diagnostics-*.json"
LIVE_SOAK_REPORT_GLOB = "thermal-live-soak-report-*.json"
LIVE_SOAK_DIAGNOSTICS_GLOB = "thermal-live-soak-diagnostics-*.json"
PRESET_COORDINATION_BRIDGE_REPORT_GLOB = "thermal-preset-coordination-bridge-report.json"
PRESET_COORDINATION_SOAK_REPORT_GLOB = "thermal-preset-coordination-soak-report.json"
REQUIRED_LIVE_SOAK_MODE = "live_sensor_soak"
EXPECTED_STABILITY_WORKLOAD_TIER_ID = "teleport-churn"
EXPECTED_REGION_CROSSING_WORKLOAD_TIER_ID = "region-crossing"
EXPECTED_LIVE_SOAK_WORKLOAD_TIER_ID = "dense-pbr"
REQUIRED_BASELINE_WORKLOAD_TIERS = (
    EXPECTED_STABILITY_WORKLOAD_TIER_ID,
    EXPECTED_LIVE_SOAK_WORKLOAD_TIER_ID,
    EXPECTED_REGION_CROSSING_WORKLOAD_TIER_ID,
)
HARDWARE_MIN_PHASE_SAMPLE_COUNT = 24
HARDWARE_MIN_PHASE_SAMPLE_INTERVAL_MS = 500
HARDWARE_MIN_PHASE_SAMPLING_WINDOW_MS = (HARDWARE_MIN_PHASE_SAMPLE_COUNT - 1) * HARDWARE_MIN_PHASE_SAMPLE_INTERVAL_MS
EXPECTED_PHASES = ("nominal", "elevated", "throttling", "recovery")
VALID_BUDGET_TIERS = {"FULL", "BALANCED", "CONSERVE"}
VALID_THERMAL_PRESSURES = {"NONE", "ELEVATED", "THROTTLING"}
VALID_HEADROOM_TIERS = {"NORMAL", "PRE_THROTTLE", "THROTTLED"}
VALID_GAME_MODES = {"UNSUPPORTED", "STANDARD", "PERFORMANCE", "BATTERY", "CUSTOM"}
REQUIRED_LIVE_PROVENANCE = "live_renderer"

DEFAULT_SOFT_THRESHOLD_PCT = 20.0
DEFAULT_HARD_THRESHOLD_PCT = 30.0
MAX_LIVE_OSCILLATIONS = 4
BASELINE_COMPARISON_METRICS = (
    "finalEmaFrameTimeMs",
    "maxEmaFrameTimeMs",
    "pacingRatio",
    "jankPercent",
    "p95Ms",
)
DEFAULT_MIN_DELTA_ABS: dict[str, float] = {
    "finalEmaFrameTimeMs": 1.5,
    "maxEmaFrameTimeMs": 2.5,
    "pacingRatio": 0.08,
    "jankPercent": 1.0,
    "p95Ms": 2.0,
}
DEFAULT_PHASE_MAX_PACING_RATIO: dict[str, float] = {
    "nominal": 1.50,
    "elevated": 1.75,
    "throttling": 1.50,
    "recovery": 1.25,
}
HARDWARE_MAX_PEAK_PACING_RATIO = 2.50
HARDWARE_MAX_JANK_PERCENT = 25.0
HARDWARE_MAX_P95_FRAME_TIME_MS = 55.0
EMULATOR_MAX_PEAK_PACING_RATIO = 4.50
EMULATOR_MAX_JANK_PERCENT = 55.0
EMULATOR_MAX_P95_FRAME_TIME_MS = 220.0

DEFAULT_LIVE_SOAK_MAX_PACING_RATIO = 2.00
DEFAULT_LIVE_SOAK_MAX_PEAK_PACING_RATIO = 2.50
DEFAULT_LIVE_SOAK_MAX_JANK_PERCENT = 25.0
DEFAULT_LIVE_SOAK_MAX_P95_MS = 55.0
DEFAULT_LIVE_SOAK_MAX_P99_MS = 85.0
MIN_LIVE_SOAK_TELEPORTS = 1

EXPECTED_PRESET_STEP_DOWN_HOLD_MS = 15000
EXPECTED_PRESET_COOLDOWN_HOLD_MS = 45000
VALID_CELLULAR_DATA_SAVER_PRESETS = {"BALANCED", "STRICT", "ULTRA"}
EXPECTED_PRESET_TRANSITIONS = ["BALANCED", "STRICT", "BALANCED"]
EXPECTED_PRESET_OSCILLATION_COUNT = 2
REQUIRED_PRESET_COORDINATION_TRUE_FLAGS = (
    "optInGatingVerified",
    "briefSpikeRejected",
    "balancedToStrictVerified",
    "strictToUltraVerified",
    "cooldownHoldVerified",
    "savedWifiPrefsPreserved",
)

STATUS_OK = "OK"
STATUS_IMPROVED = "IMPROVED"
STATUS_WARN = "WARN"
STATUS_FAIL = "FAIL"
STATUS_MISSING = "MISSING"
STATUS_NEW = "NEW"

REQUIRED_THERMAL_GOVERNOR_KEYS = (
    "budgetTier",
    "emaFrameTimeMs",
    "targetFrameTimeMs",
    "thermalPressure",
    "thermalHeadroom",
    "thermalHeadroomTier",
    "effectiveBatterySaver",
    "androidGameMode",
    "preferPowerEfficiency",
    "gpuOverloaded",
)

REQUIRED_LIVE_RAMP_TRUE_FLAGS = (
    "sawFullToBalanced",
    "sawBalancedToConserve",
    "sawConserveToBalanced",
    "sawBalancedToFull",
    "sawPreferPowerEfficiencyTrue",
    "sawPreferPowerEfficiencyFalseAfterRecovery",
)


def _baseline_key_for_report(backend: str, workload_tier_id: str) -> str:
    if workload_tier_id == EXPECTED_REGION_CROSSING_WORKLOAD_TIER_ID:
        return f"{backend}::{EXPECTED_REGION_CROSSING_WORKLOAD_TIER_ID}"
    return backend


def _summary_baseline_key(summary: dict[str, Any]) -> str:
    explicit = str(summary.get("baselineKey") or "").strip()
    if explicit:
        return explicit
    backend = str(summary.get("backend") or "").strip()
    tier_id = str(summary.get("workloadTierId") or "").strip()
    return _baseline_key_for_report(backend, tier_id)


def _discover_files(results_dir: str, pattern: str) -> list[str]:
    if not results_dir or not os.path.exists(results_dir):
        return []
    if os.path.isfile(results_dir):
        return [results_dir]
    matches = glob.glob(os.path.join(results_dir, "**", pattern), recursive=True)
    return sorted({os.path.normpath(p) for p in matches if os.path.isfile(p)})


def _require_finite_number(mapping: dict[str, Any], key: str, context: str) -> float:
    raw = mapping.get(key)
    if not _is_finite_number(raw):
        raise ValueError(f"{context}: field {key!r} must be a finite number (got {raw!r})")
    return float(raw)


def validate_baseline_document(
    data: Any,
    source: str = "<baseline>",
    *,
    require_run_provenance: bool = False,
) -> dict[str, Any]:
    """Strictly validate a thermal stability baseline JSON document and return it."""
    _, defaults, soft, _ = validate_baseline_header(
        data,
        source=source,
        expected_schema_version=SCHEMA_VERSION,
        require_run_provenance=require_run_provenance,
    )
    validate_baseline_workload_contract(
        data,
        source,
        required_tiers=REQUIRED_BASELINE_WORKLOAD_TIERS,
    )

    min_delta_abs_map = defaults["minDeltaAbs"]
    default_min_rel_cap = resolve_min_delta_rel_cap(existing_defaults=defaults)

    backends = data.get("backends")
    if not isinstance(backends, dict) or not backends:
        raise ValueError(f"Baseline file {source!r} must contain a non-empty 'backends' mapping")

    for backend_name, backend_cfg in backends.items():
        if not isinstance(backend_name, str) or not backend_name.strip():
            raise ValueError(f"Baseline file {source!r} has invalid backend key {backend_name!r}")
        if not isinstance(backend_cfg, dict):
            raise ValueError(f"Baseline file {source!r} backend {backend_name!r} must be a JSON object")
        phases = backend_cfg.get("phases")
        if not isinstance(phases, dict) or not phases:
            raise ValueError(
                f"Baseline file {source!r} backend {backend_name!r} must contain a non-empty 'phases' mapping"
            )
        for expected_phase in EXPECTED_PHASES:
            if expected_phase not in phases:
                raise ValueError(
                    f"Baseline file {source!r} backend {backend_name!r} missing required phase {expected_phase!r}"
                )
        for phase_name, phase_cfg in phases.items():
            if not isinstance(phase_cfg, dict):
                raise ValueError(
                    f"Baseline file {source!r} backend {backend_name!r} phase {phase_name!r} must be a JSON object"
                )
            ctx = f"Baseline {source!r} backend={backend_name} phase={phase_name}"
            final_ema = _require_finite_number(phase_cfg, "finalEmaFrameTimeMs", ctx)
            max_ema = _require_finite_number(phase_cfg, "maxEmaFrameTimeMs", ctx)
            pacing_ratio = _require_finite_number(phase_cfg, "pacingRatio", ctx)
            max_ratio = _require_finite_number(phase_cfg, "maxPacingRatio", ctx)
            jank_pct = _require_finite_number(phase_cfg, "jankPercent", ctx)
            p95_ms = _require_finite_number(phase_cfg, "p95Ms", ctx)
            if final_ema <= 0.0:
                raise ValueError(f"{ctx}: finalEmaFrameTimeMs must be > 0 (got {final_ema!r})")
            if max_ema < final_ema:
                raise ValueError(
                    f"{ctx}: maxEmaFrameTimeMs ({max_ema}) must be >= finalEmaFrameTimeMs ({final_ema})"
                )
            if max_ratio <= 0.0:
                raise ValueError(f"{ctx}: maxPacingRatio must be > 0 (got {max_ratio!r})")
            if pacing_ratio <= 0.0:
                raise ValueError(f"{ctx}: pacingRatio must be > 0 (got {pacing_ratio!r})")
            if pacing_ratio > max_ratio:
                raise ValueError(
                    f"{ctx}: pacingRatio ({pacing_ratio}) must be <= maxPacingRatio ({max_ratio})"
                )
            if jank_pct < 0.0 or jank_pct > 100.0:
                raise ValueError(f"{ctx}: jankPercent must be within [0, 100] (got {jank_pct!r})")
            if p95_ms <= 0.0:
                raise ValueError(f"{ctx}: p95Ms must be > 0 (got {p95_ms!r})")
            metric_values = {
                "finalEmaFrameTimeMs": final_ema,
                "maxEmaFrameTimeMs": max_ema,
                "pacingRatio": pacing_ratio,
                "jankPercent": jank_pct,
                "p95Ms": p95_ms,
            }
            for metric_key in BASELINE_COMPARISON_METRICS:
                raw_min_abs = float(
                    min_delta_abs_map.get(metric_key, DEFAULT_MIN_DELTA_ABS.get(metric_key, 0.0))
                )
                validate_noise_floor_not_blinding(
                    base_value=metric_values[metric_key],
                    min_delta_abs=raw_min_abs,
                    soft_threshold_pct=soft,
                    min_delta_rel_cap=default_min_rel_cap,
                    allow_uncapped=is_metric_uncapped_noise_floor(defaults, metric_key),
                    context=f"{ctx} metric={metric_key}",
                )

        if "liveSoak" in backend_cfg:
            live_cfg = backend_cfg.get("liveSoak")
            if not isinstance(live_cfg, dict):
                raise ValueError(
                    f"Baseline file {source!r} backend {backend_name!r} 'liveSoak' must be a JSON object"
                )
            live_ctx = f"Baseline {source!r} backend={backend_name} liveSoak"
            live_final_ema = _require_finite_number(live_cfg, "finalEmaFrameTimeMs", live_ctx)
            live_max_ema = _require_finite_number(live_cfg, "maxEmaFrameTimeMs", live_ctx)
            live_pacing_ratio = _require_finite_number(live_cfg, "pacingRatio", live_ctx)
            live_max_ratio = _require_finite_number(live_cfg, "maxPacingRatio", live_ctx)
            live_jank = _require_finite_number(live_cfg, "jankPercent", live_ctx)
            live_p95 = _require_finite_number(live_cfg, "p95Ms", live_ctx)
            if live_final_ema <= 0.0:
                raise ValueError(f"{live_ctx}: finalEmaFrameTimeMs must be > 0 (got {live_final_ema!r})")
            if live_max_ema < live_final_ema:
                raise ValueError(
                    f"{live_ctx}: maxEmaFrameTimeMs ({live_max_ema}) must be >= finalEmaFrameTimeMs ({live_final_ema})"
                )
            if live_max_ratio <= 0.0:
                raise ValueError(f"{live_ctx}: maxPacingRatio must be > 0 (got {live_max_ratio!r})")
            if live_pacing_ratio <= 0.0 or live_pacing_ratio > live_max_ratio:
                raise ValueError(
                    f"{live_ctx}: pacingRatio ({live_pacing_ratio}) must be within (0, {live_max_ratio}]"
                )
            if live_jank < 0.0 or live_jank > 100.0:
                raise ValueError(f"{live_ctx}: jankPercent must be within [0, 100] (got {live_jank!r})")
            if live_p95 <= 0.0:
                raise ValueError(f"{live_ctx}: p95Ms must be > 0 (got {live_p95!r})")
            live_metric_values = {
                "finalEmaFrameTimeMs": live_final_ema,
                "maxEmaFrameTimeMs": live_max_ema,
                "pacingRatio": live_pacing_ratio,
                "jankPercent": live_jank,
                "p95Ms": live_p95,
            }
            for metric_key in BASELINE_COMPARISON_METRICS:
                raw_min_abs = float(
                    min_delta_abs_map.get(metric_key, DEFAULT_MIN_DELTA_ABS.get(metric_key, 0.0))
                )
                validate_noise_floor_not_blinding(
                    base_value=live_metric_values[metric_key],
                    min_delta_abs=raw_min_abs,
                    soft_threshold_pct=soft,
                    min_delta_rel_cap=default_min_rel_cap,
                    allow_uncapped=is_metric_uncapped_noise_floor(defaults, metric_key),
                    context=f"{live_ctx} metric={metric_key}",
                )

    return data


def load_baseline(
    baseline_path: str | None,
    *,
    require_run_provenance: bool = False,
) -> dict[str, Any] | None:
    return _load_baseline_common(
        baseline_path,
        validate_baseline_document,
        require_run_provenance=require_run_provenance,
    )


def validate_thermal_governor_block(block: Any, context: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(block, dict):
        return [f"{context}: missing or non-object 'thermalGovernor' block"]

    for key in REQUIRED_THERMAL_GOVERNOR_KEYS:
        if key not in block:
            errors.append(f"{context}: missing required field '{key}'")

    budget_tier = block.get("budgetTier")
    if budget_tier not in VALID_BUDGET_TIERS:
        errors.append(f"{context}: invalid budgetTier {budget_tier!r}")

    if not _is_finite_number(block.get("emaFrameTimeMs")) or float(block.get("emaFrameTimeMs", -1)) < 0.0:
        errors.append(f"{context}: invalid emaFrameTimeMs {block.get('emaFrameTimeMs')!r}")
    if not _is_finite_number(block.get("targetFrameTimeMs")) or float(block.get("targetFrameTimeMs", 0)) <= 0.0:
        errors.append(f"{context}: invalid targetFrameTimeMs {block.get('targetFrameTimeMs')!r}")

    pressure = block.get("thermalPressure")
    if pressure not in VALID_THERMAL_PRESSURES:
        errors.append(f"{context}: invalid thermalPressure {pressure!r}")

    headroom = block.get("thermalHeadroom")
    if headroom is not None and (not _is_finite_number(headroom) or float(headroom) < 0.0):
        errors.append(f"{context}: invalid thermalHeadroom {headroom!r}")

    headroom_tier = block.get("thermalHeadroomTier")
    if headroom_tier not in VALID_HEADROOM_TIERS:
        errors.append(f"{context}: invalid thermalHeadroomTier {headroom_tier!r}")

    game_mode = block.get("androidGameMode")
    if game_mode not in VALID_GAME_MODES:
        errors.append(f"{context}: invalid androidGameMode {game_mode!r}")

    for bool_field in ("effectiveBatterySaver", "preferPowerEfficiency", "gpuOverloaded"):
        if not isinstance(block.get(bool_field), bool):
            errors.append(f"{context}: non-boolean {bool_field} {block.get(bool_field)!r}")

    return errors


def _extract_phase_metrics(entry: dict[str, Any]) -> dict[str, Any]:
    final_ema_raw = entry.get("finalEmaFrameTimeMs", entry.get("emaFrameTimeMs"))
    max_ema_raw = entry.get("maxEmaFrameTimeMs", final_ema_raw)
    target_ms_raw = entry.get("targetFrameTimeMs")
    final_ema = float(final_ema_raw) if _is_finite_number(final_ema_raw) else None
    max_ema = float(max_ema_raw) if _is_finite_number(max_ema_raw) else None
    target_ms = float(target_ms_raw) if _is_finite_number(target_ms_raw) and float(target_ms_raw) > 0.0 else None
    pacing_ratio = (final_ema / target_ms) if (final_ema is not None and target_ms is not None) else None
    peak_pacing_ratio = (max_ema / target_ms) if (max_ema is not None and target_ms is not None) else None
    jank_raw = entry.get("jankPercent")
    p95_raw = entry.get("p95Ms")
    p99_raw = entry.get("p99Ms")
    gpu_samples_raw = entry.get("gpuSampleCount")
    return {
        "phase": str(entry.get("phase") or "").strip(),
        "budgetTier": entry.get("budgetTier"),
        "finalEmaFrameTimeMs": final_ema,
        "maxEmaFrameTimeMs": max_ema,
        "targetFrameTimeMs": target_ms,
        "pacingRatio": pacing_ratio,
        "peakPacingRatio": peak_pacing_ratio,
        "maxAllowedPacingRatio": (
            float(entry["maxAllowedPacingRatio"])
            if _is_finite_number(entry.get("maxAllowedPacingRatio"))
            else None
        ),
        "maxAllowedPeakPacingRatio": (
            float(entry["maxAllowedPeakPacingRatio"])
            if _is_finite_number(entry.get("maxAllowedPeakPacingRatio"))
            else None
        ),
        "maxAllowedJankPercent": (
            float(entry["maxAllowedJankPercent"])
            if _is_finite_number(entry.get("maxAllowedJankPercent"))
            else None
        ),
        "maxAllowedP95FrameTimeMs": (
            float(entry["maxAllowedP95FrameTimeMs"])
            if _is_finite_number(entry.get("maxAllowedP95FrameTimeMs"))
            else None
        ),
        "pacingBudgetPassed": entry.get("pacingBudgetPassed"),
        "sampleCount": entry.get("sampleCount"),
        "jankPercent": float(jank_raw) if _is_finite_number(jank_raw) and float(jank_raw) >= 0.0 else None,
        "p95Ms": float(p95_raw) if _is_finite_number(p95_raw) and float(p95_raw) >= 0.0 else None,
        "p99Ms": float(p99_raw) if _is_finite_number(p99_raw) and float(p99_raw) >= 0.0 else None,
        "gpuSampleCount": (
            int(gpu_samples_raw)
            if isinstance(gpu_samples_raw, int) and not isinstance(gpu_samples_raw, bool) and gpu_samples_raw >= 0
            else None
        ),
    }


def _canonical_tier_texture_dimensions(tier_id: str) -> list[int]:
    data = load_json_strict(CANONICAL_WORKLOADS_PATH)
    for tier in data.get("tiers", []):
        if isinstance(tier, dict) and tier.get("id") == tier_id:
            dims = tier.get("textureDimensions")
            if isinstance(dims, list) and dims and all(_is_non_negative_int(d) and int(d) > 0 for d in dims):
                return [int(d) for d in dims]
            break
    raise ValueError(f"Canonical workload tier {tier_id!r} missing valid 'textureDimensions'")


def _validate_texture_dimensions(
    container: dict[str, Any],
    context: str,
    *,
    expected_tier_id: str,
    require_hardware_soak: bool,
    validate_texture_size_field: bool = False,
) -> list[str]:
    errors: list[str] = []
    has_tex_size = "textureSizePx" in container
    tex_size = container.get("textureSizePx")
    tex_size_valid = _is_non_negative_int(tex_size) and int(tex_size) > 0
    if validate_texture_size_field and has_tex_size and not tex_size_valid:
        errors.append(f"{context}: invalid 'textureSizePx' {tex_size!r}")

    if "textureDimensionsPx" not in container:
        return errors

    dims = container.get("textureDimensionsPx")
    if not isinstance(dims, list) or not dims or any(not _is_non_negative_int(d) or int(d) <= 0 for d in dims):
        errors.append(
            f"{context}: invalid 'textureDimensionsPx' {dims!r} (expected non-empty list of positive integers)"
        )
        return errors

    normalized_dims = [int(d) for d in dims]
    if has_tex_size and tex_size_valid and int(tex_size) not in normalized_dims:
        errors.append(
            f"{context}: textureDimensionsPx {normalized_dims!r} must contain textureSizePx {int(tex_size)}"
        )

    if require_hardware_soak:
        expected_dims = _canonical_tier_texture_dimensions(expected_tier_id)
        if normalized_dims != expected_dims:
            errors.append(
                f"{context}: hardware soak required, expected textureDimensionsPx={expected_dims!r} "
                f"for tier {expected_tier_id!r}, got {normalized_dims!r}"
            )

    return errors


def validate_report_payload(
    payload: Any,
    path: str,
    *,
    baseline: dict[str, Any] | None = None,
    allow_ceiling_breach_candidate: bool = False,
    breach_warnings_out: list[str] | None = None,
    require_hardware_soak: bool = False,
) -> tuple[dict[str, Any] | None, list[str]]:
    errors: list[str] = []
    soft_target = (
        breach_warnings_out
        if allow_ceiling_breach_candidate and breach_warnings_out is not None
        else errors
    )
    if not isinstance(payload, dict):
        return None, [f"{path}: JSON root must be an object"]

    backend = str(payload.get("backend") or "").strip()
    if not backend:
        errors.append(f"{path}: missing required 'backend' field")
        backend = "unknown"

    if payload.get("schemaVersion") != SCHEMA_VERSION:
        errors.append(f"{path} ({backend}): unsupported schemaVersion {payload.get('schemaVersion')!r}")
    expected_tier_id = (
        EXPECTED_REGION_CROSSING_WORKLOAD_TIER_ID
        if os.path.basename(path).startswith("thermal-stability-region-crossing-report-")
        else EXPECTED_STABILITY_WORKLOAD_TIER_ID
    )
    baseline_key = _baseline_key_for_report(backend, expected_tier_id)
    errors.extend(
        validate_report_workload_contract(
            payload,
            f"{path} ({backend})",
            expected_tier_id=expected_tier_id,
        )
    )
    errors.extend(
        _validate_texture_dimensions(
            payload,
            f"{path} ({backend})",
            expected_tier_id=expected_tier_id,
            require_hardware_soak=require_hardware_soak,
            validate_texture_size_field=True,
        )
    )

    soak_classification_raw = payload.get("soakClassification")
    soak_classification = (
        soak_classification_raw.strip()
        if isinstance(soak_classification_raw, str) and soak_classification_raw.strip()
        else None
    )
    vp_w = payload.get("viewportWidthPx")
    vp_h = payload.get("viewportHeightPx")
    used_sw_fallback = payload.get("usedSoftwareGlFallback")
    if require_hardware_soak:
        errors.extend(
            validate_hardware_soak_fidelity_errors(
                subject=f"{path} ({backend})",
                soak_classification=soak_classification,
                used_software_gl_fallback=used_sw_fallback,
                viewport_width_px=vp_w,
                viewport_height_px=vp_h,
                expected_classification=HARDWARE_SOAK_CLASSIFICATION,
                min_shortcut_viewport_px=EMULATOR_SHORTCUT_VIEWPORT_PX,
            )
        )
        if payload.get("isSoftwareEmulator") is True:
            errors.append(
                f"{path} ({backend}): hardware soak required, but isSoftwareEmulator=True"
            )
        if payload.get("enforceStrictHardwarePacingGate") is not True:
            errors.append(
                f"{path} ({backend}): hardware soak required, expected enforceStrictHardwarePacingGate=True, "
                f"got {payload.get('enforceStrictHardwarePacingGate')!r}"
            )
        sample_count = payload.get("phaseSampleCount")
        sample_interval_ms = payload.get("phaseSampleIntervalMs")
        sampling_window_ms = payload.get("phaseSamplingWindowMs")
        if not _is_non_negative_int(sample_count) or int(sample_count) < HARDWARE_MIN_PHASE_SAMPLE_COUNT:
            errors.append(
                f"{path} ({backend}): hardware soak required, phaseSampleCount={sample_count!r} "
                f"is below hardware minimum {HARDWARE_MIN_PHASE_SAMPLE_COUNT}"
            )
        if (
            not _is_non_negative_int(sample_interval_ms)
            or int(sample_interval_ms) < HARDWARE_MIN_PHASE_SAMPLE_INTERVAL_MS
        ):
            errors.append(
                f"{path} ({backend}): hardware soak required, phaseSampleIntervalMs={sample_interval_ms!r} "
                f"is below hardware minimum {HARDWARE_MIN_PHASE_SAMPLE_INTERVAL_MS}"
            )
        if (
            not _is_non_negative_int(sampling_window_ms)
            or int(sampling_window_ms) < HARDWARE_MIN_PHASE_SAMPLING_WINDOW_MS
        ):
            errors.append(
                f"{path} ({backend}): hardware soak required, phaseSamplingWindowMs={sampling_window_ms!r} "
                f"is below hardware minimum {HARDWARE_MIN_PHASE_SAMPLING_WINDOW_MS}"
            )

    if not isinstance(payload.get("passed"), bool):
        errors.append(f"{path} ({backend}): report passed={payload.get('passed')!r}")
    elif not payload["passed"]:
        soft_target.append(f"{path} ({backend}): report passed={payload.get('passed')!r}")

    if allow_ceiling_breach_candidate and breach_warnings_out is not None:
        raw_violations = payload.get("violations")
        if isinstance(raw_violations, list):
            for violation in raw_violations:
                if isinstance(violation, str) and violation.strip():
                    msg = f"{path} ({backend}): {violation.strip()}"
                    if msg not in breach_warnings_out:
                        breach_warnings_out.append(msg)

    osc = payload.get("oscillationCount")
    max_osc = payload.get("maxAllowedOscillations")
    if not isinstance(osc, int) or isinstance(osc, bool) or osc < 0:
        errors.append(f"{path} ({backend}): invalid oscillationCount {osc!r}")
    if not isinstance(max_osc, int) or isinstance(max_osc, bool) or max_osc < 0:
        errors.append(f"{path} ({backend}): invalid maxAllowedOscillations {max_osc!r}")
    if (
        isinstance(osc, int)
        and not isinstance(osc, bool)
        and isinstance(max_osc, int)
        and not isinstance(max_osc, bool)
    ):
        effective_max_osc = min(max_osc, MAX_LIVE_OSCILLATIONS)
        if osc > effective_max_osc:
            soft_target.append(
                f"{path} ({backend}): oscillationCount {osc} exceeds maxAllowedOscillations {effective_max_osc}"
            )

    phases = payload.get("phases")
    if not isinstance(phases, list) or not phases:
        errors.append(f"{path} ({backend}): missing or empty 'phases' list")
        phases = []

    baseline_phases: dict[str, Any] = {}
    baseline_gpu_mode = ""
    if isinstance(baseline, dict):
        base_backend = baseline.get("backends", {}).get(baseline_key, {})
        if isinstance(base_backend, dict) and isinstance(base_backend.get("phases"), dict):
            baseline_phases = base_backend["phases"]
        provenance = baseline.get("provenance")
        if isinstance(provenance, dict):
            baseline_gpu_mode = str(provenance.get("gpuMode") or "").lower()

    is_emulator_profile = not require_hardware_soak and (
        payload.get("isSoftwareEmulator") is True
        or payload.get("executionProfile") == "software_emulator"
        or soak_classification == EMULATOR_FUNCTIONAL_CLASSIFICATION
        or "swiftshader" in baseline_gpu_mode
    )
    default_max_peak_ratio = (
        EMULATOR_MAX_PEAK_PACING_RATIO if is_emulator_profile else HARDWARE_MAX_PEAK_PACING_RATIO
    )
    default_max_jank_pct = (
        EMULATOR_MAX_JANK_PERCENT if is_emulator_profile else HARDWARE_MAX_JANK_PERCENT
    )
    default_max_p95_ms = (
        EMULATOR_MAX_P95_FRAME_TIME_MS if is_emulator_profile else HARDWARE_MAX_P95_FRAME_TIME_MS
    )

    seen_phases: set[str] = set()
    phase_metrics: dict[str, dict[str, Any]] = {}
    for entry in phases:
        if not isinstance(entry, dict):
            errors.append(f"{path} ({backend}): phase entry must be an object")
            continue
        phase_name = str(entry.get("phase") or "").strip()
        seen_phases.add(phase_name)
        phase_ctx = f"{path} ({backend}) phase={phase_name}"
        errors.extend(validate_thermal_governor_block(entry, phase_ctx))

        metrics = _extract_phase_metrics(entry)
        phase_metrics[phase_name] = metrics

        tier = entry.get("budgetTier")
        if phase_name == "elevated" and tier not in {"BALANCED", "CONSERVE"}:
            soft_target.append(
                f"{path} ({backend}): elevated phase expected budgetTier in ('BALANCED', 'CONSERVE'), got {tier!r}"
            )
        if phase_name == "throttling" and tier != "CONSERVE":
            soft_target.append(
                f"{path} ({backend}): throttling phase expected budgetTier='CONSERVE', got {tier!r}"
            )
        if phase_name == "recovery" and tier not in {"BALANCED", "FULL"}:
            soft_target.append(
                f"{path} ({backend}): recovery phase expected live step-up budgetTier in ('BALANCED', 'FULL'), "
                f"got {tier!r} (emaFrameTimeMs={metrics['finalEmaFrameTimeMs']})"
            )

        if "finalEmaFrameTimeMs" in entry and (
            not _is_finite_number(entry.get("finalEmaFrameTimeMs")) or float(entry["finalEmaFrameTimeMs"]) < 0.0
        ):
            errors.append(f"{phase_ctx}: invalid finalEmaFrameTimeMs {entry.get('finalEmaFrameTimeMs')!r}")

        if "maxEmaFrameTimeMs" in entry:
            if not _is_finite_number(entry.get("maxEmaFrameTimeMs")) or float(entry["maxEmaFrameTimeMs"]) < 0.0:
                errors.append(f"{phase_ctx}: invalid maxEmaFrameTimeMs {entry.get('maxEmaFrameTimeMs')!r}")
            elif (
                metrics["finalEmaFrameTimeMs"] is not None
                and float(entry["maxEmaFrameTimeMs"]) + 1e-4 < metrics["finalEmaFrameTimeMs"]
            ):
                errors.append(
                    f"{phase_ctx}: maxEmaFrameTimeMs ({entry['maxEmaFrameTimeMs']}) "
                    f"is less than finalEmaFrameTimeMs ({metrics['finalEmaFrameTimeMs']})"
                )

        if "pacingBudgetPassed" in entry:
            if not isinstance(entry.get("pacingBudgetPassed"), bool):
                errors.append(f"{phase_ctx}: pacingBudgetPassed is {entry.get('pacingBudgetPassed')!r}, expected bool")
            elif entry.get("pacingBudgetPassed") is not True:
                soft_target.append(f"{phase_ctx}: pacingBudgetPassed is {entry.get('pacingBudgetPassed')!r}, expected True")

        if "jankPercent" in entry and (
            not _is_finite_number(entry.get("jankPercent"))
            or float(entry["jankPercent"]) < 0.0
            or float(entry["jankPercent"]) > 100.0
        ):
            errors.append(f"{phase_ctx}: invalid jankPercent {entry.get('jankPercent')!r}")

        for latency_field in ("p95Ms", "p99Ms"):
            if latency_field in entry and (
                not _is_finite_number(entry.get(latency_field)) or float(entry[latency_field]) < 0.0
            ):
                errors.append(f"{phase_ctx}: invalid {latency_field} {entry.get(latency_field)!r}")

        if "gpuSampleCount" in entry and not _is_non_negative_int(entry.get("gpuSampleCount")):
            errors.append(f"{phase_ctx}: invalid gpuSampleCount {entry.get('gpuSampleCount')!r}")

        # Enforce pacing ratio budget:
        # 1. When a baseline supplies maxPacingRatio for this phase, use it as the authoritative
        #    calibrated limit instead of clamping down to hardware DEFAULT_PHASE_MAX_PACING_RATIO.
        # 2. When no baseline maxPacingRatio is present, fall back to DEFAULT_PHASE_MAX_PACING_RATIO.
        # 3. If the report itself declares a stricter positive maxAllowedPacingRatio (for example,
        #    a physical-device run enforcing 1.25-1.75), honor the stricter limit.
        base_phase_cfg = baseline_phases.get(phase_name)
        if isinstance(base_phase_cfg, dict) and _is_finite_number(base_phase_cfg.get("maxPacingRatio")):
            effective_max_ratio: float | None = float(base_phase_cfg["maxPacingRatio"])
        else:
            effective_max_ratio = DEFAULT_PHASE_MAX_PACING_RATIO.get(phase_name)

        if metrics["maxAllowedPacingRatio"] is not None and metrics["maxAllowedPacingRatio"] > 0.0:
            effective_max_ratio = (
                min(effective_max_ratio, metrics["maxAllowedPacingRatio"])
                if effective_max_ratio is not None
                else metrics["maxAllowedPacingRatio"]
            )

        if (
            effective_max_ratio is not None
            and metrics["pacingRatio"] is not None
            and metrics["pacingRatio"] > effective_max_ratio
        ):
            soft_target.append(
                f"{path} ({backend}) phase={phase_name}: pacing ratio {metrics['pacingRatio']:.2f} "
                f"(budgetTier={tier}, emaFrameTimeMs={metrics['finalEmaFrameTimeMs']:.2f}ms / "
                f"targetFrameTimeMs={metrics['targetFrameTimeMs']:.2f}ms) exceeds maxPacingRatio "
                f"{effective_max_ratio:.2f}"
            )

        # Enforce peak pacing ratio budget (maxEmaFrameTimeMs / targetFrameTimeMs).
        if isinstance(base_phase_cfg, dict) and _is_finite_number(base_phase_cfg.get("maxPeakPacingRatio")):
            effective_max_peak_ratio = float(base_phase_cfg["maxPeakPacingRatio"])
        else:
            effective_max_peak_ratio = default_max_peak_ratio
        if metrics["maxAllowedPeakPacingRatio"] is not None and metrics["maxAllowedPeakPacingRatio"] > 0.0:
            effective_max_peak_ratio = min(effective_max_peak_ratio, metrics["maxAllowedPeakPacingRatio"])
        if (
            metrics["peakPacingRatio"] is not None
            and metrics["peakPacingRatio"] > effective_max_peak_ratio
        ):
            soft_target.append(
                f"{path} ({backend}) phase={phase_name}: peak pacing ratio {metrics['peakPacingRatio']:.2f} "
                f"(budgetTier={tier}, maxEmaFrameTimeMs={metrics['maxEmaFrameTimeMs']:.2f}ms / "
                f"targetFrameTimeMs={metrics['targetFrameTimeMs']:.2f}ms) exceeds maxPeakPacingRatio "
                f"{effective_max_peak_ratio:.2f}"
            )

        # Enforce jankPercent budget cap.
        if isinstance(base_phase_cfg, dict) and _is_finite_number(base_phase_cfg.get("maxJankPercent")):
            effective_max_jank = float(base_phase_cfg["maxJankPercent"])
        else:
            effective_max_jank = default_max_jank_pct
        if (
            metrics["maxAllowedJankPercent"] is not None
            and 0.0 <= metrics["maxAllowedJankPercent"] <= 100.0
        ):
            effective_max_jank = min(effective_max_jank, metrics["maxAllowedJankPercent"])
        if metrics["jankPercent"] is not None and metrics["jankPercent"] > effective_max_jank:
            soft_target.append(
                f"{path} ({backend}) phase={phase_name}: jankPercent {metrics['jankPercent']:.2f}% "
                f"exceeds maxJankPercent {effective_max_jank:.2f}%"
            )

        # Enforce p95 tail-latency budget cap.
        if isinstance(base_phase_cfg, dict) and _is_finite_number(base_phase_cfg.get("maxP95FrameTimeMs")):
            effective_max_p95 = float(base_phase_cfg["maxP95FrameTimeMs"])
        else:
            effective_max_p95 = default_max_p95_ms
        if metrics["maxAllowedP95FrameTimeMs"] is not None and metrics["maxAllowedP95FrameTimeMs"] > 0.0:
            effective_max_p95 = min(effective_max_p95, metrics["maxAllowedP95FrameTimeMs"])
        if metrics["p95Ms"] is not None and metrics["p95Ms"] > effective_max_p95:
            soft_target.append(
                f"{path} ({backend}) phase={phase_name}: p95Ms {metrics['p95Ms']:.2f}ms "
                f"exceeds maxP95FrameTimeMs {effective_max_p95:.2f}ms"
            )

    for expected_phase in EXPECTED_PHASES:
        if expected_phase not in seen_phases:
            errors.append(f"{path} ({backend}): missing required phase '{expected_phase}'")

    ramp = payload.get("governorRamp")
    if not isinstance(ramp, dict):
        errors.append(f"{path} ({backend}): missing 'governorRamp' object")
    else:
        provenance = ramp.get("provenance")
        if provenance != REQUIRED_LIVE_PROVENANCE:
            errors.append(
                f"{path} ({backend}): governorRamp.provenance is {provenance!r}, "
                f"expected {REQUIRED_LIVE_PROVENANCE!r}"
            )
        for flag in REQUIRED_LIVE_RAMP_TRUE_FLAGS:
            if ramp.get(flag) is not True:
                soft_target.append(f"{path} ({backend}): governorRamp.{flag} is {ramp.get(flag)!r}, expected True")

    if "thermalPresetCoordination" in payload:
        _, preset_errors = validate_preset_coordination_report_payload(
            payload.get("thermalPresetCoordination"),
            f"{path} ({backend}).thermalPresetCoordination",
        )
        errors.extend(preset_errors)

    summary = {
        "backend": backend,
        "workloadTierId": expected_tier_id,
        "baselineKey": baseline_key,
        "oscillationCount": osc,
        "maxAllowedOscillations": max_osc,
        "phaseCount": len(phases),
        "phases": phase_metrics,
        "provenance": ramp.get("provenance") if isinstance(ramp, dict) else None,
        "soakClassification": soak_classification,
        "thermalOverrideActive": payload.get("thermalOverrideActive"),
        "viewportWidthPx": vp_w if _is_non_negative_int(vp_w) else None,
        "viewportHeightPx": vp_h if _is_non_negative_int(vp_h) else None,
        "passed": bool(payload.get("passed")) and not errors,
    }
    return summary, errors


def validate_live_soak_report_payload(
    payload: Any,
    path: str,
    *,
    allow_ceiling_breach_candidate: bool = False,
    breach_warnings_out: list[str] | None = None,
    require_hardware_soak: bool = False,
) -> tuple[dict[str, Any] | None, list[str]]:
    """Validate an optional thermal-live-soak-report-<backend>.json artifact."""
    errors: list[str] = []
    soft_target = (
        breach_warnings_out
        if allow_ceiling_breach_candidate and breach_warnings_out is not None
        else errors
    )
    if not isinstance(payload, dict):
        return None, [f"{path}: live soak JSON root must be an object"]

    backend = str(payload.get("backend") or "").strip()
    if not backend:
        errors.append(f"{path}: missing required 'backend' field")
        backend = "unknown"

    if payload.get("schemaVersion") != SCHEMA_VERSION:
        errors.append(f"{path} ({backend}): unsupported schemaVersion {payload.get('schemaVersion')!r}")

    mode = payload.get("mode")
    if mode != REQUIRED_LIVE_SOAK_MODE:
        errors.append(f"{path} ({backend}): mode is {mode!r}, expected {REQUIRED_LIVE_SOAK_MODE!r}")
    errors.extend(
        validate_report_workload_contract(
            payload,
            f"{path} ({backend})",
            expected_tier_id=EXPECTED_LIVE_SOAK_WORKLOAD_TIER_ID,
        )
    )

    if payload.get("thermalOverrideActive") is not False:
        errors.append(
            f"{path} ({backend}): thermalOverrideActive must be False for live-sensor soak "
            f"(got {payload.get('thermalOverrideActive')!r})"
        )

    if not isinstance(payload.get("passed"), bool):
        errors.append(f"{path} ({backend}): report passed={payload.get('passed')!r}")
    elif not payload["passed"]:
        soft_target.append(f"{path} ({backend}): live soak report passed=False")

    if allow_ceiling_breach_candidate and breach_warnings_out is not None:
        raw_violations = payload.get("violations")
        if isinstance(raw_violations, list):
            for violation in raw_violations:
                if isinstance(violation, str) and violation.strip():
                    msg = f"{path} ({backend}): {violation.strip()}"
                    if msg not in breach_warnings_out:
                        breach_warnings_out.append(msg)

    duration_ms = payload.get("durationMs")
    if not _is_non_negative_int(duration_ms) or int(duration_ms) <= 0:
        errors.append(f"{path} ({backend}): invalid durationMs {duration_ms!r}")
    sample_count = payload.get("sampleCount")
    if not _is_non_negative_int(sample_count) or int(sample_count) <= 0:
        errors.append(f"{path} ({backend}): invalid sampleCount {sample_count!r}")
    viewport_w = payload.get("viewportWidthPx")
    viewport_h = payload.get("viewportHeightPx")
    if not _is_non_negative_int(viewport_w) or int(viewport_w) <= 0:
        errors.append(f"{path} ({backend}): invalid viewportWidthPx {viewport_w!r}")
    if not _is_non_negative_int(viewport_h) or int(viewport_h) <= 0:
        errors.append(f"{path} ({backend}): invalid viewportHeightPx {viewport_h!r}")
    if require_hardware_soak:
        errors.extend(
            validate_hardware_soak_fidelity_errors(
                subject=f"{path} ({backend})",
                soak_classification=payload.get("soakClassification"),
                used_software_gl_fallback=payload.get("usedSoftwareGlFallback"),
                viewport_width_px=viewport_w,
                viewport_height_px=viewport_h,
                expected_classification=HARDWARE_SOAK_CLASSIFICATION,
                min_shortcut_viewport_px=EMULATOR_SHORTCUT_VIEWPORT_PX,
            )
        )
    teleports_completed = payload.get("teleportsCompleted")
    if not _is_non_negative_int(teleports_completed):
        errors.append(f"{path} ({backend}): invalid teleportsCompleted {teleports_completed!r}")
    elif int(teleports_completed) < MIN_LIVE_SOAK_TELEPORTS:
        soft_target.append(
            f"{path} ({backend}): live soak teleportsCompleted {teleports_completed} "
            f"is below minimum {MIN_LIVE_SOAK_TELEPORTS}"
        )
    camera_orbit_steps = payload.get("cameraOrbitSteps")
    if not _is_non_negative_int(camera_orbit_steps):
        errors.append(f"{path} ({backend}): invalid cameraOrbitSteps {camera_orbit_steps!r}")

    workload = payload.get("workload")
    if not isinstance(workload, dict):
        errors.append(f"{path} ({backend}): missing or non-object 'workload' block")
    else:
        for pos_int_key in ("textureSizePx", "primTexturesPerRegion", "meshesPerRegion", "regionCount"):
            val = workload.get(pos_int_key)
            if not _is_non_negative_int(val) or int(val) <= 0:
                errors.append(f"{path} ({backend}).workload: invalid '{pos_int_key}' {val!r}")
        if not _is_non_negative_int(workload.get("extraAvatarsPerRegion")):
            errors.append(
                f"{path} ({backend}).workload: invalid 'extraAvatarsPerRegion' "
                f"{workload.get('extraAvatarsPerRegion')!r}"
            )
        errors.extend(
            _validate_texture_dimensions(
                workload,
                f"{path} ({backend}).workload",
                expected_tier_id=EXPECTED_LIVE_SOAK_WORKLOAD_TIER_ID,
                require_hardware_soak=require_hardware_soak,
            )
        )

    thermal = payload.get("thermalTelemetry")
    initial_headroom: float | None = None
    final_headroom: float | None = None
    max_headroom: float | None = None
    max_os_thermal_status: int | None = None
    valid_headroom_samples: int | None = None
    if not isinstance(thermal, dict):
        errors.append(f"{path} ({backend}): missing or non-object 'thermalTelemetry' block")
    else:
        for hr_key in (
            "initialThermalHeadroom",
            "finalThermalHeadroom",
            "minThermalHeadroom",
            "maxThermalHeadroom",
        ):
            if hr_key not in thermal or not _is_nullable_non_negative_finite_number(thermal.get(hr_key)):
                errors.append(f"{path} ({backend}).thermalTelemetry: invalid '{hr_key}' {thermal.get(hr_key)!r}")
        delta_val = thermal.get("headroomDelta")
        if "headroomDelta" not in thermal or (delta_val is not None and not _is_finite_number(delta_val)):
            errors.append(f"{path} ({backend}).thermalTelemetry: invalid 'headroomDelta' {delta_val!r}")
        if not _is_non_negative_int(thermal.get("validHeadroomSampleCount")):
            errors.append(
                f"{path} ({backend}).thermalTelemetry: invalid 'validHeadroomSampleCount' "
                f"{thermal.get('validHeadroomSampleCount')!r}"
            )
        else:
            valid_headroom_samples = int(thermal["validHeadroomSampleCount"])
        if not _is_non_negative_int(thermal.get("maxOsThermalStatus")):
            errors.append(
                f"{path} ({backend}).thermalTelemetry: invalid 'maxOsThermalStatus' "
                f"{thermal.get('maxOsThermalStatus')!r}"
            )
        else:
            max_os_thermal_status = int(thermal["maxOsThermalStatus"])
        pressures = thermal.get("observedThermalPressures")
        if not isinstance(pressures, list) or not pressures or any(p not in VALID_THERMAL_PRESSURES for p in pressures):
            errors.append(
                f"{path} ({backend}).thermalTelemetry: invalid 'observedThermalPressures' {pressures!r}"
            )
        hr_tiers = thermal.get("observedHeadroomTiers")
        if not isinstance(hr_tiers, list) or not hr_tiers or any(t not in VALID_HEADROOM_TIERS for t in hr_tiers):
            errors.append(
                f"{path} ({backend}).thermalTelemetry: invalid 'observedHeadroomTiers' {hr_tiers!r}"
            )
        if not isinstance(thermal.get("sawPreferPowerEfficiencyTrue"), bool):
            errors.append(
                f"{path} ({backend}).thermalTelemetry: non-boolean 'sawPreferPowerEfficiencyTrue' "
                f"{thermal.get('sawPreferPowerEfficiencyTrue')!r}"
            )
        if _is_non_negative_finite_number(thermal.get("initialThermalHeadroom")):
            initial_headroom = float(thermal["initialThermalHeadroom"])
        if _is_non_negative_finite_number(thermal.get("finalThermalHeadroom")):
            final_headroom = float(thermal["finalThermalHeadroom"])
        if _is_non_negative_finite_number(thermal.get("maxThermalHeadroom")):
            max_headroom = float(thermal["maxThermalHeadroom"])

    pacing = payload.get("framePacing")
    final_ema: float | None = None
    max_ema: float | None = None
    target_ms: float | None = None
    final_ratio: float | None = None
    peak_ratio: float | None = None
    max_allowed_ratio: float | None = None
    jank_pct: float | None = None
    p95_ms: float | None = None
    p99_ms: float | None = None
    if not isinstance(pacing, dict):
        errors.append(f"{path} ({backend}): missing or non-object 'framePacing' block")
    else:
        for pos_float_key in (
            "finalEmaFrameTimeMs",
            "maxEmaFrameTimeMs",
            "meanEmaFrameTimeMs",
            "targetFrameTimeMs",
            "finalPacingRatio",
            "maxAllowedPacingRatio",
        ):
            val = pacing.get(pos_float_key)
            if not _is_finite_number(val) or float(val) <= 0.0:
                errors.append(f"{path} ({backend}).framePacing: invalid '{pos_float_key}' {val!r}")
        if _is_finite_number(pacing.get("finalEmaFrameTimeMs")):
            final_ema = float(pacing["finalEmaFrameTimeMs"])
        if _is_finite_number(pacing.get("maxEmaFrameTimeMs")):
            max_ema = float(pacing["maxEmaFrameTimeMs"])
        if _is_finite_number(pacing.get("targetFrameTimeMs")) and float(pacing["targetFrameTimeMs"]) > 0.0:
            target_ms = float(pacing["targetFrameTimeMs"])
        if final_ema is not None and max_ema is not None and max_ema + 1e-4 < final_ema:
            errors.append(
                f"{path} ({backend}).framePacing: maxEmaFrameTimeMs ({max_ema}) < finalEmaFrameTimeMs ({final_ema})"
            )
        if _is_finite_number(pacing.get("finalPacingRatio")):
            final_ratio = float(pacing["finalPacingRatio"])
        if _is_finite_number(pacing.get("maxAllowedPacingRatio")):
            max_allowed_ratio = float(pacing["maxAllowedPacingRatio"])
        if final_ratio is not None and max_allowed_ratio is not None and final_ratio > max_allowed_ratio:
            soft_target.append(
                f"{path} ({backend}): live soak finalPacingRatio {final_ratio:.2f} "
                f"exceeds maxAllowedPacingRatio {max_allowed_ratio:.2f}"
            )
        if max_ema is not None and target_ms is not None:
            peak_ratio = max_ema / target_ms
            effective_live_peak_limit = DEFAULT_LIVE_SOAK_MAX_PEAK_PACING_RATIO
            raw_peak_limit = pacing.get("maxAllowedPeakPacingRatio")
            if _is_finite_number(raw_peak_limit) and float(raw_peak_limit) > 0.0:
                effective_live_peak_limit = min(effective_live_peak_limit, float(raw_peak_limit))
            if peak_ratio > effective_live_peak_limit:
                soft_target.append(
                    f"{path} ({backend}): live soak peakPacingRatio {peak_ratio:.2f} "
                    f"(maxEmaFrameTimeMs={max_ema:.2f}ms / targetFrameTimeMs={target_ms:.2f}ms) "
                    f"exceeds maxPeakPacingRatio {effective_live_peak_limit:.2f}"
                )
        jank = pacing.get("jankPercent")
        if not _is_finite_number(jank) or float(jank) < 0.0 or float(jank) > 100.0:
            errors.append(f"{path} ({backend}).framePacing: invalid 'jankPercent' {jank!r}")
        else:
            jank_pct = float(jank)
            effective_live_jank_limit = DEFAULT_LIVE_SOAK_MAX_JANK_PERCENT
            raw_jank_limit = pacing.get("maxAllowedJankPercent")
            if _is_finite_number(raw_jank_limit) and 0.0 <= float(raw_jank_limit) <= 100.0:
                effective_live_jank_limit = min(effective_live_jank_limit, float(raw_jank_limit))
            if jank_pct > effective_live_jank_limit:
                soft_target.append(
                    f"{path} ({backend}): live soak jankPercent {jank_pct:.2f}% "
                    f"exceeds maxJankPercent {effective_live_jank_limit:.2f}%"
                )
        for latency_key in ("p95Ms", "p99Ms"):
            if not _is_non_negative_finite_number(pacing.get(latency_key)):
                errors.append(f"{path} ({backend}).framePacing: invalid '{latency_key}' {pacing.get(latency_key)!r}")
        if _is_non_negative_finite_number(pacing.get("p95Ms")):
            p95_ms = float(pacing["p95Ms"])
            effective_live_p95_limit = DEFAULT_LIVE_SOAK_MAX_P95_MS
            raw_p95_limit = pacing.get("maxAllowedP95FrameTimeMs")
            if _is_finite_number(raw_p95_limit) and float(raw_p95_limit) > 0.0:
                effective_live_p95_limit = min(effective_live_p95_limit, float(raw_p95_limit))
            if p95_ms > effective_live_p95_limit:
                soft_target.append(
                    f"{path} ({backend}): live soak p95Ms {p95_ms:.2f}ms "
                    f"exceeds maxP95FrameTimeMs {effective_live_p95_limit:.2f}ms"
                )
        if _is_non_negative_finite_number(pacing.get("p99Ms")):
            p99_ms = float(pacing["p99Ms"])
            effective_live_p99_limit = DEFAULT_LIVE_SOAK_MAX_P99_MS
            raw_p99_limit = pacing.get("maxAllowedP99FrameTimeMs")
            if _is_finite_number(raw_p99_limit) and float(raw_p99_limit) > 0.0:
                effective_live_p99_limit = min(effective_live_p99_limit, float(raw_p99_limit))
            if p99_ms > effective_live_p99_limit:
                soft_target.append(
                    f"{path} ({backend}): live soak p99Ms {p99_ms:.2f}ms "
                    f"exceeds maxP99FrameTimeMs {effective_live_p99_limit:.2f}ms"
                )
        if not _is_non_negative_int(pacing.get("gpuSampleCount")):
            errors.append(
                f"{path} ({backend}).framePacing: invalid 'gpuSampleCount' {pacing.get('gpuSampleCount')!r}"
            )

    osc = payload.get("oscillationCount")
    max_osc = payload.get("maxAllowedOscillations")
    if not _is_non_negative_int(osc):
        errors.append(f"{path} ({backend}): invalid oscillationCount {osc!r}")
    if not _is_non_negative_int(max_osc):
        errors.append(f"{path} ({backend}): invalid maxAllowedOscillations {max_osc!r}")
    if _is_non_negative_int(osc) and _is_non_negative_int(max_osc) and int(osc) > int(max_osc):
        soft_target.append(
            f"{path} ({backend}): live soak oscillationCount {osc} exceeds maxAllowedOscillations {max_osc}"
        )

    transitions = payload.get("tierTransitions")
    if not isinstance(transitions, list) or not transitions or any(t not in VALID_BUDGET_TIERS for t in transitions):
        errors.append(f"{path} ({backend}): invalid 'tierTransitions' {transitions!r}")

    summary = {
        "backend": backend,
        "activeGraphicsApi": str(payload.get("activeGraphicsApi") or "").strip() or "—",
        "viewportWidthPx": viewport_w if _is_non_negative_int(viewport_w) else None,
        "viewportHeightPx": viewport_h if _is_non_negative_int(viewport_h) else None,
        "durationMs": duration_ms if _is_non_negative_int(duration_ms) else None,
        "sampleCount": sample_count if _is_non_negative_int(sample_count) else None,
        "teleportsCompleted": teleports_completed if _is_non_negative_int(teleports_completed) else None,
        "initialThermalHeadroom": initial_headroom,
        "finalThermalHeadroom": final_headroom,
        "maxThermalHeadroom": max_headroom,
        "validHeadroomSampleCount": valid_headroom_samples,
        "maxOsThermalStatus": max_os_thermal_status,
        "finalEmaFrameTimeMs": final_ema,
        "maxEmaFrameTimeMs": max_ema,
        "finalPacingRatio": final_ratio,
        "peakPacingRatio": peak_ratio,
        "maxAllowedPacingRatio": max_allowed_ratio,
        "jankPercent": jank_pct,
        "p95Ms": p95_ms,
        "p99Ms": p99_ms,
        "oscillationCount": osc if _is_non_negative_int(osc) else None,
        "maxAllowedOscillations": max_osc if _is_non_negative_int(max_osc) else None,
        "passed": bool(payload.get("passed")) and not errors,
    }
    return summary, errors


def validate_preset_coordination_report_payload(
    payload: Any,
    path: str,
) -> tuple[dict[str, Any] | None, list[str]]:
    """Strictly validate a thermal-preset-coordination-{bridge,soak}-report.json payload."""
    if not isinstance(payload, dict):
        return None, [f"{path}: preset coordination JSON root must be an object"]

    errors: list[str] = []

    step_down_hold_ms = payload.get("stepDownHoldMs")
    if not _is_non_negative_int(step_down_hold_ms) or int(step_down_hold_ms) != EXPECTED_PRESET_STEP_DOWN_HOLD_MS:
        errors.append(
            f"{path}: invalid stepDownHoldMs {step_down_hold_ms!r}, "
            f"expected {EXPECTED_PRESET_STEP_DOWN_HOLD_MS}"
        )

    cooldown_hold_ms = payload.get("cooldownHoldMs")
    if not _is_non_negative_int(cooldown_hold_ms) or int(cooldown_hold_ms) != EXPECTED_PRESET_COOLDOWN_HOLD_MS:
        errors.append(
            f"{path}: invalid cooldownHoldMs {cooldown_hold_ms!r}, "
            f"expected {EXPECTED_PRESET_COOLDOWN_HOLD_MS}"
        )

    for flag in REQUIRED_PRESET_COORDINATION_TRUE_FLAGS:
        if payload.get(flag) is not True:
            errors.append(f"{path}: {flag} is {payload.get(flag)!r}, expected True")

    transitions = payload.get("presetTransitions")
    if (
        not isinstance(transitions, list)
        or not transitions
        or any(not isinstance(item, str) or item not in VALID_CELLULAR_DATA_SAVER_PRESETS for item in transitions)
    ):
        errors.append(f"{path}: invalid 'presetTransitions' {transitions!r}")
    elif transitions != EXPECTED_PRESET_TRANSITIONS:
        errors.append(
            f"{path}: presetTransitions {transitions!r} does not match expected "
            f"{EXPECTED_PRESET_TRANSITIONS!r}"
        )

    osc = payload.get("oscillationCount")
    if not _is_non_negative_int(osc):
        errors.append(f"{path}: invalid oscillationCount {osc!r}")
    elif int(osc) != EXPECTED_PRESET_OSCILLATION_COUNT:
        errors.append(
            f"{path}: oscillationCount {osc!r} does not match expected "
            f"{EXPECTED_PRESET_OSCILLATION_COUNT}"
        )

    base_name = os.path.basename(path)
    kind = "bridge" if "bridge" in base_name else ("soak" if "soak" in base_name else "embedded")
    summary = {
        "file": base_name,
        "kind": kind,
        "stepDownHoldMs": int(step_down_hold_ms) if _is_non_negative_int(step_down_hold_ms) else None,
        "cooldownHoldMs": int(cooldown_hold_ms) if _is_non_negative_int(cooldown_hold_ms) else None,
        "presetTransitions": list(transitions) if isinstance(transitions, list) else [],
        "oscillationCount": int(osc) if _is_non_negative_int(osc) else None,
        "passed": not errors,
    }
    return summary, errors


def _is_non_negative_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value >= 0


def _is_nullable_non_negative_int(value: Any) -> bool:
    return value is None or _is_non_negative_int(value)


def _is_non_negative_finite_number(value: Any) -> bool:
    return _is_finite_number(value) and float(value) >= 0.0


def _is_nullable_non_negative_finite_number(value: Any) -> bool:
    return value is None or _is_non_negative_finite_number(value)


def validate_frame_telemetry_block(block: Any, context: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(block, dict):
        return [f"{context}: missing or non-object 'frameTelemetry' block"]

    for int_field in ("fps", "targetFps", "jankFrames", "sampleCount"):
        if int_field not in block or not _is_non_negative_int(block.get(int_field)):
            errors.append(f"{context}: invalid or missing integer '{int_field}' {block.get(int_field)!r}")

    for float_field in ("meanFrameMs", "cpuFrameMs", "gpuFrameMs", "jankPercent", "uiToSwapMs"):
        if float_field not in block or not _is_non_negative_finite_number(block.get(float_field)):
            errors.append(f"{context}: invalid or missing number '{float_field}' {block.get(float_field)!r}")

    if not isinstance(block.get("source"), str) or not block["source"].strip():
        errors.append(f"{context}: invalid or missing 'source' {block.get('source')!r}")

    percentiles = block.get("percentiles")
    if not isinstance(percentiles, dict):
        errors.append(f"{context}: missing or non-object 'percentiles'")
    else:
        for key in ("p50Ms", "p95Ms", "p99Ms"):
            if key not in percentiles or not _is_non_negative_finite_number(percentiles.get(key)):
                errors.append(f"{context}.percentiles: invalid or missing '{key}' {percentiles.get(key)!r}")

    phases = block.get("phases")
    if not isinstance(phases, dict):
        errors.append(f"{context}: missing or non-object 'phases'")
    else:
        for key in ("syncMs", "avatarSkinMs", "uiMs", "swapMs"):
            if key not in phases or not _is_non_negative_finite_number(phases.get(key)):
                errors.append(f"{context}.phases: invalid or missing '{key}' {phases.get(key)!r}")

    draw_load = block.get("drawLoad")
    if not isinstance(draw_load, dict):
        errors.append(f"{context}: missing or non-object 'drawLoad'")
    else:
        for key in ("drawCalls", "triangleCount"):
            if key not in draw_load or not _is_non_negative_int(draw_load.get(key)):
                errors.append(f"{context}.drawLoad: invalid or missing '{key}' {draw_load.get(key)!r}")
        if "kTris" not in draw_load or not _is_non_negative_finite_number(draw_load.get("kTris")):
            errors.append(f"{context}.drawLoad: invalid or missing 'kTris' {draw_load.get('kTris')!r}")

    memory = block.get("memory")
    if not isinstance(memory, dict):
        errors.append(f"{context}: missing or non-object 'memory'")
    else:
        for key in ("textureMb", "geometryMb", "shadowBufferMb", "trackedGpuMb"):
            if key not in memory or not _is_non_negative_int(memory.get(key)):
                errors.append(f"{context}.memory: invalid or missing '{key}' {memory.get(key)!r}")
        for key in ("nativePssMb", "graphicsPssMb", "totalPssMb"):
            if key not in memory or not _is_nullable_non_negative_int(memory.get(key)):
                errors.append(f"{context}.memory: invalid or missing '{key}' {memory.get(key)!r}")

    gpu = block.get("gpu")
    if not isinstance(gpu, dict):
        errors.append(f"{context}: missing or non-object 'gpu'")
    else:
        for key in ("meanMs", "p50Ms", "p95Ms"):
            if key not in gpu or not _is_nullable_non_negative_finite_number(gpu.get(key)):
                errors.append(f"{context}.gpu: invalid or missing '{key}' {gpu.get(key)!r}")
        if "sampleCount" not in gpu or not _is_non_negative_int(gpu.get("sampleCount")):
            errors.append(f"{context}.gpu: invalid or missing 'sampleCount' {gpu.get('sampleCount')!r}")
        if "source" not in gpu or (gpu.get("source") is not None and not isinstance(gpu.get("source"), str)):
            errors.append(f"{context}.gpu: invalid or missing 'source' {gpu.get('source')!r}")

    return errors


def _validate_asset_fetcher_block(block: Any, context: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(block, dict):
        return [f"{context}: missing or non-object asset fetcher block"]

    for int_field in ("ramHits", "diskHits", "misses", "httpErrors", "activeHttpRequests", "pending", "decodeCount", "httpFetchCount"):
        if int_field not in block or not _is_non_negative_int(block.get(int_field)):
            errors.append(f"{context}: invalid or missing integer '{int_field}' {block.get(int_field)!r}")

    for float_field in ("decodeAvgMs", "decodeMaxMs", "decodeLastMs", "httpFetchAvgMs", "httpFetchMaxMs", "httpFetchLastMs"):
        if float_field not in block or not _is_non_negative_finite_number(block.get(float_field)):
            errors.append(f"{context}: invalid or missing number '{float_field}' {block.get(float_field)!r}")

    for rate_field in ("ramHitRate", "diskHitRate"):
        if rate_field not in block or not _is_nullable_non_negative_finite_number(block.get(rate_field)):
            errors.append(f"{context}: invalid or missing rate '{rate_field}' {block.get(rate_field)!r}")

    return errors


def validate_asset_telemetry_block(block: Any, context: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(block, dict):
        return [f"{context}: missing or non-object 'assetTelemetry' block"]

    for channel in ("textures", "meshes", "materials"):
        errors.extend(_validate_asset_fetcher_block(block.get(channel), f"{context}.{channel}"))

    if "texturePreloadPending" not in block or not _is_non_negative_int(block.get("texturePreloadPending")):
        errors.append(f"{context}: invalid or missing 'texturePreloadPending' {block.get('texturePreloadPending')!r}")

    for rate_field in ("ramHitRate", "diskHitRate", "overallCacheHitRate"):
        if rate_field not in block or not _is_nullable_non_negative_finite_number(block.get(rate_field)):
            errors.append(f"{context}: invalid or missing rate '{rate_field}' {block.get(rate_field)!r}")

    return errors


def validate_network_telemetry_block(block: Any, context: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(block, dict):
        return [f"{context}: missing or non-object 'networkTelemetry' block"]

    for float_field in ("udpInKbps", "udpOutKbps", "packetLossRatio", "windowPacketLossRatio", "windowSeconds"):
        if float_field not in block or not _is_non_negative_finite_number(block.get(float_field)):
            errors.append(f"{context}: invalid or missing number '{float_field}' {block.get(float_field)!r}")

    for int_field in ("bytesIn", "bytesOut", "packetsSent", "packetsReceived", "packetsResent", "packetsLost", "eventQueuePollCount"):
        if int_field not in block or not _is_non_negative_int(block.get(int_field)):
            errors.append(f"{context}: invalid or missing integer '{int_field}' {block.get(int_field)!r}")

    for nullable_int in ("pingRttMs", "eventQueueLastPollMs", "eventQueueMaxPollMs"):
        if nullable_int not in block or not _is_nullable_non_negative_int(block.get(nullable_int)):
            errors.append(f"{context}: invalid or missing '{nullable_int}' {block.get(nullable_int)!r}")

    if "eventQueueAvgPollMs" not in block or not _is_nullable_non_negative_finite_number(block.get("eventQueueAvgPollMs")):
        errors.append(f"{context}: invalid or missing 'eventQueueAvgPollMs' {block.get('eventQueueAvgPollMs')!r}")

    return errors


def validate_sim_telemetry_block(block: Any, context: str) -> list[str]:
    if block is None:
        return []
    errors: list[str] = []
    if not isinstance(block, dict):
        return [f"{context}: non-object 'simTelemetry' block"]

    for nullable_float in (
        "simFps",
        "timeDilation",
        "physicsFps",
        "frameTimeMs",
        "netTimeMs",
        "physicsTimeMs",
        "scriptsTimeMs",
        "agentTimeMs",
        "imageTimeMs",
    ):
        if nullable_float not in block or not _is_nullable_non_negative_finite_number(block.get(nullable_float)):
            errors.append(f"{context}: invalid or missing '{nullable_float}' {block.get(nullable_float)!r}")

    if "packetLossRatio" not in block or not _is_non_negative_finite_number(block.get("packetLossRatio")):
        errors.append(f"{context}: invalid or missing 'packetLossRatio' {block.get('packetLossRatio')!r}")

    for nullable_int in ("pingRttMs", "activeAgents", "activeScripts"):
        if nullable_int not in block or not _is_nullable_non_negative_int(block.get(nullable_int)):
            errors.append(f"{context}: invalid or missing '{nullable_int}' {block.get(nullable_int)!r}")

    if "updatedAtMs" not in block or not _is_non_negative_int(block.get("updatedAtMs")):
        errors.append(f"{context}: invalid or missing 'updatedAtMs' {block.get('updatedAtMs')!r}")

    return errors


def validate_diagnostics_snapshot(payload: Any, path: str) -> list[str]:
    if not isinstance(payload, dict):
        return [f"{path}: SceneDiagnostics JSON root must be an object"]

    errors: list[str] = []
    if payload.get("schemaVersion") != 1:
        errors.append(f"{path}: unsupported SceneDiagnostics schemaVersion {payload.get('schemaVersion')!r}")

    errors.extend(validate_frame_telemetry_block(payload.get("frameTelemetry"), f"{path}.frameTelemetry"))
    errors.extend(validate_asset_telemetry_block(payload.get("assetTelemetry"), f"{path}.assetTelemetry"))
    errors.extend(validate_network_telemetry_block(payload.get("networkTelemetry"), f"{path}.networkTelemetry"))

    if "simTelemetry" not in payload:
        errors.append(f"{path}: missing required 'simTelemetry' key")
    else:
        errors.extend(validate_sim_telemetry_block(payload.get("simTelemetry"), f"{path}.simTelemetry"))

    errors.extend(validate_thermal_governor_block(payload.get("thermalGovernor"), f"{path}.thermalGovernor"))
    return errors


def _format_metric_value(metric_key: str, value: float, *, spaced: bool = False) -> str:
    if metric_key == "pacingRatio":
        return f"{value:.2f}x"
    if metric_key == "jankPercent":
        return f"{value:.2f}%"
    return f"{value:.2f} ms" if spaced else f"{value:.2f}ms"


def compute_regression_pct(actual: float, baseline: float) -> float:
    """Return regression percentage for lower-is-better latency metrics (positive = slower)."""
    if baseline == 0.0:
        if actual == 0.0:
            return 0.0
        return 100.0 if actual > 0.0 else -100.0
    return ((actual - baseline) / abs(baseline)) * 100.0


def compare_against_baseline(
    summaries: list[dict[str, Any]],
    baseline: dict[str, Any] | None,
    *,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    fail_on_new: bool = False,
    strict_pending_calibration: bool = False,
    max_pending_calibration_age_days: float | None = None,
    now_utc: datetime | None = None,
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> dict[str, Any]:
    """Compare per-backend, per-phase frame-pacing metrics against a versioned baseline."""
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
    pending_uncalibrated_tiers = get_pending_uncalibrated_tiers(baseline)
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
    min_delta_map = defaults.get("minDeltaAbs", {}) if isinstance(defaults.get("minDeltaAbs"), dict) else {}
    default_min_rel_cap = resolve_min_delta_rel_cap(existing_defaults=defaults)
    baseline_backends = baseline.get("backends", {}) if isinstance(baseline, dict) else {}

    rows: list[dict[str, Any]] = []
    warnings: list[str] = []
    failures: list[str] = []
    missing_failures: list[str] = []
    regression_failures: list[str] = []
    unbaselined_failures: list[str] = []

    present_backends = {_summary_baseline_key(summary) for summary in summaries}

    if isinstance(baseline_backends, dict):
        for expected_backend in sorted(baseline_backends.keys()):
            if expected_backend in present_backends:
                continue
            base_backend = baseline_backends.get(expected_backend)
            base_phases = base_backend.get("phases", {}) if isinstance(base_backend, dict) else {}
            msg = (
                f"Expected thermal stability backend {expected_backend!r} from baseline "
                "was missing from this run."
            )
            failures.append(msg)
            missing_failures.append(msg)
            for phase_name in EXPECTED_PHASES:
                base_phase = base_phases.get(phase_name) if isinstance(base_phases, dict) else None
                if not isinstance(base_phase, dict):
                    continue
                for metric_key in BASELINE_COMPARISON_METRICS:
                    base_raw = base_phase.get(metric_key)
                    if not _is_finite_number(base_raw):
                        continue
                    rows.append({
                        "key": f"{expected_backend}::{phase_name}::{metric_key}",
                        "backend": expected_backend,
                        "phase": phase_name,
                        "budgetTier": None,
                        "metric": metric_key,
                        "baseline": float(base_raw),
                        "actual": None,
                        "deltaPct": None,
                        "status": STATUS_MISSING,
                    })

    for summary in sorted(summaries, key=_summary_baseline_key):
        backend = _summary_baseline_key(summary)
        base_backend = baseline_backends.get(backend) if isinstance(baseline_backends, dict) else None
        base_phases = base_backend.get("phases", {}) if isinstance(base_backend, dict) else {}

        for phase_name in EXPECTED_PHASES:
            phase_data = summary.get("phases", {}).get(phase_name)
            base_phase = base_phases.get(phase_name) if isinstance(base_phases, dict) else None
            if not isinstance(phase_data, dict):
                if isinstance(base_phase, dict):
                    msg = (
                        f"Expected thermal stability phase {backend}::{phase_name} "
                        "from baseline was missing from this run."
                    )
                    failures.append(msg)
                    missing_failures.append(msg)
                    for metric_key in BASELINE_COMPARISON_METRICS:
                        base_raw = base_phase.get(metric_key)
                        if not _is_finite_number(base_raw):
                            continue
                        rows.append({
                            "key": f"{backend}::{phase_name}::{metric_key}",
                            "backend": backend,
                            "phase": phase_name,
                            "budgetTier": None,
                            "metric": metric_key,
                            "baseline": float(base_raw),
                            "actual": None,
                            "deltaPct": None,
                            "status": STATUS_MISSING,
                        })
                continue
            tier = phase_data.get("budgetTier")

            for metric_key in BASELINE_COMPARISON_METRICS:
                actual = phase_data.get(metric_key)
                base_raw = base_phase.get(metric_key) if isinstance(base_phase, dict) else None
                key = f"{backend}::{phase_name}::{metric_key}"
                if actual is None or not _is_finite_number(actual):
                    if _is_finite_number(base_raw):
                        base_f = float(base_raw)
                        msg = (
                            f"Expected thermal stability metric {key} "
                            f"(baseline={_format_metric_value(metric_key, base_f)}) "
                            "was missing from this run."
                        )
                        failures.append(msg)
                        missing_failures.append(msg)
                        rows.append({
                            "key": key,
                            "backend": backend,
                            "phase": phase_name,
                            "budgetTier": tier,
                            "metric": metric_key,
                            "baseline": base_f,
                            "actual": None,
                            "deltaPct": None,
                            "status": STATUS_MISSING,
                        })
                    continue
                actual_f = float(actual)

                if not _is_finite_number(base_raw):
                    new_status = STATUS_NEW
                    if fail_on_new:
                        report_tier_id = str(summary.get("workloadTierId") or "").strip()
                        if report_tier_id and report_tier_id in pending_uncalibrated_tiers:
                            strict_failure_reason: str | None = None
                            if effective_strict_pending and isinstance(baseline, dict):
                                strict_failure_reason = evaluate_pending_calibration_strict(
                                    baseline,
                                    report_tier_id,
                                    max_age_days=resolved_max_pending_age_days,
                                    now_utc=now_utc,
                                    manifest_path=manifest_path,
                                )
                            if strict_failure_reason is not None:
                                new_status = STATUS_FAIL
                                stale_msg = (
                                    f"Unbaselined thermal stability metric {key} "
                                    f"(actual={_format_metric_value(metric_key, actual_f)}) "
                                    "cannot downgrade --fail-on-new under strict pendingCalibration enforcement: "
                                    f"{strict_failure_reason}; promote a calibrated baseline before merging."
                                )
                                failures.append(stale_msg)
                                unbaselined_failures.append(stale_msg)
                            else:
                                new_status = STATUS_WARN
                                warnings.append(
                                    f"Unbaselined thermal stability metric {key} "
                                    f"(actual={_format_metric_value(metric_key, actual_f)}) "
                                    f"belongs to canonical workload tier {report_tier_id!r} listed in "
                                    "workloadContract.pendingCalibration.targetTierFingerprints; "
                                    "warning until a calibrated baseline is promoted."
                                )
                        else:
                            new_status = STATUS_FAIL
                            new_msg = (
                                f"Unbaselined thermal stability metric {key} "
                                f"(actual={_format_metric_value(metric_key, actual_f)}) "
                                "is missing from the baseline file; add a calibrated baseline entry before merging."
                            )
                            failures.append(new_msg)
                            unbaselined_failures.append(new_msg)
                    rows.append({
                        "key": key,
                        "backend": backend,
                        "phase": phase_name,
                        "budgetTier": tier,
                        "metric": metric_key,
                        "baseline": None,
                        "actual": actual_f,
                        "deltaPct": None,
                        "status": new_status,
                    })
                    continue

                base_f = float(base_raw)
                raw_min_abs = float(min_delta_map.get(metric_key, DEFAULT_MIN_DELTA_ABS.get(metric_key, 0.0)))
                min_abs = resolve_noise_floor(
                    base_f,
                    min_delta_abs=raw_min_abs,
                    min_delta_rel_cap=default_min_rel_cap,
                    allow_uncapped=is_metric_uncapped_noise_floor(defaults, metric_key),
                )
                abs_diff = abs(actual_f - base_f)
                delta_pct = compute_regression_pct(actual_f, base_f)

                if abs_diff < min_abs:
                    status = STATUS_OK
                elif delta_pct >= default_hard:
                    status = STATUS_FAIL
                    reg_msg = (
                        f"Hard thermal pacing regression in {backend} phase={phase_name} "
                        f"(budgetTier={tier}, metric={metric_key}): actual={_format_metric_value(metric_key, actual_f)} "
                        f"vs baseline={_format_metric_value(metric_key, base_f)} "
                        f"({delta_pct:+.1f}%, hard threshold=+{default_hard:.1f}%)"
                    )
                    failures.append(reg_msg)
                    regression_failures.append(reg_msg)
                elif delta_pct >= default_soft:
                    status = STATUS_WARN
                    warnings.append(
                        f"Soft thermal pacing regression in {backend} phase={phase_name} "
                        f"(budgetTier={tier}, metric={metric_key}): actual={_format_metric_value(metric_key, actual_f)} "
                        f"vs baseline={_format_metric_value(metric_key, base_f)} "
                        f"({delta_pct:+.1f}%, soft threshold=+{default_soft:.1f}%)"
                    )
                elif delta_pct <= -default_soft:
                    status = STATUS_IMPROVED
                else:
                    status = STATUS_OK

                rows.append({
                    "key": key,
                    "backend": backend,
                    "phase": phase_name,
                    "budgetTier": tier,
                    "metric": metric_key,
                    "baseline": base_f,
                    "actual": actual_f,
                    "deltaPct": delta_pct,
                    "status": status,
                })

    return {
        "rows": rows,
        "warnings": warnings,
        "failures": failures,
        "missingFailures": missing_failures,
        "regressionFailures": regression_failures,
        "unbaselinedFailures": unbaselined_failures,
        "defaults": {
            "softThresholdPct": default_soft,
            "hardThresholdPct": default_hard,
            "minDeltaRelCap": default_min_rel_cap,
        },
    }


def compare_live_soak_against_baseline(
    live_soak_summaries: list[dict[str, Any]],
    baseline: dict[str, Any] | None,
    *,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    fail_on_new: bool = False,
) -> dict[str, Any]:
    """Compare live-soak frame-pacing metrics against a versioned physical baseline."""
    rows: list[dict[str, Any]] = []
    warnings: list[str] = []
    regression_failures: list[str] = []
    unbaselined_failures: list[str] = []
    failed_backends: set[str] = set()
    if not isinstance(baseline, dict) or not live_soak_summaries:
        return {
            "rows": rows,
            "warnings": warnings,
            "regressionFailures": regression_failures,
            "unbaselinedFailures": unbaselined_failures,
            "failedBackends": failed_backends,
        }

    defaults = baseline.get("defaults", {}) if isinstance(baseline.get("defaults"), dict) else {}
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
    min_delta_map = defaults.get("minDeltaAbs", {}) if isinstance(defaults.get("minDeltaAbs"), dict) else {}
    default_min_rel_cap = resolve_min_delta_rel_cap(existing_defaults=defaults)
    baseline_backends = baseline.get("backends", {}) if isinstance(baseline.get("backends"), dict) else {}

    for soak_summary in sorted(live_soak_summaries, key=lambda entry: str(entry.get("backend", ""))):
        backend = str(soak_summary.get("backend") or "").strip()
        if not backend:
            continue
        actual_values = {
            "finalEmaFrameTimeMs": soak_summary.get("finalEmaFrameTimeMs"),
            "maxEmaFrameTimeMs": soak_summary.get("maxEmaFrameTimeMs"),
            "pacingRatio": soak_summary.get("finalPacingRatio"),
            "jankPercent": soak_summary.get("jankPercent"),
            "p95Ms": soak_summary.get("p95Ms"),
        }
        base_backend = baseline_backends.get(backend)
        if not isinstance(base_backend, dict) and "-" in backend:
            base_backend = baseline_backends.get(backend.split("-", 1)[0])

        base_live_cfg: dict[str, Any] | None = None
        if isinstance(base_backend, dict):
            raw_live_cfg = base_backend.get("liveSoak")
            if isinstance(raw_live_cfg, dict):
                base_live_cfg = raw_live_cfg
            elif not fail_on_new:
                base_phases = base_backend.get("phases", {})
                if isinstance(base_phases, dict):
                    fallback_cfg = base_phases.get("elevated") or base_phases.get("nominal")
                    if isinstance(fallback_cfg, dict):
                        base_live_cfg = fallback_cfg

        if not isinstance(base_live_cfg, dict):
            if fail_on_new:
                for metric_key in BASELINE_COMPARISON_METRICS:
                    actual = actual_values.get(metric_key)
                    if actual is None or not _is_finite_number(actual):
                        continue
                    actual_f = float(actual)
                    row_key = f"{backend}::live_soak::{metric_key}"
                    new_msg = (
                        f"Unbaselined live-soak thermal stability metric {row_key} "
                        f"(actual={_format_metric_value(metric_key, actual_f)}) "
                        "is missing from the baseline file; add a calibrated liveSoak baseline entry before merging."
                    )
                    unbaselined_failures.append(new_msg)
                    failed_backends.add(backend)
                    rows.append({
                        "key": row_key,
                        "backend": backend,
                        "phase": "live_soak",
                        "budgetTier": "LIVE_SOAK",
                        "metric": metric_key,
                        "baseline": None,
                        "actual": actual_f,
                        "deltaPct": None,
                        "status": STATUS_FAIL,
                    })
            continue

        for metric_key in BASELINE_COMPARISON_METRICS:
            actual = actual_values.get(metric_key)
            base_raw = base_live_cfg.get(metric_key)
            if actual is None or not _is_finite_number(actual):
                continue
            actual_f = float(actual)
            if not _is_finite_number(base_raw):
                if fail_on_new:
                    row_key = f"{backend}::live_soak::{metric_key}"
                    new_msg = (
                        f"Unbaselined live-soak thermal stability metric {row_key} "
                        f"(actual={_format_metric_value(metric_key, actual_f)}) "
                        "is missing from the baseline file; add a calibrated liveSoak baseline entry before merging."
                    )
                    unbaselined_failures.append(new_msg)
                    failed_backends.add(backend)
                    rows.append({
                        "key": row_key,
                        "backend": backend,
                        "phase": "live_soak",
                        "budgetTier": "LIVE_SOAK",
                        "metric": metric_key,
                        "baseline": None,
                        "actual": actual_f,
                        "deltaPct": None,
                        "status": STATUS_FAIL,
                    })
                continue
            base_f = float(base_raw)
            raw_min_abs = float(min_delta_map.get(metric_key, DEFAULT_MIN_DELTA_ABS.get(metric_key, 0.0)))
            min_abs = resolve_noise_floor(
                base_f,
                min_delta_abs=raw_min_abs,
                min_delta_rel_cap=default_min_rel_cap,
                allow_uncapped=is_metric_uncapped_noise_floor(defaults, metric_key),
            )
            abs_diff = abs(actual_f - base_f)
            delta_pct = compute_regression_pct(actual_f, base_f)
            if abs_diff < min_abs:
                status = STATUS_OK
            elif delta_pct >= default_hard:
                status = STATUS_FAIL
                reg_msg = (
                    f"Hard live-soak thermal pacing regression in {backend} "
                    f"(metric={metric_key}): actual={_format_metric_value(metric_key, actual_f)} "
                    f"vs baseline={_format_metric_value(metric_key, base_f)} "
                    f"({delta_pct:+.1f}%, hard threshold=+{default_hard:.1f}%)"
                )
                regression_failures.append(reg_msg)
                failed_backends.add(backend)
            elif delta_pct >= default_soft:
                status = STATUS_WARN
                warnings.append(
                    f"Soft live-soak thermal pacing regression in {backend} "
                    f"(metric={metric_key}): actual={_format_metric_value(metric_key, actual_f)} "
                    f"vs baseline={_format_metric_value(metric_key, base_f)} "
                    f"({delta_pct:+.1f}%, soft threshold=+{default_soft:.1f}%)"
                )
            elif delta_pct <= -default_soft:
                status = STATUS_IMPROVED
            else:
                status = STATUS_OK

            rows.append({
                "key": f"{backend}::live_soak::{metric_key}",
                "backend": backend,
                "phase": "live_soak",
                "budgetTier": "LIVE_SOAK",
                "metric": metric_key,
                "baseline": base_f,
                "actual": actual_f,
                "deltaPct": delta_pct,
                "status": status,
            })

    return {
        "rows": rows,
        "warnings": warnings,
        "regressionFailures": regression_failures,
        "unbaselinedFailures": unbaselined_failures,
        "failedBackends": failed_backends,
    }


def validate_baseline_workflow_alignment(
    baseline_doc: dict[str, Any],
    workflow_path: str,
    *,
    baseline_source: str = "<baseline>",
) -> None:
    """Verify baseline defaults match thermal-stability-baseline-refresh.yml defaults and env fallbacks."""
    validate_threshold_workflow_alignment(
        baseline_doc,
        workflow_path,
        baseline_source=baseline_source,
        job_id=("refresh-thermal-stability-baseline", "report-instrumentation"),
    )


def build_baseline_document(
    summaries: list[dict[str, Any]],
    existing_baseline: dict[str, Any] | None = None,
    *,
    live_soak_summaries: list[dict[str, Any]] | None = None,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    min_delta_rel_cap: float | None = None,
    provenance_commit_sha: str | None = None,
    provenance_timestamp_utc: str | None = None,
    provenance_device_profile: str | None = None,
    provenance_gpu_mode: str | None = None,
    provenance_workflow: str | None = None,
    provenance_run_id: str | None = None,
) -> dict[str, Any]:
    existing_defaults = existing_baseline.get("defaults", {}) if isinstance(existing_baseline, dict) else {}
    existing_provenance_raw = existing_baseline.get("provenance", {}) if isinstance(existing_baseline, dict) else {}
    existing_provenance = existing_provenance_raw if isinstance(existing_provenance_raw, dict) else {}
    existing_min_abs = (
        existing_defaults.get("minDeltaAbs", {})
        if isinstance(existing_defaults.get("minDeltaAbs"), dict)
        else {}
    )
    existing_backends = existing_baseline.get("backends", {}) if isinstance(existing_baseline, dict) else {}

    min_delta_abs = {
        key: float(existing_min_abs.get(key, default_val))
        for key, default_val in DEFAULT_MIN_DELTA_ABS.items()
    }

    backends: dict[str, dict[str, Any]] = {}
    if isinstance(existing_backends, dict):
        for backend_name, cfg in existing_backends.items():
            if isinstance(cfg, dict) and isinstance(cfg.get("phases"), dict):
                preserved_entry: dict[str, Any] = {
                    "phases": {
                        str(phase_name): dict(phase_cfg)
                        for phase_name, phase_cfg in cfg["phases"].items()
                        if isinstance(phase_cfg, dict)
                    }
                }
                if isinstance(cfg.get("liveSoak"), dict):
                    preserved_entry["liveSoak"] = dict(cfg["liveSoak"])
                backends[str(backend_name)] = preserved_entry

    for summary in sorted(summaries, key=_summary_baseline_key):
        backend = _summary_baseline_key(summary)
        existing_backend_entry = backends.get(backend, {})
        existing_phases = existing_backend_entry.get("phases", {})
        phases_out: dict[str, dict[str, float]] = dict(existing_phases)
        for phase_name in EXPECTED_PHASES:
            phase_data = summary.get("phases", {}).get(phase_name)
            if not isinstance(phase_data, dict):
                continue
            final_ema = phase_data.get("finalEmaFrameTimeMs")
            max_ema = phase_data.get("maxEmaFrameTimeMs")
            if final_ema is None or max_ema is None:
                continue
            prev_phase = existing_phases.get(phase_name, {})
            prev_max_ratio = prev_phase.get("maxPacingRatio")
            report_max_ratio = phase_data.get("maxAllowedPacingRatio")
            if _is_finite_number(prev_max_ratio) and float(prev_max_ratio) > 0.0:
                configured_ceiling = float(prev_max_ratio)
                if _is_finite_number(report_max_ratio) and float(report_max_ratio) > 0.0:
                    configured_ceiling = min(configured_ceiling, float(report_max_ratio))
            elif _is_finite_number(report_max_ratio) and float(report_max_ratio) > 0.0:
                configured_ceiling = float(report_max_ratio)
            else:
                configured_ceiling = float(DEFAULT_PHASE_MAX_PACING_RATIO[phase_name])
            max_ratio_val = round(max(configured_ceiling, 0.01), 2)
            pacing_ratio_raw = phase_data.get("pacingRatio")
            if pacing_ratio_raw is None:
                pacing_ratio_raw = prev_phase.get("pacingRatio", min(max_ratio_val, 1.0))
            pacing_ratio_val = round(max(float(pacing_ratio_raw), 0.01), 2)

            jank_raw = phase_data.get("jankPercent")
            if jank_raw is None:
                jank_raw = prev_phase.get("jankPercent", 0.0)
            jank_val = round(min(max(float(jank_raw), 0.0), 100.0), 2)

            p95_raw = phase_data.get("p95Ms")
            if p95_raw is None or float(p95_raw) <= 0.0:
                prev_p95 = prev_phase.get("p95Ms")
                p95_raw = prev_p95 if _is_finite_number(prev_p95) and float(prev_p95) > 0.0 else max(float(max_ema), float(final_ema), 0.1)
            p95_val = round(max(float(p95_raw), 0.1), 2)

            phases_out[phase_name] = {
                "finalEmaFrameTimeMs": round(max(float(final_ema), 0.1), 2),
                "maxEmaFrameTimeMs": round(max(float(max_ema), float(final_ema), 0.1), 2),
                "pacingRatio": pacing_ratio_val,
                "maxPacingRatio": max_ratio_val,
                "jankPercent": jank_val,
                "p95Ms": p95_val,
            }
        updated_entry: dict[str, Any] = {"phases": phases_out}
        if isinstance(existing_backend_entry.get("liveSoak"), dict):
            updated_entry["liveSoak"] = dict(existing_backend_entry["liveSoak"])
        backends[backend] = updated_entry

    for soak_summary in sorted(
        live_soak_summaries or [],
        key=lambda entry: str(entry.get("backend", "")),
    ):
        backend = str(soak_summary.get("backend") or "").strip()
        if not backend:
            continue
        target_backend = backend
        if target_backend not in backends and "-" in backend:
            prefix_backend = backend.split("-", 1)[0]
            if prefix_backend in backends:
                target_backend = prefix_backend
        if target_backend not in backends:
            continue

        final_ema = soak_summary.get("finalEmaFrameTimeMs")
        max_ema = soak_summary.get("maxEmaFrameTimeMs")
        if not _is_finite_number(final_ema) or not _is_finite_number(max_ema):
            continue

        prev_live = (
            backends[target_backend].get("liveSoak", {})
            if isinstance(backends[target_backend].get("liveSoak"), dict)
            else {}
        )
        prev_max_ratio = prev_live.get("maxPacingRatio")
        report_max_ratio = soak_summary.get("maxAllowedPacingRatio")
        if _is_finite_number(prev_max_ratio) and float(prev_max_ratio) > 0.0:
            configured_ceiling = float(prev_max_ratio)
            if _is_finite_number(report_max_ratio) and float(report_max_ratio) > 0.0:
                configured_ceiling = min(configured_ceiling, float(report_max_ratio))
        elif _is_finite_number(report_max_ratio) and float(report_max_ratio) > 0.0:
            configured_ceiling = float(report_max_ratio)
        else:
            configured_ceiling = float(DEFAULT_LIVE_SOAK_MAX_PACING_RATIO)

        pacing_ratio_raw = soak_summary.get("finalPacingRatio")
        if not _is_finite_number(pacing_ratio_raw) or float(pacing_ratio_raw) <= 0.0:
            prev_ratio = prev_live.get("pacingRatio")
            pacing_ratio_raw = prev_ratio if _is_finite_number(prev_ratio) and float(prev_ratio) > 0.0 else min(configured_ceiling, 1.0)
        pacing_ratio_val = round(max(float(pacing_ratio_raw), 0.01), 2)
        max_ratio_val = round(max(configured_ceiling, pacing_ratio_val, 0.01), 2)

        jank_raw = soak_summary.get("jankPercent")
        if not _is_finite_number(jank_raw):
            jank_raw = prev_live.get("jankPercent", 0.0)
        jank_val = round(min(max(float(jank_raw), 0.0), 100.0), 2)

        p95_raw = soak_summary.get("p95Ms")
        if not _is_finite_number(p95_raw) or float(p95_raw) <= 0.0:
            prev_p95 = prev_live.get("p95Ms")
            p95_raw = (
                prev_p95
                if _is_finite_number(prev_p95) and float(prev_p95) > 0.0
                else max(float(max_ema), float(final_ema), 0.1)
            )
        p95_val = round(max(float(p95_raw), 0.1), 2)

        backends[target_backend]["liveSoak"] = {
            "finalEmaFrameTimeMs": round(max(float(final_ema), 0.1), 2),
            "maxEmaFrameTimeMs": round(max(float(max_ema), float(final_ema), 0.1), 2),
            "pacingRatio": pacing_ratio_val,
            "maxPacingRatio": max_ratio_val,
            "jankPercent": jank_val,
            "p95Ms": p95_val,
        }

    provenance_doc = build_baseline_provenance(
        existing_provenance=existing_provenance,
        commit_sha=provenance_commit_sha,
        timestamp_utc=provenance_timestamp_utc,
        device_profile=provenance_device_profile,
        gpu_mode=provenance_gpu_mode,
        workflow=provenance_workflow,
        run_id=provenance_run_id,
        default_device_profile=DEFAULT_DEVICE_PROFILE,
        default_gpu_mode=DEFAULT_GPU_MODE,
    )
    resolved_soft, resolved_hard = resolve_threshold_defaults(
        existing_defaults=existing_defaults,
        soft_threshold_pct=soft_threshold_pct,
        hard_threshold_pct=hard_threshold_pct,
        default_soft_threshold_pct=DEFAULT_SOFT_THRESHOLD_PCT,
        default_hard_threshold_pct=DEFAULT_HARD_THRESHOLD_PCT,
    )

    resolved_min_rel_cap = resolve_min_delta_rel_cap(
        existing_defaults=existing_defaults,
        min_delta_rel_cap=min_delta_rel_cap,
    )
    defaults_doc: dict[str, Any] = {
        "softThresholdPct": resolved_soft,
        "hardThresholdPct": resolved_hard,
        "minDeltaRelCap": resolved_min_rel_cap,
    }
    if isinstance(existing_defaults.get("allowUncappedNoiseFloor"), bool):
        defaults_doc["allowUncappedNoiseFloor"] = existing_defaults["allowUncappedNoiseFloor"]
    if isinstance(existing_defaults.get("allowUncappedNoiseFloorByMetric"), dict):
        preserved_by_metric = {
            str(k): v
            for k, v in existing_defaults["allowUncappedNoiseFloorByMetric"].items()
            if isinstance(k, str) and k.strip() and isinstance(v, bool)
        }
        if preserved_by_metric:
            defaults_doc["allowUncappedNoiseFloorByMetric"] = preserved_by_metric
    defaults_doc["minDeltaAbs"] = min_delta_abs

    return {
        "schemaVersion": SCHEMA_VERSION,
        "provenance": provenance_doc,
        "workloadContract": build_baseline_workload_contract(REQUIRED_BASELINE_WORKLOAD_TIERS),
        "defaults": defaults_doc,
        "backends": {k: backends[k] for k in sorted(backends.keys())},
    }


def verify_directory_with_baseline(
    results_dir: str,
    *,
    require_reports: bool = True,
    baseline: dict[str, Any] | None = None,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    fail_on_regression: bool = True,
    fail_on_new: bool = False,
    allow_ceiling_breach_candidate: bool = False,
    require_hardware_soak: bool = False,
    strict_pending_calibration: bool = False,
    max_pending_calibration_age_days: float | None = None,
    now_utc: datetime | None = None,
    manifest_path: str = CANONICAL_WORKLOADS_PATH,
) -> tuple[list[dict[str, Any]], int, list[str], list[str], dict[str, Any]]:
    errors: list[str] = []
    breach_warnings: list[str] = []
    summaries: list[dict[str, Any]] = []

    report_files = sorted(
        set(
            _discover_files(results_dir, REPORT_GLOB)
            + _discover_files(results_dir, REGION_CROSSING_REPORT_GLOB)
        )
    )
    diag_files = sorted(
        set(
            _discover_files(results_dir, DIAGNOSTICS_GLOB)
            + _discover_files(results_dir, REGION_CROSSING_DIAGNOSTICS_GLOB)
        )
    )
    live_soak_report_files = _discover_files(results_dir, LIVE_SOAK_REPORT_GLOB)
    live_soak_diag_files = _discover_files(results_dir, LIVE_SOAK_DIAGNOSTICS_GLOB)
    preset_coordination_files = sorted(
        set(
            _discover_files(results_dir, PRESET_COORDINATION_BRIDGE_REPORT_GLOB)
            + _discover_files(results_dir, PRESET_COORDINATION_SOAK_REPORT_GLOB)
        )
    )
    live_soak_summaries: list[dict[str, Any]] = []
    preset_coordination_summaries: list[dict[str, Any]] = []

    if require_reports and not report_files:
        errors.append(f"No thermal stability reports matching '{REPORT_GLOB}' found under {results_dir!r}")
    if require_reports and not diag_files:
        errors.append(
            f"No SceneDiagnostics snapshots matching '{DIAGNOSTICS_GLOB}' found under {results_dir!r}"
        )

    for path in report_files:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{path}: failed to parse JSON: {exc}")
            continue
        summary, report_errors = validate_report_payload(
            payload,
            path,
            baseline=baseline,
            allow_ceiling_breach_candidate=allow_ceiling_breach_candidate,
            breach_warnings_out=breach_warnings,
            require_hardware_soak=require_hardware_soak,
        )
        if summary is not None:
            summaries.append(summary)
        errors.extend(report_errors)

    for path in diag_files:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{path}: failed to parse SceneDiagnostics JSON: {exc}")
            continue
        errors.extend(validate_diagnostics_snapshot(payload, path))

    for path in live_soak_report_files:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{path}: failed to parse live soak JSON: {exc}")
            continue
        soak_summary, soak_errors = validate_live_soak_report_payload(
            payload,
            path,
            allow_ceiling_breach_candidate=allow_ceiling_breach_candidate,
            breach_warnings_out=breach_warnings,
            require_hardware_soak=require_hardware_soak,
        )
        if soak_summary is not None:
            live_soak_summaries.append(soak_summary)
        errors.extend(soak_errors)

    for path in live_soak_diag_files:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{path}: failed to parse live soak SceneDiagnostics JSON: {exc}")
            continue
        errors.extend(validate_diagnostics_snapshot(payload, path))

    for path in preset_coordination_files:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{path}: failed to parse preset coordination JSON: {exc}")
            continue
        preset_summary, preset_errors = validate_preset_coordination_report_payload(payload, path)
        if preset_summary is not None:
            preset_coordination_summaries.append(preset_summary)
        errors.extend(preset_errors)

    comparison = compare_against_baseline(
        summaries,
        baseline,
        soft_threshold_pct=soft_threshold_pct,
        hard_threshold_pct=hard_threshold_pct,
        fail_on_new=fail_on_new,
        strict_pending_calibration=strict_pending_calibration,
        max_pending_calibration_age_days=max_pending_calibration_age_days,
        now_utc=now_utc,
        manifest_path=manifest_path,
    )
    live_soak_comparison = compare_live_soak_against_baseline(
        live_soak_summaries,
        baseline,
        soft_threshold_pct=soft_threshold_pct,
        hard_threshold_pct=hard_threshold_pct,
        fail_on_new=fail_on_new,
    )
    comparison["rows"].extend(live_soak_comparison["rows"])
    warnings = list(comparison["warnings"]) + list(live_soak_comparison["warnings"])
    missing_failures = list(comparison.get("missingFailures", []))
    regression_failures = list(comparison.get("regressionFailures", [])) + list(
        live_soak_comparison["regressionFailures"]
    )
    unbaselined_failures = list(comparison.get("unbaselinedFailures", [])) + list(
        live_soak_comparison.get("unbaselinedFailures", [])
    )
    if missing_failures:
        errors.extend(missing_failures)
        missing_backends = {
            row["backend"] for row in comparison["rows"] if row["status"] == STATUS_MISSING
        }
        for summary in summaries:
            if _summary_baseline_key(summary) in missing_backends:
                summary["passed"] = False
    if unbaselined_failures:
        errors.extend(unbaselined_failures)
        failed_backends = {
            row["backend"] for row in comparison["rows"] if row["status"] == STATUS_FAIL
        }
        for summary in summaries:
            if _summary_baseline_key(summary) in failed_backends:
                summary["passed"] = False
        for soak_summary in live_soak_summaries:
            if soak_summary.get("backend") in live_soak_comparison["failedBackends"]:
                soak_summary["passed"] = False
    if regression_failures:
        if fail_on_regression:
            errors.extend(regression_failures)
            failed_backends = {
                row["backend"] for row in comparison["rows"] if row["status"] == STATUS_FAIL
            }
            for summary in summaries:
                if _summary_baseline_key(summary) in failed_backends:
                    summary["passed"] = False
            for soak_summary in live_soak_summaries:
                if soak_summary.get("backend") in live_soak_comparison["failedBackends"]:
                    soak_summary["passed"] = False
        else:
            warnings.extend(regression_failures)

    comparison["breachWarnings"] = breach_warnings
    comparison["liveSoakSummaries"] = live_soak_summaries
    comparison["liveSoakDiagnosticsCount"] = len(live_soak_diag_files)
    comparison["presetCoordinationSummaries"] = preset_coordination_summaries
    return summaries, len(diag_files), errors, warnings, comparison


def verify_directory(
    results_dir: str,
    require_reports: bool = True,
    *,
    baseline: dict[str, Any] | None = None,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
) -> tuple[list[dict[str, Any]], int, list[str]]:
    summaries, diag_count, errors, _, _ = verify_directory_with_baseline(
        results_dir=results_dir,
        require_reports=require_reports,
        baseline=baseline,
        soft_threshold_pct=soft_threshold_pct,
        hard_threshold_pct=hard_threshold_pct,
    )
    return summaries, diag_count, errors


def render_markdown_summary(
    title: str,
    summaries: list[dict[str, Any]],
    diagnostics_count: int,
    errors: list[str],
    *,
    warnings: list[str] | None = None,
    breach_warnings: list[str] | None = None,
    comparison: dict[str, Any] | None = None,
    baseline_path: str = "",
    step_outcome: str = "",
) -> str:
    warnings = warnings or []
    breach_warnings = breach_warnings or []
    normalized_outcome = (step_outcome or "").strip().lower()
    upstream_failed = bool(normalized_outcome) and normalized_outcome != "success"

    live_soak_summaries = (
        comparison.get("liveSoakSummaries", [])
        if isinstance(comparison, dict) and isinstance(comparison.get("liveSoakSummaries"), list)
        else []
    )
    preset_coordination_summaries = (
        comparison.get("presetCoordinationSummaries", [])
        if isinstance(comparison, dict) and isinstance(comparison.get("presetCoordinationSummaries"), list)
        else []
    )
    lines = [
        f"## {title}",
        "",
        f"- Summary reports validated: **{len(summaries)}**",
        f"- SceneDiagnostics JSON snapshots validated: **{diagnostics_count}**",
    ]
    if live_soak_summaries:
        lines.append(f"- Live-sensor sustained soak reports validated: **{len(live_soak_summaries)}**")
    if preset_coordination_summaries:
        lines.append(f"- Preset-coordination reports validated: **{len(preset_coordination_summaries)}**")
    if normalized_outcome:
        lines.append(f"- Upstream instrumentation step outcome: `{normalized_outcome}`")
    if baseline_path:
        lines.append(f"- Baseline: `{baseline_path}`")
    lines.append("")

    if upstream_failed:
        if not summaries and not errors:
            lines.append(
                f"Baseline comparison was skipped because the upstream instrumentation step ended with outcome "
                f"`{normalized_outcome}` and produced no thermal stability JSON reports."
            )
        elif not summaries:
            lines.append(
                f"Baseline comparison was skipped because the upstream instrumentation step ended with outcome "
                f"`{normalized_outcome}` and produced no valid thermal stability summaries "
                f"(see validation errors below)."
            )
        else:
            lines.append(
                f"Upstream instrumentation step ended with outcome `{normalized_outcome}`. "
                f"Partial thermal stability results collected before failure are listed below "
                f"(missing baseline backends/metrics omitted):"
            )
        lines.append("")

    if summaries:
        lines.extend([
            "| Backend | Provenance | Phases | Oscillations | Limit | Status |",
            "| --- | --- | ---: | ---: | ---: | --- |",
        ])
        for item in sorted(summaries, key=_summary_baseline_key):
            status = "PASS" if item["passed"] else "FAIL"
            provenance = item.get("provenance") or "—"
            lines.append(
                f"| `{_summary_baseline_key(item)}` | `{provenance}` | {item['phaseCount']} | {item['oscillationCount']} "
                f"| {item['maxAllowedOscillations']} | {status} |"
            )
        lines.append("")

    rows = comparison.get("rows", []) if isinstance(comparison, dict) else []
    display_rows = (
        [row for row in rows if row.get("status") != STATUS_MISSING]
        if upstream_failed
        else rows
    )
    if display_rows:
        lines.extend([
            "### Phase Pacing & Baseline Comparison",
            "",
            "| Backend | Phase | Tier | Metric | Baseline | Actual | Delta | Status |",
            "| :--- | :--- | :--- | :--- | ---: | ---: | ---: | :--- |",
        ])
        for row in display_rows:
            base_str = (
                _format_metric_value(row["metric"], row["baseline"], spaced=True)
                if row["baseline"] is not None
                else "—"
            )
            actual_str = (
                _format_metric_value(row["metric"], row["actual"], spaced=True)
                if row["actual"] is not None
                else "—"
            )
            delta_str = f"{row['deltaPct']:+.1f}%" if row["deltaPct"] is not None else "—"
            tier_str = f"`{row['budgetTier']}`" if row.get("budgetTier") else "—"
            lines.append(
                f"| `{row['backend']}` | `{row['phase']}` | {tier_str} | `{row['metric']}` "
                f"| {base_str} | {actual_str} | {delta_str} | **{row['status']}** |"
            )
        lines.append("")

    if live_soak_summaries:
        lines.extend([
            "### Live-Sensor Sustained Thermal Soak",
            "",
            "| Backend | API | Viewport | Duration | Teleports | Headroom (Init -> Final / Max) | Peak OS Thermal | Final / Max EMA | Pacing Ratio | Oscillations | Status |",
            "| :--- | :--- | :--- | ---: | ---: | :--- | ---: | ---: | ---: | ---: | :--- |",
        ])
        for item in sorted(live_soak_summaries, key=lambda entry: str(entry.get("backend", ""))):
            vp_w = item.get("viewportWidthPx")
            vp_h = item.get("viewportHeightPx")
            vp_str = f"{vp_w}x{vp_h}" if vp_w and vp_h else "—"
            dur_ms = item.get("durationMs")
            dur_str = f"{dur_ms / 1000.0:.1f}s" if isinstance(dur_ms, (int, float)) else "—"
            tp_str = str(item["teleportsCompleted"]) if item.get("teleportsCompleted") is not None else "—"
            init_hr = item.get("initialThermalHeadroom")
            final_hr = item.get("finalThermalHeadroom")
            max_hr = item.get("maxThermalHeadroom")
            if init_hr is not None and final_hr is not None and max_hr is not None:
                hr_str = f"{init_hr:.2f} -> {final_hr:.2f} (max {max_hr:.2f})"
            else:
                hr_str = "unavailable"
            os_status = item.get("maxOsThermalStatus")
            os_str = str(os_status) if os_status is not None else "—"
            final_ema = item.get("finalEmaFrameTimeMs")
            max_ema = item.get("maxEmaFrameTimeMs")
            ema_str = (
                f"{final_ema:.2f} / {max_ema:.2f} ms"
                if final_ema is not None and max_ema is not None
                else "—"
            )
            ratio = item.get("finalPacingRatio")
            ratio_limit = item.get("maxAllowedPacingRatio")
            ratio_str = (
                f"{ratio:.2f}x / {ratio_limit:.2f}x"
                if ratio is not None and ratio_limit is not None
                else "—"
            )
            osc = item.get("oscillationCount")
            max_osc = item.get("maxAllowedOscillations")
            osc_str = f"{osc} / {max_osc}" if osc is not None and max_osc is not None else "—"
            status = "PASS" if item.get("passed") else "FAIL"
            lines.append(
                f"| `{item.get('backend', 'unknown')}` | `{item.get('activeGraphicsApi', '—')}` "
                f"| {vp_str} | {dur_str} | {tp_str} | {hr_str} | {os_str} | {ema_str} "
                f"| {ratio_str} | {osc_str} | {status} |"
            )
        lines.append("")

    if breach_warnings:
        lines.append("### Candidate Baseline Threshold & Pacing Violations (Review Required)")
        lines.append("")
        lines.append(
            "> **Reviewer action required:** Candidate baseline JSON was emitted in refresh mode "
            "despite one or more pacing, oscillation, or governor threshold violations. Review the "
            "violations below and decide whether to fix the regression or promote the candidate baseline."
        )
        lines.append("")
        for warn in breach_warnings:
            lines.append(f"- {warn}")
        lines.append("")

    if warnings:
        lines.append("### Soft Regression Warnings")
        for warn in warnings:
            lines.append(f"- {warn}")
        lines.append("")

    if errors:
        lines.append("### Validation Errors")
        for err in errors:
            lines.append(f"- {err}")
        lines.append("")
    return "\n".join(lines)


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Validate thermal stability instrumentation JSON reports.")
    parser.add_argument("--title", default="Thermal Stability & Telemetry Report")
    parser.add_argument("--results-dir", default="")
    parser.add_argument("--allow-missing", action="store_true")
    parser.add_argument(
        "--baseline",
        default="",
        help="Optional path to versioned thermal stability baseline JSON file.",
    )
    parser.add_argument(
        "--validate-baseline",
        default="",
        help="Validate a thermal stability baseline JSON file schema and exit.",
    )
    parser.add_argument(
        "--check-refresh-workflow",
        default="",
        help=(
            "Optional refresh workflow YAML path to check against baseline defaults when "
            "using --validate-baseline."
        ),
    )
    parser.add_argument(
        "--write-baseline",
        default="",
        help="Write a refreshed baseline JSON document from the discovered reports to this path.",
    )
    parser.add_argument(
        "--soft-threshold-pct",
        type=float,
        default=None,
        help="Override default soft warning regression threshold percentage.",
    )
    parser.add_argument(
        "--hard-threshold-pct",
        type=float,
        default=None,
        help="Override default hard failing regression threshold percentage.",
    )
    parser.add_argument(
        "--provenance-commit-sha",
        default="",
        help="Git commit SHA to record in provenance.commitSha when using --write-baseline.",
    )
    parser.add_argument(
        "--provenance-timestamp-utc",
        default="",
        help="ISO-8601 UTC timestamp to record in provenance.timestampUtc when using --write-baseline.",
    )
    parser.add_argument(
        "--provenance-device-profile",
        default="",
        help="Managed device profile (e.g. pixel6Api34Atd) to record in provenance.deviceProfile.",
    )
    parser.add_argument(
        "--provenance-gpu-mode",
        default="",
        help="Emulator GPU mode (e.g. swiftshader_indirect) to record in provenance.gpuMode.",
    )
    parser.add_argument(
        "--provenance-workflow",
        default="",
        help="Source workflow name to record in provenance.workflow when using --write-baseline.",
    )
    parser.add_argument(
        "--provenance-run-id",
        default="",
        help="GitHub Actions run ID to record in provenance.runId when using --write-baseline.",
    )
    parser.add_argument(
        "--require-run-provenance",
        action="store_true",
        help="When used with --validate-baseline, require provenance.workflow and provenance.runId.",
    )
    parser.add_argument(
        "--fail-on-new",
        action="store_true",
        help=(
            "Treat reported thermal stability metrics absent from the baseline file as hard "
            "failures instead of non-failing STATUS_NEW."
        ),
    )
    parser.add_argument(
        "--strict-pending-calibration",
        action="store_true",
        help=(
            "When used with --fail-on-new, reject unbaselined tiers instead of downgrading to a "
            "warning if workloadContract.pendingCalibration exceeds the bounded staleness window "
            "or lacks an active canonical promotion target."
        ),
    )
    parser.add_argument(
        "--max-pending-calibration-age-days",
        type=float,
        default=None,
        help=(
            "Maximum allowed age in days for workloadContract.pendingCalibration before "
            "--fail-on-new fails closed (implies --strict-pending-calibration; "
            f"default {DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS:.0f} days when "
            "--strict-pending-calibration is set)."
        ),
    )
    parser.add_argument(
        "--no-fail-on-regression",
        action="store_true",
        help=(
            "Do not exit non-zero on baseline hard-regression failures "
            "(schema, oscillation, pacing-budget, diagnostics, and parse errors still fail)."
        ),
    )
    parser.add_argument(
        "--allow-ceiling-breach-candidate",
        action="store_true",
        help=(
            "Refresh-only mode (requires --write-baseline): write the candidate baseline JSON and "
            "downgrade pacing, oscillation, phase-tier, and governor-ramp violations to ::warning "
            "annotations and a step-summary review callout instead of exiting non-zero. Structural "
            "schema errors, missing reports/diagnostics, and parse errors still fail."
        ),
    )
    parser.add_argument(
        "--require-hardware-soak",
        action="store_true",
        help=(
            "Require every thermal stability report to have soakClassification='hardware_soak', "
            "strict hardware pacing/sampling windows, no software GL fallback, and full-viewport "
            "(non-512x512) dimensions."
        ),
    )
    parser.add_argument(
        "--step-outcome",
        default="",
        help="Optional GitHub Actions step outcome label (e.g. success, failure, skipped).",
    )
    parser.add_argument(
        "--summary-file",
        default=os.environ.get("GITHUB_STEP_SUMMARY", ""),
        help="Path to append Markdown summary (defaults to $GITHUB_STEP_SUMMARY).",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)

    if args.validate_baseline:
        return run_validate_baseline_cli(
            args.validate_baseline,
            label="thermal stability",
            load_fn=load_baseline,
            require_run_provenance=args.require_run_provenance,
            check_refresh_workflow=args.check_refresh_workflow,
            validate_workflow_fn=validate_baseline_workflow_alignment,
        )

    if not args.results_dir:
        parser.error("--results-dir is required unless --validate-baseline is specified.")
    if args.allow_ceiling_breach_candidate and not args.write_baseline:
        parser.error("--allow-ceiling-breach-candidate requires --write-baseline.")
    if args.max_pending_calibration_age_days is not None and (
        not math.isfinite(args.max_pending_calibration_age_days)
        or args.max_pending_calibration_age_days < 0.0
    ):
        parser.error("--max-pending-calibration-age-days must be a non-negative finite number.")

    normalized_step_outcome = (args.step_outcome or "").strip().lower()
    upstream_failed = bool(normalized_step_outcome) and normalized_step_outcome != "success"

    baseline_data: dict[str, Any] | None = None
    baseline_errors: list[str] = []
    if args.baseline:
        try:
            baseline_data = load_baseline(args.baseline)
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            baseline_errors.append(f"{args.baseline}: {exc}")

    summaries, diag_count, errors, warnings, comparison = verify_directory_with_baseline(
        results_dir=args.results_dir,
        require_reports=not args.allow_missing and not upstream_failed,
        baseline=baseline_data,
        soft_threshold_pct=args.soft_threshold_pct,
        hard_threshold_pct=args.hard_threshold_pct,
        fail_on_regression=not args.no_fail_on_regression,
        fail_on_new=args.fail_on_new,
        allow_ceiling_breach_candidate=args.allow_ceiling_breach_candidate,
        require_hardware_soak=args.require_hardware_soak,
        strict_pending_calibration=args.strict_pending_calibration,
        max_pending_calibration_age_days=args.max_pending_calibration_age_days,
    )
    errors = baseline_errors + errors
    breach_warnings = list(comparison.get("breachWarnings", []))

    # Under --require-hardware-soak, refuse to emit a candidate when hardware-fidelity,
    # structural, or baseline errors occurred. When --allow-ceiling-breach-candidate is
    # enabled, ceiling breaches are routed to breach_warnings (not errors), so candidate
    # emission succeeds when only ceiling breach warnings occur.
    allow_candidate_under_hardware_soak = (
        not args.require_hardware_soak
        or not errors
        or (args.allow_ceiling_breach_candidate and not errors and bool(breach_warnings))
    )
    if args.write_baseline and summaries and not upstream_failed and allow_candidate_under_hardware_soak:
        out_doc = build_baseline_document(
            summaries,
            existing_baseline=baseline_data,
            live_soak_summaries=comparison.get("liveSoakSummaries"),
            soft_threshold_pct=args.soft_threshold_pct,
            hard_threshold_pct=args.hard_threshold_pct,
            **extract_provenance_kwargs(args),
        )
        write_baseline_file(args.write_baseline, out_doc)

    missing_failures = set(comparison.get("missingFailures", []))
    summary_errors = (
        [err for err in errors if err not in missing_failures]
        if upstream_failed
        else errors
    )

    markdown = render_markdown_summary(
        args.title,
        summaries,
        diag_count,
        summary_errors,
        warnings=warnings,
        breach_warnings=breach_warnings,
        comparison=comparison,
        baseline_path=args.baseline,
        step_outcome=normalized_step_outcome,
    )
    if args.summary_file:
        summary_parent = os.path.dirname(os.path.abspath(args.summary_file))
        if summary_parent:
            os.makedirs(summary_parent, exist_ok=True)
        with open(args.summary_file, "a", encoding="utf-8") as fh:
            fh.write(markdown + "\n")

    if upstream_failed:
        return 0

    for warn in breach_warnings:
        print(f"::warning::{warn}", file=sys.stderr)
    for warn in warnings:
        print(f"::warning::{warn}", file=sys.stderr)

    if errors:
        for err in errors:
            print(f"::error::{err}", file=sys.stderr)
        return 1

    print(
        f"Verified {len(summaries)} thermal stability report(s) and "
        f"{diag_count} SceneDiagnostics snapshot(s)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
