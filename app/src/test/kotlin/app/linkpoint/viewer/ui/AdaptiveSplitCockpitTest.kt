package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AdaptiveSplitCockpitTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun splitCockpitPaneIncludesAllCorePanesInTaskOrder() {
        assertEquals(
            listOf(
                SplitCockpitPane.CHAT,
                SplitCockpitPane.PEOPLE,
                SplitCockpitPane.INVENTORY,
                SplitCockpitPane.MAP,
                SplitCockpitPane.SEARCH,
                SplitCockpitPane.OUTFITS,
                SplitCockpitPane.VOICE,
                SplitCockpitPane.OBJECTS,
                SplitCockpitPane.PARCEL,
                SplitCockpitPane.SOUND,
            ),
            SplitCockpitPane.entries,
        )
        assertEquals(
            listOf("Chat", "People", "Inventory", "Map", "Search", "Outfits", "Voice", "Objects", "Parcel", "Sound"),
            SplitCockpitPane.entries.map { it.label },
        )
        assertEquals(
            listOf(
                "split_pane_tab_chat",
                "split_pane_tab_people",
                "split_pane_tab_inventory",
                "split_pane_tab_map",
                "split_pane_tab_search",
                "split_pane_tab_outfits",
                "split_pane_tab_voice",
                "split_pane_tab_objects",
                "split_pane_tab_parcel",
                "split_pane_tab_sound",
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
    fun splitCockpitPaneBadgeCountMapsChatAndPeopleTabs() {
        val badges = mapOf(Tab.CHAT to 3, Tab.PEOPLE to 1)
        assertEquals(3, SplitCockpitPane.CHAT.badgeCount(badges))
        assertEquals(1, SplitCockpitPane.PEOPLE.badgeCount(badges))
        assertEquals(0, SplitCockpitPane.SEARCH.badgeCount(badges))
        assertEquals(0, SplitCockpitPane.OBJECTS.badgeCount(badges))
        assertEquals(0, SplitCockpitPane.CHAT.badgeCount(emptyMap()))
    }

    @Test
    fun adaptiveSplitCockpitRendersAllCorePanesAndPreservesTabSemantics() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveSplitCockpit.kt")

        assertTrue(src.contains("SplitCockpitPane.CHAT -> ChatScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.PEOPLE -> PeopleHubScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.INVENTORY -> InventoryScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.MAP -> MapScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.SEARCH -> GridSearchScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.VOICE -> Box(Modifier.fillMaxSize().padding(10.dp)) { VoiceControlsSheet(host = host) }"))
        assertTrue(src.contains("SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(10.dp)) { AreaSearchPanel(host = host) }"))
        assertTrue(src.contains("SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.SOUND -> SoundScreen(host)"))
        assertTrue(src.contains("LocalTabBadges.current"))
        assertTrue(src.contains("pluralStringResource(R.plurals.shell_tab_unread_count"))
        assertTrue(src.contains("split_pane_tab_badge_\${pane.name.lowercase()}"))
        assertTrue(src.contains("role = Role.Tab"))
        assertTrue(src.contains("split_pane_tab_\${pane.name.lowercase()}"))
    }

    @Test
    fun rootKeepsImAndGroupTriggersDockedInWorldAndPassesDockedStateThroughWorldViewport() {
        val rootSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")

        val imEffect = rootSrc.substringAfter("LaunchedEffect(imTarget)").substringBefore("val groupTarget")
        assertTrue(imEffect.contains("shouldRouteChatTriggerToDockedCockpit(tab, splitCockpitAvailable)"))
        assertTrue(imEffect.contains("resolveDeepLinkNavigation("))
        assertTrue(imEffect.contains("splitCockpitEnabled = true"))
        assertTrue(imEffect.contains("SplitCockpitPane.CHAT"))
        assertTrue(imEffect.contains("destination = nav.destination"))

        val groupEffect = rootSrc.substringAfter("LaunchedEffect(groupTarget)").substringBefore("val debugTab")
        assertTrue(groupEffect.contains("shouldRouteChatTriggerToDockedCockpit(tab, splitCockpitAvailable)"))
        assertTrue(groupEffect.contains("resolveDeepLinkNavigation("))
        assertTrue(groupEffect.contains("splitCockpitEnabled = true"))
        assertTrue(groupEffect.contains("SplitCockpitPane.CHAT"))
        assertTrue(groupEffect.contains("destination = nav.destination"))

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
            worldSrc.contains("isSplitCockpitDocked && activeTool == ActiveWorldTool.VOICE_MIXER"),
        )
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.VOICE)"))
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.OBJECTS)"))
        assertTrue(worldSrc.contains("openDocked(SplitCockpitPane.SEARCH)"))
        assertTrue(worldSrc.contains("onOpenMoreDestination(\"AREA_SEARCH\")"))
        assertTrue(worldSrc.contains("ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked)"))
    }
}
