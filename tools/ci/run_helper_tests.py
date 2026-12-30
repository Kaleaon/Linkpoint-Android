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
from dataclasses import dataclass, field, replace
import fnmatch
import json
import math
import os
from pathlib import Path
import re
import statistics
import subprocess
import sys
import tempfile
import threading
import time
from typing import Mapping, Sequence
import unittest

DEFAULT_SUITES: tuple[str, ...] = ("tools/ci", "tools/opensim")
DEFAULT_PATTERN = "test*.py"
DEFAULT_TIMEOUT_SECONDS = 780.0
DEFAULT_SPLIT_MIN_BYTES = 120_000
DEFAULT_SPLIT_MIN_TESTS = 50
DEFAULT_TIMINGS_MANIFEST_REL = "tools/ci/helper_test_shard_timings.json"
TIMINGS_MANIFEST_SCHEMA_VERSION = 1
DEFAULT_FALLBACK_CASE_SECONDS = 0.25
DEFAULT_FALLBACK_MODULE_SECONDS = 1.0
_MIN_WEIGHT_SECONDS = 0.001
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
class TimingManifest:
    module_timings_seconds: dict[str, float]
    test_case_timings_seconds: dict[str, dict[str, float]]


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
    estimated_seconds: float | None = None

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
    case_timings: dict[str, float] = field(default_factory=dict)

    @property
    def passed(self) -> bool:
        return not self.timed_out and self.returncode == 0


def _is_valid_duration(value: object) -> bool:
    return (
        isinstance(value, (int, float))
        and not isinstance(value, bool)
        and math.isfinite(float(value))
        and float(value) >= 0.0
    )


def _seconds_to_weight_ms(seconds: float) -> int:
    return max(1, round(max(_MIN_WEIGHT_SECONDS, float(seconds)) * 1000.0))


def load_timing_manifest(manifest_path: Path | None) -> TimingManifest | None:
    """Load a helper test timing manifest JSON file, returning None if absent."""
    if manifest_path is None or not manifest_path.is_file():
        return None

    try:
        raw_text = manifest_path.read_text(encoding="utf-8")
        doc = json.loads(raw_text)
    except (OSError, ValueError, json.JSONDecodeError):
        return None

    if not isinstance(doc, dict):
        return None
    schema_version = doc.get("schemaVersion")
    if (
        not isinstance(schema_version, int)
        or isinstance(schema_version, bool)
        or schema_version != TIMINGS_MANIFEST_SCHEMA_VERSION
    ):
        return None

    module_timings: dict[str, float] = {}
    raw_modules = doc.get("moduleTimingsSeconds")
    if isinstance(raw_modules, dict):
        for rel_path, duration in raw_modules.items():
            if isinstance(rel_path, str) and rel_path.strip() and _is_valid_duration(duration):
                module_timings[rel_path] = float(duration)

    test_case_timings: dict[str, dict[str, float]] = {}
    raw_cases = doc.get("testCaseTimingsSeconds")
    if isinstance(raw_cases, dict):
        for rel_path, case_map in raw_cases.items():
            if not isinstance(rel_path, str) or not rel_path.strip() or not isinstance(case_map, dict):
                continue
            cleaned_cases: dict[str, float] = {}
            for case_id, duration in case_map.items():
                if isinstance(case_id, str) and case_id.strip() and _is_valid_duration(duration):
                    cleaned_cases[case_id] = float(duration)
            if cleaned_cases:
                test_case_timings[rel_path] = cleaned_cases

    return TimingManifest(
        module_timings_seconds=module_timings,
        test_case_timings_seconds=test_case_timings,
    )


def write_timing_manifest(
    manifest_path: Path,
    *,
    module_timings: Mapping[str, float],
    test_case_timings: Mapping[str, Mapping[str, float]],
    source: str = "tools/ci/run_helper_tests.py",
) -> None:
    """Write a deterministic, sorted JSON timing manifest."""
    sorted_modules: dict[str, float] = {
        rel_path: round(max(0.0, float(duration)), 3)
        for rel_path, duration in sorted(module_timings.items())
        if isinstance(rel_path, str) and rel_path.strip() and _is_valid_duration(duration)
    }
    sorted_cases: dict[str, dict[str, float]] = {}
    total_case_count = 0
    total_case_seconds = 0.0
    for rel_path in sorted(test_case_timings.keys()):
        if not isinstance(rel_path, str) or not rel_path.strip():
            continue
        raw_case_map = test_case_timings[rel_path]
        cleaned = {
            case_id: round(max(0.0, float(duration)), 3)
            for case_id, duration in sorted(raw_case_map.items())
            if isinstance(case_id, str) and case_id.strip() and _is_valid_duration(duration)
        }
        if cleaned:
            sorted_cases[rel_path] = cleaned
            total_case_count += len(cleaned)
            total_case_seconds += sum(cleaned.values())

    payload = {
        "schemaVersion": TIMINGS_MANIFEST_SCHEMA_VERSION,
        "source": source,
        "moduleCount": len(sorted_modules),
        "testCaseCount": total_case_count,
        "totalModuleSeconds": round(sum(sorted_modules.values()), 3),
        "totalTestCaseSeconds": round(total_case_seconds, 3),
        "moduleTimingsSeconds": sorted_modules,
        "testCaseTimingsSeconds": sorted_cases,
    }
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    manifest_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


def compute_fallback_case_weight(case_timings: Mapping[str, float] | None) -> float:
    """Return a deterministic fallback duration for unlisted test cases."""
    if not case_timings:
        return DEFAULT_FALLBACK_CASE_SECONDS
    positive = [
        float(val)
        for val in case_timings.values()
        if _is_valid_duration(val) and float(val) > 0.0
    ]
    if not positive:
        return DEFAULT_FALLBACK_CASE_SECONDS
    return max(_MIN_WEIGHT_SECONDS, float(statistics.median(positive)))


def compute_fallback_module_weight(module_timings: Mapping[str, float] | None) -> float:
    """Return a deterministic fallback duration for unlisted modules."""
    if not module_timings:
        return DEFAULT_FALLBACK_MODULE_SECONDS
    positive = [
        float(val)
        for val in module_timings.values()
        if _is_valid_duration(val) and float(val) > 0.0
    ]
    if not positive:
        return DEFAULT_FALLBACK_MODULE_SECONDS
    return max(_MIN_WEIGHT_SECONDS, float(statistics.median(positive)))


def assign_cases_to_slices(
    cases: Sequence[unittest.TestCase],
    *,
    slice_count: int,
    case_timings: Mapping[str, float] | None = None,
) -> tuple[list[list[unittest.TestCase]], list[float]]:
    """Assign discovered TestCase objects to ``slice_count`` disjoint buckets via deterministic LPT.

    Cases are ordered by manifest duration descending, then ``(case.id(), index)`` ascending,
    and greedily placed into the lowest-load bucket (tie-breaking by lowest bucket index).
    """
    if slice_count < 1:
        raise ValueError(f"slice_count must be >= 1, got {slice_count}")
    fallback_weight = compute_fallback_case_weight(case_timings)
    weighted: list[tuple[int, str, int, unittest.TestCase]] = []
    for index, case in enumerate(cases):
        case_id = case.id()
        raw_weight = case_timings.get(case_id) if case_timings else None
        weight_sec = float(raw_weight) if _is_valid_duration(raw_weight) else fallback_weight
        weighted.append((_seconds_to_weight_ms(weight_sec), case_id, index, case))

    weighted.sort(key=lambda item: (-item[0], item[1], item[2]))

    buckets: list[list[unittest.TestCase]] = [[] for _ in range(slice_count)]
    bucket_loads_ms: list[int] = [0] * slice_count
    for weight_ms, _, _, case in weighted:
        target = min(range(slice_count), key=lambda idx: (bucket_loads_ms[idx], idx))
        buckets[target].append(case)
        bucket_loads_ms[target] += weight_ms
    return buckets, [load_ms / 1000.0 for load_ms in bucket_loads_ms]


def predict_slice_loads(
    case_timings: Mapping[str, float],
    *,
    slice_count: int,
) -> list[float]:
    """Predict LPT slice loads in seconds from known manifest test-case durations."""
    if slice_count < 1:
        raise ValueError(f"slice_count must be >= 1, got {slice_count}")
    fallback_weight = compute_fallback_case_weight(case_timings)
    weighted: list[tuple[int, str]] = []
    for case_id, raw_weight in case_timings.items():
        weight_sec = float(raw_weight) if _is_valid_duration(raw_weight) else fallback_weight
        weighted.append((_seconds_to_weight_ms(weight_sec), case_id))
    weighted.sort(key=lambda item: (-item[0], item[1]))

    bucket_loads_ms: list[int] = [0] * slice_count
    for weight_ms, _ in weighted:
        target = min(range(slice_count), key=lambda idx: (bucket_loads_ms[idx], idx))
        bucket_loads_ms[target] += weight_ms
    return [load_ms / 1000.0 for load_ms in bucket_loads_ms]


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


def _resolve_module_estimated_seconds(
    mod: DiscoveredModule,
    timing_manifest: TimingManifest,
    fallback_module_seconds: float,
) -> float:
    known_mod = timing_manifest.module_timings_seconds.get(mod.rel_path)
    if known_mod is not None and _is_valid_duration(known_mod):
        return max(_MIN_WEIGHT_SECONDS, float(known_mod))
    case_map = timing_manifest.test_case_timings_seconds.get(mod.rel_path)
    if case_map:
        return max(_MIN_WEIGHT_SECONDS, sum(float(v) for v in case_map.values()))
    return fallback_module_seconds


def _resolve_slice_estimated_seconds(
    mod: DiscoveredModule,
    *,
    shard_count: int,
    timing_manifest: TimingManifest,
    fallback_module_seconds: float,
) -> list[float]:
    case_map = timing_manifest.test_case_timings_seconds.get(mod.rel_path)
    if case_map:
        slice_loads = predict_slice_loads(case_map, slice_count=shard_count)
        total_case_load = sum(slice_loads)
        known_mod = timing_manifest.module_timings_seconds.get(mod.rel_path)
        if (
            mod.self_parallel
            and known_mod is not None
            and _is_valid_duration(known_mod)
            and total_case_load > 0.0
        ):
            # Scale CPU-sum slice weights to wall-time scale for self-parallel modules.
            scale = min(1.0, max(_MIN_WEIGHT_SECONDS, float(known_mod)) / total_case_load)
            return [max(_MIN_WEIGHT_SECONDS, load * scale) for load in slice_loads]
        return [max(_MIN_WEIGHT_SECONDS, load) for load in slice_loads]

    mod_seconds = _resolve_module_estimated_seconds(mod, timing_manifest, fallback_module_seconds)
    per_slice = max(_MIN_WEIGHT_SECONDS, mod_seconds / shard_count)
    return [per_slice] * shard_count


def partition_modules_for_shard(
    modules: Sequence[DiscoveredModule],
    *,
    shard_index: int,
    shard_count: int,
    split_min_bytes: int = DEFAULT_SPLIT_MIN_BYTES,
    split_min_tests: int = DEFAULT_SPLIT_MIN_TESTS,
    timing_manifest: TimingManifest | None = None,
) -> list[DiscoveredModule]:
    """Deterministically partition discovered modules for one CI shard.

    Large single-class, multi-class, and self-parallel modules are sliced across
    all ``shard_count`` shards (one disjoint slice per shard) so no single shard
    carries a disproportionate tail. When a ``timing_manifest`` is provided, both
    whole modules and module slices are weighted using manifest durations via
    deterministic greedy LPT bin-packing; otherwise file size is used as a
    deterministic fallback.
    """
    if shard_count < 1:
        raise ValueError(f"shard_count must be >= 1, got {shard_count}")
    if shard_index < 0 or shard_index >= shard_count:
        raise ValueError(
            f"shard_index must be in [0, {shard_count - 1}], got {shard_index}"
        )
    if shard_count == 1:
        if timing_manifest is None:
            return list(modules)
        fallback_mod = compute_fallback_module_weight(timing_manifest.module_timings_seconds)
        weighted_all = [
            replace(
                mod,
                estimated_seconds=_resolve_module_estimated_seconds(
                    mod, timing_manifest, fallback_mod
                ),
            )
            for mod in modules
        ]
        weighted_all.sort(
            key=lambda mod: (
                -(mod.estimated_seconds if mod.estimated_seconds is not None else 0.0),
                mod.rel_path,
            )
        )
        return weighted_all

    use_manifest = timing_manifest is not None and (
        bool(timing_manifest.module_timings_seconds)
        or bool(timing_manifest.test_case_timings_seconds)
    )
    fallback_mod = (
        compute_fallback_module_weight(timing_manifest.module_timings_seconds)
        if use_manifest and timing_manifest is not None
        else DEFAULT_FALLBACK_MODULE_SECONDS
    )

    if use_manifest and timing_manifest is not None:
        ordered = sorted(
            modules,
            key=lambda mod: (
                -_seconds_to_weight_ms(
                    _resolve_module_estimated_seconds(mod, timing_manifest, fallback_mod)
                ),
                mod.rel_path,
            ),
        )
    else:
        ordered = sorted(modules, key=lambda mod: (-mod.size_bytes, mod.rel_path))

    shard_buckets: list[list[DiscoveredModule]] = [[] for _ in range(shard_count)]
    shard_loads: list[int] = [0] * shard_count

    for mod in ordered:
        should_split = mod.test_method_count >= shard_count and (
            mod.self_parallel
            or mod.size_bytes >= split_min_bytes
            or mod.test_method_count >= split_min_tests
        )
        if should_split:
            if use_manifest and timing_manifest is not None:
                slice_seconds = _resolve_slice_estimated_seconds(
                    mod,
                    shard_count=shard_count,
                    timing_manifest=timing_manifest,
                    fallback_module_seconds=fallback_mod,
                )
                slice_order = sorted(
                    range(shard_count),
                    key=lambda s_idx: (-_seconds_to_weight_ms(slice_seconds[s_idx]), s_idx),
                )
                shard_order = sorted(
                    range(shard_count),
                    key=lambda sh_idx: (shard_loads[sh_idx], sh_idx),
                )
                for s_idx, sh_idx in zip(slice_order, shard_order):
                    est = slice_seconds[s_idx]
                    shard_buckets[sh_idx].append(
                        replace(
                            mod,
                            size_bytes=max(1, mod.size_bytes // shard_count),
                            slice_index=s_idx,
                            slice_count=shard_count,
                            estimated_seconds=est,
                        )
                    )
                    shard_loads[sh_idx] += _seconds_to_weight_ms(est)
            else:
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
            if use_manifest and timing_manifest is not None:
                est = _resolve_module_estimated_seconds(mod, timing_manifest, fallback_mod)
                shard_buckets[target].append(replace(mod, estimated_seconds=est))
                shard_loads[target] += _seconds_to_weight_ms(est)
            else:
                shard_buckets[target].append(mod)
                shard_loads[target] += mod.size_bytes

    selected = shard_buckets[shard_index]
    if use_manifest:
        selected.sort(
            key=lambda mod: (
                -_seconds_to_weight_ms(
                    mod.estimated_seconds
                    if mod.estimated_seconds is not None
                    else fallback_mod
                ),
                mod.rel_path,
                mod.slice_index if mod.slice_index is not None else -1,
            )
        )
    else:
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


class _TimingTextTestResult(unittest.TextTestResult):
    """TextTestResult subclass that records per-TestCase wall-clock durations."""

    def __init__(self, stream, descriptions, verbosity) -> None:
        super().__init__(stream, descriptions, verbosity)
        self._timing_lock = threading.Lock()
        self._started: dict[int, float] = {}
        self.case_timings: dict[str, float] = {}

    def startTest(self, test: unittest.TestCase) -> None:
        with self._timing_lock:
            self._started[id(test)] = time.monotonic()
        super().startTest(test)

    def stopTest(self, test: unittest.TestCase) -> None:
        now = time.monotonic()
        with self._timing_lock:
            started = self._started.pop(id(test), None)
            if started is not None:
                elapsed = max(0.0, now - started)
                self.case_timings[test.id()] = round(elapsed, 4)
        super().stopTest(test)


def _run_module_slice(
    *,
    suite_dir: Path,
    module_file: Path,
    slice_index: int,
    slice_count: int,
    verbose: bool = False,
    timings_manifest_path: Path | None = None,
    module_rel_path: str | None = None,
    timings_out_path: Path | None = None,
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
    if slice_count == 1:
        filtered_suite = discovered_suite
    else:
        case_timings: Mapping[str, float] | None = None
        manifest = load_timing_manifest(timings_manifest_path)
        if manifest is not None:
            lookup_key = module_rel_path
            if not lookup_key:
                try:
                    lookup_key = resolved_file.relative_to(_default_repo_root()).as_posix()
                except ValueError:
                    lookup_key = resolved_file.name
            case_timings = manifest.test_case_timings_seconds.get(lookup_key)

        all_cases = _collect_test_cases(discovered_suite)
        buckets, _ = assign_cases_to_slices(
            all_cases,
            slice_count=slice_count,
            case_timings=case_timings,
        )
        selected_case_ids = {id(case) for case in buckets[slice_index]}
        filtered_suite = _filter_test_suite(discovered_suite, selected_case_ids)

    runner_kwargs: dict[str, object] = {"verbosity": 2 if verbose else 1}
    if timings_out_path is not None:
        runner_kwargs["resultclass"] = _TimingTextTestResult
    runner = unittest.TextTestRunner(**runner_kwargs)
    result = runner.run(filtered_suite)
    if timings_out_path is not None and isinstance(result, _TimingTextTestResult):
        timings_out_path.parent.mkdir(parents=True, exist_ok=True)
        timings_out_path.write_text(
            json.dumps(result.case_timings, sort_keys=True),
            encoding="utf-8",
        )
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
    timings_manifest_path: Path | None = None,
    record_case_timings: bool = False,
) -> ModuleResult:
    """Execute one discovered test module in an isolated unittest subprocess."""
    timings_out_path: Path | None = None
    if record_case_timings:
        fd, raw_tmp = tempfile.mkstemp(prefix="helper_test_timings_", suffix=".json")
        os.close(fd)
        timings_out_path = Path(raw_tmp)

    use_slice_runner = (module.slice_index is not None and module.slice_count > 1) or record_case_timings
    if use_slice_runner:
        slice_index = module.slice_index if module.slice_index is not None else 0
        slice_count = module.slice_count if module.slice_count > 1 else 1
        cmd = [
            python_executable,
            str(Path(__file__).resolve()),
            "--_run-module-slice",
            "--suite-dir",
            str(module.suite_dir),
            "--module-file",
            str(module.file_path),
            "--slice-index",
            str(slice_index),
            "--slice-count",
            str(slice_count),
            "--module-rel-path",
            module.rel_path,
        ]
        if timings_manifest_path is not None:
            cmd.extend(["--timings-manifest", str(timings_manifest_path)])
        if timings_out_path is not None:
            cmd.extend(["--timings-out", str(timings_out_path)])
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
        recorded_cases: dict[str, float] = {}
        if timings_out_path is not None and timings_out_path.is_file():
            try:
                parsed = json.loads(timings_out_path.read_text(encoding="utf-8"))
                if isinstance(parsed, dict):
                    recorded_cases = {
                        str(k): float(v)
                        for k, v in parsed.items()
                        if _is_valid_duration(v)
                    }
            except (OSError, ValueError, json.JSONDecodeError):
                recorded_cases = {}
        return ModuleResult(
            module=module,
            returncode=completed.returncode,
            duration_seconds=duration,
            tests_run=_parse_tests_run(completed.stderr),
            stdout=completed.stdout,
            stderr=completed.stderr,
            timed_out=False,
            case_timings=recorded_cases,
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
    finally:
        if timings_out_path is not None:
            timings_out_path.unlink(missing_ok=True)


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
    timings_manifest_path: Path | None = None,
    record_case_timings: bool = False,
) -> list[ModuleResult]:
    """Run all discovered modules concurrently within a single slot-bounded pool.

    Standard modules consume 1 worker slot and receive ``inner_workers``.
    Modules that implement their own internal thread pool (detected via
    ``LINKPOINT_HELPER_TEST_INNER_WORKERS`` or ``parallel_unittest``) start
    immediately alongside standard modules, receive ``self_parallel_inner_workers``
    (or ``inner_workers`` when unset), and reserve up to ``workers`` slots so
    total concurrent worker slots stay bounded to ``workers``. On unsharded runs,
    the largest unsliced self-parallel module can optionally reserve the full
    outer pool; sharded/sliced runs keep self-parallel slices within
    ``self_parallel_inner_workers`` so standard slices overlap concurrently
    without oversubscribing CPU cores.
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
            (mod for mod in modules if mod.self_parallel and mod.slice_count <= 1),
            key=lambda mod: (
                -(mod.estimated_seconds if mod.estimated_seconds is not None else float(mod.size_bytes)),
                mod.rel_path,
            ),
            default=None,
        )

    def _module_budget(mod: DiscoveredModule) -> tuple[int, int]:
        if mod is full_pool_module:
            return slot_budget, slot_budget
        if mod.self_parallel:
            return min(slot_budget, dedicated_inner), dedicated_inner
        return 1, standard_inner

    extra_run_kwargs: dict[str, object] = {}
    if timings_manifest_path is not None:
        extra_run_kwargs["timings_manifest_path"] = timings_manifest_path
    if record_case_timings:
        extra_run_kwargs["record_case_timings"] = True

    if slot_budget <= 1 or len(modules) == 1:
        results = [
            run_module(
                mod,
                repo_root=repo_root,
                inner_workers=_module_budget(mod)[1],
                timeout_seconds=timeout_seconds,
                python_executable=python_executable,
                verbose=verbose,
                **extra_run_kwargs,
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
                        **extra_run_kwargs,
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
                        **extra_run_kwargs,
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
        "--timings-manifest",
        default=None,
        help=(
            "Optional JSON timing manifest path for deterministic LPT sharding "
            f"(default: <repo-root>/{DEFAULT_TIMINGS_MANIFEST_REL} when present)."
        ),
    )
    parser.add_argument(
        "--write-timings-manifest",
        default=None,
        help="Record measured per-module and per-test-case durations to this JSON manifest path.",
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
    parser.add_argument("--module-rel-path", default=None, help=argparse.SUPPRESS)
    parser.add_argument("--timings-out", default=None, help=argparse.SUPPRESS)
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
            timings_manifest_path=Path(args.timings_manifest) if args.timings_manifest else None,
            module_rel_path=args.module_rel_path,
            timings_out_path=Path(args.timings_out) if args.timings_out else None,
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

    if args.timings_manifest:
        raw_manifest = Path(args.timings_manifest)
        timings_manifest_path = (
            raw_manifest if raw_manifest.is_absolute() else (repo_root / raw_manifest)
        )
    else:
        timings_manifest_path = repo_root / DEFAULT_TIMINGS_MANIFEST_REL
    timing_manifest = load_timing_manifest(timings_manifest_path)

    modules = partition_modules_for_shard(
        all_modules,
        shard_index=args.shard_index,
        shard_count=args.shard_count,
        timing_manifest=timing_manifest,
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
        prefer_full_pool_for_largest_self_parallel=(explicit_inner is None and args.shard_count == 1),
        timeout_seconds=args.timeout,
        verbose=args.verbose,
        timings_manifest_path=timings_manifest_path if timing_manifest is not None else None,
        record_case_timings=bool(args.write_timings_manifest),
    )
    wall_seconds = time.monotonic() - started

    if args.write_timings_manifest:
        out_path = Path(args.write_timings_manifest)
        if not out_path.is_absolute():
            out_path = repo_root / out_path
        recorded_modules: dict[str, float] = {}
        recorded_cases: dict[str, dict[str, float]] = {}
        for res in results:
            if res.timed_out:
                continue
            rel_path = res.module.rel_path
            recorded_modules[rel_path] = recorded_modules.get(rel_path, 0.0) + res.duration_seconds
            if res.case_timings:
                recorded_cases.setdefault(rel_path, {}).update(res.case_timings)
        write_timing_manifest(
            out_path,
            module_timings=recorded_modules,
            test_case_timings=recorded_cases,
        )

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
