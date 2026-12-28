"""Unit tests for tools/ci/check_ime_branch_swaps.py."""

from __future__ import annotations

from contextlib import redirect_stderr, redirect_stdout
import io
from pathlib import Path
import sys
import tempfile
import unittest

TOOLS_CI_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_CI_DIR.parents[1]
if str(TOOLS_CI_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_CI_DIR))

import check_ime_branch_swaps as checker


class CheckImeBranchSwapsTests(unittest.TestCase):
    def test_detects_unguarded_ime_if_else_branch_swap(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun BadHost(content: @Composable () -> Unit) {
    val imeVisible = rememberImeVisible()
    if (!imeVisible) {
        Column {
            content()
            SoftKeyBar()
        }
    } else {
        content()
    }
}
"""
        findings = checker.analyze_kotlin_source("app/src/main/kotlin/BadHost.kt", source)
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].kind, "if/else")
        self.assertEqual(findings[0].line, 7)

    def test_detects_complementary_if_pair(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun ComplementaryHost() {
    val imeVisible = rememberImeVisible()
    Column {
        if (imeVisible) {
            QuickActionsBar()
        }
    }
    if (!imeVisible) {
        QuickActionsBar()
    }
}
"""
        findings = checker.analyze_kotlin_source("app/src/main/kotlin/ComplementaryHost.kt", source)
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].kind, "complementary-if")
        self.assertEqual(findings[0].line, 8)

    def test_allows_movable_content_of_guard(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun GuardedHost(content: @Composable () -> Unit) {
    val imeVisible = rememberImeVisible()
    val shared = remember { movableContentOf { content() } }
    if (!imeVisible) {
        Column {
            shared()
            SoftKeyBar()
        }
    } else {
        shared()
    }
}
"""
        findings = checker.analyze_kotlin_source("app/src/main/kotlin/GuardedHost.kt", source)
        self.assertEqual(findings, [])

    def test_allows_stable_container_with_optional_chrome(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun StableHost(content: @Composable () -> Unit) {
    val imeVisible = rememberImeVisible()
    Column {
        Box { content() }
        if (!imeVisible) {
            SoftKeyBar()
        }
    }
}
"""
        findings = checker.analyze_kotlin_source("app/src/main/kotlin/StableHost.kt", source)
        self.assertEqual(findings, [])

    def test_ignores_pure_modifier_padding_and_scalar_branches(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun ValueOnlyBranches(imeVisible: Boolean, useCompactUnifiedScroll: Boolean) {
    val padding = if (imeVisible) {
        PaddingValues(4.dp)
    } else {
        PaddingValues(12.dp)
    }
    val mod = Modifier.then(
        if (useCompactUnifiedScroll) {
            Modifier.fillMaxWidth()
        } else {
            Modifier.fillMaxSize()
        }
    )
    val label = if (imeVisible) {
        "Open"
    } else {
        "Closed"
    }
    Box(modifier = mod.padding(padding)) {
        Text(label)
    }
}
"""
        findings = checker.analyze_kotlin_source("app/src/main/kotlin/ValueOnly.kt", source)
        self.assertEqual(findings, [])

    def test_ratchet_allowlist_blocks_new_and_stale_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            src_dir.mkdir(parents=True)
            allowlist = root / "tools/ci/ime_branch_swaps_allowlist.txt"
            allowlist.parent.mkdir(parents=True)

            legacy_file = src_dir / "LegacyScreen.kt"
            legacy_file.write_text(
                """
@Composable
fun LegacyScreen(useUnifiedScroll: Boolean) {
    if (useUnifiedScroll) {
        Column { Text("a") }
    } else {
        LazyColumn { item { Text("a") } }
    }
}
""",
                encoding="utf-8",
            )
            allowlist.write_text(
                "app/src/main/kotlin/app/linkpoint/viewer/ui/LegacyScreen.kt 1\n",
                encoding="utf-8",
            )

            # Baseline passes cleanly.
            findings, errors = checker.check_repository(root, allowlist_path=allowlist)
            self.assertEqual(len(findings), 1)
            self.assertEqual(errors, [])

            # Introducing a new unguarded branch swap fails with file/line diagnostic.
            new_file = src_dir / "NewScreen.kt"
            new_file.write_text(
                """
@Composable
fun NewScreen(showModalSoftKeyBar: Boolean) {
    if (showModalSoftKeyBar) {
        Column { Body() }
    } else {
        Box { Body() }
    }
}
""",
                encoding="utf-8",
            )
            _, errors = checker.check_repository(root, allowlist_path=allowlist)
            self.assertEqual(len(errors), 1)
            self.assertIn("NewScreen.kt", errors[0])
            self.assertIn("L4", errors[0])
            self.assertIn("movableContentOf", errors[0])

            # Removing the new file and fixing the legacy file triggers a stale-entry failure.
            new_file.unlink()
            legacy_file.write_text("@Composable fun LegacyScreen() { Text(\"fixed\") }\n", encoding="utf-8")
            _, errors = checker.check_repository(root, allowlist_path=allowlist)
            self.assertEqual(len(errors), 1)
            self.assertIn("stale allowlist entry", errors[0])

    def test_repository_baseline_passes_and_no_allowlist_detects_legacy_sites(self) -> None:
        stdout = io.StringIO()
        stderr = io.StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            exit_code = checker.main(["--repo-root", str(REPO_ROOT)])
        self.assertEqual(exit_code, 0, msg=stderr.getvalue())
        self.assertIn("[check_ime_branch_swaps] OK:", stdout.getvalue())

        findings = checker.scan_repository(REPO_ROOT)
        self.assertGreaterEqual(len(findings), 15)


if __name__ == "__main__":
    unittest.main()
