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
        pr_types = on_cfg["pull_request"].get("types", [])
        self.assertIn("ready_for_review", pr_types)
        self.assertIn("closed", pr_types)
        self.assertTrue(on_cfg["pull_request"].get("paths"), "pull_request trigger must be path-filtered")

        self.assertIn("merge_group", on_cfg)
        self.assertIn("schedule", on_cfg)
        self.assertIn("workflow_dispatch", on_cfg)
        dispatch_inputs = (on_cfg.get("workflow_dispatch") or {}).get("inputs") or {}
        self.assertIn("verify_post_cutover", dispatch_inputs)
        self.assertEqual(dispatch_inputs["verify_post_cutover"].get("type"), "boolean")
        self.assertIs(dispatch_inputs["verify_post_cutover"].get("default"), False)

        self.assertEqual(wf.get("permissions"), {"contents": "read"})

        concurrency = wf.get("concurrency") or {}
        self.assertTrue(str(concurrency.get("group") or "").strip())
        self.assertIs(concurrency.get("cancel-in-progress"), True)

        jobs = wf.get("jobs") or {}
        self.assertEqual(list(jobs.keys()), ["check-default-setup", "analyze"])

        precheck = jobs["check-default-setup"]
        precheck_if = str(precheck.get("if") or "")
        self.assertIn("!github.event.pull_request.draft", precheck_if)
        self.assertIn("github.event.action != 'closed'", precheck_if)
        self.assertIn("vars.CODEQL_ADVANCED_ENABLED == 'true'", precheck_if)
        self.assertIn("github.event_name == 'workflow_dispatch'", precheck_if)
        self.assertEqual(precheck.get("permissions"), {"actions": "read", "security-events": "read"})
        self.assertLessEqual(int(precheck.get("timeout-minutes") or 0), 10)
        precheck_steps = precheck.get("steps") or []
        self.assertEqual(len(precheck_steps), 1)
        precheck_step = precheck_steps[0]
        precheck_env = precheck_step.get("env") or {}
        self.assertEqual(precheck_env.get("GH_TOKEN"), "${{ github.token }}")
        self.assertIn("VERIFY_POST_CUTOVER", precheck_env)
        precheck_run = str(precheck_step.get("run") or "")
        self.assertNotIn("${{", precheck_run)
        self.assertIn("actions/workflows", precheck_run)
        self.assertIn("dynamic/github-code-scanning/codeql", precheck_run)
        self.assertIn("code-scanning/default-setup", precheck_run)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", precheck_run)
        self.assertIn("VERIFY_POST_CUTOVER", precheck_run)
        self.assertIn("actions/cache/usage", precheck_run)
        self.assertIn("dependency-submission.yml", precheck_run)

        analyze = jobs["analyze"]
        analyze_needs = analyze.get("needs")
        if isinstance(analyze_needs, str):
            analyze_needs_list = [analyze_needs]
        else:
            analyze_needs_list = list(analyze_needs or [])
        self.assertIn("check-default-setup", analyze_needs_list)
        job_if = str(analyze.get("if") or "")
        self.assertIn("!github.event.pull_request.draft", job_if)
        self.assertIn("github.event.action != 'closed'", job_if)
        self.assertIn("vars.CODEQL_ADVANCED_ENABLED == 'true'", job_if)
        self.assertIn("github.event_name == 'workflow_dispatch'", job_if)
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

        def _run_precheck(pages: list[dict], default_state: str = "not-configured") -> tuple[subprocess.CompletedProcess[str], str]:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                payload_path = tmp_path / "workflows.json"
                payload_path.write_text(json.dumps(pages), encoding="utf-8")
                summary_path = tmp_path / "summary.md"

                fake_gh = tmp_path / "gh"
                fake_gh.write_text(
                    "#!/usr/bin/env python3\n"
                    "import json, sys\n"
                    "endpoint = sys.argv[-1]\n"
                    "if endpoint.endswith('code-scanning/default-setup'):\n"
                    f"    sys.exit(1) if {default_state!r} == '__fail__' else print(json.dumps({{'state': {default_state!r}}}))\n"
                    "else:\n"
                    f"    print(open({str(payload_path)!r}, encoding='utf-8').read())\n",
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

        # Default Setup configured (API state) -> fail fast with remediation steps,
        # even though the dynamic listing is also present on page 2.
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
            ],
            default_state="configured",
        )
        self.assertEqual(active_proc.returncode, 1)
        self.assertIn("::error::", active_proc.stdout)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", active_proc.stdout)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", active_summary)
        self.assertIn("code-scanning/default-setup", active_summary)

        # Regression (live 2027-01-01): Default Setup not-configured via API but
        # the dynamic/github-code-scanning/codeql listing still reads `active`
        # -> passes; the listing alone must not block Advanced Setup.
        residual_proc, residual_summary = _run_precheck(
            [
                {
                    "total_count": 1,
                    "workflows": [
                        {
                            "id": 469392646,
                            "path": "dynamic/github-code-scanning/codeql",
                            "state": "active",
                        }
                    ],
                }
            ],
            default_state="not-configured",
        )
        self.assertEqual(residual_proc.returncode, 0, msg=residual_proc.stderr)
        self.assertEqual(residual_summary, "")

        # Default-setup API unreadable with GITHUB_TOKEN (live run
        # 53177609550) -> warns and passes normal scans; SARIF upload is
        # the real gate if Default Setup is ever re-enabled.
        unknown_proc, unknown_summary = _run_precheck(
            [
                {
                    "total_count": 1,
                    "workflows": [
                        {
                            "id": 469392646,
                            "path": "dynamic/github-code-scanning/codeql",
                            "state": "active",
                        }
                    ],
                }
            ],
            default_state="__fail__",
        )
        self.assertEqual(unknown_proc.returncode, 0, msg=unknown_proc.stderr)
        self.assertIn("::warning::", unknown_proc.stdout)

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

    def test_codeql_post_cutover_verification_check_enforces_all_four_criteria(self) -> None:
        wf = _load_yaml(CODEQL_WF)
        precheck_run = str(wf["jobs"]["check-default-setup"]["steps"][0]["run"])

        fake_gh_router = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

fixtures = json.loads(Path(os.environ["FAKE_GH_FIXTURES"]).read_text(encoding="utf-8"))
endpoint = sys.argv[-1]
if endpoint.endswith("/code-scanning/default-setup"):
    if fixtures["default_setup"].get("state") == "__fail__":
        sys.exit(1)
    print(json.dumps(fixtures["default_setup"]))
elif "/actions/workflows?" in endpoint:
    print(json.dumps(fixtures["workflows"]))
elif "/actions/runs?status=queued" in endpoint:
    print(json.dumps(fixtures["queued_runs"]))
elif "/actions/runs?status=in_progress" in endpoint:
    print(json.dumps(fixtures["in_progress_runs"]))
elif "/actions/cache/usage" in endpoint:
    print(json.dumps(fixtures["cache_usage"]))
elif "/actions/workflows/codeql.yml/runs" in endpoint:
    print(json.dumps(fixtures["codeql_smoke"]))
elif "/actions/workflows/dependency-submission.yml/runs" in endpoint:
    print(json.dumps(fixtures["dep_sub_smoke"]))
else:
    sys.stderr.write(f"unexpected endpoint: {endpoint}\\n")
    sys.exit(1)
"""

        def _base_fixtures() -> dict:
            return {
                "default_setup": {"state": "__fail__"},  # unreadable with GITHUB_TOKEN, as live
                "workflows": [
                    {
                        "workflows": [
                            {"id": 1, "path": ".github/workflows/codeql.yml", "state": "active"},
                            {"id": 2, "path": "dynamic/github-code-scanning/codeql", "state": "active"},
                            {"id": 3, "path": "dynamic/dependency-graph/auto-submission", "state": "active"},
                        ]
                    }
                ],
                "queued_runs": [{"workflow_runs": [{"id": 10, "path": ".github/workflows/ci.yml"}]}],
                "in_progress_runs": [{"workflow_runs": [{"id": 11, "path": ".github/workflows/ci.yml"}]}],
                "cache_usage": {"active_caches_count": 8, "active_caches_size_in_bytes": 4096 * 1024 * 1024},
                "codeql_smoke": {"workflow_runs": [{"id": 20, "conclusion": "success"}]},
                "dep_sub_smoke": {"workflow_runs": [{"id": 21, "conclusion": "success"}]},
            }

        def _run_verify(fixtures: dict) -> tuple[subprocess.CompletedProcess[str], str]:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                fixtures_path = tmp_path / "fixtures.json"
                fixtures_path.write_text(json.dumps(fixtures), encoding="utf-8")
                summary_path = tmp_path / "summary.md"

                fake_gh = tmp_path / "gh"
                fake_gh.write_text(fake_gh_router, encoding="utf-8")
                fake_gh.chmod(fake_gh.stat().st_mode | stat.S_IXUSR)

                env = os.environ.copy()
                env["PATH"] = f"{tmp_path}:{env.get('PATH', '')}"
                env["GITHUB_REPOSITORY"] = "Kaleaon/Linkpoint-Android"
                env["GITHUB_STEP_SUMMARY"] = str(summary_path)
                env["FAKE_GH_FIXTURES"] = str(fixtures_path)
                env["VERIFY_POST_CUTOVER"] = "true"
                proc = subprocess.run(
                    ["bash", "-c", precheck_run],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                summary = summary_path.read_text(encoding="utf-8") if summary_path.exists() else ""
                return proc, summary

        # 1. All 4 criteria met -> exit 0 and PASS table in summary.
        ok_proc, ok_summary = _run_verify(_base_fixtures())
        self.assertEqual(ok_proc.returncode, 0, msg=ok_proc.stdout + ok_proc.stderr)
        self.assertIn("Post-cutover verification passed", ok_proc.stdout)
        self.assertIn("## Post-Cutover Verification Check", ok_summary)
        self.assertNotIn("FAIL", ok_summary)

        # 2. Default Setup still configured (API state) -> fail. Residual
        # `active` dynamic/* listings alone (base fixtures) do not fail.
        f_wf = _base_fixtures()
        f_wf["default_setup"] = {"state": "configured"}
        wf_proc, wf_summary = _run_verify(f_wf)
        self.assertEqual(wf_proc.returncode, 1)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", wf_summary)

        # 3. Non-zero queued or in-progress dynamic/* run -> fail.
        f_runs = _base_fixtures()
        f_runs["in_progress_runs"] = [
            {"workflow_runs": [{"id": 99, "path": "dynamic/dependency-graph/auto-submission"}]}
        ]
        runs_proc, runs_summary = _run_verify(f_runs)
        self.assertEqual(runs_proc.returncode, 1)
        self.assertIn("FAIL (0 queued, 1 in_progress)", runs_summary)

        # 4. Cache usage >= 7,168 MiB -> fail.
        f_cache = _base_fixtures()
        f_cache["cache_usage"] = {"active_caches_count": 21, "active_caches_size_in_bytes": 7168 * 1024 * 1024}
        cache_proc, cache_summary = _run_verify(f_cache)
        self.assertEqual(cache_proc.returncode, 1)
        self.assertIn("FAIL (7168 MiB >= 7,168 MiB)", cache_summary)

        # 5. Missing or failed dependency-submission.yml smoke run -> fail.
        f_smoke = _base_fixtures()
        f_smoke["dep_sub_smoke"] = {"workflow_runs": [{"id": 21, "conclusion": "failure"}]}
        smoke_proc, smoke_summary = _run_verify(f_smoke)
        self.assertEqual(smoke_proc.returncode, 1)
        self.assertIn("dependency-submission.yml=failure", smoke_summary)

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
            "include_in_progress",
            "verify_post_cutover",
            "CODEQL_ADVANCED_ENABLED",
            "AUTO_DRAIN_DYNAMIC_RUNS",
            "STRICT_LEGACY_DRIFT_CHECK",
            "prune_actions_caches.py",
            "7,168 MiB",
        ):
            self.assertIn(required_snippet, content)


if __name__ == "__main__":
    unittest.main()

