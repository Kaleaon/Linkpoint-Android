#!/usr/bin/env python3
"""Shared Gradle Managed Device (GMD) isolated slice runner with logcat diagnostics.

Used by scheduled GMD baseline-refresh workflows (thermal stability and PSS soak) so
setup retry, per-slice `crash`/`events` logcat capture, per-slice Gradle log splitting,
and AGP output rehydration stay unified in one place.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path
from typing import BinaryIO, Sequence

DEFAULT_SETUP_TASK = ":app:pixel6Api34AtdSetup"
DEFAULT_TEST_TASK = ":app:pixel6Api34AtdDebugAndroidTest"
DEFAULT_JUNIT_DIR = "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd"
DEFAULT_HTML_DIR = "app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd"
DEFAULT_ADDITIONAL_DIR = "app/build/outputs/managed_device_android_test_additional_output"
DEFAULT_INIT_SCRIPT = "tools/ci/gradle-cache-retention.init.gradle.kts"
DEFAULT_REINSTALL_SCRIPT = "./tools/ci/reinstall_gmd_system_image.sh"
DEFAULT_LOGCAT_SCRIPT = "tools/ci/capture_gmd_logcat_diagnostics.py"
DEFAULT_LOGCAT_BUFFERS = "crash,events"
DEFAULT_ZERO_XML_RETRIES = 1

REQUIRED_GRADLE_FLAGS: tuple[str, ...] = (
    "-Plinkpoint.debugAbis=x86_64",
    "-Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect",
    "-Plinkpoint.enableSpotless=false",
    "--dependency-verification=strict",
    "--build-cache",
    "-Dorg.gradle.unsafe.isolated-projects=false",
    "--no-configuration-cache",
    "--no-daemon",
    "--stacktrace",
)


def parse_slice_spec(raw: str) -> tuple[str, str]:
    """Parse a `<name>=<class_arg>` slice specification."""
    if "=" not in raw:
        raise ValueError(f"Invalid --slice value {raw!r}: expected '<name>=<class_arg>'.")
    name, class_arg = raw.split("=", 1)
    name = name.strip()
    class_arg = class_arg.strip()
    if not name or not class_arg:
        raise ValueError(f"Invalid --slice value {raw!r}: both slice name and class argument must be non-empty.")
    if "/" in name or "\\" in name or name in (".", ".."):
        raise ValueError(f"Invalid slice name {name!r}: must be a simple directory name.")
    return name, class_arg


def build_setup_command(
    *,
    gradlew: str,
    setup_task: str,
    init_script: str = DEFAULT_INIT_SCRIPT,
) -> list[str]:
    return [
        gradlew,
        "--init-script",
        init_script,
        setup_task,
        *REQUIRED_GRADLE_FLAGS,
    ]


def build_slice_command(
    *,
    gradlew: str,
    test_task: str,
    class_arg: str,
    extra_gradle_args: Sequence[str] = (),
    init_script: str = DEFAULT_INIT_SCRIPT,
) -> list[str]:
    required_set = set(REQUIRED_GRADLE_FLAGS)
    deduped_extra = [arg for arg in extra_gradle_args if arg not in required_set]
    return [
        gradlew,
        "--init-script",
        init_script,
        test_task,
        f"-Pandroid.testInstrumentationRunnerArguments.class={class_arg}",
        *deduped_extra,
        *REQUIRED_GRADLE_FLAGS,
    ]


def _write_line(line: str, sinks: Sequence[BinaryIO]) -> None:
    payload = (line + "\n").encode("utf-8", errors="replace")
    sys.stdout.buffer.write(payload)
    sys.stdout.buffer.flush()
    for sink in sinks:
        sink.write(payload)
        sink.flush()


def _stream_command(cmd: Sequence[str], sinks: Sequence[BinaryIO]) -> int:
    proc = subprocess.Popen(
        list(cmd),
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
    )
    assert proc.stdout is not None
    try:
        while True:
            chunk = proc.stdout.readline()
            if not chunk:
                break
            sys.stdout.buffer.write(chunk)
            sys.stdout.buffer.flush()
            for sink in sinks:
                sink.write(chunk)
                sink.flush()
    finally:
        proc.stdout.close()
    return proc.wait()


def _copy_tree_contents(src: Path, dst: Path) -> None:
    dst.mkdir(parents=True, exist_ok=True)
    if not src.is_dir():
        return
    shutil.copytree(src, dst, dirs_exist_ok=True)


def _clear_agp_output_dirs(
    *,
    junit_dir: Path,
    html_dir: Path,
    additional_dir: Path,
) -> None:
    """Clear canonical AGP output directories before starting a slice attempt."""
    for target in (junit_dir, html_dir, additional_dir):
        if target.exists():
            shutil.rmtree(target)
        target.mkdir(parents=True, exist_ok=True)


def _count_junit_xml_files(junit_dir: Path) -> int:
    """Return the number of JUnit XML files produced under `junit_dir`."""
    if not junit_dir.is_dir():
        return 0
    return sum(1 for path in junit_dir.rglob("*.xml") if path.is_file())


def _archive_failed_attempt(slice_root: Path, attempt: int) -> Path:
    """Move a failed attempt's logs, diagnostics, and preserved outputs under `attempt-<n>`."""
    archive_dir = slice_root / f"attempt-{attempt}"
    if archive_dir.exists():
        shutil.rmtree(archive_dir)
    archive_dir.mkdir(parents=True, exist_ok=True)
    for entry_name in ("gradle.log", "diagnostics", "junit", "html", "additional"):
        src = slice_root / entry_name
        if src.exists():
            shutil.move(str(src), str(archive_dir / entry_name))
    return archive_dir


def preserve_slice_outputs(
    *,
    slice_root: Path,
    junit_dir: Path,
    html_dir: Path,
    additional_dir: Path,
) -> None:
    """Copy canonical AGP output directories into `<slice_root>/{junit,html,additional}`."""
    (slice_root / "diagnostics").mkdir(parents=True, exist_ok=True)
    _copy_tree_contents(junit_dir, slice_root / "junit")
    _copy_tree_contents(html_dir, slice_root / "html")
    _copy_tree_contents(additional_dir, slice_root / "additional")


def rehydrate_slice_outputs(
    *,
    slices_dir: Path,
    slice_names: Sequence[str],
    junit_dir: Path,
    html_dir: Path,
    additional_dir: Path,
) -> None:
    """Rehydrate per-slice `junit/`, `html/`, and `additional/` folders into canonical AGP paths."""
    for target in (junit_dir, html_dir, additional_dir):
        if target.exists():
            shutil.rmtree(target)
        target.mkdir(parents=True, exist_ok=True)

    for slice_name in slice_names:
        slice_root = slices_dir / slice_name
        for sub_name, canonical_root in (
            ("junit", junit_dir),
            ("html", html_dir),
            ("additional", additional_dir),
        ):
            src = slice_root / sub_name
            if src.is_dir():
                _copy_tree_contents(src, canonical_root / slice_name)


def _start_logcat_collector(
    *,
    logcat_script: Path,
    diag_dir: Path,
    buffers: str,
    adb_bin: str | None = None,
) -> tuple[subprocess.Popen[bytes], BinaryIO] | None:
    if not logcat_script.is_file():
        return None
    diag_dir.mkdir(parents=True, exist_ok=True)
    collector_log_path = diag_dir / "logcat-collector.log"
    collector_log = open(collector_log_path, "wb")
    cmd = [
        sys.executable,
        str(logcat_script),
        "--output-dir",
        str(diag_dir),
        "--buffers",
        buffers,
        "--capture-tombstones",
    ]
    if adb_bin:
        cmd.extend(["--adb", adb_bin])
    try:
        proc = subprocess.Popen(
            cmd,
            stdin=subprocess.DEVNULL,
            stdout=collector_log,
            stderr=subprocess.STDOUT,
        )
    except OSError:
        collector_log.close()
        return None
    return proc, collector_log


def _read_tail_lines(path: Path, max_lines: int = 40) -> list[str]:
    if not path.is_file():
        return []
    try:
        lines = [line.rstrip("\r\n") for line in path.read_text(encoding="utf-8", errors="replace").splitlines()]
    except OSError:
        return []
    non_empty = [line for line in lines if line.strip()]
    return non_empty[-max_lines:]


def collect_slice_diagnostics_summary(slice_root: Path) -> dict[str, object]:
    """Collect per-stage progress markers and crash/tombstone/event excerpts for a slice."""
    progress_stages: list[dict[str, object]] = []
    last_stage: str | None = None
    additional_root = slice_root / "additional"
    if additional_root.is_dir():
        for progress_file in sorted(additional_root.rglob("*progress*.txt")):
            if not progress_file.is_file():
                continue
            try:
                stages = [
                    line.strip()
                    for line in progress_file.read_text(encoding="utf-8", errors="replace").splitlines()
                    if line.strip()
                ]
            except OSError:
                continue
            if not stages:
                continue
            file_last = stages[-1]
            last_stage = file_last
            progress_stages.append(
                {
                    "file": str(progress_file.relative_to(additional_root)),
                    "stageCount": len(stages),
                    "lastStage": file_last,
                    "recentStages": stages[-12:],
                }
            )

    diag_root = slice_root / "diagnostics"
    crash_tail = _read_tail_lines(diag_root / "logcat-crash.txt", max_lines=40)
    tombstone_tail = _read_tail_lines(diag_root / "tombstones.txt", max_lines=40)
    event_lines = [
        line
        for line in _read_tail_lines(diag_root / "logcat-events.txt", max_lines=200)
        if any(token in line for token in ("am_proc_died", "am_anr", "am_kill", "am_crash", "am_wtf"))
    ][-20:]

    return {
        "lastStage": last_stage,
        "progressStages": progress_stages,
        "crashDiagnostics": {
            "crashLogTail": crash_tail,
            "tombstoneTail": tombstone_tail,
            "eventCrashLines": event_lines,
        },
    }


def _emit_failure_diagnostics_summary(
    *,
    suite: str,
    slice_name: str,
    summary: dict[str, object],
    sinks: Sequence[BinaryIO],
) -> None:
    last_stage = summary.get("lastStage")
    if isinstance(last_stage, str) and last_stage:
        _write_line(
            f"----- [{suite}] Slice {slice_name} last progress stage: {last_stage} -----",
            sinks,
        )
    progress_stages = summary.get("progressStages")
    if isinstance(progress_stages, list):
        for entry in progress_stages:
            if not isinstance(entry, dict):
                continue
            recent = entry.get("recentStages")
            if isinstance(recent, list) and recent:
                _write_line(
                    f"  progress[{entry.get('file')}]: {' -> '.join(str(s) for s in recent)}",
                    sinks,
                )
    crash_diag = summary.get("crashDiagnostics")
    if isinstance(crash_diag, dict):
        for label, key in (
            ("logcat-crash", "crashLogTail"),
            ("tombstones", "tombstoneTail"),
            ("logcat-events", "eventCrashLines"),
        ):
            lines = crash_diag.get(key)
            if isinstance(lines, list) and lines:
                _write_line(
                    f"----- [{suite}] Slice {slice_name} {label} excerpt ({len(lines)} line(s)) -----",
                    sinks,
                )
                for line in lines:
                    _write_line(f"  {line}", sinks)


def _stop_logcat_collector(collector: tuple[subprocess.Popen[bytes], BinaryIO] | None) -> None:
    if collector is None:
        return
    proc, collector_log = collector
    try:
        if proc.poll() is None:
            try:
                proc.terminate()
            except OSError:
                pass
            try:
                proc.wait(timeout=5.0)
            except subprocess.TimeoutExpired:
                try:
                    proc.kill()
                    proc.wait(timeout=2.0)
                except (OSError, subprocess.SubprocessError):
                    pass
    finally:
        try:
            collector_log.flush()
            collector_log.close()
        except OSError:
            pass


def run_slices(
    *,
    suite: str,
    slices: Sequence[tuple[str, str]],
    gradlew: str = "./gradlew",
    setup_task: str = DEFAULT_SETUP_TASK,
    test_task: str = DEFAULT_TEST_TASK,
    init_script: str = DEFAULT_INIT_SCRIPT,
    extra_gradle_args: Sequence[str] = (),
    reinstall_script: str = DEFAULT_REINSTALL_SCRIPT,
    logcat_script: str = DEFAULT_LOGCAT_SCRIPT,
    logcat_buffers: str = DEFAULT_LOGCAT_BUFFERS,
    adb_bin: str | None = None,
    slices_dir: Path | None = None,
    combined_log: Path | None = None,
    junit_dir: Path = Path(DEFAULT_JUNIT_DIR),
    html_dir: Path = Path(DEFAULT_HTML_DIR),
    additional_dir: Path = Path(DEFAULT_ADDITIONAL_DIR),
    zero_xml_retries: int = DEFAULT_ZERO_XML_RETRIES,
) -> int:
    """Execute GMD setup (with reinstall fallback), isolated slices, and AGP rehydration."""
    if zero_xml_retries < 0:
        raise ValueError(f"zero_xml_retries must be >= 0, got {zero_xml_retries}.")

    resolved_slices_dir = slices_dir if slices_dir is not None else Path(f"build/reports/{suite}-slices")
    resolved_combined_log = combined_log if combined_log is not None else Path(f"build/reports/{suite}-gradle.log")

    resolved_combined_log.parent.mkdir(parents=True, exist_ok=True)
    if resolved_combined_log.exists():
        resolved_combined_log.unlink()
    if resolved_slices_dir.exists():
        shutil.rmtree(resolved_slices_dir)
    resolved_slices_dir.mkdir(parents=True, exist_ok=True)

    setup_cmd = build_setup_command(
        gradlew=gradlew,
        setup_task=setup_task,
        init_script=init_script,
    )

    overall_rc = 0
    slice_names: list[str] = []

    with open(resolved_combined_log, "wb") as combined_fh:
        setup_rc = _stream_command(setup_cmd, (combined_fh,))
        if setup_rc != 0:
            reinstall_rc = _stream_command([reinstall_script, suite], (combined_fh,))
            if reinstall_rc != 0:
                return reinstall_rc
            retry_rc = _stream_command(setup_cmd, (combined_fh,))
            if retry_rc != 0:
                return retry_rc

        max_attempts = 1 + zero_xml_retries

        for slice_name, class_arg in slices:
            slice_names.append(slice_name)
            slice_root = resolved_slices_dir / slice_name
            diag_dir = slice_root / "diagnostics"
            slice_log_path = slice_root / "gradle.log"

            slice_cmd = build_slice_command(
                gradlew=gradlew,
                test_task=test_task,
                class_arg=class_arg,
                extra_gradle_args=extra_gradle_args,
                init_script=init_script,
            )

            slice_rc = 0
            junit_xml_count = 0
            attempts_used = 0

            for attempt in range(1, max_attempts + 1):
                attempts_used = attempt
                diag_dir.mkdir(parents=True, exist_ok=True)
                _clear_agp_output_dirs(
                    junit_dir=junit_dir,
                    html_dir=html_dir,
                    additional_dir=additional_dir,
                )

                should_retry = False
                with open(slice_log_path, "wb") as slice_fh:
                    sinks = (slice_fh, combined_fh)
                    attempt_suffix = f" [attempt {attempt}/{max_attempts}]" if max_attempts > 1 else ""
                    _write_line(
                        f"===== [{suite}] Running isolated slice: {slice_name} ({class_arg}){attempt_suffix} =====",
                        sinks,
                    )
                    collector = _start_logcat_collector(
                        logcat_script=Path(logcat_script),
                        diag_dir=diag_dir,
                        buffers=logcat_buffers,
                        adb_bin=adb_bin,
                    )
                    try:
                        slice_rc = _stream_command(slice_cmd, sinks)
                    finally:
                        _stop_logcat_collector(collector)

                    junit_xml_count = _count_junit_xml_files(junit_dir)
                    preserve_slice_outputs(
                        slice_root=slice_root,
                        junit_dir=junit_dir,
                        html_dir=html_dir,
                        additional_dir=additional_dir,
                    )

                    should_retry = slice_rc != 0 and junit_xml_count == 0 and attempt < max_attempts
                    diag_summary = collect_slice_diagnostics_summary(slice_root)
                    if slice_rc != 0:
                        _emit_failure_diagnostics_summary(
                            suite=suite,
                            slice_name=slice_name,
                            summary=diag_summary,
                            sinks=sinks,
                        )
                    if should_retry:
                        archive_target = slice_root / f"attempt-{attempt}"
                        _write_line(
                            f"===== [{suite}] Slice {slice_name} attempt {attempt}/{max_attempts} failed "
                            f"(rc={slice_rc}, junitXmlCount={junit_xml_count}); archiving logs/diagnostics "
                            f"to {archive_target} and retrying =====",
                            sinks,
                        )
                    else:
                        if slice_rc != 0:
                            _write_line(
                                f"===== [{suite}] Slice {slice_name} failed (rc={slice_rc}); "
                                f"crash/events logcat diagnostics preserved in {diag_dir} =====",
                                sinks,
                            )
                        _write_line(
                            f"===== [{suite}] Finished slice: {slice_name} (rc={slice_rc}) =====",
                            sinks,
                        )

                if should_retry:
                    _archive_failed_attempt(slice_root, attempt)
                    continue
                break

            final_diag_summary = collect_slice_diagnostics_summary(slice_root)
            result_doc = {
                "suite": suite,
                "slice": slice_name,
                "classArg": class_arg,
                "exitCode": slice_rc,
                "attempts": attempts_used,
                "junitXmlCount": junit_xml_count,
                "lastStage": final_diag_summary["lastStage"],
                "progressStages": final_diag_summary["progressStages"],
                "crashDiagnostics": final_diag_summary["crashDiagnostics"],
            }
            (slice_root / "slice-result.json").write_text(
                json.dumps(result_doc, indent=2) + "\n",
                encoding="utf-8",
            )
            if slice_rc != 0:
                overall_rc = slice_rc

        rehydrate_slice_outputs(
            slices_dir=resolved_slices_dir,
            slice_names=slice_names,
            junit_dir=junit_dir,
            html_dir=html_dir,
            additional_dir=additional_dir,
        )

    return overall_rc


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Run isolated Gradle Managed Device instrumentation slices with logcat diagnostics."
    )
    parser.add_argument(
        "--suite",
        required=True,
        help="Suite identifier (e.g. thermal-stability, pss-soak).",
    )
    parser.add_argument(
        "--slice",
        dest="slices",
        action="append",
        required=True,
        help="Slice definition in '<name>=<class_arg>' format (repeatable).",
    )
    parser.add_argument(
        "--gradlew",
        default="./gradlew",
        help="Path to the Gradle wrapper executable (default: ./gradlew).",
    )
    parser.add_argument(
        "--setup-task",
        default=DEFAULT_SETUP_TASK,
        help=f"Gradle managed device setup task (default: {DEFAULT_SETUP_TASK}).",
    )
    parser.add_argument(
        "--test-task",
        default=DEFAULT_TEST_TASK,
        help=f"Gradle managed device instrumentation test task (default: {DEFAULT_TEST_TASK}).",
    )
    parser.add_argument(
        "--init-script",
        default=DEFAULT_INIT_SCRIPT,
        help=f"Gradle init script path (default: {DEFAULT_INIT_SCRIPT}).",
    )
    parser.add_argument(
        "--extra-gradle-arg",
        dest="extra_gradle_args",
        action="append",
        default=[],
        help="Additional Gradle argument to pass to each slice invocation (repeatable).",
    )
    parser.add_argument(
        "--reinstall-script",
        default=DEFAULT_REINSTALL_SCRIPT,
        help=f"Fallback script to reinstall GMD system image on setup failure (default: {DEFAULT_REINSTALL_SCRIPT}).",
    )
    parser.add_argument(
        "--logcat-script",
        default=DEFAULT_LOGCAT_SCRIPT,
        help=f"Path to background logcat diagnostics script (default: {DEFAULT_LOGCAT_SCRIPT}).",
    )
    parser.add_argument(
        "--logcat-buffers",
        default=DEFAULT_LOGCAT_BUFFERS,
        help=f"Comma-separated logcat buffers to capture (default: {DEFAULT_LOGCAT_BUFFERS}).",
    )
    parser.add_argument(
        "--adb",
        default=None,
        help="Optional explicit path to adb forwarded to the logcat diagnostics collector.",
    )
    parser.add_argument(
        "--slices-dir",
        default=None,
        help="Directory for per-slice outputs (default: build/reports/<suite>-slices).",
    )
    parser.add_argument(
        "--combined-log",
        default=None,
        help="Path for the combined Gradle log (default: build/reports/<suite>-gradle.log).",
    )
    parser.add_argument(
        "--junit-dir",
        default=DEFAULT_JUNIT_DIR,
        help=f"Canonical AGP JUnit XML directory (default: {DEFAULT_JUNIT_DIR}).",
    )
    parser.add_argument(
        "--html-dir",
        default=DEFAULT_HTML_DIR,
        help=f"Canonical AGP HTML report directory (default: {DEFAULT_HTML_DIR}).",
    )
    parser.add_argument(
        "--additional-dir",
        default=DEFAULT_ADDITIONAL_DIR,
        help=f"Canonical AGP additional test output directory (default: {DEFAULT_ADDITIONAL_DIR}).",
    )
    parser.add_argument(
        "--zero-xml-retries",
        type=int,
        default=DEFAULT_ZERO_XML_RETRIES,
        help=(
            "Maximum retries for a slice that exits non-zero with zero JUnit XML files "
            f"(default: {DEFAULT_ZERO_XML_RETRIES})."
        ),
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    passthrough_args: list[str] = []
    if "--" in raw_argv:
        sep_idx = raw_argv.index("--")
        passthrough_args = raw_argv[sep_idx + 1 :]
        raw_argv = raw_argv[:sep_idx]

    parser = build_arg_parser()
    args = parser.parse_args(raw_argv)
    try:
        parsed_slices = [parse_slice_spec(raw) for raw in args.slices]
    except ValueError as exc:
        print(f"run_gmd_slices error: {exc}", file=sys.stderr)
        return 2

    if args.zero_xml_retries < 0:
        print(
            f"run_gmd_slices error: --zero-xml-retries must be >= 0, got {args.zero_xml_retries}.",
            file=sys.stderr,
        )
        return 2

    combined_extra_args = [*args.extra_gradle_args, *passthrough_args]

    return run_slices(
        suite=args.suite,
        slices=parsed_slices,
        gradlew=args.gradlew,
        setup_task=args.setup_task,
        test_task=args.test_task,
        init_script=args.init_script,
        extra_gradle_args=combined_extra_args,
        reinstall_script=args.reinstall_script,
        logcat_script=args.logcat_script,
        logcat_buffers=args.logcat_buffers,
        adb_bin=args.adb,
        slices_dir=Path(args.slices_dir) if args.slices_dir else None,
        combined_log=Path(args.combined_log) if args.combined_log else None,
        junit_dir=Path(args.junit_dir),
        html_dir=Path(args.html_dir),
        additional_dir=Path(args.additional_dir),
        zero_xml_retries=args.zero_xml_retries,
    )


if __name__ == "__main__":
    raise SystemExit(main())
