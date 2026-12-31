#!/usr/bin/env python3
"""Static workflow hygiene and behavioral tests for manual dispatch helper workflows.

Verifies across all files in ``.github/workflows/`` that:
1. No ``actions/upload-artifact`` step combines ``!cancelled()`` or ``always()``
   with ``if-no-files-found: error`` (which either publishes partial/stale
   deliverables on failure or causes a secondary missing-file upload error).
2. The manual dispatch helper workflows (``roborazzi-record.yml``,
   ``spotless-apply.yml``, ``benchmark-record.yml``) define ref-scoped
   cancellable ``concurrency`` groups, gate deliverable uploads on ``success()``,
   keep failure-only report uploads on ``if-no-files-found: ignore`` (and never
   upload ``app/src/test/snapshots/**`` on failure), and use accurate job IDs.
3. ``benchmark-record.yml`` exposes optional ``gradle_task`` and ``test_filter``
   inputs, validates the task allowlist and rejects option-like filters, passes them via
   step ``env``, and uploads only fresh run-specific regular JSON reports.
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
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"

_RUNS_ON_FAILURE_EXPR_RE = re.compile(r"(?:!\s*cancelled\s*\(\s*\)|always\s*\(\s*\))")
_DIRECT_INPUT_INTERPOLATION_RE = re.compile(r"\$\{\{\s*(?:github\.event\.)?inputs\.")


def _strip_gh_expr(expr: str) -> str:
    stripped = expr.strip()
    if stripped.startswith("${{") and stripped.endswith("}}"):
        return stripped[3:-2].strip()
    return stripped


def _load_workflows(paths: list[Path]) -> dict[str, dict]:
    if not paths:
        return {}
    ruby_script = (
        'require "yaml"; require "json"; '
        'out = {}; '
        'ARGV.each { |p| '
        '  out[p] = YAML.safe_load(File.read(p, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true) '
        '}; '
        'puts JSON.generate(out)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, *(str(p) for p in paths)],
        capture_output=True,
        text=True,
        check=True,
    )
    raw = json.loads(proc.stdout)
    return {Path(k).name: v for k, v in raw.items() if isinstance(v, dict)}


def _get_on_section(workflow: dict) -> dict:
    # YAML 1.1 parsers (including Ruby Psych) may parse unquoted `on:` as boolean true -> JSON key "true".
    on_section = workflow.get("on")
    if on_section is None:
        on_section = workflow.get("true")
    return on_section if isinstance(on_section, dict) else {}


def _find_unsafe_upload_artifact_steps(workflows: dict[str, dict]) -> list[str]:
    """Return descriptions of upload-artifact steps combining !cancelled()/always() with if-no-files-found: error."""
    violations: list[str] = []
    for filename, workflow in sorted(workflows.items()):
        jobs = workflow.get("jobs")
        if not isinstance(jobs, dict):
            continue
        for job_id, job in jobs.items():
            if not isinstance(job, dict):
                continue
            steps = job.get("steps")
            if not isinstance(steps, list):
                continue
            for idx, step in enumerate(steps):
                if not isinstance(step, dict):
                    continue
                uses = str(step.get("uses") or "").strip()
                if not uses.startswith("actions/upload-artifact@"):
                    continue
                step_with = step.get("with")
                if not isinstance(step_with, dict):
                    continue
                if_no_files = str(step_with.get("if-no-files-found") or "").strip().lower()
                if if_no_files != "error":
                    continue
                step_if = _strip_gh_expr(str(step.get("if") or ""))
                if _RUNS_ON_FAILURE_EXPR_RE.search(step_if):
                    step_name = str(step.get("name") or f"step[{idx}]")
                    violations.append(
                        f"{filename}:{job_id}:{step_name} combines if={step.get('if')!r} "
                        f"with if-no-files-found: error"
                    )
    return violations


class DispatchHelperWorkflowContractsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        workflow_paths = sorted(WORKFLOWS_DIR.glob("*.yml"))
        cls.workflows = _load_workflows(workflow_paths)

    def test_no_workflow_combines_non_cancelled_or_always_upload_with_error_on_missing_files(self) -> None:
        violations = _find_unsafe_upload_artifact_steps(self.workflows)
        self.assertEqual(
            violations,
            [],
            "Found actions/upload-artifact steps combining !cancelled() or always() "
            "with if-no-files-found: error:\n" + "\n".join(violations),
        )

    def test_upload_artifact_guardrail_detector_flags_anti_patterns_and_allows_safe_patterns(self) -> None:
        synthetic = {
            "bad.yml": {
                "jobs": {
                    "job1": {
                        "steps": [
                            {
                                "name": "Bad !cancelled upload",
                                "if": "${{ !cancelled() }}",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "a", "path": "x", "if-no-files-found": "error"},
                            },
                            {
                                "name": "Bad always upload",
                                "if": "always()",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "b", "path": "x", "if-no-files-found": "error"},
                            },
                            {
                                "name": "Bad always and !cancelled upload",
                                "if": "always() && !cancelled()",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "c", "path": "x", "if-no-files-found": "error"},
                            },
                        ]
                    }
                }
            },
            "good.yml": {
                "jobs": {
                    "job1": {
                        "steps": [
                            {
                                "name": "Good success upload",
                                "if": "success()",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "d", "path": "x", "if-no-files-found": "error"},
                            },
                            {
                                "name": "Good implicit success upload",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "e", "path": "x", "if-no-files-found": "error"},
                            },
                            {
                                "name": "Good !cancelled ignore upload",
                                "if": "${{ !cancelled() }}",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "f", "path": "x", "if-no-files-found": "ignore"},
                            },
                            {
                                "name": "Good failure ignore upload",
                                "if": "failure()",
                                "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
                                "with": {"name": "g", "path": "x", "if-no-files-found": "ignore"},
                            },
                        ]
                    }
                }
            },
        }
        violations = _find_unsafe_upload_artifact_steps(synthetic)
        self.assertEqual(len(violations), 3)
        self.assertTrue(any("Bad !cancelled upload" in v for v in violations))
        self.assertTrue(any("Bad always upload" in v for v in violations))
        self.assertTrue(any("Bad always and !cancelled upload" in v for v in violations))

    def test_manual_dispatch_helpers_have_ref_scoped_concurrency_and_expected_jobs(self) -> None:
        expected = {
            "roborazzi-record.yml": "record",
            "spotless-apply.yml": "apply",
            "benchmark-record.yml": "record-benchmark",
        }
        for filename, expected_job_id in expected.items():
            with self.subTest(workflow=filename):
                wf = self.workflows[filename]
                concurrency = wf.get("concurrency")
                self.assertIsInstance(concurrency, dict, f"{filename} must define top-level concurrency")
                group = str(concurrency.get("group") or "")
                self.assertIn(
                    "${{ github.ref }}",
                    group,
                    f"{filename} concurrency.group must be keyed on ${{{{ github.ref }}}}",
                )
                self.assertIs(
                    concurrency.get("cancel-in-progress"),
                    True,
                    f"{filename} concurrency.cancel-in-progress must be true",
                )

                jobs = wf.get("jobs") or {}
                self.assertIn(expected_job_id, jobs, f"{filename} must define job '{expected_job_id}'")
                self.assertEqual(list(jobs.keys()), [expected_job_id])

    def test_manual_dispatch_helpers_gate_deliverable_uploads_on_success(self) -> None:
        primary_steps = {
            "roborazzi-record.yml": ("record", "Upload recorded snapshots", "app-roborazzi-recorded-${{ github.run_attempt }}"),
            "spotless-apply.yml": ("apply", "Upload Spotless patch", "spotless-patch-${{ github.run_attempt }}"),
            "benchmark-record.yml": ("record-benchmark", "Upload benchmark reports", "benchmark-reports-${{ github.run_attempt }}"),
        }
        for filename, (job_id, step_name, artifact_name) in primary_steps.items():
            with self.subTest(workflow=filename):
                steps = self.workflows[filename]["jobs"][job_id]["steps"]
                upload_steps = [
                    step for step in steps if str(step.get("uses") or "").startswith("actions/upload-artifact@")
                ]
                primary = [step for step in upload_steps if step.get("name") == step_name]
                self.assertEqual(len(primary), 1, f"{filename} must have primary upload step '{step_name}'")
                step = primary[0]
                self.assertEqual(_strip_gh_expr(str(step.get("if") or "")), "success()")
                self.assertEqual(step["with"]["name"], artifact_name)
                self.assertEqual(step["with"]["if-no-files-found"], "error")

                # Any failure upload steps must use if: failure() and if-no-files-found: ignore.
                for other in upload_steps:
                    if other is step:
                        continue
                    self.assertEqual(_strip_gh_expr(str(other.get("if") or "")), "failure()")
                    self.assertEqual(other["with"]["if-no-files-found"], "ignore")
                    if filename == "roborazzi-record.yml":
                        self.assertNotIn(
                            "app/src/test/snapshots",
                            str(other["with"].get("path") or ""),
                            "roborazzi-record.yml must never upload tracked snapshots on failure",
                        )

    def test_app_test_shard_timings_refresh_gates_uploads_on_success(self) -> None:
        wf = self.workflows["app-test-shard-timings-refresh.yml"]
        merge_job = wf["jobs"]["merge-shard-timings"]
        merge_job_if = _strip_gh_expr(str(merge_job.get("if") or ""))
        self.assertIn("!cancelled()", merge_job_if)
        self.assertIn("needs.run-app-unit-test-shards.result == 'success'", merge_job_if)
        self.assertIn("needs.run-app-unit-test-shards.result == 'failure'", merge_job_if)

        expected_uploads = {
            "run-app-unit-test-shards": (
                "Upload shard JUnit XML reports",
                "app-test-shard-timings-xml-shard-${{ matrix.shard_index }}-${{ github.run_attempt }}",
            ),
            "merge-shard-timings": (
                "Upload candidate app test shard timings manifest",
                "app-test-shard-timings-candidate-${{ github.run_attempt }}",
            ),
        }
        for job_id, (step_name, artifact_name) in expected_uploads.items():
            with self.subTest(job=job_id, step=step_name):
                steps = wf["jobs"][job_id]["steps"]
                upload_steps = [
                    step for step in steps if str(step.get("uses") or "").startswith("actions/upload-artifact@")
                ]
                self.assertEqual(
                    len(upload_steps),
                    1,
                    f"app-test-shard-timings-refresh.yml:{job_id} must define exactly one upload-artifact step",
                )
                step = upload_steps[0]
                self.assertEqual(step.get("name"), step_name)
                step_if = _strip_gh_expr(str(step.get("if") or ""))
                if job_id == "run-app-unit-test-shards":
                    self.assertIn(
                        "!cancelled()",
                        step_if,
                        f"{job_id}:{step_name} must require !cancelled(), got {step.get('if')!r}",
                    )
                    self.assertIn(
                        "steps.app-unit-tests.outcome != 'skipped'",
                        step_if,
                        f"{job_id}:{step_name} must require app-unit-tests not skipped, got {step.get('if')!r}",
                    )
                    self.assertIn(
                        "steps.publish-shard-junit.outputs.has_junit_xml == 'true'",
                        step_if,
                        f"{job_id}:{step_name} must gate upload on JUnit XML presence, got {step.get('if')!r}",
                    )
                    self.assertNotIn(
                        "steps.app-unit-tests.outcome == 'success'",
                        step_if,
                        f"{job_id}:{step_name} must not require full shard green pass, got {step.get('if')!r}",
                    )
                    self.assertEqual(step["with"]["if-no-files-found"], "ignore")
                else:
                    self.assertIsNone(
                        _RUNS_ON_FAILURE_EXPR_RE.search(step_if),
                        f"{job_id}:{step_name} must not use !cancelled() or always(), got {step.get('if')!r}",
                    )
                    self.assertNotIn(
                        "failure()",
                        step_if,
                        f"{job_id}:{step_name} must not run on failure(), got {step.get('if')!r}",
                    )
                    self.assertIn(
                        step_if,
                        ("", "success()"),
                        f"{job_id}:{step_name} must rely on implicit or explicit success(), got {step.get('if')!r}",
                    )
                    self.assertEqual(step["with"]["if-no-files-found"], "error")
                self.assertEqual(step["with"]["name"], artifact_name)

    def test_benchmark_record_inputs_and_safe_env_passing(self) -> None:
        wf = self.workflows["benchmark-record.yml"]
        jobs = wf["jobs"]
        self.assertNotIn("apply", jobs)
        self.assertIn("record-benchmark", jobs)

        on_section = _get_on_section(wf)
        dispatch = on_section.get("workflow_dispatch")
        self.assertIsInstance(dispatch, dict, "benchmark-record.yml must configure workflow_dispatch inputs")
        inputs = dispatch.get("inputs")
        self.assertIsInstance(inputs, dict)

        gradle_task = inputs.get("gradle_task")
        self.assertIsInstance(gradle_task, dict)
        self.assertIs(gradle_task.get("required"), False)
        self.assertEqual(gradle_task.get("default"), ":app:benchmarkTest")
        self.assertEqual(gradle_task.get("type"), "choice")
        self.assertEqual(
            set(gradle_task.get("options", [])),
            {":app:benchmarkTest", ":core:benchmarkTest", ":world:benchmarkTest", ":viewer-data:benchmarkTest", ":media-audio:benchmarkTest"},
        )

        test_filter = inputs.get("test_filter")
        self.assertIsInstance(test_filter, dict)
        self.assertIs(test_filter.get("required"), False)
        self.assertEqual(test_filter.get("default"), "*ChatTailScanDeltaBenchmarkTest")
        self.assertEqual(test_filter.get("type"), "string")

        run_steps = [
            step for step in jobs["record-benchmark"]["steps"] if isinstance(step.get("run"), str)
        ]
        self.assertEqual(len(run_steps), 1)
        run_step = run_steps[0]
        self.assertEqual(run_step.get("id"), "benchmark")
        primary_upload = next(step for step in jobs["record-benchmark"]["steps"] if step.get("name") == "Upload benchmark reports")
        self.assertEqual(primary_upload["with"]["path"], "${{ steps.benchmark.outputs.report_dir }}/**/*.json")
        self.assertEqual(wf.get("permissions"), {"contents": "read"})
        step_env = run_step.get("env") or {}
        self.assertEqual(step_env.get("BENCHMARK_GRADLE_TASK"), "${{ inputs.gradle_task }}")
        self.assertEqual(step_env.get("BENCHMARK_TEST_FILTER"), "${{ inputs.test_filter }}")
        self.assertIsNone(
            _DIRECT_INPUT_INTERPOLATION_RE.search(run_step["run"]),
            "benchmark-record.yml must not interpolate workflow_dispatch inputs directly inside run:",
        )

    def test_benchmark_record_run_script_behavior(self) -> None:
        wf = self.workflows["benchmark-record.yml"]
        run_step = next(
            step for step in wf["jobs"]["record-benchmark"]["steps"] if isinstance(step.get("run"), str)
        )
        script = run_step["run"]

        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            args_log = tmp / "gradlew_args.json"
            # A real local repository exercises the diagnostic baseline immutability guard.
            subprocess.run(["git", "init", "-q"], cwd=tmp, check=True)
            subprocess.run(["git", "config", "user.name", "Synthetic benchmark test"], cwd=tmp, check=True)
            subprocess.run(["git", "config", "user.email", "benchmark-test@example.invalid"], cwd=tmp, check=True)
            baseline = tmp / "tools/ci/benchmark_baseline.json"
            baseline.parent.mkdir(parents=True)
            baseline.write_text("{\"baseline\": 1}\n", encoding="utf-8")
            subprocess.run(["git", "add", "tools/ci/benchmark_baseline.json"], cwd=tmp, check=True)
            subprocess.run(["git", "commit", "-qm", "Synthetic baseline"], cwd=tmp, check=True)
            baseline_commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=tmp, text=True).strip()
            # Create a dummy file matching *ChatTailScanDeltaBenchmarkTest to verify no shell glob expansion.
            (tmp / "FakeChatTailScanDeltaBenchmarkTest").write_text("glob-trap\n", encoding="utf-8")

            fake_gradlew = tmp / "gradlew"
            fake_gradlew.write_text(
                "#!/usr/bin/env python3\n"
                "import json, os, subprocess, sys\n"
                "from pathlib import Path\n"
                "Path(os.environ['ARGS_LOG']).write_text(json.dumps(sys.argv[1:]), encoding='utf-8')\n"
                "dest = Path(next(arg.split('=', 1)[1] for arg in sys.argv[1:] if arg.startswith('-Plinkpoint.benchmark.reportDir=')))\n"
                "mode = os.environ.get('REPORT_MODE', 'fresh')\n"
                "if mode in ('fresh', 'stage-baseline', 'commit-baseline'): (dest / 'fresh.json').write_text('{}')\n"
                "if mode == 'symlink': (dest / 'bad.json').symlink_to(Path(os.environ['ARGS_LOG']))\n"
                "if mode in ('stage-baseline', 'commit-baseline'):\n"
                "    baseline = Path('tools/ci/benchmark_baseline.json')\n"
                "    baseline.write_text('{\"baseline\": 2}\\n')\n"
                "    subprocess.run(['git', 'add', str(baseline)], check=True)\n"
                "    if mode == 'commit-baseline': subprocess.run(['git', 'commit', '-qm', 'Unexpected mutation'], check=True)\n",
                encoding="utf-8",
            )
            fake_gradlew.chmod(fake_gradlew.stat().st_mode | stat.S_IXUSR)

            runner_temp = tmp / "runner"
            runner_temp.mkdir()
            output_file = tmp / "github-output"

            def run_with_env(gradle_task: str, test_filter: str, *, expected: int = 0, report_mode: str = "fresh") -> list[str]:
                args_log.unlink(missing_ok=True)
                output_file.unlink(missing_ok=True)
                env = dict(os.environ)
                env["ARGS_LOG"] = str(args_log)
                env["BENCHMARK_GRADLE_TASK"] = gradle_task
                env["BENCHMARK_TEST_FILTER"] = test_filter
                env["RUNNER_TEMP"] = str(runner_temp)
                env["GITHUB_OUTPUT"] = str(output_file)
                env["REPORT_MODE"] = report_mode
                proc = subprocess.run(
                    ["bash", "-c", script],
                    cwd=str(tmp),
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(
                    proc.returncode,
                    expected,
                    f"Script result: stdout={proc.stdout!r} stderr={proc.stderr!r}",
                )
                if expected != 0:
                    self.assertFalse(output_file.exists(), "Failed runs must not expose a deliverable")
                    if expected == 2:
                        self.assertFalse(args_log.exists(), "Invalid input must not invoke Gradle")
                    return []
                actual_args = json.loads(args_log.read_text(encoding="utf-8"))
                report_arg = next(a for a in actual_args if a.startswith("-Plinkpoint.benchmark.reportDir="))
                report_dir = Path(report_arg.split("=", 1)[1])
                self.assertEqual(report_dir.parent, runner_temp)
                self.assertTrue((report_dir / "fresh.json").is_file())
                self.assertEqual(output_file.read_text(encoding="utf-8"), f"report_dir={report_dir}\n")
                return actual_args

            # 1. Default inputs preserve existing command and do not glob-expand test_filter.
            default_args = run_with_env(":app:benchmarkTest", "*ChatTailScanDeltaBenchmarkTest")
            self.assertEqual(
                default_args[:4],
                [
                    "--init-script",
                    "tools/ci/gradle-cache-retention.init.gradle.kts",
                    ":app:benchmarkTest",
                    "--tests",
                ],
            )
            self.assertEqual(default_args[4], "*ChatTailScanDeltaBenchmarkTest")

            # 2. Empty or whitespace-only test_filter omits --tests cleanly.
            for empty_filter in ("", "   "):
                no_filter_args = run_with_env(":core:benchmarkTest", empty_filter)
                self.assertIn(":core:benchmarkTest", no_filter_args)
                self.assertNotIn("--tests", no_filter_args)

            # 3. Empty gradle_task falls back to :app:benchmarkTest.
            fallback_args = run_with_env("", "")
            self.assertIn(":app:benchmarkTest", fallback_args)
            self.assertNotIn("--tests", fallback_args)

            # 4. Shell metacharacters are passed literally without command execution.
            marker = tmp / "injected"
            injected_args = run_with_env(
                ":app:benchmarkTest",
                f"$(touch {marker}); echo pwned",
            )
            self.assertFalse(marker.exists(), "Shell metacharacters in test_filter must not execute")
            self.assertIn(f"$(touch {marker}); echo pwned", injected_args)


            # 5. Quoted strings still act as Gradle options/tasks without a runtime allowlist.
            for invalid in ("--version", "--dependency-verification=off", "help", ":app:assembleRelease", ":core:benchmarkTest --offline"):
                with self.subTest(invalid=invalid):
                    run_with_env(invalid, "", expected=2)
            for invalid_filter in ("--scan", "-x"):
                with self.subTest(invalid_filter=invalid_filter):
                    run_with_env(":app:benchmarkTest", invalid_filter, expected=2)

            # 6. Old checkout reports cannot satisfy a fresh benchmark deliverable.
            stale = tmp / "app/build/reports/benchmarks/stale.json"
            stale.parent.mkdir(parents=True)
            stale.write_text("{}", encoding="utf-8")
            run_with_env(":app:benchmarkTest", "", expected=1, report_mode="none")
            run_with_env(":app:benchmarkTest", "", expected=1, report_mode="symlink")
            self.assertTrue(stale.is_file(), "Do not need to delete unrelated checkout files")

            # 7. Even a fresh diagnostic report cannot be exposed if Gradle stages or commits
            # a baseline edit. Compare to the pre-run checkout, not merely working tree vs index.
            for mutation in ("stage-baseline", "commit-baseline"):
                with self.subTest(mutation=mutation):
                    run_with_env(":app:benchmarkTest", "", expected=1, report_mode=mutation)
                    subprocess.run(["git", "reset", "--hard", baseline_commit], cwd=tmp, check=True, capture_output=True)
                    self.assertEqual(baseline.read_text(encoding="utf-8"), "{\"baseline\": 1}\n")


if __name__ == "__main__":
    unittest.main()
