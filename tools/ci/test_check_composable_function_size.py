#!/usr/bin/env python3
"""Unit tests for tools/ci/check_composable_function_size.py."""

from __future__ import annotations

from contextlib import redirect_stderr, redirect_stdout
import io
from pathlib import Path
import tempfile
import unittest

from check_composable_function_size import (
    DEFAULT_ALLOWLIST_REL,
    check_composable_function_sizes,
    main,
    scan_composable_functions_in_source,
)


def _write_file(root: Path, rel_path: str, content: str) -> Path:
    target = root / rel_path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(content, encoding="utf-8")
    return target


def _make_composable_source(
    name: str,
    body_lines: int,
    *,
    prefix_annotations: str = "",
    modifiers: str = "",
    extra_before: str = "",
) -> str:
    body = "\n".join(f"    val line{i} = {i}" for i in range(body_lines))
    mod_prefix = f"{modifiers} " if modifiers else ""
    ann_block = f"{prefix_annotations}\n" if prefix_annotations else ""
    return (
        f"package app.linkpoint.viewer.ui\n\n"
        f"{extra_before}"
        f"@Composable\n"
        f"{ann_block}"
        f"{mod_prefix}fun {name}() {{\n"
        f"{body}\n"
        f"}}\n"
    )


class CheckComposableFunctionSizeTest(unittest.TestCase):
    def test_lexer_ignores_braces_in_strings_and_comments(self) -> None:
        source = '''package app.linkpoint.viewer.ui

@Composable
fun LexerSafe() {
    val openInString = "{{{{{"
    val closeInRawString = """}}}}}"""
    // }}}} comment brace
    /* }}}} /* nested }}}} */ */
    val charBrace = '}'
    val ok = true
}
'''
        spans = scan_composable_functions_in_source(source, "app/src/main/kotlin/LexerSafe.kt")
        self.assertEqual(len(spans), 1)
        self.assertEqual(spans[0].name, "LexerSafe")
        self.assertEqual(spans[0].start_line, 4)
        self.assertEqual(spans[0].end_line, 11)
        self.assertEqual(spans[0].line_count, 8)

    def test_handles_multiple_annotations_and_ignores_composable_lambda_params(self) -> None:
        source = """package app.linkpoint.viewer.ui

fun NonComposableHelper(content: @Composable () -> Unit) {
    val x = 1
}

@Composable
@Suppress("MagicNumber", "LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
internal fun AnnotatedScreen(
    content: @Composable () -> Unit,
) {
    val a = 1
    val b = 2
}
"""
        spans = scan_composable_functions_in_source(source, "app/src/main/kotlin/Annotated.kt")
        self.assertEqual(len(spans), 1)
        self.assertEqual(spans[0].name, "AnnotatedScreen")
        self.assertEqual(spans[0].start_line, 10)
        self.assertEqual(spans[0].end_line, 15)

    def test_handles_generic_and_receiver_composables(self) -> None:
        source = """package app.linkpoint.viewer.ui

@Composable
private fun <T> BoxScope.OverlayChip(value: T) {
    val x = value
}
"""
        spans = scan_composable_functions_in_source(source, "app/src/main/kotlin/Chip.kt")
        self.assertEqual(len(spans), 1)
        self.assertEqual(spans[0].name, "OverlayChip")
        self.assertEqual(spans[0].line_count, 3)

    def test_passes_when_all_composables_within_ceiling(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/SmallScreen.kt",
                _make_composable_source("SmallScreen", 10),
            )
            violations, total_files, total_composables, oversized = check_composable_function_sizes(
                root, max_lines=20
            )
            self.assertEqual(violations, [])
            self.assertEqual(total_files, 1)
            self.assertEqual(total_composables, 1)
            self.assertEqual(oversized, {})

    def test_rejects_new_oversized_composable_and_ignores_tests(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "app/src/test/kotlin/app/linkpoint/viewer/ui/HugeTest.kt",
                _make_composable_source("HugeTestHelper", 50),
            )
            _write_file(
                root,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/BigScreen.kt",
                _make_composable_source("BigScreen", 25),
            )
            violations, total_files, total_composables, oversized = check_composable_function_sizes(
                root, max_lines=20
            )
            self.assertEqual(total_files, 1)
            self.assertEqual(total_composables, 1)
            self.assertEqual(len(violations), 1)
            self.assertIn("BigScreen", violations[0])
            self.assertIn("exceeds the 20-line @Composable ceiling", violations[0])
            self.assertIn(
                "app/src/main/kotlin/app/linkpoint/viewer/ui/BigScreen.kt::BigScreen",
                oversized,
            )

    def test_ratchet_allows_exact_cap_and_fails_on_one_line_growth(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/LegacyScreen.kt"
            _write_file(root, rel, _make_composable_source("LegacyScreen", 25))
            # 25 body lines + fun header + closing brace = 27 lines
            _write_file(
                root,
                DEFAULT_ALLOWLIST_REL.as_posix(),
                f"# baseline\n{rel}::LegacyScreen 27\n",
            )
            violations, _, _, _ = check_composable_function_sizes(root, max_lines=20)
            self.assertEqual(violations, [])

            # Grow by 1 line -> must fail
            _write_file(root, rel, _make_composable_source("LegacyScreen", 26))
            violations, _, _, _ = check_composable_function_sizes(root, max_lines=20)
            self.assertEqual(len(violations), 1)
            self.assertIn("exceeds its ratcheted allowlist cap of 27 lines (+1 lines)", violations[0])

    def test_ratchet_flags_shrunk_and_stale_allowlist_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/LegacyScreen.kt"
            _write_file(root, rel, _make_composable_source("LegacyScreen", 23))
            # Actual is 25 lines, cap is 27 -> tightenable
            _write_file(
                root,
                DEFAULT_ALLOWLIST_REL.as_posix(),
                f"{rel}::LegacyScreen 27\n{rel}::RemovedScreen 30\n",
            )
            violations, _, _, _ = check_composable_function_sizes(root, max_lines=20)
            self.assertEqual(len(violations), 2)
            self.assertTrue(any("can be tightened from 27 to 25" in v for v in violations))
            self.assertTrue(any("Stale allowlist entry" in v and "RemovedScreen" in v for v in violations))

    def test_cli_write_allowlist_and_verify_exit_codes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BigDialog.kt"
            _write_file(root, rel, _make_composable_source("BigDialog", 25))

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "20"])
            self.assertEqual(code, 1)
            self.assertIn("BigDialog", err.getvalue())

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "20", "--write-allowlist"])
            self.assertEqual(code, 0)
            self.assertIn("Wrote 1 ratcheted", out.getvalue())

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "20"])
            self.assertEqual(code, 0)
            self.assertIn("OK:", out.getvalue())
            self.assertEqual(err.getvalue(), "")


if __name__ == "__main__":
    unittest.main()
