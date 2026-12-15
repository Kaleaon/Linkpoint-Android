#!/usr/bin/env python3
"""Unit tests for ruleset drift verification, main push guardrail, and workflows."""

from __future__ import annotations

import copy
import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
RULESET_FILE = REPO_ROOT / ".github/rulesets/main-protection.json"
SHARED_RULESET_FILE = REPO_ROOT / ".github/rulesets/shared-branches-protection.json"
APPLY_SCRIPT = REPO_ROOT / "tools/ci/apply_main_ruleset.sh"
MERGE_CHECK_SCRIPT = REPO_ROOT / "tools/ci/check_main_merge_commit.sh"


class RulesetAndMainGuardrailTest(unittest.TestCase):
    def _run_verify_with_stub_gh(self, live_ruleset: dict) -> subprocess.CompletedProcess[str]:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        shared_ruleset = json.loads(SHARED_RULESET_FILE.read_text(encoding="utf-8"))
        list_payload = json.dumps(
            [
                {
                    "id": 4242,
                    "name": live_ruleset["name"],
                    "target": live_ruleset["target"],
                    "enforcement": live_ruleset["enforcement"],
                },
                {
                    "id": 4243,
                    "name": shared_ruleset["name"],
                    "target": shared_ruleset["target"],
                    "enforcement": shared_ruleset["enforcement"],
                },
            ]
        )
        detail_payload = json.dumps({**live_ruleset, "id": 4242})
        shared_detail_payload = json.dumps({**shared_ruleset, "id": 4243})
        repo_payload = json.dumps({"delete_branch_on_merge": True})
        (tmpdir / "list.json").write_text(list_payload, encoding="utf-8")
        (tmpdir / "detail.json").write_text(detail_payload, encoding="utf-8")
        (tmpdir / "shared_detail.json").write_text(shared_detail_payload, encoding="utf-8")
        (tmpdir / "repo.json").write_text(repo_payload, encoding="utf-8")

        stub_gh = tmpdir / "gh"
        stub_gh.write_text(
            f"""#!/usr/bin/env bash
set -euo pipefail
for arg in "$@"; do
  case "$arg" in
    /repos/*/rulesets)
      cat "{tmpdir}/list.json"
      exit 0
      ;;
    /repos/*/rulesets/4242)
      cat "{tmpdir}/detail.json"
      exit 0
      ;;
    /repos/*/rulesets/4243)
      cat "{tmpdir}/shared_detail.json"
      exit 0
      ;;
    /repos/Kaleaon/Linkpoint-Android)
      cat "{tmpdir}/repo.json"
      exit 0
      ;;
  esac
done
echo "unexpected gh args: $*" >&2
exit 2
""",
            encoding="utf-8",
        )
        stub_gh.chmod(stub_gh.stat().st_mode | stat.S_IXUSR)

        env = os.environ.copy()
        env["PATH"] = f"{tmpdir}:{env.get('PATH', '')}"
        return subprocess.run(
            [str(APPLY_SCRIPT), "--repo", "Kaleaon/Linkpoint-Android", "--verify"],
            cwd=REPO_ROOT,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_apply_main_ruleset_verify_succeeds_for_matching_active_ruleset(self) -> None:
        expected = json.loads(RULESET_FILE.read_text(encoding="utf-8"))
        result = self._run_verify_with_stub_gh(expected)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("Verified active ruleset #4242 (Protect main)", result.stdout)

    def test_apply_main_ruleset_verify_fails_when_pull_request_rule_missing(self) -> None:
        drifted = copy.deepcopy(json.loads(RULESET_FILE.read_text(encoding="utf-8")))
        drifted["rules"] = [r for r in drifted["rules"] if r.get("type") != "pull_request"]

        result = self._run_verify_with_stub_gh(drifted)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("missing rule type pull_request", result.stderr)

    def test_apply_main_ruleset_verify_fails_when_bypass_actors_non_empty(self) -> None:
        drifted = copy.deepcopy(json.loads(RULESET_FILE.read_text(encoding="utf-8")))
        drifted["bypass_actors"] = [
            {"actor_id": 5, "actor_type": "RepositoryRole", "bypass_mode": "always"}
        ]

        result = self._run_verify_with_stub_gh(drifted)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("bypass_actors must be empty", result.stderr)

    def test_check_main_merge_commit_flags_single_parent_and_allows_merge_commit(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        git_env = {
            **os.environ,
            "GIT_AUTHOR_NAME": "Test",
            "GIT_AUTHOR_EMAIL": "test@example.com",
            "GIT_COMMITTER_NAME": "Test",
            "GIT_COMMITTER_EMAIL": "test@example.com",
        }

        def git(*args: str) -> None:
            subprocess.run(["git", *args], cwd=tmpdir, env=git_env, check=True, capture_output=True)

        git("init", "-b", "main")
        (tmpdir / "a.txt").write_text("base\n", encoding="utf-8")
        git("add", "a.txt")
        git("commit", "-m", "initial")

        # Create a single-parent direct commit on main
        (tmpdir / "b.txt").write_text("direct\n", encoding="utf-8")
        git("add", "b.txt")
        git("commit", "-m", "direct push")

        direct_result = subprocess.run(
            [str(MERGE_CHECK_SCRIPT), "HEAD"],
            cwd=tmpdir,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(direct_result.returncode, 0)
        self.assertIn("::error title=Direct push detected on main::", direct_result.stdout)
        self.assertIn("single-parent direct push detected on main", direct_result.stderr)

        # Create a feature branch and merge it with --no-ff (2-parent merge commit)
        git("checkout", "-b", "feature")
        (tmpdir / "c.txt").write_text("feature\n", encoding="utf-8")
        git("add", "c.txt")
        git("commit", "-m", "feature commit")
        git("checkout", "main")
        git("merge", "--no-ff", "feature", "-m", "Merge pull request #1")

        merge_result = subprocess.run(
            [str(MERGE_CHECK_SCRIPT), "HEAD"],
            cwd=tmpdir,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(
            merge_result.returncode,
            0,
            msg=f"Expected exit 0.\nstdout:\n{merge_result.stdout}\nstderr:\n{merge_result.stderr}",
        )
        self.assertIn("is a merge commit with 2 parents", merge_result.stdout)

    def test_workflow_triggers_and_permissions_contracts(self) -> None:
        ci_text = (REPO_ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        self.assertIn("pull_request:", ci_text)
        self.assertIn("merge_group:", ci_text)
        self.assertIn("workflow_dispatch:", ci_text)

        audit_text = (REPO_ROOT / ".github/workflows/ruleset-audit.yml").read_text(encoding="utf-8")
        self.assertIn("schedule:", audit_text)
        self.assertIn("workflow_dispatch:", audit_text)
        self.assertIn("apply_main_ruleset.sh --repo \"${TARGET_REPO}\" --verify", audit_text)
        self.assertNotIn("contents: write", audit_text)

        push_guard_text = (REPO_ROOT / ".github/workflows/main-push-guardrail.yml").read_text(encoding="utf-8")
        self.assertIn("push:", push_guard_text)
        self.assertIn("- main", push_guard_text)
        self.assertIn("check_main_merge_commit.sh", push_guard_text)
        self.assertIn("check_repo_guardrails.sh", push_guard_text)


if __name__ == "__main__":
    unittest.main()
