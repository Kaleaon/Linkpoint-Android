#!/usr/bin/env python3
"""Unit tests for tools/ci/check_stranded_app_tests.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

import check_stranded_app_tests as checker  # noqa: E402


def _write(root: Path, rel: str, content: str) -> Path:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


class CheckStrandedAppTestsTest(unittest.TestCase):
    def _make_base_repo(self, root: Path) -> None:
        _write(
            root,
            "app/src/main/kotlin/app/linkpoint/viewer/AppScreen.kt",
            "package app.linkpoint.viewer\n\nclass AppScreen\n",
        )
        _write(
            root,
            "app/src/main/res/values/strings.xml",
            '<resources><string name="app_only_label">App Only</string></resources>\n',
        )
        _write(
            root,
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedCard.kt",
            "package app.linkpoint.viewer.ui.components\n\nclass ThemedCard\n",
        )
        _write(root, "tools/ci/stranded_app_test_allowlist.txt", "# allowlist\n")

    def test_passes_when_app_test_references_app_production_symbol(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_base_repo(root)
            _write(
                root,
                "app/src/test/kotlin/app/linkpoint/viewer/AppScreenTest.kt",
                "package app.linkpoint.viewer\n\nclass AppScreenTest { val s = AppScreen() }\n",
            )
            errors, stranded = checker.check_stranded_app_tests(root)
            self.assertEqual(errors, [])
            self.assertEqual(stranded, {})

    def test_fails_when_new_stranded_test_is_added_and_suggests_owner(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_base_repo(root)
            _write(
                root,
                "app/src/test/kotlin/app/linkpoint/viewer/ui/StrandedCardTest.kt",
                (
                    "package app.linkpoint.viewer.ui\n\n"
                    "import app.linkpoint.viewer.ui.components.ThemedCard\n\n"
                    "class StrandedCardTest { val c = ThemedCard() }\n"
                ),
            )
            errors, stranded = checker.check_stranded_app_tests(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("StrandedCardTest.kt", errors[0])
            self.assertIn(":viewer-ui-components/src/test/kotlin", errors[0])
            self.assertEqual(
                stranded,
                {"app/src/test/kotlin/app/linkpoint/viewer/ui/StrandedCardTest.kt": ":viewer-ui-components"},
            )

    def test_transitive_app_helper_is_not_flagged_as_stranded(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_base_repo(root)
            _write(
                root,
                "app/src/test/kotlin/app/linkpoint/viewer/AppOverlayRegistry.kt",
                "package app.linkpoint.viewer\n\nobject AppOverlayRegistry { val screen = AppScreen() }\n",
            )
            _write(
                root,
                "app/src/test/kotlin/app/linkpoint/viewer/AppOverlayMatrixTest.kt",
                "package app.linkpoint.viewer\n\nclass AppOverlayMatrixTest { val r = AppOverlayRegistry }\n",
            )
            errors, stranded = checker.check_stranded_app_tests(root)
            self.assertEqual(errors, [])
            self.assertEqual(stranded, {})

    def test_app_only_resource_reference_is_not_flagged_as_stranded(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_base_repo(root)
            _write(
                root,
                "app/src/test/kotlin/app/linkpoint/viewer/AppStringTest.kt",
                (
                    "package app.linkpoint.viewer\n\n"
                    "class AppStringTest { val id = R.string.app_only_label }\n"
                ),
            )
            errors, stranded = checker.check_stranded_app_tests(root)
            self.assertEqual(errors, [])
            self.assertEqual(stranded, {})

    def test_stale_allowlist_entry_fails_ratchet(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_base_repo(root)
            (root / "app/src/test/kotlin").mkdir(parents=True, exist_ok=True)
            _write(
                root,
                "tools/ci/stranded_app_test_allowlist.txt",
                "app/src/test/kotlin/app/linkpoint/viewer/AlreadyMigratedTest.kt\n",
            )
            errors, _ = checker.check_stranded_app_tests(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("stale entry", errors[0])
            self.assertIn("AlreadyMigratedTest.kt", errors[0])

    def test_skips_cleanly_when_app_test_dir_absent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(checker.main(["--repo-root", str(root)]), 0)


if __name__ == "__main__":
    unittest.main()
