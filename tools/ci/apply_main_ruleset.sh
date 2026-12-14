#!/usr/bin/env bash
# Applies or verifies the declarative GitHub Repository Ruleset defined in
# .github/rulesets/main-protection.json on refs/heads/main and enables
# native automatic head-branch deletion (delete_branch_on_merge=true).
#
# Usage:
#   ./tools/ci/apply_main_ruleset.sh [--repo owner/repo] [--dry-run | --verify]
#
# Requires an authenticated GitHub CLI (`gh auth login`) with repository
# administration permissions when not using --dry-run.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
RULESET_FILE="$REPO_ROOT/.github/rulesets/main-protection.json"

REPO="Kaleaon/Linkpoint-Android"
MODE="apply"

while [ "$#" -gt 0 ]; do
    case "$1" in
        --repo)
            if [ "$#" -lt 2 ]; then
                echo "apply_main_ruleset error: --repo requires an owner/repo argument." >&2
                exit 2
            fi
            REPO="$2"
            shift 2
            ;;
        --dry-run)
            MODE="dry-run"
            shift
            ;;
        --verify)
            MODE="verify"
            shift
            ;;
        -h|--help)
            sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "apply_main_ruleset error: unknown option '$1'." >&2
            exit 2
            ;;
    esac
done

if [ ! -f "$RULESET_FILE" ]; then
    echo "apply_main_ruleset error: ruleset file not found: $RULESET_FILE" >&2
    exit 1
fi

RULESET_NAME="$(ruby -rjson -e 'puts JSON.parse(File.read(ARGV[0])).fetch("name")' "$RULESET_FILE")"

if [ "$MODE" = "dry-run" ]; then
    "$SCRIPT_DIR/check_repo_guardrails.sh"
    echo "[apply_main_ruleset] Dry-run OK for ${REPO} (ruleset '${RULESET_NAME}', delete_branch_on_merge=true):"
    cat "$RULESET_FILE"
    exit 0
fi

if ! command -v gh >/dev/null 2>&1; then
    echo "apply_main_ruleset error: GitHub CLI 'gh' is required." >&2
    exit 1
fi

API_HEADERS=(
    -H "Accept: application/vnd.github+json"
    -H "X-GitHub-Api-Version: 2022-11-28"
)

find_existing_ruleset_id() {
    gh api "${API_HEADERS[@]}" "/repos/${REPO}/rulesets" | ruby -rjson -e '
        target = ARGV[0]
        list = JSON.parse(STDIN.read)
        match = list.find { |r| r["name"] == target && r["target"] == "branch" }
        puts match["id"] if match
    ' "$RULESET_NAME"
}

verify_live_ruleset() {
    local ruleset_id
    ruleset_id="$(find_existing_ruleset_id)"
    if [ -z "$ruleset_id" ]; then
        echo "apply_main_ruleset error: ruleset '${RULESET_NAME}' not found on ${REPO}." >&2
        exit 1
    fi

    local live_json
    live_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/rulesets/${ruleset_id}")"
    printf '%s' "$live_json" | ruby -rjson -e '
        expected = JSON.parse(File.read(ARGV[0]))
        live = JSON.parse(STDIN.read)
        errors = []
        errors << "enforcement=#{live["enforcement"].inspect} (expected active)" unless live["enforcement"] == "active"
        errors << "target=#{live["target"].inspect} (expected branch)" unless live["target"] == "branch"
        bypass = live["bypass_actors"] || []
        errors << "bypass_actors must be empty, got #{bypass.inspect}" unless bypass.empty?
        includes = live.dig("conditions", "ref_name", "include") || []
        errors << "ref_name.include missing refs/heads/main: #{includes.inspect}" unless includes.include?("refs/heads/main")

        live_rules = live["rules"] || []
        live_types = live_rules.map { |r| r["type"] }
        %w[deletion non_fast_forward pull_request required_status_checks merge_queue].each do |req_type|
            errors << "missing rule type #{req_type}" unless live_types.include?(req_type)
        end

        rsc = live_rules.find { |r| r["type"] == "required_status_checks" }
        if rsc
            params = rsc["parameters"] || {}
            unless params["strict_required_status_checks_policy"] == true
                errors << "strict_required_status_checks_policy must be true"
            end
            live_contexts = (params["required_status_checks"] || []).map { |c| c["context"] }.sort
            exp_rsc = expected["rules"].find { |r| r["type"] == "required_status_checks" }
            exp_contexts = exp_rsc.dig("parameters", "required_status_checks").map { |c| c["context"] }.sort
            unless live_contexts == exp_contexts
                errors << "required_status_checks mismatch: live=#{live_contexts.inspect}, expected=#{exp_contexts.inspect}"
            end
        end

        mq = live_rules.find { |r| r["type"] == "merge_queue" }
        if mq
            mq_params = mq["parameters"] || {}
            exp_mq = expected["rules"].find { |r| r["type"] == "merge_queue" }
            exp_mq_params = (exp_mq && exp_mq["parameters"]) || {}
            %w[
                grouping_strategy
                merge_method
                check_response_timeout_minutes
                max_entries_to_build
                max_entries_to_merge
                min_entries_to_merge
                min_entries_to_merge_wait_minutes
            ].each do |key|
                unless mq_params[key] == exp_mq_params[key]
                    errors << "merge_queue.#{key}=#{mq_params[key].inspect} (expected #{exp_mq_params[key].inspect})"
                end
            end
        end

        unless errors.empty?
            errors.each { |e| STDERR.puts "apply_main_ruleset verify error: #{e}" }
            exit 1
        end
        puts "[apply_main_ruleset] Verified active ruleset ##{live["id"]} (#{live["name"]}) on #{ARGV[1]}."
    ' "$RULESET_FILE" "$REPO"

    local repo_json
    repo_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}")"
    printf '%s' "$repo_json" | ruby -rjson -e '
        repo = JSON.parse(STDIN.read)
        unless repo["delete_branch_on_merge"] == true
            STDERR.puts "apply_main_ruleset verify error: delete_branch_on_merge=#{repo["delete_branch_on_merge"].inspect} (expected true)"
            exit 1
        end
        puts "[apply_main_ruleset] Verified delete_branch_on_merge=true on #{ARGV[0]}."
    ' "$REPO"
}

if [ "$MODE" = "verify" ]; then
    verify_live_ruleset
    exit 0
fi

EXISTING_ID="$(find_existing_ruleset_id)"
if [ -n "$EXISTING_ID" ]; then
    echo "[apply_main_ruleset] Updating existing ruleset #${EXISTING_ID} ('${RULESET_NAME}') on ${REPO}..."
    gh api --method PUT "${API_HEADERS[@]}" "/repos/${REPO}/rulesets/${EXISTING_ID}" --input "$RULESET_FILE" > /dev/null
else
    echo "[apply_main_ruleset] Creating ruleset '${RULESET_NAME}' on ${REPO}..."
    gh api --method POST "${API_HEADERS[@]}" "/repos/${REPO}/rulesets" --input "$RULESET_FILE" > /dev/null
fi

echo "[apply_main_ruleset] Enabling delete_branch_on_merge=true on ${REPO}..."
gh api --method PATCH "${API_HEADERS[@]}" "/repos/${REPO}" -F delete_branch_on_merge=true > /dev/null

verify_live_ruleset
