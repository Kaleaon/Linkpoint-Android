#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_merged_branches.sh."""

from __future__ import annotations

import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
PRUNE_SCRIPT = REPO_ROOT / "tools/ci/prune_merged_branches.sh"


class PruneMergedBranchesTest(unittest.TestCase):
    def _git(self, cwd: Path, *args: str) -> str:
        return subprocess.check_output(["git", *args], cwd=cwd, text=True).strip()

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

    def test_dry_run_and_idempotent_prune_protect_main_and_pr_assets(self) -> None:
        _, work = self._setup_repo_with_remote()

        dry = subprocess.run(
            [str(PRUNE_SCRIPT), "--dry-run"],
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
            [str(PRUNE_SCRIPT)],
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
            [str(PRUNE_SCRIPT)],
            cwd=work,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(second.returncode, 0, msg=second.stderr)
        self.assertIn("No merged remote branches", second.stdout)


if __name__ == "__main__":
    unittest.main()
