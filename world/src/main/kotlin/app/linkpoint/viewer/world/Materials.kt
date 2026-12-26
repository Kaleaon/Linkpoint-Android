package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.PlanarMirrorBindingState
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.WaterPrimRender
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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

/** How the world is lit. Replaced by the region's environment when one is known. */
class Lighting(
    /** Direction towards the light, world space (Z up). */
    var lightDir: FloatArray = floatArrayOf(0.4f, 0.3f, 0.85f),
    var lightColor: FloatArray = floatArrayOf(0.8f, 0.78f, 0.72f),
    var ambient: FloatArray = floatArrayOf(0.35f, 0.38f, 0.45f),
    var sky: FloatArray = floatArrayOf(0.36f, 0.56f, 0.86f),
    /**
     * Water-fog colour, sRGB as parsed from the water settings (design §6,
     * underwater bullet; session 247, E-4) — the shaders linearise it, as the
     * viewer does (`srgb_to_linear(kc.rgb)`, `waterFogF.glsl:73`). Default is
     * `Env.DEFAULT_WATER.fogColor`.
     */
    var fogColor: FloatArray = floatArrayOf(0.0156f, 0.149f, 0.2509f),
    /**
     * Water-fog density, already modified for the underwater state
     * (`WaterFog.modifiedWaterFogDensity` — the viewer's
     * `getModifiedWaterFogDensity`, `llsettingswater.cpp:378-401`). Default is
     * `Env.DEFAULT_WATER.fogDensity` (2.0; the default fogMod 0.25 only
     * changes it underwater).
     */
    var fogDensity: Float = 2.0f,
    /** `waterFogKS = 1 / max(lightDir.z, 0.3)` (`llsettingsvo.cpp:1123`). */
    var fogKS: Float = 1.0f / 0.85f,
    /** Region water height (RegionHandshake, default 20). */
    var waterHeight: Float = 20.0f,
)

/**
 * Pure-Kotlin dirty cache for the four environment water-fog uniforms
 * (`uWaterFogColor`, `uWaterFogDensity`, `uWaterFogKS`, `uWaterHeight`).
 * Eye position is read directly in-shader via Filament's `getWorldCameraPosition()`,
 * so camera movement never invalidates this cache.
 */
class WaterFogStateCache {
    var ready: Boolean = false
        private set
    val color = FloatArray(3)
    var density: Float = 0f
        private set
    var ks: Float = 0f
        private set
    var waterHeight: Float = 0f
        private set

    /** Returns `true` and updates cached values if any fog uniform changed beyond epsilon. */
    fun updateIfChanged(l: Lighting): Boolean {
        if (ready &&
            kotlin.math.abs(color[0] - l.fogColor[0]) < 1e-4f &&
            kotlin.math.abs(color[1] - l.fogColor[1]) < 1e-4f &&
            kotlin.math.abs(color[2] - l.fogColor[2]) < 1e-4f &&
            kotlin.math.abs(density - l.fogDensity) < 1e-4f &&
            kotlin.math.abs(ks - l.fogKS) < 1e-4f &&
            kotlin.math.abs(waterHeight - l.waterHeight) < 1e-4f
        ) {
            return false
        }
        ready = true
        color[0] = l.fogColor[0]
        color[1] = l.fogColor[1]
        color[2] = l.fogColor[2]
        density = l.fogDensity
        ks = l.fogKS
        waterHeight = l.waterHeight
        return true
    }
}

/**
 * Pure-Kotlin dirty cache for the procedural underwater caustics uniforms
 * (`uUnderwaterCausticsStrength`, `uUnderwaterCausticsTime`, `uUnderwaterCausticsColor`).
 *
 * When disabled (`strength <= 0.001f`), transitions strength to `0f` once and returns `false`
 * on all subsequent frames so low-end / battery-saver tiers incur zero per-frame JNI calls.
 */
class UnderwaterCausticsStateCache {
    var ready: Boolean = false
        private set
    var strength: Float = 0f
        private set
    var timeSeconds: Float = 0f
        private set
    val color = FloatArray(3)

    /**
     * Updates cached state and returns `true` when material instances need a uniform broadcast.
     * Returns `false` when already disabled and remaining disabled, or when all uniforms are
     * unchanged within epsilon.
     */
    fun updateIfChanged(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
    ): Boolean {
        if (strength <= 0.001f) {
            if (this.strength <= 0f) {
                return false
            }
            ready = true
            this.strength = 0f
            this.timeSeconds = 0f
            color[0] = 0f
            color[1] = 0f
            color[2] = 0f
            return true
        }
        if (ready &&
            kotlin.math.abs(this.strength - strength) < 1e-4f &&
            kotlin.math.abs(this.timeSeconds - timeSeconds) < 1e-4f &&
            kotlin.math.abs(color[0] - colorR) < 1e-4f &&
            kotlin.math.abs(color[1] - colorG) < 1e-4f &&
            kotlin.math.abs(color[2] - colorB) < 1e-4f
        ) {
            return false
        }
        ready = true
        this.strength = strength
        this.timeSeconds = timeSeconds
        color[0] = colorR
        color[1] = colorG
        color[2] = colorB
        return true
    }
}

/**
 * Pure-Kotlin dirty cache for the Z-up above-water aerial perspective uniforms
 * (`uAerialFogParams`, `uAerialFogColor`, `uAerialFogInscatterColor`, `uAerialFogLightDirPower`).
 * Eye position is read directly in-shader via Filament's `getWorldCameraPosition()`,
 * so camera movement never invalidates this cache.
 */
class AerialFogStateCache {
    var ready: Boolean = false
        private set
    var density: Float = 0f
        private set
    var heightFalloff: Float = 0f
        private set
    var startDistance: Float = 36f
        private set
    var maxOpacity: Float = 0f
        private set
    val color = FloatArray(3)
    val inscatterColor = FloatArray(3)
    val lightDir = floatArrayOf(0f, 0f, 1f)
    var inscatterPower: Float = 6.5f
        private set

    /** Returns `true` and updates cached values if any aerial fog uniform changed beyond epsilon. */
    fun updateIfChanged(plan: FilamentAerialFogPlan, activeLightDir: FloatArray): Boolean {
        val targetDensity = if (plan.enabled) plan.density else 0f
        val targetFalloff = if (plan.enabled) plan.heightFalloff else 0f
        val targetStart = plan.startDistance
        val targetMaxOpacity = if (plan.enabled) plan.maxOpacity else 0f
        val lx = activeLightDir.getOrElse(0) { 0f }
        val ly = activeLightDir.getOrElse(1) { 0f }
        val lz = activeLightDir.getOrElse(2) { 1f }
        val len = kotlin.math.sqrt((lx * lx + ly * ly + lz * lz).toDouble()).toFloat()
        val nx = if (len > 1e-5f) lx / len else 0f
        val ny = if (len > 1e-5f) ly / len else 0f
        val nz = if (len > 1e-5f) lz / len else 1f
        val linColorR = srgbChannelToLinear(plan.colorR)
        val linColorG = srgbChannelToLinear(plan.colorG)
        val linColorB = srgbChannelToLinear(plan.colorB)
        val linInscatterR = srgbChannelToLinear(plan.inscatterR)
        val linInscatterG = srgbChannelToLinear(plan.inscatterG)
        val linInscatterB = srgbChannelToLinear(plan.inscatterB)
        if (ready &&
            kotlin.math.abs(density - targetDensity) < 1e-5f &&
            kotlin.math.abs(heightFalloff - targetFalloff) < 1e-5f &&
            kotlin.math.abs(startDistance - targetStart) < 1e-3f &&
            kotlin.math.abs(maxOpacity - targetMaxOpacity) < 1e-4f &&
            kotlin.math.abs(color[0] - linColorR) < 1e-4f &&
            kotlin.math.abs(color[1] - linColorG) < 1e-4f &&
            kotlin.math.abs(color[2] - linColorB) < 1e-4f &&
            kotlin.math.abs(inscatterColor[0] - linInscatterR) < 1e-4f &&
            kotlin.math.abs(inscatterColor[1] - linInscatterG) < 1e-4f &&
            kotlin.math.abs(inscatterColor[2] - linInscatterB) < 1e-4f &&
            kotlin.math.abs(lightDir[0] - nx) < 1e-4f &&
            kotlin.math.abs(lightDir[1] - ny) < 1e-4f &&
            kotlin.math.abs(lightDir[2] - nz) < 1e-4f &&
            kotlin.math.abs(inscatterPower - plan.inscatterPower) < 1e-3f
        ) {
            return false
        }
        ready = true
        density = targetDensity
        heightFalloff = targetFalloff
        startDistance = targetStart
        maxOpacity = targetMaxOpacity
        color[0] = linColorR
        color[1] = linColorG
        color[2] = linColorB
        inscatterColor[0] = linInscatterR
        inscatterColor[1] = linInscatterG
        inscatterColor[2] = linInscatterB
        lightDir[0] = nx
        lightDir[1] = ny
        lightDir[2] = nz
        inscatterPower = plan.inscatterPower
        return true
    }

    companion object {
        private fun srgbChannelToLinear(c: Float): Float {
            val clamped = c.coerceAtLeast(0f)
            return if (clamped <= 0.04045f) {
                clamped / 12.92f
            } else {
                Math.pow(((clamped + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
            }
        }
    }
}

/**
 * Pure-Kotlin fog binding and broadcast routing for unlit prim, static batch unlit,
 * unlit terrain, particle, and aerial-only (water-prim wall) material instances.
 *
 * Keeps HUD instances unfogged with neutral water/aerial fog uniforms while propagating
 * cached and live water + aerial fog to all world unlit and particle instances.
 */
internal object UnlitAndParticleFogBindingLogic {
    const val NO_WATER_FOG_HEIGHT: Float = -1e6f
    val HUD_NO_FOG_COLOR: FloatArray = floatArrayOf(0f, 0f, 0f)

    inline fun <T> bindInitialUnlitFaceFog(
        instance: T,
        hud: Boolean,
        waterFog: WaterFogStateCache,
        aerialFog: AerialFogStateCache,
        applyWaterFog: (T, FloatArray, Float, Float, Float) -> Unit,
        applyAerialFog: (T) -> Unit,
        applyNeutralAerialFog: (T) -> Unit,
    ) {
        if (hud) {
            applyWaterFog(instance, HUD_NO_FOG_COLOR, 0f, 1f, NO_WATER_FOG_HEIGHT)
            applyNeutralAerialFog(instance)
        } else {
            bindCachedWorldFog(instance, waterFog, aerialFog, applyWaterFog, applyAerialFog)
        }
    }

    inline fun <T> bindCachedWorldFog(
        instance: T,
        waterFog: WaterFogStateCache,
        aerialFog: AerialFogStateCache,
        applyWaterFog: (T, FloatArray, Float, Float, Float) -> Unit,
        applyAerialFog: (T) -> Unit,
    ) {
        if (waterFog.ready) {
            applyWaterFog(instance, waterFog.color, waterFog.density, waterFog.ks, waterFog.waterHeight)
        }
        if (aerialFog.ready) {
            applyAerialFog(instance)
        }
    }

    inline fun <T> forEachRetiredLitAndMirrorFogTarget(
        retiredLit: Iterable<T>,
        retiredMirror: Iterable<T>,
        isAlive: (T) -> Boolean,
        applyFog: (T) -> Unit,
    ) {
        for (mi in retiredLit) if (isAlive(mi)) applyFog(mi)
        for (mi in retiredMirror) if (isAlive(mi)) applyFog(mi)
    }

    inline fun <K, T> broadcastWaterFogToUnlitAndParticles(
        activeUnlitEntries: Iterable<Map.Entry<K, T>>,
        isHud: (K) -> Boolean,
        retiredUnlitInstances: Iterable<T>,
        staticBatchUnlitInstances: Iterable<T>,
        unlitTerrainInstance: T?,
        particleInstances: Iterable<T>,
        isAlive: (T) -> Boolean,
        applyWaterFog: (T) -> Unit,
    ) {
        for (entry in activeUnlitEntries) {
            if (!isHud(entry.key)) applyWaterFog(entry.value)
        }
        for (mi in retiredUnlitInstances) if (isAlive(mi)) applyWaterFog(mi)
        for (mi in staticBatchUnlitInstances) {
            if (isAlive(mi)) applyWaterFog(mi)
        }
        if (unlitTerrainInstance != null && isAlive(unlitTerrainInstance)) {
            applyWaterFog(unlitTerrainInstance)
        }
        for (mi in particleInstances) {
            if (isAlive(mi)) applyWaterFog(mi)
        }
    }

    inline fun <K, T> broadcastAerialFogToUnlitAndParticles(
        activeUnlitEntries: Iterable<Map.Entry<K, T>>,
        isHud: (K) -> Boolean,
        retiredUnlitInstances: Iterable<T>,
        staticBatchUnlitInstances: Iterable<T>,
        unlitTerrainInstance: T?,
        particleInstances: Iterable<T>,
        aerialFogOnlyInstances: Iterable<T>,
        isAlive: (T) -> Boolean,
        applyAerialFog: (T) -> Unit,
    ) {
        for (entry in activeUnlitEntries) {
            if (!isHud(entry.key)) applyAerialFog(entry.value)
        }
        for (mi in retiredUnlitInstances) if (isAlive(mi)) applyAerialFog(mi)
        for (mi in staticBatchUnlitInstances) {
            if (isAlive(mi)) applyAerialFog(mi)
        }
        if (unlitTerrainInstance != null && isAlive(unlitTerrainInstance)) {
            applyAerialFog(unlitTerrainInstance)
        }
        for (mi in particleInstances) {
            if (isAlive(mi)) applyAerialFog(mi)
        }
        for (mi in aerialFogOnlyInstances) {
            if (isAlive(mi)) applyAerialFog(mi)
        }
    }
}

/**
 * The lit-material selection rule (design §6, Lumiya P3 s31 splice step 5, step 6):
 * which faces the Filament `lit` material serves and which stay on the hand-rolled
 * unlit model. Pure Kotlin over [FaceAppearance] + the resolved alpha mode, so it is
 * unit-tested on the JVM (LitMaterialTest).
 *
 * A face takes the lit path only when the unlit model has nothing it needs: not
 * fullbright (lighting must not touch it). Glow is an emissive term now, not an
 * exclusion (design §6, E-5 emissive-alpha + PASS_GLOW, session 258): a glowing
 * opaque face stays lit — the viewer's both-passes shape, normal pool plus
 * `PASS_GLOW`/`PASS_GLTF_GLOW` (`llvovolume.cpp:6940–6950`) — with the TE glow
 * as an emissive additive in `prim_lit.mat` (`uGlow`), so the fragment exceeds
 * 1.0 and the Filament bloom threshold fires. A glowing MASK face cannot take
 * the masked variant (`canRenderAsMask` fails on glow, `llface.cpp:1192–1194` —
 * "glowing masks are hard to implement - don't mask"): the viewer routes it to
 * the alpha list, and the trunk routes it UNLIT, where `prim_blend` already
 * carries `uGlow` — the trunk analogue of the alpha pool's second draw.
 * The alpha mode then picks the variant (design §6, step 6; pinned official viewer
 * cf58687, llvovolume.cpp:5932–5935 forces OPAQUE and MASK into the opaque PBR pool,
 * BLEND keeps the alpha pool): MASK takes the masked lit variant regardless of the
 * TE alpha (the viewer's pool forcing); BLEND stays unlit (no lit blend variant —
 * the viewer's own BLEND shader, pbralphaF.glsl, is a magenta debug stub at this
 * commit); OPAQUE takes the opaque lit variant only when the face is actually opaque
 * (the old rule). Avatar placeholders are routed to the unlit path by the caller,
 * not by this rule.
 */
object LitMaterial {
    /**
     * Roughness until a PBR material asset or override supplies a real value.
     * Pinned by spec-capture (session 182): the official viewer's LLGLTFMaterial
     * constructor sets mMetallicFactor = mRoughnessFactor = 1.f (indra/llprimitive/
     * llgltfmaterial.cpp, pinned commit cf5868712b8a6cad93f7bdca550206a318f6c7fa;
     * the getDefault* accessors "MUST match the GLTF specification"). Base colour
     * (1,1,1,1), emissive (0,0,0), alpha cutoff 0.5, alpha mode OPAQUE,
     * double-sided false, texture transform identity — same source.
     */
    const val ROUGHNESS_DEFAULT = 1.0f

    /** Metallic until a PBR material asset or override supplies a real value (same pinned source as [ROUGHNESS_DEFAULT]). */
    const val METALLIC_DEFAULT = 1.0f

    /**
     * Matte dielectric fallback for legacy (non-PBR) Second Life prims rendered
     * through the lit Filament shaders when no glTF material asset or override is
     * present (`pbr == null`). Keeps `metallic = 0.0f` so non-PBR wood, stone,
     * buildings, and foliage do not render as solid metal (glTF `sDefault` has
     * `metallic = 1.0f`).
     */
    val LEGACY_PRIM_PBR = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.0f,
        roughness = 0.85f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
    )

    /**
     * Matte dielectric fallback for non-PBR BoM / GPU-skinned avatar skin and clothing faces
     * (`metallic = 0.0f`, slightly smoother than raw prims).
     */
    val AVATAR_SKIN_PBR = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.0f,
        roughness = 0.78f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
    )

    const val OCCLUSION_MODE_NONE: Float = 0f
    const val OCCLUSION_MODE_PACKED_ORM: Float = 1f
    const val OCCLUSION_MODE_SEPARATE: Float = 2f

    /**
     * Resolve the 3-mode `uUseOcclusionMap` flag for Filament lit prim shaders:
     * - `0f` ([OCCLUSION_MODE_NONE]): no occlusion texture, legacy specular mode, or zero strength.
     * - `1f` ([OCCLUSION_MODE_PACKED_ORM]): occlusion shares the bound MR texture and KHR transform
     *   (reuses `mr.r` with zero extra texture fetches).
     * - `2f` ([OCCLUSION_MODE_SEPARATE]): separate or standalone occlusion texture/transform bound
     *   on `uOcclusionMap`.
     */
    fun resolveOcclusionMode(
        hasLegacySpecular: Boolean,
        occlusionStrength: Float,
        mrNative: Long,
        khrMr: TextureTransform,
        occlusionNative: Long,
        khrOcclusion: TextureTransform,
    ): Float {
        if (hasLegacySpecular || occlusionNative == 0L || occlusionStrength <= 0f) {
            return OCCLUSION_MODE_NONE
        }
        if (mrNative != 0L && occlusionNative == mrNative && khrOcclusion == khrMr) {
            return OCCLUSION_MODE_PACKED_ORM
        }
        return OCCLUSION_MODE_SEPARATE
    }

    /** Which material serves a face: unlit hand-rolled, opaque lit, masked lit, transparent lit blend, or refractive lit. */
    enum class LitVariant { UNLIT, OPAQUE, MASKED, BLEND, REFRACTIVE }

    fun litVariant(
        app: FaceAppearance,
        blend: Boolean,
        alphaMode: AlphaMode = AlphaMode.OPAQUE,
        allowLitBlend: Boolean = true,
        transmissionFactor: Float = 0f,
        allowLitRefraction: Boolean = false,
    ): LitVariant {
        if (app.fullbright) return LitVariant.UNLIT
        if (allowLitRefraction && transmissionFactor.isFinite() && transmissionFactor > 0f && alphaMode != AlphaMode.MASK) {
            return LitVariant.REFRACTIVE
        }
        return when (alphaMode) {
            // prim_lit_mask carries uGlow as an emissive additive, so glowing MASK faces
            // retain PBR lighting and trigger bloom without falling back to prim_blend.
            AlphaMode.MASK -> LitVariant.MASKED

            AlphaMode.BLEND -> if (allowLitBlend) LitVariant.BLEND else LitVariant.UNLIT

            AlphaMode.OPAQUE -> when {
                !blend && app.color[3] >= 0.99f -> LitVariant.OPAQUE
                allowLitBlend -> LitVariant.BLEND
                else -> LitVariant.UNLIT
            }
        }
    }

    /**
     * The viewer's `minimum_alpha` uniform for a resolved material (design §6,
     * step 6; pinned llfetchedgltfmaterial.cpp bind, :88–94): the cutoff, but
     * ONLY for MASK — OPAQUE and BLEND get −1.0, which can never discard (alpha
     * ≥ 0). The trunk's masked variant does the discard with Filament's own
     * masked blending instead of a uniform, so this is the documented mapping
     * (and the JVM-tested pin of it), not a shader input.
     */
    fun minimumAlpha(alphaMode: AlphaMode, alphaCutoff: Float): Float = if (alphaMode == AlphaMode.MASK) alphaCutoff else -1.0f

    fun shouldUseLit(app: FaceAppearance, blend: Boolean): Boolean = litVariant(app, blend) != LitVariant.UNLIT

    private fun srgbChannelToLinear(channel: Float): Float = DynamicSH.srgbToLinear(channel.coerceIn(0f, 1f).toDouble()).toFloat()

    /**
     * Computes the effective linear-space RGBA `uColor` uniform for a lit face by
     * linearizing the display-sRGB TextureEntry face colour (`app.color[0..2]`,
     * clamped to `0f..1f`) with the IEC 61966-2-1 sRGB EOTF via
     * [DynamicSH.srgbToLinear] before multiplying with the linear resolved PBR
     * `baseColorFactor` (`resolved.baseColor[0..2]`). Alpha (`app.color[3]` and
     * `resolved.baseColor[3]`) stays linear so masked and blended glTF materials
     * honour exact alpha math.
     */
    fun resolveLitColor(app: FaceAppearance, resolved: ResolvedPbr): FloatArray = floatArrayOf(
        srgbChannelToLinear(app.color[0]) * resolved.baseColor[0],
        srgbChannelToLinear(app.color[1]) * resolved.baseColor[1],
        srgbChannelToLinear(app.color[2]) * resolved.baseColor[2],
        app.color[3] * resolved.baseColor.getOrElse(3) { 1f },
    )

    /**
     * Computes the linear-space RGBA per-instance tint for a static instanced face (both lit and
     * unlit shaders multiply `c` by linear `uInstanceColors[getInstanceIndex()]`).
     */
    fun resolveFaceTint(app: FaceAppearance, resolved: ResolvedPbr?): FloatArray = floatArrayOf(
        srgbChannelToLinear(app.color.getOrElse(0) { 1f }) * (resolved?.baseColor?.getOrElse(0) { 1f } ?: 1f),
        srgbChannelToLinear(app.color.getOrElse(1) { 1f }) * (resolved?.baseColor?.getOrElse(1) { 1f } ?: 1f),
        srgbChannelToLinear(app.color.getOrElse(2) { 1f }) * (resolved?.baseColor?.getOrElse(2) { 1f } ?: 1f),
        app.color.getOrElse(3) { 1f } * (resolved?.baseColor?.getOrElse(3) { 1f } ?: 1f),
    )

    /**
     * Computes the effective linear-space RGBA `uColor` uniform for an opaque
     * planar mirror face (`prim_mirror.mat`) by linearizing the display-sRGB
     * TextureEntry face colour (`app.color[0..2]`, clamped to `0f..1f`) with
     * the IEC 61966-2-1 sRGB EOTF via [DynamicSH.srgbToLinear], multiplying by
     * [resolved]'s linear PBR `baseColorFactor` when supplied, and fixing
     * alpha to `1f` for opaque blending.
     */
    fun resolveMirrorColor(app: FaceAppearance, resolved: ResolvedPbr? = null): FloatArray = floatArrayOf(
        srgbChannelToLinear(app.color[0]) * (resolved?.baseColor?.getOrElse(0) { 1f } ?: 1f),
        srgbChannelToLinear(app.color[1]) * (resolved?.baseColor?.getOrElse(1) { 1f } ?: 1f),
        srgbChannelToLinear(app.color[2]) * (resolved?.baseColor?.getOrElse(2) { 1f } ?: 1f),
        1f,
    )

    /**
     * Computes the linear-space RGBA `beamColor` uniform for `beacon.mat` by
     * linearizing display-sRGB RGB channels (clamped to `0f..1f`) with the
     * IEC 61966-2-1 sRGB EOTF via [DynamicSH.srgbToLinear] while keeping alpha
     * linear (clamped to `0f..1f`).
     */
    fun resolveBeaconColor(r: Float, g: Float, b: Float, a: Float): FloatArray = floatArrayOf(
        srgbChannelToLinear(r),
        srgbChannelToLinear(g),
        srgbChannelToLinear(b),
        a.coerceIn(0f, 1f),
    )

    /**
     * Computes the effective linear-space RGB `uEmissive` uniform by multiplying
     * `resolved.emissive` by `resolved.emissiveStrength` (from
     * `KHR_materials_emissive_strength`) on the CPU so HDR values > 1.0 trigger
     * Filament bloom without adding a separate shader uniform.
     */
    fun resolveLitEmissive(resolved: ResolvedPbr): FloatArray {
        val strength = resolved.emissiveStrength.coerceAtLeast(0f)
        return floatArrayOf(
            resolved.emissive.getOrElse(0) { 0f } * strength,
            resolved.emissive.getOrElse(1) { 0f } * strength,
            resolved.emissive.getOrElse(2) { 0f } * strength,
        )
    }
}

/**
 * Return the native Filament pointer for [mi], or `0L` if it has already been destroyed.
 *
 * Filament's `RenderableManager.getMaterialInstanceAt(ri, i)` allocates a fresh Java
 * `MaterialInstance` wrapper around the same native handle on every call, so active-set
 * membership must compare native pointers (`Long`) rather than Java object identity (`===`).
 */
internal fun safeMaterialNativeObject(mi: MaterialInstance?): Long {
    if (mi == null) return 0L
    return try {
        mi.nativeObject
    } catch (_: IllegalStateException) {
        0L
    }
}

/** Return the native Filament pointer for [material], or `0L` if null or already destroyed. */
internal fun safeMaterialObjectNativeHandle(material: Material?): Long {
    if (material == null) return 0L
    return try {
        material.nativeObject
    } catch (_: IllegalStateException) {
        0L
    }
}

/** Return the native Filament pointer for [texture], or `0L` if null or already destroyed. */
internal fun safeTextureNativeObject(texture: Texture?): Long {
    if (texture == null) return 0L
    return try {
        texture.nativeObject
    } catch (_: IllegalStateException) {
        0L
    }
}

/**
 * Pure-Kotlin reclamation policy for retired [MaterialInstance]s, matching against active
 * renderable bindings by native handle (`Long`) rather than Java wrapper reference identity.
 */
internal object MaterialRetirementLogic {
    /**
     * Destroy every retired item whose native handle is not in [activeNativeObjects].
     *
     * [onDestroy] returns true when the native destroy succeeded. A failed destroy
     * (Filament precondition: instance still bound to a renderable the active-set
     * scan missed — issue #71) keeps the item retired for the next pass instead of
     * crashing the frame: leaking one instance until it detaches beats dying.
     * [onRemoveRetired] runs only for items actually leaving retirement, so
     * texture-binding tracking stays intact for failed destroys.
     */
    fun <T> reclaimUnused(
        retired: MutableCollection<T>,
        activeNativeObjects: Set<Long>,
        nativeObjectOf: (T) -> Long,
        onRemoveRetired: (T) -> Unit = {},
        onDestroy: (T) -> Boolean,
    ): Int {
        if (retired.isEmpty()) return 0
        var reclaimed = 0
        val it = retired.iterator()
        while (it.hasNext()) {
            val item = it.next()
            val handle = nativeObjectOf(item)
            when {
                handle == 0L -> {
                    // Already destroyed natively: purge from tracking without double-destroying.
                    it.remove()
                    onRemoveRetired(item)
                }

                handle !in activeNativeObjects -> {
                    if (onDestroy(item)) {
                        it.remove()
                        onRemoveRetired(item)
                        reclaimed++
                    }
                    // Destroy refused (still in use somewhere the scan missed):
                    // keep retired and retry on a later pass.
                }
                // Still bound to at least one live renderable primitive: keep retired until detached.
            }
        }
        return reclaimed
    }

    /**
     * Destroy every retired [M] whose native handle is non-zero, whose `defaultInstance` handle is
     * absent from [activeNativeObjects], and which is referenced by zero live or retired [MI]
     * instances.
     */
    fun <M, MI> reclaimUnusedMaterials(
        retiredMaterials: MutableCollection<M>,
        activeNativeObjects: Set<Long>,
        liveAndRetiredInstances: Iterable<MI>,
        materialNativeObjectOf: (M) -> Long,
        defaultInstanceNativeObjectOf: (M) -> Long,
        instanceNativeObjectOf: (MI) -> Long,
        materialOfInstance: (MI) -> M?,
        onRemoveRetired: (M) -> Unit = {},
        onDestroy: (M) -> Boolean,
    ): Int {
        if (retiredMaterials.isEmpty()) return 0
        val referencedMaterials: MutableSet<M> = Collections.newSetFromMap(IdentityHashMap())
        for (mi in liveAndRetiredInstances) {
            if (instanceNativeObjectOf(mi) == 0L) continue
            materialOfInstance(mi)?.let { referencedMaterials.add(it) }
        }
        var reclaimed = 0
        val it = retiredMaterials.iterator()
        while (it.hasNext()) {
            val mat = it.next()
            val handle = materialNativeObjectOf(mat)
            if (handle == 0L) {
                it.remove()
                onRemoveRetired(mat)
                continue
            }
            if (mat in referencedMaterials) continue
            val defaultInstanceHandle = defaultInstanceNativeObjectOf(mat)
            if (defaultInstanceHandle != 0L && defaultInstanceHandle in activeNativeObjects) {
                continue
            }
            if (onDestroy(mat)) {
                it.remove()
                onRemoveRetired(mat)
                reclaimed++
            }
        }
        return reclaimed
    }
}

/**
 * Pure-Kotlin coordinator for swapping core lit [Material] bundles (`primLit`, `primLitMask`,
 * `terrain`) in place when a runtime [DeviceTier] transition crosses the
 * `usesLowTierLitMaterials` boundary (`STANDARD`/`HIGH_END` <-> `CONSTRAINED`).
 */
internal object CoreLitMaterialSwapLogic {
    data class SwapPlan(
        val nextUsesLowTier: Boolean,
        val outgoingMaterialNames: Set<String>,
        val targetPrimLitName: String,
        val targetPrimLitMaskName: String,
        val targetTerrainName: String,
    )

    /**
     * Returns a [SwapPlan] when [targetTier] crosses the [currentUsesLowTier] boundary, or `null`
     * when the active core lit bundles already match [targetTier].
     */
    fun planSwap(
        currentUsesLowTier: Boolean,
        targetTier: DeviceTier,
    ): SwapPlan? {
        val nextUsesLowTier = Materials.usesLowTierLitMaterials(targetTier)
        if (nextUsesLowTier == currentUsesLowTier) return null
        val outgoingNames = if (currentUsesLowTier) {
            setOf(
                Materials.MATERIAL_PRIM_LIT_LOW,
                Materials.MATERIAL_PRIM_LIT_MASK_LOW,
                Materials.MATERIAL_TERRAIN_LOW,
            )
        } else {
            setOf(
                Materials.MATERIAL_PRIM_LIT,
                Materials.MATERIAL_PRIM_LIT_MASK,
                Materials.MATERIAL_TERRAIN,
            )
        }
        return SwapPlan(
            nextUsesLowTier = nextUsesLowTier,
            outgoingMaterialNames = outgoingNames,
            targetPrimLitName = Materials.resolvePrimLitMaterialName(targetTier),
            targetPrimLitMaskName = Materials.resolvePrimLitMaskMaterialName(targetTier),
            targetTerrainName = Materials.resolveTerrainMaterialName(targetTier),
        )
    }

    /**
     * Execute an in-place core lit material swap if [targetTier] crosses [currentUsesLowTier].
     * Loads the replacement bundles before mutating state, cancels pending warmups for outgoing
     * bundles, evicts cached lit/lit-masked instances into deferred retirement, retires outgoing
     * core material handles, and invokes [onSwapped] with the new bundles and incremented
     * generation counter.
     *
     * Returns `true` when a swap occurred, `false` when no boundary was crossed.
     */
    inline fun <M> swapIfNeeded(
        currentUsesLowTier: Boolean,
        currentGeneration: Int,
        targetTier: DeviceTier,
        currentPrimLit: M,
        currentPrimLitMask: M,
        currentTerrain: M,
        cancelWarmups: (Set<String>) -> Unit,
        loadMaterial: (String) -> M,
        evictLitCaches: () -> Unit,
        retireMaterial: (M) -> Unit,
        onSwapped: (
            nextUsesLowTier: Boolean,
            nextGeneration: Int,
            nextPrimLit: M,
            nextPrimLitMask: M,
            nextTerrain: M,
        ) -> Unit,
    ): Boolean {
        val plan = planSwap(currentUsesLowTier = currentUsesLowTier, targetTier = targetTier) ?: return false
        cancelWarmups(plan.outgoingMaterialNames)
        val nextPrimLit = loadMaterial(plan.targetPrimLitName)
        val nextPrimLitMask = loadMaterial(plan.targetPrimLitMaskName)
        val nextTerrain = loadMaterial(plan.targetTerrainName)
        evictLitCaches()
        retireMaterial(currentPrimLit)
        retireMaterial(currentPrimLitMask)
        retireMaterial(currentTerrain)
        onSwapped(
            plan.nextUsesLowTier,
            currentGeneration + 1,
            nextPrimLit,
            nextPrimLitMask,
            nextTerrain,
        )
        return true
    }
}

/**
 * Pure-Kotlin anisotropic filtering update helper for [Materials.setAnisotropy].
 * Clamps the requested anisotropy level to `[MIN_ANISOTROPY, MAX_ANISOTROPY]`, skips work when
 * unchanged, and rebinds every alive `(texture, slot)` pair in `textureBindings`.
 */
internal object SamplerAnisotropyLogic {
    const val MIN_ANISOTROPY = 0f
    const val MAX_ANISOTROPY = 8f

    fun clamp(level: Float): Float = if (level.isNaN()) MIN_ANISOTROPY else level.coerceIn(MIN_ANISOTROPY, MAX_ANISOTROPY)

    inline fun <TEX, MI, SLOT> applyAnisotropy(
        currentLevel: Float,
        requestedLevel: Float,
        textureBindings: Map<TEX, List<SLOT>>,
        isTextureAlive: (TEX) -> Boolean,
        instanceOf: (SLOT) -> MI,
        isInstanceAlive: (MI) -> Boolean,
        onAnisotropyChanged: (Float) -> Unit,
        rebindSlot: (TEX, SLOT) -> Unit,
    ): Float? {
        val clamped = clamp(requestedLevel)
        if (clamped == currentLevel) return null
        onAnisotropyChanged(clamped)
        for ((texture, slots) in textureBindings) {
            if (!isTextureAlive(texture)) continue
            for (i in 0 until slots.size) {
                val slot = slots[i]
                if (!isInstanceAlive(instanceOf(slot))) continue
                rebindSlot(texture, slot)
            }
        }
        return clamped
    }
}

/**
 * Pure-Kotlin texture-rebind policy executed before `engine.destroyTexture(oldTexture)` so no live
 * or retired [MaterialInstance] ever retains a destroyed texture handle at `commit()` time.
 */
object TextureRebindLogic {
    fun resolveLitColorUseFlag(
        hasTexture: Boolean,
        requiresShaderSrgbDecode: Boolean,
    ): Float = when {
        !hasTexture -> 0f
        requiresShaderSrgbDecode -> 2f
        else -> 1f
    }

    fun resolveRebindUseFlag(
        hasReplacement: Boolean,
        isLitMaterial: Boolean,
        useFlagParam: String?,
        replacementRequiresShaderSrgbDecode: Boolean,
        replacementIsRg8: Boolean = false,
    ): Float? {
        if (useFlagParam == null) return null
        if (!hasReplacement) return 0f
        if (useFlagParam == "uUseTexture" ||
            useFlagParam == "uUseEmissiveMap" ||
            useFlagParam == "uUseSpecularMap" ||
            useFlagParam == "uUseSheenMap"
        ) {
            return if (replacementRequiresShaderSrgbDecode) 2f else 1f
        }
        if (useFlagParam == "uUseNormalMap" || useFlagParam == "uUseClearcoatNormalMap") {
            return if (replacementIsRg8) 2f else 1f
        }
        if (useFlagParam == "uUseTransmissionThicknessMap") {
            return 1f
        }
        return null
    }

    fun <MI, SLOT> rebindSlots(
        slots: List<SLOT>?,
        hasReplacement: Boolean,
        instanceOf: (SLOT) -> MI,
        isInstanceAlive: (MI) -> Boolean,
        rebindSlot: (SLOT) -> Unit,
        trackReplacement: (SLOT) -> Unit,
        retireSlot: (SLOT) -> Unit,
    ): Int {
        if (slots.isNullOrEmpty()) return 0
        var rebound = 0
        for (slot in slots) {
            val mi = instanceOf(slot)
            if (!isInstanceAlive(mi)) continue
            rebindSlot(slot)
            if (hasReplacement) {
                trackReplacement(slot)
            }
            retireSlot(slot)
            rebound++
        }
        return rebound
    }
}

/**
 * Pure-Kotlin bidirectional index maintenance between bound textures (`textureBindings`) and
 * material instances (`instanceTextures`), eliminating quadratic full-map scans when reclaiming
 * retired [MaterialInstance]s.
 */
internal object TextureBindingIndexLogic {
    fun <TEX, MI, SLOT> addBinding(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        texture: TEX,
        instance: MI,
        slot: SLOT,
    ) {
        textureBindings.getOrPut(texture) { ArrayList(4) }.add(slot)
        val boundTextures = instanceTextures.getOrPut(instance) { ArrayList(4) }
        if (!containsIdentity(boundTextures, texture)) {
            boundTextures.add(texture)
        }
    }

    fun <TEX, MI, SLOT> copyInstanceBindings(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        sourceInstance: MI,
        targetInstance: MI,
        instanceOf: (SLOT) -> MI,
        cloneSlot: (SLOT, MI) -> SLOT,
    ): Int {
        if (sourceInstance === targetInstance) return 0
        val sourceTextures = instanceTextures[sourceInstance] ?: return 0
        if (sourceTextures.isEmpty()) return 0
        var copied = 0
        for (i in 0 until sourceTextures.size) {
            val tex = sourceTextures[i]
            val slots = textureBindings[tex] ?: continue
            val existingCount = slots.size
            for (j in 0 until existingCount) {
                val slot = slots[j]
                if (instanceOf(slot) === sourceInstance) {
                    addBinding(
                        textureBindings = textureBindings,
                        instanceTextures = instanceTextures,
                        texture = tex,
                        instance = targetInstance,
                        slot = cloneSlot(slot, targetInstance),
                    )
                    copied++
                }
            }
        }
        return copied
    }

    fun <TEX, MI, SLOT> removeInstance(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        removedInstance: MI,
        instanceOf: (SLOT) -> MI,
    ) {
        val boundTextures = instanceTextures.remove(removedInstance) ?: return
        for (i in 0 until boundTextures.size) {
            val tex = boundTextures[i]
            val slots = textureBindings[tex] ?: continue
            val _ = slots.removeAll { instanceOf(it) === removedInstance }
            if (slots.isEmpty()) {
                val _ = textureBindings.remove(tex)
            }
        }
    }

    fun <TEX, MI, SLOT> removeInstances(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        removedInstances: Set<MI>,
        instanceOf: (SLOT) -> MI,
    ) {
        if (removedInstances.isEmpty()) return
        val affectedTextures: MutableSet<TEX> = Collections.newSetFromMap(IdentityHashMap())
        for (mi in removedInstances) {
            val boundTextures = instanceTextures.remove(mi) ?: continue
            for (i in 0 until boundTextures.size) {
                affectedTextures.add(boundTextures[i])
            }
        }
        for (tex in affectedTextures) {
            val slots = textureBindings[tex] ?: continue
            slots.removeAll { instanceOf(it) in removedInstances }
            if (slots.isEmpty()) {
                textureBindings.remove(tex)
            }
        }
    }

    fun <TEX, MI, SLOT> removeTexture(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        texture: TEX,
        instanceOf: (SLOT) -> MI,
    ): ArrayList<SLOT>? {
        val slots = textureBindings.remove(texture) ?: return null
        for (i in 0 until slots.size) {
            val mi = instanceOf(slots[i])
            val boundTextures = instanceTextures[mi] ?: continue
            removeIdentity(boundTextures, texture)
            if (boundTextures.isEmpty()) {
                instanceTextures.remove(mi)
            }
        }
        return slots
    }

    fun <TEX, MI, SLOT> clear(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
    ) {
        textureBindings.clear()
        instanceTextures.clear()
    }

    private fun <T> containsIdentity(list: ArrayList<T>, target: T): Boolean {
        for (i in 0 until list.size) {
            if (list[i] === target) return true
        }
        return false
    }

    private fun <T> removeIdentity(list: ArrayList<T>, target: T) {
        for (i in list.size - 1 downTo 0) {
            if (list[i] === target) {
                list.removeAt(i)
            }
        }
    }
}

/**
 * Pure-Kotlin pool scoping helpers for [Materials] environment broadcasts.
 *
 * Environment uniform broadcasts (`relight`, `refog`, `reaerialFog`, `reprojectInternal`,
 * `reamblit`, `rebindIblDiffuseSh`) only iterate active caches and live static-batch instances,
 * skipping retired eviction pools that await frame-gated reclamation. Texture-safety and teardown
 * sweeps continue to visit both active and retired pools so no live GPU draw ever references a
 * destroyed texture handle.
 */
internal object MaterialBroadcastScopeLogic {
    inline fun <K, MI> forEachRelightTarget(
        activeUnlitEntries: Iterable<Map.Entry<K, MI>>,
        isHud: (K) -> Boolean,
        staticBatchUnlit: Iterable<MI>,
        unlitTerrain: MI?,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        for ((key, mi) in activeUnlitEntries) {
            if (!isHud(key)) {
                action(mi)
            }
        }
        for (mi in staticBatchUnlit) {
            if (isAlive(mi)) {
                action(mi)
            }
        }
        if (unlitTerrain != null && isAlive(unlitTerrain)) {
            action(unlitTerrain)
        }
    }

    inline fun <K, MI> forEachRefogUnlitTarget(
        activeUnlitEntries: Iterable<Map.Entry<K, MI>>,
        isWorldBlend: (K) -> Boolean,
        staticBatchUnlitBlend: Iterable<MI>,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        for ((key, mi) in activeUnlitEntries) {
            if (isWorldBlend(key)) {
                action(mi)
            }
        }
        for (mi in staticBatchUnlitBlend) {
            if (isAlive(mi)) {
                action(mi)
            }
        }
    }

    inline fun <MI> forEachActiveLitPrimTarget(
        lit: Iterable<MI>,
        litMasked: Iterable<MI>,
        litBlend: Iterable<MI>,
        litRefract: Iterable<MI>,
        avatarSkinSss: Iterable<MI>,
        avatarSkinSssMask: Iterable<MI>,
        staticBatchLit: Iterable<MI>,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        for (mi in lit) action(mi)
        for (mi in litMasked) action(mi)
        for (mi in litBlend) action(mi)
        for (mi in litRefract) action(mi)
        for (mi in avatarSkinSss) action(mi)
        for (mi in avatarSkinSssMask) action(mi)
        for (mi in staticBatchLit) {
            if (isAlive(mi)) action(mi)
        }
    }

    inline fun <MI> forEachActiveLitAndMaskedTarget(
        lit: Iterable<MI>,
        litMasked: Iterable<MI>,
        litBlend: Iterable<MI>,
        litRefract: Iterable<MI>,
        avatarSkinSss: Iterable<MI>,
        avatarSkinSssMask: Iterable<MI>,
        staticBatchLit: Iterable<MI>,
        terrain: MI?,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        forEachActiveLitPrimTarget(
            lit = lit,
            litMasked = litMasked,
            litBlend = litBlend,
            litRefract = litRefract,
            avatarSkinSss = avatarSkinSss,
            avatarSkinSssMask = avatarSkinSssMask,
            staticBatchLit = staticBatchLit,
            isAlive = isAlive,
            action = action,
        )
        if (terrain != null && isAlive(terrain)) {
            action(terrain)
        }
    }
}

/**
 * Pure-Kotlin lifecycle coordinator for duplicated static-batch [MaterialInstance] clones.
 *
 * Ensures every static batch clone is duplicated, enabled for per-instance tinting, indexed in
 * `textureBindings`/`instanceTextures`, enrolled in `localBoxProbeBuckets` (when lit and cloned
 * from a bucketed template), and registered in the static batch sets in one atomic step — and
 * cleanly removed from every registry before batch destruction.
 */
internal object StaticBatchMaterialLifecycleLogic {
    fun <TEX : Any, MI : Any, SLOT> duplicateAndRegister(
        template: MI,
        isLit: Boolean,
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        localBoxProbeBuckets: LocalBoxProbeBucketCoordinator<MI, TEX>,
        staticBatchLitInstances: MutableSet<MI>,
        staticBatchUnlitInstances: MutableSet<MI>,
        duplicate: (MI) -> MI,
        enableInstanceColors: (MI) -> Unit,
        instanceOf: (SLOT) -> MI,
        cloneSlot: (SLOT, MI) -> SLOT,
        onRegisteredLit: (MI, Long) -> Unit,
        onRegisteredUnlit: (MI) -> Unit,
    ): MI {
        val dup = duplicate(template)
        enableInstanceColors(dup)
        val _ = TextureBindingIndexLogic.copyInstanceBindings(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            sourceInstance = template,
            targetInstance = dup,
            instanceOf = instanceOf,
            cloneSlot = cloneSlot,
        )
        if (isLit) {
            val templateProbeId = localBoxProbeBuckets.probeIdFor(template) ?: 0L
            if (templateProbeId != 0L) {
                localBoxProbeBuckets.register(templateProbeId, dup)
            }
            val _ = staticBatchLitInstances.add(dup)
            onRegisteredLit(dup, templateProbeId)
        } else {
            val _ = staticBatchUnlitInstances.add(dup)
            onRegisteredUnlit(dup)
        }
        return dup
    }

    fun <TEX : Any, MI : Any, SLOT> unregister(
        instance: MI,
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        localBoxProbeBuckets: LocalBoxProbeBucketCoordinator<MI, TEX>,
        staticBatchLitInstances: MutableSet<MI>,
        staticBatchUnlitInstances: MutableSet<MI>,
        instanceOf: (SLOT) -> MI,
        onUnregistered: (MI) -> Unit = {},
    ) {
        TextureBindingIndexLogic.removeInstance(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            removedInstance = instance,
            instanceOf = instanceOf,
        )
        val _ = localBoxProbeBuckets.onInstanceRetired(instance)
        val _ = staticBatchLitInstances.remove(instance)
        val _ = staticBatchUnlitInstances.remove(instance)
        onUnregistered(instance)
    }
}

/**
 * Pure-Kotlin coordinator for background Filament `Material.compile(...)` shader variant warmups.
 *
 * Supports two-phase scheduling:
 * - Phase 1 ([WarmupPhase.PHASE_1_CORE], [Material.CompilerPriorityQueue.HIGH]): active-tier core
 *   materials dispatched immediately on startup or tier swap.
 * - Phase 2 ([WarmupPhase.PHASE_2_SECONDARY], [Material.CompilerPriorityQueue.LOW]): secondary
 *   materials queued and drained rate-limited during idle frames after Phase 1 completes, or
 *   triggered directly when deferred optional materials finish attaching.
 *
 * Tracks scheduled and completed warmup counts thread-safely, targets only active scene variant
 * bits (directional lighting, dynamic lighting, shadow receiver, fog, plus skinning for
 * `prim_lit_skinned*` / `prim_unlit_skinned`), and guarantees that pending callbacks and queued
 * Phase 2 entries are removed and late-firing native callbacks become no-ops once cancelled or
 * disposed.
 */
internal class MaterialVariantWarmupCoordinator {
    enum class WarmupPhase(
        val priorityQueue: Material.CompilerPriorityQueue,
    ) {
        PHASE_1_CORE(Material.CompilerPriorityQueue.HIGH),
        PHASE_2_SECONDARY(Material.CompilerPriorityQueue.LOW),
        ;

        companion object {
            fun forPriorityQueue(priorityQueue: Material.CompilerPriorityQueue): WarmupPhase = when (priorityQueue) {
                Material.CompilerPriorityQueue.CRITICAL,
                Material.CompilerPriorityQueue.HIGH,
                -> PHASE_1_CORE

                Material.CompilerPriorityQueue.LOW -> PHASE_2_SECONDARY
            }
        }
    }

    private data class PendingEntry(
        val name: String,
        val phase: WarmupPhase,
        val runnable: Runnable,
        val cancelAction: (Runnable) -> Unit,
    )

    private data class QueuedPhase2Entry(
        val name: String,
        val variantMask: Int,
        val cancelAction: (Runnable) -> Unit,
        val enqueueCompile: (variantMask: Int, callback: Runnable) -> Unit,
        val onCompleted: ((completed: Int, scheduled: Int) -> Unit)?,
        val onError: ((name: String, error: Throwable) -> Unit)?,
    )

    private val lock = Any()
    private val cancelled = AtomicBoolean(false)
    private val scheduledCounter = AtomicInteger(0)
    private val completedCounter = AtomicInteger(0)
    private val phase1PendingEntries = ArrayList<PendingEntry>()
    private val phase2PendingEntries = ArrayList<PendingEntry>()
    private val phase2QueuedEntries = ArrayDeque<QueuedPhase2Entry>()

    val scheduledCount: Int get() = scheduledCounter.get()
    val completedCount: Int get() = completedCounter.get()
    val isCancelled: Boolean get() = cancelled.get()
    val phase1PendingCount: Int get() = synchronized(lock) { phase1PendingEntries.size }
    val phase2PendingCount: Int get() = synchronized(lock) { phase2PendingEntries.size }
    val phase2QueuedCount: Int get() = synchronized(lock) { phase2QueuedEntries.size }
    val isPhase1Complete: Boolean get() = synchronized(lock) { phase1PendingEntries.isEmpty() }
    val hasPendingPhase2Work: Boolean get() = !cancelled.get() && synchronized(lock) { phase2QueuedEntries.isNotEmpty() }

    /**
     * Schedule an immediate background variant compile for [name] with [variantMask] in [phase].
     *
     * Returns `true` when [enqueueCompile] succeeded, or `false` if the coordinator is already
     * cancelled or [enqueueCompile] threw (e.g., material already destroyed). Any queued Phase 2
     * entry for the same [name] is deduplicated before dispatching.
     */
    fun schedule(
        name: String,
        variantMask: Int,
        phase: WarmupPhase = WarmupPhase.PHASE_1_CORE,
        cancelAction: (Runnable) -> Unit = {},
        enqueueCompile: (variantMask: Int, callback: Runnable) -> Unit,
        onCompleted: ((completed: Int, scheduled: Int) -> Unit)? = null,
        onError: ((name: String, error: Throwable) -> Unit)? = null,
    ): Boolean {
        if (cancelled.get()) return false
        val entryRef = arrayOfNulls<PendingEntry>(1)
        val callback = Runnable {
            val removed = synchronized(lock) {
                val entry = entryRef[0]
                if (entry != null) {
                    pendingListFor(entry.phase).remove(entry)
                } else {
                    false
                }
            }
            if (!removed || cancelled.get()) return@Runnable
            val completed = completedCounter.incrementAndGet()
            onCompleted?.invoke(completed, scheduledCounter.get())
        }
        val entry = PendingEntry(name, phase, callback, cancelAction)
        entryRef[0] = entry
        synchronized(lock) {
            if (cancelled.get()) return false
            removeQueuedPhase2Locked(name)
            val _ = pendingListFor(phase).add(entry)
        }
        val _ = scheduledCounter.incrementAndGet()
        return try {
            enqueueCompile(variantMask, callback)
            true
        } catch (e: IllegalStateException) {
            val _ = scheduledCounter.decrementAndGet()
            synchronized(lock) {
                val _ = pendingListFor(phase).remove(entry)
            }
            onError?.invoke(name, e)
            false
        }
    }

    /**
     * Queue a Phase 2 ([WarmupPhase.PHASE_2_SECONDARY]) background variant compile for [name]
     * to be drained rate-limited during idle frames after Phase 1 completes.
     *
     * Replaces any previously queued Phase 2 entry with the same [name]. Returns `false` if the
     * coordinator is already cancelled.
     */
    fun enqueuePhase2(
        name: String,
        variantMask: Int,
        cancelAction: (Runnable) -> Unit = {},
        enqueueCompile: (variantMask: Int, callback: Runnable) -> Unit,
        onCompleted: ((completed: Int, scheduled: Int) -> Unit)? = null,
        onError: ((name: String, error: Throwable) -> Unit)? = null,
    ): Boolean {
        if (cancelled.get()) return false
        val queued = QueuedPhase2Entry(
            name = name,
            variantMask = variantMask,
            cancelAction = cancelAction,
            enqueueCompile = enqueueCompile,
            onCompleted = onCompleted,
            onError = onError,
        )
        synchronized(lock) {
            if (cancelled.get()) return false
            removeQueuedPhase2Locked(name)
            phase2QueuedEntries.addLast(queued)
        }
        return true
    }

    /**
     * Drain up to [maxDispatches] queued Phase 2 warmup entries on an idle frame once Phase 1
     * has no remaining in-flight compiles.
     *
     * Returns the number of Phase 2 compiles dispatched in this call.
     */
    fun drainPhase2(maxDispatches: Int = DEFAULT_PHASE2_DISPATCHES_PER_IDLE_FRAME): Int {
        if (cancelled.get() || maxDispatches <= 0) return 0
        val batch = synchronized(lock) {
            if (cancelled.get() || phase1PendingEntries.isNotEmpty() || phase2QueuedEntries.isEmpty()) {
                emptyList()
            } else {
                val popped = ArrayList<QueuedPhase2Entry>(minOf(maxDispatches, phase2QueuedEntries.size))
                while (popped.size < maxDispatches && phase2QueuedEntries.isNotEmpty()) {
                    val _ = popped.add(phase2QueuedEntries.removeFirst())
                }
                popped
            }
        }
        var dispatched = 0
        for (item in batch) {
            if (
                schedule(
                    name = item.name,
                    variantMask = item.variantMask,
                    phase = WarmupPhase.PHASE_2_SECONDARY,
                    cancelAction = item.cancelAction,
                    enqueueCompile = item.enqueueCompile,
                    onCompleted = item.onCompleted,
                    onError = item.onError,
                )
            ) {
                dispatched++
            }
        }
        return dispatched
    }

    /**
     * Cancel pending Phase 1 and Phase 2 warmup callbacks and remove queued Phase 2 entries
     * matching [names] without permanently disabling future warmups on this coordinator
     * (used when unloading disabled materials on tier downgrade).
     */
    fun cancelMaterials(names: Set<String>): Int {
        if (names.isEmpty()) return 0
        var removedQueued = 0
        val matched = synchronized(lock) {
            val removed = ArrayList<PendingEntry>()
            removeMatchingPendingLocked(phase1PendingEntries, names, removed)
            removeMatchingPendingLocked(phase2PendingEntries, names, removed)
            if (phase2QueuedEntries.isNotEmpty()) {
                val it = phase2QueuedEntries.iterator()
                while (it.hasNext()) {
                    if (it.next().name in names) {
                        it.remove()
                        removedQueued++
                    }
                }
            }
            removed
        }
        for (entry in matched) {
            entry.cancelAction(entry.runnable)
        }
        return matched.size + removedQueued
    }

    /**
     * Cancel all pending Phase 1 and Phase 2 warmup callbacks, clear queued Phase 2 entries, and
     * mark the coordinator disposed so any late native callback is ignored.
     */
    fun cancelAll() {
        cancelled.set(true)
        val snapshot = synchronized(lock) {
            phase2QueuedEntries.clear()
            if (phase1PendingEntries.isEmpty() && phase2PendingEntries.isEmpty()) {
                emptyList()
            } else {
                ArrayList<PendingEntry>(phase1PendingEntries.size + phase2PendingEntries.size).apply {
                    val _ = addAll(phase1PendingEntries)
                    val _ = addAll(phase2PendingEntries)
                    phase1PendingEntries.clear()
                    phase2PendingEntries.clear()
                }
            }
        }
        for (entry in snapshot) {
            entry.cancelAction(entry.runnable)
        }
    }

    private fun pendingListFor(phase: WarmupPhase): ArrayList<PendingEntry> = when (phase) {
        WarmupPhase.PHASE_1_CORE -> phase1PendingEntries
        WarmupPhase.PHASE_2_SECONDARY -> phase2PendingEntries
    }

    private fun removeQueuedPhase2Locked(name: String) {
        if (phase2QueuedEntries.isEmpty()) return
        val it = phase2QueuedEntries.iterator()
        while (it.hasNext()) {
            if (it.next().name == name) {
                it.remove()
            }
        }
    }

    private fun removeMatchingPendingLocked(
        entries: ArrayList<PendingEntry>,
        names: Set<String>,
        outRemoved: ArrayList<PendingEntry>,
    ) {
        if (entries.isEmpty()) return
        val it = entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.name in names) {
                val _ = outRemoved.add(entry)
                it.remove()
            }
        }
    }

    companion object {
        /** Default maximum Phase 2 secondary shader warmups dispatched per idle frame. */
        const val DEFAULT_PHASE2_DISPATCHES_PER_IDLE_FRAME: Int = 1

        /** Active non-skinned lit scene variant mask (directional + dynamic lighting, shadow receiver, fog). */
        val SCENE_VARIANT_MASK: Int =
            Material.UserVariantFilterBit.DIRECTIONAL_LIGHTING or
                Material.UserVariantFilterBit.DYNAMIC_LIGHTING or
                Material.UserVariantFilterBit.SHADOW_RECEIVER or
                Material.UserVariantFilterBit.FOG

        /** Active GPU-skinned lit scene variant mask (adds `SKINNING` to [SCENE_VARIANT_MASK]). */
        val SKINNED_SCENE_VARIANT_MASK: Int =
            SCENE_VARIANT_MASK or Material.UserVariantFilterBit.SKINNING

        /** Unlit sky-dome / self-scattering material variant mask (base variant only: no lighting, shadow, or fog). */
        const val UNLIT_BASE_VARIANT_MASK: Int = 0

        /** Unlit non-skinned world material variant mask (opt-in Filament fog only). */
        val UNLIT_FOG_VARIANT_MASK: Int = Material.UserVariantFilterBit.FOG

        /** Unlit GPU-skinned prim variant mask (opt-in Filament fog + GPU skinning). */
        val UNLIT_SKINNED_VARIANT_MASK: Int =
            Material.UserVariantFilterBit.FOG or Material.UserVariantFilterBit.SKINNING

        /** Phase 1 core materials warmed immediately on [Material.CompilerPriorityQueue.HIGH]. */
        val CORE_WARMUP_MATERIAL_NAMES: List<String> = listOf(
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
            "terrain",
            "sky",
            "water",
            RenderTierPolicy.MATERIAL_WATER_LIT,
            "clouds",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
        )

        /** Phase 2 secondary materials drained rate-limited on [Material.CompilerPriorityQueue.LOW] during idle frames. */
        val SECONDARY_WARMUP_MATERIAL_NAMES: List<String> = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            "underwater",
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
        )

        private val PHASE_1_MATERIAL_NAME_SET: Set<String> = buildSet {
            addAll(CORE_WARMUP_MATERIAL_NAMES)
            add(Materials.MATERIAL_PRIM_LIT_LOW)
            add(Materials.MATERIAL_PRIM_LIT_MASK_LOW)
            add(Materials.MATERIAL_TERRAIN_LOW)
        }

        /** Resolve the [WarmupPhase] for [name]. */
        fun phaseFor(name: String): WarmupPhase = if (name in PHASE_1_MATERIAL_NAME_SET) {
            WarmupPhase.PHASE_1_CORE
        } else {
            WarmupPhase.PHASE_2_SECONDARY
        }

        /** Resolve the [Material.CompilerPriorityQueue] for [name]. */
        fun priorityQueueFor(name: String): Material.CompilerPriorityQueue = phaseFor(name).priorityQueue

        /**
         * Return the targeted Filament variant mask for [name], matching its `shadingModel`,
         * skinning support, fog participation, and active [ssrEnabled] / [vsmEnabled] settings.
         *
         * When [allowShadows] is `false`, `SHADOW_RECEIVER` and `VSM` bits are masked out; when
         * [allowSkinning] is `false`, `SKINNING` is masked out. This ensures warmup masks never
         * request variants that the active backend/driver has gated off.
         */
        fun variantMaskFor(
            name: String,
            ssrEnabled: Boolean = false,
            vsmEnabled: Boolean = false,
            allowShadows: Boolean = true,
            allowSkinning: Boolean = true,
        ): Int {
            val ssrBit = if (ssrEnabled) Material.UserVariantFilterBit.SSR else 0
            val vsmBit = if (vsmEnabled && allowShadows) Material.UserVariantFilterBit.VSM else 0
            val baseMask = when (name) {
                "prim_lit",
                "prim_lit_instanced",
                "prim_lit_mask",
                "prim_lit_mask_instanced",
                "prim_lit_blend",
                "prim_lit_blend_instanced",
                "prim_lit_blend_2pass",
                "prim_lit_blend_2pass_instanced",
                "prim_lit_ext",
                "prim_lit_ext_mask",
                "prim_lit_ext_blend",
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
                -> SKINNED_SCENE_VARIANT_MASK or ssrBit or vsmBit

                "prim_lit_low",
                "prim_lit_low_instanced",
                "prim_lit_mask_low",
                "prim_lit_mask_low_instanced",
                -> SKINNED_SCENE_VARIANT_MASK or vsmBit

                "terrain",
                "prim_mirror",
                "water_lit",
                -> SCENE_VARIANT_MASK or ssrBit or vsmBit

                "terrain_low",
                -> SCENE_VARIANT_MASK or vsmBit

                "prim",
                "prim_instanced",
                "prim_mask",
                "prim_mask_instanced",
                "prim_blend",
                "prim_blend_instanced",
                "prim_blend_2pass",
                "prim_blend_2pass_instanced",
                "avatar_silhouette",
                // Unlit mesh paths may cast shadows even though they do not receive lighting.
                // VSM includes the moments-depth permutation needed by Filament's shadow pass.
                -> UNLIT_SKINNED_VARIANT_MASK or vsmBit

                "sky",
                "clouds",
                "stars",
                "aurora_sky",
                "god_rays",
                "underwater",
                "probe_ggx_prefilter",
                -> UNLIT_BASE_VARIANT_MASK

                "water",
                "weather_precip",
                "beacon",
                "particle",
                "particle_add",
                "particle_multiply",
                "particle_screen",
                "flat",
                -> UNLIT_FOG_VARIANT_MASK

                else -> SCENE_VARIANT_MASK or ssrBit or vsmBit
            }
            var filteredMask = baseMask
            if (!allowShadows) {
                filteredMask = filteredMask and (
                    Material.UserVariantFilterBit.SHADOW_RECEIVER or
                        Material.UserVariantFilterBit.VSM
                    ).inv()
            }
            if (!allowSkinning) {
                filteredMask = filteredMask and Material.UserVariantFilterBit.SKINNING.inv()
            }
            return filteredMask
        }
    }
}

/** Loads the precompiled materials from assets (built from the .mat files in android-kotlin/materials with matc). */
class Materials(
    private val engine: Engine,
    private val context: Context,
    private val preloadedCorePayloads: Map<String, PreparedMaterialPayload>? = null,
    deferOptionalMaterials: Boolean = preloadedCorePayloads != null,
    private val targetApi: MaterialTargetApi = MaterialTargetApi.OPENGL,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    private val isTexturePendingDestroy: (Texture) -> Boolean = { false },
) {
    private var activeDeviceTier: DeviceTier = deviceTier
    private var destroyed: Boolean = false
    private val warmupCoordinator = MaterialVariantWarmupCoordinator()

    /** Number of background Filament shader variant warmups that have completed. */
    val warmedVariantCount: Int get() = warmupCoordinator.completedCount

    /** Number of background Filament shader variant warmups scheduled on this [Materials] instance. */
    val scheduledWarmupCount: Int get() = warmupCoordinator.scheduledCount

    private fun load(name: String): Material {
        val preloaded = preloadedCorePayloads?.get(name)
        val preloadedBytes = preloaded?.bytes
        val preloadedCompatible = preloaded != null && (
            preloaded.source == MobileMaterialCompiler.SOURCE_ASSET ||
                preloaded.targetApiName.equals(targetApi.name, ignoreCase = true)
            )
        if (preloadedCompatible && preloadedBytes != null && preloadedBytes.isNotEmpty()) {
            val startNs = System.nanoTime()
            return MobileMaterialCompiler.buildMaterialFromBytes(engine, preloadedBytes).also {
                val buildMs = (System.nanoTime() - startNs) / 1_000_000L
                MobileMaterialCompiler.recordAssetLoad(name, preloadedBytes.size, preloaded.elapsedMs + buildMs)
            }
        }
        val startNs = System.nanoTime()
        val bytes = context.assets.open("materials/$name.filamat").use { it.readBytes() }
        return MobileMaterialCompiler.buildMaterialFromBytes(engine, bytes).also {
            MobileMaterialCompiler.recordAssetLoad(name, bytes.size, (System.nanoTime() - startNs) / 1_000_000L)
        }
    }

    private val initialTierPolicy: RenderTierPolicy = RenderTierPolicy.forTier(activeDeviceTier)

    /**
     * Whether this [Materials] instance currently uses low-tier lit bundles (`prim_lit_low`,
     * `prim_lit_mask_low`, `terrain_low`) for [DeviceTier.CONSTRAINED]. Mutated only on the
     * Filament render thread when [updateDeviceTier] crosses the low-tier boundary.
     */
    var usesLowTierLitMaterials: Boolean = usesLowTierLitMaterials(activeDeviceTier)
        private set

    /**
     * Monotonic generation counter incremented on the Filament render thread whenever [primLit],
     * [primLitMask], and [terrain] are swapped in place across a `usesLowTierLitMaterials`
     * boundary. Renderers compare against this counter to invalidate cached lit face bindings and
     * replace owned terrain instances.
     */
    var coreLitMaterialGeneration: Int = 0
        private set

    val prim = load("prim")
    val primMask = load("prim_mask")
    val primBlend = load("prim_blend")
    var primBlend2Pass: Material? = if (initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)) {
        load(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)
    } else {
        null
    }
        private set

    /** First lit material (design §6): Filament `lit`, metallic-roughness, loading `prim_lit_low` on [DeviceTier.CONSTRAINED] and `prim_lit` on STANDARD/HIGH_END. */
    var primLit: Material = load(resolvePrimLitMaterialName(activeDeviceTier))
        private set

    /**
     * Masked lit variant (design §6, step 6): the same shader as [primLit] with
     * `blending : masked`, loading `prim_lit_mask_low` on [DeviceTier.CONSTRAINED]
     * and `prim_lit_mask` on STANDARD/HIGH_END — the MASK alpha-mode faces.
     * The discard threshold is set per instance ([faceLitMasked]) from the resolved
     * cutoff; the viewer's `minimum_alpha` for OPAQUE/BLEND is −1.0 (never discards),
     * which is the opaque [primLit] having no discard at all.
     */
    var primLitMask: Material = load(resolvePrimLitMaskMaterialName(activeDeviceTier))
        private set

    /** Transparent lit variant compiled from materials/prim_lit_blend.mat for AlphaMode.BLEND PBR faces. */
    var primLitBlend: Material? = if (initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND)) {
        load(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND)
    } else {
        null
    }
        private set

    /** Two-pass double-sided transparent lit variant compiled from materials/prim_lit_blend_2pass.mat. */
    var primLitBlend2Pass: Material? = if (initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS)) {
        load(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS)
    } else {
        null
    }
        private set

    /** Whether the deferred lit single-pass blend material (`prim_lit_blend`) is loaded and ready. */
    val isPrimLitBlendReady: Boolean
        get() = !destroyed && primLitBlend != null

    /** Whether the deferred unlit two-pass blend material (`prim_blend_2pass`) is loaded and ready. */
    val isPrimBlend2PassReady: Boolean
        get() = !destroyed && primBlend2Pass != null

    /** Whether the deferred lit two-pass blend material (`prim_lit_blend_2pass`) is loaded and ready. */
    val isPrimLitBlend2PassReady: Boolean
        get() = !destroyed && primLitBlend2Pass != null

    /** Deferred opaque extended PBR material (clearcoat/sheen/anisotropy maps, 9 samplers). */
    var primLitExt: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT, targetApi = targetApi)
    }
        private set

    /** Deferred masked extended PBR material (clearcoat/sheen/anisotropy maps, 9 samplers). */
    var primLitExtMask: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK, targetApi = targetApi)
    }
        private set

    /** Deferred blend extended PBR material (clearcoat/sheen/anisotropy maps, 9 samplers). */
    var primLitExtBlend: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND, targetApi = targetApi)
    }
        private set

    /** Whether the deferred opaque extended PBR material (`prim_lit_ext`) is loaded and ready. */
    val isPrimLitExtReady: Boolean
        get() = !destroyed && primLitExt != null

    /** Whether the deferred masked extended PBR material (`prim_lit_ext_mask`) is loaded and ready. */
    val isPrimLitExtMaskReady: Boolean
        get() = !destroyed && primLitExtMask != null

    /** Whether the deferred blend extended PBR material (`prim_lit_ext_blend`) is loaded and ready. */
    val isPrimLitExtBlendReady: Boolean
        get() = !destroyed && primLitExtBlend != null

    /** Deferred opaque probe-capable extended PBR material (`prim_lit_ext_probe`, 9 samplers). */
    var primLitExtProbe: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE, targetApi = targetApi)
    }
        private set

    /** Deferred masked probe-capable extended PBR material (`prim_lit_ext_probe_mask`, 9 samplers). */
    var primLitExtProbeMask: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK, targetApi = targetApi)
    }
        private set

    /** Deferred blend probe-capable extended PBR material (`prim_lit_ext_probe_blend`, 9 samplers). */
    var primLitExtProbeBlend: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND, targetApi = targetApi)
    }
        private set

    /** Whether the deferred opaque probe-capable extended PBR material (`prim_lit_ext_probe`) is loaded and ready. */
    val isPrimLitExtProbeReady: Boolean
        get() = !destroyed && primLitExtProbe != null

    /** Whether the deferred masked probe-capable extended PBR material (`prim_lit_ext_probe_mask`) is loaded and ready. */
    val isPrimLitExtProbeMaskReady: Boolean
        get() = !destroyed && primLitExtProbeMask != null

    /** Whether the deferred blend probe-capable extended PBR material (`prim_lit_ext_probe_blend`) is loaded and ready. */
    val isPrimLitExtProbeBlendReady: Boolean
        get() = !destroyed && primLitExtProbeBlend != null
    val particle = load("particle")
    val particleAdd = load("particle_add")
    val particleMultiply = load("particle_multiply")
    val particleScreen = load("particle_screen")
    val flat = load("flat")

    /** Compiled from materials/terrain_low.mat on [DeviceTier.CONSTRAINED] and materials/terrain.mat on STANDARD/HIGH_END. */
    var terrain: Material = load(resolveTerrainMaterialName(activeDeviceTier))
        private set

    /** Atmospheric sky dome (precompiled from materials/sky.mat with world-domain reversed-Z projection). */
    val sky = load("sky")

    /** Animated water surface (precompiled from materials/water.mat with premultiplied alpha and clamped refraction UVs). */
    val water = load("water")

    /** Directional shadow-receiving lit water surface (precompiled from materials/water_lit.mat, Standard/High tiers only). */
    var waterLit: Material? = if (!shouldLoadWaterLitAtStartup(activeDeviceTier, deferOptionalMaterials)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_WATER_LIT, targetApi = targetApi)
    }
        private set

    /** Water surface seen from below (precompiled from materials/underwater.mat with premultiplied alpha). */
    val underwater = load("underwater")

    /** Procedural cloud layer on the sky dome (precompiled from materials/clouds.mat with world-domain Z-up projection & premultiplied alpha). */
    val clouds = load("clouds")

    /** Star field on the sky dome (precompiled from materials/stars.mat with world-domain depth culling). */
    val stars = load("stars")

    /** Additive pulsing 3D beacon shader (precompiled .filamat asset, with runtime compiler fallback). */
    var beacon: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("beacon")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "beacon", targetApi = targetApi)
    }
        private set

    /** Night/twilight sky aurora curtains (precompiled .filamat asset, with runtime compiler fallback). */
    var auroraSky: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AURORA_SKY)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_AURORA_SKY, targetApi = targetApi)
    }
        private set

    /** Sun/moon screen-space radial god rays (precompiled .filamat asset, with runtime compiler fallback). */
    var godRays: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_GOD_RAYS)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_GOD_RAYS, targetApi = targetApi)
    }
        private set

    /** World-space GPU precipitation volume (rain/snow/sleet) (precompiled .filamat asset, with runtime compiler fallback). */
    var weatherPrecip: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("weather_precip")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "weather_precip", targetApi = targetApi)
    }
        private set

    /** Dedicated planar mirror material (precompiled from materials/prim_mirror.mat, gated on [RenderTierPolicy.allowPlanarMirrors]). */
    var primMirror: Material? = if (!shouldLoadPrimMirrorAtStartup(activeDeviceTier, deferOptionalMaterials)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_MIRROR, targetApi = targetApi)
    }
        private set

    /** Unlit GPU GGX prefilter material for local reflection probe cubemap mips (with hardware-mip fallback). */
    var probeGgxPrefilter: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER, targetApi = targetApi)
    }
        private set

    /** Dedicated Fresnel silhouette & feet-up reveal wipe material for streaming avatars. */
    var avatarSilhouette: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("avatar_silhouette")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "avatar_silhouette", targetApi = targetApi)
    }
        private set

    /** Optional factor-based screen-space refractive PBR material (`prim_lit_refract.mat`, gated on [RenderTierPolicy.allowScreenSpaceRefraction]). */
    var primLitRefract: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT, targetApi = targetApi)
    }
        private set

    /** Optional opaque Filament subsurface avatar skin material (`avatar_skin_sss.mat`, gated on [RenderTierPolicy.allowAvatarSkinSubsurface]). */
    var avatarSkinSss: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS, targetApi = targetApi)
    }
        private set

    /** Optional masked Filament subsurface avatar skin material (`avatar_skin_sss_mask.mat`, gated on [RenderTierPolicy.allowAvatarSkinSubsurface]). */
    var avatarSkinSssMask: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK, targetApi = targetApi)
    }
        private set

    val isAvatarSkinSssReady: Boolean get() = avatarSkinSss != null

    val isAvatarSkinSssMaskReady: Boolean get() = avatarSkinSssMask != null

    private val silhouetteParamCapsCache = IdentityHashMap<Material, AvatarSilhouetteBindingLogic.SilhouetteParamCaps>()

    /**
     * Attach a background-prepared optional or tier-deferred material on the Filament main thread.
     * Returns true when a new non-null [Material] was built and bound.
     */
    fun attachOptionalMaterial(name: String, payload: PreparedMaterialPayload): Boolean {
        if (destroyed) return false
        if (!RenderTierPolicy.forTier(activeDeviceTier).isMaterialEnabled(name)) return false
        val alreadyLoaded = when (name) {
            "beacon" -> beacon != null
            RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky != null
            RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays != null
            "weather_precip" -> weatherPrecip != null
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter != null
            "avatar_silhouette" -> avatarSilhouette != null
            RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror != null
            RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit != null
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend != null
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract != null
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss != null
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask != null
            else -> return false
        }
        if (alreadyLoaded) return false
        val mat = MobileMaterialCompiler.buildPreparedMaterial(engine, payload) ?: return false
        when (name) {
            "beacon" -> beacon = mat
            RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky = mat
            RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays = mat
            "weather_precip" -> weatherPrecip = mat
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter = mat
            "avatar_silhouette" -> avatarSilhouette = mat
            RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror = mat
            RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit = mat
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend = mat
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract = mat
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss = mat
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask = mat
        }
        return true
    }

    /**
     * Returns the ordered list of optional and tier-deferred materials enabled for [tier] that
     * have not yet been loaded on this [Materials] instance.
     */
    fun missingMaterialsForTier(tier: DeviceTier): List<String> {
        if (destroyed) return emptyList()
        val loaded = buildSet {
            if (beacon != null) add("beacon")
            if (auroraSky != null) add(RenderTierPolicy.MATERIAL_AURORA_SKY)
            if (godRays != null) add(RenderTierPolicy.MATERIAL_GOD_RAYS)
            if (weatherPrecip != null) add("weather_precip")
            if (probeGgxPrefilter != null) add(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER)
            if (avatarSilhouette != null) add("avatar_silhouette")
            if (primMirror != null) add(RenderTierPolicy.MATERIAL_PRIM_MIRROR)
            if (waterLit != null) add(RenderTierPolicy.MATERIAL_WATER_LIT)
            if (primBlend2Pass != null) add(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)
            if (primLitBlend != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND)
            if (primLitBlend2Pass != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS)
            if (primLitExt != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)
            if (primLitExtMask != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)
            if (primLitExtBlend != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND)
            if (primLitExtProbe != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE)
            if (primLitExtProbeMask != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK)
            if (primLitExtProbeBlend != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND)
            if (primLitRefract != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT)
            if (avatarSkinSss != null) add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)
            if (avatarSkinSssMask != null) add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK)
        }
        return RenderTierPolicy.forTier(tier).missingEnabledMaterials(
            candidateNames = TIER_STAGEABLE_MATERIAL_NAMES,
            loadedNames = loaded,
        )
    }

    /**
     * Pre-compile the active-tier Phase 1 core Filament shader variants immediately on
     * [Material.CompilerPriorityQueue.HIGH], and enqueue loaded Phase 2 secondary variants
     * (`prim_lit_refract`, `underwater`, `god_rays`, `prim_lit_ext_probe*`) for rate-limited
     * idle-frame compilation on [Material.CompilerPriorityQueue.LOW].
     *
     * Returns the number of Phase 1 core materials scheduled immediately for background variant
     * compilation.
     */
    fun warmCoreVariants(
        handler: Handler? = null,
        ssrEnabled: Boolean = false,
        vsmEnabled: Boolean = false,
        allowTwoPassBlend: Boolean = true,
        allowShadows: Boolean = true,
        allowSkinning: Boolean = true,
        onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)? = null,
    ): Int {
        if (destroyed) return 0
        val targetNames = selectCoreWarmupMaterialNames(
            deviceTier = activeDeviceTier,
            allowTwoPassBlend = allowTwoPassBlend,
            hasPrimMirror = primMirror != null,
            hasWaterLit = waterLit != null,
            hasAvatarSkinSss = avatarSkinSss != null,
            hasAvatarSkinSssMask = avatarSkinSssMask != null,
            hasPrimLitExt = primLitExt != null,
            hasPrimLitExtMask = primLitExtMask != null,
            hasPrimLitExtBlend = primLitExtBlend != null,
        )
        val effectiveSsrEnabled = ssrEnabled && !usesLowTierLitMaterials
        var scheduled = 0
        for (name in targetNames) {
            val material = coreWarmupMaterialForName(name) ?: continue
            if (
                scheduleMaterialWarmup(
                    name = name,
                    material = material,
                    ssrEnabled = effectiveSsrEnabled,
                    vsmEnabled = vsmEnabled,
                    allowShadows = allowShadows,
                    allowSkinning = allowSkinning,
                    priorityQueue = Material.CompilerPriorityQueue.HIGH,
                    handler = handler,
                    onVariantWarmed = onVariantWarmed,
                )
            ) {
                scheduled++
            }
        }
        val secondaryNames = selectSecondaryWarmupMaterialNames(
            deviceTier = activeDeviceTier,
            hasPrimLitRefract = primLitRefract != null,
            hasUnderwater = true,
            hasGodRays = godRays != null,
            hasPrimLitExtProbe = primLitExtProbe != null,
            hasPrimLitExtProbeMask = primLitExtProbeMask != null,
            hasPrimLitExtProbeBlend = primLitExtProbeBlend != null,
        )
        for (name in secondaryNames) {
            val material = coreWarmupMaterialForName(name) ?: continue
            val _ = enqueueSecondaryMaterialWarmup(
                name = name,
                material = material,
                ssrEnabled = effectiveSsrEnabled,
                vsmEnabled = vsmEnabled,
                allowShadows = allowShadows,
                allowSkinning = allowSkinning,
                handler = handler,
                onVariantWarmed = onVariantWarmed,
            )
        }
        return scheduled
    }

    /** Whether Phase 2 secondary warmup entries are queued for idle-frame dispatch. */
    val hasPendingSecondaryWarmups: Boolean
        get() = !destroyed && warmupCoordinator.hasPendingPhase2Work

    /**
     * Drain up to [maxDispatches] queued Phase 2 secondary shader warmups on an idle frame once
     * Phase 1 finishes. Returns the number of Phase 2 compiles dispatched.
     */
    fun drainSecondaryWarmups(
        maxDispatches: Int = MaterialVariantWarmupCoordinator.DEFAULT_PHASE2_DISPATCHES_PER_IDLE_FRAME,
    ): Int {
        if (destroyed) return 0
        return warmupCoordinator.drainPhase2(maxDispatches)
    }

    private fun coreWarmupMaterialForName(name: String): Material? = when (name) {
        MATERIAL_PRIM_LIT,
        MATERIAL_PRIM_LIT_LOW,
        -> primLit

        MATERIAL_PRIM_LIT_MASK,
        MATERIAL_PRIM_LIT_MASK_LOW,
        -> primLitMask

        "prim_lit_blend" -> primLitBlend

        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass

        "prim" -> prim

        "prim_mask" -> primMask

        "prim_blend" -> primBlend

        RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass

        MATERIAL_TERRAIN,
        MATERIAL_TERRAIN_LOW,
        -> terrain

        "sky" -> sky

        "water" -> water

        RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit

        "underwater" -> underwater

        "clouds" -> clouds

        RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays

        RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror

        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt

        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask

        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend

        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe

        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask

        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend

        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract

        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss

        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask

        else -> null
    }

    /**
     * Pre-compile the targeted scene variant mask for an attached optional or tier-deferred
     * material right after [attachOptionalMaterial] succeeds.
     */
    fun warmOptionalVariant(
        name: String,
        handler: Handler? = null,
        ssrEnabled: Boolean = false,
        vsmEnabled: Boolean = false,
        allowShadows: Boolean = true,
        allowSkinning: Boolean = true,
        onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)? = null,
    ): Boolean {
        if (destroyed) return false
        val material = when (name) {
            "beacon" -> beacon
            RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky
            RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays
            "weather_precip" -> weatherPrecip
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter
            "avatar_silhouette" -> avatarSilhouette
            RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror
            RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask
            else -> null
        } ?: return false
        return scheduleMaterialWarmup(
            name = name,
            material = material,
            ssrEnabled = ssrEnabled,
            vsmEnabled = vsmEnabled,
            allowShadows = allowShadows,
            allowSkinning = allowSkinning,
            priorityQueue = MaterialVariantWarmupCoordinator.priorityQueueFor(name),
            handler = handler,
            onVariantWarmed = onVariantWarmed,
        )
    }

    /** Cancel any pending background variant warmup callbacks (safe to call repeatedly). */
    fun cancelPendingWarmups() {
        warmupCoordinator.cancelAll()
    }

    private fun scheduleMaterialWarmup(
        name: String,
        material: Material,
        ssrEnabled: Boolean,
        vsmEnabled: Boolean = false,
        allowShadows: Boolean = true,
        allowSkinning: Boolean = true,
        priorityQueue: Material.CompilerPriorityQueue = Material.CompilerPriorityQueue.HIGH,
        handler: Handler?,
        onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
    ): Boolean {
        if (destroyed) return false
        val variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(
            name = name,
            ssrEnabled = ssrEnabled,
            vsmEnabled = vsmEnabled,
            allowShadows = allowShadows,
            allowSkinning = allowSkinning,
        )
        return warmupCoordinator.schedule(
            name = name,
            variantMask = variantMask,
            phase = MaterialVariantWarmupCoordinator.WarmupPhase.forPriorityQueue(priorityQueue),
            cancelAction = { runnable -> handler?.removeCallbacks(runnable) },
            enqueueCompile = { mask, callback ->
                material.compile(priorityQueue, mask, handler, callback)
            },
            onCompleted = onVariantWarmed,
            onError = { matName, err ->
                android.util.Log.w("LinkpointMaterials", "Skipping shader variant warmup for $matName: material unavailable", err)
            },
        )
    }

    private fun enqueueSecondaryMaterialWarmup(
        name: String,
        material: Material,
        ssrEnabled: Boolean,
        vsmEnabled: Boolean = false,
        allowShadows: Boolean = true,
        allowSkinning: Boolean = true,
        handler: Handler?,
        onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
    ): Boolean {
        if (destroyed) return false
        val variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(
            name = name,
            ssrEnabled = ssrEnabled,
            vsmEnabled = vsmEnabled,
            allowShadows = allowShadows,
            allowSkinning = allowSkinning,
        )
        return warmupCoordinator.enqueuePhase2(
            name = name,
            variantMask = variantMask,
            cancelAction = { runnable -> handler?.removeCallbacks(runnable) },
            enqueueCompile = { mask, callback ->
                material.compile(Material.CompilerPriorityQueue.LOW, mask, handler, callback)
            },
            onCompleted = onVariantWarmed,
            onError = { matName, err ->
                android.util.Log.w("LinkpointMaterials", "Skipping secondary shader variant warmup for $matName: material unavailable", err)
            },
        )
    }

    /** A 1x1 white texture bound to every sampler that has no real texture, so shaders can always sample. */
    val white: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D)
        .format(Texture.InternalFormat.RGBA8).build(engine).also {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
            it.uploadImage(engine, 0, px, Texture.Format.RGBA, Texture.Type.UBYTE)
        }

    /**
     * The cubemap twin of [white] (design §6, W-3, session 209): a 1x1 white
     * cubemap bound to `uEnvironmentMap` until the reflections texture lands,
     * so the sampler is never unbound — a 2D texture cannot stand in for a
     * samplerCubemap. Never sampled while the flag is 0; the flag, not the
     * placeholder, decides the reflection source.
     */
    val whiteCubemap: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_CUBEMAP)
        .format(Texture.InternalFormat.RGBA8).build(engine).also { tex ->
            for (face in 0 until 6) {
                val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
                tex.uploadImage(engine, 0, 0, 0, face, 1, 1, 1, px, Texture.Format.RGBA, Texture.Type.UBYTE)
            }
        }
    val sampler = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT)

    /** Current hardware anisotropic filtering level applied to [sampler] (`0f..8f`). */
    var currentAnisotropy: Float = 0f
        private set

    /**
     * Update hardware anisotropic filtering on the shared repeating [sampler] (clamped to `0f..8f`)
     * and rebind active texture parameters across cached and retired [MaterialInstance]s when the
     * effective level changes.
     *
     * Returns `true` when the anisotropy level changed and active samplers were rebound.
     */
    fun setAnisotropy(level: Float): Boolean {
        if (destroyed) return false
        val applied = SamplerAnisotropyLogic.applyAnisotropy(
            currentLevel = currentAnisotropy,
            requestedLevel = level,
            textureBindings = textureBindings,
            isTextureAlive = { safeTextureNativeObject(it) != 0L },
            instanceOf = { it.instance },
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            onAnisotropyChanged = { clamped ->
                currentAnisotropy = clamped
                sampler.anisotropy = clamped
            },
            rebindSlot = { texture, slot ->
                slot.instance.setParameter(slot.textureParam, texture, sampler)
            },
        ) ?: return false
        val projTex = projectorState.currentProjectorTexture?.takeIf { safeTextureNativeObject(it) != 0L }
        if (projTex != null) {
            forEachLitAndMaskedInstance { mi ->
                if (safeMaterialNativeObject(mi) != 0L) {
                    mi.setParameter("uProjMap", projTex, sampler)
                }
            }
        }
        return applied == currentAnisotropy
    }

    /**
     * Screen-space clamp sampler for single-level offscreen targets such as
     * [RefractionPass] (`uRefractionMap`): `CLAMP_TO_EDGE` prevents refracted
     * UVs near viewport edges from wrapping to the opposite side of the screen,
     * and `LINEAR` matches a 1-level target with no mipmap chain.
     */
    val clampLinearSampler = TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE)

    /**
     * Nearest-neighbor clamp sampler for single-level depth shadow maps such as
     * [ProjectorShadowPass] (`uProjShadowMap`): `NEAREST` guarantees compatibility with
     * `DEPTH24` textures on both OpenGL ES 3.0 and Vulkan where linear depth filtering without
     * a compare mode is unsupported, while the shader performs 2x2 PCF comparison manually.
     */
    val shadowMapSampler = TextureSampler(TextureSampler.MinFilter.NEAREST, TextureSampler.MagFilter.NEAREST, TextureSampler.WrapMode.CLAMP_TO_EDGE)

    /** Trilinear clamp sampler for GGX-prefiltered local reflection probe cubemaps (`uLocalProbeMap`). */
    val cubemapClampSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )

    private enum class CacheKind {
        UNLIT,
        LIT,
        LIT_MASKED,
        LIT_BLEND,
        LIT_REFRACT,
        AVATAR_SKIN_SSS,
        AVATAR_SKIN_SSS_MASK,
        MIRROR,
        STATIC_BATCH_LIT,
        STATIC_BATCH_UNLIT,
        ;

        val isStaticBatch: Boolean
            get() = this == STATIC_BATCH_LIT || this == STATIC_BATCH_UNLIT

        val isLitMaterial: Boolean
            get() = this != UNLIT && this != STATIC_BATCH_UNLIT
    }

    private data class BoundTextureSlot(
        val instance: MaterialInstance,
        val cacheKind: CacheKind,
        val cacheKey: MaterialCacheKey?,
        val textureParam: String,
        val useFlagParam: String?,
    )

    private var cacheCaps: MaterialCacheCaps = cacheCapsFor(activeDeviceTier)

    private val instances = BoundedMaterialCache<UnlitMaterialKey, MaterialInstance>(cacheCaps.maxUnlit) { key, mi ->
        retireFromCache(CacheKind.UNLIT, key, mi, alreadyRemoved = true)
    }

    /** Lit instances are cached separately from unlit ones: [relight] must never push the
     * hand-rolled light parameters into a lit instance (it has no such parameters). */
    private val litInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLit) { key, mi ->
        retireFromCache(CacheKind.LIT, key, mi, alreadyRemoved = true)
    }

    /** Masked lit instances are cached separately from opaque lit ones: a masked
     * instance carries its own threshold and must never be shared with an opaque face. */
    private val litMaskedInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLitMasked) { key, mi ->
        retireFromCache(CacheKind.LIT_MASKED, key, mi, alreadyRemoved = true)
    }

    /** Transparent lit instances backed by `prim_lit_blend.filamat` for AlphaMode.BLEND PBR faces. */
    private val litBlendInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLitBlend) { key, mi ->
        retireFromCache(CacheKind.LIT_BLEND, key, mi, alreadyRemoved = true)
    }

    /** Refractive lit instances backed by `prim_lit_refract.filamat` for transmissive glTF PBR faces. */
    private val litRefractInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLitRefract) { key, mi ->
        retireFromCache(CacheKind.LIT_REFRACT, key, mi, alreadyRemoved = true)
    }

    /** Opaque subsurface avatar skin instances backed by `avatar_skin_sss.filamat`. */
    private val avatarSkinSssInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxAvatarSkinSss) { key, mi ->
        retireFromCache(CacheKind.AVATAR_SKIN_SSS, key, mi, alreadyRemoved = true)
    }

    /** Masked subsurface avatar skin instances backed by `avatar_skin_sss_mask.filamat`. */
    private val avatarSkinSssMaskInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxAvatarSkinSssMask) { key, mi ->
        retireFromCache(CacheKind.AVATAR_SKIN_SSS_MASK, key, mi, alreadyRemoved = true)
    }

    /** Reverse index from each bound non-placeholder [Texture] to the [MaterialInstance] slots referencing it. */
    private val textureBindings = IdentityHashMap<Texture, ArrayList<BoundTextureSlot>>()

    /** Reverse index from each [MaterialInstance] to the unique non-placeholder [Texture]s bound to it. */
    private val instanceTextures = IdentityHashMap<MaterialInstance, ArrayList<Texture>>()

    /** Instances removed from lookup maps after a bound texture changed/evicted, reclaimed once detached from all renderables. */
    private val retiredInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredLitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredLitMaskedInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredLitBlendInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredLitRefractInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredAvatarSkinSssInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredAvatarSkinSssMaskInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredUnlitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredMirrorInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val staticBatchLitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val staticBatchUnlitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val particleInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val aerialFogOnlyInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val projectorState = ProjectorUniformState<Texture>()
    private val projectorShadowScope = ProjectorShadowScopeLogic<MaterialInstance>()
    private val projectorParamCapsCache = IdentityHashMap<Material, Boolean>()
    private val shadowParamCapsCache = IdentityHashMap<Material, ProjectorShadowBindingLogic.ShadowParamCaps>()
    private val localBoxProbeState = LocalBoxProbeBindingState<Texture>()
    private val localBoxProbeBuckets = LocalBoxProbeBucketCoordinator<MaterialInstance, Texture>()
    private val localBoxProbeCapsCache = IdentityHashMap<Material, LocalBoxProbeBindingLogic.BoxProbeParamCaps>()
    private val iblDiffuseShState = IblDiffuseShBindingState()
    private val iblDiffuseShCapsCache = IdentityHashMap<Material, IblDiffuseShBindingLogic.IblDiffuseShParamCaps>()
    private val mirrorInstances = BoundedMaterialCache<MirrorMaterialKey, MaterialInstance>(cacheCaps.maxMirror) { key, mi ->
        retireMirrorInstance(key.mirrorLocalId, mi)
    }
    private val mirrorParamCapsCache = IdentityHashMap<Material, MirrorBindingLogic.MirrorParamCaps>()
    private val mirrorBindingState = PlanarMirrorBindingState<Texture>()
    private val retiredMaterials: MutableSet<Material> = Collections.newSetFromMap(IdentityHashMap())
    private val instancedTintMaterials = HashMap<String, Material>()
    private val failedInstancedTintMaterials = HashSet<String>()

    /**
     * Lazily loads a dedicated `*_instanced.filamat` bundle via [MobileMaterialCompiler.loadOrCompile]
     * when a multi-tint static hardware instancing batch needs `uUseInstanceColors` /
     * `uInstanceColors[64]`. Returns `null` if [Materials] is destroyed or the bundle is unavailable.
     */
    private fun ensureInstancedTintMaterial(assetName: String): Material? {
        if (destroyed) return null
        instancedTintMaterials[assetName]?.let { return it }
        if (assetName in failedInstancedTintMaterials) return null
        val loaded = MobileMaterialCompiler.loadOrCompile(
            engine = engine,
            context = context,
            name = assetName,
            targetApi = targetApi,
        )
        if (loaded != null) {
            instancedTintMaterials[assetName] = loaded
        } else {
            val _ = failedInstancedTintMaterials.add(assetName)
        }
        return loaded
    }

    private fun retireInstancedTintMaterial(assetName: String) {
        instancedTintMaterials.remove(assetName)?.let { mat ->
            val _ = retiredMaterials.add(mat)
        }
        val _ = failedInstancedTintMaterials.remove(assetName)
    }

    /** True when a valid planar mirror reflection texture, matrix, and active mirror ID are currently bound. */
    val hasBoundPlanarMirror: Boolean get() = mirrorBindingState.hasBoundMirror

    /** True when a valid projector depth shadow map and light-space matrix are currently bound. */
    val hasBoundProjectorShadow: Boolean get() = projectorState.hasBoundShadow

    // Cached environment fog state so unchanged fog skips uniform broadcasts across all blend/masked instances.
    private val fogStateCache = WaterFogStateCache()
    private val aerialFogStateCache = AerialFogStateCache()
    private val underwaterCausticsStateCache = UnderwaterCausticsStateCache()
    private var lastLighting: Lighting = Lighting()

    // Cached amblit state applied automatically to newly created lit/masked instances.
    private var lastAmblitReady: Boolean = false
    private var lastAmblitGrey: Float = 0f
    private val lastAmblitDir = floatArrayOf(0f, 0f, 1f)
    private var lastAmblitWeight: Float = 0f

    /** Count of retired MaterialInstances waiting for safe reclamation. */
    val retiredInstanceCount: Int get() = retiredInstances.size

    /** Count of retired Filament Material shaders waiting for zero-reference reclamation. */
    val retiredMaterialCount: Int get() = retiredMaterials.size

    private fun trackTextureBinding(
        texture: Texture?,
        mi: MaterialInstance,
        cacheKind: CacheKind,
        cacheKey: MaterialCacheKey?,
        textureParam: String,
        useFlagParam: String?,
    ) {
        if (texture == null || texture === white || texture === whiteCubemap) return
        TextureBindingIndexLogic.addBinding(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            texture = texture,
            instance = mi,
            slot = BoundTextureSlot(mi, cacheKind, cacheKey, textureParam, useFlagParam),
        )
    }

    private fun retireFromCache(
        kind: CacheKind,
        key: MaterialCacheKey?,
        mi: MaterialInstance,
        alreadyRemoved: Boolean = false,
    ) {
        if (kind.isStaticBatch || key == null) return
        if (kind == CacheKind.MIRROR) {
            val mirrorKey = key as? MirrorMaterialKey ?: return
            val removed = if (alreadyRemoved) {
                true
            } else {
                mirrorInstances.removeIfSame(mirrorKey, mi)
            }
            if (removed) {
                retireMirrorInstance(mirrorKey.mirrorLocalId, mi)
            }
            return
        }
        val removed = if (alreadyRemoved) {
            true
        } else {
            when (kind) {
                CacheKind.UNLIT -> key is UnlitMaterialKey && instances.removeIfSame(key, mi)
                CacheKind.LIT -> key is LitMaterialKey && litInstances.removeIfSame(key, mi)
                CacheKind.LIT_MASKED -> key is LitMaterialKey && litMaskedInstances.removeIfSame(key, mi)
                CacheKind.LIT_BLEND -> key is LitMaterialKey && litBlendInstances.removeIfSame(key, mi)
                CacheKind.LIT_REFRACT -> key is LitMaterialKey && litRefractInstances.removeIfSame(key, mi)
                CacheKind.AVATAR_SKIN_SSS -> key is LitMaterialKey && avatarSkinSssInstances.removeIfSame(key, mi)
                CacheKind.AVATAR_SKIN_SSS_MASK -> key is LitMaterialKey && avatarSkinSssMaskInstances.removeIfSame(key, mi)
                CacheKind.MIRROR, CacheKind.STATIC_BATCH_LIT, CacheKind.STATIC_BATCH_UNLIT -> false
            }
        }
        if (removed) {
            retiredInstances.add(mi)
            when (kind) {
                CacheKind.UNLIT -> {
                    if (key is UnlitMaterialKey && !key.hud) {
                        retiredUnlitInstances.add(mi)
                    }
                }

                CacheKind.LIT -> {
                    retiredLitInstances.add(mi)
                    unbindShadowOnRetiredInstance(mi)
                    unbindLocalBoxProbeOnRetiredInstance(mi)
                }

                CacheKind.LIT_MASKED -> {
                    retiredLitMaskedInstances.add(mi)
                    unbindShadowOnRetiredInstance(mi)
                    unbindLocalBoxProbeOnRetiredInstance(mi)
                }

                CacheKind.LIT_BLEND -> {
                    retiredLitBlendInstances.add(mi)
                    unbindShadowOnRetiredInstance(mi)
                    unbindLocalBoxProbeOnRetiredInstance(mi)
                }

                CacheKind.LIT_REFRACT -> {
                    retiredLitRefractInstances.add(mi)
                    unbindShadowOnRetiredInstance(mi)
                    unbindLocalBoxProbeOnRetiredInstance(mi)
                }

                CacheKind.AVATAR_SKIN_SSS -> {
                    retiredAvatarSkinSssInstances.add(mi)
                    unbindShadowOnRetiredInstance(mi)
                    unbindLocalBoxProbeOnRetiredInstance(mi)
                }

                CacheKind.AVATAR_SKIN_SSS_MASK -> {
                    retiredAvatarSkinSssMaskInstances.add(mi)
                    unbindShadowOnRetiredInstance(mi)
                    unbindLocalBoxProbeOnRetiredInstance(mi)
                }

                CacheKind.MIRROR -> retiredMirrorInstances.add(mi)

                CacheKind.STATIC_BATCH_LIT, CacheKind.STATIC_BATCH_UNLIT -> Unit
            }
        }
    }

    private fun unbindShadowOnRetiredInstance(mi: MaterialInstance) {
        projectorShadowScope.onInstanceRetired(mi)
        if (projectorState.hasBoundShadow && safeMaterialNativeObject(mi) != 0L) {
            applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
        }
    }

    private fun unbindLocalBoxProbeOnRetiredInstance(mi: MaterialInstance) {
        val probeId = localBoxProbeBuckets.onInstanceRetired(mi)
        if ((probeId != null || localBoxProbeState.hasBoundProbe) && safeMaterialNativeObject(mi) != 0L) {
            applyLocalBoxProbeToInstance(mi, null, null, LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND)
        }
    }

    /**
     * Retire all cached material instances isolated for [isolationKey] (typically an animated
     * prim's `localId`) into the deferred reclamation set so they are safely destroyed once
     * detached from all Filament renderables. Never retires shared (`isolationKey == 0L`) entries.
     */
    fun retireIsolated(isolationKey: Long): Int {
        if (isolationKey == 0L) return 0
        var retired = 0
        retired += instances.evictWhere { it.isolationKey == isolationKey }
        retired += litInstances.evictWhere { it.isolationKey == isolationKey }
        retired += litMaskedInstances.evictWhere { it.isolationKey == isolationKey }
        retired += litBlendInstances.evictWhere { it.isolationKey == isolationKey }
        retired += litRefractInstances.evictWhere { it.isolationKey == isolationKey }
        retired += avatarSkinSssInstances.evictWhere { it.isolationKey == isolationKey }
        retired += avatarSkinSssMaskInstances.evictWhere { it.isolationKey == isolationKey }
        retired += mirrorInstances.evictWhere { it.isolationKey == isolationKey }
        return retired
    }

    /**
     * Updates the active [DeviceTier], resizes all five Filament [MaterialInstance] caches
     * to match [RenderTierPolicy.forTier], retires shared-cache instances backed by disabled
     * materials, cancels pending warmups for disabled materials, and enqueues disabled optional
     * [Material] handles for safe deferred destruction. Unchanged tiers are no-ops.
     *
     * Must be invoked on the Filament render thread.
     */
    fun updateDeviceTier(tier: DeviceTier) {
        if (destroyed || tier == activeDeviceTier) return
        activeDeviceTier = tier
        val policy = RenderTierPolicy.forTier(tier)
        val nextCaps = cacheCapsFor(tier)
        cacheCaps = nextCaps
        resizeCaches(
            maxUnlit = nextCaps.maxUnlit,
            maxLit = nextCaps.maxLit,
            maxLitMasked = nextCaps.maxLitMasked,
            maxLitBlend = nextCaps.maxLitBlend,
            maxMirror = nextCaps.maxMirror,
            maxLitRefract = nextCaps.maxLitRefract,
            maxAvatarSkinSss = nextCaps.maxAvatarSkinSss,
            maxAvatarSkinSssMask = nextCaps.maxAvatarSkinSssMask,
        )
        if (!policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)) {
            val _ = instances.evictWhere { it.twoPassBlend }
        }
        val disabledNames = TIER_DISABLEABLE_MATERIAL_NAMES.filterNot(policy::isMaterialEnabled).toSet()
        if (disabledNames.isNotEmpty()) {
            val _ = warmupCoordinator.cancelMaterials(disabledNames)
            retireDisabledOptionalMaterials(disabledNames)
        }
        val _ = CoreLitMaterialSwapLogic.swapIfNeeded(
            currentUsesLowTier = usesLowTierLitMaterials,
            currentGeneration = coreLitMaterialGeneration,
            targetTier = tier,
            currentPrimLit = primLit,
            currentPrimLitMask = primLitMask,
            currentTerrain = terrain,
            cancelWarmups = { outgoingNames ->
                val _ = warmupCoordinator.cancelMaterials(outgoingNames)
            },
            loadMaterial = ::load,
            evictLitCaches = {
                litInstances.evictAll()
                litMaskedInstances.evictAll()
            },
            retireMaterial = { outgoing ->
                val _ = retiredMaterials.add(outgoing)
            },
            onSwapped = { nextUsesLowTier, nextGeneration, nextPrimLit, nextPrimLitMask, nextTerrain ->
                if (nextUsesLowTier != usesLowTierLitMaterials) {
                    val outgoingPrimLitInstanced = if (usesLowTierLitMaterials) {
                        MATERIAL_PRIM_LIT_LOW_INSTANCED
                    } else {
                        MATERIAL_PRIM_LIT_INSTANCED
                    }
                    val outgoingPrimLitMaskInstanced = if (usesLowTierLitMaterials) {
                        MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED
                    } else {
                        MATERIAL_PRIM_LIT_MASK_INSTANCED
                    }
                    retireInstancedTintMaterial(outgoingPrimLitInstanced)
                    retireInstancedTintMaterial(outgoingPrimLitMaskInstanced)
                }
                primLit = nextPrimLit
                primLitMask = nextPrimLitMask
                terrain = nextTerrain
                usesLowTierLitMaterials = nextUsesLowTier
                coreLitMaterialGeneration = nextGeneration
            },
        )
    }

    private fun retireDisabledOptionalMaterials(disabledNames: Set<String>) {
        if (RenderTierPolicy.MATERIAL_AURORA_SKY in disabledNames) {
            auroraSky?.let { retiredMaterials.add(it) }
            auroraSky = null
        }
        if (RenderTierPolicy.MATERIAL_GOD_RAYS in disabledNames) {
            godRays?.let { retiredMaterials.add(it) }
            godRays = null
        }
        if (RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER in disabledNames) {
            probeGgxPrefilter?.let { retiredMaterials.add(it) }
            probeGgxPrefilter = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_MIRROR in disabledNames) {
            primMirror?.let { retiredMaterials.add(it) }
            primMirror = null
        }
        if (RenderTierPolicy.MATERIAL_WATER_LIT in disabledNames) {
            waterLit?.let { retiredMaterials.add(it) }
            waterLit = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in disabledNames) {
            primBlend2Pass?.let { retiredMaterials.add(it) }
            primBlend2Pass = null
            retireInstancedTintMaterial(MATERIAL_PRIM_BLEND_2PASS_INSTANCED)
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in disabledNames) {
            primLitBlend?.let { retiredMaterials.add(it) }
            primLitBlend = null
            retireInstancedTintMaterial(MATERIAL_PRIM_LIT_BLEND_INSTANCED)
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in disabledNames) {
            primLitBlend2Pass?.let { retiredMaterials.add(it) }
            primLitBlend2Pass = null
            retireInstancedTintMaterial(MATERIAL_PRIM_LIT_BLEND_2PASS_INSTANCED)
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT in disabledNames) {
            val _ = litInstances.evictWhere { it.useExtendedPbr }
            primLitExt?.let { retiredMaterials.add(it) }
            primLitExt = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK in disabledNames) {
            val _ = litMaskedInstances.evictWhere { it.useExtendedPbr }
            primLitExtMask?.let { retiredMaterials.add(it) }
            primLitExtMask = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND in disabledNames) {
            val _ = litBlendInstances.evictWhere { it.useExtendedPbr }
            primLitExtBlend?.let { retiredMaterials.add(it) }
            primLitExtBlend = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE in disabledNames) {
            val _ = litInstances.evictWhere { it.useExtendedPbrProbe }
            primLitExtProbe?.let { retiredMaterials.add(it) }
            primLitExtProbe = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK in disabledNames) {
            val _ = litMaskedInstances.evictWhere { it.useExtendedPbrProbe }
            primLitExtProbeMask?.let { retiredMaterials.add(it) }
            primLitExtProbeMask = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND in disabledNames) {
            val _ = litBlendInstances.evictWhere { it.useExtendedPbrProbe }
            primLitExtProbeBlend?.let { retiredMaterials.add(it) }
            primLitExtProbeBlend = null
        }
        if (RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT in disabledNames) {
            primLitRefract?.let { retiredMaterials.add(it) }
            primLitRefract = null
        }
        if (RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS in disabledNames) {
            avatarSkinSss?.let { retiredMaterials.add(it) }
            avatarSkinSss = null
        }
        if (RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK in disabledNames) {
            avatarSkinSssMask?.let { retiredMaterials.add(it) }
            avatarSkinSssMask = null
        }
    }

    private fun retireMirrorInstance(mirrorLocalId: Long, mi: MaterialInstance) {
        if (safeMaterialNativeObject(mi) != 0L) {
            applyMirrorToInstance(mi, null, null, mirrorBindingState.currentStrength, 0f)
        }
        retiredInstances.add(mi)
        retiredMirrorInstances.add(mi)
        if (mirrorInstances.entries.none { it.key.mirrorLocalId == mirrorLocalId }) {
            mirrorBindingState.onMirrorRetired(mirrorLocalId)
        }
    }

    /**
     * Retire all cached planar mirror [MaterialInstance]s for [mirrorLocalId] into [retiredInstances]
     * so [reclaimUnusedRetired] destroys them safely once detached from all Filament renderables.
     * Unbinds any live planar mirror texture on retired instances first so resizing or releasing
     * the offscreen mirror target never leaves a dangling texture reference.
     */
    fun retireMirror(mirrorLocalId: Long): Boolean = mirrorInstances.evictWhere { it.mirrorLocalId == mirrorLocalId } > 0

    /**
     * Resize all five Filament [MaterialInstance] caches to match a new [app.linkpoint.viewer.MemoryBudgetProfile]
     * and retire excess oldest instances for safe reclamation by [reclaimUnusedRetired].
     *
     * Must be invoked on the Filament render thread.
     */
    fun resizeCaches(
        maxUnlit: Int,
        maxLit: Int,
        maxLitMasked: Int,
        maxLitBlend: Int,
        maxMirror: Int = cacheCapsFor(activeDeviceTier).maxMirror,
        maxLitRefract: Int = cacheCapsFor(activeDeviceTier).maxLitRefract,
        maxAvatarSkinSss: Int = cacheCapsFor(activeDeviceTier).maxAvatarSkinSss,
        maxAvatarSkinSssMask: Int = cacheCapsFor(activeDeviceTier).maxAvatarSkinSssMask,
    ) {
        val clamped = clampCacheCaps(
            deviceTier = activeDeviceTier,
            maxUnlit = maxUnlit,
            maxLit = maxLit,
            maxLitMasked = maxLitMasked,
            maxLitBlend = maxLitBlend,
            maxMirror = maxMirror,
            maxLitRefract = maxLitRefract,
            maxAvatarSkinSss = maxAvatarSkinSss,
            maxAvatarSkinSssMask = maxAvatarSkinSssMask,
        )
        cacheCaps = clamped
        instances.resize(clamped.maxUnlit)
        litInstances.resize(clamped.maxLit)
        litMaskedInstances.resize(clamped.maxLitMasked)
        litBlendInstances.resize(clamped.maxLitBlend)
        litRefractInstances.resize(clamped.maxLitRefract)
        avatarSkinSssInstances.resize(clamped.maxAvatarSkinSss)
        avatarSkinSssMaskInstances.resize(clamped.maxAvatarSkinSssMask)
        mirrorInstances.resize(clamped.maxMirror)
    }

    /**
     * Evict cached [MaterialInstance] entries into the retired set so [reclaimUnusedRetired]
     * can safely destroy those no longer bound to any live world or HUD renderable.
     *
     * Must be invoked on the Filament render thread.
     */
    fun trimCaches(aggressive: Boolean) {
        if (aggressive) {
            instances.evictAll()
            litInstances.evictAll()
            litMaskedInstances.evictAll()
            litBlendInstances.evictAll()
            litRefractInstances.evictAll()
            avatarSkinSssInstances.evictAll()
            avatarSkinSssMaskInstances.evictAll()
            mirrorInstances.evictAll()
        } else {
            instances.evictOldestTo(instances.maxEntries / 2)
            litInstances.evictOldestTo(litInstances.maxEntries / 2)
            litMaskedInstances.evictOldestTo(litMaskedInstances.maxEntries / 2)
            litBlendInstances.evictOldestTo(litBlendInstances.maxEntries / 2)
            litRefractInstances.evictOldestTo(litRefractInstances.maxEntries / 2)
            avatarSkinSssInstances.evictOldestTo(avatarSkinSssInstances.maxEntries / 2)
            avatarSkinSssMaskInstances.evictOldestTo(avatarSkinSssMaskInstances.maxEntries / 2)
            mirrorInstances.evictOldestTo(mirrorInstances.maxEntries / 2)
        }
    }

    /**
     * Safely destroy retired [MaterialInstance] objects that are no longer referenced by any live
     * renderable primitive in [activeNativeObjects] (matched by Filament native pointer `Long`,
     * because `RenderableManager.getMaterialInstanceAt` returns fresh Java wrapper objects),
     * preventing native heap growth across long sessions with texture eviction or preview-mip
     * promotion. Also destroys any retired [Material] shaders once zero live or retired
     * [MaterialInstance]s (and no active `defaultInstance` bindings) reference them.
     */
    fun reclaimUnusedRetired(activeNativeObjects: Set<Long>): Int {
        if (retiredInstances.isEmpty() && retiredMaterials.isEmpty()) return 0
        var reclaimed = 0
        if (retiredInstances.isNotEmpty()) {
            val removedInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
            reclaimed += MaterialRetirementLogic.reclaimUnused(
                retired = retiredInstances,
                activeNativeObjects = activeNativeObjects,
                nativeObjectOf = ::safeMaterialNativeObject,
                onRemoveRetired = { mi ->
                    retiredLitInstances.remove(mi)
                    retiredLitMaskedInstances.remove(mi)
                    retiredLitBlendInstances.remove(mi)
                    retiredLitRefractInstances.remove(mi)
                    retiredAvatarSkinSssInstances.remove(mi)
                    retiredAvatarSkinSssMaskInstances.remove(mi)
                    retiredUnlitInstances.remove(mi)
                    retiredMirrorInstances.remove(mi)
                    removedInstances.add(mi)
                },
                onDestroy = { mi ->
                    // Issue #71: destroyMaterialInstance throws IllegalArgumentException
                    // when the instance is still bound to a renderable the active-set
                    // scan did not enumerate. Never let that kill the frame — keep the
                    // instance retired and retry once it detaches.
                    try {
                        if (safeMaterialNativeObject(mi) != 0L) {
                            engine.destroyMaterialInstance(mi)
                        }
                        true
                    } catch (e: IllegalArgumentException) {
                        if (!loggedRetiredDestroyRefusal) {
                            loggedRetiredDestroyRefusal = true
                            android.util.Log.w(
                                "LinkpointMaterials",
                                "Retired MaterialInstance still in use; keeping it retired for a later pass",
                                e,
                            )
                        }
                        false
                    }
                },
            )
            TextureBindingIndexLogic.removeInstances(
                textureBindings = textureBindings,
                instanceTextures = instanceTextures,
                removedInstances = removedInstances,
                instanceOf = { it.instance },
            )
        }
        if (retiredMaterials.isNotEmpty()) {
            val allKnownInstances = ArrayList<MaterialInstance>(
                instances.size +
                    litInstances.size +
                    litMaskedInstances.size +
                    litBlendInstances.size +
                    litRefractInstances.size +
                    avatarSkinSssInstances.size +
                    avatarSkinSssMaskInstances.size +
                    mirrorInstances.size +
                    staticBatchLitInstances.size +
                    staticBatchUnlitInstances.size +
                    retiredInstances.size +
                    2,
            )
            allKnownInstances.addAll(instances.values)
            allKnownInstances.addAll(litInstances.values)
            allKnownInstances.addAll(litMaskedInstances.values)
            allKnownInstances.addAll(litBlendInstances.values)
            allKnownInstances.addAll(litRefractInstances.values)
            allKnownInstances.addAll(avatarSkinSssInstances.values)
            allKnownInstances.addAll(avatarSkinSssMaskInstances.values)
            allKnownInstances.addAll(mirrorInstances.values)
            allKnownInstances.addAll(staticBatchLitInstances)
            allKnownInstances.addAll(staticBatchUnlitInstances)
            allKnownInstances.addAll(retiredInstances)
            terrainInstance?.let { allKnownInstances.add(it) }
            unlitTerrainInstance?.let { allKnownInstances.add(it) }
            val _ = MaterialRetirementLogic.reclaimUnusedMaterials(
                retiredMaterials = retiredMaterials,
                activeNativeObjects = activeNativeObjects,
                liveAndRetiredInstances = allKnownInstances,
                materialNativeObjectOf = ::safeMaterialObjectNativeHandle,
                defaultInstanceNativeObjectOf = { mat ->
                    try {
                        safeMaterialNativeObject(mat.defaultInstance)
                    } catch (_: IllegalStateException) {
                        0L
                    }
                },
                instanceNativeObjectOf = ::safeMaterialNativeObject,
                materialOfInstance = { mi ->
                    try {
                        mi.material
                    } catch (_: IllegalStateException) {
                        null
                    }
                },
                onRemoveRetired = { mat ->
                    mirrorParamCapsCache.remove(mat)
                    shadowParamCapsCache.remove(mat)
                    localBoxProbeCapsCache.remove(mat)
                    iblDiffuseShCapsCache.remove(mat)
                },
                onDestroy = { mat ->
                    try {
                        if (safeMaterialObjectNativeHandle(mat) != 0L) {
                            engine.destroyMaterial(mat)
                        }
                        true
                    } catch (e: IllegalArgumentException) {
                        android.util.Log.w(
                            "LinkpointMaterials",
                            "Retired Material still has live references; keeping it retired for a later pass",
                            e,
                        )
                        false
                    } catch (e: IllegalStateException) {
                        android.util.Log.w(
                            "LinkpointMaterials",
                            "Retired Material unavailable during deferred destroy; keeping it retired for a later pass",
                            e,
                        )
                        false
                    }
                },
            )
        }
        return reclaimed
    }

    private var loggedRetiredDestroyRefusal = false

    private fun validBindableTexture(texture: Texture?): Texture? = texture?.takeIf {
        safeTextureNativeObject(it) != 0L && !isTexturePendingDestroy(it)
    }

    /**
     * Rebind every cached/retired [MaterialInstance] sampler that currently references [oldTexture]
     * to [replacement] (or [white] when evicted) BEFORE `engine.destroyTexture(oldTexture)` runs.
     *
     * Filament 1.81's `FMaterialInstance::commit()` validates every bound sampler on dirty/rendered
     * instances and aborts with `SIGABRT` if any sampler holds a destroyed texture handle.
     */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode = false)
    }

    fun onBeforeDestroyTexture(
        oldTexture: Texture,
        replacement: Texture?,
        replacementRequiresShaderSrgbDecode: Boolean,
        replacementIsRg8: Boolean = false,
    ) {
        val validReplacement = validBindableTexture(replacement)
        val target = validReplacement ?: white
        val slots = TextureBindingIndexLogic.removeTexture(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            texture = oldTexture,
            instanceOf = { it.instance },
        )
        TextureRebindLogic.rebindSlots(
            slots = slots,
            hasReplacement = validReplacement != null && validReplacement !== white && validReplacement !== whiteCubemap,
            instanceOf = { it.instance },
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            rebindSlot = { slot ->
                slot.instance.setParameter(slot.textureParam, target, sampler)
                val updatedUseFlag = TextureRebindLogic.resolveRebindUseFlag(
                    hasReplacement = validReplacement != null,
                    isLitMaterial = slot.cacheKind.isLitMaterial,
                    useFlagParam = slot.useFlagParam,
                    replacementRequiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
                    replacementIsRg8 = replacementIsRg8,
                )
                if (updatedUseFlag != null && slot.useFlagParam != null) {
                    slot.instance.setParameter(slot.useFlagParam, updatedUseFlag)
                }
            },
            trackReplacement = { slot ->
                trackTextureBinding(validReplacement, slot.instance, slot.cacheKind, slot.cacheKey, slot.textureParam, slot.useFlagParam)
            },
            retireSlot = { slot ->
                if (!slot.cacheKind.isStaticBatch) {
                    // Evict stale key embedding oldTexture.nativeObject to prevent ABA collisions on address reuse.
                    retireFromCache(slot.cacheKind, slot.cacheKey, slot.instance)
                }
            },
        )
        if (projectorState.currentProjectorTexture === oldTexture) {
            val shadowDisableDelta = if (validReplacement == null && projectorState.hasBoundShadow) {
                ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE
            } else {
                ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
            }
            forEachLitAndMaskedInstance { mi ->
                if (safeMaterialNativeObject(mi) != 0L) {
                    mi.setParameter("uProjMap", target, sampler)
                    if (validReplacement == null) {
                        mi.setParameter("uUseProjector", 0f)
                        mi.setParameter("uUseProjector1", 0f)
                        if (shadowDisableDelta.hasChanges) {
                            applyProjectorShadowToInstance(mi, null, null, shadowDisableDelta)
                        }
                    } else {
                        mi.setParameter(
                            "uUseProjector",
                            TextureRebindLogic.resolveLitColorUseFlag(
                                hasTexture = true,
                                requiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
                            ),
                        )
                    }
                }
            }
            if (validReplacement == null) {
                projectorShadowScope.clear()
            }
            projectorState.onProjectorTextureReplaced(validReplacement, replacementRequiresShaderSrgbDecode)
        }
        if (projectorState.currentProjectorTexture1 === oldTexture) {
            val downgradeSlot1Shadow = validReplacement == null && projectorState.currentShadowActiveSlotCount >= 2
            val sharesSlot0Gobo = validReplacement != null && validReplacement === projectorState.currentProjectorTexture
            val replacementSlot1Flag = if (sharesSlot0Gobo) {
                TextureRebindLogic.resolveLitColorUseFlag(
                    hasTexture = true,
                    requiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
                )
            } else {
                3f
            }
            forEachLitAndMaskedInstance { mi ->
                if (safeMaterialNativeObject(mi) != 0L) {
                    if (validReplacement == null) {
                        mi.setParameter("uUseProjector1", 0f)
                        if (downgradeSlot1Shadow &&
                            projectorShadowScope.isInstanceSynced(mi) &&
                            shadowParamCapsFor(mi.material).hasShadowMapParams
                        ) {
                            mi.setParameter(ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP, 1f)
                        }
                    } else {
                        mi.setParameter("uUseProjector1", replacementSlot1Flag)
                    }
                }
            }
            projectorState.onProjectorTexture1Replaced(validReplacement, replacementRequiresShaderSrgbDecode)
        }
        if (projectorState.currentProjectorShadowTexture === oldTexture) {
            bindProjectorShadowMap(null, null)
        }
        if (localBoxProbeState.currentTexture === oldTexture) {
            unbindLocalBoxProbeToWhiteCubemap()
        } else if (localBoxProbeBuckets.referencesAny(listOf(oldTexture))) {
            unbindLocalBoxProbeIfRetiring(listOf(oldTexture))
        }
    }

    private var terrainInstance: MaterialInstance? = null
    private var unlitTerrainInstance: MaterialInstance? = null

    /** Shared lit terrain [MaterialInstance], or null when terrain is unlit or unregistered. */
    val terrainMaterialInstance: MaterialInstance? get() = terrainInstance

    /**
     * Register the shared lit terrain [MaterialInstance] so [reproject], [reamblit], [refog],
     * and [onBeforeDestroyTexture] keep terrain projector, amblit, and underwater-fog uniforms
     * synchronized with the rest of the lit world.
     */
    fun registerTerrainInstance(mi: MaterialInstance) {
        terrainInstance = mi
        mi.setParameter("uUseProjector", 0f)
        mi.setParameter("uProjMap", white, sampler)
        mi.setParameter("uUseProjector1", 0f)
        applyProjectorShadowToInstance(mi, null, null)
        mi.setParameter("uAmblitGrey", 0f)
        mi.setParameter("uAmblitLightDir", 0f, 0f, 1f)
        mi.setParameter("uAmblitWeight", 0f)
        mi.setParameter("uWaterFogColor", 0f, 0f, 0f)
        mi.setParameter("uWaterFogDensity", 0f)
        mi.setParameter("uWaterFogKS", 1f)
        mi.setParameter("uWaterHeight", -1e6f)
        if (mi.material.hasParameter("uAerialFogParams")) {
            mi.setParameter("uAerialFogParams", 0f, 0f, 36f, 0f)
            mi.setParameter("uAerialFogColor", 0f, 0f, 0f)
            mi.setParameter("uAerialFogInscatterColor", 0f, 0f, 0f)
            mi.setParameter("uAerialFogLightDirPower", 0f, 0f, 1f, 6.5f)
        }
        applyCachedLitGlobals(mi, includeFog = true)
    }

    /** Unregister the terrain [MaterialInstance] prior to destroying it. */
    fun unregisterTerrainInstance(mi: MaterialInstance) {
        if (terrainInstance === mi) {
            terrainInstance = null
        }
        projectorShadowScope.onInstanceRetired(mi)
    }

    /**
     * Unregister a replaced lit terrain [MaterialInstance] and enqueue it in [retiredInstances]
     * so [reclaimUnusedRetired] destroys it safely once detached from all terrain chunks.
     */
    fun retireTerrainInstance(mi: MaterialInstance) {
        unregisterTerrainInstance(mi)
        val _ = retiredInstances.add(mi)
    }

    /**
     * Create a caller-owned unlit opaque [MaterialInstance] (`prim.mat`) for software OpenGL ES
     * terrain chunks. Unlike [face], the returned instance is NOT inserted into [instances] and
     * cannot be evicted or destroyed by [trimCaches] or [reclaimUnusedRetired]; the caller owns
     * its lifetime and must unregister and destroy it in [TerrainRenderer.destroy].
     */
    fun createUnlitTerrainInstance(
        colorR: Float = 0.45f,
        colorG: Float = 0.52f,
        colorB: Float = 0.36f,
        colorA: Float = 1f,
        light: Lighting = lastLighting,
        outputLinear: Boolean = false,
    ): MaterialInstance = prim.createInstance().also { mi ->
        applyUnlitTerrainBaseParams(
            colorR = colorR,
            colorG = colorG,
            colorB = colorB,
            colorA = colorA,
            outputLinear = outputLinear,
            setFloat = { name, value -> mi.setParameter(name, value) },
            setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
            setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
            setFallbackSampler = { name -> mi.setParameter(name, white, sampler) },
        )
        mi.setDoubleSided(false)
        applyLight(mi, light)
        applyCachedWorldFog(mi)
    }

    /** Register a caller-owned unlit terrain [MaterialInstance] so [relight], [refog], and [reaerialFog] keep it in sync. */
    fun registerUnlitTerrainInstance(mi: MaterialInstance) {
        unlitTerrainInstance = mi
        applyLight(mi, lastLighting)
        applyCachedWorldFog(mi)
    }

    /** Unregister the caller-owned unlit terrain [MaterialInstance] prior to destroying it. */
    fun unregisterUnlitTerrainInstance(mi: MaterialInstance) {
        if (unlitTerrainInstance === mi) {
            unlitTerrainInstance = null
        }
    }

    /**
     * Duplicate [template] for static hardware instancing with per-instance tinting enabled,
     * copying all active texture sampler bindings (and any per-probe local box probe bucket
     * membership for lit clones) and registering the clone in [Materials]'s static batch lifecycle
     * registries in one atomic step.
     *
     * Callers own the returned [MaterialInstance] and must call [unregisterStaticBatchInstance]
     * before destroying it.
     */
    fun duplicateStaticBatchInstance(
        template: MaterialInstance,
        isLit: Boolean,
    ): MaterialInstance {
        val cloneCacheKind = if (isLit) CacheKind.STATIC_BATCH_LIT else CacheKind.STATIC_BATCH_UNLIT
        return StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
            template = template,
            isLit = isLit,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLitInstances,
            staticBatchUnlitInstances = staticBatchUnlitInstances,
            duplicate = { MaterialInstance.duplicate(it) },
            enableInstanceColors = { it.setParameter("uUseInstanceColors", 1f) },
            instanceOf = { it.instance },
            cloneSlot = { slot, target ->
                BoundTextureSlot(
                    instance = target,
                    cacheKind = cloneCacheKind,
                    cacheKey = null,
                    textureParam = slot.textureParam,
                    useFlagParam = slot.useFlagParam,
                )
            },
            onRegisteredLit = { mi, localProbeId ->
                applyCachedLitGlobals(mi, includeFog = true, localProbeId = localProbeId)
            },
            onRegisteredUnlit = { mi ->
                applyLight(mi, lastLighting)
                applyCachedWorldFog(mi)
            },
        )
    }

    /**
     * Register a batch-owned lit [MaterialInstance] duplicated for static hardware instancing so
     * global fog, aerial fog, amblit, local probe, diffuse SH, and projector updates stay in sync.
     */
    fun registerStaticBatchLitInstance(mi: MaterialInstance, localProbeId: Long = 0L) {
        val _ = staticBatchLitInstances.add(mi)
        applyCachedLitGlobals(mi, includeFog = true, localProbeId = localProbeId)
    }

    /**
     * Register a batch-owned unlit [MaterialInstance] duplicated for static hardware instancing so
     * [relight], [refog], and [reaerialFog] keep it in sync.
     */
    fun registerStaticBatchUnlitInstance(mi: MaterialInstance) {
        val _ = staticBatchUnlitInstances.add(mi)
        applyLight(mi, lastLighting)
        applyCachedWorldFog(mi)
    }

    /** Unregister a batch-owned static instancing [MaterialInstance] prior to destroying it. */
    fun unregisterStaticBatchInstance(mi: MaterialInstance) {
        StaticBatchMaterialLifecycleLogic.unregister(
            instance = mi,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLitInstances,
            staticBatchUnlitInstances = staticBatchUnlitInstances,
            instanceOf = { it.instance },
            onUnregistered = { projectorShadowScope.onInstanceRetired(it) },
        )
    }

    /** Register an active particle [MaterialInstance] so [refog] and [reaerialFog] keep it in sync. */
    fun registerParticleInstance(mi: MaterialInstance) {
        val _ = particleInstances.add(mi)
        applyCachedWorldFog(mi)
    }

    /** Unregister an active particle [MaterialInstance] prior to destroying it. */
    fun unregisterParticleInstance(mi: MaterialInstance) {
        val _ = particleInstances.remove(mi)
    }

    /**
     * Register a caller-owned world [MaterialInstance] (such as a water-prim wall using `prim_blend`)
     * that manages its own water fog but needs live region aerial fog updates from [reaerialFog].
     */
    fun registerAerialFogOnlyInstance(mi: MaterialInstance) {
        val _ = aerialFogOnlyInstances.add(mi)
        applyCachedAerialFog(mi)
    }

    /** Unregister an aerial-fog-only [MaterialInstance] prior to destroying it. */
    fun unregisterAerialFogOnlyInstance(mi: MaterialInstance) {
        val _ = aerialFogOnlyInstances.remove(mi)
    }

    /** Bind the currently cached aerial perspective uniforms (or neutral zero-density fog if not yet ready). */
    fun applyCachedAerialFog(mi: MaterialInstance) {
        if (aerialFogStateCache.ready) {
            applyAerialFogParams(mi)
        } else {
            applyNeutralAerialFogParams(mi)
        }
    }

    private fun applyCachedWorldFog(mi: MaterialInstance) {
        UnlitAndParticleFogBindingLogic.bindCachedWorldFog(
            instance = mi,
            waterFog = fogStateCache,
            aerialFog = aerialFogStateCache,
            applyWaterFog = ::applyPrimWaterFog,
            applyAerialFog = ::applyAerialFogParams,
        )
    }

    private inline fun forEachActiveLitPrimInstance(action: (MaterialInstance) -> Unit) {
        MaterialBroadcastScopeLogic.forEachActiveLitPrimTarget(
            lit = litInstances.values,
            litMasked = litMaskedInstances.values,
            litBlend = litBlendInstances.values,
            litRefract = litRefractInstances.values,
            avatarSkinSss = avatarSkinSssInstances.values,
            avatarSkinSssMask = avatarSkinSssMaskInstances.values,
            staticBatchLit = staticBatchLitInstances,
            isAlive = { safeMaterialNativeObject(it) != 0L },
            action = action,
        )
    }

    private inline fun forEachActiveLitAndMaskedInstance(action: (MaterialInstance) -> Unit) {
        MaterialBroadcastScopeLogic.forEachActiveLitAndMaskedTarget(
            lit = litInstances.values,
            litMasked = litMaskedInstances.values,
            litBlend = litBlendInstances.values,
            litRefract = litRefractInstances.values,
            avatarSkinSss = avatarSkinSssInstances.values,
            avatarSkinSssMask = avatarSkinSssMaskInstances.values,
            staticBatchLit = staticBatchLitInstances,
            terrain = terrainInstance,
            isAlive = { safeMaterialNativeObject(it) != 0L },
            action = action,
        )
    }

    private inline fun forEachRetiredLitPrimInstance(action: (MaterialInstance) -> Unit) {
        for (mi in retiredLitInstances) action(mi)
        for (mi in retiredLitMaskedInstances) action(mi)
        for (mi in retiredLitBlendInstances) action(mi)
        for (mi in retiredLitRefractInstances) action(mi)
        for (mi in retiredAvatarSkinSssInstances) action(mi)
        for (mi in retiredAvatarSkinSssMaskInstances) action(mi)
    }

    private inline fun forEachLitPrimInstance(action: (MaterialInstance) -> Unit) {
        forEachActiveLitPrimInstance(action)
        forEachRetiredLitPrimInstance(action)
    }

    private inline fun forEachLitAndMaskedInstance(action: (MaterialInstance) -> Unit) {
        forEachLitPrimInstance(action)
        terrainInstance?.let { mi ->
            if (safeMaterialNativeObject(mi) != 0L) action(mi)
        }
    }

    private fun activeLitAndMaskedIterable(): Iterable<MaterialInstance> = sequence {
        yieldAll(litInstances.values)
        yieldAll(litMaskedInstances.values)
        yieldAll(litBlendInstances.values)
        yieldAll(litRefractInstances.values)
        yieldAll(avatarSkinSssInstances.values)
        yieldAll(avatarSkinSssMaskInstances.values)
        for (mi in staticBatchLitInstances) {
            if (safeMaterialNativeObject(mi) != 0L) yield(mi)
        }
        terrainInstance?.let { mi ->
            if (safeMaterialNativeObject(mi) != 0L) yield(mi)
        }
    }.asIterable()

    private fun retiredLitIterable(): Iterable<MaterialInstance> = sequence {
        yieldAll(retiredLitInstances)
        yieldAll(retiredLitMaskedInstances)
        yieldAll(retiredLitBlendInstances)
        yieldAll(retiredLitRefractInstances)
        yieldAll(retiredAvatarSkinSssInstances)
        yieldAll(retiredAvatarSkinSssMaskInstances)
    }.asIterable()

    private fun isActiveLitPoolInstance(mi: MaterialInstance): Boolean = mi !in retiredLitInstances &&
        mi !in retiredLitMaskedInstances &&
        mi !in retiredLitBlendInstances &&
        mi !in retiredLitRefractInstances &&
        mi !in retiredAvatarSkinSssInstances &&
        mi !in retiredAvatarSkinSssMaskInstances &&
        mi !in retiredInstances

    /** A shared material instance for one face appearance (colour, glow, texture, transform, PBR base color, KHR UV transform, mask cutoff, and culling). */
    fun face(
        app: FaceAppearance,
        texture: Texture?,
        blend: Boolean,
        light: Lighting,
        doubleSided: Boolean = false,
        isolationKey: Long = 0L,
        outputLinear: Boolean = true,
        hud: Boolean = false,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        masked: Boolean = false,
        cutoff: Float = 0.5f,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        allowTwoPassBlend: Boolean = true,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        stripTint: Boolean = false,
    ): MaterialInstance {
        val validTex = validBindableTexture(texture)
        val baseNeedsSrgbDecode = validTex != null && baseTextureRequiresShaderSrgbDecode
        val validEmissive = validBindableTexture(emissiveTexture)
        val emissiveNeedsSrgbDecode = validEmissive != null && emissiveTextureRequiresShaderSrgbDecode
        val k = khr ?: TextureTransform()
        val ke = emissiveKhr ?: TextureTransform()
        val twoPassMaterial = primBlend2Pass
        val useTwoPass = blend && !masked && !hud && doubleSided && allowTwoPassBlend && twoPassMaterial != null
        val standardMaterial = when {
            masked -> primMask
            useTwoPass -> twoPassMaterial
            blend -> primBlend
            else -> prim
        }
        val instancedBaseName = when {
            masked -> "prim_mask"
            useTwoPass -> RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS
            blend -> "prim_blend"
            else -> "prim"
        }
        val instancedMaterial = if (stripTint && !hud) {
            resolveInstancedTintMaterialName(instancedBaseName, activeDeviceTier)?.let { ensureInstancedTintMaterial(it) }
        } else {
            null
        }
        val useInstancedTint = instancedMaterial != null
        val effectiveStripTint = stripTint && useInstancedTint
        val baseMaterial = instancedMaterial ?: standardMaterial
        val key = UnlitMaterialKey.of(
            app = app,
            textureNative = safeTextureNativeObject(validTex),
            blend = blend,
            doubleSided = doubleSided,
            twoPassBlend = useTwoPass,
            outputLinear = outputLinear,
            hud = hud,
            isolationKey = isolationKey,
            pbr = pbr,
            khrBase = k,
            masked = masked,
            cutoff = cutoff,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureNative = safeTextureNativeObject(validEmissive),
            khrEmissive = ke,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            stripTint = effectiveStripTint,
            instancedTint = useInstancedTint,
        )
        return instances.getOrPut(key) {
            baseMaterial.createInstance().also { mi ->
                mi.setParameter("uColor", key.colorR, key.colorG, key.colorB, key.colorA)
                mi.setParameter(
                    "uBaseColorFactor",
                    key.baseColorR,
                    key.baseColorG,
                    key.baseColorB,
                    key.baseColorA,
                )
                mi.setParameter("uGlow", app.glow)
                mi.setParameter("uFullbright", resolveUnlitFullbright(hud = hud, fullbright = app.fullbright, unlit = pbr?.unlit == true))
                mi.setParameter(
                    "uUseTexture",
                    TextureRebindLogic.resolveLitColorUseFlag(
                        hasTexture = validTex != null,
                        requiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    ),
                )
                mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
                mi.setParameter("uRotation", app.rotation)
                mi.setParameter("uKhrXform", k.offsetU, k.offsetV, k.scaleU, k.scaleV)
                mi.setParameter("uKhrRotation", k.rotation)
                mi.setParameter("uOutputLinear", if (outputLinear) 1f else 0f)
                mi.setParameter("uTexture", validTex ?: white, sampler)
                mi.setParameter("uEmissive", key.emissiveR, key.emissiveG, key.emissiveB)
                mi.setParameter(
                    "uUseEmissiveMap",
                    TextureRebindLogic.resolveLitColorUseFlag(
                        hasTexture = validEmissive != null,
                        requiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                    ),
                )
                mi.setParameter("uKhrEmissiveXform", ke.offsetU, ke.offsetV, ke.scaleU, ke.scaleV)
                mi.setParameter("uKhrEmissiveRotation", ke.rotation)
                mi.setParameter("uEmissiveMap", validEmissive ?: white, sampler)
                if (!useTwoPass) {
                    mi.setDoubleSided(doubleSided)
                }
                if (masked) {
                    mi.setMaskThreshold(cutoff)
                }
                trackTextureBinding(validTex, mi, CacheKind.UNLIT, key, "uTexture", "uUseTexture")
                trackTextureBinding(validEmissive, mi, CacheKind.UNLIT, key, "uEmissiveMap", "uUseEmissiveMap")
                applyLight(mi, if (hud) HUD_NEUTRAL_LIGHTING else light)
                if (hud) {
                    applyPrimWaterFog(mi, HUD_NO_FOG_COLOR, 0f, 1f, NO_WATER_FOG_HEIGHT)
                    applyNeutralAerialFogParams(mi)
                } else {
                    applyCachedWorldFog(mi)
                }
            }
        }
    }

    /**
     * A shared lit material instance for one face appearance. Lit faces need no
     * hand-rolled light parameters — the scene's IndirectLight and the directional sun
     * light them — so [applyLight] is never called on these.
     *
     * With no resolved PBR values the pinned sDefault factors apply (roughness/
     * metallic 1.0, base colour white — design §6, session 182). With [pbr], the
     * resolved asset + override values drive the instance (Phase 4 end-to-end,
     * step 2): roughness/metallic from the resolve, and the material base colour
     * multiplies the face colour.
     *
     * [texture] is the texture the face actually samples — the caller passes the
     * effective base-colour texture (design §6, step 4): the resolved material's
     * BASE_COLOR texture when it supplies one, else the face (TE) texture.
     * [khr] is that material texture's KHR_texture_transform, applied in the shader
     * after the TE transform (pinned textureUtilV.glsl order); null means identity.
     * The transform is only honoured when the material supplies the texture — the
     * caller passes null otherwise, so a face texture never picks up a stray
     * material transform.
     *
     * The other three PBR channels (design §6, step 5; pinned official viewer
     * cf58687, llfetchedgltfmaterial.cpp bind): [normalTexture] /
     * [mrTexture] / [emissiveTexture] are the resolved material's textures for
     * those slots, or null — there is no face-texture fallback for them. Each has
     * its own KHR transform ([normalKhr] / [mrKhr] / [emissiveKhr]), honoured only
     * when that slot's material texture is the sampled one, matching the viewer's
     * four separate transform uniforms (pbropaqueV.glsl: one varying per channel).
     * The resolved emissive factor multiplies the sampled emissive texture
     * (pbropaqueF.glsl:103–104); the MR texture's G channel multiplies roughness
     * and its B channel multiplies metallic (pbropaqueF.glsl:99–101), and its R
     * (occlusion) channel feeds Filament's `material.ambientOcclusion` in both lit
     * materials (design §6, occlusion bullet; the viewer carries R
     * unmultiplied into the G-buffer and has no occlusion factor at all).
     * A missing channel texture binds [white] and its use-flag stays
     * 0, which is the viewer's always-bound fallback (flat normal / white)
     * reduced to the factors alone: no normal map leaves material.normal at the
     * geometric normal, no MR/emissive map leaves the resolved factors.
     */
    fun faceLit(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance = resolveLitFaceInstance(
        material = primLit,
        extendedMaterial = primLitExt,
        extendedProbeMaterial = primLitExtProbe,
        instancedTintBaseName = MATERIAL_PRIM_LIT,
        cache = litInstances,
        cacheKind = CacheKind.LIT,
        app = app,
        texture = texture,
        resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
        khr = khr,
        normalTexture = normalTexture,
        normalKhr = normalKhr,
        mrTexture = mrTexture,
        mrKhr = mrKhr,
        emissiveTexture = emissiveTexture,
        emissiveKhr = emissiveKhr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        normalMapIsRg8 = normalMapIsRg8,
        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
        isolationKey = isolationKey,
        occlusionTexture = occlusionTexture,
        occlusionKhr = occlusionKhr,
        specularTexture = specularTexture,
        specularKhr = specularKhr,
        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
        specularChannelMask = specularChannelMask,
        clearcoatTexture = clearcoatTexture,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalTexture = clearcoatNormalTexture,
        clearcoatNormalKhr = clearcoatNormalKhr,
        clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
        sheenTexture = sheenTexture,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
        anisotropyTexture = anisotropyTexture,
        anisotropyKhr = anisotropyKhr,
        stripTint = stripTint,
        localProbeId = localProbeId,
    )

    /**
     * A shared MASKED lit material instance (design §6, step 6): the same
     * parameters as [faceLit] on the `blending : masked` material, with the
     * discard threshold set from the resolved alpha cutoff ([cutoff], the
     * viewer's `minimum_alpha` for MASK — pinned llfetchedgltfmaterial.cpp
     * bind; Filament discards fragments below the threshold, matching the
     * viewer's strict `<` in pbropaqueF.glsl). The caller passes the resolved
     * cutoff; the value is clamped to [0,1] by the resolve, like the viewer's
     * `setAlphaCutoff`. The threshold is part of the cache key, so faces with
     * different cutoffs never share an instance.
     */
    fun faceLitMasked(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        cutoff: Float = 0.5f,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance = resolveLitFaceInstance(
        material = primLitMask,
        extendedMaterial = primLitExtMask,
        extendedProbeMaterial = primLitExtProbeMask,
        instancedTintBaseName = MATERIAL_PRIM_LIT_MASK,
        cache = litMaskedInstances,
        cacheKind = CacheKind.LIT_MASKED,
        app = app,
        texture = texture,
        resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
        khr = khr,
        normalTexture = normalTexture,
        normalKhr = normalKhr,
        mrTexture = mrTexture,
        mrKhr = mrKhr,
        emissiveTexture = emissiveTexture,
        emissiveKhr = emissiveKhr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        normalMapIsRg8 = normalMapIsRg8,
        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
        isolationKey = isolationKey,
        occlusionTexture = occlusionTexture,
        occlusionKhr = occlusionKhr,
        specularTexture = specularTexture,
        specularKhr = specularKhr,
        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
        specularChannelMask = specularChannelMask,
        clearcoatTexture = clearcoatTexture,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalTexture = clearcoatNormalTexture,
        clearcoatNormalKhr = clearcoatNormalKhr,
        clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
        sheenTexture = sheenTexture,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
        anisotropyTexture = anisotropyTexture,
        anisotropyKhr = anisotropyKhr,
        cutoff = cutoff,
        stripTint = stripTint,
        localProbeId = localProbeId,
    )

    /**
     * A shared transparent lit material instance backed by `prim_lit_blend.filamat` for
     * Second Life `AlphaMode.BLEND` PBR faces (glass, tinted windows, translucent hair) so they
     * receive IBL reflections, normal maps, directional lighting, projector light, amblit, and
     * underwater fog.
     */
    fun faceLitBlend(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        allowTwoPassBlend: Boolean = true,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance {
        val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
        val twoPassMaterial = primLitBlend2Pass
        val singlePassMaterial = primLitBlend
        val useTwoPass = resolved.doubleSided && allowTwoPassBlend && twoPassMaterial != null
        val baseMaterial = if (useTwoPass) twoPassMaterial else singlePassMaterial
        if (baseMaterial == null) {
            val fallback = buildLitBlendUnlitFallbackArgs(
                app = app,
                texture = texture,
                light = lastLighting,
                pbr = resolved,
                isolationKey = isolationKey,
                khr = khr,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                allowTwoPassBlend = allowTwoPassBlend,
                emissiveTexture = emissiveTexture,
                emissiveKhr = emissiveKhr,
                emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            )
            return face(
                app = fallback.app,
                texture = fallback.texture,
                blend = fallback.blend,
                light = fallback.light,
                doubleSided = fallback.doubleSided,
                isolationKey = fallback.isolationKey,
                outputLinear = fallback.outputLinear,
                hud = fallback.hud,
                pbr = fallback.pbr,
                khr = fallback.khr,
                masked = fallback.masked,
                baseTextureRequiresShaderSrgbDecode = fallback.baseTextureRequiresShaderSrgbDecode,
                allowTwoPassBlend = fallback.allowTwoPassBlend,
                emissiveTexture = fallback.emissiveTexture,
                emissiveKhr = fallback.emissiveKhr,
                emissiveTextureRequiresShaderSrgbDecode = fallback.emissiveTextureRequiresShaderSrgbDecode,
                stripTint = stripTint,
            )
        }
        return resolveLitFaceInstance(
            material = baseMaterial,
            extendedMaterial = primLitExtBlend,
            extendedProbeMaterial = primLitExtProbeBlend,
            instancedTintBaseName = if (useTwoPass) {
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS
            } else {
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND
            },
            cache = litBlendInstances,
            cacheKind = CacheKind.LIT_BLEND,
            app = app,
            texture = texture,
            resolved = resolved,
            khr = khr,
            normalTexture = normalTexture,
            normalKhr = normalKhr,
            mrTexture = mrTexture,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTexture,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = normalMapIsRg8,
            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            isolationKey = isolationKey,
            occlusionTexture = occlusionTexture,
            occlusionKhr = occlusionKhr,
            specularTexture = specularTexture,
            specularKhr = specularKhr,
            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
            specularChannelMask = specularChannelMask,
            clearcoatTexture = clearcoatTexture,
            clearcoatKhr = clearcoatKhr,
            clearcoatChannelMask = clearcoatChannelMask,
            clearcoatNormalTexture = clearcoatNormalTexture,
            clearcoatNormalKhr = clearcoatNormalKhr,
            clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
            sheenTexture = sheenTexture,
            sheenKhr = sheenKhr,
            sheenChannelMask = sheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
            anisotropyTexture = anisotropyTexture,
            anisotropyKhr = anisotropyKhr,
            useTwoPass = useTwoPass,
            stripTint = stripTint,
            localProbeId = localProbeId,
        )
    }

    /**
     * A shared refractive lit material instance backed by `prim_lit_refract.filamat` for
     * transmissive glTF 2.0 PBR faces (`KHR_materials_transmission` + `KHR_materials_volume`).
     * Falls back cleanly to [faceLitBlend] when `prim_lit_refract` is disabled or not yet attached.
     */
    fun faceLitRefract(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        allowTwoPassBlend: Boolean = true,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        localProbeId: Long = 0L,
        transmissionThicknessTexture: Texture? = null,
        transmissionKhr: TextureTransform? = null,
        thicknessKhr: TextureTransform? = null,
        transmissionThicknessChannelMask: Float = 0f,
    ): MaterialInstance {
        val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
        val refractMaterial = primLitRefract
        if (refractMaterial == null) {
            return faceLitBlend(
                app = app,
                texture = texture,
                pbr = resolved,
                khr = khr,
                normalTexture = normalTexture,
                normalKhr = normalKhr,
                mrTexture = mrTexture,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTexture,
                emissiveKhr = emissiveKhr,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = normalMapIsRg8,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                isolationKey = isolationKey,
                occlusionTexture = occlusionTexture,
                occlusionKhr = occlusionKhr,
                allowTwoPassBlend = allowTwoPassBlend,
                specularTexture = specularTexture,
                specularKhr = specularKhr,
                specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                specularChannelMask = specularChannelMask,
                localProbeId = localProbeId,
            )
        }
        return resolveLitFaceInstance(
            material = refractMaterial,
            cache = litRefractInstances,
            cacheKind = CacheKind.LIT_REFRACT,
            app = app,
            texture = texture,
            resolved = resolved,
            khr = khr,
            normalTexture = normalTexture,
            normalKhr = normalKhr,
            mrTexture = mrTexture,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTexture,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = normalMapIsRg8,
            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            isolationKey = isolationKey,
            occlusionTexture = occlusionTexture,
            occlusionKhr = occlusionKhr,
            specularTexture = specularTexture,
            specularKhr = specularKhr,
            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
            specularChannelMask = specularChannelMask,
            localProbeId = localProbeId,
            transmissionThicknessTexture = transmissionThicknessTexture,
            transmissionKhr = transmissionKhr,
            thicknessKhr = thicknessKhr,
            transmissionThicknessChannelMask = transmissionThicknessChannelMask,
        )
    }

    /**
     * A shared opaque subsurface avatar skin material instance backed by `avatar_skin_sss.filamat`.
     * Falls back cleanly to [faceLit] when `avatar_skin_sss` is disabled or not yet attached.
     */
    fun faceAvatarSkinSubsurface(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        localProbeId: Long = 0L,
    ): MaterialInstance {
        val resolved = pbr ?: LitMaterial.AVATAR_SKIN_PBR
        val sssMaterial = avatarSkinSss
        if (sssMaterial == null) {
            return faceLit(
                app = app,
                texture = texture,
                pbr = resolved,
                khr = khr,
                normalTexture = normalTexture,
                normalKhr = normalKhr,
                mrTexture = mrTexture,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTexture,
                emissiveKhr = emissiveKhr,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = normalMapIsRg8,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                isolationKey = isolationKey,
                occlusionTexture = occlusionTexture,
                occlusionKhr = occlusionKhr,
                specularTexture = specularTexture,
                specularKhr = specularKhr,
                specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                specularChannelMask = specularChannelMask,
                localProbeId = localProbeId,
            )
        }
        return resolveLitFaceInstance(
            material = sssMaterial,
            cache = avatarSkinSssInstances,
            cacheKind = CacheKind.AVATAR_SKIN_SSS,
            app = app,
            texture = texture,
            resolved = resolved,
            khr = khr,
            normalTexture = normalTexture,
            normalKhr = normalKhr,
            mrTexture = mrTexture,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTexture,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = normalMapIsRg8,
            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            isolationKey = isolationKey,
            occlusionTexture = occlusionTexture,
            occlusionKhr = occlusionKhr,
            specularTexture = specularTexture,
            specularKhr = specularKhr,
            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
            specularChannelMask = specularChannelMask,
            localProbeId = localProbeId,
        )
    }

    /**
     * A shared masked subsurface avatar skin material instance backed by `avatar_skin_sss_mask.filamat`.
     * Falls back cleanly to [faceLitMasked] when `avatar_skin_sss_mask` is disabled or not yet attached.
     */
    fun faceAvatarSkinSubsurfaceMasked(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        cutoff: Float = 0.5f,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        localProbeId: Long = 0L,
    ): MaterialInstance {
        val resolved = pbr ?: LitMaterial.AVATAR_SKIN_PBR
        val sssMaskMaterial = avatarSkinSssMask
        if (sssMaskMaterial == null) {
            return faceLitMasked(
                app = app,
                texture = texture,
                pbr = resolved,
                khr = khr,
                normalTexture = normalTexture,
                normalKhr = normalKhr,
                mrTexture = mrTexture,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTexture,
                emissiveKhr = emissiveKhr,
                cutoff = cutoff,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = normalMapIsRg8,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                isolationKey = isolationKey,
                occlusionTexture = occlusionTexture,
                occlusionKhr = occlusionKhr,
                specularTexture = specularTexture,
                specularKhr = specularKhr,
                specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                specularChannelMask = specularChannelMask,
                localProbeId = localProbeId,
            )
        }
        return resolveLitFaceInstance(
            material = sssMaskMaterial,
            cache = avatarSkinSssMaskInstances,
            cacheKind = CacheKind.AVATAR_SKIN_SSS_MASK,
            app = app,
            texture = texture,
            resolved = resolved,
            khr = khr,
            normalTexture = normalTexture,
            normalKhr = normalKhr,
            mrTexture = mrTexture,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTexture,
            emissiveKhr = emissiveKhr,
            cutoff = cutoff,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = normalMapIsRg8,
            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            isolationKey = isolationKey,
            occlusionTexture = occlusionTexture,
            occlusionKhr = occlusionKhr,
            specularTexture = specularTexture,
            specularKhr = specularKhr,
            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
            specularChannelMask = specularChannelMask,
            localProbeId = localProbeId,
        )
    }

    private fun resolveLitFaceInstance(
        material: Material,
        extendedMaterial: Material? = null,
        extendedProbeMaterial: Material? = null,
        instancedTintBaseName: String? = null,
        cache: BoundedMaterialCache<LitMaterialKey, MaterialInstance>,
        cacheKind: CacheKind,
        app: FaceAppearance,
        texture: Texture?,
        resolved: ResolvedPbr,
        khr: TextureTransform?,
        normalTexture: Texture?,
        normalKhr: TextureTransform?,
        mrTexture: Texture?,
        mrKhr: TextureTransform?,
        emissiveTexture: Texture?,
        emissiveKhr: TextureTransform?,
        emissiveMask: Boolean,
        legacyNormalUv: Boolean,
        normalMapIsRg8: Boolean,
        baseTextureRequiresShaderSrgbDecode: Boolean,
        emissiveTextureRequiresShaderSrgbDecode: Boolean,
        isolationKey: Long,
        occlusionTexture: Texture?,
        occlusionKhr: TextureTransform?,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        transmissionThicknessTexture: Texture? = null,
        transmissionKhr: TextureTransform? = null,
        thicknessKhr: TextureTransform? = null,
        transmissionThicknessChannelMask: Float = 0f,
        cutoff: Float = 0f,
        useTwoPass: Boolean = false,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance {
        val validTex = validBindableTexture(texture)
        val validNormal = validBindableTexture(normalTexture)
        val validMr = validBindableTexture(mrTexture)
        val validOcclusion = validBindableTexture(occlusionTexture)
        val validEmissive = validBindableTexture(emissiveTexture)
        val validSpecular = validBindableTexture(specularTexture)
        val validClearcoat = validBindableTexture(clearcoatTexture)
        val validClearcoatNormal = validBindableTexture(clearcoatNormalTexture)
        val validSheen = validBindableTexture(sheenTexture)
        val validAnisotropy = validBindableTexture(anisotropyTexture)
        val validTransmissionThickness = validBindableTexture(transmissionThicknessTexture)
        val wantsExtendedPbr = resolved.legacySpecular == null && (
            validClearcoat != null ||
                validClearcoatNormal != null ||
                validSheen != null ||
                validAnisotropy != null
            )
        val useExtendedPbrProbe = wantsExtendedPbr && validAnisotropy == null && extendedProbeMaterial != null
        val useExtendedPbr = useExtendedPbrProbe || (wantsExtendedPbr && extendedMaterial != null)
        val instancedTintMaterial = if (stripTint && !useExtendedPbr && instancedTintBaseName != null) {
            resolveInstancedTintMaterialName(instancedTintBaseName, activeDeviceTier)?.let { ensureInstancedTintMaterial(it) }
        } else {
            null
        }
        val useInstancedTint = instancedTintMaterial != null
        val effectiveStripTint = stripTint && useInstancedTint
        val activeMaterial = when {
            useExtendedPbrProbe -> checkNotNull(extendedProbeMaterial)
            useExtendedPbr -> checkNotNull(extendedMaterial)
            useInstancedTint -> checkNotNull(instancedTintMaterial)
            else -> material
        }
        val effectiveLocalProbeId = if (useExtendedPbr && !useExtendedPbrProbe) 0L else localProbeId
        val effectiveTwoPass = useTwoPass && !useExtendedPbr
        val k = khr ?: TextureTransform()
        val kn = normalKhr ?: TextureTransform()
        val km = mrKhr ?: TextureTransform()
        val ko = occlusionKhr ?: TextureTransform()
        val ke = emissiveKhr ?: TextureTransform()
        val ks = specularKhr ?: TextureTransform()
        val kcc = clearcoatKhr ?: TextureTransform()
        val kccn = clearcoatNormalKhr ?: TextureTransform()
        val ksh = sheenKhr ?: TextureTransform()
        val kan = anisotropyKhr ?: TextureTransform()
        val isRefract = cacheKind == CacheKind.LIT_REFRACT
        val ktr = if (isRefract) transmissionKhr ?: TextureTransform() else TextureTransform()
        val kth = if (isRefract) thicknessKhr ?: TextureTransform() else TextureTransform()
        val isRg8Normal = validNormal != null && normalMapIsRg8
        val isRg8ClearcoatNormal = useExtendedPbr && validClearcoatNormal != null && clearcoatNormalMapIsRg8
        val baseNeedsSrgbDecode = validTex != null && baseTextureRequiresShaderSrgbDecode
        val emissiveNeedsSrgbDecode = validEmissive != null && emissiveTextureRequiresShaderSrgbDecode
        val specularNeedsSrgbDecode = validSpecular != null && specularTextureRequiresShaderSrgbDecode
        val sheenNeedsSrgbDecode = useExtendedPbr && validSheen != null && sheenTextureRequiresShaderSrgbDecode
        val effectiveSpecularChannelMask = if (validSpecular != null) specularChannelMask else 0f
        val effectiveClearcoatChannelMask = if (useExtendedPbr && validClearcoat != null) clearcoatChannelMask else 0f
        val effectiveSheenChannelMask = if (useExtendedPbr && validSheen != null) sheenChannelMask else 0f
        val effectiveTransmissionThicknessMask =
            if (isRefract && validTransmissionThickness != null) transmissionThicknessChannelMask else 0f
        val textureNative = safeTextureNativeObject(validTex)
        val normalNative = safeTextureNativeObject(validNormal)
        val mrNative = safeTextureNativeObject(validMr)
        val occlusionNative = safeTextureNativeObject(validOcclusion)
        val emissiveNative = safeTextureNativeObject(validEmissive)
        val specularNative = safeTextureNativeObject(validSpecular)
        val clearcoatNative = if (useExtendedPbr) safeTextureNativeObject(validClearcoat) else 0L
        val clearcoatNormalNative = if (useExtendedPbr) safeTextureNativeObject(validClearcoatNormal) else 0L
        val sheenNative = if (useExtendedPbr) safeTextureNativeObject(validSheen) else 0L
        val anisotropyNative = if (useExtendedPbr) safeTextureNativeObject(validAnisotropy) else 0L
        val transmissionThicknessNative = if (isRefract) safeTextureNativeObject(validTransmissionThickness) else 0L
        val key = when (cacheKind) {
            CacheKind.LIT -> LitMaterialKey.ofOpaque(
                app = app,
                textureNative = textureNative,
                resolved = resolved,
                khrBase = k,
                normalNative = normalNative,
                khrNormal = kn,
                mrNative = mrNative,
                khrMr = km,
                emissiveNative = emissiveNative,
                khrEmissive = ke,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = isRg8Normal,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                isolationKey = isolationKey,
                occlusionNative = occlusionNative,
                khrOcclusion = ko,
                specularNative = specularNative,
                khrSpecular = ks,
                specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
                specularChannelMask = effectiveSpecularChannelMask,
                useExtendedPbr = useExtendedPbr,
                useExtendedPbrProbe = useExtendedPbrProbe,
                clearcoatNative = clearcoatNative,
                khrClearcoat = kcc,
                clearcoatChannelMask = effectiveClearcoatChannelMask,
                clearcoatNormalNative = clearcoatNormalNative,
                khrClearcoatNormal = kccn,
                clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
                sheenNative = sheenNative,
                khrSheen = ksh,
                sheenChannelMask = effectiveSheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
                anisotropyNative = anisotropyNative,
                khrAnisotropy = kan,
                stripTint = effectiveStripTint,
                instancedTint = useInstancedTint,
                localProbeId = effectiveLocalProbeId,
            )

            CacheKind.LIT_MASKED -> LitMaterialKey.ofMasked(
                app = app,
                textureNative = textureNative,
                resolved = resolved,
                khrBase = k,
                normalNative = normalNative,
                khrNormal = kn,
                mrNative = mrNative,
                khrMr = km,
                emissiveNative = emissiveNative,
                khrEmissive = ke,
                cutoff = cutoff,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = isRg8Normal,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                isolationKey = isolationKey,
                occlusionNative = occlusionNative,
                khrOcclusion = ko,
                specularNative = specularNative,
                khrSpecular = ks,
                specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
                specularChannelMask = effectiveSpecularChannelMask,
                useExtendedPbr = useExtendedPbr,
                useExtendedPbrProbe = useExtendedPbrProbe,
                clearcoatNative = clearcoatNative,
                khrClearcoat = kcc,
                clearcoatChannelMask = effectiveClearcoatChannelMask,
                clearcoatNormalNative = clearcoatNormalNative,
                khrClearcoatNormal = kccn,
                clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
                sheenNative = sheenNative,
                khrSheen = ksh,
                sheenChannelMask = effectiveSheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
                anisotropyNative = anisotropyNative,
                khrAnisotropy = kan,
                stripTint = effectiveStripTint,
                instancedTint = useInstancedTint,
                localProbeId = effectiveLocalProbeId,
            )

            CacheKind.LIT_BLEND -> LitMaterialKey.ofBlend(
                app = app,
                textureNative = textureNative,
                resolved = resolved,
                khrBase = k,
                normalNative = normalNative,
                khrNormal = kn,
                mrNative = mrNative,
                khrMr = km,
                emissiveNative = emissiveNative,
                khrEmissive = ke,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = isRg8Normal,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                isolationKey = isolationKey,
                occlusionNative = occlusionNative,
                khrOcclusion = ko,
                twoPassBlend = effectiveTwoPass,
                specularNative = specularNative,
                khrSpecular = ks,
                specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
                specularChannelMask = effectiveSpecularChannelMask,
                useExtendedPbr = useExtendedPbr,
                useExtendedPbrProbe = useExtendedPbrProbe,
                clearcoatNative = clearcoatNative,
                khrClearcoat = kcc,
                clearcoatChannelMask = effectiveClearcoatChannelMask,
                clearcoatNormalNative = clearcoatNormalNative,
                khrClearcoatNormal = kccn,
                clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
                sheenNative = sheenNative,
                khrSheen = ksh,
                sheenChannelMask = effectiveSheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
                anisotropyNative = anisotropyNative,
                khrAnisotropy = kan,
                stripTint = effectiveStripTint,
                instancedTint = useInstancedTint,
                localProbeId = effectiveLocalProbeId,
            )

            CacheKind.LIT_REFRACT -> LitMaterialKey.ofRefract(
                app = app,
                textureNative = textureNative,
                resolved = resolved,
                khrBase = k,
                normalNative = normalNative,
                khrNormal = kn,
                mrNative = mrNative,
                khrMr = km,
                emissiveNative = emissiveNative,
                khrEmissive = ke,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = isRg8Normal,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                isolationKey = isolationKey,
                occlusionNative = occlusionNative,
                khrOcclusion = ko,
                specularNative = specularNative,
                khrSpecular = ks,
                specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
                specularChannelMask = effectiveSpecularChannelMask,
                localProbeId = effectiveLocalProbeId,
                transmissionThicknessNative = transmissionThicknessNative,
                khrTransmission = ktr,
                khrThickness = kth,
                transmissionThicknessChannelMask = effectiveTransmissionThicknessMask,
            )

            CacheKind.AVATAR_SKIN_SSS -> LitMaterialKey.ofSubsurface(
                app = app,
                textureNative = textureNative,
                resolved = resolved,
                khrBase = k,
                normalNative = normalNative,
                khrNormal = kn,
                mrNative = mrNative,
                khrMr = km,
                emissiveNative = emissiveNative,
                khrEmissive = ke,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = isRg8Normal,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                isolationKey = isolationKey,
                occlusionNative = occlusionNative,
                khrOcclusion = ko,
                specularNative = specularNative,
                khrSpecular = ks,
                specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
                specularChannelMask = effectiveSpecularChannelMask,
                localProbeId = effectiveLocalProbeId,
            )

            CacheKind.AVATAR_SKIN_SSS_MASK -> LitMaterialKey.ofSubsurfaceMasked(
                app = app,
                textureNative = textureNative,
                resolved = resolved,
                khrBase = k,
                normalNative = normalNative,
                khrNormal = kn,
                mrNative = mrNative,
                khrMr = km,
                emissiveNative = emissiveNative,
                khrEmissive = ke,
                cutoff = cutoff,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = isRg8Normal,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                isolationKey = isolationKey,
                occlusionNative = occlusionNative,
                khrOcclusion = ko,
                specularNative = specularNative,
                khrSpecular = ks,
                specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
                specularChannelMask = effectiveSpecularChannelMask,
                localProbeId = effectiveLocalProbeId,
            )

            CacheKind.UNLIT, CacheKind.MIRROR, CacheKind.STATIC_BATCH_LIT, CacheKind.STATIC_BATCH_UNLIT -> error("resolveLitFaceInstance called with $cacheKind")
        }
        return cache.getOrPut(key) {
            activeMaterial.createInstance().also { mi ->
                applyLitParams(
                    mi,
                    cacheKind,
                    key,
                    app,
                    validTex,
                    resolved,
                    k,
                    kn,
                    km,
                    ko,
                    ke,
                    ks,
                    validNormal,
                    validMr,
                    validOcclusion,
                    validEmissive,
                    validSpecular,
                    emissiveMask,
                    legacyNormalUv,
                    isRg8Normal,
                    baseNeedsSrgbDecode,
                    emissiveNeedsSrgbDecode,
                    specularNeedsSrgbDecode,
                    effectiveSpecularChannelMask,
                    skipDoubleSidedOverride = cacheKind == CacheKind.LIT_BLEND && effectiveTwoPass,
                    useExtendedPbr = useExtendedPbr,
                    useExtendedPbrProbe = useExtendedPbrProbe,
                    clearcoatTexture = if (useExtendedPbr) validClearcoat else null,
                    kcc = kcc,
                    clearcoatChannelMask = effectiveClearcoatChannelMask,
                    clearcoatNormalTexture = if (useExtendedPbr) validClearcoatNormal else null,
                    kccn = kccn,
                    clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
                    sheenTexture = if (useExtendedPbr) validSheen else null,
                    ksh = ksh,
                    sheenChannelMask = effectiveSheenChannelMask,
                    sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
                    anisotropyTexture = if (useExtendedPbr) validAnisotropy else null,
                    kan = kan,
                    transmissionThicknessTexture = if (isRefract) validTransmissionThickness else null,
                    ktr = ktr,
                    kth = kth,
                    transmissionThicknessChannelMask = effectiveTransmissionThicknessMask,
                    stripTint = effectiveStripTint,
                )
                mi.setParameter("uGlow", app.glow)
                if (cacheKind == CacheKind.LIT_MASKED || cacheKind == CacheKind.AVATAR_SKIN_SSS_MASK) {
                    mi.setMaskThreshold(cutoff)
                }
                if (cacheKind == CacheKind.LIT_REFRACT) {
                    val absorption = resolved.computeAbsorption()
                    mi.setParameter("uTransmission", resolved.transmissionFactor.coerceIn(0f, 1f))
                    mi.setParameter("uThickness", if (resolved.thicknessFactor > 0f) resolved.thicknessFactor else 0f)
                    mi.setParameter("uAbsorption", absorption[0], absorption[1], absorption[2])
                }
                if (cacheKind == CacheKind.AVATAR_SKIN_SSS || cacheKind == CacheKind.AVATAR_SKIN_SSS_MASK) {
                    mi.setParameter("uSubsurfaceThickness", DEFAULT_SKIN_SUBSURFACE_THICKNESS)
                    mi.setParameter("uSubsurfacePower", DEFAULT_SKIN_SUBSURFACE_POWER)
                    mi.setParameter(
                        "uSubsurfaceColor",
                        DEFAULT_SKIN_SUBSURFACE_COLOR_R,
                        DEFAULT_SKIN_SUBSURFACE_COLOR_G,
                        DEFAULT_SKIN_SUBSURFACE_COLOR_B,
                    )
                }
                if (effectiveLocalProbeId != 0L) {
                    localBoxProbeBuckets.register(effectiveLocalProbeId, mi)
                }
                applyCachedLitGlobals(mi, includeFog = true, localProbeId = effectiveLocalProbeId)
            }
        }
    }

    /**
     * The shared lit-instance parameters (design §6, steps 2–6): the resolved
     * factors/textures/transforms, applied identically by [faceLit] and
     * [faceLitMasked]. Double-sided is per instance here (design §6, step 6;
     * pinned official viewer cf58687 — the viewer's pools disable GL_CULL_FACE
     * per batch when the material's `mDoubleSided` field is set, and Filament's
     * `setDoubleSided` is the same per-instance cull switch; Filament flips
     * back-face normals internally when it is on). The caller must fold
     * `resolved.doubleSided` into the cache key — a single-sided and a
     * double-sided face with otherwise identical parameters must not share an
     * instance.
     */
    private fun applyLitParams(
        mi: MaterialInstance,
        cacheKind: CacheKind,
        cacheKey: MaterialCacheKey,
        app: FaceAppearance,
        texture: Texture?,
        resolved: ResolvedPbr,
        khr: TextureTransform,
        kn: TextureTransform,
        km: TextureTransform,
        ko: TextureTransform,
        ke: TextureTransform,
        ks: TextureTransform,
        normalTexture: Texture?,
        mrTexture: Texture?,
        occlusionTexture: Texture?,
        emissiveTexture: Texture?,
        specularTexture: Texture?,
        emissiveMask: Boolean,
        legacyNormalUv: Boolean,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        skipDoubleSidedOverride: Boolean = false,
        useExtendedPbr: Boolean = false,
        useExtendedPbrProbe: Boolean = false,
        clearcoatTexture: Texture? = null,
        kcc: TextureTransform = TextureTransform(),
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        kccn: TextureTransform = TextureTransform(),
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        ksh: TextureTransform = TextureTransform(),
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        kan: TextureTransform = TextureTransform(),
        transmissionThicknessTexture: Texture? = null,
        ktr: TextureTransform = TextureTransform(),
        kth: TextureTransform = TextureTransform(),
        transmissionThicknessChannelMask: Float = 0f,
        stripTint: Boolean = false,
    ) {
        val uColor = if (stripTint) floatArrayOf(1f, 1f, 1f, 1f) else LitMaterial.resolveLitColor(app, resolved)
        val uEmissive = LitMaterial.resolveLitEmissive(resolved)
        mi.setParameter("uColor", uColor[0], uColor[1], uColor[2], uColor[3])
        mi.setParameter("uRoughness", resolved.roughness)
        mi.setParameter("uMetallic", resolved.metallic)
        mi.setParameter("uEmissive", uEmissive[0], uEmissive[1], uEmissive[2])
        mi.setParameter("uEmissiveMask", if (emissiveMask) 1f else 0f)
        mi.setParameter(
            "uUseTexture",
            TextureRebindLogic.resolveLitColorUseFlag(texture != null, baseTextureRequiresShaderSrgbDecode),
        )
        mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
        mi.setParameter("uRotation", app.rotation)
        mi.setParameter("uKhrXform", khr.offsetU, khr.offsetV, khr.scaleU, khr.scaleV)
        mi.setParameter("uKhrRotation", khr.rotation)
        mi.setParameter("uTexture", texture ?: white, sampler)
        trackTextureBinding(texture, mi, cacheKind, cacheKey, "uTexture", "uUseTexture")
        val normalModeFlag = when {
            normalTexture == null -> 0f
            normalMapIsRg8 -> 2f
            else -> 1f
        }
        mi.setParameter("uUseNormalMap", normalModeFlag)
        mi.setParameter("uNormalScale", resolved.normalScale)
        mi.setParameter("uLegacyNormalUv", if (legacyNormalUv) 1f else 0f)
        mi.setParameter("uKhrNormalXform", kn.offsetU, kn.offsetV, kn.scaleU, kn.scaleV)
        mi.setParameter("uKhrNormalRotation", kn.rotation)
        mi.setParameter("uNormalMap", normalTexture ?: white, sampler)
        trackTextureBinding(normalTexture, mi, cacheKind, cacheKey, "uNormalMap", "uUseNormalMap")
        val legacySpec = resolved.legacySpecular
        val mrNative = safeTextureNativeObject(mrTexture)
        val occlusionNative = safeTextureNativeObject(occlusionTexture)
        val rawOcclusionMode = LitMaterial.resolveOcclusionMode(
            hasLegacySpecular = legacySpec != null,
            occlusionStrength = resolved.occlusionStrength,
            mrNative = mrNative,
            khrMr = km,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
        )
        val occlusionMode = if (useExtendedPbr && rawOcclusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE) {
            LitMaterial.OCCLUSION_MODE_NONE
        } else {
            rawOcclusionMode
        }
        val separateOcclusionTex = if (!useExtendedPbr && occlusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE) {
            occlusionTexture
        } else {
            null
        }
        mi.setParameter("uUseMetallicRoughnessMap", if (mrTexture != null) 1f else 0f)
        mi.setParameter("uUseOcclusionMap", occlusionMode)
        mi.setParameter("uOcclusionStrength", resolved.occlusionStrength)
        mi.setParameter("uLegacySpecularMode", if (legacySpec != null) 1f else 0f)
        mi.setParameter(
            "uSpecColor",
            legacySpec?.specColorR ?: 1f,
            legacySpec?.specColorG ?: 1f,
            legacySpec?.specColorB ?: 1f,
        )
        mi.setParameter("uSpecExp", legacySpec?.normalizedSpecExp ?: 0f)
        mi.setParameter("uEnvIntensity", legacySpec?.normalizedEnvIntensity ?: 0f)
        mi.setParameter("uKhrMrXform", km.offsetU, km.offsetV, km.scaleU, km.scaleV)
        mi.setParameter("uKhrMrRotation", km.rotation)
        mi.setParameter("uMetallicRoughnessMap", mrTexture ?: white, sampler)
        trackTextureBinding(mrTexture, mi, cacheKind, cacheKey, "uMetallicRoughnessMap", "uUseMetallicRoughnessMap")
        if (!useExtendedPbr) {
            mi.setParameter("uKhrOcclusionXform", ko.offsetU, ko.offsetV, ko.scaleU, ko.scaleV)
            mi.setParameter("uKhrOcclusionRotation", ko.rotation)
            mi.setParameter("uOcclusionMap", separateOcclusionTex ?: white, sampler)
            trackTextureBinding(separateOcclusionTex, mi, cacheKind, cacheKey, "uOcclusionMap", "uUseOcclusionMap")
        }
        mi.setParameter(
            "uUseEmissiveMap",
            TextureRebindLogic.resolveLitColorUseFlag(emissiveTexture != null, emissiveTextureRequiresShaderSrgbDecode),
        )
        mi.setParameter("uKhrEmissiveXform", ke.offsetU, ke.offsetV, ke.scaleU, ke.scaleV)
        mi.setParameter("uKhrEmissiveRotation", ke.rotation)
        mi.setParameter("uEmissiveMap", emissiveTexture ?: white, sampler)
        trackTextureBinding(emissiveTexture, mi, cacheKind, cacheKey, "uEmissiveMap", "uUseEmissiveMap")
        val boundSpecularTexture = if (legacySpec != null) null else specularTexture
        mi.setParameter("uIor", resolved.ior)
        mi.setParameter("uSpecularFactor", resolved.specularFactor)
        mi.setParameter(
            "uSpecularColorFactor",
            resolved.specularColorFactor.getOrElse(0) { 1f },
            resolved.specularColorFactor.getOrElse(1) { 1f },
            resolved.specularColorFactor.getOrElse(2) { 1f },
        )
        mi.setParameter(
            "uUseSpecularMap",
            TextureRebindLogic.resolveLitColorUseFlag(boundSpecularTexture != null, specularTextureRequiresShaderSrgbDecode),
        )
        mi.setParameter(
            "uSpecularChannelMask",
            if (boundSpecularTexture != null) specularChannelMask else 0f,
        )
        mi.setParameter("uKhrSpecularXform", ks.offsetU, ks.offsetV, ks.scaleU, ks.scaleV)
        mi.setParameter("uKhrSpecularRotation", ks.rotation)
        mi.setParameter("uSpecularMap", boundSpecularTexture ?: white, sampler)
        trackTextureBinding(boundSpecularTexture, mi, cacheKind, cacheKey, "uSpecularMap", "uUseSpecularMap")
        mi.setParameter("uClearCoat", resolved.clearcoatFactor)
        mi.setParameter("uClearCoatRoughness", resolved.clearcoatRoughnessFactor)
        mi.setParameter(
            "uSheenColor",
            resolved.sheenColorFactor.getOrElse(0) { 0f },
            resolved.sheenColorFactor.getOrElse(1) { 0f },
            resolved.sheenColorFactor.getOrElse(2) { 0f },
        )
        mi.setParameter("uSheenRoughness", resolved.sheenRoughnessFactor)
        val anisoRot = resolved.anisotropyRotation.toDouble()
        mi.setParameter("uAnisotropy", resolved.anisotropyStrength)
        mi.setParameter(
            "uAnisotropyDirection",
            kotlin.math.cos(anisoRot).toFloat(),
            kotlin.math.sin(anisoRot).toFloat(),
            0f,
        )
        if (useExtendedPbr) {
            val boundClearcoat = if (legacySpec != null) null else clearcoatTexture
            mi.setParameter("uUseClearcoatMap", if (boundClearcoat != null) 1f else 0f)
            mi.setParameter("uClearcoatChannelMask", if (boundClearcoat != null) clearcoatChannelMask else 0f)
            mi.setParameter("uKhrClearcoatXform", kcc.offsetU, kcc.offsetV, kcc.scaleU, kcc.scaleV)
            mi.setParameter("uKhrClearcoatRotation", kcc.rotation)
            mi.setParameter("uClearcoatMap", boundClearcoat ?: white, sampler)
            trackTextureBinding(boundClearcoat, mi, cacheKind, cacheKey, "uClearcoatMap", "uUseClearcoatMap")

            val boundClearcoatNormal = if (legacySpec != null) null else clearcoatNormalTexture
            val ccNormalModeFlag = when {
                boundClearcoatNormal == null -> 0f
                clearcoatNormalMapIsRg8 -> 2f
                else -> 1f
            }
            mi.setParameter("uUseClearcoatNormalMap", ccNormalModeFlag)
            mi.setParameter("uClearcoatNormalScale", resolved.clearcoatNormalScale)
            mi.setParameter("uKhrClearcoatNormalXform", kccn.offsetU, kccn.offsetV, kccn.scaleU, kccn.scaleV)
            mi.setParameter("uKhrClearcoatNormalRotation", kccn.rotation)
            mi.setParameter("uClearcoatNormalMap", boundClearcoatNormal ?: white, sampler)
            trackTextureBinding(boundClearcoatNormal, mi, cacheKind, cacheKey, "uClearcoatNormalMap", "uUseClearcoatNormalMap")

            val boundSheen = if (legacySpec != null) null else sheenTexture
            mi.setParameter(
                "uUseSheenMap",
                TextureRebindLogic.resolveLitColorUseFlag(boundSheen != null, sheenTextureRequiresShaderSrgbDecode),
            )
            mi.setParameter("uSheenChannelMask", if (boundSheen != null) sheenChannelMask else 0f)
            mi.setParameter("uKhrSheenXform", ksh.offsetU, ksh.offsetV, ksh.scaleU, ksh.scaleV)
            mi.setParameter("uKhrSheenRotation", ksh.rotation)
            mi.setParameter("uSheenMap", boundSheen ?: white, sampler)
            trackTextureBinding(boundSheen, mi, cacheKind, cacheKey, "uSheenMap", "uUseSheenMap")

            if (useExtendedPbrProbe) {
                applyLocalBoxProbeToInstance(mi, null, null)
                applyIblDiffuseShToInstance(mi)
            } else {
                val boundAnisotropy = if (legacySpec != null) null else anisotropyTexture
                mi.setParameter("uUseAnisotropyMap", if (boundAnisotropy != null) 1f else 0f)
                mi.setParameter("uKhrAnisotropyXform", kan.offsetU, kan.offsetV, kan.scaleU, kan.scaleV)
                mi.setParameter("uKhrAnisotropyRotation", kan.rotation)
                mi.setParameter("uAnisotropyMap", boundAnisotropy ?: white, sampler)
                trackTextureBinding(boundAnisotropy, mi, cacheKind, cacheKey, "uAnisotropyMap", "uUseAnisotropyMap")
            }
        } else {
            mi.setParameter("uUseProjector", 0f)
            mi.setParameter("uUseProjector1", 0f)
            applyProjectorShadowToInstance(mi, null, null)
            mi.setParameter("uProjMap", white, sampler)
            applyLocalBoxProbeToInstance(mi, null, null)
            applyIblDiffuseShToInstance(mi)
            if (cacheKind == CacheKind.LIT_REFRACT) {
                val boundTransmissionThickness = if (legacySpec != null) null else transmissionThicknessTexture
                mi.setParameter(
                    "uUseTransmissionThicknessMap",
                    if (boundTransmissionThickness != null) 1f else 0f,
                )
                mi.setParameter(
                    "uTransmissionThicknessChannelMask",
                    if (boundTransmissionThickness != null) transmissionThicknessChannelMask else 0f,
                )
                mi.setParameter("uKhrTransmissionXform", ktr.offsetU, ktr.offsetV, ktr.scaleU, ktr.scaleV)
                mi.setParameter("uKhrTransmissionRotation", ktr.rotation)
                mi.setParameter("uKhrThicknessXform", kth.offsetU, kth.offsetV, kth.scaleU, kth.scaleV)
                mi.setParameter("uKhrThicknessRotation", kth.rotation)
                mi.setParameter("uTransmissionThicknessMap", boundTransmissionThickness ?: white, sampler)
                trackTextureBinding(
                    boundTransmissionThickness,
                    mi,
                    cacheKind,
                    cacheKey,
                    "uTransmissionThicknessMap",
                    "uUseTransmissionThicknessMap",
                )
            }
        }
        if (!skipDoubleSidedOverride) {
            mi.setDoubleSided(resolved.doubleSided)
        }
    }

    fun applyLight(mi: MaterialInstance, l: Lighting) {
        mi.setParameter("uLightDir", l.lightDir[0], l.lightDir[1], l.lightDir[2])
        mi.setParameter("uLightColor", l.lightColor[0], l.lightColor[1], l.lightColor[2])
        mi.setParameter("uAmbientColor", l.ambient[0], l.ambient[1], l.ambient[2])
    }

    /** Re-apply the lighting to active world face instances and static batches (when the environment changes). */
    fun relight(l: Lighting) {
        lastLighting = l
        for ((key, mi) in instances.entries) {
            if (!key.hud) applyLight(mi, l)
        }
        for (mi in staticBatchUnlitInstances) {
            if (safeMaterialNativeObject(mi) != 0L) applyLight(mi, l)
        }
        unlitTerrainInstance?.let { mi ->
            if (safeMaterialNativeObject(mi) != 0L) applyLight(mi, l)
        }
    }

    /**
     * The water-fog uniforms (design §6, underwater bullet; session 247,
     * E-4): pushes the per-sync fog parameters into every cached unlit-blend,
     * lit (`prim_lit.mat`, `prim_lit_mask.mat`, `prim_lit_blend.mat`), and
     * terrain (`terrain.mat`) instance — all materials that carry the
     * per-material underwater fog term. Eye position is read directly in-shader
     * via Filament's built-in `getWorldCameraPosition()`, so camera movement
     * never triggers a uniform broadcast. `WorldRenderer.syncEnvironment` calls
     * this beside [relight] when environment fog state updates; newly created
     * instances inherit the cached values immediately via [fogStateCache]. The
     * `instances` map mixes opaque (`prim`) and blend (`primBlend`) instances,
     * so only non-HUD blend instances take the fog uniforms — setting a
     * parameter a material does not declare would spam Filament's log, and
     * opaque unlit/HUD `prim.mat` carries no water fog term.
     */
    private fun applyCachedLitGlobals(
        mi: MaterialInstance,
        includeFog: Boolean,
        localProbeId: Long = 0L,
    ) {
        if (projectorState.hasAppliedProjector) {
            // Avoid eagerly binding currentProjectorShadowTexture here: newly created instances
            // may lie outside active projector influence spheres and must remain unbound (white,
            // uUseProjShadowMap = 0f) until scoped into the shadow pass to prevent ping-pong
            // read/write feedback loops.
            applyProjectorToInstance(
                mi = mi,
                projector = projectorState.lastAppliedProjector,
                texture = projectorState.currentProjectorTexture,
                projector1 = projectorState.lastAppliedProjector1,
                texture1 = projectorState.currentProjectorTexture1,
                applyShadow = false,
                shadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE,
                requiresShaderSrgbDecode = projectorState.currentProjectorRequiresShaderSrgbDecode,
                requiresShaderSrgbDecode1 = projectorState.currentProjectorRequiresShaderSrgbDecode1,
            )
        }
        if (lastAmblitReady) {
            mi.setParameter("uAmblitGrey", lastAmblitGrey)
            mi.setParameter("uAmblitLightDir", lastAmblitDir[0], lastAmblitDir[1], lastAmblitDir[2])
            mi.setParameter("uAmblitWeight", lastAmblitWeight)
        }
        if (includeFog && fogStateCache.ready) {
            applyPrimWaterFog(mi, fogStateCache.color, fogStateCache.density, fogStateCache.ks, fogStateCache.waterHeight)
        }
        if (includeFog && aerialFogStateCache.ready) {
            applyAerialFogParams(mi)
        }
        if (includeFog && underwaterCausticsStateCache.strength > 0f) {
            applyUnderwaterCausticsParams(mi)
        }
        if (localProbeId != 0L && localBoxProbeBuckets.hasBoundProbe(localProbeId)) {
            applyLocalBoxProbeToInstance(
                mi,
                localBoxProbeBuckets.currentTexture(localProbeId),
                localBoxProbeBuckets.currentUniforms(localProbeId),
            )
        } else if (localProbeId == 0L && localBoxProbeState.hasBoundProbe) {
            applyLocalBoxProbeToInstance(mi, localBoxProbeState.currentTexture, localBoxProbeState.currentUniforms)
        }
        if (iblDiffuseShState.ready) {
            applyIblDiffuseShToInstance(mi)
        }
    }

    fun refog(l: Lighting) {
        if (!fogStateCache.updateIfChanged(l)) {
            return
        }
        UnlitAndParticleFogBindingLogic.broadcastWaterFogToUnlitAndParticles(
            activeUnlitEntries = instances.entries,
            isHud = { it.hud },
            retiredUnlitInstances = retiredUnlitInstances,
            staticBatchUnlitInstances = staticBatchUnlitInstances,
            unlitTerrainInstance = unlitTerrainInstance,
            particleInstances = particleInstances,
            isAlive = { safeMaterialNativeObject(it) != 0L },
            applyWaterFog = { applyFogParams(it, l) },
        )
        forEachActiveLitAndMaskedInstance { mi -> applyFogParams(mi, l) }
        for (mi in mirrorInstances.values) {
            if (safeMaterialNativeObject(mi) != 0L) applyFogParams(mi, l)
        }
        // Retired instances may still be attached until native reclamation succeeds.
        UnlitAndParticleFogBindingLogic.forEachRetiredLitAndMirrorFogTarget(
            retiredLit = retiredLitIterable(),
            retiredMirror = retiredMirrorInstances,
            isAlive = { safeMaterialNativeObject(it) != 0L },
            applyFog = { applyFogParams(it, l) },
        )
    }

    private fun applyFogParams(mi: MaterialInstance, l: Lighting) {
        applyPrimWaterFog(mi, fogStateCache.color, l.fogDensity, l.fogKS, l.waterHeight)
    }

    /**
     * Broadcast Z-up above-water aerial perspective uniforms to active and still-native retired
     * world unlit prim, particle, water-prim wall, static-batch, lit prim, terrain, and mirror
     * instances when a parameter changes beyond epsilon. HUD instances remain neutral.
     */
    fun reaerialFog(plan: FilamentAerialFogPlan, activeLightDir: FloatArray) {
        if (!aerialFogStateCache.updateIfChanged(plan, activeLightDir)) {
            return
        }
        UnlitAndParticleFogBindingLogic.broadcastAerialFogToUnlitAndParticles(
            activeUnlitEntries = instances.entries,
            isHud = { it.hud },
            retiredUnlitInstances = retiredUnlitInstances,
            staticBatchUnlitInstances = staticBatchUnlitInstances,
            unlitTerrainInstance = unlitTerrainInstance,
            particleInstances = particleInstances,
            aerialFogOnlyInstances = aerialFogOnlyInstances,
            isAlive = { safeMaterialNativeObject(it) != 0L },
            applyAerialFog = ::applyAerialFogParams,
        )
        forEachActiveLitAndMaskedInstance { mi -> applyAerialFogParams(mi) }
        for (mi in mirrorInstances.values) {
            if (safeMaterialNativeObject(mi) != 0L) applyAerialFogParams(mi)
        }
        UnlitAndParticleFogBindingLogic.forEachRetiredLitAndMirrorFogTarget(
            retiredLit = retiredLitIterable(),
            retiredMirror = retiredMirrorInstances,
            isAlive = { safeMaterialNativeObject(it) != 0L },
            applyFog = ::applyAerialFogParams,
        )
    }

    private fun applyNeutralAerialFogParams(mi: MaterialInstance) {
        if (!mi.material.hasParameter("uAerialFogParams")) return
        mi.setParameter("uAerialFogParams", 0f, 0f, 0f, 0f)
        mi.setParameter("uAerialFogColor", 0f, 0f, 0f)
        mi.setParameter("uAerialFogInscatterColor", 0f, 0f, 0f)
        mi.setParameter("uAerialFogLightDirPower", 0f, 0f, 1f, 1f)
    }

    private fun applyAerialFogParams(mi: MaterialInstance) {
        if (!mi.material.hasParameter("uAerialFogParams")) return
        mi.setParameter(
            "uAerialFogParams",
            aerialFogStateCache.density,
            aerialFogStateCache.heightFalloff,
            aerialFogStateCache.startDistance,
            aerialFogStateCache.maxOpacity,
        )
        mi.setParameter(
            "uAerialFogColor",
            aerialFogStateCache.color[0],
            aerialFogStateCache.color[1],
            aerialFogStateCache.color[2],
        )
        mi.setParameter(
            "uAerialFogInscatterColor",
            aerialFogStateCache.inscatterColor[0],
            aerialFogStateCache.inscatterColor[1],
            aerialFogStateCache.inscatterColor[2],
        )
        mi.setParameter(
            "uAerialFogLightDirPower",
            aerialFogStateCache.lightDir[0],
            aerialFogStateCache.lightDir[1],
            aerialFogStateCache.lightDir[2],
            aerialFogStateCache.inscatterPower,
        )
    }

    /**
     * Broadcast tier-gated procedural underwater caustics uniforms to all active and retired
     * lit prim, masked, blended, refractive, avatar-skin, static-batch, and mirror material
     * instances. Skips all JNI calls when disabled (`strength <= 0.001f`) after zeroing once.
     */
    fun updateUnderwaterCaustics(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
    ) {
        if (!underwaterCausticsStateCache.updateIfChanged(strength, timeSeconds, colorR, colorG, colorB)) {
            return
        }
        forEachLitPrimInstance { mi -> applyUnderwaterCausticsParams(mi) }
        for (mi in mirrorInstances.values) {
            if (safeMaterialNativeObject(mi) != 0L) applyUnderwaterCausticsParams(mi)
        }
        for (mi in retiredMirrorInstances) {
            if (safeMaterialNativeObject(mi) != 0L) applyUnderwaterCausticsParams(mi)
        }
    }

    private fun applyUnderwaterCausticsParams(mi: MaterialInstance) {
        if (!mi.material.hasParameter("uUnderwaterCausticsStrength")) return
        val strength = underwaterCausticsStateCache.strength
        mi.setParameter("uUnderwaterCausticsStrength", strength)
        if (strength > 0f) {
            mi.setParameter("uUnderwaterCausticsTime", underwaterCausticsStateCache.timeSeconds)
            mi.setParameter(
                "uUnderwaterCausticsColor",
                underwaterCausticsStateCache.color[0],
                underwaterCausticsStateCache.color[1],
                underwaterCausticsStateCache.color[2],
            )
        }
    }

    /**
     * The water-fog uniforms for one water prim's walls (studio-plan
     * water prims, Phase 5 track): unlike [applyFogParams], which takes the
     * region's [Lighting] fog, a prim's walls are fogged by the prim's OWN
     * water — its face-0 colour, its clarity-derived density, its water
     * level — because the eye→fragment ray passes through that prim's water.
     * `fogKS` is `1 / max(lightDir.z, 0.3)` (`llsettingsvo.cpp:1123`), the
     * same formula [Lighting.fogKS] uses; the caller passes the live light
     * direction's value.
     */
    fun applyPrimWaterFog(mi: MaterialInstance, fogColor: FloatArray, fogDensity: Float, fogKS: Float, waterHeight: Float) {
        mi.setParameter("uWaterFogColor", fogColor[0], fogColor[1], fogColor[2])
        mi.setParameter("uWaterFogDensity", fogDensity)
        mi.setParameter("uWaterFogKS", fogKS)
        mi.setParameter("uWaterHeight", waterHeight)
    }

    /**
     * The displacer-cut uniforms for one water.mat instance (Killer Frost
     * water prims, spec §3 `d`/`x`/`k`; Phase 5 track, step (c)+(d)): the
     * caller passes the cuts already selected for this water's level
     * ([WaterPrimRender.cutsForLevel]) — the Z-range straddle test is
     * CPU-side, so the shader tests XY only. The list is packed into the
     * [WaterPrimRender.MAX_DISPLACERS] slots in order; missing slots are
     * zeroed, and `uDisplacerCount` gates every slot in the shader, so a
     * stale slot is never read. Set unconditionally per sync, like the
     * other water uniforms — the same contract as [applyPrimWaterFog].
     */
    fun applyDisplacers(mi: MaterialInstance, cuts: List<WaterPrimRender.DisplacerCutGeometry>) {
        val n = minOf(cuts.size, WaterPrimRender.MAX_DISPLACERS)
        mi.setParameter("uDisplacerCount", n.toFloat())
        val rects = arrayOf("uDisplacerRect0", "uDisplacerRect1", "uDisplacerRect2", "uDisplacerRect3")
        val wakes = arrayOf("uDisplacerWake0", "uDisplacerWake1", "uDisplacerWake2", "uDisplacerWake3")
        for (i in 0 until WaterPrimRender.MAX_DISPLACERS) {
            val c = cuts.getOrNull(i)
            if (c != null && i < n) {
                mi.setParameter(rects[i], c.rect[0], c.rect[1], c.rect[2], c.rect[3])
                mi.setParameter(wakes[i], c.wakeStrength)
            } else {
                mi.setParameter(rects[i], 0f, 0f, 0f, 0f)
                mi.setParameter(wakes[i], 0f)
            }
        }
    }

    /**
     * Push up to two bound spot-light projectors' frustums and gobo textures into every cached
     * lit, lit-masked, lit-blend, and terrain instance for the `postLighting` terms.
     * Passing an empty list unbinds both projector slots and clears any bound shadow atlas.
     */
    fun reproject(
        projectors: List<SpotProjector>,
        textures: List<Texture?>,
        requiresShaderSrgbDecode: List<Boolean> = emptyList(),
    ) {
        reprojectInternal(
            projector0 = projectors.getOrNull(0),
            texture0 = textures.getOrNull(0),
            requiresShaderSrgbDecode0 = requiresShaderSrgbDecode.getOrNull(0) ?: false,
            projector1 = projectors.getOrNull(1),
            texture1 = textures.getOrNull(1),
            requiresShaderSrgbDecode1 = requiresShaderSrgbDecode.getOrNull(1) ?: false,
            updateShadow = false,
            shadowTexture = null,
            lightSpaceMatrix0 = null,
            lightSpaceMatrix1 = null,
            activeSlotCount = 0,
            atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
        )
    }

    /**
     * Single-projector overload of [reproject] (binds slot 0 and clears slot 1).
     */
    fun reproject(
        projector: SpotProjector?,
        texture: Texture?,
        requiresShaderSrgbDecode: Boolean = false,
    ) {
        reprojectInternal(
            projector0 = projector,
            texture0 = texture,
            requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
            projector1 = null,
            texture1 = null,
            requiresShaderSrgbDecode1 = false,
            updateShadow = false,
            shadowTexture = null,
            lightSpaceMatrix0 = null,
            lightSpaceMatrix1 = null,
            activeSlotCount = 0,
            atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
        )
    }

    /**
     * Explicit shadow-binding overload of [reproject]: when [shadowTexture] and
     * [lightSpaceMatrix] are supplied, the shader samples the dedicated depth shadow atlas with
     * manual bilinear PCF; passing nulls clears the shadow binding and falls back to
     * `uProjShadow = 1f`.
     */
    fun reproject(
        projector: SpotProjector?,
        texture: Texture?,
        shadowTexture: Texture?,
        lightSpaceMatrix: FloatArray?,
        requiresShaderSrgbDecode: Boolean = false,
    ) {
        reprojectInternal(
            projector0 = projector,
            texture0 = texture,
            requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
            projector1 = null,
            texture1 = null,
            requiresShaderSrgbDecode1 = false,
            updateShadow = true,
            shadowTexture = shadowTexture,
            lightSpaceMatrix0 = lightSpaceMatrix,
            lightSpaceMatrix1 = null,
            activeSlotCount = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
            atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
        )
    }

    private fun reprojectInternal(
        projector0: SpotProjector?,
        texture0: Texture?,
        requiresShaderSrgbDecode0: Boolean = false,
        projector1: SpotProjector? = null,
        texture1: Texture? = null,
        requiresShaderSrgbDecode1: Boolean = false,
        updateShadow: Boolean,
        shadowTexture: Texture?,
        lightSpaceMatrix0: FloatArray?,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = 0,
        atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
    ) {
        val validTexture0 = validBindableTexture(texture0)
        val validTexture1 = validBindableTexture(texture1)
        val validShadow = if (updateShadow) {
            validBindableTexture(shadowTexture)
        } else {
            null
        }
        val action = projectorState.updateProjectors(
            projector0 = projector0,
            validTexture0 = validTexture0,
            requiresShaderSrgbDecode0 = requiresShaderSrgbDecode0,
            projector1 = projector1,
            validTexture1 = validTexture1,
            requiresShaderSrgbDecode1 = requiresShaderSrgbDecode1,
            updateShadow = updateShadow,
            validShadowTexture = validShadow,
            lightSpaceMatrix0 = lightSpaceMatrix0,
            lightSpaceMatrix1 = lightSpaceMatrix1,
            activeSlotCount = activeSlotCount,
            atlasSlotSize = atlasSlotSize,
            isTextureValid = { tex -> validBindableTexture(tex) != null },
        )
        when (action) {
            ProjectorUniformState.ReprojectAction.NONE -> return

            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY -> {
                val boundProjector0 = projectorState.lastAppliedProjector
                val boundTexture0 = projectorState.currentProjectorTexture
                val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
                val boundProjector1 = projectorState.lastAppliedProjector1
                val boundTexture1 = projectorState.currentProjectorTexture1
                val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
                forEachActiveLitAndMaskedInstance { mi ->
                    applyProjectorToInstance(
                        mi = mi,
                        projector = boundProjector0,
                        texture = boundTexture0,
                        projector1 = boundProjector1,
                        texture1 = boundTexture1,
                        applyShadow = false,
                        requiresShaderSrgbDecode = boundSrgb0,
                        requiresShaderSrgbDecode1 = boundSrgb1,
                    )
                }
            }

            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW -> {
                val boundProjector0 = projectorState.lastAppliedProjector
                val boundTexture0 = projectorState.currentProjectorTexture
                val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
                val boundProjector1 = projectorState.lastAppliedProjector1
                val boundTexture1 = projectorState.currentProjectorTexture1
                val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
                val boundShadow = projectorState.currentProjectorShadowTexture
                val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
                val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
                val boundSlots = projectorState.currentShadowActiveSlotCount
                val boundSlotSize = projectorState.currentShadowAtlasSlotSize
                val shadowDelta = projectorState.lastShadowDelta
                val disableShadowInline = boundShadow == null && shadowDelta.hasChanges
                if (disableShadowInline) {
                    projectorShadowScope.clear()
                }
                forEachActiveLitAndMaskedInstance { mi ->
                    applyProjectorToInstance(
                        mi = mi,
                        projector = boundProjector0,
                        texture = boundTexture0,
                        projector1 = boundProjector1,
                        texture1 = boundTexture1,
                        shadowTexture = null,
                        lightSpaceMatrix = null,
                        applyShadow = disableShadowInline,
                        shadowDelta = shadowDelta,
                        requiresShaderSrgbDecode = boundSrgb0,
                        requiresShaderSrgbDecode1 = boundSrgb1,
                    )
                }
                if (disableShadowInline) {
                    forEachRetiredLitPrimInstance { mi ->
                        if (safeMaterialNativeObject(mi) != 0L) {
                            applyProjectorShadowToInstance(
                                mi = mi,
                                shadowTexture = null,
                                lightSpaceMatrix = null,
                                delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE,
                            )
                        }
                    }
                }
                if (boundShadow != null && shadowDelta.hasChanges) {
                    val _ = projectorShadowScope.onActiveShadowUpdated(
                        scopedActiveInstances = activeLitAndMaskedIterable(),
                        delta = shadowDelta,
                        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                        isActivePoolInstance = ::isActiveLitPoolInstance,
                        applyShadow = { mi, instDelta ->
                            applyProjectorShadowToInstance(
                                mi = mi,
                                shadowTexture = boundShadow,
                                lightSpaceMatrix = boundMatrix0,
                                delta = instDelta,
                                lightSpaceMatrix1 = boundMatrix1,
                                activeSlotCount = boundSlots,
                                atlasSlotSize = boundSlotSize,
                            )
                        },
                        applyDisable = { mi ->
                            applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                        },
                    )
                }
            }

            ProjectorUniformState.ReprojectAction.APPLY_SHADOW_ONLY -> {
                val boundShadow = projectorState.currentProjectorShadowTexture
                val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
                val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
                val boundSlots = projectorState.currentShadowActiveSlotCount
                val boundSlotSize = projectorState.currentShadowAtlasSlotSize
                val shadowDelta = projectorState.lastShadowDelta
                if (!shadowDelta.hasChanges) return
                if (boundShadow == null) {
                    val _ = projectorShadowScope.unbindAllIncludingRetired(
                        activeInstances = activeLitAndMaskedIterable(),
                        retiredInstances = retiredLitIterable(),
                        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                        applyDisable = { mi ->
                            applyProjectorShadowToInstance(mi, null, null, shadowDelta)
                        },
                    )
                } else {
                    val _ = projectorShadowScope.onActiveShadowUpdated(
                        scopedActiveInstances = activeLitAndMaskedIterable(),
                        delta = shadowDelta,
                        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                        isActivePoolInstance = ::isActiveLitPoolInstance,
                        applyShadow = { mi, instDelta ->
                            applyProjectorShadowToInstance(
                                mi = mi,
                                shadowTexture = boundShadow,
                                lightSpaceMatrix = boundMatrix0,
                                delta = instDelta,
                                lightSpaceMatrix1 = boundMatrix1,
                                activeSlotCount = boundSlots,
                                atlasSlotSize = boundSlotSize,
                            )
                        },
                        applyDisable = { mi ->
                            applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                        },
                    )
                }
            }
        }
    }

    /**
     * Update only the changed projector depth shadow atlas uniforms.
     *
     * When binding an active shadow texture (`shadowTexture != null`), updates are scoped strictly
     * to active lit instances whose native handle is in [scopedNativeHandles] (or all active lit
     * instances when null) and exclude retired material pools (`retiredLitInstances`,
     * `retiredLitMaskedInstances`, `retiredLitBlendInstances`). Already-synced instances receive
     * the minimal delta (e.g. 1 JNI call for `uProjShadowMap` on stationary spotlights), while
     * newly entering instances receive a full shadow sync.
     *
     * Passing nulls transitions `uUseProjShadowMap` to `0f` and rebinds `uProjShadowMap` back to
     * [white] across BOTH active and retired pools so target resize or teardown never leaves a
     * dangling depth texture handle.
     */
    fun bindProjectorShadowMap(
        shadowTexture: Texture?,
        lightSpaceMatrix: FloatArray?,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) {
            if (lightSpaceMatrix1 != null && lightSpaceMatrix1.size >= 16) 2 else 1
        } else {
            0
        },
        atlasSlotSize: Int = projectorState.currentShadowAtlasSlotSize,
        scopedNativeHandles: Set<Long>? = null,
    ) {
        val validShadow = validBindableTexture(shadowTexture)
        val delta = projectorState.updateShadowMapDelta(
            validShadowTexture = validShadow,
            lightSpaceMatrix = lightSpaceMatrix,
            lightSpaceMatrix1 = lightSpaceMatrix1,
            activeSlotCount = activeSlotCount,
            atlasSlotSize = atlasSlotSize,
        )
        if (!delta.hasChanges) return
        val boundShadow = projectorState.currentProjectorShadowTexture
        val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
        val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
        val boundSlots = projectorState.currentShadowActiveSlotCount
        val boundSlotSize = projectorState.currentShadowAtlasSlotSize
        if (boundShadow == null) {
            val _ = projectorShadowScope.unbindAllIncludingRetired(
                activeInstances = activeLitAndMaskedIterable(),
                retiredInstances = retiredLitIterable(),
                isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                applyDisable = { mi ->
                    applyProjectorShadowToInstance(mi, null, null, delta)
                },
            )
        } else {
            val _ = projectorShadowScope.onActiveShadowUpdated(
                scopedActiveInstances = activeLitAndMaskedIterable(),
                delta = delta,
                isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                isActivePoolInstance = ::isActiveLitPoolInstance,
                isInScope = { mi -> scopedNativeHandles == null || safeMaterialNativeObject(mi) in scopedNativeHandles },
                applyShadow = { mi, instDelta ->
                    applyProjectorShadowToInstance(
                        mi = mi,
                        shadowTexture = boundShadow,
                        lightSpaceMatrix = boundMatrix0,
                        delta = instDelta,
                        lightSpaceMatrix1 = boundMatrix1,
                        activeSlotCount = boundSlots,
                        atlasSlotSize = boundSlotSize,
                    )
                },
                applyDisable = { mi ->
                    applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                },
            )
        }
    }

    /**
     * Lazily sync any active lit [MaterialInstance]s whose native handle is in
     * [scopedNativeHandles] and that entered a bound projector's influence sphere on a frame where
     * the shadow atlas was not redrawn.
     */
    fun syncScopedProjectorShadowInstances(scopedNativeHandles: Set<Long>) {
        if (!projectorState.hasBoundShadow || scopedNativeHandles.isEmpty()) return
        val boundShadow = projectorState.currentProjectorShadowTexture ?: return
        val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull() ?: return
        val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
        val boundSlots = projectorState.currentShadowActiveSlotCount
        val boundSlotSize = projectorState.currentShadowAtlasSlotSize
        val _ = projectorShadowScope.syncNewlyEntered(
            scopedActiveInstances = activeLitAndMaskedIterable(),
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            isActivePoolInstance = ::isActiveLitPoolInstance,
            isInScope = { mi -> safeMaterialNativeObject(mi) in scopedNativeHandles },
            applyFullSync = { mi ->
                applyProjectorShadowToInstance(
                    mi = mi,
                    shadowTexture = boundShadow,
                    lightSpaceMatrix = boundMatrix0,
                    delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
                    lightSpaceMatrix1 = boundMatrix1,
                    activeSlotCount = boundSlots,
                    atlasSlotSize = boundSlotSize,
                )
            },
        )
    }

    private fun localBoxProbeCapsFor(mat: Material): LocalBoxProbeBindingLogic.BoxProbeParamCaps = localBoxProbeCapsCache.getOrPut(mat) {
        LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    private fun applyLocalBoxProbeToInstance(
        mi: MaterialInstance,
        probeTexture: Texture?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        delta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
    ) {
        val caps = localBoxProbeCapsFor(mi.material)
        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = probeTexture,
            fallbackCubemap = whiteCubemap,
            uniforms = uniforms,
            caps = caps,
            delta = delta,
            setFloat = { name, value -> mi.setParameter(name, value) },
            setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
            setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
            setCubemap = { name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
        )
    }

    /**
     * Bind or unbind the active oriented box reflection probe cubemap and volume parameters.
     * Active bindings update only active cached lit prim [MaterialInstance]s (skipping retired
     * pools), while passing `probeTexture = null`, `uniforms = null`, or `weight <= 0` resets
     * `uLocalProbeWeight` to `0f` and rebinds `uLocalProbeMap` back to [whiteCubemap] across both
     * active and retired pools so deferred destruction never leaves dangling sampler handles.
     */
    internal fun bindLocalBoxProbe(
        probeTexture: Texture?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    ) {
        if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
            val _ = localBoxProbeState.clear()
            return
        }
        val validTex = validBindableTexture(probeTexture)
        val delta = localBoxProbeState.update(validTex, uniforms)
        if (!delta.hasChanges) return
        val boundTex = localBoxProbeState.currentTexture
        val boundUniforms = localBoxProbeState.currentUniforms
        val _ = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
            delta = delta,
            forEachActive = { action -> forEachActiveLitPrimInstance(action) },
            forEachRetired = { action -> forEachRetiredLitPrimInstance(action) },
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi -> applyLocalBoxProbeToInstance(mi, boundTex, boundUniforms, delta) },
        )
    }

    /**
     * Bind or unbind the oriented box reflection probe cubemap and volume parameters for a single
     * per-probe instance bucket [probeLocalId]. Updates only active lit [MaterialInstance]s whose
     * [LitMaterialKey.localProbeId] matches [probeLocalId], avoiding scene-wide O(N) broadcasts.
     */
    internal fun bindLocalBoxProbeBucket(
        probeLocalId: Long,
        probeTexture: Texture?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    ) {
        if (probeLocalId == 0L) return
        if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
            val _ = localBoxProbeBuckets.updateProbe(
                probeLocalId = probeLocalId,
                texture = null,
                uniforms = null,
                isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
            )
            return
        }
        val validTex = validBindableTexture(probeTexture)
        val _ = localBoxProbeBuckets.updateProbe(
            probeLocalId = probeLocalId,
            texture = validTex,
            uniforms = uniforms,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
    }

    /**
     * Zero-allocation scalar-input variant of [bindLocalBoxProbeBucket] that checks transform,
     * scale, mip level, intensity, weight, and texture identity before building
     * [LocalBoxProbeBindingLogic.BoxProbeUniforms] or [Vec3] axis objects.
     */
    internal fun bindLocalBoxProbeBucketFromTransform(
        probeLocalId: Long,
        probeTexture: Texture?,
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
    ) {
        if (probeLocalId == 0L) return
        if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
            val _ = localBoxProbeBuckets.updateProbe(
                probeLocalId = probeLocalId,
                texture = null,
                uniforms = null,
                isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
            )
            return
        }
        val validTex = validBindableTexture(probeTexture)
        val _ = localBoxProbeBuckets.updateProbeFromTransform(
            probeLocalId = probeLocalId,
            texture = validTex,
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
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
    }

    /**
     * Unbind any previously bound per-probe buckets whose `localId` is no longer in
     * [activeProbeIds], resetting only those stale buckets back to [whiteCubemap] and weight `0f`.
     */
    internal fun unbindInactiveLocalBoxProbes(activeProbeIds: Set<Long>) {
        val _ = localBoxProbeBuckets.unbindInactiveProbes(
            activeProbeIds = activeProbeIds,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
    }

    /**
     * Unbind all active and retired lit prim [MaterialInstance]s back to [whiteCubemap] with
     * `uLocalProbeWeight = 0f` only when a global or per-probe bucket local box probe is currently
     * bound. Returns immediately in O(1) with zero allocations and zero JNI calls when no local
     * box probe is bound.
     */
    fun unbindLocalBoxProbeIfBound() {
        if (!localBoxProbeState.hasBoundProbe && !localBoxProbeBuckets.hasAnyBoundProbe()) return
        unbindLocalBoxProbeToWhiteCubemap()
    }

    /**
     * Unconditionally rebind all active and retired lit prim [MaterialInstance]s back to
     * [whiteCubemap] with `uLocalProbeWeight = 0f` before [LocalProbeCapturePass.releaseTargets]
     * or [LocalProbeCapturePass.destroy] retires any local probe cubemap.
     */
    fun unbindLocalBoxProbeToWhiteCubemap() {
        val _ = localBoxProbeState.clear()
        localBoxProbeBuckets.clearStates()
        val _ = LocalBoxProbeBindingLogic.unbindAllInstancesToFallback(
            activeInstances = sequence {
                yieldAll(litInstances.values)
                yieldAll(litMaskedInstances.values)
                yieldAll(litBlendInstances.values)
                yieldAll(litRefractInstances.values)
                yieldAll(avatarSkinSssInstances.values)
                yieldAll(avatarSkinSssMaskInstances.values)
                yieldAll(staticBatchLitInstances)
            }.asIterable(),
            retiredInstances = sequence {
                yieldAll(retiredLitInstances)
                yieldAll(retiredLitMaskedInstances)
                yieldAll(retiredLitBlendInstances)
                yieldAll(retiredLitRefractInstances)
                yieldAll(retiredAvatarSkinSssInstances)
                yieldAll(retiredAvatarSkinSssMaskInstances)
            }.asIterable(),
            fallbackCubemap = whiteCubemap,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            capsFor = { localBoxProbeCapsFor(it.material) },
            setFloat = { mi, name, value -> mi.setParameter(name, value) },
            setCubemap = { mi, name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
        )
    }

    /**
     * Rebind all active buckets referencing [retiringTextures], all 6 retired lit prim pools, and
     * all registered [staticBatchLitInstances] back to [whiteCubemap] before
     * [LocalProbeCapturePass.destroyRetired] enqueues deferred texture destruction, preventing
     * dangling cubemap handles in Filament `FMaterialInstance::commit()`.
     */
    fun unbindLocalBoxProbeIfRetiring(retiringTextures: Collection<Texture>) {
        if (retiringTextures.isEmpty()) return
        if (localBoxProbeState.referencesAny(retiringTextures)) {
            unbindLocalBoxProbeToWhiteCubemap()
            return
        }
        val _ = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
            retiringTextures = retiringTextures,
            bucketCoordinator = localBoxProbeBuckets,
            forEachRetired = { action ->
                forEachRetiredLitPrimInstance(action)
                for (mi in staticBatchLitInstances) {
                    action(mi)
                }
            },
            fallbackCubemap = whiteCubemap,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            capsFor = { localBoxProbeCapsFor(it.material) },
            setFloat = { mi, name, value -> mi.setParameter(name, value) },
            setCubemap = { mi, name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
        )
    }

    private fun shadowParamCapsFor(mat: Material): ProjectorShadowBindingLogic.ShadowParamCaps = shadowParamCapsCache.getOrPut(mat) {
        ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    private fun applyProjectorShadowToInstance(
        mi: MaterialInstance,
        shadowTexture: Texture?,
        lightSpaceMatrix: FloatArray?,
        delta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.INITIALIZE,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
        atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
    ) {
        if (!delta.hasChanges) return
        val caps = shadowParamCapsFor(mi.material)
        ProjectorShadowBindingLogic.applyShadowParams(
            shadowTexture = shadowTexture,
            fallbackTexture = white,
            lightSpaceMatrix = lightSpaceMatrix,
            caps = caps,
            delta = delta,
            lightSpaceMatrix1 = lightSpaceMatrix1,
            activeSlotCount = activeSlotCount,
            atlasSlotSize = atlasSlotSize,
            setFloat = { name, value -> mi.setParameter(name, value) },
            setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
            setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
            setTexture = { name, tex -> mi.setParameter(name, tex, shadowMapSampler) },
        )
    }

    /**
     * Returns a dedicated [MaterialInstance] for a Second Life planar mirror prim (`isMirror == true`),
     * backed by `prim_mirror.filamat` (or falling back cleanly to [faceLit] if `prim_mirror` is unavailable).
     *
     * Keyed per `(mirrorLocalId, PBR/legacy surface attributes, textures, transforms)` so distinct
     * faces on the same mirror prim keep independent PBR uniforms while identical faces share an
     * instance.
     */
    fun faceMirror(
        app: FaceAppearance,
        mirrorLocalId: Long,
        texture: Texture? = null,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
    ): MaterialInstance {
        val mat = primMirror
        if (!shouldUsePlanarMirror(activeDeviceTier, mat != null) || mat == null) {
            return faceLit(
                app = app,
                texture = texture,
                pbr = pbr,
                khr = khr,
                normalTexture = normalTexture,
                normalKhr = normalKhr,
                mrTexture = mrTexture,
                mrKhr = mrKhr,
                legacyNormalUv = legacyNormalUv,
                normalMapIsRg8 = normalMapIsRg8,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                isolationKey = isolationKey,
            )
        }
        val validTex = validBindableTexture(texture)
        val validNormal = validBindableTexture(normalTexture)
        val validMr = validBindableTexture(mrTexture)
        val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
        val k = khr ?: TextureTransform()
        val kn = normalKhr ?: TextureTransform()
        val km = mrKhr ?: TextureTransform()
        val isRg8Normal = validNormal != null && normalMapIsRg8
        val baseNeedsSrgbDecode = validTex != null && baseTextureRequiresShaderSrgbDecode
        val key = MirrorMaterialKey.of(
            mirrorLocalId = mirrorLocalId,
            app = app,
            textureNative = safeTextureNativeObject(validTex),
            resolved = resolved,
            khrBase = k,
            normalNative = safeTextureNativeObject(validNormal),
            khrNormal = kn,
            mrNative = safeTextureNativeObject(validMr),
            khrMr = km,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            isolationKey = isolationKey,
        )
        return mirrorInstances.getOrPut(key) {
            mat.createInstance().also { created ->
                val uColor = LitMaterial.resolveMirrorColor(app, resolved)
                created.setParameter("uColor", uColor[0], uColor[1], uColor[2], uColor[3])
                created.setParameter("uRoughness", resolved.roughness)
                created.setParameter("uMetallic", resolved.metallic)
                created.setParameter(
                    "uUseTexture",
                    TextureRebindLogic.resolveLitColorUseFlag(validTex != null, baseNeedsSrgbDecode),
                )
                created.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
                created.setParameter("uRotation", app.rotation)
                created.setParameter("uKhrXform", k.offsetU, k.offsetV, k.scaleU, k.scaleV)
                created.setParameter("uKhrRotation", k.rotation)
                created.setParameter("uTexture", validTex ?: white, sampler)
                trackTextureBinding(validTex, created, CacheKind.MIRROR, key, "uTexture", "uUseTexture")

                val normalModeFlag = when {
                    validNormal == null -> 0f
                    isRg8Normal -> 2f
                    else -> 1f
                }
                created.setParameter("uUseNormalMap", normalModeFlag)
                created.setParameter("uNormalScale", resolved.normalScale)
                created.setParameter("uLegacyNormalUv", if (legacyNormalUv) 1f else 0f)
                created.setParameter("uKhrNormalXform", kn.offsetU, kn.offsetV, kn.scaleU, kn.scaleV)
                created.setParameter("uKhrNormalRotation", kn.rotation)
                created.setParameter("uNormalMap", validNormal ?: white, sampler)
                trackTextureBinding(validNormal, created, CacheKind.MIRROR, key, "uNormalMap", "uUseNormalMap")

                val legacySpec = resolved.legacySpecular
                created.setParameter("uUseMetallicRoughnessMap", if (validMr != null) 1f else 0f)
                created.setParameter("uLegacySpecularMode", if (legacySpec != null) 1f else 0f)
                created.setParameter(
                    "uSpecColor",
                    legacySpec?.specColorR ?: 1f,
                    legacySpec?.specColorG ?: 1f,
                    legacySpec?.specColorB ?: 1f,
                )
                created.setParameter("uSpecExp", legacySpec?.normalizedSpecExp ?: 0f)
                created.setParameter("uEnvIntensity", legacySpec?.normalizedEnvIntensity ?: 0f)
                created.setParameter("uKhrMrXform", km.offsetU, km.offsetV, km.scaleU, km.scaleV)
                created.setParameter("uKhrMrRotation", km.rotation)
                created.setParameter("uMetallicRoughnessMap", validMr ?: white, sampler)
                trackTextureBinding(validMr, created, CacheKind.MIRROR, key, "uMetallicRoughnessMap", "uUseMetallicRoughnessMap")

                created.setDoubleSided(resolved.doubleSided)

                if (fogStateCache.ready && mat.hasParameter("uWaterFogColor")) {
                    applyPrimWaterFog(
                        created,
                        fogStateCache.color,
                        fogStateCache.density,
                        fogStateCache.ks,
                        fogStateCache.waterHeight,
                    )
                }
                if (aerialFogStateCache.ready && mat.hasParameter("uAerialFogParams")) {
                    applyAerialFogParams(created)
                }
                if (underwaterCausticsStateCache.strength > 0f && mat.hasParameter("uUnderwaterCausticsStrength")) {
                    applyUnderwaterCausticsParams(created)
                }

                val isActive = mirrorBindingState.isActiveFor(mirrorLocalId)
                applyMirrorToInstance(
                    mi = created,
                    mirrorTexture = if (isActive) mirrorBindingState.currentTexture else null,
                    mirrorMatrix = if (isActive) mirrorBindingState.currentMatrix else null,
                    strength = mirrorBindingState.currentStrength,
                    maxLod = if (isActive) mirrorBindingState.currentMaxLod else 0f,
                )
                applyIblDiffuseShToInstance(created)
            }
        }
    }

    /**
     * Bind or unbind the dedicated planar mirror reflection texture and `proj * view` matrix,
     * scoping active sampling (`uUseMirrorMap = 1f`) strictly to [activeMirrorLocalId] while
     * unbinding all secondary entries in [mirrorInstances] to the glossy IBL fallback
     * (`uUseMirrorMap = 0f`). Passing `texture = null` or `activeMirrorLocalId = null` immediately
     * unbinds `uMirrorMap` on every live mirror instance (replacing it with [white]) so
     * [PlanarMirrorPass] can safely write to its `RenderTarget` without a read/write feedback loop.
     */
    fun bindPlanarMirrorMap(
        texture: Texture?,
        mirrorMatrix: FloatArray?,
        activeMirrorLocalId: Long? = null,
        strength: Float = 1f,
        maxLod: Float = 0f,
    ) {
        val validTexture = texture?.takeIf { safeTextureNativeObject(it) != 0L }
        val changed = mirrorBindingState.update(
            texture = validTexture,
            mirrorMatrix = mirrorMatrix,
            activeMirrorLocalId = activeMirrorLocalId,
            strength = strength,
            maxLod = maxLod,
        )
        if (!changed) return

        val effectiveActiveId = mirrorBindingState.activeMirrorLocalId
        val effectiveTexture = mirrorBindingState.currentTexture
        val effectiveMatrix = if (mirrorBindingState.hasCurrentMatrix) mirrorBindingState.currentMatrix else null
        val safeStrength = mirrorBindingState.currentStrength
        val safeMaxLod = mirrorBindingState.currentMaxLod
        for ((key, mi) in mirrorInstances.entries) {
            if (safeMaterialNativeObject(mi) != 0L) {
                if (effectiveActiveId != null && key.mirrorLocalId == effectiveActiveId) {
                    applyMirrorToInstance(mi, effectiveTexture, effectiveMatrix, safeStrength, safeMaxLod)
                } else {
                    applyMirrorToInstance(mi, null, null, safeStrength, 0f)
                }
            }
        }
    }

    private fun mirrorParamCapsFor(mat: Material): MirrorBindingLogic.MirrorParamCaps = mirrorParamCapsCache.getOrPut(mat) {
        MirrorBindingLogic.MirrorParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    private fun applyMirrorToInstance(
        mi: MaterialInstance,
        mirrorTexture: Texture?,
        mirrorMatrix: FloatArray?,
        strength: Float,
        maxLod: Float = 0f,
    ) {
        val caps = mirrorParamCapsFor(mi.material)
        val mirrorSampler = if (mirrorTexture != null && maxLod > 0f) {
            cubemapClampSampler
        } else {
            clampLinearSampler
        }
        MirrorBindingLogic.applyMirrorParams(
            mirrorTexture = mirrorTexture,
            fallbackTexture = white,
            mirrorMatrix = mirrorMatrix,
            strength = strength,
            caps = caps,
            setFloat = { name, value -> mi.setParameter(name, value) },
            setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
            setTexture = { name, tex -> mi.setParameter(name, tex, mirrorSampler) },
            maxLod = maxLod,
        )
    }

    private fun applyProjectorToInstance(
        mi: MaterialInstance,
        projector: SpotProjector?,
        texture: Texture?,
        projector1: SpotProjector? = null,
        texture1: Texture? = null,
        shadowTexture: Texture? = null,
        lightSpaceMatrix: FloatArray? = null,
        lightSpaceMatrix1: FloatArray? = null,
        activeShadowSlotCount: Int = 0,
        atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
        applyShadow: Boolean = true,
        shadowDelta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
        requiresShaderSrgbDecode: Boolean = false,
        requiresShaderSrgbDecode1: Boolean = false,
    ) {
        val mat = mi.material
        val hasProjector = projectorParamCapsCache.getOrPut(mat) { mat.hasParameter("uUseProjector") }
        if (!hasProjector) return
        if (projector == null || texture == null) {
            mi.setParameter("uUseProjector", 0f)
            mi.setParameter("uProjMap", white, sampler)
            mi.setParameter("uUseProjector1", 0f)
            if (applyShadow) {
                applyProjectorShadowToInstance(mi, null, null, shadowDelta)
            }
            return
        }
        mi.setParameter(
            "uUseProjector",
            TextureRebindLogic.resolveLitColorUseFlag(
                hasTexture = true,
                requiresShaderSrgbDecode = requiresShaderSrgbDecode,
            ),
        )
        mi.setParameter("uProjOrigin", projector.origin.x, projector.origin.y, projector.origin.z)
        mi.setParameter("uProjAxis", projector.axis.x, projector.axis.y, projector.axis.z)
        mi.setParameter("uProjRight", projector.right.x, projector.right.y, projector.right.z)
        mi.setParameter("uProjUp", projector.up.x, projector.up.y, projector.up.z)
        mi.setParameter("uProjTanHalfFov", projector.tanHalfFov)
        mi.setParameter("uProjAspect", projector.aspect)
        mi.setParameter("uProjNear", projector.near)
        mi.setParameter("uProjRange", projector.range)
        mi.setParameter("uProjFocus", projector.focus)
        mi.setParameter("uProjAmbiance", projector.ambiance)
        mi.setParameter("uProjLod", projector.projLod)
        mi.setParameter("uProjColor", projector.colorR, projector.colorG, projector.colorB)
        mi.setParameter("uProjFalloff", projector.falloff)
        mi.setParameter("uProjSize", projector.size)
        mi.setParameter("uProjCenter", projector.center.x, projector.center.y, projector.center.z)
        mi.setParameter("uProjMap", texture, sampler)

        if (projector1 == null || texture1 == null) {
            mi.setParameter("uUseProjector1", 0f)
        } else {
            val useProjector1Flag = if (texture1 === texture) {
                TextureRebindLogic.resolveLitColorUseFlag(
                    hasTexture = true,
                    requiresShaderSrgbDecode = requiresShaderSrgbDecode1,
                )
            } else {
                3f
            }
            mi.setParameter("uUseProjector1", useProjector1Flag)
            mi.setParameter("uProjOrigin1", projector1.origin.x, projector1.origin.y, projector1.origin.z)
            mi.setParameter("uProjAxis1", projector1.axis.x, projector1.axis.y, projector1.axis.z)
            mi.setParameter("uProjRight1", projector1.right.x, projector1.right.y, projector1.right.z)
            mi.setParameter("uProjUp1", projector1.up.x, projector1.up.y, projector1.up.z)
            mi.setParameter("uProjTanHalfFov1", projector1.tanHalfFov)
            mi.setParameter("uProjAspect1", projector1.aspect)
            mi.setParameter("uProjNear1", projector1.near)
            mi.setParameter("uProjRange1", projector1.range)
            mi.setParameter("uProjFocus1", projector1.focus)
            mi.setParameter("uProjAmbiance1", projector1.ambiance)
            mi.setParameter("uProjLod1", projector1.projLod)
            mi.setParameter("uProjColor1", projector1.colorR, projector1.colorG, projector1.colorB)
            mi.setParameter("uProjFalloff1", projector1.falloff)
            mi.setParameter("uProjSize1", projector1.size)
            mi.setParameter("uProjCenter1", projector1.center.x, projector1.center.y, projector1.center.z)
        }
        if (applyShadow) {
            applyProjectorShadowToInstance(
                mi = mi,
                shadowTexture = shadowTexture,
                lightSpaceMatrix = lightSpaceMatrix,
                delta = shadowDelta,
                lightSpaceMatrix1 = lightSpaceMatrix1,
                activeSlotCount = activeShadowSlotCount,
                atlasSlotSize = atlasSlotSize,
            )
        }
    }

    fun reamblit(grey: Float, lightDir: FloatArray, weight: Float) {
        if (lastAmblitReady &&
            kotlin.math.abs(lastAmblitGrey - grey) < 1e-4f &&
            kotlin.math.abs(lastAmblitDir[0] - lightDir[0]) < 1e-4f &&
            kotlin.math.abs(lastAmblitDir[1] - lightDir[1]) < 1e-4f &&
            kotlin.math.abs(lastAmblitDir[2] - lightDir[2]) < 1e-4f &&
            kotlin.math.abs(lastAmblitWeight - weight) < 1e-4f
        ) {
            return
        }
        lastAmblitReady = true
        lastAmblitGrey = grey
        lastAmblitDir[0] = lightDir[0]
        lastAmblitDir[1] = lightDir[1]
        lastAmblitDir[2] = lightDir[2]
        lastAmblitWeight = weight
        forEachActiveLitAndMaskedInstance { mi ->
            mi.setParameter("uAmblitGrey", grey)
            mi.setParameter("uAmblitLightDir", lightDir[0], lightDir[1], lightDir[2])
            mi.setParameter("uAmblitWeight", weight)
        }
    }

    private fun iblDiffuseShCapsFor(mat: Material): IblDiffuseShBindingLogic.IblDiffuseShParamCaps = iblDiffuseShCapsCache.getOrPut(mat) {
        IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    private fun applyIblDiffuseShToInstance(mi: MaterialInstance) {
        val caps = iblDiffuseShCapsFor(mi.material)
        IblDiffuseShBindingLogic.applyIblDiffuseShParams(
            coeffs = iblDiffuseShState.coeffs,
            caps = caps,
            setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
        )
    }

    /**
     * Broadcasts 2-band diffuse spherical harmonics irradiance (`uIblDiffuseSh0..3`, pre-multiplied
     * by `IndirectLight.intensity * PI`) across active lit prim, static-batch, and planar mirror
     * [MaterialInstance]s. Newly created lit prim and mirror instances inherit the cached state
     * automatically.
     */
    fun rebindIblDiffuseSh(sh12: FloatArray) {
        if (!iblDiffuseShState.updateIfChanged(sh12)) return
        forEachActiveLitPrimInstance { mi ->
            if (safeMaterialNativeObject(mi) != 0L) {
                applyIblDiffuseShToInstance(mi)
            }
        }
        for (mi in mirrorInstances.values) {
            if (safeMaterialNativeObject(mi) != 0L) {
                applyIblDiffuseShToInstance(mi)
            }
        }
    }

    /** Create an animated sky-beam instance backed by the mobile-compiled `beacon.filamat` shader. */
    fun createBeaconInstance(r: Float = 0.15f, g: Float = 0.92f, b: Float = 1.0f, a: Float = 0.75f): MaterialInstance? {
        val mat = beacon ?: return null
        val linearColor = LitMaterial.resolveBeaconColor(r, g, b, a)
        return mat.createInstance().apply {
            setParameter("beamColor", linearColor[0], linearColor[1], linearColor[2], linearColor[3])
            setParameter("timeSeconds", 0f)
        }
    }

    /** Create a dedicated Fresnel silhouette instance backed by `avatar_silhouette.filamat`, or `null` if not yet attached. */
    fun createAvatarSilhouetteInstance(
        revealHeight: Float = app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator.NO_CLIP_REVEAL_Z,
        lightweightMode: Boolean = false,
        normalOffset: Float = 0f,
        pulsePhase: Float = 0f,
    ): MaterialInstance? {
        val mat = avatarSilhouette ?: return null
        val mi = mat.createInstance()
        updateAvatarSilhouetteInstance(
            mi = mi,
            revealHeight = revealHeight,
            lightweightMode = lightweightMode,
            normalOffset = normalOffset,
            pulsePhase = pulsePhase,
        )
        return mi
    }

    /** Safely update silhouette uniforms on [mi] using [AvatarSilhouetteBindingLogic] parameter guards. */
    fun updateAvatarSilhouetteInstance(
        mi: MaterialInstance,
        revealHeight: Float,
        lightweightMode: Boolean,
        normalOffset: Float,
        pulsePhase: Float,
    ) {
        if (destroyed || safeMaterialNativeObject(mi) == 0L) return
        val mat = mi.material
        val caps = silhouetteParamCapsCache.getOrPut(mat) {
            AvatarSilhouetteBindingLogic.SilhouetteParamCaps.resolve { name -> mat.hasParameter(name) }
        }
        AvatarSilhouetteBindingLogic.applySilhouetteParams(
            caps = caps,
            revealHeight = revealHeight,
            lightweightMode = lightweightMode,
            normalOffset = normalOffset,
            pulsePhase = pulsePhase,
            setFloat = { name, v -> mi.setParameter(name, v) },
            setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        )
    }

    fun destroy() {
        destroyed = true
        cancelPendingWarmups()
        terrainInstance = null
        unlitTerrainInstance = null
        TextureBindingIndexLogic.clear(textureBindings, instanceTextures)
        projectorState.clear()
        projectorShadowScope.clear()
        projectorParamCapsCache.clear()
        shadowParamCapsCache.clear()
        val allInstances = Collections.newSetFromMap(IdentityHashMap<MaterialInstance, Boolean>())
        allInstances.addAll(instances.values)
        allInstances.addAll(litInstances.values)
        allInstances.addAll(litMaskedInstances.values)
        allInstances.addAll(litBlendInstances.values)
        allInstances.addAll(litRefractInstances.values)
        allInstances.addAll(avatarSkinSssInstances.values)
        allInstances.addAll(avatarSkinSssMaskInstances.values)
        allInstances.addAll(mirrorInstances.values)
        allInstances.addAll(retiredInstances)
        for (mi in allInstances) {
            if (safeMaterialNativeObject(mi) != 0L) {
                engine.destroyMaterialInstance(mi)
            }
        }
        instances.clear()
        litInstances.clear()
        litMaskedInstances.clear()
        litBlendInstances.clear()
        litRefractInstances.clear()
        avatarSkinSssInstances.clear()
        avatarSkinSssMaskInstances.clear()
        mirrorInstances.clear()
        retiredInstances.clear()
        retiredLitInstances.clear()
        retiredLitMaskedInstances.clear()
        retiredLitBlendInstances.clear()
        retiredLitRefractInstances.clear()
        retiredAvatarSkinSssInstances.clear()
        retiredAvatarSkinSssMaskInstances.clear()
        retiredUnlitInstances.clear()
        retiredMirrorInstances.clear()
        staticBatchLitInstances.clear()
        staticBatchUnlitInstances.clear()
        particleInstances.clear()
        aerialFogOnlyInstances.clear()
        localBoxProbeBuckets.clearAll()
        mirrorParamCapsCache.clear()
        mirrorBindingState.clear()
        silhouetteParamCapsCache.clear()
        engine.destroyTexture(white)
        engine.destroyTexture(whiteCubemap)
        for (m in listOf(prim, primMask, primBlend, primLit, primLitMask, particle, particleAdd, particleMultiply, particleScreen, flat, terrain, sky, water, underwater, clouds, stars)) engine.destroyMaterial(m)
        val optionalAndRetired: MutableSet<Material> = Collections.newSetFromMap(IdentityHashMap())
        primBlend2Pass?.let { optionalAndRetired.add(it) }
        primLitBlend?.let { optionalAndRetired.add(it) }
        primLitBlend2Pass?.let { optionalAndRetired.add(it) }
        primLitExt?.let { optionalAndRetired.add(it) }
        primLitExtMask?.let { optionalAndRetired.add(it) }
        primLitExtBlend?.let { optionalAndRetired.add(it) }
        primLitExtProbe?.let { optionalAndRetired.add(it) }
        primLitExtProbeMask?.let { optionalAndRetired.add(it) }
        primLitExtProbeBlend?.let { optionalAndRetired.add(it) }
        beacon?.let { optionalAndRetired.add(it) }
        auroraSky?.let { optionalAndRetired.add(it) }
        godRays?.let { optionalAndRetired.add(it) }
        weatherPrecip?.let { optionalAndRetired.add(it) }
        primMirror?.let { optionalAndRetired.add(it) }
        waterLit?.let { optionalAndRetired.add(it) }
        probeGgxPrefilter?.let { optionalAndRetired.add(it) }
        avatarSilhouette?.let { optionalAndRetired.add(it) }
        primLitRefract?.let { optionalAndRetired.add(it) }
        avatarSkinSss?.let { optionalAndRetired.add(it) }
        avatarSkinSssMask?.let { optionalAndRetired.add(it) }
        optionalAndRetired.addAll(instancedTintMaterials.values)
        optionalAndRetired.addAll(retiredMaterials)
        for (mat in optionalAndRetired) {
            if (safeMaterialObjectNativeHandle(mat) != 0L) {
                engine.destroyMaterial(mat)
            }
        }
        instancedTintMaterials.clear()
        failedInstancedTintMaterials.clear()
        retiredMaterials.clear()
        primBlend2Pass = null
        primLitBlend = null
        primLitBlend2Pass = null
        primLitExt = null
        primLitExtMask = null
        primLitExtBlend = null
        primLitExtProbe = null
        primLitExtProbeMask = null
        primLitExtProbeBlend = null
        beacon = null
        auroraSky = null
        godRays = null
        weatherPrecip = null
        primMirror = null
        waterLit = null
        probeGgxPrefilter = null
        avatarSilhouette = null
        primLitRefract = null
        avatarSkinSss = null
        avatarSkinSssMask = null
    }

    companion object {
        const val MATERIAL_PRIM_LIT: String = "prim_lit"
        const val MATERIAL_PRIM_LIT_LOW: String = "prim_lit_low"
        const val MATERIAL_PRIM_LIT_MASK: String = "prim_lit_mask"
        const val MATERIAL_PRIM_LIT_MASK_LOW: String = "prim_lit_mask_low"
        const val MATERIAL_TERRAIN: String = "terrain"
        const val MATERIAL_TERRAIN_LOW: String = "terrain_low"
        const val MATERIAL_PRIM_INSTANCED: String = "prim_instanced"
        const val MATERIAL_PRIM_MASK_INSTANCED: String = "prim_mask_instanced"
        const val MATERIAL_PRIM_BLEND_INSTANCED: String = "prim_blend_instanced"
        const val MATERIAL_PRIM_BLEND_2PASS_INSTANCED: String = "prim_blend_2pass_instanced"
        const val MATERIAL_PRIM_LIT_INSTANCED: String = "prim_lit_instanced"
        const val MATERIAL_PRIM_LIT_LOW_INSTANCED: String = "prim_lit_low_instanced"
        const val MATERIAL_PRIM_LIT_MASK_INSTANCED: String = "prim_lit_mask_instanced"
        const val MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED: String = "prim_lit_mask_low_instanced"
        const val MATERIAL_PRIM_LIT_BLEND_INSTANCED: String = "prim_lit_blend_instanced"
        const val MATERIAL_PRIM_LIT_BLEND_2PASS_INSTANCED: String = "prim_lit_blend_2pass_instanced"

        /**
         * Resolve the dedicated lazy-loaded `*_instanced` asset name for a canonical core prim
         * material name and [deviceTier], or `null` when [baseName] does not have an instanced-tint
         * variant (e.g., extended PBR, refractive, mirror, or avatar subsurface shaders).
         */
        fun resolveInstancedTintMaterialName(baseName: String, deviceTier: DeviceTier): String? = when (baseName) {
            "prim" -> MATERIAL_PRIM_INSTANCED

            "prim_mask" -> MATERIAL_PRIM_MASK_INSTANCED

            "prim_blend" -> MATERIAL_PRIM_BLEND_INSTANCED

            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> MATERIAL_PRIM_BLEND_2PASS_INSTANCED

            MATERIAL_PRIM_LIT -> if (usesLowTierLitMaterials(deviceTier)) {
                MATERIAL_PRIM_LIT_LOW_INSTANCED
            } else {
                MATERIAL_PRIM_LIT_INSTANCED
            }

            MATERIAL_PRIM_LIT_LOW -> MATERIAL_PRIM_LIT_LOW_INSTANCED

            MATERIAL_PRIM_LIT_MASK -> if (usesLowTierLitMaterials(deviceTier)) {
                MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED
            } else {
                MATERIAL_PRIM_LIT_MASK_INSTANCED
            }

            MATERIAL_PRIM_LIT_MASK_LOW -> MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED

            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> MATERIAL_PRIM_LIT_BLEND_INSTANCED

            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> MATERIAL_PRIM_LIT_BLEND_2PASS_INSTANCED

            else -> null
        }

        /** Returns whether [deviceTier] should load the stripped low-tier lit material bundles. */
        fun usesLowTierLitMaterials(deviceTier: DeviceTier): Boolean = deviceTier == DeviceTier.CONSTRAINED

        /** Resolve the opaque lit prim bundle name for [deviceTier]. */
        fun resolvePrimLitMaterialName(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
            MATERIAL_PRIM_LIT_LOW
        } else {
            MATERIAL_PRIM_LIT
        }

        /** Resolve the masked lit prim bundle name for [deviceTier]. */
        fun resolvePrimLitMaskMaterialName(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
            MATERIAL_PRIM_LIT_MASK_LOW
        } else {
            MATERIAL_PRIM_LIT_MASK
        }

        /** Resolve the terrain bundle name for [deviceTier]. */
        fun resolveTerrainMaterialName(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
            MATERIAL_TERRAIN_LOW
        } else {
            MATERIAL_TERRAIN
        }

        /** Resolve the tier-specific compiled `.filamat` asset name for a canonical core material name. */
        fun resolveCoreMaterialAssetName(canonicalName: String, deviceTier: DeviceTier): String = when (canonicalName) {
            MATERIAL_PRIM_LIT -> resolvePrimLitMaterialName(deviceTier)
            MATERIAL_PRIM_LIT_MASK -> resolvePrimLitMaskMaterialName(deviceTier)
            MATERIAL_TERRAIN -> resolveTerrainMaterialName(deviceTier)
            else -> canonicalName
        }

        /** Core materials required for first-frame world rendering. */
        val CORE_MATERIAL_NAMES: List<String> = listOf(
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "particle",
            "particle_add",
            "particle_multiply",
            "particle_screen",
            "flat",
            "terrain",
            "sky",
            "water",
            "underwater",
            "clouds",
            "stars",
        )

        /**
         * Resolve the canonical unlit material name for [Materials.face], routing double-sided
         * non-HUD blended faces to `prim_blend_2pass` only when [allowTwoPassBlend] is true.
         */
        fun selectUnlitMaterialName(
            blend: Boolean,
            masked: Boolean,
            doubleSided: Boolean,
            allowTwoPassBlend: Boolean,
            hud: Boolean = false,
        ): String = when {
            masked -> "prim_mask"
            blend && !hud && doubleSided && allowTwoPassBlend -> WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS
            blend -> WorldRenderOptimization.SHADER_PATH_PRIM_BLEND
            else -> "prim"
        }

        /**
         * Resolve the canonical lit-blend material name for [Materials.faceLitBlend], routing
         * double-sided blended faces to `prim_lit_blend_2pass` only when [allowTwoPassBlend] is true.
         */
        fun selectLitBlendMaterialName(
            doubleSided: Boolean,
            allowTwoPassBlend: Boolean,
        ): String = if (doubleSided && allowTwoPassBlend) {
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS
        } else {
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND
        }

        /** Optional materials compiled/loaded asynchronously and attached incrementally. */
        val OPTIONAL_MATERIAL_NAMES: List<String> = listOf(
            "beacon",
            "aurora_sky",
            "god_rays",
            "weather_precip",
            "probe_ggx_prefilter",
            "avatar_silhouette",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_WATER_LIT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )

        /** Optional and tier-gated materials eligible for async staging on runtime tier upgrades. */
        val TIER_STAGEABLE_MATERIAL_NAMES: List<String> =
            OPTIONAL_MATERIAL_NAMES + listOf(
                RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            )

        /**
         * Resolve the ordered list of core materials to preload and build at startup for [deviceTier],
         * omitting disabled blend materials and mapping lit/terrain bundles to their `*_low` variants
         * on constrained devices.
         */
        fun selectCoreStartupMaterialNames(deviceTier: DeviceTier): List<String> {
            val policy = RenderTierPolicy.forTier(deviceTier)
            return CORE_MATERIAL_NAMES
                .filter(policy::isMaterialEnabled)
                .map { resolveCoreMaterialAssetName(it, deviceTier) }
        }

        /** Returns whether `prim_mirror` should be loaded eagerly during [Materials] construction. */
        fun shouldLoadPrimMirrorAtStartup(deviceTier: DeviceTier, deferOptionalMaterials: Boolean = false): Boolean = !deferOptionalMaterials && RenderTierPolicy.forTier(deviceTier).allowPlanarMirrors

        /** Returns whether `water_lit` should be loaded eagerly during [Materials] construction. */
        fun shouldLoadWaterLitAtStartup(deviceTier: DeviceTier, deferOptionalMaterials: Boolean = false): Boolean = !deferOptionalMaterials && RenderTierPolicy.forTier(deviceTier).isMaterialEnabled(RenderTierPolicy.MATERIAL_WATER_LIT)

        /** Returns whether an optional/tier-gated material should be loaded eagerly during [Materials] construction. */
        fun shouldLoadOptionalMaterialAtStartup(
            deviceTier: DeviceTier,
            materialName: String,
            deferOptionalMaterials: Boolean = false,
        ): Boolean = !deferOptionalMaterials && RenderTierPolicy.forTier(deviceTier).isMaterialEnabled(materialName)

        /**
         * Resolve the ordered list of Phase 1 core shader warmup targets for [deviceTier],
         * filtering through [RenderTierPolicy.filterWarmupMaterialNames], gating optional
         * materials on their loaded state, and resolving `*_low` bundle names on constrained
         * devices.
         */
        fun selectCoreWarmupMaterialNames(
            deviceTier: DeviceTier,
            allowTwoPassBlend: Boolean = true,
            hasPrimMirror: Boolean = shouldLoadPrimMirrorAtStartup(deviceTier),
            hasWaterLit: Boolean = shouldLoadWaterLitAtStartup(deviceTier),
            hasAvatarSkinSss: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS),
            hasAvatarSkinSssMask: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK),
            hasPrimLitExt: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT),
            hasPrimLitExtMask: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK),
            hasPrimLitExtBlend: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND),
        ): List<String> = RenderTierPolicy.forTier(deviceTier).filterWarmupMaterialNames(
            materialNames = MaterialVariantWarmupCoordinator.CORE_WARMUP_MATERIAL_NAMES,
            allowTwoPassBlend = allowTwoPassBlend,
        ).filter { name ->
            when (name) {
                RenderTierPolicy.MATERIAL_PRIM_MIRROR -> hasPrimMirror
                RenderTierPolicy.MATERIAL_WATER_LIT -> hasWaterLit
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> hasAvatarSkinSss
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> hasAvatarSkinSssMask
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> hasPrimLitExt
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> hasPrimLitExtMask
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> hasPrimLitExtBlend
                else -> true
            }
        }.map { resolveCoreMaterialAssetName(it, deviceTier) }

        /**
         * Resolve the ordered list of Phase 2 secondary shader warmup targets for [deviceTier],
         * filtering through [RenderTierPolicy.filterWarmupMaterialNames] and gating each material
         * on its loaded state.
         */
        fun selectSecondaryWarmupMaterialNames(
            deviceTier: DeviceTier,
            hasPrimLitRefract: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
            hasUnderwater: Boolean = true,
            hasGodRays: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_GOD_RAYS),
            hasPrimLitExtProbe: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE),
            hasPrimLitExtProbeMask: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK),
            hasPrimLitExtProbeBlend: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND),
        ): List<String> = RenderTierPolicy.forTier(deviceTier).filterWarmupMaterialNames(
            materialNames = MaterialVariantWarmupCoordinator.SECONDARY_WARMUP_MATERIAL_NAMES,
        ).filter { name ->
            when (name) {
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> hasPrimLitRefract
                "underwater" -> hasUnderwater
                RenderTierPolicy.MATERIAL_GOD_RAYS -> hasGodRays
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> hasPrimLitExtProbe
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> hasPrimLitExtProbeMask
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> hasPrimLitExtProbeBlend
                else -> true
            }
        }

        /** Optional/tier-gated shaders that are disabled on [DeviceTier.CONSTRAINED] and unloaded on downgrade. */
        val TIER_DISABLEABLE_MATERIAL_NAMES: List<String> = listOf(
            RenderTierPolicy.MATERIAL_AURORA_SKY,
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_WATER_LIT,
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )

        /** Returns whether planar mirror routing (`prim_mirror`) is permitted on [deviceTier] with [hasPrimMirror]. */
        fun shouldUsePlanarMirror(deviceTier: DeviceTier, hasPrimMirror: Boolean): Boolean = RenderTierPolicy.forTier(deviceTier).allowPlanarMirrors && hasPrimMirror

        /** Returns `"prim_mirror"` when planar mirror routing is active, or `"prim_lit"` fallback when disabled/unavailable. */
        fun resolveMirrorShaderPath(deviceTier: DeviceTier, hasPrimMirror: Boolean): String = if (shouldUsePlanarMirror(deviceTier, hasPrimMirror)) {
            RenderTierPolicy.MATERIAL_PRIM_MIRROR
        } else {
            "prim_lit"
        }

        const val DEFAULT_MAX_UNLIT_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_UNLIT_INSTANCES
        const val DEFAULT_MAX_LIT_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES
        const val DEFAULT_MAX_LIT_MASKED_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_MASKED_INSTANCES
        const val DEFAULT_MAX_LIT_BLEND_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_BLEND_INSTANCES
        const val DEFAULT_MAX_MIRROR_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_MIRROR_INSTANCES
        const val DEFAULT_MAX_LIT_REFRACT_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_REFRACT_INSTANCES
        const val DEFAULT_MAX_AVATAR_SKIN_SSS_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES
        const val DEFAULT_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES

        const val DEFAULT_SKIN_SUBSURFACE_THICKNESS: Float = 0.35f
        const val DEFAULT_SKIN_SUBSURFACE_POWER: Float = 12.234f
        const val DEFAULT_SKIN_SUBSURFACE_COLOR_R: Float = 0.85f
        const val DEFAULT_SKIN_SUBSURFACE_COLOR_G: Float = 0.28f
        const val DEFAULT_SKIN_SUBSURFACE_COLOR_B: Float = 0.18f

        /** Per-tier ceilings for the [BoundedMaterialCache] maps owned by [Materials]. */
        data class MaterialCacheCaps(
            val maxUnlit: Int,
            val maxLit: Int,
            val maxLitMasked: Int,
            val maxLitBlend: Int,
            val maxMirror: Int = DEFAULT_MAX_MIRROR_INSTANCES,
            val maxLitRefract: Int = DEFAULT_MAX_LIT_REFRACT_INSTANCES,
            val maxAvatarSkinSss: Int = DEFAULT_MAX_AVATAR_SKIN_SSS_INSTANCES,
            val maxAvatarSkinSssMask: Int = DEFAULT_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES,
        ) {
            val total: Int get() = maxUnlit + maxLit + maxLitMasked + maxLitBlend
        }

        fun cacheCapsFor(deviceTier: DeviceTier): MaterialCacheCaps {
            val policy = RenderTierPolicy.forTier(deviceTier)
            return MaterialCacheCaps(
                maxUnlit = policy.maxUnlitMaterialInstances,
                maxLit = policy.maxLitMaterialInstances,
                maxLitMasked = policy.maxLitMaskedMaterialInstances,
                maxLitBlend = policy.maxLitBlendMaterialInstances,
                maxMirror = policy.maxMirrorMaterialInstances,
                maxLitRefract = policy.maxLitRefractMaterialInstances,
                maxAvatarSkinSss = policy.maxAvatarSkinSssMaterialInstances,
                maxAvatarSkinSssMask = policy.maxAvatarSkinSssMaskMaterialInstances,
            )
        }

        fun clampCacheCaps(
            deviceTier: DeviceTier,
            maxUnlit: Int,
            maxLit: Int,
            maxLitMasked: Int,
            maxLitBlend: Int,
            maxMirror: Int = cacheCapsFor(deviceTier).maxMirror,
            maxLitRefract: Int = cacheCapsFor(deviceTier).maxLitRefract,
            maxAvatarSkinSss: Int = cacheCapsFor(deviceTier).maxAvatarSkinSss,
            maxAvatarSkinSssMask: Int = cacheCapsFor(deviceTier).maxAvatarSkinSssMask,
        ): MaterialCacheCaps {
            val tierCaps = cacheCapsFor(deviceTier)
            return MaterialCacheCaps(
                maxUnlit = minOf(maxUnlit, tierCaps.maxUnlit),
                maxLit = minOf(maxLit, tierCaps.maxLit),
                maxLitMasked = minOf(maxLitMasked, tierCaps.maxLitMasked),
                maxLitBlend = minOf(maxLitBlend, tierCaps.maxLitBlend),
                maxMirror = minOf(maxMirror, tierCaps.maxMirror),
                maxLitRefract = minOf(maxLitRefract, tierCaps.maxLitRefract),
                maxAvatarSkinSss = minOf(maxAvatarSkinSss, tierCaps.maxAvatarSkinSss),
                maxAvatarSkinSssMask = minOf(maxAvatarSkinSssMask, tierCaps.maxAvatarSkinSssMask),
            )
        }

        /**
         * Initializes all base `prim.mat` uniforms and fallback samplers (including `uEmissiveMap`
         * so Filament's `FMaterialInstance::commit()` never sees an unbound sampler) for a
         * caller-owned unlit terrain instance.
         */
        internal fun applyUnlitTerrainBaseParams(
            colorR: Float,
            colorG: Float,
            colorB: Float,
            colorA: Float,
            outputLinear: Boolean,
            setFloat: (String, Float) -> Unit,
            setFloat3: (String, Float, Float, Float) -> Unit,
            setFloat4: (String, Float, Float, Float, Float) -> Unit,
            setFallbackSampler: (String) -> Unit,
        ) {
            setFloat4("uColor", colorR, colorG, colorB, colorA)
            setFloat4("uBaseColorFactor", 1f, 1f, 1f, 1f)
            setFloat("uGlow", 0f)
            setFloat("uFullbright", 0f)
            setFloat("uUseTexture", 0f)
            setFloat4("uUvXform", 1f, 1f, 0f, 0f)
            setFloat("uRotation", 0f)
            setFloat4("uKhrXform", 0f, 0f, 1f, 1f)
            setFloat("uKhrRotation", 0f)
            setFloat("uOutputLinear", if (outputLinear) 1f else 0f)
            setFallbackSampler("uTexture")
            setFloat3("uEmissive", 0f, 0f, 0f)
            setFloat("uUseEmissiveMap", 0f)
            setFloat4("uKhrEmissiveXform", 0f, 0f, 1f, 1f)
            setFloat("uKhrEmissiveRotation", 0f)
            setFallbackSampler("uEmissiveMap")
        }

        internal fun resolveUnlitFullbright(hud: Boolean, fullbright: Boolean, unlit: Boolean): Float = if (hud || fullbright || unlit) 1f else 0f

        internal data class LitBlendUnlitFallbackArgs<T>(
            val app: FaceAppearance,
            val texture: T?,
            val blend: Boolean,
            val light: Lighting,
            val doubleSided: Boolean,
            val isolationKey: Long,
            val outputLinear: Boolean,
            val hud: Boolean,
            val pbr: ResolvedPbr,
            val khr: TextureTransform?,
            val masked: Boolean,
            val baseTextureRequiresShaderSrgbDecode: Boolean,
            val allowTwoPassBlend: Boolean,
            val emissiveTexture: T?,
            val emissiveKhr: TextureTransform?,
            val emissiveTextureRequiresShaderSrgbDecode: Boolean,
        )

        /**
         * Builds the unlit [face] fallback arguments for [Materials.faceLitBlend] when
         * `prim_lit_blend` / `prim_lit_blend_2pass` are unavailable (constrained devices or during
         * warmup), preserving PBR emissive texture, KHR UV transform, and shader sRGB decode flags.
         */
        internal fun <T> buildLitBlendUnlitFallbackArgs(
            app: FaceAppearance,
            texture: T?,
            light: Lighting,
            pbr: ResolvedPbr?,
            isolationKey: Long,
            khr: TextureTransform?,
            baseTextureRequiresShaderSrgbDecode: Boolean,
            allowTwoPassBlend: Boolean,
            emissiveTexture: T?,
            emissiveKhr: TextureTransform?,
            emissiveTextureRequiresShaderSrgbDecode: Boolean,
        ): LitBlendUnlitFallbackArgs<T> {
            val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
            return LitBlendUnlitFallbackArgs(
                app = app,
                texture = texture,
                blend = true,
                light = light,
                doubleSided = resolved.doubleSided,
                isolationKey = isolationKey,
                outputLinear = true,
                hud = false,
                pbr = resolved,
                khr = khr,
                masked = false,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                allowTwoPassBlend = allowTwoPassBlend,
                emissiveTexture = emissiveTexture,
                emissiveKhr = emissiveKhr,
                emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            )
        }

        private const val NO_WATER_FOG_HEIGHT: Float = UnlitAndParticleFogBindingLogic.NO_WATER_FOG_HEIGHT
        private val HUD_NO_FOG_COLOR: FloatArray = UnlitAndParticleFogBindingLogic.HUD_NO_FOG_COLOR
        private val HUD_NEUTRAL_LIGHTING: Lighting = Lighting(
            lightDir = floatArrayOf(0f, 0f, 1f),
            lightColor = floatArrayOf(1f, 1f, 1f),
            ambient = floatArrayOf(1f, 1f, 1f),
        )
    }
}
