#!/usr/bin/env python3
"""Unit tests for tools/ci/kotlin_lexing_helpers.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    COMPOSABLE_FUN_HEADER_RE,
    KOTLIN_TOKEN_RE,
    PACKAGE_DECL_RE,
    extract_class_body_after,
    discover_compose_stability_config_files,
    extract_class_body_span,
    find_top_level_colon,
    is_package_level_wildcard,
    load_compose_stability_config,
    load_compose_stability_configs,
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_braces,
    skip_balanced_parens,
    skip_fun_declaration,
    split_top_level_commas,
    strip_class_body_noise,
    strip_kotlin_comments,
    strip_kotlin_comments_and_strings,
    strip_kotlin_comments_preserving_strings,
    strip_top_level_default_value,
)


class MaskKotlinStringsAndCommentsTest(unittest.TestCase):
    def test_masks_line_and_multiline_block_comments_preserving_newlines_and_lengths(self) -> None:
        source = (
            "val a = 1 // line comment with \"quotes\"\n"
            "/* block\n"
            "   comment */\n"
            "val b = 2\n"
        )
        masked = mask_kotlin_strings_and_comments_fast(source)
        self.assertEqual(len(masked), len(source))
        self.assertEqual(masked.count("\n"), source.count("\n"))
        self.assertIn("val a = 1", masked)
        self.assertIn("val b = 2", masked)
        self.assertNotIn("line comment", masked)
        self.assertNotIn("block", masked)
        self.assertEqual(masked.index("val b = 2"), source.index("val b = 2"))

    def test_masks_double_quoted_escaped_char_and_raw_strings(self) -> None:
        source = (
            'val s = "hello \\"world\\" // not comment"\n'
            "val c = '\\''\n"
            'val raw = """line1\n'
            'line2 /* not comment */"""\n'
            "val tail = 42\n"
        )
        masked = mask_kotlin_strings_and_comments_fast(source)
        self.assertEqual(len(masked), len(source))
        self.assertEqual(masked.count("\n"), source.count("\n"))
        self.assertNotIn("hello", masked)
        self.assertNotIn("line1", masked)
        self.assertNotIn("line2", masked)
        self.assertEqual(masked.index("val tail = 42"), source.index("val tail = 42"))

    def test_kotlin_token_re_matches_all_five_token_kinds(self) -> None:
        sample = '"""raw""" "str" \'a\' // line\n/* block */'
        tokens = KOTLIN_TOKEN_RE.findall(sample)
        self.assertEqual(tokens, ['"""raw"""', '"str"', "'a'", "// line", "/* block */"])


class StripKotlinCommentsTest(unittest.TestCase):
    def test_nested_block_comments_and_token_separation(self) -> None:
        source = (
            "val a/* outer /* inner */ still comment */= 1\n"
            "val b = /* multi\n"
            "  /* nested\n"
            "     comment */\n"
            "  end */ 2\n"
        )
        stripped = strip_kotlin_comments(source)
        self.assertEqual(stripped.count("\n"), source.count("\n"))
        self.assertIn("val a = 1", stripped)
        self.assertNotIn("outer", stripped)
        self.assertNotIn("inner", stripped)
        self.assertNotIn("still comment", stripped)
        self.assertNotIn("nested", stripped)
        self.assertIn("val b = ", stripped)
        self.assertIn(" 2\n", stripped)

    def test_single_quoted_char_and_groovy_literals_with_escapes(self) -> None:
        source = (
            "val quote = '\\'' // trailing comment\n"
            "val slash = '/' /* block */\n"
            "val groovy = '/* not a comment */ // also not'\n"
            "val escaped = 'a\\'// still literal'\n"
        )
        stripped = strip_kotlin_comments(source)
        self.assertEqual(stripped.count("\n"), source.count("\n"))
        self.assertIn("val quote = '\\''", stripped)
        self.assertNotIn("trailing comment", stripped)
        self.assertIn("val slash = '/'", stripped)
        self.assertNotIn("block", stripped)
        self.assertIn("'/* not a comment */ // also not'", stripped)
        self.assertIn("'a\\'// still literal'", stripped)

    def test_double_quoted_escaped_quotes_and_raw_strings_with_extra_trailing_quotes(self) -> None:
        source = (
            'val escaped = "hello \\"/* not comment */\\" // still string"\n'
            'val raw = """contains /* nested */ and trailing quote"""" // real comment\n'
            'val emptyRaw = """""" // empty raw\n'
            "val after = 42\n"
        )
        stripped = strip_kotlin_comments(source)
        self.assertEqual(stripped.count("\n"), source.count("\n"))
        self.assertIn('"hello \\"/* not comment */\\" // still string"', stripped)
        self.assertIn('"""contains /* nested */ and trailing quote""""', stripped)
        self.assertIn('""""""', stripped)
        self.assertNotIn("real comment", stripped)
        self.assertNotIn("empty raw", stripped)
        self.assertIn("val after = 42", stripped)

    def test_preserve_offsets_and_lru_cached_preserving_strings(self) -> None:
        source = (
            'val a = "/* keep */" // line comment\n'
            "val c = '\\'' /* outer /* inner */\n"
            "   still nested */\n"
            'val raw = """foo""""\n'
            "val tail = 99\n"
        )
        for result in (
            strip_kotlin_comments(source, preserve_offsets=True),
            strip_kotlin_comments_preserving_strings(source),
        ):
            self.assertEqual(len(result), len(source))
            self.assertEqual(result.count("\n"), source.count("\n"))
            self.assertIn('"/* keep */"', result)
            self.assertIn("'\\''", result)
            self.assertIn('"""foo""""', result)
            self.assertNotIn("line comment", result)
            self.assertNotIn("inner", result)
            self.assertNotIn("still nested", result)
            self.assertEqual(result.index("val tail = 99"), source.index("val tail = 99"))
        self.assertTrue(hasattr(strip_kotlin_comments_preserving_strings, "cache_info"))

    def test_strip_kotlin_comments_and_strings_masks_literals_and_comments(self) -> None:
        source = (
            'val s = "CountDownLatch(1).await() \\"escaped\\"" // comment\n'
            "val c = '\\'' /* outer /* inner */ */\n"
            'val raw = """line1\n'
            'CountDownLatch(1).await()""""\n'
            "val real = CountDownLatch(1)\n"
        )
        masked = strip_kotlin_comments_and_strings(source)
        self.assertEqual(masked.count("\n"), source.count("\n"))
        self.assertNotIn("CountDownLatch(1).await()", masked)
        self.assertNotIn("escaped", masked)
        self.assertNotIn("comment", masked)
        self.assertNotIn("inner", masked)
        self.assertNotIn("line1", masked)
        self.assertIn("val real = CountDownLatch(1)", masked)

        masked_offsets = strip_kotlin_comments_and_strings(source, preserve_offsets=True)
        self.assertEqual(len(masked_offsets), len(source))
        self.assertEqual(masked_offsets.count("\n"), source.count("\n"))
        self.assertEqual(
            masked_offsets.index("val real = CountDownLatch(1)"),
            source.index("val real = CountDownLatch(1)"),
        )


class BalancedDelimiterScanningTest(unittest.TestCase):
    def test_skip_balanced_parens_handles_nesting_and_unclosed(self) -> None:
        text = "foo(a, bar(b, (c)), d) + 1"
        open_idx = text.index("(")
        end_idx = skip_balanced_parens(text, open_idx)
        self.assertEqual(text[open_idx:end_idx], "(a, bar(b, (c)), d)")
        self.assertEqual(skip_balanced_parens("foo(a, bar(b)", 3), -1)

    def test_skip_balanced_braces_handles_nesting_and_unclosed(self) -> None:
        text = "class A { fun f() { if (x) { y() } } } trailing"
        open_idx = text.index("{")
        end_idx = skip_balanced_braces(text, open_idx)
        self.assertEqual(text[open_idx:end_idx], "{ fun f() { if (x) { y() } } }")
        self.assertEqual(skip_balanced_braces("class A { fun f() {", 8), -1)


class TopLevelParameterParsingTest(unittest.TestCase):
    def test_split_top_level_commas_ignores_nested_delimiters(self) -> None:
        params = (
            "map: Map<String, List<Int>> = emptyMap(), "
            "onClick: (Int, String) -> Unit = { a, b -> }, "
            "arr: Array<Pair<Int, Int>>"
        )
        segments = split_top_level_commas(params)
        self.assertEqual(len(segments), 3)
        self.assertEqual(segments[0][0], 0)
        self.assertIn("Map<String, List<Int>>", segments[0][1])
        self.assertIn("(Int, String) -> Unit", segments[1][1])
        self.assertIn("Array<Pair<Int, Int>>", segments[2][1])
        for offset, seg in segments:
            self.assertEqual(params[offset : offset + len(seg)], seg)

    def test_strip_top_level_default_value_preserves_nested_equals(self) -> None:
        decl = 'callback: (x: Int) -> Boolean = { x -> x == 1 }'
        stripped = strip_top_level_default_value(decl)
        self.assertEqual(stripped.strip(), "callback: (x: Int) -> Boolean")
        no_default = "value: List<String>"
        self.assertEqual(strip_top_level_default_value(no_default), no_default)

    def test_find_top_level_colon_skips_nested_colons(self) -> None:
        decl = "onEvent: (a: Int) -> Unit"
        colon_idx = find_top_level_colon(decl)
        self.assertEqual(decl[:colon_idx], "onEvent")
        self.assertEqual(decl[colon_idx + 1 :].strip(), "(a: Int) -> Unit")
        self.assertEqual(find_top_level_colon("noColonHere"), -1)


class ClassBodyExtractionAndStrippingTest(unittest.TestCase):
    def test_extract_class_body_span_and_after_normal_and_bodyless(self) -> None:
        src = "data class Foo(val x: Int) {\n    val y: Int = 1\n}\n"
        start = src.index(")") + 1
        span = extract_class_body_span(src, start)
        self.assertIsNotNone(span)
        assert span is not None
        self.assertEqual(src[span[0] : span[1]], "{\n    val y: Int = 1\n}")
        self.assertEqual(extract_class_body_after(src, start), "\n    val y: Int = 1\n")

        bodyless = "data class Empty(val x: Int)\ndata class Next(val y: Int) { val z = 1 }\n"
        empty_start = bodyless.index(")") + 1
        self.assertIsNone(extract_class_body_span(bodyless, empty_start))
        self.assertEqual(extract_class_body_after(bodyless, empty_start), "")

    def test_extract_class_body_after_preserves_unclosed_brace_fallback_bounds(self) -> None:
        unclosed = "class Broken { val x = 1"
        start = unclosed.index("Broken") + len("Broken")
        span = extract_class_body_span(unclosed, start)
        self.assertEqual(span, (13, len(unclosed)))
        self.assertEqual(extract_class_body_after(unclosed, start), " val x = 1")

    def test_strip_class_body_noise_full_fun_declarations_mode(self) -> None:
        body = (
            "\n"
            "    val kept: Int = 1\n"
            "    companion object {\n"
            "        var companionMut: Int = 0\n"
            "    }\n"
            "    init {\n"
            "        var initLocal = ByteArray(4)\n"
            "    }\n"
            "    val computed: Int\n"
            "        get() {\n"
            "            var getterLocal = 1\n"
            "            return getterLocal\n"
            "        }\n"
            "    fun encode(): ByteArray {\n"
            "        var local = ByteArray(8)\n"
            "        return local\n"
            "    }\n"
            "    fun quickBytes(): ByteArray = ByteArray(2)\n"
            "    var storedMutable: String = \"\"\n"
        )
        stripped = strip_class_body_noise(body, strip_fun_declarations=True)
        self.assertIn("val kept: Int = 1", stripped)
        self.assertIn("var storedMutable: String", stripped)
        self.assertNotIn("companionMut", stripped)
        self.assertNotIn("initLocal", stripped)
        self.assertNotIn("getterLocal", stripped)
        self.assertNotIn("encode", stripped)
        self.assertNotIn("quickBytes", stripped)
        self.assertNotIn("ByteArray", stripped)

    def test_strip_class_body_noise_block_bodies_only_mode(self) -> None:
        body = (
            "\n"
            "    val kept: Int = 1\n"
            "    companion object {\n"
            "        var companionMut: Int = 0\n"
            "    }\n"
            "    init {\n"
            "        var initLocal = 0\n"
            "    }\n"
            "    fun compute(): Int {\n"
            "        var methodLocal = 42\n"
            "        return methodLocal\n"
            "    }\n"
            "    fun expr(): Int = 7\n"
        )
        stripped = strip_class_body_noise(body, strip_fun_declarations=False)
        self.assertIn("val kept: Int = 1", stripped)
        self.assertNotIn("companionMut", stripped)
        self.assertNotIn("initLocal", stripped)
        self.assertIn("fun compute(): Int", stripped)
        self.assertNotIn("methodLocal", stripped)
        self.assertIn("fun expr(): Int = 7", stripped)

    def test_skip_fun_declaration_handles_block_and_expression_bodies(self) -> None:
        code = "fun foo(a: Int): Int = a + 1\nval next = 2\n"
        end_idx = skip_fun_declaration(code, 3)
        self.assertTrue(code[end_idx:].startswith("val next = 2"))

        block_code = "fun bar(a: Int): Int { return a } val after = 3"
        block_end = skip_fun_declaration(block_code, 3)
        self.assertEqual(block_code[block_end:].strip(), "val after = 3")


class StabilityConfigHelpersTest(unittest.TestCase):
    def test_load_compose_stability_config_filters_comments_and_blanks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg = Path(tmp) / "compose_stability.conf"
            cfg.write_text(
                "\n".join(
                    [
                        "// header comment",
                        "",
                        "  app.linkpoint.core.model.Foo  ",
                        "   // indented comment",
                        "app.linkpoint.core.model.Bar.*",
                    ]
                )
                + "\n",
                encoding="utf-8",
            )
            self.assertEqual(
                load_compose_stability_config(cfg),
                [
                    (3, "app.linkpoint.core.model.Foo"),
                    (5, "app.linkpoint.core.model.Bar.*"),
                ],
            )

    def test_discover_and_load_split_compose_stability_configs(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            cfg_dir = root / "config/compose-stability"
            cfg_dir.mkdir(parents=True)
            (cfg_dir / "world.conf").write_text("// world\napp.linkpoint.viewer.world.A\n", encoding="utf-8")
            (cfg_dir / "core.conf").write_text("app.linkpoint.core.model.B\n", encoding="utf-8")
            files = discover_compose_stability_config_files(root)
            self.assertEqual([p.name for p in files], ["core.conf", "world.conf"])
            self.assertEqual(
                load_compose_stability_configs(root),
                [
                    ("config/compose-stability/core.conf", 1, "app.linkpoint.core.model.B"),
                    ("config/compose-stability/world.conf", 2, "app.linkpoint.viewer.world.A"),
                ],
            )

    def test_is_package_level_wildcard_classification(self) -> None:
        self.assertTrue(is_package_level_wildcard("app.linkpoint.core.model.*"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.viewer.**"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.core.*Foo"))
        self.assertTrue(is_package_level_wildcard("*"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.core.model.SealedType.*"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.core.model.ExplicitType"))

    def test_shared_regexes_match_package_and_composable_headers(self) -> None:
        src = "package app.linkpoint.viewer.ui\n@Composable\nfun SampleScreen(state: Int) {}\n"
        pkg = PACKAGE_DECL_RE.search(src)
        self.assertIsNotNone(pkg)
        assert pkg is not None
        self.assertEqual(pkg.group(1), "app.linkpoint.viewer.ui")
        self.assertIsNotNone(COMPOSABLE_FUN_HEADER_RE.search(src))


if __name__ == "__main__":
    unittest.main()
