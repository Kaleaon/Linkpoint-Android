#!/usr/bin/env python3
"""Unit tests for tools/ci/canonical_workload_matrix.py."""

from __future__ import annotations

import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

import canonical_workload_matrix as matrix_helper  # noqa: E402


class CanonicalWorkloadMatrixTest(unittest.TestCase):
    def test_default_manifest_emits_six_canonical_tiers_in_order(self) -> None:
        tiers = matrix_helper.load_canonical_workload_tier_ids()
        self.assertEqual(
            tiers,
            [
                "sparse-baseline",
                "dense-pbr",
                "crowded-avatars",
                "teleport-churn",
                "heavy-combined",
                "region-crossing",
            ],
        )

    def test_cli_emits_compact_json_array_for_from_json(self) -> None:
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            rc = matrix_helper.main([])
        self.assertEqual(rc, 0)
        raw = stdout.getvalue().strip()
        self.assertNotIn(" ", raw)
        self.assertEqual(
            json.loads(raw),
            [
                "sparse-baseline",
                "dense-pbr",
                "crowded-avatars",
                "teleport-churn",
                "heavy-combined",
                "region-crossing",
            ],
        )

    def test_cli_extra_and_append_flags_deduplicate_and_preserve_order(self) -> None:
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            rc = matrix_helper.main(["--extra", "all", "--extra", "local", "--append", "none"])
        self.assertEqual(rc, 0)
        parsed = json.loads(stdout.getvalue().strip())
        self.assertEqual(parsed[:2], ["all", "local"])
        self.assertEqual(parsed[-1], "none")
        self.assertIn("heavy-combined", parsed)
        self.assertIn("region-crossing", parsed)

    def test_rejects_duplicate_and_empty_tiers(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            dup_manifest = Path(tmp_dir) / "dup.json"
            dup_manifest.write_text(
                json.dumps({"schemaVersion": 1, "tiers": [{"id": "a"}, {"id": "a"}]}),
                encoding="utf-8",
            )
            with self.assertRaisesRegex(ValueError, "duplicate tier id"):
                matrix_helper.load_canonical_workload_tier_ids(dup_manifest)

            empty_manifest = Path(tmp_dir) / "empty.json"
            empty_manifest.write_text(
                json.dumps({"schemaVersion": 1, "tiers": []}),
                encoding="utf-8",
            )
            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr):
                rc = matrix_helper.main(["--manifest", str(empty_manifest)])
            self.assertEqual(rc, 1)
            self.assertIn("non-empty 'tiers' list", stderr.getvalue())


if __name__ == "__main__":
    unittest.main()
