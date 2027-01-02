package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.linkpoint.feature.social.R as FeatureSocialR

class AdaptiveSplitCockpitTest {

    private fun loadPackage(packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSourceAcrossModules(packageName, symbolName = symbolName)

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
                SplitCockpitPane.OBJECTS,
                SplitCockpitPane.PARCEL,
                SplitCockpitPane.SOUND,
            ),
            SplitCockpitPane.entries,
        )
        assertEquals(
            listOf(
                R.string.tab_chat,
                FeatureSocialR.string.tab_people,
                R.string.tab_inventory,
                R.string.tab_map,
                FeatureSocialR.string.shell_split_cockpit_pane_search,
                R.string.tab_outfits,
                R.string.tab_objects,
                R.string.tab_parcel,
                R.string.shell_split_cockpit_pane_sound,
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
        assertTrue(isSplitCockpitEligible(600.dp))
        assertTrue(isSplitCockpitEligible(679.dp))
        assertTrue(isSplitCockpitEligible(839.dp))
        assertFalse(isSplitCockpitEligible(windowWidthDp = 800.dp, windowHeightDp = 360.dp))
        assertTrue(isSplitCockpitEligible(windowWidthDp = 767.dp, windowHeightDp = 1024.dp))
        assertTrue(isSplitCockpitEligible(windowWidthDp = 768.dp, windowHeightDp = 899.dp))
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
        assertFalse(isSplitCockpitEligible(600.dp, 479.dp))
        assertTrue(isSplitCockpitEligible(600.dp, 480.dp))
        assertTrue(isSplitCockpitEligible(840.dp, 480.dp))
        assertTrue(isSplitCockpitEligible(1024.dp, 768.dp))

        // Portrait tablet widths (< 840dp) retain the 0.56f / 0.44f vertical split weights.
        assertEquals(0.56f to 0.44f, splitCockpitWeights(768.dp))
        assertEquals(0.56f to 0.44f, splitCockpitWeights(800.dp))

        // 840dp wide-horizontal clamps 36% (302.4dp) up to the 320dp floor (38.1%).
        val (world840, docked840) = splitCockpitWeights(840.dp)
        assertEquals(520f / 840f, world840, 0.0001f)
        assertEquals(320f / 840f, docked840, 0.0001f)

        // 900dp and 960dp sit in the 36% preferred fraction band (324dp and 345.6dp).
        val (world900, docked900) = splitCockpitWeights(900.dp)
        assertEquals(0.64f, world900, 0.0001f)
        assertEquals(0.36f, docked900, 0.0001f)
        val (world960, docked960) = splitCockpitWeights(960.dp)
        assertEquals(0.64f, world960, 0.0001f)
        assertEquals(0.36f, docked960, 0.0001f)

        // 1280dp caps secondary pane at 420dp (primary gets 860dp).
        val (world1280, docked1280) = splitCockpitWeights(1280.dp)
        assertEquals(860f / 1280f, world1280, 0.0001f)
        assertEquals(420f / 1280f, docked1280, 0.0001f)
    }

    @Test
    fun postRailSplitCockpitWeightsEnforcesBounded320To420DpInWideHorizontal() {
        // 1024dp landscape tablet with 104dp floating start rail -> 920dp post-rail width (36% = 331.2dp).
        val (world1024, docked1024) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 1024f,
            floatingStartInsetDp = 104f,
        )
        assertEquals(1f, world1024 + docked1024, 0.0001f)
        val unobstructedWorld1024 = 1024f * world1024 - 104f
        val dockedWidth1024 = 1024f * docked1024
        assertEquals(920f * (1f - ADAPTIVE_SPLIT_PREFERRED_PANE_FRACTION), unobstructedWorld1024, 0.01f)
        assertEquals(920f * ADAPTIVE_SPLIT_PREFERRED_PANE_FRACTION, dockedWidth1024, 0.01f)

        // 944dp entry width with 104dp floating start rail -> 840dp post-rail width -> clamps up to 320dp floor.
        val (world944, docked944) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 944f,
            floatingStartInsetDp = 104f,
        )
        assertEquals(1f, world944 + docked944, 0.0001f)
        val unobstructedWorld944 = 944f * world944 - 104f
        val dockedWidth944 = 944f * docked944
        assertEquals(520f, unobstructedWorld944, 0.01f)
        assertEquals(320f, dockedWidth944, 0.01f)

        // 1280dp tablet with 108dp start rail (1172dp post-rail) -> caps secondary at 420dp, primary gets 752dp.
        val (world1280, docked1280) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 1280f,
            floatingStartInsetDp = 108f,
        )
        assertEquals(752f, 1280f * world1280 - 108f, 0.01f)
        assertEquals(420f, 1280f * docked1280, 0.01f)

        // 1400dp tablet with 108dp start rail (1292dp post-rail) -> caps secondary at 420dp, primary gets 872dp.
        val (world1400, docked1400) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 1400f,
            floatingStartInsetDp = 108f,
        )
        assertEquals(872f, 1400f * world1400 - 108f, 0.01f)
        assertEquals(420f, 1400f * docked1400, 0.01f)

        // Zero-inset docked-rail shells in WIDE_HORIZONTAL also enforce the 36% / 420dp bounds.
        val (world1024Docked, docked1024Docked) = resolvePostRailSplitCockpitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            containerWidthDp = 1024f,
            floatingStartInsetDp = 0f,
        )
        assertEquals(1024f * 0.64f, 1024f * world1024Docked, 0.01f)
        assertEquals(1024f * 0.36f, 1024f * docked1024Docked, 0.01f)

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

        // Degenerate container widths fall back safely to positive canonical weights.
        for (badWidth in listOf(0f, -100f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val (world, docked) = resolvePostRailSplitCockpitWeights(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                containerWidthDp = badWidth,
                floatingStartInsetDp = 104f,
            )
            assertEquals(SPLIT_COCKPIT_WORLD_WEIGHT, world, 0.0001f)
            assertEquals(SPLIT_COCKPIT_DOCKED_WEIGHT, docked, 0.0001f)
            assertTrue(world > 0f && docked > 0f)
        }

        // Invalid start insets fall back to uncompensated bounded weights (still finite & positive).
        for (badInset in listOf(-16f, 1024f, 1200f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val (world, docked) = resolvePostRailSplitCockpitWeights(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                containerWidthDp = 1024f,
                floatingStartInsetDp = badInset,
            )
            assertEquals(0.64f, world, 0.0001f)
            assertEquals(0.36f, docked, 0.0001f)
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
        assertEquals(ScreenSubViewRegistry.SCREEN_SOUND, resolveSplitCockpitSubViewKey(SplitCockpitPane.SOUND))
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
    fun cockpitOnlyToolsExposeSearchAndSound() {
        assertEquals(
            listOf(SplitCockpitPane.SEARCH, SplitCockpitPane.SOUND),
            COCKPIT_ONLY_TOOLS,
        )
        assertEquals("GRID_SEARCH", SplitCockpitPane.SEARCH.toMoreSubscreenKey())
        assertEquals("SOUND", SplitCockpitPane.SOUND.toMoreSubscreenKey())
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
        val src = loadPackage("app.linkpoint.viewer.ui")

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
        assertTrue(src.contains("SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing)) { AreaSearchPanel(host = host) }"))
        assertTrue(src.contains("SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)"))
        assertTrue(src.contains("SplitCockpitPane.SOUND -> SoundScreen(host)"))
    }

    @Test
    fun rootKeepsImAndGroupTriggersDockedInWorldAndPassesDockedStateThroughWorldViewport() {
        val navEffectsSrc = loadPackage("app.linkpoint.viewer.ui", symbolName = "DeepLinkNavigationEffect")
        val mainEffectsSrc = loadPackage("app.linkpoint.viewer.ui", symbolName = "RootMainNavigationEffects")
        val rootSrc = loadPackage("app.linkpoint.viewer.ui", symbolName = "LinkpointApp")

        val deepLinkHelper =
            navEffectsSrc
                .substringAfter("internal fun DeepLinkNavigationEffect(")
                .substringBefore("internal fun RootPendingNavigationEffects(")
        assertTrue(deepLinkHelper.contains("shouldRouteChatTriggerToDockedCockpit(currentDestination, splitCockpitAvailable)"))
        assertTrue(deepLinkHelper.contains("resolveDeepLinkNavigation("))

        val imEffect = mainEffectsSrc.substringAfter("val imTarget by").substringBefore("val groupTarget by")
        assertTrue(imEffect.contains("DeepLinkNavigationEffect("))
        assertTrue(imEffect.contains("target = imTarget"))
        assertTrue(imEffect.contains("onNavigate = onApplyDeepLinkNavigation") || imEffect.contains("onNavigate = applyDeepLinkNavigation"))

        val groupEffect = mainEffectsSrc.substringAfter("val groupTarget by").substringBefore("val conferenceTarget by")
        assertTrue(groupEffect.contains("DeepLinkNavigationEffect("))
        assertTrue(groupEffect.contains("target = groupTarget"))
        assertTrue(groupEffect.contains("onNavigate = onApplyDeepLinkNavigation") || groupEffect.contains("onNavigate = applyDeepLinkNavigation"))

        val openDockedPaneBlock = rootSrc.substringAfter("val openDockedPane").substringBefore("val worldViewport =")
        assertTrue(openDockedPaneBlock.contains("splitPaneTab = pane"))
        assertTrue(openDockedPaneBlock.contains("splitCockpitFocusNonce++"))

        val viewportBlock = rootSrc.substringAfter("val worldViewport =").substringBefore("val activeContent =")
        assertTrue(viewportBlock.contains("movableContentOf"))
        assertTrue(viewportBlock.contains("isSplitCockpitDocked = isSplitCockpitDocked"))
        assertTrue(viewportBlock.contains("onOpenDockedPane = openDockedPane"))

        val uiSrc = loadPackage("app.linkpoint.viewer.ui")
        assertTrue(uiSrc.contains("internal fun SubViewBarHost("))
        assertTrue(uiSrc.contains("splitMode.isDockedSplitCockpit"))
        assertTrue(uiSrc.contains("splitCockpitWeights(currentWindowClass)"))
        assertTrue(uiSrc.contains("resolveShellDestinationSelection("))
        assertTrue(uiSrc.contains("dockedDestination ="))
    }

    @Test
    fun worldScreenRedirectsSearchAndVoiceToDockedCockpitAndClearsFloatingToolsWhenDocked() {
        val worldSrc = loadPackage("app.linkpoint.viewer.ui")

        assertTrue(worldSrc.contains("isSplitCockpitDocked: Boolean = false"))
        assertTrue(worldSrc.contains("onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null"))
        assertTrue(worldSrc.contains("LaunchedEffect(isSplitCockpitDocked, isDesktopFloatersActive)"))
        assertTrue(
            worldSrc.contains("(isSplitCockpitDocked || isDesktopFloatersActive) && activeTool == ActiveWorldTool.VOICE_MIXER"),
        )
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.SOUND)"))
        assertTrue(worldSrc.contains("onOpenDockedPane(SplitCockpitPane.OBJECTS)"))
        assertTrue(worldSrc.contains("openDocked(SplitCockpitPane.SEARCH)"))
        assertTrue(worldSrc.contains("onOpenMoreDestination(\"AREA_SEARCH\")"))
        assertTrue(worldSrc.contains("ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked && !isDesktopFloatersActive)"))
    }
}
