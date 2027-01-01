#!/usr/bin/env python3
"""Verification metadata drift and refresh-verification-metadata.yml guardrail tests."""

from __future__ import annotations

import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from guardrail_test_harness import (  # noqa: E402
    CheckRepoGuardrailsTestBase,
)
import parallel_unittest  # noqa: E402


class CheckRepoGuardrailsVerificationMetadataTest(CheckRepoGuardrailsTestBase):
    def test_fails_when_benchmark_refresh_workflow_passes_warn_on_spread(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/benchmark-baseline-refresh.yml"
        content = workflow.read_text(encoding="utf-8")
        self.assertNotIn("--warn-on-spread", content)
        workflow.write_text(
            content.replace(
                "--require-static-benchmark-metrics",
                "--require-static-benchmark-metrics \\\n            --warn-on-spread",
                1,
            ),
            encoding="utf-8",
        )
        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("--warn-on-spread", result.stderr)

    def test_fails_when_gitattributes_omits_verification_metadata_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = "\n".join(
            line for line in original.splitlines() if "merge=gradle-verification-metadata" not in line
        ) + "\n"
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("merge=gradle-verification-metadata", result.stderr)

    def test_fails_when_merge_verification_metadata_xml_is_not_executable(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        driver = fixture / "tools/ci/merge_verification_metadata_xml.py"
        driver.chmod(driver.stat().st_mode & ~0o111)

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("tools/ci/merge_verification_metadata_xml.py", result.stderr)
        self.assertIn("not executable on disk", result.stderr)

    def test_passes_with_current_refresh_verification_workflow(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        self.assertEqual(content.count("resolveVerificationDependencies"), 2)
        self.assertEqual(content.count(":app:compileDebugAndroidTestKotlin"), 2)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_refresh_workflow_adds_issue_comment_trigger(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "on:\n  workflow_dispatch:\n"
        replacement = "on:\n  issue_comment:\n    types: [created]\n  workflow_dispatch:\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn("must not use issue_comment trigger", result.stderr)

    def test_fails_when_refresh_write_step_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "            :app:compileDebugAndroidTestKotlin \\\n"
            "            :app:compileReleaseKotlin \\\n"
        )
        replacement = "            :app:compileReleaseKotlin \\\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn(
            "write-verification-metadata step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_refresh_strict_reverify_step_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "            :app:compileDebugAndroidTestKotlin \\\n"
            "            :app:compileReleaseKotlin \\\n"
        )
        replacement = "            :app:compileReleaseKotlin \\\n"
        self.assertEqual(content.count(target), 2)
        workflow_path.write_text(replacement.join(content.rsplit(target, 1)), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn(
            "strict re-verification step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_refresh_android_test_task_is_commented_out(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "            :app:compileDebugAndroidTestKotlin \\\n"
        replacement = "            # :app:compileDebugAndroidTestKotlin \\\n"
        self.assertEqual(content.count(target), 2)
        workflow_path.write_text(content.replace(target, replacement), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "write-verification-metadata step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )
        self.assertIn(
            "strict re-verification step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_refresh_steps_omit_core_benchmark_or_live_compile_tasks(self) -> None:
        for task in (":core:compileBenchmarkTestKotlin", ":core:compileLiveTestKotlin"):
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_refresh_compute_job_grants_write_permissions(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "    permissions:\n      contents: read\n"
        replacement = "    permissions:\n      contents: write\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job compute-refresh", result.stderr)
        self.assertIn("permissions must be strictly {contents: read}", result.stderr)

    def test_fails_when_refresh_compute_job_references_refresh_token(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "          GH_TOKEN: ${{ github.token }}\n"
        replacement = "          GH_TOKEN: ${{ secrets.VERIFICATION_REFRESH_TOKEN || github.token }}\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job compute-refresh", result.stderr)
        self.assertIn("must not reference VERIFICATION_REFRESH_TOKEN", result.stderr)

    def test_fails_when_refresh_compute_checkout_persists_credentials(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "          ref: ${{ steps.validate.outputs.head_sha }}\n"
            "          fetch-depth: 0\n"
            "          persist-credentials: false\n"
        )
        replacement = (
            "          ref: ${{ steps.validate.outputs.head_sha }}\n"
            "          fetch-depth: 0\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job compute-refresh", result.stderr)
        self.assertIn("persist-credentials: false", result.stderr)

    def test_fails_when_refresh_commit_job_omits_compute_needs(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "    needs: [compute-refresh]\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job commit-and-comment", result.stderr)
        self.assertIn("needs must include compute-refresh", result.stderr)

    def test_fails_when_refresh_commit_job_invokes_gradlew(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = '          git commit -m "chore(deps): refresh gradle/verification-metadata.xml"\n'
        replacement = (
            "          ./gradlew :core:test --no-daemon\n"
            '          git commit -m "chore(deps): refresh gradle/verification-metadata.xml"\n'
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job commit-and-comment", result.stderr)
        self.assertIn("must not invoke ./gradlew", result.stderr)

    def test_fails_when_refresh_compute_job_uses_writable_gradle_cache(self) -> None:
        for case_name, replacement in (
            ("explicit_false", "          cache-read-only: false\n"),
            ("omitted", ""),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = "          cache-read-only: true\n"
                self.assertIn(target, content)
                workflow_path.write_text(
                    content.replace(target, replacement, 1), encoding="utf-8"
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn("cache-read-only: true", result.stderr)

    def test_fails_when_refresh_compute_job_writes_actions_cache(self) -> None:
        for case_name, action_ref in (
            ("cache_save", "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9"),
            ("cache_read_write", "actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9"),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = "        uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
                replacement = f"        uses: {action_ref} # v6.1.0\n"
                self.assertIn(target, content)
                workflow_path.write_text(
                    content.replace(target, replacement, 1), encoding="utf-8"
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn("must not write GitHub Actions caches", result.stderr)

    def test_fails_when_refresh_write_command_omits_no_configuration_cache(self) -> None:
        for case_name, occurrence in (("jvm_write_cmd", 0), ("android_write_cmd", 1)):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    "            --export-keys \\\n"
                    "            --no-configuration-cache \\\n"
                )
                replacement = "            --export-keys \\\n"
                self.assertEqual(content.count(target), 2)
                if occurrence == 0:
                    updated = content.replace(target, replacement, 1)
                else:
                    updated = replacement.join(content.rsplit(target, 1))
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn(
                    "every --write-verification-metadata command must pass --no-configuration-cache",
                    result.stderr,
                )

    def test_fails_when_refresh_write_command_omits_no_build_cache(self) -> None:
        for case_name, occurrence in (("jvm_write_cmd", 0), ("android_write_cmd", 1)):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    "            --no-configuration-cache \\\n"
                    "            --no-build-cache \\\n"
                )
                replacement = (
                    "            --no-configuration-cache \\\n"
                    "            --build-cache \\\n"
                )
                self.assertEqual(content.count(target), 2)
                if occurrence == 0:
                    updated = content.replace(target, replacement, 1)
                else:
                    updated = replacement.join(content.rsplit(target, 1))
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn(
                    "every --write-verification-metadata command must pass --no-build-cache",
                    result.stderr,
                )

    def test_fails_when_refresh_steps_or_docs_omit_build_logic_compile_test_kotlin(
        self,
    ) -> None:
        target = "            :build-logic:compileTestKotlin \\\n"

        with self.subTest(step="write"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must include :build-logic:compileTestKotlin",
                result.stderr,
            )

        with self.subTest(step="strict"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            first_idx = content.index(target)
            second_idx = content.index(target, first_idx + len(target))
            updated = content[:second_idx] + content[second_idx + len(target) :]
            workflow_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification step must include :build-logic:compileTestKotlin",
                result.stderr,
            )

        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(doc=rel_path, missing=":build-logic:compileTestKotlin"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                self.assertIn(" :build-logic:compileTestKotlin ", cmd)
                updated_cmd = cmd.replace(" :build-logic:compileTestKotlin ", " ", 1)
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include :build-logic:compileTestKotlin",
                    result.stderr,
                )

    def test_fails_when_refresh_steps_omit_build_logic_compile_kotlin_or_uncached_strict_reverify(
        self,
    ) -> None:
        target = "            :build-logic:compileKotlin \\\n"

        with self.subTest(step="write"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must include :build-logic:compileKotlin",
                result.stderr,
            )

        with self.subTest(step="strict"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            first_idx = content.index(target)
            second_idx = content.index(target, first_idx + len(target))
            updated = content[:second_idx] + content[second_idx + len(target) :]
            workflow_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification step must include :build-logic:compileKotlin",
                result.stderr,
            )

        with self.subTest(step="strict_no_build_cache"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            strict_target = (
                "            --dependency-verification=strict \\\n"
                "            --no-build-cache \\\n"
            )
            strict_replacement = (
                "            --dependency-verification=strict \\\n"
                "            --build-cache \\\n"
            )
            self.assertEqual(content.count(strict_target), 1)
            workflow_path.write_text(
                content.replace(strict_target, strict_replacement, 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification command running :build-logic:compileKotlin must pass --no-build-cache",
                result.stderr,
            )

    def test_fails_when_docs_omit_build_logic_compile_kotlin_or_no_build_cache(self) -> None:
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(doc=rel_path, missing=":build-logic:compileKotlin"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                self.assertIn(" :build-logic:compileKotlin ", cmd)
                updated_cmd = cmd.replace(" :build-logic:compileKotlin ", " ", 1)
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include :build-logic:compileKotlin",
                    result.stderr,
                )

            with self.subTest(doc=rel_path, missing="--no-build-cache"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                self.assertIn(" --no-build-cache", cmd)
                updated_cmd = cmd.replace(" --no-build-cache", "", 1)
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must pass --no-build-cache",
                    result.stderr,
                )

    def test_fails_when_refresh_compute_job_omits_head_outputs(self) -> None:
        for case_name, target in (
            (
                "missing_outputs_block",
                "    outputs:\n"
                "      head_sha: ${{ steps.validate.outputs.head_sha }}\n"
                "      head_ref: ${{ steps.validate.outputs.head_ref }}\n",
            ),
            (
                "missing_head_sha",
                "      head_sha: ${{ steps.validate.outputs.head_sha }}\n",
            ),
            (
                "missing_head_ref",
                "      head_ref: ${{ steps.validate.outputs.head_ref }}\n",
            ),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn(
                    "outputs must export head_sha and head_ref from steps.validate.outputs",
                    result.stderr,
                )

    def test_fails_when_refresh_commit_job_omits_head_sha_verification(self) -> None:
        for case_name, target, expected_err in (
            (
                "missing_head_sha_env",
                "          EXPECTED_HEAD_SHA: ${{ needs.compute-refresh.outputs.head_sha }}\n",
                "needs.compute-refresh.outputs.head_sha",
            ),
            (
                "missing_head_ref_env",
                "          EXPECTED_HEAD_REF: ${{ needs.compute-refresh.outputs.head_ref }}\n",
                "needs.compute-refresh.outputs.head_ref",
            ),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job commit-and-comment", result.stderr)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_agents_md_refresh_command_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = ":app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin"
        replacement = ":app:compileDebugUnitTestKotlin :app:compileReleaseKotlin"
        self.assertIn(target, content)
        agents_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: local --write-verification-metadata command must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_auto_publish_refresh_command_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        target = ":app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin"
        replacement = ":app:compileDebugUnitTestKotlin :app:compileReleaseKotlin"
        self.assertIn(target, content)
        doc_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "docs/AUTO-PUBLISH.md: local --write-verification-metadata command must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_docs_refresh_command_omits_core_benchmark_or_live_compile_tasks(self) -> None:
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in (":core:compileBenchmarkTestKotlin", ":core:compileLiveTestKotlin"):
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_verification_metadata_xml_is_malformed(self) -> None:
        fixture = self._create_repo_fixture()
        metadata_path = fixture / "gradle/verification-metadata.xml"
        metadata_path.write_text("<verification-metadata><unclosed></verification-metadata>\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gradle/verification-metadata.xml is not well-formed XML", result.stderr)
        self.assertIn("line 1, column", result.stderr)

    def test_fails_when_verification_metadata_violates_strict_configuration(self) -> None:
        cases = (
            (
                "missing_key_servers",
                '<key-servers enabled="false"/>',
                "",
                '<key-servers enabled="false"/> must be preserved',
            ),
            (
                "enabled_key_servers",
                '<key-servers enabled="false"/>',
                '<key-servers enabled="true"/>',
                '<key-servers enabled="false"/> must be preserved',
            ),
            (
                "disabled_verify_metadata",
                "<verify-metadata>true</verify-metadata>",
                "<verify-metadata>false</verify-metadata>",
                "<verify-metadata> must be true",
            ),
            (
                "disabled_verify_signatures",
                "<verify-signatures>true</verify-signatures>",
                "<verify-signatures>false</verify-signatures>",
                "<verify-signatures> must be true",
            ),
        )
        for case_name, target, replacement, expected_error in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture()
                metadata_path = fixture / "gradle/verification-metadata.xml"
                content = metadata_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                metadata_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "gradle/verification-metadata.xml strict configuration violation:",
                    result.stderr,
                )
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_catalog_version_drifts_from_verification_metadata(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        target = 'webrtc = "1.3.10"'
        self.assertIn(target, content)
        catalog_path.write_text(
            content.replace(target, 'webrtc = "1.3.99"', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn("io.getstream:stream-webrtc-android:1.3.99", result.stderr)
        self.assertIn(
            "gh workflow run refresh-verification-metadata.yml -f pr_number=<PR>",
            result.stderr,
        )
        self.assertNotIn("/refresh-verification", result.stderr)

    def test_fails_when_new_versioned_catalog_library_lacks_verification_coverage(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        target = "\n[plugins]\n"
        addition = (
            '\nunverified-probe = { module = "com.example.unverified:probe", version = "1.2.3" }\n'
            "\n[plugins]\n"
        )
        self.assertIn(target, content)
        catalog_path.write_text(content.replace(target, addition, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn("com.example.unverified:probe:1.2.3", result.stderr)

    def test_fails_when_component_entry_is_removed_without_unpinned_trusted_key(self) -> None:
        fixture = self._create_repo_fixture()
        metadata_path = fixture / "gradle/verification-metadata.xml"
        content = metadata_path.read_text(encoding="utf-8")
        updated, count = re.subn(
            r'\s*<component group="io\.getstream" name="stream-webrtc-android" version="1\.3\.10">.*?</component>',
            "",
            content,
            count=1,
            flags=re.DOTALL,
        )
        self.assertEqual(count, 1)
        metadata_path.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn("io.getstream:stream-webrtc-android:1.3.10", result.stderr)

    def test_passes_when_catalog_bump_is_covered_by_unpinned_trusted_key_and_skips_bom_entries(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        # org.robolectric is covered by an unpinned <trusted-key group="org.robolectric"/>.
        target = 'robolectric = "4.18.1"'
        self.assertIn(target, content)
        updated = content.replace(target, 'robolectric = "4.99.0"', 1)
        # Add a BOM-managed entry without an explicit version; it must be skipped.
        plugins_marker = "\n[plugins]\n"
        self.assertIn(plugins_marker, updated)
        updated = updated.replace(
            plugins_marker,
            '\nbom-managed-probe = { module = "com.example.bom:managed-only" }\n\n[plugins]\n',
            1,
        )
        catalog_path.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("9 BOM-managed skipped", result.stdout)

    def test_fails_when_plugin_version_drifts_from_verification_metadata(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        target = 'spotless = "8.12.0"'
        self.assertIn(target, content)
        catalog_path.write_text(
            content.replace(target, 'spotless = "8.99.0"', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn(
            "com.diffplug.spotless:com.diffplug.spotless.gradle.plugin:8.99.0",
            result.stderr,
        )
        self.assertIn("missing exact <component> entry", result.stderr)

    def test_fails_when_new_plugin_lacks_verification_coverage(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        addition = (
            '\nunverified-table-plugin = { id = "com.example.unverified.table", version = "1.2.3" }\n'
            'unverified-short-plugin = "com.example.unverified.short:4.5.6"\n'
        )
        catalog_path.write_text(content + addition, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn(
            "com.example.unverified.table:com.example.unverified.table.gradle.plugin:1.2.3",
            result.stderr,
        )
        self.assertIn(
            "com.example.unverified.short:com.example.unverified.short.gradle.plugin:4.5.6",
            result.stderr,
        )

    def test_fails_when_ktlint_drifts_or_loses_component_with_ignored_trusted_key(self) -> None:
        with self.subTest(case="version_drift"):
            fixture = self._create_repo_fixture()
            catalog_path = fixture / "gradle/libs.versions.toml"
            content = catalog_path.read_text(encoding="utf-8")
            target = 'ktlint = "1.8.0"'
            self.assertIn(target, content)
            catalog_path.write_text(
                content.replace(target, 'ktlint = "1.99.0"', 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("verification-metadata drift", result.stderr)
            self.assertIn("com.pinterest.ktlint:ktlint-cli:1.99.0", result.stderr)

        with self.subTest(case="removed_component_not_masked_by_ignored_key_case_insensitive"):
            fixture = self._create_repo_fixture()
            metadata_path = fixture / "gradle/verification-metadata.xml"
            content = metadata_path.read_text(encoding="utf-8")
            updated, count = re.subn(
                r'\s*<component group="com\.pinterest\.ktlint" name="ktlint-cli" version="1\.8\.0">.*?</component>',
                "",
                content,
                count=1,
                flags=re.DOTALL,
            )
            self.assertEqual(count, 1)
            self.assertIn('id="995EFBF4A3D20BEB"', updated)
            updated = updated.replace('id="995EFBF4A3D20BEB"', 'id="995efbf4a3d20beb"', 1)
            metadata_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("verification-metadata drift", result.stderr)
            self.assertIn("com.pinterest.ktlint:ktlint-cli:1.8.0", result.stderr)
            self.assertIn("not covered by an active unpinned <trusted-key>", result.stderr)

    @staticmethod
    def _strip_android_test_plugin_component(content: str) -> str:
        return re.sub(
            r'\s*<component\s+group="com\.android\.test"\s+name="com\.android\.test\.gradle\.plugin"[^>]*>.*?</component>',
            "",
            content,
            flags=re.DOTALL,
        )

    def test_allows_android_test_plugin_via_active_trusted_key_and_skips_missing_ktlint(self) -> None:
        with self.subTest(case="passes_with_bumped_android_test_and_without_ktlint"):
            fixture = self._create_repo_fixture()
            metadata_path = fixture / "gradle/verification-metadata.xml"
            metadata_path.write_text(
                self._strip_android_test_plugin_component(
                    metadata_path.read_text(encoding="utf-8")
                ),
                encoding="utf-8",
            )
            catalog_path = fixture / "gradle/libs.versions.toml"
            content = catalog_path.read_text(encoding="utf-8")
            target_plugin = 'android-test = { id = "com.android.test", version.ref = "agp" }'
            self.assertIn(target_plugin, content)
            updated = content.replace(
                target_plugin,
                'android-test = { id = "com.android.test", version = "9.99.0" }',
                1,
            )
            target_ktlint = 'ktlint = "1.8.0"\n'
            self.assertIn(target_ktlint, updated)
            updated = updated.replace(target_ktlint, "", 1)
            catalog_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )
            self.assertIn("11 [plugins], and 0 ktlint entries", result.stdout)

        with self.subTest(case="fails_when_android_test_trusted_key_is_ignored_by_full_fingerprint"):
            fixture = self._create_repo_fixture()
            metadata_path = fixture / "gradle/verification-metadata.xml"
            content = self._strip_android_test_plugin_component(
                metadata_path.read_text(encoding="utf-8")
            )
            ignored_close = "      </ignored-keys>\n"
            self.assertIn(ignored_close, content)
            updated = content.replace(
                ignored_close,
                '         <ignored-key id="0e225917414670f4442c250dfd533c07c264648f" reason="test"/>\n'
                + ignored_close,
                1,
            )
            metadata_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("verification-metadata drift", result.stderr)
            self.assertIn(
                "com.android.test:com.android.test.gradle.plugin:",
                result.stderr,
            )

    def test_fails_when_refresh_steps_omit_settings_test_or_macrobenchmark_tasks(self) -> None:
        with self.subTest(step="write", task=":core:compileSettingsTestKotlin"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = "            :core:compileSettingsTestKotlin \\\n"
            self.assertEqual(content.count(target), 1)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must include :core:compileSettingsTestKotlin",
                result.stderr,
            )

        with self.subTest(step="write-forbids-settingsTest"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = "            :core:compileSettingsTestKotlin \\\n"
            self.assertEqual(content.count(target), 1)
            workflow_path.write_text(
                content.replace(target, "            :core:settingsTest \\\n", 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must use :core:compileSettingsTestKotlin instead of :core:settingsTest",
                result.stderr,
            )

        with self.subTest(step="strict", task=":core:settingsTest"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = "            :core:settingsTest \\\n"
            self.assertEqual(content.count(target), 1)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification step must include :core:settingsTest",
                result.stderr,
            )

        for task in (
            ":viewer-contracts:compileDebugUnitTestKotlin",
            ":viewer-contracts:compileReleaseKotlin",
            ":macrobenchmark:compileBenchmarkKotlin",
        ):
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_refresh_workflow_omits_settings_gradle_module(self) -> None:
        fixture = self._create_repo_fixture()
        settings_path = fixture / "settings.gradle.kts"
        settings_path.write_text(
            settings_path.read_text(encoding="utf-8") + '\ninclude(":untracked-module")\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "write-verification-metadata step must include a task for settings.gradle.kts module :untracked-module",
            result.stderr,
        )
        self.assertIn(
            "strict re-verification step must include a task for settings.gradle.kts module :untracked-module",
            result.stderr,
        )

    def test_fails_when_docs_refresh_command_omits_settings_test_or_macrobenchmark_tasks(self) -> None:
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in (
                ":core:compileSettingsTestKotlin",
                ":viewer-contracts:compileDebugUnitTestKotlin",
                ":viewer-contracts:compileReleaseKotlin",
                ":macrobenchmark:compileBenchmarkKotlin",
            ):
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

            with self.subTest(file=rel_path, case="forbids-settingsTest"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                target = " :core:compileSettingsTestKotlin "
                idx = content.index("--write-verification-metadata")
                line_start = content.rfind("\n", 0, idx) + 1
                line_end = content.find("\n", idx)
                if line_end == -1:
                    line_end = len(content)
                refresh_line = content[line_start:line_end]
                self.assertIn(target, refresh_line)
                updated_line = refresh_line.replace(target, " :core:settingsTest ", 1)
                doc_path.write_text(
                    content[:line_start] + updated_line + content[line_end:],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must use :core:compileSettingsTestKotlin instead of :core:settingsTest",
                    result.stderr,
                )

    def _assert_refresh_steps_reject_omitted_tasks(self, tasks: tuple[str, ...]) -> None:
        for task in tasks:
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_refresh_steps_omit_lightweight_android_tasks(self) -> None:
        self._assert_refresh_steps_reject_omitted_tasks(
            (
                "resolveVerificationDependencies",
                ":app:checkDebugAarMetadata",
                ":app:checkReleaseAarMetadata",
                ":app:compileDebugUnitTestKotlin",
                ":app:compileReleaseKotlin",
            )
        )

    def test_fails_when_refresh_steps_omit_lightweight_wear_tasks(self) -> None:
        self._assert_refresh_steps_reject_omitted_tasks(
            (
                ":wear:checkDebugAarMetadata",
                ":wear:checkReleaseAarMetadata",
                ":wear:compileDebugUnitTestKotlin",
                ":wear:compileReleaseKotlin",
            )
        )

    def _assert_doc_refresh_command_rejects_omitted_tasks(
        self,
        rel_path: str,
        tasks: tuple[str, ...],
    ) -> None:
        for task in tasks:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                target = f" {task} "
                idx = content.index("--write-verification-metadata")
                line_start = content.rfind("\n", 0, idx) + 1
                line_end = content.find("\n", idx)
                if line_end == -1:
                    line_end = len(content)
                refresh_line = content[line_start:line_end]
                self.assertIn(target, refresh_line)
                updated_line = refresh_line.replace(target, " ", 1)
                doc_path.write_text(
                    content[:line_start] + updated_line + content[line_end:],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_refresh_command_omits_lightweight_android_or_wear_tasks(self) -> None:
        self._assert_doc_refresh_command_rejects_omitted_tasks(
            "AGENTS.md",
            (
                "resolveVerificationDependencies",
                ":app:checkDebugAarMetadata",
                ":app:checkReleaseAarMetadata",
                ":app:compileDebugUnitTestKotlin",
                ":app:compileReleaseKotlin",
                ":wear:checkDebugAarMetadata",
                ":wear:checkReleaseAarMetadata",
                ":wear:compileDebugUnitTestKotlin",
                ":wear:compileReleaseKotlin",
            ),
        )

    def test_fails_when_auto_publish_refresh_command_omits_lightweight_android_or_wear_tasks(self) -> None:
        self._assert_doc_refresh_command_rejects_omitted_tasks(
            "docs/AUTO-PUBLISH.md",
            (
                "resolveVerificationDependencies",
                ":app:checkDebugAarMetadata",
                ":app:checkReleaseAarMetadata",
                ":app:compileDebugUnitTestKotlin",
                ":app:compileReleaseKotlin",
                ":wear:checkDebugAarMetadata",
                ":wear:checkReleaseAarMetadata",
                ":wear:compileDebugUnitTestKotlin",
                ":wear:compileReleaseKotlin",
            ),
        )

    def test_fails_when_refresh_steps_omit_world_tasks(self) -> None:
        tasks = (
            ":world:compileDebugUnitTestKotlin",
            ":world:compileDebugTestFixturesKotlin",
            ":world:compileReleaseKotlin",
        )
        for task in tasks:
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_docs_refresh_command_omits_world_tasks(self) -> None:
        tasks = (
            ":world:compileDebugUnitTestKotlin",
            ":world:compileDebugTestFixturesKotlin",
            ":world:compileReleaseKotlin",
        )
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in tasks:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_refresh_steps_omit_viewer_ui_state_test_fixtures_task(self) -> None:
        task = ":viewer-ui-state:compileDebugTestFixturesKotlin"
        with self.subTest(step="write", task=task):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = f"            {task} \\\n"
            self.assertEqual(content.count(target), 2)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f"write-verification-metadata step must include {task}",
                result.stderr,
            )

        with self.subTest(step="strict", task=task):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = f"            {task} \\\n"
            self.assertEqual(content.count(target), 2)
            first_idx = content.index(target)
            second_idx = content.index(target, first_idx + len(target))
            updated = content[:second_idx] + content[second_idx + len(target) :]
            workflow_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f"strict re-verification step must include {task}",
                result.stderr,
            )

    def test_fails_when_docs_refresh_command_omits_viewer_ui_state_test_fixtures_task(self) -> None:
        task = ":viewer-ui-state:compileDebugTestFixturesKotlin"
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                target = f" {task} "
                idx = content.index("--write-verification-metadata")
                line_start = content.rfind("\n", 0, idx) + 1
                line_end = content.find("\n", idx)
                if line_end == -1:
                    line_end = len(content)
                refresh_line = content[line_start:line_end]
                self.assertIn(target, refresh_line)
                updated_line = refresh_line.replace(target, " ", 1)
                doc_path.write_text(
                    content[:line_start] + updated_line + content[line_end:],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include {task}",
                    result.stderr,
                )

    def test_fails_when_pss_soak_or_thermal_baseline_drifts_from_refresh_workflow(self) -> None:
        cases = (
            ("tools/ci/pss_soak_baseline.json", '"hardThresholdPct": 50.0', '"hardThresholdPct": 99.0'),
            ("tools/ci/thermal_stability_baseline.json", '"hardThresholdPct": 30.0', '"hardThresholdPct": 99.0'),
        )
        for rel_path, old_str, new_str in cases:
            with self.subTest(baseline=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                target = fixture / rel_path
                content = target.read_text(encoding="utf-8")
                self.assertIn(old_str, content)
                target.write_text(content.replace(old_str, new_str, 1), encoding="utf-8")
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("drifted from", result.stderr)

    def test_fails_when_refresh_steps_or_docs_omit_jvm_compile_test_tasks(self) -> None:
        jvm_tasks = (
            ":wear-contract:compileTestKotlin",
            ":core:compileTestKotlin",
            ":mockgrid:compileTestKotlin",
        )
        for task in jvm_tasks:
            target = f"            {task} \\\n"

            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

            for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
                with self.subTest(doc=rel_path, missing=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    idx = content.index("--write-verification-metadata")
                    start = content.rfind("`", 0, idx)
                    end = content.find("`", idx)
                    cmd = content[start : end + 1]
                    self.assertIn(f" {task} ", cmd)
                    updated_cmd = cmd.replace(f" {task} ", " ", 1)
                    doc_path.write_text(
                        content[:start] + updated_cmd + content[end + 1 :],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_verification_metadata_tasks_drift_between_workflow_and_docs(self) -> None:
        with self.subTest(case="workflow-adds-extra-task-without-updating-docs"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            anchor = "            :mockgrid:compileTestKotlin \\\n"
            extra_line = "            :core:compileExtraVerificationTaskKotlin \\\n"
            self.assertEqual(content.count(anchor), 2)
            workflow_path.write_text(
                content.replace(anchor, anchor + extra_line, 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command is missing task(s) from refresh-verification-metadata.yml: :core:compileExtraVerificationTaskKotlin",
                    result.stderr,
                )

        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(case="doc-adds-extra-task-not-in-workflow", doc=rel_path):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                anchor = " :mockgrid:compileTestKotlin "
                self.assertIn(anchor, cmd)
                updated_cmd = cmd.replace(
                    anchor,
                    " :mockgrid:compileTestKotlin :core:compileExtraDocOnlyTaskKotlin ",
                    1,
                )
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command has extra task(s) not in refresh-verification-metadata.yml: :core:compileExtraDocOnlyTaskKotlin",
                    result.stderr,
                )

    def test_split_privilege_baseline_refresh_workflow_guardrails_reject_regressions(self) -> None:
        with self.subTest(case="stage1-write-permission-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            target = (
                "  refresh-pss-soak-baseline:\n"
                "    name: Generate Candidate PSS Soak Baseline\n"
                "    runs-on: ubuntu-latest\n"
                "    timeout-minutes: 110\n"
                "    permissions:\n"
                "      contents: read\n"
            )
            replacement = (
                "  refresh-pss-soak-baseline:\n"
                "    name: Generate Candidate PSS Soak Baseline\n"
                "    runs-on: ubuntu-latest\n"
                "    timeout-minutes: 110\n"
                "    permissions:\n"
                "      contents: write\n"
            )
            self.assertIn(target, content)
            wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "pss-soak-baseline-refresh.yml (job refresh-pss-soak-baseline): Stage 1 permissions must be strictly {contents: read}",
                res.stderr,
            )

        with self.subTest(case="stage2-gradlew-invocation-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/macrobenchmark-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            target = "          python3 tools/ci/promote_device_baselines.py \\"
            replacement = "          ./gradlew help\n          python3 tools/ci/promote_device_baselines.py \\"
            self.assertIn(target, content)
            wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "macrobenchmark-baseline-refresh.yml (job promote-macrobenchmark-baseline",
                res.stderr,
            )
            self.assertIn("must not invoke ./gradlew", res.stderr)

        with self.subTest(case="stage2-missing-provenance-revalidation-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/thermal-stability-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            marker = "  promote-thermal-stability-baseline:"
            head, tail = content.split(marker, 1)
            self.assertIn("--require-run-provenance", tail)
            wf_path.write_text(
                head + marker + tail.replace("--require-run-provenance", "--no-provenance"),
                encoding="utf-8",
            )
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "thermal-stability-baseline-refresh.yml (job promote-thermal-stability-baseline): must re-validate downloaded candidate artifact with --require-run-provenance",
                res.stderr,
            )

        with self.subTest(case="stage2-missing-wildcard-revalidation-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/baseline-profile-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            marker = "  promote-baseline-profile:"
            head, tail = content.split(marker, 1)
            self.assertIn("->**(**)**", tail)
            wf_path.write_text(
                head + marker + tail.replace("->**(**)**", "WILDCARD_DISABLED"),
                encoding="utf-8",
            )
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "baseline-profile-refresh.yml (job promote-baseline-profile): must re-validate downloaded candidate artifact with ->**(**)**",
                res.stderr,
            )

        with self.subTest(case="stage2-auto-merge-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            target = '            echo "Opened promotion PR: ${PR_URL}" >> "${GITHUB_STEP_SUMMARY}"'
            replacement = (
                '            echo "Opened promotion PR: ${PR_URL}" >> "${GITHUB_STEP_SUMMARY}"\n'
                '            gh pr merge --auto "${PR_URL}"'
            )
            self.assertIn(target, content)
            wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("must never auto-merge pull requests", res.stderr)


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsVerificationMetadataTest)


if __name__ == "__main__":
    unittest.main()
