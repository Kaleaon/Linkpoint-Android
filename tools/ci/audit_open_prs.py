#!/usr/bin/env python3
"""15-minute open pull request conflict triage and Merge Queue eligibility auditor.

Inspects open non-draft pull requests against ``origin/main`` (or the configured
base branch), classifies each PR as ``conflicting``, ``excluded``, ``waiting``,
or ``queue-eligible``, applies/removes managed labels idempotently, maintains at
most one bot triage comment per PR, performs guarded direct merges via GraphQL
``mergePullRequest`` (with head SHA pinning) for ``CLEAN`` ``queue-eligible``
PRs, enables GitHub auto-merge via GraphQL ``enablePullRequestAutoMerge`` for
eligible and eagerly-eligible pending clean PRs, and disables auto-merge via
``disablePullRequestAutoMerge`` when an auto-merge PR regresses.

Never rewrites Git history or pushes to any PR branch.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

COMMENT_MARKER = "<!-- linkpoint-pr-audit -->"
BRANCH_UPDATE_MARKER_PREFIX = "<!-- linkpoint-pr-audit-branch-update:"
_BRANCH_UPDATE_MARKER_RE = re.compile(
    r"<!--\s*linkpoint-pr-audit-branch-update:([^\s>@]+)(?:@([^\s>]+))?\s*-->"
)
DEPENDABOT_REBASE_MARKER_PREFIX = "<!-- linkpoint-pr-audit-dependabot-rebase:"
_DEPENDABOT_REBASE_MARKER_RE = re.compile(
    r"<!--\s*linkpoint-pr-audit-dependabot-rebase:([^\s>]+)\s*-->"
)
DEPENDABOT_REBASE_REJECTION_PHRASE = "only users with push access"

DEFAULT_BOT_AUTHOR_LOGINS: frozenset[str] = frozenset(
    {
        "github-actions",
        "github-actions[bot]",
    }
)
DEPENDABOT_AUTHOR_LOGINS: frozenset[str] = frozenset(
    {
        "dependabot",
        "dependabot[bot]",
    }
)
KNOWN_BOT_AUTHOR_LOGINS: frozenset[str] = frozenset(
    {
        "coderabbitai",
        "coderabbitai[bot]",
        "revyl",
        "revyl[bot]",
        "google-labs-stitch",
        "google-labs-stitch[bot]",
        "codecov",
        "codecov[bot]",
        "renovate",
        "renovate[bot]",
        "sonarcloud",
        "sonarcloud[bot]",
        "mergify",
        "mergify[bot]",
        "copilot",
        "copilot[bot]",
        "copilot-swe-agent",
        "copilot-swe-agent[bot]",
        "github-advanced-security",
        "github-advanced-security[bot]",
    }
)

LABEL_MERGE_CONFLICT = "merge-conflict"
LABEL_STALE_BRANCH = "stale-branch"
LABEL_AUTO_MERGE_EXCLUDED = "auto-merge-excluded"
LABEL_DUPLICATE_PR = "duplicate-pr"
AUTO_CLOSE_OPT_OUT_LABELS: frozenset[str] = frozenset(
    {
        "keep-open",
        "keep-draft",
        "do-not-close",
        "no-auto-close",
    }
)
AUTO_CLOSE_COMMENT_MARKER = "<!-- linkpoint-pr-audit-auto-closed -->"
DRAFT_MANAGED_LABELS: frozenset[str] = frozenset(
    {
        LABEL_MERGE_CONFLICT,
        LABEL_STALE_BRANCH,
    }
)

DUPLICATE_JACCARD_THRESHOLD = 0.70
AUTOMATED_DUPLICATE_JACCARD_THRESHOLD = 0.90
DUPLICATE_MIN_OVERLAPPING_FILES = 2
_STITCH_BRANCH_SLUG_RE = re.compile(
    r"^(?:refs/heads/)?stitch/([a-z0-9][a-z0-9._-]*?)-jm\d+-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
    re.IGNORECASE,
)
_DUPLICATE_TITLE_PREFIX_RE = re.compile(
    r"^(?:[\[(]\s*(?:wip|draft)\s*[\])]\s*|(?:wip|draft)\s*[:\-–—]\s*|wip\s+)",
    re.IGNORECASE,
)
_REPLACES_PR_SUFFIX_RE = re.compile(
    r"(?:\s*[\[(]\s*(?:replaces|supersedes)\s+#(\d+)\s*[\])]|\s*(?:[:\-–—]\s*|\s+)(?:replaces|supersedes)\s+#(\d+)|^(?:replaces|supersedes)\s+#(\d+))\s*$",
    re.IGNORECASE,
)
_CANONICAL_PR_COMMENT_RES: tuple[re.Pattern[str], ...] = (
    re.compile(r"-\s*\*\*Canonical PR\*\*:\s*#(\d+)", re.IGNORECASE),
    re.compile(r"duplicates?\s+canonical\s+PR\s+#(\d+)", re.IGNORECASE),
)
_ACTIVE_WORKFLOW_RUN_STATUSES: frozenset[str] = frozenset(
    {"queued", "in_progress", "waiting", "pending", "requested"}
)

MANAGED_LABELS: dict[str, dict[str, str]] = {
    LABEL_MERGE_CONFLICT: {
        "color": "b60205",
        "description": "Pull request has merge conflicts with main",
    },
    LABEL_STALE_BRANCH: {
        "color": "fbca04",
        "description": "Pull request branch is significantly behind main",
    },
    LABEL_AUTO_MERGE_EXCLUDED: {
        "color": "5319e7",
        "description": "Pull request is excluded from auto-merge and requires manual merge",
    },
    LABEL_DUPLICATE_PR: {
        "color": "cfd3d7",
        "description": "Pull request duplicates an open canonical pull request",
    },
}

DYNAMIC_WORKFLOW_PATH_PREFIX = "dynamic/"
DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD = 10
CUTOVER_RUNBOOK_PATH = "docs/CI-DEFAULT-SETUP-CUTOVER.md"
DRAIN_WORKFLOW_PATH = ".github/workflows/drain-dynamic-runs.yml"


@dataclass(frozen=True)
class DynamicQueueTelemetry:
    total_queued: int
    dynamic_queued: int
    total_in_progress: int
    dynamic_in_progress: int
    dynamic_queued_by_path: tuple[tuple[str, int], ...] = ()
    warning_threshold: int = DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD
    error: str | None = None
    sampled_queued: int | None = None
    sampled_in_progress: int | None = None

    @property
    def queued_truncated(self) -> bool:
        return (
            self.error is None
            and self.sampled_queued is not None
            and self.total_queued > self.sampled_queued
        )

    @property
    def in_progress_truncated(self) -> bool:
        return (
            self.error is None
            and self.sampled_in_progress is not None
            and self.total_in_progress > self.sampled_in_progress
        )

    @property
    def queue_saturated(self) -> bool:
        return self.error is None and self.dynamic_queued > self.warning_threshold

DEFAULT_REQUIRED_CHECKS: tuple[str, ...] = (
    "verify / Verify Gate",
    "opensim-live / OpenSim Live Gate",
)

DEFAULT_MERGE_METHOD = "MERGE"
PROTECTED_HEAD_BRANCHES: frozenset[str] = frozenset(
    {
        "main",
        "master",
        "HEAD",
        "stitch/pr-assets",
        "import-build",
        "tests-only",
    }
)
DEFAULT_STALE_THRESHOLD = 20
DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS = 6.0
DEFAULT_MAX_BRANCH_UPDATES_PER_RUN = 2
DEFAULT_DEPENDABOT_REBASE_COOLDOWN_HOURS = DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS
DEFAULT_MAX_DEPENDABOT_REBASES_PER_RUN = DEFAULT_MAX_BRANCH_UPDATES_PER_RUN
DEFAULT_MAX_UNKNOWN_MERGEABLE_RECHECKS = 15
DEFAULT_AUTO_RECOVER_STALLED_MAX_PER_RUN = 3
DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES = 15.0
MAX_PAGINATION_PAGES = 20
DEFAULT_MERGED_PR_LOOKUP_MAX_PAGES = 3

OPEN_PRS_GRAPHQL_QUERY = """
query($owner: String!, $name: String!, $baseRefName: String!, $cursor: String) {
  repository(owner: $owner, name: $name) {
    pullRequests(
      states: OPEN
      baseRefName: $baseRefName
      first: 50
      after: $cursor
      orderBy: { field: CREATED_AT, direction: ASC }
    ) {
      pageInfo {
        hasNextPage
        endCursor
      }
      nodes {
        id
        number
        title
        url
        updatedAt
        author {
          __typename
          login
        }
        isDraft
        isCrossRepository
        mergeable
        mergeStateStatus
        reviewDecision
        baseRefName
        baseRefOid
        headRefName
        headRefOid
        autoMergeRequest {
          enabledAt
          mergeMethod
        }
        mergeQueueEntry {
          position
          state
        }
        labels(first: 100) {
          nodes {
            name
          }
        }
        files(first: 100) {
          pageInfo {
            hasNextPage
            endCursor
          }
          nodes {
            path
          }
        }
        reviewThreads(first: 100) {
          pageInfo {
            hasNextPage
            endCursor
          }
          nodes {
            isResolved
            isOutdated
            comments(first: 20) {
              pageInfo {
                hasNextPage
              }
              nodes {
                author {
                  __typename
                  login
                }
              }
            }
          }
        }
        latestReviews(first: 100) {
          pageInfo {
            hasNextPage
            endCursor
          }
          nodes {
            state
            author {
              __typename
              login
            }
          }
        }
        comments(first: 100) {
          pageInfo {
            hasNextPage
            endCursor
          }
          nodes {
            id
            databaseId
            body
            createdAt
            author {
              __typename
              login
            }
          }
        }
        commits(last: 1) {
          nodes {
            commit {
              oid
              committedDate
              statusCheckRollup {
                contexts(first: 100) {
                  pageInfo {
                    hasNextPage
                    endCursor
                  }
                  nodes {
                    __typename
                    ... on CheckRun {
                      name
                      status
                      conclusion
                      startedAt
                      completedAt
                    }
                    ... on StatusContext {
                      context
                      state
                      createdAt
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
"""

PR_FILES_PAGE_QUERY = """
query($id: ID!, $cursor: String!) {
  node(id: $id) {
    ... on PullRequest {
      files(first: 100, after: $cursor) {
        pageInfo {
          hasNextPage
          endCursor
        }
        nodes {
          path
        }
      }
    }
  }
}
"""

PR_THREADS_PAGE_QUERY = """
query($id: ID!, $cursor: String!) {
  node(id: $id) {
    ... on PullRequest {
      reviewThreads(first: 100, after: $cursor) {
        pageInfo {
          hasNextPage
          endCursor
        }
        nodes {
          isResolved
          isOutdated
          comments(first: 20) {
            pageInfo {
              hasNextPage
            }
            nodes {
              author {
                __typename
                login
              }
            }
          }
        }
      }
    }
  }
}
"""

PR_COMMENTS_PAGE_QUERY = """
query($id: ID!, $cursor: String!) {
  node(id: $id) {
    ... on PullRequest {
      comments(first: 100, after: $cursor) {
        pageInfo {
          hasNextPage
          endCursor
        }
        nodes {
          id
          databaseId
          body
          createdAt
          author {
            __typename
            login
          }
        }
      }
    }
  }
}
"""

PR_LATEST_REVIEWS_PAGE_QUERY = """
query($id: ID!, $cursor: String!) {
  node(id: $id) {
    ... on PullRequest {
      latestReviews(first: 100, after: $cursor) {
        pageInfo {
          hasNextPage
          endCursor
        }
        nodes {
          state
          author {
            __typename
            login
          }
        }
      }
    }
  }
}
"""

PR_CHECK_CONTEXTS_PAGE_QUERY = """
query($id: ID!, $cursor: String!) {
  node(id: $id) {
    ... on PullRequest {
      commits(last: 1) {
        nodes {
          commit {
            oid
            statusCheckRollup {
              contexts(first: 100, after: $cursor) {
                pageInfo {
                  hasNextPage
                  endCursor
                }
                nodes {
                  __typename
                  ... on CheckRun {
                    name
                    status
                    conclusion
                    startedAt
                    completedAt
                  }
                  ... on StatusContext {
                    context
                    state
                    createdAt
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
"""

ENABLE_AUTO_MERGE_MUTATION = """
mutation($pullRequestId: ID!, $mergeMethod: PullRequestMergeMethod!) {
  enablePullRequestAutoMerge(
    input: { pullRequestId: $pullRequestId, mergeMethod: $mergeMethod }
  ) {
    pullRequest {
      number
      autoMergeRequest {
        enabledAt
        mergeMethod
      }
    }
  }
}
"""

DISABLE_AUTO_MERGE_MUTATION = """
mutation($pullRequestId: ID!) {
  disablePullRequestAutoMerge(
    input: { pullRequestId: $pullRequestId }
  ) {
    pullRequest {
      number
      autoMergeRequest {
        enabledAt
      }
    }
  }
}
"""

MERGE_PULL_REQUEST_MUTATION = """
mutation($pullRequestId: ID!, $mergeMethod: PullRequestMergeMethod!, $expectedHeadOid: GitObjectID!) {
  mergePullRequest(
    input: {
      pullRequestId: $pullRequestId
      mergeMethod: $mergeMethod
      expectedHeadOid: $expectedHeadOid
    }
  ) {
    pullRequest {
      number
      merged
      mergeCommit {
        oid
      }
    }
  }
}
"""

PR_MERGE_STATE_QUERY = """
query($owner: String!, $name: String!, $number: Int!) {
  repository(owner: $owner, name: $name) {
    pullRequest(number: $number) {
      number
      state
      merged
      mergedAt
      baseRefName
      headRefName
    }
  }
}
"""

RECENT_MERGED_PRS_GRAPHQL_QUERY = """
query($owner: String!, $name: String!, $baseRefName: String!, $cursor: String) {
  repository(owner: $owner, name: $name) {
    pullRequests(
      states: MERGED
      baseRefName: $baseRefName
      first: 100
      after: $cursor
      orderBy: { field: UPDATED_AT, direction: DESC }
    ) {
      pageInfo {
        hasNextPage
        endCursor
      }
      nodes {
        number
        title
        baseRefName
        headRefName
        merged
        mergedAt
      }
    }
  }
}
"""

PR_MERGEABILITY_QUERY = """
query($owner: String!, $name: String!, $number: Int!) {
  repository(owner: $owner, name: $name) {
    pullRequest(number: $number) {
      number
      mergeable
      mergeStateStatus
      headRefOid
    }
  }
}
"""

CLOSE_PULL_REQUEST_MUTATION = """
mutation($pullRequestId: ID!) {
  closePullRequest(
    input: { pullRequestId: $pullRequestId }
  ) {
    pullRequest {
      number
      state
    }
  }
}
"""

IGNORABLE_CLOSE_PR_ERRORS: tuple[str, ...] = (
    "already closed",
    "pull request is closed",
    "already merged",
    "was already merged",
)

IGNORABLE_DISABLE_AUTO_MERGE_ERRORS: tuple[str, ...] = (
    "auto merge is not enabled",
    "auto-merge is not enabled",
    "auto merge is already disabled",
    "auto-merge is already disabled",
    "already merged",
    "pull request is closed",
)

SKIPPABLE_DIRECT_MERGE_ERRORS: tuple[str, ...] = (
    "head branch was modified",
    "head sha",
    "expectedheadoid",
    "expected head oid",
    "expected head sha",
    "does not match",
    "sha mismatch",
    "branch protection",
    "protected branch",
    "required status check",
    "not mergeable",
    "cannot be merged",
    "base branch was modified",
    "review is required",
    "code owner",
    "changes requested",
    "unresolved",
    "merge queue",
    "repository rule",
    "ruleset",
    "already merged",
    "was already merged",
    "pull request is closed",
)

_DRIFT_LINE_COUNT_RE = re.compile(
    r"^(- \*\*Drift behind `[^`]+`\*\*: )\d+( commit\(s\)(?: \(stale\))?)$",
    re.MULTILINE,
)


@dataclass(frozen=True)
class ExistingComment:
    database_id: int
    body: str
    author_login: str = ""
    created_at: str = ""
    author_typename: str = ""


@dataclass(frozen=True)
class PullRequestReview:
    author_login: str
    state: str
    author_typename: str = ""


@dataclass(frozen=True)
class PullRequestMergeState:
    number: int
    state: str
    merged: bool
    base_ref_name: str
    merged_at: str = ""
    title: str = ""
    replaces_pr_number: int | None = None
    head_ref_name: str = ""

    def __post_init__(self) -> None:
        if self.replaces_pr_number is None and self.title:
            parsed = extract_replaces_pr_number(self.title)
            if parsed is not None and parsed != self.number:
                object.__setattr__(self, "replaces_pr_number", parsed)


@dataclass(frozen=True)
class PropagatedMergedReplacement:
    merged_pr: PullRequestMergeState
    chain: tuple[int, ...]
    via_explicit_chain: bool = True


@dataclass(frozen=True)
class PullRequestSnapshot:
    node_id: str
    number: int
    title: str
    url: str
    is_draft: bool
    is_cross_repository: bool
    mergeable: str
    merge_state_status: str
    base_ref_name: str
    base_ref_oid: str
    head_ref_name: str
    head_ref_oid: str
    auto_merge_enabled: bool
    in_merge_queue: bool
    labels: tuple[str, ...]
    changed_files: tuple[str, ...]
    files_complete: bool
    unresolved_thread_count: int
    threads_complete: bool
    check_contexts: tuple[dict[str, Any], ...]
    comments: tuple[ExistingComment, ...]
    behind_by: int | None = None
    conflicting_files: tuple[str, ...] = ()
    review_decision: str = ""
    latest_reviews: tuple[PullRequestReview, ...] = ()
    reviews_complete: bool = True
    check_contexts_complete: bool = True
    author_login: str = ""
    replaces_pr_number: int | None = None
    updated_at: str = ""
    head_commit_committed_at: str = ""
    author_typename: str = ""
    comments_complete: bool = True
    review_thread_authors: tuple[tuple[str, str], ...] = ()
    review_thread_comments_complete: bool = True

    def __post_init__(self) -> None:
        if self.replaces_pr_number is None:
            parsed = extract_replaces_pr_number(self.title)
            if parsed is not None and parsed != self.number:
                object.__setattr__(self, "replaces_pr_number", parsed)


@dataclass(frozen=True)
class DuplicatePrCandidate:
    number: int
    title: str
    base_ref_name: str
    is_draft: bool
    in_merge_queue: bool
    changed_files: tuple[str, ...]
    files_complete: bool
    mergeable: str = ""
    merge_state_status: str = ""
    replaces_pr_number: int | None = None
    is_cross_repository: bool = False
    head_ref_name: str = ""

    def __post_init__(self) -> None:
        if self.replaces_pr_number is None:
            parsed = extract_replaces_pr_number(self.title)
            if parsed is not None and parsed != self.number:
                object.__setattr__(self, "replaces_pr_number", parsed)


@dataclass(frozen=True)
class DuplicatePrInfo:
    canonical_pr_number: int | None
    sibling_pr_numbers: tuple[int, ...] = ()
    matched_by_title: bool = False
    file_overlap_ratio: float | None = None
    overlapping_file_count: int = 0
    preserved_without_siblings: bool = False
    matched_by_replaces: bool = False
    replaces_target_number: int | None = None
    explicitly_superseded: bool = False
    canonical_is_viable: bool = True
    matched_by_branch_slug: bool = False
    branch_slug: str = ""
    superseded_by_merged_sibling: bool = False
    canonical_mergeable: str = ""
    unique_files: tuple[str, ...] = ()


@dataclass(frozen=True)
class AuditDecision:
    classification: str  # "conflicting" | "excluded" | "waiting" | "queue-eligible"
    is_conflicting: bool
    is_stale: bool
    is_excluded: bool
    exclusion_reasons: tuple[str, ...]
    passing_checks: tuple[str, ...]
    failing_checks: tuple[str, ...]
    pending_checks: tuple[str, ...]
    unresolved_thread_count: int
    behind_by: int | None
    conflicting_files: tuple[str, ...]
    desired_labels: frozenset[str]
    should_enable_auto_merge: bool
    waiting_reasons: tuple[str, ...] = ()
    review_decision: str = ""
    changes_requested_by: tuple[str, ...] = ()
    has_blocking_review: bool = False
    should_disable_auto_merge: bool = False
    is_empty_diff: bool = False
    should_direct_merge: bool = False
    active_pending_checks: tuple[str, ...] = ()
    missing_checks: tuple[str, ...] = ()
    is_duplicate: bool = False
    duplicate_info: DuplicatePrInfo | None = None
    should_close: bool = False
    close_reason: str | None = None


@dataclass(frozen=True)
class AuditActionPlan:
    labels_to_add: tuple[str, ...] = ()
    labels_to_remove: tuple[str, ...] = ()
    comment_action: str = "none"  # "none" | "create" | "update"
    comment_id: int | None = None
    comment_body: str | None = None
    enable_auto_merge: bool = False
    disable_auto_merge: bool = False
    direct_merge: bool = False
    direct_merge_fallback_on_unprocessable: bool = False
    request_dependabot_rebase: bool = False
    dependabot_rebase_comment_body: str | None = None
    dependabot_rebase_method: str = "none"  # "none" | "update-branch" | "comment"
    request_branch_update: bool = False
    branch_update_method: str = "none"  # "none" | "update-branch" | "comment"
    branch_update_marker: str | None = None
    comment_action_without_branch_update: str = "none"
    comment_body_without_branch_update: str | None = None
    close_pr: bool = False
    close_reason: str | None = None
    cancel_workflow_runs: bool = False


def load_ruleset_config(ruleset_path: Path) -> tuple[tuple[str, ...], str]:
    """Load required status check contexts and merge_queue merge_method from main-protection.json."""
    if not ruleset_path.is_file():
        return DEFAULT_REQUIRED_CHECKS, DEFAULT_MERGE_METHOD

    data = json.loads(ruleset_path.read_text(encoding="utf-8"))
    rules = data.get("rules") or []

    required_checks: list[str] = []
    merge_method = DEFAULT_MERGE_METHOD

    for rule in rules:
        if not isinstance(rule, dict):
            continue
        rule_type = rule.get("type")
        params = rule.get("parameters") or {}
        if rule_type == "required_status_checks":
            for item in params.get("required_status_checks") or []:
                if isinstance(item, dict) and item.get("context"):
                    required_checks.append(str(item["context"]))
        elif rule_type == "merge_queue":
            candidate = str(params.get("merge_method") or "").upper()
            if candidate in ("MERGE", "SQUASH"):
                merge_method = candidate

    checks_tuple = tuple(required_checks) if required_checks else DEFAULT_REQUIRED_CHECKS
    return checks_tuple, merge_method


def normalize_repo_path(path: str) -> str:
    """Normalize a repository-relative path for prefix/glob matching."""
    normalized = path.strip().replace("\\", "/")
    while normalized.startswith("./"):
        normalized = normalized[2:]
    return normalized.lstrip("/")


def _context_sort_key(ctx: dict[str, Any]) -> tuple[int, str, str]:
    """Return a deterministic recency sort key for CheckRun / StatusContext nodes."""
    typename = ctx.get("__typename", "")
    if typename == "CheckRun":
        started_at = str(ctx.get("startedAt") or "")
        completed_at = str(ctx.get("completedAt") or "")
        status = str(ctx.get("status") or "").upper()
        primary_ts = started_at or completed_at
        is_unstarted_active = (
            1 if (status and status != "COMPLETED" and not primary_ts) else 0
        )
        return (is_unstarted_active, primary_ts, completed_at)
    return (0, str(ctx.get("createdAt") or ""), "")


def _latest_check_contexts_by_name(
    check_contexts: Sequence[dict[str, Any]],
) -> dict[str, dict[str, Any]]:
    """Return the latest CheckRun / StatusContext node per check name."""
    latest_by_name: dict[str, dict[str, Any]] = {}
    for ctx in check_contexts:
        if not isinstance(ctx, dict):
            continue
        typename = ctx.get("__typename", "")
        if typename == "CheckRun":
            name = str(ctx.get("name") or "")
        elif typename == "StatusContext":
            name = str(ctx.get("context") or "")
        else:
            name = str(ctx.get("name") or ctx.get("context") or "")
        if not name:
            continue

        existing = latest_by_name.get(name)
        if existing is None or _context_sort_key(ctx) >= _context_sort_key(existing):
            latest_by_name[name] = ctx
    return latest_by_name


_ACTIVE_CHECK_RUN_STATUSES: frozenset[str] = frozenset(
    {"QUEUED", "IN_PROGRESS", "WAITING", "PENDING", "REQUESTED"}
)


def _is_check_context_actively_pending(ctx: dict[str, Any] | None) -> bool:
    """Return True when a check context exists and is actively queued/in-progress without failure."""
    if ctx is None:
        return False
    typename = ctx.get("__typename", "")
    if typename == "StatusContext":
        state = str(ctx.get("state") or "").upper()
        return state in ("PENDING", "EXPECTED")
    status = str(ctx.get("status") or "").upper()
    conclusion = str(ctx.get("conclusion") or "").upper()
    return status in _ACTIVE_CHECK_RUN_STATUSES and not conclusion


def _has_active_checks(check_contexts: Sequence[dict[str, Any]]) -> bool:
    """Return True if any latest check context is still queued or in progress."""
    latest_by_name = _latest_check_contexts_by_name(check_contexts)
    for ctx in latest_by_name.values():
        typename = ctx.get("__typename", "")
        if typename == "StatusContext":
            state = str(ctx.get("state") or "").upper()
            if state in ("PENDING", "EXPECTED", ""):
                return True
        else:
            status = str(ctx.get("status") or "").upper()
            if status != "COMPLETED":
                return True
    return False


def _is_skipped_check_run(ctx: dict[str, Any] | None) -> bool:
    """Return True when a check context is a completed CheckRun with conclusion SKIPPED."""
    if ctx is None:
        return False
    if ctx.get("__typename", "") == "StatusContext":
        return False
    status = str(ctx.get("status") or "").upper()
    conclusion = str(ctx.get("conclusion") or "").upper()
    return status == "COMPLETED" and conclusion == "SKIPPED"


def evaluate_required_checks_detailed(
    required_checks: Sequence[str],
    check_contexts: Sequence[dict[str, Any]],
) -> tuple[tuple[str, ...], tuple[str, ...], tuple[str, ...], tuple[str, ...]]:
    """Evaluate required checks against statusCheckRollup contexts.

    Returns ``(passing, failing, active_pending, missing)`` where ``active_pending``
    contains checks with an existing non-terminal context and ``missing`` contains
    checks with no context (``ctx is None``) or a latest ``COMPLETED`` ``SKIPPED``
    CheckRun.
    """
    latest_by_name = _latest_check_contexts_by_name(check_contexts)

    passing: list[str] = []
    failing: list[str] = []
    active_pending: list[str] = []
    missing: list[str] = []

    for check_name in required_checks:
        ctx = latest_by_name.get(check_name)
        if ctx is None:
            missing.append(check_name)
            continue

        typename = ctx.get("__typename", "")
        if typename == "StatusContext":
            state = str(ctx.get("state") or "").upper()
            if state == "SUCCESS":
                passing.append(check_name)
            elif state in ("PENDING", "EXPECTED", ""):
                active_pending.append(check_name)
            else:
                failing.append(check_name)
        else:
            status = str(ctx.get("status") or "").upper()
            conclusion = str(ctx.get("conclusion") or "").upper()
            if status != "COMPLETED":
                active_pending.append(check_name)
            elif conclusion == "SUCCESS":
                passing.append(check_name)
            elif conclusion == "SKIPPED":
                missing.append(check_name)
            else:
                failing.append(check_name)

    return tuple(passing), tuple(failing), tuple(active_pending), tuple(missing)


def evaluate_required_checks(
    required_checks: Sequence[str],
    check_contexts: Sequence[dict[str, Any]],
    *,
    include_missing: bool = False,
) -> tuple[tuple[str, ...], ...]:
    """Evaluate required checks against statusCheckRollup contexts.

    Returns ``(passing, failing, pending_or_missing)`` by default, or
    ``(passing, failing, active_pending, missing)`` when ``include_missing=True``.
    """
    passing, failing, active_pending, missing = evaluate_required_checks_detailed(
        required_checks,
        check_contexts,
    )
    if include_missing:
        return passing, failing, active_pending, missing

    active_pending_set = set(active_pending)
    missing_set = set(missing)
    pending_or_missing = tuple(
        check_name
        for check_name in required_checks
        if check_name in active_pending_set or check_name in missing_set
    )
    return passing, failing, pending_or_missing


def parse_merge_tree_conflicts(returncode: int, stdout: str) -> tuple[str, ...]:
    """Parse conflicting file paths from ``git merge-tree --write-tree --name-only --no-messages``."""
    if returncode == 0:
        return ()
    lines = stdout.splitlines()
    if len(lines) <= 1:
        return ()
    # Line 0 is the resulting tree OID; subsequent non-empty lines until blank line are conflicted paths.
    conflicts: list[str] = []
    for line in lines[1:]:
        stripped = line.strip()
        if not stripped:
            break
        if stripped.startswith("CONFLICT"):
            break
        conflicts.append(stripped)
    return tuple(sorted(set(conflicts)))


def detect_conflicting_files_git(
    repo_root: str,
    base_sha: str,
    pr_number: int,
    head_sha: str,
    base_ref: str | None = None,
    *,
    ensure_unshallow: bool = True,
    resolved_base_sha: str | None = None,
    fetch_base_ref: bool = True,
    return_none_on_error: bool = False,
) -> tuple[str, ...] | None:
    """Read-only conflict file detection using ``git merge-tree --write-tree``.

    Never creates or modifies local branches or rewrites history. When
    ``return_none_on_error`` is True, returns ``None`` on git/fetch errors or
    timeouts so callers can distinguish a clean zero-conflict check ``()`` from
    an incomplete/failed check.
    """
    error_result: tuple[str, ...] | None = None if return_none_on_error else ()
    normalized_base_ref = (base_ref or "").strip().removeprefix("refs/heads/")
    if (
        pr_number <= 0
        or not head_sha
        or (not resolved_base_sha and not base_sha and not normalized_base_ref)
    ):
        return error_result
    context = f"PR #{pr_number}"
    try:
        if ensure_unshallow and not _ensure_unshallow_git(
            repo_root,
            context=context,
            base_ref=normalized_base_ref or None,
        ):
            return error_result

        target_base_sha = resolved_base_sha
        if not target_base_sha:
            target_base_sha = _resolve_base_sha_git(
                repo_root=repo_root,
                base_sha=base_sha,
                base_ref=normalized_base_ref or None,
                fetch_base_ref=fetch_base_ref,
                context=context,
            )
            if not target_base_sha:
                print(
                    f"[audit_open_prs] warning: unable to resolve base commit for {context}",
                    file=sys.stderr,
                )
                return error_result

        has_head = subprocess.run(
            ["git", "cat-file", "-e", f"{head_sha}^{{commit}}"],
            cwd=repo_root,
            env={**os.environ, "GIT_NO_LAZY_FETCH": "1"},
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )
        if has_head.returncode == 0:
            target_head_ref = head_sha
        else:
            fetch_pr = subprocess.run(
                ["git", "fetch", "--filter=blob:none", "--no-tags", "origin", f"pull/{pr_number}/head"],
                cwd=repo_root,
                capture_output=True,
                text=True,
                check=False,
                timeout=30,
            )
            if fetch_pr.returncode != 0:
                print(
                    f"[audit_open_prs] warning: git fetch pull/{pr_number}/head failed for {context} "
                    f"(exit={fetch_pr.returncode}): {fetch_pr.stderr.strip()}",
                    file=sys.stderr,
                )
                return error_result
            target_head_ref = "FETCH_HEAD"

        merge_tree = subprocess.run(
            [
                "git",
                "merge-tree",
                "--write-tree",
                "--name-only",
                "--no-messages",
                target_base_sha,
                target_head_ref,
            ],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )
        if merge_tree.returncode not in (0, 1):
            print(
                f"[audit_open_prs] warning: git merge-tree failed for {context} "
                f"(exit={merge_tree.returncode}): {merge_tree.stderr.strip()}",
                file=sys.stderr,
            )
            return error_result
        return parse_merge_tree_conflicts(merge_tree.returncode, merge_tree.stdout)
    except (OSError, subprocess.SubprocessError) as exc:
        print(
            f"[audit_open_prs] warning: conflict detection failed for {context}: {exc}",
            file=sys.stderr,
        )
        return error_result


def _ensure_unshallow_git(
    repo_root: str,
    *,
    context: str,
    base_ref: str | None = None,
) -> bool:
    """Ensure ``repo_root`` has full commit history for the target base branch using blobless partial fetches."""
    normalized_base_ref = (base_ref or "").strip().removeprefix("refs/heads/")
    try:
        shallow_check = subprocess.run(
            ["git", "rev-parse", "--is-shallow-repository"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )
        if shallow_check.returncode != 0:
            print(
                f"[audit_open_prs] warning: git rev-parse --is-shallow-repository failed for {context} "
                f"(exit={shallow_check.returncode}): {shallow_check.stderr.strip()}",
                file=sys.stderr,
            )
            return False
        if shallow_check.stdout.strip() == "true":
            refspec = (
                f"+refs/heads/{normalized_base_ref}:refs/remotes/origin/{normalized_base_ref}"
                if normalized_base_ref
                else "HEAD"
            )
            unshallow = subprocess.run(
                [
                    "git",
                    "fetch",
                    "--unshallow",
                    "--filter=blob:none",
                    "--no-tags",
                    "origin",
                    refspec,
                ],
                cwd=repo_root,
                capture_output=True,
                text=True,
                check=False,
                timeout=60,
            )
            if unshallow.returncode != 0:
                print(
                    f"[audit_open_prs] warning: git fetch --unshallow failed for {context} "
                    f"(exit={unshallow.returncode}): {unshallow.stderr.strip()}",
                    file=sys.stderr,
                )
                return False
        return True
    except (OSError, subprocess.SubprocessError) as exc:
        print(
            f"[audit_open_prs] warning: git unshallow check failed for {context}: {exc}",
            file=sys.stderr,
        )
        return False


def _resolve_base_sha_git(
    repo_root: str,
    base_sha: str,
    base_ref: str | None = None,
    *,
    fetch_base_ref: bool = True,
    context: str = "sweep",
) -> str | None:
    """Resolve the base branch tip commit SHA in ``repo_root`` without modifying local branches."""
    normalized_base_ref = (base_ref or "").strip().removeprefix("refs/heads/")
    target_base_sha = ""
    try:
        if normalized_base_ref and fetch_base_ref:
            remote_ref = f"refs/remotes/origin/{normalized_base_ref}"
            fetch_base = subprocess.run(
                [
                    "git",
                    "fetch",
                    "--filter=blob:none",
                    "--no-tags",
                    "origin",
                    f"+refs/heads/{normalized_base_ref}:{remote_ref}",
                ],
                cwd=repo_root,
                capture_output=True,
                text=True,
                check=False,
                timeout=30,
            )
            if fetch_base.returncode == 0:
                resolved_base = subprocess.run(
                    ["git", "rev-parse", "--verify", f"{remote_ref}^{{commit}}"],
                    cwd=repo_root,
                    capture_output=True,
                    text=True,
                    check=False,
                    timeout=30,
                )
                if resolved_base.returncode == 0 and resolved_base.stdout.strip():
                    target_base_sha = resolved_base.stdout.strip()

        if not target_base_sha:
            if not base_sha:
                return None
            target_base_sha = base_sha
            has_base = subprocess.run(
                ["git", "cat-file", "-e", f"{target_base_sha}^{{commit}}"],
                cwd=repo_root,
                env={**os.environ, "GIT_NO_LAZY_FETCH": "1"},
                capture_output=True,
                text=True,
                check=False,
                timeout=30,
            )
            if has_base.returncode != 0:
                fetch_sha = subprocess.run(
                    ["git", "fetch", "--filter=blob:none", "--no-tags", "origin", target_base_sha],
                    cwd=repo_root,
                    capture_output=True,
                    text=True,
                    check=False,
                    timeout=30,
                )
                if fetch_sha.returncode != 0:
                    print(
                        f"[audit_open_prs] warning: git fetch base commit {target_base_sha} failed for {context} "
                        f"(exit={fetch_sha.returncode}): {fetch_sha.stderr.strip()}",
                        file=sys.stderr,
                    )
                    return None
        return target_base_sha
    except (OSError, subprocess.SubprocessError) as exc:
        print(
            f"[audit_open_prs] warning: failed to resolve base commit for {context}: {exc}",
            file=sys.stderr,
        )
        return None


def count_first_parent_behind_by_git(
    repo_root: str,
    base_sha: str,
    pr_number: int,
    head_sha: str,
    base_ref: str | None = None,
    *,
    ensure_unshallow: bool = True,
    resolved_base_sha: str | None = None,
    fetch_base_ref: bool = True,
) -> int | None:
    """Count first-parent commits on the base branch behind ``pull/{pr_number}/head``.

    Uses read-only local git commands without creating or modifying local branches
    or rewriting history. Returns ``None`` and logs a warning to stderr on any
    git failure or timeout so callers can fall back to the REST compare count.
    """
    normalized_base_ref = (base_ref or "").strip().removeprefix("refs/heads/")
    if pr_number <= 0 or not head_sha or (not resolved_base_sha and not base_sha and not normalized_base_ref):
        return None
    context = f"PR #{pr_number}"
    try:
        if ensure_unshallow and not _ensure_unshallow_git(
            repo_root,
            context=context,
            base_ref=normalized_base_ref or None,
        ):
            return None

        target_base_sha = resolved_base_sha
        if not target_base_sha:
            target_base_sha = _resolve_base_sha_git(
                repo_root=repo_root,
                base_sha=base_sha,
                base_ref=normalized_base_ref or None,
                fetch_base_ref=fetch_base_ref,
                context=context,
            )
            if not target_base_sha:
                print(
                    f"[audit_open_prs] warning: unable to resolve base commit for {context}",
                    file=sys.stderr,
                )
                return None

        has_head = subprocess.run(
            ["git", "cat-file", "-e", f"{head_sha}^{{commit}}"],
            cwd=repo_root,
            env={**os.environ, "GIT_NO_LAZY_FETCH": "1"},
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )
        if has_head.returncode == 0:
            target_head_ref = head_sha
        else:
            fetch_pr = subprocess.run(
                ["git", "fetch", "--filter=blob:none", "--no-tags", "origin", f"pull/{pr_number}/head"],
                cwd=repo_root,
                capture_output=True,
                text=True,
                check=False,
                timeout=30,
            )
            if fetch_pr.returncode != 0:
                print(
                    f"[audit_open_prs] warning: git fetch pull/{pr_number}/head failed for {context} "
                    f"(exit={fetch_pr.returncode}): {fetch_pr.stderr.strip()}",
                    file=sys.stderr,
                )
                return None
            target_head_ref = "FETCH_HEAD"

        merge_base_proc = subprocess.run(
            ["git", "merge-base", target_base_sha, target_head_ref],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )
        merge_base = merge_base_proc.stdout.strip()
        if merge_base_proc.returncode != 0 or not merge_base:
            print(
                f"[audit_open_prs] warning: git merge-base failed for {context} "
                f"(exit={merge_base_proc.returncode}): {merge_base_proc.stderr.strip()}",
                file=sys.stderr,
            )
            return None

        rev_list_proc = subprocess.run(
            ["git", "rev-list", "--first-parent", "--count", f"{merge_base}..{target_base_sha}"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )
        if rev_list_proc.returncode != 0:
            print(
                f"[audit_open_prs] warning: git rev-list --first-parent --count failed for {context} "
                f"(exit={rev_list_proc.returncode}): {rev_list_proc.stderr.strip()}",
                file=sys.stderr,
            )
            return None

        try:
            return int(rev_list_proc.stdout.strip())
        except ValueError:
            print(
                f"[audit_open_prs] warning: invalid first-parent count output for {context}: "
                f"{rev_list_proc.stdout.strip()!r}",
                file=sys.stderr,
            )
            return None
    except (OSError, subprocess.SubprocessError) as exc:
        print(
            f"[audit_open_prs] warning: first-parent drift calculation failed for {context}: {exc}",
            file=sys.stderr,
        )
        return None


def extract_replaces_pr_number(title: str) -> int | None:
    """Extract target PR number from trailing '(Replaces #N)', '(Supersedes #N)', '[...]', or bare markers."""
    text = str(title or "").strip()
    if not text:
        return None
    match = _REPLACES_PR_SUFFIX_RE.search(text)
    if not match:
        return None
    raw_num = match.group(1) or match.group(2) or match.group(3)
    if not raw_num:
        return None
    parsed = int(raw_num)
    return parsed if parsed > 0 else None


def normalize_pr_title(title: str) -> str:
    """Normalize a PR title for duplicate detection (strip draft/WIP prefixes and Replaces/Supersedes #N suffixes, lowercase, collapse whitespace)."""
    text = str(title or "").strip()
    while text:
        stripped = _DUPLICATE_TITLE_PREFIX_RE.sub("", text, count=1).strip()
        if stripped == text:
            break
        text = stripped
    while text:
        stripped = _REPLACES_PR_SUFFIX_RE.sub("", text, count=1).strip()
        if stripped == text:
            break
        text = stripped
    return " ".join(text.lower().split())


def _normalize_changed_files_set(changed_files: Iterable[str]) -> frozenset[str]:
    return frozenset(
        path.strip().lstrip("./")
        for path in changed_files
        if str(path).strip()
    )


def _compute_file_jaccard(
    files_a: frozenset[str],
    files_b: frozenset[str],
) -> tuple[float, int]:
    if not files_a or not files_b:
        return 0.0, 0
    intersection_count = len(files_a & files_b)
    if intersection_count == 0:
        return 0.0, 0
    union_count = len(files_a | files_b)
    return intersection_count / union_count, intersection_count


def extract_branch_slug(head_ref_name: str) -> str:
    """Extract a normalized lowercase branch slug from ``stitch/<slug>-jm<N>-<uuid>`` branch names."""
    ref = str(head_ref_name or "").strip()
    if not ref:
        return ""
    match = _STITCH_BRANCH_SLUG_RE.match(ref)
    if not match:
        return ""
    return match.group(1).strip("-_.").lower()


def has_auto_close_opt_out_label(pr: PullRequestSnapshot) -> bool:
    """Return True when a PR carries an explicit human opt-out label preventing automatic closure."""
    return any(
        str(label or "").strip().lower() in AUTO_CLOSE_OPT_OUT_LABELS
        for label in pr.labels
    )


def was_reopened_after_bot_closure(
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
) -> bool:
    """Return True when an open PR already has an allowed bot auto-closure comment (indicating manual reopen)."""
    for comment in pr.comments:
        if COMMENT_MARKER not in comment.body:
            continue
        if not is_allowed_bot_author(comment.author_login, allowed_bot_logins=allowed_bot_logins):
            continue
        if AUTO_CLOSE_COMMENT_MARKER in comment.body or "#### Closed as Superseded" in comment.body:
            return True
    return False


def format_duplicate_match_reason(info: DuplicatePrInfo) -> str:
    """Format a human-readable explanation of why a PR was matched as a duplicate."""
    if info.preserved_without_siblings:
        return "preserved existing duplicate-pr label during single-PR audit"
    reasons: list[str] = []
    if info.superseded_by_merged_sibling:
        if info.matched_by_branch_slug and info.branch_slug:
            reasons.append(f"matching branch slug `{info.branch_slug}` merged into main")
        elif info.canonical_pr_number is not None:
            reasons.append(f"recorded canonical PR #{info.canonical_pr_number} merged into main")
        else:
            reasons.append("canonical sibling merged into main")
    if info.matched_by_title:
        reasons.append("identical normalized title")
    if info.matched_by_branch_slug and not info.superseded_by_merged_sibling:
        if info.branch_slug:
            reasons.append(f"shared branch slug ({info.branch_slug})")
        else:
            reasons.append("shared branch slug")
    if info.matched_by_replaces:
        if info.replaces_target_number is not None:
            reasons.append(f"replacement reference (Replaces #{info.replaces_target_number})")
        else:
            reasons.append("replacement reference")
    if info.file_overlap_ratio is not None and info.overlapping_file_count >= DUPLICATE_MIN_OVERLAPPING_FILES:
        pct = round(info.file_overlap_ratio * 100)
        reasons.append(
            f"changed-file overlap {pct}% (Jaccard {info.file_overlap_ratio:.2f}, "
            f"{info.overlapping_file_count} overlapping files)"
        )
    return "; ".join(reasons) if reasons else "connected duplicate group"


def detect_duplicate_prs(
    pull_requests: Sequence[PullRequestSnapshot | DuplicatePrCandidate],
) -> dict[int, DuplicatePrInfo]:
    """Group open non-draft duplicate PRs by base branch and return DuplicatePrInfo for non-canonical siblings."""
    by_number: dict[int, PullRequestSnapshot | DuplicatePrCandidate] = {}
    for pr in pull_requests:
        if pr.is_draft:
            continue
        existing = by_number.get(pr.number)
        if existing is None or (
            isinstance(pr, PullRequestSnapshot) and not isinstance(existing, PullRequestSnapshot)
        ):
            by_number[pr.number] = pr

    if len(by_number) < 2:
        return {}

    by_base: dict[str, list[PullRequestSnapshot | DuplicatePrCandidate]] = {}
    for pr in sorted(by_number.values(), key=lambda item: item.number):
        by_base.setdefault(pr.base_ref_name, []).append(pr)

    duplicate_map: dict[int, DuplicatePrInfo] = {}

    for group_prs in by_base.values():
        if len(group_prs) < 2:
            continue

        norm_titles = {pr.number: normalize_pr_title(pr.title) for pr in group_prs}
        branch_slugs = {
            pr.number: (
                extract_branch_slug(getattr(pr, "head_ref_name", ""))
                if not pr.is_cross_repository
                else ""
            )
            for pr in group_prs
        }
        replaces_targets: dict[int, int | None] = {}
        for pr in group_prs:
            target = (
                pr.replaces_pr_number
                if pr.replaces_pr_number is not None
                else extract_replaces_pr_number(pr.title)
            )
            # Fork-authored titles are not authorization to suppress another PR's CI.
            replaces_targets[pr.number] = (
                target if not pr.is_cross_repository and target != pr.number else None
            )
        file_sets = {
            pr.number: _normalize_changed_files_set(pr.changed_files)
            if pr.files_complete
            else frozenset()
            for pr in group_prs
        }

        parent: dict[int, int] = {pr.number: pr.number for pr in group_prs}

        def find(n: int) -> int:
            while parent[n] != n:
                parent[n] = parent[parent[n]]
                n = parent[n]
            return n

        def union(a: int, b: int) -> None:
            ra, rb = find(a), find(b)
            if ra != rb:
                if ra < rb:
                    parent[rb] = ra
                else:
                    parent[ra] = rb

        edge_reasons: dict[tuple[int, int], tuple[bool, float | None, int, bool, int | None, bool, str]] = {}
        for i in range(len(group_prs)):
            pr_a = group_prs[i]
            title_a = norm_titles[pr_a.number]
            slug_a = branch_slugs[pr_a.number]
            files_a = file_sets[pr_a.number]
            target_a = replaces_targets[pr_a.number]
            for j in range(i + 1, len(group_prs)):
                pr_b = group_prs[j]
                # Fork titles/files are untrusted and cannot suppress same-repository PRs.
                if pr_a.is_cross_repository != pr_b.is_cross_repository:
                    continue
                title_b = norm_titles[pr_b.number]
                slug_b = branch_slugs[pr_b.number]
                target_b = replaces_targets[pr_b.number]
                matched_by_title = bool(title_a) and title_a == title_b
                matched_by_branch_slug = bool(slug_a) and slug_a == slug_b
                matched_slug = slug_a if matched_by_branch_slug else ""

                matched_by_replaces = False
                replaces_target: int | None = None
                if target_a is not None and target_a == pr_b.number:
                    matched_by_replaces = True
                    replaces_target = target_a
                elif target_b is not None and target_b == pr_a.number:
                    matched_by_replaces = True
                    replaces_target = target_b
                elif target_a is not None and target_a == target_b:
                    matched_by_replaces = True
                    replaces_target = target_a

                file_overlap_ratio: float | None = None
                overlapping_count = 0
                matched_by_files = False
                if pr_a.files_complete and pr_b.files_complete and files_a and file_sets[pr_b.number]:
                    jaccard, overlap = _compute_file_jaccard(files_a, file_sets[pr_b.number])
                    if (
                        overlap >= DUPLICATE_MIN_OVERLAPPING_FILES
                        and jaccard >= DUPLICATE_JACCARD_THRESHOLD
                    ):
                        matched_by_files = True
                        file_overlap_ratio = jaccard
                        overlapping_count = overlap

                if matched_by_title or matched_by_files or matched_by_replaces or matched_by_branch_slug:
                    union(pr_a.number, pr_b.number)
                    key = (min(pr_a.number, pr_b.number), max(pr_a.number, pr_b.number))
                    edge_reasons[key] = (
                        matched_by_title,
                        file_overlap_ratio,
                        overlapping_count,
                        matched_by_replaces,
                        replaces_target,
                        matched_by_branch_slug,
                        matched_slug,
                    )

        components: dict[int, list[PullRequestSnapshot | DuplicatePrCandidate]] = {}
        for pr in group_prs:
            components.setdefault(find(pr.number), []).append(pr)

        for members in components.values():
            if len(members) < 2:
                continue
            members_by_number = {m.number: m for m in members}

            def _is_empty(item: PullRequestSnapshot | DuplicatePrCandidate) -> bool:
                return item.files_complete and not item.changed_files

            def _is_conflicting(item: PullRequestSnapshot | DuplicatePrCandidate) -> bool:
                return (
                    item.mergeable.upper() == "CONFLICTING"
                    or item.merge_state_status.upper() == "DIRTY"
                )

            def _is_viable(item: PullRequestSnapshot | DuplicatePrCandidate) -> bool:
                return not _is_empty(item) and not _is_conflicting(item)

            # Identify members explicitly superseded by a viable sibling in this
            # component so healthy replacement PRs beat non-queued targets while
            # merge-queue targets stay protected and cycles tie-break by number.
            superseded_numbers: set[int] = set()
            for item in members:
                if not _is_viable(item):
                    continue
                target = replaces_targets[item.number]
                if target is not None and target in members_by_number and target != item.number:
                    superseded_numbers.add(target)

            # Keep queued PRs stable, never let a known empty or conflicting
            # older PR indefinitely suppress a viable replacement, and prefer
            # viable replacement PRs over the non-queued targets they replace.
            # Unknown mergeability is not evidence of a conflict. All normal
            # review and required-check gates still apply to the canonical PR.
            def canonical_key(
                item: PullRequestSnapshot | DuplicatePrCandidate,
            ) -> tuple[bool, bool, bool, bool, int]:
                empty = _is_empty(item)
                conflicting = _is_conflicting(item)
                superseded = item.number in superseded_numbers
                return (not item.in_merge_queue, empty, conflicting, superseded, item.number)

            canonical = min(members, key=canonical_key)
            explicitly_superseded_by_canonical: set[int] = set()
            if _is_viable(canonical) and canonical.number not in superseded_numbers:
                cursor = replaces_targets[canonical.number]
                while (
                    cursor is not None
                    and cursor in members_by_number
                    and cursor != canonical.number
                    and cursor not in explicitly_superseded_by_canonical
                ):
                    explicitly_superseded_by_canonical.add(cursor)
                    if not _is_viable(members_by_number[cursor]):
                        break
                    cursor = replaces_targets[cursor]

            member_numbers = tuple(sorted(m.number for m in members))
            for member in members:
                if member.number == canonical.number:
                    continue
                pair_key = (min(member.number, canonical.number), max(member.number, canonical.number))
                reason = edge_reasons.get(pair_key)
                if reason is None:
                    # Fallback for transitive connected component: find an incident edge in this component.
                    for other_num in member_numbers:
                        if other_num == member.number:
                            continue
                        candidate_key = (min(member.number, other_num), max(member.number, other_num))
                        if candidate_key in edge_reasons:
                            reason = edge_reasons[candidate_key]
                            break
                (
                    matched_by_title,
                    file_overlap_ratio,
                    overlapping_count,
                    matched_by_replaces,
                    replaces_target,
                    matched_by_branch_slug,
                    matched_slug,
                ) = (
                    reason if reason is not None else (False, None, 0, False, None, False, "")
                )
                duplicate_map[member.number] = DuplicatePrInfo(
                    canonical_pr_number=canonical.number,
                    sibling_pr_numbers=tuple(n for n in member_numbers if n != member.number),
                    matched_by_title=matched_by_title,
                    file_overlap_ratio=file_overlap_ratio,
                    overlapping_file_count=overlapping_count,
                    matched_by_replaces=matched_by_replaces,
                    replaces_target_number=replaces_target,
                    explicitly_superseded=member.number in explicitly_superseded_by_canonical,
                    canonical_is_viable=_is_viable(canonical),
                    matched_by_branch_slug=matched_by_branch_slug,
                    branch_slug=matched_slug,
                    canonical_mergeable=str(canonical.mergeable or "").upper(),
                )

    return duplicate_map


def build_inbound_merged_replacements(
    merged_prs: Sequence[PullRequestMergeState] | None,
    *,
    base_branch: str,
) -> dict[int, PullRequestMergeState]:
    """Map target PR numbers to the latest merged PR that explicitly replaces/supersedes them on base_branch."""
    if not merged_prs or not base_branch:
        return {}

    inbound: dict[int, PullRequestMergeState] = {}

    def _replacement_rank(item: PullRequestMergeState) -> tuple[float, int]:
        ts = _parse_iso_timestamp(item.merged_at)
        return (ts.timestamp() if ts is not None else 0.0, item.number)

    for merged_pr in merged_prs:
        if not merged_pr.merged or merged_pr.state.upper() != "MERGED":
            continue
        if merged_pr.base_ref_name != base_branch:
            continue
        target = (
            merged_pr.replaces_pr_number
            if merged_pr.replaces_pr_number is not None
            else extract_replaces_pr_number(merged_pr.title)
        )
        if target is None or target <= 0 or target == merged_pr.number:
            continue
        existing = inbound.get(target)
        if existing is None or _replacement_rank(merged_pr) > _replacement_rank(existing):
            inbound[target] = merged_pr
    return inbound


def build_merged_by_branch_slug(
    merged_prs: Sequence[PullRequestMergeState] | None,
    *,
    base_branch: str,
) -> dict[str, PullRequestMergeState]:
    """Map normalized stitch branch slugs to the latest merged PR targeting base_branch."""
    if not merged_prs or not base_branch:
        return {}

    by_slug: dict[str, PullRequestMergeState] = {}

    def _merge_rank(item: PullRequestMergeState) -> tuple[float, int]:
        ts = _parse_iso_timestamp(item.merged_at)
        return (ts.timestamp() if ts is not None else 0.0, item.number)

    for merged_pr in merged_prs:
        if not merged_pr.merged or merged_pr.state.upper() != "MERGED":
            continue
        if merged_pr.base_ref_name != base_branch:
            continue
        slug = extract_branch_slug(merged_pr.head_ref_name)
        if not slug:
            continue
        existing = by_slug.get(slug)
        if existing is None or _merge_rank(merged_pr) > _merge_rank(existing):
            by_slug[slug] = merged_pr
    return by_slug


def propagate_merged_replacements(
    pull_requests: Sequence[PullRequestSnapshot | DuplicatePrCandidate],
    duplicate_map: dict[int, DuplicatePrInfo],
    inbound_merged_by_base: dict[str, dict[int, PullRequestMergeState]],
    *,
    lookup_merge_state: Any = None,
) -> dict[int, PropagatedMergedReplacement]:
    """Propagate merged replacement status along explicit supersession chains and empty-diff duplicate siblings."""
    open_by_number: dict[int, PullRequestSnapshot | DuplicatePrCandidate] = {}
    for pr in pull_requests:
        if pr.is_draft:
            continue
        existing = open_by_number.get(pr.number)
        if existing is None or (
            isinstance(pr, PullRequestSnapshot) and not isinstance(existing, PullRequestSnapshot)
        ):
            open_by_number[pr.number] = pr

    if not open_by_number:
        return {}

    propagated: dict[int, PropagatedMergedReplacement] = {}
    queue: list[int] = []

    # 1. Seed direct explicit inbound merged replacements on the same base branch.
    for number in sorted(open_by_number):
        pr = open_by_number[number]
        inbound = inbound_merged_by_base.get(pr.base_ref_name) or {}
        direct = inbound.get(number)
        if (
            direct is not None
            and direct.number != number
            and direct.merged
            and direct.state.upper() == "MERGED"
            and direct.base_ref_name == pr.base_ref_name
        ):
            propagated[number] = PropagatedMergedReplacement(
                merged_pr=direct,
                chain=(direct.number,),
                via_explicit_chain=True,
            )
            queue.append(number)

    # 2. Propagate along explicit Replaces/Supersedes chains among open PRs on the same base branch.
    idx = 0
    while idx < len(queue):
        current_num = queue[idx]
        idx += 1
        current_pr = open_by_number.get(current_num)
        current_prop = propagated.get(current_num)
        if current_pr is None or current_prop is None or not current_prop.via_explicit_chain:
            continue
        if current_pr.in_merge_queue:
            continue
        target_num = (
            current_pr.replaces_pr_number
            if current_pr.replaces_pr_number is not None
            else extract_replaces_pr_number(current_pr.title)
        )
        if target_num is None or target_num == current_num or target_num in propagated:
            continue
        target_pr = open_by_number.get(target_num)
        if target_pr is None or target_pr.base_ref_name != current_pr.base_ref_name:
            continue
        if target_num == current_prop.merged_pr.number or target_num in current_prop.chain:
            continue
        propagated[target_num] = PropagatedMergedReplacement(
            merged_pr=current_prop.merged_pr,
            chain=current_prop.chain + (current_num,),
            via_explicit_chain=True,
        )
        queue.append(target_num)

    # 3. Propagate merged replacement status to non-canonical empty-diff siblings in duplicate groups
    #    whose canonical PR is replaced by a merged PR or whose canonical PR's explicit replacement
    #    target merged into the same base branch.
    canonical_merged_sources: dict[int, tuple[PullRequestMergeState, tuple[int, ...]]] = {}
    for number, prop in propagated.items():
        pr_item = open_by_number.get(number)
        if pr_item is not None and not pr_item.in_merge_queue:
            canonical_merged_sources[number] = (prop.merged_pr, prop.chain + (number,))

    if callable(lookup_merge_state):
        canonical_numbers = sorted(
            {
                info.canonical_pr_number
                for info in duplicate_map.values()
                if info.canonical_pr_number is not None
            }
        )
        for canonical_num in canonical_numbers:
            if canonical_num in canonical_merged_sources:
                continue
            canonical_pr = open_by_number.get(canonical_num)
            if canonical_pr is None or canonical_pr.in_merge_queue:
                continue
            if not (canonical_pr.files_complete and not canonical_pr.changed_files):
                continue
            replaces_target = (
                canonical_pr.replaces_pr_number
                if canonical_pr.replaces_pr_number is not None
                else extract_replaces_pr_number(canonical_pr.title)
            )
            if replaces_target is None or replaces_target == canonical_num:
                continue
            target_state = lookup_merge_state(replaces_target)
            if (
                target_state is not None
                and target_state.merged
                and target_state.state.upper() == "MERGED"
                and target_state.base_ref_name == canonical_pr.base_ref_name
            ):
                canonical_merged_sources[canonical_num] = (
                    target_state,
                    (target_state.number, canonical_num),
                )

    for number in sorted(open_by_number):
        if number in propagated:
            continue
        pr = open_by_number[number]
        if not (pr.files_complete and not pr.changed_files):
            continue
        dup_info = duplicate_map.get(number)
        if dup_info is None or dup_info.canonical_pr_number is None:
            continue
        source = canonical_merged_sources.get(dup_info.canonical_pr_number)
        if source is None:
            continue
        merged_pr, chain = source
        if merged_pr.base_ref_name != pr.base_ref_name or merged_pr.number == number:
            continue
        propagated[number] = PropagatedMergedReplacement(
            merged_pr=merged_pr,
            chain=chain,
            via_explicit_chain=False,
        )

    return propagated


def extract_recorded_canonical_pr_number(
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
) -> int | None:
    """Extract the canonical PR number recorded in the latest allowed bot triage comment."""
    latest: int | None = None
    for comment in pr.comments:
        if COMMENT_MARKER not in comment.body:
            continue
        if not is_allowed_bot_author(comment.author_login, allowed_bot_logins=allowed_bot_logins):
            continue
        for pattern in _CANONICAL_PR_COMMENT_RES:
            match = pattern.search(comment.body)
            if match:
                parsed = int(match.group(1))
                if parsed > 0 and parsed != pr.number:
                    latest = parsed
                    break
    return latest


@dataclass(frozen=True)
class ParsedFileDiff:
    path: str
    is_binary: bool = False
    file_status: str = "modified"  # "modified" | "added" | "deleted" | "renamed"
    rename_from: str = ""
    old_mode: str = ""
    new_mode: str = ""
    hunks: tuple[tuple[str, ...], ...] = ()


@dataclass(frozen=True)
class DiffSubsetComparison:
    is_identical: bool
    is_subset: bool
    unique_files: tuple[str, ...] = ()


_DIFF_GIT_HEADER_RE = re.compile(r'^diff --git (?:"a/(.+?)"|a/(\S+)) (?:"b/(.+?)"|b/(\S+))$')


def _unquote_git_path(raw_path: str) -> str:
    cleaned = raw_path.strip()
    if len(cleaned) >= 2 and cleaned[0] == '"' and cleaned[-1] == '"':
        cleaned = cleaned[1:-1]
    return normalize_repo_path(cleaned)


def parse_unified_diff(diff_text: str) -> dict[str, ParsedFileDiff] | None:
    """Parse a git unified diff into per-file status/hunk records; return None if unparseable."""
    if not isinstance(diff_text, str):
        return None
    stripped = diff_text.strip()
    if not stripped:
        return {}
    lines = diff_text.splitlines()
    files: dict[str, ParsedFileDiff] = {}
    current_path: str | None = None
    current_binary = False
    current_status = "modified"
    current_rename_from = ""
    current_old_mode = ""
    current_new_mode = ""
    current_hunks: list[tuple[str, ...]] = []
    active_hunk: list[str] | None = None

    def _flush() -> None:
        nonlocal active_hunk
        if current_path is None:
            return
        if active_hunk is not None:
            current_hunks.append(tuple(active_hunk))
            active_hunk = None
        files[current_path] = ParsedFileDiff(
            path=current_path,
            is_binary=current_binary,
            file_status=current_status,
            rename_from=current_rename_from,
            old_mode=current_old_mode,
            new_mode=current_new_mode,
            hunks=tuple(current_hunks),
        )

    for line in lines:
        if line.startswith("diff --git "):
            _flush()
            match = _DIFF_GIT_HEADER_RE.match(line)
            if not match:
                return None
            raw_b = match.group(3) or match.group(4) or ""
            current_path = _unquote_git_path(raw_b)
            if not current_path:
                return None
            current_binary = False
            current_status = "modified"
            current_rename_from = ""
            current_old_mode = ""
            current_new_mode = ""
            current_hunks = []
            active_hunk = None
            continue
        if current_path is None:
            continue
        if line.startswith("@@ "):
            if active_hunk is not None:
                current_hunks.append(tuple(active_hunk))
            active_hunk = []
            continue
        if active_hunk is not None:
            if line.startswith((" ", "+", "-", "\\")):
                active_hunk.append(line)
                continue
        if line.startswith("new file mode "):
            current_status = "added"
            current_new_mode = line[len("new file mode "):].strip()
        elif line.startswith("deleted file mode "):
            current_status = "deleted"
            current_old_mode = line[len("deleted file mode "):].strip()
        elif line.startswith("old mode "):
            current_old_mode = line[len("old mode "):].strip()
        elif line.startswith("new mode "):
            current_new_mode = line[len("new mode "):].strip()
        elif line.startswith("rename from "):
            current_status = "renamed"
            current_rename_from = _unquote_git_path(line[len("rename from "):])
        elif line.startswith("rename to "):
            current_status = "renamed"
            renamed_to = _unquote_git_path(line[len("rename to "):])
            if renamed_to:
                current_path = renamed_to
        elif line.startswith("Binary files ") or line == "GIT binary patch":
            current_binary = True

    _flush()
    if not files:
        return None
    return files


def compare_unified_diffs(
    duplicate_diff: str,
    canonical_diff: str,
) -> DiffSubsetComparison | None:
    """Compare two PR unified diffs and verify if duplicate_diff is identical to or a strict subset of canonical_diff."""
    dup_parsed = parse_unified_diff(duplicate_diff)
    canon_parsed = parse_unified_diff(canonical_diff)
    if not dup_parsed or not canon_parsed:
        return None

    has_binary_in_dup = any(item.is_binary for item in dup_parsed.values())
    if not has_binary_in_dup and duplicate_diff.strip() == canonical_diff.strip():
        return DiffSubsetComparison(is_identical=True, is_subset=True, unique_files=())

    unique_files: list[str] = []
    all_hunks_equal = set(dup_parsed.keys()) == set(canon_parsed.keys())

    for path in sorted(dup_parsed):
        dup_file = dup_parsed[path]
        canon_file = canon_parsed.get(path)
        if canon_file is None:
            unique_files.append(path)
            all_hunks_equal = False
            continue
        if dup_file.is_binary or canon_file.is_binary:
            unique_files.append(path)
            all_hunks_equal = False
            continue
        if (
            dup_file.file_status != canon_file.file_status
            or dup_file.rename_from != canon_file.rename_from
            or dup_file.old_mode != canon_file.old_mode
            or dup_file.new_mode != canon_file.new_mode
        ):
            unique_files.append(path)
            all_hunks_equal = False
            continue
        dup_counts = Counter(dup_file.hunks)
        canon_counts = Counter(canon_file.hunks)
        if any(canon_counts[hunk] < count for hunk, count in dup_counts.items()):
            unique_files.append(path)
            all_hunks_equal = False
            continue
        if dup_counts != canon_counts:
            all_hunks_equal = False

    if unique_files:
        return DiffSubsetComparison(
            is_identical=False,
            is_subset=False,
            unique_files=tuple(sorted(set(unique_files))),
        )
    return DiffSubsetComparison(
        is_identical=all_hunks_equal,
        is_subset=True,
        unique_files=(),
    )


def _is_automated_bot_login(
    author_login: str,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    author_typename: str = "",
) -> bool:
    """Return True when author is an automated bot account; fail closed on empty/human logins."""
    cleaned_typename = str(author_typename or "").strip()
    if cleaned_typename == "Bot":
        return True
    cleaned = str(author_login or "").strip().lower()
    if not cleaned:
        return False
    if is_allowed_bot_author(cleaned, allowed_bot_logins=allowed_bot_logins):
        return True
    if cleaned_typename and cleaned_typename != "Bot":
        return False
    if is_dependabot_author(cleaned):
        return True
    if cleaned in KNOWN_BOT_AUTHOR_LOGINS:
        return True
    return cleaned.endswith("[bot]")


def has_human_review_or_comment(
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
) -> bool:
    """Return True when a PR has any human review approval/comment or truncated review/comment data (fail closed)."""
    if (
        not pr.reviews_complete
        or not pr.threads_complete
        or not pr.review_thread_comments_complete
        or not pr.comments_complete
    ):
        return True
    if pr.review_decision.upper() == "APPROVED":
        return True
    for review in pr.latest_reviews:
        if _is_automated_bot_login(
            review.author_login,
            allowed_bot_logins=allowed_bot_logins,
            author_typename=review.author_typename,
        ):
            continue
        if review.state.upper() in {"APPROVED", "CHANGES_REQUESTED", "COMMENTED"}:
            return True
    for thread_author_login, thread_author_typename in pr.review_thread_authors:
        if not _is_automated_bot_login(
            thread_author_login,
            allowed_bot_logins=allowed_bot_logins,
            author_typename=thread_author_typename,
        ):
            return True
    for comment in pr.comments:
        if not _is_automated_bot_login(
            comment.author_login,
            allowed_bot_logins=allowed_bot_logins,
            author_typename=comment.author_typename,
        ):
            return True
    return False


def evaluate_superseded_closure(
    pr: PullRequestSnapshot,
    duplicate_info: DuplicatePrInfo | None,
    lookup_merge_state: Any,
    *,
    close_superseded: bool = True,
    close_automated_duplicates: bool = False,
    allowed_bot_logins: Iterable[str] | None = None,
    preserve_duplicate_state: bool = False,
    inbound_merged_replacements: dict[int, PullRequestMergeState] | None = None,
    propagated_merged_replacement: PropagatedMergedReplacement | None = None,
    merged_by_branch_slug: dict[str, PullRequestMergeState] | None = None,
    open_prs_by_number: Mapping[int, PullRequestSnapshot | DuplicatePrCandidate] | None = None,
    fetch_pr_diff: Any = None,
    unique_files_out: list[str] | None = None,
) -> str | None:
    """Return a closure reason if an open non-draft PR is provably superseded, else None (fail closed)."""
    if (
        not close_superseded
        or pr.is_draft
        or pr.in_merge_queue
        or preserve_duplicate_state
        or pr.is_cross_repository
    ):
        return None
    if has_auto_close_opt_out_label(pr) or was_reopened_after_bot_closure(
        pr, allowed_bot_logins=allowed_bot_logins
    ):
        return None

    # Condition 0a: An explicit inbound replacement PR (Replaces/Supersedes #<pr.number>)
    # merged into the same base branch (closes even when changed_files is non-empty).
    direct_replacement = (
        inbound_merged_replacements.get(pr.number)
        if inbound_merged_replacements
        else None
    )
    if (
        direct_replacement is not None
        and direct_replacement.number != pr.number
        and direct_replacement.merged
        and direct_replacement.state.upper() == "MERGED"
        and direct_replacement.base_ref_name == pr.base_ref_name
    ):
        direct_target = (
            direct_replacement.replaces_pr_number
            if direct_replacement.replaces_pr_number is not None
            else extract_replaces_pr_number(direct_replacement.title)
        )
        if direct_target == pr.number:
            return (
                f"Explicitly replaced by merged PR #{direct_replacement.number} "
                f"on `{pr.base_ref_name}`"
            )

    # Condition 0b: Propagated merged replacement along an explicit supersession chain
    # (closes even when changed_files is non-empty) or to an empty-diff duplicate sibling.
    if propagated_merged_replacement is not None:
        merged_pr = propagated_merged_replacement.merged_pr
        if (
            merged_pr.number != pr.number
            and merged_pr.merged
            and merged_pr.state.upper() == "MERGED"
            and merged_pr.base_ref_name == pr.base_ref_name
        ):
            if propagated_merged_replacement.via_explicit_chain:
                if len(propagated_merged_replacement.chain) <= 1:
                    return (
                        f"Explicitly replaced by merged PR #{merged_pr.number} "
                        f"on `{pr.base_ref_name}`"
                    )
                via_text = " -> ".join(f"#{n}" for n in propagated_merged_replacement.chain)
                return (
                    f"Superseded by merged PR #{merged_pr.number} via explicit "
                    f"replacement chain ({via_text}) on `{pr.base_ref_name}`"
                )
            if pr.files_complete and not pr.changed_files:
                canonical_num = (
                    propagated_merged_replacement.chain[-1]
                    if propagated_merged_replacement.chain
                    else merged_pr.number
                )
                return (
                    f"Empty-diff duplicate of canonical PR #{canonical_num} "
                    f"superseded by merged PR #{merged_pr.number} on `{pr.base_ref_name}`"
                )

    # Fail closed on truncated file lists before any remaining automatic closure.
    if not pr.files_complete:
        return None
    # Never close a pull request whose open canonical sibling is still open unless
    # opt-in automated duplicate pre-merge closure is enabled and all safety criteria hold.
    # Zero-diff PRs whose canonical sibling is itself non-viable (empty/conflicting)
    # fall through to Condition 3 so empty PRs clean up in a single sweep.
    if (
        duplicate_info is not None
        and duplicate_info.canonical_pr_number is not None
        and not duplicate_info.superseded_by_merged_sibling
        and (duplicate_info.canonical_is_viable or bool(pr.changed_files))
    ):
        canonical_pr = (
            open_prs_by_number.get(duplicate_info.canonical_pr_number)
            if open_prs_by_number is not None
            else None
        )
        dup_files = _normalize_changed_files_set(pr.changed_files)
        canon_files = (
            _normalize_changed_files_set(canonical_pr.changed_files)
            if canonical_pr is not None and canonical_pr.files_complete
            else frozenset()
        )
        file_only_unique = (
            sorted(dup_files - canon_files)
            if canonical_pr is not None and canonical_pr.files_complete and bool(canon_files)
            else []
        )
        if file_only_unique and unique_files_out is not None:
            unique_files_out[:] = file_only_unique

        if (
            close_automated_duplicates
            and pr.base_ref_name == "main"
            and not pr.is_cross_repository
            and open_prs_by_number is not None
        ):
            dup_slug = extract_branch_slug(pr.head_ref_name)
            if (
                dup_slug
                and canonical_pr is not None
                and canonical_pr.number != pr.number
                and not canonical_pr.is_cross_repository
                and canonical_pr.base_ref_name == "main"
                and not canonical_pr.is_draft
                and canonical_pr.mergeable.upper() == "MERGEABLE"
                and canonical_pr.merge_state_status.upper() != "DIRTY"
                and not getattr(canonical_pr, "conflicting_files", ())
                and canonical_pr.files_complete
                and bool(canonical_pr.changed_files)
                and not has_human_review_or_comment(pr, allowed_bot_logins=allowed_bot_logins)
            ):
                # Never auto-close a PR that modifies files absent from the canonical PR.
                if file_only_unique:
                    return None

                canon_slug = extract_branch_slug(getattr(canonical_pr, "head_ref_name", ""))
                exact_branch_slug_match = bool(canon_slug) and dup_slug == canon_slug
                dup_title = normalize_pr_title(pr.title)
                canon_title = normalize_pr_title(canonical_pr.title)
                exact_title_match = bool(dup_title) and dup_title == canon_title
                jaccard, overlap = _compute_file_jaccard(dup_files, canon_files)
                high_file_overlap_match = (
                    overlap >= DUPLICATE_MIN_OVERLAPPING_FILES
                    and jaccard >= AUTOMATED_DUPLICATE_JACCARD_THRESHOLD
                )

                if not (exact_branch_slug_match or exact_title_match or high_file_overlap_match):
                    return None

                diff_cmp: DiffSubsetComparison | None = None
                if callable(fetch_pr_diff):
                    dup_diff = fetch_pr_diff(pr.number)
                    canon_diff = fetch_pr_diff(canonical_pr.number)
                    if dup_diff is not None and canon_diff is not None:
                        diff_cmp = compare_unified_diffs(dup_diff, canon_diff)

                if diff_cmp is not None and not diff_cmp.is_subset:
                    if unique_files_out is not None and diff_cmp.unique_files:
                        unique_files_out[:] = list(diff_cmp.unique_files)
                    return None

                if exact_branch_slug_match:
                    if diff_cmp is not None:
                        kind = (
                            "verified byte-identical diff"
                            if diff_cmp.is_identical
                            else "verified strict file-and-hunk subset"
                        )
                        return (
                            f"Automated duplicate of open mergeable canonical PR #{canonical_pr.number} "
                            f"(matching branch slug `{dup_slug}`, {kind}) on `main`"
                        )
                    return (
                        f"Automated duplicate of open mergeable canonical PR #{canonical_pr.number} "
                        f"(matching branch slug `{dup_slug}`) on `main`"
                    )
                if exact_title_match:
                    if diff_cmp is not None:
                        kind = (
                            "verified byte-identical diff"
                            if diff_cmp.is_identical
                            else "verified strict file-and-hunk subset"
                        )
                        return (
                            f"Automated duplicate of open mergeable canonical PR #{canonical_pr.number} "
                            f"matching normalized title ({kind}) on `main`"
                        )
                    return (
                        f"Automated duplicate of open mergeable canonical PR #{canonical_pr.number} "
                        "matching normalized title on `main`"
                    )
                if high_file_overlap_match and diff_cmp is not None and diff_cmp.is_subset:
                    kind = (
                        "verified byte-identical diff"
                        if diff_cmp.is_identical
                        else "verified strict file-and-hunk subset"
                    )
                    return (
                        f"Automated duplicate of open mergeable canonical PR #{canonical_pr.number} "
                        f"(high file overlap Jaccard={jaccard:.2f}, {kind}) on `main`"
                    )
        return None

    # Condition 2a: GraphQL confirms recorded canonical sibling merged into main
    # (qualifies even when changed_files is non-empty).
    recorded_canonical = extract_recorded_canonical_pr_number(
        pr, allowed_bot_logins=allowed_bot_logins
    )
    if (
        recorded_canonical is not None
        and recorded_canonical != pr.number
        and pr.base_ref_name == "main"
        and callable(lookup_merge_state)
    ):
        canonical_state = lookup_merge_state(recorded_canonical)
        if (
            canonical_state is not None
            and canonical_state.merged
            and canonical_state.state.upper() == "MERGED"
            and canonical_state.base_ref_name == "main"
        ):
            return f"Recorded canonical sibling PR #{recorded_canonical} merged into `main`"

    # Condition 2b: Exact normalized branch-slug sibling merged into main
    # (qualifies even when changed_files is non-empty).
    branch_slug = extract_branch_slug(pr.head_ref_name)
    if branch_slug and pr.base_ref_name == "main" and merged_by_branch_slug:
        merged_slug_pr = merged_by_branch_slug.get(branch_slug)
        if (
            merged_slug_pr is not None
            and merged_slug_pr.number != pr.number
            and merged_slug_pr.merged
            and merged_slug_pr.state.upper() == "MERGED"
            and merged_slug_pr.base_ref_name == "main"
        ):
            return (
                f"Sibling PR #{merged_slug_pr.number} with matching branch slug "
                f"`{branch_slug}` merged into `main`"
            )

    # Remaining heuristics require a complete empty PR diff.
    if pr.changed_files:
        return None

    # Condition 1: GraphQL confirms (Replaces #N) target merged into the same base branch.
    replaces_target = (
        pr.replaces_pr_number
        if pr.replaces_pr_number is not None
        else extract_replaces_pr_number(pr.title)
    )
    if replaces_target is not None and replaces_target != pr.number and callable(lookup_merge_state):
        target_state = lookup_merge_state(replaces_target)
        if (
            target_state is not None
            and target_state.merged
            and target_state.base_ref_name == pr.base_ref_name
        ):
            return (
                f"Target PR #{replaces_target} referenced by `Replaces #{replaces_target}` "
                f"merged into `{pr.base_ref_name}`"
            )

    # Condition 3: Complete diff against main has zero changed files and no human review/comment.
    if (
        not preserve_duplicate_state
        and pr.base_ref_name == "main"
        and pr.files_complete
        and len(pr.changed_files) == 0
        and not has_human_review_or_comment(pr, allowed_bot_logins=allowed_bot_logins)
    ):
        if LABEL_DUPLICATE_PR in pr.labels:
            return "PR has 0 changed files against `main` while labeled `duplicate-pr`"
        return "PR has 0 changed files against `main` with no human review or comment"

    return None


def classify_pr(
    pr: PullRequestSnapshot,
    required_checks: Sequence[str],
    stale_threshold: int = DEFAULT_STALE_THRESHOLD,
    *,
    duplicate_info: DuplicatePrInfo | None = None,
    close_reason: str | None = None,
) -> AuditDecision:
    """Classify an open non-draft PR and compute desired labels and auto-merge eligibility."""
    mergeable = pr.mergeable.upper()
    merge_state = pr.merge_state_status.upper()

    is_conflicting = (
        mergeable == "CONFLICTING"
        or merge_state == "DIRTY"
        or bool(pr.conflicting_files)
    )
    is_stale = pr.behind_by is not None and pr.behind_by >= stale_threshold
    if pr.is_draft:
        draft_labels: set[str] = set()
        if is_conflicting:
            draft_labels.add(LABEL_MERGE_CONFLICT)
        if is_stale:
            draft_labels.add(LABEL_STALE_BRANCH)
        return AuditDecision(
            classification="conflicting" if is_conflicting else "draft",
            is_conflicting=is_conflicting,
            is_stale=is_stale,
            is_excluded=False,
            exclusion_reasons=(),
            passing_checks=(),
            failing_checks=(),
            pending_checks=(),
            unresolved_thread_count=0,
            behind_by=pr.behind_by,
            conflicting_files=pr.conflicting_files,
            desired_labels=frozenset(draft_labels),
            should_enable_auto_merge=False,
            waiting_reasons=(),
            review_decision="",
            changes_requested_by=(),
            has_blocking_review=False,
            should_disable_auto_merge=False,
            is_empty_diff=False,
            should_direct_merge=False,
            active_pending_checks=(),
            missing_checks=(),
            is_duplicate=False,
            duplicate_info=None,
            should_close=False,
            close_reason=None,
        )
    is_empty_diff = pr.files_complete and len(pr.changed_files) == 0
    # Preserve an explicit label unless a previous bot triage identifies its source.
    manual_duplicate_label = (
        LABEL_DUPLICATE_PR in pr.labels
        and extract_recorded_canonical_pr_number(pr) is None
    )
    if manual_duplicate_label and duplicate_info is None:
        duplicate_info = DuplicatePrInfo(canonical_pr_number=None, preserved_without_siblings=True)
    is_duplicate = duplicate_info is not None
    should_close = bool(close_reason) and not pr.is_draft and not pr.in_merge_queue
    effective_close_reason = close_reason if should_close else None

    exclusion_reasons: list[str] = []

    passing_checks, failing_checks, active_pending_checks, missing_checks = (
        evaluate_required_checks_detailed(
            required_checks,
            pr.check_contexts,
        )
    )
    active_pending_set = set(active_pending_checks)
    missing_set = set(missing_checks)
    pending_checks = tuple(
        check_name
        for check_name in required_checks
        if check_name in active_pending_set or check_name in missing_set
    )
    latest_check_contexts = _latest_check_contexts_by_name(pr.check_contexts)
    has_skipped_required_check = any(
        _is_skipped_check_run(latest_check_contexts.get(check_name))
        for check_name in required_checks
    )
    if pr.is_cross_repository:
        exclusion_reasons.append("PR originates from an external fork")
    if not pr.files_complete:
        exclusion_reasons.append("Changed file list was truncated; failing closed for safety")

    is_excluded = bool(exclusion_reasons)

    desired_labels: set[str] = set()
    if is_conflicting:
        desired_labels.add(LABEL_MERGE_CONFLICT)
    if is_stale:
        desired_labels.add(LABEL_STALE_BRANCH)
    if is_excluded:
        desired_labels.add(LABEL_AUTO_MERGE_EXCLUDED)
    has_open_viable_canonical = (
        duplicate_info is not None
        and duplicate_info.canonical_pr_number is not None
        and duplicate_info.canonical_is_viable
    )
    if is_duplicate and (
        has_open_viable_canonical
        or is_empty_diff
        or manual_duplicate_label
        or duplicate_info.preserved_without_siblings
        or duplicate_info.superseded_by_merged_sibling
    ):
        desired_labels.add(LABEL_DUPLICATE_PR)

    waiting_reasons: list[str] = []
    if should_close and effective_close_reason:
        waiting_reasons.append(
            f"Superseded and scheduled for automatic closure: {effective_close_reason}"
        )
    if is_duplicate and duplicate_info is not None:
        if duplicate_info.canonical_pr_number is not None:
            waiting_reasons.append(
                f"Duplicate of canonical PR #{duplicate_info.canonical_pr_number} "
                "(paused from auto-merge and branch updates)"
            )
        else:
            waiting_reasons.append(
                "Marked as duplicate-pr (paused from auto-merge and branch updates pending full sweep)"
            )
    if is_empty_diff:
        waiting_reasons.append(
            f"PR has 0 changed files relative to `{pr.base_ref_name}` (changes may already be landed; close or rebase if obsolete)"
        )
    if mergeable != "MERGEABLE":
        waiting_reasons.append(f"GitHub mergeability is {mergeable or 'UNKNOWN'}")
    if not pr.check_contexts_complete:
        waiting_reasons.append("Status check context list was truncated; failing closed")
    if failing_checks:
        waiting_reasons.append(f"Failing required check(s): {', '.join(failing_checks)}")
    if pending_checks:
        waiting_reasons.append(f"Pending/missing required check(s): {', '.join(pending_checks)}")
    if not pr.threads_complete:
        waiting_reasons.append("Review thread list was truncated; failing closed")
    elif pr.unresolved_thread_count > 0:
        waiting_reasons.append(
            f"{pr.unresolved_thread_count} unresolved review thread(s)"
        )

    review_decision = pr.review_decision.upper()
    changes_requested_by = tuple(
        sorted(
            {
                f"@{review.author_login}" if review.author_login else "unknown reviewer"
                for review in pr.latest_reviews
                if review.state.upper() == "CHANGES_REQUESTED"
            }
        )
    )
    has_blocking_review = (
        not pr.reviews_complete
        or bool(changes_requested_by)
        or review_decision == "CHANGES_REQUESTED"
    )
    if not pr.reviews_complete:
        waiting_reasons.append("Review list was truncated; failing closed")
    if changes_requested_by:
        waiting_reasons.append(
            f"Changes requested by: {', '.join(changes_requested_by)}"
        )
    elif review_decision == "CHANGES_REQUESTED":
        waiting_reasons.append("GitHub review decision is CHANGES_REQUESTED")

    if is_conflicting:
        classification = "conflicting"
    elif is_excluded:
        classification = "excluded"
    elif not waiting_reasons:
        classification = "queue-eligible"
    else:
        classification = "waiting"

    is_eager_auto_merge_eligible = (
        not pr.is_draft
        and not is_conflicting
        and not is_excluded
        and not is_duplicate
        and not should_close
        and not is_empty_diff
        and mergeable == "MERGEABLE"
        and pr.check_contexts_complete
        and pr.threads_complete
        and pr.reviews_complete
        and pr.unresolved_thread_count == 0
        and not has_blocking_review
        and not failing_checks
        and not has_skipped_required_check
        and bool(pending_checks)
    )
    is_auto_merge_safe = (
        not is_duplicate
        and not should_close
        and (
            (classification == "queue-eligible" and not pr.is_draft)
            or is_eager_auto_merge_eligible
        )
    )

    should_direct_merge = (
        not pr.is_draft
        and not is_duplicate
        and not should_close
        and classification == "queue-eligible"
        and merge_state in ("CLEAN", "UNSTABLE")
        and not pr.in_merge_queue
        and bool(pr.head_ref_oid)
    )
    should_enable_auto_merge = (
        is_auto_merge_safe
        and not should_direct_merge
        and merge_state not in ("CLEAN", "UNSTABLE")
        and not pr.auto_merge_enabled
        and not pr.in_merge_queue
    )
    should_disable_auto_merge = (
        not is_auto_merge_safe
        and pr.auto_merge_enabled
    )

    return AuditDecision(
        classification=classification,
        is_conflicting=is_conflicting,
        is_stale=is_stale,
        is_excluded=is_excluded,
        exclusion_reasons=tuple(exclusion_reasons),
        passing_checks=passing_checks,
        failing_checks=failing_checks,
        pending_checks=pending_checks,
        unresolved_thread_count=pr.unresolved_thread_count,
        behind_by=pr.behind_by,
        conflicting_files=pr.conflicting_files,
        desired_labels=frozenset(desired_labels),
        should_enable_auto_merge=should_enable_auto_merge,
        waiting_reasons=tuple(waiting_reasons),
        review_decision=review_decision,
        changes_requested_by=changes_requested_by,
        has_blocking_review=has_blocking_review,
        should_disable_auto_merge=should_disable_auto_merge,
        is_empty_diff=is_empty_diff,
        should_direct_merge=should_direct_merge,
        active_pending_checks=active_pending_checks,
        missing_checks=missing_checks,
        is_duplicate=is_duplicate,
        duplicate_info=duplicate_info,
        should_close=should_close,
        close_reason=effective_close_reason,
    )


def render_triage_comment(
    decision: AuditDecision,
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    branch_update_marker: str | None = None,
) -> str:
    """Render a deterministic Markdown triage comment containing ``COMMENT_MARKER``."""
    lines: list[str] = [
        COMMENT_MARKER,
        "### Automated PR Conflict & Merge Queue Triage",
        "",
        f"- **Status**: `{decision.classification}`",
    ]
    if decision.behind_by is not None:
        drift_note = " (stale)" if decision.is_stale else ""
        lines.append(
            f"- **Drift behind `{pr.base_ref_name}`**: {decision.behind_by} commit(s){drift_note}"
        )

    if decision.is_conflicting:
        lines.append("")
        lines.append("#### Merge Conflicts Detected")
        lines.append(
            f"This branch conflicts with `{pr.base_ref_name}` and cannot enter the Merge Queue until resolved."
        )
        if decision.conflicting_files:
            lines.append("")
            lines.append("Conflicting files:")
            for path in decision.conflicting_files:
                lines.append(f"- `{path}`")
        else:
            lines.append("")
            lines.append(
                "Merge `origin/main` into your branch locally to inspect and resolve the conflicting files."
            )

    if decision.should_close and decision.close_reason:
        lines.append("")
        lines.append("#### Closed as Superseded")
        lines.append(
            f"Closing this superseded pull request: {decision.close_reason}. "
            "Active pull request CI runs are being cancelled. "
            "If this branch contains unique follow-up work, reopen this PR or add the `keep-open` label to prevent automatic closure."
        )
        lines.append(AUTO_CLOSE_COMMENT_MARKER)

    if decision.is_duplicate and decision.duplicate_info is not None:
        dup = decision.duplicate_info
        lines.append("")
        lines.append("#### Duplicate Pull Request Detected")
        if dup.canonical_pr_number is not None:
            lines.append(
                f"This PR appears to duplicate canonical PR #{dup.canonical_pr_number}. "
                "Automated branch updates and auto-merge are paused while the canonical PR remains open."
            )
            lines.append(f"- **Canonical PR**: #{dup.canonical_pr_number}")
            other_siblings = [n for n in dup.sibling_pr_numbers if n != dup.canonical_pr_number]
            if other_siblings:
                siblings_text = ", ".join(f"#{n}" for n in other_siblings)
                lines.append(f"- **Other duplicate sibling(s)**: {siblings_text}")
            lines.append(f"- **Match reason**: {format_duplicate_match_reason(dup)}")
            if dup.unique_files and not decision.should_close:
                lines.append("- **Unique files to preserve (manual salvage required)**:")
                for unique_path in dup.unique_files:
                    lines.append(f"  - `{unique_path}`")
        else:
            lines.append(
                "Existing `duplicate-pr` status was preserved during single-PR audit; "
                "automated branch updates and auto-merge remain paused until the next full sweep."
            )

    if decision.is_excluded:
        lines.append("")
        lines.append("#### Auto-Merge Excluded")
        lines.append(
            "This PR is excluded from automatic Merge Queue enrollment and requires manual maintainer review/merge:"
        )
        for reason in decision.exclusion_reasons:
            lines.append(f"- {reason}")

    if decision.is_empty_diff:
        lines.append("")
        lines.append("#### Empty Diff Detected")
        lines.append(
            f"This PR has 0 changed files relative to `{pr.base_ref_name}` — its changes appear to have already landed. "
            "Auto-merge will not be enabled; close this PR if it is obsolete."
        )

    if decision.classification == "waiting" and decision.waiting_reasons:
        lines.append("")
        lines.append("#### Waiting Before Merge Queue")
        for reason in decision.waiting_reasons:
            lines.append(f"- {reason}")
        if (
            (pr.auto_merge_enabled and not decision.should_disable_auto_merge)
            or decision.should_enable_auto_merge
        ):
            lines.append("")
            lines.append(
                "Auto-merge is enabled so GitHub will merge this PR automatically once pending required checks pass."
            )

    if decision.classification == "queue-eligible":
        lines.append("")
        lines.append("#### Merge Queue Ready")
        if pr.in_merge_queue:
            lines.append("This PR is currently in the GitHub Merge Queue.")
        elif decision.should_direct_merge:
            merge_state_label = pr.merge_state_status.upper() or "CLEAN"
            lines.append(
                f"All required checks passed with zero unresolved review threads and no blocking reviews; this PR is in `{merge_state_label}` status and eligible for guarded direct merge."
            )
        elif pr.auto_merge_enabled or decision.should_enable_auto_merge:
            lines.append(
                "All required checks passed with zero unresolved review threads and no blocking reviews; auto-merge is enabled for Merge Queue."
            )
        elif pr.merge_state_status.upper() in ("CLEAN", "UNSTABLE"):
            merge_state_label = pr.merge_state_status.upper()
            lines.append(
                f"All required checks passed with zero unresolved review threads and no blocking reviews; this PR is already in `{merge_state_label}` status and ready for direct merge."
            )

    rejected_rebase_sha = detect_dependabot_rebase_rejection(
        pr, allowed_bot_logins=allowed_bot_logins
    )
    if rejected_rebase_sha is not None:
        lines.append("")
        lines.append("#### Dependabot Update Guidance")
        lines.append(
            "A previous automated `@dependabot rebase` command was rejected by Dependabot "
            "(`only users with push access`)."
        )
        lines.append(
            "- A maintainer with push access can comment `@dependabot rebase` manually "
            "(or configure the optional `DEPENDABOT_REBASE_TOKEN` repository secret) to trigger a rebase."
        )
        lines.append(
            f"- If checks remain blocked by Gradle dependency verification metadata drift, "
            f"run the `refresh-verification-metadata.yml` workflow via `workflow_dispatch` for PR #{pr.number}."
        )
    elif (
        is_dependabot_author(pr.author_login)
        and decision.is_stale
        and decision.is_conflicting
        and decision.failing_checks
    ):
        lines.append("")
        lines.append("#### Dependabot Update Guidance")
        lines.append(
            "Automatic `update-branch` cannot update this Dependabot PR while merge conflicts exist."
        )
        lines.append(
            "- A maintainer with push access can comment `@dependabot rebase` manually "
            "(or configure `DEPENDABOT_REBASE_TOKEN`), and run `refresh-verification-metadata.yml` "
            f"for PR #{pr.number} if Gradle dependency verification metadata drift persists."
        )

    if branch_update_marker:
        lines.append("")
        lines.append(branch_update_marker.strip())

    return "\n".join(lines) + "\n"


def _normalize_allowed_bot_logins(
    allowed_bot_logins: Iterable[str] | None = None,
) -> frozenset[str]:
    """Normalize allowed bot logins to match both GraphQL (`name`) and REST (`name[bot]`) forms."""
    raw_logins = DEFAULT_BOT_AUTHOR_LOGINS if allowed_bot_logins is None else allowed_bot_logins
    normalized: set[str] = set()
    for login in raw_logins:
        cleaned = str(login).strip().lower()
        if not cleaned:
            continue
        normalized.add(cleaned)
        if cleaned.endswith("[bot]"):
            base = cleaned[:-5]
            if base:
                normalized.add(base)
        else:
            normalized.add(f"{cleaned}[bot]")
    return frozenset(normalized)


def is_allowed_bot_author(
    author_login: str,
    allowed_bot_logins: Iterable[str] | None = None,
) -> bool:
    """Return True only when author_login matches an allowed audit bot login."""
    cleaned = str(author_login or "").strip().lower()
    if not cleaned:
        return False
    return cleaned in _normalize_allowed_bot_logins(allowed_bot_logins)


def is_dependabot_author(author_login: str) -> bool:
    """Return True when author_login matches Dependabot (`dependabot` or `dependabot[bot]`)."""
    cleaned = str(author_login or "").strip().lower()
    return cleaned in DEPENDABOT_AUTHOR_LOGINS


def format_branch_update_marker(
    head_ref_oid: str,
    updated_at: datetime | None = None,
) -> str:
    """Build the hidden HTML marker embedding the PR head SHA and UTC timestamp for refresh cooldown."""
    ts = (
        updated_at.astimezone(timezone.utc)
        if updated_at is not None and updated_at.tzinfo is not None
        else (
            updated_at.replace(tzinfo=timezone.utc)
            if updated_at is not None
            else datetime.now(timezone.utc)
        )
    )
    iso_ts = ts.replace(microsecond=0).strftime("%Y-%m-%dT%H:%M:%SZ")
    return f"{BRANCH_UPDATE_MARKER_PREFIX}{head_ref_oid}@{iso_ts} -->"


def _extract_latest_branch_update_marker(
    comments: Sequence[ExistingComment],
    *,
    allowed_bot_logins: Iterable[str] | None = None,
) -> str | None:
    """Return the latest durable branch-update marker from an allowed bot comment, if any."""
    latest: str | None = None
    for comment in comments:
        if not is_allowed_bot_author(comment.author_login, allowed_bot_logins=allowed_bot_logins):
            continue
        for match in _BRANCH_UPDATE_MARKER_RE.finditer(comment.body):
            latest = match.group(0)
    return latest


def format_dependabot_rebase_marker(head_ref_oid: str) -> str:
    """Build the hidden HTML marker embedding the PR head SHA for rebase idempotency."""
    return f"{DEPENDABOT_REBASE_MARKER_PREFIX}{head_ref_oid} -->"


def render_dependabot_rebase_comment(head_ref_oid: str) -> str:
    """Render an idempotent `@dependabot rebase` comment tagged with the current head SHA."""
    return f"@dependabot rebase\n\n{format_dependabot_rebase_marker(head_ref_oid)}\n"


def _parse_iso_timestamp(value: str) -> datetime | None:
    """Parse an ISO-8601 timestamp string into a UTC-aware datetime, or None if invalid."""
    cleaned = str(value or "").strip()
    if not cleaned:
        return None
    if cleaned.endswith(("Z", "z")):
        cleaned = cleaned[:-1] + "+00:00"
    try:
        parsed = datetime.fromisoformat(cleaned)
    except ValueError:
        return None
    if parsed.tzinfo is None:
        return parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc)


def detect_dependabot_rebase_rejection(
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
) -> str | None:
    """Return the rejected head SHA if Dependabot rejected the latest bot rebase command."""
    last_marker_idx: int | None = None
    last_marker_sha: str | None = None
    last_marker_ts: datetime | None = None

    for idx, comment in enumerate(pr.comments):
        if not is_allowed_bot_author(comment.author_login, allowed_bot_logins=allowed_bot_logins):
            continue
        match = _DEPENDABOT_REBASE_MARKER_RE.search(comment.body)
        if not match:
            continue
        last_marker_idx = idx
        last_marker_sha = match.group(1)
        last_marker_ts = _parse_iso_timestamp(comment.created_at)

    if last_marker_idx is None or last_marker_sha is None:
        return None

    for reply in pr.comments[last_marker_idx + 1 :]:
        if not is_dependabot_author(reply.author_login):
            continue
        if DEPENDABOT_REBASE_REJECTION_PHRASE not in reply.body.lower():
            continue
        reply_ts = _parse_iso_timestamp(reply.created_at)
        if last_marker_ts is not None and reply_ts is not None and reply_ts < last_marker_ts:
            continue
        return last_marker_sha

    return None


def _normalize_utc_now(now: datetime | None) -> datetime:
    if now is None:
        return datetime.now(timezone.utc)
    if now.tzinfo is None:
        return now.replace(tzinfo=timezone.utc)
    return now.astimezone(timezone.utc)


def _is_branch_refresh_suppressed(
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    now: datetime | None = None,
    cooldown_hours: float = DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS,
) -> bool:
    """Return True if a recent bot branch-update or rebase marker suppresses refreshing this PR."""
    current_time = _normalize_utc_now(now)
    cooldown = timedelta(hours=cooldown_hours) if cooldown_hours > 0 else timedelta(0)

    for comment in pr.comments:
        if not is_allowed_bot_author(comment.author_login, allowed_bot_logins=allowed_bot_logins):
            continue
        for match in _BRANCH_UPDATE_MARKER_RE.finditer(comment.body):
            marker_sha = match.group(1)
            marker_ts_raw = match.group(2)
            if marker_sha == pr.head_ref_oid:
                return True
            if cooldown > timedelta(0):
                marker_ts = (
                    _parse_iso_timestamp(marker_ts_raw)
                    if marker_ts_raw
                    else _parse_iso_timestamp(comment.created_at)
                )
                if marker_ts is not None and (current_time - marker_ts) < cooldown:
                    return True
        rebase_match = _DEPENDABOT_REBASE_MARKER_RE.search(comment.body)
        if rebase_match:
            if rebase_match.group(1) == pr.head_ref_oid:
                return True
            if cooldown > timedelta(0):
                comment_ts = _parse_iso_timestamp(comment.created_at)
                if comment_ts is not None and (current_time - comment_ts) < cooldown:
                    return True

    return False


def _last_branch_refresh_timestamp(
    pr: PullRequestSnapshot,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
) -> datetime | None:
    """Return the latest UTC timestamp of a prior bot branch refresh or rebase marker, or None."""
    latest: datetime | None = None
    for comment in pr.comments:
        if not is_allowed_bot_author(comment.author_login, allowed_bot_logins=allowed_bot_logins):
            continue
        for match in _BRANCH_UPDATE_MARKER_RE.finditer(comment.body):
            marker_ts_raw = match.group(2)
            marker_ts = (
                _parse_iso_timestamp(marker_ts_raw)
                if marker_ts_raw
                else _parse_iso_timestamp(comment.created_at)
            )
            if marker_ts is not None and (latest is None or marker_ts > latest):
                latest = marker_ts
        if _DEPENDABOT_REBASE_MARKER_RE.search(comment.body):
            comment_ts = _parse_iso_timestamp(comment.created_at)
            if comment_ts is not None and (latest is None or comment_ts > latest):
                latest = comment_ts
    return latest


def is_zero_check_stalled_pr(
    pr: PullRequestSnapshot,
    decision: AuditDecision,
    *,
    now: datetime | None = None,
    grace_minutes: float = DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES,
    recover_stalled: bool = False,
    allow_auto_recover: bool = False,
) -> bool:
    """Return True if a PR has zero check contexts or only unrun/skipped required checks and qualifies for recovery."""
    has_zero_check_contexts = (
        len(pr.check_contexts) == 0
        and pr.check_contexts_complete
        and not _has_active_checks(pr.check_contexts)
    )
    has_only_unrun_required_checks = (
        not pr.is_draft
        and pr.check_contexts_complete
        and not _has_active_checks(pr.check_contexts)
        and not decision.passing_checks
        and not decision.failing_checks
        and not decision.active_pending_checks
        and bool(decision.missing_checks)
    )
    if not (has_zero_check_contexts or has_only_unrun_required_checks):
        return False
    if not decision.is_stale and (pr.behind_by is None or pr.behind_by <= 0):
        return False
    if recover_stalled:
        return True
    if not allow_auto_recover:
        return False
    reference_ts = _parse_iso_timestamp(pr.head_commit_committed_at) or _parse_iso_timestamp(
        pr.updated_at
    )
    if reference_ts is None:
        return False
    current_time = _normalize_utc_now(now)
    grace = timedelta(minutes=max(0.0, grace_minutes))
    return (current_time - reference_ts) >= grace


def branch_refresh_priority_key(
    pr: PullRequestSnapshot,
    decision: AuditDecision,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    is_zero_check_stalled: bool = False,
) -> tuple[int, int, float, int]:
    """Return a deterministic sort key ranking branch-refresh candidates by readiness tier and recency.

    Tier order:
      0 - Passing non-excluded PRs
      1 - Zero-check stalled non-excluded PRs
      2 - Failing non-excluded PRs
      3 - auto-merge-excluded PRs

    Within each tier, never-refreshed PRs come first, followed by oldest previous
    refresh timestamp, with ascending PR number as a deterministic tie-breaker.
    """
    if decision.is_excluded:
        tier = 3
    elif is_zero_check_stalled:
        tier = 1
    elif decision.failing_checks:
        tier = 2
    else:
        tier = 0
    last_refresh = _last_branch_refresh_timestamp(pr, allowed_bot_logins=allowed_bot_logins)
    if last_refresh is None:
        return (tier, 0, 0.0, pr.number)
    return (tier, 1, last_refresh.timestamp(), pr.number)


def should_update_stale_branch(
    pr: PullRequestSnapshot,
    decision: AuditDecision,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    now: datetime | None = None,
    cooldown_hours: float = DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS,
    branch_update_client_configured: bool = True,
    recover_stalled: bool = False,
    auto_recover_stalled: bool = False,
    stalled_grace_minutes: float = DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES,
) -> bool:
    """Return True if an open, non-draft, same-repo, MERGEABLE stale PR should be refreshed via update-branch."""
    if not branch_update_client_configured:
        return False
    if pr.is_draft or pr.is_cross_repository:
        return False
    if decision.is_duplicate or decision.should_close:
        return False
    is_manual_zero_check_recovery = is_zero_check_stalled_pr(
        pr,
        decision,
        now=now,
        grace_minutes=stalled_grace_minutes,
        recover_stalled=recover_stalled,
        allow_auto_recover=False,
    )
    is_auto_zero_check_recovery = (
        not is_manual_zero_check_recovery
        and is_zero_check_stalled_pr(
            pr,
            decision,
            now=now,
            grace_minutes=stalled_grace_minutes,
            recover_stalled=False,
            allow_auto_recover=auto_recover_stalled,
        )
    )
    is_zero_check_recovery = is_manual_zero_check_recovery or is_auto_zero_check_recovery
    if is_zero_check_recovery:
        if not decision.is_stale and (pr.behind_by is None or pr.behind_by <= 0):
            return False
    elif not decision.is_stale:
        return False
    if (
        decision.is_conflicting
        or pr.mergeable.upper() != "MERGEABLE"
        or pr.merge_state_status.upper() == "DIRTY"
    ):
        return False
    if (
        _has_active_checks(pr.check_contexts)
        or decision.active_pending_checks
        or pr.in_merge_queue
        or not pr.check_contexts_complete
    ):
        return False
    if decision.pending_checks and not is_zero_check_recovery:
        return False
    if decision.should_direct_merge:
        return False
    if not pr.head_ref_oid:
        return False

    return not _is_branch_refresh_suppressed(
        pr,
        allowed_bot_logins=allowed_bot_logins,
        now=now,
        cooldown_hours=0.0 if is_manual_zero_check_recovery else cooldown_hours,
    )


def should_request_dependabot_rebase(
    pr: PullRequestSnapshot,
    decision: AuditDecision,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    now: datetime | None = None,
    cooldown_hours: float = DEFAULT_DEPENDABOT_REBASE_COOLDOWN_HOURS,
    use_update_branch: bool = False,
) -> bool:
    """Return True if a stale PR should be updated via update-branch or rebased via @dependabot rebase."""
    if decision.is_duplicate or decision.should_close:
        return False
    if use_update_branch:
        return should_update_stale_branch(
            pr,
            decision,
            allowed_bot_logins=allowed_bot_logins,
            now=now,
            cooldown_hours=cooldown_hours,
        )
    if pr.is_draft or not is_dependabot_author(pr.author_login):
        return False
    if not decision.is_stale or not decision.failing_checks:
        return False
    if (
        decision.pending_checks
        or _has_active_checks(pr.check_contexts)
        or pr.in_merge_queue
        or not pr.check_contexts_complete
    ):
        return False
    if not pr.head_ref_oid:
        return False

    return not _is_branch_refresh_suppressed(
        pr,
        allowed_bot_logins=allowed_bot_logins,
        now=now,
        cooldown_hours=cooldown_hours,
    )


def _extract_http_status_code(exc: Exception) -> int | None:
    """Extract an HTTP status code from urllib HTTPError or GitHubClient RuntimeError."""
    if isinstance(exc, urllib.error.HTTPError):
        return int(exc.code)
    message = str(exc)
    lowered = message.lower()
    for code in (403, 404, 409, 422):
        if f"({code})" in message or f"http {code}" in lowered:
            return code
    return None


def _normalize_triage_comment_for_churn_check(body: str) -> str:
    """Normalize only the numeric behind_by count so drift-only updates are suppressed."""
    normalized = body.replace("\r\n", "\n").strip()
    return _DRIFT_LINE_COUNT_RE.sub(r"\1<N>\2", normalized)


def plan_actions(
    pr: PullRequestSnapshot,
    decision: AuditDecision,
    *,
    allowed_bot_logins: Iterable[str] | None = None,
    allow_dependabot_rebase: bool = True,
    allow_branch_update: bool | None = None,
    now: datetime | None = None,
    rebase_cooldown_hours: float = DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS,
    branch_update_cooldown_hours: float | None = None,
    use_update_branch: bool = True,
    branch_update_client_configured: bool = True,
    recover_stalled: bool = False,
    auto_recover_stalled: bool = False,
    stalled_grace_minutes: float = DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES,
    local_conflict_check_clean: bool = False,
) -> AuditActionPlan:
    """Compute idempotent label, comment, auto-merge, direct-merge, and branch refresh mutations."""
    current_time = _normalize_utc_now(now)
    effective_allow_refresh = (
        allow_branch_update if allow_branch_update is not None else allow_dependabot_rebase
    )
    effective_cooldown_hours = (
        branch_update_cooldown_hours
        if branch_update_cooldown_hours is not None
        else rebase_cooldown_hours
    )

    current_labels = set(pr.labels)
    preserve_unknown_merge_conflict = (
        pr.mergeable.upper() in ("", "UNKNOWN")
        and not local_conflict_check_clean
        and LABEL_MERGE_CONFLICT in current_labels
    )
    if pr.is_draft:
        desired_draft_labels = set(decision.desired_labels & DRAFT_MANAGED_LABELS)
        if preserve_unknown_merge_conflict:
            desired_draft_labels.add(LABEL_MERGE_CONFLICT)
        labels_to_add = tuple(sorted(desired_draft_labels - current_labels))
        labels_to_remove = tuple(
            sorted((current_labels & DRAFT_MANAGED_LABELS) - desired_draft_labels)
        )
        return AuditActionPlan(
            labels_to_add=labels_to_add,
            labels_to_remove=labels_to_remove,
        )
    managed_names = set(MANAGED_LABELS.keys())

    if decision.should_close:
        labels_to_add = ()
        labels_to_remove = ()
    else:
        labels_to_add = tuple(sorted(decision.desired_labels - current_labels))
        removable_labels = (current_labels & managed_names) - decision.desired_labels
        if preserve_unknown_merge_conflict:
            removable_labels.discard(LABEL_MERGE_CONFLICT)
        if (
            decision.duplicate_info is not None
            and decision.duplicate_info.superseded_by_merged_sibling
        ):
            removable_labels.discard(LABEL_DUPLICATE_PR)
        labels_to_remove = tuple(sorted(removable_labels))

    existing_bot_comments = [
        c
        for c in pr.comments
        if COMMENT_MARKER in c.body
        and is_allowed_bot_author(c.author_login, allowed_bot_logins=allowed_bot_logins)
    ]
    existing_branch_update_marker = _extract_latest_branch_update_marker(
        existing_bot_comments,
        allowed_bot_logins=allowed_bot_logins,
    )
    dependabot_rebase_rejected = (
        detect_dependabot_rebase_rejection(pr, allowed_bot_logins=allowed_bot_logins)
        is not None
    )
    needs_triage_comment = (
        decision.should_close
        or decision.is_conflicting
        or decision.is_stale
        or decision.is_excluded
        or decision.is_empty_diff
        or decision.has_blocking_review
        or decision.should_disable_auto_merge
        or dependabot_rebase_rejected
        or (
            decision.is_duplicate
            and not (
                decision.duplicate_info is not None
                and decision.duplicate_info.preserved_without_siblings
            )
        )
    )

    request_branch_update = False
    branch_update_method = "none"
    dependabot_rebase_comment_body: str | None = None
    branch_update_marker: str | None = None

    if effective_allow_refresh:
        if (
            not use_update_branch
            and is_dependabot_author(pr.author_login)
            and should_request_dependabot_rebase(
                pr,
                decision,
                allowed_bot_logins=allowed_bot_logins,
                now=current_time,
                cooldown_hours=effective_cooldown_hours,
                use_update_branch=False,
            )
        ):
            request_branch_update = True
            branch_update_method = "comment"
            dependabot_rebase_comment_body = render_dependabot_rebase_comment(pr.head_ref_oid)
        elif should_update_stale_branch(
            pr,
            decision,
            allowed_bot_logins=allowed_bot_logins,
            now=current_time,
            cooldown_hours=effective_cooldown_hours,
            branch_update_client_configured=branch_update_client_configured,
            recover_stalled=recover_stalled,
            auto_recover_stalled=auto_recover_stalled,
            stalled_grace_minutes=stalled_grace_minutes,
        ):
            request_branch_update = True
            branch_update_method = "update-branch"
            branch_update_marker = format_branch_update_marker(pr.head_ref_oid, current_time)

    base_comment_action = "none"
    comment_id: int | None = None
    base_comment_body: str | None = None

    if existing_bot_comments:
        target_comment = existing_bot_comments[-1]
        comment_id = target_comment.database_id
        preserved_duplicate = (
            decision.duplicate_info is not None
            and decision.duplicate_info.preserved_without_siblings
        )
        if not (preserved_duplicate and "#### Duplicate Pull Request Detected" in target_comment.body):
            rendered_base = render_triage_comment(
                decision,
                pr,
                allowed_bot_logins=allowed_bot_logins,
                branch_update_marker=existing_branch_update_marker,
            )
            if _normalize_triage_comment_for_churn_check(
                target_comment.body
            ) != _normalize_triage_comment_for_churn_check(rendered_base):
                base_comment_action = "update"
                base_comment_body = rendered_base
    elif needs_triage_comment:
        base_comment_action = "create"
        base_comment_body = render_triage_comment(
            decision,
            pr,
            allowed_bot_logins=allowed_bot_logins,
            branch_update_marker=existing_branch_update_marker,
        )

    if request_branch_update and branch_update_method == "update-branch" and branch_update_marker:
        rendered_with_marker = render_triage_comment(
            decision,
            pr,
            allowed_bot_logins=allowed_bot_logins,
            branch_update_marker=branch_update_marker,
        )
        if existing_bot_comments:
            comment_action = "update"
            comment_body = rendered_with_marker
        else:
            comment_action = "create"
            comment_body = rendered_with_marker
    else:
        comment_action = base_comment_action
        comment_body = base_comment_body

    is_explicitly_superseded = (
        decision.is_duplicate
        and decision.duplicate_info is not None
        and decision.duplicate_info.explicitly_superseded
        and not pr.in_merge_queue
    )
    has_duplicate_label_gate = (
        LABEL_DUPLICATE_PR in decision.desired_labels
        and not pr.in_merge_queue
    )
    canonical_mergeability_unknown = (
        decision.is_duplicate
        and decision.duplicate_info is not None
        and decision.duplicate_info.canonical_pr_number is not None
        and not decision.duplicate_info.superseded_by_merged_sibling
        and decision.duplicate_info.canonical_mergeable.upper() == "UNKNOWN"
    )
    cancel_workflow_runs = bool(pr.head_ref_oid) and (
        decision.should_close
        or (
            not canonical_mergeability_unknown
            and (
                (LABEL_DUPLICATE_PR in labels_to_add and not pr.in_merge_queue)
                or is_explicitly_superseded
                or (has_duplicate_label_gate and _has_active_checks(pr.check_contexts))
                or (
                    pr.files_complete
                    and not pr.changed_files
                    and decision.is_duplicate
                    and _has_active_checks(pr.check_contexts)
                )
            )
        )
    )

    return AuditActionPlan(
        labels_to_add=labels_to_add,
        labels_to_remove=labels_to_remove,
        comment_action=comment_action,
        comment_id=comment_id,
        comment_body=comment_body,
        enable_auto_merge=decision.should_enable_auto_merge,
        disable_auto_merge=decision.should_disable_auto_merge,
        direct_merge=decision.should_direct_merge,
        direct_merge_fallback_on_unprocessable=(
            decision.should_enable_auto_merge
            and not pr.is_draft
            and decision.classification == "queue-eligible"
            and not pr.in_merge_queue
            and bool(pr.head_ref_oid)
        ),
        request_dependabot_rebase=request_branch_update,
        dependabot_rebase_comment_body=dependabot_rebase_comment_body,
        dependabot_rebase_method=branch_update_method,
        request_branch_update=request_branch_update,
        branch_update_method=branch_update_method,
        branch_update_marker=branch_update_marker,
        comment_action_without_branch_update=base_comment_action,
        comment_body_without_branch_update=base_comment_body,
        close_pr=decision.should_close,
        close_reason=decision.close_reason,
        cancel_workflow_runs=cancel_workflow_runs,
    )


class GitHubGraphQLError(RuntimeError):
    """Raised when the GitHub GraphQL API returns an ``errors`` payload."""

    def __init__(self, errors: Sequence[Any]) -> None:
        errors_list = list(errors) if isinstance(errors, (list, tuple)) else [errors]
        self.errors: tuple[Any, ...] = tuple(errors_list)
        self.error_types: frozenset[str] = frozenset(
            str(err.get("type") or "").upper()
            for err in self.errors
            if isinstance(err, dict) and err.get("type")
        )
        super().__init__(f"GitHub GraphQL error: {errors_list}")

    def has_error_type(self, error_type: str) -> bool:
        return error_type.upper() in self.error_types


class GitHubClient:
    """Minimal standard-library GitHub GraphQL + REST API client."""

    def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
        if "/" not in repo:
            raise ValueError(f"Expected repo in 'owner/name' format, got {repo!r}")
        self.repo = repo
        self.owner, self.name = repo.split("/", 1)
        self.token = token
        self.api_base = api_base.rstrip("/")
        self._ensured_labels: set[str] = set()
        self.last_open_pr_candidates: tuple[DuplicatePrCandidate, ...] = ()

    def _request_json(
        self,
        method: str,
        url: str,
        payload: dict[str, Any] | None = None,
    ) -> Any:
        data = None
        headers = {
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {self.token}",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "linkpoint-pr-audit",
        }
        if payload is not None:
            data = json.dumps(payload).encode("utf-8")
            headers["Content-Type"] = "application/json"

        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                raw = resp.read().decode("utf-8")
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as exc:
            body = exc.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"GitHub API {method} {url} failed ({exc.code}): {body}") from exc

    def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
        result = self._request_json(
            "POST",
            f"{self.api_base}/graphql",
            {"query": query, "variables": variables},
        )
        if isinstance(result, dict) and result.get("errors"):
            raise GitHubGraphQLError(result["errors"])
        return result.get("data") or {}

    def verify_repository_access(self) -> dict[str, Any]:
        """Read-only preflight; unknown or nonpositive write permission fails closed."""
        result = self._request_json("GET", f"{self.api_base}/repos/{self.owner}/{self.name}")
        if not isinstance(result, dict):
            raise RuntimeError("Unexpected repository verification response.")
        full_name = result.get("full_name")
        if not isinstance(full_name, str) or full_name.casefold() != self.repo.casefold():
            raise RuntimeError("Repository identity did not match the requested repository.")
        permissions = result.get("permissions")
        if not isinstance(permissions, dict) or permissions.get("push") is not True:
            raise RuntimeError("Repository did not report explicit push/write permission.")
        return result

    def _paginate_pr_connection(
        self,
        pr_id: str,
        query: str,
        field_name: str,
        initial_conn: dict[str, Any],
        max_pages: int = MAX_PAGINATION_PAGES,
    ) -> tuple[list[dict[str, Any]], bool]:
        nodes = list(initial_conn.get("nodes") or [])
        page_info = initial_conn.get("pageInfo") or {}
        has_next = bool(page_info.get("hasNextPage"))
        cursor = page_info.get("endCursor")
        pages = 0
        while has_next and cursor and pages < max_pages:
            data = self.graphql(query, {"id": pr_id, "cursor": cursor})
            node = data.get("node") or {}
            conn = node.get(field_name) or {}
            nodes.extend(conn.get("nodes") or [])
            page_info = conn.get("pageInfo") or {}
            has_next = bool(page_info.get("hasNextPage"))
            cursor = page_info.get("endCursor")
            pages += 1
        return nodes, not has_next

    def _paginate_check_contexts(
        self,
        pr_id: str,
        initial_conn: dict[str, Any],
        expected_commit_oid: str = "",
        max_pages: int = MAX_PAGINATION_PAGES,
    ) -> tuple[list[dict[str, Any]], bool]:
        nodes = [c for c in (initial_conn.get("nodes") or []) if isinstance(c, dict)]
        page_info = initial_conn.get("pageInfo") or {}
        has_next = bool(page_info.get("hasNextPage"))
        cursor = page_info.get("endCursor")
        pages = 0
        while has_next and cursor and pages < max_pages:
            data = self.graphql(
                PR_CHECK_CONTEXTS_PAGE_QUERY,
                {"id": pr_id, "cursor": cursor},
            )
            node = data.get("node") or {}
            commits_nodes = (node.get("commits") or {}).get("nodes") or []
            if not commits_nodes:
                return nodes, False
            commit = commits_nodes[-1].get("commit") or {}
            page_oid = str(commit.get("oid") or "").strip()
            if expected_commit_oid and page_oid != expected_commit_oid:
                return nodes, False
            rollup = commit.get("statusCheckRollup") or {}
            conn = rollup.get("contexts") or {}
            nodes.extend(c for c in (conn.get("nodes") or []) if isinstance(c, dict))
            page_info = conn.get("pageInfo") or {}
            has_next = bool(page_info.get("hasNextPage"))
            cursor = page_info.get("endCursor")
            pages += 1
        return nodes, not has_next

    def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
        encoded_base = urllib.parse.quote(base_ref, safe="")
        encoded_head = urllib.parse.quote(head_sha, safe="")
        url = f"{self.api_base}/repos/{self.repo}/compare/{encoded_base}...{encoded_head}"
        try:
            data = self._request_json("GET", url)
            behind = data.get("behind_by")
            return int(behind) if isinstance(behind, int) else None
        except RuntimeError:
            return None

    def fetch_workflow_runs_by_status(
        self,
        status: str,
        *,
        max_pages: int = 5,
    ) -> tuple[list[dict[str, Any]], int]:
        """Read-only paginated lookup of repository workflow runs for a given status.

        Returns ``(sampled_runs, total_count)`` where ``total_count`` reflects the
        GitHub Actions API ``total_count`` even when pagination caps at ``max_pages``.
        """
        encoded_status = urllib.parse.quote(status, safe="")
        runs: list[dict[str, Any]] = []
        api_total_count: int | None = None
        for page in range(1, max(1, max_pages) + 1):
            url = (
                f"{self.api_base}/repos/{self.repo}/actions/runs"
                f"?status={encoded_status}&per_page=100&page={page}"
            )
            data = self._request_json("GET", url)
            if not isinstance(data, dict):
                break
            total_count = data.get("total_count")
            if isinstance(total_count, int) and not isinstance(total_count, bool) and total_count >= 0:
                if api_total_count is None:
                    api_total_count = total_count
                else:
                    api_total_count = max(api_total_count, total_count)
            page_runs = data.get("workflow_runs")
            if not isinstance(page_runs, list) or not page_runs:
                break
            runs.extend(item for item in page_runs if isinstance(item, dict))
            if len(page_runs) < 100 or (isinstance(total_count, int) and len(runs) >= total_count):
                break
        reported_total = max(api_total_count, len(runs)) if api_total_count is not None else len(runs)
        return runs, reported_total

    def fetch_open_pull_requests(
        self,
        base_branch: str,
        pr_number: int | None = None,
        skip_compare: bool = False,
    ) -> list[PullRequestSnapshot]:
        snapshots: list[PullRequestSnapshot] = []
        candidates: list[DuplicatePrCandidate] = []
        cursor: str | None = None
        while True:
            data = self.graphql(
                OPEN_PRS_GRAPHQL_QUERY,
                {
                    "owner": self.owner,
                    "name": self.name,
                    "baseRefName": base_branch,
                    "cursor": cursor,
                },
            )
            pr_conn = (data.get("repository") or {}).get("pullRequests") or {}
            for node in pr_conn.get("nodes") or []:
                if not isinstance(node, dict):
                    continue
                is_draft = bool(node.get("isDraft"))
                number = int(node["number"])
                title_text = str(node.get("title") or "")
                if is_draft:
                    if pr_number is not None and number != pr_number:
                        continue
                    pr_id = str(node["id"])
                    head_oid = str(node.get("headRefOid") or "").strip()
                    labels = tuple(
                        str(lbl["name"])
                        for lbl in ((node.get("labels") or {}).get("nodes") or [])
                        if isinstance(lbl, dict) and lbl.get("name")
                    )
                    behind_by = (
                        self.fetch_compare_behind_by(base_branch, head_oid)
                        if head_oid
                        else None
                    )
                    snapshots.append(
                        PullRequestSnapshot(
                            node_id=pr_id,
                            number=number,
                            title=title_text,
                            url=str(node.get("url") or ""),
                            is_draft=True,
                            is_cross_repository=bool(node.get("isCrossRepository")),
                            mergeable=str(node.get("mergeable") or "UNKNOWN"),
                            merge_state_status=str(node.get("mergeStateStatus") or "UNKNOWN"),
                            base_ref_name=str(node.get("baseRefName") or base_branch),
                            base_ref_oid=str(node.get("baseRefOid") or ""),
                            head_ref_name=str(node.get("headRefName") or ""),
                            head_ref_oid=head_oid,
                            auto_merge_enabled=node.get("autoMergeRequest") is not None,
                            in_merge_queue=node.get("mergeQueueEntry") is not None,
                            labels=labels,
                            changed_files=(),
                            files_complete=False,
                            unresolved_thread_count=0,
                            threads_complete=False,
                            check_contexts=(),
                            comments=(),
                            behind_by=behind_by,
                            review_decision="",
                            latest_reviews=(),
                            reviews_complete=False,
                            check_contexts_complete=False,
                            author_login=str((node.get("author") or {}).get("login") or ""),
                            replaces_pr_number=None,
                            updated_at=str(node.get("updatedAt") or ""),
                            head_commit_committed_at="",
                        )
                    )
                    continue
                raw_files_conn = node.get("files") or {}
                raw_file_nodes = raw_files_conn.get("nodes") or []
                raw_files_complete = not bool(
                    (raw_files_conn.get("pageInfo") or {}).get("hasNextPage")
                )
                parsed_replaces = extract_replaces_pr_number(title_text)
                if parsed_replaces == number:
                    parsed_replaces = None
                candidates.append(
                    DuplicatePrCandidate(
                        number=number,
                        title=title_text,
                        base_ref_name=str(node.get("baseRefName") or base_branch),
                        is_draft=False,
                        in_merge_queue=node.get("mergeQueueEntry") is not None,
                        changed_files=tuple(
                            str(f["path"])
                            for f in raw_file_nodes
                            if isinstance(f, dict) and f.get("path")
                        ),
                        files_complete=raw_files_complete,
                        mergeable=str(node.get("mergeable") or ""),
                        merge_state_status=str(node.get("mergeStateStatus") or ""),
                        replaces_pr_number=parsed_replaces,
                        is_cross_repository=node.get("isCrossRepository") is not False,
                        head_ref_name=str(node.get("headRefName") or ""),
                    )
                )
                if pr_number is not None and number != pr_number:
                    continue

                pr_id = str(node["id"])
                file_nodes, files_complete = self._paginate_pr_connection(
                    pr_id, PR_FILES_PAGE_QUERY, "files", node.get("files") or {}
                )
                thread_nodes, threads_complete = self._paginate_pr_connection(
                    pr_id, PR_THREADS_PAGE_QUERY, "reviewThreads", node.get("reviewThreads") or {}
                )
                review_nodes, reviews_complete = self._paginate_pr_connection(
                    pr_id, PR_LATEST_REVIEWS_PAGE_QUERY, "latestReviews", node.get("latestReviews") or {}
                )
                comment_nodes, comments_complete = self._paginate_pr_connection(
                    pr_id, PR_COMMENTS_PAGE_QUERY, "comments", node.get("comments") or {}
                )

                head_oid = str(node.get("headRefOid") or "").strip()
                commits_nodes = (node.get("commits") or {}).get("nodes") or []
                latest_commit = (
                    (commits_nodes[-1].get("commit") or {})
                    if commits_nodes and isinstance(commits_nodes[-1], dict)
                    else {}
                )
                latest_commit_oid = str(latest_commit.get("oid") or "").strip()
                if not head_oid or not latest_commit_oid or latest_commit_oid != head_oid:
                    check_contexts = ()
                    check_contexts_complete = False
                else:
                    rollup = latest_commit.get("statusCheckRollup") or {}
                    check_context_nodes, check_contexts_complete = self._paginate_check_contexts(
                        pr_id,
                        rollup.get("contexts") or {},
                        expected_commit_oid=head_oid,
                    )
                    check_contexts = tuple(check_context_nodes)

                unresolved_count = sum(
                    1 for t in thread_nodes if isinstance(t, dict) and not bool(t.get("isResolved"))
                )
                review_thread_authors_list: list[tuple[str, str]] = []
                review_thread_comments_complete = True
                for t in thread_nodes:
                    if not isinstance(t, dict):
                        continue
                    t_comments = t.get("comments")
                    if not isinstance(t_comments, dict):
                        continue
                    if bool((t_comments.get("pageInfo") or {}).get("hasNextPage")):
                        review_thread_comments_complete = False
                    for tc in t_comments.get("nodes") or []:
                        if not isinstance(tc, dict):
                            continue
                        tc_author = tc.get("author") or {}
                        review_thread_authors_list.append(
                            (
                                str(tc_author.get("login") or ""),
                                str(tc_author.get("__typename") or ""),
                            )
                        )
                latest_reviews = tuple(
                    PullRequestReview(
                        author_login=str((r.get("author") or {}).get("login") or ""),
                        state=str(r.get("state") or ""),
                        author_typename=str((r.get("author") or {}).get("__typename") or ""),
                    )
                    for r in review_nodes
                    if isinstance(r, dict) and r.get("state")
                )
                comments = tuple(
                    ExistingComment(
                        database_id=int(c["databaseId"]),
                        body=str(c.get("body") or ""),
                        author_login=str((c.get("author") or {}).get("login") or ""),
                        created_at=str(c.get("createdAt") or ""),
                        author_typename=str((c.get("author") or {}).get("__typename") or ""),
                    )
                    for c in comment_nodes
                    if isinstance(c, dict) and c.get("databaseId") is not None
                )
                labels = tuple(
                    str(lbl["name"])
                    for lbl in ((node.get("labels") or {}).get("nodes") or [])
                    if isinstance(lbl, dict) and lbl.get("name")
                )
                changed_files = tuple(
                    str(f["path"])
                    for f in file_nodes
                    if isinstance(f, dict) and f.get("path")
                )

                behind_by = (
                    None
                    if skip_compare
                    else (self.fetch_compare_behind_by(base_branch, head_oid) if head_oid else None)
                )

                snapshots.append(
                    PullRequestSnapshot(
                        node_id=pr_id,
                        number=number,
                        title=str(node.get("title") or ""),
                        url=str(node.get("url") or ""),
                        is_draft=False,
                        is_cross_repository=bool(node.get("isCrossRepository")),
                        mergeable=str(node.get("mergeable") or "UNKNOWN"),
                        merge_state_status=str(node.get("mergeStateStatus") or "UNKNOWN"),
                        base_ref_name=str(node.get("baseRefName") or base_branch),
                        base_ref_oid=str(node.get("baseRefOid") or ""),
                        head_ref_name=str(node.get("headRefName") or ""),
                        head_ref_oid=head_oid,
                        auto_merge_enabled=node.get("autoMergeRequest") is not None,
                        in_merge_queue=node.get("mergeQueueEntry") is not None,
                        labels=labels,
                        changed_files=changed_files,
                        files_complete=files_complete,
                        unresolved_thread_count=unresolved_count,
                        threads_complete=threads_complete,
                        check_contexts=check_contexts,
                        comments=comments,
                        behind_by=behind_by,
                        review_decision=str(node.get("reviewDecision") or ""),
                        latest_reviews=latest_reviews,
                        reviews_complete=reviews_complete,
                        check_contexts_complete=check_contexts_complete,
                        author_login=str((node.get("author") or {}).get("login") or ""),
                        replaces_pr_number=parsed_replaces,
                        updated_at=str(node.get("updatedAt") or ""),
                        head_commit_committed_at=str(latest_commit.get("committedDate") or ""),
                        author_typename=str((node.get("author") or {}).get("__typename") or ""),
                        comments_complete=comments_complete,
                        review_thread_authors=tuple(review_thread_authors_list),
                        review_thread_comments_complete=review_thread_comments_complete,
                    )
                )

            page_info = pr_conn.get("pageInfo") or {}
            if not page_info.get("hasNextPage") or not page_info.get("endCursor"):
                break
            cursor = str(page_info["endCursor"])

        self.last_open_pr_candidates = tuple(
            sorted(candidates, key=lambda item: item.number)
        )
        return sorted(snapshots, key=lambda item: item.number)

    def ensure_label(self, label_name: str) -> None:
        if label_name in self._ensured_labels:
            return
        meta = MANAGED_LABELS.get(label_name)
        if not meta:
            return
        encoded = urllib.parse.quote(label_name, safe="")
        try:
            self._request_json("GET", f"{self.api_base}/repos/{self.repo}/labels/{encoded}")
        except RuntimeError:
            try:
                self._request_json(
                    "POST",
                    f"{self.api_base}/repos/{self.repo}/labels",
                    {
                        "name": label_name,
                        "color": meta["color"],
                        "description": meta["description"],
                    },
                )
            except RuntimeError:
                pass
        self._ensured_labels.add(label_name)

    def add_labels(self, pr_number: int, labels: Sequence[str]) -> None:
        for label in labels:
            self.ensure_label(label)
        self._request_json(
            "POST",
            f"{self.api_base}/repos/{self.repo}/issues/{pr_number}/labels",
            {"labels": list(labels)},
        )

    def remove_label(self, pr_number: int, label: str) -> None:
        encoded = urllib.parse.quote(label, safe="")
        try:
            self._request_json(
                "DELETE",
                f"{self.api_base}/repos/{self.repo}/issues/{pr_number}/labels/{encoded}",
            )
        except RuntimeError as exc:
            if "(404)" not in str(exc):
                raise

    def create_comment(self, pr_number: int, body: str) -> None:
        self._request_json(
            "POST",
            f"{self.api_base}/repos/{self.repo}/issues/{pr_number}/comments",
            {"body": body},
        )

    def update_comment(self, comment_id: int, body: str) -> None:
        self._request_json(
            "PATCH",
            f"{self.api_base}/repos/{self.repo}/issues/comments/{comment_id}",
            {"body": body},
        )

    def update_branch(self, pr_number: int, expected_head_sha: str) -> None:
        self._request_json(
            "PUT",
            f"{self.api_base}/repos/{self.repo}/pulls/{pr_number}/update-branch",
            {"expected_head_sha": expected_head_sha},
        )

    def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
        self.graphql(
            ENABLE_AUTO_MERGE_MUTATION,
            {"pullRequestId": pull_request_id, "mergeMethod": merge_method},
        )

    def disable_auto_merge(self, pull_request_id: str) -> None:
        try:
            self.graphql(
                DISABLE_AUTO_MERGE_MUTATION,
                {"pullRequestId": pull_request_id},
            )
        except RuntimeError as exc:
            lowered = str(exc).lower()
            if not any(msg in lowered for msg in IGNORABLE_DISABLE_AUTO_MERGE_ERRORS):
                raise

    def merge_pull_request(
        self,
        pull_request_id: str,
        merge_method: str,
        expected_head_oid: str,
    ) -> None:
        self.graphql(
            MERGE_PULL_REQUEST_MUTATION,
            {
                "pullRequestId": pull_request_id,
                "mergeMethod": merge_method,
                "expectedHeadOid": expected_head_oid,
            },
        )

    def fetch_recent_merged_pull_requests(
        self,
        base_branch: str,
        *,
        max_pages: int = DEFAULT_MERGED_PR_LOOKUP_MAX_PAGES,
    ) -> list[PullRequestMergeState] | None:
        """Bounded GraphQL lookup for recently merged PRs targeting base_branch; returns None on failure/truncation."""
        if not base_branch or max_pages <= 0:
            return None
        merged_prs: list[PullRequestMergeState] = []
        cursor: str | None = None
        pages = 0
        while pages < max_pages:
            try:
                data = self.graphql(
                    RECENT_MERGED_PRS_GRAPHQL_QUERY,
                    {
                        "owner": self.owner,
                        "name": self.name,
                        "baseRefName": base_branch,
                        "cursor": cursor,
                    },
                )
            except RuntimeError as exc:
                print(
                    f"[audit_open_prs] warning: failed to query recently merged PRs for base `{base_branch}`: {exc}",
                    file=sys.stderr,
                )
                return None
            if not isinstance(data, dict):
                print(
                    f"[audit_open_prs] warning: malformed GraphQL response querying recently merged PRs for `{base_branch}`; failing closed.",
                    file=sys.stderr,
                )
                return None
            repo_node = data.get("repository")
            pr_conn = repo_node.get("pullRequests") if isinstance(repo_node, dict) else None
            if not isinstance(pr_conn, dict):
                print(
                    f"[audit_open_prs] warning: missing pullRequests connection querying recently merged PRs for `{base_branch}`; failing closed.",
                    file=sys.stderr,
                )
                return None
            nodes = pr_conn.get("nodes")
            if not isinstance(nodes, list):
                print(
                    f"[audit_open_prs] warning: missing nodes list querying recently merged PRs for `{base_branch}`; failing closed.",
                    file=sys.stderr,
                )
                return None
            for node in nodes:
                if not isinstance(node, dict) or node.get("number") is None:
                    continue
                number = int(node["number"])
                if number <= 0 or not bool(node.get("merged")):
                    continue
                node_base = str(node.get("baseRefName") or "")
                if node_base != base_branch:
                    continue
                title = str(node.get("title") or "")
                parsed_replaces = extract_replaces_pr_number(title)
                if parsed_replaces == number:
                    parsed_replaces = None
                merged_prs.append(
                    PullRequestMergeState(
                        number=number,
                        state="MERGED",
                        merged=True,
                        base_ref_name=node_base,
                        merged_at=str(node.get("mergedAt") or ""),
                        title=title,
                        replaces_pr_number=parsed_replaces,
                        head_ref_name=str(node.get("headRefName") or ""),
                    )
                )
            pages += 1
            page_info = pr_conn.get("pageInfo")
            if not isinstance(page_info, dict):
                print(
                    f"[audit_open_prs] warning: missing pageInfo querying recently merged PRs for `{base_branch}`; failing closed.",
                    file=sys.stderr,
                )
                return None
            has_next = bool(page_info.get("hasNextPage"))
            end_cursor = page_info.get("endCursor")
            if not has_next:
                break
            if pages < max_pages:
                if not end_cursor:
                    print(
                        f"[audit_open_prs] warning: truncated pagination (missing endCursor) querying recently merged PRs for `{base_branch}`; failing closed.",
                        file=sys.stderr,
                    )
                    return None
                cursor = str(end_cursor)
        return merged_prs

    def fetch_pull_request_diff(self, pr_number: int) -> str | None:
        """Fetch the unified diff of a pull request via REST API; return None on failure (fail closed)."""
        if pr_number <= 0:
            return None
        url = f"{self.api_base}/repos/{self.repo}/pulls/{pr_number}"
        headers = {
            "Accept": "application/vnd.github.v3.diff",
            "Authorization": f"Bearer {self.token}",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "linkpoint-pr-audit",
        }
        req = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return resp.read().decode("utf-8", errors="replace")
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError) as exc:
            print(
                f"[audit_open_prs] warning: failed to fetch diff for PR #{pr_number}: {exc}",
                file=sys.stderr,
            )
            return None

    def fetch_pull_request_merge_state(self, pr_number: int) -> PullRequestMergeState | None:
        """Query GraphQL for a PR's merge state; return None on lookup failure (fail closed)."""
        if pr_number <= 0:
            return None
        try:
            data = self.graphql(
                PR_MERGE_STATE_QUERY,
                {
                    "owner": self.owner,
                    "name": self.name,
                    "number": pr_number,
                },
            )
        except RuntimeError as exc:
            print(
                f"[audit_open_prs] warning: failed to query merge state for PR #{pr_number}: {exc}",
                file=sys.stderr,
            )
            return None
        pr_node = (data.get("repository") or {}).get("pullRequest")
        if not isinstance(pr_node, dict):
            return None
        return PullRequestMergeState(
            number=int(pr_node.get("number") or pr_number),
            state=str(pr_node.get("state") or "").upper(),
            merged=bool(pr_node.get("merged")),
            base_ref_name=str(pr_node.get("baseRefName") or ""),
            merged_at=str(pr_node.get("mergedAt") or ""),
            head_ref_name=str(pr_node.get("headRefName") or ""),
        )

    def fetch_pull_request_mergeability(
        self,
        pr_number: int,
        *,
        expected_head_oid: str = "",
    ) -> tuple[str, str] | None:
        """Re-query GraphQL for a single PR's mergeability; return None on error or head SHA drift."""
        if pr_number <= 0:
            return None
        try:
            data = self.graphql(
                PR_MERGEABILITY_QUERY,
                {
                    "owner": self.owner,
                    "name": self.name,
                    "number": pr_number,
                },
            )
        except RuntimeError as exc:
            print(
                f"[audit_open_prs] warning: failed to re-check mergeability for PR #{pr_number}: {exc}",
                file=sys.stderr,
            )
            return None
        pr_node = (data.get("repository") or {}).get("pullRequest")
        if not isinstance(pr_node, dict):
            return None
        current_head_oid = str(pr_node.get("headRefOid") or "").strip()
        if expected_head_oid and current_head_oid and current_head_oid != expected_head_oid:
            return None
        mergeable = str(pr_node.get("mergeable") or "UNKNOWN").upper()
        merge_state_status = str(pr_node.get("mergeStateStatus") or "UNKNOWN").upper()
        return (mergeable, merge_state_status)

    def close_pull_request(self, pull_request_id: str) -> bool:
        """Close a pull request via GraphQL closePullRequest mutation."""
        try:
            self.graphql(
                CLOSE_PULL_REQUEST_MUTATION,
                {"pullRequestId": pull_request_id},
            )
            return True
        except RuntimeError as exc:
            lowered = str(exc).lower()
            if any(msg in lowered for msg in IGNORABLE_CLOSE_PR_ERRORS):
                return False
            raise

    def list_active_pr_workflow_runs(self, head_sha: str) -> list[dict[str, Any]]:
        """List queued or in-progress pull_request workflow runs for head_sha."""
        cleaned_sha = str(head_sha or "").strip()
        if not cleaned_sha:
            return []
        encoded_sha = urllib.parse.quote(cleaned_sha, safe="")
        url = (
            f"{self.api_base}/repos/{self.repo}/actions/runs"
            f"?event=pull_request&head_sha={encoded_sha}&per_page=100"
        )
        data = self._request_json("GET", url) or {}
        runs = data.get("workflow_runs") or []
        active: list[dict[str, Any]] = []
        for run in runs:
            if not isinstance(run, dict):
                continue
            event = str(run.get("event") or "").lower()
            status = str(run.get("status") or "").lower()
            if event == "pull_request" and status in _ACTIVE_WORKFLOW_RUN_STATUSES:
                active.append(run)
        return active

    def cancel_active_pr_workflow_runs(
        self,
        pr_number: int,
        head_sha: str,
        *,
        exclude_run_id: int | None = None,
    ) -> list[int]:
        """Cancel all queued/in-progress pull_request workflow runs for pr_number/head_sha."""
        effective_exclude_run_id = exclude_run_id
        if effective_exclude_run_id is None:
            raw_current_run_id = (os.environ.get("GITHUB_RUN_ID") or "").strip()
            if raw_current_run_id.isdigit():
                effective_exclude_run_id = int(raw_current_run_id)
        try:
            active_runs = self.list_active_pr_workflow_runs(head_sha)
        except RuntimeError as exc:
            print(
                f"[audit_open_prs] warning: failed to list workflow runs for PR #{pr_number}: {exc}",
                file=sys.stderr,
            )
            return []
        cancelled: list[int] = []
        for run in active_runs:
            # A SHA can be shared by multiple open PRs. Require an unambiguous
            # association to this PR and exact head, including the REST response.
            associated = run.get("pull_requests")
            if (
                run.get("head_sha") != head_sha
                or not isinstance(associated, list)
                or len(associated) != 1
                or not isinstance(associated[0], dict)
                or associated[0].get("number") != pr_number
                or not isinstance(associated[0].get("head"), dict)
                or associated[0]["head"].get("sha") != head_sha
            ):
                continue
            run_id = run.get("id")
            if not isinstance(run_id, int):
                continue
            if effective_exclude_run_id is not None and run_id == effective_exclude_run_id:
                continue
            try:
                self._request_json(
                    "POST",
                    f"{self.api_base}/repos/{self.repo}/actions/runs/{run_id}/cancel",
                )
            except RuntimeError as exc:
                status_code = _extract_http_status_code(exc)
                if status_code in (403, 404, 409):
                    print(
                        f"[audit_open_prs] warning: failed to cancel workflow run {run_id} "
                        f"for PR #{pr_number} (HTTP {status_code}): {exc}",
                        file=sys.stderr,
                    )
                    continue
                raise
            else:
                cancelled.append(run_id)
        return cancelled

    def delete_branch(self, branch: str) -> bool:
        """Delete a non-protected branch via GitHub REST API.

        Returns True when deleted, or False when the branch was already absent
        (HTTP 404 or HTTP 422 branch-already-deleted).
        """
        cleaned = branch.strip()
        if not cleaned or cleaned in PROTECTED_HEAD_BRANCHES:
            raise ValueError(f"Refusing to delete empty or protected branch: {branch!r}")
        encoded = urllib.parse.quote(cleaned, safe="/")
        try:
            self._request_json(
                "DELETE",
                f"{self.api_base}/repos/{self.repo}/git/refs/heads/{encoded}",
            )
            return True
        except RuntimeError as exc:
            if _is_branch_already_deleted_error(exc):
                return False
            raise


def _is_deletable_merged_head_branch(pr: PullRequestSnapshot) -> bool:
    """Return True if a direct-merged PR's head branch is safe to delete immediately."""
    if pr.is_cross_repository:
        return False
    branch = pr.head_ref_name.strip()
    if not branch or branch in PROTECTED_HEAD_BRANCHES:
        return False
    base = pr.base_ref_name.strip()
    if base and branch == base:
        return False
    return True


def _is_branch_already_deleted_error(exc: Exception) -> bool:
    """Return True if a branch deletion error indicates the ref is already absent."""
    text = str(exc)
    lowered = text.lower()
    if "(404)" in text:
        return True
    if "(422)" in text and any(
        phrase in lowered
        for phrase in (
            "reference does not exist",
            "ref does not exist",
            "does not exist",
            "not found",
            "already deleted",
        )
    ):
        return True
    return False


def _is_expected_direct_merge_rejection(exc: Exception) -> bool:
    """Return True if a direct merge failure is an expected race or branch-protection rejection."""
    if isinstance(exc, GitHubGraphQLError) and exc.error_types == frozenset({"UNPROCESSABLE"}):
        return True
    lowered = str(exc).lower()
    return any(pattern in lowered for pattern in SKIPPABLE_DIRECT_MERGE_ERRORS)


def _describe_direct_merge_rejection(exc: Exception) -> str:
    """Return a concise category label for a gracefully skipped direct merge error."""
    lowered = str(exc).lower()
    if any(
        token in lowered
        for token in (
            "head branch was modified",
            "head sha",
            "expectedheadoid",
            "expected head oid",
            "expected head sha",
            "does not match",
            "sha mismatch",
        )
    ):
        return "head SHA mismatch"
    if any(
        token in lowered
        for token in ("already merged", "was already merged", "pull request is closed")
    ):
        return "already merged"
    if any(
        token in lowered
        for token in (
            "branch protection",
            "protected branch",
            "required status check",
            "not mergeable",
            "cannot be merged",
            "base branch was modified",
            "review is required",
            "code owner",
            "changes requested",
            "unresolved",
            "merge queue",
            "repository rule",
            "ruleset",
        )
    ):
        return "branch protection rejection"
    if isinstance(exc, GitHubGraphQLError) and exc.error_types == frozenset({"UNPROCESSABLE"}):
        return "GraphQL UNPROCESSABLE"
    return "merge rejected"


def _execute_direct_merge(
    client: Any,
    pr: PullRequestSnapshot,
    merge_method: str,
    executed: list[str],
    prefix: str,
    *,
    dry_run: bool = False,
    fallback: bool = False,
) -> None:
    """Execute a guarded direct merge pinned to pr.head_ref_oid with expected-rejection handling."""
    head_short = pr.head_ref_oid[:12]
    deletable_branch = _is_deletable_merged_head_branch(pr)
    if dry_run:
        executed.append(f"{prefix}direct merge ({merge_method}, head={head_short})")
        if deletable_branch:
            executed.append(f"{prefix}delete branch {pr.head_ref_name!r}")
        return
    try:
        client.merge_pull_request(pr.node_id, merge_method, pr.head_ref_oid)
    except RuntimeError as exc:
        if _is_expected_direct_merge_rejection(exc):
            reason = _describe_direct_merge_rejection(exc)
            merge_kind = "fallback direct merge" if fallback else "direct merge"
            print(
                f"[audit_open_prs] warning: skipping {merge_kind} for PR #{pr.number} "
                f"({reason}): {exc}",
                file=sys.stderr,
            )
            executed.append(
                f"{prefix}skip direct merge ({merge_method}): {reason}"
            )
        else:
            raise
    else:
        executed.append(f"{prefix}direct merge ({merge_method}, head={head_short})")
        if deletable_branch:
            delete_branch = getattr(client, "delete_branch", None)
            if callable(delete_branch):
                try:
                    deleted = delete_branch(pr.head_ref_name)
                except RuntimeError as exc:
                    if not _is_branch_already_deleted_error(exc):
                        print(
                            f"[audit_open_prs] warning: failed to delete merged head branch "
                            f"{pr.head_ref_name!r} for PR #{pr.number}: {exc}",
                            file=sys.stderr,
                        )
                else:
                    if deleted is not False:
                        executed.append(f"{prefix}delete branch {pr.head_ref_name!r}")


def apply_actions(
    client: Any,
    pr: PullRequestSnapshot,
    plan: AuditActionPlan,
    merge_method: str,
    dry_run: bool = False,
    dependabot_rebase_client: Any | None = None,
    branch_update_client: Any | None = None,
) -> list[str]:
    """Execute (or log in dry-run mode) the planned idempotent actions for a PR."""
    executed: list[str] = []
    prefix = "[dry-run] " if dry_run else ""

    if plan.labels_to_add:
        if not dry_run:
            use_branch_client_for_dup = (
                branch_update_client is not None
                and LABEL_DUPLICATE_PR in plan.labels_to_add
                and callable(getattr(branch_update_client, "add_labels", None))
            )
            if use_branch_client_for_dup:
                other_labels = tuple(lbl for lbl in plan.labels_to_add if lbl != LABEL_DUPLICATE_PR)
                if other_labels:
                    client.add_labels(pr.number, other_labels)
                try:
                    branch_update_client.add_labels(pr.number, (LABEL_DUPLICATE_PR,))
                except (RuntimeError, urllib.error.HTTPError) as exc:
                    status_code = _extract_http_status_code(exc)
                    if status_code in (403, 404):
                        print(
                            f"[audit_open_prs] warning: failed to add {LABEL_DUPLICATE_PR!r} via "
                            f"branch_update_client on PR #{pr.number} (HTTP {status_code}); "
                            f"falling back to default client: {exc}",
                            file=sys.stderr,
                        )
                        client.add_labels(pr.number, (LABEL_DUPLICATE_PR,))
                    else:
                        raise
            else:
                client.add_labels(pr.number, plan.labels_to_add)
        executed.append(f"{prefix}add labels {list(plan.labels_to_add)}")

    for label in plan.labels_to_remove:
        if not dry_run:
            if (
                label == LABEL_DUPLICATE_PR
                and branch_update_client is not None
                and callable(getattr(branch_update_client, "remove_label", None))
            ):
                try:
                    branch_update_client.remove_label(pr.number, label)
                except (RuntimeError, urllib.error.HTTPError) as exc:
                    status_code = _extract_http_status_code(exc)
                    if status_code in (403, 404):
                        print(
                            f"[audit_open_prs] warning: failed to remove {label!r} via "
                            f"branch_update_client on PR #{pr.number} (HTTP {status_code}); "
                            f"falling back to default client: {exc}",
                            file=sys.stderr,
                        )
                        client.remove_label(pr.number, label)
                    else:
                        raise
            else:
                client.remove_label(pr.number, label)
        executed.append(f"{prefix}remove label {label!r}")

    branch_update_requested = plan.request_branch_update or plan.request_dependabot_rebase
    branch_update_method = (
        plan.branch_update_method
        if plan.branch_update_method != "none"
        else plan.dependabot_rebase_method
    )
    branch_update_failed = False

    if branch_update_requested and branch_update_method == "update-branch":
        head_short = pr.head_ref_oid[:12]
        branch_label = "Dependabot branch" if is_dependabot_author(pr.author_login) else "branch"
        if branch_update_client is None:
            branch_update_failed = True
            print(
                f"[audit_open_prs] warning: skipping update-branch for {branch_label} "
                f"on PR #{pr.number} because BRANCH_UPDATE_TOKEN is unset "
                "(failing closed to avoid GITHUB_TOKEN check suppression).",
                file=sys.stderr,
            )
            executed.append(
                f"{prefix}warning: skipped update {branch_label} (BRANCH_UPDATE_TOKEN is unset)"
            )
        elif not dry_run:
            try:
                branch_update_client.update_branch(pr.number, pr.head_ref_oid)
            except (RuntimeError, urllib.error.HTTPError) as exc:
                status_code = _extract_http_status_code(exc)
                if status_code in (403, 409, 422):
                    branch_update_failed = True
                    print(
                        f"[audit_open_prs] warning: failed to update {branch_label} "
                        f"on PR #{pr.number} (HTTP {status_code}): {exc}",
                        file=sys.stderr,
                    )
                    executed.append(
                        f"warning: failed to update {branch_label} (HTTP {status_code})"
                    )
                else:
                    raise
            else:
                executed.append(
                    f"{prefix}update {branch_label} via update-branch API (head={head_short})"
                )
        else:
            executed.append(
                f"{prefix}update {branch_label} via update-branch API (head={head_short})"
            )

    effective_comment_action = (
        plan.comment_action_without_branch_update if branch_update_failed else plan.comment_action
    )
    effective_comment_body = (
        plan.comment_body_without_branch_update if branch_update_failed else plan.comment_body
    )

    if effective_comment_action == "create" and effective_comment_body is not None:
        if not dry_run:
            client.create_comment(pr.number, effective_comment_body)
        executed.append(f"{prefix}create triage comment")
    elif (
        effective_comment_action == "update"
        and plan.comment_id is not None
        and effective_comment_body is not None
    ):
        if not dry_run:
            try:
                client.update_comment(plan.comment_id, effective_comment_body)
            except (RuntimeError, urllib.error.HTTPError) as exc:
                status_code = _extract_http_status_code(exc)
                if status_code in (403, 404):
                    print(
                        f"[audit_open_prs] warning: failed to update triage comment #{plan.comment_id} "
                        f"on PR #{pr.number} (HTTP {status_code}): {exc}",
                        file=sys.stderr,
                    )
                    executed.append(
                        f"warning: failed to update triage comment #{plan.comment_id} (HTTP {status_code})"
                    )
                else:
                    raise
            else:
                executed.append(f"{prefix}update triage comment #{plan.comment_id}")
        else:
            executed.append(f"{prefix}update triage comment #{plan.comment_id}")

    if branch_update_requested and branch_update_method == "comment" and plan.dependabot_rebase_comment_body is not None:
        head_short = pr.head_ref_oid[:12]
        rebase_client = (
            dependabot_rebase_client if dependabot_rebase_client is not None else client
        )
        if not dry_run:
            try:
                rebase_client.create_comment(pr.number, plan.dependabot_rebase_comment_body)
            except (RuntimeError, urllib.error.HTTPError) as exc:
                status_code = _extract_http_status_code(exc)
                if status_code in (403, 422):
                    print(
                        f"[audit_open_prs] warning: failed to post Dependabot rebase comment "
                        f"on PR #{pr.number} (HTTP {status_code}): {exc}",
                        file=sys.stderr,
                    )
                    executed.append(
                        f"warning: failed to post Dependabot rebase comment (HTTP {status_code})"
                    )
                else:
                    raise
            else:
                executed.append(
                    f"{prefix}post @dependabot rebase comment (head={head_short})"
                )
        else:
            executed.append(
                f"{prefix}post @dependabot rebase comment (head={head_short})"
            )

    if plan.disable_auto_merge:
        if not dry_run:
            client.disable_auto_merge(pr.node_id)
        executed.append(f"{prefix}disable auto-merge")

    if plan.cancel_workflow_runs and pr.head_ref_oid:
        if not dry_run:
            cancel_fn = getattr(client, "cancel_active_pr_workflow_runs", None)
            cancelled_ids = cancel_fn(pr.number, pr.head_ref_oid) if callable(cancel_fn) else []
            if cancelled_ids:
                executed.append(
                    f"cancel {len(cancelled_ids)} active pull_request workflow run(s) (head={pr.head_ref_oid[:12]})"
                )
            else:
                executed.append(
                    f"cancel active pull_request workflow runs (0 active, head={pr.head_ref_oid[:12]})"
                )
        else:
            executed.append(
                f"{prefix}cancel active pull_request workflow runs (head={pr.head_ref_oid[:12]})"
            )

    if plan.close_pr:
        reason_text = plan.close_reason or "superseded"
        if not dry_run:
            closed = client.close_pull_request(pr.node_id)
            if closed:
                executed.append(f"close PR ({reason_text})")
            else:
                executed.append(f"skip close PR (already closed/merged: {reason_text})")
        else:
            executed.append(f"{prefix}close PR ({reason_text})")

    if plan.enable_auto_merge:
        if not dry_run:
            try:
                client.enable_auto_merge(pr.node_id, merge_method)
            except GitHubGraphQLError as exc:
                if exc.error_types == frozenset({"UNPROCESSABLE"}):
                    if plan.direct_merge_fallback_on_unprocessable and pr.head_ref_oid:
                        head_short = pr.head_ref_oid[:12]
                        print(
                            f"[audit_open_prs] warning: auto-merge rejected for PR #{pr.number} "
                            f"(GraphQL UNPROCESSABLE); falling back to guarded direct merge "
                            f"(head={head_short}): {exc}",
                            file=sys.stderr,
                        )
                        _execute_direct_merge(
                            client=client,
                            pr=pr,
                            merge_method=merge_method,
                            executed=executed,
                            prefix=prefix,
                            dry_run=False,
                            fallback=True,
                        )
                    else:
                        print(
                            f"[audit_open_prs] warning: skipping auto-merge for PR #{pr.number} "
                            f"(GraphQL UNPROCESSABLE): {exc}",
                            file=sys.stderr,
                        )
                        executed.append(
                            f"{prefix}skip auto-merge ({merge_method}): GraphQL UNPROCESSABLE"
                        )
                else:
                    raise
            else:
                executed.append(f"{prefix}enable auto-merge ({merge_method})")
        else:
            executed.append(f"{prefix}enable auto-merge ({merge_method})")

    if plan.direct_merge:
        _execute_direct_merge(
            client=client,
            pr=pr,
            merge_method=merge_method,
            executed=executed,
            prefix=prefix,
            dry_run=dry_run,
            fallback=False,
        )

    return executed


def audit_pull_requests(
    client: Any,
    pull_requests: Sequence[PullRequestSnapshot],
    required_checks: Sequence[str],
    merge_method: str,
    stale_threshold: int = DEFAULT_STALE_THRESHOLD,
    dry_run: bool = False,
    repo_root: str | None = None,
    allowed_bot_logins: Iterable[str] | None = None,
    max_dependabot_rebases: int = DEFAULT_MAX_BRANCH_UPDATES_PER_RUN,
    dependabot_rebase_cooldown_hours: float = DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS,
    max_branch_updates: int | None = None,
    branch_update_cooldown_hours: float | None = None,
    now: datetime | None = None,
    dependabot_rebase_client: Any | None = None,
    branch_update_client: Any | None = None,
    recover_stalled: bool = False,
    all_open_prs: Sequence[PullRequestSnapshot | DuplicatePrCandidate] | None = None,
    preserve_duplicate_state: bool = False,
    close_superseded: bool = True,
    close_automated_duplicates: bool = False,
    max_unknown_mergeable_rechecks: int = DEFAULT_MAX_UNKNOWN_MERGEABLE_RECHECKS,
    auto_recover_stalled_max: int = 0,
    auto_recover_stalled_grace_minutes: float = DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES,
    audit_stats: dict[str, int] | None = None,
    recent_merged_prs: Sequence[PullRequestMergeState] | None = None,
) -> list[dict[str, Any]]:
    """Audit a sequence of open non-draft PRs deterministically using a two-pass fair refresh scheduler."""
    effective_max_updates = (
        max_branch_updates if max_branch_updates is not None else max_dependabot_rebases
    )
    effective_cooldown_hours = (
        branch_update_cooldown_hours
        if branch_update_cooldown_hours is not None
        else dependabot_rebase_cooldown_hours
    )
    effective_auto_recover_max = max(0, int(auto_recover_stalled_max))
    effective_unknown_recheck_max = max(0, int(max_unknown_mergeable_rechecks))
    allow_auto_recover_stalled = effective_auto_recover_max > 0 and not recover_stalled

    if branch_update_client is None and effective_max_updates > 0:
        print(
            "[audit_open_prs] warning: BRANCH_UPDATE_TOKEN is unset; "
            "skipping update-branch API calls (failing closed to avoid GITHUB_TOKEN check suppression).",
            file=sys.stderr,
        )
    duplicate_pool: list[PullRequestSnapshot | DuplicatePrCandidate] = [
        pr for pr in pull_requests if not pr.is_draft
    ]
    if all_open_prs:
        duplicate_pool.extend(
            item for item in all_open_prs if not getattr(item, "is_draft", False)
        )
    open_prs_by_number: dict[int, PullRequestSnapshot | DuplicatePrCandidate] = {}
    for item in duplicate_pool:
        existing_item = open_prs_by_number.get(item.number)
        if existing_item is None or (
            isinstance(item, PullRequestSnapshot) and not isinstance(existing_item, PullRequestSnapshot)
        ):
            open_prs_by_number[item.number] = item
    duplicate_map = detect_duplicate_prs(duplicate_pool)

    git_unshallowed: bool | None = None
    prepared_base_shas: dict[str, str | None] = {}
    merge_state_cache: dict[int, PullRequestMergeState | None] = {}
    pr_diff_cache: dict[int, str | None] = {}
    fetch_merge_state = getattr(client, "fetch_pull_request_merge_state", None)
    fetch_mergeability = getattr(client, "fetch_pull_request_mergeability", None)
    fetch_recent_merged = getattr(client, "fetch_recent_merged_pull_requests", None)
    raw_fetch_pr_diff = getattr(client, "fetch_pull_request_diff", None)

    def lookup_pr_diff(target_number: int) -> str | None:
        if target_number in pr_diff_cache:
            return pr_diff_cache[target_number]
        if not callable(raw_fetch_pr_diff):
            pr_diff_cache[target_number] = None
            return None
        try:
            diff_text = raw_fetch_pr_diff(target_number)
        except Exception as exc:
            print(
                f"[audit_open_prs] warning: diff lookup failed for PR #{target_number}: {exc}",
                file=sys.stderr,
            )
            diff_text = None
        pr_diff_cache[target_number] = diff_text if isinstance(diff_text, str) else None
        return pr_diff_cache[target_number]

    fetch_pr_diff_fn = lookup_pr_diff if callable(raw_fetch_pr_diff) else None

    def lookup_merge_state(target_number: int) -> PullRequestMergeState | None:
        if target_number in merge_state_cache:
            return merge_state_cache[target_number]
        if not callable(fetch_merge_state):
            merge_state_cache[target_number] = None
            return None
        state = fetch_merge_state(target_number)
        merge_state_cache[target_number] = state
        return state

    effective_preserve_duplicate = preserve_duplicate_state and not all_open_prs
    inbound_merged_by_base: dict[str, dict[int, PullRequestMergeState]] = {}
    merged_by_branch_slug_by_base: dict[str, dict[str, PullRequestMergeState]] = {}
    if close_superseded and not effective_preserve_duplicate:
        base_branches = sorted(
            {pr.base_ref_name for pr in duplicate_pool if not pr.is_draft and pr.base_ref_name}
        )
        for base_branch in base_branches:
            if recent_merged_prs is not None:
                merged_for_base: Sequence[PullRequestMergeState] | None = recent_merged_prs
            elif callable(fetch_recent_merged):
                try:
                    merged_for_base = fetch_recent_merged(base_branch)
                except Exception as exc:
                    print(
                        f"[audit_open_prs] warning: failed to fetch recently merged PRs for `{base_branch}`: {exc}",
                        file=sys.stderr,
                    )
                    merged_for_base = None
            else:
                merged_for_base = None
            if merged_for_base is not None:
                inbound_merged_by_base[base_branch] = build_inbound_merged_replacements(
                    merged_for_base,
                    base_branch=base_branch,
                )
                merged_by_branch_slug_by_base[base_branch] = build_merged_by_branch_slug(
                    merged_for_base,
                    base_branch=base_branch,
                )

    propagated_merged_map = (
        propagate_merged_replacements(
            duplicate_pool,
            duplicate_map,
            inbound_merged_by_base,
            lookup_merge_state=lookup_merge_state,
        )
        if close_superseded and not effective_preserve_duplicate
        else {}
    )

    def _prepare_git_base_sha(base_ref_name: str) -> tuple[bool, str | None]:
        nonlocal git_unshallowed
        if not repo_root:
            return False, None
        normalized_base_ref = (base_ref_name or "").strip().removeprefix("refs/heads/")
        if git_unshallowed is None:
            git_unshallowed = _ensure_unshallow_git(
                repo_root,
                context="sweep",
                base_ref=normalized_base_ref or None,
            )
        if not git_unshallowed:
            return False, None
        if not normalized_base_ref:
            return True, None
        if normalized_base_ref not in prepared_base_shas:
            prepared_base_shas[normalized_base_ref] = _resolve_base_sha_git(
                repo_root=repo_root,
                base_sha="",
                base_ref=normalized_base_ref,
                fetch_base_ref=True,
                context=f"base ref {normalized_base_ref}",
            )
        return True, prepared_base_shas[normalized_base_ref]

    # Pass 1: Enrich and classify all open PRs before allocating branch-refresh budget.
    evaluated: list[dict[str, Any]] = []
    for pr in sorted(pull_requests, key=lambda item: item.number):
        enriched = pr
        if pr.is_draft:
            decision = classify_pr(
                enriched,
                required_checks=required_checks,
                stale_threshold=stale_threshold,
            )
            evaluated.append(
                {
                    "pr": enriched,
                    "duplicate_info": None,
                    "close_reason": None,
                    "decision": decision,
                    "local_conflict_check_clean": False,
                }
            )
            continue
        if repo_root and (pr.behind_by is None or pr.behind_by > 0):
            git_ready, resolved_base_sha = _prepare_git_base_sha(pr.base_ref_name)
            first_parent_behind: int | None = None
            if git_ready:
                first_parent_behind = count_first_parent_behind_by_git(
                    repo_root=repo_root,
                    base_sha=pr.base_ref_oid,
                    pr_number=pr.number,
                    head_sha=pr.head_ref_oid,
                    base_ref=pr.base_ref_name,
                    ensure_unshallow=False,
                    resolved_base_sha=resolved_base_sha,
                    fetch_base_ref=False,
                )
            if first_parent_behind is not None:
                enriched = PullRequestSnapshot(
                    **{**enriched.__dict__, "behind_by": first_parent_behind}
                )
            elif (
                enriched.behind_by is None
                and pr.head_ref_oid
                and hasattr(client, "fetch_compare_behind_by")
            ):
                fallback_behind = client.fetch_compare_behind_by(
                    pr.base_ref_name, pr.head_ref_oid
                )
                if fallback_behind is not None:
                    enriched = PullRequestSnapshot(
                        **{**enriched.__dict__, "behind_by": fallback_behind}
                    )

        local_conflict_check_clean = False
        mergeable_upper = pr.mergeable.upper()
        merge_state_upper = pr.merge_state_status.upper()
        if (
            repo_root
            and not enriched.conflicting_files
            and (
                mergeable_upper == "CONFLICTING"
                or merge_state_upper == "DIRTY"
                or mergeable_upper == "UNKNOWN"
            )
        ):
            git_ready, resolved_base_sha = _prepare_git_base_sha(pr.base_ref_name)
            if git_ready:
                conflict_files = detect_conflicting_files_git(
                    repo_root=repo_root,
                    base_sha=pr.base_ref_oid,
                    pr_number=pr.number,
                    head_sha=pr.head_ref_oid,
                    base_ref=pr.base_ref_name,
                    ensure_unshallow=False,
                    resolved_base_sha=resolved_base_sha,
                    fetch_base_ref=False,
                    return_none_on_error=True,
                )
                if conflict_files is not None:
                    if conflict_files:
                        enriched = PullRequestSnapshot(
                            **{**enriched.__dict__, "conflicting_files": conflict_files}
                        )
                    else:
                        local_conflict_check_clean = True

        duplicate_info = duplicate_map.get(enriched.number)
        if (
            duplicate_info is None
            and preserve_duplicate_state
            and not all_open_prs
            and LABEL_DUPLICATE_PR in enriched.labels
        ):
            duplicate_info = DuplicatePrInfo(
                canonical_pr_number=None,
                preserved_without_siblings=True,
            )

        merged_slugs_for_base = merged_by_branch_slug_by_base.get(enriched.base_ref_name)
        opted_out_or_reopened = (
            has_auto_close_opt_out_label(enriched)
            or was_reopened_after_bot_closure(enriched, allowed_bot_logins=allowed_bot_logins)
        )
        if (
            duplicate_info is None
            and not effective_preserve_duplicate
            and not enriched.is_cross_repository
            and enriched.base_ref_name == "main"
            and (not opted_out_or_reopened or LABEL_DUPLICATE_PR in enriched.labels)
        ):
            recorded_canonical = extract_recorded_canonical_pr_number(
                enriched, allowed_bot_logins=allowed_bot_logins
            )
            merged_canonical_pr: PullRequestMergeState | None = None
            if recorded_canonical is not None and recorded_canonical != enriched.number:
                cand_state = lookup_merge_state(recorded_canonical)
                if (
                    cand_state is not None
                    and cand_state.merged
                    and cand_state.state.upper() == "MERGED"
                    and cand_state.base_ref_name == "main"
                ):
                    merged_canonical_pr = cand_state

            pr_branch_slug = extract_branch_slug(enriched.head_ref_name)
            merged_slug_pr = (
                merged_slugs_for_base.get(pr_branch_slug)
                if pr_branch_slug and merged_slugs_for_base
                else None
            )
            if (
                merged_slug_pr is not None
                and (
                    merged_slug_pr.number == enriched.number
                    or not merged_slug_pr.merged
                    or merged_slug_pr.state.upper() != "MERGED"
                    or merged_slug_pr.base_ref_name != "main"
                )
            ):
                merged_slug_pr = None

            if merged_canonical_pr is not None:
                duplicate_info = DuplicatePrInfo(
                    canonical_pr_number=merged_canonical_pr.number,
                    superseded_by_merged_sibling=True,
                    canonical_is_viable=False,
                )
            elif merged_slug_pr is not None:
                duplicate_info = DuplicatePrInfo(
                    canonical_pr_number=merged_slug_pr.number,
                    matched_by_branch_slug=True,
                    branch_slug=pr_branch_slug,
                    superseded_by_merged_sibling=True,
                    canonical_is_viable=False,
                )

        open_prs_by_number[enriched.number] = enriched
        unique_files_found: list[str] = []
        close_reason = evaluate_superseded_closure(
            enriched,
            duplicate_info,
            lookup_merge_state,
            close_superseded=close_superseded,
            close_automated_duplicates=close_automated_duplicates,
            allowed_bot_logins=allowed_bot_logins,
            preserve_duplicate_state=effective_preserve_duplicate,
            inbound_merged_replacements=inbound_merged_by_base.get(enriched.base_ref_name),
            propagated_merged_replacement=propagated_merged_map.get(enriched.number),
            merged_by_branch_slug=merged_slugs_for_base,
            open_prs_by_number=open_prs_by_number,
            fetch_pr_diff=fetch_pr_diff_fn,
            unique_files_out=unique_files_found,
        )
        if duplicate_info is not None and unique_files_found and not close_reason:
            duplicate_info = DuplicatePrInfo(
                **{**duplicate_info.__dict__, "unique_files": tuple(unique_files_found)}
            )

        decision = classify_pr(
            enriched,
            required_checks=required_checks,
            stale_threshold=stale_threshold,
            duplicate_info=duplicate_info,
            close_reason=close_reason,
        )
        evaluated.append(
            {
                "pr": enriched,
                "duplicate_info": duplicate_info,
                "close_reason": close_reason,
                "decision": decision,
                "local_conflict_check_clean": local_conflict_check_clean,
            }
        )

    use_update_branch = dependabot_rebase_client is None

    def _is_unknown_recheck_candidate(entry: dict[str, Any]) -> bool:
        pr_item: PullRequestSnapshot = entry["pr"]
        dec: AuditDecision = entry["decision"]
        if pr_item.is_draft or pr_item.is_cross_repository:
            return False
        if dec.is_duplicate or dec.should_close or dec.is_conflicting:
            return False
        if pr_item.mergeable.upper() != "UNKNOWN" or pr_item.merge_state_status.upper() == "DIRTY":
            return False
        if (
            _has_active_checks(pr_item.check_contexts)
            or dec.active_pending_checks
            or pr_item.in_merge_queue
            or not pr_item.check_contexts_complete
            or dec.should_direct_merge
            or not pr_item.head_ref_oid
        ):
            return False
        return True

    # Pass 2a: Bounded read-only single-PR mergeability re-check for prioritized UNKNOWN PRs.
    unknown_rechecked = 0
    if (
        effective_unknown_recheck_max > 0
        and callable(fetch_mergeability)
    ):
        unknown_candidates = [entry for entry in evaluated if _is_unknown_recheck_candidate(entry)]
        unknown_candidates.sort(
            key=lambda entry: branch_refresh_priority_key(
                entry["pr"],
                entry["decision"],
                allowed_bot_logins=allowed_bot_logins,
                is_zero_check_stalled=is_zero_check_stalled_pr(
                    entry["pr"],
                    entry["decision"],
                    now=now,
                    grace_minutes=auto_recover_stalled_grace_minutes,
                    recover_stalled=recover_stalled,
                    allow_auto_recover=allow_auto_recover_stalled,
                ),
            )
        )
        for entry in unknown_candidates[:effective_unknown_recheck_max]:
            pr_item = entry["pr"]
            unknown_rechecked += 1
            try:
                rechecked = fetch_mergeability(
                    pr_item.number,
                    expected_head_oid=pr_item.head_ref_oid,
                )
            except TypeError:
                rechecked = fetch_mergeability(pr_item.number)
            except Exception as exc:
                print(
                    f"[audit_open_prs] warning: mergeability re-check failed for PR #{pr_item.number}: {exc}",
                    file=sys.stderr,
                )
                rechecked = None
            if (
                isinstance(rechecked, tuple)
                and len(rechecked) == 2
                and str(rechecked[0] or "").upper() != "UNKNOWN"
            ):
                new_mergeable = str(rechecked[0]).upper()
                new_merge_state = str(rechecked[1] or pr_item.merge_state_status).upper()
                updated_pr = PullRequestSnapshot(
                    **{
                        **pr_item.__dict__,
                        "mergeable": new_mergeable,
                        "merge_state_status": new_merge_state,
                    }
                )
                if (
                    repo_root
                    and not updated_pr.conflicting_files
                    and (new_mergeable == "CONFLICTING" or new_merge_state == "DIRTY")
                ):
                    git_ready, resolved_base_sha = _prepare_git_base_sha(
                        updated_pr.base_ref_name
                    )
                    if git_ready:
                        conflict_files = detect_conflicting_files_git(
                            repo_root=repo_root,
                            base_sha=updated_pr.base_ref_oid,
                            pr_number=updated_pr.number,
                            head_sha=updated_pr.head_ref_oid,
                            base_ref=updated_pr.base_ref_name,
                            ensure_unshallow=False,
                            resolved_base_sha=resolved_base_sha,
                            fetch_base_ref=False,
                            return_none_on_error=True,
                        )
                        if conflict_files:
                            updated_pr = PullRequestSnapshot(
                                **{**updated_pr.__dict__, "conflicting_files": conflict_files}
                            )
                            entry["local_conflict_check_clean"] = False
                entry["pr"] = updated_pr
                entry["decision"] = classify_pr(
                    updated_pr,
                    required_checks=required_checks,
                    stale_threshold=stale_threshold,
                    duplicate_info=entry["duplicate_info"],
                    close_reason=entry["close_reason"],
                )

    # Pass 2b: Identify refresh-eligible candidates and rank by readiness tier & recency fairness.
    stale_skipped_missing_token = 0
    stale_skipped_cap = 0
    refresh_candidates: list[tuple[tuple[int, int, float, int], bool, dict[str, Any]]] = []
    non_refresh_entries: list[dict[str, Any]] = []

    for entry in evaluated:
        pr_item = entry["pr"]
        dec = entry["decision"]
        is_manual_stalled = is_zero_check_stalled_pr(
            pr_item,
            dec,
            now=now,
            grace_minutes=auto_recover_stalled_grace_minutes,
            recover_stalled=recover_stalled,
            allow_auto_recover=False,
        )
        is_auto_stalled = not is_manual_stalled and is_zero_check_stalled_pr(
            pr_item,
            dec,
            now=now,
            grace_minutes=auto_recover_stalled_grace_minutes,
            recover_stalled=False,
            allow_auto_recover=allow_auto_recover_stalled,
        )
        is_stalled_any = is_manual_stalled or is_auto_stalled

        dependabot_comment_eligible = (
            not use_update_branch
            and is_dependabot_author(pr_item.author_login)
            and should_request_dependabot_rebase(
                pr_item,
                dec,
                allowed_bot_logins=allowed_bot_logins,
                now=now,
                cooldown_hours=effective_cooldown_hours,
                use_update_branch=False,
            )
        )
        update_branch_eligible = should_update_stale_branch(
            pr_item,
            dec,
            allowed_bot_logins=allowed_bot_logins,
            now=now,
            cooldown_hours=effective_cooldown_hours,
            branch_update_client_configured=branch_update_client is not None,
            recover_stalled=recover_stalled,
            auto_recover_stalled=allow_auto_recover_stalled,
            stalled_grace_minutes=auto_recover_stalled_grace_minutes,
        )
        if not dependabot_comment_eligible and not update_branch_eligible:
            if branch_update_client is None and effective_max_updates > 0:
                would_update = should_update_stale_branch(
                    pr_item,
                    dec,
                    allowed_bot_logins=allowed_bot_logins,
                    now=now,
                    cooldown_hours=effective_cooldown_hours,
                    branch_update_client_configured=True,
                    recover_stalled=recover_stalled,
                    auto_recover_stalled=allow_auto_recover_stalled,
                    stalled_grace_minutes=auto_recover_stalled_grace_minutes,
                )
                would_update_if_resolved = (
                    _is_unknown_recheck_candidate(entry)
                    and (is_stalled_any or (dec.is_stale and not dec.pending_checks))
                    and not _is_branch_refresh_suppressed(
                        pr_item,
                        allowed_bot_logins=allowed_bot_logins,
                        now=now,
                        cooldown_hours=0.0 if is_manual_stalled else effective_cooldown_hours,
                    )
                )
                if would_update or would_update_if_resolved:
                    stale_skipped_missing_token += 1
            non_refresh_entries.append(entry)
        else:
            priority_key = branch_refresh_priority_key(
                pr_item,
                dec,
                allowed_bot_logins=allowed_bot_logins,
                is_zero_check_stalled=is_stalled_any,
            )
            refresh_candidates.append((priority_key, is_auto_stalled, entry))

    refresh_candidates.sort(key=lambda item: item[0])

    results: list[dict[str, Any]] = []
    rebases_triggered = 0
    auto_stalled_recovered = 0

    def _process_entry(
        entry: dict[str, Any],
        *,
        allow_refresh: bool,
        allow_auto_recover_for_entry: bool,
    ) -> tuple[dict[str, Any], bool]:
        enriched: PullRequestSnapshot = entry["pr"]
        decision: AuditDecision = entry["decision"]
        plan = plan_actions(
            enriched,
            decision,
            allowed_bot_logins=allowed_bot_logins,
            allow_branch_update=allow_refresh,
            now=now,
            branch_update_cooldown_hours=effective_cooldown_hours,
            use_update_branch=use_update_branch,
            branch_update_client_configured=branch_update_client is not None,
            recover_stalled=recover_stalled,
            auto_recover_stalled=allow_auto_recover_for_entry,
            stalled_grace_minutes=auto_recover_stalled_grace_minutes,
            local_conflict_check_clean=bool(entry.get("local_conflict_check_clean", False)),
        )
        error_message: str | None = None
        try:
            actions = apply_actions(
                client=client,
                pr=enriched,
                plan=plan,
                merge_method=merge_method,
                dry_run=dry_run,
                dependabot_rebase_client=dependabot_rebase_client,
                branch_update_client=branch_update_client,
            )
        except Exception as exc:
            error_message = str(exc) or exc.__class__.__name__
            print(
                f"[audit_open_prs] error: failed to apply actions for PR #{enriched.number}: {error_message}",
                file=sys.stderr,
            )
            actions = [f"error: {error_message}"]
        auto_merge_skipped = any(
            action.startswith("skip auto-merge") for action in actions
        )
        direct_merge_skipped = any(
            action.startswith("skip direct merge") for action in actions
        )
        direct_merge_executed = any(
            action.startswith("direct merge (") or action.startswith("[dry-run] direct merge (")
            for action in actions
        )
        branch_update_failed = any(
            action.startswith("warning: failed to post Dependabot rebase comment")
            or action.startswith("warning: failed to update Dependabot branch")
            or action.startswith("warning: failed to update branch")
            or action.startswith("warning: skipped update ")
            or action.startswith("[dry-run] warning: skipped update ")
            for action in actions
        )
        rejected_rebase_sha = detect_dependabot_rebase_rejection(
            enriched, allowed_bot_logins=allowed_bot_logins
        )
        branch_update_applied = (
            (plan.request_branch_update or plan.request_dependabot_rebase)
            and not branch_update_failed
            and error_message is None
        )
        if rejected_rebase_sha is not None and not branch_update_applied:
            actions.append(
                f"warning: Dependabot rejected @dependabot rebase (head={rejected_rebase_sha[:12]}): "
                f"{DEPENDABOT_REBASE_REJECTION_PHRASE}"
            )
            branch_update_applied = False
        if direct_merge_skipped:
            auto_merge_action = "skip-merge"
        elif plan.direct_merge or direct_merge_executed:
            auto_merge_action = "direct-merge"
        elif auto_merge_skipped:
            auto_merge_action = "skip"
        elif plan.enable_auto_merge:
            auto_merge_action = "enable"
        elif plan.disable_auto_merge:
            auto_merge_action = "disable"
        else:
            auto_merge_action = "none"

        result_item = {
            "number": enriched.number,
            "title": enriched.title,
            "is_draft": enriched.is_draft,
            "head_ref_name": enriched.head_ref_name,
            "classification": decision.classification,
            "behind_by": decision.behind_by,
            "desired_labels": sorted(decision.desired_labels),
            "conflicting_files": list(decision.conflicting_files),
            "failing_checks": list(decision.failing_checks),
            "pending_checks": list(decision.pending_checks),
            "missing_checks": list(decision.missing_checks),
            "unresolved_threads": decision.unresolved_thread_count,
            "review_decision": decision.review_decision,
            "changes_requested_by": list(decision.changes_requested_by),
            "waiting_reasons": list(decision.waiting_reasons),
            "auto_merge_action": auto_merge_action,
            "enable_auto_merge": (
                plan.enable_auto_merge
                and not auto_merge_skipped
                and not direct_merge_executed
                and not direct_merge_skipped
                and error_message is None
            ),
            "disable_auto_merge": plan.disable_auto_merge,
            "direct_merge": (
                (plan.direct_merge or direct_merge_executed)
                and not direct_merge_skipped
                and error_message is None
            ),
            "branch_updated": branch_update_applied,
            "dependabot_rebase": (
                branch_update_applied and is_dependabot_author(enriched.author_login)
            ),
            "is_duplicate": decision.is_duplicate,
            "duplicate_of": (
                decision.duplicate_info.canonical_pr_number
                if decision.duplicate_info is not None
                else None
            ),
            "duplicate_siblings": (
                list(decision.duplicate_info.sibling_pr_numbers)
                if decision.duplicate_info is not None
                else []
            ),
            "duplicate_reason": (
                format_duplicate_match_reason(decision.duplicate_info)
                if decision.duplicate_info is not None
                else None
            ),
            "unique_files": (
                list(decision.duplicate_info.unique_files)
                if decision.duplicate_info is not None
                else []
            ),
            "should_close": decision.should_close,
            "closed": (
                plan.close_pr
                and not dry_run
                and error_message is None
                and any(action.startswith("close PR (") for action in actions)
            ),
            "close_reason": decision.close_reason,
            "actions": actions,
            "error": error_message,
        }
        return result_item, branch_update_applied

    for _priority_key, is_auto_stalled, entry in refresh_candidates:
        under_total_cap = effective_max_updates > 0 and rebases_triggered < effective_max_updates
        under_auto_stalled_cap = (
            not is_auto_stalled or auto_stalled_recovered < effective_auto_recover_max
        )
        allow_refresh = under_total_cap and under_auto_stalled_cap
        if not allow_refresh:
            stale_skipped_cap += 1
        result_item, branch_update_applied = _process_entry(
            entry,
            allow_refresh=allow_refresh,
            allow_auto_recover_for_entry=allow_refresh and is_auto_stalled,
        )
        if branch_update_applied:
            rebases_triggered += 1
            if is_auto_stalled:
                auto_stalled_recovered += 1
        results.append(result_item)

    for entry in non_refresh_entries:
        result_item, _ = _process_entry(
            entry,
            allow_refresh=False,
            allow_auto_recover_for_entry=False,
        )
        results.append(result_item)

    results.sort(key=lambda item: item["number"])

    if audit_stats is not None:
        audit_stats["branch_updates_triggered"] = rebases_triggered
        audit_stats["stale_skipped_missing_token"] = stale_skipped_missing_token
        audit_stats["stale_skipped_cap"] = stale_skipped_cap
        audit_stats["unknown_mergeable_rechecked"] = unknown_rechecked
        audit_stats["auto_stalled_recovered"] = auto_stalled_recovered

    return results


def _sanitize_markdown_cell(text: str) -> str:
    """Escape pipe characters and collapse newlines for Markdown table cells."""
    return " ".join(text.splitlines()).replace("|", "\\|").strip()


def _format_token_source_label(
    branch_update_token_configured: bool,
    branch_update_token_source: str | None,
) -> str:
    if not branch_update_token_configured:
        return "unset"
    cleaned = str(branch_update_token_source or "").strip()
    lowered = cleaned.lower()
    if lowered in ("github-app", "app", "app-token", "github app", "github app installation token"):
        return "GitHub App installation token"
    if cleaned and lowered != "unset":
        return cleaned
    return "BRANCH_UPDATE_TOKEN"


def _normalize_credential_slot_status(
    raw_status: str | None,
    *,
    is_active: bool,
) -> str:
    if is_active:
        return "active"
    cleaned = str(raw_status or "").strip().lower()
    if cleaned in ("active", "configured", "verification-failed", "unset"):
        return cleaned
    return "unset"


def format_refresh_credential_readiness(
    *,
    branch_update_token_configured: bool,
    branch_update_token_source: str | None = None,
    stale_skipped_missing_token: int | None = None,
    require_branch_update_token: bool = False,
    app_credential_status: str | None = None,
    branch_update_token_status: str | None = None,
    pr_automation_token_status: str | None = None,
) -> list[str]:
    """Render a non-destructive refresh-credential readiness checklist for GITHUB_STEP_SUMMARY."""
    cleaned_source = str(branch_update_token_source or "").strip().lower()
    app_active = branch_update_token_configured and cleaned_source in (
        "github-app",
        "app",
        "app-token",
        "github app",
        "github app installation token",
    )
    pat_active = branch_update_token_configured and (
        cleaned_source == "branch_update_token" or (not app_active and cleaned_source != "pr_automation_token")
    )
    automation_active = branch_update_token_configured and cleaned_source == "pr_automation_token"

    app_status = _normalize_credential_slot_status(app_credential_status, is_active=app_active)
    pat_status = _normalize_credential_slot_status(branch_update_token_status, is_active=pat_active)
    automation_status = _normalize_credential_slot_status(
        pr_automation_token_status,
        is_active=automation_active,
    )
    strict_mode_label = (
        "enabled (`PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=true`)"
        if require_branch_update_token
        else "disabled (non-blocking; `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=false`)"
    )

    lines = [
        "### Refresh Credential Readiness",
        "",
        "| Credential Slot | Priority | Status |",
        "| --- | --- | --- |",
        f"| `PR_AUDIT_APP_ID` / `PR_AUDIT_APP_PRIVATE_KEY` | 1 (Recommended — GitHub App) | `{app_status}` |",
        f"| `BRANCH_UPDATE_TOKEN` | 2 (Fine-grained PAT fallback) | `{pat_status}` |",
        f"| `PR_AUTOMATION_TOKEN` | 3 (Legacy PAT fallback) | `{automation_status}` |",
        "",
        f"- **Strict token enforcement**: {strict_mode_label}",
    ]
    if stale_skipped_missing_token is not None:
        lines.append(
            f"- **Eligible stale PRs skipped (`stale_skipped_missing_token`)**: **{stale_skipped_missing_token}**"
        )
    if not branch_update_token_configured:
        lines.extend(
            [
                "- **Onboarding checklist (`docs/AUTO-PUBLISH.md`)**:",
                "  1. Create or install a repository-scoped GitHub App with **Contents: Read and write** and **Pull requests: Read and write**.",
                "  2. Configure repository variable/secret `PR_AUDIT_APP_ID` and repository secret `PR_AUDIT_APP_PRIVATE_KEY` (or PAT fallback `BRANCH_UPDATE_TOKEN` / `PR_AUTOMATION_TOKEN`).",
                "  3. Run **Actions → PR Conflict & Merge Queue Audit → Run workflow** on `main` with `dry_run: true` to verify `--verify-refresh-token`.",
                "  4. Unconfigured repositories run in non-blocking triage-only mode by default, while configured credentials that fail verification enforce strict checks automatically on `schedule` and `workflow_dispatch`; once credentials are verified, set repository variable `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=true` to also catch accidental secret removal.",
            ]
        )
    lines.append("")
    return lines


def _unpack_workflow_runs_by_status(
    result: Any,
) -> tuple[list[dict[str, Any]], int]:
    """Normalize ``fetch_workflow_runs_by_status`` output to ``(sampled_runs, total_count)``."""
    if isinstance(result, tuple) and len(result) == 2:
        raw_runs, raw_total = result
        runs = [item for item in raw_runs if isinstance(item, dict)] if isinstance(raw_runs, list) else []
        if isinstance(raw_total, int) and not isinstance(raw_total, bool) and raw_total >= 0:
            return runs, max(raw_total, len(runs))
        return runs, len(runs)
    if isinstance(result, list):
        runs = [item for item in result if isinstance(item, dict)]
        return runs, len(runs)
    return [], 0


def collect_dynamic_queue_telemetry(
    client: Any,
    *,
    warning_threshold: int = DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD,
) -> DynamicQueueTelemetry | None:
    """Collect read-only, fail-open Actions queue counts for ``dynamic/*`` workflows."""
    if not hasattr(client, "fetch_workflow_runs_by_status"):
        return None
    threshold = max(0, int(warning_threshold))
    try:
        queued_runs, total_queued = _unpack_workflow_runs_by_status(
            client.fetch_workflow_runs_by_status("queued")
        )
        in_progress_runs, total_in_progress = _unpack_workflow_runs_by_status(
            client.fetch_workflow_runs_by_status("in_progress")
        )
    except Exception as exc:
        print(
            f"[audit_open_prs] warning: dynamic queue telemetry lookup failed (failing open): {exc}",
            file=sys.stderr,
        )
        return DynamicQueueTelemetry(
            total_queued=0,
            dynamic_queued=0,
            total_in_progress=0,
            dynamic_in_progress=0,
            warning_threshold=threshold,
            error=str(exc),
        )

    dynamic_queued = 0
    queued_by_path: dict[str, int] = {}
    for run in queued_runs:
        if not isinstance(run, dict):
            continue
        path = str(run.get("path") or "").strip()
        if path.startswith(DYNAMIC_WORKFLOW_PATH_PREFIX):
            dynamic_queued += 1
            queued_by_path[path] = queued_by_path.get(path, 0) + 1

    dynamic_in_progress = 0
    for run in in_progress_runs:
        if not isinstance(run, dict):
            continue
        path = str(run.get("path") or "").strip()
        if path.startswith(DYNAMIC_WORKFLOW_PATH_PREFIX):
            dynamic_in_progress += 1

    return DynamicQueueTelemetry(
        total_queued=total_queued,
        dynamic_queued=dynamic_queued,
        total_in_progress=total_in_progress,
        dynamic_in_progress=dynamic_in_progress,
        dynamic_queued_by_path=tuple(
            sorted(queued_by_path.items(), key=lambda pair: (-pair[1], pair[0]))
        ),
        warning_threshold=threshold,
        sampled_queued=len(queued_runs),
        sampled_in_progress=len(in_progress_runs),
    )


def format_dynamic_queue_telemetry(telemetry: DynamicQueueTelemetry) -> list[str]:
    """Render a read-only Actions dynamic-workflow queue-health section for GITHUB_STEP_SUMMARY."""
    lines = ["### Actions Queue Health (`dynamic/*` Workflows)", ""]
    if telemetry.error is not None:
        lines.extend(
            [
                f"- **Status**: `unavailable (fail-open)` — {_sanitize_markdown_cell(telemetry.error)}",
                "",
            ]
        )
        return lines

    status_label = "WARNING (queue saturated)" if telemetry.queue_saturated else "OK"
    if telemetry.queued_truncated:
        queued_line = (
            f"- **Queued runs**: **{telemetry.dynamic_queued}** `dynamic/*` sampled "
            f"(from **{telemetry.sampled_queued}** of **{telemetry.total_queued}** total; truncated)"
        )
    else:
        queued_line = (
            f"- **Queued runs**: **{telemetry.dynamic_queued}** `dynamic/*` of **{telemetry.total_queued}** total"
        )
    if telemetry.in_progress_truncated:
        in_progress_line = (
            f"- **In-progress runs**: **{telemetry.dynamic_in_progress}** `dynamic/*` sampled "
            f"(from **{telemetry.sampled_in_progress}** of **{telemetry.total_in_progress}** total; truncated)"
        )
    else:
        in_progress_line = (
            f"- **In-progress runs**: **{telemetry.dynamic_in_progress}** `dynamic/*` of **{telemetry.total_in_progress}** total"
        )
    lines.extend(
        [
            f"- **Status**: `{status_label}` (warning threshold: `> {telemetry.warning_threshold}` queued `dynamic/*` runs)",
            queued_line,
            in_progress_line,
        ]
    )
    if telemetry.dynamic_queued_by_path:
        breakdown = ", ".join(
            f"`{_sanitize_markdown_cell(path)}`: {count}"
            for path, count in telemetry.dynamic_queued_by_path
        )
        if telemetry.queued_truncated:
            lines.append(
                f"- **Queued `dynamic/*` breakdown (sampled from {telemetry.sampled_queued} of {telemetry.total_queued} queued runs)**: {breakdown}"
            )
        else:
            lines.append(f"- **Queued `dynamic/*` breakdown**: {breakdown}")
    if telemetry.queue_saturated:
        lines.extend(
            [
                "",
                (
                    f"> **WARNING**: **{telemetry.dynamic_queued}** queued `dynamic/*` workflow run(s) "
                    f"exceed the saturation threshold (`{telemetry.warning_threshold}`). "
                    f"Disable GitHub Default Setup toggles per `{CUTOVER_RUNBOOK_PATH}` and run "
                    f"`{DRAIN_WORKFLOW_PATH}` (`workflow_dispatch`, dry-run first) to clear the backlog."
                ),
            ]
        )
    lines.append("")
    return lines


def format_step_summary(
    results: Sequence[dict[str, Any]],
    dry_run: bool,
    *,
    branch_update_token_configured: bool = True,
    branch_update_token_source: str | None = None,
    max_branch_updates: int | None = None,
    stale_skipped_missing_token: int | None = None,
    stale_skipped_cap: int | None = None,
    unknown_mergeable_rechecked: int | None = None,
    require_branch_update_token: bool = False,
    app_credential_status: str | None = None,
    branch_update_token_status: str | None = None,
    pr_automation_token_status: str | None = None,
    dynamic_queue_telemetry: DynamicQueueTelemetry | None = None,
) -> str:
    """Format a deterministic Markdown table for GITHUB_STEP_SUMMARY."""
    mode = "Dry-Run" if dry_run else "Live"
    non_draft_results = [item for item in results if not item.get("is_draft")]
    draft_results = [item for item in results if item.get("is_draft")]
    error_count = sum(1 for item in results if item.get("error"))
    refreshes_triggered = sum(1 for item in non_draft_results if item.get("branch_updated"))
    token_source_label = _format_token_source_label(
        branch_update_token_configured,
        branch_update_token_source,
    )
    budget_text = (
        f"**{refreshes_triggered} / {max_branch_updates}**"
        if max_branch_updates is not None
        else f"**{refreshes_triggered}**"
    )
    lines = [
        f"## PR Conflict & Merge Queue Audit ({mode})",
        "",
        f"Audited **{len(non_draft_results)}** open non-draft pull request(s).",
        "",
        f"- **Refresh token source**: `{token_source_label}`",
        f"- **Branch refreshes triggered**: {budget_text}",
    ]
    if stale_skipped_missing_token is not None:
        lines.append(
            f"- **Stale PRs skipped (missing refresh credentials)**: **{stale_skipped_missing_token}**"
        )
    if stale_skipped_cap is not None:
        lines.append(
            f"- **Stale PRs skipped (per-run refresh cap)**: **{stale_skipped_cap}**"
        )
    if unknown_mergeable_rechecked:
        lines.append(
            f"- **`UNKNOWN` mergeability re-checked**: **{unknown_mergeable_rechecked}**"
        )
    lines.append("")
    if not branch_update_token_configured:
        skipped_clause = (
            f" ({stale_skipped_missing_token} eligible stale PR(s) skipped)"
            if stale_skipped_missing_token is not None
            else ""
        )
        lines.append(
            f"> **Warning**: `BRANCH_UPDATE_TOKEN` is unset; automated `update-branch` refreshes "
            f"were skipped{skipped_clause} (fail-closed guardrail to prevent `GITHUB_TOKEN` from suppressing "
            "`pull_request` workflows). Configure `PR_AUDIT_APP_ID` + `PR_AUDIT_APP_PRIVATE_KEY` "
            "(recommended), `BRANCH_UPDATE_TOKEN`, or `PR_AUTOMATION_TOKEN` (see `docs/AUTO-PUBLISH.md`)."
        )
        lines.append("")
    lines.extend(
        format_refresh_credential_readiness(
            branch_update_token_configured=branch_update_token_configured,
            branch_update_token_source=branch_update_token_source,
            stale_skipped_missing_token=stale_skipped_missing_token,
            require_branch_update_token=require_branch_update_token,
            app_credential_status=app_credential_status,
            branch_update_token_status=branch_update_token_status,
            pr_automation_token_status=pr_automation_token_status,
        )
    )
    if dynamic_queue_telemetry is not None:
        lines.extend(format_dynamic_queue_telemetry(dynamic_queue_telemetry))
    if error_count:
        lines.append(
            f"Encountered errors on **{error_count}** pull request(s); remaining pull requests were still audited."
        )
        lines.append("")
    if not non_draft_results:
        lines.append("No open non-draft pull requests found.")
    else:
        lines.extend(
            [
                "| PR | Classification | Behind `main` | Auto-Merge | Labels | Actions |",
                "| --- | --- | ---: | --- | --- | --- |",
            ]
        )
        for item in non_draft_results:
            behind = "—" if item["behind_by"] is None else str(item["behind_by"])
            auto_merge_raw = item.get("auto_merge_action", "none")
            auto_merge = (
                f"`{auto_merge_raw}`"
                if auto_merge_raw in ("enable", "disable", "skip", "direct-merge", "skip-merge")
                else "—"
            )
            labels = ", ".join(f"`{lbl}`" for lbl in item["desired_labels"]) or "—"
            actions = (
                "; ".join(_sanitize_markdown_cell(str(action)) for action in item["actions"])
                or "no changes"
            )
            lines.append(
                f"| #{item['number']} | `{item['classification']}` | {behind} | {auto_merge} | {labels} | {actions} |"
            )
        duplicate_items = [item for item in non_draft_results if item.get("is_duplicate")]
        if duplicate_items:
            lines.extend(["", "### Duplicate Pull Requests", ""])
            for item in duplicate_items:
                canonical = item.get("duplicate_of")
                reason = _sanitize_markdown_cell(str(item.get("duplicate_reason") or ""))
                if canonical is not None:
                    reason_suffix = f" ({reason})" if reason else ""
                    lines.append(
                        f"- PR #{item['number']} duplicates canonical PR #{canonical}{reason_suffix}"
                    )
                else:
                    reason_suffix = f" ({reason})" if reason else ""
                    lines.append(
                        f"- PR #{item['number']} has a possible duplicate requiring review{reason_suffix}"
                    )
        closed_items = [item for item in non_draft_results if item.get("should_close")]
        if closed_items:
            heading = (
                "### Superseded Pull Requests (Dry-Run — Would Close)"
                if dry_run
                else "### Auto-Closed Superseded Pull Requests"
            )
            lines.extend(["", heading, ""])
            for item in closed_items:
                reason = _sanitize_markdown_cell(str(item.get("close_reason") or "superseded"))
                lines.append(f"- PR #{item['number']}: {reason}")
    if draft_results:
        conflicting_drafts = [
            item
            for item in draft_results
            if item.get("classification") == "conflicting"
            or LABEL_MERGE_CONFLICT in (item.get("desired_labels") or ())
        ]
        stale_drafts = [
            item
            for item in draft_results
            if LABEL_STALE_BRANCH in (item.get("desired_labels") or ())
        ]
        prefix_counts: dict[str, dict[str, int]] = {}
        for item in draft_results:
            head_ref = str(item.get("head_ref_name") or "").strip()
            prefix = f"{head_ref.split('/', 1)[0]}/" if "/" in head_ref else "(no prefix)"
            bucket = prefix_counts.setdefault(prefix, {"total": 0, "conflicting": 0, "stale": 0})
            bucket["total"] += 1
            desired = item.get("desired_labels") or ()
            if item.get("classification") == "conflicting" or LABEL_MERGE_CONFLICT in desired:
                bucket["conflicting"] += 1
            if LABEL_STALE_BRANCH in desired:
                bucket["stale"] += 1
        lines.extend(
            [
                "",
                "### Draft Pull Requests",
                "",
                f"- **Total open drafts**: **{len(draft_results)}**",
                f"- **Conflicting drafts (`{LABEL_MERGE_CONFLICT}`)**: **{len(conflicting_drafts)}**",
                f"- **Stale drafts (`{LABEL_STALE_BRANCH}`)**: **{len(stale_drafts)}**",
                "",
                "| Branch Prefix | Total Drafts | Conflicting | Stale |",
                "| --- | ---: | ---: | ---: |",
            ]
        )
        for prefix, counts in sorted(
            prefix_counts.items(),
            key=lambda pair: (-pair[1]["total"], pair[0]),
        ):
            lines.append(
                f"| `{_sanitize_markdown_cell(prefix)}` | {counts['total']} | {counts['conflicting']} | {counts['stale']} |"
            )
        if conflicting_drafts:
            pr_refs = ", ".join(f"#{item['number']}" for item in conflicting_drafts)
            lines.extend(["", f"- **Conflicting draft PRs**: {pr_refs}"])
    return "\n".join(lines) + "\n"


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Audit open PRs for merge conflicts, drift, exclusions, and Merge Queue eligibility."
    )
    parser.add_argument(
        "--repo",
        default=os.environ.get("GITHUB_REPOSITORY", "Kaleaon/Linkpoint-Android"),
        help="Target GitHub repository in owner/repo format.",
    )
    parser.add_argument(
        "--base-branch",
        default="main",
        help="Target base branch name (default: main).",
    )
    parser.add_argument(
        "--ruleset",
        default=".github/rulesets/main-protection.json",
        help="Path to main-protection.json ruleset file.",
    )
    parser.add_argument(
        "--stale-threshold",
        type=int,
        default=DEFAULT_STALE_THRESHOLD,
        help=f"Commits behind base branch before applying {LABEL_STALE_BRANCH} (default: {DEFAULT_STALE_THRESHOLD}).",
    )
    parser.add_argument(
        "--max-branch-updates",
        "--max-dependabot-rebases",
        dest="max_branch_updates",
        type=int,
        default=DEFAULT_MAX_BRANCH_UPDATES_PER_RUN,
        help=(
            "Maximum number of eligible stale PRs to refresh via update-branch (or '@dependabot rebase') "
            f"per audit run (default: {DEFAULT_MAX_BRANCH_UPDATES_PER_RUN}; 0 disables)."
        ),
    )
    parser.add_argument(
        "--branch-update-cooldown-hours",
        "--dependabot-rebase-cooldown-hours",
        dest="branch_update_cooldown_hours",
        type=float,
        default=DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS,
        help=(
            "Minimum hours between automated branch refreshes on the same PR "
            f"(default: {DEFAULT_BRANCH_UPDATE_COOLDOWN_HOURS:g})."
        ),
    )
    parser.add_argument(
        "--pr-number",
        type=int,
        default=None,
        help="Optional single PR number to audit.",
    )
    parser.add_argument(
        "--repo-root",
        default=".",
        help="Local git checkout path used for read-only conflict file detection.",
    )
    parser.add_argument(
        "--bot-login",
        default=None,
        help="Optional bot author login override allowed for triage comment updates (defaults to github-actions / github-actions[bot]).",
    )
    parser.add_argument(
        "--recover-stalled",
        action="store_true",
        help=(
            "Allow update-branch recovery refreshes on pull requests with zero check contexts "
            "(requires BRANCH_UPDATE_TOKEN)."
        ),
    )
    parser.add_argument(
        "--auto-recover-stalled-max",
        type=int,
        default=0,
        help=(
            "Maximum automatic zero-check stall recovery refreshes per run when a PR has zero "
            "check contexts beyond the grace window (default: 0; scheduled runs pass 3)."
        ),
    )
    parser.add_argument(
        "--auto-recover-stalled-grace-minutes",
        type=float,
        default=DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES,
        help=(
            "Minimum age in minutes before a zero-check PR qualifies for automatic recovery "
            f"(default: {DEFAULT_AUTO_RECOVER_STALLED_GRACE_MINUTES:g})."
        ),
    )
    parser.add_argument(
        "--max-unknown-mergeable-rechecks",
        type=int,
        default=DEFAULT_MAX_UNKNOWN_MERGEABLE_RECHECKS,
        help=(
            "Maximum single-PR mergeability re-checks per run for stale PRs reporting mergeable=UNKNOWN "
            f"(default: {DEFAULT_MAX_UNKNOWN_MERGEABLE_RECHECKS}; 0 disables)."
        ),
    )
    parser.add_argument(
        "--branch-update-token-source",
        default=None,
        help="Optional label describing the active branch-update credential source for step summary reporting.",
    )
    parser.add_argument(
        "--app-credential-status",
        default=None,
        help="Optional non-secret readiness status for PR_AUDIT_APP_ID/PR_AUDIT_APP_PRIVATE_KEY (configured|verification-failed|unset).",
    )
    parser.add_argument(
        "--branch-update-token-status",
        default=None,
        help="Optional non-secret readiness status for BRANCH_UPDATE_TOKEN (configured|verification-failed|unset).",
    )
    parser.add_argument(
        "--pr-automation-token-status",
        default=None,
        help="Optional non-secret readiness status for PR_AUTOMATION_TOKEN (configured|verification-failed|unset).",
    )
    parser.add_argument(
        "--require-branch-update-token",
        action="store_true",
        help="Exit with status 1 after completing the audit if no non-GITHUB_TOKEN refresh credential is configured.",
    )
    parser.add_argument(
        "--verify-refresh-token",
        action="store_true",
        help=(
            "Verify that the resolved non-GITHUB_TOKEN branch-update credential authenticates "
            "against the target repository without mutating pull requests, then exit."
        ),
    )
    parser.add_argument(
        "--no-close-superseded",
        action="store_false",
        dest="close_superseded",
        default=True,
        help="Disable automatic closure of provably superseded pull requests.",
    )
    parser.add_argument(
        "--close-automated-duplicates",
        action="store_true",
        default=False,
        help=(
            "Enable guarded pre-merge auto-closure for automated stitch/* duplicate PRs "
            "targeting main when an open same-repo canonical sibling is confirmed MERGEABLE."
        ),
    )
    parser.add_argument(
        "--dynamic-queue-warning-threshold",
        type=int,
        default=DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD,
        help=(
            "Warn in GITHUB_STEP_SUMMARY when queued dynamic/* workflow runs exceed this threshold "
            f"(default: {DEFAULT_DYNAMIC_QUEUE_WARNING_THRESHOLD})."
        ),
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Compute and log deterministic decisions without modifying labels, comments, auto-merge, workflow runs, or PR state.",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="Print structured JSON summary to stdout.",
    )
    args = parser.parse_args(argv)
    args.max_dependabot_rebases = args.max_branch_updates
    args.dependabot_rebase_cooldown_hours = args.branch_update_cooldown_hours
    return args


def resolve_branch_update_token(
    environ: dict[str, str] | os._Environ[str],
    *,
    gh_token: str = "",
    explicit_source: str | None = None,
) -> tuple[str, str]:
    """Resolve the non-GITHUB_TOKEN branch-update credential and source label (fail closed)."""
    cleaned_gh = str(gh_token or "").strip()
    cleaned_source = str(
        explicit_source or environ.get("BRANCH_UPDATE_TOKEN_SOURCE") or ""
    ).strip()

    primary = (environ.get("BRANCH_UPDATE_TOKEN") or "").strip()
    if primary:
        if cleaned_gh and primary == cleaned_gh:
            print(
                "[audit_open_prs] warning: ignoring BRANCH_UPDATE_TOKEN because it matches GH_TOKEN/GITHUB_TOKEN (fail-closed guardrail).",
                file=sys.stderr,
            )
        else:
            source = (
                cleaned_source
                if cleaned_source and cleaned_source.lower() != "unset"
                else "BRANCH_UPDATE_TOKEN"
            )
            return (primary, source)

    fallback = (environ.get("PR_AUTOMATION_TOKEN") or "").strip()
    if fallback:
        if cleaned_gh and fallback == cleaned_gh:
            print(
                "[audit_open_prs] warning: ignoring PR_AUTOMATION_TOKEN because it matches GH_TOKEN/GITHUB_TOKEN (fail-closed guardrail).",
                file=sys.stderr,
            )
        else:
            return (fallback, "PR_AUTOMATION_TOKEN")

    return ("", "unset")


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    if args.verify_refresh_token:
        gh_token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
        branch_update_token, branch_update_token_source = resolve_branch_update_token(
            os.environ,
            gh_token=gh_token,
            explicit_source=args.branch_update_token_source,
        )
        if not branch_update_token:
            print(
                "audit_open_prs error: --verify-refresh-token found no valid non-GITHUB_TOKEN "
                "refresh credential (configure PR_AUDIT_APP_ID + PR_AUDIT_APP_PRIVATE_KEY, "
                "BRANCH_UPDATE_TOKEN, or PR_AUTOMATION_TOKEN).",
                file=sys.stderr,
            )
            return 1
        try:
            GitHubClient(repo=args.repo, token=branch_update_token).verify_repository_access()
        except Exception:
            # Never include upstream response bodies or credentials in verification logs.
            print(
                "audit_open_prs error: unable to verify exact repository and explicit write permission.",
                file=sys.stderr,
            )
            return 1
        print(
            f"[audit_open_prs] Verified refresh credential "
            f"(source={branch_update_token_source}) against {args.repo}."
        )
        return 0

    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
    if not token:
        print(
            "audit_open_prs error: GH_TOKEN or GITHUB_TOKEN environment variable is required.",
            file=sys.stderr,
        )
        return 1

    required_checks, merge_method = load_ruleset_config(Path(args.ruleset))
    client = GitHubClient(repo=args.repo, token=token)
    dependabot_rebase_token = (os.environ.get("DEPENDABOT_REBASE_TOKEN") or "").strip()
    dependabot_rebase_client = (
        GitHubClient(repo=args.repo, token=dependabot_rebase_token)
        if dependabot_rebase_token
        else None
    )
    branch_update_token, branch_update_token_source = resolve_branch_update_token(
        os.environ,
        gh_token=token,
        explicit_source=args.branch_update_token_source,
    )
    branch_update_client = (
        GitHubClient(repo=args.repo, token=branch_update_token)
        if branch_update_token
        else None
    )
    if branch_update_client is None:
        if args.recover_stalled or args.max_branch_updates <= 0:
            print(
                "[audit_open_prs] warning: BRANCH_UPDATE_TOKEN is unset; "
                "skipping update-branch API calls (failing closed to avoid GITHUB_TOKEN check suppression).",
                file=sys.stderr,
            )
        if args.recover_stalled:
            print(
                "audit_open_prs error: --recover-stalled requires BRANCH_UPDATE_TOKEN to be set.",
                file=sys.stderr,
            )
            summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
            if summary_path:
                with open(summary_path, "a", encoding="utf-8") as fh:
                    fh.write(
                        "## PR Conflict & Merge Queue Audit\n\n"
                        "> **Error**: `--recover-stalled` requires `BRANCH_UPDATE_TOKEN` to be configured.\n"
                    )
            return 1
    open_prs = client.fetch_open_pull_requests(
        base_branch=args.base_branch,
        pr_number=args.pr_number,
        skip_compare=bool(args.repo_root),
    )
    sibling_candidates = getattr(client, "last_open_pr_candidates", None)
    allowed_bot_logins = (args.bot_login,) if args.bot_login else None
    audit_stats: dict[str, int] = {}
    results = audit_pull_requests(
        client=client,
        pull_requests=open_prs,
        required_checks=required_checks,
        merge_method=merge_method,
        stale_threshold=args.stale_threshold,
        dry_run=args.dry_run,
        repo_root=args.repo_root,
        allowed_bot_logins=allowed_bot_logins,
        max_branch_updates=args.max_branch_updates,
        branch_update_cooldown_hours=args.branch_update_cooldown_hours,
        dependabot_rebase_client=dependabot_rebase_client,
        branch_update_client=branch_update_client,
        recover_stalled=args.recover_stalled,
        all_open_prs=sibling_candidates or None,
        preserve_duplicate_state=(args.pr_number is not None and not sibling_candidates),
        close_superseded=args.close_superseded,
        close_automated_duplicates=args.close_automated_duplicates,
        max_unknown_mergeable_rechecks=args.max_unknown_mergeable_rechecks,
        auto_recover_stalled_max=args.auto_recover_stalled_max,
        auto_recover_stalled_grace_minutes=args.auto_recover_stalled_grace_minutes,
        audit_stats=audit_stats,
    )

    if args.json:
        print(json.dumps(results, indent=2, sort_keys=True))
    else:
        mode = "dry-run" if args.dry_run else "live"
        non_draft_count = sum(1 for item in results if not item.get("is_draft"))
        draft_count = sum(1 for item in results if item.get("is_draft"))
        draft_clause = f" and {draft_count} open draft PR(s)" if draft_count else ""
        print(
            f"[audit_open_prs] Audited {non_draft_count} open non-draft PR(s){draft_clause} in {args.repo} "
            f"(mode={mode}, merge_method={merge_method}, stale_threshold={args.stale_threshold}, "
            f"refresh_token_source={branch_update_token_source})."
        )
        for item in results:
            actions_text = "; ".join(item["actions"]) if item["actions"] else "no changes"
            draft_tag = " [draft]" if item.get("is_draft") else ""
            print(
                f"  PR #{item['number']}{draft_tag}: classification={item['classification']} "
                f"behind={item['behind_by']} labels={item['desired_labels']} actions=[{actions_text}]"
            )

    dynamic_queue_telemetry = collect_dynamic_queue_telemetry(
        client,
        warning_threshold=args.dynamic_queue_warning_threshold,
    )
    if dynamic_queue_telemetry is not None and dynamic_queue_telemetry.queue_saturated:
        print(
            f"[audit_open_prs] WARNING: {dynamic_queue_telemetry.dynamic_queued} queued dynamic/* "
            f"workflow run(s) exceed threshold {dynamic_queue_telemetry.warning_threshold} "
            f"(see {CUTOVER_RUNBOOK_PATH} and {DRAIN_WORKFLOW_PATH}).",
            file=sys.stderr,
        )

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write(
                format_step_summary(
                    results,
                    dry_run=args.dry_run,
                    branch_update_token_configured=branch_update_client is not None,
                    branch_update_token_source=branch_update_token_source,
                    max_branch_updates=args.max_branch_updates,
                    stale_skipped_missing_token=audit_stats.get("stale_skipped_missing_token"),
                    stale_skipped_cap=audit_stats.get("stale_skipped_cap"),
                    unknown_mergeable_rechecked=audit_stats.get("unknown_mergeable_rechecked"),
                    require_branch_update_token=args.require_branch_update_token,
                    app_credential_status=args.app_credential_status,
                    branch_update_token_status=args.branch_update_token_status,
                    pr_automation_token_status=args.pr_automation_token_status,
                    dynamic_queue_telemetry=dynamic_queue_telemetry,
                )
            )

    if args.require_branch_update_token and branch_update_client is None:
        print(
            "audit_open_prs error: --require-branch-update-token is enabled "
            "(either automatically after a configured credential failed verification "
            "or via PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=true), "
            "but no valid non-GITHUB_TOKEN branch-update credential is available. "
            "Configure or rotate PR_AUDIT_APP_ID + PR_AUDIT_APP_PRIVATE_KEY (recommended), "
            "BRANCH_UPDATE_TOKEN, or PR_AUTOMATION_TOKEN, or set repository variable "
            "PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=false to temporarily opt out "
            "(see docs/AUTO-PUBLISH.md).",
            file=sys.stderr,
        )
        return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())
