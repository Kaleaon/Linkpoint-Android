#!/usr/bin/env python3
"""Core smoke, XML/localization, and Kotlin source guardrail tests for tools/ci/check_repo_guardrails.sh."""

from __future__ import annotations

import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from guardrail_test_harness import (  # noqa: E402
    CheckRepoGuardrailsTestBase,
    FIXTURE_DIRS,
)
import parallel_unittest  # noqa: E402


class CheckRepoGuardrailsTest(CheckRepoGuardrailsTestBase):
    def test_passes_with_current_reusable_verify_workflow(self) -> None:
        # Isolated fixture smoke test covering the copied .github/workflows/reusable-verify.yml
        # without scanning the live repository tree.
        fixture = self._create_repo_fixture()
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_string_catalog_is_out_of_order(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        catalog = fixture / "app/src/main/res/values/strings.xml"
        original = catalog.read_text(encoding="utf-8")
        unsorted = original.replace(
            "</resources>",
            '    <string name="aaa_out_of_order_probe">Out of order</string>\n</resources>',
            1,
        )
        self.assertNotEqual(original, unsorted)
        catalog.write_text(unsorted, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not alphabetically sorted", result.stderr)
        self.assertIn("python3 tools/ci/sort_string_catalogs.py --fix", result.stderr)

    def test_fails_when_base_string_embeds_literal_plural_suffix(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        catalog = fixture / "app/src/main/res/values/strings.xml"
        original = catalog.read_text(encoding="utf-8")
        with_suffix = original.replace(
            "</resources>",
            '    <string name="z_probe_plural_suffix">Expected %1$d argument(s)</string>\n</resources>',
            1,
        )
        self.assertNotEqual(original, with_suffix)
        catalog.write_text(with_suffix, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_xml_localization_guardrails error", result.stderr)
        self.assertIn("[plural_suffix]", result.stderr)

    def test_fails_when_wear_string_catalog_is_out_of_order(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
        catalog = fixture / "wear/src/main/res/values/strings.xml"
        original = catalog.read_text(encoding="utf-8")
        unsorted = original.replace(
            "</resources>",
            '    <string name="aaa_out_of_order_probe">Out of order</string>\n</resources>',
            1,
        )
        self.assertNotEqual(original, unsorted)
        catalog.write_text(unsorted, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not alphabetically sorted", result.stderr)
        self.assertIn("wear/src/main/res/values/strings.xml", result.stderr)
        self.assertIn("python3 tools/ci/sort_string_catalogs.py --fix", result.stderr)

    def test_fails_when_gitattributes_omits_android_strings_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = "\n".join(
            line for line in original.splitlines() if "merge=android-strings" not in line
        ) + "\n"
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("**/src/*/res/values*/strings*.xml", result.stderr)
        self.assertIn("merge=android-strings", result.stderr)

    def test_fails_when_gitattributes_omits_wear_android_strings_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = original.replace(
            "**/src/*/res/values*/strings*.xml merge=android-strings",
            "app/src/main/res/values*/strings*.xml merge=android-strings",
            1,
        )
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("**/src/*/res/values*/strings*.xml", result.stderr)
        self.assertIn("merge=android-strings", result.stderr)

    def test_fails_when_gitattributes_overrides_android_strings_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = original + "\nwear/src/main/res/values*/strings*.xml -merge\n"
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(":wear", result.stderr)
        self.assertIn("expected merge=android-strings", result.stderr)

    def test_fails_when_git_check_attr_resolves_tracked_strings_outside_android_strings(
        self,
    ) -> None:
        fixture = self._create_repo_fixture(writable_dirs=FIXTURE_DIRS + ("app/src/main/res",))
        nested_attr = fixture / "app/src/main/res/.gitattributes"
        nested_attr.write_text("values*/strings*.xml -merge\n", encoding="utf-8")

        subprocess.run(["git", "init", "-q"], cwd=fixture, check=True, capture_output=True, text=True)
        subprocess.run(["git", "add", "-A"], cwd=fixture, check=True, capture_output=True, text=True)

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("git check-attr merge resolved", result.stderr)
        self.assertIn("app/src/main/res/values/strings.xml", result.stderr)

    def test_skips_wear_string_guardrails_when_wear_module_is_absent(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res", "wear/src/main/res"))
        (fixture / "wear/build.gradle.kts").unlink()
        (fixture / "wear/src/main/AndroidManifest.xml").unlink()
        shutil.rmtree(fixture / "wear/src/main/res")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0 without wear module.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_merge_strings_xml_is_not_executable(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        driver = fixture / "tools/ci/merge_strings_xml.py"
        driver.chmod(driver.stat().st_mode & ~0o111)

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("tools/ci/merge_strings_xml.py", result.stderr)
        self.assertIn("not executable on disk", result.stderr)

    def test_fails_when_gitattributes_omits_ci_ratchet_or_helper_timings_merge_drivers(self) -> None:
        for attr in ("merge=ci-ratchet-allowlist", "merge=helper-timings-json"):
            with self.subTest(attr=attr):
                fixture = self._create_repo_fixture()
                gitattributes = fixture / ".gitattributes"
                original = gitattributes.read_text(encoding="utf-8")
                updated = "\n".join(
                    line for line in original.splitlines() if attr not in line
                ) + "\n"
                self.assertNotEqual(original, updated)
                gitattributes.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(attr, result.stderr)

    def test_fails_when_new_ci_merge_drivers_are_not_executable(self) -> None:
        for rel in ("tools/ci/merge_ratchet_allowlist.py", "tools/ci/merge_helper_timings_json.py"):
            with self.subTest(driver=rel):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                driver = fixture / rel
                driver.chmod(driver.stat().st_mode & ~0o111)

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(rel, result.stderr)
                self.assertIn("not executable on disk", result.stderr)

    def test_fails_when_android_manifest_has_duplicate_attributes(self) -> None:
        fixture = self._create_repo_fixture()
        manifest_path = fixture / "app/src/main/AndroidManifest.xml"
        content = manifest_path.read_text(encoding="utf-8")
        target = '        android:enableOnBackInvokedCallback="true"\n'
        replacement = (
            '        android:enableOnBackInvokedCallback="true"\n'
            '        android:enableOnBackInvokedCallback="true"\n'
        )
        self.assertIn(target, content)
        manifest_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("app/src/main/AndroidManifest.xml is not well-formed XML", result.stderr)
        self.assertIn("duplicate attribute", result.stderr)

    def test_fails_when_android_manifest_is_missing(self) -> None:
        fixture = self._create_repo_fixture()
        (fixture / "app/src/main/AndroidManifest.xml").unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("required file 'app/src/main/AndroidManifest.xml' is missing", result.stderr)

    def test_fails_when_new_test_reads_kt_source_via_read_text(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
        new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui/NewBrittleSourceTest.kt"
        new_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'class NewBrittleSourceTest {\n'
            '    fun check() { File("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText() }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewBrittleSourceTest.kt", result.stderr)
        self.assertIn("CoreScreensComposeRobolectricTest.kt", result.stderr)

    def test_fails_when_new_core_test_reads_kt_source_via_read_text(self) -> None:
        # The source-scraping ratchet covers every module test source set,
        # not just app/src/test: an unlisted core scraper must be rejected.
        fixture = self._create_repo_fixture()
        new_test = (
            fixture
            / "core/src/test/kotlin/app/linkpoint/core/NewBrittleCoreSourceTest.kt"
        )
        new_test.parent.mkdir(parents=True, exist_ok=True)
        new_test.write_text(
            "package app.linkpoint.core\n"
            "import java.io.File\n"
            "class NewBrittleCoreSourceTest {\n"
            '    fun check() { File("src/main/kotlin/app/linkpoint/core/ViewerSession.kt").readText() }\n'
            "}\n",
            encoding="utf-8",
        )

        result = subprocess.run(
            [
                str(fixture / "tools/ci/check_source_scraping_tests.py"),
                "--repo-root",
                str(fixture),
            ],
            cwd=fixture,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewBrittleCoreSourceTest.kt", result.stderr)

    def test_fails_when_new_macrobenchmark_test_reads_kt_source_via_read_text(self) -> None:
        # The source-scraping ratchet also covers macrobenchmark/src/main/kotlin.
        fixture = self._create_repo_fixture()
        new_test = (
            fixture
            / "macrobenchmark/src/main/kotlin/app/linkpoint/macrobenchmark/NewBrittleMacrobenchmarkSourceTest.kt"
        )
        new_test.parent.mkdir(parents=True, exist_ok=True)
        new_test.write_text(
            "package app.linkpoint.macrobenchmark\n"
            "import java.io.File\n"
            "class NewBrittleMacrobenchmarkSourceTest {\n"
            '    fun check() { File("app/src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText() }\n'
            "}\n",
            encoding="utf-8",
        )

        result = subprocess.run(
            [
                str(fixture / "tools/ci/check_source_scraping_tests.py"),
                "--repo-root",
                str(fixture),
            ],
            cwd=fixture,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewBrittleMacrobenchmarkSourceTest.kt", result.stderr)

    def test_fails_when_new_test_reads_kt_source_via_read_lines(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
        new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui/NewReadLinesSourceTest.kt"
        new_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'class NewReadLinesSourceTest {\n'
            '    fun check() { File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").readLines() }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewReadLinesSourceTest.kt", result.stderr)

    def test_passes_when_allowlisted_test_exceeds_former_scraping_ceiling(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        rel_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest.kt"
        self._register_synthetic_app_test_timing(
            fixture, "app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest"
        )
        self._register_synthetic_stranded_app_test(fixture, rel_path)
        allowlist = fixture / "tools/ci/source_scraping_test_allowlist.txt"
        allowlist.write_text(
            allowlist.read_text(encoding="utf-8") + f"{rel_path} 2\n",
            encoding="utf-8",
        )
        target_test = fixture / rel_path
        target_test.parent.mkdir(parents=True, exist_ok=True)
        target_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'class SyntheticAllowlistedScraperTest {\n'
            '    fun check() {\n'
            '        val src = File("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText()\n'
            '        src.contains("WorldScreen")\n'
            '    }\n'
            '    // Extra scraping check\n'
            '    fun extra() { "".contains("x") }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_passes_when_allowlisted_test_no_longer_reads_kt_source(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        rel_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest.kt"
        self._register_synthetic_app_test_timing(
            fixture, "app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest"
        )
        self._register_synthetic_stranded_app_test(fixture, rel_path)
        allowlist = fixture / "tools/ci/source_scraping_test_allowlist.txt"
        allowlist.write_text(
            allowlist.read_text(encoding="utf-8") + f"{rel_path} 2\n",
            encoding="utf-8",
        )
        target_test = fixture / rel_path
        target_test.parent.mkdir(parents=True, exist_ok=True)
        target_test.write_text(
            "package app.linkpoint.viewer\nclass MigratedTest { fun ok() {} }\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_passes_when_new_test_reads_non_kotlin_assets_only(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        self._register_synthetic_app_test_timing(
            fixture, "app/linkpoint/viewer/ui/XmlAndShaderAssetTest"
        )
        self._register_synthetic_stranded_app_test(
            fixture,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/XmlAndShaderAssetTest.kt",
        )
        new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui/XmlAndShaderAssetTest.kt"
        new_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'import java.nio.file.Files\n'
            'class XmlAndShaderAssetTest {\n'
            '    fun check() {\n'
            '        File("src/main/res/values/strings.xml").readText()\n'
            '        File("build.gradle.kts").readLines()\n'
            '        Files.readString(File(".github/workflows/publish.yml").toPath())\n'
            '        File("materials/lit.mat").readText()\n'
            '    }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_new_test_reads_kt_source_via_java_nio_or_streaming_reads(self) -> None:
        cases = [
            ("FilesReadAllLinesTest.kt", 'Files.readAllLines(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("FilesReadStringTest.kt", 'Files.readString(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("FilesLinesTest.kt", 'Files.lines(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("FilesReadAllBytesTest.kt", 'Files.readAllBytes(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("UseLinesBraceTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").useLines { it.toList() }'),
            ("UseLinesParenTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").useLines(Charsets.UTF_8) { it.toList() }'),
            ("ForEachLineBraceTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").forEachLine { }'),
            ("ForEachLineParenTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").forEachLine(Charsets.UTF_8) { }'),
        ]
        for filename, read_expr in cases:
            with self.subTest(filename=filename):
                fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
                new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui" / filename
                new_test.write_text(
                    "package app.linkpoint.viewer.ui\n"
                    "import java.io.File\n"
                    "import java.nio.file.Files\n"
                    f"class SyntheticTest {{ fun check() {{ {read_expr} }} }}\n",
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("unlisted .kt source-scraping test", result.stderr)
                self.assertIn(filename, result.stderr)

    def test_fails_when_kotlin_source_invariant_is_violated(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/kotlin",))
        bad_ui = fixture / "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticBadModal.kt"
        bad_ui.write_text(
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.ui.window.Dialog\n"
            "fun SyntheticBadModal() { Dialog(onDismissRequest = {}) {} }\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_kotlin_source_invariants error:", result.stderr)
        self.assertIn("SyntheticBadModal.kt", result.stderr)

    def test_fails_when_unused_kotlin_import_is_present(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/kotlin",))
        bad_file = fixture / "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticUnusedImport.kt"
        bad_file.write_text(
            "package app.linkpoint.viewer.ui\n"
            "import android.Manifest\n"
            "fun SyntheticUnusedImport() {}\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_unused_kotlin_imports error:", result.stderr)
        self.assertIn("SyntheticUnusedImport.kt:2:", result.stderr)

    def test_fails_when_compose_stability_conf_drifts(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/kotlin",))
        # 1. Add an unlisted immutable :core model referenced by an :app @Composable
        new_model = fixture / "core/src/main/kotlin/app/linkpoint/core/scene/SyntheticStableModel.kt"
        new_model.parent.mkdir(parents=True, exist_ok=True)
        new_model.write_text(
            "package app.linkpoint.core.scene\n"
            "data class SyntheticStableModel(val label: String)\n",
            encoding="utf-8",
        )
        new_ui = fixture / "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticStableUi.kt"
        new_ui.write_text(
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.runtime.Composable\n"
            "import app.linkpoint.core.scene.SyntheticStableModel\n"
            "@Composable\n"
            "fun SyntheticStableUi(model: SyntheticStableModel) { val _ = model }\n",
            encoding="utf-8",
        )
        # 2. Add a stale entry and a mutable allowlisted model
        mutable_model = fixture / "core/src/main/kotlin/app/linkpoint/core/scene/SyntheticMutableModel.kt"
        mutable_model.write_text(
            "package app.linkpoint.core.scene\n"
            "data class SyntheticMutableModel(var counter: Int)\n",
            encoding="utf-8",
        )
        conf_path = fixture / "config/compose-stability/core.conf"
        conf_path.write_text(
            conf_path.read_text(encoding="utf-8")
            + "app.linkpoint.core.scene.SyntheticDeletedModel\n"
            + "app.linkpoint.core.scene.SyntheticMutableModel\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_compose_stability_conf error:", result.stderr)
        self.assertIn("SyntheticStableModel", result.stderr)
        self.assertIn("SyntheticDeletedModel", result.stderr)
        self.assertIn("SyntheticMutableModel", result.stderr)

    def test_fails_when_res_xml_is_malformed(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        res_xml = sorted((fixture / "app/src/main/res").rglob("*.xml"))[0]
        rel = res_xml.relative_to(fixture).as_posix()
        res_xml.write_text("<resources><string name=\"broken\">unclosed</resources>\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f"{rel} is not well-formed XML", result.stderr)
        self.assertIn("line 1, column", result.stderr)

    def test_fails_when_required_xml_paths_are_missing(self) -> None:
        with self.subTest(missing="gradle/verification-metadata.xml"):
            fixture = self._create_repo_fixture()
            (fixture / "gradle/verification-metadata.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required file 'gradle/verification-metadata.xml' is missing", result.stderr)

        with self.subTest(missing="app/src/main/res"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            shutil.rmtree(fixture / "app/src/main/res")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required directory 'app/src/main/res' is missing", result.stderr)

    def test_validates_wear_xml_when_wear_module_exists_and_skips_when_absent(self) -> None:
        with self.subTest(case="malformed_wear_manifest"):
            fixture = self._create_repo_fixture()
            wear_manifest = fixture / "wear/src/main/AndroidManifest.xml"
            wear_manifest.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("wear/src/main/AndroidManifest.xml is not well-formed XML", result.stderr)
            self.assertIn("line 1, column", result.stderr)

        with self.subTest(case="malformed_wear_res_xml"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            wear_res_xml = fixture / "wear/src/main/res/values/strings.xml"
            wear_res_xml.write_text('<resources><string name="broken">unclosed</resources>\n', encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("wear/src/main/res/values/strings.xml is not well-formed XML", result.stderr)
            self.assertIn("line 1, column", result.stderr)

        with self.subTest(case="missing_wear_manifest"):
            fixture = self._create_repo_fixture()
            (fixture / "wear/src/main/AndroidManifest.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required file 'wear/src/main/AndroidManifest.xml' is missing", result.stderr)

        with self.subTest(case="missing_wear_res"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            shutil.rmtree(fixture / "wear/src/main/res")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required directory 'wear/src/main/res' is missing", result.stderr)

        with self.subTest(case="skips_wear_xml_when_wear_build_file_absent"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            (fixture / "wear/build.gradle.kts").unlink()
            (fixture / "wear/src/main/AndroidManifest.xml").unlink()
            shutil.rmtree(fixture / "wear/src/main/res")

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0 when wear/build.gradle.kts is absent.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_validates_macrobenchmark_manifest_when_module_exists_and_skips_when_absent(self) -> None:
        with self.subTest(case="malformed_macrobenchmark_manifest"):
            fixture = self._create_repo_fixture()
            mb_manifest = fixture / "macrobenchmark/src/main/AndroidManifest.xml"
            mb_manifest.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "macrobenchmark/src/main/AndroidManifest.xml is not well-formed XML",
                result.stderr,
            )
            self.assertIn("line 1, column", result.stderr)

        with self.subTest(case="missing_macrobenchmark_manifest"):
            fixture = self._create_repo_fixture()
            (fixture / "macrobenchmark/src/main/AndroidManifest.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "required file 'macrobenchmark/src/main/AndroidManifest.xml' is missing",
                result.stderr,
            )

        with self.subTest(case="skips_macrobenchmark_manifest_when_build_file_absent"):
            fixture = self._create_repo_fixture()
            (fixture / "macrobenchmark/build.gradle.kts").unlink()
            (fixture / "macrobenchmark/src/main/AndroidManifest.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=(
                    "Expected exit code 0 when macrobenchmark/build.gradle.kts is absent.\n"
                    f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
                ),
            )

    def test_reports_all_malformed_xml_files_in_sorted_order(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        manifest_path = fixture / "app/src/main/AndroidManifest.xml"
        res_xml = sorted((fixture / "app/src/main/res").rglob("*.xml"))[0]
        res_rel = res_xml.relative_to(fixture).as_posix()
        metadata_path = fixture / "gradle/verification-metadata.xml"

        manifest_path.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")
        res_xml.write_text("<resources><unclosed></resources>\n", encoding="utf-8")
        metadata_path.write_text("<verification-metadata><unclosed></verification-metadata>\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        manifest_idx = result.stderr.find("app/src/main/AndroidManifest.xml is not well-formed XML")
        res_idx = result.stderr.find(f"{res_rel} is not well-formed XML")
        metadata_idx = result.stderr.find("gradle/verification-metadata.xml is not well-formed XML")
        self.assertNotEqual(manifest_idx, -1, msg=result.stderr)
        self.assertNotEqual(res_idx, -1, msg=result.stderr)
        self.assertNotEqual(metadata_idx, -1, msg=result.stderr)
        self.assertLess(manifest_idx, res_idx)
        self.assertLess(res_idx, metadata_idx)

    def test_validates_all_module_manifests_and_variant_res_xml(self) -> None:
        discovered_xml_paths = (
            "media-audio/src/main/AndroidManifest.xml",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/benchmark/res/xml/network_security_config.xml",
            "macrobenchmark/src/main/res/xml/network_security_config.xml",
        )
        for rel_path in discovered_xml_paths:
            with self.subTest(xml_path=rel_path):
                fixture = self._create_repo_fixture()
                target = fixture / rel_path
                target.write_text("<root><unclosed></root>\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_path} is not well-formed XML", result.stderr)
                self.assertIn("line 1, column", result.stderr)

    def test_xml_discovery_ignores_test_resources_and_handles_git_tracked_optional_xml(self) -> None:
        with self.subTest(case="ignores_test_resources_xml"):
            fixture = self._create_repo_fixture()
            test_fixture_xml = fixture / "app/src/test/resources/malformed_fixture.xml"
            test_fixture_xml.parent.mkdir(parents=True, exist_ok=True)
            test_fixture_xml.write_text("<fixture><unclosed></fixture>\n", encoding="utf-8")

            nested_test_manifest = fixture / "app/src/test/resources/src/main/AndroidManifest.xml"
            nested_test_manifest.parent.mkdir(parents=True, exist_ok=True)
            nested_test_manifest.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=(
                    "Expected malformed XML under src/test/resources/ to be ignored.\n"
                    f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
                ),
            )

        with self.subTest(case="git_tracked_optional_xml_deleted_or_corrupted"):
            fixture_git = self._create_repo_fixture(writable_dirs=FIXTURE_DIRS)
            subprocess.run(["git", "init", "-q"], cwd=fixture_git, check=True, capture_output=True, text=True)
            subprocess.run(["git", "add", "-A"], cwd=fixture_git, check=True, capture_output=True, text=True)

            optional_xml = fixture_git / "app/src/debug/res/xml/network_security_config.xml"
            optional_xml.unlink()
            deleted_result = self._run_guardrails(fixture_git)
            self.assertEqual(
                deleted_result.returncode,
                0,
                msg=(
                    "Expected deleted optional tracked XML file not to emit missing-file error.\n"
                    f"stdout:\n{deleted_result.stdout}\nstderr:\n{deleted_result.stderr}"
                ),
            )

            optional_xml.write_text("<network-security-config><unclosed></network-security-config>\n", encoding="utf-8")
            corrupted_result = self._run_guardrails(fixture_git)
            self.assertNotEqual(corrupted_result.returncode, 0)
            self.assertIn(
                "app/src/debug/res/xml/network_security_config.xml is not well-formed XML",
                corrupted_result.stderr,
            )
            self.assertIn("line 1, column", corrupted_result.stderr)

    def test_fails_with_clear_error_when_python3_is_missing(self) -> None:
        fixture = self._create_repo_fixture()
        fake_bin = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for tool in ("awk", "bash", "dirname", "env", "git", "sed", "sha256sum", "shasum", "tail", "tr"):
            resolved = shutil.which(tool)
            if resolved:
                (fake_bin / tool).symlink_to(resolved)

        env = dict(os.environ)
        env["PATH"] = str(fake_bin)
        result = subprocess.run(
            ["/bin/bash", str(fixture / "tools/ci/check_repo_guardrails.sh")],
            cwd=fixture,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("python3 is required to validate XML files", result.stderr)

    def test_fails_when_install_libgdiplus_script_is_not_executable(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/opensim",))
        script_path = fixture / "tools/opensim/install_libgdiplus.sh"
        script_path.chmod(script_path.stat().st_mode & ~(stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH))

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("'tools/opensim/install_libgdiplus.sh' is not executable on disk", result.stderr)

    def test_fails_when_revyl_pr_review_contains_secret_placeholder(self) -> None:
        fixture = self._create_repo_fixture()
        revyl_cfg = fixture / ".revyl/config.yaml"
        content = revyl_cfg.read_text(encoding="utf-8")
        mutated = content + "            Use {{global.TEST_PASSWORD}} to sign in.\n"
        revyl_cfg.write_text(mutated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_revyl_config error:", result.stderr)
        self.assertIn("{{global.TEST_PASSWORD}}", result.stderr)

    def test_fails_when_world_main_kotlin_uses_forbidden_android10_version_code(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("world/src/main/kotlin",))
        legacy_file = fixture / "world/src/main/kotlin/app/linkpoint/viewer/world/LegacyApi.kt"
        legacy_file.parent.mkdir(parents=True, exist_ok=True)
        legacy_file.write_text(
            "package app.linkpoint.viewer.world\n"
            "val bad = Build.VERSION_CODES.Q\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "world/src/main/kotlin/app/linkpoint/viewer/world/LegacyApi.kt:2:",
            result.stderr,
        )
        self.assertIn("Build.VERSION_CODES.Q", result.stderr)

    def test_validates_android_string_apostrophe_escapes(self) -> None:
        with self.subTest(case="rejects_double_backslash_in_app_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            fr_strings = fixture / "app/src/main/res/values-fr/strings_shell.xml"
            fr_strings.parent.mkdir(parents=True, exist_ok=True)
            fr_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="shell_bug_report_endpoint_cleared">Point de terminaison d\\\\\'envoi effacé.</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("app/src/main/res/values-fr/strings_shell.xml:3", result.stderr)
            self.assertIn("even_backslash_apostrophe", result.stderr)

        with self.subTest(case="rejects_unescaped_apostrophe_in_wear_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            wear_strings = fixture / "wear/src/main/res/values/strings.xml"
            wear_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="app_name">Linkpoint</string>\n'
                "    <string name=\"broken\">It's broken</string>\n"
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("wear/src/main/res/values/strings.xml:4", result.stderr)
            self.assertIn("unescaped_apostrophe", result.stderr)

        with self.subTest(case="allows_single_escaped_quoted_and_typographic_apostrophes"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            fr_strings = fixture / "app/src/main/res/values-fr/strings_shell.xml"
            fr_strings.parent.mkdir(parents=True, exist_ok=True)
            fr_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="a_single_escaped">Point de terminaison d\\\'envoi effacé.</string>\n'
                '    <string name="b_double_quoted">"It\'s valid inside quotes."</string>\n'
                '    <string name="c_typographic">Fermer l’invite</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_validates_android_string_escaping_and_duplicate_keys(self) -> None:
        with self.subTest(case="rejects_triple_backslash_apostrophe_in_app_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            fr_strings = fixture / "app/src/main/res/values-fr/strings_settings.xml"
            fr_strings.parent.mkdir(parents=True, exist_ok=True)
            fr_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="enum_mcp_audit_decision_killed">Tuer l\\\\\\\'interrupteur</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("app/src/main/res/values-fr/strings_settings.xml:3", result.stderr)
            self.assertIn("redundant_backslash_apostrophe", result.stderr)

        with self.subTest(case="rejects_unescaped_double_quote_in_unquoted_app_string"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            en_strings = fixture / "app/src/main/res/values/strings_commerce.xml"
            en_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="commerce_upload_error_open_image_file">Could not open &quot;%1$s&quot;.</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("app/src/main/res/values/strings_commerce.xml:3", result.stderr)
            self.assertIn("unescaped_double_quote", result.stderr)

        with self.subTest(case="rejects_dangling_trailing_backslash_in_wear_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            wear_strings = fixture / "wear/src/main/res/values/strings.xml"
            wear_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="app_name">Linkpoint</string>\n'
                '    <string name="dangling">Broken trailing \\</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("wear/src/main/res/values/strings.xml:4", result.stderr)
            self.assertIn("dangling_trailing_backslash", result.stderr)

        with self.subTest(case="rejects_duplicate_key_across_split_files_in_same_locale"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            dup_a = fixture / "app/src/main/res/values-fr/strings_dup_a.xml"
            dup_b = fixture / "app/src/main/res/values-fr/strings_dup_b.xml"
            dup_a.parent.mkdir(parents=True, exist_ok=True)
            dup_a.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="duplicate_probe_key">Première valeur</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            dup_b.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="duplicate_probe_key">Deuxième valeur</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("duplicate_resource_key", result.stderr)
            self.assertIn("duplicate_probe_key", result.stderr)

    def test_aggregates_multiple_python_guardrail_failures_before_exiting(self) -> None:
        with self.subTest(case="two-guardrail-scripts-fail"):
            fixture = self._create_repo_fixture(
                writable_dirs=("app/src/main/kotlin",),
            )
            stub_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/AggregationStub.kt"
            stub_path = fixture / stub_rel
            stub_path.parent.mkdir(parents=True, exist_ok=True)
            padding_lines = "\n".join(f"// padding {i}" for i in range(1, 2006))
            stub_path.write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "import java.util.UUID\n"
                "\n"
                "internal fun aggregationStub(): Int = 1\n"
                f"{padding_lines}\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_kotlin_file_size", result.stderr)
            self.assertIn("check_unused_kotlin_imports error:", result.stderr)
            self.assertIn(
                "check_repo_guardrails error: 2 Python guardrail check(s) failed: "
                "check_kotlin_file_size.py (exit 1), check_unused_kotlin_imports.py (exit 1)",
                result.stderr,
            )

        with self.subTest(case="guardrail-and-baseline-workflow-both-reported"):
            fixture = self._create_repo_fixture(
                writable_dirs=("app/src/main/kotlin", ".github"),
            )
            stub_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/AggregationBaselineStub.kt"
            stub_path = fixture / stub_rel
            stub_path.parent.mkdir(parents=True, exist_ok=True)
            stub_path.write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "import java.util.UUID\n"
                "\n"
                "internal fun aggregationBaselineStub(): Int = 2\n",
                encoding="utf-8",
            )
            wf_path = fixture / ".github/workflows/benchmark-record.yml"
            wf_text = wf_path.read_text(encoding="utf-8")
            self.assertIn("contents: read", wf_text)
            wf_path.write_text(
                wf_text.replace("contents: read", "contents: write", 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_unused_kotlin_imports error:", result.stderr)
            self.assertIn(
                "diagnostic benchmark-record workflow must not request contents: write",
                result.stderr,
            )
            self.assertIn(
                "check_repo_guardrails error: 2 Python guardrail check(s) failed: "
                "check_unused_kotlin_imports.py (exit 1), benchmark-record.yml (exit 1)",
                result.stderr,
            )

    def test_docs_only_mode_skips_source_scanners_and_keeps_exec_workflow_and_docs_checks(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res", "tools/ci"))
        # Break XML sorting and a Kotlin source scanner to prove --docs-only skips them.
        strings_xml = fixture / "app/src/main/res/values/strings.xml"
        strings_xml.write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            '    <string name="z_key">Z</string>\n'
            '    <string name="a_key">A</string>\n'
            "</resources>\n",
            encoding="utf-8",
        )
        kotlin_scanner = fixture / "tools/ci/check_kotlin_source_invariants.py"
        kotlin_scanner.write_text(
            "#!/usr/bin/env python3\nimport sys\nprint('SHOULD_NOT_RUN', file=sys.stderr)\nsys.exit(1)\n",
            encoding="utf-8",
        )
        kotlin_scanner.chmod(kotlin_scanner.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        docs_result = self._run_guardrails(fixture, "--docs-only")
        self.assertEqual(
            docs_result.returncode,
            0,
            msg=f"Expected --docs-only to pass.\nstdout:\n{docs_result.stdout}\nstderr:\n{docs_result.stderr}",
        )
        self.assertIn("--docs-only guardrails verified", docs_result.stdout)
        self.assertNotIn("SHOULD_NOT_RUN", docs_result.stderr)

        # Executable-bit violations must still fail in --docs-only mode.
        gradlew = fixture / "gradlew"
        gradlew.chmod(gradlew.stat().st_mode & ~0o111)
        exec_fail = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(exec_fail.returncode, 0)
        self.assertIn("gradlew", exec_fail.stderr)
        gradlew.chmod(gradlew.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        # Docs parity violations must still fail in --docs-only mode.
        agents_md = fixture / "AGENTS.md"
        agents_md.write_text("# Broken AGENTS.md\n", encoding="utf-8")
        docs_fail = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(docs_fail.returncode, 0)
        self.assertIn("AGENTS.md", docs_fail.stderr)

    def test_parallel_scanners_emit_deterministic_order_and_propagate_failures(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        first_scanner = fixture / "tools/ci/check_android_string_escaping.py"
        second_scanner = fixture / "tools/ci/check_revyl_config.py"
        first_scanner.write_text(
            "#!/usr/bin/env python3\n"
            "import time\n"
            "time.sleep(0.15)\n"
            "print('MARKER_FIRST_SCANNER')\n",
            encoding="utf-8",
        )
        first_scanner.chmod(first_scanner.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        second_scanner.write_text(
            "#!/usr/bin/env python3\n"
            "import sys\n"
            "print('MARKER_SECOND_SCANNER')\n"
            "print('MARKER_SECOND_ERR', file=sys.stderr)\n"
            "sys.exit(1)\n",
            encoding="utf-8",
        )
        second_scanner.chmod(second_scanner.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        result = self._run_guardrails(fixture, env_overrides={"GUARDRAIL_SCANNER_WORKERS": "4"})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MARKER_FIRST_SCANNER", result.stdout)
        self.assertIn("MARKER_SECOND_SCANNER", result.stdout)
        self.assertLess(
            result.stdout.index("MARKER_FIRST_SCANNER"),
            result.stdout.index("MARKER_SECOND_SCANNER"),
            "Scanner stdout must be emitted in deterministic scanner order even when an earlier scanner finishes later",
        )
        self.assertIn("MARKER_SECOND_ERR", result.stderr)

        invalid_workers = self._run_guardrails(fixture, env_overrides={"GUARDRAIL_SCANNER_WORKERS": "0"})
        self.assertEqual(invalid_workers.returncode, 2)
        self.assertIn("GUARDRAIL_SCANNER_WORKERS", invalid_workers.stderr)

    def test_fails_when_polling_guardrail_coverage_is_missing(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
        guardrail_test = (
            fixture / "app/src/test/kotlin/app/linkpoint/viewer/NoWallClockPollingGuardrailTest.kt"
        )
        self.assertTrue(guardrail_test.is_file())
        guardrail_test.unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_polling_guardrail_coverage error", result.stderr)
        self.assertIn(
            "Module 'app' (app/src/test/kotlin) is missing "
            "WallClockPollingScanner.verifyNoWallClockPolling coverage.",
            result.stderr,
        )
        self.assertIn(
            "Module 'app' (app/src/test/kotlin) is missing "
            "WallClockPollingScanner.verifyRealDispatcherBaseline coverage.",
            result.stderr,
        )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsTest)


if __name__ == "__main__":
    unittest.main()
