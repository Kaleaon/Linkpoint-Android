#!/usr/bin/env python3
"""Inspect and drain queued (and optionally in-progress) GitHub dynamic/* workflow runs for Linkpoint-Android.

Provides a safe, opt-in queue-drain helper used by `.github/workflows/drain-dynamic-runs.yml`
after disabling GitHub Default Setup toggles (`dynamic/dependency-graph/auto-submission`
and `dynamic/github-code-scanning/codeql`):

- Strictly filters to workflow runs whose `path` starts with `dynamic/` (never cancelling
  repository workflows under `.github/workflows/`), targeting `status == "queued"` by default
  and optionally `status == "in_progress"` when `--include-in-progress` is passed.
- Defaults to dry-run mode (`--dry-run`); only invokes GitHub's cancel API when
  `--no-dry-run` is explicitly passed AND the matching run count exceeds
  `--min-queued-threshold` (default `10`).
- Writes a concise Markdown summary to `GITHUB_STEP_SUMMARY` (or `--step-summary-file`)
  referencing `docs/CI-DEFAULT-SETUP-CUTOVER.md`.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import os
from pathlib import Path
import subprocess
import sys
from typing import Iterable

DYNAMIC_WORKFLOW_PATH_PREFIX = "dynamic/"
DEFAULT_MIN_QUEUED_THRESHOLD = 10
CUTOVER_RUNBOOK_PATH = "docs/CI-DEFAULT-SETUP-CUTOVER.md"


@dataclass(frozen=True)
class QueuedDynamicRun:
    run_id: int
    path: str
    name: str
    head_branch: str
    created_at: str
    html_url: str
    status: str = "queued"


@dataclass(frozen=True)
class DrainPlan:
    total_queued_runs: int
    matching_runs: tuple[QueuedDynamicRun, ...]
    min_queued_threshold: int
    workflow_path_filter: str | None = None
    include_in_progress: bool = False
    total_in_progress_runs: int = 0

    @property
    def matching_count(self) -> int:
        return len(self.matching_runs)

    @property
    def queued_matching_count(self) -> int:
        return sum(1 for run in self.matching_runs if run.status == "queued")

    @property
    def in_progress_matching_count(self) -> int:
        return sum(1 for run in self.matching_runs if run.status == "in_progress")

    @property
    def threshold_exceeded(self) -> bool:
        return self.matching_count > self.min_queued_threshold

    @property
    def counts_by_path(self) -> tuple[tuple[str, int], ...]:
        counts: dict[str, int] = {}
        for run in self.matching_runs:
            counts[run.path] = counts.get(run.path, 0) + 1
        return tuple(sorted(counts.items(), key=lambda pair: (-pair[1], pair[0])))


def is_dynamic_workflow_path(path: str | None) -> bool:
    """Return True iff ``path`` is a GitHub managed ``dynamic/*`` workflow path."""
    cleaned = str(path or "").strip()
    return cleaned.startswith(DYNAMIC_WORKFLOW_PATH_PREFIX) and len(cleaned) > len(
        DYNAMIC_WORKFLOW_PATH_PREFIX
    )


def select_dynamic_runs_to_cancel(
    raw_queued_runs: Iterable[dict],
    *,
    min_queued_threshold: int = DEFAULT_MIN_QUEUED_THRESHOLD,
    workflow_path_filter: str | None = None,
    include_in_progress: bool = False,
) -> DrainPlan:
    """Select ``queued`` (and optionally ``in_progress``) ``dynamic/*`` workflow runs for cancellation.

    Never selects runs outside ``dynamic/`` or runs outside the allowed status set.
    """
    normalized_filter = (workflow_path_filter or "").strip() or None
    if normalized_filter is not None and not is_dynamic_workflow_path(normalized_filter):
        raise ValueError(
            f"workflow_path_filter must start with {DYNAMIC_WORKFLOW_PATH_PREFIX!r} "
            f"(got {normalized_filter!r})"
        )

    allowed_statuses = ("queued", "in_progress") if include_in_progress else ("queued",)
    total_queued = 0
    total_in_progress = 0
    matched_by_id: dict[int, QueuedDynamicRun] = {}
    for item in raw_queued_runs:
        if not isinstance(item, dict):
            continue
        status = str(item.get("status") or "").strip().lower()
        if status == "queued":
            total_queued += 1
        elif status == "in_progress":
            total_in_progress += 1
        if status not in allowed_statuses:
            continue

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

        matched_by_id[run_id] = QueuedDynamicRun(
            run_id=run_id,
            path=path,
            name=str(item.get("name") or "").strip(),
            head_branch=str(item.get("head_branch") or "").strip(),
            created_at=str(item.get("created_at") or "").strip(),
            html_url=str(item.get("html_url") or "").strip(),
            status=status,
        )

    ordered = tuple(
        sorted(
            matched_by_id.values(),
            key=lambda r: (0 if r.status == "queued" else 1, r.created_at, r.run_id),
        )
    )
    return DrainPlan(
        total_queued_runs=total_queued,
        matching_runs=ordered,
        min_queued_threshold=max(0, int(min_queued_threshold)),
        workflow_path_filter=normalized_filter,
        include_in_progress=bool(include_in_progress),
        total_in_progress_runs=total_in_progress,
    )


def fetch_workflow_runs_by_status(repo: str, status: str) -> list[dict]:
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


def fetch_queued_workflow_runs(repo: str) -> list[dict]:
    return fetch_workflow_runs_by_status(repo, "queued")


def fetch_candidate_workflow_runs(
    repo: str,
    *,
    include_in_progress: bool = False,
) -> list[dict]:
    runs = fetch_workflow_runs_by_status(repo, "queued")
    if include_in_progress:
        runs.extend(fetch_workflow_runs_by_status(repo, "in_progress"))
    return runs


def cancel_workflow_run(repo: str, run_id: int) -> bool:
    proc = subprocess.run(
        [
            "gh",
            "api",
            "--method",
            "POST",
            f"repos/{repo}/actions/runs/{run_id}/cancel",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    return proc.returncode == 0


def format_drain_summary_markdown(
    plan: DrainPlan,
    *,
    dry_run: bool,
    cancelled_ids: Iterable[int] = (),
    failed_ids: Iterable[int] = (),
) -> str:
    cancelled_list = list(cancelled_ids)
    failed_list = list(failed_ids)
    mode_label = "Dry-Run" if dry_run else "Live"
    scope_label = "queued/in-progress" if plan.include_in_progress else "queued"
    lines = [
        f"### Dynamic Workflow Queue Drain ({mode_label})",
        "",
        f"- **Total queued workflow runs:** {plan.total_queued_runs}",
    ]
    if plan.include_in_progress:
        lines.append(f"- **Total in-progress workflow runs:** {plan.total_in_progress_runs}")
        lines.append(
            f"- **Matching {scope_label} `dynamic/*` runs:** {plan.matching_count} "
            f"(queued: {plan.queued_matching_count}, in-progress: {plan.in_progress_matching_count}, "
            f"threshold: `> {plan.min_queued_threshold}`)"
        )
    else:
        lines.append(
            f"- **Matching queued `dynamic/*` runs:** {plan.matching_count} "
            f"(threshold: `> {plan.min_queued_threshold}`)"
        )
    if plan.workflow_path_filter:
        lines.append(f"- **Workflow path filter:** `{plan.workflow_path_filter}`")

    if plan.counts_by_path:
        breakdown_label = (
            "Queued/in-progress `dynamic/*` breakdown:"
            if plan.include_in_progress
            else "Queued `dynamic/*` breakdown:"
        )
        lines.append(f"- **{breakdown_label}**")
        for path, count in plan.counts_by_path:
            lines.append(f"  - `{path}`: {count}")

    if not plan.threshold_exceeded:
        lines.append(
            f"- **Action:** Skipped cancellation (`{plan.matching_count}` {scope_label} `dynamic/*` "
            f"run(s) did not exceed threshold `{plan.min_queued_threshold}`)."
        )
    elif dry_run:
        lines.append(
            f"- **Action:** Dry-run preview only — would cancel **{plan.matching_count}** {scope_label} `dynamic/*` run(s). "
            "Re-run with `dry_run: false` to execute cancellation."
        )
    else:
        lines.append(
            f"- **Action:** Cancelled **{len(cancelled_list)}** {scope_label} `dynamic/*` run(s)"
            + (f" ({len(failed_list)} failed/already completed)." if failed_list else ".")
        )

    if plan.matching_runs:
        preview_limit = 25
        preview_ids = ", ".join(f"`{r.run_id}`" for r in plan.matching_runs[:preview_limit])
        extra = (
            f" (+{plan.matching_count - preview_limit} more)"
            if plan.matching_count > preview_limit
            else ""
        )
        run_ids_label = (
            "Matching queued/in-progress run IDs:"
            if plan.include_in_progress
            else "Matching queued run IDs:"
        )
        lines.append(f"- **{run_ids_label}** {preview_ids}{extra}")

    lines.append(f"- **Runbook:** `{CUTOVER_RUNBOOK_PATH}`")
    return "\n".join(lines) + "\n"


def write_step_summary(summary_path: str | None, markdown: str) -> None:
    if not summary_path:
        return
    path = Path(summary_path)
    with path.open("a", encoding="utf-8") as handle:
        handle.write(markdown)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Inspect and optionally cancel queued (and optionally in-progress) GitHub dynamic/* "
            "workflow runs (defaults to dry-run)."
        ),
    )
    parser.add_argument(
        "--repo",
        required=True,
        help="GitHub repository in owner/name format.",
    )
    parser.add_argument(
        "--min-queued-threshold",
        type=int,
        default=DEFAULT_MIN_QUEUED_THRESHOLD,
        help=(
            "Minimum number of matching dynamic/* runs that must be exceeded "
            f"before cancellation executes (default: {DEFAULT_MIN_QUEUED_THRESHOLD})."
        ),
    )
    parser.add_argument(
        "--workflow-path",
        default=None,
        help=(
            "Optional exact dynamic/* workflow path filter (for example "
            "'dynamic/dependency-graph/auto-submission' or 'dynamic/github-code-scanning/codeql')."
        ),
    )
    parser.add_argument(
        "--include-in-progress",
        action=argparse.BooleanOptionalAction,
        default=False,
        help=(
            "Also inspect and cancel in-progress dynamic/* runs in addition to queued runs "
            "(default: --no-include-in-progress)."
        ),
    )
    parser.add_argument(
        "--dry-run",
        action=argparse.BooleanOptionalAction,
        default=True,
        help=(
            "List matching dynamic/* run IDs without cancelling any runs "
            "(default: --dry-run; pass --no-dry-run to execute cancellation)."
        ),
    )
    parser.add_argument(
        "--step-summary-file",
        default=None,
        help=(
            "Optional path to append a Markdown summary "
            "(defaults to GITHUB_STEP_SUMMARY when set in the environment)."
        ),
    )
    args = parser.parse_args(argv)
    if args.min_queued_threshold < 0:
        parser.error("--min-queued-threshold must be >= 0")

    workflow_path_filter = (args.workflow_path or "").strip() or None
    if workflow_path_filter is not None and not is_dynamic_workflow_path(workflow_path_filter):
        parser.error(
            f"--workflow-path must start with {DYNAMIC_WORKFLOW_PATH_PREFIX!r} "
            f"(got {workflow_path_filter!r})"
        )

    raw_runs = fetch_candidate_workflow_runs(
        args.repo,
        include_in_progress=bool(args.include_in_progress),
    )
    plan = select_dynamic_runs_to_cancel(
        raw_runs,
        min_queued_threshold=args.min_queued_threshold,
        workflow_path_filter=workflow_path_filter,
        include_in_progress=bool(args.include_in_progress),
    )

    if plan.include_in_progress:
        print(
            f"Workflow runs in {args.repo}: queued={plan.total_queued_runs}, "
            f"in_progress={plan.total_in_progress_runs}, "
            f"matching dynamic/*={plan.matching_count} "
            f"(queued={plan.queued_matching_count}, in_progress={plan.in_progress_matching_count}, "
            f"threshold > {plan.min_queued_threshold})."
        )
    else:
        print(
            f"Queued workflow runs in {args.repo}: total={plan.total_queued_runs}, "
            f"matching dynamic/*={plan.matching_count} (threshold > {plan.min_queued_threshold})."
        )
    for path, count in plan.counts_by_path:
        print(f"  - {path}: {count}")

    cancelled_ids: list[int] = []
    failed_ids: list[int] = []
    scope_label = "queued/in-progress" if plan.include_in_progress else "queued"

    if not plan.threshold_exceeded:
        print(
            f"Threshold not exceeded ({plan.matching_count} <= {plan.min_queued_threshold}); "
            "no workflow runs cancelled."
        )
    elif args.dry_run:
        for run in plan.matching_runs:
            print(
                f"[dry-run] Would cancel {run.status} dynamic run {run.run_id} "
                f"({run.path}, branch={run.head_branch or 'unknown'}, created_at={run.created_at})"
            )
        print(
            f"[dry-run] Listed {plan.matching_count} {scope_label} dynamic/* run(s); "
            "pass --no-dry-run to cancel."
        )
    else:
        for run in plan.matching_runs:
            if not is_dynamic_workflow_path(run.path):
                raise ValueError(f"Refusing to cancel non-dynamic workflow path: {run.path!r}")
            if cancel_workflow_run(args.repo, run.run_id):
                print(
                    f"Cancelled {run.status} dynamic run {run.run_id} "
                    f"({run.path}, branch={run.head_branch or 'unknown'})"
                )
                cancelled_ids.append(run.run_id)
            else:
                print(
                    f"Failed to cancel {run.status} dynamic run {run.run_id} ({run.path}); "
                    "already completed or unavailable.",
                    file=sys.stderr,
                )
                failed_ids.append(run.run_id)
        print(
            f"Cancelled {len(cancelled_ids)} of {plan.matching_count} {scope_label} dynamic/* run(s)"
            + (f" ({len(failed_ids)} failed)." if failed_ids else ".")
        )

    summary_path = args.step_summary_file or os.environ.get("GITHUB_STEP_SUMMARY") or None
    if summary_path:
        write_step_summary(
            summary_path,
            format_drain_summary_markdown(
                plan,
                dry_run=args.dry_run,
                cancelled_ids=cancelled_ids,
                failed_ids=failed_ids,
            ),
        )

    return 0


if __name__ == "__main__":
    sys.exit(main())
