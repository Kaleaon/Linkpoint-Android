package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldHudCoordinatorPart5Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun solveTopSlotsEliminatesPerfLagCollisionsWithBannersAndHopItineraryAcrossViewportsAndScales() {
        val viewports = listOf(
            360f to 800f,
            412f to 915f,
            720f to 360f,
            840f to 480f,
            1024f to 768f,
            1280f to 800f,
        )
        val scales = listOf(1.00f, 1.40f)
        val minimapStates = listOf(false, true)

        for ((widthDp, heightDp) in viewports) {
            for (scale in scales) {
                for (minimapVisible in minimapStates) {
                    val settings = HudOverlayLayoutSettings(
                        perfOverlayScale = scale,
                        hopItineraryScale = scale,
                    )
                    val bottomClearance = 70f
                    val solved = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = widthDp,
                        viewportHeightDp = heightDp,
                        bannerActive = true,
                        bannerHeightDp = 56f,
                        minimapVisible = minimapVisible,
                        bottomReservedHeightDp = bottomClearance,
                        layoutSettings = settings,
                        perfLagVisible = true,
                        hopItineraryActive = true,
                        hopItineraryHeightDp = 52f,
                    )
                    val perf = requireNotNull(solved.perfLagBounds)
                    val banner = requireNotNull(solved.bannerBounds)
                    val hop = requireNotNull(solved.hopItineraryBounds)
                    val label = "${widthDp}x${heightDp}dp scale=$scale minimap=$minimapVisible"

                    assertFalse("PERF_LAG ($perf) must not overlap banner ($banner) on $label", perf.overlaps(banner))
                    assertFalse("PERF_LAG ($perf) must not overlap hop itinerary ($hop) on $label", perf.overlaps(hop))
                    assertFalse("Banner ($banner) must not overlap hop itinerary ($hop) on $label", banner.overlaps(hop))

                    // Verify PERF_LAG respects bottom clearance whenever vertical space allows >= 48dp.
                    val remainingAboveBottom = heightDp - perf.top - bottomClearance - HUD_SLOT_VERTICAL_GUTTER.value
                    if (remainingAboveBottom >= HUD_MIN_TOUCH_TARGET.value) {
                        assertTrue(
                            "PERF_LAG bottom (${perf.bottom}) must stay above bottom clearance (${heightDp - bottomClearance}) on $label",
                            perf.bottom <= heightDp - bottomClearance + 0.01f,
                        )
                    }

                    // On compact phones (< 600dp), PERF_LAG must shift below hop itinerary with >= 8dp gutter.
                    if (widthDp < HUD_COMPACT_PHONE_MAX_WIDTH.value) {
                        assertTrue(
                            "Compact phone PERF_LAG top (${perf.top}) must be >= hop bottom (${hop.bottom}) + 8dp on $label",
                            perf.top >= hop.bottom + HUD_SLOT_VERTICAL_GUTTER.value - 0.01f,
                        )
                    }
                }
            }
        }

        // Wide tablets (1024x768 without minimap and 1280x800 with minimap at 1.00x) keep PERF_LAG
        // and banners side-by-side without vertical displacement.
        val tablet1024 = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            bannerActive = true,
            bannerHeightDp = 56f,
            minimapVisible = false,
            perfLagVisible = true,
            hopItineraryActive = true,
            hopItineraryHeightDp = 52f,
        )
        val perf1024 = requireNotNull(tablet1024.perfLagBounds)
        val banner1024 = requireNotNull(tablet1024.bannerBounds)
        val hop1024 = requireNotNull(tablet1024.hopItineraryBounds)
        assertTrue(
            "1024dp tablet without minimap must keep PERF_LAG side-by-side (top=${perf1024.top}, banner.top=${banner1024.top})",
            perf1024.top <= banner1024.top,
        )
        assertTrue(
            "1024dp banner left (${banner1024.left}) must clear PERF_LAG right (${perf1024.right}) + 8dp",
            banner1024.left >= perf1024.right + HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
        )
        assertTrue(
            "1024dp hop left (${hop1024.left}) must clear PERF_LAG right (${perf1024.right}) + 8dp",
            hop1024.left >= perf1024.right + HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
        )

        val tablet1280 = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            bannerActive = true,
            bannerHeightDp = 56f,
            minimapVisible = true,
            perfLagVisible = true,
            hopItineraryActive = true,
            hopItineraryHeightDp = 52f,
        )
        val perf1280 = requireNotNull(tablet1280.perfLagBounds)
        val banner1280 = requireNotNull(tablet1280.bannerBounds)
        val hop1280 = requireNotNull(tablet1280.hopItineraryBounds)
        val minimap1280 = requireNotNull(tablet1280.minimapBounds)
        assertTrue(
            "1280dp tablet with minimap must keep PERF_LAG side-by-side (top=${perf1280.top}, banner.top=${banner1280.top})",
            perf1280.top <= banner1280.top,
        )
        assertTrue(
            "1280dp banner left (${banner1280.left}) must clear PERF_LAG right (${perf1280.right}) + 8dp",
            banner1280.left >= perf1280.right + HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
        )
        assertFalse("1280dp banner must not overlap minimap", banner1280.overlaps(minimap1280))
        assertFalse("1280dp hop itinerary must not overlap minimap", hop1280.overlaps(minimap1280))
    }

    @Test
    fun resolveDirectionalNudgeClearsAllSevenObstacleScenariosWithCommitParity() {
        data class ObstacleNudgeCase(
            val name: String,
            val viewportW: Float,
            val viewportH: Float,
            val targetCluster: Hud2dClusterId,
            val dxCells: Int,
            val dyCells: Int,
            val clusters: List<WorldHudSlotLayout.Hud2dClusterLayoutSpec>,
            val protectedTopEnd: HudRect?,
            val fixedObstacles: List<HudRect> = emptyList(),
            val expectSameAxis: Boolean = true,
        )

        fun cell(col: Int, row: Int) = Hud2dClusterPosition(col / 6f, row / 6f)

        val portraitTopEnd = HudRect(left = 390f - 8f - 96f, top = 8f, right = 390f - 8f, bottom = 8f + 56f)
        val portraitTopBanner = HudRect(left = 95f, top = 8f, right = 295f, bottom = 68f)
        val landscapeTopEnd = HudRect(left = 844f - 8f - 96f, top = 8f, right = 844f - 8f, bottom = 8f + 56f)
        val landscapeTopBanner = HudRect(left = 322f, top = 8f, right = 522f, bottom = 68f)
        val tabletTopEnd = HudRect(left = 1280f - 8f - 112f, top = 8f, right = 1280f - 8f, bottom = 8f + 56f)

        val cases = listOf(
            // 1. Portrait phone: PERF_LAG nudged up across MINIMAP at (0,1).
            ObstacleNudgeCase(
                name = "portrait_perf_lag_up_across_minimap",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 0,
                dyCells = -1,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 140f, 120f, cell(0, 1)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f, cell(0, 2)),
                ),
                protectedTopEnd = portraitTopEnd,
            ),
            // 2. Portrait phone: PERF_LAG nudged up across CHAT_BAR at (2,1).
            ObstacleNudgeCase(
                name = "portrait_perf_lag_up_across_chat_bar",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 0,
                dyCells = -1,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.CHAT_BAR, 240f, 56f, cell(2, 1)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f, cell(2, 2)),
                ),
                protectedTopEnd = portraitTopEnd,
            ),
            // 3. Portrait phone: PERF_LAG nudged right across a top-center fixed banner.
            ObstacleNudgeCase(
                name = "portrait_perf_lag_right_across_top_banner",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 80f, 48f, cell(0, 0)),
                ),
                protectedTopEnd = null,
                fixedObstacles = listOf(portraitTopBanner),
            ),
            // 4. Portrait phone: MINIMAP nudged right from (3,0) against protectedTopEndBounds (half-plane fallback).
            ObstacleNudgeCase(
                name = "portrait_minimap_right_against_protected_top_end",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.MINIMAP,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 140f, 110f, cell(3, 0)),
                ),
                protectedTopEnd = portraitTopEnd,
                expectSameAxis = false,
            ),
            // 5. Landscape phone: PERF_LAG nudged right across MINIMAP sibling.
            ObstacleNudgeCase(
                name = "landscape_perf_lag_right_across_sibling",
                viewportW = 844f,
                viewportH = 390f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 140f, 110f, cell(2, 1)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f, cell(0, 1)),
                ),
                protectedTopEnd = landscapeTopEnd,
            ),
            // 6. Landscape phone: TOP_ESSENTIALS nudged right across top-center fixed banner.
            ObstacleNudgeCase(
                name = "landscape_top_essentials_right_across_banner",
                viewportW = 844f,
                viewportH = 390f,
                targetCluster = Hud2dClusterId.TOP_ESSENTIALS,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.TOP_ESSENTIALS, 150f, 48f, cell(1, 0)),
                ),
                protectedTopEnd = landscapeTopEnd,
                fixedObstacles = listOf(landscapeTopBanner),
            ),
            // 7. Tablet: PERF_LAG nudged down across MINIMAP sibling with protected top-end controls present.
            ObstacleNudgeCase(
                name = "tablet_perf_lag_down_across_minimap",
                viewportW = 1280f,
                viewportH = 800f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 0,
                dyCells = 1,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 168f, 120f, cell(4, 2)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 140f, 64f, cell(4, 1)),
                ),
                protectedTopEnd = tabletTopEnd,
            ),
        )

        for (case in cases) {
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(case.viewportW, case.viewportH)
            val initialSolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = case.viewportW,
                viewportHeightDp = case.viewportH,
                clusters = case.clusters,
                protectedTopEndBounds = case.protectedTopEnd,
                fixedObstacles = case.fixedObstacles,
            )
            val targetSpec = case.clusters.first { it.clusterId == case.targetCluster }
            val startPlacement = initialSolved.getValue(case.targetCluster)
            val (startCol, startRow) = startPlacement.snappedPosition.cellIndices()

            val context = WorldHudSlotLayout.Hud2dDragPreviewContext(
                viewportWidthDp = case.viewportW,
                viewportHeightDp = case.viewportH,
                safeArea = safeArea,
                clusters = case.clusters,
                resolvedSiblingBounds = initialSolved.mapValues { (_, v) -> v.bounds },
                protectedTopEndBounds = case.protectedTopEnd,
                fixedObstacles = case.fixedObstacles,
            )

            val result = WorldHudSlotLayout.resolveDirectionalNudge(
                clusterId = case.targetCluster,
                currentSnappedPosition = startPlacement.snappedPosition,
                dxCells = case.dxCells,
                dyCells = case.dyCells,
                clusterWidthDp = targetSpec.widthDp,
                clusterHeightDp = targetSpec.heightDp,
                context = context,
            )

            assertTrue("${case.name}: expected nudge to move", result.moved)
            assertFalse("${case.name}: expected hitBlockedBoundary=false", result.hitBlockedBoundary)
            val (endCol, endRow) = result.position.cellIndices()
            val forwardDot = (endCol - startCol) * case.dxCells + (endRow - startRow) * case.dyCells
            assertTrue(
                "${case.name}: expected forward progress from ($startCol,$startRow) to ($endCol,$endRow)",
                forwardDot > 0,
            )
            if (case.expectSameAxis) {
                val perpDrift = kotlin.math.abs((endCol - startCol) * case.dyCells - (endRow - startRow) * case.dxCells)
                assertEquals(
                    "${case.name}: expected zero sideways drift when an on-axis open cell exists ($startCol,$startRow -> $endCol,$endRow)",
                    0,
                    perpDrift,
                )
            }

            // Commit-to-recomposition parity: committing result.position settles at exact result.bounds with zero overlap.
            val committedSpecs = case.clusters.map { spec ->
                if (spec.clusterId == case.targetCluster) spec.copy(customPosition = result.position) else spec
            }
            val recomposed = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = case.viewportW,
                viewportHeightDp = case.viewportH,
                clusters = committedSpecs,
                protectedTopEndBounds = case.protectedTopEnd,
                fixedObstacles = case.fixedObstacles,
            )
            val settled = recomposed.getValue(case.targetCluster)
            assertEquals("${case.name}: recomposed left mismatch", result.bounds.left, settled.bounds.left, 0.5f)
            assertEquals("${case.name}: recomposed top mismatch", result.bounds.top, settled.bounds.top, 0.5f)
            assertEquals("${case.name}: recomposed right mismatch", result.bounds.right, settled.bounds.right, 0.5f)
            assertEquals("${case.name}: recomposed bottom mismatch", result.bounds.bottom, settled.bounds.bottom, 0.5f)
            case.protectedTopEnd?.let { topEnd ->
                assertFalse("${case.name}: must not overlap protectedTopEnd", settled.bounds.overlaps(topEnd))
            }
            for (obstacle in case.fixedObstacles) {
                assertFalse("${case.name}: must not overlap fixed obstacle", settled.bounds.overlaps(obstacle))
            }
            for ((siblingId, siblingPlacement) in recomposed) {
                if (siblingId != case.targetCluster) {
                    assertFalse(
                        "${case.name}: must not overlap sibling $siblingId",
                        settled.bounds.overlaps(siblingPlacement.bounds),
                    )
                }
            }
        }
    }

    @Test
    fun resolveDirectionalNudgeReportsBlockedBoundaryAtViewportEdgeAndWhenForwardHalfPlaneIsFull() {
        val viewportW = 390f
        val viewportH = 844f
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportW, viewportH)
        val contextAtEdge = WorldHudSlotLayout.Hud2dDragPreviewContext(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            safeArea = safeArea,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.PERF_LAG,
                    widthDp = 120f,
                    heightDp = 56f,
                    customPosition = Hud2dClusterPosition(0f, 0.5f),
                ),
            ),
            resolvedSiblingBounds = emptyMap(),
        )

        val edgeBlocked = WorldHudSlotLayout.resolveDirectionalNudge(
            clusterId = Hud2dClusterId.PERF_LAG,
            currentSnappedPosition = Hud2dClusterPosition(0f, 0.5f),
            dxCells = -1,
            dyCells = 0,
            clusterWidthDp = 120f,
            clusterHeightDp = 56f,
            context = contextAtEdge,
        )
        assertFalse("Nudging left at column 0 must not move", edgeBlocked.moved)
        assertTrue("Nudging left at column 0 must report hitBlockedBoundary=true", edgeBlocked.hitBlockedBoundary)
        assertEquals(0 to 3, edgeBlocked.position.cellIndices())

        // Obstacle wall covering the entire right half-plane blocks rightward nudge completely.
        val rightWall = HudRect(
            left = safeArea.left + safeArea.width * 0.4f,
            top = safeArea.top,
            right = safeArea.right,
            bottom = safeArea.bottom,
        )
        val contextBlockedRight = contextAtEdge.copy(fixedObstacles = listOf(rightWall))
        val wallBlocked = WorldHudSlotLayout.resolveDirectionalNudge(
            clusterId = Hud2dClusterId.PERF_LAG,
            currentSnappedPosition = Hud2dClusterPosition(0f, 0.5f),
            dxCells = 1,
            dyCells = 0,
            clusterWidthDp = 120f,
            clusterHeightDp = 56f,
            context = contextBlockedRight,
        )
        assertFalse("Nudging right into full wall must not move", wallBlocked.moved)
        assertTrue("Nudging right into full wall must report hitBlockedBoundary=true", wallBlocked.hitBlockedBoundary)
        assertEquals(0 to 3, wallBlocked.position.cellIndices())
    }

    @Test
    fun computeVoiceCaptionsBottomLayoutClearsTwoRowCompactChatBarAcrossScalesAndDensities() {
        val scales = listOf(1.0f, 1.2f, 1.4f)
        val extraBottom = 10.dp
        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.densityTokensFor(profile)
            for (scale in scales) {
                val chatBarMinHeight = computeScaledTouchTargetDp(scale = scale)
                val expectedTwoRowFloor = (chatBarMinHeight * 2) + 8.dp + tokens.compactSpacing

                // Frame 0 (pre-measurement): two-row estimate prevents 1-frame overlap.
                val frameZero = computeVoiceCaptionsBottomLayout(
                    viewportWidthDp = 360.dp,
                    showChatBarContent = true,
                    measuredChatChromeHeightDp = 0.dp,
                    chatBarMinHeight = chatBarMinHeight,
                    voiceCaptionsScale = scale,
                    inlineBottomRow = false,
                    horizontalEdgePaddingDp = tokens.textButtonHorizontalPadding,
                    extraHudPadBottom = extraBottom,
                    estimateTwoRowCompactChatBar = true,
                    compactSpacing = tokens.compactSpacing,
                )
                assertEquals(
                    "Frame-0 bottom padding must clear two-row floor + 8dp gutter ($profile scale=$scale)",
                    WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraBottom + expectedTwoRowFloor + HUD_SLOT_VERTICAL_GUTTER,
                    frameZero.bottomPaddingDp,
                )

                // Post-measurement with an active persistent strip (+36dp above two-row bar).
                val measuredWithStrip = expectedTwoRowFloor + 36.dp
                val measuredLayout = computeVoiceCaptionsBottomLayout(
                    viewportWidthDp = 360.dp,
                    showChatBarContent = true,
                    measuredChatChromeHeightDp = measuredWithStrip,
                    chatBarMinHeight = chatBarMinHeight,
                    voiceCaptionsScale = scale,
                    inlineBottomRow = false,
                    horizontalEdgePaddingDp = tokens.textButtonHorizontalPadding,
                    extraHudPadBottom = extraBottom,
                    estimateTwoRowCompactChatBar = true,
                    compactSpacing = tokens.compactSpacing,
                )
                val chatTopFromBottom = WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraBottom + measuredWithStrip
                assertEquals(
                    "Measured bottom padding must sit exactly 8dp above persistent chat chrome ($profile scale=$scale)",
                    chatTopFromBottom + HUD_SLOT_VERTICAL_GUTTER,
                    measuredLayout.bottomPaddingDp,
                )
                assertTrue(
                    "Zero vertical overlap with persistent chat chrome ($profile scale=$scale)",
                    measuredLayout.bottomPaddingDp >= chatTopFromBottom + HUD_SLOT_VERTICAL_GUTTER,
                )
            }
        }
    }

    @Test
    fun computeVoiceCaptionsBottomLayoutAnchorsFlushWhenChatBarHidden() {
        for (extraBottom in listOf(0.dp, 12.dp)) {
            val hidden = computeVoiceCaptionsBottomLayout(
                viewportWidthDp = 360.dp,
                showChatBarContent = false,
                measuredChatChromeHeightDp = 150.dp,
                chatBarMinHeight = computeScaledTouchTargetDp(scale = 1.4f),
                voiceCaptionsScale = 1.4f,
                extraHudPadBottom = extraBottom,
                estimateTwoRowCompactChatBar = true,
            )
            assertEquals(
                "Hidden chat bar must anchor VOICE_CAPTIONS flush at 6dp + extraHudPadBottom (extra=$extraBottom)",
                WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraBottom,
                hidden.bottomPaddingDp,
            )
        }
    }

    @Test
    fun computeVoiceCaptionsBottomLayoutConstrainsInlineShortLandscapeAndFallsBackBelow220dp() {
        val shortLandscapeViewports = listOf(740.dp to 360.dp, 800.dp to 360.dp)
        for ((widthDp, heightDp) in shortLandscapeViewports) {
            val leftCluster = 128.dp
            val rightCluster = 174.dp
            val startPad = 12.dp
            val endPad = 12.dp
            val inlineAllowed = canPlaceBottomClustersInlineWithChatBar(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                chatBarVisible = true,
                chatBarWidthDp = 320.dp,
                leftClusterWidthDp = leftCluster,
                rightClusterWidthDp = rightCluster,
                startEdgePaddingDp = startPad,
                endEdgePaddingDp = endPad,
                minCenterLaneWidthDp = VOICE_CAPTIONS_INLINE_MIN_WIDTH,
            )
            assertTrue("Expected inline mode on ${widthDp}x$heightDp", inlineAllowed)

            val layout = computeVoiceCaptionsBottomLayout(
                viewportWidthDp = widthDp,
                showChatBarContent = true,
                measuredChatChromeHeightDp = 52.dp,
                chatBarMinHeight = 48.dp,
                voiceCaptionsScale = 1.4f,
                inlineBottomRow = true,
                leftClusterWidthDp = leftCluster,
                rightClusterWidthDp = rightCluster,
                startEdgePaddingDp = startPad,
                endEdgePaddingDp = endPad,
            )
            val centerLane = computeInlineBottomCenterLaneWidthDp(
                viewportWidthDp = widthDp,
                leftClusterWidthDp = leftCluster,
                rightClusterWidthDp = rightCluster,
                startEdgePaddingDp = startPad,
                endEdgePaddingDp = endPad,
            )
            assertEquals("Inline caption maxWidth must clamp to center lane on ${widthDp}x$heightDp", centerLane, layout.maxWidthDp)
            val captionLeft = (widthDp - layout.maxWidthDp) * 0.5f
            val captionRight = captionLeft + layout.maxWidthDp
            assertTrue(
                "Caption left ($captionLeft) must clear left cluster (${startPad + leftCluster}) by >= 8dp",
                captionLeft >= startPad + leftCluster + HUD_SLOT_HORIZONTAL_GUTTER,
            )
            assertTrue(
                "Caption right ($captionRight) must clear right cluster (${widthDp - endPad - rightCluster}) by >= 8dp",
                captionRight <= widthDp - endPad - rightCluster - HUD_SLOT_HORIZONTAL_GUTTER,
            )
        }

        // Narrow center lane (< 220dp) forces stacked fallback even when chatBarWidthDp itself is < 220dp.
        val narrowInlineAllowed = canPlaceBottomClustersInlineWithChatBar(
            viewportWidthDp = 740.dp,
            viewportHeightDp = 360.dp,
            chatBarVisible = true,
            chatBarWidthDp = 180.dp,
            leftClusterWidthDp = 128.dp,
            rightClusterWidthDp = 250.dp,
            startEdgePaddingDp = 12.dp,
            endEdgePaddingDp = 12.dp,
            minCenterLaneWidthDp = VOICE_CAPTIONS_INLINE_MIN_WIDTH,
        )
        assertFalse("Center lane < 220dp must fall back to stacked mode when voice captions are active", narrowInlineAllowed)
    }

    @Test
    fun computeDefaultClusterBoundsVoiceCaptionsMatchesSharedBottomLayoutInStackedInlineAndHiddenModes() {
        // 1. Stacked portrait mode where hudBottomClearance already includes liveCaptionHeightDp (no double-counting).
        val stackedLayout = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 360.dp,
            showChatBarContent = true,
            measuredChatChromeHeightDp = 148.dp,
            chatBarMinHeight = computeScaledTouchTargetDp(scale = 1.4f),
            voiceCaptionsScale = 1.4f,
            inlineBottomRow = false,
            horizontalEdgePaddingDp = 8.dp,
            extraHudPadBottom = 4.dp,
        )
        val stackedBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.VOICE_CAPTIONS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            clusterWidthDp = 344f,
            clusterHeightDp = 84f,
            hudBottomClearanceDp = 260f, // Simulates stacked clearance that includes liveCaptionHeightDp
            extraHudPadBottomDp = 4f,
            voiceCaptionsBottomLayout = stackedLayout,
        )
        assertEquals(
            "Stacked VOICE_CAPTIONS solver bottom must match rendered bottom with 0dp delta",
            800f - stackedLayout.bottomPaddingDp.value,
            stackedBounds.bottom,
            0.001f,
        )
        assertEquals(stackedLayout.maxWidthDp.value, stackedBounds.width, 0.001f)

        // 2. Inline short landscape mode where hudBottomClearance drops to 16dp (no inline collapse).
        val inlineLayout = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 800.dp,
            showChatBarContent = true,
            measuredChatChromeHeightDp = 52.dp,
            chatBarMinHeight = 48.dp,
            voiceCaptionsScale = 1.4f,
            inlineBottomRow = true,
            leftClusterWidthDp = 128.dp,
            rightClusterWidthDp = 198.dp,
            startEdgePaddingDp = 12.dp,
            endEdgePaddingDp = 12.dp,
            horizontalEdgePaddingDp = 8.dp,
            extraHudPadBottom = 0.dp,
        )
        val inlineBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.VOICE_CAPTIONS,
            viewportWidthDp = 800f,
            viewportHeightDp = 360f,
            clusterWidthDp = 500f, // Wider than inline center lane -> must clamp to inlineLayout.maxWidthDp
            clusterHeightDp = 72f,
            hudBottomClearanceDp = HUD_HIDDEN_BOTTOM_CLEARANCE.value,
            voiceCaptionsBottomLayout = inlineLayout,
        )
        assertEquals(
            "Inline VOICE_CAPTIONS solver bottom must match rendered bottom with 0dp delta",
            360f - inlineLayout.bottomPaddingDp.value,
            inlineBounds.bottom,
            0.001f,
        )
        assertEquals(
            "Inline VOICE_CAPTIONS solver width must clamp to center lane maxWidthDp",
            inlineLayout.maxWidthDp.value,
            inlineBounds.width,
            0.001f,
        )
        assertEquals(
            "Inline VOICE_CAPTIONS solver rect must stay horizontally centered",
            (800f - inlineLayout.maxWidthDp.value) * 0.5f,
            inlineBounds.left,
            0.001f,
        )

        // 3. Hidden chat bar mode: solver bottom sits flush at 6dp + extraHudPadBottom.
        val hiddenLayout = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 360.dp,
            showChatBarContent = false,
            measuredChatChromeHeightDp = 0.dp,
            chatBarMinHeight = 48.dp,
            extraHudPadBottom = 6.dp,
        )
        val hiddenBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.VOICE_CAPTIONS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            clusterWidthDp = 320f,
            clusterHeightDp = 76f,
            hudBottomClearanceDp = 100f,
            extraHudPadBottomDp = 6f,
            voiceCaptionsBottomLayout = hiddenLayout,
        )
        assertEquals(800f - 12f, hiddenBounds.bottom, 0.001f)
    }

    @Test
    fun minimapChromeMetricsAccountForTopStripHeightAndStackNarrowComfortableBottomControls() {
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        // Non-zero topStripHeightDp (PIP_BOY = 2dp, TOP_PIVOT / SWISS_GRID = 4dp) is added to expanded chrome,
        // while negative or unspecified values clamp to 0dp.
        val base196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = 0.dp,
        )
        val pipBoy196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = 2.dp,
        )
        val topPivot196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = 4.dp,
        )
        val negativeStrip196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = (-4).dp,
        )
        val unspecifiedStrip196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = Dp.Unspecified,
        )
        assertEquals(base196.expandedChromeWithoutHintDp + 2.dp, pipBoy196.expandedChromeWithoutHintDp)
        assertEquals(base196.expandedChromeWithHintDp + 2.dp, pipBoy196.expandedChromeWithHintDp)
        assertEquals(base196.expandedChromeWithoutHintDp + 4.dp, topPivot196.expandedChromeWithoutHintDp)
        assertEquals(base196.expandedChromeWithHintDp + 4.dp, topPivot196.expandedChromeWithHintDp)
        assertEquals(base196.expandedChromeWithoutHintDp, negativeStrip196.expandedChromeWithoutHintDp)
        assertEquals(base196.expandedChromeWithoutHintDp, unspecifiedStrip196.expandedChromeWithoutHintDp)
        assertFalse(base196.stackBottomControls)

        // Under DensityProfile.COMFORTABLE, narrow widths (120dp floor and 126dp at 0.75x) stack bottom controls
        // and add bottomChipHeightDp + compactSpacing (48 + 8 = 56dp) to expandedChromeWithoutHintDp,
        // whereas standard 168dp and 196dp widths at 1.0x stay side-by-side.
        val comfortable120 = computeMinimapChromeMetrics(
            overlayWidthDp = 120.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        val comfortable126 = computeMinimapChromeMetrics(
            overlayWidthDp = 126.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        val comfortable168 = computeMinimapChromeMetrics(
            overlayWidthDp = 168.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        val comfortable196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        assertTrue("120dp COMFORTABLE must stack bottom controls", comfortable120.stackBottomControls)
        assertTrue("126dp COMFORTABLE must stack bottom controls", comfortable126.stackBottomControls)
        assertFalse("168dp COMFORTABLE at 1.0x must keep side-by-side bottom controls", comfortable168.stackBottomControls)
        assertFalse("196dp COMFORTABLE at 1.0x must keep side-by-side bottom controls", comfortable196.stackBottomControls)

        // At 126dp COMFORTABLE + 4dp top strip:
        // topStrip(4) + outerPad(24) + stackedHeader(16 + 6 + 48 = 70) + gaps(16) + 2*bottomChip(96) + stackGap(8) = 218dp
        assertEquals(218.dp, comfortable126.expandedChromeWithoutHintDp)
        assertEquals(comfortable126.expandedChromeWithoutHintDp, comfortable120.expandedChromeWithoutHintDp)

        // computeMinimapBudget drops the hint line first and collapses to pill when available height
        // cannot fit HUD_MINIMAP_MIN_CANVAS + expandedChromeWithoutHintDp.
        val minExpanded = HUD_MINIMAP_MIN_CANVAS + comfortable126.expandedChromeWithoutHintDp
        val expandedNoHint = computeMinimapBudget(
            viewportWidthDp = 360.dp,
            availableHeightDp = minExpanded,
            scale = 0.75f,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        assertFalse(expandedNoHint.collapsedToPill)
        assertFalse(expandedNoHint.showHintLine)
        assertEquals(HUD_MINIMAP_MIN_CANVAS, expandedNoHint.canvasSizeDp)
        assertEquals(minExpanded, expandedNoHint.totalHeightDp)

        val collapsedBudget = computeMinimapBudget(
            viewportWidthDp = 360.dp,
            availableHeightDp = minExpanded - 1.dp,
            scale = 0.75f,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        assertTrue(collapsedBudget.collapsedToPill)
        assertFalse(collapsedBudget.showHintLine)
    }

    @Test
    fun solve2dClusterLayoutAndDesktopCameraClearActiveSideToolbarRailsAcrossViewports() {
        val viewports = listOf(
            360.dp to 780.dp,
            390.dp to 844.dp,
            844.dp to 390.dp,
            1024.dp to 768.dp,
        )
        for ((vpW, vpH) in viewports) {
            val reserves = resolveWorldSideToolbarEdgeBandReserves(
                visible = true,
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                leftButtonCount = 3,
                rightButtonCount = 3,
                sideToolbarScale = 1.0f,
                topClearanceDp = 64.dp,
                bottomClearanceDp = 88.dp,
                edgePaddingDp = 8.dp,
            )
            val leftRail = requireNotNull(reserves.leftRailBounds)
            val rightRail = requireNotNull(reserves.rightRailBounds)
            val chatMaxW = computeChatBarMaxWidthDp(
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                hasDesktopTaskbar = false,
                sideToolbarStartClearanceDp = reserves.leftReservedWidthDp,
                sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
            )
            val clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.TOP_ESSENTIALS, 180f, 48f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MOVEMENT_PAD, 96f, 96f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.ACTION_CLUSTER, 84f, 96f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.CHAT_BAR, chatMaxW.value, 48f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 104f, 104f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f),
            )

            for (placement in ThumbstickPlacement.entries) {
                val solved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = vpW.value,
                    viewportHeightDp = vpH.value,
                    clusters = clusters,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                    thumbstickPlacement = placement,
                    fixedObstacles = reserves.activeRailObstacleRects,
                    sideToolbarStartClearanceDp = reserves.leftReservedWidthDp.value,
                    sideToolbarEndClearanceDp = reserves.rightReservedWidthDp.value,
                )
                for ((clusterId, resolved) in solved) {
                    val rect = resolved.bounds
                    assertFalse(
                        "$clusterId ($rect) must not overlap left rail ($leftRail) at ${vpW}x$vpH placement=$placement",
                        rect.overlaps(leftRail),
                    )
                    assertFalse(
                        "$clusterId ($rect) must not overlap right rail ($rightRail) at ${vpW}x$vpH placement=$placement",
                        rect.overlaps(rightRail),
                    )
                }
            }

            if (vpW >= 840.dp && vpH >= 480.dp) {
                val desktopCam = computeDesktopCameraHudPlacement(
                    viewportWidthDp = vpW,
                    viewportHeightDp = vpH,
                    hudTopClearance = 64.dp,
                    hudBottomClearance = 88.dp,
                    sideToolbarStartClearanceDp = reserves.leftReservedWidthDp,
                    sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
                )
                val camRight = vpW.value - desktopCam.panelEndPaddingDp.value
                val camLeft = camRight - DESKTOP_CAMERA_HUD_WIDTH.value.coerceAtMost(desktopCam.maxPanelWidthDp.value)
                val camBottom = vpH.value - desktopCam.panelBottomPaddingDp.value
                val camTop = camBottom - DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value
                val camRect = HudRect(camLeft, camTop, camRight, camBottom)
                assertFalse("Desktop Camera HUD must not overlap left rail", camRect.overlaps(leftRail))
                assertFalse("Desktop Camera HUD must not overlap right rail", camRect.overlaps(rightRail))
            }
        }
    }

    @Test
    fun reverseTransitionsClearBoth2dAnd3dHudEditModes() {
        val editingStates = listOf(
            "2D HUD edit mode" to WorldHudOverlayState().enterHud2dEditLayoutMode(),
            "3D HUD edit mode" to WorldHudOverlayState().enterHudEditLayoutMode(),
        )

        for ((label, state) in editingStates) {
            // 1. openTool clears both edit modes for every non-NONE tool
            for (tool in ActiveWorldTool.entries.filter { it != ActiveWorldTool.NONE }) {
                val afterTool = state.openTool(tool)
                assertEquals("$label -> openTool($tool) must activate tool", tool, afterTool.activeTool)
                assertFalse("$label -> openTool($tool) must clear hud2dEditLayoutMode", afterTool.hud2dEditLayoutMode)
                assertFalse("$label -> openTool($tool) must clear hudEditLayoutMode", afterTool.hudEditLayoutMode)
            }

            // toggleTool opening a tool also clears both edit modes
            val afterToggle = state.toggleTool(ActiveWorldTool.QUICK_PREFS)
            assertEquals(ActiveWorldTool.QUICK_PREFS, afterToggle.activeTool)
            assertFalse("$label -> toggleTool must clear hud2dEditLayoutMode", afterToggle.hud2dEditLayoutMode)
            assertFalse("$label -> toggleTool must clear hudEditLayoutMode", afterToggle.hudEditLayoutMode)

            // 2. openPick clears both edit modes
            val afterPick = state.openPick()
            assertTrue("$label -> openPick must set hasSelectedPick", afterPick.hasSelectedPick)
            assertFalse("$label -> openPick must clear hud2dEditLayoutMode", afterPick.hud2dEditLayoutMode)
            assertFalse("$label -> openPick must clear hudEditLayoutMode", afterPick.hudEditLayoutMode)

            // 3. setCameraControlsExpanded(true) clears both edit modes
            val afterCam = state.setCameraControlsExpanded(true)
            assertTrue("$label -> setCameraControlsExpanded(true) must expand camera controls", afterCam.camControlsExpanded)
            assertFalse("$label -> setCameraControlsExpanded(true) must clear hud2dEditLayoutMode", afterCam.hud2dEditLayoutMode)
            assertFalse("$label -> setCameraControlsExpanded(true) must clear hudEditLayoutMode", afterCam.hudEditLayoutMode)

            // 4. setChatMiniFeedExpanded(true) clears both edit modes
            val afterChat = state.setChatMiniFeedExpanded(true)
            assertTrue("$label -> setChatMiniFeedExpanded(true) must expand chat mini-feed", afterChat.chatMiniFeedExpanded)
            assertFalse("$label -> setChatMiniFeedExpanded(true) must clear hud2dEditLayoutMode", afterChat.hud2dEditLayoutMode)
            assertFalse("$label -> setChatMiniFeedExpanded(true) must clear hudEditLayoutMode", afterChat.hudEditLayoutMode)
        }
    }

    @Test
    fun enterAndExitHudEditLayoutModeClears2dEditModeAndConflictingOverlays() {
        val initial = WorldHudOverlayState(
            activeTool = ActiveWorldTool.QUICK_PREFS,
            hasSelectedPick = true,
            camControlsExpanded = true,
            showHoverPopover = true,
            hudMenuOpen = true,
            hud2dEditLayoutMode = true,
            diagnosticPickMode = true,
            chatMiniFeedExpanded = true,
        )

        val editing3d = initial.enterHudEditLayoutMode()
        assertTrue(editing3d.hudEditLayoutMode)
        assertFalse("Entering 3D HUD adjust must clear hud2dEditLayoutMode", editing3d.hud2dEditLayoutMode)
        assertEquals(ActiveWorldTool.NONE, editing3d.activeTool)
        assertFalse(editing3d.hasSelectedPick)
        assertFalse(editing3d.camControlsExpanded)
        assertFalse(editing3d.showHoverPopover)
        assertFalse(editing3d.hudMenuOpen)
        assertFalse(editing3d.diagnosticPickMode)
        assertFalse(editing3d.chatMiniFeedExpanded)
        assertTrue(editing3d.anyTransientOverlayOpen)

        val exited = editing3d.exitHudEditLayoutMode()
        assertFalse(exited.hudEditLayoutMode)
        assertFalse(exited.anyTransientOverlayOpen)
    }

    @Test
    fun shouldShowHud2dSnapGridOverlaySuppressesGridWhenConflictingOverlaysAreActive() {
        assertTrue(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
            ),
        )
        assertFalse(shouldShowHud2dSnapGridOverlay(zenMode = true, hud2dEditLayoutMode = true))
        assertFalse(shouldShowHud2dSnapGridOverlay(zenMode = false, hud2dEditLayoutMode = false))
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                hudEditLayoutMode = true,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                activeTool = ActiveWorldTool.QUICK_PREFS,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                hasSelectedPick = true,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                chatMiniFeedExpanded = true,
            ),
        )
    }

    @Test
    fun oneHandedUnifiedSolverWithReleaseKeysAndMcpKillSwitchPreventsBannerAndSoundRadarOverlap() {
        val viewportWidth = 390f
        val viewportHeight = 844f
        val systemTopInsetDp = computeHudTopClearance(0.dp).value
        val bannerHeightDp = HUD_MIN_TOP_BANNER_HEIGHT.value

        for (mode in listOf(OneHandedHudMode.RIGHT_THUMB, OneHandedHudMode.LEFT_THUMB)) {
            val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = mode)
            for (showTopEssentialsBar in listOf(true, false)) {
                val withoutReleaseKeys = requireNotNull(
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = viewportWidth,
                        viewportHeightDp = viewportHeight,
                        layoutSettings = layoutSettings,
                        chatBarVisible = true,
                        bannerActive = true,
                        bannerHeightDp = bannerHeightDp,
                        mcpKillSwitchVisible = true,
                        zenMode = false,
                        showTopEssentialsBar = showTopEssentialsBar,
                        releaseKeysVisible = false,
                        systemTopInsetDp = systemTopInsetDp,
                        systemBottomInsetDp = 0f,
                    ),
                )
                val solved = requireNotNull(
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = viewportWidth,
                        viewportHeightDp = viewportHeight,
                        layoutSettings = layoutSettings,
                        chatBarVisible = true,
                        bannerActive = true,
                        bannerHeightDp = bannerHeightDp,
                        mcpKillSwitchVisible = true,
                        zenMode = false,
                        showTopEssentialsBar = showTopEssentialsBar,
                        releaseKeysVisible = true,
                        systemTopInsetDp = systemTopInsetDp,
                        systemBottomInsetDp = 0f,
                    ),
                )
                val label = "390x844 $mode topEssentials=$showTopEssentialsBar"

                if (showTopEssentialsBar) {
                    // Adding Release Keys chip grows the utility rail by 48dp chip + 6dp spacing = 54dp.
                    assertEquals(
                        "Release Keys chip must increase utility rail height by 54dp ($label)",
                        54f,
                        solved.utilityRailBounds.height - withoutReleaseKeys.utilityRailBounds.height,
                        0.01f,
                    )
                    assertTrue(
                        "Release Keys chip must raise thumbDockTopY above the without-Release-Keys rail ($label)",
                        solved.thumbDockTopY < withoutReleaseKeys.thumbDockTopY,
                    )
                } else {
                    // When Top Essentials is hidden, Release Keys is suppressed and restore controls replace core essentials.
                    assertEquals(
                        "Hidden Top Essentials rail height must match resolveOneHandedUtilityRailSpec ($label)",
                        withoutReleaseKeys.utilityRailBounds.height,
                        solved.utilityRailBounds.height,
                        0.01f,
                    )
                }

                val banner = requireNotNull(solved.bannerBounds)
                val chatBar = requireNotNull(solved.chatBarBounds)
                assertFalse(
                    "Top banner must not overlap live utility rail ($label): banner=$banner rail=${solved.utilityRailBounds}",
                    banner.overlaps(solved.utilityRailBounds),
                )
                assertFalse(
                    "Top banner must not overlap action cluster ($label)",
                    banner.overlaps(solved.actionClusterBounds),
                )
                assertFalse(
                    "Top banner must not overlap movement pad ($label)",
                    banner.overlaps(solved.movementPadBounds),
                )
                assertTrue(
                    "Top banner must clear live utility rail by >= 8dp ($label), gap=${banner.verticalGapTo(solved.utilityRailBounds)}",
                    banner.verticalGapTo(solved.utilityRailBounds) >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f,
                )

                val obstacles = collectSoundRadarHudObstacles(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    thumbstickPlacement = ThumbstickPlacement.LEFT,
                    effectiveOneHandedMode = mode,
                    movementPadVisible = true,
                    actionClusterVisible = true,
                    oneHandedGeometry = solved,
                )
                assertTrue(
                    "Sound Radar obstacles must include solved utilityRailBounds ($label)",
                    solved.utilityRailBounds in obstacles,
                )
                assertTrue(
                    "Sound Radar obstacles must include solved bannerBounds ($label)",
                    banner in obstacles,
                )

                val overlayOriginY = systemTopInsetDp
                val overlayHeight = viewportHeight - overlayOriginY - (viewportHeight - chatBar.top)
                val radarLayout = computeSoundRadarObstacleAwareLayout(
                    overlayWidthDp = viewportWidth,
                    overlayHeightDp = overlayHeight,
                    overlayOriginXdp = 0f,
                    overlayOriginYdp = overlayOriginY,
                    showRadarRing = true,
                    obstacleRects = obstacles,
                )

                val pillHeight = 40f
                val leftWidth = radarLayout.leftEdgeMaxPillWidthDp.coerceAtMost(156f)
                val rightWidth = radarLayout.rightEdgeMaxPillWidthDp.coerceAtMost(156f)
                val probeCenterYs = listOf(
                    (solved.utilityRailBounds.top - overlayOriginY).coerceIn(20f, overlayHeight - 20f),
                    (banner.top + banner.height * 0.5f - overlayOriginY).coerceIn(20f, overlayHeight - 20f),
                    overlayHeight * 0.25f,
                )
                val leftRequests = probeCenterYs.mapIndexed { idx, y ->
                    SoundRadarPillLayoutRequest(index = idx, widthDp = leftWidth, heightDp = pillHeight, desiredCenterYDp = y)
                }
                val rightRequests = probeCenterYs.mapIndexed { idx, y ->
                    SoundRadarPillLayoutRequest(index = idx, widthDp = rightWidth, heightDp = pillHeight, desiredCenterYDp = y)
                }
                val placedLeft = placeSoundRadarEdgePills(
                    requests = leftRequests,
                    safeIntervals = radarLayout.leftEdgeSafeIntervals,
                    isLeft = true,
                    overlayWidthDp = viewportWidth,
                )
                val placedRight = placeSoundRadarEdgePills(
                    requests = rightRequests,
                    safeIntervals = radarLayout.rightEdgeSafeIntervals,
                    isLeft = false,
                    overlayWidthDp = viewportWidth,
                )
                val allPlacedViewportRects = (placedLeft + placedRight).map { placed ->
                    HudRect(
                        left = placed.boundsLocal.left,
                        top = placed.boundsLocal.top + overlayOriginY,
                        right = placed.boundsLocal.right,
                        bottom = placed.boundsLocal.bottom + overlayOriginY,
                    )
                }
                assertTrue("Expected at least one Sound Radar pill to fit in safe intervals ($label)", allPlacedViewportRects.isNotEmpty())
                for (pill in allPlacedViewportRects) {
                    assertFalse(
                        "Sound Radar pill must not overlap live utility rail ($label): pill=$pill rail=${solved.utilityRailBounds}",
                        pill.overlaps(solved.utilityRailBounds),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap top banner ($label): pill=$pill banner=$banner",
                        pill.overlaps(banner),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap action cluster ($label): pill=$pill action=${solved.actionClusterBounds}",
                        pill.overlaps(solved.actionClusterBounds),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap movement pad ($label): pill=$pill pad=${solved.movementPadBounds}",
                        pill.overlaps(solved.movementPadBounds),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap chat bar ($label): pill=$pill chat=$chatBar",
                        pill.overlaps(chatBar),
                    )
                }
            }
        }

        // Edge case 1: OneHandedHudMode.OFF and foldable postures disable one-handed geometry (return null).
        assertNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = OneHandedHudMode.OFF),
                releaseKeysVisible = true,
            ),
        )
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 520, bottom = 1200),
            isSeparating = true,
        )
        assertNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
                posture = bookPosture,
                releaseKeysVisible = true,
            ),
        )

        // Edge case 2: Short viewport still clamps utilityRailBounds height to maxUtilityRailHeightDp
        // when both mcpKillSwitchVisible and releaseKeysVisible are active.
        val shortSolved = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 500f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
                chatBarVisible = true,
                bannerActive = true,
                bannerHeightDp = bannerHeightDp,
                mcpKillSwitchVisible = true,
                showTopEssentialsBar = true,
                releaseKeysVisible = true,
                systemTopInsetDp = systemTopInsetDp,
            ),
        )
        assertTrue(
            "Utility rail height (${shortSolved.utilityRailBounds.height}) must clamp to maxUtilityRailHeightDp (${shortSolved.maxUtilityRailHeightDp})",
            shortSolved.utilityRailBounds.height <= shortSolved.maxUtilityRailHeightDp + 0.01f,
        )
        val shortBanner = requireNotNull(shortSolved.bannerBounds)
        assertFalse(
            "Banner must not overlap clamped utility rail on short 360x500dp viewport",
            shortBanner.overlaps(shortSolved.utilityRailBounds),
        )
    }

    @Test
    fun solveTopSlotsScalesStandardTopEndBoundsAcrossTopEssentialsScales() {
        val scaleExpectations = listOf(
            0.75f to 48.0f,
            1.00f to 48.0f,
            1.25f to 60.0f,
            1.40f to 67.2f,
        )

        for ((scale, expectedSizeDp) in scaleExpectations) {
            val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale)

            // Standard mode without MCP kill switch: single Zen toggle button.
            val standardSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                zenMode = false,
                mcpKillSwitchVisible = false,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Standard topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                standardSolved.topEndBounds.height,
                0.01f,
            )
            assertEquals(
                "Standard topEndBounds.width must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                standardSolved.topEndBounds.width,
                0.01f,
            )
            val standardTopStart = requireNotNull(standardSolved.topStartBounds)
            assertFalse(
                "Standard topStart must not overlap scaled topEnd at ${scale}x",
                standardTopStart.overlaps(standardSolved.topEndBounds),
            )

            // Landscape viewport with default MCP kill switch (112dp) + scaled Zen toggle.
            val landscapeSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 840f,
                viewportHeightDp = 480f,
                zenMode = false,
                mcpKillSwitchVisible = true,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Landscape topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                landscapeSolved.topEndBounds.height,
                0.01f,
            )
            assertEquals(
                "Landscape topEndBounds.width must reflect scaled zen toggle at ${scale}x",
                112f + 8f + expectedSizeDp,
                landscapeSolved.topEndBounds.width,
                0.01f,
            )
            assertFalse(
                "Landscape topStart must not overlap scaled topEnd at ${scale}x",
                requireNotNull(landscapeSolved.topStartBounds).overlaps(landscapeSolved.topEndBounds),
            )

            // Standard mode with narrow MCP kill switch width: floored at expectedSizeDp.
            val narrowMcpSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                zenMode = false,
                mcpKillSwitchVisible = true,
                mcpKillSwitchWidthDp = 40f,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Narrow MCP topEndBounds.width must floor MCP chip at ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp * 2f + 8f,
                narrowMcpSolved.topEndBounds.width,
                0.01f,
            )
            assertEquals(
                "Narrow MCP topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                narrowMcpSolved.topEndBounds.height,
                0.01f,
            )
            assertFalse(
                "Narrow phone topStart must not overlap scaled MCP topEnd at ${scale}x",
                requireNotNull(narrowMcpSolved.topStartBounds).overlaps(narrowMcpSolved.topEndBounds),
            )

            // Zen mode with MCP kill switch: MCP chip (112dp) + mute + bell + zen toggle.
            val zenSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                zenMode = true,
                mcpKillSwitchVisible = true,
                mcpKillSwitchWidthDp = 112f,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Zen mode topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                zenSolved.topEndBounds.height,
                0.01f,
            )
            assertEquals(
                "Zen mode topEndBounds.width must scale mute, bell, and zen toggle at ${scale}x",
                112f + expectedSizeDp * 3f + 8f * 3f,
                zenSolved.topEndBounds.width,
                0.01f,
            )
        }
    }

    @Test
    fun topBannerKeeps8dpGutterFromMinimapAcrossHorizontalPaddingDensitiesAndRightToolbars() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val viewports = listOf(
            640.dp to 360.dp,
            844.dp to 390.dp,
        )
        val paddingSettings = listOf(
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.NONE),
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.COMPACT),
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.COMFORTABLE),
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.SAFE_INSET),
            HudOverlayLayoutSettings.DEFAULT.copy(horizontalPadding = 0.22f),
            HudOverlayLayoutSettings.DEFAULT.copy(horizontalPadding = 0.30f),
        )
        val densities = listOf(DensityProfile.STANDARD, DensityProfile.COMFORTABLE)
        val rightToolbars = listOf(0.dp, 24.dp, 56.dp)

        for ((viewportWidth, viewportHeight) in viewports) {
            for (densityProfile in densities) {
                val densityTokens = LookResolver.densityTokensFor(densityProfile)
                for (layoutSettings in paddingSettings) {
                    val extraHorizontalInset = layoutSettings.overlayExtraHorizontalInsetDp.dp
                    for (rightToolbarClearance in rightToolbars) {
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = viewportWidth,
                            viewportMaxHeightDp = viewportHeight,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 44.dp,
                            isCompactPhone = false,
                            bannerActive = true,
                            camFlyOnTrailingEdge = true,
                            measuredActionClusterHeight = 0.dp,
                            measuredMovementPadHeight = 0.dp,
                            isNarrowActionStack = false,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = 1.0f,
                            extraHorizontalInsetDp = extraHorizontalInset,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            densityTokens = densityTokens,
                            sideToolbarEndClearanceDp = rightToolbarClearance,
                        )
                        val bannerBounds = computeTopBannerBounds(
                            viewportWidthDp = viewportWidth,
                            hudTopClearance = hudTopClearance,
                            topBannerLayout = clearance.topBannerLayout,
                            measuredBannerHeight = 44.dp,
                        )
                        val minimapBounds = computeDefaultMinimapBounds(
                            viewportWidthDp = viewportWidth,
                            viewportHeightDp = viewportHeight,
                            minimapTopClearance = clearance.minimapTopClearance,
                            minimapBudget = clearance.minimapBudget,
                            extraHorizontalInsetDp = extraHorizontalInset,
                            minimapEndPadding = densityTokens.listSpacing,
                            sideToolbarEndClearanceDp = rightToolbarClearance,
                        )
                        val label = "${viewportWidth}x$viewportHeight density=$densityProfile " +
                            "pad=${layoutSettings.horizontalPaddingPercent}% rightToolbar=$rightToolbarClearance"
                        val gutterDp = minimapBounds.left - bannerBounds.right
                        assertTrue(
                            "Top banner must keep >= 8dp horizontal gutter from default minimap ($label): " +
                                "gutter=$gutterDp banner=$bannerBounds minimap=$minimapBounds",
                            gutterDp >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
                        )
                        assertFalse(
                            "Top banner must not overlap default minimap ($label): " +
                                "banner=$bannerBounds minimap=$minimapBounds",
                            bannerBounds.overlaps(minimapBounds),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun topBannerClearsRenderedMinimapAcrossHorizontalPaddingDensitiesAndRightToolbars() {
        val viewports = listOf(640.dp to 360.dp, 844.dp to 390.dp)
        val paddingPercentages = listOf(0, 10, 20, 30)
        val densities = listOf(DensityProfile.STANDARD, DensityProfile.COMFORTABLE)
        val rightToolbarClearances = listOf(0.dp, 48.dp, 64.dp)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)

        for ((width, height) in viewports) {
            for (paddingPercent in paddingPercentages) {
                val extraHudPadH = HudOverlayLayoutSettings(horizontalPadding = paddingPercent / 100f)
                    .overlayExtraHorizontalInsetDp.dp
                for (densityProfile in densities) {
                    val densityTokens = LookResolver.densityTokensFor(densityProfile)
                    for (sideToolbarEndClearance in rightToolbarClearances) {
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = width,
                            viewportMaxHeightDp = height,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 52.dp,
                            isCompactPhone = false,
                            bannerActive = true,
                            camFlyOnTrailingEdge = true,
                            measuredActionClusterHeight = 48.dp,
                            measuredMovementPadHeight = 140.dp,
                            isNarrowActionStack = false,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = 1.0f,
                            extraHorizontalInsetDp = extraHudPadH,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            densityTokens = densityTokens,
                            sideToolbarEndClearanceDp = sideToolbarEndClearance,
                        )
                        val minimapBounds = computeDefaultMinimapBounds(
                            viewportWidthDp = width,
                            viewportHeightDp = height,
                            minimapTopClearance = clearance.minimapTopClearance,
                            minimapBudget = clearance.minimapBudget,
                            extraHorizontalInsetDp = extraHudPadH,
                            minimapEndPadding = densityTokens.listSpacing,
                            sideToolbarEndClearanceDp = sideToolbarEndClearance,
                        )
                        val bannerBounds = computeTopBannerBounds(
                            viewportWidthDp = width,
                            hudTopClearance = hudTopClearance,
                            topBannerLayout = clearance.topBannerLayout,
                            measuredBannerHeight = 52.dp,
                        )
                        val label =
                            "${width.value.toInt()}x${height.value.toInt()} " +
                                "pad=$paddingPercent% $densityProfile rightBar=$sideToolbarEndClearance"

                        assertFalse(
                            "Top banner must not overlap rendered minimap ($label): banner=$bannerBounds minimap=$minimapBounds",
                            bannerBounds.overlaps(minimapBounds),
                        )
                        assertTrue(
                            "Top banner must preserve >= 8dp horizontal gutter from minimap ($label): " +
                                "gap=${bannerBounds.horizontalGapTo(minimapBounds)}",
                            bannerBounds.horizontalGapTo(minimapBounds) >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
                        )
                    }
                }
            }
        }
    }
}

private fun HudRect.verticalGapTo(below: HudRect): Float = below.top - bottom

private fun HudRect.horizontalGapTo(rightward: HudRect): Float = rightward.left - right
