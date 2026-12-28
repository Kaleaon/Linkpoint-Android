"""Regression coverage for Kotlin source-scraping count equivalence."""
import unittest
from unittest.mock import Mock

from check_source_scraping_tests import analyze_test_file


class AssertLiteralMembershipTest(unittest.TestCase):
    def analyze(self, source):
        path = Mock()
        path.read_text.return_value = source
        return analyze_test_file(path)

    def test_contains_and_literal_membership_have_equal_cost(self):
        prefix = 'val src = File("src/main/kotlin/Foo.kt").readText()\n'
        self.assertEqual(self.analyze(prefix + 'assertTrue(src.contains("token"))'), (True, 2))
        self.assertEqual(self.analyze(prefix + 'assertTrue("token" in src)'), (True, 2))
        self.assertEqual(self.analyze(prefix + 'assertTrue("token" !in src)'), (True, 2))

    def test_multiline_messages_nested_expressions_and_multiple_checks(self):
        source = '''
val src = File("Foo.kt").readText()
assertTrue(
    "example: \\"noise\\" in src",
    ("first(" in src || "second)" !in src),
)
'''
        self.assertEqual(self.analyze(source), (True, 3))

    def test_quoted_examples_comments_and_nonliteral_membership_are_not_counted(self):
        source = '''
val src = File("Foo.kt").readText()
// assertTrue("noise" in src)
val example = """assertTrue("noise" in src)"""
val listed = "not an assertion" in src
assertTrue(candidate in collection)
assertTrue(listed)
'''
        self.assertEqual(self.analyze(source), (True, 1))

    def test_obvious_unrelated_collection_membership_is_ignored(self):
        source = '''\nval src = File("Foo.kt").readText()\nval seenKeys = mutableSetOf<String>()\nassertTrue("metro_magenta" in seenKeys)\nassertTrue("token" in src)\n'''
        self.assertEqual(self.analyze(source), (True, 2))

    def test_collection_joined_to_source_text_is_counted(self):
        source = '''\nval src = listOf(File("Foo.kt").readText()).joinToString()\nassertTrue("token" in src)\n'''
        self.assertEqual(self.analyze(source), (True, 2))

    def test_non_scraping_tests_are_ignored(self):
        self.assertEqual(self.analyze('assertTrue("hello" in words)'), (False, 0))

    def test_package_source_lookup_calls_remain_tracked_by_ratchet(self):
        source = (
            'val ui = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")\n'
            'assertTrue(ui.contains("AvatarHealthSheet"))\n'
        )
        self.assertEqual(self.analyze(source), (True, 2))

        symbol_source = (
            'val block = KotlinPackageSourceLookup.readDeclarationBlock("app", "app.linkpoint.viewer.ui", "WorldScreen")\n'
            'assertTrue("AvatarHealthSheet" in block)\n'
        )
        self.assertEqual(self.analyze(symbol_source), (True, 2))


if __name__ == "__main__":
    unittest.main()
