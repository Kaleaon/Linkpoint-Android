package app.linkpoint.viewer.ui

/**
 * Global outer-shell Lovense consent banner is suppressed on [NavDestination.WORLD] where
 * [WorldHudBannerQueue] renders a single coordinated top-center banner, while remaining
 * active on non-World destinations (CHAT, INVENTORY, MORE, etc.).
 */
internal fun shouldShowRootLovenseConsentBanner(
    isZen: Boolean,
    destination: NavDestination,
): Boolean = !isZen && destination != NavDestination.WORLD

/**
 * Global outer-shell Auto-Pilot chip is suppressed on [NavDestination.WORLD] (handled by
 * [WorldHudBannerQueue]), as well as RADAR and FRIENDS where inline navigation strips exist,
 * while remaining active on non-World destinations (CHAT, INVENTORY, MORE, etc.).
 */
internal fun shouldShowRootAutoPilotChip(
    isZen: Boolean,
    destination: NavDestination,
): Boolean = !isZen &&
    destination != NavDestination.WORLD &&
    destination != NavDestination.RADAR &&
    destination != NavDestination.FRIENDS

/**
 * Global outer-shell [PlacesDrawer] modal overlay is suppressed on [NavDestination.WORLD] where
 * [WorldScreen] hosts [PlacesDrawer] non-modally inside `world_docked_tool_host`, while remaining
 * active as a modal fallback on non-World destinations (MAP, MORE, etc.).
 */
internal fun shouldShowRootPlacesDrawerOverlay(
    placesDrawerOpen: Boolean,
    destination: NavDestination,
): Boolean = placesDrawerOpen && destination != NavDestination.WORLD

/**
 * Determines whether `worldViewport` should remain composed in `Root`.
 * Unmounts the 3D viewport once the background grace timer expires while [appInForeground] is false
 * and [keepWorldInBackground] is false, so `WorldScreen`'s `DisposableEffect(renderer)` invokes
 * `renderer.destroy()` for both Filament and OpenGL ES backends.
 */
internal fun shouldMountWorldViewport(
    isWorldDestination: Boolean,
    worldVisited: Boolean,
    keepWorldInBackground: Boolean,
    appInForeground: Boolean,
    backgroundWorldTeardownActive: Boolean,
    pocketModeEnabled: Boolean = false,
): Boolean {
    if (pocketModeEnabled) {
        return false
    }
    if (!appInForeground && !keepWorldInBackground && backgroundWorldTeardownActive) {
        return false
    }
    return isWorldDestination || (keepWorldInBackground && worldVisited)
}
