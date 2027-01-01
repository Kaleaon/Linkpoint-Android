# Cutover Runbook: Replacing GitHub Default Setup with Repository Workflows

## Why administrator action is required

Adding `.github/workflows/codeql.yml` and `.github/workflows/dependency-submission.yml` to `main` **does not** automatically disable GitHub's managed dynamic workflows:

- `dynamic/github-code-scanning/codeql` (CodeQL Default Setup)
- `dynamic/dependency-graph/auto-submission` (Automatic Dependency Submission)

Without an explicit repository-settings cutover by a repository administrator, GitHub continues scheduling those unmanaged `dynamic/*` runs alongside the new repository workflows—recreating runner starvation (previously 914 queued runs and 6/6 runners occupied) and non-main `Linux-jdk21-temurin-gradle-*` cache bloat (previously 4,242 MiB across 9 non-main caches).

## Prerequisites

1. The pull request adding `.github/workflows/codeql.yml` and `.github/workflows/dependency-submission.yml` is merged into `main`.
2. You have **Admin** access to `Kaleaon/Linkpoint-Android` (and an authenticated `gh` CLI session with `repo` / `security_events` / `workflow` scopes for CLI steps).

---

## Quick Start: Single-Command Local Cutover CLI (Recommended)

When GitHub Actions runners are saturated by queued `dynamic/*` runs, run `tools/ci/cutover_default_setup.py` locally with an authenticated administrator `gh` session. It executes outside the starved runner pool, defaults to a read-only `--dry-run`, never cancels workflows outside the `dynamic/` prefix, and prints a pass/fail post-cutover health summary:

```sh
# 1. Read-only preview (default): inspects dynamic workflow states, queued and
#    in-progress dynamic/* runs, and non-main *-temurin-gradle-* cache savings
#    without making any write API calls:
python3 tools/ci/cutover_default_setup.py \
  --repo Kaleaon/Linkpoint-Android \
  --dry-run

# 2. Execute live cutover locally:
#    - Disables CodeQL Default Setup via PATCH (state=not-configured) and verifies it
#    - Checks dynamic/dependency-graph/auto-submission and prints the exact
#      GitHub Settings UI path (Step 2 below) when manual toggling is still needed
#    - Cancels queued and in-progress dynamic/* runs directly via REST API
#    - Invokes tools/ci/prune_actions_caches.py --check-legacy-auto-submission locally
#    - Triggers and verifies codeql.yml and dependency-submission.yml smoke runs on main
#    - Prints a post-cutover health summary (queue depth, cache usage, workflow states)
python3 tools/ci/cutover_default_setup.py \
  --repo Kaleaon/Linkpoint-Android \
  --no-dry-run \
  --trigger-smoke-runs
```

> **Tip:** The CLI is idempotent. If you run it once before toggling **Automatic dependency submission** in GitHub Settings (Step 2), it disables CodeQL Default Setup, drains the queue, prunes non-main `*-temurin-gradle-*` caches, and prompts you (or exits non-zero in `--non-interactive` mode) until the Settings UI toggle is disabled. Re-run with `--no-dry-run --trigger-smoke-runs` afterward to confirm a green `PASS` health summary.

Use the manual step-by-step commands below if you prefer to execute or verify individual steps by hand.

---

## Step 1: Switch Code Scanning from Default Setup to Advanced Setup

Switching from Default Setup to Advanced Setup stops `dynamic/github-code-scanning/codeql` while preserving existing Code Scanning alerts and SARIF ingestion from `.github/workflows/codeql.yml`.

### Option A — GitHub Web UI

1. Open **Settings → Code security → Code scanning → CodeQL analysis** (on older GitHub navigation layouts: **Settings → Code security and analysis → Code scanning → CodeQL analysis**) in `Kaleaon/Linkpoint-Android`.
2. Click the **`...`** menu next to **CodeQL analysis** and select **Switch to advanced** (or **Disable** Default Setup if already prompted).
3. Confirm that Default Setup shows as **Not configured** / **Advanced** and that `.github/workflows/codeql.yml` is listed as the active CodeQL workflow.
4. Set repository variable `CODEQL_ADVANCED_ENABLED=true` (**Settings → Secrets and variables → Actions → Variables**) to enable automatic `pull_request`, `merge_group`, and weekly `schedule` runs of `.github/workflows/codeql.yml` (manual `workflow_dispatch` runs are always available).

### Option B — GitHub REST API (`gh api`)

```sh
# Disable CodeQL Default Setup (switches repository to Advanced Setup):
gh api \
  --method PATCH \
  -H "Accept: application/vnd.github+json" \
  repos/Kaleaon/Linkpoint-Android/code-scanning/default-setup \
  -f state=not-configured

# Verify state is now "not-configured":
gh api \
  -H "Accept: application/vnd.github+json" \
  repos/Kaleaon/Linkpoint-Android/code-scanning/default-setup \
  --jq '{state, updated_at, languages}'
```

---

## Step 2: Disable Automatic Dependency Submission

Disabling Automatic Dependency Submission stops `dynamic/dependency-graph/auto-submission` while keeping the Dependency Graph and Dependabot alerts fed by `.github/workflows/dependency-submission.yml`.

> **Note:** GitHub does not currently expose a separate public REST endpoint to toggle **Automatic dependency submission** independently of the web UI, so this toggle must be changed in GitHub Settings.

1. Open **Settings → Code security → Dependency graph → Automatic dependency submission** (on older GitHub navigation layouts: **Settings → Code security and analysis → Dependency graph → Automatic dependency submission**) in `Kaleaon/Linkpoint-Android`.
2. Click **Disable** next to **Automatic dependency submission**.
3. Keep **Dependency graph** and **Dependabot alerts / security updates** **Enabled** so snapshots uploaded by `.github/workflows/dependency-submission.yml` continue powering vulnerability alerts.

---

## Step 3: Drain Stale Queued and In-Progress `dynamic/*` Runs

After toggling both settings off, existing queued and in-progress `dynamic/*` runs remain in the Actions queue until cancelled. Drain them immediately so `ci.yml`, `pr-audit.yml`, `prune-actions-caches.yml`, `publish.yml`, and `branch-hygiene.yml` recover right away.

### Option A — Local Queue-Drain CLI (`tools/ci/drain_dynamic_runs.py`, Recommended When Queue Is Saturated)

When the GitHub Actions queue is saturated, **run `tools/ci/drain_dynamic_runs.py` locally with an authenticated `gh` CLI session** instead of dispatching `.github/workflows/drain-dynamic-runs.yml`, because `workflow_dispatch` runs of `.github/workflows/drain-dynamic-runs.yml` also wait in the Actions queue behind pending runs. The script strictly filters to `dynamic/*` paths (never cancelling repository workflows under `.github/workflows/`), defaults to `--dry-run` and `--no-include-in-progress`, and accepts `--include-in-progress` to cancel both `queued` and `in_progress` `dynamic/*` runs in one command:

```sh
# 1. Read-only preview (default --dry-run) of all queued and in-progress dynamic/* runs:
python3 tools/ci/drain_dynamic_runs.py \
  --repo Kaleaon/Linkpoint-Android \
  --min-queued-threshold 0 \
  --include-in-progress

# 2. Execute live cancellation for all queued and in-progress dynamic/* runs:
python3 tools/ci/drain_dynamic_runs.py \
  --repo Kaleaon/Linkpoint-Android \
  --min-queued-threshold 0 \
  --include-in-progress \
  --no-dry-run
```

- Optional: pass `--workflow-path dynamic/dependency-graph/auto-submission` or `--workflow-path dynamic/github-code-scanning/codeql` to target a single dynamic workflow.
- Omit `--include-in-progress` (or pass `--no-include-in-progress`) to inspect/cancel only `queued` `dynamic/*` runs.

### Option B — Scheduled & Manual Queue-Drain Workflow (`.github/workflows/drain-dynamic-runs.yml`)

When runners are available (or for ongoing background queue protection), use `.github/workflows/drain-dynamic-runs.yml` (backed by `tools/ci/drain_dynamic_runs.py`). It runs hourly at `:05` (`5 * * * *`) on `refs/heads/main` (staggered away from `:00`/`:30` peaks and `.github/workflows/pr-audit.yml` at `25 * * * *`, unless repository variable `AUTO_DRAIN_DYNAMIC_RUNS` is set to `false`) in live mode (`--no-dry-run`) to cancel **only** `queued` `dynamic/*` runs whenever depth exceeds `10` (never cancelling `in_progress` runs on schedule). Scheduled runs of both `.github/workflows/drain-dynamic-runs.yml` and `.github/workflows/pr-audit.yml` use unique per-run concurrency groups (`drain-dynamic-runs-schedule-<run_id>` / `pr-audit-schedule-<run_id>`) paired with an in-job single-flight guard (`tools/ci/guard_scheduled_run.py`) so queued cron ticks never cancel each other while waiting in a saturated queue; once a runner starts a scheduled run, it exits cleanly if an older scheduled run is already `in_progress`, or cancels redundant newer `queued` scheduled ticks of its own workflow before executing (failing open on transient API errors). For manual `workflow_dispatch`, it defaults to `dry_run: true` and `include_in_progress: false`, and cancels **only** `queued` runs (or both `queued` and `in_progress` runs when `include_in_progress: true`) whose path starts with `dynamic/` (never cancelling repository workflows under `.github/workflows/`):

1. **Preview matching `dynamic/*` run IDs (`dry_run: true`):**
   - **GitHub Web UI:** Open **Actions → Drain Dynamic Workflow Runs → Run workflow** on `main`, leave `dry_run` checked (`true`), set `min_queued_threshold` to `0` (to preview all matching `dynamic/*` runs) or keep `10`, optionally check `include_in_progress` (`true`) to include running `dynamic/*` jobs, and click **Run workflow**. Inspect `GITHUB_STEP_SUMMARY` for the run-ID preview.
   - **GitHub CLI (`gh`):**
     ```sh
     gh workflow run drain-dynamic-runs.yml \
       --repo Kaleaon/Linkpoint-Android \
       --ref main \
       -f dry_run=true \
       -f min_queued_threshold=0 \
       -f include_in_progress=true
     ```
2. **Execute queue cancellation (`dry_run: false`):**
   - **GitHub Web UI:** Re-run **Actions → Drain Dynamic Workflow Runs → Run workflow** on `main`, uncheck `dry_run` (`false`), set `min_queued_threshold` to `0` (or your desired minimum threshold), check `include_in_progress` (`true`) to drain both queued and in-progress `dynamic/*` runs in one workflow invocation, and click **Run workflow**.
   - **GitHub CLI (`gh`):**
     ```sh
     gh workflow run drain-dynamic-runs.yml \
       --repo Kaleaon/Linkpoint-Android \
       --ref main \
       -f dry_run=false \
       -f min_queued_threshold=0 \
       -f include_in_progress=true
     ```
   - Optional: pass `-f workflow_path=dynamic/dependency-graph/auto-submission` or `-f workflow_path=dynamic/github-code-scanning/codeql` to target a single dynamic workflow.

### Option C — Direct GitHub CLI (`gh api`) Fallback (Queued & In-Progress)

```sh
# 1. Inspect current queued and in-progress dynamic runs (read-only preview):
for status in queued in_progress; do
  echo "=== ${status} dynamic/* runs ==="
  gh api --paginate \
    "repos/Kaleaon/Linkpoint-Android/actions/runs?status=${status}&per_page=100" \
    --jq '.workflow_runs[] | select(.path | startswith("dynamic/")) | [.id, .status, .path, .head_branch, .created_at] | @tsv'
done

# 2. Cancel all queued and in-progress dynamic/* runs:
for status in queued in_progress; do
  gh api --paginate \
    "repos/Kaleaon/Linkpoint-Android/actions/runs?status=${status}&per_page=100" \
    --jq '.workflow_runs[] | select(.path | startswith("dynamic/")) | .id' \
  | while read -r run_id; do
      [ -z "${run_id}" ] && continue
      echo "Cancelling dynamic run ${run_id} (${status})..."
      gh api --method POST "repos/Kaleaon/Linkpoint-Android/actions/runs/${run_id}/cancel" >/dev/null || true
    done
done
```

---

## Step 4: Prune Stale Non-Main `*-temurin-gradle-*` Caches & Run the Drift Check

`tools/ci/prune_actions_caches.py` enforces the 7,168 MiB cache budget, deletes non-main `*-temurin-gradle-*` caches created by `dynamic/dependency-graph/auto-submission`, and supports an automated drift check (`--check-legacy-auto-submission`, `--fail-on-legacy-auto-submission`, and `--non-main-temurin-drift-mib`, default `512` MiB). Cache pruning always executes first so active drift never blocks emergency cache cleanup. Trigger it once the queue drains (or run it locally):

```sh
# Option A: Dispatch the repository cache-pruning workflow on main:
gh workflow run prune-actions-caches.yml --repo Kaleaon/Linkpoint-Android --ref main -f dry_run=false

# Option B: Preview pruning and drift status locally (warn-only, no deletions):
python3 tools/ci/prune_actions_caches.py --repo Kaleaon/Linkpoint-Android --dry-run --check-legacy-auto-submission

# Option C: Prune locally and fail if dynamic/dependency-graph/auto-submission is still active
# or pruned non-main-temurin-gradle caches exceed the MiB threshold:
python3 tools/ci/prune_actions_caches.py --repo Kaleaon/Linkpoint-Android --check-legacy-auto-submission --fail-on-legacy-auto-submission
```

---

## Step 5: Verify Both Replacement Workflows & Post-Cutover Telemetry

1. **Smoke-test both new workflows on `main`:**

   ```sh
   gh workflow run codeql.yml --repo Kaleaon/Linkpoint-Android --ref main
   gh workflow run dependency-submission.yml --repo Kaleaon/Linkpoint-Android --ref main
   ```

   Confirm:
   - `CodeQL` completes across `java-kotlin`, `python`, and `actions` and uploads SARIF under **Security → Code scanning**.
   - `Dependency Submission` completes and updates **Insights → Dependency graph**.

2. **Confirm zero active or queued `dynamic/*` runs:**

   ```sh
   gh api --paginate "repos/Kaleaon/Linkpoint-Android/actions/runs?status=queued&per_page=100" \
     --jq '[.workflow_runs[] | select(.path | startswith("dynamic/"))] | length'
   gh api --paginate "repos/Kaleaon/Linkpoint-Android/actions/runs?status=in_progress&per_page=100" \
     --jq '[.workflow_runs[] | select(.path | startswith("dynamic/"))] | length'
   ```

   Both commands should return `0`.

3. **Confirm queue health and cache budget:**

   ```sh
   # Total queued workflow runs (target: < 20 during normal merge bursts):
   gh api "repos/Kaleaon/Linkpoint-Android/actions/runs?status=queued&per_page=1" --jq '.total_count'

   # Actions cache usage (target: < 7,168 MiB total, 0 MiB non-main *-temurin-gradle-*):
   gh api "repos/Kaleaon/Linkpoint-Android/actions/cache/usage" --jq '{active_caches_count, active_caches_size_mib: ((.active_caches_size_in_bytes / 1048576) | floor)}'
   ```

4. **Confirm core & scheduled workflows are completing (including dual-workflow & queue-saturation telemetry):**
   - `.github/workflows/ci.yml` completes on `main` pushes and ready pull requests instead of cancelling in a backlog.
   - `.github/workflows/pr-audit.yml`, `.github/workflows/prune-actions-caches.yml`, `.github/workflows/publish.yml`, and `.github/workflows/branch-hygiene.yml` start within 15 minutes of schedule.
   - `.github/workflows/prune-actions-caches.yml` always passes `--check-legacy-auto-submission` to prune stale caches first and report drift in `GITHUB_STEP_SUMMARY`, exiting green by default while Default Setup cutover is pending. After cutover completes, optionally set repository variable `STRICT_LEGACY_DRIFT_CHECK=true` so scheduled runs also pass `--fail-on-legacy-auto-submission` and fail if either Default Setup workflow is ever re-enabled.
   - `.github/workflows/pr-audit.yml` reports `OK` in its **Actions Queue Health (`dynamic/*` Workflows)** `GITHUB_STEP_SUMMARY` section (and surfaces a non-blocking `WARNING` banner linking back to this runbook whenever queued `dynamic/*` runs exceed the warning threshold, default `10`).

5. **Post-Cutover Verification Gate (Required Before Resolving Cutover Issues):**
   Do **not** mark any Default Setup cutover issue or insight resolved after merging workflow PRs until the live post-cutover verification check passes on `main`:

   ```sh
   gh workflow run codeql.yml \
     --repo Kaleaon/Linkpoint-Android \
     --ref main \
     -f verify_post_cutover=true
   ```

   `check-default-setup` (with `verify_post_cutover: true`) fails closed unless **all four** live checks pass:
   - **CodeQL Default Setup not configured** (`GET repos/Kaleaon/Linkpoint-Android/code-scanning/default-setup` reports `state: not-configured`). Note: the `dynamic/github-code-scanning/codeql` and `dynamic/dependency-graph/auto-submission` workflow listings can remain `state: active` after both settings are disabled (verified live 2027-01-01, with no dynamic runs since 2026-12-31), so the listing state alone is not the gate; zero queued/in-progress dynamic runs below is the run-level signal.
   - **Zero queued and zero in-progress `dynamic/*` workflow runs**.
   - **GitHub Actions cache usage strictly below `7,168 MiB`** (with `0 MiB` in non-main `*-temurin-gradle-*` caches).
   - **Passing smoke runs** of both `.github/workflows/codeql.yml` and `.github/workflows/dependency-submission.yml` on `main`.

---

## Rollback

If an unexpected issue requires temporarily reverting to GitHub Default Setup:

1. Disable `.github/workflows/codeql.yml` and/or `.github/workflows/dependency-submission.yml` in the **Actions** tab (or revert the PR on `main`).
2. Re-enable **CodeQL Default Setup** and/or **Automatic dependency submission** under **Settings → Code security**.

