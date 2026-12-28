package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopDestinationRoutingTest {

    @Test
    fun resolveInitialDestination_startsOnWorldOnlyForDesktopFloaters() {
        assertEquals(
            NavDestination.WORLD,
            resolveInitialDestination(SplitCockpitMode.DESKTOP_FLOATERS),
        )
        for (mode in SplitCockpitMode.entries) {
            if (mode == SplitCockpitMode.DESKTOP_FLOATERS) continue
            assertEquals(
                "Expected $mode to preserve CHAT startup",
                NavDestination.CHAT,
                resolveInitialDestination(mode),
            )
        }
    }

    @Test
    fun resolveSettingsNavigation_floatsSettingsAndPreservesTargetKeyInDesktopMode() {
        val withTarget = resolveSettingsNavigation(
            desktopFloatersModeActive = true,
            currentDestination = NavDestination.WORLD,
            targetKey = "maturity",
            preserveReturnDestinationFromWorld = true,
        )
        assertEquals(
            SettingsNavigationAction.OpenDesktopSettingsFloater(
                floaterId = "settings",
                targetKey = "maturity",
            ),
            withTarget,
        )

        val withoutTarget = resolveSettingsNavigation(
            desktopFloatersModeActive = true,
            currentDestination = NavDestination.CHAT,
            targetKey = null,
            preserveReturnDestinationFromWorld = false,
        )
        assertEquals(
            SettingsNavigationAction.OpenDesktopSettingsFloater(
                floaterId = "settings",
                targetKey = null,
            ),
            withoutTarget,
        )
    }

    @Test
    fun resolveSettingsNavigation_preservesNonDesktopMoreAndReturnDestinationBehavior() {
        assertEquals(
            SettingsNavigationAction.OpenSettingsInMore(
                targetKey = "hud_overlay_layout",
                returnDestination = NavDestination.WORLD,
            ),
            resolveSettingsNavigation(
                desktopFloatersModeActive = false,
                currentDestination = NavDestination.WORLD,
                targetKey = "hud_overlay_layout",
                preserveReturnDestinationFromWorld = true,
            ),
        )

        assertEquals(
            SettingsNavigationAction.OpenSettingsInMore(
                targetKey = "notifications",
                returnDestination = null,
            ),
            resolveSettingsNavigation(
                desktopFloatersModeActive = false,
                currentDestination = NavDestination.WORLD,
                targetKey = "notifications",
                preserveReturnDestinationFromWorld = false,
            ),
        )

        assertEquals(
            SettingsNavigationAction.OpenSettingsInMore(
                targetKey = null,
                returnDestination = null,
            ),
            resolveSettingsNavigation(
                desktopFloatersModeActive = false,
                currentDestination = NavDestination.CHAT,
                targetKey = null,
                preserveReturnDestinationFromWorld = true,
            ),
        )
    }

    @Test
    fun dispatchSettingsNavigation_invokesDesktopFloaterWithoutMutatingMoreDestination() {
        var targetKeySet: String? = null
        var returnDestSet: NavDestination? = null
        var moreSettingsRequested = false
        var openedFloaterId: String? = null
        var navigatedDestination: NavDestination? = null

        dispatchSettingsNavigation(
            desktopFloatersModeActive = true,
            currentDestination = NavDestination.WORLD,
            targetKey = "notifications",
            preserveReturnDestinationFromWorld = true,
            onSetSettingsTargetKey = { targetKeySet = it },
            onSetReturnDestination = { returnDestSet = it },
            onRequestMoreSettings = { moreSettingsRequested = true },
            onOpenDesktopFloater = { openedFloaterId = it },
            onNavigateDestination = { navigatedDestination = it },
        )

        assertEquals("notifications", targetKeySet)
        assertNull(returnDestSet)
        assertFalse(moreSettingsRequested)
        assertEquals("settings", openedFloaterId)
        assertNull(navigatedDestination)
    }

    @Test
    fun dispatchSettingsNavigation_invokesMoreNavigationInNonDesktopMode() {
        var targetKeySet: String? = null
        var returnDestSet: NavDestination? = null
        var moreSettingsRequested = false
        var openedFloaterId: String? = null
        var navigatedDestination: NavDestination? = null

        dispatchSettingsNavigation(
            desktopFloatersModeActive = false,
            currentDestination = NavDestination.WORLD,
            targetKey = "maturity",
            preserveReturnDestinationFromWorld = true,
            onSetSettingsTargetKey = { targetKeySet = it },
            onSetReturnDestination = { returnDestSet = it },
            onRequestMoreSettings = { moreSettingsRequested = true },
            onOpenDesktopFloater = { openedFloaterId = it },
            onNavigateDestination = { navigatedDestination = it },
        )

        assertEquals("maturity", targetKeySet)
        assertEquals(NavDestination.WORLD, returnDestSet)
        assertTrue(moreSettingsRequested)
        assertNull(openedFloaterId)
        assertEquals(NavDestination.MORE, navigatedDestination)
    }

    @Test
    fun dispatchProgrammaticNavigation_routesChatFallbackToFloaterInDesktopMode() {
        var openedFloaterId: String? = null
        var navigatedDestination: NavDestination? = null

        dispatchProgrammaticNavigation(
            target = NavDestination.CHAT,
            desktopFloatersModeActive = true,
            pendingMoreNavigation = null,
            onConsumeMoreNavigation = {},
            onOpenDesktopFloater = { openedFloaterId = it },
            onOpenDesktopMoreModal = {},
            onNavigateDestination = { navigatedDestination = it },
        )
        assertEquals("chat", openedFloaterId)
        assertNull(navigatedDestination)

        openedFloaterId = null
        dispatchProgrammaticNavigation(
            target = NavDestination.CHAT,
            desktopFloatersModeActive = false,
            pendingMoreNavigation = null,
            onConsumeMoreNavigation = {},
            onOpenDesktopFloater = { openedFloaterId = it },
            onOpenDesktopMoreModal = {},
            onNavigateDestination = { navigatedDestination = it },
        )
        assertNull(openedFloaterId)
        assertEquals(NavDestination.CHAT, navigatedDestination)
    }
}
