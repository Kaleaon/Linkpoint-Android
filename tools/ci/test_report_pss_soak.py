#!/usr/bin/env python3
"""Unit tests for tools/ci/report_pss_soak.py."""

from datetime import datetime, timezone
import io
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import baseline_common
import report_pss_soak


def _write_json(path: str, payload: object) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2)


def _sample_soak_report(
    backend: str,
    *,
    peak_total_pss_kb: int = 300_000,
    peak_native_graphics_pss_kb: int = 200_000,
    slope_kb_per_cycle: float = 200.0,
    median_growth_kb: int = 2_000,
    ui_hidden_trim_delta_bytes: int = 100_000,
    bg_trim_delta_bytes: int = 2_000_000,
    low_mem_trim_delta_bytes: int = 2_500_000,
    plateau_passed: bool = True,
    ui_hidden_trim_passed: bool = True,
    bg_trim_passed: bool = True,
    low_mem_trim_passed: bool = True,
    include_ui_hidden: bool = True,
    include_bg_trim: bool = True,
    include_low_mem_trim: bool = True,
) -> dict:
    trim_evals = []
    if include_ui_hidden:
        trim_evals.append({
            "stageName": "TRIM_MEMORY_UI_HIDDEN",
            "passed": ui_hidden_trim_passed,
            "cacheResidencyDeltaBytes": ui_hidden_trim_delta_bytes,
            "nativeAndGraphicsPssDeltaKb": 0,
            "totalPssDeltaKb": 0,
            "violations": [] if ui_hidden_trim_passed else ["TRIM_MEMORY_UI_HIDDEN cache did not drop"],
        })
    if include_bg_trim:
        trim_evals.append({
            "stageName": "TRIM_MEMORY_BACKGROUND",
            "passed": bg_trim_passed,
            "cacheResidencyDeltaBytes": bg_trim_delta_bytes,
            "nativeAndGraphicsPssDeltaKb": 1_000,
            "totalPssDeltaKb": 1_000,
            "violations": [] if bg_trim_passed else ["TRIM_MEMORY_BACKGROUND PSS did not drop"],
        })
    if include_low_mem_trim:
        trim_evals.append({
            "stageName": "onLowMemory",
            "passed": low_mem_trim_passed,
            "cacheResidencyDeltaBytes": low_mem_trim_delta_bytes,
            "nativeAndGraphicsPssDeltaKb": 4_000,
            "totalPssDeltaKb": 5_000,
            "violations": [] if low_mem_trim_passed else ["onLowMemory PSS did not drop"],
        })
    return {
        "suiteName": "MultiTeleportPssSoakInstrumentationTest",
        "backend": backend,
        "regionCount": 10,
        "workloadContract": baseline_common.build_report_workload_contract("teleport-churn"),
        "budgetCeiling": {
            "maxTotalPssKb": 524_288,
            "maxNativeAndGraphicsPssKb": 350_000,
            "maxPostWarmupSlopeKbPerCycle": 1024.0,
            "maxPostWarmupMedianGrowthKb": 12288,
            "warmupCycles": 2,
        },
        "plateauEvaluation": {
            "passed": plateau_passed,
            "totalSamples": 11,
            "warmupCycles": 2,
            "earlyWindowMedianTotalPssKb": 290_000,
            "lateWindowMedianTotalPssKb": 290_000 + median_growth_kb,
            "medianGrowthKb": median_growth_kb,
            "slopeKbPerCycle": slope_kb_per_cycle,
            "peakTotalPssKb": peak_total_pss_kb,
            "peakNativeAndGraphicsPssKb": peak_native_graphics_pss_kb,
            "violations": [] if plateau_passed else ["slope exceeded ceiling"],
        },
        "teleportSamples": [],
        "trimEvaluations": trim_evals,
    }


def _sample_baseline() -> dict:
    return {
        "schemaVersion": 1,
        "provenance": {
            "commitSha": "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
            "timestampUtc": "2026-12-21T16:53:07Z",
            "deviceProfile": "pixel6Api34Atd",
            "gpuMode": "swiftshader_indirect",
        },
        "workloadContract": baseline_common.build_baseline_workload_contract(
            report_pss_soak.REQUIRED_BASELINE_WORKLOAD_TIERS
        ),
        "defaults": {
            "softThresholdPct": 20.0,
            "hardThresholdPct": 50.0,
            "minDeltaAbs": {
                "peakTotalPssKb": 16_384.0,
                "peakNativeAndGraphicsPssKb": 16_384.0,
                "slopeKbPerCycle": 256.0,
                "medianGrowthKb": 2_048.0,
                "uiHiddenTrimCacheResidencyDeltaBytes": 32_768.0,
                "backgroundTrimCacheResidencyDeltaBytes": 32_768.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 32_768.0,
            },
        },
        "backends": {
            "filament": {
                "peakTotalPssKb": 300_000.0,
                "peakNativeAndGraphicsPssKb": 200_000.0,
                "slopeKbPerCycle": 500.0,
                "medianGrowthKb": 4_000.0,
                "uiHiddenTrimCacheResidencyDeltaBytes": 100_000.0,
                "backgroundTrimCacheResidencyDeltaBytes": 2_000_000.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 2_500_000.0,
            },
            "gles": {
                "peakTotalPssKb": 280_000.0,
                "peakNativeAndGraphicsPssKb": 180_000.0,
                "slopeKbPerCycle": 500.0,
                "medianGrowthKb": 4_000.0,
                "uiHiddenTrimCacheResidencyDeltaBytes": 100_000.0,
                "backgroundTrimCacheResidencyDeltaBytes": 2_000_000.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 2_500_000.0,
            },
        },
    }


class ReportPssSoakTest(unittest.TestCase):
    def test_committed_baseline_passes_schema_validation_and_stays_below_ceiling(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "pss_soak_baseline.json")
        stdout_buf = io.StringIO()
        with mock.patch.object(sys, "stdout", stdout_buf):
            rc = report_pss_soak.main(["--validate-baseline", baseline_path])
        self.assertEqual(rc, 0)
        self.assertIn("OK: validated PSS soak baseline", stdout_buf.getvalue())

        with open(baseline_path, encoding="utf-8") as fh:
            doc = json.load(fh)
        self.assertEqual(doc["provenance"]["deviceProfile"], "pixel6Api34Atd")
        self.assertEqual(doc["provenance"]["gpuMode"], "swiftshader_indirect")
        metric_thresholds = doc["defaults"].get("metricThresholds", {})
        for peak_metric in ("peakTotalPssKb", "peakNativeAndGraphicsPssKb"):
            self.assertIn(
                peak_metric,
                metric_thresholds,
                f"Committed baseline must declare per-metric threshold override for {peak_metric}",
            )
            self.assertLessEqual(
                metric_thresholds[peak_metric]["hardThresholdPct"],
                20.0,
                f"Committed baseline {peak_metric} hardThresholdPct must be <= 20.0%",
            )
            self.assertLessEqual(
                metric_thresholds[peak_metric]["softThresholdPct"],
                metric_thresholds[peak_metric]["hardThresholdPct"],
            )
        # Both backends must stay strictly below the 512 MiB (524,288 KiB) calibrated ATD ceiling.
        for backend, metrics in doc["backends"].items():
            self.assertLess(
                metrics["peakTotalPssKb"],
                524_288.0,
                f"Baseline {backend}.peakTotalPssKb must stay below 524,288 KiB ceiling",
            )
            self.assertIn("uiHiddenTrimCacheResidencyDeltaBytes", metrics)

    def test_validate_baseline_rejects_missing_or_invalid_provenance(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            # Missing provenance object entirely
            no_prov = _sample_baseline()
            del no_prov["provenance"]
            bad_path = os.path.join(tmp, "no_prov.json")
            _write_json(bad_path, no_prov)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("provenance", stderr_buf.getvalue())

            # Non-UTC timestamp
            bad_ts = _sample_baseline()
            bad_ts["provenance"]["timestampUtc"] = "2026-12-21T16:53:07-08:00"
            bad_ts_path = os.path.join(tmp, "bad_ts.json")
            _write_json(bad_ts_path, bad_ts)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_ts_path])
            self.assertEqual(rc, 1)
            self.assertIn("timestampUtc", stderr_buf.getvalue())

            # Empty deviceProfile
            bad_dev = _sample_baseline()
            bad_dev["provenance"]["deviceProfile"] = "   "
            bad_dev_path = os.path.join(tmp, "bad_dev.json")
            _write_json(bad_dev_path, bad_dev)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_dev_path])
            self.assertEqual(rc, 1)
            self.assertIn("deviceProfile", stderr_buf.getvalue())

            # Placeholder or non-40-hex commitSha
            for bad_sha in ("local", "unknown", "placeholder", "abcdef1234567890", "g" * 40):
                with self.subTest(bad_sha=bad_sha):
                    bad_sha_doc = _sample_baseline()
                    bad_sha_doc["provenance"]["commitSha"] = bad_sha
                    bad_sha_path = os.path.join(tmp, f"bad_sha_{len(bad_sha)}.json")
                    _write_json(bad_sha_path, bad_sha_doc)
                    stderr_buf = io.StringIO()
                    with mock.patch.object(sys, "stderr", stderr_buf):
                        rc = report_pss_soak.main(["--validate-baseline", bad_sha_path])
                    self.assertEqual(rc, 1)
                    self.assertIn("40-character hexadecimal", stderr_buf.getvalue())

    def test_check_refresh_workflow_accepts_committed_and_rejects_drift(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "pss_soak_baseline.json")
        workflow_path = os.path.join(
            os.path.dirname(__file__),
            "..",
            "..",
            ".github",
            "workflows",
            "pss-soak-baseline-refresh.yml",
        )
        stdout_buf = io.StringIO()
        with mock.patch.object(sys, "stdout", stdout_buf):
            rc = report_pss_soak.main([
                "--validate-baseline",
                baseline_path,
                "--check-refresh-workflow",
                workflow_path,
            ])
        self.assertEqual(rc, 0)
        self.assertIn("aligned with", stdout_buf.getvalue())

        with tempfile.TemporaryDirectory() as tmp:
            drifted_doc = _sample_baseline()
            drifted_doc["defaults"]["hardThresholdPct"] = 99.0
            drifted_path = os.path.join(tmp, "drifted.json")
            _write_json(drifted_path, drifted_doc)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_drifted = report_pss_soak.main([
                    "--validate-baseline",
                    drifted_path,
                    "--check-refresh-workflow",
                    workflow_path,
                ])
            self.assertEqual(rc_drifted, 1)
            self.assertIn("drifted from", stderr_buf.getvalue())

    def test_validate_baseline_rejects_soft_above_hard_threshold(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "bad_baseline.json")
            bad_doc = _sample_baseline()
            bad_doc["defaults"]["softThresholdPct"] = 60.0
            bad_doc["defaults"]["hardThresholdPct"] = 50.0
            _write_json(bad_path, bad_doc)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("must be <= hardThresholdPct", stderr_buf.getvalue())

    def test_missing_reports_emits_error_and_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            empty_dir = os.path.join(tmp, "empty")
            os.makedirs(empty_dir, exist_ok=True)
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", empty_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            self.assertIn("::error title=PSS Soak Reports::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("FAILED (no soak JSON reports found)", summary)

    def test_single_schema_ignores_retired_teleport_soak_files_and_rejects_legacy_payload(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            legacy_path = os.path.join(report_dir, "teleport_pss_soak_filament.json")
            _write_json(legacy_path, {"backend": "filament", "passed": True, "plateau": {"passed": True}})

            # Directory discovery only globs canonical multi-teleport-pss-soak-report-*.json files.
            self.assertEqual(report_pss_soak.discover_soak_report_files(report_dir), [])

            # Passing the legacy file explicitly must fail schema validation.
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", legacy_path,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("missing required 'plateauEvaluation' object", stdout_buf.getvalue())

    def test_passing_baseline_writes_summary_without_warnings_or_errors(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report(
                    "gles",
                    peak_total_pss_kb=285_000,
                    peak_native_graphics_pss_kb=182_000,
                ),
            )
            # Legacy secondary schema and unrelated JSON in the same directory must be ignored.
            _write_json(os.path.join(report_dir, "teleport_pss_soak_filament.json"), {"legacy": True})
            _write_json(os.path.join(report_dir, "other-test-output.json"), {"unrelated": True})

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertNotIn("::warning", stdout_buf.getvalue())
            self.assertNotIn("::error", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**Status:** `PASSED`", summary)
            self.assertIn("`filament`", summary)
            self.assertIn("`gles`", summary)
            self.assertNotIn("TeleportPssSoakInstrumentationTest", summary)
            self.assertIn("`peakTotalPssKb`", summary)
            self.assertIn("`uiHiddenTrimCacheResidencyDeltaBytes`", summary)
            self.assertIn("`backgroundTrimCacheResidencyDeltaBytes`", summary)

    def test_soft_regression_emits_warning_annotations_and_exits_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            # Regress peakTotalPssKb (+33% vs 300k) and backgroundTrimCacheResidencyDeltaBytes (-30% vs 2M)
            # — above softThresholdPct (20%) but below hardThresholdPct (50%).
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report(
                    "filament",
                    peak_total_pss_kb=400_000,
                    bg_trim_delta_bytes=1_400_000,
                ),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report(
                    "gles",
                    peak_total_pss_kb=285_000,
                    peak_native_graphics_pss_kb=182_000,
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            out = stdout_buf.getvalue()
            self.assertIn("::warning title=filament%3A%3ApeakTotalPssKb::", out)
            self.assertIn("::warning title=filament%3A%3AbackgroundTrimCacheResidencyDeltaBytes::", out)
            self.assertNotIn("::error", out)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**WARN**", summary)
            self.assertIn("Soft Regression Warnings", summary)

    def test_hard_regression_emits_error_and_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            # Regress peakTotalPssKb (+60% vs 300k) — exceeds hardThresholdPct (50%).
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report(
                    "filament",
                    peak_total_pss_kb=480_000,
                ),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report(
                    "gles",
                    peak_total_pss_kb=285_000,
                    peak_native_graphics_pss_kb=182_000,
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            out = stdout_buf.getvalue()
            self.assertIn("::error title=filament%3A%3ApeakTotalPssKb::", out)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**FAIL**", summary)
            self.assertIn("Blocking Failures", summary)

    def test_ui_hidden_trim_failure_or_omission_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament", ui_hidden_trim_passed=False),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report("gles", include_ui_hidden=False),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            out = stdout_buf.getvalue()
            self.assertIn("TRIM_MEMORY_UI_HIDDEN cache did not drop", out)
            self.assertIn("required trim stage TRIM_MEMORY_UI_HIDDEN is missing from trimEvaluations", out)

    def test_failed_background_or_low_memory_trim_evaluation_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament", bg_trim_passed=False),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report("gles", low_mem_trim_passed=False),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            out = stdout_buf.getvalue()
            self.assertIn("::error title=MultiTeleportPssSoakInstrumentationTest%3A%3Afilament::", out)
            self.assertIn("::error title=MultiTeleportPssSoakInstrumentationTest%3A%3Agles::", out)

    def test_missing_baseline_backend_emits_missing_status_and_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            # Only filament is emitted; gles is declared in baseline but missing from the run.
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            out = stdout_buf.getvalue()
            self.assertIn("::error title=gles::", out)
            self.assertIn("missing from this run", out)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**MISSING**", summary)
            self.assertIn("`gles`", summary)

    def test_missing_baseline_metric_emits_missing_status_and_blocking_failure(self) -> None:
        baseline = _sample_baseline()
        filament_report = report_pss_soak._normalize_memory_soak_report(
            _sample_soak_report("filament"),
            "multi-teleport-pss-soak-report-filament.json",
            "filament",
        )
        gles_report = report_pss_soak._normalize_memory_soak_report(
            _sample_soak_report("gles", peak_total_pss_kb=285_000, peak_native_graphics_pss_kb=182_000),
            "multi-teleport-pss-soak-report-gles.json",
            "gles",
        )
        del filament_report["metrics"]["peakNativeAndGraphicsPssKb"]

        comparison = report_pss_soak.compare_against_baseline(
            {"filament": filament_report, "gles": gles_report},
            baseline,
        )
        missing_rows = [r for r in comparison["rows"] if r["status"] == report_pss_soak.STATUS_MISSING]
        self.assertEqual(len(missing_rows), 1)
        self.assertEqual(missing_rows[0]["key"], "filament::peakNativeAndGraphicsPssKb")
        self.assertIsNone(missing_rows[0]["actual"])
        self.assertTrue(
            any(
                f["kind"] == "missing" and f["key"] == "filament::peakNativeAndGraphicsPssKb"
                for f in comparison["failures"]
            )
        )

    def test_omitted_required_trim_stage_fails_evaluation_and_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            # Omit TRIM_MEMORY_BACKGROUND from filament and onLowMemory from gles.
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament", include_bg_trim=False),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report(
                    "gles",
                    peak_total_pss_kb=285_000,
                    peak_native_graphics_pss_kb=182_000,
                    include_low_mem_trim=False,
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            out = stdout_buf.getvalue()
            self.assertIn("required trim stage TRIM_MEMORY_BACKGROUND is missing", out)
            self.assertIn("required trim stage onLowMemory is missing", out)
            self.assertIn("::error title=filament%3A%3AbackgroundTrimCacheResidencyDeltaBytes::", out)
            self.assertIn("::error title=gles%3A%3AlowMemoryTrimCacheResidencyDeltaBytes::", out)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**MISSING**", summary)

    def test_malformed_report_emits_error_and_exits_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            summary_path = os.path.join(tmp, "summary.md")
            os.makedirs(report_dir, exist_ok=True)
            with open(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                fh.write("{not valid json")

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            self.assertIn("::error title=multi-teleport-pss-soak-report-filament.json::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("JSON Parse Errors", summary)

    def test_write_baseline_refreshes_values_and_records_valid_provenance(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "old_baseline.json")
            out_baseline = os.path.join(tmp, "new_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            # Trigger a hard regression vs old baseline to verify --no-fail-on-regression allows candidate export.
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report(
                    "filament",
                    peak_total_pss_kb=470_000,
                    slope_kb_per_cycle=125.5,
                    ui_hidden_trim_delta_bytes=64_000,
                ),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report("gles"),
            )

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", out_baseline,
                    "--provenance-commit-sha", "abcdef1234567890abcdef1234567890abcdef12",
                    "--provenance-timestamp-utc", "2026-12-21T17:00:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--no-fail-on-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            with open(out_baseline, encoding="utf-8") as fh:
                doc = json.load(fh)
            self.assertEqual(doc["schemaVersion"], 1)
            self.assertEqual(doc["provenance"]["commitSha"], "abcdef1234567890abcdef1234567890abcdef12")
            self.assertEqual(doc["provenance"]["timestampUtc"], "2026-12-21T17:00:00Z")
            self.assertEqual(doc["provenance"]["deviceProfile"], "pixel6Api34Atd")
            self.assertEqual(doc["provenance"]["gpuMode"], "swiftshader_indirect")
            self.assertEqual(doc["defaults"]["hardThresholdPct"], 50.0)
            self.assertEqual(doc["backends"]["filament"]["peakTotalPssKb"], 470000.0)
            self.assertEqual(doc["backends"]["filament"]["slopeKbPerCycle"], 125.5)
            self.assertEqual(doc["backends"]["filament"]["uiHiddenTrimCacheResidencyDeltaBytes"], 64000.0)

            # Written candidate baseline must pass strict schema validation.
            with mock.patch.object(sys, "stdout", io.StringIO()):
                val_rc = report_pss_soak.main(["--validate-baseline", out_baseline])
            self.assertEqual(val_rc, 0)

    def test_upstream_failure_skips_annotations_baseline_write_and_exits_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            empty_dir = os.path.join(tmp, "empty")
            os.makedirs(empty_dir, exist_ok=True)
            baseline_path = os.path.join(tmp, "baseline.json")
            out_baseline = os.path.join(tmp, "candidate_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", empty_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", out_baseline,
                    "--step-outcome", "failure",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertNotIn("::error", stdout_buf.getvalue())
            self.assertNotIn("::warning", stdout_buf.getvalue())
            self.assertFalse(os.path.exists(out_baseline))
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("SKIPPED (upstream instrumentation step outcome: failure)", summary)
            self.assertIn("produced no PSS soak JSON reports", summary)
            self.assertNotIn("Refreshed baseline candidate written to", summary)

    def test_upstream_failure_with_partial_reports_omits_missing_and_skips_write_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            out_baseline = os.path.join(tmp, "candidate_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", out_baseline,
                    "--step-outcome", "FAILURE",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertNotIn("::error", stdout_buf.getvalue())
            self.assertNotIn("::warning", stdout_buf.getvalue())
            self.assertFalse(os.path.exists(out_baseline))
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("SKIPPED (upstream instrumentation step outcome: failure)", summary)
            self.assertIn("Partial PSS soak results collected before failure", summary)
            self.assertIn("`filament`", summary)
            self.assertNotIn("**MISSING**", summary)

    def test_step_outcome_success_still_fails_when_reports_are_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            empty_dir = os.path.join(tmp, "empty")
            os.makedirs(empty_dir, exist_ok=True)
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", empty_dir,
                    "--baseline", baseline_path,
                    "--step-outcome", "success",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            self.assertIn("::error title=PSS Soak Reports::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("FAILED (no soak JSON reports found)", summary)

    def test_per_metric_threshold_overrides_fail_hard_at_20_pct_while_preserving_global_defaults(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            out_baseline = os.path.join(tmp, "refreshed_baseline.json")

            baseline = _sample_baseline()
            baseline["defaults"]["metricThresholds"] = {
                "peakTotalPssKb": {
                    "softThresholdPct": 10.0,
                    "hardThresholdPct": 20.0,
                },
                "peakNativeAndGraphicsPssKb": {
                    "softThresholdPct": 10.0,
                    "hardThresholdPct": 20.0,
                },
            }
            _write_json(baseline_path, baseline)

            # Filament: +25% peakTotalPssKb (300k -> 375k) must FAIL under 20% metric override,
            # while -30% backgroundTrimCacheResidencyDeltaBytes (2M -> 1.4M) only WARNs under global 50% hard default.
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report(
                    "filament",
                    peak_total_pss_kb=375_000,
                    bg_trim_delta_bytes=1_400_000,
                ),
            )
            # GLES: +15% peakNativeAndGraphicsPssKb (180k -> 207k) must WARN under 10% soft / 20% hard override.
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report(
                    "gles",
                    peak_total_pss_kb=285_000,
                    peak_native_graphics_pss_kb=207_000,
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", out_baseline,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            out = stdout_buf.getvalue()
            self.assertIn("::error title=filament%3A%3ApeakTotalPssKb::", out)
            self.assertIn("hard threshold=20.0%", out)
            self.assertIn("::warning title=filament%3A%3AbackgroundTrimCacheResidencyDeltaBytes::", out)
            self.assertIn("::warning title=gles%3A%3ApeakNativeAndGraphicsPssKb::", out)
            self.assertIn("soft threshold=10.0%", out)

            # Refreshed baseline must preserve metricThresholds.
            with open(out_baseline, encoding="utf-8") as fh:
                refreshed = json.load(fh)
            self.assertEqual(
                refreshed["defaults"]["metricThresholds"]["peakTotalPssKb"]["hardThresholdPct"],
                20.0,
            )
            self.assertEqual(
                refreshed["defaults"]["metricThresholds"]["peakNativeAndGraphicsPssKb"]["hardThresholdPct"],
                20.0,
            )

    def test_validate_baseline_rejects_invalid_metric_thresholds(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad_doc = _sample_baseline()
            bad_doc["defaults"]["metricThresholds"] = {
                "peakTotalPssKb": {
                    "softThresholdPct": 25.0,
                    "hardThresholdPct": 20.0,
                },
            }
            bad_path = os.path.join(tmp, "bad_metric_thresholds.json")
            _write_json(bad_path, bad_doc)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("must be <= hardThresholdPct", stderr_buf.getvalue())

            bad_key_doc = _sample_baseline()
            bad_key_doc["defaults"]["metricThresholds"] = {
                "peakTotalPssKb": {
                    "unknownThreshold": 10.0,
                },
            }
            bad_key_path = os.path.join(tmp, "bad_metric_thresholds_key.json")
            _write_json(bad_key_path, bad_key_doc)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_key_path])
            self.assertEqual(rc, 1)
            self.assertIn("unknown keys", stderr_buf.getvalue())

    def test_load_baseline_and_cli_reject_duplicate_json_keys(self) -> None:
        dup_json = """
        {
          "schemaVersion": 1,
          "provenance": {
            "commitSha": "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
            "timestampUtc": "2026-12-21T16:53:07Z",
            "deviceProfile": "pixel6Api34Atd",
            "gpuMode": "swiftshader_indirect"
          },
          "defaults": {
            "softThresholdPct": 20.0,
            "hardThresholdPct": 50.0,
            "minDeltaAbs": {"peakTotalPssKb": 16384.0}
          },
          "backends": {
            "filament": {"peakTotalPssKb": 300000.0},
            "filament": {"peakTotalPssKb": 310000.0}
          }
        }
        """
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "dup_pss_baseline.json")
            with open(bad_path, "w", encoding="utf-8") as fh:
                fh.write(dup_json)
            with self.assertRaises(ValueError) as ctx:
                report_pss_soak.load_baseline(bad_path)
            self.assertIn("Duplicate JSON key", str(ctx.exception))

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("Duplicate JSON key", stderr_buf.getvalue())

    def test_validate_baseline_rejects_non_40_char_commit_sha_and_enforces_run_provenance(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad_sha_doc = _sample_baseline()
            bad_sha_doc["provenance"]["commitSha"] = "not-a-40-char-sha"
            bad_sha_path = os.path.join(tmp, "bad_sha.json")
            _write_json(bad_sha_path, bad_sha_doc)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main(["--validate-baseline", bad_sha_path])
            self.assertEqual(rc, 1)
            self.assertIn("40-character hexadecimal", stderr_buf.getvalue())

            # Missing workflow/runId fails when --require-run-provenance is set.
            no_run_path = os.path.join(tmp, "no_run.json")
            _write_json(no_run_path, _sample_baseline())
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main([
                    "--validate-baseline", no_run_path,
                    "--require-run-provenance",
                ])
            self.assertEqual(rc, 1)
            self.assertIn("'workflow'", stderr_buf.getvalue())

            # Writing baseline with --provenance-workflow and --provenance-run-id passes strict validation.
            report_dir = os.path.join(tmp, "reports")
            out_baseline = os.path.join(tmp, "candidate.json")
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report("gles"),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_write = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", no_run_path,
                    "--write-baseline", out_baseline,
                    "--provenance-commit-sha", "0123456789abcdef0123456789abcdef01234567",
                    "--provenance-timestamp-utc", "2026-12-22T00:00:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--provenance-workflow", "PSS Soak Baseline Refresh",
                    "--provenance-run-id", "1234567890",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_write, 0)
            with open(out_baseline, encoding="utf-8") as fh:
                candidate = json.load(fh)
            self.assertEqual(candidate["provenance"]["workflow"], "PSS Soak Baseline Refresh")
            self.assertEqual(candidate["provenance"]["runId"], "1234567890")

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_val = report_pss_soak.main([
                    "--validate-baseline", out_baseline,
                    "--require-run-provenance",
                ])
            self.assertEqual(rc_val, 0)

            # Invalid runId is rejected even without --require-run-provenance.
            candidate["provenance"]["runId"] = "not-numeric"
            bad_run_path = os.path.join(tmp, "bad_run.json")
            _write_json(bad_run_path, candidate)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_bad = report_pss_soak.main(["--validate-baseline", bad_run_path])
            self.assertEqual(rc_bad, 1)
            self.assertIn("provenance.runId", stderr_buf.getvalue())

    def test_fail_on_new_promotes_unbaselined_metrics_to_blocking_failure(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline = _sample_baseline()
            del baseline["backends"]["gles"]
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, baseline)

            report_dir = os.path.join(tmp, "reports")
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report("gles"),
            )

            # Without --fail-on-new, unbaselined metrics are reported as STATUS_NEW and exit 0.
            summary_no_flag = os.path.join(tmp, "summary_no_flag.md")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_default = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_no_flag,
                ])
            self.assertEqual(rc_default, 0)
            with open(summary_no_flag, encoding="utf-8") as fh:
                self.assertIn("**NEW**", fh.read())

            # With --fail-on-new, unbaselined metrics become STATUS_FAIL and exit 1 (even with --no-fail-on-regression).
            summary_fail_new = os.path.join(tmp, "summary_fail_new.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc_fail_new = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--no-fail-on-regression",
                    "--summary-file", summary_fail_new,
                ])
            self.assertEqual(rc_fail_new, 1)
            self.assertIn("::error", stdout_buf.getvalue())
            self.assertIn("Unbaselined PSS soak metric gles::peakTotalPssKb", stdout_buf.getvalue())
            with open(summary_fail_new, encoding="utf-8") as fh:
                summary_text = fh.read()
            self.assertIn("**FAIL**", summary_text)
            self.assertNotIn("**NEW**", summary_text)

    def test_candidate_baseline_emitted_and_validated_when_soak_evaluation_fails(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "pss-soak-baseline-refresh.yml")
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, _sample_baseline())

            report_dir = os.path.join(tmp, "reports")
            out_baseline = os.path.join(tmp, "pss_soak_baseline_candidate.json")
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            failed_gles = _sample_soak_report("gles", peak_total_pss_kb=539437, plateau_passed=False)
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                failed_gles,
            )

            # Without --step-outcome, the reporter still writes the candidate baseline even though
            # evaluation_failed causes a non-zero exit code.
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_write = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", out_baseline,
                    "--soft-threshold-pct", "20",
                    "--hard-threshold-pct", "50",
                    "--provenance-commit-sha", "0123456789abcdef0123456789abcdef01234567",
                    "--provenance-timestamp-utc", "2026-12-23T05:00:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--provenance-workflow", "PSS Soak Baseline Refresh",
                    "--provenance-run-id", "51253152882",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_write, 1)
            self.assertTrue(os.path.isfile(out_baseline))

            # The emitted candidate passes strict schema, provenance, and workflow-alignment validation.
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_val = report_pss_soak.main([
                    "--validate-baseline", out_baseline,
                    "--require-run-provenance",
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc_val, 0)

            # Passing --step-outcome failure suppresses candidate baseline emission (must not be used in refresh).
            suppressed_out = os.path.join(tmp, "suppressed_candidate.json")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_suppressed = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", suppressed_out,
                    "--step-outcome", "failure",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_suppressed, 0)
            self.assertFalse(os.path.exists(suppressed_out))

    def test_pss_soak_refresh_workflow_runs_candidate_generation_and_validation_on_test_failure(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "pss-soak-baseline-refresh.yml")
        with open(workflow_path, encoding="utf-8") as fh:
            wf_text = fh.read()
        self.assertIn("contents: read", wf_text)
        step_marker = "- name: Generate candidate PSS soak baseline JSON"
        self.assertIn(step_marker, wf_text)
        step_block = wf_text.split(step_marker, 1)[1].split("- name: Upload candidate baseline", 1)[0]
        self.assertIn("if: ${{ !cancelled() && steps.pss-soak-tests.outcome != 'skipped' }}", step_block)
        self.assertNotIn("--step-outcome", step_block)
        self.assertIn("if [ -f build/reports/pss_soak_baseline_candidate.json ]; then", step_block)
        self.assertIn("--validate-baseline build/reports/pss_soak_baseline_candidate.json", step_block)
        self.assertIn('exit "$REPORT_RC"', step_block)

    def test_allow_ceiling_breach_candidate_writes_candidate_with_warnings_while_default_mode_fails(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "pss-soak-baseline-refresh.yml")
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, _sample_baseline())

            report_dir = os.path.join(tmp, "reports")
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            breached_gles = _sample_soak_report("gles", peak_total_pss_kb=539437, plateau_passed=False)
            breached_gles["plateauEvaluation"]["violations"] = [
                "Peak totalPss (539437KB) exceeded ceiling (532666KB)"
            ]
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-gles.json"),
                breached_gles,
            )

            # Default PR mode (without --allow-ceiling-breach-candidate) exits non-zero and emits ::error.
            pr_stdout = io.StringIO()
            pr_summary = os.path.join(tmp, "pr_summary.md")
            with mock.patch.object(sys, "stdout", pr_stdout):
                rc_pr = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", pr_summary,
                ])
            self.assertEqual(rc_pr, 1)
            self.assertIn("::error title=", pr_stdout.getvalue())
            self.assertIn("539437KB", pr_stdout.getvalue())

            # Refresh mode with --allow-ceiling-breach-candidate + --write-baseline writes valid candidate,
            # emits ::warning annotations (no ::error), includes reviewer callout, and exits 0.
            out_baseline = os.path.join(tmp, "pss_soak_baseline_candidate.json")
            refresh_summary = os.path.join(tmp, "refresh_summary.md")
            refresh_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", refresh_stdout):
                rc_refresh = report_pss_soak.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", out_baseline,
                    "--soft-threshold-pct", "20",
                    "--hard-threshold-pct", "50",
                    "--provenance-commit-sha", "0123456789abcdef0123456789abcdef01234567",
                    "--provenance-timestamp-utc", "2026-12-23T05:00:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--provenance-workflow", "PSS Soak Baseline Refresh",
                    "--provenance-run-id", "51253152882",
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                    "--summary-file", refresh_summary,
                ])
            self.assertEqual(rc_refresh, 0)
            self.assertTrue(os.path.isfile(out_baseline))
            annotations = refresh_stdout.getvalue()
            self.assertIn("::warning title=", annotations)
            self.assertIn("539437KB", annotations)
            self.assertNotIn("::error", annotations)
            with open(refresh_summary, encoding="utf-8") as fh:
                summary_md = fh.read()
            self.assertIn("Candidate Baseline Threshold Violations (Review Required)", summary_md)
            self.assertIn("539437KB", summary_md)

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_val = report_pss_soak.main([
                    "--validate-baseline", out_baseline,
                    "--require-run-provenance",
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc_val, 0)

            # Using --allow-ceiling-breach-candidate without --write-baseline is rejected by CLI parser.
            with mock.patch.object(sys, "stderr", io.StringIO()):
                with self.assertRaises(SystemExit) as ctx:
                    report_pss_soak.main([
                        "--results-dir", report_dir,
                        "--baseline", baseline_path,
                        "--allow-ceiling-breach-candidate",
                    ])
            self.assertNotEqual(ctx.exception.code, 0)

            # Fatal parse errors / missing reports still fail even with --allow-ceiling-breach-candidate.
            empty_dir = os.path.join(tmp, "empty_reports")
            os.makedirs(empty_dir, exist_ok=True)
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_empty = report_pss_soak.main([
                    "--results-dir", empty_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", os.path.join(tmp, "should_not_exist.json"),
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                ])
            self.assertEqual(rc_empty, 1)

    def test_require_hardware_soak_accepts_physical_and_rejects_emulator_swgl_or_512x512(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            # 1. Valid physical hardware report passes and writes candidate baseline.
            hw_dir = os.path.join(tmp, "hw")
            hw_report = _sample_soak_report("filament-vulkan")
            hw_report["soakClassification"] = "hardware_soak"
            hw_report["usedSoftwareGlFallback"] = False
            hw_report["viewportWidthPx"] = 1080
            hw_report["viewportHeightPx"] = 2400
            _write_json(os.path.join(hw_dir, "multi-teleport-pss-soak-report-filament-vulkan.json"), hw_report)
            hw_out = os.path.join(tmp, "hw_baseline.json")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_hw = report_pss_soak.main([
                    "--results-dir", hw_dir,
                    "--require-hardware-soak",
                    "--write-baseline", hw_out,
                    "--provenance-commit-sha", "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
                    "--provenance-timestamp-utc", "2026-12-26T00:00:00Z",
                    "--provenance-device-profile", "redfin-api34",
                    "--provenance-gpu-mode", "hardware_vulkan_gles",
                ])
            self.assertEqual(rc_hw, 0)
            self.assertTrue(os.path.isfile(hw_out))

            # 2. Emulator functional report fails under --require-hardware-soak and does NOT write baseline.
            emu_dir = os.path.join(tmp, "emu")
            emu_report = dict(hw_report)
            emu_report["soakClassification"] = "emulator_functional"
            _write_json(os.path.join(emu_dir, "multi-teleport-pss-soak-report-filament.json"), emu_report)
            emu_out = os.path.join(tmp, "emu_baseline.json")
            emu_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", emu_stdout):
                rc_emu = report_pss_soak.main([
                    "--results-dir", emu_dir,
                    "--require-hardware-soak",
                    "--write-baseline", emu_out,
                    "--allow-ceiling-breach-candidate",
                ])
            self.assertEqual(rc_emu, 1)
            self.assertFalse(os.path.exists(emu_out))
            self.assertIn("soakClassification", emu_stdout.getvalue())

            # 3. Software GL fallback report fails under --require-hardware-soak.
            sw_dir = os.path.join(tmp, "sw")
            sw_report = dict(hw_report)
            sw_report["usedSoftwareGlFallback"] = True
            _write_json(os.path.join(sw_dir, "multi-teleport-pss-soak-report-filament.json"), sw_report)
            sw_out = os.path.join(tmp, "sw_baseline.json")
            sw_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", sw_stdout):
                rc_sw = report_pss_soak.main([
                    "--results-dir", sw_dir,
                    "--require-hardware-soak",
                    "--write-baseline", sw_out,
                ])
            self.assertEqual(rc_sw, 1)
            self.assertFalse(os.path.exists(sw_out))
            self.assertIn("usedSoftwareGlFallback", sw_stdout.getvalue())

            # 4. 512x512 shortcut viewport fails under --require-hardware-soak.
            vp_dir = os.path.join(tmp, "vp512")
            vp_report = dict(hw_report)
            vp_report["viewportWidthPx"] = 512
            vp_report["viewportHeightPx"] = 512
            _write_json(os.path.join(vp_dir, "multi-teleport-pss-soak-report-filament.json"), vp_report)
            vp_out = os.path.join(tmp, "vp_baseline.json")
            vp_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", vp_stdout):
                rc_vp = report_pss_soak.main([
                    "--results-dir", vp_dir,
                    "--require-hardware-soak",
                    "--write-baseline", vp_out,
                ])
            self.assertEqual(rc_vp, 1)
            self.assertFalse(os.path.exists(vp_out))
            self.assertIn("512x512", vp_stdout.getvalue())

            # 5. Missing soakClassification and missing usedSoftwareGlFallback both fail.
            missing_dir = os.path.join(tmp, "missing_flags")
            missing_report = dict(hw_report)
            missing_report.pop("soakClassification", None)
            missing_report.pop("usedSoftwareGlFallback", None)
            _write_json(os.path.join(missing_dir, "multi-teleport-pss-soak-report-filament.json"), missing_report)
            missing_out = os.path.join(tmp, "missing_baseline.json")
            missing_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", missing_stdout):
                rc_missing = report_pss_soak.main([
                    "--results-dir", missing_dir,
                    "--require-hardware-soak",
                    "--write-baseline", missing_out,
                ])
            self.assertEqual(rc_missing, 1)
            self.assertFalse(os.path.exists(missing_out))
            self.assertIn("soakClassification", missing_stdout.getvalue())
            self.assertIn("usedSoftwareGlFallback", missing_stdout.getvalue())

    def test_workload_contract_validation_for_reports_and_baselines(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            # 1. Report missing workloadContract fails normalization/pass status.
            missing_dir = os.path.join(tmp, "missing_contract")
            bad_report = _sample_soak_report("filament")
            bad_report.pop("workloadContract", None)
            _write_json(os.path.join(missing_dir, "multi-teleport-pss-soak-report-filament.json"), bad_report)
            reports, parse_errors, _ = report_pss_soak.parse_soak_reports(missing_dir)
            self.assertEqual(parse_errors, [])
            self.assertFalse(reports["filament"]["passed"])
            self.assertTrue(
                any("workloadContract" in reason for reason in reports["filament"]["failureReasons"]),
                reports["filament"]["failureReasons"],
            )

            # 2. Report with wrong tierFingerprint fails.
            wrong_fp_dir = os.path.join(tmp, "wrong_fp")
            wrong_fp_report = _sample_soak_report("filament")
            wrong_fp_report["workloadContract"]["tierFingerprint"] = "0" * 64
            _write_json(os.path.join(wrong_fp_dir, "multi-teleport-pss-soak-report-filament.json"), wrong_fp_report)
            reports_fp, _, _ = report_pss_soak.parse_soak_reports(wrong_fp_dir)
            self.assertFalse(reports_fp["filament"]["passed"])
            self.assertTrue(
                any("tierFingerprint" in reason for reason in reports_fp["filament"]["failureReasons"]),
                reports_fp["filament"]["failureReasons"],
            )

            # 3. Baseline missing workloadContract is rejected.
            no_contract = _sample_baseline()
            no_contract.pop("workloadContract", None)
            with self.assertRaisesRegex(ValueError, "workloadContract"):
                report_pss_soak.validate_baseline_document(no_contract, "no_contract.json")

            # 4. Baseline with mismatched hash and no pendingCalibration is rejected.
            mismatched = _sample_baseline()
            mismatched["workloadContract"]["manifestSha256"] = "0" * 64
            with self.assertRaisesRegex(ValueError, "pendingCalibration"):
                report_pss_soak.validate_baseline_document(mismatched, "mismatched.json")

            # 5. Baseline with mismatched hash + subset tierFingerprints + valid pendingCalibration targeting current manifest is accepted.
            canonical = baseline_common.load_canonical_workload_contract()
            pending_ok = _sample_baseline()
            pending_ok["workloadContract"]["manifestSha256"] = "0" * 64
            pending_ok["workloadContract"]["tierFingerprints"] = {
                "teleport-churn": "1" * 64,
            }
            pending_ok["workloadContract"]["pendingCalibration"] = {
                "reason": "Awaiting recalibration after canonical loopback unification",
                "targetManifestSha256": canonical["manifestSha256"],
                "targetTierFingerprints": {
                    "teleport-churn": canonical["tierFingerprints"]["teleport-churn"],
                    "region-crossing": canonical["tierFingerprints"]["region-crossing"],
                },
            }
            validated = report_pss_soak.validate_baseline_document(pending_ok, "pending_ok.json")
            self.assertIs(validated, pending_ok)

            # 6. Baseline omitting region-crossing without pendingCalibration fails closed.
            missing_region_crossing = _sample_baseline()
            del missing_region_crossing["workloadContract"]["tierFingerprints"]["region-crossing"]
            with self.assertRaisesRegex(ValueError, "missing required tier 'region-crossing'"):
                report_pss_soak.validate_baseline_document(
                    missing_region_crossing, "missing_region_crossing.json"
                )

            # 7. Baseline with stale pendingCalibration target is rejected.
            pending_stale = _sample_baseline()
            pending_stale["workloadContract"]["manifestSha256"] = "0" * 64
            pending_stale["workloadContract"]["pendingCalibration"] = {
                "reason": "Stale target",
                "targetManifestSha256": "2" * 64,
                "targetTierFingerprints": {
                    "teleport-churn": canonical["tierFingerprints"]["teleport-churn"],
                    "region-crossing": canonical["tierFingerprints"]["region-crossing"],
                },
            }
            with self.assertRaisesRegex(ValueError, "is stale"):
                report_pss_soak.validate_baseline_document(pending_stale, "pending_stale.json")

            # 8. Baseline whose hashes already match current manifest must not keep pendingCalibration.
            redundant_pending = _sample_baseline()
            redundant_pending["workloadContract"]["pendingCalibration"] = {
                "reason": "Forgot to remove after refresh",
                "targetManifestSha256": canonical["manifestSha256"],
                "targetTierFingerprints": {
                    "teleport-churn": canonical["tierFingerprints"]["teleport-churn"],
                    "region-crossing": canonical["tierFingerprints"]["region-crossing"],
                },
            }
            with self.assertRaisesRegex(ValueError, "stale 'pendingCalibration'"):
                report_pss_soak.validate_baseline_document(redundant_pending, "redundant_pending.json")

            # 9. build_baseline_document emits both teleport-churn and region-crossing.
            built = report_pss_soak.build_baseline_document(
                {
                    "filament": {
                        "backend": "filament",
                        "metrics": {
                            "peakTotalPssKb": 300_000.0,
                            "peakNativeAndGraphicsPssKb": 200_000.0,
                            "slopeKbPerCycle": 500.0,
                            "medianGrowthKb": 4_000.0,
                            "uiHiddenTrimCacheResidencyDeltaBytes": 100_000.0,
                            "backgroundTrimCacheResidencyDeltaBytes": 2_000_000.0,
                            "lowMemoryTrimCacheResidencyDeltaBytes": 2_500_000.0,
                        },
                    }
                },
                provenance_commit_sha="25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
                provenance_timestamp_utc="2026-12-21T16:53:07Z",
            )
            self.assertEqual(
                set(built["workloadContract"]["tierFingerprints"].keys()),
                {"teleport-churn", "region-crossing"},
            )
            report_pss_soak.validate_baseline_document(built, "built.json")

            # 10. Both committed PSS soak baselines pass validation while pendingCalibration is active.
            for committed_name in ("pss_soak_baseline.json", "pss_soak_baseline_physical.json"):
                committed_path = os.path.join(os.path.dirname(__file__), committed_name)
                loaded = report_pss_soak.load_baseline(committed_path)
                self.assertIsNotNone(loaded)

    def test_region_crossing_soak_report_discovered_and_validated_against_region_crossing_tier(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            crossing_report = _sample_soak_report("filament")
            crossing_report["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
            _write_json(os.path.join(tmp, "region-crossing-pss-soak-report-filament.json"), crossing_report)
            _write_json(os.path.join(tmp, "multi-teleport-pss-soak-report-filament.json"), _sample_soak_report("filament"))

            reports, errors, file_count = report_pss_soak.parse_soak_reports([tmp])
            self.assertEqual(file_count, 2)
            self.assertEqual(errors, [])
            self.assertIn("filament", reports)
            self.assertIn("filament::region-crossing", reports)
            self.assertTrue(reports["filament::region-crossing"]["passed"])
            self.assertEqual(reports["filament::region-crossing"]["workloadTierId"], "region-crossing")

    def test_mixed_tier_directory_compares_and_writes_composite_keys_without_collision(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            teleport_report = _sample_soak_report("filament", peak_total_pss_kb=300_000)
            crossing_report = _sample_soak_report("filament", peak_total_pss_kb=360_000)
            crossing_report["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")

            _write_json(os.path.join(tmp, "multi-teleport-pss-soak-report-filament.json"), teleport_report)
            _write_json(os.path.join(tmp, "region-crossing-pss-soak-report-filament.json"), crossing_report)

            out_baseline = os.path.join(tmp, "pss_candidate.json")
            rc = report_pss_soak.main([
                "--results-dir",
                tmp,
                "--write-baseline",
                out_baseline,
                "--provenance-commit-sha",
                "c" * 40,
                "--provenance-timestamp-utc",
                "2026-12-30T00:00:00Z",
            ])
            self.assertEqual(rc, 0)

            generated = report_pss_soak.load_baseline(out_baseline)
            assert generated is not None
            self.assertEqual(sorted(generated["backends"].keys()), ["filament", "filament::region-crossing"])
            self.assertIn("region-crossing", generated["workloadContract"]["tierFingerprints"])
            self.assertEqual(generated["backends"]["filament"]["peakTotalPssKb"], 300_000.0)
            self.assertEqual(generated["backends"]["filament::region-crossing"]["peakTotalPssKb"], 360_000.0)

            # Re-comparing both tiers against the generated baseline passes with zero regressions.
            reports, parse_errors, _ = report_pss_soak.parse_soak_reports([tmp])
            self.assertEqual(parse_errors, [])
            clean_comp = report_pss_soak.compare_against_baseline(reports, generated)
            self.assertEqual(clean_comp["failures"], [])
            self.assertEqual(clean_comp["warnings"], [])

            # Regressing only region-crossing isolates the hard failure to filament::region-crossing.
            regressed_crossing = _sample_soak_report("filament", peak_total_pss_kb=600_000)
            regressed_crossing["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
            _write_json(os.path.join(tmp, "region-crossing-pss-soak-report-filament.json"), regressed_crossing)
            reg_reports, _, _ = report_pss_soak.parse_soak_reports([tmp])
            reg_comp = report_pss_soak.compare_against_baseline(reg_reports, generated)
            self.assertTrue(
                any(f["key"] == "filament::region-crossing::peakTotalPssKb" for f in reg_comp["failures"]),
                reg_comp["failures"],
            )
            self.assertFalse(
                any(f["key"].startswith("filament::peakTotalPssKb") for f in reg_comp["failures"]),
                reg_comp["failures"],
            )

            # Omitting region-crossing report flags filament::region-crossing as STATUS_MISSING.
            only_teleport = {"filament": reg_reports["filament"]}
            missing_comp = report_pss_soak.compare_against_baseline(only_teleport, generated)
            self.assertTrue(
                any(
                    f["kind"] == "missing" and f["key"] == "filament::region-crossing"
                    for f in missing_comp["failures"]
                ),
                missing_comp["failures"],
            )

    def test_validate_baseline_rejects_blinding_noise_floor_and_respects_metric_thresholds_and_opt_out(self) -> None:
        baseline = _sample_baseline()
        baseline["defaults"]["minDeltaRelCap"] = 0.0  # Uncapped -> raw minDeltaAbs applies
        baseline["defaults"]["minDeltaAbs"]["slopeKbPerCycle"] = 256.0
        baseline["backends"]["filament"]["slopeKbPerCycle"] = 512.0  # 50% >= 20% soft
        with self.assertRaisesRegex(ValueError, "slopeKbPerCycle.*blinding effective noise floor"):
            report_pss_soak.validate_baseline_document(baseline)

        # Tighter defaults.metricThresholds.softThresholdPct catches a cap that is below global soft
        # but at or above the metric-specific soft threshold.
        tight_override = _sample_baseline()
        tight_override["defaults"]["minDeltaRelCap"] = 0.12
        tight_override["defaults"]["metricThresholds"] = {
            "peakNativeAndGraphicsPssKb": {"softThresholdPct": 10.0, "hardThresholdPct": 20.0},
        }
        tight_override["defaults"]["minDeltaAbs"]["peakNativeAndGraphicsPssKb"] = 50_000.0
        tight_override["backends"]["filament"]["peakNativeAndGraphicsPssKb"] = 200_000.0
        with self.assertRaisesRegex(ValueError, "peakNativeAndGraphicsPssKb.*blinding effective noise floor"):
            report_pss_soak.validate_baseline_document(tight_override)

        # Per-metric opt-out via metricThresholds.allowUncappedNoiseFloor allows the entry.
        tight_override["defaults"]["metricThresholds"]["peakNativeAndGraphicsPssKb"]["allowUncappedNoiseFloor"] = True
        report_pss_soak.validate_baseline_document(tight_override)

        # Zero baseline metric does not trigger blinding rejection.
        zero_base = _sample_baseline()
        zero_base["defaults"]["minDeltaRelCap"] = 0.08
        zero_base["backends"]["filament"]["slopeKbPerCycle"] = 0.0
        report_pss_soak.validate_baseline_document(zero_base)

    def test_build_baseline_document_preserves_min_delta_rel_cap(self) -> None:
        existing = _sample_baseline()
        existing["defaults"]["minDeltaRelCap"] = 0.06
        with tempfile.TemporaryDirectory() as tmp:
            _write_json(
                os.path.join(tmp, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            reports, parse_errors, _ = report_pss_soak.parse_soak_reports([tmp])
            self.assertEqual(parse_errors, [])
            built = report_pss_soak.build_baseline_document(
                reports,
                existing_baseline=existing,
                provenance_commit_sha="d" * 40,
                provenance_timestamp_utc="2026-12-30T00:00:00Z",
            )
            self.assertEqual(built["defaults"]["minDeltaRelCap"], 0.06)
            report_pss_soak.validate_baseline_document(built)

    def test_committed_physical_baseline_catches_synthetic_regressions(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "pss_soak_baseline_physical.json")
        baseline = report_pss_soak.load_baseline(baseline_path)
        assert baseline is not None

        fil_base = baseline["backends"]["filament"]
        gles_base = baseline["backends"]["gles"]
        with tempfile.TemporaryDirectory() as tmp:
            # Inject +49% slopeKbPerCycle, +49% medianGrowthKb, and +99% regression on
            # uiHiddenTrimCacheResidencyDeltaBytes (higher_is_better -> 1% of baseline).
            regressed_fil = _sample_soak_report(
                "filament",
                peak_total_pss_kb=fil_base["peakTotalPssKb"],
                peak_native_graphics_pss_kb=fil_base["peakNativeAndGraphicsPssKb"],
                slope_kb_per_cycle=fil_base["slopeKbPerCycle"] * 1.49,
                median_growth_kb=fil_base["medianGrowthKb"] * 1.49,
                ui_hidden_trim_delta_bytes=fil_base["uiHiddenTrimCacheResidencyDeltaBytes"] * 0.01,
                bg_trim_delta_bytes=fil_base["backgroundTrimCacheResidencyDeltaBytes"],
                low_mem_trim_delta_bytes=fil_base["lowMemoryTrimCacheResidencyDeltaBytes"],
            )
            clean_gles = _sample_soak_report(
                "gles",
                peak_total_pss_kb=gles_base["peakTotalPssKb"],
                peak_native_graphics_pss_kb=gles_base["peakNativeAndGraphicsPssKb"],
                slope_kb_per_cycle=gles_base["slopeKbPerCycle"],
                median_growth_kb=gles_base["medianGrowthKb"],
                ui_hidden_trim_delta_bytes=gles_base["uiHiddenTrimCacheResidencyDeltaBytes"],
                bg_trim_delta_bytes=gles_base["backgroundTrimCacheResidencyDeltaBytes"],
                low_mem_trim_delta_bytes=gles_base["lowMemoryTrimCacheResidencyDeltaBytes"],
            )
            _write_json(os.path.join(tmp, "multi-teleport-pss-soak-report-filament.json"), regressed_fil)
            _write_json(os.path.join(tmp, "multi-teleport-pss-soak-report-gles.json"), clean_gles)

            reports, parse_errors, _ = report_pss_soak.parse_soak_reports([tmp])
            self.assertEqual(parse_errors, [])
            comp = report_pss_soak.compare_against_baseline(reports, baseline)
            by_key = {row["key"]: row["status"] for row in comp["rows"]}
            self.assertEqual(by_key["filament::slopeKbPerCycle"], report_pss_soak.STATUS_FAIL)
            self.assertEqual(by_key["filament::medianGrowthKb"], report_pss_soak.STATUS_FAIL)
            self.assertEqual(
                by_key["filament::uiHiddenTrimCacheResidencyDeltaBytes"],
                report_pss_soak.STATUS_FAIL,
            )

    def test_discovers_orchestrator_isolated_multi_teleport_and_region_crossing_reports(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fil_tp_dir = os.path.join(tmp, "debugAndroidTest", "pixel6Api34Atd", "test_filament_tp")
            fil_rc_dir = os.path.join(tmp, "debugAndroidTest", "pixel6Api34Atd", "test_filament_rc")
            gles_tp_dir = os.path.join(tmp, "debugAndroidTest", "pixel6Api34Atd", "test_gles_tp")
            os.makedirs(fil_tp_dir, exist_ok=True)
            os.makedirs(fil_rc_dir, exist_ok=True)
            os.makedirs(gles_tp_dir, exist_ok=True)
            crossing_report = _sample_soak_report("filament")
            crossing_report["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
            _write_json(
                os.path.join(fil_tp_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament"),
            )
            _write_json(
                os.path.join(fil_rc_dir, "region-crossing-pss-soak-report-filament.json"),
                crossing_report,
            )
            _write_json(
                os.path.join(gles_tp_dir, "multi-teleport-pss-soak-report-gles.json"),
                _sample_soak_report("gles"),
            )

            reports, parse_errors, file_count = report_pss_soak.parse_soak_reports([tmp])
            self.assertEqual(parse_errors, [])
            self.assertEqual(file_count, 3)
            self.assertEqual(
                sorted(reports.keys()),
                ["filament", "filament::region-crossing", "gles"],
            )

    def test_validate_distinct_backends_rejects_duplicate_emulator_values_and_accepts_hardware_values(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            emulator_doc = _sample_baseline()
            emulator_path = os.path.join(tmp, "pss_soak_baseline.json")
            _write_json(emulator_path, emulator_doc)

            duplicate_physical_doc = json.loads(json.dumps(emulator_doc))
            duplicate_physical_doc["provenance"]["deviceProfile"] = "panther-api34"
            duplicate_physical_doc["provenance"]["gpuMode"] = "hardware_vulkan_gles"
            duplicate_physical_doc["provenance"]["workflow"] = "Physical Device Lab (Vulkan & OpenGL ES)"
            duplicate_physical_doc["provenance"]["runId"] = "555123456"
            # Also verify int vs float JSON equivalence is detected as duplicate.
            duplicate_physical_doc["backends"]["filament"]["peakTotalPssKb"] = int(
                emulator_doc["backends"]["filament"]["peakTotalPssKb"]
            )
            duplicate_path = os.path.join(tmp, "pss_soak_baseline_physical_dup.json")
            _write_json(duplicate_path, duplicate_physical_doc)

            with self.assertRaisesRegex(ValueError, "duplicates"):
                report_pss_soak.validate_distinct_backends(
                    duplicate_physical_doc,
                    emulator_path,
                    baseline_source=duplicate_path,
                )

            stderr_dup = io.StringIO()
            stdout_dup = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_dup), mock.patch.object(sys, "stdout", stdout_dup):
                rc_dup = report_pss_soak.main([
                    "--validate-baseline", duplicate_path,
                    "--require-run-provenance",
                    "--reject-duplicate-backends-from", emulator_path,
                ])
            self.assertEqual(rc_dup, 1)
            self.assertIn("duplicates", stderr_dup.getvalue())
            self.assertEqual(stdout_dup.getvalue(), "")

            distinct_physical_doc = json.loads(json.dumps(duplicate_physical_doc))
            distinct_physical_doc["backends"]["filament"]["peakTotalPssKb"] = 398120.0
            distinct_path = os.path.join(tmp, "pss_soak_baseline_physical_distinct.json")
            _write_json(distinct_path, distinct_physical_doc)

            stdout_ok = io.StringIO()
            stderr_ok = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_ok), mock.patch.object(sys, "stderr", stderr_ok):
                rc_ok = report_pss_soak.main([
                    "--validate-baseline", distinct_path,
                    "--require-run-provenance",
                    "--reject-duplicate-backends-from", emulator_path,
                ])
            self.assertEqual(rc_ok, 0, stderr_ok.getvalue())
            self.assertIn("OK: validated PSS soak baseline", stdout_ok.getvalue())

    def test_fail_on_new_honors_bounded_pending_calibration_for_region_crossing(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "pss_soak_baseline.json")
        committed_baseline = report_pss_soak.load_baseline(baseline_path)
        assert committed_baseline is not None

        def _make_reports_dir(root_dir: str, *, include_extra_backend: bool = False) -> None:
            for backend in ("filament", "gles"):
                standard_rep = _sample_soak_report(
                    backend,
                    peak_total_pss_kb=440_000,
                    peak_native_graphics_pss_kb=195_000,
                    slope_kb_per_cycle=500.0,
                    median_growth_kb=4_000,
                    ui_hidden_trim_delta_bytes=35_000,
                    bg_trim_delta_bytes=140_000,
                    low_mem_trim_delta_bytes=140_000,
                )
                _write_json(
                    os.path.join(root_dir, f"multi-teleport-pss-soak-report-{backend}.json"),
                    standard_rep,
                )
                rc_rep = _sample_soak_report(
                    backend,
                    peak_total_pss_kb=450_000,
                    peak_native_graphics_pss_kb=200_000,
                    slope_kb_per_cycle=500.0,
                    median_growth_kb=4_000,
                    ui_hidden_trim_delta_bytes=35_000,
                    bg_trim_delta_bytes=140_000,
                    low_mem_trim_delta_bytes=140_000,
                )
                rc_rep["suiteName"] = "RegionCrossingPssSoakInstrumentationTest"
                rc_rep["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
                _write_json(
                    os.path.join(root_dir, f"region-crossing-pss-soak-report-{backend}.json"),
                    rc_rep,
                )
            if include_extra_backend:
                extra_rep = _sample_soak_report("vulkan")
                _write_json(
                    os.path.join(root_dir, "multi-teleport-pss-soak-report-vulkan.json"),
                    extra_rep,
                )

        # 1. Valid synthetic filament + gles standard + region-crossing reports exit 0 with ::warning annotations.
        with tempfile.TemporaryDirectory() as tmp:
            _make_reports_dir(tmp)
            stdout_buf = io.StringIO()
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf), mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_pss_soak.main([
                    "--results-dir", tmp,
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc, 0, stdout_buf.getvalue() + stderr_buf.getvalue())
            self.assertIn("::warning title=filament%3A%3Aregion-crossing", stdout_buf.getvalue())
            self.assertIn("::warning title=gles%3A%3Aregion-crossing", stdout_buf.getvalue())
            self.assertNotIn("::error ", stdout_buf.getvalue())

            reports, parse_errors, _ = report_pss_soak.parse_soak_reports([tmp])
            self.assertEqual(parse_errors, [])

            # 2. Expired expiresAtUtc fails closed with exit status 1 and stale/expired message.
            expired_doc = json.loads(json.dumps(committed_baseline))
            expired_doc["workloadContract"]["pendingCalibration"]["expiresAtUtc"] = "2026-12-25T00:00:00Z"
            expired_path = os.path.join(tmp, "expired_baseline.json")
            _write_json(expired_path, expired_doc)
            exp_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", exp_stdout):
                rc_exp = report_pss_soak.main([
                    "--results-dir", tmp,
                    "--baseline", expired_path,
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_exp, 1)
            self.assertIn("expired", exp_stdout.getvalue())

            # 3. Exceeding max-pending-calibration-age-days fails closed.
            comp_stale = report_pss_soak.compare_against_baseline(
                reports,
                committed_baseline,
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=datetime(2027, 2, 1, 0, 0, 0, tzinfo=timezone.utc),
            )
            self.assertTrue(
                any(f.get("kind") == "unbaselined_stale_pending_calibration" for f in comp_stale["failures"]),
                comp_stale["failures"],
            )

            # 4. Removing pendingCalibration causes unbaselined region-crossing metrics to fail closed.
            canonical_doc = json.loads(json.dumps(committed_baseline))
            canonical_doc["workloadContract"] = baseline_common.build_baseline_workload_contract(
                report_pss_soak.REQUIRED_BASELINE_WORKLOAD_TIERS
            )
            no_pending_path = os.path.join(tmp, "no_pending_baseline.json")
            _write_json(no_pending_path, canonical_doc)
            no_pend_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", no_pend_stdout):
                rc_no_pend = report_pss_soak.main([
                    "--results-dir", tmp,
                    "--baseline", no_pending_path,
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_no_pend, 1)
            self.assertIn("::error title=filament%3A%3Aregion-crossing", no_pend_stdout.getvalue())

            # 5. Unbaselined metric for a calibrated tier (teleport-churn) still fails closed.
            _make_reports_dir(tmp, include_extra_backend=True)
            extra_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", extra_stdout):
                rc_extra = report_pss_soak.main([
                    "--results-dir", tmp,
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_extra, 1)
            self.assertIn("::error title=vulkan%3A%3ApeakTotalPssKb", extra_stdout.getvalue())

            # 6. Hard regressions and missing baseline metrics are never downgraded while pendingCalibration is active.
            regressed_reports = json.loads(json.dumps(reports))
            regressed_reports["filament"]["metrics"]["peakTotalPssKb"] = 999_999.0
            regressed_reports["gles"]["metrics"].pop("medianGrowthKb", None)
            comp_reg = report_pss_soak.compare_against_baseline(
                regressed_reports,
                committed_baseline,
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=datetime(2027, 1, 5, 0, 0, 0, tzinfo=timezone.utc),
            )
            failure_kinds = {f["kind"] for f in comp_reg["failures"]}
            self.assertIn("hard_regression", failure_kinds)
            self.assertIn("missing", failure_kinds)


if __name__ == "__main__":
    unittest.main()
