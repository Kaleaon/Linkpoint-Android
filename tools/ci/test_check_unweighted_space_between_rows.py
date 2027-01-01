#!/usr/bin/env python3
"""Unit tests for tools/ci/check_unweighted_space_between_rows.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

import check_unweighted_space_between_rows as checker  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]


class CheckUnweightedSpaceBetweenRowsTests(unittest.TestCase):
    def test_flags_unweighted_two_text_row(self) -> None:
        src = """
        @Composable
        fun Demo() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Label")
                Text("Value")
            }
        }
        """
        findings = checker.scan_kotlin_source(src, "app/src/main/kotlin/Demo.kt")
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].children, ("Text", "Text"))

    def test_flags_conditional_second_text_child(self) -> None:
        src = """
        @Composable
        fun Demo(isDirty: Boolean) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ThemedSectionTitle("Steps")
                if (isDirty) {
                    Text("Unsaved")
                }
            }
        }
        """
        findings = checker.scan_kotlin_source(src, "app/src/main/kotlin/Demo.kt")
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].children, ("ThemedSectionTitle", "Text"))

    def test_allows_weighted_space_between_row(self) -> None:
        src = """
        @Composable
        fun Demo() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Label", modifier = Modifier.weight(1f))
                Text("Value")
            }
        }
        """
        findings = checker.scan_kotlin_source(src, "app/src/main/kotlin/Demo.kt")
        self.assertEqual(findings, [])

    def test_ignores_flow_row_and_themed_flow_action_row(self) -> None:
        src = """
        @Composable
        fun Demo() {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("A")
                Text("B")
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("C")
                Text("D")
            }
        }
        """
        findings = checker.scan_kotlin_source(src, "app/src/main/kotlin/Demo.kt")
        self.assertEqual(findings, [])

    def test_ignores_single_child_and_nested_layout_columns(self) -> None:
        src = """
        @Composable
        fun Demo() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Only one")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column { Text("Left 1"); Text("Left 2") }
                Column { Text("Right 1"); Text("Right 2") }
            }
        }
        """
        findings = checker.scan_kotlin_source(src, "app/src/main/kotlin/Demo.kt")
        self.assertEqual(findings, [])

    def test_ignores_comments_and_strings(self) -> None:
        src = '''
        @Composable
        fun Demo() {
            // Row(horizontalArrangement = Arrangement.SpaceBetween) { Text("a"); Text("b") }
            val sample = """Row(horizontalArrangement = Arrangement.SpaceBetween) { Text("a"); Text("b") }"""
        }
        '''
        findings = checker.scan_kotlin_source(src, "app/src/main/kotlin/Demo.kt")
        self.assertEqual(findings, [])

    def test_scans_synthetic_repo_production_roots_only(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            prod = root / "feature-social" / "src" / "main" / "kotlin" / "Card.kt"
            prod.parent.mkdir(parents=True)
            prod.write_text(
                """
                @Composable
                fun Card() {
                    Row(horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Role")
                        Text("12 members")
                    }
                }
                """,
                encoding="utf-8",
            )
            test_file = root / "feature-social" / "src" / "test" / "kotlin" / "CardTest.kt"
            test_file.parent.mkdir(parents=True)
            test_file.write_text(
                """
                @Composable
                fun TestRow() {
                    Row(horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("A")
                        Text("B")
                    }
                }
                """,
                encoding="utf-8",
            )
            findings, scanned = checker.check_unweighted_space_between_rows(root)
            self.assertEqual(scanned, 1)
            self.assertEqual(len(findings), 1)
            self.assertEqual(findings[0].rel_path, "feature-social/src/main/kotlin/Card.kt")

    def test_live_repository_has_zero_violations(self) -> None:
        findings, scanned = checker.check_unweighted_space_between_rows(REPO_ROOT)
        self.assertGreater(scanned, 0)
        self.assertEqual(
            findings,
            [],
            msg="\n".join(f.format_error() for f in findings),
        )


if __name__ == "__main__":
    unittest.main()
