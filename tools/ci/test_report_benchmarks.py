#!/usr/bin/env python3
"""Unit tests for tools/ci/report_benchmarks.py."""

import io
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import report_benchmarks


def _write_json(path: str, payload: object) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2)


def _suite_envelope(suite: str, cases: list[dict]) -> dict:
    commit = {"sha": "abc123", "ref": "main", "timestampUtc": "2026-12-18T00:00:00Z"}
    return {
        "schemaVersion": 1,
        "suite": suite,
        "commit": commit,
        "cases": [
            {
                "suite": suite,
                "commit": commit,
                **case,
            }
            for case in cases
        ],
    }


class ReportBenchmarksTest(unittest.TestCase):
    def test_parse_benchmark_reports_discovers_envelopes_and_deduplicates(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            core_dir = os.path.join(tmp, "core")
            app_dir = os.path.join(tmp, "app")
            _write_json(
                os.path.join(core_dir, "TextureEvictionBenchmarkTest.json"),
                _suite_envelope(
                    "TextureEvictionBenchmarkTest",
                    [
                        {
                            "metric": "tracker_t2000_at_cap",
                            "unit": "us/upload",
                            "direction": "lower_is_better",
                            "sampleCount": 40,
                            "median": 0.42,
                            "p95": 0.65,
                        }
                    ],
                ),
            )
            _write_json(
                os.path.join(app_dir, "InventorySearchBenchmarkTest.json"),
                _suite_envelope(
                    "InventorySearchBenchmarkTest",
                    [
                        {
                            "metric": "word_query_50k",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 12.5,
                            "p95": 14.0,
                        }
                    ],
                ),
            )

            records, errors, file_count = report_benchmarks.parse_benchmark_reports(
                [core_dir, app_dir, os.path.join(app_dir, "*.json")]
            )
            self.assertEqual(file_count, 2)
            self.assertEqual(errors, [])
            self.assertIn("TextureEvictionBenchmarkTest::tracker_t2000_at_cap", records)
            self.assertIn("InventorySearchBenchmarkTest::word_query_50k", records)
            self.assertEqual(records["InventorySearchBenchmarkTest::word_query_50k"]["median"], 12.5)
            self.assertEqual(records["InventorySearchBenchmarkTest::word_query_50k"]["p95"], 14.0)

    def test_delta_math_for_lower_and_higher_is_better(self) -> None:
        # lower_is_better: 10 -> 15 is +50% regression; 10 -> 5 is -50% (improvement)
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(15.0, 10.0, "lower_is_better"),
            50.0,
        )
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(5.0, 10.0, "lower_is_better"),
            -50.0,
        )
        # higher_is_better: 10 -> 5 (2x slower) is +100% regression; 10 -> 4 (2.5x slower) is +150%;
        # 10 -> 0 or negative is +inf; 10 -> 15 is -50% (improvement)
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(5.0, 10.0, "higher_is_better"),
            100.0,
        )
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(4.0, 10.0, "higher_is_better"),
            150.0,
        )
        self.assertEqual(
            report_benchmarks.compute_regression_pct(0.0, 10.0, "higher_is_better"),
            float("inf"),
        )
        self.assertEqual(
            report_benchmarks.compute_regression_pct(-1.0, 10.0, "higher_is_better"),
            float("inf"),
        )
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(15.0, 10.0, "higher_is_better"),
            -50.0,
        )

    def test_higher_is_better_hard_threshold_triggers_fail(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 150.0, "minDeltaAbs": 0.1},
            "benchmarks": {
                "ThroughputSuite::ops_per_sec": {
                    "suite": "ThroughputSuite",
                    "metric": "ops_per_sec",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 10,
                    "median": 100.0,
                    "p95": 110.0,
                }
            },
        }
        # Drop from 100 -> 35 ops/s => ((100 / 35) - 1) * 100 = +185.7% >= 150% hard threshold
        records_slow = {
            "ThroughputSuite::ops_per_sec": {
                "key": "ThroughputSuite::ops_per_sec",
                "suite": "ThroughputSuite",
                "metric": "ops_per_sec",
                "unit": "ops/s",
                "direction": "higher_is_better",
                "sampleCount": 10,
                "median": 35.0,
                "p95": 40.0,
            }
        }
        comp_slow = report_benchmarks.compare_against_baseline(records_slow, baseline)
        self.assertEqual(comp_slow["rows"][0]["status"], report_benchmarks.STATUS_FAIL)
        self.assertEqual(len(comp_slow["failures"]), 1)

        # Drop to 0.0 ops/s => +inf regression => STATUS_FAIL
        records_zero = {
            "ThroughputSuite::ops_per_sec": {
                **records_slow["ThroughputSuite::ops_per_sec"],
                "median": 0.0,
                "p95": 0.0,
            }
        }
        comp_zero = report_benchmarks.compare_against_baseline(records_zero, baseline)
        self.assertEqual(comp_zero["rows"][0]["status"], report_benchmarks.STATUS_FAIL)
        self.assertEqual(len(comp_zero["failures"]), 1)

    def test_soft_threshold_warns_and_exits_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")

            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                    },
                    "benchmarks": {
                        "InventorySearchBenchmarkTest::word_query_50k": {
                            "suite": "InventorySearchBenchmarkTest",
                            "metric": "word_query_50k",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 10.0,
                            "p95": 11.0,
                        }
                    },
                },
            )
            # +40% regression -> exceeds 25% soft, below 100% hard
            _write_json(
                os.path.join(report_dir, "InventorySearchBenchmarkTest.json"),
                _suite_envelope(
                    "InventorySearchBenchmarkTest",
                    [
                        {
                            "metric": "word_query_50k",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 14.0,
                            "p95": 15.0,
                        }
                    ],
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertIn("::warning title=InventorySearchBenchmarkTest%3A%3Aword_query_50k::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**WARN**", summary)
            self.assertIn("Soft Threshold Warnings", summary)

    def test_hard_threshold_fails_with_nonzero_exit_code(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")

            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                    },
                    "benchmarks": {
                        "InventorySearchBenchmarkTest::word_query_50k": {
                            "suite": "InventorySearchBenchmarkTest",
                            "metric": "word_query_50k",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 10.0,
                            "p95": 11.0,
                        }
                    },
                },
            )
            # +150% regression -> exceeds 100% hard threshold
            _write_json(
                os.path.join(report_dir, "InventorySearchBenchmarkTest.json"),
                _suite_envelope(
                    "InventorySearchBenchmarkTest",
                    [
                        {
                            "metric": "word_query_50k",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 25.0,
                            "p95": 28.0,
                        }
                    ],
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            self.assertIn("::error title=InventorySearchBenchmarkTest%3A%3Aword_query_50k::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**FAIL**", summary)
            self.assertIn("Hard Regressions & Missing Benchmarks", summary)

    def test_missing_baseline_case_fails_with_nonzero_exit_code(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")

            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {"softThresholdPct": 25.0, "hardThresholdPct": 100.0, "minDeltaAbs": 0.05},
                    "benchmarks": {
                        "SuiteA::metric_present": {
                            "suite": "SuiteA",
                            "metric": "metric_present",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 5.0,
                            "p95": 6.0,
                        },
                        "SuiteB::metric_missing": {
                            "suite": "SuiteB",
                            "metric": "metric_missing",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 8.0,
                            "p95": 9.0,
                        },
                    },
                },
            )
            _write_json(
                os.path.join(report_dir, "SuiteA.json"),
                _suite_envelope(
                    "SuiteA",
                    [
                        {
                            "metric": "metric_present",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 5.1,
                            "p95": 6.0,
                        }
                    ],
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            self.assertIn("::error title=SuiteB%3A%3Ametric_missing::", stdout_buf.getvalue())
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("**MISSING**", summary)

    def test_noise_floor_prevents_false_positive_on_sub_threshold_absolute_delta(self) -> None:
        records = {
            "FastSuite::tiny_op": {
                "key": "FastSuite::tiny_op",
                "suite": "FastSuite",
                "metric": "tiny_op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 10,
                "median": 0.03,
                "p95": 0.04,
            }
        }
        baseline = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 25.0, "hardThresholdPct": 100.0, "minDeltaAbs": 0.05},
            "benchmarks": {
                "FastSuite::tiny_op": {
                    "suite": "FastSuite",
                    "metric": "tiny_op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 10,
                    "median": 0.01,
                    "p95": 0.02,
                }
            },
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline)
        self.assertEqual(comp["warnings"], [])
        self.assertEqual(comp["failures"], [])
        self.assertEqual(comp["rows"][0]["status"], report_benchmarks.STATUS_OK)

    def test_write_baseline_preserves_metric_threshold_overrides(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            old_baseline = os.path.join(tmp, "old_baseline.json")
            new_baseline = os.path.join(tmp, "new_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")

            _write_json(
                old_baseline,
                {
                    "schemaVersion": 1,
                    "defaults": {"softThresholdPct": 30.0, "hardThresholdPct": 120.0, "minDeltaAbs": 0.1},
                    "benchmarks": {
                        "SuiteA::metric_a": {
                            "suite": "SuiteA",
                            "metric": "metric_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 10.0,
                            "p95": 11.0,
                            "hardThresholdPct": 200.0,
                        }
                    },
                },
            )
            _write_json(
                os.path.join(report_dir, "SuiteA.json"),
                _suite_envelope(
                    "SuiteA",
                    [
                        {
                            "metric": "metric_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 12.345,
                            "p95": 14.0,
                        }
                    ],
                ),
            )

            rc = report_benchmarks.main([
                "--results-dir", report_dir,
                "--baseline", old_baseline,
                "--write-baseline", new_baseline,
                "--no-fail-on-regression",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc, 0)
            with open(new_baseline, encoding="utf-8") as fh:
                refreshed = json.load(fh)
            self.assertEqual(refreshed["defaults"]["softThresholdPct"], 30.0)
            self.assertEqual(refreshed["benchmarks"]["SuiteA::metric_a"]["median"], 12.345)
            self.assertEqual(refreshed["benchmarks"]["SuiteA::metric_a"]["hardThresholdPct"], 200.0)

    def test_malformed_json_fails_with_nonzero_exit_code(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            summary_path = os.path.join(tmp, "summary.md")
            os.makedirs(report_dir)
            with open(os.path.join(report_dir, "broken.json"), "w", encoding="utf-8") as fh:
                fh.write("{not-valid-json")

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 1)
            self.assertIn("::error title=broken.json::Failed to parse benchmark JSON:", stdout_buf.getvalue())


if __name__ == "__main__":
    unittest.main()
