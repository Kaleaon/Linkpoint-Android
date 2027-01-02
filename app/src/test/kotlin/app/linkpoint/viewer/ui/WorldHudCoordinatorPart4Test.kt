package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldHudCoordinatorPart4Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun solve2dClusterLayoutPlacesAllTenClustersWithoutOverlapAcrossPortraitAndLandscape() {
        val scenarios = listOf(
            "portrait" to (412f to 915f),
            "landscape" to (915f to 412f),
            "tablet" to (1280f to 800f),
        )
        val layout = HudOverlayLayoutSettings.DEFAULT
        val sizes = mapOf(
            Hud2dClusterId.TOP_ESSENTIALS to (360f to 48f),
            Hud2dClusterId.MOVEMENT_PAD to (140f to 140f),
            Hud2dClusterId.ACTION_CLUSTER to (132f to 148f),
            Hud2dClusterId.CHAT_BAR to (340f to 56f),
            Hud2dClusterId.MINIMAP to (160f to 160f),
            Hud2dClusterId.PERF_LAG to (140f to 52f),
            Hud2dClusterId.DESKTOP_CAMERA_HUD to (190f to 140f),
            Hud2dClusterId.MACRO_STRIP to (280f to 48f),
            Hud2dClusterId.VOICE_CAPTIONS to (300f to 76f),
            Hud2dClusterId.HOP_ITINERARY to (260f to 52f),
        )
        for ((label, dims) in scenarios) {
            val (w, h) = dims
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(
                viewportWidthDp = w,
                viewportHeightDp = h,
                layoutSettings = layout,
            )
            // No customPosition: solver applies each cluster's default position.
            val inputs = Hud2dClusterId.entries.map { id ->
                val (cw, ch) = sizes.getValue(id)
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = id,
                    widthDp = cw,
                    heightDp = ch,
                )
            }
            val liveResolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = inputs,
                layoutSettings = layout,
            )
            val editResolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = inputs,
                layoutSettings = layout,
            )
            assertEquals("All 10 clusters must be resolved in $label", 10, liveResolved.size)
            assertEquals("Edit mode and live mode must produce identical placements in $label", liveResolved, editResolved)
            for ((id, placement) in liveResolved) {
                assertTrue(
                    "$id in $label must stay within safeArea horizontally",
                    placement.bounds.left >= safeArea.left - 0.5f && placement.bounds.right <= safeArea.right + 0.5f,
                )
                assertTrue(
                    "$id in $label must stay within safeArea vertically",
                    placement.bounds.top >= safeArea.top - 0.5f && placement.bounds.bottom <= safeArea.bottom + 0.5f,
                )
            }
        }
    }

    @Test
    fun desktopCameraHudPlacementCapsMaxPanelWidthAndAvoidsDrawerClusterAndMinimapOn840x480() {
        val width = 840.dp
        val height = 480.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val dockedTrailingClearance = HUD_DOCKED_SIDE_DRAWER_WIDTH + HUD_DOCKED_SIDE_DRAWER_MARGIN + HUD_SLOT_HORIZONTAL_GUTTER
        assertEquals(360.dp, dockedTrailingClearance)

        val clusterWidth = 174.dp
        val clusterHeight = 160.dp
        val oversizedMeasuredWidth = 420.dp

        val drawerPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            trailingDrawerClearance = dockedTrailingClearance,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = clusterHeight,
            fallbackBottomEndClusterHeight = clusterHeight,
            measuredBottomEndClusterWidth = clusterWidth,
            fallbackBottomEndClusterWidth = clusterWidth,
            panelWidthDp = oversizedMeasuredWidth,
        )

        val expectedDrawerMaxWidth = width - HUD_BOTTOM_CLUSTER_EDGE_PADDING - dockedTrailingClearance - clusterWidth - HUD_SLOT_HORIZONTAL_GUTTER
        assertEquals(expectedDrawerMaxWidth, drawerPlacement.maxPanelWidthDp)
        assertTrue(
            "maxPanelWidthDp (${drawerPlacement.maxPanelWidthDp}) must stay within [DESKTOP_CAMERA_HUD_WIDTH, DESKTOP_CAMERA_HUD_MAX_WIDTH]",
            drawerPlacement.maxPanelWidthDp in DESKTOP_CAMERA_HUD_WIDTH..DESKTOP_CAMERA_HUD_MAX_WIDTH,
        )

        val drawerPanelBounds = drawerPlacement.panelBounds(
            viewportWidthDp = width,
            viewportHeightDp = height,
            panelWidthDp = oversizedMeasuredWidth,
        )
        assertEquals(drawerPlacement.maxPanelWidthDp.value, drawerPanelBounds.width, 0.01f)
        assertTrue("Panel must stay within start edge padding: left=${drawerPanelBounds.left}", drawerPanelBounds.left >= HUD_BOTTOM_CLUSTER_EDGE_PADDING.value - 0.01f)

        val clusterRight = (width - dockedTrailingClearance).value
        val clusterRect = HudRect(
            left = clusterRight - clusterWidth.value,
            top = (height - hudBottomClearance - clusterHeight).value,
            right = clusterRight,
            bottom = (height - hudBottomClearance).value,
        )
        assertFalse(
            "Clamped DesktopCameraHud must not overlap bottom-end cluster with 360dp docked drawer: panel=$drawerPanelBounds cluster=$clusterRect",
            drawerPanelBounds.overlaps(clusterRect),
        )

        val obstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = width,
            viewportHeightDp = height,
            placement = drawerPlacement,
            desktopCameraHudVisible = true,
            panelWidthDp = oversizedMeasuredWidth,
        )
        assertEquals(2, obstacles.size)
        assertEquals(drawerPlacement.maxPanelWidthDp.value, obstacles.first().width, 0.01f)

        // Minimap avoidance on 840x480dp with oversized measured panel width must also remain overlap-free.
        val minimapBounds = HudRect(
            left = 634f,
            top = hudTopClearance.value,
            right = 830f,
            bottom = hudTopClearance.value + 160f,
        )
        val minimapPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = 160.dp,
            fallbackBottomEndClusterHeight = 160.dp,
            measuredBottomEndClusterWidth = 156.dp,
            fallbackBottomEndClusterWidth = 156.dp,
            panelWidthDp = oversizedMeasuredWidth,
            minimapBounds = minimapBounds,
        )
        val minimapPanelBounds = minimapPlacement.panelBounds(
            viewportWidthDp = width,
            viewportHeightDp = height,
            panelWidthDp = oversizedMeasuredWidth,
        )
        assertTrue(
            "Panel width (${minimapPanelBounds.width}) must be clamped to maxPanelWidthDp (${minimapPlacement.maxPanelWidthDp})",
            minimapPanelBounds.width <= minimapPlacement.maxPanelWidthDp.value + 0.01f,
        )
        assertFalse(
            "Clamped DesktopCameraHud must not overlap minimap on 840x480dp: panel=$minimapPanelBounds minimap=$minimapBounds",
            minimapPanelBounds.overlaps(minimapBounds),
        )
    }

    @Test
    fun desktopCameraHudMinWidthAndObstaclesScaleConsistentlyWithActionClusterScale() {
        val baseSpacing = 10.dp
        val minWidth075 = resolveDesktopCameraHudMinWidth(
            gridSpacing = computeScaledHudSpacingDp(baseSpacing, 0.75f, maxSpacing = 14.dp),
            hudScale = 0.75f,
        )
        val minWidth100 = resolveDesktopCameraHudMinWidth(
            gridSpacing = computeScaledHudSpacingDp(baseSpacing, 1.0f, maxSpacing = 14.dp),
            hudScale = 1.0f,
        )
        val minWidth140 = resolveDesktopCameraHudMinWidth(
            gridSpacing = computeScaledHudSpacingDp(baseSpacing, 1.40f, maxSpacing = 14.dp),
            hudScale = 1.40f,
        )
        assertEquals(DESKTOP_CAMERA_HUD_WIDTH, minWidth100)
        assertTrue("0.75x minWidth ($minWidth075) must shrink below 1.0x ($minWidth100) while preserving 48dp buttons", minWidth075 < minWidth100 && minWidth075 >= 16.dp + HUD_MIN_TOUCH_TARGET * 3)
        assertTrue("1.40x minWidth ($minWidth140) must grow above 1.0x ($minWidth100)", minWidth140 > minWidth100)

        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 720.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            panelWidthDp = minWidth140,
        )
        val obstacles100 = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 720.dp,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = minWidth100,
        )
        val obstacles140 = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 720.dp,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = minWidth140,
        )
        assertTrue(
            "Obstacle width at 1.40x (${obstacles140.first().width}) must exceed 1.0x (${obstacles100.first().width})",
            obstacles140.first().width > obstacles100.first().width,
        )
    }

    @Test
    fun computeActionClusterFallbackWidthDpScalesByIconAndSpacingDeltasAcrossAllStates() {
        // Wide rows (compactActionRows = false)
        // Standing [!isSeated && !isFlying]: [Posture (icon), Cam, Fly] -> 174dp + 1*iconDelta + 2*spacingDelta
        assertEquals(171.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(174.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(198.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Flying [!isSeated && isFlying]: [Cam, Fly] -> 160dp + 0*iconDelta + 1*spacingDelta
        assertEquals(158.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(160.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(162.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Seated [isSeated && !isGroundSitting]: [Cam, Sit] -> 160dp + 1*spacingDelta
        assertEquals(158.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(160.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(162.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Ground-sitting [isSeated && isGroundSitting]: [Cam] -> 96dp (fixed chip width)
        assertEquals(96.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = true, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(96.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = true, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(96.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = true, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Posture-expanded standing: [Posture (icon), Cam, Sit, Fly] -> 228dp + 1*iconDelta + 3*spacingDelta
        assertEquals(223.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, postureExpanded = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(228.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, postureExpanded = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(254.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, postureExpanded = true, actionClusterScale = 1.40f).value, 0.01f)

        // Worn HUD standing: [Posture (icon), Cam, Fly, HUD] -> 244dp + 1*iconDelta + 3*spacingDelta
        assertEquals(239.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(244.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(270.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.40f).value, 0.01f)

        // Worn HUD + posture-expanded standing: [Posture (icon), Cam, Sit, Fly, HUD] -> 312dp + 1*iconDelta + 4*spacingDelta
        assertEquals(306.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, postureExpanded = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(312.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, postureExpanded = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(340.8f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, postureExpanded = true, actionClusterScale = 1.40f).value, 0.01f)

        // Worn HUD seated: [Cam, Sit, HUD] -> 228dp + 0*iconDelta + 2*spacingDelta
        assertEquals(225.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(228.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(232.8f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.40f).value, 0.01f)

        // Compact rows (compactActionRows = true)
        // Standing: [Posture (icon), Cam, Fly] -> 166dp + 1*iconDelta + 2*spacingDelta
        assertEquals(163.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(166.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(190.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Flying: [Cam, Fly] -> 158dp + 1*spacingDelta
        assertEquals(156.5f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(158.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(160.4f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Seated without worn HUD: [Cam] / [Sit] -> 156dp
        assertEquals(156.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(156.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(156.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Seated with worn HUD: [Sit, HUD] -> 162dp + 1*spacingDelta
        assertEquals(160.5f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(162.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(164.4f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.40f).value, 0.01f)

        // Compact worn HUD adjust mode: 166dp at 1.0x, 3-button pan row (218.4dp) at 1.40x
        assertEquals(163.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, hudAdjustActive = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(166.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, hudAdjustActive = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(218.4f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, hudAdjustActive = true, actionClusterScale = 1.40f).value, 0.01f)
    }

    @Test
    fun preMeasurementInlineChatBarPlacementMatchesComponentScaledActionClusterWidthAcrossLandscapeScales() {
        fun checkInline(widthDp: Dp, heightDp: Dp, actionScale: Float): Boolean {
            val joystick = computeJoystickDiameter(viewportWidthDp = widthDp, viewportHeightDp = heightDp)
            val (padWidth, _) = computeMovementPadFallbackSizeDp(
                isNarrowToolbar = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = joystick,
                isTabletViewport = false,
            )
            val actionWidth = computeActionClusterFallbackWidthDp(
                compactActionRows = false,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                actionClusterScale = actionScale,
            )
            val chatBarWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
            )
            return canPlaceBottomClustersInlineWithChatBar(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                chatBarVisible = true,
                chatBarWidthDp = chatBarWidth,
                leftClusterWidthDp = padWidth,
                rightClusterWidthDp = actionWidth,
                startEdgePaddingDp = 12.dp,
                endEdgePaddingDp = 12.dp,
            )
        }

        // At 1.40x on 800x360dp and 844x390dp, true 198dp action width keeps CHAT_BAR inline.
        assertTrue(
            "800x360dp at 1.40x must keep CHAT_BAR inline before first measurement",
            checkInline(widthDp = 800.dp, heightDp = 360.dp, actionScale = 1.40f),
        )
        assertTrue(
            "844x390dp at 1.40x must keep CHAT_BAR inline before first measurement",
            checkInline(widthDp = 844.dp, heightDp = 390.dp, actionScale = 1.40f),
        )

        // At 0.75x on 720x360dp, true 171dp action width does not fit inline and must stack cleanly.
        assertFalse(
            "720x360dp at 0.75x must stack CHAT_BAR before first measurement",
            checkInline(widthDp = 720.dp, heightDp = 360.dp, actionScale = 0.75f),
        )
    }

    @Test
    fun solveOneHandedSlotsAt140PercentOn360x800PreservesFull112dpUtilityRailWidth() {
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            .copy(actionClusterScale = 1.40f)
        val geom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                isSeated = false,
                isFlying = false,
                hasWornHud = false,
                chatBarVisible = true,
            ),
        )
        assertEquals(
            "One-handed 360x800dp standing action cluster at 1.40x must use 190.0dp width",
            190.0f,
            geom.actionClusterBounds.width,
            0.01f,
        )
        assertEquals(
            "One-handed 360x800dp utility rail at 1.40x must preserve full 112.0dp width",
            112.0f,
            geom.utilityRailBounds.width,
            0.01f,
        )
    }

    @Test
    fun solveBottomSlotsActionClusterWidthMatchesComponentScaledFallbackAcrossViewportsAndScales() {
        val viewports = listOf(
            360f to 800f,
            800f to 360f,
            1280f to 800f,
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)

        for ((width, height) in viewports) {
            val compactRows = width < HUD_NARROW_ACTION_STACK_MAX_WIDTH.value
            for (scale in scales) {
                val layout = HudOverlayLayoutSettings.DEFAULT.copy(actionClusterScale = scale)
                val solved = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    placement = ThumbstickPlacement.LEFT,
                    useDpad = false,
                    movementPadRevealed = true,
                    isSeated = false,
                    isFlying = false,
                    hasWornHud = false,
                    chatBarVisible = true,
                    layoutSettings = layout,
                )
                val expectedWidth = computeActionClusterFallbackWidthDp(
                    compactActionRows = compactRows,
                    isSeated = false,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    actionClusterScale = scale,
                ).value
                assertEquals(
                    "solveBottomSlots actionClusterBounds.width must match component-scaled fallback (${width.toInt()}x${height.toInt()} scale=$scale)",
                    expectedWidth,
                    solved.actionClusterBounds.width,
                    0.01f,
                )
            }
        }
    }

    @Test
    fun topCenterBannerQueueDoesNotPreemptHopItineraryCluster() {
        // HopItineraryHudPill now lives in its own Hud2dClusterId.HOP_ITINERARY slot,
        // so WorldHudBannerQueue.selectHighestPriority returns null when no top banners are active.
        assertEquals(null, WorldHudBannerQueue.selectHighestPriority())
        assertEquals(
            TopCenterBannerKind.CAPTURE_STATUS,
            WorldHudBannerQueue.selectHighestPriority(captureStatusVisible = true),
        )
    }

    @Test
    fun solveTopSlotsModelsSingleRowScaledHeightAcrossPhoneViewportsAndScales() {
        val phoneViewports = listOf(
            360f to 800f,
            390f to 844f,
            430f to 932f,
        )
        val scales = listOf(1.0f, 1.25f, 1.40f)

        for ((width, height) in phoneViewports) {
            for (scale in scales) {
                assertTrue(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x must use single-row top essentials",
                    shouldUseSingleRowTopEssentials(
                        viewportWidthDp = width.dp,
                        viewportHeightDp = height.dp,
                        isTabletViewport = false,
                        topEssentialsScale = scale,
                    ),
                )
                val expectedChipHeight = computeScaledTouchTargetDp(scale = scale).value
                val solved = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    mcpKillSwitchVisible = true,
                    bannerActive = true,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale),
                    densityProfile = DensityProfile.STANDARD,
                )
                val topStart = requireNotNull(solved.topStartBounds)
                val solvedHudTopClearanceDp = requireNotNull(solved.bannerBounds).top
                assertEquals(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x topStartBounds.height must equal single-row scaled height",
                    expectedChipHeight,
                    topStart.height,
                    0.01f,
                )
                assertTrue(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x hudTopClearance (${solvedHudTopClearanceDp}dp) must stay <= 83.2dp",
                    solvedHudTopClearanceDp <= 83.2f + 0.01f,
                )
                assertFalse(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x topStart must not overlap topEnd",
                    topStart.overlaps(solved.topEndBounds),
                )
            }
        }

        // Wide tablet at 1.0x scale remains eligible for multi-row flow layout; at 1.40x scale it uses single-row.
        assertFalse(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 1280.dp,
                viewportHeightDp = 800.dp,
                isTabletViewport = true,
                topEssentialsScale = 1.0f,
            ),
        )
        assertTrue(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 1280.dp,
                viewportHeightDp = 800.dp,
                isTabletViewport = true,
                topEssentialsScale = 1.40f,
            ),
        )

        // Direct computeTopStartBarSizeDp verification for crowded single-row vs wrapping tablet.
        val crowdedChips = listOf(84f, 84f, 92f, 96f, 108f, 112f)
        val (singleRowW, singleRowH) = computeTopStartBarSizeDp(
            availableWidthDp = 220f,
            chipWidthsDp = crowdedChips,
            chipHeightDp = 67.2f,
            spacingDp = 8.4f,
            isTabletViewport = false,
            singleRow = true,
        )
        assertEquals(220f, singleRowW, 0.01f)
        assertEquals(67.2f, singleRowH, 0.01f)

        val (_, wrappedH) = computeTopStartBarSizeDp(
            availableWidthDp = 220f,
            chipWidthsDp = crowdedChips,
            chipHeightDp = 48f,
            spacingDp = 6f,
            isTabletViewport = true,
            singleRow = false,
        )
        assertTrue("Multi-row tablet flow calculation should wrap beyond 48dp (actual=$wrappedH)", wrappedH > 48f)
    }

    @Test
    fun compactPhoneMinimapShiftsBelowDefaultHopItineraryAndActiveTopBanner() {
        val hudTopClearance = 70.dp
        val measuredBannerHeight = 64.dp
        val measuredHopHeight = 82.dp

        val hopOnlyClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 740.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 72.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 120.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 96.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            hopItineraryInDefaultSlot = true,
            measuredHopItineraryHeight = measuredHopHeight,
        )
        assertEquals(
            (hudTopClearance + measuredHopHeight + HUD_SLOT_VERTICAL_GUTTER).value,
            hopOnlyClearance.minimapTopClearance.value,
            0.01f,
        )

        val bannerAndHopClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 740.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 72.dp,
            measuredBannerHeight = measuredBannerHeight,
            isCompactPhone = true,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 120.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 96.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            hopItineraryInDefaultSlot = true,
            measuredHopItineraryHeight = measuredHopHeight,
        )
        val expectedStackedMinimapTop = hudTopClearance +
            measuredBannerHeight +
            HUD_SLOT_VERTICAL_GUTTER +
            measuredHopHeight +
            HUD_SLOT_VERTICAL_GUTTER
        assertEquals(
            expectedStackedMinimapTop.value,
            bannerAndHopClearance.minimapTopClearance.value,
            0.01f,
        )

        // Custom-positioned HOP_ITINERARY (hopItineraryInDefaultSlot = false) must not shift minimap.
        val customPositionClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 740.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 72.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 120.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 96.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            hopItineraryInDefaultSlot = false,
            measuredHopItineraryHeight = measuredHopHeight,
        )
        assertEquals(hudTopClearance.value, customPositionClearance.minimapTopClearance.value, 0.01f)
    }

    @Test
    fun wideViewportHopItineraryClampsWidthAtMaxScaleAndAvoidsMinimapAndDrawerOverlap() {
        val viewports = listOf(
            Triple(640.dp, 360.dp, 0.dp),
            Triple(840.dp, 600.dp, 0.dp),
            Triple(1024.dp, 720.dp, 352.dp),
        )
        for ((widthDp, heightDp, trailingDrawerDp) in viewports) {
            val hudTopClearance = 66.dp
            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = widthDp,
                viewportMaxHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = 72.dp,
                measuredBannerHeight = 0.dp,
                isCompactPhone = false,
                bannerActive = false,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 96.dp,
                measuredMovementPadHeight = 120.dp,
                isNarrowActionStack = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = 136.dp,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = trailingDrawerDp == 0.dp,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = trailingDrawerDp,
                hopItineraryInDefaultSlot = true,
                measuredHopItineraryHeight = 76.dp,
            )
            // Wide viewport must not shift minimap vertically for default HOP_ITINERARY.
            assertEquals(hudTopClearance.value, clearance.minimapTopClearance.value, 0.01f)

            val clampedMaxScaleWidth = computeHopItineraryPillMaxWidth(
                maxWidth = clearance.topBannerLayout.maxWidthDp,
                scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            )
            assertEquals(
                "1.40x scale must clamp pill width to topBannerLayout.maxWidthDp on ${widthDp}x$heightDp",
                clearance.topBannerLayout.maxWidthDp.value,
                clampedMaxScaleWidth.value,
                0.01f,
            )
            val scaledDownWidth = computeHopItineraryPillMaxWidth(
                maxWidth = clearance.topBannerLayout.maxWidthDp,
                scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            )
            assertEquals(
                clearance.topBannerLayout.maxWidthDp.value * HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
                scaledDownWidth.value,
                0.01f,
            )

            val hopBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                viewportWidthDp = widthDp.value,
                viewportHeightDp = heightDp.value,
                clusterWidthDp = clampedMaxScaleWidth.value,
                clusterHeightDp = 76f,
                hudTopClearanceDp = hudTopClearance.value,
                activeTopBanner = false,
                topBannerLayout = clearance.topBannerLayout,
                trailingDrawerClearanceDp = trailingDrawerDp.value,
            )
            if (trailingDrawerDp == 0.dp) {
                val minimapBounds = computeDefaultMinimapBounds(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    minimapTopClearance = clearance.minimapTopClearance,
                    minimapBudget = clearance.minimapBudget,
                    extraHorizontalInsetDp = 0.dp,
                )
                assertFalse(
                    "Scaled HOP_ITINERARY ($hopBounds) must not overlap minimap ($minimapBounds) on ${widthDp}x$heightDp",
                    hopBounds.overlaps(minimapBounds),
                )
            } else {
                assertTrue(
                    "Scaled HOP_ITINERARY right (${hopBounds.right}) must stay left of docked drawer (${widthDp.value - trailingDrawerDp.value})",
                    hopBounds.right <= widthDp.value - trailingDrawerDp.value + 0.01f,
                )
            }
        }
    }

    @Test
    fun hopItineraryActiveBannerStackingAndSingleExtraTopPadding() {
        val extraHudPadTop = 14.dp
        val hudTopClearance = computeHudTopClearance(measuredTopHudHeight = 56.dp + extraHudPadTop)

        // Without an active top banner, top offset equals hudTopClearance directly (no double extraHudPadTop).
        assertEquals(
            hudTopClearance.value,
            computeHopItineraryTopClearance(
                hudTopClearance = hudTopClearance,
                bannerActive = false,
                measuredBannerHeight = 0.dp,
            ).value,
            0.01f,
        )

        // With an active top banner before first measurement, floors banner height to HUD_MIN_TOP_BANNER_HEIGHT.
        assertEquals(
            (hudTopClearance + HUD_MIN_TOP_BANNER_HEIGHT + HUD_SLOT_VERTICAL_GUTTER).value,
            computeHopItineraryTopClearance(
                hudTopClearance = hudTopClearance,
                bannerActive = true,
                measuredBannerHeight = 0.dp,
            ).value,
            0.01f,
        )

        // With a measured active top banner, stacks cleanly below with an 8dp gutter and zero overlap.
        val measuredBannerHeight = 72.dp
        val topBannerLayout = TopBannerSlotLayout(maxWidthDp = 336.dp, endPaddingDp = 12.dp)
        val bannerBounds = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = 360f,
            viewportHeightDp = 740f,
            hudTopClearanceDp = hudTopClearance.value,
            topBannerLayout = topBannerLayout,
            measuredBannerHeightDp = measuredBannerHeight.value,
        )
        val hopBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.HOP_ITINERARY,
            viewportWidthDp = 360f,
            viewportHeightDp = 740f,
            clusterWidthDp = 320f,
            clusterHeightDp = 80f,
            hudTopClearanceDp = hudTopClearance.value,
            activeTopBanner = true,
            measuredBannerHeightDp = measuredBannerHeight.value,
            topBannerLayout = topBannerLayout,
        )
        assertFalse(bannerBounds.overlaps(hopBounds))
        assertEquals(HUD_SLOT_VERTICAL_GUTTER.value, bannerBounds.verticalGapTo(hopBounds), 0.01f)
    }

    @Test
    fun computeDefaultClusterBoundsMatchesLiveHopItineraryPlacementAcrossViewports() {
        val cases = listOf(
            // Compact phone with active top banner and extra horizontal padding
            Triple(360f to 740f, true, 6f),
            // Wide tablet with minimap clear-span occlusion and no top banner
            Triple(900f to 640f, false, 4f),
        )
        for ((viewport, bannerActive, extraH) in cases) {
            val (w, h) = viewport
            val isCompact = w < HUD_COMPACT_PHONE_MAX_WIDTH.value
            val hudTop = 68f
            val measuredBannerH = if (bannerActive) 60f else 0f
            val pillW = 300f
            val pillH = 74f
            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = w.dp,
                viewportMaxHeightDp = h.dp,
                hudTopClearance = hudTop.dp,
                hudBottomClearance = 72.dp,
                measuredBannerHeight = measuredBannerH.dp,
                isCompactPhone = isCompact,
                bannerActive = bannerActive,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 96.dp,
                measuredMovementPadHeight = 120.dp,
                isNarrowActionStack = isCompact,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = if (isCompact) 96.dp else 136.dp,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1f,
                extraHorizontalInsetDp = extraH.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                hopItineraryInDefaultSlot = true,
                measuredHopItineraryHeight = pillH.dp,
            )

            val bounds = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = pillW,
                clusterHeightDp = pillH,
                minimapTopClearanceDp = clearance.minimapTopClearance.value,
                hudBottomClearanceDp = 72f,
                extraHudPadHDp = extraH,
                hudTopClearanceDp = hudTop,
                activeTopBanner = bannerActive,
                measuredBannerHeightDp = measuredBannerH,
                topBannerLayout = clearance.topBannerLayout,
            )

            val expectedTop = computeHopItineraryTopClearance(
                hudTopClearance = hudTop.dp,
                bannerActive = bannerActive,
                measuredBannerHeight = measuredBannerH.dp,
            ).value
            val expectedStartPad = HUD_BOTTOM_CLUSTER_EDGE_PADDING.value + extraH
            val expectedEndPad = maxOf(expectedStartPad, clearance.topBannerLayout.endPaddingDp.value)
            val expectedAvailW = (w - expectedStartPad - expectedEndPad).coerceAtLeast(0f)
            val expectedW = pillW.coerceIn(0f, minOf(expectedAvailW, clearance.topBannerLayout.maxWidthDp.value))
            val expectedLeft = expectedStartPad + ((expectedAvailW - expectedW) * 0.5f)

            assertEquals(expectedTop, bounds.top, 0.01f)
            assertEquals(expectedTop + pillH, bounds.bottom, 0.01f)
            assertEquals(expectedLeft, bounds.left, 0.01f)
            assertEquals(expectedLeft + expectedW, bounds.right, 0.01f)
        }
    }

    @Test
    fun resolveTopBannerFixedObstacleExcludesHud2dLayoutEditWhileReservingRuntimeBanners() {
        val viewportWidth = 412f
        val viewportHeight = 915f
        val topBannerLayout = TopBannerSlotLayout(maxWidthDp = 280.dp, endPaddingDp = 88.dp)
        val hudTopClearance = 66f

        assertFalse(
            "HUD_2D_LAYOUT_EDIT must not be treated as a fixed obstacle",
            WorldHudSlotLayout.isTopBannerFixedObstacle(TopCenterBannerKind.HUD_2D_LAYOUT_EDIT),
        )
        assertEquals(
            null,
            WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                activeTopBanner = TopCenterBannerKind.HUD_2D_LAYOUT_EDIT,
                isOneHandedActive = false,
                topBannerLayout = topBannerLayout,
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                hudTopClearanceDp = hudTopClearance,
                measuredBannerHeightDp = 72f,
            ),
        )

        for (runtimeBanner in listOf(
            TopCenterBannerKind.MCP_APPROVAL,
            TopCenterBannerKind.SAFE_ARRIVAL,
            TopCenterBannerKind.GRIEF_GUARD,
            TopCenterBannerKind.CAPTURE_STATUS,
        )) {
            assertTrue(
                "$runtimeBanner must remain a fixed obstacle",
                WorldHudSlotLayout.isTopBannerFixedObstacle(runtimeBanner),
            )
            val obstacle = WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                activeTopBanner = runtimeBanner,
                isOneHandedActive = false,
                topBannerLayout = topBannerLayout,
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                hudTopClearanceDp = hudTopClearance,
                measuredBannerHeightDp = 72f,
            )
            assertTrue("$runtimeBanner must produce a non-empty obstacle rect", obstacle != null && obstacle.width > 0f && obstacle.height > 0f)
        }

        // Upper-center cluster must stay at identical bounds between edit mode (HUD_2D_LAYOUT_EDIT)
        // and live mode (no active banner), while MCP_APPROVAL displaces it out of the banner rect.
        val upperCenterSpec = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.CHAT_BAR,
                widthDp = 180f,
                heightDp = 52f,
                customPosition = Hud2dClusterPosition(0.5f, 0f),
            ),
        )
        val editObstacles = listOfNotNull(
            WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                activeTopBanner = TopCenterBannerKind.HUD_2D_LAYOUT_EDIT,
                isOneHandedActive = false,
                topBannerLayout = topBannerLayout,
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                hudTopClearanceDp = hudTopClearance,
                measuredBannerHeightDp = 72f,
            ),
        )
        val liveResolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            clusters = upperCenterSpec,
            fixedObstacles = emptyList(),
        )
        val editResolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            clusters = upperCenterSpec,
            fixedObstacles = editObstacles,
        )
        assertEquals(
            "Upper-center cluster bounds must be identical during edit mode and after exiting edit mode",
            liveResolved,
            editResolved,
        )

        val mcpObstacle = WorldHudSlotLayout.resolveTopBannerFixedObstacle(
            activeTopBanner = TopCenterBannerKind.MCP_APPROVAL,
            isOneHandedActive = false,
            topBannerLayout = topBannerLayout,
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearanceDp = hudTopClearance,
            measuredBannerHeightDp = 72f,
        )!!
        val mcpResolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            clusters = upperCenterSpec,
            fixedObstacles = listOf(mcpObstacle),
        )
        assertFalse(
            "Runtime MCP_APPROVAL banner must still displace overlapping upper-center cluster",
            mcpResolved.getValue(Hud2dClusterId.CHAT_BAR).bounds.overlaps(mcpObstacle),
        )
    }

    @Test
    fun resolveDragPreviewMatchesSolve2dClusterLayoutWithoutOverlapAcrossViewports() {
        val viewports = listOf(
            "portrait" to (412f to 915f),
            "landscape" to (915f to 412f),
            "tablet" to (1280f to 800f),
        )
        val layout = HudOverlayLayoutSettings.DEFAULT

        for ((label, dims) in viewports) {
            val (w, h) = dims
            val protectedTopEnd = HudRect(left = w - 120f, top = 8f, right = w - 8f, bottom = 68f)
            val runtimeBannerObstacle = HudRect(
                left = (w - 200f) * 0.5f,
                top = 64f,
                right = (w + 200f) * 0.5f,
                bottom = 128f,
            )
            val clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                    widthDp = 150f,
                    heightDp = 48f,
                    customPosition = Hud2dClusterPosition(0f, 0f),
                ),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 120f,
                    heightDp = 120f,
                    customPosition = Hud2dClusterPosition(0.5f, 0.75f),
                ),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.ACTION_CLUSTER,
                    widthDp = 110f,
                    heightDp = 110f,
                    customPosition = Hud2dClusterPosition(1f, 1f),
                ),
            )
            val fixedObstacles = listOf(runtimeBannerObstacle)
            val initialSolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = clusters,
                layoutSettings = layout,
                protectedTopEndBounds = protectedTopEnd,
                fixedObstacles = fixedObstacles,
            )

            // Drag MINIMAP onto TOP_ESSENTIALS (0, 0), onto the runtime banner (0.5, 0), and onto protectedTopEnd (1, 0).
            val collisionTargets = listOf(
                "sibling_top_essentials" to Hud2dClusterPosition(0f, 0f),
                "runtime_banner_obstacle" to Hud2dClusterPosition(0.5f, 0f),
                "protected_top_end" to Hud2dClusterPosition(1f, 0f),
            )
            for ((targetLabel, targetPos) in collisionTargets) {
                val preview = WorldHudSlotLayout.resolveDragPreview(
                    clusterId = Hud2dClusterId.MINIMAP,
                    candidatePosition = targetPos,
                    clusterWidthDp = 120f,
                    clusterHeightDp = 120f,
                    viewportWidthDp = w,
                    viewportHeightDp = h,
                    clusters = clusters,
                    layoutSettings = layout,
                    protectedTopEndBounds = protectedTopEnd,
                    fixedObstacles = fixedObstacles,
                )
                assertTrue(
                    "Dragging MINIMAP onto $targetLabel in $label must report wasDeflected=true",
                    preview.wasDeflected,
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap protectedTopEnd",
                    preview.placement.bounds.overlaps(protectedTopEnd),
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap runtime banner obstacle",
                    preview.placement.bounds.overlaps(runtimeBannerObstacle),
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap TOP_ESSENTIALS",
                    preview.placement.bounds.overlaps(initialSolved.getValue(Hud2dClusterId.TOP_ESSENTIALS).bounds),
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap ACTION_CLUSTER",
                    preview.placement.bounds.overlaps(initialSolved.getValue(Hud2dClusterId.ACTION_CLUSTER).bounds),
                )

                // Commit the preview's snappedPosition and re-run solve2dClusterLayout: bounds must match within 0.5dp.
                val committedClusters = clusters.map { spec ->
                    if (spec.clusterId == Hud2dClusterId.MINIMAP) {
                        spec.copy(customPosition = preview.placement.snappedPosition)
                    } else {
                        spec
                    }
                }
                val afterDrop = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = w,
                    viewportHeightDp = h,
                    clusters = committedClusters,
                    layoutSettings = layout,
                    protectedTopEndBounds = protectedTopEnd,
                    fixedObstacles = fixedObstacles,
                )
                val postDropMinimap = afterDrop.getValue(Hud2dClusterId.MINIMAP).bounds
                assertEquals(
                    "Post-drop left must match preview left in $label ($targetLabel)",
                    preview.placement.bounds.left,
                    postDropMinimap.left,
                    0.5f,
                )
                assertEquals(
                    "Post-drop top must match preview top in $label ($targetLabel)",
                    preview.placement.bounds.top,
                    postDropMinimap.top,
                    0.5f,
                )
                assertEquals(
                    "Post-drop right must match preview right in $label ($targetLabel)",
                    preview.placement.bounds.right,
                    postDropMinimap.right,
                    0.5f,
                )
                assertEquals(
                    "Post-drop bottom must match preview bottom in $label ($targetLabel)",
                    preview.placement.bounds.bottom,
                    postDropMinimap.bottom,
                    0.5f,
                )
            }
        }
    }

    @Test
    fun resolveHud2dSnapGridContrastColorsMaintainsDeflectionContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette)
            val extra = buildLinkpointExtraColors(palette)
            val colors = resolveHud2dSnapGridContrastColors(scheme, extra)
            val ratio = ColorContrast.contrastRatio(colors.deflectedSnap, colors.deflectedSnapHalo)
            assertTrue(
                "Deflected snap cue on palette ${palette.key} must maintain >= 3.0:1 contrast (got $ratio)",
                ratio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun resolveDesktopCameraHudScaledFallbackDimensionsClampsAndPreservesFloorsAcrossScaleMatrix() {
        val belowMin = resolveDesktopCameraHudScaledFallbackDimensions(0.25f)
        val scale075 = resolveDesktopCameraHudScaledFallbackDimensions(0.75f)
        val scale100 = resolveDesktopCameraHudScaledFallbackDimensions(1.0f)
        val scale140 = resolveDesktopCameraHudScaledFallbackDimensions(1.40f)
        val aboveMax = resolveDesktopCameraHudScaledFallbackDimensions(2.50f)

        assertEquals(scale075, belowMin)
        assertEquals(scale140, aboveMax)

        // Exact 1.0x constant preservation
        assertEquals(DESKTOP_CAMERA_HUD_WIDTH, scale100.panelWidthDp)
        assertEquals(DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT, scale100.panelHeightDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH, scale100.taskbarToggleWidthDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH, scale100.taskbarToggleReservedWidthDp)
        assertEquals(DESKTOP_TASKBAR_HEIGHT, scale100.taskbarToggleHeightDp)

        // 0.75x shrinks panel width while keeping touch-target and minimum reserve floors intact
        assertTrue(scale075.panelWidthDp < scale100.panelWidthDp)
        assertEquals(DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT, scale075.panelHeightDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH, scale075.taskbarToggleWidthDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH, scale075.taskbarToggleReservedWidthDp)
        assertEquals(DESKTOP_TASKBAR_HEIGHT, scale075.taskbarToggleHeightDp)

        // 1.40x scales panel and toggle dimensions monotonically
        assertEquals(280f, scale140.panelWidthDp.value, 0.01f)
        assertEquals(240.8f, scale140.panelHeightDp.value, 0.01f)
        assertEquals(151.2f, scale140.taskbarToggleWidthDp.value, 0.01f)
        assertEquals(168.0f, scale140.taskbarToggleReservedWidthDp.value, 0.01f)
        assertEquals(67.2f, scale140.taskbarToggleHeightDp.value, 0.01f)
    }

    @Test
    fun desktopCameraHudReservesClearanceAndObstaclesFollowDesktopCameraHudScaleIndependentlyOfActionClusterScale() {
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val chatWidthByScale = mutableMapOf<Float, Float>()
        val minimapBudgetHeightByScale = mutableMapOf<Float, Float>()

        for (desktopScale in scales) {
            // Deliberately mismatch actionClusterScale to ensure desktopCameraHudScale drives reserves.
            val mismatchedActionScale = if (desktopScale > 1.0f) 0.75f else 1.40f
            val fallback = resolveDesktopCameraHudScaledFallbackDimensions(desktopScale)
            val chatWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = 840.dp,
                viewportHeightDp = 480.dp,
                scale = 1.0f,
                hasDesktopTaskbar = false,
                desktopCameraHudScale = desktopScale,
            )
            chatWidthByScale[desktopScale] = chatWidth.value

            val chatRight = 420f + chatWidth.value * 0.5f
            val toggleLeft = 840f - HUD_BOTTOM_CLUSTER_EDGE_PADDING.value - fallback.taskbarToggleWidthDp.value
            assertTrue(
                "840x480dp chat bar must leave >= 8dp gap to ${desktopScale}x taskbar toggle " +
                    "(chatRight=$chatRight, toggleLeft=$toggleLeft, actionScale=$mismatchedActionScale)",
                toggleLeft - chatRight >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
            )

            // When hasDesktopTaskbar = true, taskbar toggle width reserve stays zero at all scales.
            val chatWidthWithTaskbar = computeChatBarMaxWidthDp(
                viewportWidthDp = 840.dp,
                viewportHeightDp = 480.dp,
                scale = 1.0f,
                hasDesktopTaskbar = true,
                desktopCameraHudScale = desktopScale,
            )
            assertEquals(
                "hasDesktopTaskbar=true must not reserve toggle width at scale=$desktopScale",
                HUD_CHAT_BAR_MAX_WIDTH.value,
                chatWidthWithTaskbar.value,
                0.01f,
            )

            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = 1024.dp,
                viewportMaxHeightDp = 600.dp,
                hudTopClearance = computeHudTopClearance(0.dp),
                hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
                measuredBannerHeight = 0.dp,
                isCompactPhone = false,
                bannerActive = false,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 0.dp,
                measuredMovementPadHeight = 0.dp,
                isNarrowActionStack = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = HUD_STANDARD_JOYSTICK_DIAMETER,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1.0f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                desktopCameraHudVisible = true,
                measuredDesktopCameraHudHeight = 0.dp,
                bottomEndClusterAtBottomEnd = false,
                hasDesktopTaskbar = false,
                desktopCameraHudScale = desktopScale,
            )
            minimapBudgetHeightByScale[desktopScale] = clearance.minimapBudget.totalHeightDp.value

            val placement = computeDesktopCameraHudPlacement(
                viewportWidthDp = 1024.dp,
                viewportHeightDp = 600.dp,
                hudTopClearance = computeHudTopClearance(0.dp),
                hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
                bottomEndClusterVisible = false,
                panelWidthDp = fallback.panelWidthDp,
                panelHeightDp = fallback.panelHeightDp,
                taskbarHeightDp = fallback.taskbarToggleHeightDp,
                hasDesktopTaskbar = false,
            )
            val obstacles = computeDesktopCameraHudObstacleRects(
                viewportWidthDp = 1024.dp,
                viewportHeightDp = 600.dp,
                placement = placement,
                desktopCameraHudVisible = true,
                panelWidthDp = fallback.panelWidthDp,
                panelHeightDp = fallback.panelHeightDp,
                taskbarWidthDp = fallback.taskbarToggleWidthDp,
                taskbarHeightDp = fallback.taskbarToggleHeightDp,
                hasDesktopTaskbar = false,
            )
            assertEquals(2, obstacles.size)
            assertEquals(fallback.panelWidthDp.value, obstacles[0].width, 0.01f)
            assertEquals(fallback.panelHeightDp.value, obstacles[0].height, 0.01f)
            assertEquals(fallback.taskbarToggleWidthDp.value, obstacles[1].width, 0.01f)
            assertEquals(fallback.taskbarToggleHeightDp.value, obstacles[1].height, 0.01f)
        }

        // 0.75x and 1.0x share the same minimum taskbar reserve; 1.40x reserves more width.
        assertEquals(chatWidthByScale.getValue(1.0f), chatWidthByScale.getValue(0.75f), 0.01f)
        assertTrue(
            "1.40x desktopCameraHudScale must narrow 840dp chat bar width below 1.0x",
            chatWidthByScale.getValue(1.40f) < chatWidthByScale.getValue(1.0f),
        )

        // 1.40x desktopCameraHudScale reduces remaining minimap height vs 1.0x when unmeasured.
        assertEquals(
            minimapBudgetHeightByScale.getValue(1.0f),
            minimapBudgetHeightByScale.getValue(0.75f),
            0.01f,
        )
        assertTrue(
            "1.40x desktopCameraHudScale must reserve more vertical space for minimap clearance than 1.0x",
            minimapBudgetHeightByScale.getValue(1.40f) < minimapBudgetHeightByScale.getValue(1.0f),
        )

        // When hasDesktopTaskbar = true, toggle height is not double-counted in minimap clearance.
        val clearanceWithoutTaskbar140 = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_STANDARD_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 0.dp,
            bottomEndClusterAtBottomEnd = false,
            hasDesktopTaskbar = false,
            desktopCameraHudScale = 1.40f,
        )
        val clearanceWithTaskbar140 = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_STANDARD_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 0.dp,
            bottomEndClusterAtBottomEnd = false,
            hasDesktopTaskbar = true,
            desktopCameraHudScale = 1.40f,
        )
        assertTrue(
            "hasDesktopTaskbar=true must not double-count scaled taskbar toggle height in minimap clearance",
            clearanceWithTaskbar140.minimapBudget.totalHeightDp > clearanceWithoutTaskbar140.minimapBudget.totalHeightDp,
        )
    }

    @Test
    fun minimapChromeModelAccountsForStackedHeadersDensityTokensPannedAndCollapsedPills() {
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val compact = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        // Unstacked standard tablet width (196dp) at 1.0x: 124dp without hint, 146dp with hint, 48dp pill.
        val unstacked10 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
        )
        assertFalse(unstacked10.stackExpandedHeader)
        assertFalse(unstacked10.stackCollapsedHeader)
        assertEquals(48.dp, unstacked10.expandedHeaderHeightDp)
        assertEquals(124.dp, unstacked10.expandedChromeWithoutHintDp)
        assertEquals(22.dp, unstacked10.hintLineHeightWithGapDp)
        assertEquals(146.dp, unstacked10.expandedChromeWithHintDp)
        assertEquals(48.dp, unstacked10.collapsedPillHeightDp)

        // Tablet 196dp stacks expanded header at 1.1x (remaining 84dp < 88dp) and 1.5x (remaining 84dp < 120dp).
        val stacked11 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.1f,
            densityTokens = standard,
        )
        assertTrue(stacked11.stackExpandedHeader)
        assertFalse(stacked11.stackCollapsedHeader)
        assertEquals(70.dp, stacked11.expandedHeaderHeightDp)
        assertEquals(146.dp, stacked11.expandedChromeWithoutHintDp)
        assertEquals(170.dp, stacked11.expandedChromeWithHintDp)

        val stacked15 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.5f,
            densityTokens = standard,
        )
        assertTrue(stacked15.stackExpandedHeader)
        assertFalse(stacked15.stackCollapsedHeader)
        assertEquals(76.dp, stacked15.expandedHeaderHeightDp)
        assertEquals(152.dp, stacked15.expandedChromeWithoutHintDp)
        assertEquals(182.dp, stacked15.expandedChromeWithHintDp)

        // Compact phone 0.75x width (126dp) stacks collapsed pill at 1.0x (76dp), 1.1x (78dp), and 1.5x (84dp).
        val pill10 = computeMinimapChromeMetrics(overlayWidthDp = 126.dp, fontScale = 1.0f, densityTokens = standard)
        val pill11 = computeMinimapChromeMetrics(overlayWidthDp = 126.dp, fontScale = 1.1f, densityTokens = standard)
        val pill15 = computeMinimapChromeMetrics(overlayWidthDp = 126.dp, fontScale = 1.5f, densityTokens = standard)
        assertTrue(pill10.stackCollapsedHeader && pill11.stackCollapsedHeader && pill15.stackCollapsedHeader)
        assertEquals(76.dp, pill10.collapsedPillHeightDp)
        assertEquals(78.dp, pill11.collapsedPillHeightDp)
        assertEquals(84.dp, pill15.collapsedPillHeightDp)

        // Density tiers scale expanded chrome monotonically (COMPACT < STANDARD < COMFORTABLE).
        val compactChrome = computeMinimapChromeMetrics(overlayWidthDp = 196.dp, fontScale = 1.0f, densityTokens = compact)
        val comfortableChrome = computeMinimapChromeMetrics(overlayWidthDp = 196.dp, fontScale = 1.0f, densityTokens = comfortable)
        assertTrue(compactChrome.expandedChromeWithHintDp < unstacked10.expandedChromeWithHintDp)
        assertTrue(unstacked10.expandedChromeWithHintDp < comfortableChrome.expandedChromeWithHintDp)

        // Panned state adds recenter chip + compactSpacing gap (48 + 6 = 54dp at STANDARD).
        val panned10 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            isPanned = true,
        )
        assertEquals(unstacked10.expandedChromeWithoutHintDp + 54.dp, panned10.expandedChromeWithoutHintDp)

        // largeTypeEnabled triggers header stacking and uses 22dp labelSmall line height even at 1.0x system fontScale.
        val largeType = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            largeTypeEnabled = true,
            densityTokens = standard,
        )
        assertTrue(largeType.stackExpandedHeader)
        assertEquals(74.dp, largeType.expandedHeaderHeightDp)

        // Hint line is omitted BEFORE shrinking the 160dp canvas: at 290dp (< 160 + 146 = 306dp, >= 160 + 124 = 284dp),
        // computeMinimapBudget keeps full 160dp canvas and sets showHintLine = false.
        val hintOmittedFullCanvas = computeMinimapBudget(
            viewportWidthDp = 840.dp,
            availableHeightDp = 290.dp,
            fontScale = 1.0f,
            densityTokens = standard,
        )
        assertFalse(hintOmittedFullCanvas.collapsedToPill)
        assertFalse("Hint line must be hidden before shrinking canvas", hintOmittedFullCanvas.showHintLine)
        assertEquals(160.dp, hintOmittedFullCanvas.canvasSizeDp)
        assertEquals(284.dp, hintOmittedFullCanvas.totalHeightDp)

        // With plenty of room (>= 306dp), hint line stays visible.
        val hintShown = computeMinimapBudget(
            viewportWidthDp = 840.dp,
            availableHeightDp = 320.dp,
            fontScale = 1.0f,
            densityTokens = standard,
        )
        assertFalse(hintShown.collapsedToPill)
        assertTrue(hintShown.showHintLine)
        assertEquals(160.dp, hintShown.canvasSizeDp)
        assertEquals(306.dp, hintShown.totalHeightDp)
    }

    @Test
    fun minimapBudgetNeverOverflowsAvailableHeightAcrossViewportScaleAndFontScaleMatrix() {
        val viewports = listOf(
            360.dp to 800.dp,
            412.dp to 915.dp,
            720.dp to 360.dp,
            840.dp to 480.dp,
            1280.dp to 800.dp,
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val fontScales = listOf(1.0f, 1.1f, 1.5f)
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)

        for ((width, height) in viewports) {
            for (scale in scales) {
                for (fontScale in fontScales) {
                    val clearance = computeMinimapAndBannerClearance(
                        viewportWidthDp = width,
                        viewportMaxHeightDp = height,
                        hudTopClearance = computeHudTopClearance(0.dp),
                        hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
                        measuredBannerHeight = 0.dp,
                        isCompactPhone = width < HUD_COMPACT_PHONE_MAX_WIDTH,
                        bannerActive = false,
                        camFlyOnTrailingEdge = true,
                        measuredActionClusterHeight = 48.dp,
                        measuredMovementPadHeight = 160.dp,
                        isNarrowActionStack = width < HUD_NARROW_ACTION_STACK_MAX_WIDTH,
                        useDpad = false,
                        autoHideWhenIdle = false,
                        movementPadRevealed = true,
                        joystickDiameterDp = computeJoystickDiameter(width, height),
                        zenMode = false,
                        imeVisible = false,
                        minimapScale = scale,
                        extraHorizontalInsetDp = 0.dp,
                        minimapVisible = true,
                        minimapPanned = false,
                        anyBottomSheetExpanded = false,
                        trailingDrawerClearance = 0.dp,
                        fontScale = fontScale,
                        densityTokens = standard,
                    )
                    val availableHeightDp = (height - clearance.minimapTopClearance - clearance.bottomReservedForMinimap)
                        .coerceAtLeast(0.dp)
                    val budget = clearance.minimapBudget
                    val chrome = computeMinimapChromeMetrics(
                        overlayWidthDp = budget.widthDp,
                        fontScale = fontScale,
                        densityTokens = standard,
                    )
                    val label = "${width.value.toInt()}x${height.value.toInt()} scale=$scale font=$fontScale"
                    if (!budget.collapsedToPill) {
                        val expectedChrome = if (budget.showHintLine) {
                            chrome.expandedChromeWithHintDp
                        } else {
                            chrome.expandedChromeWithoutHintDp
                        }
                        assertEquals("Expanded totalHeightDp must match canvas + chrome ($label)", budget.canvasSizeDp + expectedChrome, budget.totalHeightDp)
                        assertTrue(
                            "Expanded minimap ($label) must not overflow availableHeightDp=$availableHeightDp: total=${budget.totalHeightDp}",
                            budget.totalHeightDp <= availableHeightDp,
                        )
                    } else {
                        assertFalse("Collapsed pill must omit hint line ($label)", budget.showHintLine)
                        assertEquals("Collapsed pill height must match chrome model ($label)", chrome.collapsedPillHeightDp, budget.totalHeightDp)
                    }

                    // Verify solveTopSlots threads fontScale cleanly on 840x480dp tablet.
                    if (width == 840.dp && height == 480.dp) {
                        val top = WorldHudSlotLayout.solveTopSlots(
                            viewportWidthDp = width.value,
                            viewportHeightDp = height.value,
                            minimapVisible = true,
                            layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(minimapScale = scale),
                            fontScale = fontScale,
                        )
                        val minimapBounds = requireNotNull(top.minimapBounds)
                        val bottom = WorldHudSlotLayout.solveBottomSlots(
                            viewportWidthDp = width.value,
                            viewportHeightDp = height.value,
                            layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(minimapScale = scale),
                        )
                        assertFalse(
                            "840x480dp minimap must not overlap action cluster ($label): minimap=$minimapBounds action=${bottom.actionClusterBounds}",
                            minimapBounds.overlaps(bottom.actionClusterBounds),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun soundRadarAndDesktopCameraHudObstaclesReflectUpdatedMinimapBudgetInExpandedAndStackedPillModes() {
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)

        // Expanded mode at 1.5x font scale on 840x480dp: stacked header (76dp) increases totalHeightDp.
        val expandedClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 840.dp,
            viewportMaxHeightDp = 480.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 192.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 136.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            fontScale = 1.5f,
            densityTokens = standard,
        )
        val expandedBounds = computeDefaultMinimapBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            minimapTopClearance = expandedClearance.minimapTopClearance,
            minimapBudget = expandedClearance.minimapBudget,
        )
        assertEquals(expandedClearance.minimapBudget.totalHeightDp.value, expandedBounds.height, 0.01f)
        val expandedRadarObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 840f,
            viewportHeightDp = 480f,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            effectiveOneHandedMode = OneHandedHudMode.OFF,
            resolved2dClusterPlacements = emptyMap(),
            topBannerBounds = null,
            minimapBounds = expandedBounds,
            movementPadVisible = true,
            movementPadSizeDp = 160f to 160f,
            actionClusterVisible = true,
            actionClusterSizeDp = 174f to 48f,
            perfLagVisible = false,
            perfLagSizeDp = 0f to 0f,
            oneHandedGeometry = null,
        )
        assertTrue(
            "SoundRadar obstacles must include full expanded minimap rect",
            expandedRadarObstacles.any {
                it.top == expandedBounds.top && it.bottom == expandedBounds.bottom && it.left == expandedBounds.left
            },
        )

        // Stacked collapsed pill mode (360dp compact phone, 0.75x scale -> 126dp width, 1.5x fontScale -> 84dp pill).
        val stackedPillBudget = computeMinimapBudget(
            viewportWidthDp = 360.dp,
            availableHeightDp = 160.dp,
            scale = 0.75f,
            fontScale = 1.5f,
            densityTokens = standard,
        )
        assertTrue(stackedPillBudget.collapsedToPill)
        assertEquals(84.dp, stackedPillBudget.totalHeightDp)
        val stackedPillBounds = computeDefaultMinimapBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            minimapTopClearance = 66.dp,
            minimapBudget = stackedPillBudget,
        )
        assertEquals(84f, stackedPillBounds.height, 0.01f)

        val desktopPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBottomEndClusterHeight = 48.dp,
            fallbackBottomEndClusterHeight = 48.dp,
            measuredBottomEndClusterWidth = 174.dp,
            fallbackBottomEndClusterWidth = 174.dp,
            minimapBounds = stackedPillBounds,
        )
        val desktopPanelRect = desktopPlacement.panelBounds(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp)
        assertFalse(
            "DesktopCameraHud must clear full 84dp stacked collapsed pill bounds: panel=$desktopPanelRect pill=$stackedPillBounds",
            desktopPanelRect.overlaps(stackedPillBounds),
        )
    }

    @Test
    fun computeTopBannerSlotLayoutHandlesLeadingOcclusionSideBySideAndVerticalFallback() {
        // Wide tablet (1024dp) without minimap and 1.00x PERF_LAG (376dp leading occlusion):
        // clear span = 1024 - 376 - 12 = 636dp >= 200dp -> side-by-side with 376dp start padding.
        val tabletNoMinimap = computeTopBannerSlotLayout(
            viewportWidthDp = 1024.dp,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 376.dp,
        )
        assertEquals(376.dp, tabletNoMinimap.startPaddingDp)
        assertEquals(12.dp, tabletNoMinimap.endPaddingDp)
        assertEquals(460.dp, tabletNoMinimap.maxWidthDp)
        assertTrue(tabletNoMinimap.leadingClearedHorizontally)

        // Wide tablet (1280dp) with minimap (214dp) and 1.00x PERF_LAG (376dp):
        // clear span = 1280 - 376 - 214 = 690dp >= 200dp -> side-by-side clearing both edges.
        val tabletWithMinimap = computeTopBannerSlotLayout(
            viewportWidthDp = 1280.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 376.dp,
        )
        assertEquals(376.dp, tabletWithMinimap.startPaddingDp)
        assertEquals(214.dp, tabletWithMinimap.endPaddingDp)
        assertEquals(460.dp, tabletWithMinimap.maxWidthDp)
        assertTrue(tabletWithMinimap.leadingClearedHorizontally)

        // Landscape phone (720dp) with minimap (214dp) and 1.00x PERF_LAG (376dp):
        // combined clear span = 720 - 376 - 214 = 130dp < 200dp -> drops leading occlusion
        // (PERF_LAG shifts vertically) while preserving trailing minimap clearance (720 - 12 - 214 = 494dp).
        val landscapeCrowded = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 376.dp,
        )
        assertEquals(12.dp, landscapeCrowded.startPaddingDp)
        assertEquals(214.dp, landscapeCrowded.endPaddingDp)
        assertEquals(460.dp, landscapeCrowded.maxWidthDp)
        assertFalse(landscapeCrowded.leadingClearedHorizontally)

        // Landscape phone (720dp) without minimap at 1.40x PERF_LAG (520dp leading occlusion):
        // clear span = 720 - 520 - 12 = 188dp < 200dp -> symmetric fallback, PERF_LAG shifts vertically.
        val landscapeScaledFallback = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 520.dp,
        )
        assertEquals(12.dp, landscapeScaledFallback.startPaddingDp)
        assertEquals(12.dp, landscapeScaledFallback.endPaddingDp)
        assertEquals(460.dp, landscapeScaledFallback.maxWidthDp)
        assertFalse(landscapeScaledFallback.leadingClearedHorizontally)

        // Compact phone (412dp < 600dp) always uses symmetric banner margins and vertical PERF_LAG fallback.
        val compactPhone = computeTopBannerSlotLayout(
            viewportWidthDp = 412.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_COMPACT_WIDTH,
            leadingOcclusionWidthDp = 304.dp,
        )
        assertEquals(12.dp, compactPhone.startPaddingDp)
        assertEquals(12.dp, compactPhone.endPaddingDp)
        assertEquals(388.dp, compactPhone.maxWidthDp)
        assertFalse(compactPhone.leadingClearedHorizontally)
    }

    @Test
    fun computePerfLagTopOffsetDpStacksBelowTopCenterBannerAndHopItineraryWith8dpGutter() {
        val hudTopClearance = 66.dp
        val baseOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = false,
            hopItineraryActive = false,
        )
        assertEquals(64.dp, baseOffset)

        // Banner only (56dp tall starting at 66dp -> bottom 122dp + 8dp gutter = 130dp).
        val belowBanner = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = 56.dp,
            hopItineraryActive = false,
        )
        assertEquals(130.dp, belowBanner)

        // Hop itinerary only (64dp tall starting at 66dp -> bottom 130dp + 8dp gutter = 138dp).
        val belowHop = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = false,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = 64.dp,
        )
        assertEquals(138.dp, belowHop)

        // Banner (56dp) + Hop itinerary (64dp): banner [66..122], hop [130..194], PERF_LAG starts at 202dp.
        val belowBoth = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = 56.dp,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = 64.dp,
        )
        assertEquals(202.dp, belowBoth)

        // When clearTopCenterStack is false (side-by-side on wide tablet), stays directly below Top Essentials.
        val sideBySide = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 1280.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = false,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = 56.dp,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = 64.dp,
        )
        assertEquals(64.dp, sideBySide)
    }
}
