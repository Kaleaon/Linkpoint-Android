package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uistate.R as UiStateR
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveSplitCockpitTest {

    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)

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
            listOf(
                UiStateR.string.tab_chat,
                UiStateR.string.tab_people,
                UiStateR.string.tab_inventory,
                UiStateR.string.tab_map,
                UiStateR.string.shell_split_cockpit_pane_search,
                UiStateR.string.tab_outfits,
                UiStateR.string.shell_split_cockpit_pane_voice,
                R.string.tab_objects,
                UiStateR.string.tab_parcel,
                UiStateR.string.shell_split_cockpit_pane_sound,
            ),
            SplitCockpitPane.entries.map { it.labelRes },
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
    fun splitCockpitEligibilityAndWeightsFollowFoldableAndTabletBreakpoints() {
        assertFalse(isSplitCockpitEligible(412.dp))
        assertFalse(isSplitCockpitEligible(599.dp))
        assertFalse(isSplitCockpitEligible(679.dp))
        assertFalse(isSplitCockpitEligible(839.dp))
        assertFalse(isSplitCockpitEligible(windowWidthDp = 800.dp, windowHeightDp = 360.dp))
        assertFalse(isSplitCockpitEligible(windowWidthDp = 767.dp, windowHeightDp = 1024.dp))
        assertFalse(isSplitCockpitEligible(windowWidthDp = 768.dp, windowHeightDp = 899.dp))
        assertTrue(isSplitCockpitEligible(windowWidthDp = 768.dp, windowHeightDp = 1024.dp))
        assertTrue(isSplitCockpitEligible(windowWidthDp = 800.dp, windowHeightDp = 1280.dp))
        assertTrue(isSplitCockpitEligible(840.dp))
        assertTrue(isSplitCockpitEligible(900.dp))
        assertTrue(isSplitCockpitEligible(959.dp))
        assertTrue(isSplitCockpitEligible(960.dp))
        assertTrue(isSplitCockpitEligible(1280.dp))

        // Compact-height landscape phones stay ineligible even at wide widths.
        assertFalse(isSplitCockpitEligible(640.dp, 360.dp))
        assertFalse(isSplitCockpitEligible(800.dp, 360.dp))
        assertFalse(isSplitCockpitEligible(844.dp, 384.dp))
        assertFalse(isSplitCockpitEligible(915.dp, 412.dp))
        assertFalse(isSplitCockpitEligible(600.dp, 480.dp))
        assertTrue(isSplitCockpitEligible(840.dp, 480.dp))
        assertTrue(isSplitCockpitEligible(1024.dp, 768.dp))

        assertEquals(0.56f to 0.44f, splitCockpitWeights(768.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(800.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(840.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(900.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(959.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(960.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(1280.dp))
    }

    @Test
    fun postRailSplitCockpitWeightsCompensatesFloatingStartRailOnlyInWideHorizontal() {
        // 1024dp landscape tablet with 104dp floating start rail -> 920dp post-rail width.
        val (world1024, docked1024) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 1024f,
            floatingStartInsetDp = 104f,
        )
        assertEquals(1f, world1024 + docked1024, 0.0001f)
        val unobstructedWorld1024 = 1024f * world1024 - 104f
        val dockedWidth1024 = 1024f * docked1024
        assertEquals(920f * SPLIT_COCKPIT_WORLD_WEIGHT, unobstructedWorld1024, 0.01f)
        assertEquals(920f * SPLIT_COCKPIT_DOCKED_WEIGHT, dockedWidth1024, 0.01f)

        // 944dp entry width with 104dp floating start rail -> 840dp post-rail width.
        val (world944, docked944) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 944f,
            floatingStartInsetDp = 104f,
        )
        assertEquals(1f, world944 + docked944, 0.0001f)
        val unobstructedWorld944 = 944f * world944 - 104f
        val dockedWidth944 = 944f * docked944
        assertEquals(840f * SPLIT_COCKPIT_WORLD_WEIGHT, unobstructedWorld944, 0.01f)
        assertEquals(840f * SPLIT_COCKPIT_DOCKED_WEIGHT, dockedWidth944, 0.01f)

        // Zero-inset shells keep exact canonical weights.
        assertEquals(
            SPLIT_COCKPIT_WORLD_WEIGHT to SPLIT_COCKPIT_DOCKED_WEIGHT,
            resolvePostRailSplitCockpitWeights(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                containerWidthDp = 1024f,
                floatingStartInsetDp = 0f,
            ),
        )

        // Non-WIDE_HORIZONTAL modes stay unadjusted even with a positive start inset.
        for (mode in listOf(
            SplitCockpitMode.BOOK,
            SplitCockpitMode.TABLETOP,
            SplitCockpitMode.PORTRAIT_STACKED,
            SplitCockpitMode.DESKTOP_FLOATERS,
            SplitCockpitMode.NONE,
        )) {
            assertEquals(
                "Mode $mode must keep canonical base weights",
                SPLIT_COCKPIT_WORLD_WEIGHT to SPLIT_COCKPIT_DOCKED_WEIGHT,
                resolvePostRailSplitCockpitWeights(
                    splitMode = mode,
                    containerWidthDp = 1024f,
                    floatingStartInsetDp = 104f,
                ),
            )
        }

        // Degenerate container or inset bounds fall back safely to positive canonical weights.
        val degenerateCases = listOf(
            0f to 104f,
            -100f to 104f,
            1024f to -16f,
            1024f to 1024f,
            1024f to 1200f,
            Float.NaN to 104f,
            1024f to Float.NaN,
            Float.POSITIVE_INFINITY to 104f,
            1024f to Float.POSITIVE_INFINITY,
        )
        for ((containerWidth, startInset) in degenerateCases) {
            val (world, docked) = resolvePostRailSplitCockpitWeights(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                containerWidthDp = containerWidth,
                floatingStartInsetDp = startInset,
            )
            assertEquals(SPLIT_COCKPIT_WORLD_WEIGHT, world, 0.0001f)
            assertEquals(SPLIT_COCKPIT_DOCKED_WEIGHT, docked, 0.0001f)
            assertTrue(world > 0f && docked > 0f)
        }
    }

    @Test
    fun splitCockpitPaneSubViewMappingCoversAllLiveSubViewBackedPanes() {
        assertEquals(ScreenSubViewRegistry.SCREEN_CHAT, resolveSplitCockpitSubViewKey(SplitCockpitPane.CHAT))
        assertNull(resolveSplitCockpitSubViewKey(SplitCockpitPane.PEOPLE))
        for (tab in PeopleHubTab.entries) {
            assertNull(resolveSplitCockpitSubViewKey(SplitCockpitPane.PEOPLE, tab.name))
        }
        assertEquals(ScreenSubViewRegistry.SCREEN_INVENTORY, resolveSplitCockpitSubViewKey(SplitCockpitPane.INVENTORY))
        assertEquals(ScreenSubViewRegistry.SCREEN_MAP, resolveSplitCockpitSubViewKey(SplitCockpitPane.MAP))
        assertEquals(ScreenSubViewRegistry.SCREEN_SEARCH, resolveSplitCockpitSubViewKey(SplitCockpitPane.SEARCH))
        assertEquals(ScreenSubViewRegistry.SCREEN_OUTFITS, resolveSplitCockpitSubViewKey(SplitCockpitPane.OUTFITS))
        assertEquals(ScreenSubViewRegistry.SCREEN_OBJECTS, resolveSplitCockpitSubViewKey(SplitCockpitPane.OBJECTS))
        assertEquals(ScreenSubViewRegistry.SCREEN_PARCEL, resolveSplitCockpitSubViewKey(SplitCockpitPane.PARCEL))
        assertNull(resolveSplitCockpitSubViewKey(SplitCockpitPane.VOICE))
        assertNull(resolveSplitCockpitSubViewKey(SplitCockpitPane.SOUND))
    }

    @Test
    fun wideRailRoutingUpdatesDockedPaneInPlaceWhileWorldSplitCockpitIsOpen() {
        val dockableCases = listOf(
            NavDestination.CHAT to SplitCockpitPane.CHAT,
            NavDestination.FRIENDS to SplitCockpitPane.PEOPLE,
            NavDestination.INVENTORY to SplitCockpitPane.INVENTORY,
            NavDestination.MAP to SplitCockpitPane.MAP,
            NavDestination.OUTFITS to SplitCockpitPane.OUTFITS,
            NavDestination.OBJECTS to SplitCockpitPane.OBJECTS,
            NavDestination.PARCEL to SplitCockpitPane.PARCEL,
        )
        for ((dest, expectedPane) in dockableCases) {
            val result = resolveShellDestinationSelection(
                tapped = dest,
                currentDestination = NavDestination.WORLD,
                currentSplitPane = SplitCockpitPane.CHAT,
                isSplitCockpitOpen = true,
            )
            assertEquals(NavDestination.WORLD, result.destination)
            assertEquals(expectedPane, result.splitPaneTab)
            assertEquals(dest, expectedPane.toDockedNavDestination())
        }

        // Non-dockable destinations still navigate full-screen even when split cockpit is open.
        for (nonDockable in listOf(NavDestination.RADAR, NavDestination.TRANSACTIONS, NavDestination.MUTE_LIST, NavDestination.MORE)) {
            val result = resolveShellDestinationSelection(
                tapped = nonDockable,
                currentDestination = NavDestination.WORLD,
                currentSplitPane = SplitCockpitPane.CHAT,
                isSplitCockpitOpen = true,
            )
            assertEquals(nonDockable, result.destination)
            assertEquals(SplitCockpitPane.CHAT, result.splitPaneTab)
        }

        // When split cockpit is closed or not on WORLD, rail taps navigate normally.
        val closedResult = resolveShellDestinationSelection(
            tapped = NavDestination.OUTFITS,
            currentDestination = NavDestination.WORLD,
            currentSplitPane = SplitCockpitPane.CHAT,
            isSplitCockpitOpen = false,
        )
        assertEquals(NavDestination.OUTFITS, closedResult.destination)
        assertEquals(SplitCockpitPane.CHAT, closedResult.splitPaneTab)
    }

    @Test
    fun cockpitOnlyToolsExposeSearchVoiceAndSound() {
        assertEquals(
            listOf(SplitCockpitPane.SEARCH, SplitCockpitPane.VOICE, SplitCockpitPane.SOUND),
            COCKPIT_ONLY_TOOLS,
        )
        assertEquals("GRID_SEARCH", SplitCockpitPane.SEARCH.toMoreSubscreenKey())
        assertEquals("SOUND", SplitCockpitPane.SOUND.toMoreSubscreenKey())
        assertNull(SplitCockpitPane.VOICE.toMoreSubscreenKey())
    }

    @Test
    fun chatTriggerRoutingStaysDockedOnlyOnWorldTabWithLargeScreen() {
        assertTrue(shouldRouteChatTriggerToDockedCockpit(NavDestination.WORLD, splitCockpitAvailable = true))
        assertFalse(shouldRouteChatTriggerToDockedCockpit(NavDestination.WORLD, splitCockpitAvailable = false))
        for (otherDest in NavDestination.entries.filter { it != NavDestination.WORLD }) {
            assertFalse(
                "Non-world destination $otherDest should route IM/group triggers to full-screen NavDestination.CHAT",
                shouldRouteChatTriggerToDockedCockpit(otherDest, splitCockpitAvailable = true),
            )
            assertFalse(
                "Non-world destination $otherDest on narrow screen should route IM/group triggers to NavDestination.CHAT",
                shouldRouteChatTriggerToDockedCockpit(otherDest, splitCockpitAvailable = false),
            )
        }
    }

    @Test
    fun splitCockpitPaneBadgeCountMapsChatAndPeopleTabs() {
        val badges = mapOf(NavDestination.CHAT to 3, NavDestination.FRIENDS to 1)
        assertEquals(3, SplitCockpitPane.CHAT.badgeCount(badges))
        assertEquals(1, SplitCockpitPane.PEOPLE.badgeCount(badges))
        assertEquals(0, SplitCockpitPane.SEARCH.badgeCount(badges))
        assertEquals(0, SplitCockpitPane.OBJECTS.badgeCount(badges))
        assertEquals(0, SplitCockpitPane.CHAT.badgeCount(emptyMap()))
    }

    @Test
    fun collapsedHorizontalSplitExpandEndClearanceAppliesOnlyWhenCollapsedInHorizontalModes() {
        val horizontalPadding = 12.dp
        val expectedFloor = SPLIT_COCKPIT_EXPAND_CHIP_MIN_SIZE + horizontalPadding + SPLIT_COCKPIT_EXPAND_HUD_GAP
        val measuredChipWidth = 96.dp
        val expectedMeasured = measuredChipWidth + horizontalPadding + SPLIT_COCKPIT_EXPAND_HUD_GAP

        for (mode in listOf(SplitCockpitMode.WIDE_HORIZONTAL, SplitCockpitMode.BOOK)) {
            assertEquals(
                expectedFloor,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = false,
                    canSplit = true,
                    splitCockpitEnabled = false,
                    splitMode = mode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = 0.dp,
                ),
            )
            assertEquals(
                expectedFloor,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = false,
                    canSplit = true,
                    splitCockpitEnabled = false,
                    splitMode = mode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = 32.dp,
                ),
            )
            assertEquals(
                expectedMeasured,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = false,
                    canSplit = true,
                    splitCockpitEnabled = false,
                    splitMode = mode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = measuredChipWidth,
                ),
            )
            assertEquals(
                0.dp,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = true,
                    canSplit = true,
                    splitCockpitEnabled = false,
                    splitMode = mode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = measuredChipWidth,
                ),
            )
            assertEquals(
                0.dp,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = false,
                    canSplit = false,
                    splitCockpitEnabled = false,
                    splitMode = mode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = measuredChipWidth,
                ),
            )
            assertEquals(
                0.dp,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = false,
                    canSplit = true,
                    splitCockpitEnabled = true,
                    splitMode = mode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = measuredChipWidth,
                ),
            )
        }

        for (nonHorizontalMode in listOf(
            SplitCockpitMode.TABLETOP,
            SplitCockpitMode.PORTRAIT_STACKED,
            SplitCockpitMode.DESKTOP_FLOATERS,
            SplitCockpitMode.NONE,
        )) {
            assertEquals(
                0.dp,
                resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                    isZen = false,
                    canSplit = true,
                    splitCockpitEnabled = false,
                    splitMode = nonHorizontalMode,
                    textButtonHorizontalPadding = horizontalPadding,
                    measuredExpandChipWidth = measuredChipWidth,
                ),
            )
        }
    }

    @Test
    fun adaptiveSplitCockpitRendersAllCorePanesWithThemedToolPanelAndSubViewBarHost() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(src.contains("ThemedToolPanel("))
        assertTrue(src.contains("SubViewBarHost("))
        assertTrue(src.contains("hideOnLcars = false"))
        assertTrue(src.contains("split_cockpit_tools_menu_trigger"))
        assertTrue(src.contains("split_cockpit_tools_menu"))
        assertTrue(src.contains("split_cockpit_expand_fullscreen"))
        assertTrue(src.contains("split_cockpit_collapse"))
        assertTrue(src.contains("COCKPIT_ONLY_TOOLS"))
        assertTrue(src.contains("split_pane_tab_\${pane.name.lowercase()}"))
        assertTrue(src.contains("SplitCockpitPane.CHAT -> ChatScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.PEOPLE -> PeopleHubScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.INVENTORY -> InventoryScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.MAP -> MapScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.SEARCH -> GridSearchScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.VOICE -> Box(Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing)) { VoiceControlsSheet(host = host) }"))
        assertTrue(src.contains("SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing)) { AreaSearchPanel(host = host) }"))
        assertTrue(src.contains("SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.SOUND -> SoundScreen(host)"))
    }

    @Test
    fun rootKeepsImAndGroupTriggersDockedInWorldAndPassesDockedStateThroughWorldViewport() {
        val navEffectsSrc = loadPackage("app", "app.linkpoint.viewer.ui", symbolName = "DeepLinkNavigationEffect")
        val rootSrc = loadPackage("app", "app.linkpoint.viewer.ui", symbolName = "LinkpointApp")

        val deepLinkHelper =
            navEffectsSrc
                .substringAfter("internal fun DeepLinkNavigationEffect(")
                .substringBefore("internal fun RootPendingNavigationEffects(")
        assertTrue(deepLinkHelper.contains("shouldRouteChatTriggerToDockedCockpit(currentDestination, splitCockpitAvailable)"))
        assertTrue(deepLinkHelper.contains("resolveDeepLinkNavigation("))

        val imEffect = rootSrc.substringAfter("val imTarget by").substringBefore("val groupTarget by")
        assertTrue(imEffect.contains("DeepLinkNavigationEffect("))
        assertTrue(imEffect.contains("target = imTarget"))
        assertTrue(imEffect.contains("onNavigate = applyDeepLinkNavigation"))

        val groupEffect = rootSrc.substringAfter("val groupTarget by").substringBefore("val conferenceTarget by")
        assertTrue(groupEffect.contains("DeepLinkNavigationEffect("))
        assertTrue(groupEffect.contains("target = groupTarget"))
        assertTrue(groupEffect.contains("onNavigate = applyDeepLinkNavigation"))

        val viewportBlock = rootSrc.substringAfter("val worldViewport =").substringBefore("val activeContent =")
        assertTrue(viewportBlock.contains("movableContentOf"))
        assertTrue(viewportBlock.contains("isSplitCockpitDocked = isSplitCockpitDocked"))
        assertTrue(viewportBlock.contains("onOpenDockedPane ="))
        assertTrue(viewportBlock.contains("splitPaneTab = pane"))

        val uiSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(uiSrc.contains("internal fun SubViewBarHost("))
        assertTrue(uiSrc.contains("splitMode.isDockedSplitCockpit"))
        assertTrue(uiSrc.contains("splitCockpitWeights(currentWindowClass)"))
        assertTrue(uiSrc.contains("resolveShellDestinationSelection("))
        assertTrue(uiSrc.contains("dockedDestination ="))
    }

    @Test
    fun worldScreenRedirectsSearchAndVoiceToDockedCockpitAndClearsFloatingToolsWhenDocked() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(worldSrc.contains("isSplitCockpitDocked: Boolean = false"))
        assertTrue(worldSrc.contains("onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null"))
        assertTrue(worldSrc.contains("LaunchedEffect(isSplitCockpitDocked, isDesktopFloatersActive)"))
        assertTrue(
            worldSrc.contains("(isSplitCockpitDocked || isDesktopFloatersActive) && activeTool == ActiveWorldTool.VOICE_MIXER"),
        )
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.VOICE)"))
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.OBJECTS)"))
        assertTrue(worldSrc.contains("openDocked(SplitCockpitPane.SEARCH)"))
        assertTrue(worldSrc.contains("onOpenMoreDestination(\"AREA_SEARCH\")"))
        assertTrue(worldSrc.contains("ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked && !isDesktopFloatersActive)"))
    }
}
