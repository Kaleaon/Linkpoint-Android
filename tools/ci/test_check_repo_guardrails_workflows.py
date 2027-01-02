#!/usr/bin/env python3
"""CI workflow, caching, security, publish, and device-lab guardrail tests for tools/ci/check_repo_guardrails.sh."""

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


class CheckRepoGuardrailsWorkflowsTest(CheckRepoGuardrailsTestBase):
    def test_fails_when_repo_guardrails_step_is_gated_by_if(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "      - name: Verify repository guardrails\n"
            "        if: steps.changes.outputs.pr_closed != 'true'\n"
            "        env:\n"
            "          PR_BASE_SHA: ${{ github.event.pull_request.base.sha }}\n"
            "          MERGE_GROUP_BASE_SHA: ${{ github.event.merge_group.base_sha }}\n"
            "        run: |"
        )
        replacement = (
            "      - name: Verify repository guardrails\n"
            "        if: github.event_name != 'pull_request'\n"
            "        env:\n"
            "          PR_BASE_SHA: ${{ github.event.pull_request.base.sha }}\n"
            "          MERGE_GROUP_BASE_SHA: ${{ github.event.merge_group.base_sha }}\n"
            "        run: |"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job detect-changes", result.stderr)
        self.assertIn("steps.changes.outputs.pr_closed != 'true'", result.stderr)

    def test_fails_when_detect_changes_omits_guardrail_step(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        guardrail_step = (
            "      - name: Verify repository guardrails\n"
            "        if: steps.changes.outputs.pr_closed != 'true'\n"
            "        env:\n"
            "          PR_BASE_SHA: ${{ github.event.pull_request.base.sha }}\n"
            "          MERGE_GROUP_BASE_SHA: ${{ github.event.merge_group.base_sha }}\n"
            "        run: |\n"
            "          test -x tools/ci/check_repo_guardrails.sh\n"
            "          ./tools/ci/check_repo_guardrails.sh\n"
        )
        self.assertIn(guardrail_step, content)
        workflow_path.write_text(content.replace(guardrail_step, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job detect-changes", result.stderr)
        self.assertIn("must include a step running tools/ci/check_repo_guardrails.sh", result.stderr)

    def _assert_downstream_jobs_require_detect_changes_need(
        self,
        downstream_jobs: tuple[tuple[str, str, str], ...],
    ) -> None:
        for job_id, name_line, needs_line in downstream_jobs:
            with self.subTest(job_id=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"{name_line}{needs_line}"
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, name_line, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"job {job_id}", result.stderr)
                self.assertIn("must declare needs: [detect-changes]", result.stderr)

    def test_fails_when_fast_wave_downstream_job_omits_detect_changes_need(self) -> None:
        self._assert_downstream_jobs_require_detect_changes_need(
            (
                ("ci-helper-tests", "    name: CI & OpenSim Helper Unit Tests (Shard ${{ matrix.shard_index }}/4)\n", "    needs: [detect-changes]\n"),
                ("core-and-mockgrid", "    name: Core & MockGrid JVM Tests\n", "    needs: [detect-changes]\n"),
                ("android-spotless", "    name: Android Spotless\n", "    needs: [detect-changes]\n"),
                ("lib-compile-debug", "    name: Android Library Debug Compile Warm-Up\n", "    needs: [detect-changes]\n"),
                ("app-compile-debug", "    name: Android App Debug Compile Warm-Up\n", "    needs: [detect-changes, lib-compile-debug]\n"),
                ("app-compile-release", "    name: Android App Release Compile Warm-Up\n", "    needs: [detect-changes]\n"),
                ("app-checks", "    name: Android App Checks & Native Host Tests\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
                ("lib-unit-tests", "    name: Android Library Unit Tests (Shard ${{ matrix.shard_index }}/3)\n", "    needs: [detect-changes, lib-compile-debug]\n"),
                ("app-benchmark-dex-check", "    name: Android App Benchmark DEX Check\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
                ("app-unit-tests", "    name: Android App Unit Tests (Shard ${{ matrix.shard_index }}/4)\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
                ("app-roborazzi", "    name: Android App Roborazzi Snapshots\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
            )
        )

    def test_fails_when_lint_and_late_wave_downstream_job_omits_detect_changes_need(self) -> None:
        self._assert_downstream_jobs_require_detect_changes_need(
            (
                ("app-lint-debug", "    name: Android App Debug Lint\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
                ("lib-lint-debug", "    name: Android Library Debug Lint\n", "    needs: [detect-changes, lib-compile-debug]\n"),
                ("app-lint-release", "    name: Android App Release Lint\n", "    needs: [detect-changes, app-compile-release]\n"),
                ("lib-lint-release", "    name: Android Library Release Lint\n", "    needs: [detect-changes, app-compile-release]\n"),
                ("app-build", "    name: Android App Debug & Release APKs\n", "    needs: [detect-changes]\n"),
                ("app-instrumentation", "    name: Android App Instrumentation & JNI Tests\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
                ("app-macrobenchmark", "    name: Android App Macrobenchmarks\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
                ("wear-test-and-lint", "    name: Wear OS Unit Tests & Lint\n", "    needs: [detect-changes]\n"),
                ("import-build-compile", "    name: Slim Import-Build Compile Check\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
                ("benchmarks", "    name: JVM Benchmarks\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
                (
                    "verify-gate",
                    "    name: Verify Gate\n",
                    "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n",
                ),
            )
        )

    def test_fails_when_standalone_repo_guardrails_job_or_needs_reference_is_added(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "  app-checks:\n"
            "    name: Android App Checks & Native Host Tests\n"
            "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(
            content.replace(
                target,
                "  app-checks:\n"
                "    name: Android App Checks & Native Host Tests\n"
                "    needs: [detect-changes, repo-guardrails, lib-compile-debug, app-compile-debug]\n",
                1,
            ),
            encoding="utf-8",
        )
        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job app-checks): must not depend on removed repo-guardrails job", result.stderr)

        fixture_standalone = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_standalone = fixture_standalone / ".github/workflows/reusable-verify.yml"
        content_standalone = workflow_standalone.read_text(encoding="utf-8")
        ci_helper_anchor = "  ci-helper-tests:\n"
        self.assertIn(ci_helper_anchor, content_standalone)
        workflow_standalone.write_text(
            content_standalone.replace(
                ci_helper_anchor,
                "  repo-guardrails:\n"
                "    name: Repo Guardrails\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - run: ./tools/ci/check_repo_guardrails.sh\n\n"
                + ci_helper_anchor,
                1,
            ),
            encoding="utf-8",
        )
        result_standalone = self._run_guardrails(fixture_standalone)
        self.assertNotEqual(result_standalone.returncode, 0)
        self.assertIn("must not define a separate repo-guardrails job", result_standalone.stderr)

        fixture2 = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path2 = fixture2 / ".github/workflows/reusable-verify.yml"
        content2 = workflow_path2.read_text(encoding="utf-8")
        gate_target = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
        )
        self.assertIn(gate_target, content2)
        workflow_path2.write_text(
            content2.replace(
                gate_target,
                "  verify-gate:\n"
                "    name: Verify Gate\n"
                "    needs: [detect-changes, repo-guardrails, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n",
                1,
            ),
            encoding="utf-8",
        )
        result2 = self._run_guardrails(fixture2)
        self.assertNotEqual(result2.returncode, 0)
        self.assertIn("job verify-gate): must not depend on removed repo-guardrails job", result2.stderr)

    def test_passes_when_verify_gate_uses_not_cancelled(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        self.assertIn("    if: ${{ !cancelled() }}\n", content)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_verify_gate_uses_always(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
            "    if: ${{ !cancelled() }}\n"
        )
        replacement = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
            "    if: always()\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job verify-gate", result.stderr)
        self.assertIn("!cancelled()", result.stderr)

    def test_fails_when_verify_gate_omits_if_condition(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
            "    if: ${{ !cancelled() }}\n"
        )
        replacement = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-compile-release, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job verify-gate", result.stderr)
        self.assertIn("!cancelled()", result.stderr)

    def test_fails_when_pr_audit_workflow_drops_default_branch_checkout_pin(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/pr-audit.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "          ref: ${{ github.event.repository.default_branch }}\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pr-audit.yml", result.stderr)
        self.assertIn("must pin ref to ${{ github.event.repository.default_branch }}", result.stderr)

    def test_fails_when_pr_audit_workflow_drops_persist_credentials_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/pr-audit.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "          persist-credentials: false\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pr-audit.yml", result.stderr)
        self.assertIn("must set persist-credentials: false", result.stderr)

    def test_fails_when_pr_audit_workflow_unguards_workflow_dispatch(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/pr-audit.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "      (github.event_name == 'workflow_dispatch' &&\n"
            "       github.ref == format('refs/heads/{0}', github.event.repository.default_branch)) ||\n"
        )
        replacement = "      github.event_name == 'workflow_dispatch' ||\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pr-audit.yml", result.stderr)
        self.assertIn("must guard workflow_dispatch to the default branch", result.stderr)

    def test_fails_when_publish_build_exports_any_job_output(self) -> None:
        for output_key, output_expr in (
            ("artifact_name", "${{ steps.apk.outputs.artifact_name }}"),
            ("apk_sha256", "${{ steps.apk.outputs.sha256 }}"),
            ("version_name", "${{ steps.version.outputs.name }}"),
        ):
            with self.subTest(output_key=output_key):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    "    timeout-minutes: 60\n"
                    "    permissions:\n"
                    "      contents: read\n"
                    "    steps:\n"
                )
                replacement = (
                    "    timeout-minutes: 60\n"
                    "    permissions:\n"
                    "      contents: read\n"
                    "    outputs:\n"
                    f"      {output_key}: {output_expr}\n"
                    "    steps:\n"
                )
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job build)", result.stderr)
                self.assertIn("must not export job outputs", result.stderr)
                self.assertIn(output_key, result.stderr)

    def test_fails_when_publish_release_download_uses_build_outputs(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          name: ${{ needs.build.outputs.artifact_name }}\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("must not reference needs.build.outputs.", result.stderr)

    def test_fails_when_publish_release_step_references_build_outputs_in_env_run_or_if(self) -> None:
        cases = (
            (
                "env",
                "          VERSION_CODE: ${{ steps.metadata.outputs.version_code }}\n",
                "          VERSION_CODE: ${{ needs.build.outputs.version_code }}\n",
                "env.VERSION_CODE",
            ),
            (
                "run",
                '            echo "Automatic build of \\`main\\` at ${COMMIT_SHA}."\n',
                '            echo "Version: ${{ needs.build.outputs.version_name }}"\n',
                "run must not reference needs.build.outputs.",
            ),
            (
                "if",
                "      - name: Prepare GitHub Release notes\n"
                "        if: steps.release-guard.outputs.should_publish == 'true'\n",
                "      - name: Prepare GitHub Release notes\n"
                "        if: needs.build.outputs.has_native_symbols == 'true'\n",
                "if must not reference needs.build.outputs.",
            ),
        )
        for field_name, target, replacement, expected_msg in cases:
            with self.subTest(field=field_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job release", result.stderr)
                self.assertIn("must not reference needs.build.outputs.", result.stderr)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_publish_upload_and_download_artifact_names_mismatch(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          name: linkpoint-mismatched-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("must match jobs.build release upload name", result.stderr)

    def test_fails_when_publish_release_download_omits_artifact_name(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("actions/download-artifact must specify a non-empty name", result.stderr)

    def test_fails_when_publish_release_upload_embeds_run_attempt(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: dist/*\n"
        )
        replacement = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}-${{ github.run_attempt }}\n"
            "          path: dist/*\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job build", result.stderr)
        self.assertIn("release actions/upload-artifact name must not include github.run_attempt", result.stderr)

    def test_fails_when_publish_release_download_embeds_run_attempt(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}-${{ github.run_attempt }}\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("actions/download-artifact name must not include github.run_attempt", result.stderr)

    def test_fails_when_publish_release_upload_omits_overwrite_true(self) -> None:
        cases = (
            (
                "omitted",
                "          retention-days: 7\n"
                "          overwrite: true\n",
                "          retention-days: 7\n",
            ),
            (
                "false",
                "          retention-days: 7\n"
                "          overwrite: true\n",
                "          retention-days: 7\n"
                "          overwrite: false\n",
            ),
        )
        for case_name, target, replacement in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job build", result.stderr)
                self.assertIn("release actions/upload-artifact must set overwrite: true", result.stderr)

    def test_fails_when_publish_release_create_omits_draft_flag(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            '            gh release create "$RELEASE_TAG" \\\n'
            '              --draft \\\n'
        )
        replacement = '            gh release create "$RELEASE_TAG" \\\n'
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release)", result.stderr)
        self.assertIn("every gh release create invocation must pass --draft", result.stderr)

    def test_fails_when_publish_release_omits_draft_promotion(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = '            gh release edit "$RELEASE_TAG" --draft=false --latest="${IS_LATEST}"\n'
        replacement = '            gh release edit "$RELEASE_TAG" --latest="${IS_LATEST}"\n'
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release)", result.stderr)
        self.assertIn("must promote draft release via gh release edit --draft=false", result.stderr)

    def test_fails_when_publish_release_upload_omits_clobber(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = '            if gh release upload "$RELEASE_TAG" "${ASSETS[@]}" --clobber; then\n'
        replacement = '            if gh release upload "$RELEASE_TAG" "${ASSETS[@]}"; then\n'
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release)", result.stderr)
        self.assertIn("must upload release assets via gh release upload with --clobber", result.stderr)

    def test_fails_when_publish_release_declares_environment_or_secrets(self) -> None:
        cases = (
            (
                "production_release_env",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n"
                "    environment: production-release\n",
                "must not declare environment",
            ),
            (
                "staging_env_mapping",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n"
                "    environment:\n"
                "      name: staging\n",
                "must not declare environment",
            ),
            (
                "secret_in_env",
                "        id: release-guard\n"
                "        env:\n"
                "          GH_TOKEN: ${{ github.token }}\n",
                "        id: release-guard\n"
                "        env:\n"
                "          GH_TOKEN: ${{ secrets.RELEASE_PAT }}\n",
                "must not reference secrets.*",
            ),
            (
                "secret_in_run",
                "          set -euo pipefail\n"
                "          MAX_PLAY_VERSION_CODE=2100000000\n"
                "          VERSION_CODE=$((1000 + RUN_NUMBER))\n",
                "          set -euo pipefail\n"
                "          echo \"${{ secrets.RELEASE_KEY_ALIAS }}\"\n"
                "          MAX_PLAY_VERSION_CODE=2100000000\n"
                "          VERSION_CODE=$((1000 + RUN_NUMBER))\n",
                "must not reference secrets.*",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job release", result.stderr)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_publish_build_allows_cancel_in_progress(self) -> None:
        cases = (
            (
                "true",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: true\n",
            ),
            (
                "omitted",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n",
            ),
        )
        for case_name, target, replacement in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "publish.yml (job build): must set concurrency.cancel-in-progress: false",
                    result.stderr,
                )

    def test_fails_when_publish_verify_and_build_share_concurrency_group(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "      group: publish-verify-${{ github.ref }}\n"
        replacement = "      group: publish-build-${{ github.ref }}\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "publish.yml: jobs verify and build must use distinct concurrency.group values",
            result.stderr,
        )

    def test_fails_when_publish_verify_or_build_omits_concurrency_group(self) -> None:
        cases = (
            (
                "verify_omits_group",
                "    concurrency:\n"
                "      group: publish-verify-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      cancel-in-progress: false\n",
                "publish.yml (job verify): must set a non-empty concurrency.group",
            ),
            (
                "verify_empty_group",
                "      group: publish-verify-${{ github.ref }}\n",
                '      group: "   "\n',
                "publish.yml (job verify): must set a non-empty concurrency.group",
            ),
            (
                "build_omits_group",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      cancel-in-progress: false\n",
                "publish.yml (job build): must set a non-empty concurrency.group",
            ),
            (
                "build_empty_group",
                "      group: publish-build-${{ github.ref }}\n",
                '      group: ""\n',
                "publish.yml (job build): must set a non-empty concurrency.group",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_publish_build_wear_violates_gating_or_artifact_alignment(self) -> None:
        cases = (
            (
                "wrong_environment",
                "  build-wear:\n"
                "    name: Build Wear OS Release APK\n"
                "    needs: [verify]\n"
                "    if: github.ref == 'refs/heads/main'\n"
                "    concurrency:\n"
                "      group: publish-build-wear-${{ github.ref }}\n"
                "      cancel-in-progress: false\n"
                "    environment: production-release\n",
                "  build-wear:\n"
                "    name: Build Wear OS Release APK\n"
                "    needs: [verify]\n"
                "    if: github.ref == 'refs/heads/main'\n"
                "    concurrency:\n"
                "      group: publish-build-wear-${{ github.ref }}\n"
                "      cancel-in-progress: false\n"
                "    environment: staging\n",
                "publish.yml (job build-wear): must target environment: production-release",
            ),
            (
                "shared_concurrency_group",
                "      group: publish-build-wear-${{ github.ref }}\n",
                "      group: publish-build-${{ github.ref }}\n",
                "publish.yml: jobs build and build-wear must use distinct concurrency.group values",
            ),
            (
                "missing_release_need",
                "    needs: [verify, build, build-wear]\n",
                "    needs: [verify, build]\n",
                "publish.yml (job release): must declare needs including build-wear",
            ),
            (
                "mismatched_wear_download_name",
                "        with:\n"
                "          name: release-wear-apk-${{ github.run_number }}\n"
                "          path: release-assets\n",
                "        with:\n"
                "          name: release-wear-wrong-${{ github.run_number }}\n"
                "          path: release-assets\n",
                "must match jobs.build release upload name or jobs.build-wear release upload name",
            ),
            (
                "missing_setup_android_sdk",
                "      - name: Set up Android SDK 37\n"
                "        id: android-sdk\n"
                "        uses: ./.github/actions/setup-android-sdk\n"
                "        with:\n"
                "          include-ndk: false\n"
                "\n"
                "      - name: Compute version for this publish\n",
                "      - name: Compute version for this publish\n",
                "publish.yml (job build-wear): must use ./.github/actions/setup-android-sdk",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_ci_concurrency_or_cache_pruning_or_late_wave_gating_or_publish_sha_regresses(self) -> None:
        fixture_ci = self._create_repo_fixture(writable_dirs=(".github",))
        ci_path = fixture_ci / ".github/workflows/ci.yml"
        ci_content = ci_path.read_text(encoding="utf-8")
        target_ci = "cancel-in-progress: ${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}"
        self.assertIn(target_ci, ci_content)
        ci_path.write_text(ci_content.replace(target_ci, "cancel-in-progress: true", 1), encoding="utf-8")
        res_ci = self._run_guardrails(fixture_ci)
        self.assertNotEqual(res_ci.returncode, 0)
        self.assertIn("ci.yml: concurrency.cancel-in-progress", res_ci.stderr)

        fixture_ci_cancel_main = self._create_repo_fixture(writable_dirs=(".github",))
        ci_cancel_main_path = fixture_ci_cancel_main / ".github/workflows/ci.yml"
        ci_cancel_main_path.write_text(
            ci_content.replace(target_ci, "cancel-in-progress: ${{ github.event_name != 'workflow_dispatch' }}", 1),
            encoding="utf-8",
        )
        res_ci_cancel_main = self._run_guardrails(fixture_ci_cancel_main)
        self.assertNotEqual(res_ci_cancel_main.returncode, 0)
        self.assertIn("ci.yml: concurrency.cancel-in-progress", res_ci_cancel_main.stderr)

        fixture_ci_top_conc = self._create_repo_fixture(writable_dirs=(".github",))
        ci_top_conc_path = fixture_ci_top_conc / ".github/workflows/ci.yml"
        ci_top_conc_path.write_text(
            ci_content.replace(
                "jobs:\n",
                "concurrency:\n  group: ci-shared\n  cancel-in-progress: false\n\njobs:\n",
                1,
            ),
            encoding="utf-8",
        )
        res_ci_top_conc = self._run_guardrails(fixture_ci_top_conc)
        self.assertNotEqual(res_ci_top_conc.returncode, 0)
        self.assertIn("ci.yml: must not set top-level concurrency", res_ci_top_conc.stderr)

        for case_name, target_pub, replacement_pub, expected_pub_msg in (
            (
                "publish_top_level_missing",
                "concurrency:\n"
                "  group: publish-android-release-${{ github.ref }}\n"
                "  cancel-in-progress: false\n",
                "",
                "publish.yml: top-level concurrency.group must be",
            ),
            (
                "publish_top_level_cancels",
                "concurrency:\n"
                "  group: publish-android-release-${{ github.ref }}\n"
                "  cancel-in-progress: false\n",
                "concurrency:\n"
                "  group: publish-android-release-${{ github.ref }}\n"
                "  cancel-in-progress: true\n",
                "publish.yml: top-level concurrency.cancel-in-progress must be false",
            ),
            (
                "publish_verify_full_cancels",
                "    concurrency:\n"
                "      group: publish-verify-full-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-verify-full-${{ github.ref }}\n"
                "      cancel-in-progress: true\n",
                "publish.yml (job verify-full): must set concurrency.cancel-in-progress: false",
            ),
            (
                "publish_verify_cancels",
                "    concurrency:\n"
                "      group: publish-verify-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-verify-${{ github.ref }}\n"
                "      cancel-in-progress: true\n",
                "publish.yml (job verify): must set concurrency.cancel-in-progress: false",
            ),
        ):
            with self.subTest(case=case_name):
                fixture_pub = self._create_repo_fixture(writable_dirs=(".github",))
                pub_path = fixture_pub / ".github/workflows/publish.yml"
                pub_content = pub_path.read_text(encoding="utf-8")
                self.assertIn(target_pub, pub_content)
                pub_path.write_text(pub_content.replace(target_pub, replacement_pub, 1), encoding="utf-8")
                res_pub = self._run_guardrails(fixture_pub)
                self.assertNotEqual(res_pub.returncode, 0)
                self.assertIn(expected_pub_msg, res_pub.stderr)

        fixture_prune = self._create_repo_fixture(writable_dirs=(".github",))
        prune_path = fixture_prune / ".github/workflows/prune-actions-caches.yml"
        prune_content = prune_path.read_text(encoding="utf-8")
        self.assertIn("cancel-in-progress: false", prune_content)
        prune_path.write_text(
            prune_content.replace("cancel-in-progress: false", "cancel-in-progress: true", 1),
            encoding="utf-8",
        )
        res_prune = self._run_guardrails(fixture_prune)
        self.assertNotEqual(res_prune.returncode, 0)
        self.assertIn("prune-actions-caches.yml: must set a non-empty concurrency.group with cancel-in-progress: false", res_prune.stderr)

        fixture_guardrails_run_id = self._create_repo_fixture(writable_dirs=(".github",))
        ci_guardrails_path = fixture_guardrails_run_id / ".github/workflows/ci.yml"
        ci_guardrails_content = ci_guardrails_path.read_text(encoding="utf-8")
        target_guardrails_group = "group: ci-main-static-guardrails-${{ github.ref }}"
        self.assertIn(target_guardrails_group, ci_guardrails_content)
        ci_guardrails_path.write_text(
            ci_guardrails_content.replace(
                target_guardrails_group,
                "group: ci-main-static-guardrails-${{ github.run_id }}",
                1,
            ),
            encoding="utf-8",
        )
        res_guardrails_run_id = self._run_guardrails(fixture_guardrails_run_id)
        self.assertNotEqual(res_guardrails_run_id.returncode, 0)
        self.assertIn(
            "ci.yml (job main-static-guardrails): concurrency.group must be ref-scoped (github.ref, not github.run_id)",
            res_guardrails_run_id.stderr,
        )

        for case_name, target_cancel, replacement_cancel, expected_cancel_msg in (
            (
                "cancel_closed_pr_missing",
                "  cancel-closed-pr:\n",
                "  cancel-closed-pr-renamed:\n",
                "ci.yml: must define job cancel-closed-pr so closed or merged pull_request events cancel active verify runs",
            ),
            (
                "cancel_closed_pr_wrong_group",
                "group: ${{ format('ci-{0}-{1}-{2}', github.workflow, github.event_name, github.event.pull_request.number || github.ref) }}",
                "group: ci-cancel-closed-${{ github.run_id }}",
                "ci.yml (job cancel-closed-pr): concurrency.group must share verify's PR concurrency group expression",
            ),
            (
                "cancel_closed_pr_literal_true",
                "cancel-in-progress: ${{ github.event_name == 'pull_request' }}",
                "cancel-in-progress: true",
                "ci.yml (job cancel-closed-pr): concurrency.cancel-in-progress must be",
            ),
            (
                "cancel_closed_pr_widened_if",
                "github.event.action == 'closed' ||",
                "github.event.action != 'closed' ||",
                "ci.yml (job cancel-closed-pr): must run only on closed or merged pull_request events",
            ),
            (
                "cancel_closed_pr_adds_checkout",
                "      - name: Cancel superseded closed PR verification\n",
                "      - name: Check out\n"
                "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\n"
                "        with:\n"
                "          persist-credentials: false\n"
                "      - name: Cancel superseded closed PR verification\n",
                "ci.yml (job cancel-closed-pr): must have a lightweight no-op step without repository checkout",
            ),
        ):
            with self.subTest(case=case_name):
                fixture_cancel = self._create_repo_fixture(writable_dirs=(".github",))
                ci_cancel_path = fixture_cancel / ".github/workflows/ci.yml"
                ci_cancel_content = ci_cancel_path.read_text(encoding="utf-8")
                self.assertIn(target_cancel, ci_cancel_content)
                ci_cancel_path.write_text(
                    ci_cancel_content.replace(target_cancel, replacement_cancel, 1),
                    encoding="utf-8",
                )
                res_cancel = self._run_guardrails(fixture_cancel)
                self.assertNotEqual(res_cancel.returncode, 0)
                self.assertIn(expected_cancel_msg, res_cancel.stderr)

        fixture_prune_unfiltered = self._create_repo_fixture(writable_dirs=(".github",))
        prune_unfiltered_path = fixture_prune_unfiltered / ".github/workflows/prune-actions-caches.yml"
        target_prune_if = "if: github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')"
        self.assertIn(target_prune_if, prune_content)
        prune_unfiltered_path.write_text(
            prune_content.replace(target_prune_if, "if: github.ref == 'refs/heads/main'", 1),
            encoding="utf-8",
        )
        res_prune_unfiltered = self._run_guardrails(fixture_prune_unfiltered)
        self.assertNotEqual(res_prune_unfiltered.returncode, 0)
        self.assertIn(
            "prune-actions-caches.yml (job prune-superseded-caches): if must skip cancelled workflow_run completions on main",
            res_prune_unfiltered.stderr,
        )

        fixture_late = self._create_repo_fixture(writable_dirs=(".github",))
        reusable_path = fixture_late / ".github/workflows/reusable-verify.yml"
        reusable_content = reusable_path.read_text(encoding="utf-8")
        target_build_needs = "needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]"
        self.assertIn(target_build_needs, reusable_content)
        reusable_path.write_text(
            reusable_content.replace(
                target_build_needs,
                "needs: [detect-changes, app-compile-debug]",
                1,
            ),
            encoding="utf-8",
        )
        res_late = self._run_guardrails(fixture_late)
        self.assertNotEqual(res_late.returncode, 0)
        self.assertIn("must include fast-wave job app-unit-tests in needs for fail-fast stage gating", res_late.stderr)

        fixture_pub = self._create_repo_fixture(writable_dirs=(".github",))
        pub_path = fixture_pub / ".github/workflows/publish.yml"
        pub_content = pub_path.read_text(encoding="utf-8")
        target_ref = "          ref: ${{ needs.verify.outputs.target_sha }}\n"
        self.assertIn(target_ref, pub_content)
        pub_path.write_text(pub_content.replace(target_ref, "          ref: main\n", 1), encoding="utf-8")
        res_pub = self._run_guardrails(fixture_pub)
        self.assertNotEqual(res_pub.returncode, 0)
        self.assertIn("actions/checkout must check out ref: ${{ needs.verify.outputs.target_sha }}", res_pub.stderr)

    def test_fails_when_publish_slsa_head_parity_or_build_cache_key_regresses(self) -> None:
        cases = (
            (
                "verify_drops_head_parity",
                '          if [ "$TARGET_SHA" != "$HEAD_SHA" ]; then\n',
                '          if false; then\n',
                "publish.yml (job verify): must enforce fail-closed target_sha == github.sha parity for all verification modes",
            ),
            (
                "release_drops_slsa_parity",
                '          if [ "$TARGET_SHA" != "$HEAD_SHA" ]; then\n            echo "ERROR: Refusing SLSA attestation',
                '          if false; then\n            echo "ERROR: Refusing SLSA attestation',
                "publish.yml (job release): must enforce fail-closed target_sha == github.sha parity before actions/attest-build-provenance",
            ),
            (
                "build_reverts_cache_key_to_github_sha",
                "key: gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}",
                "key: gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ github.sha }}-${{ github.run_attempt }}",
                "publish.yml (job build): build-cache-1 restore key must use ${{ needs.verify.outputs.target_sha }} instead of ${{ github.sha }}",
            ),
            (
                "build_wear_reverts_cache_key_to_github_sha",
                "key: gradle-build-cache-v2-${{ runner.os }}-wear-test-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}",
                "key: gradle-build-cache-v2-${{ runner.os }}-wear-test-${{ github.sha }}-${{ github.run_attempt }}",
                "publish.yml (job build-wear): build-cache-1 restore key must use ${{ needs.verify.outputs.target_sha }} instead of ${{ github.sha }}",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                pub_path = fixture / ".github/workflows/publish.yml"
                content = pub_path.read_text(encoding="utf-8")
                self.assertIn(target, content, msg=f"Missing expected snippet for {case_name}")
                pub_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
                res = self._run_guardrails(fixture)
                self.assertNotEqual(res.returncode, 0, msg=f"Expected guardrail failure for {case_name}")
                self.assertIn(expected_msg, res.stderr)

    def test_fails_when_core_workflows_drop_scoped_label_concurrency_or_job_guards(self) -> None:
        cases = (
            (
                "ci_label_event",
                ".github/workflows/ci.yml",
                "types: [opened, synchronize, reopened, ready_for_review, closed]",
                "types: [opened, synchronize, reopened, ready_for_review, labeled, closed]",
                "ci.yml: pull_request must subscribe only to code/lifecycle events, not label events",
            ),
            (
                "ci_verify_label_skip",
                ".github/workflows/ci.yml",
                "&& !github.event.pull_request.merged)",
                "&& !github.event.pull_request.merged && !contains(github.event.pull_request.labels.*.name, 'duplicate-pr'))",
                "ci.yml (job verify): open non-draft code events must run required verification independently of labels",
            ),
            (
                "opensim_noop_concurrency",
                ".github/workflows/opensim-live.yml",
                "format('opensim-live-noop-{0}', github.run_id)",
                "format('opensim-live-shared-{0}', github.event.pull_request.number)",
                "opensim-live.yml: concurrency.group must route unrelated pull_request labeled/unlabeled events",
            ),
            (
                "opensim_caller_label_guard",
                ".github/workflows/opensim-live.yml",
                " && ((github.event.action != 'labeled' && github.event.action != 'unlabeled') || github.event.label.name == 'duplicate-pr' || github.event.label.name == 'run-opensim-benchmarks')",
                "",
                "opensim-live.yml (job opensim-live): if guard must skip unrelated pull_request labeled/unlabeled events while preserving duplicate-pr and run-opensim-benchmarks",
            ),
        )
        for case_name, rel_path, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_path
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_scheduled_ci_or_publish_deferral_or_warm_caches_regresses(self) -> None:
        cases = (
            (
                "ci_drops_schedule",
                ".github/workflows/ci.yml",
                "  schedule:\n    # Coalesce post-merge main verification every 2 hours (offset from publish.yml at 0 */6 * * *).\n    - cron: '30 */2 * * *'\n",
                "",
                "ci.yml: must declare a schedule trigger with a non-empty cron expression",
            ),
            (
                "ci_requests_actions_write",
                ".github/workflows/ci.yml",
                "      contents: read\n      actions: read\n",
                "      contents: read\n      actions: write\n",
                "ci.yml (job scheduled-main-check): must not request write permissions",
            ),
            (
                "publish_drops_active_ci_deferral",
                ".github/workflows/publish.yml",
                'write_summary "Deferred (ci.yml active)"',
                'write_summary "Proceeding (duplicate)"',
                "publish.yml (job check-changes): must defer cleanly when a non-cancelled ci.yml run for HEAD_SHA is queued or in_progress",
            ),
            (
                "publish_drops_workflow_run_trigger",
                ".github/workflows/publish.yml",
                '  workflow_run:\n    workflows: ["CI"]\n    types: [completed]\n    branches: [main]\n',
                "",
                'publish.yml: must declare workflow_run trigger for workflows: ["CI"], types: [completed], branches: [main]',
            ),
            (
                "publish_allows_verify_full_on_schedule",
                ".github/workflows/publish.yml",
                "    if: github.event_name == 'workflow_dispatch' && needs.check-changes.outputs.should_publish == 'true' && needs.check-changes.outputs.verification_mode == 'reusable-verify'",
                "    if: needs.check-changes.outputs.should_publish == 'true' && needs.check-changes.outputs.verification_mode == 'reusable-verify'",
                "publish.yml (job verify-full): must gate on github.event_name == 'workflow_dispatch' and needs.check-changes.outputs.verification_mode == 'reusable-verify'",
            ),
            (
                "publish_allows_reusable_verify_on_schedule_in_verify",
                ".github/workflows/publish.yml",
                '            if [ "${EVENT_NAME:-}" != "workflow_dispatch" ]; then',
                '            if [ "${EVENT_NAME:-}" != "workflow_dispatch" ] && [ "${EVENT_NAME:-}" != "schedule" ]; then',
                "publish.yml (job verify): must restrict verification_mode=reusable-verify strictly to workflow_dispatch events",
            ),
            (
                "warm_caches_reverts_to_3_day_cron",
                ".github/workflows/warm-lint-caches.yml",
                "    - cron: '45 1-23/4 * * *'",
                "    - cron: '0 3 */3 * *'",
                "warm-lint-caches.yml: must declare a 4-hour schedule cron and workflow_dispatch",
            ),
            (
                "warm_caches_enables_writable_setup_gradle",
                ".github/workflows/warm-lint-caches.yml",
                "          cache-read-only: true\n          gradle-home-cache-excludes: caches/build-cache-1",
                "          cache-read-only: false\n          gradle-home-cache-excludes: caches/build-cache-1",
                "warm-lint-caches.yml (job warm-app-debug): setup-gradle must be read-only (cache-read-only: true)",
            ),
            (
                "warm_caches_drops_force_refresh_save_key_suffix",
                ".github/workflows/warm-lint-caches.yml",
                "key: gradle-build-cache-v2-${{ runner.os }}-lib-debug-${{ github.sha }}-${{ github.run_attempt }}${{ inputs.force_refresh == true && format('-{0}', github.run_id) || '' }}",
                "key: gradle-build-cache-v2-${{ runner.os }}-lib-debug-${{ github.sha }}-${{ github.run_attempt }}",
                "warm-lint-caches.yml (job warm-lib-debug): build cache save key must target lib-debug with force_refresh run-ID suffix",
            ),
        )
        for case_name, rel_path, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_path
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content, msg=f"Missing expected snippet for {case_name}")
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture, "--docs-only")
                self.assertNotEqual(result.returncode, 0, msg=f"Expected guardrail failure for {case_name}")
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_actions_cache_pins_diverge(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
        content = action_path.read_text(encoding="utf-8")
        target = "uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0"
        replacement = "uses: actions/cache/restore@caa296126883cff596d87d8935842f9db880ef25 # v5.1.0"
        self.assertIn(target, content)
        action_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("all actions/cache* references must pin one uniform commit SHA", result.stderr)
        self.assertIn("caa296126883cff596d87d8935842f9db880ef25", result.stderr)

    def test_fails_when_setup_android_sdk_uses_unexpected_cache_key(self) -> None:
        for case_name, target_key, bad_key in (
            (
                "stale_full_cache_key",
                "key: android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
                "key: android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v2",
            ),
            (
                "stale_slim_cache_key",
                "key: android-sdk-linux-37.0-37.0.0-v3",
                "key: android-sdk-linux-37.0-37.0.0-v2",
            ),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
                content = action_path.read_text(encoding="utf-8")
                self.assertIn(target_key, content)
                action_path.write_text(content.replace(target_key, bad_key, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Android SDK 37 cache key must be one of", result.stderr)
                self.assertIn(bad_key.removeprefix("key: "), result.stderr)

    def test_fails_when_setup_android_sdk_omits_expected_cache_key(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
        content = action_path.read_text(encoding="utf-8")
        slim_step = (
            "    - name: Restore Android SDK platform 37.0, build-tools 37.0.0, and licenses\n"
            "      id: restore-android-sdk-slim\n"
            "      if: ${{ inputs.include-ndk == 'false' }}\n"
            "      uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
            "      with:\n"
            "        path: |\n"
            "          ${{ steps.locate-android-sdk.outputs.cache_dir }}/platforms/android-37.0\n"
            "          ${{ steps.locate-android-sdk.outputs.cache_dir }}/build-tools/37.0.0\n"
            "          ${{ steps.locate-android-sdk.outputs.cache_dir }}/licenses\n"
            "        key: android-sdk-linux-37.0-37.0.0-v3\n\n"
        )
        self.assertIn(slim_step, content)
        action_path.write_text(content.replace(slim_step, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("missing expected Android SDK 37 cache key(s)", result.stderr)
        self.assertIn("android-sdk-linux-37.0-37.0.0-v3", result.stderr)

    def test_fails_when_non_lint_build_jobs_upload_lint_results(self) -> None:
        fixture = self._create_repo_fixture()
        for rel_path in ("app/build.gradle.kts", "AGENTS.md"):
            path = fixture / rel_path
            content = path.read_text(encoding="utf-8")
            self.assertIn("checkReleaseBuilds = true", content)
            path.write_text(
                content.replace("checkReleaseBuilds = true", "checkReleaseBuilds = false", 1),
                encoding="utf-8",
            )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        for expected_prefix in (
            "reusable-verify.yml (job app-build",
            "publish.yml (job build",
        ):
            with self.subTest(expected_prefix=expected_prefix):
                self.assertIn(expected_prefix, result.stderr)
        self.assertIn(
            "non-lint build job must not upload app/build/reports/lint-results-*.* when app/build.gradle.kts sets checkReleaseBuilds = false",
            result.stderr,
        )

    def test_fails_when_workflow_invokes_bare_apt_get(self) -> None:
        cases = (
            (
                ".github/workflows/reusable-opensim-live.yml",
                "        run: ./tools/opensim/install_libgdiplus.sh\n",
                "        run: |\n          sudo apt-get update\n          sudo apt-get install -y libgdiplus\n",
                "reusable-opensim-live.yml",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Verify repository guardrails\n",
                "      - name: Bad apt step\n        run: apt-get install -y curl\n      - name: Verify repository guardrails\n",
                "reusable-verify.yml",
            ),
        )
        for rel_wf, target, replacement, wf_label in cases:
            with self.subTest(workflow=rel_wf):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_wf
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(wf_label, result.stderr)
                self.assertIn("bare apt-get invocation is forbidden in workflows", result.stderr)

    def test_passes_when_workflow_comment_mentions_apt_get(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/reusable-opensim-live.yml"
        content = wf_path.read_text(encoding="utf-8")
        target = "        run: ./tools/opensim/install_libgdiplus.sh\n"
        replacement = (
            "        run: |\n"
            "          # Use helper instead of bare apt-get install\n"
            "          ./tools/opensim/install_libgdiplus.sh\n"
        )
        self.assertIn(target, content)
        wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0 when apt-get appears only in a shell comment.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_app_tests_omits_continue_flag(self) -> None:
        cases = (
            (
                "app-checks",
                "            :app:checkDebugAarMetadata \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            -Plinkpoint.maxConcurrentTestModules=2 \\\n"
                "            -Dorg.gradle.unsafe.isolated-projects=true \\\n"
                "            --dependency-verification=strict \\\n"
                "            --continue \\\n",
                "            :app:checkDebugAarMetadata \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            -Plinkpoint.maxConcurrentTestModules=2 \\\n"
                "            -Dorg.gradle.unsafe.isolated-projects=true \\\n"
                "            --dependency-verification=strict \\\n",
                "job app-checks, step app-checks): must pass --continue",
            ),
            (
                "app-unit-tests",
                "            -Plinkpoint.testShardCount=4 \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.excludeRoborazzi=true \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            --dependency-verification=strict \\\n"
                "            --continue \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.excludeRoborazzi=true \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            --dependency-verification=strict \\\n",
                "job app-unit-tests, step app-unit-tests): must pass --continue",
            ),
            (
                "app-roborazzi",
                "            -Plinkpoint.roborazziOnly=true \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            --dependency-verification=strict \\\n"
                "            --continue \\\n",
                "            -Plinkpoint.roborazziOnly=true \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            --dependency-verification=strict \\\n",
                "job app-roborazzi, step app-roborazzi): must pass --continue",
            ),
        )
        for job_id, target, replacement, expected_err in cases:
            with self.subTest(job=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow.write_text(
                    content.replace(target, replacement, 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_app_unit_tests_sharding_or_roborazzi_contract_is_broken(self) -> None:
        cases = (
            (
                "fail-fast enabled",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: false\n      matrix:\n        shard_index: [0, 1, 2, 3]\n",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: true\n      matrix:\n        shard_index: [0, 1, 2, 3]\n",
                "job app-unit-tests): strategy.fail-fast must be false",
            ),
            (
                "wrong shard matrix",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: false\n      matrix:\n        shard_index: [0, 1, 2, 3]\n",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: false\n      matrix:\n        shard_index: [0, 1, 2]\n",
                "job app-unit-tests): strategy.matrix.shard_index must be [0, 1, 2, 3]",
            ),
            (
                "unit-tests missing excludeRoborazzi flag",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n            -Plinkpoint.excludeRoborazzi=true \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-unit-tests, step app-unit-tests): must pass -Plinkpoint.excludeRoborazzi=true",
            ),
            (
                "unit-tests missing unitTestTimeoutMinutes flag",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-unit-tests, step app-unit-tests): must pass an explicit positive integer -Plinkpoint.unitTestTimeoutMinutes=<N>",
            ),
            (
                "unit-tests timeout not strictly below job timeout-minutes",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=45 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-unit-tests, step app-unit-tests): -Plinkpoint.unitTestTimeoutMinutes=45 must be strictly below job timeout-minutes (45)",
            ),
            (
                "unit-tests restore-config-cache task-signature missing timeout flag",
                "task-signature: \":app:testDebugUnitTest -Plinkpoint.testShardIndex=${{ matrix.shard_index }} -Plinkpoint.testShardCount=4 -Plinkpoint.unitTestTimeoutMinutes=30 -Plinkpoint.enableSpotless=false -Plinkpoint.excludeRoborazzi=true -Plinkpoint.skipNativeBuild=true\"",
                "task-signature: \":app:testDebugUnitTest -Plinkpoint.testShardIndex=${{ matrix.shard_index }} -Plinkpoint.testShardCount=4 -Plinkpoint.enableSpotless=false -Plinkpoint.excludeRoborazzi=true -Plinkpoint.skipNativeBuild=true\"",
                "job app-unit-tests, step restore-config-cache): task-signature must include -Plinkpoint.unitTestTimeoutMinutes=30 to match step app-unit-tests",
            ),
            (
                "roborazzi missing roborazziOnly flag",
                "            :app:verifyRoborazziDebug \\\n            -Plinkpoint.roborazziOnly=true \\\n",
                "            :app:verifyRoborazziDebug \\\n",
                "job app-roborazzi, step app-roborazzi): must pass -Plinkpoint.roborazziOnly=true",
            ),
            (
                "roborazzi missing unitTestTimeoutMinutes flag",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-roborazzi, step app-roborazzi): must pass an explicit positive integer -Plinkpoint.unitTestTimeoutMinutes=<N>",
            ),
            (
                "roborazzi timeout not strictly below job timeout-minutes",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.unitTestTimeoutMinutes=45 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-roborazzi, step app-roborazzi): -Plinkpoint.unitTestTimeoutMinutes=45 must be strictly below job timeout-minutes (45)",
            ),
            (
                "roborazzi restore-config-cache task-signature mismatched timeout flag",
                'task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=35 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"',
                'task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=30 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"',
                "job app-roborazzi, step restore-config-cache): task-signature must include -Plinkpoint.unitTestTimeoutMinutes=35 to match step app-roborazzi",
            ),
        )
        for label, target, replacement, expected_err in cases:
            with self.subTest(case=label):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_app_lint_debug_depends_on_app_test_and_lint(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow.read_text(encoding="utf-8")
        target = (
            "  app-lint-debug:\n"
            "    name: Android App Debug Lint\n"
            "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"
        )
        self.assertIn(target, content)
        workflow.write_text(
            content.replace(
                target,
                "  app-lint-debug:\n"
                "    name: Android App Debug Lint\n"
                "    needs: [detect-changes, app-checks]\n",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job app-lint-debug): needs must be", result.stderr)

    def test_fails_when_app_lint_debug_omits_lint_report_upload(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow.read_text(encoding="utf-8")
        target = (
            "          name: app-lint-debug-reports-${{ github.run_attempt }}\n"
            "          path: |\n"
            "            app/build/reports/lint-results-*.*\n"
        )
        self.assertIn(target, content)
        workflow.write_text(
            content.replace(
                target,
                "          name: app-lint-debug-reports-${{ github.run_attempt }}\n"
                "          path: |\n"
                "            app/build/reports/other-*.*\n",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must upload app/build/reports/lint-results-*.* reports on failure()", result.stderr)

    def test_fails_when_distinct_jobs_share_unallowlisted_config_cache_scope(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        target = fixture / ".github/workflows/reusable-verify.yml"
        original = target.read_text(encoding="utf-8")
        needle = "scope: app-lint-debug"
        replacement = "scope: app-lint-release"
        self.assertIn(needle, original)
        target.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gradle configuration-cache: duplicate (key-version, scope)", result.stderr)
        self.assertIn("app-lint-debug", result.stderr)
        self.assertIn("app-lint-release", result.stderr)

    def test_fails_when_gmd_workflow_omits_no_configuration_cache(self) -> None:
        no_config_cache_line_re = re.compile(r"(?m)^[ \t]*--no-configuration-cache\b[^\n]*\n?")
        for wf_name, anchor in (
            ("pss-soak-baseline-refresh.yml", ":app:pixel6Api34AtdDebugAndroidTest"),
            ("thermal-stability-baseline-refresh.yml", ":app:pixel6Api34AtdDebugAndroidTest"),
            ("macrobenchmark-baseline-refresh.yml", ":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest"),
            ("baseline-profile-refresh.yml", ":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest"),
            ("reusable-verify.yml", ":app:pixel6Api34AtdDebugAndroidTest"),
            ("reusable-verify.yml", ":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest"),
        ):
            with self.subTest(workflow=wf_name, anchor=anchor):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                target = fixture / ".github/workflows" / wf_name
                original = target.read_text(encoding="utf-8")
                anchor_idx = original.find(anchor)
                self.assertNotEqual(
                    anchor_idx,
                    -1,
                    msg=f"Expected anchor {anchor!r} in {wf_name}",
                )
                match = no_config_cache_line_re.search(original, anchor_idx)
                self.assertIsNotNone(
                    match,
                    msg=f"Expected --no-configuration-cache line after {anchor!r} in {wf_name}",
                )
                assert match is not None
                mutated = original[:match.start()] + original[match.end():]
                target.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "Gradle Managed Device invocation must pass --no-configuration-cache",
                    result.stderr,
                )
                self.assertIn(wf_name, result.stderr)

    def test_fails_when_gmd_job_uses_config_cache_steps(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        target = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
        original = target.read_text(encoding="utf-8")
        anchor = "      - name: Set up and restore ccache (app-instrumentation)\n"
        self.assertIn(anchor, original)
        injected = (
            "      - name: Restore Gradle configuration cache (pss-soak)\n"
            "        id: restore-config-cache\n"
            "        uses: ./.github/actions/setup-gradle-config-cache\n"
            "        with:\n"
            "          scope: pss-soak\n"
            "          key-version: v3\n"
            "          path: .gradle/configuration-cache\n\n"
            + anchor
        )
        target.write_text(original.replace(anchor, injected, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "Gradle Managed Device job must not restore or save .gradle/configuration-cache",
            result.stderr,
        )
        self.assertIn("pss-soak-baseline-refresh.yml", result.stderr)

    def test_allows_explicitly_allowlisted_shared_config_cache_scope_pair(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        reusable = fixture / ".github/workflows/reusable-verify.yml"
        bench_refresh = fixture / ".github/workflows/benchmark-baseline-refresh.yml"
        needle = "scope: benchmarks"
        shared_scope = "scope: benchmarks-allowlisted-probe"

        reusable_original = reusable.read_text(encoding="utf-8")
        bench_original = bench_refresh.read_text(encoding="utf-8")
        self.assertIn(needle, reusable_original)
        self.assertIn(needle, bench_original)
        reusable.write_text(reusable_original.replace(needle, shared_scope), encoding="utf-8")
        bench_refresh.write_text(
            bench_original.replace(needle, shared_scope),
            encoding="utf-8",
        )

        allowed_result = self._run_guardrails(fixture)
        self.assertEqual(
            allowed_result.returncode,
            0,
            msg=(
                "Expected allowlisted shared config-cache scope pair to pass.\n"
                f"stdout:\n{allowed_result.stdout}\nstderr:\n{allowed_result.stderr}"
            ),
        )

        # Adding an unallowlisted job to the same shared scope must still fail.
        reusable_mutated = reusable.read_text(encoding="utf-8")
        extra_needle = "scope: app-build"
        self.assertIn(extra_needle, reusable_mutated)
        reusable.write_text(
            reusable_mutated.replace(extra_needle, shared_scope, 1),
            encoding="utf-8",
        )

        rejected_result = self._run_guardrails(fixture)
        self.assertNotEqual(rejected_result.returncode, 0)
        self.assertIn("gradle configuration-cache: duplicate (key-version, scope)", rejected_result.stderr)
        self.assertIn("app-build", rejected_result.stderr)

    def test_fails_when_config_cache_omits_task_signature_or_build_logic_path(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        reusable = fixture / ".github/workflows/reusable-verify.yml"
        original = reusable.read_text(encoding="utf-8")

        task_sig_line = '          task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=35 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"\n'
        self.assertIn(task_sig_line, original)
        reusable.write_text(original.replace(task_sig_line, "", 1), encoding="utf-8")

        missing_sig_result = self._run_guardrails(fixture)
        self.assertNotEqual(missing_sig_result.returncode, 0)
        self.assertIn("must define a non-empty task-signature", missing_sig_result.stderr)
        self.assertIn("app-roborazzi", missing_sig_result.stderr)

        # Restore task-signature, but omit build-logic/build or build-logic/.gradle from restore paths.
        target_block = (
            "      - name: Restore Gradle configuration cache (app-roborazzi)\n"
            "        id: restore-config-cache\n"
            "        uses: ./.github/actions/setup-gradle-config-cache\n"
            "        with:\n"
            "          scope: app-roborazzi\n"
            "          key-version: v5\n"
            '          task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=35 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"\n'
            "          path: |\n"
            "            .gradle/configuration-cache\n"
            "            build-logic/.gradle\n"
            "            build-logic/build\n"
            "            ~/.gradle/caches/*/dependencies-accessors\n"
        )
        self.assertIn(target_block, original)
        reusable.write_text(
            original.replace(target_block, target_block.replace("            build-logic/build\n", ""), 1),
            encoding="utf-8",
        )
        missing_path_result = self._run_guardrails(fixture)
        self.assertNotEqual(missing_path_result.returncode, 0)
        self.assertIn("path must include build-logic/build", missing_path_result.stderr)
        self.assertIn("app-roborazzi", missing_path_result.stderr)

        reusable.write_text(
            original.replace(target_block, target_block.replace("            build-logic/.gradle\n", ""), 1),
            encoding="utf-8",
        )
        missing_gradle_path_result = self._run_guardrails(fixture)
        self.assertNotEqual(missing_gradle_path_result.returncode, 0)
        self.assertIn("path must include build-logic/.gradle", missing_gradle_path_result.stderr)
        self.assertIn("app-roborazzi", missing_gradle_path_result.stderr)

    def test_physical_device_lab_guardrails_pass_on_hardened_workflow(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected hardened physical-device-lab.yml to pass guardrails.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_physical_device_lab_guardrails_reject_missing_environment(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "    environment: physical-device-lab\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("physical-device-lab.yml (job ftl-preflight): preflight job must target environment: physical-device-lab", result.stderr)

    def test_physical_device_lab_guardrails_reject_id_token_write_in_preflight(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = (
            "  ftl-preflight:\n"
            "    name: Preflight Firebase Test Lab Configuration\n"
            "    if: >-\n"
            "      github.repository == 'Kaleaon/Linkpoint-Android' &&\n"
            "      github.ref == 'refs/heads/main'\n"
            "    environment: physical-device-lab\n"
            "    runs-on: ubuntu-latest\n"
            "    timeout-minutes: 5\n"
            "    permissions:\n"
            "      contents: read\n"
        )
        replacement = needle + "      id-token: write\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("preflight job permissions must be strictly {contents: read} without id-token: write", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_preflight_gate_on_dispatch_job(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      needs.ftl-preflight.outputs.ftl_configured == 'true' &&\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("FTL dispatch job must gate on needs.ftl-preflight.outputs.ftl_configured == 'true'", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_preflight_gate_on_build_jobs(self) -> None:
        gate_line = (
            "      (needs.ftl-preflight.outputs.ftl_configured == 'true' || "
            "(github.event_name == 'workflow_dispatch' && inputs.build_only_if_unconfigured == true)) &&\n"
        )
        for job_id, occurrence in (("build-instrumentation-apks", 0), ("build-benchmark-apks", 1)):
            with self.subTest(job=job_id, case="removes ftl_configured gate"):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/physical-device-lab.yml"
                original = workflow.read_text(encoding="utf-8")
                parts = original.split(gate_line)
                self.assertEqual(len(parts), 3, msg="Expected exact ftl_configured build gate on both APK build jobs")
                mutated = gate_line.join(parts[: occurrence + 1]) + gate_line.join(parts[occurrence + 1 :])
                workflow.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"physical-device-lab.yml (job {job_id}): build job must gate scheduled runs on needs.ftl-preflight.outputs.ftl_configured == 'true'",
                    result.stderr,
                )

            with self.subTest(job=job_id, case="allows unguarded build_only_if_unconfigured bypass"):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/physical-device-lab.yml"
                original = workflow.read_text(encoding="utf-8")
                parts = original.split(gate_line)
                self.assertEqual(len(parts), 3)
                bad_gate = (
                    "      (needs.ftl-preflight.outputs.ftl_configured == 'true' || "
                    "inputs.build_only_if_unconfigured == true) &&\n"
                )
                mutated = (
                    gate_line.join(parts[: occurrence + 1])
                    + bad_gate
                    + gate_line.join(parts[occurrence + 1 :])
                )
                workflow.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"physical-device-lab.yml (job {job_id}): build_only_if_unconfigured bypass must be strictly scoped to github.event_name == 'workflow_dispatch' && inputs.build_only_if_unconfigured == true",
                    result.stderr,
                )

    def test_physical_device_lab_guardrails_reject_relaxed_main_gate(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = (
            "  ftl-instrumentation:\n"
            "    name: Physical ARM64 Instrumentation Dispatch (FTL)\n"
            "    needs: [ftl-preflight, build-instrumentation-apks]\n"
            "    if: >-\n"
            "      github.repository == 'Kaleaon/Linkpoint-Android' &&\n"
            "      github.ref == 'refs/heads/main' &&\n"
        )
        replacement = (
            "  ftl-instrumentation:\n"
            "    name: Physical ARM64 Instrumentation Dispatch (FTL)\n"
            "    needs: [ftl-preflight, build-instrumentation-apks]\n"
            "    if: >-\n"
            "      github.repository == 'Kaleaon/Linkpoint-Android' &&\n"
            "      (github.event_name == 'workflow_dispatch' || github.ref == 'refs/heads/main') &&\n"
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must not allow workflow_dispatch to bypass refs/heads/main", result.stderr)

    def test_physical_device_lab_guardrails_reject_checkout_and_gradlew_in_id_token_job(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      - name: Download ARM64 instrumentation APKs\n"
        injected = (
            "      - name: Check out repository\n"
            "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
            "      - name: Run gradle\n"
            "        run: ./gradlew --version\n"
            + needle
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, injected, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("id-token: write job must not run actions/checkout", result.stderr)
        self.assertIn("id-token: write job must not invoke ./gradlew", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_always_shred_step(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      - name: Shred and remove temporary GCP OIDC credentials\n        if: always()\n"
        replacement = "      - name: Shred and remove temporary GCP OIDC credentials\n        if: success()\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must shred github-oidc-token.txt and gcp-wif-cred.json in an if: always() step", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_input_validation(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = '          if [[ ! "${DEVICE_TIMEOUT}" =~ ^([1-9]|[1-3][0-9]|4[0-5])m$ ]]; then\n'
        replacement = '          if false; then\n'
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must validate DEVICE_MODEL, DEVICE_OS_VERSION, and DEVICE_TIMEOUT before invoking gcloud", result.stderr)

    def test_physical_device_lab_guardrails_reject_secrets_in_unprivileged_job(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      - name: Stage ARM64 instrumentation APKs\n"
        injected = (
            "      - name: Probe secret\n"
            "        env:\n"
            "          LEAK: ${{ secrets.GCP_SERVICE_ACCOUNT }}\n"
            "        run: echo ok\n"
            + needle
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, injected, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unprivileged job must not reference secrets.*", result.stderr)

    def test_rejects_yaml_workflow_and_nested_composite_checkout_omitting_persist_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/synthetic-checkout.yaml"
        workflow.write_text(
            "name: Synthetic checkout test\n"
            "on: [push]\n"
            "jobs:\n"
            "  verify:\n"
            "    runs-on: ubuntu-latest\n"
            "    steps:\n"
            "      - name: Check out\n"
            "        uses: Actions/Checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\n",
            encoding="utf-8",
        )
        action = fixture / ".github/actions/synthetic/nested/action.yaml"
        action.parent.mkdir(parents=True)
        action.write_text(
            "name: Synthetic checkout test\n"
            "description: Test nested composite checkout guardrail\n"
            "runs:\n"
            "  using: composite\n"
            "  steps:\n"
            "    - name: Check out\n"
            "      uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\n",
            encoding="utf-8",
        )
        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            '.github/workflows/synthetic-checkout.yaml (job verify, "Check out"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )
        self.assertIn(
            '.github/actions/synthetic/nested/action.yaml (composite, "Check out"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )

    def test_rejects_workflow_checkout_omitting_persist_credentials_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/publish.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = (
            "      - name: Check out verified commit\n"
            "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
            "        with:\n"
            "          persist-credentials: false\n"
        )
        replacement = (
            "      - name: Check out verified commit\n"
            "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
            "        with:\n"
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            '.github/workflows/publish.yml (job build, "Check out verified commit"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )

    def test_rejects_write_workflows_omitting_persist_credentials_false_with_zero_exceptions(self) -> None:
        cases = (
            (
                ".github/workflows/refresh-verification-metadata.yml",
                "commit-and-comment",
                "Check out PR commit",
                (
                    "          rm -rf trusted-base\n"
                    "\n"
                    "      - name: Check out PR commit\n"
                    "        if: steps.validate.outputs.should_run == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          ref: ${{ steps.validate.outputs.head_sha }}\n"
                    "          fetch-depth: 0\n"
                    "          persist-credentials: false\n"
                ),
            ),
            (
                ".github/workflows/promote-device-baselines.yml",
                "open-promotion-pr",
                "Check out main",
                (
                    "      - name: Check out main\n"
                    "        if: steps.check-bundle.outputs.available == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          ref: ${{ github.sha }}\n"
                    "          fetch-depth: 0\n"
                    "          persist-credentials: false\n"
                ),
            ),
            (
                ".github/workflows/sync-branches.yml",
                "sync-branches",
                "Check out repository",
                (
                    "      - name: Check out repository\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          fetch-depth: 1\n"
                    "          persist-credentials: false\n"
                ),
            ),
        )
        for rel_path, job_id, step_name, needle in cases:
            with self.subTest(workflow=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / rel_path
                original = workflow.read_text(encoding="utf-8")
                self.assertIn(needle, original)
                replacement = needle.replace("          persist-credentials: false\n", "")
                workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'{rel_path} (job {job_id}, "{step_name}"): '
                    "actions/checkout must set persist-credentials: false",
                    result.stderr,
                )

    def test_rejects_composite_action_checkout_omitting_persist_credentials_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_dir = fixture / ".github/actions/synthetic-checkout-test"
        action_dir.mkdir(parents=True, exist_ok=True)
        (action_dir / "action.yml").write_text(
            "name: Synthetic checkout test\n"
            "description: Test composite action checkout guardrail\n"
            "runs:\n"
            "  using: composite\n"
            "  steps:\n"
            "    - name: Check out in composite\n"
            "      uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            '.github/actions/synthetic-checkout-test/action.yml (composite, "Check out in composite"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )

    def test_physical_device_lab_build_jobs_require_no_config_cache_and_failure_log_upload(
        self,
    ) -> None:
        with self.subTest(case="build-instrumentation-apks drops --no-configuration-cache"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/physical-device-lab.yml"
            content = workflow.read_text(encoding="utf-8")
            self.assertIn("--no-configuration-cache", content)
            workflow.write_text(
                content.replace("--no-configuration-cache \\\n", "", 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "physical-device-lab.yml (job build-instrumentation-apks): build job must invoke Gradle with --no-configuration-cache",
                result.stderr,
            )

        with self.subTest(case="build-benchmark-apks drops failure Gradle log upload"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/physical-device-lab.yml"
            content = workflow.read_text(encoding="utf-8")
            needle = "path: build/reports/physical-lab/benchmark-build-gradle.log"
            self.assertIn(needle, content)
            workflow.write_text(
                content.replace(needle, "path: build/reports/physical-lab/other.txt", 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "physical-device-lab.yml (job build-benchmark-apks): build job must upload Gradle build logs on failure()",
                result.stderr,
            )

    def test_rejects_expression_interpolation_in_workflow_and_composite_run_blocks(self) -> None:
        with self.subTest(case="workflow run block interpolation fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            target = (
                "        run: |\n"
                "          set -euo pipefail\n"
                '          APP_CREDENTIAL_STATUS="${APP_CREDENTIAL_STATUS:-unset}"\n'
            )
            self.assertIn(target, content)
            workflow.write_text(
                content.replace(
                    target,
                    target + '          echo "${{ github.event_name }}"\n',
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/workflows/pr-audit.yml (job audit-open-prs, "Audit open pull requests"): run: block must not interpolate ${{ ... }} expressions directly',
                result.stderr,
            )

        with self.subTest(case="composite action run block interpolation fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action = fixture / ".github/actions/setup-filament-matc/action.yml"
            content = action.read_text(encoding="utf-8")
            target = 'run: echo "MATC=${MATC_DIR}/filament/bin/matc" >> "$GITHUB_ENV"'
            self.assertIn(target, content)
            action.write_text(
                content.replace(
                    target,
                    'run: echo "MATC=${{ steps.filament-matc.outputs.dir }}/filament/bin/matc" >> "$GITHUB_ENV"',
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/actions/setup-filament-matc/action.yml (composite, "Export MATC to GITHUB_ENV"): run: block must not interpolate ${{ ... }} expressions directly',
                result.stderr,
            )

        with self.subTest(case="env, if, with, and YAML comments with expressions pass"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            extra_step = (
                "\n      # Comment mentioning ${{ github.event_name }} is ignored by YAML parsing\n"
                "      - name: Safe env expression step\n"
                "        if: ${{ github.event_name != '' }}\n"
                "        env:\n"
                "          SAFE_EVENT: ${{ github.event_name }}\n"
                '        run: echo "event=${SAFE_EVENT}"\n'
            )
            workflow.write_text(content + extra_step, encoding="utf-8")
            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Safe env/if/comment expressions should pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_no_configuration_cache_requires_isolated_projects_false_override(self) -> None:
        negative_cases = (
            (
                "refresh-verification-metadata.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "every --write-verification-metadata command must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
            ),
            (
                "pss-soak-baseline-refresh.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "Gradle Managed Device invocation must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
            ),
            (
                "physical-device-lab.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "physical-device-lab.yml (job build-instrumentation-apks): build job must invoke Gradle with -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
            ),
            (
                "spotless-apply.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "passes --no-configuration-cache without -Dorg.gradle.unsafe.isolated-projects=false while gradle.properties enables org.gradle.unsafe.isolated-projects=true",
            ),
            (
                "reusable-verify.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "passes --no-configuration-cache without -Dorg.gradle.unsafe.isolated-projects=false while gradle.properties enables org.gradle.unsafe.isolated-projects=true",
            ),
            (
                "dependency-submission.yml",
                "-Dorg.gradle.unsafe.isolated-projects=false ",
                "Gradle action gradle/actions/dependency-submission",
            ),
        )
        for wf_name, needle, expected_err in negative_cases:
            with self.subTest(case="missing-override", workflow=wf_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows" / wf_name
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(needle, content)
                wf_path.write_text(content.replace(needle, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

        with self.subTest(case="isolated-projects-disabled-in-gradle-properties"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            props_path = fixture / "gradle.properties"
            props_content = props_path.read_text(encoding="utf-8")
            self.assertIn("org.gradle.unsafe.isolated-projects=true", props_content)
            props_path.write_text(
                props_content.replace(
                    "org.gradle.unsafe.isolated-projects=true",
                    "org.gradle.unsafe.isolated-projects=false",
                    1,
                ),
                encoding="utf-8",
            )
            wf_path = fixture / ".github/workflows/spotless-apply.yml"
            wf_content = wf_path.read_text(encoding="utf-8")
            wf_path.write_text(
                wf_content.replace(
                    "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                    "",
                    1,
                ),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected guardrails to pass when isolated-projects=false.\nstderr:\n{result.stderr}",
            )

    def test_manual_write_workflows_require_main_ref_guard_and_pinned_summarizer_checkout(self) -> None:
        unguarded_cases = (
            (
                "pr-branch-cleanup.yml",
                "post-merge-push-guard",
                "    if: github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'\n"
                "    environment: pr-automation\n",
                "    if: github.event_name == 'workflow_dispatch'\n",
            ),
            (
                "refresh-verification-metadata.yml",
                "commit-and-comment",
                "    if: github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'\n",
                "    if: github.event_name == 'workflow_dispatch'\n",
            ),
            (
                "drain-dynamic-runs.yml",
                "drain-dynamic-runs",
                "    if: >-\n"
                "      github.ref == 'refs/heads/main' &&\n"
                "      (github.event_name == 'workflow_dispatch' || vars.AUTO_DRAIN_DYNAMIC_RUNS != 'false')\n",
                "",
            ),
            (
                "prune-actions-caches.yml",
                "prune-superseded-caches",
                "    if: github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')\n",
                "",
            ),
            (
                "dependency-submission.yml",
                "submit-gradle-dependencies",
                "    if: github.ref == 'refs/heads/main'\n",
                "",
            ),
            (
                "sync-branches.yml",
                "sync-branches",
                "    if: github.ref == 'refs/heads/main'\n",
                "",
            ),
        )
        for wf_name, job_id, target, replacement in unguarded_cases:
            with self.subTest(case="unguarded-write-job", workflow=wf_name, job=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows" / wf_name
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{wf_name} (job {job_id}): workflow_dispatch job with write permissions",
                    result.stderr,
                )
                self.assertIn("must guard execution to refs/heads/main", result.stderr)

        with self.subTest(case="synthetic-write-all-rejected-and-environment-accepted"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            synthetic_wf = fixture / ".github/workflows/synthetic-manual-write.yml"
            synthetic_wf.write_text(
                "name: Synthetic Manual Write\n"
                "on:\n"
                "  workflow_dispatch:\n"
                "permissions: write-all\n"
                "jobs:\n"
                "  write-job:\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - run: echo ok\n",
                encoding="utf-8",
            )
            result_rejected = self._run_guardrails(fixture)
            self.assertNotEqual(result_rejected.returncode, 0)
            self.assertIn(
                "synthetic-manual-write.yml (job write-job): workflow_dispatch job with write permissions (write-all)",
                result_rejected.stderr,
            )

            synthetic_wf.write_text(
                "name: Synthetic Manual Write\n"
                "on:\n"
                "  workflow_dispatch:\n"
                "permissions: write-all\n"
                "jobs:\n"
                "  write-job:\n"
                "    environment: production-release\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - run: echo ok\n",
                encoding="utf-8",
            )
            result_accepted = self._run_guardrails(fixture)
            self.assertEqual(
                result_accepted.returncode,
                0,
                msg=f"Expected protected environment to satisfy manual write guard.\nstderr:\n{result_accepted.stderr}",
            )

        for case_name, replacement in (
            ("omitted-ref", ""),
            ("non-main-ref", "          ref: ${{ github.ref_name }}\n"),
        ):
            with self.subTest(case=f"summarizer-checkout-{case_name}"):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = wf_path.read_text(encoding="utf-8")
                target = (
                    "      - name: Check out trusted default branch to stage diff summarizer\n"
                    "        if: steps.validate.outputs.should_run == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          ref: main\n"
                    "          path: trusted-base\n"
                )
                updated = (
                    "      - name: Check out trusted default branch to stage diff summarizer\n"
                    "        if: steps.validate.outputs.should_run == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    f"{replacement}"
                    "          path: trusted-base\n"
                )
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, updated, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("diff summarizer checkout must pin ref: main", result.stderr)

    def test_fails_when_reusable_verify_caller_omits_debug_keystore_secrets(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        publish_yml = fixture / ".github/workflows/publish.yml"
        original = publish_yml.read_text(encoding="utf-8")
        mutated = original.replace(
            "      DEBUG_KEY_PASSWORD: ${{ secrets.DEBUG_KEY_PASSWORD }}\n",
            "",
            1,
        )
        self.assertNotEqual(mutated, original)
        publish_yml.write_text(mutated, encoding="utf-8")

        result = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job verify-full)", result.stderr)
        self.assertIn("DEBUG_KEY_PASSWORD", result.stderr)

    def test_debug_keystore_guardrail_exempts_dry_run_and_enforces_non_dry_run(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        # Baseline repo (including reusable-verify.yml:app-build --dry-run) must pass.
        baseline_result = self._run_guardrails(fixture, "--docs-only")
        self.assertEqual(
            baseline_result.returncode,
            0,
            msg=f"Expected baseline --docs-only to pass.\nstdout:\n{baseline_result.stdout}\nstderr:\n{baseline_result.stderr}",
        )

        # Removing --dry-run from reusable-verify.yml:app-build must fail the guardrail.
        reusable_yml = fixture / ".github/workflows/reusable-verify.yml"
        original = reusable_yml.read_text(encoding="utf-8")
        mutated = original.replace("            --dry-run\n", "            --stacktrace\n", 1)
        self.assertNotEqual(mutated, original)
        reusable_yml.write_text(mutated, encoding="utf-8")

        result = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("reusable-verify.yml (job app-build)", result.stderr)
        self.assertIn("./.github/actions/setup-debug-keystore", result.stderr)

    def test_fails_when_publish_release_jobs_reference_debug_signing(self) -> None:
        for job_id, needle, replacement in (
            (
                "build",
                "      - name: Check out verified commit\n",
                "      - name: Leaked debug keystore secret\n"
                "        env:\n"
                "          LEAKED: ${{ secrets.DEBUG_KEYSTORE_BASE64 }}\n"
                "        run: echo leaked\n\n"
                "      - name: Check out verified commit\n",
            ),
            (
                "build-wear",
                "      - name: Set up JDK 21\n",
                "      - name: Leaked setup-debug-keystore\n"
                "        uses: ./.github/actions/setup-debug-keystore\n\n"
                "      - name: Set up JDK 21\n",
            ),
        ):
            with self.subTest(job=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                publish_yml = fixture / ".github/workflows/publish.yml"
                original = publish_yml.read_text(encoding="utf-8")
                # Locate the target job section so we mutate only the intended release job.
                job_header = f"  {job_id}:\n"
                job_pos = original.index(job_header)
                needle_pos = original.index(needle, job_pos)
                mutated = original[:needle_pos] + replacement + original[needle_pos + len(needle):]
                publish_yml.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture, "--docs-only")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"publish.yml (job {job_id})", result.stderr)
                self.assertIn("must not reference DEBUG_KEYSTORE_* secrets or invoke setup-debug-keystore", result.stderr)

    def test_rejects_piped_tee_subshell_exit_code_leak_in_workflows_and_actions(self) -> None:
        with self.subTest(case="workflow PR #6761 subshell pattern fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
            content = workflow.read_text(encoding="utf-8")
            marker = "      - name: Print ccache statistics\n"
            self.assertIn(marker, content)
            bad_step = (
                "      - name: Bad piped subshell step\n"
                "        run: |\n"
                "          set -euo pipefail\n"
                "          OVERALL_RC=0\n"
                "          {\n"
                "            false || OVERALL_RC=$?\n"
                "          } 2>&1 | tee build/reports/pss-soak-gradle.log\n"
                '          exit "$OVERALL_RC"\n\n'
            )
            workflow.write_text(content.replace(marker, bad_step + marker, 1), encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/workflows/pss-soak-baseline-refresh.yml (job refresh-pss-soak-baseline, "Bad piped subshell step"): `{ ... } | tee` piped subshell assigns OVERALL_RC inside the subshell and references it in the parent shell after the pipe',
                result.stderr,
            )

        with self.subTest(case="composite action piped subshell variable leak fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action = fixture / ".github/actions/setup-filament-matc/action.yml"
            content = action.read_text(encoding="utf-8")
            bad_step = (
                "\n    - name: Bad piped subshell step\n"
                "      shell: bash\n"
                "      run: |\n"
                "        set -euo pipefail\n"
                "        STEP_RC=0\n"
                "        {\n"
                "          false || STEP_RC=$?\n"
                "        } 2>&1 | tee /tmp/step.log\n"
                '        if [ "$STEP_RC" -ne 0 ]; then\n'
                '          exit "$STEP_RC"\n'
                "        fi\n"
            )
            action.write_text(content + bad_step, encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/actions/setup-filament-matc/action.yml (composite, "Bad piped subshell step"): `{ ... } | tee` piped subshell assigns STEP_RC inside the subshell and references it in the parent shell after the pipe',
                result.stderr,
            )

        with self.subTest(case="exit inside piped subshell and parent reassignment pass"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            good_step = (
                "\n      - name: Safe piped subshell step\n"
                "        run: |\n"
                "          set -euo pipefail\n"
                "          {\n"
                "            SLICE_RC=0\n"
                "            true || SLICE_RC=$?\n"
                '            exit "$SLICE_RC"\n'
                "          } 2>&1 | tee /tmp/safe.log\n"
                "          # Comment mentioning $SLICE_RC is ignored\n"
                "          SLICE_RC=0\n"
                '          echo "$SLICE_RC"\n'
            )
            workflow.write_text(content + good_step, encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0 for safe piped subshell.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_workflow_yaml_duplicate_mapping_key_guardrail(self) -> None:
        with self.subTest(case="valid workflow with yaml-like shell lines inside run block passes"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            valid_step = (
                "\n      - name: Emit YAML-like output inside shell block\n"
                "        run: |\n"
                "          cat <<'EOF'\n"
                "          task-signature: first\n"
                "          task-signature: second\n"
                "          EOF\n"
            )
            workflow.write_text(content + valid_step, encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertEqual(
                result.returncode,
                0,
                msg=(
                    "Expected valid workflow with YAML-like lines inside run: | to pass.\n"
                    f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
                ),
            )

        with self.subTest(case="duplicate key inside workflow with block fails with file and line numbers"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/reusable-verify.yml"
            lines = workflow.read_text(encoding="utf-8").splitlines(keepends=True)
            target_prefix = '          task-signature: ":app:testNativeTexcomp '
            match_idx = next(
                (idx for idx, line in enumerate(lines) if line.startswith(target_prefix)),
                None,
            )
            self.assertIsNotNone(match_idx, "Expected app-checks task-signature line in reusable-verify.yml")
            assert match_idx is not None
            first_line_no = match_idx + 1
            dup_line_no = match_idx + 3
            lines.insert(match_idx + 1, "\n")
            lines.insert(
                match_idx + 2,
                '          task-signature: ":app:testNativeTexcomp :app:mergeDexBenchmark"\n',
            )
            workflow.write_text("".join(lines), encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'.github/workflows/reusable-verify.yml: duplicate YAML mapping key "task-signature" '
                f"(first defined at line {first_line_no}, duplicated at line {dup_line_no})",
                result.stderr,
            )

        with self.subTest(case="duplicate key inside composite action fails with file and line numbers"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action = fixture / ".github/actions/setup-gradle-config-cache/action.yml"
            lines = action.read_text(encoding="utf-8").splitlines(keepends=True)
            target_line = "  task-signature:\n"
            match_idx = next(
                (idx for idx, line in enumerate(lines) if line == target_line),
                None,
            )
            self.assertIsNotNone(match_idx, "Expected task-signature input in setup-gradle-config-cache/action.yml")
            assert match_idx is not None
            first_line_no = match_idx + 1
            # Insert duplicate key right after the 3-line task-signature input block (description, required, default).
            insert_idx = match_idx + 4
            dup_line_no = insert_idx + 1
            lines.insert(
                insert_idx,
                "  task-signature:\n"
                "    description: 'Duplicate input key'\n"
                "    required: false\n"
                "    default: ''\n",
            )
            action.write_text("".join(lines), encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'.github/actions/setup-gradle-config-cache/action.yml: duplicate YAML mapping key "task-signature" '
                f"(first defined at line {first_line_no}, duplicated at line {dup_line_no})",
                result.stderr,
            )

    def test_fails_when_cache_save_omits_continue_on_error_or_late_wave_omits_core_and_mockgrid(self) -> None:
        with self.subTest(case="workflow actions/cache/save omits continue-on-error"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            pub_path = fixture / ".github/workflows/publish.yml"
            content = pub_path.read_text(encoding="utf-8")
            target = (
                "      - name: Save ccache (publish-release)\n"
                "        if: always() && !cancelled() && github.event_name != 'pull_request' && steps.build-release-apk.outcome != 'skipped' && steps.restore-ccache.outcome == 'success' && steps.restore-ccache.outputs.cache-hit != 'true' && steps.check-ccache.outputs.has_entries == 'true'\n"
                "        continue-on-error: true\n"
                "        uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
            )
            self.assertIn(target, content)
            pub_path.write_text(
                content.replace(target, target.replace("        continue-on-error: true\n", ""), 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/workflows/publish.yml (job build, "Save ccache (publish-release)"): actions/cache/save step must set continue-on-error: true',
                result.stderr,
            )

        with self.subTest(case="composite action actions/cache/save omits continue-on-error"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action_path = fixture / ".github/actions/setup-ccache/action.yml"
            content = action_path.read_text(encoding="utf-8")
            target = (
                "      continue-on-error: true\n"
                "      uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
            )
            self.assertIn(target, content)
            action_path.write_text(
                content.replace(target, "      uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n", 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/actions/setup-ccache/action.yml (composite, "Save official static ccache archive"): actions/cache/save step must set continue-on-error: true',
                result.stderr,
            )

        with self.subTest(case="late-wave job omits core-and-mockgrid from needs"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-instrumentation:\n"
                "    name: Android App Instrumentation & JNI Tests\n"
                "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(target, target.replace("core-and-mockgrid, ", "", 1), 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "reusable-verify.yml (job app-instrumentation): must include fast-wave job core-and-mockgrid in needs for fail-fast stage gating",
                result.stderr,
            )

        with self.subTest(case="late-wave job omits core-and-mockgrid from if"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-instrumentation:\n"
                "    name: Android App Instrumentation & JNI Tests\n"
                "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"
                "    if: ${{ !cancelled() && needs.detect-changes.result == 'success' && (needs.ci-helper-tests.result == 'success' || needs.ci-helper-tests.result == 'skipped') && (needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && "
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(
                    target,
                    target.replace(
                        "(needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && ",
                        "",
                        1,
                    ),
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "reusable-verify.yml (job app-instrumentation): \"if\" condition must gate on (needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped')",
                result.stderr,
            )

        with self.subTest(case="stage1b release job regresses needs"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-build:\n"
                "    name: Android App Debug & Release APKs\n"
                "    needs: [detect-changes]\n"
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(
                    target,
                    target.replace("detect-changes]", "detect-changes, app-unit-tests]", 1),
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                'reusable-verify.yml (job app-build): must declare needs: ["detect-changes"] to run in parallel with debug warm-up',
                result.stderr,
            )

        with self.subTest(case="stage1b release job omits detect-changes success from if"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-lint-release:\n"
                "    name: Android App Release Lint\n"
                "    needs: [detect-changes, app-compile-release]\n"
                "    if: ${{ !cancelled() && needs.detect-changes.result == 'success' && needs.app-compile-release.result == 'success' && github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true' }}\n"
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(
                    target,
                    target.replace(
                        "needs.detect-changes.result == 'success' && ",
                        "",
                        1,
                    ),
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "reusable-verify.yml (job app-lint-release): \"if\" condition must gate on detect-changes success",
                result.stderr,
            )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsWorkflowsTest)


if __name__ == "__main__":
    unittest.main()
