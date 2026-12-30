#!/usr/bin/env bash
# Idempotently provisions or verifies Google Cloud Workload Identity Federation
# (OIDC), Firebase Test Lab APIs, the GCS results bucket (with uniform
# bucket-level access and a 30-day object lifecycle deletion rule), the
# least-privilege `github-ftl-lab` service account, and the GitHub
# `physical-device-lab` environment secrets, variables, and `main`-only
# deployment branch policy.
#
# Usage:
#   ./tools/ci/provision_physical_device_lab.sh [--project <GCP_PROJECT_ID>] [--repo <owner/repo>] [--bucket <bucket-name>] [--location <region>] [--dry-run | --verify]
#
# Options:
#   --project <id>     Google Cloud project ID hosting Firebase Test Lab
#                      (required for apply and --verify; optional in --dry-run,
#                      where it defaults to <GCP_PROJECT_ID>). May also be
#                      supplied via GCP_PROJECT_ID in the environment.
#   --repo <owner/rep> GitHub repository in owner/repo format
#                      (default: Kaleaon/Linkpoint-Android).
#   --bucket <name>    GCS results bucket name without gs:// prefix
#                      (default: linkpoint-ftl-results-<GCP_PROJECT_NUMBER>).
#   --location <loc>   GCS bucket location for creation (default: us-central1).
#   --dry-run          Print every planned gcloud/gh/ruleset command without
#                      modifying GCP or GitHub state (works offline).
#   --verify           Read-only verification of all five GCP APIs, GCS bucket
#                      configuration and IAM, service account IAM, OIDC
#                      provider attribute condition, all four GitHub
#                      environment settings, and the main-only deployment
#                      branch policy.
#   -h, --help         Show this help text and exit.
#
# Security guarantees:
#   - Never prints secret values or OIDC tokens to stdout/stderr.
#   - Restricts OIDC token exchange strictly to:
#       assertion.repository == '<REPO>' && assertion.ref == 'refs/heads/main' && assertion.environment == 'physical-device-lab'
#   - Invokes tools/ci/apply_main_ruleset.sh with --environments-only so
#     repository branch protection rulesets remain untouched.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APPLY_RULESET_SCRIPT="${SCRIPT_DIR}/apply_main_ruleset.sh"

GCP_PROJECT_ID="${GCP_PROJECT_ID:-}"
REPO="Kaleaon/Linkpoint-Android"
FTL_RESULTS_BUCKET=""
BUCKET_LOCATION="us-central1"
MODE="apply"

FTL_ENV_NAME="physical-device-lab"
FTL_SA_NAME="github-ftl-lab"
WIF_POOL_ID="github-actions-pool"
WIF_PROVIDER_ID="github-actions-oidc"
WIF_ISSUER_URI="https://token.actions.githubusercontent.com"
WIF_ATTRIBUTE_MAPPING="google.subject=assertion.sub,attribute.repository=assertion.repository,attribute.ref=assertion.ref,attribute.environment=assertion.environment"

REQUIRED_APIS=(
    "iam.googleapis.com"
    "iamcredentials.googleapis.com"
    "testing.googleapis.com"
    "toolresults.googleapis.com"
    "storage.googleapis.com"
)

REQUIRED_PROJECT_ROLES=(
    "roles/cloudtestservice.testAdmin"
    "roles/serviceusage.serviceUsageConsumer"
)

REQUIRED_BUCKET_ROLE="roles/storage.objectAdmin"
REQUIRED_WIF_ROLE="roles/iam.workloadIdentityUser"
LIFECYCLE_DELETE_AGE_DAYS=30

usage() {
    sed -n '2,36p' "$0" | sed 's/^# \{0,1\}//'
}

while [ "$#" -gt 0 ]; do
    case "$1" in
        --project)
            if [ "$#" -lt 2 ] || [ -z "$2" ]; then
                echo "provision_physical_device_lab error: --project requires a non-empty GCP project ID." >&2
                exit 2
            fi
            GCP_PROJECT_ID="$2"
            shift 2
            ;;
        --repo)
            if [ "$#" -lt 2 ] || [ -z "$2" ]; then
                echo "provision_physical_device_lab error: --repo requires an owner/repo argument." >&2
                exit 2
            fi
            REPO="$2"
            shift 2
            ;;
        --bucket)
            if [ "$#" -lt 2 ] || [ -z "$2" ]; then
                echo "provision_physical_device_lab error: --bucket requires a non-empty bucket name." >&2
                exit 2
            fi
            FTL_RESULTS_BUCKET="$2"
            shift 2
            ;;
        --location)
            if [ "$#" -lt 2 ] || [ -z "$2" ]; then
                echo "provision_physical_device_lab error: --location requires a non-empty GCS location." >&2
                exit 2
            fi
            BUCKET_LOCATION="$2"
            shift 2
            ;;
        --dry-run)
            if [ "${MODE}" = "verify" ]; then
                echo "provision_physical_device_lab error: --dry-run and --verify cannot be combined." >&2
                exit 2
            fi
            MODE="dry-run"
            shift
            ;;
        --verify)
            if [ "${MODE}" = "dry-run" ]; then
                echo "provision_physical_device_lab error: --dry-run and --verify cannot be combined." >&2
                exit 2
            fi
            MODE="verify"
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "provision_physical_device_lab error: unknown option '$1'." >&2
            exit 2
            ;;
    esac
done

if [[ ! "${REPO}" =~ ^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$ ]]; then
    echo "provision_physical_device_lab error: invalid --repo '${REPO}' (expected owner/repo)." >&2
    exit 2
fi

if [ -n "${FTL_RESULTS_BUCKET}" ]; then
    if [[ "${FTL_RESULTS_BUCKET}" == gs://* ]]; then
        echo "provision_physical_device_lab error: --bucket must not include the 'gs://' prefix (got '${FTL_RESULTS_BUCKET}')." >&2
        exit 2
    fi
    if [[ ! "${FTL_RESULTS_BUCKET}" =~ ^[a-z0-9][a-z0-9._-]{1,61}[a-z0-9]$ ]]; then
        echo "provision_physical_device_lab error: invalid --bucket '${FTL_RESULTS_BUCKET}'." >&2
        exit 2
    fi
fi

if [ "${MODE}" != "dry-run" ] && [ -z "${GCP_PROJECT_ID}" ]; then
    echo "provision_physical_device_lab error: --project <GCP_PROJECT_ID> is required in ${MODE} mode." >&2
    exit 2
fi

if [ -n "${GCP_PROJECT_ID}" ] && [[ ! "${GCP_PROJECT_ID}" =~ ^[a-z][a-z0-9-]{4,28}[a-z0-9]$ ]]; then
    echo "provision_physical_device_lab error: invalid --project '${GCP_PROJECT_ID}' (must be a valid GCP project ID)." >&2
    exit 2
fi

if [ ! -x "${APPLY_RULESET_SCRIPT}" ]; then
    echo "provision_physical_device_lab error: required executable not found: ${APPLY_RULESET_SCRIPT}" >&2
    exit 1
fi

WIF_ATTRIBUTE_CONDITION="assertion.repository == '${REPO}' && assertion.ref == 'refs/heads/main' && assertion.environment == '${FTL_ENV_NAME}'"

LIFECYCLE_TEMP_FILE=""
cleanup_temp_files() {
    if [ -n "${LIFECYCLE_TEMP_FILE}" ] && [ -f "${LIFECYCLE_TEMP_FILE}" ]; then
        rm -f "${LIFECYCLE_TEMP_FILE}"
    fi
}
trap cleanup_temp_files EXIT

require_cmd() {
    local cmd="$1"
    if ! command -v "${cmd}" >/dev/null 2>&1; then
        echo "provision_physical_device_lab error: required command '${cmd}' not found on PATH." >&2
        exit 1
    fi
}

print_dry_run_plan() {
    local project_display="${GCP_PROJECT_ID:-<GCP_PROJECT_ID>}"
    local project_num_display="<GCP_PROJECT_NUMBER>"
    local bucket_display="${FTL_RESULTS_BUCKET:-linkpoint-ftl-results-${project_num_display}}"
    local sa_email_display="${FTL_SA_NAME}@${project_display}.iam.gserviceaccount.com"
    local principal_set_display="principalSet://iam.googleapis.com/projects/${project_num_display}/locations/global/workloadIdentityPools/${WIF_POOL_ID}/attribute.repository/${REPO}"

    echo "=== Physical Device Lab Provisioning Dry-Run ==="
    echo "Repository:  ${REPO}"
    echo "Environment: ${FTL_ENV_NAME}"
    echo "GCP Project: ${project_display}"
    echo "GCS Bucket:  ${bucket_display} (location: ${BUCKET_LOCATION}, uniform bucket-level access, ${LIFECYCLE_DELETE_AGE_DAYS}-day delete lifecycle)"
    echo "Service Acct: ${FTL_SA_NAME} (least-privilege; secret values are never printed)"
    echo "OIDC Filter: ${WIF_ATTRIBUTE_CONDITION}"
    echo ""

    echo "[dry-run] 1. Resolve GCP project number:"
    echo "  gcloud projects describe \"${project_display}\" --format='value(projectNumber)'"
    echo ""

    echo "[dry-run] 2. Enable required GCP APIs:"
    echo "  gcloud services enable ${REQUIRED_APIS[*]} --project=\"${project_display}\""
    echo ""

    echo "[dry-run] 3. Create or update GCS results bucket with uniform bucket-level access and ${LIFECYCLE_DELETE_AGE_DAYS}-day lifecycle:"
    echo "  gcloud storage buckets create \"gs://${bucket_display}\" --project=\"${project_display}\" --location=\"${BUCKET_LOCATION}\" --uniform-bucket-level-access"
    echo "  gcloud storage buckets update \"gs://${bucket_display}\" --project=\"${project_display}\" --uniform-bucket-level-access --lifecycle-file=<temp-30d-delete-lifecycle.json>"
    echo ""

    echo "[dry-run] 4. Create least-privilege service account and bind IAM roles:"
    echo "  gcloud iam service-accounts create \"${FTL_SA_NAME}\" --project=\"${project_display}\" --display-name=\"GitHub Actions Physical Device Lab (FTL)\""
    for role in "${REQUIRED_PROJECT_ROLES[@]}"; do
        echo "  gcloud projects add-iam-policy-binding \"${project_display}\" --member=\"serviceAccount:${sa_email_display}\" --role=\"${role}\""
    done
    echo "  gcloud storage buckets add-iam-policy-binding \"gs://${bucket_display}\" --member=\"serviceAccount:${sa_email_display}\" --role=\"${REQUIRED_BUCKET_ROLE}\""
    echo ""

    echo "[dry-run] 5. Create or update OIDC Workload Identity Pool and Provider:"
    echo "  gcloud iam workload-identity-pools create \"${WIF_POOL_ID}\" --project=\"${project_display}\" --location=\"global\" --display-name=\"GitHub Actions Pool\""
    echo "  gcloud iam workload-identity-pools providers create-oidc \"${WIF_PROVIDER_ID}\" --project=\"${project_display}\" --location=\"global\" --workload-identity-pool=\"${WIF_POOL_ID}\" --display-name=\"GitHub Actions OIDC\" --issuer-uri=\"${WIF_ISSUER_URI}\" --attribute-mapping=\"${WIF_ATTRIBUTE_MAPPING}\" --attribute-condition=\"${WIF_ATTRIBUTE_CONDITION}\""
    echo "  gcloud iam service-accounts add-iam-policy-binding \"${sa_email_display}\" --project=\"${project_display}\" --role=\"${REQUIRED_WIF_ROLE}\" --member=\"${principal_set_display}\""
    echo ""

    echo "[dry-run] 6. Enforce main-only GitHub Environment deployment branch policy (environments-only):"
    echo "  \"${APPLY_RULESET_SCRIPT}\" --repo \"${REPO}\" --environments-only --environment \"${FTL_ENV_NAME}\""
    echo ""

    echo "[dry-run] 7. Write GitHub environment secrets (via stdin, redacted) and variables:"
    echo "  gh secret set GCP_WORKLOAD_IDENTITY_PROVIDER --repo \"${REPO}\" --env \"${FTL_ENV_NAME}\" < <redacted>"
    echo "  gh secret set GCP_SERVICE_ACCOUNT --repo \"${REPO}\" --env \"${FTL_ENV_NAME}\" < <redacted>"
    echo "  gh variable set GCP_PROJECT_ID --repo \"${REPO}\" --env \"${FTL_ENV_NAME}\" --body \"${project_display}\""
    echo "  gh variable set FTL_RESULTS_BUCKET --repo \"${REPO}\" --env \"${FTL_ENV_NAME}\" --body \"${bucket_display}\""
    echo ""

    echo "[dry-run] No GCP or GitHub state was modified."
}

if [ "${MODE}" = "dry-run" ]; then
    print_dry_run_plan
    exit 0
fi

require_cmd gcloud
require_cmd gh
require_cmd python3

GCP_PROJECT_NUMBER="$(gcloud projects describe "${GCP_PROJECT_ID}" --format='value(projectNumber)')"
if [[ ! "${GCP_PROJECT_NUMBER}" =~ ^[0-9]+$ ]]; then
    echo "provision_physical_device_lab error: failed to resolve numeric GCP project number for '${GCP_PROJECT_ID}'." >&2
    exit 1
fi

if [ -z "${FTL_RESULTS_BUCKET}" ]; then
    FTL_RESULTS_BUCKET="linkpoint-ftl-results-${GCP_PROJECT_NUMBER}"
fi

FTL_SA_EMAIL="${FTL_SA_NAME}@${GCP_PROJECT_ID}.iam.gserviceaccount.com"
WIF_PRINCIPAL_SET="principalSet://iam.googleapis.com/projects/${GCP_PROJECT_NUMBER}/locations/global/workloadIdentityPools/${WIF_POOL_ID}/attribute.repository/${REPO}"

read -r -d '' VERIFY_HELPER_PY <<'PYEOF' || true
import json
import sys

cmd = sys.argv[1]
args = sys.argv[2:]
raw = sys.stdin.read().strip()

if cmd == "check_apis":
    required = args
    enabled = {line.strip() for line in raw.splitlines() if line.strip()}
    missing = [api for api in required if api not in enabled]
    if missing:
        print("missing APIs: " + ", ".join(missing))
        sys.exit(1)

elif cmd == "check_bucket":
    expected_age = int(args[0])
    data = json.loads(raw)
    ubla = None
    if isinstance(data, dict):
        if "uniform_bucket_level_access" in data:
            ubla = data.get("uniform_bucket_level_access")
        elif isinstance(data.get("iamConfiguration"), dict):
            ubla_cfg = data["iamConfiguration"].get("uniformBucketLevelAccess")
            if isinstance(ubla_cfg, dict):
                ubla = ubla_cfg.get("enabled")
    if ubla is not True:
        print(f"uniform bucket-level access is not enabled (got {ubla!r})")
        sys.exit(1)

    rules = []
    if isinstance(data, dict):
        lc = data.get("lifecycle_config") or data.get("lifecycle") or {}
        if isinstance(lc, dict):
            rules = lc.get("rule") or []
    has_delete_rule = False
    for rule in rules:
        if not isinstance(rule, dict):
            continue
        action = rule.get("action") or {}
        cond = rule.get("condition") or {}
        if str(action.get("type", "")).lower() == "delete" and cond.get("age") == expected_age:
            has_delete_rule = True
            break
    if not has_delete_rule:
        print(f"missing {expected_age}-day Delete lifecycle rule on GCS bucket")
        sys.exit(1)

elif cmd == "check_iam_binding":
    role = args[0]
    member = args[1]
    data = json.loads(raw)
    bindings = data.get("bindings") or [] if isinstance(data, dict) else []
    for binding in bindings:
        if not isinstance(binding, dict):
            continue
        if binding.get("role") == role and member in (binding.get("members") or []):
            sys.exit(0)
    print(f"missing IAM binding role={role} for expected principal")
    sys.exit(1)

elif cmd == "check_wif_provider":
    expected_issuer = args[0]
    expected_condition = args[1]
    data = json.loads(raw)
    state = data.get("state")
    if state and state != "ACTIVE":
        print(f"WIF provider state is {state!r}, expected 'ACTIVE'")
        sys.exit(1)
    oidc = data.get("oidc") or {}
    issuer = oidc.get("issuerUri")
    if issuer != expected_issuer:
        print(f"WIF provider issuerUri is {issuer!r}, expected {expected_issuer!r}")
        sys.exit(1)
    cond = data.get("attributeCondition")
    if cond != expected_condition:
        print(f"WIF provider attributeCondition mismatch: got {cond!r}, expected {expected_condition!r}")
        sys.exit(1)

elif cmd == "check_gh_secrets":
    required = args
    data = json.loads(raw)
    names = {item.get("name") for item in (data.get("secrets") or []) if isinstance(item, dict)}
    missing = [name for name in required if name not in names]
    if missing:
        print("missing GitHub environment secrets: " + ", ".join(missing))
        sys.exit(1)

elif cmd == "check_gh_variables":
    expected = {}
    for pair in args:
        k, v = pair.split("=", 1)
        expected[k] = v
    data = json.loads(raw)
    actual = {
        item.get("name"): item.get("value")
        for item in (data.get("variables") or [])
        if isinstance(item, dict)
    }
    errors = []
    for k, v in expected.items():
        if k not in actual:
            errors.append(f"missing GitHub environment variable {k}")
        elif actual[k] != v:
            errors.append(f"GitHub environment variable {k} value mismatch (expected {v!r}, got {actual[k]!r})")
    if errors:
        print("; ".join(errors))
        sys.exit(1)

else:
    print(f"unknown helper command: {cmd}", file=sys.stderr)
    sys.exit(2)
PYEOF

if [ "${MODE}" = "apply" ]; then
    echo "Provisioning Physical Device Lab for repo '${REPO}' (project: '${GCP_PROJECT_ID}', bucket: '${FTL_RESULTS_BUCKET}')..."

    echo "1/6 Enabling required GCP APIs..."
    gcloud services enable \
        "${REQUIRED_APIS[@]}" \
        --project="${GCP_PROJECT_ID}" >/dev/null

    echo "2/6 Ensuring GCS results bucket with uniform bucket-level access and ${LIFECYCLE_DELETE_AGE_DAYS}-day lifecycle..."
    if ! gcloud storage buckets describe "gs://${FTL_RESULTS_BUCKET}" --project="${GCP_PROJECT_ID}" >/dev/null 2>&1; then
        gcloud storage buckets create "gs://${FTL_RESULTS_BUCKET}" \
            --project="${GCP_PROJECT_ID}" \
            --location="${BUCKET_LOCATION}" \
            --uniform-bucket-level-access >/dev/null
    fi
    LIFECYCLE_TEMP_FILE="$(mktemp)"
    cat > "${LIFECYCLE_TEMP_FILE}" <<EOF
{
  "lifecycle": {
    "rule": [
      {
        "action": {
          "type": "Delete"
        },
        "condition": {
          "age": ${LIFECYCLE_DELETE_AGE_DAYS}
        }
      }
    ]
  }
}
EOF
    gcloud storage buckets update "gs://${FTL_RESULTS_BUCKET}" \
        --project="${GCP_PROJECT_ID}" \
        --uniform-bucket-level-access \
        --lifecycle-file="${LIFECYCLE_TEMP_FILE}" >/dev/null

    echo "3/6 Ensuring least-privilege service account '${FTL_SA_NAME}' and IAM bindings..."
    if ! gcloud iam service-accounts describe "${FTL_SA_EMAIL}" --project="${GCP_PROJECT_ID}" >/dev/null 2>&1; then
        gcloud iam service-accounts create "${FTL_SA_NAME}" \
            --project="${GCP_PROJECT_ID}" \
            --display-name="GitHub Actions Physical Device Lab (FTL)" >/dev/null
    fi
    for role in "${REQUIRED_PROJECT_ROLES[@]}"; do
        gcloud projects add-iam-policy-binding "${GCP_PROJECT_ID}" \
            --member="serviceAccount:${FTL_SA_EMAIL}" \
            --role="${role}" >/dev/null
    done
    gcloud storage buckets add-iam-policy-binding "gs://${FTL_RESULTS_BUCKET}" \
        --member="serviceAccount:${FTL_SA_EMAIL}" \
        --role="${REQUIRED_BUCKET_ROLE}" >/dev/null

    echo "4/6 Ensuring OIDC Workload Identity Pool and Provider..."
    if ! gcloud iam workload-identity-pools describe "${WIF_POOL_ID}" \
        --project="${GCP_PROJECT_ID}" \
        --location="global" >/dev/null 2>&1; then
        gcloud iam workload-identity-pools create "${WIF_POOL_ID}" \
            --project="${GCP_PROJECT_ID}" \
            --location="global" \
            --display-name="GitHub Actions Pool" >/dev/null
    fi
    if gcloud iam workload-identity-pools providers describe "${WIF_PROVIDER_ID}" \
        --project="${GCP_PROJECT_ID}" \
        --location="global" \
        --workload-identity-pool="${WIF_POOL_ID}" >/dev/null 2>&1; then
        gcloud iam workload-identity-pools providers update-oidc "${WIF_PROVIDER_ID}" \
            --project="${GCP_PROJECT_ID}" \
            --location="global" \
            --workload-identity-pool="${WIF_POOL_ID}" \
            --display-name="GitHub Actions OIDC" \
            --issuer-uri="${WIF_ISSUER_URI}" \
            --attribute-mapping="${WIF_ATTRIBUTE_MAPPING}" \
            --attribute-condition="${WIF_ATTRIBUTE_CONDITION}" >/dev/null
    else
        gcloud iam workload-identity-pools providers create-oidc "${WIF_PROVIDER_ID}" \
            --project="${GCP_PROJECT_ID}" \
            --location="global" \
            --workload-identity-pool="${WIF_POOL_ID}" \
            --display-name="GitHub Actions OIDC" \
            --issuer-uri="${WIF_ISSUER_URI}" \
            --attribute-mapping="${WIF_ATTRIBUTE_MAPPING}" \
            --attribute-condition="${WIF_ATTRIBUTE_CONDITION}" >/dev/null
    fi
    gcloud iam service-accounts add-iam-policy-binding "${FTL_SA_EMAIL}" \
        --project="${GCP_PROJECT_ID}" \
        --role="${REQUIRED_WIF_ROLE}" \
        --member="${WIF_PRINCIPAL_SET}" >/dev/null

    WIF_PROVIDER_RESOURCE_NAME="$(gcloud iam workload-identity-pools providers describe "${WIF_PROVIDER_ID}" \
        --project="${GCP_PROJECT_ID}" \
        --location="global" \
        --workload-identity-pool="${WIF_POOL_ID}" \
        --format='value(name)')"
    if [ -z "${WIF_PROVIDER_RESOURCE_NAME}" ]; then
        echo "provision_physical_device_lab error: failed to resolve WIF provider resource name." >&2
        exit 1
    fi

    echo "5/6 Enforcing main-only deployment branch policy on GitHub environment '${FTL_ENV_NAME}'..."
    "${APPLY_RULESET_SCRIPT}" --repo "${REPO}" --environments-only --environment "${FTL_ENV_NAME}"

    echo "6/6 Writing GitHub environment secrets and variables for '${FTL_ENV_NAME}'..."
    printf '%s' "${WIF_PROVIDER_RESOURCE_NAME}" | gh secret set GCP_WORKLOAD_IDENTITY_PROVIDER \
        --repo "${REPO}" \
        --env "${FTL_ENV_NAME}"
    printf '%s' "${FTL_SA_EMAIL}" | gh secret set GCP_SERVICE_ACCOUNT \
        --repo "${REPO}" \
        --env "${FTL_ENV_NAME}"
    gh variable set GCP_PROJECT_ID \
        --repo "${REPO}" \
        --env "${FTL_ENV_NAME}" \
        --body "${GCP_PROJECT_ID}"
    gh variable set FTL_RESULTS_BUCKET \
        --repo "${REPO}" \
        --env "${FTL_ENV_NAME}" \
        --body "${FTL_RESULTS_BUCKET}"

    echo "Provisioning complete for '${REPO}' environment '${FTL_ENV_NAME}'."
    echo "Next step: run './tools/ci/provision_physical_device_lab.sh --project ${GCP_PROJECT_ID} --repo ${REPO} --bucket ${FTL_RESULTS_BUCKET} --verify' to confirm readiness."
    exit 0
fi

# --verify mode (read-only)
FAILURES=0
check_fail() {
    echo "VERIFY FAIL: $1" >&2
    FAILURES=$((FAILURES + 1))
}

echo "Verifying Physical Device Lab provisioning for repo '${REPO}' (project: '${GCP_PROJECT_ID}', bucket: '${FTL_RESULTS_BUCKET}')..."

ENABLED_APIS="$(gcloud services list --enabled --project="${GCP_PROJECT_ID}" --format='value(config.name)' 2>/dev/null || true)"
if ! API_MSG="$(printf '%s\n' "${ENABLED_APIS}" | python3 -c "${VERIFY_HELPER_PY}" check_apis "${REQUIRED_APIS[@]}")"; then
    check_fail "GCP APIs: ${API_MSG}"
else
    echo "VERIFY PASS: All five required GCP APIs are enabled."
fi

BUCKET_JSON="$(gcloud storage buckets describe "gs://${FTL_RESULTS_BUCKET}" --project="${GCP_PROJECT_ID}" --format=json 2>/dev/null || true)"
if [ -z "${BUCKET_JSON}" ]; then
    check_fail "GCS bucket 'gs://${FTL_RESULTS_BUCKET}' not found."
elif ! BUCKET_MSG="$(printf '%s' "${BUCKET_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_bucket "${LIFECYCLE_DELETE_AGE_DAYS}")"; then
    check_fail "GCS bucket 'gs://${FTL_RESULTS_BUCKET}': ${BUCKET_MSG}"
else
    echo "VERIFY PASS: GCS bucket 'gs://${FTL_RESULTS_BUCKET}' has uniform bucket-level access and ${LIFECYCLE_DELETE_AGE_DAYS}-day Delete lifecycle."
fi

BUCKET_IAM_JSON="$(gcloud storage buckets get-iam-policy "gs://${FTL_RESULTS_BUCKET}" --project="${GCP_PROJECT_ID}" --format=json 2>/dev/null || true)"
if [ -z "${BUCKET_IAM_JSON}" ]; then
    check_fail "Could not read IAM policy for GCS bucket 'gs://${FTL_RESULTS_BUCKET}'."
elif ! BUCKET_IAM_MSG="$(printf '%s' "${BUCKET_IAM_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_iam_binding "${REQUIRED_BUCKET_ROLE}" "serviceAccount:${FTL_SA_EMAIL}")"; then
    check_fail "GCS bucket IAM: ${BUCKET_IAM_MSG}"
else
    echo "VERIFY PASS: GCS bucket grants ${REQUIRED_BUCKET_ROLE} to service account '${FTL_SA_NAME}'."
fi

if ! gcloud iam service-accounts describe "${FTL_SA_EMAIL}" --project="${GCP_PROJECT_ID}" >/dev/null 2>&1; then
    check_fail "Service account '${FTL_SA_NAME}' not found in project '${GCP_PROJECT_ID}'."
else
    echo "VERIFY PASS: Service account '${FTL_SA_NAME}' exists."
fi

PROJECT_IAM_JSON="$(gcloud projects get-iam-policy "${GCP_PROJECT_ID}" --format=json 2>/dev/null || true)"
if [ -z "${PROJECT_IAM_JSON}" ]; then
    check_fail "Could not read project IAM policy for '${GCP_PROJECT_ID}'."
else
    for role in "${REQUIRED_PROJECT_ROLES[@]}"; do
        if ! ROLE_MSG="$(printf '%s' "${PROJECT_IAM_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_iam_binding "${role}" "serviceAccount:${FTL_SA_EMAIL}")"; then
            check_fail "Project IAM (${role}): ${ROLE_MSG}"
        else
            echo "VERIFY PASS: Project IAM grants ${role} to service account '${FTL_SA_NAME}'."
        fi
    done
fi

SA_IAM_JSON="$(gcloud iam service-accounts get-iam-policy "${FTL_SA_EMAIL}" --project="${GCP_PROJECT_ID}" --format=json 2>/dev/null || true)"
if [ -z "${SA_IAM_JSON}" ]; then
    check_fail "Could not read IAM policy for service account '${FTL_SA_NAME}'."
elif ! SA_IAM_MSG="$(printf '%s' "${SA_IAM_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_iam_binding "${REQUIRED_WIF_ROLE}" "${WIF_PRINCIPAL_SET}")"; then
    check_fail "Service account WIF binding: ${SA_IAM_MSG}"
else
    echo "VERIFY PASS: Service account grants ${REQUIRED_WIF_ROLE} to Workload Identity Pool principalSet for '${REPO}'."
fi

WIF_PROVIDER_JSON="$(gcloud iam workload-identity-pools providers describe "${WIF_PROVIDER_ID}" \
    --project="${GCP_PROJECT_ID}" \
    --location="global" \
    --workload-identity-pool="${WIF_POOL_ID}" \
    --format=json 2>/dev/null || true)"
if [ -z "${WIF_PROVIDER_JSON}" ]; then
    check_fail "OIDC Workload Identity Provider '${WIF_PROVIDER_ID}' not found in pool '${WIF_POOL_ID}'."
elif ! WIF_MSG="$(printf '%s' "${WIF_PROVIDER_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_wif_provider "${WIF_ISSUER_URI}" "${WIF_ATTRIBUTE_CONDITION}")"; then
    check_fail "OIDC Workload Identity Provider: ${WIF_MSG}"
else
    echo "VERIFY PASS: OIDC Workload Identity Provider enforces strict repository/ref/environment attribute condition."
fi

GH_SECRETS_JSON="$(gh api "repos/${REPO}/environments/${FTL_ENV_NAME}/secrets" 2>/dev/null || true)"
if [ -z "${GH_SECRETS_JSON}" ]; then
    check_fail "Could not read GitHub environment secrets for '${FTL_ENV_NAME}'."
elif ! GH_SECRETS_MSG="$(printf '%s' "${GH_SECRETS_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_gh_secrets GCP_WORKLOAD_IDENTITY_PROVIDER GCP_SERVICE_ACCOUNT)"; then
    check_fail "GitHub environment secrets: ${GH_SECRETS_MSG}"
else
    echo "VERIFY PASS: GitHub environment secrets GCP_WORKLOAD_IDENTITY_PROVIDER and GCP_SERVICE_ACCOUNT are configured."
fi

GH_VARS_JSON="$(gh api "repos/${REPO}/environments/${FTL_ENV_NAME}/variables" 2>/dev/null || true)"
if [ -z "${GH_VARS_JSON}" ]; then
    check_fail "Could not read GitHub environment variables for '${FTL_ENV_NAME}'."
elif ! GH_VARS_MSG="$(printf '%s' "${GH_VARS_JSON}" | python3 -c "${VERIFY_HELPER_PY}" check_gh_variables "GCP_PROJECT_ID=${GCP_PROJECT_ID}" "FTL_RESULTS_BUCKET=${FTL_RESULTS_BUCKET}")"; then
    check_fail "GitHub environment variables: ${GH_VARS_MSG}"
else
    echo "VERIFY PASS: GitHub environment variables GCP_PROJECT_ID and FTL_RESULTS_BUCKET match expected values."
fi

if ! "${APPLY_RULESET_SCRIPT}" --repo "${REPO}" --environments-only --environment "${FTL_ENV_NAME}" --verify; then
    check_fail "GitHub environment '${FTL_ENV_NAME}' main-only deployment branch policy check failed."
else
    echo "VERIFY PASS: GitHub environment '${FTL_ENV_NAME}' enforces main-only deployment branch policy."
fi

if [ "${FAILURES}" -gt 0 ]; then
    echo "Physical Device Lab verification failed with ${FAILURES} issue(s)." >&2
    exit 1
fi

echo "Physical Device Lab verification passed."
