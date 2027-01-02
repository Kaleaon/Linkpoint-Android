package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockedToolHostWidthTierTest {

    @Test
    fun creativeStudioToolsAreClassifiedSeparatelyFromStandardHudDrawers() {
        val creativeTools = setOf(
            ActiveWorldTool.BUILD_STUDIO,
            ActiveWorldTool.BODY_SHAPE,
            ActiveWorldTool.EEP_EDITOR,
            ActiveWorldTool.OUTFITS,
            ActiveWorldTool.PLACES,
        )
        for (tool in creativeTools) {
            assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, tool.presentationMode)
            assertEquals(
                "$tool must use CREATIVE_STUDIO width tier",
                DockedToolHostWidthTier.CREATIVE_STUDIO,
                tool.dockedWidthTier,
            )
        }
        assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, ActiveWorldTool.SCRIPT_DEBUG.presentationMode)
        assertEquals(
            "SCRIPT_DEBUG must use CONTENT_READER_DRAWER width tier",
            DockedToolHostWidthTier.CONTENT_READER_DRAWER,
            ActiveWorldTool.SCRIPT_DEBUG.dockedWidthTier,
        )
        val standardHudDrawers = listOf(
            ActiveWorldTool.QUICK_PREFS,
            ActiveWorldTool.AO,
            ActiveWorldTool.PHOTOTOOLS,
            ActiveWorldTool.POSER,
            ActiveWorldTool.ANIMATION_EXPLORER,
            ActiveWorldTool.TERRAIN_SCULPT,
        )
        for (tool in standardHudDrawers) {
            assertEquals(
                "$tool must remain on STANDARD_DRAWER width tier",
                DockedToolHostWidthTier.STANDARD_DRAWER,
                tool.dockedWidthTier,
            )
        }
    }

    @Test
    fun phoneViewportsBelow600DpStayOnBottomSheetForCreativeStudio() {
        val phone = computeDockedToolHostLayout(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 915.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, phone.placement)
        assertEquals(388.dp, phone.widthDp)
        assertEquals(0.dp, phone.trailingReservedWidthDp)
        assertEquals(DockedToolHostWidthTier.CREATIVE_STUDIO, phone.widthTier)
    }

    @Test
    fun standardDrawersRemain340DpAcrossAllTabletAndDesktopWidths() {
        for (vw in listOf(600.dp, 700.dp, 840.dp, 1024.dp, 1280.dp, 1440.dp)) {
            val layout = computeDockedToolHostLayout(
                viewportWidthDp = vw,
                viewportHeightDp = 800.dp,
                hudTopClearance = 66.dp,
                widthTier = DockedToolHostWidthTier.STANDARD_DRAWER,
            )
            assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, layout.placement)
            assertEquals("Standard drawer must remain 340.dp at $vw", HUD_DOCKED_SIDE_DRAWER_WIDTH, layout.widthDp)
            assertEquals(360.dp, layout.trailingReservedWidthDp)
        }
    }

    @Test
    fun creativeStudioScalesMonotonicallyAcrossMediumWideAndDesktopWithLiveViewportFloor() {
        val widths = listOf(600.dp, 640.dp, 700.dp, 768.dp, 839.dp, 840.dp, 960.dp, 1024.dp, 1200.dp, 1280.dp, 1440.dp, 1600.dp)
        var prevWidth = 0.dp
        var prevLiveSpan = 0.dp
        for (vw in widths) {
            val layout = computeDockedToolHostLayout(
                viewportWidthDp = vw,
                viewportHeightDp = 800.dp,
                hudTopClearance = 66.dp,
                widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
            )
            assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, layout.placement)
            assertEquals(DockedToolHostWidthTier.CREATIVE_STUDIO, layout.widthTier)
            assertTrue("Width (${layout.widthDp}) must exceed 340.dp at $vw", layout.widthDp > HUD_DOCKED_SIDE_DRAWER_WIDTH)
            assertTrue("Width (${layout.widthDp}) must not exceed 720.dp at $vw", layout.widthDp <= HUD_DOCKED_CREATIVE_STUDIO_MAX_WIDTH)
            assertTrue("Width (${layout.widthDp}) must grow monotonically at $vw", layout.widthDp >= prevWidth)

            val liveSpan = vw - layout.trailingReservedWidthDp
            assertTrue("Live 3D viewport span ($liveSpan) must grow monotonically at $vw", liveSpan >= prevLiveSpan)
            val expectedFloor = if (vw >= HUD_DESKTOP_MIN_WIDTH) {
                HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR
            } else {
                HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR
            }
            assertTrue("Live 3D viewport span ($liveSpan) must stay >= $expectedFloor at $vw", liveSpan >= expectedFloor)

            // Medium and wide panels must clear 320.dp inner content width (after max 32.dp panel padding)
            assertTrue(
                "Inner content width (${layout.widthDp - 32.dp}) must clear 320.dp two-column floor at $vw",
                layout.widthDp - 32.dp >= 320.dp,
            )
            prevWidth = layout.widthDp
            prevLiveSpan = liveSpan
        }

        val tablet700 = computeDockedToolHostLayout(
            viewportWidthDp = 700.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertTrue(
            "700.dp medium tablet width (${tablet700.widthDp}) must be in 384.dp..460.dp",
            tablet700.widthDp in HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MIN_WIDTH..HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MAX_WIDTH,
        )

        val tablet1280 = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertTrue("1280.dp width (${tablet1280.widthDp}) must be in 640.dp..720.dp", tablet1280.widthDp in 640.dp..720.dp)
        assertTrue(
            "1280.dp live 3D viewport (${1280.dp - tablet1280.trailingReservedWidthDp}) must be >= 500.dp",
            1280.dp - tablet1280.trailingReservedWidthDp >= 500.dp,
        )
        // 3+ columns in CompactChromeAdaptiveGrid (minCellSize=156.dp, spacing=8.dp -> >= 484.dp inner width)
        assertTrue(
            "1280.dp inner width (${tablet1280.widthDp - 32.dp}) must support >= 3 columns",
            tablet1280.widthDp - 32.dp >= 484.dp,
        )

        val desktop1440 = computeDockedToolHostLayout(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(HUD_DOCKED_CREATIVE_STUDIO_MAX_WIDTH, desktop1440.widthDp)
    }

    @Test
    fun preferCompactWidthShrinksCreativeStudioToStandardDrawerWidthForPeekInspection() {
        val peek = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
            preferCompactWidth = true,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, peek.placement)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, peek.widthDp)
        assertEquals(360.dp, peek.trailingReservedWidthDp)
    }

    @Test
    fun creativeStudioClampsCleanlyInsideFoldableBookAndTabletopSafePanes() {
        val bookCases = listOf(
            600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900),
            720.dp to HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 900),
        )
        for ((widthDp, hinge) in bookCases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val panes = resolveWorldHudFoldableSafePaneMetrics(
                    posture = posture,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    layoutDirection = direction,
                    density = 1f,
                )
                val creative = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
                    foldableSafePanes = panes,
                )
                val expectedPaneWidth = panes.bottomPaneWidthDp - HUD_DOCKED_SIDE_DRAWER_MARGIN * 2
                assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, creative.placement)
                assertEquals(
                    "Creative studio in BOOK posture ($widthDp $direction) must clamp to bottomPaneWidthDp - horizontalEdge * 2",
                    expectedPaneWidth,
                    creative.widthDp,
                )
                assertTrue(
                    "trailingReservedWidthDp (${creative.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp})",
                    creative.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
            }
        }

        val tabletopPanes = resolveWorldHudFoldableSafePaneMetrics(
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 840, bottom = 410),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            ),
            viewportWidthDp = 840.dp,
            viewportHeightDp = 800.dp,
            density = 1f,
        )
        val tabletopCreative = computeDockedToolHostLayout(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
            foldableSafePanes = tabletopPanes,
        )
        assertEquals(HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MAX_WIDTH, tabletopCreative.widthDp)
        assertTrue(
            "TABLETOP creative studio height must stay within lower pane",
            tabletopCreative.topClearanceDp + tabletopCreative.maxHeightDp + HUD_DOCKED_SIDE_DRAWER_MARGIN <= tabletopPanes.bottomPaneHeightDp,
        )
    }

    @Test
    fun surroundingHudSlotsClearWiderCreativeStudioPanelWithoutOverlap() {
        val studio1280 = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        val topStartWidth = computeTopStartAvailableWidth(
            viewportWidthDp = 1280.dp,
            topStartEndPadding = studio1280.trailingReservedWidthDp,
        )
        assertTrue(topStartWidth >= HUD_PERF_OVERLAY_MIN_WIDTH)
        assertTrue(8.dp + topStartWidth <= 1280.dp - studio1280.trailingReservedWidthDp)

        val bannerLayout = computeTopBannerSlotLayout(
            viewportWidthDp = 1280.dp,
            minimapVisible = false,
            minimapWidthDp = 0.dp,
            trailingOcclusionWidthDp = studio1280.trailingReservedWidthDp,
        )
        assertEquals(studio1280.trailingReservedWidthDp, bannerLayout.endPaddingDp)
        assertTrue(bannerLayout.maxWidthDp >= HUD_TOP_BANNER_MIN_CLEAR_SPAN)

        val cameraPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 62.dp,
            trailingDrawerClearance = studio1280.trailingReservedWidthDp,
        )
        assertEquals(studio1280.trailingReservedWidthDp, cameraPlacement.panelEndPaddingDp)

        val macroBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            bottomPaddingDp = 62.dp,
            trailingDrawerClearance = studio1280.trailingReservedWidthDp,
        )
        assertTrue(macroBounds.right <= 1280f - studio1280.trailingReservedWidthDp.value + 0.5f)
    }

    @Test
    fun contentReaderDrawerTargets480DpOnTabletsWithLiveViewportFloorAndPhoneFallback() {
        val phone = computeDockedToolHostLayout(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 915.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, phone.placement)
        assertEquals(0.dp, phone.trailingReservedWidthDp)
        assertEquals(DockedToolHostWidthTier.CONTENT_READER_DRAWER, phone.widthTier)

        val shortLandscapePhone = computeDockedToolHostLayout(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, shortLandscapePhone.placement)
        assertEquals(0.dp, shortLandscapePhone.trailingReservedWidthDp)

        for (vw in listOf(600.dp, 700.dp, 768.dp, 839.dp, 840.dp, 960.dp, 1024.dp, 1280.dp, 1440.dp)) {
            val layout = computeDockedToolHostLayout(
                viewportWidthDp = vw,
                viewportHeightDp = 800.dp,
                hudTopClearance = 66.dp,
                widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
            )
            assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, layout.placement)
            assertEquals(DockedToolHostWidthTier.CONTENT_READER_DRAWER, layout.widthTier)
            assertTrue("Width (${layout.widthDp}) must exceed 340.dp at $vw", layout.widthDp > HUD_DOCKED_SIDE_DRAWER_WIDTH)
            assertTrue(
                "Width (${layout.widthDp}) must not exceed 480.dp at $vw",
                layout.widthDp <= HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH,
            )
            val liveSpan = vw - layout.trailingReservedWidthDp
            val expectedFloor = if (vw >= HUD_DESKTOP_MIN_WIDTH) {
                HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR
            } else {
                HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR
            }
            assertTrue("Live 3D viewport span ($liveSpan) must stay >= $expectedFloor at $vw", liveSpan >= expectedFloor)
        }

        val tablet1024 = computeDockedToolHostLayout(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
        )
        assertEquals(HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH, tablet1024.widthDp)
        assertEquals(500.dp, tablet1024.trailingReservedWidthDp)

        val tablet1280 = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
        )
        assertEquals(HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH, tablet1280.widthDp)
        assertEquals(500.dp, tablet1280.trailingReservedWidthDp)
        assertTrue(
            "1280.dp live 3D viewport (${1280.dp - tablet1280.trailingReservedWidthDp}) must remain >= 780.dp",
            1280.dp - tablet1280.trailingReservedWidthDp >= 780.dp,
        )
    }

    @Test
    fun preferCompactWidthShrinksContentReaderDrawerToStandardDrawerWidthForPeek() {
        val peek = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
            preferCompactWidth = true,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, peek.placement)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, peek.widthDp)
        assertEquals(360.dp, peek.trailingReservedWidthDp)
    }

    @Test
    fun contentReaderDrawerClampsCleanlyInsideFoldableBookAndTabletopSafePanes() {
        val bookCases = listOf(
            600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900),
            720.dp to HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 900),
        )
        for ((widthDp, hinge) in bookCases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val panes = resolveWorldHudFoldableSafePaneMetrics(
                    posture = posture,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    layoutDirection = direction,
                    density = 1f,
                )
                val readerDrawer = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
                    foldableSafePanes = panes,
                )
                val expectedPaneWidth = panes.bottomPaneWidthDp - HUD_DOCKED_SIDE_DRAWER_MARGIN * 2
                assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, readerDrawer.placement)
                assertEquals(
                    "CONTENT_READER_DRAWER in BOOK posture ($widthDp $direction) must clamp to bottomPaneWidthDp - horizontalEdge * 2",
                    expectedPaneWidth,
                    readerDrawer.widthDp,
                )
                assertTrue(
                    "trailingReservedWidthDp (${readerDrawer.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp})",
                    readerDrawer.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
            }
        }

        val tabletopPanes = resolveWorldHudFoldableSafePaneMetrics(
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 840, bottom = 410),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            ),
            viewportWidthDp = 840.dp,
            viewportHeightDp = 800.dp,
            density = 1f,
        )
        val tabletopReader = computeDockedToolHostLayout(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CONTENT_READER_DRAWER,
            foldableSafePanes = tabletopPanes,
        )
        assertEquals(460.dp, tabletopReader.widthDp)
        assertTrue(
            "TABLETOP content reader drawer height must stay within lower pane",
            tabletopReader.topClearanceDp + tabletopReader.maxHeightDp + HUD_DOCKED_SIDE_DRAWER_MARGIN <= tabletopPanes.bottomPaneHeightDp,
        )
    }
}
