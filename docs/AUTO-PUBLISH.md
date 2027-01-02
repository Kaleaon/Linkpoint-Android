# Automatic publishing & CI

Linkpoint-Android verifies every pull request and publishes releases automatically from `main`. There is no manual release step.

## Continuous integration (`.github/workflows/ci.yml`)

Every `pull_request`, `merge_group` (GitHub Merge Queue), periodic `schedule` on `main` (`30 */2 * * *`, every 2 hours offset from `publish.yml`), and manual `workflow_dispatch` delegates to `.github/workflows/reusable-verify.yml`, running a 16-job staged verification workflow path-gated by `detect-changes` with `repo-guardrails` running in parallel and enforced by `verify-gate` (`verify / Verify Gate`). Every `push` to `main` runs the fast `main-static-guardrails` job (`./tools/ci/check_repo_guardrails.sh`, `< 10` minutes, ref-scoped non-cancelling concurrency) without launching per-push APK builds, eliminating rapid-merge cancellation storms on `main`. Scheduled `main` runs first execute a lightweight `scheduled-main-check` job (job-scoped `actions: read`, keeping top-level `ci.yml` permissions strictly `contents: read`) that skips `verify` when `HEAD_SHA` already has a completed green `ci.yml` run with `verify / Verify Gate=success` or when only Markdown/`docs/**` changed since the last completed green `ci.yml` verify run. Concurrency cancellation (`cancel-in-progress`) applies only to `pull_request` and `merge_group` runs (`${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}`), while scheduled `main` and `workflow_dispatch` runs finish without cancellation so active `main` verification completes and writes all canonical caches. `detect-changes` inspects changed files against the PR/merge-queue base: if a pull request touches only `**.md` or `docs/**`, JDK, Android SDK, and Gradle jobs are skipped so `verify / Verify Gate` still concludes with `success` immediately.

1. **Preflight (`detect-changes`, `repo-guardrails`)** — `detect-changes` classifies changed paths to gate downstream jobs, while `repo-guardrails` runs `./tools/ci/check_repo_guardrails.sh` unconditionally in parallel with downstream verification and is enforced by `verify-gate` (`verify / Verify Gate`).
2. **Lightweight & JVM (`needs: [detect-changes]`)** — `ci-helper-tests` (`verify / CI & OpenSim Helper Unit Tests`) runs `python3 tools/ci/run_helper_tests.py`, and `core-and-mockgrid` (`verify / Core & MockGrid JVM Tests`) runs purely on JDK 21 (`-Plinkpoint.jvmOnly=true`) with `spotlessCheck` (ratcheted against the PR/merge-queue/push base on `pull_request`, `merge_group`, and `push` events, or unratcheted via `-PspotlessRatchetFrom=none` on formatter config changes, `schedule`, and `workflow_dispatch`), `:build-logic:test`, `:wear-contract:test`, `:core:test`, `:core:settingsTest`, `:core:compileBenchmarkTestKotlin`, `:core:compileLiveTestKotlin`, `:mockgrid:test`, and (when `verify_mockgrid_oar` is enabled) `:mockgrid:runOar`.
3. **Stage 1 warm-up & Wear OS (`needs: [detect-changes]`)** — `app-compile-debug` (`verify / Android App Debug Compile Warm-Up`) compiles `:viewer-contracts`, `:world`, `:viewer-data`, `:media-audio`, `:viewer-host`, `:viewer-theme`, `:viewer-ui-state`, `:viewer-ui-components`, `:viewer-host-ui`, `:feature-build-studio`, `:feature-settings`, `:feature-inventory`, `:feature-social`, `:feature-world-tools`, `:compose-test-support`, and `:app` debug Kotlin sources to warm the Gradle cache, while `wear-test-and-lint` (`verify / Wear OS Unit Tests & Lint`) runs Wear OS unit tests, AAR metadata checks, lint, and release assembly.
4. **Stage 1b parallel Android verification, release lint, & build (`needs: [detect-changes, app-compile-debug]`)** — runs in parallel once `app-compile-debug` warms caches:
   - `app-checks` (`verify / Android App Checks & Library Unit Tests`) — compiles and checks Filament `.filamat` freshness, then runs `:app:testNativeTexcomp`, `:app:testNativeOcclusion`, `:app:testNativeJ2k`, `:app:testNativeVorbis`, library unit tests (`:viewer-contracts:testDebugUnitTest`, `:world:testDebugUnitTest`, `:viewer-data:testDebugUnitTest`, `:media-audio:testDebugUnitTest`, `:viewer-host:testDebugUnitTest`, `:viewer-theme:testDebugUnitTest`, `:viewer-ui-state:testDebugUnitTest`, `:viewer-ui-components:testDebugUnitTest`, `:viewer-host-ui:testDebugUnitTest`, `:feature-build-studio:testDebugUnitTest`, `:feature-settings:testDebugUnitTest`, `:feature-inventory:testDebugUnitTest`, `:feature-social:testDebugUnitTest`, `:feature-world-tools:testDebugUnitTest`), `:app:compileDebugAndroidTestKotlin`, `:app:checkDebugAarMetadata`, and `:app:mergeDexBenchmark`.
   - `app-unit-tests` (`verify / Android App Unit Tests (Shard 0..3/4)`) — runs `:app:testDebugUnitTest` across 4 parallel matrix shards (`-Plinkpoint.testShardIndex=0..3 -Plinkpoint.testShardCount=4`).
   - `app-roborazzi` (`verify / Android App Roborazzi Snapshots`) — runs `:app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true` in isolation so visual snapshot verification skips unrelated unit tests.
   - `app-lint-debug` (`verify / Android App Debug Lint`) — runs `:app:lintDebug` independently of unit test failures.
   - `lib-lint-debug` (`verify / Android Library Debug Lint`) — runs `:viewer-contracts:lintDebug`, `:world:lintDebug`, `:viewer-data:lintDebug`, `:media-audio:lintDebug`, `:viewer-host:lintDebug`, `:viewer-theme:lintDebug`, and `:viewer-ui-state:lintDebug`, `:viewer-ui-components:lintDebug`, `:viewer-host-ui:lintDebug`, `:feature-build-studio:lintDebug`, `:feature-settings:lintDebug`, `:feature-inventory:lintDebug`, `:feature-social:lintDebug`, `:feature-world-tools:lintDebug` in parallel with `app-lint-debug` independently of unit test failures.
   - `app-build` (`verify / Android App Debug & Release APKs`, non-PR via `assemble_apks`) — runs `./gradlew :app:checkReleaseAarMetadata :app:assembleRelease -x lintVitalRelease --dependency-verification=strict --continue --build-cache --no-daemon`, then verifies the unminified universal ARM (`arm64-v8a`, `armeabi-v7a`) release APK against native ABI parity, 16 KB alignment, and the 210 MiB (`220,200,960` bytes) size ceiling via `tools/ci/verify_apk_native_alignment.py`.
   - `app-lint-release` (`verify / Android App Release Lint`, non-PR) — runs `:viewer-contracts:lintRelease`, `:world:lintRelease`, `:viewer-data:lintRelease`, `:media-audio:lintRelease`, `:viewer-host:lintRelease`, `:viewer-theme:lintRelease`, `:viewer-ui-state:lintRelease`, `:viewer-ui-components:lintRelease`, `:viewer-host-ui:lintRelease`, `:feature-build-studio:lintRelease`, `:feature-settings:lintRelease`, `:feature-inventory:lintRelease`, `:feature-social:lintRelease`, `:feature-world-tools:lintRelease`, and `:app:lintRelease` with `-Plinkpoint.maxConcurrentLibraryLintModules=2`.
5. **Stage 2 late-wave fail-fast jobs (gated on the fast wave)**:
   - `app-instrumentation` (`verify / Android App Instrumentation & JNI Tests`) — provisions the Android API 34 ATD system image and runs `./gradlew :app:pixel6Api34AtdDebugAndroidTest -Plinkpoint.debugAbis=x86_64 -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect --dependency-verification=strict --build-cache --no-daemon --stacktrace`.
   - `app-macrobenchmark` (`verify / Android App Macrobenchmarks`) — checks AAR metadata, assembles `:macrobenchmark:assembleBenchmark`, and runs managed-device macrobenchmarks.
   - `import-build-compile` (`verify / Slim Import-Build Compile Check`) — verifies `:app:assembleDebug` on the slim import-build layout.
   - `benchmarks` (`verify / JVM Benchmarks`) — runs JVM and host native benchmarks and compares against `tools/ci/benchmark_baseline.json`.
6. **Aggregate gate (`verify-gate` / `verify / Verify Gate`)** — aggregates `detect-changes`, `repo-guardrails`, and all 16 upstream verification jobs, failing the required status check if `repo-guardrails` or any enabled job does not succeed.

Pull-request runs configure `gradle/actions/setup-gradle@v6.5.0` with `cache-read-only: true`, while non-PR `main` runs write canonical Gradle caches from `app-checks` in `.github/workflows/reusable-verify.yml` (with `cache-cleanup: never`) and from the staggered 4-hour canonical cache warmer `.github/workflows/warm-lint-caches.yml` (`45 1-23/4 * * *`, `cancel-in-progress: false`, `HEAD_SHA` cache-hit skipping), which warms `gradle-home-v2` and `app-debug` (`warm-app-debug`) alongside `app-lint-debug` (`warm-app-lint-debug`) and `lib-lint-debug` (`warm-lib-lint-debug`) on `main` without touching PR cache scopes. Android jobs cache `platforms/android-37.0` + `build-tools/37.0.0` + accepted `licenses` (and `ndk/28.2.13676358` + `cmake/3.22.1` when `include-ndk` is `'true'`) in a user-owned directory (`~/.cache/android-sdk-37`) via `actions/cache@v6` (keys `android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3` and `android-sdk-linux-37.0-37.0.0-v3`), copying cached licenses and symlinking packages into `$ANDROID_HOME` so warm cache hits skip both `sdkmanager --licenses` and package downloads. On failure, JUnit XML and Android Lint reports are uploaded as workflow artifacts.

The `:installGitHooks` task runs automatically on the first local Gradle build (`:app:preBuild`, `:core:compileKotlin`, `:mockgrid:compileKotlin`) whenever `.git` is present and `CI` is unset, configuring `core.hooksPath = .githooks` and ensuring `gradlew` and `.githooks/*` (local pre-commit and pre-push guardrails) are executable. You can also run it manually:

```sh
./gradlew installGitHooks   # or: git config core.hooksPath .githooks
```

## Branch protection ruleset (`.github/rulesets/main-protection.json`) & Merge Queue

Server-side protection for `refs/heads/main` is defined declaratively in `.github/rulesets/main-protection.json` and complements the local `.githooks/pre-push` hook:

- **No direct pushes, force pushes, or deletion** on `refs/heads/main`, enforced for all contributors including repository administrators (`bypass_actors: []`).
- **Pull requests required** before merging to `main`.
- **GitHub Merge Queue (`merge_queue` rule)** declared with `grouping_strategy: "ALLGREEN"`, `merge_method: "MERGE"`, `check_response_timeout_minutes: 150` (covering the 110-minute `verify / Verify Gate` `merge_group` critical path — 15m `preflight` + 90m `app-macrobenchmark` + 5m `verify-gate` — and 60-minute `opensim-live / OpenSim Live Gate` with at least 40 minutes of runner queue headroom), `max_entries_to_build: 5`, `max_entries_to_merge: 5`, `min_entries_to_merge: 1`, and `min_entries_to_merge_wait_minutes: 2` so ready pull requests merge cleanly without manual back-merge commits. Merge queues require an organization-owned repository, so while `Kaleaon/Linkpoint-Android` is personal-account owned, `apply_main_ruleset.sh` strips `merge_queue` from the effective payload/expectation at apply/verify time (GitHub otherwise rejects ruleset creation with HTTP 422); the declarative rule takes effect unchanged if the repository moves to an organization.
- **Strict up-to-date branch checks** (`strict_required_status_checks_policy: true`) paired with path-aware `merge_group` change detection in `.github/workflows/reusable-verify.yml` and `.github/workflows/reusable-opensim-live.yml`.
- **Required status checks** (all from GitHub Actions, each triggered on `pull_request` and `merge_group`):
  - `verify / Verify Gate` (`.github/workflows/ci.yml` → `.github/workflows/reusable-verify.yml` — runs unless cancelled and passes when `preflight` succeeds and every enabled downstream job succeeds while every disabled downstream job is `skipped`)
  - `opensim-live / OpenSim Live Gate` (`.github/workflows/opensim-live.yml` → `.github/workflows/reusable-opensim-live.yml` — skips unrelated `labeled`/`unlabeled` events at the caller job, and passes quickly when `opensim-live` skips UI-only or docs-only PRs)
- **Automatic head-branch deletion** (`delete_branch_on_merge: true`) configured on the repository by `tools/ci/apply_main_ruleset.sh` so GitHub deletes merged pull request branches automatically without extra workflow tokens.

Repository administrators can apply or verify all three declarative rulesets (`.github/rulesets/main-protection.json`, `.github/rulesets/shared-branches-protection.json`, and `.github/rulesets/sync-branches-protection.json`, including `merge_queue`) and `delete_branch_on_merge: true` idempotently with GitHub CLI, or via the administrator-gated manual sync workflow (`.github/workflows/ruleset-sync.yml`):

```sh
./tools/ci/apply_main_ruleset.sh --dry-run                                              # validate full (phase2) payload locally (offline)
./tools/ci/apply_main_ruleset.sh --phase phase1 --dry-run                               # validate phase1 payload locally (offline)
./tools/ci/apply_main_ruleset.sh --sync-branches-only --dry-run                         # validate sync-branches-protection.json only (offline)
./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --sync-branches-only  # protect import-build & tests-only independently (admin)
./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --phase phase1        # Phase 1: block direct pushes/deletion while CI stabilizes (admin)
./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android                       # Phase 2 (default): apply full rulesets + delete_branch_on_merge (admin)
./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --verify              # confirm active rulesets, empty bypass_actors, merge_queue, and delete_branch_on_merge (admin)
./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --verify-effective    # verify effective rules on main, import-build, and tests-only (read-only GITHUB_TOKEN)
```

### Automated live ruleset drift check (`.github/workflows/ruleset-drift-check.yml`)

`.github/workflows/ruleset-drift-check.yml` is the single consolidated ruleset drift workflow and runs on a 6-hour `schedule` (`0 */6 * * *`), on `push` to `main` touching `.github/rulesets/**`, `tools/ci/apply_main_ruleset.sh`, or `.github/workflows/ruleset-drift-check.yml`, and on manual `workflow_dispatch` (with an optional `phase` choice input: `phase1` or `phase2`) with `permissions: contents: read`. It resolves the active rollout phase from `inputs.phase || vars.RULESET_ROLLOUT_PHASE || 'phase2'` (failing closed on any value other than `phase1` or `phase2`), validates declarative rulesets once via `./tools/ci/apply_main_ruleset.sh --phase "${PHASE}" --dry-run`, and runs `./tools/ci/apply_main_ruleset.sh --repo "${GITHUB_REPOSITORY}" --phase "${PHASE}" --verify-effective` with `GITHUB_TOKEN` to query `GET /repos/Kaleaon/Linkpoint-Android/rules/branches/{main,import-build,tests-only}` and `GET /repos/Kaleaon/Linkpoint-Android/environments/production-release{,/deployment-branch-policies}`, emitting a workflow error annotation and step-summary remediation instructions if `refs/heads/main`, `import-build`, or `tests-only` has zero active rulesets, if `deletion`, `non_fast_forward`, `pull_request` (`required_approving_review_count`, `dismiss_stale_reviews_on_push`, `require_code_owner_review`, `require_last_push_approval`, and `required_review_thread_resolution`), `required_status_checks` (`strict_required_status_checks_policy: true` and all required GitHub Actions checks with `integration_id: 15368`, enforced in `phase2`), or `merge_queue` (all seven merge-queue parameters, enforced in `phase2`) diverge from `.github/rulesets/main-protection.json` and `.github/rulesets/sync-branches-protection.json`, or if the `production-release` environment does not enforce a `main`-only custom deployment branch policy (`custom_branch_policies: true`, `protected_branches: false`, and a single `main` branch policy).

- **`vars.RULESET_ROLLOUT_PHASE` (optional repository variable):** Defaults to `phase2` when unset. Set repository variable `RULESET_ROLLOUT_PHASE=phase1` during a staged Phase 1 rollout so scheduled and push drift checks verify Phase 1 instead of failing on deferred `required_status_checks` and `merge_queue` rules, then reset `RULESET_ROLLOUT_PHASE` to `phase2` (or delete the variable) once Phase 2 is live. Any unsupported value fails closed immediately.
- **`--verify-effective` (read-only, always run in CI):** Queries `/repos/<owner>/<repo>/rules/branches/{main,import-build,tests-only}` and `/repos/<owner>/<repo>/environments/production-release{,/deployment-branch-policies}` with `contents: read` (`GITHUB_TOKEN`). It validates `deletion`, `non_fast_forward`, all five `pull_request` review parameters, `required_status_checks` (`phase2`), all seven `merge_queue` parameters (`phase2`), and the `production-release` `main`-only deployment branch policy automatically, but `/rules/branches/*` does not expose `bypass_actors`, shared branch rulesets, or `delete_branch_on_merge`.
- **`--verify` via `RULESET_AUDIT_TOKEN` (full admin audit in CI or manual):** Provision a fine-grained personal access token scoped solely to `Kaleaon/Linkpoint-Android` with Repository permission **Administration: Read-only** (plus **Environments: Read-only** if the repository is private) and store it as the `RULESET_AUDIT_TOKEN` repository secret. When `secrets.RULESET_AUDIT_TOKEN` is configured, `.github/workflows/ruleset-drift-check.yml` runs `./tools/ci/apply_main_ruleset.sh --repo "${GITHUB_REPOSITORY}" --phase "${PHASE}" --verify` using that token (never falling back to `github.token`) on every scheduled, push-to-`main`, and manual run to additionally verify non-zero active branch rulesets, `enforcement: "active"`, `target: "branch"`, `bypass_actors: []`, shared and sync branch rulesets, all `merge_queue` parameters (`phase2`), `delete_branch_on_merge: true`, and the `production-release` environment `main`-only deployment branch policy. When `RULESET_AUDIT_TOKEN` is absent, the workflow skips `--verify` cleanly and writes a notice to `GITHUB_STEP_SUMMARY` explaining that `bypass_actors` and `delete_branch_on_merge` were not checked; administrators can also run `./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --verify` manually with repository administrator `gh` credentials.

### Gated manual ruleset sync & two-phase rollout (`.github/workflows/ruleset-sync.yml`)

Live ruleset updates are never applied automatically on `push` to `main` or on a cron schedule. Instead, `.github/workflows/ruleset-sync.yml` provides a manual `workflow_dispatch`-only workflow with top-level `permissions: contents: read`, restricted to `refs/heads/main`, and gated behind the protected `ruleset-admin` GitHub Environment:

1. **One-time repository-admin bootstrap (`ruleset-admin` environment, secrets, and rollout variable):**
   - Create the `ruleset-admin` environment in repository settings (**Settings → Environments → `ruleset-admin`**).
   - Restrict its **Deployment branches and tags** policy to **Selected branches** → `main` only.
   - Add `@Kaleaon` as a **Required reviewer** so every live apply requires explicit administrator approval before secrets are exposed.
   - Add an environment-scoped secret `RULESET_ADMIN_TOKEN` containing a fine-grained personal access token scoped to `Kaleaon/Linkpoint-Android` with Repository permissions **Administration: Read and write** and **Environments: Read and write** (never expose this token to pull request workflows or automatic push triggers).
   - Add a repository secret `RULESET_AUDIT_TOKEN` containing a separate fine-grained personal access token scoped to `Kaleaon/Linkpoint-Android` with Repository permission **Administration: Read-only** (plus **Environments: Read-only** if the repository is private) so `.github/workflows/ruleset-drift-check.yml` executes full `--verify` checks instead of skipping admin verification.
   - If rolling out in stages, set repository variable `RULESET_ROLLOUT_PHASE=phase1` (**Settings → Secrets and variables → Actions → Variables**) before applying Phase 1 so `ruleset-drift-check.yml` checks Phase 1 until Phase 2 is promoted.
2. **Staged rollout procedure (optional sync-branches-only bootstrap → Phase 1 → Phase 2):**
   - Code-owner review is not required (removed Dec 31, 2026); `.github/CODEOWNERS` is kept for ownership information only. Never add entries to `bypass_actors` in any declarative ruleset file.
   - **Optional Step 0 (`sync_branches_only: true`) — independent sync-branch deletion & force-push protection:**
     - Open **Actions → Ruleset Sync → Run workflow** on `main` with `dry_run: true` and `sync_branches_only: true` to preview `.github/rulesets/sync-branches-protection.json` only, then re-run with `dry_run: false` and `sync_branches_only: true` (and approve `ruleset-admin`) to enforce `deletion` and `non_fast_forward` on `import-build` and `tests-only` without modifying `main`, shared branches, `delete_branch_on_merge`, or `production-release`.
   - **Phase 1 (`phase: phase1`, `sync_branches_only: false`) — immediate direct-push & deletion protection:**
     - Ensure repository variable `RULESET_ROLLOUT_PHASE=phase1` is set so scheduled drift checks match Phase 1.
     - Open **Actions → Ruleset Sync → Run workflow** on `main` with `dry_run: true` and `phase: phase1` to preview payloads without modifying live settings.
     - Re-run with `dry_run: false` and `phase: phase1`, then approve the pending `ruleset-admin` deployment as `@Kaleaon`.
     - This enforces `deletion`, `non_fast_forward`, and `pull_request` on `main`, `non_fast_forward` on shared branches, `deletion` and `non_fast_forward` on `import-build` and `tests-only`, `delete_branch_on_merge=true`, and the `production-release` environment `main`-only deployment branch policy (preserving any existing `reviewers` and `wait_timer`), while deferring `required_status_checks` and `merge_queue` so CI reliability fixes can still merge.
   - **Phase 2 (`phase: phase2`, default) — full enforcement after `Verify Gate` is green:**
     - **Guardrail:** Do not run `phase2` until `verify / Verify Gate` passes on `main`.
     - Dispatch **Actions → Ruleset Sync → Run workflow** on `main` with `dry_run: true` and `phase: phase2` to preview the full payloads, then run with `dry_run: false` and `phase: phase2` and approve the `ruleset-admin` deployment.
     - Reset repository variable `RULESET_ROLLOUT_PHASE` to `phase2` (or delete it to use the `phase2` default).
     - The workflow runs `./tools/ci/apply_main_ruleset.sh --repo "${GITHUB_REPOSITORY}" --phase phase2` and `./tools/ci/apply_main_ruleset.sh --repo "${GITHUB_REPOSITORY}" --phase phase2 --verify` using `RULESET_ADMIN_TOKEN` (with `GITHUB_TOKEN` unset) and prints `Ruleset Sync Applied & Verified (phase2)` in the job summary.
     - Confirm `.github/workflows/ruleset-drift-check.yml` passes both `--verify-effective` and full `--verify` on `main`, `import-build`, `tests-only`, and the `production-release` environment.
3. **Local administrator fallback commands:**
   - If GitHub Actions dispatch is unavailable, a repository administrator authenticated with `gh auth login` can apply and verify locally:
     ```sh
     # Optional sync-branches-only bootstrap:
     ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --sync-branches-only
     ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --sync-branches-only --verify

     # Phase 1 (while CI stabilizes; set vars.RULESET_ROLLOUT_PHASE=phase1):
     ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --phase phase1
     ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --phase phase1 --verify

     # Phase 2 / full enforcement (once Verify Gate passes on main; reset vars.RULESET_ROLLOUT_PHASE=phase2):
     ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android
     ./tools/ci/apply_main_ruleset.sh --repo Kaleaon/Linkpoint-Android --verify
     ```
4. **Secret rotation schedule (`RULESET_ADMIN_TOKEN` and `RULESET_AUDIT_TOKEN`):**
   - Set a **90-day expiration** when issuing both fine-grained personal access tokens and rotate them on a quarterly (every 90 days) schedule before expiry, or immediately upon maintainer offboarding or any suspected credential exposure.
   - Keep `RULESET_ADMIN_TOKEN` (`Administration: Read and write` and `Environments: Read and write`, scoped to the `ruleset-admin` environment) and `RULESET_AUDIT_TOKEN` (`Administration: Read-only`, plus `Environments: Read-only` if private, repository secret) as separate tokens so scheduled drift checks never hold write privileges.
   - After rotating `RULESET_AUDIT_TOKEN`, dispatch `.github/workflows/ruleset-drift-check.yml` manually to confirm `Full Admin Ruleset Verification Passed`. After rotating `RULESET_ADMIN_TOKEN`, verify with a manual `ruleset-sync.yml` run (`dry_run: false`, `phase: phase2` after approval) or local `--verify` check, then revoke the superseded token.

`tools/ci/check_repo_guardrails.sh` remains completely offline so pull requests from forks and local developer runs never depend on GitHub API access, and `.github/workflows/publish.yml` does not call live ruleset APIs so transient GitHub API outages cannot block release builds.

### Automated PR conflict & stale-branch audit (`.github/workflows/pr-audit.yml`)

`.github/workflows/pr-audit.yml` audits open non-draft pull requests hourly at `:25` (`25 * * * *`, with a per-run scheduled concurrency group and in-job single-flight guard via `tools/ci/guard_scheduled_run.py` to prevent pending-run cron starvation), on `pull_request_review` submissions, and on manual `workflow_dispatch` (`dry_run`, `pr_number`, `recover_stalled`). It always checks out and executes from the repository default branch (`main`) using a shallow blobless checkout (`fetch-depth: 1`, `filter: blob:none`, `persist-credentials: false`)—unshallowing only the target base branch and fetching individual `pull/<n>/head` refs with `--filter=blob:none --no-tags` on demand—so unmerged PR scripts and policy files never run with merge tokens and unrelated remote branches are never fetched, and manual `workflow_dispatch` runs must target `main` (dispatches from non-default branches are skipped). It applies/removes `merge-conflict`, `stale-branch`, and `auto-merge-excluded` labels, maintains one triage comment per PR, enables Merge Queue auto-merge or guarded direct merges when eligible, and refreshes eligible non-conflicting stale same-repo branches via GitHub's `update-branch` API using a two-pass readiness-prioritized fair scheduler (passing non-excluded → zero-check stalled → failing non-excluded → `auto-merge-excluded`, oldest previous refresh first within each tier), bounded `UNKNOWN` mergeability re-checks, and automatic bounded zero-check stall recovery on scheduled runs.

- **Shared token-minting composite action (`.github/actions/mint-pr-automation-token/action.yml`) & fail-closed resolution (never falls back to `GITHUB_TOKEN`):** Commits pushed with the default `GITHUB_TOKEN` do not trigger required `pull_request` CI workflows, which can deadlock open PRs with zero checks. All four maintenance workflows (`.github/workflows/promote-device-baselines.yml`, `.github/workflows/pr-audit.yml`, `.github/workflows/branch-hygiene.yml`, and `.github/workflows/pr-branch-cleanup.yml`) bind their credential-consuming jobs to the `main`-restricted `pr-automation` GitHub Environment (in `pr-audit.yml`, conditional on `refs/heads/<default_branch>` so `pull_request_review` events on `refs/pull/<n>/merge` are not rejected by deployment branch policies) and delegate credential checks, minting, and `--verify-refresh-token` validation to `./.github/actions/mint-pr-automation-token`:
  1. **Short-lived GitHub App installation token (recommended, shared across all four maintenance workflows):** Minted automatically via SHA-pinned `actions/create-github-app-token` when `PR_AUDIT_APP_ID` (environment/repository variable or secret) and `secrets.PR_AUDIT_APP_PRIVATE_KEY` are configured, scoped strictly to this repository with `contents: write` and `pull_requests: write` (no quarterly PAT rotation required). Partial configuration (`PR_AUDIT_APP_ID` XOR `PR_AUDIT_APP_PRIVATE_KEY`) or App minting failures fail closed immediately with remediation instructions in `GITHUB_STEP_SUMMARY`.
  2. **`secrets.BRANCH_UPDATE_TOKEN` (`pr-audit.yml` and `promote-device-baselines.yml`):** Dedicated fine-grained PAT fallback scoped to `Kaleaon/Linkpoint-Android` (`contents: write`, `pull_requests: write`, `workflows: read`), resolved only when the GitHub App is unconfigured.
  3. **`secrets.PR_AUTOMATION_TOKEN`:** Existing repository automation PAT fallback when neither the GitHub App nor `BRANCH_UPDATE_TOKEN` is configured.
  When a refresh credential is present, `./.github/actions/mint-pr-automation-token` runs the non-mutating `python3 tools/ci/audit_open_prs.py --verify-refresh-token` check to confirm the resolved token authenticates against the exact repository with explicit write permission without modifying pull requests. In `promote-device-baselines.yml`, both `preflight-promotion-credentials` and `open-promotion-pr` share the same `PR_AUDIT_APP_ID`/`PR_AUDIT_APP_PRIVATE_KEY` → `BRANCH_UPDATE_TOKEN` → `PR_AUTOMATION_TOKEN` precedence via `./.github/actions/mint-pr-automation-token` and write a per-slot credential readiness preflight report to `GITHUB_STEP_SUMMARY` after a lightweight sparse checkout of `.github/actions/mint-pr-automation-token` and `tools/ci`, failing before full history checkout or baseline staging if credentials are missing or invalid. In `pr-audit.yml` (`fail-on-verification-error: 'false'`), when all three slots are unset or fail verification, `tools/ci/audit_open_prs.py` fails closed (never using `GITHUB_TOKEN`), completes full conflict detection, label updates, triage comments, and `GITHUB_STEP_SUMMARY` generation (including a structured **Refresh Credential Readiness** checklist reporting per-slot status for `PR_AUDIT_APP_ID`/`PR_AUDIT_APP_PRIVATE_KEY`, `BRANCH_UPDATE_TOKEN`, and `PR_AUTOMATION_TOKEN` plus the exact `stale_skipped_missing_token` count), and emits a summary warning. By default, when `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN` is unset and all three credential slots are `unset`, `schedule` and `workflow_dispatch` runs succeed in non-blocking triage-only mode (exiting `0` with a warning, except manual `workflow_dispatch` with `recover_stalled=true`, which always fails closed with exit `1`). When any configured credential slot is present or fails verification (`verification-failed`), `schedule` and `workflow_dispatch` runs automatically enable `--require-branch-update-token` and exit `1` after writing triage output and `GITHUB_STEP_SUMMARY` unless `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN` is explicitly set to `false`. Once refresh credentials are provisioned, set `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=true` so missing or deleted secrets also fail closed on every trigger. `pull_request` and `pull_request_review` runs remain non-blocking (exiting `0` after triage) unless `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN` is explicitly set to `true`.
- **Repository-admin provisioning (`pr-automation` environment + shared GitHub App or PAT fallback):**
  1. **Recommended (shared GitHub App in `main`-restricted `pr-automation` environment):**
     - Create and install one repository-scoped GitHub App on `Kaleaon/Linkpoint-Android` with **Contents: Read and write** (`contents: write`) and **Pull requests: Read and write** (`pull_requests: write`).
     - In **Settings → Environments**, create the `pr-automation` environment and restrict its **Deployment branches and tags** policy to **Selected branches** → `main` only.
     - Store the App's numeric ID as environment variable `PR_AUDIT_APP_ID` (or secret `PR_AUDIT_APP_ID`) and its PEM private key as environment secret `PR_AUDIT_APP_PRIVATE_KEY` inside `pr-automation`. Configuring this single App activates baseline promotion PRs in `.github/workflows/promote-device-baselines.yml`, automated branch refreshes in `.github/workflows/pr-audit.yml`, and draft follow-up PR recovery in `.github/workflows/branch-hygiene.yml` and `.github/workflows/pr-branch-cleanup.yml`.
  **Credential isolation:** A partially configured App or a mint failure must stop the job; it never silently selects a different PAT. Verification requires an exact repository match and explicit boolean write permission. Binding credential-consuming jobs to the `main`-restricted `pr-automation` environment isolates `PR_AUDIT_APP_PRIVATE_KEY` (and any fallback PATs stored there) from non-`main` branches and untrusted pull requests; repository administrators must configure the `main`-only deployment branch restriction on `pr-automation` in GitHub Settings before storing write credentials there.
  2. **PAT fallback (`BRANCH_UPDATE_TOKEN` or `PR_AUTOMATION_TOKEN`):** Issue a fine-grained personal access token scoped solely to `Kaleaon/Linkpoint-Android` with **Contents: Read and write** (`contents: write`), **Pull requests: Read and write** (`pull_requests: write`), and **Workflows: Read-only** (`workflows: read`), store it as an environment secret in `pr-automation` (or repository secret) named `BRANCH_UPDATE_TOKEN` or `PR_AUTOMATION_TOKEN`, set a **90-day expiration**, and rotate quarterly (or immediately on maintainer offboarding/exposure).
  3. After configuring or rotating credentials, run **Actions → PR Conflict & Merge Queue Audit → Run workflow** on `main` (with `dry_run: true` to verify token authentication via `--verify-refresh-token` without mutating PRs, or `recover_stalled: true` if any open PRs are stalled with zero check contexts) and verify the active `github-app` token source in `GITHUB_STEP_SUMMARY`. Also run **Actions → Branch Hygiene → Run workflow** on `main` (`dry_run: true`) to confirm `PR_CREATE_TOKEN` reports `configured via github-app`. Once verified, set repository variable `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=true` so scheduled and manual sweeps also fail loudly if the refresh credential is later deleted (verification failures already fail closed automatically on `schedule` and `workflow_dispatch`).
- **Configurable repository/environment Actions variables (**Settings → Environments → `pr-automation`** or **Settings → Secrets and variables → Actions → Variables**):**
  - `PR_AUDIT_APP_ID` — optional GitHub App ID paired with `secrets.PR_AUDIT_APP_PRIVATE_KEY` (stored in `pr-automation`) to mint short-lived installation tokens shared by `promote-device-baselines.yml`, `pr-audit.yml`, `branch-hygiene.yml`, and `pr-branch-cleanup.yml`
  - `PR_AUDIT_MAX_BRANCH_UPDATES` — maximum `update-branch` refreshes per run (default: `10`)
  - `PR_AUDIT_BRANCH_UPDATE_COOLDOWN_HOURS` — minimum hours between automated refreshes on the same PR (default: `2`)
  - `PR_AUDIT_AUTO_RECOVER_STALLED_MAX` — maximum automatic zero-check stall recoveries per scheduled run (default: `3`)
  - `PR_AUDIT_AUTO_RECOVER_STALLED_GRACE_MINUTES` — grace window in minutes before a zero-check PR qualifies for automatic recovery (default: `15`)
  - `PR_AUDIT_UNKNOWN_MERGEABLE_RECHECK_MAX` — maximum single-PR mergeability re-checks per run for stale `UNKNOWN` PRs (default: `15`)
  - `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN` — optional override for strict refresh-credential enforcement (default: `false` when all three credential slots are `unset` on any trigger or on `pull_request`/`pull_request_review`; `true` on `schedule` and `workflow_dispatch` when a configured credential is present or fails verification with `verification-failed`): when unset and all slots are `unset`, runs complete triage and `GITHUB_STEP_SUMMARY` output in triage-only mode and exit `0` with a warning (except `recover_stalled: true`, which always fails closed); set to `true` after provisioning credentials so deleted or missing secrets also exit `1` after triage, or set to `false` to temporarily opt out of strict mode while rotating a broken credential

### Automated remote branch hygiene (`.github/workflows/branch-hygiene.yml`)

`.github/workflows/branch-hygiene.yml` automates remote branch cleanup using `tools/ci/prune_merged_branches.py` with top-level `permissions: contents: read`, job-scoped `contents: write` and `pull-requests: write`, `environment: pr-automation`, and `concurrency: cancel-in-progress: false` so active deletion loops are never interrupted mid-run:

- **Shared GitHub App token (`PR_CREATE_TOKEN`):** Delegates credential checking, minting, and `--verify-refresh-token` validation to `./.github/actions/mint-pr-automation-token`, which mints a short-lived repository-scoped GitHub App token via SHA-pinned `actions/create-github-app-token` when `PR_AUDIT_APP_ID` (variable or secret) and `secrets.PR_AUDIT_APP_PRIVATE_KEY` are configured (`contents: write`, `pull_requests: write`) and resolves `PR_CREATE_TOKEN` from that App token before falling back to `secrets.PR_AUTOMATION_TOKEN` (never falling back to `GITHUB_TOKEN`). When neither is configured, clean post-merge branches fall back to compare-link recovery comments, optional archive refs, and grace-window expiry.
- **4-hour schedule (`0 */4 * * *`):** Runs live cleanup to reconcile merged/closed remote branches (`--fetch`), stale unmerged PR-less remote branches at least `250` commits behind `origin/main` (`--prune-stale-without-pr --min-commits-behind 250`), and stale conflicting or deeply drifted non-draft automated PRs under `dot/`, `codex/`, and `stitch/` (`--expire-stale-automated-prs`).
- **Two-step stale non-draft automated PR expiry (`--expire-stale-automated-prs`):** Evaluates open non-draft same-repository PRs targeting `main` under explicit automated prefixes (`dot/`, `codex/`, `stitch/`) using head-commit age (`commit_age_days`, ignoring `pr.updated_at` churn from `pr-audit.yml`). Skips PRs in the GitHub Merge Queue, forks, non-`main` bases, protected branches, human prefixes (`fix/`, `feat/`), and PRs carrying `keep-open` or `keep-draft` labels (case-insensitive). Eligible PRs that conflict with `origin/main` (`git merge-tree`) or are at least `min_commits_behind` behind `origin/main` and at least `automated_pr_ttl_days` (default `7`) old first receive one idempotent warning comment keyed to branch and head SHA; after `automated_pr_grace_hours` (default `48`), live runs re-verify the remote head SHA, push a lightweight archive ref under `archive_ref_prefix` (default `refs/archives/post-merge/`, mapping expiry categories under `refs/archives/<category>/<branch>` so `fetch-depth: 0` checkouts do not pull archive refs as tags), post an idempotent recovery comment with the 40-character SHA and restore command, close the PR via REST, and delete only the closed head branch up to `automated_pr_max_closures` (default `50`) per run.
- **Bounded archive ref TTL pruning (`--prune-archive-refs`):** Scans `refs/archives/*` and legacy `refs/tags/archive/*` refs on `origin`, deletes refs whose commit timestamp is older than `archive_ref_ttl_days` (default `30` days) up to `archive_ref_max_deletions` (default `50`) per run (oldest first, using `--force-with-lease`), drains legacy `refs/tags/archive/*` tags automatically without touching non-archive release tags under `refs/tags/*`, and supports `--dry-run` preview on manual dispatch.
- **Manual `workflow_dispatch`:** Exposes `dry_run` (default `true`), `prune_stale` (default `true`), `min_commits_behind` (default `250`), `clean_grace_days` (default `2`), `closed_sha_mismatch_max_age_days` (default `14`), `archive_ref_prefix` (default `refs/archives/post-merge/`), `prune_archive_refs` (default `true`), `archive_ref_ttl_days` (default `30`), `archive_ref_max_deletions` (default `50`), `expire_stale_automated_prs` (default `true`), `automated_pr_ttl_days` (default `7`), `automated_pr_grace_hours` (default `48`), and `automated_pr_max_closures` (default `50`) so maintainers can preview eligible branches, automated PRs, and expired archive refs before rerunning with `dry_run: false`.
- **Protection & recovery log format:** `main`, `master`, `HEAD`, `stitch/pr-assets`, `import-build`, `tests-only`, and all open pull request branches (verified fail-closed via the GitHub API) are always protected. Every run writes merged and stale candidate counts, full 40-character commit SHAs, and recovery commands to `GITHUB_STEP_SUMMARY` in the format:
  `Deleted origin/<branch> (sha=<40-char-sha>; recover with: git push origin <40-char-sha>:refs/heads/<branch>)`.

To run the same branch cleanup manually from the shell:

```sh
./tools/ci/prune_merged_branches.sh --dry-run   # preview merged remote branches to delete
./tools/ci/prune_merged_branches.sh             # delete already-merged stitch/* branches
python3 tools/ci/prune_merged_branches.py --prune-stale-without-pr --min-commits-behind 500 --dry-run
```

## Risk-tiered Dependabot updates (`.github/dependabot.yml`)

Dependabot runs weekly without a wildcard Gradle catch-all group so breaking toolchain upgrades cannot bundle with routine library updates:

- **Dedicated lockstep groups (isolated from all other dependencies):**
  - `kotlin-plugins` (`org.jetbrains.kotlin.*`, `org.jetbrains.kotlin:*` — keeps Kotlin compiler and Gradle plugins aligned in one dedicated PR)
  - `filament-runtime` (`com.google.android.filament:*` — keeps Filament AAR artifacts aligned in one dedicated PR when unheld; currently held in `.github/dependabot.yml` and `gradle/libs.versions.toml` because upgrades require matching `matc` checksums and shader recompilation)
- **Routine library groups (`minor` and `patch` only):**
  - `androidx` (`androidx.*` — Compose, Activity, Lifecycle, Media3)
  - `kotlinx` (`org.jetbrains.kotlinx:*` — Coroutines, Serialization)
  - `app-libraries` (`io.coil-kt.coil3:*`, `io.getstream:*`, `junit:*`, `org.json:*`)
  - `github-actions` (`*`, limited to `minor` and `patch` so major action bumps get isolated review alongside `./tools/ci/check_pinned_actions.sh`)
- **Isolated standalone PRs:**
  - Any `major` version bump for routine libraries or GitHub Actions.
  - Standalone high-risk toolchain and networking dependencies: `com.android.*` (AGP), Gradle wrapper, `com.squareup.okhttp3:*`, `com.diffplug.spotless`, and KSP.
  - Note: `com.google.android.filament:*` updates are held in `.github/dependabot.yml` and `gradle/libs.versions.toml`; manual Filament upgrades must update `filament` (and its `# dependabot-hold:` / ignore version or lift the hold), add the matching Linux release archive digest in `tools/ci/filament_matc.sha256`, and verify shader compilation into a temporary directory with `OUT_DIR="$(mktemp -d)" ./tools/compile_materials.sh` or `./gradlew :app:compileFilamentMaterials` (do not commit `app/src/main/assets/materials/*.filamat`, which Gradle generates at build time and `.githooks/pre-commit` rejects).

## OpenSim live protocol verification (`.github/workflows/opensim-live.yml`)

`.github/workflows/opensim-live.yml` runs with `permissions: contents: read` and per-PR concurrency cancellation to verify multi-region protocol behavior against a real two-region OpenSim `0.9.3.0` standalone grid (`Test Isle` and `Neighbour Isle`):

1. **Path-aware triggers without stalled checks** — runs on `pull_request`, `merge_group`, a nightly `schedule`, and manual `workflow_dispatch` (with a `big_oar` boolean input); redundant `push` to `main` triggers are omitted because `OpenSim Live Gate` is enforced on PRs and merge queue. Instead of top-level `paths` filters (which stall required branch checks when skipped), a `changes` job inspects changed files with `--no-renames` (diffing `HEAD^1 HEAD` on pull requests after verifying `HEAD^2` and defaulting to run if `HEAD^2` is missing or the diff is empty, or diffing `merge_group.base_sha..HEAD` on `merge_group` events) and enables simulator boot only when commits touch `core/`, `mockgrid/`, `tools/opensim/`, Gradle build configs, or `.github/workflows/opensim-live.yml`.
2. **Always-running gate job (`OpenSim Live Gate`)** — `opensim-live-gate` runs with `if: always()` and reports success when `opensim-live` passes or is intentionally skipped (for `app/`-only or `docs/`-only PRs), so branch protection and Merge Queue can safely require it.
3. **Simulator environment & caching** — installs JDK 21, `.NET 8`, and `libgdiplus`, configures `gradle/actions/setup-gradle@v6.5.0` with `cache-read-only: true` on pull requests (keeping Gradle cache writes limited to non-PR runs), caches `~/.cache/linkpoint-opensim/opensim-0.9.3.0.zip` and (on `--big` runs) `~/.cache/linkpoint-opensim/OAR-Furniture_Vault(1X1).tgz` under separate `actions/cache@v5` keys, and executes `python3 tools/opensim/live.py` (which passes `-Plinkpoint.jvmOnly=true` so Gradle skips `:app`, plus `--big` on nightly schedules and `big_oar: true` dispatches). On failure, `/tmp/linkpoint-opensim/opensim.log` and JUnit XML/HTML reports are uploaded under a unique artifact name.
4. **Local parity** — run `python3 tools/opensim/live.py` locally (with `--big`, `--oar PATH`, `--keep`, `--no-tests`, or `--tests PATTERN`). The runner builds the test OAR via `:mockgrid:runOar` and exports `OPENSIM_LOGIN_URL`, `OPENSIM_REGION="Test Isle"`, and two test accounts so all four `*OpenSimLive*` suites execute. `SecondLifeLiveTest` is intentionally excluded from pull request workflows so untrusted forks never access Second Life credentials.

## Automatic release publishing (`.github/workflows/publish.yml`)

`.github/workflows/publish.yml` is the unified `main` release pipeline. It defaults to `permissions: contents: read`, serializes overlapping scheduled and manual runs at the workflow level (`concurrency: group: publish-android-release-${{ github.ref }}`, `cancel-in-progress: false`), keeps non-cancelling distinct job-level concurrency groups (`publish-verify-full-<ref>`, `publish-verify-<ref>`, `publish-build-<ref>`, `publish-build-wear-<ref>`), and splits change/verification gating, APK building, and release publishing across isolated jobs:

1. **Trigger & `check-changes` job (`contents: read`, `actions: read`)** — runs automatically via `workflow_run` when `.github/workflows/ci.yml` (`CI`) completes on `main`, on a 6-hour `schedule` (`0 */6 * * *`) safety-net sweep, or on manual `workflow_dispatch` ("Publish Android release" → "Run workflow"):
   - **No-op skips (exit 0, `should_publish=false`)** are reserved strictly for `main` being identical to or behind the latest `v2.0.0.*` release tag, or having only Markdown (`**.md`) / `docs/**` changes since that tag.
   - **Direct `workflow_run` promotion (`workflow_run`)** — gated at the job level to `conclusion == 'success'`, `head_branch == 'main'`, and non-`pull_request`/non-`push` events (skipping failed runs and `main-static-guardrails`-only `push` runs without starting a runner). `check-changes` verifies `workflow_run.head_sha == github.sha` (deferring cleanly with `Deferred (main advanced)` if `main` moved forward so SLSA v1 OIDC claims always match the compiled commit), confirms `verify / Verify Gate` completed with `success` (skipping cleanly with `Skipped (no Verify Gate)` otherwise), verifies unreleased non-docs changes and prior publish status, and promotes `HEAD_SHA` directly via `verification_mode=ci-run`.
   - **HEAD-only verified promotion (`schedule`)** — when unreleased non-docs changes exist on `main`, `check-changes` evaluates only `main` HEAD (`github.sha`) so SLSA v1 build provenance OIDC claims (`gitCommit` and Fulcio source digests) always match the compiled commit and release tag. It queries `ci.yml` runs for `head_sha=${HEAD_SHA}` on `main` and promotes `HEAD_SHA` (`verification_mode=ci-run`, `ci_run_id`) only when a completed `success` non-PR `ci.yml` run for `HEAD_SHA` on `main` has `verify / Verify Gate` = `completed`/`success` (and has not been superseded by a newer failed run; earlier ancestor commits are never promoted).
   - **Active `ci.yml` & awaiting-`Verify Gate` deferral (`schedule`, exit 0, `should_publish=false`)** — when no completed green verified `ci.yml` run exists yet for `HEAD_SHA`, `check-changes` defers cleanly (`Deferred (ci.yml active)` if a `schedule`/`workflow_dispatch` `ci.yml` run is queued/in-progress, or `Deferred (awaiting green Verify Gate)` with a workflow warning if no green `Verify Gate` exists yet) instead of launching a duplicate 60-to-90-minute `verify-full` fallback. It still fails loudly with exit code `1` if `HEAD_SHA` has any completed failed `ci.yml` run or if the latest prior non-cancelled `publish.yml` run for `HEAD_SHA` is active or failed.
   - **Manual `workflow_dispatch`** — targets the dispatched `main` commit (`github.sha`). When `override_instrumentation_failure=true` or the latest non-cancelled `ci.yml` run for that exact commit on `main` is not a completed success, `check-changes` sets `verification_mode=reusable-verify` so `verify-full` runs `.github/workflows/reusable-verify.yml` from scratch; otherwise it reuses the matching green `ci.yml` run (`verification_mode=ci-run`).
   - **Step summary (`GITHUB_STEP_SUMMARY`)** — every `check-changes` outcome writes a concise release status summary naming the latest release tag, selected or blocked commit SHA, referenced `ci.yml` run ID, and verification mode.
2. **`verify` & `verify-full` jobs (`contents: read`, `actions: read`)** — `verify` remains a mandatory gate before `build`, `build-wear`, and `release`, and enforces a fail-closed `target_sha == github.sha` check across **both** `ci-run` and `reusable-verify` modes so downstream builds and SLSA attestations always bind to the exact workflow `github.sha`:
   - For `verification_mode=ci-run`, `verify` validates the referenced `ci.yml` run via the GitHub Actions API (workflow path `.github/workflows/ci.yml`, `head_branch == main`, non-`pull_request` event, exact `head_sha == target_sha == github.sha`, `status == completed`, `conclusion == success`, and required `verify / Verify Gate` job `completed`/`success`) instead of rerunning `reusable-verify.yml`.
   - For manual `workflow_dispatch` runs with `verification_mode=reusable-verify` (strictly restricted to `workflow_dispatch` at both `verify-full` and `verify`), `verify-full` calls `./.github/workflows/reusable-verify.yml` (`assemble_apks: false`, `verify_mockgrid_oar: true`, optional manual `instrumentation_non_blocking`) and `verify` requires `verify-full` to conclude `success` on `target_sha == github.sha` before forwarding `target_sha` and suite outcomes downstream.
3. **`build` job (`needs: [verify]`, `if: github.ref == 'refs/heads/main'`, `environment: production-release`, `contents: read`)** —
   - Runs only after `verify` succeeds on `refs/heads/main`, inside the `production-release` GitHub Environment (whose deployment branch policy allows only `main`) so unreviewed branches cannot access production signing secrets, checking out `ref: ${{ needs.verify.outputs.target_sha }}` and restoring `~/.gradle/caches/build-cache-1` keyed on `needs.verify.outputs.target_sha` so the built APK and cache match the exact verified commit.
   - Verifies repository guardrails (`tools/ci/check_repo_guardrails.sh`).
   - Stamps the release APK manifest with `versionName = 2.((run-102)/1000).((run-102)%1000)`
     (2.0.999 rolls to 2.1.0, never 2.0.1000; tag `v2.0.0.<run number>`) and
     `versionCode = 1000 + <run number>` (passed to Gradle via `env:` as
     `LINKPOINT_VERSION_CODE` / `LINKPOINT_VERSION_NAME` — with optional
     `-PlinkpointVersionCode` / `-PlinkpointVersionName` CLI fallback — and
     injected lazily into `SingleArtifact.MERGED_MANIFEST` via
     `androidComponents` in `app/build.gradle.kts` so `BuildConfig` stays static
     and Gradle configuration/compilation caches stay warm across runs; runtime
     code reads the installed version from Android `PackageInfo` with `BuildConfig`
     fallback for JVM tests). The code strictly increases, so each APK
     installs as an update over the previous one.
   - Runs `:app:checkReleaseAarMetadata`, `:app:assembleRelease`, and
     `:app:mergeReleaseNativeDebugMetadata` with `-PrequireReleaseSigning=true`
     using an ephemeral keystore decoded from GitHub Actions secrets into
     `$RUNNER_TEMP` (shredded immediately after the build).
   - Verifies the release APK signature with
     `apksigner verify --min-sdk-version 29 --print-certs` (rejecting
     `CN=Android Debug` and the retired `debug.keystore` certificate, and
     pinning `Signer #1 certificate SHA-256 digest` against the
     repository Actions variable
     `vars.RELEASE_SIGNING_CERT_SHA256`),
     verifies native ABI parity, 16 KB alignment, and the 210 MiB
     (`220,200,960` bytes) unminified universal ARM (`arm64-v8a`,
     `armeabi-v7a`) release APK size ceiling via
     `tools/ci/verify_apk_native_alignment.py`, then
     packages and verifies `sha256sum -c` for:
     - `Linkpoint-<versionName>.apk` + `.sha256`
     - `Linkpoint-<versionName>-native-symbols.zip` + `.sha256` (extracted via
       `ndk.debugSymbolLevel = "FULL"` whenever unstripped native `.so`
       libraries are present; skipped cleanly when all bundled `.so` libraries
       are pre-stripped)
     and uploads them as a versioned workflow artifact
     (`release-apk-<run number>`).
4. **`build-wear` job (`needs: [verify]`, `if: github.ref == 'refs/heads/main'`, `environment: production-release`, `contents: read`)** —
   - Runs in parallel with `build` after `verify` succeeds on `refs/heads/main`, inside the same `production-release` GitHub Environment with a distinct concurrency group (`publish-build-wear-<ref>`, `cancel-in-progress: false`), checking out `ref: ${{ needs.verify.outputs.target_sha }}` and restoring `~/.gradle/caches/build-cache-1` keyed on `needs.verify.outputs.target_sha`.
   - Verifies repository guardrails (`tools/ci/check_repo_guardrails.sh`), sets up JDK 21 and Android SDK 37 via `./.github/actions/setup-android-sdk` (skipping Filament `matc`), and decodes the ephemeral release keystore into `$RUNNER_TEMP` (shredded in an `if: always()` step).
   - Stamps the Wear OS release manifest lazily via `LINKPOINT_WEAR_VERSION_CODE` (with `-PlinkpointWearVersionCode` CLI fallback) and `LINKPOINT_VERSION_NAME` in `wear/build.gradle.kts` (`SingleArtifact.MERGED_MANIFEST`) using `versionCode = 100_000_000 + 1000 + <run number>` (`100001000 + <run number>`), while keeping `applicationId = "app.linkpoint.viewer"` (for Wearable Data Layer pairing), static `defaultConfig.versionCode = 1`, `isMinifyEnabled = false`, and `isShrinkResources = false`. For local `:wear:assembleRelease` builds where `LINKPOINT_WEAR_VERSION_CODE` / `-PlinkpointWearVersionCode` is omitted, `wear/build.gradle.kts` automatically derives `100_000_000 + baseCode` whenever `LINKPOINT_VERSION_CODE` (or `-PlinkpointVersionCode`) is provided, and falls back to `1` otherwise.
   - Runs `:wear:checkReleaseAarMetadata`, `:wear:lintRelease`, and `:wear:assembleRelease` with `-PrequireReleaseSigning=true` and `--dependency-verification=strict`.
   - Verifies the signed Wear OS APK with `aapt2 dump badging` (confirming the stamped `versionCode` matches `100001000 + <run number>`, differs from the phone `versionCode = 1000 + <run number>`, and stays within Google Play's `2,100,000,000` ceiling) and `apksigner verify --min-sdk-version 30 --print-certs` (rejecting `CN=Android Debug` and the retired `debug.keystore` certificate, and pinning `Signer #1 certificate SHA-256 digest` against `vars.RELEASE_SIGNING_CERT_SHA256`), enforces pure-JVM packaging (no accidental `lib/<abi>/*.so` libraries), `zipalign -c -P 16 4`, and a 50 MiB (`52,428,800` bytes) size ceiling via `tools/ci/verify_apk_native_alignment.py --allow-no-native-libs --max-apk-bytes 52428800`, packages `Linkpoint-Wear-<versionName>.apk` and `Linkpoint-Wear-<versionName>.apk.sha256`, verifies `sha256sum -c`, and uploads them as `release-wear-apk-<run number>` (`overwrite: true`).
5. **`release` job (`needs: [verify, build, build-wear]`, `if: github.ref == 'refs/heads/main'`, no `environment:`; scoped to `contents: write`, `attestations: write`, `id-token: write`)** —
   - Intentionally runs **outside** the `production-release` GitHub Environment and consumes zero `secrets.*` values, so `github-actions[bot]` (`GITHUB_TOKEN`) can create, upload, and promote GitHub Releases without environment-scoped HTTP 403 errors while still remaining gated on `verify`, `build`, `build-wear`, and `refs/heads/main` in an isolated workspace **without** checking out repository code
     or build scripts.
   - Downloads both `release-apk-<run number>` and `release-wear-apk-<run number>`
     into `release-assets/`, re-verifies `sha256sum -c` for the phone APK,
     Wear OS companion APK, and optional native symbol archive (when present),
     and independently verifies Phone and Wear OS signing certificate parity
     with `apksigner verify --print-certs` (failing if their `Signer #1`
     SHA-256 fingerprints differ or do not match
     `vars.RELEASE_SIGNING_CERT_SHA256`) before checking remote release state,
     so `release-guard` knows every expected asset filename, byte size, and
     SHA-256 digest.
   - Inspects any existing `v2.0.0.<run number>` release via the paginated
     GitHub Releases REST API
     (`gh api --paginate --slurp "repos/${GITHUB_REPOSITORY}/releases?per_page=100"`)
     and computes monotonic `is_latest` across published (`draft == false`)
     releases:
     - Skips publishing cleanly (exit 0) **only** when the release is already
       published (`draft == false`) and every expected asset exists remotely
       with a matching non-zero byte size and matching `sha256:` `.digest`
       (falling back to byte-size comparison only when remote `.digest` is
       `null` or empty).
     - Resumes publishing when the release is still a draft (`draft == true`,
       `release_state=draft`) or repairs missing/mismatched assets on a
       partially uploaded published release (`release_state=partial_published`).
   - Enforces a fail-closed SLSA OIDC commit parity check (`needs.verify.outputs.target_sha == github.sha`) before generating SLSA build provenance attestations for the phone APK, Wear OS companion APK, and optional native symbol archive with `actions/attest-build-provenance@v4`, guaranteeing that SLSA `gitCommit` and Fulcio source digests match the compiled commit and release tag.
   - Publishes atomically in three phases so `/releases/latest` never exposes
     an incomplete release to end users or the in-app updater:
     1. Creates a draft GitHub Release tagged `v2.0.0.<run number>` via
        `gh release create --draft` (or updates the title and release notes
        via `gh release edit` when resuming an existing draft).
     2. Uploads the phone APK first (so older phone clients running an
        unmodified `selectApkAsset` still match `Linkpoint-<versionName>.apk`
        first), followed by the Wear OS companion APK, optional native symbol
        archive (when present), and all `.sha256` files via
        `gh release upload --clobber` inside a bounded 3-attempt retry loop
        with backoff, then queries the paginated GitHub Releases REST API
        (`gh api --paginate --slurp "repos/${GITHUB_REPOSITORY}/releases?per_page=100"`)
        to verify every expected filename is present with a matching non-zero
        byte size and matching `sha256:` `.digest` (falling back to byte size
        only when remote `.digest` is `null` or empty, and failing if `.digest`
        is present and differs).
     3. Promotes the draft to published only after asset verification passes
        via `gh release edit --draft=false --latest=<is_latest>` (or updates
        `--latest` when repairing a `partial_published` release). Auto-generated
        notes list the commits and PRs in the release.

The newest build is always at:
<https://github.com/Kaleaon/Linkpoint-Android/releases/latest>

Every build ever published is at:
<https://github.com/Kaleaon/Linkpoint-Android/releases>

## Verifying a downloaded APK and native symbols

Download the release files and their matching `.sha256` checksum files from the
release page, then verify the SHA-256 checksums and GitHub Actions SLSA build
provenance attestations:

```sh
sha256sum -c Linkpoint-<versionName>.apk.sha256
gh attestation verify Linkpoint-<versionName>.apk --repo Kaleaon/Linkpoint-Android

sha256sum -c Linkpoint-Wear-<versionName>.apk.sha256
gh attestation verify Linkpoint-Wear-<versionName>.apk --repo Kaleaon/Linkpoint-Android
```

If `Linkpoint-<versionName>-native-symbols.zip` is attached to the release,
verify it the same way:

```sh
sha256sum -c Linkpoint-<versionName>-native-symbols.zip.sha256
gh attestation verify Linkpoint-<versionName>-native-symbols.zip --repo Kaleaon/Linkpoint-Android
```

## Reading crash stack traces and symbolizing native crashes

Crash reports captured by `AutoBugReporter` (serialized via `BugReport` in
`core/src/main/kotlin/app/linkpoint/core/diagnostics/BugReportModels.kt`)
include `appVersion`, `abi`, `exceptionClass`, and `stackTrace`. Release APKs
are built unminified (`isMinifyEnabled = false`, `isShrinkResources = false`),
so managed Kotlin and Java stack traces in `BugReport.exceptionClass` and
`BugReport.stackTrace` are already readable and do not require deobfuscation.

For Android 11+ native exits (`BugReportSeverity.NATIVE_OR_ANR`), if the
matching release (`BugReport.appVersion`, for example `2.0.1`) includes
`Linkpoint-<versionName>-native-symbols.zip`, verify its checksum, unpack it,
and symbolize native frames for the report's `BugReport.abi` (for example
`arm64-v8a`) with `ndk-stack` or `llvm-symbolizer`:

```sh
sha256sum -c Linkpoint-<versionName>-native-symbols.zip.sha256
unzip Linkpoint-<versionName>-native-symbols.zip -d native-symbols/
ndk-stack -sym "native-symbols/<abi>" -dump native-crash.txt
```

*(Note: third-party `.so` libraries shipped pre-stripped by upstream AARs do
not contain DWARF debug info, so `Linkpoint-<versionName>-native-symbols.zip`
is only emitted when unstripped native libraries are part of the build.)*

## Installing and updating on Android

1. Download `Linkpoint-<versionName>.apk` from the *latest* release on
   your phone or Quest.
2. Open it and tap **Install** (or **Update** if Linkpoint is already
   installed — Android preserves your saved login, settings, and cache
   because the signing key matches and `versionCode` is higher). If you are
   upgrading from an older build signed with the retired `debug.keystore`,
   uninstall the old app once before installing the new release APK; the
   in-app updater (`UpdateSigner`) will also reject the mismatched key until
   that one-time reinstall is completed.
3. On Quest (Horizon OS), sideload with `adb install -r Linkpoint-*.apk`
   or SideQuest.
4. On Wear OS watches, download `Linkpoint-Wear-<versionName>.apk` from the
   same release, verify its checksum and SLSA provenance above, and sideload
   over ADB (`adb install -r Linkpoint-Wear-<versionName>.apk`). Because the
   Wear OS APK shares `applicationId = "app.linkpoint.viewer"` and the private
   release signing key with the phone app and carries an increasing
   `versionCode`, Wearable Data Layer pairing works automatically and future
   releases update in place.

## Signing key

Published releases are signed exclusively with a private release keystore held
in the `production-release` GitHub Environment secrets — no `.keystore` or
`.jks` file is committed to the repository. Both secret-bearing build jobs
(`jobs.build` and `jobs.build-wear`) in `.github/workflows/publish.yml` target
`environment: production-release`, whereas the secret-free `jobs.release` job
intentionally stays outside `production-release` with no `secrets.*` references
(both enforced offline by `tools/ci/check_repo_guardrails.sh`). Configure the
`production-release` GitHub Environment with a `main`-only custom deployment
branch policy (synced by `tools/ci/apply_main_ruleset.sh` /
`.github/workflows/ruleset-sync.yml` and monitored automatically by
`.github/workflows/ruleset-drift-check.yml`), and store the following
environment secrets for `.github/workflows/publish.yml`:

- `RELEASE_KEYSTORE_BASE64`: Base64-encoded release keystore file (decoded into
  `$RUNNER_TEMP` with mode `600` before `:app:assembleRelease` and shredded in
  an `if: always()` cleanup step).
- `RELEASE_STORE_PASSWORD`: Keystore password.
- `RELEASE_KEY_ALIAS`: Signing key alias.
- `RELEASE_KEY_PASSWORD`: Signing key password.

And configure the following repository Actions variable (**Settings → Secrets and variables → Actions → Variables**) so both the `production-release` build jobs (`build` and `build-wear`) and the decoupled `release` job can read it:

- `RELEASE_SIGNING_CERT_SHA256`: 64-character lowercase hex SHA-256 fingerprint
  of the production release signing certificate (verified against
  `apksigner verify --print-certs` in `build`, `build-wear`, and `release`).

In `app/build.gradle.kts`, `signingConfigs.release` is created only when
`RELEASE_KEYSTORE_PATH`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and
`RELEASE_KEY_PASSWORD` are all non-blank. Local `:app:assembleRelease` builds
without those variables remain unsigned (`app-release-unsigned.apk`), while
passing `-PrequireReleaseSigning=true` (as `publish.yml` does) fails the build
closed if any signing variable or the keystore file is missing. Debug builds
(`:app:assembleDebug`, `:app:testDebugUnitTest`) default to Android's standard
local `~/.android/debug.keystore` without requiring any secrets, and optionally
support an external debug keystore via `DEBUG_KEYSTORE_PATH`,
`DEBUG_KEYSTORE_PASSWORD`, `DEBUG_KEY_ALIAS`, and `DEBUG_KEY_PASSWORD` (as
Gradle properties or environment variables; the keystore file must live outside
the repository tree, and partial configuration fails fast). Release signing
remains strictly isolated from debug signing.

### Build performance & memory tuning

- **Debug ABI scoping (`-Plinkpoint.debugAbis`):** Debug builds default to
  `arm64-v8a` (instead of all four NDK ABIs) and CMake compiles native
  libraries with `-O1` in `Debug` builds while retaining `-O3` for `Release` /
  `RelWithDebInfo`. Pass `-Plinkpoint.debugAbis=x86_64` for emulator / GMD runs
  or `-Plinkpoint.debugAbis=arm64-v8a,x86_64` for multi-ABI debug builds.
  Release builds always package `arm64-v8a` and `armeabi-v7a`.
- **Test worker parallelism & memory tuning:** Unit test tasks across `:app`,
  `:core`, `:mockgrid`, and `:wear` cap `maxParallelForks` at `2` by default
  (and `1` on `<= 10 GiB` hosts for Robolectric suites) so parallel JVM test
  forks do not exhaust container memory. High-RAM workstations can tune test
  forks or per-module test heaps via `-Plinkpoint.maxTestForks=<N>`,
  `-Plinkpoint.wearTestMaxParallelForks=<N>`,
  `-Plinkpoint.appTestMaxHeapSize=<size>`,
  `-Plinkpoint.coreTestMaxHeapSize=<size>`,
  `-Plinkpoint.mockgridTestMaxHeapSize=<size>`, and
  `-Plinkpoint.wearTestMaxHeapSize=<size>`.

**Migrating from `debug.keystore` builds:** Users who previously installed an
APK signed with the retired `debug.keystore` certificate must perform a
one-time uninstall before installing a release signed with the private release
key. Every subsequent release signed with the private release key updates in
place.

## If a publish fails

Open the failed run in the Actions tab — the step that failed is the
diagnosis, and any failing JUnit XML or Android Lint reports are attached
as the `publish-failure-reports-<run number>` workflow artifact. Common causes: a
failing `:core` or `:app` unit test or new Android Lint error (fix the
issue locally with `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug --dependency-verification=strict`),
a missing `gradlew` execute bit (guarded by `.githooks/pre-commit` and
`chmod +x` in CI), a dependency verification failure after upgrading a
library or plugin in `gradle/libs.versions.toml` (for open Dependabot Gradle
PRs on `dependabot/gradle/*`, maintainers can run
`.github/workflows/refresh-verification-metadata.yml` by triggering
`workflow_dispatch` with `pr_number` from the Actions tab or
`gh workflow run refresh-verification-metadata.yml -f pr_number=<PR>`;
otherwise refresh `gradle/verification-metadata.xml` and
`gradle/verification-keyring.keys` locally with
`./gradlew :build-logic:compileKotlin :build-logic:compileTestKotlin :wear-contract:compileTestKotlin :test-support:compileTestKotlin :core:compileTestKotlin :core:compileSettingsTestKotlin :core:compileBenchmarkTestKotlin :core:compileLiveTestKotlin :mockgrid:compileTestKotlin resolveVerificationDependencies :viewer-contracts:compileDebugUnitTestKotlin :viewer-contracts:compileReleaseKotlin :world:compileDebugUnitTestKotlin :world:compileDebugTestFixturesKotlin :world:compileReleaseKotlin :viewer-data:compileDebugUnitTestKotlin :viewer-data:compileReleaseKotlin :media-audio:compileDebugUnitTestKotlin :media-audio:compileReleaseKotlin :viewer-host:compileDebugUnitTestKotlin :viewer-host:compileReleaseKotlin :viewer-theme:compileDebugUnitTestKotlin :viewer-theme:compileReleaseKotlin :viewer-ui-state:compileDebugUnitTestKotlin :viewer-ui-state:compileDebugTestFixturesKotlin :viewer-ui-state:compileReleaseKotlin :viewer-ui-components:compileDebugUnitTestKotlin :viewer-ui-components:compileReleaseKotlin :viewer-host-ui:compileDebugUnitTestKotlin :viewer-host-ui:compileReleaseKotlin :feature-build-studio:compileDebugUnitTestKotlin :feature-build-studio:compileReleaseKotlin :feature-settings:compileDebugUnitTestKotlin :feature-settings:compileReleaseKotlin :feature-inventory:compileDebugUnitTestKotlin :feature-inventory:compileReleaseKotlin :feature-social:compileDebugUnitTestKotlin :feature-social:compileReleaseKotlin :feature-world-tools:compileDebugUnitTestKotlin :feature-world-tools:compileReleaseKotlin :compose-test-support:compileDebugUnitTestKotlin :compose-test-support:compileReleaseKotlin :app:checkDebugAarMetadata :app:checkReleaseAarMetadata :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :wear:checkDebugAarMetadata :wear:checkReleaseAarMetadata :wear:compileDebugUnitTestKotlin :wear:compileReleaseKotlin :macrobenchmark:compileBenchmarkKotlin --write-verification-metadata pgp,sha256 --export-keys -Dorg.gradle.unsafe.isolated-projects=false --no-configuration-cache --no-build-cache`,
restore `<key-servers enabled="false"/>` with group-scoped `<trusted-keys>` and
multi-OS `aapt2` SHA-256 digests, and re-verify with
`--dependency-verification=strict`), or Maven Central rate-limiting on a cold
cache (`gradle/actions/setup-gradle@v6.5.0` persists the Gradle wrapper
distribution, Maven artifacts, and `--build-cache` task outputs across runs
alongside `actions/cache@v5` for Android SDK `platforms;android-37.0` and
`build-tools;37.0.0`, while SDK licenses are re-accepted on every run;
re-run the workflow if an initial cold populate hits HTTP 429).
