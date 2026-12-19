#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_merged_branches.py and tools/ci/prune_merged_branches.sh."""

from __future__ import annotations

import io
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
import urllib.error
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
        candidate_lines = [line for line in dry.stdout.splitlines() if line.startswith("  ")]
        candidate_block = "\n".join(candidate_lines)
        self.assertIn("origin/stitch/abandoned-old-branch", candidate_block)
        self.assertIn(f"sha={shas['stitch/abandoned-old-branch']}", candidate_block)
        self.assertIn("behind=5", candidate_block)
        # Preserved: open PR branch, recent branch, protected branches, and non-matching prefix
        self.assertNotIn(open_pr_branch, candidate_block)
        self.assertNotIn("origin/stitch/recent-branch", candidate_block)
        self.assertNotIn("origin/stitch/pr-assets", candidate_block)
        self.assertNotIn("origin/main", candidate_block)
        self.assertNotIn("origin/fix/legacy-stale-branch", candidate_block)

        # Live deletion with both stitch/ and fix/ prefixes
        prune = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "4",
                "--prefix",
                "stitch/",
                "--prefix",
                "fix/",
                "--open-pr-branches-file",
                str(open_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(prune.returncode, 0, msg=prune.stderr)
        self.assertIn("Deleted 2/2 stale unmerged PR-less branch(es)", prune.stdout)
        # Verify full 40-char SHAs and recovery commands are logged
        self.assertIn(shas["stitch/abandoned-old-branch"], prune.stdout)
        self.assertIn(
            f"git push origin {shas['stitch/abandoned-old-branch']}:refs/heads/stitch/abandoned-old-branch",
            prune.stdout,
        )
        self.assertIn(shas["fix/legacy-stale-branch"], prune.stdout)
        self.assertIn(
            f"git push origin {shas['fix/legacy-stale-branch']}:refs/heads/fix/legacy-stale-branch",
            prune.stdout,
        )

        self._git(work, "fetch", "--prune", "origin")
        remaining = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/abandoned-old-branch", remaining)
        self.assertNotIn("origin/fix/legacy-stale-branch", remaining)
        self.assertIn(f"origin/{open_pr_branch}", remaining)
        self.assertIn("origin/stitch/recent-branch", remaining)
        self.assertIn("origin/stitch/pr-assets", remaining)
        self.assertIn("origin/main", remaining)

        # Second run is idempotent
        second = subprocess.run(
            [
                sys.executable,
                str(PRUNE_PY_SCRIPT),
                "--prune-stale-without-pr",
                "--min-commits-behind",
                "4",
                "--prefix",
                "stitch/",
                "--prefix",
                "fix/",
                "--open-pr-branches-file",
                str(open_prs_file),
            ],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(second.returncode, 0, msg=second.stderr)
        self.assertIn("No stale unmerged PR-less remote branches", second.stdout)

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
        self.assertNotIn("origin/misc/stale-unprotected", remaining_stale)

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
        self.assertEqual(d_merged.action, "delete_merged_pr")

        # Same-repo closed-unmerged PR matching remote ref SHA -> delete_closed_pr
        d_closed = prune_merged_branches.classify_pr_close(
            branch="fix/abandoned-pr",
            pr_number=1577,
            pr_head_sha=head_sha,
            pr_merged=False,
            head_repo_full_name="Kaleaon/Linkpoint-Android",
            base_repo_full_name="Kaleaon/Linkpoint-Android",
            current_ref_sha=head_sha,
        )
        self.assertEqual(d_closed.action, "delete_closed_pr")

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
        self.assertEqual(d_self_only.action, "delete_merged_pr")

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
        self.assertEqual(d_exact.action, "delete_merged_pr")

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
        self.assertEqual(d_stale.action, "delete_stale_prless")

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
        self.assertEqual(mock_open.call_count, 3)
        summary_text = summary2.read_text(encoding="utf-8")
        self.assertIn("`deleted`", summary_text)
        self.assertIn(f"git push origin {head_sha}:refs/heads/stitch/squash-merged-branch", summary_text)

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

        with mock.patch("urllib.request.urlopen", side_effect=_fake_urlopen):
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

        with mock.patch("urllib.request.urlopen", side_effect=_fake_urlopen_duplicate):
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
        self.assertIn("Deleted 2/2 merged branch(es)", merged_res.stdout)
        self.assertIn("skipped_post_merge_commits=1", merged_res.stdout)
        self.assertIn(f"sha={post_merge_sha}; post-merge commits beyond PR #1592", merged_res.stdout)

        self._git(work, "fetch", "--prune", "origin")
        after_merged = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/squash-merged-pr", after_merged)
        self.assertNotIn("origin/fix/closed-unmerged-pr", after_merged)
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
        self.assertIn("Deleted 2/2 stale unmerged PR-less branch(es)", stale_res.stdout)
        self.assertIn("skipped_post_merge_commits=1", stale_res.stdout)

        self._git(work, "fetch", "--prune", "origin")
        after_stale = self._git(work, "branch", "-r")
        self.assertNotIn("origin/stitch/abandoned-old-branch", after_stale)
        self.assertNotIn("origin/fix/legacy-stale-branch", after_stale)
        self.assertIn("origin/stitch/resurrected-post-merge", after_stale)
        self.assertIn(f"origin/{open_pr_branch}", after_stale)
        self.assertIn("origin/stitch/recent-branch", after_stale)
        self.assertIn("origin/stitch/pr-assets", after_stale)
        self.assertIn("origin/main", after_stale)

    def test_workflows_configure_event_cleanup_and_full_prefix_reconciliation(self) -> None:
        pr_cleanup_wf = (REPO_ROOT / ".github/workflows/pr-branch-cleanup.yml").read_text(encoding="utf-8")
        self.assertIn("pull_request:", pr_cleanup_wf)
        self.assertIn("types: [closed]", pr_cleanup_wf)
        self.assertIn("push:", pr_cleanup_wf)
        self.assertIn("branches-ignore:", pr_cleanup_wf)
        self.assertNotIn("pull_request_target", pr_cleanup_wf)
        self.assertIn("contents: write", pr_cleanup_wf)
        self.assertIn("pull-requests: write", pr_cleanup_wf)
        self.assertIn("--handle-pr-close", pr_cleanup_wf)
        self.assertIn("--handle-post-merge-push", pr_cleanup_wf)
        self.assertIn("cancel-in-progress: false", pr_cleanup_wf)

        # post-merge-push-guard runs with pull-requests: write, so it must check out the
        # trusted default branch helper script without persisting git credentials.
        post_merge_section = pr_cleanup_wf.split("post-merge-push-guard:", 1)[1]
        post_merge_checkout = post_merge_section.split("Warn on push to already-merged PR branch", 1)[0]
        self.assertIn("Check out default branch helper script", post_merge_checkout)
        self.assertIn("ref: ${{ github.event.repository.default_branch }}", post_merge_checkout)
        self.assertIn("persist-credentials: false", post_merge_checkout)

        hygiene_wf = (REPO_ROOT / ".github/workflows/branch-hygiene.yml").read_text(encoding="utf-8")
        self.assertGreaterEqual(hygiene_wf.count('--prefix ""'), 2)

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
            "pr-branch-cleanup.yml must not share a workflow-level concurrency group across pull_request and push",
        )

        jobs = workflow.get("jobs", {})
        close_conc = jobs["pr-close-cleanup"].get("concurrency")
        guard_conc = jobs["post-merge-push-guard"].get("concurrency")

        self.assertIsInstance(close_conc, dict)
        self.assertIsInstance(guard_conc, dict)

        close_group = close_conc.get("group")
        guard_group = guard_conc.get("group")

        self.assertIsInstance(close_group, str)
        self.assertIsInstance(guard_group, str)
        self.assertTrue(close_group.strip(), "pr-close-cleanup must define a non-empty concurrency.group")
        self.assertTrue(guard_group.strip(), "post-merge-push-guard must define a non-empty concurrency.group")
        self.assertNotEqual(
            close_group.strip(),
            guard_group.strip(),
            "pr-close-cleanup and post-merge-push-guard must use distinct concurrency.group expressions",
        )
        self.assertEqual(close_group.strip(), "pr-close-cleanup-${{ github.event.pull_request.head.ref }}")
        self.assertEqual(guard_group.strip(), "post-merge-push-guard-${{ github.ref_name }}")
        self.assertIs(
            close_conc.get("cancel-in-progress"),
            False,
            "pr-close-cleanup must set cancel-in-progress: false to avoid cancelling pending branch deletions",
        )
        self.assertIs(
            guard_conc.get("cancel-in-progress"),
            True,
            "post-merge-push-guard should set cancel-in-progress: true so newer pushes supersede stale guard checks",
        )


if __name__ == "__main__":
    unittest.main()
