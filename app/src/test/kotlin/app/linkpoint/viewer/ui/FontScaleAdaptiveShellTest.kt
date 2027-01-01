package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.shouldScrollSegmentedSubViewBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Behavioral and structural contract tests verifying font-scale-adaptive shell navigation bars,
 * proportional wide-screen rail width scaling, auto-scrolling segmented sub-view bars,
 * focus/selection bring-into-view wiring, and minimum-height chrome containers (WCAG 2.2
 * SC 1.4.4 Resize Text & SC 1.4.10 Reflow).
 */
class FontScaleAdaptiveShellTest {
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "app/src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return File(".")
    }

    private fun uiFile(relativePath: String): String = KotlinPackageSourceLookup.readAppSource("app/linkpoint/viewer/ui/$relativePath", repoRoot())

    private fun uiPackageSource(): String = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")

    private fun sliceFunction(
        src: String,
        signature: String,
    ): String {
        val start = src.indexOf(signature)
        assertTrue("Expected function $signature to exist", start >= 0)
        val bodyStart = src.indexOf('{', start)
        assertTrue("Expected opening brace for $signature", bodyStart >= 0)
        var depth = 0
        var idx = bodyStart
        while (idx < src.length) {
            when (src[idx]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) return src.substring(start, idx + 1)
                }
            }
            idx++
        }
        error("Unclosed function body for $signature")
    }

    @Test
    fun shouldScrollCompactNavBar_triggersOnLargeFontOrNarrowWidth() {
        // Default layout preserved on standard viewports at <= 1.3f font scale and narrow widths below 1.15f
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 360.dp, fontScale = 1.0f))
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 360.dp, fontScale = 1.14f))
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 400.dp, fontScale = 1.15f))
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 400.dp, fontScale = 1.3f))
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.0f))
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.3f))
        assertFalse(shouldScrollCompactNavBar(windowWidthDp = 840.dp, fontScale = 1.3f))

        // Triggers on narrow widths (< 400.dp) once font scale reaches 1.15f
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 360.dp, fontScale = 1.15f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 360.dp, fontScale = 1.3f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 399.dp, fontScale = 1.15f))

        // Triggers when fontScale > 1.3f
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.31f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.5f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 2.0f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 840.dp, fontScale = 2.0f))

        // Triggers when windowWidthDp < 360.dp
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 359.dp, fontScale = 1.0f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 320.dp, fontScale = 1.0f))
        assertTrue(shouldScrollCompactNavBar(windowWidthDp = 320.dp, fontScale = 2.0f))
    }

    @Test
    fun computeCompactNavBarSlotTextBudgetDp_deductsLeadingReservedWidthAndGap() {
        val withoutLeading = computeCompactNavBarSlotTextBudgetDp(
            availableWidthDp = 360.dp,
            itemCount = 5,
            barHorizontalPadding = 4.dp,
            interTabSpacing = 4.dp,
            tabHorizontalPadding = 2.dp,
            leadingReservedWidthDp = 0.dp,
        )
        // (360 - 8 - 16) / 5 - 4 = 67.2 - 4 = 63.2dp
        assertEquals(63.2f, withoutLeading.value, 0.01f)

        val withStartOrb = computeCompactNavBarSlotTextBudgetDp(
            availableWidthDp = 360.dp,
            itemCount = 5,
            barHorizontalPadding = 4.dp,
            interTabSpacing = 4.dp,
            tabHorizontalPadding = 2.dp,
            leadingReservedWidthDp = 48.dp,
        )
        // Leading control adds 1 extra inter-item gap: (360 - 8 - 48 - 20) / 5 - 4 = 56.8 - 4 = 52.8dp
        assertEquals(52.8f, withStartOrb.value, 0.01f)
        assertTrue(withStartOrb < withoutLeading)

        // Degenerate inputs clamp cleanly to 0.dp
        assertEquals(
            0.dp,
            computeCompactNavBarSlotTextBudgetDp(
                availableWidthDp = 40.dp,
                itemCount = 5,
                barHorizontalPadding = 4.dp,
                interTabSpacing = 4.dp,
                tabHorizontalPadding = 2.dp,
                leadingReservedWidthDp = 64.dp,
            ),
        )
        assertEquals(
            0.dp,
            computeCompactNavBarSlotTextBudgetDp(
                availableWidthDp = 360.dp,
                itemCount = 0,
                barHorizontalPadding = 4.dp,
                interTabSpacing = 4.dp,
                tabHorizontalPadding = 2.dp,
            ),
        )
    }

    @Test
    fun computeCompactNavBarSlotTextBudgetDp_deductsInlineIconAndBadgeReservedWidths() {
        val baseBudget = computeCompactNavBarSlotTextBudgetDp(
            availableWidthDp = 360.dp,
            itemCount = 5,
            barHorizontalPadding = 4.dp,
            interTabSpacing = 4.dp,
            tabHorizontalPadding = 2.dp,
        )
        // Base budget: (360 - 8 - 16) / 5 - 4 = 63.2dp
        assertEquals(63.2f, baseBudget.value, 0.01f)

        val withInlineIcon = computeCompactNavBarSlotTextBudgetDp(
            availableWidthDp = 360.dp,
            itemCount = 5,
            barHorizontalPadding = 4.dp,
            interTabSpacing = 4.dp,
            tabHorizontalPadding = 2.dp,
            inlineIconReservedWidthDp = 20.dp,
        )
        assertEquals(43.2f, withInlineIcon.value, 0.01f)

        val withInlineIconAndBadge = computeCompactNavBarSlotTextBudgetDp(
            availableWidthDp = 360.dp,
            itemCount = 5,
            barHorizontalPadding = 4.dp,
            interTabSpacing = 4.dp,
            tabHorizontalPadding = 2.dp,
            inlineIconReservedWidthDp = 20.dp,
            inlineBadgeReservedWidthDp = 24.dp,
        )
        assertEquals(19.2f, withInlineIconAndBadge.value, 0.01f)
        assertTrue(withInlineIconAndBadge < withInlineIcon)
        assertTrue(withInlineIcon < baseBudget)

        // Negative reservations are clamped to 0.dp and overflow clamps cleanly to 0.dp
        val withNegativeReservation = computeCompactNavBarSlotTextBudgetDp(
            availableWidthDp = 360.dp,
            itemCount = 5,
            barHorizontalPadding = 4.dp,
            interTabSpacing = 4.dp,
            tabHorizontalPadding = 2.dp,
            inlineIconReservedWidthDp = (-8).dp,
            inlineBadgeReservedWidthDp = (-4).dp,
        )
        assertEquals(baseBudget.value, withNegativeReservation.value, 0.01f)

        assertEquals(
            0.dp,
            computeCompactNavBarSlotTextBudgetDp(
                availableWidthDp = 360.dp,
                itemCount = 5,
                barHorizontalPadding = 4.dp,
                interTabSpacing = 4.dp,
                tabHorizontalPadding = 2.dp,
                inlineIconReservedWidthDp = 40.dp,
                inlineBadgeReservedWidthDp = 40.dp,
            ),
        )
    }

    @Test
    fun navDestinationCompactShortLabel_usesShortLabelsOnNarrowAndMonospaceNonScrollableBars() {
        assertEquals(R.string.tab_chat_compact, NavDestination.CHAT.compactShortLabelRes)
        assertEquals(R.string.tab_people_compact, NavDestination.FRIENDS.compactShortLabelRes)
        assertEquals(R.string.tab_inventory_compact, NavDestination.INVENTORY.compactShortLabelRes)
        val destinationsWithCompactShortLabel = setOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.INVENTORY,
        )
        NavDestination.entries.filter { it !in destinationsWithCompactShortLabel }.forEach { dest ->
            assertEquals(
                "Expected ${dest.name} compactShortLabelRes to default to labelRes",
                dest.labelRes,
                dest.compactShortLabelRes,
            )
        }

        // Narrow non-scrollable compact bar (< 400.dp) resolves compact short label
        assertTrue(shouldUseCompactShortTabLabel(windowWidthDp = 360.dp, isScrollable = false))
        assertTrue(shouldUseCompactShortTabLabel(windowWidthDp = 399.dp, isScrollable = false))
        assertEquals(
            R.string.tab_inventory_compact,
            resolveTabLabelRes(NavDestination.INVENTORY, useRailLabel = false, useCompactShortLabel = true),
        )
        assertEquals(
            R.string.tab_people_compact,
            resolveTabLabelRes(NavDestination.FRIENDS, useRailLabel = false, useCompactShortLabel = true),
        )
        assertEquals(
            R.string.tab_chat_compact,
            resolveTabLabelRes(NavDestination.CHAT, useRailLabel = false, useCompactShortLabel = true),
        )

        // Scrollable compact bars, >= 400.dp non-monospace compact bars, and wide rails preserve full / rail labels
        assertFalse(shouldUseCompactShortTabLabel(windowWidthDp = 360.dp, isScrollable = true))
        assertFalse(shouldUseCompactShortTabLabel(windowWidthDp = 400.dp, isScrollable = false))
        assertFalse(shouldUseCompactShortTabLabel(windowWidthDp = 360.dp, isScrollable = false, useRailLabel = true))

        // Monospace / Terminal compact bars keep short labels active below 480.dp
        assertTrue(
            shouldUseCompactShortTabLabel(
                windowWidthDp = 400.dp,
                isScrollable = false,
                useMonospaceShortLabelThreshold = true,
            ),
        )
        assertTrue(
            shouldUseCompactShortTabLabel(
                windowWidthDp = 412.dp,
                isScrollable = false,
                useMonospaceShortLabelThreshold = true,
            ),
        )
        assertTrue(
            shouldUseCompactShortTabLabel(
                windowWidthDp = 479.dp,
                isScrollable = false,
                useMonospaceShortLabelThreshold = true,
            ),
        )
        assertFalse(
            shouldUseCompactShortTabLabel(
                windowWidthDp = 480.dp,
                isScrollable = false,
                useMonospaceShortLabelThreshold = true,
            ),
        )
        assertFalse(
            shouldUseCompactShortTabLabel(
                windowWidthDp = 412.dp,
                isScrollable = true,
                useMonospaceShortLabelThreshold = true,
            ),
        )
        assertFalse(
            shouldUseCompactShortTabLabel(
                windowWidthDp = 412.dp,
                isScrollable = false,
                useRailLabel = true,
                useMonospaceShortLabelThreshold = true,
            ),
        )

        assertEquals(
            R.string.tab_inventory,
            resolveTabLabelRes(NavDestination.INVENTORY, useRailLabel = false, useCompactShortLabel = false),
        )
        assertEquals(
            R.string.tab_inventory,
            resolveTabLabelRes(NavDestination.INVENTORY, useRailLabel = true, useCompactShortLabel = false),
        )
    }

    @Test
    fun shouldScrollCompactNavBar_sharesLargeFontThresholdWithHeaderActions() {
        val scales = listOf(0.85f, 1.0f, 1.3f, 1.31f, 1.5f, 2.0f)
        for (s in scales) {
            assertEquals(
                "Large font-scale threshold mismatch at fontScale=$s",
                shouldCollapseHeaderActions(screenWidthDp = 840, fontScale = s),
                shouldScrollCompactNavBar(screenWidthDp = 840, fontScale = s),
            )
        }
    }

    @Test
    fun computeAdaptiveRailWidth_scalesProportionallyAndRespectsCaps() {
        // Never shrinks below baseWidth at small/default font scales
        assertEquals(72.dp, computeAdaptiveRailWidth(baseWidth = 72.dp, fontScale = 0.85f, windowWidthDp = 840.dp))
        assertEquals(72.dp, computeAdaptiveRailWidth(baseWidth = 72.dp, fontScale = 1.0f, windowWidthDp = 840.dp))

        // Proportional scaling on wide screen below 148.dp cap
        assertEquals(102.dp, computeAdaptiveRailWidth(baseWidth = 68.dp, fontScale = 1.5f, windowWidthDp = 840.dp))
        assertEquals(114.dp, computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 1.5f, windowWidthDp = 840.dp))
        assertEquals(132.dp, computeAdaptiveRailWidth(baseWidth = 88.dp, fontScale = 1.5f, windowWidthDp = 840.dp))

        // Capped at 148.dp on wide screen at 200% font scale
        assertEquals(148.dp, computeAdaptiveRailWidth(baseWidth = 88.dp, fontScale = 2.0f, windowWidthDp = 840.dp))
        assertEquals(148.dp, computeAdaptiveRailWidth(baseWidth = 96.dp, fontScale = 2.0f, windowWidthDp = 840.dp))
        assertEquals(148.dp, computeAdaptiveRailWidth(baseWidth = 124.dp, fontScale = 2.0f, windowWidthDp = 840.dp))

        // Capped at 35% of viewport width on narrow 320.dp screen (320 * 0.35 = 112.dp)
        assertEquals(112.dp, computeAdaptiveRailWidth(baseWidth = 68.dp, fontScale = 2.0f, windowWidthDp = 320.dp))
        assertEquals(112.dp, computeAdaptiveRailWidth(baseWidth = 78.dp, fontScale = 2.0f, windowWidthDp = 320.dp))

        // Base width is preserved if viewport 35% cap is narrower than baseWidth
        assertEquals(124.dp, computeAdaptiveRailWidth(baseWidth = 124.dp, fontScale = 2.0f, windowWidthDp = 320.dp))
    }

    @Test
    fun shouldScrollSegmentedSubViewBar_autoScrollsOnLargeFontOrNarrowWidthEvenForFewEntries() {
        // Default layout preserved for <= 3 entries at default scale & standard width
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 412.dp,
                fontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 360.dp,
                fontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 412.dp,
                fontScale = 1.3f,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 360.dp,
                fontScale = 1.3f,
            ),
        )

        // Auto-scrolls at 200% font scale even for 2 or 3 entries
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 412.dp,
                fontScale = 2.0f,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 412.dp,
                fontScale = 2.0f,
            ),
        )

        // Auto-scrolls on 320dp screen width even for 2 or 3 entries
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 320.dp,
                fontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 320.dp,
                fontScale = 1.0f,
            ),
        )

        // Explicit scrollable, > 3 entries, or PIVOT always scrolls
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = true,
                segStyle = SegStyle.FILL,
                windowWidthDp = 840.dp,
                fontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 4,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 840.dp,
                fontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 2,
                explicitScrollable = false,
                segStyle = SegStyle.PIVOT,
                windowWidthDp = 840.dp,
                fontScale = 1.0f,
            ),
        )
    }

    @Test
    fun adaptiveCompactNavBar_wiresBringIntoViewOnSelectionAndFocusAndKeepsA11yContracts() {
        val primitives = uiFile("ShellChromePrimitives.kt")
        val navBarFn = sliceFunction(primitives, "internal fun <T> AdaptiveCompactNavBar(")

        listOf(
            "rememberShouldScrollCompactNavBar(",
            "rememberCompactNavBarNeedsOverflowScroll(",
            "BringIntoViewRequester()",
            "LaunchedEffect(isSelected, isScrollable)",
            ".bringIntoViewRequester(bringIntoViewRequester)",
            ".onFocusChanged",
            ".selectableGroup()",
            "minHeight = 48.dp",
        ).forEach { expected ->
            assertTrue("Expected $expected in AdaptiveCompactNavBar", expected in navBarFn)
        }
    }

    @Test
    fun themedSegmentedSubViewBar_wiresSharedThresholdAndBringIntoView() {
        val src = KotlinPackageSourceLookup.readPackageSource(
            moduleDir = "viewer-ui-components",
            packageName = "app.linkpoint.viewer.ui.components",
            symbolName = "ThemedSegmentedSubViewBar",
        )

        assertTrue("rememberShouldScrollCompactNavBar()" in src)
        assertTrue("BringIntoViewRequester()" in src)
        assertTrue("LaunchedEffect(selected, useScroll, isPlaced)" in src)
        assertTrue(".bringIntoViewRequester(bringIntoViewRequester)" in src)
        assertTrue(".onFocusChanged" in src)
        assertTrue("subview_tab_" in src)
    }

    @Test
    fun allCompactShellBars_adoptAdaptiveCompactNavBarAndM3ExpressiveSwitches() {
        val rootNav = listOf(
            "RootNavChromeShells.kt",
            "RootNavMetroAndRuleShells.kt",
            "RootNavEditorialAndDockShells.kt",
        ).joinToString("\n", transform = ::uiFile)
        val rootOrbital = uiFile("RootOrbitalShell.kt")
        val canonical = uiFile("CanonicalPackShells.kt")
        val design = uiPackageSource()
        val classic = uiPackageSource()

        val expectedCompactBarShells =
            listOf(
                rootNav to "internal fun PolishedGlassShell(",
                rootNav to "internal fun TerminalWireframeShell(",
                rootNav to "internal fun MetroPivotShell(",
                rootNav to "internal fun PressEditorialShell(",
                rootOrbital to "internal fun OrbitalHudShell(",
                uiFile("CompactDockShell.kt") to "internal fun CompactDockShell(",
                canonical to "internal fun BrutalistShell(",
                canonical to "internal fun SkeuomorphShell(",
                design to "internal fun PipBoyConsoleShell(",
                design to "internal fun StargateCommandShell(",
                design to "internal fun LiquidGlassShell(",
                design to "internal fun M3ExpressiveShell(",
                classic to "internal fun WinampClassicShell(",
                classic to "internal fun Win95ClassicShell(",
                classic to "internal fun FrutigerAeroShell(",
                classic to "internal fun PspXmbShell(",
                classic to "internal fun MacAquaShell(",
            )

        for ((src, sig) in expectedCompactBarShells) {
            val body = sliceFunction(src, sig)
            assertTrue(
                "$sig must use AdaptiveCompactNavBar for compact/horizontal navigation",
                "AdaptiveCompactNavBar(" in body,
            )
        }

        val m3Body = sliceFunction(design, "internal fun M3ExpressiveShell(")
        assertTrue(
            "M3ExpressiveShell must wire overflowFadeColor to surfaceContainerHigh on AdaptiveCompactNavBar",
            "overflowFadeColor = cs.surfaceContainerHigh" in m3Body,
        )
        assertTrue(
            "M3ExpressiveShell must supply overflowLabelStyle to AdaptiveCompactNavBar",
            "overflowLabelStyle =" in m3Body,
        )
        assertFalse(
            "M3ExpressiveShell must not fall back to Material 3 NavigationBar",
            "NavigationBar(" in m3Body,
        )
    }

    @Test
    fun cyberpunkCompactBar_wiresOverflowScrollMeasurementAndForceScroll() {
        val canonical = uiFile("CanonicalPackShells.kt")
        val cyberpunkBody = sliceFunction(canonical, "internal fun CyberpunkShell(")

        assertTrue(
            "CyberpunkShell must use AdaptiveCompactNavBar for compact navigation",
            "AdaptiveCompactNavBar(" in cyberpunkBody,
        )
        assertTrue(
            "CyberpunkShell must supply overflowLabelStyle to AdaptiveCompactNavBar",
            "overflowLabelStyle =" in cyberpunkBody,
        )
        assertTrue(
            "CyberpunkShell must supply overflowLabelCasing to AdaptiveCompactNavBar",
            "overflowLabelCasing =" in cyberpunkBody,
        )
    }

    @Test
    fun winampTitlebarAndLcarsLowerSpine_useDefaultMinSizeInsteadOfFixedHeight() {
        val classic = uiPackageSource()
        val winamp = sliceFunction(classic, "internal fun WinampClassicShell(")
        assertFalse(
            "Winamp titlebar must not clamp text container to fixed .height(22.dp)",
            ".height(22.dp)" in winamp,
        )
        assertFalse(
            "Winamp titlebar button must not clamp glyph to fixed .size(14.dp)",
            ".size(14.dp)" in winamp,
        )
        assertTrue(
            "Winamp titlebar must use defaultMinSize(minHeight = 22.dp)",
            "defaultMinSize(minHeight = 22.dp)" in winamp,
        )
        assertTrue(
            "Winamp titlebar button must use defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)",
            "defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)" in winamp,
        )

        val lcarsSrc = uiFile("LcarsSplitFrameSections.kt")
        val lcars = sliceFunction(lcarsSrc, "internal fun LcarsStartRailSpine(")
        assertFalse(
            "LCARS lower spine fill block must not clamp text container to fixed .height(22.dp)",
            ".height(22.dp)" in lcars,
        )
        assertFalse(
            "LCARS lower spine fill block must have zero minimum height instead of defaultMinSize(minHeight = 22.dp)",
            "defaultMinSize(minHeight = 22.dp)" in lcars,
        )
    }

    @Test
    fun allShellRails_useAdaptiveWidthAndAllowTwoLineWrapping() {
        val rootNav = listOf(
            "RootNavChromeShells.kt",
            "RootNavMetroAndRuleShells.kt",
            "RootNavEditorialAndDockShells.kt",
        ).joinToString("\n", transform = ::uiFile)
        val rootLcars = uiFile("RootLcarsShell.kt")
        val lcarsSections = uiFile("LcarsSplitFrameSections.kt")
        val rootOrbital = uiFile("RootOrbitalShell.kt")
        val canonical = uiFile("CanonicalPackShells.kt")
        val design = uiPackageSource()
        val classic = uiPackageSource()

        val shellsWithAdaptiveRails =
            listOf(
                rootNav to "internal fun TerminalWireframeShell(",
                rootLcars to "internal fun LcarsSplitFrameShell(",
                rootNav to "internal fun RuleAndRailShell(",
                rootNav to "internal fun PressEditorialShell(",
                rootOrbital to "internal fun OrbitalHudShell(",
                uiFile("CompactDockShell.kt") to "internal fun CompactDockShell(",
                canonical to "internal fun SwissGridShell(",
                canonical to "internal fun BrutalistShell(",
                canonical to "internal fun SkeuomorphShell(",
                canonical to "internal fun CyberpunkShell(",
                design to "internal fun PipBoyConsoleShell(",
                design to "internal fun StargateCommandShell(",
                design to "internal fun LiquidGlassShell(",
                classic to "internal fun WinampClassicShell(",
                classic to "internal fun FrutigerAeroShell(",
                classic to "internal fun PspXmbShell(",
                classic to "internal fun MacAquaShell(",
            )

        for ((src, sig) in shellsWithAdaptiveRails) {
            val body = if (sig == "internal fun LcarsSplitFrameShell(") {
                sliceFunction(src, sig) + "\n" + lcarsSections
            } else {
                sliceFunction(src, sig)
            }
            assertTrue(
                "$sig must use baseWidth or rememberAdaptiveRailWidth for its rail",
                "baseWidth =" in body || "rememberAdaptiveRailWidth(" in body,
            )
            assertTrue(
                "$sig rail labels must allow 2 lines",
                "maxLines = 2" in body ||
                    "maxLines = if (isCompressed) 1 else 2" in body ||
                    "maxLines = if (railScope.fitMetrics.compressionPass > 0) 1 else 2" in body ||
                    "ShellVerticalRailItemContent(" in body ||
                    ("WinampClassicShell" in sig && sliceFunction(classic, "private fun WinampTransportTabButton(").contains("if (useRailLabel) 2 else 1")),
            )
        }

        // Material 3 NavigationRail shells natively size width and wrap labels to 2 lines (clamping to 1 line when compressed)
        for ((src, sig) in listOf(rootNav to "internal fun PolishedGlassShell(", design to "internal fun M3ExpressiveShell(")) {
            val body = sliceFunction(src, sig)
            val usesSharedVerticalItem = "ShellVerticalRailItemContent(" in body
            assertTrue(
                "$sig must allow maxLines = 2 on rail labels",
                "maxLines = 2" in body || "maxLines = if (isCompressed) 1 else 2" in body || usesSharedVerticalItem,
            )
            assertTrue(
                "$sig must enable softWrap = true on rail labels",
                "softWrap = true" in body || usesSharedVerticalItem,
            )
        }
    }

    @Test
    fun computeFitRailMetrics_unconstrainedHeightPreservesBaseDimensions() {
        val metrics = computeFitRailMetrics(
            availableHeight = 900.dp,
            itemCount = 12,
            baseItemHeight = 52.dp,
            baseHeaderHeight = 40.dp,
            baseGap = 6.dp,
        )
        assertEquals(0, metrics.compressionPass)
        assertFalse(metrics.requiresScroll)
        assertEquals(52.dp, metrics.itemHeight)
        assertEquals(40.dp, metrics.headerHeight)
        assertEquals(6.dp, metrics.itemSpacing)
        assertTrue(metrics.totalHeight <= 900.dp)
    }

    @Test
    fun computeFitRailMetrics_pass1CompressesItemsProportionallyAtStandardTabletHeight() {
        // 12 * 56dp + 40dp header + 12 * 6dp gaps = 784dp > 690dp.
        // Pass 1 scales items proportionally down to >= 48dp to fit 690dp without shrinking gaps or header.
        val metrics = computeFitRailMetrics(
            availableHeight = 690.dp,
            itemCount = 12,
            baseItemHeight = 56.dp,
            baseHeaderHeight = 40.dp,
            baseGap = 6.dp,
            primaryItemMinHeight = 48.dp,
        )
        assertEquals(1, metrics.compressionPass)
        assertFalse(metrics.requiresScroll)
        assertTrue("Expected itemHeight in [48dp, 56dp), got ${metrics.itemHeight}", metrics.itemHeight >= 48.dp && metrics.itemHeight < 56.dp)
        assertEquals(6.dp, metrics.itemSpacing)
        assertEquals(40.dp, metrics.headerHeight)
        assertTrue(metrics.totalHeight <= 690.5.dp)
    }

    @Test
    fun computeFitRailMetrics_pass2ReducesGapBeforeTouchingHeader() {
        // 12 * 48dp = 576dp; header = 40dp; 12 * 6dp gaps = 72dp -> Pass 1 floor total = 688dp > 650dp.
        // Pass 2 reduces gap toward 2dp (688 - 48 = 640dp <= 650dp) without touching header.
        val metrics = computeFitRailMetrics(
            availableHeight = 650.dp,
            itemCount = 12,
            baseItemHeight = 56.dp,
            baseHeaderHeight = 40.dp,
            baseGap = 6.dp,
            primaryItemMinHeight = 48.dp,
        )
        assertEquals(2, metrics.compressionPass)
        assertFalse(metrics.requiresScroll)
        assertEquals(48.dp, metrics.itemHeight)
        assertTrue("Expected gap in [2dp, 6dp), got ${metrics.itemSpacing}", metrics.itemSpacing >= 2.dp && metrics.itemSpacing < 6.dp)
        assertEquals(40.dp, metrics.headerHeight)
        assertTrue(metrics.totalHeight <= 650.5.dp)
    }

    @Test
    fun computeFitRailMetrics_pass3ReducesHeaderDownTo28dp() {
        // Pass 1+2 floor total: 12 * 48dp (576dp) + 12 * 2dp (24dp) + 48dp header = 648dp > 632dp.
        // Pass 3 reduces header from 48dp down to 32dp (>= 28dp) to fit 632dp.
        val metrics = computeFitRailMetrics(
            availableHeight = 632.dp,
            itemCount = 12,
            baseItemHeight = 52.dp,
            baseHeaderHeight = 48.dp,
            baseGap = 6.dp,
            primaryItemMinHeight = 48.dp,
        )
        assertEquals(3, metrics.compressionPass)
        assertFalse(metrics.requiresScroll)
        assertEquals(48.dp, metrics.itemHeight)
        assertEquals(2.dp, metrics.itemSpacing)
        assertTrue("Expected headerHeight in [28dp, 48dp), got ${metrics.headerHeight}", metrics.headerHeight >= 28.dp && metrics.headerHeight < 48.dp)
        assertTrue(metrics.totalHeight <= 632.5.dp)
    }

    @Test
    fun computeFitRailMetrics_pass4CompressesTightLandscapeAndExpandedLcarsSubViews() {
        // Tight 560dp height with standard 48dp floor triggers Pass 4 and requiresScroll = true
        val standardTight = computeFitRailMetrics(
            availableHeight = 560.dp,
            itemCount = 12,
            baseItemHeight = 52.dp,
            baseHeaderHeight = 36.dp,
            baseGap = 6.dp,
            primaryItemMinHeight = 48.dp,
            secondaryItemMinHeight = 48.dp,
        )
        assertEquals(4, standardTight.compressionPass)
        assertTrue("Standard 48dp floor must enable scroll at 560dp", standardTight.requiresScroll)
        assertEquals(48.dp, standardTight.itemHeight)
        assertEquals(2.dp, standardTight.itemSpacing)
        assertEquals(28.dp, standardTight.headerHeight)

        // Expanded LCARS sub-views (12 primary + 4 sub-views) at 690dp compresses smoothly to fit
        val lcarsExpanded = computeFitRailMetrics(
            availableHeight = 690.dp,
            itemCount = 12,
            subItemCount = 4,
            baseItemHeight = 52.dp,
            baseSubItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = 40.dp,
            primarySubItemMinHeight = 36.dp,
            secondaryItemMinHeight = 30.dp,
            secondarySubItemMinHeight = 30.dp,
            extraFixedHeight = 22.dp,
        )
        assertFalse("Expanded LCARS sub-views should fit at 690dp", lcarsExpanded.requiresScroll)
        assertTrue(lcarsExpanded.itemHeight >= 30.dp)
        assertTrue(lcarsExpanded.subItemHeight >= 30.dp)
        assertTrue(lcarsExpanded.totalHeight <= 690.5.dp)

        // Extreme constrained height (420dp with 12 primary + 4 sub-views) hits secondary 30dp floor and falls back to scroll
        val lcarsOverflow = computeFitRailMetrics(
            availableHeight = 420.dp,
            itemCount = 12,
            subItemCount = 4,
            baseItemHeight = 52.dp,
            baseSubItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = 40.dp,
            primarySubItemMinHeight = 36.dp,
            secondaryItemMinHeight = 30.dp,
            secondarySubItemMinHeight = 30.dp,
            extraFixedHeight = 22.dp,
        )
        assertEquals(4, lcarsOverflow.compressionPass)
        assertTrue("Extreme constrained height must set requiresScroll = true", lcarsOverflow.requiresScroll)
        assertEquals(30.dp, lcarsOverflow.itemHeight)
        assertEquals(30.dp, lcarsOverflow.subItemHeight)
        assertEquals(2.dp, lcarsOverflow.itemSpacing)
    }

    @Test
    fun computeFitRailMetrics_pass4BudgetsDualActivePinnedPrimaryItemsWithoutExceedingAvailableHeight() {
        // LCARS split-cockpit with 2 pinned active primary destinations (48dp each) + 10 compressible
        // primary items + 4 inline sub-views at 620dp available height.
        val metrics = computeFitRailMetrics(
            availableHeight = 620.dp,
            itemCount = 12,
            subItemCount = 4,
            baseItemHeight = 58.dp,
            baseSubItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            primarySubItemMinHeight = 36.dp,
            secondaryItemMinHeight = SHELL_FIT_RAIL_DENSE_MIN_HEIGHT,
            secondarySubItemMinHeight = SHELL_FIT_RAIL_DENSE_MIN_HEIGHT,
            extraFixedHeight = 8.dp,
            pinnedPrimaryItemCount = 2,
        )
        assertEquals(4, metrics.compressionPass)
        assertFalse("Dual-active LCARS rail with 4 sub-views should fit in 620dp", metrics.requiresScroll)
        assertTrue(
            "Non-pinned primary items (${metrics.itemHeight}) must respect 30dp secondary floor",
            metrics.itemHeight >= SHELL_FIT_RAIL_DENSE_MIN_HEIGHT,
        )
        assertTrue(
            "Sub-items (${metrics.subItemHeight}) must respect 30dp secondary floor",
            metrics.subItemHeight >= SHELL_FIT_RAIL_DENSE_MIN_HEIGHT,
        )
        // Verify exact budget including the 2 pinned 48dp primary items does not exceed availableHeight.
        val renderedTotal = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT * 2 +
            metrics.itemHeight * 10 +
            metrics.subItemHeight * 4 +
            metrics.itemSpacing * 15 +
            8.dp
        assertTrue(
            "Rendered dual-active total ($renderedTotal) must stay <= 620.5dp",
            renderedTotal <= 620.5.dp,
        )
        assertEquals(renderedTotal.value, metrics.totalHeight.value, 0.5f)
    }

    @Test
    fun shouldUsePipBoyTwoRowTelemetryGrid_switchesAtLargeFontScaleLargeTypeOrNarrowWidth() {
        // Default 1.0x and below-1.3x scales on viewports wider than 420dp keep the single-row four-cell layout.
        assertFalse(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 421.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertFalse(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 421.dp, effectiveFontScale = effectiveFontScale(1.29f, false)))
        assertFalse(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 840.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))

        // Threshold 1.3x, 1.5x, and 2.0x font scales switch to the 2x2 grid on all widths.
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 421.dp, effectiveFontScale = effectiveFontScale(1.3f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 840.dp, effectiveFontScale = effectiveFontScale(1.3f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 412.dp, effectiveFontScale = effectiveFontScale(1.5f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 840.dp, effectiveFontScale = effectiveFontScale(2.0f, false)))

        // Enabling Large Type raises effectiveFontScale to the 1.35x floor and triggers the 2x2 grid.
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(1.0f, true)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 840.dp, effectiveFontScale = effectiveFontScale(1.0f, true)))

        // Standard portrait phone widths (<= 420dp) switch to the 2x2 grid even at 1.0x font scale so POS/L$/CRT never clip.
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 420.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 412.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 384.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 359.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertTrue(shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = 320.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
    }

    @Test
    fun shouldStackPipBoyTelemetryCells_stacksAtLargeScaleOnCompactOrVeryLargeScaleOverall() {
        // Unstacked at standard and moderate scales on compact and wide viewports.
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 320.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(1.0f, false)))
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(1.35f, false)))
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(1.49f, false)))
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 361.dp, effectiveFontScale = effectiveFontScale(1.5f, false)))
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 412.dp, effectiveFontScale = effectiveFontScale(1.5f, false)))
        assertFalse(shouldStackPipBoyTelemetryCells(maxWidth = 412.dp, effectiveFontScale = effectiveFontScale(1.74f, false)))

        // Stacked at >= 1.5x on compact widths (<= 360dp).
        assertTrue(shouldStackPipBoyTelemetryCells(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(1.5f, false)))
        assertTrue(shouldStackPipBoyTelemetryCells(maxWidth = 320.dp, effectiveFontScale = effectiveFontScale(1.5f, false)))
        assertTrue(shouldStackPipBoyTelemetryCells(maxWidth = 360.dp, effectiveFontScale = effectiveFontScale(2.0f, false)))

        // Stacked at >= 1.75x regardless of viewport width.
        assertTrue(shouldStackPipBoyTelemetryCells(maxWidth = 361.dp, effectiveFontScale = effectiveFontScale(1.75f, false)))
        assertTrue(shouldStackPipBoyTelemetryCells(maxWidth = 412.dp, effectiveFontScale = effectiveFontScale(1.75f, false)))
        assertTrue(shouldStackPipBoyTelemetryCells(maxWidth = 840.dp, effectiveFontScale = effectiveFontScale(2.0f, false)))
    }

    @Test
    fun computeFitRailMetrics_fontScaleScalesFloorsAndTriggersScrollBeforeOverflow() {
        val base10 = computeFitRailMetrics(
            availableHeight = 640.dp,
            itemCount = 12,
            baseItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = 48.dp,
            fontScale = 1.0f,
        )
        assertFalse("1.0x should fit 12x48dp + 11x4dp = 620dp in 640dp", base10.requiresScroll)
        assertEquals(0, base10.compressionPass)
        assertEquals(48.dp, base10.itemHeight)

        // At 1.3x, 12 items with scaled floor (48 + ceil(16*0.3) = 53dp) + 11x2dp = 658dp > 640dp.
        val scaled13 = computeFitRailMetrics(
            availableHeight = 640.dp,
            itemCount = 12,
            baseItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = 48.dp,
            fontScale = 1.3f,
        )
        assertTrue("1.3x scaled rail must trigger requiresScroll at 640dp", scaled13.requiresScroll)
        assertTrue("1.3x item floor (${scaled13.itemHeight}) must exceed 48dp", scaled13.itemHeight > 48.dp)

        // At 1.5x, 12 items with scaled floor (48 + 8 = 56dp) + 11x2dp = 694dp > 680dp.
        val scaled15 = computeFitRailMetrics(
            availableHeight = 680.dp,
            itemCount = 12,
            baseItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = 48.dp,
            fontScale = 1.5f,
        )
        assertTrue("1.5x scaled rail must trigger requiresScroll at 680dp", scaled15.requiresScroll)
        assertEquals(56.dp, scaled15.itemHeight)

        // Non-finite or sub-1.0 fontScale sanitizes to 1.0f without shrinking below 48dp.
        val nanMetrics = computeFitRailMetrics(
            availableHeight = 640.dp,
            itemCount = 12,
            baseItemHeight = 48.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = 48.dp,
            fontScale = Float.NaN,
        )
        assertEquals(base10, nanMetrics)
    }

    @Test
    fun resolveAdaptiveM3RailMetrics_appliesTopSpacerAtPass0AndReclaimsWhenCompressed() {
        // 12 * 68dp + 11 * 4dp + 4dp extraFixed = 864dp; with 8dp topSpacer = 872dp.
        val exactUncompressed = resolveAdaptiveM3RailMetrics(
            availableHeight = 872.dp,
            topSpacerHeight = 8.dp,
            itemCount = 12,
            baseItemHeight = 68.dp,
            baseHeaderHeight = 0.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 4.dp,
        )
        assertEquals(0, exactUncompressed.fitMetrics.compressionPass)
        assertEquals(8.dp, exactUncompressed.appliedTopSpacerHeight)
        assertFalse(exactUncompressed.fitMetrics.requiresScroll)

        // Dropping 4dp below 872dp forces compression and reclaims the full 8dp topSpacerHeight.
        val compressedBoundary = resolveAdaptiveM3RailMetrics(
            availableHeight = 868.dp,
            topSpacerHeight = 8.dp,
            itemCount = 12,
            baseItemHeight = 68.dp,
            baseHeaderHeight = 0.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 4.dp,
        )
        assertEquals(0.dp, compressedBoundary.appliedTopSpacerHeight)
        assertFalse(compressedBoundary.fitMetrics.requiresScroll)

        // Tight boundary at 602dp (12*48 + 11*2 + 4 = 602dp): reclaiming 8dp avoids premature scroll.
        val tightBoundary = resolveAdaptiveM3RailMetrics(
            availableHeight = 602.dp,
            topSpacerHeight = 8.dp,
            itemCount = 12,
            baseItemHeight = 68.dp,
            baseHeaderHeight = 0.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 4.dp,
        )
        assertEquals(0.dp, tightBoundary.appliedTopSpacerHeight)
        assertFalse("Reclaiming 8dp topSpacerHeight must let 602dp rail fit without scroll", tightBoundary.fitMetrics.requiresScroll)
    }

    @Test
    fun shouldDockPipBoyTelemetryInRail_undocksWhenRailHeightInsufficientAndDocksWhenTallEnough() {
        // 1280x800 with 48dp system bars and 16dp vertical padding -> 736dp available: cannot fit 168dp telemetry.
        assertFalse(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = 736.dp,
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = 1.0f,
            ),
        )
        // Tall 960dp portrait tablet rail has ample height to dock telemetry at 1.0x.
        assertTrue(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = 960.dp,
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = 1.0f,
            ),
        )
        // At 1.5x font scale, 960dp can no longer hold 12 scaled items + 252dp scaled telemetry cleanly -> undocks.
        assertFalse(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = 960.dp,
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = 1.5f,
            ),
        )
        // Unspecified or non-finite heights preserve the docked fallback.
        assertTrue(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = Dp.Unspecified,
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = 1.5f,
            ),
        )
        assertTrue(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = Float.POSITIVE_INFINITY.dp,
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    fun pipBoyRail_entersPass1CompressionForSixToTenPinnedItemsOn720To800dpRails() {
        val baseGap = 4.dp
        val dividerThickness = 1.5.dp
        // 720dp landscape (656dp available) with 8 pinned items at 1.0x and
        // 800dp landscape (736dp available) with 8-10 pinned items at 1.0x or 6 items at 1.3x.
        val tightCases = listOf(
            Triple(656.dp, 8, 1.0f),
            Triple(736.dp, 8, 1.0f),
            Triple(736.dp, 10, 1.0f),
            Triple(736.dp, 6, 1.3f),
        )
        for ((availableHeight, itemCount, fontScale) in tightCases) {
            val dockTelemetry = shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = availableHeight,
                baseGap = baseGap,
                mergeHeaderIntoRail = false,
                dividerThickness = dividerThickness,
                fontScale = fontScale,
                itemCount = itemCount,
            )
            val budget = resolvePipBoyRailChromeBudget(
                baseGap = baseGap,
                mergeHeaderIntoRail = false,
                dockTelemetryInRail = dockTelemetry,
                dividerThickness = dividerThickness,
                fontScale = fontScale,
            )
            val metrics = computeFitRailMetrics(
                availableHeight = availableHeight,
                itemCount = itemCount,
                baseItemHeight = PIPBOY_RAIL_BASE_ITEM_HEIGHT,
                baseHeaderHeight = budget.baseHeaderHeight,
                baseGap = baseGap,
                minHeaderHeight = budget.minHeaderHeight,
                extraFixedHeight = budget.extraFixedHeight,
                fontScale = fontScale,
            )
            assertFalse(
                "Pip-Boy rail ($availableHeight, $itemCount items, ${fontScale}x) must fit without scroll",
                metrics.requiresScroll,
            )
            assertTrue(
                "Pip-Boy rail ($availableHeight, $itemCount items, ${fontScale}x) must enter pass-1 compression so tabs clamp instead of overflowing",
                metrics.compressionPass > 0,
            )
            assertTrue(
                "Pip-Boy compressed item height must preserve the 48dp minimum touch target floor",
                metrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            )
        }
    }

    @Test
    fun shouldRelocatePipBoyRailTelemetry_respectsFontScaleAt700dpAnd900dp() {
        // At 700dp with 1.3x-1.5x font scale, 12 scaled items alone overflow the rail,
        // so relocating telemetry would not eliminate rail scrolling (no false positives).
        assertFalse(shouldRelocatePipBoyRailTelemetry(700.dp, 4.dp, 1.dp, 1.3f))
        assertFalse(shouldRelocatePipBoyRailTelemetry(700.dp, 4.dp, 1.dp, 1.5f))
        // At 900dp with 1.3x font scale, 12 scaled items fit alone (701.4dp) but overflow
        // with docked telemetry (928.8dp), so telemetry must relocate (no false negatives).
        assertTrue(shouldRelocatePipBoyRailTelemetry(900.dp, 4.dp, 1.dp, 1.3f))
    }

    @Test
    fun resolvePipBoyRailChromeBudget_sizesTelemetryFromLabelSmallLineHeightUnderLargeType() {
        val baseGap = 4.dp
        val divider = 1.5.dp
        val telemetryChromeOverhead = divider + baseGap * 2

        val undockedAt15x = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = false,
            dividerThickness = divider,
            fontScale = 1.5f,
        )
        val dockedLargeTypeAt15x = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = true,
            dividerThickness = divider,
            fontScale = 1.5f,
            telemetryLineHeight = 33.dp, // 22.sp at 1.5x
            telemetrySpacing = 2.dp,
        )
        val telemetryBlockAt15x = dockedLargeTypeAt15x.extraFixedHeight - undockedAt15x.extraFixedHeight - telemetryChromeOverhead
        assertEquals(300.dp, telemetryBlockAt15x)

        val undockedAt20x = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = false,
            dividerThickness = divider,
            fontScale = 2.0f,
        )
        val dockedLargeTypeAt20x = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = true,
            dividerThickness = divider,
            fontScale = 2.0f,
            telemetryLineHeight = 44.dp, // 22.sp at 2.0x
            telemetrySpacing = 2.dp,
        )
        val telemetryBlockAt20x = dockedLargeTypeAt20x.extraFixedHeight - undockedAt20x.extraFixedHeight - telemetryChromeOverhead
        assertEquals(388.dp, telemetryBlockAt20x)

        // Standard typography never drops below the 168.dp * safeFontScale lower bound.
        val undockedAt10x = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = false,
            dividerThickness = divider,
            fontScale = 1.0f,
        )
        val dockedStandardAt10x = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = true,
            dividerThickness = divider,
            fontScale = 1.0f,
            telemetryLineHeight = 14.dp,
            telemetrySpacing = 2.dp,
        )
        val standardBlockAt10x = dockedStandardAt10x.extraFixedHeight - undockedAt10x.extraFixedHeight - telemetryChromeOverhead
        assertEquals(168.dp, standardBlockAt10x)

        // Unspecified, negative, and non-finite line-height/spacing inputs clamp safely.
        for (invalidLineHeight in listOf(Dp.Unspecified, (-10).dp, Float.NaN.dp, Float.POSITIVE_INFINITY.dp)) {
            val fallbackBudget = resolvePipBoyRailChromeBudget(
                baseGap = baseGap,
                mergeHeaderIntoRail = false,
                dockTelemetryInRail = true,
                dividerThickness = divider,
                fontScale = 1.5f,
                telemetryLineHeight = invalidLineHeight,
                telemetrySpacing = 2.dp,
            )
            val fallbackBlock = fallbackBudget.extraFixedHeight - undockedAt15x.extraFixedHeight - telemetryChromeOverhead
            assertEquals(252.dp, fallbackBlock)
        }
        val sanitizedSpacingBudget = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = true,
            dividerThickness = divider,
            fontScale = 1.5f,
            telemetryLineHeight = 33.dp,
            telemetrySpacing = (-4).dp,
        )
        val sanitizedSpacingBlock = sanitizedSpacingBudget.extraFixedHeight - undockedAt15x.extraFixedHeight - telemetryChromeOverhead
        assertEquals(292.dp, sanitizedSpacingBlock)

        // On a 700dp available rail with 6 items at 1.5x, Large Type (33dp lineHeight -> 300dp block)
        // undocks telemetry instead of falsely docking under the 252dp fallback.
        assertTrue(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = 700.dp,
                baseGap = baseGap,
                mergeHeaderIntoRail = false,
                dividerThickness = divider,
                fontScale = 1.5f,
                itemCount = NavDestination.PRIMARY_ITEMS.size,
            ),
        )
        assertFalse(
            shouldDockPipBoyTelemetryInRail(
                useStartRail = true,
                availableRailHeight = 700.dp,
                baseGap = baseGap,
                mergeHeaderIntoRail = false,
                dividerThickness = divider,
                fontScale = 1.5f,
                itemCount = NavDestination.PRIMARY_ITEMS.size,
                telemetryLineHeight = 33.dp,
                telemetrySpacing = 2.dp,
            ),
        )

        // shouldRelocatePipBoyRailTelemetry also honors telemetryLineHeight when 12 items fit alone
        // (746dp at 1.5x) and overflow only with the 300dp Large Type telemetry block (1056dp).
        assertFalse(
            shouldRelocatePipBoyRailTelemetry(
                availableHeight = 1020.dp,
                baseGap = baseGap,
                dividerThickness = divider,
                fontScale = 1.5f,
            ),
        )
        assertTrue(
            shouldRelocatePipBoyRailTelemetry(
                availableHeight = 1020.dp,
                baseGap = baseGap,
                dividerThickness = divider,
                fontScale = 1.5f,
                telemetryLineHeight = 33.dp,
                telemetrySpacing = 2.dp,
            ),
        )
    }

    @Test
    fun frostedAndModernShells_useSharedHeaderCollapseResolver() {
        val rootNav = listOf(
            "RootNavChromeShells.kt",
            "RootNavMetroAndRuleShells.kt",
            "RootNavEditorialAndDockShells.kt",
        ).joinToString("\n", transform = ::uiFile)
        val rootOrbital = uiFile("RootOrbitalShell.kt")
        val lcarsSections = uiFile("LcarsSplitFrameSections.kt")
        val design = uiPackageSource()
        val classic = uiPackageSource()

        val frostedAndModernShells = listOf(
            rootNav to "internal fun PolishedGlassShell(",
            uiFile("CompactDockShell.kt") to "internal fun CompactDockShell(",
            rootOrbital to "internal fun OrbitalHudShell(",
            lcarsSections to "internal fun LcarsTopHeaderBand(",
            design to "internal fun LiquidGlassShell(",
            design to "internal fun M3ExpressiveShell(",
            classic to "internal fun PspXmbShell(",
        )

        for ((src, sig) in frostedAndModernShells) {
            val body = sliceFunction(src, sig)
            assertTrue(
                "$sig must use rememberShouldCollapseShellHeader and wire collapseToSingleLine on ShellHeaderRow",
                "rememberShouldCollapseShellHeader(" in body && "collapseToSingleLine =" in body,
            )
        }

        val pspXmbBody = sliceFunction(classic, "internal fun PspXmbShell(")
        assertTrue(
            "PspXmbShell must gate portrait pivot strip visibility via RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT using compactPolicy.collapseHeaderToSingleLine",
            "RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT" in pspXmbBody &&
                "compactPolicy.collapseHeaderToSingleLine" in pspXmbBody,
        )
    }
}
