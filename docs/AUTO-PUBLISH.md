# Automatic publishing & CI

Linkpoint-Android verifies every pull request and publishes releases automatically from `main`. There is no manual release step.

## Continuous integration (`.github/workflows/ci.yml`)

Every `pull_request` and `push` to `main` (including documentation-only PRs so required branch-protection checks never hang) runs two isolated read-only jobs with per-PR concurrency cancellation:

1. **Core & MockGrid JVM Tests** — `./gradlew :core:test :mockgrid:classes --continue --build-cache --no-daemon`, followed by `:mockgrid:runOar` writing `${RUNNER_TEMP:-/tmp}/linkpoint-test.oar` and verifying a non-empty `.oar` archive (exercising `/mock/` classpath assets at runtime)
2. **Android App Unit Tests, Lint & Debug APK** — `./gradlew :app:testDebugUnitTest :app:checkDebugAarMetadata :app:checkReleaseAarMetadata :app:lintDebug :app:assembleDebug --continue --build-cache --no-daemon`

Both workflows pin every external GitHub Action to a full 40-character commit SHA (enforced in CI and `.githooks/pre-commit` by `./tools/ci/check_pinned_actions.sh`). They cache Gradle state via SHA-pinned `gradle/actions/setup-gradle` and cache `$ANDROID_HOME/platforms/android-37.0` + `$ANDROID_HOME/build-tools/37.0.0` via SHA-pinned `actions/cache` (re-accepting SDK licenses on every run while skipping `sdkmanager` package downloads on cache hits). On failure, JUnit XML and Android Lint reports are uploaded as workflow artifacts.

Dependabot (`.github/dependabot.yml`) opens grouped weekly pull requests for both the `github-actions` and `gradle` ecosystems so pinned commit SHAs, version comments, and Gradle dependencies stay current automatically.

To enable the matching local pre-commit guardrail in your clone (or run `./tools/ci/check_pinned_actions.sh` directly):

```sh
./gradlew installGitHooks   # or: git config core.hooksPath .githooks
./tools/ci/check_pinned_actions.sh
```

## OpenSim live protocol verification (`.github/workflows/opensim-live.yml`)

`.github/workflows/opensim-live.yml` runs with `permissions: contents: read` and per-PR concurrency cancellation to verify multi-region protocol behavior against a real two-region OpenSim `0.9.3.0` standalone grid (`Test Isle` and `Neighbour Isle`):

1. **Path-aware triggers without stalled checks** — runs on `pull_request`, `push` to `main`, a nightly `schedule`, and manual `workflow_dispatch` (with a `big_oar` boolean input). Instead of top-level `paths` filters (which stall required branch checks when skipped), a `changes` job inspects changed files and enables simulator boot only when commits touch `core/`, `mockgrid/`, `tools/opensim/`, Gradle build configs, or `.github/workflows/opensim-live.yml`.
2. **Always-running gate job (`OpenSim Live Gate`)** — `opensim-live-gate` runs with `if: always()` and reports success when `opensim-live` passes or is intentionally skipped (for `app/`-only or `docs/`-only PRs), so branch protection can safely require it.
3. **Simulator environment & caching** — installs JDK 21, `.NET 8`, and `libgdiplus`, caches `~/.cache/linkpoint-opensim/opensim-0.9.3.0.zip` and (on `--big` runs) `~/.cache/linkpoint-opensim/OAR-Furniture_Vault(1X1).tgz` under separate SHA-pinned `actions/cache` keys, and executes `python3 tools/opensim/live.py` (or `--big` on nightly schedules and `big_oar: true` dispatches). On failure, `/tmp/linkpoint-opensim/opensim.log` and JUnit XML/HTML reports are uploaded under a unique artifact name.
4. **Local parity** — run `python3 tools/opensim/live.py` locally (with `--big`, `--oar PATH`, `--keep`, `--no-tests`, or `--tests PATTERN`). The runner builds the test OAR via `:mockgrid:runOar` and exports `OPENSIM_LOGIN_URL`, `OPENSIM_REGION="Test Isle"`, and two test accounts, running the `OpenSimLiveTest`, `OpenSimLiveSessionTest`, and `OpenSimLiveSocialTest` suites by default (the experimental `MaterialIdsOpenSimLiveTest` `0x80` probe remains intact and can be invoked explicitly via `--tests '*MaterialIdsOpenSimLiveTest*'`). `SecondLifeLiveTest` is intentionally excluded from pull request workflows so untrusted forks never access Second Life credentials.

## Automatic release publishing (`.github/workflows/publish.yml`)

`.github/workflows/publish.yml` defaults to `permissions: contents: read` and splits building, publishing, and README updates across three jobs:

1. **Trigger** — every push to `main` that changes code or build files.
   Pushes that only touch Markdown or `docs/` do not publish.
   The workflow can also be run by hand from the Actions tab
   ("Publish Android release" → "Run workflow").
2. **`build` job (`contents: read`)** —
   - Stamps the build with `versionName = 2.0.<run number - 102>` (tag `v2.0.0.<run number>`) and
     `versionCode = 1000 + <run number>` (passed to Gradle via `env:` as
     `-PlinkpointVersionCode` / `-PlinkpointVersionName`; see
     `app/build.gradle.kts`). The code strictly increases, so each APK
     installs as an update over the previous one.
   - Runs `:core:test`, `:app:testDebugUnitTest`, `:mockgrid:classes`,
     `:app:lintDebug`, `:app:assembleRelease` (which also runs
     `checkReleaseAarMetadata` and release lint checks), and `:mockgrid:runOar`
     (verifying a non-empty `.oar` archive output), signed with the
     shared `debug.keystore` at the repo root.
   - Emits both `Linkpoint-<versionName>.apk` and
     `Linkpoint-<versionName>.apk.sha256` as a versioned workflow artifact
     (`linkpoint-release-apk-<run number>`) after verifying `sha256sum -c`.
3. **`release` job (`needs: build`; scoped to `contents: write`, `attestations: write`, `id-token: write`)** —
   - Runs in an isolated workspace **without** checking out repository code
     or build scripts and executes zero third-party actions.
   - Downloads the build artifact with SHA-pinned `actions/download-artifact`
     and re-verifies `sha256sum -c`.
   - Generates a SLSA build provenance attestation for
     `Linkpoint-<versionName>.apk` with SHA-pinned `actions/attest-build-provenance`.
   - Verifies both `Linkpoint-<versionName>.apk` and
     `Linkpoint-<versionName>.apk.sha256` exist on disk, then creates a
     GitHub Release tagged `v2.0.0.<run number>` (marked *latest*) using the
     preinstalled GitHub CLI (`gh release create --latest --generate-notes`)
     with all dynamic metadata passed strictly through `env:`. Both files are
     attached alongside the SHA-256 and SLSA verification notes, and
     auto-generated notes list the commits and PRs in the release.
4. **`update-readme` job (`needs: [build, release]`; scoped to `contents: write`)** —
   - Checks out `main` with SHA-pinned `actions/checkout`, updates the
     `LATEST-RELEASE` block in `README.md` to point at the new display
     version and `v2.0.0.<run number>` tag, and pushes a `[skip ci]` commit
     back to `origin/main` (retrying on concurrent pushes).

The newest build is always at:
<https://github.com/Kaleaon/Linkpoint-Android/releases/latest>

Every build ever published is at:
<https://github.com/Kaleaon/Linkpoint-Android/releases>

## Verifying a downloaded APK

Download both `Linkpoint-<versionName>.apk` and
`Linkpoint-<versionName>.apk.sha256` from the release page, then verify
the SHA-256 checksum and GitHub Actions SLSA build provenance attestation:

```sh
sha256sum -c Linkpoint-<versionName>.apk.sha256
gh attestation verify Linkpoint-<versionName>.apk --repo Kaleaon/Linkpoint-Android
```

## Installing and updating on Android

1. Download `Linkpoint-<versionName>.apk` from the *latest* release on
   your phone or Quest.
2. Open it and tap **Install** (or **Update** if Linkpoint is already
   installed — Android preserves your saved login, settings, and cache
   because the signing key matches and `versionCode` is higher).
3. On Quest (Horizon OS), sideload with `adb install -r Linkpoint-*.apk`
   or SideQuest.

## Signing key

Every published APK is signed with `debug.keystore` at the repository
root (standard Android debug credentials, committed intentionally with a
`!debug.keystore` exception in `.gitignore`). Keep that file intact so
future releases continue to install in place over older ones without
requiring an uninstall.

If Linkpoint is ever distributed through Google Play or the Meta Horizon
Store, generate a private upload keystore, store it in GitHub Actions
secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`), and wire `signingConfigs.release` in
`app/build.gradle.kts` to read them — users on the debug-signed side-load
track will need a one-time uninstall when switching tracks, and never
again after.

## If a publish fails

Open the failed run in the Actions tab — the step that failed is the
diagnosis, and any failing JUnit XML or Android Lint reports are attached
as the `publish-failure-reports-<run number>` workflow artifact. Common causes: a
failing `:core` or `:app` unit test or new Android Lint error (fix the
issue locally with `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug`),
a missing `gradlew` execute bit (guarded by `.githooks/pre-commit` and
`chmod +x` in CI), or Maven Central rate-limiting on a cold cache
(`gradle/actions/setup-gradle` persists the Gradle wrapper distribution,
Maven artifacts, and `--build-cache` task outputs across runs alongside
`actions/cache` for Android SDK `platforms;android-37.0` and
`build-tools;37.0.0`, while SDK licenses are re-accepted on every run;
re-run the workflow if an initial cold populate hits HTTP 429).
