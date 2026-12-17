# Linkpoint-Android Separated Test Suite (`tests-only`)

This tree is automatically exported from `Kaleaon/Linkpoint-Android` (`main` @ `55e4ad440f1aaed889ac30869a5543803525ad4e`) by `scripts/export-test-suite.sh`.

It contains the test suites and test tooling excluded from the slim `import-build` branch:

- `app/src/test/`, `app/src/androidTest/`, `app/src/benchmarkTest/`
- `core/src/test/`, `core/src/testFixtures/`, `core/src/liveTest/`, `core/src/benchmarkTest/`
- `mockgrid/`
- `test-vectors/`
- `tools/opensim/`, `tools/j2k/`

## Running tests

1. **Standard CI / full checkout (recommended):**
   `main` in `Kaleaon/Linkpoint-Android` continues to contain both production sources and all test suites and runs the full CI verification pipeline on every PR and push.
2. **Overlaying `tests-only` onto `import-build`:**
   Copy the directories from this tree over an `import-build` checkout (keeping `import-build`'s root `README.md` if desired), then run Gradle as usual:

   ```sh
   rsync -a --exclude='.git' --exclude='README.md' /path/to/tests-only/ /path/to/import-build/
   cd /path/to/import-build
   ./gradlew :core:test :mockgrid:test -Plinkpoint.jvmOnly=true --dependency-verification=strict
   ./gradlew :app:testNativeTexcomp :app:testNativeJ2k :app:testDebugUnitTest --dependency-verification=strict
   ```
