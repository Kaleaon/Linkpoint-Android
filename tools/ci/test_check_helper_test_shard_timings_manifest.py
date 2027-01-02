#!/usr/bin/env python3
"""Unit tests for tools/ci/check_helper_test_shard_timings_manifest.py."""

from __future__ import annotations

import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_helper_test_shard_timings_manifest as checker  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]


def _create_helper_module(repo_root: Path, rel_path: str, test_names: list[str]) -> None:
    file_path = repo_root / rel_path
    file_path.parent.mkdir(parents=True, exist_ok=True)
    lines = [
        "import unittest",
        "",
        "class SampleTest(unittest.TestCase):",
    ]
    for name in test_names:
        lines.append(f"    def {name}(self) -> None:")
        lines.append("        self.assertTrue(True)")
    file_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def _write_manifest(
    repo_root: Path,
    *,
    module_timings: dict[str, float],
    case_timings: dict[str, float],
    provenance: dict[str, object] | None = None,
) -> Path:
    manifest_path = repo_root / checker.DEFAULT_MANIFEST_REL
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    ordered_mods = {k: module_timings[k] for k in sorted(module_timings)}
    ordered_cases = {k: case_timings[k] for k in sorted(case_timings)}
    doc: dict[str, object] = {
        "schemaVersion": checker.TIMINGS_MANIFEST_SCHEMA_VERSION,
        "source": "tools/ci/run_helper_tests.py",
    }
    if provenance is not None:
        doc["provenance"] = provenance
    doc.update(
        {
            "moduleTimingsSeconds": ordered_mods,
            "testCaseTimingsSeconds": ordered_cases,
        }
    )
    manifest_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
    return manifest_path


class CheckHelperTestShardTimingsManifestTest(unittest.TestCase):
    def test_repo_manifest_passes_drift_check_with_zero_drift(self) -> None:
        errors, stats = checker.check_manifest_drift(REPO_ROOT)
        self.assertEqual(errors, [], f"Unexpected helper manifest drift errors: {errors}")
        self.assertFalse(stats.get("skipped"))
        self.assertEqual(stats.get("stale_modules"), 0)
        self.assertEqual(stats.get("stale_cases"), 0)
        self.assertLess(stats.get("unlisted_modules_pct", 100.0), 5.0)
        self.assertLess(stats.get("unlisted_cases_pct", 100.0), 5.0)

    def test_passes_when_unlisted_below_5_percent_and_zero_stale(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            module_timings: dict[str, float] = {}
            case_timings: dict[str, float] = {}
            for idx in range(25):
                rel = f"tools/ci/test_mod_{idx:02d}.py"
                _create_helper_module(root, rel, ["test_one"])
                if idx < 24:
                    # Omit 1/25 = 4.0% (< 5.0%).
                    module_timings[rel] = 0.5
                    case_timings[f"{rel}::test_mod_{idx:02d}.SampleTest.test_one"] = 0.5
            _write_manifest(root, module_timings=module_timings, case_timings=case_timings)

            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = checker.main(["--repo-root", str(root)])
            self.assertEqual(rc, 0, stderr.getvalue())
            self.assertIn("[check_helper_test_shard_timings_manifest] OK:", stdout.getvalue())
            self.assertIn("24/25 modules (4.00% unlisted < 5.00%)", stdout.getvalue())
            self.assertIn("24/25 test cases (4.00% unlisted < 5.00%)", stdout.getvalue())

    def test_fails_when_unlisted_modules_or_cases_reach_5_percent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            module_timings: dict[str, float] = {}
            case_timings: dict[str, float] = {}
            for idx in range(20):
                rel = f"tools/ci/test_mod_{idx:02d}.py"
                _create_helper_module(root, rel, ["test_one"])
                if idx < 19:
                    # Omit 1/20 = 5.0% (must stay strictly below 5.0%).
                    module_timings[rel] = 0.5
                    case_timings[f"{rel}::test_mod_{idx:02d}.SampleTest.test_one"] = 0.5
            _write_manifest(root, module_timings=module_timings, case_timings=case_timings)

            errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(len(errors), 2)
            self.assertTrue(any("helper test modules are unlisted" in e for e in errors))
            self.assertTrue(any("helper test cases are unlisted" in e for e in errors))
            self.assertEqual(stats.get("unlisted_modules"), 1)
            self.assertEqual(stats.get("unlisted_cases"), 1)

    def test_fails_when_stale_modules_or_cases_present(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "tools/ci/test_alpha.py"
            _create_helper_module(root, rel, ["test_kept"])
            _write_manifest(
                root,
                module_timings={
                    rel: 0.4,
                    "tools/ci/test_deleted.py": 0.9,
                },
                case_timings={
                    f"{rel}::test_alpha.SampleTest.test_kept": 0.4,
                    f"{rel}::test_alpha.SampleTest.test_removed": 0.2,
                },
            )

            errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(len(errors), 2)
            self.assertTrue(any("stale module entry" in e and "test_deleted.py" in e for e in errors))
            self.assertTrue(any("stale test case entry" in e and "test_removed" in e for e in errors))
            self.assertEqual(stats.get("stale_modules"), 1)
            self.assertEqual(stats.get("stale_cases"), 1)

    def test_skips_cleanly_when_suite_dirs_absent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(errors, [])
            self.assertTrue(stats.get("skipped"))

    def test_validates_schema_sorting_counts_totals_and_duplicate_keys(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_helper_module(root, "tools/ci/test_a.py", ["test_1"])
            _create_helper_module(root, "tools/ci/test_b.py", ["test_1"])

            manifest_path = root / checker.DEFAULT_MANIFEST_REL
            manifest_path.parent.mkdir(parents=True, exist_ok=True)
            manifest_path.write_text(
                '{"schemaVersion": 2, "schemaVersion": 2}\n',
                encoding="utf-8",
            )
            errors, _ = checker.check_manifest_drift(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("Duplicate JSON key", errors[0])

            bad_doc = {
                "schemaVersion": 1,
                "source": "tools/ci/run_helper_tests.py",
                "moduleCount": 2,
                "testCaseCount": 2,
                "totalModuleSeconds": 1.0,
                "totalTestCaseSeconds": 2.0,
                "moduleTimingsSeconds": {
                    "tools/ci/test_b.py": 1.0,
                    "tools/ci/test_a.py": -0.5,
                },
                "testCaseTimingsSeconds": {
                    "tools/ci/test_b.py::test_b.SampleTest.test_1": 1.0,
                    "tools/ci/test_a.py::test_a.SampleTest.test_1": 1.0,
                },
            }
            manifest_path.write_text(json.dumps(bad_doc, indent=2) + "\n", encoding="utf-8")
            errors, _ = checker.check_manifest_drift(root)
            joined = "\n".join(errors)
            self.assertIn("unsupported schemaVersion", joined)
            self.assertIn("'moduleTimingsSeconds' keys must be sorted alphabetically", joined)
            self.assertIn("'testCaseTimingsSeconds' keys must be sorted alphabetically", joined)
            self.assertIn("invalid duration -0.5", joined)
            self.assertIn("unexpected legacy aggregate field 'moduleCount'", joined)
            self.assertIn("unexpected legacy aggregate field 'testCaseCount'", joined)
            self.assertIn("unexpected legacy aggregate field 'totalModuleSeconds'", joined)
            self.assertIn("unexpected legacy aggregate field 'totalTestCaseSeconds'", joined)

            # Valid v2 manifest computes counts and totals dynamically.
            _write_manifest(
                root,
                module_timings={"tools/ci/test_a.py": 1.25, "tools/ci/test_b.py": 2.5},
                case_timings={
                    "tools/ci/test_a.py::test_a.SampleTest.test_1": 1.25,
                    "tools/ci/test_b.py::test_b.SampleTest.test_1": 2.5,
                },
            )
            ok_errors, stats = checker.check_manifest_drift(root)
            self.assertEqual(ok_errors, [])
            self.assertEqual(stats.get("module_count"), 2)
            self.assertEqual(stats.get("test_case_count"), 2)
            self.assertAlmostEqual(float(stats.get("total_module_seconds", 0.0)), 3.75, places=4)
            self.assertAlmostEqual(float(stats.get("total_test_case_seconds", 0.0)), 3.75, places=4)

    def test_provenance_validation_optional_and_strict(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "tools/ci/test_alpha.py"
            _create_helper_module(root, rel, ["test_one"])
            _write_manifest(
                root,
                module_timings={rel: 0.4},
                case_timings={f"{rel}::test_alpha.SampleTest.test_one": 0.4},
            )

            # Without provenance: passes normally, fails under --require-provenance.
            errors, _ = checker.check_manifest_drift(root, require_provenance=False)
            self.assertEqual(errors, [])
            errors_strict, _ = checker.check_manifest_drift(root, require_provenance=True)
            self.assertEqual(len(errors_strict), 1)
            self.assertIn("provenance", errors_strict[0])

            # Partial/invalid provenance fails even when require_provenance=False.
            _write_manifest(
                root,
                module_timings={rel: 0.4},
                case_timings={f"{rel}::test_alpha.SampleTest.test_one": 0.4},
                provenance={"workflow": "CI", "runId": "not-a-number", "commitSha": "short"},
            )
            errors_bad_prov, _ = checker.check_manifest_drift(root, require_provenance=False)
            joined = "\n".join(errors_bad_prov)
            self.assertIn("provenance.runId", joined)
            self.assertIn("provenance.commitSha", joined)

            # Valid provenance passes under --require-provenance.
            _write_manifest(
                root,
                module_timings={rel: 0.4},
                case_timings={f"{rel}::test_alpha.SampleTest.test_one": 0.4},
                provenance={
                    "workflow": "CI",
                    "runId": "52900012345",
                    "commitSha": "a" * 40,
                    "shardCount": 4,
                },
            )
            errors_valid, stats_valid = checker.check_manifest_drift(root, require_provenance=True)
            self.assertEqual(errors_valid, [])
            self.assertTrue(stats_valid.get("has_provenance"))


if __name__ == "__main__":
    unittest.main()
