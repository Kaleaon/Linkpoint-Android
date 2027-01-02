#!/usr/bin/env python3
"""Unit tests for tools/ci/xml_merge_common.py."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from xml_merge_common import (  # noqa: E402
    DEFAULT_MARKER_SIZE,
    fallback_git_merge_file,
    format_conflict,
    merge_keyed_blocks,
    merge_scalar,
    normalize_newlines,
    parse_marker_size,
    read_merge_inputs,
    run_merge_driver_cli,
)


class XmlMergeCommonTest(unittest.TestCase):
    def test_normalize_newlines(self) -> None:
        self.assertEqual(normalize_newlines("a\r\nb\rc\n"), "a\nb\nc\n")
        self.assertEqual(normalize_newlines("plain\n"), "plain\n")

    def test_merge_scalar(self) -> None:
        self.assertEqual(merge_scalar("base", "same", "same"), "same")
        self.assertEqual(merge_scalar(None, "same", "same"), "same")
        self.assertIsNone(merge_scalar(None, "ours", "theirs"))
        self.assertEqual(merge_scalar("base", "base", "theirs"), "theirs")
        self.assertEqual(merge_scalar("base", "ours", "base"), "ours")
        self.assertIsNone(merge_scalar("base", "ours", "theirs"))

    def test_format_conflict_variants_and_custom_marker_size(self) -> None:
        self.assertEqual(
            format_conflict("    <a/>", "    <b/>", 9),
            "<<<<<<<<< ours\n    <a/>\n=========\n    <b/>\n>>>>>>>>> theirs",
        )
        self.assertEqual(
            format_conflict("    <a/>", None, 7),
            "<<<<<<< ours\n    <a/>\n=======\n>>>>>>> theirs",
        )
        self.assertEqual(
            format_conflict(None, "    <b/>", 7),
            "<<<<<<< ours\n=======\n    <b/>\n>>>>>>> theirs",
        )

    def test_merge_keyed_blocks_clean_and_conflicts(self) -> None:
        base = {
            ("b",): "b-base",
            ("c",): "c-base",
            ("d",): "d-base",
            ("e",): "e-base",
            ("f",): "f-base",
        }
        ours = {
            ("a",): "a-ours",
            ("b",): "b-ours",
            ("c",): "c-base",
            ("d",): "d-same",
            ("f",): "f-ours",
        }
        theirs = {
            ("b",): "b-base",
            ("c",): "c-theirs",
            ("d",): "d-same",
            ("f",): "f-theirs",
            ("g",): "g-theirs",
        }

        blocks, has_conflict = merge_keyed_blocks(base, ours, theirs, marker_size=5)
        self.assertTrue(has_conflict)
        self.assertEqual(
            blocks,
            [
                "a-ours",
                "b-ours",
                "c-theirs",
                "d-same",
                "<<<<< ours\nf-ours\n=====\nf-theirs\n>>>>> theirs",
                "g-theirs",
            ],
        )

    def test_merge_keyed_blocks_edit_vs_delete_conflict(self) -> None:
        base = {"k": "base-val"}
        ours = {"k": "ours-val"}
        theirs: dict[str, str] = {}

        blocks, has_conflict = merge_keyed_blocks(base, ours, theirs, marker_size=7)
        self.assertTrue(has_conflict)
        self.assertEqual(blocks, ["<<<<<<< ours\nours-val\n=======\n>>>>>>> theirs"])

    def test_parse_marker_size_clamps_invalid_values(self) -> None:
        self.assertEqual(parse_marker_size(None), DEFAULT_MARKER_SIZE)
        self.assertEqual(parse_marker_size(""), DEFAULT_MARKER_SIZE)
        self.assertEqual(parse_marker_size("abc"), DEFAULT_MARKER_SIZE)
        self.assertEqual(parse_marker_size("0"), DEFAULT_MARKER_SIZE)
        self.assertEqual(parse_marker_size("-3"), DEFAULT_MARKER_SIZE)
        self.assertEqual(parse_marker_size("1"), 1)
        self.assertEqual(parse_marker_size("11"), 11)

    def test_read_merge_inputs_reads_utf8_and_clamps_marker_size(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            base_path = root / "base.xml"
            ours_path = root / "ours.xml"
            theirs_path = root / "theirs.xml"
            base_path.write_text("base", encoding="utf-8")
            ours_path.write_text("ours", encoding="utf-8")
            theirs_path.write_text("theirs", encoding="utf-8")

            marker_size, raw = read_merge_inputs(
                base_path, ours_path, theirs_path, marker_size=0
            )
            self.assertEqual(marker_size, DEFAULT_MARKER_SIZE)
            self.assertEqual(raw, ("base", "ours", "theirs"))

            marker_size, raw = read_merge_inputs(
                base_path, ours_path, theirs_path, marker_size=10
            )
            self.assertEqual(marker_size, 10)
            self.assertEqual(raw, ("base", "ours", "theirs"))

    def test_read_merge_inputs_returns_none_on_missing_or_non_utf8(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            base_path = root / "base.xml"
            ours_path = root / "ours.xml"
            theirs_path = root / "theirs.xml"
            base_path.write_text("base", encoding="utf-8")
            ours_path.write_bytes(b"\xff\xfeinvalid-utf8")
            theirs_path.write_text("theirs", encoding="utf-8")

            marker_size, raw = read_merge_inputs(
                base_path, ours_path, theirs_path, marker_size=-2
            )
            self.assertEqual(marker_size, DEFAULT_MARKER_SIZE)
            self.assertIsNone(raw)

            missing_path = root / "does_not_exist.xml"
            marker_size, raw = read_merge_inputs(
                missing_path, base_path, theirs_path, marker_size=9
            )
            self.assertEqual(marker_size, 9)
            self.assertIsNone(raw)

    def test_fallback_git_merge_file_clean_and_conflict(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            base_path = root / "base.txt"
            ours_path = root / "ours.txt"
            theirs_path = root / "theirs.txt"
            base_path.write_text("line1\n", encoding="utf-8")
            ours_path.write_text("line1-ours\n", encoding="utf-8")
            theirs_path.write_text("line1-theirs\n", encoding="utf-8")

            rc = fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size=8)
            self.assertNotEqual(rc, 0)
            merged = ours_path.read_text(encoding="utf-8")
            self.assertIn("<<<<<<<< ours\nline1-ours\n========\nline1-theirs\n>>>>>>>> theirs\n", merged)

    def test_run_merge_driver_cli_parses_args_and_clamps_marker_size(self) -> None:
        calls: list[tuple[Path, Path, Path, int]] = []

        def fake_merge(
            base: Path,
            ours: Path,
            theirs: Path,
            *,
            marker_size: int = DEFAULT_MARKER_SIZE,
        ) -> int:
            calls.append((base, ours, theirs, marker_size))
            return 0

        rc = run_merge_driver_cli("test driver", fake_merge, ["b.xml", "o.xml", "t.xml"])
        self.assertEqual(rc, 0)
        rc = run_merge_driver_cli("test driver", fake_merge, ["b.xml", "o.xml", "t.xml", "9"])
        self.assertEqual(rc, 0)
        rc = run_merge_driver_cli("test driver", fake_merge, ["b.xml", "o.xml", "t.xml", "bad"])
        self.assertEqual(rc, 0)

        self.assertEqual(
            calls,
            [
                (Path("b.xml"), Path("o.xml"), Path("t.xml"), DEFAULT_MARKER_SIZE),
                (Path("b.xml"), Path("o.xml"), Path("t.xml"), 9),
                (Path("b.xml"), Path("o.xml"), Path("t.xml"), DEFAULT_MARKER_SIZE),
            ],
        )

    def test_drivers_import_xml_merge_common_from_external_working_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for script_name in (
                "merge_strings_xml.py",
                "merge_verification_metadata_xml.py",
                "merge_ratchet_allowlist.py",
                "merge_helper_timings_json.py",
            ):
                script = SCRIPT_DIR / script_name
                result = subprocess.run(
                    [sys.executable, str(script), "--help"],
                    cwd=root,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(
                    result.returncode,
                    0,
                    msg=f"{script_name} --help failed from {root}: {result.stderr}",
                )


if __name__ == "__main__":
    unittest.main()
