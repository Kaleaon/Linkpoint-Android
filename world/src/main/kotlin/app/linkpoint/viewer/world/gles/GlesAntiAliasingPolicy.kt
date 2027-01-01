package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.AntiAliasingMode

/**
 * Resolved anti-aliasing execution strategy for a single OpenGL ES frame.
 */
internal enum class GlesEffectiveAntiAliasing {
    /** Anti-aliasing disabled (user selected NONE, constrained/throttled, software renderer, or broken FBOs). */
    NONE,

    /** Screen-space FXAA luminance edge-smoothing pass in `POST_BLOOM` (`uPassMode == 9`) on perceptual sRGB output. */
    FXAA,

    /** OpenGL ES 3.0 multisampled offscreen renderbuffer (`sceneMsaaFbo`) resolved via `glBlitFramebuffer`. */
    MSAA,

    /** Legacy OpenGL ES 2.0 default-framebuffer EGL multisampling (`EGL_SAMPLE_BUFFERS`/`EGL_SAMPLES`). */
    ES2_EGL_MSAA,
}

/**
 * Deterministic per-frame OpenGL ES anti-aliasing plan produced by [GlesAntiAliasingPolicy].
 */
internal data class GlesAntiAliasingPlan(
    val requestedMode: AntiAliasingMode,
    val effectiveMode: GlesEffectiveAntiAliasing,
    val useFxaa: Boolean,
    val useMsaaFbo: Boolean,
    val msaaSamples: Int,
    val requiresOffscreenScene: Boolean,
)

/**
 * Pure-Kotlin anti-aliasing policy for Linkpoint's OpenGL ES renderer.
 *
 * Resolves [AntiAliasingMode], OpenGL ES major version, driver `GL_MAX_SAMPLES`, `fboBroken`,
 * DoF / depth-texture requirements, software-renderer status, `allowOptionalPost` power/tier
 * gates, and runtime `msaaUnsupported` fallback state into a deterministic [GlesAntiAliasingPlan]
 * without requiring an active EGL context.
 */
internal object GlesAntiAliasingPolicy {
    const val DEFAULT_MSAA_SAMPLES: Int = 4
    const val MIN_MSAA_SAMPLES: Int = 2

    fun clampMsaaSamples(requestedSamples: Int, maxSamples: Int): Int {
        if (requestedSamples < MIN_MSAA_SAMPLES || maxSamples < MIN_MSAA_SAMPLES) return 0
        return minOf(requestedSamples, maxSamples)
    }

    /**
     * Pure-Kotlin gate deciding whether the OpenGL ES 2.0 fallback may probe multisampled
     * window-surface EGL configs (`EGL_SAMPLE_BUFFERS` / `EGL_SAMPLES`).
     *
     * Because OpenGL ES 2.0 has no runtime `glDisable(GL_MULTISAMPLE)` toggle, window-surface
     * MSAA is permitted only when the user explicitly requested [AntiAliasingMode.MSAA_4X] on a
     * non-constrained device with battery saver disabled.
     */
    fun shouldAllowEs2WindowMsaa(
        requestedMode: AntiAliasingMode,
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
    ): Boolean = requestedMode == AntiAliasingMode.MSAA_4X &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !batterySaverEnabled

    /**
     * Pure-Kotlin helper identifying whether an ES 2.0 `chooseConfig` probe that requested
     * window-surface MSAA (`allowEs2WindowMsaa == true`) fell back to a non-multisampled config.
     */
    fun isEs2WindowMsaaHardwareFallback(
        preferEs3: Boolean,
        allowEs2WindowMsaa: Boolean,
        chosenSamples: Int,
    ): Boolean = !preferEs3 &&
        allowEs2WindowMsaa &&
        chosenSamples < MIN_MSAA_SAMPLES

    /**
     * Pure-Kotlin decision for whether an initialized EGL context must be rebuilt to reconcile
     * OpenGL ES 2.0 default-framebuffer MSAA with the current policy.
     *
     * OpenGL ES 3.0+ contexts always return `false` because ES 3.0 uses an offscreen multisampled
     * renderbuffer (`sceneMsaaFbo`) while keeping a single-sample window config. When an ES 2.0
     * driver previously fell back to zero samples for `allowEs2WindowMsaa = true`, returns `false`
     * while MSAA remains requested so the renderer never enters a rebuild loop.
     */
    fun shouldReinitializeEs2ContextForWindowMsaa(
        isEs3: Boolean,
        allowEs2WindowMsaa: Boolean,
        eglConfigSamples: Int,
        es2WindowMsaaHardwareFallback: Boolean = false,
    ): Boolean {
        if (isEs3) return false
        val hasEs2WindowMsaa = eglConfigSamples >= MIN_MSAA_SAMPLES
        if (allowEs2WindowMsaa && !hasEs2WindowMsaa && es2WindowMsaaHardwareFallback) {
            return false
        }
        return hasEs2WindowMsaa != allowEs2WindowMsaa
    }

    /**
     * Pure-Kotlin coordinator evaluating whether an initialized EGL context needs an ES 2.0
     * window-MSAA rebuild and invoking [onRebuild] at most once when mismatched.
     */
    inline fun reconcileEs2WindowMsaa(
        isInitialized: Boolean,
        isEs3: Boolean,
        requestedMode: AntiAliasingMode,
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        eglConfigSamples: Int,
        es2WindowMsaaHardwareFallback: Boolean,
        onRebuild: (allowEs2WindowMsaa: Boolean) -> Unit,
    ): Boolean {
        if (!isInitialized) return false
        val allowEs2WindowMsaa = shouldAllowEs2WindowMsaa(
            requestedMode = requestedMode,
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
        )
        if (!shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = isEs3,
                allowEs2WindowMsaa = allowEs2WindowMsaa,
                eglConfigSamples = eglConfigSamples,
                es2WindowMsaaHardwareFallback = es2WindowMsaaHardwareFallback,
            )
        ) {
            return false
        }
        onRebuild(allowEs2WindowMsaa)
        return true
    }

    fun resolve(
        requestedMode: AntiAliasingMode,
        isEs3: Boolean,
        maxSamples: Int,
        fboBroken: Boolean = false,
        dofActive: Boolean = false,
        depthTextureRequired: Boolean = dofActive,
        isSoftwareRenderer: Boolean = false,
        allowOptionalPost: Boolean = true,
        msaaUnsupported: Boolean = false,
        es2EglMsaaSamples: Int = 0,
        preferHdrColorTarget: Boolean = false,
        maxHdrSamples: Int = maxSamples,
        hdrMsaaUnsupported: Boolean = false,
    ): GlesAntiAliasingPlan {
        if (requestedMode == AntiAliasingMode.NONE || isSoftwareRenderer || !allowOptionalPost) {
            return disabledPlan(requestedMode)
        }
        if (!isEs3) {
            val safeEs2Samples = es2EglMsaaSamples.coerceAtLeast(0)
            return if (requestedMode == AntiAliasingMode.MSAA_4X && safeEs2Samples >= MIN_MSAA_SAMPLES) {
                GlesAntiAliasingPlan(
                    requestedMode = requestedMode,
                    effectiveMode = GlesEffectiveAntiAliasing.ES2_EGL_MSAA,
                    useFxaa = false,
                    useMsaaFbo = false,
                    msaaSamples = safeEs2Samples,
                    requiresOffscreenScene = false,
                )
            } else {
                disabledPlan(requestedMode)
            }
        }
        if (fboBroken) {
            return disabledPlan(requestedMode)
        }
        return when (requestedMode) {
            AntiAliasingMode.NONE -> disabledPlan(requestedMode)

            AntiAliasingMode.FXAA, AntiAliasingMode.TAA -> fxaaPlan(requestedMode)

            AntiAliasingMode.MSAA_4X -> {
                val effectiveMaxSamples = if (preferHdrColorTarget) maxHdrSamples else maxSamples
                val effectiveMsaaUnsupported = msaaUnsupported || (preferHdrColorTarget && hdrMsaaUnsupported)
                val clampedSamples = clampMsaaSamples(DEFAULT_MSAA_SAMPLES, effectiveMaxSamples)
                val canUseMsaa = !effectiveMsaaUnsupported &&
                    !dofActive &&
                    !depthTextureRequired &&
                    clampedSamples >= MIN_MSAA_SAMPLES
                if (canUseMsaa) {
                    GlesAntiAliasingPlan(
                        requestedMode = requestedMode,
                        effectiveMode = GlesEffectiveAntiAliasing.MSAA,
                        useFxaa = false,
                        useMsaaFbo = true,
                        msaaSamples = clampedSamples,
                        requiresOffscreenScene = true,
                    )
                } else {
                    fxaaPlan(requestedMode)
                }
            }
        }
    }

    private fun disabledPlan(requestedMode: AntiAliasingMode): GlesAntiAliasingPlan = GlesAntiAliasingPlan(
        requestedMode = requestedMode,
        effectiveMode = GlesEffectiveAntiAliasing.NONE,
        useFxaa = false,
        useMsaaFbo = false,
        msaaSamples = 0,
        requiresOffscreenScene = false,
    )

    private fun fxaaPlan(requestedMode: AntiAliasingMode): GlesAntiAliasingPlan = GlesAntiAliasingPlan(
        requestedMode = requestedMode,
        effectiveMode = GlesEffectiveAntiAliasing.FXAA,
        useFxaa = true,
        useMsaaFbo = false,
        msaaSamples = 0,
        requiresOffscreenScene = true,
    )
}
