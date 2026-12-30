package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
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
}
