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

    def test_rejects_roborazzi_entries_and_ignores_roborazzi_sources(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_test_files(root, ["AlphaTest", "PhoneCatalogVisualSnapshotTest"])
            _write_manifest(
                root,
                {
                    "app/linkpoint/viewer/AlphaTest": 1.234,
                    "app/linkpoint/viewer/PhoneCatalogVisualSnapshotTest": 12.345,
                },
            )
            errors, stats = checker.check_manifest_drift(root)
            joined = "\n".join(errors)
            self.assertIn("excluded Roborazzi snapshot", joined)
            self.assertEqual(stats.get("roborazzi"), 1)

            # Removing the Roborazzi entry passes cleanly even though the snapshot test file exists.
            _write_manifest(root, {"app/linkpoint/viewer/AlphaTest": 1.234})
            errors_clean, stats_clean = checker.check_manifest_drift(root)
            self.assertEqual(errors_clean, [])
            self.assertEqual(stats_clean.get("discovered"), 1)

    def test_require_provenance_and_rejects_synthetic_grid_or_flat_fallbacks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            names = [f"Sample{i:02d}Test" for i in range(20)]
            _create_test_files(root, names)

            # Realistic measured JUnit durations (millisecond variance, non-grid) with valid provenance pass.
            measured_timings = {
                f"app/linkpoint/viewer/{name}": round(0.113 + (idx * 0.179) + ((idx % 5) * 0.017), 3)
                for idx, name in enumerate(names)
            }
            manifest_path = root / checker.DEFAULT_MANIFEST_REL
            manifest_path.parent.mkdir(parents=True, exist_ok=True)
            valid_doc = {
                "schemaVersion": 1,
                "source": "ci-main",
                "provenance": {
                    "workflow": "CI",
                    "runId": "52564711599",
                    "commitSha": "a" * 40,
                },
                "classCount": len(measured_timings),
                "totalSeconds": round(sum(measured_timings.values()), 3),
                "classTimingsSeconds": dict(sorted(measured_timings.items())),
            }
            manifest_path.write_text(json.dumps(valid_doc, indent=2) + "\n", encoding="utf-8")
            errors, stats = checker.check_manifest_drift(root, require_provenance=True)
            self.assertEqual(errors, [], f"Unexpected errors for measured manifest: {errors}")
            self.assertTrue(stats.get("has_provenance"))

            # Missing provenance fails when require_provenance=True.
            no_prov = dict(valid_doc)
            no_prov.pop("provenance")
            manifest_path.write_text(json.dumps(no_prov, indent=2) + "\n", encoding="utf-8")
            errors_no_prov, _ = checker.check_manifest_drift(root, require_provenance=True)
            self.assertTrue(any("provenance" in e for e in errors_no_prov), errors_no_prov)

            # Synthetic linear step grid (0.2 + 0.3 * N) fails closed under provenance / reject_synthetic.
            synthetic_timings = {
                f"app/linkpoint/viewer/{name}": round(0.2 + 0.3 * idx, 3)
                for idx, name in enumerate(names)
            }
            synthetic_doc = {
                **valid_doc,
                "totalSeconds": round(sum(synthetic_timings.values()), 3),
                "classTimingsSeconds": dict(sorted(synthetic_timings.items())),
            }
            manifest_path.write_text(json.dumps(synthetic_doc, indent=2) + "\n", encoding="utf-8")
            errors_syn, _ = checker.check_manifest_drift(root, require_provenance=True)
            self.assertTrue(any("synthetic linear step grids" in e for e in errors_syn), errors_syn)

            # Flat fallback dominance (0.5s / 3.0s) also fails closed.
            flat_timings = {
                f"app/linkpoint/viewer/{name}": 3.0 if idx % 2 == 0 else 0.5
                for idx, name in enumerate(names)
            }
            flat_doc = {
                **valid_doc,
                "totalSeconds": round(sum(flat_timings.values()), 3),
                "classTimingsSeconds": dict(sorted(flat_timings.items())),
            }
            manifest_path.write_text(json.dumps(flat_doc, indent=2) + "\n", encoding="utf-8")
            errors_flat, _ = checker.check_manifest_drift(root, reject_synthetic=True)
            self.assertTrue(any("synthetic linear step grids" in e for e in errors_flat), errors_flat)

    def test_cli_require_provenance_and_reject_synthetic_flags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            names = [f"Sample{i:02d}Test" for i in range(20)]
            _create_test_files(root, names)
            measured_timings = {
                f"app/linkpoint/viewer/{name}": round(0.113 + (idx * 0.179) + ((idx % 5) * 0.017), 3)
                for idx, name in enumerate(names)
            }
            manifest_path = root / checker.DEFAULT_MANIFEST_REL
            manifest_path.parent.mkdir(parents=True, exist_ok=True)
            valid_doc = {
                "schemaVersion": 1,
                "source": "app-test-shard-timings-refresh",
                "provenance": {
                    "workflow": "App Test Shard Timings Refresh",
                    "runId": "52900000001",
                    "commitSha": "b" * 40,
                    "shardCount": 4,
                },
                "classCount": len(measured_timings),
                "totalSeconds": round(sum(measured_timings.values()), 3),
                "classTimingsSeconds": dict(sorted(measured_timings.items())),
            }
            manifest_path.write_text(json.dumps(valid_doc, indent=2) + "\n", encoding="utf-8")

            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = checker.main(
                    ["--repo-root", str(root), "--require-provenance", "--reject-synthetic"]
                )
            self.assertEqual(rc, 0, stderr.getvalue())

            synthetic_timings = {
                f"app/linkpoint/viewer/{name}": round(0.2 + 0.3 * idx, 3)
                for idx, name in enumerate(names)
            }
            synthetic_doc = {
                **valid_doc,
                "totalSeconds": round(sum(synthetic_timings.values()), 3),
                "classTimingsSeconds": dict(sorted(synthetic_timings.items())),
            }
            manifest_path.write_text(json.dumps(synthetic_doc, indent=2) + "\n", encoding="utf-8")

            stdout_fail = io.StringIO()
            stderr_fail = io.StringIO()
            with contextlib.redirect_stdout(stdout_fail), contextlib.redirect_stderr(stderr_fail):
                rc_fail = checker.main(
                    ["--repo-root", str(root), "--require-provenance", "--reject-synthetic"]
                )
            self.assertEqual(rc_fail, 1)
            self.assertIn("synthetic linear step grids", stderr_fail.getvalue())


if __name__ == "__main__":
    unittest.main()
