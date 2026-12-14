#!/usr/bin/env python3
"""Unit tests for tools/ci/check_repo_guardrails.sh."""

from __future__ import annotations

import json
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

FIXTURE_DIRS = (
    ".githooks",
    ".github",
    "gradle/wrapper",
    "tools/ci",
)

FIXTURE_FILES = (
    ".coderabbit.yaml",
    "AGENTS.md",
    "README.md",
    "app/src/main/AndroidManifest.xml",
    "docs/AUTO-PUBLISH.md",
    "docs/android-kotlin-README.md",
    "gradle/libs.versions.toml",
    "gradlew",
    "tools/compile_materials.sh",
)


class CheckRepoGuardrailsTest(unittest.TestCase):
    def _create_repo_fixture(self) -> Path:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for rel_dir in FIXTURE_DIRS:
            shutil.copytree(REPO_ROOT / rel_dir, tmpdir / rel_dir)
        for rel_file in FIXTURE_FILES:
            dest = tmpdir / rel_file
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(REPO_ROOT / rel_file, dest)
        return tmpdir

    def _run_guardrails(self, root: Path) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [str(root / "tools/ci/check_repo_guardrails.sh")],
            cwd=root,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_passes_with_current_reusable_verify_workflow(self) -> None:
        fixture = self._create_repo_fixture()
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_preflight_guardrail_step_is_gated_by_if(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "      - name: Verify repository guardrails\n"
            "        run: |"
        )
        replacement = (
            "      - name: Verify repository guardrails\n"
            "        if: steps.changes.outputs.code == 'true'\n"
            "        run: |"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job preflight", result.stderr)
        self.assertIn('must not set an "if" condition', result.stderr)

    def test_fails_when_preflight_omits_guardrail_step(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        guardrail_step = (
            "      - name: Verify repository guardrails\n"
            "        run: |\n"
            "          test -x tools/ci/check_repo_guardrails.sh\n"
            "          ./tools/ci/check_repo_guardrails.sh\n"
        )
        self.assertIn(guardrail_step, content)
        workflow_path.write_text(content.replace(guardrail_step, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job preflight", result.stderr)
        self.assertIn("must include an unconditional step running tools/ci/check_repo_guardrails.sh", result.stderr)

    def test_fails_when_downstream_job_omits_preflight_need(self) -> None:
        downstream_jobs = (
            ("core-and-mockgrid", "    name: Core & MockGrid JVM Tests\n", "    needs: [preflight]\n"),
            ("app-test-and-lint", "    name: Android App Unit Tests & Lint\n", "    needs: [preflight]\n"),
            ("app-build", "    name: Android App Debug & Release APKs\n", "    needs: [preflight]\n"),
            ("app-instrumentation", "    name: Android App Instrumentation & JNI Tests\n", "    needs: [preflight]\n"),
            (
                "verify-gate",
                "    name: Verify Gate\n",
                "    needs: [preflight, core-and-mockgrid, app-test-and-lint, app-build, app-instrumentation]\n",
            ),
        )
        for job_id, name_line, needs_line in downstream_jobs:
            with self.subTest(job_id=job_id):
                fixture = self._create_repo_fixture()
                workflow_path = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"{name_line}{needs_line}"
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, name_line, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"job {job_id}", result.stderr)
                self.assertIn("must declare needs: [preflight]", result.stderr)

    def test_passes_with_current_refresh_verification_workflow(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        self.assertEqual(content.count(":app:assembleDebugAndroidTest"), 2)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_refresh_write_step_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "            :app:assembleDebugAndroidTest \\\n"
            "            --write-verification-metadata pgp,sha256 \\\n"
        )
        replacement = "            --write-verification-metadata pgp,sha256 \\\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn(
            "write-verification-metadata step must include :app:assembleDebugAndroidTest",
            result.stderr,
        )

    def test_fails_when_refresh_strict_reverify_step_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "            :app:assembleDebugAndroidTest \\\n"
            "            --dependency-verification=strict \\\n"
        )
        replacement = "            --dependency-verification=strict \\\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn(
            "strict re-verification step must include :app:assembleDebugAndroidTest",
            result.stderr,
        )

    def test_fails_when_refresh_android_test_task_is_commented_out(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "            :app:assembleDebugAndroidTest \\\n"
        replacement = "            # :app:assembleDebugAndroidTest \\\n"
        self.assertEqual(content.count(target), 2)
        workflow_path.write_text(content.replace(target, replacement), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "write-verification-metadata step must include :app:assembleDebugAndroidTest",
            result.stderr,
        )
        self.assertIn(
            "strict re-verification step must include :app:assembleDebugAndroidTest",
            result.stderr,
        )

    def test_fails_when_publish_build_exports_any_job_output(self) -> None:
        for output_key, output_expr in (
            ("artifact_name", "${{ steps.apk.outputs.artifact_name }}"),
            ("apk_sha256", "${{ steps.apk.outputs.sha256 }}"),
            ("version_name", "${{ steps.version.outputs.name }}"),
        ):
            with self.subTest(output_key=output_key):
                fixture = self._create_repo_fixture()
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
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: linkpoint-release-apk-${{ github.run_number }}\n"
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
                fixture = self._create_repo_fixture()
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
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: linkpoint-release-apk-${{ github.run_number }}\n"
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
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: linkpoint-release-apk-${{ github.run_number }}\n"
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

    def test_fails_when_actions_cache_pins_diverge(self) -> None:
        fixture = self._create_repo_fixture()
        action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
        content = action_path.read_text(encoding="utf-8")
        target = "uses: actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0"
        replacement = "uses: actions/cache@caa296126883cff596d87d8935842f9db880ef25 # v5.1.0"
        self.assertIn(target, content)
        action_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("all actions/cache* references must pin one uniform commit SHA", result.stderr)
        self.assertIn("caa296126883cff596d87d8935842f9db880ef25", result.stderr)

    def test_fails_when_main_ruleset_disables_review_thread_resolution(self) -> None:
        fixture = self._create_repo_fixture()
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        content = ruleset_path.read_text(encoding="utf-8")
        target = '"required_review_thread_resolution": true'
        self.assertIn(target, content)
        ruleset_path.write_text(
            content.replace(target, '"required_review_thread_resolution": false', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pull_request.required_review_thread_resolution must be true", result.stderr)

    def test_fails_when_main_ruleset_disables_dismiss_stale_reviews(self) -> None:
        fixture = self._create_repo_fixture()
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        content = ruleset_path.read_text(encoding="utf-8")
        target = '"dismiss_stale_reviews_on_push": true'
        self.assertIn(target, content)
        ruleset_path.write_text(
            content.replace(target, '"dismiss_stale_reviews_on_push": false', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pull_request.dismiss_stale_reviews_on_push must be true", result.stderr)

    def test_fails_when_shared_branches_ruleset_includes_deletion_or_pull_request(self) -> None:
        for forbidden_rule in ("deletion", "pull_request"):
            with self.subTest(forbidden_rule=forbidden_rule):
                fixture = self._create_repo_fixture()
                ruleset_path = fixture / ".github/rulesets/shared-branches-protection.json"
                content = ruleset_path.read_text(encoding="utf-8")
                target = '    {\n      "type": "non_fast_forward"\n    }'
                replacement = (
                    '    {\n      "type": "non_fast_forward"\n    },\n'
                    f'    {{\n      "type": "{forbidden_rule}"\n    }}'
                )
                self.assertIn(target, content)
                ruleset_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'shared-branches-protection.json: must exclude rule "{forbidden_rule}"',
                    result.stderr,
                )

    def test_fails_when_shared_branches_ruleset_omits_non_fast_forward(self) -> None:
        fixture = self._create_repo_fixture()
        ruleset_path = fixture / ".github/rulesets/shared-branches-protection.json"
        content = ruleset_path.read_text(encoding="utf-8")
        target = '    {\n      "type": "non_fast_forward"\n    }'
        self.assertIn(target, content)
        ruleset_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'shared-branches-protection.json: missing required rule "non_fast_forward"',
            result.stderr,
        )

    def test_fails_when_coderabbit_disables_request_changes_workflow(self) -> None:
        fixture = self._create_repo_fixture()
        config_path = fixture / ".coderabbit.yaml"
        content = config_path.read_text(encoding="utf-8")
        target = "  request_changes_workflow: true"
        self.assertIn(target, content)
        config_path.write_text(
            content.replace(target, "  request_changes_workflow: false", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(".coderabbit.yaml: reviews.request_changes_workflow must be true", result.stderr)

    def test_fails_when_pre_push_omits_ancestry_check(self) -> None:
        fixture = self._create_repo_fixture()
        hook_path = fixture / ".githooks/pre-push"
        content = hook_path.read_text(encoding="utf-8")
        target = "git merge-base --is-ancestor"
        self.assertIn(target, content)
        hook_path.write_text(content.replace(target, "true", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            ".githooks/pre-push: must enforce non-fast-forward ancestry checks with git merge-base --is-ancestor",
            result.stderr,
        )

    def test_fails_when_main_protection_omits_merge_queue_rule(self) -> None:
        fixture = self._create_repo_fixture()
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
        ruleset["rules"] = [r for r in ruleset["rules"] if r.get("type") != "merge_queue"]
        ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('main-protection.json: missing required rule "merge_queue"', result.stderr)

    def test_fails_when_merge_queue_grouping_strategy_is_not_allgreen(self) -> None:
        fixture = self._create_repo_fixture()
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
        for rule in ruleset["rules"]:
            if rule.get("type") == "merge_queue":
                rule["parameters"]["grouping_strategy"] = "HEADGREEN"
        ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("merge_queue.grouping_strategy must be ALLGREEN", result.stderr)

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

    def test_passes_with_synced_docs_and_guardrail_parity(self) -> None:
        fixture = self._create_repo_fixture()
        agents_text = (fixture / "AGENTS.md").read_text(encoding="utf-8")
        auto_publish_text = (fixture / "docs/AUTO-PUBLISH.md").read_text(encoding="utf-8")
        self.assertIn(":app:assembleDebugAndroidTest", agents_text)
        self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", agents_text)
        self.assertIn(":app:assembleDebugAndroidTest", auto_publish_text)
        self.assertIn("verify / Verify Gate", auto_publish_text)
        self.assertIn("verify / Android App Instrumentation & JNI Tests", auto_publish_text)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_agents_md_refresh_command_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = ":app:assembleRelease :app:assembleDebugAndroidTest --write-verification-metadata"
        replacement = ":app:assembleRelease --write-verification-metadata"
        self.assertIn(target, content)
        agents_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: local --write-verification-metadata command must include :app:assembleDebugAndroidTest",
            result.stderr,
        )

    def test_fails_when_auto_publish_refresh_command_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        target = ":app:assembleRelease :app:assembleDebugAndroidTest --write-verification-metadata"
        replacement = ":app:assembleRelease --write-verification-metadata"
        self.assertIn(target, content)
        doc_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "docs/AUTO-PUBLISH.md: local --write-verification-metadata command must include :app:assembleDebugAndroidTest",
            result.stderr,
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

    def test_fails_when_auto_publish_omits_required_status_check(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        target = "verify / Verify Gate"
        self.assertIn(target, content)
        doc_path.write_text(content.replace(target, "verify / Omitted Check"), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'docs/AUTO-PUBLISH.md: missing required status check "verify / Verify Gate"',
            result.stderr,
        )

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


if __name__ == "__main__":
    unittest.main()
