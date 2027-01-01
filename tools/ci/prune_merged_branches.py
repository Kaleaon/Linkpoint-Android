#!/usr/bin/env python3
"""Idempotently prune merged/closed or stale PR-less remote branches and guard post-merge pushes.

Default mode reconciles already-merged (including squash-merged) and closed-PR
remote branches under the configured prefix (default: ``origin/stitch/*``; pass
``--prefix ''`` for all non-protected branches) that have no open pull request on
GitHub and no unmerged post-merge commits, while strictly protecting ``main``,
``master``, the configured base branch, ``stitch/pr-assets``, ``import-build``,
and ``tests-only``.

Opt-in stale mode (``--prune-stale-without-pr``) evaluates unmerged remote
branches that have no open pull request on GitHub, have no post-merge commits on
an already-merged PR, and meet one of: both ``--min-commits-behind`` (default:
250) and ``--max-age-days`` (default: 7 days); the automated conflict-drift
fast-track gate for ``dot/``, ``codex/``, ``stitch/``, and ``follow-up/pr-``
branches (conflicting merge-tree, ``>= --min-commits-behind``, and
``>= --orphan-min-age-days``); or the severe-drift fast-track gate of
``--orphan-severe-drift-commits`` (default: 1000) and the severe-drift age floor
(default: 0.083 days / 2 hours, bounded by ``--orphan-min-age-days`` default:
0.25 days / 6 hours). Closed-unmerged and SHA-mismatch PR
branches expire on ``--closed-sha-mismatch-max-age-days`` (default: 14 days),
conflicting drift (``>= --min-commits-behind`` and ``>= --orphan-min-age-days``),
or severe drift (``>= --orphan-severe-drift-commits`` and
``>= --orphan-severe-drift-min-age-days``). Every non-noop orphan expiry pushes and verifies
an archive ref under ``refs/archives/`` before remote deletion.

Archive ref TTL pruning mode (``--prune-archive-refs``) scans ``refs/archives/*``
and legacy ``refs/tags/archive/*`` refs on ``--remote``, deletes refs whose
commit timestamp is older than ``--archive-ref-ttl-days`` (default: 30 days) up
to ``--archive-ref-max-deletions`` (default: 50) per run, and never touches
non-archive release tags under ``refs/tags/*``.

Event-driven modes support `.github/workflows/pr-branch-cleanup.yml`:
- ``--handle-pr-close``: deletes a same-repository closed PR head branch when
  unprotected, not backing another open PR, and still pointing at the PR head SHA.
- ``--handle-post-merge-push``: warns on the merged PR when a push lands on a
  non-protected branch with no open PR that matches an already-merged PR, without
  deleting the branch or rewriting history.

All modes fail closed on GitHub API errors and log the full 40-character commit
SHA for every listed or deleted branch for recoverability.

Usage:
  ./tools/ci/prune_merged_branches.py [--remote origin] [--base main]
      [--prefix stitch/] [--repo owner/repo] [--open-pr-branches-file PATH]
      [--closed-prs-file PATH] [--max-age-days 14]
      [--orphan-severe-drift-commits 1000] [--orphan-min-age-days 0.25]
      [--fetch] [--dry-run]
  ./tools/ci/prune_merged_branches.py --prune-stale-without-pr
      [--min-commits-behind 250] [--max-age-days 7]
      [--orphan-severe-drift-commits 1000] [--orphan-min-age-days 0.25]
      [--prefix ''] [--repo owner/repo] [--open-pr-branches-file PATH]
      [--closed-prs-file PATH] [--dry-run]
  ./tools/ci/prune_merged_branches.py --handle-pr-close --repo owner/repo
      --pr-number 123 --head-ref branch --head-sha <sha> --head-repo owner/repo
  ./tools/ci/prune_merged_branches.py --handle-post-merge-push --repo owner/repo
      --branch branch --sha <sha>
"""

from __future__ import annotations

import argparse
import base64
import json
import math
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

DEFAULT_REMOTE = "origin"
DEFAULT_BASE_BRANCH = "main"
DEFAULT_PREFIX = "stitch/"
DEFAULT_MIN_COMMITS_BEHIND = 250
DEFAULT_MAX_POST_MERGE_RECOVERIES = 25
DEFAULT_STALE_PRLESS_MAX_AGE_DAYS = 7
DEFAULT_CONFLICT_POST_MERGE_MAX_AGE_DAYS = 14
DEFAULT_CLEAN_POST_MERGE_GRACE_DAYS = 2
DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS = 1000
DEFAULT_CLEAN_POST_MERGE_MAX_AGE_DAYS = 14
DEFAULT_CLOSED_SHA_MISMATCH_MAX_AGE_DAYS = 14
DEFAULT_ORPHAN_SEVERE_DRIFT_COMMITS = DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS
DEFAULT_ORPHAN_MIN_AGE_DAYS = 0.25
DEFAULT_ORPHAN_SEVERE_DRIFT_MIN_AGE_DAYS = 0.083
DEFAULT_DRAFT_EXPIRY_PREFIXES: tuple[str, ...] = ("dot/", "codex/", "stitch/")
DEFAULT_DRAFT_EXPIRY_TTL_DAYS = 7
DEFAULT_DRAFT_PREVIEW_MAX_CANDIDATES = 20
DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES: tuple[str, ...] = DEFAULT_DRAFT_EXPIRY_PREFIXES
DEFAULT_AUTOMATED_PR_EXPIRY_TTL_DAYS = 7
DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS = 48.0
DEFAULT_AUTOMATED_PR_EXPIRY_MAX_CLOSURES = 50
DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS = DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS
DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS = 1.0
DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS = 12.0
DEFAULT_ARCHIVE_REF_PREFIX = "refs/archives/post-merge/"
DEFAULT_ARCHIVE_REF_TTL_DAYS = 30.0
DEFAULT_ARCHIVE_REF_MAX_DELETIONS = 50
ALLOWED_ARCHIVE_PRUNE_PREFIXES: tuple[str, ...] = ("refs/archives/", "refs/tags/archive/")
ARCHIVE_REF_FETCH_BATCH_SIZE = 50
KEEP_DRAFT_LABEL = "keep-draft"
KEEP_OPEN_LABEL = "keep-open"
AUTOMATED_PR_EXPIRY_WARNING_MARKER_PREFIX = "automated-pr-expiry-warning"
AUTOMATED_PR_EXPIRY_CLOSED_MARKER_PREFIX = "automated-pr-expiry-closed"
MAX_OPEN_PR_PAGES = 100
GITHUB_API_URL = "https://api.github.com"
ZERO_SHA = "0" * 40
POST_MERGE_GUARD_MARKER_PREFIX = "post-merge-push-guard"
POST_MERGE_RECOVERY_MARKER_PREFIX = "post-merge-recovery-pr"
POST_MERGE_RECOVERY_RECORDED_MARKER_PREFIX = "post-merge-recovery-recorded"
FOLLOW_UP_BRANCH_PREFIX = "follow-up/pr-"
AUTOMATED_PRLESS_CONFLICT_EXPIRY_PREFIXES: tuple[str, ...] = (
    *DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES,
    FOLLOW_UP_BRANCH_PREFIX,
)


def _is_automated_prless_branch(branch: str) -> bool:
    return branch.startswith(AUTOMATED_PRLESS_CONFLICT_EXPIRY_PREFIXES)

_HEX_OID_RE = re.compile(r"^[0-9a-f]{40,64}$")

BASE_PROTECTED_BRANCHES: frozenset[str] = frozenset(
    {
        "",
        "main",
        "master",
        "HEAD",
        "stitch/pr-assets",
        "import-build",
        "tests-only",
    }
)

TREE_NOOP_DELETE_REASONS: frozenset[str] = frozenset(
    {
        "delete_post_merge_noop",
        "delete_closed_pr_noop",
        "delete_orphan_follow_up_noop",
    }
)

NOOP_DELETE_REASONS: frozenset[str] = frozenset(
    {
        "git-merged",
        "delete_merged_pr",
        *TREE_NOOP_DELETE_REASONS,
    }
)

ARCHIVE_BACKED_EXPIRY_REASONS: frozenset[str] = frozenset(
    {
        "delete_post_merge_clean_expired",
        "delete_post_merge_conflict_expired",
        "delete_closed_sha_mismatch_expired",
        "delete_closed_unmerged_expired",
        "delete_orphan_follow_up_stale",
        "delete_stale_prless",
    }
)

ARCHIVE_CATEGORY_BY_REASON: dict[str, str] = {
    "delete_post_merge_clean_expired": "post-merge",
    "delete_post_merge_conflict_expired": "post-merge",
    "delete_closed_sha_mismatch_expired": "closed-unmerged",
    "delete_closed_unmerged_expired": "closed-unmerged",
    "delete_orphan_follow_up_stale": "orphan-prless",
    "delete_stale_prless": "orphan-prless",
}

_GITHUB_URL_RE = re.compile(
    r"^(?:https?://github\.com/|ssh://git@github\.com/|git@github\.com:)"
    r"(?P<owner>[A-Za-z0-9_.-]+)/(?P<repo>[A-Za-z0-9_.-]+?)(?:\.git)?/?$"
)


@dataclass(frozen=True)
class PullRequestInfo:
    number: int
    state: str
    head_ref: str
    head_sha: str
    merged: bool = False
    head_repo_full_name: str | None = None
    base_repo_full_name: str | None = None
    closed_at: str | None = None
    merged_at: str | None = None
    updated_at: str | None = None
    is_draft: bool = False
    labels: tuple[str, ...] = ()
    base_ref: str = ""
    in_merge_queue: bool = False


@dataclass(frozen=True)
class TreeMergeEvaluation:
    """Result of ``git merge-tree --write-tree <base_ref> <branch_ref>`` against ``<base_ref>^{tree}``."""

    status: str  # "noop" | "clean" | "conflict" | "error"
    merged_tree_oid: str = ""
    base_tree_oid: str = ""
    detail: str = ""

    @property
    def is_noop(self) -> bool:
        return self.status == "noop"

    @property
    def is_clean_diff(self) -> bool:
        return self.status == "clean"

    @property
    def is_conflict(self) -> bool:
        return self.status == "conflict"


@dataclass(frozen=True)
class BranchDecision:
    action: str
    reason: str
    branch: str
    sha: str = ""
    pr: PullRequestInfo | None = None
    tree_eval: TreeMergeEvaluation | None = None
    commits_behind: int | None = None
    age_days: float | None = None


@dataclass(frozen=True)
class BranchCandidate:
    branch: str
    sha: str
    commits_behind: int | None = None
    reason: str = "git-merged"
    pr_number: int | None = None
    age_days: float | None = None


@dataclass(frozen=True)
class RecoveryCommentInfo:
    """Result of inspecting existing PR comments for an idempotent recovery comment marker."""

    exists: bool
    created_at: str | None = None
    age_days: float | None = None
    recovery_pr_recorded: bool = False
    body: str = ""


@dataclass(frozen=True)
class DraftExpiryDecision:
    """Classification decision for an open draft PR during the manual staleness preview."""

    action: str
    reason: str
    pr: PullRequestInfo
    branch: str
    sha: str
    tree_eval: TreeMergeEvaluation | None = None
    commits_behind: int | None = None
    inactivity_days: float | None = None


@dataclass(frozen=True)
class AutomatedPrExpiryWarningInfo:
    """Metadata about an existing automated-PR expiry warning comment keyed to branch + SHA."""

    exists: bool
    created_at: str | None = None
    age_hours: float | None = None
    body: str = ""


@dataclass(frozen=True)
class AutomatedPrExpiryDecision:
    """Classification decision for an open non-draft automated PR during expiry."""

    action: str  # "warn" | "wait_grace" | "close" | "skip_*" | "error_merge_tree"
    reason: str
    pr: PullRequestInfo
    branch: str
    sha: str
    tree_eval: TreeMergeEvaluation | None = None
    commits_behind: int | None = None
    commit_age_days: float | None = None
    warning_comment_age_hours: float | None = None
    effective_grace_hours: float | None = None
    expiry_path: str | None = None  # "standard" | "severe_drift" | None


class PruneError(RuntimeError):
    """Raised on fatal configuration, git, or GitHub API errors."""

    def __init__(self, message: str, *, http_status: int | None = None) -> None:
        super().__init__(message)
        self.http_status = http_status


def run_git(
    args: Sequence[str],
    cwd: Path | None = None,
    env: Mapping[str, str] | None = None,
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=cwd,
        env=dict(env) if env is not None else None,
        capture_output=True,
        text=True,
        check=False,
    )


def _git_auth_environment(remote: str, token: str | None, cwd: Path | None = None) -> dict[str, str] | None:
    """Pass scoped HTTPS authentication through child environment, never argv or disk.

    Preserve existing configuration while overriding inherited authentication for
    an explicit token. No extraheader is added for non-HTTPS or missing remotes.
    """
    if not token:
        return None
    proc = run_git(["remote", "get-url", remote], cwd=cwd)
    if proc.returncode != 0:
        return None
    remote_url = proc.stdout.strip()
    if not remote_url.startswith("https://"):
        return None
    parsed = urllib.parse.urlsplit(remote_url)
    if not parsed.netloc:
        return None
    basic = base64.b64encode(f"x-access-token:{token}".encode("utf-8")).decode("ascii")
    env = dict(os.environ)
    count = int(env.get("GIT_CONFIG_COUNT", "0"))
    for key, value in (
        (f"http.https://{parsed.netloc}/.extraheader", ""),
        (f"http.https://{parsed.netloc}/.extraheader", f"AUTHORIZATION: basic {basic}"),
    ):
        env[f"GIT_CONFIG_KEY_{count}"] = key
        env[f"GIT_CONFIG_VALUE_{count}"] = value
        count += 1
    env["GIT_CONFIG_COUNT"] = str(count)
    # Git's trace diagnostics can expose headers; do not inherit trace settings.
    for name in ("GIT_TRACE", "GIT_TRACE_CURL", "GIT_CURL_VERBOSE", "GIT_TRACE_PACKET", "GIT_TRACE2", "GIT_TRACE2_EVENT", "GIT_TRACE2_PERF"):
        env.pop(name, None)
    return env


def evaluate_tree_equivalence(
    base_ref: str,
    branch_ref: str,
    cwd: Path | None = None,
) -> TreeMergeEvaluation:
    """Run ``git merge-tree --write-tree <base_ref> <branch_ref>`` and compare to ``<base_ref>^{tree}``.

    Returns:
      - ``status="noop"`` when exit code is 0 and output tree OID equals ``<base_ref>^{tree}``.
      - ``status="clean"`` when exit code is 0 and output tree OID differs from ``<base_ref>^{tree}``.
      - ``status="conflict"`` when ``git merge-tree`` exits with status 1 (merge conflicts).
      - ``status="error"`` on any other git error or unexpected output (fail-closed).
    """
    base_tree_proc = run_git(["rev-parse", "--verify", f"{base_ref}^{{tree}}"], cwd=cwd)
    if base_tree_proc.returncode != 0:
        return TreeMergeEvaluation(
            status="error",
            detail=f"failed to resolve base tree '{base_ref}^{{tree}}': {base_tree_proc.stderr.strip()}",
        )
    base_tree_oid = base_tree_proc.stdout.strip()
    if not _HEX_OID_RE.match(base_tree_oid):
        return TreeMergeEvaluation(
            status="error",
            detail=f"unexpected base tree OID for '{base_ref}': {base_tree_oid!r}",
        )

    merge_proc = run_git(["merge-tree", "--write-tree", base_ref, branch_ref], cwd=cwd)
    lines = [line.strip() for line in merge_proc.stdout.splitlines() if line.strip()]
    first_line = lines[0] if lines else ""

    if merge_proc.returncode == 0:
        if not _HEX_OID_RE.match(first_line):
            return TreeMergeEvaluation(
                status="error",
                base_tree_oid=base_tree_oid,
                detail=f"unexpected git merge-tree output for '{branch_ref}': {merge_proc.stdout!r}",
            )
        if first_line == base_tree_oid:
            return TreeMergeEvaluation(
                status="noop",
                merged_tree_oid=first_line,
                base_tree_oid=base_tree_oid,
                detail=f"merged tree {first_line} equals {base_ref}^{{tree}}",
            )
        return TreeMergeEvaluation(
            status="clean",
            merged_tree_oid=first_line,
            base_tree_oid=base_tree_oid,
            detail=f"merged tree {first_line} applies cleanly onto {base_ref} (base tree {base_tree_oid})",
        )

    if merge_proc.returncode == 1 and _HEX_OID_RE.match(first_line):
        conflict_lines = [line for line in lines[1:] if line]
        summary = "; ".join(conflict_lines[:3]) if conflict_lines else (merge_proc.stderr.strip() or "merge conflict")
        return TreeMergeEvaluation(
            status="conflict",
            merged_tree_oid=first_line,
            base_tree_oid=base_tree_oid,
            detail=summary,
        )

    detail = merge_proc.stderr.strip() or merge_proc.stdout.strip() or f"exit code {merge_proc.returncode}"
    return TreeMergeEvaluation(
        status="error",
        base_tree_oid=base_tree_oid,
        detail=f"git merge-tree failed ({merge_proc.returncode}): {detail}",
    )


def verify_or_advance_base_sha(
    remote: str,
    base_branch: str,
    evaluated_base_sha: str,
    cwd: Path | None = None,
) -> tuple[bool, str, bool]:
    """Verify the live remote base SHA matches or is a verified fast-forward descendant.

    Returns ``(ok, current_base_sha, advanced)``:
      - ``(True, evaluated_base_sha, False)`` when ``refs/heads/<base_branch>`` still
        points at ``evaluated_base_sha``.
      - ``(True, current_base_sha, True)`` when the live SHA differs, fetching
        ``refs/heads/<base_branch>`` once succeeds (fast-forward only), and
        ``git merge-base --is-ancestor evaluated_base_sha current_base_sha`` succeeds.
      - ``(False, evaluated_base_sha, False)`` (fail-closed) if the live base ref is
        unreachable, the fetch fails, or ``evaluated_base_sha`` is not an ancestor of
        ``current_base_sha``.
    """
    target_base_ref = f"refs/heads/{base_branch}"
    base_probe = run_git(["ls-remote", "--exit-code", "--heads", remote, target_base_ref], cwd=cwd)
    if base_probe.returncode != 0:
        return False, evaluated_base_sha, False
    probe_parts = base_probe.stdout.strip().split()
    if len(probe_parts) != 2 or probe_parts[1] != target_base_ref or not _HEX_OID_RE.match(probe_parts[0]):
        return False, evaluated_base_sha, False
    current_base_sha = probe_parts[0]
    if current_base_sha == evaluated_base_sha:
        return True, evaluated_base_sha, False

    fetch_proc = run_git(
        ["fetch", "--no-tags", remote, f"{target_base_ref}:refs/remotes/{remote}/{base_branch}"],
        cwd=cwd,
    )
    if fetch_proc.returncode != 0:
        return False, evaluated_base_sha, False

    ancestry_proc = run_git(
        ["merge-base", "--is-ancestor", evaluated_base_sha, current_base_sha],
        cwd=cwd,
    )
    if ancestry_proc.returncode != 0:
        return False, evaluated_base_sha, False

    return True, current_base_sha, True


def parse_github_repo(remote_url: str) -> str | None:
    """Extract ``owner/repo`` from a GitHub HTTPS or SSH remote URL."""
    match = _GITHUB_URL_RE.match(remote_url.strip())
    if not match:
        return None
    return f"{match.group('owner')}/{match.group('repo')}"


def infer_github_repo(remote: str, cwd: Path | None = None) -> str | None:
    proc = run_git(["remote", "get-url", remote], cwd=cwd)
    if proc.returncode != 0:
        return None
    return parse_github_repo(proc.stdout)


def is_protected_branch(
    branch: str,
    base_branch: str,
    extra_protected: frozenset[str] = frozenset(),
) -> bool:
    return branch in BASE_PROTECTED_BRANCHES or branch == base_branch or branch in extra_protected


def matches_prefixes(branch: str, prefixes: Sequence[str]) -> bool:
    if not prefixes:
        return True
    for prefix in prefixes:
        if prefix == "" or branch.startswith(prefix):
            return True
    return False


def parse_remote_branches(
    raw_output: str,
    remote: str,
    base_branch: str,
    prefixes: Sequence[str],
    extra_protected: frozenset[str] = frozenset(),
) -> list[str]:
    """Parse ``git branch -r`` output into filtered branch names (without remote prefix)."""
    remote_prefix = f"{remote}/"
    branches: list[str] = []
    for raw_line in raw_output.splitlines():
        if "->" in raw_line:
            continue
        ref = raw_line.strip()
        if not ref or not ref.startswith(remote_prefix):
            continue
        branch = ref[len(remote_prefix) :]
        if is_protected_branch(branch, base_branch, extra_protected):
            continue
        if not matches_prefixes(branch, prefixes):
            continue
        branches.append(branch)
    return branches


def resolve_ref_sha(ref: str, cwd: Path | None = None) -> str:
    proc = run_git(["rev-parse", "--verify", ref], cwd=cwd)
    if proc.returncode != 0:
        raise PruneError(f"failed to resolve SHA for '{ref}': {proc.stderr.strip()}")
    return proc.stdout.strip()


def count_commits_behind(base_ref: str, branch_ref: str, cwd: Path | None = None) -> int:
    """Return the number of commits reachable from ``base_ref`` but not ``branch_ref``."""
    proc = run_git(["rev-list", "--count", f"{branch_ref}..{base_ref}"], cwd=cwd)
    if proc.returncode != 0:
        raise PruneError(
            f"failed to compute commits behind for '{branch_ref}' vs '{base_ref}': {proc.stderr.strip()}"
        )
    try:
        return int(proc.stdout.strip())
    except ValueError as exc:
        raise PruneError(f"unexpected rev-list output for '{branch_ref}': {proc.stdout!r}") from exc


def get_ref_committer_timestamp(ref: str, cwd: Path | None = None) -> int:
    """Return the Unix committer timestamp (``%ct``) for ``ref``."""
    proc = run_git(["show", "-s", "--format=%ct", ref], cwd=cwd)
    if proc.returncode != 0:
        raise PruneError(f"failed to read committer timestamp for '{ref}': {proc.stderr.strip()}")
    raw = proc.stdout.strip()
    try:
        return int(raw)
    except ValueError as exc:
        raise PruneError(f"unexpected committer timestamp for '{ref}': {raw!r}") from exc


def get_ref_age_days(
    ref: str,
    *,
    now: float | None = None,
    cwd: Path | None = None,
) -> float:
    """Return the age of ``ref`` in days based on its Git committer timestamp."""
    committer_ts = get_ref_committer_timestamp(ref, cwd=cwd)
    current_ts = time.time() if now is None else now
    return max(0.0, (current_ts - committer_ts) / 86400.0)


def _parse_pr_info(pr: Any) -> PullRequestInfo | None:
    if not isinstance(pr, dict):
        return None
    number = pr.get("number")
    if not isinstance(number, int):
        return None
    head = pr.get("head")
    if not isinstance(head, dict):
        return None
    head_ref = head.get("ref")
    if not isinstance(head_ref, str) or not head_ref.strip():
        return None
    head_sha = head.get("sha")
    if not isinstance(head_sha, str):
        head_sha = ""
    head_repo = head.get("repo")
    head_repo_full_name = (
        head_repo.get("full_name")
        if isinstance(head_repo, dict) and isinstance(head_repo.get("full_name"), str)
        else None
    )
    base = pr.get("base")
    base_repo = base.get("repo") if isinstance(base, dict) else None
    base_repo_full_name = (
        base_repo.get("full_name")
        if isinstance(base_repo, dict) and isinstance(base_repo.get("full_name"), str)
        else None
    )
    base_ref = (
        base.get("ref").strip()
        if isinstance(base, dict) and isinstance(base.get("ref"), str)
        else ""
    )
    merged_at = pr.get("merged_at") if isinstance(pr.get("merged_at"), str) else None
    merged_flag = bool(pr.get("merged")) or bool(merged_at)
    state = pr.get("state") if isinstance(pr.get("state"), str) else "closed"
    closed_at = pr.get("closed_at") if isinstance(pr.get("closed_at"), str) else None
    updated_at = pr.get("updated_at") if isinstance(pr.get("updated_at"), str) else None
    is_draft = bool(pr.get("draft"))
    in_merge_queue = bool(
        pr.get("in_merge_queue")
        or pr.get("merge_queue_entry") is not None
        or pr.get("mergeQueueEntry") is not None
    )
    raw_labels = pr.get("labels")
    labels_list: list[str] = []
    if isinstance(raw_labels, list):
        for lbl in raw_labels:
            if isinstance(lbl, dict) and isinstance(lbl.get("name"), str) and lbl["name"].strip():
                labels_list.append(lbl["name"].strip())
            elif isinstance(lbl, str) and lbl.strip():
                labels_list.append(lbl.strip())
    return PullRequestInfo(
        number=number,
        state=state,
        head_ref=head_ref.strip(),
        head_sha=head_sha.strip(),
        merged=merged_flag,
        head_repo_full_name=head_repo_full_name,
        base_repo_full_name=base_repo_full_name,
        closed_at=closed_at,
        merged_at=merged_at,
        updated_at=updated_at,
        is_draft=is_draft,
        labels=tuple(labels_list),
        base_ref=base_ref,
        in_merge_queue=in_merge_queue,
    )


def _sort_prs_most_recent(prs: Sequence[PullRequestInfo]) -> list[PullRequestInfo]:
    return sorted(
        prs,
        key=lambda pr: (pr.merged_at or pr.closed_at or pr.updated_at or "", pr.number),
        reverse=True,
    )


def _is_same_repository(head_repo_full_name: str | None, base_repo_full_name: str | None) -> bool:
    if not head_repo_full_name or not base_repo_full_name:
        return False
    return head_repo_full_name.strip().lower() == base_repo_full_name.strip().lower()


def classify_pr_close(
    *,
    branch: str,
    pr_number: int,
    pr_head_sha: str,
    pr_merged: bool,
    head_repo_full_name: str | None,
    base_repo_full_name: str | None,
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    other_open_pr_numbers: Sequence[int] = (),
    current_ref_sha: str | None = None,
) -> BranchDecision:
    """Shared classifier for `pull_request` `closed` events."""
    pr_info = PullRequestInfo(
        number=pr_number,
        state="closed",
        head_ref=branch,
        head_sha=pr_head_sha,
        merged=pr_merged,
        head_repo_full_name=head_repo_full_name,
        base_repo_full_name=base_repo_full_name,
    )
    if not _is_same_repository(head_repo_full_name, base_repo_full_name):
        return BranchDecision(
            action="skip_fork",
            reason=(
                f"PR #{pr_number} head repository '{head_repo_full_name or 'unknown'}' "
                f"does not match base repository '{base_repo_full_name or 'unknown'}'"
            ),
            branch=branch,
            sha=pr_head_sha,
            pr=pr_info,
        )
    if is_protected_branch(branch, base_branch, extra_protected):
        return BranchDecision(
            action="skip_protected",
            reason=f"branch '{branch}' is protected",
            branch=branch,
            sha=pr_head_sha,
            pr=pr_info,
        )
    blocking_open = [num for num in other_open_pr_numbers if num != pr_number]
    if blocking_open:
        nums = ", ".join(f"#{n}" for n in sorted(blocking_open))
        return BranchDecision(
            action="skip_open_pr",
            reason=f"branch '{branch}' is still referenced by open PR(s): {nums}",
            branch=branch,
            sha=current_ref_sha or pr_head_sha,
            pr=pr_info,
        )
    if current_ref_sha is None:
        return BranchDecision(
            action="skip_already_deleted",
            reason=f"remote branch '{branch}' is already deleted",
            branch=branch,
            sha=pr_head_sha,
            pr=pr_info,
        )
    if current_ref_sha != pr_head_sha:
        if pr_merged:
            return BranchDecision(
                action="skip_post_merge_commits",
                reason=(
                    f"remote branch '{branch}' moved to {current_ref_sha} after merged PR #{pr_number} "
                    f"(expected {pr_head_sha}); preserving unmerged post-merge commits"
                ),
                branch=branch,
                sha=current_ref_sha,
                pr=pr_info,
            )
        return BranchDecision(
            action="skip_sha_mismatch",
            reason=(
                f"remote branch '{branch}' moved to {current_ref_sha} after closed PR #{pr_number} "
                f"(expected {pr_head_sha}); refusing to delete newer commits"
            ),
            branch=branch,
            sha=current_ref_sha,
            pr=pr_info,
        )
    if pr_merged:
        return BranchDecision(
            action="skip_merged_defer",
            reason=f"PR #{pr_number} was merged; defer ref cleanup until scheduled ancestry/tree proof",
            branch=branch,
            sha=current_ref_sha,
            pr=pr_info,
        )
    return BranchDecision(
        action="skip_closed_unmerged",
        reason=f"PR #{pr_number} was closed without merging; preserving branch for review",
        branch=branch,
        sha=current_ref_sha,
        pr=pr_info,
    )


def classify_post_merge_push(
    *,
    branch: str,
    pushed_sha: str,
    deleted: bool = False,
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    open_prs: Sequence[PullRequestInfo] = (),
    closed_prs: Sequence[PullRequestInfo] = (),
) -> BranchDecision:
    """Shared classifier for `push` events to detect pushes onto already-merged PR branches."""
    if deleted or not pushed_sha or pushed_sha == ZERO_SHA:
        return BranchDecision(
            action="skip_deleted_ref",
            reason=f"ref '{branch}' push is a branch deletion",
            branch=branch,
            sha=pushed_sha,
        )
    if is_protected_branch(branch, base_branch, extra_protected):
        return BranchDecision(
            action="skip_protected",
            reason=f"branch '{branch}' is protected",
            branch=branch,
            sha=pushed_sha,
        )
    if open_prs:
        nums = ", ".join(f"#{pr.number}" for pr in open_prs)
        return BranchDecision(
            action="skip_open_pr",
            reason=f"branch '{branch}' has active open PR(s): {nums}",
            branch=branch,
            sha=pushed_sha,
            pr=open_prs[0],
        )
    merged_prs = _sort_prs_most_recent([pr for pr in closed_prs if pr.merged])
    if merged_prs:
        latest_merged = merged_prs[0]
        return BranchDecision(
            action="warn_post_merge_push",
            reason=(
                f"commit {pushed_sha} was pushed to branch '{branch}' after PR #{latest_merged.number} "
                "was already merged (and no open PR exists)"
            ),
            branch=branch,
            sha=pushed_sha,
            pr=latest_merged,
        )
    return BranchDecision(
        action="skip_no_merged_pr",
        reason=f"branch '{branch}' has no previously merged PR",
        branch=branch,
        sha=pushed_sha,
    )


def classify_reconciliation_branch(
    *,
    branch: str,
    current_sha: str,
    is_git_merged: bool,
    open_pr_branches: set[str] | frozenset[str],
    closed_prs: Sequence[PullRequestInfo] = (),
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    stale_mode: bool = False,
    commits_behind: int | None = None,
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    tree_eval: TreeMergeEvaluation | None = None,
    age_days: float | None = None,
    max_age_days: int | None = None,
    recovery_comment: RecoveryCommentInfo | None = None,
    clean_grace_days: int = DEFAULT_CLEAN_POST_MERGE_GRACE_DAYS,
    clean_severe_drift_commits: int = DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS,
    archive_ref_prefix: str = "",
    closed_sha_mismatch_max_age_days: int | None = None,
    orphan_severe_drift_commits: int = DEFAULT_ORPHAN_SEVERE_DRIFT_COMMITS,
    orphan_min_age_days: float = DEFAULT_ORPHAN_MIN_AGE_DAYS,
    orphan_severe_drift_min_age_days: float | None = None,
) -> BranchDecision:
    """Shared classifier for reconciliation across merged, closed-PR, post-merge, and stale branches."""
    effective_severe_drift_min_age_days = (
        orphan_severe_drift_min_age_days
        if orphan_severe_drift_min_age_days is not None
        else min(orphan_min_age_days, DEFAULT_ORPHAN_SEVERE_DRIFT_MIN_AGE_DAYS)
    )
    age_display = f"{age_days:.2f}" if age_days is not None and age_days < 1.0 else (f"{age_days:.1f}" if age_days is not None else "")
    if is_protected_branch(branch, base_branch, extra_protected):
        return BranchDecision(
            action="skip_protected",
            reason=f"branch '{branch}' is protected",
            branch=branch,
            sha=current_sha,
        )
    if branch in open_pr_branches:
        return BranchDecision(
            action="skip_open_pr",
            reason=f"branch '{branch}' backs an open PR",
            branch=branch,
            sha=current_sha,
        )
    if is_git_merged:
        return BranchDecision(
            action="delete_merged_git",
            reason=f"branch '{branch}' is git-merged into '{base_branch}'",
            branch=branch,
            sha=current_sha,
        )

    def _preserve_post_merge(merged_pr: PullRequestInfo, default_reason: str) -> BranchDecision:
        if tree_eval is None or tree_eval.status == "error":
            return BranchDecision(
                action="skip_post_merge_commits",
                reason=default_reason + "; preserving without verified merge-tree evaluation",
                branch=branch,
                sha=current_sha,
                pr=merged_pr,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )

        if tree_eval.is_conflict:
            effective_conflict_max_age = (
                max_age_days if max_age_days is not None else DEFAULT_CONFLICT_POST_MERGE_MAX_AGE_DAYS
            )
            behind_exceeded = commits_behind is not None and commits_behind >= min_commits_behind
            age_exceeded = age_days is not None and age_days >= effective_conflict_max_age
            if behind_exceeded or age_exceeded:
                if stale_mode:
                    return BranchDecision(
                        action="skip_handled_by_pr_reconciliation",
                        reason=(
                            f"conflicting post-merge branch '{branch}' after PR #{merged_pr.number} "
                            "exceeded expiry threshold (handled by merged/closed PR reconciliation)"
                        ),
                        branch=branch,
                        sha=current_sha,
                        pr=merged_pr,
                        tree_eval=tree_eval,
                        commits_behind=commits_behind,
                        age_days=age_days,
                    )
                return BranchDecision(
                    action="delete_post_merge_conflict_expired",
                    reason=(
                        f"conflicting post-merge branch '{branch}' after PR #{merged_pr.number} "
                        f"exceeded conflict expiry limits (behind={commits_behind}, age_days={age_days}); "
                        "eligible for archive-backed expiry"
                    ),
                    branch=branch,
                    sha=current_sha,
                    pr=merged_pr,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )

        if tree_eval.is_clean_diff and recovery_comment is not None and recovery_comment.exists:
            effective_clean_max_age = (
                max_age_days if max_age_days is not None else DEFAULT_CLEAN_POST_MERGE_MAX_AGE_DAYS
            )
            severe_drift_eligible = (
                bool(archive_ref_prefix.strip())
                and commits_behind is not None
                and commits_behind >= clean_severe_drift_commits
            )
            grace_elapsed = (
                recovery_comment.age_days is not None
                and recovery_comment.age_days >= clean_grace_days
                and (
                    (commits_behind is not None and commits_behind >= min_commits_behind)
                    or (age_days is not None and age_days >= effective_clean_max_age)
                )
            )
            if recovery_comment.recovery_pr_recorded or severe_drift_eligible or grace_elapsed:
                if stale_mode:
                    return BranchDecision(
                        action="skip_handled_by_pr_reconciliation",
                        reason=(
                            f"clean post-merge branch '{branch}' after PR #{merged_pr.number} "
                            "exceeded grace/recovery window (handled by merged/closed PR reconciliation)"
                        ),
                        branch=branch,
                        sha=current_sha,
                        pr=merged_pr,
                        tree_eval=tree_eval,
                        commits_behind=commits_behind,
                        age_days=age_days,
                    )
                return BranchDecision(
                    action="delete_post_merge_clean_expired",
                    reason=(
                        f"clean post-merge branch '{branch}' after PR #{merged_pr.number} "
                        "passed recovery/grace window; eligible for archive-backed expiry"
                    ),
                    branch=branch,
                    sha=current_sha,
                    pr=merged_pr,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )

        return BranchDecision(
            action="skip_post_merge_commits",
            reason=default_reason + "; preserving within TTL/grace window",
            branch=branch,
            sha=current_sha,
            pr=merged_pr,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            age_days=age_days,
        )

    ordered_closed = _sort_prs_most_recent(closed_prs)
    if ordered_closed:
        latest_pr = ordered_closed[0]
        if latest_pr.merged:
            if current_sha == latest_pr.head_sha and tree_eval is not None and tree_eval.is_noop:
                if stale_mode:
                    return BranchDecision(
                        action="skip_handled_by_pr_reconciliation",
                        reason=(
                            f"branch '{branch}' matches merged PR #{latest_pr.number} "
                            "(handled by merged/closed PR reconciliation)"
                        ),
                        branch=branch,
                        sha=current_sha,
                        pr=latest_pr,
                    )
                return BranchDecision(
                    action="delete_merged_pr",
                    reason=f"branch '{branch}' matches merged PR #{latest_pr.number} and merged tree equals the current base",
                    branch=branch,
                    sha=current_sha,
                    pr=latest_pr,
                )
            if tree_eval is not None and tree_eval.is_noop:
                if stale_mode:
                    return BranchDecision(
                        action="skip_handled_by_pr_reconciliation",
                        reason=(
                            f"branch '{branch}' is a post-merge tree-level no-op after PR #{latest_pr.number} "
                            "(handled by merged/closed PR reconciliation)"
                        ),
                        branch=branch,
                        sha=current_sha,
                        pr=latest_pr,
                        tree_eval=tree_eval,
                        commits_behind=commits_behind,
                        age_days=age_days,
                    )
                return BranchDecision(
                    action="delete_post_merge_noop",
                    reason=(
                        f"branch '{branch}' moved to {current_sha} after merged PR #{latest_pr.number} "
                        f"(head SHA {latest_pr.head_sha}) but merged tree equals '{base_branch}' (no-op)"
                    ),
                    branch=branch,
                    sha=current_sha,
                    pr=latest_pr,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )
            return _preserve_post_merge(
                latest_pr,
                (
                    f"branch '{branch}' has post-merge commit {current_sha} beyond merged PR #{latest_pr.number} "
                    f"(merged head SHA {latest_pr.head_sha}); preserving branch"
                ),
            )

        # Closure is not proof of integration. Preserve all unique work even after
        # a later push, old merge, conflict, or age/drift threshold. Only a proven
        # tree-level no-op may be reconciled (the git-merged case is above).
        if tree_eval is not None and tree_eval.is_noop:
            if stale_mode:
                return BranchDecision(
                    action="skip_handled_by_pr_reconciliation",
                    reason=f"branch '{branch}' is a tree-level no-op after closed PR #{latest_pr.number}",
                    branch=branch,
                    sha=current_sha,
                    pr=latest_pr,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )
            return BranchDecision(
                action="delete_closed_pr_noop",
                reason=f"branch '{branch}' merged tree equals '{base_branch}' (no-op) after closed PR #{latest_pr.number}",
                branch=branch,
                sha=current_sha,
                pr=latest_pr,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )
        effective_closed_max_age = (
            closed_sha_mismatch_max_age_days
            if closed_sha_mismatch_max_age_days is not None
            else (max_age_days if max_age_days is not None else DEFAULT_CLOSED_SHA_MISMATCH_MAX_AGE_DAYS)
        )
        closed_age_expired = age_days is not None and age_days >= effective_closed_max_age
        closed_conflict_drift_expired = (
            tree_eval is not None
            and tree_eval.is_conflict
            and commits_behind is not None
            and commits_behind >= min_commits_behind
            and age_days is not None
            and age_days >= orphan_min_age_days
        )
        closed_severe_drift_expired = (
            commits_behind is not None
            and commits_behind >= orphan_severe_drift_commits
            and age_days is not None
            and age_days >= effective_severe_drift_min_age_days
        )
        if (tree_eval is None or tree_eval.status != "error") and (
            closed_age_expired or closed_conflict_drift_expired or closed_severe_drift_expired
        ):
            if stale_mode:
                return BranchDecision(
                    action="skip_handled_by_pr_reconciliation",
                    reason=(
                        f"closed-unmerged PR #{latest_pr.number} branch '{branch}' exceeded "
                        "expiry thresholds (handled by merged/closed PR reconciliation)"
                    ),
                    branch=branch,
                    sha=current_sha,
                    pr=latest_pr,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )
            expired_action = (
                "delete_closed_unmerged_expired"
                if current_sha == latest_pr.head_sha
                else "delete_closed_sha_mismatch_expired"
            )
            if closed_age_expired:
                trigger_detail = f"aged {age_display}d (>= {effective_closed_max_age}d)"
            elif closed_conflict_drift_expired:
                trigger_detail = (
                    f"conflicts with '{base_branch}', {commits_behind} commits behind "
                    f"(>= {min_commits_behind}) and {age_display}d old (>= {orphan_min_age_days:g}d)"
                )
            else:
                trigger_detail = (
                    f"severely drifted {commits_behind} commits behind "
                    f"(>= {orphan_severe_drift_commits}) and {age_display}d old (>= {effective_severe_drift_min_age_days:g}d)"
                )
            return BranchDecision(
                action=expired_action,
                reason=(
                    f"closed-unmerged PR #{latest_pr.number} branch '{branch}' {trigger_detail}; "
                    "eligible for archive-backed expiry"
                ),
                branch=branch,
                sha=current_sha,
                pr=latest_pr,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )
        return BranchDecision(
            action="skip_closed_unmerged" if current_sha == latest_pr.head_sha else "skip_sha_mismatch",
            reason=f"closed-unmerged PR #{latest_pr.number}; preserving branch within TTL",
            branch=branch,
            sha=current_sha,
            pr=latest_pr,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            age_days=age_days,
        )

    # No open or closed PRs exist for this unmerged branch.
    effective_prless_max_age = (
        max_age_days if max_age_days is not None else DEFAULT_STALE_PRLESS_MAX_AGE_DAYS
    )
    standard_prless_expired = (
        commits_behind is not None
        and commits_behind >= min_commits_behind
        and age_days is not None
        and age_days >= effective_prless_max_age
    )
    conflict_drift_prless_expired = (
        _is_automated_prless_branch(branch)
        and tree_eval is not None
        and tree_eval.is_conflict
        and commits_behind is not None
        and commits_behind >= min_commits_behind
        and age_days is not None
        and age_days >= orphan_min_age_days
    )
    severe_drift_prless_expired = (
        commits_behind is not None
        and commits_behind >= orphan_severe_drift_commits
        and age_days is not None
        and age_days >= effective_severe_drift_min_age_days
    )
    if branch.startswith(FOLLOW_UP_BRANCH_PREFIX):
        if tree_eval is not None and tree_eval.is_noop:
            if stale_mode:
                return BranchDecision(
                    action="skip_handled_by_pr_reconciliation",
                    reason=(
                        f"PR-less follow-up branch '{branch}' merged tree equals '{base_branch}' "
                        "(handled by merged/closed PR reconciliation)"
                    ),
                    branch=branch,
                    sha=current_sha,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )
            return BranchDecision(
                action="delete_orphan_follow_up_noop",
                reason=f"PR-less follow-up branch '{branch}' merged tree equals '{base_branch}' (no-op)",
                branch=branch,
                sha=current_sha,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )
        if (tree_eval is None or tree_eval.status != "error") and (
            standard_prless_expired or conflict_drift_prless_expired or severe_drift_prless_expired
        ):
            if stale_mode:
                return BranchDecision(
                    action="skip_handled_by_pr_reconciliation",
                    reason=(
                        f"PR-less follow-up branch '{branch}' exceeded stale thresholds "
                        "(handled by merged/closed PR reconciliation)"
                    ),
                    branch=branch,
                    sha=current_sha,
                    tree_eval=tree_eval,
                    commits_behind=commits_behind,
                    age_days=age_days,
                )
            if standard_prless_expired:
                prless_detail = (
                    f"is {commits_behind} commits behind (>= {min_commits_behind}) "
                    f"and {age_display}d old (>= {effective_prless_max_age}d)"
                )
            elif conflict_drift_prless_expired:
                prless_detail = (
                    f"conflicts with '{base_branch}', {commits_behind} commits behind "
                    f"(>= {min_commits_behind}) and {age_display}d old (>= {orphan_min_age_days:g}d)"
                )
            else:
                prless_detail = (
                    f"is severely drifted {commits_behind} commits behind "
                    f"(>= {orphan_severe_drift_commits}) and {age_display}d old (>= {effective_severe_drift_min_age_days:g}d)"
                )
            return BranchDecision(
                action="delete_orphan_follow_up_stale",
                reason=(
                    f"PR-less follow-up branch '{branch}' {prless_detail}; "
                    "eligible for archive-backed expiry"
                ),
                branch=branch,
                sha=current_sha,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )

    if stale_mode:
        if (tree_eval is None or tree_eval.status != "error") and (
            standard_prless_expired or conflict_drift_prless_expired or severe_drift_prless_expired
        ):
            if standard_prless_expired:
                prless_detail = (
                    f"is {commits_behind} commits behind (>= {min_commits_behind}) "
                    f"and {age_display}d old (>= {effective_prless_max_age}d)"
                )
            elif conflict_drift_prless_expired:
                prless_detail = (
                    f"conflicts with '{base_branch}', {commits_behind} commits behind "
                    f"(>= {min_commits_behind}) and {age_display}d old (>= {orphan_min_age_days:g}d)"
                )
            else:
                prless_detail = (
                    f"is severely drifted {commits_behind} commits behind "
                    f"(>= {orphan_severe_drift_commits}) and {age_display}d old (>= {effective_severe_drift_min_age_days:g}d)"
                )
            return BranchDecision(
                action="delete_stale_prless",
                reason=(
                    f"unmerged PR-less branch '{branch}' {prless_detail}; "
                    "eligible for archive-backed expiry"
                ),
                branch=branch,
                sha=current_sha,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )
        if (
            commits_behind is not None
            and commits_behind < min_commits_behind
            and commits_behind < orphan_severe_drift_commits
        ):
            return BranchDecision(
                action="skip_below_threshold",
                reason=(
                    f"unmerged PR-less branch '{branch}' is only {commits_behind} commits behind "
                    f"(< {min_commits_behind})"
                ),
                branch=branch,
                sha=current_sha,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                age_days=age_days,
            )

    return BranchDecision(
        action="skip_unmerged_no_pr",
        reason=f"unmerged PR-less branch '{branch}'; preserving within TTL/drift limits",
        branch=branch,
        sha=current_sha,
        tree_eval=tree_eval,
        commits_behind=commits_behind,
        age_days=age_days,
    )


def _link_header_has_next(headers: Any) -> bool:
    if headers is None:
        return False
    link = headers.get("Link") or headers.get("link")
    if not link:
        return False
    return 'rel="next"' in str(link)


def _github_api_get_paginated(
    url_template: str,
    *,
    token: str | None = None,
    max_pages: int = MAX_OPEN_PR_PAGES,
    per_page: int = 100,
    context: str = "GitHub API paginated request",
) -> list[Any]:
    """Fetch all pages of a GitHub REST list endpoint, failing closed on any API or pagination error."""
    items: list[Any] = []
    expected_next = False
    headers = _github_headers(token)
    for page in range(1, max_pages + 1):
        url = url_template.format(page=page, per_page=per_page)
        request = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                body = response.read().decode("utf-8")
                resp_headers = getattr(response, "headers", None)
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace").strip()
            raise PruneError(
                f"GitHub API HTTP {exc.code} during {context} (page {page}): {detail}",
                http_status=exc.code,
            ) from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise PruneError(
                f"GitHub API network error during {context} (page {page}): {exc}"
            ) from exc

        try:
            payload = json.loads(body)
        except json.JSONDecodeError as exc:
            raise PruneError(
                f"invalid JSON from GitHub API during {context} (page {page}): {exc}"
            ) from exc

        if not isinstance(payload, list):
            raise PruneError(
                f"unexpected GitHub API response during {context} (page {page}): expected JSON list."
            )
        if expected_next and not payload:
            raise PruneError(
                f"incomplete pagination during {context}: expected page {page} from Link rel='next' but received empty list."
            )

        items.extend(payload)
        has_next = _link_header_has_next(resp_headers)
        if has_next:
            if page >= max_pages:
                raise PruneError(
                    f"incomplete pagination during {context}: reached page cap ({max_pages}) while Link rel='next' remained."
                )
            expected_next = True
            continue
        if len(payload) < per_page:
            break
        if page >= max_pages:
            raise PruneError(
                f"incomplete pagination during {context}: reached page cap ({max_pages}) with a full page of {per_page} items."
            )
        expected_next = False
    return items


def fetch_open_prs_via_rest(
    repo: str,
    *,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
    max_pages: int = MAX_OPEN_PR_PAGES,
) -> list[PullRequestInfo]:
    """Fetch all open pull requests (including drafts, labels, and repo metadata) with fail-closed pagination."""
    url_template = f"{api_url.rstrip('/')}/repos/{repo}/pulls?state=open&per_page={{per_page}}&page={{page}}"
    raw_items = _github_api_get_paginated(
        url_template,
        token=token,
        max_pages=max_pages,
        per_page=100,
        context=f"querying open PRs for '{repo}'",
    )
    prs: list[PullRequestInfo] = []
    for raw in raw_items:
        parsed = _parse_pr_info(raw)
        if parsed is not None:
            prs.append(parsed)
    return prs


def load_open_prs_from_file(path: Path) -> list[PullRequestInfo]:
    """Load open pull request metadata from a JSON array file (for offline dry-run or tests)."""
    try:
        raw_text = path.read_text(encoding="utf-8")
    except OSError as exc:
        raise PruneError(f"failed to read --open-prs-file '{path}': {exc}") from exc
    try:
        payload = json.loads(raw_text)
    except json.JSONDecodeError as exc:
        raise PruneError(f"invalid JSON in --open-prs-file '{path}': {exc}") from exc
    if not isinstance(payload, list):
        raise PruneError(f"unexpected --open-prs-file '{path}' format (expected JSON array).")
    prs: list[PullRequestInfo] = []
    for item in payload:
        parsed = _parse_pr_info(item)
        if parsed is not None:
            prs.append(parsed)
    return prs


def validate_automated_draft_prefixes(prefixes: Sequence[str]) -> tuple[str, ...]:
    """Validate and normalize automated branch prefixes for draft preview (fail closed on empty/wildcard)."""
    cleaned: list[str] = []
    for raw in prefixes:
        value = raw.strip()
        if not value:
            raise PruneError(
                "automated draft preview requires explicit non-empty branch prefixes (e.g. --draft-prefix dot/ --draft-prefix stitch/); empty prefix is disallowed."
            )
        if value not in cleaned:
            cleaned.append(value)
    if not cleaned:
        raise PruneError(
            "automated draft preview requires at least one configured automated branch prefix."
        )
    return tuple(cleaned)


def has_keep_draft_label(labels: Sequence[str]) -> bool:
    """Return True if the PR carries the opt-out ``keep-draft`` label (case-insensitive)."""
    return any(lbl.strip().lower() == KEEP_DRAFT_LABEL for lbl in labels)


def classify_draft_expiry(
    *,
    pr: PullRequestInfo,
    current_sha: str,
    automated_prefixes: Sequence[str],
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    tree_eval: TreeMergeEvaluation | None = None,
    commits_behind: int | None = None,
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    inactivity_days: float | None = None,
    ttl_days: float = DEFAULT_DRAFT_EXPIRY_TTL_DAYS,
) -> DraftExpiryDecision:
    """Classify an open draft PR for human review only; no expiry is authorized."""
    branch = pr.head_ref.strip()
    if pr.state.lower() != "open":
        return DraftExpiryDecision(
            action="skip_not_open",
            reason=f"PR #{pr.number} is not open",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if not pr.is_draft:
        return DraftExpiryDecision(
            action="skip_not_draft",
            reason=f"PR #{pr.number} is not a draft pull request",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if is_protected_branch(branch, base_branch, extra_protected):
        return DraftExpiryDecision(
            action="skip_protected",
            reason=f"branch '{branch}' is protected",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if not _is_same_repository(pr.head_repo_full_name, pr.base_repo_full_name):
        return DraftExpiryDecision(
            action="skip_fork",
            reason=f"draft PR #{pr.number} originates from a fork or unverified head repository",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if pr.base_ref != base_branch:
        return DraftExpiryDecision(
            action="skip_other_base",
            reason=f"draft PR #{pr.number} targets '{pr.base_ref}' instead of '{base_branch}'",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    normalized_prefixes = validate_automated_draft_prefixes(automated_prefixes)
    if not any(branch.startswith(prefix) for prefix in normalized_prefixes):
        return DraftExpiryDecision(
            action="skip_non_automated_prefix",
            reason=f"branch '{branch}' is outside automated draft prefix allowlist {list(normalized_prefixes)}",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if has_keep_draft_label(pr.labels):
        return DraftExpiryDecision(
            action="skip_keep_draft",
            reason=f"draft PR #{pr.number} carries opt-out label '{KEEP_DRAFT_LABEL}'",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if not current_sha or not pr.head_sha or current_sha != pr.head_sha:
        return DraftExpiryDecision(
            action="skip_sha_mismatch",
            reason=(
                f"remote branch '{branch}' SHA ({current_sha or 'missing'}) does not match "
                f"draft PR #{pr.number} head SHA ({pr.head_sha or 'missing'})"
            ),
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if tree_eval is None or tree_eval.status == "error":
        detail = tree_eval.detail if tree_eval is not None else "missing merge-tree evaluation"
        return DraftExpiryDecision(
            action="error_merge_tree",
            reason=f"git merge-tree error for draft PR #{pr.number} ({branch}): {detail}",
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            inactivity_days=inactivity_days,
        )
    has_conflict = tree_eval.is_conflict
    has_drift = commits_behind is not None and commits_behind >= min_commits_behind
    if not (has_conflict or has_drift):
        return DraftExpiryDecision(
            action="skip_not_conflicting_or_stale",
            reason=(
                f"draft PR #{pr.number} has neither merge conflict (status={tree_eval.status}) "
                f"nor drift >= {min_commits_behind} (behind={commits_behind})"
            ),
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            inactivity_days=inactivity_days,
        )
    if inactivity_days is None or inactivity_days < ttl_days:
        age_desc = f"{inactivity_days:.1f}d" if inactivity_days is not None else "unknown"
        return DraftExpiryDecision(
            action="skip_within_ttl",
            reason=f"draft PR #{pr.number} inactivity ({age_desc}) is below TTL ({ttl_days}d)",
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            inactivity_days=inactivity_days,
        )

    trigger_bits: list[str] = []
    if has_conflict:
        trigger_bits.append("git merge-tree conflict")
    if has_drift:
        trigger_bits.append(f"{commits_behind} commits behind '{base_branch}' (>= {min_commits_behind})")
    trigger_bits.append(f"inactive {inactivity_days:.1f}d (>= {ttl_days}d TTL)")
    trigger_summary = ", ".join(trigger_bits)

    return DraftExpiryDecision(
        action="review_stale_draft",
        reason=f"manual review only ({trigger_summary}); no PR or branch mutation",
        pr=pr,
        branch=branch,
        sha=current_sha,
        tree_eval=tree_eval,
        commits_behind=commits_behind,
        inactivity_days=inactivity_days,
    )


def collect_draft_expiry_decisions(
    *,
    open_prs: Sequence[PullRequestInfo],
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    automated_prefixes: Sequence[str] = DEFAULT_DRAFT_EXPIRY_PREFIXES,
    extra_protected: frozenset[str] = frozenset(),
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    ttl_days: float = DEFAULT_DRAFT_EXPIRY_TTL_DAYS,
    now: float | None = None,
    cwd: Path | None = None,
) -> list[DraftExpiryDecision]:
    """Evaluate open PRs for report-only staleness, failing closed on git merge-tree or API error."""
    normalized_prefixes = validate_automated_draft_prefixes(automated_prefixes)
    base_ref = f"{remote}/{base_branch}"
    current_ts = time.time() if now is None else now
    decisions: list[DraftExpiryDecision] = []

    for pr in sorted(open_prs, key=lambda item: item.number):
        branch = pr.head_ref.strip()
        # Fast pre-checks that do not require local git or per-PR API calls.
        if (
            pr.state.lower() != "open"
            or not pr.is_draft
            or is_protected_branch(branch, base_branch, extra_protected)
            or not _is_same_repository(pr.head_repo_full_name, pr.base_repo_full_name)
            or pr.base_ref != base_branch
            or not any(branch.startswith(prefix) for prefix in normalized_prefixes)
            or has_keep_draft_label(pr.labels)
        ):
            decisions.append(
                classify_draft_expiry(
                    pr=pr,
                    current_sha="",
                    automated_prefixes=normalized_prefixes,
                    base_branch=base_branch,
                    extra_protected=extra_protected,
                    min_commits_behind=min_commits_behind,
                    ttl_days=ttl_days,
                )
            )
            continue

        branch_ref = f"{remote}/{branch}"
        ref_proc = run_git(["rev-parse", "--verify", branch_ref], cwd=cwd)
        if ref_proc.returncode != 0:
            decisions.append(
                DraftExpiryDecision(
                    action="skip_missing_remote_ref",
                    reason=f"remote ref '{branch_ref}' not found locally",
                    pr=pr,
                    branch=branch,
                    sha="",
                )
            )
            continue
        current_sha = ref_proc.stdout.strip()
        if not current_sha or not pr.head_sha or current_sha != pr.head_sha:
            decisions.append(
                classify_draft_expiry(
                    pr=pr,
                    current_sha=current_sha,
                    automated_prefixes=normalized_prefixes,
                    base_branch=base_branch,
                    extra_protected=extra_protected,
                    min_commits_behind=min_commits_behind,
                    ttl_days=ttl_days,
                )
            )
            continue

        tree_eval = evaluate_tree_equivalence(base_ref, branch_ref, cwd=cwd)
        if tree_eval.status == "error":
            raise PruneError(
                f"git merge-tree failed for draft PR #{pr.number} ({branch_ref}); failing closed for run: {tree_eval.detail}"
            )
        commits_behind = count_commits_behind(base_ref, branch_ref, cwd=cwd)

        commit_age_days = get_ref_age_days(branch_ref, now=current_ts, cwd=cwd)
        updated_ts = _parse_iso8601_timestamp(pr.updated_at)
        updated_age_days = (
            max(0.0, (current_ts - updated_ts) / 86400.0) if updated_ts is not None else None
        )
        if updated_age_days is not None:
            inactivity_days: float | None = min(commit_age_days, updated_age_days)
        else:
            inactivity_days = None

        # A stale or forged comment is neither evidence of integration nor permission
        # to close a draft. Do not read issue comments at all.
        decisions.append(
            classify_draft_expiry(
                pr=pr,
                current_sha=current_sha,
                automated_prefixes=normalized_prefixes,
                base_branch=base_branch,
                extra_protected=extra_protected,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                min_commits_behind=min_commits_behind,
                inactivity_days=inactivity_days,
                ttl_days=ttl_days,
            )
        )

    return decisions


def run_draft_expiry(
    *,
    repo: str | None,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    automated_prefixes: Sequence[str] = DEFAULT_DRAFT_EXPIRY_PREFIXES,
    extra_protected: frozenset[str] = frozenset(),
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    ttl_days: float = DEFAULT_DRAFT_EXPIRY_TTL_DAYS,
    max_candidates: int = DEFAULT_DRAFT_PREVIEW_MAX_CANDIDATES,
    open_prs_file: Path | None = None,
    report_json: Path | None = None,
    token: str | None = None,
    dry_run: bool = False,
    now: float | None = None,
    api_url: str = GITHUB_API_URL,
    cwd: Path | None = None,
) -> int:
    """Always report only, even when a legacy caller supplies dry_run=False."""
    normalized_prefixes = validate_automated_draft_prefixes(automated_prefixes)
    if max_candidates < 0 or min_commits_behind < 0 or not math.isfinite(ttl_days) or ttl_days < 0:
        raise PruneError("draft preview candidate cap, drift and finite TTL must be non-negative")
    if not dry_run:
        print("[prune_merged_branches] Draft preview is always report-only; live mode is unavailable.")

    resolved_repo = repo or infer_github_repo(remote, cwd=cwd)
    if open_prs_file is not None:
        open_prs = load_open_prs_from_file(open_prs_file)
    else:
        if not resolved_repo:
            raise PruneError(
                f"cannot determine GitHub owner/repo from remote '{remote}'; "
                "pass --repo owner/repo or --open-prs-file PATH for draft preview."
            )
        open_prs = fetch_open_prs_via_rest(resolved_repo, token=token, api_url=api_url)

    decisions = collect_draft_expiry_decisions(
        open_prs=open_prs,
        remote=remote,
        base_branch=base_branch,
        automated_prefixes=normalized_prefixes,
        extra_protected=extra_protected,
        min_commits_behind=min_commits_behind,
        ttl_days=ttl_days,
        now=now,
        cwd=cwd,
    )
    eligible = sorted(
        (d for d in decisions if d.action == "review_stale_draft"),
        key=lambda d: (-(d.inactivity_days or 0.0), d.pr.number),
    )
    candidates = eligible[:max_candidates]
    skipped_counts: dict[str, int] = {}
    for decision in decisions:
        if decision.action != "review_stale_draft":
            skipped_counts[decision.action] = skipped_counts.get(decision.action, 0) + 1
    deferred = len(eligible) - len(candidates)
    print(
        f"[prune_merged_branches] Draft staleness preview: {len(eligible)} eligible for human review; "
        f"{len(candidates)} listed, {deferred} deferred by --draft-max-candidates={max_candidates}. "
        "All PRs and refs retained."
    )
    for candidate in candidates:
        print(
            f"  PR #{candidate.pr.number} {remote}/{candidate.branch} "
            f"(sha={candidate.sha}, behind={candidate.commits_behind}, "
            f"inactivity_days={candidate.inactivity_days}, "
            f"merge_status={candidate.tree_eval.status if candidate.tree_eval else 'unknown'})"
        )

    if report_json is not None:
        report_json.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "mode": "draft_staleness_preview",
            "report_only": True,
            "dry_run": True,
            "remote": remote,
            "base_branch": base_branch,
            "prefixes": list(normalized_prefixes),
            "ttl_days": ttl_days,
            "min_commits_behind": min_commits_behind,
            "max_candidates": max_candidates,
            "eligible_count": len(eligible),
            "review_candidates": [
                {
                    "pr_number": d.pr.number,
                    "branch": d.branch,
                    "sha": d.sha,
                    "commits_behind": d.commits_behind,
                    "inactivity_days": round(d.inactivity_days, 2) if d.inactivity_days is not None else None,
                    "merge_status": d.tree_eval.status if d.tree_eval is not None else None,
                    "reason": d.reason,
                }
                for d in candidates
            ],
            "deferred_by_cap": deferred,
            "skipped_counts": skipped_counts,
            "warned": 0,
            "closed": 0,
            "deleted_branches": 0,
        }
        report_json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    return 0


def has_keep_open_or_draft_label(labels: Sequence[str]) -> bool:
    """Return True if the PR carries an opt-out ``keep-open`` or ``keep-draft`` label (case-insensitive)."""
    return any(lbl.strip().lower() in (KEEP_OPEN_LABEL, KEEP_DRAFT_LABEL) for lbl in labels)


def validate_automated_pr_prefixes(prefixes: Sequence[str]) -> tuple[str, ...]:
    """Validate and normalize automated branch prefixes for non-draft PR expiry (fail closed on empty/wildcard)."""
    cleaned: list[str] = []
    for raw in prefixes:
        value = raw.strip()
        if not value:
            raise PruneError(
                "automated PR expiry requires explicit non-empty branch prefixes "
                "(e.g. --automated-pr-prefix dot/ --automated-pr-prefix codex/ --automated-pr-prefix stitch/); "
                "empty prefix is disallowed."
            )
        if value not in cleaned:
            cleaned.append(value)
    if not cleaned:
        raise PruneError(
            "automated PR expiry requires at least one configured automated branch prefix."
        )
    return tuple(cleaned)


def classify_automated_pr_expiry(
    *,
    pr: PullRequestInfo,
    current_sha: str,
    automated_prefixes: Sequence[str],
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    tree_eval: TreeMergeEvaluation | None = None,
    commits_behind: int | None = None,
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    commit_age_days: float | None = None,
    ttl_days: float = DEFAULT_AUTOMATED_PR_EXPIRY_TTL_DAYS,
    warning_comment: AutomatedPrExpiryWarningInfo | None = None,
    grace_hours: float = DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS,
    severe_drift_commits: int = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS,
    severe_drift_ttl_days: float = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS,
    severe_drift_grace_hours: float = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS,
) -> AutomatedPrExpiryDecision:
    """Classify an open non-draft automated PR for two-step stale expiry (warn -> wait_grace -> close)."""
    branch = pr.head_ref.strip()
    if pr.state.lower() != "open":
        return AutomatedPrExpiryDecision(
            action="skip_not_open",
            reason=f"PR #{pr.number} is not open",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if pr.is_draft:
        return AutomatedPrExpiryDecision(
            action="skip_draft",
            reason=f"PR #{pr.number} is a draft pull request",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if pr.in_merge_queue:
        return AutomatedPrExpiryDecision(
            action="skip_in_merge_queue",
            reason=f"PR #{pr.number} is currently in the GitHub Merge Queue",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if is_protected_branch(branch, base_branch, extra_protected):
        return AutomatedPrExpiryDecision(
            action="skip_protected",
            reason=f"branch '{branch}' is protected",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if not _is_same_repository(pr.head_repo_full_name, pr.base_repo_full_name):
        return AutomatedPrExpiryDecision(
            action="skip_fork",
            reason=f"PR #{pr.number} originates from a fork or unverified head repository",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if pr.base_ref != base_branch:
        return AutomatedPrExpiryDecision(
            action="skip_other_base",
            reason=f"PR #{pr.number} targets '{pr.base_ref}' instead of '{base_branch}'",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    normalized_prefixes = validate_automated_pr_prefixes(automated_prefixes)
    if not any(branch.startswith(prefix) for prefix in normalized_prefixes):
        return AutomatedPrExpiryDecision(
            action="skip_non_automated_prefix",
            reason=f"branch '{branch}' is outside automated PR prefix allowlist {list(normalized_prefixes)}",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if has_keep_open_or_draft_label(pr.labels):
        return AutomatedPrExpiryDecision(
            action="skip_keep_label",
            reason=f"PR #{pr.number} carries opt-out label ('{KEEP_OPEN_LABEL}' or '{KEEP_DRAFT_LABEL}')",
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if not current_sha or not pr.head_sha or current_sha != pr.head_sha:
        return AutomatedPrExpiryDecision(
            action="skip_sha_mismatch",
            reason=(
                f"remote branch '{branch}' SHA ({current_sha or 'missing'}) does not match "
                f"PR #{pr.number} head SHA ({pr.head_sha or 'missing'})"
            ),
            pr=pr,
            branch=branch,
            sha=current_sha,
        )
    if tree_eval is None or tree_eval.status == "error":
        detail = tree_eval.detail if tree_eval is not None else "missing merge-tree evaluation"
        return AutomatedPrExpiryDecision(
            action="error_merge_tree",
            reason=f"git merge-tree error for PR #{pr.number} ({branch}): {detail}",
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            commit_age_days=commit_age_days,
        )
    has_conflict = tree_eval.is_conflict
    has_drift = commits_behind is not None and commits_behind >= min_commits_behind
    has_severe_drift = commits_behind is not None and commits_behind >= severe_drift_commits
    if not (has_conflict or has_drift or has_severe_drift):
        return AutomatedPrExpiryDecision(
            action="skip_not_conflicting_or_stale",
            reason=(
                f"PR #{pr.number} has neither merge conflict (status={tree_eval.status}) "
                f"nor drift >= {min_commits_behind} (behind={commits_behind})"
            ),
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            commit_age_days=commit_age_days,
        )
    qualifies_standard = (
        (has_conflict or has_drift)
        and commit_age_days is not None
        and commit_age_days >= ttl_days
    )
    qualifies_severe_drift = (
        has_severe_drift
        and commit_age_days is not None
        and commit_age_days >= severe_drift_ttl_days
    )
    if not (qualifies_standard or qualifies_severe_drift):
        age_desc = f"{commit_age_days:.1f}d" if commit_age_days is not None else "unknown"
        if has_severe_drift and severe_drift_ttl_days < ttl_days:
            skip_reason = (
                f"PR #{pr.number} head-commit age ({age_desc}) is below severe-drift TTL "
                f"({severe_drift_ttl_days:g}d) and standard TTL ({ttl_days:g}d)"
            )
        else:
            skip_reason = f"PR #{pr.number} head-commit age ({age_desc}) is below TTL ({ttl_days:g}d)"
        return AutomatedPrExpiryDecision(
            action="skip_within_ttl",
            reason=skip_reason,
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            commit_age_days=commit_age_days,
        )

    assert commit_age_days is not None
    if qualifies_severe_drift and (not qualifies_standard or severe_drift_grace_hours <= grace_hours):
        expiry_path = "severe_drift"
        effective_ttl_days = severe_drift_ttl_days
        effective_grace_hours = severe_drift_grace_hours
    else:
        expiry_path = "standard"
        effective_ttl_days = ttl_days
        effective_grace_hours = grace_hours

    trigger_bits: list[str] = []
    if has_conflict:
        trigger_bits.append("git merge-tree conflict")
    if expiry_path == "severe_drift":
        trigger_bits.append(
            f"{commits_behind} commits behind '{base_branch}' (>= {severe_drift_commits} severe-drift threshold)"
        )
        trigger_bits.append(
            f"head commit {commit_age_days:.1f}d old (>= {effective_ttl_days:g}d severe-drift TTL)"
        )
    else:
        if has_drift:
            trigger_bits.append(f"{commits_behind} commits behind '{base_branch}' (>= {min_commits_behind})")
        trigger_bits.append(f"head commit {commit_age_days:.1f}d old (>= {effective_ttl_days:g}d TTL)")
    trigger_summary = ", ".join(trigger_bits)

    if warning_comment is None or not warning_comment.exists:
        return AutomatedPrExpiryDecision(
            action="warn",
            reason=f"post expiry warning ({trigger_summary}; grace={effective_grace_hours:g}h)",
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            commit_age_days=commit_age_days,
            effective_grace_hours=effective_grace_hours,
            expiry_path=expiry_path,
        )
    if warning_comment.age_hours is None or warning_comment.age_hours < effective_grace_hours:
        warn_age = f"{warning_comment.age_hours:.1f}h" if warning_comment.age_hours is not None else "unknown"
        return AutomatedPrExpiryDecision(
            action="wait_grace",
            reason=f"waiting for grace period ({warn_age} < {effective_grace_hours:g}h; {trigger_summary})",
            pr=pr,
            branch=branch,
            sha=current_sha,
            tree_eval=tree_eval,
            commits_behind=commits_behind,
            commit_age_days=commit_age_days,
            warning_comment_age_hours=warning_comment.age_hours,
            effective_grace_hours=effective_grace_hours,
            expiry_path=expiry_path,
        )
    return AutomatedPrExpiryDecision(
        action="close",
        reason=(
            f"grace period elapsed ({warning_comment.age_hours:.1f}h >= {effective_grace_hours:g}h; "
            f"{trigger_summary})"
        ),
        pr=pr,
        branch=branch,
        sha=current_sha,
        tree_eval=tree_eval,
        commits_behind=commits_behind,
        commit_age_days=commit_age_days,
        warning_comment_age_hours=warning_comment.age_hours,
        effective_grace_hours=effective_grace_hours,
        expiry_path=expiry_path,
    )


def _find_pr_comment_by_marker(
    repo: str,
    pr_number: int,
    marker: str,
    *,
    now: float | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> AutomatedPrExpiryWarningInfo:
    """Paginated fail-closed lookup for a PR comment containing ``marker``."""
    url_template = (
        f"{api_url.rstrip('/')}/repos/{repo}/issues/{pr_number}/comments"
        f"?per_page={{per_page}}&page={{page}}"
    )
    comments = _github_api_get_paginated(
        url_template,
        token=token,
        max_pages=MAX_OPEN_PR_PAGES,
        per_page=100,
        context=f"checking existing comments on '{repo}' PR #{pr_number}",
    )
    current_ts = time.time() if now is None else now
    for comment in comments:
        if not isinstance(comment, dict):
            continue
        body = comment.get("body")
        if not isinstance(body, str) or marker not in body:
            continue
        created_at = comment.get("created_at") if isinstance(comment.get("created_at"), str) else None
        if created_at is None and isinstance(comment.get("updated_at"), str):
            created_at = comment.get("updated_at")
        created_ts = _parse_iso8601_timestamp(created_at)
        age_hours = max(0.0, (current_ts - created_ts) / 3600.0) if created_ts is not None else None
        return AutomatedPrExpiryWarningInfo(
            exists=True,
            created_at=created_at,
            age_hours=age_hours,
            body=body,
        )
    return AutomatedPrExpiryWarningInfo(exists=False)


def find_automated_pr_expiry_warning_comment(
    repo: str,
    pr_number: int,
    branch: str,
    sha: str,
    *,
    now: float | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> AutomatedPrExpiryWarningInfo:
    """Return metadata for an existing automated-PR expiry warning keyed to ``branch`` and ``sha``."""
    marker = f"<!-- {AUTOMATED_PR_EXPIRY_WARNING_MARKER_PREFIX}:{branch}:{sha} -->"
    return _find_pr_comment_by_marker(
        repo,
        pr_number,
        marker,
        now=now,
        token=token,
        api_url=api_url,
    )


def build_automated_pr_expiry_warning_comment(
    *,
    pr_number: int,
    branch: str,
    sha: str,
    base_branch: str = DEFAULT_BASE_BRANCH,
    commits_behind: int | None = None,
    commit_age_days: float | None = None,
    tree_eval: TreeMergeEvaluation | None = None,
    grace_hours: float = DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS,
    expiry_path: str | None = None,
) -> str:
    marker = f"<!-- {AUTOMATED_PR_EXPIRY_WARNING_MARKER_PREFIX}:{branch}:{sha} -->"
    details: list[str] = []
    if tree_eval is not None and tree_eval.is_conflict:
        details.append(f"conflicts with `origin/{base_branch}` (`git merge-tree`)")
    if commits_behind is not None:
        details.append(f"{commits_behind} commit(s) behind `origin/{base_branch}`")
    if commit_age_days is not None:
        details.append(f"head commit is {commit_age_days:.1f} days old")
    trigger_line = f"- **Staleness trigger:** {'; '.join(details)}\n" if details else ""
    path_line = f"- **Expiry path:** `{expiry_path}`\n" if expiry_path else ""
    return (
        f"{marker}\n"
        f"### Stale automated PR scheduled for expiry in {grace_hours:g} hours\n\n"
        f"Pull request #{pr_number} (`{branch}`) has no recent head commits and is stale against `{base_branch}`.\n\n"
        f"- **Branch:** `{branch}`\n"
        f"- **Head SHA:** `{sha}`\n"
        f"{path_line}"
        f"{trigger_line}"
        f"- **Grace window:** `{grace_hours:g}` hours before automated archival, closure, and branch deletion.\n\n"
        f"To keep this pull request open, add the `{KEEP_OPEN_LABEL}` or `{KEEP_DRAFT_LABEL}` label, "
        "or push a new commit to the branch before the grace window expires.\n"
    )


def post_automated_pr_expiry_warning_comment(
    repo: str,
    pr_number: int,
    branch: str,
    sha: str,
    *,
    base_branch: str = DEFAULT_BASE_BRANCH,
    commits_behind: int | None = None,
    commit_age_days: float | None = None,
    tree_eval: TreeMergeEvaluation | None = None,
    grace_hours: float = DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS,
    expiry_path: str | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> bool:
    """Post an idempotent expiry warning comment keyed to ``branch`` and ``sha``. Returns True if posted."""
    existing = find_automated_pr_expiry_warning_comment(
        repo,
        pr_number,
        branch,
        sha,
        token=token,
        api_url=api_url,
    )
    if existing.exists:
        return False
    body = build_automated_pr_expiry_warning_comment(
        pr_number=pr_number,
        branch=branch,
        sha=sha,
        base_branch=base_branch,
        commits_behind=commits_behind,
        commit_age_days=commit_age_days,
        tree_eval=tree_eval,
        grace_hours=grace_hours,
        expiry_path=expiry_path,
    )
    post_url = f"{api_url.rstrip('/')}/repos/{repo}/issues/{pr_number}/comments"
    _github_api_request(
        "POST",
        post_url,
        token=token,
        payload={"body": body},
        context=f"posting automated PR expiry warning comment on '{repo}' PR #{pr_number}",
    )
    return True


def build_automated_pr_expiry_closed_comment(
    *,
    pr_number: int,
    branch: str,
    sha: str,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    archive_ref: str | None = None,
    commits_behind: int | None = None,
    commit_age_days: float | None = None,
    tree_eval: TreeMergeEvaluation | None = None,
) -> str:
    marker = f"<!-- {AUTOMATED_PR_EXPIRY_CLOSED_MARKER_PREFIX}:{branch}:{sha} -->"
    details: list[str] = []
    if tree_eval is not None and tree_eval.is_conflict:
        details.append(f"conflicts with `{remote}/{base_branch}`")
    if commits_behind is not None:
        details.append(f"{commits_behind} commit(s) behind `{remote}/{base_branch}`")
    if commit_age_days is not None:
        details.append(f"head commit was {commit_age_days:.1f} days old")
    trigger_line = f"- **Expiry trigger:** {'; '.join(details)}\n" if details else ""
    archive_line = f"- **Archive ref:** `{archive_ref}`\n" if archive_ref else ""
    return (
        f"{marker}\n"
        f"### Stale automated PR #{pr_number} closed for branch hygiene\n\n"
        f"The expiry grace period elapsed with no new commits or `{KEEP_OPEN_LABEL}`/`{KEEP_DRAFT_LABEL}` opt-out label.\n\n"
        f"- **Branch:** `{branch}`\n"
        f"- **Commit SHA:** `{sha}`\n"
        f"{archive_line}"
        f"{trigger_line}"
        "- **Action taken:** Archived the head commit, closed this pull request, and pruned the remote head branch.\n\n"
        "To restore the branch from its 40-character commit SHA:\n\n"
        "```sh\n"
        f"git push {remote} {sha}:refs/heads/{branch}\n"
        "```\n"
    )


def post_automated_pr_expiry_closed_comment(
    repo: str,
    pr_number: int,
    branch: str,
    sha: str,
    *,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    archive_ref: str | None = None,
    commits_behind: int | None = None,
    commit_age_days: float | None = None,
    tree_eval: TreeMergeEvaluation | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> bool:
    """Post an idempotent closure recovery comment keyed to ``branch`` and ``sha``. Returns True if posted."""
    marker = f"<!-- {AUTOMATED_PR_EXPIRY_CLOSED_MARKER_PREFIX}:{branch}:{sha} -->"
    existing = _find_pr_comment_by_marker(
        repo,
        pr_number,
        marker,
        token=token,
        api_url=api_url,
    )
    if existing.exists:
        return False
    body = build_automated_pr_expiry_closed_comment(
        pr_number=pr_number,
        branch=branch,
        sha=sha,
        remote=remote,
        base_branch=base_branch,
        archive_ref=archive_ref,
        commits_behind=commits_behind,
        commit_age_days=commit_age_days,
        tree_eval=tree_eval,
    )
    post_url = f"{api_url.rstrip('/')}/repos/{repo}/issues/{pr_number}/comments"
    _github_api_request(
        "POST",
        post_url,
        token=token,
        payload={"body": body},
        context=f"posting automated PR expiry closure comment on '{repo}' PR #{pr_number}",
    )
    return True


def close_pull_request_via_rest(
    repo: str,
    pr_number: int,
    *,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> None:
    """Close pull request ``pr_number`` via GitHub REST API."""
    url = f"{api_url.rstrip('/')}/repos/{repo}/pulls/{pr_number}"
    _github_api_request(
        "PATCH",
        url,
        token=token,
        payload={"state": "closed"},
        context=f"closing expired automated PR #{pr_number} on '{repo}'",
    )


def collect_automated_pr_expiry_decisions(
    *,
    open_prs: Sequence[PullRequestInfo],
    repo: str | None = None,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    automated_prefixes: Sequence[str] = DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES,
    extra_protected: frozenset[str] = frozenset(),
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    ttl_days: float = DEFAULT_AUTOMATED_PR_EXPIRY_TTL_DAYS,
    grace_hours: float = DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS,
    severe_drift_commits: int = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS,
    severe_drift_ttl_days: float = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS,
    severe_drift_grace_hours: float = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS,
    check_comments: bool = True,
    token: str | None = None,
    now: float | None = None,
    api_url: str = GITHUB_API_URL,
    cwd: Path | None = None,
) -> list[AutomatedPrExpiryDecision]:
    """Evaluate open non-draft automated PRs for two-step expiry, failing closed on git/API errors."""
    normalized_prefixes = validate_automated_pr_prefixes(automated_prefixes)
    base_ref = f"{remote}/{base_branch}"
    current_ts = time.time() if now is None else now
    decisions: list[AutomatedPrExpiryDecision] = []

    for pr in sorted(open_prs, key=lambda item: item.number):
        branch = pr.head_ref.strip()
        if (
            pr.state.lower() != "open"
            or pr.is_draft
            or pr.in_merge_queue
            or is_protected_branch(branch, base_branch, extra_protected)
            or not _is_same_repository(pr.head_repo_full_name, pr.base_repo_full_name)
            or pr.base_ref != base_branch
            or not any(branch.startswith(prefix) for prefix in normalized_prefixes)
            or has_keep_open_or_draft_label(pr.labels)
        ):
            decisions.append(
                classify_automated_pr_expiry(
                    pr=pr,
                    current_sha="",
                    automated_prefixes=normalized_prefixes,
                    base_branch=base_branch,
                    extra_protected=extra_protected,
                    min_commits_behind=min_commits_behind,
                    ttl_days=ttl_days,
                    grace_hours=grace_hours,
                )
            )
            continue

        branch_ref = f"{remote}/{branch}"
        ref_proc = run_git(["rev-parse", "--verify", branch_ref], cwd=cwd)
        if ref_proc.returncode != 0:
            decisions.append(
                AutomatedPrExpiryDecision(
                    action="skip_missing_remote_ref",
                    reason=f"remote ref '{branch_ref}' not found locally",
                    pr=pr,
                    branch=branch,
                    sha="",
                )
            )
            continue
        current_sha = ref_proc.stdout.strip()
        if not current_sha or not pr.head_sha or current_sha != pr.head_sha:
            decisions.append(
                classify_automated_pr_expiry(
                    pr=pr,
                    current_sha=current_sha,
                    automated_prefixes=normalized_prefixes,
                    base_branch=base_branch,
                    extra_protected=extra_protected,
                    min_commits_behind=min_commits_behind,
                    ttl_days=ttl_days,
                    grace_hours=grace_hours,
                )
            )
            continue

        tree_eval = evaluate_tree_equivalence(base_ref, branch_ref, cwd=cwd)
        if tree_eval.status == "error":
            raise PruneError(
                f"git merge-tree failed for automated PR #{pr.number} ({branch_ref}); "
                f"failing closed for run: {tree_eval.detail}"
            )
        commits_behind = count_commits_behind(base_ref, branch_ref, cwd=cwd)
        # Use head-commit age rather than pr.updated_at (pr-audit refreshes updated_at every 15m).
        commit_age_days = get_ref_age_days(branch_ref, now=current_ts, cwd=cwd)

        has_conflict = tree_eval.is_conflict
        has_drift = commits_behind >= min_commits_behind
        has_severe_drift = commits_behind >= severe_drift_commits
        qualifies_standard = (has_conflict or has_drift) and commit_age_days >= ttl_days
        qualifies_severe_drift = has_severe_drift and commit_age_days >= severe_drift_ttl_days
        warning_comment: AutomatedPrExpiryWarningInfo | None = None
        if (qualifies_standard or qualifies_severe_drift) and check_comments:
            if not repo:
                raise PruneError(
                    "automated PR expiry requires --repo owner/repo to inspect expiry warning comments."
                )
            warning_comment = find_automated_pr_expiry_warning_comment(
                repo,
                pr.number,
                branch,
                current_sha,
                now=current_ts,
                token=token,
                api_url=api_url,
            )

        decisions.append(
            classify_automated_pr_expiry(
                pr=pr,
                current_sha=current_sha,
                automated_prefixes=normalized_prefixes,
                base_branch=base_branch,
                extra_protected=extra_protected,
                tree_eval=tree_eval,
                commits_behind=commits_behind,
                min_commits_behind=min_commits_behind,
                commit_age_days=commit_age_days,
                ttl_days=ttl_days,
                warning_comment=warning_comment,
                grace_hours=grace_hours,
                severe_drift_commits=severe_drift_commits,
                severe_drift_ttl_days=severe_drift_ttl_days,
                severe_drift_grace_hours=severe_drift_grace_hours,
            )
        )

    return decisions


def run_automated_pr_expiry(
    *,
    repo: str | None,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    automated_prefixes: Sequence[str] = DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES,
    extra_protected: frozenset[str] = frozenset(),
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    ttl_days: float = DEFAULT_AUTOMATED_PR_EXPIRY_TTL_DAYS,
    grace_hours: float = DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS,
    severe_drift_commits: int = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS,
    severe_drift_ttl_days: float = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS,
    severe_drift_grace_hours: float = DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS,
    max_closures: int = DEFAULT_AUTOMATED_PR_EXPIRY_MAX_CLOSURES,
    archive_ref_prefix: str = "",
    open_prs_file: Path | None = None,
    report_json: Path | None = None,
    token: str | None = None,
    dry_run: bool = False,
    now: float | None = None,
    api_url: str = GITHUB_API_URL,
    cwd: Path | None = None,
) -> int:
    """Run opt-in, fail-closed, two-step expiry for stale conflicting/drifted non-draft automated PRs."""
    normalized_prefixes = validate_automated_pr_prefixes(automated_prefixes)
    if (
        max_closures < 0
        or min_commits_behind < 0
        or not math.isfinite(ttl_days)
        or ttl_days < 0
        or not math.isfinite(grace_hours)
        or grace_hours < 0
        or severe_drift_commits < 0
        or not math.isfinite(severe_drift_ttl_days)
        or severe_drift_ttl_days < 0
        or not math.isfinite(severe_drift_grace_hours)
        or severe_drift_grace_hours < 0
    ):
        raise PruneError(
            "automated PR expiry cap, drift thresholds, finite TTLs, and finite grace hours must be non-negative"
        )
    cleaned_archive_prefix = archive_ref_prefix.strip()
    if cleaned_archive_prefix:
        normalize_archive_ref("probe", cleaned_archive_prefix)

    resolved_repo = repo or infer_github_repo(remote, cwd=cwd)
    if open_prs_file is not None:
        open_prs = load_open_prs_from_file(open_prs_file)
    else:
        if not resolved_repo:
            raise PruneError(
                f"cannot determine GitHub owner/repo from remote '{remote}'; "
                "pass --repo owner/repo or --open-prs-file PATH for automated PR expiry."
            )
        open_prs = fetch_open_prs_via_rest(resolved_repo, token=token, api_url=api_url)

    if not dry_run and not resolved_repo:
        raise PruneError(
            f"cannot determine GitHub owner/repo from remote '{remote}'; "
            "live automated PR expiry requires --repo owner/repo."
        )

    check_comments = not (open_prs_file is not None and dry_run and not token and api_url == GITHUB_API_URL)
    decisions = collect_automated_pr_expiry_decisions(
        open_prs=open_prs,
        repo=resolved_repo,
        remote=remote,
        base_branch=base_branch,
        automated_prefixes=normalized_prefixes,
        extra_protected=extra_protected,
        min_commits_behind=min_commits_behind,
        ttl_days=ttl_days,
        grace_hours=grace_hours,
        severe_drift_commits=severe_drift_commits,
        severe_drift_ttl_days=severe_drift_ttl_days,
        severe_drift_grace_hours=severe_drift_grace_hours,
        check_comments=check_comments,
        token=token,
        now=now,
        api_url=api_url,
        cwd=cwd,
    )

    warn_candidates = sorted(
        (d for d in decisions if d.action == "warn"),
        key=lambda d: (-(d.commit_age_days or 0.0), d.pr.number),
    )
    wait_grace_candidates = sorted(
        (d for d in decisions if d.action == "wait_grace"),
        key=lambda d: (-(d.commit_age_days or 0.0), d.pr.number),
    )
    close_candidates = sorted(
        (d for d in decisions if d.action == "close"),
        key=lambda d: (-(d.commit_age_days or 0.0), d.pr.number),
    )
    to_warn = warn_candidates[:max_closures]
    deferred_warnings = len(warn_candidates) - len(to_warn)
    to_close = close_candidates[:max_closures]
    deferred_closures = len(close_candidates) - len(to_close)

    skipped_counts: dict[str, int] = {}
    for decision in decisions:
        if decision.action not in ("warn", "wait_grace", "close"):
            skipped_counts[decision.action] = skipped_counts.get(decision.action, 0) + 1

    warned_prs: list[dict[str, Any]] = []
    closed_prs: list[dict[str, Any]] = []
    deleted_branches = 0
    sha_mismatch_skipped_live = 0

    if dry_run:
        print(
            f"[prune_merged_branches] Dry-run automated PR expiry: "
            f"{len(warn_candidates)} to warn ({len(to_warn)} within cap, {deferred_warnings} deferred), "
            f"{len(wait_grace_candidates)} waiting grace, "
            f"{len(close_candidates)} eligible to close ({len(to_close)} within cap, {deferred_closures} deferred)."
        )
        for item in to_warn:
            print(
                f"  [dry-run warn] PR #{item.pr.number} {remote}/{item.branch} "
                f"(sha={item.sha}, behind={item.commits_behind}, "
                f"commit_age_days={item.commit_age_days:.1f}, reason={item.reason})"
            )
        for item in wait_grace_candidates:
            print(
                f"  [dry-run wait_grace] PR #{item.pr.number} {remote}/{item.branch} "
                f"(sha={item.sha}, warning_age_hours={item.warning_comment_age_hours})"
            )
        for item in to_close:
            print(
                f"  [dry-run close] PR #{item.pr.number} {remote}/{item.branch} "
                f"(sha={item.sha}, behind={item.commits_behind}, "
                f"commit_age_days={item.commit_age_days:.1f}, reason={item.reason})"
            )
    else:
        assert resolved_repo is not None
        for item in to_warn:
            effective_grace_hours = (
                item.effective_grace_hours if item.effective_grace_hours is not None else grace_hours
            )
            posted = post_automated_pr_expiry_warning_comment(
                resolved_repo,
                item.pr.number,
                item.branch,
                item.sha,
                base_branch=base_branch,
                commits_behind=item.commits_behind,
                commit_age_days=item.commit_age_days,
                tree_eval=item.tree_eval,
                grace_hours=effective_grace_hours,
                expiry_path=item.expiry_path,
                token=token,
                api_url=api_url,
            )
            if posted:
                warned_prs.append(
                    {
                        "pr_number": item.pr.number,
                        "branch": item.branch,
                        "sha": item.sha,
                        "expiry_path": item.expiry_path,
                        "effective_grace_hours": effective_grace_hours,
                    }
                )
                print(
                    f"[prune_merged_branches] Warned stale automated PR #{item.pr.number} "
                    f"{remote}/{item.branch} (sha={item.sha}, path={item.expiry_path}, "
                    f"grace={effective_grace_hours:g}h)."
                )

        for item in to_close:
            live_sha = fetch_ref_sha_via_rest(
                resolved_repo,
                item.branch,
                token=token,
                api_url=api_url,
            )
            if not live_sha or live_sha != item.sha:
                sha_mismatch_skipped_live += 1
                skipped_counts["skip_live_sha_mismatch"] = skipped_counts.get("skip_live_sha_mismatch", 0) + 1
                print(
                    f"[prune_merged_branches] Skipping PR #{item.pr.number} ({item.branch}): "
                    f"live remote SHA ({live_sha or 'missing'}) != evaluated SHA ({item.sha})."
                )
                continue

            archive_ref: str | None = None
            if cleaned_archive_prefix:
                archive_ref = create_archive_ref(
                    remote,
                    item.branch,
                    item.sha,
                    cleaned_archive_prefix,
                    token=token,
                    cwd=cwd,
                )

            post_automated_pr_expiry_closed_comment(
                resolved_repo,
                item.pr.number,
                item.branch,
                item.sha,
                remote=remote,
                base_branch=base_branch,
                archive_ref=archive_ref,
                commits_behind=item.commits_behind,
                commit_age_days=item.commit_age_days,
                tree_eval=item.tree_eval,
                token=token,
                api_url=api_url,
            )
            close_pull_request_via_rest(
                resolved_repo,
                item.pr.number,
                token=token,
                api_url=api_url,
            )
            deleted = delete_ref_via_rest(
                resolved_repo,
                item.branch,
                token=token,
                api_url=api_url,
            )
            if deleted:
                deleted_branches += 1
            closed_prs.append(
                {
                    "pr_number": item.pr.number,
                    "branch": item.branch,
                    "sha": item.sha,
                    "expiry_path": item.expiry_path,
                    "effective_grace_hours": item.effective_grace_hours,
                    "archive_ref": archive_ref,
                    "branch_deleted": deleted,
                    "recovery_command": f"git push {remote} {item.sha}:refs/heads/{item.branch}",
                }
            )
            print(
                f"Deleted {remote}/{item.branch} (sha={item.sha}; "
                f"recover with: git push {remote} {item.sha}:refs/heads/{item.branch})"
            )

        print(
            f"[prune_merged_branches] Automated PR expiry complete: "
            f"warned={len(warned_prs)}, waiting_grace={len(wait_grace_candidates)}, "
            f"closed={len(closed_prs)}/{len(close_candidates)}, "
            f"deleted_branches={deleted_branches}, deferred_closures={deferred_closures}."
        )

    if report_json is not None:
        report_json.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "mode": "automated_pr_expiry",
            "dry_run": dry_run,
            "remote": remote,
            "base_branch": base_branch,
            "prefixes": list(normalized_prefixes),
            "ttl_days": ttl_days,
            "grace_hours": grace_hours,
            "severe_drift_commits": severe_drift_commits,
            "severe_drift_ttl_days": severe_drift_ttl_days,
            "severe_drift_grace_hours": severe_drift_grace_hours,
            "min_commits_behind": min_commits_behind,
            "max_closures": max_closures,
            "archive_ref_prefix": cleaned_archive_prefix or None,
            "warn_eligible": len(warn_candidates),
            "wait_grace_count": len(wait_grace_candidates),
            "close_eligible": len(close_candidates),
            "deferred_warnings": deferred_warnings,
            "deferred_closures": deferred_closures,
            "warned": len(warned_prs),
            "closed": len(closed_prs),
            "deleted_branches": deleted_branches,
            "sha_mismatch_skipped_live": sha_mismatch_skipped_live,
            "warn_candidates": [
                {
                    "pr_number": d.pr.number,
                    "branch": d.branch,
                    "sha": d.sha,
                    "commits_behind": d.commits_behind,
                    "commit_age_days": round(d.commit_age_days, 2) if d.commit_age_days is not None else None,
                    "expiry_path": d.expiry_path,
                    "effective_grace_hours": d.effective_grace_hours,
                    "merge_status": d.tree_eval.status if d.tree_eval is not None else None,
                    "reason": d.reason,
                }
                for d in to_warn
            ],
            "close_candidates": [
                {
                    "pr_number": d.pr.number,
                    "branch": d.branch,
                    "sha": d.sha,
                    "commits_behind": d.commits_behind,
                    "commit_age_days": round(d.commit_age_days, 2) if d.commit_age_days is not None else None,
                    "expiry_path": d.expiry_path,
                    "effective_grace_hours": d.effective_grace_hours,
                    "warning_comment_age_hours": (
                        round(d.warning_comment_age_hours, 2)
                        if d.warning_comment_age_hours is not None
                        else None
                    ),
                    "merge_status": d.tree_eval.status if d.tree_eval is not None else None,
                    "reason": d.reason,
                }
                for d in to_close
            ],
            "warned_prs": warned_prs,
            "closed_prs": closed_prs,
            "skipped_counts": skipped_counts,
        }
        report_json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    return 0


def _github_headers(token: str | None = None) -> dict[str, str]:
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "Linkpoint-Android-prune-merged-branches",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return headers


def _github_api_request(
    method: str,
    url: str,
    *,
    token: str | None = None,
    payload: Any | None = None,
    allow_404: bool = False,
    context: str = "GitHub API request",
) -> tuple[int, Any]:
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = _github_headers(token)
    if data is not None:
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            status = getattr(response, "status", 200)
            body = response.read().decode("utf-8")
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace").strip()
        if allow_404 and exc.code == 404:
            return 404, detail
        raise PruneError(
            f"GitHub API HTTP {exc.code} during {context}: {detail}",
            http_status=exc.code,
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise PruneError(f"GitHub API network error during {context}: {exc}") from exc

    if not body.strip():
        return status, None
    try:
        return status, json.loads(body)
    except json.JSONDecodeError as exc:
        raise PruneError(f"invalid JSON from GitHub API during {context}: {exc}") from exc


def fetch_open_prs_for_branch(
    repo: str,
    branch: str,
    *,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
    per_page: int = 100,
) -> list[PullRequestInfo]:
    """Bounded single-request lookup of open PRs for a same-repository head branch."""
    owner = repo.split("/", 1)[0]
    query = urllib.parse.urlencode(
        {
            "state": "open",
            "head": f"{owner}:{branch}",
            "per_page": str(per_page),
        }
    )
    url = f"{api_url.rstrip('/')}/repos/{repo}/pulls?{query}"
    _, payload = _github_api_request(
        "GET",
        url,
        token=token,
        context=f"querying open PRs for '{repo}' branch '{branch}'",
    )
    if not isinstance(payload, list):
        raise PruneError("unexpected GitHub pulls API response (expected JSON list).")
    prs: list[PullRequestInfo] = []
    for item in payload:
        parsed = _parse_pr_info(item)
        if parsed is not None and parsed.head_ref == branch:
            prs.append(parsed)
    return prs


def fetch_closed_prs_for_branch(
    repo: str,
    branch: str,
    *,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
    per_page: int = 20,
) -> list[PullRequestInfo]:
    """Bounded single-request lookup of closed/merged PRs for a same-repository head branch."""
    owner = repo.split("/", 1)[0]
    query = urllib.parse.urlencode(
        {
            "state": "closed",
            "head": f"{owner}:{branch}",
            "sort": "updated",
            "direction": "desc",
            "per_page": str(per_page),
        }
    )
    url = f"{api_url.rstrip('/')}/repos/{repo}/pulls?{query}"
    _, payload = _github_api_request(
        "GET",
        url,
        token=token,
        context=f"querying closed PRs for '{repo}' branch '{branch}'",
    )
    if not isinstance(payload, list):
        raise PruneError("unexpected GitHub pulls API response (expected JSON list).")
    prs: list[PullRequestInfo] = []
    for item in payload:
        parsed = _parse_pr_info(item)
        if parsed is not None and parsed.head_ref == branch:
            prs.append(parsed)
    return _sort_prs_most_recent(prs)


def fetch_ref_sha_via_rest(
    repo: str,
    branch: str,
    *,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> str | None:
    """Return the current 40-char commit SHA for `heads/<branch>` on GitHub, or None if missing."""
    encoded_branch = urllib.parse.quote(branch, safe="/")
    url = f"{api_url.rstrip('/')}/repos/{repo}/git/ref/heads/{encoded_branch}"
    status, payload = _github_api_request(
        "GET",
        url,
        token=token,
        allow_404=True,
        context=f"fetching ref 'heads/{branch}' on '{repo}'",
    )
    if status == 404:
        return None
    if not isinstance(payload, dict):
        raise PruneError(f"unexpected GitHub git/ref response for '{repo}' branch '{branch}'.")
    obj = payload.get("object")
    if not isinstance(obj, dict) or not isinstance(obj.get("sha"), str) or not obj["sha"].strip():
        raise PruneError(f"missing object.sha in GitHub git/ref response for '{repo}' branch '{branch}'.")
    return obj["sha"].strip()


def delete_ref_via_rest(
    repo: str,
    branch: str,
    *,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> bool:
    """Idempotently delete `heads/<branch>` via GitHub REST API.

    Returns True if deleted, False if the ref was already absent (404 / 422 Reference does not exist).
    """
    encoded_branch = urllib.parse.quote(branch, safe="/")
    url = f"{api_url.rstrip('/')}/repos/{repo}/git/refs/heads/{encoded_branch}"
    request = urllib.request.Request(url, headers=_github_headers(token), method="DELETE")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            response.read()
        return True
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace").strip()
        if exc.code == 404 or (exc.code == 422 and "reference does not exist" in detail.lower()):
            return False
        raise PruneError(
            f"GitHub API HTTP {exc.code} deleting ref 'heads/{branch}' on '{repo}': {detail}"
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise PruneError(
            f"GitHub API network error deleting ref 'heads/{branch}' on '{repo}': {exc}"
        ) from exc


def follow_up_branch_name(pr_number: int) -> str:
    """Return the deterministic follow-up branch name for post-merge recovery of ``pr_number``."""
    return f"{FOLLOW_UP_BRANCH_PREFIX}{pr_number}"


def build_recovery_pr_body(
    *,
    pr_number: int,
    source_branch: str,
    pushed_sha: str,
    base_branch: str = DEFAULT_BASE_BRANCH,
    actor: str | None = None,
) -> str:
    marker = f"<!-- {POST_MERGE_RECOVERY_MARKER_PREFIX}:{pr_number}:{source_branch} -->"
    actor_line = f"- **Pushed by:** `@{actor}`\n" if actor else ""
    return (
        f"{marker}\n"
        f"## Post-merge commit recovery for PR #{pr_number}\n\n"
        f"This draft pull request was opened automatically because commit `{pushed_sha}` was pushed to "
        f"`{source_branch}` after PR #{pr_number} was already merged, and its unlanded diff applies cleanly "
        f"onto `{base_branch}`.\n\n"
        f"- **Original merged PR:** #{pr_number}\n"
        f"- **Source branch:** `{source_branch}`\n"
        f"- **Recovered commit SHA:** `{pushed_sha}`\n"
        f"{actor_line}"
        f"- **Target base:** `{base_branch}`\n\n"
        "Please review the recovered diff and mark this pull request ready for review when appropriate, "
        "or close it if the post-merge commit is no longer needed.\n"
    )


def create_draft_pull_request(
    repo: str,
    *,
    head: str,
    base: str,
    title: str,
    body: str,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> tuple[int, str]:
    """Create a draft pull request via GitHub REST API. Returns ``(pr_number, html_url)``."""
    url = f"{api_url.rstrip('/')}/repos/{repo}/pulls"
    _, payload = _github_api_request(
        "POST",
        url,
        token=token,
        payload={
            "title": title,
            "head": head,
            "base": base,
            "body": body,
            "draft": True,
        },
        context=f"creating draft recovery PR from '{head}' to '{base}' on '{repo}'",
    )
    if not isinstance(payload, dict) or not isinstance(payload.get("number"), int):
        raise PruneError(f"unexpected GitHub create-PR response for '{repo}' head '{head}'.")
    pr_num = payload["number"]
    html_url = payload.get("html_url")
    if not isinstance(html_url, str) or not html_url.strip():
        html_url = f"https://github.com/{repo}/pull/{pr_num}"
    return pr_num, html_url


def fetch_refs_for_tree_check(
    remote: str,
    base_branch: str,
    pushed_sha: str,
    *,
    token: str | None = None,
    cwd: Path | None = None,
) -> bool:
    """Fetch ``base_branch`` and ``pushed_sha`` (unshallowing if needed) so ``git merge-tree`` has a merge-base."""
    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    shallow_proc = run_git(["rev-parse", "--is-shallow-repository"], cwd=cwd)
    if shallow_proc.returncode == 0 and shallow_proc.stdout.strip().lower() == "true":
        unshallow = run_git(["fetch", "--no-tags", "--unshallow", remote], cwd=cwd, env=auth_env)
        if unshallow.returncode != 0:
            return False
    fetch_proc = run_git(
        ["fetch", "--no-tags", remote, base_branch, pushed_sha],
        cwd=cwd,
        env=auth_env,
    )
    return fetch_proc.returncode == 0


def create_recovery_commit(
    *,
    base_ref: str,
    merged_tree_oid: str,
    pr_number: int,
    source_branch: str,
    pushed_sha: str,
    cwd: Path | None = None,
) -> str:
    """Create a clean squashed recovery commit on top of ``base_ref`` with ``merged_tree_oid``."""
    base_sha = resolve_ref_sha(base_ref, cwd=cwd)
    commit_msg = (
        f"Recover post-merge commits from PR #{pr_number}\n\n"
        f"Source branch: {source_branch}\n"
        f"Recovered commit: {pushed_sha}\n"
        f"Original merged PR: #{pr_number}\n"
    )
    env = dict(os.environ)
    env.setdefault("GIT_AUTHOR_NAME", "github-actions[bot]")
    env.setdefault("GIT_AUTHOR_EMAIL", "41898282+github-actions[bot]@users.noreply.github.com")
    env.setdefault("GIT_COMMITTER_NAME", env["GIT_AUTHOR_NAME"])
    env.setdefault("GIT_COMMITTER_EMAIL", env["GIT_AUTHOR_EMAIL"])
    proc = run_git(
        ["commit-tree", merged_tree_oid, "-p", base_sha, "-m", commit_msg],
        cwd=cwd,
        env=env,
    )
    if proc.returncode != 0:
        raise PruneError(f"git commit-tree failed for PR #{pr_number}: {proc.stderr.strip()}")
    commit_sha = proc.stdout.strip()
    if not _HEX_OID_RE.match(commit_sha):
        raise PruneError(f"unexpected commit-tree OID for PR #{pr_number}: {commit_sha!r}")
    return commit_sha


def push_recovery_branch(
    remote: str,
    commit_sha: str,
    target_branch: str,
    *,
    token: str | None = None,
    cwd: Path | None = None,
) -> None:
    """Non-force push ``commit_sha`` to ``refs/heads/<target_branch>`` on ``remote``."""
    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    proc = run_git(
        ["push", remote, f"{commit_sha}:refs/heads/{target_branch}"],
        cwd=cwd,
        env=auth_env,
    )
    if proc.returncode != 0:
        detail = proc.stderr.strip() or proc.stdout.strip()
        raise PruneError(f"failed to push recovery branch '{target_branch}' to '{remote}': {detail}")


def _has_dedicated_pr_create_token(token: str | None, pr_create_token: str | None) -> bool:
    dedicated = (pr_create_token or "").strip()
    return bool(dedicated and dedicated != (token or "").strip())


def _parse_iso8601_timestamp(raw: str | None) -> float | None:
    if not isinstance(raw, str) or not raw.strip():
        return None
    text = raw.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        dt = datetime.fromisoformat(text)
    except ValueError:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.timestamp()


def normalize_archive_ref(branch: str, archive_prefix: str) -> str:
    """Build a lightweight Git ref/tag path under ``archive_prefix`` for ``branch``."""
    cleaned = archive_prefix.strip().rstrip("/")
    if not cleaned:
        raise PruneError("archive ref prefix must not be empty.")
    if any(bad in cleaned for bad in ("..", " ", "\t", "\n", "~", "^", ":", "?", "*", "[", "\\")):
        raise PruneError(f"invalid --archive-ref-prefix value: {archive_prefix!r}")
    if cleaned.startswith("refs/"):
        return f"{cleaned}/{branch}"
    return f"refs/tags/{cleaned}/{branch}"


def resolve_archive_prefix_for_reason(reason: str, archive_prefix: str = "") -> str:
    """Resolve an archive ref prefix under ``refs/archives/<category>/`` for an expiry reason."""
    category = ARCHIVE_CATEGORY_BY_REASON.get(reason, "orphaned")
    cleaned = archive_prefix.strip().rstrip("/")
    if not cleaned:
        return f"refs/archives/{category}"
    if cleaned in ("archive", "refs/tags/archive", "refs/archives"):
        return f"{cleaned}/{category}"
    if cleaned.endswith("/post-merge") and category != "post-merge":
        return f"{cleaned[: -len('/post-merge')]}/{category}"
    return cleaned


def create_archive_ref(
    remote: str,
    branch: str,
    sha: str,
    archive_prefix: str,
    *,
    token: str | None = None,
    cwd: Path | None = None,
) -> str:
    """Push a lightweight archive ref/tag pointing to ``sha`` on ``remote`` before deleting ``branch``."""
    archive_ref = normalize_archive_ref(branch, archive_prefix)
    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    proc = run_git(
        ["push", remote, f"{sha}:{archive_ref}"],
        cwd=cwd,
        env=auth_env,
    )
    if proc.returncode != 0:
        detail = proc.stderr.strip() or proc.stdout.strip()
        raise PruneError(f"failed to push archive ref '{archive_ref}' to '{remote}': {detail}")
    return archive_ref


def verify_archive_ref(
    remote: str,
    archive_ref: str,
    expected_sha: str,
    *,
    token: str | None = None,
    cwd: Path | None = None,
) -> bool:
    """Verify ``archive_ref`` exists on ``remote`` and resolves to ``expected_sha``."""
    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    proc = run_git(
        ["ls-remote", "--exit-code", remote, archive_ref],
        cwd=cwd,
        env=auth_env,
    )
    if proc.returncode != 0:
        return False
    for line in proc.stdout.splitlines():
        parts = line.strip().split()
        if len(parts) >= 2 and parts[0] == expected_sha and parts[1] == archive_ref:
            return True
    return False


def is_prunable_archive_ref(ref: str) -> bool:
    """Return True iff ``ref`` is strictly under ``refs/archives/*`` or ``refs/tags/archive/*``."""
    if not ref or ref.endswith("^{}"):
        return False
    if any(bad in ref for bad in ("..", " ", "\t", "\n", "\r", "~", "^", ":", "?", "*", "[", "\\")):
        return False
    for prefix in ALLOWED_ARCHIVE_PRUNE_PREFIXES:
        if ref.startswith(prefix) and len(ref) > len(prefix):
            return True
    return False


@dataclass(frozen=True)
class ArchiveRefEntry:
    ref: str
    sha: str
    age_days: float
    committer_ts: int
    is_legacy_tag: bool


@dataclass(frozen=True)
class ArchivePruneResult:
    remote: str
    dry_run: bool
    ttl_days: float
    max_deletions: int
    scanned_total: int
    scanned_archives: int
    scanned_legacy_tags: int
    eligible: tuple[ArchiveRefEntry, ...]
    kept_within_ttl: int
    skipped_unresolvable: int
    deleted: tuple[ArchiveRefEntry, ...]
    deferred: int
    failed: int


def list_remote_archive_refs(
    remote: str,
    *,
    token: str | None = None,
    cwd: Path | None = None,
) -> list[tuple[str, str]]:
    """List remote ``(ref, sha)`` pairs strictly under ``refs/archives/*`` and ``refs/tags/archive/*``."""
    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    patterns = [f"{prefix}*" for prefix in ALLOWED_ARCHIVE_PRUNE_PREFIXES]
    proc = run_git(["ls-remote", remote, *patterns], cwd=cwd, env=auth_env)
    if proc.returncode != 0:
        detail = proc.stderr.strip() or proc.stdout.strip()
        raise PruneError(f"failed to list archive refs on '{remote}': {detail}")
    refs: list[tuple[str, str]] = []
    seen: set[str] = set()
    for line in proc.stdout.splitlines():
        parts = line.strip().split()
        if len(parts) < 2:
            continue
        sha, ref = parts[0], parts[1]
        if not _HEX_OID_RE.match(sha):
            continue
        if not is_prunable_archive_ref(ref) or ref in seen:
            continue
        seen.add(ref)
        refs.append((ref, sha))
    return refs


def _read_local_commit_timestamp(sha: str, *, cwd: Path | None = None) -> int | None:
    """Return Unix committer timestamp for ``sha`` if the commit object is available locally."""
    proc = run_git(["log", "-1", "--format=%ct", sha], cwd=cwd)
    if proc.returncode != 0:
        return None
    raw = proc.stdout.strip()
    if not raw:
        return None
    try:
        return int(raw)
    except ValueError:
        return None


def _fetch_missing_archive_ref_objects(
    remote: str,
    missing_refs: Sequence[str],
    *,
    token: str | None = None,
    cwd: Path | None = None,
) -> None:
    """Fetch commit objects for ``missing_refs`` without creating local refs or pulling tags."""
    if not missing_refs:
        return
    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    for start in range(0, len(missing_refs), ARCHIVE_REF_FETCH_BATCH_SIZE):
        batch = list(missing_refs[start : start + ARCHIVE_REF_FETCH_BATCH_SIZE])
        proc = run_git(["fetch", "--no-tags", remote, *batch], cwd=cwd, env=auth_env)
        if proc.returncode != 0 and len(batch) > 1:
            # Fall back to single-ref fetches so one concurrently deleted ref does not abort the batch.
            for single_ref in batch:
                run_git(["fetch", "--no-tags", remote, single_ref], cwd=cwd, env=auth_env)


def prune_expired_archive_refs(
    remote: str = DEFAULT_REMOTE,
    *,
    ttl_days: float = DEFAULT_ARCHIVE_REF_TTL_DAYS,
    max_deletions: int = DEFAULT_ARCHIVE_REF_MAX_DELETIONS,
    dry_run: bool = False,
    token: str | None = None,
    now: float | None = None,
    cwd: Path | None = None,
) -> ArchivePruneResult:
    """Scan and optionally delete expired archive refs under ``refs/archives/*`` and ``refs/tags/archive/*``."""
    remote_refs = list_remote_archive_refs(remote, token=token, cwd=cwd)
    scanned_archives = sum(1 for ref, _ in remote_refs if ref.startswith("refs/archives/"))
    scanned_legacy_tags = sum(1 for ref, _ in remote_refs if ref.startswith("refs/tags/archive/"))

    timestamps: dict[str, int] = {}
    missing_refs: list[str] = []
    for ref, sha in remote_refs:
        if sha in timestamps:
            continue
        ts = _read_local_commit_timestamp(sha, cwd=cwd)
        if ts is not None:
            timestamps[sha] = ts
        else:
            missing_refs.append(ref)

    if missing_refs:
        _fetch_missing_archive_ref_objects(remote, missing_refs, token=token, cwd=cwd)
        for _, sha in remote_refs:
            if sha in timestamps:
                continue
            ts = _read_local_commit_timestamp(sha, cwd=cwd)
            if ts is not None:
                timestamps[sha] = ts

    current_ts = time.time() if now is None else now
    eligible_list: list[ArchiveRefEntry] = []
    kept_within_ttl = 0
    skipped_unresolvable = 0

    for ref, sha in remote_refs:
        ts = timestamps.get(sha)
        if ts is None:
            skipped_unresolvable += 1
            print(
                f"prune_merged_branches warning: unable to resolve commit timestamp for archive ref '{ref}' "
                f"(sha={sha}); preserving.",
                file=sys.stderr,
            )
            continue
        age_days = max(0.0, (current_ts - ts) / 86400.0)
        if age_days >= ttl_days:
            eligible_list.append(
                ArchiveRefEntry(
                    ref=ref,
                    sha=sha,
                    age_days=age_days,
                    committer_ts=ts,
                    is_legacy_tag=ref.startswith("refs/tags/archive/"),
                )
            )
        else:
            kept_within_ttl += 1

    # Oldest expired refs first, then lexicographically by ref name for deterministic caps.
    eligible_list.sort(key=lambda item: (-item.age_days, item.ref))
    selected = eligible_list[:max_deletions] if max_deletions >= 0 else eligible_list
    deferred = max(0, len(eligible_list) - len(selected))

    if dry_run:
        return ArchivePruneResult(
            remote=remote,
            dry_run=True,
            ttl_days=ttl_days,
            max_deletions=max_deletions,
            scanned_total=len(remote_refs),
            scanned_archives=scanned_archives,
            scanned_legacy_tags=scanned_legacy_tags,
            eligible=tuple(eligible_list),
            kept_within_ttl=kept_within_ttl,
            skipped_unresolvable=skipped_unresolvable,
            deleted=(),
            deferred=deferred,
            failed=0,
        )

    auth_env = _git_auth_environment(remote, token, cwd=cwd)
    deleted_list: list[ArchiveRefEntry] = []
    failed = 0
    for entry in selected:
        # Defense-in-depth: never delete anything outside refs/archives/* or refs/tags/archive/*.
        if not is_prunable_archive_ref(entry.ref):
            failed += 1
            print(
                f"prune_merged_branches error: refusing to delete non-archive ref '{entry.ref}'.",
                file=sys.stderr,
            )
            continue
        push_proc = run_git(
            ["push", f"--force-with-lease={entry.ref}:{entry.sha}", remote, f":{entry.ref}"],
            cwd=cwd,
            env=auth_env,
        )
        if push_proc.returncode == 0:
            deleted_list.append(entry)
            print(
                f"[prune_merged_branches] Deleted archive ref '{entry.ref}' on '{remote}' "
                f"(sha={entry.sha}; age_days={entry.age_days:.1f})."
            )
        else:
            combined_output = f"{push_proc.stderr}\n{push_proc.stdout}"
            absent = "remote ref does not exist" in combined_output.lower()
            if "stale info" in combined_output.lower():
                probe = run_git(["ls-remote", "--exit-code", remote, entry.ref], cwd=cwd, env=auth_env)
                absent = probe.returncode == 2
            if absent:
                print(
                    f"prune_merged_branches warning: archive ref '{entry.ref}' on '{remote}' "
                    "does not exist (may already be deleted).",
                    file=sys.stderr,
                )
            else:
                failed += 1
                detail = push_proc.stderr.strip() or push_proc.stdout.strip()
                print(
                    f"prune_merged_branches error: failed to delete archive ref '{entry.ref}' on '{remote}' "
                    f"(exit {push_proc.returncode}): {detail}",
                    file=sys.stderr,
                )

    return ArchivePruneResult(
        remote=remote,
        dry_run=False,
        ttl_days=ttl_days,
        max_deletions=max_deletions,
        scanned_total=len(remote_refs),
        scanned_archives=scanned_archives,
        scanned_legacy_tags=scanned_legacy_tags,
        eligible=tuple(eligible_list),
        kept_within_ttl=kept_within_ttl,
        skipped_unresolvable=skipped_unresolvable,
        deleted=tuple(deleted_list),
        deferred=deferred,
        failed=failed,
    )


def run_archive_ref_pruning(
    *,
    remote: str = DEFAULT_REMOTE,
    ttl_days: float = DEFAULT_ARCHIVE_REF_TTL_DAYS,
    max_deletions: int = DEFAULT_ARCHIVE_REF_MAX_DELETIONS,
    dry_run: bool = False,
    report_json: Path | None = None,
    token: str | None = None,
    now: float | None = None,
    cwd: Path | None = None,
) -> int:
    """CLI handler for ``--prune-archive-refs``."""
    result = prune_expired_archive_refs(
        remote=remote,
        ttl_days=ttl_days,
        max_deletions=max_deletions,
        dry_run=dry_run,
        token=token,
        now=now,
        cwd=cwd,
    )

    eligible_archives = sum(1 for item in result.eligible if not item.is_legacy_tag)
    eligible_legacy_tags = sum(1 for item in result.eligible if item.is_legacy_tag)
    deleted_archives = sum(1 for item in result.deleted if not item.is_legacy_tag)
    deleted_legacy_tags = sum(1 for item in result.deleted if item.is_legacy_tag)

    if report_json is not None:
        report_json.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "mode": "prune-archive-refs",
            "remote": result.remote,
            "dry_run": result.dry_run,
            "ttl_days": result.ttl_days,
            "max_deletions": result.max_deletions,
            "scanned_total": result.scanned_total,
            "scanned_archives": result.scanned_archives,
            "scanned_legacy_tags": result.scanned_legacy_tags,
            "eligible_total": len(result.eligible),
            "eligible_archives": eligible_archives,
            "eligible_legacy_tags": eligible_legacy_tags,
            "kept_within_ttl": result.kept_within_ttl,
            "skipped_unresolvable": result.skipped_unresolvable,
            "deleted": len(result.deleted),
            "deleted_archives": deleted_archives,
            "deleted_legacy_tags": deleted_legacy_tags,
            "deferred": result.deferred,
            "failed": result.failed,
            "eligible_refs": [
                {
                    "ref": item.ref,
                    "sha": item.sha,
                    "age_days": round(item.age_days, 2),
                    "is_legacy_tag": item.is_legacy_tag,
                }
                for item in result.eligible
            ],
            "deleted_refs": [
                {
                    "ref": item.ref,
                    "sha": item.sha,
                    "age_days": round(item.age_days, 2),
                    "is_legacy_tag": item.is_legacy_tag,
                }
                for item in result.deleted
            ],
        }
        report_json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    if not result.eligible:
        print(
            f"[prune_merged_branches] No expired archive refs found on '{remote}' "
            f"(scanned={result.scanned_total}, archives={result.scanned_archives}, "
            f"legacy_tags={result.scanned_legacy_tags}, ttl_days={result.ttl_days:g})."
        )
        return 0

    if result.dry_run:
        print(
            f"[prune_merged_branches] Dry-run: {len(result.eligible)} expired archive ref(s) "
            f"eligible for deletion on '{remote}' "
            f"(ttl_days={result.ttl_days:g}, max_deletions={result.max_deletions}, "
            f"archives={eligible_archives}, legacy_tags={eligible_legacy_tags}, "
            f"deferred={result.deferred}):"
        )
        for item in result.eligible:
            kind_label = "legacy-tag" if item.is_legacy_tag else "archive-ref"
            print(f"  {item.ref} (sha={item.sha}, age_days={item.age_days:.1f}, kind={kind_label})")
        return 0

    selected_count = len(result.eligible) - result.deferred
    print(
        f"[prune_merged_branches] Deleted {len(result.deleted)}/{selected_count} expired archive ref(s) "
        f"on '{remote}' (archives={deleted_archives}, legacy_tags={deleted_legacy_tags}, "
        f"deferred={result.deferred}, ttl_days={result.ttl_days:g})."
    )
    return 1 if result.failed > 0 else 0


def build_compare_url(repo: str, base_branch: str, head_branch: str) -> str:
    """Return a GitHub compare URL to manually open a PR from ``head_branch`` into ``base_branch``."""
    quoted_base = urllib.parse.quote(base_branch, safe="/")
    quoted_head = urllib.parse.quote(head_branch, safe="/")
    return f"https://github.com/{repo}/compare/{quoted_base}...{quoted_head}?expand=1"


def build_post_merge_warning_comment(
    *,
    branch: str,
    pushed_sha: str,
    pr_number: int,
    actor: str | None = None,
    base_branch: str = DEFAULT_BASE_BRANCH,
    follow_up_pr_number: int | None = None,
    follow_up_pr_url: str | None = None,
    follow_up_branch: str | None = None,
    follow_up_compare_url: str | None = None,
    pr_creation_blocked_reason: str | None = None,
    pr_creation_skipped: bool = False,
    conflict_expired: bool = False,
    clean_expired: bool = False,
    closed_sha_mismatch_expired: bool = False,
    commits_behind: int | None = None,
    age_days: float | None = None,
    tree_eval: TreeMergeEvaluation | None = None,
) -> str:
    marker = f"<!-- {POST_MERGE_GUARD_MARKER_PREFIX}:{branch}:{pushed_sha} -->"
    actor_line = f"- **Pushed by:** `@{actor}`\n" if actor else ""
    cherry_pick_block = (
        "```sh\n"
        "git fetch origin\n"
        f"git checkout -b follow-up-pr-{pr_number} origin/{base_branch}\n"
        f"git cherry-pick {pushed_sha}\n"
        f"git push -u origin follow-up-pr-{pr_number}\n"
        "```\n"
    )
    if follow_up_pr_number is not None:
        pr_link = f"[#{follow_up_pr_number}]({follow_up_pr_url})" if follow_up_pr_url else f"#{follow_up_pr_number}"
        branch_line = f"- **Follow-up branch:** `{follow_up_branch}`\n" if follow_up_branch else ""
        recorded_marker = f"<!-- {POST_MERGE_RECOVERY_RECORDED_MARKER_PREFIX}:{pr_number}:{follow_up_pr_number} -->"
        return (
            f"{marker}\n"
            f"{recorded_marker}\n"
            f"### Post-merge push recovered into draft PR {pr_link}\n\n"
            f"A new commit was pushed to `{branch}` after PR #{pr_number} was already merged, "
            f"and its unlanded diff applies cleanly onto `{base_branch}`.\n\n"
            f"- **Source branch:** `{branch}`\n"
            f"- **Commit SHA:** `{pushed_sha}`\n"
            f"{actor_line}"
            f"- **Follow-up draft PR:** {pr_link}\n"
            f"{branch_line}"
            f"- **Action taken:** Opened (or linked existing) draft follow-up pull request targeting `{base_branch}` "
            "and left the source branch intact.\n"
        )

    if pr_creation_skipped and follow_up_compare_url:
        return (
            f"{marker}\n"
            f"### Post-merge push detected on `{branch}` (clean diff ready for follow-up PR)\n\n"
            f"A new commit was pushed to `{branch}` after PR #{pr_number} was already merged, "
            f"and its unlanded diff applies cleanly onto `{base_branch}`.\n\n"
            f"- **Source branch:** `{branch}`\n"
            f"- **Commit SHA:** `{pushed_sha}`\n"
            f"{actor_line}"
            f"- **Open follow-up PR:** [Compare & open pull request]({follow_up_compare_url})\n"
            "- **Action taken:** Skipped automatic draft PR creation (no dedicated PR-creation token configured; "
            "no temporary `follow-up/pr-*` branch was pushed) and left the source branch intact.\n\n"
            "Open a follow-up PR from the compare link above, or cherry-pick the commit onto a fresh branch:\n\n"
            f"{cherry_pick_block}"
        )

    if clean_expired:
        expiry_details: list[str] = []
        if commits_behind is not None:
            expiry_details.append(f"{commits_behind} commits behind `{base_branch}`")
        if age_days is not None:
            expiry_details.append(f"{age_days:.1f} days old")
        expiry_line = f"- **Expiry trigger:** {', '.join(expiry_details)}\n" if expiry_details else ""
        compare_line = (
            f"- **Compare link:** [Compare & open pull request]({follow_up_compare_url})\n"
            if follow_up_compare_url
            else ""
        )
        return (
            f"{marker}\n"
            f"### Clean post-merge branch `{branch}` expired for cleanup\n\n"
            f"Commit `{pushed_sha}` was pushed to `{branch}` after PR #{pr_number} was already merged, "
            f"and has exceeded the branch-hygiene grace window and expiry threshold.\n\n"
            f"- **Branch:** `{branch}`\n"
            f"- **Commit SHA:** `{pushed_sha}`\n"
            f"{actor_line}"
            f"{expiry_line}"
            f"{compare_line}"
            "- **Action taken:** Confirmed recovery details before pruning the expired remote branch ref.\n\n"
            f"To recover or land this commit onto `{base_branch}`:\n\n"
            f"{cherry_pick_block}\n"
            "Or restore the remote branch ref directly from its 40-character SHA:\n\n"
            "```sh\n"
            f"git push origin {pushed_sha}:refs/heads/{branch}\n"
            "```\n"
        )

    if closed_sha_mismatch_expired:
        expiry_details = []
        if commits_behind is not None:
            expiry_details.append(f"{commits_behind} commits behind `{base_branch}`")
        if age_days is not None:
            expiry_details.append(f"{age_days:.1f} days old")
        expiry_line = f"- **Expiry trigger:** {', '.join(expiry_details)}\n" if expiry_details else ""
        compare_line = (
            f"- **Compare link:** [Compare & open pull request]({follow_up_compare_url})\n"
            if follow_up_compare_url
            else ""
        )
        return (
            f"{marker}\n"
            f"### Closed-PR SHA-mismatch branch `{branch}` expired for cleanup\n\n"
            f"Commit `{pushed_sha}` was pushed to `{branch}` after PR #{pr_number} was closed without merging, "
            f"and has exceeded the branch-hygiene expiry threshold.\n\n"
            f"- **Branch:** `{branch}`\n"
            f"- **Commit SHA:** `{pushed_sha}`\n"
            f"{actor_line}"
            f"{expiry_line}"
            f"{compare_line}"
            "- **Action taken:** Recorded this recovery comment before pruning the expired remote branch ref.\n\n"
            f"To recover or land this commit onto `{base_branch}`:\n\n"
            f"{cherry_pick_block}\n"
            "Or restore the remote branch ref directly from its 40-character SHA:\n\n"
            "```sh\n"
            f"git push origin {pushed_sha}:refs/heads/{branch}\n"
            "```\n"
        )

    if follow_up_compare_url or follow_up_branch:
        compare_line = (
            f"- **Open follow-up PR:** [Compare & open pull request]({follow_up_compare_url})\n"
            if follow_up_compare_url
            else ""
        )
        reason_text = " ".join(pr_creation_blocked_reason.split()) if pr_creation_blocked_reason else ""
        reason_line = f"- **Blocked reason:** {reason_text}\n" if reason_text else ""
        if follow_up_branch:
            return (
                f"{marker}\n"
                f"### Post-merge push staged on recovery branch `{follow_up_branch}` (manual PR needed)\n\n"
                f"A new commit was pushed to `{branch}` after PR #{pr_number} was already merged, "
                f"and its unlanded diff applies cleanly onto `{base_branch}`. "
                f"The recovery branch `{follow_up_branch}` was pushed, but GitHub blocked automatic draft PR creation "
                "with HTTP 403 (GitHub Actions is not permitted to create pull requests automatically on this repository).\n\n"
                f"- **Source branch:** `{branch}`\n"
                f"- **Commit SHA:** `{pushed_sha}`\n"
                f"{actor_line}"
                f"- **Recovery branch:** `{follow_up_branch}`\n"
                f"{compare_line}"
                f"{reason_line}"
                f"- **Action taken:** Pushed the clean recovery commit to the branch above targeting `{base_branch}` and left the "
                "source branch intact, but GitHub Actions is not permitted to create pull requests automatically on this "
                "repository. Please open a follow-up pull request from that branch.\n"
            )
        return (
            f"{marker}\n"
            f"### Post-merge push detected on `{branch}` (manual PR needed)\n\n"
            f"A new commit was pushed to `{branch}` after PR #{pr_number} was already merged, "
            f"and its unlanded diff applies cleanly onto `{base_branch}`, but GitHub blocked automatic draft PR creation "
            "with HTTP 403 (GitHub Actions is not permitted to create pull requests automatically on this repository).\n\n"
            f"- **Source branch:** `{branch}`\n"
            f"- **Commit SHA:** `{pushed_sha}`\n"
            f"{actor_line}"
            f"{compare_line}"
            f"{reason_line}"
            "- **Action taken:** Rolled back the temporary recovery branch so no orphaned `follow-up/pr-*` ref was "
            "left behind, and kept the source branch intact. Please open a follow-up pull request manually from the "
            "compare link above.\n"
        )

    if conflict_expired:
        expiry_details: list[str] = []
        if commits_behind is not None:
            expiry_details.append(f"{commits_behind} commits behind `{base_branch}`")
        if age_days is not None:
            expiry_details.append(f"{age_days:.1f} days old")
        expiry_line = f"- **Expiry trigger:** {', '.join(expiry_details)}\n" if expiry_details else ""
        return (
            f"{marker}\n"
            f"### Conflicting post-merge branch `{branch}` expired for cleanup\n\n"
            f"Commit `{pushed_sha}` was pushed to `{branch}` after PR #{pr_number} was already merged, "
            f"conflicts with `origin/{base_branch}`, and has exceeded the branch-hygiene expiry threshold.\n\n"
            f"- **Branch:** `{branch}`\n"
            f"- **Commit SHA:** `{pushed_sha}`\n"
            f"{actor_line}"
            f"{expiry_line}"
            f"- **Merge check:** Conflicts with `origin/{base_branch}` (manual rebase/cherry-pick required).\n"
            "- **Action taken:** Recorded this recovery comment before pruning the expired remote branch ref.\n\n"
            f"To recover or land this commit onto `{base_branch}`:\n\n"
            f"{cherry_pick_block}\n"
            "Or restore the remote branch ref directly from its 40-character SHA:\n\n"
            "```sh\n"
            f"git push origin {pushed_sha}:refs/heads/{branch}\n"
            "```\n"
        )

    conflict_note = ""
    if tree_eval is not None and tree_eval.is_conflict:
        conflict_note = (
            f"- **Merge check:** Conflicts with `origin/{base_branch}` (manual rebase/cherry-pick required; "
            "no automatic follow-up PR was created).\n"
        )
    return (
        f"{marker}\n"
        f"### Post-merge push detected on `{branch}`\n\n"
        f"A new commit was pushed to `{branch}` after PR #{pr_number} was already merged, "
        "and there is currently no open pull request for this branch.\n\n"
        f"- **Branch:** `{branch}`\n"
        f"- **Commit SHA:** `{pushed_sha}`\n"
        f"{actor_line}"
        f"{conflict_note}"
        "- **Action taken:** Branch left intact (no commits were deleted or rewritten) and protected from daily automatic pruning.\n\n"
        f"Commits pushed to an already-merged branch are **not** automatically merged into `{base_branch}`. "
        f"To land this change, please open a follow-up pull request from a fresh branch based on `{base_branch}`:\n\n"
        f"{cherry_pick_block}"
    )


def find_post_merge_warning_comment(
    repo: str,
    pr_number: int,
    branch: str,
    pushed_sha: str,
    *,
    now: float | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> RecoveryCommentInfo:
    """Inspect existing PR comments for the idempotent recovery comment marker and return its age/status."""
    marker = f"<!-- {POST_MERGE_GUARD_MARKER_PREFIX}:{branch}:{pushed_sha} -->"
    comments_url = f"{api_url.rstrip('/')}/repos/{repo}/issues/{pr_number}/comments?per_page=100"
    _, existing = _github_api_request(
        "GET",
        comments_url,
        token=token,
        context=f"checking existing comments on '{repo}' PR #{pr_number}",
    )
    current_ts = time.time() if now is None else now
    if isinstance(existing, list):
        for comment in existing:
            if not isinstance(comment, dict):
                continue
            body = comment.get("body")
            if not isinstance(body, str) or marker not in body:
                continue
            created_at = comment.get("created_at") if isinstance(comment.get("created_at"), str) else None
            if created_at is None and isinstance(comment.get("updated_at"), str):
                created_at = comment.get("updated_at")
            created_ts = _parse_iso8601_timestamp(created_at)
            age_days = max(0.0, (current_ts - created_ts) / 86400.0) if created_ts is not None else None
            recovery_pr_recorded = (
                f"<!-- {POST_MERGE_RECOVERY_RECORDED_MARKER_PREFIX}:" in body
                or "### Post-merge push recovered into draft PR" in body
            )
            return RecoveryCommentInfo(
                exists=True,
                created_at=created_at,
                age_days=age_days,
                recovery_pr_recorded=recovery_pr_recorded,
                body=body,
            )
    return RecoveryCommentInfo(exists=False)


def post_post_merge_warning_comment(
    repo: str,
    pr_number: int,
    branch: str,
    pushed_sha: str,
    *,
    actor: str | None = None,
    base_branch: str = DEFAULT_BASE_BRANCH,
    follow_up_pr_number: int | None = None,
    follow_up_pr_url: str | None = None,
    follow_up_branch: str | None = None,
    follow_up_compare_url: str | None = None,
    pr_creation_blocked_reason: str | None = None,
    pr_creation_skipped: bool = False,
    conflict_expired: bool = False,
    clean_expired: bool = False,
    closed_sha_mismatch_expired: bool = False,
    commits_behind: int | None = None,
    age_days: float | None = None,
    tree_eval: TreeMergeEvaluation | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> bool:
    """Post an idempotent warning/recovery comment on `pr_number`. Returns True if a new comment was posted."""
    existing_info = find_post_merge_warning_comment(
        repo,
        pr_number,
        branch,
        pushed_sha,
        token=token,
        api_url=api_url,
    )
    if existing_info.exists:
        return False

    body = build_post_merge_warning_comment(
        branch=branch,
        pushed_sha=pushed_sha,
        pr_number=pr_number,
        actor=actor,
        base_branch=base_branch,
        follow_up_pr_number=follow_up_pr_number,
        follow_up_pr_url=follow_up_pr_url,
        follow_up_branch=follow_up_branch,
        follow_up_compare_url=follow_up_compare_url,
        pr_creation_blocked_reason=pr_creation_blocked_reason,
        pr_creation_skipped=pr_creation_skipped,
        conflict_expired=conflict_expired,
        clean_expired=clean_expired,
        closed_sha_mismatch_expired=closed_sha_mismatch_expired,
        commits_behind=commits_behind,
        age_days=age_days,
        tree_eval=tree_eval,
    )
    post_url = f"{api_url.rstrip('/')}/repos/{repo}/issues/{pr_number}/comments"
    _github_api_request(
        "POST",
        post_url,
        token=token,
        payload={"body": body},
        context=f"posting post-merge warning comment on '{repo}' PR #{pr_number}",
    )
    return True


def load_closed_prs_from_file(path: Path, remote: str) -> dict[str, list[PullRequestInfo]]:
    """Load closed/merged PR metadata from a JSON file for offline testing/reconciliation."""
    try:
        raw = path.read_text(encoding="utf-8")
    except OSError as exc:
        raise PruneError(f"unable to read --closed-prs-file '{path}': {exc}") from exc

    stripped = raw.strip()
    if not stripped:
        return {}
    try:
        payload = json.loads(stripped)
    except json.JSONDecodeError as exc:
        raise PruneError(f"invalid JSON in --closed-prs-file '{path}': {exc}") from exc

    remote_prefix = f"{remote}/"
    by_branch: dict[str, list[PullRequestInfo]] = {}

    if isinstance(payload, list):
        for item in payload:
            parsed = _parse_pr_info(item)
            if parsed is None:
                continue
            ref = parsed.head_ref
            if ref.startswith(remote_prefix):
                ref = ref[len(remote_prefix) :]
                parsed = PullRequestInfo(
                    number=parsed.number,
                    state=parsed.state,
                    head_ref=ref,
                    head_sha=parsed.head_sha,
                    merged=parsed.merged,
                    head_repo_full_name=parsed.head_repo_full_name,
                    base_repo_full_name=parsed.base_repo_full_name,
                    closed_at=parsed.closed_at,
                    merged_at=parsed.merged_at,
                    updated_at=parsed.updated_at,
                )
            by_branch.setdefault(ref, []).append(parsed)
    elif isinstance(payload, dict):
        for raw_branch, items in payload.items():
            if not isinstance(raw_branch, str) or not isinstance(items, list):
                continue
            branch = raw_branch[len(remote_prefix) :] if raw_branch.startswith(remote_prefix) else raw_branch
            for item in items:
                parsed = _parse_pr_info(item)
                if parsed is not None:
                    by_branch.setdefault(branch, []).append(parsed)
    else:
        raise PruneError(f"expected JSON array or object in --closed-prs-file '{path}'.")

    for branch, prs in by_branch.items():
        by_branch[branch] = _sort_prs_most_recent(prs)
    return by_branch


def load_open_pr_branches_from_file(path: Path, remote: str) -> set[str]:
    """Load open PR head branch names from a JSON array or newline-delimited text file."""
    try:
        raw = path.read_text(encoding="utf-8")
    except OSError as exc:
        raise PruneError(f"unable to read --open-pr-branches-file '{path}': {exc}") from exc

    stripped = raw.strip()
    if not stripped:
        return set()

    remote_prefix = f"{remote}/"
    branches: set[str] = set()

    if stripped.startswith("["):
        try:
            payload = json.loads(stripped)
        except json.JSONDecodeError as exc:
            raise PruneError(f"invalid JSON in --open-pr-branches-file '{path}': {exc}") from exc
        if not isinstance(payload, list):
            raise PruneError(f"expected JSON array in --open-pr-branches-file '{path}'.")
        for item in payload:
            if isinstance(item, str) and item.strip():
                name = item.strip()
                branches.add(name[len(remote_prefix) :] if name.startswith(remote_prefix) else name)
            elif isinstance(item, dict):
                for side in ("head", "base"):
                    endpoint = item.get(side)
                    if isinstance(endpoint, dict) and isinstance(endpoint.get("ref"), str) and endpoint["ref"].strip():
                        branches.add(endpoint["ref"].strip())
                    elif isinstance(item.get(f"{side}RefName"), str) and item[f"{side}RefName"].strip():
                        branches.add(item[f"{side}RefName"].strip())
        return branches

    for line in raw.splitlines():
        text = line.strip()
        if not text or text.startswith("#"):
            continue
        branches.add(text[len(remote_prefix) :] if text.startswith(remote_prefix) else text)
    return branches


def _extract_pr_head_refs(payload: Any) -> set[str]:
    if not isinstance(payload, list):
        raise PruneError("unexpected GitHub pulls API response (expected JSON list).")
    refs: set[str] = set()
    for pr in payload:
        if not isinstance(pr, dict):
            continue
        for side in ("head", "base"):
            endpoint = pr.get(side)
            if isinstance(endpoint, dict):
                ref = endpoint.get("ref")
                if isinstance(ref, str) and ref.strip():
                    refs.add(ref.strip())
    return refs


def fetch_open_pr_branches_via_rest(
    repo: str,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> set[str]:
    """Query GitHub REST API for all open pull requests (including drafts) with pagination."""
    open_refs: set[str] = set()
    page = 1
    while True:
        url = f"{api_url.rstrip('/')}/repos/{repo}/pulls?state=open&per_page=100&page={page}"
        headers = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "Linkpoint-Android-prune-merged-branches",
        }
        if token:
            headers["Authorization"] = f"Bearer {token}"
        request = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                body = response.read().decode("utf-8")
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace").strip()
            raise PruneError(f"GitHub API HTTP {exc.code} querying open PRs for '{repo}': {detail}") from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise PruneError(f"GitHub API network error querying open PRs for '{repo}': {exc}") from exc

        try:
            payload = json.loads(body)
        except json.JSONDecodeError as exc:
            raise PruneError(f"invalid JSON from GitHub API for '{repo}': {exc}") from exc

        page_refs = _extract_pr_head_refs(payload)
        open_refs.update(page_refs)
        if len(payload) < 100:
            break
        page += 1
    return open_refs


def fetch_open_pr_branches_via_gh(repo: str) -> set[str] | None:
    """Query open PR head refs via ``gh api`` when available and authenticated."""
    if shutil.which("gh") is None:
        return None
    proc = subprocess.run(
        ["gh", "api", "--paginate", f"repos/{repo}/pulls?state=open&per_page=100"],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        return None
    raw = proc.stdout.strip()
    if not raw:
        return set()
    # ``gh api --paginate`` concatenates JSON arrays across pages (e.g. ``[...][...]``).
    decoder = json.JSONDecoder()
    idx = 0
    open_refs: set[str] = set()
    while idx < len(raw):
        while idx < len(raw) and raw[idx].isspace():
            idx += 1
        if idx >= len(raw):
            break
        try:
            chunk, next_idx = decoder.raw_decode(raw, idx)
        except json.JSONDecodeError:
            return None
        open_refs.update(_extract_pr_head_refs(chunk))
        idx = next_idx
    return open_refs


def resolve_open_pr_branches(
    remote: str,
    repo: str | None,
    open_pr_branches_file: Path | None,
    cwd: Path | None = None,
) -> set[str]:
    """Resolve open PR head branch names, failing closed if status cannot be verified."""
    if open_pr_branches_file is not None:
        return load_open_pr_branches_from_file(open_pr_branches_file, remote)

    resolved_repo = repo or infer_github_repo(remote, cwd=cwd)
    if not resolved_repo:
        raise PruneError(
            f"cannot determine GitHub owner/repo from remote '{remote}'; "
            "pass --repo owner/repo or --open-pr-branches-file PATH so open PR branches can be verified."
        )

    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    if token:
        return fetch_open_pr_branches_via_rest(resolved_repo, token=token)

    gh_result = fetch_open_pr_branches_via_gh(resolved_repo)
    if gh_result is not None:
        return gh_result

    return fetch_open_pr_branches_via_rest(resolved_repo, token=None)


@dataclass(frozen=True)
class ReconciliationReport:
    eligible: list[BranchCandidate]
    skipped_open_pr: list[str]
    skipped_post_merge_commits: list[BranchDecision]
    skipped_sha_mismatch: list[BranchDecision]
    skipped_below_threshold: list[tuple[str, int]]
    preserved_prless: list[BranchDecision] = field(default_factory=list)


def _resolve_closed_prs_for_branch(
    branch: str,
    closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None,
    closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None,
) -> Sequence[PullRequestInfo]:
    if closed_prs_by_branch is not None:
        return closed_prs_by_branch.get(branch, ())
    if closed_pr_fetcher is not None:
        return closed_pr_fetcher(branch)
    return ()


def collect_reconciliation_candidates(
    *,
    remote: str,
    base_branch: str,
    prefixes: Sequence[str],
    open_pr_branches: set[str] | frozenset[str] = frozenset(),
    extra_protected: frozenset[str] = frozenset(),
    stale_mode: bool = False,
    min_commits_behind: int = DEFAULT_MIN_COMMITS_BEHIND,
    max_age_days: int | None = None,
    clean_grace_days: int = DEFAULT_CLEAN_POST_MERGE_GRACE_DAYS,
    clean_severe_drift_commits: int = DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS,
    archive_ref_prefix: str = "",
    closed_sha_mismatch_max_age_days: int | None = None,
    orphan_severe_drift_commits: int = DEFAULT_ORPHAN_SEVERE_DRIFT_COMMITS,
    orphan_min_age_days: float = DEFAULT_ORPHAN_MIN_AGE_DAYS,
    orphan_severe_drift_min_age_days: float | None = None,
    now: float | None = None,
    closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None = None,
    closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None = None,
    recovery_comment_fetcher: Callable[[int, str, str], RecoveryCommentInfo] | None = None,
    tree_evaluator: Callable[[str, str], TreeMergeEvaluation] | None = None,
    cwd: Path | None = None,
) -> ReconciliationReport:
    """Classify remote branches for reconciliation (merged/closed PRs or stale PR-less)."""
    base_ref = f"{remote}/{base_branch}"
    eligible: list[BranchCandidate] = []
    skipped_open_pr: list[str] = []
    skipped_post_merge_commits: list[BranchDecision] = []
    skipped_sha_mismatch: list[BranchDecision] = []
    skipped_below_threshold: list[tuple[str, int]] = []
    preserved_prless: list[BranchDecision] = []
    evaluator = tree_evaluator or (lambda b_ref, br_ref: evaluate_tree_equivalence(b_ref, br_ref, cwd=cwd))

    if not stale_mode:
        merged_proc = run_git(["branch", "-r", "--merged", base_ref], cwd=cwd)
        if merged_proc.returncode != 0:
            raise PruneError(f"git branch --merged failed: {merged_proc.stderr.strip()}")
        merged_branches = parse_remote_branches(merged_proc.stdout, remote, base_branch, prefixes, extra_protected)
        for branch in merged_branches:
            sha = resolve_ref_sha(f"{remote}/{branch}", cwd=cwd)
            decision = classify_reconciliation_branch(
                branch=branch,
                current_sha=sha,
                is_git_merged=True,
                open_pr_branches=open_pr_branches,
                base_branch=base_branch,
                extra_protected=extra_protected,
                stale_mode=False,
            )
            if decision.action == "skip_open_pr":
                skipped_open_pr.append(branch)
            elif decision.action == "delete_merged_git":
                eligible.append(BranchCandidate(branch=branch, sha=sha, reason="git-merged"))

        # When PR history is available, also reconcile squash-merged, closed-unmerged,
        # tree-equivalent no-op, orphan follow-up, and expired conflicting post-merge branches.
        if closed_prs_by_branch is not None or closed_pr_fetcher is not None:
            unmerged_proc = run_git(["branch", "-r", "--no-merged", base_ref], cwd=cwd)
            if unmerged_proc.returncode != 0:
                raise PruneError(f"git branch --no-merged failed: {unmerged_proc.stderr.strip()}")
            unmerged_branches = parse_remote_branches(
                unmerged_proc.stdout, remote, base_branch, prefixes, extra_protected
            )
            for branch in unmerged_branches:
                if branch in open_pr_branches:
                    skipped_open_pr.append(branch)
                    continue
                branch_ref = f"{remote}/{branch}"
                sha = resolve_ref_sha(branch_ref, cwd=cwd)
                closed_prs = _resolve_closed_prs_for_branch(branch, closed_prs_by_branch, closed_pr_fetcher)
                tree_eval: TreeMergeEvaluation | None = None
                behind: int | None = None
                age_days: float | None = None
                recovery_comment: RecoveryCommentInfo | None = None
                ordered_closed = _sort_prs_most_recent(closed_prs)
                is_prless_follow_up = not ordered_closed and branch.startswith(FOLLOW_UP_BRANCH_PREFIX)
                if ordered_closed or is_prless_follow_up:
                    tree_eval = evaluator(base_ref, branch_ref)
                    behind = count_commits_behind(base_ref, branch_ref, cwd=cwd)
                    age_days = get_ref_age_days(branch_ref, now=now, cwd=cwd)
                    if (
                        recovery_comment_fetcher is not None
                        and ordered_closed
                        and ordered_closed[0].merged
                        and tree_eval is not None
                        and tree_eval.is_clean_diff
                    ):
                        recovery_comment = recovery_comment_fetcher(ordered_closed[0].number, branch, sha)
                decision = classify_reconciliation_branch(
                    branch=branch,
                    current_sha=sha,
                    is_git_merged=False,
                    open_pr_branches=open_pr_branches,
                    closed_prs=closed_prs,
                    base_branch=base_branch,
                    extra_protected=extra_protected,
                    stale_mode=False,
                    commits_behind=behind,
                    min_commits_behind=min_commits_behind,
                    tree_eval=tree_eval,
                    age_days=age_days,
                    max_age_days=max_age_days,
                    recovery_comment=recovery_comment,
                    clean_grace_days=clean_grace_days,
                    clean_severe_drift_commits=clean_severe_drift_commits,
                    archive_ref_prefix=archive_ref_prefix,
                    closed_sha_mismatch_max_age_days=closed_sha_mismatch_max_age_days,
                    orphan_severe_drift_commits=orphan_severe_drift_commits,
                    orphan_min_age_days=orphan_min_age_days,
                    orphan_severe_drift_min_age_days=orphan_severe_drift_min_age_days,
                )
                if decision.action in (
                    "delete_merged_pr",
                    "delete_post_merge_noop",
                    "delete_closed_pr_noop",
                    "delete_orphan_follow_up_noop",
                    "delete_post_merge_clean_expired",
                    "delete_post_merge_conflict_expired",
                    "delete_closed_sha_mismatch_expired",
                    "delete_closed_unmerged_expired",
                    "delete_orphan_follow_up_stale",
                ):
                    eligible.append(
                        BranchCandidate(
                            branch=branch,
                            sha=sha,
                            commits_behind=behind,
                            reason=decision.action,
                            pr_number=decision.pr.number if decision.pr else None,
                            age_days=age_days,
                        )
                    )
                elif decision.action == "skip_post_merge_commits":
                    skipped_post_merge_commits.append(decision)
                elif decision.action in ("skip_sha_mismatch", "skip_closed_unmerged"):
                    skipped_sha_mismatch.append(decision)
                elif decision.action == "skip_unmerged_no_pr":
                    preserved_prless.append(decision)

        return ReconciliationReport(
            eligible=eligible,
            skipped_open_pr=skipped_open_pr,
            skipped_post_merge_commits=skipped_post_merge_commits,
            skipped_sha_mismatch=skipped_sha_mismatch,
            skipped_below_threshold=skipped_below_threshold,
            preserved_prless=preserved_prless,
        )

    # Stale unmerged PR-less mode: never delete branches with post-merge commits or open/active PRs.
    proc = run_git(["branch", "-r", "--no-merged", base_ref], cwd=cwd)
    if proc.returncode != 0:
        raise PruneError(f"git branch --no-merged failed: {proc.stderr.strip()}")
    branches = parse_remote_branches(proc.stdout, remote, base_branch, prefixes, extra_protected)

    for branch in branches:
        if branch in open_pr_branches:
            skipped_open_pr.append(branch)
            continue
        branch_ref = f"{remote}/{branch}"
        sha = resolve_ref_sha(branch_ref, cwd=cwd)
        closed_prs = _resolve_closed_prs_for_branch(branch, closed_prs_by_branch, closed_pr_fetcher)
        behind = count_commits_behind(base_ref, branch_ref, cwd=cwd)
        age_days = get_ref_age_days(branch_ref, now=now, cwd=cwd)
        tree_eval = None
        ordered_closed = _sort_prs_most_recent(closed_prs)
        is_prless_follow_up = not ordered_closed and branch.startswith(FOLLOW_UP_BRANCH_PREFIX)
        is_prless_automated_conflict_candidate = (
            not ordered_closed
            and _is_automated_prless_branch(branch)
            and behind >= min_commits_behind
            and age_days >= orphan_min_age_days
        )
        if ordered_closed or is_prless_follow_up or is_prless_automated_conflict_candidate:
            tree_eval = evaluator(base_ref, branch_ref)
        decision = classify_reconciliation_branch(
            branch=branch,
            current_sha=sha,
            is_git_merged=False,
            open_pr_branches=open_pr_branches,
            closed_prs=closed_prs,
            base_branch=base_branch,
            extra_protected=extra_protected,
            stale_mode=True,
            commits_behind=behind,
            min_commits_behind=min_commits_behind,
            tree_eval=tree_eval,
            age_days=age_days,
            max_age_days=max_age_days,
            clean_grace_days=clean_grace_days,
            clean_severe_drift_commits=clean_severe_drift_commits,
            archive_ref_prefix=archive_ref_prefix,
            closed_sha_mismatch_max_age_days=closed_sha_mismatch_max_age_days,
            orphan_severe_drift_commits=orphan_severe_drift_commits,
            orphan_min_age_days=orphan_min_age_days,
            orphan_severe_drift_min_age_days=orphan_severe_drift_min_age_days,
        )
        if decision.action == "delete_stale_prless":
            eligible.append(
                BranchCandidate(
                    branch=branch,
                    sha=sha,
                    commits_behind=behind,
                    reason=decision.action,
                    age_days=age_days,
                )
            )
        elif decision.action == "skip_unmerged_no_pr":
            preserved_prless.append(decision)
        elif decision.action == "skip_post_merge_commits":
            skipped_post_merge_commits.append(decision)
        elif decision.action in ("skip_sha_mismatch", "skip_closed_unmerged"):
            skipped_sha_mismatch.append(decision)
        elif decision.action == "skip_below_threshold":
            skipped_below_threshold.append((branch, behind))

    return ReconciliationReport(
        eligible=eligible,
        skipped_open_pr=skipped_open_pr,
        skipped_post_merge_commits=skipped_post_merge_commits,
        skipped_sha_mismatch=skipped_sha_mismatch,
        skipped_below_threshold=skipped_below_threshold,
        preserved_prless=preserved_prless,
    )


def _append_step_summary(summary_file: Path | None, lines: Sequence[str]) -> None:
    if summary_file is None:
        return
    summary_file.parent.mkdir(parents=True, exist_ok=True)
    with summary_file.open("a", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def handle_pr_close(
    *,
    repo: str,
    pr_number: int,
    head_ref: str,
    head_sha: str,
    head_repo: str | None,
    base_branch: str = DEFAULT_BASE_BRANCH,
    pr_merged: bool = False,
    extra_protected: frozenset[str] = frozenset(),
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
    dry_run: bool = False,
    summary_file: Path | None = None,
) -> int:
    """Handle `pull_request` `closed` event: delete safe head branch and log 40-char recovery SHA."""
    # Pre-check fork and protected refs before making any GitHub API call.
    if not _is_same_repository(head_repo, repo) or is_protected_branch(head_ref, base_branch, extra_protected):
        decision = classify_pr_close(
            branch=head_ref,
            pr_number=pr_number,
            pr_head_sha=head_sha,
            pr_merged=pr_merged,
            head_repo_full_name=head_repo,
            base_repo_full_name=repo,
            base_branch=base_branch,
            extra_protected=extra_protected,
        )
        print(f"[pr-branch-cleanup] Skipped ({decision.action}): {decision.reason}.")
        _append_step_summary(
            summary_file,
            [
                "### PR Close Branch Cleanup",
                "",
                f"- **PR:** `#{pr_number}` (`{'merged' if pr_merged else 'closed'}`)",
                f"- **Branch:** `{head_ref}`",
                f"- **Action:** `{decision.action}`",
                f"- **Detail:** {decision.reason}",
            ],
        )
        return 0

    if not pr_merged:
        reason = f"PR #{pr_number} was closed without merging; preserving branch for review"
        print(f"[pr-branch-cleanup] Skipped (skip_closed_unmerged): {reason}.")
        _append_step_summary(summary_file, [
            "### PR Close Branch Cleanup", "",
            f"- **PR:** `#{pr_number}` (closed unmerged)",
            f"- **Branch:** `{head_ref}`",
            "- **Action:** `skip_closed_unmerged`",
            f"- **Head SHA:** `{head_sha}`",
            f"- **Detail:** {reason}",
        ])
        return 0

    open_prs = fetch_open_prs_for_branch(repo, head_ref, token=token, api_url=api_url, per_page=100)
    other_open_numbers = [pr.number for pr in open_prs if pr.number != pr_number]
    current_ref_sha = fetch_ref_sha_via_rest(repo, head_ref, token=token, api_url=api_url)

    decision = classify_pr_close(
        branch=head_ref,
        pr_number=pr_number,
        pr_head_sha=head_sha,
        pr_merged=pr_merged,
        head_repo_full_name=head_repo,
        base_repo_full_name=repo,
        base_branch=base_branch,
        extra_protected=extra_protected,
        other_open_pr_numbers=other_open_numbers,
        current_ref_sha=current_ref_sha,
    )

    print(f"[pr-branch-cleanup] Skipped ({decision.action}): {decision.reason}.")
    _append_step_summary(
        summary_file,
        [
            "### PR Close Branch Cleanup", "",
            f"- **PR:** `#{pr_number}` (`{'merged' if pr_merged else 'closed'}`)",
            f"- **Branch:** `{head_ref}`",
            f"- **Action:** `{decision.action}`",
            f"- **Head SHA:** `{decision.sha}`",
            f"- **Detail:** {decision.reason}",
        ],
    )
    return 0


def handle_post_merge_push(
    *,
    repo: str,
    branch: str,
    pushed_sha: str,
    deleted: bool = False,
    actor: str | None = None,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    token: str | None = None,
    pr_create_token: str | None = None,
    api_url: str = GITHUB_API_URL,
    dry_run: bool = False,
    fetch_for_tree_check: bool = False,
    tree_evaluator: Callable[[str, str], TreeMergeEvaluation] | None = None,
    cwd: Path | None = None,
    summary_file: Path | None = None,
) -> int:
    """Handle `push` event on already-merged PR branches: skip no-ops, recover clean diffs via draft PR, warn on conflicts."""
    clean_branch = branch[len("refs/heads/") :] if branch.startswith("refs/heads/") else branch
    if deleted or not pushed_sha or pushed_sha == ZERO_SHA or is_protected_branch(clean_branch, base_branch, extra_protected):
        decision = classify_post_merge_push(
            branch=clean_branch,
            pushed_sha=pushed_sha,
            deleted=deleted,
            base_branch=base_branch,
            extra_protected=extra_protected,
        )
        print(f"[post-merge-push-guard] Skipped ({decision.action}): {decision.reason}.")
        return 0

    # Bounded 1-call fast path for normal pushes to branches with active open PRs.
    open_prs = fetch_open_prs_for_branch(repo, clean_branch, token=token, api_url=api_url, per_page=1)
    if open_prs:
        decision = classify_post_merge_push(
            branch=clean_branch,
            pushed_sha=pushed_sha,
            deleted=deleted,
            base_branch=base_branch,
            extra_protected=extra_protected,
            open_prs=open_prs,
        )
        print(f"[post-merge-push-guard] Skipped ({decision.action}): {decision.reason}.")
        return 0

    closed_prs = fetch_closed_prs_for_branch(repo, clean_branch, token=token, api_url=api_url, per_page=20)
    decision = classify_post_merge_push(
        branch=clean_branch,
        pushed_sha=pushed_sha,
        deleted=deleted,
        base_branch=base_branch,
        extra_protected=extra_protected,
        open_prs=open_prs,
        closed_prs=closed_prs,
    )

    if decision.action != "warn_post_merge_push" or decision.pr is None:
        print(f"[post-merge-push-guard] Skipped ({decision.action}): {decision.reason}.")
        return 0

    pr_number = decision.pr.number
    base_ref = f"{remote}/{base_branch}"

    # Evaluate pushed commit against base_ref (performing a bounded fetch only when requested).
    if tree_evaluator is not None:
        tree_eval = tree_evaluator(base_ref, pushed_sha)
    else:
        if fetch_for_tree_check:
            fetch_refs_for_tree_check(remote, base_branch, pushed_sha, token=token, cwd=cwd)
        tree_eval = evaluate_tree_equivalence(base_ref, pushed_sha, cwd=cwd)

    if tree_eval.is_noop:
        print(
            f"[post-merge-push-guard] Skipped (skip_post_merge_noop): commit {pushed_sha} on '{clean_branch}' "
            f"produces zero tree diff against '{base_ref}' ({tree_eval.detail})."
        )
        _append_step_summary(
            summary_file,
            [
                "### Post-Merge Push Guard (No-Op Skipped)",
                "",
                f"- **Branch:** `{clean_branch}`",
                f"- **Pushed Commit SHA:** `{pushed_sha}`",
                f"- **Previously Merged PR:** `#{pr_number}`",
                f"- **Tree Check:** `noop` ({tree_eval.detail})",
                "- **Action Taken:** Skipped warning comment and follow-up PR creation (no unlanded tree diff).",
            ],
        )
        return 0

    if tree_eval.is_clean_diff:
        target_branch = follow_up_branch_name(pr_number)
        existing_follow_ups = fetch_open_prs_for_branch(repo, target_branch, token=token, api_url=api_url, per_page=10)
        follow_up_pr_number: int | None = None
        follow_up_pr_url: str | None = None
        follow_up_compare_url: str | None = None
        comment_follow_up_branch: str | None = target_branch
        pr_creation_blocked_reason: str | None = None
        pr_creation_skipped = False
        recovery_status = ""
        dedicated_pr_create_token = (pr_create_token or "").strip()
        has_dedicated_pr_create_token = _has_dedicated_pr_create_token(token, pr_create_token)

        if existing_follow_ups:
            existing_pr = existing_follow_ups[0]
            follow_up_pr_number = existing_pr.number
            follow_up_pr_url = f"https://github.com/{repo}/pull/{existing_pr.number}"
            recovery_status = f"linked existing open follow-up PR #{existing_pr.number} (`{target_branch}`)"
        elif dry_run:
            if has_dedicated_pr_create_token:
                recovery_status = (
                    f"dry-run: would push recovery commit to `{target_branch}` and open draft PR targeting `{base_branch}`"
                )
            else:
                follow_up_compare_url = build_compare_url(repo, base_branch, clean_branch)
                comment_follow_up_branch = None
                pr_creation_skipped = True
                recovery_status = (
                    f"dry-run: would post compare link and cherry-pick recovery comment on PR #{pr_number} "
                    f"(no dedicated PR_CREATE_TOKEN; {follow_up_compare_url})"
                )
        elif not has_dedicated_pr_create_token:
            comment_follow_up_branch = None
            follow_up_compare_url = build_compare_url(repo, base_branch, clean_branch)
            pr_creation_skipped = True
            recovery_status = (
                f"skipped draft PR creation (no dedicated PR_CREATE_TOKEN); "
                f"posting compare link and cherry-pick comment for `{clean_branch}` ({follow_up_compare_url})"
            )
        else:
            existing_ref_sha = fetch_ref_sha_via_rest(repo, target_branch, token=token, api_url=api_url)
            pushed_new_recovery_branch = existing_ref_sha is None
            if pushed_new_recovery_branch:
                recovery_sha = create_recovery_commit(
                    base_ref=base_ref,
                    merged_tree_oid=tree_eval.merged_tree_oid,
                    pr_number=pr_number,
                    source_branch=clean_branch,
                    pushed_sha=pushed_sha,
                    cwd=cwd,
                )
                push_recovery_branch(remote, recovery_sha, target_branch, token=token, cwd=cwd)
            try:
                follow_up_pr_number, follow_up_pr_url = create_draft_pull_request(
                    repo,
                    head=target_branch,
                    base=base_branch,
                    title=f"Follow-up: recover post-merge commits from PR #{pr_number}",
                    body=build_recovery_pr_body(
                        pr_number=pr_number,
                        source_branch=clean_branch,
                        pushed_sha=pushed_sha,
                        base_branch=base_branch,
                        actor=actor,
                    ),
                    token=dedicated_pr_create_token,
                    api_url=api_url,
                )
            except PruneError as exc:
                if exc.http_status != 403:
                    raise
                pr_creation_blocked_reason = str(exc)
                single_line_reason = " ".join(pr_creation_blocked_reason.split())
                # Never roll back a remote ref by name: another actor may have
                # pushed unique work since its creation. Retain both copies.
                follow_up_compare_url = build_compare_url(repo, base_branch, target_branch)
                print(
                    f"::warning title=Draft recovery PR blocked on {clean_branch}::"
                    f"Preserved recovery branch '{target_branch}' for PR #{pr_number}, "
                    f"but draft PR creation was blocked (HTTP 403): {single_line_reason}. "
                    f"Open a follow-up PR manually at {follow_up_compare_url}"
                )
                recovery_status = (
                    f"preserved recovery branch `{target_branch}`, but draft PR auto-creation is disabled by "
                    f"repository Actions permissions (HTTP 403; open manually: {follow_up_compare_url})"
                )
            else:
                recovery_status = f"opened draft follow-up PR #{follow_up_pr_number} (`{target_branch}`)"

        comment_status = "dry-run (comment not posted)"
        if not dry_run:
            posted = post_post_merge_warning_comment(
                repo,
                pr_number,
                clean_branch,
                pushed_sha,
                actor=actor,
                base_branch=base_branch,
                follow_up_pr_number=follow_up_pr_number,
                follow_up_pr_url=follow_up_pr_url,
                follow_up_branch=comment_follow_up_branch,
                follow_up_compare_url=follow_up_compare_url,
                pr_creation_blocked_reason=pr_creation_blocked_reason,
                pr_creation_skipped=pr_creation_skipped,
                tree_eval=tree_eval,
                token=token,
                api_url=api_url,
            )
            comment_status = (
                f"posted recovery link comment on PR #{pr_number}"
                if posted
                else f"recovery comment already posted on PR #{pr_number}"
            )

        print(f"[post-merge-push-guard] {decision.reason}; {recovery_status}; {comment_status}.")
        _append_step_summary(
            summary_file,
            [
                "### Post-Merge Push Guard Recovery" + (" (Dry-Run)" if dry_run else ""),
                "",
                f"- **Branch:** `{clean_branch}`",
                f"- **Pushed Commit SHA:** `{pushed_sha}`",
                f"- **Previously Merged PR:** `#{pr_number}` (merged head SHA `{decision.pr.head_sha}`)",
                f"- **Tree Check:** `clean` ({tree_eval.detail})",
                f"- **Follow-up Branch:** `{target_branch}`",
                f"- **Recovery Status:** {recovery_status}",
                f"- **Comment Status:** {comment_status}",
            ],
        )
        return 0

    # Conflict or git evaluation error: fail closed, preserve branch, and post warning comment.
    conflict_suffix = (
        " Diff conflicts with main; manual rebase/cherry-pick required."
        if tree_eval.is_conflict
        else " Branch left intact; open a follow-up PR from main."
    )
    print(
        f"::warning title=Post-merge push on {clean_branch}::"
        f"Commit {pushed_sha} was pushed to '{clean_branch}' after PR #{pr_number} was already merged."
        f"{conflict_suffix}"
    )

    comment_status = "dry-run (comment not posted)"
    if not dry_run:
        posted = post_post_merge_warning_comment(
            repo,
            pr_number,
            clean_branch,
            pushed_sha,
            actor=actor,
            tree_eval=tree_eval,
            token=token,
            api_url=api_url,
        )
        comment_status = f"posted warning comment on PR #{pr_number}" if posted else f"warning already posted on PR #{pr_number}"

    print(f"[post-merge-push-guard] {decision.reason}; merge_status={tree_eval.status}; {comment_status}.")
    _append_step_summary(
        summary_file,
        [
            "### Post-Merge Push Guard Warning",
            "",
            f"- **Branch:** `{clean_branch}`",
            f"- **Pushed Commit SHA:** `{pushed_sha}`",
            f"- **Previously Merged PR:** `#{pr_number}` (merged head SHA `{decision.pr.head_sha}`)",
            f"- **Tree Check:** `{tree_eval.status}` ({tree_eval.detail})",
            f"- **Comment Status:** {comment_status}",
            "- **Action Taken:** Branch left intact (no commits deleted or rewritten). Manual rebase/cherry-pick into a follow-up PR from `origin/main` is required.",
        ],
    )
    return 0


def recover_clean_post_merge_from_report(
    report_path: Path,
    *,
    repo: str,
    max_recoveries: int = DEFAULT_MAX_POST_MERGE_RECOVERIES,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    token: str | None = None,
    pr_create_token: str | None = None,
    api_url: str = GITHUB_API_URL,
    dry_run: bool = False,
    cwd: Path | None = None,
    summary_file: Path | None = None,
) -> int:
    """Process a bounded batch of clean `skipped_post_merge_commits` entries from a reconciliation JSON report."""
    try:
        payload = json.loads(report_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise PruneError(f"unable to read --recover-from-report '{report_path}': {exc}") from exc

    raw_items = payload.get("skipped_post_merge_commits", []) if isinstance(payload, Mapping) else []
    if not isinstance(raw_items, list):
        raise PruneError(f"invalid skipped_post_merge_commits list in '{report_path}'.")

    clean_by_branch: dict[str, Mapping[str, Any]] = {}
    for item in raw_items:
        if not isinstance(item, Mapping):
            continue
        if item.get("merge_status") != "clean":
            continue
        branch = item.get("branch")
        sha = item.get("sha")
        if isinstance(branch, str) and branch.strip() and isinstance(sha, str) and sha.strip():
            clean_by_branch.setdefault(branch.strip(), item)

    ordered = sorted(
        clean_by_branch.values(),
        key=lambda item: (item.get("pr_number") or 0, str(item.get("branch") or "")),
    )
    if not ordered or max_recoveries == 0:
        print("[branch-hygiene-recovery] No clean post-merge branches eligible for recovery.")
        return 0

    selected = ordered[:max_recoveries]
    skipped_over_limit = len(ordered) - len(selected)
    processed = 0
    failed = 0
    for item in selected:
        branch = str(item["branch"]).strip()
        sha = str(item["sha"]).strip()
        try:
            rc = handle_post_merge_push(
                repo=repo,
                branch=branch,
                pushed_sha=sha,
                deleted=False,
                remote=remote,
                base_branch=base_branch,
                extra_protected=extra_protected,
                token=token,
                pr_create_token=pr_create_token,
                api_url=api_url,
                dry_run=dry_run,
                fetch_for_tree_check=False,
                cwd=cwd,
                summary_file=summary_file,
            )
            if rc != 0:
                failed += 1
            else:
                processed += 1
        except PruneError as exc:
            failed += 1
            print(
                f"[branch-hygiene-recovery] Error recovering '{branch}' ({sha}): {exc}",
                file=sys.stderr,
            )

    suffix = f" ({skipped_over_limit} deferred by --max-recoveries={max_recoveries})" if skipped_over_limit else ""
    print(
        f"[branch-hygiene-recovery] Processed {processed}/{len(selected)} clean post-merge branch(es)"
        f" (failed={failed}){suffix}."
    )
    return 1 if failed > 0 else 0


def build_reconciliation_report_dict(
    report: ReconciliationReport,
    *,
    remote: str = DEFAULT_REMOTE,
    base_branch: str = DEFAULT_BASE_BRANCH,
    dry_run: bool = False,
    deleted_by_reason: Mapping[str, int] | None = None,
) -> dict[str, Any]:
    """Serialize reconciliation results (no-op counts and triage entries) for workflow summaries."""
    eligible_by_reason: dict[str, int] = {}
    for cand in report.eligible:
        eligible_by_reason[cand.reason] = eligible_by_reason.get(cand.reason, 0) + 1

    def _serialize_decision(d: BranchDecision) -> dict[str, Any]:
        pr_num = d.pr.number if d.pr else None
        status = d.tree_eval.status if d.tree_eval else "unknown"
        follow_up = follow_up_branch_name(pr_num) if pr_num is not None else f"follow-up/{d.branch}"
        recovery_cmd = (
            f"git fetch {remote} && git checkout -b {follow_up} {remote}/{base_branch} && git cherry-pick {d.sha}"
        )
        return {
            "branch": d.branch,
            "sha": d.sha,
            "pr_number": pr_num,
            "pr_head_sha": d.pr.head_sha if d.pr else "",
            "merge_status": status,
            "reason": d.reason,
            "commits_behind": d.commits_behind,
            "recovery_cmd": recovery_cmd,
        }

    return {
        "dry_run": dry_run,
        "eligible_total": len(report.eligible),
        "eligible_by_reason": eligible_by_reason,
        "deleted_by_reason": dict(deleted_by_reason or {}),
        "skipped_open_pr": len(report.skipped_open_pr),
        "skipped_below_threshold": len(report.skipped_below_threshold),
        "skipped_post_merge_commits": [_serialize_decision(d) for d in report.skipped_post_merge_commits],
        "skipped_sha_mismatch": [_serialize_decision(d) for d in report.skipped_sha_mismatch],
        "preserved_prless": [_serialize_decision(d) for d in report.preserved_prless],
    }


def render_hygiene_triage_markdown(
    merged_report: Mapping[str, Any] | None,
    stale_report: Mapping[str, Any] | None = None,
    *,
    dry_run: bool = False,
    pr_create_token_configured: bool | None = None,
) -> list[str]:
    """Render structured Markdown counts and triage tables for ``Branch Hygiene`` step summaries."""
    lines: list[str] = []
    m = merged_report or {}
    counts_key = "eligible_by_reason" if dry_run else "deleted_by_reason"
    counts = m.get(counts_key, {}) if isinstance(m.get(counts_key), Mapping) else {}
    s = stale_report or {}
    stale_counts = s.get(counts_key, {}) if isinstance(s.get(counts_key), Mapping) else {}
    post_merge_noop_count = int(counts.get("delete_post_merge_noop", 0))
    closed_pr_noop_count = int(counts.get("delete_closed_pr_noop", 0))
    orphan_follow_up_noop_count = int(counts.get("delete_orphan_follow_up_noop", 0))
    orphan_follow_up_stale_count = int(counts.get("delete_orphan_follow_up_stale", 0))
    conflict_expired_count = int(counts.get("delete_post_merge_conflict_expired", 0))
    clean_expired_count = int(counts.get("delete_post_merge_clean_expired", 0))
    closed_sha_mismatch_expired_count = int(counts.get("delete_closed_sha_mismatch_expired", 0))
    closed_unmerged_expired_count = int(counts.get("delete_closed_unmerged_expired", 0))
    stale_prless_expired_count = int(stale_counts.get("delete_stale_prless", 0)) + int(
        counts.get("delete_stale_prless", 0)
    )
    noop_label = "Eligible" if dry_run else "Deleted"

    # Merge and deduplicate preserved branches across merged and stale reports by branch name.
    post_merge_by_branch: dict[str, Mapping[str, Any]] = {}
    sha_mismatch_by_branch: dict[str, Mapping[str, Any]] = {}
    prless_by_branch: dict[str, Mapping[str, Any]] = {}
    for rep in (merged_report, stale_report):
        if not isinstance(rep, Mapping):
            continue
        for item in rep.get("skipped_post_merge_commits", ()):
            if isinstance(item, Mapping) and isinstance(item.get("branch"), str):
                post_merge_by_branch.setdefault(item["branch"], item)
        for item in rep.get("skipped_sha_mismatch", ()):
            if isinstance(item, Mapping) and isinstance(item.get("branch"), str):
                sha_mismatch_by_branch.setdefault(item["branch"], item)
        for item in rep.get("preserved_prless", ()):
            if isinstance(item, Mapping) and isinstance(item.get("branch"), str):
                prless_by_branch.setdefault(item["branch"], item)

    clean_post_merge = [
        item for item in post_merge_by_branch.values() if item.get("merge_status") == "clean"
    ]
    conflicting_post_merge = [
        item for item in post_merge_by_branch.values() if item.get("merge_status") != "clean"
    ]
    sha_mismatch_items = list(sha_mismatch_by_branch.values())

    summary_bullets = [
        "#### Post-Merge & Closed-PR No-Op Pruning",
        "",
        f"- **{noop_label} post-merge no-op branches (`delete_post_merge_noop`):** `{post_merge_noop_count}`",
        f"- **{noop_label} closed-PR no-op branches (`delete_closed_pr_noop`):** `{closed_pr_noop_count}`",
        f"- **{noop_label} orphan follow-up no-op branches (`delete_orphan_follow_up_noop`):** `{orphan_follow_up_noop_count}`",
        f"- **{noop_label} orphan follow-up stale branches (`delete_orphan_follow_up_stale`):** `{orphan_follow_up_stale_count}`",
        f"- **{noop_label} expired conflicting post-merge branches (`delete_post_merge_conflict_expired`):** `{conflict_expired_count}`",
        f"- **{noop_label} expired clean post-merge branches (`delete_post_merge_clean_expired`):** `{clean_expired_count}`",
        f"- **{noop_label} expired closed-PR SHA-mismatch branches (`delete_closed_sha_mismatch_expired`):** `{closed_sha_mismatch_expired_count}`",
        f"- **{noop_label} expired closed-unmerged branches (`delete_closed_unmerged_expired`):** `{closed_unmerged_expired_count}`",
        f"- **{noop_label} expired stale PR-less branches (`delete_stale_prless`):** `{stale_prless_expired_count}`",
        f"- **Preserved cleanly recoverable post-merge branches:** `{len(clean_post_merge)}`",
        f"- **Preserved conflicting / manual-rebase post-merge branches:** `{len(conflicting_post_merge)}`",
        f"- **Preserved closed-PR SHA-mismatch / unmerged branches:** `{len(sha_mismatch_items)}`",
        f"- **Preserved PR-less branches:** `{len(prless_by_branch)}`",
    ]
    if pr_create_token_configured is not None:
        token_state = (
            "configured (automatic draft follow-up PR recovery enabled)"
            if pr_create_token_configured
            else "not configured (compare-link recovery comment + grace-window expiry active)"
        )
        summary_bullets.append(f"- **`PR_AUTOMATION_TOKEN` (`PR_CREATE_TOKEN`):** `{token_state}`")
    lines.extend(summary_bullets)

    def _append_table(heading: str, items: Sequence[Mapping[str, Any]]) -> None:
        lines.extend(["", f"##### {heading} ({len(items)})", ""])
        if not items:
            lines.append("None.")
            return
        lines.extend(
            [
                "| PR | Branch | Head SHA | Commits Behind `main` | Status | Recovery Command |",
                "| --- | --- | --- | ---: | --- | --- |",
            ]
        )
        for item in sorted(items, key=lambda x: (x.get("pr_number") or 0, str(x.get("branch") or ""))):
            pr_num = item.get("pr_number")
            pr_col = f"#{pr_num}" if pr_num is not None else "—"
            br = str(item.get("branch") or "")
            sha = str(item.get("sha") or "")
            behind = item.get("commits_behind")
            behind_col = str(behind) if behind is not None else "—"
            status = str(item.get("merge_status") or "unknown")
            cmd = str(item.get("recovery_cmd") or "")
            lines.append(f"| {pr_col} | `{br}` | `{sha}` | {behind_col} | `{status}` | `{cmd}` |")

    _append_table("Cleanly Recoverable Post-Merge Branches", clean_post_merge)
    _append_table("Conflicting / Manual-Rebase Post-Merge Branches", conflicting_post_merge)
    _append_table("Closed-PR SHA-Mismatch Branches", sha_mismatch_items)
    _append_table("Preserved PR-less Branches", list(prless_by_branch.values()))
    return lines


def format_prefix_display(remote: str, prefixes: Sequence[str]) -> str:
    if len(prefixes) == 1:
        return f"{remote}/{prefixes[0]}*"
    return ", ".join(f"{remote}/{p}*" for p in prefixes)


def _parse_bool_arg(value: str) -> bool:
    lowered = value.strip().lower()
    if lowered in ("1", "true", "yes"):
        return True
    if lowered in ("0", "false", "no", ""):
        return False
    raise argparse.ArgumentTypeError(f"invalid boolean value: {value!r}")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="prune_merged_branches",
        description=(
            "Idempotently reconcile merged/closed or stale PR-less remote branches, "
            "or handle GitHub pull_request closed / post-merge push events."
        ),
    )
    parser.add_argument("--remote", default=DEFAULT_REMOTE, help="Git remote name (default: origin).")
    parser.add_argument("--base", default=DEFAULT_BASE_BRANCH, help="Base branch name (default: main).")
    parser.add_argument(
        "--prefix",
        action="append",
        default=None,
        help=(
            "Branch prefix to filter (default: stitch/). May be repeated (e.g. "
            "--prefix stitch/ --prefix fix/); pass --prefix '' to match all non-protected branches."
        ),
    )
    parser.add_argument(
        "--protect",
        action="append",
        default=[],
        help="Additional branch name to protect from deletion (may be repeated).",
    )
    parser.add_argument("--fetch", action="store_true", help="Run 'git fetch --prune --no-tags <remote>' first.")
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="List eligible branches (and SHAs) without deleting anything or posting comments.",
    )
    parser.add_argument(
        "--prune-stale-without-pr",
        action="store_true",
        help=(
            "Opt-in mode: target unmerged remote branches with no open PR (and no post-merge commits) "
            "that are at least --min-commits-behind commits behind <remote>/<base>."
        ),
    )
    parser.add_argument(
        "--min-commits-behind",
        type=int,
        default=DEFAULT_MIN_COMMITS_BEHIND,
        help=f"Minimum commits behind <remote>/<base> for stale pruning (default: {DEFAULT_MIN_COMMITS_BEHIND}).",
    )
    parser.add_argument(
        "--max-age-days",
        type=int,
        default=None,
        help=(
            "Optional maximum branch age in days based on Git committer timestamp "
            f"(default: {DEFAULT_STALE_PRLESS_MAX_AGE_DAYS} for PR-less stitch/* branches, "
            f"{DEFAULT_CONFLICT_POST_MERGE_MAX_AGE_DAYS} for conflicting/clean post-merge and "
            "closed-PR SHA-mismatch branches)."
        ),
    )
    parser.add_argument(
        "--clean-grace-days",
        type=int,
        default=DEFAULT_CLEAN_POST_MERGE_GRACE_DAYS,
        help=(
            "Minimum age in days of an idempotent compare-link recovery comment before a clean "
            f"post-merge branch can expire (default: {DEFAULT_CLEAN_POST_MERGE_GRACE_DAYS})."
        ),
    )
    parser.add_argument(
        "--clean-severe-drift-commits",
        type=int,
        default=DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS,
        help=(
            "Commits behind <remote>/<base> at which a clean post-merge branch with an existing "
            "recovery comment expires immediately when --archive-ref-prefix is configured "
            f"(default: {DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS})."
        ),
    )
    parser.add_argument(
        "--closed-sha-mismatch-max-age-days",
        type=int,
        default=None,
        help=(
            "Optional maximum age in days for closed-PR SHA-mismatch branches before expiry "
            f"(default: {DEFAULT_CLOSED_SHA_MISMATCH_MAX_AGE_DAYS})."
        ),
    )
    parser.add_argument(
        "--orphan-severe-drift-commits",
        type=int,
        default=DEFAULT_ORPHAN_SEVERE_DRIFT_COMMITS,
        help=(
            "Commits behind <remote>/<base> at which PR-less or closed-unmerged orphan branches "
            "qualify for severe-drift archive-backed expiry once --orphan-min-age-days is met "
            f"(default: {DEFAULT_ORPHAN_SEVERE_DRIFT_COMMITS})."
        ),
    )
    parser.add_argument(
        "--orphan-min-age-days",
        type=float,
        default=DEFAULT_ORPHAN_MIN_AGE_DAYS,
        help=(
            "Minimum branch age in days (safety floor) before drift-aware archive-backed expiry "
            "applies to PR-less or closed-unmerged orphan branches "
            f"(default: {DEFAULT_ORPHAN_MIN_AGE_DAYS:g})."
        ),
    )
    parser.add_argument(
        "--orphan-severe-drift-min-age-days",
        type=float,
        default=None,
        help=(
            "Optional shorter minimum branch age in days for severe-drift (>= --orphan-severe-drift-commits) "
            "archive-backed expiry of PR-less or closed-unmerged orphan branches "
            f"(default: min(--orphan-min-age-days, {DEFAULT_ORPHAN_SEVERE_DRIFT_MIN_AGE_DAYS:g}))."
        ),
    )
    parser.add_argument(
        "--archive-ref-prefix",
        default="",
        help=(
            "Optional prefix for lightweight archive refs (e.g. 'refs/archives/post-merge/' or "
            "'refs/archives/') pushed before deleting expired branches (defaults to "
            "'refs/archives/<category>/' when archive-backed expiry runs)."
        ),
    )
    parser.add_argument(
        "--repo",
        default=None,
        help="GitHub repository in 'owner/repo' format (inferred from --remote URL if omitted).",
    )
    parser.add_argument(
        "--open-pr-branches-file",
        type=Path,
        default=None,
        help="Optional path to a JSON array or newline-delimited list of open PR head branch names.",
    )
    parser.add_argument(
        "--closed-prs-file",
        type=Path,
        default=None,
        help="Optional path to a JSON array or branch->PR-list object of closed/merged PR metadata.",
    )
    # Event-driven modes for .github/workflows/pr-branch-cleanup.yml
    parser.add_argument(
        "--handle-pr-close",
        action="store_true",
        help="Event mode: evaluate a closed pull request and delete its head branch when safe.",
    )
    parser.add_argument("--pr-number", type=int, default=None, help="Pull request number (for --handle-pr-close).")
    parser.add_argument("--head-ref", default="", help="Pull request head branch name (for --handle-pr-close).")
    parser.add_argument("--head-sha", default="", help="Pull request head commit SHA (for --handle-pr-close).")
    parser.add_argument(
        "--head-repo",
        default="",
        help="Pull request head repository full_name (for --handle-pr-close).",
    )
    parser.add_argument(
        "--pr-merged",
        type=_parse_bool_arg,
        default=False,
        help="Whether the closed pull request was merged ('true'/'false', for --handle-pr-close).",
    )
    parser.add_argument(
        "--handle-post-merge-push",
        action="store_true",
        help="Event mode: warn when a push lands on an already-merged PR branch with no open PR.",
    )
    parser.add_argument("--branch", default="", help="Pushed branch name (for --handle-post-merge-push).")
    parser.add_argument("--sha", default="", help="Pushed commit SHA (for --handle-post-merge-push).")
    parser.add_argument(
        "--deleted",
        type=_parse_bool_arg,
        default=False,
        help="Whether the push event deleted the ref ('true'/'false', for --handle-post-merge-push).",
    )
    parser.add_argument("--actor", default="", help="GitHub actor for warning comment/summary.")
    parser.add_argument(
        "--summary-file",
        type=Path,
        default=None,
        help="Optional path to append Markdown summary output (e.g. GITHUB_STEP_SUMMARY).",
    )
    parser.add_argument(
        "--report-json",
        type=Path,
        default=None,
        help="Optional path to write structured JSON reconciliation and triage output.",
    )
    parser.add_argument(
        "--recover-from-report",
        type=Path,
        default=None,
        help="Batch recovery mode: process clean skipped_post_merge_commits entries from a --report-json file.",
    )
    parser.add_argument(
        "--max-recoveries",
        type=int,
        default=DEFAULT_MAX_POST_MERGE_RECOVERIES,
        help=f"Maximum clean post-merge branches to recover per --recover-from-report run (default: {DEFAULT_MAX_POST_MERGE_RECOVERIES}).",
    )
    # Manual automated-draft staleness preview; old expiry flag remains a safe alias.
    parser.add_argument(
        "--preview-stale-drafts",
        "--expire-stale-drafts",
        dest="expire_stale_drafts",
        action="store_true",
        help="Report stale conflicting/drifted automated drafts for manual review; never mutate PRs or refs.",
    )
    parser.add_argument(
        "--draft-prefix",
        action="append",
        default=None,
        help=(
            "Automated branch prefix allowlist for --preview-stale-drafts (may be repeated; "
            f"default: {', '.join(DEFAULT_DRAFT_EXPIRY_PREFIXES)}). Empty prefix is disallowed."
        ),
    )
    parser.add_argument(
        "--draft-ttl-days",
        type=float,
        default=DEFAULT_DRAFT_EXPIRY_TTL_DAYS,
        help=f"Minimum inactivity age in days before an automated draft PR is eligible for human review (default: {DEFAULT_DRAFT_EXPIRY_TTL_DAYS}).",
    )
    parser.add_argument(
        "--draft-max-candidates",
        "--draft-max-closures",
        dest="draft_max_candidates",
        type=int,
        default=DEFAULT_DRAFT_PREVIEW_MAX_CANDIDATES,
        help=f"Maximum draft review candidates listed (default: {DEFAULT_DRAFT_PREVIEW_MAX_CANDIDATES}).",
    )
    parser.add_argument(
        "--open-prs-file",
        type=Path,
        default=None,
        help="Optional path to a JSON array of open PR metadata (for offline --preview-stale-drafts or --expire-stale-automated-prs runs/tests).",
    )
    parser.add_argument(
        "--expire-stale-automated-prs",
        action="store_true",
        help=(
            "Opt-in fail-closed two-step expiry pass for stale conflicting/drifted non-draft automated PRs "
            f"(default prefixes: {', '.join(DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES)})."
        ),
    )
    parser.add_argument(
        "--automated-pr-prefix",
        action="append",
        default=None,
        help=(
            "Automated branch prefix allowlist for --expire-stale-automated-prs (may be repeated; "
            f"default: {', '.join(DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES)}). Empty prefix is disallowed."
        ),
    )
    parser.add_argument(
        "--automated-pr-ttl-days",
        type=float,
        default=DEFAULT_AUTOMATED_PR_EXPIRY_TTL_DAYS,
        help=(
            "Minimum head-commit age in days before a stale non-draft automated PR is eligible for expiry "
            f"(default: {DEFAULT_AUTOMATED_PR_EXPIRY_TTL_DAYS})."
        ),
    )
    parser.add_argument(
        "--automated-pr-grace-hours",
        type=float,
        default=DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS,
        help=(
            "Minimum grace period in hours after warning comment before closing a stale non-draft automated PR "
            f"(default: {DEFAULT_AUTOMATED_PR_EXPIRY_GRACE_HOURS:g})."
        ),
    )
    parser.add_argument(
        "--automated-pr-max-closures",
        type=int,
        default=DEFAULT_AUTOMATED_PR_EXPIRY_MAX_CLOSURES,
        help=(
            "Maximum stale non-draft automated PRs to close (or warn) per run "
            f"(default: {DEFAULT_AUTOMATED_PR_EXPIRY_MAX_CLOSURES})."
        ),
    )
    parser.add_argument(
        "--automated-pr-severe-drift-commits",
        type=int,
        default=DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS,
        help=(
            "Commits behind <remote>/<base> at which a non-draft automated PR qualifies for severe-drift fast-track expiry "
            f"(default: {DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS})."
        ),
    )
    parser.add_argument(
        "--automated-pr-severe-drift-ttl-days",
        type=float,
        default=DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS,
        help=(
            "Minimum head-commit age in days before a severely drifted non-draft automated PR qualifies for fast-track expiry "
            f"(default: {DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS:g})."
        ),
    )
    parser.add_argument(
        "--automated-pr-severe-drift-grace-hours",
        type=float,
        default=DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS,
        help=(
            "Minimum grace period in hours after warning comment before closing a severely drifted non-draft automated PR "
            f"(default: {DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS:g})."
        ),
    )
    parser.add_argument(
        "--prune-archive-refs",
        action="store_true",
        help=(
            "Opt-in bounded TTL pruning pass for archive refs under refs/archives/* and legacy "
            "refs/tags/archive/* older than --archive-ref-ttl-days (never touches release tags)."
        ),
    )
    parser.add_argument(
        "--archive-ref-ttl-days",
        type=float,
        default=DEFAULT_ARCHIVE_REF_TTL_DAYS,
        help=(
            "Minimum commit age in days before archive refs under refs/archives/* or legacy "
            f"refs/tags/archive/* expire (default: {DEFAULT_ARCHIVE_REF_TTL_DAYS:g})."
        ),
    )
    parser.add_argument(
        "--archive-ref-max-deletions",
        type=int,
        default=DEFAULT_ARCHIVE_REF_MAX_DELETIONS,
        help=(
            "Maximum expired archive refs to delete per --prune-archive-refs run "
            f"(default: {DEFAULT_ARCHIVE_REF_MAX_DELETIONS})."
        ),
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    extra_protected = frozenset(args.protect)
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    pr_create_token = (os.environ.get("PR_CREATE_TOKEN") or "").strip() or None

    active_modes = sum(
        bool(flag)
        for flag in (
            args.handle_pr_close,
            args.handle_post_merge_push,
            args.recover_from_report is not None,
            args.expire_stale_drafts,
            args.expire_stale_automated_prs,
            args.prune_archive_refs,
        )
    )
    if active_modes > 1 or (
        (args.expire_stale_drafts or args.expire_stale_automated_prs or args.prune_archive_refs)
        and args.prune_stale_without_pr
    ):
        print(
            "prune_merged_branches error: --handle-pr-close, --handle-post-merge-push, --recover-from-report, --expire-stale-drafts, --expire-stale-automated-prs, --prune-archive-refs, and --prune-stale-without-pr are mutually exclusive.",
            file=sys.stderr,
        )
        return 2

    if args.prune_archive_refs:
        if not math.isfinite(args.archive_ref_ttl_days) or args.archive_ref_ttl_days < 0:
            print(
                "prune_merged_branches error: --archive-ref-ttl-days must be finite and non-negative.",
                file=sys.stderr,
            )
            return 2
        if args.archive_ref_max_deletions < 0:
            print(
                "prune_merged_branches error: --archive-ref-max-deletions must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        try:
            return run_archive_ref_pruning(
                remote=args.remote,
                ttl_days=args.archive_ref_ttl_days,
                max_deletions=args.archive_ref_max_deletions,
                dry_run=args.dry_run,
                report_json=args.report_json,
                token=token,
            )
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 1

    if args.expire_stale_automated_prs:
        if args.min_commits_behind < 0:
            print(
                "prune_merged_branches error: --min-commits-behind must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        if not math.isfinite(args.automated_pr_ttl_days) or args.automated_pr_ttl_days < 0:
            print(
                "prune_merged_branches error: --automated-pr-ttl-days must be finite and non-negative.",
                file=sys.stderr,
            )
            return 2
        if not math.isfinite(args.automated_pr_grace_hours) or args.automated_pr_grace_hours < 0:
            print(
                "prune_merged_branches error: --automated-pr-grace-hours must be finite and non-negative.",
                file=sys.stderr,
            )
            return 2
        if args.automated_pr_max_closures < 0:
            print(
                "prune_merged_branches error: --automated-pr-max-closures must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        if args.automated_pr_severe_drift_commits < 0:
            print(
                "prune_merged_branches error: --automated-pr-severe-drift-commits must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        if (
            not math.isfinite(args.automated_pr_severe_drift_ttl_days)
            or args.automated_pr_severe_drift_ttl_days < 0
        ):
            print(
                "prune_merged_branches error: --automated-pr-severe-drift-ttl-days must be finite and non-negative.",
                file=sys.stderr,
            )
            return 2
        if (
            not math.isfinite(args.automated_pr_severe_drift_grace_hours)
            or args.automated_pr_severe_drift_grace_hours < 0
        ):
            print(
                "prune_merged_branches error: --automated-pr-severe-drift-grace-hours must be finite and non-negative.",
                file=sys.stderr,
            )
            return 2
        automated_prefixes = (
            tuple(args.automated_pr_prefix)
            if args.automated_pr_prefix is not None
            else DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES
        )
        try:
            validate_automated_pr_prefixes(automated_prefixes)
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 2
        if args.fetch:
            fetch_proc = run_git(["fetch", "--prune", "--no-tags", args.remote])
            if fetch_proc.returncode != 0:
                print(
                    f"prune_merged_branches error: git fetch --prune --no-tags '{args.remote}' failed: "
                    f"{fetch_proc.stderr.strip()}",
                    file=sys.stderr,
                )
                return 1
        base_ref = f"{args.remote}/{args.base}"
        if run_git(["rev-parse", "--verify", base_ref]).returncode != 0:
            print(f"prune_merged_branches error: base ref '{base_ref}' not found.", file=sys.stderr)
            return 1
        try:
            return run_automated_pr_expiry(
                repo=args.repo,
                remote=args.remote,
                base_branch=args.base,
                automated_prefixes=automated_prefixes,
                extra_protected=extra_protected,
                min_commits_behind=args.min_commits_behind,
                ttl_days=args.automated_pr_ttl_days,
                grace_hours=args.automated_pr_grace_hours,
                severe_drift_commits=args.automated_pr_severe_drift_commits,
                severe_drift_ttl_days=args.automated_pr_severe_drift_ttl_days,
                severe_drift_grace_hours=args.automated_pr_severe_drift_grace_hours,
                max_closures=args.automated_pr_max_closures,
                archive_ref_prefix=args.archive_ref_prefix,
                open_prs_file=args.open_prs_file,
                report_json=args.report_json,
                token=token,
                dry_run=args.dry_run,
            )
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 1

    if args.expire_stale_drafts:
        if args.min_commits_behind < 0:
            print(
                "prune_merged_branches error: --min-commits-behind must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        if not math.isfinite(args.draft_ttl_days) or args.draft_ttl_days < 0:
            print(
                "prune_merged_branches error: --draft-ttl-days must be finite and non-negative.",
                file=sys.stderr,
            )
            return 2
        if args.draft_max_candidates < 0:
            print(
                "prune_merged_branches error: --draft-max-candidates must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        draft_prefixes = (
            tuple(args.draft_prefix)
            if args.draft_prefix is not None
            else DEFAULT_DRAFT_EXPIRY_PREFIXES
        )
        try:
            validate_automated_draft_prefixes(draft_prefixes)
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 2
        if args.fetch:
            fetch_proc = run_git(["fetch", "--prune", "--no-tags", args.remote])
            if fetch_proc.returncode != 0:
                print(
                    f"prune_merged_branches error: git fetch --prune --no-tags '{args.remote}' failed: "
                    f"{fetch_proc.stderr.strip()}",
                    file=sys.stderr,
                )
                return 1
        base_ref = f"{args.remote}/{args.base}"
        if run_git(["rev-parse", "--verify", base_ref]).returncode != 0:
            print(f"prune_merged_branches error: base ref '{base_ref}' not found.", file=sys.stderr)
            return 1
        try:
            return run_draft_expiry(
                repo=args.repo,
                remote=args.remote,
                base_branch=args.base,
                automated_prefixes=draft_prefixes,
                extra_protected=extra_protected,
                min_commits_behind=args.min_commits_behind,
                ttl_days=args.draft_ttl_days,
                max_candidates=args.draft_max_candidates,
                open_prs_file=args.open_prs_file,
                report_json=args.report_json,
                token=token,
                dry_run=args.dry_run,
            )
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 1

    if args.handle_pr_close:
        if not args.repo or args.pr_number is None or not args.head_ref or not args.head_sha:
            print(
                "prune_merged_branches error: --handle-pr-close requires --repo, --pr-number, --head-ref, and --head-sha.",
                file=sys.stderr,
            )
            return 2
        try:
            return handle_pr_close(
                repo=args.repo,
                pr_number=args.pr_number,
                head_ref=args.head_ref,
                head_sha=args.head_sha,
                head_repo=args.head_repo or None,
                base_branch=args.base,
                pr_merged=args.pr_merged,
                extra_protected=extra_protected,
                token=token,
                dry_run=args.dry_run,
                summary_file=args.summary_file,
            )
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 1

    if args.handle_post_merge_push:
        if not args.repo or not args.branch:
            print(
                "prune_merged_branches error: --handle-post-merge-push requires --repo and --branch.",
                file=sys.stderr,
            )
            return 2
        try:
            return handle_post_merge_push(
                repo=args.repo,
                branch=args.branch,
                pushed_sha=args.sha,
                deleted=args.deleted,
                actor=args.actor or None,
                remote=args.remote,
                base_branch=args.base,
                extra_protected=extra_protected,
                token=token,
                pr_create_token=pr_create_token,
                dry_run=args.dry_run,
                fetch_for_tree_check=args.fetch,
                summary_file=args.summary_file,
            )
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 1

    if args.recover_from_report is not None:
        if args.max_recoveries < 0:
            print(
                "prune_merged_branches error: --max-recoveries must be a non-negative integer.",
                file=sys.stderr,
            )
            return 2
        resolved_repo = args.repo or infer_github_repo(args.remote)
        if not resolved_repo:
            print(
                "prune_merged_branches error: --recover-from-report requires --repo or an inferable GitHub remote.",
                file=sys.stderr,
            )
            return 2
        try:
            return recover_clean_post_merge_from_report(
                args.recover_from_report,
                repo=resolved_repo,
                max_recoveries=args.max_recoveries,
                remote=args.remote,
                base_branch=args.base,
                extra_protected=extra_protected,
                token=token,
                pr_create_token=pr_create_token,
                dry_run=args.dry_run,
                summary_file=args.summary_file,
            )
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 1

    if args.min_commits_behind < 0:
        print(
            "prune_merged_branches error: --min-commits-behind must be a non-negative integer.",
            file=sys.stderr,
        )
        return 2
    if args.max_age_days is not None and args.max_age_days < 0:
        print(
            "prune_merged_branches error: --max-age-days must be a non-negative integer.",
            file=sys.stderr,
        )
        return 2
    if args.clean_grace_days < 0:
        print(
            "prune_merged_branches error: --clean-grace-days must be a non-negative integer.",
            file=sys.stderr,
        )
        return 2
    if args.clean_severe_drift_commits < 0:
        print(
            "prune_merged_branches error: --clean-severe-drift-commits must be a non-negative integer.",
            file=sys.stderr,
        )
        return 2
    if args.closed_sha_mismatch_max_age_days is not None and args.closed_sha_mismatch_max_age_days < 0:
        print(
            "prune_merged_branches error: --closed-sha-mismatch-max-age-days must be a non-negative integer.",
            file=sys.stderr,
        )
        return 2
    if args.orphan_severe_drift_commits < 0:
        print(
            "prune_merged_branches error: --orphan-severe-drift-commits must be a non-negative integer.",
            file=sys.stderr,
        )
        return 2
    if not math.isfinite(args.orphan_min_age_days) or args.orphan_min_age_days < 0:
        print(
            "prune_merged_branches error: --orphan-min-age-days must be finite and non-negative.",
            file=sys.stderr,
        )
        return 2
    if args.orphan_severe_drift_min_age_days is not None and (
        not math.isfinite(args.orphan_severe_drift_min_age_days) or args.orphan_severe_drift_min_age_days < 0
    ):
        print(
            "prune_merged_branches error: --orphan-severe-drift-min-age-days must be finite and non-negative.",
            file=sys.stderr,
        )
        return 2
    archive_ref_prefix = (args.archive_ref_prefix or "").strip()
    if archive_ref_prefix:
        try:
            normalize_archive_ref("probe", archive_ref_prefix)
        except PruneError as exc:
            print(f"prune_merged_branches error: {exc}", file=sys.stderr)
            return 2

    prefixes: tuple[str, ...] = tuple(args.prefix) if args.prefix is not None else (DEFAULT_PREFIX,)

    if args.fetch:
        fetch_proc = run_git(["fetch", "--prune", "--no-tags", args.remote])
        if fetch_proc.returncode != 0:
            print(
                f"prune_merged_branches error: git fetch --prune --no-tags '{args.remote}' failed: "
                f"{fetch_proc.stderr.strip()}",
                file=sys.stderr,
            )
            return 1

    base_ref = f"{args.remote}/{args.base}"
    if run_git(["rev-parse", "--verify", base_ref]).returncode != 0:
        print(f"prune_merged_branches error: base ref '{base_ref}' not found.", file=sys.stderr)
        return 1

    try:
        evaluated_base_sha = resolve_ref_sha(base_ref)
        open_pr_branches = resolve_open_pr_branches(
            remote=args.remote,
            repo=args.repo,
            open_pr_branches_file=args.open_pr_branches_file,
        )
        resolved_repo = args.repo or infer_github_repo(args.remote)
        closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None = None
        closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None = None
        if args.closed_prs_file is not None:
            closed_prs_by_branch = load_closed_prs_from_file(args.closed_prs_file, args.remote)
        elif args.open_pr_branches_file is None:
            if resolved_repo:
                closed_pr_fetcher = lambda b: fetch_closed_prs_for_branch(resolved_repo, b, token=token)

        recovery_comment_fetcher: Callable[[int, str, str], RecoveryCommentInfo] | None = None
        if resolved_repo and not args.prune_stale_without_pr:
            recovery_comment_fetcher = lambda pr_num, br, sha: find_post_merge_warning_comment(
                resolved_repo,
                pr_num,
                br,
                sha,
                token=token,
            )

        has_dedicated_pr_create_token = _has_dedicated_pr_create_token(token, pr_create_token)
        effective_archive_ref_prefix = archive_ref_prefix if not has_dedicated_pr_create_token else ""

        report = collect_reconciliation_candidates(
            remote=args.remote,
            base_branch=args.base,
            prefixes=prefixes,
            open_pr_branches=open_pr_branches,
            extra_protected=extra_protected,
            stale_mode=args.prune_stale_without_pr,
            min_commits_behind=args.min_commits_behind,
            max_age_days=args.max_age_days,
            clean_grace_days=args.clean_grace_days,
            clean_severe_drift_commits=args.clean_severe_drift_commits,
            archive_ref_prefix=effective_archive_ref_prefix,
            closed_sha_mismatch_max_age_days=args.closed_sha_mismatch_max_age_days,
            orphan_severe_drift_commits=args.orphan_severe_drift_commits,
            orphan_min_age_days=args.orphan_min_age_days,
            orphan_severe_drift_min_age_days=args.orphan_severe_drift_min_age_days,
            closed_prs_by_branch=closed_prs_by_branch,
            closed_pr_fetcher=closed_pr_fetcher,
            recovery_comment_fetcher=recovery_comment_fetcher,
        )
        candidates = report.eligible
        skipped_open_pr = report.skipped_open_pr
        skipped_post_merge = report.skipped_post_merge_commits
        skipped_sha_mismatch = report.skipped_sha_mismatch
        skipped_below_threshold = report.skipped_below_threshold
        kind = "stale unmerged PR-less" if args.prune_stale_without_pr else "merged"
    except PruneError as exc:
        print(f"prune_merged_branches error: {exc}", file=sys.stderr)
        return 1

    prefix_display = format_prefix_display(args.remote, prefixes)

    if args.prune_stale_without_pr:
        print(
            f"[prune_merged_branches] Stale-branch audit against '{base_ref}' "
            f"(min_commits_behind={args.min_commits_behind}, "
            f"orphan_severe_drift_commits={args.orphan_severe_drift_commits}, "
            f"orphan_min_age_days={args.orphan_min_age_days:g}, "
            f"skipped_open_pr={len(skipped_open_pr)}, "
            f"skipped_post_merge_commits={len(skipped_post_merge)}, "
            f"skipped_sha_mismatch={len(skipped_sha_mismatch)}, "
            f"skipped_below_threshold={len(skipped_below_threshold)})."
        )
    elif skipped_open_pr or skipped_post_merge or skipped_sha_mismatch:
        print(
            f"[prune_merged_branches] Merged-branch audit against '{base_ref}' "
            f"(skipped_open_pr={len(skipped_open_pr)}, "
            f"skipped_post_merge_commits={len(skipped_post_merge)}, "
            f"skipped_sha_mismatch={len(skipped_sha_mismatch)})."
        )

    def _write_report_json(deleted_by_reason: Mapping[str, int] | None = None) -> None:
        if args.report_json is None:
            return
        args.report_json.parent.mkdir(parents=True, exist_ok=True)
        payload = build_reconciliation_report_dict(
            report,
            remote=args.remote,
            base_branch=args.base,
            dry_run=args.dry_run,
            deleted_by_reason=deleted_by_reason,
        )
        args.report_json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    for decision in skipped_post_merge:
        pr_label = f"PR #{decision.pr.number}" if decision.pr else "merged PR"
        extra_bits: list[str] = []
        if decision.tree_eval is not None:
            extra_bits.append(f"merge_status={decision.tree_eval.status}")
        if decision.commits_behind is not None:
            extra_bits.append(f"behind={decision.commits_behind}")
        extra_suffix = f"; {'; '.join(extra_bits)}" if extra_bits else ""
        print(
            f"[prune_merged_branches] Preserving {args.remote}/{decision.branch} "
            f"(sha={decision.sha}; post-merge commits beyond {pr_label}{extra_suffix}; open a follow-up PR)."
        )
    for decision in skipped_sha_mismatch:
        pr_label = f"PR #{decision.pr.number}" if decision.pr else "closed PR"
        extra_bits = []
        if decision.tree_eval is not None:
            extra_bits.append(f"merge_status={decision.tree_eval.status}")
        if decision.commits_behind is not None:
            extra_bits.append(f"behind={decision.commits_behind}")
        extra_suffix = f"; {'; '.join(extra_bits)}" if extra_bits else ""
        print(
            f"[prune_merged_branches] Preserving {args.remote}/{decision.branch} "
            f"(sha={decision.sha}; {decision.reason}{extra_suffix})."
        )

    for decision in report.preserved_prless:
        print(f"[prune_merged_branches] Preserving {args.remote}/{decision.branch} (sha={decision.sha}; behind={decision.commits_behind}; {decision.reason}).")

    if not candidates:
        _write_report_json({})
        print(f"[prune_merged_branches] No {kind} remote branches matching '{prefix_display}' found.")
        return 0

    has_dedicated_pr_create_token = _has_dedicated_pr_create_token(token, pr_create_token)

    if args.dry_run:
        _write_report_json({})
        print(
            f"[prune_merged_branches] Dry-run: {len(candidates)} {kind} branch(es) "
            f"eligible for deletion on '{args.remote}':"
        )
        for cand in candidates:
            details = [f"sha={cand.sha}"]
            if cand.commits_behind is not None:
                details.append(f"behind={cand.commits_behind}")
            if cand.age_days is not None:
                details.append(f"age_days={cand.age_days:.1f}")
            if cand.reason and cand.reason not in ("git-merged", "stale-prless"):
                details.append(f"reason={cand.reason}")
            if cand.pr_number is not None:
                details.append(f"pr=#{cand.pr_number}")
            if cand.reason in ARCHIVE_BACKED_EXPIRY_REASONS:
                resolved_prefix = resolve_archive_prefix_for_reason(cand.reason, archive_ref_prefix)
                details.append(f"archive_ref={normalize_archive_ref(cand.branch, resolved_prefix)}")
            print(f"  {args.remote}/{cand.branch} ({', '.join(details)})")
        return 0

    deleted = 0
    failed = 0
    deleted_by_reason: dict[str, int] = {}
    initial_base_sha = evaluated_base_sha
    for cand in candidates:
        details = [f"sha={cand.sha}"]
        if cand.commits_behind is not None:
            details.append(f"behind={cand.commits_behind}")
        if cand.age_days is not None:
            details.append(f"age_days={cand.age_days:.1f}")
        if cand.reason and cand.reason not in ("git-merged", "stale-prless"):
            details.append(f"reason={cand.reason}")
        if cand.pr_number is not None:
            details.append(f"pr=#{cand.pr_number}")

        is_archive_backed = cand.reason in ARCHIVE_BACKED_EXPIRY_REASONS
        if cand.reason not in NOOP_DELETE_REASONS and not is_archive_backed:
            failed += 1
            print(f"prune_merged_branches error: no integration proof for {args.remote}/{cand.branch}; preserving", file=sys.stderr)
            continue

        print(f"[prune_merged_branches] Deleting {args.remote}/{cand.branch} ({', '.join(details)})...")

        if args.open_pr_branches_file is None:
            try:
                if cand.branch in resolve_open_pr_branches(remote=args.remote, repo=resolved_repo, open_pr_branches_file=None):
                    print(f"[prune_merged_branches] Preserving {args.remote}/{cand.branch}: now referenced by an open PR.")
                    continue
            except PruneError as exc:
                failed += 1
                print(f"prune_merged_branches error: fresh open PR check failed: {exc}", file=sys.stderr)
                continue
        # Ensure proofs from the fetched base still apply. Allow verified monotonic
        # fast-forward advances of refs/heads/<base> (fetching once and checking
        # git merge-base --is-ancestor), but fail closed on non-FF rewrites or
        # unreachable bases.
        base_ok, current_base_sha, base_advanced = verify_or_advance_base_sha(
            args.remote,
            args.base,
            evaluated_base_sha,
        )
        if not base_ok:
            failed += 1
            print(f"prune_merged_branches error: base changed or unavailable; preserving {args.remote}/{cand.branch}", file=sys.stderr)
            continue
        if base_advanced:
            print(
                f"[prune_merged_branches] Base '{args.remote}/{args.base}' fast-forwarded "
                f"from {evaluated_base_sha} to {current_base_sha}; continuing with monotonic base."
            )
            evaluated_base_sha = current_base_sha

        if cand.reason in TREE_NOOP_DELETE_REASONS and evaluated_base_sha != initial_base_sha:
            recheck = evaluate_tree_equivalence(evaluated_base_sha, cand.sha)
            if not recheck.is_noop:
                if recheck.status == "error":
                    failed += 1
                    print(
                        f"prune_merged_branches error: merge-tree re-evaluation failed against refreshed base "
                        f"{evaluated_base_sha} for {args.remote}/{cand.branch} ({recheck.detail}); preserving",
                        file=sys.stderr,
                    )
                else:
                    print(
                        f"[prune_merged_branches] Preserving {args.remote}/{cand.branch}: "
                        f"no longer a tree-level no-op against refreshed base {evaluated_base_sha} "
                        f"(status={recheck.status})."
                    )
                continue

        archive_ref: str | None = None
        if is_archive_backed:
            resolved_prefix = resolve_archive_prefix_for_reason(cand.reason, archive_ref_prefix)
            try:
                archive_ref = create_archive_ref(
                    args.remote,
                    cand.branch,
                    cand.sha,
                    resolved_prefix,
                    token=token,
                )
            except PruneError as exc:
                failed += 1
                print(
                    f"prune_merged_branches error: archive ref creation failed for {args.remote}/{cand.branch}; "
                    f"preserving remote branch: {exc}",
                    file=sys.stderr,
                )
                continue
            if not verify_archive_ref(args.remote, archive_ref, cand.sha, token=token):
                failed += 1
                print(
                    f"prune_merged_branches error: archive ref '{archive_ref}' verification failed for "
                    f"{args.remote}/{cand.branch} (expected sha={cand.sha}); preserving remote branch.",
                    file=sys.stderr,
                )
                continue
            print(
                f"[prune_merged_branches] Created archive ref '{archive_ref}' on '{args.remote}' "
                f"(sha={cand.sha})."
            )

        # An archive/recovery comment must never authorize deleting a newer push.
        ref = f"refs/heads/{cand.branch}"
        push_proc = run_git(["push", f"--force-with-lease={ref}:{cand.sha}", args.remote, f":{ref}"])
        if push_proc.returncode == 0:
            deleted += 1
            deleted_by_reason[cand.reason] = deleted_by_reason.get(cand.reason, 0) + 1
            reason_bit = f"; reason={cand.reason}" if cand.reason and cand.reason not in ("git-merged", "stale-prless") else ""
            archive_bit = f"; archive_ref={archive_ref}" if archive_ref else ""
            print(
                f"[prune_merged_branches] Deleted {args.remote}/{cand.branch} "
                f"(sha={cand.sha}{reason_bit}{archive_bit}; recover with: git push {args.remote} {cand.sha}:refs/heads/{cand.branch})"
            )
        else:
            combined_output = f"{push_proc.stderr}\n{push_proc.stdout}"
            absent = "remote ref does not exist" in combined_output.lower()
            if "stale info" in combined_output.lower():
                # A lease rejection can mean missing OR newly pushed. Only a
                # confirmed missing ref is benign; otherwise fail closed.
                probe = run_git(["ls-remote", "--exit-code", "--heads", args.remote, ref])
                absent = probe.returncode == 2
            if absent:
                print(
                    f"prune_merged_branches warning: failed to delete {args.remote}/{cand.branch} "
                    "(remote ref does not exist; may already be deleted).",
                    file=sys.stderr,
                )
            else:
                failed += 1
                detail = push_proc.stderr.strip() or push_proc.stdout.strip()
                if detail:
                    print(
                        f"prune_merged_branches error: failed to delete {args.remote}/{cand.branch} "
                        f"(exit {push_proc.returncode}): {detail}",
                        file=sys.stderr,
                    )
                else:
                    print(
                        f"prune_merged_branches error: failed to delete {args.remote}/{cand.branch} "
                        f"(exit {push_proc.returncode}).",
                        file=sys.stderr,
                    )

    _write_report_json(deleted_by_reason)
    print(
        f"[prune_merged_branches] Deleted {deleted}/{len(candidates)} {kind} branch(es) on '{args.remote}'."
    )
    return 1 if failed > 0 else 0


if __name__ == "__main__":
    raise SystemExit(main())
