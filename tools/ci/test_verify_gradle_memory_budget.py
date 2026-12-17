#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_gradle_memory_budget.py."""

from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
import unittest

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

import verify_gradle_memory_budget as vmb  # noqa: E402


class ParsePsOutputTests(unittest.TestCase):
    def test_parses_valid_and_skips_malformed_lines(self) -> None:
        raw = "\n".join(
            [
                "",
                "   101     1  123456 java            /usr/lib/jvm/java-21/bin/java -Xmx3584m org.gradle.launcher.daemon.bootstrap.GradleDaemon",
                "   202   101   65536 java            /usr/lib/jvm/java-21/bin/java -Xmx4g org.jetbrains.kotlin.daemon.KotlinCompileDaemon",
                "malformed line",
                "not_a_pid 1 100 sh sh",
                "   -1     0     100 bad bad",
                "   303   202   10240 python3",
            ]
        )
        samples = vmb.parse_ps_output(raw)
        self.assertEqual(len(samples), 3)
        self.assertEqual(samples[0].pid, 101)
        self.assertEqual(samples[0].ppid, 1)
        self.assertEqual(samples[0].rss_kib, 123456)
        self.assertEqual(samples[0].comm, "java")
        self.assertIn("GradleDaemon", samples[0].args)
        self.assertEqual(samples[2].pid, 303)
        self.assertEqual(samples[2].args, "python3")

    def test_select_tracked_processes_traverses_tree_and_daemons(self) -> None:
        procs = [
            vmb.ProcessSample(pid=1, ppid=0, rss_kib=1000, comm="systemd", args="/sbin/init"),
            vmb.ProcessSample(pid=100, ppid=1, rss_kib=5000, comm="bash", args="./gradlew :app:lintDebug"),
            vmb.ProcessSample(pid=101, ppid=100, rss_kib=200000, comm="java", args="GradleWrapperMain"),
            vmb.ProcessSample(pid=102, ppid=101, rss_kib=300000, comm="java", args="GradleWorkerMain"),
            vmb.ProcessSample(
                pid=500,
                ppid=1,
                rss_kib=1500000,
                comm="java",
                args="java -Xmx4g org.jetbrains.kotlin.daemon.KotlinCompileDaemon",
            ),
            vmb.ProcessSample(pid=999, ppid=1, rss_kib=800000, comm="chrome", args="/usr/bin/chrome"),
        ]

        with_daemons = vmb.select_tracked_processes(procs, root_pid=100, include_gradle_daemons=True)
        self.assertEqual({p.pid for p in with_daemons}, {100, 101, 102, 500})
        # Sorted descending by RSS
        self.assertEqual([p.pid for p in with_daemons], [500, 102, 101, 100])

        without_daemons = vmb.select_tracked_processes(procs, root_pid=100, include_gradle_daemons=False)
        self.assertEqual({p.pid for p in without_daemons}, {100, 101, 102})


class ProcAndCgroupParserTests(unittest.TestCase):
    def test_parse_proc_status_rss_and_swap_kib(self) -> None:
        status = "Name:\tjava\nVmPeak:\t4194304 kB\nVmRSS:\t 1048576 kB\nVmSwap:\t 262144 kB\nThreads:\t42\n"
        self.assertEqual(vmb.parse_proc_status_rss_kib(status), 1048576)
        self.assertEqual(vmb.parse_proc_status_swap_kib(status), 262144)
        self.assertIsNone(vmb.parse_proc_status_rss_kib("Name:\tjava\nThreads:\t1\n"))
        self.assertIsNone(vmb.parse_proc_status_swap_kib("Name:\tjava\nThreads:\t1\n"))

    def test_parse_cgroup_bytes(self) -> None:
        self.assertEqual(vmb.parse_cgroup_bytes("3221225472\n"), 3221225472)
        self.assertEqual(vmb.parse_cgroup_bytes("0"), 0)
        self.assertIsNone(vmb.parse_cgroup_bytes("max\n"))
        self.assertIsNone(vmb.parse_cgroup_bytes(""))
        self.assertIsNone(vmb.parse_cgroup_bytes("not-a-number"))
        self.assertIsNone(vmb.parse_cgroup_bytes("-42"))

    def test_parse_cgroup_memory_stat_anon(self) -> None:
        stat = "anon 536870912\nfile 1073741824\nkernel 68866048\n"
        self.assertEqual(vmb.parse_cgroup_memory_stat_anon(stat), 536870912)
        self.assertIsNone(vmb.parse_cgroup_memory_stat_anon("file 1024\n"))

    def test_parse_gnu_time_max_rss_kib(self) -> None:
        stderr = (
            "\tCommand being timed: \"./gradlew :app:lintDebug\"\n"
            "\tUser time (seconds): 12.34\n"
            "\tMaximum resident set size (kbytes): 2457600\n"
            "\tExit status: 0\n"
        )
        self.assertEqual(vmb.parse_gnu_time_max_rss_kib(stderr), 2457600)
        self.assertIsNone(vmb.parse_gnu_time_max_rss_kib("no timing output here"))

    def test_read_cgroup_telemetry_from_temp_dir(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cg = Path(tmp)
            (cg / "memory.peak").write_text("4294967296\n", encoding="utf-8")
            (cg / "memory.stat").write_text("anon 2147483648\nfile 1024\n", encoding="utf-8")
            peak, anon = vmb.read_cgroup_telemetry(cg)
            self.assertEqual(peak, 4294967296)
            self.assertEqual(anon, 2147483648)

            missing_peak, missing_anon = vmb.read_cgroup_telemetry(cg / "nonexistent")
            self.assertIsNone(missing_peak)
            self.assertIsNone(missing_anon)


class BudgetEvaluationAndCliTests(unittest.TestCase):
    def test_evaluate_budget_passes_when_within_limit(self) -> None:
        phases = [
            vmb.PhaseResult(
                name="compileDebugKotlin",
                command=("./gradlew", ":app:compileDebugKotlin"),
                exit_code=0,
                duration_s=45.0,
                peak_rss_kib=int(4.5 * vmb.KIB_PER_GIB),
                peak_cgroup_bytes=None,
                peak_cgroup_anon_bytes=int(4.4 * 1024**3),
                peak_processes=(),
                sample_count=180,
            ),
            vmb.PhaseResult(
                name="lintDebug",
                command=("./gradlew", ":app:lintDebug"),
                exit_code=0,
                duration_s=30.0,
                peak_rss_kib=int(5.8 * vmb.KIB_PER_GIB),
                peak_cgroup_bytes=None,
                peak_cgroup_anon_bytes=int(5.6 * 1024**3),
                peak_processes=(),
                sample_count=120,
            ),
        ]
        summary = vmb.evaluate_budget(phases, budget_gib=7.2)
        self.assertTrue(summary.passed)
        self.assertEqual(summary.failure_reasons, ())
        self.assertAlmostEqual(summary.overall_peak_rss_gib, 5.8, places=2)
        report = vmb.format_report(summary)
        self.assertIn("Result: PASS", report)
        self.assertIn("compileDebugKotlin", report)
        self.assertIn("lintDebug", report)

    def test_evaluate_budget_fails_when_over_limit_or_phase_fails(self) -> None:
        phases = [
            vmb.PhaseResult(
                name="testDebugUnitTest",
                command=("./gradlew", ":app:testDebugUnitTest"),
                exit_code=1,
                duration_s=20.0,
                peak_rss_kib=int(7.6 * vmb.KIB_PER_GIB),
                peak_cgroup_bytes=None,
                peak_cgroup_anon_bytes=None,
                peak_processes=(),
                sample_count=80,
            )
        ]
        summary = vmb.evaluate_budget(phases, budget_gib=7.2)
        self.assertFalse(summary.passed)
        self.assertEqual(len(summary.failure_reasons), 2)
        self.assertIn("exit code 1", summary.failure_reasons[0])
        self.assertIn("exceeds budget 7.20 GiB", summary.failure_reasons[1])

    def test_parse_phase_spec(self) -> None:
        name, cmd = vmb.parse_phase_spec("compile=./gradlew :app:compileDebugKotlin --no-daemon")
        self.assertEqual(name, "compile")
        self.assertEqual(cmd, ("./gradlew", ":app:compileDebugKotlin", "--no-daemon"))

        with self.assertRaises(ValueError):
            vmb.parse_phase_spec("missing_equals")
        with self.assertRaises(ValueError):
            vmb.parse_phase_spec("=echo hi")
        with self.assertRaises(ValueError):
            vmb.parse_phase_spec("empty_cmd=")

    def test_main_end_to_end_with_mock_phase_and_json_out(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            json_out = Path(tmp) / "report.json"
            rc = vmb.main(
                [
                    "--phase",
                    f"quick={sys.executable} -c 'import time; time.sleep(0.15)'",
                    "--max-rss-gib",
                    "7.2",
                    "--sample-interval-ms",
                    "50",
                    "--no-include-daemons",
                    "--json-out",
                    str(json_out),
                ]
            )
            self.assertEqual(rc, 0)
            payload = json.loads(json_out.read_text(encoding="utf-8"))
            self.assertTrue(payload["passed"])
            self.assertEqual(len(payload["phases"]), 1)
            self.assertEqual(payload["phases"][0]["name"], "quick")
            self.assertGreaterEqual(payload["phases"][0]["sample_count"], 1)

    def test_main_rejects_invalid_budget(self) -> None:
        self.assertEqual(vmb.main(["--max-rss-gib", "0"]), 2)
        self.assertEqual(vmb.main(["--sample-interval-ms", "0"]), 2)


if __name__ == "__main__":
    unittest.main()
