#!/usr/bin/env bash
# Verifies that the target commit on refs/heads/main is a merge commit (>= 2 parents)
# rather than a single-parent direct push that bypassed pull requests / merge queue.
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

if [ "$PARENT_COUNT" -lt 2 ]; then
    SUBJECT="$(git log -1 --pretty=format:%s "$COMMIT_SHA")"
    echo "::error title=Direct push detected on main::Commit ${COMMIT_SHA} on refs/heads/main has ${PARENT_COUNT} parent(s) (expected >= 2 for a pull request or merge queue merge): ${SUBJECT}"
    echo "check_main_merge_commit error: single-parent direct push detected on main (${COMMIT_SHA}: ${SUBJECT})." >&2
    exit 1
fi

echo "[check_main_merge_commit] OK: ${COMMIT_SHA} is a merge commit with ${PARENT_COUNT} parents."
