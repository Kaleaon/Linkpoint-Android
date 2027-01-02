#!/usr/bin/env python3
"""Unit and Git integration tests for tools/ci/merge_helper_timings_json.py."""

from __future__ import annotations

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT_DIR = Path(__file__).resolve().parent
MERGE_SCRIPT = SCRIPT_DIR / "merge_helper_timings_json.py"


def _make_manifest(
    modules: dict[str, float],
    cases: dict[str, float],
    *,
    provenance: dict[str, object] | None = None,
) -> str:
    doc: dict[str, object] = {
        "schemaVersion": 2,
        "source": "tools/ci/run_helper_tests.py",
    }
    if provenance is not None:
        doc["provenance"] = provenance
    doc["moduleTimingsSeconds"] = {k: modules[k] for k in sorted(modules)}
    doc["testCaseTimingsSeconds"] = {k: cases[k] for k in sorted(cases)}
    return json.dumps(doc, indent=2) + "\n"


class MergeHelperTimingsJsonTest(unittest.TestCase):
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
            base_path = root / "base.json"
            ours_path = root / "ours.json"
            theirs_path = root / "theirs.json"
            base_path.write_text(base, encoding="utf-8", newline="")
            ours_path.write_text(ours, encoding="utf-8", newline="")
            theirs_path.write_text(theirs, encoding="utf-8", newline="")

            cmd = [sys.executable, str(MERGE_SCRIPT), str(base_path), str(ours_path), str(theirs_path)]
            if marker_size is not None:
                cmd.append(str(marker_size))

            result = subprocess.run(cmd, capture_output=True, text=True, check=False)
            return result, ours_path.read_text(encoding="utf-8")

    def test_disjoint_module_and_case_edits_merge_cleanly_in_sorted_order(self) -> None:
        base = _make_manifest(
            {"tools/ci/test_a.py": 1.0, "tools/ci/test_c.py": 3.0},
            {
                "tools/ci/test_a.py::test_a.T.test_1": 1.0,
                "tools/ci/test_c.py::test_c.T.test_1": 3.0,
            },
        )
        ours = _make_manifest(
            {"tools/ci/test_a.py": 1.2, "tools/ci/test_b.py": 2.0, "tools/ci/test_c.py": 3.0},
            {
                "tools/ci/test_a.py::test_a.T.test_1": 1.2,
                "tools/ci/test_b.py::test_b.T.test_1": 2.0,
                "tools/ci/test_c.py::test_c.T.test_1": 3.0,
            },
        )
        theirs = _make_manifest(
            {"tools/ci/test_a.py": 1.0, "tools/ci/test_c.py": 3.5, "tools/opensim/test_d.py": 4.0},
            {
                "tools/ci/test_a.py::test_a.T.test_1": 1.0,
                "tools/ci/test_c.py::test_c.T.test_1": 3.5,
                "tools/opensim/test_d.py::test_d.T.test_1": 4.0,
            },
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        doc = json.loads(merged)
        self.assertEqual(doc["schemaVersion"], 2)
        self.assertEqual(
            list(doc["moduleTimingsSeconds"].keys()),
            [
                "tools/ci/test_a.py",
                "tools/ci/test_b.py",
                "tools/ci/test_c.py",
                "tools/opensim/test_d.py",
            ],
        )
        self.assertEqual(doc["moduleTimingsSeconds"]["tools/ci/test_a.py"], 1.2)
        self.assertEqual(doc["moduleTimingsSeconds"]["tools/ci/test_b.py"], 2.0)
        self.assertEqual(doc["moduleTimingsSeconds"]["tools/ci/test_c.py"], 3.5)
        self.assertEqual(doc["moduleTimingsSeconds"]["tools/opensim/test_d.py"], 4.0)
        self.assertEqual(
            list(doc["testCaseTimingsSeconds"].keys()),
            sorted(doc["testCaseTimingsSeconds"].keys()),
        )

    def test_deletions_merge_cleanly(self) -> None:
        base = _make_manifest(
            {"tools/ci/test_a.py": 1.0, "tools/ci/test_b.py": 2.0, "tools/ci/test_c.py": 3.0},
            {
                "tools/ci/test_a.py::test_a.T.test_1": 1.0,
                "tools/ci/test_b.py::test_b.T.test_1": 2.0,
                "tools/ci/test_c.py::test_c.T.test_1": 3.0,
            },
        )
        ours = _make_manifest(
            {"tools/ci/test_b.py": 2.0, "tools/ci/test_c.py": 3.0},
            {
                "tools/ci/test_b.py::test_b.T.test_1": 2.0,
                "tools/ci/test_c.py::test_c.T.test_1": 3.0,
            },
        )
        theirs = _make_manifest(
            {"tools/ci/test_a.py": 1.0, "tools/ci/test_b.py": 2.0},
            {
                "tools/ci/test_a.py::test_a.T.test_1": 1.0,
                "tools/ci/test_b.py::test_b.T.test_1": 2.0,
            },
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        doc = json.loads(merged)
        self.assertEqual(doc["moduleTimingsSeconds"], {"tools/ci/test_b.py": 2.0})
        self.assertEqual(
            doc["testCaseTimingsSeconds"],
            {"tools/ci/test_b.py::test_b.T.test_1": 2.0},
        )

    def test_same_key_conflict_emits_markers_and_keeps_disjoint_keys(self) -> None:
        base = _make_manifest(
            {"tools/ci/test_a.py": 1.0, "tools/ci/test_b.py": 2.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
        )
        ours = _make_manifest(
            {"tools/ci/test_a.py": 1.5, "tools/ci/test_b.py": 2.5},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
        )
        theirs = _make_manifest(
            {"tools/ci/test_a.py": 1.8, "tools/ci/test_b.py": 2.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertEqual(result.returncode, 1)
        self.assertIn(
            '<<<<<<< ours\n    "tools/ci/test_a.py": 1.5,\n=======\n    "tools/ci/test_a.py": 1.8,\n>>>>>>> theirs',
            merged,
        )
        self.assertIn('    "tools/ci/test_b.py": 2.5\n', merged)

    def test_conflicting_provenance_falls_back_to_git_merge_file(self) -> None:
        base = _make_manifest(
            {"tools/ci/test_a.py": 1.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
            provenance={"workflow": "CI", "runId": "100", "commitSha": "a" * 40},
        )
        ours = _make_manifest(
            {"tools/ci/test_a.py": 1.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
            provenance={"workflow": "CI", "runId": "200", "commitSha": "b" * 40},
        )
        theirs = _make_manifest(
            {"tools/ci/test_a.py": 1.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
            provenance={"workflow": "CI", "runId": "300", "commitSha": "c" * 40},
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("<<<<<<< ours", merged)
        self.assertIn(">>>>>>> theirs", merged)

    def test_malformed_json_and_legacy_schema_fall_back_to_git_merge_file(self) -> None:
        base = _make_manifest(
            {"tools/ci/test_a.py": 1.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 1.0},
        )
        ours = "{not valid json\n"
        theirs = _make_manifest(
            {"tools/ci/test_a.py": 2.0},
            {"tools/ci/test_a.py::test_a.T.test_1": 2.0},
        )

        result, merged = self._run_driver(base, ours, theirs)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("<<<<<<< ours", merged)
        self.assertIn(">>>>>>> theirs", merged)

        legacy_ours = json.dumps(
            {
                "schemaVersion": 1,
                "source": "tools/ci/run_helper_tests.py",
                "moduleCount": 1,
                "moduleTimingsSeconds": {"tools/ci/test_a.py": 1.5},
                "testCaseTimingsSeconds": {"tools/ci/test_a.py::test_a.T.test_1": 1.5},
            },
            indent=2,
        ) + "\n"
        result_legacy, merged_legacy = self._run_driver(base, legacy_ours, theirs)
        self.assertNotEqual(result_legacy.returncode, 0)
        self.assertIn("<<<<<<< ours", merged_legacy)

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
            git(
                "config",
                "merge.helper-timings-json.name",
                "Helper test shard timings JSON key-level merge driver",
            )
            git(
                "config",
                "merge.helper-timings-json.driver",
                f"{sys.executable} {MERGE_SCRIPT} %O %A %B %L",
            )

            (repo / ".gitattributes").write_text(
                "tools/ci/helper_test_shard_timings.json merge=helper-timings-json\n",
                encoding="utf-8",
            )
            manifest = repo / "tools/ci/helper_test_shard_timings.json"
            manifest.parent.mkdir(parents=True)
            manifest.write_text(
                _make_manifest(
                    {"tools/ci/test_a.py": 1.0, "tools/ci/test_b.py": 2.0},
                    {
                        "tools/ci/test_a.py::test_a.T.test_1": 1.0,
                        "tools/ci/test_b.py::test_b.T.test_1": 2.0,
                    },
                ),
                encoding="utf-8",
            )
            git("add", ".gitattributes", "tools/ci/helper_test_shard_timings.json")
            git("commit", "-m", "base")

            git("checkout", "-b", "branch-theirs")
            manifest.write_text(
                _make_manifest(
                    {"tools/ci/test_a.py": 1.0, "tools/ci/test_b.py": 2.75},
                    {
                        "tools/ci/test_a.py::test_a.T.test_1": 1.0,
                        "tools/ci/test_b.py::test_b.T.test_1": 2.75,
                    },
                ),
                encoding="utf-8",
            )
            git("commit", "-am", "theirs updates test_b")

            git("checkout", "-")
            manifest.write_text(
                _make_manifest(
                    {"tools/ci/test_a.py": 1.25, "tools/ci/test_b.py": 2.0},
                    {
                        "tools/ci/test_a.py::test_a.T.test_1": 1.25,
                        "tools/ci/test_b.py::test_b.T.test_1": 2.0,
                    },
                ),
                encoding="utf-8",
            )
            git("commit", "-am", "ours updates test_a")

            merge_res = git("merge", "--no-edit", "branch-theirs", check=False)
            self.assertEqual(merge_res.returncode, 0, msg=merge_res.stderr + merge_res.stdout)
            merged_doc = json.loads(manifest.read_text(encoding="utf-8"))
            self.assertEqual(merged_doc["moduleTimingsSeconds"]["tools/ci/test_a.py"], 1.25)
            self.assertEqual(merged_doc["moduleTimingsSeconds"]["tools/ci/test_b.py"], 2.75)


if __name__ == "__main__":
    unittest.main()
