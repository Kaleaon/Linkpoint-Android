# Slim Import Build (`import-build`) & Separated Test Suite (`tests-only`)

`Kaleaon/Linkpoint-Android` on `main` holds thousands of tracked files (covering production sources plus unit, Robolectric, instrumentation, live OpenSim, and benchmark test suites, CI/tooling scripts, and docs; run `python3 tools/ci/export_sync_branches.py --source-dir . --output-dir /tmp/export-check --dry-run` for live `import-build` and `tests-only` per-branch counts plus generated `SYNC_MANIFEST.json`). External workspace importers that cap repositories at **1,000 files** truncate alphabetically mid-way through `app/src/test/`, dropping `wear-contract/`, `core/`, `viewer-contracts/`, `world/`, `viewer-data/`, `media-audio/`, `viewer-host/`, `viewer-theme/`, `viewer-ui-state/`, `viewer-ui-components/`, `viewer-host-ui/`, `feature-build-studio/`, `feature-settings/`, `feature-inventory/`, `feature-social/`, `feature-world-tools/`, and root Gradle files (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`).

To keep external importers working cleanly and keep app build work minimal without disrupting normal development or CI on `main`, this repository automatically maintains two companion branches mirrored from `main`:

- **`import-build`**: a clean, buildable, production-only tree (canonical allowlist and exclusions in `tools/ci/import_build_manifest.py`; no file-count ceiling is enforced).
- **`tests-only`**: all separated test suites, `testFixtures`, `liveTest`, `benchmarkTest`, `mockgrid`, and `test-vectors`, plus a deterministic `SYNC_MANIFEST.json` recording the exact `main` source SHA.

Both branches are explicitly protected from pruning in `.github/workflows/branch-hygiene.yml`, `.github/rulesets/sync-branches-protection.json`, and `tools/ci/prune_merged_branches.py`.

## Using `import-build`

Point a workspace importer at the **`import-build`** branch of `Kaleaon/Linkpoint-Android`.

### What is included vs. excluded
Selection is defined in one canonical allowlist (`tools/ci/import_build_manifest.py`):

- **Included:** `app/src/main/` (excluding `app/src/main/design-tokens/`), `app/src/debug/`, `build-logic/` (excluding `build-logic/src/test/`), `config/compose-stability/`, `wear-contract/src/main/`, `core/src/main/`, `core/src/mcpSchema/`, `viewer-contracts/src/main/`, `world/src/main/`, `viewer-data/src/main/`, `media-audio/src/main/`, `viewer-host/src/main/`, `viewer-theme/src/main/`, `viewer-ui-state/src/main/`, `viewer-ui-components/src/main/`, `viewer-host-ui/src/main/`, `feature-build-studio/src/main/`, `feature-settings/src/main/`, `feature-inventory/src/main/`, `feature-social/src/main/`, `feature-world-tools/src/main/`, `gradle/`, `materials/` (Filament `.mat` shader sources and `materials/include/*.glsl` headers, excluding `materials/README.md`), Filament material compilation helpers (`tools/compile_materials.sh`, `tools/ci/filament_matc.sha256`, `tools/ci/setup_filament_matc.sh`), and root/module build files (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `app/build.gradle.kts`, `app/google-services.json`, `wear-contract/build.gradle.kts`, `core/build.gradle.kts`, `viewer-contracts/build.gradle.kts`, `world/build.gradle.kts`, `viewer-data/build.gradle.kts`, `media-audio/build.gradle.kts`, `viewer-host/build.gradle.kts`, `viewer-theme/build.gradle.kts`, `viewer-ui-state/build.gradle.kts`, `viewer-ui-components/build.gradle.kts`, `viewer-host-ui/build.gradle.kts`, `feature-build-studio/build.gradle.kts`, `feature-settings/build.gradle.kts`, `feature-inventory/build.gradle.kts`, `feature-social/build.gradle.kts`, `feature-world-tools/build.gradle.kts`, `LICENSE`, `.gitignore`, `.gitattributes`).
- **Explicit manifest exclusions (`IMPORT_BUILD_EXCLUDED_PREFIXES` / `IMPORT_BUILD_EXCLUDED_EXACT_FILES`):** `app/src/main/design-tokens/` (design-token generator task is disabled in `import-build`), `build-logic/src/test/` (convention plugin unit tests, exported to `tests-only`), and `materials/README.md` (documentation not used by `matc`).
- **Excluded (kept separate from the app build):** `app/src/test/`, `app/src/androidTest/`, `app/src/benchmark/`, `app/src/benchmarkTest/`, `build-logic/src/test/`, `wear-contract/src/test/`, `core/src/test/`, `core/src/testFixtures/`, `core/src/liveTest/`, `core/src/benchmarkTest/`, `core/src/settingsTest/`, `viewer-contracts/src/test/`, `world/src/test/`, `world/src/testFixtures/`, `world/src/benchmarkTest/`, `viewer-data/src/test/`, `viewer-data/src/testFixtures/`, `viewer-data/src/benchmarkTest/`, `media-audio/src/test/`, `media-audio/src/benchmarkTest/`, `viewer-host/src/test/`, `viewer-host/src/testFixtures/`, `viewer-theme/src/test/`, `viewer-ui-state/src/test/`, `viewer-ui-state/src/testFixtures/`, `viewer-ui-components/src/test/`, `viewer-host-ui/src/test/`, `feature-build-studio/src/test/`, `feature-settings/src/test/`, `feature-inventory/src/test/`, `feature-social/src/test/`, `feature-world-tools/src/test/`, `wear/`, `macrobenchmark/`, `mockgrid/`, `test-vectors/`, `public/`, `.github/`, `.githooks/`, `tools/` (other than the three Filament material compilation files listed above), `docs/`, `.stitch/`, `.revyl/`, `.coderabbit.yaml`, `.editorconfig`.

### Lean builds (toolsets & checks separated from app build)
Gradle automatically detects when the workspace is a slim `import-build` checkout (absent `app/src/test/`, `viewer-contracts/src/test/`, `world/src/test/`, `viewer-data/src/test/`, `media-audio/src/test/`, `viewer-host/src/test/`, `viewer-theme/src/test/`, `viewer-ui-state/src/test/`, `viewer-ui-components/src/test/`, `viewer-host-ui/src/test/`, `feature-build-studio/src/test/`, `feature-settings/src/test/`, `feature-inventory/src/test/`, `feature-social/src/test/`, `feature-world-tools/src/test/`, `wear-contract/src/test/`, `core/src/test/`, and `mockgrid/` directories, or explicit `-Plinkpoint.importBuild=true`) and separates non-build toolsets and checks from building the app:

- Skips `:mockgrid`, `:wear`, `:macrobenchmark`, Spotless/ktlint plugin configuration, and `installGitHooks` task wiring.
- Skips test-only, Robolectric SDK, `compose-ui-test-manifest`, and instrumentation dependencies, plus Gradle Managed Device (`pixel6Api34Atd`) setup.
- Skips the design-token generator task (`generateDesignTokens`), host native C++ test tasks, and Android Lint tasks (`lint*`, including `lintVitalRelease`) during APK assembly.
- Restricts debug native CMake builds (OpenJPEG, texcomp, voice APM) to `arm64-v8a` by default (override with `-Plinkpoint.debugAbis=x86_64` for emulator builds or `-Plinkpoint.debugAbis=arm64-v8a,x86_64` for multi-ABI builds).
- Tunes `org.gradle.jvmargs=-Xmx2560m` and sets `org.gradle.workers.max=2` in the exported `import-build` `gradle.properties` (while `main` keeps `-Xmx5120m` for Android Lint and both keep `kotlin.daemon.jvmargs=-Xmx4g`) so parallel native CMake/clang and AAPT2 builds fit comfortably in 12 GB AI Studio containers.

Normal build tasks compile all `materials/*.mat` Filament shader sources (`git ls-files 'materials/*.mat' | wc -l`) at build time via `:app:compileFilamentMaterials` and package the compiled `assets/materials/*.filamat` bundles into the APK. Because compiled `.filamat` binaries are never committed to Git, assembling APKs requires the pinned Filament `matc` binary (matching `filament` in `gradle/libs.versions.toml`) to be available via `MATC`, `PATH`, or the cached toolchain installed by `./tools/ci/setup_filament_matc.sh` on Linux:

```sh
# Linux: install the verified pinned matc binary once
./tools/ci/setup_filament_matc.sh

./gradlew :wear-contract:compileKotlin :core:compileKotlin :viewer-contracts:compileDebugKotlin :world:compileDebugKotlin :viewer-data:compileDebugKotlin :media-audio:compileDebugKotlin :viewer-host:compileDebugKotlin :viewer-theme:compileDebugKotlin :viewer-ui-state:compileDebugKotlin :viewer-ui-components:compileDebugKotlin :viewer-host-ui:compileDebugKotlin :feature-build-studio:compileDebugKotlin :feature-settings:compileDebugKotlin :feature-inventory:compileDebugKotlin :feature-social:compileDebugKotlin :feature-world-tools:compileDebugKotlin :app:compileDebugKotlin --dependency-verification=strict
./gradlew :app:assembleDebug --dependency-verification=strict
./gradlew :app:assembleRelease --dependency-verification=strict
```

You can also run the same lean app-only build from a full `main` checkout by passing `-Plinkpoint.importBuild=true`:

```sh
./gradlew :app:assembleDebug -Plinkpoint.importBuild=true --dependency-verification=strict
```

### Reproducing the export locally

```sh
python3 tools/ci/export_sync_branches.py \
  --source-dir . \
  --output-dir /tmp/linkpoint-sync
```

This writes `/tmp/linkpoint-sync/import-build` and `/tmp/linkpoint-sync/tests-only` (including `SYNC_MANIFEST.json`), prints per-directory file-count breakdowns and verifies all required Gradle build files are present.

### Consolidated vendored OpenJPEG (`app/src/main/cpp/third_party/openjpeg/`)
OpenJPEG 2.5.3 is vendored as a deterministic sharded amalgamation:

- `app/src/main/cpp/third_party/openjpeg/openjp2_internal.h` (shared internal headers and full upstream input SHA-256 manifest)
- `app/src/main/cpp/third_party/openjpeg/openjp2_amalgam_01.c` .. `openjp2_amalgam_07.c` (7 balanced parallel C shards covering all 22 OpenJPEG translation units, with `t1.c` split across shards 06 and 07)
- `app/src/main/cpp/third_party/openjpeg/openjpeg.h` (public OpenJPEG header)
- `app/src/main/cpp/third_party/openjpeg/opj_config.h` (pinned version configuration header)
- `app/src/main/cpp/third_party/openjpeg/LICENSE` (OpenJPEG BSD-2-Clause license)

To regenerate or upgrade OpenJPEG reproducibly from an upstream release archive (for example, `openjpeg-2.5.x`):

```sh
python3 tools/j2k/amalgamate_openjpeg.py \
  --source-dir /path/to/openjpeg-2.5.x/src/lib/openjp2 \
  --license /path/to/openjpeg-2.5.x/LICENSE \
  --version 2.5.x \
  --output-dir app/src/main/cpp/third_party/openjpeg

./gradlew :app:testNativeJ2k --dependency-verification=strict
./gradlew :app:assembleDebug :app:assembleRelease --dependency-verification=strict
python3 tools/ci/verify_apk_native_alignment.py app/build/outputs/apk/release/app-release.apk
```

`tools/j2k/amalgamate_openjpeg.py` lives under `tools/j2k/` (excluded from `import-build`), records the SHA-256 manifest of all upstream input files in the header of `openjp2_internal.h`, isolates file-local `static` symbols and macros across translation units, and preserves `LICENSE`.

### Consolidated bundled animations (`core/src/main/resources/avatar/anims.pack`)

The 27 bundled Second Life built-in `.anim` assets ship as one deterministic pack
(`anims.pack`, format v1: magic line, then per entry a
`<filename> <byte-length> <sha256-hex>` header, the raw bytes, and an LF separator),
parsed and digest-verified by `BundledAnims.kt`, instead of 27 individual files.
To regenerate after changing a bundled
animation, unpack or collect the `.anim` files into a directory and run:

```sh
python3 tools/avatar/pack_bundled_anims.py \
  --source-dir /path/to/anims \
  --output core/src/main/resources/avatar/anims.pack
python3 tools/avatar/pack_bundled_anims.py \
  --source-dir /path/to/anims \
  --verify core/src/main/resources/avatar/anims.pack
```

## Automated Mirroring Task (`sync-branches.yml`)

`.github/workflows/sync-branches.yml` keeps `import-build` and `tests-only` mirrored to `main`:

- **Triggers:**
  - Every push to `main` (with `cancel-in-progress: false` on the shared concurrency group so active runs complete instead of starving during PR merge bursts while GitHub Actions coalesces queued runs to at most one latest pending run).
  - A periodic catch-up schedule (`17 * * * *`, hourly) that is a fast no-op whenever the mirrored trees already match `main`.
  - Manual `workflow_dispatch` with `dry_run` (default `false`) and `verify_build` (default `false`).
- **Fast, decoupled mirroring:** The `sync-branches` mirror job runs only `tools/ci/export_sync_branches.py` (allowlist export, required-file verification, linear parent commits, and `git push --atomic`), completing in seconds without duplicating the heavy Android SDK / Gradle / check pipeline that `.github/workflows/ci.yml` (`verify / Verify Gate`) already enforces on `main`.
- **Automated CI compile check (`reusable-verify.yml`):** The `import-build-compile` job in `.github/workflows/reusable-verify.yml` (gated by `needs.detect-changes.outputs.import_build` and enforced by `verify / Verify Gate`) provisions Filament `matc` via `./.github/actions/setup-filament-matc`, exports the slim `import-build` tree via `tools/ci/export_sync_branches.py`, runs `./gradlew --init-script "${GITHUB_WORKSPACE}/tools/ci/gradle-cache-retention.init.gradle.kts" :app:assembleDebug -Plinkpoint.debugAbis=x86_64 --dependency-verification=strict --build-cache --no-daemon --stacktrace` inside the exported directory (referencing the cache-retention init script from the main repository checkout rather than the exported `import-build` tree), and verifies every `.mat` file in `materials/` is packaged as a non-empty `assets/materials/*.filamat` entry inside `app/build/outputs/apk/debug/app-debug.apk`. It runs automatically on `main` pushes, manual `workflow_dispatch` runs, and pull requests modifying Gradle build files, `config/compose-stability/*.conf`, `app/src/main/cpp/`, `app/src/debug/`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/`, `core/src/main/resources/`, `materials/`, `tools/compile_materials.sh`, `tools/ci/setup_filament_matc.sh`, `tools/ci/filament_matc.sha256`, `tools/ci/install_ccache.sh`, `tools/ci/ccache.sha256`, `tools/ci/gradle-cache-retention.init.gradle.kts`, `tools/ci/import_build_manifest.py`, `tools/ci/export_sync_branches.py`, `tools/ci/detect_ci_changes.py`, `.github/workflows/sync-branches.yml`, `.github/actions/setup-android-sdk/`, `.github/actions/setup-ccache/`, `.github/actions/setup-filament-matc/`, `.github/actions/setup-gradle-config-cache/`, or shared CI workflows (`.github/workflows/ci.yml`, `.github/workflows/reusable-verify.yml`), catching broken `isImportBuild` Gradle guards, shader compilation regressions, or missing allowlist entries before merge.
- **Separate on-demand APK compile check:** Pass `verify_build=true` on `workflow_dispatch` in `sync-branches.yml` to run the separate `verify-import-build` job (provisions `matc` via `./.github/actions/setup-filament-matc`, runs `:app:assembleDebug` and `:app:assembleRelease` with `--dependency-verification=strict`, and verifies both APKs contain all compiled `assets/materials/*.filamat` bundles) against the exported tree without blocking routine mirroring.

## Using `tests-only` & Optional External Test Repo

`main` continues to contain all production and test code and runs the full CI verification suite (`.github/workflows/ci.yml` and `.github/workflows/opensim-live.yml`) on every pull request, merge queue entry, and push to `main`.

`tests-only` exports the runnable overlay test suites for modules present in `import-build` (`:app`, `:wear-contract`, `:core`, `:viewer-contracts`, `:world`, `:viewer-data`, `:media-audio`, `:viewer-host`, `:viewer-theme`, `:viewer-ui-state`, `:viewer-ui-components`, `:viewer-host-ui`, `:feature-build-studio`, `:feature-settings`, `:feature-inventory`, `:feature-social`, `:feature-world-tools`), `build-logic/src/test/`, plus `:mockgrid`, `:macrobenchmark`, `test-vectors/`, `tools/opensim/`, `tools/j2k/`, and test baselines/allowlists. Full-repository CI/workflow/git-hook checks, `:wear` unit/instrumentation tests, and `tools/ci/` Python script tests run on `main` (full-checkout assertions in `:app` guardrail tests skip only when the exporter-generated `linkpoint.exportedImportBuild=true` marker is present in `gradle.properties`; missing protected files fail on normal checkouts. Refresh older exports before overlaying these tests).

If you work from an `import-build` checkout and want to run the separated test suite locally, overlay `tests-only` onto `import-build` (Gradle automatically detects the restored test directories and re-enables test & check tasks):

```sh
rsync -a --exclude='.git' --exclude='SYNC_MANIFEST.json' /path/to/tests-only/ /path/to/import-build/
cd /path/to/import-build
./gradlew :wear-contract:test :core:test :mockgrid:test -Plinkpoint.jvmOnly=true --dependency-verification=strict
./gradlew :app:testNativeTexcomp :app:testNativeOcclusion :app:testNativeJ2k :app:testNativeVorbis :viewer-contracts:testDebugUnitTest :world:testDebugUnitTest :viewer-data:testDebugUnitTest :media-audio:testDebugUnitTest :viewer-host:testDebugUnitTest :viewer-theme:testDebugUnitTest :viewer-ui-state:testDebugUnitTest :viewer-ui-components:testDebugUnitTest :viewer-host-ui:testDebugUnitTest :feature-build-studio:testDebugUnitTest :feature-settings:testDebugUnitTest :feature-inventory:testDebugUnitTest :feature-social:testDebugUnitTest :feature-world-tools:testDebugUnitTest :app:testDebugUnitTest --dependency-verification=strict
```

### Optional external test repository sync
To also mirror `tests-only` to a separate GitHub repository's `main` branch (e.g. `Kaleaon/Linkpoint-Android-Tests`) after the atomic push to `origin` succeeds:

1. Set repository variable **`LINKPOINT_TESTS_REPO`** to `owner/repo`.
2. Set repository secret **`TESTS_REPO_TOKEN`** to a token with `contents: write` access on that repository.

When either value is unset (or on `--dry-run`), external repo mirroring is skipped gracefully and only `import-build` and `tests-only` on `origin` are updated.
