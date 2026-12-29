#!/usr/bin/env python3
"""Offline unit tests for tools/ci/cutover_default_setup.py and
docs/CI-DEFAULT-SETUP-CUTOVER.md CLI documentation.
"""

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
from cutover_default_setup import (
    AUTO_SUBMISSION_WORKFLOW_PATH,
    BYTES_PER_MIB,
    CODEQL_DYNAMIC_WORKFLOW_PATH,
    DEFAULT_MAX_TOTAL_MIB,
    DEFAULT_REPO,
    CacheSnapshot,
    CutoverHealthSummary,
    DynamicWorkflowState,
    SmokeRunResult,
    cancel_dynamic_runs,
    format_auto_submission_manual_instructions,
    format_health_summary,
    inspect_dynamic_workflow,
    select_active_dynamic_runs,
    summarize_cache_snapshot,
)

REPO_ROOT = Path(__file__).resolve().parents[2]
CUTOVER_SCRIPT = Path(__file__).resolve().parent / "cutover_default_setup.py"
CUTOVER_DOC = REPO_ROOT / "docs" / "CI-DEFAULT-SETUP-CUTOVER.md"

FAKE_GH_SCRIPT = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys
from urllib.parse import parse_qs, urlparse

state_path = Path(os.environ["FAKE_GH_STATE"])
state = json.loads(state_path.read_text(encoding="utf-8"))
args = sys.argv[1:]
state.setdefault("calls", []).append(args)


def save_state() -> None:
    state_path.write_text(json.dumps(state), encoding="utf-8")


if args[:2] == ["workflow", "run"]:
    workflow = args[2]
    ref = "main"
    if "--ref" in args:
        ref = args[args.index("--ref") + 1]
    state.setdefault("dispatched_workflows", []).append({"workflow": workflow, "ref": ref})
    if workflow in set(state.get("fail_dispatch_workflows", [])):
        save_state()
        sys.stderr.write(f"dispatch failed for {workflow}\\n")
        sys.exit(1)
    # Create a new smoke run entry that completes on poll.
    smoke_runs = state.setdefault("smoke_runs", {}).setdefault(workflow, [])
    next_id = max([r["id"] for r in smoke_runs], default=9000) + 1
    conclusion = state.get("smoke_conclusions", {}).get(workflow, "success")
    smoke_runs.append(
        {
            "id": next_id,
            "status": "completed",
            "conclusion": conclusion,
            "html_url": f"https://github.com/Kaleaon/Linkpoint-Android/actions/runs/{next_id}",
        }
    )
    save_state()
    sys.exit(0)

if args and args[0] == "api":
    method = "GET"
    endpoint = None
    fields = {}
    i = 1
    while i < len(args):
        token = args[i]
        if token in ("--method", "-X") and i + 1 < len(args):
            method = args[i + 1].upper()
            i += 2
        elif token == "-H" and i + 1 < len(args):
            i += 2
        elif token == "-f" and i + 1 < len(args):
            k, _, v = args[i + 1].partition("=")
            fields[k] = v
            i += 2
        elif token in ("--paginate", "--slurp"):
            i += 1
        elif not token.startswith("-") and endpoint is None:
            endpoint = token
            i += 1
        else:
            i += 1

    if endpoint is None:
        save_state()
        sys.stderr.write(f"missing endpoint in args: {args}\\n")
        sys.exit(1)

    parsed = urlparse(endpoint)
    path = parsed.path
    query = parse_qs(parsed.query)

    if path.endswith("/code-scanning/default-setup"):
        if method == "PATCH":
            state.setdefault("mutations", []).append({"method": "PATCH", "path": path, "fields": fields})
            if state.get("fail_codeql_patch"):
                save_state()
                sys.stderr.write("403 forbidden\\n")
                sys.exit(1)
            if not state.get("ignore_codeql_patch_state"):
                new_state = fields.get("state", "not-configured")
                state["codeql_default_setup_state"] = new_state
                if new_state == "not-configured":
                    for wf in state.get("workflows", []):
                        if wf.get("path") == "dynamic/github-code-scanning/codeql":
                            wf["state"] = "disabled_manually"
            save_state()
            print(json.dumps({"state": state.get("codeql_default_setup_state", "not-configured")}))
            sys.exit(0)
        save_state()
        print(json.dumps({"state": state.get("codeql_default_setup_state", "configured")}))
        sys.exit(0)

    if path.endswith("/actions/workflows"):
        save_state()
        print(json.dumps([{"workflows": state.get("workflows", [])}]))
        sys.exit(0)

    if "/actions/workflows/" in path and path.endswith("/runs"):
        wf_name = path.split("/actions/workflows/", 1)[1].rsplit("/runs", 1)[0]
        runs = state.get("smoke_runs", {}).get(wf_name, [])
        save_state()
        print(json.dumps({"workflow_runs": runs}))
        sys.exit(0)

    if path.endswith("/actions/runs"):
        status = (query.get("status") or [""])[0]
        cancelled = set(state.get("cancelled_ids", []))
        runs = [
            r
            for r in state.get("runs", [])
            if r.get("status") == status and r.get("id") not in cancelled
        ]
        save_state()
        print(json.dumps([{"workflow_runs": runs}]))
        sys.exit(0)

    if path.endswith("/cancel") and method == "POST":
        run_id = int(path.rstrip("/").split("/")[-2])
        state.setdefault("mutations", []).append({"method": "POST", "path": path, "run_id": run_id})
        if run_id in set(state.get("fail_cancel_ids", [])):
            save_state()
            sys.stderr.write(f"409 conflict: {run_id}\\n")
            sys.exit(1)
        state.setdefault("cancelled_ids", []).append(run_id)
        save_state()
        sys.exit(0)

    if path.endswith("/actions/cache/usage"):
        deleted = set(state.get("deleted_cache_ids", []))
        surviving = [c for c in state.get("caches", []) if c.get("id") not in deleted]
        usage = {
            "active_caches_count": len(surviving),
            "active_caches_size_in_bytes": sum(int(c.get("size_in_bytes") or 0) for c in surviving),
        }
        save_state()
        print(json.dumps(usage))
        sys.exit(0)

    if path.endswith("/actions/caches"):
        deleted = set(state.get("deleted_cache_ids", []))
        surviving = [c for c in state.get("caches", []) if c.get("id") not in deleted]
        save_state()
        print(json.dumps([{"actions_caches": surviving}]))
        sys.exit(0)

    if "/actions/caches/" in path and method == "DELETE":
        cache_id = int(path.rstrip("/").split("/")[-1])
        state.setdefault("mutations", []).append({"method": "DELETE", "path": path, "cache_id": cache_id})
        state.setdefault("deleted_cache_ids", []).append(cache_id)
        save_state()
        sys.exit(0)

save_state()
sys.stderr.write(f"unexpected gh args: {args}\\n")
sys.exit(1)
"""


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


def _cache(
    cache_id: int,
    key: str,
    ref: str,
    *,
    size_mib: int,
    created_at: str = "2026-12-27T00:00:00Z",
) -> dict:
    return {
        "id": cache_id,
        "key": key,
        "ref": ref,
        "size_in_bytes": size_mib * BYTES_PER_MIB,
        "created_at": created_at,
        "last_accessed_at": created_at,
    }


class CutoverDefaultSetupUnitTest(unittest.TestCase):
    def test_select_active_dynamic_runs_includes_queued_and_in_progress_only_under_dynamic(
        self,
    ) -> None:
        raw_runs = [
            _run(101, CODEQL_DYNAMIC_WORKFLOW_PATH, status="queued", created_at="2026-12-28T00:02:00Z"),
            _run(102, AUTO_SUBMISSION_WORKFLOW_PATH, status="in_progress", created_at="2026-12-28T00:01:00Z"),
            _run(103, AUTO_SUBMISSION_WORKFLOW_PATH, status="queued", created_at="2026-12-28T00:01:00Z"),
            # Completed dynamic run must be ignored.
            _run(104, CODEQL_DYNAMIC_WORKFLOW_PATH, status="completed"),
            # Repository workflows under .github/workflows/ must NEVER be selected.
            _run(201, ".github/workflows/ci.yml", status="queued"),
            _run(202, ".github/workflows/codeql.yml", status="in_progress"),
            _run(203, ".github/workflows/prune-actions-caches.yml", status="queued"),
        ]

        plan = select_active_dynamic_runs(raw_runs)
        self.assertEqual(plan.total_queued, 4)
        self.assertEqual(plan.total_in_progress, 2)
        self.assertEqual(plan.dynamic_queued, 2)
        self.assertEqual(plan.dynamic_in_progress, 1)
        self.assertEqual([r.run_id for r in plan.matching_runs], [103, 101, 102])

        filtered = select_active_dynamic_runs(
            raw_runs,
            workflow_path_filter=AUTO_SUBMISSION_WORKFLOW_PATH,
        )
        self.assertEqual([r.run_id for r in filtered.matching_runs], [103, 102])

        with self.assertRaises(ValueError):
            select_active_dynamic_runs(
                raw_runs,
                workflow_path_filter=".github/workflows/ci.yml",
            )

    def test_cancel_dynamic_runs_refuses_non_dynamic_paths_as_defense_in_depth(self) -> None:
        plan = select_active_dynamic_runs(
            [
                _run(301, AUTO_SUBMISSION_WORKFLOW_PATH, status="queued"),
                _run(302, CODEQL_DYNAMIC_WORKFLOW_PATH, status="in_progress"),
            ]
        )
        cancelled_calls: list[int] = []

        def fake_cancel(_repo: str, run_id: int) -> bool:
            cancelled_calls.append(run_id)
            return run_id != 302

        cancelled, failed = cancel_dynamic_runs(DEFAULT_REPO, plan, cancel_fn=fake_cancel)
        self.assertEqual(cancelled_calls, [301, 302])
        self.assertEqual(cancelled, [301])
        self.assertEqual(failed, [302])

    def test_manual_instructions_match_runbook_settings_path(self) -> None:
        text = format_auto_submission_manual_instructions(DEFAULT_REPO)
        self.assertIn("Settings -> Code security -> Dependency graph -> Automatic dependency submission", text)
        self.assertIn("Settings -> Code security and analysis -> Dependency graph -> Automatic dependency submission", text)
        self.assertIn("Click Disable next to Automatic dependency submission", text)
        self.assertIn("Keep Dependency graph and Dependabot alerts / security updates Enabled", text)
        self.assertIn("docs/CI-DEFAULT-SETUP-CUTOVER.md", text)

    def test_summarize_cache_snapshot_tracks_budget_and_non_main_temurin(self) -> None:
        caches = [
            _cache(1, "Linux-jdk21-temurin-gradle-abc", "refs/pull/42/merge", size_mib=500),
            _cache(2, "Linux-jdk21-temurin-gradle-def", "refs/heads/feature", size_mib=600),
            _cache(3, "Linux-jdk21-temurin-gradle-main", "refs/heads/main", size_mib=400),
            _cache(4, "android-sdk-linux-37", "refs/heads/main", size_mib=2000),
        ]
        snapshot = summarize_cache_snapshot(
            {
                "active_caches_count": 4,
                "active_caches_size_in_bytes": 3500 * BYTES_PER_MIB,
            },
            caches,
            budget_mib=DEFAULT_MAX_TOTAL_MIB,
        )
        self.assertEqual(snapshot.active_caches_count, 4)
        self.assertAlmostEqual(snapshot.active_caches_size_mib, 3500.0)
        self.assertEqual(snapshot.non_main_temurin_count, 2)
        self.assertAlmostEqual(snapshot.non_main_temurin_mib, 1100.0)
        self.assertTrue(snapshot.within_budget)

    def test_health_summary_pass_and_fail_conditions(self) -> None:
        clean_wf = DynamicWorkflowState(
            path=CODEQL_DYNAMIC_WORKFLOW_PATH,
            found=True,
            workflow_id=469392646,
            name="CodeQL",
            state="disabled_manually",
            active=False,
        )
        clean_auto = DynamicWorkflowState(
            path=AUTO_SUBMISSION_WORKFLOW_PATH,
            found=True,
            workflow_id=469392647,
            name="Automatic Dependency Submission",
            state="disabled_manually",
            active=False,
        )
        clean_queue = select_active_dynamic_runs([])
        clean_cache = CacheSnapshot(
            active_caches_count=3,
            active_caches_size_bytes=2048 * BYTES_PER_MIB,
            non_main_temurin_count=0,
            non_main_temurin_bytes=0,
        )
        passing = CutoverHealthSummary(
            repo=DEFAULT_REPO,
            dry_run=False,
            codeql_default_setup_state="not-configured",
            codeql_workflow=clean_wf,
            auto_submission_workflow=clean_auto,
            queue_plan=clean_queue,
            cache_snapshot=clean_cache,
            prune_returncode=0,
            smoke_results=(
                SmokeRunResult("codeql.yml", "main", "completed", "success", 5001),
                SmokeRunResult("dependency-submission.yml", "main", "completed", "success", 5002),
            ),
        )
        self.assertTrue(passing.all_checks_passed)
        md = format_health_summary(passing)
        self.assertIn("PASS", md)
        self.assertIn("not-configured", md)
        self.assertIn("codeql.yml", md)
        self.assertIn("dependency-submission.yml", md)

        failing = CutoverHealthSummary(
            repo=DEFAULT_REPO,
            dry_run=False,
            codeql_default_setup_state="not-configured",
            codeql_workflow=clean_wf,
            auto_submission_workflow=inspect_dynamic_workflow(
                [{"id": 2, "path": AUTO_SUBMISSION_WORKFLOW_PATH, "state": "active"}],
                AUTO_SUBMISSION_WORKFLOW_PATH,
            ),
            queue_plan=clean_queue,
            cache_snapshot=clean_cache,
            prune_returncode=0,
        )
        self.assertFalse(failing.all_checks_passed)
        self.assertIn("FAIL / ACTION REQUIRED", format_health_summary(failing))


class CutoverDefaultSetupCliTest(unittest.TestCase):
    def _run_cli(
        self,
        initial_state: dict,
        extra_args: list[str],
    ) -> tuple[subprocess.CompletedProcess[str], dict, str]:
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            summary_file = tmpdir / "summary.md"
            state_file.write_text(json.dumps(initial_state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env.get('PATH', '')}"
            env["FAKE_GH_STATE"] = str(state_file)
            env["GITHUB_STEP_SUMMARY"] = str(summary_file)

            proc = subprocess.run(
                [sys.executable, str(CUTOVER_SCRIPT), "--repo", DEFAULT_REPO, *extra_args],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            after_state = json.loads(state_file.read_text(encoding="utf-8"))
            summary = summary_file.read_text(encoding="utf-8") if summary_file.exists() else ""
            return proc, after_state, summary

    def _base_dirty_state(self, *, auto_submission_state: str = "active") -> dict:
        return {
            "codeql_default_setup_state": "configured",
            "workflows": [
                {"id": 469392646, "path": CODEQL_DYNAMIC_WORKFLOW_PATH, "state": "active"},
                {"id": 469392647, "path": AUTO_SUBMISSION_WORKFLOW_PATH, "state": auto_submission_state},
                {"id": 1, "path": ".github/workflows/ci.yml", "state": "active"},
            ],
            "runs": [
                _run(1001, CODEQL_DYNAMIC_WORKFLOW_PATH, status="queued", created_at="2026-12-28T00:01:00Z"),
                _run(1002, AUTO_SUBMISSION_WORKFLOW_PATH, status="in_progress", created_at="2026-12-28T00:02:00Z"),
                _run(1003, AUTO_SUBMISSION_WORKFLOW_PATH, status="queued", created_at="2026-12-28T00:03:00Z"),
                # Repository runs must NEVER be cancelled.
                _run(2001, ".github/workflows/ci.yml", status="queued", created_at="2026-12-28T00:04:00Z"),
                _run(2002, ".github/workflows/codeql.yml", status="in_progress", created_at="2026-12-28T00:05:00Z"),
            ],
            "caches": [
                _cache(10, "Linux-jdk21-temurin-gradle-pr1", "refs/pull/100/merge", size_mib=500),
                _cache(11, "Linux-jdk21-temurin-gradle-pr2", "refs/pull/101/merge", size_mib=600),
                _cache(12, "android-sdk-linux-37", "refs/heads/main", size_mib=1500),
            ],
        }

    def test_dry_run_default_inspects_without_mutating_github_state(self) -> None:
        proc, after, summary = self._run_cli(
            self._base_dirty_state(auto_submission_state="active"),
            ["--dry-run", "--trigger-smoke-runs"],
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(after.get("mutations", []), [])
        self.assertEqual(after.get("cancelled_ids", []), [])
        self.assertEqual(after.get("deleted_cache_ids", []), [])
        self.assertEqual(after.get("dispatched_workflows", []), [])
        self.assertIn("DRY-RUN PREVIEW", proc.stdout)
        self.assertIn("CodeQL Default Setup API state: configured", proc.stdout)
        self.assertIn("queued dynamic/*=2/3", proc.stdout)
        self.assertIn("in_progress dynamic/*=1/2", proc.stdout)
        self.assertIn("Settings -> Code security -> Dependency graph -> Automatic dependency submission", proc.stdout)
        self.assertIn("[dry-run] Would delete cache 10 (non-main-temurin-gradle)", proc.stdout)
        self.assertIn("[dry-run] Would dispatch smoke run: gh workflow run codeql.yml", proc.stdout)
        self.assertIn("DRY-RUN PREVIEW", summary)

    def test_live_cutover_completes_all_steps_and_passes_when_auto_submission_disabled(self) -> None:
        proc, after, summary = self._run_cli(
            self._base_dirty_state(auto_submission_state="disabled_manually"),
            [
                "--no-dry-run",
                "--non-interactive",
                "--trigger-smoke-runs",
                "--smoke-wait-seconds",
                "10",
                "--smoke-poll-interval",
                "1",
            ],
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        # CodeQL Default Setup disabled and verified.
        self.assertEqual(after.get("codeql_default_setup_state"), "not-configured")
        patch_mutations = [m for m in after.get("mutations", []) if m.get("method") == "PATCH"]
        self.assertEqual(len(patch_mutations), 1)
        self.assertEqual(patch_mutations[0]["fields"], {"state": "not-configured"})

        # Only dynamic/* queued and in_progress runs cancelled; .github/workflows/* untouched.
        self.assertEqual(sorted(after.get("cancelled_ids", [])), [1001, 1002, 1003])
        self.assertNotIn(2001, after.get("cancelled_ids", []))
        self.assertNotIn(2002, after.get("cancelled_ids", []))

        # Non-main temurin caches pruned; main SDK cache retained.
        self.assertEqual(sorted(after.get("deleted_cache_ids", [])), [10, 11])
        self.assertNotIn(12, after.get("deleted_cache_ids", []))

        # Both replacement workflows dispatched and verified.
        self.assertEqual(
            after.get("dispatched_workflows"),
            [
                {"workflow": "codeql.yml", "ref": "main"},
                {"workflow": "dependency-submission.yml", "ref": "main"},
            ],
        )
        self.assertIn("Default Setup Cutover Health Summary (PASS)", proc.stdout)
        self.assertIn("Default Setup Cutover Health Summary (PASS)", summary)

    def test_live_cutover_is_idempotent_when_codeql_already_not_configured(self) -> None:
        state = self._base_dirty_state(auto_submission_state="disabled_manually")
        state["codeql_default_setup_state"] = "not-configured"
        state["workflows"][0]["state"] = "disabled_manually"
        state["runs"] = [_run(2001, ".github/workflows/ci.yml", status="queued")]
        state["caches"] = [_cache(12, "android-sdk-linux-37", "refs/heads/main", size_mib=1500)]

        proc, after, _ = self._run_cli(state, ["--no-dry-run", "--non-interactive"])
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(after.get("mutations", []), [])
        self.assertIn("already 'not-configured' (idempotent no-op)", proc.stdout)
        self.assertIn("PASS", proc.stdout)

    def test_live_cutover_reports_action_required_when_auto_submission_still_active(self) -> None:
        proc, after, _ = self._run_cli(
            self._base_dirty_state(auto_submission_state="active"),
            ["--no-dry-run", "--non-interactive"],
        )
        # Still disables CodeQL, drains dynamic runs, and prunes caches, then exits 1 because
        # manual Automatic Dependency Submission toggle is still active.
        self.assertEqual(proc.returncode, 1)
        self.assertEqual(after.get("codeql_default_setup_state"), "not-configured")
        self.assertEqual(sorted(after.get("cancelled_ids", [])), [1001, 1002, 1003])
        self.assertEqual(sorted(after.get("deleted_cache_ids", [])), [10, 11])
        self.assertIn("Settings -> Code security -> Dependency graph -> Automatic dependency submission", proc.stdout)
        self.assertIn("FAIL / ACTION REQUIRED", proc.stdout)

    def test_live_cutover_fails_when_smoke_run_fails(self) -> None:
        state = self._base_dirty_state(auto_submission_state="disabled_manually")
        state["smoke_conclusions"] = {"codeql.yml": "failure", "dependency-submission.yml": "success"}
        proc, _, _ = self._run_cli(
            state,
            [
                "--no-dry-run",
                "--non-interactive",
                "--trigger-smoke-runs",
                "--smoke-wait-seconds",
                "10",
                "--smoke-poll-interval",
                "1",
            ],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("`codeql.yml` (`main`)", proc.stdout)
        self.assertIn("`failure`", proc.stdout)
        self.assertIn("FAIL / ACTION REQUIRED", proc.stdout)

    def test_cli_rejects_non_dynamic_workflow_path_filter(self) -> None:
        proc, _, _ = self._run_cli(
            self._base_dirty_state(),
            ["--workflow-path", ".github/workflows/ci.yml"],
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("must start with 'dynamic/'", proc.stderr)

    def test_runbook_documents_local_cutover_cli_and_preserves_manual_and_rollback_steps(self) -> None:
        self.assertTrue(CUTOVER_DOC.is_file(), f"Missing cutover runbook: {CUTOVER_DOC}")
        content = CUTOVER_DOC.read_text(encoding="utf-8")
        for snippet in (
            "tools/ci/cutover_default_setup.py",
            "--dry-run",
            "--no-dry-run",
            "--trigger-smoke-runs",
            "## Step 1:",
            "## Step 2:",
            "## Step 3:",
            "## Step 4:",
            "## Step 5:",
            "## Rollback",
        ):
            self.assertIn(snippet, content)


if __name__ == "__main__":
    unittest.main()
