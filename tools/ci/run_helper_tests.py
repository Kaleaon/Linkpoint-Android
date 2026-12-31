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

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from strict_json import (  # noqa: E402
    is_valid_commit_sha,
    is_valid_run_id,
    load_json_strict,
)

DEFAULT_SUITES: tuple[str, ...] = ("tools/ci", "tools/opensim")
DEFAULT_PATTERN = "test*.py"
DEFAULT_TIMEOUT_SECONDS = 780.0
DEFAULT_SPLIT_MIN_BYTES = 120_000
DEFAULT_SPLIT_MIN_TESTS = 50
DEFAULT_TIMINGS_MANIFEST_REL = "tools/ci/helper_test_shard_timings.json"
TIMINGS_MANIFEST_SCHEMA_VERSION = 1
DEFAULT_FALLBACK_TEST_DURATION_SECONDS = 0.05
DEFAULT_FALLBACK_MODULE_DURATION_SECONDS = 1.0
_MIN_LPT_WEIGHT_SECONDS = 0.0001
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
    estimated_seconds: float | None = None

    @property
    def display_name(self) -> str:
        if self.slice_index is not None and self.slice_count > 1:
            return f"{self.rel_path} [slice {self.slice_index + 1}/{self.slice_count}]"
        return self.rel_path


@dataclass(frozen=True)
class ShardTimingsManifest:
    module_timings: dict[str, float] = field(default_factory=dict)
    test_case_timings: dict[str, float] = field(default_factory=dict)

    @property
    def is_empty(self) -> bool:
        return not self.module_timings and not self.test_case_timings


@dataclass(frozen=True)
class ModuleResult:
    module: DiscoveredModule
    returncode: int
    duration_seconds: float
    tests_run: int
    stdout: str
    stderr: str
    timed_out: bool = False
    test_case_timings: dict[str, float] = field(default_factory=dict)

    @property
    def passed(self) -> bool:
        return not self.timed_out and self.returncode == 0


def _parse_timing_map(raw: object) -> dict[str, float]:
    if not isinstance(raw, dict):
        return {}
    parsed: dict[str, float] = {}
    for key, value in raw.items():
        if not isinstance(key, str) or not key.strip():
            continue
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            continue
        fval = float(value)
        if not math.isfinite(fval) or fval < 0.0:
            continue
        parsed[key] = fval
    return parsed


def load_timings_manifest(manifest_path: Path | None) -> ShardTimingsManifest:
    """Load a helper test shard timing manifest, returning an empty manifest if absent or invalid."""
    if manifest_path is None or not manifest_path.is_file():
        return ShardTimingsManifest()
    try:
        doc = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, ValueError, json.JSONDecodeError):
        return ShardTimingsManifest()
    if not isinstance(doc, dict):
        return ShardTimingsManifest()
    schema_version = doc.get("schemaVersion")
    if (
        isinstance(schema_version, bool)
        or not isinstance(schema_version, int)
        or schema_version != TIMINGS_MANIFEST_SCHEMA_VERSION
    ):
        return ShardTimingsManifest()
    return ShardTimingsManifest(
        module_timings=_parse_timing_map(doc.get("moduleTimingsSeconds")),
        test_case_timings=_parse_timing_map(doc.get("testCaseTimingsSeconds")),
    )


def build_timings_provenance(
    *,
    workflow: str | None = None,
    run_id: str | None = None,
    commit_sha: str | None = None,
    shard_index: int | None = None,
    shard_count: int | None = None,
) -> dict[str, object] | None:
    """Validate and build an optional provenance metadata block for a timing manifest."""
    raw_workflow = workflow.strip() if isinstance(workflow, str) else ""
    raw_run_id = run_id.strip() if isinstance(run_id, str) else ""
    raw_commit_sha = commit_sha.strip() if isinstance(commit_sha, str) else ""
    if not any((raw_workflow, raw_run_id, raw_commit_sha)):
        return None

    if not raw_workflow:
        raise ValueError("provenance.workflow must be a non-empty string when provenance is specified.")
    if not is_valid_run_id(raw_run_id):
        raise ValueError(
            f"provenance.runId must be a positive integer string (got {run_id!r})."
        )
    if not is_valid_commit_sha(raw_commit_sha):
        raise ValueError(
            f"provenance.commitSha must be a 40-character hexadecimal Git commit SHA (got {commit_sha!r})."
        )

    provenance: dict[str, object] = {
        "workflow": raw_workflow,
        "runId": raw_run_id,
        "commitSha": raw_commit_sha.lower(),
    }
    if shard_index is not None:
        if isinstance(shard_index, bool) or not isinstance(shard_index, int) or shard_index < 0:
            raise ValueError(f"provenance.shardIndex must be a non-negative integer (got {shard_index!r}).")
        provenance["shardIndex"] = shard_index
    if shard_count is not None:
        if isinstance(shard_count, bool) or not isinstance(shard_count, int) or shard_count < 1:
            raise ValueError(f"provenance.shardCount must be a positive integer (got {shard_count!r}).")
        provenance["shardCount"] = shard_count
    if (
        shard_index is not None
        and shard_count is not None
        and shard_index >= shard_count
    ):
        raise ValueError(
            f"provenance.shardIndex ({shard_index}) must be less than provenance.shardCount ({shard_count})."
        )
    return provenance


def write_timings_manifest(
    manifest_path: Path,
    *,
    module_timings: Mapping[str, float],
    test_case_timings: Mapping[str, float],
    source: str = "tools/ci/run_helper_tests.py",
    provenance: Mapping[str, object] | None = None,
) -> dict[str, object]:
    """Write a deterministic, alphabetically sorted JSON timing manifest."""
    sorted_modules = {
        key: round(max(0.0, float(module_timings[key])), 4)
        for key in sorted(module_timings)
    }
    sorted_cases = {
        key: round(max(0.0, float(test_case_timings[key])), 4)
        for key in sorted(test_case_timings)
    }
    payload: dict[str, object] = {
        "schemaVersion": TIMINGS_MANIFEST_SCHEMA_VERSION,
        "source": source,
    }
    if provenance is not None:
        payload["provenance"] = dict(provenance)
    payload.update(
        {
            "moduleCount": len(sorted_modules),
            "testCaseCount": len(sorted_cases),
            "totalModuleSeconds": round(sum(sorted_modules.values()), 4),
            "totalTestCaseSeconds": round(sum(sorted_cases.values()), 4),
            "moduleTimingsSeconds": sorted_modules,
            "testCaseTimingsSeconds": sorted_cases,
        }
    )
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    manifest_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    return payload


def merge_timings_manifests(
    input_paths: Sequence[Path],
    output_path: Path,
    *,
    source: str = "tools/ci/run_helper_tests.py",
    provenance: Mapping[str, object] | None = None,
) -> dict[str, object]:
    """Merge per-shard timing manifests into one deterministic full-replace manifest.

    Module durations are summed across input manifests (recombining sliced modules),
    while per-test-case timings are unioned across shards.
    """
    if not input_paths:
        raise ValueError("At least one input timing manifest path is required to merge.")

    merged_modules: dict[str, float] = {}
    merged_cases: dict[str, float] = {}
    inferred_provenances: list[tuple[str, str, str]] = []
    all_have_provenance = True

    for path in input_paths:
        if not path.is_file():
            raise FileNotFoundError(f"Timing manifest input file does not exist: {path}")
        doc = load_json_strict(str(path))
        if not isinstance(doc, dict):
            raise ValueError(f"{path}: top-level JSON value must be an object.")
        schema_version = doc.get("schemaVersion")
        if (
            isinstance(schema_version, bool)
            or not isinstance(schema_version, int)
            or schema_version != TIMINGS_MANIFEST_SCHEMA_VERSION
        ):
            raise ValueError(
                f"{path}: unsupported schemaVersion {schema_version!r} "
                f"(expected {TIMINGS_MANIFEST_SCHEMA_VERSION})."
            )

        raw_modules = doc.get("moduleTimingsSeconds")
        raw_cases = doc.get("testCaseTimingsSeconds")
        if not isinstance(raw_modules, dict) or not isinstance(raw_cases, dict):
            raise ValueError(
                f"{path}: manifest must contain 'moduleTimingsSeconds' and 'testCaseTimingsSeconds' objects."
            )

        for key, value in raw_modules.items():
            if not isinstance(key, str) or not key.strip():
                raise ValueError(f"{path}: invalid module key {key!r}.")
            if (
                isinstance(value, bool)
                or not isinstance(value, (int, float))
                or not math.isfinite(float(value))
                or float(value) < 0.0
            ):
                raise ValueError(f"{path}: invalid duration {value!r} for module {key!r}.")
            merged_modules[key] = merged_modules.get(key, 0.0) + float(value)

        for key, value in raw_cases.items():
            if not isinstance(key, str) or not key.strip():
                raise ValueError(f"{path}: invalid test case key {key!r}.")
            if (
                isinstance(value, bool)
                or not isinstance(value, (int, float))
                or not math.isfinite(float(value))
                or float(value) < 0.0
            ):
                raise ValueError(f"{path}: invalid duration {value!r} for test case {key!r}.")
            fval = float(value)
            if key in merged_cases:
                merged_cases[key] = max(merged_cases[key], fval)
            else:
                merged_cases[key] = fval

        raw_prov = doc.get("provenance")
        if isinstance(raw_prov, dict):
            wf = raw_prov.get("workflow")
            rid = raw_prov.get("runId")
            sha = raw_prov.get("commitSha")
            if (
                isinstance(wf, str)
                and wf.strip()
                and is_valid_run_id(rid)
                and is_valid_commit_sha(sha)
            ):
                inferred_provenances.append((wf.strip(), str(rid).strip(), str(sha).strip().lower()))
            else:
                all_have_provenance = False
        else:
            all_have_provenance = False

    resolved_provenance: Mapping[str, object] | None = provenance
    if resolved_provenance is None and all_have_provenance and len(set(inferred_provenances)) == 1:
        wf, rid, sha = inferred_provenances[0]
        resolved_provenance = build_timings_provenance(
            workflow=wf,
            run_id=rid,
            commit_sha=sha,
            shard_count=len(input_paths),
        )

    return write_timings_manifest(
        output_path,
        module_timings=merged_modules,
        test_case_timings=merged_cases,
        source=source,
        provenance=resolved_provenance,
    )


def _module_case_timings_from_manifest(
    timings_manifest: ShardTimingsManifest | None,
    rel_path: str | None,
) -> dict[str, float]:
    if timings_manifest is None or not timings_manifest.test_case_timings or not rel_path:
        return {}
    prefix = f"{rel_path}::"
    return {
        key[len(prefix) :]: val
        for key, val in timings_manifest.test_case_timings.items()
        if key.startswith(prefix)
    }


def _fallback_case_duration(
    timings_manifest: ShardTimingsManifest | None,
    rel_path: str | None,
) -> float:
    if timings_manifest is not None and timings_manifest.test_case_timings:
        module_cases = _module_case_timings_from_manifest(timings_manifest, rel_path)
        module_positive = [val for val in module_cases.values() if val > 0.0]
        if module_positive:
            return float(statistics.median(module_positive))
        all_positive = [val for val in timings_manifest.test_case_timings.values() if val > 0.0]
        if all_positive:
            return float(statistics.median(all_positive))
    return DEFAULT_FALLBACK_TEST_DURATION_SECONDS


def _fallback_module_duration(timings_manifest: ShardTimingsManifest | None) -> float:
    if timings_manifest is not None and timings_manifest.module_timings:
        positive = [val for val in timings_manifest.module_timings.values() if val > 0.0]
        if positive:
            return float(statistics.median(positive))
    return DEFAULT_FALLBACK_MODULE_DURATION_SECONDS


def _pack_weighted_items_lpt(
    items: Sequence[tuple[float, str, int]],
    bucket_count: int,
) -> tuple[list[list[int]], list[float]]:
    """Assign (duration, sort_key, item_index) tuples to buckets via deterministic LPT."""
    ordered = sorted(items, key=lambda entry: (-entry[0], entry[1], entry[2]))
    buckets: list[list[int]] = [[] for _ in range(bucket_count)]
    bucket_loads = [0.0] * bucket_count
    for duration, _, item_idx in ordered:
        target = min(
            range(bucket_count),
            key=lambda idx: (bucket_loads[idx], len(buckets[idx]), idx),
        )
        buckets[target].append(item_idx)
        bucket_loads[target] += max(_MIN_LPT_WEIGHT_SECONDS, duration)
    return buckets, bucket_loads


def partition_test_cases_lpt(
    cases: Sequence[unittest.TestCase],
    *,
    slice_count: int,
    rel_path: str | None = None,
    timings_manifest: ShardTimingsManifest | None = None,
) -> list[list[unittest.TestCase]]:
    """Assign TestCase objects to slice_count buckets using deterministic LPT packing."""
    if slice_count < 1:
        raise ValueError(f"slice_count must be >= 1, got {slice_count}")
    if slice_count == 1:
        return [list(cases)]

    fallback = _fallback_case_duration(timings_manifest, rel_path)
    case_map = timings_manifest.test_case_timings if timings_manifest is not None else {}

    weighted_items: list[tuple[float, str, int]] = []
    for index, case in enumerate(cases):
        case_id = case.id()
        duration: float | None = None
        if rel_path:
            duration = case_map.get(f"{rel_path}::{case_id}")
        if duration is None:
            duration = case_map.get(case_id)
        if duration is None:
            duration = fallback
        weighted_items.append((duration, case_id, index))

    index_buckets, _ = _pack_weighted_items_lpt(weighted_items, slice_count)
    return [[cases[item_idx] for item_idx in bucket] for bucket in index_buckets]


def estimate_slice_weights(
    rel_path: str,
    *,
    slice_count: int,
    module_weight: float,
    timings_manifest: ShardTimingsManifest | None,
) -> list[float]:
    """Estimate per-slice durations for a split module using manifest case timings."""
    if slice_count <= 1:
        return [max(_MIN_LPT_WEIGHT_SECONDS, module_weight)]
    module_cases = _module_case_timings_from_manifest(timings_manifest, rel_path)
    if len(module_cases) >= slice_count:
        weighted_items = [
            (duration, case_id, idx)
            for idx, (case_id, duration) in enumerate(sorted(module_cases.items()))
        ]
        _, raw_loads = _pack_weighted_items_lpt(weighted_items, slice_count)
        total_raw = sum(raw_loads)
        if total_raw > 0.0 and module_weight > 0.0:
            scale = module_weight / total_raw
            return [max(_MIN_LPT_WEIGHT_SECONDS, load * scale) for load in raw_loads]
        return raw_loads
    even_weight = max(_MIN_LPT_WEIGHT_SECONDS, module_weight / slice_count)
    return [even_weight] * slice_count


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
    timings_manifest: ShardTimingsManifest | None = None,
) -> list[DiscoveredModule]:
    """Deterministically partition discovered modules for one CI shard.

    Large single-class, multi-class, and self-parallel modules are sliced across
    all ``shard_count`` shards (one disjoint slice per shard) so no single shard
    carries a disproportionate tail. When a timing manifest is available, whole
    modules and module slices are weighted by manifest durations (with median
    fallback for unlisted modules); otherwise file sizes are used.
    """
    if shard_count < 1:
        raise ValueError(f"shard_count must be >= 1, got {shard_count}")
    if shard_index < 0 or shard_index >= shard_count:
        raise ValueError(
            f"shard_index must be in [0, {shard_count - 1}], got {shard_index}"
        )

    use_manifest = timings_manifest is not None and not timings_manifest.is_empty
    fallback_module_weight = _fallback_module_duration(timings_manifest) if use_manifest else 0.0

    def _module_weight(mod: DiscoveredModule) -> float:
        if not use_manifest:
            return float(mod.size_bytes)
        assert timings_manifest is not None
        if mod.rel_path in timings_manifest.module_timings:
            return max(_MIN_LPT_WEIGHT_SECONDS, timings_manifest.module_timings[mod.rel_path])
        case_timings = _module_case_timings_from_manifest(timings_manifest, mod.rel_path)
        if case_timings:
            return max(_MIN_LPT_WEIGHT_SECONDS, sum(case_timings.values()))
        return max(_MIN_LPT_WEIGHT_SECONDS, fallback_module_weight)

    if shard_count == 1:
        if not use_manifest:
            return list(modules)
        weighted_single = [
            replace(mod, estimated_seconds=_module_weight(mod))
            for mod in modules
        ]
        weighted_single.sort(
            key=lambda mod: (
                -(mod.estimated_seconds if mod.estimated_seconds is not None else float(mod.size_bytes)),
                -mod.size_bytes,
                mod.rel_path,
            )
        )
        return weighted_single

    ordered = sorted(
        modules,
        key=lambda mod: (-_module_weight(mod), -mod.size_bytes, mod.rel_path),
    )
    shard_buckets: list[list[DiscoveredModule]] = [[] for _ in range(shard_count)]
    shard_loads = [0.0] * shard_count

    for mod in ordered:
        mod_weight = _module_weight(mod)
        should_split = mod.test_method_count >= shard_count and (
            mod.self_parallel
            or mod.size_bytes >= split_min_bytes
            or mod.test_method_count >= split_min_tests
        )
        if should_split:
            if use_manifest:
                slice_weights = estimate_slice_weights(
                    mod.rel_path,
                    slice_count=shard_count,
                    module_weight=mod_weight,
                    timings_manifest=timings_manifest,
                )
            else:
                even_size = float(max(1, mod.size_bytes // shard_count))
                slice_weights = [even_size] * shard_count

            # Pair heaviest slice with least-loaded shard so heavy slices from
            # different modules do not stack on the same shard.
            slices_desc = sorted(
                range(shard_count),
                key=lambda s_idx: (-slice_weights[s_idx], s_idx),
            )
            shards_asc = sorted(
                range(shard_count),
                key=lambda sh_idx: (shard_loads[sh_idx], sh_idx),
            )
            for s_idx, sh_idx in zip(slices_desc, shards_asc):
                s_weight = slice_weights[s_idx]
                shard_buckets[sh_idx].append(
                    replace(
                        mod,
                        size_bytes=max(1, mod.size_bytes // shard_count),
                        slice_index=s_idx,
                        slice_count=shard_count,
                        estimated_seconds=s_weight if use_manifest else None,
                    )
                )
                shard_loads[sh_idx] += s_weight
        else:
            target = min(range(shard_count), key=lambda idx: (shard_loads[idx], idx))
            shard_buckets[target].append(
                replace(mod, estimated_seconds=mod_weight if use_manifest else None)
            )
            shard_loads[target] += mod_weight

    selected = shard_buckets[shard_index]
    selected.sort(
        key=lambda mod: (
            -(mod.estimated_seconds if mod.estimated_seconds is not None else float(mod.size_bytes)),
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
    """Thread-safe TextTestResult that records elapsed seconds per TestCase."""

    def __init__(self, stream, descriptions, verbosity) -> None:
        super().__init__(stream, descriptions, verbosity)
        self._timing_lock = threading.Lock()
        self._test_starts: dict[int, float] = {}
        self.test_durations: dict[str, float] = {}

    def startTest(self, test: unittest.TestCase) -> None:
        with self._timing_lock:
            self._test_starts[id(test)] = time.monotonic()
        super().startTest(test)

    def stopTest(self, test: unittest.TestCase) -> None:
        now = time.monotonic()
        with self._timing_lock:
            started = self._test_starts.pop(id(test), now)
            elapsed = max(0.0, now - started)
            self.test_durations[test.id()] = elapsed
        super().stopTest(test)


def _run_module_slice(
    *,
    suite_dir: Path,
    module_file: Path,
    slice_index: int,
    slice_count: int,
    verbose: bool = False,
    module_rel_path: str | None = None,
    timings_manifest_path: Path | None = None,
    timing_output_path: Path | None = None,
) -> int:
    """Execute one deterministic LPT test-case slice of a single module."""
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
        all_cases = _collect_test_cases(discovered_suite)
        manifest = load_timings_manifest(timings_manifest_path)
        buckets = partition_test_cases_lpt(
            all_cases,
            slice_count=slice_count,
            rel_path=module_rel_path,
            timings_manifest=manifest,
        )
        selected_case_ids = {id(case) for case in buckets[slice_index]}
        filtered_suite = _filter_test_suite(discovered_suite, selected_case_ids)

    if timing_output_path is not None:
        runner = unittest.TextTestRunner(
            verbosity=2 if verbose else 1,
            resultclass=_TimingTextTestResult,
        )
        result = runner.run(filtered_suite)
        assert isinstance(result, _TimingTextTestResult)
        prefix = f"{module_rel_path}::" if module_rel_path else ""
        recorded = {
            f"{prefix}{case_id}": round(duration, 4)
            for case_id, duration in sorted(result.test_durations.items())
        }
        timing_output_path.parent.mkdir(parents=True, exist_ok=True)
        timing_output_path.write_text(
            json.dumps({"testCaseTimingsSeconds": recorded}, indent=2) + "\n",
            encoding="utf-8",
        )
    else:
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
    timings_manifest_path: Path | None = None,
    timing_output_path: Path | None = None,
) -> ModuleResult:
    """Execute one discovered test module in an isolated unittest subprocess."""
    use_slice_runner = (
        (module.slice_index is not None and module.slice_count > 1)
        or timing_output_path is not None
    )
    if use_slice_runner:
        slice_idx = module.slice_index if module.slice_index is not None else 0
        slice_cnt = module.slice_count if module.slice_count > 1 else 1
        cmd = [
            python_executable,
            str(Path(__file__).resolve()),
            "--_run-module-slice",
            "--suite-dir",
            str(module.suite_dir),
            "--module-file",
            str(module.file_path),
            "--module-rel-path",
            module.rel_path,
            "--slice-index",
            str(slice_idx),
            "--slice-count",
            str(slice_cnt),
        ]
        if timings_manifest_path is not None and timings_manifest_path.is_file():
            cmd.extend(["--timings-manifest", str(timings_manifest_path)])
        if timing_output_path is not None:
            cmd.extend(["--_timing-output", str(timing_output_path)])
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
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            check=False,
            timeout=timeout,
        )
        duration = time.monotonic() - started
        recorded_cases: dict[str, float] = {}
        if timing_output_path is not None and timing_output_path.is_file():
            try:
                raw_doc = json.loads(timing_output_path.read_text(encoding="utf-8"))
                if isinstance(raw_doc, dict):
                    recorded_cases = _parse_timing_map(raw_doc.get("testCaseTimingsSeconds"))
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
            test_case_timings=recorded_cases,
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
    timings_manifest_path: Path | None = None,
    timing_output_dir: Path | None = None,
) -> list[ModuleResult]:
    """Run all discovered modules concurrently within a single slot-bounded pool.

    Standard modules consume 1 worker slot and receive ``inner_workers``.
    Modules that implement their own internal thread pool (detected via
    ``LINKPOINT_HELPER_TEST_INNER_WORKERS`` or ``parallel_unittest``) start
    immediately alongside standard modules, receive ``self_parallel_inner_workers``
    (or ``inner_workers`` when unset), and reserve up to ``workers`` slots so
    total concurrent worker slots stay bounded to ``workers``. For unsharded
    runs, the largest unsliced self-parallel module can optionally reserve the
    entire outer pool; sharded runs keep sliced self-parallel modules bounded
    to ``self_parallel_inner_workers`` so non-self-parallel slices overlap
    concurrently within ``workers`` without oversubscribing CPU cores.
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
                -mod.size_bytes,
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

    def _run_one(mod: DiscoveredModule, mod_inner: int, seq_idx: int) -> ModuleResult:
        kwargs: dict[str, object] = {
            "repo_root": repo_root,
            "inner_workers": mod_inner,
            "timeout_seconds": timeout_seconds,
            "python_executable": python_executable,
            "verbose": verbose,
        }
        if timings_manifest_path is not None:
            kwargs["timings_manifest_path"] = timings_manifest_path
        if timing_output_dir is not None:
            kwargs["timing_output_path"] = timing_output_dir / f"timing_{seq_idx:04d}.json"
        return run_module(mod, **kwargs)  # type: ignore[arg-type]

    if slot_budget <= 1 or len(modules) == 1:
        results = [
            _run_one(mod, _module_budget(mod)[1], seq_idx)
            for seq_idx, mod in enumerate(modules)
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
    next_seq = 0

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
                    seq_idx = next_seq
                    next_seq += 1
                    future = executor.submit(_run_one, mod, mod_inner, seq_idx)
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
                    seq_idx = next_seq
                    next_seq += 1
                    future = executor.submit(_run_one, mod, mod_inner, seq_idx)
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
            "Optional JSON timing manifest path for weighted LPT shard balancing "
            f"(default: <repo-root>/{DEFAULT_TIMINGS_MANIFEST_REL} when present)."
        ),
    )
    parser.add_argument(
        "--write-timings-manifest",
        default=None,
        help="Record measured per-module and per-test timings into a deterministic JSON manifest file.",
    )
    parser.add_argument(
        "--merge-timings-manifests",
        nargs="+",
        default=None,
        help=(
            "Merge one or more per-shard timing manifest JSON files into the path given by "
            "--write-timings-manifest without running tests."
        ),
    )
    parser.add_argument(
        "--provenance-workflow",
        default=None,
        help="Optional GitHub Actions workflow name to record in manifest provenance.",
    )
    parser.add_argument(
        "--provenance-run-id",
        default=None,
        help="Optional GitHub Actions run ID (positive integer string) to record in manifest provenance.",
    )
    parser.add_argument(
        "--commit-sha",
        "--provenance-commit-sha",
        dest="commit_sha",
        default=None,
        help="Optional 40-character hexadecimal Git commit SHA to record in manifest provenance.",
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
    parser.add_argument("--module-rel-path", default=None, help=argparse.SUPPRESS)
    parser.add_argument("--slice-index", type=int, default=None, help=argparse.SUPPRESS)
    parser.add_argument("--slice-count", type=int, default=None, help=argparse.SUPPRESS)
    parser.add_argument("--_timing-output", default=None, help=argparse.SUPPRESS)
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
            module_rel_path=args.module_rel_path,
            timings_manifest_path=(
                Path(args.timings_manifest) if args.timings_manifest else None
            ),
            timing_output_path=(
                Path(args._timing_output) if args._timing_output else None
            ),
        )

    if args.merge_timings_manifests:
        if not args.write_timings_manifest:
            print(
                "run_helper_tests error: --merge-timings-manifests requires --write-timings-manifest.",
                file=sys.stderr,
            )
            return 2
        repo_root = Path(args.repo_root).resolve()
        output_path = Path(args.write_timings_manifest)
        if not output_path.is_absolute():
            output_path = (repo_root / output_path).resolve()
        input_paths: list[Path] = []
        for raw_in in args.merge_timings_manifests:
            in_path = Path(raw_in)
            if not in_path.is_absolute():
                in_path = (repo_root / in_path).resolve()
            input_paths.append(in_path)
        try:
            provenance = build_timings_provenance(
                workflow=args.provenance_workflow,
                run_id=args.provenance_run_id,
                commit_sha=args.commit_sha,
                shard_count=len(input_paths),
            )
            merged_payload = merge_timings_manifests(
                input_paths,
                output_path,
                provenance=provenance,
            )
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(f"run_helper_tests error: {exc}", file=sys.stderr)
            return 2
        print(
            f"[run_helper_tests] Merged {len(input_paths)} timing manifests into {output_path} "
            f"({merged_payload['moduleCount']} modules, {merged_payload['testCaseCount']} test cases)."
        )
        return 0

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

    if args.timings_manifest is not None:
        manifest_path: Path | None = (
            Path(args.timings_manifest) if args.timings_manifest.strip() else None
        )
        if manifest_path is not None and not manifest_path.is_absolute():
            manifest_path = (repo_root / manifest_path).resolve()
    else:
        default_manifest = repo_root / DEFAULT_TIMINGS_MANIFEST_REL
        manifest_path = default_manifest if default_manifest.is_file() else None

    timings_manifest = load_timings_manifest(manifest_path)

    modules = partition_modules_for_shard(
        all_modules,
        shard_index=args.shard_index,
        shard_count=args.shard_count,
        timings_manifest=timings_manifest,
    )
    shard_suffix = (
        f" (shard {args.shard_index + 1}/{args.shard_count})"
        if args.shard_count > 1
        else ""
    )
    write_manifest_path: Path | None = None
    manifest_provenance: dict[str, object] | None = None
    if args.write_timings_manifest:
        write_manifest_path = Path(args.write_timings_manifest)
        if not write_manifest_path.is_absolute():
            write_manifest_path = (repo_root / write_manifest_path).resolve()
        try:
            manifest_provenance = build_timings_provenance(
                workflow=args.provenance_workflow,
                run_id=args.provenance_run_id,
                commit_sha=args.commit_sha,
                shard_index=args.shard_index if args.shard_count > 1 else None,
                shard_count=args.shard_count if args.shard_count > 1 else None,
            )
        except ValueError as exc:
            print(f"run_helper_tests error: {exc}", file=sys.stderr)
            return 2

    if not modules:
        if write_manifest_path is not None:
            write_timings_manifest(
                write_manifest_path,
                module_timings={},
                test_case_timings={},
                provenance=manifest_provenance,
            )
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
    if write_manifest_path is not None:
        with tempfile.TemporaryDirectory(prefix="helper_test_timings_") as tmp_dir:
            results = run_all_modules(
                modules,
                repo_root=repo_root,
                workers=workers,
                inner_workers=inner_workers,
                self_parallel_inner_workers=self_parallel_inner,
                prefer_full_pool_for_largest_self_parallel=(
                    explicit_inner is None and args.shard_count == 1
                ),
                timeout_seconds=args.timeout,
                verbose=args.verbose,
                timings_manifest_path=manifest_path,
                timing_output_dir=Path(tmp_dir),
            )
    else:
        results = run_all_modules(
            modules,
            repo_root=repo_root,
            workers=workers,
            inner_workers=inner_workers,
            self_parallel_inner_workers=self_parallel_inner,
            prefer_full_pool_for_largest_self_parallel=(
                explicit_inner is None and args.shard_count == 1
            ),
            timeout_seconds=args.timeout,
            verbose=args.verbose,
            timings_manifest_path=manifest_path,
        )
    wall_seconds = time.monotonic() - started

    if write_manifest_path is not None:
        recorded_modules: dict[str, float] = {}
        recorded_cases: dict[str, float] = {}
        for res in results:
            recorded_modules[res.module.rel_path] = (
                recorded_modules.get(res.module.rel_path, 0.0) + res.duration_seconds
            )
            recorded_cases.update(res.test_case_timings)
        write_timings_manifest(
            write_manifest_path,
            module_timings=recorded_modules,
            test_case_timings=recorded_cases,
            provenance=manifest_provenance,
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
