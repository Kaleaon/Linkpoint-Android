#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_actions_caches.py."""

from __future__ import annotations

from datetime import datetime, timezone
import json
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prune_actions_caches import (
    BYTES_PER_MIB,
    CANONICAL_SETUP_GRADLE_JOB,
    CANONICAL_SETUP_GRADLE_JOBS,
    CUTOVER_RUNBOOK_PATH,
    DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD,
    DEFAULT_MAX_TOTAL_MIB,
    DEFAULT_NON_MAIN_TEMURIN_DRIFT_MIB,
    DRAIN_WORKFLOW_PATH,
    LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
    LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH,
    MAIN_REF,
    MONITORED_DYNAMIC_WORKFLOW_PATHS,
    PruneCandidate,
    SETUP_GRADLE_SUBCACHE_PREFIXES,
    _extract_ccache_v2_scope,
    _extract_v3_config_cache_scope,
    _extract_v4_config_cache_scope,
    _extract_v5_config_cache_scope,
    _is_temurin_gradle_cache_key,
    evaluate_legacy_auto_submission_drift,
    format_legacy_auto_submission_drift_message,
    format_step_summary_markdown,
    main,
    select_caches_to_delete,
    summarize_dynamic_workflow_runs,
)


def _cache(
    cache_id: int,
    key: str,
    *,
    ref: str = MAIN_REF,
    created_at: str = "2026-12-22T02:00:00Z",
    last_accessed_at: str | None = None,
    size_in_bytes: int = 10 * 1024 * 1024,
) -> dict:
    return {
        "id": cache_id,
        "key": key,
        "ref": ref,
        "created_at": created_at,
        "last_accessed_at": last_accessed_at or created_at,
        "size_in_bytes": size_in_bytes,
    }


FAKE_GH_SCRIPT = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

state_path = Path(os.environ["FAKE_GH_STATE"])
state = json.loads(state_path.read_text(encoding="utf-8"))
args = sys.argv[1:]
state.setdefault("calls", []).append(args)

if args[:3] == ["api", "--paginate", "--slurp"]:
    endpoint = args[3] if len(args) > 3 else ""
    state_path.write_text(json.dumps(state), encoding="utf-8")
    if "/actions/workflows" in endpoint:
        print(json.dumps(state.get("workflow_pages", [])))
    elif "/actions/runs" in endpoint:
        if state.get("fail_runs_api"):
            sys.stderr.write("502 bad gateway\\n")
            sys.exit(1)
        if "status=in_progress" in endpoint:
            print(json.dumps(state.get("in_progress_run_pages", [])))
        else:
            print(json.dumps(state.get("queued_run_pages", [])))
    else:
        print(json.dumps(state.get("pages", [])))
    sys.exit(0)

if len(args) == 2 and args[0] == "api" and "/actions/runs" in args[1]:
    state_path.write_text(json.dumps(state), encoding="utf-8")
    if state.get("fail_completed_runs_api") or state.get("fail_runs_api"):
        sys.stderr.write("502 bad gateway\\n")
        sys.exit(1)
    print(json.dumps({"workflow_runs": state.get("completed_runs", [])}))
    sys.exit(0)

if args[:3] == ["api", "-X", "DELETE"]:
    endpoint = args[3]
    cache_id = int(endpoint.rsplit("/", 1)[-1])
    if cache_id in set(state.get("fail_delete_ids", [])):
        state_path.write_text(json.dumps(state), encoding="utf-8")
        sys.stderr.write(f"404 not found: {cache_id}\\n")
        sys.exit(1)
    state.setdefault("deleted_ids", []).append(cache_id)
    state_path.write_text(json.dumps(state), encoding="utf-8")
    sys.exit(0)

state_path.write_text(json.dumps(state), encoding="utf-8")
sys.stderr.write(f"unexpected gh args: {args}\\n")
sys.exit(1)
"""


class PruneActionsCachesTest(unittest.TestCase):
    def test_prunes_superseded_and_legacy_gradle_build_caches_on_main(self) -> None:
        caches = [
            _cache(1, "gradle-build-cache-v2-Linux-core-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(2, "gradle-build-cache-v2-Linux-core-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(9, "gradle-build-cache-v2-Linux-app-debug-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(10, "gradle-build-cache-v2-Linux-app-debug-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(17, "gradle-build-cache-v2-Linux-app-release-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(18, "gradle-build-cache-v2-Linux-app-release-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(11, "gradle-build-cache-v2-Linux-app-lint-debug-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(12, "gradle-build-cache-v2-Linux-app-lint-debug-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(15, "gradle-build-cache-v2-Linux-lib-lint-debug-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(16, "gradle-build-cache-v2-Linux-lib-lint-debug-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(13, "gradle-build-cache-v2-Linux-app-lint-release-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(14, "gradle-build-cache-v2-Linux-app-lint-release-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(3, "gradle-build-cache-v2-Linux-app-build-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(4, "gradle-build-cache-v2-Linux-app-build-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(5, "gradle-build-cache-v2-Linux-wear-test-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(6, "gradle-build-cache-v2-Linux-wear-test-new-1", created_at="2026-12-22T01:00:00Z"),
            # Legacy scope must be deleted completely.
            _cache(7, "gradle-build-cache-v2-Linux-app-test-legacy-1", created_at="2026-12-22T02:00:00Z"),
            # PR-scoped build cache is not touched by main build-cache pruning.
            _cache(
                8,
                "gradle-build-cache-v2-Linux-app-build-pr-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-20T01:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {1, 3, 5, 7, 9, 11, 13, 15, 17})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[1], "superseded-gradle-build-cache:core")
        self.assertEqual(reasons[9], "superseded-gradle-build-cache:app-debug")
        self.assertEqual(reasons[17], "superseded-gradle-build-cache:app-release")
        self.assertEqual(reasons[11], "superseded-gradle-build-cache:app-lint-debug")
        self.assertEqual(reasons[15], "superseded-gradle-build-cache:lib-lint-debug")
        self.assertEqual(reasons[13], "superseded-gradle-build-cache:app-lint-release")
        self.assertEqual(reasons[3], "superseded-gradle-build-cache:app-build")
        self.assertEqual(reasons[5], "superseded-gradle-build-cache:wear-test")
        self.assertEqual(reasons[7], "legacy-gradle-build-cache-scope")

    def test_app_build_bench_and_publish_caches_share_canonical_app_build_scope(self) -> None:
        caches = [
            _cache(101, "gradle-build-cache-v2-Linux-app-build-aaa1111-1", created_at="2026-12-21T01:00:00Z"),
            _cache(102, "gradle-build-cache-v2-Linux-app-build-bench-bbb2222-1", created_at="2026-12-22T01:00:00Z"),
            _cache(103, "gradle-build-cache-v2-Linux-app-build-publish-ccc3333-1", created_at="2026-12-22T02:00:00Z"),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {101, 102})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[101], "superseded-gradle-build-cache:app-build")
        self.assertEqual(reasons[102], "superseded-gradle-build-cache:app-build")

    def test_prunes_legacy_zombie_and_superseded_gradle_home_and_subcaches(self) -> None:
        self.assertEqual(CANONICAL_SETUP_GRADLE_JOBS, ("app-checks",))
        self.assertEqual(CANONICAL_SETUP_GRADLE_JOB, "app-checks")
        caches = [
            # Non-canonical retired warm-app-debug writer + canonical app-checks: keep newest app-checks (12), delete older (11) & warm-app-debug (10).
            _cache(10, "gradle-home-v2|Linux-X64|warm-app-debug-00001111", created_at="2026-12-21T08:00:00Z"),
            _cache(11, "gradle-home-v2|Linux-X64|app-checks-aaaa1111", created_at="2026-12-21T12:00:00Z"),
            _cache(12, "gradle-home-v2|Linux-X64|app-checks-bbbb2222", created_at="2026-12-22T02:00:00Z"),
            # Legacy pre-PR #2513 zombies and retired non-canonical writers (including app-compile-debug & app-build).
            _cache(13, "gradle-home-v2|Linux-X64|app-test-and-lint-cccc3333", created_at="2026-12-22T01:55:00Z"),
            _cache(14, "gradle-home-v2|Linux-X64|app-lint-debug-dddd4444", created_at="2026-12-22T01:55:00Z"),
            _cache(15, "gradle-home-v2|Linux-X64|app-macrobenchmark-eeee5555", created_at="2026-12-22T01:55:00Z"),
            _cache(16, "gradle-home-v2|Linux-X64|core-and-mockgrid-ffff6666", created_at="2026-12-22T01:55:00Z"),
            _cache(17, "gradle-home-v2|Linux-X64|wear-test-and-lint-00007777", created_at="2026-12-22T01:55:00Z"),
            _cache(18, "gradle-home-v2|Linux-X64|opensim-live-gate-11118888", created_at="2026-12-22T01:55:00Z"),
            _cache(19, "gradle-home-v2|Linux-X64|app-compile-debug-22229999", created_at="2026-12-22T01:50:00Z"),
            _cache(20, "gradle-home-v2|Linux-X64|app-build-3333aaaa", created_at="2026-12-22T02:05:00Z"),
            # setup-gradle sub-caches older than 60m save window (01:00:00Z) -> delete.
            _cache(21, "gradle-dependencies-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(22, "gradle-transforms-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(23, "gradle-kotlin-dsl-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(24, "gradle-groovy-dsl-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(25, "gradle-instrumented-jars-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(28, "gradle-generated-gradle-jars-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            # setup-gradle sub-caches created or accessed within save window -> keep.
            _cache(26, "gradle-dependencies-v2-reused", created_at="2026-12-20T10:00:00Z", last_accessed_at="2026-12-22T01:45:00Z"),
            _cache(27, "gradle-transforms-v2-fresh", created_at="2026-12-22T01:59:00Z", last_accessed_at="2026-12-22T01:59:00Z"),
        ]

        candidates = select_caches_to_delete(caches, save_window_minutes=60)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {10, 11, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 28})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[10], "non-canonical-gradle-home-v2")
        self.assertEqual(reasons[11], "superseded-gradle-home-v2:app-checks")
        self.assertEqual(reasons[19], "non-canonical-gradle-home-v2")
        self.assertEqual(reasons[20], "non-canonical-gradle-home-v2")
        self.assertNotIn(12, deleted_ids)
        self.assertNotIn(26, deleted_ids)
        self.assertNotIn(27, deleted_ids)

    def test_retains_healthy_app_checks_baseline_over_sparse_warm_app_debug_failure(self) -> None:
        # Reproduce the 2027-01-01 incident: healthy 3,016.9 MiB app-checks baseline vs.
        # newer 68.7 MiB sparse warm-app-debug cache set pruned 18 minutes later.
        now = datetime(2027, 1, 1, 22, 33, 40, tzinfo=timezone.utc)
        mb = 1_000_000
        caches = [
            # Healthy app-checks baseline (~3,016.9 MiB total)
            _cache(100, "gradle-home-v2|Linux-X64|app-checks-healthy", created_at="2027-01-01T18:00:00Z", size_in_bytes=int(24.2 * mb)),
            _cache(101, "gradle-dependencies-v2-healthy", created_at="2027-01-01T17:59:50Z", last_accessed_at="2027-01-01T21:30:00Z", size_in_bytes=int(1070 * mb)),
            _cache(102, "gradle-transforms-v2-healthy", created_at="2027-01-01T17:59:55Z", last_accessed_at="2027-01-01T21:30:00Z", size_in_bytes=int(2060 * mb)),
            _cache(103, "gradle-kotlin-dsl-v2-healthy", created_at="2027-01-01T17:59:58Z", last_accessed_at="2027-01-01T21:30:00Z", size_in_bytes=int(2.11 * mb)),
            # Newer sparse warm-app-debug cache set (~68.7 MiB total) saved after early plugin failure
            _cache(200, "gradle-home-v2|Linux-X64|warm-app-debug-sparse", created_at="2027-01-01T22:15:22Z", size_in_bytes=int(1.85 * mb)),
            _cache(201, "gradle-dependencies-v2-sparse", created_at="2027-01-01T22:15:18Z", size_in_bytes=int(44.6 * mb)),
            _cache(202, "gradle-transforms-v2-sparse", created_at="2027-01-01T22:15:20Z", size_in_bytes=int(25.5 * mb)),
            _cache(203, "gradle-kotlin-dsl-v2-sparse", created_at="2027-01-01T22:15:21Z", size_in_bytes=83_500),
        ]

        # Even when warm-app-debug is explicitly listed as canonical, baseline health validation
        # must reject the 68.7 MiB sparse anchor and prune it + its sparse sub-caches while
        # retaining the healthy 3,016.9 MiB app-checks baseline.
        candidates = select_caches_to_delete(
            caches,
            canonical_gradle_home_jobs=("app-checks", "warm-app-debug"),
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {200, 201, 202, 203})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[200], "invalid-sparse-gradle-home-v2:warm-app-debug")
        self.assertEqual(reasons[201], "invalid-canonical-setup-gradle-subcache")
        self.assertEqual(reasons[202], "invalid-canonical-setup-gradle-subcache")
        self.assertEqual(reasons[203], "invalid-canonical-setup-gradle-subcache")
        for healthy_id in (100, 101, 102, 103):
            self.assertNotIn(healthy_id, deleted_ids)

        # Under default CANONICAL_SETUP_GRADLE_JOBS, warm-app-debug is non-canonical and
        # the healthy app-checks baseline is likewise retained.
        default_candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        default_deleted = {c.cache_id for c in default_candidates}
        self.assertIn(200, default_deleted)
        for healthy_id in (100, 101, 102, 103):
            self.assertNotIn(healthy_id, default_deleted)

    def test_retains_healthy_app_checks_baseline_over_newer_sparse_app_checks_anchor(self) -> None:
        now = datetime(2027, 1, 1, 22, 33, 40, tzinfo=timezone.utc)
        mib = BYTES_PER_MIB
        caches = [
            # Healthy prior app-checks baseline (~3,000 MiB)
            _cache(100, "gradle-home-v2|Linux-X64|app-checks-healthy", created_at="2027-01-01T18:00:00Z", size_in_bytes=24 * mib),
            _cache(101, "gradle-dependencies-v2-healthy", created_at="2027-01-01T17:59:50Z", size_in_bytes=1020 * mib),
            _cache(102, "gradle-transforms-v2-healthy", created_at="2027-01-01T17:59:55Z", size_in_bytes=1965 * mib),
            # Newer sparse app-checks anchor (~68 MiB) from an early failure
            _cache(200, "gradle-home-v2|Linux-X64|app-checks-sparse", created_at="2027-01-01T22:15:22Z", size_in_bytes=2 * mib),
            _cache(201, "gradle-dependencies-v2-sparse", created_at="2027-01-01T22:15:18Z", size_in_bytes=42 * mib),
            _cache(202, "gradle-transforms-v2-sparse", created_at="2027-01-01T22:15:20Z", size_in_bytes=24 * mib),
        ]

        candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {200, 201, 202})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[200], "invalid-sparse-gradle-home-v2:app-checks")
        self.assertEqual(reasons[201], "invalid-canonical-setup-gradle-subcache")
        self.assertEqual(reasons[202], "invalid-canonical-setup-gradle-subcache")

    def test_rejects_canonical_anchor_from_failed_workflow_run_even_when_subcaches_large(self) -> None:
        now = datetime(2027, 1, 1, 22, 33, 40, tzinfo=timezone.utc)
        mib = BYTES_PER_MIB
        caches = [
            # Healthy prior app-checks baseline
            _cache(100, "gradle-home-v2|Linux-X64|app-checks-good", created_at="2027-01-01T18:00:00Z", size_in_bytes=24 * mib),
            _cache(101, "gradle-dependencies-v2-good", created_at="2027-01-01T17:59:50Z", size_in_bytes=1020 * mib),
            _cache(102, "gradle-transforms-v2-good", created_at="2027-01-01T17:59:55Z", size_in_bytes=1965 * mib),
            # Newer app-checks anchor with large sub-caches, but its CI workflow run failed
            _cache(200, "gradle-home-v2|Linux-X64|app-checks-failed", created_at="2027-01-01T22:15:22Z", size_in_bytes=24 * mib),
            _cache(201, "gradle-dependencies-v2-failed", created_at="2027-01-01T22:15:18Z", size_in_bytes=1000 * mib),
            _cache(202, "gradle-transforms-v2-failed", created_at="2027-01-01T22:15:20Z", size_in_bytes=1500 * mib),
        ]
        workflow_runs = [
            {
                "id": 53200000001,
                "path": ".github/workflows/ci.yml",
                "status": "completed",
                "conclusion": "success",
                "run_started_at": "2027-01-01T17:30:00Z",
                "updated_at": "2027-01-01T18:01:00Z",
            },
            {
                "id": 53204679412,
                "path": ".github/workflows/ci.yml",
                "status": "completed",
                "conclusion": "failure",
                "run_started_at": "2027-01-01T21:55:00Z",
                "updated_at": "2027-01-01T22:15:30Z",
            },
        ]

        candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            workflow_runs=workflow_runs,
            now=now,
        )
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {200, 201, 202})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[200], "failed-run-gradle-home-v2:app-checks")
        self.assertEqual(reasons[201], "invalid-canonical-setup-gradle-subcache")
        self.assertEqual(reasons[202], "invalid-canonical-setup-gradle-subcache")

        # When the newer run succeeded instead, it replaces the older baseline normally.
        succeeded_runs = [
            workflow_runs[0],
            {**workflow_runs[1], "conclusion": "success"},
        ]
        promoted = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            workflow_runs=succeeded_runs,
            now=now,
        )
        promoted_deleted = {c.cache_id for c in promoted}
        self.assertEqual(promoted_deleted, {100, 101, 102})
        promoted_reasons = {c.cache_id: c.reason for c in promoted}
        self.assertEqual(promoted_reasons[100], "superseded-gradle-home-v2:app-checks")

    def test_single_canonical_app_checks_anchor_prunes_retired_app_compile_debug_and_app_build_homes(self) -> None:
        now = datetime(2026, 12, 23, 12, 0, 0, tzinfo=timezone.utc)
        caches = [
            # Retired app-compile-debug and app-build homes -> prune as non-canonical.
            _cache(9, "gradle-home-v2|Linux-X64|app-compile-debug-0000aaaa", created_at="2026-12-23T01:15:00Z"),
            _cache(11, "gradle-home-v2|Linux-X64|app-build-bbbb2222", created_at="2026-12-23T02:00:00Z"),
            # Previous and latest canonical app-checks anchors -> keep newest (10), prune older (8).
            _cache(8, "gradle-home-v2|Linux-X64|app-checks-old0000", created_at="2026-12-22T01:30:00Z"),
            _cache(10, "gradle-home-v2|Linux-X64|app-checks-aaaa1111", created_at="2026-12-23T01:30:00Z"),
            # Sub-caches written or reused by app-checks (inside 60m save window of 01:30:00Z) -> retain.
            _cache(20, "gradle-transforms-v2-app-checks", created_at="2026-12-23T01:29:00Z", last_accessed_at="2026-12-23T01:55:00Z"),
            _cache(21, "gradle-dependencies-v2-reused", created_at="2026-12-20T10:00:00Z", last_accessed_at="2026-12-23T01:25:00Z"),
            # Stale sub-cache older than 00:30:00Z save window -> prune.
            _cache(22, "gradle-transforms-v2-stale", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
        ]

        candidates = select_caches_to_delete(caches, save_window_minutes=60, now=now)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {8, 9, 11, 22})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[8], "superseded-gradle-home-v2:app-checks")
        self.assertEqual(reasons[9], "non-canonical-gradle-home-v2")
        self.assertEqual(reasons[11], "non-canonical-gradle-home-v2")
        self.assertEqual(reasons[22], "superseded-setup-gradle-subcache")

    def test_prunes_refresh_opensim_baseline_orphan_subcaches_and_preserves_canonical(self) -> None:
        self.assertIn("gradle-generated-gradle-jars-v2-", SETUP_GRADLE_SUBCACHE_PREFIXES)
        now = datetime(2026, 12, 23, 12, 0, 0, tzinfo=timezone.utc)
        mib = BYTES_PER_MIB

        base_caches = [
            # Canonical app-checks anchor at 01:06:09Z (save window: 00:06:09Z..02:06:09Z).
            _cache(1, "gradle-home-v2|Linux-X64|app-checks-canonical", created_at="2026-12-23T01:06:09Z"),
            # Active canonical sub-caches (mix of reused and freshly created in save window).
            _cache(10, "gradle-dependencies-v2-canonical", created_at="2026-12-22T10:00:00Z", last_accessed_at="2026-12-23T11:00:00Z"),
            _cache(11, "gradle-transforms-v2-canonical", created_at="2026-12-23T01:06:00Z", last_accessed_at="2026-12-23T11:00:00Z"),
            _cache(12, "gradle-generated-gradle-jars-v2-canonical", created_at="2026-12-22T10:00:00Z", last_accessed_at="2026-12-23T11:00:00Z"),
            _cache(13, "gradle-kotlin-dsl-v2-canonical", created_at="2026-12-22T10:00:00Z", last_accessed_at="2026-12-23T11:00:00Z"),
            _cache(14, "gradle-groovy-dsl-v2-canonical", created_at="2026-12-22T10:00:00Z", last_accessed_at="2026-12-23T11:00:00Z"),
            _cache(15, "gradle-instrumented-jars-v2-canonical", created_at="2026-12-22T10:00:00Z", last_accessed_at="2026-12-23T11:00:00Z"),
            # 5 orphan sub-caches written by refresh-opensim-baseline at 07:41:39Z..07:41:45Z (912.70 MiB).
            _cache(20, "gradle-dependencies-v2-opensim", created_at="2026-12-23T07:41:39Z", size_in_bytes=int(455.21 * mib)),
            _cache(21, "gradle-transforms-v2-opensim", created_at="2026-12-23T07:41:41Z", size_in_bytes=int(418.74 * mib)),
            _cache(22, "gradle-generated-gradle-jars-v2-opensim", created_at="2026-12-23T07:41:43Z", size_in_bytes=int(38.08 * mib)),
            _cache(23, "gradle-kotlin-dsl-v2-opensim", created_at="2026-12-23T07:41:44Z", size_in_bytes=int(0.57 * mib)),
            _cache(24, "gradle-groovy-dsl-v2-opensim", created_at="2026-12-23T07:41:45Z", size_in_bytes=int(0.10 * mib)),
            # Protected caches on main must never be deleted.
            _cache(30, "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3", created_at="2026-12-01T00:00:00Z"),
            _cache(31, "ccache-v1-Linux-app-build-ndk-28.2.13676358-abcd", created_at="2026-12-01T00:00:00Z"),
            _cache(32, "filament-matc-1.82.0-linux", created_at="2026-12-01T00:00:00Z"),
            _cache(33, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", created_at="2026-12-01T00:00:00Z"),
        ]

        candidates = select_caches_to_delete(base_caches, now=now)
        self.assertEqual({c.cache_id for c in candidates}, {20, 21, 22, 23, 24})
        self.assertTrue(all(c.reason == "orphan-setup-gradle-subcache" for c in candidates))
        freed_mib = sum(c.size_in_bytes for c in candidates) / mib
        self.assertAlmostEqual(freed_mib, 912.70, places=1)

        # Even if no later CI job accessed the canonical sub-caches after 01:06:09Z,
        # the post-anchor orphans must still be deleted and canonical sub-caches retained.
        no_later_access_caches = [
            {**item, "last_accessed_at": "2026-12-23T01:06:00Z"} if item["id"] in {10, 11, 12, 13, 14, 15} else item
            for item in base_caches
        ]
        candidates_no_later = select_caches_to_delete(no_later_access_caches, now=now)
        self.assertEqual({c.cache_id for c in candidates_no_later}, {20, 21, 22, 23, 24})

    def test_prunes_duplicate_subcaches_outside_save_window_and_keeps_newest_activity(self) -> None:
        now = datetime(2026, 12, 22, 12, 0, 0, tzinfo=timezone.utc)
        caches = [
            # Canonical anchor at 02:00:00Z (save window: 01:00:00Z..03:00:00Z).
            _cache(1, "gradle-home-v2|Linux-X64|app-checks-canonical", created_at="2026-12-22T02:00:00Z"),
            # Older-accessed duplicate created before save window -> delete (10), keep newest activity (11).
            _cache(10, "gradle-dependencies-v2-older-reused", created_at="2026-12-20T10:00:00Z", last_accessed_at="2026-12-22T01:20:00Z"),
            _cache(11, "gradle-dependencies-v2-newer-canonical", created_at="2026-12-22T01:55:00Z", last_accessed_at="2026-12-22T02:30:00Z"),
            # Same for gradle-generated-gradle-jars-v2-.
            _cache(12, "gradle-generated-gradle-jars-v2-older-reused", created_at="2026-12-20T10:00:00Z", last_accessed_at="2026-12-22T01:25:00Z"),
            _cache(13, "gradle-generated-gradle-jars-v2-newer-canonical", created_at="2026-12-22T01:56:00Z", last_accessed_at="2026-12-22T02:35:00Z"),
            # Two canonical sub-caches BOTH created inside [01:00:00Z, 03:00:00Z] -> prune settled older duplicate (14), keep newest activity (15).
            _cache(14, "gradle-transforms-v2-shard-a", created_at="2026-12-22T01:54:00Z", last_accessed_at="2026-12-22T01:54:00Z"),
            _cache(15, "gradle-transforms-v2-shard-b", created_at="2026-12-22T01:55:00Z", last_accessed_at="2026-12-22T01:55:00Z"),
        ]

        candidates = select_caches_to_delete(caches, save_window_minutes=60, now=now)
        self.assertEqual({c.cache_id for c in candidates}, {10, 12, 14})
        self.assertTrue(all(c.reason == "duplicate-setup-gradle-subcache" for c in candidates))

    def test_prunes_duplicate_subcache_inside_save_window_after_double_merge(self) -> None:
        now = datetime(2026, 12, 31, 22, 54, 0, tzinfo=timezone.utc)
        mib = BYTES_PER_MIB
        caches = [
            # Canonical app-checks anchor from the second merge (save window: 19:50:10Z..21:50:10Z).
            _cache(
                13041436304,
                "gradle-home-v2|Linux-X64|app-checks-second-merge",
                created_at="2026-12-31T20:50:10Z",
                last_accessed_at="2026-12-31T22:40:00Z",
            ),
            # Active transforms sub-cache written by the second merge and reused by later runs.
            _cache(
                13041427624,
                "gradle-transforms-v2-second-merge",
                created_at="2026-12-31T20:49:50Z",
                last_accessed_at="2026-12-31T22:40:00Z",
                size_in_bytes=int(1556 * mib),
            ),
            # Dead transforms sub-cache from the first merge, created 56m10s before the canonical anchor.
            _cache(
                13039612424,
                "gradle-transforms-v2-first-merge",
                created_at="2026-12-31T19:54:00Z",
                last_accessed_at="2026-12-31T20:30:00Z",
                size_in_bytes=int(1556 * mib),
            ),
        ]

        candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        self.assertEqual([c.cache_id for c in candidates], [13039612424])
        self.assertEqual(candidates[0].reason, "duplicate-setup-gradle-subcache")

    def test_skips_duplicate_subcache_pruning_when_winner_is_in_flight_post_anchor(self) -> None:
        now = datetime(2026, 12, 23, 2, 10, 0, tzinfo=timezone.utc)
        caches = [
            # Previous canonical anchor at 01:00:00Z (save window: 00:00:00Z..02:00:00Z).
            _cache(1, "gradle-home-v2|Linux-X64|app-checks-prev", created_at="2026-12-23T01:00:00Z"),
            # Settled previous canonical sub-cache (created_at < in_flight_cutoff 01:10:00Z).
            _cache(10, "gradle-transforms-v2-prev", created_at="2026-12-23T00:59:00Z", last_accessed_at="2026-12-23T01:05:00Z"),
            # In-flight sub-cache uploaded by a new app-checks run before its gradle-home-v2 anchor lands.
            _cache(11, "gradle-transforms-v2-in-flight-new", created_at="2026-12-23T01:45:00Z", last_accessed_at="2026-12-23T01:45:00Z"),
        ]

        candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        self.assertEqual(candidates, [])

        # Once the post-anchor winner settles past in_flight_buffer_minutes, the older duplicate is pruned.
        settled_now = datetime(2026, 12, 23, 3, 0, 0, tzinfo=timezone.utc)
        settled_candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=settled_now,
        )
        self.assertEqual([c.cache_id for c in settled_candidates], [10])
        self.assertEqual(settled_candidates[0].reason, "duplicate-setup-gradle-subcache")

    def test_preserves_in_flight_older_duplicate_when_winner_is_settled(self) -> None:
        now = datetime(2026, 12, 23, 2, 10, 0, tzinfo=timezone.utc)
        caches = [
            # Canonical anchor at 01:00:00Z (save window: 00:00:00Z..02:00:00Z; in_flight_cutoff: 01:10:00Z).
            _cache(1, "gradle-home-v2|Linux-X64|app-checks-canonical", created_at="2026-12-23T01:00:00Z"),
            # Settled winner with newest last_activity_at.
            _cache(10, "gradle-transforms-v2-settled-winner", created_at="2026-12-23T00:59:00Z", last_accessed_at="2026-12-23T02:05:00Z"),
            # Older-activity entry still inside in_flight_buffer_minutes -> preserve.
            _cache(11, "gradle-transforms-v2-in-flight-older", created_at="2026-12-23T01:30:00Z", last_accessed_at="2026-12-23T01:30:00Z"),
            # Settled older duplicate inside the save window -> prune.
            _cache(12, "gradle-transforms-v2-settled-older", created_at="2026-12-23T00:20:00Z", last_accessed_at="2026-12-23T00:25:00Z"),
        ]

        candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        self.assertEqual([c.cache_id for c in candidates], [12])
        self.assertEqual(candidates[0].reason, "duplicate-setup-gradle-subcache")

    def test_preserves_in_flight_subcaches_within_safety_buffer(self) -> None:
        now = datetime(2026, 12, 23, 12, 0, 0, tzinfo=timezone.utc)
        caches = [
            # Previous canonical anchor at 01:06:09Z (save window: 00:06:09Z..02:06:09Z).
            _cache(1, "gradle-home-v2|Linux-X64|app-checks-prev", created_at="2026-12-23T01:06:09Z"),
            # Existing canonical reused sub-cache must remain protected while new app-build is in flight.
            _cache(10, "gradle-dependencies-v2-prev-canonical", created_at="2026-12-22T10:00:00Z", last_accessed_at="2026-12-23T01:05:00Z"),
            # In-flight app-build sub-cache written 15m before now (within 60m safety buffer) -> preserve.
            _cache(11, "gradle-dependencies-v2-in-flight", created_at="2026-12-23T11:45:00Z", last_accessed_at="2026-12-23T11:45:00Z"),
            # Settled orphan written >60m before now -> delete.
            _cache(12, "gradle-dependencies-v2-settled-orphan", created_at="2026-12-23T07:41:39Z", last_accessed_at="2026-12-23T07:41:39Z"),
        ]

        candidates = select_caches_to_delete(
            caches,
            save_window_minutes=60,
            in_flight_buffer_minutes=60,
            now=now,
        )
        self.assertEqual([c.cache_id for c in candidates], [12])
        self.assertEqual(candidates[0].reason, "orphan-setup-gradle-subcache")

    def test_preserves_subcaches_when_no_canonical_gradle_home_anchor_exists(self) -> None:
        caches = [
            _cache(1, "gradle-home-v2|Linux-X64|app-test-and-lint-zombie", created_at="2026-12-21T10:00:00Z"),
            _cache(2, "gradle-dependencies-v2-only-copy", created_at="2026-12-21T10:00:00Z"),
        ]
        candidates = select_caches_to_delete(caches)
        self.assertEqual([c.cache_id for c in candidates], [1])

    def test_prunes_pr_opensim_dist_duplicates_only_when_main_baseline_exists(self) -> None:
        key = "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb"
        pr_only_caches = [
            _cache(101, key, ref="refs/pull/10/merge", created_at="2026-12-22T01:00:00Z"),
            _cache(102, key, ref="refs/pull/11/merge", created_at="2026-12-22T02:00:00Z"),
        ]
        self.assertEqual(select_caches_to_delete(pr_only_caches), [])

        with_main_baseline = [
            *pr_only_caches,
            _cache(100, key, ref=MAIN_REF, created_at="2026-12-22T00:00:00Z"),
        ]
        candidates = select_caches_to_delete(with_main_baseline)
        self.assertEqual({c.cache_id for c in candidates}, {101, 102})
        self.assertTrue(all(c.reason == "pr-duplicate-opensim-dist" for c in candidates))

    def test_prunes_superseded_main_and_non_main_opensim_big_oar_caches(self) -> None:
        caches = [
            # Older main copies -> prune (110, 111), keep newest main copy (112).
            _cache(
                110,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-100-1",
                ref=MAIN_REF,
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                111,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-101-1",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
            _cache(
                112,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-102-1",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
            # Feature-branch and PR-merge copies -> delete unconditionally (113, 114).
            _cache(
                113,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-103-1",
                ref="refs/heads/feature/opensim-test",
                created_at="2026-12-23T00:00:00Z",
            ),
            _cache(
                114,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-104-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-23T01:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {110, 111, 113, 114})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[110], "superseded-main-opensim-big-oar")
        self.assertEqual(reasons[111], "superseded-main-opensim-big-oar")
        self.assertEqual(reasons[113], "non-main-opensim-big-oar")
        self.assertEqual(reasons[114], "non-main-opensim-big-oar")

    def test_prunes_non_main_opensim_big_oar_without_main_baseline(self) -> None:
        caches = [
            _cache(
                120,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-200-1",
                ref="refs/heads/feature/no-main-baseline",
                created_at="2026-12-23T00:00:00Z",
            ),
            _cache(
                121,
                "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-201-1",
                ref="refs/pull/99/merge",
                created_at="2026-12-23T01:00:00Z",
            ),
        ]
        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {120, 121})
        self.assertTrue(all(c.reason == "non-main-opensim-big-oar" for c in candidates))

    def test_prunes_superseded_app_build_config_caches_and_preserves_sdk_ccache_big_oar(self) -> None:
        caches = [
            _cache(1, "gradle-config-cache-v2-Linux-app-build-legacyhash", created_at="2026-12-20T00:00:00Z"),
            _cache(2, "gradle-config-cache-v3-Linux-app-build-hash1-sha1-1", created_at="2026-12-21T00:00:00Z"),
            _cache(3, "gradle-config-cache-v4-Linux-app-build-hash1-10001-1", created_at="2026-12-21T12:00:00Z"),
            _cache(9, "gradle-config-cache-v5-Linux-app-build-hash1-10001-1", created_at="2026-12-21T18:00:00Z"),
            _cache(8, "gradle-config-cache-v5-Linux-app-build-hash1-10002-1", created_at="2026-12-22T00:00:00Z"),
            # Protected caches that must never be deleted.
            _cache(4, "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3", created_at="2026-12-01T00:00:00Z"),
            _cache(5, "ccache-v1-Linux-app-build-ndk-28.2.13676358-abcd", created_at="2026-12-01T00:00:00Z"),
            _cache(6, "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-1-1", created_at="2026-12-01T00:00:00Z"),
            # Legacy v2 config caches on main are retired unconditionally.
            _cache(7, "gradle-config-cache-v2-Linux-app-lint-debug-hash1", created_at="2026-12-01T00:00:00Z"),
        ]
        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {1, 2, 3, 7, 9})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[1], "legacy-gradle-config-cache-v2")
        self.assertEqual(reasons[2], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[3], "legacy-gradle-config-cache-v4")
        self.assertEqual(reasons[7], "legacy-gradle-config-cache-v2")
        self.assertEqual(reasons[9], "superseded-gradle-config-cache-v5:app-build")

    def test_retires_all_v2_config_caches_across_all_scopes_on_main(self) -> None:
        caches = [
            # All v2 config caches on main are retired unconditionally regardless of scope or count.
            _cache(101, "gradle-config-cache-v2-Linux-wear-test-and-lint-release-hash1", created_at="2026-12-20T00:00:00Z"),
            _cache(102, "gradle-config-cache-v2-Linux-wear-test-and-lint-release-hash2", created_at="2026-12-21T00:00:00Z"),
            _cache(103, "gradle-config-cache-v2-Linux-wear-test-and-lint-release-hash3", created_at="2026-12-22T00:00:00Z"),
            _cache(104, "gradle-config-cache-v2-Linux-wear-test-and-lint-debug-hash1", created_at="2026-12-19T00:00:00Z"),
            _cache(105, "gradle-config-cache-v2-Linux-import-build-compile-oldhash", created_at="2026-12-20T00:00:00Z"),
            _cache(106, "gradle-config-cache-v2-Linux-import-build-compile-newhash", created_at="2026-12-22T00:00:00Z"),
            _cache(107, "gradle-config-cache-v2-Linux-app-macrobenchmark-full-oldhash", created_at="2026-12-21T01:00:00Z"),
            _cache(108, "gradle-config-cache-v2-Linux-app-macrobenchmark-full-newhash", created_at="2026-12-22T01:00:00Z"),
            _cache(
                109,
                "gradle-config-cache-v2-Linux-core-and-mockgrid-full-spotless-true-core-true-mockgrid-true-oar-true-oldhash",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                110,
                "gradle-config-cache-v2-Linux-core-and-mockgrid-full-spotless-true-core-true-mockgrid-true-oar-true-newhash",
                created_at="2026-12-22T00:00:00Z",
            ),
            _cache(111, "gradle-config-cache-v2-Linux-app-build-onlylegacy", created_at="2026-12-22T02:00:00Z"),
            # PR-scoped v2 config cache on a PR merge ref must not be touched (112, 113).
            _cache(
                112,
                "gradle-config-cache-v2-Linux-wear-test-and-lint-debug-oldprhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                113,
                "gradle-config-cache-v2-Linux-wear-test-and-lint-debug-newprhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-21T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111})
        self.assertTrue(all(c.reason == "legacy-gradle-config-cache-v2" for c in candidates))

    def test_prunes_legacy_v3_v4_and_superseded_v5_config_caches_across_all_scopes_on_main_and_pr_refs(self) -> None:
        caches = [
            # main legacy v3 and v4 entries -> delete unconditionally (201, 202, 203, 204, 224).
            _cache(201, "gradle-config-cache-v3-Linux-app-test-and-lint-hash1-sha1-1", created_at="2026-12-21T00:00:00Z"),
            _cache(202, "gradle-config-cache-v3-Linux-app-test-and-lint-hash2-sha2-1", created_at="2026-12-22T00:00:00Z"),
            _cache(203, "gradle-config-cache-v3-Linux-wear-test-and-lint-hash1", created_at="2026-12-21T00:00:00Z"),
            _cache(204, "gradle-config-cache-v3-Linux-app-checks-hash1", created_at="2026-12-22T00:00:00Z"),
            _cache(224, "gradle-config-cache-v4-Linux-app-checks-hash1-10002-1", created_at="2026-12-22T00:00:00Z"),
            # main v5 app-checks: keep newest (222), prune older (221).
            _cache(221, "gradle-config-cache-v5-Linux-app-checks-hash1-10001-1", created_at="2026-12-21T00:00:00Z"),
            _cache(222, "gradle-config-cache-v5-Linux-app-checks-hash1-10002-1", created_at="2026-12-22T00:00:00Z"),
            # main v5 core-and-mockgrid composite scope: keep newest (206), prune older (205).
            _cache(
                205,
                "gradle-config-cache-v5-Linux-core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false-hash1-10001-1",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                206,
                "gradle-config-cache-v5-Linux-core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false-hash1-10002-1",
                created_at="2026-12-22T00:00:00Z",
            ),
            # PR #42 app-lint-debug v5, legacy v4, and legacy v3: delete all PR-scoped config caches (207, 208, 223).
            _cache(
                207,
                "gradle-config-cache-v3-Linux-app-lint-debug-hash1-sha1-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                208,
                "gradle-config-cache-v4-Linux-app-lint-debug-hash1-10001-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T00:00:00Z",
            ),
            _cache(
                223,
                "gradle-config-cache-v5-Linux-app-lint-debug-hash1-10002-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T01:00:00Z",
            ),
            # PR #99 app-lint-debug v5: separate PR ref, single entry -> also delete (209).
            _cache(
                209,
                "gradle-config-cache-v5-Linux-app-lint-debug-hash1-10003-1",
                ref="refs/pull/99/merge",
                created_at="2026-12-20T00:00:00Z",
            ),
            # Canonical android-spotless build cache on main: keep newest (226), prune older (225).
            _cache(225, "gradle-build-cache-v2-Linux-android-spotless-sha1-1", created_at="2026-12-21T00:00:00Z"),
            _cache(226, "gradle-build-cache-v2-Linux-android-spotless-sha2-1", created_at="2026-12-22T00:00:00Z"),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {201, 202, 203, 204, 205, 207, 208, 209, 221, 223, 224, 225})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[201], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[202], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[203], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[204], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[224], "legacy-gradle-config-cache-v4")
        self.assertEqual(reasons[221], "superseded-gradle-config-cache-v5:app-checks")
        self.assertEqual(
            reasons[205],
            "superseded-gradle-config-cache-v5:core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false",
        )
        self.assertEqual(reasons[207], "pr-gradle-config-cache-v3:app-lint-debug")
        self.assertEqual(reasons[208], "pr-gradle-config-cache-v4:app-lint-debug")
        self.assertEqual(reasons[223], "pr-gradle-config-cache-v5:app-lint-debug")
        self.assertEqual(reasons[209], "pr-gradle-config-cache-v5:app-lint-debug")
        self.assertEqual(reasons[225], "superseded-gradle-build-cache:android-spotless")

    def test_extract_v5_config_cache_scope_handles_run_suffixed_and_unsuffixed_keys(self) -> None:
        digest = "05e45e6dec1234567890abcdef1234567890abcdef1234567890abcdef123456"
        self.assertEqual(
            _extract_v5_config_cache_scope(f"gradle-config-cache-v5-Linux-android-spotless-{digest}-51991249086-1"),
            "android-spotless",
        )
        self.assertEqual(
            _extract_v5_config_cache_scope(f"gradle-config-cache-v5-Linux-wear-test-and-lint-debug-release-{digest}-51991249086-1"),
            "wear-test-and-lint-debug-release",
        )
        self.assertEqual(
            _extract_v5_config_cache_scope(f"gradle-config-cache-v5-Linux-app-checks-{digest}"),
            "app-checks",
        )
        for malformed in (
            "gradle-config-cache-v4-Linux-app-checks-hash1",
            "gradle-config-cache-v5-Linux-onlyscope",
            "gradle-config-cache-v5-Linux-app-checks-",
            "gradle-config-cache-v5-Linux--hash1",
        ):
            with self.subTest(key=malformed):
                self.assertIsNone(_extract_v5_config_cache_scope(malformed))

    def test_extract_v4_config_cache_scope_handles_run_suffixed_and_unsuffixed_keys(self) -> None:
        digest = "05e45e6dec1234567890abcdef1234567890abcdef1234567890abcdef123456"
        self.assertEqual(
            _extract_v4_config_cache_scope(f"gradle-config-cache-v4-Linux-app-checks-{digest}-51991249086-1"),
            "app-checks",
        )
        self.assertEqual(
            _extract_v4_config_cache_scope(f"gradle-config-cache-v4-Linux-app-checks-{digest}"),
            "app-checks",
        )
        self.assertEqual(
            _extract_v4_config_cache_scope(
                f"gradle-config-cache-v4-Linux-app-unit-tests-shard-0-of-3-{digest}-51991249086-2"
            ),
            "app-unit-tests-shard-0-of-3",
        )
        self.assertEqual(
            _extract_v4_config_cache_scope(
                f"gradle-config-cache-v4-Linux-core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false-{digest}-51991249086-1"
            ),
            "core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false",
        )
        for malformed in (
            "gradle-config-cache-v3-Linux-app-checks-hash1",
            "gradle-config-cache-v4-Linux-onlyscope",
            "gradle-config-cache-v4-Linux-app-checks-",
            "gradle-config-cache-v4-Linux--hash1",
        ):
            with self.subTest(key=malformed):
                self.assertIsNone(_extract_v4_config_cache_scope(malformed))

    def test_extract_v3_config_cache_scope_handles_unsuffixed_and_legacy_suffixed_keys(self) -> None:
        digest = "05e45e6dec1234567890abcdef1234567890abcdef1234567890abcdef123456"
        numeric_digest = "0" * 64
        sha = "c47bd9d647e0f3c4d902c5f76307ff51debacd31"
        self.assertEqual(
            _extract_v3_config_cache_scope(f"gradle-config-cache-v3-Linux-app-checks-{digest}"),
            "app-checks",
        )
        self.assertEqual(
            _extract_v3_config_cache_scope(f"gradle-config-cache-v3-Linux-app-checks-{digest}-{sha}-1"),
            "app-checks",
        )
        self.assertEqual(
            _extract_v3_config_cache_scope(f"gradle-config-cache-v3-Linux-app-unit-tests-shard-0-of-3-{digest}"),
            "app-unit-tests-shard-0-of-3",
        )
        self.assertEqual(
            _extract_v3_config_cache_scope(f"gradle-config-cache-v3-Linux-app-unit-tests-shard-0-of-3-{numeric_digest}"),
            "app-unit-tests-shard-0-of-3",
        )
        self.assertEqual(
            _extract_v3_config_cache_scope(f"gradle-config-cache-v3-Linux-app-unit-tests-shard-0-of-3-{digest}-{sha}-2"),
            "app-unit-tests-shard-0-of-3",
        )
        self.assertEqual(
            _extract_v3_config_cache_scope(
                f"gradle-config-cache-v3-Linux-core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false-{digest}"
            ),
            "core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false",
        )
        self.assertEqual(
            _extract_v3_config_cache_scope(f"gradle-config-cache-v3-Linux-benchmarks-{digest}"),
            "benchmarks",
        )
        for malformed in (
            "gradle-config-cache-v2-Linux-app-checks-hash1",
            "gradle-config-cache-v3-Linux-onlyscope",
            "gradle-config-cache-v3-Linux-app-checks-",
            "gradle-config-cache-v3-Linux--hash1",
        ):
            with self.subTest(key=malformed):
                self.assertIsNone(_extract_v3_config_cache_scope(malformed))

    def test_prunes_legacy_v3_v4_and_superseded_v5_shard_and_pr_refs(self) -> None:
        digest1 = "05e45e6dec1234567890abcdef1234567890abcdef1234567890abcdef123456"
        digest2 = "99e45e6dec1234567890abcdef1234567890abcdef1234567890abcdef999999"
        sha = "c47bd9d647e0f3c4d902c5f76307ff51debacd31"
        caches = [
            # Rollout: legacy v3 and v4 entries on main are pruned unconditionally (210, 211, 216).
            _cache(210, f"gradle-config-cache-v3-Linux-app-checks-{digest1}-{sha}-1", created_at="2026-12-21T00:00:00Z"),
            _cache(211, f"gradle-config-cache-v3-Linux-app-checks-{digest1}", created_at="2026-12-22T00:00:00Z"),
            _cache(216, f"gradle-config-cache-v4-Linux-app-checks-{digest1}-51991249085-1", created_at="2026-12-22T00:00:00Z"),
            # Two v5 entries for the same shard scope (build script or task hash changed): keep newer (213), prune older (212).
            _cache(212, f"gradle-config-cache-v5-Linux-app-unit-tests-shard-0-of-3-{digest1}-51991249085-1", created_at="2026-12-21T00:00:00Z"),
            _cache(213, f"gradle-config-cache-v5-Linux-app-unit-tests-shard-0-of-3-{digest2}-51991249086-1", created_at="2026-12-22T00:00:00Z"),
            # PR merge ref entries (v3, v4, and v5) -> delete unconditionally (214, 215, 217).
            _cache(
                214,
                f"gradle-config-cache-v3-Linux-app-lint-debug-{digest1}",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T01:00:00Z",
            ),
            _cache(
                215,
                f"gradle-config-cache-v4-Linux-app-lint-debug-{digest1}-51991249086-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T02:00:00Z",
            ),
            _cache(
                217,
                f"gradle-config-cache-v5-Linux-app-lint-debug-{digest1}-51991249087-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T03:00:00Z",
            ),
        ]
        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {210, 211, 212, 214, 215, 216, 217})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[210], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[211], "legacy-gradle-config-cache-v3")
        self.assertEqual(reasons[216], "legacy-gradle-config-cache-v4")
        self.assertEqual(reasons[212], "superseded-gradle-config-cache-v5:app-unit-tests-shard-0-of-3")
        self.assertEqual(reasons[214], "pr-gradle-config-cache-v3:app-lint-debug")
        self.assertEqual(reasons[215], "pr-gradle-config-cache-v4:app-lint-debug")
        self.assertEqual(reasons[217], "pr-gradle-config-cache-v5:app-lint-debug")

    def test_retires_all_v2_instrumentation_and_baseline_scopes_on_main(self) -> None:
        caches = [
            _cache(201, "gradle-config-cache-v2-Linux-app-instrumentation-oldhash", created_at="2026-12-20T00:00:00Z"),
            _cache(202, "gradle-config-cache-v2-Linux-app-instrumentation-newhash", created_at="2026-12-22T00:00:00Z"),
            _cache(203, "gradle-config-cache-v2-Linux-pss-soak-oldhash", created_at="2026-12-20T01:00:00Z"),
            _cache(204, "gradle-config-cache-v2-Linux-pss-soak-newhash", created_at="2026-12-22T01:00:00Z"),
            _cache(205, "gradle-config-cache-v2-Linux-thermal-stability-oldhash", created_at="2026-12-20T02:00:00Z"),
            _cache(206, "gradle-config-cache-v2-Linux-thermal-stability-newhash", created_at="2026-12-22T02:00:00Z"),
        ]

        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {201, 202, 203, 204, 205, 206})
        self.assertTrue(all(c.reason == "legacy-gradle-config-cache-v2" for c in candidates))

    def test_preserves_pr_v2_config_caches_and_retires_all_main_v2_entries(self) -> None:
        caches = [
            # Active PR-scoped app-lint-debug configuration caches must remain untouched.
            _cache(
                201,
                "gradle-config-cache-v2-Linux-app-lint-debug-pr42oldhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                202,
                "gradle-config-cache-v2-Linux-app-lint-debug-pr42newhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                203,
                "gradle-config-cache-v2-Linux-app-lint-debug-pr99hash",
                ref="refs/pull/99/merge",
                created_at="2026-12-22T00:00:00Z",
            ),
            # All v2 app-lint-debug entries on main are retired unconditionally (204, 205).
            _cache(
                204,
                "gradle-config-cache-v2-Linux-app-lint-debug-mainoldhash",
                ref=MAIN_REF,
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                205,
                "gradle-config-cache-v2-Linux-app-lint-debug-mainnewhash",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {204, 205})
        self.assertTrue(all(c.reason == "legacy-gradle-config-cache-v2" for c in candidates))

    def test_prunes_superseded_ccache_bin_and_android_gmd_caches_and_pr_duplicates(self) -> None:
        caches = [
            # ccache-bin-* on main: keep newest (302), prune older (301).
            _cache(
                301,
                "ccache-bin-linux-x86_64-4.13.0-11111111",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                302,
                "ccache-bin-linux-x86_64-4.14.4-0bc8e7d2",
                created_at="2026-12-22T00:00:00Z",
            ),
            # Exact-key PR duplicate of main ccache-bin -> prune unconditionally (303).
            _cache(
                303,
                "ccache-bin-linux-x86_64-4.14.4-0bc8e7d2",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T01:00:00Z",
            ),
            # PR testing a new ccache version not yet on main -> prune unconditionally (304).
            _cache(
                304,
                "ccache-bin-linux-x86_64-4.15.0-aaaaaaaa",
                ref="refs/pull/43/merge",
                created_at="2026-12-22T02:00:00Z",
            ),
            # android-gmd-* on main: keep newest (312), prune legacy/older (310, 311).
            _cache(
                310,
                "android-gmd-linux-api34-aosp-atd-x86_64-v3",
                created_at="2026-12-15T00:00:00Z",
            ),
            _cache(
                311,
                "android-gmd-v4-Linux-agp-9.5.2-api34-aosp-atd-x86_64-rev1",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                312,
                "android-gmd-v4-Linux-agp-9.5.3-api34-aosp-atd-x86_64-rev1",
                created_at="2026-12-22T00:00:00Z",
            ),
            # Exact-key PR duplicate of main android-gmd -> prune unconditionally (313).
            _cache(
                313,
                "android-gmd-v4-Linux-agp-9.5.3-api34-aosp-atd-x86_64-rev1",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T01:00:00Z",
            ),
            # PR testing AGP upgrade GMD key not on main -> prune unconditionally (314).
            _cache(
                314,
                "android-gmd-v4-Linux-agp-9.6.0-api34-aosp-atd-x86_64-rev1",
                ref="refs/pull/44/merge",
                created_at="2026-12-22T02:00:00Z",
            ),
            # Compiler object caches (ccache-v2-*) must NOT match ccache-bin- prefix -> preserve (320).
            _cache(
                320,
                "ccache-v2-Linux-app-build-ndk-28.2.13676358-deadbeef",
                created_at="2026-12-10T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {301, 303, 304, 310, 311, 313, 314})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[301], "superseded-ccache-bin")
        self.assertEqual(reasons[303], "non-main-ccache-bin")
        self.assertEqual(reasons[304], "non-main-ccache-bin")
        self.assertEqual(reasons[310], "superseded-android-gmd")
        self.assertEqual(reasons[311], "superseded-android-gmd")
        self.assertEqual(reasons[313], "non-main-android-gmd")
        self.assertEqual(reasons[314], "non-main-android-gmd")

    def test_prunes_android_sdk_filament_matc_and_firestore_emulator_tool_caches(self) -> None:
        caches = [
            # android-sdk-linux-* full on main: keep newest (352), prune older (351).
            _cache(
                351,
                "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v2",
                ref=MAIN_REF,
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                352,
                "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
            # android-sdk-linux-* slim on main: keep newest (354) separately from full, prune older (353).
            _cache(
                353,
                "android-sdk-linux-37.0-37.0.0-v2",
                ref=MAIN_REF,
                created_at="2026-12-20T01:00:00Z",
            ),
            _cache(
                354,
                "android-sdk-linux-37.0-37.0.0-v3",
                ref=MAIN_REF,
                created_at="2026-12-22T01:00:00Z",
            ),
            # Non-main android-sdk-linux-* (PR merge & feature branch) -> prune unconditionally (355, 356).
            _cache(
                355,
                "android-sdk-linux-37.0-37.0.0-v3",
                ref="refs/pull/5177/merge",
                created_at="2026-12-23T00:00:00Z",
            ),
            _cache(
                356,
                "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
                ref="refs/heads/feature/sdk-bump",
                created_at="2026-12-23T01:00:00Z",
            ),
            # filament-matc-linux-* on main: keep newest (362), prune older (361) and non-main (363, 364).
            _cache(
                361,
                "filament-matc-linux-1.69.0-aaaa1111-glibc-2.39",
                ref=MAIN_REF,
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                362,
                "filament-matc-linux-1.70.0-bbbb2222-glibc-2.39",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
            _cache(
                363,
                "filament-matc-linux-1.70.0-bbbb2222-glibc-2.39",
                ref="refs/pull/5177/merge",
                created_at="2026-12-23T00:00:00Z",
            ),
            _cache(
                364,
                "filament-matc-linux-1.71.0-cccc3333-glibc-2.39",
                ref="refs/heads/feature/filament-bump",
                created_at="2026-12-23T01:00:00Z",
            ),
            # firestore-emulator-* on main: keep newest (372), prune older (371) and non-main (373, 374).
            _cache(
                371,
                "firestore-emulator-v1.22.0-Linux-oldsha",
                ref=MAIN_REF,
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                372,
                "firestore-emulator-v1.23.0-Linux-05fc86a1",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
            _cache(
                373,
                "firestore-emulator-v1.23.0-Linux-05fc86a1",
                ref="refs/pull/5177/merge",
                created_at="2026-12-23T00:00:00Z",
            ),
            _cache(
                374,
                "firestore-emulator-v1.24.0-Linux-newsha",
                ref="refs/heads/feature/emulator-bump",
                created_at="2026-12-23T01:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {351, 353, 355, 356, 361, 363, 364, 371, 373, 374})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[351], "superseded-android-sdk:full")
        self.assertEqual(reasons[353], "superseded-android-sdk:slim")
        self.assertEqual(reasons[355], "non-main-android-sdk")
        self.assertEqual(reasons[356], "non-main-android-sdk")
        self.assertEqual(reasons[361], "superseded-filament-matc")
        self.assertEqual(reasons[363], "non-main-filament-matc")
        self.assertEqual(reasons[364], "non-main-filament-matc")
        self.assertEqual(reasons[371], "superseded-firestore-emulator")
        self.assertEqual(reasons[373], "non-main-firestore-emulator")
        self.assertEqual(reasons[374], "non-main-firestore-emulator")

    def test_prunes_legacy_filament_matc_cache_when_v2_main_baseline_exists(self) -> None:
        caches = [
            _cache(
                461,
                "filament-matc-linux-1.82.0-3812b82e-glibc-2.39",
                ref=MAIN_REF,
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                462,
                "filament-matc-linux-v2-1.82.0-3812b82e-glibc-2.39",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
            _cache(
                463,
                "filament-matc-linux-v2-1.82.0-3812b82e-glibc-2.39",
                ref="refs/pull/5177/merge",
                created_at="2026-12-23T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(
            reasons,
            {
                461: "superseded-filament-matc",
                463: "non-main-filament-matc",
            },
        )

    def test_prunes_all_35_pr_tool_caches_when_main_baselines_are_absent(self) -> None:
        # Simulate the 2026-12-27 eviction incident: zero refs/heads/main tool baselines
        # and 35 refs/pull/*/merge tool caches across all five prefixes.
        pr_tool_caches: list[dict] = []
        expected_reasons: dict[int, str] = {}
        next_id = 1000

        def add_pr_entries(count: int, key_template: str, reason: str, size_mib: int) -> None:
            nonlocal next_id
            for idx in range(count):
                cache_id = next_id
                next_id += 1
                pr_tool_caches.append(
                    _cache(
                        cache_id,
                        key_template,
                        ref=f"refs/pull/{5100 + idx}/merge",
                        created_at=f"2026-12-27T01:{idx:02d}:00Z",
                        size_in_bytes=size_mib * BYTES_PER_MIB,
                    )
                )
                expected_reasons[cache_id] = reason

        add_pr_entries(10, "android-sdk-linux-37.0-37.0.0-v3", "non-main-android-sdk", 115)
        add_pr_entries(
            5,
            "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
            "non-main-android-sdk",
            300,
        )
        add_pr_entries(
            15,
            "filament-matc-linux-1.70.0-bbbb2222-glibc-2.39",
            "non-main-filament-matc",
            66,
        )
        add_pr_entries(
            2,
            "firestore-emulator-v1.23.0-Linux-05fc86a1",
            "non-main-firestore-emulator",
            65,
        )
        add_pr_entries(
            2,
            "android-gmd-v5-Linux-api34-aosp-atd-x86_64-rev1",
            "non-main-android-gmd",
            544,
        )
        add_pr_entries(
            1,
            "ccache-bin-linux-x86_64-4.14.4-0bc8e7d2",
            "non-main-ccache-bin",
            2,
        )
        self.assertEqual(len(pr_tool_caches), 35)

        # Include an unrelated main baseline cache to ensure it is preserved.
        main_gradle_home = _cache(
            9999,
            "gradle-home-v2|Linux-X64|app-checks-canonical",
            ref=MAIN_REF,
            created_at="2026-12-27T00:00:00Z",
            size_in_bytes=100 * BYTES_PER_MIB,
        )

        candidates = select_caches_to_delete([*pr_tool_caches, main_gradle_home])
        self.assertEqual({c.cache_id for c in candidates}, set(expected_reasons.keys()))
        self.assertEqual({c.cache_id: c.reason for c in candidates}, expected_reasons)
        self.assertNotIn(9999, {c.cache_id for c in candidates})

    def test_extract_ccache_v2_scope_parses_valid_keys_and_rejects_malformed_keys(self) -> None:
        self.assertEqual(
            _extract_ccache_v2_scope("ccache-v2-Linux-app-build-ndk-28.2.13676358-deadbeef"),
            "Linux-app-build",
        )
        self.assertEqual(
            _extract_ccache_v2_scope(
                "ccache-v2-Linux-app-instrumentation-ndk-28.2.13676358-1234abcd"
            ),
            "Linux-app-instrumentation",
        )
        self.assertEqual(
            _extract_ccache_v2_scope(
                "ccache-v2-Linux-app-benchmark-arm64-ndk-29.0.123456-beta1-abcdef01"
            ),
            "Linux-app-benchmark-arm64",
        )
        for malformed in (
            "ccache-v1-Linux-app-build-ndk-28.2.13676358-deadbeef",
            "ccache-bin-linux-x86_64-4.14.4-0bc8e7d2",
            "ccache-v2-Linux-app-build-deadbeef",
            "ccache-v2-Linux-app-build-ndk-28.2.13676358",
            "ccache-v2-Linux-app-build-ndk-28.2.13676358-",
            "ccache-v2-Linux-app-build-ndk--deadbeef",
            "ccache-v2-ndk-28.2.13676358-deadbeef",
            "ccache-v2-Linux-ndk-28.2.13676358-deadbeef",
            "ccache-v2-Linux--ndk-28.2.13676358-deadbeef",
        ):
            with self.subTest(key=malformed):
                self.assertIsNone(_extract_ccache_v2_scope(malformed))

    def test_prunes_superseded_ccache_v2_caches_per_scope_and_pr_duplicates(self) -> None:
        caches = [
            # app-instrumentation on main: older C++ hash (401) superseded by newer hash (402).
            _cache(
                401,
                "ccache-v2-Linux-app-instrumentation-ndk-28.2.13676358-oldhash1",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                402,
                "ccache-v2-Linux-app-instrumentation-ndk-28.2.13676358-newhash2",
                created_at="2026-12-22T00:00:00Z",
            ),
            # app-build on main: NDK version bump groups under the same scope (403 pruned, 404 kept).
            _cache(
                403,
                "ccache-v2-Linux-app-build-ndk-27.2.12479018-samehash",
                created_at="2026-12-18T00:00:00Z",
            ),
            _cache(
                404,
                "ccache-v2-Linux-app-build-ndk-28.2.13676358-samehash",
                created_at="2026-12-22T00:00:00Z",
            ),
            # Distinct native scopes remain isolated and keep their newest entry (405, 406, 407).
            _cache(
                405,
                "ccache-v2-Linux-app-macrobenchmark-ndk-28.2.13676358-macrohash",
                created_at="2026-12-19T00:00:00Z",
            ),
            _cache(
                406,
                "ccache-v2-Linux-import-build-compile-ndk-28.2.13676358-importhash",
                created_at="2026-12-19T00:00:00Z",
            ),
            _cache(
                407,
                "ccache-v2-Linux-publish-release-ndk-28.2.13676358-pubhash",
                created_at="2026-12-19T00:00:00Z",
            ),
            # Exact-key PR duplicate of a main baseline -> prune (408).
            _cache(
                408,
                "ccache-v2-Linux-app-instrumentation-ndk-28.2.13676358-newhash2",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T01:00:00Z",
            ),
            # PR with a new C++ hash not on main -> preserve (409).
            _cache(
                409,
                "ccache-v2-Linux-app-instrumentation-ndk-28.2.13676358-prunique",
                ref="refs/pull/43/merge",
                created_at="2026-12-22T02:00:00Z",
            ),
            # Malformed ccache-v2-* keys on main and PR refs -> leave untouched (410, 411, 412).
            _cache(
                410,
                "ccache-v2-Linux-app-build-missing-ndk-segment",
                created_at="2026-12-10T00:00:00Z",
            ),
            _cache(
                411,
                "ccache-v2-Linux-app-build-ndk-28.2.13676358",
                created_at="2026-12-11T00:00:00Z",
            ),
            _cache(
                412,
                "ccache-v2-Linux-app-build-missing-ndk-segment",
                ref="refs/pull/44/merge",
                created_at="2026-12-12T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {401, 403, 408})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[401], "superseded-ccache-v2:Linux-app-instrumentation")
        self.assertEqual(reasons[403], "superseded-ccache-v2:Linux-app-build")
        self.assertEqual(reasons[408], "pr-duplicate-ccache-v2")

    def test_cli_deletes_candidates_and_tolerates_already_deleted_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            state = {
                "pages": [
                    {
                        "actions_caches": [
                            _cache(1, "gradle-home-v2|Linux-X64|app-checks-new", created_at="2026-12-22T02:00:00Z"),
                            _cache(2, "gradle-home-v2|Linux-X64|app-test-and-lint-zombie", created_at="2026-12-21T02:00:00Z"),
                            _cache(3, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", ref=MAIN_REF),
                            _cache(4, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", ref="refs/pull/99/merge"),
                        ]
                    }
                ],
                "fail_delete_ids": [4],
            }
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)

            # Dry-run should not invoke DELETE.
            dry_proc = subprocess.run(
                [sys.executable, str(Path(__file__).resolve().parent / "prune_actions_caches.py"), "--repo", "Kaleaon/Linkpoint-Android", "--dry-run"],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(dry_proc.returncode, 0, msg=dry_proc.stderr)
            self.assertIn("[dry-run] Would delete cache 2", dry_proc.stdout)
            after_dry = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(after_dry.get("deleted_ids", []), [])

            # Live run deletes 2 and gracefully skips 404 on 4.
            live_proc = subprocess.run(
                [sys.executable, str(Path(__file__).resolve().parent / "prune_actions_caches.py"), "--repo", "Kaleaon/Linkpoint-Android"],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(live_proc.returncode, 0, msg=live_proc.stderr)
            self.assertIn("Deleted cache 2", live_proc.stdout)
            self.assertIn("Skipping cache 4", live_proc.stdout)
            after_live = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(after_live.get("deleted_ids"), [2])

    def test_is_temurin_gradle_cache_key_matches_dependency_submission_keys(self) -> None:
        self.assertTrue(_is_temurin_gradle_cache_key("Linux-jdk21-temurin-gradle-abc123"))
        self.assertTrue(_is_temurin_gradle_cache_key("macOS-jdk17-temurin-gradle-v1-def456"))
        for non_matching in (
            "gradle-build-cache-v2-Linux-app-debug-abc",
            "Linux-jdk21-temurin-gradle-",
            "-temurin-gradle-abc123",
            "temurin-gradle-abc123",
            "android-sdk-linux-37.0-37.0.0",
        ):
            with self.subTest(key=non_matching):
                self.assertFalse(_is_temurin_gradle_cache_key(non_matching))

    def test_prunes_temurin_gradle_caches_and_respects_in_flight_buffer(self) -> None:
        now = datetime(2026, 12, 26, 15, 0, 0, tzinfo=timezone.utc)
        caches = [
            # Main temurin-gradle caches: keep newest (502), prune older (501).
            _cache(501, "Linux-jdk21-temurin-gradle-main-old", ref=MAIN_REF, created_at="2026-12-25T10:00:00Z"),
            _cache(502, "Linux-jdk21-temurin-gradle-main-new", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z"),
            # Non-main settled entries outside 15m safety buffer -> prune (503, 504, 505).
            _cache(
                503,
                "Linux-jdk21-temurin-gradle-branch-1",
                ref="refs/heads/stitch/feature-a",
                created_at="2026-12-26T14:00:00Z",
            ),
            _cache(
                504,
                "Linux-jdk21-temurin-gradle-pr-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-26T14:30:00Z",
            ),
            _cache(
                505,
                "macOS-jdk17-temurin-gradle-branch-2",
                ref="refs/heads/feature/other",
                created_at="2026-12-26T14:44:00Z",
            ),
            # Non-main in-flight entry within 15m safety buffer -> preserve (506).
            _cache(
                506,
                "Linux-jdk21-temurin-gradle-in-flight",
                ref="refs/heads/stitch/in-flight",
                created_at="2026-12-26T14:52:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches, now=now)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {501, 503, 504, 505})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[501], "superseded-main-temurin-gradle")
        self.assertEqual(reasons[503], "non-main-temurin-gradle")
        self.assertEqual(reasons[504], "non-main-temurin-gradle")
        self.assertEqual(reasons[505], "non-main-temurin-gradle")

    def test_prunes_non_main_feature_branch_gradle_build_caches_but_preserves_pr_and_main(self) -> None:
        caches = [
            _cache(601, "gradle-build-cache-v2-Linux-app-debug-main", ref=MAIN_REF, created_at="2026-12-26T01:00:00Z"),
            _cache(
                602,
                "gradle-build-cache-v2-Linux-app-debug-branch",
                ref="refs/heads/stitch/feature-branch",
                created_at="2026-12-26T02:00:00Z",
                size_in_bytes=782_259_417,
            ),
            _cache(
                603,
                "gradle-build-cache-v2-Linux-core-branch",
                ref="refs/heads/feature/stray",
                created_at="2026-12-26T02:30:00Z",
            ),
            # PR merge ref build cache must remain untouched by feature-branch pruning.
            _cache(
                604,
                "gradle-build-cache-v2-Linux-app-build-pr",
                ref="refs/pull/88/merge",
                created_at="2026-12-26T03:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {602, 603})
        self.assertTrue(all(c.reason == "non-main-branch-gradle-build-cache" for c in candidates))

    def test_2026_12_26_active_cache_snapshot_prunes_17_temurin_and_1_branch_build_cache_retaining_10_main(self) -> None:
        now = datetime(2026, 12, 26, 15, 0, 0, tzinfo=timezone.utc)
        # 17 non-main Linux-jdk21-temurin-gradle-* entries totaling 8,226,360,747 bytes.
        base_temurin_size = 8_226_360_747 // 17
        temurin_remainder = 8_226_360_747 - base_temurin_size * 17
        temurin_entries = [
            _cache(
                700 + i,
                f"Linux-jdk21-temurin-gradle-hash-{i:02d}",
                ref=f"refs/heads/stitch/branch-{i:02d}",
                created_at=f"2026-12-26T{i % 12:02d}:00:00Z",
                size_in_bytes=base_temurin_size + (temurin_remainder if i == 0 else 0),
            )
            for i in range(17)
        ]
        # 1 non-main gradle-build-cache-v2-Linux-app-debug-* entry (782,259,417 bytes).
        branch_build_entry = _cache(
            750,
            "gradle-build-cache-v2-Linux-app-debug-branch-abc",
            ref="refs/heads/stitch/branch-debug",
            created_at="2026-12-26T11:30:00Z",
            size_in_bytes=782_259_417,
        )
        # 10 refs/heads/main entries totaling the remaining 1,664,255,125 bytes.
        main_entries = [
            _cache(801, "Linux-jdk21-temurin-gradle-main-latest", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=480_000_000),
            _cache(802, "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3", ref=MAIN_REF, created_at="2026-12-20T00:00:00Z", size_in_bytes=300_000_000),
            _cache(803, "filament-matc-1.82.0-linux", ref=MAIN_REF, created_at="2026-12-20T00:00:00Z", size_in_bytes=50_000_000),
            _cache(804, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", ref=MAIN_REF, created_at="2026-12-20T00:00:00Z", size_in_bytes=120_000_000),
            _cache(805, "gradle-home-v2|Linux-X64|app-checks-canonical", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=100_000_000),
            _cache(806, "gradle-dependencies-v2-canonical", ref=MAIN_REF, created_at="2026-12-26T09:55:00Z", size_in_bytes=200_000_000),
            _cache(807, "gradle-build-cache-v2-Linux-core-latest", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=120_000_000),
            _cache(808, "gradle-config-cache-v5-Linux-app-checks-digest1", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=94_255_125),
            _cache(809, "ccache-v2-Linux-app-build-ndk-28.2.13676358-abcd", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=100_000_000),
            _cache(810, "ccache-bin-linux-x86_64-4.14.4-0bc8e7d2", ref=MAIN_REF, created_at="2026-12-20T00:00:00Z", size_in_bytes=100_000_000),
        ]
        snapshot = [*temurin_entries, branch_build_entry, *main_entries]
        self.assertEqual(len(snapshot), 28)
        self.assertEqual(sum(item["size_in_bytes"] for item in snapshot), 10_672_875_289)

        candidates = select_caches_to_delete(snapshot, now=now)
        deleted_ids = {c.cache_id for c in candidates}
        expected_deleted = {700 + i for i in range(17)} | {750}
        self.assertEqual(deleted_ids, expected_deleted)
        reasons = {c.cache_id: c.reason for c in candidates}
        for i in range(17):
            self.assertEqual(reasons[700 + i], "non-main-temurin-gradle")
        self.assertEqual(reasons[750], "non-main-branch-gradle-build-cache")
        for main_entry in main_entries:
            self.assertNotIn(main_entry["id"], deleted_ids)

    def test_budget_eviction_evicts_oldest_non_main_first_and_protects_main_baselines(self) -> None:
        self.assertEqual(DEFAULT_MAX_TOTAL_MIB, 7168)
        mib = BYTES_PER_MIB
        now = datetime(2026, 12, 26, 15, 0, 0, tzinfo=timezone.utc)
        # Protected refs/heads/main baseline caches totaling 5000 MiB.
        main_baselines = [
            _cache(901, "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3", ref=MAIN_REF, created_at="2026-12-01T00:00:00Z", size_in_bytes=1200 * mib),
            _cache(902, "filament-matc-1.82.0-linux", ref=MAIN_REF, created_at="2026-12-01T00:00:00Z", size_in_bytes=300 * mib),
            _cache(903, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", ref=MAIN_REF, created_at="2026-12-01T00:00:00Z", size_in_bytes=500 * mib),
            _cache(904, "gradle-home-v2|Linux-X64|app-checks-canonical", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=800 * mib),
            _cache(905, "gradle-build-cache-v2-Linux-app-build-active", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=900 * mib),
            _cache(906, "gradle-config-cache-v5-Linux-app-checks-activehash", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=600 * mib),
            _cache(907, "ccache-v2-Linux-app-build-ndk-28.2.13676358-active", ref=MAIN_REF, created_at="2026-12-26T10:00:00Z", size_in_bytes=700 * mib),
        ]
        # Synthetic unmanaged non-main caches totaling 3500 MiB (grand total = 8500 MiB > 7168 MiB).
        # Oldest activity: 911 (Dec 23), then 912 (Dec 24), then 913 (Dec 25), newest 914 (Dec 26).
        unmanaged_non_main = [
            _cache(
                911,
                "custom-unmanaged-cache-oldest",
                ref="refs/heads/stitch/old-branch",
                created_at="2026-12-23T01:00:00Z",
                last_accessed_at="2026-12-23T02:00:00Z",
                size_in_bytes=1000 * mib,
            ),
            _cache(
                912,
                "custom-unmanaged-cache-second",
                ref="refs/pull/101/merge",
                created_at="2026-12-22T01:00:00Z",
                last_accessed_at="2026-12-24T02:00:00Z",
                size_in_bytes=1000 * mib,
            ),
            _cache(
                913,
                "custom-unmanaged-cache-third",
                ref="refs/pull/102/merge",
                created_at="2026-12-25T01:00:00Z",
                last_accessed_at="2026-12-25T02:00:00Z",
                size_in_bytes=800 * mib,
            ),
            _cache(
                914,
                "custom-unmanaged-cache-newest",
                ref="refs/heads/stitch/active-branch",
                created_at="2026-12-26T14:00:00Z",
                last_accessed_at="2026-12-26T14:30:00Z",
                size_in_bytes=700 * mib,
            ),
        ]

        # Evicting 911 (1000 MiB) -> 7500 MiB (> 7168 MiB).
        # Evicting 912 (1000 MiB) -> 6500 MiB (<= 7168 MiB) -> stop!
        candidates = select_caches_to_delete([*main_baselines, *unmanaged_non_main], now=now)
        self.assertEqual({c.cache_id for c in candidates}, {911, 912})
        self.assertTrue(all(c.reason == "budget-eviction-non-main" for c in candidates))

        # Even if max_total_mib is below the protected main baseline size (e.g., 4000 MiB),
        # all non-main caches are evicted and all protected refs/heads/main baselines survive.
        strict_candidates = select_caches_to_delete(
            [*main_baselines, *unmanaged_non_main],
            max_total_mib=4000,
            now=now,
        )
        self.assertEqual({c.cache_id for c in strict_candidates}, {911, 912, 913, 914})
        for baseline in main_baselines:
            self.assertNotIn(baseline["id"], {c.cache_id for c in strict_candidates})

    def test_cli_supports_max_total_mib_flag(self) -> None:
        mib = BYTES_PER_MIB
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            state = {
                "pages": [
                    {
                        "actions_caches": [
                            _cache(1, "android-sdk-linux-37.0", ref=MAIN_REF, size_in_bytes=60 * mib),
                            _cache(2, "custom-non-main-old", ref="refs/heads/feature/a", created_at="2026-12-20T00:00:00Z", size_in_bytes=50 * mib),
                            _cache(3, "custom-non-main-new", ref="refs/heads/feature/b", created_at="2026-12-25T00:00:00Z", size_in_bytes=30 * mib),
                        ]
                    }
                ],
            }
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)

            proc = subprocess.run(
                [
                    sys.executable,
                    str(Path(__file__).resolve().parent / "prune_actions_caches.py"),
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--max-total-mib",
                    "100",
                ],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)
            self.assertIn("Deleted cache 2 (budget-eviction-non-main)", proc.stdout)
            after = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(after.get("deleted_ids"), [2])

    def test_evaluate_legacy_auto_submission_drift_covers_active_disabled_missing_and_threshold(self) -> None:
        self.assertEqual(
            LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
            "dynamic/dependency-graph/auto-submission",
        )
        self.assertEqual(DEFAULT_NON_MAIN_TEMURIN_DRIFT_MIB, 512)

        active_workflows = [
            {
                "id": 100,
                "name": "Dependency Submission",
                "path": ".github/workflows/dependency-submission.yml",
                "state": "active",
            },
            {
                "id": 469393159,
                "name": "Automatic Dependency Submission",
                "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                "state": "active",
            },
        ]
        active_report = evaluate_legacy_auto_submission_drift(active_workflows, [])
        self.assertTrue(active_report.workflow_found)
        self.assertEqual(active_report.workflow_id, 469393159)
        self.assertEqual(active_report.workflow_state, "active")
        self.assertTrue(active_report.workflow_active)
        self.assertFalse(active_report.temurin_threshold_exceeded)
        self.assertTrue(active_report.has_drift)
        msg = format_legacy_auto_submission_drift_message(active_report, fail_on_drift=True)
        self.assertIn("ERROR:", msg)
        self.assertIn(CUTOVER_RUNBOOK_PATH, msg)
        self.assertIn("469393159", msg)

        disabled_workflows = [
            {
                "id": 469393159,
                "name": "Automatic Dependency Submission",
                "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                "state": "disabled_manually",
            }
        ]
        disabled_report = evaluate_legacy_auto_submission_drift(disabled_workflows, [])
        self.assertTrue(disabled_report.workflow_found)
        self.assertFalse(disabled_report.workflow_active)
        self.assertFalse(disabled_report.has_drift)

        missing_report = evaluate_legacy_auto_submission_drift(
            [{"id": 100, "path": ".github/workflows/ci.yml", "state": "active"}],
            [],
        )
        self.assertFalse(missing_report.workflow_found)
        self.assertIsNone(missing_report.workflow_state)
        self.assertFalse(missing_report.workflow_active)
        self.assertFalse(missing_report.has_drift)

        # Threshold breach even when workflow is disabled:
        temurin_candidates = [
            PruneCandidate(
                cache_id=1,
                key="Linux-jdk21-temurin-gradle-a",
                ref="refs/heads/stitch/a",
                size_in_bytes=300 * BYTES_PER_MIB,
                reason="non-main-temurin-gradle",
            ),
            PruneCandidate(
                cache_id=2,
                key="Linux-jdk21-temurin-gradle-b",
                ref="refs/heads/stitch/b",
                size_in_bytes=300 * BYTES_PER_MIB,
                reason="non-main-temurin-gradle",
            ),
            # Unrelated reason must not count toward temurin threshold.
            PruneCandidate(
                cache_id=3,
                key="gradle-build-cache-v2-Linux-core-old",
                ref=MAIN_REF,
                size_in_bytes=900 * BYTES_PER_MIB,
                reason="superseded-gradle-build-cache:core",
            ),
        ]
        threshold_report = evaluate_legacy_auto_submission_drift(
            disabled_workflows,
            temurin_candidates,
            non_main_temurin_threshold_mib=512,
        )
        self.assertEqual(threshold_report.non_main_temurin_pruned_count, 2)
        self.assertEqual(threshold_report.non_main_temurin_pruned_bytes, 600 * BYTES_PER_MIB)
        self.assertTrue(threshold_report.temurin_threshold_exceeded)
        self.assertTrue(threshold_report.has_drift)

        exact_boundary_report = evaluate_legacy_auto_submission_drift(
            disabled_workflows,
            temurin_candidates,
            non_main_temurin_threshold_mib=600,
        )
        self.assertFalse(exact_boundary_report.temurin_threshold_exceeded)
        self.assertFalse(exact_boundary_report.has_drift)

    def test_cli_drift_check_prunes_before_failing_and_writes_step_summary(self) -> None:
        mib = BYTES_PER_MIB
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            script = str(Path(__file__).resolve().parent / "prune_actions_caches.py")

            def run_case(
                *,
                caches: list[dict],
                workflows: list[dict],
                extra_args: list[str],
            ) -> tuple[subprocess.CompletedProcess[str], dict, str]:
                state_file = tmpdir / "state.json"
                summary_file = tmpdir / "step_summary.md"
                if summary_file.exists():
                    summary_file.unlink()
                state = {
                    "pages": [{"actions_caches": caches}],
                    "workflow_pages": [{"workflows": workflows}],
                }
                state_file.write_text(json.dumps(state), encoding="utf-8")
                env = os.environ.copy()
                env["PATH"] = f"{bin_dir}:{env['PATH']}"
                env["FAKE_GH_STATE"] = str(state_file)
                env["GITHUB_STEP_SUMMARY"] = str(summary_file)
                proc = subprocess.run(
                    [sys.executable, script, "--repo", "Kaleaon/Linkpoint-Android", *extra_args],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                after = json.loads(state_file.read_text(encoding="utf-8"))
                summary = summary_file.read_text(encoding="utf-8") if summary_file.exists() else ""
                return proc, after, summary

            stale_caches = [
                _cache(
                    10,
                    "Linux-jdk21-temurin-gradle-branch-1",
                    ref="refs/heads/stitch/branch-1",
                    created_at="2026-12-20T00:00:00Z",
                    size_in_bytes=300 * mib,
                ),
                _cache(
                    11,
                    "Linux-jdk21-temurin-gradle-branch-2",
                    ref="refs/heads/stitch/branch-2",
                    created_at="2026-12-20T01:00:00Z",
                    size_in_bytes=300 * mib,
                ),
            ]
            active_wf = [
                {
                    "id": 469393159,
                    "name": "Automatic Dependency Submission",
                    "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                    "state": "active",
                }
            ]
            disabled_wf = [
                {
                    "id": 469393159,
                    "name": "Automatic Dependency Submission",
                    "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                    "state": "disabled_manually",
                }
            ]

            # 1. Active workflow + --check-legacy-auto-submission (warn-only): prunes and exits 0.
            proc, after, summary = run_case(
                caches=stale_caches,
                workflows=active_wf,
                extra_args=["--check-legacy-auto-submission"],
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)
            self.assertEqual(after.get("deleted_ids"), [10, 11])
            self.assertIn("WARNING:", proc.stderr)
            self.assertIn(CUTOVER_RUNBOOK_PATH, proc.stderr)
            self.assertIn("WARNING (drift detected)", summary)
            self.assertIn(CUTOVER_RUNBOOK_PATH, summary)

            # 2. Active workflow + --fail-on-legacy-auto-submission: MUST still prune BEFORE exiting 1.
            proc, after, summary = run_case(
                caches=stale_caches,
                workflows=active_wf,
                extra_args=["--check-legacy-auto-submission", "--fail-on-legacy-auto-submission"],
            )
            self.assertEqual(proc.returncode, 1)
            self.assertEqual(after.get("deleted_ids"), [10, 11])
            self.assertIn("ERROR:", proc.stderr)
            self.assertIn(CUTOVER_RUNBOOK_PATH, proc.stderr)
            self.assertIn("FAILED (drift detected)", summary)
            self.assertIn("dynamic/dependency-graph/auto-submission", summary)

            # 3. Dry-run with active workflow: never deletes, exits 0 for warn-only and 1 for fail.
            proc_dry_warn, after_dry_warn, _ = run_case(
                caches=stale_caches,
                workflows=active_wf,
                extra_args=["--dry-run", "--check-legacy-auto-submission"],
            )
            self.assertEqual(proc_dry_warn.returncode, 0)
            self.assertEqual(after_dry_warn.get("deleted_ids", []), [])
            self.assertIn("[dry-run] Would delete cache 10", proc_dry_warn.stdout)

            proc_dry_fail, after_dry_fail, _ = run_case(
                caches=stale_caches,
                workflows=active_wf,
                extra_args=["--dry-run", "--fail-on-legacy-auto-submission"],
            )
            self.assertEqual(proc_dry_fail.returncode, 1)
            self.assertEqual(after_dry_fail.get("deleted_ids", []), [])

            # 4. Disabled workflow + zero caches to prune: still runs drift check, writes OK summary, exits 0.
            proc_disabled, after_disabled, summary_disabled = run_case(
                caches=[],
                workflows=disabled_wf,
                extra_args=["--check-legacy-auto-submission", "--fail-on-legacy-auto-submission"],
            )
            self.assertEqual(proc_disabled.returncode, 0, msg=proc_disabled.stderr)
            self.assertIn("Legacy auto-submission drift check OK", proc_disabled.stdout)
            self.assertIn("disabled_manually", summary_disabled)
            self.assertIn("OK", summary_disabled)

            # 5. Missing workflow + zero caches to prune: exits 0.
            proc_missing, _, summary_missing = run_case(
                caches=[],
                workflows=[{"id": 1, "path": ".github/workflows/ci.yml", "state": "active"}],
                extra_args=["--check-legacy-auto-submission", "--fail-on-legacy-auto-submission"],
            )
            self.assertEqual(proc_missing.returncode, 0, msg=proc_missing.stderr)
            self.assertIn("not found", summary_missing)

            # 6. Disabled workflow + temurin pruned bytes exceeding threshold: prunes first, then exits 1.
            proc_thresh, after_thresh, summary_thresh = run_case(
                caches=stale_caches,
                workflows=disabled_wf,
                extra_args=[
                    "--check-legacy-auto-submission",
                    "--fail-on-legacy-auto-submission",
                    "--non-main-temurin-drift-mib",
                    "512",
                ],
            )
            self.assertEqual(proc_thresh.returncode, 1)
            self.assertEqual(after_thresh.get("deleted_ids"), [10, 11])
            self.assertIn("exceeds threshold 512 MiB", proc_thresh.stderr)
            self.assertIn("FAILED (drift detected)", summary_thresh)

    def test_prune_actions_caches_workflow_wires_legacy_auto_submission_drift_check(self) -> None:
        workflow_path = (
            Path(__file__).resolve().parents[2]
            / ".github"
            / "workflows"
            / "prune-actions-caches.yml"
        )
        content = workflow_path.read_text(encoding="utf-8")
        self.assertIn("cron: '15 * * * *'", content)
        self.assertIn(
            "if: github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')",
            content,
        )
        ci_workflow_path = (
            Path(__file__).resolve().parents[2]
            / ".github"
            / "workflows"
            / "ci.yml"
        )
        ci_content = ci_workflow_path.read_text(encoding="utf-8")
        self.assertIn("group: ci-main-static-guardrails-${{ github.ref }}", ci_content)
        self.assertNotIn("ci-main-static-guardrails-${{ github.run_id }}", ci_content)
        self.assertIn(
            "STRICT_LEGACY_DRIFT_CHECK: ${{ vars.STRICT_LEGACY_DRIFT_CHECK == 'true' && 'true' || 'false' }}",
            content,
        )
        self.assertIn(
            'python3 tools/ci/prune_actions_caches.py --repo "${GITHUB_REPOSITORY}" --dry-run --check-legacy-auto-submission',
            content,
        )
        self.assertIn(
            'python3 tools/ci/prune_actions_caches.py --repo "${GITHUB_REPOSITORY}" --check-legacy-auto-submission --fail-on-legacy-auto-submission',
            content,
        )
        self.assertIn('elif [ "${STRICT_LEGACY_DRIFT_CHECK}" = "true" ]; then', content)
        self.assertIn(
            '\n            python3 tools/ci/prune_actions_caches.py --repo "${GITHUB_REPOSITORY}" --check-legacy-auto-submission\n',
            content,
        )

        # Verify default (non-strict) mode prunes caches and exits 0 with drift warning in GITHUB_STEP_SUMMARY.
        mib = BYTES_PER_MIB
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            summary_file = tmpdir / "summary.md"
            state = {
                "pages": [
                    {
                        "actions_caches": [
                            _cache(
                                31,
                                "Linux-jdk21-temurin-gradle-branch-nonstrict",
                                ref="refs/pull/777/merge",
                                created_at="2026-12-20T00:00:00Z",
                                size_in_bytes=120 * mib,
                            )
                        ]
                    }
                ],
                "workflow_pages": [
                    {
                        "workflows": [
                            {
                                "id": 469393159,
                                "name": "Automatic Dependency Submission",
                                "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                                "state": "active",
                            }
                        ]
                    }
                ],
            }
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)
            env["GITHUB_STEP_SUMMARY"] = str(summary_file)

            proc = subprocess.run(
                [
                    sys.executable,
                    str(Path(__file__).resolve().parent / "prune_actions_caches.py"),
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--check-legacy-auto-submission",
                ],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)
            after = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(after.get("deleted_ids"), [31])
            summary = summary_file.read_text(encoding="utf-8")
            self.assertIn(LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH, summary)
            self.assertIn("WARNING", summary)


    def test_dual_dynamic_workflow_drift_and_queue_saturation_telemetry(self) -> None:
        self.assertEqual(
            MONITORED_DYNAMIC_WORKFLOW_PATHS,
            (
                LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH,
            ),
        )
        self.assertEqual(DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD, 10)

        # CodeQL Default Setup active while auto-submission is disabled -> still flags drift!
        workflows_codeql_only = [
            {
                "id": 469393159,
                "name": "Automatic Dependency Submission",
                "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                "state": "disabled_manually",
            },
            {
                "id": 999000111,
                "name": "CodeQL",
                "path": LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH,
                "state": "active",
            },
        ]
        queued_runs = [
            *[{"id": i, "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH} for i in range(1, 8)],
            *[{"id": i, "path": LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH} for i in range(8, 13)],
            {"id": 99, "path": ".github/workflows/ci.yml"},
        ]
        in_progress_runs = [
            {"id": 200, "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH},
            {"id": 201, "path": ".github/workflows/pr-audit.yml"},
        ]
        queue_snapshot = summarize_dynamic_workflow_runs(
            queued_runs,
            in_progress_runs,
            warning_threshold=10,
        )
        self.assertEqual(queue_snapshot.total_queued, 13)
        self.assertEqual(queue_snapshot.dynamic_queued, 12)
        self.assertEqual(queue_snapshot.total_in_progress, 2)
        self.assertEqual(queue_snapshot.dynamic_in_progress, 1)
        self.assertTrue(queue_snapshot.queue_saturated)

        report = evaluate_legacy_auto_submission_drift(
            workflows_codeql_only,
            [],
            queue_snapshot=queue_snapshot,
        )
        self.assertFalse(report.workflow_active)
        self.assertTrue(report.any_workflow_active)
        self.assertTrue(report.has_drift)
        self.assertEqual(len(report.monitored_workflows), 2)
        self.assertEqual(
            [wf.workflow_path for wf in report.active_workflows],
            [LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH],
        )

        msg = format_legacy_auto_submission_drift_message(report, fail_on_drift=True)
        self.assertIn("ERROR:", msg)
        self.assertIn(LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH, msg)
        self.assertIn("WARNING: Queued dynamic/* workflow runs (12 of 13 total)", msg)
        self.assertIn(DRAIN_WORKFLOW_PATH, msg)

        summary = format_step_summary_markdown(
            deleted=2,
            freed_bytes=100 * BYTES_PER_MIB,
            dry_run=False,
            drift_report=report,
            fail_on_drift=True,
        )
        self.assertIn(LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH, summary)
        self.assertIn(LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH, summary)
        self.assertIn("Queued `dynamic/*` runs: **12** of **13** total", summary)
        self.assertIn("> **WARNING**: **12** queued `dynamic/*` workflow run(s)", summary)
        self.assertIn(CUTOVER_RUNBOOK_PATH, summary)

    def test_cli_prunes_before_codeql_drift_failure_and_fails_open_on_runs_api_error(self) -> None:
        mib = BYTES_PER_MIB
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            summary_file = tmpdir / "summary.md"
            state = {
                "pages": [
                    {
                        "actions_caches": [
                            _cache(
                                21,
                                "Linux-jdk21-temurin-gradle-branch-codeql",
                                ref="refs/heads/stitch/test",
                                created_at="2026-12-20T00:00:00Z",
                                size_in_bytes=100 * mib,
                            )
                        ]
                    }
                ],
                "workflow_pages": [
                    {
                        "workflows": [
                            {
                                "id": 469393159,
                                "name": "Automatic Dependency Submission",
                                "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
                                "state": "disabled_manually",
                            },
                            {
                                "id": 999000111,
                                "name": "CodeQL",
                                "path": LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH,
                                "state": "active",
                            },
                        ]
                    }
                ],
                "fail_runs_api": True,
            }
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)
            env["GITHUB_STEP_SUMMARY"] = str(summary_file)

            proc = subprocess.run(
                [
                    sys.executable,
                    str(Path(__file__).resolve().parent / "prune_actions_caches.py"),
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--check-legacy-auto-submission",
                    "--fail-on-legacy-auto-submission",
                ],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1)
            after = json.loads(state_file.read_text(encoding="utf-8"))
            # Cache pruning MUST have completed before drift check failed.
            self.assertEqual(after.get("deleted_ids"), [21])
            summary = summary_file.read_text(encoding="utf-8")
            self.assertIn(LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH, summary)
            self.assertIn("unavailable (fail-open)", summary)

    def test_post_cutover_reclaims_21_non_main_temurin_caches_and_protects_main_baseline(self) -> None:
        now = datetime(2026, 12, 28, 21, 30, 0, tzinfo=timezone.utc)
        mib = BYTES_PER_MIB

        # Reproduce the 9.98 GiB non-main temurin-gradle bloat alongside protected main baselines.
        non_main_temurin = [
            _cache(
                100 + idx,
                f"Linux-jdk21-temurin-gradle-branch-{idx}",
                ref=f"refs/pull/{1000 + idx}/merge",
                created_at="2026-12-28T18:00:00Z",
                size_in_bytes=int(486 * mib),
            )
            for idx in range(21)
        ]
        main_baselines = [
            _cache(
                1,
                "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
                ref=MAIN_REF,
                created_at="2026-12-20T00:00:00Z",
                size_in_bytes=1200 * mib,
            ),
            _cache(
                2,
                "gradle-home-v2|Linux-X64|app-checks-canonical",
                ref=MAIN_REF,
                created_at="2026-12-28T01:00:00Z",
                size_in_bytes=600 * mib,
            ),
        ]
        caches = [*main_baselines, *non_main_temurin]

        candidates = select_caches_to_delete(
            caches,
            max_total_mib=DEFAULT_MAX_TOTAL_MIB,
            temurin_in_flight_buffer_minutes=0,
            now=now,
        )
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {100 + idx for idx in range(21)})
        self.assertNotIn(1, deleted_ids)
        self.assertNotIn(2, deleted_ids)
        self.assertTrue(all(c.reason == "non-main-temurin-gradle" for c in candidates))

        surviving_bytes = sum(
            item["size_in_bytes"] for item in caches if item["id"] not in deleted_ids
        )
        self.assertLess(surviving_bytes, DEFAULT_MAX_TOTAL_MIB * mib)

        # Post-cutover clean state: both dynamic workflows disabled, 0 queued/in-progress dynamic runs, 0 pruned temurin.
        clean_workflows = [
            {"id": 469393159, "path": LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH, "state": "disabled_manually"},
            {"id": 469392646, "path": LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH, "state": "disabled_manually"},
        ]
        clean_queue = summarize_dynamic_workflow_runs(
            [{"id": 500, "path": ".github/workflows/ci.yml"}],
            [{"id": 501, "path": ".github/workflows/ci.yml"}],
            warning_threshold=DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD,
        )
        self.assertEqual(clean_queue.dynamic_queued, 0)
        self.assertEqual(clean_queue.dynamic_in_progress, 0)
        self.assertFalse(clean_queue.queue_saturated)

        clean_report = evaluate_legacy_auto_submission_drift(
            clean_workflows,
            [],
            queue_snapshot=clean_queue,
        )
        self.assertFalse(clean_report.any_workflow_active)
        self.assertFalse(clean_report.has_drift)

    def test_cli_fetches_completed_main_runs_and_rejects_failed_canonical_anchor(self) -> None:
        mib = BYTES_PER_MIB
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            state = {
                "pages": [
                    {
                        "actions_caches": [
                            _cache(100, "gradle-home-v2|Linux-X64|app-checks-good", created_at="2027-01-01T18:00:00Z", size_in_bytes=24 * mib),
                            _cache(101, "gradle-dependencies-v2-good", created_at="2027-01-01T17:59:50Z", size_in_bytes=1020 * mib),
                            _cache(102, "gradle-transforms-v2-good", created_at="2027-01-01T17:59:55Z", size_in_bytes=1965 * mib),
                            _cache(200, "gradle-home-v2|Linux-X64|app-checks-failed", created_at="2027-01-01T22:15:22Z", size_in_bytes=24 * mib),
                            _cache(201, "gradle-dependencies-v2-failed", created_at="2027-01-01T22:15:18Z", size_in_bytes=1000 * mib),
                            _cache(202, "gradle-transforms-v2-failed", created_at="2027-01-01T22:15:20Z", size_in_bytes=1500 * mib),
                        ]
                    }
                ],
                "completed_runs": [
                    {
                        "id": 53200000001,
                        "path": ".github/workflows/ci.yml",
                        "status": "completed",
                        "conclusion": "success",
                        "run_started_at": "2027-01-01T17:30:00Z",
                        "updated_at": "2027-01-01T18:01:00Z",
                    },
                    {
                        "id": 53204679412,
                        "path": ".github/workflows/ci.yml",
                        "status": "completed",
                        "conclusion": "failure",
                        "run_started_at": "2027-01-01T21:55:00Z",
                        "updated_at": "2027-01-01T22:15:30Z",
                    },
                ],
            }
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)

            proc = subprocess.run(
                [
                    sys.executable,
                    str(Path(__file__).resolve().parent / "prune_actions_caches.py"),
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                ],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)
            after = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(sorted(after.get("deleted_ids", [])), [200, 201, 202])


if __name__ == "__main__":
    unittest.main()
