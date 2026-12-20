#!/usr/bin/env python3
"""Unit tests for tools/ci/report_pss_soak.py."""

import io
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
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
    bg_trim_delta_bytes: int = 2_000_000,
    low_mem_trim_delta_bytes: int = 2_500_000,
    plateau_passed: bool = True,
    bg_trim_passed: bool = True,
    low_mem_trim_passed: bool = True,
) -> dict:
    return {
        "suiteName": "MultiTeleportPssSoakInstrumentationTest",
        "backend": backend,
        "regionCount": 10,
        "budgetCeiling": {
            "maxTotalPssKb": 600_000,
            "maxNativeAndGraphicsPssKb": 450_000,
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
            "violations": [],
        },
        "teleportSamples": [],
        "trimEvaluations": [
            {
                "stageName": "TRIM_MEMORY_UI_HIDDEN",
                "passed": True,
                "cacheResidencyDeltaBytes": 100_000,
                "nativeAndGraphicsPssDeltaKb": 0,
                "totalPssDeltaKb": 0,
                "violations": [],
            },
            {
                "stageName": "TRIM_MEMORY_BACKGROUND",
                "passed": bg_trim_passed,
                "cacheResidencyDeltaBytes": bg_trim_delta_bytes,
                "nativeAndGraphicsPssDeltaKb": 1_000,
                "totalPssDeltaKb": 1_000,
                "violations": [],
            },
            {
                "stageName": "onLowMemory",
                "passed": low_mem_trim_passed,
                "cacheResidencyDeltaBytes": low_mem_trim_delta_bytes,
                "nativeAndGraphicsPssDeltaKb": 4_000,
                "totalPssDeltaKb": 5_000,
                "violations": [],
            },
        ],
    }


def _sample_baseline() -> dict:
    return {
        "schemaVersion": 1,
        "defaults": {
            "softThresholdPct": 20.0,
            "minDeltaAbs": {
                "peakTotalPssKb": 16_384.0,
                "peakNativeAndGraphicsPssKb": 16_384.0,
                "slopeKbPerCycle": 256.0,
                "medianGrowthKb": 2_048.0,
                "backgroundTrimCacheResidencyDeltaBytes": 65_536.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 65_536.0,
            },
        },
        "backends": {
            "filament": {
                "peakTotalPssKb": 300_000.0,
                "peakNativeAndGraphicsPssKb": 200_000.0,
                "slopeKbPerCycle": 500.0,
                "medianGrowthKb": 4_000.0,
                "backgroundTrimCacheResidencyDeltaBytes": 2_000_000.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 2_500_000.0,
            },
            "gles": {
                "peakTotalPssKb": 280_000.0,
                "peakNativeAndGraphicsPssKb": 180_000.0,
                "slopeKbPerCycle": 500.0,
                "medianGrowthKb": 4_000.0,
                "backgroundTrimCacheResidencyDeltaBytes": 2_000_000.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 2_500_000.0,
            },
        },
    }


class ReportPssSoakTest(unittest.TestCase):
    def test_missing_reports_emits_warning_and_exits_zero(self) -> None:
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

            self.assertEqual(rc, 0)
            self.assertIn("::warning title=PSS Soak Reports::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("SKIPPED (no soak JSON reports found)", summary)

    def test_passing_baseline_writes_summary_without_warnings(self) -> None:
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
            # Unrelated JSON in the same directory must be ignored during directory scan.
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
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**Status:** `PASSED`", summary)
            self.assertIn("`filament`", summary)
            self.assertIn("`gles`", summary)
            self.assertIn("`peakTotalPssKb`", summary)
            self.assertIn("`backgroundTrimCacheResidencyDeltaBytes`", summary)

    def test_soft_regression_emits_warning_annotations_and_exits_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, _sample_baseline())
            # Regress peakTotalPssKb (+33% vs 300k) and backgroundTrimCacheResidencyDeltaBytes (-50% vs 2M).
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report(
                    "filament",
                    peak_total_pss_kb=400_000,
                    bg_trim_delta_bytes=1_000_000,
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
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**WARN**", summary)
            self.assertIn("Soft Regression Warnings", summary)

    def test_malformed_report_warns_and_exits_zero(self) -> None:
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

            self.assertEqual(rc, 0)
            self.assertIn("::warning title=multi-teleport-pss-soak-report-filament.json::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("JSON Parse Warnings", summary)

    def test_write_baseline_refreshes_values(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            out_baseline = os.path.join(tmp, "new_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(
                os.path.join(report_dir, "multi-teleport-pss-soak-report-filament.json"),
                _sample_soak_report("filament", peak_total_pss_kb=312_000, slope_kb_per_cycle=125.5),
            )

            rc = report_pss_soak.main([
                "--results-dir", report_dir,
                "--write-baseline", out_baseline,
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc, 0)
            with open(out_baseline, encoding="utf-8") as fh:
                doc = json.load(fh)
            self.assertEqual(doc["schemaVersion"], 1)
            self.assertEqual(doc["backends"]["filament"]["peakTotalPssKb"], 312000.0)
            self.assertEqual(doc["backends"]["filament"]["slopeKbPerCycle"], 125.5)


if __name__ == "__main__":
    unittest.main()
