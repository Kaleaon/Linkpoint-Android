package app.linkpoint.viewer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Strictly in-memory session-override state for the one-tap Grief Panic Shield.
 *
 * Never mutates persisted user preferences (`Prefs`): toggling the shield off restores the
 * resident's saved particle cap, 3D audio settings, and `maxAvatarComplexity` cleanly.
 *
 * Guardrails:
 * - Never suppresses worn local HUD sounds (`SoundScene` keeps `nonSpatial` HUD channels active).
 * - Never clamps or JellyDolls the resident's own avatar (`isSelf` always takes precedence).
 */
data class GriefPanicShieldState(
    val active: Boolean = false,
) {
    /** Effective global particle budget without mutating saved render optimization preferences. */
    fun effectiveMaxParticles(savedMaxParticles: Int): Int = if (active) 0 else savedMaxParticles

    /** Whether non-HUD 3D world sounds should be silenced while keeping worn local HUD audio active. */
    val effectiveMuteNonHud3dSounds: Boolean
        get() = active

    /** Whether all non-self avatars should be forced to JellyDoll impostors on the next frame. */
    val effectiveForceJellyDollNonSelf: Boolean
        get() = active

    /**
     * Saved `maxAvatarComplexity` ceiling is never mutated while Panic Shield is active;
     * non-self clamping uses [effectiveForceJellyDollNonSelf] so disabling restores the exact
     * saved ARC ceiling.
     */
    fun effectiveMaxAvatarComplexity(savedMaxComplexity: Int): Int = savedMaxComplexity
}

/**
 * Stateful strictly-in-memory controller backing [ViewerHost.griefPanicShieldState].
 *
 * Modeled on [PrivacyShieldController], keeping all panic overrides ephemeral to the active
 * session so disabling the shield restores prior saved settings cleanly.
 */
class GriefPanicShieldController(
    private val onStateChanged: (GriefPanicShieldState) -> Unit = {},
) {
    private val _state = MutableStateFlow(GriefPanicShieldState())
    val state: StateFlow<GriefPanicShieldState> = _state.asStateFlow()

    val isActive: Boolean
        get() = _state.value.active

    fun setActive(active: Boolean) {
        var changed = false
        var updated = _state.value
        _state.update { current ->
            if (current.active == active) {
                changed = false
                updated = current
                return@update current
            }
            changed = true
            updated = current.copy(active = active)
            updated
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    fun toggle(): Boolean {
        val next = !_state.value.active
        setActive(next)
        return next
    }

    fun reset() {
        setActive(false)
    }
}
