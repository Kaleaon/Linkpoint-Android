#!/usr/bin/env python3
"""Unit tests for tools/ci/check_kotlin_file_size.py."""

from __future__ import annotations

import io
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

from check_kotlin_file_size import (
    DEFAULT_TEST_ALLOWLIST_REL,
    check_kotlin_file_sizes,
    main,
    write_test_allowlist,
)


def _write_kt(root: Path, rel_path: str, line_count: int) -> None:
    target = root / rel_path
    target.parent.mkdir(parents=True, exist_ok=True)
    body = "\n".join(f"// line {i}" for i in range(1, line_count + 1)) + "\n"
    target.write_text(body, encoding="utf-8")


class CheckKotlinFileSizeTest(unittest.TestCase):
    def test_passes_when_all_files_within_ceiling(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_kt(root, "core/src/main/kotlin/app/linkpoint/core/model/Models.kt", 120)
            _write_kt(root, "world/src/main/kotlin/app/linkpoint/viewer/world/AtCeiling.kt", 200)
            _write_kt(root, "core/src/test/kotlin/app/linkpoint/core/SmallTest.kt", 180)

            violations, total_files = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(violations, [])
            self.assertEqual(total_files, 3)

    def test_rejects_oversized_main_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_kt(root, "core/src/main/kotlin/app/linkpoint/core/model/NewBig.kt", 205)

            violations, total_files = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(total_files, 1)
            self.assertEqual(len(violations), 1)
            self.assertIn("NewBig.kt", violations[0])
            self.assertIn("exceeds the 200-line ceiling", violations[0])

    def test_rejects_unlisted_oversized_test_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_kt(root, "core/src/test/kotlin/app/linkpoint/core/HugeTest.kt", 500)

            violations, total_files = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(total_files, 1)
            self.assertEqual(len(violations), 1)
            self.assertIn("HugeTest.kt", violations[0])
            self.assertIn("exceeds the 200-line ceiling for test files", violations[0])

    def test_ratchet_allowlist_permits_legacy_ceiling_and_blocks_growth_and_stale_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            legacy_rel = "app/src/test/kotlin/app/linkpoint/viewer/LegacyBigTest.kt"
            _write_kt(root, legacy_rel, 350)
            allowlist_path = root / DEFAULT_TEST_ALLOWLIST_REL
            write_test_allowlist(allowlist_path, {legacy_rel: 350})

            # Within recorded ceiling passes
            violations, total_files = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(violations, [])
            self.assertEqual(total_files, 1)

            # Growing by 1 line fails
            _write_kt(root, legacy_rel, 351)
            violations, _ = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(len(violations), 1)
            self.assertIn("exceeds its ratcheted ceiling of 350 lines", violations[0])

            # Shrinking below ceiling without pruning allowlist fails as stale
            _write_kt(root, legacy_rel, 150)
            violations, _ = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(len(violations), 1)
            self.assertIn("stale entry", violations[0])

            # Deleting without pruning allowlist fails as stale
            (root / legacy_rel).unlink()
            violations, _ = check_kotlin_file_sizes(root, max_lines=200)
            self.assertEqual(len(violations), 1)
            self.assertIn("stale entry", violations[0])

    def test_write_test_allowlist_cli_flag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            legacy_rel = "app/src/test/kotlin/app/linkpoint/viewer/LegacyBigTest.kt"
            _write_kt(root, legacy_rel, 260)
            _write_kt(root, "app/src/test/kotlin/app/linkpoint/viewer/SmallTest.kt", 100)

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "200", "--write-test-allowlist"])
            self.assertEqual(code, 0)
            self.assertIn("Wrote 1 legacy oversized test file(s)", out.getvalue())

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "200"])
            self.assertEqual(code, 0)
            self.assertIn("1 legacy oversized test file(s) ratcheted", out.getvalue())

    def test_cli_exit_codes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_kt(root, "app/src/main/kotlin/app/linkpoint/viewer/Small.kt", 50)

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "200"])
            self.assertEqual(code, 0)
            self.assertIn("OK:", out.getvalue())
            self.assertEqual(err.getvalue(), "")

            _write_kt(root, "app/src/main/kotlin/app/linkpoint/viewer/Big.kt", 240)
            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "200"])
            self.assertEqual(code, 1)
            self.assertIn("Big.kt", err.getvalue())
            self.assertIn("exceeds the 200-line ceiling", err.getvalue())


if __name__ == "__main__":
    unittest.main()
