package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

/**
 * Unit and source-contract tests for WCAG 2.2 SC 1.4.4 (Resize Text) and SC 1.4.10 (Reflow)
 * guarantees across Linkpoint's shared panels, headers, lists, and diagnostics surfaces.
 */
class ReflowAndOverflowUiTest {

    private fun repoRootDir(): File = UiSourceRootManifest.resolveRepoRoot()

    private fun readUiSource(file: File): String = file.readText()

    private fun uiFile(relativePath: String): String {
        // Production UI files moved across feature/viewer modules during
        // modularization; search every module's ui root (app first, per
        // DEFAULT_ANDROID_MODULES ordering) instead of only the app root.
        val repoRoot = repoRootDir()
        val file = KotlinPackageSourceLookup.androidModules(repoRoot)
            .asSequence()
            .map { module ->
                File(repoRoot, "$module/src/main/kotlin/app/linkpoint/viewer/ui/$relativePath")
            }
            .firstOrNull { it.isFile }
            ?: error("Could not locate UI source file: $relativePath (cwd=${File(".").absolutePath})")
        return readUiSource(file)
    }

    @Test
    fun shouldCollapseHeaderActionsCollapsesOnCompactViewportOrLargeFontScale() {
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 320, fontScale = 1.0f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 360, fontScale = 1.0f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 419, fontScale = 1.0f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 420, fontScale = 1.0f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 719, fontScale = 1.0f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 480, fontScale = 1.35f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 768, fontScale = 1.5f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 800, fontScale = 1.5f))
        assertTrue(shouldCollapseHeaderActions(screenWidthDp = 840, fontScale = 2.0f))
    }

    @Test
    fun shouldCollapseHeaderActionsStaysExpandedOnWideViewportAtNormalFontScale() {
        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 720, fontScale = 1.0f))
        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 768, fontScale = 1.0f))
        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 800, fontScale = 1.0f))
        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 840, fontScale = 1.0f))
        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 840, fontScale = 1.3f))
        assertFalse(shouldCollapseHeaderActions(screenWidthDp = 1280, fontScale = 1.15f))
    }

    @Test
    fun overflowMenuActionDefaultsPreserveSafeNonDestructiveEnabledState() {
        var clicked = false
        val action = OverflowMenuAction(
            label = "Profile",
            onClick = { clicked = true },
        )
        assertTrue(action.enabled)
        assertFalse(action.destructive)
        action.onClick()
        assertTrue(clicked)
    }

    @Test
    fun themedToolPanelSupportsOptInScrollableBodyAndWrappedTitles() {
        val src = KotlinPackageSourceLookup.readPackageSource(
            moduleDir = "viewer-ui-components",
            packageName = "app.linkpoint.viewer.ui.components",
            symbolName = "ThemedToolPanel",
        )
        assertTrue(
            "ThemedToolPanel must expose scrollableBody: Boolean = false",
            src.contains("scrollableBody: Boolean = false"),
        )
        assertTrue(
            "ThemedToolPanel must apply verticalScroll when scrollableBody is enabled",
            src.contains(".verticalScroll(rememberScrollState())"),
        )
        assertTrue(
            "ThemedToolPanel title must allow wrapping to 2 lines",
            src.contains("maxLines = 2"),
        )
    }

    @Test
    fun sharedOverflowMenuAndFlowActionRowAreDefinedInAccessibleControls() {
        val src = uiFile("components/AccessibleToggleAndMenuControls.kt")
        assertTrue(src.contains("fun ThemedOverflowActionMenu("))
        assertTrue(src.contains("fun ThemedFlowActionRow("))
        assertTrue(src.contains("minimumInteractiveComponentSize()"))
        assertTrue(src.contains("FlowRow("))
    }

    @Test
    fun rootHeaderOverflowAndLcarsIntrinsicHeightContractsHold() {
        val src = listOf("RootHeaderActions.kt", "RootLcarsShell.kt").joinToString("\n", transform = ::uiFile)
        val lcarsPrimitivesSrc = uiFile("components/LcarsPrimitives.kt")
        assertTrue(src.contains("shouldCollapseHeaderActions("))
        // Three-slot header tags (topbar_sound_button, topbar_account_hub_button, account_hub_*,
        // sound_sheet_master_mute_toggle) and removal of legacy topbar_balance_pill /
        // topbar_more_actions_button are verified behaviorally in HeaderThreeSlotAndSixTabRailContractTest.
        assertTrue(lcarsPrimitivesSrc.contains(".height(IntrinsicSize.Min)"))
        assertFalse(
            "LcarsSplitFrameShell must not hard-clip its top bar to .height(58.dp)",
            src.contains(".height(58.dp)"),
        )
    }

    @Test
    fun peopleScreensEliminateHorizontalScrollActionTraps() {
        val src = listOf(
            "PeopleScreens.kt",
            "PeopleFriendsTab.kt",
            "PeopleRadarTab.kt",
            "PeopleRadarPlotCanvas.kt",
            "PeopleRadarListSections.kt",
        ).joinToString("\n") { uiFile(it) }
        assertEquals(
            "PeopleScreens.kt must not use raw horizontalScroll (segmented strip migrated " +
                "to a focus-safe primitive); friend/radar action strips use ThemedFlowActionRow",
            0,
            src.split(".horizontalScroll(").size - 1,
        )
        assertTrue(src.contains("ThemedFlowActionRow("))
        // Friend rows tag via testTagForPersonId("friend_more", id) -> friend_more_<id>.
        assertTrue(src.contains("testTagForPersonId(\"friend_more\""))
        assertTrue(src.contains("radar_selected_action_bar"))
    }

    @Test
    fun voiceAndErrorRecoveryPanelsAvoidNestedScrollTraps() {
        val voiceSrc = listOf(
            "VoiceUi.kt",
            "VoiceControlsSheet.kt",
            "ChatVoiceBar.kt",
        ).joinToString("\n") { uiFile(it) }
        assertTrue(voiceSrc.contains("scrollableBody = true"))
        assertFalse(
            "VoiceControlsSheet must not nest a LazyColumn inside a vertically scrollable panel",
            voiceSrc.contains("LazyColumn("),
        )
        assertTrue(voiceSrc.contains("ThemedFlowActionRow("))

        val errorSrc = uiFile("ErrorRecoveryComponents.kt")
        assertFalse(
            "ErrorRecoveryModal must not nest a LazyColumn inside a verticalScroll dialog",
            errorSrc.contains("LazyColumn("),
        )
        assertTrue(errorSrc.contains("ThemedFlowActionRow("))
    }

    @Test
    fun worldDiagnosticsAndGridSplashAvoidNestedScrollTraps() {
        val splashSrc = uiFile("GridSplashPanel.kt")
        assertFalse(
            "GridSplashPanel tab strip must use FlowRow instead of horizontalScroll",
            splashSrc.contains(".horizontalScroll("),
        )
        assertTrue(splashSrc.contains("grid_splash_web_dialog"))
        assertTrue(splashSrc.contains("grid_splash_open_button"))
        assertTrue(splashSrc.contains("grid_destinations_open_button"))
    }

    @Test
    fun bugReportAndTeleportAndMapReflowContractsHold() {
        val bugSrc = uiFile("BugReportUi.kt")
        assertTrue(bugSrc.contains("scrollableBody = true"))
        assertTrue(bugSrc.contains("shell_bug_report_inspect_full_stack_trace"))
        assertTrue(bugSrc.contains("shell_bug_report_inspect_full_3d_scene_report"))
        assertTrue(bugSrc.contains("ThemedFlowActionRow("))

        val teleportSrc = uiFile("crystal/TeleportModalSheet.kt")
        assertTrue(teleportSrc.contains("FlowRow("))
        assertTrue(teleportSrc.contains("ThemedFlowActionRow("))
        assertFalse(
            "TeleportModalSheet must not hardcode 10.sp milestone labels",
            teleportSrc.contains("10.sp"),
        )

        val mapSrc = KotlinPackageSourceLookup.readSymbolSource("app", "app.linkpoint.viewer.ui", "MapDestinationBar")
        assertTrue(mapSrc.contains("ThemedFlowActionRow("))
    }

    private fun scanHorizontalScrollCounts(files: List<Pair<String, File>>): Map<String, Int> {
        val actualCounts = linkedMapOf<String, Int>()
        for ((relPath, file) in files) {
            val occurrences = readUiSource(file).split(".horizontalScroll(").size - 1
            if (occurrences > 0) {
                actualCounts[relPath] = occurrences
            }
        }
        return actualCounts
    }

    @Test
    fun horizontalScrollIsRestrictedToDocumentedNonChipAllowlistAcrossUiTree() {
        // Explicit allowlist of verified raw horizontalScroll sites across all manifest
        // ui_kotlin_source_roots (WCAG 2.2 SC 1.4.10 Reflow guardrail).
        // Compact focusable strips must use LinkpointHorizontalScrollStrip (or ThemedFlowActionRow).
        val allowlist: Map<String, Int> = linkedMapOf(
            // Classic Win95 menu bar strip
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ClassicWin95Shell.kt" to 1,
            // Desktop chrome menu/dock strips
            "app/src/main/kotlin/app/linkpoint/viewer/ui/DesktopMenuBar.kt" to 1,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/DesktopTaskbar.kt" to 1,
            // Monospace LSL script source code editor (lsl_source_input)
            "app/src/main/kotlin/app/linkpoint/viewer/ui/LslScriptEditorDialog.kt" to 1,
            // Pip-Boy inventory inspector action strip (PipBoyInspectorActionButton wires linkpointBringIntoViewOnFocus)
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryInspectorPane.kt" to 1,
            // Build studio PBR color cards horizontal strip
            "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioPbrColorCards.kt" to 1,
            // Offline hub inventory filter strip & folder breadcrumb trails
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/OfflineInventoryTab.kt" to 3,
            // Pip-Boy inventory command bar strip
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryCommandBar.kt" to 1,
            // Non-interactive monospace diff line scroller
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/LslScriptRevisionHistorySheet.kt" to 1,
            // Non-interactive large-font domain text scroller
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/MediaFilterDialogs.kt" to 1,
            // Shared adaptive compact nav bar primitives
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/ShellChromePrimitives.kt" to 2,
            // Shared FocusableHorizontalStrip primitive
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/SharedFeaturePrimitives.kt" to 1,
            // Shared focus-safe horizontal scroll strip primitive (LinkpointHorizontalScrollStrip)
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/AccessibleFocusAndTextField.kt" to 1,
            // Shared ThemedSegmentedSubViewBar scroll-mode primitive
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedSegmentedSubViewBar.kt" to 1,
        )

        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val actualCounts = scanHorizontalScrollCounts(uiFiles)

        assertEquals(
            "Only documented raw horizontalScroll sites are permitted across manifest UI roots. " +
                "Migrate focusable strips to LinkpointHorizontalScrollStrip or ThemedFlowActionRow.",
            allowlist,
            actualCounts,
        )
    }

    private fun extractLinkpointHorizontalScrollStripBlocks(src: String): List<String> {
        val blocks = mutableListOf<String>()
        val marker = "LinkpointHorizontalScrollStrip("
        var searchFrom = 0
        while (true) {
            val pos = src.indexOf(marker, startIndex = searchFrom)
            if (pos < 0) break
            var i = pos + marker.length
            var parenDepth = 1
            while (i < src.length && parenDepth > 0) {
                when (src[i]) {
                    '(' -> parenDepth++
                    ')' -> parenDepth--
                }
                i++
            }
            while (i < src.length && src[i].isWhitespace()) {
                i++
            }
            if (i < src.length && src[i] == '{') {
                val blockStart = i
                var braceDepth = 1
                i++
                while (i < src.length && braceDepth > 0) {
                    when (src[i]) {
                        '{' -> braceDepth++
                        '}' -> braceDepth--
                    }
                    i++
                }
                blocks += src.substring(blockStart, i)
            }
            searchFrom = i
        }
        return blocks
    }

    private fun hasUnguardedCustomChildInsideHorizontalScrollStrip(src: String): Boolean = extractLinkpointHorizontalScrollStripBlocks(src).any { block ->
        val hasCustomFocusableChild = (".selectable(" in block) || (".audioClickable(" in block)
        hasCustomFocusableChild && ("linkpointBringIntoViewOnFocus" !in block)
    }

    private fun scanHorizontalScrollFocusAutoScrollViolations(
        files: List<Pair<String, File>>,
        exemptFiles: Set<String> = emptySet(),
    ): Pair<List<String>, List<String>> {
        val missingFocusAutoScroll = mutableListOf<String>()
        val missingCustomChildFocusAutoScroll = mutableListOf<String>()
        for ((relPath, file) in files) {
            val src = readUiSource(file)
            if (relPath !in exemptFiles && src.split(".horizontalScroll(").size > 1) {
                val hasFocusAutoScroll = ("LinkpointHorizontalScrollStrip" in src) ||
                    ("linkpointBringIntoViewOnFocus" in src) ||
                    ("BringIntoViewRequester" in src)
                if (!hasFocusAutoScroll) {
                    missingFocusAutoScroll += relPath
                }
            }
            if ("LinkpointHorizontalScrollStrip(" in src && hasUnguardedCustomChildInsideHorizontalScrollStrip(src)) {
                missingCustomChildFocusAutoScroll += relPath
            }
        }
        return missingFocusAutoScroll to missingCustomChildFocusAutoScroll
    }

    @Test
    fun everyHorizontalScrollFileWiresFocusAutoScroll() {
        // Dedicated allowlist for non-interactive text scrollers and helper-delegated strips
        // (PipBoyInspectorActionButton in PipBoyInventoryParityHelpers.kt wires linkpointBringIntoViewOnFocus).
        val nonInteractiveOrHelperWiredAllowlist = setOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryInspectorPane.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/LslScriptRevisionHistorySheet.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/MediaFilterDialogs.kt",
        )
        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val (missingFocusAutoScroll, missingCustomChildFocusAutoScroll) =
            scanHorizontalScrollFocusAutoScrollViolations(uiFiles, nonInteractiveOrHelperWiredAllowlist)

        assertEquals(
            "Every UI file using .horizontalScroll(...) must use LinkpointHorizontalScrollStrip, " +
                "linkpointBringIntoViewOnFocus, or BringIntoViewRequester so D-pad focus stays visible.",
            emptyList<String>(),
            missingFocusAutoScroll,
        )
        assertEquals(
            "Every LinkpointHorizontalScrollStrip block defining custom .selectable(...) or " +
                ".audioClickable(...) children must wire linkpointBringIntoViewOnFocus.",
            emptyList<String>(),
            missingCustomChildFocusAutoScroll,
        )
    }

    @Test
    fun horizontalScrollStripGuardFlagsUnguardedCustomChildrenAndAllowsGuardedOrSharedChips() {
        val unguardedSelectable = """
            LinkpointHorizontalScrollStrip(modifier = Modifier.fillMaxWidth()) {
                ThemedSurface(modifier = Modifier.selectable(selected = true, onClick = {})) {}
            }
        """.trimIndent()
        val unguardedAudioClickable = """
            LinkpointHorizontalScrollStrip(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.audioClickable(onClick = {})) {}
            }
        """.trimIndent()
        val guardedCustomChild = """
            LinkpointHorizontalScrollStrip(modifier = Modifier.fillMaxWidth()) {
                ThemedSurface(
                    modifier = Modifier
                        .linkpointBringIntoViewOnFocus()
                        .selectable(selected = true, onClick = {}),
                ) {}
            }
        """.trimIndent()
        val sharedChipStripWithExternalAudioClickable = """
            LinkpointHorizontalScrollStrip(modifier = Modifier.fillMaxWidth()) {
                ThemedChip(selected = true, onClick = {}, label = { Text("All") })
            }
            Box(modifier = Modifier.audioClickable(onClick = {})) {}
        """.trimIndent()

        assertTrue(
            "Unguarded .selectable(...) inside LinkpointHorizontalScrollStrip must be flagged",
            hasUnguardedCustomChildInsideHorizontalScrollStrip(unguardedSelectable),
        )
        assertTrue(
            "Unguarded .audioClickable(...) inside LinkpointHorizontalScrollStrip must be flagged",
            hasUnguardedCustomChildInsideHorizontalScrollStrip(unguardedAudioClickable),
        )
        assertFalse(
            "Custom child with linkpointBringIntoViewOnFocus must pass",
            hasUnguardedCustomChildInsideHorizontalScrollStrip(guardedCustomChild),
        )
        assertFalse(
            "Shared ThemedChip strip with unrelated .audioClickable(...) outside the strip must pass",
            hasUnguardedCustomChildInsideHorizontalScrollStrip(sharedChipStripWithExternalAudioClickable),
        )
    }

    private fun scanUiCounts(
        files: List<Pair<String, File>>,
        counter: (String) -> Int,
    ): Map<String, Int> {
        val actualCounts = linkedMapOf<String, Int>()
        for ((relPath, file) in files) {
            val violations = counter(readUiSource(file))
            if (violations > 0) {
                actualCounts[relPath] = violations
            }
        }
        return actualCounts
    }

    @Test
    fun fixedRowBlocksDoNotHoldThreeOrMoreThemedButtons() {
        // Zero-allowlist guardrail across all manifest ui_kotlin_source_roots
        // (WCAG 2.2 SC 1.4.10 Reflow guardrail).
        // New 3+ button action bars (including conditional if branches) must use
        // ThemedFlowActionRow or AdaptiveCardActionBar instead of Row.
        val allowlist: Map<String, Int> = emptyMap()

        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val actualCounts = scanUiCounts(uiFiles, ::countFixedRowsWithThreeOrMoreThemedButtons)

        assertEquals(
            "Non-wrapping Row blocks holding 3+ ThemedButton controls (including conditional if branches) " +
                "are disallowed across UI roots. Migrate action bars to ThemedFlowActionRow.",
            allowlist,
            actualCounts,
        )
    }

    @Test
    fun fixedRowBlocksDoNotHoldThreeOrMoreThemedChips() {
        // Explicit allowlist of pre-existing fixed multi-chip Row sites across all manifest
        // ui_kotlin_source_roots (WCAG 2.2 SC 1.4.10 Reflow guardrail).
        // New 3+ chip (ThemedChip / ThemedHudChip) or loop-generated chip strips must use
        // ThemedFlowActionRow instead of a plain Row.
        val allowlist: Map<String, Int> = linkedMapOf(
            // 1: Pre-existing 4-glyph physical gamepad button grid rows
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ControllerMappingDiagram.kt" to 1,
            // 1: Pre-existing extracted-module marketplace listing chip row
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/MarketplaceListingsView.kt" to 1,
            // 2: Pre-existing extracted-module vehicle cockpit chip rows
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/VehicleCockpitOverlay.kt" to 2,
        )

        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val actualCounts = scanUiCounts(uiFiles, ::countFixedRowsWithThreeOrMoreThemedChips)

        assertEquals(
            "Non-wrapping Row blocks holding 3+ ThemedChip/ThemedHudChip controls or chip loops " +
                "are disallowed across UI roots. Migrate chip rows to ThemedFlowActionRow.",
            allowlist,
            actualCounts,
        )
    }

    @Test
    fun unweightedFixedRowBlocksDoNotHoldTwoOrMoreActionOrChipControls() {
        // Two-control unweighted Row guardrail across all manifest ui_kotlin_source_roots
        // (WCAG 2.2 SC 1.4.4 / SC 1.4.10). Any non-scrolling unweighted Row holding 2+
        // ThemedButton, ThemedChip, or ThemedHudChip controls must use ThemedFlowActionRow
        // so labels wrap cleanly at 320.dp width and 200% font scale.
        // Rows with Modifier.weight(...) children or documented horizontalScroll are exempt.
        val allowlist: Map<String, Int> = linkedMapOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldTouchCockpit.kt" to 1,
            "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/FloorplanEditorDialog.kt" to 1,
        )

        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val actualCounts = scanUiCounts(uiFiles, ::countUnweightedFixedRowsWithTwoOrMoreControls)

        assertEquals(
            "Unweighted non-scrolling Row blocks holding 2+ ThemedButton/ThemedChip/ThemedHudChip " +
                "controls are disallowed across UI roots. Migrate action/chip bars to ThemedFlowActionRow.",
            allowlist,
            actualCounts,
        )
    }

    @Test
    fun fixedRowBlocksDoNotHoldMixedControlsOrDenseIconStrips() {
        // Ratcheted WCAG 2.2 SC 1.4.4 / SC 1.4.10 Reflow guardrail across all manifest
        // ui_kotlin_source_roots.
        // Non-wrapping Row blocks (excluding documented horizontalScroll docks and homogeneous
        // button-only/chip-only rows covered by their dedicated guardrails) must not hold 3+
        // non-icon controls, 4+ total mixed controls, 4+ icon buttons, or 3+ icon buttons
        // (including ThemedFilledTonalIconButton) beside weighted content. Migrate to
        // AdaptiveContentActionRow, AdaptiveCoordinateInputGroup, or ThemedFlowActionRow.
        val allowlist: Map<String, Int> = linkedMapOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/HopItineraryPanel.kt" to 1,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/QuickPrefsEditMode.kt" to 1,
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/DocumentAudioReaderUi.kt" to 1,
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/InventorySharePickerSheet.kt" to 1,
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/AutoReplaceSettingsScreen.kt" to 1,
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/BomLayerCards.kt" to 1,
        )

        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val actualCounts = scanUiCounts(uiFiles, ::countFixedRowsWithMixedControlsOrDenseIcons)

        assertEquals(
            "Non-wrapping Row blocks holding 3+ non-icon controls, 4+ mixed controls, or 4+ icon buttons " +
                "are disallowed across UI roots. Migrate to AdaptiveContentActionRow, AdaptiveCoordinateInputGroup, " +
                "or ThemedFlowActionRow.",
            allowlist,
            actualCounts,
        )
    }

    @Test
    fun singleLineTextsSpecifyEllipsisOverflowAcrossUiTree() {
        // Zero-allowlist check of bounded maxLines >= 1 Text/BasicText calls without explicit
        // ellipsis overflow across all manifest ui_kotlin_source_roots.
        // Must remain empty: every bounded maxLines Text or BasicText call across buttons, chips,
        // surfaces, banners, sheets, and rows must specify an explicit ellipsis overflow
        // (TextOverflow.Ellipsis, TextOverflow.StartEllipsis, or TextOverflow.MiddleEllipsis).
        val allowlist: Map<String, Int> = emptyMap()

        val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles()
        assertTrue("Expected at least one UI Kotlin file across manifest roots", uiFiles.isNotEmpty())
        val actualCounts = scanUiCounts(uiFiles, ::countUnellipsizedSingleLineTexts)

        assertEquals(
            "Every Text/BasicText(..., maxLines = <N >= 1>) call across UI source roots must set " +
                "overflow = TextOverflow.Ellipsis (or StartEllipsis/MiddleEllipsis) to prevent " +
                "mid-glyph clipping on compact viewports.",
            allowlist,
            actualCounts,
        )
    }

    @Test
    fun migratedReflowScannersDetectViolationsInExtractedModuleRoots() {
        val tempRepo = Files.createTempDirectory("reflow-multi-root").toFile()
        try {
            File(tempRepo, "tools/ci").mkdirs()
            File(tempRepo, UiSourceRootManifest.MANIFEST_REL_PATH).writeText(
                """
                {
                  "ui_kotlin_source_roots": [
                    "app/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-extracted/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )
            val appUiDir = File(tempRepo, "app/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }
            val extractedUiDir = File(tempRepo, "feature-extracted/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }
            File(appUiDir, "CleanAppScreen.kt").writeText("package app.linkpoint.viewer.ui\nfun CleanAppScreen() = Unit\n")
            val badRelPath = "feature-extracted/src/main/kotlin/app/linkpoint/viewer/ui/BadReflowScreen.kt"
            File(extractedUiDir, "BadReflowScreen.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                fun BadReflowScreen() {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        ThemedChip(selected = false, onClick = {}, label = "One")
                    }
                    Row {
                        ThemedButton(onClick = {}) { Text("A") }
                        ThemedButton(onClick = {}) { Text("B") }
                        ThemedButton(onClick = {}) { Text("C") }
                    }
                    Row {
                        ThemedChip(selected = false, onClick = {}, label = "1")
                        ThemedChip(selected = false, onClick = {}, label = "2")
                        ThemedChip(selected = false, onClick = {}, label = "3")
                    }
                    Row {
                        ThemedButton(onClick = {}) { Text("Save") }
                        ThemedButton(onClick = {}) { Text("Cancel") }
                    }
                    Row {
                        ThemedIconButton(onClick = {}) {}
                        ThemedIconButton(onClick = {}) {}
                        ThemedIconButton(onClick = {}) {}
                        ThemedIconButton(onClick = {}) {}
                    }
                    Text(text = "Clipped", maxLines = 1)
                }
                """.trimIndent(),
            )

            val uiFiles = UiSourceRootManifest.listRepoRelativeUiKotlinFiles(tempRepo)
            assertEquals(mapOf(badRelPath to 1), scanHorizontalScrollCounts(uiFiles))
            val (missingFocus, _) = scanHorizontalScrollFocusAutoScrollViolations(uiFiles)
            assertEquals(listOf(badRelPath), missingFocus)
            assertEquals(mapOf(badRelPath to 1), scanUiCounts(uiFiles, ::countFixedRowsWithThreeOrMoreThemedButtons))
            assertEquals(mapOf(badRelPath to 1), scanUiCounts(uiFiles, ::countFixedRowsWithThreeOrMoreThemedChips))
            assertTrue(badRelPath in scanUiCounts(uiFiles, ::countUnweightedFixedRowsWithTwoOrMoreControls))
            assertEquals(mapOf(badRelPath to 1), scanUiCounts(uiFiles, ::countFixedRowsWithMixedControlsOrDenseIcons))
            assertEquals(mapOf(badRelPath to 1), scanUiCounts(uiFiles, ::countUnellipsizedSingleLineTexts))
        } finally {
            tempRepo.deleteRecursively()
        }
    }

    @Test
    fun multiButtonRowScannerDetectsThreeButtonRowAndAllowsFlowActionRow() {
        val offending = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedButton(onClick = {}) { Text("A") }
                ThemedButton(onClick = {}) { Text("B") }
                ThemedButton(onClick = {}) { Text("C") }
            }
        """.trimIndent()
        val conditionalOffending = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedButton(onClick = {}) { Text("Accept") }
                ThemedButton(onClick = {}) { Text("Decline") }
                if (canBlock) {
                    ThemedButton(onClick = {}) { Text("Block") }
                }
            }
        """.trimIndent()
        val wrapping = """
            ThemedFlowActionRow {
                ThemedButton(onClick = {}) { Text("A") }
                ThemedButton(onClick = {}) { Text("B") }
                if (canBlock) {
                    ThemedButton(onClick = {}) { Text("C") }
                }
            }
        """.trimIndent()
        val twoButtonRow = """
            Row {
                ThemedButton(onClick = {}) { Text("A") }
                ThemedButton(onClick = {}) { Text("B") }
            }
        """.trimIndent()
        val mutuallyExclusiveRow = """
            Row {
                if (canStack) {
                    ThemedButton(onClick = {}) { Text("Replace") }
                    ThemedButton(onClick = {}) { Text("Add") }
                } else {
                    ThemedButton(onClick = {}) { Text("Wear") }
                }
            }
        """.trimIndent()

        assertEquals(1, countFixedRowsWithThreeOrMoreThemedButtons(offending))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedButtons(conditionalOffending))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedButtons(wrapping))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedButtons(twoButtonRow))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedButtons(mutuallyExclusiveRow))
    }

    @Test
    fun multiChipRowScannerDetectsThreeChipRowAndAllowsFlowActionRow() {
        val offending = """
            Row(modifier = Modifier.selectableGroup()) {
                ThemedChip(selected = true, onClick = {}, label = { Text("All") })
                ThemedChip(selected = false, onClick = {}, label = { Text("Temporary") })
                ThemedChip(selected = false, onClick = {}, label = { Text("Permanent") })
            }
        """.trimIndent()
        val offendingHudChips = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedHudChip(label = "Modify", checked = true, onClick = {})
                ThemedHudChip(label = "Copy", checked = false, onClick = {})
                ThemedHudChip(label = "Transfer", checked = false, onClick = {})
            }
        """.trimIndent()
        val offendingForLoop = """
            Row(modifier = Modifier.selectableGroup()) {
                for (p in 0..6) {
                    ThemedHudChip(label = "${'$'}p", selected = false, onClick = {})
                }
            }
        """.trimIndent()
        val offendingForEachLoop = """
            Row(modifier = Modifier.selectableGroup()) {
                listOf(10, 15, 30).forEach { secs ->
                    ThemedChip(selected = false, onClick = {}, label = { Text("${'$'}secs") })
                }
            }
        """.trimIndent()
        val wrapping = """
            ThemedFlowActionRow(modifier = Modifier.selectableGroup()) {
                ThemedChip(selected = true, onClick = {}, label = { Text("All") })
                ThemedChip(selected = false, onClick = {}, label = { Text("Temporary") })
                ThemedChip(selected = false, onClick = {}, label = { Text("Permanent") })
            }
        """.trimIndent()
        val wrappingLoop = """
            ThemedFlowActionRow(modifier = Modifier.selectableGroup()) {
                for (p in 0..6) {
                    ThemedHudChip(label = "${'$'}p", selected = false, onClick = {})
                }
            }
        """.trimIndent()
        val scrollingDock = """
            Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                for (item in items) {
                    ThemedHudChip(label = item, onClick = {})
                }
            }
        """.trimIndent()
        val loopWithNestedFlowActionRow = """
            Row(modifier = Modifier.selectableGroup()) {
                for (group in groups) {
                    ThemedFlowActionRow {
                        ThemedChip(selected = false, onClick = {}, label = { Text(group) })
                    }
                }
            }
        """.trimIndent()
        val forEachWithNestedFlowActionRow = """
            Row(modifier = Modifier.selectableGroup()) {
                groups.forEach { group ->
                    ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                        ThemedHudChip(label = group, selected = false, onClick = {})
                    }
                }
            }
        """.trimIndent()
        val offendingLoopWithBoxWrapper = """
            Row(modifier = Modifier.selectableGroup()) {
                for (p in 0..6) {
                    Box {
                        ThemedHudChip(label = "${'$'}p", selected = false, onClick = {})
                    }
                }
            }
        """.trimIndent()
        val offendingNestedLoop = """
            Row(modifier = Modifier.selectableGroup()) {
                for (group in groups) {
                    group.forEach { item ->
                        ThemedChip(selected = false, onClick = {}, label = { Text(item) })
                    }
                }
            }
        """.trimIndent()

        assertEquals(1, countFixedRowsWithThreeOrMoreThemedChips(offending))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedChips(offendingHudChips))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedChips(offendingForLoop))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedChips(offendingForEachLoop))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedChips(wrapping))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedChips(wrappingLoop))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedChips(scrollingDock))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedChips(loopWithNestedFlowActionRow))
        assertEquals(0, countFixedRowsWithThreeOrMoreThemedChips(forEachWithNestedFlowActionRow))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedChips(offendingLoopWithBoxWrapper))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedChips(offendingNestedLoop))
    }

    @Test
    fun mixedControlAndDenseIconScannerDetectsMixedRowsWrappersAndIconStripsAndExcludesTrailingIcon() {
        val mixedSwitchChipButtonInBox = """
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.weight(1f)) {
                    ThemedSwitchRow(title = "Show Favorites bar", checked = true, onCheckedChange = {})
                }
                ThemedHudChip(label = "Tiles", onClick = {})
                ThemedButton(onClick = {}) { Text("Reorder") }
            }
        """.trimIndent()
        val mixedTextFieldsAndSurfaceIcons = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedTextField(value = "1280", onValueChange = {})
                ThemedSurface {
                    ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Lock, null) }
                }
                ThemedTextField(value = "720", onValueChange = {})
                ThemedSurface {
                    ThemedIconButton(onClick = {}) { Icon(Icons.Filled.SwapHoriz, null) }
                }
            }
        """.trimIndent()
        val fourIconStripWithBoxAndCompositionLocal = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Undo, null) }
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Redo, null) }
                Box {
                    ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Code, null) }
                }
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Search, null) }
                }
            }
        """.trimIndent()
        val threeTextFields = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedTextField(value = "1", onValueChange = {})
                ThemedTextField(value = "2", onValueChange = {})
                ThemedTextField(value = "3", onValueChange = {})
            }
        """.trimIndent()
        val textFieldWithTrailingIconClearAndTwoButtons = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedTextField(
                    value = query,
                    onValueChange = {},
                    leadingIcon = {
                        ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Search, null) }
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Clear, null) }
                        }
                    },
                )
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.DeleteSweep, null) }
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Close, null) }
            }
        """.trimIndent()
        val adaptiveContentActionRow = """
            AdaptiveContentActionRow(
                content = {
                    ThemedSwitchRow(title = "Show Favorites bar", checked = true, onCheckedChange = {})
                },
                actions = {
                    ThemedHudChip(label = "Tiles", onClick = {})
                    ThemedButton(onClick = {}) { Text("Reorder") }
                },
            )
        """.trimIndent()
        val flowIconStrip = """
            ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                ThemedIconButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
            }
        """.trimIndent()
        val scrollingIconDock = """
            Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                ThemedIconButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
            }
        """.trimIndent()
        val wrappedButtonsInExistingButtonScanner = """
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.weight(1f)) {
                    ThemedButton(onClick = {}) { Text("A") }
                }
                ThemedSurface {
                    ThemedButton(onClick = {}) { Text("B") }
                }
                ThemedButton(onClick = {}) { Text("C") }
            }
        """.trimIndent()
        val threeIconsBesideWeightedTextWithTonalIcon = """
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dance Wave", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ThemedFilledTonalIconButton(onClick = {}) { Icon(Icons.Filled.PlayArrow, null) }
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Edit, null) }
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Close, null) }
            }
        """.trimIndent()
        val twoIconsBesideWeightedText = """
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dance Wave", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ThemedFilledTonalIconButton(onClick = {}) { Icon(Icons.Filled.PlayArrow, null) }
                ThemedIconButton(onClick = {}) { Icon(Icons.Filled.Edit, null) }
            }
        """.trimIndent()

        assertEquals(1, countFixedRowsWithMixedControlsOrDenseIcons(mixedSwitchChipButtonInBox))
        assertEquals(1, countFixedRowsWithMixedControlsOrDenseIcons(mixedTextFieldsAndSurfaceIcons))
        assertEquals(1, countFixedRowsWithMixedControlsOrDenseIcons(fourIconStripWithBoxAndCompositionLocal))
        assertEquals(1, countFixedRowsWithMixedControlsOrDenseIcons(threeTextFields))
        assertEquals(0, countFixedRowsWithMixedControlsOrDenseIcons(textFieldWithTrailingIconClearAndTwoButtons))
        assertEquals(0, countFixedRowsWithMixedControlsOrDenseIcons(adaptiveContentActionRow))
        assertEquals(0, countFixedRowsWithMixedControlsOrDenseIcons(flowIconStrip))
        assertEquals(0, countFixedRowsWithMixedControlsOrDenseIcons(scrollingIconDock))
        assertEquals(1, countFixedRowsWithThreeOrMoreThemedButtons(wrappedButtonsInExistingButtonScanner))
        assertEquals(1, countFixedRowsWithMixedControlsOrDenseIcons(threeIconsBesideWeightedTextWithTonalIcon))
        assertEquals(0, countFixedRowsWithMixedControlsOrDenseIcons(twoIconsBesideWeightedText))
    }

    @Test
    fun singleLineTextScannerDetectsMissingEllipsisOverflowAcrossSurfaces() {
        val offendingButton = """
            ThemedButton(onClick = {}) {
                Text("Decline", maxLines = 1)
            }
        """.trimIndent()
        val offendingChip = """
            ThemedChip(selected = true, onClick = {}, label = {
                Text("Inventory", maxLines = 1)
            })
        """.trimIndent()
        val offendingSurfaceAndBanner = """
            ThemedSurface {
                Row {
                    Text("World frozen", maxLines = 1)
                    Text("Resume", maxLines = 1, overflow = TextOverflow.Clip)
                }
            }
        """.trimIndent()
        val standaloneText = """
            Text(text = "Sender:", maxLines = 1)
        """.trimIndent()
        val ellipsized = """
            ThemedButton(onClick = {}) {
                Text("Decline", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedChip(selected = false, onClick = {}, label = {
                Text("Start", maxLines = 1, overflow = TextOverflow.StartEllipsis)
            })
            Text("Middle", maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        """.trimIndent()
        val multiLineUnguarded = """
            ThemedButton(onClick = {}) {
                Text("Decline", maxLines = 2)
            }
        """.trimIndent()
        val multiLineEllipsized = """
            ThemedButton(onClick = {}) {
                Text("Decline", maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Unbounded", maxLines = Int.MAX_VALUE)
            }
        """.trimIndent()
        val offendingBasicText = """
            BasicText("Single", maxLines = 1)
            androidx.compose.foundation.text.BasicText("Double", maxLines = 2)
        """.trimIndent()
        val ellipsizedBasicTextAndTextFields = """
            BasicText("Safe", maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextField(value = "", onValueChange = {}, maxLines = 1)
            OutlinedTextField(value = "", onValueChange = {}, maxLines = 2)
            BasicTextField(value = "", onValueChange = {}, maxLines = 2)
            Text(
                text = ">",
                maxLines = 1,
                overflow = if (overflow == TextOverflow.Clip) TextOverflow.Ellipsis else overflow,
            )
        """.trimIndent()
        val offendingQualifiedMaterial3 = """
            ThemedButton(onClick = {}) {
                androidx.compose.material3.Text("Decline", maxLines = 1)
            }
        """.trimIndent()
        val offendingQualifiedMaterial = """
            ThemedButton(onClick = {}) {
                androidx.compose.material.Text("Decline", maxLines = 1)
            }
        """.trimIndent()
        val offendingQualifiedMultiline = """
            ThemedButton(onClick = {}) {
                androidx.compose
                    .material3
                    .Text("Decline", maxLines = 1)
            }
        """.trimIndent()
        val ellipsizedQualified = """
            ThemedButton(onClick = {}) {
                androidx.compose.material3.Text("Decline", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        """.trimIndent()
        val receiverTextCalls = """
            builder.Text("Decline", maxLines = 1)
            custom.androidx.compose.material3.Text("Decline", maxLines = 1)
            custom.androidx.compose.foundation.text.BasicText("Decline", maxLines = 2)
        """.trimIndent()

        assertEquals(1, countUnellipsizedSingleLineTexts(offendingButton))
        assertEquals(1, countUnellipsizedSingleLineTexts(offendingChip))
        assertEquals(2, countUnellipsizedSingleLineTexts(offendingSurfaceAndBanner))
        assertEquals(1, countUnellipsizedSingleLineTexts(standaloneText))
        assertEquals(0, countUnellipsizedSingleLineTexts(ellipsized))
        assertEquals(1, countUnellipsizedSingleLineTexts(multiLineUnguarded))
        assertEquals(0, countUnellipsizedSingleLineTexts(multiLineEllipsized))
        assertEquals(2, countUnellipsizedSingleLineTexts(offendingBasicText))
        assertEquals(0, countUnellipsizedSingleLineTexts(ellipsizedBasicTextAndTextFields))
        assertEquals(1, countUnellipsizedSingleLineTexts(offendingQualifiedMaterial3))
        assertEquals(1, countUnellipsizedSingleLineTexts(offendingQualifiedMaterial))
        assertEquals(1, countUnellipsizedSingleLineTexts(offendingQualifiedMultiline))
        assertEquals(0, countUnellipsizedSingleLineTexts(ellipsizedQualified))
        assertEquals(0, countUnellipsizedSingleLineTexts(receiverTextCalls))
    }

    private fun countFixedRowsWithThreeOrMoreThemedButtons(source: String): Int = countFixedRowsWithThreeOrMoreControls(
        source = source,
        controlNames = listOf("ThemedButton"),
        flagLoops = false,
        skipHorizontalScroll = false,
    )

    private fun countFixedRowsWithThreeOrMoreThemedChips(source: String): Int = countFixedRowsWithThreeOrMoreControls(
        source = source,
        controlNames = listOf("ThemedChip", "ThemedHudChip"),
        flagLoops = true,
        skipHorizontalScroll = true,
    )

    private data class RowControlCounts(
        val buttons: Int = 0,
        val chips: Int = 0,
        val textFields: Int = 0,
        val switches: Int = 0,
        val iconButtons: Int = 0,
        val hasWeightedContent: Boolean = false,
    ) {
        val nonIconCount: Int
            get() = buttons + chips + textFields + switches

        val totalCount: Int
            get() = nonIconCount + iconButtons

        val isHomogeneousButtonsOnly: Boolean
            get() = buttons > 0 && buttons == totalCount

        val isHomogeneousChipsOnly: Boolean
            get() = chips > 0 && chips == totalCount

        operator fun plus(other: RowControlCounts): RowControlCounts = RowControlCounts(
            buttons = buttons + other.buttons,
            chips = chips + other.chips,
            textFields = textFields + other.textFields,
            switches = switches + other.switches,
            iconButtons = iconButtons + other.iconButtons,
            hasWeightedContent = hasWeightedContent || other.hasWeightedContent,
        )
    }

    private fun isMixedOrDenseIconViolation(counts: RowControlCounts): Boolean {
        if (counts.isHomogeneousButtonsOnly || counts.isHomogeneousChipsOnly) {
            return false
        }
        return counts.nonIconCount >= 3 ||
            counts.totalCount >= 4 ||
            counts.iconButtons >= 4 ||
            (counts.hasWeightedContent && counts.iconButtons >= 3)
    }

    private fun pickHeavierBranch(a: RowControlCounts, b: RowControlCounts): RowControlCounts {
        val aViolates = isMixedOrDenseIconViolation(a)
        val bViolates = isMixedOrDenseIconViolation(b)
        if (aViolates != bViolates) return if (aViolates) a else b
        if (a.nonIconCount != b.nonIconCount) return if (a.nonIconCount > b.nonIconCount) a else b
        if (a.totalCount != b.totalCount) return if (a.totalCount > b.totalCount) a else b
        return if (a.iconButtons >= b.iconButtons) a else b
    }

    private fun countFixedRowsWithMixedControlsOrDenseIcons(source: String): Int {
        val masked = maskCommentsAndStrings(source)
        val n = masked.length
        var violations = 0
        var i = 0
        while (i < n) {
            if (isWordAt(masked, i, "Row")) {
                var pos = skipWhitespace(masked, i + 3)
                var hasHorizontalScroll = false
                if (pos < n && masked[pos] == '(') {
                    val argsEnd = skipBalanced(masked, pos, '(', ')')
                    if (argsEnd < 0) break
                    if (containsWordInRange(masked, pos + 1, argsEnd - 1, "horizontalScroll")) {
                        hasHorizontalScroll = true
                    }
                    pos = skipWhitespace(masked, argsEnd)
                }
                if (pos < n && masked[pos] == '{') {
                    val bodyEnd = skipBalanced(masked, pos, '{', '}')
                    if (bodyEnd < 0) break
                    if (!hasHorizontalScroll) {
                        val counts = countMixedControlsAcrossConditionalIfBranches(
                            masked = masked,
                            start = pos + 1,
                            endExclusive = bodyEnd - 1,
                        )
                        if (isMixedOrDenseIconViolation(counts)) {
                            violations++
                        }
                    }
                }
                i += 3
            } else {
                i++
            }
        }
        return violations
    }

    private fun countMixedControlsAcrossConditionalIfBranches(
        masked: String,
        start: Int,
        endExclusive: Int,
    ): RowControlCounts {
        var counts = RowControlCounts()
        var i = start
        while (i < endExclusive) {
            val matchedControl = MIXED_ROW_CONTROLS.firstOrNull { isWordAt(masked, i, it) }
            val matchedWrapper = TRANSPARENT_ROW_WRAPPERS.firstOrNull { isWordAt(masked, i, it) }
            when {
                matchedControl != null -> {
                    var pos = skipWhitespace(masked, i + matchedControl.length)
                    if (pos < endExclusive && masked[pos] == '(') {
                        counts += when (matchedControl) {
                            "ThemedButton" -> RowControlCounts(buttons = 1)
                            "ThemedChip", "ThemedHudChip" -> RowControlCounts(chips = 1)
                            "ThemedTextField" -> RowControlCounts(textFields = 1)
                            "ThemedSwitchRow" -> RowControlCounts(switches = 1)
                            "ThemedIconButton", "ThemedFilledTonalIconButton" -> RowControlCounts(iconButtons = 1)
                            else -> RowControlCounts()
                        }
                        // Skipping balanced (...) also excludes nested leadingIcon/trailingIcon lambdas
                        // inside ThemedTextField so clear buttons are not double-counted as row children.
                        val afterArgs = skipBalanced(masked, pos, '(', ')')
                        if (afterArgs < 0 || afterArgs > endExclusive) break
                        pos = skipWhitespace(masked, afterArgs)
                        if (pos < endExclusive && masked[pos] == '{') {
                            val afterBody = skipBalanced(masked, pos, '{', '}')
                            if (afterBody < 0 || afterBody > endExclusive) break
                            i = afterBody
                        } else {
                            i = afterArgs
                        }
                    } else {
                        i += matchedControl.length
                    }
                }

                matchedWrapper != null -> {
                    var pos = skipWhitespace(masked, i + matchedWrapper.length)
                    if (pos < endExclusive && masked[pos] == '(') {
                        val afterArgs = skipBalanced(masked, pos, '(', ')')
                        if (afterArgs < 0 || afterArgs > endExclusive) break
                        if (containsWordInRange(masked, pos + 1, afterArgs - 1, "weight")) {
                            counts += RowControlCounts(hasWeightedContent = true)
                        }
                        pos = skipWhitespace(masked, afterArgs)
                    }
                    if (pos < endExclusive && masked[pos] == '{') {
                        val afterBody = skipBalanced(masked, pos, '{', '}')
                        if (afterBody < 0 || afterBody > endExclusive) break
                        counts += countMixedControlsAcrossConditionalIfBranches(
                            masked = masked,
                            start = pos + 1,
                            endExclusive = afterBody - 1,
                        )
                        i = afterBody
                    } else {
                        i += matchedWrapper.length
                    }
                }

                isWordAt(masked, i, "weight") -> {
                    val pos = skipWhitespace(masked, i + 6)
                    if (pos < endExclusive && masked[pos] == '(') {
                        counts += RowControlCounts(hasWeightedContent = true)
                    }
                    i += 6
                }

                isWordAt(masked, i, "if") -> {
                    var pos = skipWhitespace(masked, i + 2)
                    if (pos < endExclusive && masked[pos] == '(') {
                        val afterCond = skipBalanced(masked, pos, '(', ')')
                        if (afterCond < 0 || afterCond > endExclusive) break
                        pos = skipWhitespace(masked, afterCond)
                        if (pos < endExclusive && masked[pos] == '{') {
                            val thenEnd = skipBalanced(masked, pos, '{', '}')
                            if (thenEnd < 0 || thenEnd > endExclusive) break
                            var branchMax = countMixedControlsAcrossConditionalIfBranches(
                                masked = masked,
                                start = pos + 1,
                                endExclusive = thenEnd - 1,
                            )
                            pos = skipWhitespace(masked, thenEnd)
                            while (pos < endExclusive && isWordAt(masked, pos, "else")) {
                                pos = skipWhitespace(masked, pos + 4)
                                if (pos < endExclusive && isWordAt(masked, pos, "if")) {
                                    pos = skipWhitespace(masked, pos + 2)
                                    if (pos >= endExclusive || masked[pos] != '(') break
                                    val elseCondEnd = skipBalanced(masked, pos, '(', ')')
                                    if (elseCondEnd < 0 || elseCondEnd > endExclusive) break
                                    pos = skipWhitespace(masked, elseCondEnd)
                                    if (pos >= endExclusive || masked[pos] != '{') break
                                    val elseIfEnd = skipBalanced(masked, pos, '{', '}')
                                    if (elseIfEnd < 0 || elseIfEnd > endExclusive) break
                                    val elseIfCounts = countMixedControlsAcrossConditionalIfBranches(
                                        masked = masked,
                                        start = pos + 1,
                                        endExclusive = elseIfEnd - 1,
                                    )
                                    branchMax = pickHeavierBranch(branchMax, elseIfCounts)
                                    pos = skipWhitespace(masked, elseIfEnd)
                                } else if (pos < endExclusive && masked[pos] == '{') {
                                    val elseEnd = skipBalanced(masked, pos, '{', '}')
                                    if (elseEnd < 0 || elseEnd > endExclusive) break
                                    val elseCounts = countMixedControlsAcrossConditionalIfBranches(
                                        masked = masked,
                                        start = pos + 1,
                                        endExclusive = elseEnd - 1,
                                    )
                                    branchMax = pickHeavierBranch(branchMax, elseCounts)
                                    pos = elseEnd
                                    break
                                } else {
                                    break
                                }
                            }
                            counts += branchMax
                            i = pos
                        } else {
                            i = afterCond
                        }
                    } else {
                        i += 2
                    }
                }

                masked[i] == '{' -> {
                    val afterBlock = skipBalanced(masked, i, '{', '}')
                    if (afterBlock < 0 || afterBlock > endExclusive) break
                    i = afterBlock
                }

                else -> i++
            }
        }
        return counts
    }

    private fun countFixedRowsWithThreeOrMoreControls(
        source: String,
        controlNames: List<String>,
        flagLoops: Boolean,
        skipHorizontalScroll: Boolean,
    ): Int {
        val masked = maskCommentsAndStrings(source)
        val n = masked.length
        var violations = 0
        var i = 0
        while (i < n) {
            if (isWordAt(masked, i, "Row")) {
                var pos = skipWhitespace(masked, i + 3)
                var hasHorizontalScroll = false
                if (pos < n && masked[pos] == '(') {
                    val argsEnd = skipBalanced(masked, pos, '(', ')')
                    if (argsEnd < 0) break
                    if (skipHorizontalScroll && containsWordInRange(masked, pos + 1, argsEnd - 1, "horizontalScroll")) {
                        hasHorizontalScroll = true
                    }
                    pos = skipWhitespace(masked, argsEnd)
                }
                if (pos < n && masked[pos] == '{') {
                    val bodyEnd = skipBalanced(masked, pos, '{', '}')
                    if (bodyEnd < 0) break
                    if (!hasHorizontalScroll) {
                        val controlCount = countControlsAcrossConditionalIfBranches(
                            masked = masked,
                            start = pos + 1,
                            endExclusive = bodyEnd - 1,
                            controlNames = controlNames,
                            flagLoops = flagLoops,
                        )
                        if (controlCount >= 3) {
                            violations++
                        }
                    }
                }
                i += 3
            } else {
                i++
            }
        }
        return violations
    }

    private fun countUnweightedFixedRowsWithTwoOrMoreControls(source: String): Int {
        val masked = maskCommentsAndStrings(source)
        val n = masked.length
        var violations = 0
        var i = 0
        while (i < n) {
            if (isWordAt(masked, i, "Row")) {
                var pos = skipWhitespace(masked, i + 3)
                var hasHorizontalScroll = false
                if (pos < n && masked[pos] == '(') {
                    val argsEnd = skipBalanced(masked, pos, '(', ')')
                    if (argsEnd < 0) break
                    if (containsWordInRange(masked, pos + 1, argsEnd - 1, "horizontalScroll")) {
                        hasHorizontalScroll = true
                    }
                    pos = skipWhitespace(masked, argsEnd)
                }
                if (pos < n && masked[pos] == '{') {
                    val bodyEnd = skipBalanced(masked, pos, '{', '}')
                    if (bodyEnd < 0) break
                    if (!hasHorizontalScroll && !containsWordInRange(masked, pos + 1, bodyEnd - 1, "weight")) {
                        val controlCount = countControlsAcrossConditionalIfBranches(
                            masked = masked,
                            start = pos + 1,
                            endExclusive = bodyEnd - 1,
                            controlNames = ACTION_AND_CHIP_CONTROLS,
                            flagLoops = false,
                        )
                        if (controlCount >= 2) {
                            violations++
                        }
                    }
                }
                i += 3
            } else {
                i++
            }
        }
        return violations
    }

    private fun countControlsAcrossConditionalIfBranches(
        masked: String,
        start: Int,
        endExclusive: Int,
        controlNames: List<String>,
        flagLoops: Boolean,
    ): Int {
        var count = 0
        var i = start
        while (i < endExclusive) {
            val matchedControl = controlNames.firstOrNull { isWordAt(masked, i, it) }
            val matchedWrapper = TRANSPARENT_ROW_WRAPPERS.firstOrNull { isWordAt(masked, i, it) }
            when {
                matchedControl != null -> {
                    var pos = skipWhitespace(masked, i + matchedControl.length)
                    if (pos < endExclusive && masked[pos] == '(') {
                        count++
                        val afterArgs = skipBalanced(masked, pos, '(', ')')
                        if (afterArgs < 0 || afterArgs > endExclusive) break
                        pos = skipWhitespace(masked, afterArgs)
                        if (pos < endExclusive && masked[pos] == '{') {
                            val afterBody = skipBalanced(masked, pos, '{', '}')
                            if (afterBody < 0 || afterBody > endExclusive) break
                            i = afterBody
                        } else {
                            i = afterArgs
                        }
                    } else {
                        i += matchedControl.length
                    }
                }

                flagLoops && (isWordAt(masked, i, "for") || isWordAt(masked, i, "repeat")) -> {
                    val keywordLen = if (isWordAt(masked, i, "for")) 3 else 6
                    var pos = skipWhitespace(masked, i + keywordLen)
                    if (pos < endExclusive && masked[pos] == '(') {
                        val afterHeader = skipBalanced(masked, pos, '(', ')')
                        if (afterHeader < 0 || afterHeader > endExclusive) break
                        pos = skipWhitespace(masked, afterHeader)
                        if (pos < endExclusive && masked[pos] == '{') {
                            val loopEnd = skipBalanced(masked, pos, '{', '}')
                            if (loopEnd < 0 || loopEnd > endExclusive) break
                            if (countControlsAcrossConditionalIfBranches(
                                    masked = masked,
                                    start = pos + 1,
                                    endExclusive = loopEnd - 1,
                                    controlNames = controlNames,
                                    flagLoops = true,
                                ) > 0
                            ) {
                                count += 3
                            }
                            i = loopEnd
                        } else {
                            i = afterHeader
                        }
                    } else {
                        i += keywordLen
                    }
                }

                flagLoops && (isWordAt(masked, i, "forEach") || isWordAt(masked, i, "forEachIndexed")) -> {
                    val keywordLen = if (isWordAt(masked, i, "forEachIndexed")) 14 else 7
                    var pos = skipWhitespace(masked, i + keywordLen)
                    if (pos < endExclusive && masked[pos] == '(') {
                        val afterParens = skipBalanced(masked, pos, '(', ')')
                        if (afterParens < 0 || afterParens > endExclusive) break
                        pos = skipWhitespace(masked, afterParens)
                    }
                    if (pos < endExclusive && masked[pos] == '{') {
                        val loopEnd = skipBalanced(masked, pos, '{', '}')
                        if (loopEnd < 0 || loopEnd > endExclusive) break
                        if (countControlsAcrossConditionalIfBranches(
                                masked = masked,
                                start = pos + 1,
                                endExclusive = loopEnd - 1,
                                controlNames = controlNames,
                                flagLoops = true,
                            ) > 0
                        ) {
                            count += 3
                        }
                        i = loopEnd
                    } else {
                        i += keywordLen
                    }
                }

                isWordAt(masked, i, "if") -> {
                    var pos = skipWhitespace(masked, i + 2)
                    if (pos < endExclusive && masked[pos] == '(') {
                        val afterCond = skipBalanced(masked, pos, '(', ')')
                        if (afterCond < 0 || afterCond > endExclusive) break
                        pos = skipWhitespace(masked, afterCond)
                        if (pos < endExclusive && masked[pos] == '{') {
                            val thenEnd = skipBalanced(masked, pos, '{', '}')
                            if (thenEnd < 0 || thenEnd > endExclusive) break
                            var branchMax = countControlsAcrossConditionalIfBranches(
                                masked = masked,
                                start = pos + 1,
                                endExclusive = thenEnd - 1,
                                controlNames = controlNames,
                                flagLoops = flagLoops,
                            )
                            pos = skipWhitespace(masked, thenEnd)
                            while (pos < endExclusive && isWordAt(masked, pos, "else")) {
                                pos = skipWhitespace(masked, pos + 4)
                                if (pos < endExclusive && isWordAt(masked, pos, "if")) {
                                    pos = skipWhitespace(masked, pos + 2)
                                    if (pos >= endExclusive || masked[pos] != '(') break
                                    val elseCondEnd = skipBalanced(masked, pos, '(', ')')
                                    if (elseCondEnd < 0 || elseCondEnd > endExclusive) break
                                    pos = skipWhitespace(masked, elseCondEnd)
                                    if (pos >= endExclusive || masked[pos] != '{') break
                                    val elseIfEnd = skipBalanced(masked, pos, '{', '}')
                                    if (elseIfEnd < 0 || elseIfEnd > endExclusive) break
                                    val elseIfCount = countControlsAcrossConditionalIfBranches(
                                        masked = masked,
                                        start = pos + 1,
                                        endExclusive = elseIfEnd - 1,
                                        controlNames = controlNames,
                                        flagLoops = flagLoops,
                                    )
                                    if (elseIfCount > branchMax) branchMax = elseIfCount
                                    pos = skipWhitespace(masked, elseIfEnd)
                                } else if (pos < endExclusive && masked[pos] == '{') {
                                    val elseEnd = skipBalanced(masked, pos, '{', '}')
                                    if (elseEnd < 0 || elseEnd > endExclusive) break
                                    val elseCount = countControlsAcrossConditionalIfBranches(
                                        masked = masked,
                                        start = pos + 1,
                                        endExclusive = elseEnd - 1,
                                        controlNames = controlNames,
                                        flagLoops = flagLoops,
                                    )
                                    if (elseCount > branchMax) branchMax = elseCount
                                    pos = elseEnd
                                    break
                                } else {
                                    break
                                }
                            }
                            count += branchMax
                            i = pos
                        } else {
                            i = afterCond
                        }
                    } else {
                        i += 2
                    }
                }

                matchedWrapper != null -> {
                    var pos = skipWhitespace(masked, i + matchedWrapper.length)
                    if (pos < endExclusive && masked[pos] == '(') {
                        val afterArgs = skipBalanced(masked, pos, '(', ')')
                        if (afterArgs < 0 || afterArgs > endExclusive) break
                        pos = skipWhitespace(masked, afterArgs)
                    }
                    if (pos < endExclusive && masked[pos] == '{') {
                        val afterBody = skipBalanced(masked, pos, '{', '}')
                        if (afterBody < 0 || afterBody > endExclusive) break
                        count += countControlsAcrossConditionalIfBranches(
                            masked = masked,
                            start = pos + 1,
                            endExclusive = afterBody - 1,
                            controlNames = controlNames,
                            flagLoops = flagLoops,
                        )
                        i = afterBody
                    } else {
                        i += matchedWrapper.length
                    }
                }

                masked[i] == '{' -> {
                    val afterBlock = skipBalanced(masked, i, '{', '}')
                    if (afterBlock < 0 || afterBlock > endExclusive) break
                    i = afterBlock
                }

                else -> i++
            }
        }
        return count
    }

    private fun containsWordInRange(
        masked: String,
        start: Int,
        endExclusive: Int,
        word: String,
    ): Boolean {
        var i = start
        while (i < endExclusive) {
            if (isWordAt(masked, i, word)) return true
            i++
        }
        return false
    }

    private fun countUnellipsizedSingleLineTexts(source: String): Int {
        val masked = maskCommentsAndStrings(source)
        return countUnellipsizedSingleLineTextsInRange(masked, 0, masked.length)
    }

    private fun countUnellipsizedSingleLineTextsInRange(
        masked: String,
        start: Int,
        endExclusive: Int,
    ): Int {
        var violations = 0
        var i = start
        while (i < endExclusive) {
            val matchedName = when {
                isWordAt(masked, i, "BasicText") -> "BasicText"
                isWordAt(masked, i, "Text") -> "Text"
                else -> null
            }
            if (matchedName != null) {
                val isBasicText = matchedName == "BasicText"
                var prev = i - 1
                while (prev >= start && masked[prev].isWhitespace()) prev--
                if (prev >= start && masked[prev] == '.') {
                    if (!isComposeTextPackageQualifier(masked, prev, start, isBasicText)) {
                        i += matchedName.length
                        continue
                    }
                } else if (isPrecededByDeclKeyword(masked, prev, start)) {
                    i += matchedName.length
                    continue
                }
                val parenPos = skipWhitespace(masked, i + matchedName.length)
                if (parenPos < endExclusive && masked[parenPos] == '(') {
                    val argEnd = skipBalanced(masked, parenPos, '(', ')')
                    if (argEnd < 0 || argEnd > endExclusive) break
                    if (hasBoundedMaxLines(masked, parenPos + 1, argEnd - 1) &&
                        !hasEllipsisOverflow(masked, parenPos + 1, argEnd - 1)
                    ) {
                        violations++
                    }
                    i = parenPos + 1
                } else {
                    i += matchedName.length
                }
            } else {
                i++
            }
        }
        return violations
    }

    private fun isPrecededByDeclKeyword(
        masked: String,
        prevEndInclusive: Int,
        start: Int,
    ): Boolean {
        if (prevEndInclusive < start) return false
        var pos = prevEndInclusive
        while (pos >= start && isIdentChar(masked[pos])) pos--
        val wordStart = pos + 1
        val wordLen = prevEndInclusive - wordStart + 1
        return (wordLen == 3 && masked.regionMatches(wordStart, "fun", 0, 3)) ||
            (wordLen == 5 && masked.regionMatches(wordStart, "class", 0, 5)) ||
            (wordLen == 9 && masked.regionMatches(wordStart, "interface", 0, 9)) ||
            (wordLen == 6 && masked.regionMatches(wordStart, "object", 0, 6))
    }

    private fun isComposeTextPackageQualifier(
        masked: String,
        dotIndex: Int,
        start: Int,
        isBasicText: Boolean,
    ): Boolean {
        var pos = dotIndex - 1
        var segIndex = 0
        val expectedSegments = if (isBasicText) 4 else 3
        while (true) {
            while (pos >= start && masked[pos].isWhitespace()) pos--
            val segEnd = pos + 1
            while (pos >= start && isIdentChar(masked[pos])) pos--
            val segStart = pos + 1
            val segLen = segEnd - segStart
            if (segLen == 0) return false
            val matches = if (isBasicText) {
                when (segIndex) {
                    0 -> segLen == 4 && masked.regionMatches(segStart, "text", 0, 4)
                    1 -> segLen == 10 && masked.regionMatches(segStart, "foundation", 0, 10)
                    2 -> segLen == 7 && masked.regionMatches(segStart, "compose", 0, 7)
                    3 -> segLen == 8 && masked.regionMatches(segStart, "androidx", 0, 8)
                    else -> false
                }
            } else {
                when (segIndex) {
                    0 -> (segLen == 9 && masked.regionMatches(segStart, "material3", 0, 9)) ||
                        (segLen == 8 && masked.regionMatches(segStart, "material", 0, 8))

                    1 -> segLen == 7 && masked.regionMatches(segStart, "compose", 0, 7)

                    2 -> segLen == 8 && masked.regionMatches(segStart, "androidx", 0, 8)

                    else -> false
                }
            }
            if (!matches) return false
            segIndex++
            while (pos >= start && masked[pos].isWhitespace()) pos--
            if (pos >= start && masked[pos] == '.') {
                pos--
            } else {
                return segIndex == expectedSegments
            }
        }
    }

    private fun hasBoundedMaxLines(
        masked: String,
        start: Int,
        endExclusive: Int,
    ): Boolean {
        var i = start
        var parenDepth = 0
        var braceDepth = 0
        while (i < endExclusive) {
            when (masked[i]) {
                '(' -> {
                    parenDepth++
                    i++
                    continue
                }

                ')' -> {
                    if (parenDepth > 0) parenDepth--
                    i++
                    continue
                }

                '{' -> {
                    braceDepth++
                    i++
                    continue
                }

                '}' -> {
                    if (braceDepth > 0) braceDepth--
                    i++
                    continue
                }
            }
            if (parenDepth == 0 && braceDepth == 0 && isWordAt(masked, i, "maxLines")) {
                var pos = skipWhitespace(masked, i + "maxLines".length)
                if (pos < endExclusive && masked[pos] == '=') {
                    pos = skipWhitespace(masked, pos + 1)
                    if (pos < endExclusive && masked[pos] in '1'..'9') {
                        var next = pos + 1
                        while (next < endExclusive && masked[next].isDigit()) next++
                        if (next >= endExclusive || !isIdentChar(masked[next])) {
                            return true
                        }
                    }
                }
                i += "maxLines".length
            } else {
                i++
            }
        }
        return false
    }

    private fun hasEllipsisOverflow(
        masked: String,
        start: Int,
        endExclusive: Int,
    ): Boolean {
        var i = start
        var braceDepth = 0
        while (i < endExclusive) {
            when (masked[i]) {
                '{' -> {
                    braceDepth++
                    i++
                    continue
                }

                '}' -> {
                    if (braceDepth > 0) braceDepth--
                    i++
                    continue
                }
            }
            if (braceDepth == 0 && isWordAt(masked, i, "TextOverflow")) {
                var pos = skipWhitespace(masked, i + "TextOverflow".length)
                if (pos < endExclusive && masked[pos] == '.') {
                    pos = skipWhitespace(masked, pos + 1)
                    if (pos < endExclusive &&
                        (
                            isWordAt(masked, pos, "Ellipsis") ||
                                isWordAt(masked, pos, "StartEllipsis") ||
                                isWordAt(masked, pos, "MiddleEllipsis")
                            )
                    ) {
                        return true
                    }
                }
                i += "TextOverflow".length
            } else {
                i++
            }
        }
        return false
    }

    private fun isWordAt(text: String, index: Int, word: String): Boolean {
        if (!text.regionMatches(index, word, 0, word.length)) return false
        val beforeOk = index == 0 || !isIdentChar(text[index - 1])
        val afterIdx = index + word.length
        val afterOk = afterIdx >= text.length || !isIdentChar(text[afterIdx])
        return beforeOk && afterOk
    }

    private fun isIdentChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'

    private fun skipWhitespace(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun skipBalanced(text: String, openIdx: Int, openCh: Char, closeCh: Char): Int {
        var depth = 0
        var i = openIdx
        while (i < text.length) {
            val ch = text[i]
            if (ch == openCh) {
                depth++
            } else if (ch == closeCh) {
                depth--
                if (depth == 0) return i + 1
            }
            i++
        }
        return -1
    }

    private fun maskCommentsAndStrings(src: String): String {
        val sb = StringBuilder(src.length)
        val n = src.length
        var i = 0
        while (i < n) {
            val ch = src[i]
            if (ch == '/' && i + 1 < n && src[i + 1] == '/') {
                while (i < n && src[i] != '\n') {
                    val _ = sb.append(' ')
                    i++
                }
            } else if (ch == '/' && i + 1 < n && src[i + 1] == '*') {
                val _ = sb.append(' ').append(' ')
                i += 2
                while (i < n) {
                    if (src[i] == '*' && i + 1 < n && src[i + 1] == '/') {
                        val _ = sb.append(' ').append(' ')
                        i += 2
                        break
                    }
                    val _ = sb.append(if (src[i] == '\n') '\n' else ' ')
                    i++
                }
            } else if (ch == '"' && i + 2 < n && src[i + 1] == '"' && src[i + 2] == '"') {
                val _ = sb.append(' ').append(' ').append(' ')
                i += 3
                while (i < n) {
                    if (src[i] == '"' && i + 2 < n && src[i + 1] == '"' && src[i + 2] == '"') {
                        val _ = sb.append(' ').append(' ').append(' ')
                        i += 3
                        break
                    }
                    val _ = sb.append(if (src[i] == '\n') '\n' else ' ')
                    i++
                }
            } else if (ch == '"' || ch == '\'') {
                val quote = ch
                val _ = sb.append(' ')
                i++
                while (i < n) {
                    val c = src[i]
                    if (c == '\\' && i + 1 < n) {
                        val _ = sb.append(' ').append(' ')
                        i += 2
                    } else if (c == quote) {
                        val _ = sb.append(' ')
                        i++
                        break
                    } else {
                        val _ = sb.append(if (c == '\n') '\n' else ' ')
                        i++
                    }
                }
            } else {
                val _ = sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    @Test
    fun partitionImSwitcherIndicesKeepsSmallListInlineWithNoOverflow() {
        val partitioned = partitionImSwitcherIndices(totalCount = 4, activeIndex = 2, maxInline = 6)
        assertEquals(listOf(0, 1, 2, 3), partitioned.inline)
        assertEquals(emptyList<Int>(), partitioned.overflow)
    }

    @Test
    fun partitionImSwitcherIndicesMovesExcessThreadsToOverflowAndKeepsActiveInline() {
        val partitioned = partitionImSwitcherIndices(totalCount = 9, activeIndex = 7, maxInline = 6)
        assertEquals(listOf(0, 1, 2, 3, 4, 7), partitioned.inline)
        assertEquals(listOf(5, 6, 8), partitioned.overflow)
    }

    @Test
    fun imSwitcherStripShowsInThreadOnlyWhenAnotherEntryExists() {
        assertFalse(imSwitcherStripVisible(totalEntries = 1, inThread = true, chipsLook = true))
        assertTrue(imSwitcherStripVisible(totalEntries = 2, inThread = true, chipsLook = false))
        assertTrue(imSwitcherStripVisible(totalEntries = 1, inThread = false, chipsLook = true))
        assertFalse(imSwitcherStripVisible(totalEntries = 3, inThread = false, chipsLook = false))
        assertFalse(imSwitcherStripVisible(totalEntries = 0, inThread = false, chipsLook = true))
    }

    @Test
    fun imSwitcherActiveIndexUsesConferencesThenThreadsOrdering() {
        val confA = UUID.randomUUID()
        val confB = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val conferences = listOf(confA, confB)
        val peers = listOf(peerA, peerB)
        assertEquals(3, imSwitcherActiveIndex(conferences, peers, null, peerB))
        assertEquals(1, imSwitcherActiveIndex(conferences, peers, confB, null))
        assertEquals(null, imSwitcherActiveIndex(conferences, peers, null, null))
        assertEquals(null, imSwitcherActiveIndex(conferences, peers, UUID.randomUUID(), peerA))
    }

    @Test
    fun partitionChatLogChannelIndicesKeepsAllAndSelectedChannelInline() {
        val channels = listOf(
            ChatLogStore.CHANNEL_ALL to "All",
            "local" to "Local",
            "im:1" to "Alice",
            "im:2" to "Bob",
            "im:3" to "Carol",
            "im:4" to "Dave",
            "im:5" to "Eve",
            "im:6" to "Frank",
            "im:7" to "Grace",
        )
        val partitioned = partitionChatLogChannelIndices(
            channels = channels,
            selectedChannel = "im:6",
            maxInline = 6,
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 7), partitioned.inline)
        assertEquals(listOf(5, 6, 8), partitioned.overflow)
    }

    @Test
    fun partitionChatLogChannelIndicesPreservesBothPinnedChannelsWhenBothAreBeyondCap() {
        val channels = listOf(
            "local" to "Local",
            "im:1" to "Alice",
            "im:2" to "Bob",
            "im:3" to "Carol",
            "im:4" to "Dave",
            "im:5" to "Eve",
            "im:6" to "Frank",
            "im:7" to "Grace",
            ChatLogStore.CHANNEL_ALL to "All",
        )
        val partitioned = partitionChatLogChannelIndices(
            channels = channels,
            selectedChannel = "im:7",
            maxInline = 6,
        )
        assertEquals(6, partitioned.inline.size)
        assertTrue(8 in partitioned.inline)
        assertTrue(7 in partitioned.inline)
        assertEquals(listOf(4, 5, 6), partitioned.overflow)
    }

    private companion object {
        val ACTION_AND_CHIP_CONTROLS = listOf(
            "ThemedButton",
            "ThemedChip",
            "ThemedHudChip",
        )
        val MIXED_ROW_CONTROLS = listOf(
            "ThemedButton",
            "ThemedChip",
            "ThemedHudChip",
            "ThemedTextField",
            "ThemedSwitchRow",
            "ThemedIconButton",
            "ThemedFilledTonalIconButton",
        )
        val TRANSPARENT_ROW_WRAPPERS = listOf(
            "Box",
            "ThemedSurface",
            "CompositionLocalProvider",
        )
    }
}
