package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundRadarObstacleLaneLayoutTest {

    @Test
    fun resolveSoundRadarOverlaySuppressedEvaluatesEverySuppressionModeIndividually() {
        assertFalse(
            "Active 3D viewport with no overlays must not suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = false,
                anyOverlayOpen = false,
            ),
        )
        assertTrue(
            "zenMode must suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = true,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = false,
                anyOverlayOpen = false,
            ),
        )
        assertTrue(
            "capturing360 must suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = true,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = false,
                anyOverlayOpen = false,
            ),
        )
        assertTrue(
            "dockedViewportHostActive must suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = true,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = false,
                anyOverlayOpen = false,
            ),
        )
        assertFalse(
            "hud2dEditLayoutMode must render live sound radar preview instead of suppressing it",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = true,
                showArPassthroughHud = false,
                imeVisible = false,
                anyOverlayOpen = false,
            ),
        )
        assertTrue(
            "showArPassthroughHud must suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = true,
                imeVisible = false,
                anyOverlayOpen = false,
            ),
        )
        assertTrue(
            "imeVisible must suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = true,
                anyOverlayOpen = false,
            ),
        )
        assertTrue(
            "anyOverlayOpen must suppress radar",
            resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = false,
                anyOverlayOpen = true,
            ),
        )
    }

    @Test
    fun placedEdgePillsHaveZeroOverlapWithActiveHudObstaclesAcrossLandscapeAndTabletViewports() {
        data class ViewportScenario(
            val label: String,
            val widthDp: Float,
            val heightDp: Float,
            val desktopCameraHudVisible: Boolean,
            val topBannerActive: Boolean,
            val macroStripActive: Boolean,
        )

        val scenarios = listOf(
            ViewportScenario("800x360dp phone", 800f, 360f, desktopCameraHudVisible = false, topBannerActive = true, macroStripActive = false),
            ViewportScenario("844x390dp phone", 844f, 390f, desktopCameraHudVisible = false, topBannerActive = true, macroStripActive = true),
            ViewportScenario("1280x800dp tablet", 1280f, 800f, desktopCameraHudVisible = true, topBannerActive = true, macroStripActive = true),
        )

        for (scenario in scenarios) {
            val hudTopClearance = HUD_MIN_TOP_BAR_HEIGHT.value + 8f
            val stackedBottomClearance = HUD_MIN_BOTTOM_BAR_HEIGHT.value + 12f
            val padStart = 8f
            val padEnd = 8f
            val overlayW = scenario.widthDp - padStart - padEnd
            val overlayH = scenario.heightDp - hudTopClearance - stackedBottomClearance
            val isTablet = isTabletHudViewport(scenario.widthDp.dp, scenario.heightDp.dp)
            val joystick = computeJoystickDiameter(scenario.widthDp.dp, scenario.heightDp.dp)
            val (padW, padH) = computeMovementPadFallbackSizeDp(
                isNarrowToolbar = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = joystick,
                isTabletViewport = isTablet,
            )
            val actionW = computeActionClusterFallbackWidthDp(
                compactActionRows = false,
                isSeated = false,
                isGroundSitting = false,
                isFlying = true,
                hasWornHud = false,
                hudAdjustActive = false,
            )
            val actionH = computeActionClusterFallbackHeightDp(
                compactActionRows = false,
                isSeated = false,
                isGroundSitting = false,
                isFlying = true,
                hasWornHud = false,
                hudAdjustActive = false,
            )
            val chatBarWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = scenario.widthDp.dp,
                viewportHeightDp = scenario.heightDp.dp,
            )
            val inlineBottomRow = canPlaceBottomClustersInlineWithChatBar(
                viewportWidthDp = scenario.widthDp.dp,
                viewportHeightDp = scenario.heightDp.dp,
                chatBarVisible = true,
                chatBarWidthDp = chatBarWidth,
                leftClusterWidthDp = padW,
                rightClusterWidthDp = actionW,
                startEdgePaddingDp = 12.dp,
                endEdgePaddingDp = 12.dp,
            )
            val hudBottomClearance = if (inlineBottomRow) {
                HUD_HIDDEN_BOTTOM_CLEARANCE.value
            } else {
                stackedBottomClearance
            }
            val minimapClearance = computeMinimapAndBannerClearance(
                viewportWidthDp = scenario.widthDp.dp,
                viewportMaxHeightDp = scenario.heightDp.dp,
                hudTopClearance = hudTopClearance.dp,
                hudBottomClearance = hudBottomClearance.dp,
                measuredBannerHeight = 0.dp,
                isCompactPhone = false,
                bannerActive = scenario.topBannerActive,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = actionH,
                measuredMovementPadHeight = padH,
                isNarrowActionStack = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = joystick,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                desktopCameraHudVisible = scenario.desktopCameraHudVisible,
            )
            val topBannerBounds = if (scenario.topBannerActive) {
                computeTopBannerBounds(
                    viewportWidthDp = scenario.widthDp.dp,
                    hudTopClearance = hudTopClearance.dp,
                    topBannerLayout = minimapClearance.topBannerLayout,
                )
            } else {
                null
            }
            val minimapBounds = computeDefaultMinimapBounds(
                viewportWidthDp = scenario.widthDp.dp,
                viewportHeightDp = scenario.heightDp.dp,
                minimapTopClearance = minimapClearance.minimapTopClearance,
                minimapBudget = minimapClearance.minimapBudget,
            )
            val macroStripBounds = if (scenario.macroStripActive) {
                computeHudMacroStripBounds(
                    viewportWidthDp = scenario.widthDp.dp,
                    viewportHeightDp = scenario.heightDp.dp,
                    bottomPaddingDp = stackedBottomClearance.dp + 8.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                )
            } else {
                null
            }
            val desktopObstacles = if (scenario.desktopCameraHudVisible) {
                val placement = computeDesktopCameraHudPlacement(
                    viewportWidthDp = scenario.widthDp.dp,
                    viewportHeightDp = scenario.heightDp.dp,
                    hudTopClearance = hudTopClearance.dp,
                    hudBottomClearance = hudBottomClearance.dp,
                    extraHorizontalInsetDp = 0.dp,
                    extraBottomInsetDp = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    bottomEndClusterVisible = true,
                    measuredBottomEndClusterHeight = actionH,
                    fallbackBottomEndClusterHeight = actionH,
                    measuredBottomEndClusterWidth = actionW,
                    fallbackBottomEndClusterWidth = actionW,
                    minimapBounds = minimapBounds,
                    topBannerBounds = topBannerBounds,
                )
                computeDesktopCameraHudObstacleRects(
                    viewportWidthDp = scenario.widthDp.dp,
                    viewportHeightDp = scenario.heightDp.dp,
                    placement = placement,
                    desktopCameraHudVisible = true,
                )
            } else {
                emptyList()
            }

            val obstacles = collectSoundRadarHudObstacles(
                viewportWidthDp = scenario.widthDp,
                viewportHeightDp = scenario.heightDp,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                topBannerBounds = topBannerBounds,
                minimapBounds = minimapBounds,
                movementPadVisible = true,
                movementPadSizeDp = padW.value to padH.value,
                actionClusterVisible = true,
                actionClusterSizeDp = actionW.value to actionH.value,
                macroStripBounds = macroStripBounds,
                desktopCameraHudObstacles = desktopObstacles,
                minimapTopClearanceDp = minimapClearance.minimapTopClearance.value,
                hudBottomClearanceDp = hudBottomClearance,
            )
            assertTrue("${scenario.label} must collect active HUD obstacles", obstacles.isNotEmpty())

            val layout = computeSoundRadarObstacleAwareLayout(
                overlayWidthDp = overlayW,
                overlayHeightDp = overlayH,
                overlayOriginXdp = padStart,
                overlayOriginYdp = hudTopClearance,
                showRadarRing = true,
                obstacleRects = obstacles,
            )

            val leftRequests = listOf(
                SoundRadarPillLayoutRequest(0, minOf(188f, layout.leftEdgeMaxPillWidthDp), 44f, overlayH * 0.30f),
                SoundRadarPillLayoutRequest(1, minOf(172f, layout.leftEdgeMaxPillWidthDp), 44f, overlayH * 0.55f),
                SoundRadarPillLayoutRequest(2, minOf(164f, layout.leftEdgeMaxPillWidthDp), 44f, overlayH * 0.80f),
            )
            val rightRequests = listOf(
                SoundRadarPillLayoutRequest(0, minOf(188f, layout.rightEdgeMaxPillWidthDp), 44f, overlayH * 0.30f),
                SoundRadarPillLayoutRequest(1, minOf(172f, layout.rightEdgeMaxPillWidthDp), 44f, overlayH * 0.55f),
                SoundRadarPillLayoutRequest(2, minOf(164f, layout.rightEdgeMaxPillWidthDp), 44f, overlayH * 0.80f),
            )

            val placedLeft = placeSoundRadarEdgePills(
                requests = leftRequests,
                safeIntervals = layout.leftEdgeSafeIntervals,
                isLeft = true,
                overlayWidthDp = overlayW,
            )
            val placedRight = placeSoundRadarEdgePills(
                requests = rightRequests,
                safeIntervals = layout.rightEdgeSafeIntervals,
                isLeft = false,
                overlayWidthDp = overlayW,
            )

            // On all three viewports, at least one left-edge pill fits above the Movement Pad.
            assertTrue("${scenario.label} should place at least one left-edge pill", placedLeft.isNotEmpty())

            val ringViewport = layout.ringBoundsLocal?.let { ring ->
                HudRect(
                    left = ring.left + padStart,
                    top = ring.top + hudTopClearance,
                    right = ring.right + padStart,
                    bottom = ring.bottom + hudTopClearance,
                )
            }

            fun assertNoCollisions(placed: List<SoundRadarPlacedPill>, edgeLabel: String) {
                for (i in placed.indices) {
                    val pillViewport = HudRect(
                        left = placed[i].boundsLocal.left + padStart,
                        top = placed[i].boundsLocal.top + hudTopClearance,
                        right = placed[i].boundsLocal.right + padStart,
                        bottom = placed[i].boundsLocal.bottom + hudTopClearance,
                    )
                    for (obs in obstacles) {
                        assertFalse(
                            "${scenario.label} $edgeLabel pill ${placed[i].index} ($pillViewport) overlapped obstacle $obs",
                            pillViewport.overlaps(obs),
                        )
                    }
                    if (ringViewport != null) {
                        assertFalse(
                            "${scenario.label} $edgeLabel pill ${placed[i].index} ($pillViewport) overlapped center ring $ringViewport",
                            pillViewport.overlaps(ringViewport),
                        )
                    }
                    for (j in i + 1 until placed.size) {
                        assertFalse(
                            "${scenario.label} $edgeLabel pills ${placed[i].index} and ${placed[j].index} overlapped",
                            placed[i].boundsLocal.overlaps(placed[j].boundsLocal),
                        )
                    }
                }
            }

            assertNoCollisions(placedLeft, "left")
            assertNoCollisions(placedRight, "right")
        }
    }

    @Test
    fun custom2dClusterPlacementAndOneHandedUtilityRailAreRespectedAsObstacles() {
        val customPlacement = WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
            clusterId = Hud2dClusterId.MINIMAP,
            bounds = HudRect(left = 12f, top = 80f, right = 180f, bottom = 220f),
            snappedPosition = Hud2dClusterPosition(0f, 0.2f),
            isCustom = true,
        )
        val customObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 844f,
            viewportHeightDp = 390f,
            resolved2dClusterPlacements = mapOf(Hud2dClusterId.MINIMAP to customPlacement),
            movementPadVisible = true,
            movementPadSizeDp = 120f to 110f,
            hudBottomClearanceDp = 72f,
        )
        assertTrue("Custom cluster placement must be included", customObstacles.contains(customPlacement.bounds))

        val layout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = 828f,
            overlayHeightDp = 250f,
            overlayOriginXdp = 8f,
            overlayOriginYdp = 66f,
            showRadarRing = true,
            obstacleRects = customObstacles,
        )
        val placed = placeSoundRadarEdgePills(
            requests = listOf(SoundRadarPillLayoutRequest(0, 160f, 42f, 80f)),
            safeIntervals = layout.leftEdgeSafeIntervals,
            isLeft = true,
            overlayWidthDp = 828f,
        )
        for (p in placed) {
            val viewportRect = HudRect(
                left = p.boundsLocal.left + 8f,
                top = p.boundsLocal.top + 66f,
                right = p.boundsLocal.right + 8f,
                bottom = p.boundsLocal.bottom + 66f,
            )
            assertFalse("Placed pill must clear custom-placed minimap", viewportRect.overlaps(customPlacement.bounds))
        }

        val oneHanded = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            layoutSettings = HudOverlayLayoutSettings(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
        )
        assertNotNull("One-handed geometry must resolve on compact portrait phone", oneHanded)
        val oneHandedObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            movementPadVisible = true,
            actionClusterVisible = true,
            oneHandedGeometry = oneHanded,
        )
        assertTrue(
            "One-Handed Utility Rail bounds must be collected as an obstacle",
            oneHandedObstacles.contains(oneHanded!!.utilityRailBounds),
        )
    }

    @Test
    fun pillWidthCapsToUnobstructedSpaceBetweenEdgeAndCenterRing() {
        val layout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = 540f,
            overlayHeightDp = 240f,
            overlayOriginXdp = 8f,
            overlayOriginYdp = 66f,
            showRadarRing = true,
            obstacleRects = emptyList(),
        )
        val ring = layout.ringBoundsLocal
        assertNotNull(ring)
        val expectedSpaceToRing = ring!!.left - SOUND_RADAR_PILL_EDGE_MARGIN_DP - SOUND_RADAR_PILL_RING_CLEARANCE_DP
        assertTrue("Expected unobstructed space to be below 228dp cap", expectedSpaceToRing < SOUND_RADAR_PILL_MAX_WIDTH_DP)
        assertEquals(expectedSpaceToRing, layout.leftEdgeMaxPillWidthDp, 0.5f)
        assertEquals(expectedSpaceToRing, layout.rightEdgeMaxPillWidthDp, 0.5f)

        // When viewport is too narrow to meet the minimum readable pill width threshold, no pills fit.
        val tinyLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = 200f,
            overlayHeightDp = 160f,
            overlayOriginXdp = 8f,
            overlayOriginYdp = 66f,
            showRadarRing = true,
            obstacleRects = emptyList(),
        )
        assertEquals(0f, tinyLayout.leftEdgeMaxPillWidthDp, 0.01f)
        assertTrue(tinyLayout.leftEdgeSafeIntervals.isEmpty())
    }

    @Test
    fun overflowPillsAreDroppedInPriorityOrderWhenVerticalSpaceRunsOut() {
        // Only a single 104dp vertical slot is unobstructed (fits 2 x 44dp pills + 8dp gap = 96dp, not 3).
        val safeIntervals = listOf(SoundRadarVerticalInterval(topDp = 10f, bottomDp = 114f))
        val requests = listOf(
            SoundRadarPillLayoutRequest(index = 0, widthDp = 180f, heightDp = 44f, desiredCenterYDp = 40f),
            SoundRadarPillLayoutRequest(index = 1, widthDp = 180f, heightDp = 44f, desiredCenterYDp = 60f),
            SoundRadarPillLayoutRequest(index = 2, widthDp = 180f, heightDp = 44f, desiredCenterYDp = 80f),
        )
        val placed = placeSoundRadarEdgePills(
            requests = requests,
            safeIntervals = safeIntervals,
            isLeft = true,
            overlayWidthDp = 780f,
        )
        assertEquals("Only the two highest-priority pills should fit", 2, placed.size)
        assertEquals(listOf(0, 1), placed.map { it.index })
        assertFalse("Placed pills must not overlap", placed[0].boundsLocal.overlaps(placed[1].boundsLocal))
        for (p in placed) {
            assertTrue("Placed pill must stay inside safe interval top", p.boundsLocal.top >= 10f)
            assertTrue("Placed pill must stay inside safe interval bottom", p.boundsLocal.bottom <= 114f)
        }
    }

    @Test
    fun soundRadarDiameterAndObstacleAwareLayoutRespectScaleFactor() {
        val baseDiameter = computeSoundRadarDiameterDp(
            availableWidth = 800.dp,
            availableHeight = 420.dp,
            scale = 1f,
        )
        val compactDiameter = computeSoundRadarDiameterDp(
            availableWidth = 800.dp,
            availableHeight = 420.dp,
            scale = 0.75f,
        )
        val enlargedDiameter = computeSoundRadarDiameterDp(
            availableWidth = 800.dp,
            availableHeight = 420.dp,
            scale = 1.35f,
        )
        assertTrue("Scaled-down ring ($compactDiameter) must be smaller than default ($baseDiameter)", compactDiameter < baseDiameter)
        assertTrue("Scaled-up ring ($enlargedDiameter) must be larger than default ($baseDiameter)", enlargedDiameter > baseDiameter)

        val defaultLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = 800f,
            overlayHeightDp = 420f,
            overlayOriginXdp = 8f,
            overlayOriginYdp = 66f,
            showRadarRing = true,
            obstacleRects = emptyList(),
            scale = 1f,
        )
        val scaledUpLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = 800f,
            overlayHeightDp = 420f,
            overlayOriginXdp = 8f,
            overlayOriginYdp = 66f,
            showRadarRing = true,
            obstacleRects = emptyList(),
            scale = 1.25f,
        )
        assertNotNull(defaultLayout.ringBoundsLocal)
        assertNotNull(scaledUpLayout.ringBoundsLocal)
        assertTrue(
            "Scaled-up ring bounds must be larger than default",
            scaledUpLayout.ringBoundsLocal!!.width > defaultLayout.ringBoundsLocal!!.width,
        )
    }

    @Test
    fun preMeasurementSoundRadarAndDesktopCameraObstaclesMatchComponentScaledActionWidthAcrossScales() {
        data class ScaleViewport(
            val label: String,
            val widthDp: Float,
            val heightDp: Float,
            val compactRows: Boolean,
            val desktopCameraHudVisible: Boolean,
        )

        val viewports = listOf(
            ScaleViewport("360x800dp compact phone", 360f, 800f, compactRows = true, desktopCameraHudVisible = false),
            ScaleViewport("800x360dp landscape phone", 800f, 360f, compactRows = false, desktopCameraHudVisible = false),
            ScaleViewport("844x390dp landscape phone", 844f, 390f, compactRows = false, desktopCameraHudVisible = false),
            ScaleViewport("1280x800dp tablet", 1280f, 800f, compactRows = false, desktopCameraHudVisible = true),
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)

        for (viewport in viewports) {
            for (scale in scales) {
                val label = "${viewport.label} scale=$scale"
                val hudTopClearance = HUD_MIN_TOP_BAR_HEIGHT.value + 8f
                val stackedBottomClearance = HUD_MIN_BOTTOM_BAR_HEIGHT.value + 12f
                val isTablet = isTabletHudViewport(viewport.widthDp.dp, viewport.heightDp.dp)
                val joystick = computeJoystickDiameter(viewport.widthDp.dp, viewport.heightDp.dp)
                val (padW, padH) = computeMovementPadFallbackSizeDp(
                    isNarrowToolbar = viewport.compactRows,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameterDp = joystick,
                    isTabletViewport = isTablet,
                )
                val expectedActionW = computeActionClusterFallbackWidthDp(
                    compactActionRows = viewport.compactRows,
                    isSeated = false,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionClusterScale = scale,
                )
                val expectedActionH = computeActionClusterFallbackHeightDp(
                    compactActionRows = viewport.compactRows,
                    isSeated = false,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionClusterScale = scale,
                )
                val chatBarWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = viewport.widthDp.dp,
                    viewportHeightDp = viewport.heightDp.dp,
                )
                val inlineBottomRow = canPlaceBottomClustersInlineWithChatBar(
                    viewportWidthDp = viewport.widthDp.dp,
                    viewportHeightDp = viewport.heightDp.dp,
                    chatBarVisible = true,
                    chatBarWidthDp = chatBarWidth,
                    leftClusterWidthDp = padW,
                    rightClusterWidthDp = expectedActionW,
                    startEdgePaddingDp = 12.dp,
                    endEdgePaddingDp = 12.dp,
                )
                val hudBottomClearance = if (inlineBottomRow) {
                    HUD_HIDDEN_BOTTOM_CLEARANCE.value
                } else {
                    stackedBottomClearance
                }
                val expectedActionRect = WorldHudSlotLayout.computeDefaultClusterBounds(
                    clusterId = Hud2dClusterId.ACTION_CLUSTER,
                    viewportWidthDp = viewport.widthDp,
                    viewportHeightDp = viewport.heightDp,
                    clusterWidthDp = expectedActionW.value,
                    clusterHeightDp = expectedActionH.value,
                    thumbstickPlacement = ThumbstickPlacement.LEFT,
                    hudBottomClearanceDp = hudBottomClearance,
                )
                assertEquals(
                    "ACTION_CLUSTER obstacle rect width must match component-scaled width ($label)",
                    expectedActionW.value,
                    expectedActionRect.width,
                    0.01f,
                )
                val desktopObstacles = if (viewport.desktopCameraHudVisible) {
                    val placement = computeDesktopCameraHudPlacement(
                        viewportWidthDp = viewport.widthDp.dp,
                        viewportHeightDp = viewport.heightDp.dp,
                        hudTopClearance = hudTopClearance.dp,
                        hudBottomClearance = hudBottomClearance.dp,
                        extraHorizontalInsetDp = 0.dp,
                        extraBottomInsetDp = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        bottomEndClusterVisible = true,
                        measuredBottomEndClusterHeight = 0.dp,
                        fallbackBottomEndClusterHeight = expectedActionH,
                        measuredBottomEndClusterWidth = 0.dp,
                        fallbackBottomEndClusterWidth = expectedActionW,
                    )
                    val panelBounds = placement.panelBounds(viewport.widthDp.dp, viewport.heightDp.dp)
                    assertFalse(
                        "DesktopCameraHud panel must not overlap scaled ACTION_CLUSTER ($label)",
                        panelBounds.overlaps(expectedActionRect),
                    )
                    computeDesktopCameraHudObstacleRects(
                        viewportWidthDp = viewport.widthDp.dp,
                        viewportHeightDp = viewport.heightDp.dp,
                        placement = placement,
                        desktopCameraHudVisible = true,
                    )
                } else {
                    emptyList()
                }
                val obstacles = collectSoundRadarHudObstacles(
                    viewportWidthDp = viewport.widthDp,
                    viewportHeightDp = viewport.heightDp,
                    thumbstickPlacement = ThumbstickPlacement.LEFT,
                    movementPadVisible = true,
                    movementPadSizeDp = padW.value to padH.value,
                    actionClusterVisible = true,
                    actionClusterSizeDp = expectedActionW.value to expectedActionH.value,
                    desktopCameraHudObstacles = desktopObstacles,
                    hudBottomClearanceDp = hudBottomClearance,
                )
                assertTrue(
                    "SoundRadar obstacles must contain exact component-scaled ACTION_CLUSTER rect ($label)",
                    obstacles.contains(expectedActionRect),
                )
                val overlayW = viewport.widthDp - 16f
                val overlayH = viewport.heightDp - hudTopClearance - stackedBottomClearance
                val layout = computeSoundRadarObstacleAwareLayout(
                    overlayWidthDp = overlayW,
                    overlayHeightDp = overlayH,
                    overlayOriginXdp = 8f,
                    overlayOriginYdp = hudTopClearance,
                    showRadarRing = true,
                    obstacleRects = obstacles,
                )
                val requests = listOf(
                    SoundRadarPillLayoutRequest(index = 0, widthDp = 120f, heightDp = 44f, desiredCenterYDp = overlayH * 0.25f),
                    SoundRadarPillLayoutRequest(index = 1, widthDp = 120f, heightDp = 44f, desiredCenterYDp = overlayH * 0.75f),
                )
                val rightPlaced = placeSoundRadarEdgePills(
                    requests = requests,
                    safeIntervals = layout.rightEdgeSafeIntervals,
                    isLeft = false,
                    overlayWidthDp = overlayW,
                )
                for (pill in rightPlaced) {
                    val globalRect = HudRect(
                        left = pill.boundsLocal.left + 8f,
                        top = pill.boundsLocal.top + hudTopClearance,
                        right = pill.boundsLocal.right + 8f,
                        bottom = pill.boundsLocal.bottom + hudTopClearance,
                    )
                    assertFalse(
                        "Placed edge pill must not overlap component-scaled ACTION_CLUSTER ($label)",
                        globalRect.overlaps(expectedActionRect),
                    )
                }
            }
        }
    }

    @Test
    fun hingeObstacleRectAvoidsVerticalBookAndHorizontalTabletopHinges() {
        val flatObstacle = resolveSoundRadarHingeObstacleRect(
            posture = WindowPostureState.FLAT,
            viewportWidthDp = 720f,
            viewportHeightDp = 900f,
            density = 1f,
        )
        assertEquals("FLAT posture should not emit a hinge obstacle", null, flatObstacle)

        // BOOK posture with zero-width soft fold still produces a non-empty hinge obstacle via min hinge gap
        val bookSoftFold = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 360, top = 0, right = 360, bottom = 900),
            isSeparating = true,
        )
        val bookObstacle = resolveSoundRadarHingeObstacleRect(
            posture = bookSoftFold,
            viewportWidthDp = 720f,
            viewportHeightDp = 900f,
            density = 1f,
        )
        assertTrue("BOOK posture must produce a positive-width hinge obstacle", bookObstacle != null && bookObstacle.width > 0f && bookObstacle.height == 900f)

        val bookObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 720f,
            viewportHeightDp = 900f,
            hingeObstacleBounds = bookObstacle,
        )
        assertTrue("collectSoundRadarHudObstacles must include hingeObstacleBounds", bookObstacles.contains(bookObstacle))

        // TABLETOP posture produces a horizontal hinge obstacle spanning the viewport width
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        val tabletopObstacle = resolveSoundRadarHingeObstacleRect(
            posture = tabletopPosture,
            viewportWidthDp = 720f,
            viewportHeightDp = 900f,
            density = 1f,
        )
        assertTrue(
            "TABLETOP posture must produce a horizontal hinge obstacle",
            tabletopObstacle != null && tabletopObstacle.top <= 440f && tabletopObstacle.bottom >= 460f && tabletopObstacle.width == 720f,
        )
    }

    @Test
    fun defaultSlotHopItineraryObstaclePreventsRingOverlapOnLandscapeAndPortraitViewports() {
        data class ViewportCase(
            val label: String,
            val widthDp: Float,
            val heightDp: Float,
            val hopSizeDp: Pair<Float, Float>,
        )

        val cases = listOf(
            ViewportCase("844x390dp landscape measured", 844f, 390f, 320f to 48f),
            ViewportCase("411x891dp portrait measured", 411f, 891f, 300f to 52f),
            ViewportCase("411x891dp portrait frame-0 fallback", 411f, 891f, 0f to 0f),
        )

        for (case in cases) {
            val hudTopClearance = HUD_MIN_TOP_BAR_HEIGHT.value + 8f
            val stackedBottomClearance = HUD_MIN_BOTTOM_BAR_HEIGHT.value + 12f
            val isCompactPhone = case.widthDp < 600f
            val minimapClearance = computeMinimapAndBannerClearance(
                viewportWidthDp = case.widthDp.dp,
                viewportMaxHeightDp = case.heightDp.dp,
                hudTopClearance = hudTopClearance.dp,
                hudBottomClearance = stackedBottomClearance.dp,
                measuredBannerHeight = 0.dp,
                isCompactPhone = isCompactPhone,
                bannerActive = false,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 120.dp,
                measuredMovementPadHeight = 120.dp,
                isNarrowActionStack = isCompactPhone,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = computeJoystickDiameter(case.widthDp.dp, case.heightDp.dp),
                zenMode = false,
                imeVisible = false,
                minimapScale = 1f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                hopItineraryInDefaultSlot = true,
                measuredHopItineraryHeight = case.hopSizeDp.second.dp,
            )
            val expectedHopW = case.hopSizeDp.first.takeIf { it > 0f }
                ?: minimapClearance.topBannerLayout.maxWidthDp.value
            val expectedHopH = case.hopSizeDp.second.takeIf { it > 0f }
                ?: HUD_MIN_TOP_BANNER_HEIGHT.value
            val expectedHopRect = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                viewportWidthDp = case.widthDp,
                viewportHeightDp = case.heightDp,
                clusterWidthDp = expectedHopW,
                clusterHeightDp = expectedHopH,
                hudTopClearanceDp = hudTopClearance,
                activeTopBanner = false,
                measuredBannerHeightDp = 0f,
                topBannerLayout = minimapClearance.topBannerLayout,
            )

            val obstacles = collectSoundRadarHudObstacles(
                viewportWidthDp = case.widthDp,
                viewportHeightDp = case.heightDp,
                hopItineraryVisible = true,
                hopItinerarySizeDp = case.hopSizeDp,
                hudTopClearanceDp = hudTopClearance,
                activeTopBanner = false,
                measuredBannerHeightDp = 0f,
                topBannerLayout = minimapClearance.topBannerLayout,
            )
            assertTrue("${case.label} must include default-slot HOP_ITINERARY obstacle", obstacles.contains(expectedHopRect))

            val padStart = 8f
            val overlayW = case.widthDp - 16f
            val overlayH = case.heightDp - hudTopClearance - stackedBottomClearance
            val layout = computeSoundRadarObstacleAwareLayout(
                overlayWidthDp = overlayW,
                overlayHeightDp = overlayH,
                overlayOriginXdp = padStart,
                overlayOriginYdp = hudTopClearance,
                showRadarRing = true,
                obstacleRects = obstacles,
            )
            assertTrue("${case.label} must apply positive ringTopInsetDp for HOP_ITINERARY", layout.ringTopInsetDp > 0f)
            val ring = layout.ringBoundsLocal
            assertNotNull("${case.label} must produce a radar ring", ring)
            val ringViewport = HudRect(
                left = ring!!.left + padStart,
                top = ring.top + hudTopClearance,
                right = ring.right + padStart,
                bottom = ring.bottom + hudTopClearance,
            )
            assertFalse(
                "${case.label} radar ring ($ringViewport) must not overlap HOP_ITINERARY ($expectedHopRect)",
                ringViewport.overlaps(expectedHopRect),
            )
        }
    }

    @Test
    fun inlineSubViewObstacleShrinksRadarRingOnTabletAndLiftedPortraitPhone() {
        data class InlineCase(
            val label: String,
            val widthDp: Float,
            val heightDp: Float,
            val hudTopClearance: Float,
            val stackedBottomClearance: Float,
            val inlineRect: HudRect,
        )

        val cases = listOf(
            InlineCase(
                label = "1280x800dp tablet bottom-center inline strip",
                widthDp = 1280f,
                heightDp = 800f,
                hudTopClearance = 66f,
                stackedBottomClearance = 74f,
                inlineRect = HudRect(left = 440f, top = 662f, right = 840f, bottom = 718f),
            ),
            InlineCase(
                label = "411x891dp portrait phone lifted inline strip above Movement Pad",
                widthDp = 411f,
                heightDp = 891f,
                hudTopClearance = 66f,
                stackedBottomClearance = 78f,
                // Sits well above overlayBottom - 8dp (813 - 8 = 805dp) to exercise lifted bottom-center inset handling.
                inlineRect = HudRect(left = 24f, top = 601f, right = 387f, bottom = 657f),
            ),
        )

        for (case in cases) {
            val obstacles = collectSoundRadarHudObstacles(
                viewportWidthDp = case.widthDp,
                viewportHeightDp = case.heightDp,
                inlineSubViewBounds = case.inlineRect,
            )
            assertTrue("${case.label} must include inlineSubViewBounds", obstacles.contains(case.inlineRect))

            val padStart = 8f
            val overlayW = case.widthDp - 16f
            val overlayH = case.heightDp - case.hudTopClearance - case.stackedBottomClearance
            val layout = computeSoundRadarObstacleAwareLayout(
                overlayWidthDp = overlayW,
                overlayHeightDp = overlayH,
                overlayOriginXdp = padStart,
                overlayOriginYdp = case.hudTopClearance,
                showRadarRing = true,
                obstacleRects = obstacles,
            )
            assertTrue("${case.label} must apply positive ringBottomInsetDp", layout.ringBottomInsetDp > 0f)
            val ring = layout.ringBoundsLocal
            assertNotNull("${case.label} must produce a radar ring", ring)
            val ringViewport = HudRect(
                left = ring!!.left + padStart,
                top = ring.top + case.hudTopClearance,
                right = ring.right + padStart,
                bottom = ring.bottom + case.hudTopClearance,
            )
            assertFalse(
                "${case.label} radar ring ($ringViewport) must not overlap inlineSubViewBounds (${case.inlineRect})",
                ringViewport.overlaps(case.inlineRect),
            )
        }
    }

    @Test
    fun defaultSlotVoiceCaptionsProtectedWhenFrameZeroOrDraggedAndClipsCleanlyWhenUnoffset() {
        val widthDp = 411f
        val heightDp = 891f
        val hudTopClearance = 66f
        val baseBottomClearance = 74f
        val padStart = 8f
        val overlayW = widthDp - 16f
        val captionsBottomLayout = VoiceCaptionsBottomLayout(
            bottomPaddingDp = baseBottomClearance.dp,
            maxWidthDp = 395.dp,
            startPaddingDp = 8.dp,
            endPaddingDp = 8.dp,
        )

        // 1. Frame-0 unmeasured captions (size = 0x0, stackedBottomClearance does not include caption height yet).
        val frameZeroObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 0f to 0f,
            voiceCaptionsOffsetYDp = 0f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        assertEquals("Frame-0 voice captions must emit a fallback obstacle rect", 1, frameZeroObstacles.size)
        val frameZeroRect = frameZeroObstacles.single()
        val frameZeroLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = heightDp - hudTopClearance - baseBottomClearance,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = frameZeroObstacles,
        )
        assertTrue("Frame-0 captions must shrink ringBottomInsetDp", frameZeroLayout.ringBottomInsetDp > 0f)
        val frameZeroRing = frameZeroLayout.ringBoundsLocal!!
        val frameZeroRingViewport = HudRect(
            left = frameZeroRing.left + padStart,
            top = frameZeroRing.top + hudTopClearance,
            right = frameZeroRing.right + padStart,
            bottom = frameZeroRing.bottom + hudTopClearance,
        )
        assertFalse(
            "Radar ring ($frameZeroRingViewport) must not overlap frame-0 VOICE_CAPTIONS ($frameZeroRect)",
            frameZeroRingViewport.overlaps(frameZeroRect),
        )

        // 2. Dragged upward captions (offsetY = -120dp; stackedHudBottomClearance drops back to baseBottomClearance).
        val draggedObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 360f to 80f,
            voiceCaptionsOffsetYDp = -120f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        assertEquals("Dragged voice captions must emit a shifted obstacle rect", 1, draggedObstacles.size)
        val draggedRect = draggedObstacles.single()
        val expectedDraggedTop = heightDp - baseBottomClearance - 80f - 120f
        assertEquals(expectedDraggedTop, draggedRect.top, 0.5f)
        assertEquals(expectedDraggedTop + 80f, draggedRect.bottom, 0.5f)
        val draggedLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = heightDp - hudTopClearance - baseBottomClearance,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = draggedObstacles,
        )
        assertTrue("Dragged captions must shrink ringBottomInsetDp", draggedLayout.ringBottomInsetDp > 0f)
        val draggedRing = draggedLayout.ringBoundsLocal!!
        val draggedRingViewport = HudRect(
            left = draggedRing.left + padStart,
            top = draggedRing.top + hudTopClearance,
            right = draggedRing.right + padStart,
            bottom = draggedRing.bottom + hudTopClearance,
        )
        assertFalse(
            "Radar ring ($draggedRingViewport) must not overlap dragged VOICE_CAPTIONS ($draggedRect)",
            draggedRingViewport.overlaps(draggedRect),
        )

        // 3. Unoffset measured captions already cleared by stackedHudBottomClearance clip outside overlay without double-shrinking.
        val unoffsetObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 360f to 80f,
            voiceCaptionsOffsetYDp = 0f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        val clearedStackedBottom = baseBottomClearance + 80f + HUD_SLOT_VERTICAL_GUTTER.value
        val unoffsetLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = heightDp - hudTopClearance - clearedStackedBottom,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = unoffsetObstacles,
        )
        assertEquals(
            "Unoffset captions already below SoundRadarOverlay must not double-shrink ringBottomInsetDp",
            0f,
            unoffsetLayout.ringBottomInsetDp,
            0.01f,
        )
    }

    @Test
    fun oneHandedModeCollectsMinimapPerfLagAndVoiceCaptionsToPreventEdgePillCollisions() {
        val widthDp = 411f
        val heightDp = 891f
        val hudTopClearance = 66f
        val stackedBottomClearance = 74f
        val oneHanded = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            layoutSettings = HudOverlayLayoutSettings(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
        )
        assertNotNull("One-handed geometry must resolve on portrait phone", oneHanded)

        val minimapRect = HudRect(left = 261f, top = 74f, right = 401f, bottom = 214f)
        val perfLagSize = 156f to 64f
        val perfLagTopOffset = 8f
        val expectedPerfLagRect = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.PERF_LAG,
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            clusterWidthDp = perfLagSize.first,
            clusterHeightDp = perfLagSize.second,
            perfLagTopOffsetDp = perfLagTopOffset,
            perfLagEndPaddingDp = 8f,
        )
        val captionsBottomLayout = VoiceCaptionsBottomLayout(
            bottomPaddingDp = 74.dp,
            maxWidthDp = 395.dp,
            startPaddingDp = 8.dp,
            endPaddingDp = 8.dp,
        )

        val obstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            minimapBounds = minimapRect,
            movementPadVisible = true,
            actionClusterVisible = true,
            perfLagVisible = true,
            perfLagSizeDp = perfLagSize,
            perfLagTopOffsetDp = perfLagTopOffset,
            perfLagEndPaddingDp = 8f,
            oneHandedGeometry = oneHanded,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 340f to 72f,
            voiceCaptionsOffsetYDp = -96f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )

        assertTrue("One-handed obstacles must include MINIMAP", obstacles.contains(minimapRect))
        assertTrue("One-handed obstacles must include PERF_LAG", obstacles.contains(expectedPerfLagRect))
        assertTrue("One-handed obstacles must include Utility Rail", obstacles.contains(oneHanded!!.utilityRailBounds))
        val expectedCaptionsTop = heightDp - 74f - 72f - 96f
        val captionsRect = obstacles.firstOrNull {
            kotlin.math.abs(it.top - expectedCaptionsTop) < 0.5f && kotlin.math.abs(it.height - 72f) < 0.5f
        }
        assertNotNull("One-handed obstacles must include dragged VOICE_CAPTIONS", captionsRect)

        val padStart = 8f
        val overlayW = widthDp - 16f
        val overlayH = heightDp - hudTopClearance - stackedBottomClearance
        val layout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = overlayH,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = obstacles,
        )

        val leftPlaced = placeSoundRadarEdgePills(
            requests = listOf(
                SoundRadarPillLayoutRequest(0, minOf(150f, layout.leftEdgeMaxPillWidthDp), 44f, 12f),
                SoundRadarPillLayoutRequest(1, minOf(150f, layout.leftEdgeMaxPillWidthDp), 44f, 120f),
            ),
            safeIntervals = layout.leftEdgeSafeIntervals,
            isLeft = true,
            overlayWidthDp = overlayW,
        )
        val rightPlaced = placeSoundRadarEdgePills(
            requests = listOf(
                SoundRadarPillLayoutRequest(0, minOf(150f, layout.rightEdgeMaxPillWidthDp), 44f, 40f),
                SoundRadarPillLayoutRequest(1, minOf(150f, layout.rightEdgeMaxPillWidthDp), 44f, 160f),
            ),
            safeIntervals = layout.rightEdgeSafeIntervals,
            isLeft = false,
            overlayWidthDp = overlayW,
        )
        for (pill in leftPlaced + rightPlaced) {
            val pillViewport = HudRect(
                left = pill.boundsLocal.left + padStart,
                top = pill.boundsLocal.top + hudTopClearance,
                right = pill.boundsLocal.right + padStart,
                bottom = pill.boundsLocal.bottom + hudTopClearance,
            )
            assertFalse("One-handed edge pill ($pillViewport) must not overlap MINIMAP ($minimapRect)", pillViewport.overlaps(minimapRect))
            assertFalse("One-handed edge pill ($pillViewport) must not overlap PERF_LAG ($expectedPerfLagRect)", pillViewport.overlaps(expectedPerfLagRect))
            assertFalse("One-handed edge pill ($pillViewport) must not overlap VOICE_CAPTIONS ($captionsRect)", pillViewport.overlaps(captionsRect!!))
        }
    }
}
