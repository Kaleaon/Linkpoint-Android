#!/usr/bin/env python3
"""Background Android logcat diagnostic collector for Gradle Managed Device (GMD) test slices.

Android Gradle Managed Devices shut down the emulator before `./gradlew ...AndroidTest` exits,
so post-step `adb logcat -d` commands see no attached device. Running this helper in the
background around each GMD invocation watches `adb devices` for an online emulator/device and
continuously streams the `crash` and `events` logcat buffers into line-buffered files on the
host runner so native Filament aborts (`DEBUG` tombstones, `SIGABRT`/`SIGSEGV`) and Android
low-memory kills (`am_kill`, `am_proc_died`, `am_low_memory`) survive process status -1 aborts.
"""

from __future__ import annotations

import argparse
import os
import shutil
import signal
import subprocess
import sys
import time
from pathlib import Path
from typing import Sequence

DEFAULT_BUFFERS: tuple[str, ...] = ("crash", "events")
DEFAULT_POLL_INTERVAL_SECONDS: float = 1.0


def resolve_adb_binary(explicit_adb: str | None = None) -> str | None:
    """Resolve the `adb` executable path from CLI arg, ANDROID_HOME/ANDROID_SDK_ROOT, or PATH."""
    if explicit_adb:
        candidate = Path(explicit_adb)
        if candidate.is_file() and os.access(candidate, os.X_OK):
            return str(candidate)
        found = shutil.which(explicit_adb)
        if found:
            return found
        return None

    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(env_var)
        if sdk_root:
            candidate = Path(sdk_root) / "platform-tools" / "adb"
            if candidate.is_file() and os.access(candidate, os.X_OK):
                return str(candidate)

    return shutil.which("adb")


def parse_online_devices(adb_devices_output: str) -> list[str]:
    """Return serials of devices in the `device` (online) state from `adb devices` output."""
    serials: list[str] = []
    for raw_line in adb_devices_output.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("List of devices") or line.startswith("*"):
            continue
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            serials.append(parts[0])
    return serials


def select_target_serial(serials: Sequence[str], preferred_prefix: str = "emulator-") -> str | None:
    """Prefer an emulator serial when present, otherwise return the first online device."""
    for serial in serials:
        if serial.startswith(preferred_prefix):
            return serial
    return serials[0] if serials else None


def _list_online_devices(adb_bin: str, timeout_seconds: float = 5.0) -> list[str]:
    try:
        proc = subprocess.run(
            [adb_bin, "devices"],
            capture_output=True,
            text=True,
            timeout=timeout_seconds,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return []
    if proc.returncode != 0:
        return []
    return parse_online_devices(proc.stdout)


def _terminate_children(children: dict[str, tuple[subprocess.Popen[bytes], object]]) -> None:
    for proc, _fh in children.values():
        if proc.poll() is None:
            try:
                proc.terminate()
            except OSError:
                pass
    deadline = time.monotonic() + 3.0
    for proc, fh in children.values():
        remaining = max(0.0, deadline - time.monotonic())
        if proc.poll() is None:
            try:
                proc.wait(timeout=remaining)
            except subprocess.TimeoutExpired:
                try:
                    proc.kill()
                    proc.wait(timeout=1.0)
                except (OSError, subprocess.SubprocessError):
                    pass
        try:
            fh.flush()
            fh.close()
        except OSError:
            pass
    children.clear()


def _capture_tombstones(
    adb_bin: str,
    serial: str,
    output_dir: Path,
    timeout_seconds: float = 10.0,
) -> bool:
    """Best-effort snapshot of Android native tombstones and crash dropbox entries while the emulator is online."""
    sections: list[str] = []
    queries = (
        ("ls /data/tombstones", [adb_bin, "-s", serial, "shell", "ls", "-la", "/data/tombstones"]),
        (
            "dumpsys dropbox SYSTEM_TOMBSTONE",
            [adb_bin, "-s", serial, "shell", "dumpsys", "dropbox", "--print", "SYSTEM_TOMBSTONE"],
        ),
        (
            "dumpsys dropbox data_app_native_crash",
            [adb_bin, "-s", serial, "shell", "dumpsys", "dropbox", "--print", "data_app_native_crash"],
        ),
        (
            "dumpsys dropbox data_app_crash",
            [adb_bin, "-s", serial, "shell", "dumpsys", "dropbox", "--print", "data_app_crash"],
        ),
        (
            "head /data/tombstones/tombstone_*",
            [
                adb_bin,
                "-s",
                serial,
                "shell",
                "sh",
                "-c",
                "for f in $(ls -1t /data/tombstones/tombstone_* 2>/dev/null | head -n 3); do "
                "echo \"--- $f ---\"; head -n 120 \"$f\" 2>/dev/null; done",
            ],
        ),
    )
    for label, cmd in queries:
        try:
            proc = subprocess.run(
                cmd,
                capture_output=True,
                text=True,
                timeout=timeout_seconds,
                check=False,
            )
        except (OSError, subprocess.SubprocessError):
            continue
        body = (proc.stdout or "").strip()
        err = (proc.stderr or "").strip()
        if body or err:
            header = f"=== {label} (rc={proc.returncode}) ==="
            content = "\n".join(part for part in (header, body, err) if part)
            sections.append(content)
    if not sections:
        return False
    tombstones_path = output_dir / "tombstones.txt"
    tombstones_path.write_text("\n\n".join(sections) + "\n", encoding="utf-8")
    return True


def capture_loop(
    *,
    adb_bin: str,
    output_dir: Path,
    buffers: Sequence[str] = DEFAULT_BUFFERS,
    poll_interval_seconds: float = DEFAULT_POLL_INTERVAL_SECONDS,
    preferred_prefix: str = "emulator-",
    max_duration_seconds: float | None = None,
    capture_tombstones: bool = False,
) -> int:
    """Watch for an online device and stream each requested logcat buffer until signalled."""
    output_dir.mkdir(parents=True, exist_ok=True)
    stop_requested = False

    def _handle_signal(_signum: int, _frame: object) -> None:
        nonlocal stop_requested
        stop_requested = True

    previous_sigterm = signal.signal(signal.SIGTERM, _handle_signal)
    previous_sigint = signal.signal(signal.SIGINT, _handle_signal)

    active_serial: str | None = None
    children: dict[str, tuple[subprocess.Popen[bytes], object]] = {}
    started_at = time.monotonic()
    last_crash_size = 0
    crash_log_path = output_dir / "logcat-crash.txt"

    try:
        while not stop_requested:
            if max_duration_seconds is not None and (time.monotonic() - started_at) >= max_duration_seconds:
                break

            serials = _list_online_devices(adb_bin)
            target_serial = select_target_serial(serials, preferred_prefix=preferred_prefix)

            if target_serial is None:
                if children:
                    _terminate_children(children)
                active_serial = None
                time.sleep(poll_interval_seconds)
                continue

            if target_serial != active_serial:
                if children:
                    _terminate_children(children)
                active_serial = target_serial

            for buf in buffers:
                existing = children.get(buf)
                if existing is not None and existing[0].poll() is None:
                    continue
                if existing is not None:
                    try:
                        existing[1].flush()
                        existing[1].close()
                    except OSError:
                        pass
                    del children[buf]

                log_path = output_dir / f"logcat-{buf}.txt"
                fh = open(log_path, "ab", buffering=0)
                cmd = [adb_bin, "-s", target_serial, "logcat", "-b", buf, "-v", "threadtime"]
                try:
                    proc = subprocess.Popen(
                        cmd,
                        stdin=subprocess.DEVNULL,
                        stdout=fh,
                        stderr=subprocess.STDOUT,
                    )
                    children[buf] = (proc, fh)
                except OSError:
                    try:
                        fh.close()
                    except OSError:
                        pass

            if capture_tombstones and active_serial is not None:
                try:
                    crash_size = crash_log_path.stat().st_size if crash_log_path.is_file() else 0
                except OSError:
                    crash_size = last_crash_size
                if crash_size > last_crash_size:
                    last_crash_size = crash_size
                    _capture_tombstones(adb_bin, active_serial, output_dir)

            time.sleep(poll_interval_seconds)
    finally:
        if capture_tombstones and active_serial is not None:
            _capture_tombstones(adb_bin, active_serial, output_dir)
        _terminate_children(children)
        signal.signal(signal.SIGTERM, previous_sigterm)
        signal.signal(signal.SIGINT, previous_sigint)

    return 0


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Stream Android logcat crash and events buffers during a GMD test slice."
    )
    parser.add_argument(
        "--output-dir",
        required=True,
        help="Directory where logcat-<buffer>.txt files will be written.",
    )
    parser.add_argument(
        "--adb",
        default=None,
        help="Optional explicit path to the adb binary (defaults to ANDROID_HOME/platform-tools/adb or PATH).",
    )
    parser.add_argument(
        "--buffers",
        default="crash,events",
        help="Comma-separated list of logcat buffers to capture (default: crash,events).",
    )
    parser.add_argument(
        "--poll-interval",
        type=float,
        default=DEFAULT_POLL_INTERVAL_SECONDS,
        help="Seconds between adb device polls (default: 1.0).",
    )
    parser.add_argument(
        "--max-duration-seconds",
        type=float,
        default=None,
        help="Optional maximum runtime in seconds before exiting cleanly.",
    )
    parser.add_argument(
        "--capture-tombstones",
        action="store_true",
        help="Also snapshot available native tombstone output (dropbox SYSTEM_TOMBSTONE / /data/tombstones) into tombstones.txt.",
    )
    args = parser.parse_args(argv)

    buffers = tuple(b.strip() for b in args.buffers.split(",") if b.strip())
    if not buffers:
        print("capture_gmd_logcat_diagnostics: no logcat buffers specified", file=sys.stderr)
        return 2

    output_dir = Path(args.output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)

    adb_bin = resolve_adb_binary(args.adb)
    if adb_bin is None:
        print(
            "capture_gmd_logcat_diagnostics: adb not found on PATH or ANDROID_HOME; skipping logcat capture",
            file=sys.stderr,
        )
        return 0

    return capture_loop(
        adb_bin=adb_bin,
        output_dir=output_dir,
        buffers=buffers,
        poll_interval_seconds=max(0.05, args.poll_interval),
        max_duration_seconds=args.max_duration_seconds,
        capture_tombstones=args.capture_tombstones,
    )


if __name__ == "__main__":
    raise SystemExit(main())
