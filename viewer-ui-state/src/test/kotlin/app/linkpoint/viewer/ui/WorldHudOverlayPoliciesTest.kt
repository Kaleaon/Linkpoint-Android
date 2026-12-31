package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldHudOverlayPoliciesTest {

    @Test
    fun reverseTransitionsClearBoth2dAnd3dHudEditModes() {
        val editingStates = listOf(
            "2D HUD edit mode" to WorldHudOverlayState().enterHud2dEditLayoutMode(),
            "3D HUD edit mode" to WorldHudOverlayState().enterHudEditLayoutMode(),
        )

        for ((label, state) in editingStates) {
            for (tool in ActiveWorldTool.entries.filter { it != ActiveWorldTool.NONE }) {
                val afterTool = state.openTool(tool)
                assertEquals("$label -> openTool($tool) must activate tool", tool, afterTool.activeTool)
                assertFalse("$label -> openTool($tool) must clear hud2dEditLayoutMode", afterTool.hud2dEditLayoutMode)
                assertFalse("$label -> openTool($tool) must clear hudEditLayoutMode", afterTool.hudEditLayoutMode)
            }

            val afterToggle = state.toggleTool(ActiveWorldTool.QUICK_PREFS)
            assertEquals(ActiveWorldTool.QUICK_PREFS, afterToggle.activeTool)
            assertFalse("$label -> toggleTool must clear hud2dEditLayoutMode", afterToggle.hud2dEditLayoutMode)
            assertFalse("$label -> toggleTool must clear hudEditLayoutMode", afterToggle.hudEditLayoutMode)

            val afterPick = state.openPick()
            assertTrue("$label -> openPick must set hasSelectedPick", afterPick.hasSelectedPick)
            assertFalse("$label -> openPick must clear hud2dEditLayoutMode", afterPick.hud2dEditLayoutMode)
            assertFalse("$label -> openPick must clear hudEditLayoutMode", afterPick.hudEditLayoutMode)

            val afterCam = state.setCameraControlsExpanded(true)
            assertTrue("$label -> setCameraControlsExpanded(true) must expand camera controls", afterCam.camControlsExpanded)
            assertFalse("$label -> setCameraControlsExpanded(true) must clear hud2dEditLayoutMode", afterCam.hud2dEditLayoutMode)
            assertFalse("$label -> setCameraControlsExpanded(true) must clear hudEditLayoutMode", afterCam.hudEditLayoutMode)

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
        assertFalse(editing3d.hud2dEditLayoutMode)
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
        assertTrue(shouldShowHud2dSnapGridOverlay(zenMode = false, hud2dEditLayoutMode = true))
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
    fun bannerQueueSelectsParcelObjectHighlightBelowHigherPriorityBanners() {
        assertEquals(
            TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT,
            WorldHudBannerQueue.selectHighestPriority(
                parcelObjectHighlightActive = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.FRIENDS_ONLY,
            WorldHudBannerQueue.selectHighestPriority(
                friendsOnlyActive = true,
                parcelObjectHighlightActive = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT,
            WorldHudBannerQueue.selectHighestPriority(
                parcelObjectHighlightActive = true,
                cameraDecoupled = true,
                landQuotaBannerVisible = true,
            ),
        )
    }

    @Test
    fun shouldShowWorldDockedOverlayBandReturnsFalseWhenNoBandContentIsActive() {
        assertFalse(
            shouldShowWorldDockedOverlayBand(
                zenMode = false,
                showArPassthroughHud = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
                isSeated = false,
                hasQuickTouchBanner = false,
                hasSelectedPick = false,
                dockedViewportHostActive = false,
            ),
        )
    }

    @Test
    fun shouldShowWorldDockedOverlayBandShowsForEachContentSourceAndSuppressesForEveryModeFlag() {
        val contentSources = listOf(
            "isSeated" to {
                shouldShowWorldDockedOverlayBand(
                    zenMode = false,
                    showArPassthroughHud = false,
                    hud2dEditLayoutMode = false,
                    isHidingCaptureOverlaysForSnapshot = false,
                    showSnapshotPreview = false,
                    capturing360 = false,
                    isSeated = true,
                    hasQuickTouchBanner = false,
                    hasSelectedPick = false,
                    dockedViewportHostActive = false,
                )
            },
            "hasQuickTouchBanner" to {
                shouldShowWorldDockedOverlayBand(
                    zenMode = false,
                    showArPassthroughHud = false,
                    hud2dEditLayoutMode = false,
                    isHidingCaptureOverlaysForSnapshot = false,
                    showSnapshotPreview = false,
                    capturing360 = false,
                    isSeated = false,
                    hasQuickTouchBanner = true,
                    hasSelectedPick = false,
                    dockedViewportHostActive = false,
                )
            },
            "hasSelectedPick" to {
                shouldShowWorldDockedOverlayBand(
                    zenMode = false,
                    showArPassthroughHud = false,
                    hud2dEditLayoutMode = false,
                    isHidingCaptureOverlaysForSnapshot = false,
                    showSnapshotPreview = false,
                    capturing360 = false,
                    isSeated = false,
                    hasQuickTouchBanner = false,
                    hasSelectedPick = true,
                    dockedViewportHostActive = false,
                )
            },
            "dockedViewportHostActive" to {
                shouldShowWorldDockedOverlayBand(
                    zenMode = false,
                    showArPassthroughHud = false,
                    hud2dEditLayoutMode = false,
                    isHidingCaptureOverlaysForSnapshot = false,
                    showSnapshotPreview = false,
                    capturing360 = false,
                    isSeated = false,
                    hasQuickTouchBanner = false,
                    hasSelectedPick = false,
                    dockedViewportHostActive = true,
                )
            },
        )
        for ((label, check) in contentSources) {
            assertTrue("Expected band visible when $label is active", check())
        }

        // Every suppression mode flag must hide the band even when all content sources are active.
        assertFalse(
            "zenMode must hide WorldDockedOverlayBand",
            shouldShowWorldDockedOverlayBand(
                zenMode = true,
                showArPassthroughHud = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
                isSeated = true,
                hasQuickTouchBanner = true,
                hasSelectedPick = true,
                dockedViewportHostActive = true,
            ),
        )
        assertFalse(
            "showArPassthroughHud must hide WorldDockedOverlayBand",
            shouldShowWorldDockedOverlayBand(
                zenMode = false,
                showArPassthroughHud = true,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
                isSeated = true,
                hasQuickTouchBanner = true,
                hasSelectedPick = true,
                dockedViewportHostActive = true,
            ),
        )
        assertFalse(
            "hud2dEditLayoutMode must hide WorldDockedOverlayBand",
            shouldShowWorldDockedOverlayBand(
                zenMode = false,
                showArPassthroughHud = false,
                hud2dEditLayoutMode = true,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
                isSeated = true,
                hasQuickTouchBanner = true,
                hasSelectedPick = true,
                dockedViewportHostActive = true,
            ),
        )
        assertFalse(
            "isHidingCaptureOverlaysForSnapshot must hide WorldDockedOverlayBand",
            shouldShowWorldDockedOverlayBand(
                zenMode = false,
                showArPassthroughHud = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = true,
                showSnapshotPreview = false,
                capturing360 = false,
                isSeated = true,
                hasQuickTouchBanner = true,
                hasSelectedPick = true,
                dockedViewportHostActive = true,
            ),
        )
        assertFalse(
            "showSnapshotPreview must hide WorldDockedOverlayBand",
            shouldShowWorldDockedOverlayBand(
                zenMode = false,
                showArPassthroughHud = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = true,
                capturing360 = false,
                isSeated = true,
                hasQuickTouchBanner = true,
                hasSelectedPick = true,
                dockedViewportHostActive = true,
            ),
        )
        assertFalse(
            "capturing360 must hide WorldDockedOverlayBand",
            shouldShowWorldDockedOverlayBand(
                zenMode = false,
                showArPassthroughHud = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = true,
                isSeated = true,
                hasQuickTouchBanner = true,
                hasSelectedPick = true,
                dockedViewportHostActive = true,
            ),
        )
    }

    @Test
    fun shouldShowDockedViewportHostGatesOnToolPresentationCameraAndSuppressionFlags() {
        val dockedTool = ActiveWorldTool.entries.first {
            it.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT
        }
        val modalTool = ActiveWorldTool.entries.first {
            it.presentationMode == WorldToolPresentationMode.MODAL_SHEET
        }

        assertFalse(
            "No docked tool and collapsed camera controls must keep docked host inactive",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = ActiveWorldTool.NONE,
                camControlsExpanded = false,
            ),
        )
        assertFalse(
            "Modal-sheet tools must not activate docked viewport host",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = modalTool,
                camControlsExpanded = false,
            ),
        )
        assertTrue(
            "Docked viewport tool must activate docked host when unobstructed",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = dockedTool,
                camControlsExpanded = false,
            ),
        )
        assertTrue(
            "Expanded camera controls must activate docked host when unobstructed",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = ActiveWorldTool.NONE,
                camControlsExpanded = true,
            ),
        )

        // Every suppression flag must deactivate dockedViewportHostActive for both docked tools and camera controls.
        assertFalse(
            "zenMode must suppress dockedViewportHostActive",
            shouldShowDockedViewportHost(
                zenMode = true,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = dockedTool,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            "hasSelectedPick must suppress dockedViewportHostActive",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = true,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = dockedTool,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            "showSnapshotPreview must suppress dockedViewportHostActive",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = true,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = dockedTool,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            "isHidingCaptureOverlaysForSnapshot must suppress dockedViewportHostActive",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = true,
                capturing360 = false,
                hud2dEditLayoutMode = false,
                activeTool = dockedTool,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            "capturing360 must suppress dockedViewportHostActive",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = true,
                hud2dEditLayoutMode = false,
                activeTool = dockedTool,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            "hud2dEditLayoutMode must suppress dockedViewportHostActive",
            shouldShowDockedViewportHost(
                zenMode = false,
                hasSelectedPick = false,
                showSnapshotPreview = false,
                isHidingCaptureOverlaysForSnapshot = false,
                capturing360 = false,
                hud2dEditLayoutMode = true,
                activeTool = dockedTool,
                camControlsExpanded = true,
            ),
        )
    }
}
