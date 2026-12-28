#!/usr/bin/env python3
"""Idempotent local administrator CLI for GitHub Default Setup cutover.

Executes the Linkpoint-Android GitHub Default Setup cutover locally outside the
GitHub Actions runner pool so runner starvation cannot block recovery:

1. Safe ``--dry-run`` default inspects ``dynamic/github-code-scanning/codeql``
   and ``dynamic/dependency-graph/auto-submission`` states, counts queued and
   in-progress ``dynamic/*`` runs, and previews non-main ``*-temurin-gradle-*``
   cache savings via ``tools/ci/prune_actions_caches.py`` without mutating
   GitHub state.
2. Live mode (``--no-dry-run``):
   - Disables CodeQL Default Setup via
     ``PATCH /repos/<owner>/<repo>/code-scanning/default-setup``
     (``state=not-configured``) and verifies that the API reports
     ``not-configured``.
   - Checks whether ``dynamic/dependency-graph/auto-submission`` is still
     active and prints the exact GitHub Settings UI path from
     ``docs/CI-DEFAULT-SETUP-CUTOVER.md`` when manual toggling is required.
   - Cancels both ``queued`` and ``in_progress`` runs whose workflow path starts
     with ``dynamic/`` (reusing strict prefix validation from
     ``tools/ci/drain_dynamic_runs.py`` so repository workflows under
     ``.github/workflows/`` are never cancelled).
   - Invokes ``tools/ci/prune_actions_caches.py`` locally with
     ``--check-legacy-auto-submission`` to delete non-main
     ``*-temurin-gradle-*`` caches immediately.
   - Optionally triggers and verifies smoke runs of
     ``.github/workflows/codeql.yml`` and
     ``.github/workflows/dependency-submission.yml`` on ``main``.
   - Prints a post-cutover health summary covering queue depth, cache usage,
     and workflow states.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from typing import Callable, Iterable, Sequence

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from drain_dynamic_runs import (
    CUTOVER_RUNBOOK_PATH,
    DYNAMIC_WORKFLOW_PATH_PREFIX,
    cancel_workflow_run,
    is_dynamic_workflow_path,
)

DEFAULT_REPO = "Kaleaon/Linkpoint-Android"
CODEQL_DYNAMIC_WORKFLOW_PATH = "dynamic/github-code-scanning/codeql"
AUTO_SUBMISSION_WORKFLOW_PATH = "dynamic/dependency-graph/auto-submission"
REPLACEMENT_WORKFLOWS: tuple[str, ...] = ("codeql.yml", "dependency-submission.yml")
CANCELLABLE_RUN_STATUSES: tuple[str, ...] = ("queued", "in_progress")
DEFAULT_MAX_TOTAL_MIB = 7168
DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES = 0
DEFAULT_SMOKE_REF = "main"
DEFAULT_SMOKE_WAIT_SECONDS = 600
DEFAULT_SMOKE_POLL_INTERVAL = 15
BYTES_PER_MIB = 1024 * 1024
PRUNE_CACHES_SCRIPT = SCRIPT_DIR / "prune_actions_caches.py"


@dataclass(frozen=True)
class DynamicWorkflowState:
    path: str
    found: bool
    workflow_id: int | None
    name: str | None
    state: str | None
    active: bool


@dataclass(frozen=True)
class ActiveDynamicRun:
    run_id: int
    status: str
    path: str
    name: str
    head_branch: str
    created_at: str
    html_url: str


@dataclass(frozen=True)
class DynamicRunDrainPlan:
    total_queued: int
    total_in_progress: int
    matching_runs: tuple[ActiveDynamicRun, ...]
    workflow_path_filter: str | None = None

    @property
    def matching_count(self) -> int:
        return len(self.matching_runs)

    @property
    def dynamic_queued(self) -> int:
        return sum(1 for r in self.matching_runs if r.status == "queued")

    @property
    def dynamic_in_progress(self) -> int:
        return sum(1 for r in self.matching_runs if r.status == "in_progress")

    @property
    def counts_by_path(self) -> tuple[tuple[str, int], ...]:
        counts: dict[str, int] = {}
        for run in self.matching_runs:
            counts[run.path] = counts.get(run.path, 0) + 1
        return tuple(sorted(counts.items(), key=lambda pair: (-pair[1], pair[0])))


@dataclass(frozen=True)
class CacheSnapshot:
    active_caches_count: int
    active_caches_size_bytes: int
    non_main_temurin_count: int
    non_main_temurin_bytes: int
    budget_mib: int = DEFAULT_MAX_TOTAL_MIB

    @property
    def active_caches_size_mib(self) -> float:
        return self.active_caches_size_bytes / BYTES_PER_MIB

    @property
    def non_main_temurin_mib(self) -> float:
        return self.non_main_temurin_bytes / BYTES_PER_MIB

    @property
    def within_budget(self) -> bool:
        return self.active_caches_size_bytes <= self.budget_mib * BYTES_PER_MIB


@dataclass(frozen=True)
class SmokeRunResult:
    workflow: str
    ref: str
    status: str
    conclusion: str | None = None
    run_id: int | None = None
    html_url: str | None = None
    error: str | None = None

    @property
    def passed(self) -> bool:
        if self.status in ("dry-run", "dispatched"):
            return True
        return self.status == "completed" and self.conclusion == "success"


@dataclass(frozen=True)
class CutoverHealthSummary:
    repo: str
    dry_run: bool
    codeql_default_setup_state: str
    codeql_workflow: DynamicWorkflowState
    auto_submission_workflow: DynamicWorkflowState
    queue_plan: DynamicRunDrainPlan
    cache_snapshot: CacheSnapshot | None
    cancelled_run_ids: tuple[int, ...] = ()
    failed_cancel_run_ids: tuple[int, ...] = ()
    prune_returncode: int | None = None
    smoke_results: tuple[SmokeRunResult, ...] = ()

    @property
    def all_checks_passed(self) -> bool:
        if self.dry_run:
            return True
        if self.codeql_default_setup_state != "not-configured":
            return False
        if self.codeql_workflow.active:
            return False
        if self.auto_submission_workflow.active:
            return False
        if self.queue_plan.matching_count > 0:
            return False
        if self.prune_returncode is not None and self.prune_returncode != 0:
            return False
        if self.cache_snapshot is not None:
            if not self.cache_snapshot.within_budget:
                return False
            if self.cache_snapshot.non_main_temurin_count > 0:
                return False
        if any(not result.passed for result in self.smoke_results):
            return False
        return True


def is_temurin_gradle_cache_key(key: str | None) -> bool:
    return "-temurin-gradle-" in str(key or "").strip()


def inspect_dynamic_workflow(
    raw_workflows: Sequence[dict],
    workflow_path: str,
) -> DynamicWorkflowState:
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

    if matched is None:
        return DynamicWorkflowState(
            path=workflow_path,
            found=False,
            workflow_id=None,
            name=None,
            state=None,
            active=False,
        )

    workflow_id: int | None = None
    raw_id = matched.get("id")
    if raw_id is not None:
        try:
            workflow_id = int(raw_id)
        except (TypeError, ValueError):
            workflow_id = None
    raw_name = matched.get("name")
    name = str(raw_name).strip() if raw_name is not None else None
    raw_state = matched.get("state")
    state = str(raw_state).strip() if raw_state is not None else None
    active = (state or "").lower() == "active"

    return DynamicWorkflowState(
        path=workflow_path,
        found=True,
        workflow_id=workflow_id,
        name=name,
        state=state,
        active=active,
    )


def select_active_dynamic_runs(
    raw_runs: Iterable[dict],
    *,
    workflow_path_filter: str | None = None,
) -> DynamicRunDrainPlan:
    """Select ``queued`` and ``in_progress`` runs strictly under ``dynamic/``.

    Reuses ``is_dynamic_workflow_path`` from ``tools/ci/drain_dynamic_runs.py``
    so repository workflows under ``.github/workflows/`` are never selected.
    """
    normalized_filter = (workflow_path_filter or "").strip() or None
    if normalized_filter is not None and not is_dynamic_workflow_path(normalized_filter):
        raise ValueError(
            f"workflow_path_filter must start with {DYNAMIC_WORKFLOW_PATH_PREFIX!r} "
            f"(got {normalized_filter!r})"
        )

    total_queued = 0
    total_in_progress = 0
    matched_by_id: dict[int, ActiveDynamicRun] = {}

    for item in raw_runs:
        if not isinstance(item, dict):
            continue
        status = str(item.get("status") or "").strip().lower()
        if status not in CANCELLABLE_RUN_STATUSES:
            continue
        if status == "queued":
            total_queued += 1
        elif status == "in_progress":
            total_in_progress += 1

        path = str(item.get("path") or "").strip()
        if not is_dynamic_workflow_path(path):
            continue
        if normalized_filter is not None and path != normalized_filter:
            continue

        raw_id = item.get("id")
        if raw_id is None:
            continue
        try:
            run_id = int(raw_id)
        except (TypeError, ValueError):
            continue
        if run_id <= 0:
            continue

        matched_by_id[run_id] = ActiveDynamicRun(
            run_id=run_id,
            status=status,
            path=path,
            name=str(item.get("name") or "").strip(),
            head_branch=str(item.get("head_branch") or "").strip(),
            created_at=str(item.get("created_at") or "").strip(),
            html_url=str(item.get("html_url") or "").strip(),
        )

    ordered = tuple(
        sorted(
            matched_by_id.values(),
            key=lambda r: (0 if r.status == "queued" else 1, r.created_at, r.run_id),
        )
    )
    return DynamicRunDrainPlan(
        total_queued=total_queued,
        total_in_progress=total_in_progress,
        matching_runs=ordered,
        workflow_path_filter=normalized_filter,
    )


def summarize_cache_snapshot(
    usage_payload: dict | None,
    raw_caches: Iterable[dict],
    *,
    main_ref: str = "refs/heads/main",
    budget_mib: int = DEFAULT_MAX_TOTAL_MIB,
) -> CacheSnapshot:
    cache_list = [item for item in raw_caches if isinstance(item, dict)]
    non_main_temurin_count = 0
    non_main_temurin_bytes = 0
    total_bytes_from_list = 0

    for item in cache_list:
        size = int(item.get("size_in_bytes") or 0)
        total_bytes_from_list += max(0, size)
        ref = str(item.get("ref") or "").strip()
        key = str(item.get("key") or "").strip()
        if ref != main_ref and is_temurin_gradle_cache_key(key):
            non_main_temurin_count += 1
            non_main_temurin_bytes += max(0, size)

    if isinstance(usage_payload, dict) and "active_caches_size_in_bytes" in usage_payload:
        active_count = int(usage_payload.get("active_caches_count") or len(cache_list))
        active_bytes = int(usage_payload.get("active_caches_size_in_bytes") or 0)
    else:
        active_count = len(cache_list)
        active_bytes = total_bytes_from_list

    return CacheSnapshot(
        active_caches_count=active_count,
        active_caches_size_bytes=active_bytes,
        non_main_temurin_count=non_main_temurin_count,
        non_main_temurin_bytes=non_main_temurin_bytes,
        budget_mib=budget_mib,
    )


def format_auto_submission_manual_instructions(repo: str) -> str:
    """Return the exact GitHub Settings UI instructions from docs/CI-DEFAULT-SETUP-CUTOVER.md."""
    return (
        f"Manual action required to disable `{AUTO_SUBMISSION_WORKFLOW_PATH}` in {repo}\n"
        f"(see {CUTOVER_RUNBOOK_PATH}):\n"
        "  1. Open Settings -> Code security -> Dependency graph -> "
        "Automatic dependency submission\n"
        "     (on older GitHub navigation layouts: Settings -> Code security and analysis -> "
        f"Dependency graph -> Automatic dependency submission) in {repo}.\n"
        "  2. Click Disable next to Automatic dependency submission.\n"
        "  3. Keep Dependency graph and Dependabot alerts / security updates Enabled so "
        "snapshots uploaded by .github/workflows/dependency-submission.yml continue "
        "powering vulnerability alerts."
    )


def _run_gh_json(args: Sequence[str], *, allow_error: bool = False) -> tuple[int, object, str]:
    proc = subprocess.run(
        ["gh", *args],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        if allow_error:
            return proc.returncode, None, proc.stderr.strip()
        raise RuntimeError(
            f"gh {' '.join(args)} failed (exit {proc.returncode}): {proc.stderr.strip()}"
        )
    stdout = (proc.stdout or "").strip()
    if not stdout:
        return 0, {}, ""
    return 0, json.loads(stdout), ""


def fetch_codeql_default_setup_state(repo: str) -> str:
    rc, payload, err = _run_gh_json(
        [
            "api",
            "-H",
            "Accept: application/vnd.github+json",
            f"repos/{repo}/code-scanning/default-setup",
        ],
        allow_error=True,
    )
    if rc != 0:
        return f"unavailable ({err or f'exit {rc}'})"
    if isinstance(payload, dict):
        state = str(payload.get("state") or "").strip()
        if state:
            return state
    return "unknown"


def disable_codeql_default_setup(repo: str) -> str:
    """Disable CodeQL Default Setup via REST API and verify ``not-configured``."""
    _run_gh_json(
        [
            "api",
            "--method",
            "PATCH",
            "-H",
            "Accept: application/vnd.github+json",
            f"repos/{repo}/code-scanning/default-setup",
            "-f",
            "state=not-configured",
        ],
        allow_error=False,
    )
    return fetch_codeql_default_setup_state(repo)


def fetch_repository_workflows(repo: str) -> list[dict]:
    _, pages, _ = _run_gh_json(
        [
            "api",
            "--paginate",
            "--slurp",
            f"repos/{repo}/actions/workflows?per_page=100",
        ]
    )
    workflows: list[dict] = []
    if isinstance(pages, list):
        for page in pages:
            if isinstance(page, dict) and isinstance(page.get("workflows"), list):
                workflows.extend(page["workflows"])
    return workflows


def fetch_active_workflow_runs(repo: str) -> list[dict]:
    runs: list[dict] = []
    for status in CANCELLABLE_RUN_STATUSES:
        _, pages, _ = _run_gh_json(
            [
                "api",
                "--paginate",
                "--slurp",
                f"repos/{repo}/actions/runs?status={status}&per_page=100",
            ]
        )
        if isinstance(pages, list):
            for page in pages:
                if isinstance(page, dict) and isinstance(page.get("workflow_runs"), list):
                    runs.extend(page["workflow_runs"])
    return runs


def fetch_cache_usage(repo: str) -> dict | None:
    rc, payload, _ = _run_gh_json(
        ["api", f"repos/{repo}/actions/cache/usage"],
        allow_error=True,
    )
    if rc == 0 and isinstance(payload, dict):
        return payload
    return None


def fetch_repository_caches(repo: str) -> list[dict]:
    _, pages, _ = _run_gh_json(
        [
            "api",
            "--paginate",
            "--slurp",
            f"repos/{repo}/actions/caches?per_page=100",
        ]
    )
    caches: list[dict] = []
    if isinstance(pages, list):
        for page in pages:
            if isinstance(page, dict) and isinstance(page.get("actions_caches"), list):
                caches.extend(page["actions_caches"])
    return caches


def cancel_dynamic_runs(
    repo: str,
    plan: DynamicRunDrainPlan,
    *,
    cancel_fn: Callable[[str, int], bool] = cancel_workflow_run,
) -> tuple[list[int], list[int]]:
    cancelled: list[int] = []
    failed: list[int] = []
    for run in plan.matching_runs:
        # Defense-in-depth: never cancel anything outside dynamic/.
        if not is_dynamic_workflow_path(run.path):
            raise ValueError(f"Refusing to cancel non-dynamic workflow path: {run.path!r}")
        if cancel_fn(repo, run.run_id):
            print(
                f"Cancelled {run.status} dynamic run {run.run_id} "
                f"({run.path}, branch={run.head_branch or 'unknown'})"
            )
            cancelled.append(run.run_id)
        else:
            print(
                f"Failed to cancel {run.status} dynamic run {run.run_id} ({run.path}); "
                "already completed or unavailable.",
                file=sys.stderr,
            )
            failed.append(run.run_id)
    return cancelled, failed


def run_local_cache_prune(
    repo: str,
    *,
    dry_run: bool,
    max_total_mib: int = DEFAULT_MAX_TOTAL_MIB,
    temurin_in_flight_buffer_minutes: int = DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES,
    prune_script: Path = PRUNE_CACHES_SCRIPT,
) -> subprocess.CompletedProcess[str]:
    cmd = [
        sys.executable,
        str(prune_script),
        "--repo",
        repo,
        "--max-total-mib",
        str(max_total_mib),
        "--temurin-in-flight-buffer-minutes",
        str(temurin_in_flight_buffer_minutes),
        "--check-legacy-auto-submission",
    ]
    if dry_run:
        cmd.append("--dry-run")

    # Avoid double-appending prune_actions_caches summary into GITHUB_STEP_SUMMARY
    # when cutover_default_setup writes its own unified summary.
    env = os.environ.copy()
    env.pop("GITHUB_STEP_SUMMARY", None)

    return subprocess.run(
        cmd,
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )


def _fetch_latest_dispatch_run(repo: str, workflow: str, ref: str) -> dict | None:
    rc, payload, _ = _run_gh_json(
        [
            "api",
            f"repos/{repo}/actions/workflows/{workflow}/runs"
            f"?branch={ref}&event=workflow_dispatch&per_page=5",
        ],
        allow_error=True,
    )
    if rc != 0 or not isinstance(payload, dict):
        return None
    runs = payload.get("workflow_runs")
    if not isinstance(runs, list) or not runs:
        return None
    valid = [r for r in runs if isinstance(r, dict) and r.get("id") is not None]
    if not valid:
        return None
    valid.sort(key=lambda r: int(r["id"]), reverse=True)
    return valid[0]


def trigger_and_verify_smoke_run(
    repo: str,
    workflow: str,
    *,
    ref: str = DEFAULT_SMOKE_REF,
    wait_seconds: int = DEFAULT_SMOKE_WAIT_SECONDS,
    poll_interval: int = DEFAULT_SMOKE_POLL_INTERVAL,
    sleep_fn: Callable[[float], None] = time.sleep,
) -> SmokeRunResult:
    previous = _fetch_latest_dispatch_run(repo, workflow, ref)
    previous_id = int(previous["id"]) if previous is not None else 0

    proc = subprocess.run(
        ["gh", "workflow", "run", workflow, "--repo", repo, "--ref", ref],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        return SmokeRunResult(
            workflow=workflow,
            ref=ref,
            status="dispatch_failed",
            error=proc.stderr.strip() or f"gh workflow run exited {proc.returncode}",
        )

    if wait_seconds <= 0:
        return SmokeRunResult(workflow=workflow, ref=ref, status="dispatched")

    deadline = time.monotonic() + wait_seconds
    tracked_run_id: int | None = None
    last_status = "pending"
    last_url: str | None = None

    while True:
        latest = _fetch_latest_dispatch_run(repo, workflow, ref)
        if latest is not None:
            run_id = int(latest["id"])
            if tracked_run_id is None and run_id > previous_id:
                tracked_run_id = run_id
            if tracked_run_id is not None and run_id == tracked_run_id:
                last_status = str(latest.get("status") or "unknown").strip().lower()
                last_url = str(latest.get("html_url") or "").strip() or None
                if last_status == "completed":
                    conclusion = str(latest.get("conclusion") or "unknown").strip().lower()
                    return SmokeRunResult(
                        workflow=workflow,
                        ref=ref,
                        status="completed",
                        conclusion=conclusion,
                        run_id=tracked_run_id,
                        html_url=last_url,
                    )

        if time.monotonic() >= deadline:
            return SmokeRunResult(
                workflow=workflow,
                ref=ref,
                status="timed_out",
                run_id=tracked_run_id,
                html_url=last_url,
                error=f"Timed out after {wait_seconds}s (last status: {last_status})",
            )
        sleep_fn(min(poll_interval, max(0.0, deadline - time.monotonic())))


def format_health_summary(summary: CutoverHealthSummary) -> str:
    mode_label = "DRY-RUN PREVIEW" if summary.dry_run else (
        "PASS" if summary.all_checks_passed else "FAIL / ACTION REQUIRED"
    )
    codeql_wf_state = (
        summary.codeql_workflow.state
        or ("unknown" if summary.codeql_workflow.found else "not found")
    )
    auto_sub_state = (
        summary.auto_submission_workflow.state
        or ("unknown" if summary.auto_submission_workflow.found else "not found")
    )
    lines = [
        f"### Default Setup Cutover Health Summary ({mode_label})",
        "",
        f"- **Repository:** `{summary.repo}`",
        f"- **CodeQL Default Setup API:** `{summary.codeql_default_setup_state}`",
        f"- **Workflow `{CODEQL_DYNAMIC_WORKFLOW_PATH}`:** `{codeql_wf_state}`",
        f"- **Workflow `{AUTO_SUBMISSION_WORKFLOW_PATH}`:** `{auto_sub_state}`",
        (
            f"- **Active `dynamic/*` runs:** queued={summary.queue_plan.dynamic_queued} "
            f"(of {summary.queue_plan.total_queued} total queued), "
            f"in_progress={summary.queue_plan.dynamic_in_progress} "
            f"(of {summary.queue_plan.total_in_progress} total in_progress)"
        ),
    ]
    if summary.queue_plan.counts_by_path:
        breakdown = ", ".join(
            f"`{path}`: {count}" for path, count in summary.queue_plan.counts_by_path
        )
        lines.append(f"  - Breakdown: {breakdown}")
    if summary.cancelled_run_ids or summary.failed_cancel_run_ids:
        lines.append(
            f"- **Dynamic runs cancelled this invocation:** {len(summary.cancelled_run_ids)}"
            + (
                f" ({len(summary.failed_cancel_run_ids)} failed/already completed)"
                if summary.failed_cancel_run_ids
                else ""
            )
        )
    if summary.cache_snapshot is not None:
        cs = summary.cache_snapshot
        budget_status = "OK" if cs.within_budget else "OVER BUDGET"
        lines.append(
            f"- **Actions cache usage:** {cs.active_caches_size_mib:.1f} MiB / "
            f"{cs.budget_mib} MiB ({cs.active_caches_count} active cache(s), {budget_status})"
        )
        lines.append(
            f"- **Non-main `*-temurin-gradle-*` caches:** "
            f"{cs.non_main_temurin_mib:.1f} MiB ({cs.non_main_temurin_count} entry(ies))"
        )
    if summary.smoke_results:
        lines.append("- **Replacement workflow smoke runs:**")
        for result in summary.smoke_results:
            detail = result.conclusion or result.status
            if result.error:
                detail = f"{detail} ({result.error})"
            run_suffix = f" [run {result.run_id}]" if result.run_id is not None else ""
            lines.append(f"  - `{result.workflow}` (`{result.ref}`){run_suffix}: `{detail}`")
    lines.append(f"- **Runbook:** `{CUTOVER_RUNBOOK_PATH}`")
    return "\n".join(lines) + "\n"


def write_step_summary(summary_path: str | None, markdown: str) -> None:
    if not summary_path:
        return
    path = Path(summary_path)
    with path.open("a", encoding="utf-8") as handle:
        handle.write(markdown)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description=(
            "Idempotent local administrator CLI to complete GitHub Default Setup "
            "cutover, drain dynamic/* runs, prune non-main temurin Gradle caches, "
            "and verify replacement workflows (defaults to --dry-run)."
        ),
    )
    parser.add_argument(
        "--repo",
        default=DEFAULT_REPO,
        help=f"GitHub repository in owner/name format (default: {DEFAULT_REPO}).",
    )
    parser.add_argument(
        "--dry-run",
        action=argparse.BooleanOptionalAction,
        default=True,
        help=(
            "Inspect dynamic workflow states, queued/in-progress dynamic/* runs, "
            "and cache prune savings without mutating GitHub state "
            "(default: --dry-run; pass --no-dry-run to execute live cutover)."
        ),
    )
    parser.add_argument(
        "--workflow-path",
        default=None,
        help=(
            "Optional exact dynamic/* workflow path filter for run cancellation "
            "(for example 'dynamic/dependency-graph/auto-submission')."
        ),
    )
    parser.add_argument(
        "--max-total-mib",
        type=int,
        default=DEFAULT_MAX_TOTAL_MIB,
        help=f"Actions cache budget in MiB (default: {DEFAULT_MAX_TOTAL_MIB}).",
    )
    parser.add_argument(
        "--temurin-in-flight-buffer-minutes",
        type=int,
        default=DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES,
        help=(
            "In-flight safety buffer in minutes passed to prune_actions_caches.py "
            f"(default: {DEFAULT_TEMURIN_IN_FLIGHT_BUFFER_MINUTES})."
        ),
    )
    parser.add_argument(
        "--skip-drain",
        action="store_true",
        help="Skip cancelling queued and in-progress dynamic/* runs.",
    )
    parser.add_argument(
        "--skip-cache-prune",
        action="store_true",
        help="Skip invoking tools/ci/prune_actions_caches.py.",
    )
    parser.add_argument(
        "--trigger-smoke-runs",
        action="store_true",
        help=(
            "Trigger and verify workflow_dispatch smoke runs of codeql.yml and "
            "dependency-submission.yml on --smoke-ref (live mode only)."
        ),
    )
    parser.add_argument(
        "--smoke-ref",
        default=DEFAULT_SMOKE_REF,
        help=f"Git ref for replacement workflow smoke runs (default: {DEFAULT_SMOKE_REF}).",
    )
    parser.add_argument(
        "--smoke-wait-seconds",
        type=int,
        default=DEFAULT_SMOKE_WAIT_SECONDS,
        help=(
            "Maximum seconds to wait for each smoke run to complete; 0 dispatches "
            f"without polling (default: {DEFAULT_SMOKE_WAIT_SECONDS})."
        ),
    )
    parser.add_argument(
        "--smoke-poll-interval",
        type=int,
        default=DEFAULT_SMOKE_POLL_INTERVAL,
        help=f"Polling interval in seconds for smoke runs (default: {DEFAULT_SMOKE_POLL_INTERVAL}).",
    )
    parser.add_argument(
        "--non-interactive",
        action="store_true",
        help="Never prompt on stdin when manual Automatic Dependency Submission toggling is required.",
    )
    parser.add_argument(
        "--step-summary-file",
        default=None,
        help=(
            "Optional path to append the Markdown health summary "
            "(defaults to GITHUB_STEP_SUMMARY when set)."
        ),
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.max_total_mib < 0:
        parser.error("--max-total-mib must be >= 0")
    if args.temurin_in_flight_buffer_minutes < 0:
        parser.error("--temurin-in-flight-buffer-minutes must be >= 0")
    if args.smoke_wait_seconds < 0:
        parser.error("--smoke-wait-seconds must be >= 0")
    if args.smoke_poll_interval <= 0:
        parser.error("--smoke-poll-interval must be > 0")

    workflow_path_filter = (args.workflow_path or "").strip() or None
    if workflow_path_filter is not None and not is_dynamic_workflow_path(workflow_path_filter):
        parser.error(
            f"--workflow-path must start with {DYNAMIC_WORKFLOW_PATH_PREFIX!r} "
            f"(got {workflow_path_filter!r})"
        )

    repo = args.repo
    dry_run = bool(args.dry_run)

    # 1. Inspect current Default Setup and dynamic workflow states.
    codeql_state = fetch_codeql_default_setup_state(repo)
    raw_workflows = fetch_repository_workflows(repo)
    codeql_wf = inspect_dynamic_workflow(raw_workflows, CODEQL_DYNAMIC_WORKFLOW_PATH)
    auto_sub_wf = inspect_dynamic_workflow(raw_workflows, AUTO_SUBMISSION_WORKFLOW_PATH)

    print(f"Repository: {repo} ({'dry-run' if dry_run else 'live'})")
    print(f"CodeQL Default Setup API state: {codeql_state}")
    print(
        f"Workflow {CODEQL_DYNAMIC_WORKFLOW_PATH}: "
        f"state={codeql_wf.state or ('unknown' if codeql_wf.found else 'not found')}"
    )
    print(
        f"Workflow {AUTO_SUBMISSION_WORKFLOW_PATH}: "
        f"state={auto_sub_wf.state or ('unknown' if auto_sub_wf.found else 'not found')}"
    )

    # 2. Disable CodeQL Default Setup in live mode and verify not-configured.
    if dry_run:
        if codeql_state != "not-configured":
            print(
                f"[dry-run] Would PATCH repos/{repo}/code-scanning/default-setup "
                "with state=not-configured and verify state == 'not-configured'."
            )
    else:
        if codeql_state == "not-configured":
            print("CodeQL Default Setup is already 'not-configured' (idempotent no-op).")
        else:
            print(
                f"Disabling CodeQL Default Setup via PATCH "
                f"repos/{repo}/code-scanning/default-setup (state=not-configured)..."
            )
            try:
                codeql_state = disable_codeql_default_setup(repo)
            except RuntimeError as exc:
                print(f"ERROR: {exc}", file=sys.stderr)
                return 1
            print(f"Verified CodeQL Default Setup API state: {codeql_state}")

    # 3. Check Automatic Dependency Submission and print exact Settings UI path if active.
    if auto_sub_wf.active:
        print(format_auto_submission_manual_instructions(repo))
        if not dry_run and not args.non_interactive and sys.stdin.isatty():
            try:
                input(
                    "Press Enter after disabling Automatic dependency submission in GitHub "
                    "Settings to re-check workflow state (or Ctrl+C to abort): "
                )
            except EOFError:
                pass
            raw_workflows = fetch_repository_workflows(repo)
            codeql_wf = inspect_dynamic_workflow(raw_workflows, CODEQL_DYNAMIC_WORKFLOW_PATH)
            auto_sub_wf = inspect_dynamic_workflow(raw_workflows, AUTO_SUBMISSION_WORKFLOW_PATH)
            print(
                f"Re-checked {AUTO_SUBMISSION_WORKFLOW_PATH}: "
                f"state={auto_sub_wf.state or ('unknown' if auto_sub_wf.found else 'not found')}"
            )

    # 4. Inspect and (in live mode) cancel queued & in_progress dynamic/* runs.
    raw_active_runs = fetch_active_workflow_runs(repo)
    drain_plan = select_active_dynamic_runs(
        raw_active_runs,
        workflow_path_filter=workflow_path_filter,
    )
    print(
        f"Active runs in {repo}: "
        f"queued dynamic/*={drain_plan.dynamic_queued}/{drain_plan.total_queued}, "
        f"in_progress dynamic/*={drain_plan.dynamic_in_progress}/{drain_plan.total_in_progress}."
    )
    for path, count in drain_plan.counts_by_path:
        print(f"  - {path}: {count}")

    cancelled_ids: list[int] = []
    failed_cancel_ids: list[int] = []
    if args.skip_drain:
        print("Skipping dynamic/* run cancellation (--skip-drain).")
    elif dry_run:
        for run in drain_plan.matching_runs:
            print(
                f"[dry-run] Would cancel {run.status} dynamic run {run.run_id} "
                f"({run.path}, branch={run.head_branch or 'unknown'}, created_at={run.created_at})"
            )
    else:
        cancelled_ids, failed_cancel_ids = cancel_dynamic_runs(repo, drain_plan)

    # 5. Invoke tools/ci/prune_actions_caches.py locally with --check-legacy-auto-submission.
    prune_rc: int | None = None
    if args.skip_cache_prune:
        print("Skipping local Actions cache pruning (--skip-cache-prune).")
    else:
        prune_proc = run_local_cache_prune(
            repo,
            dry_run=dry_run,
            max_total_mib=args.max_total_mib,
            temurin_in_flight_buffer_minutes=args.temurin_in_flight_buffer_minutes,
        )
        prune_rc = prune_proc.returncode
        if prune_proc.stdout:
            sys.stdout.write(prune_proc.stdout)
            if not prune_proc.stdout.endswith("\n"):
                sys.stdout.write("\n")
        if prune_proc.stderr:
            sys.stderr.write(prune_proc.stderr)
            if not prune_proc.stderr.endswith("\n"):
                sys.stderr.write("\n")

    # 6. Optional smoke runs for replacement workflows on main.
    smoke_results: list[SmokeRunResult] = []
    if args.trigger_smoke_runs:
        if dry_run:
            for wf in REPLACEMENT_WORKFLOWS:
                print(
                    f"[dry-run] Would dispatch smoke run: gh workflow run {wf} "
                    f"--repo {repo} --ref {args.smoke_ref}"
                )
                smoke_results.append(
                    SmokeRunResult(workflow=wf, ref=args.smoke_ref, status="dry-run")
                )
        else:
            for wf in REPLACEMENT_WORKFLOWS:
                print(f"Triggering smoke run for {wf} on {args.smoke_ref}...")
                result = trigger_and_verify_smoke_run(
                    repo,
                    wf,
                    ref=args.smoke_ref,
                    wait_seconds=args.smoke_wait_seconds,
                    poll_interval=args.smoke_poll_interval,
                )
                smoke_results.append(result)
                print(
                    f"Smoke run {wf} ({args.smoke_ref}): "
                    f"status={result.status}, conclusion={result.conclusion or 'n/a'}"
                )

    # 7. Gather post-cutover health snapshot.
    if dry_run:
        final_codeql_state = codeql_state
        final_codeql_wf = codeql_wf
        final_auto_sub_wf = auto_sub_wf
        final_queue_plan = drain_plan
    else:
        final_codeql_state = fetch_codeql_default_setup_state(repo)
        post_workflows = fetch_repository_workflows(repo)
        final_codeql_wf = inspect_dynamic_workflow(post_workflows, CODEQL_DYNAMIC_WORKFLOW_PATH)
        final_auto_sub_wf = inspect_dynamic_workflow(post_workflows, AUTO_SUBMISSION_WORKFLOW_PATH)
        post_runs = fetch_active_workflow_runs(repo)
        final_queue_plan = select_active_dynamic_runs(
            post_runs,
            workflow_path_filter=workflow_path_filter,
        )

    cache_usage = fetch_cache_usage(repo)
    raw_caches = fetch_repository_caches(repo)
    cache_snapshot = summarize_cache_snapshot(
        cache_usage,
        raw_caches,
        budget_mib=args.max_total_mib,
    )

    health_summary = CutoverHealthSummary(
        repo=repo,
        dry_run=dry_run,
        codeql_default_setup_state=final_codeql_state,
        codeql_workflow=final_codeql_wf,
        auto_submission_workflow=final_auto_sub_wf,
        queue_plan=final_queue_plan,
        cache_snapshot=cache_snapshot,
        cancelled_run_ids=tuple(cancelled_ids),
        failed_cancel_run_ids=tuple(failed_cancel_ids),
        prune_returncode=prune_rc,
        smoke_results=tuple(smoke_results),
    )
    summary_md = format_health_summary(health_summary)
    print()
    sys.stdout.write(summary_md)

    summary_path = args.step_summary_file or os.environ.get("GITHUB_STEP_SUMMARY") or None
    if summary_path:
        write_step_summary(summary_path, summary_md)

    return 0 if health_summary.all_checks_passed else 1


if __name__ == "__main__":
    sys.exit(main())
