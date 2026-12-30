#!/usr/bin/env python3
"""Parallel Python standard-library unittest runner for tools/ci and tools/opensim.

Discovers test modules across the configured suite directories and executes each
module in an isolated Python subprocess using a bounded worker pool. Modules are
scheduled largest-first (LPT) to reduce tail latency, and an inner worker budget
is propagated via ``LINKPOINT_HELPER_TEST_INNER_WORKERS`` so nested thread pools
(such as ``_ParallelTestSuite`` in ``tools/ci/test_check_repo_guardrails.py``)
do not oversubscribe CPU cores.
"""

from __future__ import annotations

import argparse
import ast
from concurrent.futures import FIRST_COMPLETED, Future, ThreadPoolExecutor, wait
from dataclasses import dataclass, replace
import fnmatch
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from typing import Sequence
import unittest

DEFAULT_SUITES: tuple[str, ...] = ("tools/ci", "tools/opensim")
DEFAULT_PATTERN = "test*.py"
DEFAULT_TIMEOUT_SECONDS = 780.0
DEFAULT_SPLIT_MIN_BYTES = 120_000
DEFAULT_SPLIT_MIN_TESTS = 50
WORKERS_ENV_VAR = "LINKPOINT_HELPER_TEST_WORKERS"
INNER_WORKERS_ENV_VAR = "LINKPOINT_HELPER_TEST_INNER_WORKERS"

_PARALLEL_UNITTEST_MODULE = "parallel_unittest"
_SELF_PARALLEL_CALL_NAMES: frozenset[str] = frozenset(
    {
        "load_parallel_tests",
        "ParallelTestSuite",
    }
)
_RAN_TESTS_RE = re.compile(r"^Ran (\d+) tests? in ", re.MULTILINE)
_BOILERPLATE_LINE_RES: tuple[re.Pattern[str], ...] = (
    re.compile(r"^[.FsExu]+$"),
    re.compile(r"^-{10,}$"),
    re.compile(r"^Ran \d+ tests? in "),
    re.compile(r"^OK(?: \(.*\))?$"),
)


@dataclass(frozen=True)
class DiscoveredModule:
    suite_dir: Path
    file_path: Path
    rel_path: str
    size_bytes: int
    self_parallel: bool = False
    test_method_count: int = 0
    slice_index: int | None = None
    slice_count: int = 1

    @property
    def display_name(self) -> str:
        if self.slice_index is not None and self.slice_count > 1:
            return f"{self.rel_path} [slice {self.slice_index + 1}/{self.slice_count}]"
        return self.rel_path


@dataclass(frozen=True)
class ModuleResult:
    module: DiscoveredModule
    returncode: int
    duration_seconds: float
    tests_run: int
    stdout: str
    stderr: str
    timed_out: bool = False

    @property
    def passed(self) -> bool:
        return not self.timed_out and self.returncode == 0


def _parse_positive_int(raw: str | None) -> int | None:
    if raw is None:
        return None
    text = raw.strip()
    if not text:
        return None
    try:
        value = int(text)
    except ValueError:
        return None
    return value if value >= 1 else None


def resolve_worker_budgets(
    *,
    requested_workers: int | None = None,
    requested_inner_workers: int | None = None,
    cpu_count: int | None = None,
    module_count: int | None = None,
    env: dict[str, str] | None = None,
) -> tuple[int, int]:
    """Compute (outer_workers, inner_workers) without oversubscribing CPU cores."""
    source_env = os.environ if env is None else env
    cpus = max(1, cpu_count if cpu_count is not None else (os.cpu_count() or 4))

    outer = requested_workers
    if outer is None:
        outer = _parse_positive_int(source_env.get(WORKERS_ENV_VAR))
    if outer is None:
        outer = min(cpus, 8)
    outer = max(1, outer)
    if module_count is not None and module_count > 0:
        outer = min(outer, module_count)

    inner = requested_inner_workers
    if inner is None:
        inner = _parse_positive_int(source_env.get(INNER_WORKERS_ENV_VAR))
    if inner is None:
        inner = max(1, cpus // outer)
    inner = max(1, inner)

    return outer, inner


def _inspect_module_source(source_text: str) -> tuple[bool, int]:
    """Return (self_parallel, test_method_count) by inspecting the module AST.

    A module is considered ``self_parallel`` only when its AST imports
    ``parallel_unittest`` or invokes ``load_parallel_tests`` /
    ``ParallelTestSuite``. Comments and string literals are ignored.
    """
    try:
        tree = ast.parse(source_text)
    except SyntaxError:
        return False, 0

    self_parallel = False
    test_method_count = 0

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                if (
                    alias.name == _PARALLEL_UNITTEST_MODULE
                    or alias.name.endswith(f".{_PARALLEL_UNITTEST_MODULE}")
                ):
                    self_parallel = True
        elif isinstance(node, ast.ImportFrom):
            mod_name = node.module or ""
            if (
                mod_name == _PARALLEL_UNITTEST_MODULE
                or mod_name.endswith(f".{_PARALLEL_UNITTEST_MODULE}")
            ):
                self_parallel = True
            else:
                for alias in node.names:
                    if (
                        alias.name == _PARALLEL_UNITTEST_MODULE
                        or alias.name in _SELF_PARALLEL_CALL_NAMES
                    ):
                        self_parallel = True
        elif isinstance(node, ast.Call):
            func = node.func
            if isinstance(func, ast.Name) and func.id in _SELF_PARALLEL_CALL_NAMES:
                self_parallel = True
            elif isinstance(func, ast.Attribute) and func.attr in _SELF_PARALLEL_CALL_NAMES:
                self_parallel = True
        elif isinstance(node, ast.ClassDef):
            for item in node.body:
                if isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef)) and item.name.startswith("test"):
                    test_method_count += 1

    return self_parallel, test_method_count


def discover_test_modules(
    repo_root: Path,
    suites: Sequence[str],
    pattern: str = DEFAULT_PATTERN,
) -> list[DiscoveredModule]:
    """Discover matching Python test modules under each suite directory.

    Modules are ordered by descending file size (LPT heuristic) with relative
    path as a deterministic tie-breaker.
    """
    discovered: list[DiscoveredModule] = []
    seen: set[Path] = set()

    for suite in suites:
        suite_path = (repo_root / suite).resolve()
        if not suite_path.is_dir():
            raise FileNotFoundError(f"Test suite directory does not exist: {suite}")

        for dirpath, dirnames, filenames in os.walk(suite_path):
            dirnames[:] = sorted(
                d for d in dirnames if d != "__pycache__" and not d.startswith(".")
            )
            current_dir = Path(dirpath)
            for filename in sorted(filenames):
                if not filename.endswith(".py"):
                    continue
                if not fnmatch.fnmatch(filename, pattern):
                    continue
                file_path = (current_dir / filename).resolve()
                if file_path in seen:
                    continue
                seen.add(file_path)
                try:
                    rel_path = file_path.relative_to(repo_root.resolve()).as_posix()
                except ValueError:
                    rel_path = str(file_path)
                size_bytes = file_path.stat().st_size
                try:
                    source_text = file_path.read_text(encoding="utf-8", errors="ignore")
                    self_parallel, test_method_count = _inspect_module_source(source_text)
                except OSError:
                    self_parallel, test_method_count = False, 0
                discovered.append(
                    DiscoveredModule(
                        suite_dir=suite_path,
                        file_path=file_path,
                        rel_path=rel_path,
                        size_bytes=size_bytes,
                        self_parallel=self_parallel,
                        test_method_count=test_method_count,
                    )
                )

    discovered.sort(key=lambda mod: (-mod.size_bytes, mod.rel_path))
    return discovered


def partition_modules_for_shard(
    modules: Sequence[DiscoveredModule],
    *,
    shard_index: int,
    shard_count: int,
    split_min_bytes: int = DEFAULT_SPLIT_MIN_BYTES,
    split_min_tests: int = DEFAULT_SPLIT_MIN_TESTS,
) -> list[DiscoveredModule]:
    """Deterministically partition discovered modules for one CI shard.

    Large single-class, multi-class, and self-parallel modules are sliced across
    all ``shard_count`` shards (one disjoint slice per shard) so no single shard
    carries a disproportionate tail. Remaining whole modules are distributed
    across shards using deterministic greedy LPT bin-packing by descending file
    size.
    """
    if shard_count < 1:
        raise ValueError(f"shard_count must be >= 1, got {shard_count}")
    if shard_index < 0 or shard_index >= shard_count:
        raise ValueError(
            f"shard_index must be in [0, {shard_count - 1}], got {shard_index}"
        )
    if shard_count == 1:
        return list(modules)

    ordered = sorted(modules, key=lambda mod: (-mod.size_bytes, mod.rel_path))
    shard_buckets: list[list[DiscoveredModule]] = [[] for _ in range(shard_count)]
    shard_loads = [0] * shard_count

    for mod in ordered:
        should_split = mod.test_method_count >= shard_count and (
            mod.self_parallel
            or mod.size_bytes >= split_min_bytes
            or mod.test_method_count >= split_min_tests
        )
        if should_split:
            slice_weight = max(1, mod.size_bytes // shard_count)
            for idx in range(shard_count):
                shard_buckets[idx].append(
                    replace(
                        mod,
                        size_bytes=slice_weight,
                        slice_index=idx,
                        slice_count=shard_count,
                    )
                )
                shard_loads[idx] += slice_weight
        else:
            target = min(range(shard_count), key=lambda idx: (shard_loads[idx], idx))
            shard_buckets[target].append(mod)
            shard_loads[target] += mod.size_bytes

    selected = shard_buckets[shard_index]
    selected.sort(
        key=lambda mod: (
            -mod.size_bytes,
            mod.rel_path,
            mod.slice_index if mod.slice_index is not None else -1,
        )
    )
    return selected


def _collect_test_cases(suite: unittest.TestSuite) -> list[unittest.TestCase]:
    cases: list[unittest.TestCase] = []
    for item in suite:
        if isinstance(item, unittest.TestSuite):
            cases.extend(_collect_test_cases(item))
        else:
            cases.append(item)
    return cases


def _filter_test_suite(
    suite: unittest.TestSuite,
    selected_case_ids: set[int],
) -> unittest.TestSuite:
    filtered_children: list[unittest.TestCase | unittest.TestSuite] = []
    for item in suite:
        if isinstance(item, unittest.TestSuite):
            sub_suite = _filter_test_suite(item, selected_case_ids)
            if sub_suite.countTestCases() > 0:
                filtered_children.append(sub_suite)
        elif id(item) in selected_case_ids:
            filtered_children.append(item)

    suite_cls = type(suite)
    if suite_cls is unittest.TestSuite:
        return unittest.TestSuite(filtered_children)
    try:
        return suite_cls(filtered_children)
    except TypeError:
        return unittest.TestSuite(filtered_children)


def _run_module_slice(
    *,
    suite_dir: Path,
    module_file: Path,
    slice_index: int,
    slice_count: int,
    verbose: bool = False,
) -> int:
    """Execute one deterministic test-case slice of a single module."""
    if slice_count < 1 or slice_index < 0 or slice_index >= slice_count:
        print(
            f"run_helper_tests error: invalid slice {slice_index}/{slice_count}",
            file=sys.stderr,
        )
        return 2

    resolved_suite = suite_dir.resolve()
    resolved_file = module_file.resolve()
    script_dir = Path(__file__).resolve().parent
    if script_dir != resolved_suite:
        script_dir_str = str(script_dir)
        sys.path[:] = [p for p in sys.path if Path(p).resolve() != script_dir and p != script_dir_str]

    loader = unittest.TestLoader()
    discovered_suite = loader.discover(
        start_dir=str(resolved_file.parent),
        pattern=resolved_file.name,
        top_level_dir=str(resolved_suite),
    )
    all_cases = _collect_test_cases(discovered_suite)
    ranked = sorted(
        enumerate(all_cases),
        key=lambda pair: (pair[1].id(), pair[0]),
    )
    selected_case_ids = {
        id(case)
        for rank, (_, case) in enumerate(ranked)
        if rank % slice_count == slice_index
    }
    filtered_suite = _filter_test_suite(discovered_suite, selected_case_ids)
    runner = unittest.TextTestRunner(verbosity=2 if verbose else 1)
    result = runner.run(filtered_suite)
    return 0 if result.wasSuccessful() else 1


def _parse_tests_run(stderr: str) -> int:
    matches = _RAN_TESTS_RE.findall(stderr)
    if not matches:
        return 0
    return sum(int(count) for count in matches)


def _extract_non_boilerplate_stderr(stderr: str) -> str:
    extra_lines: list[str] = []
    for line in stderr.splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        if any(regex.match(stripped) for regex in _BOILERPLATE_LINE_RES):
            continue
        extra_lines.append(line)
    return "\n".join(extra_lines)


def run_module(
    module: DiscoveredModule,
    *,
    repo_root: Path,
    inner_workers: int,
    timeout_seconds: float | None = DEFAULT_TIMEOUT_SECONDS,
    python_executable: str = sys.executable,
    verbose: bool = False,
) -> ModuleResult:
    """Execute one discovered test module in an isolated unittest subprocess."""
    if module.slice_index is not None and module.slice_count > 1:
        cmd = [
            python_executable,
            str(Path(__file__).resolve()),
            "--_run-module-slice",
            "--suite-dir",
            str(module.suite_dir),
            "--module-file",
            str(module.file_path),
            "--slice-index",
            str(module.slice_index),
            "--slice-count",
            str(module.slice_count),
        ]
    else:
        cmd = [
            python_executable,
            "-m",
            "unittest",
            "discover",
            "-s",
            str(module.file_path.parent),
            "-p",
            module.file_path.name,
            "-t",
            str(module.suite_dir),
        ]
    if verbose:
        cmd.append("-v")

    env = dict(os.environ)
    env[INNER_WORKERS_ENV_VAR] = str(inner_workers)

    timeout = None if timeout_seconds is None or timeout_seconds <= 0 else timeout_seconds
    started = time.monotonic()
    try:
        completed = subprocess.run(
            cmd,
            cwd=str(repo_root),
            env=env,
            capture_output=True,
            text=True,
            check=False,
            timeout=timeout,
        )
        duration = time.monotonic() - started
        return ModuleResult(
            module=module,
            returncode=completed.returncode,
            duration_seconds=duration,
            tests_run=_parse_tests_run(completed.stderr),
            stdout=completed.stdout,
            stderr=completed.stderr,
            timed_out=False,
        )
    except subprocess.TimeoutExpired as exc:
        duration = time.monotonic() - started
        stdout_text = (
            exc.stdout.decode("utf-8", errors="replace")
            if isinstance(exc.stdout, bytes)
            else (exc.stdout or "")
        )
        stderr_text = (
            exc.stderr.decode("utf-8", errors="replace")
            if isinstance(exc.stderr, bytes)
            else (exc.stderr or "")
        )
        timeout_msg = f"Module timed out after {timeout_seconds:.1f}s."
        combined_stderr = f"{stderr_text.rstrip()}\n{timeout_msg}".strip()
        return ModuleResult(
            module=module,
            returncode=124,
            duration_seconds=duration,
            tests_run=_parse_tests_run(stderr_text),
            stdout=stdout_text,
            stderr=combined_stderr,
            timed_out=True,
        )


def run_all_modules(
    modules: Sequence[DiscoveredModule],
    *,
    repo_root: Path,
    workers: int,
    inner_workers: int,
    self_parallel_inner_workers: int | None = None,
    prefer_full_pool_for_largest_self_parallel: bool = False,
    timeout_seconds: float | None = DEFAULT_TIMEOUT_SECONDS,
    python_executable: str = sys.executable,
    verbose: bool = False,
) -> list[ModuleResult]:
    """Run all discovered modules concurrently within a single slot-bounded pool.

    Standard modules consume 1 worker slot and receive ``inner_workers``.
    Modules that implement their own internal thread pool (detected via
    ``LINKPOINT_HELPER_TEST_INNER_WORKERS`` or ``parallel_unittest``) start
    immediately alongside standard modules, receive ``self_parallel_inner_workers``
    (or ``inner_workers`` when unset), and reserve up to ``workers`` slots so
    total concurrent worker slots stay bounded to ``workers``. By default at the
    CLI level, the largest self-parallel module starts first with the entire
    outer pool: unlike fixed mixed scheduling, this lets its long-running tail
    use all slots after short standard modules would otherwise finish. Explicit
    inner-worker budgets retain the mixed scheduling policy.
    """
    if not modules:
        return []

    slot_budget = max(1, workers)
    dedicated_inner = max(
        1,
        self_parallel_inner_workers if self_parallel_inner_workers is not None else inner_workers,
    )
    standard_inner = max(1, inner_workers)
    full_pool_module = None
    if prefer_full_pool_for_largest_self_parallel and slot_budget > 1 and len(modules) > 1:
        full_pool_module = min(
            (mod for mod in modules if mod.self_parallel),
            key=lambda mod: (-mod.size_bytes, mod.rel_path),
            default=None,
        )

    def _module_budget(mod: DiscoveredModule) -> tuple[int, int]:
        if mod is full_pool_module:
            return slot_budget, slot_budget
        if mod.self_parallel:
            return min(slot_budget, dedicated_inner), dedicated_inner
        return 1, standard_inner

    if slot_budget <= 1 or len(modules) == 1:
        results = [
            run_module(
                mod,
                repo_root=repo_root,
                inner_workers=_module_budget(mod)[1],
                timeout_seconds=timeout_seconds,
                python_executable=python_executable,
                verbose=verbose,
            )
            for mod in modules
        ]
        results.sort(
            key=lambda res: (
                res.module.rel_path,
                res.module.slice_index if res.module.slice_index is not None else -1,
            )
        )
        return results

    pending = list(modules)
    if full_pool_module is not None:
        pending.remove(full_pool_module)
        pending.insert(0, full_pool_module)
    available_slots = slot_budget
    in_flight: dict[Future[ModuleResult], int] = {}
    results: list[ModuleResult] = []

    with ThreadPoolExecutor(max_workers=slot_budget) as executor:
        while pending or in_flight:
            dispatched_any = False
            idx = 0
            while idx < len(pending) and available_slots > 0:
                mod = pending[idx]
                slot_cost, mod_inner = _module_budget(mod)
                if slot_cost <= available_slots:
                    pending.pop(idx)
                    available_slots -= slot_cost
                    future = executor.submit(
                        run_module,
                        mod,
                        repo_root=repo_root,
                        inner_workers=mod_inner,
                        timeout_seconds=timeout_seconds,
                        python_executable=python_executable,
                        verbose=verbose,
                    )
                    in_flight[future] = slot_cost
                    dispatched_any = True
                else:
                    idx += 1

            if not in_flight:
                if not dispatched_any and pending:
                    # Fallback safety: should never occur because slot_cost <= slot_budget.
                    mod = pending.pop(0)
                    slot_cost, mod_inner = _module_budget(mod)
                    available_slots = max(0, available_slots - slot_cost)
                    future = executor.submit(
                        run_module,
                        mod,
                        repo_root=repo_root,
                        inner_workers=mod_inner,
                        timeout_seconds=timeout_seconds,
                        python_executable=python_executable,
                        verbose=verbose,
                    )
                    in_flight[future] = slot_cost
                else:
                    break

            done, _ = wait(in_flight.keys(), return_when=FIRST_COMPLETED)
            for future in done:
                slot_cost = in_flight.pop(future)
                available_slots += slot_cost
                results.append(future.result())

    results.sort(
        key=lambda res: (
            res.module.rel_path,
            res.module.slice_index if res.module.slice_index is not None else -1,
        )
    )
    return results


def _default_repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Run tools/ci and tools/opensim Python unittest suites in parallel.",
    )
    parser.add_argument(
        "--repo-root",
        default=str(_default_repo_root()),
        help="Path to the repository root (default: auto-detected from script path).",
    )
    parser.add_argument(
        "--suite",
        action="append",
        dest="suites",
        default=None,
        help="Relative suite directory to discover tests in (repeatable; default: tools/ci and tools/opensim).",
    )
    parser.add_argument(
        "--pattern",
        default=DEFAULT_PATTERN,
        help=f"Filename glob pattern for unittest discovery (default: {DEFAULT_PATTERN}).",
    )
    parser.add_argument(
        "-j",
        "--workers",
        type=int,
        default=None,
        help=f"Maximum concurrent worker subprocesses (default: ${WORKERS_ENV_VAR} or min(cpu_count, 8)).",
    )
    parser.add_argument(
        "--inner-workers",
        type=int,
        default=None,
        help=f"Inner thread-pool budget exported via ${INNER_WORKERS_ENV_VAR} (default: max(1, cpu_count // workers)).",
    )
    parser.add_argument(
        "--timeout",
        type=float,
        default=DEFAULT_TIMEOUT_SECONDS,
        help=f"Per-module timeout in seconds; <= 0 disables timeout (default: {DEFAULT_TIMEOUT_SECONDS:.0f}).",
    )
    parser.add_argument(
        "--shard-index",
        type=int,
        default=0,
        help="0-based CI shard index (default: 0; requires 0 <= shard-index < shard-count).",
    )
    parser.add_argument(
        "--shard-count",
        type=int,
        default=1,
        help="Total number of CI shards to partition discovered tests across (default: 1, unsharded).",
    )
    parser.add_argument(
        "-v",
        "--verbose",
        action="store_true",
        help="Pass -v to unittest and print per-module timings.",
    )
    parser.add_argument("--_run-module-slice", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--suite-dir", default=None, help=argparse.SUPPRESS)
    parser.add_argument("--module-file", default=None, help=argparse.SUPPRESS)
    parser.add_argument("--slice-index", type=int, default=None, help=argparse.SUPPRESS)
    parser.add_argument("--slice-count", type=int, default=None, help=argparse.SUPPRESS)
    args = parser.parse_args(argv)

    if args._run_module_slice:
        if (
            not args.suite_dir
            or not args.module_file
            or args.slice_index is None
            or args.slice_count is None
        ):
            print(
                "run_helper_tests error: --_run-module-slice requires --suite-dir, --module-file, --slice-index, and --slice-count.",
                file=sys.stderr,
            )
            return 2
        return _run_module_slice(
            suite_dir=Path(args.suite_dir),
            module_file=Path(args.module_file),
            slice_index=args.slice_index,
            slice_count=args.slice_count,
            verbose=args.verbose,
        )

    if args.shard_count < 1:
        print(
            f"run_helper_tests error: --shard-count must be >= 1 (got {args.shard_count}).",
            file=sys.stderr,
        )
        return 2
    if args.shard_index < 0 or args.shard_index >= args.shard_count:
        print(
            f"run_helper_tests error: --shard-index must be in [0, {args.shard_count - 1}] (got {args.shard_index}).",
            file=sys.stderr,
        )
        return 2

    repo_root = Path(args.repo_root).resolve()
    suites = tuple(args.suites) if args.suites else DEFAULT_SUITES

    try:
        all_modules = discover_test_modules(repo_root, suites, pattern=args.pattern)
    except FileNotFoundError as exc:
        print(f"run_helper_tests error: {exc}", file=sys.stderr)
        return 2

    if not all_modules:
        print(
            f"run_helper_tests error: no test modules matching '{args.pattern}' found under {', '.join(suites)}.",
            file=sys.stderr,
        )
        return 1

    modules = partition_modules_for_shard(
        all_modules,
        shard_index=args.shard_index,
        shard_count=args.shard_count,
    )
    shard_suffix = (
        f" (shard {args.shard_index + 1}/{args.shard_count})"
        if args.shard_count > 1
        else ""
    )
    if not modules:
        workers, inner_workers = resolve_worker_budgets(
            requested_workers=args.workers,
            requested_inner_workers=args.inner_workers,
            module_count=1,
        )
        print(
            f"[run_helper_tests] Ran 0 tests across 0 modules{shard_suffix} "
            f"in 0.00s (0 passed, 0 failed, workers={workers}, inner_workers={inner_workers})."
        )
        return 0

    workers, inner_workers = resolve_worker_budgets(
        requested_workers=args.workers,
        requested_inner_workers=args.inner_workers,
        module_count=len(modules),
    )
    explicit_inner = (
        args.inner_workers
        if args.inner_workers is not None
        else _parse_positive_int(os.environ.get(INNER_WORKERS_ENV_VAR))
    )
    if explicit_inner is not None:
        self_parallel_inner = explicit_inner
    elif len(modules) == 1:
        self_parallel_inner = min(max(1, os.cpu_count() or 4), 8)
    elif workers >= 2:
        self_parallel_inner = min(workers - 1, max(1, (workers * 3) // 4))
    else:
        self_parallel_inner = 1

    started = time.monotonic()
    results = run_all_modules(
        modules,
        repo_root=repo_root,
        workers=workers,
        inner_workers=inner_workers,
        self_parallel_inner_workers=self_parallel_inner,
        prefer_full_pool_for_largest_self_parallel=explicit_inner is None,
        timeout_seconds=args.timeout,
        verbose=args.verbose,
    )
    wall_seconds = time.monotonic() - started

    total_tests = sum(res.tests_run for res in results)
    failed_results = [res for res in results if not res.passed]
    passed_count = len(results) - len(failed_results)

    for res in results:
        if res.passed:
            if args.verbose:
                print(
                    f"[PASS] {res.module.display_name} ({res.tests_run} tests, {res.duration_seconds:.2f}s)"
                )
            if res.stdout:
                sys.stdout.write(res.stdout)
                if not res.stdout.endswith("\n"):
                    sys.stdout.write("\n")
            sys.stdout.flush()
            extra_stderr = _extract_non_boilerplate_stderr(res.stderr)
            if extra_stderr:
                print(extra_stderr, file=sys.stderr)
                sys.stderr.flush()
        else:
            sys.stdout.flush()
            status_label = "TIMEOUT" if res.timed_out else f"FAIL exit={res.returncode}"
            print(
                f"[{status_label}] {res.module.display_name} ({res.duration_seconds:.2f}s)",
                file=sys.stderr,
            )
            if res.stdout:
                sys.stdout.write(res.stdout)
                if not res.stdout.endswith("\n"):
                    sys.stdout.write("\n")
                sys.stdout.flush()
            if res.stderr:
                sys.stderr.write(res.stderr)
                if not res.stderr.endswith("\n"):
                    sys.stderr.write("\n")
                sys.stderr.flush()

    summary = (
        f"[run_helper_tests] Ran {total_tests} tests across {len(results)} modules{shard_suffix} "
        f"in {wall_seconds:.2f}s ({passed_count} passed, {len(failed_results)} failed, "
        f"workers={workers}, inner_workers={inner_workers})."
    )
    if failed_results:
        print(summary, file=sys.stderr)
        return 1

    print(summary)
    return 0


if __name__ == "__main__":
    sys.exit(main())
