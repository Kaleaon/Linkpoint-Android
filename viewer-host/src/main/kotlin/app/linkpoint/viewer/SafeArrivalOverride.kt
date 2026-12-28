package app.linkpoint.viewer

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.data.drawDistanceMeters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Strictly in-memory session-override state for Safe Arrival mode.
 *
 * Modeled on [GriefPanicShieldState]: never mutates persisted user preferences (`Prefs`).
 * Disabling Safe Arrival (manually via "Restore normal visuals" or automatically on disconnect)
 * restores the resident's exact saved draw distance, particle budget, and avatar complexity
 * settings cleanly.
 *
 * Guardrails:
 * - Never mutates persisted `Prefs` values.
 * - Never clamps or JellyDolls the resident's own avatar (`isSelf` always takes precedence).
 * - Never suppresses worn local HUD audio or 3D world audio.
 */
data class SafeArrivalOverrideState(
    val active: Boolean = false,
    val targetRegionName: String? = null,
) {
    /** Constrained draw distance (64 m) while Safe Arrival is active; never raises a lower saved cap. */
    fun effectiveDrawDistanceMeters(savedDrawDistanceMeters: Float): Float = if (active) {
        minOf(savedDrawDistanceMeters, SAFE_ARRIVAL_DRAW_DISTANCE_METERS)
    } else {
        savedDrawDistanceMeters
    }

    /** Effective global particle budget without mutating saved render optimization preferences. */
    fun effectiveMaxParticles(savedMaxParticles: Int): Int = if (active) 0 else savedMaxParticles

    /** Whether all non-self avatars should be forced to JellyDoll impostors during arrival. */
    val effectiveForceJellyDollNonSelf: Boolean
        get() = active

    /**
     * Saved `maxAvatarComplexity` ceiling is never mutated while Safe Arrival is active;
     * non-self clamping uses [effectiveForceJellyDollNonSelf] so disabling restores the exact
     * saved ARC ceiling.
     */
    fun effectiveMaxAvatarComplexity(savedMaxComplexity: Int): Int = savedMaxComplexity

    /** Safe Arrival never mutes worn HUD audio or 3D world audio. */
    val effectiveMuteNonHud3dSounds: Boolean
        get() = false

    companion object {
        const val SAFE_ARRIVAL_DRAW_DISTANCE_METERS: Float = 64f
    }
}

/**
 * Stateful strictly-in-memory controller backing [ViewerHost.safeArrivalOverrideState].
 *
 * Keeps all Safe Arrival render constraints ephemeral to the active session so restoring normal
 * visuals or disconnecting returns to saved preferences cleanly.
 */
class SafeArrivalOverrideController(
    private val onStateChanged: (SafeArrivalOverrideState) -> Unit = {},
) {
    private val _state = MutableStateFlow(SafeArrivalOverrideState())
    val state: StateFlow<SafeArrivalOverrideState> = _state.asStateFlow()

    val isActive: Boolean
        get() = _state.value.active

    fun activate(targetRegionName: String? = null) {
        val normalizedRegion = targetRegionName?.trim()?.takeIf { it.isNotEmpty() }
        var changed = false
        var updated = _state.value
        _state.update { current ->
            val next = SafeArrivalOverrideState(
                active = true,
                targetRegionName = normalizedRegion ?: current.targetRegionName,
            )
            if (current == next) {
                changed = false
                updated = current
                return@update current
            }
            changed = true
            updated = next
            next
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    fun deactivate() {
        var changed = false
        var updated = _state.value
        _state.update { current ->
            if (!current.active && current.targetRegionName == null) {
                changed = false
                updated = current
                return@update current
            }
            changed = true
            updated = SafeArrivalOverrideState(active = false, targetRegionName = null)
            updated
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    fun reset() {
        deactivate()
    }

    companion object {
        /** Verified alignment with [DeviceTierDefaults.CONSTRAINED] draw distance ceiling (64 m). */
        val CONSTRAINED_DRAW_DISTANCE_METERS: Float = DeviceTierDefaults.CONSTRAINED.drawDistanceMeters
    }
}
