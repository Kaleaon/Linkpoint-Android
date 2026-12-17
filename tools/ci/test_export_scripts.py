#!/usr/bin/env python3
"""Unit tests for scripts/export-import-build.sh and scripts/export-test-suite.sh."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_CI_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_CI_DIR.parents[1]
if str(TOOLS_CI_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_CI_DIR))

import check_import_build_budget  # noqa: E402
import export_sync_branches  # noqa: E402
import import_build_manifest  # noqa: E402

EXPORT_IMPORT_SCRIPT = REPO_ROOT / "scripts/export-import-build.sh"
EXPORT_TESTS_SCRIPT = REPO_ROOT / "scripts/export-test-suite.sh"
MANIFEST_SCRIPT = REPO_ROOT / "tools/ci/import_build_manifest.py"


class ExportScriptsTest(unittest.TestCase):
    def test_export_import_build_enforces_under_1000_files_and_keeps_build_files(self) -> None:
        out_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "import-build"
        result = subprocess.run(
            [str(EXPORT_IMPORT_SCRIPT), "--output", str(out_dir)],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, msg=f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}")

        exported_files = [p for p in out_dir.rglob("*") if p.is_file()]
        self.assertGreater(len(exported_files), 500)
        self.assertLess(len(exported_files), 1000)

        for required in (
            "settings.gradle.kts",
            "build.gradle.kts",
            "gradle.properties",
            "gradle/libs.versions.toml",
            "gradlew",
            "core/build.gradle.kts",
            "app/build.gradle.kts",
        ):
            self.assertTrue((out_dir / required).is_file(), msg=f"Missing required build file: {required}")

        for excluded in (
            "app/src/test",
            "app/src/androidTest",
            "app/src/benchmarkTest",
            "core/src/test",
            "core/src/testFixtures",
            "core/src/liveTest",
            "core/src/benchmarkTest",
            "mockgrid",
            "test-vectors",
            ".github",
            "public",
        ):
            self.assertFalse((out_dir / excluded).exists(), msg=f"Excluded path present in import-build: {excluded}")

    def test_export_import_build_rejects_limit_exceeded(self) -> None:
        out_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "import-build-small"
        result = subprocess.run(
            [str(EXPORT_IMPORT_SCRIPT), "--output", str(out_dir), "--max-files", "10"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("exceeds limit", result.stderr)

    def test_export_test_suite_exports_tests_mockgrid_and_readme(self) -> None:
        out_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "tests-only"
        result = subprocess.run(
            [str(EXPORT_TESTS_SCRIPT), "--output", str(out_dir), "--source-ref", "deadbeef1234"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, msg=f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}")

        for expected in (
            "app/src/test",
            "app/src/androidTest",
            "app/src/benchmarkTest",
            "core/src/test",
            "core/src/testFixtures",
            "core/src/liveTest",
            "core/src/benchmarkTest",
            "mockgrid/build.gradle.kts",
            "test-vectors",
            "README.md",
        ):
            self.assertTrue((out_dir / expected).exists(), msg=f"Missing expected test-suite path: {expected}")

        readme = (out_dir / "README.md").read_text(encoding="utf-8")
        self.assertIn("deadbeef1234", readme)
        self.assertIn("import-build", readme)

        for excluded in ("app/src/main", "core/src/main", "settings.gradle.kts"):
            self.assertFalse((out_dir / excluded).exists(), msg=f"Production path leaked into tests-only: {excluded}")

    def test_import_build_scripts_have_exact_parity_on_repository(self) -> None:
        manifest_files = import_build_manifest.enumerate_import_build_files(REPO_ROOT)
        budget_files = check_import_build_budget.enumerate_import_build_files(REPO_ROOT)

        sync_out_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "sync-staging"
        sync_result = export_sync_branches.export_sync_trees(
            source_dir=REPO_ROOT,
            output_dir=sync_out_dir,
            max_import_files=999,
        )
        sync_files = list(sync_result.import_build_files)
        sync_materialized = sorted(
            p.relative_to(sync_result.import_build_dir).as_posix()
            for p in sync_result.import_build_dir.rglob("*")
            if p.is_file() or p.is_symlink()
        )

        shell_out_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "shell-export"
        proc = subprocess.run(
            [str(EXPORT_IMPORT_SCRIPT), "--output", str(shell_out_dir)],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        shell_materialized = sorted(
            p.relative_to(shell_out_dir).as_posix()
            for p in shell_out_dir.rglob("*")
            if p.is_file() or p.is_symlink()
        )

        self.assertEqual(budget_files, manifest_files)
        self.assertEqual(sync_files, manifest_files)
        self.assertEqual(sync_materialized, manifest_files)
        self.assertEqual(shell_materialized, manifest_files)
        self.assertEqual(len(budget_files), len(manifest_files))
        self.assertEqual(len(sync_files), len(manifest_files))
        self.assertEqual(len(shell_materialized), len(manifest_files))

        for included in (".gitattributes", "LICENSE"):
            self.assertIn(included, manifest_files)
        for excluded in (
            ".editorconfig",
            "mockgrid/build.gradle.kts",
            "README.md",
            "AGENTS.md",
        ):
            self.assertNotIn(excluded, manifest_files)

    def test_export_import_build_supports_non_git_source_directory(self) -> None:
        source_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "non-git-src"
        out_dir = Path(self.enterContext(tempfile.TemporaryDirectory())) / "non-git-out"

        expected_included = [
            ".gitattributes",
            ".gitignore",
            "LICENSE",
            "app/build.gradle.kts",
            "app/src/debug/AndroidManifest.xml",
            "app/src/main/kotlin/App.kt",
            "build.gradle.kts",
            "core/build.gradle.kts",
            "core/src/main/kotlin/Core.kt",
            "gradle.properties",
            "gradle/libs.versions.toml",
            "gradlew",
            "gradlew.bat",
            "settings.gradle.kts",
        ]
        excluded_files = [
            ".editorconfig",
            "AGENTS.md",
            "README.md",
            "app/src/test/kotlin/AppTest.kt",
            "docs/IMPORT-BUILD.md",
            "materials/lit.mat",
            "mockgrid/build.gradle.kts",
            "tools/ci/helper.py",
        ]

        for rel in [*expected_included, *excluded_files]:
            path = source_dir / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("placeholder\n", encoding="utf-8")

        proc = subprocess.run(
            [
                str(EXPORT_IMPORT_SCRIPT),
                "--source",
                str(source_dir),
                "--output",
                str(out_dir),
            ],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")

        exported = sorted(
            p.relative_to(out_dir).as_posix()
            for p in out_dir.rglob("*")
            if p.is_file() or p.is_symlink()
        )
        self.assertEqual(exported, sorted(expected_included))

    def test_import_build_manifest_cli_print0_matches_library(self) -> None:
        proc = subprocess.run(
            [
                sys.executable,
                str(MANIFEST_SCRIPT),
                "--repo-root",
                str(REPO_ROOT),
                "--print0",
            ],
            cwd=REPO_ROOT,
            capture_output=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr.decode("utf-8", errors="replace"))
        cli_files = [
            entry.decode("utf-8")
            for entry in proc.stdout.split(b"\0")
            if entry
        ]
        self.assertEqual(
            cli_files,
            import_build_manifest.enumerate_import_build_files(REPO_ROOT),
        )


if __name__ == "__main__":
    unittest.main()
