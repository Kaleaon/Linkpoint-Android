#!/usr/bin/env python3
"""Measure peak memory usage across Gradle compile, unit test, and lint phases.

Samples aggregate RSS (and swap) across the spawned command's process tree plus
active Gradle/Kotlin/Android build daemons via ``/proc/<pid>/status`` (with a
``ps`` fallback on non-Linux systems) and reads cgroup ``memory.peak`` /
``memory.current`` when available.

Intended for verifying that ``:app:compileDebugKotlin``,
``:app:testDebugUnitTest``, and ``:app:lintDebug`` stay safely inside an 8 GB
container memory budget (default threshold: 7.2 GiB) without OOM kills or
daemon expiration.
"""

from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from typing import Callable, Iterable, Sequence

BYTES_PER_KIB = 1024
BYTES_PER_MIB = 1024 * 1024
BYTES_PER_GIB = 1024 * 1024 * 1024

DEFAULT_BUDGET_GIB = 7.2
DEFAULT_INTERVAL_SECONDS = 0.25

DEFAULT_PHASES: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("compile", (":app:compileDebugKotlin",)),
    ("test", (":app:testDebugUnitTest",)),
    ("lint", (":app:lintDebug",)),
)

GRADLE_BUILD_PROCESS_MARKERS: tuple[str, ...] = (
    "GradleDaemon",
    "KotlinCompileDaemon",
    "GradleWorkerMain",
    "GradleWrapperMain",
    "gradle-wrapper.jar",
    "org.gradle.launcher.",
    "org.jetbrains.kotlin.daemon.",
    "worker.org.gradle.process.",
)

_PROC_STATUS_KB_RE = re.compile(r"^([A-Za-z0-9_]+):\s*(\d+)\s*kB\s*$")
_PROC_STATUS_INT_RE = re.compile(r"^([A-Za-z0-9_]+):\s*(\d+)\s*$")
_PROC_STATUS_STR_RE = re.compile(r"^([A-Za-z0-9_]+):\s*(.+?)\s*$")
_TIME_V_MAX_RSS_RE = re.compile(
    r"Maximum resident set size\s*\(kbytes\)\s*:\s*(\d+)",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class ProcessSample:
    """Point-in-time memory reading for a single OS process."""

    pid: int
    ppid: int
    rss_bytes: int
    swap_bytes: int
    comm: str
    args: str
    role: str


@dataclass(frozen=True)
class MemorySnapshot:
    """Aggregate memory snapshot taken at a single sampling instant."""

    timestamp: float
    aggregate_rss_bytes: int
    aggregate_swap_bytes: int
    process_count: int
    top_processes: tuple[ProcessSample, ...]
    cgroup_current_bytes: int | None = None
    cgroup_peak_bytes: int | None = None

    @property
    def aggregate_rss_plus_swap_bytes(self) -> int:
        return self.aggregate_rss_bytes + self.aggregate_swap_bytes


@dataclass(frozen=True)
class CgroupMemoryInfo:
    """Memory readings from cgroup v2 or v1, when exposed by the container."""

    version: str
    cgroup_dir: str
    limit_bytes: int | None
    current_bytes: int | None
    peak_bytes: int | None


@dataclass(frozen=True)
class MeminfoSnapshot:
    """Key host/container memory counters parsed from ``/proc/meminfo``."""

    mem_total_bytes: int | None
    mem_available_bytes: int | None
    swap_total_bytes: int | None
    swap_free_bytes: int | None


@dataclass(frozen=True)
class PhaseResult:
    """Measured execution and peak memory statistics for one build phase."""

    name: str
    command: tuple[str, ...]
    exit_code: int
    duration_seconds: float
    samples: int
    peak_rss_bytes: int
    peak_swap_bytes: int
    peak_rss_plus_swap_bytes: int
    peak_cgroup_current_bytes: int | None
    peak_cgroup_peak_bytes: int | None
    peak_processes: tuple[ProcessSample, ...]


@dataclass(frozen=True)
class VerificationReport:
    """Aggregate peak-memory verification report across all phases."""

    budget_gib: float
    budget_bytes: int
    overall_peak_rss_bytes: int
    overall_peak_swap_bytes: int
    overall_peak_rss_plus_swap_bytes: int
    overall_cgroup_peak_bytes: int | None
    phases: tuple[PhaseResult, ...]
    meminfo: MeminfoSnapshot | None
    cgroup_limit_bytes: int | None

    @property
    def all_phases_passed(self) -> bool:
        return all(phase.exit_code == 0 for phase in self.phases)

    @property
    def within_budget(self) -> bool:
        return self.overall_peak_rss_bytes <= self.budget_bytes

    @property
    def headroom_bytes(self) -> int:
        return self.budget_bytes - self.overall_peak_rss_bytes


def format_gib(num_bytes: int | None) -> str:
    """Format a byte count in GiB (or 'n/a' when unavailable)."""
    if num_bytes is None:
        return "n/a"
    return f"{num_bytes / BYTES_PER_GIB:.2f} GiB"


def format_mib(num_bytes: int | None) -> str:
    """Format a byte count in MiB (or 'n/a' when unavailable)."""
    if num_bytes is None:
        return "n/a"
    return f"{num_bytes / BYTES_PER_MIB:.0f} MiB"


def classify_process_role(comm: str, args: str) -> str:
    """Classify a process into a human-readable Gradle/Kotlin build role."""
    haystack = f"{comm} {args}"
    if "KotlinCompileDaemon" in haystack or "org.jetbrains.kotlin.daemon." in haystack:
        return "kotlin-daemon"
    if "GradleWorkerMain" in haystack or "worker.org.gradle.process." in haystack:
        return "gradle-worker"
    if "GradleDaemon" in haystack or "org.gradle.launcher.daemon.bootstrap.GradleDaemon" in haystack:
        return "gradle-daemon"
    if (
        "GradleWrapperMain" in haystack
        or "gradle-wrapper.jar" in haystack
        or "org.gradle.appname=gradlew" in haystack
        or "gradlew" in comm
    ):
        return "gradle-wrapper"
    if "aapt2" in comm or "/aapt2 " in haystack or haystack.endswith("/aapt2"):
        return "aapt2"
    if "java" in comm.lower():
        return "jvm-other"
    return comm or "process"


def is_gradle_build_process(comm: str, args: str) -> bool:
    """Return True if a process looks like a Gradle/Kotlin build JVM or helper."""
    haystack = f"{comm} {args}"
    if "measure_gradle_memory.py" in haystack:
        return False
    return any(marker in haystack for marker in GRADLE_BUILD_PROCESS_MARKERS)


def parse_proc_status(text: str) -> dict[str, int | str]:
    """Parse ``/proc/<pid>/status`` fields needed for RSS, swap, and PPid."""
    parsed: dict[str, int | str] = {}
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        kb_match = _PROC_STATUS_KB_RE.match(line)
        if kb_match:
            key, val = kb_match.group(1), int(kb_match.group(2))
            if key in ("VmRSS", "VmHWM", "VmSwap", "VmSize"):
                parsed[key] = val * BYTES_PER_KIB
            continue
        int_match = _PROC_STATUS_INT_RE.match(line)
        if int_match:
            key, val = int_match.group(1), int(int_match.group(2))
            if key in ("Pid", "PPid"):
                parsed[key] = val
            continue
        str_match = _PROC_STATUS_STR_RE.match(line)
        if str_match and str_match.group(1) == "Name":
            parsed["Name"] = str_match.group(2)
    return parsed


def parse_meminfo(text: str) -> MeminfoSnapshot:
    """Parse key memory fields from ``/proc/meminfo`` text."""
    values: dict[str, int] = {}
    for raw_line in text.splitlines():
        match = _PROC_STATUS_KB_RE.match(raw_line.strip())
        if not match:
            continue
        key, val = match.group(1), int(match.group(2))
        if key in ("MemTotal", "MemAvailable", "SwapTotal", "SwapFree"):
            values[key] = val * BYTES_PER_KIB
    return MeminfoSnapshot(
        mem_total_bytes=values.get("MemTotal"),
        mem_available_bytes=values.get("MemAvailable"),
        swap_total_bytes=values.get("SwapTotal"),
        swap_free_bytes=values.get("SwapFree"),
    )


def read_proc_meminfo(meminfo_path: Path = Path("/proc/meminfo")) -> MeminfoSnapshot | None:
    """Read ``/proc/meminfo`` if present and readable."""
    try:
        return parse_meminfo(meminfo_path.read_text(encoding="utf-8"))
    except OSError:
        return None


def parse_cgroup_int(raw_text: str) -> int | None:
    """Parse a cgroup numeric memory file, returning None for 'max' or invalid values."""
    stripped = raw_text.strip()
    if not stripped or stripped.lower() == "max":
        return None
    try:
        value = int(stripped)
    except ValueError:
        return None
    if value < 0:
        return None
    return value


def parse_time_v_max_rss_bytes(stderr_text: str) -> int | None:
    """Parse ``Maximum resident set size (kbytes)`` from GNU ``/usr/bin/time -v`` output."""
    match = _TIME_V_MAX_RSS_RE.search(stderr_text)
    if not match:
        return None
    return int(match.group(1)) * BYTES_PER_KIB


def parse_ps_output(text: str) -> list[ProcessSample]:
    """Parse ``ps -eo pid=,ppid=,rss=,comm=,args=`` output into ProcessSample records."""
    samples: list[ProcessSample] = []
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        parts = line.split(None, 4)
        if len(parts) < 4:
            continue
        try:
            pid = int(parts[0])
            ppid = int(parts[1])
            rss_kib = int(parts[2])
        except ValueError:
            continue
        comm = parts[3]
        args = parts[4] if len(parts) > 4 else comm
        samples.append(
            ProcessSample(
                pid=pid,
                ppid=ppid,
                rss_bytes=max(0, rss_kib) * BYTES_PER_KIB,
                swap_bytes=0,
                comm=comm,
                args=args,
                role=classify_process_role(comm, args),
            )
        )
    return samples


def _read_cgroup_file_int(path: Path) -> int | None:
    try:
        return parse_cgroup_int(path.read_text(encoding="utf-8"))
    except OSError:
        return None


def _resolve_self_cgroup_v2_dir(
    cgroup_root: Path = Path("/sys/fs/cgroup"),
    proc_self_cgroup: Path = Path("/proc/self/cgroup"),
) -> Path | None:
    try:
        content = proc_self_cgroup.read_text(encoding="utf-8")
    except OSError:
        return None
    for line in content.splitlines():
        # cgroup v2 unified hierarchy line has format "0::<rel_path>"
        parts = line.strip().split(":", 2)
        if len(parts) == 3 and parts[0] == "0" and parts[1] == "":
            rel = parts[2].lstrip("/")
            candidate = cgroup_root / rel if rel else cgroup_root
            if candidate.is_dir():
                return candidate
    return None


def read_cgroup_memory(
    cgroup_root: Path = Path("/sys/fs/cgroup"),
    proc_self_cgroup: Path = Path("/proc/self/cgroup"),
) -> CgroupMemoryInfo | None:
    """Read cgroup v2 or v1 memory usage, peak, and limit if available."""
    v2_candidates: list[Path] = []
    self_v2 = _resolve_self_cgroup_v2_dir(cgroup_root=cgroup_root, proc_self_cgroup=proc_self_cgroup)
    if self_v2 is not None:
        v2_candidates.append(self_v2)
    if cgroup_root not in v2_candidates and cgroup_root.is_dir():
        v2_candidates.append(cgroup_root)

    for candidate in v2_candidates:
        current = _read_cgroup_file_int(candidate / "memory.current")
        peak = _read_cgroup_file_int(candidate / "memory.peak")
        limit = _read_cgroup_file_int(candidate / "memory.max")
        if current is not None or peak is not None or limit is not None:
            return CgroupMemoryInfo(
                version="v2",
                cgroup_dir=str(candidate),
                limit_bytes=limit,
                current_bytes=current,
                peak_bytes=peak,
            )

    v1_dir = cgroup_root / "memory"
    if v1_dir.is_dir():
        current = _read_cgroup_file_int(v1_dir / "memory.usage_in_bytes")
        peak = _read_cgroup_file_int(v1_dir / "memory.max_usage_in_bytes")
        limit = _read_cgroup_file_int(v1_dir / "memory.limit_in_bytes")
        if current is not None or peak is not None or limit is not None:
            return CgroupMemoryInfo(
                version="v1",
                cgroup_dir=str(v1_dir),
                limit_bytes=limit,
                current_bytes=current,
                peak_bytes=peak,
            )

    return None


def sample_processes_procfs(proc_root: Path = Path("/proc")) -> list[ProcessSample]:
    """Read running processes and RSS/swap from Linux ``/proc``."""
    samples: list[ProcessSample] = []
    try:
        entries = list(proc_root.iterdir())
    except OSError:
        return samples

    for entry in entries:
        if not entry.name.isdigit():
            continue
        pid = int(entry.name)
        try:
            status_text = (entry / "status").read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        parsed = parse_proc_status(status_text)
        rss_bytes = int(parsed.get("VmRSS", 0))
        swap_bytes = int(parsed.get("VmSwap", 0))
        ppid = int(parsed.get("PPid", 0))
        comm = str(parsed.get("Name", ""))
        try:
            raw_cmdline = (entry / "cmdline").read_bytes()
            args = " ".join(part for part in raw_cmdline.decode("utf-8", errors="replace").split("\x00") if part)
        except OSError:
            args = comm
        if not args:
            args = comm
        samples.append(
            ProcessSample(
                pid=pid,
                ppid=ppid,
                rss_bytes=rss_bytes,
                swap_bytes=swap_bytes,
                comm=comm,
                args=args,
                role=classify_process_role(comm, args),
            )
        )
    return samples


def sample_processes_ps() -> list[ProcessSample]:
    """Fallback process sampler using ``ps`` when ``/proc`` is unavailable."""
    try:
        proc = subprocess.run(
            ["ps", "-eo", "pid=,ppid=,rss=,comm=,args="],
            capture_output=True,
            text=True,
            check=False,
        )
    except OSError:
        return []
    if proc.returncode != 0:
        return []
    return parse_ps_output(proc.stdout)


def sample_all_processes() -> list[ProcessSample]:
    """Sample all visible OS processes via ``/proc`` (Linux) or ``ps`` fallback."""
    if Path("/proc").is_dir():
        return sample_processes_procfs()
    return sample_processes_ps()


def select_relevant_processes(
    all_processes: Iterable[ProcessSample],
    root_pid: int,
    *,
    include_gradle_daemons: bool = True,
    exclude_pids: Iterable[int] = (),
) -> list[ProcessSample]:
    """Select descendants of ``root_pid`` plus optional detached Gradle/Kotlin daemons."""
    excluded = set(exclude_pids)
    procs = [p for p in all_processes if p.pid not in excluded]
    children_by_ppid: dict[int, list[int]] = {}
    by_pid: dict[int, ProcessSample] = {}
    for proc in procs:
        by_pid[proc.pid] = proc
        children_by_ppid.setdefault(proc.ppid, []).append(proc.pid)

    selected_pids: set[int] = set()
    stack = [root_pid]
    while stack:
        current = stack.pop()
        if current in selected_pids:
            continue
        if current in by_pid:
            selected_pids.add(current)
        for child_pid in children_by_ppid.get(current, ()):
            if child_pid not in selected_pids:
                stack.append(child_pid)

    if include_gradle_daemons:
        for proc in procs:
            if is_gradle_build_process(proc.comm, proc.args):
                selected_pids.add(proc.pid)

    selected = [by_pid[pid] for pid in selected_pids if pid in by_pid]
    selected.sort(key=lambda item: (-item.rss_bytes, item.pid))
    return selected


def build_memory_snapshot(
    all_processes: Iterable[ProcessSample],
    root_pid: int,
    *,
    timestamp: float | None = None,
    include_gradle_daemons: bool = True,
    exclude_pids: Iterable[int] = (),
    cgroup_info: CgroupMemoryInfo | None = None,
    top_n: int = 6,
) -> MemorySnapshot:
    """Compute an aggregate MemorySnapshot from process and cgroup readings."""
    selected = select_relevant_processes(
        all_processes,
        root_pid,
        include_gradle_daemons=include_gradle_daemons,
        exclude_pids=exclude_pids,
    )
    total_rss = sum(proc.rss_bytes for proc in selected)
    total_swap = sum(proc.swap_bytes for proc in selected)
    return MemorySnapshot(
        timestamp=time.monotonic() if timestamp is None else timestamp,
        aggregate_rss_bytes=total_rss,
        aggregate_swap_bytes=total_swap,
        process_count=len(selected),
        top_processes=tuple(selected[:top_n]),
        cgroup_current_bytes=cgroup_info.current_bytes if cgroup_info else None,
        cgroup_peak_bytes=cgroup_info.peak_bytes if cgroup_info else None,
    )


def run_monitored_phase(
    name: str,
    command: Sequence[str],
    *,
    cwd: Path | None = None,
    interval_seconds: float = DEFAULT_INTERVAL_SECONDS,
    include_gradle_daemons: bool = True,
    process_sampler: Callable[[], list[ProcessSample]] = sample_all_processes,
    cgroup_reader: Callable[[], CgroupMemoryInfo | None] = read_cgroup_memory,
    stream_output: bool = True,
) -> PhaseResult:
    """Execute one command while continuously sampling aggregate memory."""
    self_pid = os.getpid()
    start = time.monotonic()

    stdout_target = None if stream_output else subprocess.DEVNULL
    stderr_target = None if stream_output else subprocess.DEVNULL

    proc = subprocess.Popen(
        list(command),
        cwd=str(cwd) if cwd is not None else None,
        stdout=stdout_target,
        stderr=stderr_target,
    )

    sample_count = 0
    peak_rss = 0
    peak_swap = 0
    peak_rss_plus_swap = 0
    peak_cgroup_current: int | None = None
    peak_cgroup_peak: int | None = None
    peak_processes: tuple[ProcessSample, ...] = ()

    def record_sample() -> None:
        nonlocal sample_count, peak_rss, peak_swap, peak_rss_plus_swap
        nonlocal peak_cgroup_current, peak_cgroup_peak, peak_processes
        snap = build_memory_snapshot(
            process_sampler(),
            proc.pid,
            include_gradle_daemons=include_gradle_daemons,
            exclude_pids=(self_pid,),
            cgroup_info=cgroup_reader(),
        )
        sample_count += 1
        if snap.aggregate_rss_bytes >= peak_rss:
            if snap.aggregate_rss_bytes > peak_rss or not peak_processes:
                peak_processes = snap.top_processes
            peak_rss = snap.aggregate_rss_bytes
        if snap.aggregate_swap_bytes > peak_swap:
            peak_swap = snap.aggregate_swap_bytes
        if snap.aggregate_rss_plus_swap_bytes > peak_rss_plus_swap:
            peak_rss_plus_swap = snap.aggregate_rss_plus_swap_bytes
        if snap.cgroup_current_bytes is not None:
            if peak_cgroup_current is None or snap.cgroup_current_bytes > peak_cgroup_current:
                peak_cgroup_current = snap.cgroup_current_bytes
        if snap.cgroup_peak_bytes is not None:
            if peak_cgroup_peak is None or snap.cgroup_peak_bytes > peak_cgroup_peak:
                peak_cgroup_peak = snap.cgroup_peak_bytes

    while True:
        record_sample()
        exit_code = proc.poll()
        if exit_code is not None:
            break
        time.sleep(interval_seconds)

    duration = max(0.0, time.monotonic() - start)
    return PhaseResult(
        name=name,
        command=tuple(command),
        exit_code=exit_code,
        duration_seconds=duration,
        samples=sample_count,
        peak_rss_bytes=peak_rss,
        peak_swap_bytes=peak_swap,
        peak_rss_plus_swap_bytes=peak_rss_plus_swap,
        peak_cgroup_current_bytes=peak_cgroup_current,
        peak_cgroup_peak_bytes=peak_cgroup_peak,
        peak_processes=peak_processes,
    )


def build_verification_report(
    phases: Sequence[PhaseResult],
    *,
    budget_gib: float = DEFAULT_BUDGET_GIB,
    meminfo: MeminfoSnapshot | None = None,
    cgroup_limit_bytes: int | None = None,
) -> VerificationReport:
    """Aggregate per-phase results into a VerificationReport."""
    budget_bytes = int(round(budget_gib * BYTES_PER_GIB))
    overall_rss = max((p.peak_rss_bytes for p in phases), default=0)
    overall_swap = max((p.peak_swap_bytes for p in phases), default=0)
    overall_rss_swap = max((p.peak_rss_plus_swap_bytes for p in phases), default=0)
    cgroup_peaks = [p.peak_cgroup_peak_bytes for p in phases if p.peak_cgroup_peak_bytes is not None]
    overall_cgroup_peak = max(cgroup_peaks) if cgroup_peaks else None
    return VerificationReport(
        budget_gib=budget_gib,
        budget_bytes=budget_bytes,
        overall_peak_rss_bytes=overall_rss,
        overall_peak_swap_bytes=overall_swap,
        overall_peak_rss_plus_swap_bytes=overall_rss_swap,
        overall_cgroup_peak_bytes=overall_cgroup_peak,
        phases=tuple(phases),
        meminfo=meminfo,
        cgroup_limit_bytes=cgroup_limit_bytes,
    )


def format_report(report: VerificationReport) -> str:
    """Render a human-readable summary of per-phase and overall peak memory."""
    lines: list[str] = []
    lines.append("=== Gradle Peak Memory Verification Summary ===")
    if report.meminfo is not None:
        lines.append(
            f"Host/Container RAM: total={format_gib(report.meminfo.mem_total_bytes)} "
            f"available={format_gib(report.meminfo.mem_available_bytes)} "
            f"swap_total={format_gib(report.meminfo.swap_total_bytes)}"
        )
    if report.cgroup_limit_bytes is not None:
        lines.append(f"cgroup memory.max:  {format_gib(report.cgroup_limit_bytes)}")
    lines.append(f"Memory budget:      {report.budget_gib:.2f} GiB")
    lines.append("")

    for phase in report.phases:
        status = "PASS" if phase.exit_code == 0 else f"FAIL(exit={phase.exit_code})"
        cgroup_str = (
            f" cgroup_peak={format_gib(phase.peak_cgroup_peak_bytes)}"
            if phase.peak_cgroup_peak_bytes is not None
            else ""
        )
        lines.append(
            f"  [{phase.name}] {status} | "
            f"peak_rss={format_gib(phase.peak_rss_bytes)} "
            f"({format_mib(phase.peak_rss_bytes)}) | "
            f"peak_swap={format_mib(phase.peak_swap_bytes)} | "
            f"peak_rss+swap={format_gib(phase.peak_rss_plus_swap_bytes)}"
            f"{cgroup_str} | "
            f"duration={phase.duration_seconds:.1f}s (samples={phase.samples})"
        )
        if phase.peak_processes:
            top_desc = ", ".join(
                f"{proc.role}(pid={proc.pid}, rss={format_mib(proc.rss_bytes)}, swap={format_mib(proc.swap_bytes)})"
                for proc in phase.peak_processes[:4]
            )
            lines.append(f"      peak processes: {top_desc}")

    lines.append("")
    headroom_sign = "+" if report.headroom_bytes >= 0 else "-"
    headroom_abs = abs(report.headroom_bytes)
    budget_status = "OK" if report.within_budget else "EXCEEDED"
    lines.append(
        f"Overall peak RSS:   {format_gib(report.overall_peak_rss_bytes)} / "
        f"{report.budget_gib:.2f} GiB [{budget_status}, headroom {headroom_sign}{format_gib(headroom_abs)}]"
    )
    lines.append(
        f"Overall RSS+Swap:   {format_gib(report.overall_peak_rss_plus_swap_bytes)} "
        f"(peak swap {format_mib(report.overall_peak_swap_bytes)})"
    )
    if report.overall_cgroup_peak_bytes is not None:
        lines.append(f"Overall cgroup peak: {format_gib(report.overall_cgroup_peak_bytes)}")
    return "\n".join(lines)


def parse_phase_spec(spec: str) -> tuple[str, tuple[str, ...]]:
    """Parse a ``name=task1,task2`` phase specification."""
    if "=" not in spec:
        raise ValueError(f"Invalid --phase value {spec!r}; expected 'name=task1,task2'.")
    name, raw_tasks = spec.split("=", 1)
    name = name.strip()
    tasks = tuple(task.strip() for task in raw_tasks.split(",") if task.strip())
    if not name or not tasks:
        raise ValueError(f"Invalid --phase value {spec!r}; name and at least one task are required.")
    return name, tasks


def build_gradle_command(
    gradlew_path: Path,
    tasks: Sequence[str],
    *,
    extra_gradle_args: Sequence[str] = (),
    no_daemon: bool = False,
) -> tuple[str, ...]:
    """Construct a ./gradlew command line for a phase."""
    cmd: list[str] = [str(gradlew_path), *tasks]
    if no_daemon and "--no-daemon" not in extra_gradle_args:
        cmd.append("--no-daemon")
    cmd.extend(extra_gradle_args)
    return tuple(cmd)


def report_to_json(report: VerificationReport) -> str:
    """Serialize a VerificationReport to indented JSON."""
    payload = asdict(report)
    payload["all_phases_passed"] = report.all_phases_passed
    payload["within_budget"] = report.within_budget
    payload["headroom_bytes"] = report.headroom_bytes
    return json.dumps(payload, indent=2)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Measure per-phase and overall peak RSS for Gradle compile, test, "
            "and lint tasks against an 8 GB container memory budget."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory containing gradlew.",
    )
    parser.add_argument(
        "--phase",
        action="append",
        default=[],
        help=(
            "Phase spec in 'name=task1,task2' format (repeatable). "
            "Defaults to compile=:app:compileDebugKotlin, test=:app:testDebugUnitTest, lint=:app:lintDebug."
        ),
    )
    parser.add_argument(
        "--combined",
        action="store_true",
        help="Run all phase tasks in a single ./gradlew invocation (matches CI app-test-and-lint).",
    )
    parser.add_argument(
        "--no-daemon",
        action="store_true",
        help="Pass --no-daemon to ./gradlew invocations.",
    )
    parser.add_argument(
        "--gradle-arg",
        action="append",
        default=[],
        help="Extra argument forwarded to ./gradlew (repeatable).",
    )
    parser.add_argument(
        "--cmd",
        nargs=argparse.REMAINDER,
        default=None,
        help="Run an arbitrary command instead of Gradle phases (must be last flag).",
    )
    parser.add_argument(
        "--budget-gib",
        type=float,
        default=DEFAULT_BUDGET_GIB,
        help=f"Peak RSS budget in GiB (default: {DEFAULT_BUDGET_GIB}).",
    )
    parser.add_argument(
        "--interval",
        type=float,
        default=DEFAULT_INTERVAL_SECONDS,
        help=f"Sampling interval in seconds (default: {DEFAULT_INTERVAL_SECONDS}).",
    )
    parser.add_argument(
        "--no-include-gradle-daemons",
        action="store_true",
        help="Only sample direct descendants of the spawned process instead of also matching detached Gradle/Kotlin daemons.",
    )
    parser.add_argument(
        "--enforce-budget",
        action="store_true",
        help="Exit non-zero if overall peak RSS exceeds --budget-gib.",
    )
    parser.add_argument(
        "--json-out",
        type=Path,
        default=None,
        help="Optional path to write JSON measurement report.",
    )
    parser.add_argument(
        "--quiet",
        action="store_true",
        help="Suppress child command stdout/stderr and print only the summary.",
    )
    args = parser.parse_args(argv)

    if args.budget_gib <= 0:
        print("measure_gradle_memory error: --budget-gib must be positive.", file=sys.stderr)
        return 2
    if args.interval <= 0:
        print("measure_gradle_memory error: --interval must be positive.", file=sys.stderr)
        return 2

    include_daemons = not args.no_include_gradle_daemons
    phase_commands: list[tuple[str, tuple[str, ...]]] = []

    if args.cmd:
        cmd_tokens = [tok for tok in args.cmd if tok != "--"]
        if not cmd_tokens:
            print("measure_gradle_memory error: --cmd requires a command.", file=sys.stderr)
            return 2
        phase_commands.append(("custom", tuple(cmd_tokens)))
    else:
        gradlew = args.repo_root / "gradlew"
        if not gradlew.is_file():
            print(f"measure_gradle_memory error: gradlew not found at {gradlew}", file=sys.stderr)
            return 2
        if args.phase:
            try:
                parsed_phases = [parse_phase_spec(spec) for spec in args.phase]
            except ValueError as exc:
                print(f"measure_gradle_memory error: {exc}", file=sys.stderr)
                return 2
        else:
            parsed_phases = list(DEFAULT_PHASES)

        extra_args = list(args.gradle_arg)
        if not extra_args:
            extra_args = ["--dependency-verification=strict", "--build-cache", "--stacktrace"]

        if args.combined:
            all_tasks: list[str] = []
            for _phase_name, tasks in parsed_phases:
                all_tasks.extend(tasks)
            phase_commands.append(
                (
                    "combined",
                    build_gradle_command(
                        gradlew,
                        all_tasks,
                        extra_gradle_args=extra_args,
                        no_daemon=args.no_daemon,
                    ),
                )
            )
        else:
            for phase_name, tasks in parsed_phases:
                phase_commands.append(
                    (
                        phase_name,
                        build_gradle_command(
                            gradlew,
                            tasks,
                            extra_gradle_args=extra_args,
                            no_daemon=args.no_daemon,
                        ),
                    )
                )

    meminfo = read_proc_meminfo()
    cgroup_initial = read_cgroup_memory()

    results: list[PhaseResult] = []
    for phase_name, command in phase_commands:
        if not args.quiet:
            print(f"[measure_gradle_memory] Running phase '{phase_name}': {' '.join(command)}", flush=True)
        result = run_monitored_phase(
            phase_name,
            command,
            cwd=args.repo_root,
            interval_seconds=args.interval,
            include_gradle_daemons=include_daemons,
            stream_output=not args.quiet,
        )
        results.append(result)
        if result.exit_code != 0:
            break

    report = build_verification_report(
        results,
        budget_gib=args.budget_gib,
        meminfo=meminfo,
        cgroup_limit_bytes=cgroup_initial.limit_bytes if cgroup_initial else None,
    )
    print(format_report(report))

    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(report_to_json(report) + "\n", encoding="utf-8")

    if not report.all_phases_passed:
        return 1
    if args.enforce_budget and not report.within_budget:
        print(
            f"measure_gradle_memory error: peak RSS {format_gib(report.overall_peak_rss_bytes)} "
            f"exceeded budget {report.budget_gib:.2f} GiB.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
