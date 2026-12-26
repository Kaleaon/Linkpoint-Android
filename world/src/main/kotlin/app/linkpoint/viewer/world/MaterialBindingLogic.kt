package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.SpotProjector
import com.google.android.filament.MaterialInstance
import java.util.IdentityHashMap

/**
 * Pure-Kotlin safety guard for binding spot-projector shadow-map uniforms (`uUseProjShadowMap`,
 * `uProjLightSpaceMatrix`, `uProjShadowMap`, `uProjShadow`). Checks [hasParameter] before writing
 * each uniform so a material variant or stale `.filamat` missing shadow-map uniforms never crashes
 * Filament's native `MaterialInstance.setParameter` precondition on `doFrame`.
 */
object ProjectorShadowBindingLogic {
    const val PARAM_USE_SHADOW_MAP = "uUseProjShadowMap"
    const val PARAM_LIGHT_SPACE_MATRIX = "uProjLightSpaceMatrix"
    const val PARAM_LIGHT_SPACE_MATRIX_1 = "uProjLightSpaceMatrix1"
    const val PARAM_SHADOW_TEXEL_SIZE = "uProjShadowTexelSize"
    const val PARAM_SHADOW_MAP = "uProjShadowMap"
    const val PARAM_SHADOW_FALLBACK = "uProjShadow"

    data class ShadowParamCaps(
        val hasUseShadowMap: Boolean,
        val hasLightSpaceMatrix: Boolean,
        val hasLightSpaceMatrix1: Boolean = false,
        val hasShadowTexelSize: Boolean = false,
        val hasShadowMap: Boolean,
        val hasShadowFallback: Boolean,
    ) {
        val hasShadowMapParams: Boolean
            get() = hasUseShadowMap && hasLightSpaceMatrix && hasShadowMap

        companion object {
            inline fun resolve(hasParameter: (String) -> Boolean): ShadowParamCaps = ShadowParamCaps(
                hasUseShadowMap = hasParameter(PARAM_USE_SHADOW_MAP),
                hasLightSpaceMatrix = hasParameter(PARAM_LIGHT_SPACE_MATRIX),
                hasLightSpaceMatrix1 = hasParameter(PARAM_LIGHT_SPACE_MATRIX_1),
                hasShadowTexelSize = hasParameter(PARAM_SHADOW_TEXEL_SIZE),
                hasShadowMap = hasParameter(PARAM_SHADOW_MAP),
                hasShadowFallback = hasParameter(PARAM_SHADOW_FALLBACK),
            )
        }
    }

    /**
     * Delta mask describing which projector shadow uniforms need to be written for a broadcast.
     * `uProjShadow` is constant (`1f`) and initialized once at `MaterialInstance` creation.
     */
    data class ShadowUpdateDelta(
        val writeUseShadowMap: Boolean = false,
        val writeLightSpaceMatrix: Boolean = false,
        val writeLightSpaceMatrix1: Boolean = false,
        val writeShadowTexelSize: Boolean = false,
        val writeShadowMap: Boolean = false,
        val writeShadowFallback: Boolean = false,
    ) {
        val hasChanges: Boolean
            get() = writeUseShadowMap ||
                writeLightSpaceMatrix ||
                writeLightSpaceMatrix1 ||
                writeShadowTexelSize ||
                writeShadowMap ||
                writeShadowFallback

        companion object {
            val NONE = ShadowUpdateDelta()

            /** Used once at MaterialInstance creation to initialize all shadow uniforms including `uProjShadow = 1f`. */
            val INITIALIZE = ShadowUpdateDelta(
                writeUseShadowMap = true,
                writeLightSpaceMatrix = false,
                writeLightSpaceMatrix1 = false,
                writeShadowTexelSize = true,
                writeShadowMap = true,
                writeShadowFallback = true,
            )

            /** Used when syncing a newly created or newly entering instance to an active projector (skips constant `uProjShadow`). */
            val FULL_SYNC = ShadowUpdateDelta(
                writeUseShadowMap = true,
                writeLightSpaceMatrix = true,
                writeLightSpaceMatrix1 = true,
                writeShadowTexelSize = true,
                writeShadowMap = true,
                writeShadowFallback = false,
            )

            /** Used when disabling projector shadows on existing instances (skips mat4 and constant `uProjShadow`). */
            val DISABLE = ShadowUpdateDelta(
                writeUseShadowMap = true,
                writeLightSpaceMatrix = false,
                writeLightSpaceMatrix1 = false,
                writeShadowTexelSize = false,
                writeShadowMap = true,
                writeShadowFallback = false,
            )

            /** Legacy full write including `uProjShadow = 1f` for callers that omit [delta]. */
            val FULL_WITH_FALLBACK = ShadowUpdateDelta(
                writeUseShadowMap = true,
                writeLightSpaceMatrix = true,
                writeLightSpaceMatrix1 = true,
                writeShadowTexelSize = true,
                writeShadowMap = true,
                writeShadowFallback = true,
            )
        }
    }

    inline fun <T> applyShadowParams(
        shadowTexture: T?,
        fallbackTexture: T,
        lightSpaceMatrix: FloatArray?,
        caps: ShadowParamCaps,
        delta: ShadowUpdateDelta = ShadowUpdateDelta.FULL_WITH_FALLBACK,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
        atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
        setFloat: (String, Float) -> Unit,
        setFloat4: (String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
        setMat4: (String, FloatArray) -> Unit,
        setTexture: (String, T) -> Unit,
    ) {
        if (caps.hasShadowMapParams) {
            if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) {
                val hasSlot1Matrix = activeSlotCount >= 2 && lightSpaceMatrix1 != null && lightSpaceMatrix1.size >= 16
                val effectiveSlots = if (hasSlot1Matrix) 2f else 1f
                if (delta.writeUseShadowMap) {
                    setFloat(PARAM_USE_SHADOW_MAP, effectiveSlots)
                }
                if (delta.writeLightSpaceMatrix) {
                    setMat4(PARAM_LIGHT_SPACE_MATRIX, lightSpaceMatrix)
                }
                if (delta.writeLightSpaceMatrix1 && caps.hasLightSpaceMatrix1 && hasSlot1Matrix) {
                    setMat4(PARAM_LIGHT_SPACE_MATRIX_1, checkNotNull(lightSpaceMatrix1))
                }
                if (delta.writeShadowTexelSize && caps.hasShadowTexelSize) {
                    val texel = ProjectorShadowPass.atlasTexelSizeUniform(atlasSlotSize)
                    setFloat4(PARAM_SHADOW_TEXEL_SIZE, texel[0], texel[1], texel[2], texel[3])
                }
                if (delta.writeShadowMap) {
                    setTexture(PARAM_SHADOW_MAP, shadowTexture)
                }
            } else {
                if (delta.writeUseShadowMap) {
                    setFloat(PARAM_USE_SHADOW_MAP, 0f)
                }
                if (delta.writeShadowTexelSize && caps.hasShadowTexelSize) {
                    val texel = ProjectorShadowPass.atlasTexelSizeUniform(atlasSlotSize)
                    setFloat4(PARAM_SHADOW_TEXEL_SIZE, texel[0], texel[1], texel[2], texel[3])
                }
                if (delta.writeShadowMap) {
                    setTexture(PARAM_SHADOW_MAP, fallbackTexture)
                }
            }
        }
        if (caps.hasShadowFallback && delta.writeShadowFallback) {
            setFloat(PARAM_SHADOW_FALLBACK, 1f)
        }
    }

    inline fun <T> applyShadowParams(
        shadowTexture: T?,
        fallbackTexture: T,
        lightSpaceMatrix: FloatArray?,
        hasParameter: (String) -> Boolean,
        delta: ShadowUpdateDelta = ShadowUpdateDelta.FULL_WITH_FALLBACK,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
        atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
        setFloat: (String, Float) -> Unit,
        setFloat4: (String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
        setMat4: (String, FloatArray) -> Unit,
        setTexture: (String, T) -> Unit,
    ) {
        applyShadowParams(
            shadowTexture = shadowTexture,
            fallbackTexture = fallbackTexture,
            lightSpaceMatrix = lightSpaceMatrix,
            caps = ShadowParamCaps.resolve(hasParameter),
            delta = delta,
            lightSpaceMatrix1 = lightSpaceMatrix1,
            activeSlotCount = activeSlotCount,
            atlasSlotSize = atlasSlotSize,
            setFloat = setFloat,
            setFloat4 = setFloat4,
            setMat4 = setMat4,
            setTexture = setTexture,
        )
    }
}

/**
 * Pure-Kotlin coordinator for scoped active projector shadow updates and retired-pool exclusion.
 *
 * Tracks per-instance shadow state generations (`IdentityHashMap<I, Long>`) so:
 * - Active ping-pong shadow swaps update ONLY active instances intersecting the bound projector
 *   influence spheres (excluding retired material pools and out-of-range active instances).
 * - Already-synced instances receive the minimal [ProjectorShadowBindingLogic.ShadowUpdateDelta],
 *   while newly entering instances receive [ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC].
 * - Shadow unbind / pre-resize / teardown sweeps BOTH active and retired pools so no live or
 *   retired instance retains a dangling depth texture handle.
 */
internal class ProjectorShadowScopeLogic<I : Any> {
    private val syncedGenerations = IdentityHashMap<I, Long>()
    private var currentGeneration: Long = 0L

    val trackedInstanceCount: Int get() = syncedGenerations.size
    val generation: Long get() = currentGeneration

    inline fun onActiveShadowUpdated(
        scopedActiveInstances: Iterable<I>,
        delta: ProjectorShadowBindingLogic.ShadowUpdateDelta,
        isInstanceAlive: (I) -> Boolean = { true },
        isActivePoolInstance: (I) -> Boolean = { true },
        isInScope: (I) -> Boolean = { true },
        applyShadow: (I, ProjectorShadowBindingLogic.ShadowUpdateDelta) -> Unit,
        applyDisable: (I) -> Unit,
    ): Int {
        if (!delta.hasChanges) return 0
        val prevGen = currentGeneration
        val nextGen = prevGen + 1L
        currentGeneration = nextGen
        var updated = 0
        for (inst in scopedActiveInstances) {
            if (!isInstanceAlive(inst) || !isActivePoolInstance(inst) || !isInScope(inst)) continue
            val instGen = syncedGenerations[inst]
            val effectiveDelta = if (instGen == prevGen && prevGen > 0L) {
                delta
            } else {
                ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC
            }
            applyShadow(inst, effectiveDelta)
            syncedGenerations[inst] = nextGen
            updated++
        }
        val iter = syncedGenerations.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value != nextGen) {
                val inst = entry.key
                iter.remove()
                if (isInstanceAlive(inst)) {
                    applyDisable(inst)
                }
            }
        }
        return updated
    }

    inline fun syncNewlyEntered(
        scopedActiveInstances: Iterable<I>,
        isInstanceAlive: (I) -> Boolean = { true },
        isActivePoolInstance: (I) -> Boolean = { true },
        isInScope: (I) -> Boolean = { true },
        applyFullSync: (I) -> Unit,
    ): Int {
        val targetGen = currentGeneration
        if (targetGen <= 0L) return 0
        var synced = 0
        for (inst in scopedActiveInstances) {
            if (!isInstanceAlive(inst) || !isActivePoolInstance(inst) || !isInScope(inst)) continue
            if (syncedGenerations[inst] == targetGen) continue
            applyFullSync(inst)
            syncedGenerations[inst] = targetGen
            synced++
        }
        return synced
    }

    inline fun unbindAllIncludingRetired(
        activeInstances: Iterable<I>,
        retiredInstances: Iterable<I>,
        isInstanceAlive: (I) -> Boolean = { true },
        applyDisable: (I) -> Unit,
    ): Int {
        var count = 0
        for (inst in activeInstances) {
            if (!isInstanceAlive(inst)) continue
            applyDisable(inst)
            count++
        }
        for (inst in retiredInstances) {
            if (!isInstanceAlive(inst)) continue
            applyDisable(inst)
            count++
        }
        syncedGenerations.clear()
        currentGeneration = 0L
        return count
    }

    fun isInstanceSynced(instance: I): Boolean = currentGeneration > 0L && syncedGenerations[instance] == currentGeneration

    fun markInstanceSynced(instance: I) {
        if (currentGeneration > 0L) {
            syncedGenerations[instance] = currentGeneration
        }
    }

    fun onInstanceRetired(instance: I) {
        syncedGenerations.remove(instance)
    }

    fun clear() {
        syncedGenerations.clear()
        currentGeneration = 0L
    }
}

/**
 * Pure-Kotlin safety guard for binding planar mirror uniforms (`uUseMirrorMap`, `uMirrorMatrix`,
 * `uMirrorMap`, `uMirrorStrength`). Checks [hasParameter] before writing each uniform so a
 * fallback material lacking mirror parameters never crashes Filament's native
 * `MaterialInstance.setParameter` precondition.
 */
internal object MirrorBindingLogic {
    const val PARAM_USE_MIRROR_MAP = "uUseMirrorMap"
    const val PARAM_MIRROR_MATRIX = "uMirrorMatrix"
    const val PARAM_MIRROR_MAP = "uMirrorMap"
    const val PARAM_MIRROR_STRENGTH = "uMirrorStrength"
    const val PARAM_MIRROR_MAX_LOD = "uMirrorMaxLod"

    data class MirrorParamCaps(
        val hasUseMirrorMap: Boolean,
        val hasMirrorMatrix: Boolean,
        val hasMirrorMap: Boolean,
        val hasMirrorStrength: Boolean,
        val hasMirrorMaxLod: Boolean = false,
    ) {
        val hasMirrorParams: Boolean
            get() = hasUseMirrorMap && hasMirrorMatrix && hasMirrorMap

        companion object {
            inline fun resolve(hasParameter: (String) -> Boolean): MirrorParamCaps = MirrorParamCaps(
                hasUseMirrorMap = hasParameter(PARAM_USE_MIRROR_MAP),
                hasMirrorMatrix = hasParameter(PARAM_MIRROR_MATRIX),
                hasMirrorMap = hasParameter(PARAM_MIRROR_MAP),
                hasMirrorStrength = hasParameter(PARAM_MIRROR_STRENGTH),
                hasMirrorMaxLod = hasParameter(PARAM_MIRROR_MAX_LOD),
            )
        }
    }

    inline fun <T> applyMirrorParams(
        mirrorTexture: T?,
        fallbackTexture: T,
        mirrorMatrix: FloatArray?,
        strength: Float,
        caps: MirrorParamCaps,
        setFloat: (String, Float) -> Unit,
        setMat4: (String, FloatArray) -> Unit,
        setTexture: (String, T) -> Unit,
        maxLod: Float = 0f,
    ) {
        val bound = mirrorTexture != null && mirrorMatrix != null && mirrorMatrix.size >= 16
        if (caps.hasMirrorParams) {
            if (bound) {
                setFloat(PARAM_USE_MIRROR_MAP, 1f)
                setMat4(PARAM_MIRROR_MATRIX, mirrorMatrix)
                setTexture(PARAM_MIRROR_MAP, mirrorTexture)
            } else {
                setFloat(PARAM_USE_MIRROR_MAP, 0f)
                setTexture(PARAM_MIRROR_MAP, fallbackTexture)
            }
        }
        if (caps.hasMirrorStrength) {
            setFloat(PARAM_MIRROR_STRENGTH, strength.coerceIn(0f, 2f))
        }
        if (caps.hasMirrorMaxLod) {
            setFloat(PARAM_MIRROR_MAX_LOD, if (bound) maxLod.coerceAtLeast(0f) else 0f)
        }
    }

    inline fun <T> applyMirrorParams(
        mirrorTexture: T?,
        fallbackTexture: T,
        mirrorMatrix: FloatArray?,
        strength: Float,
        hasParameter: (String) -> Boolean,
        setFloat: (String, Float) -> Unit,
        setMat4: (String, FloatArray) -> Unit,
        setTexture: (String, T) -> Unit,
        maxLod: Float = 0f,
    ) {
        applyMirrorParams(
            mirrorTexture = mirrorTexture,
            fallbackTexture = fallbackTexture,
            mirrorMatrix = mirrorMatrix,
            strength = strength,
            caps = MirrorParamCaps.resolve(hasParameter),
            setFloat = setFloat,
            setMat4 = setMat4,
            setTexture = setTexture,
            maxLod = maxLod,
        )
    }
}

/**
 * Pure-Kotlin safety guard for binding avatar Fresnel silhouette & feet-up reveal uniforms
 * (`uSilhouetteColor`, `uFillColor`, `uFresnelPower`, `uRimIntensity`, `uRevealHeight`,
 * `uRevealEdgeWidth`, `uNormalOffset`, `uLightweightMode`, `uPulsePhase`).
 * Checks [hasParameter] before writing each uniform so devices with limited uniforms or fallback
 * materials never crash Filament's native `MaterialInstance.setParameter` precondition.
 */
internal object AvatarSilhouetteBindingLogic {
    const val PARAM_SILHOUETTE_COLOR = "uSilhouetteColor"
    const val PARAM_FILL_COLOR = "uFillColor"
    const val PARAM_FRESNEL_POWER = "uFresnelPower"
    const val PARAM_RIM_INTENSITY = "uRimIntensity"
    const val PARAM_REVEAL_HEIGHT = "uRevealHeight"
    const val PARAM_REVEAL_EDGE_WIDTH = "uRevealEdgeWidth"
    const val PARAM_NORMAL_OFFSET = "uNormalOffset"
    const val PARAM_LIGHTWEIGHT_MODE = "uLightweightMode"
    const val PARAM_PULSE_PHASE = "uPulsePhase"

    const val DEFAULT_SILHOUETTE_R = 0.32f
    const val DEFAULT_SILHOUETTE_G = 0.78f
    const val DEFAULT_SILHOUETTE_B = 1.0f
    const val DEFAULT_SILHOUETTE_A = 0.90f

    const val DEFAULT_FILL_R = 0.10f
    const val DEFAULT_FILL_G = 0.24f
    const val DEFAULT_FILL_B = 0.38f
    const val DEFAULT_FILL_A = 0.22f

    private fun srgbChannelToLinear(channel: Float): Float = DynamicSH.srgbToLinear(channel.coerceIn(0f, 1f).toDouble()).toFloat()

    // Linear-space RGB equivalents of the display-sRGB defaults above for Filament's linear
    // material.baseColor, matching LitMaterial.resolveBeaconColor while keeping alpha linear.
    val DEFAULT_SILHOUETTE_LINEAR_R = srgbChannelToLinear(DEFAULT_SILHOUETTE_R)
    val DEFAULT_SILHOUETTE_LINEAR_G = srgbChannelToLinear(DEFAULT_SILHOUETTE_G)
    val DEFAULT_SILHOUETTE_LINEAR_B = srgbChannelToLinear(DEFAULT_SILHOUETTE_B)

    val DEFAULT_FILL_LINEAR_R = srgbChannelToLinear(DEFAULT_FILL_R)
    val DEFAULT_FILL_LINEAR_G = srgbChannelToLinear(DEFAULT_FILL_G)
    val DEFAULT_FILL_LINEAR_B = srgbChannelToLinear(DEFAULT_FILL_B)

    const val DEFAULT_FRESNEL_POWER = 2.6f
    const val DEFAULT_RIM_INTENSITY = 1.45f
    const val DEFAULT_REVEAL_EDGE_WIDTH = 0.14f

    data class SilhouetteParamCaps(
        val hasSilhouetteColor: Boolean,
        val hasFillColor: Boolean,
        val hasFresnelPower: Boolean,
        val hasRimIntensity: Boolean,
        val hasRevealHeight: Boolean,
        val hasRevealEdgeWidth: Boolean,
        val hasNormalOffset: Boolean,
        val hasLightweightMode: Boolean,
        val hasPulsePhase: Boolean,
    ) {
        companion object {
            inline fun resolve(hasParameter: (String) -> Boolean): SilhouetteParamCaps = SilhouetteParamCaps(
                hasSilhouetteColor = hasParameter(PARAM_SILHOUETTE_COLOR),
                hasFillColor = hasParameter(PARAM_FILL_COLOR),
                hasFresnelPower = hasParameter(PARAM_FRESNEL_POWER),
                hasRimIntensity = hasParameter(PARAM_RIM_INTENSITY),
                hasRevealHeight = hasParameter(PARAM_REVEAL_HEIGHT),
                hasRevealEdgeWidth = hasParameter(PARAM_REVEAL_EDGE_WIDTH),
                hasNormalOffset = hasParameter(PARAM_NORMAL_OFFSET),
                hasLightweightMode = hasParameter(PARAM_LIGHTWEIGHT_MODE),
                hasPulsePhase = hasParameter(PARAM_PULSE_PHASE),
            )
        }
    }

    inline fun applySilhouetteParams(
        caps: SilhouetteParamCaps,
        revealHeight: Float,
        lightweightMode: Boolean,
        normalOffset: Float,
        pulsePhase: Float,
        revealEdgeWidth: Float = DEFAULT_REVEAL_EDGE_WIDTH,
        fresnelPower: Float = DEFAULT_FRESNEL_POWER,
        rimIntensity: Float = DEFAULT_RIM_INTENSITY,
        setFloat: (String, Float) -> Unit,
        setFloat4: (String, Float, Float, Float, Float) -> Unit,
    ) {
        if (caps.hasSilhouetteColor) {
            setFloat4(
                PARAM_SILHOUETTE_COLOR,
                DEFAULT_SILHOUETTE_LINEAR_R,
                DEFAULT_SILHOUETTE_LINEAR_G,
                DEFAULT_SILHOUETTE_LINEAR_B,
                DEFAULT_SILHOUETTE_A,
            )
        }
        if (caps.hasFillColor) {
            setFloat4(
                PARAM_FILL_COLOR,
                DEFAULT_FILL_LINEAR_R,
                DEFAULT_FILL_LINEAR_G,
                DEFAULT_FILL_LINEAR_B,
                DEFAULT_FILL_A,
            )
        }
        if (caps.hasFresnelPower) {
            setFloat(PARAM_FRESNEL_POWER, fresnelPower.coerceIn(0.5f, 8.0f))
        }
        if (caps.hasRimIntensity) {
            setFloat(PARAM_RIM_INTENSITY, rimIntensity.coerceIn(0.0f, 4.0f))
        }
        if (caps.hasRevealHeight) {
            setFloat(PARAM_REVEAL_HEIGHT, revealHeight)
        }
        if (caps.hasRevealEdgeWidth) {
            setFloat(PARAM_REVEAL_EDGE_WIDTH, revealEdgeWidth.coerceIn(0.02f, 1.0f))
        }
        if (caps.hasNormalOffset) {
            setFloat(PARAM_NORMAL_OFFSET, normalOffset.coerceIn(0.0f, 0.05f))
        }
        if (caps.hasLightweightMode) {
            setFloat(PARAM_LIGHTWEIGHT_MODE, if (lightweightMode) 1.0f else 0.0f)
        }
        if (caps.hasPulsePhase) {
            setFloat(PARAM_PULSE_PHASE, pulsePhase)
        }
    }

    inline fun applySilhouetteParams(
        hasParameter: (String) -> Boolean,
        revealHeight: Float,
        lightweightMode: Boolean,
        normalOffset: Float,
        pulsePhase: Float,
        revealEdgeWidth: Float = DEFAULT_REVEAL_EDGE_WIDTH,
        fresnelPower: Float = DEFAULT_FRESNEL_POWER,
        rimIntensity: Float = DEFAULT_RIM_INTENSITY,
        setFloat: (String, Float) -> Unit,
        setFloat4: (String, Float, Float, Float, Float) -> Unit,
    ) {
        applySilhouetteParams(
            caps = SilhouetteParamCaps.resolve(hasParameter),
            revealHeight = revealHeight,
            lightweightMode = lightweightMode,
            normalOffset = normalOffset,
            pulsePhase = pulsePhase,
            revealEdgeWidth = revealEdgeWidth,
            fresnelPower = fresnelPower,
            rimIntensity = rimIntensity,
            setFloat = setFloat,
            setFloat4 = setFloat4,
        )
    }
}

/**
 * Pure-Kotlin state machine for [Materials.reproject] and [Materials.bindProjectorShadowMap].
 * Decouples projector frustum/texture updates from shadow-map bindings so calling
 * `reproject(projector, texture)` on stationary frames preserves the active shadow map and
 * skips all lit-instance broadcasts, while shadow redraws write only changed uniforms.
 */
class ProjectorUniformState<T : Any> {
    var hasAppliedProjector: Boolean = false
        private set
    var lastAppliedProjector: SpotProjector? = null
        private set
    var currentProjectorTexture: T? = null
        private set
    var currentProjectorRequiresShaderSrgbDecode: Boolean = false
        private set
    var lastAppliedProjector1: SpotProjector? = null
        private set
    var currentProjectorTexture1: T? = null
        private set
    var currentProjectorRequiresShaderSrgbDecode1: Boolean = false
        private set
    var currentProjectorShadowTexture: T? = null
        private set
    var hasProjectorShadowMatrix: Boolean = false
        private set
    val currentProjectorLightSpaceMatrix: FloatArray = FloatArray(16)
    var hasProjectorShadowMatrix1: Boolean = false
        private set
    val currentProjectorLightSpaceMatrix1: FloatArray = FloatArray(16)
    var currentShadowActiveSlotCount: Int = 0
        private set
    var currentShadowAtlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE
        private set
    var lastShadowDelta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
        private set

    enum class ReprojectAction {
        NONE,
        APPLY_PROJECTOR_ONLY,
        APPLY_PROJECTOR_AND_SHADOW,
        APPLY_SHADOW_ONLY,
    }

    val hasBoundShadow: Boolean
        get() = currentProjectorShadowTexture != null && hasProjectorShadowMatrix

    fun boundLightSpaceMatrixOrNull(): FloatArray? = if (hasProjectorShadowMatrix) currentProjectorLightSpaceMatrix else null

    fun boundLightSpaceMatrix1OrNull(): FloatArray? = if (hasProjectorShadowMatrix1) currentProjectorLightSpaceMatrix1 else null

    fun updateProjectors(
        projector0: SpotProjector?,
        validTexture0: T?,
        requiresShaderSrgbDecode0: Boolean = false,
        projector1: SpotProjector? = null,
        validTexture1: T? = null,
        requiresShaderSrgbDecode1: Boolean = false,
        updateShadow: Boolean = false,
        validShadowTexture: T? = null,
        lightSpaceMatrix0: FloatArray? = null,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (validShadowTexture != null && lightSpaceMatrix0 != null && lightSpaceMatrix0.size >= 16) 1 else 0,
        atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
        isTextureValid: (T) -> Boolean = { true },
    ): ReprojectAction {
        val active0 = projector0 != null && validTexture0 != null
        val active1 = active0 && projector1 != null && validTexture1 != null
        val effectiveProjector0 = if (active0) projector0 else null
        val effectiveTexture0 = if (active0) validTexture0 else null
        val effectiveSrgb0 = active0 && requiresShaderSrgbDecode0
        val effectiveProjector1 = if (active1) projector1 else null
        val effectiveTexture1 = if (active1) validTexture1 else null
        val effectiveSrgb1 = active1 && requiresShaderSrgbDecode1
        val projectorChanged = !hasAppliedProjector ||
            lastAppliedProjector != effectiveProjector0 ||
            currentProjectorTexture !== effectiveTexture0 ||
            currentProjectorRequiresShaderSrgbDecode != effectiveSrgb0 ||
            lastAppliedProjector1 != effectiveProjector1 ||
            currentProjectorTexture1 !== effectiveTexture1 ||
            currentProjectorRequiresShaderSrgbDecode1 != effectiveSrgb1

        if (!active0) {
            val shadowWasBound = currentProjectorShadowTexture != null || hasProjectorShadowMatrix
            if (!projectorChanged && !shadowWasBound) {
                lastShadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
                return ReprojectAction.NONE
            }
            hasAppliedProjector = true
            lastAppliedProjector = null
            currentProjectorTexture = null
            currentProjectorRequiresShaderSrgbDecode = false
            lastAppliedProjector1 = null
            currentProjectorTexture1 = null
            currentProjectorRequiresShaderSrgbDecode1 = false
            currentProjectorShadowTexture = null
            hasProjectorShadowMatrix = false
            hasProjectorShadowMatrix1 = false
            currentShadowActiveSlotCount = 0
            lastShadowDelta = if (shadowWasBound) {
                ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE
            } else {
                ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
            }
            return ReprojectAction.APPLY_PROJECTOR_AND_SHADOW
        }

        if (!updateShadow) {
            val staleShadow = currentProjectorShadowTexture?.let { !isTextureValid(it) } == true
            if (staleShadow) {
                currentProjectorShadowTexture = null
                hasProjectorShadowMatrix = false
                hasProjectorShadowMatrix1 = false
                currentShadowActiveSlotCount = 0
                lastShadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE
            } else {
                lastShadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
            }
            if (!projectorChanged) {
                return if (staleShadow) ReprojectAction.APPLY_SHADOW_ONLY else ReprojectAction.NONE
            }
            hasAppliedProjector = true
            lastAppliedProjector = effectiveProjector0
            currentProjectorTexture = effectiveTexture0
            currentProjectorRequiresShaderSrgbDecode = effectiveSrgb0
            lastAppliedProjector1 = effectiveProjector1
            currentProjectorTexture1 = effectiveTexture1
            currentProjectorRequiresShaderSrgbDecode1 = effectiveSrgb1
            return if (staleShadow) ReprojectAction.APPLY_PROJECTOR_AND_SHADOW else ReprojectAction.APPLY_PROJECTOR_ONLY
        }

        val effectiveShadow = if (lightSpaceMatrix0 != null && lightSpaceMatrix0.size >= 16) {
            validShadowTexture
        } else {
            null
        }
        val effectiveMatrix0 = if (effectiveShadow != null) lightSpaceMatrix0 else null
        val effectiveMatrix1 = if (effectiveShadow != null && active1 && activeSlotCount >= 2 && lightSpaceMatrix1 != null && lightSpaceMatrix1.size >= 16) {
            lightSpaceMatrix1
        } else {
            null
        }
        val effectiveSlots = when {
            effectiveShadow == null -> 0
            effectiveMatrix1 != null -> 2
            else -> 1
        }
        val safeSlotSize = ProjectorShadowPass.sanitizeSlotSize(atlasSlotSize)
        val delta = computeShadowDelta(effectiveShadow, effectiveMatrix0, effectiveMatrix1, effectiveSlots, safeSlotSize)
        lastShadowDelta = delta

        if (!projectorChanged && !delta.hasChanges) {
            return ReprojectAction.NONE
        }

        hasAppliedProjector = true
        lastAppliedProjector = effectiveProjector0
        currentProjectorTexture = effectiveTexture0
        currentProjectorRequiresShaderSrgbDecode = effectiveSrgb0
        lastAppliedProjector1 = effectiveProjector1
        currentProjectorTexture1 = effectiveTexture1
        currentProjectorRequiresShaderSrgbDecode1 = effectiveSrgb1
        applyShadowState(effectiveShadow, effectiveMatrix0, effectiveMatrix1, effectiveSlots, safeSlotSize)
        return if (projectorChanged) {
            ReprojectAction.APPLY_PROJECTOR_AND_SHADOW
        } else {
            ReprojectAction.APPLY_SHADOW_ONLY
        }
    }

    fun updateProjector(
        projector: SpotProjector?,
        validTexture: T?,
        updateShadow: Boolean = false,
        validShadowTexture: T? = null,
        lightSpaceMatrix: FloatArray? = null,
        isTextureValid: (T) -> Boolean = { true },
        requiresShaderSrgbDecode: Boolean = false,
    ): ReprojectAction = updateProjectors(
        projector0 = projector,
        validTexture0 = validTexture,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
        projector1 = null,
        validTexture1 = null,
        requiresShaderSrgbDecode1 = false,
        updateShadow = updateShadow,
        validShadowTexture = validShadowTexture,
        lightSpaceMatrix0 = lightSpaceMatrix,
        lightSpaceMatrix1 = null,
        activeSlotCount = if (validShadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
        atlasSlotSize = currentShadowAtlasSlotSize,
        isTextureValid = isTextureValid,
    )

    fun updateShadowMapDelta(
        validShadowTexture: T?,
        lightSpaceMatrix: FloatArray?,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (validShadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) {
            if (lightSpaceMatrix1 != null && lightSpaceMatrix1.size >= 16) 2 else 1
        } else {
            0
        },
        atlasSlotSize: Int = currentShadowAtlasSlotSize,
    ): ProjectorShadowBindingLogic.ShadowUpdateDelta {
        val effectiveShadow = if (
            lastAppliedProjector != null &&
            currentProjectorTexture != null &&
            lightSpaceMatrix != null &&
            lightSpaceMatrix.size >= 16
        ) {
            validShadowTexture
        } else {
            null
        }
        val effectiveMatrix0 = if (effectiveShadow != null) lightSpaceMatrix else null
        val effectiveMatrix1 = if (
            effectiveShadow != null &&
            lastAppliedProjector1 != null &&
            currentProjectorTexture1 != null &&
            activeSlotCount >= 2 &&
            lightSpaceMatrix1 != null &&
            lightSpaceMatrix1.size >= 16
        ) {
            lightSpaceMatrix1
        } else {
            null
        }
        val effectiveSlots = when {
            effectiveShadow == null -> 0
            effectiveMatrix1 != null -> 2
            else -> 1
        }
        val safeSlotSize = ProjectorShadowPass.sanitizeSlotSize(atlasSlotSize)
        val delta = computeShadowDelta(effectiveShadow, effectiveMatrix0, effectiveMatrix1, effectiveSlots, safeSlotSize)
        lastShadowDelta = delta
        if (!delta.hasChanges) return delta

        applyShadowState(effectiveShadow, effectiveMatrix0, effectiveMatrix1, effectiveSlots, safeSlotSize)
        return delta
    }

    fun updateShadowMap(
        validShadowTexture: T?,
        lightSpaceMatrix: FloatArray?,
    ): Boolean = updateShadowMapDelta(validShadowTexture, lightSpaceMatrix).hasChanges

    private fun computeShadowDelta(
        effectiveShadow: T?,
        effectiveMatrix0: FloatArray?,
        effectiveMatrix1: FloatArray?,
        effectiveSlots: Int,
        safeSlotSize: Int,
    ): ProjectorShadowBindingLogic.ShadowUpdateDelta {
        val wasEnabled = hasBoundShadow
        val nowEnabled = effectiveShadow != null && effectiveMatrix0 != null
        val enabledOrSlotCountChanged = nowEnabled != wasEnabled || (nowEnabled && effectiveSlots != currentShadowActiveSlotCount)
        val textureChanged = effectiveShadow !== currentProjectorShadowTexture
        val matrix0Changed = nowEnabled && (
            !hasProjectorShadowMatrix ||
                !matricesClose(currentProjectorLightSpaceMatrix, effectiveMatrix0)
            )
        val matrix1Changed = nowEnabled && effectiveMatrix1 != null && (
            !hasProjectorShadowMatrix1 ||
                !matricesClose(currentProjectorLightSpaceMatrix1, effectiveMatrix1)
            )
        val texelSizeChanged = nowEnabled && (!wasEnabled || safeSlotSize != currentShadowAtlasSlotSize)
        return ProjectorShadowBindingLogic.ShadowUpdateDelta(
            writeUseShadowMap = enabledOrSlotCountChanged,
            writeLightSpaceMatrix = matrix0Changed,
            writeLightSpaceMatrix1 = matrix1Changed,
            writeShadowTexelSize = texelSizeChanged,
            writeShadowMap = textureChanged || enabledOrSlotCountChanged,
            writeShadowFallback = false,
        )
    }

    private fun applyShadowState(
        effectiveShadow: T?,
        effectiveMatrix0: FloatArray?,
        effectiveMatrix1: FloatArray?,
        effectiveSlots: Int,
        safeSlotSize: Int,
    ) {
        currentProjectorShadowTexture = effectiveShadow
        if (effectiveMatrix0 != null) {
            effectiveMatrix0.copyInto(currentProjectorLightSpaceMatrix, destinationOffset = 0, startIndex = 0, endIndex = 16)
            hasProjectorShadowMatrix = true
            currentShadowAtlasSlotSize = safeSlotSize
        } else {
            hasProjectorShadowMatrix = false
        }
        if (effectiveMatrix1 != null) {
            effectiveMatrix1.copyInto(currentProjectorLightSpaceMatrix1, destinationOffset = 0, startIndex = 0, endIndex = 16)
            hasProjectorShadowMatrix1 = true
        } else {
            hasProjectorShadowMatrix1 = false
        }
        currentShadowActiveSlotCount = effectiveSlots
    }

    fun onProjectorTextureReplaced(
        validReplacement: T?,
        replacementRequiresShaderSrgbDecode: Boolean = false,
    ) {
        currentProjectorTexture = validReplacement
        currentProjectorRequiresShaderSrgbDecode = validReplacement != null && replacementRequiresShaderSrgbDecode
        if (validReplacement == null) {
            lastAppliedProjector = null
            lastAppliedProjector1 = null
            currentProjectorTexture1 = null
            currentProjectorRequiresShaderSrgbDecode1 = false
            currentProjectorShadowTexture = null
            hasProjectorShadowMatrix = false
            hasProjectorShadowMatrix1 = false
            currentShadowActiveSlotCount = 0
            lastShadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
        }
    }

    fun onProjectorTexture1Replaced(
        validReplacement: T?,
        replacementRequiresShaderSrgbDecode: Boolean = false,
    ) {
        currentProjectorTexture1 = validReplacement
        currentProjectorRequiresShaderSrgbDecode1 = validReplacement != null && replacementRequiresShaderSrgbDecode
        if (validReplacement == null) {
            lastAppliedProjector1 = null
            hasProjectorShadowMatrix1 = false
            if (currentShadowActiveSlotCount > 1) {
                currentShadowActiveSlotCount = if (hasBoundShadow) 1 else 0
            }
        }
    }

    fun clear() {
        hasAppliedProjector = false
        lastAppliedProjector = null
        currentProjectorTexture = null
        currentProjectorRequiresShaderSrgbDecode = false
        lastAppliedProjector1 = null
        currentProjectorTexture1 = null
        currentProjectorRequiresShaderSrgbDecode1 = false
        currentProjectorShadowTexture = null
        hasProjectorShadowMatrix = false
        hasProjectorShadowMatrix1 = false
        currentShadowActiveSlotCount = 0
        currentShadowAtlasSlotSize = ProjectorShadowPass.SHADOW_MAP_SIZE
        lastShadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
    }

    companion object {
        fun matricesClose(a: FloatArray, b: FloatArray): Boolean {
            for (i in 0 until 16) {
                if (kotlin.math.abs(a[i] - b[i]) > 1e-5f) return false
            }
            return true
        }
    }
}
