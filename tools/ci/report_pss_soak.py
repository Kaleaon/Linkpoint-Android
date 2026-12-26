#!/usr/bin/env python3
"""Parse multi-teleport PSS soak JSON reports, validate pass status, compare against
a versioned baseline, and publish:
- GitHub Actions `::warning` annotations for soft threshold regressions
- GitHub Actions `::error` annotations for hard threshold regressions, failed soak or
  trim evaluations (`passed != true`), malformed JSON reports, or missing soak reports
- Markdown summary tables to `$GITHUB_STEP_SUMMARY`
- Optional refreshed baseline JSON file via `--write-baseline`
- Optional baseline schema validation via `--validate-baseline`

Uses only the Python standard library and works with `permissions: contents: read`.
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import glob
import json
import math
import os
import re
import sys
from typing import Any

_HEX_SHA_RE = re.compile(r"^[0-9a-fA-F]{40}$")
_RUN_ID_RE = re.compile(r"^[1-9][0-9]*$")

_CI_DIR = os.path.dirname(os.path.abspath(__file__))
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)
from strict_json import (
    load_json_strict,
    require_valid_commit_sha,
    validate_threshold_workflow_alignment,
)

DEFAULT_SOFT_THRESHOLD_PCT = 20.0
DEFAULT_HARD_THRESHOLD_PCT = 50.0
SCHEMA_VERSION = 1
DEFAULT_DEVICE_PROFILE = "pixel6Api34Atd"
DEFAULT_GPU_MODE = "swiftshader_indirect"
HARDWARE_SOAK_CLASSIFICATION = "hardware_soak"
EMULATOR_FUNCTIONAL_CLASSIFICATION = "emulator_functional"
EMULATOR_SHORTCUT_VIEWPORT_PX = 512
REPORT_GLOB_PATTERNS: tuple[str, ...] = (
    "multi-teleport-pss-soak-report-*.json",
)
# Preserved alias for callers referencing the original single glob constant.
REPORT_GLOB_PATTERN = REPORT_GLOB_PATTERNS[0]

STATUS_OK = "OK"
STATUS_IMPROVED = "IMPROVED"
STATUS_NEW = "NEW"
STATUS_WARN = "WARN"
STATUS_FAIL = "FAIL"
STATUS_MISSING = "MISSING"

# Ordered metric definitions: (metric_key, unit, direction, default_min_delta_abs)
METRIC_SPECS: tuple[tuple[str, str, str, float], ...] = (
    ("peakTotalPssKb", "KB", "lower_is_better", 16_384.0),
    ("peakNativeAndGraphicsPssKb", "KB", "lower_is_better", 16_384.0),
    ("slopeKbPerCycle", "KB/cycle", "lower_is_better", 256.0),
    ("medianGrowthKb", "KB", "lower_is_better", 2_048.0),
    ("uiHiddenTrimCacheResidencyDeltaBytes", "B", "higher_is_better", 32_768.0),
    ("backgroundTrimCacheResidencyDeltaBytes", "B", "higher_is_better", 32_768.0),
    ("lowMemoryTrimCacheResidencyDeltaBytes", "B", "higher_is_better", 32_768.0),
)

TRIM_STAGE_TO_METRIC = {
    "TRIM_MEMORY_UI_HIDDEN": "uiHiddenTrimCacheResidencyDeltaBytes",
    "TRIM_MEMORY_BACKGROUND": "backgroundTrimCacheResidencyDeltaBytes",
    "onLowMemory": "lowMemoryTrimCacheResidencyDeltaBytes",
}

REQUIRED_TRIM_STAGES = frozenset({
    "TRIM_MEMORY_UI_HIDDEN",
    "TRIM_MEMORY_BACKGROUND",
    "onLowMemory",
})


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


def _glob_directory(directory: str) -> list[str]:
    matches: list[str] = []
    for pattern in REPORT_GLOB_PATTERNS:
        matches.extend(glob.glob(os.path.join(directory, "**", pattern), recursive=True))
    return matches


def discover_soak_report_files(results_paths: Any) -> list[str]:
    if isinstance(results_paths, (str, os.PathLike)):
        entries = [os.fspath(results_paths)]
    else:
        entries = [os.fspath(p) for p in (results_paths or []) if p]

    seen: dict[str, str] = {}
    for entry in entries:
        candidates: list[str] = []
        if os.path.isdir(entry):
            candidates = _glob_directory(entry)
        elif os.path.isfile(entry):
            candidates = [entry]
        else:
            for match in glob.glob(entry, recursive=True):
                if os.path.isdir(match):
                    candidates.extend(_glob_directory(match))
                elif os.path.isfile(match):
                    candidates.append(match)

        for path in candidates:
            if not os.path.isfile(path):
                continue
            key = os.path.abspath(path)
            if key not in seen:
                seen[key] = os.path.normpath(path)

    return sorted(seen.values())


def _require_finite_number(container: dict[str, Any], field: str, context: str) -> float:
    raw = container.get(field)
    if not isinstance(raw, (int, float)) or isinstance(raw, bool) or not math.isfinite(float(raw)):
        raise ValueError(f"{context} has invalid numeric field '{field}': {raw!r}")
    return float(raw)


def _require_bool(container: dict[str, Any], field: str, context: str) -> bool:
    raw = container.get(field)
    if not isinstance(raw, bool):
        raise ValueError(f"{context} has invalid boolean field '{field}': {raw!r}")
    return raw


def _normalize_memory_soak_report(payload: dict[str, Any], path: str, backend: str) -> dict[str, Any]:
    plateau = payload.get("plateauEvaluation")
    if not isinstance(plateau, dict):
        raise ValueError(f"Soak report for backend {backend!r} missing 'plateauEvaluation' object")

    plateau_passed = _require_bool(plateau, "passed", f"{backend}.plateauEvaluation")
    plateau_violations = [str(v) for v in (plateau.get("violations") or [])]

    metrics: dict[str, float] = {
        "peakTotalPssKb": _require_finite_number(plateau, "peakTotalPssKb", f"{backend}.plateauEvaluation"),
        "peakNativeAndGraphicsPssKb": _require_finite_number(
            plateau, "peakNativeAndGraphicsPssKb", f"{backend}.plateauEvaluation"
        ),
        "slopeKbPerCycle": _require_finite_number(plateau, "slopeKbPerCycle", f"{backend}.plateauEvaluation"),
        "medianGrowthKb": _require_finite_number(plateau, "medianGrowthKb", f"{backend}.plateauEvaluation"),
    }

    trim_evals_raw = payload.get("trimEvaluations")
    if trim_evals_raw is None:
        trim_evals_raw = []
    if not isinstance(trim_evals_raw, list):
        raise ValueError(f"Soak report for backend {backend!r} has non-list 'trimEvaluations'")

    trim_stages: dict[str, dict[str, Any]] = {}
    failure_reasons: list[str] = []
    if not plateau_passed:
        if plateau_violations:
            failure_reasons.extend(plateau_violations)
        else:
            failure_reasons.append(f"{backend}: plateauEvaluation.passed is false")

    for entry in trim_evals_raw:
        if not isinstance(entry, dict):
            raise ValueError(f"Trim evaluation entry in {backend!r} must be an object")
        stage_name = str(entry.get("stageName") or "").strip()
        if not stage_name:
            continue
        stage_passed = _require_bool(entry, "passed", f"{backend}.trim[{stage_name}]")
        cache_delta = _require_finite_number(entry, "cacheResidencyDeltaBytes", f"{backend}.trim[{stage_name}]")
        stage_violations = [str(v) for v in (entry.get("violations") or [])]
        trim_stages[stage_name] = {
            "passed": stage_passed,
            "cacheResidencyDeltaBytes": cache_delta,
            "violations": stage_violations,
        }
        if stage_name in REQUIRED_TRIM_STAGES and not stage_passed:
            if stage_violations:
                failure_reasons.extend(stage_violations)
            else:
                failure_reasons.append(f"{backend}: trim stage {stage_name} failed (passed=false)")
        metric_key = TRIM_STAGE_TO_METRIC.get(stage_name)
        if metric_key is not None:
            metrics[metric_key] = cache_delta

    for required_stage in sorted(REQUIRED_TRIM_STAGES):
        if required_stage not in trim_stages:
            failure_reasons.append(
                f"{backend}: required trim stage {required_stage} is missing from trimEvaluations"
            )

    suite_name = str(payload.get("suiteName") or "MultiTeleportPssSoakInstrumentationTest")
    overall_passed = plateau_passed and all(
        stage in trim_stages and trim_stages[stage]["passed"]
        for stage in REQUIRED_TRIM_STAGES
    )

    soak_classification_raw = payload.get("soakClassification")
    soak_classification = (
        soak_classification_raw.strip()
        if isinstance(soak_classification_raw, str) and soak_classification_raw.strip()
        else None
    )
    used_sw_raw = payload.get("usedSoftwareGlFallback")
    used_sw_fallback: bool | None = used_sw_raw if isinstance(used_sw_raw, bool) else None
    any_trim_sw_fallback = any(
        isinstance(entry, dict) and entry.get("usedSoftwareGlFallback") is True
        for entry in trim_evals_raw
    )
    if any_trim_sw_fallback:
        used_sw_fallback = True
    vp_w_raw = payload.get("viewportWidthPx")
    vp_h_raw = payload.get("viewportHeightPx")
    viewport_width_px = (
        vp_w_raw if isinstance(vp_w_raw, int) and not isinstance(vp_w_raw, bool) else None
    )
    viewport_height_px = (
        vp_h_raw if isinstance(vp_h_raw, int) and not isinstance(vp_h_raw, bool) else None
    )

    return {
        "reportKey": f"{suite_name}::{backend}",
        "file": path,
        "suiteName": suite_name,
        "backend": backend,
        "regionCount": int(payload.get("regionCount") or 0),
        "soakClassification": soak_classification,
        "usedSoftwareGlFallback": used_sw_fallback,
        "viewportWidthPx": viewport_width_px,
        "viewportHeightPx": viewport_height_px,
        "passed": overall_passed,
        "plateauPassed": plateau_passed,
        "plateauViolations": plateau_violations,
        "trimStages": trim_stages,
        "failureReasons": failure_reasons,
        "metrics": metrics,
    }


def _normalize_report(payload: Any, path: str) -> dict[str, Any]:
    if not isinstance(payload, dict):
        raise ValueError("Soak report JSON root must be an object")

    backend = str(payload.get("backend") or "").strip()
    if not backend:
        raise ValueError("Soak report missing required 'backend' field")

    if "plateauEvaluation" in payload:
        return _normalize_memory_soak_report(payload, path, backend)
    raise ValueError(
        f"Soak report for backend {backend!r} missing required 'plateauEvaluation' object"
    )


def parse_soak_reports(results_paths: Any) -> tuple[dict[str, dict[str, Any]], list[dict[str, str]], int]:
    """Parse soak JSON reports and return (reports_by_key, parse_errors, file_count)."""
    json_files = discover_soak_report_files(results_paths)
    reports: dict[str, dict[str, Any]] = {}
    parse_errors: list[dict[str, str]] = []

    for path in json_files:
        try:
            with open(path, encoding="utf-8") as fh:
                payload = json.load(fh)
        except (OSError, json.JSONDecodeError) as exc:
            parse_errors.append({
                "file": path,
                "message": f"Failed to parse PSS soak JSON: {exc}",
            })
            continue

        try:
            rec = _normalize_report(payload, path)
            key = rec["backend"]
            if key in reports and reports[key]["suiteName"] != rec["suiteName"]:
                key = rec["reportKey"]
            reports[key] = rec
        except ValueError as exc:
            parse_errors.append({
                "file": path,
                "message": str(exc),
            })

    return reports, parse_errors, len(json_files)


def _require_non_empty_str(container: dict[str, Any], field: str, context: str) -> str:
    raw = container.get(field)
    if not isinstance(raw, str) or not raw.strip():
        raise ValueError(f"{context} must contain a non-empty string '{field}'")
    return raw.strip()


def _validate_utc_timestamp(raw: str, context: str) -> None:
    if not (raw.endswith("Z") or raw.endswith("+00:00")):
        raise ValueError(f"{context} field 'timestampUtc' must be an ISO-8601 UTC timestamp (got {raw!r})")
    normalized = raw[:-1] + "+00:00" if raw.endswith("Z") else raw
    try:
        datetime.fromisoformat(normalized)
    except ValueError as exc:
        raise ValueError(f"{context} field 'timestampUtc' is not valid ISO-8601 ({raw!r}): {exc}") from exc


def is_valid_commit_sha(sha: Any) -> bool:
    return isinstance(sha, str) and bool(_HEX_SHA_RE.fullmatch(sha.strip()))


def is_valid_run_id(run_id: Any) -> bool:
    return isinstance(run_id, str) and bool(_RUN_ID_RE.fullmatch(run_id.strip()))


def validate_baseline_document(
    data: Any,
    source: str = "<baseline>",
    *,
    require_run_provenance: bool = False,
) -> dict[str, Any]:
    """Strictly validate a PSS soak baseline JSON document and return it."""
    if not isinstance(data, dict):
        raise ValueError(f"Baseline file {source!r} must be a JSON object")

    schema_version = data.get("schemaVersion")
    if not isinstance(schema_version, int) or isinstance(schema_version, bool) or schema_version != SCHEMA_VERSION:
        raise ValueError(
            f"Baseline file {source!r} has unsupported schemaVersion {schema_version!r} "
            f"(expected {SCHEMA_VERSION})"
        )

    provenance = data.get("provenance")
    if not isinstance(provenance, dict):
        raise ValueError(f"Baseline file {source!r} must contain a 'provenance' JSON object")
    require_valid_commit_sha(
        provenance.get("commitSha"),
        f"Baseline {source!r} provenance.commitSha",
    )
    ts_utc = _require_non_empty_str(provenance, "timestampUtc", f"Baseline {source!r} provenance")
    _validate_utc_timestamp(ts_utc, f"Baseline {source!r} provenance")
    _require_non_empty_str(provenance, "deviceProfile", f"Baseline {source!r} provenance")
    _require_non_empty_str(provenance, "gpuMode", f"Baseline {source!r} provenance")
    if "workflow" in provenance or require_run_provenance:
        _require_non_empty_str(provenance, "workflow", f"Baseline {source!r} provenance")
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

    soft = _require_finite_number(defaults, "softThresholdPct", f"Baseline {source!r} defaults")
    hard = _require_finite_number(defaults, "hardThresholdPct", f"Baseline {source!r} defaults")
    if soft < 0.0:
        raise ValueError(f"Baseline {source!r} defaults.softThresholdPct must be non-negative (got {soft!r})")
    if hard < 0.0:
        raise ValueError(f"Baseline {source!r} defaults.hardThresholdPct must be non-negative (got {hard!r})")
    if soft > hard:
        raise ValueError(
            f"Baseline {source!r} defaults.softThresholdPct ({soft}) must be <= hardThresholdPct ({hard})"
        )

    min_delta_abs = defaults.get("minDeltaAbs")
    if not isinstance(min_delta_abs, dict):
        raise ValueError(f"Baseline {source!r} defaults.minDeltaAbs must be a JSON object")
    for metric_key, raw_val in min_delta_abs.items():
        if not isinstance(raw_val, (int, float)) or isinstance(raw_val, bool) or not math.isfinite(float(raw_val)) or float(raw_val) < 0.0:
            raise ValueError(
                f"Baseline {source!r} defaults.minDeltaAbs[{metric_key!r}] must be a non-negative finite number"
            )

    metric_thresholds = defaults.get("metricThresholds")
    if metric_thresholds is not None:
        if not isinstance(metric_thresholds, dict):
            raise ValueError(f"Baseline {source!r} defaults.metricThresholds must be a JSON object")
        allowed_keys = {"softThresholdPct", "hardThresholdPct"}
        for metric_key, raw_override in metric_thresholds.items():
            if not isinstance(metric_key, str) or not metric_key.strip():
                raise ValueError(
                    f"Baseline {source!r} defaults.metricThresholds has invalid metric key {metric_key!r}"
                )
            if not isinstance(raw_override, dict):
                raise ValueError(
                    f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}] must be a JSON object"
                )
            unknown_keys = sorted(set(raw_override.keys()) - allowed_keys)
            if unknown_keys:
                raise ValueError(
                    f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}] has unknown keys: {unknown_keys}"
                )
            m_soft = soft
            m_hard = hard
            if "softThresholdPct" in raw_override:
                m_soft = _require_finite_number(
                    raw_override,
                    "softThresholdPct",
                    f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}]",
                )
                if m_soft < 0.0:
                    raise ValueError(
                        f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}].softThresholdPct "
                        f"must be non-negative (got {m_soft!r})"
                    )
            if "hardThresholdPct" in raw_override:
                m_hard = _require_finite_number(
                    raw_override,
                    "hardThresholdPct",
                    f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}]",
                )
                if m_hard < 0.0:
                    raise ValueError(
                        f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}].hardThresholdPct "
                        f"must be non-negative (got {m_hard!r})"
                    )
            if m_soft > m_hard:
                raise ValueError(
                    f"Baseline {source!r} defaults.metricThresholds[{metric_key!r}].softThresholdPct ({m_soft}) "
                    f"must be <= hardThresholdPct ({m_hard})"
                )

    backends = data.get("backends")
    if not isinstance(backends, dict) or not backends:
        raise ValueError(f"Baseline file {source!r} must contain a non-empty 'backends' mapping")

    for backend_name, metrics in backends.items():
        if not isinstance(backend_name, str) or not backend_name.strip():
            raise ValueError(f"Baseline file {source!r} has invalid backend key {backend_name!r}")
        if not isinstance(metrics, dict) or not metrics:
            raise ValueError(f"Baseline file {source!r} backend {backend_name!r} must be a non-empty JSON object")
        for metric_key, raw_val in metrics.items():
            if not isinstance(raw_val, (int, float)) or isinstance(raw_val, bool) or not math.isfinite(float(raw_val)):
                raise ValueError(
                    f"Baseline file {source!r} backend {backend_name!r} metric {metric_key!r} must be a finite number"
                )

    return data


def validate_baseline_workflow_alignment(
    baseline_doc: dict[str, Any],
    workflow_path: str,
    *,
    baseline_source: str = "<baseline>",
) -> None:
    """Verify baseline defaults match pss-soak-baseline-refresh.yml defaults and env fallbacks."""
    validate_threshold_workflow_alignment(
        baseline_doc,
        workflow_path,
        baseline_source=baseline_source,
        job_id=("refresh-pss-soak-baseline", "report-instrumentation"),
    )


def load_baseline(
    baseline_path: str | None,
    *,
    require_run_provenance: bool = False,
) -> dict[str, Any] | None:
    if not baseline_path:
        return None
    if not os.path.isfile(baseline_path):
        raise FileNotFoundError(f"Baseline file not found: {baseline_path}")
    data = load_json_strict(baseline_path)
    return validate_baseline_document(
        data,
        source=baseline_path,
        require_run_provenance=require_run_provenance,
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


def validate_hardware_soak_fidelity(report: dict[str, Any]) -> list[dict[str, str]]:
    """Validate that a PSS soak report meets physical hardware soak fidelity requirements."""
    failures: list[dict[str, str]] = []
    report_key = report["reportKey"]
    soak_classification = report.get("soakClassification")
    if soak_classification != HARDWARE_SOAK_CLASSIFICATION:
        failures.append({
            "key": report_key,
            "kind": "hardware_soak_fidelity",
            "message": (
                f"Hardware soak required for {report_key}: expected soakClassification="
                f"{HARDWARE_SOAK_CLASSIFICATION!r}, got {soak_classification!r}."
            ),
        })

    used_sw_fallback = report.get("usedSoftwareGlFallback")
    if used_sw_fallback is not False:
        failures.append({
            "key": report_key,
            "kind": "hardware_soak_fidelity",
            "message": (
                f"Hardware soak required for {report_key}: expected usedSoftwareGlFallback=false, "
                f"got {used_sw_fallback!r}."
            ),
        })

    vp_w = report.get("viewportWidthPx")
    vp_h = report.get("viewportHeightPx")
    if (
        not isinstance(vp_w, int)
        or isinstance(vp_w, bool)
        or not isinstance(vp_h, int)
        or isinstance(vp_h, bool)
        or vp_w <= 0
        or vp_h <= 0
    ):
        failures.append({
            "key": report_key,
            "kind": "hardware_soak_fidelity",
            "message": (
                f"Hardware soak required for {report_key}: missing or non-positive viewport dimensions "
                f"(viewportWidthPx={vp_w!r}, viewportHeightPx={vp_h!r})."
            ),
        })
    elif vp_w <= EMULATOR_SHORTCUT_VIEWPORT_PX and vp_h <= EMULATOR_SHORTCUT_VIEWPORT_PX:
        failures.append({
            "key": report_key,
            "kind": "hardware_soak_fidelity",
            "message": (
                f"Hardware soak required for {report_key}: viewport {vp_w}x{vp_h} indicates a "
                f"{EMULATOR_SHORTCUT_VIEWPORT_PX}x{EMULATOR_SHORTCUT_VIEWPORT_PX} shortcut surface "
                "instead of a full-viewport MATCH_PARENT physical surface."
            ),
        })

    return failures


def compare_against_baseline(
    reports: dict[str, dict[str, Any]],
    baseline: dict[str, Any] | None,
    *,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    fail_on_new: bool = False,
    require_hardware_soak: bool = False,
) -> dict[str, Any]:
    """Compare measured soak metrics per backend against a baseline with soft and hard thresholds."""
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
    default_min_abs_map = defaults.get("minDeltaAbs", {}) if isinstance(defaults.get("minDeltaAbs"), dict) else {}
    metric_thresholds_raw = (
        defaults.get("metricThresholds", {})
        if isinstance(defaults.get("metricThresholds"), dict)
        else {}
    )
    baseline_backends = baseline.get("backends", {}) if isinstance(baseline, dict) else {}

    def _thresholds_for_metric(metric_key: str) -> tuple[float, float]:
        override = metric_thresholds_raw.get(metric_key)
        if not isinstance(override, dict):
            override = {}
        m_soft = (
            float(soft_threshold_pct)
            if soft_threshold_pct is not None
            else float(override.get("softThresholdPct", default_soft))
        )
        m_hard = (
            float(hard_threshold_pct)
            if hard_threshold_pct is not None
            else float(override.get("hardThresholdPct", default_hard))
        )
        return m_soft, m_hard

    rows: list[dict[str, Any]] = []
    warnings: list[dict[str, str]] = []
    failures: list[dict[str, str]] = []

    present_backends = {report["backend"] for report in reports.values()}

    if isinstance(baseline_backends, dict):
        for expected_backend in sorted(baseline_backends.keys()):
            if expected_backend in present_backends:
                continue
            base_backend = baseline_backends.get(expected_backend)
            if not isinstance(base_backend, dict):
                base_backend = {}
            failures.append({
                "key": expected_backend,
                "kind": "missing",
                "message": (
                    f"Expected PSS soak backend {expected_backend!r} from baseline was missing from this run."
                ),
            })
            for metric_key, unit, direction, _ in METRIC_SPECS:
                base_val_raw = base_backend.get(metric_key)
                if (
                    base_val_raw is None
                    or isinstance(base_val_raw, bool)
                    or not isinstance(base_val_raw, (int, float))
                ):
                    continue
                base_val = float(base_val_raw)
                metric_soft, metric_hard = _thresholds_for_metric(metric_key)
                rows.append({
                    "key": f"{expected_backend}::{metric_key}",
                    "backend": expected_backend,
                    "metric": metric_key,
                    "unit": unit,
                    "direction": direction,
                    "baseline": base_val,
                    "actual": None,
                    "deltaPct": None,
                    "regressionPct": None,
                    "status": STATUS_MISSING,
                    "softThresholdPct": metric_soft,
                    "hardThresholdPct": metric_hard,
                })

    for report_id in sorted(reports.keys()):
        report = reports[report_id]
        backend = report["backend"]
        if require_hardware_soak:
            failures.extend(validate_hardware_soak_fidelity(report))
        if not report.get("passed", False):
            reasons = "; ".join(report.get("failureReasons") or ["soak evaluation passed=false"])
            failures.append({
                "key": report["reportKey"],
                "kind": "evaluation_failed",
                "message": f"PSS soak evaluation failed for {report['reportKey']}: {reasons}",
            })

        base_backend = baseline_backends.get(backend) if isinstance(baseline_backends, dict) else None
        if not isinstance(base_backend, dict):
            base_backend = {}

        for metric_key, unit, direction, spec_min_abs in METRIC_SPECS:
            base_val_raw = base_backend.get(metric_key)
            has_base_val = (
                base_val_raw is not None
                and not isinstance(base_val_raw, bool)
                and isinstance(base_val_raw, (int, float))
            )
            key = f"{report_id}::{metric_key}"
            metric_soft, metric_hard = _thresholds_for_metric(metric_key)

            if metric_key not in report["metrics"]:
                if has_base_val:
                    base_val = float(base_val_raw)
                    rows.append({
                        "key": key,
                        "backend": report_id,
                        "metric": metric_key,
                        "unit": unit,
                        "direction": direction,
                        "baseline": base_val,
                        "actual": None,
                        "deltaPct": None,
                        "regressionPct": None,
                        "status": STATUS_MISSING,
                        "softThresholdPct": metric_soft,
                        "hardThresholdPct": metric_hard,
                    })
                    failures.append({
                        "key": key,
                        "kind": "missing",
                        "message": (
                            f"Expected PSS soak metric {key} "
                            f"(baseline={_fmt_num(base_val, unit)}) was missing from this run."
                        ),
                    })
                continue

            actual = float(report["metrics"][metric_key])

            if not has_base_val:
                new_status = STATUS_NEW
                if fail_on_new:
                    new_status = STATUS_FAIL
                    failures.append({
                        "key": key,
                        "kind": "unbaselined",
                        "message": (
                            f"Unbaselined PSS soak metric {key} "
                            f"(actual={_fmt_num(actual, unit)}) is missing from the baseline file; "
                            "add a calibrated baseline entry before merging."
                        ),
                    })
                rows.append({
                    "key": key,
                    "backend": report_id,
                    "metric": metric_key,
                    "unit": unit,
                    "direction": direction,
                    "baseline": None,
                    "actual": actual,
                    "deltaPct": None,
                    "regressionPct": None,
                    "status": new_status,
                    "softThresholdPct": metric_soft,
                    "hardThresholdPct": metric_hard,
                })
                continue

            base_val = float(base_val_raw)
            min_abs = float(default_min_abs_map.get(metric_key, spec_min_abs))
            abs_diff = abs(actual - base_val)
            regression_pct = compute_regression_pct(actual, base_val, direction)

            raw_delta_pct = (
                ((actual - base_val) / abs(base_val)) * 100.0
                if base_val != 0.0
                else (0.0 if actual == 0.0 else (100.0 if actual > 0 else -100.0))
            )

            if abs_diff < min_abs:
                status = STATUS_OK
            elif regression_pct >= metric_hard:
                status = STATUS_FAIL
                failures.append({
                    "key": key,
                    "kind": "hard_regression",
                    "message": (
                        f"Hard PSS soak regression in {key}: actual={_fmt_num(actual, unit)} "
                        f"vs baseline={_fmt_num(base_val, unit)} "
                        f"({regression_pct:+.1f}% regression, hard threshold={metric_hard:.1f}%)."
                    ),
                })
            elif regression_pct >= metric_soft:
                status = STATUS_WARN
                warnings.append({
                    "key": key,
                    "kind": "soft_regression",
                    "message": (
                        f"Soft PSS soak regression in {key}: actual={_fmt_num(actual, unit)} "
                        f"vs baseline={_fmt_num(base_val, unit)} "
                        f"({regression_pct:+.1f}% regression, soft threshold={metric_soft:.1f}%)."
                    ),
                })
            elif regression_pct <= -metric_soft:
                status = STATUS_IMPROVED
            else:
                status = STATUS_OK

            rows.append({
                "key": key,
                "backend": report_id,
                "metric": metric_key,
                "unit": unit,
                "direction": direction,
                "baseline": base_val,
                "actual": actual,
                "deltaPct": raw_delta_pct,
                "regressionPct": regression_pct,
                "status": status,
                "softThresholdPct": metric_soft,
                "hardThresholdPct": metric_hard,
            })

    resolved_metric_thresholds: dict[str, dict[str, float]] = {}
    for metric_key, _, _, _ in METRIC_SPECS:
        if metric_key in metric_thresholds_raw and isinstance(metric_thresholds_raw[metric_key], dict):
            m_soft, m_hard = _thresholds_for_metric(metric_key)
            resolved_metric_thresholds[metric_key] = {
                "softThresholdPct": m_soft,
                "hardThresholdPct": m_hard,
            }

    return {
        "rows": rows,
        "warnings": warnings,
        "failures": failures,
        "defaults": {
            "softThresholdPct": default_soft,
            "hardThresholdPct": default_hard,
            "metricThresholds": resolved_metric_thresholds,
        },
    }


def build_baseline_document(
    reports: dict[str, dict[str, Any]],
    existing_baseline: dict[str, Any] | None = None,
    *,
    soft_threshold_pct: float | None = None,
    hard_threshold_pct: float | None = None,
    provenance_commit_sha: str | None = None,
    provenance_timestamp_utc: str | None = None,
    provenance_device_profile: str | None = None,
    provenance_gpu_mode: str | None = None,
    provenance_workflow: str | None = None,
    provenance_run_id: str | None = None,
) -> dict[str, Any]:
    existing_defaults = existing_baseline.get("defaults", {}) if isinstance(existing_baseline, dict) else {}
    existing_provenance = (
        existing_baseline.get("provenance", {})
        if isinstance(existing_baseline, dict) and isinstance(existing_baseline.get("provenance"), dict)
        else {}
    )
    existing_min_abs = (
        existing_defaults.get("minDeltaAbs", {})
        if isinstance(existing_defaults.get("minDeltaAbs"), dict)
        else {}
    )
    existing_metric_thresholds = (
        existing_defaults.get("metricThresholds")
        if isinstance(existing_defaults.get("metricThresholds"), dict)
        else None
    )
    existing_backends = existing_baseline.get("backends", {}) if isinstance(existing_baseline, dict) else {}

    min_delta_abs = {
        metric_key: float(existing_min_abs.get(metric_key, spec_min_abs))
        for metric_key, _, _, spec_min_abs in METRIC_SPECS
    }
    metric_thresholds: dict[str, dict[str, float]] = {}
    if existing_metric_thresholds:
        for metric_key, override in existing_metric_thresholds.items():
            if not isinstance(override, dict):
                continue
            entry_override: dict[str, float] = {}
            if "softThresholdPct" in override and isinstance(override["softThresholdPct"], (int, float)) and not isinstance(override["softThresholdPct"], bool):
                entry_override["softThresholdPct"] = float(override["softThresholdPct"])
            if "hardThresholdPct" in override and isinstance(override["hardThresholdPct"], (int, float)) and not isinstance(override["hardThresholdPct"], bool):
                entry_override["hardThresholdPct"] = float(override["hardThresholdPct"])
            if entry_override:
                metric_thresholds[str(metric_key)] = entry_override

    backends: dict[str, dict[str, float]] = {}
    if isinstance(existing_backends, dict):
        for backend, metrics in existing_backends.items():
            if isinstance(metrics, dict):
                backends[str(backend)] = {
                    k: float(v)
                    for k, v in metrics.items()
                    if isinstance(v, (int, float)) and not isinstance(v, bool)
                }

    for report_id in sorted(reports.keys()):
        report = reports[report_id]
        backend = report["backend"]
        entry = dict(backends.get(backend, {}))
        for metric_key, _, _, _ in METRIC_SPECS:
            if metric_key in report["metrics"]:
                entry[metric_key] = round(float(report["metrics"][metric_key]), 2)
        backends[backend] = entry

    commit_sha = (
        (provenance_commit_sha or "").strip()
        or os.environ.get("GITHUB_SHA", "").strip()
        or str(existing_provenance.get("commitSha") or "").strip()
        or "unknown"
    )
    timestamp_utc = (
        (provenance_timestamp_utc or "").strip()
        or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    )
    device_profile = (
        (provenance_device_profile or "").strip()
        or str(existing_provenance.get("deviceProfile") or "").strip()
        or DEFAULT_DEVICE_PROFILE
    )
    gpu_mode = (
        (provenance_gpu_mode or "").strip()
        or str(existing_provenance.get("gpuMode") or "").strip()
        or DEFAULT_GPU_MODE
    )
    workflow_name = (
        (provenance_workflow or "").strip()
        or os.environ.get("GITHUB_WORKFLOW", "").strip()
    )
    run_id = (
        (provenance_run_id or "").strip()
        or os.environ.get("GITHUB_RUN_ID", "").strip()
    )

    provenance_doc: dict[str, str] = {
        "commitSha": commit_sha,
        "timestampUtc": timestamp_utc,
        "deviceProfile": device_profile,
        "gpuMode": gpu_mode,
    }
    if workflow_name:
        provenance_doc["workflow"] = workflow_name
    if run_id:
        provenance_doc["runId"] = run_id

    defaults_doc: dict[str, Any] = {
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
    }
    if metric_thresholds:
        defaults_doc["metricThresholds"] = metric_thresholds
    defaults_doc["minDeltaAbs"] = min_delta_abs

    return {
        "schemaVersion": SCHEMA_VERSION,
        "provenance": provenance_doc,
        "defaults": defaults_doc,
        "backends": {k: backends[k] for k in sorted(backends.keys())},
    }


def emit_annotations(
    warnings: list[dict[str, str]],
    failures: list[dict[str, str]],
    parse_errors: list[dict[str, str]],
    file_count: int,
    stream=None,
    *,
    breach_warnings: list[dict[str, str]] | None = None,
) -> None:
    out = stream or sys.stdout
    if file_count == 0:
        msg = escape_annotation_value(
            "No multi-teleport PSS soak JSON reports were found; baseline gate failed."
        )
        print(f"::error title=PSS Soak Reports::{msg}", file=out)
    for err in parse_errors:
        title = escape_annotation_property(os.path.basename(err["file"]))
        body = escape_annotation_value(err["message"])
        print(f"::error title={title}::{body}", file=out)
    for item in failures:
        title = escape_annotation_property(item["key"])
        body = escape_annotation_value(item["message"])
        print(f"::error title={title}::{body}", file=out)
    for item in breach_warnings or []:
        title = escape_annotation_property(item["key"])
        body = escape_annotation_value(item["message"])
        print(f"::warning title={title}::{body}", file=out)
    for item in warnings:
        title = escape_annotation_property(item["key"])
        body = escape_annotation_value(item["message"])
        print(f"::warning title={title}::{body}", file=out)


def _fmt_num(val: float | None, unit: str) -> str:
    if val is None:
        return "—"
    if unit in ("KB", "B"):
        return f"{val:,.0f} {unit}".strip()
    return f"{val:,.2f} {unit}".strip()


def _stage_badge(trim_stages: dict[str, dict[str, Any]], stage_name: str) -> str:
    stage = trim_stages.get(stage_name)
    if stage is None:
        return "—"
    return "PASS" if stage["passed"] else "FAIL"


def render_markdown(
    reports: dict[str, dict[str, Any]],
    comparison: dict[str, Any],
    parse_errors: list[dict[str, str]],
    file_count: int,
    *,
    title: str = "Multi-Teleport PSS Soak & Trim Report",
    baseline_path: str = "",
    write_baseline_path: str = "",
    step_outcome: str = "",
    breach_warnings: list[dict[str, str]] | None = None,
    blocking_failures: list[dict[str, str]] | None = None,
) -> str:
    rows = comparison["rows"]
    warnings = comparison["warnings"]
    failures = comparison["failures"] if blocking_failures is None else blocking_failures
    breaches = list(breach_warnings or [])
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
        overall = f"SKIPPED (upstream instrumentation step outcome: {normalized_outcome})"
    elif file_count == 0:
        overall = "FAILED (no soak JSON reports found)"
    elif parse_errors or failures:
        overall = (
            f"FAILED ({len(parse_errors)} parse error(s), "
            f"{len(failures)} failure(s), {len(warnings)} soft regression(s))"
        )
    elif breaches:
        overall = (
            f"WARN ({len(breaches)} candidate threshold breach(es), "
            f"{len(warnings)} soft regression(s))"
        )
    elif warnings:
        overall = f"WARN ({len(warnings)} soft regression(s))"
    else:
        overall = "PASSED"

    lines.append(f"**Status:** `{overall}`")
    lines.append(
        f"**Thresholds:** soft `+{defaults['softThresholdPct']:.0f}%`, "
        f"hard `+{defaults['hardThresholdPct']:.0f}%`"
    )
    if baseline_path:
        lines.append(f"**Baseline:** `{baseline_path}`")
    if write_baseline_path and not upstream_failed:
        lines.append(f"**Refreshed baseline candidate written to:** `{write_baseline_path}`")
    lines.append("")

    if upstream_failed:
        if file_count == 0 or (not reports and not display_rows):
            lines.append(
                f"Baseline comparison was skipped because the upstream instrumentation step ended with outcome "
                f"`{normalized_outcome}` and produced no PSS soak JSON reports."
            )
            lines.append("")
        else:
            lines.append(
                f"Baseline comparison was skipped because the upstream instrumentation step ended with outcome "
                f"`{normalized_outcome}`. Partial PSS soak results collected before failure are listed below "
                f"(missing baseline backends/metrics omitted):"
            )
            lines.append("")
            if reports:
                lines.extend([
                    "### Backend Soak & Trim Evaluation",
                    "",
                    "| Report | Regions | Overall | Plateau | TRIM_MEMORY_UI_HIDDEN | TRIM_MEMORY_BACKGROUND | onLowMemory |",
                    "| :--- | ---: | :--- | :--- | :--- | :--- | :--- |",
                ])
                for report_id in sorted(reports.keys()):
                    rep = reports[report_id]
                    overall_badge = "PASS" if rep["passed"] else "FAIL"
                    plateau_status = "PASS" if rep["plateauPassed"] else "FAIL"
                    ui_hidden = _stage_badge(rep["trimStages"], "TRIM_MEMORY_UI_HIDDEN")
                    background = _stage_badge(rep["trimStages"], "TRIM_MEMORY_BACKGROUND")
                    low_mem = _stage_badge(rep["trimStages"], "onLowMemory")
                    lines.append(
                        f"| `{report_id}` | {rep['regionCount']} | **{overall_badge}** | **{plateau_status}** "
                        f"| **{ui_hidden}** | **{background}** | **{low_mem}** |"
                    )
                lines.append("")

            if display_rows:
                lines.extend([
                    "### Baseline Comparison",
                    "",
                    "| Backend | Metric | Baseline | Actual | Delta | Status |",
                    "| :--- | :--- | ---: | ---: | ---: | :--- |",
                ])
                for row in display_rows:
                    unit = row["unit"]
                    base_str = _fmt_num(row["baseline"], unit)
                    actual_str = _fmt_num(row["actual"], unit)
                    delta_str = f"{row['deltaPct']:+.1f}%" if row["deltaPct"] is not None else "—"
                    lines.append(
                        f"| `{row['backend']}` | `{row['metric']}` | {base_str} "
                        f"| {actual_str} | {delta_str} | **{row['status']}** |"
                    )
                lines.append("")
    elif file_count == 0:
        lines.append("No multi-teleport PSS soak JSON reports were found in the configured report directories.")
        lines.append("")
    else:
        if reports:
            lines.extend([
                "### Backend Soak & Trim Evaluation",
                "",
                "| Report | Regions | Overall | Plateau | TRIM_MEMORY_UI_HIDDEN | TRIM_MEMORY_BACKGROUND | onLowMemory |",
                "| :--- | ---: | :--- | :--- | :--- | :--- | :--- |",
            ])
            for report_id in sorted(reports.keys()):
                rep = reports[report_id]
                overall_badge = "PASS" if rep["passed"] else "FAIL"
                plateau_status = "PASS" if rep["plateauPassed"] else "FAIL"
                ui_hidden = _stage_badge(rep["trimStages"], "TRIM_MEMORY_UI_HIDDEN")
                background = _stage_badge(rep["trimStages"], "TRIM_MEMORY_BACKGROUND")
                low_mem = _stage_badge(rep["trimStages"], "onLowMemory")
                lines.append(
                    f"| `{report_id}` | {rep['regionCount']} | **{overall_badge}** | **{plateau_status}** "
                    f"| **{ui_hidden}** | **{background}** | **{low_mem}** |"
                )
            lines.append("")

        if display_rows:
            lines.extend([
                "### Baseline Comparison",
                "",
                "| Backend | Metric | Baseline | Actual | Delta | Status |",
                "| :--- | :--- | ---: | ---: | ---: | :--- |",
            ])
            for row in display_rows:
                unit = row["unit"]
                base_str = _fmt_num(row["baseline"], unit)
                actual_str = _fmt_num(row["actual"], unit)
                delta_str = f"{row['deltaPct']:+.1f}%" if row["deltaPct"] is not None else "—"
                lines.append(
                    f"| `{row['backend']}` | `{row['metric']}` | {base_str} "
                    f"| {actual_str} | {delta_str} | **{row['status']}** |"
                )
            lines.append("")

    if parse_errors:
        lines.append("### JSON Parse Errors")
        lines.append("")
        for err in parse_errors:
            lines.append(f"- `{err['file']}`: {err['message']}")
        lines.append("")

    if display_failures:
        lines.append("### Blocking Failures")
        lines.append("")
        for item in display_failures:
            lines.append(f"- **`{item['key']}`**: {item['message']}")
        lines.append("")

    if breaches:
        lines.append("### Candidate Baseline Threshold Violations (Review Required)")
        lines.append("")
        lines.append(
            "> **Reviewer action required:** Candidate baseline JSON was emitted in refresh mode "
            "despite one or more ceiling or trim threshold violations. Review the violations below "
            "and decide whether to fix the regression or promote the candidate baseline."
        )
        lines.append("")
        for item in breaches:
            lines.append(f"- **`{item['key']}`**: {item['message']}")
        lines.append("")

    if warnings:
        lines.append("### Soft Regression Warnings")
        lines.append("")
        for item in warnings:
            lines.append(f"- **`{item['key']}`**: {item['message']}")
        lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def build_arg_parser() -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(
        description="Compare multi-teleport PSS soak JSON reports against a versioned baseline."
    )
    ap.add_argument(
        "--title",
        default="Multi-Teleport PSS Soak & Trim Report",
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
        help="Optional path to versioned PSS soak baseline JSON file.",
    )
    ap.add_argument(
        "--validate-baseline",
        default="",
        help="Validate a PSS soak baseline JSON file schema and exit.",
    )
    ap.add_argument(
        "--check-refresh-workflow",
        default="",
        help=(
            "Optional refresh workflow YAML path to check against baseline defaults when "
            "using --validate-baseline."
        ),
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
        help="Override default hard failing regression threshold percentage.",
    )
    ap.add_argument(
        "--write-baseline",
        default="",
        help="Write a refreshed baseline JSON document from the discovered reports to this path.",
    )
    ap.add_argument(
        "--provenance-commit-sha",
        default="",
        help="Git commit SHA to record in provenance.commitSha when using --write-baseline.",
    )
    ap.add_argument(
        "--provenance-timestamp-utc",
        default="",
        help="ISO-8601 UTC timestamp to record in provenance.timestampUtc when using --write-baseline.",
    )
    ap.add_argument(
        "--provenance-device-profile",
        default="",
        help="Managed device profile (e.g. pixel6Api34Atd) to record in provenance.deviceProfile.",
    )
    ap.add_argument(
        "--provenance-gpu-mode",
        default="",
        help="Emulator GPU mode (e.g. swiftshader_indirect) to record in provenance.gpuMode.",
    )
    ap.add_argument(
        "--provenance-workflow",
        default="",
        help="Source workflow name to record in provenance.workflow when using --write-baseline.",
    )
    ap.add_argument(
        "--provenance-run-id",
        default="",
        help="GitHub Actions run ID to record in provenance.runId when using --write-baseline.",
    )
    ap.add_argument(
        "--require-run-provenance",
        action="store_true",
        help="When used with --validate-baseline, require provenance.workflow and provenance.runId.",
    )
    ap.add_argument(
        "--fail-on-new",
        action="store_true",
        help=(
            "Treat reported PSS soak metrics absent from the baseline file as hard failures "
            "instead of non-failing STATUS_NEW."
        ),
    )
    ap.add_argument(
        "--no-fail-on-regression",
        action="store_true",
        help="Do not exit non-zero on baseline comparison regressions (evaluation failures and parse errors still fail).",
    )
    ap.add_argument(
        "--allow-ceiling-breach-candidate",
        action="store_true",
        help=(
            "Refresh-only mode (requires --write-baseline): write the candidate baseline JSON and "
            "downgrade ceiling/trim evaluation failures to ::warning annotations and a step-summary "
            "review callout instead of exiting non-zero. Missing reports, parse errors, and missing "
            "baseline metrics still fail."
        ),
    )
    ap.add_argument(
        "--require-hardware-soak",
        action="store_true",
        help=(
            "Require every PSS soak report to have soakClassification='hardware_soak', "
            "usedSoftwareGlFallback=false, and full-viewport (non-512x512) dimensions."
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

    if args.validate_baseline:
        try:
            doc = load_baseline(
                args.validate_baseline,
                require_run_provenance=args.require_run_provenance,
            )
            assert doc is not None
            if args.check_refresh_workflow:
                validate_baseline_workflow_alignment(
                    doc,
                    args.check_refresh_workflow,
                    baseline_source=args.validate_baseline,
                )
            extra = (
                f", aligned with {args.check_refresh_workflow}"
                if args.check_refresh_workflow
                else ""
            )
            print(
                f"OK: validated PSS soak baseline {args.validate_baseline} "
                f"({len(doc['backends'])} backend(s){extra})."
            )
            return 0
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(f"ERROR: {exc}", file=sys.stderr)
            return 1

    if args.allow_ceiling_breach_candidate and not args.write_baseline:
        ap.error("--allow-ceiling-breach-candidate requires --write-baseline.")

    result_inputs = list(args.results) + list(args.paths)
    reports, parse_errors, file_count = parse_soak_reports(result_inputs)

    baseline_data: dict[str, Any] | None = None
    if args.baseline:
        try:
            baseline_data = load_baseline(args.baseline)
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            parse_errors.append({"file": args.baseline, "message": str(exc)})

    comparison = compare_against_baseline(
        reports,
        baseline_data,
        soft_threshold_pct=args.soft_threshold_pct,
        hard_threshold_pct=args.hard_threshold_pct,
        fail_on_new=args.fail_on_new,
        require_hardware_soak=args.require_hardware_soak,
    )

    normalized_step_outcome = (args.step_outcome or "").strip().lower()
    upstream_failed = bool(normalized_step_outcome) and normalized_step_outcome != "success"
    has_hardware_fidelity_failures = any(
        item.get("kind") == "hardware_soak_fidelity" for item in comparison["failures"]
    )

    wrote_baseline = False
    if args.write_baseline and reports and not upstream_failed and not has_hardware_fidelity_failures:
        out_doc = build_baseline_document(
            reports,
            existing_baseline=baseline_data,
            soft_threshold_pct=args.soft_threshold_pct,
            hard_threshold_pct=args.hard_threshold_pct,
            provenance_commit_sha=args.provenance_commit_sha or None,
            provenance_timestamp_utc=args.provenance_timestamp_utc or None,
            provenance_device_profile=args.provenance_device_profile or None,
            provenance_gpu_mode=args.provenance_gpu_mode or None,
            provenance_workflow=args.provenance_workflow or None,
            provenance_run_id=args.provenance_run_id or None,
        )
        out_parent = os.path.dirname(os.path.abspath(args.write_baseline))
        if out_parent:
            os.makedirs(out_parent, exist_ok=True)
        with open(args.write_baseline, "w", encoding="utf-8") as fh:
            json.dump(out_doc, fh, indent=2, sort_keys=False)
            fh.write("\n")
        wrote_baseline = True

    breach_warnings: list[dict[str, str]] = []
    if args.allow_ceiling_breach_candidate:
        blocking_failures = []
        for item in comparison["failures"]:
            kind = item.get("kind")
            if kind == "evaluation_failed":
                breach_warnings.append(item)
            elif args.no_fail_on_regression and kind == "hard_regression":
                breach_warnings.append(item)
            else:
                blocking_failures.append(item)
        annotation_failures = blocking_failures
    else:
        blocking_failures = [
            item
            for item in comparison["failures"]
            if not (args.no_fail_on_regression and item.get("kind") == "hard_regression")
        ]
        annotation_failures = comparison["failures"]

    if not upstream_failed:
        emit_annotations(
            comparison["warnings"],
            annotation_failures,
            parse_errors,
            file_count,
            breach_warnings=breach_warnings,
        )

    markdown = render_markdown(
        reports,
        comparison,
        parse_errors,
        file_count,
        title=args.title,
        baseline_path=args.baseline,
        write_baseline_path=args.write_baseline if wrote_baseline else "",
        step_outcome=normalized_step_outcome,
        breach_warnings=breach_warnings,
        blocking_failures=blocking_failures if args.allow_ceiling_breach_candidate else None,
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

    if file_count == 0 or parse_errors or blocking_failures:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
