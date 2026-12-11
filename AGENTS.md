# Agent notes for `Linkpoint-Android`

Native Android port of Linkpoint (Kotlin, Compose, Filament).

Read `README.md` first: it lists what is implemented, what is
verified and by what, and what is not done (voice has not run live; the app
and its Filament view do run on physical devices — several testers run the
published APKs and report they work well).

## Run the tests, lint, and guardrails

CI (`.github/workflows/ci.yml`) runs every non-skipped unit test, module build target, `:mockgrid:runOar` OAR archive generation check, AAR metadata check, Android Lint gate, and workflow SHA-pinning check on every pull request and `main` push. Run the exact same suite locally before committing or opening a PR:

- Full CI check suite (Kotlin style + all modules + AAR metadata + lint + debug APK):
  `./gradlew spotlessCheck :core:test :app:testDebugUnitTest :mockgrid:classes :app:checkDebugAarMetadata :app:checkReleaseAarMetadata :app:lintDebug :app:assembleDebug --build-cache`
- Individual checks:
  - Workflow SHA-pinning guardrail: `./tools/ci/check_pinned_actions.sh`
  - Kotlin style check on modified `.kt`/`.kts` files (Spotless + ktlint + `.editorconfig`, ratcheted from `origin/main`): `./gradlew spotlessCheck` (auto-format modified files with `./gradlew spotlessApply`)
  - Core JVM protocol & decoder unit tests (includes a fake grid over real sockets): `./gradlew :core:test`
  - App JVM unit tests: `./gradlew :app:testDebugUnitTest`
  - MockGrid compilation & OAR archive generation check (exercises `/mock/` classpath assets and writes a non-empty `.oar`): `./gradlew :mockgrid:classes` and `./gradlew :mockgrid:runOar --args=/tmp/linkpoint-test.oar`
  - Android Lint (strict: `abortOnError = true`, `warningsAsErrors = true`, `checkReleaseBuilds = true`, backed by `app/lint-baseline.xml`): `./gradlew :app:lintDebug`
  - AAR metadata compatibility checks (`compileSdk = 37`, `targetSdk = 35`, Filament 1.81.0): `./gradlew :app:checkDebugAarMetadata :app:checkReleaseAarMetadata`
  - Debug APK: `./gradlew :app:assembleDebug`
- Against a REAL OpenSim, fully automated (downloads and configures OpenSim `0.9.3.0`, creates two accounts, builds and loads the generated OAR via `:mockgrid:runOar`, exports `OPENSIM_REGION="Test Isle"` alongside `OPENSIM_LOGIN_URL`, runs the `OpenSimLive*` suites, and stops it):
  `python3 tools/opensim/live.py` (add `--big` for the 770 MB real-world OAR, `--oar PATH` for your own, `--keep` to leave OpenSim up, `--no-tests` to boot without running tests, or `--tests PATTERN` to filter — e.g. `--tests '*MaterialIdsOpenSimLiveTest*'` for the experimental `0x80` probe).
  Needs `dotnet-sdk-8.0` (or .NET 8 runtime) and `libgdiplus`. Exit code is the result; `LIVE ...` lines in the Gradle output show what was measured.
- CI runs `tools/opensim/live.py` in `.github/workflows/opensim-live.yml` on pull requests and `main` pushes touching `core/`, `mockgrid/`, `tools/opensim/`, Gradle build configs, or the workflow file (with an always-running `OpenSim Live Gate` job so skipped UI/docs PRs still pass), and runs `--big` nightly and on manual dispatch (`big_oar: true`).
- Live tests live in `core/src/test/kotlin/app/linkpoint/core/*OpenSimLive*.kt` (`OpenSimLiveTest`, `OpenSimLiveSessionTest`, `OpenSimLiveSocialTest` run by default via `app.linkpoint.core.OpenSimLive*`; `MaterialIdsOpenSimLiveTest` is an opt-in `0x80` probe since OpenSim `0.9.3.0` does not echo `PARAMS_RENDER_MATERIAL` via UDP `ObjectExtraParams`) and skip themselves unless `OPENSIM_LOGIN_URL` is set (`OPENSIM_REGION` defaults to `Test Isle` via `tools/opensim/live.py`).

## Pre-commit hook

The `:installGitHooks` task runs automatically on the first local Gradle build (`:app:preBuild`, `:core:compileKotlin`, `:mockgrid:compileKotlin`) whenever `.git` is present and `CI` is unset. It configures `core.hooksPath = .githooks` and ensures `gradlew` and `.githooks/*` are executable. You can also run it manually:

```sh
./gradlew installGitHooks   # or: git config core.hooksPath .githooks
```

`.githooks/pre-commit` enforces `100755` executable mode on `gradlew`, `.githooks/*`, and `tools/**/*.sh`, guards binary J2K fixtures against UTF-8 corruption, and runs `spotlessCheck` alongside unit tests, compilation, AAR metadata checks, and Android Lint. Run the pre-commit guardrail directly at any time: `./.githooks/pre-commit`

## Conventions

- Unknown values are shown as "—", never invented (repo FAKE_DATA_POLICY).
- Do not claim rendering works without running it: only compile-verification exists for `app/.../world/`.
- Do not suppress or baseline `RestrictedApi` or other `Error`/`Fatal` Android Lint checks; fix errors directly and keep `targetSdk = 35` unchanged unless Android 16/17 target behavior rules have been explicitly audited.
- Do not `pkill -f` a pattern that appears in your own command line (it kills your shell); use `pkill -x name` or PIDs.

## Environment notes (learned the hard way)

- Maven Central answers HTTP 429 in bursts from some sandboxes; just retry the Gradle command after a minute (it resumes from what it downloaded).
- To compile and lint the app module (`compileSdk = 37`, `targetSdk = 35`, `minSdk = 26`) you need the Android SDK (platform 37, build-tools 37): install `cmdline-tools`, accept licenses (`yes | sdkmanager --licenses`), and run `sdkmanager "platforms;android-37.0" "build-tools;37.0.0"` (note the `.0` — there is no plain `android-37` package), then export `ANDROID_HOME=...` or put `sdk.dir=...` in `local.properties` (git-ignored). Toolchain: AGP 9.1.1 / Gradle 9.3.1 / Kotlin 2.4.0; AGP 9 has built-in Kotlin, so do NOT apply the `org.jetbrains.kotlin.android` plugin in `app/`. `./gradlew :app:assembleDebug` and `./gradlew :app:lintDebug` then work; nothing in `app/` renders on screen without a device or emulator.
- Live OpenSim tests: `python3 tools/opensim/live.py` (see the README). `--no-tests` leaves OpenSim running so you can probe it; a test written with `eventually { <boolean> }` returns at once on `false` because `false` is non-null — use `until { }` or `takeIf`.
- OpenSim's own source (github.com/opensim/opensim, raw files) is the quickest way to learn why it ignores something in an OAR.
