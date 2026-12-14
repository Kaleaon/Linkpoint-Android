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
            ("core-and-mockgrid", "    name: Core & MockGrid JVM Tests\n"),
            ("app-test-and-lint", "    name: Android App Unit Tests & Lint\n"),
            ("app-build", "    name: Android App Debug & Release APKs\n"),
        )
        for job_id, name_line in downstream_jobs:
            with self.subTest(job_id=job_id):
                fixture = self._create_repo_fixture()
                workflow_path = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"{name_line}    needs: [preflight]\n"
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

    def test_fails_when_publish_build_exports_artifact_name_output(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "      version_name: ${{ steps.version.outputs.name }}\n"
        replacement = (
            "      version_name: ${{ steps.version.outputs.name }}\n"
            "      artifact_name: ${{ steps.apk.outputs.artifact_name }}\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job build)", result.stderr)
        self.assertIn("must not export artifact_name in outputs", result.stderr)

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

    def test_fails_when_ruleset_drift_workflow_is_missing(self) -> None:
        fixture = self._create_repo_fixture()
        (fixture / ".github/workflows/ruleset-drift-check.yml").unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-drift-check.yml: file not found", result.stderr)

    def test_fails_when_ruleset_drift_workflow_omits_schedule_or_verify(self) -> None:
        fixture = self._create_repo_fixture()
        wf_path = fixture / ".github/workflows/ruleset-drift-check.yml"
        content = wf_path.read_text(encoding="utf-8")
        content = content.replace("  schedule:\n    - cron: '0 */6 * * *'\n", "", 1)
        content = content.replace("--verify", "--dry-run", 1)
        wf_path.write_text(content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-drift-check.yml: must declare schedule trigger", result.stderr)
        self.assertIn(
            "ruleset-drift-check.yml: must invoke tools/ci/apply_main_ruleset.sh with --verify",
            result.stderr,
        )


if __name__ == "__main__":
    unittest.main()
