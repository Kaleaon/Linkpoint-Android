#!/usr/bin/env bash
# Applies or verifies the declarative GitHub Repository Rulesets defined in
# .github/rulesets/main-protection.json, .github/rulesets/shared-branches-protection.json,
# and .github/rulesets/sync-branches-protection.json,
# enables native automatic head-branch deletion (delete_branch_on_merge=true),
# and enforces a main-only deployment branch policy on configured GitHub
# Environments (default: `production-release`).
#
# Usage:
#   ./tools/ci/apply_main_ruleset.sh [--repo owner/repo] [--phase phase1|phase2] [--sync-branches-only | --environments-only] [--environment <name>]... [--dry-run | --verify | --verify-effective]
#
# Rollout phases and scopes:
#   --phase phase1       Enforce deletion, non_fast_forward, and pull_request on main
#                        (omitting merge_queue while it is deferred), plus
#                        shared-branches, sync-branches, delete_branch_on_merge=true,
#                        and the target environment main-only deployment branch policy.
#   --phase phase2       Full declarative rulesets from .github/rulesets/ (default),
#                        plus delete_branch_on_merge=true and target environment policy.
# CI status checks are informational only: main-protection.json declares no
# required_status_checks rule in either phase, and --verify/--verify-effective
# reject a live required_status_checks rule as unexpected drift.
#   --sync-branches-only Limit dry-run, apply, --verify, and --verify-effective to
#                        .github/rulesets/sync-branches-protection.json only (skipping
#                        main-protection.json, shared-branches-protection.json,
#                        delete_branch_on_merge, and environment calls).
#   --environments-only  Limit dry-run, apply, --verify, and --verify-effective to
#                        GitHub Environment deployment branch policies only (skipping
#                        /rulesets, /rules/branches/, and repository merge settings).
#   --environment <name> Target GitHub Environment name (repeatable; defaults to
#                        `production-release` when omitted).
#
# Requires an authenticated GitHub CLI (`gh auth login`) with repository
# administration and environments permissions for apply and `--verify`.
# `--verify-effective` (and `--environments-only --verify` on public repos or
# with an Environments: Read-only token) is read-only and queries
# `GET /repos/<owner>/<repo>/rules/branches/{main,import-build,tests-only}`
# (when not `--environments-only`) and
# `GET /repos/<owner>/<repo>/environments/<name>{,/deployment-branch-policies}`.
#
# Merge queues are only available in organization-owned repositories (public,
# or private on Enterprise Cloud); a personal-account repository rejects the
# `merge_queue` rule with HTTP 422 "Invalid rule 'merge_queue'". The
# declarative main-protection.json keeps the rule for a future org move, but
# apply/verify/verify-effective strip it from the effective payload when
# `GET /repos/<owner>/<repo>` reports owner.type == "User".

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
PRODUCTION_RELEASE_ENV="production-release"
TARGET_ENVIRONMENTS=()
MODE="apply"
PHASE="phase2"
SYNC_BRANCHES_ONLY=false
ENVIRONMENTS_ONLY=false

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
        --sync-branches-only)
            SYNC_BRANCHES_ONLY=true
            shift
            ;;
        --environments-only)
            ENVIRONMENTS_ONLY=true
            shift
            ;;
        --environment)
            if [ "$#" -lt 2 ] || [ -z "$2" ]; then
                echo "apply_main_ruleset error: --environment requires a non-empty environment name." >&2
                exit 2
            fi
            case "$2" in
                */*|*[[:space:]]*)
                    echo "apply_main_ruleset error: invalid --environment '$2' (must not contain '/' or whitespace)." >&2
                    exit 2
                    ;;
            esac
            TARGET_ENVIRONMENTS+=("$2")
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
            sed -n '2,35p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "apply_main_ruleset error: unknown option '$1'." >&2
            exit 2
            ;;
    esac
done

if [ "$SYNC_BRANCHES_ONLY" = true ] && [ "$ENVIRONMENTS_ONLY" = true ]; then
    echo "apply_main_ruleset error: --environments-only and --sync-branches-only cannot be combined." >&2
    exit 2
fi

if [ "$SYNC_BRANCHES_ONLY" = true ] && [ "${#TARGET_ENVIRONMENTS[@]}" -gt 0 ]; then
    echo "apply_main_ruleset error: --environment cannot be combined with --sync-branches-only." >&2
    exit 2
fi

if [ "${#TARGET_ENVIRONMENTS[@]}" -eq 0 ]; then
    TARGET_ENVIRONMENTS=("$PRODUCTION_RELEASE_ENV")
fi

case "$PHASE" in
    phase1|phase2)
        ;;
    *)
        echo "apply_main_ruleset error: invalid --phase '${PHASE}' (expected 'phase1' or 'phase2')." >&2
        exit 2
        ;;
esac

if [ "$ENVIRONMENTS_ONLY" != true ]; then
    for ruleset_file in "${RULESET_FILES[@]}"; do
        if [ ! -f "$ruleset_file" ]; then
            echo "apply_main_ruleset error: ruleset file not found: $ruleset_file" >&2
            exit 1
        fi
    done
fi

EFFECTIVE_MAIN_RULESET_FILE="$MAIN_RULESET_FILE"
PHASE1_TEMP_FILE=""
PERSONAL_OWNER_TEMP_FILE=""
ENV_PAYLOAD_TEMP_FILE=""
cleanup_temp_files() {
    if [ -n "$PHASE1_TEMP_FILE" ] && [ -f "$PHASE1_TEMP_FILE" ]; then
        rm -f "$PHASE1_TEMP_FILE"
    fi
    if [ -n "$PERSONAL_OWNER_TEMP_FILE" ] && [ -f "$PERSONAL_OWNER_TEMP_FILE" ]; then
        rm -f "$PERSONAL_OWNER_TEMP_FILE"
    fi
    if [ -n "$ENV_PAYLOAD_TEMP_FILE" ] && [ -f "$ENV_PAYLOAD_TEMP_FILE" ]; then
        rm -f "$ENV_PAYLOAD_TEMP_FILE"
    fi
}
trap cleanup_temp_files EXIT

read -r -d '' JSON_HELPER_PY <<'PYEOF' || true
import json
import sys
from pathlib import Path


def ruby_inspect(value):
    if value is None:
        return "nil"
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (int, float)):
        return str(value)
    if isinstance(value, str):
        return json.dumps(value)
    if isinstance(value, list):
        return "[" + ", ".join(ruby_inspect(v) for v in value) + "]"
    if isinstance(value, dict):
        return "{" + ", ".join(f"{ruby_inspect(k)}=>{ruby_inspect(v)}" for k, v in value.items()) + "}"
    return repr(value)


def ruby_class(value):
    if value is None:
        return "NilClass"
    if isinstance(value, bool):
        return "TrueClass" if value else "FalseClass"
    if isinstance(value, int):
        return "Integer"
    if isinstance(value, float):
        return "Float"
    if isinstance(value, str):
        return "String"
    if isinstance(value, list):
        return "Array"
    if isinstance(value, dict):
        return "Hash"
    return type(value).__name__


def strict_eq(a, b):
    if isinstance(a, bool) != isinstance(b, bool):
        return False
    return a == b


def is_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def dig(obj, *keys):
    cur = obj
    for k in keys:
        if not isinstance(cur, dict):
            return None
        cur = cur.get(k)
    return cur


cmd = sys.argv[1]
args = sys.argv[2:]

if cmd == "phase1":
    data = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    phase2_only = {"merge_queue"}
    data["rules"] = [
        r for r in (data.get("rules") or [])
        if not (isinstance(r, dict) and r.get("type") in phase2_only)
    ]
    Path(args[1]).write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

elif cmd == "strip_merge_queue":
    data = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    data["rules"] = [
        r for r in (data.get("rules") or [])
        if not (isinstance(r, dict) and r.get("type") == "merge_queue")
    ]
    Path(args[1]).write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

elif cmd == "owner_type":
    try:
        data = json.loads(sys.stdin.read())
    except json.JSONDecodeError:
        data = {}
    owner = data.get("owner") if isinstance(data, dict) else None
    print(owner.get("type") or "" if isinstance(owner, dict) else "")

elif cmd == "ruleset_name":
    data = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    print(data["name"])

elif cmd == "find_ruleset_id":
    target = args[0]
    items = json.loads(sys.stdin.read())
    for r in items:
        if isinstance(r, dict) and r.get("name") == target and r.get("target") == "branch":
            print(r["id"])
            break

elif cmd == "count_active_branch_rulesets":
    items = json.loads(sys.stdin.read())
    active = [
        r for r in items
        if isinstance(r, dict) and r.get("target") == "branch" and r.get("enforcement") == "active"
    ]
    print(len(active))

elif cmd == "verify_live_ruleset":
    expected = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    repo = args[1]
    live = json.loads(sys.stdin.read())
    errors = []
    if live.get("enforcement") != "active":
        errors.append(f"enforcement={ruby_inspect(live.get('enforcement'))} (expected active)")
    if live.get("target") != "branch":
        errors.append(f"target={ruby_inspect(live.get('target'))} (expected branch)")
    bypass = live.get("bypass_actors") or []
    if len(bypass) > 0:
        errors.append(f"bypass_actors must be empty, got {ruby_inspect(bypass)}")

    exp_includes = sorted(dig(expected, "conditions", "ref_name", "include") or [])
    live_includes = sorted(dig(live, "conditions", "ref_name", "include") or [])
    if live_includes != exp_includes:
        errors.append(
            f"ref_name.include mismatch: live={ruby_inspect(live_includes)}, expected={ruby_inspect(exp_includes)}"
        )

    exp_rules = expected.get("rules") or []
    exp_types = [r.get("type") for r in exp_rules]
    live_rules = live.get("rules") or []
    live_types = [r.get("type") for r in live_rules]
    for req_type in exp_types:
        if req_type not in live_types:
            errors.append(f"missing rule type {req_type}")

    for forbidden_type in ("deletion", "pull_request", "non_fast_forward", "required_status_checks", "merge_queue"):
        if forbidden_type not in exp_types and forbidden_type in live_types:
            errors.append(f"unexpected rule type {forbidden_type} (must be excluded)")

    exp_pr = next((r for r in exp_rules if r.get("type") == "pull_request"), None)
    if exp_pr is not None:
        pr = next((r for r in live_rules if r.get("type") == "pull_request"), None)
        if pr is not None:
            params = pr.get("parameters") or {}
            exp_params = exp_pr.get("parameters") or {}
            for key in (
                "required_review_thread_resolution",
                "dismiss_stale_reviews_on_push",
                "required_approving_review_count",
                "require_code_owner_review",
                "require_last_push_approval",
            ):
                if key not in exp_params:
                    continue
                if not strict_eq(params.get(key), exp_params[key]):
                    errors.append(
                        f"pull_request.{key}={ruby_inspect(params.get(key))} (expected {ruby_inspect(exp_params[key])})"
                    )
            for req_false in (
                "dismiss_stale_reviews_on_push",
                "required_review_thread_resolution",
                "require_code_owner_review",
                "require_last_push_approval",
            ):
                if params.get(req_false) is not False:
                    errors.append(
                        f"pull_request.{req_false} must be false, got {ruby_inspect(params.get(req_false))}"
                    )

    exp_rsc = next((r for r in exp_rules if r.get("type") == "required_status_checks"), None)
    if exp_rsc is not None:
        rsc = next((r for r in live_rules if r.get("type") == "required_status_checks"), None)
        if rsc is not None:
            params = rsc.get("parameters") or {}
            if params.get("strict_required_status_checks_policy") is not True:
                errors.append("strict_required_status_checks_policy must be true")
            live_contexts = sorted(c.get("context") for c in (params.get("required_status_checks") or []))
            exp_contexts = sorted(
                c.get("context") for c in (dig(exp_rsc, "parameters", "required_status_checks") or [])
            )
            if live_contexts != exp_contexts:
                errors.append(
                    f"required_status_checks mismatch: live={ruby_inspect(live_contexts)}, expected={ruby_inspect(exp_contexts)}"
                )

    exp_mq = next((r for r in exp_rules if r.get("type") == "merge_queue"), None)
    if exp_mq is not None:
        mq = next((r for r in live_rules if r.get("type") == "merge_queue"), None)
        if mq is not None:
            mq_params = mq.get("parameters") or {}
            exp_mq_params = exp_mq.get("parameters") or {}
            for key in (
                "grouping_strategy",
                "merge_method",
                "check_response_timeout_minutes",
                "max_entries_to_build",
                "max_entries_to_merge",
                "min_entries_to_merge",
                "min_entries_to_merge_wait_minutes",
            ):
                if key not in exp_mq_params:
                    continue
                if not strict_eq(mq_params.get(key), exp_mq_params[key]):
                    errors.append(
                        f"merge_queue.{key} mismatch: live={ruby_inspect(mq_params.get(key))}, expected={ruby_inspect(exp_mq_params[key])}"
                    )

    if errors:
        for e in errors:
            sys.stderr.write(f"apply_main_ruleset verify error ({expected.get('name')}): {e}\n")
        sys.exit(1)
    print(f"[apply_main_ruleset] Verified active ruleset #{live.get('id')} ({live.get('name')}) on {repo}.")

elif cmd == "verify_repo_settings":
    repo_name = args[0]
    repo_data = json.loads(sys.stdin.read())
    if repo_data.get("delete_branch_on_merge") is not True:
        sys.stderr.write(
            f"apply_main_ruleset verify error: delete_branch_on_merge={ruby_inspect(repo_data.get('delete_branch_on_merge'))} (expected true)\n"
        )
        sys.exit(1)
    print(f"[apply_main_ruleset] Verified delete_branch_on_merge=true on {repo_name}.")

elif cmd == "verify_env_policy":
    env_name = args[0]
    errors = []
    try:
        data = json.loads(sys.stdin.read())
    except json.JSONDecodeError as e:
        sys.stderr.write(f"apply_main_ruleset verify error (environment {env_name}): invalid JSON API response: {e}\n")
        sys.exit(1)

    if not isinstance(data, dict):
        sys.stderr.write(
            f"apply_main_ruleset verify error (environment {env_name}): unexpected API response type {ruby_class(data)}\n"
        )
        sys.exit(1)

    policy = data.get("deployment_branch_policy")
    if not isinstance(policy, dict):
        errors.append(
            f"deployment_branch_policy={ruby_inspect(policy)} (expected custom_branch_policies=true, protected_branches=false)"
        )
        custom_flag = "false"
    else:
        custom_flag = "true" if policy.get("custom_branch_policies") is True else "false"
        if policy.get("custom_branch_policies") is not True:
            errors.append(
                f"deployment_branch_policy.custom_branch_policies={ruby_inspect(policy.get('custom_branch_policies'))} (expected true)"
            )
        if policy.get("protected_branches") is not False:
            errors.append(
                f"deployment_branch_policy.protected_branches={ruby_inspect(policy.get('protected_branches'))} (expected false)"
            )

    print(custom_flag, flush=True)
    if errors:
        for e in errors:
            sys.stderr.write(f"apply_main_ruleset verify error (environment {env_name}): {e}\n")
        sys.exit(1)

elif cmd == "verify_branch_policies":
    env_name = args[0]
    errors = []
    try:
        data = json.loads(sys.stdin.read())
    except json.JSONDecodeError as e:
        sys.stderr.write(
            f"apply_main_ruleset verify error (environment {env_name}): invalid JSON branch-policies response: {e}\n"
        )
        sys.exit(1)

    policies = data.get("branch_policies") if isinstance(data, dict) else None
    if not isinstance(policies, list):
        sys.stderr.write(
            f"apply_main_ruleset verify error (environment {env_name}): unexpected branch_policies response {ruby_inspect(data)}\n"
        )
        sys.exit(1)

    normalized = [
        {"name": p.get("name"), "type": p.get("type")} if isinstance(p, dict) else p
        for p in policies
    ]
    if normalized != [{"name": "main", "type": "branch"}]:
        errors.append(
            f'deployment-branch-policies mismatch: live={ruby_inspect(normalized)}, expected=[{{"name"=>"main", "type"=>"branch"}}]'
        )

    if errors:
        for e in errors:
            sys.stderr.write(f"apply_main_ruleset verify error (environment {env_name}): {e}\n")
        sys.exit(1)

elif cmd == "build_env_payload":
    raw = sys.stdin.read()
    payload = {
        "deployment_branch_policy": {
            "protected_branches": False,
            "custom_branch_policies": True,
        }
    }
    if raw.strip():
        try:
            existing = json.loads(raw)
        except json.JSONDecodeError:
            existing = None
        if isinstance(existing, dict):
            rules = existing.get("protection_rules")
            if not isinstance(rules, list):
                rules = []
            wait_rule = next((r for r in rules if isinstance(r, dict) and r.get("type") == "wait_timer"), None)
            if wait_rule is not None and is_int(wait_rule.get("wait_timer")):
                payload["wait_timer"] = wait_rule["wait_timer"]
            elif is_int(existing.get("wait_timer")):
                payload["wait_timer"] = existing["wait_timer"]

            rev_rule = next((r for r in rules if isinstance(r, dict) and r.get("type") == "required_reviewers"), None)
            if rev_rule is not None:
                if "prevent_self_review" in rev_rule and rev_rule["prevent_self_review"] is not None:
                    payload["prevent_self_review"] = rev_rule["prevent_self_review"]
                if isinstance(rev_rule.get("reviewers"), list):
                    mapped = []
                    for entry in rev_rule["reviewers"]:
                        if not isinstance(entry, dict):
                            continue
                        rev_type = entry.get("type")
                        rev_id = dig(entry, "reviewer", "id")
                        if rev_id is None:
                            rev_id = entry.get("id")
                        if isinstance(rev_type, str) and rev_type and is_int(rev_id):
                            mapped.append({"type": rev_type, "id": rev_id})
                    if mapped:
                        payload["reviewers"] = mapped
            else:
                if "prevent_self_review" in existing and existing["prevent_self_review"] is not None:
                    payload["prevent_self_review"] = existing["prevent_self_review"]
                if isinstance(existing.get("reviewers"), list) and existing["reviewers"]:
                    payload["reviewers"] = existing["reviewers"]

    Path(args[0]).write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

elif cmd == "reconcile_branch_policies":
    data = json.loads(sys.stdin.read())
    policies = data.get("branch_policies") if isinstance(data, dict) and isinstance(data.get("branch_policies"), list) else []
    has_main = False
    delete_ids = []
    for p in policies:
        if not isinstance(p, dict):
            continue
        if p.get("name") == "main" and p.get("type") == "branch" and not has_main:
            has_main = True
        elif p.get("id") is not None:
            delete_ids.append(p["id"])
    for policy_id in delete_ids:
        print(f"DELETE {policy_id}")
    if not has_main:
        print("CREATE_MAIN")

elif cmd == "sync_branches":
    data = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    includes = dig(data, "conditions", "ref_name", "include")
    if not isinstance(includes, list) or not includes:
        sys.stderr.write(f"apply_main_ruleset verify-effective error: {args[0]} has no conditions.ref_name.include entries\n")
        sys.exit(1)
    prefix = "refs/heads/"
    for ref in includes:
        if not (isinstance(ref, str) and ref.startswith(prefix) and len(ref) > len(prefix)):
            sys.stderr.write(f"apply_main_ruleset verify-effective error: unsupported branch ref {ruby_inspect(ref)} in {args[0]}\n")
            sys.exit(1)
        print(ref[len(prefix):])

elif cmd == "verify_effective_branch_rules":
    expected = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    repo = args[1]
    branch = args[2]
    ruleset_rel = args[3]
    errors = []
    try:
        live_rules = json.loads(sys.stdin.read())
    except json.JSONDecodeError as e:
        errors.append(f"invalid JSON API response: {e}")
        live_rules = []

    if not isinstance(live_rules, list):
        errors.append(f"unexpected API response type {ruby_class(live_rules)} (expected JSON array of active rules)")
        live_rules = []

    exp_rules = expected.get("rules") if isinstance(expected.get("rules"), list) else []
    exp_types = []
    for r in exp_rules:
        if isinstance(r, dict) and r.get("type") is not None and r.get("type") not in exp_types:
            exp_types.append(r.get("type"))
    live_types = [r.get("type") for r in live_rules if isinstance(r, dict)]
    for req_type in exp_types:
        if req_type not in live_types:
            errors.append(f"missing effective rule type {req_type}")

    for forbidden_type in ("deletion", "pull_request", "non_fast_forward", "required_status_checks", "merge_queue"):
        if forbidden_type not in exp_types and forbidden_type in live_types:
            errors.append(f"unexpected effective rule type {forbidden_type} (must be excluded)")

    exp_pr = next((r for r in exp_rules if isinstance(r, dict) and r.get("type") == "pull_request"), None)
    pr_rules = [r for r in live_rules if isinstance(r, dict) and r.get("type") == "pull_request"]
    if exp_pr is not None and pr_rules:
        exp_pr_params = exp_pr.get("parameters") if isinstance(exp_pr.get("parameters"), dict) else {}
        pr_keys = [
            key for key in (
                "required_approving_review_count",
                "dismiss_stale_reviews_on_push",
                "require_code_owner_review",
                "require_last_push_approval",
                "required_review_thread_resolution",
            )
            if key in exp_pr_params
        ]
        pr_match = any(
            isinstance(r.get("parameters"), dict)
            and all(strict_eq(r["parameters"].get(key), exp_pr_params[key]) for key in pr_keys)
            for r in pr_rules
        )
        if not pr_match:
            key_errors = []
            for key in pr_keys:
                key_ok = any(
                    isinstance(r.get("parameters"), dict)
                    and strict_eq(r["parameters"].get(key), exp_pr_params[key])
                    for r in pr_rules
                )
                if key_ok:
                    continue
                actual_vals = []
                for r in pr_rules:
                    val = r["parameters"].get(key) if isinstance(r.get("parameters"), dict) else None
                    if not any(strict_eq(val, existing) for existing in actual_vals):
                        actual_vals.append(val)
                live_repr = ruby_inspect(actual_vals[0]) if len(actual_vals) == 1 else ruby_inspect(actual_vals)
                if exp_pr_params[key] is True:
                    key_errors.append(f"pull_request.{key} must be true (live={live_repr})")
                elif exp_pr_params[key] is False and key in (
                    "dismiss_stale_reviews_on_push",
                    "required_review_thread_resolution",
                ):
                    key_errors.append(f"pull_request.{key} must be false (live={live_repr})")
                else:
                    key_errors.append(
                        f"pull_request.{key} mismatch: live={live_repr}, expected={ruby_inspect(exp_pr_params[key])}"
                    )
            if not key_errors:
                errors.append("no effective pull_request rule matches all expected parameters")
            else:
                errors.extend(key_errors)

    exp_rsc = next((r for r in exp_rules if isinstance(r, dict) and r.get("type") == "required_status_checks"), None)
    rsc_rules = [r for r in live_rules if isinstance(r, dict) and r.get("type") == "required_status_checks"]
    if exp_rsc is not None and rsc_rules:
        strict_ok = any(
            isinstance(r.get("parameters"), dict)
            and r["parameters"].get("strict_required_status_checks_policy") is True
            for r in rsc_rules
        )
        if not strict_ok:
            errors.append("strict_required_status_checks_policy must be true")

        live_checks = []
        for r in rsc_rules:
            params = r.get("parameters") if isinstance(r.get("parameters"), dict) else {}
            checks = params.get("required_status_checks")
            if isinstance(checks, list):
                for c in checks:
                    if isinstance(c, dict):
                        live_checks.append(c)

        exp_checks = dig(exp_rsc, "parameters", "required_status_checks") or []
        for exp in exp_checks:
            exp_ctx = exp.get("context")
            exp_id = exp.get("integration_id")
            matching_ctx = [c for c in live_checks if c.get("context") == exp_ctx]
            if not matching_ctx:
                errors.append(f"missing required status check {ruby_inspect(exp_ctx)}")
            elif exp_id is not None and not any(strict_eq(c.get("integration_id"), exp_id) for c in matching_ctx):
                actual_ids = []
                for c in matching_ctx:
                    cid = c.get("integration_id")
                    if not any(strict_eq(cid, existing) for existing in actual_ids):
                        actual_ids.append(cid)
                errors.append(
                    f"required status check {ruby_inspect(exp_ctx)} has integration_id={ruby_inspect(actual_ids)} (expected {ruby_inspect(exp_id)})"
                )

    exp_mq = next((r for r in exp_rules if isinstance(r, dict) and r.get("type") == "merge_queue"), None)
    mq_rules = [r for r in live_rules if isinstance(r, dict) and r.get("type") == "merge_queue"]
    if exp_mq is not None and mq_rules:
        exp_mq_params = exp_mq.get("parameters") if isinstance(exp_mq.get("parameters"), dict) else {}
        mq_keys = [
            key for key in (
                "grouping_strategy",
                "merge_method",
                "check_response_timeout_minutes",
                "max_entries_to_build",
                "max_entries_to_merge",
                "min_entries_to_merge",
                "min_entries_to_merge_wait_minutes",
            )
            if key in exp_mq_params
        ]
        mq_match = any(
            isinstance(r.get("parameters"), dict)
            and all(strict_eq(r["parameters"].get(key), exp_mq_params[key]) for key in mq_keys)
            for r in mq_rules
        )
        if not mq_match:
            key_errors = []
            for key in mq_keys:
                key_ok = any(
                    isinstance(r.get("parameters"), dict)
                    and strict_eq(r["parameters"].get(key), exp_mq_params[key])
                    for r in mq_rules
                )
                if key_ok:
                    continue
                actual_vals = []
                for r in mq_rules:
                    val = r["parameters"].get(key) if isinstance(r.get("parameters"), dict) else None
                    if not any(strict_eq(val, existing) for existing in actual_vals):
                        actual_vals.append(val)
                live_repr = ruby_inspect(actual_vals[0]) if len(actual_vals) == 1 else ruby_inspect(actual_vals)
                key_errors.append(
                    f"merge_queue.{key} mismatch: live={live_repr}, expected={ruby_inspect(exp_mq_params[key])}"
                )
            if not key_errors:
                errors.append("no effective merge_queue rule matches all expected parameters")
            else:
                errors.extend(key_errors)

    if errors:
        for e in errors:
            sys.stderr.write(f"apply_main_ruleset verify-effective error ({branch}): {e}\n")
        sys.stderr.write("\n")
        sys.stderr.write(
            f"Remediation: Effective branch rules on {repo} ({branch}) have drifted from {ruleset_rel}.\n"
        )
        sys.stderr.write(
            "A repository administrator should dispatch .github/workflows/ruleset-sync.yml (dry_run=false) or re-apply and verify locally with:\n"
        )
        sys.stderr.write(f"  ./tools/ci/apply_main_ruleset.sh --repo {repo}\n")
        sys.stderr.write(f"  ./tools/ci/apply_main_ruleset.sh --repo {repo} --verify\n")
        sys.exit(1)

    print(f"[apply_main_ruleset] Verified effective branch rules on {repo} ({branch}).")

else:
    sys.stderr.write(f"apply_main_ruleset internal error: unknown helper command {cmd!r}\n")
    sys.exit(2)
PYEOF

run_json_helper() {
    python3 -c "$JSON_HELPER_PY" "$@"
}

if [ "$ENVIRONMENTS_ONLY" = true ]; then
    RULESET_FILES=()
elif [ "$SYNC_BRANCHES_ONLY" = true ]; then
    RULESET_FILES=(
        "$SYNC_RULESET_FILE"
    )
elif [ "$PHASE" = "phase1" ]; then
    PHASE1_TEMP_FILE="$(mktemp)"
    run_json_helper phase1 "$MAIN_RULESET_FILE" "$PHASE1_TEMP_FILE"
    EFFECTIVE_MAIN_RULESET_FILE="$PHASE1_TEMP_FILE"
    RULESET_FILES=(
        "$EFFECTIVE_MAIN_RULESET_FILE"
        "$SHARED_RULESET_FILE"
        "$SYNC_RULESET_FILE"
    )
fi

ruleset_name_for_file() {
    run_json_helper ruleset_name "$1"
}

if [ "$MODE" = "dry-run" ]; then
    if [ "$ENVIRONMENTS_ONLY" = true ]; then
        for env_name in "${TARGET_ENVIRONMENTS[@]}"; do
            echo "[apply_main_ruleset] Dry-run OK (scope=environments-only) for ${REPO} (environment '${env_name}': custom_branch_policies=true, protected_branches=false, allowed branch: main)"
        done
        exit 0
    fi
    bash "$SCRIPT_DIR/check_repo_guardrails.sh" --ruleset-only
    for ruleset_file in "${RULESET_FILES[@]}"; do
        ruleset_name="$(ruleset_name_for_file "$ruleset_file")"
        if [ "$SYNC_BRANCHES_ONLY" = true ]; then
            echo "[apply_main_ruleset] Dry-run OK (scope=sync-branches-only) for ${REPO} (ruleset '${ruleset_name}'):"
        elif [ "$PHASE" = "phase1" ]; then
            echo "[apply_main_ruleset] Dry-run OK (phase=phase1) for ${REPO} (ruleset '${ruleset_name}'):"
        else
            echo "[apply_main_ruleset] Dry-run OK for ${REPO} (ruleset '${ruleset_name}'):"
        fi
        cat "$ruleset_file"
    done
    if [ "$SYNC_BRANCHES_ONLY" != true ]; then
        if [ "$PHASE" = "phase1" ]; then
            echo "[apply_main_ruleset] Dry-run OK (phase=phase1) for ${REPO} (repository setting: delete_branch_on_merge=true)"
            for env_name in "${TARGET_ENVIRONMENTS[@]}"; do
                echo "[apply_main_ruleset] Dry-run OK (phase=phase1) for ${REPO} (environment '${env_name}': custom_branch_policies=true, protected_branches=false, allowed branch: main)"
            done
        else
            echo "[apply_main_ruleset] Dry-run OK for ${REPO} (repository setting: delete_branch_on_merge=true)"
            for env_name in "${TARGET_ENVIRONMENTS[@]}"; do
                echo "[apply_main_ruleset] Dry-run OK for ${REPO} (environment '${env_name}': custom_branch_policies=true, protected_branches=false, allowed branch: main)"
            done
        fi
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

# Personal-account repositories cannot use merge queues (organization-owned
# only); GitHub rejects the rule with HTTP 422. Strip it from the effective
# main ruleset payload/expectation when the owner is a User. An unreadable
# owner type keeps the declarative payload unchanged (fail closed on drift).
if [ "$ENVIRONMENTS_ONLY" != true ] && [ "$SYNC_BRANCHES_ONLY" != true ] && [ "$PHASE" != "phase1" ]; then
    REPO_OWNER_TYPE=""
    if REPO_JSON_FOR_OWNER="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}" 2>/dev/null)"; then
        REPO_OWNER_TYPE="$(printf '%s' "$REPO_JSON_FOR_OWNER" | run_json_helper owner_type)"
    fi
    if [ "$REPO_OWNER_TYPE" = "User" ]; then
        PERSONAL_OWNER_TEMP_FILE="$(mktemp)"
        run_json_helper strip_merge_queue "$EFFECTIVE_MAIN_RULESET_FILE" "$PERSONAL_OWNER_TEMP_FILE"
        EFFECTIVE_MAIN_RULESET_FILE="$PERSONAL_OWNER_TEMP_FILE"
        RULESET_FILES=(
            "$EFFECTIVE_MAIN_RULESET_FILE"
            "$SHARED_RULESET_FILE"
            "$SYNC_RULESET_FILE"
        )
        echo "[apply_main_ruleset] ${REPO} is personal-account owned; merge_queue is organization-only, so it is excluded from the effective main ruleset."
    fi
fi

RULESETS_LIST_CACHE=""
RULESETS_LIST_CACHED=false

fetch_repo_rulesets_json() {
    if [ "$RULESETS_LIST_CACHED" = true ]; then
        printf '%s' "$RULESETS_LIST_CACHE"
        return 0
    fi
    gh api "${API_HEADERS[@]}" "/repos/${REPO}/rulesets"
}

populate_rulesets_list_cache() {
    local fetched
    if fetched="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/rulesets")"; then
        RULESETS_LIST_CACHE="$fetched"
        RULESETS_LIST_CACHED=true
    fi
}

find_existing_ruleset_id() {
    local target_name="$1"
    fetch_repo_rulesets_json | run_json_helper find_ruleset_id "$target_name"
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
    printf '%s' "$live_json" | run_json_helper verify_live_ruleset "$ruleset_file" "$REPO"
}

check_active_branch_rulesets_present() {
    local active_count
    active_count="$(fetch_repo_rulesets_json | run_json_helper count_active_branch_rulesets)"
    if [ "${active_count}" -eq 0 ]; then
        echo "apply_main_ruleset error: refs/heads/main has zero active branch rulesets on ${REPO}. Run ./tools/ci/apply_main_ruleset.sh --repo ${REPO} with repository admin credentials." >&2
        return 1
    fi
}

verify_repo_settings() {
    local repo_json
    repo_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}")"
    printf '%s' "$repo_json" | run_json_helper verify_repo_settings "$REPO"
}

verify_production_release_environment() {
    local env_name="${1:-$PRODUCTION_RELEASE_ENV}"
    local env_json
    if ! env_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}")"; then
        echo "apply_main_ruleset verify error (environment ${env_name}): failed to query GET /repos/${REPO}/environments/${env_name}. Ensure GITHUB_TOKEN/GH_TOKEN has read access to GitHub environment policies (on private repositories, grant Environments: Read-only)." >&2
        return 1
    fi

    local custom_enabled
    local env_check_failed=0
    if ! custom_enabled="$(printf '%s' "$env_json" | run_json_helper verify_env_policy "$env_name")"; then
        env_check_failed=1
    fi

    if [ "${custom_enabled}" = "true" ]; then
        local policies_json
        if ! policies_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}/deployment-branch-policies")"; then
            echo "apply_main_ruleset verify error (environment ${env_name}): failed to query GET /repos/${REPO}/environments/${env_name}/deployment-branch-policies. Ensure GITHUB_TOKEN/GH_TOKEN has read access to GitHub environment deployment branch policies." >&2
            env_check_failed=1
        else
            if ! printf '%s' "$policies_json" | run_json_helper verify_branch_policies "$env_name"; then
                env_check_failed=1
            fi
        fi
    fi

    if [ "$env_check_failed" -ne 0 ]; then
        echo "" >&2
        echo "Remediation: Environment '${env_name}' on ${REPO} must enforce a main-only custom deployment branch policy." >&2
        if [ "$ENVIRONMENTS_ONLY" = true ] || [ "$env_name" != "$PRODUCTION_RELEASE_ENV" ]; then
            echo "A repository administrator should re-apply and verify locally with:" >&2
            echo "  ./tools/ci/apply_main_ruleset.sh --repo ${REPO} --environments-only --environment ${env_name}" >&2
            echo "  ./tools/ci/apply_main_ruleset.sh --repo ${REPO} --environments-only --environment ${env_name} --verify" >&2
        else
            echo "A repository administrator should dispatch .github/workflows/ruleset-sync.yml (dry_run=false) or re-apply and verify locally with:" >&2
            echo "  ./tools/ci/apply_main_ruleset.sh --repo ${REPO}" >&2
            echo "  ./tools/ci/apply_main_ruleset.sh --repo ${REPO} --verify" >&2
        fi
        return 1
    fi

    echo "[apply_main_ruleset] Verified environment '${env_name}' deployment branch policy (main-only) on ${REPO}."
}

apply_production_release_environment() {
    local env_name="${1:-$PRODUCTION_RELEASE_ENV}"
    local existing_env_json
    existing_env_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}" 2>/dev/null || true)"

    if [ -n "$ENV_PAYLOAD_TEMP_FILE" ] && [ -f "$ENV_PAYLOAD_TEMP_FILE" ]; then
        rm -f "$ENV_PAYLOAD_TEMP_FILE"
    fi
    ENV_PAYLOAD_TEMP_FILE="$(mktemp)"

    printf '%s' "$existing_env_json" | run_json_helper build_env_payload "$ENV_PAYLOAD_TEMP_FILE"

    echo "[apply_main_ruleset] Configuring environment '${env_name}' deployment branch policy on ${REPO}..."
    gh api --method PUT "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}" --input "$ENV_PAYLOAD_TEMP_FILE" > /dev/null

    local policies_json
    policies_json="$(gh api "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}/deployment-branch-policies")"

    local reconcile_lines
    reconcile_lines="$(printf '%s' "$policies_json" | run_json_helper reconcile_branch_policies)"

    local action
    local target_id
    while IFS=' ' read -r action target_id; do
        [ -z "$action" ] && continue
        if [ "$action" = "DELETE" ]; then
            echo "[apply_main_ruleset] Removing non-main deployment branch policy #${target_id} from '${env_name}'..."
            gh api --method DELETE "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}/deployment-branch-policies/${target_id}" > /dev/null
        elif [ "$action" = "CREATE_MAIN" ]; then
            echo "[apply_main_ruleset] Creating main-only deployment branch policy on '${env_name}'..."
            gh api --method POST "${API_HEADERS[@]}" "/repos/${REPO}/environments/${env_name}/deployment-branch-policies" -f name=main -f type=branch > /dev/null
        fi
    done <<< "$reconcile_lines"
}

verify_target_environments() {
    local env_failed=0
    local env_name
    for env_name in "${TARGET_ENVIRONMENTS[@]}"; do
        if ! verify_production_release_environment "$env_name"; then
            env_failed=1
        fi
    done
    return "$env_failed"
}

apply_target_environments() {
    local env_name
    for env_name in "${TARGET_ENVIRONMENTS[@]}"; do
        apply_production_release_environment "$env_name"
    done
}

apply_ruleset() {
    local ruleset_file="$1"
    local ruleset_name
    ruleset_name="$(ruleset_name_for_file "$ruleset_file")"

    local existing_id
    existing_id="$(find_existing_ruleset_id "$ruleset_name")"
    # Capture the response so an HTTP error body (e.g. 422 validation detail)
    # is surfaced instead of being discarded with the success payload.
    local write_output
    if [ -n "$existing_id" ]; then
        echo "[apply_main_ruleset] Updating existing ruleset #${existing_id} ('${ruleset_name}') on ${REPO}..."
        if ! write_output="$(gh api --method PUT "${API_HEADERS[@]}" "/repos/${REPO}/rulesets/${existing_id}" --input "$ruleset_file" 2>&1)"; then
            echo "apply_main_ruleset error: updating ruleset '${ruleset_name}' on ${REPO} failed: ${write_output}" >&2
            return 1
        fi
    else
        echo "[apply_main_ruleset] Creating ruleset '${ruleset_name}' on ${REPO}..."
        if ! write_output="$(gh api --method POST "${API_HEADERS[@]}" "/repos/${REPO}/rulesets" --input "$ruleset_file" 2>&1)"; then
            echo "apply_main_ruleset error: creating ruleset '${ruleset_name}' on ${REPO} failed: ${write_output}" >&2
            return 1
        fi
    fi
}

sync_branches_for_file() {
    run_json_helper sync_branches "$1"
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
    printf '%s' "$live_json" | run_json_helper verify_effective_branch_rules "$ruleset_file" "$REPO" "$branch" "$ruleset_rel"
}

verify_effective_rules() {
    local verify_failed=0

    if [ "$SYNC_BRANCHES_ONLY" != true ]; then
        if ! verify_effective_branch_rules "$EFFECTIVE_MAIN_RULESET_FILE" "main" ".github/rulesets/main-protection.json"; then
            verify_failed=1
        fi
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

    if [ "$SYNC_BRANCHES_ONLY" != true ]; then
        if ! verify_target_environments; then
            verify_failed=1
        fi
    fi

    return "$verify_failed"
}

if [ "$ENVIRONMENTS_ONLY" = true ]; then
    if [ "$MODE" = "verify" ] || [ "$MODE" = "verify-effective" ]; then
        if ! verify_target_environments; then
            exit 1
        fi
        exit 0
    fi
    apply_target_environments
    if ! verify_target_environments; then
        exit 1
    fi
    exit 0
fi

if [ "$MODE" = "verify" ]; then
    verify_failed=0
    populate_rulesets_list_cache
    if [ "$SYNC_BRANCHES_ONLY" != true ]; then
        if ! check_active_branch_rulesets_present; then
            verify_failed=1
        fi
    fi
    for ruleset_file in "${RULESET_FILES[@]}"; do
        if ! verify_live_ruleset "$ruleset_file"; then
            verify_failed=1
        fi
    done
    if [ "$SYNC_BRANCHES_ONLY" != true ]; then
        if ! verify_repo_settings; then
            verify_failed=1
        fi
        if ! verify_target_environments; then
            verify_failed=1
        fi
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

if [ "$SYNC_BRANCHES_ONLY" != true ]; then
    echo "[apply_main_ruleset] Enabling delete_branch_on_merge=true on ${REPO}..."
    gh api --method PATCH "${API_HEADERS[@]}" "/repos/${REPO}" -F delete_branch_on_merge=true > /dev/null

    apply_target_environments
fi

verify_failed=0
populate_rulesets_list_cache
for ruleset_file in "${RULESET_FILES[@]}"; do
    if ! verify_live_ruleset "$ruleset_file"; then
        verify_failed=1
    fi
done
if [ "$SYNC_BRANCHES_ONLY" != true ]; then
    if ! verify_repo_settings; then
        verify_failed=1
    fi
    if ! verify_target_environments; then
        verify_failed=1
    fi
fi
exit "$verify_failed"
