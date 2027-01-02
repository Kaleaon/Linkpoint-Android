#!/usr/bin/env python3
"""Unit tests for tools/ci/capture_gmd_logcat_diagnostics.py."""

from __future__ import annotations

import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import capture_gmd_logcat_diagnostics as diag  # noqa: E402


class CaptureGmdLogcatDiagnosticsTest(unittest.TestCase):
    def test_parse_online_devices_filters_offline_and_header_lines(self) -> None:
        raw = (
            "List of devices attached\n"
            "* daemon not running; starting now at tcp:5037\n"
            "* daemon started successfully\n"
            "emulator-5554\toffline\n"
            "emulator-5556\tdevice\n"
            "R5CT12345\tunauthorized\n"
            "R5CT67890\tdevice\n"
        )
        self.assertEqual(diag.parse_online_devices(raw), ["emulator-5556", "R5CT67890"])
        self.assertEqual(
            diag.select_target_serial(["R5CT67890", "emulator-5556"]),
            "emulator-5556",
        )
        self.assertEqual(diag.select_target_serial(["R5CT67890"]), "R5CT67890")
        self.assertIsNone(diag.select_target_serial([]))

    def test_captures_crash_and_events_buffers_and_terminates_cleanly_on_sigterm(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            fake_adb = tmp_path / "fake_adb"
            fake_adb.write_text(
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
                "        time.sleep(0.1)\n"
                "sys.exit(1)\n",
                encoding="utf-8",
            )
            fake_adb.chmod(0o755)

            out_dir = tmp_path / "diagnostics"
            script_path = Path(__file__).resolve().parent / "capture_gmd_logcat_diagnostics.py"
            proc = subprocess.Popen(
                [
                    sys.executable,
                    str(script_path),
                    "--output-dir",
                    str(out_dir),
                    "--adb",
                    str(fake_adb),
                    "--buffers",
                    "crash,events",
                    "--poll-interval",
                    "0.05",
                ],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            try:
                crash_file = out_dir / "logcat-crash.txt"
                events_file = out_dir / "logcat-events.txt"
                deadline = time.monotonic() + 5.0
                while time.monotonic() < deadline:
                    if (
                        crash_file.is_file()
                        and events_file.is_file()
                        and crash_file.stat().st_size > 0
                        and events_file.stat().st_size > 0
                    ):
                        break
                    time.sleep(0.05)

                proc.send_signal(signal.SIGTERM)
                stdout, stderr = proc.communicate(timeout=5.0)
                self.assertEqual(
                    proc.returncode,
                    0,
                    msg=f"Collector exited {proc.returncode}.\nstdout:\n{stdout}\nstderr:\n{stderr}",
                )
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=2.0)

            self.assertIn("SIGABRT", (out_dir / "logcat-crash.txt").read_text(encoding="utf-8"))
            self.assertIn("am_proc_died", (out_dir / "logcat-events.txt").read_text(encoding="utf-8"))

    def test_captures_tombstones_when_crash_buffer_grows(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            fake_adb = tmp_path / "fake_adb"
            fake_adb.write_text(
                "#!/usr/bin/env python3\n"
                "import sys, time\n"
                "args = sys.argv[1:]\n"
                "if args == ['devices']:\n"
                "    print('List of devices attached')\n"
                "    print('emulator-5554\\tdevice')\n"
                "    sys.exit(0)\n"
                "if len(args) >= 6 and args[0] == '-s' and args[2] == 'logcat' and args[3] == '-b':\n"
                "    if args[4] == 'crash':\n"
                "        print('12-30 05:40:21.500  1234  1234 F DEBUG   : signal 11 (SIGSEGV) in libfilament-jni.so', flush=True)\n"
                "    while True:\n"
                "        time.sleep(0.1)\n"
                "if len(args) >= 4 and args[0] == '-s' and args[2] == 'shell':\n"
                "    if args[3] == 'ls':\n"
                "        print('tombstone_00')\n"
                "        sys.exit(0)\n"
                "    if args[3] == 'dumpsys':\n"
                "        tag = args[-1]\n"
                "        print(f'{tag}: backtrace #00 pc 00012345 libfilament-jni.so')\n"
                "        sys.exit(0)\n"
                "    if args[3] == 'sh':\n"
                "        print('--- /data/tombstones/tombstone_00 ---\\nsignal 11 (SIGSEGV), code 1 (SEGV_MAPERR)')\n"
                "        sys.exit(0)\n"
                "sys.exit(1)\n",
                encoding="utf-8",
            )
            fake_adb.chmod(0o755)

            out_dir = tmp_path / "diagnostics"
            script_path = Path(__file__).resolve().parent / "capture_gmd_logcat_diagnostics.py"
            proc = subprocess.Popen(
                [
                    sys.executable,
                    str(script_path),
                    "--output-dir",
                    str(out_dir),
                    "--adb",
                    str(fake_adb),
                    "--buffers",
                    "crash",
                    "--capture-tombstones",
                    "--poll-interval",
                    "0.05",
                ],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            try:
                tombstone_file = out_dir / "tombstones.txt"
                deadline = time.monotonic() + 5.0
                while time.monotonic() < deadline:
                    if tombstone_file.is_file() and tombstone_file.stat().st_size > 0:
                        break
                    time.sleep(0.05)

                proc.send_signal(signal.SIGTERM)
                stdout, stderr = proc.communicate(timeout=5.0)
                self.assertEqual(
                    proc.returncode,
                    0,
                    msg=f"Collector exited {proc.returncode}.\nstdout:\n{stdout}\nstderr:\n{stderr}",
                )
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=2.0)

            tombstone_text = (out_dir / "tombstones.txt").read_text(encoding="utf-8")
            self.assertIn("tombstone_00", tombstone_text)
            self.assertIn("SYSTEM_TOMBSTONE", tombstone_text)
            self.assertIn("data_app_native_crash", tombstone_text)
            self.assertIn("data_app_crash", tombstone_text)
            self.assertIn("SEGV_MAPERR", tombstone_text)

    def test_missing_adb_exits_zero_without_failing_workflow(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / "diagnostics"
            rc = diag.main(
                [
                    "--output-dir",
                    str(out_dir),
                    "--adb",
                    os.path.join(tmp, "nonexistent-adb"),
                ]
            )
            self.assertEqual(rc, 0)
            self.assertTrue(out_dir.is_dir())


if __name__ == "__main__":
    unittest.main()
