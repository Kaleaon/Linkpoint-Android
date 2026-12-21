#!/usr/bin/env python3
"""Validate on-device thermal stability summary JSON reports and captured SceneDiagnostics
snapshots emitted by ThermalStabilityInstrumentationTest against a versioned pacing baseline.

Uses only the Python standard library. Verifies:
- Schema completeness of thermal-stability-report-*.json files (schemaVersion 2, with v1
  backward compatibility for legacy governorRamp reports)
- Sustained pacing budgets per backend and phase (sampleCount, dwellDurationMs, emaFrameTimeMs,
  emaFrameTimeMs/targetFrameTimeMs ratio, droppedFrameRatio, gpuOverloadedRatio, and final
  budgetTier convergence)
- Schema completeness and baseline compliance of thermalGovernor and frameTelemetry blocks inside
  thermal-stability-diagnostics-*.json SceneDiagnostics snapshots
- Oscillation limit enforcement (oscillationCount <= maxAllowedOscillations)
- Publishes backend and per-phase pacing Markdown summary tables to $GITHUB_STEP_SUMMARY.
"""

from __future__ import annotations

import argparse
import glob
import json
import math
import os
import re
import sys
from typing import Any

REPORT_GLOB = "thermal-stability-report-*.json"
DIAGNOSTICS_GLOB = "thermal-stability-diagnostics-*.json"
DIAGNOSTICS_FILENAME_RE = re.compile(r"^thermal-stability-diagnostics-([a-z0-9_]+)-([a-z0-9_]+)\.json$")
EXPECTED_PHASES = ("nominal", "elevated", "throttling", "recovery")
EXPECTED_BACKENDS = ("filament", "gles")
VALID_BUDGET_TIERS = {"FULL", "BALANCED", "CONSERVE"}
VALID_THERMAL_PRESSURES = {"NONE", "ELEVATED", "THROTTLING"}
VALID_HEADROOM_TIERS = {"NORMAL", "PRE_THROTTLE", "THROTTLED"}
VALID_GAME_MODES = {"UNSUPPORTED", "STANDARD", "PERFORMANCE", "BATTERY", "CUSTOM"}
SUPPORTED_REPORT_SCHEMA_VERSIONS = {1, 2}
BASELINE_SCHEMA_VERSION = 1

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

REQUIRED_PHASE_PACING_KEYS = (
    "sampleCount",
    "dwellDurationMs",
    "p95FrameMs",
    "droppedFrameRatio",
    "gpuOverloadedRatio",
)


def _discover_files(results_dir: str, pattern: str) -> list[str]:
    if not results_dir or not os.path.exists(results_dir):
        return []
    if os.path.isfile(results_dir):
        return [results_dir]
    matches = glob.glob(os.path.join(results_dir, "**", pattern), recursive=True)
    return sorted({os.path.normpath(p) for p in matches if os.path.isfile(p)})


def _is_finite_number(value: Any) -> bool:
    return (
        isinstance(value, (int, float))
        and not isinstance(value, bool)
        and math.isfinite(float(value))
    )


def _is_non_negative_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value >= 0


def _normalize_expected_tiers(raw: Any) -> list[str] | None:
    if isinstance(raw, str):
        return [raw]
    if isinstance(raw, list) and raw and all(isinstance(t, str) for t in raw):
        return list(raw)
    return None


def validate_baseline_payload(payload: Any, path: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(payload, dict):
        return [f"{path}: baseline JSON root must be an object"]

    if payload.get("schemaVersion") != BASELINE_SCHEMA_VERSION:
        errors.append(
            f"{path}: unsupported baseline schemaVersion {payload.get('schemaVersion')!r} "
            f"(expected {BASELINE_SCHEMA_VERSION})"
        )

    defaults = payload.get("defaults")
    if defaults is not None:
        if not isinstance(defaults, dict):
            errors.append(f"{path}: 'defaults' must be an object")
        else:
            for int_key in ("minSampleCount", "minDwellDurationMs", "maxAllowedOscillations"):
                if int_key in defaults and not _is_non_negative_int(defaults[int_key]):
                    errors.append(f"{path}: defaults.{int_key} must be a non-negative integer")

    backends = payload.get("backends")
    if not isinstance(backends, dict) or not backends:
        errors.append(f"{path}: missing or empty 'backends' object")
        return errors

    for expected_backend in EXPECTED_BACKENDS:
        if expected_backend not in backends:
            errors.append(f"{path}: missing required backend '{expected_backend}' in baseline")

    for backend_name, backend_cfg in backends.items():
        ctx = f"{path} backend={backend_name}"
        if not isinstance(backend_cfg, dict):
            errors.append(f"{ctx}: backend entry must be an object")
            continue
        if "maxAllowedOscillations" in backend_cfg and not _is_non_negative_int(
            backend_cfg["maxAllowedOscillations"]
        ):
            errors.append(f"{ctx}: maxAllowedOscillations must be a non-negative integer")

        phases = backend_cfg.get("phases")
        if not isinstance(phases, dict) or not phases:
            errors.append(f"{ctx}: missing or empty 'phases' object")
            continue
        for expected_phase in EXPECTED_PHASES:
            if expected_phase not in phases:
                errors.append(f"{ctx}: missing required phase '{expected_phase}'")
        for phase_name, phase_cfg in phases.items():
            pctx = f"{ctx} phase={phase_name}"
            if not isinstance(phase_cfg, dict):
                errors.append(f"{pctx}: phase budget must be an object")
                continue
            min_samples = phase_cfg.get("minSampleCount")
            if not _is_non_negative_int(min_samples) or int(min_samples) < 1:
                errors.append(f"{pctx}: minSampleCount must be an integer >= 1")
            if "minDwellDurationMs" in phase_cfg and not _is_non_negative_int(
                phase_cfg["minDwellDurationMs"]
            ):
                errors.append(f"{pctx}: minDwellDurationMs must be a non-negative integer")
            tiers = _normalize_expected_tiers(phase_cfg.get("expectedFinalBudgetTier"))
            if not tiers or any(t not in VALID_BUDGET_TIERS for t in tiers):
                errors.append(
                    f"{pctx}: invalid expectedFinalBudgetTier {phase_cfg.get('expectedFinalBudgetTier')!r}"
                )
            for pos_key in ("maxEmaFrameTimeMs", "maxEmaToTargetRatio"):
                val = phase_cfg.get(pos_key)
                if not _is_finite_number(val) or float(val) <= 0.0:
                    errors.append(f"{pctx}: {pos_key} must be a finite number > 0")
            for ratio_key in ("maxGpuOverloadedRatio", "maxDroppedFrameRatio"):
                val = phase_cfg.get(ratio_key)
                if not _is_finite_number(val) or not (0.0 <= float(val) <= 1.0):
                    errors.append(f"{pctx}: {ratio_key} must be a finite number in [0.0, 1.0]")

    return errors


def load_baseline(path: str) -> tuple[dict[str, Any] | None, list[str]]:
    if not path or not os.path.isfile(path):
        return None, [f"Baseline file not found: {path!r}"]
    try:
        with open(path, "r", encoding="utf-8") as fh:
            payload = json.load(fh)
    except Exception as exc:  # noqa: BLE001
        return None, [f"{path}: failed to parse baseline JSON: {exc}"]
    errors = validate_baseline_payload(payload, path)
    if errors:
        return None, errors
    return payload, []


def _lookup_phase_budget(
    baseline: dict[str, Any] | None,
    backend: str,
    phase_name: str,
) -> dict[str, Any] | None:
    if not baseline:
        return None
    backends = baseline.get("backends")
    if not isinstance(backends, dict):
        return None
    backend_cfg = backends.get(backend)
    if not isinstance(backend_cfg, dict):
        return None
    phases = backend_cfg.get("phases")
    if not isinstance(phases, dict):
        return None
    phase_cfg = phases.get(phase_name)
    return phase_cfg if isinstance(phase_cfg, dict) else None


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

    if not _is_finite_number(block.get("emaFrameTimeMs")):
        errors.append(f"{context}: non-finite emaFrameTimeMs {block.get('emaFrameTimeMs')!r}")
    if not _is_finite_number(block.get("targetFrameTimeMs")) or float(block.get("targetFrameTimeMs", 0)) <= 0:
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


def _validate_phase_pacing_fields(
    entry: dict[str, Any],
    context: str,
    require_fields: bool,
) -> list[str]:
    errors: list[str] = []
    if require_fields:
        for key in REQUIRED_PHASE_PACING_KEYS:
            if key not in entry:
                errors.append(f"{context}: missing required pacing field '{key}'")

    if "sampleCount" in entry and not _is_non_negative_int(entry.get("sampleCount")):
        errors.append(f"{context}: invalid sampleCount {entry.get('sampleCount')!r}")
    if "dwellDurationMs" in entry and not _is_non_negative_int(entry.get("dwellDurationMs")):
        errors.append(f"{context}: invalid dwellDurationMs {entry.get('dwellDurationMs')!r}")
    if "p95FrameMs" in entry and (
        not _is_finite_number(entry.get("p95FrameMs")) or float(entry["p95FrameMs"]) < 0.0
    ):
        errors.append(f"{context}: invalid p95FrameMs {entry.get('p95FrameMs')!r}")
    for ratio_key in ("droppedFrameRatio", "gpuOverloadedRatio"):
        if ratio_key in entry:
            val = entry.get(ratio_key)
            if not _is_finite_number(val) or not (0.0 <= float(val) <= 1.0):
                errors.append(f"{context}: invalid {ratio_key} {val!r} (expected finite ratio in [0, 1])")
    return errors


def _enforce_phase_baseline(
    entry: dict[str, Any],
    phase_budget: dict[str, Any],
    context: str,
) -> list[str]:
    errors: list[str] = []

    min_samples = int(phase_budget["minSampleCount"])
    sample_count = entry.get("sampleCount")
    if not _is_non_negative_int(sample_count) or int(sample_count) < min_samples:
        errors.append(
            f"{context}: sampleCount {sample_count!r} is below baseline minimum {min_samples}"
        )

    if "minDwellDurationMs" in phase_budget:
        min_dwell = int(phase_budget["minDwellDurationMs"])
        dwell_ms = entry.get("dwellDurationMs")
        if not _is_non_negative_int(dwell_ms) or int(dwell_ms) < min_dwell:
            errors.append(
                f"{context}: dwellDurationMs {dwell_ms!r} is below baseline minimum {min_dwell}ms"
            )

    allowed_tiers = _normalize_expected_tiers(phase_budget.get("expectedFinalBudgetTier")) or []
    budget_tier = entry.get("budgetTier")
    if allowed_tiers and budget_tier not in allowed_tiers:
        errors.append(
            f"{context}: final budgetTier {budget_tier!r} not in baseline expected {allowed_tiers!r}"
        )

    ema_ms = entry.get("emaFrameTimeMs")
    target_ms = entry.get("targetFrameTimeMs")
    max_ema = float(phase_budget["maxEmaFrameTimeMs"])
    if _is_finite_number(ema_ms) and float(ema_ms) > max_ema:
        errors.append(
            f"{context}: emaFrameTimeMs {float(ema_ms):.2f}ms exceeds baseline ceiling {max_ema:.2f}ms"
        )

    max_ratio = float(phase_budget["maxEmaToTargetRatio"])
    if _is_finite_number(ema_ms) and _is_finite_number(target_ms) and float(target_ms) > 0.0:
        ema_ratio = float(ema_ms) / float(target_ms)
        if ema_ratio > max_ratio:
            errors.append(
                f"{context}: emaFrameTimeMs/targetFrameTimeMs ratio {ema_ratio:.2f}x "
                f"exceeds baseline ceiling {max_ratio:.2f}x"
            )

    max_overload = float(phase_budget["maxGpuOverloadedRatio"])
    overload_ratio = entry.get("gpuOverloadedRatio")
    if not _is_finite_number(overload_ratio):
        errors.append(f"{context}: missing or invalid gpuOverloadedRatio for baseline check")
    elif float(overload_ratio) > max_overload:
        errors.append(
            f"{context}: gpuOverloadedRatio {float(overload_ratio):.3f} exceeds baseline ceiling {max_overload:.3f}"
        )

    max_dropped = float(phase_budget["maxDroppedFrameRatio"])
    dropped_ratio = entry.get("droppedFrameRatio")
    if not _is_finite_number(dropped_ratio):
        errors.append(f"{context}: missing or invalid droppedFrameRatio for baseline check")
    elif float(dropped_ratio) > max_dropped:
        errors.append(
            f"{context}: droppedFrameRatio {float(dropped_ratio):.3f} exceeds baseline ceiling {max_dropped:.3f}"
        )

    return errors


def validate_report_payload(
    payload: Any,
    path: str,
    baseline: dict[str, Any] | None = None,
) -> tuple[dict[str, Any] | None, list[str]]:
    errors: list[str] = []
    if not isinstance(payload, dict):
        return None, [f"{path}: JSON root must be an object"]

    backend = str(payload.get("backend") or "").strip()
    if not backend:
        errors.append(f"{path}: missing required 'backend' field")
        backend = "unknown"

    schema_version = payload.get("schemaVersion")
    if schema_version not in SUPPORTED_REPORT_SCHEMA_VERSIONS:
        errors.append(f"{path} ({backend}): unsupported schemaVersion {schema_version!r}")

    if not isinstance(payload.get("passed"), bool) or not payload["passed"]:
        errors.append(f"{path} ({backend}): report passed={payload.get('passed')!r}")

    osc = payload.get("oscillationCount")
    max_osc = payload.get("maxAllowedOscillations")
    if not _is_non_negative_int(osc):
        errors.append(f"{path} ({backend}): invalid oscillationCount {osc!r}")
    if not _is_non_negative_int(max_osc):
        errors.append(f"{path} ({backend}): invalid maxAllowedOscillations {max_osc!r}")
    if _is_non_negative_int(osc) and _is_non_negative_int(max_osc) and osc > max_osc:
        errors.append(f"{path} ({backend}): oscillationCount {osc} exceeds maxAllowedOscillations {max_osc}")

    if baseline is not None:
        backends_cfg = baseline.get("backends", {})
        backend_cfg = backends_cfg.get(backend) if isinstance(backends_cfg, dict) else None
        if not isinstance(backend_cfg, dict):
            errors.append(f"{path} ({backend}): backend '{backend}' missing from baseline")
        else:
            baseline_max_osc = backend_cfg.get(
                "maxAllowedOscillations",
                baseline.get("defaults", {}).get("maxAllowedOscillations"),
            )
            if _is_non_negative_int(osc) and _is_non_negative_int(baseline_max_osc) and osc > int(baseline_max_osc):
                errors.append(
                    f"{path} ({backend}): oscillationCount {osc} exceeds baseline limit {baseline_max_osc}"
                )

    phases = payload.get("phases")
    if not isinstance(phases, list) or not phases:
        errors.append(f"{path} ({backend}): missing or empty 'phases' list")
        phases = []

    require_pacing_fields = schema_version == 2 or baseline is not None
    seen_phases: set[str] = set()
    phase_rows: list[dict[str, Any]] = []
    for entry in phases:
        if not isinstance(entry, dict):
            errors.append(f"{path} ({backend}): phase entry must be an object")
            continue
        phase_name = str(entry.get("phase") or "").strip()
        seen_phases.add(phase_name)
        phase_ctx = f"{path} ({backend}) phase={phase_name}"
        phase_errors: list[str] = []
        phase_errors.extend(validate_thermal_governor_block(entry, phase_ctx))
        phase_errors.extend(
            _validate_phase_pacing_fields(entry, phase_ctx, require_fields=require_pacing_fields)
        )
        if phase_name == "throttling" and entry.get("budgetTier") != "CONSERVE":
            phase_errors.append(
                f"{path} ({backend}): throttling phase expected budgetTier='CONSERVE', got {entry.get('budgetTier')!r}"
            )
        if phase_name in ("nominal", "recovery") and schema_version == 2 and entry.get("budgetTier") != "FULL":
            phase_errors.append(
                f"{path} ({backend}): {phase_name} phase expected budgetTier='FULL', got {entry.get('budgetTier')!r}"
            )
        if phase_name == "elevated" and schema_version == 2 and entry.get("budgetTier") not in ("BALANCED", "CONSERVE"):
            phase_errors.append(
                f"{path} ({backend}): elevated phase must step down from FULL, got {entry.get('budgetTier')!r}"
            )

        if baseline is not None:
            phase_budget = _lookup_phase_budget(baseline, backend, phase_name)
            if phase_budget is None:
                phase_errors.append(f"{phase_ctx}: missing baseline budget for backend={backend} phase={phase_name}")
            else:
                phase_errors.extend(_enforce_phase_baseline(entry, phase_budget, phase_ctx))

        errors.extend(phase_errors)
        ema_val = float(entry["emaFrameTimeMs"]) if _is_finite_number(entry.get("emaFrameTimeMs")) else None
        target_val = float(entry["targetFrameTimeMs"]) if _is_finite_number(entry.get("targetFrameTimeMs")) else None
        ema_ratio = (ema_val / target_val) if (ema_val is not None and target_val and target_val > 0.0) else None
        phase_rows.append(
            {
                "backend": backend,
                "phase": phase_name,
                "sampleCount": entry.get("sampleCount"),
                "dwellDurationMs": entry.get("dwellDurationMs"),
                "budgetTier": entry.get("budgetTier"),
                "emaFrameTimeMs": ema_val,
                "targetFrameTimeMs": target_val,
                "emaToTargetRatio": ema_ratio,
                "p95FrameMs": float(entry["p95FrameMs"]) if _is_finite_number(entry.get("p95FrameMs")) else None,
                "droppedFrameRatio": (
                    float(entry["droppedFrameRatio"])
                    if _is_finite_number(entry.get("droppedFrameRatio"))
                    else None
                ),
                "gpuOverloadedRatio": (
                    float(entry["gpuOverloadedRatio"])
                    if _is_finite_number(entry.get("gpuOverloadedRatio"))
                    else None
                ),
                "passed": not phase_errors,
            }
        )

    for expected_phase in EXPECTED_PHASES:
        if expected_phase not in seen_phases:
            errors.append(f"{path} ({backend}): missing required phase '{expected_phase}'")

    ramp = payload.get("governorRamp")
    if schema_version == 1:
        if not isinstance(ramp, dict):
            errors.append(f"{path} ({backend}): missing 'governorRamp' object")
        else:
            for flag in (
                "sawFullToBalanced",
                "sawBalancedToConserve",
                "sawConserveToBalanced",
                "sawBalancedToFull",
                "sawPreferPowerEfficiencyTrue",
                "sawPreferPowerEfficiencyFalseAfterRecovery",
            ):
                if ramp.get(flag) is not True:
                    errors.append(f"{path} ({backend}): governorRamp.{flag} is {ramp.get(flag)!r}, expected True")
    elif ramp is not None and not isinstance(ramp, dict):
        errors.append(f"{path} ({backend}): optional 'governorRamp' must be an object when present")

    summary = {
        "backend": backend,
        "schemaVersion": schema_version,
        "oscillationCount": osc,
        "maxAllowedOscillations": max_osc,
        "phaseCount": len(phases),
        "phaseRows": phase_rows,
        "passed": bool(payload.get("passed")) and not errors,
    }
    return summary, errors


def validate_diagnostics_snapshot(
    payload: Any,
    path: str,
    baseline: dict[str, Any] | None = None,
) -> list[str]:
    if not isinstance(payload, dict):
        return [f"{path}: SceneDiagnostics JSON root must be an object"]
    tg = payload.get("thermalGovernor")
    errors = validate_thermal_governor_block(tg, f"{path}.thermalGovernor")
    if baseline is None or not isinstance(tg, dict):
        return errors

    match = DIAGNOSTICS_FILENAME_RE.match(os.path.basename(path))
    if not match:
        return errors
    backend, phase_name = match.group(1), match.group(2)
    phase_budget = _lookup_phase_budget(baseline, backend, phase_name)
    if phase_budget is None:
        errors.append(f"{path}: no baseline budget found for backend={backend} phase={phase_name}")
        return errors

    ctx = f"{path} ({backend} phase={phase_name})"
    allowed_tiers = _normalize_expected_tiers(phase_budget.get("expectedFinalBudgetTier")) or []
    if allowed_tiers and tg.get("budgetTier") not in allowed_tiers:
        errors.append(
            f"{ctx}: snapshot budgetTier {tg.get('budgetTier')!r} not in baseline expected {allowed_tiers!r}"
        )

    ema_ms = tg.get("emaFrameTimeMs")
    target_ms = tg.get("targetFrameTimeMs")
    max_ema = float(phase_budget["maxEmaFrameTimeMs"])
    if _is_finite_number(ema_ms) and float(ema_ms) > max_ema:
        errors.append(
            f"{ctx}: snapshot emaFrameTimeMs {float(ema_ms):.2f}ms exceeds baseline ceiling {max_ema:.2f}ms"
        )
    max_ratio = float(phase_budget["maxEmaToTargetRatio"])
    if _is_finite_number(ema_ms) and _is_finite_number(target_ms) and float(target_ms) > 0.0:
        ratio = float(ema_ms) / float(target_ms)
        if ratio > max_ratio:
            errors.append(
                f"{ctx}: snapshot emaFrameTimeMs/targetFrameTimeMs ratio {ratio:.2f}x "
                f"exceeds baseline ceiling {max_ratio:.2f}x"
            )

    ft = payload.get("frameTelemetry")
    if isinstance(ft, dict) and _is_non_negative_int(ft.get("sampleCount")) and int(ft["sampleCount"]) > 0:
        jank_pct = ft.get("jankPercent")
        if _is_finite_number(jank_pct):
            dropped_ratio = max(0.0, min(1.0, float(jank_pct) / 100.0))
            max_dropped = float(phase_budget["maxDroppedFrameRatio"])
            if dropped_ratio > max_dropped:
                errors.append(
                    f"{ctx}: snapshot droppedFrameRatio {dropped_ratio:.3f} "
                    f"exceeds baseline ceiling {max_dropped:.3f}"
                )

    return errors


def verify_directory(
    results_dir: str,
    require_reports: bool = True,
    baseline_path: str | None = None,
) -> tuple[list[dict[str, Any]], int, list[str]]:
    errors: list[str] = []
    summaries: list[dict[str, Any]] = []

    baseline: dict[str, Any] | None = None
    if baseline_path:
        baseline, baseline_errors = load_baseline(baseline_path)
        errors.extend(baseline_errors)
        if baseline_errors:
            return summaries, 0, errors

    report_files = _discover_files(results_dir, REPORT_GLOB)
    diag_files = _discover_files(results_dir, DIAGNOSTICS_GLOB)

    if require_reports and not report_files:
        errors.append(f"No thermal stability reports matching '{REPORT_GLOB}' found under {results_dir!r}")

    for path in report_files:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{path}: failed to parse JSON: {exc}")
            continue
        summary, report_errors = validate_report_payload(payload, path, baseline=baseline)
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
        errors.extend(validate_diagnostics_snapshot(payload, path, baseline=baseline))

    return summaries, len(diag_files), errors


def _fmt_float(value: float | None, suffix: str = "", digits: int = 2) -> str:
    if value is None:
        return "—"
    return f"{value:.{digits}f}{suffix}"


def _fmt_pct(ratio: float | None) -> str:
    if ratio is None:
        return "—"
    return f"{ratio * 100.0:.1f}%"


def render_markdown_summary(
    title: str,
    summaries: list[dict[str, Any]],
    diagnostics_count: int,
    errors: list[str],
    baseline_path: str | None = None,
) -> str:
    lines = [
        f"## {title}",
        "",
        f"- Summary reports validated: **{len(summaries)}**",
        f"- SceneDiagnostics JSON snapshots validated: **{diagnostics_count}**",
    ]
    if baseline_path:
        lines.append(f"- Baseline gate: `{baseline_path}`")
    lines.append("")

    if summaries:
        lines.extend([
            "| Backend | Phases | Oscillations | Limit | Status |",
            "| --- | ---: | ---: | ---: | --- |",
        ])
        for item in summaries:
            status = "PASS" if item["passed"] else "FAIL"
            lines.append(
                f"| `{item['backend']}` | {item['phaseCount']} | {item['oscillationCount']} "
                f"| {item['maxAllowedOscillations']} | {status} |"
            )
        lines.append("")

        all_phase_rows = [row for item in summaries for row in item.get("phaseRows", [])]
        if all_phase_rows:
            lines.extend([
                "### Per-Phase Pacing Metrics",
                "",
                "| Backend | Phase | Samples | Dwell ms | Final Tier | EMA ms | Target ms | EMA/Target | P95 ms | Dropped % | Overload % | Status |",
                "| --- | --- | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
            ])
            for row in all_phase_rows:
                status = "PASS" if row["passed"] else "FAIL"
                samples_str = str(row["sampleCount"]) if row["sampleCount"] is not None else "—"
                dwell_str = str(row["dwellDurationMs"]) if row["dwellDurationMs"] is not None else "—"
                tier_str = f"`{row['budgetTier']}`" if row["budgetTier"] else "—"
                lines.append(
                    f"| `{row['backend']}` | `{row['phase']}` | {samples_str} | {dwell_str} | {tier_str} "
                    f"| {_fmt_float(row['emaFrameTimeMs'])} | {_fmt_float(row['targetFrameTimeMs'])} "
                    f"| {_fmt_float(row['emaToTargetRatio'], 'x')} | {_fmt_float(row['p95FrameMs'])} "
                    f"| {_fmt_pct(row['droppedFrameRatio'])} | {_fmt_pct(row['gpuOverloadedRatio'])} | {status} |"
                )
            lines.append("")

    if errors:
        lines.append("### Validation Errors")
        for err in errors:
            lines.append(f"- {err}")
        lines.append("")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Validate thermal stability instrumentation JSON reports.")
    parser.add_argument("--title", default="Thermal Stability & Telemetry Report")
    parser.add_argument("--results-dir", help="Directory containing thermal stability JSON reports and diagnostics.")
    parser.add_argument("--baseline", help="Path to thermal_stability_baseline.json for pacing/overload gating.")
    parser.add_argument(
        "--validate-baseline",
        metavar="PATH",
        help="Validate a thermal_stability_baseline.json file schema and exit.",
    )
    parser.add_argument("--allow-missing", action="store_true")
    args = parser.parse_args(argv)

    if args.validate_baseline:
        _, baseline_errors = load_baseline(args.validate_baseline)
        if baseline_errors:
            for err in baseline_errors:
                print(f"::error::{err}", file=sys.stderr)
            return 1
        print(f"Validated thermal stability baseline: {args.validate_baseline}")
        return 0

    if not args.results_dir:
        parser.error("--results-dir is required unless --validate-baseline is specified")

    summaries, diag_count, errors = verify_directory(
        results_dir=args.results_dir,
        require_reports=not args.allow_missing,
        baseline_path=args.baseline,
    )
    markdown = render_markdown_summary(
        args.title,
        summaries,
        diag_count,
        errors,
        baseline_path=args.baseline,
    )
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write(markdown + "\n")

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
