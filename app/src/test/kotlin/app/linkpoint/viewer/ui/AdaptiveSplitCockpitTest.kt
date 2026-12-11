package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveSplitCockpitTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun splitCockpitPaneIncludesAllNineCorePanesInTaskOrder() {
        assertEquals(
            listOf(
                SplitCockpitPane.CHAT,
                SplitCockpitPane.RADAR,
                SplitCockpitPane.FRIENDS,
                SplitCockpitPane.INVENTORY,
                SplitCockpitPane.MAP,
                SplitCockpitPane.GROUPS,
                SplitCockpitPane.SEARCH,
                SplitCockpitPane.OUTFITS,
                SplitCockpitPane.VOICE,
            ),
            SplitCockpitPane.entries,
        )
        assertEquals(
            listOf("Chat", "Radar", "Friends", "Inventory", "Map", "Groups", "Search", "Outfits", "Voice"),
            SplitCockpitPane.entries.map { it.label },
        )
        assertEquals(
            listOf(
                "split_pane_tab_chat",
                "split_pane_tab_radar",
                "split_pane_tab_friends",
                "split_pane_tab_inventory",
                "split_pane_tab_map",
                "split_pane_tab_groups",
                "split_pane_tab_search",
                "split_pane_tab_outfits",
                "split_pane_tab_voice",
            ),
            SplitCockpitPane.entries.map { "split_pane_tab_${it.name.lowercase()}" },
        )
    }

    @Test
    fun chatTriggerRoutingStaysDockedOnlyOnWorldTabWithLargeScreen() {
        assertTrue(shouldRouteChatTriggerToDockedCockpit(Tab.WORLD, splitCockpitAvailable = true))
        assertFalse(shouldRouteChatTriggerToDockedCockpit(Tab.WORLD, splitCockpitAvailable = false))
        for (otherTab in Tab.entries.filter { it != Tab.WORLD }) {
            assertFalse(
                "Non-world tab $otherTab should route IM/group triggers to full-screen Tab.CHAT",
                shouldRouteChatTriggerToDockedCockpit(otherTab, splitCockpitAvailable = true),
            )
            assertFalse(
                "Non-world tab $otherTab on narrow screen should route IM/group triggers to Tab.CHAT",
                shouldRouteChatTriggerToDockedCockpit(otherTab, splitCockpitAvailable = false),
            )
        }
    }

    @Test
    fun adaptiveSplitCockpitRendersAllNinePanesAndPreservesTabSemantics() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveSplitCockpit.kt")

        assertTrue(src.contains("SplitCockpitPane.CHAT -> ChatScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.RADAR -> RadarScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.FRIENDS -> FriendsScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.INVENTORY -> InventoryScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.MAP -> MapScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.GROUPS -> GroupsScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.SEARCH -> Box(Modifier.fillMaxSize().padding(10.dp)) { AreaSearchPanel(host = host) }"))
        assertTrue(src.contains("SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.VOICE -> Box(Modifier.fillMaxSize().padding(10.dp)) { VoiceControlsSheet(host = host) }"))
        assertTrue(src.contains("role = Role.Tab"))
        assertTrue(src.contains("split_pane_tab_\${pane.name.lowercase()}"))
    }

    @Test
    fun rootKeepsImAndGroupTriggersDockedInWorldAndPassesDockedStateThroughWorldViewport() {
        val rootSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")

        val imEffect = rootSrc.substringAfter("LaunchedEffect(imTarget)").substringBefore("val groupTarget")
        assertTrue(imEffect.contains("shouldRouteChatTriggerToDockedCockpit(tab, splitCockpitAvailable)"))
        assertTrue(imEffect.contains("splitCockpitEnabled = true"))
        assertTrue(imEffect.contains("splitPaneTab = SplitCockpitPane.CHAT"))
        assertTrue(imEffect.contains("tab = Tab.CHAT"))

        val groupEffect = rootSrc.substringAfter("LaunchedEffect(groupTarget)").substringBefore("val debugTab")
        assertTrue(groupEffect.contains("shouldRouteChatTriggerToDockedCockpit(tab, splitCockpitAvailable)"))
        assertTrue(groupEffect.contains("splitCockpitEnabled = true"))
        assertTrue(groupEffect.contains("splitPaneTab = SplitCockpitPane.CHAT"))
        assertTrue(groupEffect.contains("tab = Tab.CHAT"))

        val viewportBlock = rootSrc.substringAfter("val worldViewport = remember(host)").substringBefore("val activeContent = remember(host)")
        assertTrue(viewportBlock.contains("movableContentOf"))
        assertTrue(viewportBlock.contains("isSplitCockpitDocked = isSplitCockpitDocked"))
        assertTrue(viewportBlock.contains("onOpenDockedPane ="))
        assertTrue(viewportBlock.contains("splitPaneTab = pane"))
    }

    @Test
    fun worldScreenRedirectsSearchAndVoiceToDockedCockpitAndClearsFloatingToolsWhenDocked() {
        val worldSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        assertTrue(worldSrc.contains("isSplitCockpitDocked: Boolean = false"))
        assertTrue(worldSrc.contains("onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null"))
        assertTrue(worldSrc.contains("LaunchedEffect(isSplitCockpitDocked)"))
        assertTrue(
            worldSrc.contains("activeTool == ActiveWorldTool.AREA_SEARCH || activeTool == ActiveWorldTool.VOICE_MIXER"),
        )
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.VOICE)"))
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.SEARCH)"))
        assertTrue(worldSrc.contains("openDocked(SplitCockpitPane.SEARCH)"))
        assertTrue(worldSrc.contains("ActiveWorldTool.AREA_SEARCH -> if (!isSplitCockpitDocked)"))
        assertTrue(worldSrc.contains("ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked)"))
    }
}
