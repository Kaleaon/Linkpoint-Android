package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.mcp.BuiltInRoutines
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Contract tests guarding curated on-device Quick Routines integration across:
 * - QuickPrefsDrawer (top carousel + live progress & Stop banner)
 * - McpControlCenterScreen (Quick Routines card section)
 * - WorldScreen Tools Menu (Quick Routines shortcut chip)
 * - ViewerHost (in-process executeLocalMcpTool + Kill Switch cancellation wiring)
 */
class QuickRoutinesContractTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun quickPrefsDrawerRendersQuickRoutinesAtTopWithSubtitle() {
        val drawer = loadPackage("app", "app.linkpoint.viewer.ui")

        val routinesIdx = drawer.indexOf("QuickRoutinesSection(host = host)")
        val presenceIdx = drawer.indexOf("ThemedSectionTitle(stringResource(UiComponentsR.string.automation_step_presence))")
        assertTrue("QuickPrefsDrawer must render QuickRoutinesSection", routinesIdx >= 0)
        assertTrue("QuickRoutinesSection must appear above Presence controls", routinesIdx < presenceIdx)
        assertTrue(
            "QuickPrefsDrawer must use localized subtitle including Routines",
            drawer.contains("R.string.world_quick_prefs_subtitle"),
        )
    }

    @Test
    fun quickRoutinesSectionPreserves48DpTouchTargetsAndPoliteStatus() {
        val section = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "Routine cards must expose quick_routine_card_ testTag",
            section.contains("testTag(\"quick_routine_card_\${routine.id}\")"),
        )
        assertTrue(
            "Stop button must expose quick_routine_stop_button testTag and >= 48dp height",
            section.contains("testTag(\"quick_routine_stop_button\")") &&
                section.contains("defaultMinSize(minHeight = 48.dp)"),
        )
        assertTrue(
            "Status banners must attach linkpointPoliteStatus for TalkBack",
            section.contains(".linkpointPoliteStatus("),
        )
    }

    @Test
    fun mcpControlCenterIncludesQuickRoutinesCard() {
        val center = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "McpControlCenterScreen must include mcp_quick_routines_card",
            center.contains("testTag(\"mcp_quick_routines_card\")") &&
                center.contains("QuickRoutinesSection("),
        )
    }

    @Test
    fun worldScreenToolsMenuIncludesQuickRoutinesShortcut() {
        // Tools menu extracted from WorldScreen.kt into WorldToolsMenuSheet.kt;
        // the chip now routes via onSelectTool instead of assigning activeTool.
        val toolsMenu = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "Tools Menu must expose world_quick_routines_chip routing to ActiveWorldTool.QUICK_PREFS",
            toolsMenu.contains("testTag(\"world_quick_routines_chip\")") &&
                toolsMenu.contains("onSelectTool(ActiveWorldTool.QUICK_PREFS)"),
        )
    }

    @Test
    fun viewerHostExposesLocalExecutionAndWiresKillSwitchToRoutineRunner() {
        val host = loadPackage("viewer-host", "app.linkpoint.viewer") +
            "\n" + loadPackage("viewer-host", "app.linkpoint.viewer")
        val mcpController = loadPackage("viewer-host", "app.linkpoint.viewer")

        assertTrue(
            "ViewerHost must expose executeLocalMcpTool delegating to mcpPolicy.authorizeAndExecuteTool",
            host.contains("suspend fun executeLocalMcpTool(") &&
                host.contains("mcpPolicy.authorizeAndExecuteTool(") &&
                host.contains("QuickRoutineRunner.DEFAULT_CLIENT_NAME"),
        )
        val killSwitchFn = mcpController
            .substringAfter("fun triggerMcpKillSwitch(")
            .substringBefore("suspend fun executeLocalMcpTool(")
        assertTrue(
            "triggerMcpKillSwitch must halt active Quick Routines immediately",
            killSwitchFn.contains("quickRoutineRunner.onKillSwitchTriggered()"),
        )
    }

    @Test
    fun allBuiltInRoutinesHaveLocalizedPreviewMetadata() {
        for (routine in BuiltInRoutines.ALL) {
            assertNotNull(
                "Built-in routine '${routine.id}' must have a localized name resource",
                LocalizedQuickRoutines.nameResOrNull(routine.id),
            )
            assertNotNull(
                "Built-in routine '${routine.id}' must have a localized summary resource",
                LocalizedQuickRoutines.summaryResOrNull(routine.id),
            )
            routine.steps.forEachIndexed { idx, _ ->
                assertNotNull(
                    "Built-in routine '${routine.id}' step $idx must have a localized label resource",
                    LocalizedQuickRoutines.stepLabelResOrNull(routine.id, idx),
                )
            }
        }
    }
}
