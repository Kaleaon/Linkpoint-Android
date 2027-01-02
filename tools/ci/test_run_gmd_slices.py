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

    def test_pre_slice_cleanup_prevents_stale_and_prior_slice_contamination(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            junit_dir = tmp_path / "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd"
            html_dir = tmp_path / "app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd"
            addl_dir = tmp_path / "app/build/outputs/managed_device_android_test_additional_output"
            for directory, filename in (
                (junit_dir, "TEST-stale.xml"),
                (html_dir, "stale.html"),
                (addl_dir, "stale.json"),
            ):
                directory.mkdir(parents=True, exist_ok=True)
                (directory / filename).write_text("stale\n", encoding="utf-8")

            observed_before_slice = tmp_path / "observed-before-slice.jsonl"
            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import json, sys\n"
                "from pathlib import Path\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    sys.exit(0)\n"
                "junit_dir = Path('app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd')\n"
                "html_dir = Path('app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd')\n"
                "addl_dir = Path('app/build/outputs/managed_device_android_test_additional_output')\n"
                "slice_name = 'unit' if 'unitTest' in joined else 'filament'\n"
                "existing = {\n"
                "    'slice': slice_name,\n"
                "    'junit': sorted(p.name for p in junit_dir.rglob('*') if p.is_file()),\n"
                "    'html': sorted(p.name for p in html_dir.rglob('*') if p.is_file()),\n"
                "    'additional': sorted(p.name for p in addl_dir.rglob('*') if p.is_file()),\n"
                "}\n"
                f"with Path({str(observed_before_slice)!r}).open('a', encoding='utf-8') as fh:\n"
                "    fh.write(json.dumps(existing) + '\\n')\n"
                "if slice_name == 'unit':\n"
                "    (junit_dir / 'TEST-unit.xml').write_text('<testsuite name=\"unit\"/>\\n', encoding='utf-8')\n"
                "    (html_dir / 'unit.html').write_text('<html>unit</html>\\n', encoding='utf-8')\n"
                "    (addl_dir / 'unit.json').write_text('{\"slice\": \"unit\"}\\n', encoding='utf-8')\n"
                "    sys.exit(0)\n"
                "# filament crashes before writing any AGP outputs.\n"
                "sys.exit(137)\n",
            )

            old_cwd = Path.cwd()
            os.chdir(tmp_path)
            try:
                rc = runner.main(
                    [
                        "--suite",
                        "pss-soak",
                        "--gradlew",
                        str(stub_gradlew),
                        "--logcat-script",
                        str(tmp_path / "nonexistent-logcat.py"),
                        "--zero-xml-retries",
                        "0",
                        "--slice",
                        "unit=app.linkpoint.viewer.MultiTeleportPssSoakInstrumentationTest#unitTest",
                        "--slice",
                        "filament=app.linkpoint.viewer.MultiTeleportPssSoakInstrumentationTest#filamentTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 137)
            observations = [
                json.loads(line)
                for line in observed_before_slice.read_text(encoding="utf-8").splitlines()
                if line.strip()
            ]
            self.assertEqual(len(observations), 2)
            for obs in observations:
                self.assertEqual(obs["junit"], [])
                self.assertEqual(obs["html"], [])
                self.assertEqual(obs["additional"], [])

            filament_slice_dir = tmp_path / "build/reports/pss-soak-slices/filament"
            self.assertEqual(list((filament_slice_dir / "junit").rglob("*")), [])
            self.assertEqual(list((filament_slice_dir / "html").rglob("*")), [])
            self.assertEqual(list((filament_slice_dir / "additional").rglob("*")), [])
            filament_meta = json.loads((filament_slice_dir / "slice-result.json").read_text(encoding="utf-8"))
            self.assertEqual(filament_meta["exitCode"], 137)
            self.assertEqual(filament_meta["attempts"], 1)
            self.assertEqual(filament_meta["junitXmlCount"], 0)

            unit_meta = json.loads(
                (tmp_path / "build/reports/pss-soak-slices/unit/slice-result.json").read_text(encoding="utf-8")
            )
            self.assertEqual(unit_meta["exitCode"], 0)
            self.assertEqual(unit_meta["attempts"], 1)
            self.assertEqual(unit_meta["junitXmlCount"], 1)

    def test_logcat_collector_forwards_capture_tombstones_flag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            collector_args_log = tmp_path / "collector-args.jsonl"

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
                "        print('12-30 05:40:21.500  1234  1234 F DEBUG   : signal 11 (SIGSEGV)', flush=True)\n"
                "    while True:\n"
                "        time.sleep(0.05)\n"
                "if len(args) >= 4 and args[0] == '-s' and args[2] == 'shell':\n"
                "    if 'SYSTEM_TOMBSTONE' in args:\n"
                "        print('Build fingerprint: fake-tombstone-backtrace', flush=True)\n"
                "        sys.exit(0)\n"
                "    print('tombstone_00', flush=True)\n"
                "    sys.exit(0)\n"
                "sys.exit(1)\n",
            )

            logcat_script = Path(__file__).resolve().parent / "capture_gmd_logcat_diagnostics.py"
            wrapper_logcat = tmp_path / "wrap_logcat.py"
            _write_executable(
                wrapper_logcat,
                "#!/usr/bin/env python3\n"
                "import json, sys\n"
                "from pathlib import Path\n"
                f"with Path({str(collector_args_log)!r}).open('a', encoding='utf-8') as fh:\n"
                "    fh.write(json.dumps(sys.argv[1:]) + '\\n')\n"
                f"sys.path.insert(0, {str(logcat_script.parent)!r})\n"
                "import capture_gmd_logcat_diagnostics as diag\n"
                "raise SystemExit(diag.main(['--poll-interval', '0.05', *sys.argv[1:]]))\n",
            )

            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import sys, time\n"
                "from pathlib import Path\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    sys.exit(0)\n"
                "tombstones_f = Path('build/reports/pss-soak-slices/filament/diagnostics/tombstones.txt')\n"
                "deadline = time.monotonic() + 5.0\n"
                "while time.monotonic() < deadline:\n"
                "    if tombstones_f.is_file() and tombstones_f.stat().st_size > 0:\n"
                "        break\n"
                "    time.sleep(0.05)\n"
                "junit_dir = Path('app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd')\n"
                "junit_dir.mkdir(parents=True, exist_ok=True)\n"
                "(junit_dir / 'TEST-filament.xml').write_text('<testsuite name=\"filament\"/>\\n', encoding='utf-8')\n"
                "sys.exit(0)\n",
            )

            old_cwd = Path.cwd()
            os.chdir(tmp_path)
            try:
                rc = runner.main(
                    [
                        "--suite",
                        "pss-soak",
                        "--gradlew",
                        str(stub_gradlew),
                        "--logcat-script",
                        str(wrapper_logcat),
                        "--adb",
                        str(fake_adb),
                        "--slice",
                        "filament=app.linkpoint.viewer.MultiTeleportPssSoakInstrumentationTest#filamentTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 0)
            recorded_args = [
                json.loads(line)
                for line in collector_args_log.read_text(encoding="utf-8").splitlines()
                if line.strip()
            ]
            self.assertEqual(len(recorded_args), 1)
            self.assertIn("--capture-tombstones", recorded_args[0])
            tombstones_path = tmp_path / "build/reports/pss-soak-slices/filament/diagnostics/tombstones.txt"
            self.assertTrue(tombstones_path.is_file())
            self.assertIn("fake-tombstone-backtrace", tombstones_path.read_text(encoding="utf-8"))

    def test_zero_xml_retry_recovers_and_archives_failed_attempt_diagnostics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            attempt_counter = tmp_path / "attempts.txt"

            stub_logcat = tmp_path / "stub_logcat.py"
            _write_executable(
                stub_logcat,
                "#!/usr/bin/env python3\n"
                "import sys, time\n"
                "from pathlib import Path\n"
                "args = sys.argv[1:]\n"
                "out_dir = Path(args[args.index('--output-dir') + 1])\n"
                "out_dir.mkdir(parents=True, exist_ok=True)\n"
                f"counter_path = Path({str(attempt_counter)!r})\n"
                "attempt_num = int(counter_path.read_text()) if counter_path.is_file() else 0\n"
                "(out_dir / 'logcat-crash.txt').write_text(f'crash-marker-before-attempt-{attempt_num + 1}\\n', encoding='utf-8')\n"
                "while True:\n"
                "    time.sleep(0.05)\n",
            )

            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import sys, time\n"
                "from pathlib import Path\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    sys.exit(0)\n"
                f"counter_path = Path({str(attempt_counter)!r})\n"
                "count = int(counter_path.read_text()) if counter_path.is_file() else 0\n"
                "count += 1\n"
                "counter_path.write_text(str(count), encoding='utf-8')\n"
                "diag_file = Path('build/reports/pss-soak-slices/filament/diagnostics/logcat-crash.txt')\n"
                "deadline = time.monotonic() + 3.0\n"
                "while time.monotonic() < deadline and not diag_file.is_file():\n"
                "    time.sleep(0.05)\n"
                "junit_dir = Path('app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd')\n"
                "addl_dir = Path('app/build/outputs/managed_device_android_test_additional_output')\n"
                "if count == 1:\n"
                "    (addl_dir / 'progress.txt').write_text('teleport-cycle-3\\n', encoding='utf-8')\n"
                "    print('TRANSIENT_ZERO_XML_CRASH_ATTEMPT_1', flush=True)\n"
                "    sys.exit(137)\n"
                "(junit_dir / 'TEST-filament.xml').write_text('<testsuite name=\"filament\"/>\\n', encoding='utf-8')\n"
                "(addl_dir / 'soak-report.json').write_text('{\"ok\": true}\\n', encoding='utf-8')\n"
                "print('RECOVERED_ATTEMPT_2', flush=True)\n"
                "sys.exit(0)\n",
            )

            old_cwd = Path.cwd()
            os.chdir(tmp_path)
            try:
                rc = runner.main(
                    [
                        "--suite",
                        "pss-soak",
                        "--gradlew",
                        str(stub_gradlew),
                        "--logcat-script",
                        str(stub_logcat),
                        "--slice",
                        "filament=app.linkpoint.viewer.MultiTeleportPssSoakInstrumentationTest#filamentTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 0)
            self.assertEqual(attempt_counter.read_text(encoding="utf-8").strip(), "2")

            slice_dir = tmp_path / "build/reports/pss-soak-slices/filament"
            meta = json.loads((slice_dir / "slice-result.json").read_text(encoding="utf-8"))
            self.assertEqual(meta["exitCode"], 0)
            self.assertEqual(meta["attempts"], 2)
            self.assertEqual(meta["junitXmlCount"], 1)

            # Attempt 1 logs, diagnostics, and progress marker must be archived under attempt-1/.
            attempt1_dir = slice_dir / "attempt-1"
            self.assertTrue((attempt1_dir / "gradle.log").is_file())
            self.assertIn("TRANSIENT_ZERO_XML_CRASH_ATTEMPT_1", (attempt1_dir / "gradle.log").read_text(encoding="utf-8"))
            self.assertTrue((attempt1_dir / "diagnostics/logcat-crash.txt").is_file())
            self.assertIn("teleport-cycle-3", (attempt1_dir / "additional/progress.txt").read_text(encoding="utf-8"))

            # Final slice directory and rehydrated AGP paths must reflect attempt 2 cleanly.
            self.assertIn("RECOVERED_ATTEMPT_2", (slice_dir / "gradle.log").read_text(encoding="utf-8"))
            self.assertFalse((slice_dir / "additional/progress.txt").exists())
            self.assertTrue((slice_dir / "additional/soak-report.json").is_file())
            self.assertTrue(
                (
                    tmp_path
                    / "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd/filament/TEST-filament.xml"
                ).is_file()
            )

    def test_zero_xml_retry_exhaustion_preserves_attempts_and_returns_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            attempt_counter = tmp_path / "attempts.txt"

            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import sys\n"
                "from pathlib import Path\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    sys.exit(0)\n"
                f"counter_path = Path({str(attempt_counter)!r})\n"
                "count = int(counter_path.read_text()) if counter_path.is_file() else 0\n"
                "count += 1\n"
                "counter_path.write_text(str(count), encoding='utf-8')\n"
                "print(f'PERSISTENT_ZERO_XML_CRASH_{count}', flush=True)\n"
                "sys.exit(1)\n",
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
                        str(tmp_path / "nonexistent-logcat.py"),
                        "--zero-xml-retries",
                        "1",
                        "--slice",
                        "filament=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#filamentTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 1)
            self.assertEqual(attempt_counter.read_text(encoding="utf-8").strip(), "2")

            slice_dir = tmp_path / "build/reports/thermal-stability-slices/filament"
            meta = json.loads((slice_dir / "slice-result.json").read_text(encoding="utf-8"))
            self.assertEqual(meta["exitCode"], 1)
            self.assertEqual(meta["attempts"], 2)
            self.assertEqual(meta["junitXmlCount"], 0)
            self.assertIn(
                "PERSISTENT_ZERO_XML_CRASH_1",
                (slice_dir / "attempt-1/gradle.log").read_text(encoding="utf-8"),
            )
            self.assertIn(
                "PERSISTENT_ZERO_XML_CRASH_2",
                (slice_dir / "gradle.log").read_text(encoding="utf-8"),
            )

    def test_nonzero_exit_with_junit_xml_failure_does_not_retry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            attempt_counter = tmp_path / "attempts.txt"

            stub_gradlew = tmp_path / "gradlew"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import sys\n"
                "from pathlib import Path\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    sys.exit(0)\n"
                f"counter_path = Path({str(attempt_counter)!r})\n"
                "count = int(counter_path.read_text()) if counter_path.is_file() else 0\n"
                "count += 1\n"
                "counter_path.write_text(str(count), encoding='utf-8')\n"
                "junit_dir = Path('app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd')\n"
                "junit_dir.mkdir(parents=True, exist_ok=True)\n"
                "(junit_dir / 'TEST-filament.xml').write_text(\n"
                "    '<testsuite name=\"filament\" tests=\"1\" failures=\"1\">'\n"
                "    '<testcase name=\"filamentTest\"><failure message=\"assertion failed\"/></testcase>'\n"
                "    '</testsuite>\\n',\n"
                "    encoding='utf-8',\n"
                ")\n"
                "print('ASSERTION_REGRESSION', flush=True)\n"
                "sys.exit(1)\n",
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
                        str(tmp_path / "nonexistent-logcat.py"),
                        "--zero-xml-retries",
                        "2",
                        "--slice",
                        "filament=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#filamentTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 1)
            self.assertEqual(attempt_counter.read_text(encoding="utf-8").strip(), "1")

            slice_dir = tmp_path / "build/reports/thermal-stability-slices/filament"
            self.assertFalse((slice_dir / "attempt-1").exists())
            meta = json.loads((slice_dir / "slice-result.json").read_text(encoding="utf-8"))
            self.assertEqual(meta["exitCode"], 1)
            self.assertEqual(meta["attempts"], 1)
            self.assertEqual(meta["junitXmlCount"], 1)

    def test_negative_zero_xml_retries_is_rejected(self) -> None:
        rc = runner.main(
            [
                "--suite",
                "pss-soak",
                "--zero-xml-retries",
                "-1",
                "--slice",
                "unit=app.linkpoint.viewer.Foo#bar",
            ]
        )
        self.assertEqual(rc, 2)

    def test_failed_slice_surfaces_progress_stages_and_tombstone_diagnostics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            stub_logcat = tmp_path / "stub_logcat.py"
            _write_executable(
                stub_logcat,
                "#!/usr/bin/env python3\n"
                "import argparse, signal, sys, time\n"
                "from pathlib import Path\n"
                "p = argparse.ArgumentParser()\n"
                "p.add_argument('--output-dir', required=True)\n"
                "p.add_argument('--buffers', default='crash,events')\n"
                "p.add_argument('--capture-tombstones', action='store_true')\n"
                "p.add_argument('--adb', default='adb')\n"
                "args, _ = p.parse_known_args()\n"
                "out = Path(args.output_dir)\n"
                "out.mkdir(parents=True, exist_ok=True)\n"
                "(out / 'logcat-crash.txt').write_text(\n"
                "    'F DEBUG   : signal 6 (SIGABRT) in libfilament-jni.so\\n', encoding='utf-8'\n"
                ")\n"
                "(out / 'tombstones.txt').write_text(\n"
                "    '=== dumpsys dropbox data_app_native_crash ===\\n#00 pc 000abc libfilament-jni.so\\n',\n"
                "    encoding='utf-8',\n"
                ")\n"
                "(out / 'logcat-events.txt').write_text(\n"
                "    'I am_proc_died: [0,4242,app.linkpoint.viewer,0,1]\\n', encoding='utf-8'\n"
                ")\n"
                "stop = False\n"
                "def _sig(_s, _f):\n"
                "    global stop\n"
                "    stop = True\n"
                "signal.signal(signal.SIGTERM, _sig)\n"
                "while not stop:\n"
                "    time.sleep(0.05)\n",
            )
            stub_gradlew = tmp_path / "gradlew"
            diag_ready_marker = tmp_path / "build/reports/thermal-stability-slices/filament/diagnostics/tombstones.txt"
            _write_executable(
                stub_gradlew,
                "#!/usr/bin/env python3\n"
                "import sys, time\n"
                "from pathlib import Path\n"
                "joined = ' '.join(sys.argv[1:])\n"
                "if ':app:pixel6Api34AtdSetup' in joined:\n"
                "    sys.exit(0)\n"
                f"diag_marker = Path({str(diag_ready_marker)!r})\n"
                "deadline = time.monotonic() + 3.0\n"
                "while time.monotonic() < deadline and not diag_marker.is_file():\n"
                "    time.sleep(0.02)\n"
                "add_dir = Path('app/build/outputs/managed_device_android_test_additional_output/debugAndroidTest/managedDevice/pixel6Api34Atd')\n"
                "add_dir.mkdir(parents=True, exist_ok=True)\n"
                "(add_dir / 'thermal-progress-filament.txt').write_text(\n"
                "    'activity-launched\\nphase-NOMINAL\\nteardown-destroy-renderers\\n',\n"
                "    encoding='utf-8',\n"
                ")\n"
                "print('INSTRUMENTATION_STATUS_CODE: -1', flush=True)\n"
                "sys.exit(1)\n",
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
                        str(stub_logcat),
                        "--zero-xml-retries",
                        "0",
                        "--slice",
                        "filament=app.linkpoint.viewer.ThermalStabilityInstrumentationTest#filamentTest",
                    ]
                )
            finally:
                os.chdir(old_cwd)

            self.assertEqual(rc, 1)
            slice_dir = tmp_path / "build/reports/thermal-stability-slices/filament"
            meta = json.loads((slice_dir / "slice-result.json").read_text(encoding="utf-8"))
            self.assertEqual(meta["lastStage"], "teardown-destroy-renderers")
            self.assertEqual(len(meta["progressStages"]), 1)
            self.assertIn("SIGABRT", "\n".join(meta["crashDiagnostics"]["crashLogTail"]))
            self.assertIn("data_app_native_crash", "\n".join(meta["crashDiagnostics"]["tombstoneTail"]))
            self.assertIn("am_proc_died", "\n".join(meta["crashDiagnostics"]["eventCrashLines"]))

            combined_log = (tmp_path / "build/reports/thermal-stability-gradle.log").read_text(encoding="utf-8")
            self.assertIn("last progress stage: teardown-destroy-renderers", combined_log)
            self.assertIn("data_app_native_crash", combined_log)
            self.assertIn("am_proc_died", combined_log)


if __name__ == "__main__":
    unittest.main()
