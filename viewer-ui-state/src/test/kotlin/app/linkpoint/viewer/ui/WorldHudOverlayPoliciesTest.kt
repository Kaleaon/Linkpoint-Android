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
    fun shouldShowWorldDockedOverlayBandRequiresAtLeastOneContentSource() {
        assertFalse(
            "Band must stay hidden when no docked overlay content is active",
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

        val contentCases = listOf(
            "isSeated" to listOf(true, false, false, false),
            "hasQuickTouchBanner" to listOf(false, true, false, false),
            "hasSelectedPick" to listOf(false, false, true, false),
            "dockedViewportHostActive" to listOf(false, false, false, true),
            "all content active" to listOf(true, true, true, true),
        )
        for ((label, flags) in contentCases) {
            assertTrue(
                "Band must show when $label is active and no suppression mode is active",
                shouldShowWorldDockedOverlayBand(
                    zenMode = false,
                    showArPassthroughHud = false,
                    hud2dEditLayoutMode = false,
                    isHidingCaptureOverlaysForSnapshot = false,
                    showSnapshotPreview = false,
                    capturing360 = false,
                    isSeated = flags[0],
                    hasQuickTouchBanner = flags[1],
                    hasSelectedPick = flags[2],
                    dockedViewportHostActive = flags[3],
                ),
            )
        }
    }

    @Test
    fun shouldShowWorldDockedOverlayBandSuppressesForEveryBlockingModeFlag() {
        val blockingCases = listOf(
            "zenMode" to listOf(true, false, false, false, false, false),
            "showArPassthroughHud" to listOf(false, true, false, false, false, false),
            "hud2dEditLayoutMode" to listOf(false, false, true, false, false, false),
            "isHidingCaptureOverlaysForSnapshot" to listOf(false, false, false, true, false, false),
            "showSnapshotPreview" to listOf(false, false, false, false, true, false),
            "capturing360" to listOf(false, false, false, false, false, true),
            "2D edit + snapshot preview" to listOf(false, false, true, false, true, false),
            "snapshot hide + 360 capture" to listOf(false, false, false, true, false, true),
            "all blocking flags" to listOf(true, true, true, true, true, true),
        )

        for ((label, flags) in blockingCases) {
            assertFalse(
                "Band must stay hidden when $label is true even if all docked content is active",
                shouldShowWorldDockedOverlayBand(
                    zenMode = flags[0],
                    showArPassthroughHud = flags[1],
                    hud2dEditLayoutMode = flags[2],
                    isHidingCaptureOverlaysForSnapshot = flags[3],
                    showSnapshotPreview = flags[4],
                    capturing360 = flags[5],
                    isSeated = true,
                    hasQuickTouchBanner = true,
                    hasSelectedPick = true,
                    dockedViewportHostActive = true,
                ),
            )
        }
    }

    @Test
    fun shouldShowDockedViewportHostRequiresDockedToolOrCameraControls() {
        val dockedTool = ActiveWorldTool.entries.first {
            it.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT
        }
        val modalTool = ActiveWorldTool.entries.first {
            it.presentationMode == WorldToolPresentationMode.MODAL_SHEET
        }

        assertFalse(
            "Host must stay inactive when no tool or camera controls are active",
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
            "Host must stay inactive for modal-sheet tools when camera controls are collapsed",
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
            "Host must activate for docked-viewport tools",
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
            "Host must activate when camera controls are expanded",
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
    }

    @Test
    fun shouldShowDockedViewportHostSuppressesForEveryBlockingModeFlag() {
        val dockedTool = ActiveWorldTool.entries.first {
            it.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT
        }
        val blockingCases = listOf(
            "zenMode" to listOf(true, false, false, false, false, false),
            "hasSelectedPick" to listOf(false, true, false, false, false, false),
            "showSnapshotPreview" to listOf(false, false, true, false, false, false),
            "isHidingCaptureOverlaysForSnapshot" to listOf(false, false, false, true, false, false),
            "capturing360" to listOf(false, false, false, false, true, false),
            "hud2dEditLayoutMode" to listOf(false, false, false, false, false, true),
            "capturing360 + hud2dEditLayoutMode" to listOf(false, false, false, false, true, true),
            "all blocking flags" to listOf(true, true, true, true, true, true),
        )

        for ((label, flags) in blockingCases) {
            assertFalse(
                "Host must stay inactive when $label is true",
                shouldShowDockedViewportHost(
                    zenMode = flags[0],
                    hasSelectedPick = flags[1],
                    showSnapshotPreview = flags[2],
                    isHidingCaptureOverlaysForSnapshot = flags[3],
                    capturing360 = flags[4],
                    hud2dEditLayoutMode = flags[5],
                    activeTool = dockedTool,
                    camControlsExpanded = true,
                ),
            )
        }
    }
}
