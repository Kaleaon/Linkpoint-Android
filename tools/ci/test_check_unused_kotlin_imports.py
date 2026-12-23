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
    check_repo,
    find_unused_import_violations,
    find_unused_imports,
    is_implicit_operator_name,
    main,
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
            "import app.linkpoint.core.KDocSeeType\n"
            "import app.linkpoint.core.LineCommentOnly\n"
            "import app.linkpoint.core.BlockCommentOnly\n"
            "import app.linkpoint.core.NestedCommentOnly\n"
            "\n"
            "/**\n"
            " * Uses [KDocLinkType].\n"
            " * @see KDocSeeType\n"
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

            # Test source sets are out of scope for this production guardrail
            test_file = root / "app/src/test/kotlin/app/linkpoint/viewer/SampleTest.kt"
            test_file.parent.mkdir(parents=True, exist_ok=True)
            test_file.write_text(
                "package app.linkpoint.viewer\nimport java.io.File\nfun t() {}\n",
                encoding="utf-8",
            )

            violations, files_scanned = check_repo(root)
            self.assertEqual(files_scanned, 3)
            self.assertEqual(
                violations,
                [
                    "core/src/main/kotlin/app/linkpoint/core/Dirty.kt:2: unused import 'java.io.File'",
                    "world/src/main/kotlin/app/linkpoint/viewer/world/DirtyWorld.kt:2: unused import 'java.nio.ByteBuffer'",
                ],
            )

            stderr = io.StringIO()
            with redirect_stderr(stderr):
                code = main(["--repo-root", str(root)])
            self.assertEqual(code, 1)
            self.assertIn("check_unused_kotlin_imports error:", stderr.getvalue())

            core_file.write_text("package app.linkpoint.core\nfun noop() {}\n", encoding="utf-8")
            world_file.write_text("package app.linkpoint.viewer.world\nfun noop() {}\n", encoding="utf-8")

            stdout = io.StringIO()
            with redirect_stdout(stdout):
                ok_code = main(["--repo-root", str(root)])
            self.assertEqual(ok_code, 0)
            self.assertIn("[check_unused_kotlin_imports] OK:", stdout.getvalue())


if __name__ == "__main__":
    unittest.main()
