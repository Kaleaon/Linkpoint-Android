#!/usr/bin/env python3
"""In-job single-flight guard for scheduled GitHub Actions workflow runs.

Eliminates pending-run cancellation livelock under queue saturation:
- Scheduled runs use unique per-run concurrency groups so GitHub Actions does
  not cancel waiting runs when the next cron tick arrives.
- Once a runner starts a scheduled job, this guard queries active scheduled
  runs of the *current* workflow file via ``gh api``:
  1. If an older scheduled run (``id < current_run_id``) of the same workflow
     is already ``in_progress``, writes ``should_run=false`` to
     ``GITHUB_OUTPUT`` and exits ``0`` so downstream steps skip cleanly without
     duplicating work.
  2. Otherwise, cancels any redundant newer ``queued`` scheduled runs
     (``id > current_run_id``) of the same workflow, writes ``should_run=true``
     to ``GITHUB_OUTPUT``, and exits ``0``.
  3. Fails open (``should_run=true``, exit ``0``) on any transient API or CLI
     error so rate limits or transient outages never block triage or draining.

Strictly scopes queries and cancellations to the current workflow file under
``.github/workflows/<workflow_file>`` and ``event == "schedule"``.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from typing import Iterable

WORKFLOW_FILE_RE = re.compile(r"^[A-Za-z0-9._-]+\.(?:yml|yaml)$")
WORKFLOW_PATH_PREFIX = ".github/workflows/"


@dataclass(frozen=True)
class GuardPlan:
    workflow_path: str
    current_run_id: int
    older_in_progress_ids: tuple[int, ...]
    newer_queued_ids: tuple[int, ...]

    @property
    def should_run(self) -> bool:
        return len(self.older_in_progress_ids) == 0


def validate_workflow_file(workflow_file: str) -> str:
    """Validate a bare workflow filename (e.g. ``pr-audit.yml``) and return its repo path."""
    cleaned = str(workflow_file or "").strip()
    if not WORKFLOW_FILE_RE.fullmatch(cleaned) or ".." in cleaned:
        raise ValueError(
            f"workflow_file must be a bare .yml/.yaml filename under .github/workflows/ (got {workflow_file!r})"
        )
    return f"{WORKFLOW_PATH_PREFIX}{cleaned}"


def evaluate_scheduled_runs(
    raw_runs: Iterable[dict],
    *,
    workflow_file: str,
    current_run_id: int,
) -> GuardPlan:
    """Classify active scheduled runs of the current workflow into older in-progress and newer queued IDs.

    Strictly ignores runs belonging to other workflows, non-schedule events,
    other statuses, or ``current_run_id`` itself.
    """
    if current_run_id <= 0:
        raise ValueError(f"current_run_id must be a positive integer (got {current_run_id!r})")

    expected_path = validate_workflow_file(workflow_file)
    older_in_progress: set[int] = set()
    newer_queued: set[int] = set()

    for item in raw_runs:
        if not isinstance(item, dict):
            continue

        path = str(item.get("path") or "").strip()
        if path != expected_path:
            continue

        event = str(item.get("event") or "").strip().lower()
        if event != "schedule":
            continue

        raw_id = item.get("id")
        if raw_id is None or isinstance(raw_id, bool):
            continue
        try:
            run_id = int(raw_id)
        except (TypeError, ValueError):
            continue
        if run_id <= 0 or run_id == current_run_id:
            continue

        status = str(item.get("status") or "").strip().lower()
        if status == "in_progress" and run_id < current_run_id:
            older_in_progress.add(run_id)
        elif status == "queued" and run_id > current_run_id:
            newer_queued.add(run_id)

    return GuardPlan(
        workflow_path=expected_path,
        current_run_id=current_run_id,
        older_in_progress_ids=tuple(sorted(older_in_progress)),
        newer_queued_ids=tuple(sorted(newer_queued)),
    )


def fetch_workflow_scheduled_runs_by_status(
    repo: str,
    workflow_file: str,
    status: str,
) -> list[dict]:
    """Fetch scheduled workflow runs for ``workflow_file`` with the given status via ``gh api``."""
    validate_workflow_file(workflow_file)
    endpoint = (
        f"repos/{repo}/actions/workflows/{workflow_file}/runs"
        f"?event=schedule&status={status}&per_page=100"
    )
    proc = subprocess.run(
        ["gh", "api", "--paginate", "--slurp", endpoint],
        capture_output=True,
        text=True,
        check=True,
    )
    pages = json.loads(proc.stdout or "[]")
    if not isinstance(pages, list):
        raise ValueError(f"Expected JSON array of pages from gh api, got {type(pages).__name__}")
    runs: list[dict] = []
    for page in pages:
        if isinstance(page, dict):
            page_runs = page.get("workflow_runs")
            if isinstance(page_runs, list):
                runs.extend(page_runs)
    return runs


def cancel_workflow_run(repo: str, run_id: int) -> bool:
    """Cancel a single workflow run by ID via ``gh api``."""
    try:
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
    except OSError:
        return False
    return proc.returncode == 0


def write_github_outputs(
    output_path: str | None,
    *,
    should_run: bool,
    reason: str,
    cancelled_count: int = 0,
) -> None:
    if not output_path:
        return
    path = Path(output_path)
    with path.open("a", encoding="utf-8") as handle:
        handle.write(f"should_run={'true' if should_run else 'false'}\n")
        handle.write(f"reason={reason}\n")
        handle.write(f"cancelled_count={cancelled_count}\n")


def write_step_summary(summary_path: str | None, markdown: str) -> None:
    if not summary_path:
        return
    path = Path(summary_path)
    with path.open("a", encoding="utf-8") as handle:
        handle.write(markdown)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "In-job single-flight guard for scheduled GitHub Actions workflow runs "
            "(fails open on transient API errors)."
        ),
    )
    parser.add_argument(
        "--repo",
        default=os.environ.get("GITHUB_REPOSITORY", ""),
        help="GitHub repository in owner/name format (defaults to GITHUB_REPOSITORY).",
    )
    parser.add_argument(
        "--workflow-file",
        required=True,
        help="Bare workflow filename under .github/workflows/ (for example 'pr-audit.yml').",
    )
    parser.add_argument(
        "--current-run-id",
        type=int,
        default=None,
        help="Current GitHub Actions run ID (defaults to GITHUB_RUN_ID).",
    )
    parser.add_argument(
        "--event-name",
        default=os.environ.get("GITHUB_EVENT_NAME", "schedule"),
        help="Triggering GitHub Actions event name (defaults to GITHUB_EVENT_NAME or 'schedule').",
    )
    parser.add_argument(
        "--github-output",
        default=None,
        help="Optional path to GitHub Actions step output file (defaults to GITHUB_OUTPUT).",
    )
    parser.add_argument(
        "--step-summary-file",
        default=None,
        help="Optional path to append a Markdown summary (defaults to GITHUB_STEP_SUMMARY).",
    )
    args = parser.parse_args(argv)

    output_path = args.github_output or os.environ.get("GITHUB_OUTPUT") or None
    summary_path = args.step_summary_file or os.environ.get("GITHUB_STEP_SUMMARY") or None

    event_name = str(args.event_name or "").strip().lower()
    if event_name and event_name != "schedule":
        print(
            f"[guard_scheduled_run] Event '{event_name}' is not 'schedule'; proceeding without single-flight check."
        )
        write_github_outputs(output_path, should_run=True, reason="non_schedule", cancelled_count=0)
        return 0

    try:
        expected_path = validate_workflow_file(args.workflow_file)
    except ValueError as exc:
        parser.error(str(exc))

    repo = str(args.repo or "").strip()
    if not repo:
        parser.error("--repo (or GITHUB_REPOSITORY) is required")

    current_run_id = args.current_run_id
    if current_run_id is None:
        raw_env_id = str(os.environ.get("GITHUB_RUN_ID") or "").strip()
        try:
            current_run_id = int(raw_env_id)
        except ValueError:
            parser.error("--current-run-id (or integer GITHUB_RUN_ID) is required")
    if current_run_id <= 0:
        parser.error("--current-run-id must be a positive integer")

    try:
        in_progress_runs = fetch_workflow_scheduled_runs_by_status(repo, args.workflow_file, "in_progress")
        queued_runs = fetch_workflow_scheduled_runs_by_status(repo, args.workflow_file, "queued")
    except (subprocess.SubprocessError, OSError, ValueError, json.JSONDecodeError) as exc:
        print(
            f"::warning::[guard_scheduled_run] Failed to query active runs for {expected_path} "
            f"({exc}); failing open and proceeding with run {current_run_id}.",
            file=sys.stderr,
        )
        write_github_outputs(output_path, should_run=True, reason="api_error_fail_open", cancelled_count=0)
        return 0

    plan = evaluate_scheduled_runs(
        [*in_progress_runs, *queued_runs],
        workflow_file=args.workflow_file,
        current_run_id=current_run_id,
    )

    if not plan.should_run:
        older_display = ", ".join(str(rid) for rid in plan.older_in_progress_ids)
        print(
            f"[guard_scheduled_run] Skipping scheduled run {current_run_id} for {plan.workflow_path}: "
            f"older scheduled run(s) already in_progress ({older_display})."
        )
        write_github_outputs(output_path, should_run=False, reason="older_in_progress", cancelled_count=0)
        write_step_summary(
            summary_path,
            (
                f"### Scheduled Run Single-Flight Guard (`{plan.workflow_path}`)\n\n"
                f"- **Action:** Skipped run `{current_run_id}` because older scheduled run(s) "
                f"are already `in_progress`: {', '.join(f'`{rid}`' for rid in plan.older_in_progress_ids)}.\n"
            ),
        )
        return 0

    cancelled_ids: list[int] = []
    failed_ids: list[int] = []
    for queued_id in plan.newer_queued_ids:
        if cancel_workflow_run(repo, queued_id):
            print(
                f"[guard_scheduled_run] Cancelled redundant newer queued scheduled run "
                f"{queued_id} for {plan.workflow_path}."
            )
            cancelled_ids.append(queued_id)
        else:
            print(
                f"::warning::[guard_scheduled_run] Failed to cancel queued scheduled run "
                f"{queued_id} for {plan.workflow_path}; continuing.",
                file=sys.stderr,
            )
            failed_ids.append(queued_id)

    if cancelled_ids or failed_ids:
        print(
            f"[guard_scheduled_run] Proceeding with scheduled run {current_run_id} for {plan.workflow_path} "
            f"(cancelled {len(cancelled_ids)} redundant newer queued run(s)"
            + (f", {len(failed_ids)} failed)." if failed_ids else ").")
        )
        write_step_summary(
            summary_path,
            (
                f"### Scheduled Run Single-Flight Guard (`{plan.workflow_path}`)\n\n"
                f"- **Action:** Proceeding with run `{current_run_id}`; cancelled **{len(cancelled_ids)}** "
                f"redundant newer `queued` scheduled run(s)"
                + (f" ({len(failed_ids)} failed/already completed)." if failed_ids else ".")
                + "\n"
            ),
        )
    else:
        print(
            f"[guard_scheduled_run] Proceeding with scheduled run {current_run_id} for {plan.workflow_path} "
            "(no older in_progress or newer queued scheduled runs)."
        )

    write_github_outputs(
        output_path,
        should_run=True,
        reason="proceed",
        cancelled_count=len(cancelled_ids),
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
