#!/usr/bin/env python3
"""Unit tests for tools/ci/check_ime_branch_swaps.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

TOOLS_CI_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_CI_DIR.parents[1]
if str(TOOLS_CI_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_CI_DIR))

import check_ime_branch_swaps as checker  # noqa: E402


class CheckImeBranchSwapsTests(unittest.TestCase):
    def test_detects_unguarded_ime_and_soft_key_if_else_branch_swaps(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun BadHost(content: @Composable () -> Unit) {
    val imeVisible = rememberImeVisible()
    val showSoftKeyBar = LocalKeypadMode.current.isKeypadActive && !imeVisible
    if (showSoftKeyBar) {
        Column {
            Box { content() }
            SoftKeyBar()
        }
    } else {
        content()
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/BadHost.kt")
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].kind, "if-else")
        self.assertEqual(findings[0].condition, "showSoftKeyBar")
        self.assertIn("BadHost.kt:8:", findings[0].format_diagnostic())
        self.assertIn("movableContentOf", findings[0].format_diagnostic())

    def test_detects_unguarded_compact_unified_scroll_and_compact_height_swaps(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun CompactSheet(unifiedScroll: Boolean, isCompactHeight: Boolean) {
    if (unifiedScroll) {
        Column {
            SheetHeader()
            SheetList()
        }
    } else {
        ViewportBoundedSheetBody(
            header = { SheetHeader() },
            body = { SheetList() },
        )
    }

    if (isCompactHeight) {
        CompactLayout()
    } else {
        ExpandedLayout()
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/CompactSheet.kt")
        self.assertEqual(len(findings), 2)
        self.assertEqual([f.condition for f in findings], ["unifiedScroll", "isCompactHeight"])

    def test_detects_complementary_if_pair_without_movable_content(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun ComplementaryHost(content: @Composable () -> Unit) {
    val imeVisible = rememberImeVisible()
    if (!imeVisible) {
        Column {
            Box { content() }
            SoftKeyBar()
        }
    }
    if (imeVisible) {
        Box { content() }
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/ComplementaryHost.kt")
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].kind, "complementary-if")
        self.assertEqual(findings[0].line, 7)
        self.assertEqual(findings[0].pair_line, 13)
        self.assertIn("paired with line 13", findings[0].format_diagnostic())

    def test_allows_movable_content_of_guarded_branch_swap(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun GoodMovableHost(
    useCompactUnifiedScroll: Boolean,
    body: @Composable (Modifier) -> Unit,
) {
    val currentBody by rememberUpdatedState(body)
    val movableBody = remember {
        movableContentOf<Modifier> { mod ->
            currentBody(mod)
        }
    }
    if (useCompactUnifiedScroll) {
        Column {
            movableBody(Modifier.fillMaxWidth())
        }
    } else {
        Box {
            movableBody(Modifier.fillMaxSize())
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/GoodMovableHost.kt")
        self.assertEqual(findings, [])

    def test_allows_movable_content_of_guarded_complementary_pair(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun GoodMovableComplementary(imeVisible: Boolean, body: @Composable () -> Unit) {
    val currentBody by rememberUpdatedState(body)
    val movableSlot = remember {
        movableContentOf { currentBody() }
    }
    if (imeVisible) {
        Box { movableSlot() }
    }
    if (!imeVisible) {
        Column { movableSlot() }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/GoodMovableComplementary.kt"
        )
        self.assertEqual(findings, [])

    def test_ignores_stable_sibling_chrome_and_pure_modifier_padding_scalar_branches(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun StableHost(
    imeVisible: Boolean,
    showSoftKeyBar: Boolean,
    isCompactHeight: Boolean,
    content: @Composable () -> Unit,
) {
    val spacing = if (isCompactHeight) 4.dp else 12.dp
    val pad = if (imeVisible) {
        PaddingValues(0.dp)
    } else {
        PaddingValues(bottom = 16.dp)
    }
    val mod = Modifier.then(
        if (showSoftKeyBar) {
            Modifier.padding(top = 8.dp)
        } else {
            Modifier.padding(bottom = 8.dp)
        }
    )
    Column(modifier = mod) {
        Box(modifier = Modifier.weight(1f)) {
            content()
        }
        if (showSoftKeyBar) {
            SoftKeyBar()
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/StableHost.kt")
        self.assertEqual(findings, [])

    def test_ignores_non_ui_key_dispatch_and_comments_and_strings(self) -> None:
        source = """
package app.linkpoint.viewer.ui

fun handleKey(imeVisible: Boolean): Boolean {
    // if (imeVisible) { Box {} } else { Column {} }
    val sample = "if (showSoftKeyBar) { Column {} } else { Box {} }"
    if (imeVisible) {
        return false
    } else {
        return true
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/KeyDispatch.kt")
        self.assertEqual(findings, [])

    def test_ratcheted_allowlist_passes_fails_on_new_and_fails_on_stale_entry(self) -> None:
        bad_kt = """
package app.linkpoint.viewer.ui

@Composable
fun LegacyScreen(unifiedScroll: Boolean) {
    if (unifiedScroll) {
        Column { Body() }
    } else {
        Box { Body() }
    }
}
"""
        with tempfile.TemporaryDirectory() as tmpdir:
            root = Path(tmpdir)
            ui_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            ui_dir.mkdir(parents=True)
            ci_dir = root / "tools/ci"
            ci_dir.mkdir(parents=True)
            legacy_file = ui_dir / "LegacyScreen.kt"
            legacy_file.write_text(bad_kt, encoding="utf-8")
            allowlist = ci_dir / "ime_branch_swaps_allowlist.txt"
            allowlist.write_text(
                "app/src/main/kotlin/app/linkpoint/viewer/ui/LegacyScreen.kt 1\n",
                encoding="utf-8",
            )

            # Baseline matches cleanly.
            errors, findings = checker.check_ime_branch_swaps(root, allowlist_path=allowlist)
            self.assertEqual(errors, [])
            self.assertEqual(len(findings), 1)

            # --no-allowlist mode reports the legacy site.
            no_allow_errors, _ = checker.check_ime_branch_swaps(
                root, allowlist_path=allowlist, use_allowlist=False
            )
            self.assertEqual(len(no_allow_errors), 1)
            self.assertIn("LegacyScreen.kt:6:", no_allow_errors[0])

            # Adding a new unguarded file fails with file:line diagnostic.
            new_file = ui_dir / "NewScreen.kt"
            new_file.write_text(bad_kt, encoding="utf-8")
            new_errors, _ = checker.check_ime_branch_swaps(root, allowlist_path=allowlist)
            self.assertEqual(len(new_errors), 1)
            self.assertIn("NewScreen.kt:6:", new_errors[0])
            new_file.unlink()

            # Fixing the legacy file without removing the allowlist entry fails the downward ratchet.
            legacy_file.write_text("package app.linkpoint.viewer.ui\n", encoding="utf-8")
            stale_errors, _ = checker.check_ime_branch_swaps(root, allowlist_path=allowlist)
            self.assertEqual(len(stale_errors), 1)
            self.assertIn("stale allowlist entry", stale_errors[0])

    def test_scans_extracted_compose_modules_and_enforces_module_relative_allowlist(self) -> None:
        settings_bad_kt = """
package app.linkpoint.viewer.ui

@Composable
fun AppearancePicker(unifiedScroll: Boolean) {
    if (unifiedScroll) {
        Column { PickerContent() }
    } else {
        Box { PickerContent() }
    }
}
"""
        settings_legacy_kt = """
package app.linkpoint.viewer.ui

@Composable
fun ControllerMappingDiagram(isCompactHeight: Boolean) {
    if (isCompactHeight) {
        Column { ClusterA() }
    } else {
        Row { ClusterA() }
    }
}
"""
        components_bad_kt = """
package app.linkpoint.viewer.ui.components

@Composable
fun CompactChromeScrollContract(useCompactScroll: Boolean) {
    if (useCompactScroll) {
        Column { ChromeBody() }
    } else {
        Box { ChromeBody() }
    }
}
"""
        build_studio_bad_kt = """
package app.linkpoint.viewer.ui

@Composable
fun BuildStudioInspector(imeVisible: Boolean) {
    if (imeVisible) {
        Column { InspectorBody() }
    } else {
        Box { InspectorBody() }
    }
}
"""
        with tempfile.TemporaryDirectory() as tmpdir:
            root = Path(tmpdir)
            files = {
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/AppearancePicker.kt": settings_bad_kt,
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ControllerMappingDiagram.kt": settings_legacy_kt,
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/CompactChromeScrollContract.kt": components_bad_kt,
                "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioInspector.kt": build_studio_bad_kt,
            }
            for rel, content in files.items():
                path = root / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content, encoding="utf-8")

            ci_dir = root / "tools/ci"
            ci_dir.mkdir(parents=True)
            allowlist = ci_dir / "ime_branch_swaps_allowlist.txt"
            allowlist.write_text(
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ControllerMappingDiagram.kt 1\n",
                encoding="utf-8",
            )

            findings = checker.scan_repository(root)
            self.assertEqual(
                [f.rel_path for f in findings],
                sorted(files.keys()),
            )

            errors, _ = checker.check_ime_branch_swaps(root, allowlist_path=allowlist)
            self.assertEqual(len(errors), 3, msg=errors)
            joined = "\n".join(errors)
            self.assertIn(
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/AppearancePicker.kt:6:",
                joined,
            )
            self.assertIn(
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/CompactChromeScrollContract.kt:6:",
                joined,
            )
            self.assertIn(
                "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioInspector.kt:6:",
                joined,
            )
            self.assertNotIn("ControllerMappingDiagram.kt", joined)

    def test_detects_unguarded_else_if_branch_swap(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun PickerSheet(entries: List<String>, useUnifiedScroll: Boolean) {
    if (entries.isEmpty()) {
        EmptyState()
    } else if (useUnifiedScroll) {
        Column {
            entries.forEach { EntryRow(it) }
        }
    } else {
        LazyColumn {
            items(entries) { EntryRow(it) }
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/PickerSheet.kt")
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].kind, "if-else")
        self.assertEqual(findings[0].line, 8)
        self.assertEqual(findings[0].condition, "useUnifiedScroll")

    def test_allows_movable_content_of_guarded_else_if_and_value_context_else_if(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun GuardedPickerSheet(
    entries: List<String>,
    useUnifiedScroll: Boolean,
    body: @Composable () -> Unit,
) {
    val latestBody by rememberUpdatedState(body)
    val movableBody = remember {
        movableContentOf { latestBody() }
    }
    val padding = if (entries.isEmpty()) {
        PaddingValues(0.dp)
    } else if (useUnifiedScroll) {
        PaddingValues(8.dp)
    } else {
        PaddingValues(16.dp)
    }
    if (entries.isEmpty()) {
        EmptyState()
    } else if (useUnifiedScroll) {
        Column { movableBody() }
    } else {
        Box { movableBody() }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/GuardedPickerSheet.kt"
        )
        self.assertEqual(findings, [])

    def test_detects_cross_block_complementary_if_pair_within_same_function(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun CrossBlockSheet(imeVisible: Boolean) {
    Column {
        Column {
            if (imeVisible) {
                QuickActionsBar()
            }
        }
        if (!imeVisible) {
            QuickActionsBar()
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(source, "app/src/main/kotlin/CrossBlockSheet.kt")
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].kind, "complementary-if")
        self.assertEqual(findings[0].line, 8)
        self.assertEqual(findings[0].pair_line, 12)
        self.assertEqual(findings[0].condition, "imeVisible / !imeVisible")

    def test_allows_movable_content_of_guarded_cross_block_complementary_pair(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun GuardedCrossBlockSheet(unifiedScroll: Boolean) {
    val latestHeader by rememberUpdatedState<@Composable () -> Unit> { HeaderChrome() }
    val movableHeader = remember {
        movableContentOf { latestHeader() }
    }
    if (unifiedScroll) {
        movableHeader()
    }
    LazyColumn {
        if (!unifiedScroll) {
            item {
                movableHeader()
            }
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/GuardedCrossBlockSheet.kt"
        )
        self.assertEqual(findings, [])

    def test_does_not_pair_complementary_ifs_across_separate_composable_functions(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun FirstSheet(imeVisible: Boolean) {
    Column {
        if (imeVisible) {
            CompactKeyboardBanner()
        }
    }
}

@Composable
fun SecondSheet(imeVisible: Boolean) {
    Column {
        if (!imeVisible) {
            PinnedFooterChrome()
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/SeparateSheets.kt"
        )
        self.assertEqual(findings, [])

    def test_detects_unguarded_foldable_posture_branch_swaps(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun PostureSwapSheet(
    postureKind: DevicePostureKind,
    isBookPosture: Boolean,
    foldingFeature: FoldingFeature?,
) {
    if (postureKind == DevicePostureKind.TABLETOP) {
        Column {
            TopPane()
            BottomPane()
        }
    } else {
        Row {
            TopPane()
            BottomPane()
        }
    }

    if (isBookPosture) {
        BookLayout()
    } else {
        FlatLayout()
    }

    if (foldingFeature != null) {
        FoldedBody()
    } else {
        UnfoldedBody()
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/PostureSwapSheet.kt"
        )
        self.assertEqual(len(findings), 3)
        self.assertEqual(
            [f.condition for f in findings],
            [
                "postureKind == DevicePostureKind.TABLETOP",
                "isBookPosture",
                "foldingFeature != null",
            ],
        )

    def test_allows_movable_content_of_guarded_foldable_posture_swap(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun GuardedPostureSheet(
    isTabletopPosture: Boolean,
    body: @Composable () -> Unit,
) {
    val latestBody by rememberUpdatedState(body)
    val movableBody = remember {
        movableContentOf { latestBody() }
    }
    if (isTabletopPosture) {
        Column { movableBody() }
    } else {
        Row { movableBody() }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/GuardedPostureSheet.kt"
        )
        self.assertEqual(findings, [])

    def test_live_repository_passes_baseline(self) -> None:
        errors, findings = checker.check_ime_branch_swaps(REPO_ROOT)
        self.assertEqual(errors, [], f"Live repo guardrail failed: {errors}")
        self.assertGreater(len(findings), 0)


if __name__ == "__main__":
    unittest.main()
