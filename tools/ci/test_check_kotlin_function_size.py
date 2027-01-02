#!/usr/bin/env python3
"""Unit tests for tools/ci/check_kotlin_function_size.py."""

from __future__ import annotations

from contextlib import redirect_stderr, redirect_stdout
import io
from pathlib import Path
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_kotlin_function_size import (  # noqa: E402
    DEFAULT_ALLOWLIST_REL,
    check_kotlin_function_sizes,
    is_glsl_shader_builder_file,
    main,
    scan_kotlin_functions_in_source,
)


def _write_file(root: Path, rel_path: str, content: str) -> Path:
    target = root / rel_path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(content, encoding="utf-8")
    return target


def _make_kotlin_fun_source(
    name: str,
    body_lines: int,
    *,
    annotations: str = "",
    modifiers: str = "",
    extra_before: str = "",
) -> str:
    body = "\n".join(f"    val line{i} = {i}" for i in range(body_lines))
    mod_prefix = f"{modifiers} " if modifiers else ""
    ann_block = f"{annotations}\n" if annotations else ""
    return (
        f"package app.linkpoint.core\n\n"
        f"{extra_before}"
        f"{ann_block}"
        f"{mod_prefix}fun {name}() {{\n"
        f"{body}\n"
        f"}}\n"
    )


class CheckKotlinFunctionSizeTest(unittest.TestCase):
    def test_lexer_ignores_braces_in_strings_and_comments(self) -> None:
        source = '''package app.linkpoint.core

internal fun lexerSafe() {
    val openInString = "{{{{{"
    val closeInRawString = """}}}}}"""
    // }}}} comment brace
    /* }}}} /* nested }}}} */ */
    val charBrace = '}'
    val ok = true
}
'''
        spans = scan_kotlin_functions_in_source(source, "core/src/main/kotlin/LexerSafe.kt")
        self.assertEqual(len(spans), 1)
        self.assertEqual(spans[0].name, "lexerSafe")
        self.assertEqual(spans[0].start_line, 3)
        self.assertEqual(spans[0].end_line, 10)
        self.assertEqual(spans[0].line_count, 8)

    def test_excludes_composable_functions_and_keeps_non_composable_functions(self) -> None:
        source = """package app.linkpoint.viewer.ui

@Composable
@Suppress("LongMethod")
internal fun BigComposable(content: @Composable () -> Unit) {
    val a = 1
    val b = 2
}

internal fun nonComposableHelper(content: @Composable () -> Unit) {
    val x = 1
    val y = 2
}
"""
        spans = scan_kotlin_functions_in_source(source, "app/src/main/kotlin/Mixed.kt")
        self.assertEqual([s.name for s in spans], ["nonComposableHelper"])
        self.assertEqual(spans[0].start_line, 10)
        self.assertEqual(spans[0].end_line, 13)
        self.assertEqual(spans[0].line_count, 4)

    def test_excludes_fun_interface_and_anonymous_functions(self) -> None:
        source = """package app.linkpoint.core

fun interface PacketCallback {
    fun onPacket(id: Int)
}

val anon = fun(x: Int): Int {
    return x + 1
}

val receiverAnon = fun String.(x: Int): Int {
    return length + x
}

fun realHelper(x: Int): Int {
    return x * 2
}
"""
        spans = scan_kotlin_functions_in_source(source, "core/src/main/kotlin/Callback.kt")
        self.assertEqual([s.name for s in spans], ["realHelper"])
        self.assertEqual(spans[0].line_count, 3)

    def test_expression_body_terminates_before_following_suspend_fun(self) -> None:
        source = """package app.linkpoint.core

class Coordinator {
    fun evaluatePreflight(x: Int): Int = computePreflight(
        a = x,
        b = x + 1,
    )

    suspend fun importArchive(): Unit {
        val a = 1
        val b = 2
        val c = 3
    }
}
"""
        spans = scan_kotlin_functions_in_source(source, "core/src/main/kotlin/Coordinator.kt")
        by_name = {s.name: s for s in spans}
        self.assertEqual(set(by_name.keys()), {"evaluatePreflight", "importArchive"})
        self.assertEqual(by_name["evaluatePreflight"].start_line, 4)
        self.assertEqual(by_name["evaluatePreflight"].end_line, 7)
        self.assertEqual(by_name["evaluatePreflight"].line_count, 4)
        self.assertEqual(by_name["importArchive"].start_line, 9)
        self.assertEqual(by_name["importArchive"].end_line, 13)
        self.assertEqual(by_name["importArchive"].line_count, 5)

    def test_excludes_glsl_shader_builder_files_only(self) -> None:
        self.assertTrue(
            is_glsl_shader_builder_file(
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesLitShaders.kt"
            )
        )
        self.assertTrue(
            is_glsl_shader_builder_file(
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesPostBloomShaders.kt"
            )
        )
        self.assertTrue(
            is_glsl_shader_builder_file(
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesGodRaysShader.kt"
            )
        )
        self.assertFalse(
            is_glsl_shader_builder_file(
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRendererDrawItems.kt"
            )
        )
        self.assertFalse(
            is_glsl_shader_builder_file(
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesShaderWarmupPolicy.kt"
            )
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesLitShaders.kt",
                _make_kotlin_fun_source("litFragmentShader", 40),
            )
            _write_file(
                root,
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRendererDrawItems.kt",
                _make_kotlin_fun_source("buildDrawItemsForObject", 25),
            )
            violations, total_files, total_functions, oversized = check_kotlin_function_sizes(
                root, max_lines=20
            )
            self.assertEqual(total_files, 2)
            self.assertEqual(total_functions, 1)
            self.assertEqual(len(violations), 1)
            self.assertIn("buildDrawItemsForObject", violations[0])
            self.assertNotIn("litFragmentShader", violations[0])
            self.assertEqual(
                list(oversized.keys()),
                [
                    "world/src/main/kotlin/app/linkpoint/viewer/world/gles/"
                    "GlesWorldRendererDrawItems.kt::buildDrawItemsForObject"
                ],
            )

    def test_rejects_new_oversized_function_and_ignores_tests(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/test/kotlin/app/linkpoint/core/HugeTest.kt",
                _make_kotlin_fun_source("hugeTestHelper", 50),
            )
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/BigHandler.kt",
                _make_kotlin_fun_source("onMessage", 25, modifiers="internal"),
            )
            violations, total_files, total_functions, oversized = check_kotlin_function_sizes(
                root, max_lines=20
            )
            self.assertEqual(total_files, 1)
            self.assertEqual(total_functions, 1)
            self.assertEqual(len(violations), 1)
            self.assertIn("onMessage", violations[0])
            self.assertIn("exceeds the 20-line non-@Composable ceiling", violations[0])
            self.assertIn(
                "core/src/main/kotlin/app/linkpoint/core/BigHandler.kt::onMessage",
                oversized,
            )

    def test_ratchet_allows_exact_cap_and_fails_on_one_line_growth(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "core/src/main/kotlin/app/linkpoint/core/LegacyHandler.kt"
            _write_file(root, rel, _make_kotlin_fun_source("legacyHandle", 25))
            # 25 body lines + fun header + closing brace = 27 lines
            _write_file(
                root,
                (DEFAULT_ALLOWLIST_REL / "core.txt").as_posix(),
                f"# baseline\n{rel}::legacyHandle 27\n",
            )
            violations, _, _, _ = check_kotlin_function_sizes(root, max_lines=20)
            self.assertEqual(violations, [])

            # Grow by 1 line -> must fail
            _write_file(root, rel, _make_kotlin_fun_source("legacyHandle", 26))
            violations, _, _, _ = check_kotlin_function_sizes(root, max_lines=20)
            self.assertEqual(len(violations), 1)
            self.assertIn(
                "exceeds its ratcheted allowlist cap of 27 lines (+1 lines)",
                violations[0],
            )

    def test_ratchet_flags_shrunk_and_stale_allowlist_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "core/src/main/kotlin/app/linkpoint/core/LegacyHandler.kt"
            _write_file(root, rel, _make_kotlin_fun_source("legacyHandle", 23))
            # Actual is 25 lines, cap is 27 -> tightenable
            _write_file(
                root,
                (DEFAULT_ALLOWLIST_REL / "core.txt").as_posix(),
                f"{rel}::legacyHandle 27\n{rel}::removedHelper 30\n",
            )
            violations, _, _, _ = check_kotlin_function_sizes(root, max_lines=20)
            self.assertEqual(len(violations), 2)
            self.assertTrue(any("can be tightened from 27 to 25" in v for v in violations))
            self.assertTrue(
                any("Stale allowlist entry" in v and "removedHelper" in v for v in violations)
            )

    def test_cli_write_allowlist_and_verify_exit_codes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "world/src/main/kotlin/app/linkpoint/viewer/world/BigSync.kt"
            _write_file(root, rel, _make_kotlin_fun_source("syncBody", 25))

            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = main(["--repo-root", str(root), "--max-lines", "20"])
            self.assertEqual(code, 1)
            self.assertIn("syncBody", err.getvalue())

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
            self.assertTrue((root / DEFAULT_ALLOWLIST_REL / "world.txt").is_file())

    def test_rejects_misplaced_shard_entry_and_cross_shard_duplicate(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel = "core/src/main/kotlin/app/linkpoint/core/LegacyHandler.kt"
            _write_file(root, rel, _make_kotlin_fun_source("legacyHandle", 25))
            _write_file(
                root,
                (DEFAULT_ALLOWLIST_REL / "world.txt").as_posix(),
                f"{rel}::legacyHandle 27\n",
            )
            violations, _, _, _ = check_kotlin_function_sizes(root, max_lines=20)
            self.assertTrue(
                any("belongs to module `core`" in v and "must be placed in `core.txt`" in v for v in violations),
                violations,
            )

            _write_file(
                root,
                (DEFAULT_ALLOWLIST_REL / "core.txt").as_posix(),
                f"{rel}::legacyHandle 27\n",
            )
            violations, _, _, _ = check_kotlin_function_sizes(root, max_lines=20)
            self.assertTrue(
                any("duplicate allowlist entry" in v and "already defined in" in v for v in violations),
                violations,
            )

    def test_write_allowlist_deletes_empty_shard_and_supports_single_file_override(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rel_core = "core/src/main/kotlin/app/linkpoint/core/BigCore.kt"
            rel_world = "world/src/main/kotlin/app/linkpoint/viewer/world/BigWorld.kt"
            _write_file(root, rel_core, _make_kotlin_fun_source("bigCore", 25))
            _write_file(root, rel_world, _make_kotlin_fun_source("bigWorld", 25))

            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(
                    main(["--repo-root", str(root), "--max-lines", "20", "--write-allowlist"]),
                    0,
                )
            self.assertTrue((root / DEFAULT_ALLOWLIST_REL / "core.txt").is_file())
            self.assertTrue((root / DEFAULT_ALLOWLIST_REL / "world.txt").is_file())

            _write_file(root, rel_world, _make_kotlin_fun_source("bigWorld", 5))
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(
                    main(["--repo-root", str(root), "--max-lines", "20", "--write-allowlist"]),
                    0,
                )
            self.assertTrue((root / DEFAULT_ALLOWLIST_REL / "core.txt").is_file())
            self.assertFalse((root / DEFAULT_ALLOWLIST_REL / "world.txt").exists())

            single_file = root / "custom_kotlin_allowlist.txt"
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(
                    main([
                        "--repo-root",
                        str(root),
                        "--max-lines",
                        "20",
                        "--allowlist",
                        str(single_file),
                        "--write-allowlist",
                    ]),
                    0,
                )
            self.assertTrue(single_file.is_file())
            violations, _, _, _ = check_kotlin_function_sizes(
                root, max_lines=20, allowlist_path=single_file
            )
            self.assertEqual(violations, [])


if __name__ == "__main__":
    unittest.main()
