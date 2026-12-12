#!/usr/bin/env bash
# Shared repository guardrail check for Linkpoint-Android.
# Verifies file existence, on-disk execute permissions, and Git index mode 100755
# for all required executable scripts/hooks, then runs the GitHub Actions SHA-pinning check.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
cd "$REPO_ROOT"

REQUIRED_EXECUTABLES=(
    "gradlew"
    ".githooks/pre-commit"
    ".githooks/pre-push"
    "tools/compile_materials.sh"
    "tools/ci/setup_filament_matc.sh"
    "tools/ci/check_pinned_actions.sh"
    "tools/ci/check_repo_guardrails.sh"
)

in_git_repo=false
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    in_git_repo=true
fi

violations=0

check_exec_file() {
    local path="$1"

    if [ ! -f "$path" ]; then
        echo "check_repo_guardrails error: required file '$path' is missing." >&2
        violations=$((violations + 1))
        return
    fi

    if [ ! -x "$path" ]; then
        echo "check_repo_guardrails error: '$path' is not executable on disk." >&2
        echo "Fix with: chmod +x $path && git update-index --chmod=+x $path" >&2
        violations=$((violations + 1))
    fi

    if [ "$in_git_repo" = true ]; then
        local stage_lines
        stage_lines="$(git ls-files --stage -- "$path" || true)"
        if [ -z "$stage_lines" ]; then
            echo "check_repo_guardrails error: '$path' is not tracked in the git index (expected mode 100755)." >&2
            echo "Fix with: chmod +x $path && git add --chmod=+x $path" >&2
            violations=$((violations + 1))
        else
            while IFS= read -r stage_line; do
                [ -z "$stage_line" ] && continue
                local mode="${stage_line%% *}"
                if [ "$mode" != "100755" ]; then
                    echo "check_repo_guardrails error: '$path' has git index mode $mode (expected 100755)." >&2
                    echo "Fix with: chmod +x $path && git update-index --chmod=+x $path" >&2
                    violations=$((violations + 1))
                fi
            done <<< "$stage_lines"
        fi
    fi
}

for req_file in "${REQUIRED_EXECUTABLES[@]}"; do
    check_exec_file "$req_file"
done

if [ "$violations" -gt 0 ]; then
    exit 1
fi

echo "[check_repo_guardrails] OK: all ${#REQUIRED_EXECUTABLES[@]} required files exist, are executable on disk, and have git index mode 100755."

./tools/ci/check_pinned_actions.sh
