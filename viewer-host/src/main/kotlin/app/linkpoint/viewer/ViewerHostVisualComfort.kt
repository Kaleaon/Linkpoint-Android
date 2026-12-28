package app.linkpoint.viewer

import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.core.scene.VisualComfortSettings
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.visualComfortMode
import app.linkpoint.viewer.data.visualComfortSettings

/**
 * Updates the persisted [VisualComfortMode] preset and resets the four shield switches
 * to match the chosen preset (`OFF` disables all four, `COMFORT`/`STRICT` enable all four).
 */
fun ViewerHost.setVisualComfortMode(mode: VisualComfortMode) {
    val updated = VisualComfortSettings.forMode(mode)
    prefs.visualComfortSettings = updated
    visualComfortSettings.value = updated
    visualComfortMode.value = mode
}

/** Updates an individual visual comfort shield switch without losing the active preset tier. */
fun ViewerHost.updateVisualComfortSettings(transform: (VisualComfortSettings) -> VisualComfortSettings) {
    val updated = transform(visualComfortSettings.value)
    prefs.visualComfortSettings = updated
    visualComfortSettings.value = updated
    visualComfortMode.value = updated.mode
}

fun ViewerHost.setVisualComfortStrobeRateCap(enabled: Boolean) {
    updateVisualComfortSettings { it.copy(strobeRateCapEnabled = enabled) }
}

fun ViewerHost.setVisualComfortGlareCeiling(enabled: Boolean) {
    updateVisualComfortSettings { it.copy(glareBloomCeilingEnabled = enabled) }
}

fun ViewerHost.setVisualComfortSmoothSkyLightning(enabled: Boolean) {
    updateVisualComfortSettings { it.copy(smoothSkyLightningEnabled = enabled) }
}

fun ViewerHost.setVisualComfortAutoQuarantineStrobes(enabled: Boolean) {
    updateVisualComfortSettings { it.copy(autoQuarantineStrobesEnabled = enabled) }
}

internal fun ViewerHost.applyReduceMotionEnabled(enabled: Boolean) {
    prefs.reduceMotionEnabled = enabled
    reduceMotionEnabled.value = enabled
    if (enabled && visualComfortMode.value == VisualComfortMode.OFF) {
        setVisualComfortMode(VisualComfortMode.COMFORT)
    }
}

internal fun ViewerHost.reloadVisualComfortFromPrefs() {
    val restored = prefs.visualComfortSettings
    visualComfortSettings.value = restored
    visualComfortMode.value = restored.mode
}
