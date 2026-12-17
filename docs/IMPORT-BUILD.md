# Slim Import Build (`import-build`) & Separated Test Suite (`tests-only`)

`Kaleaon/Linkpoint-Android` on `main` contains ~1,800 tracked files (production sources plus unit, Robolectric, instrumentation, live OpenSim, and benchmark test suites). External workspace importers that cap repositories at **1,000 files** truncate alphabetically mid-way through `app/src/test/`, dropping `core/` and root Gradle files (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`).

To keep external importers working cleanly without disrupting normal development or CI on `main`, this repository automatically maintains two companion branches from `main` via `.github/workflows/sync-branches.yml` and `tools/ci/export_sync_branches.py`:

- **`import-build`**: a clean, buildable, production-only allowlist tree strictly under 1,000 files (maximum 999 files).
- **`tests-only`**: all separated test suites, `testFixtures`, `liveTest`, `benchmarkTest`, `mockgrid`, protocol test vectors, plus a deterministic `SYNC_MANIFEST.json` recording the exact source `main` commit SHA and file counts.

Both branches use linear parent commit history (appending a fast-forward commit on top of the previous branch tip whenever the tree changes, or skipping when unchanged) and are published together in a single `git push --atomic` call only after `:app:assembleDebug` and `:app:assembleRelease` succeed. Both branches are explicitly protected from pruning in `.github/workflows/branch-hygiene.yml` and `tools/ci/prune_merged_branches.py`.

## Using `import-build`

Point any <1,000-file workspace importer at the **`import-build`** branch of `Kaleaon/Linkpoint-Android`.

### What is included vs. excluded
`tools/ci/export_sync_branches.py` exports tracked files via explicit allowlists:

- **`import-build` allowlist (strictly <= 999 files):**
  - Directories: `app/src/main/`, `app/src/debug/`, `core/src/main/`, `gradle/`.
  - Root and module files: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `app/build.gradle.kts`, `core/build.gradle.kts`, `LICENSE`, `.gitignore`, `.gitattributes`.
- **`tests-only` allowlist (plus generated `SYNC_MANIFEST.json`):**
  - Directories: `app/src/test/`, `app/src/androidTest/`, `app/src/benchmarkTest/`, `core/src/test/`, `core/src/testFixtures/`, `core/src/liveTest/`, `core/src/benchmarkTest/`, `mockgrid/`, `test-vectors/`.
- **Excluded from both:** repository docs, `.github/`, `.githooks/`, `tools/`, `materials/`, and untracked/build files.

### Building `import-build`
Gradle automatically detects absent test directories and `:mockgrid`, so normal build tasks work out of the box on `import-build`:

```sh
./gradlew :app:assembleDebug :app:assembleRelease --dependency-verification=strict
```

You can also simulate an import-only build from a full `main` checkout by passing `-Plinkpoint.importBuild=true`:

```sh
./gradlew :core:compileKotlin :app:compileDebugKotlin -Plinkpoint.importBuild=true --dependency-verification=strict
```

### Reproducing the export locally

Export both `import-build/` and `tests-only/` staging trees (including `SYNC_MANIFEST.json` and the 999-file budget check):

```sh
python3 tools/ci/export_sync_branches.py \
  --source-dir . \
  --output-dir /tmp/linkpoint-sync-staging \
  --max-import-files 999
```

The script prints per-directory file counts for both `import-build` and `tests-only`, writes `/tmp/linkpoint-sync-staging/tests-only/SYNC_MANIFEST.json` with the source `main` SHA, and fails if `import-build` exceeds 999 files.

To verify commit generation locally without pushing to any remote, run a dry-run publish against the staging directory:

```sh
python3 tools/ci/export_sync_branches.py \
  --source-dir . \
  --publish-from-staging /tmp/linkpoint-sync-staging \
  --max-import-files 999 \
  --dry-run
```

## Using `tests-only` & Optional External Test Repo

`main` continues to contain all production and test code and runs the full CI verification suite (`.github/workflows/ci.yml` and `.github/workflows/opensim-live.yml`) on every pull request, merge queue entry, and push to `main`.

Each `tests-only` commit includes `SYNC_MANIFEST.json` recording `source_sha`, `source_ref`, `import_build_file_count`, `tests_only_file_count`, `tests_only_total_files`, and `included_prefixes`, so consumers can confirm that `import-build` and `tests-only` were exported from the exact same `main` commit.

If you work from an `import-build` checkout and want to run the separated test suite locally, overlay `tests-only` onto `import-build`:

```sh
rsync -a --exclude='.git' --exclude='SYNC_MANIFEST.json' /path/to/tests-only/ /path/to/import-build/
cd /path/to/import-build
./gradlew :core:test :mockgrid:test -Plinkpoint.jvmOnly=true --dependency-verification=strict
./gradlew :app:testNativeTexcomp :app:testNativeJ2k :app:testDebugUnitTest --dependency-verification=strict
```

### Automated sync & optional external test repository mirroring
`.github/workflows/sync-branches.yml` runs on every push to `main` (and manual `workflow_dispatch`, with an optional `dry_run` input). It cancels superseded in-progress runs (`cancel-in-progress: true`), exports both trees via `tools/ci/export_sync_branches.py`, verifies `:app:assembleDebug` and `:app:assembleRelease` with `--dependency-verification=strict`, and publishes `import-build` and `tests-only` atomically with linear history (`git push --atomic`).

To also mirror the verified `tests-only` commit to a separate GitHub repository's `main` branch (e.g. `Kaleaon/Linkpoint-Android-Tests`):
1. Set repository variable **`LINKPOINT_TESTS_REPO`** to `owner/repo`.
2. Set repository secret **`TESTS_REPO_TOKEN`** to a token with `contents: write` access on that repository.

External mirroring runs only after the atomic push to `origin` succeeds and authenticates via a temporary `GIT_ASKPASS` helper so `TESTS_REPO_TOKEN` is never exposed in remote URLs, command arguments, or logs. When either value is unset or `dry_run` is enabled, external mirroring is skipped cleanly.
