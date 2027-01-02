#!/usr/bin/env python3
"""Unit and Git integration tests for tools/ci/merge_ratchet_allowlist.py."""

from __future__ import annotations

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT_DIR = Path(__file__).resolve().parent
MERGE_SCRIPT = SCRIPT_DIR / "merge_ratchet_allowlist.py"

HEADER = (
    "# Downward-only ratcheted baseline allowlist.\n"
    "# Format: <repo-relative-path>::<function_name> <max_lines>\n"
)


class MergeRatchetAllowlistTest(unittest.TestCase):
    def _run_driver(
        self,
        base: str,
        ours: str,
        theirs: str,
        *,
        marker_size: int | None = None,
    ) -> tuple[subprocess.CompletedProcess[str], str]:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            base_path = root / "base.txt"
            ours_path = root / "ours.txt"
            theirs_path = root / "theirs.txt"
            base_path.write_text(base, encoding="utf-8", newline="")
            ours_path.write_text(ours, encoding="utf-8", newline="")
            theirs_path.write_text(theirs, encoding="utf-8", newline="")

            cmd = [sys.executable, str(MERGE_SCRIPT), str(base_path), str(ours_path), str(theirs_path)]
            if marker_size is not None:
                cmd.append(str(marker_size))

            result = subprocess.run(cmd, capture_output=True, text=True, check=False)
            return result, ours_path.read_text(encoding="utf-8")

    def test_disjoint_tightenings_and_additions_merge_cleanly_in_sorted_order(self) -> None:
        base = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 600\n"
            + "app/src/main/kotlin/B.kt::Beta 700\n"
            + "app/src/main/kotlin/D.kt::Delta 800\n"
        )
        ours = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 540\n"
            + "app/src/main/kotlin/B.kt::Beta 700\n"
            + "app/src/main/kotlin/D.kt::Delta 800\n"
        )
        theirs = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 600\n"
            + "app/src/main/kotlin/B.kt::Beta 650\n"
            + "app/src/main/kotlin/C.kt::Charlie 520\n"
            + "app/src/main/kotlin/D.kt::Delta 800\n"
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertEqual(
            merged,
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 540\n"
            + "app/src/main/kotlin/B.kt::Beta 650\n"
            + "app/src/main/kotlin/C.kt::Charlie 520\n"
            + "app/src/main/kotlin/D.kt::Delta 800\n",
        )

    def test_disjoint_and_identical_deletions_merge_cleanly(self) -> None:
        base = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 600\n"
            + "app/src/main/kotlin/B.kt::Beta 700\n"
            + "app/src/main/kotlin/C.kt::Charlie 800\n"
        )
        ours = (
            HEADER
            + "app/src/main/kotlin/B.kt::Beta 700\n"
        )
        theirs = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 600\n"
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertEqual(merged, HEADER)

    def test_same_key_conflict_emits_markers_and_preserves_disjoint_edits(self) -> None:
        base = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 600\n"
            + "app/src/main/kotlin/B.kt::Beta 700\n"
        )
        ours = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 550\n"
            + "app/src/main/kotlin/B.kt::Beta 680\n"
        )
        theirs = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 520\n"
            + "app/src/main/kotlin/B.kt::Beta 700\n"
        )

        result, merged = self._run_driver(base, ours, theirs, marker_size=9)
        self.assertEqual(result.returncode, 1)
        self.assertIn("<<<<<<<<< ours\napp/src/main/kotlin/A.kt::Alpha 550\n=========\napp/src/main/kotlin/A.kt::Alpha 520\n>>>>>>>>> theirs", merged)
        self.assertIn("app/src/main/kotlin/B.kt::Beta 680\n", merged)

    def test_edit_versus_delete_conflict_emits_markers(self) -> None:
        base = HEADER + "app/src/main/kotlin/A.kt::Alpha 600\n"
        ours = HEADER + "app/src/main/kotlin/A.kt::Alpha 550\n"
        theirs = HEADER

        result, merged = self._run_driver(base, ours, theirs)
        self.assertEqual(result.returncode, 1)
        self.assertIn("<<<<<<< ours\napp/src/main/kotlin/A.kt::Alpha 550\n=======\n>>>>>>> theirs", merged)

    def test_malformed_entry_and_duplicate_key_fall_back_to_git_merge_file(self) -> None:
        base = HEADER + "app/src/main/kotlin/A.kt::Alpha 600\n"
        ours = HEADER + "not-a-valid-entry-line\n"
        theirs = HEADER + "app/src/main/kotlin/A.kt::Alpha 520\n"

        result, merged = self._run_driver(base, ours, theirs)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("<<<<<<< ours", merged)
        self.assertIn(">>>>>>> theirs", merged)

        dup_ours = (
            HEADER
            + "app/src/main/kotlin/A.kt::Alpha 550\n"
            + "app/src/main/kotlin/A.kt::Alpha 540\n"
        )
        result_dup, merged_dup = self._run_driver(base, dup_ours, theirs)
        self.assertNotEqual(result_dup.returncode, 0)
        self.assertIn("<<<<<<< ours", merged_dup)

    def test_conflicting_header_edits_fall_back_to_git_merge_file(self) -> None:
        base = "# header base\napp/src/main/kotlin/A.kt::Alpha 600\n"
        ours = "# header ours\napp/src/main/kotlin/A.kt::Alpha 600\n"
        theirs = "# header theirs\napp/src/main/kotlin/A.kt::Alpha 600\n"

        result, merged = self._run_driver(base, ours, theirs)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("<<<<<<< ours", merged)
        self.assertIn("# header ours", merged)
        self.assertIn("# header theirs", merged)

    def test_git_merge_integration_via_gitattributes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            repo.mkdir()

            def git(*args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
                return subprocess.run(
                    ["git", *args],
                    cwd=repo,
                    capture_output=True,
                    text=True,
                    check=check,
                )

            git("init")
            git("config", "user.name", "Test User")
            git("config", "user.email", "test@example.com")
            git("config", "commit.gpgsign", "false")
            git("config", "merge.ci-ratchet-allowlist.name", "CI ratchet allowlist key-level merge driver")
            git(
                "config",
                "merge.ci-ratchet-allowlist.driver",
                f"{sys.executable} {MERGE_SCRIPT} %O %A %B %L",
            )

            (repo / ".gitattributes").write_text(
                "tools/ci/allowlists/**/*.txt merge=ci-ratchet-allowlist\n",
                encoding="utf-8",
            )
            shard = repo / "tools/ci/allowlists/composable_function_size/app.txt"
            shard.parent.mkdir(parents=True)
            shard.write_text(
                HEADER
                + "app/src/main/kotlin/A.kt::Alpha 600\n"
                + "app/src/main/kotlin/B.kt::Beta 700\n",
                encoding="utf-8",
            )
            git("add", ".gitattributes", "tools/ci/allowlists/composable_function_size/app.txt")
            git("commit", "-m", "base")

            git("checkout", "-b", "branch-theirs")
            shard.write_text(
                HEADER
                + "app/src/main/kotlin/A.kt::Alpha 600\n"
                + "app/src/main/kotlin/B.kt::Beta 640\n",
                encoding="utf-8",
            )
            git("commit", "-am", "theirs shrinks Beta")

            git("checkout", "-")
            shard.write_text(
                HEADER
                + "app/src/main/kotlin/A.kt::Alpha 550\n"
                + "app/src/main/kotlin/B.kt::Beta 700\n",
                encoding="utf-8",
            )
            git("commit", "-am", "ours shrinks Alpha")

            merge_res = git("merge", "--no-edit", "branch-theirs", check=False)
            self.assertEqual(merge_res.returncode, 0, msg=merge_res.stderr + merge_res.stdout)
            self.assertEqual(
                shard.read_text(encoding="utf-8"),
                HEADER
                + "app/src/main/kotlin/A.kt::Alpha 550\n"
                + "app/src/main/kotlin/B.kt::Beta 640\n",
            )


if __name__ == "__main__":
    unittest.main()
