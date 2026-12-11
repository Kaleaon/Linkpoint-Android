# Automatic publishing & CI

Linkpoint-Android verifies every pull request and publishes releases automatically from `main`. There is no manual release step.

## Continuous integration (`.github/workflows/ci.yml`)

Every `pull_request` and `push` to `main` (including documentation-only PRs so required branch-protection checks never hang) runs two isolated read-only jobs with per-PR concurrency cancellation:

1. **Core & MockGrid JVM Tests** — `./gradlew :core:test :mockgrid:classes --continue --build-cache --no-daemon`
2. **Android App Unit Tests, Lint & Debug APK** — `./gradlew :app:testDebugUnitTest :app:checkDebugAarMetadata :app:checkReleaseAarMetadata :app:lintDebug :app:assembleDebug --continue --build-cache --no-daemon`

Both workflows pin every external GitHub Action to a full 40-character commit SHA (enforced in CI and `.githooks/pre-commit` by `./tools/ci/check_pinned_actions.sh`). They cache Gradle state via SHA-pinned `gradle/actions/setup-gradle` and cache `$ANDROID_HOME/platforms/android-37.0` + `$ANDROID_HOME/build-tools/37.0.0` via SHA-pinned `actions/cache` (re-accepting SDK licenses on every run while skipping `sdkmanager` package downloads on cache hits). On failure, JUnit XML and Android Lint reports are uploaded as workflow artifacts.

Dependabot (`.github/dependabot.yml`) opens grouped weekly pull requests for both the `github-actions` and `gradle` ecosystems so pinned commit SHAs, version comments, and Gradle dependencies stay current automatically.

To enable the matching local `pre-commit` and `pre-push` guardrails (which run local checks before committing and reject direct pushes to `refs/heads/main`) in your clone (or run `./tools/ci/check_pinned_actions.sh` directly):

```sh
./gradlew installGitHooks   # or: git config core.hooksPath .githooks
./tools/ci/check_pinned_actions.sh
```

## Branch protection (`main` ruleset)

`main` is intended to be protected by a GitHub repository ruleset targeting `refs/heads/main` with:

- Pull requests required before merging
- Force pushes and branch deletions blocked
- Required status checks from `.github/workflows/ci.yml`:
  - `Core & MockGrid JVM Tests`
  - `Android App Unit Tests, Lint & Debug APK`
- Admin/actor bypass disabled (`bypass_actors: []`)

To create or verify the ruleset via GitHub CLI (`gh`):

```sh
gh api --method POST repos/Kaleaon/Linkpoint-Android/rulesets --input - <<'EOF'
{
  "name": "Protect main",
  "target": "branch",
  "enforcement": "active",
  "bypass_actors": [],
  "conditions": {
    "ref_name": {
      "include": ["refs/heads/main"],
      "exclude": []
    }
  },
  "rules": [
    { "type": "deletion" },
    { "type": "non_fast_forward" },
    {
      "type": "pull_request",
      "parameters": {
        "required_approving_review_count": 0,
        "dismiss_stale_reviews_on_push": false,
        "require_code_owner_review": false,
        "require_last_push_approval": false,
        "required_review_thread_resolution": false
      }
    },
    {
      "type": "required_status_checks",
      "parameters": {
        "strict_required_status_checks_policy": false,
        "required_status_checks": [
          { "context": "Core & MockGrid JVM Tests" },
          { "context": "Android App Unit Tests, Lint & Debug APK" }
        ]
      }
    }
  ]
}
EOF

# Verify active rulesets
gh api repos/Kaleaon/Linkpoint-Android/rulesets
```

## Automatic release publishing (`.github/workflows/publish.yml`)

`.github/workflows/publish.yml` defaults to `permissions: contents: read` and splits building and publishing across two jobs:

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
     `:app:lintDebug`, and `:app:assembleRelease` (which also runs
     `checkReleaseAarMetadata` and release lint checks), signed with the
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
