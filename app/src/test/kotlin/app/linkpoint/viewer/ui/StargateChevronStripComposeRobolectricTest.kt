package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.StargateChevronSegmentCache
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.resolveStargateChevronSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StargateChevronStripComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateCommandShell_exposesChevronStripTagSemanticsAndReadoutAcrossDestinations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var isWide by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                Box(Modifier.width(if (isWide) 960.dp else 390.dp).height(760.dp)) {
                    StargateCommandShell(
                        state = ShellChromeState(
                            title = "Stargate",
                            subtitle = "P3X-888",
                            balance = "L$ 0",
                            isWide = isWide,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val destinationsToVerify = listOf(
            NavDestination.CHAT,
            NavDestination.WORLD,
            NavDestination.PARCEL,
            NavDestination.OBJECTS,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
            NavDestination.MORE,
        )

        for (wide in listOf(false, true)) {
            composeRule.runOnUiThread { isWide = wide }
            for (destination in destinationsToVerify) {
                composeRule.runOnUiThread { selectedDestination = destination }
                composeRule.waitForIdle()

                val sector = StargateChevronSector.forDestination(destination)
                val sectorLabel = app.getString(sector.labelRes)
                val destLabel = app.getString(destination.railLabelRes)
                val expectedStateDescription = app.getString(
                    R.string.shell_stargate_chevron_strip_state,
                    sector.chevronNumber,
                    StargateChevronSector.CHEVRON_COUNT,
                    sectorLabel,
                    destLabel,
                )
                val expectedReadout = app.getString(
                    R.string.shell_design_pack_chv_0_locked,
                    sector.chevronNumber,
                    sectorLabel.uppercase(Locale.getDefault()),
                )

                val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
                stripNode.assertIsDisplayed()
                val semanticsConfig = stripNode.fetchSemanticsNode().config
                assertEquals(
                    expectedStateDescription,
                    semanticsConfig.getOrNull(SemanticsProperties.StateDescription),
                )
                assertNull(
                    "StargateChevronStrip must remain non-interactive telemetry indicator",
                    semanticsConfig.getOrNull(SemanticsActions.OnClick),
                )

                composeRule.onNodeWithTag("stargate_chevron_readout")
                    .assertIsDisplayed()
                    .assertTextEquals(expectedReadout)
            }
        }
    }

    @Test
    fun stargateChevronStrip_animatesUnderExpressiveMotionAndSnapsImmediatelyWhenCollapsed() {
        val expressiveMotion = MotionResolver.resolve(
            motionProfile = MotionProfile.EXPRESSIVE,
            reducedMotion = false,
            powerOrThermalSuspended = false,
            expressiveAllowed = true,
        )
        assertTrue(expressiveMotion.isExpressiveActive)
        assertFalse(expressiveMotion.isMotionCollapsed)

        val collapsedMotion = MotionResolver.collapsedFor(MotionProfile.EXPRESSIVE)
        assertTrue(collapsedMotion.isMotionCollapsed)

        var activeMotion by mutableStateOf(expressiveMotion)
        var activeSector by mutableStateOf(StargateChevronSector.COMMS)
        var latestProgress by mutableStateOf<List<Float>>(emptyList())

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                CompositionLocalProvider(LocalLinkpointMotion provides activeMotion) {
                    StargateChevronStrip(
                        activeSector = activeSector,
                        destinationLabel = "More",
                        modifier = Modifier
                            .width(240.dp)
                            .height(10.dp),
                        onEngagementSnapshot = { latestProgress = it },
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals(7, latestProgress.size)
        assertEquals(1f, latestProgress[0], 0.001f)
        assertEquals(0f, latestProgress[6], 0.001f)

        // Under EXPRESSIVE motion, switching to COMMAND animates smoothly rather than snapping at t=0.
        composeRule.runOnUiThread { activeSector = StargateChevronSector.COMMAND }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(48L)
        composeRule.waitForIdle()
        assertTrue(
            "Expected expressive spring animation to be in flight at 48ms (was ${latestProgress[6]})",
            latestProgress[6] in 0.001f..0.99f,
        )

        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()
        assertEquals(1f, latestProgress[6], 0.01f)
        assertEquals(0.65f, latestProgress[0], 0.01f)

        // Under collapsed motion (reduced-motion / power saver / thermal throttle), target state snaps immediately.
        composeRule.runOnUiThread {
            activeMotion = collapsedMotion
            activeSector = StargateChevronSector.CARTOGRAPHY
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals(1f, latestProgress[2], 0.001f)
        assertEquals(0.65f, latestProgress[0], 0.001f)
        assertEquals(0.65f, latestProgress[1], 0.001f)
        assertEquals(0f, latestProgress[6], 0.001f)
    }

    @Test
    fun stargateCommandShell_360dpHighFontScalesKeepStripVisibleAndNonOverlapping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.5f)
        var selectedDestination by mutableStateOf(NavDestination.PARCEL)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(360.dp).height(760.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Stargate",
                                subtitle = "P3X-888",
                                balance = "L$ 0",
                                isWide = false,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnUiThread { activeFontScale = scale }
            composeRule.waitForIdle()

            val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
            val readoutNode = composeRule.onNodeWithTag("stargate_chevron_readout")
            val _ = stripNode.assertIsDisplayed()
            val _ = readoutNode.assertIsDisplayed()

            val stripBounds = stripNode.getBoundsInRoot()
            val readoutBounds = readoutNode.getBoundsInRoot()
            assertTrue(
                "Expected stargate_chevron_strip to keep positive width at ${scale}x font scale, got $stripBounds",
                stripBounds.width > 0.dp,
            )
            assertTrue(
                "Expected stargate_chevron_readout to keep positive width at ${scale}x font scale, got $readoutBounds",
                readoutBounds.width > 0.dp,
            )
            assertTrue(
                "Expected non-overlapping LTR header bounds at ${scale}x font scale: strip=$stripBounds readout=$readoutBounds",
                stripBounds.right <= readoutBounds.left,
            )
        }
    }

    @Test
    fun stargateCommandShell_rtlLayoutMirrorsHeaderOrderWithoutOverlap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(360.dp).height(760.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Stargate",
                                subtitle = "P3X-888",
                                balance = "L$ 0",
                                isWide = false,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.CHAT,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 2.0f)) {
            composeRule.runOnUiThread { activeFontScale = scale }
            composeRule.waitForIdle()

            val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
            val readoutNode = composeRule.onNodeWithTag("stargate_chevron_readout")
            val _ = stripNode.assertIsDisplayed()
            val _ = readoutNode.assertIsDisplayed()

            val stripBounds = stripNode.getBoundsInRoot()
            val readoutBounds = readoutNode.getBoundsInRoot()
            assertTrue(
                "Expected stargate_chevron_strip positive width in RTL at ${scale}x, got $stripBounds",
                stripBounds.width > 0.dp,
            )
            assertTrue(
                "Expected RTL readout to sit to the left of chevron strip without overlap at ${scale}x: readout=$readoutBounds strip=$stripBounds",
                readoutBounds.right <= stripBounds.left,
            )
        }
    }

    @Test
    fun stargateChevronCanvas_handlesZeroWidthAndZeroHeightSafely() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                Box {
                    StargateChevronStrip(
                        activeSector = StargateChevronSector.COMMS,
                        destinationLabel = "Chat",
                        modifier = Modifier
                            .width(0.dp)
                            .height(10.dp),
                    )
                    StargateChevronTelemetryAccent(
                        activeIndex = 2,
                        chevronCount = 7,
                        modifier = Modifier
                            .width(0.dp)
                            .height(8.dp)
                            .testTag("zero_width_chevron_accent"),
                    )
                    StargateChevronTelemetryAccent(
                        activeIndex = 3,
                        chevronCount = 7,
                        modifier = Modifier
                            .width(120.dp)
                            .height(0.dp)
                            .testTag("zero_height_chevron_accent"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").getBoundsInRoot()
        val zeroWidthAccentBounds = composeRule.onNodeWithTag("zero_width_chevron_accent").getBoundsInRoot()
        val zeroHeightAccentBounds = composeRule.onNodeWithTag("zero_height_chevron_accent").getBoundsInRoot()
        assertEquals(0.dp, stripBounds.width)
        assertEquals(0.dp, zeroWidthAccentBounds.width)
        assertEquals(0.dp, zeroHeightAccentBounds.height)
    }

    @Test
    fun resolveStargateChevronSegments_mirrorsRtlAndFitsWithinPositiveBounds() {
        assertTrue(resolveStargateChevronSegments(totalWidth = 0f, count = 7, preferredGapPx = 12f, isRtl = false).isEmpty())
        assertTrue(resolveStargateChevronSegments(totalWidth = -10f, count = 7, preferredGapPx = 12f, isRtl = true).isEmpty())
        assertTrue(resolveStargateChevronSegments(totalWidth = 200f, count = 0, preferredGapPx = 12f, isRtl = false).isEmpty())

        val ltr = resolveStargateChevronSegments(totalWidth = 280f, count = 7, preferredGapPx = 12f, isRtl = false)
        assertEquals(7, ltr.size)
        assertEquals(0f, ltr.first().left, 0.01f)
        assertEquals(280f, ltr.last().right, 0.01f)
        for (i in 0 until ltr.lastIndex) {
            assertTrue("Expected LTR segment $i to precede ${i + 1}", ltr[i].right <= ltr[i + 1].left + 0.01f)
        }

        val rtl = resolveStargateChevronSegments(totalWidth = 280f, count = 7, preferredGapPx = 12f, isRtl = true)
        assertEquals(7, rtl.size)
        assertEquals(280f, rtl.first().right, 0.01f)
        assertEquals(0f, rtl.last().left, 0.01f)
        for (i in 0 until rtl.lastIndex) {
            assertTrue(
                "Expected RTL logical index $i (${rtl[i]}) to sit to the right of index ${i + 1} (${rtl[i + 1]})",
                rtl[i].left >= rtl[i + 1].right - 0.01f,
            )
        }

        // Narrow positive width where preferred gap * (count - 1) exceeds totalWidth still fits all 7 chevrons inside bounds.
        val narrow = resolveStargateChevronSegments(totalWidth = 14f, count = 7, preferredGapPx = 12f, isRtl = false)
        assertEquals(7, narrow.size)
        for (segment in narrow) {
            assertTrue("Expected positive segment width, got $segment", segment.width > 0f)
            assertTrue("Expected segment within [0, 14], got $segment", segment.left >= -0.01f && segment.right <= 14.01f)
        }
    }

    @Test
    fun stargateTabChromeAndChevronHighlightsMeetWcagContrastAcrossAllPalettes() {
        assertTrue("Expected at least 64 palettes", Palettes.ALL.size >= 64)
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val activeSurface = cs.opaqueContainerColors(ContainerTone.PRIMARY).container
            val outerSurface = cs.surfaceContainerLow.copy(alpha = 1f)

            val railInactiveSurface = cs.surfaceContainer.copy(alpha = 1f)
            val railColors = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeSurface,
                inactiveSurface = railInactiveSurface,
                outerSurface = outerSurface,
                highContrast = false,
            )
            assertTrue(
                "Stargate rail active border inner contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(railColors.activeBorder, railColors.activeContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate rail active border outer contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(railColors.activeBorder, outerSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate rail active content contrast < 4.5 for ${palette.key}",
                ColorContrast.contrastRatio(railColors.activeContent, railColors.activeContainer) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Stargate rail inactive border contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(railColors.inactiveBorder, railInactiveSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate rail inactive lock bar contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(railColors.inactiveLockBar, railInactiveSurface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val dockInactiveSurface = outerSurface
            val dockColors = resolveStargateTabChromeColors(
                colorScheme = cs,
                activeSurface = activeSurface,
                inactiveSurface = dockInactiveSurface,
                outerSurface = outerSurface,
                highContrast = false,
            )
            assertTrue(
                "Stargate dock active border inner contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(dockColors.activeBorder, dockColors.activeContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate dock active border outer contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(dockColors.activeBorder, outerSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate dock active content contrast < 4.5 for ${palette.key}",
                ColorContrast.contrastRatio(dockColors.activeContent, dockColors.activeContainer) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Stargate dock inactive border contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(dockColors.inactiveBorder, dockInactiveSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate dock inactive lock bar contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(dockColors.inactiveLockBar, dockInactiveSurface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val stripColors = resolveStargateChevronStripColors(
                colorScheme = cs,
                surfaceBackground = dockInactiveSurface,
                highContrast = false,
            )
            assertTrue(
                "Stargate active chevron highlight contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(stripColors.activeHighlight, stripColors.active) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate engaged chevron highlight contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(stripColors.engagedHighlight, stripColors.engaged) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun stargateChevronSegmentCache_reusesListAcrossIdenticalRedrawsAndInvalidatesOnKeyChange() {
        val cache = StargateChevronSegmentCache()
        val initial = cache.getOrCompute(totalWidth = 280f, count = 7, preferredGapPx = 12f, isRtl = false)
        val repeated = cache.getOrCompute(totalWidth = 280f, count = 7, preferredGapPx = 12f, isRtl = false)
        assertSame("Expected identical redraw keys to reuse cached segment list instance", initial, repeated)
        assertEquals(resolveStargateChevronSegments(280f, 7, 12f, false), initial)

        val resized = cache.getOrCompute(totalWidth = 320f, count = 7, preferredGapPx = 12f, isRtl = false)
        assertNotSame("Expected width change to invalidate cached segments", initial, resized)
        assertEquals(resolveStargateChevronSegments(320f, 7, 12f, false), resized)

        val recounted = cache.getOrCompute(totalWidth = 320f, count = 5, preferredGapPx = 12f, isRtl = false)
        assertNotSame("Expected count change to invalidate cached segments", resized, recounted)
        assertEquals(resolveStargateChevronSegments(320f, 5, 12f, false), recounted)

        val regapped = cache.getOrCompute(totalWidth = 320f, count = 5, preferredGapPx = 8f, isRtl = false)
        assertNotSame("Expected preferredGapPx change to invalidate cached segments", recounted, regapped)
        assertEquals(resolveStargateChevronSegments(320f, 5, 8f, false), regapped)

        val rtlFlipped = cache.getOrCompute(totalWidth = 320f, count = 5, preferredGapPx = 8f, isRtl = true)
        assertNotSame("Expected layoutDirection RTL flip to invalidate cached segments", regapped, rtlFlipped)
        assertEquals(resolveStargateChevronSegments(320f, 5, 8f, true), rtlFlipped)

        val rtlRepeated = cache.getOrCompute(totalWidth = 320f, count = 5, preferredGapPx = 8f, isRtl = true)
        assertSame("Expected repeated RTL redraw to reuse cached segment list instance", rtlFlipped, rtlRepeated)
    }

    @Test
    fun resolveStargateHeaderChevronLayout_appliesTieredDegradationAcrossWidthAndFontScale() {
        val normalHeight = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = false,
            viewportWidth = 320.dp,
            fontScale = 2.0f,
        )
        assertEquals(StargateHeaderChevronMode.FULL_ROW, normalHeight.mode)
        assertEquals(168.dp, normalHeight.stripWidth)
        assertEquals(10.dp, normalHeight.stripHeight)

        val landscape640 = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = 640.dp,
            fontScale = 1.0f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_INLINE, landscape640.mode)
        assertEquals(112.dp, landscape640.stripWidth)
        assertEquals(10.dp, landscape640.stripHeight)

        val compact480 = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = 480.dp,
            fontScale = 1.0f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_INLINE, compact480.mode)
        assertEquals(92.dp, compact480.stripWidth)
        assertEquals(10.dp, compact480.stripHeight)

        val narrow479 = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = 479.dp,
            fontScale = 1.0f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_HAIRLINE, narrow479.mode)
        assertEquals(112.dp, narrow479.stripWidth)
        assertEquals(6.dp, narrow479.stripHeight)

        val phone320 = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = 320.dp,
            fontScale = 1.0f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_HAIRLINE, phone320.mode)
        assertEquals(112.dp, phone320.stripWidth)
        assertEquals(6.dp, phone320.stripHeight)

        // Elevated fontScale >= 1.5f on 640dp landscape drops inline strip to 6dp hairline so title/actions never crowd.
        val landscape640Font15 = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = 640.dp,
            fontScale = 1.5f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_HAIRLINE, landscape640Font15.mode)
        assertEquals(112.dp, landscape640Font15.stripWidth)
        assertEquals(6.dp, landscape640Font15.stripHeight)

        // Wider 720dp landscape at 1.5x scales down to compact 92dp inline strip.
        val landscape720Font15 = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = 720.dp,
            fontScale = 1.5f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_INLINE, landscape720Font15.mode)
        assertEquals(92.dp, landscape720Font15.stripWidth)
        assertEquals(10.dp, landscape720Font15.stripHeight)
    }

    @Test
    fun resolveStargateHeaderAvailableWidth_deductsAdaptiveRailAndDividerOnlyWhenStartRailActive() {
        val railBaseWidth = resolvePackRailBaseWidth(LpLayoutModel.geometryFor(CanonicalLayoutPacks.STARGATE.key))
        val dividerThickness = 1.25.dp
        assertEquals(87.dp, railBaseWidth)

        // No start rail: returns viewport width unchanged (clamped to >= 0.dp).
        assertEquals(
            640.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 640.dp,
                useStartRail = false,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
            ),
        )
        assertEquals(
            0.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = (-16).dp,
                useStartRail = false,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
            ),
        )

        // 560dp at 1.0x with rail: 560 - 87 - 1.25 = 471.75dp (< 480dp -> COMPACT_HAIRLINE).
        val width560At1x = resolveStargateHeaderAvailableWidth(
            viewportWidth = 560.dp,
            useStartRail = true,
            railBaseWidth = railBaseWidth,
            dividerThickness = dividerThickness,
            fontScale = 1.0f,
        )
        assertEquals(471.75f, width560At1x.value, 0.01f)
        assertEquals(
            StargateHeaderChevronMode.COMPACT_HAIRLINE,
            resolveStargateHeaderChevronLayout(
                collapseHeaderToSingleLine = true,
                viewportWidth = width560At1x,
                fontScale = 1.0f,
            ).mode,
        )

        // 640dp at 1.0x with rail: 640 - 87 - 1.25 = 551.75dp (480..599.99 -> 92dp COMPACT_INLINE).
        val width640At1x = resolveStargateHeaderAvailableWidth(
            viewportWidth = 640.dp,
            useStartRail = true,
            railBaseWidth = railBaseWidth,
            dividerThickness = dividerThickness,
            fontScale = 1.0f,
        )
        assertEquals(551.75f, width640At1x.value, 0.01f)
        val layout640At1x = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = width640At1x,
            fontScale = 1.0f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_INLINE, layout640At1x.mode)
        assertEquals(92.dp, layout640At1x.stripWidth)

        // 640dp at 1.15x with rail: 640 - 100.05 - 1.25 = 538.7dp; 538.7 / 1.15 = 468.43dp (< 480dp -> COMPACT_HAIRLINE).
        val width640At115x = resolveStargateHeaderAvailableWidth(
            viewportWidth = 640.dp,
            useStartRail = true,
            railBaseWidth = railBaseWidth,
            dividerThickness = dividerThickness,
            fontScale = 1.15f,
        )
        assertEquals(538.7f, width640At115x.value, 0.05f)
        assertEquals(
            StargateHeaderChevronMode.COMPACT_HAIRLINE,
            resolveStargateHeaderChevronLayout(
                collapseHeaderToSingleLine = true,
                viewportWidth = width640At115x,
                fontScale = 1.15f,
            ).mode,
        )

        // 700dp at 1.0x with rail: 700 - 87 - 1.25 = 611.75dp (>= 600dp -> 112dp COMPACT_INLINE).
        val width700At1x = resolveStargateHeaderAvailableWidth(
            viewportWidth = 700.dp,
            useStartRail = true,
            railBaseWidth = railBaseWidth,
            dividerThickness = dividerThickness,
            fontScale = 1.0f,
        )
        assertEquals(611.75f, width700At1x.value, 0.01f)
        val layout700At1x = resolveStargateHeaderChevronLayout(
            collapseHeaderToSingleLine = true,
            viewportWidth = width700At1x,
            fontScale = 1.0f,
        )
        assertEquals(StargateHeaderChevronMode.COMPACT_INLINE, layout700At1x.mode)
        assertEquals(112.dp, layout700At1x.stripWidth)

        // 700dp at 1.3x with rail: 700 - 113.1 - 1.25 = 585.65dp; 585.65 / 1.3 = 450.5dp (< 480dp -> COMPACT_HAIRLINE).
        val width700At13x = resolveStargateHeaderAvailableWidth(
            viewportWidth = 700.dp,
            useStartRail = true,
            railBaseWidth = railBaseWidth,
            dividerThickness = dividerThickness,
            fontScale = 1.3f,
        )
        assertEquals(585.65f, width700At13x.value, 0.05f)
        assertEquals(
            StargateHeaderChevronMode.COMPACT_HAIRLINE,
            resolveStargateHeaderChevronLayout(
                collapseHeaderToSingleLine = true,
                viewportWidth = width700At13x,
                fontScale = 1.3f,
            ).mode,
        )

        // Tiny or uninitialized viewports with rail active never return negative widths.
        assertEquals(
            0.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 0.dp,
                useStartRail = true,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
            ),
        )
        assertEquals(
            0.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 48.dp,
                useStartRail = true,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    fun resolveStargateHeaderAvailableWidth_clampsToBookLeadingPaneWidthWithAndWithoutStartRail() {
        val railBaseWidth = resolvePackRailBaseWidth(LpLayoutModel.geometryFor(CanonicalLayoutPacks.STARGATE.key))
        val dividerThickness = 1.25.dp

        // Compact-height BOOK foldables below 840dp suppress the start rail and clamp to the leading pane
        // (292dp at 600dp, 352dp at 720dp, 411.5dp at 839dp with a 16dp hinge), all < 480dp -> COMPACT_HAIRLINE.
        val bookCases = listOf(
            600.dp to 292.dp,
            720.dp to 352.dp,
            839.dp to 411.5.dp,
        )
        for ((viewportWidth, leadingPaneWidth) in bookCases) {
            val withoutRail = resolveStargateHeaderAvailableWidth(
                viewportWidth = viewportWidth,
                useStartRail = false,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
                bookLeadingPaneWidthDp = leadingPaneWidth,
            )
            assertEquals(leadingPaneWidth.value, withoutRail.value, 0.01f)
            val layout = resolveStargateHeaderChevronLayout(
                collapseHeaderToSingleLine = true,
                viewportWidth = withoutRail,
                fontScale = 1.0f,
            )
            assertEquals(StargateHeaderChevronMode.COMPACT_HAIRLINE, layout.mode)
            assertEquals(6.dp, layout.stripHeight)

            // With start rail active, rail width is still computed from safeViewportWidth and deducted from the clamped base.
            val expectedRailWidth = computeAdaptiveRailWidth(
                baseWidth = railBaseWidth,
                fontScale = 1.0f,
                windowWidthDp = viewportWidth,
            )
            val withRail = resolveStargateHeaderAvailableWidth(
                viewportWidth = viewportWidth,
                useStartRail = true,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
                bookLeadingPaneWidthDp = leadingPaneWidth,
            )
            assertEquals(
                (leadingPaneWidth - expectedRailWidth - dividerThickness).coerceAtLeast(0.dp).value,
                withRail.value,
                0.01f,
            )
        }

        // Edge cases: 0.dp, negative, and > viewportWidth book leading pane widths clamp safely.
        assertEquals(
            0.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 720.dp,
                useStartRail = false,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                bookLeadingPaneWidthDp = 0.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 720.dp,
                useStartRail = true,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                bookLeadingPaneWidthDp = (-24).dp,
            ),
        )
        assertEquals(
            720.dp,
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 720.dp,
                useStartRail = false,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                bookLeadingPaneWidthDp = 900.dp,
            ),
        )
        assertEquals(
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 720.dp,
                useStartRail = true,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
            ),
            resolveStargateHeaderAvailableWidth(
                viewportWidth = 720.dp,
                useStartRail = true,
                railBaseWidth = railBaseWidth,
                dividerThickness = dividerThickness,
                fontScale = 1.0f,
                bookLeadingPaneWidthDp = 900.dp,
            ),
        )
    }

    @Test
    fun resolveStargateChevronPreferredGapAndTip_preserveWideTrapezoidProportionsInCompactInline() {
        assertEquals(6.dp, resolveStargateChevronPreferredGapDp(140.dp))
        assertEquals(6.dp, resolveStargateChevronPreferredGapDp(280.dp))

        for (inlineWidth in listOf(92.dp, 112.dp)) {
            val gapDp = resolveStargateChevronPreferredGapDp(inlineWidth)
            assertTrue(
                "Expected narrow gap for $inlineWidth to scale into 2..3dp, got $gapDp",
                gapDp in 2.dp..3.dp,
            )
            val segmentsLtr = resolveStargateChevronSegments(
                totalWidth = inlineWidth.value,
                count = StargateChevronSector.CHEVRON_COUNT,
                preferredGapPx = gapDp.value,
                isRtl = false,
            )
            val segmentsRtl = resolveStargateChevronSegments(
                totalWidth = inlineWidth.value,
                count = StargateChevronSector.CHEVRON_COUNT,
                preferredGapPx = gapDp.value,
                isRtl = true,
            )
            assertEquals(StargateChevronSector.CHEVRON_COUNT, segmentsLtr.size)
            assertEquals(StargateChevronSector.CHEVRON_COUNT, segmentsRtl.size)
            for (segment in segmentsLtr) {
                assertTrue(
                    "Expected chevron segment width (${segment.width}dp) > 10dp height at $inlineWidth",
                    segment.width > 10f,
                )
                val tip = resolveStargateChevronTipPx(
                    segmentWidthPx = segment.width,
                    stripHeightPx = 10f,
                    maxTipPx = 4f,
                )
                val topEdgeWidth = segment.width - tip * 2f
                assertTrue(
                    "Expected clear trapezoid top edge ($topEdgeWidth) > 50% of segment width (${segment.width}) at $inlineWidth",
                    topEdgeWidth > segment.width * 0.5f,
                )
            }
            // Verify RTL mirroring remains symmetric with scaled gap.
            assertEquals(
                segmentsLtr.first().left,
                inlineWidth.value - segmentsRtl.first().right,
                0.01f,
            )
        }

        // Verify hairline height clamps tip proportionally to 0.4 * height.
        val hairlineTip = resolveStargateChevronTipPx(
            segmentWidthPx = 36f,
            stripHeightPx = 6f,
            maxTipPx = 4f,
        )
        assertEquals(2.4f, hairlineTip, 0.01f)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun stargateCommandShell_compactLandscape640dpRendersInlineStripWithin48dpAndDropsToHairlineAt15xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(640.dp).height(360.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "P3X-888",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Landscape body", modifier = Modifier.testTag("stargate_compact_body"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val sector = StargateChevronSector.forDestination(NavDestination.MORE)
        val expectedStateDescription = app.getString(
            R.string.shell_stargate_chevron_strip_state,
            sector.chevronNumber,
            StargateChevronSector.CHEVRON_COUNT,
            app.getString(sector.labelRes),
            app.getString(NavDestination.MORE.railLabelRes),
        )

        // 1.0x font scale: post-rail header width is 551.75dp (480..599.99dp), so inline 92dp x 10dp strip
        // + compact chevron readout render inside single-line header <= 48dp.
        val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
        val _ = stripNode.assertIsDisplayed()
        val readoutNode = composeRule.onNodeWithTag("stargate_chevron_readout")
        val _ = readoutNode.assertIsDisplayed()
        assertEquals(
            expectedStateDescription,
            stripNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val stripBounds = stripNode.getBoundsInRoot()
        val readoutBounds = readoutNode.getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("shell_stargate_header").getBoundsInRoot()
        val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("stargate_compact_body").getBoundsInRoot()
        assertTrue(
            "Expected inline stargate_chevron_strip height ~10.dp on 640x360dp, got $stripBounds",
            stripBounds.height in 9.5.dp..10.5.dp,
        )
        assertTrue(
            "Expected inline stargate_chevron_strip width ~92.dp on 640x360dp after rail deduction, got $stripBounds",
            stripBounds.width in 91.5.dp..92.5.dp,
        )
        assertTrue(
            "Expected inline stargate_chevron_readout to have positive width, got $readoutBounds",
            readoutBounds.width > 0.dp,
        )
        val renderedGapDp = resolveStargateChevronPreferredGapDp(stripBounds.width)
        val renderedSegments = resolveStargateChevronSegments(
            totalWidth = stripBounds.width.value,
            count = StargateChevronSector.CHEVRON_COUNT,
            preferredGapPx = renderedGapDp.value,
            isRtl = false,
        )
        assertEquals(StargateChevronSector.CHEVRON_COUNT, renderedSegments.size)
        assertTrue(
            "Expected every inline chevron segment to be wider than strip height (${stripBounds.height.value}dp), got ${renderedSegments.first().width}dp",
            renderedSegments.all { it.width > stripBounds.height.value },
        )
        assertTrue(
            "Expected inline stargate_chevron_strip to sit to the right of title slot without overlap: title=$titleSlotBounds strip=$stripBounds",
            titleSlotBounds.right <= stripBounds.left + 0.5.dp,
        )
        assertTrue(
            "Expected inline stargate_chevron_readout ($readoutBounds) to sit between strip ($stripBounds) and mute button ($muteBounds)",
            stripBounds.right <= readoutBounds.left + 0.5.dp &&
                readoutBounds.right <= muteBounds.left + 0.5.dp,
        )
        assertTrue(
            "Expected mute button ($muteBounds) to keep >= 48dp touch target without overlapping strip ($stripBounds)",
            muteBounds.width >= 47.5.dp &&
                muteBounds.height >= 47.5.dp &&
                stripBounds.right <= muteBounds.left + 0.5.dp,
        )
        assertTrue(
            "Expected >= 2dp vertical clearance above mute button border at 640x360dp, got top=${muteBounds.top}",
            muteBounds.top >= 2.dp - 0.5.dp,
        )
        assertTrue(
            "Expected single-line compact Stargate header height (${headerBounds.height}) within $SHELL_COMPACT_HEADER_MIN_HEIGHT..$SHELL_COMPACT_HEADER_MAX_HEIGHT",
            headerBounds.height >= SHELL_COMPACT_HEADER_MIN_HEIGHT - 0.5.dp &&
                headerBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
        )
        assertTrue(
            "Expected inline stargate_chevron_strip ($stripBounds) and readout ($readoutBounds) to sit inside single-line header ($headerBounds) above body (${bodyBounds.top})",
            stripBounds.top >= headerBounds.top - 0.5.dp &&
                stripBounds.bottom <= headerBounds.bottom + 0.5.dp &&
                readoutBounds.top >= headerBounds.top - 0.5.dp &&
                readoutBounds.bottom <= headerBounds.bottom + 0.5.dp &&
                headerBounds.bottom <= bodyBounds.top + 0.5.dp,
        )

        // 1.5x font scale: drops to 6dp compact hairline strip + readout above title row so title keeps full horizontal space.
        composeRule.runOnUiThread { activeFontScale = 1.5f }
        composeRule.waitForIdle()

        val scaledStripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        val scaledReadoutBounds = composeRule.onNodeWithTag("stargate_chevron_readout").assertIsDisplayed().getBoundsInRoot()
        val scaledTitleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        assertTrue(
            "Expected 1.5x hairline stargate_chevron_strip height ~6.dp, got $scaledStripBounds",
            scaledStripBounds.height in 5.5.dp..6.5.dp,
        )
        assertTrue(
            "Expected 1.5x hairline stargate_chevron_strip width bounded to ~112.dp, got $scaledStripBounds",
            scaledStripBounds.width in 111.5.dp..112.5.dp,
        )
        assertTrue(
            "Expected 1.5x hairline stargate_chevron_readout to have positive width without overlapping strip: strip=$scaledStripBounds readout=$scaledReadoutBounds",
            scaledReadoutBounds.width > 0.dp && scaledStripBounds.right <= scaledReadoutBounds.left + 0.5.dp,
        )
        assertTrue(
            "Expected 1.5x hairline stargate_chevron_strip and readout to sit above title slot with >= 2dp clearance: strip=$scaledStripBounds readout=$scaledReadoutBounds title=$scaledTitleBounds",
            scaledTitleBounds.top - scaledStripBounds.bottom >= 2.dp - 0.5.dp &&
                scaledTitleBounds.top >= scaledReadoutBounds.bottom - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun stargateCommandShell_compactLandscape560dpAt1xAnd640dpAt115xDropToHairlineAfterRailDeduction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var viewportWidth by mutableStateOf(560.dp)
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(viewportWidth).height(360.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "P3X-888",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidth,
                                layout = CanonicalLayoutPacks.STARGATE,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Compact rail body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 560x360dp at 1.0x: start rail is active, leaving 471.75dp (< 480dp) -> COMPACT_HAIRLINE.
        val _ = composeRule.onNodeWithTag("shell_stargate_rail").assertIsDisplayed()
        val strip560 = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        val title560 = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        assertTrue(
            "Expected 560x360dp 1.0x hairline height ~6.dp, got $strip560",
            strip560.height in 5.5.dp..6.5.dp,
        )
        assertTrue(
            "Expected 560x360dp 1.0x hairline to sit above title slot: strip=$strip560 title=$title560",
            title560.top - strip560.bottom >= 2.dp - 0.5.dp,
        )

        // 640x360dp at 1.15x: post-rail width 538.7dp / 1.15 = 468.43dp (< 480dp) -> COMPACT_HAIRLINE.
        composeRule.runOnUiThread {
            viewportWidth = 640.dp
            activeFontScale = 1.15f
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_stargate_rail").assertIsDisplayed()
        val strip640At115x = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        val title640At115x = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        assertTrue(
            "Expected 640x360dp 1.15x hairline height ~6.dp, got $strip640At115x",
            strip640At115x.height in 5.5.dp..6.5.dp,
        )
        assertTrue(
            "Expected 640x360dp 1.15x hairline to sit above title slot: strip=$strip640At115x title=$title640At115x",
            title640At115x.top - strip640At115x.bottom >= 2.dp - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun stargateCommandShell_compactLandscape700dpUses112dpInlineAt1xAndDropsToHairlineAt13x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(700.dp).height(360.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "P3X-888",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 700.dp,
                                layout = CanonicalLayoutPacks.STARGATE,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Compact 700dp body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 700x360dp at 1.0x: post-rail width 611.75dp (>= 600dp) -> 112dp COMPACT_INLINE.
        val _ = composeRule.onNodeWithTag("shell_stargate_rail").assertIsDisplayed()
        val stripAt1x = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        assertTrue(
            "Expected 700x360dp 1.0x inline strip height ~10.dp, got $stripAt1x",
            stripAt1x.height in 9.5.dp..10.5.dp,
        )
        assertTrue(
            "Expected 700x360dp 1.0x inline strip width ~112.dp, got $stripAt1x",
            stripAt1x.width in 111.5.dp..112.5.dp,
        )

        // 700x360dp at 1.3x: post-rail width 585.65dp / 1.3 = 450.5dp (< 480dp) -> COMPACT_HAIRLINE.
        composeRule.runOnUiThread { activeFontScale = 1.3f }
        composeRule.waitForIdle()

        val stripAt13x = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        val titleAt13x = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        assertTrue(
            "Expected 700x360dp 1.3x hairline height ~6.dp, got $stripAt13x",
            stripAt13x.height in 5.5.dp..6.5.dp,
        )
        assertTrue(
            "Expected 700x360dp 1.3x hairline to sit above title slot: strip=$stripAt13x title=$titleAt13x",
            titleAt13x.top - stripAt13x.bottom >= 2.dp - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun stargateCommandShell_compactLandscapeNoRailSkipsRailDeduction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val activeKeypad = KeypadModeState(
            hasNoTouchscreen = true,
            hasDpadNavigation = true,
            has12KeyKeyboard = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides activeKeypad) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(640.dp).height(360.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "P3X-888",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
                                layout = CanonicalLayoutPacks.STARGATE,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Keypad compact body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Keypad mode suppresses the start rail, so full 640dp width stays available -> 112dp COMPACT_INLINE.
        composeRule.onNodeWithTag("shell_stargate_rail").assertDoesNotExist()
        val stripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        assertTrue(
            "Expected no-rail 640x360dp inline strip height ~10.dp, got $stripBounds",
            stripBounds.height in 9.5.dp..10.5.dp,
        )
        assertTrue(
            "Expected no-rail 640x360dp inline strip width ~112.dp without rail deduction, got $stripBounds",
            stripBounds.width in 111.5.dp..112.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun stargateCommandShell_compactPhone320dpRendersHairlineStripAboveSingleLineTitle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                Box(Modifier.width(320.dp).height(533.dp)) {
                    StargateCommandShell(
                        state = ShellChromeState(
                            title = "Settings",
                            subtitle = "P3X-888",
                            balance = "L$1,250",
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 320.dp,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.MORE,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Compact phone body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val sector = StargateChevronSector.forDestination(NavDestination.MORE)
        val expectedStateDescription = app.getString(
            R.string.shell_stargate_chevron_strip_state,
            sector.chevronNumber,
            StargateChevronSector.CHEVRON_COUNT,
            app.getString(sector.labelRes),
            app.getString(NavDestination.MORE.railLabelRes),
        )

        val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
        val _ = stripNode.assertIsDisplayed()
        val readoutNode = composeRule.onNodeWithTag("stargate_chevron_readout")
        val _ = readoutNode.assertIsDisplayed()
        assertEquals(
            expectedStateDescription,
            stripNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithText("Settings").assertIsDisplayed()

        val stripBounds = stripNode.getBoundsInRoot()
        val readoutBounds = readoutNode.getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("shell_stargate_header").getBoundsInRoot()
        val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getBoundsInRoot()
        assertTrue(
            "Expected hairline stargate_chevron_strip height ~6.dp on 320x533dp, got $stripBounds",
            stripBounds.height in 5.5.dp..6.5.dp,
        )
        assertTrue(
            "Expected hairline stargate_chevron_strip width bounded to ~112.dp on 320x533dp, got $stripBounds",
            stripBounds.width in 111.5.dp..112.5.dp,
        )
        assertTrue(
            "Expected hairline stargate_chevron_strip anchored at start edge aligned with title slot: strip=$stripBounds title=$titleSlotBounds",
            stripBounds.left in (titleSlotBounds.left - 1.dp)..(titleSlotBounds.left + 1.dp),
        )
        assertTrue(
            "Expected compact stargate_chevron_readout to have positive width without overlapping strip: strip=$stripBounds readout=$readoutBounds",
            readoutBounds.width > 0.dp && stripBounds.right <= readoutBounds.left + 0.5.dp,
        )
        assertTrue(
            "Expected single-line compact Stargate header height (${headerBounds.height}) within $SHELL_COMPACT_HEADER_MIN_HEIGHT..$SHELL_COMPACT_HEADER_MAX_HEIGHT",
            headerBounds.height >= SHELL_COMPACT_HEADER_MIN_HEIGHT - 0.5.dp &&
                headerBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
        )
        assertTrue(
            "Expected mute button ($muteBounds) to keep >= 48dp touch target on 320x533dp",
            muteBounds.width >= 47.5.dp && muteBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Expected >= 2dp vertical separation from top bar edge on 320x533dp, got top=${stripBounds.top}",
            stripBounds.top >= 2.dp - 0.5.dp,
        )
        assertTrue(
            "Expected >= 2dp vertical separation between hairline strip ($stripBounds) and title slot ($titleSlotBounds)",
            titleSlotBounds.top - stripBounds.bottom >= 2.dp - 0.5.dp &&
                titleSlotBounds.top >= readoutBounds.bottom - 0.5.dp,
        )
        assertTrue(
            "Expected >= 2dp vertical separation between hairline strip ($stripBounds) and mute button ($muteBounds)",
            muteBounds.top - stripBounds.bottom >= 2.dp - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun stargateCommandShell_wideFullRowBoundsStripWidthAndAnchorsStartEndInLtrAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var viewportWidth by mutableStateOf(1024.dp)
        var isWide by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(viewportWidth).height(768.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "Ahern · 128,128",
                                balance = "L$1,250",
                                isWide = isWide,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Wide body")
                        }
                    }
                }
            }
        }

        for ((width, wide) in listOf(1024.dp to true, 600.dp to false)) {
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    viewportWidth = width
                    isWide = wide
                    layoutDirection = direction
                }
                composeRule.waitForIdle()

                val stripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
                val readoutBounds = composeRule.onNodeWithTag("stargate_chevron_readout").assertIsDisplayed().getBoundsInRoot()

                assertTrue(
                    "Expected FULL_ROW strip height ~10.dp at $width ($direction), got $stripBounds",
                    stripBounds.height in 9.5.dp..10.5.dp,
                )
                assertTrue(
                    "Expected FULL_ROW strip width bounded to ~168.dp at $width ($direction), got $stripBounds",
                    stripBounds.width in 167.5.dp..168.5.dp,
                )
                if (direction == LayoutDirection.Ltr) {
                    assertTrue(
                        "Expected SpaceBetween breathing room between LTR strip ($stripBounds) and readout ($readoutBounds) at $width",
                        readoutBounds.left - stripBounds.right > 64.dp,
                    )
                } else {
                    assertTrue(
                        "Expected SpaceBetween breathing room between RTL readout ($readoutBounds) and strip ($stripBounds) at $width",
                        stripBounds.left - readoutBounds.right > 64.dp,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun stargateCommandShell_compactPhone320dpRtlAnchorsBoundedHairlineToStartEdge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(320.dp).height(533.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "P3X-888",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 320.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Compact RTL body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val stripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
        val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
        assertTrue(
            "Expected RTL hairline strip height ~6.dp, got $stripBounds",
            stripBounds.height in 5.5.dp..6.5.dp,
        )
        assertTrue(
            "Expected RTL hairline strip width bounded to ~112.dp, got $stripBounds",
            stripBounds.width in 111.5.dp..112.5.dp,
        )
        assertTrue(
            "Expected RTL hairline strip anchored at right (start) edge aligned with title slot: strip=$stripBounds title=$titleSlotBounds",
            stripBounds.right in (titleSlotBounds.right - 1.dp)..(titleSlotBounds.right + 1.dp),
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun stargateCommandShell_compactBookPostureBelow840dpSwitchesToHairlineInLtrAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        val viewportWidthDp = 720
        val viewportHeightDp = 400
        val hingeWidthDp = 16f

        composeRule.setContent {
            val density = LocalDensity.current
            val hingeLeftPx = ((viewportWidthDp * 0.5f - hingeWidthDp * 0.5f) * density.density).toInt()
            val hingeRightPx = ((viewportWidthDp * 0.5f + hingeWidthDp * 0.5f) * density.density).toInt()
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = (viewportHeightDp * density.density).toInt(),
                ),
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                    Box(Modifier.width(viewportWidthDp.dp).height(viewportHeightDp.dp)) {
                        StargateCommandShell(
                            state = ShellChromeState(
                                title = "Settings",
                                subtitle = "P3X-888",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidthDp.dp,
                                layout = CanonicalLayoutPacks.STARGATE,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Book posture body")
                        }
                    }
                }
            }
        }

        val expectedLeadingPaneMaxWidth = 352.dp
        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { layoutDirection = direction }
            composeRule.waitForIdle()

            // Separating BOOK foldables below 840dp suppress the start rail.
            composeRule.onNodeWithTag("shell_stargate_rail").assertDoesNotExist()
            val _ = composeRule.onNodeWithText("Settings").assertIsDisplayed()

            val stripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed().getBoundsInRoot()
            val readoutBounds = composeRule.onNodeWithTag("stargate_chevron_readout").assertIsDisplayed().getBoundsInRoot()
            val headerBounds = composeRule.onNodeWithTag("shell_stargate_header").getBoundsInRoot()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
            val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getBoundsInRoot()

            assertTrue(
                "Expected COMPACT_HAIRLINE strip height ~6.dp in BOOK $direction, got $stripBounds",
                stripBounds.height in 5.5.dp..6.5.dp,
            )
            assertTrue(
                "Expected COMPACT_HAIRLINE strip width bounded to ~112.dp in BOOK $direction, got $stripBounds",
                stripBounds.width in 111.5.dp..112.5.dp,
            )
            assertTrue(
                "Expected header width (${headerBounds.width}) to stay within leading book pane ($expectedLeadingPaneMaxWidth) in $direction",
                headerBounds.width <= expectedLeadingPaneMaxWidth + 1.dp,
            )
            assertTrue(
                "Expected hairline strip ($stripBounds) to sit above title slot ($titleSlotBounds) in BOOK $direction",
                titleSlotBounds.top - stripBounds.bottom >= 2.dp - 0.5.dp &&
                    titleSlotBounds.top >= readoutBounds.bottom - 0.5.dp,
            )
            assertTrue(
                "Expected non-crowded header title slot width in BOOK $direction, got $titleSlotBounds",
                titleSlotBounds.width >= 80.dp,
            )
            if (direction == LayoutDirection.Ltr) {
                assertTrue(
                    "Expected LTR hairline strip anchored at start edge aligned with title slot: strip=$stripBounds title=$titleSlotBounds",
                    stripBounds.left in (titleSlotBounds.left - 1.dp)..(titleSlotBounds.left + 1.dp),
                )
                assertTrue(
                    "Expected LTR readout ($readoutBounds) to sit to the right of hairline strip ($stripBounds)",
                    readoutBounds.width > 0.dp && stripBounds.right <= readoutBounds.left + 0.5.dp,
                )
                assertTrue(
                    "Expected LTR title slot ($titleSlotBounds) not to overlap mute button ($muteBounds)",
                    titleSlotBounds.right <= muteBounds.left + 0.5.dp,
                )
            } else {
                assertTrue(
                    "Expected RTL hairline strip anchored at right (start) edge aligned with title slot: strip=$stripBounds title=$titleSlotBounds",
                    stripBounds.right in (titleSlotBounds.right - 1.dp)..(titleSlotBounds.right + 1.dp),
                )
                assertTrue(
                    "Expected RTL readout ($readoutBounds) to sit to the left of hairline strip ($stripBounds)",
                    readoutBounds.width > 0.dp && readoutBounds.right <= stripBounds.left + 0.5.dp,
                )
                assertTrue(
                    "Expected RTL mute button ($muteBounds) not to overlap title slot ($titleSlotBounds)",
                    muteBounds.right <= titleSlotBounds.left + 0.5.dp,
                )
            }
        }
    }
}
