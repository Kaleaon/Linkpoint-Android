package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopChromeBadgeAndConnectionTest {

    @Test
    fun resolveDesktopFloaterBadgeCount_mapsCommunicationFloatersAndClampsNegatives() {
        val badges = mapOf(
            NavDestination.CHAT to 7,
            NavDestination.FRIENDS to 3,
            NavDestination.GROUPS to 12,
        )
        assertEquals(7, resolveDesktopFloaterBadgeCount("chat", badges))
        assertEquals(3, resolveDesktopFloaterBadgeCount("friends", badges))
        assertEquals(12, resolveDesktopFloaterBadgeCount("groups", badges))
        assertEquals(12, resolveDesktopFloaterBadgeCount("notices", badges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("inventory", badges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("map", badges))

        val negativeBadges = mapOf(
            NavDestination.CHAT to -4,
            NavDestination.FRIENDS to 0,
            NavDestination.GROUPS to -1,
        )
        assertEquals(0, resolveDesktopFloaterBadgeCount("chat", negativeBadges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("friends", negativeBadges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("groups", negativeBadges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("notices", negativeBadges))

        val floaters = buildDesktopFloatersFromLayout(
            layoutState = null,
            destinationBadges = badges,
        ).associateBy { it.id }
        assertEquals(7, floaters["chat"]?.unreadCount)
        assertEquals(3, floaters["friends"]?.unreadCount)
        assertEquals(12, floaters["groups"]?.unreadCount)
        assertEquals(12, floaters["notices"]?.unreadCount)
        assertEquals(0, floaters["inventory"]?.unreadCount)
    }

    @Test
    fun defaultDesktopDockButtons_disablesHomeFlySitWhenDisconnected() {
        val online = defaultDesktopDockButtons(isConnected = true).associateBy { it.id }
        assertTrue(online.values.all { it.enabled })

        val offline = defaultDesktopDockButtons(isConnected = false).associateBy { it.id }
        assertEquals(false, offline[DesktopDockButtonId.HOME]?.enabled)
        assertEquals(false, offline[DesktopDockButtonId.FLY]?.enabled)
        assertEquals(false, offline[DesktopDockButtonId.SIT]?.enabled)
        assertEquals(true, offline[DesktopDockButtonId.SNAP]?.enabled)
        assertEquals(true, offline[DesktopDockButtonId.MINI]?.enabled)
        assertEquals(true, offline[DesktopDockButtonId.INV]?.enabled)
        assertEquals(true, offline[DesktopDockButtonId.AO]?.enabled)
        assertEquals(true, offline[DesktopDockButtonId.SUN]?.enabled)
    }

    @Test
    fun worldMenuAndNavigationReducer_skipDisabledOfflineItems() {
        val floaters = defaultDesktopFloaters()
        val offlineWorldItems = buildDesktopMenuItems(
            menuId = DesktopMenuId.WORLD,
            floaters = floaters,
            isConnected = false,
        )
        val byId = offlineWorldItems.associateBy { it.id }
        assertEquals(false, byId["world_teleport_home"]?.enabled)
        assertEquals(false, byId["world_fly"]?.enabled)
        assertEquals(false, byId["world_sit"]?.enabled)
        assertEquals(true, byId["world_map"]?.enabled)
        assertEquals(true, byId["world_minimap"]?.enabled)
        assertEquals(true, byId["world_places"]?.enabled)
        assertEquals(true, byId["world_environment"]?.enabled)
        assertEquals(true, byId["world_parcel"]?.enabled)

        var nav = DesktopMenuNavigationReducer.openMenu(
            menuIndex = DesktopMenuId.WORLD.ordinal,
            floaters = floaters,
            isConnected = false,
        )
        assertEquals("world_map", offlineWorldItems[nav.activeItemIndex].id)

        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isConnected = false).state
        assertEquals("world_minimap", offlineWorldItems[nav.activeItemIndex].id)
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isConnected = false).state
        assertEquals("world_places", offlineWorldItems[nav.activeItemIndex].id)
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isConnected = false).state
        assertEquals("world_environment", offlineWorldItems[nav.activeItemIndex].id)
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionUp, floaters, isConnected = false).state
        assertEquals("world_places", offlineWorldItems[nav.activeItemIndex].id)

        val openFile = DesktopMenuNavigationReducer.openMenu(
            menuIndex = DesktopMenuId.FILE.ordinal,
            floaters = floaters,
            isConnected = false,
        )
        val hoveredWorld = DesktopMenuNavigationReducer.onHeaderHover(
            state = openFile,
            menuIndex = DesktopMenuId.WORLD.ordinal,
            floaters = floaters,
            isConnected = false,
        )
        assertEquals(DesktopMenuId.WORLD, hoveredWorld.openMenu)
        assertEquals(DesktopMenuId.WORLD.ordinal, hoveredWorld.focusedMenuIndex)
        assertEquals("world_map", offlineWorldItems[hoveredWorld.activeItemIndex].id)
    }

    @Test
    fun resolveNextDesktopFloaterToFocus_matchesCanonicalFocusOnDefaultStateStackIndexTie() {
        val defaultState = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )

        assertEquals("friends", resolveFocusedDesktopFloaterId(defaultState))
        assertEquals(
            "radar",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = null, reverse = false),
        )
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = null, reverse = true),
        )
        assertEquals(
            "radar",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "inventory", reverse = false),
        )
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "unknown", reverse = true),
        )
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "radar", reverse = false),
        )
        assertEquals(
            "friends",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "radar", reverse = true),
        )
    }

    @Test
    fun resolveNextDesktopFloaterToFocus_breaksSecondaryInventoryStackIndexTiesAndSkipsMinimized() {
        val base = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )
        val closed = base.panels.mapValues { (id, panel) ->
            if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
        }
        assertNull(resolveNextDesktopFloaterToFocus(base.copy(panels = closed), focusedFloaterId = null))

        val baseInv = closed.getValue("inventory")
        val state = base.copy(
            panels = closed +
                ("chat" to closed.getValue("chat").copy(open = true, minimised = false, stackIndex = 1)) +
                ("inventory" to baseInv.copy(open = true, minimised = false, stackIndex = 4)) +
                ("inventory#4" to baseInv.copy(open = true, minimised = false, stackIndex = 4)) +
                ("inventory#2" to baseInv.copy(open = true, minimised = false, stackIndex = 4)) +
                ("inventory#3" to baseInv.copy(open = true, minimised = true, stackIndex = 4)),
        )

        assertEquals("inventory#4", resolveFocusedDesktopFloaterId(state))
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = false),
        )
        assertEquals(
            "inventory#2",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = true),
        )
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#3", reverse = false),
        )
        assertEquals(
            "inventory#2",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#3", reverse = true),
        )
    }

    @Test
    fun desktopDockButtonId_mapsEveryEntryToCanonicalLinkpointIcon() {
        val expectedDockIcons = mapOf(
            DesktopDockButtonId.FLY to LinkpointIcons.Avatar.Fly,
            DesktopDockButtonId.SIT to LinkpointIcons.Avatar.Sit,
            DesktopDockButtonId.SNAP to LinkpointIcons.Media.CameraSnapshot,
            DesktopDockButtonId.MINI to LinkpointIcons.Nav.WorldMap,
            DesktopDockButtonId.INV to LinkpointIcons.Inventory.Object,
            DesktopDockButtonId.HOME to LinkpointIcons.World.ParcelHome,
            DesktopDockButtonId.AO to LinkpointIcons.Avatar.Stand,
            DesktopDockButtonId.SUN to LinkpointIcons.World.EnvironmentSun,
            DesktopDockButtonId.BUILD to LinkpointIcons.World.BuildTools,
            DesktopDockButtonId.MAP to LinkpointIcons.Nav.WorldMap,
            DesktopDockButtonId.RADAR to LinkpointIcons.Nav.Radar,
            DesktopDockButtonId.VOICE to LinkpointIcons.Media.VoiceMic,
        )
        assertEquals(DesktopDockButtonId.entries.size, expectedDockIcons.size)
        for (btn in DesktopDockButtonId.entries) {
            assertNotNull("Dock button ${btn.id} must define a leading icon", btn.icon)
            assertEquals(
                "Dock button ${btn.id} must map to its canonical LinkpointIcons vector",
                expectedDockIcons[btn],
                btn.icon,
            )
        }
    }
}
