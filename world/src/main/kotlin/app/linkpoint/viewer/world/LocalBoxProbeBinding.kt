package app.linkpoint.viewer.world

import app.linkpoint.core.env.Amblit
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.REFLECTION_PROBE_MAX_AMBIANCE
import app.linkpoint.core.scene.REFLECTION_PROBE_MIN_AMBIANCE
import app.linkpoint.core.scene.Vec3
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.PI

/**
 * Pure-Kotlin safety guard and state coordinator for oriented box reflection probe parallax
 * uniforms (`uLocalProbeWeight`, `uLocalProbeCenter`, `uLocalProbeAxisX/Y/Z`,
 * `uLocalProbeHalfExtents`, `uLocalProbeParams`, `uLocalProbeMap`) on lit prim materials.
 *
 * Ensures every newly created lit prim `MaterialInstance` defaults `uLocalProbeMap` to
 * `Materials.whiteCubemap` and `uLocalProbeWeight` to `0f`, and rebinds all active and retired
 * `MaterialInstance`s back to `whiteCubemap` before any local probe cubemap is retired so
 * Filament 1.81 never aborts in `FMaterialInstance::commit()` on a dangling sampler handle.
 */
internal object LocalBoxProbeBindingLogic {
    const val PARAM_WEIGHT = "uLocalProbeWeight"
    const val PARAM_CENTER = "uLocalProbeCenter"
    const val PARAM_AXIS_X = "uLocalProbeAxisX"
    const val PARAM_AXIS_Y = "uLocalProbeAxisY"
    const val PARAM_AXIS_Z = "uLocalProbeAxisZ"
    const val PARAM_HALF_EXTENTS = "uLocalProbeHalfExtents"
    const val PARAM_PARAMS = "uLocalProbeParams"
    const val PARAM_MAP = "uLocalProbeMap"

    data class BoxProbeParamCaps(
        val hasWeight: Boolean,
        val hasCenter: Boolean,
        val hasAxisX: Boolean,
        val hasAxisY: Boolean,
        val hasAxisZ: Boolean,
        val hasHalfExtents: Boolean,
        val hasParams: Boolean,
        val hasMap: Boolean,
    ) {
        val hasBoxProbeParams: Boolean
            get() = hasWeight && hasCenter && hasAxisX && hasAxisY && hasAxisZ && hasHalfExtents && hasParams && hasMap

        companion object {
            inline fun resolve(hasParameter: (String) -> Boolean): BoxProbeParamCaps = BoxProbeParamCaps(
                hasWeight = hasParameter(PARAM_WEIGHT),
                hasCenter = hasParameter(PARAM_CENTER),
                hasAxisX = hasParameter(PARAM_AXIS_X),
                hasAxisY = hasParameter(PARAM_AXIS_Y),
                hasAxisZ = hasParameter(PARAM_AXIS_Z),
                hasHalfExtents = hasParameter(PARAM_HALF_EXTENTS),
                hasParams = hasParameter(PARAM_PARAMS),
                hasMap = hasParameter(PARAM_MAP),
            )
        }
    }

    data class BoxProbeUniforms(
        val center: Vec3,
        val axisX: Vec3,
        val axisY: Vec3,
        val axisZ: Vec3,
        val halfExtents: Vec3,
        val maxMipLevel: Float,
        val iblIntensity: Float,
        val weight: Float,
        val isSphere: Boolean = false,
        val useNativeIbl: Boolean = false,
    ) {
        companion object {
            fun fromTransform(
                center: Vec3,
                rotation: Quat,
                halfExtents: Vec3,
                maxMipLevel: Float,
                iblIntensity: Float,
                weight: Float,
                isSphere: Boolean = false,
                useNativeIbl: Boolean = false,
            ): BoxProbeUniforms = BoxProbeUniforms(
                center = center,
                axisX = rotation.rotate(Vec3(1f, 0f, 0f)).normalized(),
                axisY = rotation.rotate(Vec3(0f, 1f, 0f)).normalized(),
                axisZ = rotation.rotate(Vec3(0f, 0f, 1f)).normalized(),
                halfExtents = Vec3(
                    kotlin.math.abs(halfExtents.x).coerceAtLeast(0.01f),
                    kotlin.math.abs(halfExtents.y).coerceAtLeast(0.01f),
                    kotlin.math.abs(halfExtents.z).coerceAtLeast(0.01f),
                ),
                maxMipLevel = if (maxMipLevel.isFinite()) maxMipLevel.coerceAtLeast(0f) else 0f,
                iblIntensity = if (iblIntensity.isFinite()) iblIntensity.coerceAtLeast(0f) else 0f,
                weight = if (weight.isFinite()) weight.coerceIn(0f, 1f) else 0f,
                isSphere = isSphere,
                useNativeIbl = useNativeIbl,
            )
        }
    }

    /**
     * Returns true when a local box probe bucket should rely on Filament's native
     * `Scene.indirectLight` (preserving `material.ambientOcclusion`, SSAO, bent normals,
     * clearcoat IBL, and sheen IBL) rather than replacing IBL in `postLightingColor`.
     *
     * Requires the probe to be the camera-enclosing probe AND for `Scene.indirectLight` to
     * already hold this probe's cubemap and (when available) settled local SH irradiance so
     * entry, exit, and camera-probe handoffs never pop or double-count indirect radiance.
     */
    fun shouldUseNativeIblForProbe(
        isCameraProbe: Boolean,
        iblInstalled: Boolean,
        boundReflectionsMatchesProbe: Boolean,
        isReflectionsTransitioning: Boolean,
        probeHasSh: Boolean,
        isUsingLocalProbeSh: Boolean,
    ): Boolean = isCameraProbe &&
        iblInstalled &&
        boundReflectionsMatchesProbe &&
        !isReflectionsTransitioning &&
        (!probeHasSh || isUsingLocalProbeSh)

    /**
     * Resolves the bucket `uLocalProbeWeight` for a local box probe.
     *
     * Both secondary probes and camera probes keep full bucket weight (`1f`): secondary probes
     * and camera probes awaiting a native-IBL cubemap transition never dip toward the previous
     * environment mid-handoff, and once `useNativeIbl` is active, keeping weight `1f` preserves
     * cubemap lifetime tracking while `uLocalProbeParams.w > 0.5` skips `postAdd` in the shader.
     */
    fun resolveBucketProbeWeight(): Float = 1f

    /**
     * Resolves the calibrated scene-referred radiance scale for oriented box reflection
     * probes captured by [LocalProbeCapturePass] at the 1.0 exposure baseline, scaled by
     * the probe's clamped [localProbeAmbiance].
     *
     * Decoupled from [DynamicSH.iblIntensity] so scene-referred local cubemaps never receive the
     * 4x sky-SH multiplier before `getExposure()` runs in `postLightingColor`.
     */
    fun resolveRadianceScale(
        probeScale: Double = Amblit.PROBE_AMBIANCE_AUTO_ADJUST,
        localProbeAmbiance: Float = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
    ): Float {
        val base = if (probeScale.isFinite()) {
            Amblit.probeMixWeights(probeScale).probeWeight.toFloat().coerceIn(0f, 1f)
        } else {
            1f
        }
        val localScale = if (localProbeAmbiance.isFinite()) {
            localProbeAmbiance.coerceIn(REFLECTION_PROBE_MIN_AMBIANCE, REFLECTION_PROBE_MAX_AMBIANCE)
        } else {
            LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE
        }
        return (base * localScale).coerceAtLeast(0f)
    }

    /**
     * Pre-scales a probe's 2-band diffuse SH irradiance (`sh27[0..11]`) by
     * `effectiveIblIntensity * PI` into the reusable [out12] scratch buffer, sanitizing non-finite
     * coefficients to `0f`. Returns `false` when [sh27] is `null` (async SH readback still pending)
     * so callers fall back to global diffuse SH; returns `true` when [sh27] is available (including
     * when `effectiveIblIntensity == 0f` for dark enclosed probes so [out12] binds zero irradiance).
     */
    fun scaleProbeDiffuseSh(
        sh27: FloatArray?,
        effectiveIblIntensity: Float,
        out12: FloatArray,
    ): Boolean {
        if (sh27 == null) return false
        val count = minOf(out12.size, IblDiffuseShBindingLogic.COEFF_COUNT)
        val safeIntensity = if (effectiveIblIntensity.isFinite()) effectiveIblIntensity.coerceAtLeast(0f) else 0f
        val scale = safeIntensity * PI.toFloat()
        for (i in 0 until count) {
            val raw = if (i < sh27.size) sh27[i] else 0f
            val scaled = if (raw.isFinite()) raw * scale else 0f
            out12[i] = if (scaled.isFinite()) scaled else 0f
        }
        return true
    }

    fun resolveScaledProbeDiffuseSh(
        sh27: FloatArray?,
        effectiveIblIntensity: Float,
        out12: FloatArray,
    ): FloatArray? = if (scaleProbeDiffuseSh(sh27, effectiveIblIntensity, out12)) out12 else null

    /**
     * Delta mask describing which oriented box reflection probe uniforms need to be written for a
     * broadcast. During 0.35s probe cross-fades where only `uLocalProbeWeight` moves, only
     * [writeWeight] is set — cutting per-instance JNI writes from 8 to 1. When only a bucket's
     * per-probe diffuse SH changes, only [writeDiffuseSh] is set so cubemap and box geometry
     * uniforms are not rewritten.
     */
    data class BoxProbeUpdateDelta(
        val writeMap: Boolean = false,
        val writeWeight: Boolean = false,
        val writeGeometry: Boolean = false,
        val writeParams: Boolean = false,
        val writeDiffuseSh: Boolean = false,
    ) {
        val hasChanges: Boolean
            get() = writeMap || writeWeight || writeGeometry || writeParams || writeDiffuseSh

        val isUnbind: Boolean
            get() = writeMap && writeWeight && !writeGeometry && !writeParams

        companion object {
            val NONE = BoxProbeUpdateDelta()

            /** Used at MaterialInstance creation or initial bind to write all 8 parameters. */
            val FULL = BoxProbeUpdateDelta(
                writeMap = true,
                writeWeight = true,
                writeGeometry = true,
                writeParams = true,
            )

            /** Used at initial bind when the probe also supplies per-probe 2-band diffuse SH. */
            val FULL_WITH_SH = BoxProbeUpdateDelta(
                writeMap = true,
                writeWeight = true,
                writeGeometry = true,
                writeParams = true,
                writeDiffuseSh = true,
            )

            /** Used when only per-probe 2-band diffuse SH coefficients changed on an active bucket. */
            val DIFFUSE_SH_ONLY = BoxProbeUpdateDelta(
                writeDiffuseSh = true,
            )

            /** Used when disabling an active box probe back to `whiteCubemap` with weight 0. */
            val UNBIND = BoxProbeUpdateDelta(
                writeMap = true,
                writeWeight = true,
                writeGeometry = false,
                writeParams = false,
            )

            /** Used when disabling an active box probe that also had per-probe diffuse SH bound. */
            val UNBIND_WITH_SH = BoxProbeUpdateDelta(
                writeMap = true,
                writeWeight = true,
                writeGeometry = false,
                writeParams = false,
                writeDiffuseSh = true,
            )
        }
    }

    inline fun <T : Any> applyBoxProbeParams(
        probeTexture: T?,
        fallbackCubemap: T,
        uniforms: BoxProbeUniforms?,
        caps: BoxProbeParamCaps,
        delta: BoxProbeUpdateDelta = BoxProbeUpdateDelta.FULL,
        setFloat: (String, Float) -> Unit,
        setFloat3: (String, Float, Float, Float) -> Unit,
        setFloat4: (String, Float, Float, Float, Float) -> Unit,
        setCubemap: (String, T) -> Unit,
    ) {
        if (!caps.hasBoxProbeParams || !delta.hasChanges) return
        val active = probeTexture != null && uniforms != null && uniforms.weight > 1e-4f
        if (active) {
            if (delta.writeMap) {
                setCubemap(PARAM_MAP, probeTexture)
            }
            if (delta.writeWeight) {
                setFloat(PARAM_WEIGHT, uniforms.weight)
            }
            if (delta.writeGeometry) {
                setFloat3(PARAM_CENTER, uniforms.center.x, uniforms.center.y, uniforms.center.z)
                setFloat3(PARAM_AXIS_X, uniforms.axisX.x, uniforms.axisX.y, uniforms.axisX.z)
                setFloat3(PARAM_AXIS_Y, uniforms.axisY.x, uniforms.axisY.y, uniforms.axisY.z)
                setFloat3(PARAM_AXIS_Z, uniforms.axisZ.x, uniforms.axisZ.y, uniforms.axisZ.z)
                setFloat3(PARAM_HALF_EXTENTS, uniforms.halfExtents.x, uniforms.halfExtents.y, uniforms.halfExtents.z)
            }
            if (delta.writeParams) {
                setFloat4(
                    PARAM_PARAMS,
                    uniforms.maxMipLevel,
                    uniforms.iblIntensity,
                    if (uniforms.isSphere) 1f else 0f,
                    if (uniforms.useNativeIbl) 1f else 0f,
                )
            }
        } else {
            if (delta.writeMap) {
                setCubemap(PARAM_MAP, fallbackCubemap)
            }
            if (delta.writeWeight) {
                setFloat(PARAM_WEIGHT, 0f)
            }
            if (delta.writeGeometry) {
                setFloat3(PARAM_CENTER, 0f, 0f, 0f)
                setFloat3(PARAM_AXIS_X, 1f, 0f, 0f)
                setFloat3(PARAM_AXIS_Y, 0f, 1f, 0f)
                setFloat3(PARAM_AXIS_Z, 0f, 0f, 1f)
                setFloat3(PARAM_HALF_EXTENTS, 1f, 1f, 1f)
            }
            if (delta.writeParams) {
                setFloat4(PARAM_PARAMS, 0f, 0f, 0f, 0f)
            }
        }
    }

    /**
     * Returns true when a box probe broadcast only needs to visit active lit prim
     * `MaterialInstance`s (skipping retired pools). Unbinds (`boundTexture == null`) and cubemap
     * texture swaps (`delta.writeMap`) still visit retired pools to uphold Filament 1.81 cubemap
     * lifetime safety.
     */
    fun shouldTargetActiveInstancesOnly(
        boundTexture: Any?,
        delta: BoxProbeUpdateDelta,
    ): Boolean = boundTexture != null && !delta.writeMap

    /**
     * Dispatch a [BoxProbeUpdateDelta] across active lit prim instances only for active probe
     * bindings, while sweeping both active and retired instances on [BoxProbeUpdateDelta.UNBIND]
     * so disabled or retiring probe cubemaps never leave dangling sampler handles.
     */
    inline fun <MI> dispatchBoxProbeUpdate(
        delta: BoxProbeUpdateDelta,
        forEachActive: ((MI) -> Unit) -> Unit,
        forEachRetired: ((MI) -> Unit) -> Unit,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline applyToInstance: (MI) -> Unit,
    ): Int {
        if (!delta.hasChanges) return 0
        var updated = 0
        forEachActive { mi ->
            if (isInstanceAlive(mi)) {
                applyToInstance(mi)
                updated++
            }
        }
        if (delta.isUnbind) {
            forEachRetired { mi ->
                if (isInstanceAlive(mi)) {
                    applyToInstance(mi)
                    updated++
                }
            }
        }
        return updated
    }

    /**
     * Unbind every live and retired lit prim [MaterialInstance] back to [fallbackCubemap] and
     * `uLocalProbeWeight = 0f` before retiring/destroying any local probe cubemap.
     */
    inline fun <MI, T : Any> unbindAllInstancesToFallback(
        activeInstances: Iterable<MI>,
        retiredInstances: Iterable<MI>,
        fallbackCubemap: T,
        isInstanceAlive: (MI) -> Boolean,
        capsFor: (MI) -> BoxProbeParamCaps,
        setFloat: (MI, String, Float) -> Unit,
        setCubemap: (MI, String, T) -> Unit,
        onRestoreDiffuseSh: (MI) -> Unit = {},
    ): Int {
        var unbound = 0
        for (mi in activeInstances) {
            if (!isInstanceAlive(mi)) continue
            if (!capsFor(mi).hasBoxProbeParams) continue
            setCubemap(mi, PARAM_MAP, fallbackCubemap)
            setFloat(mi, PARAM_WEIGHT, 0f)
            onRestoreDiffuseSh(mi)
            unbound++
        }
        for (mi in retiredInstances) {
            if (!isInstanceAlive(mi)) continue
            if (!capsFor(mi).hasBoxProbeParams) continue
            setCubemap(mi, PARAM_MAP, fallbackCubemap)
            setFloat(mi, PARAM_WEIGHT, 0f)
            unbound++
        }
        return unbound
    }

    /**
     * Unbind all active and retired lit prim [MaterialInstance]s back to [fallbackCubemap] and
     * `uLocalProbeWeight = 0f` only when either [globalState] or [bucketCoordinator] currently
     * holds a bound local box probe. Returns `0` immediately in O(1) without allocating or
     * visiting instances when no local box probe is bound.
     */
    inline fun <MI : Any, T : Any> unbindAllInstancesIfBound(
        globalState: LocalBoxProbeBindingState<T>,
        bucketCoordinator: LocalBoxProbeBucketCoordinator<MI, T>,
        activeInstances: () -> Iterable<MI>,
        retiredInstances: () -> Iterable<MI>,
        fallbackCubemap: T,
        isInstanceAlive: (MI) -> Boolean,
        capsFor: (MI) -> BoxProbeParamCaps,
        setFloat: (MI, String, Float) -> Unit,
        setCubemap: (MI, String, T) -> Unit,
        onRestoreDiffuseSh: (MI) -> Unit = {},
    ): Int {
        if (!globalState.hasBoundProbe && !bucketCoordinator.hasAnyBoundProbe()) return 0
        val hadDiffuseSh = globalState.hasBoundDiffuseSh || bucketCoordinator.hasAnyBoundDiffuseSh()
        val _ = globalState.clear()
        bucketCoordinator.clearStates()
        return unbindAllInstancesToFallback(
            activeInstances = activeInstances(),
            retiredInstances = retiredInstances(),
            fallbackCubemap = fallbackCubemap,
            isInstanceAlive = isInstanceAlive,
            capsFor = capsFor,
            setFloat = setFloat,
            setCubemap = setCubemap,
            onRestoreDiffuseSh = { mi -> if (hadDiffuseSh) onRestoreDiffuseSh(mi) },
        )
    }

    /**
     * Unbind any active probe buckets currently referencing [retiringTextures] and sweep all
     * retired lit prim pools via [forEachRetired] back to [fallbackCubemap] and
     * `uLocalProbeWeight = 0f` before deferred texture destruction.
     */
    inline fun <MI : Any, T : Any> unbindRetiringProbeInstances(
        retiringTextures: Collection<T>,
        bucketCoordinator: LocalBoxProbeBucketCoordinator<MI, T>,
        forEachRetired: ((MI) -> Unit) -> Unit,
        fallbackCubemap: T,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline capsFor: (MI) -> BoxProbeParamCaps,
        crossinline setFloat: (MI, String, Float) -> Unit,
        crossinline setCubemap: (MI, String, T) -> Unit,
        crossinline onRestoreDiffuseSh: (MI) -> Unit = {},
    ): Int {
        if (retiringTextures.isEmpty()) return 0
        var unbound = 0
        val affectedProbes = bucketCoordinator.probesReferencingAny(retiringTextures)
        for (probeId in affectedProbes) {
            unbound += bucketCoordinator.updateProbe(
                probeLocalId = probeId,
                texture = null,
                uniforms = null,
                isInstanceAlive = isInstanceAlive,
                applyToInstance = { mi, _, _, delta ->
                    if (capsFor(mi).hasBoxProbeParams) {
                        setCubemap(mi, PARAM_MAP, fallbackCubemap)
                        setFloat(mi, PARAM_WEIGHT, 0f)
                    }
                    if (delta.writeDiffuseSh) {
                        onRestoreDiffuseSh(mi)
                    }
                },
            )
        }
        forEachRetired { mi ->
            if (isInstanceAlive(mi) && capsFor(mi).hasBoxProbeParams) {
                setCubemap(mi, PARAM_MAP, fallbackCubemap)
                setFloat(mi, PARAM_WEIGHT, 0f)
                unbound++
            }
        }
        return unbound
    }
}

/**
 * Pure-Kotlin per-probe instance bucket coordinator for [Materials].
 *
 * Groups active lit `MaterialInstance`s by their enclosing local probe `localId` (up to 4 active
 * probes) and maintains an independent [LocalBoxProbeBindingState] per probe so cubemap, geometry,
 * or quantized weight updates only write JNI uniforms to instances in the affected probe bucket.
 */
internal class LocalBoxProbeBucketCoordinator<MI : Any, T : Any> {
    private val buckets = HashMap<Long, MutableSet<MI>>()
    private val instanceToProbe = IdentityHashMap<MI, Long>()
    private val states = HashMap<Long, LocalBoxProbeBindingState<T>>()
    private val staleIdsScratch = ArrayList<Long>(4)

    val activeProbeCount: Int get() = states.size

    fun bucketSize(probeLocalId: Long): Int = buckets[probeLocalId]?.size ?: 0

    fun probeIdFor(instance: MI): Long? = instanceToProbe[instance]

    fun register(probeLocalId: Long, instance: MI) {
        if (probeLocalId == 0L) return
        val previousProbeId = instanceToProbe.put(instance, probeLocalId)
        if (previousProbeId != null && previousProbeId != probeLocalId) {
            buckets[previousProbeId]?.let { prevBucket ->
                prevBucket.remove(instance)
                if (prevBucket.isEmpty()) buckets.remove(previousProbeId)
            }
        }
        val bucket = buckets.getOrPut(probeLocalId) {
            Collections.newSetFromMap(IdentityHashMap())
        }
        bucket.add(instance)
    }

    fun onInstanceRetired(instance: MI): Long? {
        val probeId = instanceToProbe.remove(instance) ?: return null
        buckets[probeId]?.let { bucket ->
            bucket.remove(instance)
            if (bucket.isEmpty()) buckets.remove(probeId)
        }
        return probeId
    }

    fun currentTexture(probeLocalId: Long): T? = states[probeLocalId]?.currentTexture

    fun currentUniforms(probeLocalId: Long): LocalBoxProbeBindingLogic.BoxProbeUniforms? = states[probeLocalId]?.currentUniforms

    fun currentDiffuseSh(probeLocalId: Long): FloatArray? = states[probeLocalId]?.currentDiffuseSh

    fun hasBoundProbe(probeLocalId: Long): Boolean = states[probeLocalId]?.hasBoundProbe == true

    fun hasBoundDiffuseSh(probeLocalId: Long): Boolean = states[probeLocalId]?.let { it.hasBoundProbe && it.hasBoundDiffuseSh } == true

    fun hasBoundDiffuseShForInstance(instance: MI): Boolean {
        val probeId = instanceToProbe[instance] ?: return false
        return hasBoundDiffuseSh(probeId)
    }

    fun hasAnyBoundProbe(): Boolean {
        if (states.isEmpty()) return false
        for (state in states.values) {
            if (state.hasBoundProbe) return true
        }
        return false
    }

    fun hasAnyBoundDiffuseSh(): Boolean {
        if (states.isEmpty()) return false
        for (state in states.values) {
            if (state.hasBoundProbe && state.hasBoundDiffuseSh) return true
        }
        return false
    }

    fun referencesAny(textures: Collection<T>): Boolean {
        if (textures.isEmpty()) return false
        for (state in states.values) {
            if (state.referencesAny(textures)) return true
        }
        return false
    }

    fun probesReferencingAny(textures: Collection<T>): List<Long> {
        if (textures.isEmpty() || states.isEmpty()) return emptyList()
        val result = ArrayList<Long>(states.size)
        for ((probeId, state) in states.entries) {
            if (state.referencesAny(textures)) {
                result.add(probeId)
            }
        }
        return result
    }

    inline fun updateProbe(
        probeLocalId: Long,
        texture: T?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline applyToInstance: (
            MI,
            T?,
            LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) -> Unit,
    ): Int = updateProbe(
        probeLocalId = probeLocalId,
        texture = texture,
        uniforms = uniforms,
        diffuseSh12 = null,
        isInstanceAlive = isInstanceAlive,
        applyToInstance = applyToInstance,
    )

    inline fun updateProbe(
        probeLocalId: Long,
        texture: T?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        diffuseSh12: FloatArray?,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline applyToInstance: (
            MI,
            T?,
            LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) -> Unit,
    ): Int {
        if (probeLocalId == 0L) return 0
        val state = states.getOrPut(probeLocalId) { LocalBoxProbeBindingState() }
        val delta = state.update(texture, uniforms, diffuseSh12)
        if (!delta.hasChanges) {
            if (!state.hasBoundProbe) {
                states.remove(probeLocalId)
            }
            return 0
        }
        val boundTex = state.currentTexture
        val boundUniforms = state.currentUniforms
        if (!state.hasBoundProbe) {
            states.remove(probeLocalId)
        }
        val bucket = buckets[probeLocalId] ?: return 0
        var updated = 0
        for (mi in bucket) {
            if (isInstanceAlive(mi)) {
                applyToInstance(mi, boundTex, boundUniforms, delta)
                updated++
            }
        }
        return updated
    }

    inline fun updateProbeFromTransform(
        probeLocalId: Long,
        texture: T?,
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        rotX: Float,
        rotY: Float,
        rotZ: Float,
        rotW: Float,
        halfExtentX: Float,
        halfExtentY: Float,
        halfExtentZ: Float,
        maxMipLevel: Float,
        iblIntensity: Float,
        weight: Float,
        isSphere: Boolean = false,
        useNativeIbl: Boolean = false,
        diffuseSh12: FloatArray? = null,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline applyToInstance: (
            MI,
            T?,
            LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) -> Unit,
    ): Int {
        if (probeLocalId == 0L) return 0
        val state = states.getOrPut(probeLocalId) { LocalBoxProbeBindingState() }
        val delta = state.updateFromTransform(
            texture = texture,
            centerX = centerX,
            centerY = centerY,
            centerZ = centerZ,
            rotX = rotX,
            rotY = rotY,
            rotZ = rotZ,
            rotW = rotW,
            halfExtentX = halfExtentX,
            halfExtentY = halfExtentY,
            halfExtentZ = halfExtentZ,
            maxMipLevel = maxMipLevel,
            iblIntensity = iblIntensity,
            weight = weight,
            isSphere = isSphere,
            useNativeIbl = useNativeIbl,
            diffuseSh12 = diffuseSh12,
        )
        if (!delta.hasChanges) {
            if (!state.hasBoundProbe) {
                val _ = states.remove(probeLocalId)
            }
            return 0
        }
        val boundTex = state.currentTexture
        val boundUniforms = state.currentUniforms
        if (!state.hasBoundProbe) {
            val _ = states.remove(probeLocalId)
        }
        val bucket = buckets[probeLocalId] ?: return 0
        var updated = 0
        for (mi in bucket) {
            if (isInstanceAlive(mi)) {
                applyToInstance(mi, boundTex, boundUniforms, delta)
                updated++
            }
        }
        return updated
    }

    inline fun unbindInactiveProbes(
        activeProbeIds: Set<Long>,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline applyToInstance: (
            MI,
            T?,
            LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) -> Unit,
    ): Int {
        if (states.isEmpty()) return 0
        staleIdsScratch.clear()
        for (probeId in states.keys) {
            if (probeId !in activeProbeIds) {
                val _ = staleIdsScratch.add(probeId)
            }
        }
        if (staleIdsScratch.isEmpty()) return 0
        var updated = 0
        for (i in 0 until staleIdsScratch.size) {
            val probeId = staleIdsScratch[i]
            updated += updateProbe(
                probeLocalId = probeId,
                texture = null,
                uniforms = null,
                isInstanceAlive = isInstanceAlive,
                applyToInstance = applyToInstance,
            )
        }
        staleIdsScratch.clear()
        return updated
    }

    fun clearStates() {
        states.clear()
    }

    fun clearAll() {
        states.clear()
        buckets.clear()
        instanceToProbe.clear()
    }
}

/** Pure-Kotlin deduplicating binding state for [Materials.bindLocalBoxProbe]. */
internal class LocalBoxProbeBindingState<T : Any> {
    var currentTexture: T? = null
        private set
    var currentUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null
        private set

    internal var uniformRebuildCount: Int = 0
        private set

    private var hasCachedRotation: Boolean = false
    private var lastRotX: Float = 0f
    private var lastRotY: Float = 0f
    private var lastRotZ: Float = 0f
    private var lastRotW: Float = 1f

    private val storedDiffuseSh = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)
    var hasBoundDiffuseSh: Boolean = false
        private set

    val hasBoundProbe: Boolean get() = currentTexture != null && (currentUniforms?.weight ?: 0f) > 1e-4f

    val currentDiffuseSh: FloatArray?
        get() = if (hasBoundProbe && hasBoundDiffuseSh) storedDiffuseSh else null

    /**
     * Scalar-input update path that checks texture, transform, scale, mip level, intensity,
     * quantized weight, and optional 12-float 2-band diffuse SH in scalar registers before
     * allocating [LocalBoxProbeBindingLogic.BoxProbeUniforms] or [Vec3] axis/half-extent objects.
     * Steady-state frames return [BoxProbeUpdateDelta.NONE] with zero heap allocations.
     */
    fun updateFromTransform(
        texture: T?,
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        rotX: Float,
        rotY: Float,
        rotZ: Float,
        rotW: Float,
        halfExtentX: Float,
        halfExtentY: Float,
        halfExtentZ: Float,
        maxMipLevel: Float,
        iblIntensity: Float,
        weight: Float,
        isSphere: Boolean = false,
        useNativeIbl: Boolean = false,
        diffuseSh12: FloatArray? = null,
    ): LocalBoxProbeBindingLogic.BoxProbeUpdateDelta {
        val clampedWeight = if (weight.isFinite()) weight.coerceIn(0f, 1f) else 0f
        val effectiveTex = if (texture != null && clampedWeight > 1e-4f) texture else null
        if (effectiveTex == null) {
            hasCachedRotation = false
            return updateInternal(null, null, null)
        }

        val hx = kotlin.math.abs(halfExtentX).coerceAtLeast(0.01f)
        val hy = kotlin.math.abs(halfExtentY).coerceAtLeast(0.01f)
        val hz = kotlin.math.abs(halfExtentZ).coerceAtLeast(0.01f)
        val mip = if (maxMipLevel.isFinite()) maxMipLevel.coerceAtLeast(0f) else 0f
        val intensity = if (iblIntensity.isFinite()) iblIntensity.coerceAtLeast(0f) else 0f

        val prevTex = currentTexture
        val prevUniforms = currentUniforms
        if (prevTex === effectiveTex && prevUniforms != null) {
            val paramsClose = kotlin.math.abs(mip - prevUniforms.maxMipLevel) <= UNIFORM_EPSILON &&
                kotlin.math.abs(intensity - prevUniforms.iblIntensity) <= UNIFORM_EPSILON &&
                isSphere == prevUniforms.isSphere &&
                useNativeIbl == prevUniforms.useNativeIbl
            val weightDiff = kotlin.math.abs(clampedWeight - prevUniforms.weight)
            val settlingToFullWeight = clampedWeight >= 1f - WEIGHT_ENDPOINT_EPSILON &&
                prevUniforms.weight < 1f - WEIGHT_ENDPOINT_EPSILON
            val weightChanged = weightDiff >= WEIGHT_UPDATE_QUANTUM || settlingToFullWeight
            val centerClose = kotlin.math.abs(centerX - prevUniforms.center.x) <= UNIFORM_EPSILON &&
                kotlin.math.abs(centerY - prevUniforms.center.y) <= UNIFORM_EPSILON &&
                kotlin.math.abs(centerZ - prevUniforms.center.z) <= UNIFORM_EPSILON
            val halfExtentsClose = kotlin.math.abs(hx - prevUniforms.halfExtents.x) <= UNIFORM_EPSILON &&
                kotlin.math.abs(hy - prevUniforms.halfExtents.y) <= UNIFORM_EPSILON &&
                kotlin.math.abs(hz - prevUniforms.halfExtents.z) <= UNIFORM_EPSILON
            if (paramsClose && !weightChanged && centerClose && halfExtentsClose &&
                rotationMatchesAxes(rotX, rotY, rotZ, rotW, prevUniforms)
            ) {
                if (!isDiffuseShChanged(diffuseSh12)) {
                    return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE
                }
                storeDiffuseSh(diffuseSh12)
                return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.DIFFUSE_SH_ONLY
            }
        }

        uniformRebuildCount++
        val nextUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(centerX, centerY, centerZ),
            rotation = Quat(rotX, rotY, rotZ, rotW),
            halfExtents = Vec3(hx, hy, hz),
            maxMipLevel = mip,
            iblIntensity = intensity,
            weight = clampedWeight,
            isSphere = isSphere,
            useNativeIbl = useNativeIbl,
        )
        val delta = updateInternal(effectiveTex, nextUniforms, diffuseSh12)
        if (delta.writeGeometry || prevUniforms == null) {
            hasCachedRotation = true
            lastRotX = rotX
            lastRotY = rotY
            lastRotZ = rotZ
            lastRotW = rotW
        }
        return delta
    }

    fun update(
        texture: T?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        diffuseSh12: FloatArray? = null,
    ): LocalBoxProbeBindingLogic.BoxProbeUpdateDelta {
        hasCachedRotation = false
        return updateInternal(texture, uniforms, diffuseSh12)
    }

    private fun updateInternal(
        texture: T?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        diffuseSh12: FloatArray?,
    ): LocalBoxProbeBindingLogic.BoxProbeUpdateDelta {
        val effectiveTex = if (texture != null && uniforms != null && uniforms.weight > 1e-4f) texture else null
        val effectiveUniforms = if (effectiveTex != null) uniforms else null
        val prevTex = currentTexture
        val prevUniforms = currentUniforms
        if (effectiveTex == null) {
            if (prevTex == null && prevUniforms == null && !hasBoundDiffuseSh) {
                return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE
            }
            val hadSh = hasBoundDiffuseSh
            currentTexture = null
            currentUniforms = null
            storeDiffuseSh(null)
            return if (hadSh) {
                LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND_WITH_SH
            } else {
                LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND
            }
        }
        if (prevTex == null || prevUniforms == null) {
            currentTexture = effectiveTex
            currentUniforms = effectiveUniforms
            storeDiffuseSh(diffuseSh12)
            return if (hasBoundDiffuseSh) {
                LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL_WITH_SH
            } else {
                LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL
            }
        }
        val nextUniforms = effectiveUniforms!!
        val writeMap = effectiveTex !== prevTex
        val writeGeometry = !geometryClose(nextUniforms, prevUniforms)
        val writeParams = kotlin.math.abs(nextUniforms.maxMipLevel - prevUniforms.maxMipLevel) > UNIFORM_EPSILON ||
            kotlin.math.abs(nextUniforms.iblIntensity - prevUniforms.iblIntensity) > UNIFORM_EPSILON ||
            nextUniforms.isSphere != prevUniforms.isSphere ||
            nextUniforms.useNativeIbl != prevUniforms.useNativeIbl
        val weightDiff = kotlin.math.abs(nextUniforms.weight - prevUniforms.weight)
        val settlingToFullWeight = nextUniforms.weight >= 1f - WEIGHT_ENDPOINT_EPSILON &&
            prevUniforms.weight < 1f - WEIGHT_ENDPOINT_EPSILON
        val writeWeight = weightDiff >= WEIGHT_UPDATE_QUANTUM ||
            settlingToFullWeight ||
            ((writeMap || writeGeometry) && weightDiff > UNIFORM_EPSILON)
        val writeDiffuseSh = isDiffuseShChanged(diffuseSh12)
        if (!writeMap && !writeWeight && !writeGeometry && !writeParams && !writeDiffuseSh) {
            return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE
        }
        if (writeDiffuseSh && !writeMap && !writeWeight && !writeGeometry && !writeParams) {
            storeDiffuseSh(diffuseSh12)
            return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.DIFFUSE_SH_ONLY
        }
        val delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(
            writeMap = writeMap,
            writeWeight = writeWeight,
            writeGeometry = writeGeometry,
            writeParams = writeParams,
            writeDiffuseSh = writeDiffuseSh,
        )
        currentTexture = if (delta.writeMap) effectiveTex else prevTex
        currentUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms(
            center = if (delta.writeGeometry) nextUniforms.center else prevUniforms.center,
            axisX = if (delta.writeGeometry) nextUniforms.axisX else prevUniforms.axisX,
            axisY = if (delta.writeGeometry) nextUniforms.axisY else prevUniforms.axisY,
            axisZ = if (delta.writeGeometry) nextUniforms.axisZ else prevUniforms.axisZ,
            halfExtents = if (delta.writeGeometry) nextUniforms.halfExtents else prevUniforms.halfExtents,
            maxMipLevel = if (delta.writeParams) nextUniforms.maxMipLevel else prevUniforms.maxMipLevel,
            iblIntensity = if (delta.writeParams) nextUniforms.iblIntensity else prevUniforms.iblIntensity,
            weight = if (delta.writeWeight) nextUniforms.weight else prevUniforms.weight,
            isSphere = if (delta.writeParams) nextUniforms.isSphere else prevUniforms.isSphere,
            useNativeIbl = if (delta.writeParams) nextUniforms.useNativeIbl else prevUniforms.useNativeIbl,
        )
        if (delta.writeDiffuseSh) {
            storeDiffuseSh(diffuseSh12)
        }
        return delta
    }

    fun clear(): Boolean {
        hasCachedRotation = false
        val hadSh = hasBoundDiffuseSh
        storeDiffuseSh(null)
        if (currentTexture == null && currentUniforms == null && !hadSh) return false
        currentTexture = null
        currentUniforms = null
        return true
    }

    private fun isDiffuseShChanged(diffuseSh12: FloatArray?): Boolean {
        if (diffuseSh12 == null) return hasBoundDiffuseSh
        if (!hasBoundDiffuseSh) return true
        for (i in 0 until IblDiffuseShBindingLogic.COEFF_COUNT) {
            val raw = if (i < diffuseSh12.size) diffuseSh12[i] else 0f
            val sanitized = if (raw.isFinite()) raw else 0f
            if (kotlin.math.abs(storedDiffuseSh[i] - sanitized) >= DIFFUSE_SH_EPSILON) {
                return true
            }
        }
        return false
    }

    private fun storeDiffuseSh(diffuseSh12: FloatArray?) {
        if (diffuseSh12 == null) {
            if (hasBoundDiffuseSh) {
                storedDiffuseSh.fill(0f)
                hasBoundDiffuseSh = false
            }
            return
        }
        for (i in 0 until IblDiffuseShBindingLogic.COEFF_COUNT) {
            val raw = if (i < diffuseSh12.size) diffuseSh12[i] else 0f
            storedDiffuseSh[i] = if (raw.isFinite()) raw else 0f
        }
        hasBoundDiffuseSh = true
    }

    private fun rotationMatchesAxes(
        rx: Float,
        ry: Float,
        rz: Float,
        rw: Float,
        prev: LocalBoxProbeBindingLogic.BoxProbeUniforms,
    ): Boolean {
        if (hasCachedRotation && rx == lastRotX && ry == lastRotY && rz == lastRotZ && rw == lastRotW) {
            return true
        }
        val xx = rx * rx
        val yy = ry * ry
        val zz = rz * rz
        val xy = rx * ry
        val xz = rx * rz
        val yz = ry * rz
        val wx = rw * rx
        val wy = rw * ry
        val wz = rw * rz

        if (!normalizedAxisClose(1f - 2f * (yy + zz), 2f * (wz + xy), 2f * (xz - wy), prev.axisX)) return false
        if (!normalizedAxisClose(2f * (xy - wz), 1f - 2f * (xx + zz), 2f * (wx + yz), prev.axisY)) return false
        return normalizedAxisClose(2f * (wy + xz), 2f * (yz - wx), 1f - 2f * (xx + yy), prev.axisZ)
    }

    private fun normalizedAxisClose(x: Float, y: Float, z: Float, target: Vec3): Boolean {
        val len = kotlin.math.sqrt(x * x + y * y + z * z)
        val nx: Float
        val ny: Float
        val nz: Float
        if (len > 1e-12f) {
            nx = x / len
            ny = y / len
            nz = z / len
        } else {
            nx = 0f
            ny = 0f
            nz = 1f
        }
        return kotlin.math.abs(nx - target.x) <= UNIFORM_EPSILON &&
            kotlin.math.abs(ny - target.y) <= UNIFORM_EPSILON &&
            kotlin.math.abs(nz - target.z) <= UNIFORM_EPSILON
    }

    fun referencesAny(textures: Collection<T>): Boolean {
        val current = currentTexture ?: return false
        return textures.any { it === current }
    }

    private fun geometryClose(
        a: LocalBoxProbeBindingLogic.BoxProbeUniforms,
        b: LocalBoxProbeBindingLogic.BoxProbeUniforms,
    ): Boolean = vecClose(a.center, b.center) &&
        vecClose(a.axisX, b.axisX) &&
        vecClose(a.axisY, b.axisY) &&
        vecClose(a.axisZ, b.axisZ) &&
        vecClose(a.halfExtents, b.halfExtents)

    private fun vecClose(a: Vec3, b: Vec3): Boolean = kotlin.math.abs(a.x - b.x) <= UNIFORM_EPSILON &&
        kotlin.math.abs(a.y - b.y) <= UNIFORM_EPSILON &&
        kotlin.math.abs(a.z - b.z) <= UNIFORM_EPSILON

    companion object {
        const val WEIGHT_UPDATE_QUANTUM = 0.25f
        private const val UNIFORM_EPSILON = 1e-3f
        internal const val DIFFUSE_SH_EPSILON = 1e-4f
        internal const val WEIGHT_EPSILON = WEIGHT_UPDATE_QUANTUM
        internal const val WEIGHT_ENDPOINT_EPSILON = 1e-4f
    }
}
