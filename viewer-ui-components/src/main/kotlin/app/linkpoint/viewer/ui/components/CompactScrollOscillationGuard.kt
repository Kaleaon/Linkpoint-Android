package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Latches compact unified-scroll mode to `true` if [rawEnabled] oscillates back to `false`
 * [maxFallbacks] or more times across layout passes (e.g. when switching between pinned and
 * unpinned chrome alters measured viewport height under native font metrics).
 */
@Composable
internal fun rememberLatchedCompactScroll(
    rawEnabled: Boolean,
    canLatch: Boolean,
    maxFallbacks: Int = 3,
): Boolean {
    var lastRaw by remember { mutableStateOf(rawEnabled) }
    var fallbackCount by remember { mutableIntStateOf(0) }
    if (rawEnabled != lastRaw) {
        if (!rawEnabled && lastRaw) {
            fallbackCount++
        }
        lastRaw = rawEnabled
    }
    return if (fallbackCount >= maxFallbacks && canLatch) true else rawEnabled
}
