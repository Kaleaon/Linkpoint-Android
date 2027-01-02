package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VehicleCockpitBudgetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class ViewportSpec(
        val label: String,
        val widthDp: Float,
        val heightDp: Float,
        val isCompactActionRows: Boolean,
    )

    private val matrixViewports = listOf(
        ViewportSpec("360x800 portrait", 360f, 800f, isCompactActionRows = true),
        ViewportSpec("390x844 portrait", 390f, 844f, isCompactActionRows = true),
        ViewportSpec("640x360 landscape", 640f, 360f, isCompactActionRows = false),
        ViewportSpec("844x390 landscape", 844f, 390f, isCompactActionRows = false),
        ViewportSpec("1024x768 tablet", 1024f, 768f, isCompactActionRows = false),
    )

    @Test
    fun computeVehicleCockpitBudgetPreventsHorizontalAndVerticalOverlapAcrossViewportMatrix() {
        val hudTopClearance = HUD_MIN_TOP_BAR_HEIGHT
        val hudBottomClearance = HUD_MIN_BOTTOM_BAR_HEIGHT
        val bannerHeight = HUD_MIN_TOP_BANNER_HEIGHT

        for (vp in matrixViewports) {
            val actionWidth = computeActionClusterFallbackWidthDp(
                compactActionRows = vp.isCompactActionRows,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
            )
            val actionHeight = computeActionClusterFallbackHeightDp(
                compactActionRows = vp.isCompactActionRows,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
            )

            for (bannerActive in listOf(false, true)) {
                val budget = computeVehicleCockpitBudget(
                    viewportWidthDp = vp.widthDp.dp,
                    viewportHeightDp = vp.heightDp.dp,
                    hudTopClearanceDp = hudTopClearance,
                    hudBottomClearanceDp = hudBottomClearance,
                    activeTopBanner = bannerActive,
                    activeTopBannerHeightDp = if (bannerActive) bannerHeight else 0.dp,
                    actionClusterWidthDp = actionWidth,
                )

                assertTrue(
                    "${vp.label} (banner=$bannerActive): maxWidthDp (${budget.maxWidthDp}) must be capped at $HUD_VEHICLE_COCKPIT_MAX_WIDTH",
                    budget.maxWidthDp <= HUD_VEHICLE_COCKPIT_MAX_WIDTH,
                )
                assertTrue(
                    "${vp.label} (banner=$bannerActive): maxWidthDp (${budget.maxWidthDp}) must be >= $HUD_MIN_TOUCH_TARGET",
                    budget.maxWidthDp >= HUD_MIN_TOUCH_TARGET,
                )
                assertTrue(
                    "${vp.label} (banner=$bannerActive): maxHeightDp (${budget.maxHeightDp}) must be >= $HUD_MIN_TOUCH_TARGET",
                    budget.maxHeightDp >= HUD_MIN_TOUCH_TARGET,
                )

                for (placement in listOf(ThumbstickPlacement.LEFT, ThumbstickPlacement.RIGHT)) {
                    val cockpitRect = WorldHudSlotLayout.computeDefaultClusterBounds(
                        clusterId = Hud2dClusterId.MOVEMENT_PAD,
                        viewportWidthDp = vp.widthDp,
                        viewportHeightDp = vp.heightDp,
                        clusterWidthDp = budget.maxWidthDp.value,
                        clusterHeightDp = budget.maxHeightDp.value,
                        thumbstickPlacement = placement,
                        hudTopClearanceDp = hudTopClearance.value,
                        hudBottomClearanceDp = hudBottomClearance.value,
                        activeTopBanner = bannerActive,
                        measuredBannerHeightDp = if (bannerActive) bannerHeight.value else 0f,
                        vehicleCockpitActive = true,
                    )
                    val actionRect = WorldHudSlotLayout.computeDefaultClusterBounds(
                        clusterId = Hud2dClusterId.ACTION_CLUSTER,
                        viewportWidthDp = vp.widthDp,
                        viewportHeightDp = vp.heightDp,
                        clusterWidthDp = actionWidth.value,
                        clusterHeightDp = actionHeight.value,
                        thumbstickPlacement = placement,
                        hudTopClearanceDp = hudTopClearance.value,
                        hudBottomClearanceDp = hudBottomClearance.value,
                    )

                    assertFalse(
                        "${vp.label} ($placement, banner=$bannerActive): cockpit $cockpitRect must not overlap ACTION_CLUSTER $actionRect",
                        cockpitRect.overlaps(actionRect),
                    )

                    val expectedMinTop = hudTopClearance.value +
                        (if (bannerActive) bannerHeight.value else 0f) +
                        HUD_SLOT_VERTICAL_GUTTER.value
                    assertTrue(
                        "${vp.label} ($placement, banner=$bannerActive): cockpit top (${cockpitRect.top}) must clear top chrome ($expectedMinTop)",
                        cockpitRect.top >= expectedMinTop - 0.01f,
                    )
                    assertTrue(
                        "${vp.label} ($placement, banner=$bannerActive): cockpit bottom (${cockpitRect.bottom}) must stay above bottom clearance",
                        cockpitRect.bottom <= vp.heightDp - hudBottomClearance.value + 0.01f,
                    )
                }
            }
        }
    }

    @Test
    fun computeVehicleCockpitBudgetMatchesExactPortraitPhoneClearances() {
        val portrait360 = computeVehicleCockpitBudget(
            viewportWidthDp = 360.dp,
            viewportHeightDp = 800.dp,
            actionClusterWidthDp = 156.dp,
        )
        assertEquals(172f, portrait360.maxWidthDp.value, 0.01f)
        assertEquals(66f, portrait360.topClearanceDp.value, 0.01f)
        assertEquals(672f, portrait360.maxHeightDp.value, 0.01f)

        val portrait390 = computeVehicleCockpitBudget(
            viewportWidthDp = 390.dp,
            viewportHeightDp = 844.dp,
            actionClusterWidthDp = 156.dp,
        )
        assertEquals(202f, portrait390.maxWidthDp.value, 0.01f)
        assertEquals(716f, portrait390.maxHeightDp.value, 0.01f)

        val landscape640WithBanner = computeVehicleCockpitBudget(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            activeTopBanner = true,
            activeTopBannerHeightDp = 48.dp,
            actionClusterWidthDp = 160.dp,
        )
        assertEquals(304f, landscape640WithBanner.maxWidthDp.value, 0.01f)
        assertEquals(114f, landscape640WithBanner.topClearanceDp.value, 0.01f)
        assertEquals(184f, landscape640WithBanner.maxHeightDp.value, 0.01f)
    }

    @Test
    fun computeVehicleCockpitBudgetRespectsTabletopAndBookFoldablePanes() {
        val tabletopPane = WorldHudFoldableSafePaneMetrics(
            topSafePanePx = ModalSafePanePx(0f, 0f, 840f, 320f, isConstrained = true, postureKind = DevicePostureKind.TABLETOP),
            bottomSafePanePx = ModalSafePanePx(0f, 344f, 840f, 316f, isConstrained = true, postureKind = DevicePostureKind.TABLETOP),
            topPaneWidthDp = 840.dp,
            topPaneHeightDp = 320.dp,
            bottomPaneWidthDp = 840.dp,
            bottomPaneHeightDp = 316.dp,
            bottomPaneTopDp = 344.dp,
        )
        val tabletopBudget = computeVehicleCockpitBudget(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 660.dp,
            foldableSafePanes = tabletopPane,
        )
        assertEquals(316f - 66f - 62f, tabletopBudget.maxHeightDp.value, 0.01f)

        val bookPane = WorldHudFoldableSafePaneMetrics(
            topSafePanePx = ModalSafePanePx(0f, 0f, 288f, 700f, isConstrained = true, postureKind = DevicePostureKind.BOOK),
            bottomSafePanePx = ModalSafePanePx(0f, 0f, 288f, 700f, isConstrained = true, postureKind = DevicePostureKind.BOOK),
            topPaneWidthDp = 288.dp,
            topPaneHeightDp = 700.dp,
            bottomPaneWidthDp = 288.dp,
            bottomPaneHeightDp = 700.dp,
            bottomPaneTopDp = 0.dp,
        )
        val bookBudget = computeVehicleCockpitBudget(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 700.dp,
            actionClusterWidthDp = 0.dp,
            actionClusterVisible = false,
            foldableSafePanes = bookPane,
        )
        assertTrue(
            "Book posture maxWidthDp (${bookBudget.maxWidthDp}) must stay inside 288.dp pane minus edge insets",
            bookBudget.maxWidthDp <= 288.dp - 24.dp,
        )
    }

    @Test
    fun solveOneHandedSlotsModelsVehicleCockpitFootprintWithoutOverlaps() {
        val portraitPhones = listOf(360f to 800f, 390f to 844f)
        for ((widthDp, heightDp) in portraitPhones) {
            for (mode in listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)) {
                for (bannerActive in listOf(false, true)) {
                    val settings = HudOverlayLayoutSettings(
                        oneHandedMode = mode,
                        movementPadScale = 1.20f,
                    )
                    val solved = WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = widthDp,
                        viewportHeightDp = heightDp,
                        layoutSettings = settings,
                        isSeated = true,
                        bannerActive = bannerActive,
                        bannerHeightDp = if (bannerActive) 56f else 0f,
                        systemTopInsetDp = HUD_MIN_TOP_BAR_HEIGHT.value,
                        vehicleCockpitActive = true,
                    )
                    assertNotNull("Expected one-handed layout for ${widthDp}x$heightDp ($mode)", solved)
                    val layout = solved!!

                    assertTrue(
                        "Vehicle cockpit width (${layout.movementPadBounds.width}) should reserve at least 216.dp",
                        layout.movementPadBounds.width >= HUD_VEHICLE_COCKPIT_COMPACT_MIN_WIDTH.value - 0.01f,
                    )
                    assertFalse(
                        "movementPadBounds must not overlap actionClusterBounds",
                        layout.movementPadBounds.overlaps(layout.actionClusterBounds),
                    )
                    assertFalse(
                        "movementPadBounds must not overlap utilityRailBounds",
                        layout.movementPadBounds.overlaps(layout.utilityRailBounds),
                    )
                    assertFalse(
                        "actionClusterBounds must not overlap utilityRailBounds",
                        layout.actionClusterBounds.overlaps(layout.utilityRailBounds),
                    )
                    layout.chatBarBounds?.let { chat ->
                        assertFalse(
                            "movementPadBounds must not overlap chatBarBounds",
                            layout.movementPadBounds.overlaps(chat),
                        )
                    }

                    val budget = computeVehicleCockpitBudget(
                        viewportWidthDp = widthDp.dp,
                        viewportHeightDp = heightDp.dp,
                        activeTopBanner = bannerActive,
                        activeTopBannerHeightDp = if (bannerActive) 56.dp else 0.dp,
                        oneHandedOuterStackWidthDp = layout.outerStackWidthDp.dp,
                        oneHandedPadMaxHeightDp = layout.movementPadBounds.height.dp,
                    )
                    assertTrue(
                        "One-handed cockpit budget width (${budget.maxWidthDp}) must not exceed outerStackWidthDp (${layout.outerStackWidthDp})",
                        budget.maxWidthDp.value <= layout.outerStackWidthDp + 0.01f,
                    )
                    assertTrue(
                        "One-handed cockpit budget height (${budget.maxHeightDp}) must not exceed movementPadBounds.height (${layout.movementPadBounds.height})",
                        budget.maxHeightDp.value <= layout.movementPadBounds.height + 0.01f,
                    )
                }
            }
        }
    }
}
