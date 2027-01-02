#!/usr/bin/env python3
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

    def test_enforces_zero_allowlist_on_single_module_fixture(self) -> None:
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
            screen_file = ui_dir / "LegacyScreen.kt"
            screen_file.write_text("package app.linkpoint.viewer.ui\n", encoding="utf-8")

            # Clean fixture passes with zero findings and no allowlist file.
            errors, findings = checker.check_ime_branch_swaps(root)
            self.assertEqual(errors, [])
            self.assertEqual(findings, [])

            stdout = io.StringIO()
            with redirect_stdout(stdout):
                exit_code = checker.main(["--repo-root", str(root)])
            self.assertEqual(exit_code, 0)
            self.assertIn("0 unguarded IME/compact-scroll branch swaps", stdout.getvalue())

            # Any unguarded branch swap fails immediately with file:line diagnostic.
            screen_file.write_text(bad_kt, encoding="utf-8")
            errors, findings = checker.check_ime_branch_swaps(root)
            self.assertEqual(len(findings), 1)
            self.assertEqual(len(errors), 1)
            self.assertIn("LegacyScreen.kt:6:", errors[0])

            stderr = io.StringIO()
            with redirect_stderr(stderr):
                exit_code = checker.main(["--repo-root", str(root)])
            self.assertEqual(exit_code, 1)
            self.assertIn("LegacyScreen.kt:6:", stderr.getvalue())

            # Removed allowlist CLI flags are rejected by argparse.
            for removed_flag in ("--allowlist", "--no-allowlist", "--write-allowlist"):
                with redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as ctx:
                        checker.main(["--repo-root", str(root), removed_flag])
                self.assertNotEqual(ctx.exception.code, 0)

    def test_scans_extracted_compose_modules_and_reports_all_unguarded_swaps(self) -> None:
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

            findings = checker.scan_repository(root)
            self.assertEqual(
                [f.rel_path for f in findings],
                sorted(files.keys()),
            )

            errors, _ = checker.check_ime_branch_swaps(root)
            self.assertEqual(len(errors), 4, msg=errors)
            joined = "\n".join(errors)
            self.assertIn(
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/AppearancePicker.kt:6:",
                joined,
            )
            self.assertIn(
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ControllerMappingDiagram.kt:6:",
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

    def test_allows_remember_movable_slot_overloads_in_if_else_and_complementary_if(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun MovableSlotOverloadsHost(
    useCompactScroll: Boolean,
    imeVisible: Boolean,
    cardContent: @Composable () -> Unit,
    focusController: MovableFocusController,
) {
    val zeroArgSlot = rememberMovableSlot {
        ThemedTextField(value = "", onValueChange = {})
    }
    val wrappedArgSlot = rememberMovableSlot(cardContent)
    val typedSlot = rememberMovableSlot<Modifier> { mod ->
        ThemedTextField(value = "", onValueChange = {}, modifier = mod)
    }
    val transitionSlot = rememberMovableSlot(transitionKey = useCompactScroll) { mod ->
        OutlinedTextField(value = "", onValueChange = {}, modifier = mod)
    }
    val controllerSlot = rememberMovableSlot(focusController = focusController) { mod ->
        BasicTextField(value = "", onValueChange = {}, modifier = mod)
    }
    if (useCompactScroll) {
        Column {
            zeroArgSlot()
            wrappedArgSlot()
            typedSlot(Modifier.fillMaxWidth())
            transitionSlot(Modifier.fillMaxWidth())
            controllerSlot(Modifier.fillMaxWidth())
        }
    } else {
        Row {
            zeroArgSlot()
            wrappedArgSlot()
            typedSlot(Modifier.weight(1f))
            transitionSlot(Modifier.weight(1f))
            controllerSlot(Modifier.weight(1f))
        }
    }
    if (imeVisible) {
        Box { zeroArgSlot() }
    }
    if (!imeVisible) {
        Column { zeroArgSlot() }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/MovableSlotOverloadsHost.kt"
        )
        self.assertEqual(findings, [])

    def test_detects_asymmetric_movable_slot_regardless_of_condition_name(self) -> None:
        source = """
package app.linkpoint.viewer.ui.components

@Composable
fun AdaptiveToolChrome(
    fillHeight: Boolean,
    collapsible: Boolean,
    useCompactPane: Boolean,
) {
    val movableHeaderSlot = remember { movableContentOf { HeaderChrome() } }
    val movableBodySlot = remember { movableContentOf { BodyChrome() } }
    val movableFooterSlot = remember { movableContentOf { FooterChrome() } }
    val searchSlot = rememberMovableSlot { ThemedTextField(value = "", onValueChange = {}) }

    if (fillHeight || collapsible) {
        Column {
            RawHeaderChrome()
            RawBodyChrome()
            RawFooterChrome()
        }
    } else {
        Layout {
            movableHeaderSlot()
            movableBodySlot()
            movableFooterSlot()
        }
    }

    if (useCompactPane) {
        Column { searchSlot() }
    }
    if (!useCompactPane) {
        Row { RawSearchBar() }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "viewer-ui-components/src/main/kotlin/AdaptiveToolChrome.kt"
        )
        self.assertEqual(len(findings), 2)
        self.assertEqual(findings[0].kind, "if-else")
        self.assertEqual(findings[0].reason, "asymmetric-movable")
        self.assertEqual(findings[0].condition, "fillHeight || collapsible")
        self.assertIn("movableBodySlot", findings[0].format_diagnostic())
        self.assertEqual(findings[1].kind, "complementary-if")
        self.assertEqual(findings[1].reason, "asymmetric-movable")
        self.assertIn("searchSlot", findings[1].format_diagnostic())

    def test_ignores_movable_slot_declared_inside_branch_and_forwarded_slot_argument(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun ScopedAndForwardedHost(
    loadError: String?,
    useSplitPane: Boolean,
) {
    if (loadError != null) {
        ErrorBanner(loadError)
    } else {
        val destinationBody = rememberMovableSlot {
            DestinationBody()
        }
        if (useSplitPane) {
            SplitPaneHost(primaryContent = destinationBody)
        } else {
            destinationBody()
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/ScopedAndForwardedHost.kt"
        )
        self.assertEqual(findings, [])

    def test_detects_duplicated_text_input_composables_and_same_file_wrappers(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
private fun WorldMapFloatingSearchBar(query: String, onQueryChange: (String) -> Unit) {
    Row {
        ThemedTextField(value = query, onValueChange = onQueryChange)
    }
}

@Composable
private fun OuterSearchWrapper(query: String, onQueryChange: (String) -> Unit) =
    WorldMapFloatingSearchBar(query = query, onQueryChange = onQueryChange)

@Composable
fun MapOverlay(
    placeFloatingSearchAndHudSideBySide: Boolean,
    showInlineInput: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    if (placeFloatingSearchAndHudSideBySide) {
        Row {
            WorldMapFloatingSearchBar(query = query, onQueryChange = onQueryChange)
            HudChip()
        }
    } else {
        Column {
            WorldMapFloatingSearchBar(query = query, onQueryChange = onQueryChange)
            HudChip()
        }
    }

    if (showInlineInput) {
        Box { OuterSearchWrapper(query = query, onQueryChange = onQueryChange) }
    }
    if (!showInlineInput) {
        Column { OutlinedTextField(value = query, onValueChange = onQueryChange) }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/WorldMapCanvasAndTiles.kt"
        )
        self.assertEqual(len(findings), 2)
        self.assertEqual(findings[0].kind, "if-else")
        self.assertEqual(findings[0].reason, "duplicated-text-input")
        self.assertEqual(findings[0].condition, "placeFloatingSearchAndHudSideBySide")
        self.assertIn("WorldMapFloatingSearchBar", findings[0].format_diagnostic())
        self.assertEqual(findings[1].kind, "complementary-if")
        self.assertEqual(findings[1].reason, "duplicated-text-input")
        self.assertIn("OutlinedTextField", findings[1].format_diagnostic())

    def test_ignores_value_expression_and_comment_text_inputs(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun ValueContextInputs(isWide: Boolean) {
    // if (isWide) { ThemedTextField(...) } else { TextField(...) }
    val sample = "if (isWide) { BasicTextField(...) } else { OutlinedTextField(...) }"
    val label = if (isWide) {
        "Wide"
    } else {
        "Compact"
    }
    Text(label)
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/ValueContextInputs.kt"
        )
        self.assertEqual(findings, [])

    def test_rejects_coarse_suppression_with_colocated_text_field_or_second_asymmetric_slot(
        self,
    ) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun PartiallyGuardedSheet(
    unifiedScroll: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val movableHeader = rememberMovableSlot { SheetHeader() }
    val movableFooter = rememberMovableSlot { SheetFooter() }

    if (unifiedScroll) {
        Column {
            movableHeader()
            ThemedTextField(value = query, onValueChange = onQueryChange)
        }
    } else {
        Box {
            movableHeader()
            ThemedTextField(value = query, onValueChange = onQueryChange)
        }
    }

    if (unifiedScroll) {
        Column {
            movableHeader()
            movableFooter()
        }
    } else {
        Box {
            movableHeader()
            RawFooter()
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/PartiallyGuardedSheet.kt"
        )
        self.assertEqual(len(findings), 2)
        self.assertEqual(findings[0].reason, "duplicated-text-input")
        self.assertIn("ThemedTextField", findings[0].format_diagnostic())
        self.assertEqual(findings[1].reason, "asymmetric-movable")
        self.assertIn("movableFooter", findings[1].format_diagnostic())

    def test_detects_compact_scroll_and_unified_list_alias_stems(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun AliasScrollSheet(
    isUnifiedChromeScroll: Boolean,
    useUnifiedCompactList: Boolean,
    useNonLazyCompactColumn: Boolean,
) {
    if (isUnifiedChromeScroll) {
        Column {
            HeaderChrome()
            TranscriptList()
        }
    } else if (useUnifiedCompactList) {
        TranscriptList()
    } else {
        Column {
            HeaderChrome()
            TranscriptList()
        }
    }

    if (useNonLazyCompactColumn) {
        Column { TranscriptRows() }
    } else {
        ResponsiveLazyColumn { TranscriptRows() }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/AliasScrollSheet.kt"
        )
        self.assertEqual(len(findings), 3)
        self.assertEqual(
            [f.condition for f in findings],
            ["isUnifiedChromeScroll", "useUnifiedCompactList", "useNonLazyCompactColumn"],
        )

    def test_recognizes_all_live_remember_movable_slot_declarations(self) -> None:
        discovered = 0
        for rel_root in checker.discover_production_kotlin_roots(REPO_ROOT):
            root_dir = REPO_ROOT / rel_root
            if not root_dir.is_dir():
                continue
            for kt_file in sorted(root_dir.rglob("*.kt")):
                source = kt_file.read_text(encoding="utf-8")
                if "rememberMovableSlot" not in source:
                    continue
                masked = checker.mask_kotlin_strings_and_comments_fast(source)
                brace_map = checker._build_delimiter_map(masked, checker._BRACE_RE, "{")
                for name, decl_pos, _, _ in checker._find_movable_declarations(masked, brace_map):
                    snippet = masked[decl_pos : decl_pos + 120]
                    if "rememberMovableSlot" in snippet:
                        discovered += 1
        self.assertGreaterEqual(discovered, 23)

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

    def test_detects_generic_content_slot_swaps_on_is_compact_is_constrained_and_stack_predicates(
        self,
    ) -> None:
        source = """
package app.linkpoint.viewer.ui.components

@Composable
fun GenericAdaptiveContainers(
    isCompact: Boolean,
    effectiveMetrics: PaneMetrics,
    stackControls: Boolean,
    content: @Composable (Modifier) -> Unit,
) {
    if (!isCompact) {
        Row { content(Modifier.weight(1f)) }
    } else {
        Column { content(Modifier.fillMaxWidth()) }
    }

    if (effectiveMetrics.isConstrained) {
        Box(modifier = Modifier.fillMaxSize()) { content(Modifier) }
    } else {
        content(Modifier)
    }

    if (stackControls) {
        Column { content(Modifier.fillMaxWidth()) }
    } else {
        Row { content(Modifier.weight(1f)) }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "viewer-ui-components/src/main/kotlin/GenericAdaptiveContainers.kt"
        )
        self.assertEqual(len(findings), 3)
        self.assertEqual([f.reason for f in findings], ["content-slot-swap"] * 3)
        self.assertEqual(
            [f.condition for f in findings],
            ["!isCompact", "effectiveMetrics.isConstrained", "stackControls"],
        )

    def test_allows_guarded_generic_content_slot_and_single_tree_modifiers(self) -> None:
        source = """
package app.linkpoint.viewer.ui.components

@Composable
fun SafeAdaptiveContainers(
    isCompact: Boolean,
    effectiveMetrics: PaneMetrics,
    stackControls: Boolean,
    modifier: Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val currentContent = rememberUpdatedState(content)
    val movableSlot = remember {
        movableContentOf<Modifier> { slotMod -> currentContent.value(slotMod) }
    }
    if (!isCompact) {
        Row { movableSlot(Modifier.weight(1f)) }
    } else {
        Column { movableSlot(Modifier.fillMaxWidth()) }
    }

    Box(modifier = if (effectiveMetrics.isConstrained) modifier else Modifier) {
        content(Modifier)
    }

    val spacing = if (stackControls) 4.dp else 12.dp
    Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
        Text("Read-only badge")
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "viewer-ui-components/src/main/kotlin/SafeAdaptiveContainers.kt"
        )
        self.assertEqual(findings, [])

    def test_detects_themed_search_and_inline_text_field_branch_swaps_and_local_lambdas(
        self,
    ) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun SearchAndInlineForms(
    stackSearchControls: Boolean,
    isCompact: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val searchFieldBlock: @Composable (Modifier) -> Unit = { fieldModifier ->
        ThemedSearchTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = fieldModifier,
        )
    }
    if (stackSearchControls) {
        Column {
            searchFieldBlock(Modifier.fillMaxWidth())
            SearchButton()
        }
    } else {
        Row {
            searchFieldBlock(Modifier.weight(1f))
            SearchButton()
        }
    }

    if (isCompact) {
        Column {
            LinkpointInlineTextField(value = query, onValueChange = onQueryChange)
        }
    } else {
        Row {
            LinkpointInlineTextField(value = query, onValueChange = onQueryChange)
        }
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "feature-social/src/main/kotlin/SearchAndInlineForms.kt"
        )
        self.assertEqual(len(findings), 2)
        self.assertEqual([f.reason for f in findings], ["duplicated-text-input"] * 2)
        self.assertIn("searchFieldBlock", findings[0].format_diagnostic())
        self.assertIn("LinkpointInlineTextField", findings[1].format_diagnostic())

    def test_allows_movable_reflow_row_or_column_for_search_and_inline_text_fields(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun SafeSearchAndInlineForms(
    stackSearchControls: Boolean,
    isCompact: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val searchFieldBlock: @Composable (Modifier) -> Unit = { fieldModifier ->
        ThemedSearchTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = fieldModifier,
        )
    }
    MovableReflowRowOrColumn(
        useRow = !stackSearchControls,
        primaryContent = searchFieldBlock,
        secondaryContent = { btnMod -> SearchButton(btnMod) },
    )
    MovableReflowRowOrColumn(
        useRow = !isCompact,
        primaryContent = { mod ->
            LinkpointInlineTextField(value = query, onValueChange = onQueryChange, modifier = mod)
        },
        secondaryContent = { btnMod -> SubmitButton(btnMod) },
    )
}
"""
        findings = checker.analyze_kotlin_source(
            source, "feature-social/src/main/kotlin/SafeSearchAndInlineForms.kt"
        )
        self.assertEqual(findings, [])

    def test_detects_expanded_ime_predicates_in_if_else_and_complementary_if(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun ExpandedImeIfScreen(
    imeOpen: Boolean,
    imeActive: Boolean,
    imeBottomPx: Int,
    imeBottomInsetPx: Int,
) {
    if (imeOpen) {
        CompactInventoryBody()
    } else {
        FullInventoryBody()
    }

    if (imeActive) {
        ActiveImeComposer()
    }
    if (!imeActive) {
        IdleComposer()
    }

    if (imeBottomPx > 0) {
        Column { ContactsList() }
    } else {
        Box { ContactsList() }
    }

    if (imeBottomInsetPx > 0) {
        CompactTranscript()
    } else {
        FullTranscript()
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/ExpandedImeIfScreen.kt"
        )
        self.assertEqual(len(findings), 4)
        self.assertEqual(
            [f.kind for f in findings],
            ["if-else", "complementary-if", "if-else", "if-else"],
        )
        self.assertEqual(
            [f.condition for f in findings],
            [
                "imeOpen",
                "imeActive / !imeActive",
                "imeBottomPx > 0",
                "imeBottomInsetPx > 0",
            ],
        )

    def test_detects_subject_and_subjectless_when_branch_swaps_without_any_if(self) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun WhenOnlyImeScreen(
    imeOpen: Boolean,
    imeActive: Boolean,
    imeBottomPx: Int,
    imeBottomInsetPx: Int,
    items: List<String>,
) {
    when (imeOpen) {
        true -> Column {
            items.forEach { entry ->
                Row { Text(entry) }
            }
        }
        false -> Box {
            FullHeader()
            items.forEach { entry ->
                Row { Text(entry) }
            }
        }
    }

    when (imeActive) {
        true -> {
            CompactActivePane()
        }
        false -> {
            ExpandedIdlePane()
        }
    }

    when {
        imeBottomPx > 0 -> CompactContactsPane()
        else -> ExpandedContactsPane()
    }

    when {
        imeBottomInsetPx > 0 -> {
            CompactInsetPane()
        }
        else -> {
            FullInsetPane()
        }
    }
}
"""
        self.assertNotIn("if", source)
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/WhenOnlyImeScreen.kt"
        )
        self.assertEqual(len(findings), 4)
        self.assertEqual([f.kind for f in findings], ["when", "when", "when", "when"])
        self.assertEqual(
            [f.condition for f in findings],
            ["imeOpen", "imeActive", "imeBottomPx > 0", "imeBottomInsetPx > 0"],
        )

    def test_allows_movable_content_of_guarded_when_and_ignores_value_context_and_non_ui_when(
        self,
    ) -> None:
        source = """
package app.linkpoint.viewer.ui

@Composable
fun SafeWhenScreen(
    imeOpen: Boolean,
    imeActive: Boolean,
    imeBottomPx: Int,
    imeBottomInsetPx: Int,
    body: @Composable () -> Unit,
) {
    val latestBody by rememberUpdatedState(body)
    val movableBody = remember {
        movableContentOf { latestBody() }
    }
    val movableSlot = rememberMovableSlot {
        ThemedTextField(value = "", onValueChange = {})
    }

    val bottomPadding = when {
        imeBottomInsetPx > 0 -> PaddingValues(0.dp)
        imeBottomPx > 0 -> PaddingValues(4.dp)
        else -> PaddingValues(16.dp)
    }

    val label = when (imeOpen) {
        true -> "Open"
        false -> "Closed"
    }

    when (imeOpen) {
        true -> Column { movableBody() }
        false -> Box { movableBody() }
    }

    when {
        imeActive -> {
            Column { movableSlot() }
        }
        else -> {
            Row { movableSlot() }
        }
    }

    Text(label)
}

fun resolveClearance(
    imeActive: Boolean,
    imeBottomPx: Float,
    imeBottomInsetPx: Int,
): Int {
    val isImeOpen = imeActive || imeBottomPx > 0f
    return when {
        isImeOpen -> 0
        imeBottomInsetPx > 0 -> 4
        else -> 16
    }
}
"""
        findings = checker.analyze_kotlin_source(
            source, "app/src/main/kotlin/SafeWhenScreen.kt"
        )
        self.assertEqual(findings, [])

    def test_live_repository_passes_baseline(self) -> None:
        errors, findings = checker.check_ime_branch_swaps(REPO_ROOT)
        self.assertEqual(errors, [], f"Live repo guardrail failed: {errors}")
        self.assertEqual(findings, [])


if __name__ == "__main__":
    unittest.main()
