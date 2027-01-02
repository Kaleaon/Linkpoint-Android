#!/usr/bin/env python3
"""Documentation and pre-commit hook parity guardrail tests for tools/ci/check_repo_guardrails.sh."""

from __future__ import annotations

import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from guardrail_test_harness import (  # noqa: E402
    CheckRepoGuardrailsTestBase,
    REPO_ROOT,
)
import parallel_unittest  # noqa: E402


class CheckRepoGuardrailsDocsHooksTest(CheckRepoGuardrailsTestBase):
    def test_passes_with_synced_docs_and_guardrail_parity(self) -> None:
        fixture = self._create_repo_fixture()
        agents_text = (fixture / "AGENTS.md").read_text(encoding="utf-8")
        auto_publish_text = (fixture / "docs/AUTO-PUBLISH.md").read_text(encoding="utf-8")
        self.assertIn("resolveVerificationDependencies", agents_text)
        self.assertIn(":app:compileDebugAndroidTestKotlin", agents_text)
        self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", agents_text)
        self.assertIn("resolveVerificationDependencies", auto_publish_text)
        self.assertIn(":app:compileDebugAndroidTestKotlin", auto_publish_text)
        self.assertIn("verify / Verify Gate", auto_publish_text)
        self.assertIn("verify / Android App Instrumentation & JNI Tests", auto_publish_text)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_agents_md_omits_managed_device_command(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = ":app:pixel6Api34AtdDebugAndroidTest"
        self.assertIn(target, content)
        agents_path.write_text(content.replace(target, ":app:testDebugUnitTest"), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: must document local :app:pixel6Api34AtdDebugAndroidTest instrumentation command",
            result.stderr,
        )

    def test_fails_when_agents_md_full_ci_suite_omits_world_task(self) -> None:
        tasks = (
            ":world:testDebugUnitTest",
            ":world:lintDebug",
            ":world:lintRelease",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_full_ci_suite_omits_viewer_data_or_media_audio_task(self) -> None:
        tasks = (
            ":viewer-data:testDebugUnitTest",
            ":media-audio:testDebugUnitTest",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-data:lintRelease",
            ":media-audio:lintRelease",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_full_ci_suite_omits_viewer_contracts_task(self) -> None:
        tasks = (
            ":viewer-contracts:testDebugUnitTest",
            ":viewer-contracts:lintDebug",
            ":viewer-contracts:lintRelease",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_omits_full_ci_suite_command_block(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        suite_idx = content.index("- Full CI check suite")
        next_bullet_idx = content.index("\n- Pure-JVM check suite", suite_idx)
        updated_content = content[:suite_idx] + content[next_bullet_idx + 1 :]
        agents_path.write_text(updated_content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: missing Full CI check suite ./gradlew command",
            result.stderr,
        )

    def test_accepts_multiline_backslash_continuation_in_agents_md_full_ci_suite(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = " :wear:testDebugUnitTest "
        self.assertIn(target, content)
        updated_content = content.replace(target, " \\\n    :wear:testDebugUnitTest ", 1)
        agents_path.write_text(updated_content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0 with backslash continuation.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_agents_md_check_release_builds_mismatches_gradle(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = "checkReleaseBuilds = true"
        self.assertIn(target, content)
        agents_path.write_text(
            content.replace(target, "checkReleaseBuilds = false", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: must document checkReleaseBuilds = true matching app/build.gradle.kts",
            result.stderr,
        )

    def test_fails_when_auto_publish_app_build_command_includes_stale_assemble_debug(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        target = "./gradlew :app:checkReleaseAarMetadata :app:assembleRelease"
        replacement = "./gradlew :app:checkReleaseAarMetadata :app:assembleDebug :app:assembleRelease"
        self.assertIn(target, content)
        doc_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'docs/AUTO-PUBLISH.md: Gradle tasks for "verify / Android App Debug & Release APKs"',
            result.stderr,
        )
        self.assertIn("must match reusable-verify.yml job app-build", result.stderr)

    def test_fails_when_docs_claim_push_triggered_publishing(self) -> None:
        cases = (
            (
                "AGENTS.md",
                "code pushes to `main` are verified and published once by `.github/workflows/publish.yml`.",
            ),
            (
                "docs/AUTO-PUBLISH.md",
                "**Trigger** — every push to `main` that changes code or build files.",
            ),
            (
                "README.md",
                "This repo publishes itself: every code push to `main` is tested, built, and released automatically.",
            ),
        )
        for rel_path, stale_claim in cases:
            with self.subTest(doc=rel_path):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                doc_path.write_text(content + f"\n{stale_claim}\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: claims push-triggered publishing to main, but .github/workflows/publish.yml has no push trigger",
                    result.stderr,
                )

    def test_fails_when_pre_commit_or_agents_md_omits_required_local_checks(self) -> None:
        required_checks = (
            "python3 tools/ci/run_helper_tests.py",
        )
        for rel_path in (".githooks/pre-commit", "AGENTS.md"):
            for check in required_checks:
                with self.subTest(file=rel_path, check=check):
                    writable_dirs = (".githooks",) if rel_path.startswith(".githooks/") else ()
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(check, content)
                    target_path.write_text(content.replace(check, "REMOVED_CHECK"), encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f'{rel_path}: missing required local check "{check}"',
                        result.stderr,
                    )

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_texcomp_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeTexcomp"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeTexcomp"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeTexcomp" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeTexcomp", content)
                target_path.write_text(
                    content.replace(":app:testNativeTexcomp", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_occlusion_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeOcclusion"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeOcclusion"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeOcclusion" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeOcclusion", content)
                target_path.write_text(
                    content.replace(":app:testNativeOcclusion", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_j2k_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeJ2k"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeJ2k"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeJ2k" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeJ2k", content)
                target_path.write_text(
                    content.replace(":app:testNativeJ2k", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_vorbis_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeVorbis"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeVorbis"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeVorbis" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeVorbis", content)
                target_path.write_text(
                    content.replace(":app:testNativeVorbis", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_android_test_compile_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:compileDebugAndroidTestKotlin"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:compileDebugAndroidTestKotlin"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:compileDebugAndroidTestKotlin" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:compileDebugAndroidTestKotlin", content)
                target_path.write_text(
                    content.replace(":app:compileDebugAndroidTestKotlin", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_build_logic_test_task(self) -> None:
        task = ":build-logic:test"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_wear_contract_test_task(self) -> None:
        task = ":wear-contract:test"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_core_settings_test_task(self) -> None:
        task = ":core:settingsTest"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_roborazzi_verify_task(self) -> None:
        task = ":app:verifyRoborazziDebug"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_world_tasks(self) -> None:
        world_tasks = (
            ":world:testDebugUnitTest",
            ":world:lintDebug",
            ":world:lintRelease",
        )
        for task in world_tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def _assert_pre_commit_agents_md_and_ci_require_module_tasks(
        self,
        module_tasks: tuple[str, ...],
    ) -> None:
        for task in module_tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_viewer_data_tasks(
        self,
    ) -> None:
        self._assert_pre_commit_agents_md_and_ci_require_module_tasks(
            (
                ":viewer-data:testDebugUnitTest",
                ":viewer-data:lintDebug",
                ":viewer-data:lintRelease",
            )
        )

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_media_audio_tasks(
        self,
    ) -> None:
        self._assert_pre_commit_agents_md_and_ci_require_module_tasks(
            (
                ":media-audio:testDebugUnitTest",
                ":media-audio:lintDebug",
                ":media-audio:lintRelease",
            )
        )

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_viewer_contracts_tasks(
        self,
    ) -> None:
        module_tasks = (
            ":viewer-contracts:testDebugUnitTest",
            ":viewer-contracts:lintDebug",
            ":viewer-contracts:lintRelease",
        )
        for task in module_tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_fails_when_agents_md_has_stale_or_missing_gradle_wrapper_version(self) -> None:
        wrapper_props = (REPO_ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(
            encoding="utf-8"
        )
        match = re.search(r"gradle-(\d+\.\d+(?:\.\d+)?)-(?:bin|all)\.zip", wrapper_props)
        self.assertIsNotNone(match)
        assert match is not None
        pinned_version = match.group(1)
        expected_label = f"Gradle {pinned_version}"
        stale_label = "Gradle 9.9.3" if pinned_version != "9.9.3" else "Gradle 9.9.2"

        with self.subTest(case="stale_version_replaces_pinned"):
            fixture = self._create_repo_fixture()
            agents_path = fixture / "AGENTS.md"
            content = agents_path.read_text(encoding="utf-8")
            self.assertIn(expected_label, content)
            agents_path.write_text(
                content.replace(expected_label, stale_label),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'AGENTS.md: must document pinned Gradle wrapper version "{expected_label}"',
                result.stderr,
            )
            self.assertIn(
                f'AGENTS.md: references stale Gradle version(s) ["{stale_label}"] (expected "{expected_label}")',
                result.stderr,
            )

        with self.subTest(case="missing_gradle_version"):
            fixture = self._create_repo_fixture()
            agents_path = fixture / "AGENTS.md"
            content = agents_path.read_text(encoding="utf-8")
            agents_path.write_text(
                content.replace(expected_label, "Gradle"),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'AGENTS.md: must document pinned Gradle wrapper version "{expected_label}"',
                result.stderr,
            )

    def test_fails_when_agents_md_omits_roborazzi_record_task(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        self.assertIn(":app:recordRoborazziDebug", content)
        agents_path.write_text(
            content.replace(":app:recordRoborazziDebug", "REMOVED_TASK"),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: must document :app:recordRoborazziDebug for regenerating approved Roborazzi snapshot baselines",
            result.stderr,
        )

    def test_fails_when_agents_md_or_pre_commit_omits_roborazzi_only_with_record_task(self) -> None:
        cases = (
            (
                "AGENTS.md",
                (),
                "./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true",
                "./gradlew :app:recordRoborazziDebug",
                "AGENTS.md: :app:recordRoborazziDebug command must include -Plinkpoint.roborazziOnly=true",
            ),
            (
                ".githooks/pre-commit",
                (".githooks",),
                "./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true",
                "./gradlew :app:recordRoborazziDebug",
                ".githooks/pre-commit: :app:recordRoborazziDebug hint must include -Plinkpoint.roborazziOnly=true",
            ),
        )
        for rel_path, writable_dirs, old_snippet, new_snippet, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(old_snippet, content)
                target_path.write_text(
                    content.replace(old_snippet, new_snippet),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_bare_roborazzi_record_command_sits_beside_flagged_one(self) -> None:
        cases = (
            (
                "AGENTS.md",
                (),
                "\n`./gradlew :app:recordRoborazziDebug`\n",
                "AGENTS.md: :app:recordRoborazziDebug command must include -Plinkpoint.roborazziOnly=true",
            ),
            (
                ".githooks/pre-commit",
                (".githooks",),
                '\necho "./gradlew :app:recordRoborazziDebug"\n',
                ".githooks/pre-commit: :app:recordRoborazziDebug hint must include -Plinkpoint.roborazziOnly=true",
            ),
        )
        for rel_path, writable_dirs, appended, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                # The flagged command stays; only a bare duplicate is added.
                self.assertIn(
                    "./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true",
                    content,
                )
                target_path.write_text(content + appended, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_auto_publish_md_references_stale_setup_gradle_v5(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        self.assertIn("gradle/actions/setup-gradle@v6.5.0", content)
        doc_path.write_text(
            content.replace("gradle/actions/setup-gradle@v6.5.0", "gradle/actions/setup-gradle@v5", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'docs/AUTO-PUBLISH.md: must not reference stale "setup-gradle@v5"',
            result.stderr,
        )

    def test_fails_when_pre_commit_or_agents_md_omits_wear_local_tasks(self) -> None:
        wear_tasks = (
            ":wear:testDebugUnitTest",
            ":wear:checkDebugAarMetadata",
            ":wear:checkReleaseAarMetadata",
            ":wear:lintDebug",
            ":wear:lintRelease",
        )
        for task in wear_tasks:
            for rel_path, writable_dirs in (
                (".githooks/pre-commit", (".githooks",)),
                ("AGENTS.md", ()),
            ):
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_WEAR_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f'{rel_path}: missing required Wear local task "{task}"',
                        result.stderr,
                    )

    def test_fails_when_pre_commit_uses_gnu_grep_p(self) -> None:
        for forbidden_line in (
            "if grep -qUaP '\\xef\\xbf\\xbd\\xef\\xbf\\xbd' foo; then exit 1; fi",
            "if grep -Pqa 'foo' bar; then exit 1; fi",
            "if grep --perl-regexp 'foo' bar; then exit 1; fi",
        ):
            with self.subTest(line=forbidden_line):
                fixture = self._create_repo_fixture(writable_dirs=(".githooks",))
                hook_path = fixture / ".githooks/pre-commit"
                content = hook_path.read_text(encoding="utf-8")
                hook_path.write_text(content + f"\n{forbidden_line}\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    ".githooks/pre-commit: must not use non-portable GNU grep -P / --perl-regexp flags",
                    result.stderr,
                )

    def test_fails_when_agents_md_omits_unskippable_debug_lint_doc(self) -> None:
        fixture = self._create_repo_fixture()
        agents_md = fixture / "AGENTS.md"
        content = agents_md.read_text(encoding="utf-8")
        self.assertIn("app-lint-debug", content)
        agents_md.write_text(
            content.replace("app-lint-debug", "app-lint-step"),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("AGENTS.md: must document that app-tests passes --continue and app-lint-debug runs :app:lintDebug", result.stderr)

    def test_fails_when_pre_commit_agents_md_or_auto_publish_omits_wear_contract_or_viewer_host_tasks(self) -> None:
        tasks = (
            ":wear-contract:test",
            ":viewer-host:testDebugUnitTest",
            ":viewer-host:lintDebug",
            ":viewer-host:lintRelease",
        )
        for task in tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    "docs/AUTO-PUBLISH.md",
                    (),
                    f'docs/AUTO-PUBLISH.md: missing required CI task "{task}"',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_dynamic_ci_task_extraction_fails_when_future_task_missing_from_hooks_and_docs(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "            :viewer-host:lintDebug \\\n"
        future_task = ":future-feature:lintDebug"
        self.assertIn(needle, original)
        workflow.write_text(
            original.replace(needle, needle + f"            {future_task} \\\n", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f'.githooks/pre-commit: missing required CI task "{future_task}"', result.stderr)
        self.assertIn(f'AGENTS.md: missing required CI task "{future_task}"', result.stderr)
        self.assertIn(f'docs/AUTO-PUBLISH.md: missing required CI task "{future_task}"', result.stderr)

    def test_dynamic_ci_task_extraction_ignores_dry_run_steps(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "            :app:assembleDebugAndroidTest \\\n"
        self.assertIn(needle, original)
        workflow.write_text(
            original.replace(
                needle,
                "            :app:assembleDebugAndroidTest :dry-run-only:test \\\n",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Dry-run step task should not trigger parity error.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_pre_commit_roborazzi_gating_drifts_from_detect_ci_changes(self) -> None:
        with self.subTest(case="pre-commit drops --check-precommit-roborazzi"):
            fixture = self._create_repo_fixture(writable_dirs=(".githooks",))
            hook = fixture / ".githooks/pre-commit"
            content = hook.read_text(encoding="utf-8")
            self.assertIn("tools/ci/detect_ci_changes.py --check-precommit-roborazzi", content)
            hook.write_text(
                content.replace("tools/ci/detect_ci_changes.py --check-precommit-roborazzi", "true"),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                ".githooks/pre-commit: must delegate Roborazzi path triggering to tools/ci/detect_ci_changes.py --check-precommit-roborazzi",
                result.stderr,
            )

        with self.subTest(case="agents md omits viewer-host roborazzi trigger path"):
            fixture = self._create_repo_fixture()
            agents = fixture / "AGENTS.md"
            content = agents.read_text(encoding="utf-8")
            self.assertIn("`viewer-host/`", content)
            agents.write_text(
                content.replace("`viewer-host/`", "`removed-path/`"),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                'AGENTS.md: must document pre-commit Roborazzi trigger path "viewer-host/"',
                result.stderr,
            )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsDocsHooksTest)


if __name__ == "__main__":
    unittest.main()
