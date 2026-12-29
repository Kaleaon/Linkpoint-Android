#!/usr/bin/env python3
"""Unit tests for tools/ci/check_test_shard_timings_manifest.py."""

from __future__ import annotations

import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_test_shard_timings_manifest as checker

REPO_ROOT = Path(__file__).resolve().parents[2]


def _write_manifest(repo_root: Path, timings: dict[str, float]) -> Path:
    manifest_path = repo_root / checker.DEFAULT_MANIFEST_REL
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    ordered = {k: timings[k] for k in sorted(timings.keys())}
    doc = {
        "schemaVersion": 1,
        "source": "unit-test",
        "classCount": len(ordered),
        "totalSeconds": round(sum(ordered.values()), 3),
        "classTimingsSeconds": ordered,
    }
    manifest_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
    return manifest_path


def _create_test_files(repo_root: Path, names: list[str]) -> None:
    src_dir = repo_root / checker.DEFAULT_TEST_SRC_REL / "app/linkpoint/viewer"
    src_dir.mkdir(parents=True, exist_ok=True)
    for name in names:
        (src_dir / f"{name}.kt").write_text(f"class {name}\n", encoding="utf-8")


class CheckTestShardTimingsManifestTest(unittest.TestCase):
    def test_repo_manifest_passes_drift_check(self) -> None:
        errors, stats = checker.check_manifest_drift(REPO_ROOT)
        self.assertEqual(errors, [], f"Unexpected manifest drift errors: {errors}")
        self.assertFalse(stats.get("skipped"))
        self.assertEqual(stats.get("stale"), 0)
        self.assertLess(stats.get("unlisted_pct", 100.0), 5.0)

    def test_passes_when_unlisted_below_5_percent_and_zero_stale(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            names = [f"Sample{i}Test" for i in range(25)]
            # Non-*Test.kt helper and *BenchmarkTest.kt must be ignored.
            _create_test_files(root, names + ["TestSupportHelper", "HotPathBenchmarkTest"])
            # Omit 1 of 25 = 4.0% (< 5.0%).
            timings = {f"app/linkpoint/viewer/{name}": 1.0 for name in names[:-1]}
            _write_manifest(root, timings)

            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = checker.main(["--repo-root", str(root)])
            self.assertEqual(rc, 0, stderr.getvalue())
            self.assertIn("[check_test_shard_timings_manifest] OK:", stdout.getvalue())
            self.assertIn("24/25 *Test.kt files covered (4.00% unlisted < 5.00%), 0 stale entries.", stdout.getvalue())

    def test_fails_when_unlisted_reaches_or_exceeds_5_percent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            names = [f"Sample{i}Test" for i in range(20)]
            _create_test_files(root, names)
            # Omit 1 of 20 = 5.0% (must stay strictly below 5.0%).
            timings = {f"app/linkpoint/viewer/{name}": 1.0 for name in names[:-1]}
            _write_manifest(root, timings)

            errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("1/20 (5.00%)", errors[0])
            self.assertIn("must stay below 5.00%", errors[0])
            self.assertEqual(stats.get("unlisted"), 1)

    def test_fails_when_stale_or_non_test_entries_present(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_test_files(root, ["AlphaTest", "SupportHelper"])
            _write_manifest(
                root,
                {
                    "app/linkpoint/viewer/AlphaTest": 1.0,
                    "app/linkpoint/viewer/DeletedTest": 2.0,
                    "app/linkpoint/viewer/SupportHelper": 0.1,
                },
            )

            errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("found 2 stale manifest entries", errors[0])
            self.assertIn("app/linkpoint/viewer/DeletedTest", errors[0])
            self.assertIn("app/linkpoint/viewer/SupportHelper", errors[0])
            self.assertEqual(stats.get("stale"), 2)

    def test_skips_cleanly_when_app_test_dir_absent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(errors, [])
            self.assertTrue(stats.get("skipped"))

    def test_fails_when_manifest_missing_or_schema_invalid(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_test_files(root, ["AlphaTest"])

            errors, _ = checker.check_manifest_drift(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("missing", errors[0])

            manifest_path = root / checker.DEFAULT_MANIFEST_REL
            manifest_path.parent.mkdir(parents=True, exist_ok=True)
            manifest_path.write_text(
                json.dumps(
                    {
                        "schemaVersion": 99,
                        "classCount": 2,
                        "totalSeconds": 99.0,
                        "classTimingsSeconds": {"app/linkpoint/viewer/AlphaTest": -1.0},
                    }
                )
                + "\n",
                encoding="utf-8",
            )
            errors, _ = checker.check_manifest_drift(root)
            joined = "\n".join(errors)
            self.assertIn("unsupported schemaVersion", joined)
            self.assertIn("invalid duration", joined)
            self.assertIn("classCount", joined)
            self.assertIn("totalSeconds", joined)


if __name__ == "__main__":
    unittest.main()
