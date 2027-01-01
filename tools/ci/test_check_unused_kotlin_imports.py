"""Unit tests for tools/ci/check_unused_kotlin_imports.py."""

from __future__ import annotations

import io
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_unused_kotlin_imports import (
    check_files,
    check_repo,
    find_unused_import_violations,
    find_unused_imports,
    is_implicit_operator_name,
    main,
    prune_unused_imports,
)


class CheckUnusedKotlinImportsTest(unittest.TestCase):
    def test_detects_unused_single_and_aliased_imports_with_line_numbers(self) -> None:
        source = (
            "package app.linkpoint.viewer.ui\n"
            "\n"
            "import android.Manifest\n"
            "import androidx.compose.runtime.Composable\n"
            "import androidx.compose.ui.Modifier as ComposeModifier\n"
            "import androidx.compose.ui.graphics.Color as UnusedColor\n"
            "\n"
            "@Composable\n"
            "fun Sample(modifier: ComposeModifier) {}\n"
        )
        violations = find_unused_import_violations(
            source, "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt"
        )
        self.assertEqual(
            violations,
            [
                "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt:3: unused import 'android.Manifest'",
                "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt:6: unused import 'androidx.compose.ui.graphics.Color as UnusedColor'",
            ],
        )

    def test_detects_exact_duplicate_imports(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import java.util.UUID\n"
            "import java.util.UUID\n"
            "val id: UUID = UUID.randomUUID()\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual(len(unused), 1)
        self.assertEqual(unused[0].line, 3)
        self.assertEqual(unused[0].fqn, "java.util.UUID")

    def test_ignores_wildcard_imports(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import kotlinx.coroutines.*\n"
            "import java.nio.ByteBuffer\n"
            "fun noop() {}\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual([(e.line, e.fqn) for e in unused], [(3, "java.nio.ByteBuffer")])

    def test_ignores_kotlin_implicit_operators_and_components(self) -> None:
        source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.runtime.getValue\n"
            "import androidx.compose.runtime.setValue\n"
            "import androidx.compose.runtime.provideDelegate\n"
            "import app.linkpoint.core.math.plus\n"
            "import app.linkpoint.core.math.minus\n"
            "import app.linkpoint.core.math.times\n"
            "import app.linkpoint.core.math.component1\n"
            "import app.linkpoint.core.math.component12\n"
            "import app.linkpoint.core.math.iterator\n"
            "import app.linkpoint.core.math.invoke\n"
            "import app.linkpoint.core.math.contains\n"
            "import app.linkpoint.core.math.rangeTo\n"
            "import app.linkpoint.core.math.plusAssign\n"
            "fun noop() {}\n"
        )
        self.assertEqual(find_unused_imports(source), [])
        self.assertTrue(is_implicit_operator_name("getValue"))
        self.assertTrue(is_implicit_operator_name("component3"))
        self.assertFalse(is_implicit_operator_name("component0"))
        self.assertFalse(is_implicit_operator_name("componentX"))

    def test_preserves_kdoc_references_but_ignores_regular_and_nested_comments(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import app.linkpoint.core.KDocLinkType\n"
            "import app.linkpoint.core.KDocQualifiedType\n"
            "import app.linkpoint.core.KDocMemberHost\n"
            "import app.linkpoint.core.KDocRefTarget\n"
            "import app.linkpoint.core.KDocSeeType\n"
            "import app.linkpoint.core.KDocSeeBracketType\n"
            "import app.linkpoint.core.KDocThrowsType\n"
            "import app.linkpoint.core.KDocExceptionType\n"
            "import app.linkpoint.core.LineCommentOnly\n"
            "import app.linkpoint.core.BlockCommentOnly\n"
            "import app.linkpoint.core.NestedCommentOnly\n"
            "\n"
            "/**\n"
            " * Uses [KDocLinkType], [pkg.KDocQualifiedType], [KDocMemberHost.member],\n"
            " * and [custom label][KDocRefTarget].\n"
            " * @see KDocSeeType\n"
            " * @see [KDocSeeBracketType]\n"
            " * @throws KDocThrowsType when invalid\n"
            " * @exception KDocExceptionType when failing\n"
            " */\n"
            "// LineCommentOnly\n"
            "/* BlockCommentOnly /* NestedCommentOnly */ still comment */\n"
            "fun documented() {}\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual(
            [e.fqn for e in unused],
            [
                "app.linkpoint.core.LineCommentOnly",
                "app.linkpoint.core.BlockCommentOnly",
                "app.linkpoint.core.NestedCommentOnly",
            ],
        )

    def test_kdoc_prose_backticks_fences_and_non_link_markdown_do_not_preserve_imports(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import app.linkpoint.core.KDocLinkType\n"
            "import app.linkpoint.core.KDocSeeType\n"
            "import app.linkpoint.core.KDocThrowsType\n"
            "import app.linkpoint.core.PlainProseOnly\n"
            "import app.linkpoint.core.BacktickCodeOnly\n"
            "import app.linkpoint.core.BacktickBracketOnly\n"
            "import app.linkpoint.core.BacktickSeeOnly\n"
            "import app.linkpoint.core.FencedCodeOnly\n"
            "import app.linkpoint.core.MarkdownUrlLabelOnly\n"
            "import app.linkpoint.core.RefLinkLabelOnly\n"
            "import app.linkpoint.core.TagDescriptionWordOnly\n"
            "\n"
            "/**\n"
            " * PlainProseOnly is mentioned in prose, `BacktickCodeOnly` in inline code,\n"
            " * `[BacktickBracketOnly]` and `@see BacktickSeeOnly` inside backticks,\n"
            " * [MarkdownUrlLabelOnly](https://example.com) in a URL link, and\n"
            " * [RefLinkLabelOnly][KDocLinkType] as a reference label.\n"
            " * ```kotlin\n"
            " * val x = [FencedCodeOnly]\n"
            " * ```\n"
            " * @see KDocSeeType TagDescriptionWordOnly\n"
            " * @throws KDocThrowsType when TagDescriptionWordOnly happens\n"
            " */\n"
            "fun documented() {}\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual(
            [e.fqn for e in unused],
            [
                "app.linkpoint.core.PlainProseOnly",
                "app.linkpoint.core.BacktickCodeOnly",
                "app.linkpoint.core.BacktickBracketOnly",
                "app.linkpoint.core.BacktickSeeOnly",
                "app.linkpoint.core.FencedCodeOnly",
                "app.linkpoint.core.MarkdownUrlLabelOnly",
                "app.linkpoint.core.RefLinkLabelOnly",
                "app.linkpoint.core.TagDescriptionWordOnly",
            ],
        )

    def test_preserves_string_template_references_but_ignores_plain_string_text(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import app.linkpoint.core.SIMPLE_CONST\n"
            "import app.linkpoint.core.TemplateHelper\n"
            "import app.linkpoint.core.NestedTemplateType\n"
            "import app.linkpoint.core.RAW_CONST\n"
            "import app.linkpoint.core.RawTemplateType\n"
            "import app.linkpoint.core.PlainStringOnly\n"
            "import app.linkpoint.core.PlainRawStringOnly\n"
            "import app.linkpoint.core.EscapedDollarOnly\n"
            "\n"
            'val a = "prefix $SIMPLE_CONST ${TemplateHelper.format(\"${NestedTemplateType.ID}\")}"\n'
            'val b = """raw $RAW_CONST ${RawTemplateType.name}"""\n'
            'val c = "PlainStringOnly \\$EscapedDollarOnly"\n'
            'val d = """PlainRawStringOnly"""\n'
        )
        unused = find_unused_imports(source)
        self.assertEqual(
            [e.fqn for e in unused],
            [
                "app.linkpoint.core.PlainStringOnly",
                "app.linkpoint.core.PlainRawStringOnly",
                "app.linkpoint.core.EscapedDollarOnly",
            ],
        )

    def test_handles_backticked_identifiers(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import app.linkpoint.core.`when`\n"
            "import app.linkpoint.core.`unused keyword`\n"
            "fun run() { `when`() }\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual([e.fqn for e in unused], ["app.linkpoint.core.`unused keyword`"])

    def test_ignores_import_and_package_lines_inside_raw_strings_and_nested_comments(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "/* outer /* nested */\n"
            "import app.linkpoint.core.CommentedOutImport\n"
            "*/\n"
            "import app.linkpoint.core.UsedType\n"
            "import app.linkpoint.core.ActualUnused\n"
            "\n"
            'val snippet = """\n'
            "package fake.sample\n"
            "import app.linkpoint.core.FakeFromRawString\n"
            "import app.linkpoint.core.UsedType\n"
            '""".trimIndent()\n'
            "val used = UsedType()\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual([(e.line, e.fqn) for e in unused], [(6, "app.linkpoint.core.ActualUnused")])

    def test_handles_apostrophes_and_braces_in_backticked_identifiers_and_templates(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import app.linkpoint.core.`doesn't`\n"
            "import app.linkpoint.core.`can't}break`\n"
            "import app.linkpoint.core.`brace{inside`\n"
            "import app.linkpoint.core.AfterTemplate\n"
            "import app.linkpoint.core.AfterUnclosedBacktick\n"
            "import app.linkpoint.core.`unused'ident`\n"
            "\n"
            "fun run(): String {\n"
            "    `doesn't`()\n"
            '    val msg = "${`can\'t}break`()} ${`brace{inside`()} ${AfterTemplate()}"\n'
            "    val bad = `unclosed_on_line\n"
            "    return msg + AfterUnclosedBacktick()\n"
            "}\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual([e.fqn for e in unused], ["app.linkpoint.core.`unused'ident`"])

    def test_handles_unicode_identifiers_and_aliases(self) -> None:
        source = (
            "package app.linkpoint.core\n"
            "import app.linkpoint.core.`café`\n"
            "import app.linkpoint.core.αβγ\n"
            "import app.linkpoint.core.OtherType as Résumé\n"
            "import app.linkpoint.core.Unused日本語\n"
            "import app.linkpoint.core.OtherUnused as UnusedΩ\n"
            "\n"
            "fun run(): Any {\n"
            "    café()\n"
            "    αβγ()\n"
            "    return Résumé()\n"
            "}\n"
        )
        unused = find_unused_imports(source)
        self.assertEqual(
            [(e.line, e.fqn, e.alias) for e in unused],
            [
                (5, "app.linkpoint.core.Unused日本語", None),
                (6, "app.linkpoint.core.OtherUnused", "UnusedΩ"),
            ],
        )

    def test_check_repo_scans_production_roots_and_skips_generated_canonical(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            app_file = root / "app/src/main/kotlin/app/linkpoint/viewer/Clean.kt"
            app_file.parent.mkdir(parents=True, exist_ok=True)
            app_file.write_text(
                "package app.linkpoint.viewer\nimport java.util.UUID\nval id = UUID.randomUUID()\n",
                encoding="utf-8",
            )

            core_file = root / "core/src/main/kotlin/app/linkpoint/core/Dirty.kt"
            core_file.parent.mkdir(parents=True, exist_ok=True)
            core_file.write_text(
                "package app.linkpoint.core\nimport java.io.File\nfun noop() {}\n",
                encoding="utf-8",
            )

            world_file = root / "world/src/main/kotlin/app/linkpoint/viewer/world/DirtyWorld.kt"
            world_file.parent.mkdir(parents=True, exist_ok=True)
            world_file.write_text(
                "package app.linkpoint.viewer.world\nimport java.nio.ByteBuffer\nfun noop() {}\n",
                encoding="utf-8",
            )

            generated = root / "core/src/main/kotlin/app/linkpoint/core/GeneratedCanonicalMessages.kt"
            generated.write_text(
                "package app.linkpoint.core\nimport java.io.File\nfun generated() {}\n",
                encoding="utf-8",
            )

            # Test and instrumentation test source sets are also scanned
            test_file = root / "app/src/test/kotlin/app/linkpoint/viewer/SampleTest.kt"
            test_file.parent.mkdir(parents=True, exist_ok=True)
            test_file.write_text(
                "package app.linkpoint.viewer\nimport java.io.File\nfun t() {}\n",
                encoding="utf-8",
            )

            android_test_file = (
                root / "app/src/androidTest/kotlin/app/linkpoint/viewer/SampleAndroidTest.kt"
            )
            android_test_file.parent.mkdir(parents=True, exist_ok=True)
            android_test_file.write_text(
                "package app.linkpoint.viewer\nimport java.util.UUID\nfun at() {}\n",
                encoding="utf-8",
            )

            violations, files_scanned = check_repo(root)
            self.assertEqual(files_scanned, 5)
            self.assertEqual(
                violations,
                [
                    "app/src/androidTest/kotlin/app/linkpoint/viewer/SampleAndroidTest.kt:2: unused import 'java.util.UUID'",
                    "app/src/test/kotlin/app/linkpoint/viewer/SampleTest.kt:2: unused import 'java.io.File'",
                    "core/src/main/kotlin/app/linkpoint/core/Dirty.kt:2: unused import 'java.io.File'",
                    "world/src/main/kotlin/app/linkpoint/viewer/world/DirtyWorld.kt:2: unused import 'java.nio.ByteBuffer'",
                ],
            )

            stderr = io.StringIO()
            with redirect_stderr(stderr):
                code = main(["--repo-root", str(root)])
            self.assertEqual(code, 1)
            self.assertIn("check_unused_kotlin_imports error:", stderr.getvalue())

            test_file.write_text("package app.linkpoint.viewer\nfun t() {}\n", encoding="utf-8")
            android_test_file.write_text(
                "package app.linkpoint.viewer\nfun at() {}\n", encoding="utf-8"
            )
            core_file.write_text("package app.linkpoint.core\nfun noop() {}\n", encoding="utf-8")
            world_file.write_text("package app.linkpoint.viewer.world\nfun noop() {}\n", encoding="utf-8")

            stdout = io.StringIO()
            with redirect_stdout(stdout):
                ok_code = main(["--repo-root", str(root)])
            self.assertEqual(ok_code, 0)
            self.assertIn("[check_unused_kotlin_imports] OK:", stdout.getvalue())

    def test_prune_unused_imports_preserves_line_endings_and_removes_duplicates(self) -> None:
        source = (
            "package app.linkpoint.viewer.ui\r\n"
            "\r\n"
            "import androidx.compose.material3.ButtonDefaults\r\n"
            "import java.util.UUID\r\n"
            "import java.util.UUID\r\n"
            "\r\n"
            "val id: UUID = UUID.randomUUID()\r\n"
        )
        updated, removed = prune_unused_imports(source)
        self.assertEqual(
            [(e.line, e.fqn) for e in removed],
            [(3, "androidx.compose.material3.ButtonDefaults"), (5, "java.util.UUID")],
        )
        self.assertEqual(
            updated,
            (
                "package app.linkpoint.viewer.ui\r\n"
                "\r\n"
                "import java.util.UUID\r\n"
                "\r\n"
                "val id: UUID = UUID.randomUUID()\r\n"
            ),
        )

    def test_cli_fix_scoped_to_explicit_files_leaves_other_files_untouched(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / "app/src/main/kotlin/app/linkpoint/viewer/ui/Target.kt"
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.material3.ButtonDefaults\n"
                "import java.util.UUID\n"
                "val id: UUID = UUID.randomUUID()\n",
                encoding="utf-8",
            )
            unrelated = root / "app/src/main/kotlin/app/linkpoint/viewer/ui/Unrelated.kt"
            unrelated_original = (
                "package app.linkpoint.viewer.ui\n"
                "import java.io.File\n"
                "fun noop() {}\n"
            )
            unrelated.write_text(unrelated_original, encoding="utf-8")

            stdout = io.StringIO()
            with redirect_stdout(stdout):
                code = main(
                    [
                        "--repo-root",
                        str(root),
                        "--fix",
                        "app/src/main/kotlin/app/linkpoint/viewer/ui/Target.kt",
                    ]
                )
            self.assertEqual(code, 0)
            self.assertIn("removed 1 unused import(s) across 1 Kotlin file(s)", stdout.getvalue())
            self.assertEqual(
                target.read_text(encoding="utf-8"),
                "package app.linkpoint.viewer.ui\nimport java.util.UUID\nval id: UUID = UUID.randomUUID()\n",
            )
            self.assertEqual(unrelated.read_text(encoding="utf-8"), unrelated_original)
            violations, scanned, removed_count = check_files(
                root, [Path("app/src/main/kotlin/app/linkpoint/viewer/ui/Target.kt")]
            )
            self.assertEqual(violations, [])
            self.assertEqual(scanned, 1)
            self.assertEqual(removed_count, 0)


if __name__ == "__main__":
    unittest.main()
