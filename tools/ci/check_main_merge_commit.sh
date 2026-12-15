#!/usr/bin/env bash
# Verifies that the target commit on refs/heads/main is either:
# - a merge commit (>= 2 parents), or
# - a single-parent commit linked to a merged pull request targeting `main`
#   (verified via GET /repos/<owner>/<repo>/commits/<sha>/pulls when both
#   TARGET_REPO and GH_TOKEN are provided).
#
# When TARGET_REPO or GH_TOKEN is not set (offline/local runs), single-parent
# commits are flagged as direct pushes.
#
# Usage:
#   ./tools/ci/check_main_merge_commit.sh [commit_ref]

set -euo pipefail

COMMIT_REF="${1:-HEAD}"
PARENTS_LINE="$(git rev-list --parents -n 1 "$COMMIT_REF")"

# Format: "<commit_sha> [<parent1_sha> [<parent2_sha> ...]]"
read -r -a FIELDS <<< "$PARENTS_LINE"
COMMIT_SHA="${FIELDS[0]}"
PARENT_COUNT=$((${#FIELDS[@]} - 1))

if [ "$PARENT_COUNT" -ge 2 ]; then
    echo "[check_main_merge_commit] OK: ${COMMIT_SHA} is a merge commit with ${PARENT_COUNT} parents."
    exit 0
fi

SUBJECT="$(git log -1 --pretty=format:%s "$COMMIT_SHA")"

if [ -n "${TARGET_REPO:-}" ] && [ -n "${GH_TOKEN:-}" ]; then
    if ! command -v gh >/dev/null 2>&1; then
        echo "::error title=Direct push check failed::GitHub CLI 'gh' is required to verify single-parent commit ${COMMIT_SHA} against ${TARGET_REPO}."
        echo "check_main_merge_commit error: GitHub CLI 'gh' is required when TARGET_REPO and GH_TOKEN are set." >&2
        exit 1
    fi

    if ! PULLS_JSON="$(gh api \
        -H "Accept: application/vnd.github+json" \
        -H "X-GitHub-Api-Version: 2022-11-28" \
        "/repos/${TARGET_REPO}/commits/${COMMIT_SHA}/pulls")"; then
        echo "::error title=Direct push check failed::Failed to query pull requests for commit ${COMMIT_SHA} in ${TARGET_REPO}."
        echo "check_main_merge_commit error: GitHub API query failed for ${TARGET_REPO}@${COMMIT_SHA}." >&2
        exit 1
    fi

    MATCHED_PR="$(printf '%s' "$PULLS_JSON" | ruby -rjson -e '
        commit_sha = ARGV[0]
        begin
            pulls = JSON.parse(STDIN.read)
        rescue JSON::ParserError
            exit 2
        end
        exit 2 unless pulls.is_a?(Array)
        match = pulls.find do |pr|
            next false unless pr.is_a?(Hash)
            merged_at = pr["merged_at"]
            base_ref = pr.dig("base", "ref")
            merge_sha = pr["merge_commit_sha"]
            merged_at.is_a?(String) && !merged_at.empty? &&
                base_ref == "main" &&
                (merge_sha.nil? || merge_sha.empty? || merge_sha == commit_sha)
        end
        puts match["number"] if match && match["number"]
    ' "$COMMIT_SHA")" || {
        echo "::error title=Direct push check failed::Invalid JSON response from GitHub API for commit ${COMMIT_SHA} in ${TARGET_REPO}."
        echo "check_main_merge_commit error: invalid JSON response from GitHub API for ${TARGET_REPO}@${COMMIT_SHA}." >&2
        exit 1
    }

    if [ -n "$MATCHED_PR" ]; then
        echo "[check_main_merge_commit] OK: ${COMMIT_SHA} is a single-parent commit linked to merged PR #${MATCHED_PR} targeting main."
        exit 0
    fi

    echo "::error title=Direct push detected on main::Commit ${COMMIT_SHA} on refs/heads/main has ${PARENT_COUNT} parent(s) and is not linked to a merged pull request targeting main: ${SUBJECT}"
    echo "check_main_merge_commit error: single-parent direct push detected on main (${COMMIT_SHA}: ${SUBJECT})." >&2
    exit 1
fi

echo "::error title=Direct push detected on main::Commit ${COMMIT_SHA} on refs/heads/main has ${PARENT_COUNT} parent(s) (expected >= 2 for a merge commit, or set TARGET_REPO and GH_TOKEN to verify a squash-merged PR): ${SUBJECT}"
echo "check_main_merge_commit error: single-parent direct push detected on main (${COMMIT_SHA}: ${SUBJECT})." >&2
exit 1
