package app.linkpoint.viewer.world

import app.linkpoint.core.env.Amblit
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.REFLECTION_PROBE_MAX_AMBIANCE
import app.linkpoint.core.scene.REFLECTION_PROBE_MIN_AMBIANCE
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import kotlin.math.PI
import kotlin.math.abs

/**
 * Pure-Kotlin state machine backing [IndirectLightManager].
 *
 * Keeps outdoor sky SH (`outdoorSh`) separate from any active indoor local reflection probe SH
 * override (`localProbeSh`) so 1 Hz environment syncs keep outdoor SH fresh without clobbering
 * indoor diffuse irradiance, and exiting a local probe restores outdoor SH immediately without
 * waiting for the next environment sync.
 */
internal class IndirectLightState<T : Any> {
    sealed class UpdateDecision<out T : Any> {
        data object NoOp : UpdateDecision<Nothing>()
        data class UpdateIntensityOnly(val intensity: Float) : UpdateDecision<Nothing>()
        class Rebuild<T : Any>(
            val sh: FloatArray,
            val shFingerprint: Long,
            val intensity: Float,
            val reflections: T?,
        ) : UpdateDecision<T>()
    }

    private val outdoorSh = FloatArray(DynamicSH.SH_COEFFS)
    private var hasOutdoorSh = false
    private var localProbeSh: FloatArray? = null
    private val fromSh = FloatArray(DynamicSH.SH_COEFFS)
    private val blendedSh = FloatArray(DynamicSH.SH_COEFFS)
    private val candidateBlendedSh = FloatArray(DynamicSH.SH_COEFFS)
    private var hasBlendedSh = false
    private var fromReflections: T? = null
    private var targetReflections: T? = null
    private var transitionActive = false
    private var transitionElapsedSeconds = 0f
    private var transitionDurationSeconds = 0f
    private var transitionSinceLastShRebuildSeconds = 0f
    private var sinceLastShRebuildSeconds = MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS
    private var transitionCrossFadeWeight = 1f
    private val lastThrottledSh = FloatArray(DynamicSH.SH_COEFFS)
    private var hasAppliedThrottledSh = false
    private var throttledShElapsedSeconds = 0f
    private val lastAmbient = FloatArray(3)
    private var hasAmbient = false
    private var lastSkyProbeScale: Double = Amblit.PROBE_AMBIANCE_AUTO_ADJUST
    private var lastLocalProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE
    private var lastShFingerprint: Long? = null
    private var lastReflections: T? = null
    private var lastAppliedIntensity: Float = -1f
    private var hasInstalledLight: Boolean = false

    val localProbeAmbiance: Float get() = lastLocalProbeAmbiance
    val skyProbeScale: Double get() = lastSkyProbeScale
    val boundReflections: T? get() = lastReflections
    val isUsingLocalProbeSh: Boolean get() = localProbeSh != null

    /** True while a temporal SH / specular cross-fade transition is in progress. */
    val isTransitioning: Boolean get() = transitionActive

    /**
     * True while an active transition is swapping between two different reflections cubemaps
     * (entering, exiting, or switching local probes), as opposed to an SH-only refinement on
     * an already-bound cubemap.
     */
    val isReflectionsTransitioning: Boolean
        get() = transitionActive && fromReflections !== targetReflections

    /**
     * Specular cross-fade weight (`0f..1f`) across a probe transition window: dips smoothly
     * toward `0f` at the midpoint cubemap handoff and ramps back to `1f` when settled, allowing
     * box-probe specular reflections and global IBL transitions to blend without a single-frame pop.
     */
    val specularCrossFadeWeight: Float get() = transitionCrossFadeWeight

    /** Returns the currently active SH (interpolated during transition, else local probe or outdoor sky SH). */
    fun effectiveSh(): FloatArray? = when {
        transitionActive && hasBlendedSh -> blendedSh
        localProbeSh != null -> localProbeSh
        hasOutdoorSh -> outdoorSh
        else -> null
    }

    /**
     * Copies the active 2-band diffuse SH irradiance (4 `float3` vectors: `L00`, `L1-1`, `L10`,
     * `L11`), pre-multiplied by `lastAppliedIntensity * PI`, into [out12]. Fills [out12] with
     * zeros when no [IndirectLight] is installed or intensity is non-positive.
     *
     * Because `DynamicSH` pre-scales SH coefficients by `A_l^m / PI` (so Filament's built-in
     * `diffuseIrradiance(n)` is already divided by `PI`), multiplying by `PI` here restores true
     * irradiance so shader evaluation `(diffuseColor / PI) * evalShDiffuse(n)` matches Filament's
     * suppressed diffuse IBL 1:1.
     */
    fun copyActiveDiffuseShIrradiance(out12: FloatArray) {
        val count = minOf(out12.size, IblDiffuseShBindingLogic.COEFF_COUNT)
        val sh = effectiveSh()
        val intensity = lastAppliedIntensity
        if (!hasInstalledLight || sh == null || !intensity.isFinite() || intensity <= 0f) {
            for (i in 0 until count) out12[i] = 0f
            return
        }
        val scale = intensity * PI.toFloat()
        for (i in 0 until count) {
            val raw = if (i < sh.size) sh[i] * scale else 0f
            out12[i] = if (raw.isFinite()) raw else 0f
        }
    }

    /**
     * Resolves the effective Filament IBL intensity for an arbitrary local reflection probe using
     * the latest raw sky ambient (or [fallbackAmbient] before the first environment sync) and sky
     * probe scale, multiplied by the probe's own clamped [probeAmbiance].
     */
    fun resolveEffectiveIblIntensityForProbe(
        probeAmbiance: Float,
        fallbackAmbient: FloatArray,
    ): Float = IndirectLightManager.resolveEffectiveIblIntensity(
        ambient = if (hasAmbient) lastAmbient else fallbackAmbient,
        probeScale = lastSkyProbeScale,
        localProbeAmbiance = probeAmbiance,
    )

    /**
     * Plan an environment-sync update from outdoor sky [sh], [ambient], [reflections],
     * [probeScale], and [localProbeAmbiance]. Updates stored outdoor SH without clobbering an
     * active local probe SH override.
     */
    fun planEnvironmentUpdate(
        sh: FloatArray,
        ambient: FloatArray,
        reflections: T?,
        probeScale: Double,
        localProbeAmbiance: Float,
    ): UpdateDecision<T> {
        val intensity = IndirectLightManager.resolveEffectiveIblIntensity(ambient, probeScale, localProbeAmbiance)
        if (sh.size >= outdoorSh.size) {
            sh.copyInto(outdoorSh, destinationOffset = 0, startIndex = 0, endIndex = outdoorSh.size)
            hasOutdoorSh = true
        }
        lastAmbient[0] = ambient[0]
        lastAmbient[1] = ambient[1]
        lastAmbient[2] = ambient[2]
        hasAmbient = true
        lastSkyProbeScale = probeScale
        lastLocalProbeAmbiance = localProbeAmbiance

        val activeSh = if (transitionActive && hasBlendedSh) blendedSh else (localProbeSh ?: sh)
        if (!transitionActive) {
            activeSh.copyInto(blendedSh, destinationOffset = 0, startIndex = 0, endIndex = minOf(activeSh.size, blendedSh.size))
            hasBlendedSh = true
            targetReflections = reflections
        }
        val activeReflections = if (transitionActive) resolveTransitionReflections() else reflections
        return decide(activeSh, intensity, activeReflections)
    }

    /**
     * Plan a reflections/SH swap (entering or updating a local probe, or reverting to outdoor sky
     * cubemap + outdoor sky SH when [shOverride] is `null`).
     *
     * When [transitionSeconds] > 0 and an [IndirectLight] is already installed, smoothly
     * interpolates 3-band SH irradiance from the current active SH to the new target over
     * [transitionSeconds] (driven by [stepTransition]) and cross-fades reflections at the
     * midpoint so neither diffuse nor specular lighting snaps on a single frame.
     * Pass [transitionSeconds] = `0f` for immediate unbind/teardown swaps.
     */
    fun planReflectionsUpdate(
        reflections: T?,
        shOverride: FloatArray? = null,
        transitionSeconds: Float = 0f,
        dtSeconds: Float = 0f,
        minRebuildIntervalSeconds: Float = 0f,
    ): UpdateDecision<T> {
        if (!hasOutdoorSh || !hasAmbient) return UpdateDecision.NoOp
        val sanitizedOverride = sanitizeShOverride(shOverride)
        val targetSh = sanitizedOverride ?: outdoorSh
        hasAppliedThrottledSh = false
        throttledShElapsedSeconds = 0f
        val intensity = IndirectLightManager.resolveEffectiveIblIntensity(
            lastAmbient,
            lastSkyProbeScale,
            lastLocalProbeAmbiance,
        )
        val canBlend = transitionSeconds.isFinite() && transitionSeconds > 0f && hasInstalledLight && hasBlendedSh
        if (!canBlend) {
            val clampedDt = if (dtSeconds.isFinite() && dtSeconds > 0f) {
                dtSeconds.coerceAtMost(MAX_TRANSITION_DT_SECONDS)
            } else {
                0f
            }
            if (clampedDt > 0f) {
                sinceLastShRebuildSeconds += clampedDt
            }
            val cadenceInterval = if (minRebuildIntervalSeconds.isFinite() && minRebuildIntervalSeconds > 0f) {
                minRebuildIntervalSeconds
            } else {
                0f
            }
            val reflectionsChanged = reflections !== lastReflections
            if (cadenceInterval > 0f &&
                hasInstalledLight &&
                !reflectionsChanged &&
                sinceLastShRebuildSeconds < cadenceInterval
            ) {
                return UpdateDecision.NoOp
            }
            localProbeSh = sanitizedOverride
            transitionActive = false
            transitionElapsedSeconds = 0f
            transitionDurationSeconds = 0f
            transitionSinceLastShRebuildSeconds = 0f
            transitionCrossFadeWeight = 1f
            fromReflections = reflections
            targetReflections = reflections
            targetSh.copyInto(blendedSh, destinationOffset = 0, startIndex = 0, endIndex = blendedSh.size)
            hasBlendedSh = true
            return decide(targetSh, intensity, reflections)
        }

        if (transitionActive && reflections === targetReflections) {
            // Retarget an in-flight SH-only transition (e.g. continuous ARCore HDR updates)
            // without resetting elapsed progress or the SH rebuild cadence timer so
            // stepTransition stays bounded by MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS.
            localProbeSh = sanitizedOverride
            transitionDurationSeconds = transitionSeconds
            return if (abs(intensity - lastAppliedIntensity) >= INTENSITY_UPDATE_EPSILON) {
                UpdateDecision.UpdateIntensityOnly(intensity)
            } else {
                UpdateDecision.NoOp
            }
        }

        // Snapshot current active SH as the starting point of the new transition.
        blendedSh.copyInto(fromSh, destinationOffset = 0, startIndex = 0, endIndex = fromSh.size)
        fromReflections = lastReflections
        targetReflections = reflections
        localProbeSh = sanitizedOverride
        transitionActive = true
        transitionElapsedSeconds = 0f
        transitionDurationSeconds = transitionSeconds
        transitionSinceLastShRebuildSeconds = 0f
        transitionCrossFadeWeight = 1f
        return decide(blendedSh, intensity, resolveTransitionReflections())
    }

    /**
     * Plan a cadence- and delta-throttled 3-band SH override update (used by continuous 60 Hz
     * ARCore Environmental HDR light estimation).
     *
     * The first override after activation and any reflections cubemap handle change rebuild
     * immediately; subsequent updates are gated by both [minRebuildIntervalSeconds] and a
     * minimum max-component SH delta ([minShDelta]) against the last applied SH so Filament's
     * [IndirectLight] is never destroyed and rebuilt at 60 Hz.
     */
    fun planThrottledShOverrideUpdate(
        reflections: T?,
        shOverride: FloatArray,
        dtSeconds: Float,
        minRebuildIntervalSeconds: Float = ARCORE_MIN_SH_REBUILD_INTERVAL_SECONDS,
        minShDelta: Float = ARCORE_MIN_SH_DELTA,
    ): UpdateDecision<T> {
        if (!hasOutdoorSh || !hasAmbient) return UpdateDecision.NoOp
        val sanitizedOverride = sanitizeShOverride(shOverride) ?: return UpdateDecision.NoOp
        val safeDt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0f, MAX_TRANSITION_DT_SECONDS) else 0f
        throttledShElapsedSeconds += safeDt

        val reflectionsChanged = reflections !== lastReflections
        val intervalSeconds = if (minRebuildIntervalSeconds.isFinite()) {
            minRebuildIntervalSeconds.coerceAtLeast(0f)
        } else {
            ARCORE_MIN_SH_REBUILD_INTERVAL_SECONDS
        }
        val deltaThreshold = if (minShDelta.isFinite()) minShDelta.coerceAtLeast(0f) else ARCORE_MIN_SH_DELTA

        val shouldRebuild = when {
            !hasInstalledLight || !hasAppliedThrottledSh || reflectionsChanged -> true
            throttledShElapsedSeconds < intervalSeconds -> false
            else -> maxAbsShDelta(sanitizedOverride, lastThrottledSh) >= deltaThreshold
        }
        if (!shouldRebuild) return UpdateDecision.NoOp

        val intensity = IndirectLightManager.resolveEffectiveIblIntensity(
            lastAmbient,
            lastSkyProbeScale,
            lastLocalProbeAmbiance,
        )
        localProbeSh = sanitizedOverride
        transitionActive = false
        transitionElapsedSeconds = 0f
        transitionDurationSeconds = 0f
        transitionSinceLastShRebuildSeconds = 0f
        transitionCrossFadeWeight = 1f
        fromReflections = reflections
        targetReflections = reflections
        sanitizedOverride.copyInto(blendedSh, destinationOffset = 0, startIndex = 0, endIndex = blendedSh.size)
        hasBlendedSh = true
        sanitizedOverride.copyInto(lastThrottledSh, destinationOffset = 0, startIndex = 0, endIndex = lastThrottledSh.size)
        hasAppliedThrottledSh = true
        throttledShElapsedSeconds = 0f
        return decide(sanitizedOverride, intensity, reflections)
    }

    private fun maxAbsShDelta(a: FloatArray, b: FloatArray): Float {
        var maxDelta = 0f
        val count = minOf(a.size, b.size)
        for (i in 0 until count) {
            val d = abs(a[i] - b[i])
            if (d > maxDelta) maxDelta = d
        }
        return maxDelta
    }

    /**
     * Advance an active temporal SH + specular cross-fade transition by [dtSeconds].
     * Intermediate SH rebuilds are cadence-gated to [MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS],
     * bypassing the gate on the midpoint cubemap handoff and on transition completion.
     * Returns [UpdateDecision.NoOp] when idle, cadence-gated, or when the quantized SH fingerprint
     * and active reflections cubemap did not move on this step.
     */
    fun stepTransition(dtSeconds: Float): UpdateDecision<T> {
        if (!transitionActive || !hasOutdoorSh || !hasAmbient) return UpdateDecision.NoOp
        val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0f, MAX_TRANSITION_DT_SECONDS) else 0f
        if (dt <= 0f) return UpdateDecision.NoOp

        transitionElapsedSeconds += dt
        transitionSinceLastShRebuildSeconds += dt
        val rawProgress = if (transitionDurationSeconds > 0f) {
            (transitionElapsedSeconds / transitionDurationSeconds).coerceIn(0f, 1f)
        } else {
            1f
        }
        val isComplete = rawProgress >= 1f
        val reflectionsChanged = fromReflections !== targetReflections
        val activeReflections = if (isComplete) targetReflections else resolveTransitionReflections()
        val reflectionsSwapped = activeReflections !== lastReflections
        val cadenceReached = transitionSinceLastShRebuildSeconds >= MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS

        if (!isComplete && !reflectionsSwapped && !cadenceReached) {
            return UpdateDecision.NoOp
        }

        val smoothT = rawProgress * rawProgress * (3f - 2f * rawProgress)
        transitionCrossFadeWeight = when {
            isComplete || !reflectionsChanged -> 1f

            reflectionsSwapped -> 0f

            else -> {
                // Smooth V-curve: 1.0 -> 0.0 at midpoint (0.5) -> 1.0 at completion (1.0).
                val distFromMid = abs(2f * smoothT - 1f)
                distFromMid * distFromMid * (3f - 2f * distFromMid)
            }
        }

        val targetSh = localProbeSh ?: outdoorSh
        val candidateSh = if (isComplete) {
            targetSh
        } else {
            for (i in 0 until DynamicSH.SH_COEFFS) {
                candidateBlendedSh[i] = fromSh[i] + (targetSh[i] - fromSh[i]) * smoothT
            }
            candidateBlendedSh
        }

        if (isComplete) {
            transitionActive = false
            transitionElapsedSeconds = 0f
            transitionDurationSeconds = 0f
            transitionSinceLastShRebuildSeconds = 0f
            transitionCrossFadeWeight = 1f
            fromReflections = targetReflections
            targetSh.copyInto(blendedSh, destinationOffset = 0, startIndex = 0, endIndex = blendedSh.size)
            hasBlendedSh = true
        }

        val intensity = IndirectLightManager.resolveEffectiveIblIntensity(
            lastAmbient,
            lastSkyProbeScale,
            lastLocalProbeAmbiance,
        )
        val decision = decide(candidateSh, intensity, activeReflections)
        if (decision is UpdateDecision.Rebuild) {
            if (!isComplete) {
                candidateSh.copyInto(blendedSh, destinationOffset = 0, startIndex = 0, endIndex = blendedSh.size)
                hasBlendedSh = true
            }
            transitionSinceLastShRebuildSeconds = 0f
        }
        return decision
    }

    /**
     * If any texture in [retiringTextures] is currently held as `fromReflections` or
     * `lastReflections`, immediately snap reflections to `targetReflections` (or [fallbackReflections]
     * if `targetReflections` is also retiring) while keeping SH blending intact.
     */
    fun snapReflectionsIfRetiring(
        retiringTextures: Collection<T>,
        fallbackReflections: T?,
    ): UpdateDecision<T> {
        if (retiringTextures.isEmpty() || !hasOutdoorSh || !hasAmbient) return UpdateDecision.NoOp
        val fromRetiring = fromReflections != null && retiringTextures.any { it === fromReflections }
        val lastRetiring = lastReflections != null && retiringTextures.any { it === lastReflections }
        val targetRetiring = targetReflections != null && retiringTextures.any { it === targetReflections }
        if (!fromRetiring && !lastRetiring && !targetRetiring) return UpdateDecision.NoOp

        val safeTarget = if (targetRetiring) fallbackReflections else targetReflections
        fromReflections = safeTarget
        targetReflections = safeTarget
        if (!transitionActive) {
            transitionCrossFadeWeight = 1f
        }
        val activeSh = if (hasBlendedSh) blendedSh else (localProbeSh ?: outdoorSh)
        val intensity = IndirectLightManager.resolveEffectiveIblIntensity(
            lastAmbient,
            lastSkyProbeScale,
            lastLocalProbeAmbiance,
        )
        return decide(activeSh, intensity, safeTarget)
    }

    private fun resolveTransitionReflections(): T? {
        if (!transitionActive) return targetReflections
        val rawProgress = if (transitionDurationSeconds > 0f) {
            (transitionElapsedSeconds / transitionDurationSeconds).coerceIn(0f, 1f)
        } else {
            1f
        }
        return if (rawProgress < 0.5f) fromReflections else targetReflections
    }

    /**
     * Plan an in-place intensity update when only [localProbeAmbiance] moved.
     * Returns the new intensity to apply, or `null` when no change is needed.
     */
    fun planLocalProbeAmbianceUpdate(localProbeAmbiance: Float): Float? {
        lastLocalProbeAmbiance = localProbeAmbiance
        if (!hasInstalledLight || !hasAmbient) return null
        val intensity = IndirectLightManager.resolveEffectiveIblIntensity(
            lastAmbient,
            lastSkyProbeScale,
            localProbeAmbiance,
        )
        if (abs(intensity - lastAppliedIntensity) < INTENSITY_UPDATE_EPSILON) return null
        return intensity
    }

    fun onLightBuilt(shFingerprint: Long, reflections: T?, intensity: Float) {
        hasInstalledLight = true
        lastShFingerprint = shFingerprint
        lastReflections = reflections
        lastAppliedIntensity = intensity
        transitionSinceLastShRebuildSeconds = 0f
        sinceLastShRebuildSeconds = 0f
    }

    fun onIntensityUpdated(intensity: Float) {
        lastAppliedIntensity = intensity
    }

    fun reset() {
        hasInstalledLight = false
        lastShFingerprint = null
        lastReflections = null
        localProbeSh = null
        hasOutdoorSh = false
        hasBlendedSh = false
        fromReflections = null
        targetReflections = null
        transitionActive = false
        transitionElapsedSeconds = 0f
        transitionDurationSeconds = 0f
        transitionSinceLastShRebuildSeconds = 0f
        sinceLastShRebuildSeconds = MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS
        transitionCrossFadeWeight = 1f
        hasAppliedThrottledSh = false
        throttledShElapsedSeconds = 0f
        lastThrottledSh.fill(0f)
        hasAmbient = false
        lastAppliedIntensity = -1f
    }

    private fun decide(
        activeSh: FloatArray,
        intensity: Float,
        reflections: T?,
    ): UpdateDecision<T> {
        val shFp = DynamicSH.fingerprint(activeSh, 0f)
        if (hasInstalledLight && shFp == lastShFingerprint && reflections === lastReflections) {
            return if (abs(intensity - lastAppliedIntensity) >= INTENSITY_UPDATE_EPSILON) {
                UpdateDecision.UpdateIntensityOnly(intensity)
            } else {
                UpdateDecision.NoOp
            }
        }
        return UpdateDecision.Rebuild(
            sh = activeSh.copyOf(),
            shFingerprint = shFp,
            intensity = intensity,
            reflections = reflections,
        )
    }

    private fun sanitizeShOverride(shOverride: FloatArray?): FloatArray? {
        if (shOverride == null || shOverride.size < DynamicSH.SH_COEFFS) return null
        for (i in 0 until DynamicSH.SH_COEFFS) {
            if (!shOverride[i].isFinite()) return null
        }
        return shOverride.copyOf(DynamicSH.SH_COEFFS)
    }

    companion object {
        const val DEFAULT_TRANSITION_DURATION_SECONDS = 0.35f
        const val ARCORE_HDR_TRANSITION_DURATION_SECONDS = 0.25f
        const val MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS = 0.075f
        const val TRANSITION_REBUILD_CADENCE_SECONDS = MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS
        const val ARCORE_MIN_SH_REBUILD_INTERVAL_SECONDS = 0.15f
        const val ARCORE_MIN_SH_DELTA = 0.015f
        private const val MAX_TRANSITION_DT_SECONDS = 0.5f
        private const val INTENSITY_UPDATE_EPSILON = 1e-3f
    }
}

/**
 * Dynamic-sky IBL, step 2 — the app side of the Lumiya P3 session-31 splice.
 *
 * Builds the scene's [IndirectLight] from the EnvSample.shIrradiance the core computes per
 * environment sample, and rebuilds it only when the sky actually moved: the quantized
 * fingerprint ([DynamicSH.fingerprint]) covers the SH plus the intensity, mirroring Lumiya's
 * rebuild-on-apply (FilamentEnvironment + its controller). The intensity comes from the
 * ambient ([DynamicSH.iblIntensity]) — the same Lighting.ambient the EnvironmentRenderer
 * already updates from the sample, so the IBL dims at night exactly when the flat ambient
 * does — times the sample sky's probe weight (design §6, E-6 remainder, session 262), so
 * an EEP sky that lowers `reflection_probe_ambiance` dims the probe and the lit materials'
 * amblit additive takes over the same sync. When the camera is inside a decoded Second Life
 * reflection probe (`PARAMS_REFLECTION_PROBE`, 0x90), the probe's `ambiance` further
 * attenuates the indirect light intensity via [IndirectLight.setIntensity] without rebuilding
 * the IndirectLight or skybox cubemap.
 *
 * REFLECTIONS — step 3 of the splice hands this manager the cubemap texture
 * ([ReflectionsManager]) through [update]: the Builder takes it at build time (the Java
 * API has no post-hoc attach — Builder.reflections only), so a new reflections texture
 * forces a rebuild even when the SH fingerprint did not move.
 */
class IndirectLightManager(
    private val onDiffuseShIrradianceChanged: ((FloatArray) -> Unit)? = null,
) {
    private var indirectLight: IndirectLight? = null
    private val state = IndirectLightState<Texture>()
    private val diffuseShScratch = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)

    /** True while a scene IndirectLight is attached (false before the first build / after destroy). */
    val installed: Boolean get() = indirectLight != null

    /** Last local reflection probe ambiance multiplier applied (`1.0` outdoors). */
    val localProbeAmbiance: Float get() = state.localProbeAmbiance

    /** Latest sky `reflectionProbeAmbiance` scale (`1.0` at default auto-adjust). */
    val skyProbeScale: Double get() = state.skyProbeScale

    /** Currently bound reflections cubemap texture (local probe or outdoor sky), or null. */
    val boundReflections: Texture? get() = state.boundReflections

    /** True when the live IndirectLight is currently using a local probe SH override. */
    val isUsingLocalProbeSh: Boolean get() = state.isUsingLocalProbeSh

    /** True while a temporal SH / specular cross-fade transition is in progress. */
    val isTransitioning: Boolean get() = state.isTransitioning

    /** True while an active transition is swapping between two different reflections cubemaps. */
    val isReflectionsTransitioning: Boolean get() = state.isReflectionsTransitioning

    /** Current specular cross-fade weight (`0f..1f`) across a probe transition window. */
    val specularCrossFadeWeight: Float get() = state.specularCrossFadeWeight

    /** Last applied Filament IndirectLight intensity (`0f` before first build). */
    val currentIntensity: Float get() = indirectLight?.intensity ?: 0f

    /** Copies the active 2-band diffuse SH irradiance (`L00..L11`, pre-multiplied by intensity * PI) into [out12]. */
    fun copyActiveDiffuseShIrradiance(out12: FloatArray) {
        state.copyActiveDiffuseShIrradiance(out12)
    }

    /**
     * Resolves the effective IBL intensity for a local reflection probe using the latest raw sky
     * ambient and sky probe scale, scaled by the probe's own clamped [probeAmbiance].
     */
    fun resolveEffectiveIblIntensityForProbe(
        probeAmbiance: Float,
        fallbackAmbient: FloatArray,
    ): Float = state.resolveEffectiveIblIntensityForProbe(probeAmbiance, fallbackAmbient)

    /** Rebuilds since creation (surfaced as WorldStats.iblRebuilds). */
    var rebuilds: Int = 0
        private set

    /**
     * Applies one environment sample's IBL. Returns true when the IndirectLight was rebuilt
     * (SH fingerprint moved, or the reflections texture changed); false when the existing
     * IndirectLight stood (updating its intensity in-place if only intensity moved).
     */
    fun update(
        engine: Engine,
        scene: Scene,
        sh: FloatArray,
        ambient: FloatArray,
        reflections: Texture? = null,
        probeScale: Double = Amblit.PROBE_AMBIANCE_AUTO_ADJUST,
        localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    ): Boolean = applyDecision(
        engine = engine,
        scene = scene,
        decision = state.planEnvironmentUpdate(
            sh = sh,
            ambient = ambient,
            reflections = reflections,
            probeScale = probeScale,
            localProbeAmbiance = localProbeAmbiance,
        ),
    )

    /**
     * Swaps the live [IndirectLight]'s reflections cubemap and optional local probe 3-band SH
     * irradiance override (e.g. entering a ready local probe or reverting to the outdoor sky
     * cubemap + outdoor sky SH when [shOverride] is `null`) without waiting for the next 1 Hz
     * environment sync. Returns true when [IndirectLight] was rebuilt.
     */
    fun updateReflections(
        engine: Engine,
        scene: Scene,
        reflections: Texture?,
        shOverride: FloatArray? = null,
        transitionSeconds: Float = 0f,
        dtSeconds: Float = 0f,
        minRebuildIntervalSeconds: Float = 0f,
    ): Boolean = applyDecision(
        engine = engine,
        scene = scene,
        decision = state.planReflectionsUpdate(
            reflections = reflections,
            shOverride = shOverride,
            transitionSeconds = transitionSeconds,
            dtSeconds = dtSeconds,
            minRebuildIntervalSeconds = minRebuildIntervalSeconds,
        ),
    )

    /**
     * Cadence- and delta-throttled live 3-band SH override update for continuous 60 Hz ARCore
     * Environmental HDR light estimation. Returns true when [IndirectLight] was rebuilt.
     */
    fun updateThrottledShOverride(
        engine: Engine,
        scene: Scene,
        reflections: Texture?,
        shOverride: FloatArray,
        dtSeconds: Float,
        minRebuildIntervalSeconds: Float = IndirectLightState.ARCORE_MIN_SH_REBUILD_INTERVAL_SECONDS,
        minShDelta: Float = IndirectLightState.ARCORE_MIN_SH_DELTA,
    ): Boolean = applyDecision(
        engine = engine,
        scene = scene,
        decision = state.planThrottledShOverrideUpdate(
            reflections = reflections,
            shOverride = shOverride,
            dtSeconds = dtSeconds,
            minRebuildIntervalSeconds = minRebuildIntervalSeconds,
            minShDelta = minShDelta,
        ),
    )

    /**
     * Advance any in-flight temporal SH + specular cross-fade transition by [dtSeconds].
     * Returns true when [IndirectLight] was rebuilt for the interpolated SH or midpoint cubemap swap.
     */
    fun stepTransition(
        engine: Engine,
        scene: Scene,
        dtSeconds: Float,
    ): Boolean = applyDecision(
        engine = engine,
        scene = scene,
        decision = state.stepTransition(dtSeconds),
    )

    /**
     * Immediately snap reflections away from any texture in [retiringTextures] before deferred
     * destruction so `scene.indirectLight` never references a destroyed cubemap handle.
     */
    fun snapReflectionsIfRetiring(
        engine: Engine,
        scene: Scene,
        retiringTextures: Collection<Texture>,
        fallbackReflections: Texture?,
    ): Boolean = applyDecision(
        engine = engine,
        scene = scene,
        decision = state.snapReflectionsIfRetiring(retiringTextures, fallbackReflections),
    )

    /**
     * Smoothly updates the live [IndirectLight] intensity for a changed camera-enclosing
     * reflection probe ambiance without rebuilding the IndirectLight or cubemap.
     * Returns true when Filament's intensity was updated.
     */
    fun updateLocalProbeAmbiance(localProbeAmbiance: Float): Boolean {
        val nextIntensity = state.planLocalProbeAmbianceUpdate(localProbeAmbiance) ?: return false
        val existing = indirectLight ?: return false
        existing.intensity = nextIntensity
        state.onIntensityUpdated(nextIntensity)
        notifyDiffuseShChanged()
        return true
    }

    fun destroy(engine: Engine, scene: Scene) {
        scene.indirectLight = null
        indirectLight?.let { engine.destroyIndirectLight(it) }
        indirectLight = null
        state.reset()
        notifyDiffuseShChanged()
    }

    private fun notifyDiffuseShChanged() {
        val listener = onDiffuseShIrradianceChanged ?: return
        state.copyActiveDiffuseShIrradiance(diffuseShScratch)
        listener(diffuseShScratch)
    }

    private fun applyDecision(
        engine: Engine,
        scene: Scene,
        decision: IndirectLightState.UpdateDecision<Texture>,
    ): Boolean = when (decision) {
        IndirectLightState.UpdateDecision.NoOp -> false

        is IndirectLightState.UpdateDecision.UpdateIntensityOnly -> {
            val existing = indirectLight
            if (existing != null) {
                existing.intensity = decision.intensity
                state.onIntensityUpdated(decision.intensity)
                notifyDiffuseShChanged()
            }
            false
        }

        is IndirectLightState.UpdateDecision.Rebuild -> {
            val oldLight = indirectLight
            val builder = IndirectLight.Builder()
                .irradiance(3, decision.sh)
                .intensity(decision.intensity)
            if (decision.reflections != null) builder.reflections(decision.reflections)
            val newLight = builder.build(engine)
            indirectLight = newLight
            scene.indirectLight = newLight
            oldLight?.let { engine.destroyIndirectLight(it) }
            state.onLightBuilt(
                shFingerprint = decision.shFingerprint,
                reflections = decision.reflections,
                intensity = decision.intensity,
            )
            notifyDiffuseShChanged()
            rebuilds++
            true
        }
    }

    companion object {
        /**
         * Resolves effective Filament IBL intensity by scaling the sky-derived intensity
         * ([DynamicSH.iblIntensity]) by the enclosing local reflection probe's [localProbeAmbiance]
         * (`1.0` outdoors, `0.0` inside a dark enclosed probe).
         */
        fun resolveEffectiveIblIntensity(
            ambient: FloatArray,
            probeScale: Double = Amblit.PROBE_AMBIANCE_AUTO_ADJUST,
            localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ): Float {
            val base = DynamicSH.iblIntensity(ambient, probeScale)
            val localScale = if (localProbeAmbiance.isFinite()) {
                localProbeAmbiance.coerceIn(REFLECTION_PROBE_MIN_AMBIANCE, REFLECTION_PROBE_MAX_AMBIANCE)
            } else {
                LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE
            }
            return (base * localScale).coerceIn(0f, DynamicSH.IBL_INTENSITY_MAX)
        }
    }
}
