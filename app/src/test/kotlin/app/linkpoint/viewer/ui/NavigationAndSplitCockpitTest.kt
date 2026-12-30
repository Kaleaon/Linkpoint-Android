package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NavigationAndSplitCockpitTest {

    private fun uiSource(fileName: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $fileName in ${candidates.map { it.absolutePath }}")
        return file.readText()
    }

    @Test
    fun navDestination_hasCanonicalTwelveItemsAndSixCompactItems() {
        assertEquals(12, NavDestination.ALL_ITEMS.size)
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.OUTFITS,
                NavDestination.OBJECTS,
                NavDestination.PARCEL,
                NavDestination.TRANSACTIONS,
                NavDestination.MUTE_LIST,
                NavDestination.MORE,
            ),
            NavDestination.ALL_ITEMS,
        )

        assertEquals(6, NavDestination.PRIMARY_ITEMS.size)
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
            NavDestination.PRIMARY_ITEMS,
        )
        assertEquals(NavDestination.PRIMARY_ITEMS, NavigationLayoutProjection.DEFAULT.wideItems)
        assertEquals(NavDestination.INVENTORY.labelRes, NavDestination.INVENTORY.railLabelRes)
        assertEquals(NavDestination.TRANSACTIONS.labelRes, NavDestination.TRANSACTIONS.railLabelRes)
        assertEquals(NavDestination.MUTE_LIST.labelRes, NavDestination.MUTE_LIST.railLabelRes)

        assertEquals(6, NavDestination.COMPACT_ITEMS.size)
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
            NavDestination.COMPACT_ITEMS,
        )
        assertFalse(NavDestination.RADAR.isCompactPrimary)
        assertTrue(NavDestination.INVENTORY.isCompactPrimary)
        assertFalse(NavDestination.GROUPS.isCompactPrimary)

        assertEquals(4, NavDestination.COMPACT_PIVOT_ITEMS.size)
        assertEquals(
            listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.INVENTORY,
            ),
            NavDestination.COMPACT_PIVOT_ITEMS,
        )
    }

    @Test
    fun navDestination_compactSelectionProjectsSecondaryDestinationsToMore() {
        NavDestination.COMPACT_ITEMS.forEach { primary ->
            assertEquals(primary, primary.compactSelection())
        }
        assertEquals(NavDestination.FRIENDS, NavDestination.RADAR.compactSelection())
        assertEquals(NavDestination.MORE, NavDestination.GROUPS.compactSelection())
        assertNull(NavDestination.RADAR.toCompatMoreSubscreen())
        assertEquals("GROUPS", NavDestination.GROUPS.toCompatMoreSubscreen())
        assertNull(NavDestination.INVENTORY.toCompatMoreSubscreen())
        listOf(
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        ).forEach { secondary ->
            assertEquals(NavDestination.MORE, secondary.compactSelection())
            assertEquals("MORE", secondary.toTelemetryTabName())
            assertTrue(secondary.toCompatMoreSubscreen() != null)
        }
        assertEquals("CHAT", NavDestination.CHAT.toTelemetryTabName())
        assertEquals("PEOPLE", NavDestination.FRIENDS.toTelemetryTabName())
        assertEquals("PEOPLE", NavDestination.RADAR.toTelemetryTabName())
        assertEquals("PEOPLE", NavDestination.GROUPS.toTelemetryTabName())
        assertEquals("MAP", NavDestination.MAP.toTelemetryTabName())
        assertEquals("WORLD", NavDestination.WORLD.toTelemetryTabName())
        assertEquals("MORE", NavDestination.INVENTORY.toTelemetryTabName())
        assertEquals("MORE", NavDestination.MORE.toTelemetryTabName())
        assertNull(NavDestination.WORLD.toCompatMoreSubscreen())
        assertNull(NavDestination.MORE.toCompatMoreSubscreen())
    }

    @Test
    fun navDestination_resolveCompactItemsAndLcarsCodesCoverAllDestinations() {
        assertEquals(NavDestination.COMPACT_ITEMS, NavDestination.resolveCompactItems(null))
        assertEquals(NavDestination.COMPACT_ITEMS, NavDestination.resolveCompactItems(NavDestination.MORE))
        assertEquals(NavDestination.COMPACT_ITEMS, NavDestination.resolveCompactItems(NavDestination.WORLD))

        val swappedMap = NavDestination.resolveCompactItems(NavDestination.MAP)
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
            swappedMap,
        )
        assertEquals(NavDestination.GROUPS, NavDestination.GROUPS.compactSelection(swappedMap))
        assertEquals(NavDestination.MORE, NavDestination.MAP.compactSelection(swappedMap))

        val swappedFriends = NavDestination.resolveCompactItems(NavDestination.FRIENDS)
        assertEquals(NavDestination.MORE, NavDestination.RADAR.compactSelection(swappedFriends))

        assertTrue(LCARS_DESTINATION_CODES.keys.containsAll(NavDestination.ALL_ITEMS))
        assertEquals(NavDestination.entries.size, LCARS_DESTINATION_CODES.values.toSet().size)
        LCARS_DESTINATION_CODES.values.forEach { code -> assertTrue(code.isNotBlank()) }
    }

    @Test
    fun navDestination_fromRouteNameResolvesCanonicalAndLegacyAliases() {
        assertEquals(NavDestination.FRIENDS, NavDestination.fromRouteName("people"))
        assertEquals(NavDestination.FRIENDS, NavDestination.fromRouteName("FRIENDS"))
        assertEquals(NavDestination.GROUPS, NavDestination.fromRouteName("GROUPS"))
        assertEquals(NavDestination.GROUPS, NavDestination.fromRouteName("groups"))
        assertEquals(NavDestination.MUTE_LIST, NavDestination.fromRouteName("BLOCKED"))
        assertEquals(NavDestination.MUTE_LIST, NavDestination.fromRouteName("muted"))
        assertEquals(NavDestination.OBJECTS, NavDestination.fromRouteName("AREA_SEARCH"))
        assertEquals(NavDestination.OBJECTS, NavDestination.fromRouteName("objects"))
        assertEquals(NavDestination.TRANSACTIONS, NavDestination.fromRouteName("L$"))
        assertEquals(NavDestination.TRANSACTIONS, NavDestination.fromRouteName("wallet"))
        assertEquals(NavDestination.PARCEL, NavDestination.fromRouteName("parcel"))
        assertNull(NavDestination.fromRouteName("nonexistent_tab"))
    }

    @Test
    fun resolveDeepLinkNavigation_preservesWorldInSplitViewportAndNavigatesToChatOtherwise() {
        val tabletInWorld = resolveDeepLinkNavigation(
            currentDestination = NavDestination.WORLD,
            isSplitViewport = true,
        )
        assertEquals(NavDestination.WORLD, tabletInWorld.destination)
        assertTrue(tabletInWorld.enableSplitCockpit)
        assertEquals(SplitCockpitPane.CHAT, tabletInWorld.splitPane)
        assertTrue(tabletInWorld.exitZenMode)

        val tabletNotInWorld = resolveDeepLinkNavigation(
            currentDestination = NavDestination.PARCEL,
            isSplitViewport = true,
        )
        assertEquals(NavDestination.CHAT, tabletNotInWorld.destination)
        assertFalse(tabletNotInWorld.enableSplitCockpit)
        assertNull(tabletNotInWorld.splitPane)

        val phoneInWorld = resolveDeepLinkNavigation(
            currentDestination = NavDestination.WORLD,
            isSplitViewport = false,
        )
        assertEquals(NavDestination.CHAT, phoneInWorld.destination)
        assertFalse(phoneInWorld.enableSplitCockpit)
        assertNull(phoneInWorld.splitPane)
        assertNull(phoneInWorld.openDesktopFloaterId)

        val desktopFloatersInWorld = resolveDeepLinkNavigation(
            currentDestination = NavDestination.WORLD,
            isSplitViewport = false,
            desktopFloatersModeActive = true,
        )
        assertEquals(NavDestination.WORLD, desktopFloatersInWorld.destination)
        assertFalse(desktopFloatersInWorld.enableSplitCockpit)
        assertNull(desktopFloatersInWorld.splitPane)
        assertTrue(desktopFloatersInWorld.exitZenMode)
        assertEquals("chat", desktopFloatersInWorld.openDesktopFloaterId)

        val desktopFloatersFromChat = resolveDeepLinkNavigation(
            currentDestination = NavDestination.CHAT,
            isSplitViewport = false,
            desktopFloatersModeActive = true,
        )
        assertEquals(NavDestination.WORLD, desktopFloatersFromChat.destination)
        assertFalse(desktopFloatersFromChat.enableSplitCockpit)
        assertEquals("chat", desktopFloatersFromChat.openDesktopFloaterId)
    }

    @Test
    fun resolveProgrammaticNavigation_routesFloatersAndMoreModalInDesktopModeOnly() {
        assertEquals(
            ProgrammaticNavAction.NavigateDestination(NavDestination.MAP),
            resolveProgrammaticNavigation(
                target = NavDestination.MAP,
                desktopFloatersModeActive = false,
            ),
        )
        assertEquals(
            ProgrammaticNavAction.NavigateDestination(NavDestination.MORE),
            resolveProgrammaticNavigation(
                target = NavDestination.MORE,
                desktopFloatersModeActive = false,
                pendingMoreNavigation = 7L to "PROFILE",
            ),
        )
        assertEquals(
            ProgrammaticNavAction.NavigateDestination(NavDestination.WORLD),
            resolveProgrammaticNavigation(
                target = NavDestination.WORLD,
                desktopFloatersModeActive = true,
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopFloater("map"),
            resolveProgrammaticNavigation(
                target = NavDestination.MAP,
                desktopFloatersModeActive = true,
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopFloater("inventory"),
            resolveProgrammaticNavigation(
                target = NavDestination.INVENTORY,
                desktopFloatersModeActive = true,
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopFloater("friends"),
            resolveProgrammaticNavigation(
                target = NavDestination.FRIENDS,
                desktopFloatersModeActive = true,
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopFloater("radar"),
            resolveProgrammaticNavigation(
                target = NavDestination.RADAR,
                desktopFloatersModeActive = true,
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopFloater(
                floaterId = "profile",
                consumePendingMoreRequestId = 42L,
            ),
            resolveProgrammaticNavigation(
                target = NavDestination.MORE,
                desktopFloatersModeActive = true,
                pendingMoreNavigation = 42L to "PROFILE",
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopMoreModal("ASSET_UPLOAD"),
            resolveProgrammaticNavigation(
                target = NavDestination.MORE,
                desktopFloatersModeActive = true,
                pendingMoreNavigation = 43L to "ASSET_UPLOAD",
            ),
        )
        assertEquals(
            ProgrammaticNavAction.OpenDesktopMoreModal(null),
            resolveProgrammaticNavigation(
                target = NavDestination.MORE,
                desktopFloatersModeActive = true,
                pendingMoreNavigation = null,
            ),
        )
    }

    @Test
    fun splitCockpitPane_exposesUnifiedPeopleAndExpandedCompanionPanes() {
        assertEquals(10, SplitCockpitPane.entries.size)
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
    }

    @Test
    fun computePrimUsageFraction_handlesZeroNegativeAndOverflow() {
        assertEquals(0f, computePrimUsageFraction(10, 0), 0.0001f)
        assertEquals(0f, computePrimUsageFraction(-5, 100), 0.0001f)
        assertEquals(0.5f, computePrimUsageFraction(250, 500), 0.0001f)
        assertEquals(1f, computePrimUsageFraction(600, 500), 0.0001f)
    }

    @Test
    fun navigationLayoutProjection_defaultMatchesCanonicalStaticLists() {
        val projection = NavigationLayoutProjection.DEFAULT
        val expectedPivot = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.INVENTORY,
            NavDestination.GROUPS,
        )
        assertEquals(NavDestination.COMPACT_ITEMS, projection.compactItems)
        assertEquals(NavDestination.PRIMARY_ITEMS, projection.wideItems)
        assertEquals(expectedPivot, projection.pivotItems)
        assertEquals(
            NavDestination.ALL_ITEMS.filterNot { it in expectedPivot },
            projection.overflowItems,
        )
        NavDestination.ALL_ITEMS.forEach { dest ->
            assertEquals(dest.compactSelection(), projection.compactSelectionFor(dest))
        }
    }

    @Test
    fun navigationLayoutProjection_compactSelectionForHandlesCustomAndHiddenDestinations() {
        val promotedRadarAndOutfits = NavigationLayoutProjection(
            compactItems = listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.RADAR,
                NavDestination.OUTFITS,
                NavDestination.MORE,
            ),
        )
        assertEquals(NavDestination.RADAR, promotedRadarAndOutfits.compactSelectionFor(NavDestination.RADAR))
        assertEquals(NavDestination.OUTFITS, promotedRadarAndOutfits.compactSelectionFor(NavDestination.OUTFITS))
        assertEquals(NavDestination.MORE, promotedRadarAndOutfits.compactSelectionFor(NavDestination.FRIENDS))
        assertEquals(NavDestination.MORE, promotedRadarAndOutfits.compactSelectionFor(NavDestination.PARCEL))

        val withoutMore = NavigationLayoutProjection(
            compactItems = listOf(NavDestination.WORLD, NavDestination.CHAT),
        )
        assertEquals(NavDestination.WORLD, withoutMore.compactSelectionFor(NavDestination.OUTFITS))
        assertEquals(NavDestination.CHAT, withoutMore.compactSelectionFor(NavDestination.CHAT))

        val customOrder = promotedRadarAndOutfits.compactItems
        assertEquals(
            NavDestination.OUTFITS,
            stepCompactDestination(NavDestination.RADAR, step = 1, items = customOrder),
        )
        assertEquals(
            NavDestination.CHAT,
            stepCompactDestination(NavDestination.RADAR, step = -1, items = customOrder),
        )
    }

    @Test
    fun allAppShellFiles_useCanonicalNavDestinationAndScrollableRails() {
        val classicShellGroup = listOf(
            "ClassicWinampShell.kt",
            "ClassicWin95Shell.kt",
            "ClassicFrutigerAeroShell.kt",
            "ClassicPspXmbShell.kt",
            "ClassicMacAquaShell.kt",
        )
        listOf(
            "RootNavChromeShells.kt",
            "TerminalWireframeShell.kt",
            "MetroPivotShell.kt",
            "RuleAndRailShell.kt",
            "PressEditorialShell.kt",
            "CompactDockShell.kt",
            "RootLcarsShell.kt",
            "RootOrbitalShell.kt",
            "DesignPackShells.kt",
            "PipBoyConsoleShell.kt",
            "StargateCommandShell.kt",
            "ClassicShells",
            "CanonicalPackShells.kt",
        ).forEach { fileName ->
            val src = when (fileName) {
                "RootLcarsShell.kt" -> uiSource(fileName) + "\n" + uiSource("LcarsSplitFrameSections.kt")
                "ClassicShells" -> classicShellGroup.joinToString("\n", transform = ::uiSource)
                else -> uiSource(fileName)
            }
            assertTrue("$fileName must iterate state.navLayout.wideItems", src.contains("state.navLayout.wideItems"))
            assertTrue("$fileName must project compact bars with state.navLayout.compactItems", src.contains("state.navLayout.compactItems"))
            assertTrue(
                "$fileName must enable verticalScroll or ScrollableShellRail on wide rails",
                src.contains("verticalScroll(rememberScrollState())") || src.contains("ScrollableShellRail("),
            )
            assertFalse("$fileName must not iterate legacy Tab.entries in shells", src.contains("Tab.entries"))
        }
    }

    @Test
    fun parcelAdminScreen_containsPrimMeterAudioControlsAndResidentPicker() {
        val src = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(src.contains("parcel_prim_usage_card"))
        assertTrue(src.contains("parcel_prim_usage_meter"))
        assertTrue(src.contains("computePrimUsageFraction"))
        assertTrue(src.contains("parcel_audio_stream_card"))
        assertTrue(src.contains("parcel_audio_play_stop"))
        assertTrue(src.contains("parcel_audio_volume_slider"))
        assertTrue(src.contains("host.parcelAudio"))
        assertTrue(src.contains("parcel_resident_search"))
        assertTrue(src.contains("buildResidentSuggestions"))
    }

    @Test
    fun dedicatedDestinationScreensAndDeveloperRoutesAreWired() {
        val destSrc = uiSource("DestinationScreens.kt") +
            uiSource("GridConsoleScreen.kt") +
            uiSource("OfflineGridScreen.kt")
        assertTrue(destSrc.contains("fun TransactionsScreen("))
        assertTrue(destSrc.contains("fun OfflineGridScreen("))
        assertTrue(destSrc.contains("fun GridConsoleScreen("))

        val moreSrc = listOf(
            "MoreScreens.kt",
            "MoreHubTileGrid.kt",
            "MetroMoreTileGrid.kt",
            "MoreUtilityRoutes.kt",
        ).joinToString("\n") { uiSource(it) }
        assertTrue(moreSrc.contains("MoreScreen.TRANSACTIONS"))
        assertTrue(moreSrc.contains("MoreScreen.PLACES"))
        assertTrue(moreSrc.contains("MoreScreen.OFFLINE_GRID"))
        assertTrue(moreSrc.contains("MoreScreen.GRID_CONSOLE"))

        val devSrc = uiSource("DeveloperSettingsScreen.kt")
        assertTrue(devSrc.contains("dev_open_offline_grid_button"))
        assertTrue(devSrc.contains("dev_open_grid_console_button"))
    }
}
