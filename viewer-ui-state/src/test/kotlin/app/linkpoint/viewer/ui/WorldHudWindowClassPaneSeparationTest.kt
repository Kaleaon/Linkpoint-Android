package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.theme.DensityProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests verifying separation between window-level [LinkpointWindowClass] device classification
 * and pane-level space constraints in World HUD clearance, top-essentials, and one-handed slot
 * policies.
 */
class WorldHudWindowClassPaneSeparationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun solveOneHandedSlotsStaysInactiveOn1024x768TabletIn56To44SplitPane() {
        val tabletWindowClass = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 768f)
        assertTrue(tabletWindowClass.useTabletHud)
        assertFalse(tabletWindowClass.isCompactPhone)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, tabletWindowClass.splitMode)

        val settings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)

        // Effective one-handed mode stays OFF for the tablet window class.
        assertEquals(
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(
                requestedMode = OneHandedHudMode.RIGHT_THUMB,
                windowClass = tabletWindowClass,
            ),
        )

        // Passing the tablet windowClass keeps solveOneHandedSlots inactive even when the World
        // pane is narrowed to 500dp x 768dp (56/44 split beside wide nav rail).
        val splitTabletResult = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = 500f,
            viewportHeightDp = 768f,
            layoutSettings = settings,
            windowClass = tabletWindowClass,
        )
        assertNull(
            "One-handed mode must stay inactive on a 1024x768dp tablet even when the World pane is 500x768dp",
            splitTabletResult,
        )

        // Standalone compact portrait phone window still activates one-handed mode.
        val phoneWindowClass = classifyLinkpointWindowClass(widthDp = 411f, heightDp = 891f)
        val phoneResult = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            layoutSettings = settings,
            windowClass = phoneWindowClass,
        )
        assertNotNull("Compact portrait phone should still activate one-handed mode", phoneResult)
    }

    @Test
    fun minimapAndBottomCenterClearanceHonorExplicitIsTabletViewportOnNarrowTabletSplitPane() {
        val paneWidth = 400.dp
        val paneHeight = 768.dp
        val joystickDiameter = computeJoystickDiameter(
            viewportWidthDp = paneWidth,
            viewportHeightDp = paneHeight,
        )
        val (_, phoneFallbackPadHeight) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = joystickDiameter,
            isTabletViewport = false,
        )
        val (_, tabletGridFallbackPadHeight) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = joystickDiameter,
            isTabletViewport = true,
        )
        assertTrue(
            "Narrow tablet 2x2 joystick toolbar fallback height ($tabletGridFallbackPadHeight) must exceed single-row phone height ($phoneFallbackPadHeight)",
            tabletGridFallbackPadHeight > phoneFallbackPadHeight,
        )

        // Pre-measurement minimap clearance with movement pad on trailing edge (camFlyOnTrailingEdge = false)
        // must reserve the taller 2x2 tablet toolbar height when isTabletViewport = true.
        val phoneClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = paneWidth,
            viewportMaxHeightDp = paneHeight,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 48.dp,
            isCompactPhone = true,
            bannerActive = true,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = joystickDiameter,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            isTabletViewport = false,
        )
        val tabletSplitClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = paneWidth,
            viewportMaxHeightDp = paneHeight,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 48.dp,
            isCompactPhone = true,
            bannerActive = true,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = joystickDiameter,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            isTabletViewport = true,
        )
        assertEquals(
            70.dp + tabletGridFallbackPadHeight + HUD_SLOT_VERTICAL_GUTTER,
            tabletSplitClearance.bottomReservedForMinimap,
        )
        assertTrue(
            "Tablet split pane bottomReservedForMinimap must exceed non-tablet pane clearance",
            tabletSplitClearance.bottomReservedForMinimap > phoneClearance.bottomReservedForMinimap,
        )
        // Compact-pane top minimap clearance still shifts below active banner on a < 600dp split pane.
        assertEquals(
            66.dp + 48.dp + HUD_SLOT_VERTICAL_GUTTER,
            tabletSplitClearance.minimapTopClearance,
        )

        // Pre-measurement bottom-center band padding also uses the explicit isTabletViewport value.
        val phoneBandPadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = joystickDiameter,
            viewportWidthDp = paneWidth,
            viewportHeightDp = paneHeight,
            isCompactPhone = true,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
            hudBottomClearance = 70.dp,
            measuredMovementPadWidth = 0.dp,
            measuredMovementPadHeight = 0.dp,
            measuredActionClusterWidth = 0.dp,
            measuredActionClusterHeight = 0.dp,
            extraHudPadH = 0.dp,
            trailingDrawerClearance = 0.dp,
            isTabletViewport = false,
        )
        val tabletBandPadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = joystickDiameter,
            viewportWidthDp = paneWidth,
            viewportHeightDp = paneHeight,
            isCompactPhone = true,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
            hudBottomClearance = 70.dp,
            measuredMovementPadWidth = 0.dp,
            measuredMovementPadHeight = 0.dp,
            measuredActionClusterWidth = 0.dp,
            measuredActionClusterHeight = 0.dp,
            extraHudPadH = 0.dp,
            trailingDrawerClearance = 0.dp,
            isTabletViewport = true,
        )
        assertEquals(
            70.dp + tabletGridFallbackPadHeight + HUD_SLOT_VERTICAL_GUTTER,
            tabletBandPadding,
        )
        assertTrue(
            "Tablet split pane bottom-center band padding must exceed non-tablet fallback",
            tabletBandPadding > phoneBandPadding,
        )
    }

    @Test
    fun compactPaneSpatialFittingAnd768x1024BaselineRemainConsistent() {
        // On a 1024x768dp tablet split pane (500dp wide, < 600dp), isCompactPane = true keeps top
        // essentials on a single horizontal row even though isTabletViewport = true.
        assertTrue(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 500.dp,
                viewportHeightDp = 768.dp,
                isTabletViewport = true,
                isCompactPhone = true,
            ),
        )
        // On an 800x1280dp portrait tablet pane (680dp wide, >= 600dp), isCompactPane = false allows
        // standard tablet top-essentials layout.
        assertFalse(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 680.dp,
                viewportHeightDp = 1280.dp,
                isTabletViewport = true,
                isCompactPhone = false,
            ),
        )

        // 768x1024dp portrait tablet baseline: window-level useTabletHud remains false (768 < 800).
        val portrait768 = classifyLinkpointWindowClass(widthDp = 768f, heightDp = 1024f)
        assertFalse(portrait768.useTabletHud)
        assertFalse(portrait768.isCompactPhone)
        assertFalse(
            defaultTopEssentialsChips(isTabletViewport = portrait768.useTabletHud)
                .contains(DefaultTopEssentialsChip.AUDIO_MUTE),
        )

        // 800x1280dp portrait tablet: window-level useTabletHud is true.
        val portrait800 = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 1280f)
        assertTrue(portrait800.useTabletHud)
        assertTrue(
            defaultTopEssentialsChips(isTabletViewport = portrait800.useTabletHud)
                .contains(DefaultTopEssentialsChip.AUDIO_MUTE),
        )
    }

    @Test
    fun sltClockEstimatedWidthModelsBothModeAndSwitchesConstrainedTabletsToSingleRow() {
        assertEquals(56f, DefaultTopEssentialsChip.SLT_CLOCK.estimatedLabelWidthDp(ClockDisplayMode.LOCAL), 1e-3f)
        assertEquals(56f, DefaultTopEssentialsChip.SLT_CLOCK.estimatedLabelWidthDp(ClockDisplayMode.SLT), 1e-3f)
        assertEquals(
            HUD_SLT_CLOCK_BOTH_LABEL_WIDTH_DP,
            DefaultTopEssentialsChip.SLT_CLOCK.estimatedLabelWidthDp(ClockDisplayMode.BOTH),
            1e-3f,
        )

        val sltWidth = DefaultTopEssentialsChip.SLT_CLOCK.estimatedWidthDp(clockDisplayMode = ClockDisplayMode.SLT)
        val bothWidth = DefaultTopEssentialsChip.SLT_CLOCK.estimatedWidthDp(clockDisplayMode = ClockDisplayMode.BOTH)
        assertEquals(50f, bothWidth - sltWidth, 1e-3f)

        val sltStripWidth = estimateDefaultTopEssentialsStripWidthDp(
            isTabletViewport = true,
            densityProfile = DensityProfile.STANDARD,
            clockDisplayMode = ClockDisplayMode.SLT,
        )
        val bothStripWidth = estimateDefaultTopEssentialsStripWidthDp(
            isTabletViewport = true,
            densityProfile = DensityProfile.STANDARD,
            clockDisplayMode = ClockDisplayMode.BOTH,
        )
        assertTrue("BOTH strip ($bothStripWidth) must exceed SLT strip ($sltStripWidth)", bothStripWidth > sltStripWidth)

        // When available tablet top-start width accommodates SLT but not BOTH, BOTH switches to single-row scroll.
        val constrainedWidth = sltStripWidth + 10.dp
        assertTrue(constrainedWidth < bothStripWidth)
        assertFalse(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 800.dp,
                viewportHeightDp = 1280.dp,
                isTabletViewport = true,
                isCompactPhone = false,
                clockDisplayMode = ClockDisplayMode.SLT,
                availableTopStartWidthDp = constrainedWidth,
            ),
        )
        assertTrue(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 800.dp,
                viewportHeightDp = 1280.dp,
                isTabletViewport = true,
                isCompactPhone = false,
                clockDisplayMode = ClockDisplayMode.BOTH,
                availableTopStartWidthDp = constrainedWidth,
            ),
        )
    }
}
