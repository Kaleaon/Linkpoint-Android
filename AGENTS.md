# Agent notes for `Linkpoint-Android`

Native Android port of Linkpoint (Kotlin, Compose, Filament).

Read `README.md` first: it lists what is implemented, what is
verified and by what, and what is not done (voice has not run live; the Filament view has not run on a physical device).

## Run the tests, lint, and build checks

CI (`.github/workflows/ci.yml`) runs every non-skipped unit test, module build target, AAR metadata check, and Android Lint gate on every pull request and `main` push. Run the exact same suite locally before committing or opening a PR:

- Full CI check suite (all modules + lint + debug APK):
  `./gradlew :core:test :app:testDebugUnitTest :mockgrid:classes :app:lintDebug :app:assembleDebug --build-cache`
- Individual checks:
  - Core JVM protocol & decoder unit tests (includes a fake grid over real sockets): `./gradlew :core:test`
  - App unit tests: `./gradlew :app:testDebugUnitTest`
  - MockGrid compilation: `./gradlew :mockgrid:classes`
  - Android Lint (enforces `abortOnError = true` against `app/lint-baseline.xml`; never baseline or suppress `Error`/`Fatal` issues such as `RestrictedApi`): `./gradlew :app:lintDebug`
  - AAR metadata compatibility checks (`compileSdk = 37`, `targetSdk = 35`): `./gradlew :app:checkDebugAarMetadata :app:checkReleaseAarMetadata`
  - Debug APK: `./gradlew :app:assembleDebug`
- Against a REAL OpenSim, fully automated (downloads and configures OpenSim, creates an account, loads an OAR, runs the tests, stops it):
  `python3 tools/opensim/live.py` (add `--big` for a 770 MB real-world OAR, `--oar PATH` for your own, `--keep` to leave OpenSim up).
  Needs `dotnet-sdk-8.0` and `libgdiplus`. Exit code is the result; `LIVE ...` lines in the Gradle output show what was measured.
- Live tests are in `core/src/test/kotlin/app/linkpoint/core/OpenSimLiveTest.kt` and skip themselves unless `OPENSIM_LOGIN_URL` is set.

## Pre-commit hook

Enable the tracked Git pre-commit guardrail once per clone so `gradlew` permissions, binary test fixtures, unit tests, and Android Lint run automatically before each commit:

```sh
git config core.hooksPath .githooks
```

## Conventions

- Unknown values are shown as "—", never invented (repo FAKE_DATA_POLICY).
- Do not claim rendering works without running it: only compile-verification exists for `app/.../world/`.
- Do not `pkill -f` a pattern that appears in your own command line (it kills your shell); use `pkill -x name` or PIDs.

## Environment notes (learned the hard way)

- Maven Central answers HTTP 429 in bursts from some sandboxes; just retry the Gradle command after a minute (it resumes from what it downloaded).
- To compile the app module you need the Android SDK (`compileSdk = 37`, `targetSdk = 35`, `minSdk = 26`): install `cmdline-tools` and run `sdkmanager "platforms;android-37.0" "build-tools;37.0.0"` (note the `.0` — there is no plain `android-37` package), then export `ANDROID_HOME=...` or put `sdk.dir=...` in `local.properties` (git-ignored). Toolchain: AGP 9.1.1 / Gradle 9.3.1 / Kotlin 2.4.0; AGP 9 has built-in Kotlin, so do NOT apply the `org.jetbrains.kotlin.android` plugin in `app/`. `./gradlew :app:assembleDebug` then works; nothing in `app/` renders on screen without a device or emulator.
- Live OpenSim tests: `python3 tools/opensim/live.py` (see the README). `--no-tests` leaves OpenSim running so you can probe it; a test written with `eventually { <boolean> }` returns at once on `false` because `false` is non-null — use `until { }` or `takeIf`.
- OpenSim's own source (github.com/opensim/opensim, raw files) is the quickest way to learn why it ignores something in an OAR.
