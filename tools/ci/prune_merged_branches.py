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
an already-merged PR, and are at least ``--min-commits-behind`` commits behind
``<remote>/<base>`` (default: 500).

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
      [--closed-prs-file PATH] [--fetch] [--dry-run]
  ./tools/ci/prune_merged_branches.py --prune-stale-without-pr
      [--min-commits-behind 500] [--prefix ''] [--repo owner/repo]
      [--open-pr-branches-file PATH] [--closed-prs-file PATH] [--dry-run]
  ./tools/ci/prune_merged_branches.py --handle-pr-close --repo owner/repo
      --pr-number 123 --head-ref branch --head-sha <sha> --head-repo owner/repo
  ./tools/ci/prune_merged_branches.py --handle-post-merge-push --repo owner/repo
      --branch branch --sha <sha>
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

DEFAULT_REMOTE = "origin"
DEFAULT_BASE_BRANCH = "main"
DEFAULT_PREFIX = "stitch/"
DEFAULT_MIN_COMMITS_BEHIND = 500
GITHUB_API_URL = "https://api.github.com"
ZERO_SHA = "0" * 40
POST_MERGE_GUARD_MARKER_PREFIX = "post-merge-push-guard"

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


@dataclass(frozen=True)
class BranchDecision:
    action: str
    reason: str
    branch: str
    sha: str = ""
    pr: PullRequestInfo | None = None


@dataclass(frozen=True)
class BranchCandidate:
    branch: str
    sha: str
    commits_behind: int | None = None
    reason: str = "git-merged"
    pr_number: int | None = None


class PruneError(RuntimeError):
    """Raised on fatal configuration, git, or GitHub API errors."""


def run_git(args: Sequence[str], cwd: Path | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=cwd,
        capture_output=True,
        text=True,
        check=False,
    )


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
    merged_at = pr.get("merged_at") if isinstance(pr.get("merged_at"), str) else None
    merged_flag = bool(pr.get("merged")) or bool(merged_at)
    state = pr.get("state") if isinstance(pr.get("state"), str) else "closed"
    closed_at = pr.get("closed_at") if isinstance(pr.get("closed_at"), str) else None
    updated_at = pr.get("updated_at") if isinstance(pr.get("updated_at"), str) else None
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
            action="delete_merged_pr",
            reason=f"PR #{pr_number} was merged and remote ref matches head SHA {pr_head_sha}",
            branch=branch,
            sha=current_ref_sha,
            pr=pr_info,
        )
    return BranchDecision(
        action="delete_closed_pr",
        reason=f"PR #{pr_number} was closed and remote ref matches head SHA {pr_head_sha}",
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
) -> BranchDecision:
    """Shared classifier for daily reconciliation across merged, closed-PR, post-merge, and stale branches."""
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

    ordered_closed = _sort_prs_most_recent(closed_prs)
    if ordered_closed:
        latest_pr = ordered_closed[0]
        if latest_pr.merged:
            if current_sha == latest_pr.head_sha:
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
                    reason=f"branch '{branch}' matches merged PR #{latest_pr.number} head SHA {latest_pr.head_sha}",
                    branch=branch,
                    sha=current_sha,
                    pr=latest_pr,
                )
            return BranchDecision(
                action="skip_post_merge_commits",
                reason=(
                    f"branch '{branch}' has post-merge commit {current_sha} beyond merged PR #{latest_pr.number} "
                    f"(merged head SHA {latest_pr.head_sha}); preserving branch"
                ),
                branch=branch,
                sha=current_sha,
                pr=latest_pr,
            )

        # Most recent closed PR was closed without merging.
        if current_sha == latest_pr.head_sha:
            if stale_mode:
                return BranchDecision(
                    action="skip_handled_by_pr_reconciliation",
                    reason=(
                        f"branch '{branch}' matches closed PR #{latest_pr.number} "
                        "(handled by merged/closed PR reconciliation)"
                    ),
                    branch=branch,
                    sha=current_sha,
                    pr=latest_pr,
                )
            return BranchDecision(
                action="delete_closed_pr",
                reason=f"branch '{branch}' matches closed PR #{latest_pr.number} head SHA {latest_pr.head_sha}",
                branch=branch,
                sha=current_sha,
                pr=latest_pr,
            )

        # Branch moved past its latest closed-unmerged PR. If any earlier PR was merged, flag post-merge commits.
        earlier_merged = [pr for pr in ordered_closed if pr.merged]
        if earlier_merged:
            return BranchDecision(
                action="skip_post_merge_commits",
                reason=(
                    f"branch '{branch}' moved to {current_sha} after merged PR #{earlier_merged[0].number}; "
                    "preserving unmerged post-merge commits"
                ),
                branch=branch,
                sha=current_sha,
                pr=earlier_merged[0],
            )
        return BranchDecision(
            action="skip_sha_mismatch",
            reason=(
                f"branch '{branch}' moved to {current_sha} after closed PR #{latest_pr.number} "
                f"(head SHA {latest_pr.head_sha}); preserving newer commits"
            ),
            branch=branch,
            sha=current_sha,
            pr=latest_pr,
        )

    # No open or closed PRs exist for this unmerged branch.
    if stale_mode:
        if commits_behind is not None and commits_behind >= min_commits_behind:
            return BranchDecision(
                action="delete_stale_prless",
                reason=(
                    f"PR-less branch '{branch}' is {commits_behind} commits behind '{base_branch}' "
                    f"(>= {min_commits_behind})"
                ),
                branch=branch,
                sha=current_sha,
            )
        return BranchDecision(
            action="skip_below_threshold",
            reason=(
                f"PR-less branch '{branch}' is {commits_behind} commits behind '{base_branch}' "
                f"(< {min_commits_behind})"
            ),
            branch=branch,
            sha=current_sha,
        )

    return BranchDecision(
        action="skip_unmerged_no_pr",
        reason=f"branch '{branch}' is unmerged and has no closed/merged PR",
        branch=branch,
        sha=current_sha,
    )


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
        raise PruneError(f"GitHub API HTTP {exc.code} during {context}: {detail}") from exc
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


def build_post_merge_warning_comment(
    *,
    branch: str,
    pushed_sha: str,
    pr_number: int,
    actor: str | None = None,
) -> str:
    marker = f"<!-- {POST_MERGE_GUARD_MARKER_PREFIX}:{branch}:{pushed_sha} -->"
    actor_line = f"- **Pushed by:** `@{actor}`\n" if actor else ""
    return (
        f"{marker}\n"
        f"### Post-merge push detected on `{branch}`\n\n"
        f"A new commit was pushed to `{branch}` after PR #{pr_number} was already merged, "
        "and there is currently no open pull request for this branch.\n\n"
        f"- **Branch:** `{branch}`\n"
        f"- **Commit SHA:** `{pushed_sha}`\n"
        f"{actor_line}"
        "- **Action taken:** Branch left intact (no commits were deleted or rewritten) and protected from daily automatic pruning.\n\n"
        "Commits pushed to an already-merged branch are **not** automatically merged into `main`. "
        "To land this change, please open a follow-up pull request from a fresh branch based on `main`:\n\n"
        "```sh\n"
        "git fetch origin\n"
        f"git checkout -b follow-up-pr-{pr_number} origin/main\n"
        f"git cherry-pick {pushed_sha}\n"
        f"git push -u origin follow-up-pr-{pr_number}\n"
        "```\n"
    )


def post_post_merge_warning_comment(
    repo: str,
    pr_number: int,
    branch: str,
    pushed_sha: str,
    *,
    actor: str | None = None,
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
) -> bool:
    """Post an idempotent warning comment on `pr_number`. Returns True if a new comment was posted."""
    marker = f"<!-- {POST_MERGE_GUARD_MARKER_PREFIX}:{branch}:{pushed_sha} -->"
    comments_url = f"{api_url.rstrip('/')}/repos/{repo}/issues/{pr_number}/comments?per_page=100"
    _, existing = _github_api_request(
        "GET",
        comments_url,
        token=token,
        context=f"checking existing comments on '{repo}' PR #{pr_number}",
    )
    if isinstance(existing, list):
        for comment in existing:
            if isinstance(comment, dict) and isinstance(comment.get("body"), str):
                if marker in comment["body"]:
                    return False

    body = build_post_merge_warning_comment(
        branch=branch,
        pushed_sha=pushed_sha,
        pr_number=pr_number,
        actor=actor,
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
                head = item.get("head")
                if isinstance(head, dict) and isinstance(head.get("ref"), str) and head["ref"].strip():
                    branches.add(head["ref"].strip())
                elif isinstance(item.get("headRefName"), str) and item["headRefName"].strip():
                    branches.add(item["headRefName"].strip())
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
        head = pr.get("head")
        if isinstance(head, dict):
            ref = head.get("ref")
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
    closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None = None,
    closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None = None,
    cwd: Path | None = None,
) -> ReconciliationReport:
    """Classify remote branches for daily reconciliation (merged/closed PRs or stale PR-less)."""
    base_ref = f"{remote}/{base_branch}"
    eligible: list[BranchCandidate] = []
    skipped_open_pr: list[str] = []
    skipped_post_merge_commits: list[BranchDecision] = []
    skipped_sha_mismatch: list[BranchDecision] = []
    skipped_below_threshold: list[tuple[str, int]] = []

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

        # When PR history is available, also reconcile squash-merged and closed-unmerged PRs
        # among unmerged branches while preserving any branch with post-merge commits.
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
                sha = resolve_ref_sha(f"{remote}/{branch}", cwd=cwd)
                closed_prs = _resolve_closed_prs_for_branch(branch, closed_prs_by_branch, closed_pr_fetcher)
                decision = classify_reconciliation_branch(
                    branch=branch,
                    current_sha=sha,
                    is_git_merged=False,
                    open_pr_branches=open_pr_branches,
                    closed_prs=closed_prs,
                    base_branch=base_branch,
                    extra_protected=extra_protected,
                    stale_mode=False,
                )
                if decision.action in ("delete_merged_pr", "delete_closed_pr"):
                    eligible.append(
                        BranchCandidate(
                            branch=branch,
                            sha=sha,
                            reason=decision.action,
                            pr_number=decision.pr.number if decision.pr else None,
                        )
                    )
                elif decision.action == "skip_post_merge_commits":
                    skipped_post_merge_commits.append(decision)
                elif decision.action == "skip_sha_mismatch":
                    skipped_sha_mismatch.append(decision)

        return ReconciliationReport(
            eligible=eligible,
            skipped_open_pr=skipped_open_pr,
            skipped_post_merge_commits=skipped_post_merge_commits,
            skipped_sha_mismatch=skipped_sha_mismatch,
            skipped_below_threshold=skipped_below_threshold,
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
        )
        if decision.action == "delete_stale_prless":
            eligible.append(
                BranchCandidate(
                    branch=branch,
                    sha=sha,
                    commits_behind=behind,
                    reason="stale-prless",
                )
            )
        elif decision.action == "skip_post_merge_commits":
            skipped_post_merge_commits.append(decision)
        elif decision.action == "skip_sha_mismatch":
            skipped_sha_mismatch.append(decision)
        elif decision.action == "skip_below_threshold":
            skipped_below_threshold.append((branch, behind))

    return ReconciliationReport(
        eligible=eligible,
        skipped_open_pr=skipped_open_pr,
        skipped_post_merge_commits=skipped_post_merge_commits,
        skipped_sha_mismatch=skipped_sha_mismatch,
        skipped_below_threshold=skipped_below_threshold,
    )


def collect_merged_candidates(
    remote: str,
    base_branch: str,
    prefixes: Sequence[str],
    open_pr_branches: set[str] | frozenset[str] = frozenset(),
    extra_protected: frozenset[str] = frozenset(),
    closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None = None,
    closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None = None,
    cwd: Path | None = None,
) -> tuple[list[BranchCandidate], list[str]]:
    """Return ``(eligible, skipped_open_pr)`` for merged/closed PR branches."""
    report = collect_reconciliation_candidates(
        remote=remote,
        base_branch=base_branch,
        prefixes=prefixes,
        open_pr_branches=open_pr_branches,
        extra_protected=extra_protected,
        stale_mode=False,
        closed_prs_by_branch=closed_prs_by_branch,
        closed_pr_fetcher=closed_pr_fetcher,
        cwd=cwd,
    )
    return report.eligible, report.skipped_open_pr


def collect_stale_unmerged_candidates(
    remote: str,
    base_branch: str,
    prefixes: Sequence[str],
    min_commits_behind: int,
    open_pr_branches: set[str],
    extra_protected: frozenset[str] = frozenset(),
    closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None = None,
    closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None = None,
    cwd: Path | None = None,
) -> tuple[list[BranchCandidate], list[str], list[tuple[str, int]]]:
    """Return ``(eligible, skipped_open_pr, skipped_below_threshold)`` for stale PR-less branches."""
    report = collect_reconciliation_candidates(
        remote=remote,
        base_branch=base_branch,
        prefixes=prefixes,
        open_pr_branches=open_pr_branches,
        extra_protected=extra_protected,
        stale_mode=True,
        min_commits_behind=min_commits_behind,
        closed_prs_by_branch=closed_prs_by_branch,
        closed_pr_fetcher=closed_pr_fetcher,
        cwd=cwd,
    )
    return report.eligible, report.skipped_open_pr, report.skipped_below_threshold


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

    if decision.action not in ("delete_merged_pr", "delete_closed_pr"):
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

    recovery_cmd = f"git push origin {decision.sha}:refs/heads/{head_ref}"
    if dry_run:
        print(
            f"[pr-branch-cleanup] Dry-run: would delete origin/{head_ref} "
            f"(sha={decision.sha}; action={decision.action}; recover with: {recovery_cmd})"
        )
        _append_step_summary(
            summary_file,
            [
                "### PR Close Branch Cleanup (Dry-Run)",
                "",
                f"- **PR:** `#{pr_number}` (`{'merged' if pr_merged else 'closed'}`)",
                f"- **Branch:** `{head_ref}`",
                f"- **Action:** `{decision.action}` (dry-run)",
                f"- **Head SHA:** `{decision.sha}`",
            ],
        )
        return 0

    deleted = delete_ref_via_rest(repo, head_ref, token=token, api_url=api_url)
    if deleted:
        print(
            f"[pr-branch-cleanup] Deleted origin/{head_ref} "
            f"(sha={decision.sha}; action={decision.action}; recover with: {recovery_cmd})"
        )
        status_label = "deleted"
    else:
        print(
            f"[pr-branch-cleanup] Remote branch origin/{head_ref} was already deleted "
            f"(last known sha={decision.sha})."
        )
        status_label = "already_deleted"

    _append_step_summary(
        summary_file,
        [
            "### PR Close Branch Cleanup",
            "",
            f"- **PR:** `#{pr_number}` (`{'merged' if pr_merged else 'closed'}`)",
            f"- **Branch:** `{head_ref}`",
            f"- **Result:** `{status_label}` (`{decision.action}`)",
            f"- **Recovery SHA:** `{decision.sha}`",
            "",
            "```sh",
            recovery_cmd,
            "```",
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
    base_branch: str = DEFAULT_BASE_BRANCH,
    extra_protected: frozenset[str] = frozenset(),
    token: str | None = None,
    api_url: str = GITHUB_API_URL,
    dry_run: bool = False,
    summary_file: Path | None = None,
) -> int:
    """Handle `push` event: warn on already-merged PR branches without deleting commits."""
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
    print(
        f"::warning title=Post-merge push on {clean_branch}::"
        f"Commit {pushed_sha} was pushed to '{clean_branch}' after PR #{pr_number} was already merged. "
        "Branch left intact; open a follow-up PR from main."
    )

    comment_status = "dry-run (comment not posted)"
    if not dry_run:
        posted = post_post_merge_warning_comment(
            repo,
            pr_number,
            clean_branch,
            pushed_sha,
            actor=actor,
            token=token,
            api_url=api_url,
        )
        comment_status = f"posted warning comment on PR #{pr_number}" if posted else f"warning already posted on PR #{pr_number}"

    print(f"[post-merge-push-guard] {decision.reason}; {comment_status}.")
    _append_step_summary(
        summary_file,
        [
            "### Post-Merge Push Guard Warning",
            "",
            f"- **Branch:** `{clean_branch}`",
            f"- **Pushed Commit SHA:** `{pushed_sha}`",
            f"- **Previously Merged PR:** `#{pr_number}` (merged head SHA `{decision.pr.head_sha}`)",
            f"- **Comment Status:** {comment_status}",
            "- **Action Taken:** Branch left intact (no commits deleted or rewritten). Open a follow-up PR from `origin/main`.",
        ],
    )
    return 0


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
    parser.add_argument("--fetch", action="store_true", help="Run 'git fetch --prune <remote>' first.")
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
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    extra_protected = frozenset(args.protect)
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")

    if args.handle_pr_close and args.handle_post_merge_push:
        print(
            "prune_merged_branches error: --handle-pr-close and --handle-post-merge-push are mutually exclusive.",
            file=sys.stderr,
        )
        return 2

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
                base_branch=args.base,
                extra_protected=extra_protected,
                token=token,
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

    prefixes: tuple[str, ...] = tuple(args.prefix) if args.prefix is not None else (DEFAULT_PREFIX,)

    if args.fetch:
        fetch_proc = run_git(["fetch", "--prune", args.remote])
        if fetch_proc.returncode != 0:
            print(
                f"prune_merged_branches error: git fetch --prune '{args.remote}' failed: "
                f"{fetch_proc.stderr.strip()}",
                file=sys.stderr,
            )
            return 1

    base_ref = f"{args.remote}/{args.base}"
    if run_git(["rev-parse", "--verify", base_ref]).returncode != 0:
        print(f"prune_merged_branches error: base ref '{base_ref}' not found.", file=sys.stderr)
        return 1

    try:
        open_pr_branches = resolve_open_pr_branches(
            remote=args.remote,
            repo=args.repo,
            open_pr_branches_file=args.open_pr_branches_file,
        )
        closed_prs_by_branch: Mapping[str, Sequence[PullRequestInfo]] | None = None
        closed_pr_fetcher: Callable[[str], Sequence[PullRequestInfo]] | None = None
        if args.closed_prs_file is not None:
            closed_prs_by_branch = load_closed_prs_from_file(args.closed_prs_file, args.remote)
        elif args.open_pr_branches_file is None:
            resolved_repo = args.repo or infer_github_repo(args.remote)
            if resolved_repo:
                closed_pr_fetcher = lambda b: fetch_closed_prs_for_branch(resolved_repo, b, token=token)

        report = collect_reconciliation_candidates(
            remote=args.remote,
            base_branch=args.base,
            prefixes=prefixes,
            open_pr_branches=open_pr_branches,
            extra_protected=extra_protected,
            stale_mode=args.prune_stale_without_pr,
            min_commits_behind=args.min_commits_behind,
            closed_prs_by_branch=closed_prs_by_branch,
            closed_pr_fetcher=closed_pr_fetcher,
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

    for decision in skipped_post_merge:
        pr_label = f"PR #{decision.pr.number}" if decision.pr else "merged PR"
        print(
            f"[prune_merged_branches] Preserving {args.remote}/{decision.branch} "
            f"(sha={decision.sha}; post-merge commits beyond {pr_label}; open a follow-up PR)."
        )
    for decision in skipped_sha_mismatch:
        pr_label = f"PR #{decision.pr.number}" if decision.pr else "closed PR"
        print(
            f"[prune_merged_branches] Preserving {args.remote}/{decision.branch} "
            f"(sha={decision.sha}; newer commits beyond {pr_label})."
        )

    if not candidates:
        print(f"[prune_merged_branches] No {kind} remote branches matching '{prefix_display}' found.")
        return 0

    if args.dry_run:
        print(
            f"[prune_merged_branches] Dry-run: {len(candidates)} {kind} branch(es) "
            f"eligible for deletion on '{args.remote}':"
        )
        for cand in candidates:
            details = [f"sha={cand.sha}"]
            if cand.commits_behind is not None:
                details.append(f"behind={cand.commits_behind}")
            if cand.reason and cand.reason not in ("git-merged", "stale-prless"):
                details.append(f"reason={cand.reason}")
            if cand.pr_number is not None:
                details.append(f"pr=#{cand.pr_number}")
            print(f"  {args.remote}/{cand.branch} ({', '.join(details)})")
        return 0

    deleted = 0
    failed = 0
    for cand in candidates:
        details = [f"sha={cand.sha}"]
        if cand.commits_behind is not None:
            details.append(f"behind={cand.commits_behind}")
        if cand.pr_number is not None:
            details.append(f"pr=#{cand.pr_number}")
        print(f"[prune_merged_branches] Deleting {args.remote}/{cand.branch} ({', '.join(details)})...")

        push_proc = run_git(["push", args.remote, "--delete", cand.branch])
        if push_proc.returncode == 0:
            deleted += 1
            print(
                f"[prune_merged_branches] Deleted {args.remote}/{cand.branch} "
                f"(sha={cand.sha}; recover with: git push {args.remote} {cand.sha}:refs/heads/{cand.branch})"
            )
        else:
            combined_output = f"{push_proc.stderr}\n{push_proc.stdout}"
            if "remote ref does not exist" in combined_output.lower():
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

    print(
        f"[prune_merged_branches] Deleted {deleted}/{len(candidates)} {kind} branch(es) on '{args.remote}'."
    )
    return 1 if failed > 0 else 0


if __name__ == "__main__":
    raise SystemExit(main())
