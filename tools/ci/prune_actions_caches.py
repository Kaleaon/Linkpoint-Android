#!/usr/bin/env python3
"""Plan and execute GitHub Actions cache pruning for Linkpoint-Android.

Prunes superseded caches so active repository cache usage stays well below the
10 GiB GitHub Actions quota and never evicts the Android SDK/NDK cache:

1. ``gradle-build-cache-v2-``:
   - on ``refs/heads/main``, retain only the newest entry per canonical scope
     (``core``, ``android-spotless``, ``lib-debug``, ``app-debug``, ``app-release``,
     ``app-lint-debug``, ``lib-lint-debug``, ``app-lint-release``, ``lib-lint-release``,
     ``app-build``, ``wear-test``)
     and delete all legacy/non-canonical scopes;
   - on non-PR feature branches (``refs/heads/*`` where ``ref != refs/heads/main``),
     delete unconditionally so stray branch build caches do not linger.
2. ``gradle-home-v2`` on ``refs/heads/main``: retain only the single newest
   snapshot from the canonical ``setup-gradle`` writer (``app-checks``) and
   delete older canonical snapshots plus all non-canonical/legacy job scopes
   (such as ``app-compile-debug``, ``app-build``, ``app-test-and-lint``,
   ``app-lint-debug``, ``app-macrobenchmark``, ``core-and-mockgrid``,
   ``wear-test-and-lint``, and ``opensim-live-gate``).
3. ``setup-gradle`` sub-caches on ``refs/heads/main``
   (``gradle-dependencies-v2-``, ``gradle-transforms-v2-``,
   ``gradle-kotlin-dsl-v2-``, ``gradle-groovy-dsl-v2-``,
   ``gradle-instrumented-jars-v2-``, ``gradle-generated-gradle-jars-v2-``):
   when a canonical ``gradle-home-v2`` anchor exists on ``main``, delete:
   - entries whose latest activity timestamp
     (``max(created_at, last_accessed_at)``) is older than the canonical save
     window;
   - post-anchor orphan entries created more than ``save_window_minutes`` after
     ``latest_canonical_home.created_at`` (respecting an in-flight safety buffer
     so active canonical ``app-checks`` runs are not interrupted);
   - older-accessed duplicate entries sharing a sub-cache prefix once outside
     the in-flight safety buffer (retaining the entry with the newest
     ``last_activity_at``, and skipping duplicate pruning for a prefix while
     that newest-activity entry is an in-flight post-anchor sub-cache).
4. ``opensim-dist-*`` duplicates on ``refs/pull/*/merge``: delete PR-scoped
   copies whenever a ``refs/heads/main`` baseline exists for the same key (and
   keep only the newest ``refs/heads/main`` copy if duplicates exist).
5. Gradle configuration caches:
   - Run-suffixed ``gradle-config-cache-v5-Linux-<scope>-<hash>-<run_id>-<attempt>``
     and unsuffixed ``gradle-config-cache-v5-Linux-<scope>-<hash>`` caches on
     ``refs/heads/main``: group by ``<scope>``, retain only the newest entry per
     scope, and delete older entries.
   - PR-branch ``gradle-config-cache-v5-Linux-<scope>-*``, legacy
     ``gradle-config-cache-v4-Linux-<scope>-*``, and legacy
     ``gradle-config-cache-v3-Linux-<scope>-*`` caches on ``refs/pull/*/merge``:
     delete unconditionally now that all configuration-cache saves are
     restricted to non-PR runs.
   - Legacy ``gradle-config-cache-v4-Linux-*``, ``gradle-config-cache-v3-Linux-*``,
     and ``gradle-config-cache-v2-Linux-*`` entries on ``refs/heads/main``:
     delete unconditionally (all workflows now use ``v5`` caches with
     co-packaged ``build-logic/.gradle``, ``build-logic/build``,
     ``GRADLE_ENCRYPTION_KEY`` alignment, and task-signature hashes).
6. Shared tool caches (``android-sdk-linux-*``, ``filament-matc-linux-*``,
   ``firestore-emulator-*``, ``ccache-bin-*``, and ``android-gmd-*``):
   - for ``android-sdk-linux-*`` on ``refs/heads/main``, retain the newest
     ``slim`` baseline and newest ``full`` (``-ndk-``) baseline separately and
     delete superseded entries;
   - for ``filament-matc-linux-*``, ``firestore-emulator-*``, ``ccache-bin-*``,
     and ``android-gmd-*`` on ``refs/heads/main``, retain only the newest entry
     per prefix and delete superseded entries (for example after ``Filament``,
     ``Firestore``, ``ccache``, AGP, or system-image revision bumps);
   - on any non-``main`` ref (including ``refs/pull/*/merge`` and feature
     branches), delete all entries for these five prefixes unconditionally even
     when a ``refs/heads/main`` baseline is absent.
7. Scoped ``ccache-v2-*`` compiler caches
   (``ccache-v2-<os>-<scope>-ndk-<ndk_version>-<hash>``):
   - on ``refs/heads/main``, group valid entries by ``<os>-<scope>``, retain
     only the newest entry per scope, and delete superseded snapshots (across
     both C++ source hash changes and NDK version bumps);
   - on ``refs/pull/*/merge``, delete exact-key duplicates whenever a valid
     exact-key ``refs/heads/main`` baseline exists;
   - leave malformed ``ccache-v2-*`` keys untouched.
8. OpenSim big OAR caches (``opensim-big-oar-*``):
   - on ``refs/heads/main``, retain only the single newest entry (ordered by
     ``(created_at, cache_id)``) and delete older entries;
   - on any non-``main`` ref, delete unconditionally because non-``main`` OAR
     cache saves are disallowed.
9. Automatic dependency submission Gradle caches (``*-temurin-gradle-*``,
   including ``Linux-jdk21-temurin-gradle-*``):
   - on ``refs/heads/main``, retain at most the single newest entry (ordered by
     ``(created_at, cache_id)``) and delete older entries;
   - on any non-``main`` ref, delete entries outside the short in-flight safety
     buffer (default 15 minutes).
10. Total cache budget enforcement (``--max-total-mib``, default ``7168`` MiB):
   - if projected surviving cache storage still exceeds the configured budget,
     evict remaining non-``main`` caches oldest-activity-first until projected
     usage fits within the budget, without ever deleting ``refs/heads/main``
     baseline caches.
11. Legacy Automatic Dependency Submission drift check
    (``--check-legacy-auto-submission`` / ``--fail-on-legacy-auto-submission``):
   - always runs *after* cache pruning finishes so active drift never blocks
     emergency cache cleanup;
   - queries ``repos/<owner>/<repo>/actions/workflows`` for
     ``dynamic/dependency-graph/auto-submission`` in state ``active`` and checks
     whether pruned ``non-main-temurin-gradle`` caches exceed
     ``--non-main-temurin-drift-mib`` (default ``512`` MiB);
   - prints remediation instructions referencing
     ``docs/CI-DEFAULT-SETUP-CUTOVER.md``, writes a concise Markdown summary to
     ``GITHUB_STEP_SUMMARY`` (or ``--step-summary-file``) when set, and exits
     non-zero when ``--fail-on-legacy-auto-submission`` is enabled and drift is
     detected.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from typing import Iterable, Sequence

MAIN_REF = "refs/heads/main"
BRANCH_REF_PREFIX = "refs/heads/"
PR_MERGE_REF_RE = re.compile(r"^refs/pull/\d+/merge$")
BYTES_PER_MIB = 1024 * 1024

BUILD_CACHE_V2_PREFIX = "gradle-build-cache-v2-"
CANONICAL_BUILD_CACHE_PREFIXES: dict[str, str] = {
    "gradle-build-cache-v2-Linux-core-": "core",
    "gradle-build-cache-v2-Linux-android-spotless-": "android-spotless",
    "gradle-build-cache-v2-Linux-lib-debug-": "lib-debug",
    "gradle-build-cache-v2-Linux-app-debug-": "app-debug",
    "gradle-build-cache-v2-Linux-app-release-": "app-release",
    "gradle-build-cache-v2-Linux-app-lint-debug-": "app-lint-debug",
    "gradle-build-cache-v2-Linux-lib-lint-debug-": "lib-lint-debug",
    "gradle-build-cache-v2-Linux-app-lint-release-": "app-lint-release",
    "gradle-build-cache-v2-Linux-lib-lint-release-": "lib-lint-release",
    "gradle-build-cache-v2-Linux-app-build-": "app-build",
    "gradle-build-cache-v2-Linux-wear-test-": "wear-test",
}

CANONICAL_SETUP_GRADLE_JOBS: tuple[str, ...] = ("app-checks",)
CANONICAL_SETUP_GRADLE_JOB = "app-checks"
CANONICAL_JOB_WORKFLOW_PATHS: dict[str, tuple[str, ...]] = {
    "app-checks": (".github/workflows/ci.yml", ".github/workflows/publish.yml"),
    "warm-app-debug": (".github/workflows/warm-lint-caches.yml",),
}

SETUP_GRADLE_SUBCACHE_PREFIXES: tuple[str, ...] = (
    "gradle-dependencies-v2-",
    "gradle-transforms-v2-",
    "gradle-kotlin-dsl-v2-",
    "gradle-groovy-dsl-v2-",
    "gradle-instrumented-jars-v2-",
    "gradle-generated-gradle-jars-v2-",
)
REQUIRED_CANONICAL_SUBCACHE_PREFIXES: tuple[str, ...] = (
    "gradle-dependencies-v2-",
    "gradle-transforms-v2-",
)
DEFAULT_MIN_CANONICAL_SUBCACHE_MIB = 256
DEFAULT_MIN_CANONICAL_SUBCACHE_RATIO = 0.25
FAILED_WORKFLOW_CONCLUSIONS: frozenset[str] = frozenset(
    {"failure", "timed_out", "cancelled", "startup_failure", "action_required"}
)

OPENSIM_DIST_PREFIX = "opensim-dist-"
OPENSIM_BIG_OAR_PREFIX = "opensim-big-oar-"
ANDROID_SDK_PREFIX = "android-sdk-linux-"
FILAMENT_MATC_PREFIX = "filament-matc-linux-"
FIRESTORE_EMULATOR_PREFIX = "firestore-emulator-"
CCACHE_BIN_PREFIX = "ccache-bin-"
CCACHE_V2_PREFIX = "ccache-v2-"
ANDROID_GMD_PREFIX = "android-gmd-"
CONFIG_CACHE_V2_PREFIX = "gradle-config-cache-v2-Linux-"
CONFIG_CACHE_V3_PREFIX = "gradle-config-cache-v3-Linux-"
CONFIG_CACHE_V4_PREFIX = "gradle-config-cache-v4-Linux-"
CONFIG_CACHE_V5_PREFIX = "gradle-config-cache-v5-Linux-"
APP_BUILD_CONFIG_CACHE_V3_PREFIX = "gradle-config-cache-v3-Linux-app-build-"
TEMURIN_GRADLE_MARKER = "-temurin-gradle-"
DEFAULT_SAVE_WINDOW_MINUTES = 60
DEFAULT_IN_FLIGHT_BUFFER_MINUTES = 60
DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES = 15
DEFAULT_MAX_TOTAL_MIB = 7168
LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH = "dynamic/dependency-graph/auto-submission"
LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH = "dynamic/github-code-scanning/codeql"
MONITORED_DYNAMIC_WORKFLOW_PATHS: tuple[str, ...] = (
    LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
    LEGACY_CODEQL_DEFAULT_SETUP_WORKFLOW_PATH,
)
DYNAMIC_WORKFLOW_PATH_PREFIX = "dynamic/"
CUTOVER_RUNBOOK_PATH = "docs/CI-DEFAULT-SETUP-CUTOVER.md"
DRAIN_WORKFLOW_PATH = ".github/workflows/drain-dynamic-runs.yml"
DEFAULT_NON_MAIN_TEMURIN_DRIFT_MIB = 512
DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD = 10


@dataclass(frozen=True)
class CacheEntry:
    cache_id: int
    key: str
    ref: str
    size_in_bytes: int
    created_at: datetime
    last_accessed_at: datetime | None

    @property
    def last_activity_at(self) -> datetime:
        if self.last_accessed_at is None:
            return self.created_at
        return max(self.created_at, self.last_accessed_at)


@dataclass(frozen=True)
class PruneCandidate:
    cache_id: int
    key: str
    ref: str
    size_in_bytes: int
    reason: str


@dataclass(frozen=True)
class DynamicWorkflowStatus:
    workflow_path: str
    workflow_found: bool
    workflow_id: int | None
    workflow_name: str | None
    workflow_state: str | None
    workflow_active: bool


@dataclass(frozen=True)
class DynamicQueueSnapshot:
    total_queued: int
    dynamic_queued: int
    total_in_progress: int
    dynamic_in_progress: int
    dynamic_queued_by_path: tuple[tuple[str, int], ...] = ()
    warning_threshold: int = DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD
    error: str | None = None

    @property
    def queue_saturated(self) -> bool:
        return self.error is None and self.dynamic_queued > self.warning_threshold


@dataclass(frozen=True)
class LegacyAutoSubmissionDriftReport:
    workflow_path: str
    workflow_found: bool
    workflow_id: int | None
    workflow_name: str | None
    workflow_state: str | None
    workflow_active: bool
    non_main_temurin_pruned_count: int
    non_main_temurin_pruned_bytes: int
    non_main_temurin_threshold_mib: int
    temurin_threshold_exceeded: bool
    monitored_workflows: tuple[DynamicWorkflowStatus, ...] = ()
    queue_snapshot: DynamicQueueSnapshot | None = None

    @property
    def non_main_temurin_pruned_mib(self) -> float:
        return self.non_main_temurin_pruned_bytes / BYTES_PER_MIB

    @property
    def active_workflows(self) -> tuple[DynamicWorkflowStatus, ...]:
        if self.monitored_workflows:
            return tuple(wf for wf in self.monitored_workflows if wf.workflow_active)
        if self.workflow_active:
            return (
                DynamicWorkflowStatus(
                    workflow_path=self.workflow_path,
                    workflow_found=self.workflow_found,
                    workflow_id=self.workflow_id,
                    workflow_name=self.workflow_name,
                    workflow_state=self.workflow_state,
                    workflow_active=self.workflow_active,
                ),
            )
        return ()

    @property
    def any_workflow_active(self) -> bool:
        return self.workflow_active or any(
            wf.workflow_active for wf in self.monitored_workflows
        )

    @property
    def queue_saturated(self) -> bool:
        return self.queue_snapshot is not None and self.queue_snapshot.queue_saturated

    @property
    def has_drift(self) -> bool:
        return self.any_workflow_active or self.temurin_threshold_exceeded


def _parse_iso_timestamp(raw: str | None) -> datetime | None:
    if not raw or not isinstance(raw, str):
        return None
    normalized = raw.strip()
    if not normalized:
        return None
    if normalized.endswith("Z"):
        normalized = normalized[:-1] + "+00:00"
    dt = datetime.fromisoformat(normalized)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def parse_cache_entries(raw_caches: Iterable[dict]) -> list[CacheEntry]:
    entries: list[CacheEntry] = []
    for item in raw_caches:
        if not isinstance(item, dict):
            continue
        cache_id = item.get("id")
        key = item.get("key")
        ref = item.get("ref") or ""
        created_at = _parse_iso_timestamp(item.get("created_at"))
        if cache_id is None or not isinstance(key, str) or created_at is None:
            continue
        entries.append(
            CacheEntry(
                cache_id=int(cache_id),
                key=key,
                ref=str(ref),
                size_in_bytes=int(item.get("size_in_bytes") or 0),
                created_at=created_at,
                last_accessed_at=_parse_iso_timestamp(item.get("last_accessed_at")),
            )
        )
    return entries


def _classify_build_cache_scope(key: str) -> str:
    for prefix, scope in CANONICAL_BUILD_CACHE_PREFIXES.items():
        if key.startswith(prefix):
            return scope
    return "legacy"


def _normalize_canonical_jobs(
    canonical_jobs: Iterable[str] | str,
) -> tuple[str, ...]:
    if isinstance(canonical_jobs, str):
        raw_jobs: Iterable[str] = (canonical_jobs,)
    else:
        raw_jobs = canonical_jobs
    normalized: list[str] = []
    for item in raw_jobs:
        for token in str(item).split(","):
            job = token.strip()
            if job and job not in normalized:
                normalized.append(job)
    return tuple(normalized)


def _match_canonical_gradle_home_job(
    key: str,
    canonical_jobs: Iterable[str] | str = CANONICAL_SETUP_GRADLE_JOBS,
) -> str | None:
    parts = key.split("|")
    if len(parts) < 3 or parts[0] != "gradle-home-v2":
        return None
    job_segment = parts[2]
    for canonical_job in _normalize_canonical_jobs(canonical_jobs):
        if (
            job_segment == canonical_job
            or job_segment.startswith(f"{canonical_job}-")
            or job_segment.startswith(f"{canonical_job}[")
        ):
            return canonical_job
    return None


def _is_gradle_home_key(key: str) -> bool:
    return key == "gradle-home-v2" or key.startswith("gradle-home-v2|") or key.startswith("gradle-home-v2-")


def _match_setup_gradle_subcache_prefix(key: str) -> str | None:
    for prefix in SETUP_GRADLE_SUBCACHE_PREFIXES:
        if key.startswith(prefix):
            return prefix
    return None


def _extract_versioned_config_cache_scope(key: str, prefix: str) -> str | None:
    if not key.startswith(prefix):
        return None
    suffix = key[len(prefix) :]
    # Support suffixed keys (<scope>-<hash>-<run_id|sha>-<attempt>)
    # alongside content-addressed unsuffixed keys (<scope>-<hash>).
    suffixed_parts = suffix.rsplit("-", 3)
    if (
        len(suffixed_parts) == 4
        and all(suffixed_parts)
        and suffixed_parts[3].isdigit()
        and len(suffixed_parts[3]) <= 4
    ):
        return suffixed_parts[0]
    unsuffixed_parts = suffix.rsplit("-", 1)
    if len(unsuffixed_parts) == 2 and all(unsuffixed_parts):
        return unsuffixed_parts[0]
    return None


def _extract_v3_config_cache_scope(key: str) -> str | None:
    return _extract_versioned_config_cache_scope(key, CONFIG_CACHE_V3_PREFIX)


def _extract_v4_config_cache_scope(key: str) -> str | None:
    return _extract_versioned_config_cache_scope(key, CONFIG_CACHE_V4_PREFIX)


def _extract_v5_config_cache_scope(key: str) -> str | None:
    return _extract_versioned_config_cache_scope(key, CONFIG_CACHE_V5_PREFIX)


def _extract_ccache_v2_scope(key: str) -> str | None:
    if not key.startswith(CCACHE_V2_PREFIX):
        return None
    suffix = key[len(CCACHE_V2_PREFIX) :]
    scope, sep, remainder = suffix.partition("-ndk-")
    if not sep or not scope or not remainder:
        return None
    os_part, os_sep, scope_part = scope.partition("-")
    if (
        not os_sep
        or not os_part
        or not scope_part
        or scope_part.startswith("-")
        or scope_part.endswith("-")
    ):
        return None
    ndk_parts = remainder.rsplit("-", 1)
    if len(ndk_parts) != 2 or not ndk_parts[0] or not ndk_parts[1]:
        return None
    return scope


def _classify_android_sdk_variant(key: str) -> str:
    return "full" if "-ndk-" in key else "slim"


def _is_temurin_gradle_cache_key(key: str) -> bool:
    prefix, sep, suffix = key.partition(TEMURIN_GRADLE_MARKER)
    return bool(sep and prefix and suffix)


def _collect_canonical_companion_subcaches(
    home_entry: CacheEntry,
    subcaches_by_prefix: dict[str, list[CacheEntry]],
    *,
    save_window_minutes: int,
) -> dict[str, CacheEntry]:
    """Return companion sub-caches (one per required prefix) associated with home_entry."""
    save_window = timedelta(minutes=save_window_minutes)
    created_window_start = home_entry.created_at - save_window
    created_window_end = home_entry.created_at + timedelta(minutes=5)
    activity_window_start = home_entry.created_at - save_window
    activity_window_end = home_entry.created_at + save_window

    companions: dict[str, CacheEntry] = {}
    for prefix in REQUIRED_CANONICAL_SUBCACHE_PREFIXES:
        prefix_entries = subcaches_by_prefix.get(prefix) or []
        if not prefix_entries:
            continue
        # Prefer a sub-cache created directly by this anchor's post-job save.
        newly_created = [
            e
            for e in prefix_entries
            if created_window_start <= e.created_at <= created_window_end
        ]
        if newly_created:
            companions[prefix] = min(
                newly_created,
                key=lambda e: (abs((e.created_at - home_entry.created_at).total_seconds()), -e.cache_id),
            )
            continue
        # Otherwise fall back to a reused sub-cache active within the anchor's save window.
        reused = [
            e
            for e in prefix_entries
            if e.created_at <= activity_window_end
            and e.last_activity_at >= activity_window_start
        ]
        if reused:
            companions[prefix] = max(
                reused,
                key=lambda e: (e.last_activity_at, e.size_in_bytes, e.cache_id),
            )
    return companions


def _canonical_home_from_failed_run(
    home_entry: CacheEntry,
    matched_job: str,
    workflow_runs: Sequence[dict],
) -> bool:
    """Return True when completed workflow-run telemetry shows home_entry came from a failed run."""
    if not workflow_runs:
        return False
    expected_paths = CANONICAL_JOB_WORKFLOW_PATHS.get(matched_job, ())
    matching_conclusions: list[str] = []
    for run in workflow_runs:
        if not isinstance(run, dict):
            continue
        run_status = str(run.get("status") or "completed").strip().lower()
        if run_status and run_status != "completed":
            continue
        run_path = str(run.get("path") or "").strip()
        run_job_id = str(run.get("job_id") or "").strip()
        if run_job_id:
            if run_job_id != matched_job:
                continue
        elif expected_paths:
            if run_path not in expected_paths:
                continue
        else:
            continue
        run_start = _parse_iso_timestamp(run.get("run_started_at") or run.get("created_at"))
        run_end = _parse_iso_timestamp(run.get("updated_at") or run.get("completed_at")) or run_start
        if run_start is None or run_end is None:
            continue
        window_start = run_start - timedelta(minutes=2)
        window_end = run_end + timedelta(minutes=5)
        if window_start <= home_entry.created_at <= window_end:
            conclusion = str(run.get("conclusion") or "").strip().lower()
            if conclusion:
                matching_conclusions.append(conclusion)
    if not matching_conclusions:
        return False
    if "success" in matching_conclusions:
        return False
    return all(c in FAILED_WORKFLOW_CONCLUSIONS for c in matching_conclusions)


def select_caches_to_delete(
    raw_caches: Iterable[dict],
    *,
    main_ref: str = MAIN_REF,
    canonical_gradle_home_jobs: Iterable[str] | str = CANONICAL_SETUP_GRADLE_JOBS,
    save_window_minutes: int = DEFAULT_SAVE_WINDOW_MINUTES,
    in_flight_buffer_minutes: int = DEFAULT_IN_FLIGHT_BUFFER_MINUTES,
    temurin_in_flight_buffer_minutes: int = DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES,
    max_total_mib: int | None = DEFAULT_MAX_TOTAL_MIB,
    min_canonical_subcache_mib: int = DEFAULT_MIN_CANONICAL_SUBCACHE_MIB,
    min_canonical_subcache_ratio: float = DEFAULT_MIN_CANONICAL_SUBCACHE_RATIO,
    workflow_runs: Iterable[dict] | None = None,
    now: datetime | None = None,
) -> list[PruneCandidate]:
    """Return all cache entries that should be deleted, ordered deterministically."""
    entries = parse_cache_entries(raw_caches)
    if now is None:
        current_time = datetime.now(timezone.utc)
    elif now.tzinfo is None:
        current_time = now.replace(tzinfo=timezone.utc)
    else:
        current_time = now.astimezone(timezone.utc)
    candidates_by_id: dict[int, PruneCandidate] = {}

    def mark(entry: CacheEntry, reason: str) -> None:
        if entry.cache_id not in candidates_by_id:
            candidates_by_id[entry.cache_id] = PruneCandidate(
                cache_id=entry.cache_id,
                key=entry.key,
                ref=entry.ref,
                size_in_bytes=entry.size_in_bytes,
                reason=reason,
            )

    main_entries = [e for e in entries if e.ref == main_ref]

    # 1. gradle-build-cache-v2-*:
    #    - on main: keep newest per canonical scope, delete legacy scopes.
    #    - on non-PR feature branches (refs/heads/* != main): delete unconditionally.
    build_caches_by_scope: dict[str, list[CacheEntry]] = {}
    for entry in main_entries:
        if entry.key.startswith(BUILD_CACHE_V2_PREFIX):
            scope = _classify_build_cache_scope(entry.key)
            build_caches_by_scope.setdefault(scope, []).append(entry)

    for scope, scoped_entries in build_caches_by_scope.items():
        if scope == "legacy":
            for entry in scoped_entries:
                mark(entry, "legacy-gradle-build-cache-scope")
        else:
            ordered = sorted(scoped_entries, key=lambda e: (e.created_at, e.cache_id))
            for entry in ordered[:-1]:
                mark(entry, f"superseded-gradle-build-cache:{scope}")

    for entry in entries:
        if (
            entry.ref.startswith(BRANCH_REF_PREFIX)
            and entry.ref != main_ref
            and entry.key.startswith(BUILD_CACHE_V2_PREFIX)
        ):
            mark(entry, "non-main-branch-gradle-build-cache")

    # 2. gradle-home-v2 on main: keep single newest healthy canonical writer snapshot,
    #    rejecting sparse or failed-run anchors when a healthy prior anchor exists,
    #    and delete older & zombie scopes.
    normalized_canonical_jobs = _normalize_canonical_jobs(canonical_gradle_home_jobs)
    canonical_homes: list[tuple[CacheEntry, str]] = []
    for entry in main_entries:
        if not _is_gradle_home_key(entry.key):
            continue
        matched_job = _match_canonical_gradle_home_job(entry.key, normalized_canonical_jobs)
        if matched_job is not None:
            canonical_homes.append((entry, matched_job))
        else:
            mark(entry, "non-canonical-gradle-home-v2")

    main_subcaches_by_prefix: dict[str, list[CacheEntry]] = {}
    for entry in main_entries:
        prefix = _match_setup_gradle_subcache_prefix(entry.key)
        if prefix is not None:
            main_subcaches_by_prefix.setdefault(prefix, []).append(entry)

    workflow_runs_list = [r for r in (workflow_runs or ()) if isinstance(r, dict)]
    min_canonical_subcache_bytes = max(0, int(min_canonical_subcache_mib)) * BYTES_PER_MIB
    min_ratio = max(0.0, float(min_canonical_subcache_ratio))

    latest_canonical_home: CacheEntry | None = None
    rejected_newer_homes: list[CacheEntry] = []
    if canonical_homes:
        ordered_homes = sorted(
            canonical_homes,
            key=lambda item: (item[0].created_at, item[0].cache_id),
        )
        healthy_homes: list[tuple[CacheEntry, str, int]] = []
        rejected_homes: list[tuple[CacheEntry, str, str]] = []
        failed_home_ids: set[int] = set()

        for home_entry, matched_job in ordered_homes:
            if _canonical_home_from_failed_run(home_entry, matched_job, workflow_runs_list):
                failed_home_ids.add(home_entry.cache_id)
                rejected_homes.append((home_entry, matched_job, "failed-run-gradle-home-v2"))
                continue

            companions = _collect_canonical_companion_subcaches(
                home_entry,
                main_subcaches_by_prefix,
                save_window_minutes=save_window_minutes,
            )
            has_all_required = all(
                prefix in companions for prefix in REQUIRED_CANONICAL_SUBCACHE_PREFIXES
            )
            combined_bytes = sum(c.size_in_bytes for c in companions.values())
            meets_floor = (
                has_all_required
                and (min_canonical_subcache_bytes == 0 or combined_bytes >= min_canonical_subcache_bytes)
            )
            meets_ratio = (
                not healthy_homes
                or min_ratio <= 0.0
                or combined_bytes >= int(healthy_homes[-1][2] * min_ratio)
            )
            if meets_floor and meets_ratio:
                healthy_homes.append((home_entry, matched_job, combined_bytes))
            else:
                rejected_homes.append((home_entry, matched_job, "invalid-sparse-gradle-home-v2"))

        if healthy_homes:
            latest_canonical_home = healthy_homes[-1][0]
            for entry, matched_job, _ in healthy_homes[:-1]:
                mark(entry, f"superseded-gradle-home-v2:{matched_job}")
            for entry, matched_job, reject_reason in rejected_homes:
                if entry.created_at < latest_canonical_home.created_at:
                    mark(entry, f"superseded-gradle-home-v2:{matched_job}")
                else:
                    mark(entry, f"{reject_reason}:{matched_job}")
                    rejected_newer_homes.append(entry)
        else:
            non_failed_homes = [
                (entry, matched_job)
                for entry, matched_job in ordered_homes
                if entry.cache_id not in failed_home_ids
            ]
            if non_failed_homes:
                latest_canonical_home = non_failed_homes[-1][0]
                for entry, matched_job in ordered_homes:
                    if entry.cache_id == latest_canonical_home.cache_id:
                        continue
                    if entry.cache_id in failed_home_ids and entry.created_at >= latest_canonical_home.created_at:
                        mark(entry, f"failed-run-gradle-home-v2:{matched_job}")
                        rejected_newer_homes.append(entry)
                    else:
                        mark(entry, f"superseded-gradle-home-v2:{matched_job}")
            else:
                latest_canonical_home = ordered_homes[-1][0]
                for entry, matched_job in ordered_homes[:-1]:
                    mark(entry, f"superseded-gradle-home-v2:{matched_job}")

    # 3. setup-gradle sub-caches on main:
    #    - prune sub-caches written by rejected newer canonical anchors immediately
    #      so sparse/failed-run sub-caches cannot displace healthy baselines;
    #    - prune entries whose last activity is older than the canonical save window;
    #    - prune post-anchor orphan entries created more than save_window_minutes after
    #      latest_canonical_home.created_at (subject to the in-flight safety buffer);
    #    - prune older-accessed duplicate entries sharing a prefix once outside the
    #      in-flight safety buffer (keeping the newest last_activity_at entry, preserving
    #      in-flight entries, and skipping duplicate pruning when the newest-activity
    #      entry is an in-flight post-anchor sub-cache).
    if latest_canonical_home is not None:
        if rejected_newer_homes:
            bad_window = timedelta(minutes=save_window_minutes)
            bad_post_margin = timedelta(minutes=5)
            for entry in main_entries:
                if _match_setup_gradle_subcache_prefix(entry.key) is None:
                    continue
                if entry.created_at <= latest_canonical_home.created_at:
                    continue
                dist_to_healthy = abs((entry.created_at - latest_canonical_home.created_at).total_seconds())
                for bad_home in rejected_newer_homes:
                    if (
                        bad_home.created_at - bad_window <= entry.created_at <= bad_home.created_at + bad_post_margin
                        and abs((entry.created_at - bad_home.created_at).total_seconds()) < dist_to_healthy
                    ):
                        mark(entry, "invalid-canonical-setup-gradle-subcache")
                        break

        window_start = latest_canonical_home.created_at - timedelta(minutes=save_window_minutes)
        window_end = latest_canonical_home.created_at + timedelta(minutes=save_window_minutes)
        in_flight_cutoff = current_time - timedelta(minutes=in_flight_buffer_minutes)

        remaining_subcaches_by_prefix: dict[str, list[CacheEntry]] = {}
        for entry in main_entries:
            if entry.cache_id in candidates_by_id:
                continue
            prefix = _match_setup_gradle_subcache_prefix(entry.key)
            if prefix is None:
                continue
            if entry.last_activity_at < window_start:
                mark(entry, "superseded-setup-gradle-subcache")
                continue
            if entry.created_at > window_end:
                if entry.created_at < in_flight_cutoff:
                    mark(entry, "orphan-setup-gradle-subcache")
                continue
            remaining_subcaches_by_prefix.setdefault(prefix, []).append(entry)

        for prefix_entries in remaining_subcaches_by_prefix.values():
            if len(prefix_entries) <= 1:
                continue
            ordered = sorted(
                prefix_entries,
                key=lambda e: (e.last_activity_at, e.created_at, e.cache_id),
            )
            winner = ordered[-1]
            if (
                winner.created_at > latest_canonical_home.created_at
                and winner.created_at >= in_flight_cutoff
            ):
                continue
            for entry in ordered[:-1]:
                if entry.created_at < in_flight_cutoff:
                    mark(entry, "duplicate-setup-gradle-subcache")

    # 4. opensim-dist-* duplicates: if a main baseline exists, delete PR merge copies
    #    (and keep only the newest main copy if multiple exist for the same key).
    main_opensim_by_key: dict[str, list[CacheEntry]] = {}
    for entry in main_entries:
        if entry.key.startswith(OPENSIM_DIST_PREFIX):
            main_opensim_by_key.setdefault(entry.key, []).append(entry)

    for key, main_copies in main_opensim_by_key.items():
        ordered_copies = sorted(main_copies, key=lambda e: (e.created_at, e.cache_id))
        for entry in ordered_copies[:-1]:
            mark(entry, "superseded-main-opensim-dist")

    if main_opensim_by_key:
        for entry in entries:
            if entry.key in main_opensim_by_key and PR_MERGE_REF_RE.match(entry.ref):
                mark(entry, "pr-duplicate-opensim-dist")

    # 4b. opensim-big-oar-* caches: retain only the newest main entry and delete
    #     older main entries plus all non-main entries unconditionally.
    main_opensim_big_oar = [
        e for e in main_entries if e.key.startswith(OPENSIM_BIG_OAR_PREFIX)
    ]
    if main_opensim_big_oar:
        ordered_big_oar = sorted(
            main_opensim_big_oar,
            key=lambda e: (e.created_at, e.cache_id),
        )
        for entry in ordered_big_oar[:-1]:
            mark(entry, "superseded-main-opensim-big-oar")

    for entry in entries:
        if entry.ref != main_ref and entry.key.startswith(OPENSIM_BIG_OAR_PREFIX):
            mark(entry, "non-main-opensim-big-oar")

    # 5. Configuration caches:
    #    - main v5 scopes: group by scope, keep newest entry per scope, prune older entries.
    #    - PR merge ref v5 & legacy v4/v3 scopes: delete unconditionally now that config-cache saves are non-PR only.
    #    - all main legacy v4, v3 & v2 entries: delete unconditionally.
    v5_configs_by_scope: dict[str, list[CacheEntry]] = {}
    for entry in main_entries:
        if entry.key.startswith(CONFIG_CACHE_V2_PREFIX):
            mark(entry, "legacy-gradle-config-cache-v2")
        elif entry.key.startswith(CONFIG_CACHE_V3_PREFIX):
            mark(entry, "legacy-gradle-config-cache-v3")
        elif entry.key.startswith(CONFIG_CACHE_V4_PREFIX):
            mark(entry, "legacy-gradle-config-cache-v4")
        else:
            scope_v5 = _extract_v5_config_cache_scope(entry.key)
            if scope_v5 is not None:
                v5_configs_by_scope.setdefault(scope_v5, []).append(entry)

    for scope, scoped_entries in v5_configs_by_scope.items():
        ordered_v5 = sorted(scoped_entries, key=lambda e: (e.created_at, e.cache_id))
        for entry in ordered_v5[:-1]:
            mark(entry, f"superseded-gradle-config-cache-v5:{scope}")

    for entry in entries:
        if not PR_MERGE_REF_RE.match(entry.ref):
            continue
        scope_v5 = _extract_v5_config_cache_scope(entry.key)
        if scope_v5 is not None:
            mark(entry, f"pr-gradle-config-cache-v5:{scope_v5}")
            continue
        scope_v4 = _extract_v4_config_cache_scope(entry.key)
        if scope_v4 is not None:
            mark(entry, f"pr-gradle-config-cache-v4:{scope_v4}")
            continue
        scope_v3 = _extract_v3_config_cache_scope(entry.key)
        if scope_v3 is not None:
            mark(entry, f"pr-gradle-config-cache-v3:{scope_v3}")

    # 6. Shared tool caches (android-sdk-linux-*, filament-matc-linux-*,
    #    firestore-emulator-*, ccache-bin-*, and android-gmd-*):
    #    - on main: retain newest slim & newest full android-sdk-linux-* separately
    #      and newest entry per prefix for the other four tool caches;
    #    - on any non-main ref: delete all entries unconditionally even when no
    #      main baseline exists.
    main_android_sdk_by_variant: dict[str, list[CacheEntry]] = {}
    for entry in main_entries:
        if entry.key.startswith(ANDROID_SDK_PREFIX):
            variant = _classify_android_sdk_variant(entry.key)
            main_android_sdk_by_variant.setdefault(variant, []).append(entry)

    for variant, variant_entries in main_android_sdk_by_variant.items():
        ordered_sdk = sorted(variant_entries, key=lambda e: (e.created_at, e.cache_id))
        for entry in ordered_sdk[:-1]:
            mark(entry, f"superseded-android-sdk:{variant}")

    for entry in entries:
        if entry.ref != main_ref and entry.key.startswith(ANDROID_SDK_PREFIX):
            mark(entry, "non-main-android-sdk")

    for prefix, label in (
        (FILAMENT_MATC_PREFIX, "filament-matc"),
        (FIRESTORE_EMULATOR_PREFIX, "firestore-emulator"),
        (CCACHE_BIN_PREFIX, "ccache-bin"),
        (ANDROID_GMD_PREFIX, "android-gmd"),
    ):
        main_prefixed = [e for e in main_entries if e.key.startswith(prefix)]
        if main_prefixed:
            ordered_main = sorted(main_prefixed, key=lambda e: (e.created_at, e.cache_id))
            for entry in ordered_main[:-1]:
                mark(entry, f"superseded-{label}")
        for entry in entries:
            if entry.ref != main_ref and entry.key.startswith(prefix):
                mark(entry, f"non-main-{label}")

    # 7. Scoped ccache-v2-* compiler caches:
    #    group valid main entries by <os>-<scope>, retain only the newest entry per scope,
    #    and prune exact-key PR merge duplicates when a valid main baseline exists.
    ccache_v2_by_scope: dict[str, list[CacheEntry]] = {}
    for entry in main_entries:
        scope_ccache = _extract_ccache_v2_scope(entry.key)
        if scope_ccache is not None:
            ccache_v2_by_scope.setdefault(scope_ccache, []).append(entry)

    for scope, scoped_entries in ccache_v2_by_scope.items():
        ordered_ccache = sorted(scoped_entries, key=lambda e: (e.created_at, e.cache_id))
        for entry in ordered_ccache[:-1]:
            mark(entry, f"superseded-ccache-v2:{scope}")

    if ccache_v2_by_scope:
        main_ccache_v2_keys = {
            e.key for scoped_entries in ccache_v2_by_scope.values() for e in scoped_entries
        }
        for entry in entries:
            if entry.key in main_ccache_v2_keys and PR_MERGE_REF_RE.match(entry.ref):
                mark(entry, "pr-duplicate-ccache-v2")

    # 8. Automatic dependency submission Gradle caches (*-temurin-gradle-*):
    #    - on main: retain at most the single newest entry.
    #    - on non-main: delete entries outside the short in-flight safety buffer.
    main_temurin_entries = [
        e for e in main_entries if _is_temurin_gradle_cache_key(e.key)
    ]
    if main_temurin_entries:
        ordered_temurin = sorted(
            main_temurin_entries,
            key=lambda e: (e.created_at, e.cache_id),
        )
        for entry in ordered_temurin[:-1]:
            mark(entry, "superseded-main-temurin-gradle")

    temurin_in_flight_cutoff = current_time - timedelta(
        minutes=max(0, temurin_in_flight_buffer_minutes)
    )
    for entry in entries:
        if entry.ref == main_ref or not _is_temurin_gradle_cache_key(entry.key):
            continue
        if temurin_in_flight_buffer_minutes <= 0 or entry.created_at < temurin_in_flight_cutoff:
            mark(entry, "non-main-temurin-gradle")

    # 9. Total cache budget enforcement: evict remaining non-main caches oldest-activity-first
    #    until projected storage fits within max_total_mib, never deleting main baseline caches.
    if max_total_mib is not None and max_total_mib >= 0:
        max_total_bytes = int(max_total_mib * BYTES_PER_MIB)
        surviving = [e for e in entries if e.cache_id not in candidates_by_id]
        projected_bytes = sum(e.size_in_bytes for e in surviving)
        if projected_bytes > max_total_bytes:
            evictable_non_main = sorted(
                (e for e in surviving if e.ref != main_ref and e.size_in_bytes > 0),
                key=lambda e: (e.last_activity_at, e.created_at, e.cache_id),
            )
            for entry in evictable_non_main:
                if projected_bytes <= max_total_bytes:
                    break
                mark(entry, "budget-eviction-non-main")
                projected_bytes -= entry.size_in_bytes

    return sorted(candidates_by_id.values(), key=lambda c: (c.reason, c.key, c.cache_id))


def fetch_repository_caches(repo: str) -> list[dict]:
    proc = subprocess.run(
        [
            "gh",
            "api",
            "--paginate",
            "--slurp",
            f"repos/{repo}/actions/caches?per_page=100",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    pages = json.loads(proc.stdout or "[]")
    caches: list[dict] = []
    for page in pages:
        if isinstance(page, dict):
            page_caches = page.get("actions_caches")
            if isinstance(page_caches, list):
                caches.extend(page_caches)
    return caches


def fetch_repository_workflows(repo: str) -> list[dict]:
    proc = subprocess.run(
        [
            "gh",
            "api",
            "--paginate",
            "--slurp",
            f"repos/{repo}/actions/workflows?per_page=100",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    pages = json.loads(proc.stdout or "[]")
    workflows: list[dict] = []
    for page in pages:
        if isinstance(page, dict):
            page_workflows = page.get("workflows")
            if isinstance(page_workflows, list):
                workflows.extend(page_workflows)
    return workflows


def fetch_repository_workflow_runs(repo: str, status: str) -> list[dict]:
    proc = subprocess.run(
        [
            "gh",
            "api",
            "--paginate",
            "--slurp",
            f"repos/{repo}/actions/runs?status={status}&per_page=100",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    pages = json.loads(proc.stdout or "[]")
    runs: list[dict] = []
    for page in pages:
        if isinstance(page, dict):
            page_runs = page.get("workflow_runs")
            if isinstance(page_runs, list):
                runs.extend(page_runs)
    return runs


def fetch_recent_main_workflow_runs(
    repo: str,
    *,
    branch: str = "main",
    per_page: int = 100,
) -> list[dict]:
    proc = subprocess.run(
        [
            "gh",
            "api",
            f"repos/{repo}/actions/runs?branch={branch}&status=completed&per_page={per_page}",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    payload = json.loads(proc.stdout or "{}")
    if isinstance(payload, dict):
        page_runs = payload.get("workflow_runs")
        if isinstance(page_runs, list):
            return [item for item in page_runs if isinstance(item, dict)]
    return []


def summarize_dynamic_workflow_runs(
    queued_runs: Iterable[dict],
    in_progress_runs: Iterable[dict] = (),
    *,
    warning_threshold: int = DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD,
) -> DynamicQueueSnapshot:
    total_queued = 0
    dynamic_queued = 0
    queued_by_path: dict[str, int] = {}
    for item in queued_runs:
        if not isinstance(item, dict):
            continue
        total_queued += 1
        path = str(item.get("path") or "").strip()
        if path.startswith(DYNAMIC_WORKFLOW_PATH_PREFIX):
            dynamic_queued += 1
            queued_by_path[path] = queued_by_path.get(path, 0) + 1

    total_in_progress = 0
    dynamic_in_progress = 0
    for item in in_progress_runs:
        if not isinstance(item, dict):
            continue
        total_in_progress += 1
        path = str(item.get("path") or "").strip()
        if path.startswith(DYNAMIC_WORKFLOW_PATH_PREFIX):
            dynamic_in_progress += 1

    return DynamicQueueSnapshot(
        total_queued=total_queued,
        dynamic_queued=dynamic_queued,
        total_in_progress=total_in_progress,
        dynamic_in_progress=dynamic_in_progress,
        dynamic_queued_by_path=tuple(
            sorted(queued_by_path.items(), key=lambda pair: (-pair[1], pair[0]))
        ),
        warning_threshold=max(0, int(warning_threshold)),
    )


def _inspect_workflow_status(
    raw_workflows: Sequence[dict],
    workflow_path: str,
) -> DynamicWorkflowStatus:
    matched: dict | None = None
    for item in raw_workflows:
        if not isinstance(item, dict):
            continue
        if str(item.get("path") or "").strip() != workflow_path:
            continue
        if matched is None:
            matched = item
        if str(item.get("state") or "").strip().lower() == "active":
            matched = item
            break

    workflow_found = matched is not None
    workflow_id: int | None = None
    workflow_name: str | None = None
    workflow_state: str | None = None
    workflow_active = False
    if matched is not None:
        raw_id = matched.get("id")
        if raw_id is not None:
            try:
                workflow_id = int(raw_id)
            except (TypeError, ValueError):
                workflow_id = None
        raw_name = matched.get("name")
        workflow_name = str(raw_name).strip() if raw_name is not None else None
        raw_state = matched.get("state")
        workflow_state = str(raw_state).strip() if raw_state is not None else None
        workflow_active = (workflow_state or "").lower() == "active"

    return DynamicWorkflowStatus(
        workflow_path=workflow_path,
        workflow_found=workflow_found,
        workflow_id=workflow_id,
        workflow_name=workflow_name,
        workflow_state=workflow_state,
        workflow_active=workflow_active,
    )


def evaluate_legacy_auto_submission_drift(
    raw_workflows: Iterable[dict],
    candidates: Iterable[PruneCandidate],
    *,
    workflow_path: str = LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH,
    monitored_workflow_paths: Iterable[str] | None = None,
    non_main_temurin_threshold_mib: int = DEFAULT_NON_MAIN_TEMURIN_DRIFT_MIB,
    queue_snapshot: DynamicQueueSnapshot | None = None,
) -> LegacyAutoSubmissionDriftReport:
    workflows_list = [item for item in raw_workflows if isinstance(item, dict)]
    if monitored_workflow_paths is None:
        paths_to_check: tuple[str, ...] = (
            MONITORED_DYNAMIC_WORKFLOW_PATHS
            if workflow_path == LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH
            else (workflow_path,)
        )
    else:
        ordered_paths: list[str] = []
        for path in monitored_workflow_paths:
            cleaned = str(path or "").strip()
            if cleaned and cleaned not in ordered_paths:
                ordered_paths.append(cleaned)
        if workflow_path not in ordered_paths:
            ordered_paths.insert(0, workflow_path)
        paths_to_check = tuple(ordered_paths)

    statuses = tuple(
        _inspect_workflow_status(workflows_list, path) for path in paths_to_check
    )
    primary = next(
        (st for st in statuses if st.workflow_path == workflow_path),
        statuses[0],
    )

    temurin_candidates = [
        c for c in candidates if c.reason == "non-main-temurin-gradle"
    ]
    temurin_bytes = sum(c.size_in_bytes for c in temurin_candidates)
    threshold_bytes = max(0, non_main_temurin_threshold_mib) * BYTES_PER_MIB
    temurin_threshold_exceeded = temurin_bytes > threshold_bytes

    return LegacyAutoSubmissionDriftReport(
        workflow_path=primary.workflow_path,
        workflow_found=primary.workflow_found,
        workflow_id=primary.workflow_id,
        workflow_name=primary.workflow_name,
        workflow_state=primary.workflow_state,
        workflow_active=primary.workflow_active,
        non_main_temurin_pruned_count=len(temurin_candidates),
        non_main_temurin_pruned_bytes=temurin_bytes,
        non_main_temurin_threshold_mib=non_main_temurin_threshold_mib,
        temurin_threshold_exceeded=temurin_threshold_exceeded,
        monitored_workflows=statuses,
        queue_snapshot=queue_snapshot,
    )


def _format_workflow_status_inline(status: DynamicWorkflowStatus) -> str:
    state_label = status.workflow_state or ("unknown" if status.workflow_found else "not found")
    id_suffix = f" (id={status.workflow_id})" if status.workflow_id is not None else ""
    return f"{status.workflow_path}{id_suffix} state={state_label}"


def format_legacy_auto_submission_drift_message(
    report: LegacyAutoSubmissionDriftReport,
    *,
    fail_on_drift: bool,
) -> str:
    statuses = report.monitored_workflows or (
        DynamicWorkflowStatus(
            workflow_path=report.workflow_path,
            workflow_found=report.workflow_found,
            workflow_id=report.workflow_id,
            workflow_name=report.workflow_name,
            workflow_state=report.workflow_state,
            workflow_active=report.workflow_active,
        ),
    )
    queue_suffix = ""
    if report.queue_snapshot is not None:
        if report.queue_snapshot.error is not None:
            queue_suffix = f"; dynamic/* queue telemetry unavailable ({report.queue_snapshot.error})"
        else:
            queue_suffix = (
                f"; queued dynamic/* runs={report.queue_snapshot.dynamic_queued}/"
                f"{report.queue_snapshot.total_queued} "
                f"(in_progress={report.queue_snapshot.dynamic_in_progress}/"
                f"{report.queue_snapshot.total_in_progress}, "
                f"threshold={report.queue_snapshot.warning_threshold})"
            )

    if not report.has_drift:
        status_summary = "; ".join(_format_workflow_status_inline(st) for st in statuses)
        base_msg = (
            f"Legacy auto-submission drift check OK: {status_summary}; "
            f"non-main-temurin-gradle pruned={report.non_main_temurin_pruned_mib:.1f} MiB "
            f"({report.non_main_temurin_pruned_count} entry(ies), "
            f"threshold={report.non_main_temurin_threshold_mib} MiB){queue_suffix}."
        )
        if report.queue_saturated and report.queue_snapshot is not None:
            return (
                base_msg
                + "\n"
                + f"WARNING: Queued dynamic/* workflow runs ({report.queue_snapshot.dynamic_queued}) "
                f"exceed threshold {report.queue_snapshot.warning_threshold}. "
                f"Drain backlog via {DRAIN_WORKFLOW_PATH} (see {CUTOVER_RUNBOOK_PATH})."
            )
        return base_msg

    level = "ERROR" if fail_on_drift else "WARNING"
    reasons: list[str] = []
    for st in statuses:
        if st.workflow_active:
            state_label = st.workflow_state or "active"
            id_suffix = f" (id={st.workflow_id})" if st.workflow_id is not None else ""
            reasons.append(
                f"workflow {st.workflow_path}{id_suffix} is still active (state={state_label})"
            )
    if report.temurin_threshold_exceeded:
        reasons.append(
            f"pruned {report.non_main_temurin_pruned_count} non-main-temurin-gradle "
            f"cache(s) totaling {report.non_main_temurin_pruned_mib:.1f} MiB "
            f"(exceeds threshold {report.non_main_temurin_threshold_mib} MiB)"
        )
    queue_warning_line = ""
    if report.queue_saturated and report.queue_snapshot is not None:
        queue_warning_line = (
            f"\nWARNING: Queued dynamic/* workflow runs ({report.queue_snapshot.dynamic_queued} of "
            f"{report.queue_snapshot.total_queued} total) exceed threshold "
            f"{report.queue_snapshot.warning_threshold}."
        )
    return (
        f"{level}: GitHub Default Setup / dynamic-workflow drift detected: "
        + "; ".join(reasons)
        + f"{queue_suffix}."
        + queue_warning_line
        + "\n"
        f"Remediation ({CUTOVER_RUNBOOK_PATH}):\n"
        "  1. In GitHub Settings -> Code security -> Code scanning -> CodeQL analysis, "
        "switch Default Setup to Advanced Setup (stops dynamic/github-code-scanning/codeql).\n"
        "  2. In GitHub Settings -> Code security -> Dependency graph, disable "
        "'Automatic dependency submission' (keep Dependency graph and Dependabot alerts enabled).\n"
        f"  3. Run {DRAIN_WORKFLOW_PATH} (workflow_dispatch, dry_run=true then dry_run=false) "
        "to drain queued dynamic/* runs.\n"
        "  4. Re-run prune-actions-caches.yml and verify active cache usage stays below "
        f"{DEFAULT_MAX_TOTAL_MIB} MiB."
    )


def format_step_summary_markdown(
    deleted: int,
    freed_bytes: int,
    *,
    dry_run: bool,
    drift_report: LegacyAutoSubmissionDriftReport | None,
    fail_on_drift: bool,
) -> str:
    action_word = "Would prune" if dry_run else "Pruned"
    lines = [
        "### Actions Cache Pruning Summary",
        "",
        f"- **Cache cleanup:** {action_word} {deleted} superseded cache entry(ies), "
        f"freeing {freed_bytes / BYTES_PER_MIB:.1f} MiB.",
    ]
    if drift_report is not None:
        statuses = drift_report.monitored_workflows or (
            DynamicWorkflowStatus(
                workflow_path=drift_report.workflow_path,
                workflow_found=drift_report.workflow_found,
                workflow_id=drift_report.workflow_id,
                workflow_name=drift_report.workflow_name,
                workflow_state=drift_report.workflow_state,
                workflow_active=drift_report.workflow_active,
            ),
        )
        status_label = (
            "FAILED (drift detected)"
            if drift_report.has_drift and fail_on_drift
            else (
                "WARNING (drift detected)"
                if drift_report.has_drift
                else ("WARNING (queue saturated)" if drift_report.queue_saturated else "OK")
            )
        )
        lines.append(f"- **Dynamic workflow drift check:** {status_label}")
        for st in statuses:
            state_label = st.workflow_state or ("unknown" if st.workflow_found else "not found")
            id_suffix = f" (`id={st.workflow_id}`)" if st.workflow_id is not None else ""
            lines.append(f"  - Workflow `{st.workflow_path}`{id_suffix}: `{state_label}`")
        lines.append(
            f"  - Pruned `non-main-temurin-gradle` caches: "
            f"{drift_report.non_main_temurin_pruned_mib:.1f} MiB "
            f"({drift_report.non_main_temurin_pruned_count} entry(ies), "
            f"threshold: {drift_report.non_main_temurin_threshold_mib} MiB)"
        )
        if drift_report.queue_snapshot is not None:
            qs = drift_report.queue_snapshot
            if qs.error is not None:
                lines.append(
                    f"  - Queued `dynamic/*` runs: `unavailable (fail-open)` ({qs.error})"
                )
            else:
                lines.append(
                    f"  - Queued `dynamic/*` runs: **{qs.dynamic_queued}** of **{qs.total_queued}** total "
                    f"(in-progress: **{qs.dynamic_in_progress}** of **{qs.total_in_progress}** total; "
                    f"warning threshold: `> {qs.warning_threshold}`)"
                )
                if qs.dynamic_queued_by_path:
                    breakdown = ", ".join(
                        f"`{path}`: {count}" for path, count in qs.dynamic_queued_by_path
                    )
                    lines.append(f"  - Queued `dynamic/*` breakdown: {breakdown}")
                if qs.queue_saturated:
                    lines.extend(
                        [
                            "",
                            (
                                f"> **WARNING**: **{qs.dynamic_queued}** queued `dynamic/*` workflow run(s) "
                                f"exceed the threshold (`{qs.warning_threshold}`). "
                                f"See `{CUTOVER_RUNBOOK_PATH}` and run `{DRAIN_WORKFLOW_PATH}` "
                                "(`workflow_dispatch`, dry-run first) to drain the queue."
                            ),
                        ]
                    )
        if drift_report.has_drift:
            lines.extend(
                [
                    "",
                    f"#### Remediation (`{CUTOVER_RUNBOOK_PATH}`)",
                    "1. Open **Settings -> Code security -> Code scanning -> CodeQL analysis** and click **Switch to advanced** (stops `dynamic/github-code-scanning/codeql`).",
                    "2. Open **Settings -> Code security -> Dependency graph** and disable **Automatic dependency submission** (keep **Dependency graph** and **Dependabot alerts** enabled).",
                    f"3. Trigger `{DRAIN_WORKFLOW_PATH}` (`workflow_dispatch`, `dry_run: true` first, then `dry_run: false`) to cancel queued `dynamic/*` runs.",
                    f"4. Re-run `Prune Actions Caches` and confirm storage stays below {DEFAULT_MAX_TOTAL_MIB} MiB.",
                ]
            )
    return "\n".join(lines) + "\n"


def write_step_summary(summary_path: str | None, markdown: str) -> None:
    if not summary_path:
        return
    path = Path(summary_path)
    with path.open("a", encoding="utf-8") as handle:
        handle.write(markdown)


def delete_cache_entry(repo: str, cache_id: int) -> bool:
    proc = subprocess.run(
        ["gh", "api", "-X", "DELETE", f"repos/{repo}/actions/caches/{cache_id}"],
        capture_output=True,
        text=True,
        check=False,
    )
    return proc.returncode == 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Prune superseded GitHub Actions caches for Linkpoint-Android.",
    )
    parser.add_argument(
        "--repo",
        required=True,
        help="GitHub repository in owner/name format.",
    )
    parser.add_argument(
        "--main-ref",
        default=MAIN_REF,
        help=f"Canonical main git ref (default: {MAIN_REF}).",
    )
    parser.add_argument(
        "--canonical-gradle-home-job",
        action="append",
        default=None,
        help=(
            "Canonical setup-gradle writer job ID (repeatable; default: "
            f"{', '.join(CANONICAL_SETUP_GRADLE_JOBS)})."
        ),
    )
    parser.add_argument(
        "--save-window-minutes",
        type=int,
        default=DEFAULT_SAVE_WINDOW_MINUTES,
        help=(
            "Minutes before/after the latest canonical gradle-home-v2 save to retain "
            f"setup-gradle sub-caches (default: {DEFAULT_SAVE_WINDOW_MINUTES})."
        ),
    )
    parser.add_argument(
        "--in-flight-buffer-minutes",
        type=int,
        default=DEFAULT_IN_FLIGHT_BUFFER_MINUTES,
        help=(
            "Safety buffer in minutes before now to protect sub-caches written by "
            "in-flight canonical setup-gradle writer runs "
            f"(default: {DEFAULT_IN_FLIGHT_BUFFER_MINUTES})."
        ),
    )
    parser.add_argument(
        "--temurin-in-flight-buffer-minutes",
        type=int,
        default=DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES,
        help=(
            "Short safety buffer in minutes before now to protect in-flight "
            "non-main *-temurin-gradle-* dependency submission caches "
            f"(default: {DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES})."
        ),
    )
    parser.add_argument(
        "--max-total-mib",
        type=int,
        default=DEFAULT_MAX_TOTAL_MIB,
        help=(
            "Maximum projected repository cache usage in MiB; remaining non-main "
            "caches are evicted oldest-activity-first until usage fits within budget "
            f"(default: {DEFAULT_MAX_TOTAL_MIB})."
        ),
    )
    parser.add_argument(
        "--min-canonical-subcache-mib",
        type=int,
        default=DEFAULT_MIN_CANONICAL_SUBCACHE_MIB,
        help=(
            "Minimum combined MiB of companion gradle-dependencies-v2- and "
            "gradle-transforms-v2- sub-caches required for a canonical gradle-home-v2 "
            f"anchor to be considered healthy (default: {DEFAULT_MIN_CANONICAL_SUBCACHE_MIB})."
        ),
    )
    parser.add_argument(
        "--min-canonical-subcache-ratio",
        type=float,
        default=DEFAULT_MIN_CANONICAL_SUBCACHE_RATIO,
        help=(
            "Minimum ratio of companion sub-cache size relative to a prior healthy "
            "canonical gradle-home-v2 baseline (default: "
            f"{DEFAULT_MIN_CANONICAL_SUBCACHE_RATIO})."
        ),
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Print planned deletions without invoking DELETE requests.",
    )
    parser.add_argument(
        "--check-legacy-auto-submission",
        action="store_true",
        help=(
            f"After pruning, query repos/<owner>/<repo>/actions/workflows for "
            f"{LEGACY_AUTO_SUBMISSION_WORKFLOW_PATH} and check pruned "
            "non-main-temurin-gradle cache volume."
        ),
    )
    parser.add_argument(
        "--fail-on-legacy-auto-submission",
        action="store_true",
        help=(
            "Implies --check-legacy-auto-submission and exits non-zero after "
            "pruning completes if legacy auto-submission drift is detected."
        ),
    )
    parser.add_argument(
        "--non-main-temurin-drift-mib",
        type=int,
        default=DEFAULT_NON_MAIN_TEMURIN_DRIFT_MIB,
        help=(
            "Pruned non-main-temurin-gradle cache volume threshold in MiB that "
            "triggers a legacy auto-submission drift finding "
            f"(default: {DEFAULT_NON_MAIN_TEMURIN_DRIFT_MIB})."
        ),
    )
    parser.add_argument(
        "--dynamic-queue-warning-threshold",
        type=int,
        default=DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD,
        help=(
            "Queued dynamic/* workflow run count threshold that triggers a WARNING alert "
            f"(default: {DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD})."
        ),
    )
    parser.add_argument(
        "--step-summary-file",
        default=None,
        help=(
            "Optional path to append a concise Markdown summary "
            "(defaults to GITHUB_STEP_SUMMARY when set in the environment)."
        ),
    )
    args = parser.parse_args(argv)
    if args.temurin_in_flight_buffer_minutes < 0:
        parser.error("--temurin-in-flight-buffer-minutes must be >= 0")
    if args.max_total_mib < 0:
        parser.error("--max-total-mib must be >= 0")
    if args.min_canonical_subcache_mib < 0:
        parser.error("--min-canonical-subcache-mib must be >= 0")
    if args.min_canonical_subcache_ratio < 0.0:
        parser.error("--min-canonical-subcache-ratio must be >= 0")
    if args.non_main_temurin_drift_mib < 0:
        parser.error("--non-main-temurin-drift-mib must be >= 0")
    if args.dynamic_queue_warning_threshold < 0:
        parser.error("--dynamic-queue-warning-threshold must be >= 0")

    check_drift = (
        args.check_legacy_auto_submission or args.fail_on_legacy_auto_submission
    )

    canonical_jobs = (
        tuple(args.canonical_gradle_home_job)
        if args.canonical_gradle_home_job
        else CANONICAL_SETUP_GRADLE_JOBS
    )
    raw_caches = fetch_repository_caches(args.repo)
    main_branch = args.main_ref.removeprefix(BRANCH_REF_PREFIX) or "main"
    try:
        recent_main_runs = fetch_recent_main_workflow_runs(args.repo, branch=main_branch)
    except Exception:
        recent_main_runs = []
    candidates = select_caches_to_delete(
        raw_caches,
        main_ref=args.main_ref,
        canonical_gradle_home_jobs=canonical_jobs,
        save_window_minutes=args.save_window_minutes,
        in_flight_buffer_minutes=args.in_flight_buffer_minutes,
        temurin_in_flight_buffer_minutes=args.temurin_in_flight_buffer_minutes,
        max_total_mib=args.max_total_mib,
        min_canonical_subcache_mib=args.min_canonical_subcache_mib,
        min_canonical_subcache_ratio=args.min_canonical_subcache_ratio,
        workflow_runs=recent_main_runs,
    )

    deleted = 0
    freed_bytes = 0
    if not candidates:
        print("No superseded GitHub Actions caches to prune.")
    else:
        for candidate in candidates:
            if args.dry_run:
                print(
                    f"[dry-run] Would delete cache {candidate.cache_id} ({candidate.reason}): "
                    f"{candidate.key} [{candidate.ref}] ({candidate.size_in_bytes} bytes)"
                )
                deleted += 1
                freed_bytes += candidate.size_in_bytes
                continue

            if delete_cache_entry(args.repo, candidate.cache_id):
                print(
                    f"Deleted cache {candidate.cache_id} ({candidate.reason}): "
                    f"{candidate.key} [{candidate.ref}] ({candidate.size_in_bytes} bytes)"
                )
                deleted += 1
                freed_bytes += candidate.size_in_bytes
            else:
                print(
                    f"Skipping cache {candidate.cache_id} ({candidate.key}): "
                    "already deleted or unavailable"
                )

        action_word = "Would prune" if args.dry_run else "Pruned"
        print(
            f"{action_word} {deleted} superseded cache entry(ies), "
            f"freeing {freed_bytes / BYTES_PER_MIB:.1f} MiB."
        )

    drift_report: LegacyAutoSubmissionDriftReport | None = None
    if check_drift:
        raw_workflows = fetch_repository_workflows(args.repo)
        try:
            queued_runs = fetch_repository_workflow_runs(args.repo, "queued")
            in_progress_runs = fetch_repository_workflow_runs(args.repo, "in_progress")
            queue_snapshot = summarize_dynamic_workflow_runs(
                queued_runs,
                in_progress_runs,
                warning_threshold=args.dynamic_queue_warning_threshold,
            )
        except Exception as exc:
            queue_snapshot = DynamicQueueSnapshot(
                total_queued=0,
                dynamic_queued=0,
                total_in_progress=0,
                dynamic_in_progress=0,
                warning_threshold=args.dynamic_queue_warning_threshold,
                error=str(exc),
            )
        drift_report = evaluate_legacy_auto_submission_drift(
            raw_workflows,
            candidates,
            monitored_workflow_paths=MONITORED_DYNAMIC_WORKFLOW_PATHS,
            non_main_temurin_threshold_mib=args.non_main_temurin_drift_mib,
            queue_snapshot=queue_snapshot,
        )
        drift_message = format_legacy_auto_submission_drift_message(
            drift_report,
            fail_on_drift=args.fail_on_legacy_auto_submission,
        )
        print(
            drift_message,
            file=sys.stderr if (drift_report.has_drift or drift_report.queue_saturated) else sys.stdout,
        )

    summary_path = args.step_summary_file or os.environ.get("GITHUB_STEP_SUMMARY") or None
    if summary_path and (check_drift or args.step_summary_file):
        write_step_summary(
            summary_path,
            format_step_summary_markdown(
                deleted,
                freed_bytes,
                dry_run=args.dry_run,
                drift_report=drift_report,
                fail_on_drift=args.fail_on_legacy_auto_submission,
            ),
        )

    if drift_report is not None and drift_report.has_drift and args.fail_on_legacy_auto_submission:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
