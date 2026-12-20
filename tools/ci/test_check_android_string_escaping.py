#!/usr/bin/env python3
"""Unit tests for tools/ci/check_android_string_escaping.py."""

from __future__ import annotations

import contextlib
import io
from pathlib import Path
import sys
import tempfile
import unittest

TOOLS_CI_DIR = Path(__file__).resolve().parent
if str(TOOLS_CI_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_CI_DIR))

import check_android_string_escaping as escaping_guard  # noqa: E402


class CheckAndroidStringEscapingTest(unittest.TestCase):
    def test_accepts_valid_quoted_strings_escapes_cdata_and_inline_markup(self) -> None:
        xml_text = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<resources xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">\n'
            "    <!-- Don't flag apostrophes or \"quotes\" in XML comments -->\n"
            '    <string name="quoted_apos">"It\'s valid inside double quotes."</string>\n'
            '    <string name="quoted_with_escaped_inner">"Say \\"hello\\" to %1$s"</string>\n'
            '    <string name="quoted_empty">""</string>\n'
            '    <string name="valid_escapes">Line 1\\nLine 2\\t\\\'apos\\\' \\"quoted\\" \\u00A0 C:\\\\Users\\\\</string>\n'
            '    <string name="typographic_apostrophe">Fermer l’invite</string>\n'
            '    <string name="inline_markup">Hello <b>%1$s</b> and <xliff:g id="user">%2$s</xliff:g> d\\\'ici</string>\n'
            '    <string name="cdata_html"><![CDATA[<a href="https://example.com">It\\\'s a link</a>]]></string>\n'
            '    <plurals name="items_count">\n'
            '        <item quantity="one">l\\\'élément \\"%1$s\\"</item>\n'
            '        <item quantity="other">"%d items\' total"</item>\n'
            "    </plurals>\n"
            '    <string-array name="choices">\n'
            "        <item>Option d\\'abord</item>\n"
            '        <item>"Option\'s second"</item>\n'
            "    </string-array>\n"
            "</resources>\n"
        )
        violations, declarations = escaping_guard.check_string_xml_content(
            xml_text, Path("strings.xml")
        )
        self.assertEqual(violations, [])
        self.assertEqual(len(declarations), 9)

    def test_rejects_unescaped_single_quote_in_unquoted_entries(self) -> None:
        xml_text = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            "    <string name=\"bad_string\">It's broken</string>\n"
            '    <plurals name="bad_plural">\n'
            "        <item quantity=\"one\">user's item</item>\n"
            "    </plurals>\n"
            '    <string-array name="bad_array">\n'
            "        <item>can't continue</item>\n"
            "    </string-array>\n"
            "    <string name=\"bad_cdata_unescaped\"><![CDATA[It's broken]]></string>\n"
            "</resources>\n"
        )
        violations, _ = escaping_guard.check_string_xml_content(
            xml_text, Path("strings.xml")
        )
        self.assertEqual(len(violations), 4)
        self.assertEqual(
            [(v.line_number, v.resource_key, v.rule, v.pattern) for v in violations],
            [
                (3, '<string name="bad_string">', "unescaped_single_quote", "'"),
                (
                    5,
                    '<plurals name="bad_plural"><item quantity="one">',
                    "unescaped_single_quote",
                    "'",
                ),
                (
                    8,
                    '<string-array name="bad_array"><item>',
                    "unescaped_single_quote",
                    "'",
                ),
                (
                    10,
                    '<string name="bad_cdata_unescaped">',
                    "unescaped_single_quote",
                    "'",
                ),
            ],
        )

    def test_rejects_even_backslash_and_redundant_multi_backslash_apostrophes(self) -> None:
        xml_text = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            '    <string name="double_bs">d\\\\\'envoi</string>\n'
            '    <string name="quad_bs">l\\\\\\\\\'analyse</string>\n'
            '    <string name="triple_bs">Tuer l\\\\\\\'interrupteur</string>\n'
            '    <string name="penta_bs">l\\\\\\\\\\\'avion</string>\n'
            "</resources>\n"
        )
        violations, _ = escaping_guard.check_string_xml_content(
            xml_text, Path("strings.xml")
        )
        self.assertEqual(
            [(v.line_number, v.resource_key, v.rule, v.pattern) for v in violations],
            [
                (3, '<string name="double_bs">', "even_backslash_apostrophe", "\\\\'"),
                (4, '<string name="quad_bs">', "even_backslash_apostrophe", "\\\\\\\\'"),
                (
                    5,
                    '<string name="triple_bs">',
                    "redundant_backslash_apostrophe",
                    "\\\\\\'",
                ),
                (
                    6,
                    '<string name="penta_bs">',
                    "redundant_backslash_apostrophe",
                    "\\\\\\\\\\'",
                ),
            ],
        )

    def test_rejects_unescaped_double_quotes_in_unquoted_and_partial_quoted_values(self) -> None:
        xml_text = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            '    <string name="mid_quote">Could not open "%1$s".</string>\n'
            '    <string name="entity_quote">Could not open &quot;%1$s&quot;.</string>\n'
            '    <string name="split_quoted">"alpha" and "beta"</string>\n'
            '    <plurals name="plural_quote">\n'
            '        <item quantity="other">Copied "%1$s"</item>\n'
            "    </plurals>\n"
            "</resources>\n"
        )
        violations, _ = escaping_guard.check_string_xml_content(
            xml_text, Path("strings.xml")
        )
        rules_by_key = [(v.resource_key, v.rule) for v in violations]
        self.assertEqual(
            rules_by_key,
            [
                ('<string name="mid_quote">', "unescaped_double_quote"),
                ('<string name="mid_quote">', "unescaped_double_quote"),
                ('<string name="entity_quote">', "unescaped_double_quote"),
                ('<string name="entity_quote">', "unescaped_double_quote"),
                ('<string name="split_quoted">', "unescaped_double_quote"),
                ('<string name="split_quoted">', "unescaped_double_quote"),
                (
                    '<plurals name="plural_quote"><item quantity="other">',
                    "unescaped_double_quote",
                ),
                (
                    '<plurals name="plural_quote"><item quantity="other">',
                    "unescaped_double_quote",
                ),
            ],
        )

    def test_rejects_dangling_trailing_backslash(self) -> None:
        xml_text = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            '    <string name="dangling_one">Trailing\\</string>\n'
            '    <string name="dangling_three">Trailing\\\\\\</string>\n'
            '    <string name="escaped_trailing_ok">Trailing\\\\</string>\n'
            "</resources>\n"
        )
        violations, _ = escaping_guard.check_string_xml_content(
            xml_text, Path("strings.xml")
        )
        self.assertEqual(
            [(v.line_number, v.resource_key, v.rule, v.pattern) for v in violations],
            [
                (3, '<string name="dangling_one">', "dangling_trailing_backslash", "\\"),
                (
                    4,
                    '<string name="dangling_three">',
                    "dangling_trailing_backslash",
                    "\\\\\\",
                ),
            ],
        )

    def test_rejects_duplicate_resource_keys_across_split_files_in_same_locale(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            values_dir = root / "app/src/main/res/values"
            values_fr_dir = root / "app/src/main/res/values-fr"
            values_dir.mkdir(parents=True)
            values_fr_dir.mkdir(parents=True)

            (values_dir / "strings_a.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="shared_key">First</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            (values_dir / "strings_b.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="shared_key">Duplicate</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            # Same key in a different locale directory is valid.
            (values_fr_dir / "strings_a.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="shared_key">Premier</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            _, violations = escaping_guard.check_repo_string_escaping(root)
            self.assertEqual(len(violations), 1)
            self.assertEqual(violations[0].rule, "duplicate_resource_key")
            self.assertEqual(violations[0].line_number, 3)
            self.assertEqual(violations[0].resource_key, '<string name="shared_key">')
            self.assertIn("app/src/main/res/values/strings_a.xml:3", violations[0].message)

    def test_cli_scans_app_and_wear_and_formats_deterministic_errors(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            app_strings = root / "app/src/main/res/values-fr/strings_settings.xml"
            app_strings.parent.mkdir(parents=True)
            app_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="ok">Contrôle d\\\'application</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            wear_strings = root / "wear/src/main/res/values/strings.xml"
            wear_strings.parent.mkdir(parents=True)
            wear_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="wear_bad">Open "%1$s"</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            stdout_buf = io.StringIO()
            stderr_buf = io.StringIO()
            with (
                contextlib.redirect_stdout(stdout_buf),
                contextlib.redirect_stderr(stderr_buf),
            ):
                rc = escaping_guard.main(["--repo-root", str(root)])
            self.assertEqual(rc, 1)
            stderr = stderr_buf.getvalue()
            self.assertIn("wear/src/main/res/values/strings.xml:3", stderr)
            self.assertIn('<string name="wear_bad">', stderr)
            self.assertIn("unescaped_double_quote", stderr)

            # Fix the wear string and verify exit 0.
            wear_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="wear_bad">Open \\"%1$s\\"</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            stdout_buf = io.StringIO()
            stderr_buf = io.StringIO()
            with (
                contextlib.redirect_stdout(stdout_buf),
                contextlib.redirect_stderr(stderr_buf),
            ):
                rc = escaping_guard.main(["--repo-root", str(root)])
            self.assertEqual(rc, 0, msg=stderr_buf.getvalue())
            self.assertIn(
                "[check_android_string_escaping] OK: 2 Android string XML",
                stdout_buf.getvalue(),
            )


if __name__ == "__main__":
    unittest.main()
