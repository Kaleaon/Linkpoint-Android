#!/usr/bin/env python3
"""
Parse JUnit XML test reports and publish:
- GitHub Actions `::error` workflow annotations for every failed/errored test case
- Markdown summary to `$GITHUB_STEP_SUMMARY` with test counts, the slowest tests
  by JUnit testcase `time` (so a single budget-eating test, e.g. a 60s idle
  timeout, is visible even in a green run), failing test details, and an
  optional trailing log file section.

Uses only the Python standard library and works with `permissions: contents: read`
(no GitHub API token scopes required).
"""
import argparse
from datetime import datetime, timezone
import glob
import hashlib
import json
import math
import os
import re
import statistics
import sys
import xml.etree.ElementTree as ET

_CI_DIR = os.path.dirname(os.path.abspath(__file__))
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)
from strict_json import is_valid_commit_sha, load_json_strict, require_valid_commit_sha


MAX_TRACE_CHARS = 3000
DEFAULT_SLOWEST_LIMIT = 10
MAX_LOG_LINES = 80
MAX_LOG_CHARS = 12000


def escape_annotation_value(value):
    return (
        value.replace("%", "%25")
        .replace("\r", "%0D")
        .replace("\n", "%0A")
    )


def escape_annotation_property(value):
    return (
        escape_annotation_value(value)
        .replace(":", "%3A")
        .replace(",", "%2C")
    )


def discover_junit_files(results_paths):
    if isinstance(results_paths, (str, os.PathLike)):
        entries = [os.fspath(results_paths)]
    else:
        entries = [os.fspath(p) for p in (results_paths or []) if p]

    seen = {}
    for entry in entries:
        candidates = []
        if os.path.isdir(entry):
            candidates = glob.glob(os.path.join(entry, "**", "*.xml"), recursive=True)
        elif os.path.isfile(entry):
            candidates = [entry]
        else:
            for match in glob.glob(entry, recursive=True):
                if os.path.isdir(match):
                    candidates.extend(glob.glob(os.path.join(match, "**", "*.xml"), recursive=True))
                elif os.path.isfile(match):
                    candidates.append(match)

        for path in candidates:
            if not os.path.isfile(path):
                continue
            key = os.path.abspath(path)
            if key not in seen:
                seen[key] = os.path.normpath(path)

    return sorted(seen.values())


def _parse_testcase_time_seconds(case):
    """JUnit testcase `time` in seconds, or None if absent/invalid.

    Missing, unparsable, negative, NaN and infinite values are ignored for
    duration reporting only; the testcase still counts toward the totals.
    """
    raw = case.attrib.get("time")
    if raw is None:
        return None
    try:
        seconds = float(raw)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(seconds) or seconds < 0:
        return None
    return seconds


def parse_junit_reports(results_paths, slowest_limit=DEFAULT_SLOWEST_LIMIT):
    xml_files = discover_junit_files(results_paths)
    totals = {
        "files": len(xml_files),
        "tests": 0,
        "failures": 0,
        "errors": 0,
        "skipped": 0,
        "timed_tests": 0,
        "total_time_seconds": 0.0,
        "slowest": [],
    }
    failures = []
    timed = []

    for path in xml_files:
        try:
            tree = ET.parse(path)
        except (ET.ParseError, OSError) as exc:
            totals["errors"] += 1
            failures.append({
                "classname": os.path.basename(path),
                "name": "<xml-parse-error>",
                "kind": "error",
                "message": f"Failed to parse JUnit XML: {exc}",
                "detail": "",
            })
            continue

        root = tree.getroot()
        suites = list(root.iter("testsuite"))
        for suite in suites:
            for case in suite.findall("testcase"):
                totals["tests"] += 1
                classname = case.attrib.get("classname", suite.attrib.get("name", "unknown"))
                name = case.attrib.get("name", "unknown")

                failure_el = case.find("failure")
                error_el = case.find("error")
                skipped_el = case.find("skipped")
                if failure_el is not None:
                    outcome = "failure"
                elif error_el is not None:
                    outcome = "error"
                elif skipped_el is not None:
                    outcome = "skipped"
                else:
                    outcome = "passed"
                seconds = _parse_testcase_time_seconds(case)
                if seconds is not None:
                    totals["timed_tests"] += 1
                    totals["total_time_seconds"] += seconds
                    if seconds > 0:
                        timed.append({
                            "classname": classname,
                            "name": name,
                            "time_seconds": seconds,
                            "outcome": outcome,
                        })

                if failure_el is not None:
                    totals["failures"] += 1
                    msg = (failure_el.attrib.get("message") or "").strip()
                    detail = (failure_el.text or "").strip()
                    if not msg and detail:
                        msg = detail.splitlines()[0].strip()
                    failures.append({
                        "classname": classname,
                        "name": name,
                        "kind": "failure",
                        "message": msg or "Assertion failed",
                        "detail": detail,
                    })
                elif error_el is not None:
                    totals["errors"] += 1
                    msg = (error_el.attrib.get("message") or "").strip()
                    detail = (error_el.text or "").strip()
                    if not msg and detail:
                        msg = detail.splitlines()[0].strip()
                    failures.append({
                        "classname": classname,
                        "name": name,
                        "kind": "error",
                        "message": msg or "Test errored",
                        "detail": detail,
                    })
                elif skipped_el is not None:
                    totals["skipped"] += 1

    totals["passed"] = max(0, totals["tests"] - totals["failures"] - totals["errors"] - totals["skipped"])
    # Deterministic order: duration descending, then classname/name, so equal
    # durations never reorder between runs or filesystems.
    timed.sort(key=lambda item: (-item["time_seconds"], item["classname"], item["name"]))
    totals["slowest"] = timed[: max(0, slowest_limit)]
    return totals, failures


SHARD_TIMINGS_SCHEMA_VERSION = 1


def canonical_test_shard_key(classname):
    """Normalize a JUnit classname or relative class path into the canonical shard key (`pkg/OuterClass`)."""
    raw = str(classname or "").strip().replace("\\", "/").lstrip("/")
    if raw.endswith(".class"):
        raw = raw[: -len(".class")]
    elif raw.endswith(".kt"):
        raw = raw[: -len(".kt")]
    raw = raw.split("$", 1)[0]
    if "/" not in raw:
        raw = raw.replace(".", "/")
    return raw


def is_roborazzi_test_shard_key(raw_key):
    """Return True if a test class key matches ROBORAZZI_TEST_CLASS_PATTERNS in TestConfigHelpers.kt."""
    key = canonical_test_shard_key(raw_key)
    if not key:
        return False
    simple_name = key.rsplit("/", 1)[-1]
    return (
        simple_name.endswith("VisualSnapshotTest")
        or simple_name == "CatalogVisualSnapshotCompletenessTest"
    )


def discover_kotlin_test_keys(test_src_dir, *, exclude_roborazzi=False):
    """Return the set of canonical shard keys for all `*Test.kt` files (excluding `*BenchmarkTest.kt`) under `test_src_dir`."""
    keys = set()
    if not test_src_dir or not os.path.isdir(test_src_dir):
        return keys
    root = os.path.abspath(test_src_dir)
    for dirpath, _dirnames, filenames in os.walk(root):
        for filename in filenames:
            if not filename.endswith("Test.kt") or filename.endswith("BenchmarkTest.kt"):
                continue
            rel = os.path.relpath(os.path.join(dirpath, filename), root)
            key = canonical_test_shard_key(rel)
            if not key:
                continue
            if exclude_roborazzi and is_roborazzi_test_shard_key(key):
                continue
            keys.add(key)
    return keys


def _parse_non_negative_int(raw_value):
    if raw_value is None:
        return 0
    try:
        val = int(str(raw_value).strip())
    except (ValueError, TypeError):
        return 0
    return val if val > 0 else 0


def aggregate_junit_class_timings(results_paths, *, passing_only=False):
    """Aggregate per-class total JUnit execution durations (in seconds) keyed by canonical shard key.

    When ``passing_only`` is True, any test class (canonical shard key) that has one or more
    failures or errors is excluded from the returned mapping.
    """
    xml_files = discover_junit_files(results_paths)
    class_timings = {}
    failed_keys = set()
    for path in xml_files:
        try:
            tree = ET.parse(path)
        except (ET.ParseError, OSError):
            continue
        root = tree.getroot()
        for suite in root.iter("testsuite"):
            cases = suite.findall("testcase")
            suite_has_case_times = False
            suite_case_keys = set()
            suite_has_case_failures = False
            for case in cases:
                classname = case.attrib.get("classname") or suite.attrib.get("name") or ""
                key = canonical_test_shard_key(classname)
                if not key:
                    continue
                suite_case_keys.add(key)
                if case.find("failure") is not None or case.find("error") is not None:
                    failed_keys.add(key)
                    suite_has_case_failures = True
                seconds = _parse_testcase_time_seconds(case)
                if seconds is not None:
                    suite_has_case_times = True
                    class_timings[key] = class_timings.get(key, 0.0) + seconds
            suite_key = canonical_test_shard_key(suite.attrib.get("name") or "")
            suite_failures = _parse_non_negative_int(suite.attrib.get("failures"))
            suite_errors = _parse_non_negative_int(suite.attrib.get("errors"))
            if (suite_failures > 0 or suite_errors > 0) and not suite_has_case_failures:
                if suite_key:
                    failed_keys.add(suite_key)
                failed_keys.update(suite_case_keys)
            if not suite_has_case_times:
                suite_seconds = _parse_testcase_time_seconds(suite)
                if suite_key and suite_seconds is not None:
                    class_timings[suite_key] = class_timings.get(suite_key, 0.0) + suite_seconds
    return {
        k: round(v, 3)
        for k, v in sorted(class_timings.items())
        if not (passing_only and k in failed_keys)
    }


def aggregate_shard_timing_manifests(input_paths):
    """Aggregate per-class timings from one or more per-shard timing JSON manifest files or directories."""
    json_files = discover_latency_files(input_paths)
    class_timings = {}
    for path in json_files:
        doc = load_json_strict(path)
        if not isinstance(doc, dict):
            raise ValueError(f"Shard timing input {path!r} must be a JSON object.")
        raw_timings = doc.get("classTimingsSeconds")
        if not isinstance(raw_timings, dict):
            raise ValueError(f"Shard timing input {path!r} is missing a 'classTimingsSeconds' object.")
        for raw_key, raw_val in raw_timings.items():
            key = canonical_test_shard_key(raw_key)
            if not key:
                continue
            if (
                not isinstance(raw_val, (int, float))
                or isinstance(raw_val, bool)
                or not math.isfinite(float(raw_val))
                or float(raw_val) < 0.0
            ):
                raise ValueError(
                    f"Shard timing input {path!r} has invalid duration {raw_val!r} for key {raw_key!r}."
                )
            class_timings[key] = class_timings.get(key, 0.0) + float(raw_val)
    return {k: round(v, 3) for k, v in sorted(class_timings.items())}


def build_shard_timings_document(
    class_timings,
    *,
    existing_doc=None,
    valid_keys=None,
    exclude_roborazzi=True,
    source_description="app/build/test-results/testDebugUnitTest",
    commit_sha=None,
    provenance_workflow=None,
    provenance_run_id=None,
    shard_index=None,
    shard_count=None,
):
    """Build a deterministic schema-v1 test shard timing manifest JSON document."""
    merged = {}
    if isinstance(existing_doc, dict) and isinstance(existing_doc.get("classTimingsSeconds"), dict):
        for raw_key, raw_val in existing_doc["classTimingsSeconds"].items():
            key = canonical_test_shard_key(raw_key)
            if not key:
                continue
            if exclude_roborazzi and is_roborazzi_test_shard_key(key):
                continue
            if isinstance(raw_val, (int, float)) and not isinstance(raw_val, bool) and math.isfinite(float(raw_val)) and float(raw_val) >= 0.0:
                merged[key] = round(float(raw_val), 3)

    for raw_key, raw_val in (class_timings or {}).items():
        key = canonical_test_shard_key(raw_key)
        if not key:
            continue
        if exclude_roborazzi and is_roborazzi_test_shard_key(key):
            continue
        if isinstance(raw_val, (int, float)) and not isinstance(raw_val, bool) and math.isfinite(float(raw_val)) and float(raw_val) >= 0.0:
            merged[key] = round(float(raw_val), 3)

    if valid_keys is not None:
        merged = {k: v for k, v in merged.items() if k in valid_keys}

    if exclude_roborazzi:
        merged = {k: v for k, v in merged.items() if not is_roborazzi_test_shard_key(k)}

    provenance = {}
    if provenance_workflow is not None and str(provenance_workflow).strip():
        provenance["workflow"] = str(provenance_workflow).strip()
    if provenance_run_id is not None and str(provenance_run_id).strip():
        run_id_str = str(provenance_run_id).strip()
        if not is_valid_run_id(run_id_str):
            raise ValueError(
                f"Invalid shard timing provenance runId {provenance_run_id!r}; expected a positive integer string."
            )
        provenance["runId"] = run_id_str
    if commit_sha is not None and str(commit_sha).strip():
        provenance["commitSha"] = require_valid_commit_sha(
            str(commit_sha).strip(),
            context="provenance.commitSha",
        )
    if shard_index is not None:
        if isinstance(shard_index, bool) or not isinstance(shard_index, int) or shard_index < 0:
            raise ValueError(f"Invalid shardIndex {shard_index!r}; expected non-negative integer.")
        provenance["shardIndex"] = shard_index
    if shard_count is not None:
        if isinstance(shard_count, bool) or not isinstance(shard_count, int) or shard_count < 1:
            raise ValueError(f"Invalid shardCount {shard_count!r}; expected positive integer.")
        provenance["shardCount"] = shard_count
    if shard_index is not None and shard_count is not None and shard_index >= shard_count:
        raise ValueError(
            f"shardIndex ({shard_index}) must be less than shardCount ({shard_count})."
        )

    ordered = {k: merged[k] for k in sorted(merged.keys())}
    doc = {
        "schemaVersion": SHARD_TIMINGS_SCHEMA_VERSION,
        "source": source_description,
    }
    if provenance:
        doc["provenance"] = provenance
    doc["classCount"] = len(ordered)
    doc["totalSeconds"] = round(sum(ordered.values()), 3)
    doc["classTimingsSeconds"] = ordered
    return doc


def discover_latency_files(latency_paths):
    if isinstance(latency_paths, (str, os.PathLike)):
        entries = [os.fspath(latency_paths)]
    else:
        entries = [os.fspath(p) for p in (latency_paths or []) if p]

    seen = {}
    for entry in entries:
        candidates = []
        if os.path.isdir(entry):
            candidates = glob.glob(os.path.join(entry, "**", "*.json"), recursive=True)
        elif os.path.isfile(entry):
            candidates = [entry]
        else:
            for match in glob.glob(entry, recursive=True):
                if os.path.isdir(match):
                    candidates.extend(glob.glob(os.path.join(match, "**", "*.json"), recursive=True))
                elif os.path.isfile(match):
                    candidates.append(match)

        for path in candidates:
            if not os.path.isfile(path):
                continue
            key = os.path.abspath(path)
            if key not in seen:
                seen[key] = os.path.normpath(path)

    return sorted(seen.values())


def parse_latency_reports(latency_paths):
    json_files = discover_latency_files(latency_paths)
    reports = []
    for path in json_files:
        try:
            with open(path, encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            continue
        if not isinstance(data, dict):
            continue
        test_name = str(data.get("testName") or os.path.splitext(os.path.basename(path))[0])
        suite = str(data.get("suite") or data.get("testClass") or "")
        operations = data.get("operations") if isinstance(data.get("operations"), list) else []
        violations = data.get("budgetViolations") if isinstance(data.get("budgetViolations"), list) else []
        assets = data.get("assets") if isinstance(data.get("assets"), dict) else None
        reports.append({
            "suite": suite,
            "testName": test_name,
            "status": str(data.get("status") or data.get("budgetStatus") or "PASS"),
            "enforcementMode": str(data.get("enforcementMode") or data.get("budgetMode") or "warn"),
            "totalElapsedMs": data.get("totalElapsedMs") if data.get("totalElapsedMs") is not None else data.get("elapsedMs"),
            "lastPingRttMs": data.get("lastPingRttMs"),
            "packetLossRatio": data.get("packetLossRatio"),
            "operations": operations,
            "assets": assets,
            "budgetViolations": violations,
        })
    return reports


LATENCY_BASELINE_SCHEMA_VERSION = 1
DEFAULT_LATENCY_SOFT_THRESHOLD_PCT = 50.0
DEFAULT_LATENCY_HARD_THRESHOLD_PCT = 150.0
DEFAULT_LATENCY_MIN_DELTA_MS = 250.0
DEFAULT_LATENCY_MIN_DELTA_REL_CAP = 0.15
MAX_UNCAPPED_LATENCY_NOISE_FLOOR_REL_CAP = 3.0
MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS = 10.0
MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS = 25.0
MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS = 50.0
LATENCY_NOISE_FLOOR_FAST_BUCKET_THRESHOLD_MS = 50.0
LATENCY_NOISE_FLOOR_MID_BUCKET_THRESHOLD_MS = 100.0
MAX_FAST_NON_ZERO_LATENCY_NOISE_FLOOR_MS = 25.0
MAX_MID_NON_ZERO_LATENCY_NOISE_FLOOR_MS = 40.0
PLACEHOLDER_LOGIN_ELAPSED_MS = 2500.0
PLACEHOLDER_LOGIN_CLUSTER_MIN_COUNT = 3
MAX_PROVENANCE_LOGIN_ELAPSED_MS = 3000.0
TELEPORT_OPERATION_NAMES = frozenset({
    "inter_region_teleport",
    "inter_region_teleport_out",
    "inter_region_teleport_back",
    "inter_region_teleport_home",
    "teleport_to_neighbour",
    "teleport_offer_arrival",
    "local_teleport",
})
INTER_REGION_TELEPORT_OPERATION_NAMES = frozenset({
    "inter_region_teleport",
    "inter_region_teleport_out",
    "inter_region_teleport_back",
    "inter_region_teleport_home",
    "teleport_to_neighbour",
    "teleport_offer_arrival",
})
MAX_PROVENANCE_TELEPORT_ELAPSED_MS = 20000.0
TELEPORT_PEER_OUTLIER_RATIO = 5.0
TELEPORT_PEER_OUTLIER_MIN_MS = 15000.0
MAX_PROVENANCE_CHAT_ECHO_ELAPSED_MS = 5000.0
CHAT_ECHO_PEER_OUTLIER_RATIO = 10.0
CHAT_ECHO_PEER_OUTLIER_MIN_MS = 2000.0
HANDSHAKE_OPERATION_NAMES = frozenset({"region_handshake", "relogin_region_handshake"})
MIN_HANDSHAKE_BASELINE_ELAPSED_MS = 1.0
MIN_PROVENANCE_REGION_HANDSHAKE_MS = MIN_HANDSHAKE_BASELINE_ELAPSED_MS
REGION_HANDSHAKE_OPERATIONS = HANDSHAKE_OPERATION_NAMES
LIVE_TEST_INSTRUMENTATION_DIR = "core/src/liveTest"
LIVE_LATENCY_METRICS_FILE = "core/src/testFixtures/kotlin/app/linkpoint/core/LiveLatencyMetrics.kt"
DEFAULT_PING_RTT_MIN_DELTA_MS = 25.0
DEFAULT_PACKET_LOSS_WARN_DELTA = 0.005
DEFAULT_PACKET_LOSS_FAIL_DELTA = 0.01
DEFAULT_ASSET_COMPLETION_WARN_DELTA = 0.02
DEFAULT_ASSET_COMPLETION_FAIL_DELTA = 0.10
DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS = 14.0


def _parse_utc_timestamp(value):
    """Parse an ISO-8601 UTC timestamp string (ending in 'Z' or '+00:00') into an aware UTC datetime."""
    if not isinstance(value, str):
        return None
    text = value.strip()
    if not text or not (text.endswith("Z") or text.endswith("+00:00")):
        return None
    normalized = text[:-1] + "+00:00" if text.endswith("Z") else text
    try:
        parsed = datetime.fromisoformat(normalized)
    except ValueError:
        return None
    if parsed.tzinfo is None:
        return None
    return parsed.astimezone(timezone.utc)

_RUN_ID_RE = re.compile(r"^[1-9][0-9]*$")
_SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")
_WORKFLOW_INPUT_DEFAULT_RE = re.compile(r"^\s+default:\s*['\"]?([^'\"\s#]+)['\"]?\s*(?:#.*)?$")
_WORKFLOW_ENV_FALLBACK_RE = re.compile(
    r"^\s+([A-Z0-9_]+):\s*\$\{\{\s*inputs\.([a-z0-9_]+)\s*\|\|\s*['\"]([^'\"]+)['\"]\s*\}\}\s*(?:#.*)?$"
)
_WORKFLOW_PERMISSION_ENTRY_RE = re.compile(r"^\s+([a-z0-9_-]+):\s*([a-z0-9_-]+)\s*(?:#.*)?$")


def is_valid_run_id(run_id):
    return isinstance(run_id, str) and bool(_RUN_ID_RE.fullmatch(run_id.strip()))


def is_valid_sha256_hex(value):
    return isinstance(value, str) and bool(_SHA256_HEX_RE.fullmatch(value.strip()))


def compute_live_instrumentation_digest(repo_root=None):
    """Compute a deterministic SHA-256 digest of live-test instrumentation files.

    Covers all regular files under ``core/src/liveTest/**`` and
    ``core/src/testFixtures/kotlin/app/linkpoint/core/LiveLatencyMetrics.kt``.
    """
    root = os.path.abspath(
        os.fspath(repo_root) if repo_root is not None else os.path.join(_CI_DIR, "..", "..")
    )
    live_test_dir = os.path.join(root, *LIVE_TEST_INSTRUMENTATION_DIR.split("/"))
    metrics_file = os.path.join(root, *LIVE_LATENCY_METRICS_FILE.split("/"))
    if not os.path.isdir(live_test_dir):
        raise FileNotFoundError(
            f"Live-test instrumentation directory not found: {live_test_dir}"
        )
    if not os.path.isfile(metrics_file):
        raise FileNotFoundError(
            f"Live latency metrics file not found: {metrics_file}"
        )

    entries = []
    for dirpath, dirnames, filenames in os.walk(live_test_dir):
        dirnames.sort()
        for filename in sorted(filenames):
            abs_path = os.path.join(dirpath, filename)
            if not os.path.isfile(abs_path):
                continue
            rel_posix = os.path.relpath(abs_path, root).replace(os.sep, "/")
            entries.append((rel_posix, abs_path))

    if not entries:
        raise ValueError(
            f"No live-test instrumentation files found under {live_test_dir}"
        )

    entries.append((LIVE_LATENCY_METRICS_FILE, metrics_file))
    entries.sort(key=lambda item: item[0])

    hasher = hashlib.sha256()
    for rel_posix, abs_path in entries:
        with open(abs_path, "rb") as fh:
            content = fh.read().replace(b"\r\n", b"\n")
        header = f"{rel_posix}\n{len(content)}\n".encode("utf-8")
        hasher.update(header)
        hasher.update(content)
        hasher.update(b"\n")
    return hasher.hexdigest()


def _round_ms_metric(value):
    num = float(value)
    if 0.0 < num < 1.0:
        return round(num, 3)
    return round(num, 1)


def _format_ms_metric(value, *, signed=False):
    num = float(value)
    if num == 0.0:
        num = 0.0
    if 0.0 < abs(num) < 1.0:
        return f"{num:+.3f}ms" if signed else f"{num:.3f}ms"
    return f"{num:+.0f}ms" if signed else f"{num:.0f}ms"


def _require_finite_number(value, label, *, non_negative=False):
    if not isinstance(value, (int, float)) or isinstance(value, bool) or not math.isfinite(float(value)):
        raise ValueError(f"{label} must be a finite number (got {value!r})")
    num = float(value)
    if non_negative and num < 0.0:
        raise ValueError(f"{label} must be non-negative (got {value!r})")
    return num


def _resolve_non_zero_noise_floor_cap(abs_base_ms):
    """Return the tiered upper cap (ms) for non-zero absolute noise floors."""
    if abs_base_ms < LATENCY_NOISE_FLOOR_FAST_BUCKET_THRESHOLD_MS:
        return min(MAX_FAST_NON_ZERO_LATENCY_NOISE_FLOOR_MS, MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS)
    if abs_base_ms < LATENCY_NOISE_FLOOR_MID_BUCKET_THRESHOLD_MS:
        return min(MAX_MID_NON_ZERO_LATENCY_NOISE_FLOOR_MS, MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS)
    return MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS


def resolve_latency_noise_floor(
    base_ms,
    *,
    metric_override=None,
    default_min_delta=DEFAULT_LATENCY_MIN_DELTA_MS,
    min_delta_rel_cap=DEFAULT_LATENCY_MIN_DELTA_REL_CAP,
    min_abs_floor=MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
    allow_uncapped=False,
    zero_baseline_max_floor=MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS,
):
    """Resolve the effective absolute noise floor (ms) for a live-latency metric.

    Mirrors ``resolve_noise_floor`` in ``tools/ci/report_benchmarks.py``.
    Uses a per-metric ``minDeltaMs`` override if provided, or otherwise
    ``default_min_delta``. For non-zero ``base_ms`` when ``min_delta_rel_cap > 0``
    and ``allow_uncapped`` is ``False``, the absolute floor component is capped
    by latency tier (at most 25ms for baselines < 50ms, 40ms for 50ms..100ms,
    and ``MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS`` for >= 100ms), and the resolved
    floor is ``min(base_floor, max(abs(base_ms) * min_delta_rel_cap, bounded_min_abs))``
    so oversized overrides or defaults never blind regression gates while small
    baselines tolerate bounded runner jitter configured by ``minAbsNoiseFloorMs``
    (defaulting to ``MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS``, while preserving
    tighter explicit ``metric_override`` values). Explicit
    ``allowUncappedNoiseFloor`` opt-out entries remain bounded by
    ``MAX_UNCAPPED_LATENCY_NOISE_FLOOR_REL_CAP``. For zero ``base_ms`` when
    ``allow_uncapped`` is ``False`` and ``zero_baseline_max_floor`` is not
    ``None``, the floor is capped by ``zero_baseline_max_floor`` (defaulting to
    ``MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS`` for operation timings; callers
    evaluating ``lastPingRttMs`` pass ``zero_baseline_max_floor=None`` so
    ``pingRttMinDeltaMs`` is honored on loopback ``0.0 ms`` baselines).
    """
    if metric_override is not None:
        base_floor = max(0.0, float(metric_override))
    else:
        base_floor = max(0.0, float(default_min_delta))
    base_val = float(base_ms)
    if base_val != 0.0:
        if not allow_uncapped and float(min_delta_rel_cap) > 0.0:
            abs_base = abs(base_val)
            tier_cap = _resolve_non_zero_noise_floor_cap(abs_base)
            bounded_min_abs = min(
                max(0.0, float(min_abs_floor)),
                tier_cap,
            )
            return min(base_floor, max(abs_base * float(min_delta_rel_cap), bounded_min_abs))
        if allow_uncapped and MAX_UNCAPPED_LATENCY_NOISE_FLOOR_REL_CAP > 0.0:
            return min(base_floor, abs(base_val) * MAX_UNCAPPED_LATENCY_NOISE_FLOOR_REL_CAP)
    elif not allow_uncapped and zero_baseline_max_floor is not None:
        return min(base_floor, max(0.0, float(zero_baseline_max_floor)))
    return base_floor


def validate_latency_baseline_document(
    data,
    source="<latency-baseline>",
    *,
    require_run_provenance=False,
    expected_instrumentation_sha256=None,
    allow_pending_calibration=False,
    enforce_outlier_guards=None,
    max_pending_calibration_age_days=DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
    now_utc=None,
):
    """Strictly validate a live-latency baseline JSON document and return it."""
    if not isinstance(data, dict):
        raise ValueError(f"Latency baseline file {source!r} must be a JSON object")

    max_age_days = _require_finite_number(
        max_pending_calibration_age_days,
        "max_pending_calibration_age_days",
        non_negative=True,
    )
    if max_age_days <= 0.0:
        raise ValueError(
            f"max_pending_calibration_age_days must be > 0 (got {max_pending_calibration_age_days!r})"
        )

    schema_version = data.get("schemaVersion")
    if (
        not isinstance(schema_version, int)
        or isinstance(schema_version, bool)
        or schema_version != LATENCY_BASELINE_SCHEMA_VERSION
    ):
        raise ValueError(
            f"Latency baseline file {source!r} has unsupported schemaVersion {schema_version!r} "
            f"(expected {LATENCY_BASELINE_SCHEMA_VERSION})"
        )

    if expected_instrumentation_sha256 is not None:
        if not is_valid_sha256_hex(expected_instrumentation_sha256):
            raise ValueError(
                f"Expected instrumentationSha256 must be a 64-character lowercase hexadecimal "
                f"SHA-256 digest (got {expected_instrumentation_sha256!r})"
            )
        expected_instrumentation_sha256 = expected_instrumentation_sha256.strip()

    has_pending_calibration = "pendingCalibration" in data
    if has_pending_calibration:
        if require_run_provenance and not allow_pending_calibration:
            raise ValueError(
                f"Latency baseline file {source!r} must not contain 'pendingCalibration'; "
                "re-run the refresh workflow and promote a calibrated baseline."
            )
        pending = data.get("pendingCalibration")
        if not isinstance(pending, dict):
            raise ValueError(
                f"Latency baseline file {source!r} 'pendingCalibration' must be a JSON object"
            )
        reason = pending.get("reason")
        if not isinstance(reason, str) or not reason.strip():
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration.reason must be a non-empty string"
            )
        target_digest = pending.get("targetInstrumentationSha256")
        if not is_valid_sha256_hex(target_digest):
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration.targetInstrumentationSha256 "
                f"must be a 64-character lowercase hexadecimal SHA-256 digest (got {target_digest!r})"
            )
        if (
            expected_instrumentation_sha256 is not None
            and target_digest.strip() != expected_instrumentation_sha256
        ):
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration.targetInstrumentationSha256 "
                f"({target_digest.strip()}) does not match current instrumentation digest "
                f"({expected_instrumentation_sha256})."
            )
        current_time = (
            datetime.now(timezone.utc)
            if now_utc is None
            else (
                now_utc.astimezone(timezone.utc)
                if now_utc.tzinfo is not None
                else now_utc.replace(tzinfo=timezone.utc)
            )
        )
        expires_raw = pending.get("expiresAtUtc")
        expires_ts = _parse_utc_timestamp(expires_raw)
        if expires_ts is None:
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration.expiresAtUtc "
                f"({expires_raw!r}) must be a valid ISO-8601 UTC timestamp"
            )
        if current_time > expires_ts:
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration expired at "
                f"{expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')} "
                f"(current UTC: {current_time.strftime('%Y-%m-%dT%H:%M:%SZ')})"
            )
        raw_commit = data.get("commit") if isinstance(data.get("commit"), dict) else {}
        marker_raw = (
            pending.get("createdAtUtc")
            or pending.get("markedAtUtc")
            or data.get("generatedAtUtc")
            or raw_commit.get("timestampUtc")
        )
        marker_ts = _parse_utc_timestamp(marker_raw)
        if marker_ts is None:
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration has no valid UTC timestamp "
                "(pendingCalibration.createdAtUtc / markedAtUtc, generatedAtUtc, or commit.timestampUtc) "
                "to bound calibration staleness"
            )
        if expires_ts <= marker_ts:
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration.expiresAtUtc "
                f"({expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}) must be after "
                f"{marker_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}"
            )
        window_days = (expires_ts - marker_ts).total_seconds() / 86400.0
        if window_days > max_age_days:
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration window ({window_days:.1f} days "
                f"from {marker_ts.strftime('%Y-%m-%dT%H:%M:%SZ')} to "
                f"{expires_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}) exceeds {max_age_days:.1f}-day limit"
            )
        age_days = (current_time - marker_ts).total_seconds() / 86400.0
        if age_days > max_age_days:
            raise ValueError(
                f"Latency baseline file {source!r} pendingCalibration is stale "
                f"({age_days:.1f} days old since {marker_ts.strftime('%Y-%m-%dT%H:%M:%SZ')}, "
                f"exceeds {max_age_days:.1f}-day limit)"
            )

    commit_info = None
    if "commit" in data or require_run_provenance or expected_instrumentation_sha256 is not None:
        commit_info = data.get("commit")
        if not isinstance(commit_info, dict):
            raise ValueError(f"Latency baseline file {source!r} 'commit' must be a JSON object")
        if "sha" in commit_info or require_run_provenance:
            require_valid_commit_sha(
                commit_info.get("sha"),
                f"Latency baseline file {source!r} commit.sha",
            )
        if "workflow" in commit_info or require_run_provenance:
            workflow_val = commit_info.get("workflow")
            if not isinstance(workflow_val, str) or not workflow_val.strip():
                raise ValueError(
                    f"Latency baseline file {source!r} commit.workflow must be a non-empty string "
                    f"(got {workflow_val!r})"
                )
        if "runId" in commit_info or require_run_provenance:
            run_id_val = commit_info.get("runId")
            if not is_valid_run_id(run_id_val):
                raise ValueError(
                    f"Latency baseline file {source!r} commit.runId must be a positive integer "
                    f"GitHub Actions run ID string (got {run_id_val!r})"
                )
        if (
            "instrumentationSha256" in commit_info
            or (require_run_provenance and not has_pending_calibration)
            or (expected_instrumentation_sha256 is not None and not has_pending_calibration)
        ):
            digest_val = commit_info.get("instrumentationSha256")
            if not is_valid_sha256_hex(digest_val):
                raise ValueError(
                    f"Latency baseline file {source!r} commit.instrumentationSha256 must be a "
                    f"64-character lowercase hexadecimal SHA-256 digest (got {digest_val!r})"
                )
            if (
                expected_instrumentation_sha256 is not None
                and not has_pending_calibration
                and digest_val.strip() != expected_instrumentation_sha256
            ):
                raise ValueError(
                    f"Latency baseline file {source!r} commit.instrumentationSha256 "
                    f"({digest_val.strip()}) does not match current instrumentation digest "
                    f"({expected_instrumentation_sha256}); re-run the baseline refresh workflow "
                    "on main before promoting."
                )

    if "environment" in data and not isinstance(data.get("environment"), dict):
        raise ValueError(f"Latency baseline file {source!r} 'environment' must be a JSON object")

    defaults = data.get("defaults")
    if not isinstance(defaults, dict):
        raise ValueError(f"Latency baseline file {source!r} must contain a 'defaults' JSON object")

    default_soft = _require_finite_number(
        defaults.get("softThresholdPct"),
        f"Latency baseline file {source!r} defaults.softThresholdPct",
        non_negative=True,
    )
    default_hard = _require_finite_number(
        defaults.get("hardThresholdPct"),
        f"Latency baseline file {source!r} defaults.hardThresholdPct",
        non_negative=True,
    )
    default_min_delta = _require_finite_number(
        defaults.get("minDeltaMs"),
        f"Latency baseline file {source!r} defaults.minDeltaMs",
        non_negative=True,
    )
    default_min_rel_cap = DEFAULT_LATENCY_MIN_DELTA_REL_CAP
    if "minDeltaRelCap" in defaults:
        default_min_rel_cap = _require_finite_number(
            defaults.get("minDeltaRelCap"),
            f"Latency baseline file {source!r} defaults.minDeltaRelCap",
            non_negative=True,
        )
    default_min_abs_floor = MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS
    if "minAbsNoiseFloorMs" in defaults:
        default_min_abs_floor = _require_finite_number(
            defaults.get("minAbsNoiseFloorMs"),
            f"Latency baseline file {source!r} defaults.minAbsNoiseFloorMs",
            non_negative=True,
        )
    if default_min_abs_floor > MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS:
        raise ValueError(
            f"Latency baseline file {source!r} has blinding effective noise floor: "
            f"defaults.minAbsNoiseFloorMs ({default_min_abs_floor:.6g}) exceeds "
            f"MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS ({MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS:g}); "
            f"lower defaults.minAbsNoiseFloorMs or opt in per metric with 'allowUncappedNoiseFloor': true."
        )
    if default_soft > default_hard:
        raise ValueError(
            f"Latency baseline file {source!r} defaults.softThresholdPct ({default_soft}) "
            f"must be <= defaults.hardThresholdPct ({default_hard})"
        )

    default_p50_soft = default_soft
    if "p50SoftThresholdPct" in defaults:
        default_p50_soft = _require_finite_number(
            defaults["p50SoftThresholdPct"],
            f"Latency baseline file {source!r} defaults.p50SoftThresholdPct",
            non_negative=True,
        )
    default_p50_hard = default_hard
    if "p50HardThresholdPct" in defaults:
        default_p50_hard = _require_finite_number(
            defaults["p50HardThresholdPct"],
            f"Latency baseline file {source!r} defaults.p50HardThresholdPct",
            non_negative=True,
        )
    if default_p50_soft > default_p50_hard:
        raise ValueError(
            f"Latency baseline file {source!r} defaults.p50SoftThresholdPct ({default_p50_soft}) "
            f"must be <= defaults.p50HardThresholdPct ({default_p50_hard})"
        )

    default_p95_soft = default_soft
    if "p95SoftThresholdPct" in defaults:
        default_p95_soft = _require_finite_number(
            defaults["p95SoftThresholdPct"],
            f"Latency baseline file {source!r} defaults.p95SoftThresholdPct",
            non_negative=True,
        )
    default_p95_hard = default_hard
    if "p95HardThresholdPct" in defaults:
        default_p95_hard = _require_finite_number(
            defaults["p95HardThresholdPct"],
            f"Latency baseline file {source!r} defaults.p95HardThresholdPct",
            non_negative=True,
        )
    if default_p95_soft > default_p95_hard:
        raise ValueError(
            f"Latency baseline file {source!r} defaults.p95SoftThresholdPct ({default_p95_soft}) "
            f"must be <= defaults.p95HardThresholdPct ({default_p95_hard})"
        )

    default_ping_soft = default_soft
    if "pingRttSoftThresholdPct" in defaults:
        default_ping_soft = _require_finite_number(
            defaults["pingRttSoftThresholdPct"],
            f"Latency baseline file {source!r} defaults.pingRttSoftThresholdPct",
            non_negative=True,
        )
    default_ping_hard = default_hard
    if "pingRttHardThresholdPct" in defaults:
        default_ping_hard = _require_finite_number(
            defaults["pingRttHardThresholdPct"],
            f"Latency baseline file {source!r} defaults.pingRttHardThresholdPct",
            non_negative=True,
        )
    if default_ping_soft > default_ping_hard:
        raise ValueError(
            f"Latency baseline file {source!r} defaults.pingRttSoftThresholdPct ({default_ping_soft}) "
            f"must be <= defaults.pingRttHardThresholdPct ({default_ping_hard})"
        )
    default_ping_min_delta = DEFAULT_PING_RTT_MIN_DELTA_MS
    if "pingRttMinDeltaMs" in defaults:
        default_ping_min_delta = _require_finite_number(
            defaults["pingRttMinDeltaMs"],
            f"Latency baseline file {source!r} defaults.pingRttMinDeltaMs",
            non_negative=True,
        )

    default_loss_warn = DEFAULT_PACKET_LOSS_WARN_DELTA
    if "packetLossWarnDelta" in defaults:
        default_loss_warn = _require_finite_number(
            defaults["packetLossWarnDelta"],
            f"Latency baseline file {source!r} defaults.packetLossWarnDelta",
            non_negative=True,
        )
    default_loss_fail = DEFAULT_PACKET_LOSS_FAIL_DELTA
    if "packetLossFailDelta" in defaults:
        default_loss_fail = _require_finite_number(
            defaults["packetLossFailDelta"],
            f"Latency baseline file {source!r} defaults.packetLossFailDelta",
            non_negative=True,
        )
    if default_loss_warn > default_loss_fail:
        raise ValueError(
            f"Latency baseline file {source!r} defaults.packetLossWarnDelta ({default_loss_warn}) "
            f"must be <= defaults.packetLossFailDelta ({default_loss_fail})"
        )

    default_asset_warn = DEFAULT_ASSET_COMPLETION_WARN_DELTA
    if "assetCompletionWarnDelta" in defaults:
        default_asset_warn = _require_finite_number(
            defaults["assetCompletionWarnDelta"],
            f"Latency baseline file {source!r} defaults.assetCompletionWarnDelta",
            non_negative=True,
        )
    default_asset_fail = DEFAULT_ASSET_COMPLETION_FAIL_DELTA
    if "assetCompletionFailDelta" in defaults:
        default_asset_fail = _require_finite_number(
            defaults["assetCompletionFailDelta"],
            f"Latency baseline file {source!r} defaults.assetCompletionFailDelta",
            non_negative=True,
        )
    if default_asset_warn > default_asset_fail:
        raise ValueError(
            f"Latency baseline file {source!r} defaults.assetCompletionWarnDelta ({default_asset_warn}) "
            f"must be <= defaults.assetCompletionFailDelta ({default_asset_fail})"
        )

    metrics = data.get("metrics")
    if not isinstance(metrics, dict) or not metrics:
        raise ValueError(
            f"Latency baseline file {source!r} must contain a non-empty 'metrics' mapping"
        )

    placeholder_login_keys = []
    sub_ms_handshake_entries = []
    login_retry_outlier_entries = []
    teleport_entries = []
    inter_region_teleport_entries = []
    chat_echo_entries = []

    for key, entry in metrics.items():
        if not isinstance(key, str) or not key.strip():
            raise ValueError(
                f"Latency baseline file {source!r} contains an invalid metric key {key!r}"
            )
        if not isinstance(entry, dict):
            raise ValueError(
                f"Latency baseline entry {key!r} in {source!r} must be a JSON object"
            )

        entry_elapsed = _require_finite_number(
            entry.get("elapsedMs"),
            f"Latency baseline entry {key!r} elapsedMs",
            non_negative=True,
        )
        operation_name = key.rsplit("::", 1)[-1].strip().lower()
        is_login_op = "login" in operation_name and operation_name not in HANDSHAKE_OPERATION_NAMES
        if is_login_op and math.isclose(
            entry_elapsed,
            PLACEHOLDER_LOGIN_ELAPSED_MS,
            rel_tol=0.0,
            abs_tol=1e-9,
        ):
            placeholder_login_keys.append(key)
        if is_login_op and entry_elapsed >= MAX_PROVENANCE_LOGIN_ELAPSED_MS:
            login_retry_outlier_entries.append((key, entry_elapsed))
        if (
            operation_name in HANDSHAKE_OPERATION_NAMES
            and entry_elapsed < MIN_HANDSHAKE_BASELINE_ELAPSED_MS
        ):
            sub_ms_handshake_entries.append((key, entry_elapsed))
        if operation_name in TELEPORT_OPERATION_NAMES or (
            "teleport" in operation_name and "delivery" not in operation_name
        ):
            teleport_entries.append((key, entry_elapsed))
            if operation_name in INTER_REGION_TELEPORT_OPERATION_NAMES:
                inter_region_teleport_entries.append((key, entry_elapsed))
        if operation_name == "chat_echo":
            chat_echo_entries.append((key, entry_elapsed))
        allow_zero_elapsed = False
        if "allowZeroElapsedMs" in entry:
            raw_allow_zero = entry["allowZeroElapsedMs"]
            if not isinstance(raw_allow_zero, bool):
                raise ValueError(
                    f"Latency baseline entry {key!r} allowZeroElapsedMs must be a boolean "
                    f"(got {raw_allow_zero!r})"
                )
            allow_zero_elapsed = raw_allow_zero
        if entry_elapsed <= 0.0:
            if require_run_provenance:
                raise ValueError(
                    f"Latency baseline entry {key!r} elapsedMs must be > 0.0 when "
                    f"--require-run-provenance is enabled (got {entry_elapsed})"
                )
            if not allow_zero_elapsed:
                raise ValueError(
                    f"Latency baseline entry {key!r} elapsedMs must be > 0.0 (got {entry_elapsed}); "
                    f"calibrate a positive baseline or set 'allowZeroElapsedMs': true."
                )

        entry_soft = default_soft
        if "softThresholdPct" in entry:
            entry_soft = _require_finite_number(
                entry["softThresholdPct"],
                f"Latency baseline entry {key!r} softThresholdPct",
                non_negative=True,
            )
        entry_hard = default_hard
        if "hardThresholdPct" in entry:
            entry_hard = _require_finite_number(
                entry["hardThresholdPct"],
                f"Latency baseline entry {key!r} hardThresholdPct",
                non_negative=True,
            )
        entry_min_delta = None
        if "minDeltaMs" in entry:
            entry_min_delta = _require_finite_number(
                entry["minDeltaMs"],
                f"Latency baseline entry {key!r} minDeltaMs",
                non_negative=True,
            )
        entry_rel_cap = default_min_rel_cap
        if "minDeltaRelCap" in entry:
            entry_rel_cap = _require_finite_number(
                entry["minDeltaRelCap"],
                f"Latency baseline entry {key!r} minDeltaRelCap",
                non_negative=True,
            )
        entry_min_abs_floor = default_min_abs_floor
        if "minAbsNoiseFloorMs" in entry:
            entry_min_abs_floor = _require_finite_number(
                entry["minAbsNoiseFloorMs"],
                f"Latency baseline entry {key!r} minAbsNoiseFloorMs",
                non_negative=True,
            )
        allow_uncapped = False
        if "allowUncappedNoiseFloor" in entry:
            raw_allow_uncapped = entry["allowUncappedNoiseFloor"]
            if not isinstance(raw_allow_uncapped, bool):
                raise ValueError(
                    f"Latency baseline entry {key!r} allowUncappedNoiseFloor must be a boolean "
                    f"(got {raw_allow_uncapped!r})"
                )
            allow_uncapped = raw_allow_uncapped
        if entry_soft > entry_hard:
            raise ValueError(
                f"Latency baseline entry {key!r} softThresholdPct ({entry_soft}) "
                f"must be <= hardThresholdPct ({entry_hard})"
            )

        if not allow_uncapped:
            effective_floor = resolve_latency_noise_floor(
                entry_elapsed,
                metric_override=entry_min_delta,
                default_min_delta=default_min_delta,
                min_delta_rel_cap=entry_rel_cap,
                min_abs_floor=entry_min_abs_floor,
                allow_uncapped=False,
            )
            if entry_elapsed != 0.0:
                soft_abs = abs(entry_elapsed) * (entry_soft / 100.0)
                hard_abs = abs(entry_elapsed) * (entry_hard / 100.0)
                if entry_min_abs_floor > MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS:
                    raise ValueError(
                        f"Latency baseline entry {key!r} has blinding effective noise floor "
                        f"({entry_min_abs_floor:.6g}) from minAbsNoiseFloorMs > "
                        f"MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS ({MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS:g}); "
                        f"lower minAbsNoiseFloorMs or set 'allowUncappedNoiseFloor': true."
                    )
                if entry_min_delta is not None and entry_min_delta > 0.0 and entry_min_delta >= soft_abs:
                    raise ValueError(
                        f"Latency baseline entry {key!r} has blinding minDeltaMs ({entry_min_delta}) "
                        f">= soft threshold delta ({soft_abs:.6g}, {entry_soft:.1f}% of elapsedMs {entry_elapsed}); "
                        f"remove the stale override or set 'allowUncappedNoiseFloor': true."
                    )
                rel_capped_floor = resolve_latency_noise_floor(
                    entry_elapsed,
                    metric_override=entry_min_delta,
                    default_min_delta=default_min_delta,
                    min_delta_rel_cap=entry_rel_cap,
                    min_abs_floor=0.0,
                    allow_uncapped=False,
                )
                if rel_capped_floor > 0.0 and rel_capped_floor >= soft_abs:
                    raise ValueError(
                        f"Latency baseline entry {key!r} has blinding effective noise floor ({rel_capped_floor:.6g}) "
                        f">= soft threshold delta ({soft_abs:.6g}, {entry_soft:.1f}% of elapsedMs {entry_elapsed}); "
                        f"lower minDeltaRelCap/noise floor or set 'allowUncappedNoiseFloor': true."
                    )
                if (
                    entry_elapsed >= LATENCY_NOISE_FLOOR_MID_BUCKET_THRESHOLD_MS
                    and effective_floor > 0.0
                    and effective_floor >= soft_abs
                ):
                    raise ValueError(
                        f"Latency baseline entry {key!r} has blinding effective noise floor ({effective_floor:.6g}) "
                        f">= soft threshold delta ({soft_abs:.6g}, {entry_soft:.1f}% of elapsedMs {entry_elapsed}); "
                        f"lower minAbsNoiseFloorMs/noise floor or set 'allowUncappedNoiseFloor': true."
                    )
                if (
                    entry_elapsed >= LATENCY_NOISE_FLOOR_FAST_BUCKET_THRESHOLD_MS
                    and effective_floor > 0.0
                    and effective_floor >= hard_abs
                ):
                    raise ValueError(
                        f"Latency baseline entry {key!r} has blinding effective noise floor ({effective_floor:.6g}) "
                        f">= hard threshold delta ({hard_abs:.6g}, {entry_hard:.1f}% of elapsedMs {entry_elapsed}); "
                        f"lower minAbsNoiseFloorMs/noise floor or set 'allowUncappedNoiseFloor': true."
                    )
            else:
                if entry_min_delta is not None and entry_min_delta > MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS:
                    raise ValueError(
                        f"Latency baseline entry {key!r} with elapsedMs=0 has oversized minDeltaMs "
                        f"({entry_min_delta}) > strict cap ({MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS}); "
                        f"lower minDeltaMs or set 'allowUncappedNoiseFloor': true."
                    )
                if effective_floor > MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS:
                    raise ValueError(
                        f"Latency baseline entry {key!r} with elapsedMs=0 has oversized effective noise floor "
                        f"({effective_floor:.6g}) > strict cap ({MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS}); "
                        f"lower defaults.minDeltaMs or set 'allowUncappedNoiseFloor': true."
                    )

        for pct_field, soft_field, hard_field, def_s, def_h in (
            ("p50Ms", "p50SoftThresholdPct", "p50HardThresholdPct", default_p50_soft, default_p50_hard),
            ("p95Ms", "p95SoftThresholdPct", "p95HardThresholdPct", default_p95_soft, default_p95_hard),
        ):
            pct_soft = def_s
            if soft_field in entry:
                pct_soft = _require_finite_number(
                    entry[soft_field],
                    f"Latency baseline entry {key!r} {soft_field}",
                    non_negative=True,
                )
            pct_hard = def_h
            if hard_field in entry:
                pct_hard = _require_finite_number(
                    entry[hard_field],
                    f"Latency baseline entry {key!r} {hard_field}",
                    non_negative=True,
                )
            if pct_soft > pct_hard:
                raise ValueError(
                    f"Latency baseline entry {key!r} {soft_field} ({pct_soft}) "
                    f"must be <= {hard_field} ({pct_hard})"
                )
            if pct_field in entry:
                _require_finite_number(
                    entry[pct_field],
                    f"Latency baseline entry {key!r} {pct_field}",
                    non_negative=True,
                )

    if require_run_provenance and len(placeholder_login_keys) >= PLACEHOLDER_LOGIN_CLUSTER_MIN_COUNT:
        sample_keys = ", ".join(repr(k) for k in placeholder_login_keys[:5])
        suffix = f", ... (+{len(placeholder_login_keys) - 5} more)" if len(placeholder_login_keys) > 5 else ""
        raise ValueError(
            f"Latency baseline file {source!r} contains a repeated hardcoded "
            f"{PLACEHOLDER_LOGIN_ELAPSED_MS:.1f} ms placeholder cluster across "
            f"{len(placeholder_login_keys)} login metric(s) ({sample_keys}{suffix}); "
            "refresh the baseline from a live CI run before enabling --require-run-provenance"
        )

    teleport_outlier_entries = []
    seen_teleport_outliers = set()
    for key, val in teleport_entries:
        if val > MAX_PROVENANCE_TELEPORT_ELAPSED_MS:
            teleport_outlier_entries.append((key, val, f"> {MAX_PROVENANCE_TELEPORT_ELAPSED_MS:.1f}ms"))
            seen_teleport_outliers.add(key)
    if len(inter_region_teleport_entries) >= 2:
        for idx, (key, val) in enumerate(inter_region_teleport_entries):
            if key in seen_teleport_outliers:
                continue
            peer_vals = [v for j, (_, v) in enumerate(inter_region_teleport_entries) if j != idx]
            peer_median = float(statistics.median(peer_vals))
            peer_limit = max(peer_median * TELEPORT_PEER_OUTLIER_RATIO, TELEPORT_PEER_OUTLIER_MIN_MS)
            if val > peer_limit:
                teleport_outlier_entries.append(
                    (key, val, f"> {peer_limit:.1f}ms (peer median {peer_median:.1f}ms)")
                )
                seen_teleport_outliers.add(key)

    chat_echo_outlier_entries = []
    seen_chat_echo_outliers = set()
    for key, val in chat_echo_entries:
        if val > MAX_PROVENANCE_CHAT_ECHO_ELAPSED_MS:
            chat_echo_outlier_entries.append((key, val, f"> {MAX_PROVENANCE_CHAT_ECHO_ELAPSED_MS:.1f}ms"))
            seen_chat_echo_outliers.add(key)
    if len(chat_echo_entries) >= 2:
        for idx, (key, val) in enumerate(chat_echo_entries):
            if key in seen_chat_echo_outliers:
                continue
            peer_vals = [v for j, (_, v) in enumerate(chat_echo_entries) if j != idx]
            peer_median = float(statistics.median(peer_vals))
            peer_limit = max(peer_median * CHAT_ECHO_PEER_OUTLIER_RATIO, CHAT_ECHO_PEER_OUTLIER_MIN_MS)
            if val > peer_limit:
                chat_echo_outlier_entries.append(
                    (key, val, f"> {peer_limit:.1f}ms (peer median {peer_median:.1f}ms)")
                )
                seen_chat_echo_outliers.add(key)

    check_outliers = (
        require_run_provenance
        if enforce_outlier_guards is None
        else bool(enforce_outlier_guards)
    )

    if check_outliers and sub_ms_handshake_entries:
        sample_items = ", ".join(
            f"{k!r} ({val:.3f}ms)" for k, val in sub_ms_handshake_entries[:5]
        )
        suffix = (
            f", ... (+{len(sub_ms_handshake_entries) - 5} more)"
            if len(sub_ms_handshake_entries) > 5
            else ""
        )
        raise ValueError(
            f"Latency baseline file {source!r} contains {len(sub_ms_handshake_entries)} "
            f"sub-millisecond (< {MIN_HANDSHAKE_BASELINE_ELAPSED_MS:.1f} ms) handshake "
            f"baseline(s) ({sample_items}{suffix}); post-connect polling artifacts cannot "
            "pass baseline provenance outlier guards"
        )

    if check_outliers and login_retry_outlier_entries:
        sample_items = ", ".join(
            f"{k!r} ({val:.1f}ms)" for k, val in login_retry_outlier_entries[:5]
        )
        suffix = (
            f", ... (+{len(login_retry_outlier_entries) - 5} more)"
            if len(login_retry_outlier_entries) > 5
            else ""
        )
        raise ValueError(
            f"Latency baseline file {source!r} contains {len(login_retry_outlier_entries)} "
            f"login retry outlier(s) (>= {MAX_PROVENANCE_LOGIN_ELAPSED_MS:.1f} ms) "
            f"({sample_items}{suffix}); retry-inflated login timings cannot pass "
            "baseline provenance outlier guards"
        )

    if check_outliers and teleport_outlier_entries:
        sample_items = ", ".join(
            f"{k!r} ({val:.1f}ms, {reason})" for k, val, reason in teleport_outlier_entries[:5]
        )
        suffix = (
            f", ... (+{len(teleport_outlier_entries) - 5} more)"
            if len(teleport_outlier_entries) > 5
            else ""
        )
        raise ValueError(
            f"Latency baseline file {source!r} contains {len(teleport_outlier_entries)} "
            f"teleport stall outlier(s) ({sample_items}{suffix}); stall-inflated teleport "
            "timings cannot pass baseline provenance outlier guards"
        )

    if check_outliers and chat_echo_outlier_entries:
        sample_items = ", ".join(
            f"{k!r} ({val:.1f}ms, {reason})" for k, val, reason in chat_echo_outlier_entries[:5]
        )
        suffix = (
            f", ... (+{len(chat_echo_outlier_entries) - 5} more)"
            if len(chat_echo_outlier_entries) > 5
            else ""
        )
        raise ValueError(
            f"Latency baseline file {source!r} contains {len(chat_echo_outlier_entries)} "
            f"chat_echo stall outlier(s) ({sample_items}{suffix}); stall-inflated chat_echo "
            "timings cannot pass baseline provenance outlier guards"
        )

    if (
        has_pending_calibration
        and expected_instrumentation_sha256 is not None
        and isinstance(commit_info, dict)
        and isinstance(commit_info.get("instrumentationSha256"), str)
        and commit_info["instrumentationSha256"].strip() == expected_instrumentation_sha256
        and not sub_ms_handshake_entries
        and not login_retry_outlier_entries
        and not teleport_outlier_entries
        and not chat_echo_outlier_entries
    ):
        raise ValueError(
            f"Latency baseline file {source!r} already matches instrumentationSha256 "
            f"({expected_instrumentation_sha256}) with calibrated handshakes, but still "
            "carries a stale 'pendingCalibration' block; remove pendingCalibration."
        )

    if "telemetry" in data:
        telemetry = data.get("telemetry")
        if not isinstance(telemetry, dict):
            raise ValueError(f"Latency baseline file {source!r} 'telemetry' must be a JSON object")
        for label, t_entry in telemetry.items():
            if not isinstance(label, str) or not label.strip():
                raise ValueError(
                    f"Latency baseline file {source!r} contains an invalid telemetry key {label!r}"
                )
            if not isinstance(t_entry, dict):
                raise ValueError(
                    f"Latency baseline telemetry entry {label!r} in {source!r} must be a JSON object"
                )
            if "lastPingRttMs" in t_entry:
                _require_finite_number(
                    t_entry["lastPingRttMs"],
                    f"Latency baseline telemetry {label!r} lastPingRttMs",
                    non_negative=True,
                )
            if "pingRttMinDeltaMs" in t_entry:
                _require_finite_number(
                    t_entry["pingRttMinDeltaMs"],
                    f"Latency baseline telemetry {label!r} pingRttMinDeltaMs",
                    non_negative=True,
                )
            t_ping_soft = default_ping_soft
            if "pingRttSoftThresholdPct" in t_entry:
                t_ping_soft = _require_finite_number(
                    t_entry["pingRttSoftThresholdPct"],
                    f"Latency baseline telemetry {label!r} pingRttSoftThresholdPct",
                    non_negative=True,
                )
            t_ping_hard = default_ping_hard
            if "pingRttHardThresholdPct" in t_entry:
                t_ping_hard = _require_finite_number(
                    t_entry["pingRttHardThresholdPct"],
                    f"Latency baseline telemetry {label!r} pingRttHardThresholdPct",
                    non_negative=True,
                )
            if t_ping_soft > t_ping_hard:
                raise ValueError(
                    f"Latency baseline telemetry {label!r} pingRttSoftThresholdPct ({t_ping_soft}) "
                    f"must be <= pingRttHardThresholdPct ({t_ping_hard})"
                )
            if "packetLossRatio" in t_entry:
                ratio = _require_finite_number(
                    t_entry["packetLossRatio"],
                    f"Latency baseline telemetry {label!r} packetLossRatio",
                    non_negative=True,
                )
                if ratio > 1.0:
                    raise ValueError(
                        f"Latency baseline telemetry {label!r} packetLossRatio must be <= 1.0 (got {ratio})"
                    )
            t_loss_warn = default_loss_warn
            if "packetLossWarnDelta" in t_entry:
                t_loss_warn = _require_finite_number(
                    t_entry["packetLossWarnDelta"],
                    f"Latency baseline telemetry {label!r} packetLossWarnDelta",
                    non_negative=True,
                )
            t_loss_fail = default_loss_fail
            if "packetLossFailDelta" in t_entry:
                t_loss_fail = _require_finite_number(
                    t_entry["packetLossFailDelta"],
                    f"Latency baseline telemetry {label!r} packetLossFailDelta",
                    non_negative=True,
                )
            if t_loss_warn > t_loss_fail:
                raise ValueError(
                    f"Latency baseline telemetry {label!r} packetLossWarnDelta ({t_loss_warn}) "
                    f"must be <= packetLossFailDelta ({t_loss_fail})"
                )
            if "assetCompletionRatio" in t_entry:
                ratio = _require_finite_number(
                    t_entry["assetCompletionRatio"],
                    f"Latency baseline telemetry {label!r} assetCompletionRatio",
                    non_negative=True,
                )
                if ratio > 1.0:
                    raise ValueError(
                        f"Latency baseline telemetry {label!r} assetCompletionRatio must be <= 1.0 (got {ratio})"
                    )
            t_asset_warn = default_asset_warn
            if "assetCompletionWarnDelta" in t_entry:
                t_asset_warn = _require_finite_number(
                    t_entry["assetCompletionWarnDelta"],
                    f"Latency baseline telemetry {label!r} assetCompletionWarnDelta",
                    non_negative=True,
                )
            t_asset_fail = default_asset_fail
            if "assetCompletionFailDelta" in t_entry:
                t_asset_fail = _require_finite_number(
                    t_entry["assetCompletionFailDelta"],
                    f"Latency baseline telemetry {label!r} assetCompletionFailDelta",
                    non_negative=True,
                )
            if t_asset_warn > t_asset_fail:
                raise ValueError(
                    f"Latency baseline telemetry {label!r} assetCompletionWarnDelta ({t_asset_warn}) "
                    f"must be <= assetCompletionFailDelta ({t_asset_fail})"
                )

    return data


def parse_latency_refresh_workflow_defaults(workflow_path):
    """Extract workflow_dispatch input defaults, env fallbacks, and permissions from a latency refresh workflow."""
    if not os.path.isfile(workflow_path):
        raise FileNotFoundError(f"Refresh workflow file not found: {workflow_path}")
    with open(workflow_path, encoding="utf-8") as fh:
        lines = fh.readlines()

    input_defaults = {}
    env_fallbacks = {}
    permissions = {}

    in_workflow_dispatch = False
    in_inputs = False
    current_input = None
    in_permissions = False
    in_jobs = False
    in_refresh_job = False

    for raw_line in lines:
        line = raw_line.rstrip("\r\n")
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(line) - len(line.lstrip(" "))

        if indent == 0:
            in_workflow_dispatch = False
            in_inputs = False
            current_input = None
            in_permissions = stripped == "permissions:"
            in_jobs = stripped == "jobs:"
            in_refresh_job = False
            continue

        if in_permissions:
            if indent == 2:
                match = _WORKFLOW_PERMISSION_ENTRY_RE.match(line)
                if match:
                    permissions[match.group(1)] = match.group(2)
            continue

        if not in_jobs:
            if indent == 2:
                in_workflow_dispatch = stripped == "workflow_dispatch:"
                in_inputs = False
                current_input = None
            elif in_workflow_dispatch and indent == 4:
                in_inputs = stripped == "inputs:"
                current_input = None
            elif in_inputs and indent == 6 and stripped.endswith(":"):
                current_input = stripped[:-1].strip()
            elif in_inputs and current_input and indent == 8:
                match = _WORKFLOW_INPUT_DEFAULT_RE.match(line)
                if match:
                    input_defaults[current_input] = match.group(1)
        else:
            if indent == 2 and stripped.endswith(":"):
                job_name = stripped[:-1].strip()
                in_refresh_job = job_name in (
                    "refresh-opensim-live-latency-baseline",
                    "refresh-opensim-baseline",
                    "refresh-latency-baseline",
                    "refresh-baseline",
                )
            elif in_refresh_job:
                match = _WORKFLOW_ENV_FALLBACK_RE.match(line)
                if match:
                    env_name, _input_name, fallback_val = match.groups()
                    env_fallbacks[env_name] = fallback_val

    return input_defaults, env_fallbacks, permissions


def validate_latency_baseline_workflow_alignment(
    baseline_doc,
    workflow_path,
    *,
    baseline_source="<latency-baseline>",
):
    """Verify latency baseline defaults align with the read-only refresh workflow."""
    defaults = baseline_doc.get("defaults")
    if not isinstance(defaults, dict):
        raise ValueError(f"Latency baseline file {baseline_source!r} must contain a 'defaults' JSON object")

    input_defaults, env_fallbacks, permissions = parse_latency_refresh_workflow_defaults(workflow_path)
    mismatches = []

    if permissions.get("contents") != "read" or any(v == "write" for v in permissions.values()):
        mismatches.append(
            f"{workflow_path} must declare read-only permissions (contents: read), got {permissions!r}"
        )

    required_mappings = (
        ("softThresholdPct", "soft_threshold_pct", "SOFT_THRESHOLD_PCT", float),
        ("hardThresholdPct", "hard_threshold_pct", "HARD_THRESHOLD_PCT", float),
        ("minDeltaMs", "min_delta_ms", "MIN_DELTA_MS", float),
    )
    optional_mappings = (
        ("minDeltaRelCap", "min_delta_rel_cap", "MIN_DELTA_REL_CAP", float),
        ("minAbsNoiseFloorMs", "min_abs_noise_floor_ms", "MIN_ABS_NOISE_FLOOR_MS", float),
    )
    expected_mappings = list(required_mappings)
    for mapping in optional_mappings:
        baseline_key, input_key, env_key, _ = mapping
        if baseline_key in defaults or input_key in input_defaults or env_key in env_fallbacks:
            expected_mappings.append(mapping)

    for baseline_key, input_key, env_key, caster in expected_mappings:
        if baseline_key not in defaults:
            mismatches.append(f"{baseline_source} defaults.{baseline_key} is missing")
            continue
        baseline_val = caster(defaults[baseline_key])

        raw_input_val = input_defaults.get(input_key)
        if raw_input_val is None:
            mismatches.append(f"{workflow_path} workflow_dispatch.inputs.{input_key}.default is missing")
        else:
            try:
                parsed_input_val = caster(raw_input_val)
            except ValueError:
                mismatches.append(
                    f"{workflow_path} workflow_dispatch.inputs.{input_key}.default={raw_input_val!r} "
                    f"is not a valid {caster.__name__}"
                )
            else:
                if parsed_input_val != baseline_val:
                    mismatches.append(
                        f"defaults.{baseline_key}={baseline_val} != "
                        f"workflow_dispatch.inputs.{input_key}.default={parsed_input_val}"
                    )

        raw_env_val = env_fallbacks.get(env_key)
        if raw_env_val is None:
            mismatches.append(f"{workflow_path} refresh job env.{env_key} fallback is missing")
        else:
            try:
                parsed_env_val = caster(raw_env_val)
            except ValueError:
                mismatches.append(
                    f"{workflow_path} refresh job env.{env_key} fallback={raw_env_val!r} "
                    f"is not a valid {caster.__name__}"
                )
            else:
                if parsed_env_val != baseline_val:
                    mismatches.append(
                        f"defaults.{baseline_key}={baseline_val} != "
                        f"refresh job env.{env_key} fallback={parsed_env_val}"
                    )

    if mismatches:
        raise ValueError(
            f"Latency baseline defaults in {baseline_source!r} drifted from {workflow_path!r}: "
            + "; ".join(mismatches)
        )


def load_latency_baseline(
    baseline_path,
    *,
    require_run_provenance=False,
    expected_instrumentation_sha256=None,
    allow_pending_calibration=False,
    enforce_outlier_guards=None,
    max_pending_calibration_age_days=DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
    now_utc=None,
):
    if not baseline_path:
        return None
    if not os.path.isfile(baseline_path):
        raise FileNotFoundError(f"Latency baseline file not found: {baseline_path}")
    data = load_json_strict(baseline_path)
    return validate_latency_baseline_document(
        data,
        source=baseline_path,
        require_run_provenance=require_run_provenance,
        expected_instrumentation_sha256=expected_instrumentation_sha256,
        allow_pending_calibration=allow_pending_calibration,
        enforce_outlier_guards=enforce_outlier_guards,
        max_pending_calibration_age_days=max_pending_calibration_age_days,
        now_utc=now_utc,
    )


def _compare_ms_metric(
    key,
    label,
    operation,
    current_ms,
    base_ms,
    *,
    soft_pct,
    hard_pct,
    min_delta_ms,
    min_delta_rel_cap,
    min_abs_floor=MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
    allow_uncapped,
    zero_baseline_max_floor=MAX_ZERO_ELAPSED_LATENCY_MIN_DELTA_MS,
):
    effective_min_delta = resolve_latency_noise_floor(
        base_ms,
        metric_override=min_delta_ms,
        default_min_delta=min_delta_ms,
        min_delta_rel_cap=min_delta_rel_cap,
        min_abs_floor=min_abs_floor,
        allow_uncapped=allow_uncapped,
        zero_baseline_max_floor=zero_baseline_max_floor,
    )
    delta_ms = float(current_ms) - float(base_ms)
    if base_ms > 0:
        delta_pct = (delta_ms / float(base_ms)) * 100.0
    elif zero_baseline_max_floor is None and effective_min_delta > 0.0:
        delta_pct = 0.0 if delta_ms <= 0 else (delta_ms / effective_min_delta) * 100.0
    else:
        delta_pct = 0.0 if delta_ms <= 0 else float("inf")

    status = "PASS"
    if delta_ms >= effective_min_delta and delta_pct >= hard_pct:
        status = "FAIL"
    elif delta_ms >= effective_min_delta and delta_pct >= soft_pct:
        status = "WARN"

    return {
        "key": key,
        "label": label,
        "operation": operation,
        "unit": "ms",
        "currentMs": float(current_ms),
        "baselineMs": float(base_ms),
        "deltaMs": delta_ms,
        "deltaPct": delta_pct,
        "softThresholdPct": soft_pct,
        "hardThresholdPct": hard_pct,
        "minDeltaMs": effective_min_delta,
        "rawMinDeltaMs": float(min_delta_ms),
        "minDeltaRelCap": float(min_delta_rel_cap),
        "allowUncappedNoiseFloor": bool(allow_uncapped),
        "status": status,
    }


def validate_latency_sample_set(paths, expected_samples, existing_baseline):
    """Require independent, complete sample directories before promotion candidate generation."""
    if not 3 <= expected_samples <= 10 or len(paths) != 1:
        raise ValueError("Latency refresh requires one sample root and 3–10 independent samples")
    root = paths[0]
    expected = {f"sample-{idx}" for idx in range(1, expected_samples + 1)}
    actual = set(os.listdir(root))
    if actual != expected:
        raise ValueError("Latency refresh sample directories are incomplete or unexpected")
    combined = []
    expected_shape = None
    for name in sorted(expected):
        folder = os.path.join(root, name)
        files = discover_latency_files(folder)
        reports = parse_latency_reports(folder)
        if not reports or len(files) != len(reports):
            raise ValueError(f"{name}: missing or invalid latency reports")
        labels = set()
        for report in reports:
            label = (report["suite"], report["testName"])
            if label in labels or report["status"].upper() not in ("OK", "PASS"):
                raise ValueError(f"{name}: duplicate or unsuccessful report {label}")
            labels.add(label)
            ops = set()
            for op in report["operations"]:
                if not isinstance(op, dict) or not op.get("name") or op["name"] in ops:
                    raise ValueError(f"{name}: invalid or duplicate operation for {label}")
                ops.add(op["name"])
                status = str(op.get("status") or "OK").upper()
                if status not in ("OK", "PASS", "UNSUPPORTED"):
                    raise ValueError(f"{name}: missing latency telemetry {label}::{op['name']} ({status})")
                elapsed = op.get("elapsedMs")
                if status != "UNSUPPORTED" and (
                    not isinstance(elapsed, (int, float)) or isinstance(elapsed, bool)
                    or not math.isfinite(float(elapsed)) or elapsed < 0
                ):
                    raise ValueError(f"{name}: invalid elapsed latency for {label}::{op['name']}")
        if existing_baseline and any(
            row["status"] == "MISSING"
            for row in compare_latency_against_baseline(reports, existing_baseline)
        ):
            raise ValueError(f"{name}: missing existing baseline telemetry")
        doc = build_latency_baseline_document(reports, existing_baseline=existing_baseline)
        shape = (
            labels,
            {(key, field) for key, entry in doc["metrics"].items() for field in entry},
            {(key, field) for key, entry in doc.get("telemetry", {}).items() for field in entry},
        )
        if expected_shape is not None and shape != expected_shape:
            raise ValueError(f"{name}: latency metric coverage differs across samples")
        expected_shape = shape
        combined.extend(reports)
    return combined


def build_latency_baseline_document(
    latency_reports,
    *,
    existing_baseline=None,
    soft_threshold_pct=None,
    hard_threshold_pct=None,
    min_delta_ms=None,
    min_delta_rel_cap=None,
    min_abs_noise_floor_ms=None,
    commit_sha=None,
    commit_branch=None,
    provenance_workflow=None,
    provenance_run_id=None,
    instrumentation_sha256=None,
    repo_root=None,
    opensim_version="0.9.3.0",
    generated_at_utc=None,
):
    """Build a schema-validated candidate live-latency baseline document from latency reports."""
    existing_defaults = (
        existing_baseline.get("defaults")
        if isinstance(existing_baseline, dict) and isinstance(existing_baseline.get("defaults"), dict)
        else {}
    )
    resolved_soft = float(
        soft_threshold_pct
        if soft_threshold_pct is not None
        else existing_defaults.get("softThresholdPct", DEFAULT_LATENCY_SOFT_THRESHOLD_PCT)
    )
    resolved_hard = float(
        hard_threshold_pct
        if hard_threshold_pct is not None
        else existing_defaults.get("hardThresholdPct", DEFAULT_LATENCY_HARD_THRESHOLD_PCT)
    )
    resolved_min_delta = float(
        min_delta_ms
        if min_delta_ms is not None
        else existing_defaults.get("minDeltaMs", DEFAULT_LATENCY_MIN_DELTA_MS)
    )
    resolved_min_rel_cap = float(
        min_delta_rel_cap
        if min_delta_rel_cap is not None
        else existing_defaults.get("minDeltaRelCap", DEFAULT_LATENCY_MIN_DELTA_REL_CAP)
    )
    resolved_min_abs_floor = (
        float(min_abs_noise_floor_ms)
        if min_abs_noise_floor_ms is not None
        else (
            float(existing_defaults["minAbsNoiseFloorMs"])
            if "minAbsNoiseFloorMs" in existing_defaults
            else None
        )
    )
    resolved_p50_soft = float(existing_defaults.get("p50SoftThresholdPct", resolved_soft))
    resolved_p50_hard = float(existing_defaults.get("p50HardThresholdPct", resolved_hard))
    resolved_p95_soft = float(existing_defaults.get("p95SoftThresholdPct", resolved_soft))
    resolved_p95_hard = float(existing_defaults.get("p95HardThresholdPct", resolved_hard))
    resolved_ping_soft = float(existing_defaults.get("pingRttSoftThresholdPct", resolved_soft))
    resolved_ping_hard = float(existing_defaults.get("pingRttHardThresholdPct", resolved_hard))
    resolved_ping_min_delta = float(
        existing_defaults.get("pingRttMinDeltaMs", DEFAULT_PING_RTT_MIN_DELTA_MS)
    )
    resolved_loss_warn = float(
        existing_defaults.get("packetLossWarnDelta", DEFAULT_PACKET_LOSS_WARN_DELTA)
    )
    resolved_loss_fail = float(
        existing_defaults.get("packetLossFailDelta", DEFAULT_PACKET_LOSS_FAIL_DELTA)
    )
    resolved_asset_warn = float(
        existing_defaults.get("assetCompletionWarnDelta", DEFAULT_ASSET_COMPLETION_WARN_DELTA)
    )
    resolved_asset_fail = float(
        existing_defaults.get("assetCompletionFailDelta", DEFAULT_ASSET_COMPLETION_FAIL_DELTA)
    )

    samples_by_key = {}
    p50_by_key = {}
    p95_by_key = {}
    ping_rtt_by_label = {}
    packet_loss_by_label = {}
    asset_completion_by_label = {}

    for report in latency_reports or []:
        suite = report.get("suite") or ""
        test_name = report.get("testName") or ""
        label = f"{suite}.{test_name}" if suite else test_name
        for op in report.get("operations") or []:
            if not isinstance(op, dict):
                continue
            op_name = op.get("name")
            if not op_name:
                continue
            op_status = str(op.get("status") or "").strip().upper()
            if op_status and op_status not in ("OK", "PASS"):
                continue
            elapsed = op.get("elapsedMs")
            if not isinstance(elapsed, (int, float)) or isinstance(elapsed, bool) or not math.isfinite(float(elapsed)):
                continue
            if float(elapsed) < 0.0:
                continue
            key = f"{label}::{op_name}"
            samples_by_key.setdefault(key, []).append(float(elapsed))

            p50_val = op.get("p50Ms")
            if (
                isinstance(p50_val, (int, float))
                and not isinstance(p50_val, bool)
                and math.isfinite(float(p50_val))
                and float(p50_val) >= 0.0
            ):
                p50_by_key.setdefault(key, []).append(float(p50_val))

            p95_val = op.get("p95Ms")
            if (
                isinstance(p95_val, (int, float))
                and not isinstance(p95_val, bool)
                and math.isfinite(float(p95_val))
                and float(p95_val) >= 0.0
            ):
                p95_by_key.setdefault(key, []).append(float(p95_val))

        if label:
            ping_val = report.get("lastPingRttMs")
            if (
                isinstance(ping_val, (int, float))
                and not isinstance(ping_val, bool)
                and math.isfinite(float(ping_val))
                and float(ping_val) >= 0.0
            ):
                ping_rtt_by_label.setdefault(label, []).append(float(ping_val))

            loss_val = report.get("packetLossRatio")
            if (
                isinstance(loss_val, (int, float))
                and not isinstance(loss_val, bool)
                and math.isfinite(float(loss_val))
                and 0.0 <= float(loss_val) <= 1.0
            ):
                packet_loss_by_label.setdefault(label, []).append(float(loss_val))

            assets_obj = report.get("assets")
            if isinstance(assets_obj, dict):
                requested = assets_obj.get("requested")
                comp_ratio = assets_obj.get("completionRatio")
                if (
                    isinstance(requested, (int, float))
                    and not isinstance(requested, bool)
                    and float(requested) > 0.0
                    and isinstance(comp_ratio, (int, float))
                    and not isinstance(comp_ratio, bool)
                    and math.isfinite(float(comp_ratio))
                    and 0.0 <= float(comp_ratio) <= 1.0
                ):
                    asset_completion_by_label.setdefault(label, []).append(float(comp_ratio))

    if not samples_by_key:
        raise ValueError("Cannot build latency baseline document: no supported latency operations found")

    metrics = {}
    for key in sorted(samples_by_key.keys()):
        entry = {"elapsedMs": _round_ms_metric(statistics.median(samples_by_key[key]))}
        if p50_by_key.get(key):
            entry["p50Ms"] = _round_ms_metric(statistics.median(p50_by_key[key]))
        if p95_by_key.get(key):
            entry["p95Ms"] = _round_ms_metric(statistics.median(p95_by_key[key]))
        metrics[key] = entry

    existing_telemetry = (
        existing_baseline.get("telemetry")
        if isinstance(existing_baseline, dict) and isinstance(existing_baseline.get("telemetry"), dict)
        else {}
    )
    telemetry = {}
    telemetry_labels = sorted(
        set(ping_rtt_by_label.keys())
        | set(packet_loss_by_label.keys())
        | set(asset_completion_by_label.keys())
    )
    for label in telemetry_labels:
        t_entry = {}
        if ping_rtt_by_label.get(label):
            t_entry["lastPingRttMs"] = _round_ms_metric(statistics.median(ping_rtt_by_label[label]))
        elif packet_loss_by_label.get(label):
            existing_t_entry = existing_telemetry.get(label)
            existing_ping = (
                existing_t_entry.get("lastPingRttMs")
                if isinstance(existing_t_entry, dict)
                else None
            )
            if (
                isinstance(existing_ping, (int, float))
                and not isinstance(existing_ping, bool)
                and math.isfinite(float(existing_ping))
                and float(existing_ping) >= 0.0
            ):
                t_entry["lastPingRttMs"] = _round_ms_metric(float(existing_ping))
            else:
                t_entry["lastPingRttMs"] = 0.0
        if packet_loss_by_label.get(label):
            t_entry["packetLossRatio"] = round(float(statistics.median(packet_loss_by_label[label])), 6)
        if asset_completion_by_label.get(label):
            t_entry["assetCompletionRatio"] = round(
                float(statistics.median(asset_completion_by_label[label])), 6
            )
        if t_entry:
            telemetry[label] = t_entry

    doc = {
        "schemaVersion": LATENCY_BASELINE_SCHEMA_VERSION,
        "generatedAtUtc": generated_at_utc or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }

    sha_candidate = (commit_sha if commit_sha is not None else os.environ.get("GITHUB_SHA", "")).strip()
    branch_candidate = (commit_branch if commit_branch is not None else os.environ.get("GITHUB_REF_NAME", "")).strip()
    workflow_candidate = (
        provenance_workflow
        if provenance_workflow is not None
        else os.environ.get("GITHUB_WORKFLOW", "")
    ).strip()
    run_id_candidate = (
        provenance_run_id
        if provenance_run_id is not None
        else os.environ.get("GITHUB_RUN_ID", "")
    ).strip()
    commit_obj = {}
    if sha_candidate and is_valid_commit_sha(sha_candidate):
        commit_obj["sha"] = sha_candidate
        commit_obj["branch"] = branch_candidate or "main"
    if workflow_candidate:
        commit_obj["workflow"] = workflow_candidate
    if run_id_candidate:
        commit_obj["runId"] = run_id_candidate
    instrumentation_candidate = (instrumentation_sha256 or "").strip()
    if not instrumentation_candidate and (commit_obj or repo_root is not None):
        try:
            instrumentation_candidate = compute_live_instrumentation_digest(repo_root)
        except (FileNotFoundError, ValueError):
            if repo_root is not None:
                raise
            instrumentation_candidate = ""
    if instrumentation_candidate:
        commit_obj["instrumentationSha256"] = instrumentation_candidate
    if commit_obj:
        doc["commit"] = commit_obj

    doc["environment"] = {
        "os": "Linux",
        "opensimVersion": opensim_version,
    }
    defaults_doc = {
        "softThresholdPct": resolved_soft,
        "hardThresholdPct": resolved_hard,
        "minDeltaMs": resolved_min_delta,
        "minDeltaRelCap": resolved_min_rel_cap,
    }
    if resolved_min_abs_floor is not None:
        defaults_doc["minAbsNoiseFloorMs"] = resolved_min_abs_floor
    defaults_doc.update({
        "p50SoftThresholdPct": resolved_p50_soft,
        "p50HardThresholdPct": resolved_p50_hard,
        "p95SoftThresholdPct": resolved_p95_soft,
        "p95HardThresholdPct": resolved_p95_hard,
        "pingRttSoftThresholdPct": resolved_ping_soft,
        "pingRttHardThresholdPct": resolved_ping_hard,
        "pingRttMinDeltaMs": resolved_ping_min_delta,
        "packetLossWarnDelta": resolved_loss_warn,
        "packetLossFailDelta": resolved_loss_fail,
        "assetCompletionWarnDelta": resolved_asset_warn,
        "assetCompletionFailDelta": resolved_asset_fail,
    })
    doc["defaults"] = defaults_doc
    doc["metrics"] = metrics
    if telemetry:
        doc["telemetry"] = telemetry
    return validate_latency_baseline_document(doc, source="<candidate-latency-baseline>")

def _normalize_test_name_filters(test_names):
    """Normalize optional --test-name filter values into a set of non-empty stripped strings."""
    if not test_names:
        return None
    if isinstance(test_names, str):
        raw_items = [test_names]
    else:
        raw_items = list(test_names)
    normalized = set()
    for item in raw_items:
        if item is None:
            continue
        text = str(item).strip()
        if text:
            normalized.add(text)
    return normalized or None


def _latency_label_matches_filter(suite, test_name, filter_set):
    if not filter_set:
        return True
    label = f"{suite}.{test_name}" if suite else test_name
    return test_name in filter_set or label in filter_set


def _baseline_key_matches_filter(key, filter_set):
    if not filter_set:
        return True
    label = key.split("::", 1)[0] if "::" in key else key
    if label in filter_set:
        return True
    if "." in label:
        _, test_part = label.split(".", 1)
        if test_part in filter_set:
            return True
    return False


def filter_latency_reports(latency_reports, test_names=None):
    """Return latency reports matching the optional test-name / suite.testName filter set."""
    filter_set = _normalize_test_name_filters(test_names)
    if not filter_set:
        return list(latency_reports or [])
    matched = []
    for report in latency_reports or []:
        if not isinstance(report, dict):
            continue
        suite = str(report.get("suite") or "")
        test_name = str(report.get("testName") or "")
        if _latency_label_matches_filter(suite, test_name, filter_set):
            matched.append(report)
    return matched


def validate_min_latency_samples(latency_reports, min_samples, *, test_names=None):
    """Verify at least min_samples reports exist per matched (suite, testName) and requested filter."""
    if min_samples is None or min_samples <= 0:
        return []
    filter_set = _normalize_test_name_filters(test_names)
    filtered = filter_latency_reports(latency_reports, test_names=filter_set)
    counts = {}
    for report in filtered:
        if not isinstance(report, dict):
            continue
        suite = str(report.get("suite") or "")
        test_name = str(report.get("testName") or "")
        label = f"{suite}.{test_name}" if suite else test_name
        counts[label] = counts.get(label, 0) + 1

    violations = []
    if not counts:
        scope_desc = (
            f" for test filter {', '.join(sorted(filter_set))}"
            if filter_set
            else ""
        )
        violations.append(
            f"Expected at least {min_samples} live-latency sample(s){scope_desc}, but found 0."
        )
        return violations

    for label in sorted(counts.keys()):
        if counts[label] < min_samples:
            violations.append(
                f"Live-latency sample count for {label} is {counts[label]}, "
                f"below required minimum of {min_samples}."
            )

    if filter_set:
        for requested in sorted(filter_set):
            matched_any = any(
                label == requested or (label.split(".", 1)[1] if "." in label else label) == requested
                for label in counts
            )
            if not matched_any:
                violations.append(
                    f"Expected at least {min_samples} live-latency sample(s) for {requested}, but found 0."
                )
    return violations


def aggregate_latency_reports(latency_reports):
    """Aggregate multiple sample reports for the same (suite, testName) by median."""
    grouped = {}
    order = []
    for report in latency_reports or []:
        if not isinstance(report, dict):
            continue
        key = (str(report.get("suite") or ""), str(report.get("testName") or ""))
        if key not in grouped:
            grouped[key] = []
            order.append(key)
        grouped[key].append(report)

    aggregated = []
    for key in order:
        group = grouped[key]
        if len(group) == 1:
            aggregated.append(group[0])
            continue

        suite, test_name = key
        status = "PASS"
        for item in group:
            item_status = str(item.get("status") or "PASS").strip()
            if item_status.upper() not in ("OK", "PASS"):
                status = item_status
                break

        enforcement_mode = str(group[0].get("enforcementMode") or "warn")

        total_vals = [
            float(item["totalElapsedMs"])
            for item in group
            if isinstance(item.get("totalElapsedMs"), (int, float))
            and not isinstance(item.get("totalElapsedMs"), bool)
            and math.isfinite(float(item["totalElapsedMs"]))
            and float(item["totalElapsedMs"]) >= 0.0
        ]
        ping_vals = [
            float(item["lastPingRttMs"])
            for item in group
            if isinstance(item.get("lastPingRttMs"), (int, float))
            and not isinstance(item.get("lastPingRttMs"), bool)
            and math.isfinite(float(item["lastPingRttMs"]))
            and float(item["lastPingRttMs"]) >= 0.0
        ]
        loss_vals = [
            float(item["packetLossRatio"])
            for item in group
            if isinstance(item.get("packetLossRatio"), (int, float))
            and not isinstance(item.get("packetLossRatio"), bool)
            and math.isfinite(float(item["packetLossRatio"]))
            and 0.0 <= float(item["packetLossRatio"]) <= 1.0
        ]

        asset_req_vals = []
        asset_dec_vals = []
        asset_ratio_vals = []
        for item in group:
            assets_obj = item.get("assets")
            if not isinstance(assets_obj, dict):
                continue
            req = assets_obj.get("requested")
            dec = assets_obj.get("decoded")
            ratio = assets_obj.get("completionRatio")
            if (
                isinstance(req, (int, float))
                and not isinstance(req, bool)
                and math.isfinite(float(req))
                and float(req) >= 0.0
            ):
                asset_req_vals.append(float(req))
            if (
                isinstance(dec, (int, float))
                and not isinstance(dec, bool)
                and math.isfinite(float(dec))
                and float(dec) >= 0.0
            ):
                asset_dec_vals.append(float(dec))
            if (
                isinstance(ratio, (int, float))
                and not isinstance(ratio, bool)
                and math.isfinite(float(ratio))
                and 0.0 <= float(ratio) <= 1.0
                and (
                    req is None
                    or (
                        isinstance(req, (int, float))
                        and not isinstance(req, bool)
                        and float(req) > 0.0
                    )
                )
            ):
                asset_ratio_vals.append(float(ratio))

        agg_assets = None
        if asset_req_vals or asset_dec_vals or asset_ratio_vals:
            agg_assets = {}
            if asset_req_vals:
                agg_assets["requested"] = int(round(statistics.median(asset_req_vals)))
            if asset_dec_vals:
                agg_assets["decoded"] = int(round(statistics.median(asset_dec_vals)))
            if asset_ratio_vals:
                agg_assets["completionRatio"] = round(float(statistics.median(asset_ratio_vals)), 6)

        ops_by_name = {}
        op_order = []
        for item in group:
            for op in item.get("operations") or []:
                if not isinstance(op, dict):
                    continue
                op_name = op.get("name")
                if not op_name:
                    continue
                if op_name not in ops_by_name:
                    ops_by_name[op_name] = []
                    op_order.append(op_name)
                ops_by_name[op_name].append(op)

        agg_ops = []
        for op_name in op_order:
            op_samples = ops_by_name[op_name]
            missing_status_op = None
            for op in op_samples:
                st = str(op.get("status") or "").strip().upper()
                if st and st not in ("OK", "PASS", "UNSUPPORTED"):
                    missing_status_op = op
                    break
            if missing_status_op is not None:
                agg_op = {
                    "name": op_name,
                    "status": str(missing_status_op.get("status")).strip(),
                }
                if isinstance(missing_status_op.get("note"), str) and missing_status_op["note"].strip():
                    agg_op["note"] = missing_status_op["note"]
                agg_ops.append(agg_op)
                continue

            if all(str(op.get("status") or "").strip().upper() == "UNSUPPORTED" for op in op_samples):
                agg_op = {"name": op_name, "status": "UNSUPPORTED"}
                first_note = next(
                    (op.get("note") for op in op_samples if isinstance(op.get("note"), str) and op["note"].strip()),
                    None,
                )
                if first_note:
                    agg_op["note"] = first_note
                agg_ops.append(agg_op)
                continue

            elapsed_vals = [
                float(op["elapsedMs"])
                for op in op_samples
                if str(op.get("status") or "OK").strip().upper() in ("OK", "PASS")
                and isinstance(op.get("elapsedMs"), (int, float))
                and not isinstance(op.get("elapsedMs"), bool)
                and math.isfinite(float(op["elapsedMs"]))
                and float(op["elapsedMs"]) >= 0.0
            ]
            if not elapsed_vals:
                continue
            agg_op = {
                "name": op_name,
                "status": "OK",
                "elapsedMs": _round_ms_metric(statistics.median(elapsed_vals)),
            }
            p50_vals = [
                float(op["p50Ms"])
                for op in op_samples
                if str(op.get("status") or "OK").strip().upper() in ("OK", "PASS")
                and isinstance(op.get("p50Ms"), (int, float))
                and not isinstance(op.get("p50Ms"), bool)
                and math.isfinite(float(op["p50Ms"]))
                and float(op["p50Ms"]) >= 0.0
            ]
            if p50_vals:
                agg_op["p50Ms"] = _round_ms_metric(statistics.median(p50_vals))
            p95_vals = [
                float(op["p95Ms"])
                for op in op_samples
                if str(op.get("status") or "OK").strip().upper() in ("OK", "PASS")
                and isinstance(op.get("p95Ms"), (int, float))
                and not isinstance(op.get("p95Ms"), bool)
                and math.isfinite(float(op["p95Ms"]))
                and float(op["p95Ms"]) >= 0.0
            ]
            if p95_vals:
                agg_op["p95Ms"] = _round_ms_metric(statistics.median(p95_vals))
            agg_ops.append(agg_op)

        all_violations = []
        for item in group:
            for v in item.get("budgetViolations") or []:
                if v not in all_violations:
                    all_violations.append(v)

        aggregated.append({
            "suite": suite,
            "testName": test_name,
            "status": status,
            "enforcementMode": enforcement_mode,
            "sampleCount": len(group),
            "totalElapsedMs": _round_ms_metric(statistics.median(total_vals)) if total_vals else None,
            "lastPingRttMs": _round_ms_metric(statistics.median(ping_vals)) if ping_vals else None,
            "packetLossRatio": round(float(statistics.median(loss_vals)), 6) if loss_vals else None,
            "operations": agg_ops,
            "assets": agg_assets,
            "budgetViolations": all_violations,
        })
    return aggregated


def compare_latency_against_baseline(latency_reports, baseline_doc, *, test_names=None):
    """Compare live-latency operation timings, percentiles, and telemetry against a committed baseline JSON."""
    if not isinstance(baseline_doc, dict):
        return []
    filter_set = _normalize_test_name_filters(test_names)
    scoped_reports = aggregate_latency_reports(
        filter_latency_reports(latency_reports, test_names=filter_set)
    )
    defaults = baseline_doc.get("defaults") if isinstance(baseline_doc.get("defaults"), dict) else {}
    default_soft = float(defaults.get("softThresholdPct", DEFAULT_LATENCY_SOFT_THRESHOLD_PCT))
    default_hard = float(defaults.get("hardThresholdPct", DEFAULT_LATENCY_HARD_THRESHOLD_PCT))
    default_min_delta = float(defaults.get("minDeltaMs", DEFAULT_LATENCY_MIN_DELTA_MS))
    default_rel_cap = float(defaults.get("minDeltaRelCap", DEFAULT_LATENCY_MIN_DELTA_REL_CAP))
    default_min_rel_cap = default_rel_cap
    default_min_abs_floor = float(
        defaults.get("minAbsNoiseFloorMs", MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS)
    )
    default_p50_soft = float(defaults.get("p50SoftThresholdPct", default_soft))
    default_p50_hard = float(defaults.get("p50HardThresholdPct", default_hard))
    default_p95_soft = float(defaults.get("p95SoftThresholdPct", default_soft))
    default_p95_hard = float(defaults.get("p95HardThresholdPct", default_hard))
    default_ping_soft = float(defaults.get("pingRttSoftThresholdPct", default_soft))
    default_ping_hard = float(defaults.get("pingRttHardThresholdPct", default_hard))
    default_ping_min_delta = float(defaults.get("pingRttMinDeltaMs", DEFAULT_PING_RTT_MIN_DELTA_MS))
    default_loss_warn = float(defaults.get("packetLossWarnDelta", DEFAULT_PACKET_LOSS_WARN_DELTA))
    default_loss_fail = float(defaults.get("packetLossFailDelta", DEFAULT_PACKET_LOSS_FAIL_DELTA))
    default_asset_warn = float(defaults.get("assetCompletionWarnDelta", DEFAULT_ASSET_COMPLETION_WARN_DELTA))
    default_asset_fail = float(defaults.get("assetCompletionFailDelta", DEFAULT_ASSET_COMPLETION_FAIL_DELTA))
    metrics_map = baseline_doc.get("metrics") if isinstance(baseline_doc.get("metrics"), dict) else {}
    telemetry_map = baseline_doc.get("telemetry") if isinstance(baseline_doc.get("telemetry"), dict) else {}

    rows = []
    seen_keys = set()
    for report in scoped_reports:
        suite = report.get("suite") or ""
        test_name = report.get("testName") or ""
        label = f"{suite}.{test_name}" if suite else test_name
        for op in report.get("operations") or []:
            if not isinstance(op, dict):
                continue
            op_name = op.get("name")
            if not op_name:
                continue
            key = f"{label}::{op_name}"
            op_status = str(op.get("status") or "").strip().upper()
            base_entry = metrics_map.get(key)
            base_ms = base_entry.get("elapsedMs") if isinstance(base_entry, dict) else None
            has_base = (
                isinstance(base_entry, dict)
                and isinstance(base_ms, (int, float))
                and not isinstance(base_ms, bool)
            )
            if op_status == "UNSUPPORTED":
                seen_keys.add(key)
                soft_pct = float(base_entry.get("softThresholdPct", default_soft)) if has_base else default_soft
                hard_pct = float(base_entry.get("hardThresholdPct", default_hard)) if has_base else default_hard
                effective_min_delta = (
                    resolve_latency_noise_floor(
                        base_ms,
                        metric_override=base_entry.get("minDeltaMs"),
                        default_min_delta=default_min_delta,
                        min_delta_rel_cap=float(base_entry.get("minDeltaRelCap", default_min_rel_cap)),
                        min_abs_floor=float(base_entry.get("minAbsNoiseFloorMs", default_min_abs_floor)),
                        allow_uncapped=bool(base_entry.get("allowUncappedNoiseFloor", False)),
                    )
                    if has_base
                    else default_min_delta
                )
                rows.append({
                    "key": key,
                    "label": label,
                    "operation": op_name,
                    "currentMs": None,
                    "baselineMs": float(base_ms) if has_base else None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "softThresholdPct": soft_pct,
                    "hardThresholdPct": hard_pct,
                    "minDeltaMs": effective_min_delta,
                    "status": "UNSUPPORTED",
                })
                continue

            if op_status and op_status not in ("OK", "PASS"):
                seen_keys.add(key)
                op_note = op.get("note") if isinstance(op.get("note"), str) and op.get("note").strip() else None
                soft_pct = float(base_entry.get("softThresholdPct", default_soft)) if has_base else default_soft
                hard_pct = float(base_entry.get("hardThresholdPct", default_hard)) if has_base else default_hard
                effective_min_delta = (
                    resolve_latency_noise_floor(
                        base_ms,
                        metric_override=base_entry.get("minDeltaMs"),
                        default_min_delta=default_min_delta,
                        min_delta_rel_cap=float(base_entry.get("minDeltaRelCap", default_min_rel_cap)),
                        min_abs_floor=float(base_entry.get("minAbsNoiseFloorMs", default_min_abs_floor)),
                        allow_uncapped=bool(base_entry.get("allowUncappedNoiseFloor", False)),
                    )
                    if has_base
                    else default_min_delta
                )
                row = {
                    "key": key,
                    "label": label,
                    "operation": op_name,
                    "unit": "ms",
                    "currentMs": None,
                    "baselineMs": float(base_ms) if has_base else None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "softThresholdPct": soft_pct,
                    "hardThresholdPct": hard_pct,
                    "minDeltaMs": effective_min_delta,
                    "status": "MISSING",
                    "operationStatus": op_status,
                }
                if op_note:
                    row["note"] = op_note
                rows.append(row)
                continue

            elapsed = op.get("elapsedMs")
            if not isinstance(elapsed, (int, float)) or isinstance(elapsed, bool):
                continue
            seen_keys.add(key)
            if not has_base:
                rows.append({
                    "key": key,
                    "label": label,
                    "operation": op_name,
                    "unit": "ms",
                    "currentMs": float(elapsed),
                    "baselineMs": None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "softThresholdPct": default_soft,
                    "hardThresholdPct": default_hard,
                    "minDeltaMs": default_min_delta,
                    "status": "NEW",
                })
                continue
            soft_pct = float(base_entry.get("softThresholdPct", default_soft))
            hard_pct = float(base_entry.get("hardThresholdPct", default_hard))
            min_delta = float(base_entry.get("minDeltaMs", default_min_delta))
            rel_cap = float(base_entry.get("minDeltaRelCap", default_rel_cap))
            min_abs_floor = float(base_entry.get("minAbsNoiseFloorMs", default_min_abs_floor))
            allow_uncapped = bool(base_entry.get("allowUncappedNoiseFloor", False))

            rows.append(
                _compare_ms_metric(
                    key,
                    label,
                    op_name,
                    elapsed,
                    base_ms,
                    soft_pct=soft_pct,
                    hard_pct=hard_pct,
                    min_delta_ms=min_delta,
                    min_delta_rel_cap=rel_cap,
                    min_abs_floor=min_abs_floor,
                    allow_uncapped=allow_uncapped,
                )
            )

            for pct_field, soft_field, hard_field, def_s, def_h in (
                ("p50Ms", "p50SoftThresholdPct", "p50HardThresholdPct", default_p50_soft, default_p50_hard),
                ("p95Ms", "p95SoftThresholdPct", "p95HardThresholdPct", default_p95_soft, default_p95_hard),
            ):
                base_pct_val = base_entry.get(pct_field)
                cur_pct_val = op.get(pct_field)
                if (
                    isinstance(cur_pct_val, (int, float))
                    and not isinstance(cur_pct_val, bool)
                    and math.isfinite(float(cur_pct_val))
                    and float(cur_pct_val) >= 0.0
                ):
                    pct_soft = float(base_entry.get(soft_field, def_s))
                    pct_hard = float(base_entry.get(hard_field, def_h))
                    if isinstance(base_pct_val, (int, float)) and not isinstance(base_pct_val, bool):
                        rows.append(
                            _compare_ms_metric(
                                f"{key}::{pct_field}",
                                label,
                                f"{op_name}.{pct_field}",
                                cur_pct_val,
                                base_pct_val,
                                soft_pct=pct_soft,
                                hard_pct=pct_hard,
                                min_delta_ms=min_delta,
                                min_delta_rel_cap=rel_cap,
                                min_abs_floor=min_abs_floor,
                                allow_uncapped=allow_uncapped,
                            )
                        )
                    else:
                        rows.append({
                            "key": f"{key}::{pct_field}",
                            "label": label,
                            "operation": f"{op_name}.{pct_field}",
                            "unit": "ms",
                            "currentMs": float(cur_pct_val),
                            "baselineMs": None,
                            "deltaMs": None,
                            "deltaPct": None,
                            "softThresholdPct": pct_soft,
                            "hardThresholdPct": pct_hard,
                            "minDeltaMs": min_delta,
                            "status": "NEW",
                        })

        t_base_raw = telemetry_map.get(label)
        t_base = t_base_raw if isinstance(t_base_raw, dict) else {}

        ping_cur = report.get("lastPingRttMs")
        if (
            isinstance(ping_cur, (int, float))
            and not isinstance(ping_cur, bool)
            and math.isfinite(float(ping_cur))
            and float(ping_cur) >= 0.0
        ):
            ping_base = t_base.get("lastPingRttMs")
            ping_soft = float(t_base.get("pingRttSoftThresholdPct", default_ping_soft))
            ping_hard = float(t_base.get("pingRttHardThresholdPct", default_ping_hard))
            ping_min_delta = float(t_base.get("pingRttMinDeltaMs", default_ping_min_delta))
            if isinstance(ping_base, (int, float)) and not isinstance(ping_base, bool):
                rows.append(
                    _compare_ms_metric(
                        f"{label}::lastPingRttMs",
                        label,
                        "lastPingRttMs",
                        ping_cur,
                        ping_base,
                        soft_pct=ping_soft,
                        hard_pct=ping_hard,
                        min_delta_ms=ping_min_delta,
                        min_delta_rel_cap=float(t_base.get("minDeltaRelCap", default_rel_cap)),
                        min_abs_floor=float(t_base.get("minAbsNoiseFloorMs", default_min_abs_floor)),
                        allow_uncapped=bool(t_base.get("allowUncappedNoiseFloor", False)),
                        zero_baseline_max_floor=None,
                    )
                )
            else:
                rows.append({
                    "key": f"{label}::lastPingRttMs",
                    "label": label,
                    "operation": "lastPingRttMs",
                    "unit": "ms",
                    "currentMs": float(ping_cur),
                    "baselineMs": None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "softThresholdPct": ping_soft,
                    "hardThresholdPct": ping_hard,
                    "minDeltaMs": ping_min_delta,
                    "status": "NEW",
                })

        loss_cur = report.get("packetLossRatio")
        if (
            isinstance(loss_cur, (int, float))
            and not isinstance(loss_cur, bool)
            and math.isfinite(float(loss_cur))
            and float(loss_cur) >= 0.0
        ):
            loss_base = t_base.get("packetLossRatio")
            loss_warn = float(t_base.get("packetLossWarnDelta", default_loss_warn))
            loss_fail = float(t_base.get("packetLossFailDelta", default_loss_fail))
            if isinstance(loss_base, (int, float)) and not isinstance(loss_base, bool):
                delta_ratio = float(loss_cur) - float(loss_base)
                status = "PASS"
                if delta_ratio >= loss_fail:
                    status = "FAIL"
                elif delta_ratio >= loss_warn:
                    status = "WARN"
                rows.append({
                    "key": f"{label}::packetLossRatio",
                    "label": label,
                    "operation": "packetLossRatio",
                    "unit": "ratio",
                    "direction": "lower_is_better",
                    "currentValue": float(loss_cur),
                    "baselineValue": float(loss_base),
                    "deltaValue": delta_ratio,
                    "warnDelta": loss_warn,
                    "failDelta": loss_fail,
                    "currentMs": None,
                    "baselineMs": None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "status": status,
                })
            else:
                rows.append({
                    "key": f"{label}::packetLossRatio",
                    "label": label,
                    "operation": "packetLossRatio",
                    "unit": "ratio",
                    "direction": "lower_is_better",
                    "currentValue": float(loss_cur),
                    "baselineValue": None,
                    "deltaValue": None,
                    "warnDelta": loss_warn,
                    "failDelta": loss_fail,
                    "currentMs": None,
                    "baselineMs": None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "status": "NEW",
                })

        assets_obj = report.get("assets")
        asset_cur = assets_obj.get("completionRatio") if isinstance(assets_obj, dict) else None
        requested = assets_obj.get("requested") if isinstance(assets_obj, dict) else None
        if (
            isinstance(asset_cur, (int, float))
            and not isinstance(asset_cur, bool)
            and math.isfinite(float(asset_cur))
            and (
                requested is None
                or (
                    isinstance(requested, (int, float))
                    and not isinstance(requested, bool)
                    and requested > 0
                )
            )
        ):
            asset_base = t_base.get("assetCompletionRatio")
            asset_warn = float(t_base.get("assetCompletionWarnDelta", default_asset_warn))
            asset_fail = float(t_base.get("assetCompletionFailDelta", default_asset_fail))
            if isinstance(asset_base, (int, float)) and not isinstance(asset_base, bool):
                delta_ratio = float(asset_cur) - float(asset_base)
                drop = float(asset_base) - float(asset_cur)
                status = "PASS"
                if drop >= asset_fail:
                    status = "FAIL"
                elif drop >= asset_warn:
                    status = "WARN"
                rows.append({
                    "key": f"{label}::assets.completionRatio",
                    "label": label,
                    "operation": "assets.completionRatio",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "currentValue": float(asset_cur),
                    "baselineValue": float(asset_base),
                    "deltaValue": delta_ratio,
                    "warnDelta": asset_warn,
                    "failDelta": asset_fail,
                    "currentMs": None,
                    "baselineMs": None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "status": status,
                })
            else:
                rows.append({
                    "key": f"{label}::assets.completionRatio",
                    "label": label,
                    "operation": "assets.completionRatio",
                    "unit": "ratio",
                    "direction": "higher_is_better",
                    "currentValue": float(asset_cur),
                    "baselineValue": None,
                    "deltaValue": None,
                    "warnDelta": asset_warn,
                    "failDelta": asset_fail,
                    "currentMs": None,
                    "baselineMs": None,
                    "deltaMs": None,
                    "deltaPct": None,
                    "status": "NEW",
                })

    for expected_key in sorted(metrics_map.keys()):
        if expected_key in seen_keys:
            continue
        if not _baseline_key_matches_filter(expected_key, filter_set):
            continue
        base_entry = metrics_map.get(expected_key)
        if not isinstance(base_entry, dict):
            continue
        base_ms = base_entry.get("elapsedMs")
        if not isinstance(base_ms, (int, float)) or isinstance(base_ms, bool):
            continue
        if "::" in expected_key:
            label, op_name = expected_key.split("::", 1)
        else:
            label, op_name = expected_key, expected_key
        soft_pct = float(base_entry.get("softThresholdPct", default_soft))
        hard_pct = float(base_entry.get("hardThresholdPct", default_hard))
        min_delta = resolve_latency_noise_floor(
            base_ms,
            metric_override=base_entry.get("minDeltaMs"),
            default_min_delta=default_min_delta,
            min_delta_rel_cap=default_min_rel_cap,
            allow_uncapped=bool(base_entry.get("allowUncappedNoiseFloor", False)),
        )
        rows.append({
            "key": expected_key,
            "label": label,
            "operation": op_name,
            "unit": "ms",
            "currentMs": None,
            "baselineMs": float(base_ms),
            "deltaMs": None,
            "deltaPct": None,
            "softThresholdPct": soft_pct,
            "hardThresholdPct": hard_pct,
            "minDeltaMs": min_delta,
            "status": "MISSING",
        })
    return rows


def is_pending_calibration_active_for_digest(
    latency_baseline,
    expected_instrumentation_sha256,
    *,
    max_pending_calibration_age_days=DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
    now_utc=None,
):
    """Return True iff latency_baseline has a valid, non-expired pendingCalibration matching expected_instrumentation_sha256."""
    if not isinstance(latency_baseline, dict) or "pendingCalibration" not in latency_baseline:
        return False
    if not is_valid_sha256_hex(expected_instrumentation_sha256):
        return False
    try:
        validate_latency_baseline_document(
            latency_baseline,
            expected_instrumentation_sha256=expected_instrumentation_sha256,
            allow_pending_calibration=True,
            enforce_outlier_guards=True,
            max_pending_calibration_age_days=max_pending_calibration_age_days,
            now_utc=now_utc,
        )
    except ValueError:
        return False
    return True


def get_active_pending_calibration(
    baseline_doc,
    *,
    expected_instrumentation_sha256=None,
    max_pending_calibration_age_days=DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
    now_utc=None,
):
    """Return the validated ``pendingCalibration`` dict when active, unexpired, and digest-matched.

    Returns ``None`` if ``baseline_doc`` has no ``pendingCalibration`` block or if the
    calibration window is malformed, expired, stale, digest-mismatched, or already
    superseded by a matching ``commit.instrumentationSha256``.
    """
    if not isinstance(baseline_doc, dict) or "pendingCalibration" not in baseline_doc:
        return None
    pending = baseline_doc.get("pendingCalibration")
    if not isinstance(pending, dict):
        return None

    try:
        max_age_days = _require_finite_number(
            max_pending_calibration_age_days,
            "max_pending_calibration_age_days",
            non_negative=True,
        )
    except ValueError:
        return None
    if max_age_days <= 0.0:
        return None

    reason = pending.get("reason")
    if not isinstance(reason, str) or not reason.strip():
        return None

    target_digest = pending.get("targetInstrumentationSha256")
    if not is_valid_sha256_hex(target_digest):
        return None
    target_digest = target_digest.strip()

    if expected_instrumentation_sha256 is not None:
        if not is_valid_sha256_hex(expected_instrumentation_sha256):
            return None
        expected_clean = expected_instrumentation_sha256.strip()
        if target_digest != expected_clean:
            return None
        raw_commit = baseline_doc.get("commit") if isinstance(baseline_doc.get("commit"), dict) else {}
        commit_digest = raw_commit.get("instrumentationSha256")
        if isinstance(commit_digest, str) and commit_digest.strip() == expected_clean:
            return None

    current_time = (
        datetime.now(timezone.utc)
        if now_utc is None
        else (
            now_utc.astimezone(timezone.utc)
            if now_utc.tzinfo is not None
            else now_utc.replace(tzinfo=timezone.utc)
        )
    )
    expires_ts = _parse_utc_timestamp(pending.get("expiresAtUtc"))
    if expires_ts is None or current_time > expires_ts:
        return None

    raw_commit = baseline_doc.get("commit") if isinstance(baseline_doc.get("commit"), dict) else {}
    marker_raw = (
        pending.get("createdAtUtc")
        or pending.get("markedAtUtc")
        or baseline_doc.get("generatedAtUtc")
        or raw_commit.get("timestampUtc")
    )
    marker_ts = _parse_utc_timestamp(marker_raw)
    if marker_ts is None or expires_ts <= marker_ts:
        return None
    window_days = (expires_ts - marker_ts).total_seconds() / 86400.0
    if window_days > max_age_days:
        return None
    age_days = (current_time - marker_ts).total_seconds() / 86400.0
    if age_days > max_age_days:
        return None

    return pending


def emit_latency_baseline_annotations(
    latency_comparison,
    stream=None,
    *,
    fail_on_new=False,
    fail_on_regression=True,
    pending_calibration=None,
):
    out = stream or sys.stdout
    pending_active = isinstance(pending_calibration, dict)
    pending_suffix = ""
    if pending_active:
        expires_at = str(pending_calibration.get("expiresAtUtc") or "").strip()
        if expires_at:
            pending_suffix = f" (advisory warning while pendingCalibration is active until {expires_at})"
        else:
            pending_suffix = " (advisory warning while pendingCalibration is active)"

    for row in latency_comparison or []:
        status = row.get("status")
        if status == "NEW" and fail_on_new:
            level = "warning" if pending_active else "error"
            title = escape_annotation_property(f"Unbaselined Live Latency Metric: {row['key']}")
            if row.get("unit") == "ratio" and row.get("currentValue") is not None:
                current_str = f"{row['currentValue'] * 100.0:.2f}%"
            elif row.get("currentMs") is not None:
                current_str = _format_ms_metric(row["currentMs"])
            else:
                current_str = "unknown"
            body = escape_annotation_value(
                f"Live latency metric {row['key']} (measured {current_str}) is missing from the "
                f"latency baseline; add a calibrated baseline entry or run the refresh workflow."
                f"{pending_suffix}"
            )
            print(f"::{level} title={title}::{body}", file=out)
            continue
        if status not in ("WARN", "FAIL", "MISSING"):
            continue
        if status == "MISSING":
            level = "warning" if pending_active else "error"
            op_status = row.get("operationStatus")
            if op_status:
                title = escape_annotation_property(f"Missing Live Latency Telemetry: {row['key']}")
                note_suffix = f" ({row['note']})" if row.get("note") else ""
                body = escape_annotation_value(
                    f"Latency metric {row['key']} reported missing-telemetry status "
                    f"{op_status}{note_suffix}.{pending_suffix}"
                )
            else:
                title = escape_annotation_property(f"Missing Live Latency Metric: {row['key']}")
                body = escape_annotation_value(
                    f"Expected baselined latency metric {row['key']} "
                    f"(baseline {_format_ms_metric(row['baselineMs'])}) did not run.{pending_suffix}"
                )
            print(f"::{level} title={title}::{body}", file=out)
            continue
        level = "error" if status == "FAIL" and fail_on_regression and not pending_active else "warning"
        downgrade_suffix = pending_suffix if status == "FAIL" and pending_active else ""
        title = escape_annotation_property(f"Live Latency Regression: {row['key']}")
        if row.get("unit") == "ratio":
            cur_pct = row["currentValue"] * 100.0
            base_pct = row["baselineValue"] * 100.0
            delta_pp = row["deltaValue"] * 100.0
            warn_pp = row["warnDelta"] * 100.0
            fail_pp = row["failDelta"] * 100.0
            if row.get("direction") == "higher_is_better":
                thresh_str = f"thresholds warn<=-{warn_pp:.2f}pp fail<=-{fail_pp:.2f}pp"
            else:
                thresh_str = f"thresholds warn>=+{warn_pp:.2f}pp fail>=+{fail_pp:.2f}pp"
            body = escape_annotation_value(
                f"{row['key']} measured {cur_pct:.2f}% vs baseline {base_pct:.2f}% "
                f"({delta_pp:+.2f}pp, {thresh_str}){downgrade_suffix}"
            )
            print(f"::{level} title={title}::{body}", file=out)
            continue
        pct_str = f"{row['deltaPct']:+.1f}%" if math.isfinite(row["deltaPct"]) else "+inf%"
        body = escape_annotation_value(
            f"{row['key']} measured {_format_ms_metric(row['currentMs'])} vs baseline {_format_ms_metric(row['baselineMs'])} "
            f"({_format_ms_metric(row['deltaMs'], signed=True)} / {pct_str}, thresholds warn>={row['softThresholdPct']:.0f}% fail>={row['hardThresholdPct']:.0f}%)"
            f"{downgrade_suffix}"
        )
        print(f"::{level} title={title}::{body}", file=out)


def _format_latency_cell_ops(operations):
    parts = []
    for op in operations:
        if not isinstance(op, dict):
            continue
        name = op.get("name")
        if not name:
            continue
        status = op.get("status")
        if isinstance(status, str) and status.strip() and status.strip().upper() not in ("OK", "PASS"):
            parts.append(f"{name}={status.strip()}")
            continue
        elapsed = op.get("elapsedMs")
        if elapsed is None:
            continue
        p50 = op.get("p50Ms")
        p95 = op.get("p95Ms")
        if p50 is not None and p95 is not None:
            parts.append(f"{name}={elapsed} (p50={p50}, p95={p95})")
        elif p95 is not None:
            parts.append(f"{name}={elapsed} (p95={p95})")
        elif p50 is not None:
            parts.append(f"{name}={elapsed} (p50={p50})")
        else:
            parts.append(f"{name}={elapsed}")
    return ", ".join(parts) if parts else "—"


def _format_assets_cell(assets):
    if not isinstance(assets, dict):
        return "—"
    requested = assets.get("requested")
    decoded = assets.get("decoded")
    if requested is None or decoded is None:
        return "—"
    ratio = assets.get("completionRatio")
    if isinstance(ratio, (int, float)):
        return f"{decoded}/{requested} ({ratio * 100.0:.0f}%)"
    return f"{decoded}/{requested}"


def _escape_md_cell(text):
    return str(text).replace("|", "\\|").replace("\n", " ")
def read_log_tail(log_path, max_lines=MAX_LOG_LINES, max_chars=MAX_LOG_CHARS):
    if not log_path or not os.path.isfile(log_path):
        return None
    try:
        with open(log_path, encoding="utf-8", errors="replace") as f:
            lines = f.readlines()
    except OSError:
        return None
    tail = "".join(lines[-max_lines:]).rstrip()
    if len(tail) > max_chars:
        tail = "...(truncated)...\n" + tail[-max_chars:]
    return tail


_SLICE_RC_RE = re.compile(r"Finished slice:\s+\S+\s+\(rc=(-?\d+)\)")
_GRADLE_FAILURE_LINE_RE = re.compile(
    r"(?:FAILURE:|Execution failed for task|Caused by:|Process crashed|"
    r"Instrumentation run failed|TimeoutException|OutOfMemoryError|Exception:|Error:)"
)
_LOGCAT_CRASH_MARKER_RE = re.compile(
    r"(?:SIGABRT|SIGSEGV|SIGBUS|SIGILL|SIGFPE|FATAL EXCEPTION|Abort message:|Fatal signal|\bF\s+DEBUG\b)"
)
_LOGCAT_EVENT_MARKER_RE = re.compile(
    r"(?:am_proc_died|am_kill|am_low_memory|am_crash|am_anr)"
)


def _truncate_text(text, max_chars):
    text = " ".join(str(text).split())
    if len(text) <= max_chars:
        return text
    return text[: max(0, max_chars - 3)].rstrip() + "..."


def _extract_primary_gradle_failure(log_path):
    try:
        with open(log_path, encoding="utf-8", errors="replace") as fh:
            raw_lines = [ln.strip() for ln in fh.readlines()]
    except OSError:
        return ""

    non_empty = [ln for ln in raw_lines if ln]
    if not non_empty:
        return ""

    for idx, line in enumerate(non_empty):
        if line == "* What went wrong:" or line.startswith("* What went wrong:"):
            details = []
            for candidate in non_empty[idx + 1 :]:
                if candidate.startswith("* ") or candidate.startswith("===== ["):
                    break
                details.append(candidate)
                if len(details) >= 2:
                    break
            if details:
                return _truncate_text(" ".join(details), 220)

    for line in non_empty:
        if _GRADLE_FAILURE_LINE_RE.search(line):
            return _truncate_text(line, 220)

    meaningful = [ln for ln in non_empty if not ln.startswith("===== [")]
    if meaningful:
        return _truncate_text(meaningful[-1], 220)
    return _truncate_text(non_empty[-1], 220)


def _extract_logcat_summary(diag_dir):
    parts = []
    crash_path = os.path.join(diag_dir, "logcat-crash.txt")
    if os.path.isfile(crash_path):
        try:
            with open(crash_path, encoding="utf-8", errors="replace") as fh:
                crash_lines = [ln.strip() for ln in fh if ln.strip()]
        except OSError:
            crash_lines = []
        if crash_lines:
            matched = next(
                (ln for ln in crash_lines if _LOGCAT_CRASH_MARKER_RE.search(ln)),
                crash_lines[-1],
            )
            parts.append(f"crash: {_truncate_text(matched, 140)}")

    events_path = os.path.join(diag_dir, "logcat-events.txt")
    if os.path.isfile(events_path):
        try:
            with open(events_path, encoding="utf-8", errors="replace") as fh:
                event_lines = [ln.strip() for ln in fh if ln.strip()]
        except OSError:
            event_lines = []
        if event_lines:
            matched_events = [ln for ln in event_lines if _LOGCAT_EVENT_MARKER_RE.search(ln)]
            chosen = matched_events[-1] if matched_events else event_lines[-1]
            parts.append(f"events: {_truncate_text(chosen, 140)}")

    return "; ".join(parts)


def collect_slice_failure_diagnostics(slices_dir):
    """Collect failing slice exit codes, primary Gradle failure lines, and logcat summaries."""
    if not slices_dir or not os.path.isdir(slices_dir):
        return []

    all_entries = []
    try:
        names = sorted(
            entry
            for entry in os.listdir(slices_dir)
            if os.path.isdir(os.path.join(slices_dir, entry))
        )
    except OSError:
        return []

    for slice_name in names:
        slice_path = os.path.join(slices_dir, slice_name)
        exit_code = None

        result_json = os.path.join(slice_path, "slice-result.json")
        if os.path.isfile(result_json):
            try:
                with open(result_json, encoding="utf-8") as fh:
                    doc = json.load(fh)
                if isinstance(doc, dict) and isinstance(doc.get("exitCode"), int) and not isinstance(doc.get("exitCode"), bool):
                    exit_code = doc["exitCode"]
            except (OSError, ValueError, json.JSONDecodeError):
                exit_code = None

        gradle_log = os.path.join(slice_path, "gradle.log")
        if exit_code is None and os.path.isfile(gradle_log):
            try:
                with open(gradle_log, encoding="utf-8", errors="replace") as fh:
                    for raw in fh:
                        m = _SLICE_RC_RE.search(raw)
                        if m:
                            exit_code = int(m.group(1))
            except (OSError, ValueError):
                pass

        gradle_failure = _extract_primary_gradle_failure(gradle_log) if os.path.isfile(gradle_log) else ""
        diag_dir = os.path.join(slice_path, "diagnostics")
        logcat_summary = _extract_logcat_summary(diag_dir) if os.path.isdir(diag_dir) else ""

        all_entries.append({
            "slice": slice_name,
            "exit_code": exit_code,
            "gradle_failure": gradle_failure,
            "logcat_summary": logcat_summary,
        })

    failing = [item for item in all_entries if item["exit_code"] is not None and item["exit_code"] != 0]
    if failing:
        return failing
    return [item for item in all_entries if item["gradle_failure"] or item["logcat_summary"]]


def format_slice_diagnostics_annotation(
    slice_diagnostics,
    *,
    normalized_outcome,
    log_file="",
    slices_dir="",
):
    parts = []
    for item in slice_diagnostics:
        rc_label = f"rc={item['exit_code']}" if item["exit_code"] is not None else "rc=unknown"
        detail_bits = []
        if item["gradle_failure"]:
            detail_bits.append(item["gradle_failure"])
        if item["logcat_summary"]:
            detail_bits.append(f"[{item['logcat_summary']}]")
        detail = " ".join(detail_bits) if detail_bits else "no Gradle/logcat details captured"
        parts.append(_truncate_text(f"{item['slice']} ({rc_label}): {detail}", 360))

    summary = " || ".join(parts)
    if len(summary) > 1400:
        summary = summary[:1397].rstrip() + "..."

    location = f" ({slices_dir})" if slices_dir else ""
    log_suffix = f" | log: {log_file}" if log_file else ""
    return (
        f"No JUnit XML reports found after step outcome '{normalized_outcome}'. "
        f"Failing slices{location}: {summary}{log_suffix}"
    )


def emit_annotations(failures, stream=None):
    out = stream or sys.stdout
    for item in failures:
        title = escape_annotation_property(f"{item['classname']}.{item['name']}")
        body = escape_annotation_value(item["message"])
        print(f"::error title={title}::{body}", file=out)


def render_markdown(
    totals,
    failures,
    step_outcome="",
    log_tail=None,
    *,
    title="JUnit Test Report",
    include_log_section=False,
    log_title="Console Log (tail)",
    log_name="log file",
    latency_reports=None,
    latency_comparison=None,
    latency_comparison_skipped=False,
    pending_calibration=None,
    slice_diagnostics=None,
):
    lines = [f"## {title}", ""]
    if step_outcome:
        if step_outcome == "skipped":
            status_label = "SKIPPED"
        elif step_outcome == "success" and not failures:
            status_label = "PASSED"
        else:
            status_label = f"FAILED ({step_outcome})"
        lines.append(f"**Step outcome:** `{status_label}`")
        lines.append("")

    if totals["files"] == 0:
        lines.append("No JUnit XML reports were found in the test results directory.")
        lines.append("")
    else:
        lines.extend([
            "| Total | Passed | Failed | Errors | Skipped |",
            "| ---: | ---: | ---: | ---: | ---: |",
            f"| {totals['tests']} | {totals['passed']} | {totals['failures']} | {totals['errors']} | {totals['skipped']} |",
            "",
        ])

    if latency_comparison_skipped:
        lines.append(
            "Live latency baseline comparison was skipped because the test step did not succeed and produced no reports."
        )
        lines.append("")

    slowest = totals.get("slowest") or []
    if slowest:
        total_time = totals.get("total_time_seconds") or 0.0
        lines.extend([
            "### Slowest Tests",
            "",
            f"Summed testcase time: {total_time:.1f} s across "
            f"{totals.get('timed_tests', 0)} timed tests (parallel forks overlap, "
            "so this is not job wall-clock).",
            "",
            "| Duration (s) | Share | Test | Outcome |",
            "| ---: | ---: | :--- | :--- |",
        ])
        for item in slowest:
            seconds = item["time_seconds"]
            share = (seconds / total_time * 100.0) if total_time > 0 else 0.0
            fqn = f"{item['classname']}.{item['name']}"
            lines.append(
                f"| {seconds:.3f} | {share:.1f}% | `{_escape_md_cell(fqn)}` "
                f"| {item.get('outcome', 'passed')} |"
            )
        lines.append("")

    if failures:
        lines.append("### Failing Tests")
        lines.append("")
        for item in failures:
            fqn = f"{item['classname']}.{item['name']}"
            lines.append(f"- **`{fqn}`** ({item['kind']}): {item['message']}")
            detail = item["detail"]
            if detail:
                if len(detail) > MAX_TRACE_CHARS:
                    detail = detail[:MAX_TRACE_CHARS].rstrip() + "\n...(truncated)..."
                lines.extend([
                    "",
                    "  <details><summary>Stack trace</summary>",
                    "",
                    "  ```text",
                    *[f"  {ln}" for ln in detail.splitlines()],
                    "  ```",
                    "",
                    "  </details>",
                    "",
                ])

    if latency_reports:
        lines.extend([
            "### Protocol Latency & Packet-Loss Baselines",
            "",
            "| Test | Total (ms) | Operations (ms) | Ping RTT (ms) | Packet Loss | Assets | Budget |",
            "| :--- | ---: | :--- | ---: | ---: | :--- | :--- |",
        ])
        all_violations = []
        for report in latency_reports:
            label = f"{report['suite']}.{report['testName']}" if report.get("suite") else report["testName"]
            total_ms = report.get("totalElapsedMs")
            total_str = str(total_ms) if isinstance(total_ms, (int, float)) else "—"
            ops_str = _format_latency_cell_ops(report.get("operations") or [])
            ping_ms = report.get("lastPingRttMs")
            ping_str = str(ping_ms) if isinstance(ping_ms, (int, float)) and ping_ms >= 0 else "—"
            loss = report.get("packetLossRatio")
            loss_str = f"{loss * 100.0:.2f}%" if isinstance(loss, (int, float)) and loss >= 0 else "—"
            assets_str = _format_assets_cell(report.get("assets"))
            status = report.get("status") or "PASS"
            lines.append(
                f"| `{_escape_md_cell(label)}` | {total_str} | {_escape_md_cell(ops_str)} | "
                f"{ping_str} | {loss_str} | {_escape_md_cell(assets_str)} | `{_escape_md_cell(status)}` |"
            )
            for v in report.get("budgetViolations") or []:
                if isinstance(v, dict) and v.get("message"):
                    all_violations.append((label, v["message"]))
        lines.append("")
        if all_violations:
            lines.append("#### Budget Threshold Notices")
            lines.append("")
            for label, msg in all_violations:
                lines.append(f"- **`{label}`**: {msg}")
            lines.append("")

    if latency_comparison:
        lines.extend([
            "#### Live Latency Baseline Comparison",
            "",
        ])
        if isinstance(pending_calibration, dict):
            expires_at = str(pending_calibration.get("expiresAtUtc") or "").strip()
            reason = str(pending_calibration.get("reason") or "").strip()
            expiry_clause = f" (expires `{expires_at}`)" if expires_at else ""
            reason_clause = f" Reason: {reason}" if reason else ""
            lines.append(
                f"> **Pending calibration window active{expiry_clause}:** "
                f"`FAIL`, `MISSING`, and `NEW` latency findings are downgraded to advisory warnings "
                f"until a refreshed baseline is promoted.{reason_clause}"
            )
            lines.append("")
        lines.extend([
            "| Test / Operation | Current (ms) | Baseline (ms) | Delta | Status |",
            "| :--- | ---: | ---: | ---: | :--- |",
        ])
        for row in latency_comparison:
            if row.get("unit") == "ratio":
                current_str = f"{row['currentValue'] * 100.0:.2f}%" if row.get("currentValue") is not None else "—"
                base_str = f"{row['baselineValue'] * 100.0:.2f}%" if row.get("baselineValue") is not None else "—"
                delta_str = f"{row['deltaValue'] * 100.0:+.2f}pp" if row.get("deltaValue") is not None else "—"
            else:
                current_str = f"{row['currentMs']:.0f}" if row.get("currentMs") is not None else "—"
                base_str = f"{row['baselineMs']:.0f}" if row.get("baselineMs") is not None else "—"
                if row.get("deltaMs") is not None and row.get("deltaPct") is not None:
                    pct_str = f"{row['deltaPct']:+.1f}%" if math.isfinite(row["deltaPct"]) else "+inf%"
                    delta_str = f"{row['deltaMs']:+.0f}ms ({pct_str})"
                else:
                    delta_str = "—"
            status_label = (
                f"{row['status']} ({row['operationStatus']})"
                if row.get("status") == "MISSING" and row.get("operationStatus")
                else row["status"]
            )
            lines.append(
                f"| `{_escape_md_cell(row['key'])}` | {current_str} | "
                f"{base_str} | {delta_str} | `{status_label}` |"
            )
        lines.append("")

    if slice_diagnostics:
        lines.extend([
            "### Failing Slice Diagnostics",
            "",
            "| Slice | Exit Code | Primary Gradle Failure | Logcat Diagnostics |",
            "| :--- | ---: | :--- | :--- |",
        ])
        for item in slice_diagnostics:
            rc_str = str(item["exit_code"]) if item.get("exit_code") is not None else "—"
            gradle_str = _escape_md_cell(item.get("gradle_failure") or "—")
            logcat_str = _escape_md_cell(item.get("logcat_summary") or "—")
            lines.append(
                f"| `{_escape_md_cell(item['slice'])}` | `{rc_str}` | {gradle_str} | {logcat_str} |"
            )
        lines.append("")

    if include_log_section:
        lines.append(f"### {log_title}")
        lines.append("")
        if log_tail:
            lines.extend([
                "```text",
                log_tail,
                "```",
                "",
            ])
        else:
            lines.append(f"_`{log_name}` was not found._")
            lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def build_arg_parser():
    ap = argparse.ArgumentParser(
        description="Publish read-only JUnit XML test summaries and GitHub Actions workflow annotations."
    )
    ap.add_argument(
        "--title",
        default="JUnit Test Report",
        help="Markdown heading for the step summary section.",
    )
    ap.add_argument(
        "--results-dir",
        "--results",
        dest="results",
        action="append",
        default=[],
        help="Directory, JUnit XML file, or glob pattern to scan (may be repeated).",
    )
    ap.add_argument(
        "paths",
        nargs="*",
        help="Optional positional JUnit XML directories, files, or glob patterns.",
    )
    ap.add_argument(
        "--slowest-tests",
        type=int,
        default=DEFAULT_SLOWEST_LIMIT,
        help="Slowest tests (by JUnit testcase time) to list in the summary; 0 disables.",
    )
    ap.add_argument(
        "--step-outcome",
        default="",
        help="Optional GitHub Actions step outcome label (e.g. success, failure, skipped).",
    )
    ap.add_argument(
        "--log-file",
        default="",
        help="Optional trailing log file to append to the summary.",
    )
    ap.add_argument(
        "--log-title",
        default="Console Log (tail)",
        help="Heading for the optional trailing log section.",
    )
    ap.add_argument(
        "--log-on-failure-only",
        action="store_true",
        help="Only include the trailing log section when --step-outcome is set and not 'success'.",
    )
    ap.add_argument(
        "--slices-dir",
        default="",
        help=(
            "Optional directory containing per-slice GMD outputs (gradle.log, slice-result.json, "
            "diagnostics/logcat-*.txt) to include in zero-XML failure annotations and summaries."
        ),
    )
    ap.add_argument(
        "--latency-dir",
        "--latency-metrics",
        dest="latency_dirs",
        action="append",
        default=[],
        help="Optional directory, JSON file, or glob pattern containing live latency metrics (may be repeated).",
    )
    ap.add_argument(
        "--latency-baseline",
        default="",
        help="Optional committed live-latency baseline JSON to compare operation timings against.",
    )
    ap.add_argument(
        "--validate-latency-baseline",
        default="",
        help="Validate a committed live-latency baseline JSON file schema and exit without generating a report.",
    )
    ap.add_argument(
        "--check-refresh-workflow",
        default="",
        help="Verify --validate-latency-baseline defaults align with a read-only baseline-refresh workflow.",
    )
    ap.add_argument(
        "--require-run-provenance",
        action="store_true",
        help="When used with --validate-latency-baseline, require commit.workflow, commit.runId, commit.instrumentationSha256, and 40-char commit.sha.",
    )
    ap.add_argument(
        "--check-instrumentation-root",
        default="",
        help=(
            "Verify baseline commit.instrumentationSha256 (or pendingCalibration.targetInstrumentationSha256) "
            "matches live-test instrumentation files under this repo root when using "
            "--validate-latency-baseline or --latency-baseline."
        ),
    )
    ap.add_argument(
        "--allow-pending-calibration",
        action="store_true",
        help="When used with --validate-latency-baseline, allow a bounded pendingCalibration block targeting the current instrumentation digest.",
    )
    ap.add_argument(
        "--max-pending-calibration-age-days",
        type=float,
        default=DEFAULT_MAX_PENDING_CALIBRATION_AGE_DAYS,
        help="Maximum allowed age/window in days for pendingCalibration before validation fails (default: 14.0).",
    )
    ap.add_argument(
        "--write-latency-baseline",
        default="",
        help="Write a schema-validated candidate live-latency baseline JSON from parsed latency reports.",
    )
    ap.add_argument("--require-latency-samples", type=int, default=0,
                    help="Require 3–10 complete independent sample directories before candidate generation.")
    ap.add_argument(
        "--soft-threshold-pct",
        type=float,
        default=None,
        help="Override defaults.softThresholdPct when writing a candidate baseline.",
    )
    ap.add_argument(
        "--hard-threshold-pct",
        type=float,
        default=None,
        help="Override defaults.hardThresholdPct when writing a candidate baseline.",
    )
    ap.add_argument(
        "--min-delta-ms",
        type=float,
        default=None,
        help="Override defaults.minDeltaMs when writing a candidate baseline.",
    )
    ap.add_argument(
        "--min-delta-rel-cap",
        type=float,
        default=None,
        help="Override defaults.minDeltaRelCap when writing a candidate baseline.",
    )
    ap.add_argument(
        "--min-abs-noise-floor-ms",
        type=float,
        default=None,
        help="Override defaults.minAbsNoiseFloorMs when writing a candidate baseline.",
    )
    ap.add_argument(
        "--commit-sha",
        default="",
        help="Git commit SHA to record in commit.sha when using --write-latency-baseline.",
    )
    ap.add_argument(
        "--commit-branch",
        default="",
        help="Git branch name to record in commit.branch when using --write-latency-baseline.",
    )
    ap.add_argument(
        "--provenance-workflow",
        default="",
        help="Source workflow name to record in commit.workflow when using --write-latency-baseline.",
    )
    ap.add_argument(
        "--provenance-run-id",
        default="",
        help="GitHub Actions run ID to record in commit.runId when using --write-latency-baseline.",
    )
    ap.add_argument(
        "--instrumentation-sha256",
        default="",
        help="Optional explicit live-test instrumentation SHA-256 digest to record in commit.instrumentationSha256 when using --write-latency-baseline.",
    )
    ap.add_argument(
        "--opensim-version",
        default="0.9.3.0",
        help="OpenSim version to record in environment.opensimVersion when using --write-latency-baseline.",
    )
    ap.add_argument(
        "--fail-on-latency-regression",
        action="store_true",
        help="Exit non-zero if any live-latency operation breaches its hard regression threshold.",
    )
    ap.add_argument(
        "--fail-on-new",
        action="store_true",
        help="Exit non-zero if any supported live-latency operation is missing from the baseline (status NEW).",
    )
    ap.add_argument(
        "--test-name",
        dest="test_names",
        action="append",
        default=[],
        help="Scope live-latency comparison and missing-metric checks to matching testName or suite.testName (may be repeated).",
    )
    ap.add_argument(
        "--min-latency-samples",
        type=int,
        default=0,
        help="Require at least this many independent live-latency samples per matched (suite, testName) when comparing.",
    )
    ap.add_argument(
        "--summary-file",
        default=os.environ.get("GITHUB_STEP_SUMMARY", ""),
        help="Path to append Markdown summary (defaults to $GITHUB_STEP_SUMMARY).",
    )
    ap.add_argument(
        "--write-shard-timings",
        default="",
        help="Aggregate per-class JUnit timings and write a weighted test-shard timing manifest JSON to this path.",
    )
    ap.add_argument(
        "--shard-timings-input",
        dest="shard_timings_inputs",
        action="append",
        default=[],
        help="Optional per-shard timing JSON file, directory, or glob to merge when using --write-shard-timings (may be repeated).",
    )
    ap.add_argument(
        "--shard-index",
        type=int,
        default=None,
        help="Optional 0-based shard index to record in provenance when using --write-shard-timings.",
    )
    ap.add_argument(
        "--shard-count",
        type=int,
        default=None,
        help="Optional total shard count to record in provenance when using --write-shard-timings.",
    )
    ap.add_argument(
        "--test-src-dir",
        default="",
        help="Optional test source directory (e.g. app/src/test/kotlin) used with --write-shard-timings to prune deleted/migrated classes.",
    )
    ap.add_argument(
        "--merge-existing-shard-timings",
        action="store_true",
        help="When used with --write-shard-timings, merge new measurements with any existing manifest at the output path.",
    )
    ap.add_argument(
        "--include-roborazzi-shard-timings",
        action="store_true",
        help="When used with --write-shard-timings, retain Roborazzi snapshot classes instead of excluding them.",
    )
    ap.add_argument(
        "--passing-classes-only",
        action="store_true",
        help="When used with --write-shard-timings, record timings only for test classes with zero failures and zero errors.",
    )
    return ap


def main(argv=None):
    ap = build_arg_parser()
    args = ap.parse_args(argv)

    if args.validate_latency_baseline:
        try:
            expected_digest = (
                compute_live_instrumentation_digest(args.check_instrumentation_root)
                if args.check_instrumentation_root
                else None
            )
            baseline_doc = load_latency_baseline(
                args.validate_latency_baseline,
                require_run_provenance=args.require_run_provenance,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=args.allow_pending_calibration,
                max_pending_calibration_age_days=args.max_pending_calibration_age_days,
            )
            assert baseline_doc is not None
            if args.check_refresh_workflow:
                validate_latency_baseline_workflow_alignment(
                    baseline_doc,
                    args.check_refresh_workflow,
                    baseline_source=args.validate_latency_baseline,
                )
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(
                f"Latency baseline validation failed for {args.validate_latency_baseline}: {exc}",
                file=sys.stderr,
            )
            return 1
        extra = (
            f", aligned with {args.check_refresh_workflow}"
            if args.check_refresh_workflow
            else ""
        )
        print(
            f"[report_junit] OK: validated {args.validate_latency_baseline} "
            f"({len(baseline_doc['metrics'])} metric(s), "
            f"schemaVersion={baseline_doc['schemaVersion']}{extra})."
        )
        return 0

    result_inputs = list(args.results) + list(args.paths)
    if args.write_shard_timings:
        try:
            class_timings = aggregate_junit_class_timings(
                result_inputs,
                passing_only=args.passing_classes_only,
            )
            if args.shard_timings_inputs:
                manifest_timings = aggregate_shard_timing_manifests(args.shard_timings_inputs)
                for key, val in manifest_timings.items():
                    class_timings[key] = round(class_timings.get(key, 0.0) + val, 3)
            existing_doc = None
            if args.merge_existing_shard_timings and os.path.isfile(args.write_shard_timings):
                try:
                    with open(args.write_shard_timings, encoding="utf-8") as fh:
                        existing_doc = json.load(fh)
                except (OSError, ValueError):
                    existing_doc = None
            exclude_roborazzi = not args.include_roborazzi_shard_timings
            valid_keys = (
                discover_kotlin_test_keys(args.test_src_dir, exclude_roborazzi=exclude_roborazzi)
                if args.test_src_dir
                else None
            )
            source_parts = list(result_inputs) + list(args.shard_timings_inputs)
            source_desc = ", ".join(source_parts) if source_parts else "app/build/test-results/testDebugUnitTest"
            manifest_doc = build_shard_timings_document(
                class_timings,
                existing_doc=existing_doc,
                valid_keys=valid_keys,
                exclude_roborazzi=exclude_roborazzi,
                source_description=source_desc,
                commit_sha=args.commit_sha or None,
                provenance_workflow=args.provenance_workflow or None,
                provenance_run_id=args.provenance_run_id or None,
                shard_index=args.shard_index,
                shard_count=args.shard_count,
            )
            out_parent = os.path.dirname(os.path.abspath(args.write_shard_timings))
            if out_parent:
                os.makedirs(out_parent, exist_ok=True)
            with open(args.write_shard_timings, "w", encoding="utf-8") as fh:
                json.dump(manifest_doc, fh, indent=2, sort_keys=False)
                fh.write("\n")
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(
                f"Failed to write shard timings manifest {args.write_shard_timings}: {exc}",
                file=sys.stderr,
            )
            return 1
        print(
            f"[report_junit] Wrote {manifest_doc['classCount']} class timing(s) "
            f"(total {manifest_doc['totalSeconds']:.3f}s) to {args.write_shard_timings}."
        )
        if not args.summary_file:
            return 0

    totals, failures = parse_junit_reports(result_inputs, slowest_limit=args.slowest_tests)
    latency_reports = parse_latency_reports(args.latency_dirs)
    latency_baseline = None
    active_pending_calibration = None
    if args.latency_baseline:
        try:
            expected_digest = (
                compute_live_instrumentation_digest(args.check_instrumentation_root)
                if args.check_instrumentation_root
                else None
            )
            latency_baseline = load_latency_baseline(
                args.latency_baseline,
                expected_instrumentation_sha256=expected_digest,
                allow_pending_calibration=True,
                enforce_outlier_guards=True,
                max_pending_calibration_age_days=args.max_pending_calibration_age_days,
            )
            active_pending_calibration = get_active_pending_calibration(
                latency_baseline,
                expected_instrumentation_sha256=expected_digest,
                max_pending_calibration_age_days=args.max_pending_calibration_age_days,
            )
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(
                f"Latency baseline validation failed for {args.latency_baseline}: {exc}",
                file=sys.stderr,
            )
            return 1
    if args.write_latency_baseline:
        try:
            if args.require_latency_samples:
                latency_reports = validate_latency_sample_set(args.latency_dirs, args.require_latency_samples, latency_baseline)
            candidate_doc = build_latency_baseline_document(
                latency_reports,
                existing_baseline=latency_baseline,
                soft_threshold_pct=args.soft_threshold_pct,
                hard_threshold_pct=args.hard_threshold_pct,
                min_delta_ms=args.min_delta_ms,
                min_delta_rel_cap=args.min_delta_rel_cap,
                min_abs_noise_floor_ms=args.min_abs_noise_floor_ms,
                commit_sha=args.commit_sha or None,
                commit_branch=args.commit_branch or None,
                provenance_workflow=args.provenance_workflow or None,
                provenance_run_id=args.provenance_run_id or None,
                instrumentation_sha256=args.instrumentation_sha256 or None,
                opensim_version=args.opensim_version,
            )
            out_parent = os.path.dirname(os.path.abspath(args.write_latency_baseline))
            if out_parent:
                os.makedirs(out_parent, exist_ok=True)
            with open(args.write_latency_baseline, "w", encoding="utf-8") as fh:
                json.dump(candidate_doc, fh, indent=2, sort_keys=False)
                fh.write("\n")
        except (OSError, ValueError) as exc:
            print(
                f"Failed to write candidate latency baseline {args.write_latency_baseline}: {exc}",
                file=sys.stderr,
            )
            return 1

    filtered_latency_reports = filter_latency_reports(latency_reports, test_names=args.test_names)
    aggregated_latency_reports = aggregate_latency_reports(filtered_latency_reports)

    latency_comparison_skipped = bool(
        latency_baseline
        and args.step_outcome
        and args.step_outcome != "success"
        and totals["files"] == 0
        and not filtered_latency_reports
    )
    min_sample_violations = []
    if args.min_latency_samples < 0:
        print(
            f"--min-latency-samples must be >= 0 (got {args.min_latency_samples})",
            file=sys.stderr,
        )
        return 1
    if args.min_latency_samples > 0 and not latency_comparison_skipped:
        min_sample_violations = validate_min_latency_samples(
            filtered_latency_reports,
            args.min_latency_samples,
            test_names=args.test_names,
        )
        for violation in min_sample_violations:
            ann_title = escape_annotation_property("Insufficient Live Latency Samples")
            ann_body = escape_annotation_value(violation)
            print(f"::error title={ann_title}::{ann_body}")
            print(f"ERROR: {violation}", file=sys.stderr)

    if latency_comparison_skipped:
        latency_comparison = []
    else:
        latency_comparison = compare_latency_against_baseline(
            filtered_latency_reports,
            latency_baseline,
            test_names=args.test_names,
        )
    emit_annotations(failures)
    emit_latency_baseline_annotations(
        latency_comparison,
        fail_on_new=args.fail_on_new,
        fail_on_regression=args.fail_on_latency_regression,
        pending_calibration=active_pending_calibration,
    )

    include_log = False
    log_tail = None
    log_name = os.path.basename(args.log_file) if args.log_file else "log file"
    if args.log_file:
        if not args.log_on_failure_only or (args.step_outcome and args.step_outcome != "success"):
            include_log = True
            log_tail = read_log_tail(args.log_file)

    normalized_outcome = (args.step_outcome or "").strip().lower()
    slice_diagnostics = []
    if (
        totals["files"] == 0
        and normalized_outcome
        and normalized_outcome not in ("success", "skipped")
        and (args.log_file or args.slices_dir)
    ):
        ann_title = escape_annotation_property(args.title)
        if args.slices_dir:
            slice_diagnostics = collect_slice_failure_diagnostics(args.slices_dir)

        if slice_diagnostics:
            ann_body = escape_annotation_value(
                format_slice_diagnostics_annotation(
                    slice_diagnostics,
                    normalized_outcome=normalized_outcome,
                    log_file=args.log_file,
                    slices_dir=args.slices_dir,
                )
            )
        elif log_tail:
            tail_lines = [ln.strip() for ln in log_tail.splitlines() if ln.strip()][-5:]
            tail_excerpt = " | ".join(tail_lines)
            if len(tail_excerpt) > 500:
                tail_excerpt = "..." + tail_excerpt[-500:]
            ann_body = escape_annotation_value(
                f"No JUnit XML reports found after step outcome '{normalized_outcome}'. "
                f"See {args.log_file} (tail: {tail_excerpt})"
            )
        elif args.log_file:
            ann_body = escape_annotation_value(
                f"No JUnit XML reports found after step outcome '{normalized_outcome}' "
                f"and log file '{args.log_file}' was not found."
            )
        else:
            ann_body = escape_annotation_value(
                f"No JUnit XML reports found after step outcome '{normalized_outcome}' "
                f"and no failing slice diagnostics were found in '{args.slices_dir}'."
            )
        print(f"::error title={ann_title}::{ann_body}")

    markdown = render_markdown(
        totals,
        failures,
        args.step_outcome,
        log_tail,
        title=args.title,
        include_log_section=include_log,
        log_title=args.log_title,
        log_name=log_name,
        latency_reports=aggregated_latency_reports,
        latency_comparison=latency_comparison,
        latency_comparison_skipped=latency_comparison_skipped,
        pending_calibration=active_pending_calibration,
        slice_diagnostics=slice_diagnostics,
    )

    if args.summary_file:
        os.makedirs(os.path.dirname(os.path.abspath(args.summary_file)), exist_ok=True)
        with open(args.summary_file, "a", encoding="utf-8") as f:
            f.write(markdown)
    else:
        print(markdown)
    if min_sample_violations:
        return 1
    if not active_pending_calibration:
        if args.fail_on_latency_regression and any(
            r.get("status") in ("FAIL", "MISSING") for r in latency_comparison
        ):
            return 1
        if args.fail_on_new and any(
            r.get("status") == "NEW" for r in latency_comparison
        ):
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
