# Physical Device Lab Provisioning & Baseline Calibration Runbook

This runbook explains how to provision Google Cloud Workload Identity Federation (OIDC) for `.github/workflows/physical-device-lab.yml`, run calibrated physical ARM64 Firebase Test Lab (FTL) suites, and promote measured baselines via `.github/workflows/promote-device-baselines.yml`.

## Overview & Preflight Behavior

`.github/workflows/physical-device-lab.yml` runs four times weekly (`Sun/Mon/Wed/Fri` at `07:00 UTC`) on `refs/heads/main` (plus weekly ART baseline profile capture on Sundays UTC) and on manual `workflow_dispatch` from `refs/heads/main`.

- **Permission isolation**: Top-level, `ftl-preflight`, APK build (`build-*`), and reporting (`report-*`) jobs hold only `contents: read`. Only the checkout-free FTL dispatch jobs (`ftl-instrumentation`, `ftl-macrobenchmark`, `ftl-baseline-profile`) request `id-token: write` inside the `physical-device-lab` GitHub environment on `refs/heads/main`.
- **Preflight gating (`ftl-preflight`)**:
  - Checks whether `secrets.GCP_WORKLOAD_IDENTITY_PROVIDER`, `secrets.GCP_SERVICE_ACCOUNT`, `vars/secrets.GCP_PROJECT_ID`, and `vars/secrets.FTL_RESULTS_BUCKET` are present without printing any values, publishes a Markdown status table (including the exact provisioning commands) in the job summary, and outputs `ftl_configured=true|false`.
  - On **`schedule`** runs when `ftl_configured == false`: emits a warning annotation and cleanly skips **both** APK build jobs (`build-instrumentation-apks`, `build-benchmark-apks`) and all three FTL dispatch jobs (`ftl-instrumentation`, `ftl-macrobenchmark`, `ftl-baseline-profile`), avoiding wasted ARM64 build runner minutes.
  - On **`workflow_dispatch`** runs when `ftl_configured == false`:
    - By default (`build_only_if_unconfigured=false`), fails fast in `ftl-preflight` so operators get immediate remediation feedback before APK builds start.
    - When explicitly dispatched with `build_only_if_unconfigured=true`, emits a warning and runs `build-instrumentation-apks` and `build-benchmark-apks` to verify ARM64 APK assembly while keeping `ftl-instrumentation`, `ftl-macrobenchmark`, and `ftl-baseline-profile` skipped.

## 1. Automated Provisioning (Recommended)

Use the idempotent provisioning script `tools/ci/provision_physical_device_lab.sh` to configure GCP APIs, the GCS results bucket (with uniform bucket-level access and a 30-day object lifecycle deletion rule), the least-privilege `github-ftl-lab` service account, the OIDC Workload Identity Pool & Provider restricted to `Kaleaon/Linkpoint-Android`, `refs/heads/main`, and `physical-device-lab`, the four GitHub environment settings, and the `main`-only deployment branch policy in one pass:

```bash
# 1. Preview every planned command offline without modifying GCP or GitHub state
./tools/ci/provision_physical_device_lab.sh --project <GCP_PROJECT_ID> --dry-run

# 2. Provision GCP Workload Identity Federation, GCS bucket, and GitHub environment settings
./tools/ci/provision_physical_device_lab.sh --project <GCP_PROJECT_ID>

# 3. Verify all five GCP APIs, bucket IAM/lifecycle, OIDC condition, GitHub settings, and main-only policy
./tools/ci/provision_physical_device_lab.sh --project <GCP_PROJECT_ID> --verify
```

Supported flags:
- `--project <GCP_PROJECT_ID>`: Google Cloud project ID (required for apply and `--verify`; optional in `--dry-run`).
- `--repo <owner/repo>`: Target GitHub repository (defaults to `Kaleaon/Linkpoint-Android`).
- `--bucket <bucket-name>`: Optional GCS results bucket name without `gs://` prefix (defaults to `linkpoint-ftl-results-<GCP_PROJECT_NUMBER>`).
- `--dry-run`: Preview planned commands without modifying GCP or GitHub state.
- `--verify`: Read-only verification of GCP and GitHub provisioning state.

> **Security note:** `tools/ci/provision_physical_device_lab.sh` never prints secret values or OIDC tokens and invokes `tools/ci/apply_main_ruleset.sh --environments-only --environment physical-device-lab` so repository branch protection rulesets remain untouched.

## 2. Manual Reference: Google Cloud IAM & Workload Identity Federation Setup

Replace the placeholder variables below with your GCP project values before running the commands.

```bash
export GCP_PROJECT_ID="your-gcp-project-id"
export GCP_PROJECT_NUMBER="$(gcloud projects describe "${GCP_PROJECT_ID}" --format='value(projectNumber)')"
export FTL_RESULTS_BUCKET="linkpoint-ftl-results-${GCP_PROJECT_NUMBER}"
export FTL_SA_NAME="github-ftl-lab"
export FTL_SA_EMAIL="${FTL_SA_NAME}@${GCP_PROJECT_ID}.iam.gserviceaccount.com"
export WIF_POOL_ID="github-actions-pool"
export WIF_PROVIDER_ID="github-actions-oidc"
export GITHUB_REPO="Kaleaon/Linkpoint-Android"
```

### 1.1 Enable Required Google Cloud APIs

```bash
gcloud services enable \
  iam.googleapis.com \
  iamcredentials.googleapis.com \
  testing.googleapis.com \
  toolresults.googleapis.com \
  storage.googleapis.com \
  --project="${GCP_PROJECT_ID}"
```

### 1.2 Create the Firebase Test Lab Results Bucket

```bash
gcloud storage buckets create "gs://${FTL_RESULTS_BUCKET}" \
  --project="${GCP_PROJECT_ID}" \
  --location="us-central1" \
  --uniform-bucket-level-access
```

*(Optional)* Add a 30-day object lifecycle deletion rule to bound GCS storage costs.

### 1.3 Create a Dedicated Least-Privilege Service Account

```bash
gcloud iam service-accounts create "${FTL_SA_NAME}" \
  --project="${GCP_PROJECT_ID}" \
  --display-name="GitHub Actions Physical Device Lab (FTL)"

# Allow invoking Firebase Test Lab / Tool Results and billing project quota.
gcloud projects add-iam-policy-binding "${GCP_PROJECT_ID}" \
  --member="serviceAccount:${FTL_SA_EMAIL}" \
  --role="roles/cloudtestservice.testAdmin"

gcloud projects add-iam-policy-binding "${GCP_PROJECT_ID}" \
  --member="serviceAccount:${FTL_SA_EMAIL}" \
  --role="roles/serviceusage.serviceUsageConsumer"

# Scope GCS object read/write access strictly to the dedicated FTL results bucket.
gcloud storage buckets add-iam-policy-binding "gs://${FTL_RESULTS_BUCKET}" \
  --member="serviceAccount:${FTL_SA_EMAIL}" \
  --role="roles/storage.objectAdmin"
```

### 1.4 Configure the OIDC Workload Identity Pool & Provider

Restrict token exchange strictly to `Kaleaon/Linkpoint-Android`, `refs/heads/main`, and the `physical-device-lab` environment:

```bash
gcloud iam workload-identity-pools create "${WIF_POOL_ID}" \
  --project="${GCP_PROJECT_ID}" \
  --location="global" \
  --display-name="GitHub Actions Pool"

gcloud iam workload-identity-pools providers create-oidc "${WIF_PROVIDER_ID}" \
  --project="${GCP_PROJECT_ID}" \
  --location="global" \
  --workload-identity-pool="${WIF_POOL_ID}" \
  --display-name="GitHub Actions OIDC" \
  --issuer-uri="https://token.actions.githubusercontent.com" \
  --attribute-mapping="google.subject=assertion.sub,attribute.repository=assertion.repository,attribute.ref=assertion.ref,attribute.environment=assertion.environment" \
  --attribute-condition="assertion.repository == '${GITHUB_REPO}' && assertion.ref == 'refs/heads/main' && assertion.environment == 'physical-device-lab'"

gcloud iam service-accounts add-iam-policy-binding "${FTL_SA_EMAIL}" \
  --project="${GCP_PROJECT_ID}" \
  --role="roles/iam.workloadIdentityUser" \
  --member="principalSet://iam.googleapis.com/projects/${GCP_PROJECT_NUMBER}/locations/global/workloadIdentityPools/${WIF_POOL_ID}/attribute.repository/${GITHUB_REPO}"
```

Retrieve the exact `GCP_WORKLOAD_IDENTITY_PROVIDER` resource name (expected format: `projects/<PROJECT_NUMBER>/locations/global/workloadIdentityPools/<POOL_ID>/providers/<PROVIDER_ID>`):

```bash
gcloud iam workload-identity-pools providers describe "${WIF_PROVIDER_ID}" \
  --project="${GCP_PROJECT_ID}" \
  --location="global" \
  --workload-identity-pool="${WIF_POOL_ID}" \
  --format="value(name)"
```

## 3. Manual Reference: Configure the GitHub `physical-device-lab` Environment

In GitHub (**Settings → Environments → `physical-device-lab`**):

1. Restrict deployment branches to **`main`** only (`custom_branch_policies: true`, `protected_branches: false`, allowed branch: `main`). You can apply and verify this environment policy locally with repository administrator credentials without touching branch protection rulesets:

   ```bash
   ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --environments-only --environment physical-device-lab
   ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --environments-only --environment physical-device-lab --verify
   ```

   Scheduled and manual read-only drift checks run via `.github/workflows/environment-policy-drift-check.yml`.

2. Configure the four required settings:

| Name | Type | Required | Description |
| --- | --- | --- | --- |
| `GCP_WORKLOAD_IDENTITY_PROVIDER` | Secret | Yes | Full provider resource name (`projects/<PROJECT_NUMBER>/locations/global/workloadIdentityPools/<POOL_ID>/providers/<PROVIDER_ID>`). |
| `GCP_SERVICE_ACCOUNT` | Secret | Yes | Dedicated service account email (`github-ftl-lab@<GCP_PROJECT_ID>.iam.gserviceaccount.com`). |
| `GCP_PROJECT_ID` | Variable (or Secret) | Yes | Google Cloud project ID hosting Firebase Test Lab. |
| `FTL_RESULTS_BUCKET` | Variable (or Secret) | Yes | GCS bucket name **without** the `gs://` prefix. |
| `FTL_DEVICE_MODEL` | Variable | Optional | Default FTL physical ARM64 device model (defaults to `panther`, Pixel 7). |
| `FTL_DEVICE_OS_VERSION` | Variable | Optional | Default Android API level (defaults to `34`). |

## 4. Dispatch a Calibration Run (`refresh_baselines=true`)

After `./tools/ci/provision_physical_device_lab.sh --project <GCP_PROJECT_ID> --verify` passes, trigger `.github/workflows/physical-device-lab.yml` on `main` in calibration mode to capture empirical ARM64 baselines without failing on uncalibrated baseline deltas:

```bash
gh workflow run physical-device-lab.yml \
  --repo Kaleaon/Linkpoint-Android \
  --ref main \
  -f suite=all \
  -f backend=all \
  -f workload=all \
  -f device_model=panther \
  -f device_os_version=34 \
  -f device_timeout=20m \
  -f refresh_baselines=true \
  -f min_samples=5
```

When the run succeeds, confirm the following validated candidate artifacts were uploaded:
- `physical-lab-macrobenchmark-reports-<attempt>` containing `macrobenchmark_baseline_physical_candidate.json`
- `physical-lab-instrumentation-reports-<attempt>` containing `pss_soak_baseline_physical_candidate.json` and `thermal_stability_baseline_physical_candidate.json`
- `physical-lab-baseline-profile-candidate-<attempt>` containing trace-captured `baseline-prof.txt` (and optional `startup-prof.txt`)

> **Important:** Never commit synthetic or hand-edited physical baseline JSON files. All promoted physical baselines must originate from a successful `physical-device-lab.yml` run on `main`.

## 5. Promote Physical Baselines

Run `.github/workflows/promote-device-baselines.yml` with `scope=physical-and-profile` to promote physical macrobenchmark, PSS soak, thermal stability, and trace-captured ART baseline/startup profiles atomically from a single calibration run (or `scope=physical` when `ftl-baseline-profile` did not run, or `scope=physical-profile` to promote only the hardware-captured ART profiles; optionally pass `physical_lab_run_id` and/or `dry_run=true` first):

```bash
gh workflow run promote-device-baselines.yml \
  --repo Kaleaon/Linkpoint-Android \
  --ref main \
  -f scope=physical-and-profile \
  -f physical_lab_run_id=<PHYSICAL_LAB_RUN_ID> \
  -f dry_run=false
```

`tools/ci/promote_device_baselines.py` validates every physical candidate artifact in the selected scope atomically, stages them into the repository, flips the corresponding one-way CI ratchets, and opens a pull request for review.

## 6. Post-Promotion Verification Checks

After the promotion pull request is opened (and again after it merges to `main`), verify:

1. **Macrobenchmark provenance** (`tools/ci/macrobenchmark_baseline_physical.json`):
   - `commit.workflow` and `commit.runId` (and `commit.benchmarksSha256`) are populated from the `physical-device-lab.yml` run, and `renderer*` trace baselines are present.
2. **Instrumentation baselines** (`tools/ci/pss_soak_baseline_physical.json` and `tools/ci/thermal_stability_baseline_physical.json`):
   - Both files exist and record non-empty `provenance.workflow` and `provenance.runId`.
3. **One-way ratchet activated** (`tools/ci/device_baseline_ratchet.json`):
   - `"physicalMacrobenchmarkFailOnNew"` is `true`.
4. **Strict repository guardrails active** (`tools/ci/check_repo_guardrails.sh`):
   - `PHYSICAL_MACROBENCHMARK_STRICT`, `PHYSICAL_PSS_SOAK_STRICT`, and `PHYSICAL_THERMAL_STABILITY_STRICT` are set to `1`.
   - Running `./tools/ci/check_repo_guardrails.sh` passes locally and in CI with strict physical validation enabled.
