#!/usr/bin/env bash
# Idempotently prunes already-merged remote branches under a given prefix
# (default: origin/stitch/*) while strictly protecting main and stitch/pr-assets.
#
# Usage:
#   ./tools/ci/prune_merged_branches.sh [--remote origin] [--base main] [--prefix stitch/] [--fetch] [--dry-run]
#
# Examples:
#   ./tools/ci/prune_merged_branches.sh --dry-run
#   ./tools/ci/prune_merged_branches.sh --fetch --dry-run
#   ./tools/ci/prune_merged_branches.sh

set -euo pipefail

REMOTE="origin"
BASE_BRANCH="main"
PREFIX="stitch/"
DRY_RUN=false
DO_FETCH=false

while [ "$#" -gt 0 ]; do
    case "$1" in
        --remote)
            if [ "$#" -lt 2 ]; then
                echo "prune_merged_branches error: --remote requires a remote name." >&2
                exit 2
            fi
            REMOTE="$2"
            shift 2
            ;;
        --base)
            if [ "$#" -lt 2 ]; then
                echo "prune_merged_branches error: --base requires a branch name." >&2
                exit 2
            fi
            BASE_BRANCH="$2"
            shift 2
            ;;
        --prefix)
            if [ "$#" -lt 2 ]; then
                echo "prune_merged_branches error: --prefix requires a branch prefix." >&2
                exit 2
            fi
            PREFIX="$2"
            shift 2
            ;;
        --fetch)
            DO_FETCH=true
            shift
            ;;
        --dry-run)
            DRY_RUN=true
            shift
            ;;
        -h|--help)
            sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "prune_merged_branches error: unknown option '$1'." >&2
            exit 2
            ;;
    esac
done

if [ "$DO_FETCH" = true ]; then
    git fetch --prune "$REMOTE"
fi

BASE_REF="${REMOTE}/${BASE_BRANCH}"
if ! git rev-parse --verify "$BASE_REF" >/dev/null 2>&1; then
    echo "prune_merged_branches error: base ref '${BASE_REF}' not found." >&2
    exit 1
fi

is_protected_branch() {
    local branch="$1"
    case "$branch" in
        ""|"main"|"HEAD"|"$BASE_BRANCH"|"stitch/pr-assets")
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

TARGET_BRANCHES=()
while IFS= read -r raw_line; do
    # Skip symbolic refs such as "origin/HEAD -> origin/main"
    if [[ "$raw_line" == *"->"* ]]; then
        continue
    fi
    ref="$(printf '%s' "$raw_line" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
    [ -z "$ref" ] && continue

    if [[ "$ref" != "${REMOTE}/"* ]]; then
        continue
    fi
    branch="${ref#"${REMOTE}/"}"

    if is_protected_branch "$branch"; then
        continue
    fi

    if [ -n "$PREFIX" ] && [[ "$branch" != "${PREFIX}"* ]]; then
        continue
    fi

    TARGET_BRANCHES+=("$branch")
done < <(git branch -r --merged "$BASE_REF")

if [ "${#TARGET_BRANCHES[@]}" -eq 0 ]; then
    echo "[prune_merged_branches] No merged remote branches matching '${REMOTE}/${PREFIX}*' found."
    exit 0
fi

if [ "$DRY_RUN" = true ]; then
    echo "[prune_merged_branches] Dry-run: ${#TARGET_BRANCHES[@]} merged branch(es) eligible for deletion on '${REMOTE}':"
    for branch in "${TARGET_BRANCHES[@]}"; do
        echo "  ${REMOTE}/${branch}"
    done
    exit 0
fi

deleted=0
for branch in "${TARGET_BRANCHES[@]}"; do
    echo "[prune_merged_branches] Deleting ${REMOTE}/${branch}..."
    if git push "$REMOTE" --delete "$branch"; then
        deleted=$((deleted + 1))
    else
        echo "prune_merged_branches warning: failed to delete ${REMOTE}/${branch} (may already be deleted)." >&2
    fi
done

echo "[prune_merged_branches] Deleted ${deleted}/${#TARGET_BRANCHES[@]} merged branch(es) on '${REMOTE}'."
