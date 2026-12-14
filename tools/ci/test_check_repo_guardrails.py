#!/usr/bin/env python3
"""Unit tests for tools/ci/check_repo_guardrails.sh."""

from __future__ import annotations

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
    "AGENTS.md",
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

    def test_fails_when_guardrail_step_is_gated_by_code_output(self) -> None:
        job_markers = (
            ("core-and-mockgrid", 'echo "Docs-only pull request detected; skipping JVM Gradle checks."'),
            ("app-test-and-lint", 'echo "Docs-only pull request detected; skipping Android SDK and Gradle checks."'),
            ("app-build", 'echo "Docs-only pull request detected; skipping Android SDK and APK build."'),
        )
        for job_id, marker in job_markers:
            with self.subTest(job_id=job_id):
                fixture = self._create_repo_fixture()
                workflow_path = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    f"            {marker}\n"
                    '            echo "code=false" >> "$GITHUB_OUTPUT"\n'
                    "          else\n"
                    '            echo "code=true" >> "$GITHUB_OUTPUT"\n'
                    "          fi\n"
                    "\n"
                    "      - name: Verify repository guardrails\n"
                    "        run: |"
                )
                replacement = target.replace(
                    "      - name: Verify repository guardrails\n        run: |",
                    "      - name: Verify repository guardrails\n"
                    "        if: steps.changes.outputs.code == 'true'\n"
                    "        run: |",
                )
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"job {job_id}", result.stderr)
                self.assertIn('must not set an "if" condition', result.stderr)

    def test_fails_when_job_omits_guardrail_step(self) -> None:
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
        self.assertIn("job core-and-mockgrid", result.stderr)
        self.assertIn("must include an unconditional step running tools/ci/check_repo_guardrails.sh", result.stderr)


if __name__ == "__main__":
    unittest.main()
