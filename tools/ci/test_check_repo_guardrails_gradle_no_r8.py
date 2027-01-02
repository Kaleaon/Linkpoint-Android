#!/usr/bin/env python3
"""Gradle memory/fork, dynamic module discovery, Robolectric limiter, and no-R8 guardrail tests."""

from __future__ import annotations

import subprocess
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from guardrail_test_harness import (  # noqa: E402
    CheckRepoGuardrailsTestBase,
    FIXTURE_DIRS,
    _stub_polling_guardrail_test,
)
import parallel_unittest  # noqa: E402


class CheckRepoGuardrailsGradleNoR8Test(CheckRepoGuardrailsTestBase):
    def test_no_r8_guardrail_ignores_comments_in_gradle_scripts(self) -> None:
        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n// Policy reminder: never set isMinifyEnabled = true or isShrinkResources = true\n"
            "/* Do not add proguardFiles(\"proguard-rules.pro\") or testProguardFile(\"test.pro\") "
            "or minifiedDebug */\n"
        )
        gradle_path.write_text(content + comment_probe, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected comments mentioning R8/ProGuard to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_r8_and_proguard_in_gradle_scripts(self) -> None:
        cases = (
            ("isMinifyEnabled = true", "isMinifyEnabled = true"),
            ("isShrinkResources = true", "isShrinkResources = true"),
            ('proguardFiles("proguard-rules.pro")', "proguardFiles"),
            ('testProguardFile("proguard-test-rules.pro")', "testProguardFile"),
            ('create("minifiedDebug") {}', "minifiedDebug"),
        )
        for snippet, expected_fragment in cases:
            with self.subTest(snippet=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("app/build.gradle.kts:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_pro_files(self) -> None:
        fixture = self._create_repo_fixture()
        pro_path = fixture / "app/proguard-rules.pro"
        pro_path.write_text("-keep class app.linkpoint.** { *; }\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("app/proguard-rules.pro:", result.stderr)
        self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_multiline_settings_and_consumer_proguard_rules(self) -> None:
        cases = (
            ("isMinifyEnabled =\n                true", "isMinifyEnabled = true"),
            ("isMinifyEnabled\n                = true", "isMinifyEnabled = true"),
            ("isShrinkResources =\n                /* comment */\n                true", "isShrinkResources = true"),
            ("setMinifyEnabled(\n                true\n            )", "isMinifyEnabled = true"),
            ('consumerProguardFiles("consumer-rules.txt")', "proguardFiles"),
            ('consumerProguardFile("consumer-single.txt")', "proguardFiles"),
        )
        for snippet, expected_fragment in cases:
            with self.subTest(snippet=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                expected_line_no = content[: content.index(target)].count("\n") + 2
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"app/build.gradle.kts:{expected_line_no}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_handles_nested_kotlin_block_comments_and_strings(self) -> None:
        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        probe = (
            "\n/* Outer comment\n"
            "   /* Nested Kotlin block comment */\n"
            "   Still commented: isMinifyEnabled = true\n"
            '   consumerProguardFiles("rules.txt")\n'
            "*/\n"
            'val escapedProbe = "escaped \\" /* not a comment"\n'
            'val rawProbe = """/* not a comment // also not */"""\n'
            "/* Unclosed block comment at EOF with isShrinkResources = true\n"
        )
        gradle_path.write_text(content + probe, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected nested block comments and string literals to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

        # Verify /* inside string literals does not swallow a real violation after the string.
        violation_probe = (
            '\nval escapedProbe = "escaped \\" /* not a comment"\n'
            'val rawProbe = """/* not a comment """\n'
            "isMinifyEnabled = true\n"
        )
        gradle_path.write_text(content + violation_probe, encoding="utf-8")
        result_violation = self._run_guardrails(fixture)
        self.assertNotEqual(result_violation.returncode, 0)
        self.assertIn("isMinifyEnabled = true", result_violation.stderr)

    def test_no_r8_guardrail_rejects_gitignored_pro_files_in_git_checkout(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=FIXTURE_DIRS)
        subprocess.run(["git", "init"], cwd=fixture, check=True, capture_output=True, text=True)
        subprocess.run(["git", "add", "-A"], cwd=fixture, check=True, capture_output=True, text=True)

        (fixture / ".gitignore").write_text("*.pro\n", encoding="utf-8")
        pro_path = fixture / "app/local-ignored.pro"
        pro_path.write_text("-keep class app.linkpoint.** { *; }\n", encoding="utf-8")

        ignore_check = subprocess.run(
            ["git", "check-ignore", "app/local-ignored.pro"],
            cwd=fixture,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(ignore_check.returncode, 0, msg="Expected app/local-ignored.pro to be gitignored")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("app/local-ignored.pro:", result.stderr)
        self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_r8_audit_and_minified_debug_in_workflows(self) -> None:
        cases = (
            (
                ".github/workflows/publish.yml",
                "      - name: Bad R8 audit\n        run: ./tools/ci/audit_r8_outputs.py\n",
                "audit_r8_outputs.py",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Bad minifiedDebug\n        run: ./gradlew -Plinkpoint.testBuildType=minifiedDebug\n",
                "minifiedDebug",
            ),
        )
        for rel_wf, snippet, expected_fragment in cases:
            with self.subTest(workflow=rel_wf, fragment=expected_fragment):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_wf
                content = wf_path.read_text(encoding="utf-8")
                wf_path.write_text(content + "\n" + snippet, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_wf}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_postprocessing_flags_and_allows_false_or_comments(self) -> None:
        positive_cases = (
            "isRemoveUnusedCode = true",
            "isObfuscate = true",
            "isRemoveUnusedResources = true",
            "isOptimizeCode = true",
            "removeUnusedCode true",
            "obfuscate true",
            "removeUnusedResources true",
            "optimizeCode true",
            "isObfuscate =\n                true",
            "isRemoveUnusedCode\n                = true",
            "isOptimizeCode =\n                /* comment */\n                true",
            "setObfuscate(\n                true\n            )",
        )
        for snippet in positive_cases:
            with self.subTest(positive=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("app/build.gradle.kts:", result.stderr)
                self.assertIn("postprocessing", result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        safe_probe = (
            "\n// Never set isObfuscate = true or isRemoveUnusedCode = true\n"
            "/* removeUnusedResources = true; optimizeCode = true */\n"
            "val postprocessingFalse = \"\"\"\n"
            "    isRemoveUnusedCode = false\n"
            "    isObfuscate = false\n"
            "    isRemoveUnusedResources = false\n"
            "    isOptimizeCode = false\n"
            "    removeUnusedCode false\n"
            "    obfuscate false\n"
            "    removeUnusedResources false\n"
            "    optimizeCode false\n"
            "\"\"\"\n"
        )
        gradle_path.write_text(content + safe_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected false/commented postprocessing flags to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_standalone_get_default_proguard_file(self) -> None:
        positive_cases = (
            'val rules = getDefaultProguardFile("proguard-android-optimize.txt")',
            'val rules = getDefaultProguardFile(\n                "proguard-android.txt"\n            )',
        )
        for snippet in positive_cases:
            with self.subTest(positive=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("app/build.gradle.kts:", result.stderr)
                self.assertIn("getDefaultProguardFile", result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        comment_probe = (
            '\n// Do not call getDefaultProguardFile("proguard-android-optimize.txt")\n'
            '/* getDefaultProguardFile("proguard-android.txt") */\n'
        )
        gradle_path.write_text(content + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected commented getDefaultProguardFile to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_mapping_and_retrace_in_workflows(self) -> None:
        positive_cases = (
            (
                ".github/workflows/publish.yml",
                "      - name: Upload mapping\n        run: cp app/build/outputs/mapping/release/mapping.txt dist/\n",
                "mapping.txt",
            ),
            (
                ".github/workflows/publish.yml",
                "      - name: Upload mapping archive\n        run: zip -j mapping.zip dist/out\n",
                "mapping.zip",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Deobfuscate\n        run: retrace stacktrace.txt\n",
                "retrace",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Deobfuscate uppercase\n        run: ReTrace.sh stacktrace.txt\n",
                "retrace",
            ),
        )
        for rel_wf, snippet, expected_fragment in positive_cases:
            with self.subTest(workflow=rel_wf, fragment=expected_fragment):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_wf
                content = wf_path.read_text(encoding="utf-8")
                wf_path.write_text(content + "\n" + snippet, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_wf}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/publish.yml"
        content = wf_path.read_text(encoding="utf-8")
        safe_snippet = (
            "\n      # Do not upload mapping.txt, mapping.zip, or invoke retrace\n"
            "      - name: Check retraceable diagnostics\n"
            "        run: echo \"retracing disabled for unminified builds\"\n"
        )
        wf_path.write_text(content + safe_snippet, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected workflow comments and non-word-bounded retrace words to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_enable_r8_in_gradle_properties_and_ignores_comments(self) -> None:
        positive_cases = (
            ("gradle.properties", "android.enableR8=true\n", "android.enableR8"),
            ("gradle.properties", "android.enableR8.fullMode=true\n", "android.enableR8.fullMode"),
            (
                "gradle.properties",
                "  android.enableR8.optimizedResourceShrinking = true\n",
                "android.enableR8.optimizedResourceShrinking",
            ),
            ("app/gradle.properties", "android.enableR8.fullMode: false\n", "android.enableR8.fullMode"),
        )
        for rel_prop, line, expected_prop in positive_cases:
            with self.subTest(prop_file=rel_prop, prop=expected_prop):
                fixture = self._create_repo_fixture()
                prop_path = fixture / rel_prop
                existing = prop_path.read_text(encoding="utf-8") if prop_path.exists() else ""
                prop_path.write_text(existing + "\n" + line, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_prop}:", result.stderr)
                self.assertIn(expected_prop, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        prop_path = fixture / "gradle.properties"
        existing = prop_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n# android.enableR8.fullMode=true\n"
            "  # android.enableR8=true\n"
            "! android.enableR8.optimizedResourceShrinking=true\n"
            "  !android.enableR8.fullMode=false\n"
        )
        prop_path.write_text(existing + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected # and ! comments in gradle.properties to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_r8_and_proguard_in_build_logic_and_ignores_comments(self) -> None:
        plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
        positive_cases = (
            ("isMinifyEnabled = true", "isMinifyEnabled = true"),
            ('consumerProguardFiles("consumer-rules.txt")', "proguardFiles"),
        )
        for snippet, expected_fragment in positive_cases:
            with self.subTest(snippet=snippet):
                fixture = self._create_repo_fixture()
                plugin_path = fixture / plugin_rel
                content = plugin_path.read_text(encoding="utf-8")
                target = "            android.defaultConfig {\n"
                self.assertIn(target, content)
                plugin_path.write_text(
                    content.replace(target, f"{target}                {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{plugin_rel}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        plugin_path = fixture / plugin_rel
        content = plugin_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n// Policy reminder: never set isMinifyEnabled = true\n"
            "/* Outer comment\n"
            "   /* Nested Kotlin block comment */\n"
            '   consumerProguardFiles("consumer-rules.txt")\n'
            "*/\n"
        )
        plugin_path.write_text(content + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected comments in build-logic sources to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_r8_references_in_composite_actions_and_ignores_comments(self) -> None:
        action_rel = ".github/actions/setup-gradle-config-cache/action.yml"
        positive_cases = (
            (
                "    - name: Upload mapping\n      shell: bash\n      run: cp app/build/outputs/mapping/release/mapping.txt dist/\n",
                "mapping.txt",
            ),
            (
                "    - name: Deobfuscate\n      shell: bash\n      run: retrace stacktrace.txt\n",
                "retrace",
            ),
        )
        for snippet, expected_fragment in positive_cases:
            with self.subTest(fragment=expected_fragment):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                action_path = fixture / action_rel
                content = action_path.read_text(encoding="utf-8")
                action_path.write_text(content + "\n" + snippet, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{action_rel}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_path = fixture / action_rel
        content = action_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n    # Policy reminder: never invoke retrace or publish mapping.txt\n"
        )
        action_path.write_text(content + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected comments in composite actions to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_fails_when_wear_gradle_reintroduces_hardcoded_2g_heap(self) -> None:
        fixture = self._create_repo_fixture()
        wear_gradle = fixture / "wear/build.gradle.kts"
        content = wear_gradle.read_text(encoding="utf-8")
        target = "test.maxHeapSize = wearTestMaxHeapSize"
        self.assertIn(target, content)
        wear_gradle.write_text(
            content.replace(target, 'test.maxHeapSize = "2g"', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('must not hardcode maxHeapSize = "2g"', result.stderr)

    def test_fails_when_wear_gradle_reads_available_processors_outside_do_first(self) -> None:
        fixture = self._create_repo_fixture()
        wear_gradle = fixture / "wear/build.gradle.kts"
        content = wear_gradle.read_text(encoding="utf-8")
        target = "test.enabled = hasWearUnitTestSources"
        self.assertIn(target, content)
        wear_gradle.write_text(
            content.replace(
                target,
                target + "\n            test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("availableProcessors() must be evaluated inside doFirst", result.stderr)

    def test_fails_when_wear_gradle_omits_g1gc_or_max_test_forks(self) -> None:
        cases = (
            ("configureTestWorkerIsolation(", "noopIsolation(", "configureTestWorkerIsolation"),
            ('"linkpoint.maxTestForks"', '"linkpoint.otherProp"', "-Plinkpoint.maxTestForks support"),
        )
        for target, replacement, expected_err in cases:
            with self.subTest(expected_err=expected_err):
                fixture = self._create_repo_fixture()
                wear_gradle = fixture / "wear/build.gradle.kts"
                content = wear_gradle.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wear_gradle.write_text(
                    content.replace(target, replacement),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

    def _assert_extracted_module_unit_test_memory_and_fork_guardrails(
        self,
        module_name: str,
        rel_path: str,
    ) -> None:
        with self.subTest(module=module_name, case="rejects_hardcoded_2g_heap"):
            fixture = self._create_repo_fixture()
            gradle_path = fixture / rel_path
            content = gradle_path.read_text(encoding="utf-8")
            gradle_path.write_text(
                content + '\ntasks.withType<Test>().configureEach { maxHeapSize = "2g" }\n',
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{rel_path}:", result.stderr)
            self.assertIn('must not hardcode maxHeapSize = "2g"', result.stderr)

        with self.subTest(module=module_name, case="rejects_available_processors_outside_do_first"):
            fixture = self._create_repo_fixture()
            gradle_path = fixture / rel_path
            content = gradle_path.read_text(encoding="utf-8")
            gradle_path.write_text(
                content
                + "\ntasks.withType<Test>().configureEach { maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1) }\n",
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{rel_path}:", result.stderr)
            self.assertIn("availableProcessors() must be evaluated inside doFirst", result.stderr)

        with self.subTest(module=module_name, case="rejects_removing_convention_plugin_without_inline_flags"):
            fixture = self._create_repo_fixture()
            gradle_path = fixture / rel_path
            content = gradle_path.read_text(encoding="utf-8")
            self.assertIn('id("linkpoint.android-library")', content)
            updated = content.replace('id("linkpoint.android-library")', "", 1)
            updated = updated.replace('id("linkpoint.android-library-robolectric")', "", 1)
            gradle_path.write_text(
                updated,
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{rel_path}:", result.stderr)
            self.assertIn("configureTestWorkerIsolation", result.stderr)

        with self.subTest(module=module_name, case="skips_when_gradle_is_absent"):
            fixture = self._create_repo_fixture()
            (fixture / rel_path).unlink()
            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )
            self.assertIn(
                f"{rel_path} not present; skipping {module_name} unit test guardrail.",
                result.stdout,
            )

    def test_extracted_module_world_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":world",
            "world/build.gradle.kts",
        )

    def test_extracted_module_viewer_contracts_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":viewer-contracts",
            "viewer-contracts/build.gradle.kts",
        )

    def test_extracted_module_viewer_data_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":viewer-data",
            "viewer-data/build.gradle.kts",
        )

    def test_extracted_module_media_audio_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":media-audio",
            "media-audio/build.gradle.kts",
        )

    def test_extracted_module_viewer_host_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":viewer-host",
            "viewer-host/build.gradle.kts",
        )

    def test_extracted_module_viewer_theme_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":viewer-theme",
            "viewer-theme/build.gradle.kts",
        )

    def test_extracted_module_viewer_ui_state_unit_test_memory_and_fork_guardrails(self) -> None:
        self._assert_extracted_module_unit_test_memory_and_fork_guardrails(
            ":viewer-ui-state",
            "viewer-ui-state/build.gradle.kts",
        )

    def test_android_library_convention_plugin_unit_test_memory_and_fork_guardrails(self) -> None:
        plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
        with self.subTest(plugin=plugin_rel, case="rejects_hardcoded_2g_heap"):
            fixture = self._create_repo_fixture()
            plugin_path = fixture / plugin_rel
            content = plugin_path.read_text(encoding="utf-8")
            self.assertIn("test.maxHeapSize = testMaxHeapSize", content)
            plugin_path.write_text(
                content.replace("test.maxHeapSize = testMaxHeapSize", 'test.maxHeapSize = "2g"', 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{plugin_rel}:", result.stderr)
            self.assertIn('must not hardcode maxHeapSize = "2g"', result.stderr)

        with self.subTest(plugin=plugin_rel, case="rejects_available_processors_outside_do_first"):
            fixture = self._create_repo_fixture()
            plugin_path = fixture / plugin_rel
            content = plugin_path.read_text(encoding="utf-8")
            self.assertIn("test.enabled = hasModuleTestSources", content)
            plugin_path.write_text(
                content.replace(
                    "test.enabled = hasModuleTestSources",
                    "test.enabled = hasModuleTestSources\n                    test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)",
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{plugin_rel}:", result.stderr)
            self.assertIn("availableProcessors() must be evaluated inside doFirst", result.stderr)

        for target, replacement, expected_err in (
            ("configureTestWorkerIsolation(", "noopIsolation(", "configureTestWorkerIsolation"),
            (
                "DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE",
                "DEFAULT_OTHER_METASPACE_SIZE",
                "512m",
            ),
            ('"linkpoint.maxTestForks"', '"linkpoint.otherProp"', "-Plinkpoint.maxTestForks support"),
            (
                '"linkpoint.${camelModuleName}TestMaxParallelForks"',
                '"linkpoint.otherProp"',
                "per-module TestMaxParallelForks support",
            ),
            (
                '"linkpoint.${camelModuleName}TestMaxHeapSize"',
                '"linkpoint.otherProp"',
                "per-module TestMaxHeapSize support",
            ),
        ):
            with self.subTest(plugin=plugin_rel, case=expected_err):
                fixture = self._create_repo_fixture()
                plugin_path = fixture / plugin_rel
                content = plugin_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                plugin_path.write_text(content.replace(target, replacement), encoding="utf-8")
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{plugin_rel}:", result.stderr)
                self.assertIn(expected_err, result.stderr)

    def test_android_library_robolectric_convention_plugin_unit_test_memory_and_fork_guardrails(self) -> None:
        robo_plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryRobolectricConventionPlugin.kt"
        for target, replacement, expected_err in (
            ("configureTestWorkerIsolation(", "noopIsolation(", "configureTestWorkerIsolation"),
            (
                "DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE",
                "DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE",
                "1024m",
            ),
            (
                '"linkpoint.${camelModuleName}TestMaxHeapSize"',
                '"linkpoint.otherProp"',
                "per-module TestMaxHeapSize support",
            ),
        ):
            with self.subTest(plugin=robo_plugin_rel, case=expected_err):
                fixture = self._create_repo_fixture()
                plugin_path = fixture / robo_plugin_rel
                content = plugin_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                plugin_path.write_text(content.replace(target, replacement), encoding="utf-8")
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{robo_plugin_rel}:", result.stderr)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_android_module_with_unit_tests_omits_robolectric_test_limiter(self) -> None:
        with self.subTest(case="direct_module_omits_plugin"):
            fixture = self._create_repo_fixture()
            app_gradle = fixture / "app/build.gradle.kts"
            content = app_gradle.read_text(encoding="utf-8")
            target = '    id("linkpoint.robolectric-test-limiter")\n'
            self.assertIn(target, content)
            app_gradle.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("app/build.gradle.kts:", result.stderr)
            self.assertIn('id("linkpoint.robolectric-test-limiter")', result.stderr)

        with self.subTest(case="commented_out_plugin_does_not_satisfy_guardrail"):
            fixture = self._create_repo_fixture()
            app_gradle = fixture / "app/build.gradle.kts"
            content = app_gradle.read_text(encoding="utf-8")
            target = '    id("linkpoint.robolectric-test-limiter")'
            self.assertIn(target, content)
            app_gradle.write_text(
                content.replace(target, '    // id("linkpoint.robolectric-test-limiter")', 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("app/build.gradle.kts:", result.stderr)
            self.assertIn('id("linkpoint.robolectric-test-limiter")', result.stderr)

        with self.subTest(case="android_library_module_with_src_test_omits_limiter"):
            fixture = self._create_repo_fixture()
            world_guardrail_stub = (
                fixture
                / "world/src/test/kotlin/app/linkpoint/viewer/world/NoWallClockPollingGuardrailTest.kt"
            )
            world_guardrail_stub.parent.mkdir(parents=True, exist_ok=True)
            world_guardrail_stub.write_text(
                _stub_polling_guardrail_test("world", "app.linkpoint.viewer.world"),
                encoding="utf-8",
            )
            world_gradle = fixture / "world/build.gradle.kts"
            content = world_gradle.read_text(encoding="utf-8")
            target = '    id("linkpoint.android-library")\n'
            robo_target = '    id("linkpoint.android-library-robolectric")\n'
            self.assertIn(target, content)
            self.assertIn(robo_target, content)
            inline_worker_tokens = (
                "\n"
                '// Inline worker config without linkpoint.robolectric-test-limiter\n'
                'val _forkEvery = resolveConfiguredTestForkEvery(providers, "linkpoint.worldTestForkEvery", 64L)\n'
                'val _maxForks = "linkpoint.maxTestForks" + "linkpoint.worldTestMaxParallelForks" + "linkpoint.worldTestMaxHeapSize"\n'
                "configureTestWorkerIsolation(test, _forkEvery, DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE)\n"
                "configureUnitTestMethodTimeoutWatchdog(test)\n"
            )
            world_gradle.write_text(
                content.replace(target, "", 1).replace(robo_target, "", 1) + inline_worker_tokens,
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("world/build.gradle.kts:", result.stderr)
            self.assertIn('id("linkpoint.robolectric-test-limiter")', result.stderr)

        with self.subTest(case="convention_plugin_omits_robolectric_test_limiter"):
            fixture = self._create_repo_fixture()
            plugin_path = fixture / "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryRobolectricConventionPlugin.kt"
            content = plugin_path.read_text(encoding="utf-8")
            target = '        target.pluginManager.apply("linkpoint.robolectric-test-limiter")\n'
            self.assertIn(target, content)
            plugin_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("AndroidLibraryRobolectricConventionPlugin.kt:", result.stderr)
            self.assertIn("linkpoint.robolectric-test-limiter", result.stderr)

    def test_fails_when_app_compile_debug_omits_extracted_android_library_module(self) -> None:
        for mod in (":viewer-host", ":viewer-theme", ":viewer-ui-state"):
            for task_suffix in ("compileDebugKotlin", "compileDebugUnitTestKotlin"):
                task = f"{mod}:{task_suffix}"
                with self.subTest(module=mod, task=task, case="missing_from_run_step"):
                    fixture = self._create_repo_fixture(writable_dirs=(".github",))
                    workflow = fixture / ".github/workflows/reusable-verify.yml"
                    content = workflow.read_text(encoding="utf-8")
                    target = f"            {task} \\\n"
                    self.assertIn(target, content)
                    workflow.write_text(content.replace(target, "", 1), encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"reusable-verify.yml (job lib-compile-debug): must run {task}",
                        result.stderr,
                    )

                with self.subTest(module=mod, task=task, case="missing_from_task_signature"):
                    fixture = self._create_repo_fixture(writable_dirs=(".github",))
                    workflow = fixture / ".github/workflows/reusable-verify.yml"
                    content = workflow.read_text(encoding="utf-8")
                    target = f" {task} "
                    self.assertIn(target, content)
                    workflow.write_text(content.replace(target, " ", 1), encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include {task}",
                        result.stderr,
                    )

    def test_dynamic_android_library_discovery_enforces_future_module_and_ignores_pure_jvm_module(
        self,
    ) -> None:
        future_mod = ":viewer-future-panel"
        future_dir = "viewer-future-panel"
        future_task = f"{future_mod}:compileDebugKotlin"
        future_unit_test_task = f"{future_mod}:compileDebugUnitTestKotlin"
        future_heap_prop = "linkpoint.viewerFuturePanelTestMaxHeapSize"
        future_forks_prop = "linkpoint.viewerFuturePanelTestMaxParallelForks"

        with self.subTest(case="future_android_library_omitted_from_app_compile_debug"):
            fixture = self._create_repo_fixture()
            settings = fixture / "settings.gradle.kts"
            settings_content = settings.read_text(encoding="utf-8")
            anchor = '    include(":viewer-ui-state")\n'
            self.assertIn(anchor, settings_content)
            settings.write_text(
                settings_content.replace(anchor, anchor + f'    include("{future_mod}")\n', 1),
                encoding="utf-8",
            )
            future_build = fixture / future_dir / "build.gradle.kts"
            future_build.parent.mkdir(parents=True, exist_ok=True)
            future_build.write_text(
                'plugins {\n    id("linkpoint.android-library")\n    alias(libs.plugins.android.library)\n}\n',
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug): must run {future_task}",
                result.stderr,
            )
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include {future_task}",
                result.stderr,
            )
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug): must run {future_unit_test_task}",
                result.stderr,
            )
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include {future_unit_test_task}",
                result.stderr,
            )

        def register_verification_metadata_task(
            fixture: Path,
            module_dir: str,
            task_name: str,
        ) -> None:
            refresh_wf = fixture / ".github/workflows/refresh-verification-metadata.yml"
            refresh_content = refresh_wf.read_text(encoding="utf-8")
            refresh_anchor = "            :mockgrid:compileTestKotlin \\\n"
            self.assertEqual(refresh_content.count(refresh_anchor), 2)
            refresh_wf.write_text(
                refresh_content.replace(
                    refresh_anchor,
                    refresh_anchor + f"            {task_name} \\\n",
                ),
                encoding="utf-8",
            )
            for doc_rel in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
                doc_path = fixture / doc_rel
                doc_content = doc_path.read_text(encoding="utf-8")
                idx = doc_content.index("--write-verification-metadata")
                start = doc_content.rfind("`", 0, idx)
                end = doc_content.find("`", idx)
                cmd = doc_content[start : end + 1]
                doc_anchor = " :mockgrid:compileTestKotlin "
                self.assertIn(doc_anchor, cmd)
                doc_path.write_text(
                    doc_content[:start]
                    + cmd.replace(doc_anchor, f" :mockgrid:compileTestKotlin {task_name} ", 1)
                    + doc_content[end + 1 :],
                    encoding="utf-8",
                )
            build_rel = f"{module_dir}/build.gradle.kts"
            codeowners_path = fixture / ".github/CODEOWNERS"
            codeowners_content = codeowners_path.read_text(encoding="utf-8")
            co_anchor = "/macrobenchmark/build.gradle.kts @Kaleaon\n"
            self.assertIn(co_anchor, codeowners_content)
            codeowners_path.write_text(
                codeowners_content.replace(
                    co_anchor,
                    co_anchor + f"/{build_rel} @Kaleaon\n",
                    1,
                ),
                encoding="utf-8",
            )

        with self.subTest(case="future_android_library_enforces_unit_test_memory_and_fork_guardrails"):
            for violation_case, extra_gradle, expected_err in (
                (
                    "hardcoded_2g_heap",
                    'plugins {\n    id("linkpoint.android-library")\n}\ntasks.withType<Test>().configureEach { maxHeapSize = "2g" }\n',
                    f'must not hardcode maxHeapSize = "2g"; use {future_heap_prop} with 1536m default.',
                ),
                (
                    "available_processors_outside_do_first",
                    'plugins {\n    id("linkpoint.android-library")\n}\ntasks.withType<Test>().configureEach { maxParallelForks = Runtime.getRuntime().availableProcessors() }\n',
                    "availableProcessors() must be evaluated inside doFirst",
                ),
                (
                    "raw_android_library_without_convention_plugin",
                    "plugins {\n    alias(libs.plugins.android.library)\n}\n",
                    f"-P{future_forks_prop} support",
                ),
            ):
                with self.subTest(violation=violation_case):
                    fixture = self._create_repo_fixture(writable_dirs=(".github",))
                    settings = fixture / "settings.gradle.kts"
                    settings_content = settings.read_text(encoding="utf-8")
                    anchor = '    include(":viewer-ui-state")\n'
                    settings.write_text(
                        settings_content.replace(anchor, anchor + f'    include("{future_mod}")\n', 1),
                        encoding="utf-8",
                    )
                    workflow = fixture / ".github/workflows/reusable-verify.yml"
                    wf_content = workflow.read_text(encoding="utf-8")
                    wf_content = wf_content.replace(
                        " :viewer-ui-state:compileDebugKotlin ",
                        f" :viewer-ui-state:compileDebugKotlin {future_task} ",
                        1,
                    ).replace(
                        "            :viewer-ui-state:compileDebugKotlin \\\n",
                        f"            :viewer-ui-state:compileDebugKotlin \\\n            {future_task} \\\n",
                        1,
                    ).replace(
                        " :viewer-ui-state:compileDebugUnitTestKotlin ",
                        f" :viewer-ui-state:compileDebugUnitTestKotlin {future_unit_test_task} ",
                        1,
                    ).replace(
                        "            :viewer-ui-state:compileDebugUnitTestKotlin \\\n",
                        f"            :viewer-ui-state:compileDebugUnitTestKotlin \\\n            {future_unit_test_task} \\\n",
                        1,
                    )
                    workflow.write_text(wf_content, encoding="utf-8")
                    register_verification_metadata_task(
                        fixture,
                        future_dir,
                        f"{future_mod}:compileDebugUnitTestKotlin",
                    )
                    auto_publish = fixture / "docs/AUTO-PUBLISH.md"
                    ap_content = auto_publish.read_text(encoding="utf-8")
                    auto_publish.write_text(
                        ap_content + f"\n<!-- {future_mod} -->\n`{future_mod}`\n",
                        encoding="utf-8",
                    )
                    future_build = fixture / future_dir / "build.gradle.kts"
                    future_build.parent.mkdir(parents=True, exist_ok=True)
                    future_build.write_text(extra_gradle, encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(f"{future_dir}/build.gradle.kts:", result.stderr)
                    self.assertIn(expected_err, result.stderr)

        with self.subTest(case="pure_jvm_module_does_not_trigger_false_positives"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            settings = fixture / "settings.gradle.kts"
            settings_content = settings.read_text(encoding="utf-8")
            anchor = 'include(":core")\n'
            self.assertIn(anchor, settings_content)
            settings.write_text(
                settings_content.replace(anchor, anchor + 'include(":future-jvm-tool")\n', 1),
                encoding="utf-8",
            )
            register_verification_metadata_task(
                fixture,
                "future-jvm-tool",
                ":future-jvm-tool:compileTestKotlin",
            )
            jvm_build = fixture / "future-jvm-tool" / "build.gradle.kts"
            jvm_build.parent.mkdir(parents=True, exist_ok=True)
            jvm_build.write_text(
                'plugins {\n    kotlin("jvm")\n}\n',
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Pure-JVM module should not trigger Android library guardrails.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsGradleNoR8Test)


if __name__ == "__main__":
    unittest.main()
