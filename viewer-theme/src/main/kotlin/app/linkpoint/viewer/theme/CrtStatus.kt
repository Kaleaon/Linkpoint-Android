package app.linkpoint.viewer.theme

/**
 * Typed runtime status of the optional Pip-Boy CRT scanline & phosphor vignette overlay.
 */
enum class CrtStatus {
    /** User disabled CRT scanlines. */
    OFF,

    /** CRT scanlines are enabled and actively rendered. */
    ON,

    /** User enabled CRT scanlines, temporarily paused by Battery Saver, Game Mode Battery, or thermal protection. */
    PAUSED_POWER,

    /** User enabled CRT scanlines, temporarily paused by High Contrast or Reduced Motion accessibility settings. */
    PAUSED_A11Y,

    /** CRT scanlines are otherwise active, but suppressed over the 3D World viewport. */
    SUPPRESSED_VIEWPORT,
    ;

    val isPaused: Boolean
        get() = this == PAUSED_POWER || this == PAUSED_A11Y
}

/**
 * Resolves [CrtStatus] consistently from the raw user preference and active runtime policies.
 *
 * Precedence:
 * 1. Power/thermal suspension (`PAUSED_POWER`)
 * 2. User preference disabled (`OFF`)
 * 3. Accessibility pause via High Contrast or Reduced Motion (`PAUSED_A11Y`)
 * 4. Policy-resolved CRT disabled without a pause flag (e.g. constrained hardware default `OFF`)
 * 5. Active (`ON`)
 */
fun resolveCrtStatus(
    crtEffectsEnabled: Boolean,
    crtPausedByPowerPolicy: Boolean = false,
    highContrast: Boolean = false,
    reducedMotion: Boolean = false,
    crtPausedByReducedMotion: Boolean = false,
    uiEffectsCrtEnabled: Boolean? = null,
): CrtStatus = when {
    crtPausedByPowerPolicy -> CrtStatus.PAUSED_POWER
    !crtEffectsEnabled -> CrtStatus.OFF
    highContrast || reducedMotion || crtPausedByReducedMotion -> CrtStatus.PAUSED_A11Y
    uiEffectsCrtEnabled == false -> CrtStatus.OFF
    else -> CrtStatus.ON
}
