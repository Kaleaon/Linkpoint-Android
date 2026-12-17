#!/usr/bin/env python3
"""Unit tests for tools/ci/measure_gradle_memory.py."""

from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile
import unittest

CI_DIR = Path(__file__).resolve().parent
if str(CI_DIR) not in sys.path:
    sys.path.insert(0, str(CI_DIR))

import measure_gradle_memory as mgm  # noqa: E402


class TestParsers(unittest.TestCase):
    def test_parse_proc_status_extracts_rss_swap_ppid_name(self) -> None:
        sample = (
            "Name:\tjava\n"
            "State:\tS (sleeping)\n"
            "Pid:\t4242\n"
            "PPid:\t1\n"
            "VmSize:\t6291456 kB\n"
            "VmHWM:\t2621440 kB\n"
            "VmRSS:\t2097152 kB\n"
            "VmSwap:\t131072 kB\n"
        )
        parsed = mgm.parse_proc_status(sample)
        self.assertEqual(parsed["Name"], "java")
        self.assertEqual(parsed["Pid"], 4242)
        self.assertEqual(parsed["PPid"], 1)
        self.assertEqual(parsed["VmRSS"], 2 * mgm.BYTES_PER_GIB)
        self.assertEqual(parsed["VmHWM"], 2560 * mgm.BYTES_PER_MIB)
        self.assertEqual(parsed["VmSwap"], 128 * mgm.BYTES_PER_MIB)

    def test_parse_meminfo_extracts_total_available_and_swap(self) -> None:
        sample = (
            "MemTotal:        8192000 kB\n"
            "MemFree:         5000000 kB\n"
            "MemAvailable:    6500000 kB\n"
            "SwapTotal:       4096000 kB\n"
            "SwapFree:        3900000 kB\n"
        )
        info = mgm.parse_meminfo(sample)
        self.assertEqual(info.mem_total_bytes, 8192000 * 1024)
        self.assertEqual(info.mem_available_bytes, 6500000 * 1024)
        self.assertEqual(info.swap_total_bytes, 4096000 * 1024)
        self.assertEqual(info.swap_free_bytes, 3900000 * 1024)

    def test_parse_cgroup_int_handles_numbers_max_and_invalid(self) -> None:
        self.assertEqual(mgm.parse_cgroup_int("8589934592\n"), 8589934592)
        self.assertIsNone(mgm.parse_cgroup_int("max\n"))
        self.assertIsNone(mgm.parse_cgroup_int("MAX"))
        self.assertIsNone(mgm.parse_cgroup_int(""))
        self.assertIsNone(mgm.parse_cgroup_int("not-a-number"))
        self.assertIsNone(mgm.parse_cgroup_int("-5"))

    def test_parse_time_v_max_rss_bytes(self) -> None:
        stderr = (
            "\tCommand being timed: \"./gradlew :app:lintDebug\"\n"
            "\tUser time (seconds): 142.31\n"
            "\tMaximum resident set size (kbytes): 3670016\n"
            "\tExit status: 0\n"
        )
        self.assertEqual(mgm.parse_time_v_max_rss_bytes(stderr), 3670016 * 1024)
        self.assertIsNone(mgm.parse_time_v_max_rss_bytes("no memory stats here"))

    def test_parse_ps_output_and_role_classification(self) -> None:
        ps_text = (
            "  100     1 1536000 java java -Xmx3584m org.gradle.launcher.daemon.bootstrap.GradleDaemon 9.9.3\n"
            "  101     1 2048000 java java -Xmx4g org.jetbrains.kotlin.daemon.KotlinCompileDaemon --port 1234\n"
            "  102   100  768000 java java -Xmx2g worker.org.gradle.process.internal.worker.GradleWorkerMain 'Gradle Test Executor 1'\n"
            "  malformed line\n"
            "  103   100   12000 aapt2 /opt/android-sdk/build-tools/37.0.0/aapt2 daemon\n"
            "  104     1   96000 java /usr/lib/jvm/java-21/bin/java -Xmx64m -Dorg.gradle.appname=gradlew -jar /app/gradle/wrapper/gradle-wrapper.jar :app:lintDebug\n"
        )
        procs = mgm.parse_ps_output(ps_text)
        self.assertEqual(len(procs), 5)
        self.assertEqual(procs[0].role, "gradle-daemon")
        self.assertEqual(procs[0].rss_bytes, 1536000 * 1024)
        self.assertEqual(procs[1].role, "kotlin-daemon")
        self.assertEqual(procs[2].role, "gradle-worker")
        self.assertEqual(procs[3].role, "aapt2")
        self.assertEqual(procs[4].role, "gradle-wrapper")

    def test_read_cgroup_memory_v2_and_v1(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # cgroup v2 via /proc/self/cgroup subpath
            sub = root / "user.slice" / "job1"
            sub.mkdir(parents=True)
            (sub / "memory.current").write_text("2147483648\n", encoding="utf-8")
            (sub / "memory.peak").write_text("5368709120\n", encoding="utf-8")
            (sub / "memory.max").write_text("8589934592\n", encoding="utf-8")
            self_cg = root / "self_cgroup"
            self_cg.write_text("0::/user.slice/job1\n", encoding="utf-8")

            info = mgm.read_cgroup_memory(cgroup_root=root, proc_self_cgroup=self_cg)
            self.assertIsNotNone(info)
            assert info is not None
            self.assertEqual(info.version, "v2")
            self.assertEqual(info.current_bytes, 2 * mgm.BYTES_PER_GIB)
            self.assertEqual(info.peak_bytes, 5 * mgm.BYTES_PER_GIB)
            self.assertEqual(info.limit_bytes, 8 * mgm.BYTES_PER_GIB)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            v1_mem = root / "memory"
            v1_mem.mkdir(parents=True)
            (v1_mem / "memory.usage_in_bytes").write_text("1073741824\n", encoding="utf-8")
            (v1_mem / "memory.max_usage_in_bytes").write_text("4294967296\n", encoding="utf-8")
            (v1_mem / "memory.limit_in_bytes").write_text("8589934592\n", encoding="utf-8")
            missing_self = root / "missing_cgroup"

            info = mgm.read_cgroup_memory(cgroup_root=root, proc_self_cgroup=missing_self)
            self.assertIsNotNone(info)
            assert info is not None
            self.assertEqual(info.version, "v1")
            self.assertEqual(info.current_bytes, 1 * mgm.BYTES_PER_GIB)
            self.assertEqual(info.peak_bytes, 4 * mgm.BYTES_PER_GIB)
            self.assertEqual(info.limit_bytes, 8 * mgm.BYTES_PER_GIB)

    def test_parse_phase_spec(self) -> None:
        self.assertEqual(
            mgm.parse_phase_spec("compile=:app:compileDebugKotlin,:app:compileDebugUnitTestKotlin"),
            ("compile", (":app:compileDebugKotlin", ":app:compileDebugUnitTestKotlin")),
        )
        with self.assertRaises(ValueError):
            mgm.parse_phase_spec("no-equals-sign")
        with self.assertRaises(ValueError):
            mgm.parse_phase_spec("compile=")


class TestSelectionAndReporting(unittest.TestCase):
    def test_select_relevant_processes_includes_descendants_and_detached_daemons(self) -> None:
        procs = [
            mgm.ProcessSample(10, 1, 50 * mgm.BYTES_PER_MIB, 0, "bash", "./gradlew :app:lintDebug", "gradle-wrapper"),
            mgm.ProcessSample(11, 10, 100 * mgm.BYTES_PER_MIB, 0, "java", "GradleWrapperMain", "gradle-wrapper"),
            mgm.ProcessSample(20, 1, 2000 * mgm.BYTES_PER_MIB, 10 * mgm.BYTES_PER_MIB, "java", "GradleDaemon 9.9.3", "gradle-daemon"),
            mgm.ProcessSample(21, 1, 2500 * mgm.BYTES_PER_MIB, 20 * mgm.BYTES_PER_MIB, "java", "KotlinCompileDaemon", "kotlin-daemon"),
            mgm.ProcessSample(30, 1, 500 * mgm.BYTES_PER_MIB, 0, "python3", "unrelated_server.py", "python3"),
            mgm.ProcessSample(40, 1, 20 * mgm.BYTES_PER_MIB, 0, "python3", "python3 tools/ci/measure_gradle_memory.py", "python3"),
        ]
        selected = mgm.select_relevant_processes(procs, root_pid=10, include_gradle_daemons=True)
        selected_pids = {p.pid for p in selected}
        self.assertEqual(selected_pids, {10, 11, 20, 21})

        # Without include_gradle_daemons, only the spawned process tree is selected.
        tree_only = mgm.select_relevant_processes(procs, root_pid=10, include_gradle_daemons=False)
        self.assertEqual({p.pid for p in tree_only}, {10, 11})

    def test_verification_report_budget_pass_and_fail(self) -> None:
        phase_ok = mgm.PhaseResult(
            name="compile",
            command=("./gradlew", ":app:compileDebugKotlin"),
            exit_code=0,
            duration_seconds=30.0,
            samples=120,
            peak_rss_bytes=int(4.5 * mgm.BYTES_PER_GIB),
            peak_swap_bytes=0,
            peak_rss_plus_swap_bytes=int(4.5 * mgm.BYTES_PER_GIB),
            peak_cgroup_current_bytes=int(4.8 * mgm.BYTES_PER_GIB),
            peak_cgroup_peak_bytes=int(5.0 * mgm.BYTES_PER_GIB),
            peak_processes=(),
        )
        phase_over = mgm.PhaseResult(
            name="test",
            command=("./gradlew", ":app:testDebugUnitTest"),
            exit_code=0,
            duration_seconds=45.0,
            samples=180,
            peak_rss_bytes=int(7.6 * mgm.BYTES_PER_GIB),
            peak_swap_bytes=256 * mgm.BYTES_PER_MIB,
            peak_rss_plus_swap_bytes=int(7.85 * mgm.BYTES_PER_GIB),
            peak_cgroup_current_bytes=None,
            peak_cgroup_peak_bytes=None,
            peak_processes=(),
        )

        ok_report = mgm.build_verification_report([phase_ok], budget_gib=7.2)
        self.assertTrue(ok_report.all_phases_passed)
        self.assertTrue(ok_report.within_budget)
        self.assertGreater(ok_report.headroom_bytes, 0)
        self.assertIn("[OK,", mgm.format_report(ok_report))

        over_report = mgm.build_verification_report([phase_ok, phase_over], budget_gib=7.2)
        self.assertTrue(over_report.all_phases_passed)
        self.assertFalse(over_report.within_budget)
        self.assertLess(over_report.headroom_bytes, 0)
        self.assertIn("[EXCEEDED,", mgm.format_report(over_report))

        parsed_json = json.loads(mgm.report_to_json(over_report))
        self.assertFalse(parsed_json["within_budget"])
        self.assertEqual(len(parsed_json["phases"]), 2)

    def test_end_to_end_cli_with_custom_command_and_json_out(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            json_path = Path(tmp) / "report.json"
            exit_code = mgm.main(
                [
                    "--quiet",
                    "--interval",
                    "0.05",
                    "--budget-gib",
                    "7.2",
                    "--enforce-budget",
                    "--no-include-gradle-daemons",
                    "--json-out",
                    str(json_path),
                    "--cmd",
                    sys.executable,
                    "-c",
                    "import time; buf = bytearray(4 * 1024 * 1024); time.sleep(0.15)",
                ]
            )
            self.assertEqual(exit_code, 0)
            self.assertTrue(json_path.is_file())
            payload = json.loads(json_path.read_text(encoding="utf-8"))
            self.assertTrue(payload["all_phases_passed"])
            self.assertTrue(payload["within_budget"])
            self.assertGreater(payload["overall_peak_rss_bytes"], 0)
            self.assertEqual(payload["phases"][0]["name"], "custom")


if __name__ == "__main__":
    unittest.main()
