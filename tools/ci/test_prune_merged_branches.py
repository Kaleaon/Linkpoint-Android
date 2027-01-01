#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_merged_branches.py and tools/ci/prune_merged_branches.sh."""

from __future__ import annotations

import base64
import contextlib
import io
import json
import os
import re
import stat
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from unittest import mock

REPO_ROOT = Path(__file__).resolve().parents[2]
PRUNE_SCRIPT = REPO_ROOT / "tools/ci/prune_merged_branches.sh"
PRUNE_PY_SCRIPT = REPO_ROOT / "tools/ci/prune_merged_branches.py"

sys.path.insert(0, str(REPO_ROOT / "tools/ci"))
import prune_merged_branches  # noqa: E402


class PruneMergedBranchesTest(unittest.TestCase):
    def _git(self, cwd: Path, *args: str) -> str:
        return subprocess.check_output(["git", *args], cwd=cwd, text=True).strip()

    def _commit_file(self, work: Path, filename: str, content: str, message: str) -> str:
        (work / filename).write_text(content, encoding="utf-8")
        self._git(work, "add", filename)
        self._git(work, "commit", "-m", message)
        return self._git(work, "rev-parse", "HEAD")

    def _setup_repo_with_remote(self) -> tuple[Path, Path]:
        base = Path(self.enterContext(tempfile.TemporaryDirectory()))
        remote = base / "remote.git"
        remote.mkdir()
        self._git(remote, "init", "--bare", "-b", "main")

        work = base / "work"
        work.mkdir()
        self._git(work, "init", "-b", "main")
        self._git(work, "config", "user.email", "ci@example.com")
        self._git(work, "config", "user.name", "CI")
        self._git(work, "remote", "add", "origin", str(remote))

        (work / "README.md").write_text("init\n", encoding="utf-8")
        self._git(work, "add", ".")
        self._git(work, "commit", "-m", "initial")
        self._git(work, "push", "-u", "origin", "main")

        # Merged stitch branch
        self._git(work, "checkout", "-b", "stitch/merged-feature")
        (work / "merged.txt").write_text("merged\n", encoding="utf-8")
        self._git(work, "add", ".")
        self._git(work, "commit", "-m", "merged feature")
        self._git(work, "push", "-u", "origin", "stitch/merged-feature")

        self._git(work, "checkout", "main")
        self._git(work, "merge", "--no-ff", "stitch/merged-feature", "-m", "Merge feature")
        self._git(work, "push", "origin", "main")

        # Unmerged stitch branch
        self._git(work, "checkout", "-b", "stitch/open-feature")
        (work / "open.txt").write_text("open\n", encoding="utf-8")
        self._git(work, "add", ".")
        self._git(work, "commit", "-m", "open feature")
        self._git(work, "push", "-u", "origin", "stitch/open-feature")

        # Protected stitch/pr-assets branch (even if pointing at main)
        self._git(work, "checkout", "main")
        self._git(work, "checkout", "-b", "stitch/pr-assets")
        self._git(work, "push", "-u", "origin", "stitch/pr-assets")

        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")
        return remote, work

    def _setup_stale_unmerged_repo(self) -> tuple[Path, dict[str, str]]:
        """Create a repo with stale, recent, open-PR, legacy fix/, and protected branches."""
        base = Path(self.enterContext(tempfile.TemporaryDirectory()))
        remote = base / "remote.git"
        remote.mkdir()
        self._git(remote, "init", "--bare", "-b", "main")

        work = base / "work"
        work.mkdir()
        self._git(work, "init", "-b", "main")
        self._git(work, "config", "user.email", "ci@example.com")
        self._git(work, "config", "user.name", "CI")
        self._git(work, "remote", "add", "origin", str(remote))

        self._commit_file(work, "README.md", "c0\n", "initial")
        self._git(work, "push", "-u", "origin", "main")

        shas: dict[str, str] = {}

        # Branch 1: abandoned stitch branch (will end up 5 commits behind main)
        self._git(work, "checkout", "-b", "stitch/abandoned-old-branch")
        shas["stitch/abandoned-old-branch"] = self._commit_file(work, "old.txt", "old\n", "old work")
        self._git(work, "push", "-u", "origin", "stitch/abandoned-old-branch")

        # Branch 2: legacy fix/* branch (will end up 5 commits behind main)
        self._git(work, "checkout", "main")
        self._git(work, "checkout", "-b", "fix/legacy-stale-branch")
        shas["fix/legacy-stale-branch"] = self._commit_file(work, "fix.txt", "fix\n", "legacy fix")
        self._git(work, "push", "-u", "origin", "fix/legacy-stale-branch")

        # Branch 3: protected stitch/pr-assets (unmerged and 5 commits behind main)
        self._git(work, "checkout", "main")
        self._git(work, "checkout", "-b", "stitch/pr-assets")
        shas["stitch/pr-assets"] = self._commit_file(work, "asset.txt", "img\n", "pr screenshot")
        self._git(work, "push", "-u", "origin", "stitch/pr-assets")

        # Branch 4: stale unmerged branch that STILL has an open PR
        self._git(work, "checkout", "main")
        open_pr_branch = "stitch/raise-minsdk-29-remove-legacy-shims-jm0-567fa696-a484-4b13-8cbf-ad895c5b9d8c"
        self._git(work, "checkout", "-b", open_pr_branch)
        shas[open_pr_branch] = self._commit_file(work, "pr683.txt", "pr683\n", "PR #683 work")
        self._git(work, "push", "-u", "origin", open_pr_branch)

        # Advance main by 3 commits
        self._git(work, "checkout", "main")
        for idx in range(1, 4):
            self._commit_file(work, f"main_{idx}.txt", f"m{idx}\n", f"main commit {idx}")

        # Branch 5: recent unmerged stitch branch (will end up only 2 commits behind main)
        self._git(work, "checkout", "-b", "stitch/recent-branch")
        shas["stitch/recent-branch"] = self._commit_file(work, "recent.txt", "recent\n", "recent work")
        self._git(work, "push", "-u", "origin", "stitch/recent-branch")

        # Advance main by 2 more commits (total 5 behind for old branches, 2 behind for recent)
        self._git(work, "checkout", "main")
        for idx in range(4, 6):
            self._commit_file(work, f"main_{idx}.txt", f"m{idx}\n", f"main commit {idx}")
        self._git(work, "push", "origin", "main")

        self._git(work, "fetch", "--prune", "origin")
        return work, shas

    def test_dry_run_and_idempotent_prune_protect_main_and_pr_assets(self) -> None:
        _, work = self._setup_repo_with_remote()
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")

        dry = subprocess.run(
            [str(PRUNE_SCRIPT), "--open-pr-branches-file", str(open_prs_file), "--dry-run"],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(dry.returncode, 0, msg=dry.stderr)
        self.assertIn("origin/stitch/merged-feature", dry.stdout)
        self.assertNotIn("origin/main", dry.stdout)
        self.assertNotIn("origin/stitch/open-feature", dry.stdout)
        self.assertNotIn("origin/stitch/pr-assets", dry.stdout)

        prune = subprocess.run(
            [str(PRUNE_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(prune.returncode, 0, msg=prune.stderr)
        self.assertIn("Deleted 1/1 merged branch(es)", prune.stdout)

        # Verify remote branches after prune
        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertIn("origin/main", remaining)
        self.assertIn("origin/stitch/open-feature", remaining)
        self.assertIn("origin/stitch/pr-assets", remaining)
        self.assertNotIn("origin/stitch/merged-feature", remaining)

        # Second run is idempotent
        second = subprocess.run(
            [str(PRUNE_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(second.returncode, 0, msg=second.stderr)
        self.assertIn("No merged remote branches", second.stdout)

    def test_merged_mode_preserves_open_pr_branches(self) -> None:
        _, work = self._setup_repo_with_remote()

        # Create a branch whose head is an ancestor of origin/main (i.e. shows up in --merged)
        # while still backing an open PR.
        self._git(work, "checkout", "main")
        self._git(work, "checkout", "-b", "stitch/merged-open-pr")
        self._git(work, "push", "-u", "origin", "stitch/merged-open-pr")
        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/merged-open-pr"]), encoding="utf-8")

        dry = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--open-pr-branches-file",
                str(open_prs_file),
                "--dry-run",
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(dry.returncode, 0, msg=dry.stderr)
        self.assertIn("skipped_open_pr=1", dry.stdout)
        candidate_block = "\n".join(line for line in dry.stdout.splitlines() if line.startswith("  "))
        self.assertIn("origin/stitch/merged-feature", candidate_block)
        self.assertNotIn("origin/stitch/merged-open-pr", candidate_block)

        prune = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--open-pr-branches-file",
                str(open_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(prune.returncode, 0, msg=prune.stderr)
        self.assertIn("Deleted 1/1 merged branch(es)", prune.stdout)

        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/merged-feature", remaining)
        self.assertIn("origin/stitch/merged-open-pr", remaining)

    def test_scheduled_branch_delete_lease_preserves_raced_new_head(self) -> None:
        remote, work = self._setup_repo_with_remote()
        original = self._git(work, "rev-parse", "origin/stitch/merged-feature")
        newer = self._git(work, "rev-parse", "origin/stitch/open-feature")
        self.assertNotEqual(original, newer)
        # Simulate a push after the scheduler fetched its known branch head.
        self._git(remote, "update-ref", "refs/heads/stitch/merged-feature", newer, original)
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        result = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work, capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("stale info", result.stderr)
        self.assertEqual(self._git(remote, "rev-parse", "refs/heads/stitch/merged-feature"), newer)

    def test_scheduled_prune_preserves_branch_when_base_changes_after_fetch(self) -> None:
        remote, work = self._setup_repo_with_remote()
        original = self._git(work, "rev-parse", "origin/stitch/merged-feature")
        main = self._git(work, "rev-parse", "origin/main")
        rewritten = self._git(work, "rev-parse", "origin/main~1")
        self.assertNotEqual(main, rewritten)
        # Simulate a non-fast-forward rewrite of origin/main after fetch.
        self._git(remote, "update-ref", "refs/heads/main", rewritten, main)
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        result = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work, capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("base changed or unavailable", result.stderr)
        self.assertEqual(self._git(remote, "rev-parse", "refs/heads/stitch/merged-feature"), original)

    def test_merged_mode_fails_closed_when_open_prs_cannot_be_verified(self) -> None:
        _, work = self._setup_repo_with_remote()
        # Local bare remote URL is not a GitHub URL and no --repo / --open-pr-branches-file is provided
        result = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("cannot determine GitHub owner/repo", result.stderr)

        # Confirm nothing was deleted
        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertIn("origin/stitch/merged-feature", remaining)

    def test_live_delete_treats_missing_remote_ref_as_warning_and_exits_zero(self) -> None:
        remote, work = self._setup_repo_with_remote()

        # Add a second merged branch and then delete it directly on the bare remote
        # without fetching in the working tree so git push --delete hits "remote ref does not exist".
        self._git(work, "checkout", "main")
        self._git(work, "checkout", "-b", "stitch/already-gone")
        self._git(work, "push", "-u", "origin", "stitch/already-gone")
        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")
        self._git(remote, "branch", "-D", "stitch/already-gone")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")

        result = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--open-pr-branches-file",
                str(open_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertIn("remote ref does not exist", result.stderr)
        self.assertIn("prune_merged_branches warning: failed to delete origin/stitch/already-gone", result.stderr)
        self.assertIn("Deleted 1/2 merged branch(es) on 'origin'.", result.stdout)
        self.assertIn("recover with: git push origin ", result.stdout)

        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/already-gone", remaining)
        self.assertNotIn("origin/stitch/merged-feature", remaining)

    def test_live_delete_propagates_push_error_continues_batch_and_exits_one(self) -> None:
        remote, work = self._setup_repo_with_remote()

        # Create a second merged branch whose deletion will be rejected by the remote hook.
        self._git(work, "checkout", "main")
        self._git(work, "checkout", "-b", "stitch/a-blocked-branch")
        self._git(work, "push", "-u", "origin", "stitch/a-blocked-branch")
        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        merged_sha = self._git(work, "rev-parse", "origin/stitch/merged-feature")

        self._git(remote, "config", "core.hooksPath", str(remote / "hooks"))
        hook = remote / "hooks" / "pre-receive"
        hook.write_text(
            "#!/bin/sh\n"
            "while read oldrev newrev refname; do\n"
            "  if [ \"$refname\" = \"refs/heads/stitch/a-blocked-branch\" ]; then\n"
            "    echo \"ruleset rejection: deletion forbidden\" >&2\n"
            "    exit 1\n"
            "  fi\n"
            "done\n"
            "exit 0\n",
            encoding="utf-8",
        )
        os.chmod(hook, os.stat(hook).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")

        result = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--open-pr-branches-file",
                str(open_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 1)
        self.assertIn("prune_merged_branches error: failed to delete origin/stitch/a-blocked-branch", result.stderr)
        self.assertIn("ruleset rejection: deletion forbidden", result.stderr)
        self.assertNotIn("may already be deleted", result.stderr)
        self.assertIn("Deleted 1/2 merged branch(es) on 'origin'.", result.stdout)
        self.assertIn(
            f"recover with: git push origin {merged_sha}:refs/heads/stitch/merged-feature",
            result.stdout,
        )

        # Verify partial batch succeeded for the unblocked branch and preserved the blocked one.
        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertIn("origin/stitch/a-blocked-branch", remaining)
        self.assertNotIn("origin/stitch/merged-feature", remaining)

    def test_stale_without_pr_dry_run_and_live_deletion_logs_shas_and_preserves_open_pr(self) -> None:
        work, shas = self._setup_stale_unmerged_repo()
        open_pr_branch = "stitch/raise-minsdk-29-remove-legacy-shims-jm0-567fa696-a484-4b13-8cbf-ad895c5b9d8c"
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps([open_pr_branch]), encoding="utf-8")

        dry = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "4",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--dry-run",
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(dry.returncode, 0, msg=dry.stderr)
        self.assertIn("Preserving origin/stitch/abandoned-old-branch", dry.stdout)
        self.assertIn(shas["stitch/abandoned-old-branch"], dry.stdout)
        self.assertNotIn("would delete", dry.stdout)
        for _ in range(2):
            run = subprocess.run(
                [sys.executable, str(PRUNE_PY_SCRIPT), "--prune-stale-without-pr", "--min-commits-behind", "4",
                 "--prefix", "", "--open-pr-branches-file", str(open_prs_file)],
                cwd=work, capture_output=True, text=True, check=False,
            )
            self.assertEqual(run.returncode, 0, msg=run.stderr)
            for branch in ("stitch/abandoned-old-branch", "fix/legacy-stale-branch"):
                self.assertIn(f"Preserving origin/{branch}", run.stdout)
                self.assertEqual(self._git(work, "ls-remote", "origin", f"refs/heads/{branch}").split()[0], shas[branch])

    def test_stale_mode_fails_closed_when_open_prs_cannot_be_verified(self) -> None:
        work, _ = self._setup_stale_unmerged_repo()
        # Local bare remote URL is not a GitHub URL and no --repo / --open-pr-branches-file is provided
        result = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "4",
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("cannot determine GitHub owner/repo", result.stderr)

        # Confirm nothing was deleted
        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertIn("origin/stitch/abandoned-old-branch", remaining)

    def test_rejects_negative_min_commits_behind(self) -> None:
        work, _ = self._setup_stale_unmerged_repo()
        result = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "-1",
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 2)
        self.assertIn("non-negative integer", result.stderr)

    def test_parse_github_repo_variants(self) -> None:
        self.assertEqual(
            prune_merged_branches.parse_github_repo("https://github.com/Kaleaon/Linkpoint-Android.git"),
            "Kaleaon/Linkpoint-Android",
        )
        self.assertEqual(
            prune_merged_branches.parse_github_repo("https://github.com/Kaleaon/Linkpoint-Android"),
            "Kaleaon/Linkpoint-Android",
        )
        self.assertEqual(
            prune_merged_branches.parse_github_repo("git@github.com:Kaleaon/Linkpoint-Android.git"),
            "Kaleaon/Linkpoint-Android",
        )
        self.assertEqual(
            prune_merged_branches.parse_github_repo("ssh://git@github.com/Kaleaon/Linkpoint-Android.git"),
            "Kaleaon/Linkpoint-Android",
        )
        self.assertIsNone(prune_merged_branches.parse_github_repo("/tmp/local-bare.git"))

    def test_fetch_open_pr_branches_via_rest_paginates_and_fails_closed(self) -> None:
        page1 = [{"head": {"ref": f"stitch/pr-{i}"}} for i in range(100)]
        page2 = [{"head": {"ref": "stitch/pr-100"}}]

        class _FakeResponse:
            def __init__(self, payload: object) -> None:
                self._body = json.dumps(payload).encode("utf-8")

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResponse:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        with mock.patch("urllib.request.urlopen", side_effect=[_FakeResponse(page1), _FakeResponse(page2)]):
            refs = prune_merged_branches.fetch_open_pr_branches_via_rest("Kaleaon/Linkpoint-Android", token="tok")
        self.assertEqual(len(refs), 101)
        self.assertIn("stitch/pr-0", refs)
        self.assertIn("stitch/pr-100", refs)

        http_err = urllib.error.HTTPError(
            url="https://api.github.com/repos/Kaleaon/Linkpoint-Android/pulls",
            code=403,
            msg="Forbidden",
            hdrs=None,  # type: ignore[arg-type]
            fp=io.BytesIO(b'{"message": "rate limit"}'),
        )
        with mock.patch("urllib.request.urlopen", side_effect=http_err):
            with self.assertRaises(prune_merged_branches.PruneError):
                prune_merged_branches.fetch_open_pr_branches_via_rest("Kaleaon/Linkpoint-Android", token="tok")

    def test_load_open_pr_branches_from_text_and_json_files(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))

        txt_file = tmpdir / "open.txt"
        txt_file.write_text("# comment\norigin/stitch/branch-a\nstitch/branch-b\n\n", encoding="utf-8")
        self.assertEqual(
            prune_merged_branches.load_open_pr_branches_from_file(txt_file, "origin"),
            {"stitch/branch-a", "stitch/branch-b"},
        )

        json_file = tmpdir / "open.json"
        json_file.write_text(
            json.dumps([{"head": {"ref": "stitch/from-api"}}, "origin/fix/from-list"]),
            encoding="utf-8",
        )
        self.assertEqual(
            prune_merged_branches.load_open_pr_branches_from_file(json_file, "origin"),
            {"stitch/from-api", "fix/from-list"},
        )

    def test_import_build_and_tests_only_survive_merged_and_stale_pruning_with_empty_prefix(self) -> None:
        self.assertIn("import-build", prune_merged_branches.BASE_PROTECTED_BRANCHES)
        self.assertIn("tests-only", prune_merged_branches.BASE_PROTECTED_BRANCHES)

        # Merged pruning with --prefix ""
        _, merged_work = self._setup_repo_with_remote()
        for branch in ("import-build", "tests-only", "misc/merged-unprotected"):
            self._git(merged_work, "checkout", "main")
            self._git(merged_work, "checkout", "-b", branch)
            self._git(merged_work, "push", "-u", "origin", branch)
        self._git(merged_work, "checkout", "main")
        self._git(merged_work, "fetch", "--prune", "origin")

        empty_merged_open_prs = merged_work / "empty_open_prs.json"
        empty_merged_open_prs.write_text("[]", encoding="utf-8")

        merged_res = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prefix",
                "",
                "--open-pr-branches-file",
                str(empty_merged_open_prs),
            ],
            cwd=merged_work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(merged_res.returncode, 0, msg=merged_res.stderr)
        self._git(merged_work, "fetch", "--prune", "origin")
        remaining_merged = self._git(merged_work, "branch", "-r")
        self.assertIn("origin/import-build", remaining_merged)
        self.assertIn("origin/tests-only", remaining_merged)
        self.assertNotIn("origin/misc/merged-unprotected", remaining_merged)

        # Stale unmerged pruning with --prefix "" and no open PRs
        stale_work, _ = self._setup_stale_unmerged_repo()
        initial_sha = self._git(stale_work, "rev-list", "--max-parents=0", "origin/main")
        for branch, fname in (
            ("import-build", "import_build.txt"),
            ("tests-only", "tests_only.txt"),
            ("misc/stale-unprotected", "stale_unprotected.txt"),
        ):
            self._git(stale_work, "checkout", "-b", branch, initial_sha)
            self._commit_file(stale_work, fname, f"{branch}\n", f"commit on {branch}")
            self._git(stale_work, "push", "-u", "origin", branch)
        self._git(stale_work, "checkout", "main")
        self._git(stale_work, "fetch", "--prune", "origin")

        empty_open_prs = stale_work / "empty_open_prs.json"
        empty_open_prs.write_text("[]", encoding="utf-8")

        stale_res = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "4",
                "--prefix",
                "",
                "--open-pr-branches-file",
                str(empty_open_prs),
            ],
            cwd=stale_work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(stale_res.returncode, 0, msg=stale_res.stderr)
        self._git(stale_work, "fetch", "--prune", "origin")
        remaining_stale = self._git(stale_work, "branch", "-r")
        self.assertIn("origin/import-build", remaining_stale)
        self.assertIn("origin/tests-only", remaining_stale)
        self.assertIn("origin/misc/stale-unprotected", remaining_stale)

    def test_import_build_and_tests_only_branches_are_always_protected(self) -> None:
        self.assertIn("import-build", prune_merged_branches.BASE_PROTECTED_BRANCHES)
        self.assertIn("tests-only", prune_merged_branches.BASE_PROTECTED_BRANCHES)
        self.assertTrue(prune_merged_branches.is_protected_branch("import-build", "main"))
        self.assertTrue(prune_merged_branches.is_protected_branch("tests-only", "main"))

        raw_branches = "\n".join(
            [
                "  origin/HEAD -> origin/main",
                "  origin/main",
                "  origin/import-build",
                "  origin/tests-only",
                "  origin/stitch/pr-assets",
                "  origin/stitch/cleanup-me",
            ]
        )
        parsed = prune_merged_branches.parse_remote_branches(
            raw_branches,
            remote="origin",
            base_branch="main",
            prefixes=("",),
        )
        self.assertEqual(parsed, ["stitch/cleanup-me"])

    def test_classify_pr_close_all_guardrails(self) -> None:
        head_sha = "a" * 40
        moved_sha = "b" * 40

        # Same-repo merged PR matching remote ref SHA -> delete_merged_pr
        d_merged = prune_merged_branches.classify_pr_close(
            branch="stitch/feature-a",
            pr_number=1600,
            pr_head_sha=head_sha,
            pr_merged=True,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            current_ref_sha=head_sha,
        )
        self.assertEqual(d_merged.action, "skip_merged_defer")

        # Same-repo closed-unmerged PR matching remote ref SHA -> preserve
        d_closed = prune_merged_branches.classify_pr_close(
            branch="fix/abandoned-pr",
            pr_number=1577,
            pr_head_sha=head_sha,
            pr_merged=False,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            current_ref_sha=head_sha,
        )
        self.assertEqual(d_closed.action, "skip_closed_unmerged")

        # Fork PR or deleted fork (None) -> skip_fork
        for fork_repo in ("Contributor/Linkpoint-Android", None):
            d_fork = prune_merged_branches.classify_pr_close(
                branch="stitch/fork-pr",
                pr_number=1601,
                pr_head_sha=head_sha,
                pr_merged=True,
                head_repo_full_name=fork_repo,
                base_repo_full_name="Kaleaon/Linkpoint-Android",
                current_ref_sha=head_sha,
            )
            self.assertEqual(d_fork.action, "skip_fork")

        # Protected branches -> skip_protected
        for protected in ("main", "master", "HEAD", "import-build", "tests-only", "stitch/pr-assets"):
            d_prot = prune_merged_branches.classify_pr_close(
                branch=protected,
                pr_number=1602,
                pr_head_sha=head_sha,
                pr_merged=True,
                head_repo_full_name="Kaleaon/Linkpoint-Android",
                base_repo_full_name="Kaleaon/Linkpoint-Android",
                current_ref_sha=head_sha,
            )
            self.assertEqual(d_prot.action, "skip_protected", msg=protected)

        # Other open PR on same branch -> skip_open_pr (while ignoring closed PR's own number)
        d_open = prune_merged_branches.classify_pr_close(
            branch="stitch/shared-branch",
            pr_number=1603,
            pr_head_sha=head_sha,
            pr_merged=False,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            other_open_pr_numbers=[1603, 1604],
            current_ref_sha=head_sha,
        )
        self.assertEqual(d_open.action, "skip_open_pr")

        d_self_only = prune_merged_branches.classify_pr_close(
            branch="stitch/shared-branch",
            pr_number=1603,
            pr_head_sha=head_sha,
            pr_merged=True,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            other_open_pr_numbers=[1603],
            current_ref_sha=head_sha,
        )
        self.assertEqual(d_self_only.action, "skip_merged_defer")

        # Already deleted remote ref -> skip_already_deleted
        d_gone = prune_merged_branches.classify_pr_close(
            branch="stitch/already-gone",
            pr_number=1605,
            pr_head_sha=head_sha,
            pr_merged=True,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            current_ref_sha=None,
        )
        self.assertEqual(d_gone.action, "skip_already_deleted")

        # Newer commit pushed after merge -> skip_post_merge_commits
        d_post_merge = prune_merged_branches.classify_pr_close(
            branch="stitch/pr1592",
            pr_number=1592,
            pr_head_sha=head_sha,
            pr_merged=True,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            current_ref_sha=moved_sha,
        )
        self.assertEqual(d_post_merge.action, "skip_post_merge_commits")

        # Newer commit pushed after unmerged close -> skip_sha_mismatch
        d_mismatch = prune_merged_branches.classify_pr_close(
            branch="stitch/pr1577",
            pr_number=1577,
            pr_head_sha=head_sha,
            pr_merged=False,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            current_ref_sha=moved_sha,
        )
        self.assertEqual(d_mismatch.action, "skip_sha_mismatch")

    def test_classify_post_merge_push_cases(self) -> None:
        sha = "c" * 40
        open_pr = prune_merged_branches.PullRequestInfo(
            number=1700,
            state="open",
            head_ref="stitch/active",
            head_sha=sha,
        )
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=1592,
            state="closed",
            head_ref="stitch/pr1592",
            head_sha="a" * 40,
            merged=True,
            merged_at="2026-12-17T10:00:00Z",
        )
        closed_unmerged_pr = prune_merged_branches.PullRequestInfo(
            number=1577,
            state="closed",
            head_ref="stitch/pr1577",
            head_sha="a" * 40,
            merged=False,
            closed_at="2026-12-17T10:00:00Z",
        )

        self.assertEqual(
            prune_merged_branches.classify_post_merge_push(
                branch="stitch/pr1592", pushed_sha=sha, deleted=True
            ).action,
            "skip_deleted_ref",
        )
        self.assertEqual(
            prune_merged_branches.classify_post_merge_push(
                branch="stitch/pr1592", pushed_sha=prune_merged_branches.ZERO_SHA
            ).action,
            "skip_deleted_ref",
        )
        self.assertEqual(
            prune_merged_branches.classify_post_merge_push(
                branch="import-build", pushed_sha=sha, closed_prs=[merged_pr]
            ).action,
            "skip_protected",
        )
        self.assertEqual(
            prune_merged_branches.classify_post_merge_push(
                branch="stitch/active", pushed_sha=sha, open_prs=[open_pr], closed_prs=[merged_pr]
            ).action,
            "skip_open_pr",
        )
        self.assertEqual(
            prune_merged_branches.classify_post_merge_push(
                branch="stitch/pr1577", pushed_sha=sha, closed_prs=[closed_unmerged_pr]
            ).action,
            "skip_no_merged_pr",
        )
        warn = prune_merged_branches.classify_post_merge_push(
            branch="stitch/pr1592", pushed_sha=sha, closed_prs=[merged_pr]
        )
        self.assertEqual(warn.action, "warn_post_merge_push")
        self.assertIsNotNone(warn.pr)
        assert warn.pr is not None
        self.assertEqual(warn.pr.number, 1592)

    def test_classify_reconciliation_branch_protects_post_merge_commits_in_both_modes(self) -> None:
        merged_sha = "1" * 40
        post_merge_sha = "2" * 40
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=1518,
            state="closed",
            head_ref="stitch/resurrected",
            head_sha=merged_sha,
            merged=True,
            merged_at="2026-12-10T00:00:00Z",
        )

        # Exact squash-merged SHA -> delete_merged_pr in merged mode, skipped in stale mode
        d_exact = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/resurrected",
            current_sha=merged_sha,
            is_git_merged=False,
            open_pr_branches=set(),
            closed_prs=[merged_pr],
            stale_mode=False,
        )
        self.assertEqual(d_exact.action, "skip_post_merge_commits")
        for status in ("clean", "conflict", "error"):
            not_landed = prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/resurrected", current_sha=merged_sha, is_git_merged=False,
                open_pr_branches=set(), closed_prs=[merged_pr],
                tree_eval=prune_merged_branches.TreeMergeEvaluation(status=status),
            )
            self.assertEqual(not_landed.action, "skip_post_merge_commits")
        proven = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/resurrected", current_sha=merged_sha, is_git_merged=False,
            open_pr_branches=set(), closed_prs=[merged_pr],
            tree_eval=prune_merged_branches.TreeMergeEvaluation(status="noop"),
        )
        self.assertEqual(proven.action, "delete_merged_pr")


        # Post-merge commit -> skip_post_merge_commits in BOTH merged mode and stale mode (even 800 commits behind)
        for stale_mode in (False, True):
            d_post = prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/resurrected",
                current_sha=post_merge_sha,
                is_git_merged=False,
                open_pr_branches=set(),
                closed_prs=[merged_pr],
                stale_mode=stale_mode,
                commits_behind=800,
                min_commits_behind=500,
            )
            self.assertEqual(d_post.action, "skip_post_merge_commits", msg=f"stale_mode={stale_mode}")

        # Stale PR-less branch >= threshold -> delete_stale_prless
        d_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="fix/ci-compile-sdk-37-1",
            current_sha=post_merge_sha,
            is_git_merged=False,
            open_pr_branches=set(),
            closed_prs=[],
            stale_mode=True,
            commits_behind=550,
            min_commits_behind=500,
        )
        self.assertEqual(d_stale.action, "skip_unmerged_no_pr")

    def test_handle_pr_close_deletes_safe_branch_and_skips_fork_without_api_calls(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        summary = tmpdir / "summary.md"
        head_sha = "d" * 40

        # Fork PR makes zero GitHub API calls
        with mock.patch("urllib.request.urlopen") as mock_open:
            rc = prune_merged_branches.handle_pr_close(
                repo="Kaleaon/Linkpoint-Android",
                pr_number=1610,
                head_ref="stitch/fork-fix",
                head_sha=head_sha,
                head_repo="ForkUser/Linkpoint-Android",
                pr_merged=True,
                summary_file=summary,
            )
        self.assertEqual(rc, 0)
        mock_open.assert_not_called()
        self.assertIn("skip_fork", summary.read_text(encoding="utf-8"))

        # Safe same-repo PR deletes branch and logs 40-char recovery SHA
        summary2 = tmpdir / "summary2.md"

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8") if payload is not None else b""
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        responses = [
            _FakeResp([]),  # GET open PRs for branch
            _FakeResp({"object": {"sha": head_sha}}),  # GET git/ref/heads/...
            _FakeResp(None, status=204),  # DELETE git/refs/heads/...
        ]
        with mock.patch("urllib.request.urlopen", side_effect=responses) as mock_open:
            rc2 = prune_merged_branches.handle_pr_close(
                repo="Kaleaon/Linkpoint-Android",
                pr_number=1611,
                head_ref="stitch/squash-merged-branch",
                head_sha=head_sha,
                head_repo="Kaleaon/Linkpoint-Android",
                pr_merged=True,
                token="tok",
                summary_file=summary2,
            )
        self.assertEqual(rc2, 0)
        self.assertEqual(mock_open.call_count, 2)
        summary_text = summary2.read_text(encoding="utf-8")
        self.assertIn("skip_merged_defer", summary_text)

    def test_closed_unmerged_event_does_not_mutate_and_stacked_base_is_protected(self) -> None:
        summary = Path(self.enterContext(tempfile.TemporaryDirectory())) / "summary.md"
        with mock.patch("urllib.request.urlopen") as mock_open:
            self.assertEqual(prune_merged_branches.handle_pr_close(
                repo="Kaleaon/Linkpoint-Android", pr_number=123, head_ref="dot/unique-work",
                head_sha="a" * 40, head_repo="Kaleaon/Linkpoint-Android", pr_merged=False,
                summary_file=summary,
            ), 0)
        mock_open.assert_not_called()
        self.assertIn("skip_closed_unmerged", summary.read_text())
        refs = prune_merged_branches._extract_pr_head_refs([
            {"head": {"ref": "dot/child"}, "base": {"ref": "dot/unique-work"}},
        ])
        self.assertEqual(refs, {"dot/child", "dot/unique-work"})
        result = prune_merged_branches.classify_reconciliation_branch(
            branch="dot/unique-work", current_sha="a" * 40, is_git_merged=True, open_pr_branches=refs,
        )
        self.assertEqual(result.action, "skip_open_pr")
        event_job = (REPO_ROOT / ".github/workflows/pr-branch-cleanup.yml").read_text().split("post-merge-push-guard:", 1)[0]
        self.assertNotIn("contents: write", event_job)

    def test_handle_pr_close_is_idempotent_on_404_and_fails_closed_on_api_error(self) -> None:
        head_sha = "e" * 40

        class _FakeResp:
            def __init__(self, payload: object) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = 200

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        not_found = urllib.error.HTTPError(
            url="https://api.github.com/repos/Kaleaon/Linkpoint-Android/git/ref/heads/stitch/gone",
            code=404,
            msg="Not Found",
            hdrs=None,  # type: ignore[arg-type]
            fp=io.BytesIO(b'{"message": "Not Found"}'),
        )
        with mock.patch("urllib.request.urlopen", side_effect=[_FakeResp([]), not_found]):
            rc = prune_merged_branches.handle_pr_close(
                repo="Kaleaon/Linkpoint-Android",
                pr_number=1612,
                head_ref="stitch/gone",
                head_sha=head_sha,
                head_repo="Kaleaon/Linkpoint-Android",
                pr_merged=True,
                token="tok",
            )
        self.assertEqual(rc, 0)

        server_err = urllib.error.HTTPError(
            url="https://api.github.com/repos/Kaleaon/Linkpoint-Android/pulls",
            code=500,
            msg="Internal Server Error",
            hdrs=None,  # type: ignore[arg-type]
            fp=io.BytesIO(b'{"message": "boom"}'),
        )
        with mock.patch("urllib.request.urlopen", side_effect=server_err):
            with self.assertRaises(prune_merged_branches.PruneError):
                prune_merged_branches.handle_pr_close(
                    repo="Kaleaon/Linkpoint-Android",
                    pr_number=1613,
                    head_ref="stitch/fail-closed",
                    head_sha=head_sha,
                    head_repo="Kaleaon/Linkpoint-Android",
                    pr_merged=True,
                    token="tok",
                )

    def test_handle_post_merge_push_fast_path_and_warning_comment(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        summary = tmpdir / "push-summary.md"
        pushed_sha = "7" * 40
        merged_sha = "6" * 40

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        # Fast path: branch with active open PR makes only 1 bounded API call and returns 0
        open_pr_payload = [{"number": 1701, "state": "open", "head": {"ref": "stitch/active", "sha": pushed_sha}}]
        with mock.patch("urllib.request.urlopen", side_effect=[_FakeResp(open_pr_payload)]) as mock_open:
            rc_open = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/active",
                pushed_sha=pushed_sha,
                token="tok",
            )
        self.assertEqual(rc_open, 0)
        self.assertEqual(mock_open.call_count, 1)
        req_url = mock_open.call_args_list[0].args[0].full_url
        self.assertIn("per_page=1", req_url)

        # Post-merge push: posts warning comment with commit SHA and follow-up PR instructions, never deletes
        closed_pr_payload = [
            {
                "number": 1592,
                "state": "closed",
                "merged_at": "2026-12-17T09:00:00Z",
                "head": {"ref": "stitch/pr1592", "sha": merged_sha},
            }
        ]
        posted_bodies: list[str] = []

        def _fake_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST":
                assert req.data is not None
                posted_bodies.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 999}, status=201)
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_pr_payload)
            if "/issues/1592/comments" in req.full_url:
                return _FakeResp([])
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        with (
            mock.patch("urllib.request.urlopen", side_effect=_fake_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc_warn = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1592",
                pushed_sha=pushed_sha,
                actor="dev-bot",
                token="tok",
                summary_file=summary,
            )
        self.assertEqual(rc_warn, 0)
        self.assertEqual(len(posted_bodies), 1)
        self.assertIn(pushed_sha, posted_bodies[0])
        self.assertIn("PR #1592", posted_bodies[0])
        self.assertIn("follow-up pull request", posted_bodies[0].lower())
        self.assertIn("cherry-pick", posted_bodies[0])
        self.assertIn(pushed_sha, summary.read_text(encoding="utf-8"))

        # Idempotent retry: skips duplicate comment when marker already exists
        existing_comment = [{"body": posted_bodies[0]}]

        def _fake_urlopen_duplicate(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST":
                raise AssertionError("should not post duplicate comment")
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_pr_payload)
            if "/issues/1592/comments" in req.full_url:
                return _FakeResp(existing_comment)
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        with (
            mock.patch("urllib.request.urlopen", side_effect=_fake_urlopen_duplicate),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc_dup = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1592",
                pushed_sha=pushed_sha,
                token="tok",
            )
        self.assertEqual(rc_dup, 0)

    def test_daily_reconciliation_prunes_squash_merged_and_closed_prs_while_preserving_post_merge_commits(
        self,
    ) -> None:
        work, shas = self._setup_stale_unmerged_repo()
        initial_sha = self._git(work, "rev-list", "--max-parents=0", "origin/main")

        # Squash-merged branch (unmerged in git history, matches merged PR head SHA)
        self._git(work, "checkout", "-b", "stitch/squash-merged-pr", initial_sha)
        squash_sha = self._commit_file(work, "squash.txt", "squash\n", "squash feature")
        self._git(work, "push", "-u", "origin", "stitch/squash-merged-pr")

        # Closed-unmerged non-stitch branch (matches closed PR head SHA)
        self._git(work, "checkout", "-b", "fix/closed-unmerged-pr", initial_sha)
        closed_sha = self._commit_file(work, "closed.txt", "closed\n", "abandoned fix")
        self._git(work, "push", "-u", "origin", "fix/closed-unmerged-pr")

        # Resurrected post-merge branch (5 commits behind main, moved past merged PR head SHA)
        self._git(work, "checkout", "-b", "stitch/resurrected-post-merge", initial_sha)
        merged_head_sha = self._commit_file(work, "part1.txt", "part1\n", "merged part")
        post_merge_sha = self._commit_file(work, "part2.txt", "part2\n", "post-merge bugfix")
        self._git(work, "push", "-u", "origin", "stitch/resurrected-post-merge")

        self._git(work, "checkout", "main")
        self._commit_file(work, "squash.txt", "squash\n", "actual squash content landed")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_pr_branch = "stitch/raise-minsdk-29-remove-legacy-shims-jm0-567fa696-a484-4b13-8cbf-ad895c5b9d8c"
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps([open_pr_branch]), encoding="utf-8")

        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 1590,
                        "state": "closed",
                        "merged_at": "2026-12-16T00:00:00Z",
                        "head": {"ref": "stitch/squash-merged-pr", "sha": squash_sha},
                    },
                    {
                        "number": 1577,
                        "state": "closed",
                        "merged_at": None,
                        "closed_at": "2026-12-15T00:00:00Z",
                        "head": {"ref": "fix/closed-unmerged-pr", "sha": closed_sha},
                    },
                    {
                        "number": 1592,
                        "state": "closed",
                        "merged_at": "2026-12-14T00:00:00Z",
                        "head": {"ref": "stitch/resurrected-post-merge", "sha": merged_head_sha},
                    },
                ]
            ),
            encoding="utf-8",
        )

        # Step 1: Default (merged/closed PR) reconciliation with --prefix ""
        merged_res = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prefix",
                "",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(merged_res.returncode, 0, msg=merged_res.stderr)
        self.assertIn("Deleted 1/1 merged branch(es)", merged_res.stdout)
        self.assertIn("skipped_post_merge_commits=1", merged_res.stdout)
        self.assertIn(f"sha={post_merge_sha}; post-merge commits beyond PR #1592", merged_res.stdout)

        self._git(work, "fetch", "--prune", "origin")
        after_merged = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/squash-merged-pr", after_merged)
        self.assertIn("origin/fix/closed-unmerged-pr", after_merged)
        self.assertIn("origin/stitch/resurrected-post-merge", after_merged)
        self.assertIn("origin/fix/legacy-stale-branch", after_merged)

        # Step 2: Stale PR-less sweep with --prefix "" deletes PR-less stale branches (including fix/*)
        # while STILL preserving stitch/resurrected-post-merge even though it is 5 commits behind main!
        stale_res = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "4",
                "--prefix",
                "",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(stale_res.returncode, 0, msg=stale_res.stderr)
        self.assertIn("No stale unmerged PR-less remote branches", stale_res.stdout)
        self.assertIn("skipped_post_merge_commits=1", stale_res.stdout)

        self._git(work, "fetch", "--prune", "origin")
        after_stale = self._git(work, "branch", "-r")
        self.assertIn("origin/stitch/abandoned-old-branch", after_stale)
        self.assertIn("origin/fix/legacy-stale-branch", after_stale)
        self.assertIn("origin/stitch/resurrected-post-merge", after_stale)
        self.assertIn("origin/fix/closed-unmerged-pr", after_stale)
        self.assertIn(f"origin/{open_pr_branch}", after_stale)
        self.assertIn("origin/stitch/recent-branch", after_stale)
        self.assertIn("origin/stitch/pr-assets", after_stale)
        self.assertIn("origin/main", after_stale)

    def test_workflows_configure_event_cleanup_and_full_prefix_reconciliation(self) -> None:
        pr_cleanup_wf = (REPO_ROOT / ".github/workflows/pr-branch-cleanup.yml").read_text(encoding="utf-8")
        self.assertNotIn("pull_request:", pr_cleanup_wf)
        self.assertNotIn("types: [closed]", pr_cleanup_wf)
        self.assertNotIn("pr-close-cleanup:", pr_cleanup_wf)
        self.assertNotIn("  push:", pr_cleanup_wf)
        self.assertNotIn("branches-ignore:", pr_cleanup_wf)
        self.assertNotIn("pull_request_target", pr_cleanup_wf)
        self.assertIn("contents: write", pr_cleanup_wf)
        self.assertIn("pull-requests: write", pr_cleanup_wf)
        self.assertNotIn("--handle-pr-close", pr_cleanup_wf)
        self.assertNotIn("!github.event.pull_request.merged", pr_cleanup_wf)
        self.assertIn("--handle-post-merge-push", pr_cleanup_wf)
        self.assertIn("cancel-in-progress: false", pr_cleanup_wf)
        self.assertIn("PR_CREATE_TOKEN:", pr_cleanup_wf)
        self.assertIn("secrets.PR_AUTOMATION_TOKEN", pr_cleanup_wf)

        # post-merge-push-guard runs with pull-requests: write, so it must check out the
        # trusted default branch helper script without persisting git credentials.
        post_merge_section = pr_cleanup_wf.split("post-merge-push-guard:", 1)[1]
        post_merge_checkout = post_merge_section.split("Warn on push to already-merged PR branch", 1)[0]
        self.assertIn("Check out default branch helper script", post_merge_checkout)
        self.assertIn("ref: ${{ github.event.repository.default_branch }}", post_merge_checkout)
        self.assertIn("persist-credentials: false", post_merge_checkout)

        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertGreaterEqual(hygiene_wf.count('--prefix ""'), 2)
        self.assertIn("--report-json", hygiene_wf)
        self.assertIn("--recover-from-report", hygiene_wf)
        self.assertIn("--max-recoveries", hygiene_wf)
        self.assertIn("pull-requests: write", hygiene_wf)
        self.assertIn("PR_CREATE_TOKEN:", hygiene_wf)
        self.assertIn("secrets.PR_AUTOMATION_TOKEN", hygiene_wf)
        self.assertIn("render_hygiene_triage_markdown", hygiene_wf)
        self.assertIn("workflow_dispatch:", pr_cleanup_wf)
        self.assertIn("--fetch", post_merge_section)
        self.assertIn("contents: write", post_merge_section)

    def test_evaluate_tree_equivalence_noop_clean_conflict_and_error(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        # 1. Merge-only no-op: squash-merged branch that later merged origin/main
        self._git(work, "checkout", "-b", "stitch/merge-only-noop", base_sha)
        self._commit_file(work, "feature_a.txt", "alpha\n", "feature a")
        # Land the same file on main (simulating squash merge + extra main commit)
        self._git(work, "checkout", "main")
        self._commit_file(work, "feature_a.txt", "alpha\n", "squash merge feature a")
        self._commit_file(work, "main_extra.txt", "extra\n", "extra main commit")
        self._git(work, "push", "origin", "main")
        self._git(work, "checkout", "stitch/merge-only-noop")
        self._git(work, "merge", "--no-ff", "origin/main", "-m", "Merge origin/main")
        self._git(work, "push", "-u", "origin", "stitch/merge-only-noop")

        # 2. Already-landed patch no-op: branch with commit whose diff is already on main
        self._git(work, "checkout", "-b", "stitch/already-landed-noop", base_sha)
        self._commit_file(work, "feature_a.txt", "alpha\n", "already landed patch")
        self._git(work, "push", "-u", "origin", "stitch/already-landed-noop")

        # 3. Non-empty clean diff
        self._git(work, "checkout", "-b", "stitch/clean-diff", base_sha)
        self._commit_file(work, "clean_fix.txt", "fix\n", "clean review fix")
        self._git(work, "push", "-u", "origin", "stitch/clean-diff")

        # 4. Conflicting diff
        self._git(work, "checkout", "-b", "stitch/conflict-diff", base_sha)
        self._commit_file(work, "feature_a.txt", "conflicting content\n", "conflicting change")
        self._git(work, "push", "-u", "origin", "stitch/conflict-diff")

        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        ev_merge_noop = prune_merged_branches.evaluate_tree_equivalence(
            "origin/main", "origin/stitch/merge-only-noop", cwd=work
        )
        self.assertEqual(ev_merge_noop.status, "noop")
        self.assertTrue(ev_merge_noop.is_noop)
        self.assertEqual(ev_merge_noop.merged_tree_oid, ev_merge_noop.base_tree_oid)

        ev_landed_noop = prune_merged_branches.evaluate_tree_equivalence(
            "origin/main", "origin/stitch/already-landed-noop", cwd=work
        )
        self.assertEqual(ev_landed_noop.status, "noop")
        self.assertTrue(ev_landed_noop.is_noop)

        ev_clean = prune_merged_branches.evaluate_tree_equivalence(
            "origin/main", "origin/stitch/clean-diff", cwd=work
        )
        self.assertEqual(ev_clean.status, "clean")
        self.assertTrue(ev_clean.is_clean_diff)
        self.assertNotEqual(ev_clean.merged_tree_oid, ev_clean.base_tree_oid)

        ev_conflict = prune_merged_branches.evaluate_tree_equivalence(
            "origin/main", "origin/stitch/conflict-diff", cwd=work
        )
        self.assertEqual(ev_conflict.status, "conflict")
        self.assertTrue(ev_conflict.is_conflict)
        self.assertFalse(ev_conflict.is_noop)

        ev_error = prune_merged_branches.evaluate_tree_equivalence(
            "origin/main", "origin/stitch/does-not-exist", cwd=work
        )
        self.assertEqual(ev_error.status, "error")
        self.assertFalse(ev_error.is_noop)

    def test_classify_reconciliation_branch_noop_and_fail_closed(self) -> None:
        merged_sha = "1" * 40
        moved_sha = "2" * 40
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=1898,
            state="closed",
            head_ref="stitch/merged-pr",
            head_sha=merged_sha,
            merged=True,
            merged_at="2026-12-18T16:44:33Z",
        )
        closed_pr = prune_merged_branches.PullRequestInfo(
            number=1577,
            state="closed",
            head_ref="stitch/closed-pr",
            head_sha=merged_sha,
            merged=False,
            closed_at="2026-12-10T00:00:00Z",
        )
        noop_eval = prune_merged_branches.TreeMergeEvaluation(
            status="noop", merged_tree_oid="a" * 40, base_tree_oid="a" * 40
        )
        clean_eval = prune_merged_branches.TreeMergeEvaluation(
            status="clean", merged_tree_oid="b" * 40, base_tree_oid="a" * 40
        )
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(
            status="conflict", base_tree_oid="a" * 40, detail="CONFLICT"
        )
        error_eval = prune_merged_branches.TreeMergeEvaluation(status="error", detail="git error")

        # Merged PR + noop -> delete_post_merge_noop (skipped in stale_mode)
        self.assertEqual(
            prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/merged-pr",
                current_sha=moved_sha,
                is_git_merged=False,
                open_pr_branches=set(),
                closed_prs=[merged_pr],
                stale_mode=False,
                tree_eval=noop_eval,
            ).action,
            "delete_post_merge_noop",
        )
        self.assertEqual(
            prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/merged-pr",
                current_sha=moved_sha,
                is_git_merged=False,
                open_pr_branches=set(),
                closed_prs=[merged_pr],
                stale_mode=True,
                tree_eval=noop_eval,
            ).action,
            "skip_handled_by_pr_reconciliation",
        )

        # Closed PR + noop -> delete_closed_pr_noop (skipped in stale_mode)
        self.assertEqual(
            prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/closed-pr",
                current_sha=moved_sha,
                is_git_merged=False,
                open_pr_branches=set(),
                closed_prs=[closed_pr],
                stale_mode=False,
                tree_eval=noop_eval,
            ).action,
            "delete_closed_pr_noop",
        )
        self.assertEqual(
            prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/closed-pr",
                current_sha=moved_sha,
                is_git_merged=False,
                open_pr_branches=set(),
                closed_prs=[closed_pr],
                stale_mode=True,
                tree_eval=noop_eval,
            ).action,
            "skip_handled_by_pr_reconciliation",
        )

        # Fail closed on clean, conflict, error, or None
        for ev in (clean_eval, conflict_eval, error_eval, None):
            self.assertEqual(
                prune_merged_branches.classify_reconciliation_branch(
                    branch="stitch/merged-pr",
                    current_sha=moved_sha,
                    is_git_merged=False,
                    open_pr_branches=set(),
                    closed_prs=[merged_pr],
                    tree_eval=ev,
                ).action,
                "skip_post_merge_commits",
            )
            self.assertEqual(
                prune_merged_branches.classify_reconciliation_branch(
                    branch="stitch/closed-pr",
                    current_sha=moved_sha,
                    is_git_merged=False,
                    open_pr_branches=set(),
                    closed_prs=[closed_pr],
                    tree_eval=ev,
                ).action,
                "skip_sha_mismatch",
            )

    def test_reconciliation_prunes_post_merge_and_closed_noops_and_renders_triage_report(self) -> None:
        _, work = self._setup_repo_with_remote()
        # Delete the default merged-feature branch first so counts are isolated to this test.
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        # Land base files on main to simulate squash-merged PRs and later main commits
        self._git(work, "checkout", "-b", "stitch/merge-only-noop", base_sha)
        pr1_head = self._commit_file(work, "pr1.txt", "pr1\n", "pr1 commit")

        self._git(work, "checkout", "-b", "stitch/already-landed-noop", base_sha)
        pr2_head = self._commit_file(work, "pr2.txt", "pr2\n", "pr2 commit")
        pr2_post_sha = self._commit_file(work, "pr2_fix.txt", "pr2 fix\n", "already landed fix")
        self._git(work, "push", "-u", "origin", "stitch/already-landed-noop")

        self._git(work, "checkout", "-b", "stitch/closed-pr-noop", base_sha)
        pr3_head = self._commit_file(work, "pr3.txt", "pr3\n", "closed pr commit")
        pr3_moved_sha = self._commit_file(work, "pr3_more.txt", "pr3 more\n", "already on main")
        self._git(work, "push", "-u", "origin", "stitch/closed-pr-noop")

        self._git(work, "checkout", "-b", "stitch/post-merge-clean", base_sha)
        pr4_head = self._commit_file(work, "pr4.txt", "pr4\n", "pr4 commit")
        pr4_post_sha = self._commit_file(work, "pr4_review_fix.txt", "review fix\n", "clean post-merge fix")
        self._git(work, "push", "-u", "origin", "stitch/post-merge-clean")

        self._git(work, "checkout", "-b", "stitch/post-merge-conflict", base_sha)
        pr5_head = self._commit_file(work, "pr5.txt", "pr5\n", "pr5 commit")
        pr5_post_sha = self._commit_file(work, "conflict.txt", "branch version\n", "conflicting post-merge fix")
        self._git(work, "push", "-u", "origin", "stitch/post-merge-conflict")

        self._git(work, "checkout", "-b", "stitch/closed-pr-1577", base_sha)
        pr1577_head = self._commit_file(work, "pr1577.txt", "old\n", "closed pr 1577")
        pr1577_moved_sha = self._commit_file(work, "conflict.txt", "pr1577 conflict\n", "pr1577 newer commit")
        self._git(work, "push", "-u", "origin", "stitch/closed-pr-1577")

        # Advance main with squash-merged contents of pr1, pr2+pr2_fix, pr3+pr3_more, pr4, pr5, and conflict.txt
        self._git(work, "checkout", "main")
        self._commit_file(work, "pr1.txt", "pr1\n", "squash pr1")
        self._commit_file(work, "pr2.txt", "pr2\n", "squash pr2")
        self._commit_file(work, "pr2_fix.txt", "pr2 fix\n", "landed pr2 fix")
        self._commit_file(work, "pr3.txt", "pr3\n", "landed pr3")
        self._commit_file(work, "pr3_more.txt", "pr3 more\n", "landed pr3 more")
        self._commit_file(work, "pr4.txt", "pr4\n", "squash pr4")
        self._commit_file(work, "pr5.txt", "pr5\n", "squash pr5")
        self._commit_file(work, "conflict.txt", "main version\n", "main conflict file")
        self._git(work, "push", "origin", "main")

        # Merge origin/main into stitch/merge-only-noop to create a merge-only no-op branch
        self._git(work, "checkout", "stitch/merge-only-noop")
        self._git(work, "merge", "--no-ff", "origin/main", "-m", "Merge origin/main")
        pr1_merge_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/merge-only-noop")

        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {"number": 2001, "state": "closed", "merged_at": "2026-12-18T00:00:00Z", "head": {"ref": "stitch/merge-only-noop", "sha": pr1_head}},
                    {"number": 2002, "state": "closed", "merged_at": "2026-12-18T00:00:00Z", "head": {"ref": "stitch/already-landed-noop", "sha": pr2_head}},
                    {"number": 2003, "state": "closed", "merged_at": None, "closed_at": "2026-12-18T00:00:00Z", "head": {"ref": "stitch/closed-pr-noop", "sha": pr3_head}},
                    {"number": 1898, "state": "closed", "merged_at": "2026-12-18T00:00:00Z", "head": {"ref": "stitch/post-merge-clean", "sha": pr4_head}},
                    {"number": 1899, "state": "closed", "merged_at": "2026-12-18T00:00:00Z", "head": {"ref": "stitch/post-merge-conflict", "sha": pr5_head}},
                    {"number": 1577, "state": "closed", "merged_at": None, "closed_at": "2026-12-10T00:00:00Z", "head": {"ref": "stitch/closed-pr-1577", "sha": pr1577_head}},
                ]
            ),
            encoding="utf-8",
        )

        dry_report_path = work / "dry_report.json"
        dry = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prefix",
                "",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
                "--report-json",
                str(dry_report_path),
                "--dry-run",
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(dry.returncode, 0, msg=dry.stderr)
        self.assertIn("Dry-run: 3 merged branch(es) eligible", dry.stdout)
        self.assertIn("reason=delete_post_merge_noop", dry.stdout)
        self.assertIn("reason=delete_closed_pr_noop", dry.stdout)

        dry_report = json.loads(dry_report_path.read_text(encoding="utf-8"))
        self.assertEqual(dry_report["eligible_by_reason"]["delete_post_merge_noop"], 2)
        self.assertEqual(dry_report["eligible_by_reason"]["delete_closed_pr_noop"], 1)

        live_report_path = work / "live_report.json"
        live = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prefix",
                "",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
                "--report-json",
                str(live_report_path),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(live.returncode, 0, msg=live.stderr)
        self.assertIn("Deleted 3/3 merged branch(es)", live.stdout)
        # Verify 40-char recovery SHAs logged for all deleted no-ops
        self.assertIn(f"git push origin {pr1_merge_sha}:refs/heads/stitch/merge-only-noop", live.stdout)
        self.assertIn(f"git push origin {pr2_post_sha}:refs/heads/stitch/already-landed-noop", live.stdout)
        self.assertIn(f"git push origin {pr3_moved_sha}:refs/heads/stitch/closed-pr-noop", live.stdout)

        # Verify remote branches after live deletion
        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/merge-only-noop", remaining)
        self.assertNotIn("origin/stitch/already-landed-noop", remaining)
        self.assertNotIn("origin/stitch/closed-pr-noop", remaining)
        self.assertIn("origin/stitch/post-merge-clean", remaining)
        self.assertIn("origin/stitch/post-merge-conflict", remaining)
        self.assertIn("origin/stitch/closed-pr-1577", remaining)

        # Verify triage report JSON and rendered Markdown
        live_report = json.loads(live_report_path.read_text(encoding="utf-8"))
        self.assertEqual(live_report["deleted_by_reason"]["delete_post_merge_noop"], 2)
        self.assertEqual(live_report["deleted_by_reason"]["delete_closed_pr_noop"], 1)
        triage_md = "\n".join(prune_merged_branches.render_hygiene_triage_markdown(live_report, dry_run=False))
        self.assertIn("Deleted post-merge no-op branches (`delete_post_merge_noop`):** `2`", triage_md)
        self.assertIn("Deleted closed-PR no-op branches (`delete_closed_pr_noop`):** `1`", triage_md)
        self.assertIn("##### Cleanly Recoverable Post-Merge Branches (1)", triage_md)
        self.assertIn("##### Conflicting / Manual-Rebase Post-Merge Branches (1)", triage_md)
        self.assertIn("##### Closed-PR SHA-Mismatch Branches (1)", triage_md)
        self.assertIn(f"| #1898 | `stitch/post-merge-clean` | `{pr4_post_sha}` |", triage_md)
        self.assertIn(f"| #1899 | `stitch/post-merge-conflict` | `{pr5_post_sha}` |", triage_md)
        self.assertIn(f"| #1577 | `stitch/closed-pr-1577` | `{pr1577_moved_sha}` |", triage_md)

    def test_handle_post_merge_push_noop_clean_recovery_idempotent_dry_run_and_conflict(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        # Create 3 post-merge branches: noop, clean fix, and conflicting fix
        self._git(work, "checkout", "-b", "stitch/pr1898", base_sha)
        pr1898_merged_sha = self._commit_file(work, "base1898.txt", "base\n", "pr1898 original")
        pr1898_clean_sha = self._commit_file(work, "review_fix.txt", "fix +163/-10\n", "review fix")
        self._git(work, "push", "-u", "origin", "stitch/pr1898")

        self._git(work, "checkout", "-b", "stitch/pr1899", base_sha)
        pr1899_merged_sha = self._commit_file(work, "base1899.txt", "base\n", "pr1899 original")
        pr1899_conflict_sha = self._commit_file(work, "shared.txt", "branch conflict\n", "conflicting fix")
        self._git(work, "push", "-u", "origin", "stitch/pr1899")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base1898.txt", "base\n", "squash pr1898")
        self._commit_file(work, "base1899.txt", "base\n", "squash pr1899")
        self._commit_file(work, "shared.txt", "main version\n", "main shared")
        self._git(work, "push", "origin", "main")

        # No-op branch: merges origin/main cleanly with zero tree diff
        self._git(work, "checkout", "-b", "stitch/pr1900", base_sha)
        pr1900_merged_sha = self._commit_file(work, "base1898.txt", "base\n", "pr1900 original")
        self._git(work, "merge", "--no-ff", "origin/main", "-m", "Merge origin/main")
        pr1900_noop_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/pr1900")
        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        # 1. No-op push: skips warning comment and makes zero POST calls
        closed_1900 = [
            {"number": 1900, "state": "closed", "merged_at": "2026-12-18T16:00:00Z", "head": {"ref": "stitch/pr1900", "sha": pr1900_merged_sha}}
        ]

        def _noop_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST":
                raise AssertionError(f"no-op push should not POST: {req.full_url}")
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_1900)
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        noop_summary = work / "noop_summary.md"
        with mock.patch("urllib.request.urlopen", side_effect=_noop_urlopen):
            rc_noop = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1900",
                pushed_sha=pr1900_noop_sha,
                token="tok",
                cwd=work,
                summary_file=noop_summary,
            )
        self.assertEqual(rc_noop, 0)
        self.assertIn("No-Op Skipped", noop_summary.read_text(encoding="utf-8"))

        # 2. Clean non-empty push in dry-run mode: no branch pushed, no POST calls
        closed_1898 = [
            {"number": 1898, "state": "closed", "merged_at": "2026-12-18T16:44:33Z", "head": {"ref": "stitch/pr1898", "sha": pr1898_merged_sha}}
        ]

        def _dry_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST":
                raise AssertionError(f"dry-run should not POST: {req.full_url}")
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_1898)
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        dry_summary = work / "dry_recovery_summary.md"
        with mock.patch("urllib.request.urlopen", side_effect=_dry_urlopen):
            rc_dry = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1898",
                pushed_sha=pr1898_clean_sha,
                token="tok",
                pr_create_token="pr-tok",
                dry_run=True,
                cwd=work,
                summary_file=dry_summary,
            )
        self.assertEqual(rc_dry, 0)
        self.assertIn("dry-run: would push recovery commit to `follow-up/pr-1898`", dry_summary.read_text(encoding="utf-8"))
        self._git(work, "fetch", "--prune", "origin")
        self.assertNotIn("origin/follow-up/pr-1898", self._git(work, "branch", "-r"))

        # 3. Clean non-empty push in live mode: pushes follow-up/pr-1898, opens draft PR, links it on PR #1898
        created_prs: list[dict[str, object]] = []
        posted_comments: list[str] = []

        def _live_clean_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                assert req.data is not None
                payload = json.loads(req.data.decode("utf-8"))
                created_prs.append(payload)
                return _FakeResp(
                    {"number": 2100, "html_url": "https://github.com/Kaleaon/Linkpoint-Android/pull/2100"},
                    status=201,
                )
            if req.method == "POST" and "/issues/1898/comments" in req.full_url:
                assert req.data is not None
                posted_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 777}, status=201)
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_1898)
            if "/git/ref/heads/follow-up/pr-1898" in req.full_url:
                raise urllib.error.HTTPError(
                    url=req.full_url,
                    code=404,
                    msg="Not Found",
                    hdrs=None,  # type: ignore[arg-type]
                    fp=io.BytesIO(b'{"message": "Not Found"}'),
                )
            if "/issues/1898/comments" in req.full_url:
                return _FakeResp([])
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        live_summary = work / "live_recovery_summary.md"
        with mock.patch("urllib.request.urlopen", side_effect=_live_clean_urlopen):
            rc_live = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1898",
                pushed_sha=pr1898_clean_sha,
                actor="dev-bot",
                token="tok",
                pr_create_token="pr-tok",
                cwd=work,
                summary_file=live_summary,
            )
        self.assertEqual(rc_live, 0)
        self.assertEqual(len(created_prs), 1)
        self.assertEqual(created_prs[0]["head"], "follow-up/pr-1898")
        self.assertEqual(created_prs[0]["base"], "main")
        self.assertTrue(created_prs[0]["draft"])
        self.assertEqual(len(posted_comments), 1)
        self.assertIn("#2100", posted_comments[0])
        self.assertIn("follow-up/pr-1898", posted_comments[0])

        # Verify follow-up/pr-1898 was pushed to bare remote with exact recovered file on top of main
        self._git(work, "fetch", "--prune", "origin")
        self.assertIn("origin/follow-up/pr-1898", self._git(work, "branch", "-r"))
        recovered_content = self._git(work, "show", "origin/follow-up/pr-1898:review_fix.txt")
        self.assertEqual(recovered_content, "fix +163/-10")
        parent_sha = self._git(work, "rev-parse", "origin/follow-up/pr-1898^")
        self.assertEqual(parent_sha, self._git(work, "rev-parse", "origin/main"))

        # 4. Idempotent repeat push: existing open draft PR #2100 is reused, no second PR opened
        repeat_comments: list[str] = []

        def _idempotent_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                raise AssertionError("must not create duplicate draft PR")
            if req.method == "POST" and "/issues/1898/comments" in req.full_url:
                assert req.data is not None
                repeat_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 778}, status=201)
            if "state=open" in req.full_url and "follow-up" in req.full_url:
                return _FakeResp([{"number": 2100, "state": "open", "head": {"ref": "follow-up/pr-1898", "sha": "a" * 40}}])
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_1898)
            if "/issues/1898/comments" in req.full_url:
                return _FakeResp([{"body": posted_comments[0]}])
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        with mock.patch("urllib.request.urlopen", side_effect=_idempotent_urlopen):
            rc_idem = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1898",
                pushed_sha=pr1898_clean_sha,
                token="tok",
                cwd=work,
            )
        self.assertEqual(rc_idem, 0)
        self.assertEqual(len(repeat_comments), 0)

        # 5. Conflicting push: preserves branch, creates zero draft PRs, posts manual-rebase warning
        closed_1899 = [
            {"number": 1899, "state": "closed", "merged_at": "2026-12-18T16:44:33Z", "head": {"ref": "stitch/pr1899", "sha": pr1899_merged_sha}}
        ]
        conflict_comments: list[str] = []

        def _conflict_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                raise AssertionError("conflicting push must not create draft PR")
            if req.method == "POST" and "/issues/1899/comments" in req.full_url:
                assert req.data is not None
                conflict_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 779}, status=201)
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_1899)
            if "/issues/1899/comments" in req.full_url:
                return _FakeResp([])
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        with (
            mock.patch("urllib.request.urlopen", side_effect=_conflict_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc_conflict = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr1899",
                pushed_sha=pr1899_conflict_sha,
                token="tok",
                cwd=work,
            )
        self.assertEqual(rc_conflict, 0)
        self.assertEqual(len(conflict_comments), 1)
        self.assertIn("Conflicts with `origin/main`", conflict_comments[0])
        self.assertIn("cherry-pick", conflict_comments[0])
        self._git(work, "fetch", "--prune", "origin")
        self.assertNotIn("origin/follow-up/pr-1899", self._git(work, "branch", "-r"))

    def test_handle_post_merge_push_http_403_falls_back_to_compare_link_comment_and_is_idempotent(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2041", base_sha)
        pr2041_merged_sha = self._commit_file(work, "base2041.txt", "base\n", "pr2041 original")
        pr2041_clean_sha = self._commit_file(work, "recovery_2041.txt", "follow-up fix\n", "post-merge fix")
        self._git(work, "push", "-u", "origin", "stitch/pr2041")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2041.txt", "base\n", "squash pr2041")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        closed_2041 = [
            {
                "number": 2041,
                "state": "closed",
                "merged_at": "2026-12-20T00:00:00Z",
                "head": {"ref": "stitch/pr2041", "sha": pr2041_merged_sha},
            }
        ]
        expected_compare_url = (
            "https://github.com/Kaleaon/Linkpoint-Android/compare/main...follow-up/pr-2041?expand=1"
        )
        api_403_message = "GitHub Actions is not permitted to create or approve pull requests."
        posted_comments: list[str] = []
        deleted_refs: list[str] = []

        def _403_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                raise urllib.error.HTTPError(
                    url=req.full_url,
                    code=403,
                    msg="Forbidden",
                    hdrs=None,  # type: ignore[arg-type]
                    fp=io.BytesIO(json.dumps({"message": api_403_message}).encode("utf-8")),
                )
            if req.method == "DELETE" and "/git/refs/heads/follow-up/pr-2041" in req.full_url:
                deleted_refs.append(req.full_url)
                return _FakeResp({}, status=204)
            if req.method == "POST" and "/issues/2041/comments" in req.full_url:
                assert req.data is not None
                posted_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 901}, status=201)
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_2041)
            if "/git/ref/heads/follow-up/pr-2041" in req.full_url:
                raise urllib.error.HTTPError(
                    url=req.full_url,
                    code=404,
                    msg="Not Found",
                    hdrs=None,  # type: ignore[arg-type]
                    fp=io.BytesIO(b'{"message": "Not Found"}'),
                )
            if "/issues/2041/comments" in req.full_url:
                return _FakeResp([])
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        summary_path = work / "http403_summary.md"
        stdout_buf = io.StringIO()
        with (
            mock.patch("urllib.request.urlopen", side_effect=_403_urlopen),
            contextlib.redirect_stdout(stdout_buf),
        ):
            rc = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr2041",
                pushed_sha=pr2041_clean_sha,
                actor="dev-bot",
                token="tok",
                pr_create_token="pr-tok",
                cwd=work,
                summary_file=summary_path,
            )

        self.assertEqual(rc, 0)
        self.assertEqual(len(deleted_refs), 0, "recovery refs must be preserved on HTTP 403")
        stdout_text = stdout_buf.getvalue()
        self.assertIn("::warning title=Draft recovery PR blocked on stitch/pr2041::", stdout_text)
        self.assertIn(api_403_message, stdout_text)
        self.assertIn(expected_compare_url, stdout_text)
        self.assertIn("Preserved recovery branch 'follow-up/pr-2041'", stdout_text)

        self.assertEqual(len(posted_comments), 1)
        comment_body = posted_comments[0]
        self.assertIn(f"<!-- post-merge-push-guard:stitch/pr2041:{pr2041_clean_sha} -->", comment_body)
        self.assertIn("The recovery branch", comment_body)
        self.assertIn("HTTP 403", comment_body)
        self.assertIn(expected_compare_url, comment_body)
        self.assertIn(api_403_message, comment_body)

        summary_text = summary_path.read_text(encoding="utf-8")
        self.assertIn("preserved recovery branch `follow-up/pr-2041`", summary_text)
        self.assertIn("HTTP 403", summary_text)
        self.assertIn(expected_compare_url, summary_text)

        self._git(work, "fetch", "--prune", "origin")
        pushed_follow_up_sha = self._git(work, "rev-parse", "origin/follow-up/pr-2041")

        # Repeat push when follow-up/pr-2041 already existed before the run: reuses existing ref
        # without pushing or deleting it and posts no duplicate comment.
        repeat_comments: list[str] = []

        def _repeat_403_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                raise urllib.error.HTTPError(
                    url=req.full_url,
                    code=403,
                    msg="Forbidden",
                    hdrs=None,  # type: ignore[arg-type]
                    fp=io.BytesIO(json.dumps({"message": api_403_message}).encode("utf-8")),
                )
            if req.method == "DELETE":
                raise AssertionError("must not delete a pre-existing follow-up/pr-2041 ref on HTTP 403")
            if req.method == "POST" and "/issues/2041/comments" in req.full_url:
                assert req.data is not None
                repeat_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 902}, status=201)
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_2041)
            if "/git/ref/heads/follow-up/pr-2041" in req.full_url:
                return _FakeResp({"object": {"sha": pushed_follow_up_sha}})
            if "/issues/2041/comments" in req.full_url:
                return _FakeResp([{"body": comment_body}])
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        with (
            mock.patch("urllib.request.urlopen", side_effect=_repeat_403_urlopen),
            mock.patch.object(
                prune_merged_branches,
                "push_recovery_branch",
                side_effect=AssertionError("must reuse existing follow-up/pr-2041 ref without pushing again"),
            ),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc_repeat = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr2041",
                pushed_sha=pr2041_clean_sha,
                actor="dev-bot",
                token="tok",
                pr_create_token="pr-tok",
                cwd=work,
            )

        self.assertEqual(rc_repeat, 0)
        self.assertEqual(len(repeat_comments), 0)

    def test_handle_post_merge_push_reraises_non_403_pr_creation_errors(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2042", base_sha)
        pr2042_merged_sha = self._commit_file(work, "base2042.txt", "base\n", "pr2042 original")
        pr2042_clean_sha = self._commit_file(work, "recovery_2042.txt", "follow-up fix\n", "post-merge fix")
        self._git(work, "push", "-u", "origin", "stitch/pr2042")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2042.txt", "base\n", "squash pr2042")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        closed_2042 = [
            {
                "number": 2042,
                "state": "closed",
                "merged_at": "2026-12-20T00:00:00Z",
                "head": {"ref": "stitch/pr2042", "sha": pr2042_merged_sha},
            }
        ]

        for error_code, error_msg in ((422, "Validation Failed"), (500, "Internal Server Error")):
            with self.subTest(http_status=error_code):
                def _error_urlopen(
                    req: urllib.request.Request,
                    timeout: int = 30,
                    *,
                    code: int = error_code,
                    msg: str = error_msg,
                ) -> _FakeResp:
                    if req.method == "POST" and req.full_url.endswith("/pulls"):
                        raise urllib.error.HTTPError(
                            url=req.full_url,
                            code=code,
                            msg=msg,
                            hdrs=None,  # type: ignore[arg-type]
                            fp=io.BytesIO(json.dumps({"message": msg}).encode("utf-8")),
                        )
                    if req.method == "POST" and "/issues/2042/comments" in req.full_url:
                        raise AssertionError(f"HTTP {code} must re-raise before posting comments")
                    if "state=open" in req.full_url:
                        return _FakeResp([])
                    if "state=closed" in req.full_url:
                        return _FakeResp(closed_2042)
                    if "/git/ref/heads/follow-up/pr-2042" in req.full_url:
                        return _FakeResp({"object": {"sha": "b" * 40}})
                    raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

                with (
                    mock.patch("urllib.request.urlopen", side_effect=_error_urlopen),
                    self.assertRaises(prune_merged_branches.PruneError) as ctx,
                ):
                    prune_merged_branches.handle_post_merge_push(
                        repo="Kaleaon/Linkpoint-Android",
                        branch="stitch/pr2042",
                        pushed_sha=pr2042_clean_sha,
                        token="tok",
                        pr_create_token="pr-tok",
                        cwd=work,
                    )

                self.assertEqual(ctx.exception.http_status, error_code)
                self.assertIn(f"HTTP {error_code}", str(ctx.exception))

    def test_pr_branch_cleanup_workflow_uses_disjoint_job_concurrency_groups(self) -> None:
        workflow_path = REPO_ROOT / ".github/workflows/pr-branch-cleanup.yml"
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            "puts JSON.generate(wf)"
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(workflow_path)],
            capture_output=True,
            text=True,
            check=True,
        )
        workflow = json.loads(proc.stdout)

        self.assertNotIn(
            "concurrency",
            workflow,
            "pr-branch-cleanup.yml must not share a workflow-level concurrency group across pull_request and workflow_dispatch",
        )

        # Ruby YAML 1.1 safe_load parses unquoted `on:` as boolean key `true`.
        triggers = workflow.get("on") if "on" in workflow else workflow.get("true", {})
        self.assertIsInstance(triggers, dict)
        self.assertNotIn(
            "push",
            triggers,
            "pr-branch-cleanup.yml must not trigger on branch pushes; scheduled recovery runs in branch-hygiene.yml",
        )
        self.assertNotIn(
            "pull_request",
            triggers,
            "pr-branch-cleanup.yml must not allocate runners on pull_request closed events; scheduled recovery runs in branch-hygiene.yml",
        )
        self.assertEqual(set(triggers.keys()), {"workflow_dispatch"})

        jobs = workflow.get("jobs", {})
        self.assertNotIn("pr-close-cleanup", jobs)
        self.assertEqual(set(jobs.keys()), {"post-merge-push-guard"})
        guard_if = " ".join(str(jobs["post-merge-push-guard"].get("if") or "").split())
        self.assertEqual(guard_if, "github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'")
        guard_env = str(jobs["post-merge-push-guard"].get("environment") or "").strip()
        self.assertEqual(guard_env, "pr-automation")
        guard_conc = jobs["post-merge-push-guard"].get("concurrency")
        self.assertIsInstance(guard_conc, dict)

        guard_group = guard_conc.get("group")
        self.assertIsInstance(guard_group, str)
        self.assertTrue(guard_group.strip(), "post-merge-push-guard must define a non-empty concurrency.group")
        self.assertEqual(
            guard_group.strip(),
            "post-merge-push-guard-${{ inputs.branch || github.ref_name }}",
        )
        self.assertIs(
            guard_conc.get("cancel-in-progress"),
            False,
            "post-merge-push-guard must set cancel-in-progress: false so manual dispatches serialize per target branch without cancelling in-flight recovery mutations",
        )

    def test_handle_post_merge_push_warns_gracefully_when_pr_creation_forbidden_403(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2292", base_sha)
        merged_sha = self._commit_file(work, "base2292.txt", "base\n", "pr2292 original")
        clean_sha = self._commit_file(work, "followup2292.txt", "fix\n", "post-merge fix")
        self._git(work, "push", "-u", "origin", "stitch/pr2292")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2292.txt", "base\n", "squash pr2292")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        closed_2292 = [
            {
                "number": 2292,
                "state": "closed",
                "merged_at": "2026-12-20T19:00:00Z",
                "head": {"ref": "stitch/pr2292", "sha": merged_sha},
            }
        ]
        posted_comments: list[str] = []
        deleted_refs: list[str] = []

        def _forbidden_pr_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                raise urllib.error.HTTPError(
                    req.full_url,
                    403,
                    "Forbidden",
                    {},
                    io.BytesIO(
                        json.dumps(
                            {"message": "GitHub Actions is not permitted to create or approve pull requests."}
                        ).encode("utf-8")
                    ),
                )
            if req.method == "DELETE" and "/git/refs/heads/follow-up/pr-2292" in req.full_url:
                deleted_refs.append(req.full_url)
                return _FakeResp({}, status=204)
            if req.method == "POST" and "/issues/2292/comments" in req.full_url:
                assert req.data is not None
                posted_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                return _FakeResp({"id": 888}, status=201)
            if "issues/2292/comments" in req.full_url and req.method == "GET":
                return _FakeResp([])
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_2292)
            if "/git/ref/heads/follow-up/pr-2292" in req.full_url:
                raise urllib.error.HTTPError(req.full_url, 404, "Not Found", {}, io.BytesIO(b"{}"))
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        summary = work / "forbidden_summary.md"
        with (
            mock.patch("urllib.request.urlopen", side_effect=_forbidden_pr_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr2292",
                pushed_sha=clean_sha,
                token="tok",
                pr_create_token="pr-tok",
                cwd=work,
                summary_file=summary,
            )

        self.assertEqual(rc, 0)
        self.assertEqual(len(deleted_refs), 0)
        self.assertEqual(len(posted_comments), 1)
        self.assertIn("The recovery branch", posted_comments[0])
        self.assertIn(
            "https://github.com/Kaleaon/Linkpoint-Android/compare/main...follow-up/pr-2292",
            posted_comments[0],
        )
        self.assertIn("GitHub Actions is not permitted to create pull requests", posted_comments[0])
        summary_text = summary.read_text(encoding="utf-8")
        self.assertIn("preserved recovery branch `follow-up/pr-2292`", summary_text)
        self.assertIn("draft PR auto-creation is disabled", summary_text)

    def test_pr_create_token_used_for_draft_pr_creation_and_main_fallback(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2404", base_sha)
        merged_sha = self._commit_file(work, "base2404.txt", "base\n", "pr2404 original")
        clean_sha = self._commit_file(work, "followup2404.txt", "fix\n", "post-merge fix")
        self._git(work, "push", "-u", "origin", "stitch/pr2404")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2404.txt", "base\n", "squash pr2404")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        closed_2404 = [
            {
                "number": 2404,
                "state": "closed",
                "merged_at": "2026-12-20T19:00:00Z",
                "head": {"ref": "stitch/pr2404", "sha": merged_sha},
            }
        ]
        auth_by_endpoint: dict[str, str | None] = {}

        def _token_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            auth = req.get_header("Authorization")
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                auth_by_endpoint["create_pr"] = auth
                return _FakeResp(
                    {"number": 2450, "html_url": "https://github.com/Kaleaon/Linkpoint-Android/pull/2450"},
                    status=201,
                )
            if req.method == "POST" and "/issues/2404/comments" in req.full_url:
                auth_by_endpoint["comment"] = auth
                return _FakeResp({"id": 999}, status=201)
            if "issues/2404/comments" in req.full_url and req.method == "GET":
                return _FakeResp([])
            if "state=open" in req.full_url:
                auth_by_endpoint["open_prs"] = auth
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_2404)
            if "/git/ref/heads/follow-up/pr-2404" in req.full_url:
                raise urllib.error.HTTPError(req.full_url, 404, "Not Found", {}, io.BytesIO(b"{}"))
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        with mock.patch("urllib.request.urlopen", side_effect=_token_urlopen):
            rc = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr2404",
                pushed_sha=clean_sha,
                token="gh-default-tok",
                pr_create_token="pat-pr-tok",
                cwd=work,
            )

        self.assertEqual(rc, 0)
        self.assertEqual(auth_by_endpoint["create_pr"], "Bearer pat-pr-tok")
        self.assertEqual(auth_by_endpoint["open_prs"], "Bearer gh-default-tok")
        self.assertEqual(auth_by_endpoint["comment"], "Bearer gh-default-tok")

        # Verify main() reads PR_CREATE_TOKEN and falls back to GH_TOKEN when empty.
        captured_tokens: list[tuple[str | None, str | None]] = []

        def _fake_handle(**kwargs: object) -> int:
            captured_tokens.append((kwargs.get("token"), kwargs.get("pr_create_token")))  # type: ignore[arg-type]
            return 0

        with (
            mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": "pat-tok"}, clear=False),
            mock.patch.object(prune_merged_branches, "handle_post_merge_push", side_effect=_fake_handle),
        ):
            rc_main_pat = prune_merged_branches.main(
                [
                    "--handle-post-merge-push",
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--branch",
                    "stitch/pr2404",
                    "--sha",
                    clean_sha,
                ]
            )
        with (
            mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": "   "}, clear=False),
            mock.patch.object(prune_merged_branches, "handle_post_merge_push", side_effect=_fake_handle),
        ):
            rc_main_fallback = prune_merged_branches.main(
                [
                    "--handle-post-merge-push",
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--branch",
                    "stitch/pr2404",
                    "--sha",
                    clean_sha,
                ]
            )
        self.assertEqual(rc_main_pat, 0)
        self.assertEqual(rc_main_fallback, 0)
        self.assertEqual(captured_tokens, [("gh-tok", "pat-tok"), ("gh-tok", None)])

    def test_orphan_follow_up_branches_pruned_when_noop_or_stale_and_preserved_otherwise(self) -> None:
        noop_eval = prune_merged_branches.TreeMergeEvaluation(status="noop")
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean")

        # 1. PR-less follow-up/pr-* with tree-level noop -> pruned in default mode, skipped in stale mode
        d_noop = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2174",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=2,
            min_commits_behind=500,
            tree_eval=noop_eval,
        )
        self.assertEqual(d_noop.action, "delete_orphan_follow_up_noop")

        d_noop_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2174",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=2,
            min_commits_behind=500,
            tree_eval=noop_eval,
        )
        self.assertEqual(d_noop_stale.action, "skip_handled_by_pr_reconciliation")

        # 2. PR-less follow-up/pr-* exceeding BOTH drift and age thresholds -> delete_orphan_follow_up_stale
        d_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2288",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=500,
            min_commits_behind=500,
            age_days=8.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_stale.action, "delete_orphan_follow_up_stale")

        # Clean PR-less follow-up below 7d standard TTL (and below 1000-commit severe drift) -> preserved
        d_stale_young_clean = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2288",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=500,
            min_commits_behind=500,
            age_days=2.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_stale_young_clean.action, "skip_unmerged_no_pr")

        # Conflicting PR-less follow-up below 0.25d orphan_min_age_days floor -> preserved
        d_stale_young_conflict = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2288",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=500,
            min_commits_behind=500,
            age_days=0.2,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_stale_young_conflict.action, "skip_unmerged_no_pr")

        # 3. PR-less follow-up/pr-* with unlanded conflicting/clean commits below threshold -> preserved
        d_preserve_conflict = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2292",
            current_sha="c" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=10,
            min_commits_behind=500,
            age_days=10.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_preserve_conflict.action, "skip_unmerged_no_pr")

        d_preserve_clean = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2293",
            current_sha="d" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=10,
            min_commits_behind=500,
            age_days=10.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_preserve_clean.action, "skip_below_threshold")

        # 4. follow-up/pr-* backing an open PR -> always preserved
        d_open = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2370",
            current_sha="e" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset({"follow-up/pr-2370"}),
            stale_mode=False,
            commits_behind=600,
            min_commits_behind=500,
            tree_eval=noop_eval,
        )
        self.assertEqual(d_open.action, "skip_open_pr")

        # End-to-end git repo test via collect_reconciliation_candidates
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        # Orphan noop follow-up (already landed on main)
        self._git(work, "checkout", "-b", "follow-up/pr-2174", base_sha)
        self._commit_file(work, "landed2174.txt", "same\n", "landed change")
        self._git(work, "push", "-u", "origin", "follow-up/pr-2174")

        # Orphan stale follow-up (unlanded, >= 2 commits behind main)
        self._git(work, "checkout", "-b", "follow-up/pr-2288", base_sha)
        self._commit_file(work, "stale2288.txt", "stale\n", "stale change")
        self._git(work, "push", "-u", "origin", "follow-up/pr-2288")

        # Orphan open-PR follow-up (must be preserved)
        self._git(work, "checkout", "-b", "follow-up/pr-2370", base_sha)
        self._commit_file(work, "open2370.txt", "open\n", "open pr change")
        self._git(work, "push", "-u", "origin", "follow-up/pr-2370")

        # Advance main twice (landing landed2174.txt + another commit)
        self._git(work, "checkout", "main")
        self._commit_file(work, "landed2174.txt", "same\n", "land 2174 on main")
        mid_main_sha = self._commit_file(work, "main_step2.txt", "step2\n", "advance main")

        # Fresh conflicting orphan follow-up (only 1 commit behind main, < threshold=2)
        self._git(work, "checkout", "-b", "follow-up/pr-2292", mid_main_sha)
        self._commit_file(work, "conflict2292.txt", "branch version\n", "conflicting follow-up")
        self._git(work, "push", "-u", "origin", "follow-up/pr-2292")

        self._git(work, "checkout", "main")
        self._commit_file(work, "conflict2292.txt", "main version\n", "conflicting main commit")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        report = prune_merged_branches.collect_reconciliation_candidates(
            remote="origin",
            base_branch="main",
            prefixes=("",),
            open_pr_branches={"follow-up/pr-2370"},
            closed_prs_by_branch={},
            stale_mode=False,
            min_commits_behind=2,
            cwd=work,
        )
        eligible_by_branch = {cand.branch: cand.reason for cand in report.eligible}
        self.assertEqual(eligible_by_branch.get("follow-up/pr-2174"), "delete_orphan_follow_up_noop")
        self.assertNotIn("follow-up/pr-2288", eligible_by_branch)
        self.assertIn("follow-up/pr-2288", [d.branch for d in report.preserved_prless])
        self.assertNotIn("follow-up/pr-2292", eligible_by_branch)
        self.assertNotIn("follow-up/pr-2370", eligible_by_branch)
        self.assertIn("follow-up/pr-2370", report.skipped_open_pr)

    def test_recover_clean_post_merge_from_report_bounds_batch_and_filters_clean(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            report_path = Path(tmpdir) / "merged_report.json"
            report_path.write_text(
                json.dumps(
                    {
                        "skipped_post_merge_commits": [
                            {"branch": "stitch/pr3003", "sha": "3" * 40, "pr_number": 3003, "merge_status": "clean"},
                            {"branch": "stitch/pr3001", "sha": "1" * 40, "pr_number": 3001, "merge_status": "clean"},
                            {"branch": "stitch/pr3002", "sha": "2" * 40, "pr_number": 3002, "merge_status": "conflict"},
                            {"branch": "stitch/pr3004", "sha": "4" * 40, "pr_number": 3004, "merge_status": "clean"},
                            {"branch": "stitch/pr3005", "sha": "5" * 40, "pr_number": 3005, "merge_status": "noop"},
                        ]
                    }
                ),
                encoding="utf-8",
            )

            recovered: list[tuple[str, str, str | None, bool]] = []

            def _fake_handle(**kwargs: object) -> int:
                recovered.append(
                    (
                        str(kwargs["branch"]),
                        str(kwargs["pushed_sha"]),
                        kwargs.get("pr_create_token"),  # type: ignore[arg-type]
                        bool(kwargs["dry_run"]),
                    )
                )
                return 0

            with (
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": "pat-tok"}, clear=False),
                mock.patch.object(prune_merged_branches, "handle_post_merge_push", side_effect=_fake_handle),
                contextlib.redirect_stdout(io.StringIO()) as out_buf,
            ):
                rc = prune_merged_branches.main(
                    [
                        "--recover-from-report",
                        str(report_path),
                        "--max-recoveries",
                        "2",
                        "--repo",
                        "Kaleaon/Linkpoint-Android",
                        "--dry-run",
                    ]
                )

            self.assertEqual(rc, 0)
            self.assertEqual(
                recovered,
                [
                    ("stitch/pr3001", "1" * 40, "pat-tok", True),
                    ("stitch/pr3003", "3" * 40, "pat-tok", True),
                ],
            )
            self.assertIn("Processed 2/2 clean post-merge branch(es) (failed=0) (1 deferred by --max-recoveries=2).", out_buf.getvalue())

    def test_branch_hygiene_workflow_uses_three_hour_schedule_and_bounded_defaults(self) -> None:
        self.assertEqual(prune_merged_branches.DEFAULT_MIN_COMMITS_BEHIND, 250)
        self.assertEqual(prune_merged_branches.DEFAULT_MAX_POST_MERGE_RECOVERIES, 25)
        self.assertEqual(prune_merged_branches.DEFAULT_STALE_PRLESS_MAX_AGE_DAYS, 7)
        self.assertEqual(prune_merged_branches.DEFAULT_CONFLICT_POST_MERGE_MAX_AGE_DAYS, 14)
        self.assertEqual(prune_merged_branches.DEFAULT_CLEAN_POST_MERGE_GRACE_DAYS, 2)
        self.assertEqual(prune_merged_branches.DEFAULT_CLEAN_POST_MERGE_SEVERE_DRIFT_COMMITS, 1000)
        self.assertEqual(prune_merged_branches.DEFAULT_ORPHAN_SEVERE_DRIFT_COMMITS, 1000)
        self.assertEqual(prune_merged_branches.DEFAULT_ORPHAN_MIN_AGE_DAYS, 0.25)
        self.assertEqual(prune_merged_branches.DEFAULT_ORPHAN_SEVERE_DRIFT_MIN_AGE_DAYS, 0.083)

        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertIn("cron: '0 */3 * * *'", hygiene_wf)
        self.assertNotIn("cron: '0 */12 * * *'", hygiene_wf)
        self.assertNotIn("cron: '0 */4 * * *'", hygiene_wf)
        self.assertNotIn("cron: '0 3 * * *'", hygiene_wf)
        self.assertIn("MAX_POST_MERGE_RECOVERIES: '25'", hygiene_wf)
        self.assertIn('--max-recoveries "${MAX_POST_MERGE_RECOVERIES:-25}"', hygiene_wf)
        self.assertIn("default: 250", hygiene_wf)
        self.assertIn("default: 2", hygiene_wf)
        self.assertIn("default: 'refs/archives/post-merge/'", hygiene_wf)
        self.assertIn("prune_archive_refs:", hygiene_wf)
        self.assertIn("archive_ref_ttl_days:", hygiene_wf)
        self.assertIn("archive_ref_max_deletions:", hygiene_wf)
        self.assertIn("orphan_severe_drift_commits:", hygiene_wf)
        self.assertIn("orphan_min_age_days:", hygiene_wf)
        self.assertIn("INPUT_ORPHAN_SEVERE_DRIFT_COMMITS: ${{ inputs.orphan_severe_drift_commits }}", hygiene_wf)
        self.assertIn("INPUT_ORPHAN_MIN_AGE_DAYS: ${{ inputs.orphan_min_age_days }}", hygiene_wf)
        self.assertIn("INPUT_PRUNE_ARCHIVE_REFS: ${{ inputs.prune_archive_refs }}", hygiene_wf)
        self.assertIn("INPUT_ARCHIVE_REF_TTL_DAYS: ${{ inputs.archive_ref_ttl_days }}", hygiene_wf)
        self.assertIn("INPUT_ARCHIVE_REF_MAX_DELETIONS: ${{ inputs.archive_ref_max_deletions }}", hygiene_wf)
        self.assertIn('MIN_COMMITS_BEHIND="${INPUT_MIN_COMMITS_BEHIND:-250}"', hygiene_wf)
        self.assertIn('CLEAN_GRACE_DAYS="${INPUT_CLEAN_GRACE_DAYS:-2}"', hygiene_wf)
        self.assertIn('ORPHAN_SEVERE_DRIFT_COMMITS="${INPUT_ORPHAN_SEVERE_DRIFT_COMMITS:-1000}"', hygiene_wf)
        self.assertIn('ORPHAN_MIN_AGE_DAYS="${INPUT_ORPHAN_MIN_AGE_DAYS:-0.25}"', hygiene_wf)
        self.assertIn('ARCHIVE_REF_PREFIX="${INPUT_ARCHIVE_REF_PREFIX:-refs/archives/post-merge/}"', hygiene_wf)
        self.assertIn('ARCHIVE_REF_TTL_DAYS="${INPUT_ARCHIVE_REF_TTL_DAYS:-30}"', hygiene_wf)
        self.assertIn('ARCHIVE_REF_MAX_DELETIONS="${INPUT_ARCHIVE_REF_MAX_DELETIONS:-50}"', hygiene_wf)
        self.assertIn("--prune-archive-refs", hygiene_wf)
        self.assertIn('--archive-ref-ttl-days "${ARCHIVE_REF_TTL_DAYS}"', hygiene_wf)
        self.assertIn('--archive-ref-max-deletions "${ARCHIVE_REF_MAX_DELETIONS}"', hygiene_wf)
        self.assertEqual(hygiene_wf.count('--orphan-severe-drift-commits "${ORPHAN_SEVERE_DRIFT_COMMITS}"'), 2)
        self.assertEqual(hygiene_wf.count('--orphan-min-age-days "${ORPHAN_MIN_AGE_DAYS}"'), 2)
        self.assertIn("orphan_severe_drift_commits={orphan_severe_drift_commits}", hygiene_wf)
        self.assertIn("orphan_min_age_days={orphan_min_age_days}", hygiene_wf)
        self.assertIn("group: branch-hygiene-${{ github.workflow }}", hygiene_wf)
        self.assertIn("cancel-in-progress: false", hygiene_wf)
        self.assertIn("environment: pr-automation", hygiene_wf)
        self.assertIn("uses: ./.github/actions/mint-pr-automation-token", hygiene_wf)
        self.assertIn("PR_CREATE_TOKEN: ${{ steps.pr-token.outputs.token }}", hygiene_wf)
        self.assertIn("PR_CREATE_TOKEN_SOURCE: ${{ steps.pr-token.outputs.token-source }}", hygiene_wf)
        self.assertIn("pr-automation-token: ${{ secrets.PR_AUTOMATION_TOKEN }}", hygiene_wf)
        self.assertIn("fail-on-verification-error: 'true'", hygiene_wf)
        self.assertNotIn("continue-on-error: true", hygiene_wf)
        self.assertIn("github.ref == format('refs/heads/{0}', github.event.repository.default_branch)", hygiene_wf)
        self.assertIn("ref: ${{ github.event.repository.default_branch }}", hygiene_wf)
        self.assertIn("persist-credentials: false", hygiene_wf)
        mint_action = (REPO_ROOT / ".github/actions/mint-pr-automation-token/action.yml").read_text(encoding="utf-8")
        self.assertRegex(mint_action, r"actions/create-github-app-token@[0-9a-f]{40}")
        self.assertIn("--verify-refresh-token", mint_action)
        self.assertIn("Configured GitHub App did not mint a token", mint_action)
        self.assertIn('GIT_ASKPASS="${ASKPASS_FILE}"', hygiene_wf)
        self.assertIn("GIT_TERMINAL_PROMPT=0", hygiene_wf)
        self.assertNotIn("secrets.PR_AUTOMATION_TOKEN || github.token", hygiene_wf)

    def test_lowered_commit_threshold_and_age_based_expiry(self) -> None:
        # PR-less branches require BOTH min_commits_behind AND max_age_days before archive-backed expiry.
        d_stitch_421_young = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/stale-421",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=421,
            age_days=1.0,
        )
        self.assertEqual(d_stitch_421_young.action, "skip_unmerged_no_pr")

        d_stitch_421_aged = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/stale-421",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=421,
            age_days=8.0,
        )
        self.assertEqual(d_stitch_421_aged.action, "delete_stale_prless")

        d_followup_425_aged = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-2520",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=425,
            tree_eval=prune_merged_branches.TreeMergeEvaluation(status="clean"),
            age_days=8.0,
        )
        self.assertEqual(d_followup_425_aged.action, "delete_orphan_follow_up_stale")

        # Below min_commits_behind -> skip_below_threshold even when aged.
        d_stitch_below_drift = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/aged-prless",
            current_sha="c" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=12,
            age_days=7.2,
        )
        self.assertEqual(d_stitch_below_drift.action, "skip_below_threshold")

        d_stitch_recent = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/recent-prless",
            current_sha="d" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=12,
            age_days=6.5,
        )
        self.assertEqual(d_stitch_recent.action, "skip_below_threshold")

        # Non-stitch PR-less branch past BOTH behind and explicit max_age_days expires with archive-backed TTL.
        d_non_stitch_explicit = prune_merged_branches.classify_reconciliation_branch(
            branch="fix/human-wip",
            current_sha="e" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=300,
            age_days=8.0,
            max_age_days=7,
        )
        self.assertEqual(d_non_stitch_explicit.action, "delete_stale_prless")

        # Negative --max-age-days is rejected with exit code 2.
        res_neg = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT), "--max-age-days", "-1"],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res_neg.returncode, 2)
        self.assertIn("--max-age-days must be a non-negative integer", res_neg.stderr)

        # End-to-end Git committer timestamp check via GIT_COMMITTER_DATE.
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")
        old_env = dict(os.environ)
        old_env["GIT_AUTHOR_DATE"] = "1700000000 +0000"
        old_env["GIT_COMMITTER_DATE"] = "1700000000 +0000"
        self._git(work, "checkout", "-b", "stitch/old-committer-ts", base_sha)
        (work / "aged.txt").write_text("aged\n", encoding="utf-8")
        self._git(work, "add", "aged.txt")
        subprocess.run(["git", "commit", "-m", "aged commit"], cwd=work, env=old_env, check=True, capture_output=True)
        self._git(work, "push", "-u", "origin", "stitch/old-committer-ts")
        self._git(work, "checkout", "main")
        self._commit_file(work, "adv1.txt", "1\n", "advance main 1")
        self._commit_file(work, "adv2.txt", "2\n", "advance main 2")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        report = prune_merged_branches.collect_reconciliation_candidates(
            remote="origin",
            base_branch="main",
            prefixes=("stitch/",),
            open_pr_branches=frozenset(),
            stale_mode=True,
            min_commits_behind=2,
            now=1700000000 + 8 * 86400,
            cwd=work,
        )
        eligible_branches = {cand.branch: cand.reason for cand in report.eligible}
        self.assertEqual(eligible_branches.get("stitch/old-committer-ts"), "delete_stale_prless")
        self.assertNotIn("stitch/open-feature", eligible_branches)

    def test_conflicting_post_merge_expiry_gates_deletion_on_idempotent_recovery_comment(self) -> None:
        merged_sha = "1" * 40
        conflict_sha = "2" * 40
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=2370,
            state="closed",
            head_ref="stitch/pr2370",
            head_sha=merged_sha,
            merged=True,
            merged_at="2026-12-01T00:00:00Z",
        )
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict", detail="CONFLICT")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="b" * 40)
        error_eval = prune_merged_branches.TreeMergeEvaluation(status="error", detail="git error")

        # 1. Conflicting post-merge branch >= min_commits_behind -> delete_post_merge_conflict_expired
        d_behind = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2370",
            current_sha=conflict_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            stale_mode=False,
            commits_behind=1138,
            tree_eval=conflict_eval,
            age_days=2.0,
        )
        self.assertEqual(d_behind.action, "delete_post_merge_conflict_expired")

        # In stale_mode, defers to PR reconciliation pass.
        d_behind_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2370",
            current_sha=conflict_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            stale_mode=True,
            commits_behind=1138,
            tree_eval=conflict_eval,
            age_days=2.0,
        )
        self.assertEqual(d_behind_stale.action, "skip_handled_by_pr_reconciliation")

        # 2. Conflicting post-merge branch >= 14 days old -> delete_post_merge_conflict_expired
        d_aged = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2370",
            current_sha=conflict_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            stale_mode=False,
            commits_behind=10,
            tree_eval=conflict_eval,
            age_days=14.5,
        )
        self.assertEqual(d_aged.action, "delete_post_merge_conflict_expired")

        # 3. Conflicting post-merge branch below both thresholds -> preserved
        d_fresh = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2370",
            current_sha=conflict_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            stale_mode=False,
            commits_behind=10,
            tree_eval=conflict_eval,
            age_days=13.5,
        )
        self.assertEqual(d_fresh.action, "skip_post_merge_commits")

        # 4. Clean without recovery comment and error/None post-merge branches NEVER expire
        for ev in (clean_eval, error_eval, None):
            d_keep = prune_merged_branches.classify_reconciliation_branch(
                branch="stitch/pr2370",
                current_sha=conflict_sha,
                is_git_merged=False,
                open_pr_branches=frozenset(),
                closed_prs=[merged_pr],
                stale_mode=False,
                commits_behind=1200,
                tree_eval=ev,
                age_days=30.0,
            )
            self.assertEqual(d_keep.action, "skip_post_merge_commits")

        # 5. End-to-end dry-run and live archive-before-delete in main()
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2370", base_sha)
        pr_head_sha = self._commit_file(work, "base2370.txt", "base\n", "pr2370 base")
        pr_conflict_sha = self._commit_file(work, "shared.txt", "branch version\n", "conflicting late push")
        self._git(work, "push", "-u", "origin", "stitch/pr2370")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2370.txt", "base\n", "squash pr2370")
        self._commit_file(work, "shared.txt", "main version\n", "main conflicting change")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 2370,
                        "state": "closed",
                        "merged_at": "2026-12-01T00:00:00Z",
                        "head": {"ref": "stitch/pr2370", "sha": pr_head_sha},
                    }
                ]
            ),
            encoding="utf-8",
        )

        dry_args = [
            sys.executable, str(PRUNE_PY_SCRIPT), "--prefix", "", "--min-commits-behind", "2",
            "--open-pr-branches-file", str(open_prs_file), "--closed-prs-file", str(closed_prs_file), "--dry-run",
        ]
        dry_res = subprocess.run(dry_args, cwd=work, capture_output=True, text=True, check=False)
        self.assertEqual(dry_res.returncode, 0, msg=dry_res.stderr)
        self.assertIn("reason=delete_post_merge_conflict_expired", dry_res.stdout)
        self.assertIn("archive_ref=refs/archives/post-merge/stitch/pr2370", dry_res.stdout)
        self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr2370").split()[0], pr_conflict_sha)

        live_args = [
            sys.executable, str(PRUNE_PY_SCRIPT), "--prefix", "", "--min-commits-behind", "2",
            "--open-pr-branches-file", str(open_prs_file), "--closed-prs-file", str(closed_prs_file),
        ]
        live_res = subprocess.run(live_args, cwd=work, capture_output=True, text=True, check=False)
        self.assertEqual(live_res.returncode, 0, msg=live_res.stderr)
        self.assertIn("Created archive ref 'refs/archives/post-merge/stitch/pr2370'", live_res.stdout)
        self.assertIn("Deleted origin/stitch/pr2370", live_res.stdout)
        self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr2370"), "")
        self.assertEqual(
            self._git(work, "ls-remote", "origin", "refs/archives/post-merge/stitch/pr2370").split()[0],
            pr_conflict_sha,
        )

    def test_handle_post_merge_push_short_circuits_without_dedicated_pr_create_token(self) -> None:
        _, work = self._setup_repo_with_remote()
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2632", base_sha)
        merged_sha = self._commit_file(work, "base2632.txt", "base\n", "pr2632 original")
        clean_sha = self._commit_file(work, "fix2632.txt", "clean fix\n", "late bot push")
        self._git(work, "push", "-u", "origin", "stitch/pr2632")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2632.txt", "base\n", "squash pr2632")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        closed_2632 = [
            {
                "number": 2632,
                "state": "closed",
                "merged_at": "2026-12-21T21:24:57Z",
                "head": {"ref": "stitch/pr2632", "sha": merged_sha},
            }
        ]

        for label, pr_tok in (("none", None), ("empty", ""), ("same_as_gh_token", "gh-default-tok")):
            with self.subTest(pr_create_token=label):
                posted_comments: list[str] = []

                def _short_circuit_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
                    if req.method == "POST" and req.full_url.endswith("/pulls"):
                        raise AssertionError("must short-circuit POST /pulls when no dedicated PR_CREATE_TOKEN")
                    if req.method == "DELETE":
                        raise AssertionError("must not push/roll back follow-up branch when short-circuited")
                    if "/git/ref/heads/follow-up/" in req.full_url:
                        raise AssertionError("must not probe follow-up ref when short-circuited")
                    if req.method == "POST" and "/issues/2632/comments" in req.full_url:
                        assert req.data is not None
                        posted_comments.append(json.loads(req.data.decode("utf-8"))["body"])
                        return _FakeResp({"id": 26321}, status=201)
                    if req.method == "GET" and "/issues/2632/comments" in req.full_url:
                        return _FakeResp([{"body": b} for b in posted_comments])
                    if "state=open" in req.full_url:
                        return _FakeResp([])
                    if "state=closed" in req.full_url:
                        return _FakeResp(closed_2632)
                    raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

                with (
                    mock.patch("urllib.request.urlopen", side_effect=_short_circuit_urlopen),
                    mock.patch.object(
                        prune_merged_branches,
                        "push_recovery_branch",
                        side_effect=AssertionError("must not push temporary follow-up branch"),
                    ),
                    contextlib.redirect_stdout(io.StringIO()),
                ):
                    rc1 = prune_merged_branches.handle_post_merge_push(
                        repo="Kaleaon/Linkpoint-Android",
                        branch="stitch/pr2632",
                        pushed_sha=clean_sha,
                        actor="google-labs-stitch[bot]",
                        token="gh-default-tok",
                        pr_create_token=pr_tok,
                        cwd=work,
                    )
                    rc2 = prune_merged_branches.handle_post_merge_push(
                        repo="Kaleaon/Linkpoint-Android",
                        branch="stitch/pr2632",
                        pushed_sha=clean_sha,
                        actor="google-labs-stitch[bot]",
                        token="gh-default-tok",
                        pr_create_token=pr_tok,
                        cwd=work,
                    )

                self.assertEqual(rc1, 0)
                self.assertEqual(rc2, 0)
                self.assertEqual(len(posted_comments), 1, "comment must be idempotent across runs")
                body = posted_comments[0]
                self.assertIn(f"<!-- post-merge-push-guard:stitch/pr2632:{clean_sha} -->", body)
                self.assertIn(clean_sha, body)
                self.assertIn(
                    "https://github.com/Kaleaon/Linkpoint-Android/compare/main...stitch/pr2632?expand=1",
                    body,
                )
                self.assertIn(f"git cherry-pick {clean_sha}", body)
                self.assertNotIn("HTTP 403", body)

    def test_fixture_dry_run_classifies_noops_orphans_expired_conflicts_and_aged_stitch_branches(self) -> None:
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        # 1. Post-merge noop
        self._git(work, "checkout", "-b", "stitch/pm-noop", base_sha)
        pm_noop_head = self._commit_file(work, "pm_noop.txt", "ok\n", "pm noop")
        self._commit_file(work, "pm_noop_extra.txt", "extra\n", "pm noop landed")
        self._git(work, "push", "-u", "origin", "stitch/pm-noop")

        # 2. Expired conflicting post-merge branch
        self._git(work, "checkout", "-b", "stitch/pm-conflict-old", base_sha)
        pm_conf_head = self._commit_file(work, "pm_conf.txt", "base\n", "pm conf base")
        self._commit_file(work, "conflict_file.txt", "branch\n", "pm conf late")
        self._git(work, "push", "-u", "origin", "stitch/pm-conflict-old")

        # 3. Clean post-merge branch (must remain preserved for recovery comment)
        self._git(work, "checkout", "-b", "stitch/pm-clean", base_sha)
        pm_clean_head = self._commit_file(work, "pm_clean.txt", "base\n", "pm clean base")
        self._commit_file(work, "pm_clean_fix.txt", "fix\n", "pm clean fix")
        self._git(work, "push", "-u", "origin", "stitch/pm-clean")

        # 4. Orphan follow-up noop and orphan follow-up stale
        self._git(work, "checkout", "-b", "follow-up/pr-2510", base_sha)
        self._commit_file(work, "pm_noop.txt", "ok\n", "orphan noop")
        self._git(work, "push", "-u", "origin", "follow-up/pr-2510")

        self._git(work, "checkout", "-b", "follow-up/pr-2520", base_sha)
        self._commit_file(work, "orphan2520.txt", "stale\n", "orphan stale")
        self._git(work, "push", "-u", "origin", "follow-up/pr-2520")

        # 5. Aged PR-less stitch branch (>7 days old)
        aged_env = dict(os.environ)
        aged_env["GIT_AUTHOR_DATE"] = "1700000000 +0000"
        aged_env["GIT_COMMITTER_DATE"] = "1700000000 +0000"
        self._git(work, "checkout", "-b", "stitch/aged-prless-branch", base_sha)
        (work / "aged_prless.txt").write_text("aged\n", encoding="utf-8")
        self._git(work, "add", "aged_prless.txt")
        subprocess.run(["git", "commit", "-m", "aged prless"], cwd=work, env=aged_env, check=True, capture_output=True)
        self._git(work, "push", "-u", "origin", "stitch/aged-prless-branch")

        # Advance main
        self._git(work, "checkout", "main")
        self._commit_file(work, "pm_noop.txt", "ok\n", "land pm_noop")
        self._commit_file(work, "pm_noop_extra.txt", "extra\n", "land pm_noop_extra")
        self._commit_file(work, "pm_conf.txt", "base\n", "land pm_conf")
        self._commit_file(work, "conflict_file.txt", "main\n", "main conflict")
        self._commit_file(work, "pm_clean.txt", "base\n", "land pm_clean")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        closed_prs = {
            "stitch/pm-noop": [
                prune_merged_branches.PullRequestInfo(
                    number=2601, state="closed", head_ref="stitch/pm-noop", head_sha=pm_noop_head, merged=True
                )
            ],
            "stitch/pm-conflict-old": [
                prune_merged_branches.PullRequestInfo(
                    number=2370, state="closed", head_ref="stitch/pm-conflict-old", head_sha=pm_conf_head, merged=True
                )
            ],
            "stitch/pm-clean": [
                prune_merged_branches.PullRequestInfo(
                    number=2632, state="closed", head_ref="stitch/pm-clean", head_sha=pm_clean_head, merged=True
                )
            ],
        }

        merged_report = prune_merged_branches.collect_reconciliation_candidates(
            remote="origin",
            base_branch="main",
            prefixes=("",),
            open_pr_branches={"stitch/open-feature"},
            closed_prs_by_branch=closed_prs,
            stale_mode=False,
            min_commits_behind=3,
            now=1700000000 + 8 * 86400,
            cwd=work,
        )
        merged_reasons = {c.branch: c.reason for c in merged_report.eligible}
        self.assertEqual(merged_reasons.get("stitch/pm-noop"), "delete_post_merge_noop")
        self.assertEqual(merged_reasons.get("stitch/pm-conflict-old"), "delete_post_merge_conflict_expired")
        self.assertEqual(merged_reasons.get("follow-up/pr-2510"), "delete_orphan_follow_up_noop")
        self.assertNotIn("follow-up/pr-2520", merged_reasons)
        self.assertNotIn("stitch/pm-clean", merged_reasons)
        self.assertEqual({d.branch for d in merged_report.skipped_post_merge_commits}, {"stitch/pm-clean"})

        stale_report = prune_merged_branches.collect_reconciliation_candidates(
            remote="origin",
            base_branch="main",
            prefixes=("",),
            open_pr_branches={"stitch/open-feature"},
            closed_prs_by_branch=closed_prs,
            stale_mode=True,
            min_commits_behind=3,
            now=1700000000 + 8 * 86400,
            cwd=work,
        )
        stale_branches = {c.branch: c.reason for c in stale_report.eligible}
        self.assertEqual(stale_branches.get("stitch/aged-prless-branch"), "delete_stale_prless")
        self.assertNotIn("stitch/open-feature", stale_branches)
        self.assertNotIn("stitch/pr-assets", stale_branches)

        report_dict = prune_merged_branches.build_reconciliation_report_dict(merged_report, dry_run=True)
        stale_dict = prune_merged_branches.build_reconciliation_report_dict(stale_report, dry_run=True)
        triage_md = "\n".join(prune_merged_branches.render_hygiene_triage_markdown(report_dict, stale_dict, dry_run=True))
        self.assertIn("delete_post_merge_noop`):** `1`", triage_md)
        self.assertIn("delete_orphan_follow_up_noop`):** `1`", triage_md)
        self.assertIn("delete_orphan_follow_up_stale`):** `0`", triage_md)
        self.assertIn("delete_post_merge_conflict_expired`):** `1`", triage_md)
        self.assertIn("delete_stale_prless`):** `1`", triage_md)

    def test_clean_post_merge_recovery_with_token_records_recovery_and_expires_cleanly(self) -> None:
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2653", base_sha)
        merged_sha = self._commit_file(work, "base2653.txt", "base\n", "pr2653 base")
        clean_sha = self._commit_file(work, "fix2653.txt", "clean fix\n", "pr2653 late push")
        self._git(work, "push", "-u", "origin", "stitch/pr2653")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2653.txt", "base\n", "squash pr2653")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        closed_2653 = [
            {
                "number": 2653,
                "state": "closed",
                "merged_at": "2026-12-20T00:00:00Z",
                "head": {"ref": "stitch/pr2653", "sha": merged_sha},
            }
        ]
        posted_comments: list[dict[str, str]] = []

        def _recovery_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "POST" and req.full_url.endswith("/pulls"):
                return _FakeResp(
                    {"number": 2700, "html_url": "https://github.com/Kaleaon/Linkpoint-Android/pull/2700"},
                    status=201,
                )
            if req.method == "POST" and "/issues/2653/comments" in req.full_url:
                assert req.data is not None
                body = json.loads(req.data.decode("utf-8"))["body"]
                posted_comments.append({"body": body, "created_at": "2026-12-22T00:00:00Z"})
                return _FakeResp({"id": 26531}, status=201)
            if req.method == "GET" and "/issues/2653/comments" in req.full_url:
                return _FakeResp(posted_comments)
            if "state=open" in req.full_url:
                return _FakeResp([])
            if "state=closed" in req.full_url:
                return _FakeResp(closed_2653)
            if "/git/ref/heads/follow-up/pr-2653" in req.full_url:
                raise urllib.error.HTTPError(req.full_url, 404, "Not Found", {}, io.BytesIO(b"{}"))
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        # Phase 1: handle_post_merge_push with dedicated PR_CREATE_TOKEN opens draft PR and records recovery marker.
        with (
            mock.patch("urllib.request.urlopen", side_effect=_recovery_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc_rec = prune_merged_branches.handle_post_merge_push(
                repo="Kaleaon/Linkpoint-Android",
                branch="stitch/pr2653",
                pushed_sha=clean_sha,
                token="gh-tok",
                pr_create_token="pat-tok",
                cwd=work,
            )
        self.assertEqual(rc_rec, 0)
        self.assertEqual(len(posted_comments), 1)
        self.assertIn("<!-- post-merge-recovery-recorded:2653:2700 -->", posted_comments[0]["body"])

        # Verify find_post_merge_warning_comment detects recorded recovery PR.
        with mock.patch("urllib.request.urlopen", side_effect=_recovery_urlopen):
            info = prune_merged_branches.find_post_merge_warning_comment(
                "Kaleaon/Linkpoint-Android",
                2653,
                "stitch/pr2653",
                clean_sha,
                token="gh-tok",
            )
        self.assertTrue(info.exists)
        self.assertTrue(info.recovery_pr_recorded)

        # Phase 2: Reconciliation expires original source branch cleanly while keeping follow-up/pr-2653 open PR intact.
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["follow-up/pr-2653"]), encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(json.dumps(closed_2653), encoding="utf-8")

        orig_cwd = os.getcwd()
        try:
            os.chdir(work)
            with (
                mock.patch("urllib.request.urlopen", side_effect=_recovery_urlopen),
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": "pat-tok"}, clear=False),
                contextlib.redirect_stdout(io.StringIO()) as out_buf,
            ):
                rc_prune = prune_merged_branches.main(
                    [
                        "--prefix",
                        "",
                        "--repo",
                        "Kaleaon/Linkpoint-Android",
                        "--open-pr-branches-file",
                        str(open_prs_file),
                        "--closed-prs-file",
                        str(closed_prs_file),
                        "--archive-ref-prefix",
                        "archive/orphaned",
                    ]
                )
        finally:
            os.chdir(orig_cwd)

        self.assertEqual(rc_prune, 0)
        stdout = out_buf.getvalue()
        self.assertIn("Created archive ref 'refs/tags/archive/orphaned/stitch/pr2653'", stdout)
        self.assertIn("Deleted origin/stitch/pr2653", stdout)
        self.assertIn(clean_sha, stdout)
        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/pr2653", remaining)
        self.assertIn("origin/follow-up/pr-2653", remaining)
        self.assertEqual(
            self._git(work, "ls-remote", "origin", "refs/tags/archive/orphaned/stitch/pr2653").split()[0],
            clean_sha,
        )

    def test_clean_post_merge_grace_window_expiry_and_optional_archive_ref_without_token(self) -> None:
        merged_sha = "1" * 40
        clean_sha = "2" * 40
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=2674,
            state="closed",
            head_ref="stitch/pr2674",
            head_sha=merged_sha,
            merged=True,
            merged_at="2026-12-01T00:00:00Z",
        )
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="b" * 40)

        # 1. Comment younger than grace window -> preserved
        d_young_comment = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2674",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=500,
            age_days=20.0,
            tree_eval=clean_eval,
            recovery_comment=prune_merged_branches.RecoveryCommentInfo(exists=True, age_days=13.5),
            clean_grace_days=14,
        )
        self.assertEqual(d_young_comment.action, "skip_post_merge_commits")

        # 2. Comment past grace window but branch below behind and age thresholds -> preserved
        d_below_thresholds = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2674",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=10,
            min_commits_behind=250,
            age_days=5.0,
            tree_eval=clean_eval,
            recovery_comment=prune_merged_branches.RecoveryCommentInfo(exists=True, age_days=15.0),
            clean_grace_days=14,
        )
        self.assertEqual(d_below_thresholds.action, "skip_post_merge_commits")

        # 3. Comment past grace window AND behind threshold met -> delete_post_merge_clean_expired
        d_expired = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2674",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=300,
            min_commits_behind=250,
            age_days=5.0,
            tree_eval=clean_eval,
            recovery_comment=prune_merged_branches.RecoveryCommentInfo(exists=True, age_days=14.1),
            clean_grace_days=14,
        )
        self.assertEqual(d_expired.action, "delete_post_merge_clean_expired")

        # In stale_mode, defers to PR reconciliation pass.
        d_expired_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2674",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            stale_mode=True,
            commits_behind=300,
            min_commits_behind=250,
            age_days=5.0,
            tree_eval=clean_eval,
            recovery_comment=prune_merged_branches.RecoveryCommentInfo(exists=True, age_days=14.1),
            clean_grace_days=14,
        )
        self.assertEqual(d_expired_stale.action, "skip_handled_by_pr_reconciliation")

        # 4. End-to-end dry-run and live archive-ref + deletion without PR_CREATE_TOKEN
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2674", base_sha)
        pr_head_sha = self._commit_file(work, "base2674.txt", "base\n", "pr2674 base")
        pr_clean_sha = self._commit_file(work, "fix2674.txt", "clean fix\n", "pr2674 late push")
        self._git(work, "push", "-u", "origin", "stitch/pr2674")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base2674.txt", "base\n", "squash pr2674")
        self._commit_file(work, "advance2674.txt", "adv\n", "advance main")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 2674,
                        "state": "closed",
                        "merged_at": "2026-11-01T00:00:00Z",
                        "head": {"ref": "stitch/pr2674", "sha": pr_head_sha},
                    }
                ]
            ),
            encoding="utf-8",
        )

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        aged_comment = [
            {
                "body": f"<!-- post-merge-push-guard:stitch/pr2674:{pr_clean_sha} -->\nCompare link",
                "created_at": "2020-01-01T00:00:00Z",
            }
        ]

        def _aged_comment_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "GET" and "/issues/2674/comments" in req.full_url:
                return _FakeResp(aged_comment)
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        orig_cwd = os.getcwd()
        try:
            os.chdir(work)
            with (
                mock.patch("urllib.request.urlopen", side_effect=_aged_comment_urlopen),
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": ""}, clear=False),
                contextlib.redirect_stdout(io.StringIO()) as dry_output,
            ):
                dry_args = [
                    "--prefix", "", "--repo", "Kaleaon/Linkpoint-Android", "--min-commits-behind", "1",
                    "--open-pr-branches-file", str(open_prs_file), "--closed-prs-file", str(closed_prs_file),
                    "--archive-ref-prefix", "archive/orphaned/", "--dry-run",
                ]
                self.assertEqual(prune_merged_branches.main(dry_args), 0)
            self.assertIn("reason=delete_post_merge_clean_expired", dry_output.getvalue())
            self.assertIn("archive_ref=refs/tags/archive/orphaned/stitch/pr2674", dry_output.getvalue())
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr2674").split()[0], pr_clean_sha)
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/tags/archive/orphaned/stitch/pr2674"), "")

            with (
                mock.patch("urllib.request.urlopen", side_effect=_aged_comment_urlopen),
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": ""}, clear=False),
                contextlib.redirect_stdout(io.StringIO()) as live_output,
            ):
                live_args = [
                    "--prefix", "", "--repo", "Kaleaon/Linkpoint-Android", "--min-commits-behind", "1",
                    "--open-pr-branches-file", str(open_prs_file), "--closed-prs-file", str(closed_prs_file),
                    "--archive-ref-prefix", "archive/orphaned/",
                ]
                self.assertEqual(prune_merged_branches.main(live_args), 0)
            self.assertIn("Created archive ref 'refs/tags/archive/orphaned/stitch/pr2674'", live_output.getvalue())
            self.assertIn("Deleted origin/stitch/pr2674", live_output.getvalue())
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr2674"), "")
            self.assertEqual(
                self._git(work, "ls-remote", "origin", "refs/tags/archive/orphaned/stitch/pr2674").split()[0],
                pr_clean_sha,
            )
        finally:
            os.chdir(orig_cwd)

    def test_closed_pr_sha_mismatch_expiry_gates_deletion_on_idempotent_recovery_comment(self) -> None:
        closed_sha = "1" * 40
        moved_sha = "2" * 40
        closed_pr = prune_merged_branches.PullRequestInfo(
            number=2435,
            state="closed",
            head_ref="stitch/pr2435",
            head_sha=closed_sha,
            merged=False,
            closed_at="2026-11-01T00:00:00Z",
        )
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="b" * 40)

        # Below thresholds -> skip_sha_mismatch
        d_keep = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=10,
            min_commits_behind=250,
            age_days=5.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_keep.action, "skip_sha_mismatch")

        # Moderate clean drift below severe-drift threshold -> preserve until 14d TTL
        d_moderate_clean = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=500,
            min_commits_behind=250,
            age_days=2.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_moderate_clean.action, "skip_sha_mismatch")

        # Severe drift (>= 1000) below 0.083d minimum safety age floor -> preserve
        d_severe_too_young = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=3764,
            min_commits_behind=250,
            age_days=0.05,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_severe_too_young.action, "skip_sha_mismatch")

        # Severe drift (>= 1000) at or above minimum safety age floor -> archive-backed expiry
        d_behind = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=3764,
            min_commits_behind=250,
            age_days=2.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_behind.action, "delete_closed_sha_mismatch_expired")

        # Exceeds custom age threshold -> delete_closed_sha_mismatch_expired (and defers in stale_mode)
        d_aged = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=10,
            min_commits_behind=250,
            age_days=10.5,
            closed_sha_mismatch_max_age_days=10,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_aged.action, "delete_closed_sha_mismatch_expired")

        d_aged_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            stale_mode=True,
            commits_behind=10,
            min_commits_behind=250,
            age_days=10.5,
            closed_sha_mismatch_max_age_days=10,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_aged_stale.action, "skip_handled_by_pr_reconciliation")

        # Matching closed-unmerged SHA past age threshold -> delete_closed_unmerged_expired
        d_closed_unmerged_aged = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr2435",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=10,
            min_commits_behind=250,
            age_days=14.5,
            closed_sha_mismatch_max_age_days=14,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_closed_unmerged_aged.action, "delete_closed_unmerged_expired")

        # End-to-end: recent closed-PR SHA-mismatch branch is preserved within TTL.
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr2435", base_sha)
        pr_head_sha = self._commit_file(work, "pr2435_base.txt", "base\n", "pr2435 base")
        pr_moved_sha = self._commit_file(work, "pr2435_late.txt", "late\n", "pr2435 late push after close")
        self._git(work, "push", "-u", "origin", "stitch/pr2435")

        self._git(work, "checkout", "main")
        self._commit_file(work, "main1.txt", "1\n", "advance main 1")
        self._commit_file(work, "main2.txt", "2\n", "advance main 2")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 2435,
                        "state": "closed",
                        "merged_at": None,
                        "closed_at": "2026-11-01T00:00:00Z",
                        "head": {"ref": "stitch/pr2435", "sha": pr_head_sha},
                    }
                ]
            ),
            encoding="utf-8",
        )

        orig_cwd = os.getcwd()
        try:
            os.chdir(work)
            for dry in (True, False):
                with (
                    mock.patch("urllib.request.urlopen", side_effect=AssertionError("no API calls expected for fresh closed branch")),
                    contextlib.redirect_stdout(io.StringIO()) as output,
                ):
                    args = [
                        "--prefix", "", "--repo", "Kaleaon/Linkpoint-Android",
                        "--min-commits-behind", "2", "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                    ]
                    if dry:
                        args.append("--dry-run")
                    self.assertEqual(prune_merged_branches.main(args), 0)
                self.assertIn("preserving branch within TTL", output.getvalue())
                self._git(work, "fetch", "--prune", "origin")
                self.assertEqual(self._git(work, "rev-parse", "origin/stitch/pr2435"), pr_moved_sha)
        finally:
            os.chdir(orig_cwd)

    def test_protected_branches_open_prs_and_cli_validation_guards_for_expiry_lifecycle(self) -> None:
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=3054,
            state="closed",
            head_ref="main",
            head_sha="1" * 40,
            merged=True,
        )
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="b" * 40)
        aged_comment = prune_merged_branches.RecoveryCommentInfo(
            exists=True,
            age_days=30.0,
            recovery_pr_recorded=True,
        )

        for protected in ("main", "master", "HEAD", "stitch/pr-assets", "import-build", "tests-only"):
            with self.subTest(protected=protected):
                d = prune_merged_branches.classify_reconciliation_branch(
                    branch=protected,
                    current_sha="2" * 40,
                    is_git_merged=False,
                    open_pr_branches=frozenset(),
                    closed_prs=[merged_pr],
                    commits_behind=1000,
                    age_days=60.0,
                    tree_eval=clean_eval,
                    recovery_comment=aged_comment,
                )
                self.assertEqual(d.action, "skip_protected")

        d_open = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr3054",
            current_sha="2" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset({"stitch/pr3054"}),
            closed_prs=[merged_pr],
            commits_behind=1000,
            age_days=60.0,
            tree_eval=clean_eval,
            recovery_comment=aged_comment,
        )
        self.assertEqual(d_open.action, "skip_open_pr")

        # CLI argument validation rejects negative thresholds and invalid archive prefixes with exit code 2.
        for bad_args, expected_err in (
            (["--clean-grace-days", "-1"], "--clean-grace-days must be a non-negative integer"),
            (
                ["--clean-severe-drift-commits", "-1"],
                "--clean-severe-drift-commits must be a non-negative integer",
            ),
            (
                ["--closed-sha-mismatch-max-age-days", "-5"],
                "--closed-sha-mismatch-max-age-days must be a non-negative integer",
            ),
            (["--archive-ref-prefix", "bad..prefix"], "invalid --archive-ref-prefix value"),
        ):
            with self.subTest(bad_args=bad_args):
                res = subprocess.run(
                    [sys.executable, str(PRUNE_PY_SCRIPT), *bad_args],
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(res.returncode, 2)
                self.assertIn(expected_err, res.stderr)

    def test_triage_markdown_and_branch_hygiene_workflow_report_new_expiry_counts_and_token_status(self) -> None:
        report_dict = {
            "deleted_by_reason": {
                "delete_post_merge_clean_expired": 3,
                "delete_closed_sha_mismatch_expired": 2,
                "delete_post_merge_conflict_expired": 1,
            },
            "skipped_post_merge_commits": [],
            "skipped_sha_mismatch": [],
        }
        md_unset = "\n".join(
            prune_merged_branches.render_hygiene_triage_markdown(
                report_dict,
                dry_run=False,
                pr_create_token_configured=False,
            )
        )
        self.assertIn("Deleted expired clean post-merge branches (`delete_post_merge_clean_expired`):** `3`", md_unset)
        self.assertIn(
            "Deleted expired closed-PR SHA-mismatch branches (`delete_closed_sha_mismatch_expired`):** `2`",
            md_unset,
        )
        self.assertIn("`PR_AUTOMATION_TOKEN` (`PR_CREATE_TOKEN`):** `not configured", md_unset)

        md_set = "\n".join(
            prune_merged_branches.render_hygiene_triage_markdown(
                report_dict,
                dry_run=False,
                pr_create_token_configured=True,
            )
        )
        self.assertIn("`PR_AUTOMATION_TOKEN` (`PR_CREATE_TOKEN`):** `configured", md_set)

        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertIn("clean_grace_days:", hygiene_wf)
        self.assertIn("closed_sha_mismatch_max_age_days:", hygiene_wf)
        self.assertIn("archive_ref_prefix:", hygiene_wf)
        self.assertIn('--clean-grace-days "${CLEAN_GRACE_DAYS}"', hygiene_wf)
        self.assertIn('--closed-sha-mismatch-max-age-days "${CLOSED_SHA_MISMATCH_MAX_AGE_DAYS}"', hygiene_wf)
        self.assertIn('--archive-ref-prefix "${ARCHIVE_REF_PREFIX}"', hygiene_wf)
        self.assertIn("pr_create_token_configured=pr_create_token_configured", hygiene_wf)

    def test_clean_post_merge_severe_drift_expiry_with_archive_ref_and_token_interaction(self) -> None:
        merged_sha = "1" * 40
        clean_sha = "2" * 40
        merged_pr = prune_merged_branches.PullRequestInfo(
            number=3453,
            state="closed",
            head_ref="stitch/pr3453",
            head_sha=merged_sha,
            merged=True,
            merged_at="2026-12-20T00:00:00Z",
        )
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="c" * 40)
        young_comment = prune_merged_branches.RecoveryCommentInfo(exists=True, age_days=0.2)

        # 1. Severe drift (1000+ behind) with archive_ref_prefix and existing recovery comment expires immediately.
        d_severe = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr3453",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=1000,
            age_days=0.5,
            tree_eval=clean_eval,
            recovery_comment=young_comment,
            clean_grace_days=2,
            clean_severe_drift_commits=1000,
            archive_ref_prefix="archive/post-merge/",
        )
        self.assertEqual(d_severe.action, "delete_post_merge_clean_expired")

        # 2. In stale_mode, defers to PR reconciliation pass.
        d_severe_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr3453",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            stale_mode=True,
            commits_behind=1000,
            age_days=0.5,
            tree_eval=clean_eval,
            recovery_comment=young_comment,
            clean_grace_days=2,
            clean_severe_drift_commits=1000,
            archive_ref_prefix="archive/post-merge/",
        )
        self.assertEqual(d_severe_stale.action, "skip_handled_by_pr_reconciliation")

        # 3. Without archive_ref_prefix, severe drift alone does NOT bypass grace window.
        d_no_archive = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr3453",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=1000,
            age_days=0.5,
            tree_eval=clean_eval,
            recovery_comment=young_comment,
            clean_grace_days=2,
            clean_severe_drift_commits=1000,
            archive_ref_prefix="",
        )
        self.assertEqual(d_no_archive.action, "skip_post_merge_commits")

        # 4. Without an existing recovery comment, severe drift NEVER deletes the branch.
        d_no_comment = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr3453",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=1200,
            age_days=5.0,
            tree_eval=clean_eval,
            recovery_comment=prune_merged_branches.RecoveryCommentInfo(exists=False),
            clean_grace_days=2,
            clean_severe_drift_commits=1000,
            archive_ref_prefix="archive/post-merge/",
        )
        self.assertEqual(d_no_comment.action, "skip_post_merge_commits")

        # 5. Below severe-drift cap (999 behind) with young comment -> preserved until 2-day grace elapses.
        d_below_cap = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/pr3453",
            current_sha=clean_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[merged_pr],
            commits_behind=999,
            age_days=5.0,
            tree_eval=clean_eval,
            recovery_comment=young_comment,
            clean_grace_days=2,
            clean_severe_drift_commits=1000,
            archive_ref_prefix="archive/post-merge/",
        )
        self.assertEqual(d_below_cap.action, "skip_post_merge_commits")

        # 6. End-to-end: severe-drift archive-ref push + deletion when PR_CREATE_TOKEN is unset,
        # fail-closed when create_archive_ref fails, and preserved when PR_CREATE_TOKEN is configured.
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        self._git(work, "checkout", "-b", "stitch/pr3453", base_sha)
        pr_head_sha = self._commit_file(work, "base3453.txt", "base\n", "pr3453 base")
        pr_clean_sha = self._commit_file(work, "fix3453.txt", "clean fix\n", "pr3453 late push")
        self._git(work, "push", "-u", "origin", "stitch/pr3453")

        self._git(work, "checkout", "main")
        self._commit_file(work, "base3453.txt", "base\n", "squash pr3453")
        self._commit_file(work, "advance3453.txt", "adv\n", "advance main")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 3453,
                        "state": "closed",
                        "merged_at": "2026-12-20T00:00:00Z",
                        "head": {"ref": "stitch/pr3453", "sha": pr_head_sha},
                    }
                ]
            ),
            encoding="utf-8",
        )

        class _FakeResp:
            def __init__(self, payload: object, status: int = 200) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.status = status

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> _FakeResp:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        recent_iso = prune_merged_branches.datetime.now(
            prune_merged_branches.timezone.utc
        ).strftime("%Y-%m-%dT%H:%M:%SZ")
        recent_comment = [
            {
                "body": f"<!-- post-merge-push-guard:stitch/pr3453:{pr_clean_sha} -->\nCompare link",
                "created_at": recent_iso,
            }
        ]

        def _recent_comment_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            if req.method == "GET" and "/issues/3453/comments" in req.full_url:
                return _FakeResp(recent_comment)
            raise AssertionError(f"unexpected request: {req.method} {req.full_url}")

        base_cli = [
            "--prefix",
            "",
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--min-commits-behind",
            "2",
            "--clean-grace-days",
            "2",
            "--clean-severe-drift-commits",
            "2",
            "--archive-ref-prefix",
            "archive/post-merge/",
            "--open-pr-branches-file",
            str(open_prs_file),
            "--closed-prs-file",
            str(closed_prs_file),
        ]

        orig_cwd = os.getcwd()
        try:
            os.chdir(work)
            # When PR_CREATE_TOKEN is configured, severe drift does NOT bypass grace window (draft PR recovery runs first).
            with (
                mock.patch("urllib.request.urlopen", side_effect=_recent_comment_urlopen),
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": "dedicated-token"}, clear=False),
                contextlib.redirect_stdout(io.StringIO()) as output_with_token,
            ):
                self.assertEqual(prune_merged_branches.main(base_cli), 0)
            self.assertIn("Preserving origin/stitch/pr3453", output_with_token.getvalue())
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr3453").split()[0], pr_clean_sha)
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/tags/archive/post-merge/stitch/pr3453"), "")

            # Fail-closed when create_archive_ref fails: branch remains intact and exit code is 1.
            with (
                mock.patch("urllib.request.urlopen", side_effect=_recent_comment_urlopen),
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": ""}, clear=False),
                mock.patch.object(
                    prune_merged_branches,
                    "create_archive_ref",
                    side_effect=prune_merged_branches.PruneError("simulated archive push failure"),
                ),
                contextlib.redirect_stdout(io.StringIO()),
                contextlib.redirect_stderr(io.StringIO()) as err_buf,
            ):
                self.assertEqual(prune_merged_branches.main(base_cli), 1)
            self.assertIn("archive ref creation failed", err_buf.getvalue())
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr3453").split()[0], pr_clean_sha)

            # Live run without PR_CREATE_TOKEN pushes verified archive ref BEFORE deleting remote head.
            with (
                mock.patch("urllib.request.urlopen", side_effect=_recent_comment_urlopen),
                mock.patch.dict(os.environ, {"GH_TOKEN": "gh-tok", "PR_CREATE_TOKEN": ""}, clear=False),
                contextlib.redirect_stdout(io.StringIO()) as output_live,
            ):
                self.assertEqual(prune_merged_branches.main(base_cli), 0)
            self.assertIn("Created archive ref 'refs/tags/archive/post-merge/stitch/pr3453'", output_live.getvalue())
            self.assertIn("Deleted origin/stitch/pr3453", output_live.getvalue())
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/pr3453"), "")
            self.assertEqual(
                self._git(work, "ls-remote", "origin", "refs/tags/archive/post-merge/stitch/pr3453").split()[0],
                pr_clean_sha,
            )
        finally:
            os.chdir(orig_cwd)

    def test_git_auth_environment_resets_inherited_extraheader_without_token_in_argv(self) -> None:
        base = Path(self.enterContext(tempfile.TemporaryDirectory()))
        work = base / "work"
        work.mkdir()
        self._git(work, "init", "-b", "main")
        self._git(work, "remote", "add", "origin", "https://github.com/Kaleaon/Linkpoint-Android.git")
        self._git(work, "remote", "add", "ghe", "https://ghe.example.com:8443/org/repo.git")
        self._git(work, "remote", "add", "ssh-origin", "git@github.com:Kaleaon/Linkpoint-Android.git")
        self._git(work, "remote", "add", "local-origin", str(base / "local.git"))

        dummy = "dummy-token"
        expected_basic = base64.b64encode(b"x-access-token:dummy-token").decode("ascii")
        inherited = {
            "GIT_CONFIG_COUNT": "1",
            "GIT_CONFIG_KEY_0": "credential.helper",
            "GIT_CONFIG_VALUE_0": "",
            "GIT_TRACE_CURL": "1",
        }
        with mock.patch.dict(os.environ, inherited):
            for remote, host in (("origin", "github.com"), ("ghe", "ghe.example.com:8443")):
                env = prune_merged_branches._git_auth_environment(remote, dummy, cwd=work)
                self.assertIsNotNone(env)
                self.assertEqual(env["GIT_CONFIG_COUNT"], "3")
                self.assertEqual(env["GIT_CONFIG_KEY_0"], "credential.helper")
                self.assertEqual(env["GIT_CONFIG_KEY_1"], f"http.https://{host}/.extraheader")
                self.assertEqual(env["GIT_CONFIG_VALUE_1"], "")
                self.assertEqual(env["GIT_CONFIG_KEY_2"], f"http.https://{host}/.extraheader")
                self.assertEqual(env["GIT_CONFIG_VALUE_2"], f"AUTHORIZATION: basic {expected_basic}")
                self.assertNotIn("GIT_TRACE_CURL", env)
            self.assertEqual(os.environ["GIT_CONFIG_COUNT"], "1")
            self.assertEqual(os.environ["GIT_TRACE_CURL"], "1")

        for remote, token in (("origin", None), ("origin", ""), ("ssh-origin", dummy), ("local-origin", dummy), ("missing", dummy)):
            self.assertIsNone(prune_merged_branches._git_auth_environment(remote, token, cwd=work))

        result = subprocess.CompletedProcess([], 0, "", "")
        with (
            mock.patch.object(prune_merged_branches, "_git_auth_environment", return_value={"DUMMY": "credential"}) as auth,
            mock.patch.object(prune_merged_branches, "run_git", return_value=result) as run,
        ):
            prune_merged_branches.push_recovery_branch("origin", "a" * 40, "follow-up/test", token=dummy, cwd=work)
            auth.assert_called_once_with("origin", dummy, cwd=work)
            run.assert_called_once_with(
                ["push", "origin", f"{'a' * 40}:refs/heads/follow-up/test"],
                cwd=work,
                env={"DUMMY": "credential"},
            )

    def test_classify_draft_expiry_enforces_prefix_fork_protected_keep_draft_and_three_conditions(self) -> None:
        self.assertEqual(
            prune_merged_branches.DEFAULT_DRAFT_EXPIRY_PREFIXES,
            ("dot/", "codex/", "stitch/"),
        )
        sha = "a" * 40
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict", detail="CONFLICT")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="b" * 40)
        base_kwargs: dict[str, object] = {
            "current_sha": sha,
            "automated_prefixes": prune_merged_branches.DEFAULT_DRAFT_EXPIRY_PREFIXES,
            "base_branch": "main",
            "tree_eval": conflict_eval,
            "commits_behind": 10,
            "min_commits_behind": 250,
            "inactivity_days": 10.0,
            "ttl_days": 7,
        }

        def make_draft(**overrides: object) -> prune_merged_branches.PullRequestInfo:
            defaults: dict[str, object] = {
                "number": 5047,
                "state": "open",
                "head_ref": "dot/stale-draft",
                "head_sha": sha,
                "head_repo_full_name": "Kaleaon/Linkpoint-Android",
                "base_repo_full_name": "Kaleaon/Linkpoint-Android",
                "is_draft": True,
                "labels": (),
                "base_ref": "main",
            }
            defaults.update(overrides)
            return prune_merged_branches.PullRequestInfo(**defaults)  # type: ignore[arg-type]

        # 1. Non-draft PR skipped.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(pr=make_draft(is_draft=False), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_not_draft",
        )
        # 2. Protected branch (BASE_PROTECTED_BRANCHES) skipped.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(pr=make_draft(head_ref="stitch/pr-assets"), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_protected",
        )
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(pr=make_draft(head_ref="main"), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_protected",
        )
        # 3. Fork draft PR skipped.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(
                pr=make_draft(head_repo_full_name="contributor/Linkpoint-Android"),
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_fork",
        )
        # 4. codex/ is included in automated prefixes while human prefixes remain excluded.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(
                pr=make_draft(head_ref="codex/experiment"),
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "review_stale_draft",
        )
        for human_branch in ("fix/human-wip", "feat/new-ui"):
            self.assertEqual(
                prune_merged_branches.classify_draft_expiry(pr=make_draft(head_ref=human_branch), **base_kwargs).action,  # type: ignore[arg-type]
                "skip_non_automated_prefix",
            )
        # 5. keep-draft label (case-insensitive) opts out.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(pr=make_draft(labels=("Keep-Draft",)), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_keep_draft",
        )
        # 6. Empty prefix allowlist fails closed.
        with self.assertRaises(prune_merged_branches.PruneError):
            prune_merged_branches.classify_draft_expiry(
                pr=make_draft(),
                **{**base_kwargs, "automated_prefixes": ("",)},  # type: ignore[arg-type]
            )
        # 7. Clean draft below min_commits_behind skipped even when past TTL.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(
                pr=make_draft(),
                **{**base_kwargs, "tree_eval": clean_eval, "commits_behind": 100},  # type: ignore[arg-type]
            ).action,
            "skip_not_conflicting_or_stale",
        )
        # 8. Clean draft AT min_commits_behind and past TTL qualifies for manual review.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(
                pr=make_draft(),
                **{**base_kwargs, "tree_eval": clean_eval, "commits_behind": 250},  # type: ignore[arg-type]
            ).action,
            "review_stale_draft",
        )
        # 9. Conflicting draft within TTL skipped.
        self.assertEqual(
            prune_merged_branches.classify_draft_expiry(
                pr=make_draft(),
                **{**base_kwargs, "inactivity_days": 6.9},  # type: ignore[arg-type]
            ).action,
            "skip_within_ttl",
        )
        # 10. Open state and verified base are required even for a read-only preview.
        for overrides, expected in (({"state": "closed"}, "skip_not_open"), ({"base_ref": ""}, "skip_other_base")):
            self.assertEqual(
                prune_merged_branches.classify_draft_expiry(pr=make_draft(**overrides), **base_kwargs).action,  # type: ignore[arg-type]
                expected,
            )

    def test_run_draft_preview_never_mutates_even_without_dry_run(self) -> None:
        _, work = self._setup_repo_with_remote()
        old_commit_env = {
            **os.environ,
            "GIT_AUTHOR_DATE": "2026-12-01T00:00:00Z",
            "GIT_COMMITTER_DATE": "2026-12-01T00:00:00Z",
        }
        now_ts = prune_merged_branches._parse_iso8601_timestamp("2026-12-25T12:00:00Z")
        assert now_ts is not None

        # Create conflicting base file on main.
        self._git(work, "checkout", "main")
        (work / "shared.txt").write_text("base\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        self._git(work, "commit", "-m", "add shared.txt")
        self._git(work, "push", "origin", "main")
        base_sha = self._git(work, "rev-parse", "origin/main")

        def make_conflict_branch(name: str, content: str) -> str:
            self._git(work, "checkout", "-b", name, base_sha)
            (work / "shared.txt").write_text(content, encoding="utf-8")
            self._git(work, "add", "shared.txt")
            subprocess.run(
                ["git", "commit", "-m", f"conflict on {name}"],
                cwd=work,
                env=old_commit_env,
                capture_output=True,
                text=True,
                check=True,
            )
            self._git(work, "push", "origin", name)
            sha = self._git(work, "rev-parse", name)
            self._git(work, "checkout", "main")
            return sha

        sha_warn = make_conflict_branch("dot/warn-me", "warn-branch\n")
        sha_close_1 = make_conflict_branch("dot/close-1", "close-1\n")
        sha_close_2 = make_conflict_branch("stitch/close-2", "close-2\n")
        sha_human = make_conflict_branch("fix/human-draft", "human\n")
        sha_keep = make_conflict_branch("dot/keep-me", "keep\n")

        # Advance main on shared.txt so all branches conflict via git merge-tree.
        (work / "shared.txt").write_text("main-updated\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        self._git(work, "commit", "-m", "update shared.txt on main")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_payload = [
            {
                "number": 5001,
                "state": "open",
                "draft": True,
                "updated_at": "2026-12-05T00:00:00Z",
                "labels": [],
                "head": {"ref": "dot/warn-me", "sha": sha_warn, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 5002,
                "state": "open",
                "draft": True,
                "updated_at": "2026-12-02T00:00:00Z",
                "labels": [],
                "head": {"ref": "dot/close-1", "sha": sha_close_1, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 5003,
                "state": "open",
                "draft": True,
                "updated_at": "2026-12-03T00:00:00Z",
                "labels": [],
                "head": {"ref": "stitch/close-2", "sha": sha_close_2, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 5004,
                "state": "open",
                "draft": True,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [],
                "head": {"ref": "fix/human-draft", "sha": sha_human, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 5005,
                "state": "open",
                "draft": True,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [{"name": "keep-draft"}],
                "head": {"ref": "dot/keep-me", "sha": sha_keep, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
        ]

        # An attacker could plant an old warning marker. The preview must never query
        # comments (including this hypothetical forged warning) or use them to authorize action.
        observed_requests: list[tuple[str, str]] = []
        forged_warning = f"<!-- draft-pr-expiry-warning:dot/close-1:{sha_close_1} -->"

        class _FakeResp:
            def __init__(self, payload: object, headers: dict[str, str] | None = None) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.headers = headers or {}
                self.status = 200

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> "_FakeResp":
                return self

            def __exit__(self, *args: object) -> None:
                return None

        def fake_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            url = req.full_url
            method = req.get_method()
            observed_requests.append((method, url))
            if method == "GET" and "/pulls?state=open" in url:
                return _FakeResp(open_prs_payload)
            if method == "GET" and "/comments" in url:
                raise AssertionError(f"Preview must never read a forged comment marker: {forged_warning}")
            raise AssertionError(f"Unexpected HTTP request: {method} {url}")

        refs_before = self._git(work, "ls-remote", "origin")
        for dry_run in (True, False):
            with self.subTest(dry_run=dry_run):
                report_path = work / "draft-preview.json"
                with (
                    mock.patch("urllib.request.urlopen", side_effect=fake_urlopen),
                    contextlib.redirect_stdout(io.StringIO()) as output,
                ):
                    rc = prune_merged_branches.run_draft_expiry(
                        repo="Kaleaon/Linkpoint-Android",
                        remote="origin",
                        base_branch="main",
                        automated_prefixes=("dot/", "stitch/"),
                        min_commits_behind=250,
                        ttl_days=7,
                        max_candidates=2,
                        report_json=report_path,
                        token="gh-tok",
                        dry_run=dry_run,
                        now=now_ts,
                        cwd=work,
                    )
                self.assertEqual(rc, 0)
                self.assertEqual(refs_before, self._git(work, "ls-remote", "origin"))
                report = json.loads(report_path.read_text(encoding="utf-8"))
                self.assertTrue(report["report_only"])
                self.assertTrue(report["dry_run"])
                self.assertEqual(report["closed"], 0)
                self.assertEqual(report["warned"], 0)
                self.assertEqual(report["deleted_branches"], 0)
                self.assertEqual(report["eligible_count"], 3)
                self.assertEqual(report["deferred_by_cap"], 1)
                self.assertEqual([d["pr_number"] for d in report["review_candidates"]], [5002, 5003])
                self.assertEqual([d["sha"] for d in report["review_candidates"]], [sha_close_1, sha_close_2])
                self.assertEqual(report["skipped_counts"]["skip_keep_draft"], 1)
                self.assertEqual(report["skipped_counts"]["skip_non_automated_prefix"], 1)
                self.assertNotIn(sha_warn, output.getvalue())
                self.assertIn("All PRs and refs retained", output.getvalue())
        self.assertEqual(len(observed_requests), 2)
        self.assertTrue(all(method == "GET" and "/pulls?state=open" in url for method, url in observed_requests))

        # Exercise the public CLI, including the old expiry/max-closures option
        # aliases and an archive prefix that must not produce an archive.
        input_file = work / "open-prs.json"
        input_file.write_text(json.dumps(open_prs_payload), encoding="utf-8")
        cli_report = work / "draft-cli-preview.json"
        cli = subprocess.run(
            [
                sys.executable, str(REPO_ROOT / "tools/ci/prune_merged_branches.py"),
                "--expire-stale-drafts", "--draft-max-closures", "2",
                "--archive-ref-prefix", "archive/expired-draft/",
                "--repo", "Kaleaon/Linkpoint-Android",
                "--open-prs-file", str(input_file),
                "--report-json", str(cli_report),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(cli.returncode, 0, cli.stderr)
        self.assertTrue(json.loads(cli_report.read_text(encoding="utf-8"))["report_only"])
        self.assertEqual(refs_before, self._git(work, "ls-remote", "origin"))

    def test_draft_expiry_fails_closed_on_api_error_incomplete_pagination_and_merge_tree_error(self) -> None:
        _, work = self._setup_repo_with_remote()
        self._git(work, "checkout", "-b", "dot/err-branch")
        self._commit_file(work, "a.txt", "a\n", "commit a")
        self._git(work, "push", "origin", "dot/err-branch")
        sha = self._git(work, "rev-parse", "dot/err-branch")
        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        # 1. API HTTP 500 fails closed.
        def http_500(req: urllib.request.Request, timeout: int = 30) -> object:
            raise urllib.error.HTTPError(req.full_url, 500, "Server Error", hdrs=None, fp=io.BytesIO(b"boom"))  # type: ignore[arg-type]

        with mock.patch("urllib.request.urlopen", side_effect=http_500):
            with self.assertRaises(prune_merged_branches.PruneError):
                prune_merged_branches.run_draft_expiry(
                    repo="Kaleaon/Linkpoint-Android",
                    remote="origin",
                    base_branch="main",
                    cwd=work,
                )

        # 2. Missing pagination page (Link rel="next" followed by empty list) fails closed.
        class _PageResp:
            def __init__(self, payload: object, headers: dict[str, str]) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.headers = headers

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> "_PageResp":
                return self

            def __exit__(self, *args: object) -> None:
                return None

        def incomplete_pagination(req: urllib.request.Request, timeout: int = 30) -> _PageResp:
            if "page=1" in req.full_url:
                return _PageResp(
                    [
                        {
                            "number": 1,
                            "state": "open",
                            "draft": True,
                            "head": {"ref": "dot/err-branch", "sha": sha, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                            "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                        }
                    ],
                    {"Link": '<https://api.github.com/repos/Kaleaon/Linkpoint-Android/pulls?page=2>; rel="next"'},
                )
            return _PageResp([], {})

        with mock.patch("urllib.request.urlopen", side_effect=incomplete_pagination):
            with self.assertRaises(prune_merged_branches.PruneError) as ctx:
                prune_merged_branches.fetch_open_prs_via_rest("Kaleaon/Linkpoint-Android")
        self.assertIn("incomplete pagination", str(ctx.exception))

        # 3. git merge-tree error fails closed for the entire run.
        pr = prune_merged_branches.PullRequestInfo(
            number=5099,
            state="open",
            head_ref="dot/err-branch",
            head_sha=sha,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            is_draft=True,
            base_ref="main",
        )
        with mock.patch.object(
            prune_merged_branches,
            "evaluate_tree_equivalence",
            return_value=prune_merged_branches.TreeMergeEvaluation(status="error", detail="corrupt tree"),
        ):
            with self.assertRaises(prune_merged_branches.PruneError) as mt_ctx:
                prune_merged_branches.collect_draft_expiry_decisions(
                    open_prs=[pr],
                    remote="origin",
                    base_branch="main",
                    automated_prefixes=("dot/", "stitch/"),
                    cwd=work,
                )
        self.assertIn("git merge-tree failed", str(mt_ctx.exception))

    def test_draft_preview_is_separate_manual_read_only_workflow(self) -> None:
        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertNotIn("--expire-stale-drafts", hygiene_wf)
        self.assertNotIn("--preview-stale-drafts", hygiene_wf)
        preview_wf = (REPO_ROOT / ".github/workflows/draft-staleness-preview.yml").read_text(encoding="utf-8")
        self.assertIn("workflow_dispatch:", preview_wf)
        self.assertNotIn("schedule:", preview_wf)
        self.assertIn("contents: read", preview_wf)
        self.assertIn("pull-requests: read", preview_wf)
        self.assertNotIn(": write", preview_wf)
        self.assertIn("persist-credentials: false", preview_wf)
        self.assertIn("--preview-stale-drafts", preview_wf)
        self.assertIn("--dry-run", preview_wf)
        self.assertNotIn("secrets.", preview_wf)
        self.assertNotIn("git push", preview_wf)
        self.assertNotIn("archive-ref-prefix", preview_wf)
        self.assertIn("github.event.repository.default_branch", preview_wf)
        self.assertIn('--draft-ttl-days "${TTL_DAYS}"', preview_wf)
        self.assertIn('--draft-max-candidates "${MAX_CANDIDATES}"', preview_wf)
        self.assertIn("--draft-prefix codex/", preview_wf)

    def test_classify_automated_pr_expiry_rules_and_opt_outs(self) -> None:
        sha = "c" * 40
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict", detail="CONFLICT")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="d" * 40)
        base_kwargs: dict[str, object] = {
            "current_sha": sha,
            "automated_prefixes": prune_merged_branches.DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES,
            "base_branch": "main",
            "tree_eval": conflict_eval,
            "commits_behind": 10,
            "min_commits_behind": 250,
            "commit_age_days": 10.0,
            "ttl_days": 7,
            "grace_hours": 48.0,
        }

        def make_pr(**overrides: object) -> prune_merged_branches.PullRequestInfo:
            defaults: dict[str, object] = {
                "number": 5200,
                "state": "open",
                "head_ref": "codex/stale-auto-pr",
                "head_sha": sha,
                "head_repo_full_name": "Kaleaon/Linkpoint-Android",
                "base_repo_full_name": "Kaleaon/Linkpoint-Android",
                "is_draft": False,
                "labels": (),
                "base_ref": "main",
                "in_merge_queue": False,
            }
            defaults.update(overrides)
            return prune_merged_branches.PullRequestInfo(**defaults)  # type: ignore[arg-type]

        # Drafts, closed, merge queue, protected, forks, non-main base, human prefixes, opt-out labels skipped.
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(pr=make_pr(is_draft=True), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_draft",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(pr=make_pr(state="closed"), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_not_open",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(pr=make_pr(in_merge_queue=True), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_in_merge_queue",
        )
        for protected_branch in ("main", "stitch/pr-assets"):
            self.assertEqual(
                prune_merged_branches.classify_automated_pr_expiry(
                    pr=make_pr(head_ref=protected_branch),
                    **base_kwargs,  # type: ignore[arg-type]
                ).action,
                "skip_protected",
            )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_repo_full_name="forker/Linkpoint-Android"),
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_fork",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(pr=make_pr(base_ref="release"), **base_kwargs).action,  # type: ignore[arg-type]
            "skip_other_base",
        )
        for human_branch in ("fix/manual", "feat/human"):
            self.assertEqual(
                prune_merged_branches.classify_automated_pr_expiry(
                    pr=make_pr(head_ref=human_branch),
                    **base_kwargs,  # type: ignore[arg-type]
                ).action,
                "skip_non_automated_prefix",
            )
        for label in ("keep-open", "Keep-Open", "keep-draft", "KEEP-DRAFT"):
            self.assertEqual(
                prune_merged_branches.classify_automated_pr_expiry(
                    pr=make_pr(labels=(label,)),
                    **base_kwargs,  # type: ignore[arg-type]
                ).action,
                "skip_keep_label",
            )
        with self.assertRaises(prune_merged_branches.PruneError):
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                **{**base_kwargs, "automated_prefixes": ("",)},  # type: ignore[arg-type]
            )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                **{**base_kwargs, "current_sha": "e" * 40},  # type: ignore[arg-type]
            ).action,
            "skip_sha_mismatch",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                **{**base_kwargs, "tree_eval": clean_eval, "commits_behind": 100},  # type: ignore[arg-type]
            ).action,
            "skip_not_conflicting_or_stale",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                **{**base_kwargs, "commit_age_days": 6.9},  # type: ignore[arg-type]
            ).action,
            "skip_within_ttl",
        )
        # Automated prefixes (dot/, codex/, stitch/) transition warn -> wait_grace -> close.
        for auto_branch in ("dot/a", "codex/b", "stitch/c"):
            self.assertEqual(
                prune_merged_branches.classify_automated_pr_expiry(
                    pr=make_pr(head_ref=auto_branch),
                    **base_kwargs,  # type: ignore[arg-type]
                ).action,
                "warn",
            )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                warning_comment=prune_merged_branches.AutomatedPrExpiryWarningInfo(exists=True, age_hours=24.0),
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "wait_grace",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                warning_comment=prune_merged_branches.AutomatedPrExpiryWarningInfo(exists=True, age_hours=48.0),
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "close",
        )
        # Clean branch with >= min_commits_behind and past TTL also qualifies.
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                **{**base_kwargs, "tree_eval": clean_eval, "commits_behind": 250},  # type: ignore[arg-type]
            ).action,
            "warn",
        )

    def test_run_automated_pr_expiry_dry_run_and_two_step_live_lifecycle(self) -> None:
        _, work = self._setup_repo_with_remote()
        old_commit_env = {
            **os.environ,
            "GIT_AUTHOR_DATE": "2026-12-01T00:00:00Z",
            "GIT_COMMITTER_DATE": "2026-12-01T00:00:00Z",
        }
        now_pass1 = prune_merged_branches._parse_iso8601_timestamp("2026-12-20T12:00:00Z")
        now_pass2_within_grace = prune_merged_branches._parse_iso8601_timestamp("2026-12-21T12:00:00Z")
        now_pass3_after_grace = prune_merged_branches._parse_iso8601_timestamp("2026-12-23T00:00:00Z")
        assert now_pass1 is not None and now_pass2_within_grace is not None and now_pass3_after_grace is not None

        self._git(work, "checkout", "main")
        (work / "shared.txt").write_text("base\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        self._git(work, "commit", "-m", "add shared.txt")
        self._git(work, "push", "origin", "main")
        base_sha = self._git(work, "rev-parse", "origin/main")

        def make_conflict_branch(name: str, content: str) -> str:
            self._git(work, "checkout", "-b", name, base_sha)
            (work / "shared.txt").write_text(content, encoding="utf-8")
            self._git(work, "add", "shared.txt")
            subprocess.run(
                ["git", "commit", "-m", f"conflict on {name}"],
                cwd=work,
                env=old_commit_env,
                capture_output=True,
                text=True,
                check=True,
            )
            self._git(work, "push", "origin", name)
            sha = self._git(work, "rev-parse", name)
            self._git(work, "checkout", "main")
            return sha

        sha_dot = make_conflict_branch("dot/stale-1", "dot-1\n")
        sha_codex = make_conflict_branch("codex/stale-2", "codex-2\n")
        sha_stitch = make_conflict_branch("stitch/stale-3", "stitch-3\n")
        sha_human = make_conflict_branch("fix/human-pr", "human\n")
        sha_keep_open = make_conflict_branch("dot/keep-open-pr", "keep-open\n")
        sha_keep_draft = make_conflict_branch("codex/keep-draft-pr", "keep-draft\n")
        sha_draft = make_conflict_branch("dot/draft-pr", "draft\n")
        sha_mq = make_conflict_branch("stitch/in-mq", "mq\n")

        # Advance main so all branches conflict via git merge-tree.
        (work / "shared.txt").write_text("main-updated\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        self._git(work, "commit", "-m", "update shared.txt on main")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        # Note: updated_at is fresh (2026-12-20T11:55:00Z, 5 minutes ago) to prove commit_age_days is used.
        open_prs_payload = [
            {
                "number": 6001,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-20T11:55:00Z",
                "labels": [],
                "head": {"ref": "dot/stale-1", "sha": sha_dot, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6002,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-20T11:55:00Z",
                "labels": [],
                "head": {"ref": "codex/stale-2", "sha": sha_codex, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6003,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-20T11:55:00Z",
                "labels": [],
                "head": {"ref": "stitch/stale-3", "sha": sha_stitch, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6004,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [],
                "head": {"ref": "fix/human-pr", "sha": sha_human, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6005,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [{"name": "Keep-Open"}],
                "head": {"ref": "dot/keep-open-pr", "sha": sha_keep_open, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6006,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [{"name": "keep-draft"}],
                "head": {"ref": "codex/keep-draft-pr", "sha": sha_keep_draft, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6007,
                "state": "open",
                "draft": True,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [],
                "head": {"ref": "dot/draft-pr", "sha": sha_draft, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6008,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [],
                "merge_queue_entry": {"position": 1},
                "head": {"ref": "stitch/in-mq", "sha": sha_mq, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 6009,
                "state": "open",
                "draft": False,
                "updated_at": "2026-12-01T00:00:00Z",
                "labels": [],
                "head": {"ref": "dot/fork-pr", "sha": sha_dot, "repo": {"full_name": "external/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
        ]

        # 1. CLI --dry-run with offline fixture classifies 3 eligible PRs without mutating refs.
        fixture_file = work / "open-prs.json"
        fixture_file.write_text(json.dumps(open_prs_payload), encoding="utf-8")
        dry_report_path = work / "auto-pr-dry.json"
        refs_before = self._git(work, "ls-remote", "origin")
        cli = subprocess.run(
            [
                sys.executable,
                str(REPO_ROOT / "tools/ci/prune_merged_branches.py"),
                "--expire-stale-automated-prs",
                "--dry-run",
                "--repo",
                "Kaleaon/Linkpoint-Android",
                "--open-prs-file",
                str(fixture_file),
                "--report-json",
                str(dry_report_path),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(cli.returncode, 0, cli.stderr)
        self.assertEqual(refs_before, self._git(work, "ls-remote", "origin"))
        dry_report = json.loads(dry_report_path.read_text(encoding="utf-8"))
        self.assertEqual(dry_report["warn_eligible"], 3)
        self.assertEqual([c["pr_number"] for c in dry_report["warn_candidates"]], [6001, 6002, 6003])
        self.assertEqual(dry_report["skipped_counts"]["skip_non_automated_prefix"], 1)
        self.assertEqual(dry_report["skipped_counts"]["skip_keep_label"], 2)
        self.assertEqual(dry_report["skipped_counts"]["skip_draft"], 1)
        self.assertEqual(dry_report["skipped_counts"]["skip_in_merge_queue"], 1)
        self.assertEqual(dry_report["skipped_counts"]["skip_fork"], 1)

        # 2. Live two-step lifecycle with mocked GitHub REST API.
        comments_by_pr: dict[int, list[dict[str, str]]] = {6001: [], 6002: [], 6003: []}
        closed_prs: list[int] = []
        deleted_refs: list[str] = []
        live_shas = {
            "dot/stale-1": sha_dot,
            "codex/stale-2": sha_codex,
            "stitch/stale-3": sha_stitch,
        }
        current_iso_clock = ["2026-12-20T12:00:00Z"]

        class _FakeResp:
            def __init__(self, payload: object) -> None:
                self._body = json.dumps(payload).encode("utf-8") if payload is not None else b""
                self.headers: dict[str, str] = {}
                self.status = 200

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> "_FakeResp":
                return self

            def __exit__(self, *args: object) -> None:
                return None

        def fake_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            url = req.full_url
            method = req.get_method()
            if method == "GET" and "/pulls?state=open" in url:
                return _FakeResp(open_prs_payload)
            m_comments = re.search(r"/issues/(\d+)/comments", url)
            if m_comments:
                pr_num = int(m_comments.group(1))
                if method == "GET":
                    return _FakeResp(comments_by_pr.get(pr_num, []))
                if method == "POST":
                    body = json.loads(req.data.decode("utf-8"))["body"]  # type: ignore[union-attr]
                    comments_by_pr.setdefault(pr_num, []).append(
                        {"body": body, "created_at": current_iso_clock[0]}
                    )
                    return _FakeResp({"id": len(comments_by_pr[pr_num])})
            m_ref = re.search(r"/git/ref/heads/(.+)$", url)
            if method == "GET" and m_ref:
                branch = urllib.parse.unquote(m_ref.group(1))
                return _FakeResp({"object": {"sha": live_shas[branch]}})
            m_close = re.search(r"/pulls/(\d+)$", url)
            if method == "PATCH" and m_close:
                payload = json.loads(req.data.decode("utf-8"))  # type: ignore[union-attr]
                self.assertEqual(payload, {"state": "closed"})
                closed_prs.append(int(m_close.group(1)))
                return _FakeResp({"state": "closed"})
            m_del = re.search(r"/git/refs/heads/(.+)$", url)
            if method == "DELETE" and m_del:
                branch = urllib.parse.unquote(m_del.group(1))
                deleted_refs.append(branch)
                return _FakeResp(None)
            raise AssertionError(f"Unexpected request: {method} {url}")

        # Pass 1: warns 3 PRs (cap=3 for warnings on pass 1), closes 0.
        with mock.patch("urllib.request.urlopen", side_effect=fake_urlopen), contextlib.redirect_stdout(io.StringIO()):
            rc1 = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                max_closures=3,
                archive_ref_prefix="archive/post-merge/",
                token="gh-tok",
                dry_run=False,
                now=now_pass1,
                cwd=work,
            )
        self.assertEqual(rc1, 0)
        self.assertEqual(closed_prs, [])
        self.assertEqual(deleted_refs, [])
        self.assertEqual(len(comments_by_pr[6001]), 1)
        self.assertEqual(len(comments_by_pr[6002]), 1)
        self.assertEqual(len(comments_by_pr[6003]), 1)
        self.assertIn(f"<!-- automated-pr-expiry-warning:dot/stale-1:{sha_dot} -->", comments_by_pr[6001][0]["body"])

        # Pass 2 (24h later, within 48h grace): idempotent — no duplicate warnings, 0 closures.
        with mock.patch("urllib.request.urlopen", side_effect=fake_urlopen), contextlib.redirect_stdout(io.StringIO()):
            rc2 = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                max_closures=2,
                archive_ref_prefix="archive/post-merge/",
                token="gh-tok",
                dry_run=False,
                now=now_pass2_within_grace,
                cwd=work,
            )
        self.assertEqual(rc2, 0)
        self.assertEqual(closed_prs, [])
        self.assertEqual(deleted_refs, [])
        self.assertEqual(len(comments_by_pr[6001]), 1)

        # Pass 3 (60h later, past 48h grace, max_closures=2): archives, comments with 40-char SHA, closes 2, deletes 2.
        live_report_path = work / "auto-pr-live.json"
        with (
            mock.patch("urllib.request.urlopen", side_effect=fake_urlopen),
            contextlib.redirect_stdout(io.StringIO()) as live_out,
        ):
            rc3 = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                max_closures=2,
                archive_ref_prefix="archive/post-merge/",
                report_json=live_report_path,
                token="gh-tok",
                dry_run=False,
                now=now_pass3_after_grace,
                cwd=work,
            )
        self.assertEqual(rc3, 0)
        self.assertEqual(closed_prs, [6001, 6002])
        self.assertEqual(deleted_refs, ["dot/stale-1", "codex/stale-2"])
        live_report = json.loads(live_report_path.read_text(encoding="utf-8"))
        self.assertEqual(live_report["closed"], 2)
        self.assertEqual(live_report["deleted_branches"], 2)
        self.assertEqual(live_report["deferred_closures"], 1)
        # Verify archive refs were pushed to remote.
        remote_refs = self._git(work, "ls-remote", "origin")
        self.assertIn(f"{sha_dot}\trefs/tags/archive/post-merge/dot/stale-1", remote_refs)
        self.assertIn(f"{sha_codex}\trefs/tags/archive/post-merge/codex/stale-2", remote_refs)
        self.assertNotIn("archive/post-merge/stitch/stale-3", remote_refs)
        # Verify 40-char SHA recovery comments and stdout recovery commands.
        self.assertIn(f"git push origin {sha_dot}:refs/heads/dot/stale-1", comments_by_pr[6001][-1]["body"])
        self.assertIn(f"git push origin {sha_codex}:refs/heads/codex/stale-2", comments_by_pr[6002][-1]["body"])
        self.assertIn(f"recover with: git push origin {sha_dot}:refs/heads/dot/stale-1", live_out.getvalue())

    def test_automated_pr_expiry_fails_closed_on_merge_tree_api_error_and_sha_mismatch(self) -> None:
        _, work = self._setup_repo_with_remote()
        old_commit_env = {
            **os.environ,
            "GIT_AUTHOR_DATE": "2026-12-01T00:00:00Z",
            "GIT_COMMITTER_DATE": "2026-12-01T00:00:00Z",
        }
        now_ts = prune_merged_branches._parse_iso8601_timestamp("2026-12-25T00:00:00Z")
        assert now_ts is not None

        self._git(work, "checkout", "-b", "codex/err-branch")
        (work / "a.txt").write_text("a\n", encoding="utf-8")
        self._git(work, "add", "a.txt")
        subprocess.run(
            ["git", "commit", "-m", "commit a"],
            cwd=work,
            env=old_commit_env,
            capture_output=True,
            text=True,
            check=True,
        )
        self._git(work, "push", "origin", "codex/err-branch")
        sha = self._git(work, "rev-parse", "codex/err-branch")
        self._git(work, "checkout", "main")
        self._git(work, "fetch", "--prune", "origin")

        # 1. API HTTP 500 fails closed.
        def http_500(req: urllib.request.Request, timeout: int = 30) -> object:
            raise urllib.error.HTTPError(req.full_url, 500, "Server Error", hdrs=None, fp=io.BytesIO(b"boom"))  # type: ignore[arg-type]

        with mock.patch("urllib.request.urlopen", side_effect=http_500):
            with self.assertRaises(prune_merged_branches.PruneError):
                prune_merged_branches.run_automated_pr_expiry(
                    repo="Kaleaon/Linkpoint-Android",
                    remote="origin",
                    base_branch="main",
                    token="gh-tok",
                    dry_run=False,
                    now=now_ts,
                    cwd=work,
                )

        # 2. git merge-tree error fails closed for the entire run.
        pr = prune_merged_branches.PullRequestInfo(
            number=6100,
            state="open",
            head_ref="codex/err-branch",
            head_sha=sha,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            is_draft=False,
            base_ref="main",
        )
        with mock.patch.object(
            prune_merged_branches,
            "evaluate_tree_equivalence",
            return_value=prune_merged_branches.TreeMergeEvaluation(status="error", detail="corrupt tree"),
        ):
            with self.assertRaises(prune_merged_branches.PruneError) as mt_ctx:
                prune_merged_branches.collect_automated_pr_expiry_decisions(
                    open_prs=[pr],
                    repo="Kaleaon/Linkpoint-Android",
                    remote="origin",
                    base_branch="main",
                    now=now_ts,
                    cwd=work,
                )
        self.assertIn("git merge-tree failed", str(mt_ctx.exception))

        # 3. Live SHA mismatch before close skips closure and deletion.
        pr_payload = [
            {
                "number": 6100,
                "state": "open",
                "draft": False,
                "labels": [],
                "head": {"ref": "codex/err-branch", "sha": sha, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            }
        ]
        mutated: list[tuple[str, str]] = []

        class _FakeResp:
            def __init__(self, payload: object) -> None:
                self._body = json.dumps(payload).encode("utf-8")
                self.headers: dict[str, str] = {}
                self.status = 200

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> "_FakeResp":
                return self

            def __exit__(self, *args: object) -> None:
                return None

        def fake_sha_drift(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            method = req.get_method()
            url = req.full_url
            if method == "GET" and "/pulls?state=open" in url:
                return _FakeResp(pr_payload)
            if method == "GET" and "/comments" in url:
                return _FakeResp(
                    [
                        {
                            "body": f"<!-- automated-pr-expiry-warning:codex/err-branch:{sha} -->",
                            "created_at": "2026-12-20T00:00:00Z",
                        }
                    ]
                )
            if method == "GET" and "/git/ref/heads/" in url:
                return _FakeResp({"object": {"sha": "f" * 40}})
            mutated.append((method, url))
            return _FakeResp({})

        with (
            mock.patch.object(
                prune_merged_branches,
                "evaluate_tree_equivalence",
                return_value=prune_merged_branches.TreeMergeEvaluation(status="conflict", detail="CONFLICT"),
            ),
            mock.patch("urllib.request.urlopen", side_effect=fake_sha_drift),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                token="gh-tok",
                dry_run=False,
                now=now_ts,
                cwd=work,
            )
        self.assertEqual(rc, 0)
        self.assertEqual(mutated, [])

    def test_classify_automated_pr_expiry_severe_drift_fast_track(self) -> None:
        sha = "a" * 40
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict", detail="CONFLICT")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="b" * 40)
        base_kwargs: dict[str, object] = {
            "current_sha": sha,
            "automated_prefixes": prune_merged_branches.DEFAULT_AUTOMATED_PR_EXPIRY_PREFIXES,
            "base_branch": "main",
            "tree_eval": conflict_eval,
            "min_commits_behind": 250,
            "ttl_days": 7,
            "grace_hours": 48.0,
            "severe_drift_commits": 1000,
            "severe_drift_ttl_days": 1.0,
            "severe_drift_grace_hours": 12.0,
        }

        def make_pr(**overrides: object) -> prune_merged_branches.PullRequestInfo:
            defaults: dict[str, object] = {
                "number": 6200,
                "state": "open",
                "head_ref": "dot/severe-drift-pr",
                "head_sha": sha,
                "head_repo_full_name": "Kaleaon/Linkpoint-Android",
                "base_repo_full_name": "Kaleaon/Linkpoint-Android",
                "is_draft": False,
                "labels": (),
                "base_ref": "main",
                "in_merge_queue": False,
            }
            defaults.update(overrides)
            return prune_merged_branches.PullRequestInfo(**defaults)  # type: ignore[arg-type]

        self.assertEqual(prune_merged_branches.DEFAULT_AUTOMATED_PR_EXPIRY_MAX_CLOSURES, 50)
        self.assertEqual(prune_merged_branches.DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS, 1000)
        self.assertEqual(prune_merged_branches.DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS, 1.0)
        self.assertEqual(prune_merged_branches.DEFAULT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS, 12.0)

        # Non-draft dot/ and codex/ PRs >= 1000 commits behind and >= 1.0d old transition warn -> wait_grace -> close on 12h grace.
        for branch_name, eval_result in (
            ("dot/severe-conflict", conflict_eval),
            ("codex/severe-clean", clean_eval),
        ):
            warn_dec = prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref=branch_name),
                commits_behind=1000,
                commit_age_days=1.0,
                **{**base_kwargs, "tree_eval": eval_result},  # type: ignore[arg-type]
            )
            self.assertEqual(warn_dec.action, "warn")
            self.assertEqual(warn_dec.expiry_path, "severe_drift")
            self.assertEqual(warn_dec.effective_grace_hours, 12.0)

            wait_dec = prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref=branch_name),
                commits_behind=1500,
                commit_age_days=2.5,
                warning_comment=prune_merged_branches.AutomatedPrExpiryWarningInfo(exists=True, age_hours=11.9),
                **{**base_kwargs, "tree_eval": eval_result},  # type: ignore[arg-type]
            )
            self.assertEqual(wait_dec.action, "wait_grace")
            self.assertEqual(wait_dec.expiry_path, "severe_drift")
            self.assertEqual(wait_dec.effective_grace_hours, 12.0)

            close_dec = prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref=branch_name),
                commits_behind=1500,
                commit_age_days=2.5,
                warning_comment=prune_merged_branches.AutomatedPrExpiryWarningInfo(exists=True, age_hours=12.0),
                **{**base_kwargs, "tree_eval": eval_result},  # type: ignore[arg-type]
            )
            self.assertEqual(close_dec.action, "close")
            self.assertEqual(close_dec.expiry_path, "severe_drift")
            self.assertEqual(close_dec.effective_grace_hours, 12.0)

        # Boundary checks: < 1000 commits behind or < 1.0d old stay on 7-day TTL and 48-hour grace path.
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref="dot/moderate-drift"),
                commits_behind=999,
                commit_age_days=2.0,
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_within_ttl",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref="codex/too-young"),
                commits_behind=2000,
                commit_age_days=0.99,
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_within_ttl",
        )
        # Simulated active stitch/ PR (371 commits behind, 0.72 days old) stays untouched.
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref="stitch/active-pr"),
                commits_behind=371,
                commit_age_days=0.72,
                **base_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_within_ttl",
        )
        # Standard-path PR (>= 7d old, < 1000 commits behind) uses 48h grace window.
        std_wait = prune_merged_branches.classify_automated_pr_expiry(
            pr=make_pr(head_ref="stitch/moderate-old"),
            commits_behind=500,
            commit_age_days=7.5,
            warning_comment=prune_merged_branches.AutomatedPrExpiryWarningInfo(exists=True, age_hours=24.0),
            **base_kwargs,  # type: ignore[arg-type]
        )
        self.assertEqual(std_wait.action, "wait_grace")
        self.assertEqual(std_wait.expiry_path, "standard")
        self.assertEqual(std_wait.effective_grace_hours, 48.0)

        # Existing opt-out and safety checks still block severe-drift fast-track.
        severe_kwargs = {**base_kwargs, "commits_behind": 2500, "commit_age_days": 3.0}
        for label in ("keep-open", "Keep-Open", "keep-draft", "KEEP-DRAFT"):
            self.assertEqual(
                prune_merged_branches.classify_automated_pr_expiry(
                    pr=make_pr(labels=(label,)),
                    **severe_kwargs,  # type: ignore[arg-type]
                ).action,
                "skip_keep_label",
            )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(is_draft=True),
                **severe_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_draft",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(in_merge_queue=True),
                **severe_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_in_merge_queue",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_repo_full_name="forker/Linkpoint-Android"),
                **severe_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_fork",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(head_ref="stitch/pr-assets"),
                **severe_kwargs,  # type: ignore[arg-type]
            ).action,
            "skip_protected",
        )
        self.assertEqual(
            prune_merged_branches.classify_automated_pr_expiry(
                pr=make_pr(),
                **{**severe_kwargs, "current_sha": "f" * 40},  # type: ignore[arg-type]
            ).action,
            "skip_sha_mismatch",
        )

        # Warning comments reflect per-decision grace hours and expiry path.
        fast_body = prune_merged_branches.build_automated_pr_expiry_warning_comment(
            pr_number=6200,
            branch="dot/severe-drift-pr",
            sha=sha,
            commits_behind=1500,
            commit_age_days=2.0,
            tree_eval=conflict_eval,
            grace_hours=12.0,
            expiry_path="severe_drift",
        )
        self.assertIn("scheduled for expiry in 12 hours", fast_body)
        self.assertIn("`12` hours", fast_body)
        self.assertIn("`severe_drift`", fast_body)
        std_body = prune_merged_branches.build_automated_pr_expiry_warning_comment(
            pr_number=6201,
            branch="stitch/moderate-old",
            sha=sha,
            commits_behind=500,
            commit_age_days=8.0,
            tree_eval=conflict_eval,
            grace_hours=48.0,
            expiry_path="standard",
        )
        self.assertIn("scheduled for expiry in 48 hours", std_body)
        self.assertIn("`48` hours", std_body)
        self.assertIn("`standard`", std_body)

    def test_run_automated_pr_expiry_severe_drift_fast_track_lifecycle_and_validation(self) -> None:
        _, work = self._setup_repo_with_remote()
        now_pass1 = prune_merged_branches._parse_iso8601_timestamp("2026-12-27T12:00:00Z")
        now_pass2_6h = prune_merged_branches._parse_iso8601_timestamp("2026-12-27T18:00:00Z")
        now_pass3_12h = prune_merged_branches._parse_iso8601_timestamp("2026-12-28T00:00:00Z")
        assert now_pass1 is not None and now_pass2_6h is not None and now_pass3_12h is not None

        self._git(work, "checkout", "main")
        (work / "shared.txt").write_text("base\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        self._git(work, "commit", "-m", "add shared.txt")
        self._git(work, "push", "origin", "main")
        base_sha = self._git(work, "rev-parse", "origin/main")

        def make_branch(name: str, content: str, commit_iso: str) -> str:
            self._git(work, "checkout", "-b", name, base_sha)
            (work / "shared.txt").write_text(content, encoding="utf-8")
            self._git(work, "add", "shared.txt")
            subprocess.run(
                ["git", "commit", "-m", f"commit on {name}"],
                cwd=work,
                env={
                    **os.environ,
                    "GIT_AUTHOR_DATE": commit_iso,
                    "GIT_COMMITTER_DATE": commit_iso,
                },
                capture_output=True,
                text=True,
                check=True,
            )
            self._git(work, "push", "origin", name)
            sha = self._git(work, "rev-parse", name)
            self._git(work, "checkout", "main")
            return sha

        # 2.0 days old at pass1
        sha_dot_severe = make_branch("dot/severe-1", "dot-severe\n", "2026-12-25T12:00:00Z")
        # 1.0 day old at pass1
        sha_codex_severe = make_branch("codex/severe-2", "codex-severe\n", "2026-12-26T12:00:00Z")
        # 0.72 days old at pass1 (~17.28h ago)
        sha_stitch_active = make_branch("stitch/active-1", "stitch-active\n", "2026-12-26T18:45:00Z")
        # 8.0 days old at pass1 (standard path)
        sha_dot_standard = make_branch("dot/standard-old", "dot-standard\n", "2026-12-19T12:00:00Z")
        # 3.0 days old with keep-open
        sha_dot_keep = make_branch("dot/severe-keep", "dot-keep\n", "2026-12-24T12:00:00Z")

        (work / "shared.txt").write_text("main-updated\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        self._git(work, "commit", "-m", "advance main")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        behind_by_ref = {
            "origin/dot/severe-1": 1500,
            "origin/codex/severe-2": 1000,
            "origin/stitch/active-1": 371,
            "origin/dot/standard-old": 400,
            "origin/dot/severe-keep": 2000,
        }

        open_prs_payload = [
            {
                "number": 7001,
                "state": "open",
                "draft": False,
                "labels": [],
                "head": {"ref": "dot/severe-1", "sha": sha_dot_severe, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 7002,
                "state": "open",
                "draft": False,
                "labels": [],
                "head": {"ref": "codex/severe-2", "sha": sha_codex_severe, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 7003,
                "state": "open",
                "draft": False,
                "labels": [],
                "head": {"ref": "stitch/active-1", "sha": sha_stitch_active, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 7004,
                "state": "open",
                "draft": False,
                "labels": [],
                "head": {"ref": "dot/standard-old", "sha": sha_dot_standard, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
            {
                "number": 7005,
                "state": "open",
                "draft": False,
                "labels": [{"name": "keep-open"}],
                "head": {"ref": "dot/severe-keep", "sha": sha_dot_keep, "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
                "base": {"ref": "main", "repo": {"full_name": "Kaleaon/Linkpoint-Android"}},
            },
        ]

        comments_by_pr: dict[int, list[dict[str, str]]] = {}
        closed_prs: list[int] = []
        deleted_refs: list[str] = []
        live_shas = {
            "dot/severe-1": sha_dot_severe,
            "codex/severe-2": sha_codex_severe,
            "stitch/active-1": sha_stitch_active,
            "dot/standard-old": sha_dot_standard,
        }
        current_iso_clock = ["2026-12-27T12:00:00Z"]

        class _FakeResp:
            def __init__(self, payload: object) -> None:
                self._body = json.dumps(payload).encode("utf-8") if payload is not None else b""
                self.headers: dict[str, str] = {}
                self.status = 200

            def read(self) -> bytes:
                return self._body

            def __enter__(self) -> "_FakeResp":
                return self

            def __exit__(self, *args: object) -> None:
                return None

        def fake_urlopen(req: urllib.request.Request, timeout: int = 30) -> _FakeResp:
            url = req.full_url
            method = req.get_method()
            if method == "GET" and "/pulls?state=open" in url:
                return _FakeResp(open_prs_payload)
            m_comments = re.search(r"/issues/(\d+)/comments", url)
            if m_comments:
                pr_num = int(m_comments.group(1))
                if method == "GET":
                    return _FakeResp(comments_by_pr.get(pr_num, []))
                if method == "POST":
                    body = json.loads(req.data.decode("utf-8"))["body"]  # type: ignore[union-attr]
                    comments_by_pr.setdefault(pr_num, []).append(
                        {"body": body, "created_at": current_iso_clock[0]}
                    )
                    return _FakeResp({"id": len(comments_by_pr[pr_num])})
            m_ref = re.search(r"/git/ref/heads/(.+)$", url)
            if method == "GET" and m_ref:
                branch = urllib.parse.unquote(m_ref.group(1))
                return _FakeResp({"object": {"sha": live_shas[branch]}})
            m_close = re.search(r"/pulls/(\d+)$", url)
            if method == "PATCH" and m_close:
                closed_prs.append(int(m_close.group(1)))
                return _FakeResp({"state": "closed"})
            m_del = re.search(r"/git/refs/heads/(.+)$", url)
            if method == "DELETE" and m_del:
                deleted_refs.append(urllib.parse.unquote(m_del.group(1)))
                return _FakeResp(None)
            raise AssertionError(f"Unexpected request: {method} {url}")

        def fake_commits_behind(base_ref: str, branch_ref: str, *, cwd: Path | None = None) -> int:
            return behind_by_ref[branch_ref]

        # Pass 1: warns dot/severe-1 (12h), codex/severe-2 (12h), dot/standard-old (48h); stitch/active-1 untouched.
        pass1_report = work / "fast-pass1.json"
        with (
            mock.patch.object(prune_merged_branches, "count_commits_behind", side_effect=fake_commits_behind),
            mock.patch("urllib.request.urlopen", side_effect=fake_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc1 = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                archive_ref_prefix="archive/post-merge/",
                report_json=pass1_report,
                token="gh-tok",
                dry_run=False,
                now=now_pass1,
                cwd=work,
            )
        self.assertEqual(rc1, 0)
        self.assertEqual(closed_prs, [])
        self.assertNotIn(7003, comments_by_pr)
        self.assertNotIn(7005, comments_by_pr)
        self.assertIn("scheduled for expiry in 12 hours", comments_by_pr[7001][0]["body"])
        self.assertIn("`severe_drift`", comments_by_pr[7001][0]["body"])
        self.assertIn("scheduled for expiry in 12 hours", comments_by_pr[7002][0]["body"])
        self.assertIn("scheduled for expiry in 48 hours", comments_by_pr[7004][0]["body"])
        self.assertIn("`standard`", comments_by_pr[7004][0]["body"])
        r1 = json.loads(pass1_report.read_text(encoding="utf-8"))
        self.assertEqual(r1["severe_drift_commits"], 1000)
        self.assertEqual(r1["severe_drift_ttl_days"], 1.0)
        self.assertEqual(r1["severe_drift_grace_hours"], 12.0)
        self.assertEqual(r1["max_closures"], 50)
        self.assertEqual(r1["skipped_counts"]["skip_within_ttl"], 1)
        self.assertEqual(r1["skipped_counts"]["skip_keep_label"], 1)
        warn_by_pr = {entry["pr_number"]: entry for entry in r1["warn_candidates"]}
        self.assertEqual(warn_by_pr[7001]["expiry_path"], "severe_drift")
        self.assertEqual(warn_by_pr[7001]["effective_grace_hours"], 12.0)
        self.assertEqual(warn_by_pr[7004]["expiry_path"], "standard")
        self.assertEqual(warn_by_pr[7004]["effective_grace_hours"], 48.0)

        # Pass 2 (6h later): all 3 warned PRs still waiting grace (6h < 12h and 6h < 48h).
        with (
            mock.patch.object(prune_merged_branches, "count_commits_behind", side_effect=fake_commits_behind),
            mock.patch("urllib.request.urlopen", side_effect=fake_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc2 = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                archive_ref_prefix="archive/post-merge/",
                token="gh-tok",
                dry_run=False,
                now=now_pass2_6h,
                cwd=work,
            )
        self.assertEqual(rc2, 0)
        self.assertEqual(closed_prs, [])
        self.assertEqual(len(comments_by_pr[7001]), 1)

        # Pass 3 (12h later): dot/severe-1 closes; codex/severe-2 has live SHA mismatch and is skipped; dot/standard-old still waits (12h < 48h).
        live_shas["codex/severe-2"] = "9" * 40
        pass3_report = work / "fast-pass3.json"
        with (
            mock.patch.object(prune_merged_branches, "count_commits_behind", side_effect=fake_commits_behind),
            mock.patch("urllib.request.urlopen", side_effect=fake_urlopen),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc3 = prune_merged_branches.run_automated_pr_expiry(
                repo="Kaleaon/Linkpoint-Android",
                remote="origin",
                base_branch="main",
                archive_ref_prefix="archive/post-merge/",
                report_json=pass3_report,
                token="gh-tok",
                dry_run=False,
                now=now_pass3_12h,
                cwd=work,
            )
        self.assertEqual(rc3, 0)
        self.assertEqual(closed_prs, [7001])
        self.assertEqual(deleted_refs, ["dot/severe-1"])
        r3 = json.loads(pass3_report.read_text(encoding="utf-8"))
        self.assertEqual(r3["closed"], 1)
        self.assertEqual(r3["wait_grace_count"], 1)
        self.assertEqual(r3["sha_mismatch_skipped_live"], 1)
        self.assertEqual(r3["closed_prs"][0]["expiry_path"], "severe_drift")
        self.assertEqual(r3["closed_prs"][0]["effective_grace_hours"], 12.0)

        # Validation: negative or non-finite severe-drift inputs fail closed in both run_automated_pr_expiry and CLI.
        for bad_kwargs in (
            {"severe_drift_commits": -1},
            {"severe_drift_ttl_days": -0.5},
            {"severe_drift_ttl_days": float("nan")},
            {"severe_drift_ttl_days": float("inf")},
            {"severe_drift_grace_hours": -1.0},
            {"severe_drift_grace_hours": float("nan")},
            {"severe_drift_grace_hours": float("inf")},
        ):
            with self.assertRaises(prune_merged_branches.PruneError):
                prune_merged_branches.run_automated_pr_expiry(
                    repo="Kaleaon/Linkpoint-Android",
                    dry_run=True,
                    cwd=work,
                    **bad_kwargs,  # type: ignore[arg-type]
                )

        for bad_cli_args in (
            ["--automated-pr-severe-drift-commits", "-1"],
            ["--automated-pr-severe-drift-ttl-days", "-1"],
            ["--automated-pr-severe-drift-ttl-days", "nan"],
            ["--automated-pr-severe-drift-grace-hours", "inf"],
            ["--automated-pr-severe-drift-grace-hours", "-0.1"],
        ):
            cli = subprocess.run(
                [
                    sys.executable,
                    str(REPO_ROOT / "tools/ci/prune_merged_branches.py"),
                    "--expire-stale-automated-prs",
                    "--dry-run",
                    *bad_cli_args,
                ],
                cwd=work,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(cli.returncode, 2, f"Expected exit 2 for {bad_cli_args}, got {cli.returncode}: {cli.stderr}")

    def test_branch_hygiene_workflow_wires_automated_pr_expiry_safely(self) -> None:
        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertNotIn("pull_request_target", hygiene_wf)
        self.assertIn("--expire-stale-automated-prs", hygiene_wf)
        self.assertIn("--automated-pr-prefix dot/", hygiene_wf)
        self.assertIn("--automated-pr-prefix codex/", hygiene_wf)
        self.assertIn("--automated-pr-prefix stitch/", hygiene_wf)
        self.assertIn("expire_stale_automated_prs:", hygiene_wf)
        self.assertIn("automated_pr_ttl_days:", hygiene_wf)
        self.assertIn("automated_pr_grace_hours:", hygiene_wf)
        self.assertIn("automated_pr_max_closures:", hygiene_wf)
        self.assertIn("automated_pr_severe_drift_commits:", hygiene_wf)
        self.assertIn("automated_pr_severe_drift_ttl_days:", hygiene_wf)
        self.assertIn("automated_pr_severe_drift_grace_hours:", hygiene_wf)
        self.assertIn('AUTOMATED_PR_MAX_CLOSURES="${INPUT_AUTOMATED_PR_MAX_CLOSURES:-50}"', hygiene_wf)
        self.assertIn('AUTOMATED_PR_SEVERE_DRIFT_COMMITS="${INPUT_AUTOMATED_PR_SEVERE_DRIFT_COMMITS:-1000}"', hygiene_wf)
        self.assertIn('AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS="${INPUT_AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS:-1}"', hygiene_wf)
        self.assertIn('AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS="${INPUT_AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS:-12}"', hygiene_wf)
        self.assertIn('--automated-pr-ttl-days "${AUTOMATED_PR_TTL_DAYS}"', hygiene_wf)
        self.assertIn('--automated-pr-grace-hours "${AUTOMATED_PR_GRACE_HOURS}"', hygiene_wf)
        self.assertIn('--automated-pr-max-closures "${AUTOMATED_PR_MAX_CLOSURES}"', hygiene_wf)
        self.assertIn('--automated-pr-severe-drift-commits "${AUTOMATED_PR_SEVERE_DRIFT_COMMITS}"', hygiene_wf)
        self.assertIn('--automated-pr-severe-drift-ttl-days "${AUTOMATED_PR_SEVERE_DRIFT_TTL_DAYS}"', hygiene_wf)
        self.assertIn('--automated-pr-severe-drift-grace-hours "${AUTOMATED_PR_SEVERE_DRIFT_GRACE_HOURS}"', hygiene_wf)
        self.assertIn("severe_drift_commits={automated_pr_severe_drift_commits}", hygiene_wf)
        self.assertIn("severe_drift_ttl_days={automated_pr_severe_drift_ttl_days}", hygiene_wf)
        self.assertIn("severe_drift_grace_hours={automated_pr_severe_drift_grace_hours}", hygiene_wf)
        self.assertIn("extract_recovery_commands(automated_pr_text)", hygiene_wf)

    def test_archive_before_delete_ordering_and_fail_closed_verification_across_categories(self) -> None:
        # Verify archive prefix resolution maps default empty prefix to refs/archives/<category>/<branch>,
        # supports refs/archives and refs/archives/post-merge/, and preserves legacy archive/post-merge/.
        self.assertEqual(
            prune_merged_branches.normalize_archive_ref(
                "stitch/pm-1",
                prune_merged_branches.resolve_archive_prefix_for_reason("delete_post_merge_clean_expired", ""),
            ),
            "refs/archives/post-merge/stitch/pm-1",
        )
        self.assertEqual(
            prune_merged_branches.normalize_archive_ref(
                "stitch/closed-1",
                prune_merged_branches.resolve_archive_prefix_for_reason(
                    "delete_closed_unmerged_expired", "refs/archives/post-merge/"
                ),
            ),
            "refs/archives/closed-unmerged/stitch/closed-1",
        )
        self.assertEqual(
            prune_merged_branches.normalize_archive_ref(
                "stitch/orphan-1",
                prune_merged_branches.resolve_archive_prefix_for_reason("delete_stale_prless", "refs/archives"),
            ),
            "refs/archives/orphan-prless/stitch/orphan-1",
        )
        self.assertEqual(
            prune_merged_branches.normalize_archive_ref(
                "stitch/closed-1",
                prune_merged_branches.resolve_archive_prefix_for_reason("delete_closed_unmerged_expired", "archive/post-merge/"),
            ),
            "refs/tags/archive/closed-unmerged/stitch/closed-1",
        )
        self.assertEqual(
            prune_merged_branches.normalize_archive_ref(
                "stitch/orphan-1",
                prune_merged_branches.resolve_archive_prefix_for_reason("delete_stale_prless", "archive/post-merge/"),
            ),
            "refs/tags/archive/orphan-prless/stitch/orphan-1",
        )

        # End-to-end repo with aged closed-unmerged branch and aged PR-less orphan branch.
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        aged_env = dict(os.environ)
        aged_env["GIT_AUTHOR_DATE"] = "1700000000 +0000"
        aged_env["GIT_COMMITTER_DATE"] = "1700000000 +0000"

        # 1. Aged closed-unmerged branch (>14d old)
        self._git(work, "checkout", "-b", "stitch/closed-aged", base_sha)
        (work / "closed_aged.txt").write_text("closed aged\n", encoding="utf-8")
        self._git(work, "add", "closed_aged.txt")
        subprocess.run(["git", "commit", "-m", "closed aged"], cwd=work, env=aged_env, check=True, capture_output=True)
        closed_aged_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/closed-aged")

        # 2. Aged PR-less orphan branch (>7d old and >= 2 commits behind)
        self._git(work, "checkout", "-b", "stitch/orphan-aged", base_sha)
        (work / "orphan_aged.txt").write_text("orphan aged\n", encoding="utf-8")
        self._git(work, "add", "orphan_aged.txt")
        subprocess.run(["git", "commit", "-m", "orphan aged"], cwd=work, env=aged_env, check=True, capture_output=True)
        orphan_aged_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/orphan-aged")

        # Advance main by 2 commits
        self._git(work, "checkout", "main")
        self._commit_file(work, "adv_a.txt", "a\n", "advance a")
        self._commit_file(work, "adv_b.txt", "b\n", "advance b")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 8801,
                        "state": "closed",
                        "merged_at": None,
                        "closed_at": "2023-11-15T00:00:00Z",
                        "head": {"ref": "stitch/closed-aged", "sha": closed_aged_sha},
                    }
                ]
            ),
            encoding="utf-8",
        )

        orig_cwd = os.getcwd()
        try:
            os.chdir(work)

            # Fail closed if verify_archive_ref returns False: remote branch stays intact, exit code 1.
            with (
                mock.patch.object(prune_merged_branches, "verify_archive_ref", return_value=False),
                contextlib.redirect_stdout(io.StringIO()),
                contextlib.redirect_stderr(io.StringIO()) as err_verify,
            ):
                rc_verify_fail = prune_merged_branches.main(
                    [
                        "--prefix", "",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                        "--closed-sha-mismatch-max-age-days", "14",
                        "--archive-ref-prefix", "archive/post-merge/",
                    ]
                )
            self.assertEqual(rc_verify_fail, 1)
            self.assertIn("verification failed", err_verify.getvalue())
            self.assertEqual(
                self._git(work, "ls-remote", "origin", "refs/heads/stitch/closed-aged").split()[0],
                closed_aged_sha,
            )

            # Live run with ordering trace: create_archive_ref -> verify_archive_ref -> git push --force-with-lease.
            call_order: list[str] = []
            real_create = prune_merged_branches.create_archive_ref
            real_verify = prune_merged_branches.verify_archive_ref
            real_run_git = prune_merged_branches.run_git

            def _traced_create(*args: object, **kwargs: object) -> str:
                call_order.append("create_archive_ref")
                return real_create(*args, **kwargs)  # type: ignore[arg-type]

            def _traced_verify(*args: object, **kwargs: object) -> bool:
                call_order.append("verify_archive_ref")
                return real_verify(*args, **kwargs)  # type: ignore[arg-type]

            def _traced_run_git(cmd: list[str], *args: object, **kwargs: object) -> subprocess.CompletedProcess[str]:
                if cmd and cmd[0] == "push" and any(arg.startswith("--force-with-lease=") for arg in cmd):
                    call_order.append("force_with_lease_delete")
                return real_run_git(cmd, *args, **kwargs)  # type: ignore[arg-type]

            with (
                mock.patch.object(prune_merged_branches, "create_archive_ref", side_effect=_traced_create),
                mock.patch.object(prune_merged_branches, "verify_archive_ref", side_effect=_traced_verify),
                mock.patch.object(prune_merged_branches, "run_git", side_effect=_traced_run_git),
                contextlib.redirect_stdout(io.StringIO()) as out_closed,
            ):
                rc_closed = prune_merged_branches.main(
                    [
                        "--prefix", "",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                        "--closed-sha-mismatch-max-age-days", "14",
                        "--archive-ref-prefix", "archive/post-merge/",
                    ]
                )
            self.assertEqual(rc_closed, 0)
            self.assertEqual(call_order, ["create_archive_ref", "verify_archive_ref", "force_with_lease_delete"])
            self.assertIn("refs/tags/archive/closed-unmerged/stitch/closed-aged", out_closed.getvalue())
            self.assertEqual(self._git(work, "ls-remote", "origin", "refs/heads/stitch/closed-aged"), "")
            self.assertEqual(
                self._git(work, "ls-remote", "origin", "refs/tags/archive/closed-unmerged/stitch/closed-aged").split()[0],
                closed_aged_sha,
            )

            # Stale PR-less mode: if remote head SHA changes before --force-with-lease, fail closed and preserve new head.
            def _race_after_archive(remote: str, archive_ref: str, expected_sha: str, **kwargs: object) -> bool:
                ok = real_verify(remote, archive_ref, expected_sha, **kwargs)  # type: ignore[arg-type]
                # Simulate concurrent push to stitch/orphan-aged after archiving but before delete.
                self._git(work, "checkout", "stitch/orphan-aged")
                new_sha = self._commit_file(work, "raced_commit.txt", "new work\n", "concurrent push")
                self._git(work, "push", "origin", f"{new_sha}:refs/heads/stitch/orphan-aged")
                self._git(work, "checkout", "main")
                return ok

            with (
                mock.patch.object(prune_merged_branches, "verify_archive_ref", side_effect=_race_after_archive),
                contextlib.redirect_stdout(io.StringIO()),
                contextlib.redirect_stderr(io.StringIO()) as err_race,
            ):
                rc_race = prune_merged_branches.main(
                    [
                        "--prune-stale-without-pr",
                        "--prefix", "",
                        "--min-commits-behind", "2",
                        "--max-age-days", "7",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                        "--archive-ref-prefix", "archive/post-merge/",
                    ]
                )
            self.assertEqual(rc_race, 1)
            self.assertIn("failed to delete origin/stitch/orphan-aged", err_race.getvalue())
            raced_head = self._git(work, "ls-remote", "origin", "refs/heads/stitch/orphan-aged").split()[0]
            self.assertNotEqual(raced_head, orphan_aged_sha)
            self.assertEqual(
                self._git(work, "ls-remote", "origin", "refs/tags/archive/orphan-prless/stitch/orphan-aged").split()[0],
                orphan_aged_sha,
            )
        finally:
            os.chdir(orig_cwd)

    def test_drift_aware_orphan_expiry_boundaries_and_dry_run_reporting(self) -> None:
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="c" * 40)
        error_eval = prune_merged_branches.TreeMergeEvaluation(status="error", detail="merge-tree failed")

        # 1. PR-less orphan severe-drift fast-track (>= 1000 commits behind and >= 1d old)
        d_prless_severe = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-severe",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=1000,
            age_days=1.0,
        )
        self.assertEqual(d_prless_severe.action, "delete_stale_prless")
        self.assertIn("severely drifted", d_prless_severe.reason)
        self.assertIn(d_prless_severe.action, prune_merged_branches.ARCHIVE_BACKED_EXPIRY_REASONS)

        # PR-less orphan younger than 0.083d severe-drift safety floor stays preserved even at severe drift
        d_prless_young = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-fresh",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=2500,
            age_days=0.08,
        )
        self.assertEqual(d_prless_young.action, "skip_unmerged_no_pr")

        # PR-less orphan below severe-drift threshold (999 behind, 3d old) still waits for 7d gate
        d_prless_moderate = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-moderate",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=999,
            age_days=3.0,
        )
        self.assertEqual(d_prless_moderate.action, "skip_unmerged_no_pr")

        # PR-less follow-up/pr-* severe-drift fast-track (handled in default mode, deferred in stale_mode)
        d_followup_severe = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-4200",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=1200,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_followup_severe.action, "delete_orphan_follow_up_stale")
        self.assertIn(d_followup_severe.action, prune_merged_branches.ARCHIVE_BACKED_EXPIRY_REASONS)

        d_followup_severe_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-4200",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=1200,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_followup_severe_stale.action, "skip_handled_by_pr_reconciliation")

        d_followup_young = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-4201",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=1200,
            age_days=0.05,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_followup_young.action, "skip_unmerged_no_pr")

        # 2. Closed-unmerged & closed SHA-mismatch drift-aware expiry
        closed_sha = "1" * 40
        moved_sha = "2" * 40
        closed_pr = prune_merged_branches.PullRequestInfo(
            number=4300,
            state="closed",
            head_ref="stitch/closed-drift",
            head_sha=closed_sha,
            merged=False,
            closed_at="2026-12-20T00:00:00Z",
        )

        # Conflicting + >= 250 behind + >= 1d old -> delete_closed_unmerged_expired / delete_closed_sha_mismatch_expired
        d_closed_conflict_exact = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=250,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_closed_conflict_exact.action, "delete_closed_unmerged_expired")
        self.assertIn("conflicts with 'main'", d_closed_conflict_exact.reason)

        d_closed_conflict_mismatch = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=moved_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=250,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_closed_conflict_mismatch.action, "delete_closed_sha_mismatch_expired")

        # Conflicting + >= 250 behind + < 0.25d old -> preserved
        d_closed_conflict_young = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=300,
            age_days=0.2,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_closed_conflict_young.action, "skip_closed_unmerged")

        # Conflicting + < 250 behind + 3d old -> preserved (waits for 14d TTL)
        d_closed_conflict_low_drift = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=249,
            age_days=3.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_closed_conflict_low_drift.action, "skip_closed_unmerged")

        # Non-conflicting (clean) + >= 1000 behind + >= 1d old -> delete_closed_unmerged_expired
        d_closed_clean_severe = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=1000,
            age_days=1.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_closed_clean_severe.action, "delete_closed_unmerged_expired")
        self.assertIn("severely drifted", d_closed_clean_severe.reason)

        # Non-conflicting (clean) + 999 behind + 5d old -> preserved until 14d TTL
        d_closed_clean_low_drift = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=999,
            age_days=5.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_closed_clean_low_drift.action, "skip_closed_unmerged")

        # Fail closed on merge-tree evaluation error even at severe drift and high age
        d_closed_tree_err = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/closed-drift",
            current_sha=closed_sha,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            closed_prs=[closed_pr],
            commits_behind=2000,
            age_days=20.0,
            tree_eval=error_eval,
        )
        self.assertEqual(d_closed_tree_err.action, "skip_closed_unmerged")

        # 3. CLI validation rejects negative/non-finite orphan drift and min-age thresholds
        for bad_args, expected_err in (
            (["--orphan-severe-drift-commits", "-1"], "--orphan-severe-drift-commits must be a non-negative integer"),
            (["--orphan-min-age-days", "-0.5"], "--orphan-min-age-days must be finite and non-negative"),
            (["--orphan-min-age-days", "nan"], "--orphan-min-age-days must be finite and non-negative"),
            (["--orphan-min-age-days", "inf"], "--orphan-min-age-days must be finite and non-negative"),
        ):
            with self.subTest(bad_args=bad_args):
                res = subprocess.run(
                    [sys.executable, str(PRUNE_PY_SCRIPT), *bad_args],
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(res.returncode, 2)
                self.assertIn(expected_err, res.stderr)

        # 4. End-to-end dry-run reporting with custom --orphan-severe-drift-commits and --orphan-min-age-days
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        two_days_ago = int(time.time()) - 2 * 86400
        old_env = dict(os.environ)
        old_env["GIT_AUTHOR_DATE"] = f"{two_days_ago} +0000"
        old_env["GIT_COMMITTER_DATE"] = f"{two_days_ago} +0000"

        # PR-less severely drifted orphan (2d old, 3 commits behind -> below 7d gate, meets severe-drift=3 & min-age=1)
        self._git(work, "checkout", "-b", "stitch/prless-fasttrack", base_sha)
        (work / "prless_fast.txt").write_text("orphan\n", encoding="utf-8")
        self._git(work, "add", "prless_fast.txt")
        subprocess.run(["git", "commit", "-m", "prless fasttrack"], cwd=work, env=old_env, check=True, capture_output=True)
        self._git(work, "push", "-u", "origin", "stitch/prless-fasttrack")

        # Fresh PR-less branch (0d old, 3 commits behind -> preserved by min-age floor)
        self._git(work, "checkout", "-b", "stitch/prless-fresh", base_sha)
        self._commit_file(work, "prless_fresh.txt", "fresh\n", "prless fresh")
        self._git(work, "push", "-u", "origin", "stitch/prless-fresh")

        # Closed-unmerged conflicting branch (2d old, 3 commits behind -> expires on conflict+drift)
        self._git(work, "checkout", "-b", "stitch/closed-conflict", base_sha)
        (work / "shared.txt").write_text("branch side\n", encoding="utf-8")
        self._git(work, "add", "shared.txt")
        subprocess.run(["git", "commit", "-m", "closed conflict"], cwd=work, env=old_env, check=True, capture_output=True)
        closed_conflict_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/closed-conflict")

        # Advance main by 3 commits including conflicting shared.txt
        self._git(work, "checkout", "main")
        self._commit_file(work, "shared.txt", "main side\n", "main conflict")
        self._commit_file(work, "adv2.txt", "2\n", "advance 2")
        self._commit_file(work, "adv3.txt", "3\n", "advance 3")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 4301,
                        "state": "closed",
                        "merged_at": None,
                        "closed_at": "2026-12-27T00:00:00Z",
                        "head": {"ref": "stitch/closed-conflict", "sha": closed_conflict_sha},
                    }
                ]
            ),
            encoding="utf-8",
        )
        merged_report_path = work / "merged_report.json"
        stale_report_path = work / "stale_report.json"

        orig_cwd = Path.cwd()
        os.chdir(work)
        try:
            with contextlib.redirect_stdout(io.StringIO()) as out_merged:
                rc_merged = prune_merged_branches.main(
                    [
                        "--prefix", "",
                        "--min-commits-behind", "2",
                        "--orphan-severe-drift-commits", "3",
                        "--orphan-min-age-days", "1",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                        "--archive-ref-prefix", "archive/post-merge/",
                        "--report-json", str(merged_report_path),
                        "--dry-run",
                    ]
                )
            self.assertEqual(rc_merged, 0)
            merged_stdout = out_merged.getvalue()
            self.assertIn("origin/stitch/closed-conflict", merged_stdout)
            self.assertIn("archive_ref=refs/tags/archive/closed-unmerged/stitch/closed-conflict", merged_stdout)
            merged_payload = json.loads(merged_report_path.read_text(encoding="utf-8"))
            self.assertEqual(merged_payload["eligible_by_reason"].get("delete_closed_unmerged_expired"), 1)

            with contextlib.redirect_stdout(io.StringIO()) as out_stale:
                rc_stale = prune_merged_branches.main(
                    [
                        "--prune-stale-without-pr",
                        "--prefix", "",
                        "--min-commits-behind", "2",
                        "--max-age-days", "7",
                        "--orphan-severe-drift-commits", "3",
                        "--orphan-min-age-days", "1",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                        "--archive-ref-prefix", "archive/post-merge/",
                        "--report-json", str(stale_report_path),
                        "--dry-run",
                    ]
                )
            self.assertEqual(rc_stale, 0)
            stale_stdout = out_stale.getvalue()
            self.assertIn("orphan_severe_drift_commits=3", stale_stdout)
            self.assertIn("orphan_min_age_days=1", stale_stdout)
            self.assertIn("origin/stitch/prless-fasttrack", stale_stdout)
            self.assertIn("archive_ref=refs/tags/archive/orphan-prless/stitch/prless-fasttrack", stale_stdout)
            self.assertNotIn("archive_ref=refs/tags/archive/orphan-prless/stitch/prless-fresh", stale_stdout)
            stale_payload = json.loads(stale_report_path.read_text(encoding="utf-8"))
            self.assertEqual(stale_payload["eligible_by_reason"].get("delete_stale_prless"), 1)
            preserved_names = {item["branch"] for item in stale_payload["preserved_prless"]}
            self.assertIn("stitch/prless-fresh", preserved_names)
        finally:
            os.chdir(orig_cwd)

    def test_prless_conflict_drift_expiry_boundaries_and_non_automated_preservation(self) -> None:
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="c" * 40)
        error_eval = prune_merged_branches.TreeMergeEvaluation(status="error", detail="merge-tree failed")

        # 1. Conflicting automated PR-less branches at exact boundary (250 behind, 0.25d old) -> delete_stale_prless
        for branch_name in ("stitch/orphan-conflict", "dot/orphan-conflict", "codex/orphan-conflict"):
            with self.subTest(branch=branch_name):
                decision = prune_merged_branches.classify_reconciliation_branch(
                    branch=branch_name,
                    current_sha="a" * 40,
                    is_git_merged=False,
                    open_pr_branches=frozenset(),
                    stale_mode=True,
                    commits_behind=250,
                    age_days=0.25,
                    tree_eval=conflict_eval,
                )
                self.assertEqual(decision.action, "delete_stale_prless")
                self.assertIn("conflicts with 'main'", decision.reason)
                self.assertIn("250 commits behind (>= 250)", decision.reason)
                self.assertIn("0.25d old (>= 0.25d)", decision.reason)
                self.assertIn(decision.action, prune_merged_branches.ARCHIVE_BACKED_EXPIRY_REASONS)

        # 2. Conflicting follow-up/pr-* at exact boundary (250 behind, 1.0d old) -> delete_orphan_follow_up_stale
        d_followup_conflict = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-5100",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=250,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_followup_conflict.action, "delete_orphan_follow_up_stale")
        self.assertIn("conflicts with 'main'", d_followup_conflict.reason)
        self.assertIn(d_followup_conflict.action, prune_merged_branches.ARCHIVE_BACKED_EXPIRY_REASONS)

        # Deferred in stale_mode for follow-up/pr-*
        d_followup_conflict_stale = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-5100",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=250,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_followup_conflict_stale.action, "skip_handled_by_pr_reconciliation")

        # 3. Conflicting automated PR-less branch below 0.25d old -> preserved (skip_unmerged_no_pr)
        d_young = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-conflict-young",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=250,
            age_days=0.24,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_young.action, "skip_unmerged_no_pr")

        # 4. Conflicting automated PR-less branch below 250 behind -> skip_below_threshold
        d_low_drift = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-conflict-low-drift",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=249,
            age_days=3.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_low_drift.action, "skip_below_threshold")

        # 5. Merge-tree error fails closed -> skip_unmerged_no_pr
        d_tree_error = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-tree-err",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=500,
            age_days=3.0,
            tree_eval=error_eval,
        )
        self.assertEqual(d_tree_error.action, "skip_unmerged_no_pr")

        d_followup_error = prune_merged_branches.classify_reconciliation_branch(
            branch="follow-up/pr-5101",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=False,
            commits_behind=500,
            age_days=3.0,
            tree_eval=error_eval,
        )
        self.assertEqual(d_followup_error.action, "skip_unmerged_no_pr")

        # 6. Clean automated PR-less branch below 1000 behind and below 7d old -> preserved
        d_clean = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/orphan-clean",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=500,
            age_days=3.0,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_clean.action, "skip_unmerged_no_pr")

        # 7. Conflicting non-automated human branch (feature/wip) skips 1-day conflict-drift fast track
        d_human_conflict = prune_merged_branches.classify_reconciliation_branch(
            branch="feature/wip",
            current_sha="c" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=500,
            age_days=3.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_human_conflict.action, "skip_unmerged_no_pr")

        # Human branch still expires once it hits the 7-day standard gate or 1000-commit severe-drift gate
        d_human_aged = prune_merged_branches.classify_reconciliation_branch(
            branch="feature/wip",
            current_sha="c" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=500,
            age_days=7.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_human_aged.action, "delete_stale_prless")
        self.assertNotIn("conflicts with", d_human_aged.reason)

        d_human_severe = prune_merged_branches.classify_reconciliation_branch(
            branch="feature/wip",
            current_sha="c" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=1000,
            age_days=1.0,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_human_severe.action, "delete_stale_prless")
        self.assertIn("severely drifted", d_human_severe.reason)

        # 8. Workflow documentation parity checks
        pr_cleanup_wf = (REPO_ROOT / ".github/workflows/pr-branch-cleanup.yml").read_text(encoding="utf-8")
        self.assertIn("every 3 hours in `branch-hygiene.yml`", pr_cleanup_wf)
        self.assertNotIn("every 12 hours", pr_cleanup_wf)
        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertIn("conflict_drift={min_behind} behind + {orphan_min_age_days}d", hygiene_wf)

    def test_stale_mode_prless_conflict_drift_integration_archives_and_deletes(self) -> None:
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        two_days_ago = int(time.time()) - 2 * 86400
        old_env = dict(os.environ)
        old_env["GIT_AUTHOR_DATE"] = f"{two_days_ago} +0000"
        old_env["GIT_COMMITTER_DATE"] = f"{two_days_ago} +0000"

        # 1. Conflicting automated PR-less branch (2d old, 3 commits behind) -> eligible & archived
        self._git(work, "checkout", "-b", "stitch/prless-conflict", base_sha)
        (work / "conflict.txt").write_text("stitch side\n", encoding="utf-8")
        self._git(work, "add", "conflict.txt")
        subprocess.run(["git", "commit", "-m", "stitch conflict"], cwd=work, env=old_env, check=True, capture_output=True)
        stitch_conflict_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/prless-conflict")

        # 2. Clean automated PR-less branch (2d old, 3 commits behind) -> preserved (below 7d & 1000-commit severe drift)
        self._git(work, "checkout", "-b", "stitch/prless-clean", base_sha)
        (work / "clean_only.txt").write_text("clean side\n", encoding="utf-8")
        self._git(work, "add", "clean_only.txt")
        subprocess.run(["git", "commit", "-m", "stitch clean"], cwd=work, env=old_env, check=True, capture_output=True)
        self._git(work, "push", "-u", "origin", "stitch/prless-clean")

        # 3. Conflicting non-automated human branch (2d old, 3 commits behind) -> skipped merge-tree & preserved
        self._git(work, "checkout", "-b", "feature/wip-conflict", base_sha)
        (work / "conflict.txt").write_text("human side\n", encoding="utf-8")
        self._git(work, "add", "conflict.txt")
        subprocess.run(["git", "commit", "-m", "human conflict"], cwd=work, env=old_env, check=True, capture_output=True)
        self._git(work, "push", "-u", "origin", "feature/wip-conflict")

        # 4. Fresh conflicting automated branch (0d old, 3 commits behind) -> skipped merge-tree & preserved
        self._git(work, "checkout", "-b", "stitch/prless-conflict-fresh", base_sha)
        self._commit_file(work, "conflict.txt", "fresh stitch side\n", "fresh stitch conflict")
        self._git(work, "push", "-u", "origin", "stitch/prless-conflict-fresh")

        # Advance main by 3 commits including conflicting conflict.txt
        self._git(work, "checkout", "main")
        self._commit_file(work, "conflict.txt", "main side\n", "main conflict")
        self._commit_file(work, "main_2.txt", "2\n", "main 2")
        self._commit_file(work, "main_3.txt", "3\n", "main 3")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        # Verify bounded merge-tree evaluation in collect_reconciliation_candidates(stale_mode=True)
        evaluated_refs: list[str] = []

        def tracking_evaluator(base_ref: str, branch_ref: str) -> prune_merged_branches.TreeMergeEvaluation:
            evaluated_refs.append(branch_ref)
            return prune_merged_branches.evaluate_tree_equivalence(base_ref, branch_ref, cwd=work)

        report = prune_merged_branches.collect_reconciliation_candidates(
            remote="origin",
            base_branch="main",
            prefixes=("",),
            open_pr_branches=frozenset({"stitch/open-feature"}),
            closed_prs_by_branch={},
            stale_mode=True,
            min_commits_behind=2,
            max_age_days=7,
            orphan_severe_drift_commits=1000,
            orphan_min_age_days=1.0,
            tree_evaluator=tracking_evaluator,
            cwd=work,
        )
        self.assertEqual([c.branch for c in report.eligible], ["stitch/prless-conflict"])
        self.assertEqual(report.eligible[0].reason, "delete_stale_prless")
        self.assertIn("origin/stitch/prless-conflict", evaluated_refs)
        self.assertIn("origin/stitch/prless-clean", evaluated_refs)
        self.assertNotIn("origin/feature/wip-conflict", evaluated_refs)
        self.assertNotIn("origin/stitch/prless-conflict-fresh", evaluated_refs)

        # Verify live execution archives stitch/prless-conflict under refs/archives/orphan-prless/ before deleting
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(json.dumps([]), encoding="utf-8")

        orig_cwd = Path.cwd()
        os.chdir(work)
        try:
            with contextlib.redirect_stdout(io.StringIO()) as out_live:
                rc = prune_merged_branches.main(
                    [
                        "--prune-stale-without-pr",
                        "--prefix", "",
                        "--min-commits-behind", "2",
                        "--max-age-days", "7",
                        "--orphan-severe-drift-commits", "1000",
                        "--orphan-min-age-days", "1",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--closed-prs-file", str(closed_prs_file),
                        "--archive-ref-prefix", "refs/archives/post-merge/",
                    ]
                )
            self.assertEqual(rc, 0)
            live_stdout = out_live.getvalue()
            self.assertIn("refs/archives/orphan-prless/stitch/prless-conflict", live_stdout)
            self.assertIn(stitch_conflict_sha, live_stdout)
            self.assertEqual(
                self._git(work, "ls-remote", "origin", "refs/archives/orphan-prless/stitch/prless-conflict").split()[0],
                stitch_conflict_sha,
            )
            self.assertEqual(
                self._git(work, "ls-remote", "--heads", "origin", "stitch/prless-conflict"),
                "",
            )
            # Preserved branches remain on remote
            self.assertTrue(self._git(work, "ls-remote", "--heads", "origin", "stitch/prless-clean"))
            self.assertTrue(self._git(work, "ls-remote", "--heads", "origin", "feature/wip-conflict"))
            self.assertTrue(self._git(work, "ls-remote", "--heads", "origin", "stitch/prless-conflict-fresh"))
        finally:
            os.chdir(orig_cwd)

    def test_is_prunable_archive_ref_strictly_protects_release_tags(self) -> None:
        # Allowed archive namespaces
        self.assertTrue(prune_merged_branches.is_prunable_archive_ref("refs/archives/post-merge/stitch/foo"))
        self.assertTrue(prune_merged_branches.is_prunable_archive_ref("refs/archives/orphan-prless/codex/bar"))
        self.assertTrue(prune_merged_branches.is_prunable_archive_ref("refs/tags/archive/post-merge/stitch/legacy"))
        self.assertTrue(prune_merged_branches.is_prunable_archive_ref("refs/tags/archive/orphan-prless/dot/old"))

        # Must NEVER allow release tags, bare prefixes, peeled tags, heads, or invalid refs
        for forbidden in (
            "",
            "refs/archives/",
            "refs/tags/archive/",
            "refs/tags/archive",
            "refs/tags/archive-other/foo",
            "refs/tags/v2.0.0.100",
            "refs/tags/v2.0.0.100^{}",
            "refs/tags/archive/post-merge/stitch/legacy^{}",
            "refs/heads/main",
            "refs/heads/archive/foo",
            "refs/archives/../tags/v2.0.0.1",
            "refs/archives/foo bar",
        ):
            self.assertFalse(
                prune_merged_branches.is_prunable_archive_ref(forbidden),
                f"Expected is_prunable_archive_ref({forbidden!r}) to be False",
            )

    def test_prune_archive_refs_ttl_cap_dry_run_legacy_drain_and_no_tags_fetch(self) -> None:
        remote, seed = self._setup_repo_with_remote()
        base_sha = self._git(seed, "rev-parse", "origin/main")

        # Fixed reference "now" so commit ages are deterministic.
        now_ts = 1_750_000_000
        day = 86_400

        def _commit_with_age(branch: str, filename: str, age_days: float) -> str:
            ts = int(now_ts - age_days * day)
            env = dict(os.environ)
            env["GIT_AUTHOR_DATE"] = f"{ts} +0000"
            env["GIT_COMMITTER_DATE"] = f"{ts} +0000"
            self._git(seed, "checkout", "-b", branch, base_sha)
            (seed / filename).write_text(f"{filename}\n", encoding="utf-8")
            self._git(seed, "add", filename)
            subprocess.run(["git", "commit", "-m", f"commit {filename}"], cwd=seed, env=env, check=True, capture_output=True)
            sha = self._git(seed, "rev-parse", "HEAD")
            self._git(seed, "checkout", "main")
            self._git(seed, "branch", "-D", branch)
            return sha

        # 1. Expired refs/archives/* (60d and 40d old)
        sha_arch_60 = _commit_with_age("tmp-arch-60", "arch60.txt", 60)
        sha_arch_40 = _commit_with_age("tmp-arch-40", "arch40.txt", 40)
        # 2. Fresh refs/archives/* (5d old - within 30d TTL)
        sha_arch_5 = _commit_with_age("tmp-arch-5", "arch5.txt", 5)
        # 3. Expired legacy refs/tags/archive/* (90d and 35d old)
        sha_leg_90 = _commit_with_age("tmp-leg-90", "leg90.txt", 90)
        sha_leg_35 = _commit_with_age("tmp-leg-35", "leg35.txt", 35)
        # 4. Fresh legacy refs/tags/archive/* (10d old - within 30d TTL)
        sha_leg_10 = _commit_with_age("tmp-leg-10", "leg10.txt", 10)
        # 5. Old release tag under refs/tags/v2.0.0.1 (120d old - MUST NEVER BE DELETED)
        sha_rel_120 = _commit_with_age("tmp-rel-120", "rel120.txt", 120)

        # Push archive refs using create_archive_ref + verify_archive_ref
        ref_arch_60 = prune_merged_branches.create_archive_ref(
            "origin", "stitch/arch-60", sha_arch_60, "refs/archives/post-merge/", cwd=seed
        )
        self.assertEqual(ref_arch_60, "refs/archives/post-merge/stitch/arch-60")
        self.assertTrue(prune_merged_branches.verify_archive_ref("origin", ref_arch_60, sha_arch_60, cwd=seed))

        ref_arch_40 = prune_merged_branches.create_archive_ref(
            "origin",
            "stitch/arch-40",
            sha_arch_40,
            prune_merged_branches.resolve_archive_prefix_for_reason("delete_stale_prless", "refs/archives/post-merge/"),
            cwd=seed,
        )
        self.assertEqual(ref_arch_40, "refs/archives/orphan-prless/stitch/arch-40")
        self.assertTrue(prune_merged_branches.verify_archive_ref("origin", ref_arch_40, sha_arch_40, cwd=seed))

        ref_arch_5 = prune_merged_branches.create_archive_ref(
            "origin", "stitch/arch-5", sha_arch_5, "refs/archives/post-merge/", cwd=seed
        )
        self.assertTrue(prune_merged_branches.verify_archive_ref("origin", ref_arch_5, sha_arch_5, cwd=seed))

        # Push legacy archive tags and a release tag directly
        ref_leg_90 = "refs/tags/archive/orphan-prless/stitch/leg-90"
        ref_leg_35 = "refs/tags/archive/post-merge/stitch/leg-35"
        ref_leg_10 = "refs/tags/archive/post-merge/stitch/leg-10"
        ref_rel_120 = "refs/tags/v2.0.0.1"
        self._git(seed, "push", "origin", f"{sha_leg_90}:{ref_leg_90}")
        self._git(seed, "push", "origin", f"{sha_leg_35}:{ref_leg_35}")
        self._git(seed, "push", "origin", f"{sha_leg_10}:{ref_leg_10}")
        self._git(seed, "push", "origin", f"{sha_rel_120}:{ref_rel_120}")

        # Clone into a fresh workdir with --no-tags so archive/tag commits are NOT present locally.
        work = remote.parent / "work_archive_prune"
        subprocess.run(
            ["git", "clone", "--no-tags", str(remote), str(work)],
            check=True,
            capture_output=True,
            text=True,
        )
        self.assertEqual(self._git(work, "tag", "-l"), "")

        # Verify --fetch passes --no-tags and does NOT pull remote tags into local repo.
        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text("[]", encoding="utf-8")
        orig_cwd = Path.cwd()
        try:
            os.chdir(work)
            with contextlib.redirect_stdout(io.StringIO()):
                rc_fetch = prune_merged_branches.main(
                    [
                        "--fetch",
                        "--prefix", "nonexistent-prefix/",
                        "--open-pr-branches-file", str(open_prs_file),
                        "--dry-run",
                    ]
                )
            self.assertEqual(rc_fetch, 0)
            self.assertEqual(self._git(work, "tag", "-l"), "")

            # Dry-run with ttl=30 and max_deletions=2 reports 4 eligible (2 deferred) and deletes nothing.
            dry_report = work / "archive_dry.json"
            with contextlib.redirect_stdout(io.StringIO()) as out_dry:
                rc_dry = prune_merged_branches.run_archive_ref_pruning(
                    remote="origin",
                    ttl_days=30,
                    max_deletions=2,
                    dry_run=True,
                    report_json=dry_report,
                    now=float(now_ts),
                    cwd=work,
                )
            self.assertEqual(rc_dry, 0)
            self.assertIn("Dry-run: 4 expired archive ref(s) eligible", out_dry.getvalue())
            self.assertIn("deferred=2", out_dry.getvalue())
            dry_payload = json.loads(dry_report.read_text(encoding="utf-8"))
            self.assertEqual(dry_payload["scanned_total"], 6)
            self.assertEqual(dry_payload["scanned_archives"], 3)
            self.assertEqual(dry_payload["scanned_legacy_tags"], 3)
            self.assertEqual(dry_payload["eligible_total"], 4)
            self.assertEqual(dry_payload["kept_within_ttl"], 2)
            self.assertEqual(dry_payload["deferred"], 2)
            self.assertEqual(dry_payload["deleted"], 0)
            # Local clone must still have zero local tags after fetching missing archive objects.
            self.assertEqual(self._git(work, "tag", "-l"), "")

            # All 7 remote refs (6 archive + 1 release tag) still exist after dry-run.
            remote_after_dry = self._git(work, "ls-remote", "origin")
            for ref in (ref_arch_60, ref_arch_40, ref_arch_5, ref_leg_90, ref_leg_35, ref_leg_10, ref_rel_120):
                self.assertIn(ref, remote_after_dry)

            # Live pass 1 with max_deletions=2: deletes oldest 2 (leg-90 and arch-60), defers 2.
            live_report_1 = work / "archive_live_1.json"
            with contextlib.redirect_stdout(io.StringIO()) as out_live_1:
                rc_live_1 = prune_merged_branches.run_archive_ref_pruning(
                    remote="origin",
                    ttl_days=30,
                    max_deletions=2,
                    dry_run=False,
                    report_json=live_report_1,
                    now=float(now_ts),
                    cwd=work,
                )
            self.assertEqual(rc_live_1, 0)
            self.assertIn("Deleted 2/2 expired archive ref(s)", out_live_1.getvalue())
            payload_1 = json.loads(live_report_1.read_text(encoding="utf-8"))
            self.assertEqual(payload_1["deleted"], 2)
            self.assertEqual(payload_1["deleted_archives"], 1)
            self.assertEqual(payload_1["deleted_legacy_tags"], 1)
            self.assertEqual(payload_1["deferred"], 2)
            self.assertEqual([item["ref"] for item in payload_1["deleted_refs"]], [ref_leg_90, ref_arch_60])

            # Live pass 2 with max_deletions=10: drains remaining 2 expired refs (arch-40 and leg-35).
            live_report_2 = work / "archive_live_2.json"
            with contextlib.redirect_stdout(io.StringIO()) as out_live_2:
                rc_live_2 = prune_merged_branches.run_archive_ref_pruning(
                    remote="origin",
                    ttl_days=30,
                    max_deletions=10,
                    dry_run=False,
                    report_json=live_report_2,
                    now=float(now_ts),
                    cwd=work,
                )
            self.assertEqual(rc_live_2, 0)
            self.assertIn("Deleted 2/2 expired archive ref(s)", out_live_2.getvalue())
            payload_2 = json.loads(live_report_2.read_text(encoding="utf-8"))
            self.assertEqual(payload_2["deleted"], 2)
            self.assertEqual(payload_2["deferred"], 0)
            self.assertEqual([item["ref"] for item in payload_2["deleted_refs"]], [ref_arch_40, ref_leg_35])

            # Verify remote state: expired refs gone; fresh archive refs and release tag intact!
            remote_after_live = self._git(work, "ls-remote", "origin")
            for deleted_ref in (ref_leg_90, ref_arch_60, ref_arch_40, ref_leg_35):
                self.assertNotIn(deleted_ref, remote_after_live)
            for preserved_ref in (ref_arch_5, ref_leg_10, ref_rel_120):
                self.assertIn(preserved_ref, remote_after_live)

            # Verify CLI entrypoint --prune-archive-refs validation and mutual exclusivity.
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(
                    prune_merged_branches.main(["--prune-archive-refs", "--archive-ref-ttl-days", "-1"]),
                    2,
                )
                self.assertEqual(
                    prune_merged_branches.main(["--prune-archive-refs", "--archive-ref-max-deletions", "-5"]),
                    2,
                )
                self.assertEqual(
                    prune_merged_branches.main(["--prune-archive-refs", "--prune-stale-without-pr"]),
                    2,
                )
        finally:
            os.chdir(orig_cwd)

    def test_monotonic_fast_forward_base_allows_git_merged_and_archive_backed_orphan_deletions(self) -> None:
        remote, work = self._setup_repo_with_remote()
        main_before = self._git(work, "rev-parse", "origin/main")

        # Add a conflicting automated PR-less orphan aged 8 hours (>= 0.25d) and 2 commits behind.
        eight_hours_ago = int(time.time()) - 8 * 3600
        aged_env = dict(os.environ)
        aged_env["GIT_AUTHOR_DATE"] = f"{eight_hours_ago} +0000"
        aged_env["GIT_COMMITTER_DATE"] = f"{eight_hours_ago} +0000"

        self._git(work, "checkout", "-b", "stitch/ff-orphan-conflict", main_before)
        (work / "conflict_ff.txt").write_text("orphan side\n", encoding="utf-8")
        self._git(work, "add", "conflict_ff.txt")
        subprocess.run(["git", "commit", "-m", "orphan conflict"], cwd=work, env=aged_env, check=True, capture_output=True)
        orphan_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "stitch/ff-orphan-conflict")

        # Advance main by 2 commits including conflict_ff.txt, then fetch so work knows this base.
        self._git(work, "checkout", "main")
        self._commit_file(work, "conflict_ff.txt", "main side\n", "main conflict")
        self._commit_file(work, "main_ahead_2.txt", "2\n", "main ahead 2")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")
        evaluated_main = self._git(work, "rev-parse", "origin/main")

        # Create a concurrent fast-forward commit on origin/main WITHOUT fetching into work.
        other_clone = work.parent / "other_clone"
        self._git(work.parent, "clone", str(remote), str(other_clone))
        self._git(other_clone, "config", "user.email", "ci@example.com")
        self._git(other_clone, "config", "user.name", "CI")
        self._commit_file(other_clone, "concurrent_ff.txt", "ff\n", "concurrent ff merge")
        self._git(other_clone, "push", "origin", "main")
        ff_main = self._git(other_clone, "rev-parse", "HEAD")
        self.assertNotEqual(evaluated_main, ff_main)

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(json.dumps([]), encoding="utf-8")

        # 1. git-merged deletion succeeds across the monotonic fast-forward advance.
        res_merged = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res_merged.returncode, 0, msg=res_merged.stderr)
        self.assertNotIn("base changed or unavailable", res_merged.stderr)
        self.assertIn("fast-forwarded", res_merged.stdout)
        self.assertIn("Deleted 1/1 merged branch(es)", res_merged.stdout)
        remote_refs = self._git(work, "ls-remote", "origin")
        self.assertNotIn("refs/heads/stitch/merged-feature", remote_refs)

        # Advance origin/main with a second concurrent fast-forward commit before stale pass.
        self._commit_file(other_clone, "concurrent_ff_2.txt", "ff2\n", "concurrent ff merge 2")
        self._git(other_clone, "push", "origin", "main")

        # 2. Archive-backed orphan deletion succeeds across monotonic fast-forward advance and verifies archive ref.
        res_stale = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--prefix",
                "",
                "--min-commits-behind",
                "2",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res_stale.returncode, 0, msg=res_stale.stderr)
        self.assertNotIn("base changed or unavailable", res_stale.stderr)
        self.assertIn("fast-forwarded", res_stale.stdout)
        self.assertIn("Deleted 1/1 stale unmerged PR-less branch(es)", res_stale.stdout)
        remote_refs_after = self._git(work, "ls-remote", "origin")
        self.assertNotIn("refs/heads/stitch/ff-orphan-conflict", remote_refs_after)
        self.assertIn(f"{orphan_sha}\trefs/archives/orphan-prless/stitch/ff-orphan-conflict", remote_refs_after)

    def test_monotonic_fast_forward_reevaluates_tree_noop_and_preserves_on_revert(self) -> None:
        remote, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        # Create two closed-PR branches whose changes are already landed on main (tree-level no-op).
        self._git(work, "checkout", "-b", "stitch/noop-reverted", base_sha)
        reverted_branch_sha = self._commit_file(work, "landed_a.txt", "alpha\n", "feature a")
        self._git(work, "push", "-u", "origin", "stitch/noop-reverted")

        self._git(work, "checkout", "-b", "stitch/noop-still-valid", base_sha)
        still_noop_sha = self._commit_file(work, "landed_b.txt", "beta\n", "feature b")
        self._git(work, "push", "-u", "origin", "stitch/noop-still-valid")

        # Land both files on main (simulating squash-merges) and fetch into work.
        self._git(work, "checkout", "main")
        self._commit_file(work, "landed_a.txt", "alpha\n", "squash merge feature a")
        self._commit_file(work, "landed_b.txt", "beta\n", "squash merge feature b")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        # Simulate a concurrent fast-forward revert commit on origin/main that removes landed_a.txt
        # (so stitch/noop-reverted is NO LONGER a tree-level no-op, while stitch/noop-still-valid still is).
        other_clone = work.parent / "other_revert_clone"
        self._git(work.parent, "clone", str(remote), str(other_clone))
        self._git(other_clone, "config", "user.email", "ci@example.com")
        self._git(other_clone, "config", "user.name", "CI")
        (other_clone / "landed_a.txt").unlink()
        self._git(other_clone, "add", "-A")
        self._git(other_clone, "commit", "-m", "revert feature a")
        self._git(other_clone, "push", "origin", "main")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(
            json.dumps(
                [
                    {
                        "number": 9101,
                        "state": "closed",
                        "merged_at": None,
                        "closed_at": "2026-12-30T00:00:00Z",
                        "head": {"ref": "stitch/noop-reverted", "sha": reverted_branch_sha},
                    },
                    {
                        "number": 9102,
                        "state": "closed",
                        "merged_at": None,
                        "closed_at": "2026-12-30T00:00:00Z",
                        "head": {"ref": "stitch/noop-still-valid", "sha": still_noop_sha},
                    },
                ]
            ),
            encoding="utf-8",
        )

        result = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertNotIn("base changed or unavailable", result.stderr)
        self.assertIn("no longer a tree-level no-op against refreshed base", result.stdout)
        self.assertIn("stitch/noop-reverted", result.stdout)
        self.assertIn("Deleted 1/2 merged branch(es)", result.stdout)

        remote_refs = self._git(work, "ls-remote", "origin")
        # Reverted branch MUST be preserved; still-noop branch MUST be deleted.
        self.assertIn(f"{reverted_branch_sha}\trefs/heads/stitch/noop-reverted", remote_refs)
        self.assertNotIn("refs/heads/stitch/noop-still-valid", remote_refs)

    def test_non_fast_forward_and_missing_base_fail_closed_preserving_branch(self) -> None:
        remote, work = self._setup_repo_with_remote()
        original = self._git(work, "rev-parse", "origin/stitch/merged-feature")
        main_sha = self._git(work, "rev-parse", "origin/main")

        # 1. Create a completely unrelated commit (divergent history / force-push rewrite) on refs/heads/main.
        self._git(work, "checkout", "--orphan", "rewritten-main")
        self._git(work, "rm", "-rf", ".")
        self._commit_file(work, "divergent.txt", "rewritten\n", "rewritten base")
        self._git(work, "push", "--force", "origin", "HEAD:refs/heads/main")
        self._git(work, "checkout", "main")
        self._git(work, "update-ref", "refs/remotes/origin/main", main_sha)

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")

        res_nff = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(res_nff.returncode, 0)
        self.assertIn("base changed or unavailable", res_nff.stderr)
        self.assertEqual(self._git(remote, "rev-parse", "refs/heads/stitch/merged-feature"), original)

        # 2. Deleting refs/heads/main on remote (unreachable base) also fails closed.
        self._git(remote, "symbolic-ref", "HEAD", "refs/heads/stitch/pr-assets")
        self._git(remote, "update-ref", "-d", "refs/heads/main")
        res_missing = subprocess.run(
            [sys.executable, str(PRUNE_PY_SCRIPT), "--open-pr-branches-file", str(open_prs_file)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(res_missing.returncode, 0)
        self.assertIn("base changed or unavailable", res_missing.stderr)
        self.assertEqual(self._git(remote, "rev-parse", "refs/heads/stitch/merged-feature"), original)

    def test_branch_hygiene_workflow_decouples_phases_and_reports_independent_status(self) -> None:
        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        # None of the four downstream phases may be gated on [ "${MERGED_EXIT}" -eq 0 ].
        self.assertNotIn('[ "${MERGED_EXIT}" -eq 0 ] && [ -f "${MERGED_REPORT}" ]', hygiene_wf)
        self.assertNotIn('[ "${MERGED_EXIT}" -eq 0 ] && [ "${PRUNE_STALE}" = "true" ]', hygiene_wf)
        self.assertNotIn('[ "${MERGED_EXIT}" -eq 0 ] && [ "${EXPIRE_STALE_AUTOMATED_PRS}" = "true" ]', hygiene_wf)
        self.assertNotIn('[ "${MERGED_EXIT}" -eq 0 ] && [ "${PRUNE_ARCHIVE_REFS}" = "true" ]', hygiene_wf)

        # Verify each phase's independent gate is present.
        self.assertIn('if [ -f "${MERGED_REPORT}" ]; then', hygiene_wf)
        self.assertIn('if [ "${PRUNE_STALE}" = "true" ]; then', hygiene_wf)
        self.assertIn('if [ "${EXPIRE_STALE_AUTOMATED_PRS}" = "true" ]; then', hygiene_wf)
        self.assertIn('if [ "${PRUNE_ARCHIVE_REFS}" = "true" ]; then', hygiene_wf)

        # Summary script no longer blames merged pruning failure for skipped downstream phases,
        # reports independent exit status per phase, and final exit block still fails if any phase fails.
        self.assertNotIn("skipped (merged pruning failed)", hygiene_wf)
        self.assertNotIn("Skipped because the preceding merged-branch pruning step failed.", hygiene_wf)
        self.assertIn("Status: {merged_summary}", hygiene_wf)
        self.assertIn("Status: {stale_summary}", hygiene_wf)
        self.assertIn("Status: {automated_pr_summary}", hygiene_wf)
        self.assertIn("Status: {archive_prune_summary}", hygiene_wf)
        for exit_var in ("MERGED_EXIT", "RECOVERY_EXIT", "STALE_EXIT", "AUTOMATED_PR_EXIT", "ARCHIVE_PRUNE_EXIT"):
            self.assertIn(f'if [ "${{{exit_var}}}" -ne 0 ]; then', hygiene_wf)

    def test_orphan_age_floor_025d_conflict_and_0083d_severe_drift_with_archive_verification(self) -> None:
        conflict_eval = prune_merged_branches.TreeMergeEvaluation(status="conflict")
        clean_eval = prune_merged_branches.TreeMergeEvaluation(status="clean", merged_tree_oid="c" * 40)

        # 1. Automated conflict-drift: 0.25d (6h) expires, 0.24d preserved.
        d_conflict_pass = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/subday-conflict",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=250,
            age_days=0.25,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_conflict_pass.action, "delete_stale_prless")
        self.assertIn(">= 0.25d", d_conflict_pass.reason)

        d_conflict_hold = prune_merged_branches.classify_reconciliation_branch(
            branch="stitch/subday-conflict",
            current_sha="a" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=250,
            age_days=0.24,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_conflict_hold.action, "skip_unmerged_no_pr")

        # 2. Severe drift (>= 1000 commits behind): 0.083d (2h) expires, 0.082d preserved.
        d_severe_pass = prune_merged_branches.classify_reconciliation_branch(
            branch="codex/subday-severe",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=1000,
            age_days=0.083,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_severe_pass.action, "delete_stale_prless")
        self.assertIn("severely drifted", d_severe_pass.reason)
        self.assertIn(">= 0.083d", d_severe_pass.reason)

        d_severe_hold = prune_merged_branches.classify_reconciliation_branch(
            branch="codex/subday-severe",
            current_sha="b" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=1000,
            age_days=0.082,
            tree_eval=clean_eval,
        )
        self.assertEqual(d_severe_hold.action, "skip_unmerged_no_pr")

        # 3. Human non-automated branch without severe drift stays protected by 7-day standard TTL.
        d_human_protected = prune_merged_branches.classify_reconciliation_branch(
            branch="feature/human-work",
            current_sha="c" * 40,
            is_git_merged=False,
            open_pr_branches=frozenset(),
            stale_mode=True,
            commits_behind=500,
            age_days=6.5,
            tree_eval=conflict_eval,
        )
        self.assertEqual(d_human_protected.action, "skip_unmerged_no_pr")

        # 4. End-to-end live stale pass verifies 0.083d severe-drift archive ref creation before deletion.
        _, work = self._setup_repo_with_remote()
        self._git(work, "push", "origin", "--delete", "stitch/merged-feature")
        self._git(work, "fetch", "--prune", "origin")
        base_sha = self._git(work, "rev-parse", "origin/main")

        three_hours_ago = int(time.time()) - 3 * 3600
        aged_env = dict(os.environ)
        aged_env["GIT_AUTHOR_DATE"] = f"{three_hours_ago} +0000"
        aged_env["GIT_COMMITTER_DATE"] = f"{three_hours_ago} +0000"

        self._git(work, "checkout", "-b", "dot/severe-3h", base_sha)
        (work / "severe_3h.txt").write_text("severe\n", encoding="utf-8")
        self._git(work, "add", "severe_3h.txt")
        subprocess.run(["git", "commit", "-m", "severe 3h"], cwd=work, env=aged_env, check=True, capture_output=True)
        severe_sha = self._git(work, "rev-parse", "HEAD")
        self._git(work, "push", "-u", "origin", "dot/severe-3h")

        self._git(work, "checkout", "main")
        for idx in range(1, 4):
            self._commit_file(work, f"sev_main_{idx}.txt", f"{idx}\n", f"sev main {idx}")
        self._git(work, "push", "origin", "main")
        self._git(work, "fetch", "--prune", "origin")

        open_prs_file = work / "open_prs.json"
        open_prs_file.write_text(json.dumps(["stitch/open-feature"]), encoding="utf-8")
        closed_prs_file = work / "closed_prs.json"
        closed_prs_file.write_text(json.dumps([]), encoding="utf-8")

        res = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--prefix",
                "",
                "--min-commits-behind",
                "250",
                "--orphan-severe-drift-commits",
                "3",
                "--open-pr-branches-file",
                str(open_prs_file),
                "--closed-prs-file",
                str(closed_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res.returncode, 0, msg=res.stderr)
        self.assertIn("Created archive ref 'refs/archives/orphan-prless/dot/severe-3h'", res.stdout)
        self.assertIn("Deleted 1/1 stale unmerged PR-less branch(es)", res.stdout)
        remote_refs = self._git(work, "ls-remote", "origin")
        self.assertNotIn("refs/heads/dot/severe-3h", remote_refs)
        self.assertIn(f"{severe_sha}\trefs/archives/orphan-prless/dot/severe-3h", remote_refs)


if __name__ == "__main__":
    unittest.main()
