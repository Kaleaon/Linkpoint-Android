# Slim Import Build (`import-build`) & Separated Test Suite (`tests-only`)

`Kaleaon/Linkpoint-Android` on `main` contains ~1,800 tracked files (production sources plus unit, Robolectric, instrumentation, live OpenSim, and benchmark test suites). External workspace importers that cap repositories at **1,000 files** truncate alphabetically mid-way through `app/src/test/`, dropping `core/` and root Gradle files (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`).

To keep external importers working cleanly without disrupting normal development or CI on `main`, this repository automatically maintains two companion branches from `main`:

- **`import-build`**: a clean, buildable, production-only tree strictly under 1,000 files (~850 files).
- **`tests-only`**: all separated test suites, `testFixtures`, `liveTest`, `benchmarkTest`, `mockgrid`, protocol test vectors, and OpenSim/J2K test harnesses.

Both branches are explicitly protected from pruning in `.github/workflows/branch-hygiene.yml` and `tools/ci/prune_merged_branches.py`.

## Using `import-build`

Point any <1,000-file workspace importer at the **`import-build`** branch of `Kaleaon/Linkpoint-Android`.

### What is included vs. excluded
`tools/ci/export_sync_branches.py` is the single allowlist-based exporter defining both trees:

- **Included in `import-build`:** `app/src/main/`, `app/src/debug/`, `core/src/main/`, `gradle/`, and root/module build files (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `app/build.gradle.kts`, `core/build.gradle.kts`, `LICENSE`, `.gitignore`, `.gitattributes`).
- **Included in `tests-only`:** `app/src/test/`, `app/src/androidTest/`, `app/src/benchmarkTest/`, `core/src/test/`, `core/src/testFixtures/`, `core/src/liveTest/`, `core/src/benchmarkTest/`, `mockgrid/`, `test-vectors/`, `tools/opensim/`, `tools/j2k/`, plus a deterministic `SYNC_MANIFEST.json` recording the exact source `main` commit SHA and exported file counts.
- **Excluded from `import-build`:** all test suites, `mockgrid/`, `test-vectors/`, `public/`, `docs/`, `materials/`, `.github/`, `.githooks/`, and `tools/`.

### Building `import-build`
Gradle automatically detects absent test directories and `:mockgrid`, so normal build tasks work out of the box on `import-build`:

```sh
./gradlew :core:compileKotlin :app:compileDebugKotlin --dependency-verification=strict
./gradlew :app:assembleDebug --dependency-verification=strict
```

You can also simulate an import-only build from a full `main` checkout by passing `-Plinkpoint.importBuild=true`:

```sh
./gradlew :core:compileKotlin :app:compileDebugKotlin -Plinkpoint.importBuild=true --dependency-verification=strict
```

### Reproducing the export locally

```sh
python3 tools/ci/export_sync_branches.py \
  --source-dir . \
  --output-dir /tmp/linkpoint-sync-staging \
  --max-import-files 999
```

This writes both `/tmp/linkpoint-sync-staging/import-build/` and `/tmp/linkpoint-sync-staging/tests-only/` (including `SYNC_MANIFEST.json`), prints per-directory file-count breakdowns, and fails if `import-build` exceeds 999 files.

## Using `tests-only` & Optional External Test Repo

`main` continues to contain all production and test code and runs the full CI verification suite (`.github/workflows/ci.yml` and `.github/workflows/opensim-live.yml`) on every pull request, merge queue entry, and push to `main`.

If you work from an `import-build` checkout and want to run the separated test suite locally, overlay `tests-only` onto `import-build`:

```sh
rsync -a --exclude='.git' --exclude='SYNC_MANIFEST.json' /path/to/tests-only/ /path/to/import-build/
cd /path/to/import-build
./gradlew :core:test :mockgrid:test -Plinkpoint.jvmOnly=true --dependency-verification=strict
./gradlew :app:testNativeTexcomp :app:testNativeJ2k :app:testDebugUnitTest --dependency-verification=strict
```

### Automated sync workflow & optional external test repository mirror
`.github/workflows/sync-branches.yml` is the sole workflow publishing `import-build` and `tests-only` (enforced by `tools/ci/check_repo_guardrails.sh`). It triggers on every push to `main` (with `cancel-in-progress: true` so burst merges cleanly supersede older runs) and supports manual `workflow_dispatch` with `dry_run: true` for verification without pushing.

For each run, `.github/workflows/sync-branches.yml`:
1. Exports `import-build` and `tests-only` (plus `SYNC_MANIFEST.json`) via `tools/ci/export_sync_branches.py --max-import-files 999`.
2. Verifies the exported `import-build` tree compiles `:app:assembleDebug` and `:app:assembleRelease` with `--dependency-verification=strict`.
3. Publishes linear fast-forward commits to both `import-build` and `tests-only` together via non-force `git push --atomic` (skipping unchanged trees).

To also mirror `tests-only` to a separate GitHub repository (e.g. `Kaleaon/Linkpoint-Android-Tests`):
1. Set repository variable **`LINKPOINT_TESTS_REPO`** to `owner/repo`.
2. Set repository secret **`TESTS_REPO_TOKEN`** to a token with `contents: write` access on that repository.

When either value is unset (or `dry_run: true`), external repo mirroring is skipped gracefully and only the `import-build` and `tests-only` branches are updated.
