#!/usr/bin/env python3
"""Unit tests for tools/ci/run_gmd_slices.py."""

from __future__ import annotations

import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_gmd_slices as runner  # noqa: E402


def _write_executable(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    path.chmod(0o755)


class RunGmdSlicesTest(unittest.TestCase):
    def test_parse_slice_spec_validates_format_and_path_traversal(self) -> None:
        self.assertEqual(
            runner.parse_slice_spec("filament=app.linkpoint.viewer.Foo#bar"),
            ("filament", "app.linkpoint.viewer.Foo#bar"),
        )
        for bad in ("noequals", "=Class", "unit=", "../escape=Class", "a/b=Class"):
            with self.subTest(raw=bad):
                with self.assertRaises(ValueError):
                    runner.parse_slice_spec(bad)

    def test_failing_slice_captures_logcat_splits_logs_rehydrates_and_returns_rc(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            args_log = tmp_path / "gradlew-args.jsonl"
            collector_pid_log = tmp_path / "collector-pids.txt"

            fake_adb = tmp_path / "fake_adb"
            _write_executable(
                fake_adb,
                "#!/usr/bin/env python3\n"
                "import sys, time\n"
                "args = sys.argv[1:]\n"
                "if args == ['devices']:\n"
                "    print('List of devices attached')\n"
                "    print('emulator-5554\\tdevice')\n"
                "    sys.exit(0)\n"
                "if len(args) >= 6 and args[0] == '-s' and args[2] == 'logcat' and args[3] == '-b':\n"
                "    buf = args[4]\n"
                "    if buf == 'crash':\n"
                "        print('12-30 05:40:21.500  1234  1234 F DEBUG   : signal 6 (SIGABRT) in libfilament-jni.so', flush=True)\n"
                "    elif buf == 'events':\n"
                "        print('12-30 05:40:21.460   600   700 I am_proc_died: [0,1234,app.linkpoint.viewer,0,1]', flush=True)\n"
                "    while True:\n"
                "        time.sleep(0.05)\n"
                "sys.exit(1)\n",
            )

            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import json, os, shutil, sys, time\n"
                "from pathlib import Path\n"
                f"args_log = Path({str(args_log)!r})\n"
                "with args_log.open('a', encoding='utf-8') as fh:\n"
                "    fh.write(json.dumps(sys.argv[1:]) + '\\n')\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    print('STUB_GMD_SETUP_OK', flush=True)\n"
                "    sys.exit(0)\n"
                "slice_name = 'unit'\n"
                "if 'filamentTest' in joined:\n"
                "    slice_name = 'filament'\n"
                "elif 'glesTest' in joined:\n"
                "    slice_name = 'gles'\n"
                "# Wait deterministically for background logcat collector to flush crash/events buffers.\n"
                "diag_dir = Path(f'build/reports/thermal-stability-slices/{slice_name}/diagnostics')\n"
                "crash_f = diag_dir / 'logcat-crash.txt'\n"
                "events_f = diag_dir / 'logcat-events.txt'\n"
                "deadline = time.monotonic() + 5.0\n"
                "while time.monotonic() < deadline:\n"
                "    if crash_f.is_file() and events_f.is_file() and crash_f.stat().st_size > 0 and events_f.stat().st_size > 0:\n"
                "        break\n"
                "    time.sleep(0.05)\n"
                "junit_dir = Path('app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd')\n"
                "html_dir = Path('app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd')\n"
                "addl_dir = Path('app/build/outputs/managed_device_android_test_additional_output')\n"
                "for d in (junit_dir, html_dir, addl_dir):\n"
                "    if d.exists():\n"
                "        shutil.rmtree(d)\n"
                "    d.mkdir(parents=True, exist_ok=True)\n"
                "(junit_dir / f'TEST-{slice_name}.xml').write_text(f'<testsuite name=\"{slice_name}\"/>\\n', encoding='utf-8')\n"
                "(html_dir / f'{slice_name}.html').write_text(f'<html>{slice_name}</html>\\n', encoding='utf-8')\n"
                "(addl_dir / f'{slice_name}.json').write_text(json.dumps({'slice': slice_name}) + '\\n', encoding='utf-8')\n"
                "if slice_name == 'filament':\n"
                "    print('* What went wrong:', flush=True)\n"
                "    print(\"Execution failed for task ':app:pixel6Api34AtdDebugAndroidTest'.\", flush=True)\n"
                "    print(\"> Instrumentation run failed due to 'Process crashed.'\", flush=True)\n"
                "    sys.exit(137)\n"
                "print(f'STUB_SLICE_OK={slice_name}', flush=True)\n"
                "sys.exit(0)\n",
            )

            logcat_script = Path(__file__).resolve().parent / "capture_gmd_logcat_diagnostics.py"
            wrapper_logcat = tmp_path / "wrap_logcat.py"
            _write_executable(
                wrapper_logcat,
                "#!/usr/bin/env python3\n"
                "import os, sys\n"
                "from pathlib import Path\n"
                f"Path({str(collector_pid_log)!r}).open('a', encoding='utf-8').write(str(os.getpid()) + '\\n')\n"
                f"sys.path.insert(0, {str(logcat_script.parent)!r})\n"
                "import capture_gmd_logcat_diagnostics as diag\n"
                "raise SystemExit(diag.main(['--poll-interval', '0.05', *sys.argv[1:]]))\n",
            )

            old_cwd = Path.cwd()
            os.chdir(tmp_path)
            try:
                rc = runner.main(
                    [
                        "--suite",
                        "thermal-stability",
                        "--gradlew",
                        str(stub_gradlew),
                        "--logcat-script",
                        str(wrapper_logcat),
                        "--adb",
                        str(fake_adb),
                        "--extra-gradle-arg=-Pandroid.testInstrumentationRunnerArguments.linkpoint.baselineCaptureMode=true",
                        "--slice",
                        "unit=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#unitTest",
                        "--slice",
                        "filament=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#filamentTest",
                        "--slice",
                        "gles=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#glesTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 137)

            # Verify every Gradle invocation preserved all required guardrail flags.
            invocations = [
                json.loads(line)
                for line in args_log.read_text(encoding="utf-8").splitlines()
                if line.strip()
            ]
            self.assertEqual(len(invocations), 4)  # setup + 3 slices
            for inv in invocations:
                for required_flag in (
                    "--dependency-verification=strict",
                    "--build-cache",
                    "-Dorg.gradle.unsafe.isolated-projects=false",
                    "--no-configuration-cache",
                    "--no-daemon",
                ):
                    self.assertIn(required_flag, inv)

            # Verify background logcat collectors were all terminated cleanly.
            pids = [
                int(line.strip())
                for line in collector_pid_log.read_text(encoding="utf-8").splitlines()
                if line.strip()
            ]
            self.assertEqual(len(pids), 3)
            for pid in pids:
                with self.assertRaises(ProcessLookupError):
                    os.kill(pid, 0)

            # Verify per-slice gradle.log, diagnostics/logcat-{crash,events}.txt, and slice-result.json.
            filament_dir = tmp_path / "build/reports/thermal-stability-slices/filament"
            self.assertTrue((filament_dir / "gradle.log").is_file())
            self.assertIn("Process crashed.", (filament_dir / "gradle.log").read_text(encoding="utf-8"))
            self.assertIn(
                "SIGABRT",
                (filament_dir / "diagnostics/logcat-crash.txt").read_text(encoding="utf-8"),
            )
            self.assertIn(
                "am_proc_died",
                (filament_dir / "diagnostics/logcat-events.txt").read_text(encoding="utf-8"),
            )
            filament_meta = json.loads((filament_dir / "slice-result.json").read_text(encoding="utf-8"))
            self.assertEqual(filament_meta["exitCode"], 137)

            combined_log = (tmp_path / "build/reports/thermal-stability-gradle.log").read_text(encoding="utf-8")
            self.assertIn("STUB_GMD_SETUP_OK", combined_log)
            self.assertIn("Process crashed.", combined_log)
            self.assertIn("STUB_SLICE_OK=gles", combined_log)

            # Verify canonical AGP directories were rehydrated for all slices.
            for slice_name in ("unit", "filament", "gles"):
                self.assertTrue(
                    (
                        tmp_path
                        / "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd"
                        / slice_name
                        / f"TEST-{slice_name}.xml"
                    ).is_file()
                )
                self.assertTrue(
                    (
                        tmp_path
                        / "app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd"
                        / slice_name
                        / f"{slice_name}.html"
                    ).is_file()
                )
                self.assertTrue(
                    (
                        tmp_path
                        / "app/build/outputs/managed_device_android_test_additional_output"
                        / slice_name
                        / f"{slice_name}.json"
                    ).is_file()
                )

    def test_setup_failure_invokes_reinstall_script_and_retries_setup(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            state_file = tmp_path / "setup-attempts.txt"
            reinstall_marker = tmp_path / "reinstall-called.txt"

            stub_reinstall = tmp_path / "reinstall.sh"
            _write_executable(
                stub_reinstall,
                "#!/usr/bin/env bash\n"
                "set -euo pipefail\n"
                f"echo \"$1\" > {str(reinstall_marker)!r}\n"
                'echo "STUB_REINSTALL_OK"\n',
            )

            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import sys\n"
                "from pathlib import Path\n"
                f"state = Path({str(state_file)!r})\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    count = int(state.read_text()) if state.is_file() else 0\n"
                "    count += 1\n"
                "    state.write_text(str(count))\n"
                "    if count == 1:\n"
                "        print('STUB_GMD_SETUP_FIRST_FAIL', flush=True)\n"
                "        sys.exit(1)\n"
                "    print('STUB_GMD_SETUP_RETRY_OK', flush=True)\n"
                "    sys.exit(0)\n"
                "print('STUB_SLICE_OK', flush=True)\n"
                "sys.exit(0)\n",
            )

            old_cwd = Path.cwd()
            os.chdir(tmp_path)
            try:
                rc = runner.main(
                    [
                        "--suite",
                        "thermal-stability",
                        "--gradlew",
                        str(stub_gradlew),
                        "--reinstall-script",
                        str(stub_reinstall),
                        "--logcat-script",
                        str(tmp_path / "nonexistent-logcat.py"),
                        "--slice",
                        "unit=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#unitTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 0)
            self.assertEqual(state_file.read_text(encoding="utf-8").strip(), "2")
            self.assertEqual(reinstall_marker.read_text(encoding="utf-8").strip(), "thermal-stability")
            combined_log = (tmp_path / "build/reports/thermal-stability-gradle.log").read_text(encoding="utf-8")
            self.assertIn("STUB_GMD_SETUP_FIRST_FAIL", combined_log)
            self.assertIn("STUB_REINSTALL_OK", combined_log)
            self.assertIn("STUB_GMD_SETUP_RETRY_OK", combined_log)


if __name__ == "__main__":
    unittest.main()
