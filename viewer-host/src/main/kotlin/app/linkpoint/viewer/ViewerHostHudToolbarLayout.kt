package app.linkpoint.viewer

import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.hudToolbarLayoutSettings

/**
 * Applies a normalized layout transformation to [ViewerHost.hudToolbarLayoutSettings] and persists
 * it immediately in [app.linkpoint.viewer.data.Prefs].
 */
fun ViewerHost.updateHudToolbarLayoutSettings(
    transform: (HudToolbarLayoutSettings) -> HudToolbarLayoutSettings,
) {
    val next = transform(hudToolbarLayoutSettings.value).normalized()
    if (next == hudToolbarLayoutSettings.value) return
    prefs.hudToolbarLayoutSettings = next
    hudToolbarLayoutSettings.value = next
}

/**
 * Restores [ViewerHost.hudToolbarLayoutSettings] to [HudToolbarLayoutSettings.DEFAULT].
 */
fun ViewerHost.resetHudToolbarLayoutSettings() {
    if (hudToolbarLayoutSettings.value == HudToolbarLayoutSettings.DEFAULT) {
        prefs.hudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT
        return
    }
    prefs.hudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT
    hudToolbarLayoutSettings.value = HudToolbarLayoutSettings.DEFAULT
}

fun ViewerHost.addHudToolbarButton(
    edge: HudToolbarDockEdge,
    actionId: String,
) {
    updateHudToolbarLayoutSettings { it.addButton(edge, actionId) }
}

fun ViewerHost.removeHudToolbarButton(
    edge: HudToolbarDockEdge,
    actionId: String,
) {
    updateHudToolbarLayoutSettings { it.removeButton(edge, actionId) }
}

fun ViewerHost.moveHudToolbarButtonUp(
    edge: HudToolbarDockEdge,
    actionId: String,
) {
    updateHudToolbarLayoutSettings { it.moveButtonUp(edge, actionId) }
}

fun ViewerHost.moveHudToolbarButtonDown(
    edge: HudToolbarDockEdge,
    actionId: String,
) {
    updateHudToolbarLayoutSettings { it.moveButtonDown(edge, actionId) }
}

fun ViewerHost.setHudToolbarDisplayMode(
    edge: HudToolbarDockEdge,
    mode: HudToolbarDisplayMode,
) {
    updateHudToolbarLayoutSettings { it.withDisplayMode(edge, mode) }
}
