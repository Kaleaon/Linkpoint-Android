#!/usr/bin/env python3
"""Parse multi-teleport PSS soak JSON reports, compare against a versioned baseline,
and publish:
- GitHub Actions `::warning` annotations for soft threshold regressions, parse errors,
  or missing soak reports
- Markdown summary tables to `$GITHUB_STEP_SUMMARY`
- Optional refreshed baseline JSON file via `--write-baseline`

Uses only the Python standard library and works with `permissions: contents: read`.
Exits 0 when reports are missing or soft regressions are detected so primary JUnit
instrumentation failures are never masked.
"""

from __future__ import annotations

import argparse
import glob
import json
import math
import os
import sys
from typing import Any

DEFAULT_SOFT_THRESHOLD_PCT = 20.0
SCHEMA_VERSION = 1
REPORT_GLOB_PATTERN = "multi-teleport-pss-soak-report-*.json"

STATUS_OK = "OK"
STATUS_IMPROVED = "IMPROVED"
STATUS_NEW = "NEW"
STATUS_WARN = "WARN"

# Ordered metric definitions: (metric_key, unit, direction, default_min_delta_abs)
METRIC_SPECS: tuple[tuple[str, str, str, float], ...] = (
    ("peakTotalPssKb", "KB", "lower_is_better", 16_384.0),
    ("peakNativeAndGraphicsPssKb", "KB", "lower_is_better", 16_384.0),
    ("slopeKbPerCycle", "KB/cycle", "lower_is_better", 256.0),
    ("medianGrowthKb", "KB", "lower_is_better", 2_048.0),
    ("backgroundTrimCacheResidencyDeltaBytes", "B", "higher_is_better", 65_536.0),
    ("lowMemoryTrimCacheResidencyDeltaBytes", "B", "higher_is_better", 65_536.0),
)

TRIM_STAGE_TO_METRIC = {
    "TRIM_MEMORY_BACKGROUND": "backgroundTrimCacheResidencyDeltaBytes",
    "onLowMemory": "lowMemoryTrimCacheResidencyDeltaBytes",
}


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


def discover_soak_report_files(results_paths: Any) -> list[str]:
    if isinstance(results_paths, (str, os.PathLike)):
        entries = [os.fspath(results_paths)]
    else:
        entries = [os.fspath(p) for p in (results_paths or []) if p]

    seen: dict[str, str] = {}
    for entry in entries:
        candidates: list[str] = []
        if os.path.isdir(entry):
            candidates = glob.glob(
                os.path.join(entry, "**", REPORT_GLOB_PATTERN),
                recursive=True,
            )
        elif os.path.isfile(entry):
            candidates = [entry]
        else:
            for match in glob.glob(entry, recursive=True):
                if os.path.isdir(match):
                    candidates.extend(
                        glob.glob(
                            os.path.join(match, "**", REPORT_GLOB_PATTERN),
                            recursive=True,
                        )
                    )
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


def _normalize_report(payload: Any, path: str) -> dict[str, Any]:
    if not isinstance(payload, dict):
        raise ValueError("Soak report JSON root must be an object")

    backend = str(payload.get("backend") or "").strip()
    if not backend:
        raise ValueError("Soak report missing required 'backend' field")

    plateau = payload.get("plateauEvaluation")
    if not isinstance(plateau, dict):
        raise ValueError(f"Soak report for backend {backend!r} missing 'plateauEvaluation' object")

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
    for entry in trim_evals_raw:
        if not isinstance(entry, dict):
            raise ValueError(f"Trim evaluation entry in {backend!r} must be an object")
        stage_name = str(entry.get("stageName") or "").strip()
        if not stage_name:
            continue
        cache_delta = _require_finite_number(entry, "cacheResidencyDeltaBytes", f"{backend}.trim[{stage_name}]")
        trim_stages[stage_name] = {
            "passed": bool(entry.get("passed", False)),
            "cacheResidencyDeltaBytes": cache_delta,
            "violations": list(entry.get("violations") or []),
        }
        metric_key = TRIM_STAGE_TO_METRIC.get(stage_name)
        if metric_key is not None:
            metrics[metric_key] = cache_delta

    return {
        "file": path,
        "suiteName": str(payload.get("suiteName") or "MultiTeleportPssSoakInstrumentationTest"),
        "backend": backend,
        "regionCount": int(payload.get("regionCount") or 0),
        "plateauPassed": bool(plateau.get("passed", False)),
        "plateauViolations": list(plateau.get("violations") or []),
        "trimStages": trim_stages,
        "metrics": metrics,
    }


def parse_soak_reports(results_paths: Any) -> tuple[dict[str, dict[str, Any]], list[dict[str, str]], int]:
    """Parse soak JSON reports and return (reports_by_backend, parse_errors, file_count)."""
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
            reports[rec["backend"]] = rec
        except ValueError as exc:
            parse_errors.append({
                "file": path,
                "message": str(exc),
            })

    return reports, parse_errors, len(json_files)


def load_baseline(baseline_path: str | None) -> dict[str, Any] | None:
    if not baseline_path:
        return None
    if not os.path.isfile(baseline_path):
        raise FileNotFoundError(f"Baseline file not found: {baseline_path}")
    with open(baseline_path, encoding="utf-8") as fh:
        data = json.load(fh)
    if not isinstance(data, dict) or not isinstance(data.get("backends"), dict):
        raise ValueError(f"Baseline file {baseline_path!r} must be a JSON object containing a 'backends' mapping")
    return data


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


def compare_against_baseline(
    reports: dict[str, dict[str, Any]],
    baseline: dict[str, Any] | None,
    *,
    soft_threshold_pct: float | None = None,
) -> dict[str, Any]:
    """Compare measured soak metrics per backend against a baseline with soft warning thresholds."""
    defaults = baseline.get("defaults", {}) if isinstance(baseline, dict) else {}
    default_soft = (
        float(soft_threshold_pct)
        if soft_threshold_pct is not None
        else float(defaults.get("softThresholdPct", DEFAULT_SOFT_THRESHOLD_PCT))
    )
    default_min_abs_map = defaults.get("minDeltaAbs", {}) if isinstance(defaults.get("minDeltaAbs"), dict) else {}
    baseline_backends = baseline.get("backends", {}) if isinstance(baseline, dict) else {}

    rows: list[dict[str, Any]] = []
    warnings: list[dict[str, str]] = []

    for backend in sorted(reports.keys()):
        report = reports[backend]
        base_backend = baseline_backends.get(backend) if isinstance(baseline_backends, dict) else None
        if not isinstance(base_backend, dict):
            base_backend = {}

        for metric_key, unit, direction, spec_min_abs in METRIC_SPECS:
            if metric_key not in report["metrics"]:
                continue
            actual = float(report["metrics"][metric_key])
            base_val_raw = base_backend.get(metric_key)
            key = f"{backend}::{metric_key}"

            if base_val_raw is None or isinstance(base_val_raw, bool) or not isinstance(base_val_raw, (int, float)):
                rows.append({
                    "key": key,
                    "backend": backend,
                    "metric": metric_key,
                    "unit": unit,
                    "direction": direction,
                    "baseline": None,
                    "actual": actual,
                    "deltaPct": None,
                    "regressionPct": None,
                    "status": STATUS_NEW,
                    "softThresholdPct": default_soft,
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
            elif regression_pct >= default_soft:
                status = STATUS_WARN
                warnings.append({
                    "key": key,
                    "kind": "soft_regression",
                    "message": (
                        f"Soft PSS soak regression in {key}: actual={_fmt_num(actual, unit)} "
                        f"vs baseline={_fmt_num(base_val, unit)} "
                        f"({regression_pct:+.1f}% regression, soft threshold={default_soft:.1f}%)."
                    ),
                })
            elif regression_pct <= -default_soft:
                status = STATUS_IMPROVED
            else:
                status = STATUS_OK

            rows.append({
                "key": key,
                "backend": backend,
                "metric": metric_key,
                "unit": unit,
                "direction": direction,
                "baseline": base_val,
                "actual": actual,
                "deltaPct": raw_delta_pct,
                "regressionPct": regression_pct,
                "status": status,
                "softThresholdPct": default_soft,
            })

    return {
        "rows": rows,
        "warnings": warnings,
        "defaults": {
            "softThresholdPct": default_soft,
        },
    }


def build_baseline_document(
    reports: dict[str, dict[str, Any]],
    existing_baseline: dict[str, Any] | None = None,
    *,
    soft_threshold_pct: float | None = None,
) -> dict[str, Any]:
    existing_defaults = existing_baseline.get("defaults", {}) if isinstance(existing_baseline, dict) else {}
    existing_min_abs = (
        existing_defaults.get("minDeltaAbs", {})
        if isinstance(existing_defaults.get("minDeltaAbs"), dict)
        else {}
    )
    existing_backends = existing_baseline.get("backends", {}) if isinstance(existing_baseline, dict) else {}

    min_delta_abs = {
        metric_key: float(existing_min_abs.get(metric_key, spec_min_abs))
        for metric_key, _, _, spec_min_abs in METRIC_SPECS
    }

    backends: dict[str, dict[str, float]] = {}
    if isinstance(existing_backends, dict):
        for backend, metrics in existing_backends.items():
            if isinstance(metrics, dict):
                backends[str(backend)] = {
                    k: float(v)
                    for k, v in metrics.items()
                    if isinstance(v, (int, float)) and not isinstance(v, bool)
                }

    for backend in sorted(reports.keys()):
        entry = dict(backends.get(backend, {}))
        for metric_key, _, _, _ in METRIC_SPECS:
            if metric_key in reports[backend]["metrics"]:
                entry[metric_key] = round(float(reports[backend]["metrics"][metric_key]), 2)
        backends[backend] = entry

    return {
        "schemaVersion": SCHEMA_VERSION,
        "defaults": {
            "softThresholdPct": float(
                soft_threshold_pct
                if soft_threshold_pct is not None
                else existing_defaults.get("softThresholdPct", DEFAULT_SOFT_THRESHOLD_PCT)
            ),
            "minDeltaAbs": min_delta_abs,
        },
        "backends": {k: backends[k] for k in sorted(backends.keys())},
    }


def emit_annotations(
    warnings: list[dict[str, str]],
    parse_errors: list[dict[str, str]],
    file_count: int,
    stream=None,
) -> None:
    out = stream or sys.stdout
    if file_count == 0:
        msg = escape_annotation_value(
            "No multi-teleport PSS soak JSON reports were found; skipping baseline comparison."
        )
        print(f"::warning title=PSS Soak Reports::{msg}", file=out)
    for err in parse_errors:
        title = escape_annotation_property(os.path.basename(err["file"]))
        body = escape_annotation_value(err["message"])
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
) -> str:
    rows = comparison["rows"]
    warnings = comparison["warnings"]
    defaults = comparison["defaults"]

    lines = [f"## {title}", ""]

    if file_count == 0:
        overall = "SKIPPED (no soak JSON reports found)"
    elif parse_errors:
        overall = f"WARN ({len(parse_errors)} parse error(s), {len(warnings)} soft regression(s))"
    elif warnings:
        overall = f"WARN ({len(warnings)} soft regression(s))"
    else:
        overall = "PASSED"

    lines.append(f"**Status:** `{overall}`")
    lines.append(f"**Soft regression threshold:** `+{defaults['softThresholdPct']:.0f}%`")
    if baseline_path:
        lines.append(f"**Baseline:** `{baseline_path}`")
    if write_baseline_path:
        lines.append(f"**Refreshed baseline candidate written to:** `{write_baseline_path}`")
    lines.append("")

    if file_count == 0:
        lines.append("No multi-teleport PSS soak JSON reports were found in the configured report directories.")
        lines.append("")
    else:
        if reports:
            lines.extend([
                "### Backend Soak & Trim Evaluation",
                "",
                "| Backend | Regions | Plateau | TRIM_MEMORY_UI_HIDDEN | TRIM_MEMORY_BACKGROUND | onLowMemory |",
                "| :--- | ---: | :--- | :--- | :--- | :--- |",
            ])
            for backend in sorted(reports.keys()):
                rep = reports[backend]
                plateau_status = "PASS" if rep["plateauPassed"] else "FAIL"
                ui_hidden = _stage_badge(rep["trimStages"], "TRIM_MEMORY_UI_HIDDEN")
                background = _stage_badge(rep["trimStages"], "TRIM_MEMORY_BACKGROUND")
                low_mem = _stage_badge(rep["trimStages"], "onLowMemory")
                lines.append(
                    f"| `{backend}` | {rep['regionCount']} | **{plateau_status}** "
                    f"| **{ui_hidden}** | **{background}** | **{low_mem}** |"
                )
            lines.append("")

        if rows:
            lines.extend([
                "### Baseline Comparison",
                "",
                "| Backend | Metric | Baseline | Actual | Delta | Status |",
                "| :--- | :--- | ---: | ---: | ---: | :--- |",
            ])
            for row in rows:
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
        lines.append("### JSON Parse Warnings")
        lines.append("")
        for err in parse_errors:
            lines.append(f"- `{err['file']}`: {err['message']}")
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
        "--soft-threshold-pct",
        type=float,
        default=None,
        help="Override default soft warning regression threshold percentage.",
    )
    ap.add_argument(
        "--write-baseline",
        default="",
        help="Write a refreshed baseline JSON document from the discovered reports to this path.",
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
    )

    if args.write_baseline and reports:
        out_doc = build_baseline_document(
            reports,
            existing_baseline=baseline_data,
            soft_threshold_pct=args.soft_threshold_pct,
        )
        out_parent = os.path.dirname(os.path.abspath(args.write_baseline))
        if out_parent:
            os.makedirs(out_parent, exist_ok=True)
        with open(args.write_baseline, "w", encoding="utf-8") as fh:
            json.dump(out_doc, fh, indent=2, sort_keys=False)
            fh.write("\n")

    emit_annotations(comparison["warnings"], parse_errors, file_count)

    markdown = render_markdown(
        reports,
        comparison,
        parse_errors,
        file_count,
        title=args.title,
        baseline_path=args.baseline,
        write_baseline_path=args.write_baseline,
    )

    if args.summary_file:
        summary_parent = os.path.dirname(os.path.abspath(args.summary_file))
        if summary_parent:
            os.makedirs(summary_parent, exist_ok=True)
        with open(args.summary_file, "a", encoding="utf-8") as fh:
            fh.write(markdown)
    else:
        print(markdown)

    # Always exit 0 so missing soak reports or soft baseline warnings never mask
    # primary instrumentation JUnit test outcomes.
    return 0


if __name__ == "__main__":
    sys.exit(main())
