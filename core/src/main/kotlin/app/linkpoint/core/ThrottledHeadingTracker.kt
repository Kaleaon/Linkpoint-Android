package app.linkpoint.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Converts an avatar's Second Life body yaw (radians; `0` = East, `PI/2` = North) into a north-up
 * integer compass heading in `0..359` (`0` = North, `90` = East, `180` = South, `270` = West), or
 * `null` when [bodyYawRadians] is non-finite.
 */
fun bodyYawRadiansToCompassDegrees(bodyYawRadians: Float): Int? {
    if (!bodyYawRadians.isFinite()) return null
    val compassDeg = (((90.0 - Math.toDegrees(bodyYawRadians.toDouble())) % 360.0) + 360.0) % 360.0
    return compassDeg.roundToInt() % 360
}

/**
 * Thread-safe, throttled tracker for an avatar's rounded integer compass heading.
 *
 * Emits updates to [headingDegrees] only when the rounded compass degree changes and at most once
 * every [minIntervalMs] milliseconds (default `100 ms`), protecting UI collectors such as
 * `MapMiniReadout` from 60 FPS Compose recompositions during continuous turns.
 */
class ThrottledHeadingTracker(
    initialYawRadians: Float = 0f,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val monotonicClock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val initialDegree = bodyYawRadiansToCompassDegrees(initialYawRadians)
    private val _headingDegrees = MutableStateFlow(initialDegree)

    @Volatile
    private var lastEmittedDegree: Int? = initialDegree

    @Volatile
    private var lastEmittedAtMs: Long = Long.MIN_VALUE

    /** Rounded north-up compass heading (`0..359`), or `null` when unavailable/non-finite. */
    val headingDegrees: StateFlow<Int?> = _headingDegrees.asStateFlow()

    /**
     * Records a new [bodyYawRadians] sample. Returns `true` when [headingDegrees] was updated.
     *
     * When [force] is `true` (e.g. discrete teleport/forced-yaw resets), the throttle window is
     * bypassed if the rounded degree changed.
     */
    fun update(
        bodyYawRadians: Float,
        force: Boolean = false,
    ): Boolean {
        val nextDegree = bodyYawRadiansToCompassDegrees(bodyYawRadians)
        synchronized(lock) {
            if (nextDegree == lastEmittedDegree) return false
            val nowMs = monotonicClock()
            val lastMs = lastEmittedAtMs
            if (!force && lastMs != Long.MIN_VALUE && (nowMs - lastMs) < minIntervalMs) {
                return false
            }
            lastEmittedDegree = nextDegree
            lastEmittedAtMs = nowMs
            _headingDegrees.value = nextDegree
            return true
        }
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 100L
    }
}
