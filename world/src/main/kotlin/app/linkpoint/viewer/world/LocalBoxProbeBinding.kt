package app.linkpoint.viewer.world

import app.linkpoint.core.env.Amblit
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3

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
    ) {
        companion object {
            fun fromTransform(
                center: Vec3,
                rotation: Quat,
                halfExtents: Vec3,
                maxMipLevel: Float,
                iblIntensity: Float,
                weight: Float,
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
            )
        }
    }

    /**
     * Resolves the calibrated scene-referred radiance scale (`0f..1f`) for oriented box reflection
     * probes captured by [LocalProbeCapturePass] at the 1.0 exposure baseline.
     *
     * Decoupled from [DynamicSH.iblIntensity] so scene-referred local cubemaps never receive the
     * 4x sky-SH multiplier before `getExposure()` runs in `postLightingColor`.
     */
    fun resolveRadianceScale(probeScale: Double = Amblit.PROBE_AMBIANCE_AUTO_ADJUST): Float {
        if (!probeScale.isFinite()) return 1f
        return Amblit.probeMixWeights(probeScale).probeWeight.toFloat().coerceIn(0f, 1f)
    }

    /**
     * Delta mask describing which oriented box reflection probe uniforms need to be written for a
     * broadcast. During 0.35s probe cross-fades where only `uLocalProbeWeight` moves, only
     * [writeWeight] is set — cutting per-instance JNI writes from 8 to 1.
     */
    data class BoxProbeUpdateDelta(
        val writeMap: Boolean = false,
        val writeWeight: Boolean = false,
        val writeGeometry: Boolean = false,
        val writeParams: Boolean = false,
    ) {
        val hasChanges: Boolean
            get() = writeMap || writeWeight || writeGeometry || writeParams

        companion object {
            val NONE = BoxProbeUpdateDelta()

            /** Used at MaterialInstance creation or initial bind to write all 8 parameters. */
            val FULL = BoxProbeUpdateDelta(
                writeMap = true,
                writeWeight = true,
                writeGeometry = true,
                writeParams = true,
            )

            /** Used when disabling an active box probe back to `whiteCubemap` with weight 0. */
            val UNBIND = BoxProbeUpdateDelta(
                writeMap = true,
                writeWeight = true,
                writeGeometry = false,
                writeParams = false,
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
                setFloat4(PARAM_PARAMS, uniforms.maxMipLevel, uniforms.iblIntensity, 0f, 0f)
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
        if (delta == BoxProbeUpdateDelta.UNBIND) {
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
    ): Int {
        var unbound = 0
        for (mi in activeInstances) {
            if (!isInstanceAlive(mi)) continue
            if (!capsFor(mi).hasBoxProbeParams) continue
            setCubemap(mi, PARAM_MAP, fallbackCubemap)
            setFloat(mi, PARAM_WEIGHT, 0f)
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
}

/** Pure-Kotlin deduplicating binding state for [Materials.bindLocalBoxProbe]. */
internal class LocalBoxProbeBindingState<T : Any> {
    var currentTexture: T? = null
        private set
    var currentUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null
        private set

    val hasBoundProbe: Boolean get() = currentTexture != null && (currentUniforms?.weight ?: 0f) > 1e-4f

    fun update(
        texture: T?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    ): LocalBoxProbeBindingLogic.BoxProbeUpdateDelta {
        val effectiveTex = if (texture != null && uniforms != null && uniforms.weight > 1e-4f) texture else null
        val effectiveUniforms = if (effectiveTex != null) uniforms else null
        val prevTex = currentTexture
        val prevUniforms = currentUniforms
        if (effectiveTex == null) {
            if (prevTex == null && prevUniforms == null) {
                return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE
            }
            currentTexture = null
            currentUniforms = null
            return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND
        }
        if (prevTex == null || prevUniforms == null) {
            currentTexture = effectiveTex
            currentUniforms = effectiveUniforms
            return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL
        }
        val nextUniforms = effectiveUniforms!!
        val writeMap = effectiveTex !== prevTex
        val writeGeometry = !geometryClose(nextUniforms, prevUniforms)
        val writeParams = kotlin.math.abs(nextUniforms.maxMipLevel - prevUniforms.maxMipLevel) > UNIFORM_EPSILON ||
            kotlin.math.abs(nextUniforms.iblIntensity - prevUniforms.iblIntensity) > UNIFORM_EPSILON
        val weightDiff = kotlin.math.abs(nextUniforms.weight - prevUniforms.weight)
        val settlingToFullWeight = nextUniforms.weight >= 1f - WEIGHT_ENDPOINT_EPSILON &&
            prevUniforms.weight < 1f - WEIGHT_ENDPOINT_EPSILON
        val writeWeight = weightDiff >= WEIGHT_UPDATE_QUANTUM ||
            settlingToFullWeight ||
            ((writeMap || writeGeometry) && weightDiff > UNIFORM_EPSILON)
        val delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(
            writeMap = writeMap,
            writeWeight = writeWeight,
            writeGeometry = writeGeometry,
            writeParams = writeParams,
        )
        if (!delta.hasChanges) {
            return LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE
        }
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
        )
        return delta
    }

    fun clear(): Boolean {
        if (currentTexture == null && currentUniforms == null) return false
        currentTexture = null
        currentUniforms = null
        return true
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
        internal const val WEIGHT_EPSILON = WEIGHT_UPDATE_QUANTUM
        internal const val WEIGHT_ENDPOINT_EPSILON = 1e-4f
    }
}
