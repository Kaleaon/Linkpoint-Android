#!/usr/bin/env python3
"""
Backward-compatible OpenSim Live Tests JUnit reporter wrapper.

Delegates to `tools/ci/report_junit.py` with OpenSim-specific defaults so
`.github/workflows/opensim-live.yml` and `tools/opensim/test_live_harness.py`
continue to work unchanged with `permissions: contents: read`.
"""
import argparse
import importlib.util
import os
import sys


def _load_shared_reporter():
    shared_path = os.path.abspath(
        os.path.join(os.path.dirname(__file__), "..", "ci", "report_junit.py")
    )
    spec = importlib.util.spec_from_file_location("_linkpoint_ci_report_junit", shared_path)
    if spec is None or spec.loader is None:
        raise ImportError(f"Unable to load shared JUnit reporter from {shared_path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


_shared = _load_shared_reporter()

MAX_TRACE_CHARS = _shared.MAX_TRACE_CHARS
MAX_LOG_LINES = _shared.MAX_LOG_LINES
MAX_LOG_CHARS = _shared.MAX_LOG_CHARS
MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS = _shared.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS
MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS = _shared.MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS

escape_annotation_value = _shared.escape_annotation_value
escape_annotation_property = _shared.escape_annotation_property
parse_junit_reports = _shared.parse_junit_reports
parse_latency_reports = _shared.parse_latency_reports
filter_latency_reports = _shared.filter_latency_reports
aggregate_latency_reports = _shared.aggregate_latency_reports
validate_min_latency_samples = _shared.validate_min_latency_samples
load_latency_baseline = _shared.load_latency_baseline
resolve_latency_noise_floor = _shared.resolve_latency_noise_floor
is_valid_sha256_hex = _shared.is_valid_sha256_hex
compute_live_instrumentation_digest = _shared.compute_live_instrumentation_digest
validate_latency_baseline_document = _shared.validate_latency_baseline_document
build_latency_baseline_document = _shared.build_latency_baseline_document
validate_latency_baseline_workflow_alignment = _shared.validate_latency_baseline_workflow_alignment
is_pending_calibration_active_for_digest = _shared.is_pending_calibration_active_for_digest
compare_latency_against_baseline = _shared.compare_latency_against_baseline
get_active_pending_calibration = _shared.get_active_pending_calibration
read_log_tail = _shared.read_log_tail
emit_annotations = _shared.emit_annotations
emit_latency_baseline_annotations = _shared.emit_latency_baseline_annotations


def render_markdown(
    totals,
    failures,
    step_outcome,
    log_tail,
    latency_reports=None,
    latency_comparison=None,
    pending_calibration=None,
):
    return _shared.render_markdown(
        totals,
        failures,
        step_outcome,
        log_tail,
        title="OpenSim Live Protocol Tests",
        include_log_section=bool(step_outcome and step_outcome != "success"),
        log_title="OpenSim Console Log (tail)",
        log_name="opensim.log",
        latency_reports=latency_reports,
        latency_comparison=latency_comparison,
        pending_calibration=pending_calibration,
    )


def main(argv=None):
    ap = argparse.ArgumentParser(description="Publish JUnit summary and annotations for OpenSim Live Tests.")
    ap.add_argument("--results-dir", default="core/build/test-results/liveTest")
    ap.add_argument("--latency-dir", default="core/build/reports/live-latency")
    ap.add_argument("--latency-baseline", default="")
    ap.add_argument("--check-instrumentation-root", default="")
    ap.add_argument("--max-pending-calibration-age-days", type=float, default=None)
    ap.add_argument("--fail-on-latency-regression", action="store_true")
    ap.add_argument("--fail-on-new", action="store_true")
    ap.add_argument("--test-name", dest="test_names", action="append", default=[])
    ap.add_argument("--min-latency-samples", type=int, default=0)
    ap.add_argument("--opensim-log", default="/tmp/linkpoint-opensim/opensim.log")
    ap.add_argument("--step-outcome", default="")
    ap.add_argument("--summary-file", default=os.environ.get("GITHUB_STEP_SUMMARY", ""))
    args = ap.parse_args(argv)

    shared_argv = [
        "--title", "OpenSim Live Protocol Tests",
        "--results-dir", args.results_dir,
        "--latency-dir", args.latency_dir,
        "--step-outcome", args.step_outcome,
        "--log-file", args.opensim_log,
        "--log-title", "OpenSim Console Log (tail)",
        "--log-on-failure-only",
        "--summary-file", args.summary_file,
    ]
    if args.latency_baseline:
        shared_argv.extend(["--latency-baseline", args.latency_baseline])
    if args.check_instrumentation_root:
        shared_argv.extend(["--check-instrumentation-root", args.check_instrumentation_root])
    if args.max_pending_calibration_age_days is not None:
        shared_argv.extend(["--max-pending-calibration-age-days", str(args.max_pending_calibration_age_days)])
    if args.fail_on_latency_regression:
        shared_argv.append("--fail-on-latency-regression")
    if args.fail_on_new:
        shared_argv.append("--fail-on-new")
    for test_name in args.test_names:
        shared_argv.extend(["--test-name", test_name])
    if args.min_latency_samples:
        shared_argv.extend(["--min-latency-samples", str(args.min_latency_samples)])
    return _shared.main(shared_argv)


if __name__ == "__main__":
    sys.exit(main())
