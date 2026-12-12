package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral, contrast, and contract tests for the measured 3D HUD slot coordinator,
 * mutually exclusive transient overlay state, Back dismissal order, unified [ThemedHudSurface]
 * adoption across all 17 layout packs, and 48dp minimum touch target compliance.
 */
class WorldHudCoordinatorTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun computeHudTopClearancePreventsOverlapAcrossAllTopStackHeights() {
        // Before first layout pass (0dp measured), clearance still clears the 58dp top-end controls + 8dp gutter.
        assertEquals(66.dp, computeHudTopClearance(0.dp))

        // Compact essentials row only (48dp chips + 8dp top padding = 56dp): clears 58dp top-end bar + 8dp gutter.
        val essentialsOnlyBottom = 56.dp
        val essentialsClearance = computeHudTopClearance(essentialsOnlyBottom)
        assertTrue(
            "Drawer top ($essentialsClearance) must clear essentials bar ($essentialsOnlyBottom) by >= 8dp",
            essentialsClearance >= essentialsOnlyBottom + HUD_SLOT_VERTICAL_GUTTER,
        )

        // Performance monitor (116dp) + 6dp gap + essentials row (48dp) + 8dp top padding = 178dp on a 360x780 phone.
        val perfStackBottom = 178.dp
        val perfClearance = computeHudTopClearance(perfStackBottom)
        assertEquals(186.dp, perfClearance)
        assertTrue("Zero overlap with performance monitor stack", perfClearance >= perfStackBottom + 8.dp)

        // Performance monitor + render fallback banner (82dp) + gaps + essentials row = 266dp.
        val perfAndFallbackBottom = 266.dp
        val perfAndFallbackClearance = computeHudTopClearance(perfAndFallbackBottom)
        assertEquals(274.dp, perfAndFallbackClearance)
        assertTrue("Zero overlap with performance + fallback banner stack", perfAndFallbackClearance >= perfAndFallbackBottom + 8.dp)
    }

    @Test
    fun expandingCameraControlsClosesOpenToolDrawerAndPickSheet() {
        val withDrawer = WorldHudOverlayState().openTool(ActiveWorldTool.QUICK_PREFS)
        assertEquals(ActiveWorldTool.QUICK_PREFS, withDrawer.activeTool)
        assertFalse(withDrawer.camControlsExpanded)

        val camExpanded = withDrawer.setCameraControlsExpanded(true)
        assertTrue("Camera controls must expand", camExpanded.camControlsExpanded)
        assertEquals("Expanding camera controls must close open tool drawer", ActiveWorldTool.NONE, camExpanded.activeTool)
        assertFalse("Expanding camera controls must clear pick sheet", camExpanded.hasSelectedPick)
        assertTrue("Expanded camera controls must count toward anyTransientOverlayOpen", camExpanded.anyTransientOverlayOpen)

        val withPick = WorldHudOverlayState().openPick()
        assertTrue(withPick.hasSelectedPick)
        val camFromPick = withPick.setCameraControlsExpanded(true)
        assertTrue(camFromPick.camControlsExpanded)
        assertFalse("Expanding camera controls must close pick sheet", camFromPick.hasSelectedPick)
    }

    @Test
    fun openingToolDrawerOrPickCollapsesCameraControlsAndHoverPopover() {
        val camAndHover = WorldHudOverlayState()
            .setCameraControlsExpanded(true)
            .setHoverPopoverVisible(true)
        assertTrue(camAndHover.camControlsExpanded)
        assertTrue(camAndHover.showHoverPopover)

        for (tool in ActiveWorldTool.entries.filter { it != ActiveWorldTool.NONE }) {
            val afterTool = camAndHover.openTool(tool)
            assertEquals(tool, afterTool.activeTool)
            assertFalse("Opening $tool must collapse camera controls", afterTool.camControlsExpanded)
            assertFalse("Opening $tool must collapse hover popover", afterTool.showHoverPopover)
            assertFalse("Opening $tool must clear selectedPick", afterTool.hasSelectedPick)
        }

        val afterPick = camAndHover.openPick()
        assertTrue(afterPick.hasSelectedPick)
        assertEquals(ActiveWorldTool.NONE, afterPick.activeTool)
        assertFalse("Opening pick sheet must collapse camera controls", afterPick.camControlsExpanded)
        assertFalse("Opening pick sheet must collapse hover popover", afterPick.showHoverPopover)
    }

    @Test
    fun backDismissalClosesHoverPopoverThenCameraControlsAndRestoresViewportFocus() {
        var state = WorldHudOverlayState(
            diagnosticPickMode = true,
            hudEditLayoutMode = true,
            showHoverPopover = true,
            hudMenuOpen = true,
            camControlsExpanded = true,
            hasSelectedPick = true,
            activeTool = ActiveWorldTool.TOOLS_MENU,
        )

        // 1. Diagnostic pick mode
        state = state.dismissTopOverlayOnBack()
        assertFalse(state.diagnosticPickMode)
        assertTrue(state.hudEditLayoutMode)

        // 2. HUD Adjust mode
        state = state.dismissTopOverlayOnBack()
        assertFalse(state.hudEditLayoutMode)
        assertTrue(state.showHoverPopover)

        // 3. Hover popover closes before HUD menu and camera controls
        state = state.dismissTopOverlayOnBack()
        assertFalse(state.showHoverPopover)
        assertTrue(state.hudMenuOpen)
        assertTrue(state.camControlsExpanded)

        // 4. HUD menu
        state = state.dismissTopOverlayOnBack()
        assertFalse(state.hudMenuOpen)
        assertTrue(state.camControlsExpanded)

        // 5. Camera controls panel
        state = state.dismissTopOverlayOnBack()
        assertFalse(state.camControlsExpanded)
        assertTrue(state.hasSelectedPick)

        // 6. Pick sheet
        state = state.dismissTopOverlayOnBack()
        assertFalse(state.hasSelectedPick)
        assertEquals(ActiveWorldTool.TOOLS_MENU, state.activeTool)

        // 7. Tool drawer -> viewport focus restored (no overlays open)
        state = state.dismissTopOverlayOnBack()
        assertEquals(ActiveWorldTool.NONE, state.activeTool)
        assertFalse("No overlays should remain after final Back press", state.anyTransientOverlayOpen)
        assertFalse("BackHandler should disable once all overlays close", state.hasBackDismissibleOverlay)
    }

    @Test
    fun themedHudSurfaceMaintainsWcagAaContrastAcrossAllPalettesAnd17LayoutPacks() {
        val typo = Typography()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)

                // Default pack surface
                val (fg, bg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                val defaultRatio = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    "${palette.key}x${pack.key} default ThemedHudSurface contrast $defaultRatio < 4.5",
                    defaultRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                // Semantic warning/autopilot override (tertiaryContainer)
                val (warnFg, warnBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.tertiary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    containerColorOverride = cs.tertiaryContainer,
                    contentColorOverride = cs.onTertiaryContainer,
                )
                val warnRatio = ColorContrast.contrastRatio(warnFg, warnBg)
                assertTrue(
                    "${palette.key}x${pack.key} tertiaryContainer ThemedHudSurface contrast $warnRatio < 4.5",
                    warnRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                // Semantic error override (errorContainer)
                val (errFg, errBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.error,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    containerColorOverride = cs.errorContainer,
                    contentColorOverride = cs.onErrorContainer,
                )
                val errRatio = ColorContrast.contrastRatio(errFg, errBg)
                assertTrue(
                    "${palette.key}x${pack.key} errorContainer ThemedHudSurface contrast $errRatio < 4.5",
                    errRatio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun worldScreenUsesMeasuredTopClearanceUnifiedTopCenterStackAndExclusiveCameraBackHandling() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        // Top-start HUD stack must measure its rendered height dynamically via onSizeChanged
        assertTrue("WorldScreen must measure top HUD height with onSizeChanged", world.contains(".onSizeChanged { topHudHeightPx = it.height }"))
        assertTrue("WorldScreen must compute hudTopClearance via computeHudTopClearance", world.contains("computeHudTopClearance("))

        // Hardcoded 60.dp, 64.dp, and 112.dp top offsets must be eliminated
        assertFalse("WorldScreen must not hardcode top = 60.dp", world.contains("top = 60.dp"))
        assertFalse("WorldScreen must not hardcode top = 64.dp", world.contains("top = 64.dp"))
        assertFalse("WorldScreen must not hardcode top = 112.dp", world.contains("top = 112.dp"))

        // anyOverlayOpen and BackHandler must include camControlsExpanded
        val anyOverlayBlock = world.substringAfter("val anyOverlayOpen =").substringBefore("val viewportHoldsFocus")
        assertTrue("anyOverlayOpen must include camControlsExpanded", anyOverlayBlock.contains("camControlsExpanded"))

        val backBlock = world.substringAfter("BackHandler(enabled =").substringBefore("val owner = LocalLifecycleOwner.current")
        val hoverIdx = backBlock.indexOf("showHoverPopover ->")
        val menuIdx = backBlock.indexOf("hudMenuOpen ->")
        val camIdx = backBlock.indexOf("camControlsExpanded ->")
        val pickIdx = backBlock.indexOf("selectedPick != null ->")
        assertTrue("BackHandler must dismiss hover popover before HUD menu", hoverIdx in 0 until menuIdx)
        assertTrue("BackHandler must dismiss camControlsExpanded right after hudMenuOpen", menuIdx in 0 until camIdx)
        assertTrue("BackHandler must dismiss camControlsExpanded before selectedPick", camIdx in 0 until pickIdx)

        // Camera controls panel must use ThemedHudSurface and preserve tags
        assertTrue("Camera controls panel must use ThemedHudSurface", world.contains("ThemedHudSurface("))
        assertTrue("world_camera_controls_panel tag must be preserved", world.contains("world_camera_controls_panel"))
        assertTrue("world_cam_controls_toggle tag must be preserved", world.contains("world_cam_controls_toggle"))

        // Quick-touch open sheet button must meet 48dp minimum height
        val quickTouchIdx = world.indexOf("world_quick_touch_open_sheet")
        assertTrue("world_quick_touch_open_sheet must exist", quickTouchIdx >= 0)
        val quickTouchWindow = world.substring((quickTouchIdx - 120).coerceAtLeast(0), quickTouchIdx)
        assertTrue("world_quick_touch_open_sheet must enforce 48.dp minHeight", quickTouchWindow.contains("minHeight = 48.dp"))

        // TopEnd minimap+autopilot column uses measured topClearance and always-on MCP approval card uses hudTopClearance
        val hudFnBody = world.substringAfter("private fun BoxScope.WorldMinimapAndAutopilotHud(")
        assertTrue("WorldMinimapAndAutopilotHud must apply measured topClearance", hudFnBody.contains(".padding(top = topClearance, end = 10.dp)"))
        val approvalBlock = world
            .substringAfter("// Always-reachable live Agent Action Approval Card")
            .substringBefore("// Persistent 3D local chat bar")
        assertTrue("McpApprovalOverlayCard must use measured hudTopClearance", approvalBlock.contains("hudTopClearance"))
        assertTrue("McpApprovalOverlayCard must use computeHudTopClearance(0.dp) in Zen mode", approvalBlock.contains("computeHudTopClearance(0.dp)"))

        // 10 Hz agentPosition collection must stay scoped outside WorldScreen main body
        val worldScreenBody = world.substringAfter("fun WorldScreen(").substringBefore("private fun DirectionalPadButton(")
        assertFalse(
            "WorldScreen body must not collect 10 Hz agentPosition directly",
            worldScreenBody.contains("agentPosition.collectAsState()"),
        )
    }

    @Test
    fun persistentOverlaysAdoptThemedToolChromeAndMeet48DpTouchTargets() {
        val minimap = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldMinimapOverlay.kt")
        val perf = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldPerformanceOverlay.kt")
        val mcp = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/McpHudOverlays.kt")

        // ThemedToolChrome adoption
        assertTrue("WorldMinimapOverlay must use ThemedHudSurface", minimap.contains("ThemedHudSurface("))
        assertTrue("WorldMinimapOverlay zoom/rotate controls must use ThemedHudChip", minimap.contains("ThemedHudChip("))
        assertTrue("WorldMinimapOverlay container must widen to 196.dp", minimap.contains(".width(196.dp)"))
        assertTrue("WorldPerformanceMonitorOverlay must use ThemedHudSurface", perf.contains("ThemedHudSurface("))
        assertTrue("McpHudKillSwitchChip must use ThemedHudChip", mcp.contains("ThemedHudChip("))
        assertTrue("McpApprovalOverlayCard must use ThemedHudSurface", mcp.contains("ThemedHudSurface("))

        // Required testTags preserved
        for (tag in listOf("world_minimap_overlay", "minimap_close_button", "minimap_zoom_button", "minimap_rotate_button", "world_autopilot_strip", "autopilot_stop_button")) {
            assertTrue("WorldMinimapOverlay.kt must preserve testTag $tag", minimap.contains("\"$tag\""))
        }
        assertTrue("WorldPerformanceOverlay.kt must preserve world_performance_monitor_overlay", perf.contains("\"world_performance_monitor_overlay\""))
        assertTrue("McpHudOverlays.kt must preserve world_mcp_kill_switch_chip", mcp.contains("\"world_mcp_kill_switch_chip\""))
        assertTrue("McpHudOverlays.kt must preserve mcp_approval_card", mcp.contains("\"mcp_approval_card\""))

        // 48dp touch targets on minimap and autopilot controls (no 32dp or 36dp undersized buttons remaining)
        assertFalse("WorldMinimapOverlay must not contain undersized 32.dp touch targets", minimap.contains(".size(32.dp)"))
        assertFalse("WorldMinimapOverlay must not contain undersized 36.dp touch targets", minimap.contains("36.dp"))
        for (tag in listOf("minimap_close_button", "minimap_zoom_button", "minimap_rotate_button", "autopilot_stop_button")) {
            val idx = minimap.indexOf("\"$tag\"")
            val snippet = minimap.substring((idx - 140).coerceAtLeast(0), idx)
            assertTrue("$tag must declare 48.dp minimum touch target", snippet.contains("minHeight = 48.dp"))
        }
    }
}
