"""Unit tests for tools/ci/check_kotlin_file_size.py."""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_kotlin_file_size import (
    ALLOWLIST_REL_PATH,
    check_kotlin_file_sizes,
    format_allowlist,
    parse_allowlist,
)


def _make_kt_file(line_count: int) -> str:
    return "\n".join(f"// line {i + 1}" for i in range(line_count)) + "\n"


class CheckKotlinFileSizeTest(unittest.TestCase):
    def test_rejects_unlisted_oversized_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            src_dir.mkdir(parents=True)
            (src_dir / "BigFile.kt").write_text(_make_kt_file(25), encoding="utf-8")
            allowlist = root / ALLOWLIST_REL_PATH
            allowlist.parent.mkdir(parents=True)
            allowlist.write_text(format_allowlist({}), encoding="utf-8")

            errors, oversized, _ = check_kotlin_file_sizes(root, max_lines=20)
            self.assertEqual(len(oversized), 1)
            self.assertTrue(any("unlisted oversized Kotlin file" in e for e in errors))

    def test_accepts_allowlisted_within_ceiling_and_rejects_growth_or_stale(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/world/gles"
            src_dir.mkdir(parents=True)
            kt_file = src_dir / "LegacyRenderer.kt"
            kt_file.write_text(_make_kt_file(25), encoding="utf-8")
            key = "app/src/main/kotlin/app/linkpoint/viewer/world/gles/LegacyRenderer.kt"

            allowlist = root / ALLOWLIST_REL_PATH
            allowlist.parent.mkdir(parents=True)
            allowlist.write_text(format_allowlist({key: 25}), encoding="utf-8")

            errors, _, _ = check_kotlin_file_sizes(root, max_lines=20)
            self.assertEqual(errors, [])

            # Shrinking below ceiling (still > max_lines) passes
            kt_file.write_text(_make_kt_file(22), encoding="utf-8")
            errors, _, _ = check_kotlin_file_sizes(root, max_lines=20)
            self.assertEqual(errors, [])

            # Growing above ceiling fails
            kt_file.write_text(_make_kt_file(26), encoding="utf-8")
            errors, _, _ = check_kotlin_file_sizes(root, max_lines=20)
            self.assertTrue(any("grew to 26 lines" in e for e in errors))

            # Shrinking to <= threshold makes allowlist entry stale
            kt_file.write_text(_make_kt_file(20), encoding="utf-8")
            errors, _, _ = check_kotlin_file_sizes(root, max_lines=20)
            self.assertTrue(any("stale allowlist entry" in e for e in errors))

    def test_scans_core_and_wear_source_roots(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            core_dir = root / "core/src/main/kotlin/app/linkpoint/core"
            wear_dir = root / "wear/src/main/kotlin/app/linkpoint/wear"
            core_dir.mkdir(parents=True)
            wear_dir.mkdir(parents=True)
            (core_dir / "CoreHotspot.kt").write_text(_make_kt_file(30), encoding="utf-8")
            (wear_dir / "WearHotspot.kt").write_text(_make_kt_file(25), encoding="utf-8")
            allowlist = root / ALLOWLIST_REL_PATH
            allowlist.parent.mkdir(parents=True)
            allowlist.write_text(format_allowlist({}), encoding="utf-8")

            errors, oversized, _ = check_kotlin_file_sizes(root, max_lines=20)
            self.assertIn("core/src/main/kotlin/app/linkpoint/core/CoreHotspot.kt", oversized)
            self.assertIn("wear/src/main/kotlin/app/linkpoint/wear/WearHotspot.kt", oversized)
            self.assertEqual(len(errors), 2)

    def test_rejects_unsorted_or_malformed_allowlist(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            allowlist = Path(tmp) / "allowlist.txt"
            allowlist.write_text(
                "app/src/main/kotlin/Z.kt 100\napp/src/main/kotlin/A.kt 100\n",
                encoding="utf-8",
            )
            _, errors = parse_allowlist(allowlist)
            self.assertTrue(any("sorted alphabetically" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
