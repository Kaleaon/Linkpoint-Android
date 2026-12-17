#!/usr/bin/env bash
# Verifies that the target commit (or every first-parent commit in the pushed
# range before..commit_ref) on refs/heads/main either is a merge commit
# (>= 2 parents) or maps to an associated merged pull request via the GitHub API
# (GET /repos/{owner}/{repo}/commits/{sha}/pulls), rejecting unauthorized
# single-parent direct pushes.
#
# Usage:
#   ./tools/ci/check_main_merge_commit.sh [--before <sha>] [--checkpoint-workflow <workflow>] [commit_ref]
#
# Environment variables:
#   GITHUB_EVENT_BEFORE                 Optional base commit SHA when --before is omitted
#   GITHUB_EVENT_NAME                   Optional GitHub Actions event name (workflow_dispatch skips checkpoint query)
#   GITHUB_RUN_ID                       Optional current workflow run ID to exclude from checkpoint lookup
#   GITHUB_REPOSITORY                   Repository in "owner/repo" format (required when parent count < 2 or checkpointing)
#   GITHUB_TOKEN                        Optional Bearer token (read-only pull-requests: read, actions: read)
#   GITHUB_API_URL                      GitHub REST API base URL (default: https://api.github.com)
#   CHECK_MAIN_MERGE_CHECKPOINT_WORKFLOW Optional workflow file/ID for checkpoint base resolution
#   CHECK_MAIN_MERGE_TARGET_BRANCH      Expected PR base branch (default: main)
#   CHECK_MAIN_MERGE_MAX_ATTEMPTS       Max API attempts for transient/consistency retries (default: 4)
#   CHECK_MAIN_MERGE_RETRY_DELAY_SECS   Base backoff delay in seconds between retries (default: 2)
#   CHECK_MAIN_MERGE_TIMEOUT_SECS       Per-request HTTP timeout in seconds (default: 15)
#   CHECK_MAIN_MERGE_DEEPEN_STEP        Commits fetched per shallow --deepen step (default: 50)
#   CHECK_MAIN_MERGE_DEEPEN_MAX_STEPS   Max shallow --deepen iterations (default: 10)
#   CHECK_MAIN_MERGE_GIT_REMOTE         Git remote name used for shallow deepening (default: origin)
#   CHECK_MAIN_MERGE_FALLBACK_LOOKBACK  First-parent commit window when checkpoint API fails and before is empty (default: 10)

set -euo pipefail

ZERO_SHA="0000000000000000000000000000000000000000"
BEFORE_SHA="${GITHUB_EVENT_BEFORE:-}"
CHECKPOINT_WORKFLOW="${CHECK_MAIN_MERGE_CHECKPOINT_WORKFLOW:-}"
COMMIT_REF=""

while [ "$#" -gt 0 ]; do
    case "$1" in
        --before)
            if [ "$#" -lt 2 ]; then
                echo "check_main_merge_commit error: --before requires a commit SHA argument." >&2
                exit 2
            fi
            BEFORE_SHA="$2"
            shift 2
            ;;
        --before=*)
            BEFORE_SHA="${1#*=}"
            shift
            ;;
        --checkpoint-workflow)
            if [ "$#" -lt 2 ]; then
                echo "check_main_merge_commit error: --checkpoint-workflow requires a workflow file or ID argument." >&2
                exit 2
            fi
            CHECKPOINT_WORKFLOW="$2"
            shift 2
            ;;
        --checkpoint-workflow=*)
            CHECKPOINT_WORKFLOW="${1#*=}"
            shift
            ;;
        --)
            shift
            if [ "$#" -gt 0 ]; then
                if [ -n "$COMMIT_REF" ] || [ "$#" -gt 1 ]; then
                    echo "check_main_merge_commit error: unexpected extra positional arguments: $*" >&2
                    exit 2
                fi
                COMMIT_REF="$1"
                shift
            fi
            ;;
        -*)
            echo "check_main_merge_commit error: unknown option '$1'." >&2
            exit 2
            ;;
        *)
            if [ -n "$COMMIT_REF" ]; then
                echo "check_main_merge_commit error: unexpected extra positional argument '$1'." >&2
                exit 2
            fi
            COMMIT_REF="$1"
            shift
            ;;
    esac
done

COMMIT_REF="${COMMIT_REF:-HEAD}"

if ! TARGET_SHA="$(git rev-parse --verify "${COMMIT_REF}^{commit}" 2>/dev/null)"; then
    echo "::error title=Invalid target commit for main push verification::Target commit ref '${COMMIT_REF}' could not be resolved in local git history."
    echo "check_main_merge_commit error: target commit ref '${COMMIT_REF}' does not exist in local git history." >&2
    exit 1
fi

check_commit() {
    local target_commit="$1"
    local parents_line
    parents_line="$(git rev-list --parents -n 1 "$target_commit")"

    # Format: "<commit_sha> [<parent1_sha> [<parent2_sha> ...]]"
    local -a fields
    read -r -a fields <<< "$parents_line"
    local commit_sha="${fields[0]}"
    local parent_count=$((${#fields[@]} - 1))

    if [ "$parent_count" -ge 2 ]; then
        echo "[check_main_merge_commit] OK: ${commit_sha} is a merge commit with ${parent_count} parents."
        return 0
    fi

    local subject
    subject="$(git log -1 --pretty=format:%s "$commit_sha")"

    if ! command -v python3 >/dev/null 2>&1; then
        echo "::error title=GitHub API error verifying PR provenance::python3 is required to verify pull request provenance for commit ${commit_sha}"
        echo "check_main_merge_commit error: python3 is required to verify pull request provenance for ${commit_sha}." >&2
        return 1
    fi

    COMMIT_SHA="$commit_sha" \
    PARENT_COUNT="$parent_count" \
    COMMIT_SUBJECT="$subject" \
    python3 - <<'PY'
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request


def escape_annotation(value: str) -> str:
    return (
        value.replace("%", "%25")
        .replace("\r", "%0D")
        .replace("\n", "%0A")
    )


def parse_positive_int(env_name: str, default: int) -> int:
    raw = os.environ.get(env_name, "").strip()
    if not raw:
        return default
    try:
        parsed = int(raw)
    except ValueError:
        return default
    return max(1, parsed)


def parse_non_negative_float(env_name: str, default: float) -> float:
    raw = os.environ.get(env_name, "").strip()
    if not raw:
        return default
    try:
        parsed = float(raw)
    except ValueError:
        return default
    return max(0.0, parsed)


sha = os.environ["COMMIT_SHA"]
parent_count = os.environ["PARENT_COUNT"]
subject = os.environ.get("COMMIT_SUBJECT", "")
repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
token = os.environ.get("GITHUB_TOKEN", "").strip()
api_url = os.environ.get("GITHUB_API_URL", "https://api.github.com").strip() or "https://api.github.com"
target_branch = os.environ.get("CHECK_MAIN_MERGE_TARGET_BRANCH", "main").strip() or "main"
max_attempts = parse_positive_int("CHECK_MAIN_MERGE_MAX_ATTEMPTS", 4)
retry_delay = parse_non_negative_float("CHECK_MAIN_MERGE_RETRY_DELAY_SECS", 2.0)
timeout_secs = parse_non_negative_float("CHECK_MAIN_MERGE_TIMEOUT_SECS", 15.0)
if timeout_secs <= 0.0:
    timeout_secs = 15.0

if not repo or repo.count("/") != 1:
    msg = (
        f"Commit {sha} on refs/heads/{target_branch} has {parent_count} parent(s) "
        f"and GITHUB_REPOSITORY is unset or invalid so pull request provenance could not be verified: {subject}"
    )
    print(f"::error title=Direct push detected on main::{escape_annotation(msg)}")
    print(
        f"check_main_merge_commit error: single-parent direct push detected on main "
        f"(GITHUB_REPOSITORY unset/invalid; {sha}: {subject}).",
        file=sys.stderr,
    )
    sys.exit(1)

owner, repo_name = repo.split("/", 1)
if not owner or not repo_name:
    msg = (
        f"Commit {sha} on refs/heads/{target_branch} has {parent_count} parent(s) "
        f"and GITHUB_REPOSITORY ({repo}) is invalid so pull request provenance could not be verified: {subject}"
    )
    print(f"::error title=Direct push detected on main::{escape_annotation(msg)}")
    print(
        f"check_main_merge_commit error: single-parent direct push detected on main "
        f"(invalid GITHUB_REPOSITORY={repo!r}; {sha}: {subject}).",
        file=sys.stderr,
    )
    sys.exit(1)

endpoint = (
    f"{api_url.rstrip('/')}/repos/"
    f"{urllib.parse.quote(owner, safe='')}/"
    f"{urllib.parse.quote(repo_name, safe='')}/commits/"
    f"{urllib.parse.quote(sha, safe='')}/pulls?per_page=100"
)

headers = {
    "Accept": "application/vnd.github+json",
    "X-GitHub-Api-Version": "2022-11-28",
    "User-Agent": "Linkpoint-Android-check-main-merge-commit",
}
if token:
    headers["Authorization"] = f"Bearer {token}"

retryable_statuses = {404, 408, 422, 429, 500, 502, 503, 504}
last_api_error: str | None = None
attempts_made = 0

for attempt in range(1, max_attempts + 1):
    attempts_made = attempt
    req = urllib.request.Request(endpoint, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout_secs) as resp:
            raw_body = resp.read().decode("utf-8", errors="replace")
        payload = json.loads(raw_body)
        if not isinstance(payload, list):
            raise ValueError(f"Expected JSON array from GitHub pulls API, got {type(payload).__name__}")

        last_api_error = None
        for pr in payload:
            if not isinstance(pr, dict):
                continue
            merged_at = pr.get("merged_at")
            if not isinstance(merged_at, str) or not merged_at.strip():
                continue
            base = pr.get("base")
            if isinstance(base, dict):
                base_ref = base.get("ref")
                if isinstance(base_ref, str) and base_ref and base_ref != target_branch:
                    continue
            pr_number = pr.get("number")
            pr_url = pr.get("html_url")
            suffix = f" ({pr_url})" if isinstance(pr_url, str) and pr_url else ""
            print(
                f"[check_main_merge_commit] OK: {sha} is associated with merged PR #{pr_number}{suffix}."
            )
            sys.exit(0)

        # No merged PR found yet; retry briefly to absorb post-merge eventual consistency.
        if attempt < max_attempts and retry_delay > 0:
            time.sleep(retry_delay * attempt)
    except urllib.error.HTTPError as exc:
        body_snippet = ""
        try:
            body_snippet = exc.read().decode("utf-8", errors="replace").strip().replace("\n", " ")[:200]
        except Exception:
            body_snippet = ""
        last_api_error = f"HTTP {exc.code}" + (f" ({body_snippet})" if body_snippet else "")

        is_rate_limited_403 = exc.code == 403 and (
            exc.headers.get("X-RateLimit-Remaining") == "0"
            or bool(exc.headers.get("Retry-After"))
        )
        should_retry = exc.code in retryable_statuses or is_rate_limited_403
        if should_retry and attempt < max_attempts:
            if retry_delay > 0:
                time.sleep(retry_delay * attempt)
            continue
        break
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError, ValueError) as exc:
        last_api_error = f"{type(exc).__name__}: {exc}"
        if attempt < max_attempts:
            if retry_delay > 0:
                time.sleep(retry_delay * attempt)
            continue
        break

if last_api_error is not None:
    msg = (
        f"Failed to verify pull request provenance for commit {sha} ({subject}) "
        f"via GitHub API after {attempts_made} attempt(s): {last_api_error}"
    )
    print(f"::error title=GitHub API error verifying PR provenance::{escape_annotation(msg)}")
    print(f"check_main_merge_commit error: {msg}", file=sys.stderr)
    sys.exit(1)

msg = (
    f"Commit {sha} on refs/heads/{target_branch} has {parent_count} parent(s) "
    f"and no associated merged pull request: {subject}"
)
print(f"::error title=Direct push detected on main::{escape_annotation(msg)}")
print(
    f"check_main_merge_commit error: single-parent direct push detected on main "
    f"with no associated merged pull request ({sha}: {subject}).",
    file=sys.stderr,
)
sys.exit(1)
PY
}

resolve_checkpoint_sha() {
    local workflow_id="$1"
    if ! command -v python3 >/dev/null 2>&1; then
        echo "::warning title=Guardrail checkpoint lookup skipped::python3 is unavailable; falling back to GITHUB_EVENT_BEFORE."
        echo "check_main_merge_commit warning: python3 is unavailable for checkpoint lookup; falling back." >&2
        return 2
    fi

    CHECKPOINT_WORKFLOW_ID="$workflow_id" \
    python3 - <<'PY'
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ZERO_SHA = "0000000000000000000000000000000000000000"
SHA_RE = re.compile(r"^[0-9a-fA-F]{40}$")


def escape_annotation(value: str) -> str:
    return value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def parse_positive_int(env_name: str, default: int) -> int:
    raw = os.environ.get(env_name, "").strip()
    if not raw:
        return default
    try:
        parsed = int(raw)
    except ValueError:
        return default
    return max(1, parsed)


def parse_non_negative_float(env_name: str, default: float) -> float:
    raw = os.environ.get(env_name, "").strip()
    if not raw:
        return default
    try:
        parsed = float(raw)
    except ValueError:
        return default
    return max(0.0, parsed)


workflow_id = os.environ["CHECKPOINT_WORKFLOW_ID"].strip()
repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
token = os.environ.get("GITHUB_TOKEN", "").strip()
api_url = os.environ.get("GITHUB_API_URL", "https://api.github.com").strip() or "https://api.github.com"
target_branch = os.environ.get("CHECK_MAIN_MERGE_TARGET_BRANCH", "main").strip() or "main"
current_run_id = os.environ.get("GITHUB_RUN_ID", "").strip()
max_attempts = parse_positive_int("CHECK_MAIN_MERGE_MAX_ATTEMPTS", 4)
retry_delay = parse_non_negative_float("CHECK_MAIN_MERGE_RETRY_DELAY_SECS", 2.0)
timeout_secs = parse_non_negative_float("CHECK_MAIN_MERGE_TIMEOUT_SECS", 15.0)
if timeout_secs <= 0.0:
    timeout_secs = 15.0

if not repo or repo.count("/") != 1:
    sys.exit(2)

owner, repo_name = repo.split("/", 1)
if not owner or not repo_name:
    sys.exit(2)

query = urllib.parse.urlencode(
    {
        "branch": target_branch,
        "event": "push",
        "status": "success",
        "per_page": "20",
    }
)
endpoint = (
    f"{api_url.rstrip('/')}/repos/"
    f"{urllib.parse.quote(owner, safe='')}/"
    f"{urllib.parse.quote(repo_name, safe='')}/actions/workflows/"
    f"{urllib.parse.quote(workflow_id, safe='')}/runs?{query}"
)

headers = {
    "Accept": "application/vnd.github+json",
    "X-GitHub-Api-Version": "2022-11-28",
    "User-Agent": "Linkpoint-Android-check-main-merge-commit",
}
if token:
    headers["Authorization"] = f"Bearer {token}"

retryable_statuses = {408, 429, 500, 502, 503, 504}
last_error: str | None = None

for attempt in range(1, max_attempts + 1):
    req = urllib.request.Request(endpoint, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout_secs) as resp:
            raw_body = resp.read().decode("utf-8", errors="replace")
        payload = json.loads(raw_body)
        if not isinstance(payload, dict) or not isinstance(payload.get("workflow_runs"), list):
            raise ValueError("Expected JSON object with workflow_runs list from GitHub Actions API")

        for run in payload["workflow_runs"]:
            if not isinstance(run, dict):
                continue
            run_id = str(run.get("id", "")).strip()
            if current_run_id and run_id == current_run_id:
                continue
            conclusion = str(run.get("conclusion", "")).strip()
            if conclusion and conclusion != "success":
                continue
            head_branch = str(run.get("head_branch", "")).strip()
            if head_branch and head_branch != target_branch:
                continue
            event = str(run.get("event", "")).strip()
            if event and event != "push":
                continue
            head_sha = str(run.get("head_sha", "")).strip()
            if SHA_RE.match(head_sha) and head_sha != ZERO_SHA:
                print(head_sha)
                sys.exit(0)

        # Successful response with no prior successful push run.
        sys.exit(3)
    except urllib.error.HTTPError as exc:
        body_snippet = ""
        try:
            body_snippet = exc.read().decode("utf-8", errors="replace").strip().replace("\n", " ")[:200]
        except Exception:
            body_snippet = ""
        last_error = f"HTTP {exc.code}" + (f" ({body_snippet})" if body_snippet else "")
        is_rate_limited_403 = exc.code == 403 and (
            exc.headers.get("X-RateLimit-Remaining") == "0"
            or bool(exc.headers.get("Retry-After"))
        )
        should_retry = exc.code in retryable_statuses or is_rate_limited_403
        if should_retry and attempt < max_attempts:
            if retry_delay > 0:
                time.sleep(retry_delay * attempt)
            continue
        break
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError, ValueError) as exc:
        last_error = f"{type(exc).__name__}: {exc}"
        if attempt < max_attempts:
            if retry_delay > 0:
                time.sleep(retry_delay * attempt)
            continue
        break

msg = (
    f"Failed to query last successful '{workflow_id}' run on '{target_branch}' "
    f"({last_error or 'unknown error'}); falling back to GITHUB_EVENT_BEFORE or bounded lookback."
)
print(f"check_main_merge_commit warning: {msg}", file=sys.stderr)
sys.exit(2)
PY
}

ensure_base_commit_present() {
    local base_sha="$1"
    local target_sha="$2"
    local target_branch="${CHECK_MAIN_MERGE_TARGET_BRANCH:-main}"
    local git_remote="${CHECK_MAIN_MERGE_GIT_REMOTE:-origin}"
    local deepen_step="${CHECK_MAIN_MERGE_DEEPEN_STEP:-50}"
    local deepen_max_steps="${CHECK_MAIN_MERGE_DEEPEN_MAX_STEPS:-10}"

    if ! [[ "$deepen_step" =~ ^[1-9][0-9]*$ ]]; then
        deepen_step=50
    fi
    if ! [[ "$deepen_max_steps" =~ ^[0-9]+$ ]]; then
        deepen_max_steps=10
    fi

    if git cat-file -e "${base_sha}^{commit}" 2>/dev/null && git merge-base --is-ancestor "$base_sha" "$target_sha" 2>/dev/null; then
        return 0
    fi

    local is_shallow
    is_shallow="$(git rev-parse --is-shallow-repository 2>/dev/null || echo false)"
    if [ "$is_shallow" = "true" ] && [ "$deepen_max_steps" -gt 0 ] && git remote get-url "$git_remote" >/dev/null 2>&1; then
        local step=0
        local fetched_total=0
        while [ "$step" -lt "$deepen_max_steps" ]; do
            is_shallow="$(git rev-parse --is-shallow-repository 2>/dev/null || echo false)"
            if [ "$is_shallow" != "true" ]; then
                break
            fi

            step=$((step + 1))
            local prev_count
            prev_count="$(git rev-list --count --first-parent "$target_sha" 2>/dev/null || echo 0)"

            if ! git fetch --no-tags --deepen="$deepen_step" "$git_remote" "refs/heads/${target_branch}" >/dev/null 2>&1; then
                if ! git fetch --no-tags --deepen="$deepen_step" "$git_remote" >/dev/null 2>&1; then
                    break
                fi
            fi

            fetched_total=$((fetched_total + deepen_step))
            if git cat-file -e "${base_sha}^{commit}" 2>/dev/null && git merge-base --is-ancestor "$base_sha" "$target_sha" 2>/dev/null; then
                echo "[check_main_merge_commit] Deepened shallow history by up to ${fetched_total} commit(s) to reach base commit ${base_sha}."
                return 0
            fi

            local new_count
            new_count="$(git rev-list --count --first-parent "$target_sha" 2>/dev/null || echo 0)"
            if [ "$new_count" -le "$prev_count" ]; then
                break
            fi
        done
    fi

    if ! git cat-file -e "${base_sha}^{commit}" 2>/dev/null; then
        echo "::error title=Missing base commit for main push verification::Base commit '${base_sha}' is missing from local git history even after bounded shallow deepening."
        echo "check_main_merge_commit error: base commit '${base_sha}' is missing from local git history; cannot verify pushed commit range '${base_sha}..${COMMIT_REF}'." >&2
        exit 1
    fi

    if ! git merge-base --is-ancestor "$base_sha" "$target_sha" 2>/dev/null; then
        echo "::error title=Base commit is not an ancestor of target commit::Base commit '${base_sha}' is not an ancestor of '${target_sha}' (possible history rewrite or out-of-order run)."
        echo "check_main_merge_commit error: base commit '${base_sha}' is not an ancestor of '${target_sha}'; refusing to skip commit range verification." >&2
        exit 1
    fi
}

CHECKPOINT_API_FAILED=false
if [ -n "$CHECKPOINT_WORKFLOW" ]; then
    if [ "${GITHUB_EVENT_NAME:-}" = "workflow_dispatch" ]; then
        echo "[check_main_merge_commit] workflow_dispatch event detected; skipping checkpoint lookup and falling back to GITHUB_EVENT_BEFORE."
    else
        checkpoint_rc=0
        checkpoint_sha="$(resolve_checkpoint_sha "$CHECKPOINT_WORKFLOW")" || checkpoint_rc=$?
        if [ "$checkpoint_rc" -eq 0 ] && [ -n "$checkpoint_sha" ]; then
            echo "[check_main_merge_commit] Resolved last successful '${CHECKPOINT_WORKFLOW}' checkpoint SHA: ${checkpoint_sha}."
            BEFORE_SHA="$checkpoint_sha"
        elif [ "$checkpoint_rc" -eq 3 ]; then
            echo "[check_main_merge_commit] No prior successful push run found for '${CHECKPOINT_WORKFLOW}'; falling back to GITHUB_EVENT_BEFORE."
        else
            CHECKPOINT_API_FAILED=true
            echo "::warning title=Guardrail checkpoint lookup failed::Could not resolve last successful '${CHECKPOINT_WORKFLOW}' run; falling back to GITHUB_EVENT_BEFORE or bounded lookback."
        fi
    fi
fi

COMMITS=()
if [ -z "$BEFORE_SHA" ] || [ "$BEFORE_SHA" = "$ZERO_SHA" ]; then
    if [ "$CHECKPOINT_API_FAILED" = true ]; then
        FALLBACK_LOOKBACK="${CHECK_MAIN_MERGE_FALLBACK_LOOKBACK:-10}"
        if ! [[ "$FALLBACK_LOOKBACK" =~ ^[1-9][0-9]*$ ]]; then
            FALLBACK_LOOKBACK=10
        fi
        echo "[check_main_merge_commit] Auditing bounded first-parent fallback window of up to ${FALLBACK_LOOKBACK} commit(s) from ${TARGET_SHA}."
        RANGE_OUTPUT="$(git rev-list --first-parent -n "$FALLBACK_LOOKBACK" "$TARGET_SHA")"
        while IFS= read -r line; do
            [ -n "$line" ] && COMMITS+=("$line")
        done <<< "$RANGE_OUTPUT"
    else
        COMMITS=("$TARGET_SHA")
    fi
else
    ensure_base_commit_present "$BEFORE_SHA" "$TARGET_SHA"

    RANGE_OUTPUT="$(git rev-list --first-parent "${BEFORE_SHA}..${TARGET_SHA}")"
    if [ -n "$RANGE_OUTPUT" ]; then
        while IFS= read -r line; do
            [ -n "$line" ] && COMMITS+=("$line")
        done <<< "$RANGE_OUTPUT"
    else
        COMMITS=("$TARGET_SHA")
    fi
fi

for commit_sha in "${COMMITS[@]}"; do
    check_commit "$commit_sha"
done
