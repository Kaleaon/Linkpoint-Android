# Automatic publishing

Linkpoint-Android publishes itself. There is no manual release step.

## How it works

`.github/workflows/publish.yml` runs on GitHub Actions:

1. **Trigger** — every push to `main` that changes code or build files.
   Pushes that only touch Markdown or `docs/` do not publish.
   The workflow can also be run by hand from the Actions tab
   ("Publish Android release" → "Run workflow").
2. **Test & Lint** — `./gradlew :core:test`, `./gradlew :app:testDebugUnitTest`,
   and `./gradlew :app:lintDebug` must pass, or nothing is published.
2. **Test** — `./gradlew :core:test --build-cache --no-daemon` must pass,
   or nothing is published.
3. **Version** — the workflow stamps the build with
   `versionName = 2.0.0.<run number>` and
   `versionCode = 1000 + <run number>` (passed to Gradle as
   `-PlinkpointVersionCode` / `-PlinkpointVersionName`; see
   `app/build.gradle.kts`). The code strictly increases, so each APK
   installs as an update over the previous one.
4. **Build & sign** — `./gradlew :app:assembleRelease --build-cache --no-daemon`,
   signed with the shared `debug.keystore` at the repo root (see below), runs
   inside an unprivileged `build` job (`contents: read`). It emits both
   `Linkpoint-<versionName>.apk` and `Linkpoint-<versionName>.apk.sha256`
   as a versioned workflow artifact (`linkpoint-release-apk-<run number>`).
5. **Attest & publish** — an isolated `release` job (`contents: write`,
   `attestations: write`, `id-token: write`, with no repository checkout)
   generates a SLSA build provenance attestation for
   `Linkpoint-<versionName>.apk` and creates a GitHub Release tagged
   `v<versionName>` (marked *latest*) with both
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
diagnosis. Common causes: a failing core test (fix the test or the code),
a missing `gradlew` execute bit (the workflow `chmod +x`s it itself), or
Maven Central rate-limiting on a cold cache (`gradle/actions/setup-gradle`
persists the Gradle wrapper distribution, Maven artifacts, and `--build-cache`
task outputs across runs alongside `actions/cache` for Android SDK
`platforms;android-37.0` and `build-tools;37.0.0`, while SDK licenses are
re-accepted on every run; re-run the workflow if an initial cold populate
hits HTTP 429).
