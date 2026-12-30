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
}
