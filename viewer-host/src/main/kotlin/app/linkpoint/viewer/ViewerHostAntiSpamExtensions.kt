package app.linkpoint.viewer

import app.linkpoint.core.scene.GriefGuardAntiSpamConfig
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.antiSpamEnabled
import app.linkpoint.viewer.data.antiSpamEventThreshold
import app.linkpoint.viewer.data.antiSpamIncludeOwnObjects
import app.linkpoint.viewer.data.antiSpamNewlineCap
import app.linkpoint.viewer.data.antiSpamWindowSeconds

internal fun ViewerHost.currentAntiSpamConfig(): GriefGuardAntiSpamConfig = GriefGuardAntiSpamConfig(
    enabled = prefs.antiSpamEnabled,
    eventThreshold = prefs.antiSpamEventThreshold,
    windowSeconds = prefs.antiSpamWindowSeconds,
    newlineCap = prefs.antiSpamNewlineCap,
    includeOwnObjects = prefs.antiSpamIncludeOwnObjects,
)

internal fun ViewerHost.syncAntiSpamConfigToGriefGuard() {
    griefGuard.updateAntiSpamConfig(
        GriefGuardAntiSpamConfig(
            enabled = antiSpamEnabled.value,
            eventThreshold = antiSpamEventThreshold.value,
            windowSeconds = antiSpamWindowSeconds.value,
            newlineCap = antiSpamNewlineCap.value,
            includeOwnObjects = antiSpamIncludeOwnObjects.value,
        ),
    )
}

fun ViewerHost.setAntiSpamEnabled(enabled: Boolean) {
    prefs.antiSpamEnabled = enabled
    antiSpamEnabled.value = enabled
    syncAntiSpamConfigToGriefGuard()
}

fun ViewerHost.setAntiSpamEventThreshold(threshold: Int) {
    val clamped = threshold.coerceIn(Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD, Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD)
    prefs.antiSpamEventThreshold = clamped
    antiSpamEventThreshold.value = clamped
    syncAntiSpamConfigToGriefGuard()
}

fun ViewerHost.setAntiSpamWindowSeconds(seconds: Int) {
    val clamped = seconds.coerceIn(Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS, Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS)
    prefs.antiSpamWindowSeconds = clamped
    antiSpamWindowSeconds.value = clamped
    syncAntiSpamConfigToGriefGuard()
}

fun ViewerHost.setAntiSpamNewlineCap(lines: Int) {
    val clamped = lines.coerceIn(Prefs.MIN_ANTI_SPAM_NEWLINE_CAP, Prefs.MAX_ANTI_SPAM_NEWLINE_CAP)
    prefs.antiSpamNewlineCap = clamped
    antiSpamNewlineCap.value = clamped
    syncAntiSpamConfigToGriefGuard()
}

fun ViewerHost.setAntiSpamIncludeOwnObjects(include: Boolean) {
    prefs.antiSpamIncludeOwnObjects = include
    antiSpamIncludeOwnObjects.value = include
    syncAntiSpamConfigToGriefGuard()
}

/** Clears all temporary GriefGuard session quarantines and anti-spam rolling counters. */
fun ViewerHost.unblockAllGriefGuardSpam(): Int = griefGuard.unblockAllTemporary { removeFromAssetBlacklist(it) }
