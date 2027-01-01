#!/usr/bin/env python3
"""Unit tests for tools/ci/guard_scheduled_run.py."""

from __future__ import annotations

import json
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from guard_scheduled_run import (
    evaluate_scheduled_runs,
    validate_workflow_file,
)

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
    if state.get("fail_query"):
        sys.stderr.write("API rate limit exceeded\\n")
        sys.exit(1)
    if "status=in_progress" in endpoint:
        print(json.dumps(state.get("in_progress_pages", [])))
    elif "status=queued" in endpoint:
        print(json.dumps(state.get("queued_pages", [])))
    else:
        print("[]")
    sys.exit(0)

if args[:3] == ["api", "--method", "POST"]:
    endpoint = args[3]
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


def _run(
    run_id: int,
    path: str,
    *,
    status: str = "queued",
    event: str = "schedule",
) -> dict:
    return {
        "id": run_id,
        "path": path,
        "status": status,
        "event": event,
    }


def _parse_github_output(output_file: Path) -> dict[str, str]:
    if not output_file.exists():
        return {}
    result: dict[str, str] = {}
    for line in output_file.read_text(encoding="utf-8").splitlines():
        if "=" in line:
            key, val = line.split("=", 1)
            result[key] = val
    return result


class GuardScheduledRunTest(unittest.TestCase):
    def test_validate_workflow_file_rejects_traversal_and_non_yaml(self) -> None:
        self.assertEqual(validate_workflow_file("pr-audit.yml"), ".github/workflows/pr-audit.yml")
        self.assertEqual(
            validate_workflow_file("drain-dynamic-runs.yml"),
            ".github/workflows/drain-dynamic-runs.yml",
        )
        for bad in (
            "",
            "../pr-audit.yml",
            ".github/workflows/pr-audit.yml",
            "dynamic/dependency-graph/auto-submission",
            "pr-audit.py",
            "foo/bar.yml",
        ):
            with self.subTest(workflow_file=bad):
                with self.assertRaises(ValueError):
                    validate_workflow_file(bad)

    def test_evaluate_scheduled_runs_filters_strictly_by_workflow_event_status_and_order(self) -> None:
        raw_runs = [
            # Current run itself must be ignored.
            _run(500, ".github/workflows/pr-audit.yml", status="in_progress", event="schedule"),
            # Older scheduled run in_progress -> blocks current run.
            _run(450, ".github/workflows/pr-audit.yml", status="in_progress", event="schedule"),
            # Newer scheduled run in_progress -> ignored (not older).
            _run(510, ".github/workflows/pr-audit.yml", status="in_progress", event="schedule"),
            # Older non-schedule run in_progress (e.g. pull_request_review) -> must NOT block sweep.
            _run(400, ".github/workflows/pr-audit.yml", status="in_progress", event="pull_request_review"),
            # Older run of a different workflow -> must NOT block.
            _run(300, ".github/workflows/ci.yml", status="in_progress", event="schedule"),
            # Newer queued scheduled runs of own workflow -> selected for cancellation.
            _run(520, ".github/workflows/pr-audit.yml", status="queued", event="schedule"),
            _run(515, ".github/workflows/pr-audit.yml", status="queued", event="schedule"),
            # Older queued scheduled run -> NOT newer, must NOT be selected.
            _run(480, ".github/workflows/pr-audit.yml", status="queued", event="schedule"),
            # Newer queued manual/review runs -> must NEVER be cancelled.
            _run(530, ".github/workflows/pr-audit.yml", status="queued", event="workflow_dispatch"),
            _run(531, ".github/workflows/pr-audit.yml", status="queued", event="pull_request_review"),
            # Newer queued runs of other workflows or dynamic/* -> must NEVER be cancelled.
            _run(540, ".github/workflows/drain-dynamic-runs.yml", status="queued", event="schedule"),
            _run(541, "dynamic/dependency-graph/auto-submission", status="queued", event="schedule"),
        ]

        plan = evaluate_scheduled_runs(raw_runs, workflow_file="pr-audit.yml", current_run_id=500)
        self.assertEqual(plan.workflow_path, ".github/workflows/pr-audit.yml")
        self.assertEqual(plan.older_in_progress_ids, (450,))
        self.assertEqual(plan.newer_queued_ids, (515, 520))
        self.assertFalse(plan.should_run)

    def _run_cli(
        self,
        *,
        state: dict,
        workflow_file: str = "pr-audit.yml",
        current_run_id: int = 500,
        event_name: str = "schedule",
    ) -> tuple[subprocess.CompletedProcess[str], dict, dict[str, str], str]:
        script = str(Path(__file__).resolve().parent / "guard_scheduled_run.py")
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            output_file = tmpdir / "github_output.txt"
            summary_file = tmpdir / "summary.md"
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)
            env["GITHUB_OUTPUT"] = str(output_file)
            env["GITHUB_STEP_SUMMARY"] = str(summary_file)

            proc = subprocess.run(
                [
                    sys.executable,
                    script,
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--workflow-file",
                    workflow_file,
                    "--current-run-id",
                    str(current_run_id),
                    "--event-name",
                    event_name,
                ],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            after = json.loads(state_file.read_text(encoding="utf-8"))
            outputs = _parse_github_output(output_file)
            summary = summary_file.read_text(encoding="utf-8") if summary_file.exists() else ""
            return proc, after, outputs, summary

    def test_cli_skips_when_older_run_is_in_progress(self) -> None:
        proc, after, outputs, summary = self._run_cli(
            state={
                "in_progress_pages": [
                    {
                        "workflow_runs": [
                            _run(490, ".github/workflows/pr-audit.yml", status="in_progress"),
                            _run(500, ".github/workflows/pr-audit.yml", status="in_progress"),
                        ]
                    }
                ],
                "queued_pages": [
                    {
                        "workflow_runs": [
                            _run(510, ".github/workflows/pr-audit.yml", status="queued"),
                        ]
                    }
                ],
            },
            workflow_file="pr-audit.yml",
            current_run_id=500,
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs.get("should_run"), "false")
        self.assertEqual(outputs.get("reason"), "older_in_progress")
        self.assertEqual(outputs.get("cancelled_count"), "0")
        self.assertEqual(after.get("cancelled_ids", []), [])
        self.assertIn("Skipped run `500`", summary)
        self.assertIn("`490`", summary)

    def test_cli_cancels_only_newer_queued_runs_of_own_workflow_and_proceeds(self) -> None:
        proc, after, outputs, summary = self._run_cli(
            state={
                "in_progress_pages": [
                    {
                        "workflow_runs": [
                            _run(500, ".github/workflows/drain-dynamic-runs.yml", status="in_progress"),
                            # Manual dispatch in_progress or other workflow must not block.
                            _run(480, ".github/workflows/drain-dynamic-runs.yml", status="in_progress", event="workflow_dispatch"),
                            _run(470, ".github/workflows/pr-audit.yml", status="in_progress", event="schedule"),
                        ]
                    }
                ],
                "queued_pages": [
                    {
                        "workflow_runs": [
                            _run(495, ".github/workflows/drain-dynamic-runs.yml", status="queued", event="schedule"),
                            _run(505, ".github/workflows/drain-dynamic-runs.yml", status="queued", event="schedule"),
                            _run(506, ".github/workflows/drain-dynamic-runs.yml", status="queued", event="schedule"),
                            _run(507, ".github/workflows/drain-dynamic-runs.yml", status="queued", event="workflow_dispatch"),
                            _run(508, ".github/workflows/pr-audit.yml", status="queued", event="schedule"),
                            _run(509, "dynamic/dependency-graph/auto-submission", status="queued", event="schedule"),
                        ]
                    }
                ],
                "fail_cancel_ids": [506],
            },
            workflow_file="drain-dynamic-runs.yml",
            current_run_id=500,
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs.get("should_run"), "true")
        self.assertEqual(outputs.get("reason"), "proceed")
        self.assertEqual(outputs.get("cancelled_count"), "1")
        self.assertEqual(after.get("cancelled_ids"), [505])
        self.assertIn("Proceeding with run `500`", summary)
        self.assertIn("cancelled **1**", summary)

    def test_cli_fails_open_on_api_error(self) -> None:
        proc, after, outputs, _ = self._run_cli(
            state={"fail_query": True},
            workflow_file="pr-audit.yml",
            current_run_id=500,
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs.get("should_run"), "true")
        self.assertEqual(outputs.get("reason"), "api_error_fail_open")
        self.assertEqual(outputs.get("cancelled_count"), "0")
        self.assertEqual(after.get("cancelled_ids", []), [])
        self.assertIn("failing open", proc.stderr)

    def test_cli_non_schedule_event_short_circuits_without_api_calls(self) -> None:
        proc, after, outputs, _ = self._run_cli(
            state={"fail_query": True},
            workflow_file="pr-audit.yml",
            current_run_id=500,
            event_name="workflow_dispatch",
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs.get("should_run"), "true")
        self.assertEqual(outputs.get("reason"), "non_schedule")
        self.assertEqual(after.get("calls", []), [])


if __name__ == "__main__":
    unittest.main()
