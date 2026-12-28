#!/usr/bin/env python3
"""Contract tests for .github/workflows/codeql.yml,
.github/workflows/dependency-submission.yml, and docs/CI-DEFAULT-SETUP-CUTOVER.md.
"""

from __future__ import annotations

import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parents[2]
CODEQL_WF = REPO_ROOT / ".github" / "workflows" / "codeql.yml"
DEP_SUB_WF = REPO_ROOT / ".github" / "workflows" / "dependency-submission.yml"
CUTOVER_DOC = REPO_ROOT / "docs" / "CI-DEFAULT-SETUP-CUTOVER.md"
PINNED_ACTION_RE = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")


def _load_yaml(path: Path) -> dict:
    ruby_script = (
        'require "yaml"; require "json"; '
        'data = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
        'permitted_classes: [Symbol], aliases: true); '
        'puts JSON.generate(data)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, str(path)],
        capture_output=True,
        text=True,
        check=True,
    )
    parsed = json.loads(proc.stdout)
    assert isinstance(parsed, dict)
    return parsed


def _get_on_section(wf: dict) -> dict:
    # YAML 1.1 parsers (including Ruby Psych) may deserialize bare `on:` as boolean True ("true" in JSON).
    on_cfg = wf.get("on")
    if on_cfg is None:
        on_cfg = wf.get("true")
    assert isinstance(on_cfg, dict), f"Missing 'on' trigger block in workflow: {list(wf.keys())}"
    return on_cfg


class CodeQLAndDependencySubmissionWorkflowsTest(unittest.TestCase):
    def test_codeql_workflow_triggers_concurrency_permissions_and_buildless_mode(self) -> None:
        wf = _load_yaml(CODEQL_WF)
        on_cfg = _get_on_section(wf)

        self.assertNotIn("pull_request_target", on_cfg)
        # No push-to-main trigger (CI trim, Dec 27, 2026): PR scans cover
        # merged code and the weekly schedule re-scans main.
        self.assertNotIn("push", on_cfg)

        self.assertIn("pull_request", on_cfg)
        self.assertEqual(on_cfg["pull_request"].get("branches"), ["main"])
        self.assertIn("ready_for_review", on_cfg["pull_request"].get("types", []))
        self.assertTrue(on_cfg["pull_request"].get("paths"), "pull_request trigger must be path-filtered")

        self.assertIn("merge_group", on_cfg)
        self.assertIn("schedule", on_cfg)
        self.assertIn("workflow_dispatch", on_cfg)

        self.assertEqual(wf.get("permissions"), {"contents": "read"})

        concurrency = wf.get("concurrency") or {}
        self.assertTrue(str(concurrency.get("group") or "").strip())
        self.assertIs(concurrency.get("cancel-in-progress"), True)

        jobs = wf.get("jobs") or {}
        self.assertEqual(list(jobs.keys()), ["check-default-setup", "analyze"])

        precheck = jobs["check-default-setup"]
        precheck_if = str(precheck.get("if") or "")
        self.assertIn("!github.event.pull_request.draft", precheck_if)
        self.assertEqual(precheck.get("permissions"), {"actions": "read"})
        self.assertLessEqual(int(precheck.get("timeout-minutes") or 0), 10)
        precheck_steps = precheck.get("steps") or []
        self.assertEqual(len(precheck_steps), 1)
        precheck_step = precheck_steps[0]
        self.assertEqual(
            (precheck_step.get("env") or {}).get("GH_TOKEN"),
            "${{ github.token }}",
        )
        precheck_run = str(precheck_step.get("run") or "")
        self.assertNotIn("${{", precheck_run)
        self.assertIn("actions/workflows", precheck_run)
        self.assertIn("dynamic/github-code-scanning/codeql", precheck_run)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", precheck_run)

        analyze = jobs["analyze"]
        analyze_needs = analyze.get("needs")
        if isinstance(analyze_needs, str):
            analyze_needs_list = [analyze_needs]
        else:
            analyze_needs_list = list(analyze_needs or [])
        self.assertIn("check-default-setup", analyze_needs_list)
        job_if = str(analyze.get("if") or "")
        self.assertIn("!github.event.pull_request.draft", job_if)
        self.assertEqual(
            analyze.get("permissions"),
            {"actions": "read", "contents": "read", "security-events": "write"},
        )

        matrix_entries = ((analyze.get("strategy") or {}).get("matrix") or {}).get("include") or []
        languages = {entry["language"] for entry in matrix_entries}
        self.assertEqual(languages, {"java-kotlin", "python", "actions"})
        for entry in matrix_entries:
            self.assertEqual(entry.get("build-mode"), "none")

        for step in analyze.get("steps") or []:
            uses = str(step.get("uses") or "").strip()
            if uses and not uses.startswith("./"):
                self.assertRegex(uses, PINNED_ACTION_RE)
            self.assertFalse(
                uses.startswith("actions/setup-java@")
                and (step.get("with") or {}).get("cache") == "gradle",
                "codeql.yml must not enable setup-java Gradle caching",
            )

    def test_codeql_precheck_script_behavior_against_default_setup_states(self) -> None:
        wf = _load_yaml(CODEQL_WF)
        precheck_run = str(wf["jobs"]["check-default-setup"]["steps"][0]["run"])

        def _run_precheck(pages: list[dict]) -> tuple[subprocess.CompletedProcess[str], str]:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                payload_path = tmp_path / "workflows.json"
                payload_path.write_text(json.dumps(pages), encoding="utf-8")
                summary_path = tmp_path / "summary.md"

                fake_gh = tmp_path / "gh"
                fake_gh.write_text(
                    "#!/usr/bin/env bash\n"
                    "set -euo pipefail\n"
                    f"cat {json.dumps(str(payload_path))}\n",
                    encoding="utf-8",
                )
                fake_gh.chmod(fake_gh.stat().st_mode | stat.S_IXUSR)

                env = os.environ.copy()
                env["PATH"] = f"{tmp_path}:{env.get('PATH', '')}"
                env["GITHUB_REPOSITORY"] = "Kaleaon/Linkpoint-Android"
                env["GITHUB_STEP_SUMMARY"] = str(summary_path)
                proc = subprocess.run(
                    ["bash", "-c", precheck_run],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                summary = summary_path.read_text(encoding="utf-8") if summary_path.exists() else ""
                return proc, summary

        # Active dynamic/github-code-scanning/codeql on page 2 -> fail fast with remediation steps.
        active_proc, active_summary = _run_precheck(
            [
                {
                    "total_count": 2,
                    "workflows": [
                        {"id": 1, "path": ".github/workflows/ci.yml", "state": "active"}
                    ],
                },
                {
                    "total_count": 2,
                    "workflows": [
                        {
                            "id": 469392646,
                            "path": "dynamic/github-code-scanning/codeql",
                            "state": "active",
                        }
                    ],
                },
            ]
        )
        self.assertEqual(active_proc.returncode, 1)
        self.assertIn("::error::", active_proc.stdout)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", active_proc.stdout)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", active_summary)
        self.assertIn("code-scanning/default-setup", active_summary)

        # Disabled dynamic/github-code-scanning/codeql -> passes so analyze matrix runs.
        disabled_proc, disabled_summary = _run_precheck(
            [
                {
                    "total_count": 1,
                    "workflows": [
                        {
                            "id": 469392646,
                            "path": "dynamic/github-code-scanning/codeql",
                            "state": "disabled_manually",
                        }
                    ],
                }
            ]
        )
        self.assertEqual(disabled_proc.returncode, 0, msg=disabled_proc.stderr)
        self.assertEqual(disabled_summary, "")

        # Not found -> passes so analyze matrix runs.
        missing_proc, missing_summary = _run_precheck(
            [
                {
                    "total_count": 1,
                    "workflows": [
                        {"id": 1, "path": ".github/workflows/codeql.yml", "state": "active"}
                    ],
                }
            ]
        )
        self.assertEqual(missing_proc.returncode, 0, msg=missing_proc.stderr)
        self.assertEqual(missing_summary, "")

    def test_dependency_submission_workflow_triggers_concurrency_permissions_and_cache_safety(
        self,
    ) -> None:
        wf = _load_yaml(DEP_SUB_WF)
        on_cfg = _get_on_section(wf)

        self.assertNotIn("pull_request", on_cfg)
        self.assertNotIn("pull_request_target", on_cfg)
        self.assertIn("push", on_cfg)
        self.assertEqual(on_cfg["push"].get("branches"), ["main"])
        push_paths = on_cfg["push"].get("paths") or []
        self.assertIn("gradle/libs.versions.toml", push_paths)
        self.assertIn("build.gradle.kts", push_paths)
        self.assertIn("settings.gradle.kts", push_paths)

        self.assertIn("schedule", on_cfg)
        self.assertIn("workflow_dispatch", on_cfg)

        self.assertEqual(wf.get("permissions"), {"contents": "read"})

        concurrency = wf.get("concurrency") or {}
        self.assertTrue(str(concurrency.get("group") or "").strip())
        self.assertIs(concurrency.get("cancel-in-progress"), False)

        jobs = wf.get("jobs") or {}
        self.assertEqual(list(jobs.keys()), ["submit-gradle-dependencies"])
        job = jobs["submit-gradle-dependencies"]
        self.assertEqual(job.get("if"), "github.ref == 'refs/heads/main'")
        self.assertEqual(job.get("permissions"), {"contents": "write"})

        steps = job.get("steps") or []
        saw_sdk = False
        saw_dep_sub = False
        for step in steps:
            uses = str(step.get("uses") or "").strip()
            with_cfg = step.get("with") or {}
            if uses and not uses.startswith("./"):
                self.assertRegex(uses, PINNED_ACTION_RE)
            if uses == "./.github/actions/setup-android-sdk":
                saw_sdk = True
            if uses.startswith("actions/setup-java@"):
                self.assertNotIn(
                    "cache",
                    with_cfg,
                    "setup-java must not set cache: gradle (avoids *-temurin-gradle-* bloat)",
                )
            if uses.startswith("gradle/actions/dependency-submission@"):
                saw_dep_sub = True
                self.assertIs(with_cfg.get("cache-read-only"), True)
                self.assertEqual(
                    str(with_cfg.get("cache-disabled") or "").strip(),
                    "${{ github.ref != 'refs/heads/main' }}",
                )
                self.assertEqual(
                    with_cfg.get("gradle-home-cache-excludes"),
                    "caches/build-cache-1",
                )
                self.assertEqual(
                    with_cfg.get("dependency-graph"),
                    "generate-and-submit",
                )
                extra_args = str(with_cfg.get("additional-arguments") or "")
                self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", extra_args)
                self.assertIn("--no-configuration-cache", extra_args)

        self.assertTrue(saw_sdk, "dependency-submission.yml must use ./.github/actions/setup-android-sdk")
        self.assertTrue(saw_dep_sub, "dependency-submission.yml must invoke gradle/actions/dependency-submission")

    def test_cutover_runbook_documents_required_settings_and_drain_commands(self) -> None:
        self.assertTrue(CUTOVER_DOC.is_file(), f"Missing cutover runbook: {CUTOVER_DOC}")
        content = CUTOVER_DOC.read_text(encoding="utf-8")
        for required_snippet in (
            "dynamic/github-code-scanning/codeql",
            "dynamic/dependency-graph/auto-submission",
            "code-scanning/default-setup",
            "state=not-configured",
            "Automatic dependency submission",
            "actions/runs/",
            "prune_actions_caches.py",
            "7,168 MiB",
        ):
            self.assertIn(required_snippet, content)


if __name__ == "__main__":
    unittest.main()
