package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying LTR and RTL physical-space geometry across all 2D HUD helpers:
 * [WorldHudSlotLayout.compute2dSafeArea], [computeProtectedTopEndBounds],
 * [resolveWorldSideToolbarEdgeBandReserves], [WorldHudSlotLayout.computeDefaultClusterBounds],
 * [WorldHudSlotLayout.computeTopBannerBounds], [computeTopBannerBounds],
 * [computeDefaultMinimapBounds], [WorldHudSlotLayout.solve2dClusterLayout],
 * [WorldHudSlotLayout.resolveDragPreview], [collectSoundRadarHudObstacles], and
 * [computeSoundRadarObstacleAwareLayout].
 */
class Hud2dRtlPhysicalGeometryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun compute2dSafeAreaMirrorsTrailingDrawerAndSideRailsInRtl() {
        val ltr = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            trailingDrawerClearanceDp = 360f,
            sideToolbarStartClearanceDp = 64f,
            sideToolbarEndClearanceDp = 72f,
            isRtl = false,
        )
        val defaultLtr = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            trailingDrawerClearanceDp = 360f,
            sideToolbarStartClearanceDp = 64f,
            sideToolbarEndClearanceDp = 72f,
        )
        val rtl = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            trailingDrawerClearanceDp = 360f,
            sideToolbarStartClearanceDp = 64f,
            sideToolbarEndClearanceDp = 72f,
            isRtl = true,
        )

        assertEquals(ltr, defaultLtr)
        // LTR: start rail on physical left (64dp), trailing drawer + edge margin on physical right (368dp).
        assertEquals(64f, ltr.left, 0.01f)
        assertEquals(1024f - 368f, ltr.right, 0.01f)

        // RTL: trailing drawer + edge margin on physical left (368dp), start rail on physical right (64dp).
        assertEquals(368f, rtl.left, 0.01f)
        assertEquals(1024f - 64f, rtl.right, 0.01f)
        assertEquals(1024f - ltr.right, rtl.left, 0.01f)
        assertEquals(1024f - ltr.left, rtl.right, 0.01f)
        assertEquals(ltr.top, rtl.top, 0.01f)
        assertEquals(ltr.bottom, rtl.bottom, 0.01f)
    }

    @Test
    fun compute2dSafeAreaTabletDrawerOnlyLeavesNoRightDeadVoidInRtl() {
        val rtl = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            trailingDrawerClearanceDp = 360f,
            isRtl = true,
        )
        assertTrue("RTL safe area must reserve >= 360dp on physical left ($rtl)", rtl.left >= 360f)
        assertEquals(1024f - 8f, rtl.right, 0.01f)
    }

    @Test
    fun protectedTopEndAndSolverDeflectClusterAtOriginInRtlAcrossViewports() {
        val viewports = listOf(
            390f to 844f,
            844f to 390f,
            1024f to 768f,
        )
        for ((vw, vh) in viewports) {
            val ltrProtected = computeProtectedTopEndBounds(
                viewportWidthDp = vw.dp,
                measuredTopEndWidthDp = 112.dp,
                measuredTopEndHeightDp = 48.dp,
                extraHorizontalPadding = 0.dp,
                extraTopPadding = 0.dp,
                isRtl = false,
            )
            val rtlProtected = computeProtectedTopEndBounds(
                viewportWidthDp = vw.dp,
                measuredTopEndWidthDp = 112.dp,
                measuredTopEndHeightDp = 48.dp,
                extraHorizontalPadding = 0.dp,
                extraTopPadding = 0.dp,
                isRtl = true,
            )

            // Exact horizontal mirror: LTR top-right, RTL top-left.
            assertEquals(vw - 8f - 112f, ltrProtected.left, 0.01f)
            assertEquals(vw - 8f, ltrProtected.right, 0.01f)
            assertEquals(8f, rtlProtected.left, 0.01f)
            assertEquals(120f, rtlProtected.right, 0.01f)
            assertEquals(8f, rtlProtected.top, 0.01f)
            assertEquals(56f, rtlProtected.bottom, 0.01f)

            // Dragging a 120x64 cluster to (0, 0) in RTL deflects with 0% overlap.
            val solvedOrigin = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = vw,
                viewportHeightDp = vh,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.MINIMAP,
                        widthDp = 120f,
                        heightDp = 64f,
                        customPosition = Hud2dClusterPosition(0f, 0f),
                    ),
                ),
                layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                protectedTopEndBounds = rtlProtected,
                isRtl = true,
            )
            val placedOrigin = solvedOrigin.getValue(Hud2dClusterId.MINIMAP).bounds
            assertFalse(
                "Cluster at (0,0) on ${vw}x$vh ($placedOrigin) must not overlap RTL top-end ($rtlProtected)",
                placedOrigin.overlaps(rtlProtected),
            )

            // Empty physical top-right (1, 0) remains usable in RTL.
            val solvedTopRight = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = vw,
                viewportHeightDp = vh,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.MINIMAP,
                        widthDp = 120f,
                        heightDp = 64f,
                        customPosition = Hud2dClusterPosition(1f, 0f),
                    ),
                ),
                layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                protectedTopEndBounds = rtlProtected,
                isRtl = true,
            )
            val placedTopRight = solvedTopRight.getValue(Hud2dClusterId.MINIMAP).bounds
            assertEquals(vw - 8f, placedTopRight.right, 0.01f)
            assertEquals(8f, placedTopRight.top, 0.01f)

            // Drag preview overload also respects RTL and matches solver deflection.
            val preview = WorldHudSlotLayout.resolveDragPreview(
                clusterId = Hud2dClusterId.MINIMAP,
                candidatePosition = Hud2dClusterPosition(0f, 0f),
                clusterWidthDp = 120f,
                clusterHeightDp = 64f,
                viewportWidthDp = vw,
                viewportHeightDp = vh,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.MINIMAP,
                        widthDp = 120f,
                        heightDp = 64f,
                        customPosition = Hud2dClusterPosition(0f, 0f),
                    ),
                ),
                protectedTopEndBounds = rtlProtected,
                isRtl = true,
            )
            assertTrue("Drag preview at (0,0) in RTL should report deflection", preview.wasDeflected)
            assertFalse(
                "Drag preview bounds (${preview.placement.bounds}) must clear RTL top-end ($rtlProtected)",
                preview.placement.bounds.overlaps(rtlProtected),
            )
        }
    }

    @Test
    fun sideToolbarEdgeBandReservesMirrorsRailsInRtlWithoutChangingReservedWidths() {
        val ltr = resolveWorldSideToolbarEdgeBandReserves(
            visible = true,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            leftButtonCount = 3,
            rightButtonCount = 3,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            edgePaddingDp = 8.dp,
            trailingDrawerClearanceDp = 360.dp,
            isRtl = false,
        )
        val rtl = resolveWorldSideToolbarEdgeBandReserves(
            visible = true,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            leftButtonCount = 3,
            rightButtonCount = 3,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            edgePaddingDp = 8.dp,
            trailingDrawerClearanceDp = 360.dp,
            isRtl = true,
        )

        // Logical reserved widths stay identical between LTR and RTL.
        assertEquals(ltr.leftReservedWidthDp.value, rtl.leftReservedWidthDp.value, 0.01f)
        assertEquals(ltr.rightReservedWidthDp.value, rtl.rightReservedWidthDp.value, 0.01f)

        val ltrLeft = requireNotNull(ltr.leftRailBounds)
        val ltrRight = requireNotNull(ltr.rightRailBounds)
        val rtlLeft = requireNotNull(rtl.leftRailBounds)
        val rtlRight = requireNotNull(rtl.rightRailBounds)

        // Left rail (Alignment.CenterStart) mirrors from physical left to physical right.
        assertEquals(1024f - ltrLeft.right, rtlLeft.left, 0.01f)
        assertEquals(1024f - ltrLeft.left, rtlLeft.right, 0.01f)
        assertEquals(ltrLeft.top, rtlLeft.top, 0.01f)
        assertEquals(ltrLeft.bottom, rtlLeft.bottom, 0.01f)

        // Right rail (Alignment.CenterEnd) mirrors from physical right (clear of drawer) to physical left (clear of drawer).
        assertEquals(1024f - ltrRight.right, rtlRight.left, 0.01f)
        assertEquals(1024f - ltrRight.left, rtlRight.right, 0.01f)
        assertEquals(ltrRight.top, rtlRight.top, 0.01f)
        assertEquals(ltrRight.bottom, rtlRight.bottom, 0.01f)
        assertTrue("RTL right rail must clear 360dp drawer on physical left ($rtlRight)", rtlRight.left >= 360f)
    }

    @Test
    fun defaultClusterBoundsAndTopBannerMirrorHorizontallyInRtl() {
        val viewportW = 1024f
        val viewportH = 768f
        val clusters = listOf(
            Hud2dClusterId.TOP_ESSENTIALS,
            Hud2dClusterId.PERF_LAG,
            Hud2dClusterId.MINIMAP,
            Hud2dClusterId.MOVEMENT_PAD,
            Hud2dClusterId.ACTION_CLUSTER,
            Hud2dClusterId.DESKTOP_CAMERA_HUD,
        )
        val bannerLayout = TopBannerSlotLayout(
            maxWidthDp = 320.dp,
            startPaddingDp = 12.dp,
            endPaddingDp = 360.dp,
        )
        for (clusterId in clusters) {
            val ltr = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = clusterId,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = 140f,
                clusterHeightDp = 80f,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                topStartEndPaddingDp = 120f,
                trailingDrawerClearanceDp = 360f,
                sideToolbarStartClearanceDp = 64f,
                sideToolbarEndClearanceDp = 72f,
                topBannerLayout = bannerLayout,
                isRtl = false,
            )
            val rtl = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = clusterId,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = 140f,
                clusterHeightDp = 80f,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                topStartEndPaddingDp = 120f,
                trailingDrawerClearanceDp = 360f,
                sideToolbarStartClearanceDp = 64f,
                sideToolbarEndClearanceDp = 72f,
                topBannerLayout = bannerLayout,
                isRtl = true,
            )
            assertEquals("Mirrored left for $clusterId", viewportW - ltr.right, rtl.left, 0.01f)
            assertEquals("Mirrored right for $clusterId", viewportW - ltr.left, rtl.right, 0.01f)
            assertEquals("Same top for $clusterId", ltr.top, rtl.top, 0.01f)
            assertEquals("Same bottom for $clusterId", ltr.bottom, rtl.bottom, 0.01f)
        }

        val ltrBanner = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            hudTopClearanceDp = 64f,
            topBannerLayout = bannerLayout,
            isRtl = false,
        )
        val rtlBanner = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            hudTopClearanceDp = 64f,
            topBannerLayout = bannerLayout,
            isRtl = true,
        )
        assertEquals(viewportW - ltrBanner.right, rtlBanner.left, 0.01f)
        assertEquals(viewportW - ltrBanner.left, rtlBanner.right, 0.01f)

        val ltrTopLevelBanner = computeTopBannerBounds(
            viewportWidthDp = viewportW.dp,
            hudTopClearance = 64.dp,
            topBannerLayout = bannerLayout,
            isRtl = false,
        )
        val rtlTopLevelBanner = computeTopBannerBounds(
            viewportWidthDp = viewportW.dp,
            hudTopClearance = 64.dp,
            topBannerLayout = bannerLayout,
            isRtl = true,
        )
        assertEquals(viewportW - ltrTopLevelBanner.right, rtlTopLevelBanner.left, 0.01f)
        assertEquals(viewportW - ltrTopLevelBanner.left, rtlTopLevelBanner.right, 0.01f)
    }

    @Test
    fun collectSoundRadarObstaclesAndProjectionAlignInRtlWithTrailingDrawer() {
        val viewportW = 1024f
        val viewportH = 768f
        val drawerClearance = 360f
        val rtlObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            movementPadVisible = true,
            movementPadSizeDp = 140f to 140f,
            actionClusterVisible = true,
            actionClusterSizeDp = 140f to 140f,
            trailingDrawerClearanceDp = drawerClearance,
            isRtl = true,
        )
        assertEquals(2, rtlObstacles.size)
        // Movement Pad (Start) is on physical right in RTL; Action Cluster (End) is on physical left after 360dp drawer.
        val movementPadRect = rtlObstacles.first { it.right > viewportW - 30f }
        val actionClusterRect = rtlObstacles.first { it.left in drawerClearance..(drawerClearance + 20f) }
        assertNotNull(movementPadRect)
        assertNotNull(actionClusterRect)

        // Overlay box in RTL has effectiveEndPad = 360dp on physical left and startPad = 8dp on physical right.
        val overlayWidth = viewportW - drawerClearance - 8f
        val overlayHeight = viewportH - 64f - 64f
        val layout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayWidth,
            overlayHeightDp = overlayHeight,
            overlayOriginXdp = drawerClearance,
            overlayOriginYdp = 64f,
            showRadarRing = true,
            obstacleRects = rtlObstacles,
        )
        // Action cluster starts at local x = 0dp (right against the physical left edge of the overlay box),
        // so the left pill lane must be clipped above actionClusterRect.top - overlayOriginYdp.
        val actionLocalTop = actionClusterRect.top - 64f
        assertTrue(
            "RTL left edge safe intervals (${layout.leftEdgeSafeIntervals}) must stop above action cluster ($actionLocalTop)",
            layout.leftEdgeSafeIntervals.all { it.bottomDp <= actionLocalTop + 0.5f },
        )
        // Movement pad is on the physical right edge of the overlay box,
        // so the right pill lane must be clipped above movementPadRect.top - overlayOriginYdp.
        val movementLocalTop = movementPadRect.top - 64f
        assertTrue(
            "RTL right edge safe intervals (${layout.rightEdgeSafeIntervals}) must stop above movement pad ($movementLocalTop)",
            layout.rightEdgeSafeIntervals.all { it.bottomDp <= movementLocalTop + 0.5f },
        )
    }
}
