#!/usr/bin/env python3
"""Unit tests for tools/ci/report_junit.py."""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import report_junit


class SharedReportJunitTest(unittest.TestCase):
    def test_multi_suite_parsing_across_directories_and_globs(self):
        with tempfile.TemporaryDirectory() as tmp:
            core_dir = os.path.join(tmp, "core")
            mockgrid_dir = os.path.join(tmp, "mockgrid")
            os.makedirs(core_dir)
            os.makedirs(mockgrid_dir)

            with open(os.path.join(core_dir, "TEST-core.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuites>\n'
                    '  <testsuite name="app.linkpoint.core.SuiteA" tests="2" skipped="0" failures="1" errors="0">\n'
                    '    <testcase name="passes" classname="app.linkpoint.core.SuiteA"/>\n'
                    '    <testcase name="fails" classname="app.linkpoint.core.SuiteA">\n'
                    '      <failure message="expected 1 but was 2">AssertionError: expected 1 but was 2\n'
                    '        at SuiteA.kt:12</failure>\n'
                    '    </testcase>\n'
                    '  </testsuite>\n'
                    '  <testsuite name="app.linkpoint.core.SuiteB" tests="1" skipped="1" failures="0" errors="0">\n'
                    '    <testcase name="ignored" classname="app.linkpoint.core.SuiteB">\n'
                    '      <skipped/>\n'
                    '    </testcase>\n'
                    '  </testsuite>\n'
                    '</testsuites>\n'
                )

            with open(os.path.join(mockgrid_dir, "TEST-mockgrid.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.mockgrid.GridTest" tests="2" skipped="0" failures="0" errors="1">\n'
                    '  <testcase name="boots" classname="app.linkpoint.mockgrid.GridTest"/>\n'
                    '  <testcase name="crashes" classname="app.linkpoint.mockgrid.GridTest">\n'
                    '    <error type="java.lang.IllegalStateException">java.lang.IllegalStateException: boom\n'
                    '      at GridTest.kt:44</error>\n'
                    '  </testcase>\n'
                    '</testsuite>\n'
                )

            # Pass both a directory and a glob pattern, plus a duplicate entry to verify deduplication.
            glob_pattern = os.path.join(mockgrid_dir, "TEST-*.xml")
            totals, failures = report_junit.parse_junit_reports([core_dir, glob_pattern, mockgrid_dir])

            self.assertEqual(totals["files"], 2)
            self.assertEqual(totals["tests"], 5)
            self.assertEqual(totals["passed"], 2)
            self.assertEqual(totals["failures"], 1)
            self.assertEqual(totals["errors"], 1)
            self.assertEqual(totals["skipped"], 1)
            self.assertEqual(len(failures), 2)
            self.assertEqual(failures[0]["classname"], "app.linkpoint.core.SuiteA")
            self.assertEqual(failures[0]["kind"], "failure")
            self.assertEqual(failures[0]["message"], "expected 1 but was 2")
            self.assertEqual(failures[1]["classname"], "app.linkpoint.mockgrid.GridTest")
            self.assertEqual(failures[1]["kind"], "error")
            self.assertEqual(failures[1]["message"], "java.lang.IllegalStateException: boom")

    def test_slowest_tests_ranked_deterministically_and_invalid_times_ignored(self):
        with tempfile.TemporaryDirectory() as tmp:
            with open(os.path.join(tmp, "TEST-timed.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="TimedSuite" tests="8" failures="1" errors="1" skipped="1">\n'
                    '  <testcase name="idleTimeout" classname="pkg.GestureSuite" time="60.125">\n'
                    '    <failure message="AppNotIdle">AppNotIdleException</failure>\n'
                    '  </testcase>\n'
                    '  <testcase name="tieB" classname="pkg.BSuite" time="2.5"/>\n'
                    '  <testcase name="tieA" classname="pkg.ASuite" time="2.5"/>\n'
                    '  <testcase name="skippedSlow" classname="pkg.ASuite" time="1.25">'
                    '<skipped/></testcase>\n'
                    '  <testcase name="errored" classname="pkg.ASuite" time="0.5">'
                    '<error message="boom">boom</error></testcase>\n'
                    '  <testcase name="noTime" classname="pkg.ASuite"/>\n'
                    '  <testcase name="badTimes" classname="pkg.ASuite" time="NaN"/>\n'
                    '  <testcase name="negative" classname="pkg.ASuite" time="-3"/>\n'
                    '</testsuite>\n'
                )

            totals, failures = report_junit.parse_junit_reports([tmp])
            # Counts are exactly as before durations were reported.
            self.assertEqual(totals["tests"], 8)
            self.assertEqual(totals["passed"], 5)
            self.assertEqual(totals["failures"], 1)
            self.assertEqual(totals["errors"], 1)
            self.assertEqual(totals["skipped"], 1)
            self.assertEqual(len(failures), 2)
            # Only finite, non-negative times count; NaN/negative/missing do not.
            self.assertEqual(totals["timed_tests"], 5)
            self.assertAlmostEqual(totals["total_time_seconds"], 66.875)
            self.assertEqual(
                [(item["classname"], item["name"], item["outcome"]) for item in totals["slowest"]],
                [
                    ("pkg.GestureSuite", "idleTimeout", "failure"),
                    ("pkg.ASuite", "tieA", "passed"),
                    ("pkg.BSuite", "tieB", "passed"),
                    ("pkg.ASuite", "skippedSlow", "skipped"),
                    ("pkg.ASuite", "errored", "error"),
                ],
            )

            limited, _ = report_junit.parse_junit_reports([tmp], slowest_limit=2)
            self.assertEqual([item["name"] for item in limited["slowest"]], ["idleTimeout", "tieA"])
            disabled, _ = report_junit.parse_junit_reports([tmp], slowest_limit=0)
            self.assertEqual(disabled["slowest"], [])

    def test_slowest_section_rendered_and_omitted_without_timings(self):
        with tempfile.TemporaryDirectory() as tmp:
            with open(os.path.join(tmp, "TEST-timed.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="TimedSuite" tests="2" failures="0" errors="0" skipped="0">\n'
                    '  <testcase name="idleTimeout" classname="pkg.GestureSuite" time="60.0"/>\n'
                    '  <testcase name="fast" classname="pkg.GestureSuite" time="20.0"/>\n'
                    '</testsuite>\n'
                )
            summary_path = os.path.join(tmp, "summary.md")
            rc = report_junit.main([
                "--title", "Timed Suite",
                "--results-dir", tmp,
                "--step-outcome", "success",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc, 0)
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("### Slowest Tests", summary)
            self.assertIn("Summed testcase time: 80.0 s across 2 timed tests", summary)
            self.assertIn("| 60.000 | 75.0% | `pkg.GestureSuite.idleTimeout` | passed |", summary)
            self.assertLess(summary.index("idleTimeout"), summary.index("pkg.GestureSuite.fast"))

            # --slowest-tests 0 disables the section without touching counts.
            summary_off = os.path.join(tmp, "summary-off.md")
            rc_off = report_junit.main([
                "--title", "Timed Suite",
                "--results-dir", tmp,
                "--slowest-tests", "0",
                "--step-outcome", "success",
                "--summary-file", summary_off,
            ])
            self.assertEqual(rc_off, 0)
            with open(summary_off, encoding="utf-8") as f:
                content_off = f.read()
            self.assertIn("| 2 | 2 | 0 | 0 | 0 |", content_off)
            self.assertNotIn("Slowest Tests", content_off)

    def test_missing_xml_files_returns_zero_and_writes_notice(self):
        with tempfile.TemporaryDirectory() as tmp:
            missing_dir = os.path.join(tmp, "does-not-exist")
            summary_path = os.path.join(tmp, "out", "summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_junit.main([
                    "--title", "Core & MockGrid JVM Tests",
                    "--results-dir", missing_dir,
                    "--step-outcome", "skipped",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            self.assertEqual(stdout_buf.getvalue(), "")
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("## Core & MockGrid JVM Tests", summary)
            self.assertIn("**Step outcome:** `SKIPPED`", summary)
            self.assertIn("No JUnit XML reports were found in the test results directory.", summary)

    def test_xml_parse_error_returns_zero_and_continues_parsing(self):
        with tempfile.TemporaryDirectory() as tmp:
            with open(os.path.join(tmp, "TEST-01-broken.xml"), "w", encoding="utf-8") as f:
                f.write("<testsuite><testcase></testsuite>")
            with open(os.path.join(tmp, "TEST-02-valid.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="ValidSuite" tests="1" failures="0" errors="0" skipped="0">\n'
                    '  <testcase name="ok" classname="ValidSuite"/>\n'
                    '</testsuite>\n'
                )

            summary_path = os.path.join(tmp, "summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_junit.main([
                    "--title", "Android App Unit Tests",
                    "--results-dir", tmp,
                    "--step-outcome", "failure",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            annotations = stdout_buf.getvalue()
            self.assertIn("::error title=TEST-01-broken.xml.<xml-parse-error>::Failed to parse JUnit XML:", annotations)

            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("| 1 | 0 | 0 | 1 | 0 |", summary)
            self.assertIn("`TEST-01-broken.xml.<xml-parse-error>`", summary)

    def test_annotation_escaping(self):
        self.assertEqual(
            report_junit.escape_annotation_property("Suite:A,B%1\r\nName"),
            "Suite%3AA%2CB%251%0D%0AName",
        )
        self.assertEqual(
            report_junit.escape_annotation_value("100% failed\r\nline 2: ok, done"),
            "100%25 failed%0D%0Aline 2: ok, done",
        )

        stdout_buf = io.StringIO()
        report_junit.emit_annotations(
            [{
                "classname": "pkg.Suite:1,2",
                "name": "test%case",
                "kind": "failure",
                "message": "50% mismatch\nline2",
                "detail": "",
            }],
            stream=stdout_buf,
        )
        self.assertEqual(
            stdout_buf.getvalue(),
            "::error title=pkg.Suite%3A1%2C2.test%25case::50%25 mismatch%0Aline2\n",
        )

    def test_summary_output_with_stack_trace_and_optional_log_section(self):
        with tempfile.TemporaryDirectory() as tmp:
            long_trace = "java.lang.AssertionError: boom\n" + ("x" * (report_junit.MAX_TRACE_CHARS + 50))
            with open(os.path.join(tmp, "TEST-app.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="AppSuite" tests="2" failures="1" errors="0" skipped="0">\n'
                    '  <testcase name="passes" classname="AppSuite"/>\n'
                    '  <testcase name="failsLong" classname="AppSuite">\n'
                    f'    <failure message="boom">{long_trace}</failure>\n'
                    '  </testcase>\n'
                    '</testsuite>\n'
                )

            log_path = os.path.join(tmp, "runner.log")
            with open(log_path, "w", encoding="utf-8") as f:
                f.write("boot ok\nFATAL: tail line\n")

            summary_path = os.path.join(tmp, "summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_junit.main([
                    "--title", "Custom Report Title",
                    "--results-dir", tmp,
                    "--step-outcome", "failure",
                    "--log-file", log_path,
                    "--log-title", "Runner Log (tail)",
                    "--summary-file", summary_path,
                ])

            self.assertEqual(rc, 0)
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()

            self.assertIn("## Custom Report Title", summary)
            self.assertIn("**Step outcome:** `FAILED (failure)`", summary)
            self.assertIn("| 2 | 1 | 1 | 0 | 0 |", summary)
            self.assertIn("<details><summary>Stack trace</summary>", summary)
            self.assertIn("...(truncated)...", summary)
            self.assertIn("### Runner Log (tail)", summary)
            self.assertIn("FATAL: tail line", summary)

    def test_log_on_failure_only_omits_log_on_success_and_notes_missing_log_on_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            with open(os.path.join(tmp, "TEST-ok.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="OkSuite" tests="1" failures="0" errors="0" skipped="0">\n'
                    '  <testcase name="passes" classname="OkSuite"/>\n'
                    '</testsuite>\n'
                )

            missing_log = os.path.join(tmp, "missing.log")
            summary_ok = os.path.join(tmp, "summary-ok.md")
            rc_ok = report_junit.main([
                "--title", "Passing Suite",
                "--results-dir", tmp,
                "--step-outcome", "success",
                "--log-file", missing_log,
                "--log-title", "Service Log (tail)",
                "--log-on-failure-only",
                "--summary-file", summary_ok,
            ])
            self.assertEqual(rc_ok, 0)
            with open(summary_ok, encoding="utf-8") as f:
                content_ok = f.read()
            self.assertIn("**Step outcome:** `PASSED`", content_ok)
            self.assertNotIn("Service Log (tail)", content_ok)

            summary_fail = os.path.join(tmp, "summary-fail.md")
            rc_fail = report_junit.main([
                "--title", "Failing Suite",
                "--results-dir", tmp,
                "--step-outcome", "failure",
                "--log-file", missing_log,
                "--log-title", "Service Log (tail)",
                "--log-on-failure-only",
                "--summary-file", summary_fail,
            ])
            self.assertEqual(rc_fail, 0)
            with open(summary_fail, encoding="utf-8") as f:
                content_fail = f.read()
            self.assertIn("### Service Log (tail)", content_fail)
            self.assertIn("_`missing.log` was not found._", content_fail)

    def test_latency_json_reports_render_table_and_preserve_junit_counts(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "live-latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)

            with open(os.path.join(results_dir, "TEST-live.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="OpenSimLiveTest" tests="2" failures="0" errors="0" skipped="0">\n'
                    '  <testcase name="logsInAndStreamsTheRegion" classname="OpenSimLiveTest"/>\n'
                    '  <testcase name="streamsAndDecodesRegionContent" classname="OpenSimLiveTest"/>\n'
                    '</testsuite>\n'
                )

            with open(os.path.join(latency_dir, "OpenSimLiveTest-logsInAndStreamsTheRegion.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "logsInAndStreamsTheRegion",\n'
                    '  "status": "PASS",\n'
                    '  "enforcementMode": "warn",\n'
                    '  "totalElapsedMs": 4200,\n'
                    '  "lastPingRttMs": 38,\n'
                    '  "packetLossRatio": 0.0125,\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 620, "budgetMs": 15000, "withinBudget": true},\n'
                    '    {"name": "terrain_completion", "elapsedMs": 1100, "p95Ms": 1150, "budgetMs": 20000, "withinBudget": true}\n'
                    '  ],\n'
                    '  "assets": {"requested": 10, "decoded": 10, "failed": 0, "pending": 0, "completionRatio": 1.0},\n'
                    '  "budgetViolations": []\n'
                    '}\n'
                )

            with open(os.path.join(latency_dir, "OpenSimLiveSessionTest-warnCase.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveSessionTest",\n'
                    '  "testName": "warnCase",\n'
                    '  "status": "WARN",\n'
                    '  "enforcementMode": "warn",\n'
                    '  "totalElapsedMs": 1900,\n'
                    '  "lastPingRttMs": null,\n'
                    '  "packetLossRatio": 0.08,\n'
                    '  "operations": [{"name": "chat_echo", "elapsedMs": 310}],\n'
                    '  "budgetViolations": [\n'
                    '    {"metric": "circuit.packetLossRatio", "measured": "8.00%", "threshold": "<=5.00%", "message": "Circuit.packetLossRatio was 8.00% (budget <=5.00%)"}\n'
                    '  ]\n'
                    '}\n'
                )

            # Malformed JSON must be ignored gracefully without failing summary generation.
            with open(os.path.join(latency_dir, "corrupt.json"), "w", encoding="utf-8") as f:
                f.write("{not valid json")

            summary_path = os.path.join(tmp, "summary.md")
            rc = report_junit.main([
                "--title", "OpenSim Live Protocol Tests",
                "--results-dir", results_dir,
                "--latency-dir", latency_dir,
                "--step-outcome", "success",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc, 0)
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()

            self.assertIn("| 2 | 2 | 0 | 0 | 0 |", summary)
            self.assertIn("### Protocol Latency & Packet-Loss Baselines", summary)
            self.assertIn("`OpenSimLiveTest.logsInAndStreamsTheRegion`", summary)
            self.assertIn("login=620, terrain_completion=1100 (p95=1150)", summary)
            self.assertIn("| 38 | 1.25% | 10/10 (100%) | `PASS` |", summary)
            self.assertIn("| — | 8.00% | — | `WARN` |", summary)
            self.assertIn("#### Budget Threshold Notices", summary)
            self.assertIn("Circuit.packetLossRatio was 8.00% (budget <=5.00%)", summary)

    def test_latency_baseline_comparison_renders_table_annotations_and_fail_flag(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)
            with open(os.path.join(results_dir, "TEST-social.xml"), "w", encoding="utf-8") as f:
                f.write('<testsuite tests="1" failures="0"><testcase classname="OpenSimLiveSocialTest" name="instantMessagesTravelBothWays"/></testsuite>')

            with open(os.path.join(latency_dir, "social.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveSocialTest",\n'
                    '  "testName": "instantMessagesTravelBothWays",\n'
                    '  "status": "PASS",\n'
                    '  "totalElapsedMs": 1800,\n'
                    '  "operations": [\n'
                    '    {"name": "im_send_a_to_b", "elapsedMs": 120},\n'
                    '    {"name": "im_reply_b_to_a", "elapsedMs": 1200}\n'
                    '  ]\n'
                    '}\n'
                )

            baseline_path = os.path.join(tmp, "latency_baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 200.0},\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b": {"elapsedMs": 100.0},\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a": {"elapsedMs": 300.0}\n'
                    '  }\n'
                    '}\n'
                )

            summary_path = os.path.join(tmp, "summary.md")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc = report_junit.main([
                    "--title", "OpenSim Live Protocol Tests",
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("::error title=Live Latency Regression%3A OpenSimLiveSocialTest.instantMessagesTravelBothWays%3A%3Aim_reply_b_to_a::", out.getvalue())
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("#### Live Latency Baseline Comparison", summary)
            self.assertIn("`OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b` | 120 | 100 | +20ms (+20.0%) | `PASS`", summary)
            self.assertIn("`OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a` | 1200 | 300 | +900ms (+300.0%) | `FAIL`", summary)

    def test_latency_baseline_rejects_duplicate_json_keys_and_invalid_commit_sha(self):
        with tempfile.TemporaryDirectory() as tmp:
            dup_path = os.path.join(tmp, "dup_baseline.json")
            with open(dup_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 200.0},\n'
                    '  "metrics": {\n'
                    '    "Suite.test::op": {"elapsedMs": 100.0},\n'
                    '    "Suite.test::op": {"elapsedMs": 200.0}\n'
                    '  }\n'
                    '}\n'
                )
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = report_junit.main(["--validate-latency-baseline", dup_path])
            self.assertEqual(rc, 1)
            self.assertIn("Duplicate JSON key", err.getvalue())

            for bad_sha in ("local", "unknown", "abc123", "z" * 40):
                with self.subTest(bad_sha=bad_sha):
                    bad_sha_doc = {
                        "schemaVersion": 1,
                        "commit": {"sha": bad_sha, "branch": "main"},
                        "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 200.0},
                        "metrics": {"Suite.test::op": {"elapsedMs": 100.0}},
                    }
                    with self.assertRaisesRegex(ValueError, "40-character hexadecimal"):
                        report_junit.validate_latency_baseline_document(bad_sha_doc)

    def test_latency_comparison_emits_missing_failure_and_new_rows(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)
            with open(os.path.join(results_dir, "TEST-social.xml"), "w", encoding="utf-8") as f:
                f.write('<testsuite tests="1" failures="0"><testcase classname="OpenSimLiveSocialTest" name="instantMessagesTravelBothWays"/></testsuite>')

            # Emit one baselined op (im_send_a_to_b) and one NEW unbaselined op (im_extra),
            # while omitting baselined op im_reply_b_to_a.
            with open(os.path.join(latency_dir, "social.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveSocialTest",\n'
                    '  "testName": "instantMessagesTravelBothWays",\n'
                    '  "status": "PASS",\n'
                    '  "totalElapsedMs": 300,\n'
                    '  "operations": [\n'
                    '    {"name": "im_send_a_to_b", "elapsedMs": 110},\n'
                    '    {"name": "im_extra", "elapsedMs": 45}\n'
                    '  ]\n'
                    '}\n'
                )

            baseline_path = os.path.join(tmp, "latency_baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 200.0},\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b": {"elapsedMs": 100.0},\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a": {"elapsedMs": 300.0}\n'
                    '  }\n'
                    '}\n'
                )

            summary_path = os.path.join(tmp, "summary.md")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc = report_junit.main([
                    "--title", "OpenSim Live Protocol Tests",
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn(
                "::error title=Missing Live Latency Metric%3A OpenSimLiveSocialTest.instantMessagesTravelBothWays%3A%3Aim_reply_b_to_a::",
                out.getvalue(),
            )
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("`OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_extra` | 45 | — | — | `NEW`", summary)
            self.assertIn("`OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a` | — | 300 | — | `MISSING`", summary)

    def test_validate_latency_baseline_accepts_committed_and_minimal_documents(self):
        committed_path = os.path.join(
            os.path.dirname(__file__),
            "opensim_live_latency_baseline.json",
        )
        out = io.StringIO()
        err = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            rc = report_junit.main(["--validate-latency-baseline", committed_path])
        self.assertEqual(rc, 0, err.getvalue())
        self.assertEqual(err.getvalue(), "")
        self.assertIn("[report_junit] OK: validated", out.getvalue())

        baseline_doc = report_junit.load_latency_baseline(committed_path)
        assert baseline_doc is not None
        metric_keys = set(baseline_doc["metrics"].keys())
        for suite_prefix in ("OpenSimLiveSocialTest.", "OpenSimLiveTest.", "OpenSimLiveSessionTest."):
            self.assertTrue(
                any(k.startswith(suite_prefix) for k in metric_keys),
                f"Expected opensim_live_latency_baseline.json to contain entries for {suite_prefix}",
            )

        with tempfile.TemporaryDirectory() as tmp:
            minimal_path = os.path.join(tmp, "minimal_baseline.json")
            with open(minimal_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50, "hardThresholdPct": 150, "minDeltaMs": 0},\n'
                    '  "metrics": {\n'
                    '    "Suite.test::op_a": {"elapsedMs": 0, "allowZeroElapsedMs": true},\n'
                    '    "Suite.test::op_b": {"elapsedMs": 125.5, "softThresholdPct": 25.0, "hardThresholdPct": 75.0, "minDeltaMs": 20.0}\n'
                    '  }\n'
                    '}\n'
                )
            out = io.StringIO()
            err = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = report_junit.main(["--validate-latency-baseline", minimal_path])
            self.assertEqual(rc, 0, err.getvalue())
            self.assertIn("2 metric(s)", out.getvalue())

    def test_validate_latency_baseline_rejects_invalid_documents(self):
        valid_base = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
            },
            "metrics": {
                "Suite.test::op": {"elapsedMs": 100.0},
            },
        }
        invalid_cases = [
            ("non_object", []),
            ("bad_schema_version", {**valid_base, "schemaVersion": 2}),
            ("bool_schema_version", {**valid_base, "schemaVersion": True}),
            ("invalid_commit", {**valid_base, "commit": "abc123"}),
            ("invalid_environment", {**valid_base, "environment": ["Linux"]}),
            ("missing_defaults", {"schemaVersion": 1, "metrics": valid_base["metrics"]}),
            (
                "inverted_default_thresholds",
                {
                    **valid_base,
                    "defaults": {"softThresholdPct": 200.0, "hardThresholdPct": 100.0, "minDeltaMs": 250.0},
                },
            ),
            (
                "bool_default_threshold",
                {
                    **valid_base,
                    "defaults": {"softThresholdPct": True, "hardThresholdPct": 150.0, "minDeltaMs": 250.0},
                },
            ),
            (
                "negative_default_min_delta",
                {
                    **valid_base,
                    "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": -1.0},
                },
            ),
            (
                "nan_default_threshold",
                {
                    **valid_base,
                    "defaults": {"softThresholdPct": float("nan"), "hardThresholdPct": 150.0, "minDeltaMs": 250.0},
                },
            ),
            (
                "inf_default_threshold",
                {
                    **valid_base,
                    "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": float("inf"), "minDeltaMs": 250.0},
                },
            ),
            ("empty_metrics", {**valid_base, "metrics": {}}),
            ("blank_metric_key", {**valid_base, "metrics": {"   ": {"elapsedMs": 10.0}}}),
            ("non_object_metric_entry", {**valid_base, "metrics": {"Suite.test::op": 10.0}}),
            ("missing_elapsed_ms", {**valid_base, "metrics": {"Suite.test::op": {"minDeltaMs": 100.0}}}),
            ("negative_elapsed_ms", {**valid_base, "metrics": {"Suite.test::op": {"elapsedMs": -5.0}}}),
            ("bool_elapsed_ms", {**valid_base, "metrics": {"Suite.test::op": {"elapsedMs": False}}}),
            (
                "metric_soft_gt_default_hard",
                {**valid_base, "metrics": {"Suite.test::op": {"elapsedMs": 100.0, "softThresholdPct": 200.0}}},
            ),
            (
                "metric_hard_lt_default_soft",
                {**valid_base, "metrics": {"Suite.test::op": {"elapsedMs": 100.0, "hardThresholdPct": 25.0}}},
            ),
            (
                "metric_non_numeric_threshold",
                {**valid_base, "metrics": {"Suite.test::op": {"elapsedMs": 100.0, "minDeltaMs": "fast"}}},
            ),
        ]

        for name, doc in invalid_cases:
            with self.subTest(case=name):
                with self.assertRaises(ValueError):
                    report_junit.validate_latency_baseline_document(doc, source=f"{name}.json")

        with tempfile.TemporaryDirectory() as tmp:
            bad_json = os.path.join(tmp, "malformed.json")
            with open(bad_json, "w", encoding="utf-8") as f:
                f.write("{not-valid-json")

            for label, path in (
                ("missing", os.path.join(tmp, "does_not_exist.json")),
                ("malformed_json", bad_json),
            ):
                with self.subTest(cli_case=label):
                    err = io.StringIO()
                    with contextlib.redirect_stderr(err):
                        rc = report_junit.main(["--validate-latency-baseline", path])
                    self.assertEqual(rc, 1)
                    self.assertIn("Latency baseline validation failed", err.getvalue())

    def test_main_fails_closed_on_missing_malformed_or_invalid_latency_baseline(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            os.makedirs(results_dir)
            with open(os.path.join(results_dir, "TEST-ok.xml"), "w", encoding="utf-8") as f:
                f.write('<testsuite tests="1" failures="0"><testcase classname="Suite" name="ok"/></testsuite>')

            malformed_path = os.path.join(tmp, "malformed.json")
            with open(malformed_path, "w", encoding="utf-8") as f:
                f.write("{broken")

            invalid_schema_path = os.path.join(tmp, "invalid_schema.json")
            with open(invalid_schema_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": "bad", "hardThresholdPct": 150.0, "minDeltaMs": 250.0},\n'
                    '  "metrics": {"Suite.ok::op": {"elapsedMs": 100.0}}\n'
                    '}\n'
                )

            missing_path = os.path.join(tmp, "missing.json")
            summary_path = os.path.join(tmp, "summary.md")

            for label, baseline_path in (
                ("missing", missing_path),
                ("malformed", malformed_path),
                ("invalid_schema", invalid_schema_path),
            ):
                with self.subTest(case=label):
                    err = io.StringIO()
                    with contextlib.redirect_stderr(err):
                        rc = report_junit.main([
                            "--results-dir", results_dir,
                            "--latency-baseline", baseline_path,
                            "--summary-file", summary_path,
                        ])
                    self.assertEqual(rc, 1)
                    self.assertIn("Latency baseline validation failed", err.getvalue())

    def test_min_delta_rel_cap_caps_default_noise_floor_and_flags_fast_op_regressions(self):
        baseline_doc = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.25,
            },
            "metrics": {
                "OpenSimLiveTest.logsInAndStreamsTheRegion::login": {
                    "elapsedMs": 700.0,
                },
                "OpenSimLiveTest.logsInAndStreamsTheRegion::chat_echo": {
                    "elapsedMs": 4.0,
                },
                "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin": {
                    "elapsedMs": 82.0,
                },
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                    "elapsedMs": 0.0,
                    "allowZeroElapsedMs": True,
                    "minDeltaMs": 250.0,
                    "allowUncappedNoiseFloor": True,
                },
            },
        }
        report_junit.validate_latency_baseline_document(baseline_doc)

        reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "logsInAndStreamsTheRegion",
                "operations": [
                    {"name": "login", "elapsedMs": 1085.0},
                    {"name": "chat_echo", "elapsedMs": 8.0},
                    {"name": "region_handshake", "elapsedMs": 100.0},
                ],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "canLogOutAndInAgain",
                "operations": [
                    {"name": "relogin", "elapsedMs": 240.0},
                ],
            },
        ]
        rows = {row["key"]: row for row in report_junit.compare_latency_against_baseline(reports, baseline_doc)}
        self.assertEqual(rows["OpenSimLiveTest.logsInAndStreamsTheRegion::login"]["status"], "WARN")
        self.assertAlmostEqual(rows["OpenSimLiveTest.logsInAndStreamsTheRegion::login"]["minDeltaMs"], 175.0)
        # 4.0ms -> 8.0ms (+4ms) is within the 150.0ms bounded absolute noise floor -> PASS
        self.assertEqual(rows["OpenSimLiveTest.logsInAndStreamsTheRegion::chat_echo"]["status"], "PASS")
        self.assertAlmostEqual(
            rows["OpenSimLiveTest.logsInAndStreamsTheRegion::chat_echo"]["minDeltaMs"],
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        self.assertEqual(rows["OpenSimLiveSessionTest.canLogOutAndInAgain::relogin"]["status"], "FAIL")
        self.assertAlmostEqual(
            rows["OpenSimLiveSessionTest.canLogOutAndInAgain::relogin"]["minDeltaMs"],
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        # Zero-baseline entry retains its 250ms floor so 100ms does not false-positive.
        self.assertEqual(rows["OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"]["status"], "PASS")
        self.assertAlmostEqual(rows["OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"]["minDeltaMs"], 250.0)

        # Validation rejects blinding effective noise floor when minDeltaRelCap >= softThresholdPct/100 without opt-out.
        blinding_doc = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 1000.0,
                "minDeltaRelCap": 0.6,
            },
            "metrics": {"Suite.test::op": {"elapsedMs": 100.0}},
        }
        with self.assertRaisesRegex(ValueError, "blinding effective noise floor"):
            report_junit.validate_latency_baseline_document(blinding_doc)

    def test_resolve_latency_noise_floor_caps_non_zero_and_respects_opt_out(self):
        # With default MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS (25.0ms), small non-zero metrics
        # receive the bounded fast-tier absolute noise floor so sub-50ms metrics tolerate runner jitter.
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                1.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                29.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        # Tiered bucket caps bound oversized min_abs_floor by latency bucket:
        # < 50ms -> 25ms, 50ms..100ms -> 40ms, >= 100ms -> MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS (50ms).
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=25.0
            ),
            25.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=200.0
            ),
            25.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                62.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=200.0
            ),
            40.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                120.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=200.0
            ),
            report_junit.MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        # Explicit 0.0 min_abs_floor preserves purely proportional minDeltaRelCap floor.
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=0.0
            ),
            0.6,
        )
        # Larger non-zero metric (>333.3ms at 0.15 cap) is capped by minDeltaRelCap
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                1000.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            150.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                1200.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            180.0,
        )
        # Explicit metric override smaller than cap or min absolute floor is preserved
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                100.0, metric_override=5.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            5.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, metric_override=5.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=200.0
            ),
            5.0,
        )
        # minDeltaRelCap == 0 disables relative cap
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                100.0, default_min_delta=250.0, min_delta_rel_cap=0.0
            ),
            250.0,
        )
        # allow_uncapped respects MAX_UNCAPPED_LATENCY_NOISE_FLOOR_REL_CAP (3.0x)
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                100.0, metric_override=1000.0, allow_uncapped=True
            ),
            300.0,
        )
        # Zero-elapsed metric clamps to strict zero-baseline cap unless allow_uncapped is True
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                0.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            report_junit.MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                0.0, default_min_delta=250.0, min_delta_rel_cap=0.15, allow_uncapped=True
            ),
            250.0,
        )

    def test_compare_ms_metric_tolerates_sub_100ms_jitter_on_small_baseline(self):
        # With fast-tier 25.0ms cap on a 4.0ms baseline, +20ms runner jitter stays below floor -> PASS
        jitter_row = report_junit._compare_ms_metric(
            "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities",
            "OpenSimLiveTest.streamsAndDecodesRegionContent",
            "capabilities",
            24.0,
            4.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=200.0,
            allow_uncapped=False,
        )
        self.assertEqual(jitter_row["status"], "PASS")
        self.assertAlmostEqual(jitter_row["minDeltaMs"], 25.0)

        # With explicit 0.0ms min_abs_floor, +46ms regression (4.0ms -> 50.0ms) is NOT blinded -> FAIL
        zero_floor_row = report_junit._compare_ms_metric(
            "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities",
            "OpenSimLiveTest.streamsAndDecodesRegionContent",
            "capabilities",
            50.0,
            4.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=0.0,
            allow_uncapped=False,
        )
        self.assertEqual(zero_floor_row["status"], "FAIL")
        self.assertAlmostEqual(zero_floor_row["minDeltaMs"], 0.6)

        # +30ms regression (4.0ms -> 34.0ms, +750%) meets both 25ms fast-tier floor and hard threshold -> FAIL
        regression_row = report_junit._compare_ms_metric(
            "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities",
            "OpenSimLiveTest.streamsAndDecodesRegionContent",
            "capabilities",
            34.0,
            4.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=200.0,
            allow_uncapped=False,
        )
        self.assertEqual(regression_row["status"], "FAIL")

        # 29ms -> 50ms (+21ms) login jitter is below the fast-tier 25.0ms cap -> PASS
        login_jitter_row = report_junit._compare_ms_metric(
            "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::login",
            "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError",
            "login",
            50.0,
            29.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=200.0,
            allow_uncapped=False,
        )
        self.assertEqual(login_jitter_row["status"], "PASS")
        self.assertAlmostEqual(login_jitter_row["minDeltaMs"], 25.0)

        # 29ms -> 136ms (+107ms, +369.0%) login regression exceeds 25ms fast-tier floor and hard threshold -> FAIL
        login_regression_row = report_junit._compare_ms_metric(
            "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::login",
            "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError",
            "login",
            136.0,
            29.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=200.0,
            allow_uncapped=False,
        )
        self.assertEqual(login_regression_row["status"], "FAIL")

        # 500ms -> 1300ms (+800ms, +160.0%) regression stays governed by 15% relative cap (75.0ms) -> FAIL
        multi_hundred_regression_row = report_junit._compare_ms_metric(
            "OpenSimLiveSessionTest.ais3OutfitOperationsMeasureLatencyOrMarkUnsupported::login",
            "OpenSimLiveSessionTest.ais3OutfitOperationsMeasureLatencyOrMarkUnsupported",
            "login",
            1300.0,
            500.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=200.0,
            allow_uncapped=False,
        )
        self.assertEqual(multi_hundred_regression_row["status"], "FAIL")
        self.assertAlmostEqual(
            multi_hundred_regression_row["minDeltaMs"],
            75.0,
        )

        # 1200ms -> 3100ms (+1900ms, +158.3%) stays governed by the 15% relative cap (180.0ms) -> FAIL
        large_baseline_regression_row = report_junit._compare_ms_metric(
            "OpenSimLiveSessionTest.ais3OutfitOperationsMeasureLatencyOrMarkUnsupported::login",
            "OpenSimLiveSessionTest.ais3OutfitOperationsMeasureLatencyOrMarkUnsupported",
            "login",
            3100.0,
            1200.0,
            soft_pct=50.0,
            hard_pct=150.0,
            min_delta_ms=250.0,
            min_delta_rel_cap=0.15,
            min_abs_floor=200.0,
            allow_uncapped=False,
        )
        self.assertEqual(large_baseline_regression_row["status"], "FAIL")
        self.assertAlmostEqual(large_baseline_regression_row["minDeltaMs"], 180.0)

    def test_validate_latency_baseline_rejects_blinding_floors_and_oversized_zero_elapsed_floors(self):
        # Valid small non-zero baselines (1.0ms, 4.0ms) pass validation under default settings
        valid_small_baselines = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},
            "metrics": {
                "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::event_queue_get": {
                    "elapsedMs": 1.0,
                },
                "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities": {
                    "elapsedMs": 4.0,
                },
            },
        }
        report_junit.validate_latency_baseline_document(valid_small_baselines)

        # Old oversized minDeltaMs (1000ms on 1.0ms metric) must fail validation
        blinding_override = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},
            "metrics": {
                "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::event_queue_get": {
                    "elapsedMs": 1.0,
                    "minDeltaMs": 1000.0,
                }
            },
        }
        with self.assertRaisesRegex(ValueError, "blinding minDeltaMs"):
            report_junit.validate_latency_baseline_document(blinding_override)

        # Effective noise floor >= softThresholdPct of elapsedMs must fail when minDeltaRelCap is too high
        blinding_effective = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.6},
            "metrics": {
                "Suite.test::op": {"elapsedMs": 100.0},
            },
        }
        with self.assertRaisesRegex(ValueError, "blinding effective noise floor"):
            report_junit.validate_latency_baseline_document(blinding_effective)

        # Oversized minDeltaRelCap on a small baseline (4.0ms) must also fail validation
        blinding_effective_small = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.6},
            "metrics": {
                "Suite.test::small_op": {"elapsedMs": 4.0},
            },
        }
        with self.assertRaisesRegex(ValueError, "blinding effective noise floor"):
            report_junit.validate_latency_baseline_document(blinding_effective_small)

        # Oversized minDeltaMs on zero-elapsed metric (with explicit allowZeroElapsedMs opt-out) must fail validation
        oversized_zero = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},
            "metrics": {
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                    "elapsedMs": 0.0,
                    "allowZeroElapsedMs": True,
                    "minDeltaMs": 1000.0,
                }
            },
        }
        with self.assertRaisesRegex(ValueError, "elapsedMs=0 has oversized minDeltaMs"):
            report_junit.validate_latency_baseline_document(oversized_zero)

        # Explicit allowUncappedNoiseFloor: true opt-out passes validation
        opted_out = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},
            "metrics": {
                "Suite.test::op": {"elapsedMs": 10.0, "minDeltaMs": 50.0, "allowUncappedNoiseFloor": True},
            },
        }
        report_junit.validate_latency_baseline_document(opted_out)

        # Non-boolean allowUncappedNoiseFloor is rejected
        bad_opt_out = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0},
            "metrics": {
                "Suite.test::op": {"elapsedMs": 10.0, "allowUncappedNoiseFloor": "yes"},
            },
        }
        with self.assertRaisesRegex(ValueError, "allowUncappedNoiseFloor must be a boolean"):
            report_junit.validate_latency_baseline_document(bad_opt_out)

    def test_percentiles_ping_packet_loss_and_asset_completion_emit_warn_and_fail_annotations(self):
        baseline_doc = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.25,
                "pingRttMinDeltaMs": 25.0,
                "packetLossWarnDelta": 0.005,
                "packetLossFailDelta": 0.01,
                "assetCompletionWarnDelta": 0.02,
                "assetCompletionFailDelta": 0.10,
            },
            "metrics": {
                "OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture": {
                    "elapsedMs": 260.0,
                    "p50Ms": 200.0,
                    "p95Ms": 260.0,
                },
            },
            "telemetry": {
                "OpenSimLiveTest.streamsAndDecodesRegionContent": {
                    "lastPingRttMs": 20.0,
                    "packetLossRatio": 0.0,
                    "assetCompletionRatio": 1.0,
                },
            },
        }
        report_junit.validate_latency_baseline_document(baseline_doc)

        warn_reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "lastPingRttMs": 45.0,
                "packetLossRatio": 0.006,
                "operations": [
                    {"name": "get_texture", "elapsedMs": 270.0, "p50Ms": 360.0, "p95Ms": 420.0},
                ],
                "assets": {"requested": 100, "decoded": 95, "failed": 5, "pending": 0, "completionRatio": 0.95},
            }
        ]
        warn_rows = report_junit.compare_latency_against_baseline(warn_reports, baseline_doc)
        warn_by_key = {row["key"]: row for row in warn_rows}
        self.assertEqual(warn_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture"]["status"], "PASS")
        self.assertEqual(warn_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p50Ms"]["status"], "WARN")
        self.assertEqual(warn_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p95Ms"]["status"], "WARN")
        self.assertEqual(warn_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::lastPingRttMs"]["status"], "WARN")
        self.assertEqual(warn_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::packetLossRatio"]["status"], "WARN")
        self.assertEqual(warn_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::assets.completionRatio"]["status"], "WARN")

        warn_buf = io.StringIO()
        report_junit.emit_latency_baseline_annotations(warn_rows, stream=warn_buf)
        warn_out = warn_buf.getvalue()
        for suffix in ("get_texture%3A%3Ap50Ms", "get_texture%3A%3Ap95Ms", "lastPingRttMs", "packetLossRatio", "assets.completionRatio"):
            self.assertIn(f"::warning title=Live Latency Regression%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3A{suffix}::", warn_out)

        fail_reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "lastPingRttMs": 60.0,
                "packetLossRatio": 0.02,
                "operations": [
                    {"name": "get_texture", "elapsedMs": 270.0, "p50Ms": 520.0, "p95Ms": 680.0},
                ],
                "assets": {"requested": 100, "decoded": 85, "failed": 15, "pending": 0, "completionRatio": 0.85},
            }
        ]
        fail_rows = report_junit.compare_latency_against_baseline(fail_reports, baseline_doc)
        fail_by_key = {row["key"]: row for row in fail_rows}
        self.assertEqual(fail_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p50Ms"]["status"], "FAIL")
        self.assertEqual(fail_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p95Ms"]["status"], "FAIL")
        self.assertEqual(fail_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::lastPingRttMs"]["status"], "FAIL")
        self.assertEqual(fail_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::packetLossRatio"]["status"], "FAIL")
        self.assertEqual(fail_by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::assets.completionRatio"]["status"], "FAIL")

        fail_buf = io.StringIO()
        report_junit.emit_latency_baseline_annotations(fail_rows, stream=fail_buf)
        fail_out = fail_buf.getvalue()
        for suffix in ("get_texture%3A%3Ap50Ms", "get_texture%3A%3Ap95Ms", "lastPingRttMs", "packetLossRatio", "assets.completionRatio"):
            self.assertIn(f"::error title=Live Latency Regression%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3A{suffix}::", fail_out)

        md = report_junit.render_markdown(
            totals={"files": 1, "tests": 1, "passed": 1, "failures": 0, "errors": 0, "skipped": 0},
            failures=[],
            latency_comparison=fail_rows,
        )
        self.assertIn("`OpenSimLiveTest.streamsAndDecodesRegionContent::packetLossRatio` | 2.00% | 0.00% | +2.00pp | `FAIL`", md)
        self.assertIn("`OpenSimLiveTest.streamsAndDecodesRegionContent::assets.completionRatio` | 85.00% | 100.00% | -15.00pp | `FAIL`", md)

    def test_committed_live_latency_baseline_catches_2x_regression_on_fast_ops(self):
        committed_path = os.path.join(os.path.dirname(__file__), "opensim_live_latency_baseline.json")
        baseline = report_junit.load_latency_baseline(committed_path)
        assert baseline is not None
        self.assertIn("minDeltaRelCap", baseline["defaults"])
        self.assertIn("telemetry", baseline)
        for key, entry in baseline["metrics"].items():
            self.assertGreater(
                float(entry["elapsedMs"]),
                0.0,
                f"Committed latency baseline entry {key!r} must have strictly positive elapsedMs",
            )

        login_base = baseline["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::login"]["elapsedMs"]
        chat_base = baseline["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::chat_echo"]["elapsedMs"]
        relogin_base = baseline["metrics"]["OpenSimLiveSessionTest.canLogOutAndInAgain::relogin"]["elapsedMs"]
        min_abs_floor = float(
            baseline["defaults"].get(
                "minAbsNoiseFloorMs", report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS
            )
        )
        reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "logsInAndStreamsTheRegion",
                "operations": [
                    {"name": "login", "elapsedMs": max(login_base * 2.0, login_base + min_abs_floor + 1.0)},
                    {"name": "chat_echo", "elapsedMs": max(chat_base * 2.0, chat_base + min_abs_floor + 1.0)},
                ],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "canLogOutAndInAgain",
                "operations": [
                    {"name": "relogin", "elapsedMs": max(relogin_base * 2.0, relogin_base + min_abs_floor + 1.0)},
                ],
            },
        ]
        by_key = {row["key"]: row for row in report_junit.compare_latency_against_baseline(reports, baseline)}
        self.assertIn(by_key["OpenSimLiveTest.logsInAndStreamsTheRegion::login"]["status"], ("WARN", "FAIL"))
        self.assertIn(by_key["OpenSimLiveTest.logsInAndStreamsTheRegion::chat_echo"]["status"], ("WARN", "FAIL"))
        self.assertIn(by_key["OpenSimLiveSessionTest.canLogOutAndInAgain::relogin"]["status"], ("WARN", "FAIL"))

    def test_compare_applies_capped_noise_floor_and_classifies_unsupported_operations(self):
        baseline_doc = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
            },
            "metrics": {
                "OpenSimLiveTest.streamsAndDecodesRegionContent::chat_echo": {"elapsedMs": 4.0},
            },
        }
        reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [
                    # 154ms vs 4ms baseline is +150ms (+3750%) -> must FAIL because effective floor is 150.0ms, not 250ms
                    {"name": "chat_echo", "elapsedMs": 154},
                    # UNSUPPORTED capability must be classified as UNSUPPORTED, not NEW
                    {"name": "ais3_cof", "elapsedMs": 0, "status": "UNSUPPORTED", "note": "InventoryAPIv3 not advertised"},
                ],
            }
        ]
        rows = report_junit.compare_latency_against_baseline(reports, baseline_doc)
        by_key = {row["key"]: row for row in rows}
        self.assertEqual(by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::chat_echo"]["status"], "FAIL")
        self.assertAlmostEqual(
            by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::chat_echo"]["minDeltaMs"],
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        self.assertEqual(by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::ais3_cof"]["status"], "UNSUPPORTED")
        self.assertIsNone(by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::ais3_cof"]["currentMs"])

    def test_fail_on_new_fails_on_unbaselined_metric_and_passes_on_unsupported_ais3_cof(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)
            with open(os.path.join(results_dir, "TEST-live.xml"), "w", encoding="utf-8") as f:
                f.write('<testsuite tests="1" failures="0"><testcase classname="OpenSimLiveTest" name="streamsAndDecodesRegionContent"/></testsuite>')

            baseline_path = os.path.join(tmp, "baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveTest.streamsAndDecodesRegionContent::login": {"elapsedMs": 80.0}\n'
                    '  }\n'
                    '}\n'
                )

            # 1) Supported baselined metric + UNSUPPORTED ais3_cof -> passes with --fail-on-new
            report_path = os.path.join(latency_dir, "live.json")
            with open(report_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "streamsAndDecodesRegionContent",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 85},\n'
                    '    {"name": "ais3_cof", "elapsedMs": 0, "status": "UNSUPPORTED"}\n'
                    '  ]\n'
                    '}\n'
                )
            summary_ok = os.path.join(tmp, "summary_ok.md")
            out_ok = io.StringIO()
            with contextlib.redirect_stdout(out_ok):
                rc_ok = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", summary_ok,
                ])
            self.assertEqual(rc_ok, 0)
            self.assertEqual(out_ok.getvalue(), "")
            with open(summary_ok, encoding="utf-8") as f:
                self.assertIn("`UNSUPPORTED`", f.read())

            # 2) Adding an unbaselined supported operation -> fails with --fail-on-new and emits error annotation
            with open(report_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "streamsAndDecodesRegionContent",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 85},\n'
                    '    {"name": "unbaselined_op", "elapsedMs": 42},\n'
                    '    {"name": "ais3_cof", "elapsedMs": 0, "status": "UNSUPPORTED"}\n'
                    '  ]\n'
                    '}\n'
                )
            summary_fail = os.path.join(tmp, "summary_fail.md")
            out_fail = io.StringIO()
            with contextlib.redirect_stdout(out_fail):
                rc_fail = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", summary_fail,
                ])
            self.assertEqual(rc_fail, 1)
            self.assertIn(
                "::error title=Unbaselined Live Latency Metric%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3Aunbaselined_op::",
                out_fail.getvalue(),
            )

    def test_write_latency_baseline_emits_validated_candidate_and_skips_unsupported(self):
        with tempfile.TemporaryDirectory() as tmp:
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(latency_dir)
            with open(os.path.join(latency_dir, "r1.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "streamsAndDecodesRegionContent",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 80},\n'
                    '    {"name": "ais3_cof", "elapsedMs": 0, "status": "UNSUPPORTED"}\n'
                    '  ]\n'
                    '}\n'
                )
            candidate_path = os.path.join(tmp, "out", "candidate.json")
            summary_path = os.path.join(tmp, "summary.md")
            rc = report_junit.main([
                "--latency-dir", latency_dir,
                "--write-latency-baseline", candidate_path,
                "--soft-threshold-pct", "50",
                "--hard-threshold-pct", "150",
                "--min-delta-ms", "250",
                "--min-delta-rel-cap", "0.15",
                "--commit-sha", "a" * 40,
                "--commit-branch", "main",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc, 0)
            self.assertTrue(os.path.isfile(candidate_path))

            # Validate candidate via CLI
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc_val = report_junit.main(["--validate-latency-baseline", candidate_path])
            self.assertEqual(rc_val, 0)
            doc = report_junit.load_latency_baseline(candidate_path)
            assert doc is not None
            self.assertIn("OpenSimLiveTest.streamsAndDecodesRegionContent::login", doc["metrics"])
            self.assertNotIn("OpenSimLiveTest.streamsAndDecodesRegionContent::ais3_cof", doc["metrics"])
            self.assertEqual(doc["commit"]["sha"], "a" * 40)
            self.assertEqual(doc["defaults"]["minDeltaRelCap"], 0.15)

    def test_committed_baseline_covers_83_operations_and_aligns_with_refresh_workflow(self):
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        committed_path = os.path.join(repo_root, "tools", "ci", "opensim_live_latency_baseline.json")
        workflow_path = os.path.join(
            repo_root, ".github", "workflows", "opensim-live-latency-baseline-refresh.yml"
        )
        out = io.StringIO()
        err = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            rc = report_junit.main([
                "--validate-latency-baseline", committed_path,
                "--check-refresh-workflow", workflow_path,
                "--check-instrumentation-root", repo_root,
                "--allow-pending-calibration",
                "--require-run-provenance",
            ])
        self.assertEqual(rc, 0, err.getvalue())
        self.assertIn("83 metric(s)", out.getvalue())
        self.assertIn("aligned with", out.getvalue())

        doc = report_junit.load_latency_baseline(committed_path)
        assert doc is not None
        self.assertEqual(len(doc["metrics"]), 83)
        self.assertTrue(all("realWorldContentSummary" not in k for k in doc["metrics"]))
        self.assertTrue(all(not k.endswith("::ais3_cof") for k in doc["metrics"]))

        # Verify drifted workflow defaults or write permissions are rejected
        with tempfile.TemporaryDirectory() as tmp:
            drifted_wf = os.path.join(tmp, "drifted.yml")
            with open(workflow_path, encoding="utf-8") as src:
                wf_text = src.read()
            with open(drifted_wf, "w", encoding="utf-8") as dst:
                dst.write(wf_text.replace("default: '50'", "default: '99'", 1))
            with self.assertRaisesRegex(ValueError, "drifted"):
                report_junit.validate_latency_baseline_workflow_alignment(doc, drifted_wf)

            write_wf = os.path.join(tmp, "write_perms.yml")
            with open(write_wf, "w", encoding="utf-8") as dst:
                dst.write(wf_text.replace("contents: read", "contents: write", 1))
            with self.assertRaisesRegex(ValueError, "read-only permissions"):
                report_junit.validate_latency_baseline_workflow_alignment(doc, write_wf)

    def test_empty_failed_run_skips_missing_latency_annotations_and_keeps_baseline_validation(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)

            baseline_path = os.path.join(tmp, "latency_baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 200.0},\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b": {"elapsedMs": 100.0},\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a": {"elapsedMs": 300.0}\n'
                    '  }\n'
                    '}\n'
                )

            summary_path = os.path.join(tmp, "summary_failed_empty.md")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc = report_junit.main([
                    "--title", "OpenSim Live Protocol Tests",
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--step-outcome", "failure",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            self.assertNotIn("Missing Live Latency Metric", out.getvalue())
            self.assertNotIn("::error", out.getvalue())
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("No JUnit XML reports were found in the test results directory.", summary)
            self.assertIn("Live latency baseline comparison was skipped", summary)
            self.assertNotIn("`MISSING`", summary)

            # Invalid baseline must still fail closed even on an empty failed run.
            malformed_path = os.path.join(tmp, "malformed.json")
            with open(malformed_path, "w", encoding="utf-8") as f:
                f.write("{broken")
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", malformed_path,
                    "--fail-on-latency-regression",
                    "--step-outcome", "failure",
                    "--summary-file", os.path.join(tmp, "summary_invalid.md"),
                ])
            self.assertEqual(rc, 1)
            self.assertIn("Latency baseline validation failed", err.getvalue())

    def test_empty_success_unspecified_or_partial_failed_runs_still_fail_on_missing_latency_metrics(self):
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = os.path.join(tmp, "latency_baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 200.0},\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b": {"elapsedMs": 100.0},\n'
                    '    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a": {"elapsedMs": 300.0}\n'
                    '  }\n'
                    '}\n'
                )

            # 1. Empty run with step_outcome="success" and empty run with omitted step_outcome
            for label, outcome_args in (
                ("empty_success", ["--step-outcome", "success"]),
                ("empty_unspecified", []),
            ):
                with self.subTest(case=label):
                    results_dir = os.path.join(tmp, f"results_{label}")
                    latency_dir = os.path.join(tmp, f"latency_{label}")
                    os.makedirs(results_dir)
                    os.makedirs(latency_dir)
                    summary_path = os.path.join(tmp, f"summary_{label}.md")
                    out = io.StringIO()
                    with contextlib.redirect_stdout(out):
                        rc = report_junit.main([
                            "--results-dir", results_dir,
                            "--latency-dir", latency_dir,
                            "--latency-baseline", baseline_path,
                            "--fail-on-latency-regression",
                            "--summary-file", summary_path,
                            *outcome_args,
                        ])
                    self.assertEqual(rc, 1)
                    self.assertIn("Missing Live Latency Metric", out.getvalue())

            # 2. Partial failed run (JUnit XML exists, latency metrics missing)
            partial_results = os.path.join(tmp, "results_partial")
            partial_latency = os.path.join(tmp, "latency_partial")
            os.makedirs(partial_results)
            os.makedirs(partial_latency)
            with open(os.path.join(partial_results, "TEST-social.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<testsuite tests="1" failures="1">'
                    '<testcase classname="OpenSimLiveSocialTest" name="instantMessagesTravelBothWays">'
                    '<failure message="boom"/>'
                    '</testcase></testsuite>'
                )
            summary_path = os.path.join(tmp, "summary_partial.md")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc = report_junit.main([
                    "--results-dir", partial_results,
                    "--latency-dir", partial_latency,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--step-outcome", "failure",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("Missing Live Latency Metric", out.getvalue())
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertNotIn("Live latency baseline comparison was skipped", summary)
            self.assertIn("`MISSING`", summary)

    def test_build_latency_baseline_preserves_percentiles_12_telemetry_suites_15_defaults_and_provenance(self):
        existing_baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "p50SoftThresholdPct": 45.0,
                "p50HardThresholdPct": 140.0,
                "p95SoftThresholdPct": 55.0,
                "p95HardThresholdPct": 160.0,
                "pingRttSoftThresholdPct": 50.0,
                "pingRttHardThresholdPct": 150.0,
                "pingRttMinDeltaMs": 25.0,
                "packetLossWarnDelta": 0.005,
                "packetLossFailDelta": 0.01,
                "assetCompletionWarnDelta": 0.02,
                "assetCompletionFailDelta": 0.10,
            },
            "metrics": {"Suite.t::op": {"elapsedMs": 10.0}},
        }
        suites_spec = [
            ("OpenSimLiveTest", "logsInAndStreamsTheRegion", 18.0, 0.0, None),
            ("OpenSimLiveTest", "streamsAndDecodesRegionContent", 21.0, 0.0, {"requested": 12, "decoded": 12, "completionRatio": 1.0}),
            ("OpenSimLiveSessionTest", "ownChatIsEchoedAndInventoryLoads", 19.0, 0.0, {"requested": 0, "decoded": 0, "completionRatio": 1.0}),
            ("OpenSimLiveSessionTest", "canLogOutAndInAgain", 22.0, 0.0, None),
            ("OpenSimLiveSessionTest", "riggedMeshServedByOpenSimKeepsItsRig", 24.0, 0.001, {"requested": 5, "decoded": 5, "completionRatio": 1.0}),
            ("OpenSimLiveSessionTest", "objectSoundsArriveFromOpenSimDownloadAndPlayInSpace", 23.0, 0.0, {"requested": 3, "decoded": 3, "completionRatio": 1.0}),
            ("OpenSimLiveSessionTest", "eventQueueGetDeliversAndRecoversFromTransientError", 17.0, 0.0, None),
            ("OpenSimLiveSocialTest", "theOtherAvatarShowsUpOnTheRadarWithItsName", 20.0, 0.0, None),
            ("OpenSimLiveSocialTest", "instantMessagesTravelBothWays", 26.0, 0.0, None),
            ("OpenSimLiveSocialTest", "aFriendRequestIsOfferedAcceptedAndBothSidesBecomeFriends", 27.0, 0.0, None),
            ("OpenSimLiveSocialTest", "aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder", 28.0, 0.0, None),
            ("OpenSimLiveSocialTest", "anotherResidentsProfileIsAnswered", 16.0, 0.0, None),
        ]
        reports = []
        for idx, (suite, test_name, rtt, loss, assets) in enumerate(suites_spec):
            ops = [{"name": "login", "elapsedMs": 70.0 + idx}]
            if test_name == "streamsAndDecodesRegionContent":
                ops.append({"name": "get_texture", "elapsedMs": 115.0, "p50Ms": 80.0, "p95Ms": 112.0})
            if test_name == "logsInAndStreamsTheRegion":
                ops.append({"name": "region_handshake", "elapsedMs": 12.5})
                ops.append({"name": "capabilities", "elapsedMs": 0.42})
            reports.append({
                "suite": suite,
                "testName": test_name,
                "lastPingRttMs": rtt,
                "packetLossRatio": loss,
                "operations": ops,
                "assets": assets,
            })

        doc = report_junit.build_latency_baseline_document(
            reports,
            existing_baseline=existing_baseline,
            commit_sha="b" * 40,
            commit_branch="main",
            provenance_workflow="OpenSim Live Latency Baseline Refresh",
            provenance_run_id="987654321",
        )
        # Validate with strict provenance enabled
        report_junit.validate_latency_baseline_document(doc, require_run_provenance=True)

        # All 15 defaults preserved
        expected_defaults = {
            "softThresholdPct",
            "hardThresholdPct",
            "minDeltaMs",
            "minDeltaRelCap",
            "p50SoftThresholdPct",
            "p50HardThresholdPct",
            "p95SoftThresholdPct",
            "p95HardThresholdPct",
            "pingRttSoftThresholdPct",
            "pingRttHardThresholdPct",
            "pingRttMinDeltaMs",
            "packetLossWarnDelta",
            "packetLossFailDelta",
            "assetCompletionWarnDelta",
            "assetCompletionFailDelta",
        }
        self.assertEqual(set(doc["defaults"].keys()), expected_defaults)
        self.assertEqual(doc["defaults"]["p50SoftThresholdPct"], 45.0)
        self.assertEqual(doc["defaults"]["p95HardThresholdPct"], 160.0)

        # Percentiles and sub-millisecond elapsedMs preserved
        tex_entry = doc["metrics"]["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture"]
        self.assertEqual(tex_entry["elapsedMs"], 115.0)
        self.assertEqual(tex_entry["p50Ms"], 80.0)
        self.assertEqual(tex_entry["p95Ms"], 112.0)
        self.assertEqual(
            doc["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"]["elapsedMs"],
            12.5,
        )
        self.assertEqual(
            doc["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::capabilities"]["elapsedMs"],
            0.42,
        )
        self.assertTrue(
            report_junit.is_valid_sha256_hex(doc["commit"]["instrumentationSha256"])
        )

        # All 12 telemetry suites preserved; requested == 0 omits assetCompletionRatio
        self.assertEqual(len(doc["telemetry"]), 12)
        self.assertEqual(
            doc["telemetry"]["OpenSimLiveTest.streamsAndDecodesRegionContent"]["assetCompletionRatio"],
            1.0,
        )
        self.assertNotIn(
            "assetCompletionRatio",
            doc["telemetry"]["OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads"],
        )

        # Provenance recorded
        self.assertEqual(doc["commit"]["sha"], "b" * 40)
        self.assertEqual(doc["commit"]["branch"], "main")
        self.assertEqual(doc["commit"]["workflow"], "OpenSim Live Latency Baseline Refresh")
        self.assertEqual(doc["commit"]["runId"], "987654321")

    def test_compare_emits_new_rows_and_fails_on_new_for_missing_percentiles_and_telemetry(self):
        baseline_doc = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
            },
            "metrics": {
                "OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture": {
                    "elapsedMs": 115.0,
                },
            },
        }
        reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "lastPingRttMs": 24.0,
                "packetLossRatio": 0.0,
                "operations": [
                    {"name": "get_texture", "elapsedMs": 115.0, "p50Ms": 80.0, "p95Ms": 110.0},
                ],
                "assets": {"requested": 10, "decoded": 10, "failed": 0, "pending": 0, "completionRatio": 1.0},
            }
        ]
        rows = report_junit.compare_latency_against_baseline(reports, baseline_doc)
        by_key = {row["key"]: row for row in rows}
        self.assertEqual(by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture"]["status"], "PASS")
        for missing_key in (
            "OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p50Ms",
            "OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p95Ms",
            "OpenSimLiveTest.streamsAndDecodesRegionContent::lastPingRttMs",
            "OpenSimLiveTest.streamsAndDecodesRegionContent::packetLossRatio",
            "OpenSimLiveTest.streamsAndDecodesRegionContent::assets.completionRatio",
        ):
            with self.subTest(key=missing_key):
                self.assertIn(missing_key, by_key)
                self.assertEqual(by_key[missing_key]["status"], "NEW")

        # Verify requested == 0 does NOT emit a NEW row for assets.completionRatio
        zero_req_reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [{"name": "get_texture", "elapsedMs": 115.0}],
                "assets": {"requested": 0, "decoded": 0, "failed": 0, "pending": 0, "completionRatio": 1.0},
            }
        ]
        zero_req_keys = {row["key"] for row in report_junit.compare_latency_against_baseline(zero_req_reports, baseline_doc)}
        self.assertNotIn("OpenSimLiveTest.streamsAndDecodesRegionContent::assets.completionRatio", zero_req_keys)

        # CLI --fail-on-new must exit non-zero and emit error annotations for missing percentiles/telemetry
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)
            with open(os.path.join(results_dir, "TEST-live.xml"), "w", encoding="utf-8") as f:
                f.write('<testsuite tests="1" failures="0"><testcase classname="OpenSimLiveTest" name="streamsAndDecodesRegionContent"/></testsuite>')
            baseline_path = os.path.join(tmp, "baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                report_junit.json.dump(baseline_doc, f)
            with open(os.path.join(latency_dir, "r.json"), "w", encoding="utf-8") as f:
                report_junit.json.dump(reports[0], f)
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-new",
                    "--summary-file", os.path.join(tmp, "summary.md"),
                ])
            self.assertEqual(rc, 1)
            ann = out.getvalue()
            self.assertIn("get_texture%3A%3Ap50Ms", ann)
            self.assertIn("get_texture%3A%3Ap95Ms", ann)
            self.assertIn("lastPingRttMs", ann)
            self.assertIn("packetLossRatio", ann)
            self.assertIn("assets.completionRatio", ann)
            self.assertIn("100.00%", ann)

    def test_validate_latency_baseline_require_run_provenance_enforces_commit_fields(self):
        base_doc = {
            "schemaVersion": 1,
            "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},
            "metrics": {"Suite.test::op": {"elapsedMs": 100.0}},
        }
        valid_digest = "a" * 64
        invalid_commits = [
            ("missing_commit", {}),
            ("missing_workflow", {"commit": {"sha": "a" * 40, "runId": "12345", "instrumentationSha256": valid_digest}}),
            ("missing_run_id", {"commit": {"sha": "a" * 40, "workflow": "Refresh", "instrumentationSha256": valid_digest}}),
            ("invalid_run_id", {"commit": {"sha": "a" * 40, "workflow": "Refresh", "runId": "abc", "instrumentationSha256": valid_digest}}),
            ("zero_run_id", {"commit": {"sha": "a" * 40, "workflow": "Refresh", "runId": "0", "instrumentationSha256": valid_digest}}),
            ("short_sha", {"commit": {"sha": "abc123", "workflow": "Refresh", "runId": "12345", "instrumentationSha256": valid_digest}}),
            ("missing_instrumentation_sha256", {"commit": {"sha": "a" * 40, "workflow": "Refresh", "runId": "12345"}}),
            ("invalid_instrumentation_sha256", {"commit": {"sha": "a" * 40, "workflow": "Refresh", "runId": "12345", "instrumentationSha256": "not-a-sha256"}}),
        ]
        with tempfile.TemporaryDirectory() as tmp:
            for label, extra in invalid_commits:
                with self.subTest(case=label):
                    path = os.path.join(tmp, f"{label}.json")
                    with open(path, "w", encoding="utf-8") as f:
                        report_junit.json.dump({**base_doc, **extra}, f)
                    err = io.StringIO()
                    with contextlib.redirect_stderr(err):
                        rc = report_junit.main(["--validate-latency-baseline", path, "--require-run-provenance"])
                    self.assertEqual(rc, 1)
                    self.assertIn("Latency baseline validation failed", err.getvalue())

            valid_path = os.path.join(tmp, "valid.json")
            with open(valid_path, "w", encoding="utf-8") as f:
                report_junit.json.dump(
                    {
                        **base_doc,
                        "commit": {
                            "sha": "c" * 40,
                            "branch": "main",
                            "workflow": "OpenSim Live Latency Baseline Refresh",
                            "runId": "123456789",
                            "instrumentationSha256": valid_digest,
                        },
                    },
                    f,
                )
            out = io.StringIO()
            err = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = report_junit.main(["--validate-latency-baseline", valid_path, "--require-run-provenance"])
            self.assertEqual(rc, 0, err.getvalue())
            self.assertIn("[report_junit] OK: validated", out.getvalue())

    def test_validate_latency_baseline_rejects_non_positive_elapsed_ms_by_default_and_under_provenance(self):
        base_doc = {
            "schemaVersion": 1,
            "commit": {
                "sha": "c" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "51525520576",
                "instrumentationSha256": "b" * 64,
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
            },
            "metrics": {
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {"elapsedMs": 0.0},
            },
        }
        # Zero elapsedMs is rejected by default even without --require-run-provenance.
        with self.assertRaisesRegex(ValueError, "elapsedMs must be > 0.0"):
            report_junit.validate_latency_baseline_document(base_doc, require_run_provenance=False)

        # Explicit allowZeroElapsedMs: true permits 0.0 only when provenance is not required.
        opted_in_doc = {
            **base_doc,
            "metrics": {
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                    "elapsedMs": 0.0,
                    "allowZeroElapsedMs": True,
                },
            },
        }
        report_junit.validate_latency_baseline_document(opted_in_doc, require_run_provenance=False)

        # Under --require-run-provenance, 0.0 is rejected even if allowZeroElapsedMs: true is set.
        with self.assertRaisesRegex(ValueError, "elapsedMs must be > 0.0"):
            report_junit.validate_latency_baseline_document(opted_in_doc, require_run_provenance=True)

        # Non-boolean allowZeroElapsedMs is rejected.
        bad_opt_in_doc = {
            **base_doc,
            "metrics": {
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                    "elapsedMs": 10.0,
                    "allowZeroElapsedMs": "yes",
                },
            },
        }
        with self.assertRaisesRegex(ValueError, "allowZeroElapsedMs must be a boolean"):
            report_junit.validate_latency_baseline_document(bad_opt_in_doc, require_run_provenance=False)

        with tempfile.TemporaryDirectory() as tmp:
            for label, elapsed_val in (("zero", 0.0), ("negative", -0.5)):
                for extra_flags in ([], ["--require-run-provenance"]):
                    with self.subTest(case=label, elapsed_ms=elapsed_val, extra_flags=extra_flags):
                        doc = {
                            **base_doc,
                            "metrics": {
                                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                                    "elapsedMs": elapsed_val,
                                },
                            },
                        }
                        path = os.path.join(tmp, f"{label}_{len(extra_flags)}.json")
                        with open(path, "w", encoding="utf-8") as f:
                            report_junit.json.dump(doc, f)
                        err = io.StringIO()
                        with contextlib.redirect_stderr(err):
                            rc = report_junit.main(["--validate-latency-baseline", path, *extra_flags])
                        self.assertEqual(rc, 1)
                        self.assertIn("elapsedMs", err.getvalue())

            positive_doc = {
                **base_doc,
                "metrics": {
                    "OpenSimLiveTest.logsInAndStreamsTheRegion::capabilities": {
                        "elapsedMs": 0.05,
                    },
                    "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                        "elapsedMs": 1.0,
                    },
                },
            }
            pos_path = os.path.join(tmp, "positive_sub_ms.json")
            with open(pos_path, "w", encoding="utf-8") as f:
                report_junit.json.dump(positive_doc, f)
            out = io.StringIO()
            err = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = report_junit.main(["--validate-latency-baseline", pos_path, "--require-run-provenance"])
            self.assertEqual(rc, 0, err.getvalue())

    def test_no_poll_event_queue_get_fails_latency_gate_while_unsupported_stays_non_failing(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)

            baseline_path = os.path.join(tmp, "latency_baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                report_junit.json.dump(
                    {
                        "schemaVersion": 1,
                        "defaults": {
                            "softThresholdPct": 50.0,
                            "hardThresholdPct": 150.0,
                            "minDeltaMs": 250.0,
                            "minDeltaRelCap": 0.15,
                        },
                        "metrics": {
                            "OpenSimLiveTest.streamsAndDecodesRegionContent::login": {"elapsedMs": 84.0},
                            "OpenSimLiveTest.streamsAndDecodesRegionContent::event_queue_get": {
                                "elapsedMs": 884.0,
                                "p50Ms": 884.0,
                                "p95Ms": 884.0,
                            },
                        },
                    },
                    f,
                )

            with open(os.path.join(latency_dir, "report.json"), "w", encoding="utf-8") as f:
                report_junit.json.dump(
                    {
                        "suite": "OpenSimLiveTest",
                        "testName": "streamsAndDecodesRegionContent",
                        "status": "PASS",
                        "totalElapsedMs": 1200,
                        "operations": [
                            {"name": "login", "elapsedMs": 82.5, "status": "OK"},
                            {
                                "name": "event_queue_get",
                                "elapsedMs": 0.0,
                                "status": "NO_POLL",
                                "note": "No EventQueueGet poll completed during streamsAndDecodesRegionContent",
                            },
                            {
                                "name": "ais3_cof",
                                "elapsedMs": 0.0,
                                "status": "UNSUPPORTED",
                                "note": "InventoryAPIv3 capability not advertised by simulator",
                            },
                        ],
                    },
                    f,
                )

            reports = report_junit.parse_latency_reports([latency_dir])
            baseline_doc = report_junit.load_latency_baseline(baseline_path)
            rows = report_junit.compare_latency_against_baseline(reports, baseline_doc)
            by_key = {row["key"]: row for row in rows}

            eq_row = by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::event_queue_get"]
            self.assertEqual(eq_row["status"], "MISSING")
            self.assertEqual(eq_row["operationStatus"], "NO_POLL")
            self.assertIsNone(eq_row["currentMs"])
            self.assertEqual(eq_row["baselineMs"], 884.0)
            self.assertEqual(
                by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::ais3_cof"]["status"],
                "UNSUPPORTED",
            )
            self.assertEqual(
                by_key["OpenSimLiveTest.streamsAndDecodesRegionContent::login"]["status"],
                "PASS",
            )

            summary_path = os.path.join(tmp, "summary.md")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                rc = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 1)
            annotations = out.getvalue()
            self.assertIn("Missing Live Latency Telemetry", annotations)
            self.assertIn("NO_POLL", annotations)
            self.assertNotIn("ais3_cof", annotations)
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("`MISSING (NO_POLL)`", summary)
            self.assertIn("`UNSUPPORTED`", summary)

            # Without NO_POLL (valid event_queue_get + UNSUPPORTED ais3_cof), gate passes.
            with open(os.path.join(latency_dir, "report.json"), "w", encoding="utf-8") as f:
                report_junit.json.dump(
                    {
                        "suite": "OpenSimLiveTest",
                        "testName": "streamsAndDecodesRegionContent",
                        "status": "PASS",
                        "totalElapsedMs": 1200,
                        "operations": [
                            {"name": "login", "elapsedMs": 82.5, "status": "OK"},
                            {
                                "name": "event_queue_get",
                                "elapsedMs": 860.0,
                                "p50Ms": 860.0,
                                "p95Ms": 860.0,
                                "status": "OK",
                            },
                            {
                                "name": "ais3_cof",
                                "elapsedMs": 0.0,
                                "status": "UNSUPPORTED",
                            },
                        ],
                    },
                    f,
                )
            out_ok = io.StringIO()
            with contextlib.redirect_stdout(out_ok):
                rc_ok = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", os.path.join(tmp, "summary_ok.md"),
                ])
            self.assertEqual(rc_ok, 0, out_ok.getvalue())

    def test_write_latency_baseline_aggregates_multi_sample_nested_directories_by_median(self):
        with tempfile.TemporaryDirectory() as tmp:
            samples_root = os.path.join(tmp, "opensim-live-latency-samples")
            for idx, (login_ms, handshake_ms) in enumerate(((100.0, 4.5), (140.0, 2.0), (110.0, 3.2)), start=1):
                sample_dir = os.path.join(samples_root, f"sample-{idx}")
                os.makedirs(sample_dir)
                with open(os.path.join(sample_dir, "OpenSimLiveTest-logsIn.json"), "w", encoding="utf-8") as f:
                    report_junit.json.dump(
                        {
                            "suite": "OpenSimLiveTest",
                            "testName": "logsInAndStreamsTheRegion",
                            "status": "PASS",
                            "totalElapsedMs": 500,
                            "operations": [
                                {"name": "login", "elapsedMs": login_ms},
                                {"name": "region_handshake", "elapsedMs": handshake_ms},
                                {"name": "event_queue_get", "elapsedMs": 0.0, "status": "UNSUPPORTED"},
                            ],
                        },
                        f,
                    )

            candidate_path = os.path.join(tmp, "candidate.json")
            rc = report_junit.main([
                "--latency-dir", samples_root,
                "--require-latency-samples", "3",
                "--write-latency-baseline", candidate_path,
                "--commit-sha", "d" * 40,
                "--commit-branch", "main",
                "--provenance-workflow", "OpenSim Live Latency Baseline Refresh",
                "--provenance-run-id", "987654321",
                "--summary-file", os.path.join(tmp, "summary.md"),
            ])
            self.assertEqual(rc, 0)
            invalid_sample = os.path.join(samples_root, "sample-2", "OpenSimLiveTest-logsIn.json")
            with open(invalid_sample, encoding="utf-8") as f:
                raw = report_junit.json.load(f)
            raw["operations"][-1]["status"] = "NO_POLL"
            with open(invalid_sample, "w", encoding="utf-8") as f:
                report_junit.json.dump(raw, f)
            with self.assertRaisesRegex(ValueError, "NO_POLL"):
                report_junit.validate_latency_sample_set([samples_root], 3, None)
            doc = report_junit.load_latency_baseline(candidate_path, require_run_provenance=True)
            assert doc is not None
            self.assertEqual(
                doc["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::login"]["elapsedMs"],
                110.0,
            )
            self.assertEqual(
                doc["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"]["elapsedMs"],
                3.2,
            )
            self.assertNotIn(
                "OpenSimLiveTest.logsInAndStreamsTheRegion::event_queue_get",
                doc["metrics"],
            )

    def test_missing_junit_xml_on_failure_emits_error_annotation_with_log_tail(self):
        with tempfile.TemporaryDirectory() as tmp:
            empty_results = os.path.join(tmp, "empty-results")
            os.makedirs(empty_results, exist_ok=True)
            log_path = os.path.join(tmp, "thermal-stability-gradle.log")
            with open(log_path, "w", encoding="utf-8") as f:
                f.write("Starting Gradle daemon...\nFAILURE: Build failed with an exception.\nEmulator crashed with exit code 1\n")
            summary_path = os.path.join(tmp, "summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_junit.main([
                    "--title", "Thermal Stability Baseline Refresh Instrumentation Tests",
                    "--results-dir", empty_results,
                    "--step-outcome", "failure",
                    "--log-file", log_path,
                    "--log-title", "Thermal Stability Gradle Console Log (tail)",
                    "--log-on-failure-only",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            stdout_text = stdout_buf.getvalue()
            self.assertIn("::error title=Thermal Stability Baseline Refresh Instrumentation Tests::", stdout_text)
            self.assertIn("No JUnit XML reports found after step outcome 'failure'", stdout_text)
            self.assertIn("Emulator crashed with exit code 1", stdout_text)
            with open(summary_path, encoding="utf-8") as f:
                summary_text = f.read()
            self.assertIn("### Thermal Stability Gradle Console Log (tail)", summary_text)
            self.assertIn("Emulator crashed with exit code 1", summary_text)

    def test_missing_junit_xml_with_slices_dir_emits_per_slice_error_and_logcat_annotation(self):
        with tempfile.TemporaryDirectory() as tmp:
            empty_results = os.path.join(tmp, "empty-results")
            os.makedirs(empty_results, exist_ok=True)
            log_path = os.path.join(tmp, "thermal-stability-gradle.log")
            with open(log_path, "w", encoding="utf-8") as f:
                f.write("===== [thermal-stability] Finished slice: gles (rc=0) =====\n")

            slices_dir = os.path.join(tmp, "thermal-stability-slices")
            # Passing slice should be excluded from failing slice diagnostics.
            unit_dir = os.path.join(slices_dir, "unit")
            os.makedirs(os.path.join(unit_dir, "diagnostics"), exist_ok=True)
            with open(os.path.join(unit_dir, "slice-result.json"), "w", encoding="utf-8") as f:
                json.dump({"slice": "unit", "exitCode": 0}, f)
            with open(os.path.join(unit_dir, "gradle.log"), "w", encoding="utf-8") as f:
                f.write("BUILD SUCCESSFUL in 12s\n")

            # Failing filament slice with Gradle * What went wrong and crash/events logcat.
            filament_dir = os.path.join(slices_dir, "filament")
            os.makedirs(os.path.join(filament_dir, "diagnostics"), exist_ok=True)
            with open(os.path.join(filament_dir, "slice-result.json"), "w", encoding="utf-8") as f:
                json.dump({"slice": "filament", "exitCode": 137}, f)
            with open(os.path.join(filament_dir, "gradle.log"), "w", encoding="utf-8") as f:
                f.write(
                    "Starting managed device...\n"
                    "* What went wrong:\n"
                    "Execution failed for task ':app:pixel6Api34AtdDebugAndroidTest'.\n"
                    "> Instrumentation run failed due to 'Process crashed.'\n"
                    "* Try:\n"
                    "> Run with --info\n"
                )
            with open(os.path.join(filament_dir, "diagnostics", "logcat-crash.txt"), "w", encoding="utf-8") as f:
                f.write("12-30 05:40:21.500 1234 1234 F DEBUG : signal 6 (SIGABRT) in libfilament-jni.so\n")
            with open(os.path.join(filament_dir, "diagnostics", "logcat-events.txt"), "w", encoding="utf-8") as f:
                f.write("12-30 05:40:21.460 600 700 I am_proc_died: [0,1234,app.linkpoint.viewer,0,1]\n")

            # Failing gles slice without slice-result.json (falls back to Finished slice line in gradle.log).
            gles_dir = os.path.join(slices_dir, "gles")
            os.makedirs(os.path.join(gles_dir, "diagnostics"), exist_ok=True)
            with open(os.path.join(gles_dir, "gradle.log"), "w", encoding="utf-8") as f:
                f.write(
                    "FAILURE: Build failed with an exception.\n"
                    "===== [thermal-stability] Finished slice: gles (rc=2) =====\n"
                )

            summary_path = os.path.join(tmp, "summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_junit.main([
                    "--title", "Thermal Stability Baseline Refresh Instrumentation Tests",
                    "--results-dir", empty_results,
                    "--step-outcome", "failure",
                    "--log-file", log_path,
                    "--log-title", "Thermal Stability Gradle Console Log (tail)",
                    "--log-on-failure-only",
                    "--slices-dir", slices_dir,
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)
            stdout_text = stdout_buf.getvalue()
            self.assertIn("::error title=Thermal Stability Baseline Refresh Instrumentation Tests::", stdout_text)
            self.assertIn("filament (rc=137)", stdout_text)
            self.assertIn("Execution failed for task ':app:pixel6Api34AtdDebugAndroidTest'.", stdout_text)
            self.assertIn("Process crashed.", stdout_text)
            self.assertIn("SIGABRT", stdout_text)
            self.assertIn("am_proc_died", stdout_text)
            self.assertIn("gles (rc=2)", stdout_text)
            self.assertIn("FAILURE: Build failed with an exception.", stdout_text)
            self.assertNotIn("unit (rc=0)", stdout_text)

            with open(summary_path, encoding="utf-8") as f:
                summary_text = f.read()
            self.assertIn("### Failing Slice Diagnostics", summary_text)
            self.assertIn("| `filament` | `137` |", summary_text)
            self.assertIn("| `gles` | `2` |", summary_text)

    def test_fail_rows_emit_warning_without_fail_flag_and_error_with_fail_flag(self):
        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)

            with open(os.path.join(latency_dir, "OpenSimLiveTest-streams.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "streamsAndDecodesRegionContent",\n'
                    '  "packetLossRatio": 0.02,\n'
                    '  "operations": [\n'
                    '    {"name": "capabilities", "elapsedMs": 13.0}\n'
                    '  ]\n'
                    '}\n'
                )

            baseline_path = os.path.join(tmp, "latency_baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {\n'
                    '    "softThresholdPct": 50.0,\n'
                    '    "hardThresholdPct": 150.0,\n'
                    '    "minDeltaMs": 200.0,\n'
                    '    "packetLossWarnDelta": 0.005,\n'
                    '    "packetLossFailDelta": 0.01\n'
                    '  },\n'
                    '  "telemetry": {\n'
                    '    "OpenSimLiveTest.streamsAndDecodesRegionContent": {"packetLossRatio": 0.0}\n'
                    '  },\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities": {"elapsedMs": 0.0, "allowZeroElapsedMs": true}\n'
                    '  }\n'
                    '}\n'
                )

            summary_warn_path = os.path.join(tmp, "summary_warn.md")
            out_warn = io.StringIO()
            with contextlib.redirect_stdout(out_warn):
                rc_warn = report_junit.main([
                    "--title", "Nightly OpenSim Live Latency Baseline Candidate",
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--summary-file", summary_warn_path,
                ])
            self.assertEqual(rc_warn, 0)
            warn_text = out_warn.getvalue()
            self.assertIn(
                "::warning title=Live Latency Regression%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3Acapabilities::",
                warn_text,
            )
            self.assertIn(
                "::warning title=Live Latency Regression%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3ApacketLossRatio::",
                warn_text,
            )
            self.assertNotIn("::error ", warn_text)

            summary_err_path = os.path.join(tmp, "summary_err.md")
            out_err = io.StringIO()
            with contextlib.redirect_stdout(out_err):
                rc_err = report_junit.main([
                    "--title", "OpenSim Live Protocol Tests",
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--summary-file", summary_err_path,
                ])
            self.assertEqual(rc_err, 1)
            err_text = out_err.getvalue()
            self.assertIn(
                "::error title=Live Latency Regression%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3Acapabilities::",
                err_text,
            )
            self.assertIn(
                "::error title=Live Latency Regression%3A OpenSimLiveTest.streamsAndDecodesRegionContent%3A%3ApacketLossRatio::",
                err_text,
            )

    def test_opensim_refresh_workflow_uploads_artifacts_unless_cancelled(self):
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(
            repo_root, ".github", "workflows", "opensim-live-latency-baseline-refresh.yml"
        )
        with open(workflow_path, encoding="utf-8") as f:
            wf_text = f.read()
        self.assertIn("if: ${{ !cancelled() }}", wf_text)
        self.assertIn("if-no-files-found: ignore", wf_text)
        self.assertNotIn("if: ${{ success() }}", wf_text)
        self.assertNotIn("if-no-files-found: error", wf_text)

    def test_aggregate_junit_class_timings_merges_nested_classes_and_prunes_stale(self):
        import json

        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "test-results")
            os.makedirs(results_dir, exist_ok=True)
            with open(os.path.join(results_dir, "TEST-a.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.viewer.ui.AlphaTest" tests="3" time="2.5">\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.AlphaTest" name="t1" time="1.250"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.AlphaTest$Nested" name="t2" time="0.750"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.StaleTest" name="t3" time="0.500"/>\n'
                    '</testsuite>\n'
                )
            with open(os.path.join(results_dir, "TEST-b.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.viewer.BetaTest" tests="1" time="0.420">\n'
                    '  <testcase classname="app.linkpoint.viewer.BetaTest" name="noTimeAttr"/>\n'
                    '</testsuite>\n'
                )

            timings = report_junit.aggregate_junit_class_timings([results_dir])
            self.assertEqual(
                timings,
                {
                    "app/linkpoint/viewer/BetaTest": 0.42,
                    "app/linkpoint/viewer/ui/AlphaTest": 2.0,
                    "app/linkpoint/viewer/ui/StaleTest": 0.5,
                },
            )

            test_src = os.path.join(tmp, "src-test")
            os.makedirs(os.path.join(test_src, "app", "linkpoint", "viewer", "ui"), exist_ok=True)
            with open(os.path.join(test_src, "app", "linkpoint", "viewer", "ui", "AlphaTest.kt"), "w", encoding="utf-8") as fh:
                fh.write("class AlphaTest\n")
            with open(os.path.join(test_src, "app", "linkpoint", "viewer", "BetaTest.kt"), "w", encoding="utf-8") as fh:
                fh.write("class BetaTest\n")

            out_path = os.path.join(tmp, "app_test_shard_timings.json")
            stdout_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf):
                rc = report_junit.main([
                    "--results-dir", results_dir,
                    "--write-shard-timings", out_path,
                    "--test-src-dir", test_src,
                ])
            self.assertEqual(rc, 0)
            with open(out_path, encoding="utf-8") as fh:
                manifest = json.load(fh)
            self.assertEqual(manifest["schemaVersion"], 1)
            self.assertEqual(manifest["classCount"], 2)
            self.assertAlmostEqual(manifest["totalSeconds"], 2.42, places=3)
            self.assertEqual(
                manifest["classTimingsSeconds"],
                {
                    "app/linkpoint/viewer/BetaTest": 0.42,
                    "app/linkpoint/viewer/ui/AlphaTest": 2.0,
                },
            )

    def test_write_shard_timings_excludes_roborazzi_classes_from_xml_and_merged_manifest(self):
        import json

        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "test-results")
            os.makedirs(results_dir, exist_ok=True)
            with open(os.path.join(results_dir, "TEST-all.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="suite" tests="4" time="20.0">\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.AlphaTest" name="t1" time="1.500"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.HudVisualSnapshotTest" name="t2" time="8.000"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.HudVisualSnapshotTest$Nested" name="t3" time="2.000"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.ui.CatalogVisualSnapshotCompletenessTest" name="t4" time="8.500"/>\n'
                    '</testsuite>\n'
                )

            test_src = os.path.join(tmp, "src-test")
            ui_dir = os.path.join(test_src, "app", "linkpoint", "viewer", "ui")
            os.makedirs(ui_dir, exist_ok=True)
            for name in (
                "AlphaTest.kt",
                "ExistingRobolectricTest.kt",
                "HudVisualSnapshotTest.kt",
                "CatalogVisualSnapshotCompletenessTest.kt",
            ):
                with open(os.path.join(ui_dir, name), "w", encoding="utf-8") as fh:
                    fh.write(f"class {name[:-3]}\n")

            out_path = os.path.join(tmp, "app_test_shard_timings.json")
            with open(out_path, "w", encoding="utf-8") as fh:
                json.dump(
                    {
                        "schemaVersion": 1,
                        "source": "old",
                        "classCount": 3,
                        "totalSeconds": 15.0,
                        "classTimingsSeconds": {
                            "app/linkpoint/viewer/ui/ExistingRobolectricTest": 3.25,
                            "app/linkpoint/viewer/ui/DeletedTest": 4.0,
                            "app/linkpoint/viewer/ui/LegacyVisualSnapshotTest": 7.75,
                        },
                    },
                    fh,
                )

            stdout_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf):
                rc = report_junit.main([
                    "--results-dir", results_dir,
                    "--write-shard-timings", out_path,
                    "--test-src-dir", test_src,
                    "--merge-existing-shard-timings",
                ])
            self.assertEqual(rc, 0)
            with open(out_path, encoding="utf-8") as fh:
                manifest = json.load(fh)
            self.assertEqual(manifest["schemaVersion"], 1)
            self.assertEqual(manifest["classCount"], 2)
            self.assertAlmostEqual(manifest["totalSeconds"], 4.75, places=3)
            self.assertEqual(
                manifest["classTimingsSeconds"],
                {
                    "app/linkpoint/viewer/ui/AlphaTest": 1.5,
                    "app/linkpoint/viewer/ui/ExistingRobolectricTest": 3.25,
                },
            )

    def test_write_shard_timings_merges_per_shard_manifests_with_provenance(self):
        import json

        with tempfile.TemporaryDirectory() as tmp:
            shards_dir = os.path.join(tmp, "shards")
            os.makedirs(shards_dir, exist_ok=True)
            test_src = os.path.join(tmp, "src")
            pkg_dir = os.path.join(test_src, "app", "linkpoint", "viewer")
            os.makedirs(pkg_dir, exist_ok=True)
            for name in ("AlphaTest.kt", "BetaRobolectricTest.kt", "PhoneVisualSnapshotTest.kt"):
                with open(os.path.join(pkg_dir, name), "w", encoding="utf-8") as fh:
                    fh.write(f"class {name[:-3]}\n")

            shard0 = os.path.join(shards_dir, "app-test-shard-timings-shard-0.json")
            shard1 = os.path.join(shards_dir, "app-test-shard-timings-shard-1.json")
            with open(shard0, "w", encoding="utf-8") as fh:
                json.dump(
                    {
                        "schemaVersion": 1,
                        "source": "shard-0",
                        "classCount": 2,
                        "totalSeconds": 10.123,
                        "classTimingsSeconds": {
                            "app/linkpoint/viewer/AlphaTest": 1.123,
                            "app/linkpoint/viewer/DeletedTest": 9.0,
                        },
                    },
                    fh,
                )
            with open(shard1, "w", encoding="utf-8") as fh:
                json.dump(
                    {
                        "schemaVersion": 1,
                        "source": "shard-1",
                        "classCount": 2,
                        "totalSeconds": 14.567,
                        "classTimingsSeconds": {
                            "app/linkpoint/viewer/BetaRobolectricTest": 4.567,
                            "app/linkpoint/viewer/PhoneVisualSnapshotTest": 10.0,
                        },
                    },
                    fh,
                )

            out_path = os.path.join(tmp, "merged_app_test_shard_timings.json")
            stdout_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf):
                rc = report_junit.main([
                    "--shard-timings-input", shards_dir,
                    "--write-shard-timings", out_path,
                    "--test-src-dir", test_src,
                    "--commit-sha", "b" * 40,
                    "--provenance-workflow", "CI",
                    "--provenance-run-id", "52564711599",
                    "--shard-count", "4",
                ])
            self.assertEqual(rc, 0)
            with open(out_path, encoding="utf-8") as fh:
                manifest = json.load(fh)
            self.assertEqual(
                manifest["provenance"],
                {
                    "workflow": "CI",
                    "runId": "52564711599",
                    "commitSha": "b" * 40,
                    "shardCount": 4,
                },
            )
            self.assertEqual(
                manifest["classTimingsSeconds"],
                {
                    "app/linkpoint/viewer/AlphaTest": 1.123,
                    "app/linkpoint/viewer/BetaRobolectricTest": 4.567,
                },
            )

    def test_aggregate_junit_class_timings_passing_only_excludes_failing_and_errored_classes(self):
        import json

        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "test-results")
            os.makedirs(results_dir, exist_ok=True)
            with open(os.path.join(results_dir, "TEST-mixed.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="mixed" tests="7" failures="2" errors="1" skipped="1" time="12.0">\n'
                    '  <testcase classname="app.linkpoint.viewer.PassOnlyTest" name="t1" time="1.234"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.PassOnlyTest" name="t2" time="0.500"><skipped/></testcase>\n'
                    '  <testcase classname="app.linkpoint.viewer.FailClassTest" name="ok" time="0.800"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.FailClassTest" name="boom" time="0.400"><failure message="bad"/></testcase>\n'
                    '  <testcase classname="app.linkpoint.viewer.NestedFailTest" name="outerOk" time="1.100"/>\n'
                    '  <testcase classname="app.linkpoint.viewer.NestedFailTest$Inner" name="innerFail" time="0.250"><failure message="nested"/></testcase>\n'
                    '  <testcase classname="app.linkpoint.viewer.ErrorClassTest" name="err" time="0.900"><error message="npe"/></testcase>\n'
                    '</testsuite>\n'
                )
            with open(os.path.join(results_dir, "TEST-suite-error.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.viewer.SuiteLevelErrorTest" tests="0" failures="0" errors="1" time="2.000"/>\n'
                )

            all_timings = report_junit.aggregate_junit_class_timings([results_dir])
            self.assertEqual(
                all_timings,
                {
                    "app/linkpoint/viewer/ErrorClassTest": 0.9,
                    "app/linkpoint/viewer/FailClassTest": 1.2,
                    "app/linkpoint/viewer/NestedFailTest": 1.35,
                    "app/linkpoint/viewer/PassOnlyTest": 1.734,
                    "app/linkpoint/viewer/SuiteLevelErrorTest": 2.0,
                },
            )

            passing_timings = report_junit.aggregate_junit_class_timings(
                [results_dir],
                passing_only=True,
            )
            self.assertEqual(
                passing_timings,
                {
                    "app/linkpoint/viewer/PassOnlyTest": 1.734,
                },
            )

            out_path = os.path.join(tmp, "passing_only_timings.json")
            stdout_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf):
                rc = report_junit.main([
                    "--results-dir", results_dir,
                    "--write-shard-timings", out_path,
                    "--passing-classes-only",
                ])
            self.assertEqual(rc, 0)
            with open(out_path, encoding="utf-8") as fh:
                manifest = json.load(fh)
            self.assertEqual(manifest["classCount"], 1)
            self.assertAlmostEqual(manifest["totalSeconds"], 1.734, places=3)
            self.assertEqual(
                manifest["classTimingsSeconds"],
                {"app/linkpoint/viewer/PassOnlyTest": 1.734},
            )

    def test_app_test_shard_timings_refresh_workflow_contract(self):
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(
            repo_root, ".github", "workflows", "app-test-shard-timings-refresh.yml"
        )
        with open(workflow_path, encoding="utf-8") as fh:
            wf_text = fh.read()
        self.assertIn("schedule:", wf_text)
        self.assertIn("cron: '30 5 * * 0'", wf_text)
        self.assertIn("workflow_dispatch:", wf_text)
        self.assertIn("contents: read", wf_text)
        self.assertIn("shard_index: [0, 1, 2, 3]", wf_text)
        self.assertIn("-Plinkpoint.excludeRoborazzi=true", wf_text)
        self.assertIn("-Plinkpoint.testShardCount=4", wf_text)
        self.assertIn("--write-shard-timings", wf_text)
        self.assertIn("--passing-classes-only", wf_text)
        self.assertIn("--test-src-dir app/src/test/kotlin", wf_text)
        self.assertIn("--provenance-workflow", wf_text)
        self.assertIn("--provenance-run-id", wf_text)
        self.assertIn("--require-provenance", wf_text)
        self.assertNotIn("--merge-existing-shard-timings", wf_text)
        self.assertIn("app-test-shard-timings-candidate-${{ github.run_attempt }}", wf_text)

    def test_validate_latency_baseline_rejects_hardcoded_2500ms_login_placeholder_clusters_under_provenance(self):
        base_doc = {
            "schemaVersion": 1,
            "commit": {
                "sha": "c" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "51908173722",
                "instrumentationSha256": "a" * 64,
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
            },
        }
        placeholder_cluster_doc = {
            **base_doc,
            "metrics": {
                "OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::login": {"elapsedMs": 2500.0},
                "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin": {"elapsedMs": 2500.0},
                "OpenSimLiveSocialTest.instantMessagesTravelBothWays::social_pair_login": {"elapsedMs": 2500.0},
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {"elapsedMs": 12.0},
            },
        }

        # Without strict provenance, legacy committed placeholders remain permitted.
        report_junit.validate_latency_baseline_document(
            placeholder_cluster_doc,
            require_run_provenance=False,
        )

        # With strict provenance, repeated hardcoded 2500.0 ms login placeholders fail closed.
        with self.assertRaisesRegex(ValueError, "2500\\.0 ms placeholder cluster"):
            report_junit.validate_latency_baseline_document(
                placeholder_cluster_doc,
                require_run_provenance=True,
            )

        # A single 2500.0 ms login metric, non-login 2500.0 ms metrics, or distinct measured login
        # timings remain allowed under strict provenance.
        allowed_cases = (
            (
                "single_login_2500",
                {
                    "OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::login": {"elapsedMs": 2500.0},
                    "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin": {"elapsedMs": 92.5},
                    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::social_pair_login": {"elapsedMs": 118.4},
                },
            ),
            (
                "non_login_2500_cluster",
                {
                    "OpenSimLiveSessionTest.teleportHome::inter_region_teleport": {"elapsedMs": 2500.0},
                    "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::inter_region_teleport_out": {
                        "elapsedMs": 2500.0
                    },
                    "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::inter_region_teleport_back": {
                        "elapsedMs": 2500.0
                    },
                    "OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::login": {"elapsedMs": 81.2},
                },
            ),
            (
                "distinct_measured_logins",
                {
                    "OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::login": {"elapsedMs": 78.4},
                    "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin": {"elapsedMs": 84.1},
                    "OpenSimLiveSocialTest.instantMessagesTravelBothWays::social_pair_login": {"elapsedMs": 126.7},
                },
            ),
        )
        for label, metrics in allowed_cases:
            with self.subTest(case=label):
                report_junit.validate_latency_baseline_document(
                    {**base_doc, "metrics": metrics},
                    require_run_provenance=True,
                )

    def test_validate_latency_baseline_rejects_sub_millisecond_region_handshake_with_provenance(self):
        base_doc = {
            "schemaVersion": 1,
            "commit": {
                "sha": "e" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "52238761901",
                "instrumentationSha256": "e" * 64,
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            },
        }
        for op_key in (
            "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake",
            "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin_region_handshake",
        ):
            sub_ms_doc = {
                **base_doc,
                "metrics": {
                    op_key: {"elapsedMs": 0.46},
                },
            }
            # Without strict provenance, legacy fixtures remain permitted.
            report_junit.validate_latency_baseline_document(
                sub_ms_doc,
                require_run_provenance=False,
            )
            # With strict provenance, sub-millisecond handshake entries fail closed.
            with self.assertRaisesRegex(ValueError, "sub-millisecond"):
                report_junit.validate_latency_baseline_document(
                    sub_ms_doc,
                    require_run_provenance=True,
                )

        # Calibrated >= 1.0 ms handshake entries pass strict provenance validation.
        valid_doc = {
            **base_doc,
            "metrics": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake": {"elapsedMs": 41.2},
                "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin_region_handshake": {"elapsedMs": 71.9},
            },
        }
        report_junit.validate_latency_baseline_document(
            valid_doc,
            require_run_provenance=True,
        )

    def test_configurable_min_abs_noise_floor_ms_resolution_comparison_and_workflow_alignment(self):
        # Configurable min_abs_floor raises the floor for small baselines while preserving minDeltaRelCap
        # for larger baselines and tighter explicit metric overrides.
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=25.0
            ),
            25.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                500.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=25.0
            ),
            75.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                4.0, metric_override=8.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=25.0
            ),
            8.0,
        )

        # Validator rejects oversized defaults.minAbsNoiseFloorMs (> MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS).
        with self.assertRaisesRegex(ValueError, "MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS"):
            report_junit.validate_latency_baseline_document(
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 50.0,
                        "hardThresholdPct": 150.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": report_junit.MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS + 10.0,
                    },
                    "metrics": {
                        "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities": {"elapsedMs": 4.0},
                    },
                }
            )

        # Validator also rejects an oversized per-metric minAbsNoiseFloorMs without opt-in.
        with self.assertRaisesRegex(ValueError, "blinding effective noise floor"):
            report_junit.validate_latency_baseline_document(
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 50.0,
                        "hardThresholdPct": 150.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": 25.0,
                    },
                    "metrics": {
                        "OpenSimLiveTest.streamsAndDecodesRegionContent::prim_geometry": {
                            "elapsedMs": 17.8,
                            "minAbsNoiseFloorMs": report_junit.MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS + 25.0,
                        },
                    },
                }
            )

        # Bounded minAbsNoiseFloorMs (<= MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS) passes validation
        # cleanly on fast sub-10ms metrics without requiring allowUncappedNoiseFloor: true.
        baseline_doc = report_junit.validate_latency_baseline_document(
            {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 50.0,
                    "hardThresholdPct": 150.0,
                    "minDeltaMs": 250.0,
                    "minDeltaRelCap": 0.15,
                    "minAbsNoiseFloorMs": 25.0,
                },
                "metrics": {
                    "OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities": {"elapsedMs": 4.0},
                    "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake": {"elapsedMs": 100.0},
                    "OpenSimLiveSessionTest.teleportHome::inter_region_teleport": {"elapsedMs": 3100.8},
                },
            }
        )

        # Normal capabilities jitter (20 ms vs 4 ms, 25 ms floor) and handshake (120 ms vs 100 ms,
        # 25 ms floor) PASS.
        passing_reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [{"name": "capabilities", "elapsedMs": 20.0}],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "canLogOutAndInAgain",
                "operations": [{"name": "region_handshake", "elapsedMs": 120.0}],
            },
        ]
        pass_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(passing_reports, baseline_doc)
        }
        self.assertEqual(pass_rows["OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities"]["status"], "PASS")
        self.assertAlmostEqual(pass_rows["OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities"]["minDeltaMs"], 25.0)
        self.assertEqual(pass_rows["OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake"]["status"], "PASS")
        self.assertAlmostEqual(pass_rows["OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake"]["minDeltaMs"], 25.0)

        # Real regressions exceeding both floor and 150% hard threshold still FAIL cleanly.
        failing_reports = [
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [{"name": "capabilities", "elapsedMs": 35.0}],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "canLogOutAndInAgain",
                "operations": [{"name": "region_handshake", "elapsedMs": 260.0}],
            },
        ]
        fail_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(failing_reports, baseline_doc)
        }
        self.assertEqual(fail_rows["OpenSimLiveTest.streamsAndDecodesRegionContent::capabilities"]["status"], "FAIL")
        self.assertEqual(fail_rows["OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake"]["status"], "FAIL")

        # build_latency_baseline_document records minAbsNoiseFloorMs when provided (non-blinding metrics).
        built = report_junit.build_latency_baseline_document(
            [
                {
                    "suite": "OpenSimLiveSessionTest",
                    "testName": "canLogOutAndInAgain",
                    "operations": [{"name": "region_handshake", "elapsedMs": 120.0}],
                }
            ],
            min_abs_noise_floor_ms=25.0,
        )
        self.assertAlmostEqual(built["defaults"]["minAbsNoiseFloorMs"], 25.0)

        # Negative minAbsNoiseFloorMs is rejected.
        with self.assertRaisesRegex(ValueError, "minAbsNoiseFloorMs"):
            report_junit.validate_latency_baseline_document(
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 50.0,
                        "hardThresholdPct": 150.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": -5.0,
                    },
                    "metrics": {"Suite.test::op": {"elapsedMs": 10.0}},
                }
            )

        # Workflow alignment accepts aligned min_abs_noise_floor_ms defaults and rejects drifted values.
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(
            repo_root, ".github", "workflows", "opensim-live-latency-baseline-refresh.yml"
        )
        aligned_doc = {
            **baseline_doc,
            "defaults": {
                **baseline_doc["defaults"],
                "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            },
        }
        report_junit.validate_latency_baseline_workflow_alignment(aligned_doc, workflow_path)
        drifted_doc = {
            **baseline_doc,
            "defaults": {**baseline_doc["defaults"], "minAbsNoiseFloorMs": 40.0},
        }
        with self.assertRaisesRegex(ValueError, "minAbsNoiseFloorMs"):
            report_junit.validate_latency_baseline_workflow_alignment(drifted_doc, workflow_path)

    def test_committed_baseline_min_abs_noise_floor_aligns_with_code_default(self):
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        committed_path = os.path.join(repo_root, "tools", "ci", "opensim_live_latency_baseline.json")
        workflow_path = os.path.join(
            repo_root, ".github", "workflows", "opensim-live-latency-baseline-refresh.yml"
        )
        baseline_doc = report_junit.load_latency_baseline(committed_path)
        assert baseline_doc is not None
        self.assertAlmostEqual(
            baseline_doc["defaults"]["minAbsNoiseFloorMs"],
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        report_junit.validate_latency_baseline_workflow_alignment(baseline_doc, workflow_path)

        # All committed metrics must stay within MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS and never be
        # soft-blinded by minDeltaRelCap/minDeltaMs overrides or effective_floor.
        defaults = baseline_doc["defaults"]
        self.assertLessEqual(
            defaults["minAbsNoiseFloorMs"],
            report_junit.MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        for key, entry in baseline_doc["metrics"].items():
            elapsed_ms = float(entry["elapsedMs"])
            soft_pct = float(entry.get("softThresholdPct", defaults["softThresholdPct"]))
            soft_delta = elapsed_ms * (soft_pct / 100.0)
            rel_capped_floor = report_junit.resolve_latency_noise_floor(
                elapsed_ms,
                metric_override=entry.get("minDeltaMs"),
                default_min_delta=defaults["minDeltaMs"],
                min_delta_rel_cap=entry.get("minDeltaRelCap", defaults["minDeltaRelCap"]),
                min_abs_floor=0.0,
                allow_uncapped=bool(entry.get("allowUncappedNoiseFloor", False)),
            )
            self.assertLess(
                rel_capped_floor,
                soft_delta,
                f"Metric {key!r} is soft-blinded by relative cap: rel_capped_floor={rel_capped_floor} >= soft_delta={soft_delta}",
            )

        # Under the bounded 25.0ms default floor, sub-50ms metrics (im_send_a_to_b 6.0ms,
        # radar_name_resolve 0.215ms, region_handshake 0.372ms) tolerate sub-25ms runner jitter,
        # while larger metrics (e.g. object_streaming 849.9ms, border_crossing 1915.7ms) remain
        # governed by minDeltaRelCap (0.15) up to defaults.minDeltaMs (250.0ms).
        jitter_reports = [
            {
                "suite": "OpenSimLiveSocialTest",
                "testName": "instantMessagesTravelBothWays",
                "operations": [{"name": "im_send_a_to_b", "elapsedMs": 28.0}],
            },
            {
                "suite": "OpenSimLiveSocialTest",
                "testName": "theOtherAvatarShowsUpOnTheRadarWithItsName",
                "operations": [{"name": "radar_name_resolve", "elapsedMs": 20.0}],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "eventQueueGetDeliversAndRecoversFromTransientError",
                "operations": [{"name": "region_handshake", "elapsedMs": 22.0}],
            },
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [{"name": "object_streaming", "elapsedMs": 950.0}],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "walkingAcrossTheEastBorderEntersTheNeighbour",
                "operations": [{"name": "border_crossing", "elapsedMs": 2100.0}],
            },
        ]
        jitter_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(jitter_reports, baseline_doc)
        }
        im_key = "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b"
        radar_key = "OpenSimLiveSocialTest.theOtherAvatarShowsUpOnTheRadarWithItsName::radar_name_resolve"
        handshake_key = "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::region_handshake"
        stream_key = "OpenSimLiveTest.streamsAndDecodesRegionContent::object_streaming"
        border_key = "OpenSimLiveSessionTest.walkingAcrossTheEastBorderEntersTheNeighbour::border_crossing"
        self.assertEqual(jitter_rows[im_key]["status"], "PASS")
        self.assertAlmostEqual(jitter_rows[im_key]["minDeltaMs"], report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS)
        self.assertEqual(jitter_rows[radar_key]["status"], "PASS")
        self.assertAlmostEqual(jitter_rows[radar_key]["minDeltaMs"], report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS)
        self.assertEqual(jitter_rows[handshake_key]["status"], "PASS")
        self.assertAlmostEqual(jitter_rows[handshake_key]["minDeltaMs"], report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS)
        self.assertEqual(jitter_rows[stream_key]["status"], "PASS")
        self.assertAlmostEqual(
            jitter_rows[stream_key]["minDeltaMs"],
            baseline_doc["metrics"][stream_key]["elapsedMs"] * defaults["minDeltaRelCap"],
        )
        self.assertEqual(jitter_rows[border_key]["status"], "PASS")
        self.assertAlmostEqual(jitter_rows[border_key]["minDeltaMs"], 250.0)

        # Real regressions exceeding both the bounded 25.0ms floor and 150% hard threshold still FAIL.
        fail_reports = [
            {
                "suite": "OpenSimLiveSocialTest",
                "testName": "instantMessagesTravelBothWays",
                "operations": [{"name": "im_send_a_to_b", "elapsedMs": 40.0}],
            },
            {
                "suite": "OpenSimLiveSocialTest",
                "testName": "theOtherAvatarShowsUpOnTheRadarWithItsName",
                "operations": [{"name": "radar_name_resolve", "elapsedMs": 30.0}],
            },
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [{"name": "object_streaming", "elapsedMs": 2200.0}],
            },
        ]
        fail_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(fail_reports, baseline_doc)
        }
        self.assertEqual(fail_rows[im_key]["status"], "FAIL")
        self.assertEqual(fail_rows[radar_key]["status"], "FAIL")
        self.assertEqual(fail_rows[stream_key]["status"], "FAIL")

    def test_tiered_noise_floor_catches_run_53099400356_regressions_and_rejects_blinding_configs(self):
        # 1. Verify tiered bucket cap transitions across <50ms, 50..100ms, >=100ms, and >333ms.
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(49.9, min_abs_floor=50.0),
            25.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(50.0, min_abs_floor=50.0),
            40.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(99.9, min_abs_floor=50.0),
            40.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(100.0, min_abs_floor=50.0),
            50.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(400.0, min_abs_floor=50.0),
            60.0,
        )

        # 2. Replay the five regressions from GitHub Actions run 53099400356 (job 164428729478)
        # that were silently masked to PASS under the flat 150ms floor.
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        committed_path = os.path.join(repo_root, "tools", "ci", "opensim_live_latency_baseline.json")
        baseline_doc = report_junit.load_latency_baseline(committed_path)
        assert baseline_doc is not None

        replay_reports = [
            {
                "suite": "OpenSimLiveSocialTest",
                "testName": "instantMessagesTravelBothWays",
                "operations": [{"name": "im_send_a_to_b", "elapsedMs": 104.3}],
            },
            {
                "suite": "OpenSimLiveTest",
                "testName": "streamsAndDecodesRegionContent",
                "operations": [
                    {"name": "get_texture", "elapsedMs": 124.1, "p50Ms": 82.0, "p95Ms": 83.0},
                ],
            },
            {
                "suite": "OpenSimLiveSocialTest",
                "testName": "anotherResidentsProfileIsAnswered",
                "operations": [{"name": "social_pair_login", "elapsedMs": 187.7}],
            },
        ]
        replay_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(replay_reports, baseline_doc)
        }
        self.assertEqual(
            replay_rows["OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b"]["status"],
            "FAIL",
        )
        self.assertEqual(
            replay_rows["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p95Ms"]["status"],
            "FAIL",
        )
        self.assertEqual(
            replay_rows["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture::p50Ms"]["status"],
            "FAIL",
        )
        self.assertEqual(
            replay_rows["OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture"]["status"],
            "WARN",
        )
        self.assertEqual(
            replay_rows["OpenSimLiveSocialTest.anotherResidentsProfileIsAnswered::social_pair_login"]["status"],
            "WARN",
        )

        # 3. Effective-floor anti-blinding validation:
        # Rejects >= 100ms metric whose effective_floor >= soft_abs (e.g. 100ms * 50% = 50ms <= 50ms floor).
        with self.assertRaisesRegex(ValueError, "blinding effective noise floor.*soft threshold delta"):
            report_junit.validate_latency_baseline_document(
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 50.0,
                        "hardThresholdPct": 150.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": 50.0,
                    },
                    "metrics": {
                        "OpenSimLiveSocialTest.anotherResidentsProfileIsAnswered::social_pair_login": {
                            "elapsedMs": 100.0,
                        },
                    },
                }
            )

        # Rejects >= 50ms metric whose effective_floor >= hard_abs (e.g. 50ms * 60% = 30ms <= 35ms floor).
        with self.assertRaisesRegex(ValueError, "blinding effective noise floor.*hard threshold delta"):
            report_junit.validate_latency_baseline_document(
                {
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 30.0,
                        "hardThresholdPct": 60.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": 35.0,
                    },
                    "metrics": {
                        "OpenSimLiveTest.streamsAndDecodesRegionContent::get_texture": {
                            "elapsedMs": 50.0,
                        },
                    },
                }
            )

        # Opt-in allowUncappedNoiseFloor: true permits per-metric higher floor without inflating global default.
        report_junit.validate_latency_baseline_document(
            {
                "schemaVersion": 1,
                "defaults": {
                    "softThresholdPct": 50.0,
                    "hardThresholdPct": 150.0,
                    "minDeltaMs": 250.0,
                    "minDeltaRelCap": 0.15,
                    "minAbsNoiseFloorMs": 25.0,
                },
                "metrics": {
                    "OpenSimLiveSocialTest.anotherResidentsProfileIsAnswered::social_pair_login": {
                        "elapsedMs": 100.0,
                        "minAbsNoiseFloorMs": 60.0,
                        "allowUncappedNoiseFloor": True,
                    },
                },
            }
        )

    def test_emit_latency_baseline_annotations_formats_sub_millisecond_values_accurately(self):
        rows = [
            {
                "key": "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::region_handshake",
                "unit": "ms",
                "status": "FAIL",
                "currentMs": 160.0,
                "baselineMs": 0.372,
                "deltaMs": 159.628,
                "deltaPct": 42910.75,
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
            },
            {
                "key": "OpenSimLiveTest.subMsWarn::op",
                "unit": "ms",
                "status": "WARN",
                "currentMs": 0.875,
                "baselineMs": 0.5,
                "deltaMs": 0.375,
                "deltaPct": 75.0,
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
            },
            {
                "key": "OpenSimLiveTest.subMsMissing::op",
                "unit": "ms",
                "status": "MISSING",
                "baselineMs": 0.372,
            },
            {
                "key": "OpenSimLiveTest.subMsNew::op",
                "unit": "ms",
                "status": "NEW",
                "currentMs": 0.486,
            },
            {
                "key": "OpenSimLiveTest.zeroBaseline::op",
                "unit": "ms",
                "status": "FAIL",
                "currentMs": 15.0,
                "baselineMs": 0.0,
                "deltaMs": 15.0,
                "deltaPct": float("inf"),
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
            },
        ]
        buf = io.StringIO()
        report_junit.emit_latency_baseline_annotations(rows, stream=buf, fail_on_new=True)
        out = buf.getvalue()
        self.assertIn("measured 160ms vs baseline 0.372ms (+160ms / +42910.8%", out)
        self.assertNotIn("vs baseline 0ms (+160ms", out)
        self.assertIn("measured 0.875ms vs baseline 0.500ms (+0.375ms / +75.0%", out)
        self.assertIn("(baseline 0.372ms) did not run.", out)
        self.assertIn("(measured 0.486ms)", out)
        self.assertIn("measured 15ms vs baseline 0ms (+15ms / +inf%", out)

    def test_compute_live_instrumentation_digest_is_deterministic_and_tracks_live_test_and_metrics_changes(self):
        with tempfile.TemporaryDirectory() as tmp:
            live_dir = os.path.join(tmp, "core", "src", "liveTest", "kotlin", "app", "linkpoint", "core")
            fixtures_dir = os.path.join(tmp, "core", "src", "testFixtures", "kotlin", "app", "linkpoint", "core")
            os.makedirs(live_dir)
            os.makedirs(fixtures_dir)
            session_test = os.path.join(live_dir, "OpenSimLiveSessionTest.kt")
            metrics_kt = os.path.join(fixtures_dir, "LiveLatencyMetrics.kt")
            with open(session_test, "w", encoding="utf-8") as f:
                f.write("class OpenSimLiveSessionTest\n")
            with open(metrics_kt, "w", encoding="utf-8") as f:
                f.write("class LiveLatencyRecorder\n")

            digest_1 = report_junit.compute_live_instrumentation_digest(tmp)
            digest_2 = report_junit.compute_live_instrumentation_digest(tmp)
            self.assertTrue(report_junit.is_valid_sha256_hex(digest_1))
            self.assertEqual(digest_1, digest_2)

            # Modifying a file under core/src/liveTest/** changes the digest.
            with open(session_test, "a", encoding="utf-8") as f:
                f.write("// pre-connect handshake timer\n")
            digest_after_live_edit = report_junit.compute_live_instrumentation_digest(tmp)
            self.assertNotEqual(digest_1, digest_after_live_edit)

            # Modifying LiveLatencyMetrics.kt changes the digest.
            with open(metrics_kt, "a", encoding="utf-8") as f:
                f.write("// measureConnectionArrivalNanos\n")
            digest_after_metrics_edit = report_junit.compute_live_instrumentation_digest(tmp)
            self.assertNotEqual(digest_after_live_edit, digest_after_metrics_edit)

    def test_validate_latency_baseline_rejects_sub_ms_handshakes_and_instrumentation_digest_mismatch(self):
        expected_digest = "e" * 64
        stale_digest = "f" * 64
        base_doc = {
            "schemaVersion": 1,
            "commit": {
                "sha": "c" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "51908173722",
                "instrumentationSha256": expected_digest,
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
            },
            "metrics": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake": {"elapsedMs": 28.4},
                "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin_region_handshake": {"elapsedMs": 19.2},
                "OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::capabilities": {"elapsedMs": 0.311},
            },
        }

        # Matching digest and >= 1.0ms handshake metrics pass strict provenance.
        report_junit.validate_latency_baseline_document(
            base_doc,
            require_run_provenance=True,
            expected_instrumentation_sha256=expected_digest,
        )

        # Mismatched instrumentationSha256 fails closed.
        stale_doc = {
            **base_doc,
            "commit": {**base_doc["commit"], "instrumentationSha256": stale_digest},
        }
        with self.assertRaisesRegex(ValueError, "instrumentationSha256"):
            report_junit.validate_latency_baseline_document(
                stale_doc,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
            )

        # Sub-millisecond region_handshake and relogin_region_handshake fail under strict provenance.
        for op_name, elapsed_val in (
            ("region_handshake", 0.46),
            ("region_handshake", 0.999),
            ("relogin_region_handshake", 0.007),
        ):
            with self.subTest(operation=op_name, elapsed_ms=elapsed_val):
                bad_doc = {
                    **base_doc,
                    "metrics": {
                        **base_doc["metrics"],
                        f"OpenSimLiveSessionTest.canLogOutAndInAgain::{op_name}": {"elapsedMs": elapsed_val},
                    },
                }
                with self.assertRaisesRegex(ValueError, "sub-millisecond"):
                    report_junit.validate_latency_baseline_document(
                        bad_doc,
                        require_run_provenance=True,
                        expected_instrumentation_sha256=expected_digest,
                    )

        # pendingCalibration is rejected when allow_pending_calibration=False, accepted when allowed
        # with valid expiresAtUtc and clean metrics targeting expected_digest, and rejected when
        # targeting a stale digest, missing/expired expiresAtUtc, or carrying any outlier.
        pending_doc = {
            **base_doc,
            "generatedAtUtc": "2027-01-01T00:00:00Z",
            "commit": {
                "sha": "c" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "51908173722",
            },
            "pendingCalibration": {
                "targetInstrumentationSha256": expected_digest,
                "createdAtUtc": "2027-01-01T00:00:00Z",
                "expiresAtUtc": "2027-01-15T00:00:00Z",
                "reason": "Pending refresh on main.",
            },
            "metrics": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake": {"elapsedMs": 42.0},
            },
        }
        now_valid = report_junit.datetime(2027, 1, 5, 0, 0, 0, tzinfo=report_junit.timezone.utc)
        with self.assertRaisesRegex(ValueError, "pendingCalibration"):
            report_junit.validate_latency_baseline_document(
                pending_doc,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=False,
                now_utc=now_valid,
            )
        report_junit.validate_latency_baseline_document(
            pending_doc,
            require_run_provenance=True,
            expected_instrumentation_sha256=expected_digest,
            allow_pending_calibration=True,
            now_utc=now_valid,
        )
        # Decoupled outlier guard: sub-ms handshake fails even when pendingCalibration is valid.
        pending_outlier_doc = {
            **pending_doc,
            "metrics": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake": {"elapsedMs": 0.025},
            },
        }
        with self.assertRaisesRegex(ValueError, "sub-millisecond"):
            report_junit.validate_latency_baseline_document(
                pending_outlier_doc,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                now_utc=now_valid,
            )
        stale_pending_doc = {
            **pending_doc,
            "pendingCalibration": {
                "targetInstrumentationSha256": stale_digest,
                "createdAtUtc": "2027-01-01T00:00:00Z",
                "expiresAtUtc": "2027-01-15T00:00:00Z",
                "reason": "Outdated target.",
            },
        }
        with self.assertRaisesRegex(ValueError, "targetInstrumentationSha256"):
            report_junit.validate_latency_baseline_document(
                stale_pending_doc,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                now_utc=now_valid,
            )

    def test_zero_baseline_ping_rtt_honors_ping_min_delta_and_pass_warn_fail_thresholds(self):
        # Non-ping zero-elapsed operations still clamp to MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS (10.0ms).
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                0.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            report_junit.MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS,
        )
        # Ping RTT zero-baseline resolution (zero_baseline_max_floor=None) honors pingRttMinDeltaMs.
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                0.0,
                metric_override=25.0,
                default_min_delta=25.0,
                min_delta_rel_cap=0.15,
                zero_baseline_max_floor=None,
            ),
            25.0,
        )

        baseline_doc = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "pingRttSoftThresholdPct": 50.0,
                "pingRttHardThresholdPct": 150.0,
                "pingRttMinDeltaMs": 25.0,
            },
            "metrics": {
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::login": {
                    "elapsedMs": 90.0,
                },
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::zero_op": {
                    "elapsedMs": 0.0,
                    "allowZeroElapsedMs": True,
                },
            },
            "telemetry": {
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName": {
                    "lastPingRttMs": 0.0,
                },
                "OpenSimLiveSocialTest.aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder": {
                    "lastPingRttMs": 0.0,
                    "pingRttMinDeltaMs": 40.0,
                },
            },
        }
        report_junit.validate_latency_baseline_document(baseline_doc)

        ping_key = "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::lastPingRttMs"
        for current_ping, expected_status in (
            (0.0, "PASS"),
            (10.0, "PASS"),
            (24.9, "PASS"),
            (25.0, "WARN"),
            (37.4, "WARN"),
            (37.5, "FAIL"),
            (60.0, "FAIL"),
        ):
            with self.subTest(current_ping=current_ping, expected_status=expected_status):
                rows = {
                    row["key"]: row
                    for row in report_junit.compare_latency_against_baseline(
                        [
                            {
                                "suite": "OpenSimLiveSessionTest",
                                "testName": "teleportToTheNeighbourAndBackByName",
                                "lastPingRttMs": current_ping,
                                "operations": [],
                            }
                        ],
                        baseline_doc,
                    )
                }
                self.assertEqual(rows[ping_key]["status"], expected_status)
                self.assertAlmostEqual(rows[ping_key]["minDeltaMs"], 25.0)
                self.assertFalse(float("inf") == rows[ping_key]["deltaPct"])

        # Per-suite pingRttMinDeltaMs override (40.0ms) is honored on a 0.0ms baseline.
        custom_key = (
            "OpenSimLiveSocialTest.aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder::lastPingRttMs"
        )
        for current_ping, expected_status in ((39.9, "PASS"), (40.0, "WARN"), (60.0, "FAIL")):
            with self.subTest(custom_ping=current_ping, expected_status=expected_status):
                rows = {
                    row["key"]: row
                    for row in report_junit.compare_latency_against_baseline(
                        [
                            {
                                "suite": "OpenSimLiveSocialTest",
                                "testName": "aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder",
                                "lastPingRttMs": current_ping,
                                "operations": [],
                            }
                        ],
                        baseline_doc,
                    )
                }
                self.assertEqual(rows[custom_key]["status"], expected_status)
                self.assertAlmostEqual(rows[custom_key]["minDeltaMs"], 40.0)

        # Non-ping zero-elapsed operation retains strict 10.0ms cap and FAIL at 10.0ms.
        zero_op_key = "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::zero_op"
        op_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(
                [
                    {
                        "suite": "OpenSimLiveSessionTest",
                        "testName": "teleportToTheNeighbourAndBackByName",
                        "operations": [{"name": "zero_op", "elapsedMs": 10.0}],
                    }
                ],
                baseline_doc,
            )
        }
        self.assertEqual(op_rows[zero_op_key]["status"], "FAIL")
        self.assertAlmostEqual(
            op_rows[zero_op_key]["minDeltaMs"],
            report_junit.MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS,
        )

    def test_validate_latency_baseline_rejects_login_teleport_and_chat_echo_outliers_under_provenance(self):
        expected_digest = "a" * 64
        clean_doc = {
            "schemaVersion": 1,
            "commit": {
                "sha": "b" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "52238761901",
                "instrumentationSha256": expected_digest,
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            },
            "metrics": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain::login": {"elapsedMs": 95.0},
                "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin": {"elapsedMs": 82.0},
                "OpenSimLiveSessionTest.canLogOutAndInAgain::relogin_region_handshake": {"elapsedMs": 71.9},
                "OpenSimLiveSocialTest.aFriendRequestIsOfferedAcceptedAndBothSidesBecomeFriends::social_pair_login": {
                    "elapsedMs": 145.0
                },
                "OpenSimLiveSessionTest.teleportHome::inter_region_teleport": {"elapsedMs": 3100.8},
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::inter_region_teleport_out": {
                    "elapsedMs": 3050.4
                },
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::inter_region_teleport_back": {
                    "elapsedMs": 3200.0
                },
                "OpenSimLiveSocialTest.aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder::teleport_offer_delivery": {
                    "elapsedMs": 101.2
                },
                "OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::chat_echo": {"elapsedMs": 62.6},
                "OpenSimLiveSessionTest.profileRequestReturnsWithoutBreakingTheSession::chat_echo": {
                    "elapsedMs": 50.6
                },
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::chat_echo": {
                    "elapsedMs": 55.0
                },
            },
        }
        report_junit.validate_latency_baseline_document(
            clean_doc,
            require_run_provenance=True,
            expected_instrumentation_sha256=expected_digest,
        )

        # Login retry stalls (>= 3000ms) are rejected under --require-run-provenance.
        for login_key, bad_ms in (
            ("OpenSimLiveSessionTest.canLogOutAndInAgain::login", 3000.0),
            ("OpenSimLiveSessionTest.canLogOutAndInAgain::relogin", 3577.5),
            (
                "OpenSimLiveSocialTest.aFriendRequestIsOfferedAcceptedAndBothSidesBecomeFriends::social_pair_login",
                3586.6,
            ),
        ):
            with self.subTest(login_outlier=login_key, elapsed_ms=bad_ms):
                bad_doc = {
                    **clean_doc,
                    "metrics": {**clean_doc["metrics"], login_key: {"elapsedMs": bad_ms}},
                }
                report_junit.validate_latency_baseline_document(bad_doc, require_run_provenance=False)
                with self.assertRaisesRegex(ValueError, "login retry outlier"):
                    report_junit.validate_latency_baseline_document(
                        bad_doc,
                        require_run_provenance=True,
                        expected_instrumentation_sha256=expected_digest,
                    )

        # Teleport stalls (> 20s absolute or > peer-relative limit) are rejected under --require-run-provenance.
        for tp_key, bad_ms in (
            ("OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::inter_region_teleport_back", 25318.3),
            ("OpenSimLiveSessionTest.teleportHome::inter_region_teleport_home", 35445.3),
            (
                "OpenSimLiveSocialTest.aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder::teleport_offer_arrival",
                38952.3,
            ),
            ("OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::inter_region_teleport_back", 16000.0),
        ):
            with self.subTest(teleport_outlier=tp_key, elapsed_ms=bad_ms):
                bad_doc = {
                    **clean_doc,
                    "metrics": {**clean_doc["metrics"], tp_key: {"elapsedMs": bad_ms}},
                }
                with self.assertRaisesRegex(ValueError, "teleport stall outlier"):
                    report_junit.validate_latency_baseline_document(
                        bad_doc,
                        require_run_provenance=True,
                        expected_instrumentation_sha256=expected_digest,
                    )

        # chat_echo stalls (> 5s absolute or > peer-relative limit) are rejected under --require-run-provenance.
        for bad_chat_ms in (9221.3, 2500.0):
            with self.subTest(chat_echo_outlier_ms=bad_chat_ms):
                bad_doc = {
                    **clean_doc,
                    "metrics": {
                        **clean_doc["metrics"],
                        "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::chat_echo": {
                            "elapsedMs": bad_chat_ms
                        },
                    },
                }
                with self.assertRaisesRegex(ValueError, "chat_echo stall outlier"):
                    report_junit.validate_latency_baseline_document(
                        bad_doc,
                        require_run_provenance=True,
                        expected_instrumentation_sha256=expected_digest,
                    )

        # Committed baseline with pendingCalibration removed without commit.instrumentationSha256 fails strict provenance,
        # and injecting any outlier fails even when pendingCalibration is active.
        committed_path = os.path.join(os.path.dirname(__file__), "opensim_live_latency_baseline.json")
        committed_raw = report_junit.load_json_strict(committed_path)
        stripped = {k: v for k, v in committed_raw.items() if k != "pendingCalibration"}
        with self.assertRaisesRegex(ValueError, "instrumentationSha256"):
            report_junit.validate_latency_baseline_document(
                stripped,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
            )
        with_pending_and_outlier = json.loads(json.dumps(committed_raw))
        with_pending_and_outlier["metrics"][
            "OpenSimLiveSessionTest.teleportHome::inter_region_teleport_home"
        ]["elapsedMs"] = 35445.3
        committed_target_digest = committed_raw["pendingCalibration"]["targetInstrumentationSha256"]
        with self.assertRaisesRegex(ValueError, "teleport stall outlier"):
            report_junit.validate_latency_baseline_document(
                with_pending_and_outlier,
                require_run_provenance=True,
                expected_instrumentation_sha256=committed_target_digest,
                allow_pending_calibration=True,
            )

    def test_pending_calibration_expiration_and_main_comparison_outlier_rejection(self):
        expected_digest = "a" * 64
        clean_pending_doc = {
            "schemaVersion": 1,
            "generatedAtUtc": "2027-01-01T00:00:00Z",
            "commit": {
                "sha": "b" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "52238761901",
            },
            "pendingCalibration": {
                "targetInstrumentationSha256": expected_digest,
                "createdAtUtc": "2027-01-01T00:00:00Z",
                "expiresAtUtc": "2027-01-15T00:00:00Z",
                "reason": "Bounded pending calibration.",
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            },
            "metrics": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain::login": {"elapsedMs": 85.0},
                "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake": {"elapsedMs": 42.0},
                "OpenSimLiveSessionTest.teleportHome::inter_region_teleport_home": {"elapsedMs": 3100.0},
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::chat_echo": {"elapsedMs": 50.0},
            },
        }
        now_valid = report_junit.datetime(2027, 1, 10, 0, 0, 0, tzinfo=report_junit.timezone.utc)
        now_expired = report_junit.datetime(2027, 1, 15, 0, 0, 1, tzinfo=report_junit.timezone.utc)

        # Valid bounded pendingCalibration passes before expiry.
        report_junit.validate_latency_baseline_document(
            clean_pending_doc,
            require_run_provenance=True,
            expected_instrumentation_sha256=expected_digest,
            allow_pending_calibration=True,
            now_utc=now_valid,
        )

        # Missing expiresAtUtc fails closed.
        missing_expiry = json.loads(json.dumps(clean_pending_doc))
        missing_expiry["pendingCalibration"].pop("expiresAtUtc", None)
        with self.assertRaisesRegex(ValueError, "expiresAtUtc"):
            report_junit.validate_latency_baseline_document(
                missing_expiry,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                now_utc=now_valid,
            )

        # Expired pendingCalibration fails closed.
        with self.assertRaisesRegex(ValueError, "expired"):
            report_junit.validate_latency_baseline_document(
                clean_pending_doc,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                now_utc=now_expired,
            )

        # Unbounded far-future expiresAtUtc (> max_pending_calibration_age_days window) fails closed.
        far_future = json.loads(json.dumps(clean_pending_doc))
        far_future["pendingCalibration"]["expiresAtUtc"] = "2027-06-01T00:00:00Z"
        with self.assertRaisesRegex(ValueError, "exceeds 14.0-day limit"):
            report_junit.validate_latency_baseline_document(
                far_future,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                now_utc=now_valid,
            )

        # Stale pendingCalibration exceeding max_pending_calibration_age_days fails closed.
        with self.assertRaisesRegex(ValueError, "stale|exceeds"):
            report_junit.validate_latency_baseline_document(
                clean_pending_doc,
                require_run_provenance=True,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                max_pending_calibration_age_days=5.0,
                now_utc=now_valid,
            )

        # All 4 outlier guards fail even when pendingCalibration is active and unexpired,
        # and main() rejects such baselines during CI --latency-baseline comparison.
        outlier_cases = [
            (
                "OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake",
                0.372,
                "sub-millisecond",
            ),
            (
                "OpenSimLiveSessionTest.canLogOutAndInAgain::login",
                3577.5,
                "login retry outlier",
            ),
            (
                "OpenSimLiveSessionTest.teleportHome::inter_region_teleport_home",
                35445.3,
                "teleport stall outlier",
            ),
            (
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::chat_echo",
                9221.3,
                "chat_echo stall outlier",
            ),
        ]
        with tempfile.TemporaryDirectory() as tmp:
            xml_dir = os.path.join(tmp, "xml")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(xml_dir, exist_ok=True)
            os.makedirs(latency_dir, exist_ok=True)
            with open(os.path.join(xml_dir, "TEST-OpenSimLiveSessionTest.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.core.OpenSimLiveSessionTest" tests="1" failures="0" errors="0" time="1.0">\n'
                    '  <testcase classname="app.linkpoint.core.OpenSimLiveSessionTest" name="canLogOutAndInAgain" time="1.0"/>\n'
                    "</testsuite>\n"
                )
            for idx, (metric_key, bad_val, pattern) in enumerate(outlier_cases):
                bad_doc = json.loads(json.dumps(clean_pending_doc))
                bad_doc["metrics"][metric_key]["elapsedMs"] = bad_val
                bad_path = os.path.join(tmp, f"bad_baseline_{idx}.json")
                with open(bad_path, "w", encoding="utf-8") as fh:
                    json.dump(bad_doc, fh)
                out = io.StringIO()
                err = io.StringIO()
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                    rc = report_junit.main([
                        "--results-dir", xml_dir,
                        "--latency-dir", latency_dir,
                        "--latency-baseline", bad_path,
                    ])
                self.assertEqual(rc, 1, f"Expected main() to reject {metric_key}={bad_val}")
                self.assertRegex(err.getvalue(), pattern)

            # Expired pendingCalibration is also rejected by main() during --latency-baseline comparison.
            expired_doc = json.loads(json.dumps(clean_pending_doc))
            expired_doc["pendingCalibration"]["createdAtUtc"] = "2026-12-01T00:00:00Z"
            expired_doc["pendingCalibration"]["expiresAtUtc"] = "2026-12-10T00:00:00Z"
            expired_path = os.path.join(tmp, "expired_baseline.json")
            with open(expired_path, "w", encoding="utf-8") as fh:
                json.dump(expired_doc, fh)
            out = io.StringIO()
            err = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = report_junit.main([
                    "--results-dir", xml_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", expired_path,
                ])
            self.assertEqual(rc, 1)
            self.assertIn("expired", err.getvalue())

    def test_parses_orchestrator_per_test_xml_with_isolated_crash(self):
        with tempfile.TemporaryDirectory() as tmp:
            for idx in range(42):
                suite_dir = os.path.join(tmp, f"test_{idx:02d}")
                os.makedirs(suite_dir, exist_ok=True)
                xml_path = os.path.join(suite_dir, f"TEST-pixel6Api34Atd-test_{idx:02d}.xml")
                with open(xml_path, "w", encoding="utf-8") as fh:
                    fh.write(
                        f'<testsuite name="app.linkpoint.viewer.Suite{idx % 7}" tests="1" failures="0" errors="0">'
                        f'<testcase classname="app.linkpoint.viewer.Suite{idx % 7}" name="testCase{idx}" time="0.25"/>'
                        f"</testsuite>"
                    )
            crash_dir = os.path.join(tmp, "test_42_crash")
            os.makedirs(crash_dir, exist_ok=True)
            with open(os.path.join(crash_dir, "TEST-pixel6Api34Atd-crash.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<testsuite name="app.linkpoint.viewer.MultiTeleportPssSoakInstrumentationTest" '
                    'tests="1" failures="1" errors="0">'
                    '<testcase classname="app.linkpoint.viewer.MultiTeleportPssSoakInstrumentationTest" '
                    'name="filamentRegionCrossingPssSoakAndTrimReclamation" time="12.5">'
                    '<failure message="Instrumentation run failed due to Process crashed (status -1)">status -1</failure>'
                    "</testcase></testsuite>"
                )

            totals, failures = report_junit.parse_junit_reports([tmp])
            self.assertEqual(totals["files"], 43)
            self.assertEqual(totals["tests"], 43)
            self.assertEqual(totals["passed"], 42)
            self.assertEqual(totals["failures"], 1)
            self.assertEqual(totals["errors"], 0)
            self.assertEqual(len(failures), 1)
            self.assertEqual(failures[0]["name"], "filamentRegionCrossingPssSoakAndTrimReclamation")

    def test_opensim_live_latency_refresh_workflow_decouples_candidate_generation_from_baseline_drift(self):
        import json

        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(
            repo_root, ".github", "workflows", "opensim-live-latency-baseline-refresh.yml"
        )
        with open(workflow_path, encoding="utf-8") as fh:
            workflow_text = fh.read()

        # The candidate generation step must NOT pass --latency-baseline so stale/renamed
        # metrics in the committed baseline cannot abort candidate artifact emission.
        gen_marker = "name: Generate and validate candidate OpenSim live latency baseline JSON"
        adv_marker = "name: Compare candidate samples against committed baseline (advisory)"
        upload_marker = "name: Upload candidate OpenSim live latency baseline and raw reports"
        self.assertIn(gen_marker, workflow_text)
        self.assertIn(adv_marker, workflow_text)
        self.assertIn(upload_marker, workflow_text)

        gen_section = workflow_text.split(gen_marker, 1)[1].split(adv_marker, 1)[0]
        self.assertIn("--write-latency-baseline", gen_section)
        self.assertNotIn("--latency-baseline ", gen_section)

        adv_section = workflow_text.split(adv_marker, 1)[1].split(upload_marker, 1)[0]
        self.assertIn("continue-on-error: true", adv_section)
        self.assertIn("--latency-baseline tools/ci/opensim_live_latency_baseline.json", adv_section)

        # Behaviorally confirm report_junit.py --write-latency-baseline emits a valid
        # candidate without --latency-baseline even when metrics differ from any old baseline.
        with tempfile.TemporaryDirectory() as tmp:
            xml_dir = os.path.join(tmp, "xml")
            latency_dir = os.path.join(tmp, "latency", "sample-1")
            os.makedirs(xml_dir, exist_ok=True)
            os.makedirs(latency_dir, exist_ok=True)
            with open(os.path.join(xml_dir, "TEST-OpenSimLiveSessionTest.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.core.OpenSimLiveSessionTest" tests="1" failures="0" errors="0" time="2.0">\n'
                    '  <testcase classname="app.linkpoint.core.OpenSimLiveSessionTest" name="loginAndFetch" time="1.5"/>\n'
                    '</testsuite>\n'
                )
            with open(os.path.join(latency_dir, "loginAndFetch.json"), "w", encoding="utf-8") as fh:
                json.dump(
                    {
                        "suite": "OpenSimLiveSessionTest",
                        "test": "loginAndFetch",
                        "operations": [
                            {"name": "login", "elapsedMs": 245.5, "budgetMs": 15000, "withinBudget": True}
                        ],
                        "budgetViolations": [],
                    },
                    fh,
                )
            candidate_path = os.path.join(tmp, "candidate.json")
            stdout_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf):
                rc = report_junit.main([
                    "--results-dir", xml_dir,
                    "--latency-dir", os.path.join(tmp, "latency"),
                    "--write-latency-baseline", candidate_path,
                    "--soft-threshold-pct", "50",
                    "--hard-threshold-pct", "150",
                    "--min-delta-ms", "250",
                    "--min-delta-rel-cap", "0.15",
                    "--min-abs-noise-floor-ms", "50",
                    "--commit-sha", "a" * 40,
                    "--commit-branch", "main",
                    "--provenance-workflow", "OpenSim Live Latency Baseline Refresh",
                    "--provenance-run-id", "123456",
                ])
            self.assertEqual(rc, 0, stdout_buf.getvalue())
            self.assertTrue(os.path.isfile(candidate_path))
            doc = report_junit.load_json_strict(candidate_path)
            self.assertIn("OpenSimLiveSessionTest.loginAndFetch::login", doc["metrics"])
            self.assertEqual(doc["commit"]["workflow"], "OpenSim Live Latency Baseline Refresh")

    def test_build_latency_baseline_seeds_last_ping_rtt_for_packet_loss_telemetry_entries(self):
        existing_baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
            },
            "metrics": {
                "OpenSimLiveSessionTest.teleportHome::login": {"elapsedMs": 90.0},
            },
            "telemetry": {
                "OpenSimLiveSessionTest.canLogOutAndInAgain": {
                    "lastPingRttMs": 3.5,
                    "packetLossRatio": 0.0,
                },
                "OpenSimLiveSessionTest.teleportHome": {
                    "packetLossRatio": 0.0,
                },
            },
        }
        reports = [
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "teleportHome",
                "packetLossRatio": 0.0,
                "operations": [{"name": "login", "elapsedMs": 93.6}],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "canLogOutAndInAgain",
                "packetLossRatio": 0.0,
                "operations": [{"name": "login", "elapsedMs": 80.7}],
            },
            {
                "suite": "OpenSimLiveSessionTest",
                "testName": "teleportToTheNeighbourAndBackByName",
                "lastPingRttMs": 2.0,
                "packetLossRatio": 0.0,
                "operations": [{"name": "login", "elapsedMs": 100.0}],
            },
            {
                "suite": "OpenSimLiveTest",
                "testName": "assetOnlyTest",
                "assets": {"requested": 2, "decoded": 2, "completionRatio": 1.0},
                "operations": [{"name": "asset_fetch", "elapsedMs": 120.0}],
            },
        ]

        doc_with_existing = report_junit.build_latency_baseline_document(
            reports,
            existing_baseline=existing_baseline,
        )
        report_junit.validate_latency_baseline_document(doc_with_existing)
        self.assertEqual(
            doc_with_existing["telemetry"]["OpenSimLiveSessionTest.teleportHome"]["lastPingRttMs"],
            0.0,
        )
        self.assertEqual(
            doc_with_existing["telemetry"]["OpenSimLiveSessionTest.canLogOutAndInAgain"]["lastPingRttMs"],
            3.5,
        )
        self.assertEqual(
            doc_with_existing["telemetry"]["OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName"]["lastPingRttMs"],
            2.0,
        )
        self.assertNotIn(
            "lastPingRttMs",
            doc_with_existing["telemetry"]["OpenSimLiveTest.assetOnlyTest"],
        )

        # Without existing_baseline, every packetLossRatio entry defaults missing lastPingRttMs to 0.0.
        doc_without_existing = report_junit.build_latency_baseline_document(reports)
        report_junit.validate_latency_baseline_document(doc_without_existing)
        self.assertEqual(
            doc_without_existing["telemetry"]["OpenSimLiveSessionTest.teleportHome"]["lastPingRttMs"],
            0.0,
        )
        self.assertEqual(
            doc_without_existing["telemetry"]["OpenSimLiveSessionTest.canLogOutAndInAgain"]["lastPingRttMs"],
            0.0,
        )
        self.assertEqual(
            doc_without_existing["telemetry"]["OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName"]["lastPingRttMs"],
            2.0,
        )

    def test_validate_latency_sample_set_allows_sporadic_last_ping_rtt_across_samples(self):
        with tempfile.TemporaryDirectory() as tmp:
            samples_root = os.path.join(tmp, "samples")
            for idx, ping_val in ((1, None), (2, 1.0), (3, 2.0)):
                sample_dir = os.path.join(samples_root, f"sample-{idx}")
                os.makedirs(sample_dir, exist_ok=True)
                payload = {
                    "suite": "OpenSimLiveSessionTest",
                    "testName": "teleportHome",
                    "status": "PASS",
                    "totalElapsedMs": 10000 + idx * 100,
                    "packetLossRatio": 0.0,
                    "operations": [
                        {"name": "login", "elapsedMs": 90.0 + idx},
                    ],
                }
                if ping_val is not None:
                    payload["lastPingRttMs"] = ping_val
                with open(os.path.join(sample_dir, "teleportHome.json"), "w", encoding="utf-8") as fh:
                    report_junit.json.dump(payload, fh)

            combined = report_junit.validate_latency_sample_set([samples_root], 3, None)
            self.assertEqual(len(combined), 3)
            doc = report_junit.build_latency_baseline_document(combined)
            self.assertEqual(
                doc["telemetry"]["OpenSimLiveSessionTest.teleportHome"]["lastPingRttMs"],
                1.5,
            )

    def test_committed_opensim_live_latency_baseline_covers_last_ping_rtt_for_all_circuit_tests(self):
        committed_path = os.path.join(os.path.dirname(__file__), "opensim_live_latency_baseline.json")
        baseline = report_junit.load_json_strict(committed_path)
        telemetry = baseline.get("telemetry", {})
        packet_loss_labels = [
            label for label, entry in telemetry.items() if "packetLossRatio" in entry
        ]
        self.assertEqual(len(packet_loss_labels), 19)
        for label in packet_loss_labels:
            with self.subTest(label=label):
                self.assertIn("lastPingRttMs", telemetry[label])
                self.assertGreaterEqual(telemetry[label]["lastPingRttMs"], 0.0)

        # Normal 1ms-2ms ping RTT on teleportHome passes; omitting lastPingRttMs on fast runs emits no MISSING row.
        teleport_home_ops = [
            {"name": "login", "elapsedMs": 93.6},
            {"name": "region_handshake", "elapsedMs": 81.5},
            {"name": "inter_region_teleport", "elapsedMs": 3100.8},
            {"name": "inter_region_teleport_home", "elapsedMs": 35445.3},
        ]
        for report_payload, expect_ping_row in (
            (
                {
                    "suite": "OpenSimLiveSessionTest",
                    "testName": "teleportHome",
                    "lastPingRttMs": 2.0,
                    "packetLossRatio": 0.0,
                    "operations": teleport_home_ops,
                },
                True,
            ),
            (
                {
                    "suite": "OpenSimLiveSessionTest",
                    "testName": "teleportHome",
                    "packetLossRatio": 0.0,
                    "operations": teleport_home_ops,
                },
                False,
            ),
        ):
            rows = {
                row["key"]: row
                for row in report_junit.compare_latency_against_baseline([report_payload], baseline)
            }
            if expect_ping_row:
                self.assertEqual(
                    rows["OpenSimLiveSessionTest.teleportHome::lastPingRttMs"]["status"],
                    "PASS",
                )
            else:
                self.assertNotIn("OpenSimLiveSessionTest.teleportHome::lastPingRttMs", rows)
                teleport_home_rows = [
                    row for key, row in rows.items()
                    if key.startswith("OpenSimLiveSessionTest.teleportHome::")
                ]
                self.assertFalse(any(row["status"] == "MISSING" for row in teleport_home_rows))

        # Unbaselined suites emitting lastPingRttMs still emit NEW (preserving --fail-on-new enforcement).
        unbaselined_rows = {
            row["key"]: row
            for row in report_junit.compare_latency_against_baseline(
                [
                    {
                        "suite": "OpenSimLiveSessionTest",
                        "testName": "brandNewUnbaselinedTest",
                        "lastPingRttMs": 1.0,
                        "packetLossRatio": 0.0,
                        "operations": [{"name": "login", "elapsedMs": 50.0}],
                    }
                ],
                baseline,
            )
        }
        self.assertEqual(
            unbaselined_rows["OpenSimLiveSessionTest.brandNewUnbaselinedTest::lastPingRttMs"]["status"],
            "NEW",
        )

    def test_fail_on_new_calibration_aware_gating(self):
        """--fail-on-new downgrades NEW metrics to warning annotations and exits 0 only when pendingCalibration is valid, non-expired, and matches the current instrumentation digest."""
        from datetime import timedelta

        now_utc = report_junit.datetime.now(report_junit.timezone.utc)
        created_utc = (now_utc - timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
        expires_utc = (now_utc + timedelta(days=7)).strftime("%Y-%m-%dT%H:%M:%SZ")
        expired_created_utc = (now_utc - timedelta(days=10)).strftime("%Y-%m-%dT%H:%M:%SZ")
        expired_at_utc = (now_utc - timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ")

        with tempfile.TemporaryDirectory() as tmp:
            # Build a minimal instrumentation tree so compute_live_instrumentation_digest() is deterministic.
            inst_root = os.path.join(tmp, "repo")
            live_dir = os.path.join(inst_root, "core", "src", "liveTest", "kotlin", "app", "linkpoint", "core")
            fixtures_dir = os.path.join(inst_root, "core", "src", "testFixtures", "kotlin", "app", "linkpoint", "core")
            os.makedirs(live_dir, exist_ok=True)
            os.makedirs(fixtures_dir, exist_ok=True)
            with open(os.path.join(live_dir, "SampleLiveTest.kt"), "w", encoding="utf-8") as fh:
                fh.write("// sample live test\n")
            with open(os.path.join(fixtures_dir, "LiveLatencyMetrics.kt"), "w", encoding="utf-8") as fh:
                fh.write("// sample metrics\n")
            current_digest = report_junit.compute_live_instrumentation_digest(inst_root)
            mismatched_digest = ("0" if current_digest[0] != "0" else "1") + current_digest[1:]

            xml_dir = os.path.join(tmp, "xml")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(xml_dir, exist_ok=True)
            os.makedirs(latency_dir, exist_ok=True)
            with open(os.path.join(xml_dir, "TEST-OpenSimLiveSessionTest.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<testsuite name="app.linkpoint.core.OpenSimLiveSessionTest" tests="1" failures="0" errors="0" skipped="0" time="1.0">'
                    '<testcase classname="app.linkpoint.core.OpenSimLiveSessionTest" name="sampleTest" time="1.0"/>'
                    "</testsuite>"
                )

            def write_latency(operations):
                with open(os.path.join(latency_dir, "sample.json"), "w", encoding="utf-8") as fh:
                    json.dump(
                        {
                            "suite": "OpenSimLiveSessionTest",
                            "testName": "sampleTest",
                            "operations": operations,
                        },
                        fh,
                    )

            def make_baseline(pending_calibration=None):
                doc = {
                    "schemaVersion": 1,
                    "generatedAtUtc": created_utc,
                    "commit": {
                        "sha": "b" * 40,
                        "branch": "main",
                        "workflow": "OpenSim Live Latency Baseline Refresh",
                        "runId": "52238761901",
                        "instrumentationSha256": (
                            mismatched_digest if pending_calibration is not None else current_digest
                        ),
                    },
                    "defaults": {
                        "softThresholdPct": 50.0,
                        "hardThresholdPct": 150.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
                    },
                    "metrics": {
                        "OpenSimLiveSessionTest.sampleTest::login": {"elapsedMs": 100.0},
                    },
                }
                if pending_calibration is not None:
                    doc["pendingCalibration"] = pending_calibration
                return doc

            def run_main(baseline_doc, *, extra_args=()):
                baseline_path = os.path.join(tmp, "baseline.json")
                summary_path = os.path.join(tmp, "summary.md")
                with open(baseline_path, "w", encoding="utf-8") as fh:
                    json.dump(baseline_doc, fh)
                stdout_buf = io.StringIO()
                stderr_buf = io.StringIO()
                with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
                    rc = report_junit.main(
                        [
                            "--results-dir",
                            xml_dir,
                            "--latency-dir",
                            latency_dir,
                            "--latency-baseline",
                            baseline_path,
                            "--check-instrumentation-root",
                            inst_root,
                            "--fail-on-new",
                            "--summary-file",
                            summary_path,
                            *extra_args,
                        ]
                    )
                return rc, stdout_buf.getvalue(), stderr_buf.getvalue()

            # 1. Valid, non-expired pendingCalibration matching current digest + NEW metric -> ::warning and exit 0.
            write_latency(
                [
                    {"name": "login", "elapsedMs": 100.0},
                    {"name": "brand_new_metric", "elapsedMs": 42.0},
                ]
            )
            matching_pending = {
                "targetInstrumentationSha256": current_digest,
                "createdAtUtc": created_utc,
                "expiresAtUtc": expires_utc,
                "reason": "Awaiting post-merge baseline refresh.",
            }
            matching_doc = make_baseline(pending_calibration=matching_pending)
            self.assertTrue(
                report_junit.is_pending_calibration_active_for_digest(
                    matching_doc, current_digest
                )
            )
            self.assertFalse(
                report_junit.is_pending_calibration_active_for_digest(
                    matching_doc, mismatched_digest
                )
            )
            self.assertFalse(
                report_junit.is_pending_calibration_active_for_digest(matching_doc, None)
            )
            rc, out, err = run_main(matching_doc)
            self.assertEqual(rc, 0, msg=f"stdout={out!r} stderr={err!r}")
            self.assertIn(
                "::warning title=Unbaselined Live Latency Metric%3A OpenSimLiveSessionTest.sampleTest%3A%3Abrand_new_metric::",
                out,
            )
            self.assertNotIn("::error ", out)

            # 2. Mismatched targetInstrumentationSha256 + NEW metric -> fails closed at baseline validation with exit 1.
            mismatched_doc = make_baseline(
                pending_calibration={
                    **matching_pending,
                    "targetInstrumentationSha256": mismatched_digest,
                }
            )
            rc, out, err = run_main(mismatched_doc)
            self.assertEqual(rc, 1, msg=f"stdout={out!r} stderr={err!r}")
            self.assertIn("does not match current instrumentation digest", err)

            # 3. Absent pendingCalibration + NEW metric -> ::error and exit 1.
            absent_doc = make_baseline(pending_calibration=None)
            self.assertFalse(
                report_junit.is_pending_calibration_active_for_digest(
                    absent_doc, current_digest
                )
            )
            rc, out, err = run_main(absent_doc)
            self.assertEqual(rc, 1, msg=f"stdout={out!r} stderr={err!r}")
            self.assertIn(
                "::error title=Unbaselined Live Latency Metric%3A OpenSimLiveSessionTest.sampleTest%3A%3Abrand_new_metric::",
                out,
            )

            # 4. Valid matching pendingCalibration + NEW metric + FAIL regression -> advisory ::warning for both and exit 0.
            write_latency(
                [
                    {"name": "login", "elapsedMs": 1000.0},
                    {"name": "brand_new_metric", "elapsedMs": 42.0},
                ]
            )
            rc, out, err = run_main(
                matching_doc, extra_args=("--fail-on-latency-regression",)
            )
            self.assertEqual(rc, 0, msg=f"stdout={out!r} stderr={err!r}")
            self.assertNotIn("::error", out)
            self.assertIn(
                "::warning title=Unbaselined Live Latency Metric%3A OpenSimLiveSessionTest.sampleTest%3A%3Abrand_new_metric::",
                out,
            )
            self.assertIn(
                "::warning title=Live Latency Regression%3A OpenSimLiveSessionTest.sampleTest%3A%3Alogin::",
                out,
            )

            # 5. Expired pendingCalibration -> fails closed with exit 1.
            write_latency(
                [
                    {"name": "login", "elapsedMs": 100.0},
                    {"name": "brand_new_metric", "elapsedMs": 42.0},
                ]
            )
            expired_doc = make_baseline(
                pending_calibration={
                    "targetInstrumentationSha256": current_digest,
                    "createdAtUtc": expired_created_utc,
                    "expiresAtUtc": expired_at_utc,
                    "reason": "Expired calibration window.",
                }
            )
            rc, out, err = run_main(expired_doc)
            self.assertEqual(rc, 1, msg=f"stdout={out!r} stderr={err!r}")
            self.assertIn("expired", err.lower())

    def test_aggregate_latency_reports_computes_medians_and_preserves_missing_telemetry(self):
        samples = []
        for idx, (login_ms, tex_ms, p50_ms, p95_ms, rtt_ms, loss, comp) in enumerate(
            [
                (100.0, 200.0, 10.0, 40.0, 8.0, 0.0, 1.0),
                (120.0, 240.0, 14.0, 50.0, 12.0, 0.002, 0.99),
                (300.0, 900.0, 90.0, 200.0, 80.0, 0.05, 0.85),  # high outlier
                (110.0, 220.0, 12.0, 45.0, 10.0, 0.001, 0.995),
                (115.0, 230.0, 13.0, 47.0, 11.0, 0.0, 1.0),
            ]
        ):
            samples.append({
                "suite": "OpenSimWorkloadBenchmarkTest",
                "testName": "sparse-baseline",
                "status": "PASS",
                "totalElapsedMs": login_ms + tex_ms,
                "lastPingRttMs": rtt_ms,
                "packetLossRatio": loss,
                "assets": {"completionRatio": comp},
                "operations": [
                    {"name": "login", "elapsedMs": login_ms},
                    {"name": "get_texture", "elapsedMs": tex_ms, "p50Ms": p50_ms, "p95Ms": p95_ms},
                    {"name": "optional_cap", "elapsedMs": 0.0, "status": "UNSUPPORTED"},
                ],
                "budgetViolations": [],
            })

        aggregated = report_junit.aggregate_latency_reports(samples)
        self.assertEqual(len(aggregated), 1)
        agg = aggregated[0]
        self.assertEqual(agg["sampleCount"], 5)
        self.assertEqual(agg["lastPingRttMs"], 11.0)
        self.assertEqual(agg["packetLossRatio"], 0.001)
        self.assertEqual(agg["assets"]["completionRatio"], 0.995)
        ops = {op["name"]: op for op in agg["operations"]}
        self.assertEqual(ops["login"]["elapsedMs"], 115.0)
        self.assertEqual(ops["get_texture"]["elapsedMs"], 230.0)
        self.assertEqual(ops["get_texture"]["p50Ms"], 13.0)
        self.assertEqual(ops["get_texture"]["p95Ms"], 47.0)
        self.assertEqual(ops["optional_cap"]["status"], "UNSUPPORTED")

        # Missing telemetry across all samples is NOT replaced with synthetic zero.
        no_poll_samples = [
            {
                "suite": "OpenSimWorkloadBenchmarkTest",
                "testName": "sparse-baseline",
                "status": "PASS",
                "operations": [{"name": "login", "elapsedMs": 100.0 + i}],
            }
            for i in range(3)
        ]
        agg_no_poll = report_junit.aggregate_latency_reports(no_poll_samples)[0]
        self.assertIsNone(agg_no_poll.get("lastPingRttMs"))
        self.assertIsNone(agg_no_poll.get("packetLossRatio"))

    def test_compare_latency_with_test_name_and_min_latency_samples_cli(self):
        import contextlib

        baseline = {
            "schemaVersion": 1,
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "minAbsNoiseFloorMs": 1.0,
            },
            "metrics": {
                "OpenSimWorkloadBenchmarkTest.sparse-baseline::login": {"elapsedMs": 115.0},
                "OpenSimWorkloadBenchmarkTest.sparse-baseline::capabilities": {"elapsedMs": 10.0},
                "OpenSimWorkloadBenchmarkTest.dense-pbr::login": {"elapsedMs": 200.0},
                "OpenSimWorkloadBenchmarkTest.dense-pbr::viewer_asset": {"elapsedMs": 450.0},
            },
            "telemetry": {
                "OpenSimWorkloadBenchmarkTest.sparse-baseline": {
                    "lastPingRttMs": 11.0,
                    "packetLossRatio": 0.0,
                    "assetCompletionRatio": 1.0,
                },
                "OpenSimWorkloadBenchmarkTest.dense-pbr": {
                    "lastPingRttMs": 14.0,
                    "packetLossRatio": 0.0,
                    "assetCompletionRatio": 1.0,
                },
            },
        }
        with tempfile.TemporaryDirectory() as tmp:
            junit_dir = os.path.join(tmp, "junit")
            os.makedirs(junit_dir)
            with open(os.path.join(junit_dir, "TEST-wl.xml"), "w", encoding="utf-8") as fh:
                fh.write('<testsuite name="OpenSimWorkloadBenchmarkTest" tests="1" failures="0" errors="0" skipped="0"><testcase classname="OpenSimWorkloadBenchmarkTest" name="sparse-baseline" time="1.0"/></testsuite>\n')

            baseline_path = os.path.join(tmp, "baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as fh:
                json.dump(baseline, fh)

            lat_dir = os.path.join(tmp, "latency")
            for idx, login_ms in enumerate((105.0, 110.0, 115.0, 120.0, 400.0), start=1):
                sdir = os.path.join(lat_dir, f"sample-{idx}")
                os.makedirs(sdir)
                with open(os.path.join(sdir, "OpenSimWorkloadBenchmarkTest-sparse-baseline.json"), "w", encoding="utf-8") as fh:
                    json.dump({
                        "suite": "OpenSimWorkloadBenchmarkTest",
                        "testName": "sparse-baseline",
                        "status": "PASS",
                        "lastPingRttMs": 11.0,
                        "packetLossRatio": 0.0,
                        "assets": {"completionRatio": 1.0},
                        "operations": [
                            {"name": "login", "elapsedMs": login_ms},
                            {"name": "capabilities", "elapsedMs": 10.0},
                        ],
                    }, fh)

            # Median of (105, 110, 115, 120, 400) is 115.0 -> PASS; dense-pbr is scoped out so no MISSING rows.
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                rc = report_junit.main([
                    "--results-dir", junit_dir,
                    "--latency-dir", lat_dir,
                    "--latency-baseline", baseline_path,
                    "--test-name", "sparse-baseline",
                    "--min-latency-samples", "5",
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                ])
            self.assertEqual(rc, 0, msg=buf.getvalue())
            self.assertNotIn("dense-pbr", buf.getvalue())

            # Requiring more samples than available fails closed with ::error.
            buf_low = io.StringIO()
            with contextlib.redirect_stdout(buf_low):
                rc_low = report_junit.main([
                    "--results-dir", junit_dir,
                    "--latency-dir", lat_dir,
                    "--latency-baseline", baseline_path,
                    "--test-name", "sparse-baseline",
                    "--min-latency-samples", "6",
                    "--fail-on-latency-regression",
                ])
            self.assertEqual(rc_low, 1)
            self.assertIn("::error", buf_low.getvalue())

            # Zero matching samples for a requested --test-name also fails closed.
            buf_zero = io.StringIO()
            with contextlib.redirect_stdout(buf_zero):
                rc_zero = report_junit.main([
                    "--results-dir", junit_dir,
                    "--latency-dir", lat_dir,
                    "--latency-baseline", baseline_path,
                    "--test-name", "dense-pbr",
                    "--min-latency-samples", "1",
                    "--fail-on-latency-regression",
                ])
            self.assertEqual(rc_zero, 1)
            self.assertIn("::error", buf_zero.getvalue())

            # Missing an operation WITHIN the scoped --test-name still emits MISSING and fails.
            rows = report_junit.compare_latency_against_baseline(
                [
                    {
                        "suite": "OpenSimWorkloadBenchmarkTest",
                        "testName": "sparse-baseline",
                        "operations": [{"name": "login", "elapsedMs": 115.0}],
                    }
                ],
                baseline,
                test_names={"sparse-baseline"},
            )
            by_key = {row["key"]: row for row in rows}
            self.assertEqual(
                by_key["OpenSimWorkloadBenchmarkTest.sparse-baseline::capabilities"]["status"],
                "MISSING",
            )
            self.assertNotIn("OpenSimWorkloadBenchmarkTest.dense-pbr::login", by_key)

    def test_committed_opensim_workload_latency_baseline_valid_and_aligned(self):
        import contextlib

        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        committed_path = os.path.join(repo_root, "tools", "ci", "opensim_workload_latency_baseline.json")
        refresh_wf = os.path.join(repo_root, ".github", "workflows", "opensim-workload-baseline-refresh.yml")
        baseline = report_junit.load_json_strict(committed_path)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            rc = report_junit.main([
                "--validate-latency-baseline", committed_path,
                "--check-refresh-workflow", refresh_wf,
                "--check-instrumentation-root", repo_root,
                "--allow-pending-calibration",
            ])
        self.assertEqual(rc, 0, msg=buf.getvalue())

        expected_profiles = (
            "sparse-baseline",
            "dense-pbr",
            "crowded-avatars",
            "teleport-churn",
            "heavy-combined",
            "region-crossing",
        )
        metrics = baseline.get("metrics", {})
        telemetry = baseline.get("telemetry", {})
        for profile in expected_profiles:
            prefix = f"OpenSimWorkloadBenchmarkTest.{profile}"
            with self.subTest(profile=profile):
                self.assertIn(f"{prefix}::login", metrics)
                self.assertIn(prefix, telemetry)
                self.assertIn("lastPingRttMs", telemetry[prefix])

    def test_pending_calibration_downgrades_fail_missing_new_and_fails_closed_on_expiry_or_digest_mismatch(self):
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        current_digest = report_junit.compute_live_instrumentation_digest(repo_root)
        wrong_digest = ("f" if current_digest[0] != "f" else "0") + current_digest[1:]

        now_utc = report_junit.datetime.now(report_junit.timezone.utc)
        created_utc = (now_utc - report_junit.datetime.resolution * 0).replace(microsecond=0)
        from datetime import timedelta
        created_str = (created_utc - timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
        expires_str = (created_utc + timedelta(days=10)).strftime("%Y-%m-%dT%H:%M:%SZ")
        expired_created_str = (created_utc - timedelta(days=10)).strftime("%Y-%m-%dT%H:%M:%SZ")
        expired_str = (created_utc - timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ")

        base_doc = {
            "schemaVersion": 1,
            "generatedAtUtc": created_str,
            "commit": {
                "sha": "b" * 40,
                "branch": "main",
                "workflow": "OpenSim Live Latency Baseline Refresh",
                "runId": "52238761901",
            },
            "pendingCalibration": {
                "targetInstrumentationSha256": current_digest,
                "createdAtUtc": created_str,
                "expiresAtUtc": expires_str,
                "reason": "Pending multi-sample baseline refresh after adding get_mesh2 p50/p95.",
            },
            "defaults": {
                "softThresholdPct": 50.0,
                "hardThresholdPct": 150.0,
                "minDeltaMs": 250.0,
                "minDeltaRelCap": 0.15,
                "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            },
            "metrics": {
                "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_send_a_to_b": {"elapsedMs": 100.0},
                "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_reply_b_to_a": {"elapsedMs": 200.0},
                "OpenSimLiveSocialTest.instantMessagesTravelBothWays::im_missing_op": {"elapsedMs": 150.0},
            },
        }

        # Direct helper checks: valid active, expired, digest mismatch, stale (already calibrated), absent.
        self.assertIsNotNone(
            report_junit.get_active_pending_calibration(
                base_doc,
                expected_instrumentation_sha256=current_digest,
            )
        )
        self.assertIsNone(
            report_junit.get_active_pending_calibration(
                base_doc,
                expected_instrumentation_sha256=wrong_digest,
            )
        )
        already_calibrated = json.loads(json.dumps(base_doc))
        already_calibrated["commit"]["instrumentationSha256"] = current_digest
        self.assertIsNone(
            report_junit.get_active_pending_calibration(
                already_calibrated,
                expected_instrumentation_sha256=current_digest,
            )
        )
        no_pending_doc = json.loads(json.dumps(base_doc))
        no_pending_doc.pop("pendingCalibration", None)
        no_pending_doc["commit"]["instrumentationSha256"] = current_digest
        self.assertIsNone(
            report_junit.get_active_pending_calibration(
                no_pending_doc,
                expected_instrumentation_sha256=current_digest,
            )
        )

        with tempfile.TemporaryDirectory() as tmp:
            results_dir = os.path.join(tmp, "results")
            latency_dir = os.path.join(tmp, "latency")
            os.makedirs(results_dir)
            os.makedirs(latency_dir)
            with open(os.path.join(results_dir, "TEST-social.xml"), "w", encoding="utf-8") as fh:
                fh.write(
                    '<testsuite tests="1" failures="0">'
                    '<testcase classname="OpenSimLiveSocialTest" name="instantMessagesTravelBothWays"/>'
                    "</testsuite>"
                )
            # Produces: PASS (im_send_a_to_b), FAIL (im_reply_b_to_a), MISSING (im_missing_op), NEW (get_mesh2).
            with open(os.path.join(latency_dir, "social.json"), "w", encoding="utf-8") as fh:
                json.dump({
                    "suite": "OpenSimLiveSocialTest",
                    "testName": "instantMessagesTravelBothWays",
                    "status": "PASS",
                    "totalElapsedMs": 1500,
                    "operations": [
                        {"name": "im_send_a_to_b", "elapsedMs": 110},
                        {"name": "im_reply_b_to_a", "elapsedMs": 1200},
                        {"name": "get_mesh2", "elapsedMs": 85},
                    ],
                }, fh)

            # 1) Active, unexpired pendingCalibration with matching digest downgrades FAIL/MISSING/NEW to ::warning and exits 0.
            active_path = os.path.join(tmp, "active_baseline.json")
            with open(active_path, "w", encoding="utf-8") as fh:
                json.dump(base_doc, fh)
            summary_path = os.path.join(tmp, "summary_active.md")
            out = io.StringIO()
            err = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = report_junit.main([
                    "--title", "OpenSim Live Protocol Tests",
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", active_path,
                    "--check-instrumentation-root", repo_root,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0, msg=f"stdout={out.getvalue()}\nstderr={err.getvalue()}")
            self.assertEqual(err.getvalue(), "")
            annotations = out.getvalue()
            self.assertNotIn("::error", annotations)
            self.assertIn(
                "::warning title=Live Latency Regression%3A OpenSimLiveSocialTest.instantMessagesTravelBothWays%3A%3Aim_reply_b_to_a::",
                annotations,
            )
            self.assertIn(
                "::warning title=Missing Live Latency Metric%3A OpenSimLiveSocialTest.instantMessagesTravelBothWays%3A%3Aim_missing_op::",
                annotations,
            )
            self.assertIn(
                "::warning title=Unbaselined Live Latency Metric%3A OpenSimLiveSocialTest.instantMessagesTravelBothWays%3A%3Aget_mesh2::",
                annotations,
            )
            self.assertIn("advisory warning while pendingCalibration is active", annotations)
            with open(summary_path, encoding="utf-8") as fh:
                summary = fh.read()
            self.assertIn("Pending calibration window active", summary)
            self.assertIn(expires_str, summary)
            self.assertIn("`FAIL`", summary)
            self.assertIn("`MISSING`", summary)
            self.assertIn("`NEW`", summary)

            # 2) Expired pendingCalibration fails closed with exit code 1.
            expired_doc = json.loads(json.dumps(base_doc))
            expired_doc["pendingCalibration"]["createdAtUtc"] = expired_created_str
            expired_doc["pendingCalibration"]["expiresAtUtc"] = expired_str
            expired_path = os.path.join(tmp, "expired_baseline.json")
            with open(expired_path, "w", encoding="utf-8") as fh:
                json.dump(expired_doc, fh)
            out_exp = io.StringIO()
            err_exp = io.StringIO()
            with contextlib.redirect_stdout(out_exp), contextlib.redirect_stderr(err_exp):
                rc_exp = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", expired_path,
                    "--check-instrumentation-root", repo_root,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", os.path.join(tmp, "summary_exp.md"),
                ])
            self.assertEqual(rc_exp, 1)
            self.assertIn("expired", err_exp.getvalue())

            # 3) Instrumentation digest mismatch fails closed with exit code 1.
            mismatch_doc = json.loads(json.dumps(base_doc))
            mismatch_doc["pendingCalibration"]["targetInstrumentationSha256"] = wrong_digest
            mismatch_path = os.path.join(tmp, "mismatch_baseline.json")
            with open(mismatch_path, "w", encoding="utf-8") as fh:
                json.dump(mismatch_doc, fh)
            out_mis = io.StringIO()
            err_mis = io.StringIO()
            with contextlib.redirect_stdout(out_mis), contextlib.redirect_stderr(err_mis):
                rc_mis = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", mismatch_path,
                    "--check-instrumentation-root", repo_root,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", os.path.join(tmp, "summary_mis.md"),
                ])
            self.assertEqual(rc_mis, 1)
            self.assertIn("does not match current instrumentation digest", err_mis.getvalue())

            # 4) Without pendingCalibration (matching commit.instrumentationSha256), FAIL/MISSING/NEW still emit ::error and exit 1.
            calibrated_path = os.path.join(tmp, "calibrated_baseline.json")
            with open(calibrated_path, "w", encoding="utf-8") as fh:
                json.dump(no_pending_doc, fh)
            out_cal = io.StringIO()
            err_cal = io.StringIO()
            with contextlib.redirect_stdout(out_cal), contextlib.redirect_stderr(err_cal):
                rc_cal = report_junit.main([
                    "--results-dir", results_dir,
                    "--latency-dir", latency_dir,
                    "--latency-baseline", calibrated_path,
                    "--check-instrumentation-root", repo_root,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", os.path.join(tmp, "summary_cal.md"),
                ])
            self.assertEqual(rc_cal, 1)
            self.assertIn("::error", out_cal.getvalue())

        # 5) reusable-opensim-live.yml passes --check-instrumentation-root . to both report_junit invocations.
        wf_path = os.path.join(repo_root, ".github", "workflows", "reusable-opensim-live.yml")
        with open(wf_path, encoding="utf-8") as fh:
            wf_text = fh.read()
        self.assertGreaterEqual(
            wf_text.count("--check-instrumentation-root ."),
            2,
            "reusable-opensim-live.yml must pass --check-instrumentation-root . for both live and workload latency gates",
        )


if __name__ == "__main__":
    unittest.main()
