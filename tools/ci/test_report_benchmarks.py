#!/usr/bin/env python3
"""Unit tests for tools/ci/report_benchmarks.py."""

import contextlib
import io
import json
import os
import re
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
        # higher_is_better: 10 -> 5 is +50% regression; 10 -> 15 is -50% (improvement)
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(5.0, 10.0, "higher_is_better"),
            50.0,
        )
        self.assertAlmostEqual(
            report_benchmarks.compute_regression_pct(15.0, 10.0, "higher_is_better"),
            -50.0,
        )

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
                "sampleCount": 15,
                "median": 0.018,
                "p95": 0.035,
            }
        }
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "refs/heads/main"},
            "defaults": {"softThresholdPct": 25.0, "hardThresholdPct": 100.0, "minDeltaAbs": 0.05},
            "benchmarks": {
                "FastSuite::tiny_op": {
                    "suite": "FastSuite",
                    "metric": "tiny_op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 0.01,
                    "p95": 0.02,
                    "minDeltaAbs": 0.05,
                    "allowUncappedNoiseFloor": True,
                }
            },
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline)
        self.assertEqual(comp["warnings"], [])
        self.assertEqual(comp["failures"], [])
        self.assertEqual(comp["rows"][0]["status"], report_benchmarks.STATUS_OK)

    def test_unit_aware_noise_floor_catches_sub_millisecond_regression(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "refs/heads/main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 100.0,
                "minDeltaAbs": 0.1,
                "minDeltaRelCap": 0.15,
                "minDeltaAbsByUnit": {"ms": 0.05, "us/upload": 0.05},
            },
            "benchmarks": {
                "BeaconClassifierBenchmarkTest::cached_steady_3000_objs": {
                    "suite": "BeaconClassifierBenchmarkTest",
                    "metric": "cached_steady_3000_objs",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 60,
                    "median": 0.005424,
                    "p95": 0.006587,
                }
            },
        }
        # +50% soft regression (0.005424 -> 0.008136) would previously be blinded by flat 0.1
        soft_records = {
            "BeaconClassifierBenchmarkTest::cached_steady_3000_objs": {
                "key": "BeaconClassifierBenchmarkTest::cached_steady_3000_objs",
                "suite": "BeaconClassifierBenchmarkTest",
                "metric": "cached_steady_3000_objs",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 60,
                "median": 0.008136,
                "p95": 0.007000,
            }
        }
        soft_comp = report_benchmarks.compare_against_baseline(soft_records, baseline)
        self.assertEqual(len(soft_comp["warnings"]), 1)
        self.assertEqual(soft_comp["warnings"][0]["kind"], "soft_regression")
        self.assertEqual(soft_comp["failures"], [])
        self.assertEqual(soft_comp["rows"][0]["status"], report_benchmarks.STATUS_WARN)

        # +120% hard regression (0.005424 -> 0.011933) must fail
        hard_records = {
            "BeaconClassifierBenchmarkTest::cached_steady_3000_objs": {
                "key": "BeaconClassifierBenchmarkTest::cached_steady_3000_objs",
                "suite": "BeaconClassifierBenchmarkTest",
                "metric": "cached_steady_3000_objs",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 60,
                "median": 0.011933,
                "p95": 0.007000,
            }
        }
        hard_comp = report_benchmarks.compare_against_baseline(hard_records, baseline)
        self.assertEqual(len(hard_comp["failures"]), 1)
        self.assertEqual(hard_comp["failures"][0]["kind"], "regression")
        self.assertEqual(hard_comp["rows"][0]["status"], report_benchmarks.STATUS_FAIL)

    def test_p95_soft_and_hard_regressions_detected_when_median_flat(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "refs/heads/main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 100.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 150.0,
            },
            "benchmarks": {
                "SuiteP95::latency": {
                    "suite": "SuiteP95",
                    "metric": "latency",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 10.0,
                    "p95": 12.0,
                }
            },
        }
        # Median flat at 10.0, p95 jumps +75% (12 -> 21) -> WARN
        soft_records = {
            "SuiteP95::latency": {
                "key": "SuiteP95::latency",
                "suite": "SuiteP95",
                "metric": "latency",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 20,
                "median": 10.0,
                "p95": 21.0,
            }
        }
        soft_comp = report_benchmarks.compare_against_baseline(soft_records, baseline)
        self.assertEqual(len(soft_comp["warnings"]), 1)
        self.assertEqual(soft_comp["warnings"][0]["kind"], "p95_soft_regression")
        self.assertEqual(soft_comp["failures"], [])
        self.assertEqual(soft_comp["rows"][0]["status"], report_benchmarks.STATUS_WARN)
        self.assertAlmostEqual(soft_comp["rows"][0]["p95DeltaPct"], 75.0)

        md = report_benchmarks.render_markdown(soft_comp, [], 1)
        self.assertIn("| Baseline p95 | p95 | p95 Delta |", md)
        self.assertIn("+75.0%", md)

        # Median flat at 10.0, p95 jumps +200% (12 -> 36) -> FAIL
        hard_records = {
            "SuiteP95::latency": {
                "key": "SuiteP95::latency",
                "suite": "SuiteP95",
                "metric": "latency",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 20,
                "median": 10.0,
                "p95": 36.0,
            }
        }
        hard_comp = report_benchmarks.compare_against_baseline(hard_records, baseline)
        self.assertEqual(len(hard_comp["failures"]), 1)
        self.assertEqual(hard_comp["failures"][0]["kind"], "p95_regression")
        self.assertEqual(hard_comp["rows"][0]["status"], report_benchmarks.STATUS_FAIL)

    def test_min_samples_enforced_for_single_sample_metrics(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "refs/heads/main"},
            "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 100.0, "minSamples": 5},
            "benchmarks": {
                "SuiteSingle::op": {
                    "suite": "SuiteSingle",
                    "metric": "op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 10.0,
                    "p95": 11.0,
                }
            },
        }
        records = {
            "SuiteSingle::op": {
                "key": "SuiteSingle::op",
                "suite": "SuiteSingle",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 1,
                "median": 10.0,
                "p95": 10.0,
            },
            "SuiteSingle::brand_new_single": {
                "key": "SuiteSingle::brand_new_single",
                "suite": "SuiteSingle",
                "metric": "brand_new_single",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 1,
                "median": 5.0,
                "p95": 5.0,
            },
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline)
        self.assertEqual(comp["failures"], [])
        kinds = [w["kind"] for w in comp["warnings"]]
        self.assertEqual(kinds, ["insufficient_samples", "insufficient_samples"])
        for row in comp["rows"]:
            self.assertEqual(row["status"], report_benchmarks.STATUS_WARN)

    def test_min_samples_per_metric_override_exempts_derived_ratio(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "refs/heads/main"},
            "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 100.0, "minSamples": 5},
            "benchmarks": {
                "SuiteDerived::aggregate_ratio": {
                    "suite": "SuiteDerived",
                    "metric": "aggregate_ratio",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "sampleCount": 1,
                    "median": 2.5,
                    "p95": 2.5,
                    "minSamples": 1,
                }
            },
        }
        records = {
            "SuiteDerived::aggregate_ratio": {
                "key": "SuiteDerived::aggregate_ratio",
                "suite": "SuiteDerived",
                "metric": "aggregate_ratio",
                "unit": "ratio",
                "direction": "higher_is_better",
                "sampleCount": 1,
                "median": 2.5,
                "p95": 2.5,
            }
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline)
        self.assertEqual(comp["warnings"], [])
        self.assertEqual(comp["failures"], [])
        self.assertEqual(comp["rows"][0]["status"], report_benchmarks.STATUS_OK)

    def test_local_baseline_flagged_in_ci_only(self) -> None:
        local_baseline = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 100.0},
            "commit": {"sha": "local", "ref": "local", "timestampUtc": "2026-12-18T00:00:00Z"},
            "benchmarks": {
                "SuiteA::op": {
                    "suite": "SuiteA",
                    "metric": "op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 10.0,
                    "p95": 12.0,
                }
            },
        }
        records = {
            "SuiteA::op": {
                "key": "SuiteA::op",
                "suite": "SuiteA",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 15,
                "median": 10.0,
                "p95": 12.0,
            }
        }
        comp_ci = report_benchmarks.compare_against_baseline(records, local_baseline, in_ci=True)
        self.assertEqual(len(comp_ci["warnings"]), 1)
        self.assertEqual(comp_ci["warnings"][0]["kind"], "local_baseline")

        comp_non_ci = report_benchmarks.compare_against_baseline(records, local_baseline, in_ci=False)
        self.assertEqual(comp_non_ci["warnings"], [])

        ci_baseline = dict(local_baseline)
        ci_baseline["commit"] = {"sha": "3615254454fe22b7a3b193f0d48f8287deaa2d94", "ref": "main", "timestampUtc": "2026-12-19T00:00:00Z"}
        comp_real_ci = report_benchmarks.compare_against_baseline(records, ci_baseline, in_ci=True)
        self.assertEqual(comp_real_ci["warnings"], [])

    def test_non_sha_placeholder_commit_warned_in_ci(self) -> None:
        records = {
            "SuiteA::op": {
                "key": "SuiteA::op",
                "suite": "SuiteA",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 15,
                "median": 10.0,
                "p95": 12.0,
            }
        }
        for bad_sha in ("baseline-calibrated", "unknown", "", "36152544", "z" * 40):
            baseline = {
                "schemaVersion": 1,
                "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 100.0},
                "commit": {"sha": bad_sha, "ref": "main", "timestampUtc": "2026-12-19T00:00:00Z"},
                "benchmarks": {
                    "SuiteA::op": {
                        "suite": "SuiteA",
                        "metric": "op",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 15,
                        "median": 10.0,
                        "p95": 12.0,
                    }
                },
            }
            comp_ci = report_benchmarks.compare_against_baseline(records, baseline, in_ci=True)
            self.assertEqual(len(comp_ci["warnings"]), 1, f"Expected warning for sha={bad_sha!r}")
            self.assertEqual(comp_ci["warnings"][0]["kind"], "invalid_baseline_commit")
            self.assertIn("40-character hexadecimal", comp_ci["warnings"][0]["message"])

            comp_non_ci = report_benchmarks.compare_against_baseline(records, baseline, in_ci=False)
            self.assertEqual(comp_non_ci["warnings"], [])

    def test_parse_benchmark_reports_aggregates_multiple_opensim_workload_samples(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            for idx, (login_ms, tex_ms) in enumerate(((1400, 900), (1420, 1000), (1500, 1300)), start=1):
                _write_json(
                    os.path.join(tmp, f"sample-{idx}", "sparse-baseline.json"),
                    {
                        "profile": "sparse-baseline",
                        "loginDurationMs": login_ms,
                        "streamSettleDurationMs": 1000,
                        "primGeometryBuildMs": 20,
                        "textureDecodeTotalMs": tex_ms,
                        "meshDecodeTotalMs": 1,
                        "sculptDecodeTotalMs": 0,
                        "teleportAvgDurationMs": 0,
                        "heapDeltaMb": 25.0,
                    },
                )
            records, parse_errors, file_count = report_benchmarks.parse_benchmark_reports([tmp])
            self.assertEqual(parse_errors, [])
            self.assertEqual(file_count, 3)
            login_rec = records["sparse-baseline::loginDurationMs"]
            self.assertEqual(login_rec["sampleCount"], 3)
            self.assertAlmostEqual(login_rec["median"], 1420.0, places=4)
            self.assertAlmostEqual(login_rec["min"], 1400.0, places=4)
            self.assertAlmostEqual(login_rec["max"], 1500.0, places=4)
            self.assertGreater(login_rec["p95"], 1420.0)
            self.assertLessEqual(login_rec["p95"], 1500.0)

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
                            "sampleCount": 15,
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
                            "sampleCount": 15,
                            "median": 12.345,
                            "p95": 14.0,
                        }
                    ],
                ),
            )

            stdout_buf, stderr_buf = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", old_baseline,
                    "--write-baseline", new_baseline,
                    "--no-fail-on-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            self.assertEqual(stderr_buf.getvalue(), "")
            self.assertNotIn("::error", stdout_buf.getvalue())
            if report_benchmarks._is_ci_environment():
                self.assertIn("::warning title=benchmark_baseline::", stdout_buf.getvalue())
            else:
                self.assertEqual(stdout_buf.getvalue(), "")
            with open(new_baseline, encoding="utf-8") as fh:
                refreshed = json.load(fh)
            self.assertEqual(refreshed["defaults"]["softThresholdPct"], 30.0)
            self.assertEqual(refreshed["defaults"]["p95SoftThresholdPct"], report_benchmarks.DEFAULT_P95_SOFT_THRESHOLD_PCT)
            self.assertEqual(refreshed["defaults"]["p95HardThresholdPct"], report_benchmarks.DEFAULT_P95_HARD_THRESHOLD_PCT)
            self.assertEqual(refreshed["defaults"]["minSamples"], report_benchmarks.DEFAULT_MIN_SAMPLES)
            self.assertIn("ms", refreshed["defaults"]["minDeltaAbsByUnit"])
            self.assertEqual(refreshed["benchmarks"]["SuiteA::metric_a"]["median"], 12.345)
            self.assertEqual(refreshed["benchmarks"]["SuiteA::metric_a"]["hardThresholdPct"], 200.0)

    def test_write_baseline_preserves_custom_unit_floors_and_p95_settings(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            old_baseline = os.path.join(tmp, "old_baseline.json")
            new_baseline = os.path.join(tmp, "new_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")

            _write_json(
                old_baseline,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 80.0,
                        "p95SoftThresholdPct": 40.0,
                        "p95HardThresholdPct": 120.0,
                        "minDeltaAbs": 0.02,
                        "minDeltaRelCap": 0.10,
                        "minDeltaAbsByUnit": {"ms": 0.02, "us/pass": 1.5, "ratio": 0.03},
                        "minSamples": 7,
                    },
                    "benchmarks": {
                        "SuiteA::metric_a": {
                            "suite": "SuiteA",
                            "metric": "metric_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 9,
                            "median": 10.0,
                            "p95": 11.0,
                            "p95SoftThresholdPct": 60.0,
                            "p95HardThresholdPct": 180.0,
                            "minSamples": 9,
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
                            "median": 11.25,
                            "p95": 13.5,
                        }
                    ],
                ),
            )

            stdout_buf, stderr_buf = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", old_baseline,
                    "--write-baseline", new_baseline,
                    "--no-fail-on-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            self.assertEqual(stderr_buf.getvalue(), "")
            self.assertNotIn("::error", stdout_buf.getvalue())
            if report_benchmarks._is_ci_environment():
                self.assertIn("::warning title=benchmark_baseline::", stdout_buf.getvalue())
            else:
                self.assertEqual(stdout_buf.getvalue(), "")
            with open(new_baseline, encoding="utf-8") as fh:
                refreshed = json.load(fh)
            self.assertEqual(refreshed["defaults"]["p95SoftThresholdPct"], 40.0)
            self.assertEqual(refreshed["defaults"]["p95HardThresholdPct"], 120.0)
            self.assertEqual(refreshed["defaults"]["minDeltaRelCap"], 0.10)
            self.assertEqual(refreshed["defaults"]["minSamples"], 7)
            self.assertEqual(refreshed["defaults"]["minDeltaAbsByUnit"]["ms"], 0.02)
            self.assertEqual(refreshed["defaults"]["minDeltaAbsByUnit"]["us/pass"], 1.5)
            self.assertEqual(refreshed["defaults"]["minDeltaAbsByUnit"]["ratio"], 0.03)
            metric_entry = refreshed["benchmarks"]["SuiteA::metric_a"]
            self.assertEqual(metric_entry["p95SoftThresholdPct"], 60.0)
            self.assertEqual(metric_entry["p95HardThresholdPct"], 180.0)
            self.assertEqual(metric_entry["minSamples"], 9)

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

    def test_committed_benchmark_baseline_passes_strict_validation(self) -> None:
        committed_baseline = os.path.join(os.path.dirname(__file__), "benchmark_baseline.json")
        self.assertTrue(os.path.isfile(committed_baseline))
        doc = report_benchmarks.load_baseline(committed_baseline)
        self.assertIsNotNone(doc)
        assert doc is not None
        self.assertEqual(doc["schemaVersion"], report_benchmarks.SCHEMA_VERSION)
        self.assertGreater(len(doc["benchmarks"]), 0)

        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()
        with mock.patch.object(sys, "stdout", stdout_buf), mock.patch.object(sys, "stderr", stderr_buf):
            rc = report_benchmarks.main(["--validate-baseline", committed_baseline])
        self.assertEqual(rc, 0, stderr_buf.getvalue())
        self.assertIn("OK: validated", stdout_buf.getvalue())

    def test_validate_baseline_document_rejects_malformed_schemas(self) -> None:
        valid_entry = {
            "suite": "SuiteA",
            "metric": "metric_a",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 10,
            "median": 5.0,
            "p95": 6.5,
        }

        def make_doc(**overrides: object) -> dict:
            doc = {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 150.0,
                    "minDeltaAbs": 0.1,
                },
                "benchmarks": {
                    "SuiteA::metric_a": dict(valid_entry),
                },
            }
            doc.update(overrides)
            return doc

        invalid_cases: list[tuple[str, object, str]] = [
            ("non_dict_root", [], "must be a JSON object"),
            ("bad_schema_version", make_doc(schemaVersion=2), "unsupported schemaVersion"),
            ("bool_schema_version", make_doc(schemaVersion=True), "unsupported schemaVersion"),
            ("missing_defaults", make_doc(defaults=None), "'defaults' JSON object"),
            (
                "negative_soft_threshold",
                make_doc(defaults={"softThresholdPct": -1.0, "hardThresholdPct": 100.0, "minDeltaAbs": 0.1}),
                "must be non-negative",
            ),
            (
                "soft_greater_than_hard",
                make_doc(defaults={"softThresholdPct": 120.0, "hardThresholdPct": 100.0, "minDeltaAbs": 0.1}),
                "must be <=",
            ),
            (
                "non_finite_min_delta",
                make_doc(defaults={"softThresholdPct": 25.0, "hardThresholdPct": 100.0, "minDeltaAbs": float("nan")}),
                "must be a finite number",
            ),
            ("empty_benchmarks", make_doc(benchmarks={}), "non-empty 'benchmarks' mapping"),
            (
                "mismatched_key",
                make_doc(benchmarks={"SuiteA::wrong_key": dict(valid_entry)}),
                "does not match suite::metric",
            ),
            (
                "missing_unit",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "unit": ""}}),
                "non-empty string 'unit'",
            ),
            (
                "invalid_direction",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "direction": "sideways"}}),
                "invalid direction",
            ),
            (
                "non_positive_sample_count",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "sampleCount": 0}}),
                "invalid sampleCount",
            ),
            (
                "bool_sample_count",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "sampleCount": True}}),
                "invalid sampleCount",
            ),
            (
                "non_finite_median",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "median": float("inf")}}),
                "median must be a finite number",
            ),
            (
                "non_finite_p95",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "p95": float("nan")}}),
                "p95 must be a finite number",
            ),
            (
                "negative_override",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "minDeltaAbs": -0.5}}),
                "must be non-negative",
            ),
            (
                "override_soft_gt_default_hard",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "softThresholdPct": 200.0}}),
                "must be <=",
            ),
            (
                "override_hard_lt_default_soft",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "hardThresholdPct": 10.0}}),
                "must be <=",
            ),
            (
                "p95_soft_gt_p95_hard",
                make_doc(
                    defaults={
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                        "p95SoftThresholdPct": 200.0,
                        "p95HardThresholdPct": 150.0,
                    }
                ),
                "p95SoftThresholdPct",
            ),
            (
                "negative_min_delta_rel_cap",
                make_doc(
                    defaults={
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                        "minDeltaRelCap": -0.1,
                    }
                ),
                "minDeltaRelCap",
            ),
            (
                "invalid_unit_floors_type",
                make_doc(
                    defaults={
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                        "minDeltaAbsByUnit": ["ms"],
                    }
                ),
                "minDeltaAbsByUnit must be a JSON object",
            ),
            (
                "negative_unit_floor_value",
                make_doc(
                    defaults={
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                        "minDeltaAbsByUnit": {"ms": -0.01},
                    }
                ),
                "must be non-negative",
            ),
            (
                "invalid_default_min_samples",
                make_doc(
                    defaults={
                        "softThresholdPct": 25.0,
                        "hardThresholdPct": 100.0,
                        "minDeltaAbs": 0.05,
                        "minSamples": 0,
                    }
                ),
                "defaults.minSamples",
            ),
            (
                "override_p95_soft_gt_hard",
                make_doc(
                    benchmarks={
                        "SuiteA::metric_a": {
                            **valid_entry,
                            "p95SoftThresholdPct": 250.0,
                            "p95HardThresholdPct": 150.0,
                        }
                    }
                ),
                "p95SoftThresholdPct",
            ),
            (
                "override_invalid_min_samples",
                make_doc(benchmarks={"SuiteA::metric_a": {**valid_entry, "minSamples": False}}),
                "invalid minSamples",
            ),
        ]

        for label, payload, expected_err in invalid_cases:
            with self.subTest(case=label):
                with self.assertRaises(ValueError) as ctx:
                    report_benchmarks.validate_baseline_document(payload, source=f"{label}.json")
                self.assertIn(expected_err, str(ctx.exception))

    def test_validate_baseline_cli_fails_nonzero_on_invalid_or_missing_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "bad_baseline.json")
            _write_json(
                bad_path,
                {
                    "schemaVersion": 99,
                    "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 150.0, "minDeltaAbs": 0.1},
                    "benchmarks": {},
                },
            )

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("unsupported schemaVersion", stderr_buf.getvalue())

            missing_path = os.path.join(tmp, "does_not_exist.json")
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", missing_path])
            self.assertEqual(rc, 1)
            self.assertIn("Baseline file not found", stderr_buf.getvalue())

    def test_parse_androidx_macrobenchmark_benchmark_data_json(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_path = os.path.join(tmp, "app.linkpoint.macrobenchmark-benchmarkData.json")
            _write_json(
                report_path,
                {
                    "context": {"cpuCoreCount": 4},
                    "benchmarks": [
                        {
                            "name": "startupCold",
                            "params": {},
                            "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                            "repeatIterations": 3,
                            "metrics": {
                                "timeToInitialDisplayMs": {
                                    "minimum": 980.0,
                                    "maximum": 1150.0,
                                    "median": 1050.0,
                                    "runs": [980.0, 1050.0, 1150.0],
                                },
                                "timeToFullDisplayMs": {
                                    "minimum": 1320.0,
                                    "maximum": 1500.0,
                                    "median": 1410.0,
                                    "runs": [1320.0, 1410.0, 1500.0],
                                },
                            },
                            "sampledMetrics": {},
                        },
                        {
                            "name": "viewportFilamentLocalFrameTiming",
                            "params": {},
                            "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                            "repeatIterations": 3,
                            "metrics": {},
                            "sampledMetrics": {
                                "frameDurationCpuMs": {
                                    "P50": 38.5,
                                    "P90": 62.0,
                                    "P95": 82.0,
                                    "P99": 124.0,
                                    "runs": [[32.0, 38.5, 82.0], [35.0, 41.0, 124.0]],
                                },
                                "frameOverrunMs": {
                                    "P50": 22.0,
                                    "P90": 46.0,
                                    "P95": 66.0,
                                    "P99": 108.0,
                                    "runs": [[16.0, 22.0, 66.0], [19.0, 25.0, 108.0]],
                                },
                            },
                        },
                    ],
                },
            )

            records, errors, file_count = report_benchmarks.parse_benchmark_reports([tmp])
            self.assertEqual(file_count, 1)
            self.assertEqual(errors, [])
            self.assertIn("StartupBenchmark::startupCold.timeToInitialDisplayMs", records)
            self.assertIn("StartupBenchmark::startupCold.timeToFullDisplayMs", records)
            self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameDurationCpuMs.P50", records)
            self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameDurationCpuMs.P95", records)
            self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameDurationCpuMs.P99", records)
            self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameOverrunMs.P50", records)
            self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameOverrunMs.P95", records)
            self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameOverrunMs.P99", records)

            ttid = records["StartupBenchmark::startupCold.timeToInitialDisplayMs"]
            self.assertEqual(ttid["median"], 1050.0)
            self.assertEqual(ttid["sampleCount"], 3)
            self.assertEqual(ttid["unit"], "ms")

            frame_p99 = records["FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameDurationCpuMs.P99"]
            self.assertEqual(frame_p99["median"], 124.0)
            self.assertEqual(frame_p99["sampleCount"], 6)

    def test_macrobenchmark_hard_regression_and_missing_case_fail_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "macro")
            baseline_path = os.path.join(tmp, "macro_baseline.json")
            summary_path = os.path.join(tmp, "summary.md")

            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 200.0, "minDeltaAbs": 15.0},
                    "benchmarks": {
                        "StartupBenchmark::startupCold.timeToInitialDisplayMs": {
                            "suite": "StartupBenchmark",
                            "metric": "startupCold.timeToInitialDisplayMs",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 3,
                            "median": 1000.0,
                            "p95": 1200.0,
                            "tier": "pr",
                        },
                        "FrameTimingBenchmark::viewportGlesDensePbrFrameTiming.frameDurationCpuMs.P50": {
                            "suite": "FrameTimingBenchmark",
                            "metric": "viewportGlesDensePbrFrameTiming.frameDurationCpuMs.P50",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 100,
                            "median": 60.0,
                            "p95": 120.0,
                            "tier": "full",
                        },
                    },
                },
            )

            # 1) Passing PR run with only PR-tier benchmark present:
            #    --tier pr passes; default (no --tier) fails due to missing full-tier case.
            _write_json(
                os.path.join(report_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "name": "startupCold",
                            "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                            "repeatIterations": 3,
                            "metrics": {
                                "timeToInitialDisplayMs": {
                                    "minimum": 950.0,
                                    "maximum": 1100.0,
                                    "median": 1020.0,
                                    "runs": [950.0, 1020.0, 1100.0],
                                }
                            },
                            "sampledMetrics": {},
                        }
                    ]
                },
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_pr = report_benchmarks.main([
                    "--title", "Macrobenchmark PR",
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--tier", "pr",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_pr, 0)

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_missing = report_benchmarks.main([
                    "--title", "Macrobenchmark Full",
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_missing, 1)

            # 2) Hard regression on PR-tier startup metric (> +200%): fails non-zero even with --tier pr.
            _write_json(
                os.path.join(report_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "name": "startupCold",
                            "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                            "repeatIterations": 3,
                            "metrics": {
                                "timeToInitialDisplayMs": {
                                    "minimum": 3400.0,
                                    "maximum": 3600.0,
                                    "median": 3500.0,
                                    "runs": [3400.0, 3500.0, 3600.0],
                                }
                            },
                            "sampledMetrics": {},
                        }
                    ]
                },
            )
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc_regress = report_benchmarks.main([
                    "--title", "Macrobenchmark PR Regression",
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--tier", "pr",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_regress, 1)
            self.assertIn("::error title=StartupBenchmark%3A%3AstartupCold.timeToInitialDisplayMs::", stdout_buf.getvalue())

    def test_checked_in_macrobenchmark_baseline_is_valid(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "macrobenchmark_baseline.json")
        data = report_benchmarks.load_baseline(baseline_path)
        assert data is not None
        defaults = data["defaults"]
        self.assertLess(defaults["hardThresholdPct"], 100.0)
        self.assertLess(defaults["p95HardThresholdPct"], 150.0)
        self.assertLessEqual(defaults["minDeltaAbs"], 10.0)
        benchmarks = data["benchmarks"]
        self.assertIn("StartupBenchmark::startupCold.timeToInitialDisplayMs", benchmarks)
        self.assertIn("StartupBenchmark::startupColdUncompiled.timeToInitialDisplayMs", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.frameDurationCpuMs.P50", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportGlesLocalFrameTiming.frameDurationCpuMs.P50", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P95", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportFilamentSparseBaselineFrameTiming.frameDurationCpuMs.P50", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportGlesSparseBaselineFrameTiming.frameDurationCpuMs.P50", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportFilamentCrowdedAvatarsFrameTiming.frameDurationCpuMs.P50", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportGlesCrowdedAvatarsFrameTiming.frameDurationCpuMs.P50", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportGlesCrowdedAvatarsFrameTiming.frameDurationCpuMs.P95", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportFilamentTeleportChurnFrameTiming.frameOverrunMs.P99", benchmarks)
        self.assertIn("FrameTimingBenchmark::viewportGlesTeleportChurnFrameTiming.frameOverrunMs.P99", benchmarks)

    def test_macrobenchmark_reports_frame_timing_gpu_backed_mode_and_preserves_metadata(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "macrobenchmark_baseline.json")
        with open(baseline_path, encoding="utf-8") as fh:
            full_baseline = json.load(fh)
        with tempfile.TemporaryDirectory() as tmp:
            scoped_baseline = {
                **full_baseline,
                "benchmarks": {
                    k: v
                    for k, v in full_baseline["benchmarks"].items()
                    if k.startswith("FrameTimingBenchmark::viewportFilamentLocalFrameTiming.")
                },
            }
            scoped_baseline_path = os.path.join(tmp, "scoped_macro_baseline.json")
            _write_json(scoped_baseline_path, scoped_baseline)
            for gpu_val, expected_label in (
                (1.0, "SurfaceFlinger FrameTimeline (GPU-backed)"),
                (0.0, "CPU-only emulator fallback (Choreographer+RenderThread)"),
            ):
                with self.subTest(gpu_val=gpu_val):
                    case_dir = os.path.join(tmp, f"gpu_{int(gpu_val)}")
                    report_path = os.path.join(case_dir, "benchmarkData.json")
                    summary_path = os.path.join(case_dir, "summary.md")
                    out_baseline = os.path.join(case_dir, "candidate.json")
                    sampled_metrics: dict[str, object] = {
                        "frameDurationCpuMs": {
                            "P50": 40.0,
                            "P95": 80.0,
                            "P99": 120.0,
                            "runs": [[35.0, 40.0, 80.0, 120.0]] * 5,
                        },
                        "frameOverrunMs": {
                            "P50": 23.3,
                            "P95": 63.3,
                            "P99": 103.3,
                            "runs": [[18.3, 23.3, 63.3, 103.3]] * 5,
                        },
                        "rendererFrameDurationMs": {
                            "P50": 35.0,
                            "P95": 70.0,
                            "P99": 100.0,
                            "runs": [[30.0, 35.0, 70.0, 100.0]] * 5,
                        },
                        "rendererRenderDurationMs": {
                            "P50": 25.0,
                            "P95": 50.0,
                            "P99": 75.0,
                            "runs": [[20.0, 25.0, 50.0, 75.0]] * 5,
                        },
                        "rendererGpuSubmitSwapDurationMs": {
                            "P50": 8.0,
                            "P95": 15.0,
                            "P99": 22.0,
                            "runs": [[6.0, 8.0, 15.0, 22.0]] * 5,
                        },
                    }
                    _write_json(
                        report_path,
                        {
                            "benchmarks": [
                                {
                                    "name": "viewportFilamentLocalFrameTiming",
                                    "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                                    "repeatIterations": 5,
                                    "metrics": {
                                        "frameTimingGpuBacked": {
                                            "minimum": gpu_val,
                                            "maximum": gpu_val,
                                            "median": gpu_val,
                                            "runs": [gpu_val] * 5,
                                        }
                                    },
                                    "sampledMetrics": sampled_metrics,
                                }
                            ]
                        },
                    )
                    with mock.patch.object(sys, "stdout", io.StringIO()):
                        rc = report_benchmarks.main([
                            "--title", "Macrobenchmark Timing Mode",
                            "--results-dir", case_dir,
                            "--baseline", scoped_baseline_path,
                            "--write-baseline", out_baseline,
                            "--no-fail-on-regression",
                            "--summary-file", summary_path,
                        ])
                    self.assertEqual(rc, 0)
                    with open(summary_path, encoding="utf-8") as fh:
                        summary = fh.read()
                    self.assertIn(f"**Frame Timing Mode:** `{expected_label}`", summary)
                    with open(out_baseline, encoding="utf-8") as fh:
                        candidate = json.load(fh)
                    self.assertEqual(candidate["environment"], "pixel6Api34Atd-swiftshader_indirect")
                    self.assertIn("notes", candidate)

    def test_macrobenchmark_cpu_fallback_diagnostic_and_write_baseline(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "macrobenchmark_baseline.json")
        with open(baseline_path, encoding="utf-8") as fh:
            full_baseline = json.load(fh)
        with tempfile.TemporaryDirectory() as tmp:
            scoped_baseline = {
                **full_baseline,
                "benchmarks": {
                    k: v
                    for k, v in full_baseline["benchmarks"].items()
                    if k.startswith("FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.")
                },
            }
            scoped_baseline_path = os.path.join(tmp, "scoped_macro_baseline.json")
            _write_json(scoped_baseline_path, scoped_baseline)
            report_dir = os.path.join(tmp, "macro")
            summary_path = os.path.join(tmp, "summary.md")
            candidate_path = os.path.join(tmp, "candidate.json")
            _write_json(
                os.path.join(report_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "name": "viewportFilamentDensePbrFrameTiming",
                            "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                            "repeatIterations": 5,
                            "metrics": {
                                "frameTimingCpuFallback": {
                                    "minimum": 1.0,
                                    "median": 1.0,
                                    "maximum": 1.0,
                                    "runs": [1.0, 1.0, 1.0, 1.0, 1.0],
                                },
                            },
                            "sampledMetrics": {
                                "frameDurationCpuMs": {
                                    "P50": 62.0,
                                    "P95": 130.0,
                                    "P99": 195.0,
                                    "runs": [[60.0, 62.0, 64.0, 130.0, 195.0]],
                                },
                                "frameOverrunMs": {
                                    "P50": 45.3,
                                    "P95": 113.3,
                                    "P99": 178.3,
                                    "runs": [[43.3, 45.3, 47.3, 113.3, 178.3]],
                                },
                                "rendererFrameDurationMs": {
                                    "P50": 55.0,
                                    "P95": 110.0,
                                    "P99": 160.0,
                                    "runs": [[50.0, 55.0, 110.0, 160.0]] * 5,
                                },
                                "rendererRenderDurationMs": {
                                    "P50": 40.0,
                                    "P95": 80.0,
                                    "P99": 120.0,
                                    "runs": [[35.0, 40.0, 80.0, 120.0]] * 5,
                                },
                                "rendererGpuSubmitSwapDurationMs": {
                                    "P50": 12.0,
                                    "P95": 24.0,
                                    "P99": 35.0,
                                    "runs": [[10.0, 12.0, 24.0, 35.0]] * 5,
                                },
                            },
                        }
                    ]
                },
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--title", "Macrobenchmark Fallback Check",
                    "--results-dir", report_dir,
                    "--baseline", scoped_baseline_path,
                    "--write-baseline", candidate_path,
                    "--no-fail-on-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("cpu_only_fallback", summary)
            self.assertIn("GPU/presentation latency excluded", summary)
            self.assertIn("viewportFilamentDensePbrFrameTiming", summary)
            candidate = report_benchmarks.load_baseline(candidate_path)
            assert candidate is not None
            self.assertEqual(candidate.get("environment"), "pixel6Api34Atd-swiftshader_indirect")
            self.assertIn(
                "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50",
                candidate["benchmarks"],
            )

    def test_parses_opensim_workload_report_and_filters_by_suite(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "opensim_workload_baseline.json")
        baseline = report_benchmarks.load_baseline(baseline_path)
        self.assertIsNotNone(baseline)
        assert baseline is not None
        self.assertIs(report_benchmarks.validate_baseline_document(baseline, require_commit=True), baseline)
        self.assertTrue(report_benchmarks.is_valid_commit_sha(baseline["commit"]["sha"]))
        self.assertRegex(baseline["commit"]["sha"].lower(), r"^[0-9a-f]{40}$")
        self.assertGreaterEqual(baseline["defaults"]["minSamples"], 5)
        self.assertLessEqual(baseline["defaults"]["hardThresholdPct"], 100.0)
        for profile in ("sparse-baseline", "dense-pbr", "crowded-avatars", "teleport-churn"):
            expected_metrics = report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE[profile]
            for metric in expected_metrics:
                entry = baseline["benchmarks"][f"{profile}::{metric}"]
                self.assertGreaterEqual(entry["sampleCount"], 3)

        def _base(metric: str) -> float:
            return float(baseline["benchmarks"][f"teleport-churn::{metric}"]["median"])

        with tempfile.TemporaryDirectory() as tmp:
            sample_dir = os.path.join(tmp, "samples")
            summary_path = os.path.join(tmp, "summary.md")
            base_payload = {"profile": "teleport-churn", "seed": 1337}
            for metric in report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["teleport-churn"]:
                base_payload[metric] = baseline["benchmarks"][f"teleport-churn::{metric}"]["median"]
            for idx in range(1, 4):
                _write_json(os.path.join(sample_dir, f"run-{idx}", "teleport-churn.json"), base_payload)
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--title", "OpenSim Workload Benchmark (teleport-churn)",
                    "--results-dir", sample_dir,
                    "--baseline", baseline_path,
                    "--suite", "teleport-churn",
                    "--min-samples", "1",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            stdout_lines = [line for line in stdout_buf.getvalue().splitlines() if line.strip()]
            if isinstance(baseline.get("workloadContract"), dict) and "pendingCalibration" in baseline["workloadContract"]:
                self.assertEqual(len(stdout_lines), 1)
                self.assertIn("::warning", stdout_lines[0])
                self.assertIn("pendingCalibration", stdout_lines[0])
            else:
                self.assertEqual(stdout_lines, [])
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("`PASSED`", summary)
            self.assertIn("`teleport-churn`", summary)
            self.assertNotIn("`sparse-baseline`", summary)

    def test_opensim_workload_soft_warn_hard_fail_and_missing_metric_fail(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "opensim_workload_baseline.json")
        baseline = report_benchmarks.load_baseline(baseline_path)
        assert baseline is not None
        soft_pct = float(baseline["defaults"]["softThresholdPct"])
        hard_pct = float(baseline["defaults"]["hardThresholdPct"])
        base_login = float(baseline["benchmarks"]["sparse-baseline::loginDurationMs"]["median"])
        min_delta_login = float(baseline["benchmarks"]["sparse-baseline::loginDurationMs"].get("minDeltaAbs", 0.0))

        def _sparse_payload(login_val: float, include_heap: bool = True) -> dict[str, object]:
            payload: dict[str, object] = {"profile": "sparse-baseline"}
            for metric in report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["sparse-baseline"]:
                if metric == "heapDeltaMb" and not include_heap:
                    continue
                payload[metric] = (
                    login_val
                    if metric == "loginDurationMs"
                    else baseline["benchmarks"][f"sparse-baseline::{metric}"]["median"]
                )
            return payload

        with tempfile.TemporaryDirectory() as tmp:
            # Soft warning between softThresholdPct and hardThresholdPct (and above minDeltaAbs)
            mid_pct = (soft_pct + hard_pct) / 2.0
            warn_login = max(base_login * (1.0 + mid_pct / 100.0), base_login + min_delta_login + 50.0)
            warn_path = os.path.join(tmp, "sparse-warn.json")
            warn_summary = os.path.join(tmp, "warn.md")
            _write_json(warn_path, _sparse_payload(warn_login))
            warn_out = io.StringIO()
            with mock.patch.object(sys, "stdout", warn_out):
                rc_warn = report_benchmarks.main([
                    "--results-dir", warn_path,
                    "--baseline", baseline_path,
                    "--suite", "sparse-baseline",
                    "--min-samples", "1",
                    "--summary-file", warn_summary,
                ])
            self.assertEqual(rc_warn, 0)
            self.assertIn("::warning title=sparse-baseline%3A%3AloginDurationMs::", warn_out.getvalue())

            # Hard failure well above hardThresholdPct and missing heapDeltaMb
            fail_login = max(base_login * (1.0 + (hard_pct + 100.0) / 100.0), base_login + min_delta_login + 1000.0)
            fail_path = os.path.join(tmp, "sparse-fail.json")
            fail_summary = os.path.join(tmp, "fail.md")
            _write_json(fail_path, _sparse_payload(fail_login, include_heap=False))
            fail_out = io.StringIO()
            with mock.patch.object(sys, "stdout", fail_out):
                rc_fail = report_benchmarks.main([
                    "--results-dir", fail_path,
                    "--baseline", baseline_path,
                    "--suite", "sparse-baseline",
                    "--min-samples", "1",
                    "--summary-file", fail_summary,
                ])
            self.assertEqual(rc_fail, 1)
            self.assertIn("::error title=sparse-baseline%3A%3AloginDurationMs::", fail_out.getvalue())
            self.assertIn("::error title=sparse-baseline%3A%3AheapDeltaMb::", fail_out.getvalue())

    def test_opensim_workload_multi_sample_aggregation(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            sample_values = [1000, 1200, 1400, 1600, 2000]
            for idx, login_ms in enumerate(sample_values, start=1):
                _write_json(
                    os.path.join(tmp, f"sample-{idx}", "sparse-baseline.json"),
                    {
                        "profile": "sparse-baseline",
                        "loginDurationMs": login_ms,
                        "streamSettleDurationMs": 5000 + idx,
                        "primGeometryBuildMs": 20 + idx,
                        "textureDecodeTotalMs": 1200 + idx * 50,
                        "meshDecodeTotalMs": 10,
                        "sculptDecodeTotalMs": 0,
                        "teleportAvgDurationMs": 0,
                        "heapDeltaMb": 3.0 + idx * 0.2,
                    },
                )
            records, errors, file_count = report_benchmarks.parse_benchmark_reports([tmp])
            self.assertEqual(errors, [])
            self.assertEqual(file_count, 5)
            login_rec = records["sparse-baseline::loginDurationMs"]
            self.assertEqual(login_rec["sampleCount"], 5)
            self.assertEqual(login_rec["median"], 1400.0)
            self.assertEqual(login_rec["min"], 1000.0)
            self.assertEqual(login_rec["max"], 2000.0)
            self.assertAlmostEqual(login_rec["p95"], 1920.0, places=3)

    def test_rejects_and_flags_placeholder_commit_shas(self) -> None:
        base_doc = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 100.0, "minDeltaAbs": 1.0},
            "benchmarks": {
                "SuiteA::metric_a": {
                    "suite": "SuiteA",
                    "metric": "metric_a",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 10.0,
                    "p95": 12.0,
                }
            },
        }
        records = {
            "SuiteA::metric_a": {
                "suite": "SuiteA",
                "metric": "metric_a",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 15,
                "median": 10.0,
                "p95": 12.0,
            }
        }
        for bad_sha in ("baseline-calibrated", "local", "abc123", ""):
            doc = dict(base_doc)
            doc["commit"] = {"sha": bad_sha, "ref": "main"}
            with self.assertRaises(ValueError, msg=f"Expected commit SHA {bad_sha!r} to be rejected"):
                report_benchmarks.validate_baseline_document(doc, require_commit=True)
            comp = report_benchmarks.compare_against_baseline(records, doc, in_ci=True)
            self.assertTrue(comp["warnings"], f"Expected CI warning for commit SHA {bad_sha!r}")

        good_doc = dict(base_doc)
        good_doc["commit"] = {"sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1", "ref": "main"}
        self.assertIs(report_benchmarks.validate_baseline_document(good_doc, require_commit=True), good_doc)
        self.assertEqual(report_benchmarks.compare_against_baseline(records, good_doc, in_ci=True)["warnings"], [])

    def test_write_p95_rerun_suites_emits_sorted_suites_only_for_p95_only_failures(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 35.0,
                        "hardThresholdPct": 100.0,
                        "p95SoftThresholdPct": 50.0,
                        "p95HardThresholdPct": 150.0,
                        "minDeltaAbs": 0.05,
                    },
                    "benchmarks": {
                        "SuiteZ::op1": {
                            "suite": "SuiteZ",
                            "metric": "op1",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 25,
                            "median": 10.0,
                            "p95": 12.0,
                        },
                        "SuiteA::op2": {
                            "suite": "SuiteA",
                            "metric": "op2",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 25,
                            "median": 10.0,
                            "p95": 12.0,
                        },
                    },
                },
            )

            # Case 1: p95-only hard failures across two suites -> sorted suite names written, exit 1
            p95_dir = os.path.join(tmp, "p95_only")
            rerun_file = os.path.join(tmp, "rerun_p95.txt")
            summary_path = os.path.join(tmp, "summary_p95.md")
            _write_json(
                os.path.join(p95_dir, "SuiteZ.json"),
                _suite_envelope("SuiteZ", [{"metric": "op1", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 40.0}]),
            )
            _write_json(
                os.path.join(p95_dir, "SuiteA.json"),
                _suite_envelope("SuiteA", [{"metric": "op2", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.5, "p95": 35.0}]),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", p95_dir,
                    "--baseline", baseline_path,
                    "--write-p95-rerun-suites", rerun_file,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(fh.read().splitlines(), ["SuiteA", "SuiteZ"])

            # Case 2: hard median regression alongside p95 regression -> emits both affected suites, exit 1
            median_dir = os.path.join(tmp, "median_fail")
            rerun_median = os.path.join(tmp, "rerun_median.txt")
            _write_json(
                os.path.join(median_dir, "SuiteZ.json"),
                _suite_envelope("SuiteZ", [{"metric": "op1", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 25.0, "p95": 40.0}]),
            )
            _write_json(
                os.path.join(median_dir, "SuiteA.json"),
                _suite_envelope("SuiteA", [{"metric": "op2", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 40.0}]),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", median_dir,
                    "--baseline", baseline_path,
                    "--write-p95-rerun-suites", rerun_median,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            with open(rerun_median, encoding="utf-8") as fh:
                self.assertEqual(fh.read().splitlines(), ["SuiteA", "SuiteZ"])

            # Case 3: missing metric alongside p95 regression -> empty rerun file, exit 1
            missing_dir = os.path.join(tmp, "missing_fail")
            rerun_missing = os.path.join(tmp, "rerun_missing.txt")
            _write_json(
                os.path.join(missing_dir, "SuiteZ.json"),
                _suite_envelope("SuiteZ", [{"metric": "op1", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 40.0}]),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", missing_dir,
                    "--baseline", baseline_path,
                    "--write-p95-rerun-suites", rerun_missing,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            with open(rerun_missing, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

            # Case 4: parse error alongside p95 regression -> empty rerun file, exit 1
            parse_dir = os.path.join(tmp, "parse_fail")
            rerun_parse = os.path.join(tmp, "rerun_parse.txt")
            _write_json(
                os.path.join(parse_dir, "SuiteZ.json"),
                _suite_envelope("SuiteZ", [{"metric": "op1", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 40.0}]),
            )
            _write_json(
                os.path.join(parse_dir, "SuiteA.json"),
                _suite_envelope("SuiteA", [{"metric": "op2", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 12.0}]),
            )
            with open(os.path.join(parse_dir, "broken.json"), "w", encoding="utf-8") as fh:
                fh.write("{bad json")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", parse_dir,
                    "--baseline", baseline_path,
                    "--write-p95-rerun-suites", rerun_parse,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            with open(rerun_parse, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

            # Case 5: passing run -> empty rerun file, exit 0
            ok_dir = os.path.join(tmp, "ok_run")
            rerun_ok = os.path.join(tmp, "rerun_ok.txt")
            _write_json(
                os.path.join(ok_dir, "SuiteZ.json"),
                _suite_envelope("SuiteZ", [{"metric": "op1", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 12.5}]),
            )
            _write_json(
                os.path.join(ok_dir, "SuiteA.json"),
                _suite_envelope("SuiteA", [{"metric": "op2", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.0, "p95": 12.0}]),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", ok_dir,
                    "--baseline", baseline_path,
                    "--write-p95-rerun-suites", rerun_ok,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            with open(rerun_ok, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

    def test_confirm_results_dir_clears_transient_p95_spike_and_fails_repeated_breach(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 35.0,
                        "hardThresholdPct": 100.0,
                        "p95SoftThresholdPct": 50.0,
                        "p95HardThresholdPct": 150.0,
                        "minDeltaAbs": 0.05,
                    },
                    "benchmarks": {
                        "SuiteP95::probe": {
                            "suite": "SuiteP95",
                            "metric": "probe",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 25,
                            "median": 10.0,
                            "p95": 12.0,
                        }
                    },
                },
            )
            pass1_dir = os.path.join(tmp, "pass1")
            _write_json(
                os.path.join(pass1_dir, "SuiteP95.json"),
                _suite_envelope("SuiteP95", [{"metric": "probe", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.2, "p95": 36.0}]),
            )

            # Confirmation pass below p95HardThresholdPct (12 -> 14 is +16.7%) -> downgraded to WARN, exit 0
            confirm_ok_dir = os.path.join(tmp, "confirm_ok")
            summary_ok = os.path.join(tmp, "summary_ok.md")
            _write_json(
                os.path.join(confirm_ok_dir, "SuiteP95.json"),
                _suite_envelope("SuiteP95", [{"metric": "probe", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.1, "p95": 14.0}]),
            )
            stdout_ok = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_ok):
                rc_ok = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--confirm-results-dir", confirm_ok_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_ok,
                ])
            self.assertEqual(rc_ok, 0)
            self.assertIn("::warning title=SuiteP95%3A%3Aprobe::", stdout_ok.getvalue())
            self.assertNotIn("::error", stdout_ok.getvalue())
            with open(summary_ok, encoding="utf-8") as fh:
                md_ok = fh.read()
            self.assertIn("**WARN**", md_ok)
            self.assertIn("36.0000 ms", md_ok)
            self.assertIn("14.0000 ms", md_ok)

            # Confirmation pass repeats hard p95 breach (12 -> 34 is +183.3%) -> remains FAIL, exit 1
            confirm_fail_dir = os.path.join(tmp, "confirm_fail")
            summary_fail = os.path.join(tmp, "summary_fail.md")
            _write_json(
                os.path.join(confirm_fail_dir, "SuiteP95.json"),
                _suite_envelope("SuiteP95", [{"metric": "probe", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 10.3, "p95": 34.0}]),
            )
            stdout_fail = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_fail):
                rc_fail = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--confirm-results-dir", confirm_fail_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_fail,
                ])
            self.assertEqual(rc_fail, 1)
            self.assertIn("::error title=SuiteP95%3A%3Aprobe::", stdout_fail.getvalue())
            with open(summary_fail, encoding="utf-8") as fh:
                md_fail = fh.read()
            self.assertIn("**FAIL**", md_fail)
            self.assertIn("36.0000 ms", md_fail)
            self.assertIn("34.0000 ms", md_fail)

            # Missing confirmation report -> remains FAIL, exit 1
            confirm_empty_dir = os.path.join(tmp, "confirm_empty")
            os.makedirs(confirm_empty_dir, exist_ok=True)
            summary_empty = os.path.join(tmp, "summary_empty.md")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_empty = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--confirm-results-dir", confirm_empty_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_empty,
                ])
            self.assertEqual(rc_empty, 1)

            # Hard median + p95 spike clears to WARN when confirmation passes both median and tail hard gates
            pass1_median_dir = os.path.join(tmp, "pass1_median")
            _write_json(
                os.path.join(pass1_median_dir, "SuiteP95.json"),
                _suite_envelope("SuiteP95", [{"metric": "probe", "unit": "ms", "direction": "lower_is_better", "sampleCount": 25, "median": 25.0, "p95": 36.0}]),
            )
            summary_median = os.path.join(tmp, "summary_median.md")
            stdout_median = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_median):
                rc_median = report_benchmarks.main([
                    "--results-dir", pass1_median_dir,
                    "--confirm-results-dir", confirm_ok_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_median,
                ])
            self.assertEqual(rc_median, 0)
            self.assertIn("::warning title=SuiteP95%3A%3Aprobe::", stdout_median.getvalue())
            self.assertNotIn("::error", stdout_median.getvalue())
            with open(summary_median, encoding="utf-8") as fh:
                md_median = fh.read()
            self.assertIn("**WARN**", md_median)
            self.assertIn("25.0000 ms", md_median)
            self.assertIn("10.1000 ms", md_median)

    def test_confirmation_requires_matching_metric_metadata_and_sufficient_samples(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            metric = {"metric": "probe", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30,
                      "median": 10.0, "p95": 12.0}
            _write_json(baseline_path, {
                "schemaVersion": 1,
                "defaults": {"softThresholdPct": 25.0, "hardThresholdPct": 50.0,
                             "p95SoftThresholdPct": 50.0, "p95HardThresholdPct": 75.0,
                             "minDeltaAbs": 0.05, "minSamples": 15},
                "benchmarks": {"SuiteProbe::probe": {"suite": "SuiteProbe", "minSamples": 25, **metric}},
            })
            p1 = os.path.join(tmp, "pass1", "SuiteProbe.json")
            confirm = os.path.join(tmp, "confirm", "SuiteProbe.json")
            for breached in ({"median": 16.0, "p95": 17.0}, {"p95": 24.0}):
                _write_json(p1, _suite_envelope("SuiteProbe", [{**metric, **breached}]))
                for changed, diagnostic in (
                    ({"unit": "seconds"}, "metadata"),
                    ({"direction": "higher_is_better"}, "metadata"),
                    ({"sampleCount": 1}, "sample count"),
                    ({"sampleCount": 20}, "sample count"),
                    ({}, None),
                ):
                    with self.subTest(breached=breached, changed=changed):
                        _write_json(confirm, _suite_envelope("SuiteProbe", [{**metric, **changed}]))
                        out = io.StringIO()
                        with mock.patch.object(sys, "stdout", out):
                            rc = report_benchmarks.main([
                                "--results-dir", p1, "--confirm-results-dir", confirm,
                                "--baseline", baseline_path,
                            ])
                        self.assertEqual(rc, 1 if diagnostic else 0)
                        if diagnostic:
                            self.assertIn(diagnostic, out.getvalue())
                            self.assertNotIn("confirmation_cleared", out.getvalue())

    def test_per_suite_confirmation_mixed_median_and_tail_clearing_and_repeated_failures(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 35.0,
                        "hardThresholdPct": 50.0,
                        "p95SoftThresholdPct": 50.0,
                        "p95HardThresholdPct": 75.0,
                        "minDeltaAbs": 0.05,
                    },
                    "benchmarks": {
                        "SuiteMedianTransient::op": {
                            "suite": "SuiteMedianTransient",
                            "metric": "op",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 30,
                            "median": 10.0,
                            "p95": 12.0,
                        },
                        "SuiteTailTransient::op": {
                            "suite": "SuiteTailTransient",
                            "metric": "op",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 30,
                            "median": 10.0,
                            "p95": 12.0,
                        },
                        "SuiteRealReg::op": {
                            "suite": "SuiteRealReg",
                            "metric": "op",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 30,
                            "median": 10.0,
                            "p95": 12.0,
                        },
                    },
                },
            )

            # Pass 1: median-only breach in SuiteMedianTransient, p95-only in SuiteTailTransient,
            # and median breach in SuiteRealReg.
            pass1_dir = os.path.join(tmp, "pass1")
            rerun_file = os.path.join(tmp, "rerun.txt")
            summary_pass1 = os.path.join(tmp, "summary_pass1.md")
            _write_json(
                os.path.join(pass1_dir, "SuiteMedianTransient.json"),
                _suite_envelope("SuiteMedianTransient", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 16.0, "p95": 17.0}]),
            )
            _write_json(
                os.path.join(pass1_dir, "SuiteTailTransient.json"),
                _suite_envelope("SuiteTailTransient", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 10.2, "p95": 24.0}]),
            )
            _write_json(
                os.path.join(pass1_dir, "SuiteRealReg.json"),
                _suite_envelope("SuiteRealReg", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 17.0, "p95": 18.0}]),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_pass1 = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--baseline", baseline_path,
                    "--write-p95-rerun-suites", rerun_file,
                    "--summary-file", summary_pass1,
                ])
            self.assertEqual(rc_pass1, 1)
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(
                    fh.read().splitlines(),
                    ["SuiteMedianTransient", "SuiteRealReg", "SuiteTailTransient"],
                )

            # Confirmation: SuiteMedianTransient and SuiteTailTransient pass both median and p95,
            # while SuiteRealReg repeats its median breach.
            confirm_dir = os.path.join(tmp, "confirm")
            summary_confirm = os.path.join(tmp, "summary_confirm.md")
            _write_json(
                os.path.join(confirm_dir, "SuiteMedianTransient.json"),
                _suite_envelope("SuiteMedianTransient", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 10.4, "p95": 12.5}]),
            )
            _write_json(
                os.path.join(confirm_dir, "SuiteTailTransient.json"),
                _suite_envelope("SuiteTailTransient", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 10.1, "p95": 13.0}]),
            )
            _write_json(
                os.path.join(confirm_dir, "SuiteRealReg.json"),
                _suite_envelope("SuiteRealReg", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 16.5, "p95": 17.5}]),
            )
            stdout_confirm = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_confirm):
                rc_confirm = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--confirm-results-dir", confirm_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_confirm,
                ])
            self.assertEqual(rc_confirm, 1)
            out = stdout_confirm.getvalue()
            self.assertIn("::warning title=SuiteMedianTransient%3A%3Aop::", out)
            self.assertIn("::warning title=SuiteTailTransient%3A%3Aop::", out)
            self.assertIn("::error title=SuiteRealReg%3A%3Aop::", out)
            self.assertIn("17.0000 ms", out)
            self.assertIn("16.5000 ms", out)
            with open(summary_confirm, encoding="utf-8") as fh:
                md_confirm = fh.read()
            self.assertIn("`SuiteMedianTransient` | `op`", md_confirm)
            self.assertIn("`SuiteTailTransient` | `op`", md_confirm)
            self.assertIn("Confirmed hard median regression in SuiteRealReg::op", md_confirm)

            # Cross-gate check: pass-1 median breach where confirmation passes median but breaches p95 stays FAIL.
            confirm_cross_dir = os.path.join(tmp, "confirm_cross")
            _write_json(
                os.path.join(confirm_cross_dir, "SuiteMedianTransient.json"),
                _suite_envelope("SuiteMedianTransient", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 10.2, "p95": 25.0}]),
            )
            _write_json(
                os.path.join(confirm_cross_dir, "SuiteTailTransient.json"),
                _suite_envelope("SuiteTailTransient", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 16.2, "p95": 13.0}]),
            )
            _write_json(
                os.path.join(confirm_cross_dir, "SuiteRealReg.json"),
                _suite_envelope("SuiteRealReg", [{"metric": "op", "unit": "ms", "direction": "lower_is_better", "sampleCount": 30, "median": 10.1, "p95": 12.2}]),
            )
            stdout_cross = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_cross):
                rc_cross = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--confirm-results-dir", confirm_cross_dir,
                    "--baseline", baseline_path,
                    "--summary-file", os.path.join(tmp, "summary_cross.md"),
                ])
            self.assertEqual(rc_cross, 1)
            cross_out = stdout_cross.getvalue()
            self.assertIn("::error title=SuiteMedianTransient%3A%3Aop::", cross_out)
            self.assertIn("confirm p95=25.0000 ms", cross_out)
            self.assertIn("::error title=SuiteTailTransient%3A%3Aop::", cross_out)
            self.assertIn("confirm median=16.2000 ms", cross_out)
            self.assertIn("::warning title=SuiteRealReg%3A%3Aop::", cross_out)

    def test_per_suite_confirmation_preserves_structural_failures_and_missing_confirm_metrics(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
            },
            "benchmarks": {
                "SuiteA::op": {
                    "suite": "SuiteA",
                    "metric": "op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 10.0,
                    "p95": 12.0,
                },
                "SuiteMissing::op": {
                    "suite": "SuiteMissing",
                    "metric": "op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 10.0,
                    "p95": 12.0,
                },
            },
        }
        # Pass-1 has median regression on SuiteA::op + missing SuiteMissing::op + unbaselined metric.
        pass1_records = {
            "SuiteA::op": {
                "key": "SuiteA::op",
                "suite": "SuiteA",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 18.0,
                "p95": 19.0,
            },
            "SuiteNew::extra": {
                "key": "SuiteNew::extra",
                "suite": "SuiteNew",
                "metric": "extra",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 5.0,
                "p95": 6.0,
            },
        }
        comparison = report_benchmarks.compare_against_baseline(
            pass1_records,
            baseline,
            fail_on_new=True,
        )
        # Structural failures disable confirmation suite extraction.
        self.assertEqual(report_benchmarks.extract_regression_rerun_suites(comparison, [], 2), [])
        self.assertEqual(report_benchmarks.extract_regression_rerun_suites(comparison, [], 0), [])
        self.assertEqual(
            report_benchmarks.extract_regression_rerun_suites(
                comparison,
                [{"file": "broken.json", "message": "bad json"}],
                2,
            ),
            [],
        )

        # Even if apply_p95_confirmation is invoked directly, structural failures remain FAIL
        # while SuiteA::op can only clear when present in confirm_records.
        report_benchmarks.apply_p95_confirmation(comparison, {}, baseline)
        failure_kinds = [f["kind"] for f in comparison["failures"]]
        self.assertIn("regression", failure_kinds)
        self.assertIn("missing", failure_kinds)
        self.assertIn("unbaselined", failure_kinds)
        regression_msg = next(f["message"] for f in comparison["failures"] if f["kind"] == "regression")
        self.assertIn("did not produce a median report", regression_msg)

        # Providing a healthy confirm record for SuiteA::op clears SuiteA::op but preserves missing + unbaselined.
        comparison2 = report_benchmarks.compare_against_baseline(
            pass1_records,
            baseline,
            fail_on_new=True,
        )
        confirm_ok = {
            "SuiteA::op": {
                "key": "SuiteA::op",
                "suite": "SuiteA",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 10.2,
                "p95": 12.4,
            }
        }
        report_benchmarks.apply_p95_confirmation(comparison2, confirm_ok, baseline)
        self.assertEqual(
            sorted(f["kind"] for f in comparison2["failures"]),
            ["missing", "unbaselined"],
        )
        suite_a_row = next(r for r in comparison2["rows"] if r["key"] == "SuiteA::op")
        self.assertEqual(suite_a_row["status"], report_benchmarks.STATUS_WARN)

    def test_higher_is_better_median_and_p05_confirmation(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 60.0,
                "minDeltaAbs": 0.05,
            },
            "benchmarks": {
                "SpeedupSuite::ratio": {
                    "suite": "SpeedupSuite",
                    "metric": "ratio",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 4.0,
                    "p05": 3.0,
                    "p95": 5.0,
                }
            },
        }
        pass1_records = {
            "SpeedupSuite::ratio": {
                "key": "SpeedupSuite::ratio",
                "suite": "SpeedupSuite",
                "metric": "ratio",
                "unit": "ratio",
                "direction": "higher_is_better",
                "sampleCount": 30,
                "median": 1.5,
                "p05": 1.0,
                "p95": 4.5,
            }
        }
        comp = report_benchmarks.compare_against_baseline(pass1_records, baseline, in_ci=False)
        self.assertEqual(
            sorted(f["kind"] for f in comp["failures"]),
            ["p05_regression", "regression"],
        )
        self.assertEqual(
            report_benchmarks.extract_regression_rerun_suites(comp, [], 1),
            ["SpeedupSuite"],
        )

        # Confirmation passes median (3.9) but fails p05 (1.0 -> -66.7%) -> BOTH failures remain FAIL.
        confirm_bad_p05 = {
            "SpeedupSuite::ratio": {
                "key": "SpeedupSuite::ratio",
                "suite": "SpeedupSuite",
                "metric": "ratio",
                "unit": "ratio",
                "direction": "higher_is_better",
                "sampleCount": 30,
                "median": 3.9,
                "p05": 1.0,
                "p95": 4.9,
            }
        }
        report_benchmarks.apply_p95_confirmation(comp, confirm_bad_p05, baseline)
        self.assertEqual(
            sorted(f["kind"] for f in comp["failures"]),
            ["p05_regression", "regression"],
        )
        self.assertEqual(comp["rows"][0]["status"], report_benchmarks.STATUS_FAIL)

        # Confirmation passes both median (3.9) and p05 (2.7) -> clears to WARN.
        confirm_good = {
            "SpeedupSuite::ratio": {
                "key": "SpeedupSuite::ratio",
                "suite": "SpeedupSuite",
                "metric": "ratio",
                "unit": "ratio",
                "direction": "higher_is_better",
                "sampleCount": 30,
                "median": 3.9,
                "p05": 2.7,
                "p95": 4.9,
            }
        }
        for in_ci in (False, True):
            with self.subTest(in_ci=in_ci):
                comp2 = report_benchmarks.compare_against_baseline(pass1_records, baseline, in_ci=in_ci)
                report_benchmarks.apply_p95_confirmation(comp2, confirm_good, baseline)
                self.assertEqual(comp2["failures"], [])
                self.assertEqual(comp2["rows"][0]["status"], report_benchmarks.STATUS_WARN)
                expected_warnings = ["median_confirmation_cleared", "p05_confirmation_cleared"]
                if in_ci:
                    # The synthetic baseline has no commit provenance; CI must
                    # retain its warning even after numeric recovery is confirmed.
                    expected_warnings.append("uncalibrated_baseline")
                self.assertEqual(sorted(w["kind"] for w in comp2["warnings"]), expected_warnings)

    def test_resolve_noise_floor_caps_explicit_override_unless_opted_out_or_zero(self) -> None:
        # Non-zero metric: large explicit override is capped by abs(base_value) * min_delta_rel_cap
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(
                100.0,
                "ms",
                metric_override=500.0,
                min_delta_rel_cap=0.15,
            ),
            15.0,
        )
        # Non-zero metric: tighter explicit override below relative cap is preserved
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(
                100.0,
                "ms",
                metric_override=5.0,
                min_delta_rel_cap=0.15,
            ),
            5.0,
        )
        # Opt-out is still bounded by MAX_UNCAPPED_NOISE_FLOOR_REL_CAP (100% of baseline)
        # so small-median metrics cannot hide 100%+ regressions
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(
                2.0,
                "ms",
                metric_override=8.0,
                min_delta_rel_cap=0.15,
                allow_uncapped=True,
            ),
            2.0,
        )
        # min_delta_rel_cap == 0 disables relative capping
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(
                2.0,
                "ms",
                metric_override=8.0,
                min_delta_rel_cap=0.0,
            ),
            8.0,
        )
        # Zero-median metric preserves explicit override or unit floor
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(
                0.0,
                "ms",
                metric_override=250.0,
                min_delta_rel_cap=0.15,
            ),
            250.0,
        )
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(
                0.0,
                "ms",
                min_delta_abs_by_unit={"ms": 150.0},
                min_delta_rel_cap=0.15,
            ),
            150.0,
        )

        # In compare_against_baseline, a stale minDeltaAbs no longer blinds a regression
        records = {
            "SuiteA::decode_ms": {
                "key": "SuiteA::decode_ms",
                "suite": "SuiteA",
                "metric": "decode_ms",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 2.0,
                "p95": 2.2,
            }
        }
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 90.0,
                "minDeltaAbs": 150.0,
                "minDeltaRelCap": 0.15,
            },
            "benchmarks": {
                "SuiteA::decode_ms": {
                    "suite": "SuiteA",
                    "metric": "decode_ms",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 1.0,
                    "p95": 1.1,
                    "minDeltaAbs": 500.0,
                }
            },
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline)
        self.assertEqual(len(comp["failures"]), 1)
        self.assertAlmostEqual(comp["rows"][0]["effectiveNoiseFloor"], 0.15)
        self.assertEqual(comp["rows"][0]["status"], report_benchmarks.STATUS_FAIL)

    def test_build_baseline_document_sanitizes_stale_min_delta_abs_on_refresh(self) -> None:
        existing_baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 100.0,
                "minDeltaAbs": 150.0,
                "minDeltaRelCap": 0.15,
                "minDeltaAbsByUnit": {"ms": 150.0, "MiB": 8.0},
                "minSamples": 5,
            },
            "benchmarks": {
                "SuiteA::improved_10x": {
                    "suite": "SuiteA",
                    "metric": "improved_10x",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 1000.0,
                    "p95": 1100.0,
                    "minDeltaAbs": 100.0,
                },
                "SuiteA::tight_override": {
                    "suite": "SuiteA",
                    "metric": "tight_override",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 1000.0,
                    "p95": 1100.0,
                    "minDeltaAbs": 10.0,
                },
                "SuiteA::zero_metric": {
                    "suite": "SuiteA",
                    "metric": "zero_metric",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 0.0,
                    "p95": 0.0,
                    "minDeltaAbs": 250.0,
                },
                "SuiteA::opted_out_jitter": {
                    "suite": "SuiteA",
                    "metric": "opted_out_jitter",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 2.0,
                    "p95": 28.0,
                    "minDeltaAbs": 8.0,
                    "allowUncappedNoiseFloor": True,
                },
            },
        }
        commit = {
            "sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1",
            "ref": "main",
            "timestampUtc": "2026-12-21T00:00:00Z",
        }
        records = {
            "SuiteA::improved_10x": {
                "suite": "SuiteA",
                "metric": "improved_10x",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 100.0,  # 10x lower than prior 1000.0 -> old 100.0 override exceeds 15.0 cap
                "p95": 110.0,
                "commit": commit,
            },
            "SuiteA::tight_override": {
                "suite": "SuiteA",
                "metric": "tight_override",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 100.0,  # 10.0 <= 15.0 cap and < 35.0 soft threshold -> preserved
                "p95": 110.0,
                "commit": commit,
            },
            "SuiteA::zero_metric": {
                "suite": "SuiteA",
                "metric": "zero_metric",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 0.0,
                "p95": 0.0,
                "commit": commit,
            },
            "SuiteA::opted_out_jitter": {
                "suite": "SuiteA",
                "metric": "opted_out_jitter",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 1.5,
                "p95": 20.0,
                "commit": commit,
            },
        }

        refreshed = report_benchmarks.build_baseline_document(records, existing_baseline=existing_baseline)
        # Candidate must pass strict baseline validation
        self.assertIs(report_benchmarks.validate_baseline_document(refreshed, require_commit=True), refreshed)
        self.assertNotIn("minDeltaAbs", refreshed["benchmarks"]["SuiteA::improved_10x"])
        self.assertEqual(refreshed["benchmarks"]["SuiteA::tight_override"]["minDeltaAbs"], 10.0)
        self.assertEqual(refreshed["benchmarks"]["SuiteA::zero_metric"]["minDeltaAbs"], 250.0)
        self.assertEqual(refreshed["benchmarks"]["SuiteA::opted_out_jitter"]["minDeltaAbs"], 8.0)
        self.assertIs(refreshed["benchmarks"]["SuiteA::opted_out_jitter"]["allowUncappedNoiseFloor"], True)

    def test_validate_baseline_rejects_blinded_noise_floor_unless_opted_out(self) -> None:
        def _doc(entry_extra: dict[str, object], defaults_extra: dict[str, object] | None = None) -> dict[str, object]:
            defaults: dict[str, object] = {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 90.0,
                "minDeltaAbs": 150.0,
                "minDeltaRelCap": 0.15,
            }
            if defaults_extra:
                defaults.update(defaults_extra)
            entry: dict[str, object] = {
                "suite": "SuiteA",
                "metric": "blinded_metric",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 10.0,
                "p95": 12.0,
            }
            entry.update(entry_extra)
            return {
                "schemaVersion": 1,
                "commit": {"sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1", "ref": "main"},
                "defaults": defaults,
                "benchmarks": {"SuiteA::blinded_metric": entry},
            }

        # Explicit minDeltaAbs >= 50% of median (5.0) without opt-out -> rejected
        blinded = _doc({"minDeltaAbs": 5.0})
        with self.assertRaises(ValueError) as ctx:
            report_benchmarks.validate_baseline_document(blinded, require_commit=True)
        self.assertIn("SuiteA::blinded_metric", str(ctx.exception))

        # CLI --validate-baseline exits 1 and names the blinded metric on stderr
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "blinded_baseline.json")
            _write_json(bad_path, blinded)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("SuiteA::blinded_metric", stderr_buf.getvalue())

        # Uncapped unit floor via minDeltaRelCap=0 blinding the metric -> rejected
        uncapped_unit_blinded = _doc({}, defaults_extra={"minDeltaRelCap": 0.0, "minDeltaAbsByUnit": {"ms": 10.0}})
        with self.assertRaises(ValueError) as ctx2:
            report_benchmarks.validate_baseline_document(uncapped_unit_blinded, require_commit=True)
        self.assertIn("SuiteA::blinded_metric", str(ctx2.exception))

        # Non-boolean allowUncappedNoiseFloor -> rejected
        with self.assertRaises(ValueError):
            report_benchmarks.validate_baseline_document(_doc({"allowUncappedNoiseFloor": "yes"}))

        # Explicit allowUncappedNoiseFloor: true -> accepted
        opted_out = _doc({"minDeltaAbs": 50.0, "allowUncappedNoiseFloor": True})
        self.assertIs(report_benchmarks.validate_baseline_document(opted_out, require_commit=True), opted_out)

        # Zero-median metric with explicit minDeltaAbs -> accepted without opt-out
        zero_doc = _doc({"median": 0.0, "p95": 0.0, "minDeltaAbs": 250.0})
        self.assertIs(report_benchmarks.validate_baseline_document(zero_doc, require_commit=True), zero_doc)

    def test_opensim_workload_baseline_has_zero_blinded_non_zero_metrics_and_clean_pr_run(self) -> None:
        ci_dir = os.path.dirname(__file__)
        for filename in (
            "benchmark_baseline.json",
            "macrobenchmark_baseline.json",
            "opensim_workload_baseline.json",
        ):
            baseline_path = os.path.join(ci_dir, filename)
            with self.subTest(baseline=filename):
                with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                    rc = report_benchmarks.main(["--validate-baseline", baseline_path])
                self.assertEqual(rc, 0)

        opensim_path = os.path.join(ci_dir, "opensim_workload_baseline.json")
        baseline = report_benchmarks.load_baseline(opensim_path, require_commit=True)
        assert baseline is not None
        defaults = baseline["defaults"]
        default_soft = float(defaults["softThresholdPct"])
        default_min_abs = float(defaults["minDeltaAbs"])
        default_rel_cap = float(defaults.get("minDeltaRelCap", report_benchmarks.DEFAULT_MIN_DELTA_REL_CAP))
        unit_floors = report_benchmarks._merge_unit_floors(defaults.get("minDeltaAbsByUnit"))

        non_zero_count = 0
        zero_count = 0
        uncapped_keys: list[str] = []
        for key, entry in baseline["benchmarks"].items():
            med = float(entry["median"])
            if med == 0.0:
                zero_count += 1
                self.assertGreater(float(entry.get("minDeltaAbs", 0.0)), 0.0)
                continue
            non_zero_count += 1
            self.assertNotIn("minDeltaAbs", entry, f"Non-zero entry {key} should not carry stale minDeltaAbs")
            allow_uncapped = bool(entry.get("allowUncappedNoiseFloor", False))
            entry_soft = float(entry.get("softThresholdPct", default_soft))
            soft_abs = abs(med) * (entry_soft / 100.0)
            eff_floor = report_benchmarks.resolve_noise_floor(
                med,
                str(entry["unit"]),
                default_min_abs=default_min_abs,
                min_delta_abs_by_unit=unit_floors,
                min_delta_rel_cap=default_rel_cap,
                allow_uncapped=allow_uncapped,
            )
            self.assertFalse(
                allow_uncapped,
                f"OpenSim workload baseline entry {key} must not opt into allowUncappedNoiseFloor",
            )
            self.assertLess(
                eff_floor,
                soft_abs,
                f"Non-zero entry {key} effectiveNoiseFloor ({eff_floor}) blinds softThreshold ({soft_abs})",
            )
        self.assertEqual(uncapped_keys, [])
        self.assertAlmostEqual(unit_floors["MiB"], 2.0, places=4)
        self.assertEqual(non_zero_count, 27)
        self.assertEqual(zero_count, 0)
        self.assertIn(("bomBakeDurationMs", "ms", "lower_is_better"), report_benchmarks.OPENSIM_WORKLOAD_METRICS)
        self.assertIn(("materialDecodeTotalMs", "ms", "lower_is_better"), report_benchmarks.OPENSIM_WORKLOAD_METRICS)
        self.assertIn("dense-pbr::materialDecodeTotalMs", baseline["benchmarks"])
        self.assertGreater(float(baseline["benchmarks"]["dense-pbr::materialDecodeTotalMs"]["median"]), 0.0)
        self.assertGreater(float(baseline["benchmarks"]["crowded-avatars::streamSettleDurationMs"]["median"]), 0.0)

        # Multi-sample dense-pbr aggregation verifies materialDecodeTotalMs extraction, validation, and regression detection
        with tempfile.TemporaryDirectory() as tmp:
            sample_dir = os.path.join(tmp, "dense-pbr-samples")
            os.makedirs(sample_dir)
            base_mat = float(baseline["benchmarks"]["dense-pbr::materialDecodeTotalMs"]["median"])
            for idx, mat_val in enumerate((base_mat * 3.0, base_mat * 3.1, base_mat * 3.2, base_mat * 3.3, base_mat * 3.4), start=1):
                payload: dict[str, object] = {"profile": "dense-pbr"}
                for metric, _, _ in report_benchmarks.OPENSIM_WORKLOAD_METRICS:
                    bench_key = f"dense-pbr::{metric}"
                    if bench_key in baseline["benchmarks"]:
                        payload[metric] = (
                            mat_val
                            if metric == "materialDecodeTotalMs"
                            else baseline["benchmarks"][bench_key]["median"]
                        )
                _write_json(os.path.join(sample_dir, f"sample-{idx}.json"), payload)

            records, parse_errors, file_count = report_benchmarks.parse_benchmark_reports(sample_dir)
            self.assertEqual(parse_errors, [])
            self.assertEqual(file_count, 5)
            mat_rec = records["dense-pbr::materialDecodeTotalMs"]
            self.assertEqual(mat_rec["sampleCount"], 5)
            self.assertAlmostEqual(mat_rec["median"], base_mat * 3.2)

            summary_path = os.path.join(tmp, "dense-pbr-summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--title", "OpenSim Workload Benchmark (dense-pbr)",
                    "--results-dir", sample_dir,
                    "--baseline", opensim_path,
                    "--suite", "dense-pbr",
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("dense-pbr::materialDecodeTotalMs", stdout_buf.getvalue())

        def _sparse_payload(heap_delta_mb: float) -> dict[str, object]:
            payload: dict[str, object] = {"profile": "sparse-baseline"}
            for metric in report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["sparse-baseline"]:
                payload[metric] = (
                    heap_delta_mb
                    if metric == "heapDeltaMb"
                    else baseline["benchmarks"][f"sparse-baseline::{metric}"]["median"]
                )
            return payload

        base_heap = float(baseline["benchmarks"]["sparse-baseline::heapDeltaMb"]["median"])

        # 3-sample healthy sparse-baseline run with --min-samples 3 and --fail-on-new emits zero warnings
        with tempfile.TemporaryDirectory() as tmp:
            reports_dir = os.path.join(tmp, "reports")
            summary_path = os.path.join(tmp, "summary.md")
            for idx in range(1, 4):
                _write_json(
                    os.path.join(reports_dir, f"sample-{idx}.json"),
                    _sparse_payload(base_heap),
                )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--title", "OpenSim Workload Benchmark (sparse-baseline)",
                    "--results-dir", reports_dir,
                    "--baseline", opensim_path,
                    "--suite", "sparse-baseline",
                    "--min-samples", "3",
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            stdout_lines = [line for line in stdout_buf.getvalue().splitlines() if line.strip()]
            if isinstance(baseline.get("workloadContract"), dict) and "pendingCalibration" in baseline["workloadContract"]:
                self.assertEqual(len(stdout_lines), 1)
                self.assertIn("::warning", stdout_lines[0])
                self.assertIn("pendingCalibration", stdout_lines[0])
            else:
                self.assertEqual(stdout_lines, [])
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("`PASSED`", summary)
            self.assertNotIn("Insufficient sample count", summary)

        # 3-sample run with minor GC jitter within the bounded MiB noise floor passes cleanly
        with tempfile.TemporaryDirectory() as tmp:
            reports_dir = os.path.join(tmp, "reports-noisy")
            summary_path = os.path.join(tmp, "summary-noisy.md")
            for idx, heap_val in enumerate((base_heap, base_heap + 0.4, base_heap + 0.8), start=1):
                _write_json(
                    os.path.join(reports_dir, f"sample-{idx}.json"),
                    _sparse_payload(heap_val),
                )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--title", "OpenSim Workload Benchmark (sparse-baseline)",
                    "--results-dir", reports_dir,
                    "--baseline", opensim_path,
                    "--suite", "sparse-baseline",
                    "--min-samples", "3",
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            stdout_lines = [line for line in stdout_buf.getvalue().splitlines() if line.strip()]
            if isinstance(baseline.get("workloadContract"), dict) and "pendingCalibration" in baseline["workloadContract"]:
                self.assertEqual(len(stdout_lines), 1)
                self.assertIn("::warning", stdout_lines[0])
                self.assertIn("pendingCalibration", stdout_lines[0])
            else:
                self.assertEqual(stdout_lines, [])

        # 3-sample run with a sustained retained-memory leak > 8.0 MiB above baseline triggers a hard failure
        with tempfile.TemporaryDirectory() as tmp:
            reports_dir = os.path.join(tmp, "reports-leak")
            summary_path = os.path.join(tmp, "summary-leak.md")
            for idx, heap_val in enumerate((base_heap + 10.0, base_heap + 12.0, base_heap + 14.0), start=1):
                _write_json(
                    os.path.join(reports_dir, f"sample-{idx}.json"),
                    _sparse_payload(heap_val),
                )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--title", "OpenSim Workload Benchmark (sparse-baseline)",
                    "--results-dir", reports_dir,
                    "--baseline", opensim_path,
                    "--suite", "sparse-baseline",
                    "--min-samples", "3",
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("::error title=sparse-baseline%3A%3AheapDeltaMb::", stdout_buf.getvalue())

    def test_opensim_workload_profile_scoped_extraction_and_uncapped_heap_floor(self) -> None:
        opensim_path = os.path.join(os.path.dirname(__file__), "opensim_workload_baseline.json")
        baseline = report_benchmarks.load_baseline(opensim_path, require_commit=True)
        assert baseline is not None

        # Unexercised metrics are omitted during extraction even if present as 0 or null.
        sparse_samples = report_benchmarks._extract_opensim_workload_samples({
            "profile": "sparse-baseline",
            "loginDurationMs": 1450,
            "streamSettleDurationMs": 410,
            "primGeometryBuildMs": 28,
            "textureDecodeTotalMs": 1340,
            "meshesRequested": 0,
            "meshDecodeTotalMs": 1,
            "sculptsRequested": 0,
            "sculptDecodeTotalMs": 0,
            "materialsRequested": 0,
            "materialDecodeTotalMs": None,
            "teleportCount": 0,
            "teleportAvgDurationMs": 0,
            "bomWearablesBakedCount": 0,
            "bomBakeDurationMs": 0,
            "heapDeltaMb": 3.5,
        })
        sparse_metrics = {metric for _, metric, _, _, _, _ in sparse_samples}
        self.assertEqual(
            sparse_metrics,
            set(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["sparse-baseline"]),
        )
        self.assertNotIn("meshDecodeTotalMs", sparse_metrics)
        self.assertNotIn("sculptDecodeTotalMs", sparse_metrics)

        # crowded-avatars and teleport-churn omit sculptDecodeTotalMs (0 sculpt maps in their OARs)
        # while retaining meshDecodeTotalMs; meshDecodeTotalMs is also guarded by meshesRequested.
        crowded_samples = report_benchmarks._extract_opensim_workload_samples({
            "profile": "crowded-avatars",
            "loginDurationMs": 2800,
            "streamSettleDurationMs": 2500,
            "primGeometryBuildMs": 24,
            "textureDecodeTotalMs": 1760,
            "meshesRequested": 8,
            "meshDecodeTotalMs": 590,
            "sculptsRequested": 0,
            "sculptDecodeTotalMs": 1,
            "bomWearablesBakedCount": 5,
            "bomBakeDurationMs": 36,
            "heapDeltaMb": 16.7,
        })
        crowded_metrics = {metric for _, metric, _, _, _, _ in crowded_samples}
        self.assertEqual(
            crowded_metrics,
            set(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["crowded-avatars"]),
        )
        self.assertIn("meshDecodeTotalMs", crowded_metrics)
        self.assertNotIn("sculptDecodeTotalMs", crowded_metrics)

        teleport_samples = report_benchmarks._extract_opensim_workload_samples({
            "profile": "teleport-churn",
            "loginDurationMs": 1530,
            "streamSettleDurationMs": 500,
            "primGeometryBuildMs": 34,
            "textureDecodeTotalMs": 2400,
            "meshesRequested": 4,
            "meshDecodeTotalMs": 85,
            "sculptsRequested": 0,
            "sculptDecodeTotalMs": None,
            "teleportCount": 4,
            "teleportAvgDurationMs": 8500,
            "heapDeltaMb": 4.0,
        })
        teleport_metrics = {metric for _, metric, _, _, _, _ in teleport_samples}
        self.assertEqual(
            teleport_metrics,
            set(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["teleport-churn"]),
        )
        self.assertIn("meshDecodeTotalMs", teleport_metrics)
        self.assertNotIn("sculptDecodeTotalMs", teleport_metrics)

        # Count guard drops meshDecodeTotalMs when meshesRequested <= 0 on a non-canonical profile,
        # while rejecting zero-count guards for metrics required by canonical_workloads.json.
        zero_mesh_samples = report_benchmarks._extract_opensim_workload_samples({
            "profile": "custom-unlisted-profile",
            "loginDurationMs": 2800,
            "meshesRequested": 0,
            "meshDecodeTotalMs": 1.0,
        })
        self.assertNotIn("meshDecodeTotalMs", {metric for _, metric, _, _, _, _ in zero_mesh_samples})
        with self.assertRaisesRegex(ValueError, "crowded-avatars::meshDecodeTotalMs.*meshesRequested=0"):
            report_benchmarks._extract_opensim_workload_samples({
                "profile": "crowded-avatars",
                "loginDurationMs": 2800,
                "meshesRequested": 0,
                "meshDecodeTotalMs": 1.0,
            })

        # dense-pbr extracts both meshDecodeTotalMs and sculptDecodeTotalMs plus materialDecodeTotalMs
        # while omitting bomBakeDurationMs and teleportAvgDurationMs.
        dense_samples = report_benchmarks._extract_opensim_workload_samples({
            "profile": "dense-pbr",
            "loginDurationMs": 1480,
            "streamSettleDurationMs": 1000,
            "primGeometryBuildMs": 95,
            "textureDecodeTotalMs": 2300,
            "meshesRequested": 4,
            "meshDecodeTotalMs": 120,
            "sculptsRequested": 4,
            "sculptDecodeTotalMs": 115,
            "materialsRequested": 6,
            "materialDecodeTotalMs": 125,
            "teleportAvgDurationMs": 0,
            "bomBakeDurationMs": 0,
            "heapDeltaMb": 3.9,
        })
        dense_metrics = {metric for _, metric, _, _, _, _ in dense_samples}
        self.assertEqual(
            dense_metrics,
            set(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["dense-pbr"]),
        )
        self.assertIn("meshDecodeTotalMs", dense_metrics)
        self.assertIn("sculptDecodeTotalMs", dense_metrics)
        self.assertIn("materialDecodeTotalMs", dense_metrics)
        self.assertNotIn("bomBakeDurationMs", dense_metrics)
        self.assertNotIn("teleportAvgDurationMs", dense_metrics)

        # All four canonical profiles exit 0 with --fail-on-new against opensim_workload_baseline.json
        # when unexercised metrics (sparse-baseline meshes, crowded-avatars/teleport-churn sculpts) are absent.
        profile_counts: dict[str, dict[str, int]] = {
            "sparse-baseline": {"meshesRequested": 0, "sculptsRequested": 0, "materialsRequested": 0, "teleportCount": 0, "bomWearablesBakedCount": 0},
            "dense-pbr": {"meshesRequested": 4, "sculptsRequested": 1, "materialsRequested": 6, "teleportCount": 0, "bomWearablesBakedCount": 0},
            "crowded-avatars": {"meshesRequested": 8, "sculptsRequested": 0, "materialsRequested": 0, "teleportCount": 0, "bomWearablesBakedCount": 5},
            "teleport-churn": {"meshesRequested": 4, "sculptsRequested": 0, "materialsRequested": 0, "teleportCount": 4, "bomWearablesBakedCount": 0},
        }
        with tempfile.TemporaryDirectory() as tmp:
            for profile, counts in profile_counts.items():
                reports_dir = os.path.join(tmp, profile)
                summary_path = os.path.join(tmp, f"{profile}-summary.md")
                payload: dict[str, object] = {"profile": profile, **counts}
                for metric in report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE[profile]:
                    payload[metric] = baseline["benchmarks"][f"{profile}::{metric}"]["median"]
                for idx in range(1, 6):
                    _write_json(os.path.join(reports_dir, f"sample-{idx}.json"), payload)
                stdout_buf = io.StringIO()
                with mock.patch.object(sys, "stdout", stdout_buf):
                    rc = report_benchmarks.main([
                        "--title", f"OpenSim Workload Benchmark ({profile})",
                        "--results-dir", reports_dir,
                        "--baseline", opensim_path,
                        "--suite", profile,
                        "--min-samples", "5",
                        "--fail-on-new",
                        "--summary-file", summary_path,
                    ])
                self.assertEqual(
                    rc,
                    0,
                    f"Expected profile {profile} to pass with --fail-on-new, stdout={stdout_buf.getvalue()!r}",
                )
                stdout_lines = [line for line in stdout_buf.getvalue().splitlines() if line.strip()]
                if isinstance(baseline.get("workloadContract"), dict) and "pendingCalibration" in baseline["workloadContract"]:
                    self.assertEqual(len(stdout_lines), 1)
                    self.assertIn("::warning", stdout_lines[0])
                    self.assertIn("pendingCalibration", stdout_lines[0])
                else:
                    self.assertEqual(stdout_lines, [])

        # sparse-baseline::heapDeltaMb uses the bounded MiB floor (min(2.0, 3.59 * 0.25) = 0.8975 MiB),
        # so a 150% heap increase over the 3.59 MiB baseline fails comparison.
        sparse_heap = baseline["benchmarks"]["sparse-baseline::heapDeltaMb"]
        defaults = baseline["defaults"]
        unit_floors = report_benchmarks._merge_unit_floors(defaults.get("minDeltaAbsByUnit"))
        resolved = report_benchmarks.resolve_noise_floor(
            float(sparse_heap["median"]),
            str(sparse_heap["unit"]),
            default_min_abs=float(defaults["minDeltaAbs"]),
            min_delta_abs_by_unit=unit_floors,
            min_delta_rel_cap=float(defaults["minDeltaRelCap"]),
            allow_uncapped=bool(sparse_heap.get("allowUncappedNoiseFloor", False)),
        )
        self.assertAlmostEqual(
            resolved,
            min(2.0, float(sparse_heap["median"]) * float(defaults["minDeltaRelCap"])),
            places=4,
        )

        # Verify a 150% heap increase over 3.59 MiB (8.975 MiB) fails under both the bounded
        # MiB floor and under MAX_UNCAPPED_NOISE_FLOOR_REL_CAP = 1.0 even if opted out.
        regressed_records = {
            "sparse-baseline::heapDeltaMb": {
                "key": "sparse-baseline::heapDeltaMb",
                "suite": "sparse-baseline",
                "metric": "heapDeltaMb",
                "unit": "MiB",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 3.59 * 2.5,
                "p95": 3.878 * 2.5,
            }
        }
        single_metric_baseline = {
            "schemaVersion": 1,
            "commit": baseline["commit"],
            "defaults": dict(defaults),
            "benchmarks": {"sparse-baseline::heapDeltaMb": dict(sparse_heap)},
        }
        comp = report_benchmarks.compare_against_baseline(regressed_records, single_metric_baseline)
        self.assertTrue(
            any(f["key"] == "sparse-baseline::heapDeltaMb" and f["kind"] == "regression" for f in comp["failures"]),
            f"Expected 150% heap regression to fail comparison, got {comp['failures']}",
        )
        opted_out_baseline = {
            "schemaVersion": 1,
            "commit": baseline["commit"],
            "defaults": {**defaults, "minDeltaAbsByUnit": {**unit_floors, "MiB": 8.0}},
            "benchmarks": {
                "sparse-baseline::heapDeltaMb": {**sparse_heap, "allowUncappedNoiseFloor": True}
            },
        }
        comp_opted_out = report_benchmarks.compare_against_baseline(regressed_records, opted_out_baseline)
        self.assertTrue(
            any(f["key"] == "sparse-baseline::heapDeltaMb" and f["kind"] == "regression" for f in comp_opted_out["failures"]),
            f"Expected 150% heap regression to fail even with allowUncappedNoiseFloor under MAX_UNCAPPED_NOISE_FLOOR_REL_CAP=1.0, got {comp_opted_out['failures']}",
        )

    def test_step_outcome_failure_with_zero_files_exits_zero_without_annotations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "empty-reports")
            os.makedirs(report_dir, exist_ok=True)
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            write_baseline_path = os.path.join(tmp, "candidate.json")
            rerun_file = os.path.join(tmp, "rerun.txt")

            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {"softThresholdPct": 25.0, "hardThresholdPct": 100.0, "minDeltaAbs": 0.05},
                    "benchmarks": {
                        "SuiteA::metric_a": {
                            "suite": "SuiteA",
                            "metric": "metric_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 5.0,
                            "p95": 6.0,
                        },
                    },
                },
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", write_baseline_path,
                    "--write-p95-rerun-suites", rerun_file,
                    "--step-outcome", "  FAILURE ",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertNotIn("::error", stdout_buf.getvalue())
            self.assertNotIn("::warning", stdout_buf.getvalue())
            self.assertFalse(os.path.exists(write_baseline_path))
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("`SKIPPED (upstream benchmark step outcome: failure)`", summary)
            self.assertNotIn("Hard Regressions & Missing Benchmarks", summary)
            self.assertNotIn("**MISSING**", summary)
            self.assertNotIn("Refreshed baseline candidate written to:", summary)

    def test_step_outcome_failure_with_partial_files_lists_partial_results_and_omits_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "partial-reports")
            baseline_path = os.path.join(tmp, "baseline.json")
            summary_path = os.path.join(tmp, "summary.md")
            write_baseline_path = os.path.join(tmp, "candidate.json")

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
                            "median": 10.0,
                            "p95": 12.0,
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
                            "median": 5.02,
                            "p95": 6.01,
                        }
                    ],
                ),
            )

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", write_baseline_path,
                    "--step-outcome", "failure",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertNotIn("::error", stdout_buf.getvalue())
            self.assertNotIn("::warning", stdout_buf.getvalue())
            self.assertFalse(os.path.exists(write_baseline_path))

            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("`SKIPPED (upstream benchmark step outcome: failure)`", summary)
            self.assertIn("`SuiteA` | `metric_present`", summary)
            self.assertNotIn("metric_missing", summary)
            self.assertNotIn("**MISSING**", summary)
            self.assertNotIn("Hard Regressions & Missing Benchmarks", summary)
            self.assertNotIn("Refreshed baseline candidate written to:", summary)

    def test_step_outcome_success_and_omitted_keep_strict_failure_behavior(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "partial-reports")
            baseline_path = os.path.join(tmp, "baseline.json")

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
                            "median": 10.0,
                            "p95": 12.0,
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
                            "median": 5.0,
                            "p95": 6.0,
                        }
                    ],
                ),
            )

            for label, extra_args in (
                ("omitted", []),
                ("success", ["--step-outcome", "success"]),
            ):
                with self.subTest(step_outcome=label):
                    summary_path = os.path.join(tmp, f"summary-{label}.md")
                    stdout_buf = io.StringIO()
                    with mock.patch.object(sys, "stdout", stdout_buf):
                        rc = report_benchmarks.main([
                            "--results-dir", report_dir,
                            "--baseline", baseline_path,
                            "--summary-file", summary_path,
                            *extra_args,
                        ])
                    self.assertEqual(rc, 1)
                    self.assertIn("::error title=SuiteB%3A%3Ametric_missing::", stdout_buf.getvalue())
                    with open(summary_path, encoding="utf-8") as fh:
                        summary = fh.read()
                    self.assertIn("**Status:** `FAILED", summary)
                    self.assertIn("**MISSING**", summary)

    def test_validate_baseline_rejects_sample_count_below_effective_min_samples(self) -> None:
        base_commit = {"sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1", "ref": "main"}
        doc_below_default = {
            "schemaVersion": 1,
            "commit": base_commit,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
            },
            "benchmarks": {
                "SuiteA::metric_a": {
                    "suite": "SuiteA",
                    "metric": "metric_a",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 10,
                    "median": 10.0,
                    "p95": 12.0,
                }
            },
        }
        with self.assertRaisesRegex(ValueError, r"sampleCount \(10\) < effective minSamples \(15\)"):
            report_benchmarks.validate_baseline_document(doc_below_default, require_commit=True)

        # CLI --validate-baseline must also fail with exit code 1.
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, doc_below_default)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", baseline_path])
            self.assertEqual(rc, 1)
            self.assertIn("sampleCount (10) < effective minSamples (15)", stderr_buf.getvalue())

        # Per-entry minSamples override higher than defaults.minSamples is enforced.
        doc_below_entry_override = json.loads(json.dumps(doc_below_default))
        doc_below_entry_override["defaults"]["minSamples"] = 5
        doc_below_entry_override["benchmarks"]["SuiteA::metric_a"]["minSamples"] = 20
        with self.assertRaisesRegex(ValueError, r"sampleCount \(10\) < effective minSamples \(20\)"):
            report_benchmarks.validate_baseline_document(doc_below_entry_override, require_commit=True)

        # Per-entry minSamples override lower than defaults.minSamples allows the entry.
        doc_exempt_entry = json.loads(json.dumps(doc_below_default))
        doc_exempt_entry["benchmarks"]["SuiteA::metric_a"]["minSamples"] = 10
        self.assertIs(
            report_benchmarks.validate_baseline_document(doc_exempt_entry, require_commit=True),
            doc_exempt_entry,
        )

    def test_validate_baseline_rejects_entry_min_samples_below_floor(self) -> None:
        base_doc = {
            "schemaVersion": 1,
            "commit": {"sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 30,
            },
            "benchmarks": {
                "SuiteA::metric_a": {
                    "suite": "SuiteA",
                    "metric": "metric_a",
                    "unit": "bytes",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 0.0,
                    "p95": 0.0,
                    "minSamples": 5,
                }
            },
        }
        # Floor boundary (minSamples == 5) is accepted.
        self.assertIs(
            report_benchmarks.validate_baseline_document(base_doc, require_commit=True),
            base_doc,
        )

        # Sub-floor overrides (1, 3, 4) are rejected even if sampleCount >= minSamples.
        for bad_min_samples in (1, 3, 4):
            with self.subTest(minSamples=bad_min_samples):
                bad_doc = json.loads(json.dumps(base_doc))
                bad_doc["benchmarks"]["SuiteA::metric_a"]["minSamples"] = bad_min_samples
                bad_doc["benchmarks"]["SuiteA::metric_a"]["sampleCount"] = bad_min_samples
                with self.assertRaisesRegex(ValueError, r"invalid minSamples.*>= 5"):
                    report_benchmarks.validate_baseline_document(bad_doc, require_commit=True)

        # CLI --validate-baseline must also fail with exit code 1 on minSamples < 5.
        with tempfile.TemporaryDirectory() as tmp:
            bad_doc = json.loads(json.dumps(base_doc))
            bad_doc["benchmarks"]["SuiteA::metric_a"]["minSamples"] = 3
            bad_doc["benchmarks"]["SuiteA::metric_a"]["sampleCount"] = 3
            baseline_path = os.path.join(tmp, "baseline_sub_floor.json")
            _write_json(baseline_path, bad_doc)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", baseline_path])
            self.assertEqual(rc, 1)
            self.assertIn("invalid minSamples 3 (expected integer >= 5)", stderr_buf.getvalue())

    def test_write_baseline_drops_sub_floor_and_obsolete_min_samples_overrides(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            old_baseline = os.path.join(tmp, "old_baseline.json")
            new_baseline = os.path.join(tmp, "new_baseline.json")
            report_dir = os.path.join(tmp, "reports")
            os.makedirs(report_dir)

            legacy_doc = {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 50.0,
                    "p95SoftThresholdPct": 50.0,
                    "p95HardThresholdPct": 75.0,
                    "minDeltaAbs": 0.05,
                    "minSamples": 30,
                },
                "benchmarks": {
                    "SuiteA::graduated_from_sub_floor": {
                        "suite": "SuiteA",
                        "metric": "graduated_from_sub_floor",
                        "unit": "bytes",
                        "direction": "lower_is_better",
                        "sampleCount": 3,
                        "median": 0.0,
                        "p95": 0.0,
                        "minSamples": 3,
                    },
                    "SuiteA::graduated_from_ten": {
                        "suite": "SuiteA",
                        "metric": "graduated_from_ten",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 10,
                        "median": 5.0,
                        "p95": 6.0,
                        "minSamples": 10,
                    },
                    "SuiteA::still_needs_ten": {
                        "suite": "SuiteA",
                        "metric": "still_needs_ten",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 10,
                        "median": 5.0,
                        "p95": 6.0,
                        "minSamples": 10,
                    },
                    "SuiteA::stricter_forty": {
                        "suite": "SuiteA",
                        "metric": "stricter_forty",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 40,
                        "median": 5.0,
                        "p95": 6.0,
                        "minSamples": 40,
                    },
                },
            }
            records = {
                "SuiteA::graduated_from_sub_floor": {
                    "key": "SuiteA::graduated_from_sub_floor",
                    "suite": "SuiteA",
                    "metric": "graduated_from_sub_floor",
                    "unit": "bytes",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 0.0,
                    "p95": 0.0,
                },
                "SuiteA::graduated_from_ten": {
                    "key": "SuiteA::graduated_from_ten",
                    "suite": "SuiteA",
                    "metric": "graduated_from_ten",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 5.0,
                    "p95": 6.0,
                },
                "SuiteA::still_needs_ten": {
                    "key": "SuiteA::still_needs_ten",
                    "suite": "SuiteA",
                    "metric": "still_needs_ten",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 10,
                    "median": 5.0,
                    "p95": 6.0,
                },
                "SuiteA::stricter_forty": {
                    "key": "SuiteA::stricter_forty",
                    "suite": "SuiteA",
                    "metric": "stricter_forty",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 40,
                    "median": 5.0,
                    "p95": 6.0,
                },
            }
            refreshed_direct = report_benchmarks.build_baseline_document(
                records,
                existing_baseline=legacy_doc,
            )
            self.assertNotIn("minSamples", refreshed_direct["benchmarks"]["SuiteA::graduated_from_sub_floor"])
            self.assertNotIn("minSamples", refreshed_direct["benchmarks"]["SuiteA::graduated_from_ten"])
            self.assertEqual(refreshed_direct["benchmarks"]["SuiteA::still_needs_ten"]["minSamples"], 10)
            self.assertEqual(refreshed_direct["benchmarks"]["SuiteA::stricter_forty"]["minSamples"], 40)
            report_benchmarks.validate_baseline_document(refreshed_direct, source="direct_baseline.json")

            # CLI flow with valid existing baseline (>= 5 floor) drops obsolete lower override on graduation.
            valid_existing = json.loads(json.dumps(legacy_doc))
            valid_existing["benchmarks"]["SuiteA::graduated_from_sub_floor"]["sampleCount"] = 5
            valid_existing["benchmarks"]["SuiteA::graduated_from_sub_floor"]["minSamples"] = 5
            _write_json(old_baseline, valid_existing)
            _write_json(
                os.path.join(report_dir, "SuiteA.json"),
                _suite_envelope("SuiteA", list(records.values())),
            )

            with mock.patch.object(sys, "stdout", io.StringIO()), mock.patch.object(sys, "stderr", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", report_dir,
                    "--baseline", old_baseline,
                    "--write-baseline", new_baseline,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc, 0)
            with open(new_baseline, encoding="utf-8") as fh:
                refreshed = json.load(fh)
            self.assertNotIn("minSamples", refreshed["benchmarks"]["SuiteA::graduated_from_sub_floor"])
            self.assertNotIn("minSamples", refreshed["benchmarks"]["SuiteA::graduated_from_ten"])
            self.assertEqual(refreshed["benchmarks"]["SuiteA::still_needs_ten"]["minSamples"], 10)
            self.assertEqual(refreshed["benchmarks"]["SuiteA::stricter_forty"]["minSamples"], 40)
            report_benchmarks.validate_baseline_document(refreshed, source=new_baseline)

    def test_validate_baseline_workflow_alignment_passes_and_catches_drift(self) -> None:
        workflow_template = """name: Benchmark Baseline Refresh
on:
  workflow_dispatch:
    inputs:
      soft_threshold_pct:
        description: 'Soft'
        required: false
        default: '35'
        type: string
      hard_threshold_pct:
        description: 'Hard'
        required: false
        default: '50'
        type: string
      p95_hard_threshold_pct:
        description: 'P95 hard'
        required: false
        default: '75'
        type: string
      min_samples:
        description: 'Min samples'
        required: false
        default: '15'
        type: string
jobs:
  refresh-baseline:
    runs-on: ubuntu-latest
    steps:
      - name: Generate candidate benchmark baseline JSON
        env:
          SOFT_THRESHOLD_PCT: ${{ inputs.soft_threshold_pct || '35' }}
          HARD_THRESHOLD_PCT: ${{ inputs.hard_threshold_pct || '50' }}
          P95_HARD_THRESHOLD_PCT: ${{ inputs.p95_hard_threshold_pct || '75' }}
          MIN_SAMPLES: ${{ inputs.min_samples || '15' }}
        run: echo ok
  refresh-opensim-baseline:
    runs-on: ubuntu-latest
    steps:
      - name: Aggregate OpenSim
        env:
          SOFT_THRESHOLD_PCT: ${{ inputs.soft_threshold_pct || '35' }}
          HARD_THRESHOLD_PCT: ${{ inputs.hard_threshold_pct || '100' }}
        run: echo ok
"""
        aligned_baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
            },
            "benchmarks": {
                "SuiteA::metric_a": {
                    "suite": "SuiteA",
                    "metric": "metric_a",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 10.0,
                    "p95": 12.0,
                }
            },
        }

        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "benchmark_baseline.json")
            workflow_path = os.path.join(tmp, "benchmark-baseline-refresh.yml")
            _write_json(baseline_path, aligned_baseline)
            with open(workflow_path, "w", encoding="utf-8") as fh:
                fh.write(workflow_template)

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc, 0)
            self.assertIn("aligned with", stdout_buf.getvalue())

            # Modifying a threshold in benchmark_baseline.json causes validation to fail.
            drifted_baseline = json.loads(json.dumps(aligned_baseline))
            drifted_baseline["defaults"]["hardThresholdPct"] = 100.0
            _write_json(baseline_path, drifted_baseline)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("drifted from", stderr_buf.getvalue())
            self.assertIn("hardThresholdPct", stderr_buf.getvalue())

            # Restoring baseline and modifying workflow input default causes validation to fail.
            _write_json(baseline_path, aligned_baseline)
            with open(workflow_path, "w", encoding="utf-8") as fh:
                fh.write(workflow_template.replace("default: '75'", "default: '150'", 1))
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("p95_hard_threshold_pct", stderr_buf.getvalue())

            # Modifying refresh-baseline env fallback also causes validation to fail.
            with open(workflow_path, "w", encoding="utf-8") as fh:
                fh.write(
                    workflow_template.replace(
                        "MIN_SAMPLES: ${{ inputs.min_samples || '15' }}",
                        "MIN_SAMPLES: ${{ inputs.min_samples || '5' }}",
                        1,
                    )
                )
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("MIN_SAMPLES", stderr_buf.getvalue())

    def test_committed_benchmark_baseline_is_valid_and_aligned_with_refresh_workflow(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "benchmark_baseline.json")
        workflow_path = os.path.join(repo_root, ".github", "workflows", "benchmark-baseline-refresh.yml")
        baseline = report_benchmarks.load_baseline(baseline_path, require_commit=True)
        assert baseline is not None
        report_benchmarks.validate_baseline_workflow_alignment(
            baseline,
            workflow_path,
            baseline_source=baseline_path,
        )
        self.assertEqual(baseline["defaults"]["softThresholdPct"], 35.0)
        self.assertEqual(baseline["defaults"]["hardThresholdPct"], 50.0)
        self.assertEqual(baseline["defaults"]["p95SoftThresholdPct"], 50.0)
        self.assertEqual(baseline["defaults"]["p95HardThresholdPct"], 75.0)
        self.assertEqual(baseline["defaults"]["minSamples"], 30)
        self.assertEqual(baseline["defaults"]["maxP95ToMedianRatio"], 4.0)

    def test_committed_opensim_workload_baseline_is_valid_and_aligned_with_refresh_workflow(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_baseline.json")
        workflow_path = os.path.join(repo_root, ".github", "workflows", "opensim-workload-baseline-refresh.yml")
        baseline = report_benchmarks.load_baseline(
            baseline_path,
            require_commit=True,
            require_max_spread=True,
        )
        assert baseline is not None
        report_benchmarks.validate_baseline_workflow_alignment(
            baseline,
            workflow_path,
            baseline_source=baseline_path,
        )
        self.assertEqual(baseline["defaults"]["softThresholdPct"], 35.0)
        self.assertEqual(baseline["defaults"]["hardThresholdPct"], 75.0)
        self.assertEqual(baseline["defaults"]["p95SoftThresholdPct"], 50.0)
        self.assertEqual(baseline["defaults"]["p95HardThresholdPct"], 100.0)
        self.assertEqual(baseline["defaults"]["minDeltaAbs"], 50.0)
        self.assertEqual(baseline["defaults"]["minDeltaAbsByUnit"]["ms"], 50.0)
        self.assertEqual(baseline["defaults"]["minDeltaAbsByUnit"]["MiB"], 2.0)
        self.assertEqual(baseline["defaults"]["minSamples"], 5)
        self.assertEqual(baseline["defaults"]["maxP95ToMedianRatio"], 4.0)

        # Drift in OpenSim defaults must fail alignment against refresh-opensim-baseline.
        drifted = json.loads(json.dumps(baseline))
        drifted["defaults"]["hardThresholdPct"] = 50.0
        with self.assertRaisesRegex(ValueError, r"drifted from.*opensim_hard_threshold_pct|hardThresholdPct"):
            report_benchmarks.validate_baseline_workflow_alignment(
                drifted,
                workflow_path,
                baseline_source=baseline_path,
            )

    def test_validate_baseline_rejects_bimodal_spread_ratio_and_supports_opt_out(self) -> None:
        base_commit = {"sha": "bafe9badf29ab64d635da8c22f3a71fd60d666f1", "ref": "main"}
        valid_doc = {
            "schemaVersion": 1,
            "commit": base_commit,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SuiteA::unimodal": {
                    "suite": "SuiteA",
                    "metric": "unimodal",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 1.0,
                    "p95": 3.5,
                }
            },
        }
        self.assertIs(report_benchmarks.validate_baseline_document(valid_doc, require_commit=True), valid_doc)

        # Bimodal entry (> 4.0x) must fail validation and CLI --validate-baseline.
        bimodal_doc = json.loads(json.dumps(valid_doc))
        bimodal_doc["benchmarks"]["SuiteA::unimodal"]["p95"] = 4.5
        with self.assertRaisesRegex(ValueError, r"bimodal/noisy p95-to-median spread ratio \(4\.50x"):
            report_benchmarks.validate_baseline_document(bimodal_doc, require_commit=True)

        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, bimodal_doc)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", baseline_path])
            self.assertEqual(rc, 1)
            self.assertIn("bimodal/noisy p95-to-median spread ratio", stderr_buf.getvalue())

        # Per-metric maxP95ToMedianRatio override allows justified higher bound.
        override_doc = json.loads(json.dumps(bimodal_doc))
        override_doc["benchmarks"]["SuiteA::unimodal"]["maxP95ToMedianRatio"] = 5.0
        self.assertIs(report_benchmarks.validate_baseline_document(override_doc, require_commit=True), override_doc)

        # Explicit allowBimodalSpread opt-out allows bimodal entry.
        opt_out_doc = json.loads(json.dumps(bimodal_doc))
        opt_out_doc["benchmarks"]["SuiteA::unimodal"]["allowBimodalSpread"] = True
        self.assertIs(report_benchmarks.validate_baseline_document(opt_out_doc, require_commit=True), opt_out_doc)

        # Invalid maxP95ToMedianRatio (<= 1.0) or non-bool allowBimodalSpread must fail.
        bad_default = json.loads(json.dumps(valid_doc))
        bad_default["defaults"]["maxP95ToMedianRatio"] = 1.0
        with self.assertRaisesRegex(ValueError, r"defaults\.maxP95ToMedianRatio .* must be > 1\.0"):
            report_benchmarks.validate_baseline_document(bad_default, require_commit=True)

        bad_opt_out = json.loads(json.dumps(valid_doc))
        bad_opt_out["benchmarks"]["SuiteA::unimodal"]["allowBimodalSpread"] = "yes"
        with self.assertRaisesRegex(ValueError, r"allowBimodalSpread must be a boolean"):
            report_benchmarks.validate_baseline_document(bad_opt_out, require_commit=True)

    def test_compare_against_baseline_warns_on_bimodal_spread_and_preserves_setting_on_write(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SuiteA::tight": {
                    "suite": "SuiteA",
                    "metric": "tight",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 1.0,
                    "p95": 1.5,
                },
                "SuiteA::opted_out": {
                    "suite": "SuiteA",
                    "metric": "opted_out",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 1.0,
                    "p95": 6.0,
                    "allowBimodalSpread": True,
                },
            },
        }
        records = {
            "SuiteA::tight": {
                "key": "SuiteA::tight",
                "suite": "SuiteA",
                "metric": "tight",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 0.3,
                "p95": 1.5,  # 5.0x spread while p95 itself didn't regress
            },
            "SuiteA::opted_out": {
                "key": "SuiteA::opted_out",
                "suite": "SuiteA",
                "metric": "opted_out",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 1.0,
                "p95": 6.0,
            },
            "SuiteA::brand_new_bimodal": {
                "key": "SuiteA::brand_new_bimodal",
                "suite": "SuiteA",
                "metric": "brand_new_bimodal",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 0.5,
                "p95": 5.0,  # 10.0x spread on new metric
            },
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline, in_ci=False)
        self.assertEqual(comp["failures"], [])
        bimodal_warnings = [w for w in comp["warnings"] if w["kind"] == "bimodal_spread"]
        self.assertEqual(
            sorted(w["key"] for w in bimodal_warnings),
            ["SuiteA::brand_new_bimodal", "SuiteA::tight"],
        )
        rows_by_key = {row["key"]: row for row in comp["rows"]}
        self.assertEqual(rows_by_key["SuiteA::tight"]["status"], report_benchmarks.STATUS_WARN)
        self.assertEqual(rows_by_key["SuiteA::opted_out"]["status"], report_benchmarks.STATUS_OK)
        self.assertEqual(rows_by_key["SuiteA::brand_new_bimodal"]["status"], report_benchmarks.STATUS_WARN)

        md = report_benchmarks.render_markdown(comp, [], 1)
        self.assertIn("max p95/median spread `4.00x`", md)

        # build_baseline_document preserves defaults.maxP95ToMedianRatio and per-metric allowBimodalSpread.
        refreshed = report_benchmarks.build_baseline_document(records, existing_baseline=baseline)
        self.assertEqual(refreshed["defaults"]["maxP95ToMedianRatio"], 4.0)
        self.assertEqual(refreshed["defaults"]["minSamples"], 15)
        self.assertTrue(refreshed["benchmarks"]["SuiteA::opted_out"]["allowBimodalSpread"])

    def test_load_baseline_and_cli_reject_duplicate_json_keys(self) -> None:
        dup_json = """
        {
          "schemaVersion": 1,
          "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
          "defaults": {
            "softThresholdPct": 30.0,
            "hardThresholdPct": 75.0,
            "minDeltaAbs": 1.0,
            "minSamples": 5
          },
          "benchmarks": {
            "SuiteA::metric_a": {
              "suite": "SuiteA",
              "metric": "metric_a",
              "unit": "ms",
              "direction": "lower_is_better",
              "sampleCount": 5,
              "median": 10.0,
              "p95": 12.0
            },
            "SuiteA::metric_a": {
              "suite": "SuiteA",
              "metric": "metric_a",
              "unit": "ms",
              "direction": "lower_is_better",
              "sampleCount": 5,
              "median": 20.0,
              "p95": 24.0
            }
          }
        }
        """
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "dup_baseline.json")
            with open(bad_path, "w", encoding="utf-8") as fh:
                fh.write(dup_json)
            with self.assertRaises(ValueError) as ctx:
                report_benchmarks.load_baseline(bad_path, require_commit=True)
            self.assertIn("Duplicate JSON key", str(ctx.exception))
            self.assertIn("SuiteA::metric_a", str(ctx.exception))

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("Duplicate JSON key", stderr_buf.getvalue())

    def test_checked_in_macrobenchmark_baseline_strict_invariants(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "macrobenchmark_baseline.json")
        baseline = report_benchmarks.load_baseline(baseline_path, require_commit=True)
        assert baseline is not None
        defaults = baseline["defaults"]
        self.assertLess(defaults["hardThresholdPct"], 90.0)
        self.assertLess(defaults["p95HardThresholdPct"], 140.0)
        for key, entry in baseline["benchmarks"].items():
            self.assertFalse(
                entry.get("allowUncappedNoiseFloor", False),
                f"{key} must not set allowUncappedNoiseFloor=true",
            )
        gles_dense = baseline["benchmarks"][
            "FrameTimingBenchmark::viewportGlesDensePbrFrameTiming.frameDurationCpuMs.P50"
        ]
        self.assertEqual(gles_dense.get("tier"), "pr")

    def test_bounded_noise_floor_cap_prevents_400_pct_regression_hiding(self) -> None:
        # Even if allowUncappedNoiseFloor is true, a 400% regression on a small-median metric is caught.
        records = {
            "FrameTimingBenchmark::loginScreenFrameTiming.frameOverrunMs.P50": {
                "key": "FrameTimingBenchmark::loginScreenFrameTiming.frameOverrunMs.P50",
                "suite": "FrameTimingBenchmark",
                "metric": "loginScreenFrameTiming.frameOverrunMs.P50",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 120,
                "median": 10.0,  # +400% vs 2.0
                "p95": 28.0,
            }
        }
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
            "defaults": {"softThresholdPct": 30.0, "hardThresholdPct": 75.0, "minDeltaAbs": 10.0},
            "benchmarks": {
                "FrameTimingBenchmark::loginScreenFrameTiming.frameOverrunMs.P50": {
                    "suite": "FrameTimingBenchmark",
                    "metric": "loginScreenFrameTiming.frameOverrunMs.P50",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 120,
                    "median": 2.0,
                    "p95": 28.0,
                    "minDeltaAbs": 9.0,
                    "allowUncappedNoiseFloor": True,
                }
            },
        }
        comp = report_benchmarks.compare_against_baseline(records, baseline)
        self.assertEqual(len(comp["failures"]), 1)
        self.assertEqual(comp["failures"][0]["kind"], "regression")

    def test_cpu_only_fallback_requires_renderer_trace_metrics_on_viewport_benchmarks(self) -> None:
        def _payload(*, name: str, include_renderer_traces: bool, cpu_fallback: bool) -> dict:
            sampled: dict[str, object] = {
                "frameDurationCpuMs": {
                    "P50": 50.0,
                    "P95": 90.0,
                    "P99": 120.0,
                    "runs": [[45.0, 50.0, 90.0, 120.0]] * 5,
                },
                "frameOverrunMs": {
                    "P50": 33.3,
                    "P95": 73.3,
                    "P99": 103.3,
                    "runs": [[28.3, 33.3, 73.3, 103.3]] * 5,
                },
            }
            if include_renderer_traces:
                sampled["rendererFrameDurationMs"] = {
                    "P50": 42.0,
                    "P95": 80.0,
                    "P99": 105.0,
                    "runs": [[38.0, 42.0, 80.0, 105.0]] * 5,
                }
                sampled["rendererRenderDurationMs"] = {
                    "P50": 30.0,
                    "P95": 60.0,
                    "P99": 80.0,
                    "runs": [[26.0, 30.0, 60.0, 80.0]] * 5,
                }
                sampled["rendererGpuSubmitSwapDurationMs"] = {
                    "P50": 10.0,
                    "P95": 18.0,
                    "P99": 25.0,
                    "runs": [[8.0, 10.0, 18.0, 25.0]] * 5,
                }
            fallback_val = 1.0 if cpu_fallback else 0.0
            gpu_val = 0.0 if cpu_fallback else 1.0
            return {
                "benchmarks": [
                    {
                        "name": name,
                        "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                        "repeatIterations": 5,
                        "metrics": {
                            "frameTimingCpuFallback": {
                                "minimum": fallback_val,
                                "median": fallback_val,
                                "maximum": fallback_val,
                                "runs": [fallback_val] * 5,
                            },
                            "frameTimingGpuBacked": {
                                "minimum": gpu_val,
                                "median": gpu_val,
                                "maximum": gpu_val,
                                "runs": [gpu_val] * 5,
                            },
                        },
                        "sampledMetrics": sampled,
                    }
                ]
            }

        with tempfile.TemporaryDirectory() as tmp:
            # 1) Viewport benchmark in cpu_only_fallback WITHOUT renderer traces -> FAIL
            missing_dir = os.path.join(tmp, "missing_traces")
            _write_json(
                os.path.join(missing_dir, "benchmarkData.json"),
                _payload(name="viewportGlesDensePbrFrameTiming", include_renderer_traces=False, cpu_fallback=True),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_missing = report_benchmarks.main([
                    "--results-dir", missing_dir,
                    "--summary-file", os.path.join(tmp, "missing.md"),
                ])
            self.assertEqual(rc_missing, 1)

            # 2) Viewport benchmark in cpu_only_fallback WITH renderer traces -> PASS
            present_dir = os.path.join(tmp, "present_traces")
            _write_json(
                os.path.join(present_dir, "benchmarkData.json"),
                _payload(name="viewportGlesDensePbrFrameTiming", include_renderer_traces=True, cpu_fallback=True),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_present = report_benchmarks.main([
                    "--results-dir", present_dir,
                    "--summary-file", os.path.join(tmp, "present.md"),
                ])
            self.assertEqual(rc_present, 0)

            # 3) Non-viewport login benchmark in cpu_only_fallback without renderer traces -> PASS
            login_dir = os.path.join(tmp, "login_only")
            _write_json(
                os.path.join(login_dir, "benchmarkData.json"),
                _payload(name="loginScreenFrameTiming", include_renderer_traces=False, cpu_fallback=True),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_login = report_benchmarks.main([
                    "--results-dir", login_dir,
                    "--summary-file", os.path.join(tmp, "login.md"),
                ])
            self.assertEqual(rc_login, 0)

            # 4) --require-gpu-backed rejects cpu_only_fallback even when renderer traces are present
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_gpu_fail = report_benchmarks.main([
                    "--results-dir", present_dir,
                    "--require-gpu-backed",
                    "--summary-file", os.path.join(tmp, "gpu_fail.md"),
                ])
            self.assertEqual(rc_gpu_fail, 1)

            # 5) --require-gpu-backed passes when SurfaceFlinger FrameTimeline is active
            gpu_dir = os.path.join(tmp, "gpu_backed")
            _write_json(
                os.path.join(gpu_dir, "benchmarkData.json"),
                _payload(name="viewportGlesDensePbrFrameTiming", include_renderer_traces=False, cpu_fallback=False),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_gpu_pass = report_benchmarks.main([
                    "--results-dir", gpu_dir,
                    "--require-gpu-backed",
                    "--summary-file", os.path.join(tmp, "gpu_pass.md"),
                ])
            self.assertEqual(rc_gpu_pass, 0)

    def test_fail_on_new_blocks_unbaselined_metrics_and_skips_p95_rerun(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "d3ba3f165de8c285d478855f0c44e4a6cd09665f", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
            },
            "benchmarks": {
                "J2kDecoderBenchmarkTest::decode_128x128_rgba_full": {
                    "suite": "J2kDecoderBenchmarkTest",
                    "metric": "decode_128x128_rgba_full",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 30.0,
                    "p95": 36.0,
                }
            },
        }
        report = _suite_envelope(
            "J2kDecoderBenchmarkTest",
            [
                {
                    "metric": "decode_128x128_rgba_full",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 30.5,
                    "p95": 36.5,
                },
                {
                    "metric": "decode_1024x1024_rgba_full",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 512.0,
                    "p95": 540.0,
                },
            ],
        )
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            report_path = os.path.join(results_dir, "J2kDecoderBenchmarkTest.json")
            rerun_path = os.path.join(tmp, "p95_rerun.txt")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, baseline)
            _write_json(report_path, report)

            # Default behavior (without --fail-on-new) keeps STATUS_NEW non-failing.
            stdout_default = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_default):
                rc_default = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_default, 0)

            # With --fail-on-new, the unbaselined metric fails hard and does not trigger a p95 rerun.
            stdout_strict = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_strict):
                rc_strict = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--write-p95-rerun-suites", rerun_path,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_strict, 1)
            self.assertIn(
                "::error title=J2kDecoderBenchmarkTest%3A%3Adecode_1024x1024_rgba_full::",
                stdout_strict.getvalue(),
            )
            self.assertIn(
                "Unbaselined benchmark metric J2kDecoderBenchmarkTest::decode_1024x1024_rgba_full",
                stdout_strict.getvalue(),
            )
            with open(rerun_path, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

            # Once the metric is added to the baseline, --fail-on-new exits 0.
            baseline["benchmarks"]["J2kDecoderBenchmarkTest::decode_1024x1024_rgba_full"] = {
                "suite": "J2kDecoderBenchmarkTest",
                "metric": "decode_1024x1024_rgba_full",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 15,
                "median": 510.0,
                "p95": 545.0,
            }
            _write_json(baseline_path, baseline)
            stdout_ok = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_ok):
                rc_ok = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_ok, 0)

    def test_fail_on_new_keeps_fail_status_when_samples_are_also_insufficient(self) -> None:
        records = {
            "SuiteX::new_metric": {
                "suite": "SuiteX",
                "metric": "new_metric",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 3,
                "median": 12.0,
                "p95": 15.0,
            }
        }
        baseline = {
            "schemaVersion": 1,
            "defaults": {"minSamples": 15},
            "benchmarks": {},
        }
        comparison = report_benchmarks.compare_against_baseline(
            records,
            baseline,
            in_ci=False,
            fail_on_new=True,
        )
        self.assertEqual(len(comparison["rows"]), 1)
        self.assertEqual(comparison["rows"][0]["status"], report_benchmarks.STATUS_FAIL)
        self.assertEqual([f["kind"] for f in comparison["failures"]], ["unbaselined"])
        self.assertEqual([w["kind"] for w in comparison["warnings"]], ["insufficient_samples"])

    def test_run_provenance_recording_and_validation(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            _write_json(
                os.path.join(results_dir, "SampleSuite.json"),
                _suite_envelope(
                    "SampleSuite",
                    [
                        {
                            "metric": "metric_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 15,
                            "median": 10.0,
                            "p95": 12.0,
                        }
                    ],
                ),
            )
            out_path = os.path.join(tmp, "candidate.json")
            with mock.patch.dict(
                os.environ,
                {
                    "GITHUB_SHA": "0123456789abcdef0123456789abcdef01234567",
                    "GITHUB_REF_NAME": "main",
                },
                clear=False,
            ), mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--write-baseline", out_path,
                    "--provenance-workflow", "Benchmark Baseline Refresh",
                    "--provenance-run-id", "24681012",
                    "--max-p95-to-median-ratio", "4.0",
                ])
            self.assertEqual(rc, 0)
            with open(out_path, encoding="utf-8") as fh:
                doc = json.load(fh)
            self.assertEqual(doc["commit"]["sha"], "0123456789abcdef0123456789abcdef01234567")
            self.assertEqual(doc["commit"]["ref"], "main")
            self.assertEqual(doc["commit"]["workflow"], "Benchmark Baseline Refresh")
            self.assertEqual(doc["commit"]["runId"], "24681012")

            with mock.patch.object(sys, "stdout", io.StringIO()):
                self.assertEqual(
                    report_benchmarks.main([
                        "--validate-baseline", out_path,
                        "--require-commit",
                        "--require-run-provenance",
                        "--require-max-spread",
                    ]),
                    0,
                )

            # refs/heads/main is also accepted as a main-branch provenance ref.
            full_ref_doc = json.loads(json.dumps(doc))
            full_ref_doc["commit"]["ref"] = "refs/heads/main"
            full_ref_path = os.path.join(tmp, "full_ref.json")
            _write_json(full_ref_path, full_ref_doc)
            with mock.patch.object(sys, "stdout", io.StringIO()):
                self.assertEqual(
                    report_benchmarks.main([
                        "--validate-baseline", full_ref_path,
                        "--require-commit",
                        "--require-run-provenance",
                        "--require-max-spread",
                    ]),
                    0,
                )

            # Feature-branch, unknown, or missing commit.ref fails --require-run-provenance.
            for bad_ref in ("stitch/feature-branch", "unknown", "", None):
                bad_ref_doc = json.loads(json.dumps(doc))
                if bad_ref is None:
                    bad_ref_doc["commit"].pop("ref", None)
                else:
                    bad_ref_doc["commit"]["ref"] = bad_ref
                bad_ref_path = os.path.join(tmp, f"bad_ref_{bad_ref or 'missing'}.json".replace("/", "_"))
                _write_json(bad_ref_path, bad_ref_doc)
                stderr_buf = io.StringIO()
                with mock.patch.object(sys, "stderr", stderr_buf):
                    self.assertEqual(
                        report_benchmarks.main([
                            "--validate-baseline", bad_ref_path,
                            "--require-commit",
                            "--require-run-provenance",
                        ]),
                        1,
                    )
                self.assertIn("commit.ref", stderr_buf.getvalue())

            # Missing workflow fails --require-run-provenance.
            no_wf = json.loads(json.dumps(doc))
            del no_wf["commit"]["workflow"]
            no_wf_path = os.path.join(tmp, "no_wf.json")
            _write_json(no_wf_path, no_wf)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                self.assertEqual(
                    report_benchmarks.main([
                        "--validate-baseline", no_wf_path,
                        "--require-commit",
                        "--require-run-provenance",
                    ]),
                    1,
                )
            self.assertIn("commit.workflow", stderr_buf.getvalue())

            # Invalid runId fails validation even without --require-run-provenance.
            bad_run = json.loads(json.dumps(doc))
            bad_run["commit"]["runId"] = "abc"
            bad_run_path = os.path.join(tmp, "bad_run.json")
            _write_json(bad_run_path, bad_run)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                self.assertEqual(
                    report_benchmarks.main(["--validate-baseline", bad_run_path]),
                    1,
                )
            self.assertIn("commit.runId", stderr_buf.getvalue())

    def test_committed_macrobenchmark_baseline_validates_with_strict_spread_and_workflow_alignment(self) -> None:
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        macro_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json")
        macro_workflow = os.path.join(
            repo_root, ".github", "workflows", "macrobenchmark-baseline-refresh.yml"
        )
        with mock.patch.object(sys, "stdout", io.StringIO()):
            rc = report_benchmarks.main([
                "--validate-baseline", macro_baseline,
                "--require-commit",
                "--require-max-spread",
                "--check-refresh-workflow", macro_workflow,
            ])
        self.assertEqual(rc, 0)

        # Drift in defaults (including minSamples) is rejected.
        with tempfile.TemporaryDirectory() as tmp:
            with open(macro_baseline, encoding="utf-8") as fh:
                drifted = json.load(fh)
            drifted["defaults"]["hardThresholdPct"] = 999.0
            drifted_path = os.path.join(tmp, "drifted_macro.json")
            _write_json(drifted_path, drifted)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_drift = report_benchmarks.main([
                    "--validate-baseline", drifted_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--check-refresh-workflow", macro_workflow,
                ])
            self.assertEqual(rc_drift, 1)
            self.assertIn("defaults.hardThresholdPct", stderr_buf.getvalue())

            with open(macro_baseline, encoding="utf-8") as fh:
                drifted_samples = json.load(fh)
            drifted_samples["defaults"]["minSamples"] = 3
            drifted_samples_path = os.path.join(tmp, "drifted_macro_samples.json")
            _write_json(drifted_samples_path, drifted_samples)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_samples_drift = report_benchmarks.main([
                    "--validate-baseline", drifted_samples_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--check-refresh-workflow", macro_workflow,
                ])
            self.assertEqual(rc_samples_drift, 1)
            self.assertIn("defaults.minSamples", stderr_buf.getvalue())

    def test_no_fail_on_regression_ignores_regressions_but_fails_on_missing_and_missing_renderer_traces(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline = {
                "schemaVersion": 1,
                "commit": {
                    "sha": "0123456789abcdef0123456789abcdef01234567",
                    "ref": "refs/heads/main",
                },
                "defaults": {
                    "softThresholdPct": 20.0,
                    "hardThresholdPct": 50.0,
                    "p95SoftThresholdPct": 30.0,
                    "p95HardThresholdPct": 60.0,
                    "minDeltaAbs": 1.0,
                    "minSamples": 5,
                },
                "benchmarks": {
                    "StartupBenchmark::startupCold.timeToInitialDisplayMs": {
                        "suite": "StartupBenchmark",
                        "metric": "startupCold.timeToInitialDisplayMs",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": 100.0,
                        "p95": 120.0,
                    },
                },
            }
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, baseline)

            # 1) Pure median + p95 regression exits 0 with --no-fail-on-regression.
            reg_dir = os.path.join(tmp, "pure_regression")
            _write_json(
                os.path.join(reg_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "name": "startupCold",
                            "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                            "repeatIterations": 5,
                            "metrics": {
                                "timeToInitialDisplayMs": {
                                    "minimum": 220.0,
                                    "median": 250.0,
                                    "maximum": 300.0,
                                    "runs": [220.0, 240.0, 250.0, 280.0, 300.0],
                                }
                            },
                        }
                    ]
                },
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_reg = report_benchmarks.main([
                    "--results-dir", reg_dir,
                    "--baseline", baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_reg, 0)

            # 2) Missing baseline benchmark exits 1 even with --no-fail-on-regression.
            missing_bench_dir = os.path.join(tmp, "missing_benchmark")
            _write_json(
                os.path.join(missing_bench_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "name": "startupWarm",
                            "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                            "repeatIterations": 5,
                            "metrics": {
                                "timeToInitialDisplayMs": {
                                    "minimum": 50.0,
                                    "median": 55.0,
                                    "maximum": 60.0,
                                    "runs": [50.0, 52.0, 55.0, 58.0, 60.0],
                                }
                            },
                        }
                    ]
                },
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_missing = report_benchmarks.main([
                    "--results-dir", missing_bench_dir,
                    "--baseline", baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_missing, 1)

            # 3) Missing renderer trace metrics under CPU-only fallback exits 1 even with --no-fail-on-regression.
            missing_traces_dir = os.path.join(tmp, "missing_renderer_traces")
            _write_json(
                os.path.join(missing_traces_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "name": "viewportGlesDensePbrFrameTiming",
                            "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                            "repeatIterations": 5,
                            "metrics": {
                                "frameTimingCpuFallback": {
                                    "minimum": 1.0,
                                    "median": 1.0,
                                    "maximum": 1.0,
                                    "runs": [1.0] * 5,
                                },
                                "frameTimingGpuBacked": {
                                    "minimum": 0.0,
                                    "median": 0.0,
                                    "maximum": 0.0,
                                    "runs": [0.0] * 5,
                                },
                            },
                            "sampledMetrics": {
                                "frameDurationCpuMs": {
                                    "P50": 50.0,
                                    "P95": 90.0,
                                    "P99": 120.0,
                                    "runs": [[45.0, 50.0, 90.0, 120.0]] * 5,
                                },
                            },
                        }
                    ]
                },
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_traces = report_benchmarks.main([
                    "--results-dir", missing_traces_dir,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_traces, 1)

    def test_validate_baseline_rejects_copied_avatar_prefetch_placeholder(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline = {
                "schemaVersion": 1,
                "commit": {
                    "sha": "0123456789abcdef0123456789abcdef01234567",
                    "ref": "main",
                },
                "defaults": {
                    "softThresholdPct": 15.0,
                    "hardThresholdPct": 40.0,
                    "minDeltaAbs": 0.1,
                    "maxP95ToMedianRatio": 4.0,
                },
                "benchmarks": {
                    "AvatarPrefetchBenchmarkTest::dense_15k_prefetch_pass": {
                        "suite": "AvatarPrefetchBenchmarkTest",
                        "metric": "dense_15k_prefetch_pass",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 15,
                        "median": 12.34,
                        "p95": 15.67,
                    },
                    "AvatarPrefetchBenchmarkTest::sparse_prefetch_pass": {
                        "suite": "AvatarPrefetchBenchmarkTest",
                        "metric": "sparse_prefetch_pass",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 15,
                        "median": 12.34,
                        "p95": 15.67,
                    },
                },
            }
            bad_path = os.path.join(tmp, "copied_prefetch.json")
            _write_json(bad_path, baseline)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("identical copied (median, p95)", stderr_buf.getvalue())

    def test_check_suites_root_fails_when_benchmark_suite_omits_benchmark_reporter(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_file = os.path.join(
                tmp,
                "world",
                "src",
                "benchmarkTest",
                "kotlin",
                "app",
                "linkpoint",
                "SilentBenchmarkTest.kt",
            )
            os.makedirs(os.path.dirname(suite_file), exist_ok=True)
            with open(suite_file, "w", encoding="utf-8") as fh:
                fh.write("class SilentBenchmarkTest { fun run() { println(\"no reporter\") } }\n")

            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
                    "defaults": {
                        "softThresholdPct": 35.0,
                        "hardThresholdPct": 50.0,
                        "minDeltaAbs": 0.05,
                        "maxP95ToMedianRatio": 4.0,
                    },
                    "benchmarks": {
                        "SilentBenchmarkTest::metric": {
                            "suite": "SilentBenchmarkTest",
                            "metric": "metric",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 15,
                            "median": 1.0,
                            "p95": 1.2,
                        }
                    },
                },
            )

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main([
                    "--validate-baseline",
                    baseline_path,
                    "--check-suites-root",
                    tmp,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("SilentBenchmarkTest", stderr_buf.getvalue())
            self.assertIn("BenchmarkReporter.record*", stderr_buf.getvalue())

    def test_check_suites_root_fails_when_discovered_suite_has_no_json_report_or_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_a = os.path.join(
                tmp, "core", "src", "benchmarkTest", "kotlin", "SuiteABenchmarkTest.kt"
            )
            suite_b = os.path.join(
                tmp, "viewer-data", "src", "benchmarkTest", "kotlin", "SuiteBBenchmarkTest.kt"
            )
            for path in (suite_a, suite_b):
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as fh:
                    fh.write(
                        "import app.linkpoint.benchmark.BenchmarkReporter\n"
                        "fun run() { BenchmarkReporter.recordNanos(\"s\", \"m\", longArrayOf(1L)) }\n"
                    )

            report_dir = os.path.join(tmp, "reports")
            _write_json(
                os.path.join(report_dir, "SuiteABenchmarkTest.json"),
                _suite_envelope(
                    "SuiteABenchmarkTest",
                    [
                        {
                            "metric": "op_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 15,
                            "median": 2.0,
                            "p95": 2.4,
                        }
                    ],
                ),
            )
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
                    "defaults": {
                        "softThresholdPct": 35.0,
                        "hardThresholdPct": 50.0,
                        "minDeltaAbs": 0.05,
                        "maxP95ToMedianRatio": 4.0,
                    },
                    "benchmarks": {
                        "SuiteABenchmarkTest::op_a": {
                            "suite": "SuiteABenchmarkTest",
                            "metric": "op_a",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 15,
                            "median": 2.0,
                            "p95": 2.4,
                        }
                    },
                },
            )

            # Validate baseline fails because SuiteBBenchmarkTest is missing from baseline
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_val = report_benchmarks.main([
                    "--validate-baseline",
                    baseline_path,
                    "--check-suites-root",
                    tmp,
                ])
            self.assertEqual(rc_val, 1)
            self.assertIn("SuiteBBenchmarkTest", stderr_buf.getvalue())

            # Compare mode fails because SuiteBBenchmarkTest produced no JSON report
            stdout_buf = io.StringIO()
            stderr_cmp = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf), mock.patch.object(
                sys, "stderr", stderr_cmp
            ):
                rc_cmp = report_benchmarks.main([
                    "--results-dir",
                    report_dir,
                    "--baseline",
                    baseline_path,
                    "--check-suites-root",
                    tmp,
                ])
            self.assertEqual(rc_cmp, 1)
            self.assertIn("SuiteBBenchmarkTest", stdout_buf.getvalue() + stderr_cmp.getvalue())

    def test_committed_physical_macrobenchmark_baseline_validates_and_covers_vulkan_and_gles(self) -> None:
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        physical_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline_physical.json")
        emulator_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json")

        with mock.patch.object(sys, "stdout", io.StringIO()):
            rc = report_benchmarks.main([
                "--validate-baseline", physical_baseline,
                "--require-commit",
                "--require-max-spread",
            ])
        self.assertEqual(rc, 0)

        with open(physical_baseline, encoding="utf-8") as fh:
            physical = json.load(fh)
        with open(emulator_baseline, encoding="utf-8") as fh:
            emulator = json.load(fh)

        self.assertLess(physical["defaults"]["softThresholdPct"], emulator["defaults"]["softThresholdPct"])
        self.assertLess(physical["defaults"]["hardThresholdPct"], emulator["defaults"]["hardThresholdPct"])
        self.assertLess(physical["defaults"]["p95HardThresholdPct"], emulator["defaults"]["p95HardThresholdPct"])

        benchmarks = physical["benchmarks"]
        expected_workloads = [
            "Local",
            "DensePbr",
            "SparseBaseline",
            "CrowdedAvatars",
            "TeleportChurn",
        ]
        for backend_prefix in ("viewportFilament", "viewportFilamentVulkan", "viewportGles"):
            for workload in expected_workloads:
                p50_key = f"FrameTimingBenchmark::{backend_prefix}{workload}FrameTiming.frameDurationCpuMs.P50"
                self.assertIn(p50_key, benchmarks)
                self.assertLessEqual(
                    benchmarks[p50_key]["median"],
                    16.6,
                    f"{p50_key} median should fit 16.6 ms physical 60 fps frame budget",
                )

    def test_physical_baseline_evaluates_vulkan_and_gles_macrobenchmark_reports(self) -> None:
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        physical_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline_physical.json")
        with open(physical_baseline, encoding="utf-8") as fh:
            baseline_data = json.load(fh)

        with tempfile.TemporaryDirectory() as tmp:
            # Build a synthetic Jetpack Macrobenchmark benchmarkData.json matching all baseline cases.
            startup_entries = []
            frame_cases: dict[str, dict[str, dict[str, float]]] = {}
            for entry in baseline_data["benchmarks"].values():
                suite = entry["suite"]
                metric = entry["metric"]
                if suite == "StartupBenchmark":
                    case_name, metric_name = metric.split(".", 1)
                    startup_entries.append((case_name, metric_name, entry["median"]))
                elif suite == "FrameTimingBenchmark":
                    case_name, metric_name, pct = metric.split(".")
                    frame_cases.setdefault(case_name, {}).setdefault(metric_name, {})[pct] = entry["median"]

            benchmarks_payload = []
            startup_by_case: dict[str, dict[str, float]] = {}
            for case_name, metric_name, med in startup_entries:
                startup_by_case.setdefault(case_name, {})[metric_name] = med
            for case_name, metrics_map in startup_by_case.items():
                benchmarks_payload.append({
                    "name": case_name,
                    "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                    "metrics": {
                        m_name: {
                            "minimum": val * 0.9,
                            "maximum": val * 1.1,
                            "median": val,
                            "runs": [val] * 5,
                        }
                        for m_name, val in metrics_map.items()
                    },
                })
            for case_name, metrics_map in frame_cases.items():
                sampled_metrics = {}
                for m_name, pcts in metrics_map.items():
                    p50 = pcts["P50"]
                    p95 = pcts["P95"]
                    p99 = pcts["P99"]
                    sampled_metrics[m_name] = {
                        "P50": p50,
                        "P90": (p50 + p95) / 2.0,
                        "P95": p95,
                        "P99": p99,
                        "runs": [[p50] * 114 + [p95] * 4 + [p99] * 2],
                    }
                benchmarks_payload.append({
                    "name": case_name,
                    "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                    "metrics": {
                        "frameTimingGpuBacked": {
                            "minimum": 1.0,
                            "maximum": 1.0,
                            "median": 1.0,
                            "runs": [1.0] * 5,
                        },
                        "frameTimingCpuFallback": {
                            "minimum": 0.0,
                            "maximum": 0.0,
                            "median": 0.0,
                            "runs": [0.0] * 5,
                        },
                    },
                    "sampledMetrics": sampled_metrics,
                })

            report_path = os.path.join(tmp, "physical-benchmarkData.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(report_path, {"benchmarks": benchmarks_payload})

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--title", "Physical Lab Test",
                    "--results", report_path,
                    "--baseline", physical_baseline,
                    "--tier", "full",
                    "--require-gpu-backed",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)

            # Introduce a hard regression on a Vulkan metric and verify failure.
            for item in benchmarks_payload:
                if item["name"] == "viewportFilamentVulkanDensePbrFrameTiming":
                    item["sampledMetrics"]["frameDurationCpuMs"]["P50"] = 25.0
                    item["sampledMetrics"]["frameDurationCpuMs"]["runs"] = [[25.0] * 120]
            regressed_path = os.path.join(tmp, "physical-regressed-benchmarkData.json")
            _write_json(regressed_path, {"benchmarks": benchmarks_payload})

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc_reg = report_benchmarks.main([
                    "--title", "Physical Lab Regression Test",
                    "--results", regressed_path,
                    "--baseline", physical_baseline,
                    "--tier", "full",
                    "--require-gpu-backed",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_reg, 1)
            self.assertIn("viewportFilamentVulkanDensePbrFrameTiming", stdout_buf.getvalue())

    def test_physical_device_lab_workflow_security_and_arm64_contracts(self) -> None:
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "physical-device-lab.yml")
        with open(workflow_path, encoding="utf-8") as fh:
            text = fh.read()
        self.assertIn("schedule:", text)
        self.assertIn("workflow_dispatch:", text)
        self.assertNotIn("pull_request:", text)
        self.assertNotIn("pull_request_target:", text)
        self.assertIn("-Plinkpoint.debugAbis=arm64-v8a", text)
        self.assertIn("-Plinkpoint.benchmarkAbis=arm64-v8a", text)
        self.assertIn("--dependency-verification=strict", text)
        self.assertIn("linkpoint.requireHardwareVulkan=true", text)
        self.assertIn("tools/ci/macrobenchmark_baseline_physical.json", text)
        self.assertIn("pss_soak_baseline_physical_candidate.json", text)
        self.assertIn("thermal_stability_baseline_physical_candidate.json", text)
        self.assertIn("refresh_baselines:", text)
        self.assertIn("--no-fail-on-regression", text)
        self.assertIn("tools/ci/device_baseline_ratchet.json", text)
        self.assertIn("physicalMacrobenchmarkFailOnNew", text)
        self.assertIn("BENCHMARK_ARGS+=(--fail-on-new)", text)
        self.assertIn("--check-refresh-workflow .github/workflows/physical-device-lab.yml", text)
        self.assertIn("tools/ci/report_benchmarks.py", text)
        self.assertIn("tools/ci/report_junit.py", text)
        # Hardened job separation, environment isolation, input validation, and OIDC credential shredding.
        for job_id in (
            "ftl-preflight:",
            "build-instrumentation-apks:",
            "build-benchmark-apks:",
            "ftl-instrumentation:",
            "ftl-macrobenchmark:",
            "ftl-baseline-profile:",
            "report-instrumentation:",
            "report-macrobenchmark:",
        ):
            self.assertIn(job_id, text)
        self.assertIn("ftl_configured", text)
        self.assertIn("needs.ftl-preflight.outputs.ftl_configured == 'true'", text)
        self.assertIn("docs/PHYSICAL-DEVICE-LAB.md", text)
        self.assertIn("environment: physical-device-lab", text)
        self.assertIn("github.ref == 'refs/heads/main'", text)
        self.assertNotIn("github.event_name == 'workflow_dispatch' || github.ref == 'refs/heads/main'", text)
        self.assertIn("^[a-zA-Z0-9._-]{1,64}$", text)
        self.assertIn("^[0-9]{2,3}$", text)
        self.assertIn("^([1-9]|[1-3][0-9]|4[0-5])m$", text)
        self.assertIn("umask 077", text)
        self.assertIn("shred -u -z -n 3", text)
        self.assertIn("actions/download-artifact@", text)

    def test_physical_device_lab_preflight_script_behavior(self) -> None:
        import subprocess

        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "physical-device-lab.yml")
        ruby_cmd = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts wf.dig("jobs", "ftl-preflight", "steps", 0, "run")'
        )
        script = subprocess.run(
            ["ruby", "-e", ruby_cmd, workflow_path],
            capture_output=True,
            text=True,
            check=True,
        ).stdout
        self.assertIn("ftl_configured=", script)

        def _run_preflight(event_name: str, extra_env: dict[str, str]) -> tuple[subprocess.CompletedProcess[str], str, str]:
            with tempfile.TemporaryDirectory() as tmp:
                out_path = os.path.join(tmp, "github_output.txt")
                sum_path = os.path.join(tmp, "github_summary.md")
                open(out_path, "w", encoding="utf-8").close()
                open(sum_path, "w", encoding="utf-8").close()
                env = {
                    "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
                    "EVENT_NAME": event_name,
                    "GITHUB_OUTPUT": out_path,
                    "GITHUB_STEP_SUMMARY": sum_path,
                    "GCP_WORKLOAD_IDENTITY_PROVIDER": "",
                    "GCP_SERVICE_ACCOUNT": "",
                    "GCP_PROJECT_ID": "",
                    "FTL_RESULTS_BUCKET": "",
                    **extra_env,
                }
                proc = subprocess.run(["bash", "-c", script], env=env, capture_output=True, text=True)
                with open(out_path, encoding="utf-8") as fh:
                    gh_out = fh.read()
                with open(sum_path, encoding="utf-8") as fh:
                    gh_sum = fh.read()
                return proc, gh_out, gh_sum

        # 1. Schedule with missing config: fails fast with ::error:: and ftl_configured=false
        #    so unconfigured scheduled runs do not pass silently green.
        proc, gh_out, gh_sum = _run_preflight("schedule", {})
        self.assertEqual(proc.returncode, 1, msg=f"stderr={proc.stderr}")
        self.assertIn("ftl_configured=false", gh_out)
        self.assertIn("::error::", proc.stdout)
        self.assertIn("tools/ci/provision_physical_device_lab.sh", proc.stdout)
        self.assertIn("docs/PHYSICAL-DEVICE-LAB.md", proc.stdout)
        self.assertIn("./tools/ci/provision_physical_device_lab.sh --project <GCP_PROJECT_ID>", gh_sum)
        self.assertIn("| `secrets.GCP_WORKLOAD_IDENTITY_PROVIDER` | MISSING |", gh_sum)
        self.assertIn("| `secrets.GCP_SERVICE_ACCOUNT` | MISSING |", gh_sum)
        self.assertIn("| `vars/secrets.GCP_PROJECT_ID` | MISSING |", gh_sum)
        self.assertIn("| `vars/secrets.FTL_RESULTS_BUCKET` | MISSING |", gh_sum)

        # 2. Manual workflow_dispatch with missing config (default build_only_if_unconfigured=false):
        #    fails fast with ::error::.
        proc, gh_out, gh_sum = _run_preflight("workflow_dispatch", {"GCP_PROJECT_ID": "proj-123"})
        self.assertEqual(proc.returncode, 1)
        self.assertIn("ftl_configured=false", gh_out)
        self.assertIn("::error::", proc.stdout)
        self.assertIn("| `vars/secrets.GCP_PROJECT_ID` | configured |", gh_sum)
        self.assertIn("| `secrets.GCP_WORKLOAD_IDENTITY_PROVIDER` | MISSING |", gh_sum)
        self.assertNotIn("proj-123", proc.stdout + proc.stderr + gh_out + gh_sum)

        # 2b. Manual workflow_dispatch with build_only_if_unconfigured=true and missing config:
        #     succeeds with warning, ftl_configured=false, allowing APK builds while skipping FTL.
        proc, gh_out, gh_sum = _run_preflight(
            "workflow_dispatch",
            {"BUILD_ONLY_IF_UNCONFIGURED": "true", "GCP_PROJECT_ID": "proj-456"},
        )
        self.assertEqual(proc.returncode, 0, msg=f"stderr={proc.stderr}")
        self.assertIn("ftl_configured=false", gh_out)
        self.assertIn("::warning::", proc.stdout)
        self.assertIn("build_only_if_unconfigured=true", proc.stdout)
        self.assertIn("build_only_if_unconfigured=true", gh_sum)
        self.assertNotIn("::error::", proc.stdout)
        self.assertNotIn("proj-456", proc.stdout + proc.stderr + gh_out + gh_sum)

        # 3. Fully configured: succeeds with ftl_configured=true and never prints secret values.
        secret_vals = {
            "GCP_WORKLOAD_IDENTITY_PROVIDER": "projects/123456/locations/global/workloadIdentityPools/p/providers/g",
            "GCP_SERVICE_ACCOUNT": "ftl-sa@secret-proj.iam.gserviceaccount.com",
            "GCP_PROJECT_ID": "secret-proj-id-999",
            "FTL_RESULTS_BUCKET": "secret-ftl-bucket-xyz",
        }
        proc, gh_out, gh_sum = _run_preflight("workflow_dispatch", secret_vals)
        self.assertEqual(proc.returncode, 0, msg=f"stderr={proc.stderr}")
        self.assertIn("ftl_configured=true", gh_out)
        self.assertNotIn("::error::", proc.stdout)
        self.assertNotIn("::warning::", proc.stdout)
        self.assertNotIn("MISSING", gh_sum)
        combined = proc.stdout + proc.stderr + gh_out + gh_sum
        for secret_val in secret_vals.values():
            self.assertNotIn(secret_val, combined)

    def test_p05_tail_gating_and_persistence_for_higher_is_better_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            _write_json(
                os.path.join(results_dir, "SpeedupSuite.json"),
                _suite_envelope(
                    "SpeedupSuite",
                    [
                        {
                            "metric": "cold_bake_speedup",
                            "unit": "ratio",
                            "direction": "higher_is_better",
                            "sampleCount": 30,
                            "median": 4.0,
                            "p05": 3.0,
                            "p95": 5.0,
                        }
                    ],
                ),
            )
            baseline_path = os.path.join(tmp, "baseline.json")
            with mock.patch.dict(
                os.environ,
                {
                    "GITHUB_SHA": "0123456789abcdef0123456789abcdef01234567",
                    "GITHUB_REF_NAME": "main",
                },
                clear=False,
            ), mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--write-baseline", baseline_path,
                    "--soft-threshold-pct", "35",
                    "--hard-threshold-pct", "50",
                    "--p95-soft-threshold-pct", "40",
                    "--p95-hard-threshold-pct", "60",
                    "--min-samples", "30",
                ])
            self.assertEqual(rc, 0)
            baseline = report_benchmarks.load_baseline(baseline_path)
            assert baseline is not None
            entry = baseline["benchmarks"]["SpeedupSuite::cold_bake_speedup"]
            self.assertEqual(entry["p05"], 3.0)
            self.assertEqual(entry["p95"], 5.0)
            self.assertTrue(report_benchmarks.is_valid_sha256_hex(baseline["commit"]["benchmarksSha256"]))

            # Worst-case low-speedup tail (p05) drops from 3.0 -> 1.0 (-66.7% >= 60% hard),
            # while p95 rises from 5.0 -> 6.0 (better). Must FAIL with p05_regression.
            regressed_records = {
                "SpeedupSuite::cold_bake_speedup": {
                    "key": "SpeedupSuite::cold_bake_speedup",
                    "suite": "SpeedupSuite",
                    "metric": "cold_bake_speedup",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 3.8,
                    "p05": 1.0,
                    "p95": 6.0,
                }
            }
            comparison = report_benchmarks.compare_against_baseline(regressed_records, baseline, in_ci=True)
            self.assertEqual(comparison["rows"][0]["status"], report_benchmarks.STATUS_FAIL)
            self.assertEqual(comparison["rows"][0]["tailMetric"], "p05")
            self.assertEqual([f["kind"] for f in comparison["failures"]], ["p05_regression"])
            self.assertEqual(
                report_benchmarks.extract_p95_only_rerun_suites(comparison, [], 1),
                ["SpeedupSuite"],
            )

            # Confirmation rerun with healthy p05 clears p05_regression to WARN.
            cleared_confirm = {
                "SpeedupSuite::cold_bake_speedup": {
                    "key": "SpeedupSuite::cold_bake_speedup",
                    "suite": "SpeedupSuite",
                    "metric": "cold_bake_speedup",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 3.9,
                    "p05": 2.6,
                    "p95": 5.1,
                }
            }
            report_benchmarks.apply_p95_confirmation(comparison, cleared_confirm, baseline)
            self.assertEqual(comparison["failures"], [])
            self.assertEqual(comparison["rows"][0]["status"], report_benchmarks.STATUS_WARN)
            self.assertEqual([w["kind"] for w in comparison["warnings"]], ["p05_confirmation_cleared"])

            # Confirmation rerun with persistent p05 drop keeps FAIL.
            comparison2 = report_benchmarks.compare_against_baseline(regressed_records, baseline, in_ci=True)
            confirmed_fail = {
                "SpeedupSuite::cold_bake_speedup": {
                    "key": "SpeedupSuite::cold_bake_speedup",
                    "suite": "SpeedupSuite",
                    "metric": "cold_bake_speedup",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 3.7,
                    "p05": 0.9,
                    "p95": 5.8,
                }
            }
            report_benchmarks.apply_p95_confirmation(comparison2, confirmed_fail, baseline)
            self.assertEqual([f["kind"] for f in comparison2["failures"]], ["p05_regression"])
            self.assertIn("Confirmed hard p05 regression", comparison2["failures"][0]["message"])

            # Healthy p05 (3.0 -> 2.9) with lower p95 (5.0 -> 1.5) must NOT trigger a tail failure.
            healthy_p05_records = {
                "SpeedupSuite::cold_bake_speedup": {
                    "key": "SpeedupSuite::cold_bake_speedup",
                    "suite": "SpeedupSuite",
                    "metric": "cold_bake_speedup",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 3.9,
                    "p05": 2.9,
                    "p95": 1.5,
                }
            }
            comparison3 = report_benchmarks.compare_against_baseline(healthy_p05_records, baseline, in_ci=True)
            self.assertEqual(comparison3["failures"], [])
            self.assertEqual(comparison3["warnings"], [])

    def test_baseline_provenance_digest_warns_on_hand_edited_entry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            _write_json(
                os.path.join(results_dir, "SampleSuite.json"),
                _suite_envelope(
                    "SampleSuite",
                    [
                        {
                            "metric": "op_ms",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 30,
                            "median": 10.0,
                            "p05": 8.5,
                            "p95": 12.0,
                        }
                    ],
                ),
            )
            baseline_path = os.path.join(tmp, "baseline.json")
            with mock.patch.dict(
                os.environ,
                {
                    "GITHUB_SHA": "0123456789abcdef0123456789abcdef01234567",
                    "GITHUB_REF_NAME": "main",
                },
                clear=False,
            ), mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--write-baseline", baseline_path,
                    "--provenance-workflow", "Benchmark Baseline Refresh",
                    "--provenance-run-id", "987654321",
                ])
            self.assertEqual(rc, 0)
            baseline = report_benchmarks.load_baseline(baseline_path, require_run_provenance=True)
            assert baseline is not None

            # Hand-edit a benchmark median without regenerating the baseline digest.
            tampered = json.loads(json.dumps(baseline))
            tampered["benchmarks"]["SampleSuite::op_ms"]["median"] = 11.25
            tampered_path = os.path.join(tmp, "tampered.json")
            _write_json(tampered_path, tampered)

            records, parse_errors, _ = report_benchmarks.parse_benchmark_reports(results_dir)
            self.assertEqual(parse_errors, [])
            comparison = report_benchmarks.compare_against_baseline(records, tampered, in_ci=True)
            self.assertIn(
                "baseline_provenance_mismatch",
                [w["kind"] for w in comparison["warnings"]],
            )

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_val = report_benchmarks.main([
                    "--validate-baseline", tampered_path,
                    "--require-run-provenance",
                ])
            self.assertEqual(rc_val, 1)
            self.assertIn("benchmarksSha256", stderr_buf.getvalue())

    def test_validate_baseline_rejects_mismatched_digest_without_require_run_provenance(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            benchmarks = {
                "SampleSuite::op_ms": {
                    "suite": "SampleSuite",
                    "metric": "op_ms",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 10.0,
                    "p95": 11.0,
                },
            }
            baseline = {
                "schemaVersion": 1,
                "commit": {
                    "sha": "0123456789abcdef0123456789abcdef01234567",
                    "ref": "main",
                    "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(benchmarks),
                },
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 50.0,
                    "p95SoftThresholdPct": 50.0,
                    "p95HardThresholdPct": 75.0,
                    "minDeltaAbs": 0.05,
                    "minSamples": 30,
                    "maxP95ToMedianRatio": 4.0,
                },
                "benchmarks": benchmarks,
            }
            # Matching digest passes without --require-run-provenance even when workflow/runId are absent.
            valid_path = os.path.join(tmp, "valid.json")
            _write_json(valid_path, baseline)
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_valid = report_benchmarks.main(["--validate-baseline", valid_path])
            self.assertEqual(rc_valid, 0)

            # Hand-edit a benchmark median without updating commit.benchmarksSha256.
            tampered = json.loads(json.dumps(baseline))
            tampered["benchmarks"]["SampleSuite::op_ms"]["median"] = 12.5
            tampered_path = os.path.join(tmp, "tampered.json")
            _write_json(tampered_path, tampered)

            with self.assertRaisesRegex(ValueError, "benchmarksSha256"):
                report_benchmarks.validate_baseline_document(
                    tampered,
                    source=tampered_path,
                    require_run_provenance=False,
                )

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_tampered = report_benchmarks.main(["--validate-baseline", tampered_path])
            self.assertEqual(rc_tampered, 1)
            self.assertIn("benchmarksSha256", stderr_buf.getvalue())

    def test_extract_spread_rerun_suites_respects_threshold_overrides_and_opt_out(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SuiteClean::m1": {
                    "suite": "SuiteClean",
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 1.5,
                },
                "SuiteBimodal::m1": {
                    "suite": "SuiteBimodal",
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 60,
                    "median": 1.0,
                    "p95": 2.0,
                },
                "SuiteBimodal::m2": {
                    "suite": "SuiteBimodal",
                    "metric": "m2",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 60,
                    "median": 1.0,
                    "p95": 2.0,
                },
                "SuiteOptOut::m1": {
                    "suite": "SuiteOptOut",
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 5.5,
                    "allowBimodalSpread": True,
                },
                "SuiteOverride::m1": {
                    "suite": "SuiteOverride",
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 4.2,
                    "maxP95ToMedianRatio": 5.0,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            rerun_file = os.path.join(tmp, "spread_rerun.txt")
            summary_file = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, baseline)

            _write_json(
                os.path.join(results_dir, "SuiteClean.json"),
                _suite_envelope("SuiteClean", [{
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 3.9,  # 3.9x <= 4.0x
                }]),
            )
            _write_json(
                os.path.join(results_dir, "SuiteBimodal.json"),
                _suite_envelope("SuiteBimodal", [
                    {
                        "metric": "m1",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 60,
                        "median": 0.4458,
                        "p95": 2.3361,  # 5.24x > 4.0x
                    },
                    {
                        "metric": "m2",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 60,
                        "median": 0.5,
                        "p95": 2.5,  # 5.0x > 4.0x (same suite -> deduplicated)
                    },
                ]),
            )
            _write_json(
                os.path.join(results_dir, "SuiteOptOut.json"),
                _suite_envelope("SuiteOptOut", [{
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 6.0,  # 6.0x but allowBimodalSpread=True -> excluded
                }]),
            )
            _write_json(
                os.path.join(results_dir, "SuiteOverride.json"),
                _suite_envelope("SuiteOverride", [{
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 4.5,  # 4.5x <= per-metric 5.0x -> excluded
                }]),
            )
            _write_json(
                os.path.join(results_dir, "SuiteAlpha.json"),
                _suite_envelope("SuiteAlpha", [{
                    "metric": "new_metric",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 0.7069,
                    "p95": 3.2423,  # 4.59x > 4.0x -> included and sorted first
                }]),
            )

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--write-spread-rerun-suites", rerun_file,
                    "--no-fail-on-regression",
                    "--summary-file", summary_file,
                ])
            self.assertEqual(rc, 0)
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(fh.read().splitlines(), ["SuiteAlpha", "SuiteBimodal"])

            # Upstream failure writes an empty rerun file.
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_fail = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--write-spread-rerun-suites", rerun_file,
                    "--step-outcome", "failure",
                    "--summary-file", summary_file,
                ])
            self.assertEqual(rc_fail, 0)
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

            # Clean pass writes an empty rerun file.
            clean_dir = os.path.join(tmp, "clean")
            os.makedirs(clean_dir)
            clean_baseline_path = os.path.join(tmp, "clean_baseline.json")
            _write_json(
                clean_baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": baseline["defaults"],
                    "benchmarks": {
                        "SuiteClean::m1": baseline["benchmarks"]["SuiteClean::m1"],
                    },
                },
            )
            _write_json(
                os.path.join(clean_dir, "SuiteClean.json"),
                _suite_envelope("SuiteClean", [{
                    "metric": "m1",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 20,
                    "median": 1.0,
                    "p95": 2.0,
                }]),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_clean = report_benchmarks.main([
                    "--results-dir", clean_dir,
                    "--baseline", clean_baseline_path,
                    "--write-spread-rerun-suites", rerun_file,
                    "--no-fail-on-regression",
                    "--summary-file", summary_file,
                ])
            self.assertEqual(rc_clean, 0)
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "")

    def test_merge_results_dir_replaces_only_targeted_suites_and_validates_candidate(self) -> None:
        commit_sha = "0123456789abcdef0123456789abcdef01234567"
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": commit_sha, "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SuiteStable::m_stable": {
                    "suite": "SuiteStable",
                    "metric": "m_stable",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 2.0,
                    "p95": 2.5,
                },
                "SuiteFlaky::m_flaky": {
                    "suite": "SuiteFlaky",
                    "metric": "m_flaky",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 60,
                    "median": 0.5,
                    "p95": 0.9,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            pass1_dir = os.path.join(tmp, "pass1")
            rerun_dir = os.path.join(tmp, "rerun")
            os.makedirs(pass1_dir)
            os.makedirs(rerun_dir)
            candidate_path = os.path.join(tmp, "candidate.json")
            rerun_file = os.path.join(tmp, "spread_rerun.txt")
            summary_file = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, baseline)

            _write_json(
                os.path.join(pass1_dir, "SuiteStable.json"),
                _suite_envelope("SuiteStable", [{
                    "metric": "m_stable",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 2.1,
                    "p95": 2.6,
                }]),
            )
            _write_json(
                os.path.join(pass1_dir, "SuiteFlaky.json"),
                _suite_envelope("SuiteFlaky", [{
                    "metric": "m_flaky",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 60,
                    "median": 0.4458,
                    "p95": 2.3361,  # 5.24x spread breach
                }]),
            )

            env_patch = {"GITHUB_SHA": commit_sha, "GITHUB_REF_NAME": "main"}
            # Pass 1 extracts SuiteFlaky and writes a candidate that fails strict validation.
            with mock.patch.dict(os.environ, env_patch, clear=False), mock.patch.object(sys, "stdout", io.StringIO()):
                rc_pass1 = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", candidate_path,
                    "--write-spread-rerun-suites", rerun_file,
                    "--provenance-workflow", "Benchmark Baseline Refresh",
                    "--provenance-run-id", "51272407688",
                    "--no-fail-on-regression",
                    "--summary-file", summary_file,
                ])
            self.assertEqual(rc_pass1, 0)
            with open(rerun_file, encoding="utf-8") as fh:
                self.assertEqual(fh.read().splitlines(), ["SuiteFlaky"])
            with mock.patch.object(sys, "stderr", io.StringIO()):
                self.assertEqual(
                    report_benchmarks.main([
                        "--validate-baseline", candidate_path,
                        "--require-commit",
                        "--require-run-provenance",
                    ]),
                    1,
                )

            # Targeted rerun clears spread for SuiteFlaky; merge replaces only SuiteFlaky and passes validation.
            _write_json(
                os.path.join(rerun_dir, "SuiteFlaky.json"),
                _suite_envelope("SuiteFlaky", [{
                    "metric": "m_flaky",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 80,
                    "median": 0.48,
                    "p95": 0.72,  # 1.50x <= 4.0x
                }]),
            )
            with mock.patch.dict(os.environ, env_patch, clear=False), mock.patch.object(sys, "stdout", io.StringIO()):
                rc_merge = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--merge-results-dir", rerun_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", candidate_path,
                    "--provenance-workflow", "Benchmark Baseline Refresh",
                    "--provenance-run-id", "51272407688",
                    "--no-fail-on-regression",
                    "--summary-file", summary_file,
                ])
            self.assertEqual(rc_merge, 0)
            with open(candidate_path, encoding="utf-8") as fh:
                merged_doc = json.load(fh)
            # Untouched pass-1 suite preserved verbatim
            self.assertEqual(merged_doc["benchmarks"]["SuiteStable::m_stable"]["median"], 2.1)
            self.assertEqual(merged_doc["benchmarks"]["SuiteStable::m_stable"]["p95"], 2.6)
            # Targeted rerun suite replaced
            self.assertEqual(merged_doc["benchmarks"]["SuiteFlaky::m_flaky"]["sampleCount"], 80)
            self.assertEqual(merged_doc["benchmarks"]["SuiteFlaky::m_flaky"]["median"], 0.48)
            self.assertEqual(merged_doc["benchmarks"]["SuiteFlaky::m_flaky"]["p95"], 0.72)
            self.assertEqual(merged_doc["commit"]["workflow"], "Benchmark Baseline Refresh")
            self.assertEqual(merged_doc["commit"]["runId"], "51272407688")

            with mock.patch.object(sys, "stdout", io.StringIO()):
                self.assertEqual(
                    report_benchmarks.main([
                        "--validate-baseline", candidate_path,
                        "--require-commit",
                        "--require-run-provenance",
                    ]),
                    0,
                )

    def test_persistent_spread_after_targeted_rerun_still_fails_validation(self) -> None:
        commit_sha = "0123456789abcdef0123456789abcdef01234567"
        baseline = {
            "schemaVersion": 1,
            "commit": {"sha": commit_sha, "ref": "main"},
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SuitePersistent::m_bad": {
                    "suite": "SuitePersistent",
                    "metric": "m_bad",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 40,
                    "median": 0.7,
                    "p95": 1.2,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            pass1_dir = os.path.join(tmp, "pass1")
            rerun_dir = os.path.join(tmp, "rerun")
            os.makedirs(pass1_dir)
            os.makedirs(rerun_dir)
            candidate_path = os.path.join(tmp, "candidate.json")
            summary_file = os.path.join(tmp, "summary.md")
            _write_json(baseline_path, baseline)

            _write_json(
                os.path.join(pass1_dir, "SuitePersistent.json"),
                _suite_envelope("SuitePersistent", [{
                    "metric": "m_bad",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 40,
                    "median": 0.7,
                    "p95": 3.5,  # 5.0x
                }]),
            )
            _write_json(
                os.path.join(rerun_dir, "SuitePersistent.json"),
                _suite_envelope("SuitePersistent", [{
                    "metric": "m_bad",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 40,
                    "median": 0.7,
                    "p95": 3.22,  # 4.60x — still exceeds 4.0x
                }]),
            )

            with mock.patch.dict(
                os.environ,
                {"GITHUB_SHA": commit_sha, "GITHUB_REF_NAME": "main"},
                clear=False,
            ), mock.patch.object(
                sys, "stdout", io.StringIO()
            ):
                rc_merge = report_benchmarks.main([
                    "--results-dir", pass1_dir,
                    "--merge-results-dir", rerun_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", candidate_path,
                    "--provenance-workflow", "Benchmark Baseline Refresh",
                    "--provenance-run-id", "51272407688",
                    "--no-fail-on-regression",
                    "--summary-file", summary_file,
                ])
            self.assertEqual(rc_merge, 0)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_val = report_benchmarks.main([
                    "--validate-baseline", candidate_path,
                    "--require-commit",
                    "--require-run-provenance",
                ])
            self.assertEqual(rc_val, 1)
            self.assertIn("SuitePersistent::m_bad", stderr_buf.getvalue())
            self.assertIn("4.60x", stderr_buf.getvalue())

    def test_benchmark_baseline_refresh_workflow_wires_single_targeted_spread_rerun(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "benchmark-baseline-refresh.yml")
        with open(workflow_path, encoding="utf-8") as fh:
            wf_text = fh.read()
        self.assertIn("--write-spread-rerun-suites", wf_text)
        self.assertIn("--merge-results-dir build/reports/benchmarks-spread-rerun", wf_text)
        self.assertIn("build/reports/benchmarks-pass1/**/*.json", wf_text)
        self.assertIn("build/reports/benchmarks-spread-rerun/**/*.json", wf_text)
        self.assertIn("--require-commit", wf_text)
        self.assertIn("--require-run-provenance", wf_text)
        self.assertIn("--require-max-spread", wf_text)
        self.assertNotIn("--warn-on-spread", wf_text)
        self.assertIn("if: ${{ !cancelled() }}", wf_text)
        self.assertIn("-Plinkpoint.enableSpotless=false", wf_text)
        self.assertIn("--rerun", wf_text)
        self.assertNotIn("--rerun-tasks", wf_text)
        self.assertIn("MAX_SPREAD_RERUN_SECONDS=", wf_text)
        self.assertIn("timeout-minutes: 75", wf_text)

    def test_validate_baseline_workflow_alignment_rejects_warn_on_spread_in_jvm_refresh(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "benchmark_baseline.json")
        workflow_path = os.path.join(repo_root, ".github", "workflows", "benchmark-baseline-refresh.yml")
        baseline_doc = report_benchmarks.load_baseline(baseline_path)
        assert baseline_doc is not None
        with open(workflow_path, encoding="utf-8") as fh:
            wf_text = fh.read()
        with tempfile.TemporaryDirectory() as tmp:
            mutated_wf = os.path.join(tmp, "benchmark-baseline-refresh.yml")
            with open(mutated_wf, "w", encoding="utf-8") as fh:
                fh.write(
                    wf_text.replace(
                        "--require-static-benchmark-metrics",
                        "--require-static-benchmark-metrics \\\n            --warn-on-spread",
                        1,
                    )
                )
            with self.assertRaisesRegex(ValueError, "--warn-on-spread"):
                report_benchmarks.validate_baseline_workflow_alignment(
                    baseline_doc,
                    mutated_wf,
                    baseline_source=baseline_path,
                )

    def test_no_fail_on_regression_exempts_p05_regression_and_downgrades_annotations(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 20.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 30.0,
                "p95HardThresholdPct": 60.0,
                "minDeltaAbs": 0.05,
                "minDeltaAbsByUnit": {"ops/s": 1.0},
                "minSamples": 15,
            },
            "benchmarks": {
                "SuiteThroughput::ops_sec": {
                    "suite": "SuiteThroughput",
                    "metric": "ops_sec",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 1000.0,
                    "p95": 1100.0,
                    "p05": 900.0,
                },
                "SuiteLatency::frame_ms": {
                    "suite": "SuiteLatency",
                    "metric": "frame_ms",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 10.0,
                    "p95": 12.0,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            summary_refresh = os.path.join(tmp, "summary_refresh.md")
            summary_pr = os.path.join(tmp, "summary_pr.md")
            _write_json(baseline_path, baseline)

            # Trigger p05_regression (higher_is_better p05 drops from 900 -> 200, +77.8% regression)
            # as well as median + p95 regression on SuiteLatency::frame_ms.
            _write_json(
                os.path.join(results_dir, "SuiteThroughput.json"),
                _suite_envelope("SuiteThroughput", [{
                    "metric": "ops_sec",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 980.0,
                    "p95": 1080.0,
                    "p05": 200.0,
                }]),
            )
            _write_json(
                os.path.join(results_dir, "SuiteLatency.json"),
                _suite_envelope("SuiteLatency", [{
                    "metric": "frame_ms",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 20.0,
                    "p95": 30.0,
                }]),
            )

            # Refresh mode (--no-fail-on-regression): exits 0 and downgrades regression annotations to ::warning.
            refresh_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", refresh_stdout):
                rc_refresh = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--no-fail-on-regression",
                    "--summary-file", summary_refresh,
                ])
            self.assertEqual(rc_refresh, 0)
            refresh_out = refresh_stdout.getvalue()
            self.assertNotIn("::error", refresh_out)
            self.assertIn("::warning title=SuiteThroughput%3A%3Aops_sec::Hard p05 regression", refresh_out)
            self.assertIn("::warning title=SuiteLatency%3A%3Aframe_ms::Hard regression", refresh_out)
            self.assertIn("::warning title=SuiteLatency%3A%3Aframe_ms::Hard p95 regression", refresh_out)

            # Strict PR mode (without --no-fail-on-regression): exits 1 and emits ::error annotations.
            pr_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", pr_stdout):
                rc_pr = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_pr,
                ])
            self.assertEqual(rc_pr, 1)
            pr_out = pr_stdout.getvalue()
            self.assertIn("::error title=SuiteThroughput%3A%3Aops_sec::Hard p05 regression", pr_out)
            self.assertIn("::error title=SuiteLatency%3A%3Aframe_ms::Hard regression", pr_out)
            self.assertIn("::error title=SuiteLatency%3A%3Aframe_ms::Hard p95 regression", pr_out)

            # Non-regression failures (missing metric + parse error) still emit ::error and exit 1 even with --no-fail-on-regression.
            os.remove(os.path.join(results_dir, "SuiteLatency.json"))
            with open(os.path.join(results_dir, "Broken.json"), "w", encoding="utf-8") as fh:
                fh.write("{malformed json")
            non_reg_stdout = io.StringIO()
            with mock.patch.object(sys, "stdout", non_reg_stdout):
                rc_non_reg = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--no-fail-on-regression",
                    "--summary-file", os.path.join(tmp, "summary_non_reg.md"),
                ])
            self.assertEqual(rc_non_reg, 1)
            non_reg_out = non_reg_stdout.getvalue()
            self.assertIn("::warning title=SuiteThroughput%3A%3Aops_sec::Hard p05 regression", non_reg_out)
            self.assertIn("::error title=SuiteLatency%3A%3Aframe_ms::Expected benchmark case", non_reg_out)
            self.assertIn("::error title=Broken.json::", non_reg_out)

    def test_validate_baseline_warn_on_spread_downgrades_spread_only_and_keeps_strict_default(self) -> None:
        commit_sha = "abcdef0123456789abcdef0123456789abcdef01"
        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 75.0,
                "minDeltaAbs": 0.05,
                "minSamples": 15,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SuiteSpread::noisy_metric": {
                    "suite": "SuiteSpread",
                    "metric": "noisy_metric",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 40,
                    "median": 1.0,
                    "p95": 1.5,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            candidate_path = os.path.join(tmp, "candidate.json")
            _write_json(baseline_path, baseline)
            _write_json(
                os.path.join(results_dir, "SuiteSpread.json"),
                _suite_envelope("SuiteSpread", [{
                    "metric": "noisy_metric",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 40,
                    "median": 1.0,
                    "p95": 5.24,  # 5.24x > 4.00x
                }]),
            )

            with mock.patch.dict(
                os.environ,
                {"GITHUB_SHA": commit_sha, "GITHUB_REF_NAME": "main"},
                clear=False,
            ), mock.patch.object(
                sys, "stdout", io.StringIO()
            ):
                rc_write = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", candidate_path,
                    "--provenance-workflow", "Benchmark Baseline Refresh",
                    "--provenance-run-id", "51272407688",
                    "--no-fail-on-regression",
                    "--summary-file", os.path.join(tmp, "summary.md"),
                ])
            self.assertEqual(rc_write, 0)

            # With --warn-on-spread (nightly candidate refresh): emits ::warning and exits 0.
            warn_stdout = io.StringIO()
            warn_stderr = io.StringIO()
            with mock.patch.object(sys, "stdout", warn_stdout), mock.patch.object(sys, "stderr", warn_stderr):
                rc_warn = report_benchmarks.main([
                    "--validate-baseline", candidate_path,
                    "--require-commit",
                    "--require-run-provenance",
                    "--warn-on-spread",
                ])
            self.assertEqual(rc_warn, 0)
            self.assertEqual(warn_stderr.getvalue(), "")
            self.assertIn("::warning title=SuiteSpread%3A%3Anoisy_metric::", warn_stdout.getvalue())
            self.assertIn("5.24x", warn_stdout.getvalue())
            self.assertIn("1 spread warning(s)", warn_stdout.getvalue())

            # Without --warn-on-spread (strict PR / committed baseline validation): exits 1.
            strict_stderr = io.StringIO()
            with mock.patch.object(sys, "stderr", strict_stderr):
                rc_strict = report_benchmarks.main([
                    "--validate-baseline", candidate_path,
                    "--require-commit",
                    "--require-run-provenance",
                ])
            self.assertEqual(rc_strict, 1)
            self.assertIn("SuiteSpread::noisy_metric", strict_stderr.getvalue())
            self.assertIn("5.24x", strict_stderr.getvalue())

            # Invalid provenance still fails with exit 1 even when --warn-on-spread is set.
            with open(candidate_path, encoding="utf-8") as fh:
                tampered = json.load(fh)
            tampered["commit"]["runId"] = "not-numeric"
            tampered_path = os.path.join(tmp, "tampered.json")
            _write_json(tampered_path, tampered)
            tampered_stderr = io.StringIO()
            with mock.patch.object(sys, "stderr", tampered_stderr):
                rc_tampered = report_benchmarks.main([
                    "--validate-baseline", tampered_path,
                    "--require-commit",
                    "--require-run-provenance",
                    "--warn-on-spread",
                ])
            self.assertEqual(rc_tampered, 1)
            self.assertIn("commit.runId", tampered_stderr.getvalue())

    @staticmethod
    def _build_synthetic_macrobenchmark_payload(
        baseline_doc: dict[str, object],
        *,
        tier: str = "full",
        gpu_backed: bool = True,
    ) -> dict[str, object]:
        benchmarks_map = baseline_doc["benchmarks"]
        assert isinstance(benchmarks_map, dict)
        startup_by_case: dict[str, dict[str, float]] = {}
        frame_cases: dict[str, dict[str, dict[str, float]]] = {}
        for entry in benchmarks_map.values():
            assert isinstance(entry, dict)
            if tier == "pr" and entry.get("tier") == "full":
                continue
            suite = str(entry["suite"])
            metric = str(entry["metric"])
            median = float(entry["median"])
            if suite == "StartupBenchmark":
                case_name, metric_name = metric.split(".", 1)
                startup_by_case.setdefault(case_name, {})[metric_name] = median
            elif suite == "FrameTimingBenchmark":
                case_name, metric_name, pct = metric.split(".")
                frame_cases.setdefault(case_name, {}).setdefault(metric_name, {})[pct] = median

        benchmarks_payload: list[dict[str, object]] = []
        for case_name, metrics_map in startup_by_case.items():
            benchmarks_payload.append({
                "name": case_name,
                "className": "app.linkpoint.macrobenchmark.StartupBenchmark",
                "repeatIterations": 5,
                "metrics": {
                    m_name: {
                        "minimum": val * 0.9,
                        "maximum": val * 1.1,
                        "median": val,
                        "runs": [val] * 5,
                    }
                    for m_name, val in metrics_map.items()
                },
            })
        gpu_val = 1.0 if gpu_backed else 0.0
        fallback_val = 0.0 if gpu_backed else 1.0
        for case_name, metrics_map in frame_cases.items():
            sampled_metrics: dict[str, object] = {}
            for m_name, pcts in metrics_map.items():
                p50 = pcts["P50"]
                p95 = pcts["P95"]
                p99 = pcts["P99"]
                sampled_metrics[m_name] = {
                    "P50": p50,
                    "P90": (p50 + p95) / 2.0,
                    "P95": p95,
                    "P99": p99,
                    "runs": [[p50] * 114 + [p95] * 4 + [p99] * 2],
                }
            benchmarks_payload.append({
                "name": case_name,
                "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                "repeatIterations": 5,
                "metrics": {
                    "frameTimingGpuBacked": {
                        "minimum": gpu_val,
                        "maximum": gpu_val,
                        "median": gpu_val,
                        "runs": [gpu_val] * 5,
                    },
                    "frameTimingCpuFallback": {
                        "minimum": fallback_val,
                        "maximum": fallback_val,
                        "median": fallback_val,
                        "runs": [fallback_val] * 5,
                    },
                },
                "sampledMetrics": sampled_metrics,
            })
        return {"benchmarks": benchmarks_payload}

    @staticmethod
    def _renderer_trace_fixture(legacy_doc):
        """Synthetic distributions for unit tests only; never use as a real baseline."""
        result = json.loads(json.dumps(legacy_doc))
        benchmarks = result["benchmarks"]
        for key, cpu in list(benchmarks.items()):
            if ".frameDurationCpuMs." not in key or not cpu["metric"].startswith("viewport"):
                continue
            for trace_metric, factor in (
                ("rendererFrameDurationMs", 0.9),
                ("rendererRenderDurationMs", 0.58),
                ("rendererGpuSubmitSwapDurationMs", 0.22),
            ):
                metric = cpu["metric"].replace("frameDurationCpuMs", trace_metric)
                pct = metric.rsplit(".", 1)[1]
                p95_key = key.rsplit(".", 1)[0] + ".P95"
                median = round(cpu["median"] * factor, 4)
                p95 = round(benchmarks[p95_key]["median"] * factor, 4) if pct == "P50" else median
                benchmarks[key.replace("frameDurationCpuMs", trace_metric)] = {
                    "suite": cpu["suite"], "metric": metric, "unit": "ms",
                    "direction": "lower_is_better", "sampleCount": cpu["sampleCount"],
                    "median": median, "p95": p95, "tier": cpu["tier"],
                    **({"allowBimodalSpread": cpu["allowBimodalSpread"]} if "allowBimodalSpread" in cpu else {}),
                }
        return result

    def test_require_renderer_trace_baselines_validates_fixture_and_rejects_missing(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        emulator_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json")
        physical_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline_physical.json")
        for baseline_path in (emulator_baseline, physical_baseline):
            with tempfile.TemporaryDirectory() as tmp:
                with open(baseline_path, encoding="utf-8") as fh:
                    legacy = json.load(fh)
                fixture_path = os.path.join(tmp, "test_fixture.json")
                _write_json(fixture_path, self._renderer_trace_fixture(legacy))
                with mock.patch.object(sys, "stdout", io.StringIO()):
                    rc = report_benchmarks.main([
                        "--validate-baseline", fixture_path, "--require-commit",
                        "--require-max-spread", "--require-renderer-trace-baselines",
                    ])
                self.assertEqual(rc, 0)

        with tempfile.TemporaryDirectory() as tmp:
            with open(emulator_baseline, encoding="utf-8") as fh:
                dropped_doc = self._renderer_trace_fixture(json.load(fh))
            missing_key = (
                "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming."
                "rendererGpuSubmitSwapDurationMs.P99"
            )
            del dropped_doc["benchmarks"][missing_key]
            dropped_path = os.path.join(tmp, "dropped_renderer.json")
            _write_json(dropped_path, dropped_doc)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_dropped = report_benchmarks.main([
                    "--validate-baseline", dropped_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--require-renderer-trace-baselines",
                ])
            self.assertEqual(rc_dropped, 1)
            self.assertIn(missing_key, stderr_buf.getvalue())

            no_viewport_doc = {
                **dropped_doc,
                "benchmarks": {
                    k: v
                    for k, v in dropped_doc["benchmarks"].items()
                    if not k.startswith("FrameTimingBenchmark::viewport")
                },
            }
            no_viewport_path = os.path.join(tmp, "no_viewport.json")
            _write_json(no_viewport_path, no_viewport_doc)

            stderr_no_vp = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_no_vp):
                rc_no_vp = report_benchmarks.main([
                    "--validate-baseline", no_viewport_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--require-renderer-trace-baselines",
                ])
            self.assertEqual(rc_no_vp, 1)
            self.assertIn("--require-renderer-trace-baselines", stderr_no_vp.getvalue())

    def test_renderer_trace_metrics_fail_on_new_and_regressions_across_emulator_and_physical(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        scenarios = (
            (
                "emulator-pr",
                os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json"),
                "pr",
                False,
                "viewportFilamentDensePbrFrameTiming",
                "rendererRenderDurationMs",
            ),
            (
                "emulator-full",
                os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json"),
                "full",
                False,
                "viewportGlesCrowdedAvatarsFrameTiming",
                "rendererGpuSubmitSwapDurationMs",
            ),
            (
                "physical-full",
                os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline_physical.json"),
                "full",
                True,
                "viewportFilamentVulkanDensePbrFrameTiming",
                "rendererFrameDurationMs",
            ),
        )
        for label, baseline_path, tier, gpu_backed, target_case, target_metric in scenarios:
            with self.subTest(scenario=label), tempfile.TemporaryDirectory() as tmp:
                with open(baseline_path, encoding="utf-8") as fh:
                    baseline_doc = self._renderer_trace_fixture(json.load(fh))
                fixture_path = os.path.join(tmp, "synthetic_test_baseline.json")
                _write_json(fixture_path, baseline_doc)
                payload = self._build_synthetic_macrobenchmark_payload(
                    baseline_doc,
                    tier=tier,
                    gpu_backed=gpu_backed,
                )
                ok_path = os.path.join(tmp, "ok-benchmarkData.json")
                summary_path = os.path.join(tmp, "summary.md")
                _write_json(ok_path, payload)

                cli_base = [
                    "--title", f"Renderer Gate ({label})",
                    "--baseline", fixture_path,
                    "--tier", tier,
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ]
                if gpu_backed:
                    cli_base.append("--require-gpu-backed")

                with mock.patch.object(sys, "stdout", io.StringIO()):
                    rc_ok = report_benchmarks.main([*cli_base, "--results", ok_path])
                self.assertEqual(rc_ok, 0)

                # Hard regression on a renderer* metric must fail.
                reg_payload = json.loads(json.dumps(payload))
                for entry in reg_payload["benchmarks"]:
                    if entry["name"] == target_case:
                        entry["sampledMetrics"][target_metric]["P50"] *= 3.0
                        entry["sampledMetrics"][target_metric]["P95"] *= 3.0
                        entry["sampledMetrics"][target_metric]["P99"] *= 3.0
                reg_path = os.path.join(tmp, "reg-benchmarkData.json")
                _write_json(reg_path, reg_payload)

                stdout_reg = io.StringIO()
                with mock.patch.object(sys, "stdout", stdout_reg):
                    rc_reg = report_benchmarks.main([*cli_base, "--results", reg_path])
                self.assertEqual(rc_reg, 1)
                self.assertIn(f"{target_case}.{target_metric}.P50", stdout_reg.getvalue())

                # An unbaselined metric must fail under --fail-on-new.
                new_payload = json.loads(json.dumps(payload))
                new_payload["benchmarks"].append({
                    "name": "viewportUnbaselinedExperimentFrameTiming",
                    "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                    "repeatIterations": 5,
                    "metrics": {
                        "frameTimingGpuBacked": {
                            "minimum": 1.0 if gpu_backed else 0.0,
                            "maximum": 1.0 if gpu_backed else 0.0,
                            "median": 1.0 if gpu_backed else 0.0,
                            "runs": [1.0 if gpu_backed else 0.0] * 5,
                        },
                        "frameTimingCpuFallback": {
                            "minimum": 0.0 if gpu_backed else 1.0,
                            "maximum": 0.0 if gpu_backed else 1.0,
                            "median": 0.0 if gpu_backed else 1.0,
                            "runs": [0.0 if gpu_backed else 1.0] * 5,
                        },
                    },
                    "sampledMetrics": {
                        "frameDurationCpuMs": {
                            "P50": 10.0,
                            "P95": 15.0,
                            "P99": 20.0,
                            "runs": [[10.0] * 114 + [15.0] * 4 + [20.0] * 2],
                        },
                        "rendererFrameDurationMs": {
                            "P50": 8.5,
                            "P95": 12.5,
                            "P99": 16.5,
                            "runs": [[8.5] * 114 + [12.5] * 4 + [16.5] * 2],
                        },
                        "rendererRenderDurationMs": {
                            "P50": 5.5,
                            "P95": 8.5,
                            "P99": 11.5,
                            "runs": [[5.5] * 114 + [8.5] * 4 + [11.5] * 2],
                        },
                        "rendererGpuSubmitSwapDurationMs": {
                            "P50": 2.2,
                            "P95": 3.5,
                            "P99": 4.8,
                            "runs": [[2.2] * 114 + [3.5] * 4 + [4.8] * 2],
                        },
                    },
                })
                new_path = os.path.join(tmp, "new-benchmarkData.json")
                _write_json(new_path, new_payload)

                stdout_new = io.StringIO()
                with mock.patch.object(sys, "stdout", stdout_new):
                    rc_new = report_benchmarks.main([*cli_base, "--results", new_path])
                self.assertEqual(rc_new, 1)
                self.assertIn("viewportUnbaselinedExperimentFrameTiming", stdout_new.getvalue())

    def test_write_baseline_inherits_sibling_tier_for_new_renderer_trace_entries(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        emulator_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json")
        with open(emulator_baseline, encoding="utf-8") as fh:
            full_doc = self._renderer_trace_fixture(json.load(fh))

        with tempfile.TemporaryDirectory() as tmp:
            # Strip renderer* keys from two viewport cases (one 'pr', one 'full') to simulate
            # refreshing a baseline that predates renderer trace entries.
            selected_cases = (
                ("viewportFilamentDensePbrFrameTiming", "pr"),
                ("viewportFilamentCrowdedAvatarsFrameTiming", "full"),
            )
            legacy_benchmarks = {
                k: v
                for k, v in full_doc["benchmarks"].items()
                if any(k.startswith(f"FrameTimingBenchmark::{case}.") for case, _ in selected_cases)
                and ".renderer" not in k
            }
            legacy_baseline = {**full_doc, "benchmarks": legacy_benchmarks}
            legacy_baseline_path = os.path.join(tmp, "legacy_baseline.json")
            _write_json(legacy_baseline_path, legacy_baseline)

            scoped_full = {
                **full_doc,
                "benchmarks": {
                    k: v
                    for k, v in full_doc["benchmarks"].items()
                    if any(k.startswith(f"FrameTimingBenchmark::{case}.") for case, _ in selected_cases)
                },
            }
            payload = self._build_synthetic_macrobenchmark_payload(
                scoped_full,
                tier="full",
                gpu_backed=False,
            )
            report_path = os.path.join(tmp, "refresh-benchmarkData.json")
            candidate_path = os.path.join(tmp, "candidate.json")
            summary_path = os.path.join(tmp, "summary.md")
            _write_json(report_path, payload)

            commit_sha = "1234567890abcdef1234567890abcdef12345678"
            with mock.patch.dict(
                os.environ,
                {"GITHUB_SHA": commit_sha, "GITHUB_REF_NAME": "main"},
                clear=False,
            ), mock.patch.object(
                sys, "stdout", io.StringIO()
            ):
                rc = report_benchmarks.main([
                    "--title", "Macrobenchmark Tier Inheritance",
                    "--results", report_path,
                    "--baseline", legacy_baseline_path,
                    "--tier", "full",
                    "--write-baseline", candidate_path,
                    "--provenance-workflow", "Macrobenchmark Baseline Refresh",
                    "--provenance-run-id", "987654321",
                    "--no-fail-on-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)

            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_val = report_benchmarks.main([
                    "--validate-baseline", candidate_path,
                    "--require-commit",
                    "--require-run-provenance",
                    "--require-max-spread",
                    "--require-renderer-trace-baselines",
                ])
            self.assertEqual(rc_val, 0)

            with open(candidate_path, encoding="utf-8") as fh:
                candidate = json.load(fh)
            for case_name, expected_tier in selected_cases:
                for trace_metric in report_benchmarks.CORE_VIEWPORT_RENDERER_TRACE_METRICS:
                    for pct in report_benchmarks.MACROBENCHMARK_PERCENTILES:
                        key = f"FrameTimingBenchmark::{case_name}.{trace_metric}.{pct}"
                        self.assertIn(key, candidate["benchmarks"])
                        self.assertEqual(
                            candidate["benchmarks"][key].get("tier"),
                            expected_tier,
                            f"{key} should inherit tier={expected_tier!r} from sibling frameDurationCpuMs",
                        )

    def test_allow_missing_metrics_exempts_missing_only_when_flag_is_set(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 20.0,
                "hardThresholdPct": 50.0,
                "p95SoftThresholdPct": 30.0,
                "p95HardThresholdPct": 60.0,
                "minDeltaAbs": 0.05,
                "minDeltaAbsByUnit": {"ops/s": 1.0},
                "minSamples": 15,
            },
            "benchmarks": {
                "SuiteThroughput::kept_ops": {
                    "suite": "SuiteThroughput",
                    "metric": "kept_ops",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 1000.0,
                    "p95": 1100.0,
                    "p05": 900.0,
                },
                "SuiteThroughput::removed_ops": {
                    "suite": "SuiteThroughput",
                    "metric": "removed_ops",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 500.0,
                    "p95": 550.0,
                    "p05": 450.0,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            healthy_dir = os.path.join(tmp, "healthy")
            regressed_dir = os.path.join(tmp, "regressed")
            os.makedirs(healthy_dir)
            os.makedirs(regressed_dir)
            _write_json(baseline_path, baseline)

            # Report omits removed_ops; kept_ops is healthy.
            _write_json(
                os.path.join(healthy_dir, "SuiteThroughput.json"),
                _suite_envelope("SuiteThroughput", [{
                    "metric": "kept_ops",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 1000.0,
                    "p95": 1100.0,
                    "p05": 900.0,
                }]),
            )
            # Report omits removed_ops AND triggers p05_regression on kept_ops.
            _write_json(
                os.path.join(regressed_dir, "SuiteThroughput.json"),
                _suite_envelope("SuiteThroughput", [{
                    "metric": "kept_ops",
                    "unit": "ops/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 980.0,
                    "p95": 1080.0,
                    "p05": 200.0,
                }]),
            )

            # 1) Normal verification without --allow-missing-metrics (even with --no-fail-on-regression) must fail.
            out_default = io.StringIO()
            with mock.patch.object(sys, "stdout", out_default):
                rc_default = report_benchmarks.main([
                    "--results-dir", healthy_dir,
                    "--baseline", baseline_path,
                    "--no-fail-on-regression",
                    "--summary-file", os.path.join(tmp, "summary_default.md"),
                ])
            self.assertEqual(rc_default, 1)
            self.assertIn("::error title=SuiteThroughput%3A%3Aremoved_ops::", out_default.getvalue())

            # 2) --allow-missing-metrics alone allows missing metrics and downgrades their annotation to ::warning.
            out_allow_missing = io.StringIO()
            candidate_path = os.path.join(tmp, "candidate.json")
            with mock.patch.object(sys, "stdout", out_allow_missing):
                rc_allow_missing = report_benchmarks.main([
                    "--results-dir", healthy_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", candidate_path,
                    "--allow-missing-metrics",
                    "--summary-file", os.path.join(tmp, "summary_allow_missing.md"),
                ])
            self.assertEqual(rc_allow_missing, 0)
            self.assertNotIn("::error", out_allow_missing.getvalue())
            self.assertIn("::warning title=SuiteThroughput%3A%3Aremoved_ops::", out_allow_missing.getvalue())
            self.assertTrue(os.path.isfile(candidate_path))

            # 3) --allow-missing-metrics alone still fails when a p05_regression occurs.
            out_missing_plus_reg = io.StringIO()
            with mock.patch.object(sys, "stdout", out_missing_plus_reg):
                rc_missing_plus_reg = report_benchmarks.main([
                    "--results-dir", regressed_dir,
                    "--baseline", baseline_path,
                    "--allow-missing-metrics",
                    "--summary-file", os.path.join(tmp, "summary_missing_plus_reg.md"),
                ])
            self.assertEqual(rc_missing_plus_reg, 1)
            self.assertIn("::warning title=SuiteThroughput%3A%3Aremoved_ops::", out_missing_plus_reg.getvalue())
            self.assertIn("::error title=SuiteThroughput%3A%3Akept_ops::Hard p05 regression", out_missing_plus_reg.getvalue())

            # 4) Refresh mode (--no-fail-on-regression + --allow-missing-metrics) succeeds on missing + p05_regression.
            out_refresh = io.StringIO()
            with mock.patch.object(sys, "stdout", out_refresh):
                rc_refresh = report_benchmarks.main([
                    "--results-dir", regressed_dir,
                    "--baseline", baseline_path,
                    "--no-fail-on-regression",
                    "--allow-missing-metrics",
                    "--summary-file", os.path.join(tmp, "summary_refresh.md"),
                ])
            self.assertEqual(rc_refresh, 0)
            self.assertNotIn("::error", out_refresh.getvalue())
            self.assertIn("::warning title=SuiteThroughput%3A%3Aremoved_ops::", out_refresh.getvalue())
            self.assertIn("::warning title=SuiteThroughput%3A%3Akept_ops::Hard p05 regression", out_refresh.getvalue())

    def test_validate_benchmark_suite_completeness_detects_missing_literal_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_path = os.path.join(
                tmp, "core", "src", "benchmarkTest", "kotlin", "DriftBenchmarkTest.kt"
            )
            os.makedirs(os.path.dirname(suite_path), exist_ok=True)
            with open(suite_path, "w", encoding="utf-8") as fh:
                fh.write(
                    'package app.linkpoint.core\n'
                    'import app.linkpoint.benchmark.BenchmarkReporter\n'
                    'private const val SUITE = "DriftBenchmarkTest"\n'
                    'class DriftBenchmarkTest {\n'
                    '    fun runBench(size: Int, metricVar: String) {\n'
                    '        BenchmarkReporter.recordNanos(\n'
                    '            suite = SUITE,\n'
                    '            metric = "existing_op",\n'
                    '            samplesNanos = longArrayOf(1L),\n'
                    '        )\n'
                    '        BenchmarkReporter.recordSamples(\n'
                    '            suite = "DriftBenchmarkTest",\n'
                    '            metric = "missing_literal_op",\n'
                    '            unit = "ms",\n'
                    '            samples = doubleArrayOf(1.0),\n'
                    '        )\n'
                    '        BenchmarkReporter.recordValue("DriftBenchmarkTest", "missing_positional_op", "ms", 1.0)\n'
                    '        BenchmarkReporter.recordNanos(suite = SUITE, metric = "dynamic_${size}", samplesNanos = longArrayOf(1L))\n'
                    '        BenchmarkReporter.recordNanos(suite = SUITE, metric = metricVar, samplesNanos = longArrayOf(1L))\n'
                    '        // BenchmarkReporter.recordNanos(suite = SUITE, metric = "commented_out_op", samplesNanos = longArrayOf(1L))\n'
                    '        /* BenchmarkReporter.recordNanos(suite = SUITE, metric = "block_commented_op", samplesNanos = longArrayOf(1L)) */\n'
                    '    }\n'
                    '}\n'
                )

            baseline_doc = {
                "schemaVersion": 1,
                "commit": {"sha": "0123456789abcdef0123456789abcdef01234567", "ref": "main"},
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 50.0,
                    "minDeltaAbs": 0.05,
                    "maxP95ToMedianRatio": 4.0,
                },
                "benchmarks": {
                    "DriftBenchmarkTest::existing_op": {
                        "suite": "DriftBenchmarkTest",
                        "metric": "existing_op",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 30,
                        "median": 1.0,
                        "p95": 1.2,
                    },
                },
            }
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, baseline_doc)

            # Existing suite-level validation remains unchanged until a real refresh is promoted.
            with mock.patch.object(sys, "stdout", io.StringIO()):
                self.assertEqual(report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-suites-root", tmp,
                ]), 0)

            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_fail = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-suites-root", tmp,
                    "--require-static-benchmark-metrics",
                ])
            self.assertEqual(rc_fail, 1)
            err_text = stderr_buf.getvalue()
            self.assertIn("DriftBenchmarkTest::missing_literal_op", err_text)
            self.assertIn("DriftBenchmarkTest::missing_positional_op", err_text)
            self.assertNotIn("dynamic_", err_text)
            self.assertNotIn("commented_out_op", err_text)
            self.assertNotIn("block_commented_op", err_text)

            # Adding both missing literal metrics makes validation succeed.
            for metric_name in ("missing_literal_op", "missing_positional_op"):
                baseline_doc["benchmarks"][f"DriftBenchmarkTest::{metric_name}"] = {
                    "suite": "DriftBenchmarkTest",
                    "metric": metric_name,
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 1.0,
                    "p95": 1.2,
                }
            _write_json(baseline_path, baseline_doc)

            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc_ok = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--check-suites-root", tmp,
                    "--require-static-benchmark-metrics",
                ])
            self.assertEqual(rc_ok, 0)

    def test_validate_benchmark_suite_sources_detects_unreported_test_in_multi_test_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_path = os.path.join(
                tmp, "core", "src", "benchmarkTest", "kotlin", "MultiTestBenchmarkTest.kt"
            )
            os.makedirs(os.path.dirname(suite_path), exist_ok=True)
            with open(suite_path, "w", encoding="utf-8") as fh:
                fh.write(
                    "package app.linkpoint.core\n"
                    "import app.linkpoint.core.benchmark.BenchmarkBlackhole\n"
                    "import app.linkpoint.core.benchmark.BenchmarkReporter\n"
                    "import org.junit.Test\n"
                    "class MultiTestBenchmarkTest {\n"
                    "    @Test\n"
                    "    fun reportedTest() {\n"
                    "        val bh = BenchmarkBlackhole()\n"
                    "        bh.consume(1L)\n"
                    '        BenchmarkReporter.recordNanos("MultiTestBenchmarkTest", "op", longArrayOf(1L))\n'
                    "    }\n"
                    "\n"
                    "    @Test\n"
                    "    fun silentTest() {\n"
                    "        val bh = BenchmarkBlackhole()\n"
                    "        bh.consume(2L)\n"
                    '        // BenchmarkReporter.recordNanos("MultiTestBenchmarkTest", "commented", longArrayOf(1L))\n'
                    "    }\n"
                    "}\n"
                )

            errors = report_benchmarks.validate_benchmark_suite_sources(tmp)
            self.assertEqual(len(errors), 1)
            self.assertIn("MultiTestBenchmarkTest.silentTest", errors[0]["message"])
            self.assertIn("BenchmarkReporter.record*", errors[0]["message"])

    def test_validate_benchmark_suite_sources_allows_helper_delegated_and_expression_body_tests(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_path = os.path.join(
                tmp, "core", "src", "benchmarkTest", "kotlin", "HelperDelegatedBenchmarkTest.kt"
            )
            os.makedirs(os.path.dirname(suite_path), exist_ok=True)
            with open(suite_path, "w", encoding="utf-8") as fh:
                fh.write(
                    "package app.linkpoint.core\n"
                    "import app.linkpoint.core.benchmark.BenchmarkBlackhole\n"
                    "import app.linkpoint.core.benchmark.BenchmarkReporter\n"
                    "import org.junit.Test\n"
                    "class HelperDelegatedBenchmarkTest {\n"
                    "    private fun recordInner(samples: LongArray) {\n"
                    '        BenchmarkReporter.recordNanos("HelperDelegatedBenchmarkTest", "op", samples)\n'
                    "    }\n"
                    "\n"
                    "    private fun runHelper() {\n"
                    "        val bh = BenchmarkBlackhole()\n"
                    "        bh.consume(42L)\n"
                    "        recordInner(longArrayOf(10L))\n"
                    "    }\n"
                    "\n"
                    "    @Test\n"
                    "    fun delegatesToHelper() {\n"
                    "        runHelper()\n"
                    "    }\n"
                    "\n"
                    "    @Test\n"
                    "    fun expressionBodyTest() = runBlocking {\n"
                    "        runHelper()\n"
                    "    }\n"
                    "}\n"
                )

            errors = report_benchmarks.validate_benchmark_suite_sources(tmp)
            self.assertEqual(errors, [])

    def test_validate_benchmark_suite_sources_detects_missing_blackhole(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_path = os.path.join(
                tmp, "app", "src", "benchmarkTest", "kotlin", "NoBlackholeBenchmarkTest.kt"
            )
            os.makedirs(os.path.dirname(suite_path), exist_ok=True)
            with open(suite_path, "w", encoding="utf-8") as fh:
                fh.write(
                    "package app.linkpoint.viewer\n"
                    "import app.linkpoint.core.benchmark.BenchmarkReporter\n"
                    "import org.junit.Test\n"
                    "class NoBlackholeBenchmarkTest {\n"
                    "    @Test\n"
                    "    fun reportedWithoutBlackhole() {\n"
                    "        // BenchmarkBlackhole is only mentioned in a comment here\n"
                    '        BenchmarkReporter.recordNanos("NoBlackholeBenchmarkTest", "op", longArrayOf(1L))\n'
                    "    }\n"
                    "}\n"
                )

            errors = report_benchmarks.validate_benchmark_suite_sources(tmp)
            self.assertEqual(len(errors), 1)
            self.assertIn("NoBlackholeBenchmarkTest", errors[0]["message"])
            self.assertIn("BenchmarkBlackhole", errors[0]["message"])

    def test_committed_jvm_benchmark_baseline_passes_existing_suite_level_checks(self) -> None:
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        baseline_path = os.path.join(repo_root, "tools", "ci", "benchmark_baseline.json")
        workflow_path = os.path.join(repo_root, ".github", "workflows", "benchmark-baseline-refresh.yml")
        with mock.patch.object(sys, "stdout", io.StringIO()):
            rc = report_benchmarks.main([
                "--validate-baseline", baseline_path,
                "--require-commit",
                "--require-max-spread",
                "--check-refresh-workflow", workflow_path,
                "--check-suites-root", repo_root,
                "--require-static-benchmark-metrics",
            ])
        self.assertEqual(rc, 0)

    def test_validate_baseline_requires_run_provenance_with_static_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            suite_file = os.path.join(
                tmp, "core", "src", "benchmarkTest", "kotlin", "app", "linkpoint", "core", "ProvenanceBenchmarkTest.kt"
            )
            os.makedirs(os.path.dirname(suite_file), exist_ok=True)
            with open(suite_file, "w", encoding="utf-8") as fh:
                fh.write(
                    'package app.linkpoint.core\n'
                    'class ProvenanceBenchmarkTest {\n'
                    '    fun run() {\n'
                    '        BenchmarkReporter.recordNanos(suite = "ProvenanceBenchmarkTest", metric = "tracked_op", samplesNanos = longArrayOf())\n'
                    '    }\n'
                    '}\n'
                )
            benchmarks = {
                "ProvenanceBenchmarkTest::tracked_op": {
                    "suite": "ProvenanceBenchmarkTest",
                    "metric": "tracked_op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 1.0,
                    "p95": 1.4,
                },
            }
            digest = report_benchmarks.compute_benchmarks_digest(benchmarks)
            baseline_doc = {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 50.0,
                    "minDeltaAbs": 0.05,
                    "minSamples": 30,
                    "maxP95ToMedianRatio": 4.0,
                },
                "commit": {
                    "sha": "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678",
                    "ref": "main",
                    "timestampUtc": "2026-12-24T07:00:00Z",
                    "benchmarksSha256": digest,
                },
                "benchmarks": benchmarks,
            }
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, baseline_doc)

            # Without workflow/runId, --require-run-provenance fails.
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc_no_prov = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--require-commit",
                    "--require-run-provenance",
                    "--require-max-spread",
                    "--check-suites-root", tmp,
                    "--require-static-benchmark-metrics",
                ])
            self.assertEqual(rc_no_prov, 1)
            self.assertIn("commit.workflow", stderr_buf.getvalue())

            # With workflow + runId + matching static metric, strict validation passes.
            baseline_doc["commit"]["workflow"] = "Benchmark Baseline Refresh"
            baseline_doc["commit"]["runId"] = "51532623902"
            _write_json(baseline_path, baseline_doc)
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_ok = report_benchmarks.main([
                    "--validate-baseline", baseline_path,
                    "--require-commit",
                    "--require-run-provenance",
                    "--require-max-spread",
                    "--check-suites-root", tmp,
                    "--require-static-benchmark-metrics",
                ])
            self.assertEqual(rc_ok, 0)

    def test_unbaselined_renderer_trace_metrics_emit_step_summary_warning_banner(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            report_dir = os.path.join(tmp, "reports")
            summary_path = os.path.join(tmp, "summary.md")

            baseline_doc = {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 30.0,
                    "hardThresholdPct": 75.0,
                    "p95SoftThresholdPct": 50.0,
                    "p95HardThresholdPct": 120.0,
                    "minDeltaAbs": 10.0,
                    "minDeltaRelCap": 0.15,
                    "minSamples": 5,
                },
                "benchmarks": {
                    "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50": {
                        "suite": "FrameTimingBenchmark",
                        "metric": "viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": 20.0,
                        "p95": 24.0,
                        "tier": "pr",
                    },
                },
            }
            _write_json(baseline_path, baseline_doc)

            cases = [
                {
                    "metric": "viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 20.5,
                    "p95": 24.5,
                },
            ]
            for trace_metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS:
                for pct, median_val in (("P50", 12.0), ("P95", 16.0), ("P99", 20.0)):
                    cases.append({
                        "metric": f"viewportFilamentDensePbrFrameTiming.{trace_metric}.{pct}",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": median_val,
                        "p95": median_val * 1.2,
                    })
            _write_json(
                os.path.join(report_dir, "FrameTimingBenchmark.json"),
                _suite_envelope("FrameTimingBenchmark", cases),
            )

            # Without --fail-on-new: exits 0 and emits explicit warning banner in step summary.
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc = report_benchmarks.main([
                    "--title", "Macrobenchmark Comparison",
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("> [!WARNING]", summary)
            self.assertIn("Unbaselined renderer trace metrics (`STATUS_NEW`)", summary)
            expected_unbaselined = (
                len(report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS)
                * len(report_benchmarks.MACROBENCHMARK_PERCENTILES)
            )
            self.assertIn(f"{expected_unbaselined} viewport renderer trace entry/entries", summary)
            for trace_metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS:
                self.assertIn(f"`{trace_metric}`", summary)
            self.assertIn("emulator-macrobenchmark", summary)

            # With --fail-on-new: unbaselined entries become STATUS_FAIL, not STATUS_NEW banner.
            summary_fail_path = os.path.join(tmp, "summary_fail.md")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_fail = report_benchmarks.main([
                    "--title", "Macrobenchmark Comparison",
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--summary-file", summary_fail_path,
                ])
            self.assertEqual(rc_fail, 1)
            with open(summary_fail_path, encoding="utf-8") as fh:
                summary_fail = fh.read()
            self.assertNotIn("Unbaselined renderer trace metrics (`STATUS_NEW`)", summary_fail)

            # Without a committed baseline: no unbaselined-against-baseline warning banner.
            summary_no_base_path = os.path.join(tmp, "summary_no_base.md")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_no_base = report_benchmarks.main([
                    "--title", "Macrobenchmark No Baseline",
                    "--results-dir", report_dir,
                    "--summary-file", summary_no_base_path,
                ])
            self.assertEqual(rc_no_base, 0)
            with open(summary_no_base_path, encoding="utf-8") as fh:
                summary_no_base = fh.read()
            self.assertNotIn("Unbaselined renderer trace metrics (`STATUS_NEW`)", summary_no_base)

            # When all renderer trace metrics are baselined: no warning banner is emitted.
            for trace_metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS:
                for pct, median_val in (("P50", 12.0), ("P95", 16.0), ("P99", 20.0)):
                    metric_name = f"viewportFilamentDensePbrFrameTiming.{trace_metric}.{pct}"
                    baseline_doc["benchmarks"][f"FrameTimingBenchmark::{metric_name}"] = {
                        "suite": "FrameTimingBenchmark",
                        "metric": metric_name,
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": median_val,
                        "p95": median_val * 1.2,
                        "tier": "pr",
                    }
            _write_json(baseline_path, baseline_doc)
            summary_baselined_path = os.path.join(tmp, "summary_baselined.md")
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_baselined = report_benchmarks.main([
                    "--title", "Macrobenchmark Baselined",
                    "--results-dir", report_dir,
                    "--baseline", baseline_path,
                    "--summary-file", summary_baselined_path,
                ])
            self.assertEqual(rc_baselined, 0)
            with open(summary_baselined_path, encoding="utf-8") as fh:
                summary_baselined = fh.read()
            self.assertNotIn("Unbaselined renderer trace metrics (`STATUS_NEW`)", summary_baselined)

    def test_discover_native_benchmark_suites_parses_comment_stripped_suite_name(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cpp_path = os.path.join(tmp, "app", "src", "test", "cpp", "sample_native_benchmark.cpp")
            os.makedirs(os.path.dirname(cpp_path), exist_ok=True)
            with open(cpp_path, "w", encoding="utf-8") as fh:
                fh.write(
                    '#include "linkpoint_native_benchmark_json.h"\n'
                    '// constexpr const char* kSuiteName = "CommentedOutLineSuite";\n'
                    '/* constexpr const char* kSuiteName = "CommentedOutBlockSuite"; */\n'
                    'constexpr const char* kSuiteName = "NativeSampleBenchmark";\n'
                    'int main() { return 0; }\n'
                )
            jvm_path = os.path.join(tmp, "core", "src", "benchmarkTest", "kotlin", "SampleBenchmarkTest.kt")
            os.makedirs(os.path.dirname(jvm_path), exist_ok=True)
            with open(jvm_path, "w", encoding="utf-8") as fh:
                fh.write("class SampleBenchmarkTest {}\n")

            native_suites = report_benchmarks.discover_native_benchmark_suites(tmp)
            self.assertEqual(
                native_suites,
                {"NativeSampleBenchmark": "app/src/test/cpp/sample_native_benchmark.cpp"},
            )
            # Existing JVM discovery remains unchanged and excludes native C++ suites.
            jvm_suites = report_benchmarks.discover_jvm_benchmark_suites(tmp)
            self.assertEqual(
                jvm_suites,
                {"SampleBenchmarkTest": "core/src/benchmarkTest/kotlin/SampleBenchmarkTest.kt"},
            )

        # Committed repo discovers all 4 native C++ benchmark suites.
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        repo_native = report_benchmarks.discover_native_benchmark_suites(repo_root)
        self.assertEqual(
            set(repo_native.keys()),
            {
                "NativeJ2kBenchmark",
                "NativeOcclusionBenchmark",
                "NativeTexcompBenchmark",
                "NativeVorbisBenchmark",
            },
        )

    def test_validate_benchmark_suite_sources_detects_missing_native_blackhole_and_writer(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            no_bh_path = os.path.join(tmp, "app", "src", "test", "cpp", "no_blackhole_benchmark.cpp")
            no_writer_path = os.path.join(tmp, "app", "src", "test", "cpp", "no_writer_benchmark.cpp")
            valid_path = os.path.join(tmp, "app", "src", "test", "cpp", "valid_native_benchmark.cpp")
            os.makedirs(os.path.dirname(no_bh_path), exist_ok=True)

            with open(no_bh_path, "w", encoding="utf-8") as fh:
                fh.write(
                    'constexpr const char* kSuiteName = "NoBlackholeNativeBenchmark";\n'
                    'int main() {\n'
                    '    // linkpoint::bench::Blackhole bh;\n'
                    '    auto res = linkpoint::bench::summarize_nanos(kSuiteName, "op", samples);\n'
                    '    linkpoint::bench::write_suite_report_json("out.json", kSuiteName, {res});\n'
                    '    return 0;\n'
                    '}\n'
                )
            with open(no_writer_path, "w", encoding="utf-8") as fh:
                fh.write(
                    'constexpr const char* kSuiteName = "NoWriterNativeBenchmark";\n'
                    'int main() {\n'
                    '    linkpoint::bench::Blackhole bh;\n'
                    '    bh.consume(1);\n'
                    '    /* linkpoint::bench::write_suite_report_json("out.json", kSuiteName, {}); */\n'
                    '    return 0;\n'
                    '}\n'
                )
            with open(valid_path, "w", encoding="utf-8") as fh:
                fh.write(
                    'constexpr const char* kSuiteName = "ValidNativeBenchmark";\n'
                    'int main() {\n'
                    '    linkpoint::bench::Blackhole bh;\n'
                    '    bh.consume(1);\n'
                    '    auto res = linkpoint::bench::summarize_nanos(kSuiteName, "op", samples);\n'
                    '    linkpoint::bench::write_suite_report_json("out.json", kSuiteName, {res});\n'
                    '    return 0;\n'
                    '}\n'
                )

            errors = report_benchmarks.validate_benchmark_suite_sources(tmp)
            self.assertEqual(len(errors), 2)
            by_file = {e["file"]: e["message"] for e in errors}
            self.assertIn("linkpoint::bench::Blackhole", by_file["app/src/test/cpp/no_blackhole_benchmark.cpp"])
            self.assertIn("write_suite_report_json", by_file["app/src/test/cpp/no_writer_benchmark.cpp"])
            self.assertNotIn("app/src/test/cpp/valid_native_benchmark.cpp", by_file)

    def test_validate_benchmark_suite_completeness_enforces_native_runtime_and_baseline_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cpp_path = os.path.join(tmp, "app", "src", "test", "cpp", "codec_benchmark.cpp")
            os.makedirs(os.path.dirname(cpp_path), exist_ok=True)
            cpp_source = (
                'constexpr const char* kSuiteName = "NativeCodecBenchmark";\n'
                'int main() {\n'
                '    linkpoint::bench::Blackhole bh;\n'
                '    bh.consume(42);\n'
                '    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {\n'
                '        linkpoint::bench::summarize_nanos(kSuiteName, "decode_fast", ns1),\n'
                '        linkpoint::bench::summarize_nanos("NativeCodecBenchmark", "decode_slow", ns2, 1000.0, "us"),\n'
                '        // linkpoint::bench::summarize_nanos(kSuiteName, "commented_line_metric", ns3),\n'
                '        /* linkpoint::bench::summarize_nanos(kSuiteName, "commented_block_metric", ns4), */\n'
                '    };\n'
                '    linkpoint::bench::write_suite_report_json("out.json", kSuiteName, results);\n'
                '    return 0;\n'
                '}\n'
            )
            with open(cpp_path, "w", encoding="utf-8") as fh:
                fh.write(cpp_source)

            extracted = report_benchmarks.extract_static_native_benchmark_metrics(cpp_source, "NativeCodecBenchmark")
            self.assertEqual(
                extracted,
                [
                    ("NativeCodecBenchmark", "decode_fast"),
                    ("NativeCodecBenchmark", "decode_slow"),
                ],
            )

            # Missing runtime report for native suite is detected.
            runtime_errors = report_benchmarks.validate_benchmark_suite_completeness(
                tmp,
                reported_suites=set(),
            )
            self.assertEqual(len(runtime_errors), 1)
            self.assertIn("NativeCodecBenchmark", runtime_errors[0]["message"])
            self.assertIn("produced no JSON benchmark report", runtime_errors[0]["message"])

            # Missing native metric from baseline is detected when require_static_metrics=True.
            partial_baseline = {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 50.0,
                    "minDeltaAbs": 0.05,
                    "maxP95ToMedianRatio": 4.0,
                },
                "benchmarks": {
                    "NativeCodecBenchmark::decode_fast": {
                        "suite": "NativeCodecBenchmark",
                        "metric": "decode_fast",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 30,
                        "median": 5.0,
                        "p95": 6.0,
                    },
                },
            }
            missing_metric_errors = report_benchmarks.validate_benchmark_suite_completeness(
                tmp,
                reported_suites={"NativeCodecBenchmark"},
                baseline_doc=partial_baseline,
                require_static_metrics=True,
            )
            self.assertEqual(len(missing_metric_errors), 1)
            self.assertIn("NativeCodecBenchmark::decode_slow", missing_metric_errors[0]["message"])

            # Complete baseline + runtime report passes cleanly.
            partial_baseline["benchmarks"]["NativeCodecBenchmark::decode_slow"] = {
                "suite": "NativeCodecBenchmark",
                "metric": "decode_slow",
                "unit": "us",
                "direction": "lower_is_better",
                "sampleCount": 30,
                "median": 12.0,
                "p95": 15.0,
            }
            ok_errors = report_benchmarks.validate_benchmark_suite_completeness(
                tmp,
                reported_suites={"NativeCodecBenchmark"},
                baseline_doc=partial_baseline,
                require_static_metrics=True,
            )
            self.assertEqual(ok_errors, [])

    def test_resolve_noise_floor_explicit_us_and_bytes_floors(self) -> None:
        self.assertEqual(report_benchmarks.DEFAULT_MIN_DELTA_ABS_BY_UNIT["us"], 0.5)
        self.assertEqual(report_benchmarks.DEFAULT_MIN_DELTA_ABS_BY_UNIT["bytes"], 0.0)

        # Non-zero `us` metrics resolve from the 0.5 us floor, capped at 15% of median.
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(10.0, "us", default_min_abs=0.05),
            0.5,
        )
        self.assertAlmostEqual(
            report_benchmarks.resolve_noise_floor(1.0, "us", default_min_abs=0.05),
            0.15,
        )
        # Zero-median `bytes` metrics resolve strictly to 0.0 (not default_min_abs=0.05).
        self.assertEqual(
            report_benchmarks.resolve_noise_floor(0.0, "bytes", default_min_abs=0.05),
            0.0,
        )

    def test_validate_baseline_document_rejects_unmapped_unit_and_accepts_explicit_default(self) -> None:
        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "minDeltaAbs": 0.05,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "CustomSuite::throughput": {
                    "suite": "CustomSuite",
                    "metric": "throughput",
                    "unit": "frames/s",
                    "direction": "higher_is_better",
                    "sampleCount": 30,
                    "median": 60.0,
                    "p95": 62.0,
                },
            },
        }
        with self.assertRaisesRegex(ValueError, "uses unit 'frames/s' which is absent from effective minDeltaAbsByUnit"):
            report_benchmarks.validate_baseline_document(baseline, source="custom_baseline.json")

        # Declaring an explicit floor in defaults.minDeltaAbsByUnit makes validation succeed.
        baseline["defaults"]["minDeltaAbsByUnit"] = {"frames/s": 0.5}
        validated = report_benchmarks.validate_baseline_document(baseline, source="custom_baseline.json")
        self.assertEqual(validated["benchmarks"]["CustomSuite::throughput"]["unit"], "frames/s")

    def test_parsed_opensim_and_macrobenchmark_reports_emit_manifest_tier_and_execution_mode(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            opensim_dir = os.path.join(tmp, "opensim")
            macro_dir = os.path.join(tmp, "macro")
            os.makedirs(opensim_dir)
            os.makedirs(macro_dir)

            _write_json(
                os.path.join(opensim_dir, "dense-pbr.json"),
                {
                    "manifestVersion": 1,
                    "tierId": "dense-pbr",
                    "executionMode": "headless-jvm-protocol",
                    "profile": "dense-pbr",
                    "loginDurationMs": 500.0,
                    "materialDecodeTotalMs": 120.0,
                    "materialsRequested": 6,
                },
            )
            _write_json(
                os.path.join(macro_dir, "benchmarkData.json"),
                {
                    "benchmarks": [
                        {
                            "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                            "name": "viewportFilamentDensePbrFrameTiming",
                            "repeatIterations": 5,
                            "sampledMetrics": {
                                "frameDurationCpuMs": {
                                    "P50": 12.5,
                                    "P95": 16.0,
                                    "P99": 18.0,
                                    "runs": [[12.0, 12.5, 13.0, 14.0, 16.0]],
                                },
                            },
                        },
                    ],
                },
            )

            opensim_records, opensim_errors, _ = report_benchmarks.parse_benchmark_reports(opensim_dir)
            self.assertEqual(opensim_errors, [])
            opensim_rec = opensim_records["dense-pbr::materialDecodeTotalMs"]
            self.assertEqual(opensim_rec["manifestVersion"], 1)
            self.assertEqual(opensim_rec["tierId"], "dense-pbr")
            self.assertEqual(opensim_rec["executionMode"], "headless-jvm-protocol")

            macro_records, macro_errors, _ = report_benchmarks.parse_benchmark_reports(macro_dir)
            self.assertEqual(macro_errors, [])
            macro_rec = macro_records["FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50"]
            self.assertEqual(macro_rec["manifestVersion"], 1)
            self.assertEqual(macro_rec["tierId"], "dense-pbr")
            self.assertEqual(macro_rec["executionMode"], "android-device-frame-timing")

    def test_fail_on_new_renderer_traces_gates_unbaselined_viewport_renderer_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            rerun_path = os.path.join(tmp, "rerun.txt")
            summary_path = os.path.join(tmp, "summary.md")

            baseline_benchmarks: dict[str, dict[str, object]] = {
                "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50": {
                    "suite": "FrameTimingBenchmark",
                    "metric": "viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 20.0,
                    "p95": 24.0,
                    "tier": "pr",
                },
            }
            for trace_metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS:
                for pct, median_val in (("P50", 12.0), ("P95", 16.0), ("P99", 20.0)):
                    key = f"FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.{trace_metric}.{pct}"
                    baseline_benchmarks[key] = {
                        "suite": "FrameTimingBenchmark",
                        "metric": f"viewportFilamentDensePbrFrameTiming.{trace_metric}.{pct}",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": median_val,
                        "p95": median_val * 1.2,
                        "tier": "pr",
                    }

            _write_json(
                baseline_path,
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 30.0,
                        "hardThresholdPct": 75.0,
                        "p95SoftThresholdPct": 50.0,
                        "p95HardThresholdPct": 120.0,
                        "minDeltaAbs": 10.0,
                        "minDeltaRelCap": 0.15,
                        "minSamples": 5,
                    },
                    "benchmarks": baseline_benchmarks,
                },
            )

            base_cases = [
                {
                    "metric": "viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 20.5,
                    "p95": 24.5,
                },
            ]
            for trace_metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS:
                for pct, median_val in (("P50", 12.2), ("P95", 16.2), ("P99", 20.2)):
                    base_cases.append({
                        "metric": f"viewportFilamentDensePbrFrameTiming.{trace_metric}.{pct}",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": median_val,
                        "p95": median_val * 1.2,
                    })

            # 1) All viewport renderer traces baselined + a new non-renderer metric -> exits 0 under --fail-on-new-renderer-traces.
            ok_dir = os.path.join(tmp, "ok_reports")
            _write_json(
                os.path.join(ok_dir, "FrameTimingBenchmark.json"),
                _suite_envelope(
                    "FrameTimingBenchmark",
                    [
                        *base_cases,
                        {
                            "metric": "nonViewportScrollFrameTiming.frameDurationCpuMs.P50",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 8.0,
                            "p95": 9.5,
                        },
                    ],
                ),
            )
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_ok = report_benchmarks.main([
                    "--title", "Renderer Trace Gate",
                    "--results-dir", ok_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new-renderer-traces",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_ok, 0)

            # 2) New viewport case emitting unbaselined renderer trace metrics -> fails hard, no p95 rerun,
            #    and still fails even under --no-fail-on-regression.
            unbaselined_trace_dir = os.path.join(tmp, "unbaselined_trace_reports")
            _write_json(
                os.path.join(unbaselined_trace_dir, "FrameTimingBenchmark.json"),
                _suite_envelope(
                    "FrameTimingBenchmark",
                    [
                        *base_cases,
                        {
                            "metric": "viewportNewSceneFrameTiming.rendererFrameDurationMs.P50",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 14.0,
                            "p95": 17.0,
                        },
                    ],
                ),
            )
            stdout_fail = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_fail):
                rc_fail = report_benchmarks.main([
                    "--title", "Renderer Trace Gate",
                    "--results-dir", unbaselined_trace_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new-renderer-traces",
                    "--no-fail-on-regression",
                    "--write-p95-rerun-suites", rerun_path,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_fail, 1)
            self.assertIn("::error", stdout_fail.getvalue())
            self.assertIn("viewportNewSceneFrameTiming.rendererFrameDurationMs.P50", stdout_fail.getvalue())
            with open(rerun_path, encoding="utf-8") as fh:
                self.assertEqual(fh.read().strip(), "")

            # 3) New viewport case omitting renderer trace metrics completely (e.g. only CPU frame timing)
            #    also fails under --fail-on-new-renderer-traces.
            missing_trace_dir = os.path.join(tmp, "missing_trace_reports")
            _write_json(
                os.path.join(missing_trace_dir, "FrameTimingBenchmark.json"),
                _suite_envelope(
                    "FrameTimingBenchmark",
                    [
                        *base_cases,
                        {
                            "metric": "viewportOmittedTracesFrameTiming.frameDurationCpuMs.P50",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 18.0,
                            "p95": 21.0,
                        },
                    ],
                ),
            )
            stdout_missing = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_missing):
                rc_missing = report_benchmarks.main([
                    "--title", "Renderer Trace Gate",
                    "--results-dir", missing_trace_dir,
                    "--baseline", baseline_path,
                    "--fail-on-new-renderer-traces",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_missing, 1)
            self.assertIn("FrameTimingBenchmark::viewportOmittedTracesFrameTiming", stdout_missing.getvalue())

            # 4) Combining --fail-on-new and --fail-on-new-renderer-traces emits a single failure per metric.
            records, parse_errors, _ = report_benchmarks.parse_benchmark_reports(unbaselined_trace_dir)
            self.assertEqual(parse_errors, [])
            baseline_doc = report_benchmarks.load_baseline(baseline_path)
            comparison = report_benchmarks.compare_against_baseline(
                records,
                baseline_doc,
                fail_on_new=True,
                fail_on_new_renderer_traces=True,
            )
            matching_failures = [
                item for item in comparison["failures"]
                if item["key"] == "FrameTimingBenchmark::viewportNewSceneFrameTiming.rendererFrameDurationMs.P50"
            ]
            self.assertEqual(len(matching_failures), 1)
            self.assertEqual(matching_failures[0]["kind"], "unbaselined_renderer_trace")

    def test_build_baseline_document_emits_workload_contract_for_canonical_tiers_without_pending_calibration(self) -> None:
        expected_contract = report_benchmarks.build_canonical_workload_contract()
        with tempfile.TemporaryDirectory() as tmp:
            opensim_dir = os.path.join(tmp, "opensim")
            os.makedirs(opensim_dir)
            for tier_id in ("sparse-baseline", "dense-pbr", "crowded-avatars", "teleport-churn"):
                _write_json(
                    os.path.join(opensim_dir, f"{tier_id}.json"),
                    {
                        "manifestVersion": 1,
                        "tierId": tier_id,
                        "executionMode": "headless-jvm-protocol",
                        "profile": tier_id,
                        "loginDurationMs": 500.0,
                        "streamSettleDurationMs": 200.0,
                        "primGeometryBuildMs": 20.0,
                        "textureDecodeTotalMs": 150.0,
                        "heapDeltaMb": 12.0,
                    },
                )
            records, errors, _ = report_benchmarks.parse_benchmark_reports(opensim_dir)
            self.assertEqual(errors, [])

            existing_with_pending = {
                "schemaVersion": 1,
                "workloadContract": {
                    **expected_contract,
                    "manifestSha256": "0" * 64,
                    "pendingCalibration": {
                        "targetManifestSha256": expected_contract["manifestSha256"],
                        "targetTierFingerprints": dict(expected_contract["tierFingerprints"]),
                        "reason": "Stale pending calibration marker.",
                    },
                },
                "defaults": {"softThresholdPct": 35.0, "hardThresholdPct": 75.0},
                "benchmarks": {},
            }
            doc = report_benchmarks.build_baseline_document(
                records,
                existing_baseline=existing_with_pending,
                provenance_workflow="OpenSim Workload Baseline Refresh",
                provenance_run_id="51999999999",
            )
            self.assertIn("workloadContract", doc)
            self.assertEqual(doc["workloadContract"], expected_contract)
            self.assertNotIn("pendingCalibration", doc["workloadContract"])
            report_benchmarks.validate_workload_contract(
                doc["workloadContract"],
                allow_pending_calibration=False,
                source="opensim-candidate.json",
            )

            # Non-canonical JVM benchmark records must not emit workloadContract.
            jvm_records = {
                "MeshDecodeBenchmark::decode_cube": {
                    "suite": "MeshDecodeBenchmark",
                    "metric": "decode_cube",
                    "unit": "us",
                    "direction": "lower_is_better",
                    "sampleCount": 15,
                    "median": 42.0,
                    "p95": 55.0,
                },
            }
            jvm_doc = report_benchmarks.build_baseline_document(jvm_records)
            self.assertNotIn("workloadContract", jvm_doc)

    def test_subsystem_renderer_trace_parsing_validation_and_optional_per_workload_gating(self) -> None:
        expected_subsystems = (
            "rendererSceneSyncDurationMs",
            "rendererAvatarSkinDurationMs",
            "rendererGpuTextureUploadDurationMs",
            "rendererTextureDecodeDurationMs",
            "rendererMeshDecodeDurationMs",
            "rendererHudRenderDurationMs",
            "rendererHudSyncDurationMs",
            "rendererProjectedLabelsDurationMs",
            "rendererSculptDecodeDurationMs",
            "rendererGpuMediaUploadDurationMs",
            "rendererEventQueuePollDurationMs",
            "rendererAssetDecodeMaterialDurationMs",
            "rendererAssetDecodeSculptMapDurationMs",
            "rendererAssetDecodeAnimationDurationMs",
            "rendererAssetDecodeSettingsDurationMs",
        )
        for metric_name in expected_subsystems:
            self.assertIn(metric_name, report_benchmarks.MACROBENCHMARK_SAMPLED_METRICS)
            self.assertIn(metric_name, report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS)
            self.assertIn(metric_name, report_benchmarks.SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS)
            self.assertNotIn(metric_name, report_benchmarks.CORE_VIEWPORT_RENDERER_TRACE_METRICS)

        def _sampled_dist(base: float) -> dict[str, object]:
            return {
                "P50": base,
                "P95": round(base * 1.25, 4),
                "P99": round(base * 1.4, 4),
                "runs": [[base, base * 1.05, base * 1.1, base * 1.2, base * 1.3]],
            }

        # Dense PBR emits all 3 core renderer traces + all subsystem traces;
        # zero-mesh sparse workload emits only the 3 core renderer traces + SceneSync/TextureDecode.
        payload = {
            "benchmarks": [
                {
                    "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                    "name": "viewportFilamentDensePbrFrameTiming",
                    "repeatIterations": 5,
                    "metrics": {
                        "frameTimingGpuBacked": {"median": 0.0, "runs": [0.0] * 5},
                        "frameTimingCpuFallback": {"median": 1.0, "runs": [1.0] * 5},
                    },
                    "sampledMetrics": {
                        "frameDurationCpuMs": _sampled_dist(14.0),
                        "rendererFrameDurationMs": _sampled_dist(12.0),
                        "rendererRenderDurationMs": _sampled_dist(7.0),
                        "rendererGpuSubmitSwapDurationMs": _sampled_dist(2.5),
                        "rendererSceneSyncDurationMs": _sampled_dist(1.8),
                        "rendererAvatarSkinDurationMs": _sampled_dist(0.9),
                        "rendererGpuTextureUploadDurationMs": _sampled_dist(1.4),
                        "rendererTextureDecodeDurationMs": _sampled_dist(3.2),
                        "rendererMeshDecodeDurationMs": _sampled_dist(2.1),
                        "rendererHudRenderDurationMs": _sampled_dist(0.6),
                        "rendererHudSyncDurationMs": _sampled_dist(0.4),
                        "rendererProjectedLabelsDurationMs": _sampled_dist(0.5),
                        "rendererSculptDecodeDurationMs": _sampled_dist(1.7),
                        "rendererGpuMediaUploadDurationMs": _sampled_dist(0.8),
                        "rendererEventQueuePollDurationMs": _sampled_dist(0.3),
                        "rendererAssetDecodeMaterialDurationMs": _sampled_dist(1.2),
                        "rendererAssetDecodeSculptMapDurationMs": _sampled_dist(1.5),
                        "rendererAssetDecodeAnimationDurationMs": _sampled_dist(0.7),
                        "rendererAssetDecodeSettingsDurationMs": _sampled_dist(0.2),
                    },
                },
                {
                    "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                    "name": "viewportFilamentSparseBaselineFrameTiming",
                    "repeatIterations": 5,
                    "metrics": {
                        "frameTimingGpuBacked": {"median": 0.0, "runs": [0.0] * 5},
                        "frameTimingCpuFallback": {"median": 1.0, "runs": [1.0] * 5},
                    },
                    "sampledMetrics": {
                        "frameDurationCpuMs": _sampled_dist(9.0),
                        "rendererFrameDurationMs": _sampled_dist(8.0),
                        "rendererRenderDurationMs": _sampled_dist(4.5),
                        "rendererGpuSubmitSwapDurationMs": _sampled_dist(1.5),
                        "rendererSceneSyncDurationMs": _sampled_dist(0.7),
                        "rendererTextureDecodeDurationMs": _sampled_dist(1.1),
                    },
                },
            ]
        }

        with tempfile.TemporaryDirectory() as tmp:
            report_path = os.path.join(tmp, "benchmarkData.json")
            _write_json(report_path, payload)
            with mock.patch.dict(
                os.environ,
                {"GITHUB_SHA": "1234567890abcdef1234567890abcdef12345678", "GITHUB_REF_NAME": "main"},
                clear=False,
            ):
                records, errors, _ = report_benchmarks.parse_benchmark_reports(report_path)
            self.assertEqual(errors, [])

            for metric_name in (*report_benchmarks.CORE_VIEWPORT_RENDERER_TRACE_METRICS, *expected_subsystems):
                for pct in report_benchmarks.MACROBENCHMARK_PERCENTILES:
                    key = f"FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.{metric_name}.{pct}"
                    self.assertIn(key, records)
                    self.assertEqual(records[key]["unit"], "ms")
                    self.assertEqual(records[key]["direction"], "lower_is_better")

            # Sparse zero-mesh workload omits MeshDecode/AvatarSkin/GpuTextureUpload cleanly.
            for omitted in (
                "rendererAvatarSkinDurationMs",
                "rendererGpuTextureUploadDurationMs",
                "rendererMeshDecodeDurationMs",
            ):
                self.assertNotIn(
                    f"FrameTimingBenchmark::viewportFilamentSparseBaselineFrameTiming.{omitted}.P50",
                    records,
                )

            existing_with_tiers = {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 30.0,
                    "hardThresholdPct": 75.0,
                    "p95SoftThresholdPct": 50.0,
                    "p95HardThresholdPct": 120.0,
                    "minDeltaAbs": 10.0,
                    "minDeltaRelCap": 0.15,
                    "minSamples": 5,
                    "maxP95ToMedianRatio": 4.0,
                },
                "benchmarks": {
                    "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50": {
                        "suite": "FrameTimingBenchmark",
                        "metric": "viewportFilamentDensePbrFrameTiming.frameDurationCpuMs.P50",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": 14.0,
                        "p95": 17.5,
                        "tier": "pr",
                    },
                    "FrameTimingBenchmark::viewportFilamentSparseBaselineFrameTiming.frameDurationCpuMs.P50": {
                        "suite": "FrameTimingBenchmark",
                        "metric": "viewportFilamentSparseBaselineFrameTiming.frameDurationCpuMs.P50",
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": 9.0,
                        "p95": 11.25,
                        "tier": "full",
                    },
                },
            }

            commit_sha = "1234567890abcdef1234567890abcdef12345678"
            with mock.patch.dict(
                os.environ,
                {"GITHUB_SHA": commit_sha, "GITHUB_REF_NAME": "main"},
                clear=False,
            ):
                candidate_doc = report_benchmarks.build_baseline_document(
                    records,
                    existing_baseline=existing_with_tiers,
                    provenance_workflow="Macrobenchmark Baseline Refresh",
                    provenance_run_id="987654321",
                )
            # All 5 subsystem metrics inherit sibling tier from frameDurationCpuMs.
            for metric_name in expected_subsystems:
                key = f"FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.{metric_name}.P50"
                self.assertEqual(candidate_doc["benchmarks"][key].get("tier"), "pr")

            # Candidate validation with --require-renderer-trace-baselines passes even though
            # sparse workload omits optional subsystem traces.
            validated = report_benchmarks.validate_baseline_document(
                candidate_doc,
                source="candidate.json",
                require_commit=True,
                require_run_provenance=True,
                require_max_spread=True,
                require_renderer_trace_baselines=True,
            )
            self.assertEqual(len(validated["benchmarks"]), len(candidate_doc["benchmarks"]))

            # Comparing the same run against the calibrated baseline with --fail-on-new-renderer-traces
            # succeeds even though sparse workload omits optional subsystem traces.
            ok_comparison = report_benchmarks.compare_against_baseline(
                records,
                validated,
                fail_on_new_renderer_traces=True,
            )
            self.assertEqual(ok_comparison["failures"], [])

            # Dropping a baselined subsystem metric from the baseline causes --fail-on-new-renderer-traces
            # to fail when the workload emits that subsystem metric.
            stripped_baseline = json.loads(json.dumps(validated))
            del stripped_baseline["benchmarks"][
                "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.rendererMeshDecodeDurationMs.P50"
            ]
            unbaselined_comparison = report_benchmarks.compare_against_baseline(
                records,
                stripped_baseline,
                fail_on_new_renderer_traces=True,
            )
            unbaselined_keys = [
                f["key"]
                for f in unbaselined_comparison["failures"]
                if f["kind"] == "unbaselined_renderer_trace"
            ]
            self.assertIn(
                "FrameTimingBenchmark::viewportFilamentDensePbrFrameTiming.rendererMeshDecodeDurationMs.P50",
                unbaselined_keys,
            )

            # Dropping a required core renderer metric still fails baseline validation.
            missing_core = json.loads(json.dumps(candidate_doc))
            del missing_core["benchmarks"][
                "FrameTimingBenchmark::viewportFilamentSparseBaselineFrameTiming.rendererRenderDurationMs.P95"
            ]
            missing_core["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
                missing_core["benchmarks"]
            )
            with self.assertRaisesRegex(ValueError, "missing 1 required renderer trace baseline"):
                report_benchmarks.validate_baseline_document(
                    missing_core,
                    source="missing_core.json",
                    require_commit=True,
                    require_run_provenance=True,
                    require_max_spread=True,
                    require_renderer_trace_baselines=True,
                )

    def test_validate_and_compare_enforce_workload_contract_and_warn_on_pending_calibration(self) -> None:
        canonical_contract = report_benchmarks.build_canonical_workload_contract()
        benchmarks = {
            "sparse-baseline::loginDurationMs": {
                "suite": "sparse-baseline",
                "metric": "loginDurationMs",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 400.0,
                "p95": 520.0,
            },
        }
        base_doc = {
            "schemaVersion": 1,
            "workloadContract": canonical_contract,
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 75.0,
                "p95SoftThresholdPct": 50.0,
                "p95HardThresholdPct": 100.0,
                "minDeltaAbs": 50.0,
                "minDeltaRelCap": 0.25,
                "minSamples": 5,
                "maxP95ToMedianRatio": 4.0,
            },
            "commit": {
                "sha": "a" * 40,
                "ref": "main",
                "timestampUtc": "2026-12-28T00:00:00Z",
                "workflow": "OpenSim Workload Baseline Refresh",
                "runId": "52000000001",
                "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(benchmarks),
            },
            "benchmarks": benchmarks,
        }

        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir, exist_ok=True)
            for idx in range(1, 6):
                _write_json(
                    os.path.join(results_dir, f"sparse-{idx}.json"),
                    {
                        "profile": "sparse-baseline",
                        "loginDurationMs": 405.0,
                    },
                )

            # 1. Calibrated baseline matching canonical_workloads.json passes both modes cleanly.
            valid_baseline = os.path.join(tmp, "valid_baseline.json")
            _write_json(valid_baseline, base_doc)
            val_out = io.StringIO()
            val_err = io.StringIO()
            with contextlib.redirect_stdout(val_out), contextlib.redirect_stderr(val_err):
                rc = report_benchmarks.main(["--validate-baseline", valid_baseline])
            self.assertEqual(rc, 0, val_err.getvalue())
            self.assertNotIn("::warning", val_out.getvalue())

            cmp_out = io.StringIO()
            with contextlib.redirect_stdout(cmp_out):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", valid_baseline,
                    "--summary-file", os.path.join(tmp, "summary_valid.md"),
                ])
            self.assertEqual(rc, 0, cmp_out.getvalue())
            self.assertNotIn("::warning", cmp_out.getvalue())

            # 2. Calibrated baseline with diverged manifestSha256 (no pendingCalibration) fails closed in both modes.
            drifted_doc = json.loads(json.dumps(base_doc))
            drifted_doc["workloadContract"]["manifestSha256"] = "0" * 64
            drifted_baseline = os.path.join(tmp, "drifted_baseline.json")
            _write_json(drifted_baseline, drifted_doc)

            with self.assertRaisesRegex(ValueError, "manifestSha256"):
                report_benchmarks.validate_baseline_document(drifted_doc, source="drifted.json")
            with self.assertRaisesRegex(ValueError, "manifestSha256"):
                report_benchmarks.load_baseline(drifted_baseline)

            val_err = io.StringIO()
            with contextlib.redirect_stderr(val_err):
                rc = report_benchmarks.main(["--validate-baseline", drifted_baseline])
            self.assertEqual(rc, 1)
            self.assertIn("manifestSha256", val_err.getvalue())

            cmp_out = io.StringIO()
            with contextlib.redirect_stdout(cmp_out):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", drifted_baseline,
                    "--summary-file", os.path.join(tmp, "summary_drifted.md"),
                ])
            self.assertEqual(rc, 1)
            self.assertIn("::error", cmp_out.getvalue())
            self.assertIn("manifestSha256", cmp_out.getvalue())

            # 3. Calibrated baseline with diverged tierFingerprint (no pendingCalibration) fails closed in both modes.
            drifted_tier_doc = json.loads(json.dumps(base_doc))
            drifted_tier_doc["workloadContract"]["tierFingerprints"]["dense-pbr"] = "f" * 64
            drifted_tier_baseline = os.path.join(tmp, "drifted_tier_baseline.json")
            _write_json(drifted_tier_baseline, drifted_tier_doc)

            val_err = io.StringIO()
            with contextlib.redirect_stderr(val_err):
                rc = report_benchmarks.main(["--validate-baseline", drifted_tier_baseline])
            self.assertEqual(rc, 1)
            self.assertIn("dense-pbr", val_err.getvalue())

            cmp_out = io.StringIO()
            with contextlib.redirect_stdout(cmp_out):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", drifted_tier_baseline,
                    "--summary-file", os.path.join(tmp, "summary_drifted_tier.md"),
                ])
            self.assertEqual(rc, 1)
            self.assertIn("dense-pbr", cmp_out.getvalue())

            # 4. Baseline carrying pendingCalibration passes with a ::warning annotation in both modes.
            pending_doc = json.loads(json.dumps(drifted_doc))
            pending_doc["workloadContract"]["pendingCalibration"] = {
                "targetManifestSha256": canonical_contract["manifestSha256"],
                "targetTierFingerprints": dict(canonical_contract["tierFingerprints"]),
                "reason": "Awaiting calibrated promotion.",
            }
            pending_baseline = os.path.join(tmp, "pending_baseline.json")
            _write_json(pending_baseline, pending_doc)

            warnings_list: list[dict[str, str]] = []
            report_benchmarks.load_baseline(
                pending_baseline,
                workload_contract_warnings=warnings_list,
            )
            self.assertEqual(len(warnings_list), 1)
            self.assertIn("pendingCalibration", warnings_list[0]["message"])

            val_out = io.StringIO()
            with contextlib.redirect_stdout(val_out):
                rc = report_benchmarks.main(["--validate-baseline", pending_baseline])
            self.assertEqual(rc, 0)
            self.assertIn("::warning", val_out.getvalue())
            self.assertIn("pendingCalibration", val_out.getvalue())

            cmp_out = io.StringIO()
            with contextlib.redirect_stdout(cmp_out):
                rc = report_benchmarks.main([
                    "--results-dir", results_dir,
                    "--baseline", pending_baseline,
                    "--summary-file", os.path.join(tmp, "summary_pending.md"),
                ])
            self.assertEqual(rc, 0)
            self.assertIn("::warning", cmp_out.getvalue())
            self.assertIn("pendingCalibration", cmp_out.getvalue())

            # 5. Subset validation via required_tiers accepts matching subset and rejects mismatched digest.
            subset_contract = {
                "manifest": canonical_contract["manifest"],
                "schemaVersion": canonical_contract["schemaVersion"],
                "manifestSha256": canonical_contract["manifestSha256"],
                "tierFingerprints": {
                    "teleport-churn": canonical_contract["tierFingerprints"]["teleport-churn"],
                },
            }
            report_benchmarks.validate_workload_contract(
                subset_contract,
                allow_pending_calibration=False,
                required_tiers=("teleport-churn",),
                source="pss-soak.json",
            )
            bad_subset = json.loads(json.dumps(subset_contract))
            bad_subset["tierFingerprints"]["teleport-churn"] = "0" * 64
            with self.assertRaisesRegex(ValueError, "teleport-churn"):
                report_benchmarks.validate_workload_contract(
                    bad_subset,
                    allow_pending_calibration=False,
                    required_tiers=("teleport-churn",),
                    source="pss-soak.json",
                )

    def test_scene_rez_metrics_and_heavy_combined_tier_inference(self) -> None:
        self.assertEqual(
            report_benchmarks._infer_macrobenchmark_tier_id("viewportFilamentHeavyCombinedFrameTiming"),
            "heavy-combined",
        )
        self.assertEqual(
            report_benchmarks._infer_macrobenchmark_tier_id("sceneRezFilamentHeavyCombinedLogin"),
            "heavy-combined",
        )
        with tempfile.TemporaryDirectory() as tmp:
            macro_path = os.path.join(tmp, "macrobenchmark-benchmarkData.json")
            _write_json(
                macro_path,
                {
                    "context": {"build": {"device": "emu"}},
                    "benchmarks": [
                        {
                            "name": "sceneRezFilamentHeavyCombinedLogin",
                            "className": "app.linkpoint.macrobenchmark.SceneRezBenchmark",
                            "metrics": {
                                "timeToFirst3DFrameMs": {
                                    "minimum": 210.0,
                                    "maximum": 260.0,
                                    "median": 230.0,
                                    "runs": [210.0, 225.0, 230.0, 245.0, 260.0],
                                },
                                "sceneRez90Ms": {
                                    "minimum": 900.0,
                                    "maximum": 1100.0,
                                    "median": 980.0,
                                    "runs": [900.0, 950.0, 980.0, 1020.0, 1100.0],
                                },
                                "sceneRez100Ms": {
                                    "minimum": 1200.0,
                                    "maximum": 1450.0,
                                    "median": 1300.0,
                                    "runs": [1200.0, 1250.0, 1300.0, 1380.0, 1450.0],
                                },
                            },
                        }
                    ],
                },
            )
            records, errors, file_count = report_benchmarks.parse_benchmark_reports([macro_path])
            self.assertEqual(errors, [])
            self.assertEqual(file_count, 1)
            for metric_name in ("timeToFirst3DFrameMs", "sceneRez90Ms", "sceneRez100Ms"):
                key = f"SceneRezBenchmark::sceneRezFilamentHeavyCombinedLogin.{metric_name}"
                self.assertIn(key, records)
                self.assertEqual(records[key]["unit"], "ms")
                self.assertEqual(records[key]["sampleCount"], 5)
                self.assertEqual(records[key]["tierId"], "heavy-combined")

    def test_validate_workload_contract_rejects_stale_pending_calibration_targets(self) -> None:
        canonical_contract = report_benchmarks.build_canonical_workload_contract()
        base_contract = {
            **canonical_contract,
            "manifestSha256": "0" * 64,
            "tierFingerprints": {
                tier_id: "1" * 64 for tier_id in canonical_contract["tierFingerprints"]
            },
        }

        # 1. Missing targetManifestSha256 is rejected.
        missing_target = {
            **base_contract,
            "pendingCalibration": {
                "reason": "Missing target digest.",
            },
        }
        with self.assertRaisesRegex(ValueError, "targetManifestSha256 must be a 64-character"):
            report_benchmarks.validate_workload_contract(
                missing_target,
                allow_pending_calibration=True,
                source="missing_target.json",
            )

        # 2. Stale targetManifestSha256 that lags canonical_workloads.json is rejected.
        stale_manifest_target = {
            **base_contract,
            "pendingCalibration": {
                "targetManifestSha256": "2" * 64,
                "targetTierFingerprints": dict(canonical_contract["tierFingerprints"]),
                "reason": "Stale target manifest digest.",
            },
        }
        with self.assertRaisesRegex(ValueError, "targetManifestSha256 .* is stale"):
            report_benchmarks.validate_workload_contract(
                stale_manifest_target,
                allow_pending_calibration=True,
                source="stale_manifest.json",
            )

        # 3. Stale targetTierFingerprints entry is rejected.
        stale_tier_fps = dict(canonical_contract["tierFingerprints"])
        stale_tier_fps["dense-pbr"] = "3" * 64
        stale_tier_target = {
            **base_contract,
            "pendingCalibration": {
                "targetManifestSha256": canonical_contract["manifestSha256"],
                "targetTierFingerprints": stale_tier_fps,
                "reason": "Stale target tier fingerprint.",
            },
        }
        with self.assertRaisesRegex(ValueError, "targetTierFingerprints\\['dense-pbr'\\] .* is stale"):
            report_benchmarks.validate_workload_contract(
                stale_tier_target,
                allow_pending_calibration=True,
                source="stale_tier.json",
            )

        # 4. CLI --validate-baseline fails closed on stale pendingCalibration targetManifestSha256.
        with tempfile.TemporaryDirectory() as tmp:
            stale_baseline = os.path.join(tmp, "stale_pending_baseline.json")
            _write_json(
                stale_baseline,
                {
                    "schemaVersion": 1,
                    "workloadContract": stale_manifest_target,
                    "defaults": {"softThresholdPct": 30.0, "hardThresholdPct": 75.0},
                    "benchmarks": {
                        "FrameTimingBenchmark::viewportDense.frameDurationCpuMs.P50": {
                            "suite": "FrameTimingBenchmark",
                            "metric": "viewportDense.frameDurationCpuMs.P50",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": 12.0,
                            "p95": 15.0,
                        }
                    },
                },
            )
            val_err = io.StringIO()
            with contextlib.redirect_stderr(val_err):
                rc = report_benchmarks.main(["--validate-baseline", stale_baseline])
            self.assertEqual(rc, 1)
            self.assertIn("targetManifestSha256", val_err.getvalue())
            self.assertIn("is stale", val_err.getvalue())

    def test_region_crossing_opensim_and_macrobenchmark_reporting(self) -> None:
        self.assertEqual(
            report_benchmarks._infer_macrobenchmark_tier_id("viewportFilamentRegionCrossingFrameTiming"),
            "region-crossing",
        )
        self.assertIn("region-crossing", report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE)
        self.assertIn(
            "borderCrossingAvgDurationMs",
            report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE["region-crossing"],
        )
        with tempfile.TemporaryDirectory() as tmp:
            report_path = os.path.join(tmp, "region-crossing.json")
            _write_json(
                report_path,
                {
                    "manifestVersion": 1,
                    "manifestSha256": report_benchmarks.compute_canonical_manifest_sha256(),
                    "tierId": "region-crossing",
                    "executionMode": report_benchmarks.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
                    "profile": "region-crossing",
                    "seed": 1337,
                    "regions": ["Test Isle", "Neighbour Isle", "Churn Isle"],
                    "accountsProvisioned": 2,
                    "accountsConnected": 1,
                    "loginDurationMs": 900.0,
                    "streamSettleDurationMs": 450.0,
                    "primGeometryBuildMs": 18.0,
                    "textureDecodeTotalMs": 620.0,
                    "meshesRequested": 4,
                    "meshDecodeTotalMs": 11.0,
                    "borderCrossingCyclesCompleted": 2,
                    "borderCrossingCount": 8,
                    "borderCrossingTotalDurationMs": 9600.0,
                    "borderCrossingAvgDurationMs": 1200.0,
                    "borderCrossingTextureFetches": 84,
                    "borderCrossingDistinctTexturesSeen": 84,
                    "borderCrossingCacheEvictions": 32,
                    "totalAsset404Count": 0,
                    "heapDeltaMb": 3.5,
                },
            )
            records, errors, file_count = report_benchmarks.parse_benchmark_reports([tmp])
            self.assertEqual(file_count, 1)
            self.assertEqual(errors, [])
            key = "region-crossing::borderCrossingAvgDurationMs"
            self.assertIn(key, records)
            self.assertEqual(records[key]["median"], 1200.0)
            self.assertEqual(records[key]["unit"], "ms")

    def test_opensim_workload_strict_canonical_tier_metric_validation(self) -> None:
        canonical_metrics = report_benchmarks._canonical_opensim_metrics_by_profile()
        self.assertEqual(
            set(canonical_metrics.keys()),
            set(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE.keys()),
        )
        for tier_id, expected_metrics in canonical_metrics.items():
            self.assertEqual(
                expected_metrics,
                report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE[tier_id],
                f"Expected canonical derived metrics to match OPENSIM_WORKLOAD_METRICS_BY_PROFILE for {tier_id}",
            )

        # Valid heavy-combined report extracts bomBakeDurationMs and all other required metrics.
        valid_heavy_payload: dict[str, object] = {
            "profile": "heavy-combined",
            "loginDurationMs": 4200.0,
            "streamSettleDurationMs": 3100.0,
            "primGeometryBuildMs": 85.0,
            "textureDecodeTotalMs": 2900.0,
            "meshesRequested": 8,
            "meshDecodeTotalMs": 640.0,
            "sculptsRequested": 12,
            "sculptDecodeTotalMs": 190.0,
            "materialsRequested": 8,
            "materialDecodeTotalMs": 210.0,
            "bomWearablesBakedCount": 44,
            "bomBakeDurationMs": 72.5,
            "heapDeltaMb": 19.2,
        }
        heavy_samples = report_benchmarks._extract_opensim_workload_samples(valid_heavy_payload)
        heavy_metrics = {metric: val for _, metric, _, _, val, _ in heavy_samples}
        self.assertEqual(set(heavy_metrics.keys()), set(canonical_metrics["heavy-combined"]))
        self.assertEqual(heavy_metrics["bomBakeDurationMs"], 72.5)

        # Broken heavy-combined report with bomWearablesBakedCount=0 must fail whether
        # bomBakeDurationMs is 0, None, or omitted.
        for variant_name, bad_payload in (
            ("zero_duration", {**valid_heavy_payload, "bomWearablesBakedCount": 0, "bomBakeDurationMs": 0.0}),
            ("null_duration", {**valid_heavy_payload, "bomWearablesBakedCount": 0, "bomBakeDurationMs": None}),
            (
                "omitted_duration",
                {
                    k: v
                    for k, v in valid_heavy_payload.items()
                    if k != "bomBakeDurationMs"
                }
                | {"bomWearablesBakedCount": 0},
            ),
        ):
            with self.subTest(variant=variant_name):
                with self.assertRaisesRegex(
                    ValueError,
                    r"heavy-combined::bomBakeDurationMs.*bomWearablesBakedCount=0",
                ):
                    report_benchmarks._extract_opensim_workload_samples(bad_payload)

        # parse_benchmark_reports surfaces the violation as a parse error so CI fails.
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "heavy-combined.json")
            _write_json(
                bad_path,
                {
                    **valid_heavy_payload,
                    "bomWearablesBakedCount": 0,
                    "bomBakeDurationMs": None,
                },
            )
            records, errors, file_count = report_benchmarks.parse_benchmark_reports([tmp])
            self.assertEqual(file_count, 1)
            self.assertEqual(records, {})
            self.assertEqual(len(errors), 1)
            self.assertIn("heavy-combined::bomBakeDurationMs", errors[0]["message"])
            self.assertIn("bomWearablesBakedCount=0", errors[0]["message"])

        # Strict zero-count rejection applies to every count-guarded metric required by a canonical tier.
        required_count_cases = (
            ("dense-pbr", "meshesRequested", "meshDecodeTotalMs"),
            ("dense-pbr", "sculptsRequested", "sculptDecodeTotalMs"),
            ("dense-pbr", "materialsRequested", "materialDecodeTotalMs"),
            ("crowded-avatars", "meshesRequested", "meshDecodeTotalMs"),
            ("crowded-avatars", "bomWearablesBakedCount", "bomBakeDurationMs"),
            ("teleport-churn", "meshesRequested", "meshDecodeTotalMs"),
            ("teleport-churn", "teleportCount", "teleportAvgDurationMs"),
            ("heavy-combined", "meshesRequested", "meshDecodeTotalMs"),
            ("heavy-combined", "sculptsRequested", "sculptDecodeTotalMs"),
            ("heavy-combined", "materialsRequested", "materialDecodeTotalMs"),
            ("heavy-combined", "bomWearablesBakedCount", "bomBakeDurationMs"),
            ("region-crossing", "meshesRequested", "meshDecodeTotalMs"),
            ("region-crossing", "borderCrossingCount", "borderCrossingAvgDurationMs"),
        )
        for profile_id, count_field, metric_name in required_count_cases:
            with self.subTest(profile=profile_id, count_field=count_field):
                with self.assertRaisesRegex(
                    ValueError,
                    rf"{re.escape(profile_id)}::{re.escape(metric_name)}.*{re.escape(count_field)}=0",
                ):
                    report_benchmarks._extract_opensim_workload_samples({
                        "profile": profile_id,
                        "loginDurationMs": 1000.0,
                        count_field: 0,
                        metric_name: 0.0,
                    })

    def test_require_scene_rez_baselines_validates_complete_and_rejects_missing(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        emulator_baseline = os.path.join(repo_root, "tools", "ci", "macrobenchmark_baseline.json")
        with open(emulator_baseline, encoding="utf-8") as fh:
            base_doc = json.load(fh)

        with tempfile.TemporaryDirectory() as tmp:
            # 1. Existing committed baseline without SceneRezBenchmark entries fails when required.
            no_rez_path = os.path.join(tmp, "no_scene_rez.json")
            _write_json(no_rez_path, base_doc)
            stderr_no_rez = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_no_rez):
                rc_no_rez = report_benchmarks.main([
                    "--validate-baseline", no_rez_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--require-scene-rez-baselines",
                ])
            self.assertEqual(rc_no_rez, 1)
            self.assertIn("--require-scene-rez-baselines", stderr_no_rez.getvalue())

            # 2. Candidate with only cold SceneRezBenchmark case is rejected because warm cases are required.
            cold_only_benchmarks = dict(base_doc["benchmarks"])
            for metric_name, med, p95 in (
                ("timeToFirst3DFrameMs", 240.0, 310.0),
                ("sceneRez90Ms", 950.0, 1180.0),
                ("sceneRez100Ms", 1320.0, 1620.0),
            ):
                metric = f"sceneRezFilamentDensePbrLogin.{metric_name}"
                cold_only_benchmarks[f"SceneRezBenchmark::{metric}"] = {
                    "suite": "SceneRezBenchmark",
                    "metric": metric,
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": med,
                    "p95": p95,
                    "tier": "pr",
                }
            cold_only_doc = {
                **base_doc,
                "benchmarks": cold_only_benchmarks,
                "commit": {
                    **base_doc["commit"],
                    "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(cold_only_benchmarks),
                },
            }
            cold_only_path = os.path.join(tmp, "cold_only_scene_rez.json")
            _write_json(cold_only_path, cold_only_doc)
            stderr_cold_only = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_cold_only):
                rc_cold_only = report_benchmarks.main([
                    "--validate-baseline", cold_only_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--require-scene-rez-baselines",
                ])
            self.assertEqual(rc_cold_only, 1)
            self.assertIn("WarmLogin", stderr_cold_only.getvalue())
            self.assertIn("WarmReturnTeleport", stderr_cold_only.getvalue())

            # 3. Candidate with cold + WarmLogin + WarmReturnTeleport cases (all 3 metrics each) passes.
            valid_benchmarks = dict(cold_only_benchmarks)
            for warm_case in (
                "sceneRezFilamentDensePbrWarmLogin",
                "sceneRezFilamentWarmReturnTeleport",
            ):
                for metric_name, med, p95 in (
                    ("timeToFirst3DFrameMs", 140.0, 190.0),
                    ("sceneRez90Ms", 320.0, 410.0),
                    ("sceneRez100Ms", 420.0, 530.0),
                ):
                    metric = f"{warm_case}.{metric_name}"
                    valid_benchmarks[f"SceneRezBenchmark::{metric}"] = {
                        "suite": "SceneRezBenchmark",
                        "metric": metric,
                        "unit": "ms",
                        "direction": "lower_is_better",
                        "sampleCount": 5,
                        "median": med,
                        "p95": p95,
                        "tier": "full",
                    }
            valid_doc = {
                **base_doc,
                "benchmarks": valid_benchmarks,
                "commit": {
                    **base_doc["commit"],
                    "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(valid_benchmarks),
                },
            }
            valid_path = os.path.join(tmp, "valid_scene_rez.json")
            _write_json(valid_path, valid_doc)
            with mock.patch.object(sys, "stdout", io.StringIO()):
                rc_valid = report_benchmarks.main([
                    "--validate-baseline", valid_path,
                    "--require-commit",
                    "--require-max-spread",
                    "--require-scene-rez-baselines",
                ])
            self.assertEqual(rc_valid, 0)

            # 4. Missing either warm case individually is rejected.
            for omitted_warm_case, expected_token in (
                ("sceneRezFilamentDensePbrWarmLogin", "WarmLogin"),
                ("sceneRezFilamentWarmReturnTeleport", "WarmReturnTeleport"),
            ):
                missing_warm_benchmarks = {
                    k: v
                    for k, v in valid_benchmarks.items()
                    if not k.startswith(f"SceneRezBenchmark::{omitted_warm_case}.")
                }
                missing_warm_doc = {
                    **base_doc,
                    "benchmarks": missing_warm_benchmarks,
                    "commit": {
                        **base_doc["commit"],
                        "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(missing_warm_benchmarks),
                    },
                }
                missing_warm_path = os.path.join(tmp, f"missing_{expected_token}.json")
                _write_json(missing_warm_path, missing_warm_doc)
                stderr_missing_warm = io.StringIO()
                with mock.patch.object(sys, "stderr", stderr_missing_warm):
                    rc_missing_warm = report_benchmarks.main([
                        "--validate-baseline", missing_warm_path,
                        "--require-commit",
                        "--require-max-spread",
                        "--require-scene-rez-baselines",
                    ])
                self.assertEqual(rc_missing_warm, 1)
                self.assertIn(expected_token, stderr_missing_warm.getvalue())

            # 5. Missing any single required SceneRezBenchmark metric on cold or warm cases is rejected.
            for case_name in (
                "sceneRezFilamentDensePbrLogin",
                "sceneRezFilamentDensePbrWarmLogin",
                "sceneRezFilamentWarmReturnTeleport",
            ):
                for omitted_metric in report_benchmarks.SCENE_REZ_REQUIRED_METRICS:
                    dropped_benchmarks = dict(valid_benchmarks)
                    missing_key = f"SceneRezBenchmark::{case_name}.{omitted_metric}"
                    del dropped_benchmarks[missing_key]
                    dropped_doc = {
                        **base_doc,
                        "benchmarks": dropped_benchmarks,
                        "commit": {
                            **base_doc["commit"],
                            "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(dropped_benchmarks),
                        },
                    }
                    dropped_path = os.path.join(tmp, f"missing_{case_name}_{omitted_metric}.json")
                    _write_json(dropped_path, dropped_doc)
                    stderr_missing = io.StringIO()
                    with mock.patch.object(sys, "stderr", stderr_missing):
                        rc_missing = report_benchmarks.main([
                            "--validate-baseline", dropped_path,
                            "--require-commit",
                            "--require-max-spread",
                            "--require-scene-rez-baselines",
                        ])
                    self.assertEqual(rc_missing, 1)
                    self.assertIn(missing_key, stderr_missing.getvalue())

    def test_opensim_workflow_alignment_enforces_tier_parity_and_forbids_allow_missing_metrics(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_baseline.json")
        baseline = report_benchmarks.load_baseline(
            baseline_path,
            require_commit=True,
            require_max_spread=True,
        )
        assert baseline is not None

        def _copy_opensim_workflows(dest_dir: str) -> tuple[str, str, str]:
            names = (
                "opensim-workload-baseline-refresh.yml",
                "reusable-opensim-live.yml",
                "opensim-live.yml",
            )
            paths = []
            for name in names:
                src = os.path.join(repo_root, ".github", "workflows", name)
                dst = os.path.join(dest_dir, name)
                with open(src, encoding="utf-8") as fh:
                    content = fh.read()
                with open(dst, "w", encoding="utf-8") as fh:
                    fh.write(content)
                paths.append(dst)
            return paths[0], paths[1], paths[2]

        # 1) Passing parity case.
        with tempfile.TemporaryDirectory() as tmp:
            refresh_wf, _, _ = _copy_opensim_workflows(tmp)
            report_benchmarks.validate_baseline_workflow_alignment(
                baseline,
                refresh_wf,
                baseline_source=baseline_path,
            )

        # 2) Passing --allow-missing-metrics in refresh workflow must fail.
        with tempfile.TemporaryDirectory() as tmp:
            refresh_wf, _, _ = _copy_opensim_workflows(tmp)
            with open(refresh_wf, encoding="utf-8") as fh:
                text = fh.read()
            with open(refresh_wf, "w", encoding="utf-8") as fh:
                fh.write(text.replace("--no-fail-on-regression", "--no-fail-on-regression --allow-missing-metrics", 1))
            with self.assertRaisesRegex(ValueError, r"--allow-missing-metrics"):
                report_benchmarks.validate_baseline_workflow_alignment(
                    baseline,
                    refresh_wf,
                    baseline_source=baseline_path,
                )

        # 3) Missing or commented-out fail-closed candidate validation in refresh workflow must fail.
        with tempfile.TemporaryDirectory() as tmp:
            refresh_wf, _, _ = _copy_opensim_workflows(tmp)
            with open(refresh_wf, encoding="utf-8") as fh:
                text = fh.read()
            with open(refresh_wf, "w", encoding="utf-8") as fh:
                fh.write(text.replace("tools/ci/promote_device_baselines.py", "tools/ci/noop.py"))
            with self.assertRaisesRegex(ValueError, r"promote_device_baselines\.py"):
                report_benchmarks.validate_baseline_workflow_alignment(
                    baseline,
                    refresh_wf,
                    baseline_source=baseline_path,
                )
            with open(refresh_wf, "w", encoding="utf-8") as fh:
                fh.write(
                    text.replace(
                        "python3 tools/ci/promote_device_baselines.py",
                        "# skipped promote_device_baselines.py",
                    )
                )
            with self.assertRaisesRegex(ValueError, r"promote_device_baselines\.py"):
                report_benchmarks.validate_baseline_workflow_alignment(
                    baseline,
                    refresh_wf,
                    baseline_source=baseline_path,
                )

        # 4) Hardcoded 4-tier matrix in reusable-opensim-live.yml missing heavy-combined/region-crossing must fail.
        with tempfile.TemporaryDirectory() as tmp:
            refresh_wf, reusable_wf, _ = _copy_opensim_workflows(tmp)
            with open(reusable_wf, encoding="utf-8") as fh:
                text = fh.read()
            text = text.replace(
                "tools/ci/canonical_workload_matrix.py",
                "tools/ci/other_helper.py",
            )
            with open(reusable_wf, "w", encoding="utf-8") as fh:
                fh.write(text)
            with self.assertRaisesRegex(ValueError, r"reusable-opensim-live\.yml.*missing canonical workload tier"):
                report_benchmarks.validate_baseline_workflow_alignment(
                    baseline,
                    refresh_wf,
                    baseline_source=baseline_path,
                )

        # 5) Missing tier in opensim-live.yml workflow_dispatch options must fail.
        with tempfile.TemporaryDirectory() as tmp:
            refresh_wf, _, live_wf = _copy_opensim_workflows(tmp)
            with open(live_wf, encoding="utf-8") as fh:
                text = fh.read()
            with open(live_wf, "w", encoding="utf-8") as fh:
                fh.write(text.replace("          - 'heavy-combined'\n", ""))
            with self.assertRaisesRegex(ValueError, r"opensim-live\.yml.*heavy-combined"):
                report_benchmarks.validate_baseline_workflow_alignment(
                    baseline,
                    refresh_wf,
                    baseline_source=baseline_path,
                )

    def test_fail_on_new_warns_for_pending_calibration_tiers_and_fails_for_calibrated_tiers(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_baseline.json")
        baseline = report_benchmarks.load_baseline(
            baseline_path,
            require_commit=True,
            require_max_spread=True,
        )
        assert baseline is not None

        # Pending uncalibrated canonical tiers (heavy-combined, region-crossing) warn under --fail-on-new.
        for suite in ("heavy-combined", "region-crossing"):
            records = {
                f"{suite}::loginDurationMs": {
                    "suite": suite,
                    "metric": "loginDurationMs",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 1800.0,
                    "p95": 2100.0,
                }
            }
            comp = report_benchmarks.compare_against_baseline(
                records,
                baseline,
                suites={suite},
                fail_on_new=True,
                in_ci=False,
            )
            self.assertEqual(comp["failures"], [], f"Expected pendingCalibration suite {suite} to warn, got {comp['failures']}")
            self.assertTrue(
                any(w.get("kind") == "unbaselined_pending_calibration" for w in comp["warnings"]),
                comp["warnings"],
            )

        # Already-calibrated tier (sparse-baseline) must still fail closed on an unexpected new metric.
        calibrated_new_records = {
            "sparse-baseline::unexpectedMetricMs": {
                "suite": "sparse-baseline",
                "metric": "unexpectedMetricMs",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 100.0,
                "p95": 110.0,
            }
        }
        comp_cal = report_benchmarks.compare_against_baseline(
            calibrated_new_records,
            baseline,
            suites={"sparse-baseline"},
            fail_on_new=True,
            in_ci=False,
        )
        self.assertTrue(
            any(f.get("kind") == "unbaselined" and f.get("key") == "sparse-baseline::unexpectedMetricMs" for f in comp_cal["failures"]),
            comp_cal["failures"],
        )

        # Undeclared suite must still fail closed.
        rogue_records = {
            "rogue-suite::loginDurationMs": {
                "suite": "rogue-suite",
                "metric": "loginDurationMs",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 120.0,
                "p95": 140.0,
            }
        }
        comp_rogue = report_benchmarks.compare_against_baseline(
            rogue_records,
            baseline,
            suites={"rogue-suite"},
            fail_on_new=True,
            in_ci=False,
        )
        self.assertTrue(
            any(f.get("kind") == "unbaselined" and f.get("key") == "rogue-suite::loginDurationMs" for f in comp_rogue["failures"]),
            comp_rogue["failures"],
        )

        # Once pendingCalibration is removed (after promotion), unbaselined metrics in heavy-combined must fail closed.
        promoted_baseline = json.loads(json.dumps(baseline))
        promoted_baseline["workloadContract"].pop("pendingCalibration", None)
        comp_promoted = report_benchmarks.compare_against_baseline(
            {
                "heavy-combined::loginDurationMs": {
                    "suite": "heavy-combined",
                    "metric": "loginDurationMs",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 1800.0,
                    "p95": 2100.0,
                }
            },
            promoted_baseline,
            suites={"heavy-combined"},
            fail_on_new=True,
            in_ci=False,
        )
        self.assertTrue(
            any(f.get("kind") == "unbaselined" and f.get("key") == "heavy-combined::loginDurationMs" for f in comp_promoted["failures"]),
            comp_promoted["failures"],
        )

    def test_six_tier_opensim_workload_candidate_passes_promote_validation_and_four_tier_fails(self) -> None:
        from pathlib import Path
        import promote_device_baselines

        repo_root = Path(__file__).resolve().parents[2]
        baseline_path = repo_root / "tools" / "ci" / "opensim_workload_baseline.json"
        existing_baseline = report_benchmarks.load_baseline(str(baseline_path))
        assert existing_baseline is not None

        commit_meta = {
            "sha": "a" * 40,
            "ref": "main",
            "timestampUtc": "2026-12-31T00:00:00Z",
        }
        all_six_records: dict[str, dict[str, object]] = {}
        for suite, metrics in report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE.items():
            for metric_name in sorted(metrics):
                unit = "MiB" if metric_name == "heapDeltaMb" else "ms"
                key = f"{suite}::{metric_name}"
                all_six_records[key] = {
                    "suite": suite,
                    "metric": metric_name,
                    "unit": unit,
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": 100.0 if unit == "ms" else 10.0,
                    "p95": 120.0 if unit == "ms" else 12.0,
                    "commit": commit_meta,
                }

        six_tier_doc = report_benchmarks.build_baseline_document(
            all_six_records,
            existing_baseline=existing_baseline,
            provenance_workflow="OpenSim Workload Baseline Refresh",
            provenance_run_id="987654321",
        )
        four_tier_records = {
            k: v
            for k, v in all_six_records.items()
            if v["suite"] not in ("heavy-combined", "region-crossing")
        }
        four_tier_doc = report_benchmarks.build_baseline_document(
            four_tier_records,
            existing_baseline=existing_baseline,
            provenance_workflow="OpenSim Workload Baseline Refresh",
            provenance_run_id="987654321",
        )

        with tempfile.TemporaryDirectory() as tmp:
            six_path = Path(tmp) / "opensim_workload_baseline_candidate.json"
            four_path = Path(tmp) / "opensim_workload_baseline_four_tier.json"
            _write_json(str(six_path), six_tier_doc)
            _write_json(str(four_path), four_tier_doc)

            validated = promote_device_baselines.validate_opensim_workload_candidate(
                six_path,
                repo_root=repo_root,
            )
            self.assertEqual(validated.artifact_key, "opensim_workload")

            with self.assertRaisesRegex(
                promote_device_baselines.PromotionValidationError,
                r"heavy-combined.*region-crossing",
            ):
                promote_device_baselines.validate_opensim_workload_candidate(
                    four_path,
                    repo_root=repo_root,
                )

    def test_six_tier_opensim_candidate_cli_passes_promote_validation_and_four_tier_fails(self) -> None:
        from pathlib import Path
        import promote_device_baselines

        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_baseline.json")

        def _write_profile_samples(root_dir: str, profiles: tuple[str, ...]) -> None:
            for profile in profiles:
                metric_keys = sorted(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE[profile])
                for sample_idx in range(1, 6):
                    sample_dir = os.path.join(root_dir, profile, f"sample-{sample_idx}")
                    os.makedirs(sample_dir, exist_ok=True)
                    payload: dict[str, Any] = {
                        "schemaVersion": 1,
                        "profile": profile,
                        "status": "passed",
                    }
                    for idx, metric_key in enumerate(metric_keys, start=1):
                        base_val = 20.0 + idx * 5.0 if metric_key.endswith("Mb") else 200.0 + idx * 30.0
                        payload[metric_key] = round(base_val + sample_idx * 2.0, 3)
                    _write_json(os.path.join(sample_dir, f"workload-{profile}.json"), payload)

        all_six = tuple(report_benchmarks.OPENSIM_WORKLOAD_METRICS_BY_PROFILE.keys())
        self.assertEqual(len(all_six), 6)

        with tempfile.TemporaryDirectory() as tmp:
            samples_dir = os.path.join(tmp, "samples-6")
            _write_profile_samples(samples_dir, all_six)
            candidate_path = os.path.join(tmp, "opensim_workload_baseline_candidate.json")
            stdout_buf = io.StringIO()
            ci_env = {
                "GITHUB_SHA": "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2",
                "GITHUB_REF_NAME": "main",
            }
            with mock.patch.dict(os.environ, ci_env), mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_benchmarks.main([
                    "--title", "Test 6-Tier OpenSim Candidate",
                    "--results-dir", samples_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", candidate_path,
                    "--soft-threshold-pct", "35",
                    "--hard-threshold-pct", "75",
                    "--p95-hard-threshold-pct", "100",
                    "--min-samples", "5",
                    "--provenance-workflow", "OpenSim Workload Baseline Refresh",
                    "--provenance-run-id", "52703882373",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc, 0, stdout_buf.getvalue())

            validated = promote_device_baselines.validate_opensim_workload_candidate(
                Path(candidate_path),
                repo_root=Path(repo_root),
            )
            self.assertEqual(validated.artifact_key, "opensim_workload")

            four_dir = os.path.join(tmp, "samples-4")
            _write_profile_samples(
                four_dir,
                ("sparse-baseline", "dense-pbr", "crowded-avatars", "teleport-churn"),
            )
            four_candidate = os.path.join(tmp, "opensim_workload_baseline_candidate_4tier.json")
            with mock.patch.dict(os.environ, ci_env), mock.patch.object(sys, "stdout", io.StringIO()):
                rc_four = report_benchmarks.main([
                    "--title", "Test 4-Tier OpenSim Candidate",
                    "--results-dir", four_dir,
                    "--baseline", baseline_path,
                    "--write-baseline", four_candidate,
                    "--soft-threshold-pct", "35",
                    "--hard-threshold-pct", "75",
                    "--p95-hard-threshold-pct", "100",
                    "--min-samples", "5",
                    "--provenance-workflow", "OpenSim Workload Baseline Refresh",
                    "--provenance-run-id", "52703882373",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_four, 0)
            with self.assertRaisesRegex(
                promote_device_baselines.PromotionValidationError,
                r"heavy-combined.*region-crossing",
            ):
                promote_device_baselines.validate_opensim_workload_candidate(
                    Path(four_candidate),
                    repo_root=Path(repo_root),
                )

    def test_strict_pending_calibration_enforces_bounded_staleness_and_active_target(self) -> None:
        from datetime import datetime, timezone

        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_baseline.json")
        base_doc = report_benchmarks.load_baseline(
            baseline_path,
            require_commit=True,
            require_max_spread=True,
        )
        assert base_doc is not None

        records = {
            "heavy-combined::loginDurationMs": {
                "suite": "heavy-combined",
                "metric": "loginDurationMs",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": 1800.0,
                "p95": 2100.0,
            }
        }

        with self.subTest(case="within bounded staleness window warns instead of failing"):
            fresh_now = datetime(2026, 12, 27, 0, 0, 0, tzinfo=timezone.utc)
            comp = report_benchmarks.compare_against_baseline(
                records,
                base_doc,
                suites={"heavy-combined"},
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=fresh_now,
                in_ci=False,
            )
            self.assertEqual(comp["failures"], [])
            self.assertTrue(
                any(w.get("kind") == "unbaselined_pending_calibration" for w in comp["warnings"]),
                comp["warnings"],
            )

        with self.subTest(case="exceeding staleness window via commit.timestampUtc fails closed"):
            stale_doc = json.loads(json.dumps(base_doc))
            stale_doc["workloadContract"]["pendingCalibration"].pop("createdAtUtc", None)
            stale_doc["workloadContract"]["pendingCalibration"].pop("expiresAtUtc", None)
            stale_now = datetime(2027, 1, 20, 0, 0, 0, tzinfo=timezone.utc)
            comp = report_benchmarks.compare_against_baseline(
                records,
                stale_doc,
                suites={"heavy-combined"},
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=stale_now,
                in_ci=False,
            )
            self.assertTrue(
                any(
                    f.get("kind") == "unbaselined_stale_pending_calibration"
                    and "stale" in f.get("message", "")
                    for f in comp["failures"]
                ),
                comp["failures"],
            )

        with self.subTest(case="expired expiresAtUtc fails closed even within age window"):
            expired_doc = json.loads(json.dumps(base_doc))
            expired_doc["workloadContract"]["pendingCalibration"]["expiresAtUtc"] = "2026-12-25T00:00:00Z"
            comp = report_benchmarks.compare_against_baseline(
                records,
                expired_doc,
                suites={"heavy-combined"},
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=datetime(2026, 12, 26, 0, 0, 0, tzinfo=timezone.utc),
                in_ci=False,
            )
            self.assertTrue(
                any(
                    f.get("kind") == "unbaselined_stale_pending_calibration"
                    and "expired" in f.get("message", "")
                    for f in comp["failures"]
                ),
                comp["failures"],
            )

        with self.subTest(case="missing UTC timestamp fails closed under strict mode"):
            no_ts_doc = json.loads(json.dumps(base_doc))
            no_ts_doc["commit"]["timestampUtc"] = ""
            no_ts_doc["workloadContract"]["pendingCalibration"].pop("createdAtUtc", None)
            no_ts_doc["workloadContract"]["pendingCalibration"].pop("markedAtUtc", None)
            no_ts_doc["workloadContract"]["pendingCalibration"].pop("expiresAtUtc", None)
            comp = report_benchmarks.compare_against_baseline(
                records,
                no_ts_doc,
                suites={"heavy-combined"},
                fail_on_new=True,
                strict_pending_calibration=True,
                now_utc=datetime(2026, 12, 25, 0, 0, 0, tzinfo=timezone.utc),
                in_ci=False,
            )
            self.assertTrue(
                any(
                    f.get("kind") == "unbaselined_stale_pending_calibration"
                    and "no valid UTC timestamp" in f.get("message", "")
                    for f in comp["failures"]
                ),
                comp["failures"],
            )

        with self.subTest(case="mismatched targetManifestSha256 lacks active promotion target"):
            bad_target_doc = json.loads(json.dumps(base_doc))
            bad_target_doc["workloadContract"]["pendingCalibration"]["targetManifestSha256"] = "0" * 64
            comp = report_benchmarks.compare_against_baseline(
                records,
                bad_target_doc,
                suites={"heavy-combined"},
                fail_on_new=True,
                strict_pending_calibration=True,
                now_utc=datetime(2026, 12, 25, 0, 0, 0, tzinfo=timezone.utc),
                in_ci=False,
            )
            self.assertTrue(
                any(
                    f.get("kind") == "unbaselined_stale_pending_calibration"
                    and "targetManifestSha256" in f.get("message", "")
                    for f in comp["failures"]
                ),
                comp["failures"],
            )

        with self.subTest(case="empty reason lacks active promotion target"):
            no_reason_doc = json.loads(json.dumps(base_doc))
            no_reason_doc["workloadContract"]["pendingCalibration"]["reason"] = "   "
            comp = report_benchmarks.compare_against_baseline(
                records,
                no_reason_doc,
                suites={"heavy-combined"},
                fail_on_new=True,
                strict_pending_calibration=True,
                now_utc=datetime(2026, 12, 25, 0, 0, 0, tzinfo=timezone.utc),
                in_ci=False,
            )
            self.assertTrue(
                any(
                    f.get("kind") == "unbaselined_stale_pending_calibration"
                    and "reason" in f.get("message", "")
                    for f in comp["failures"]
                ),
                comp["failures"],
            )

        with self.subTest(case="CLI --strict-pending-calibration and --max-pending-calibration-age-days"):
            with tempfile.TemporaryDirectory() as tmp:
                reports_dir = os.path.join(tmp, "reports")
                os.makedirs(reports_dir, exist_ok=True)
                report_path = os.path.join(reports_dir, "heavy-combined-report.json")
                with open(report_path, "w", encoding="utf-8") as fh:
                    json.dump(
                        {
                            "suite": "heavy-combined",
                            "cases": [
                                {
                                    "metric": "loginDurationMs",
                                    "unit": "ms",
                                    "direction": "lower_is_better",
                                    "sampleCount": 5,
                                    "median": 1800.0,
                                    "p95": 2100.0,
                                }
                            ],
                        },
                        fh,
                    )
                old_baseline_path = os.path.join(tmp, "stale_baseline.json")
                old_doc = json.loads(json.dumps(base_doc))
                old_doc["commit"]["timestampUtc"] = "2020-01-01T00:00:00Z"
                old_doc["workloadContract"]["pendingCalibration"].pop("createdAtUtc", None)
                old_doc["workloadContract"]["pendingCalibration"].pop("expiresAtUtc", None)
                with open(old_baseline_path, "w", encoding="utf-8") as fh:
                    json.dump(old_doc, fh)

                stdout_stale = io.StringIO()
                with mock.patch.object(sys, "stdout", stdout_stale):
                    rc_stale = report_benchmarks.main([
                        "--results-dir", reports_dir,
                        "--baseline", old_baseline_path,
                        "--suite", "heavy-combined",
                        "--fail-on-new",
                        "--strict-pending-calibration",
                    ])
                self.assertEqual(rc_stale, 1, stdout_stale.getvalue())
                self.assertIn("strict pendingCalibration enforcement", stdout_stale.getvalue())

                fresh_baseline_path = os.path.join(tmp, "fresh_baseline.json")
                fresh_doc = json.loads(json.dumps(base_doc))
                now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
                fresh_doc["commit"]["timestampUtc"] = now_iso
                fresh_doc["workloadContract"]["pendingCalibration"]["createdAtUtc"] = now_iso
                fresh_doc["workloadContract"]["pendingCalibration"].pop("expiresAtUtc", None)
                with open(fresh_baseline_path, "w", encoding="utf-8") as fh:
                    json.dump(fresh_doc, fh)

                stdout_fresh = io.StringIO()
                with mock.patch.object(sys, "stdout", stdout_fresh):
                    rc_fresh = report_benchmarks.main([
                        "--results-dir", reports_dir,
                        "--baseline", fresh_baseline_path,
                        "--suite", "heavy-combined",
                        "--fail-on-new",
                        "--max-pending-calibration-age-days", "14",
                    ])
                self.assertEqual(rc_fresh, 0, stdout_fresh.getvalue())

    def test_ci_compare_rejects_non_main_baseline_ref(self) -> None:
        records = {
            "SampleSuite::op": {
                "key": "SampleSuite::op",
                "suite": "SampleSuite",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 10,
                "median": 5.0,
                "p95": 6.0,
            }
        }
        base_benchmarks = {
            "SampleSuite::op": {
                "suite": "SampleSuite",
                "metric": "op",
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 10,
                "median": 5.0,
                "p95": 6.0,
            }
        }

        def _make_baseline(ref: str) -> dict:
            return {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 35.0,
                    "hardThresholdPct": 50.0,
                    "p95SoftThresholdPct": 40.0,
                    "p95HardThresholdPct": 60.0,
                    "minSamples": 10,
                },
                "commit": {
                    "sha": "a" * 40,
                    "ref": ref,
                    "workflow": "Benchmark Baseline Refresh",
                    "runId": "123456",
                    "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(base_benchmarks),
                },
                "benchmarks": base_benchmarks,
            }

        # Feature-branch ref is rejected when in_ci=True and baseline claims CI run provenance.
        comp_feature = report_benchmarks.compare_against_baseline(
            records, _make_baseline("stitch/add-astc-jvm-hotpath-benchmarks"), in_ci=True
        )
        self.assertIn("non_main_baseline_ref", [f["kind"] for f in comp_feature["failures"]])

        # Feature-branch ref is also rejected when workflow and runId are absent in CI.
        legacy_feature = _make_baseline("stitch/add-astc-jvm-hotpath-benchmarks")
        legacy_feature["commit"].pop("workflow", None)
        legacy_feature["commit"].pop("runId", None)
        comp_legacy = report_benchmarks.compare_against_baseline(
            records, legacy_feature, in_ci=True
        )
        self.assertIn("non_main_baseline_ref", [f["kind"] for f in comp_legacy["failures"]])

        # Feature-branch ref is allowed for local non-CI comparisons.
        comp_local = report_benchmarks.compare_against_baseline(
            records, _make_baseline("stitch/add-astc-jvm-hotpath-benchmarks"), in_ci=False
        )
        self.assertEqual(comp_local["failures"], [])

        # Canonical main refs pass in CI.
        for valid_ref in ("main", "refs/heads/main"):
            with self.subTest(ref=valid_ref):
                comp_main = report_benchmarks.compare_against_baseline(
                    records, _make_baseline(valid_ref), in_ci=True
                )
                self.assertEqual(comp_main["failures"], [])

    def test_ci_workflows_enforce_strict_pending_calibration_with_fail_on_new(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        for rel_path in (
            ".github/workflows/reusable-opensim-live.yml",
            ".github/workflows/reusable-verify.yml",
            ".github/workflows/physical-device-lab.yml",
        ):
            with self.subTest(workflow=rel_path):
                with open(os.path.join(repo_root, rel_path), encoding="utf-8") as fh:
                    text = fh.read()
                self.assertIn("--strict-pending-calibration", text)
                self.assertIn("--max-pending-calibration-age-days", text)

    def test_validate_baseline_rejects_median_below_unit_noise_floor(self) -> None:
        base_defaults = {
            "softThresholdPct": 35.0,
            "hardThresholdPct": 50.0,
            "minDeltaAbs": 0.05,
            "minDeltaRelCap": 0.15,
            "maxP95ToMedianRatio": 4.0,
            "minDeltaAbsByUnit": {
                "ms": 0.05,
                "us": 0.5,
                "bytes": 0.0,
            },
        }
        below_ms_baseline = {
            "schemaVersion": 1,
            "commit": {
                "sha": "0123456789abcdef0123456789abcdef01234567",
                "ref": "main",
            },
            "defaults": base_defaults,
            "benchmarks": {
                "UiStoresCacheBenchmarkTest::gesture_soundboard_load_warm": {
                    "suite": "UiStoresCacheBenchmarkTest",
                    "metric": "gesture_soundboard_load_warm",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 0.00392,
                    "p95": 0.0061,
                }
            },
        }
        with self.assertRaisesRegex(ValueError, r"below minDeltaAbsByUnit\['ms'\]"):
            report_benchmarks.validate_baseline_document(below_ms_baseline, source="below_ms.json")

        # Converting the same measurement to 'us' (3.92 us >= 0.5 us) passes validation.
        above_us_baseline = {
            "schemaVersion": 1,
            "defaults": base_defaults,
            "benchmarks": {
                "UiStoresCacheBenchmarkTest::gesture_soundboard_load_warm": {
                    "suite": "UiStoresCacheBenchmarkTest",
                    "metric": "gesture_soundboard_load_warm",
                    "unit": "us",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 3.92,
                    "p95": 6.1,
                },
                "ZeroAllocSuite::hot_pass_alloc_bytes": {
                    "suite": "ZeroAllocSuite",
                    "metric": "hot_pass_alloc_bytes",
                    "unit": "bytes",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 0.0,
                    "p95": 0.0,
                },
            },
        }
        validated = report_benchmarks.validate_baseline_document(above_us_baseline, source="above_us.json")
        self.assertEqual(len(validated["benchmarks"]), 2)

        # CLI --validate-baseline returns non-zero when a baseline entry falls below minDeltaAbsByUnit.
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "baseline.json")
            _write_json(baseline_path, below_ms_baseline)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", baseline_path])
            self.assertEqual(rc, 1)
            self.assertIn("below minDeltaAbsByUnit['ms']", stderr_buf.getvalue())

    def test_validate_baseline_rejects_non_main_ref_without_run_provenance(self) -> None:
        base_doc = {
            "schemaVersion": 1,
            "commit": {
                "sha": "0123456789abcdef0123456789abcdef01234567",
                "ref": "stitch/feature-branch",
            },
            "defaults": {
                "softThresholdPct": 35.0,
                "hardThresholdPct": 50.0,
                "minDeltaAbs": 0.05,
                "maxP95ToMedianRatio": 4.0,
            },
            "benchmarks": {
                "SampleSuite::op": {
                    "suite": "SampleSuite",
                    "metric": "op",
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 30,
                    "median": 1.0,
                    "p95": 1.5,
                },
            },
        }
        with self.assertRaisesRegex(ValueError, r"commit\.ref must be a main-branch ref"):
            report_benchmarks.validate_baseline_document(
                base_doc,
                require_commit=True,
                require_run_provenance=False,
            )

        with tempfile.TemporaryDirectory() as tmp:
            bad_path = os.path.join(tmp, "feature_baseline.json")
            _write_json(bad_path, base_doc)
            stderr_buf = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_buf):
                rc = report_benchmarks.main(["--validate-baseline", bad_path])
            self.assertEqual(rc, 1)
            self.assertIn("commit.ref", stderr_buf.getvalue())
            self.assertIn("benchmark-baseline-refresh.yml", stderr_buf.getvalue())

            good_doc = json.loads(json.dumps(base_doc))
            good_doc["commit"]["ref"] = "main"
            good_path = os.path.join(tmp, "main_baseline.json")
            _write_json(good_path, good_doc)
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc_good = report_benchmarks.main(["--validate-baseline", good_path])
            self.assertEqual(rc_good, 0, stdout_buf.getvalue())

    def test_validate_baseline_strict_pending_calibration_enforces_bounded_expiry(self) -> None:
        from datetime import datetime, timedelta, timezone

        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        baseline_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_baseline.json")
        base_doc = report_benchmarks.load_baseline(
            baseline_path,
            require_commit=True,
            require_max_spread=True,
        )
        assert base_doc is not None

        fixed_now = datetime(2027, 1, 2, 12, 0, 0, tzinfo=timezone.utc)

        # Valid bounded window (10 days, unexpired) passes.
        valid_doc = json.loads(json.dumps(base_doc))
        valid_doc["workloadContract"]["pendingCalibration"]["createdAtUtc"] = "2026-12-30T00:00:00Z"
        valid_doc["workloadContract"]["pendingCalibration"]["expiresAtUtc"] = "2027-01-09T00:00:00Z"
        report_benchmarks.validate_baseline_document(
            valid_doc,
            require_commit=True,
            strict_pending_calibration=True,
            max_pending_calibration_age_days=14.0,
            now_utc=fixed_now,
        )

        # Missing createdAtUtc, missing expiresAtUtc, window > 14 days, expires <= created, and expired all fail.
        failure_cases = [
            (
                "missing_createdAtUtc",
                lambda p: p.pop("createdAtUtc", None),
                r"pendingCalibration\.createdAtUtc",
            ),
            (
                "missing_expiresAtUtc",
                lambda p: p.pop("expiresAtUtc", None),
                r"pendingCalibration\.expiresAtUtc",
            ),
            (
                "expires_not_after_created",
                lambda p: p.update({
                    "createdAtUtc": "2027-01-01T00:00:00Z",
                    "expiresAtUtc": "2027-01-01T00:00:00Z",
                }),
                r"must be after createdAtUtc",
            ),
            (
                "window_exceeds_14_days",
                lambda p: p.update({
                    "createdAtUtc": "2026-12-30T00:00:00Z",
                    "expiresAtUtc": "2027-01-20T00:00:00Z",
                }),
                r"exceeds 14\.0-day limit",
            ),
            (
                "expired_deadline",
                lambda p: p.update({
                    "createdAtUtc": "2026-12-20T00:00:00Z",
                    "expiresAtUtc": "2027-01-01T00:00:00Z",
                }),
                r"expired at 2027-01-01T00:00:00Z",
            ),
        ]
        for label, mutate, pattern in failure_cases:
            with self.subTest(case=label):
                mutated = json.loads(json.dumps(valid_doc))
                mutate(mutated["workloadContract"]["pendingCalibration"])
                with self.assertRaisesRegex(ValueError, pattern):
                    report_benchmarks.validate_baseline_document(
                        mutated,
                        require_commit=True,
                        strict_pending_calibration=True,
                        max_pending_calibration_age_days=14.0,
                        now_utc=fixed_now,
                    )

        # CLI --validate-baseline --strict-pending-calibration --max-pending-calibration-age-days 14
        # accepts a live unexpired window and rejects missing/expired/unbounded entries.
        with tempfile.TemporaryDirectory() as tmp:
            now_dt = datetime.now(timezone.utc)
            cli_valid = json.loads(json.dumps(base_doc))
            cli_valid["workloadContract"]["pendingCalibration"]["createdAtUtc"] = (
                now_dt - timedelta(days=1)
            ).strftime("%Y-%m-%dT%H:%M:%SZ")
            cli_valid["workloadContract"]["pendingCalibration"]["expiresAtUtc"] = (
                now_dt + timedelta(days=10)
            ).strftime("%Y-%m-%dT%H:%M:%SZ")
            cli_valid_path = os.path.join(tmp, "valid_pending.json")
            _write_json(cli_valid_path, cli_valid)
            stdout_ok = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_ok):
                rc_ok = report_benchmarks.main([
                    "--validate-baseline", cli_valid_path,
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_ok, 0, stdout_ok.getvalue())

            cli_missing = json.loads(json.dumps(cli_valid))
            cli_missing["workloadContract"]["pendingCalibration"].pop("expiresAtUtc", None)
            cli_missing_path = os.path.join(tmp, "missing_expiry.json")
            _write_json(cli_missing_path, cli_missing)
            stderr_bad = io.StringIO()
            with mock.patch.object(sys, "stderr", stderr_bad):
                rc_bad = report_benchmarks.main([
                    "--validate-baseline", cli_missing_path,
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_bad, 1)
            self.assertIn("expiresAtUtc", stderr_bad.getvalue())

    def test_is_macrobenchmark_cpu_fallback_numeric_and_legacy_cases(self) -> None:
        # 1) CPU-only fallback with synthetic frameOverrunMs present -> True
        cpu_fallback_bench = {
            "name": "viewportFilamentLocalFrameTiming",
            "metrics": {
                "frameTimingCpuFallback": {
                    "minimum": 1.0,
                    "median": 1.0,
                    "maximum": 1.0,
                    "runs": [1.0, 1.0, 1.0],
                },
                "frameTimingGpuBacked": {
                    "minimum": 0.0,
                    "median": 0.0,
                    "maximum": 0.0,
                    "runs": [0.0, 0.0, 0.0],
                },
            },
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 18.0, "P95": 24.0, "P99": 30.0},
                "frameOverrunMs": {"P50": 1.3, "P95": 7.3, "P99": 13.3},
            },
        }
        self.assertTrue(report_benchmarks.is_macrobenchmark_cpu_fallback(cpu_fallback_bench))

        # 2) GPU-backed SurfaceFlinger run -> False
        gpu_backed_bench = {
            "name": "viewportFilamentLocalFrameTiming",
            "metrics": {
                "frameTimingCpuFallback": {
                    "minimum": 0.0,
                    "median": 0.0,
                    "maximum": 0.0,
                    "runs": [0.0, 0.0, 0.0],
                },
                "frameTimingGpuBacked": {
                    "minimum": 1.0,
                    "median": 1.0,
                    "maximum": 1.0,
                    "runs": [1.0, 1.0, 1.0],
                },
            },
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 12.0, "P95": 15.0, "P99": 17.0},
                "frameOverrunMs": {"P50": -4.0, "P95": -1.0, "P99": 1.0},
            },
        }
        self.assertFalse(report_benchmarks.is_macrobenchmark_cpu_fallback(gpu_backed_bench))

        # 3) Partial-iteration fallback: median == 0.0, maximum > 0.0 or runs contains 1.0 -> True
        for partial_case_name, partial_metrics in (
            (
                "fallback_maximum_above_zero",
                {"frameTimingCpuFallback": {"median": 0.0, "maximum": 1.0}},
            ),
            (
                "fallback_runs_contains_one",
                {"frameTimingCpuFallback": {"median": 0.0, "runs": [0.0, 1.0, 0.0]}},
            ),
            (
                "gpu_backed_minimum_below_half",
                {"frameTimingGpuBacked": {"median": 1.0, "minimum": 0.0}},
            ),
            (
                "gpu_backed_runs_contains_zero",
                {"frameTimingGpuBacked": {"median": 1.0, "runs": [[1.0, 0.0, 1.0]]}},
            ),
        ):
            with self.subTest(partial_case=partial_case_name):
                bench = {
                    "name": "mixedRun",
                    "metrics": partial_metrics,
                    "sampledMetrics": {
                        "frameDurationCpuMs": {"P50": 16.0},
                        "frameOverrunMs": {"P50": -0.6},
                    },
                }
                self.assertTrue(report_benchmarks.is_macrobenchmark_cpu_fallback(bench))

        # 4) Numeric flags in sampledMetrics are also respected
        sampled_fallback_bench = {
            "name": "sampledFlagsCase",
            "metrics": {},
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 16.0},
                "frameOverrunMs": {"P50": 0.5},
                "frameTimingGpuBacked": {"runs": [[0.0, 0.0]]},
            },
        }
        self.assertTrue(report_benchmarks.is_macrobenchmark_cpu_fallback(sampled_fallback_bench))

        sampled_gpu_bench = {
            "name": "sampledGpuCase",
            "metrics": {},
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 12.0},
                "frameOverrunMs": {"P50": -3.0},
                "frameTimingGpuBacked": {"runs": [[1.0, 1.0]]},
            },
        }
        self.assertFalse(report_benchmarks.is_macrobenchmark_cpu_fallback(sampled_gpu_bench))

        # 5) Boolean / non-numeric / non-finite values are ignored safely and fall back to legacy check
        non_numeric_with_sf = {
            "name": "invalidNumericWithSf",
            "metrics": {
                "frameTimingCpuFallback": {
                    "maximum": True,
                    "median": "1.0",
                    "runs": [True, False, None, float("nan"), float("inf"), "bad"],
                },
                "frameTimingGpuBacked": {
                    "minimum": False,
                    "median": "0.0",
                    "runs": [False, None, float("-inf")],
                },
            },
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 12.0},
                "frameOverrunMs": {"P50": -2.0},
            },
        }
        self.assertIsNone(
            report_benchmarks._detect_numeric_macrobenchmark_cpu_fallback(non_numeric_with_sf)
        )
        self.assertFalse(report_benchmarks.is_macrobenchmark_cpu_fallback(non_numeric_with_sf))

        # 6) Legacy fallback when numeric flags are absent: missing frameOverrunMs or literal marker
        legacy_missing_overrun = {
            "name": "legacyNoOverrun",
            "metrics": {},
            "sampledMetrics": {"frameDurationCpuMs": {"P50": 18.0}},
        }
        self.assertTrue(report_benchmarks.is_macrobenchmark_cpu_fallback(legacy_missing_overrun))

        legacy_literal_marker = {
            "name": "legacyLiteralMarker",
            "metrics": {"timingSource": "CPU_ONLY_FALLBACK"},
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 18.0},
                "frameOverrunMs": {"P50": 1.3},
            },
        }
        self.assertTrue(report_benchmarks.is_macrobenchmark_cpu_fallback(legacy_literal_marker))

        legacy_gpu_no_flags = {
            "name": "legacyGpu",
            "metrics": {},
            "sampledMetrics": {
                "frameDurationCpuMs": {"P50": 12.0},
                "frameOverrunMs": {"P50": -4.0},
            },
        }
        self.assertFalse(report_benchmarks.is_macrobenchmark_cpu_fallback(legacy_gpu_no_flags))

        # 7) Non-dict inputs return False without raising
        self.assertFalse(report_benchmarks.is_macrobenchmark_cpu_fallback(None))
        self.assertFalse(report_benchmarks.is_macrobenchmark_cpu_fallback("not-a-dict"))

    def test_parse_macrobenchmark_payload_detects_partial_iteration_fallback(self) -> None:
        payload = {
            "benchmarks": [
                {
                    "name": "viewportFilamentLocalFrameTiming",
                    "className": "app.linkpoint.macrobenchmark.FrameTimingBenchmark",
                    "repeatIterations": 5,
                    "metrics": {
                        "frameTimingCpuFallback": {
                            "minimum": 0.0,
                            "median": 0.0,
                            "maximum": 0.0,
                            "runs": [0.0, 1.0, 0.0, 0.0, 0.0],
                        },
                        "frameTimingGpuBacked": {
                            "minimum": 0.0,
                            "median": 1.0,
                            "maximum": 1.0,
                            "runs": [1.0, 0.0, 1.0, 1.0, 1.0],
                        },
                    },
                    "sampledMetrics": {
                        "frameDurationCpuMs": {
                            "P50": 20.0,
                            "P95": 30.0,
                            "P99": 35.0,
                            "runs": [[18.0, 20.0, 30.0, 35.0]],
                        },
                        "frameOverrunMs": {
                            "P50": 3.3,
                            "P95": 13.3,
                            "P99": 18.3,
                            "runs": [[1.3, 3.3, 13.3, 18.3]],
                        },
                    },
                }
            ]
        }
        records = report_benchmarks._parse_macrobenchmark_payload(payload)
        self.assertTrue(records)
        for rec in records:
            self.assertEqual(rec.get("timingSource"), "cpu_only_fallback")


if __name__ == "__main__":
    unittest.main()
