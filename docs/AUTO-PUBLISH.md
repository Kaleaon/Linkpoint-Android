# Automatic publishing & CI

Linkpoint-Android verifies every pull request and publishes releases automatically from `main`. There is no manual release step.

## Continuous integration (`.github/workflows/ci.yml`)

Every `pull_request` and `push` to `main` (including documentation-only PRs so required branch-protection checks never hang) runs two isolated read-only jobs with per-PR concurrency cancellation:

1. **Core & MockGrid JVM Tests** — `./gradlew :core:test :mockgrid:classes --continue --build-cache --no-daemon`
2. **Android App Unit Tests, Lint & Debug APK** — `./gradlew :app:testDebugUnitTest :app:checkDebugAarMetadata :app:checkReleaseAarMetadata :app:lintDebug :app:assembleDebug --continue --build-cache --no-daemon`

Both workflows cache Gradle state via `gradle/actions/setup-gradle@v5` and cache `$ANDROID_HOME/platforms/android-37.0` + `$ANDROID_HOME/build-tools/37.0.0` via `actions/cache@v5` (re-accepting SDK licenses on every run while skipping `sdkmanager` package downloads on cache hits). On failure, JUnit XML and Android Lint reports are uploaded as workflow artifacts.

To enable the matching local pre-commit guardrail in your clone:

```sh
git config core.hooksPath .githooks
```

## Automatic release publishing (`.github/workflows/publish.yml`)

`.github/workflows/publish.yml` defaults to `permissions: contents: read` and splits building from publishing across two jobs:

1. **Trigger** — every push to `main` that changes code or build files.
   Pushes that only touch Markdown or `docs/` do not publish.
   The workflow can also be run by hand from the Actions tab
   ("Publish Android release" → "Run workflow").
2. **`build` job (`contents: read`)** —
   - Stamps the build with `versionName = 2.0.0.<run number>` and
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
     or build scripts.
   - Downloads the build artifact and re-verifies `sha256sum -c`.
   - Generates a SLSA build provenance attestation for
     `Linkpoint-<versionName>.apk` with `actions/attest-build-provenance@v3`.
   - Creates a GitHub Release tagged `v<versionName>` (marked *latest*)
     via `softprops/action-gh-release@v3` with both
     `Linkpoint-<versionName>.apk` and `Linkpoint-<versionName>.apk.sha256`
     attached and the SHA-256 in the release notes. Auto-generated notes list
     the commits and PRs in the release.

The newest build is always at:
<https://github.com/Kaleaon/Linkpoint-Android/releases/latest>

## Verifying a release

Download `Linkpoint-<versionName>.apk` and
`Linkpoint-<versionName>.apk.sha256` into the same directory, then verify
the SHA-256 checksum and the GitHub SLSA build provenance attestation:

```sh
sha256sum -c Linkpoint-<versionName>.apk.sha256
gh attestation verify Linkpoint-<versionName>.apk --repo Kaleaon/Linkpoint-Android
```

## Signing key

`debug.keystore` (repo root) is the project's **shared debug keystore**:
alias `androiddebugkey`, passwords `android` — the standard Android debug
credentials. It is committed deliberately (`.gitignore` has an explicit
`!debug.keystore` exception) so CI, Google AI Studio, and local builds all
sign with the same key (SHA-256 fingerprint
`BD:1F:90:8D:53:B8:CD:33:BB:C5:7C:BA:96:87:91:A2:DF:E2:19:CF:82:99:CB:17:B4:A5:30:FE:CE:52:14:87`).

That is what makes update-in-place work: Android only accepts an update
when the signature matches and the versionCode is higher. A build signed
with any other key (for example a private AI Studio keystore) will refuse
to install over a published build — uninstall first, once.

This is a debug key, not a store key. If Linkpoint ever ships through
Google Play or another store, generate a private release keystore, move
it into GitHub Actions secrets, point the release build type at it, and
expect existing installs to need a one-time uninstall for the signature
change.

## If a publish fails

Open the failed run in the Actions tab — the step that failed is the
diagnosis, and any failing JUnit XML or Android Lint reports are attached
as the `publish-failure-reports-<run number>` workflow artifact. Common causes: a
failing `:core` or `:app` unit test or new Android Lint error (fix the
issue locally with `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug`),
a missing `gradlew` execute bit (guarded by `.githooks/pre-commit` and
`chmod +x` in CI), or Maven Central rate-limiting on a cold cache
(`gradle/actions/setup-gradle@v5` persists the Gradle wrapper distribution,
Maven artifacts, and `--build-cache` task outputs across runs alongside
`actions/cache@v5` for Android SDK `platforms;android-37.0` and
`build-tools;37.0.0`, while SDK licenses are re-accepted on every run;
re-run the workflow if an initial cold populate hits HTTP 429).
