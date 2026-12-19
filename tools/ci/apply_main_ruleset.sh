#!/usr/bin/env bash
# Applies or verifies the declarative GitHub Repository Rulesets defined in
# .github/rulesets/main-protection.json, .github/rulesets/shared-branches-protection.json,
# and .github/rulesets/sync-branches-protection.json,
# and enables native automatic head-branch deletion (delete_branch_on_merge=true).
#
# Usage:
#   ./tools/ci/apply_main_ruleset.sh [--repo owner/repo] [--phase phase1|phase2] [--dry-run | --verify | --verify-effective]
#
# Rollout phases:
#   --phase phase1  Enforce deletion, non_fast_forward, and pull_request on main
#                   (omitting required_status_checks and merge_queue while CI stabilizes),
#                   plus shared-branches, sync-branches, and delete_branch_on_merge=true.
#   --phase phase2  Full declarative rulesets from .github/rulesets/ (default).
#
# Requires an authenticated GitHub CLI (`gh auth login`) with repository
# administration permissions for apply and `--verify`.
# `--verify-effective` is read-only and only requires `GITHUB_TOKEN` (or
# `gh auth login`) to query `GET /repos/<owner>/<repo>/rules/branches/{main,import-build,tests-only}`
# against `.github/rulesets/main-protection.json` and `.github/rulesets/sync-branches-protection.json`.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
MAIN_RULESET_FILE="$REPO_ROOT/.github/rulesets/main-protection.json"
SHARED_RULESET_FILE="$REPO_ROOT/.github/rulesets/shared-branches-protection.json"
SYNC_RULESET_FILE="$REPO_ROOT/.github/rulesets/sync-branches-protection.json"
RULESET_FILES=(
    "$MAIN_RULESET_FILE"
    "$SHARED_RULESET_FILE"
    "$SYNC_RULESET_FILE"
)

REPO="Kaleaon/Linkpoint-Android"
MODE="apply"
PHASE="phase2"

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
        --phase)
            if [ "$#" -lt 2 ]; then
                echo "apply_main_ruleset error: --phase requires an argument ('phase1' or 'phase2')." >&2
                exit 2
            fi
            PHASE="$2"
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
        --verify-effective)
            MODE="verify-effective"
            shift
            ;;
        -h|--help)
            sed -n '2,20p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "apply_main_ruleset error: unknown option '$1'." >&2
            exit 2
            ;;
    esac
done

case "$PHASE" in
    phase1|phase2)
        ;;
    *)
        echo "apply_main_ruleset error: invalid --phase '${PHASE}' (expected 'phase1' or 'phase2')." >&2
        exit 2
        ;;
esac

for ruleset_file in "${RULESET_FILES[@]}"; do
    if [ ! -f "$ruleset_file" ]; then
        echo "apply_main_ruleset error: ruleset file not found: $ruleset_file" >&2
        exit 1
    fi
done

EFFECTIVE_MAIN_RULESET_FILE="$MAIN_RULESET_FILE"
PHASE1_TEMP_FILE=""
cleanup_temp_files() {
    if [ -n "$PHASE1_TEMP_FILE" ] && [ -f "$PHASE1_TEMP_FILE" ]; then
        rm -f "$PHASE1_TEMP_FILE"
    fi
}
trap cleanup_temp_files EXIT

if [ "$PHASE" = "phase1" ]; then
    PHASE1_TEMP_FILE="$(mktemp)"
    ruby -rjson -e '
        data = JSON.parse(File.read(ARGV[0]))
        phase2_only = %w[required_status_checks merge_queue]
        data["rules"] = (data["rules"] || []).reject { |r| r.is_a?(Hash) && phase2_only.include?(r["type"]) }
        File.write(ARGV[1], JSON.pretty_generate(data) + "\n")
    ' "$MAIN_RULESET_FILE" "$PHASE1_TEMP_FILE"
    EFFECTIVE_MAIN_RULESET_FILE="$PHASE1_TEMP_FILE"
    RULESET_FILES=(
        "$EFFECTIVE_MAIN_RULESET_FILE"
        "$SHARED_RULESET_FILE"
        "$SYNC_RULESET_FILE"
    )
fi

ruleset_name_for_file() {
    ruby -rjson -e 'puts JSON.parse(File.read(ARGV[0])).fetch("name")' "$1"
}

if [ "$MODE" = "dry-run" ]; then
    "$SCRIPT_DIR/check_repo_guardrails.sh" --ruleset-only
    for ruleset_file in "${RULESET_FILES[@]}"; do
        ruleset_name="$(ruleset_name_for_file "$ruleset_file")"
        if [ "$PHASE" = "phase1" ]; then
            echo "[apply_main_ruleset] Dry-run OK (phase=phase1) for ${REPO} (ruleset '${ruleset_name}'):"
        else
            echo "[apply_main_ruleset] Dry-run OK for ${REPO} (ruleset '${ruleset_name}'):"
        fi
        cat "$ruleset_file"
    done
    if [ "$PHASE" = "phase1" ]; then
        echo "[apply_main_ruleset] Dry-run OK (phase=phase1) for ${REPO} (repository setting: delete_branch_on_merge=true)"
    else
        echo "[apply_main_ruleset] Dry-run OK for ${REPO} (repository setting: delete_branch_on_merge=true)"
    fi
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
    local target_name="$1"
    gh api "${API_HEADERS[@]}" "/repos/${REPO}/rulesets" | ruby -rjson -e '
        target = ARGV[0]
        list = JSON.parse(STDIN.read)
        match = list.find { |r| r["name"] == target && r["target"] == "branch" }
        puts match["id"] if match
    ' "$target_name"
}

verify_live_ruleset() {
    local ruleset_file="$1"
    local ruleset_name
    ruleset_name="$(ruleset_name_for_file "$ruleset_file")"

    local ruleset_id
    ruleset_id="$(find_existing_ruleset_id "$ruleset_name")"
    if [ -z "$ruleset_id" ]; then
        echo "apply_main_ruleset error: ruleset '${ruleset_name}' not found on ${REPO}." >&2
        return 1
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

        exp_includes = (expected.dig("conditions", "ref_name", "include") || []).sort
        live_includes = (live.dig("conditions", "ref_name", "include") || []).sort
        unless live_includes == exp_includes
            errors << "ref_name.include mismatch: live=#{live_includes.inspect}, expected=#{exp_includes.inspect}"
        end

        exp_rules = expected["rules"] || []
        exp_types = exp_rules.map { |r| r["type"] }
        live_rules = live["rules"] || []
        live_types = live_rules.map { |r| r["type"] }
        exp_types.each do |req_type|
            errors << "missing rule type #{req_type}" unless live_types.include?(req_type)
        end

        %w[deletion pull_request non_fast_forward required_status_checks merge_queue].each do |forbidden_type|
            if !exp_types.include?(forbidden_type) && live_types.include?(forbidden_type)
                errors << "unexpected rule type #{forbidden_type} (must be excluded)"
            end
        end

        exp_pr = exp_rules.find { |r| r["type"] == "pull_request" }
        if exp_pr
            pr = live_rules.find { |r| r["type"] == "pull_request" }
            if pr
                params = pr["parameters"] || {}
                exp_params = exp_pr["parameters"] || {}
                %w[
                    required_review_thread_resolution
                    dismiss_stale_reviews_on_push
                    required_approving_review_count
                    require_code_owner_review
                    require_last_push_approval
                ].each do |key|
                    next unless exp_params.key?(key)
                    unless params[key] == exp_params[key]
                        errors << "pull_request.#{key}=#{params[key].inspect} (expected #{exp_params[key].inspect})"
                    end
                end
                %w[dismiss_stale_reviews_on_push require_code_owner_review required_review_thread_resolution].each do |req_true|
                    unless params[req_true] == true
                        errors << "pull_request.#{req_true} must be true, got #{params[req_true].inspect}"
                    end
                end
            end
        end

        exp_rsc = exp_rules.find { |r| r["type"] == "required_status_checks" }
        if exp_rsc
            rsc = live_rules.find { |r| r["type"] == "required_status_checks" }
            if rsc
                params = rsc["parameters"] || {}
                unless params["strict_required_status_checks_policy"] == true
                    errors << "strict_required_status_checks_policy must be true"
                end
                live_contexts = (params["required_status_checks"] || []).map { |c| c["context"] }.sort
                exp_contexts = exp_rsc.dig("parameters", "required_status_checks").map { |c| c["context"] }.sort
                unless live_contexts == exp_contexts
                    errors << "required_status_checks mismatch: live=#{live_contexts.inspect}, expected=#{exp_contexts.inspect}"
                end
            end
        end

        exp_mq = exp_rules.find { |r| r["type"] == "merge_queue" }
        if exp_mq
            mq = live_rules.find { |r| r["type"] == "merge_queue" }
            if mq
                mq_params = mq["parameters"] || {}
                exp_mq_params = exp_mq["parameters"] || {}
                %w[
                    grouping_strategy
                    merge_method
                    check_response_timeout_minutes
                    max_entries_to_build
                    max_entries_to_merge
                    min_entries_to_merge
                    min_entries_to_merge_wait_minutes
                ].each do |key|
                    next unless exp_mq_params.key?(key)
                    unless mq_params[key] == exp_mq_params[key]
                        errors << "merge_queue.#{key} mismatch: live=#{mq_params[key].inspect}, expected=#{exp_mq_params[key].inspect}"
                    end
                end
            end
        end

        unless errors.empty?
            errors.each { |e| STDERR.puts "apply_main_ruleset verify error (#{expected["name"]}): #{e}" }
            exit 1
        end
        puts "[apply_main_ruleset] Verified active ruleset ##{live["id"]} (#{live["name"]}) on #{ARGV[1]}."
    ' "$ruleset_file" "$REPO"
}

check_active_branch_rulesets_present() {
    local active_count
    active_count="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/rulesets" | ruby -rjson -e '
        list = JSON.parse(STDIN.read)
        active_branch = list.select { |r| r["target"] == "branch" && r["enforcement"] == "active" }
        puts active_branch.length
    ')"
    if [ "${active_count}" -eq 0 ]; then
        echo "apply_main_ruleset error: refs/heads/main has zero active branch rulesets on ${REPO}. Run ./tools/ci/apply_main_ruleset.sh --repo ${REPO} with repository admin credentials." >&2
        return 1
    fi
}

verify_repo_settings() {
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

apply_ruleset() {
    local ruleset_file="$1"
    local ruleset_name
    ruleset_name="$(ruleset_name_for_file "$ruleset_file")"

    local existing_id
    existing_id="$(find_existing_ruleset_id "$ruleset_name")"
    if [ -n "$existing_id" ]; then
        echo "[apply_main_ruleset] Updating existing ruleset #${existing_id} ('${ruleset_name}') on ${REPO}..."
        gh api --method PUT "${API_HEADERS[@]}" "/repos/${REPO}/rulesets/${existing_id}" --input "$ruleset_file" > /dev/null
    else
        echo "[apply_main_ruleset] Creating ruleset '${ruleset_name}' on ${REPO}..."
        gh api --method POST "${API_HEADERS[@]}" "/repos/${REPO}/rulesets" --input "$ruleset_file" > /dev/null
    fi
}

sync_branches_for_file() {
    ruby -rjson -e '
        data = JSON.parse(File.read(ARGV[0]))
        includes = data.dig("conditions", "ref_name", "include")
        unless includes.is_a?(Array) && !includes.empty?
            STDERR.puts "apply_main_ruleset verify-effective error: #{ARGV[0]} has no conditions.ref_name.include entries"
            exit 1
        end
        includes.each do |ref|
            unless ref.is_a?(String) && ref.start_with?("refs/heads/") && ref.length > "refs/heads/".length
                STDERR.puts "apply_main_ruleset verify-effective error: unsupported branch ref #{ref.inspect} in #{ARGV[0]}"
                exit 1
            end
            puts ref.delete_prefix("refs/heads/")
        end
    ' "$1"
}

verify_effective_branch_rules() {
    local ruleset_file="$1"
    local branch="$2"
    local ruleset_rel="${3:-${ruleset_file#"$REPO_ROOT"/}}"
    local live_json
    if ! live_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/rules/branches/${branch}")"; then
        echo "apply_main_ruleset verify-effective error (${branch}): failed to query GET /repos/${REPO}/rules/branches/${branch}." >&2
        return 1
    fi
    printf '%s' "$live_json" | ruby -rjson -e '
        expected = JSON.parse(File.read(ARGV[0]))
        repo = ARGV[1]
        branch = ARGV[2]
        ruleset_rel = ARGV[3]
        errors = []
        begin
            live_rules = JSON.parse(STDIN.read)
        rescue JSON::ParserError => e
            errors << "invalid JSON API response: #{e.message}"
            live_rules = []
        end

        unless live_rules.is_a?(Array)
            errors << "unexpected API response type #{live_rules.class} (expected JSON array of active rules)"
            live_rules = []
        end

        exp_rules = expected["rules"].is_a?(Array) ? expected["rules"] : []
        exp_types = exp_rules.select { |r| r.is_a?(Hash) }.map { |r| r["type"] }.compact.uniq
        live_types = live_rules.select { |r| r.is_a?(Hash) }.map { |r| r["type"] }
        exp_types.each do |req_type|
            errors << "missing effective rule type #{req_type}" unless live_types.include?(req_type)
        end

        %w[deletion pull_request non_fast_forward].each do |forbidden_type|
            if !exp_types.include?(forbidden_type) && live_types.include?(forbidden_type)
                errors << "unexpected effective rule type #{forbidden_type} (must be excluded)"
            end
        end

        exp_pr = exp_rules.find { |r| r.is_a?(Hash) && r["type"] == "pull_request" }
        pr_rules = live_rules.select { |r| r.is_a?(Hash) && r["type"] == "pull_request" }
        if exp_pr && !pr_rules.empty?
            exp_pr_params = exp_pr["parameters"].is_a?(Hash) ? exp_pr["parameters"] : {}
            pr_keys = %w[
                required_approving_review_count
                dismiss_stale_reviews_on_push
                require_code_owner_review
                require_last_push_approval
                required_review_thread_resolution
            ].select { |key| exp_pr_params.key?(key) }

            pr_match = pr_rules.any? do |r|
                params = r["parameters"]
                params.is_a?(Hash) && pr_keys.all? { |key| params[key] == exp_pr_params[key] }
            end
            unless pr_match
                key_errors = []
                pr_keys.each do |key|
                    key_ok = pr_rules.any? do |r|
                        r["parameters"].is_a?(Hash) && r["parameters"][key] == exp_pr_params[key]
                    end
                    next if key_ok
                    actual_vals = pr_rules.map { |r| r["parameters"].is_a?(Hash) ? r["parameters"][key] : nil }.uniq
                    live_repr = actual_vals.length == 1 ? actual_vals[0].inspect : actual_vals.inspect
                    if exp_pr_params[key] == true
                        key_errors << "pull_request.#{key} must be true (live=#{live_repr})"
                    else
                        key_errors << "pull_request.#{key} mismatch: live=#{live_repr}, expected=#{exp_pr_params[key].inspect}"
                    end
                end
                if key_errors.empty?
                    errors << "no effective pull_request rule matches all expected parameters"
                else
                    errors.concat(key_errors)
                end
            end
        end

        exp_rsc = exp_rules.find { |r| r.is_a?(Hash) && r["type"] == "required_status_checks" }
        rsc_rules = live_rules.select { |r| r.is_a?(Hash) && r["type"] == "required_status_checks" }
        if exp_rsc && !rsc_rules.empty?
            strict_ok = rsc_rules.any? do |r|
                r["parameters"].is_a?(Hash) && r["parameters"]["strict_required_status_checks_policy"] == true
            end
            unless strict_ok
                errors << "strict_required_status_checks_policy must be true"
            end

            live_checks = rsc_rules.flat_map do |r|
                params = r["parameters"].is_a?(Hash) ? r["parameters"] : {}
                checks = params["required_status_checks"]
                checks.is_a?(Array) ? checks : []
            end.select { |c| c.is_a?(Hash) }

            exp_checks = exp_rsc.dig("parameters", "required_status_checks") || []
            exp_checks.each do |exp|
                exp_ctx = exp["context"]
                exp_id = exp["integration_id"]
                matching_ctx = live_checks.select { |c| c["context"] == exp_ctx }
                if matching_ctx.empty?
                    errors << "missing required status check #{exp_ctx.inspect}"
                elsif !exp_id.nil? && matching_ctx.none? { |c| c["integration_id"] == exp_id }
                    actual_ids = matching_ctx.map { |c| c["integration_id"] }.uniq
                    errors << "required status check #{exp_ctx.inspect} has integration_id=#{actual_ids.inspect} (expected #{exp_id.inspect})"
                end
            end
        end

        exp_mq = exp_rules.find { |r| r.is_a?(Hash) && r["type"] == "merge_queue" }
        mq_rules = live_rules.select { |r| r.is_a?(Hash) && r["type"] == "merge_queue" }
        if exp_mq && !mq_rules.empty?
            exp_mq_params = exp_mq["parameters"].is_a?(Hash) ? exp_mq["parameters"] : {}
            mq_keys = %w[
                grouping_strategy
                merge_method
                check_response_timeout_minutes
                max_entries_to_build
                max_entries_to_merge
                min_entries_to_merge
                min_entries_to_merge_wait_minutes
            ].select { |key| exp_mq_params.key?(key) }

            mq_match = mq_rules.any? do |r|
                params = r["parameters"]
                params.is_a?(Hash) && mq_keys.all? { |key| params[key] == exp_mq_params[key] }
            end
            unless mq_match
                key_errors = []
                mq_keys.each do |key|
                    key_ok = mq_rules.any? do |r|
                        r["parameters"].is_a?(Hash) && r["parameters"][key] == exp_mq_params[key]
                    end
                    next if key_ok
                    actual_vals = mq_rules.map { |r| r["parameters"].is_a?(Hash) ? r["parameters"][key] : nil }.uniq
                    live_repr = actual_vals.length == 1 ? actual_vals[0].inspect : actual_vals.inspect
                    key_errors << "merge_queue.#{key} mismatch: live=#{live_repr}, expected=#{exp_mq_params[key].inspect}"
                end
                if key_errors.empty?
                    errors << "no effective merge_queue rule matches all expected parameters"
                else
                    errors.concat(key_errors)
                end
            end
        end

        unless errors.empty?
            errors.each { |e| STDERR.puts "apply_main_ruleset verify-effective error (#{branch}): #{e}" }
            STDERR.puts ""
            STDERR.puts "Remediation: Effective branch rules on #{repo} (#{branch}) have drifted from #{ruleset_rel}."
            STDERR.puts "A repository administrator should dispatch .github/workflows/ruleset-sync.yml (dry_run=false) or re-apply and verify locally with:"
            STDERR.puts "  ./tools/ci/apply_main_ruleset.sh --repo #{repo}"
            STDERR.puts "  ./tools/ci/apply_main_ruleset.sh --repo #{repo} --verify"
            exit 1
        end

        puts "[apply_main_ruleset] Verified effective branch rules on #{repo} (#{branch})."
    ' "$ruleset_file" "$REPO" "$branch" "$ruleset_rel"
}

verify_effective_rules() {
    local verify_failed=0

    if ! verify_effective_branch_rules "$EFFECTIVE_MAIN_RULESET_FILE" "main" ".github/rulesets/main-protection.json"; then
        verify_failed=1
    fi

    local sync_branches_raw
    if ! sync_branches_raw="$(sync_branches_for_file "$SYNC_RULESET_FILE")"; then
        return 1
    fi

    local sync_branches=()
    local branch
    while IFS= read -r branch; do
        [ -z "$branch" ] && continue
        sync_branches+=("$branch")
    done <<< "$sync_branches_raw"

    if [ "${#sync_branches[@]}" -eq 0 ]; then
        echo "apply_main_ruleset error: no sync branches found in ${SYNC_RULESET_FILE}." >&2
        return 1
    fi

    for branch in "${sync_branches[@]}"; do
        if ! verify_effective_branch_rules "$SYNC_RULESET_FILE" "$branch"; then
            verify_failed=1
        fi
    done

    return "$verify_failed"
}

if [ "$MODE" = "verify" ]; then
    verify_failed=0
    if ! check_active_branch_rulesets_present; then
        verify_failed=1
    fi
    for ruleset_file in "${RULESET_FILES[@]}"; do
        if ! verify_live_ruleset "$ruleset_file"; then
            verify_failed=1
        fi
    done
    if ! verify_repo_settings; then
        verify_failed=1
    fi
    exit "$verify_failed"
fi

if [ "$MODE" = "verify-effective" ]; then
    if ! verify_effective_rules; then
        exit 1
    fi
    exit 0
fi

for ruleset_file in "${RULESET_FILES[@]}"; do
    apply_ruleset "$ruleset_file"
done

echo "[apply_main_ruleset] Enabling delete_branch_on_merge=true on ${REPO}..."
gh api --method PATCH "${API_HEADERS[@]}" "/repos/${REPO}" -F delete_branch_on_merge=true > /dev/null

verify_failed=0
for ruleset_file in "${RULESET_FILES[@]}"; do
    if ! verify_live_ruleset "$ruleset_file"; then
        verify_failed=1
    fi
done
if ! verify_repo_settings; then
    verify_failed=1
fi
exit "$verify_failed"
