package app.linkpoint.viewer

import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.quickPrefsLayoutSettings

/**
 * Applies a normalized layout transformation to [ViewerHost.quickPrefsLayoutSettings] and persists
 * it immediately in [app.linkpoint.viewer.data.Prefs].
 */
fun ViewerHost.updateQuickPrefsLayoutSettings(
    transform: (QuickPrefsLayoutSettings) -> QuickPrefsLayoutSettings,
) {
    val next = transform(quickPrefsLayoutSettings.value).normalized()
    if (next == quickPrefsLayoutSettings.value) return
    prefs.quickPrefsLayoutSettings = next
    quickPrefsLayoutSettings.value = next
}

/**
 * Restores [ViewerHost.quickPrefsLayoutSettings] to [QuickPrefsLayoutSettings.DEFAULT], clearing
 * custom pinned controls and restoring canonical built-in section order and visibility.
 */
fun ViewerHost.resetQuickPrefsLayoutSettings() {
    if (quickPrefsLayoutSettings.value == QuickPrefsLayoutSettings.DEFAULT) {
        prefs.quickPrefsLayoutSettings = QuickPrefsLayoutSettings.DEFAULT
        return
    }
    prefs.quickPrefsLayoutSettings = QuickPrefsLayoutSettings.DEFAULT
    quickPrefsLayoutSettings.value = QuickPrefsLayoutSettings.DEFAULT
}
