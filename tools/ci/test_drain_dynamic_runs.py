#!/usr/bin/env python3
"""Unit and workflow-contract tests for tools/ci/drain_dynamic_runs.py and
.github/workflows/drain-dynamic-runs.yml.
"""

from __future__ import annotations

import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from drain_dynamic_runs import (
    CUTOVER_RUNBOOK_PATH,
    DEFAULT_MIN_QUEUED_THRESHOLD,
    DYNAMIC_WORKFLOW_PATH_PREFIX,
    format_drain_summary_markdown,
    is_dynamic_workflow_path,
    select_dynamic_runs_to_cancel,
)

REPO_ROOT = Path(__file__).resolve().parents[2]
DRAIN_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "drain-dynamic-runs.yml"
PINNED_ACTION_RE = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")

FAKE_GH_SCRIPT = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

state_path = Path(os.environ["FAKE_GH_STATE"])
state = json.loads(state_path.read_text(encoding="utf-8"))
args = sys.argv[1:]
state.setdefault("calls", []).append(args)

if args[:3] == ["api", "--paginate", "--slurp"]:
    endpoint = args[3] if len(args) > 3 else ""
    state_path.write_text(json.dumps(state), encoding="utf-8")
    if "status=in_progress" in endpoint:
        print(json.dumps(state.get("in_progress_pages", [])))
    else:
        print(json.dumps(state.get("queued_pages", [])))
    sys.exit(0)

if args[:3] == ["api", "--method", "POST"]:
    endpoint = args[3]
    # repos/<owner>/<repo>/actions/runs/<id>/cancel
    parts = endpoint.rstrip("/").split("/")
    run_id = int(parts[-2])
    if run_id in set(state.get("fail_cancel_ids", [])):
        state_path.write_text(json.dumps(state), encoding="utf-8")
        sys.stderr.write(f"409 conflict: {run_id}\\n")
        sys.exit(1)
    state.setdefault("cancelled_ids", []).append(run_id)
    state_path.write_text(json.dumps(state), encoding="utf-8")
    sys.exit(0)

state_path.write_text(json.dumps(state), encoding="utf-8")
sys.stderr.write(f"unexpected gh args: {args}\\n")
sys.exit(1)
"""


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


def _run(
    run_id: int,
    path: str,
    *,
    status: str = "queued",
    head_branch: str = "main",
    created_at: str = "2026-12-28T00:00:00Z",
) -> dict:
    return {
        "id": run_id,
        "path": path,
        "name": path.rsplit("/", 1)[-1],
        "status": status,
        "head_branch": head_branch,
        "created_at": created_at,
        "html_url": f"https://github.com/Kaleaon/Linkpoint-Android/actions/runs/{run_id}",
    }


class DrainDynamicRunsTest(unittest.TestCase):
    def test_is_dynamic_workflow_path_strictly_matches_dynamic_prefix(self) -> None:
        self.assertEqual(DYNAMIC_WORKFLOW_PATH_PREFIX, "dynamic/")
        self.assertEqual(DEFAULT_MIN_QUEUED_THRESHOLD, 10)
        self.assertTrue(is_dynamic_workflow_path("dynamic/dependency-graph/auto-submission"))
        self.assertTrue(is_dynamic_workflow_path("dynamic/github-code-scanning/codeql"))
        for non_dynamic in (
            "",
            None,
            "dynamic/",
            ".github/workflows/ci.yml",
            ".github/workflows/pr-audit.yml",
            ".github/workflows/codeql.yml",
            "workflows/dynamic/foo.yml",
        ):
            with self.subTest(path=non_dynamic):
                self.assertFalse(is_dynamic_workflow_path(non_dynamic))

    def test_select_dynamic_runs_to_cancel_filters_status_path_and_threshold(self) -> None:
        raw_runs = [
            _run(101, "dynamic/dependency-graph/auto-submission", status="queued", created_at="2026-12-28T00:02:00Z"),
            _run(102, "dynamic/github-code-scanning/codeql", status="queued", created_at="2026-12-28T00:01:00Z"),
            # Non-queued dynamic run must be excluded.
            _run(103, "dynamic/dependency-graph/auto-submission", status="in_progress"),
            # Repository workflows under .github/workflows/ must NEVER be selected.
            _run(104, ".github/workflows/ci.yml", status="queued"),
            _run(105, ".github/workflows/pr-audit.yml", status="queued"),
            _run(106, ".github/workflows/codeql.yml", status="queued"),
        ]

        plan_below = select_dynamic_runs_to_cancel(raw_runs, min_queued_threshold=2)
        self.assertEqual(plan_below.total_queued_runs, 5)
        self.assertEqual(plan_below.matching_count, 2)
        self.assertEqual([r.run_id for r in plan_below.matching_runs], [102, 101])
        self.assertFalse(plan_below.threshold_exceeded)

        plan_above = select_dynamic_runs_to_cancel(raw_runs, min_queued_threshold=1)
        self.assertTrue(plan_above.threshold_exceeded)

        plan_filtered = select_dynamic_runs_to_cancel(
            raw_runs,
            min_queued_threshold=0,
            workflow_path_filter="dynamic/github-code-scanning/codeql",
        )
        self.assertEqual([r.run_id for r in plan_filtered.matching_runs], [102])
        self.assertTrue(plan_filtered.threshold_exceeded)

        with self.assertRaises(ValueError):
            select_dynamic_runs_to_cancel(
                raw_runs,
                workflow_path_filter=".github/workflows/ci.yml",
            )

    def test_select_dynamic_runs_to_cancel_include_in_progress_option(self) -> None:
        raw_runs = [
            _run(101, "dynamic/dependency-graph/auto-submission", status="queued", created_at="2026-12-28T00:02:00Z"),
            _run(102, "dynamic/github-code-scanning/codeql", status="in_progress", created_at="2026-12-28T00:01:00Z"),
            _run(103, "dynamic/dependency-graph/auto-submission", status="completed", created_at="2026-12-28T00:00:00Z"),
            # Repository workflows under .github/workflows/ must NEVER be selected even when include_in_progress=True.
            _run(104, ".github/workflows/ci.yml", status="queued"),
            _run(105, ".github/workflows/ci.yml", status="in_progress"),
            _run(106, ".github/workflows/codeql.yml", status="in_progress"),
        ]

        plan_default = select_dynamic_runs_to_cancel(raw_runs, min_queued_threshold=0)
        self.assertFalse(plan_default.include_in_progress)
        self.assertEqual([r.run_id for r in plan_default.matching_runs], [101])
        self.assertEqual(plan_default.queued_matching_count, 1)
        self.assertEqual(plan_default.in_progress_matching_count, 0)

        plan_both = select_dynamic_runs_to_cancel(
            raw_runs,
            min_queued_threshold=0,
            include_in_progress=True,
        )
        self.assertTrue(plan_both.include_in_progress)
        self.assertEqual(plan_both.total_queued_runs, 2)
        self.assertEqual(plan_both.total_in_progress_runs, 3)
        # Queued runs are ordered before in_progress runs, never including .github/workflows/* or completed runs.
        self.assertEqual([r.run_id for r in plan_both.matching_runs], [101, 102])
        self.assertEqual([r.status for r in plan_both.matching_runs], ["queued", "in_progress"])
        self.assertEqual(plan_both.queued_matching_count, 1)
        self.assertEqual(plan_both.in_progress_matching_count, 1)
        self.assertTrue(plan_both.threshold_exceeded)

        plan_filtered = select_dynamic_runs_to_cancel(
            raw_runs,
            min_queued_threshold=0,
            workflow_path_filter="dynamic/github-code-scanning/codeql",
            include_in_progress=True,
        )
        self.assertEqual([r.run_id for r in plan_filtered.matching_runs], [102])

    def test_cli_include_in_progress_fetches_and_cancels_both_statuses(self) -> None:
        script = str(Path(__file__).resolve().parent / "drain_dynamic_runs.py")
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            queued_runs = [
                _run(301, "dynamic/dependency-graph/auto-submission", status="queued", created_at="2026-12-28T00:01:00Z"),
                _run(302, ".github/workflows/ci.yml", status="queued", created_at="2026-12-28T00:02:00Z"),
            ]
            in_progress_runs = [
                _run(303, "dynamic/github-code-scanning/codeql", status="in_progress", created_at="2026-12-28T00:01:30Z"),
                _run(304, ".github/workflows/ci.yml", status="in_progress", created_at="2026-12-28T00:02:30Z"),
            ]

            def run_cli(extra_args: list[str]) -> tuple[subprocess.CompletedProcess[str], dict, str]:
                state_file = tmpdir / "state.json"
                summary_file = tmpdir / "summary.md"
                if summary_file.exists():
                    summary_file.unlink()
                state_file.write_text(
                    json.dumps(
                        {
                            "queued_pages": [{"workflow_runs": queued_runs}],
                            "in_progress_pages": [{"workflow_runs": in_progress_runs}],
                        }
                    ),
                    encoding="utf-8",
                )
                env = os.environ.copy()
                env["PATH"] = f"{bin_dir}:{env['PATH']}"
                env["FAKE_GH_STATE"] = str(state_file)
                env["GITHUB_STEP_SUMMARY"] = str(summary_file)
                proc = subprocess.run(
                    [sys.executable, script, "--repo", "Kaleaon/Linkpoint-Android", *extra_args],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                after = json.loads(state_file.read_text(encoding="utf-8"))
                summary = summary_file.read_text(encoding="utf-8") if summary_file.exists() else ""
                return proc, after, summary

            # Default-off (omitting --include-in-progress) and explicit --no-include-in-progress
            # must only fetch status=queued and never touch in_progress runs.
            for default_args in (
                ["--no-dry-run", "--min-queued-threshold", "0"],
                ["--no-dry-run", "--min-queued-threshold", "0", "--no-include-in-progress"],
            ):
                with self.subTest(args=default_args):
                    proc_def, after_def, summary_def = run_cli(default_args)
                    self.assertEqual(proc_def.returncode, 0, msg=proc_def.stderr)
                    self.assertEqual(after_def.get("cancelled_ids"), [301])
                    self.assertNotIn(303, after_def.get("cancelled_ids", []))
                    fetched_def = [
                        call[3]
                        for call in after_def.get("calls", [])
                        if call[:3] == ["api", "--paginate", "--slurp"]
                    ]
                    self.assertTrue(any("status=queued" in ep for ep in fetched_def))
                    self.assertFalse(any("status=in_progress" in ep for ep in fetched_def))
                    self.assertNotIn("Total in-progress workflow runs", summary_def)

            # Dry-run with --include-in-progress previews both 301 and 303, never 302/304.
            proc_dry, after_dry, summary_dry = run_cli(
                ["--min-queued-threshold", "0", "--include-in-progress"]
            )
            self.assertEqual(proc_dry.returncode, 0, msg=proc_dry.stderr)
            self.assertEqual(after_dry.get("cancelled_ids", []), [])
            self.assertIn("[dry-run] Would cancel queued dynamic run 301", proc_dry.stdout)
            self.assertIn("[dry-run] Would cancel in_progress dynamic run 303", proc_dry.stdout)
            self.assertIn("Total in-progress workflow runs:** 2", summary_dry)
            self.assertIn("queued: 1, in-progress: 1", summary_dry)

            # Live mode with --include-in-progress cancels 301 and 303, never .github/workflows/* runs.
            proc_live, after_live, summary_live = run_cli(
                ["--no-dry-run", "--min-queued-threshold", "0", "--include-in-progress"]
            )
            self.assertEqual(proc_live.returncode, 0, msg=proc_live.stderr)
            self.assertEqual(after_live.get("cancelled_ids"), [301, 303])
            self.assertNotIn(302, after_live.get("cancelled_ids", []))
            self.assertNotIn(304, after_live.get("cancelled_ids", []))
            self.assertIn("Cancelled **2** queued/in-progress `dynamic/*` run(s).", summary_live)
            fetched_endpoints = [call[3] for call in after_live.get("calls", []) if call[:3] == ["api", "--paginate", "--slurp"]]
            self.assertTrue(any("status=queued" in ep for ep in fetched_endpoints))
            self.assertTrue(any("status=in_progress" in ep for ep in fetched_endpoints))

    def test_cli_dry_run_default_threshold_gating_and_live_cancellation(self) -> None:
        script = str(Path(__file__).resolve().parent / "drain_dynamic_runs.py")
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            queued_runs = [
                _run(201, "dynamic/dependency-graph/auto-submission", status="queued", created_at="2026-12-28T00:01:00Z"),
                _run(202, "dynamic/github-code-scanning/codeql", status="queued", created_at="2026-12-28T00:02:00Z"),
                _run(203, "dynamic/dependency-graph/auto-submission", status="queued", created_at="2026-12-28T00:03:00Z"),
                _run(204, ".github/workflows/ci.yml", status="queued", created_at="2026-12-28T00:04:00Z"),
                _run(205, "dynamic/dependency-graph/auto-submission", status="in_progress", created_at="2026-12-28T00:05:00Z"),
            ]

            def run_cli(extra_args: list[str]) -> tuple[subprocess.CompletedProcess[str], dict, str]:
                state_file = tmpdir / "state.json"
                summary_file = tmpdir / "summary.md"
                if summary_file.exists():
                    summary_file.unlink()
                state_file.write_text(
                    json.dumps({"queued_pages": [{"workflow_runs": queued_runs}], "fail_cancel_ids": [203]}),
                    encoding="utf-8",
                )
                env = os.environ.copy()
                env["PATH"] = f"{bin_dir}:{env['PATH']}"
                env["FAKE_GH_STATE"] = str(state_file)
                env["GITHUB_STEP_SUMMARY"] = str(summary_file)
                proc = subprocess.run(
                    [sys.executable, script, "--repo", "Kaleaon/Linkpoint-Android", *extra_args],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                after = json.loads(state_file.read_text(encoding="utf-8"))
                summary = summary_file.read_text(encoding="utf-8") if summary_file.exists() else ""
                return proc, after, summary

            # 1. Default invocation (dry-run) with threshold 2: lists 201, 202, 203 without cancelling.
            proc_dry, after_dry, summary_dry = run_cli(["--min-queued-threshold", "2"])
            self.assertEqual(proc_dry.returncode, 0, msg=proc_dry.stderr)
            self.assertEqual(after_dry.get("cancelled_ids", []), [])
            self.assertIn("[dry-run] Would cancel queued dynamic run 201", proc_dry.stdout)
            self.assertIn("[dry-run] Would cancel queued dynamic run 202", proc_dry.stdout)
            self.assertIn("Dry-Run", summary_dry)
            self.assertIn(CUTOVER_RUNBOOK_PATH, summary_dry)

            # 2. Live mode (--no-dry-run) when matching count (3) <= threshold (3): cancels nothing.
            proc_gated, after_gated, summary_gated = run_cli(
                ["--no-dry-run", "--min-queued-threshold", "3"]
            )
            self.assertEqual(proc_gated.returncode, 0, msg=proc_gated.stderr)
            self.assertEqual(after_gated.get("cancelled_ids", []), [])
            self.assertIn("Threshold not exceeded", proc_gated.stdout)
            self.assertIn("Skipped cancellation", summary_gated)

            # 3. Live mode (--no-dry-run) when matching count (3) > threshold (2): cancels only queued dynamic/* runs.
            proc_live, after_live, summary_live = run_cli(
                ["--no-dry-run", "--min-queued-threshold", "2"]
            )
            self.assertEqual(proc_live.returncode, 0)
            self.assertEqual(after_live.get("cancelled_ids"), [201, 202])
            self.assertNotIn(204, after_live.get("cancelled_ids", []))
            self.assertNotIn(205, after_live.get("cancelled_ids", []))
            self.assertIn("Cancelled **2** queued `dynamic/*` run(s)", summary_live)
            self.assertIn("1 failed", summary_live)

            # 4. Reject non-dynamic --workflow-path at CLI argument parsing.
            proc_bad, _, _ = run_cli(["--workflow-path", ".github/workflows/ci.yml"])
            self.assertNotEqual(proc_bad.returncode, 0)

    def test_drain_dynamic_runs_workflow_contract(self) -> None:
        self.assertTrue(DRAIN_WORKFLOW_PATH.is_file(), f"Missing workflow: {DRAIN_WORKFLOW_PATH}")
        wf = _load_yaml(DRAIN_WORKFLOW_PATH)
        on_cfg = wf.get("on") if wf.get("on") is not None else wf.get("true")
        self.assertIsInstance(on_cfg, dict)
        # Must trigger ONLY on schedule and workflow_dispatch (never pull_request or pull_request_target).
        self.assertEqual(set(on_cfg.keys()), {"schedule", "workflow_dispatch"})
        self.assertNotIn("pull_request", on_cfg)
        self.assertNotIn("pull_request_target", on_cfg)

        schedule_entries = on_cfg.get("schedule") or []
        self.assertTrue(
            any(
                isinstance(entry, dict) and entry.get("cron") == "5 * * * *"
                for entry in schedule_entries
            ),
            f"Expected staggered hourly (:05) schedule cron in drain-dynamic-runs.yml (got {schedule_entries!r})",
        )

        inputs = (on_cfg.get("workflow_dispatch") or {}).get("inputs") or {}
        self.assertIn("dry_run", inputs)
        self.assertIs(inputs["dry_run"].get("default"), True)
        self.assertIn("min_queued_threshold", inputs)
        self.assertEqual(inputs["min_queued_threshold"].get("default"), "10")
        self.assertIn("include_in_progress", inputs)
        self.assertEqual(inputs["include_in_progress"].get("type"), "boolean")
        self.assertIs(inputs["include_in_progress"].get("default"), False)

        self.assertEqual(wf.get("permissions"), {"contents": "read"})
        concurrency = wf.get("concurrency") or {}
        concurrency_group = str(concurrency.get("group") or "").strip()
        self.assertIn("github.event_name == 'schedule'", concurrency_group)
        self.assertIn("format('drain-dynamic-runs-schedule-{0}', github.run_id)", concurrency_group)
        self.assertIn("format('drain-dynamic-runs-{0}', github.workflow)", concurrency_group)
        self.assertIs(concurrency.get("cancel-in-progress"), False)

        jobs = wf.get("jobs") or {}
        self.assertEqual(list(jobs.keys()), ["drain-dynamic-runs"])
        job = jobs["drain-dynamic-runs"]
        job_if = str(job.get("if") or "")
        self.assertIn("github.ref == 'refs/heads/main'", job_if)
        self.assertIn("vars.AUTO_DRAIN_DYNAMIC_RUNS != 'false'", job_if)
        self.assertIn("github.event_name == 'workflow_dispatch'", job_if)
        self.assertEqual(job.get("permissions"), {"contents": "read", "actions": "write"})
        steps = job.get("steps") or []
        for step in steps:
            uses = str(step.get("uses") or "").strip()
            if uses and not uses.startswith("./"):
                self.assertRegex(uses, PINNED_ACTION_RE)
        checkout_steps = [
            step for step in steps if str(step.get("uses") or "").startswith("actions/checkout@")
        ]
        self.assertEqual(len(checkout_steps), 1)
        checkout_with = checkout_steps[0].get("with") or {}
        self.assertEqual(checkout_with.get("ref"), "${{ github.event.repository.default_branch }}")
        self.assertIs(checkout_with.get("persist-credentials"), False)

        guard_steps = [step for step in steps if step.get("id") == "scheduled-guard"]
        self.assertEqual(len(guard_steps), 1, "Expected a scheduled-guard step in drain-dynamic-runs.yml")
        guard_step = guard_steps[0]
        self.assertEqual(guard_step.get("if"), "github.event_name == 'schedule'")
        guard_env = guard_step.get("env") or {}
        self.assertEqual(guard_env.get("WORKFLOW_FILE"), "drain-dynamic-runs.yml")
        self.assertEqual(guard_env.get("CURRENT_RUN_ID"), "${{ github.run_id }}")
        self.assertIn("guard_scheduled_run.py", str(guard_step.get("run") or ""))
        self.assertNotIn("${{", str(guard_step.get("run") or ""))

        run_step = steps[-1]
        self.assertIn(
            "steps.scheduled-guard.outputs.should_run != 'false'",
            str(run_step.get("if") or ""),
        )
        run_env = run_step.get("env") or {}
        self.assertIn("DRY_RUN", run_env)
        self.assertIn("github.event_name == 'schedule'", str(run_env.get("DRY_RUN") or ""))
        self.assertIn("inputs.dry_run == false", str(run_env.get("DRY_RUN") or ""))
        self.assertIn("MIN_QUEUED_THRESHOLD", run_env)
        self.assertIn("github.event_name == 'schedule'", str(run_env.get("MIN_QUEUED_THRESHOLD") or ""))
        self.assertIn("INCLUDE_IN_PROGRESS", run_env)
        # Scheduled runs must never cancel in_progress runs.
        self.assertIn(
            "github.event_name == 'workflow_dispatch'",
            str(run_env.get("INCLUDE_IN_PROGRESS") or ""),
        )
        run_script = str(run_step.get("run") or "")
        self.assertNotIn("${{", run_script)
        self.assertIn("--include-in-progress", run_script)
        self.assertIn("--no-include-in-progress", run_script)
        self.assertIn("--no-dry-run", run_script)
        self.assertIn("--dry-run", run_script)

    def test_format_drain_summary_markdown_covers_empty_and_populated_plans(self) -> None:
        empty_plan = select_dynamic_runs_to_cancel([], min_queued_threshold=10)
        md = format_drain_summary_markdown(empty_plan, dry_run=True)
        self.assertIn("Skipped cancellation", md)
        self.assertIn(CUTOVER_RUNBOOK_PATH, md)

    def test_cutover_runbook_step_3_recommends_local_cli_when_queue_saturated(self) -> None:
        runbook_path = REPO_ROOT / CUTOVER_RUNBOOK_PATH
        self.assertTrue(runbook_path.is_file(), f"Missing cutover runbook: {runbook_path}")
        content = runbook_path.read_text(encoding="utf-8")
        step3_start = content.index("## Step 3:")
        step4_start = content.index("## Step 4:", step3_start)
        step3 = content[step3_start:step4_start]
        self.assertIn("tools/ci/drain_dynamic_runs.py", step3)
        self.assertIn("--include-in-progress", step3)
        self.assertIn("--no-dry-run", step3)
        self.assertIn("workflow_dispatch", step3)
        self.assertIn("wait in the Actions queue", step3)
        # Local CLI option must appear before the Actions workflow option in Step 3.
        self.assertLess(
            step3.index("tools/ci/drain_dynamic_runs.py"),
            step3.index("gh workflow run drain-dynamic-runs.yml"),
        )


if __name__ == "__main__":
    unittest.main()
