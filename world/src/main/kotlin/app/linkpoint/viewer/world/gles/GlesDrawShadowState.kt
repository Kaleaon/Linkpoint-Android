package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-Kotlin draw-loop shadow-state tracker allocated once on [GlesWorldRenderer] to skip
 * redundant `GLES20.glUniform*` and `GLES20.glActiveTexture` JNI calls when consecutive draw
 * items share unchanged state.
 *
 * All fields are primitives or fixed-size primitive arrays (zero per-draw allocations).
 * Negative uniform locations (`loc < 0`, e.g. absent PBR uniforms on ES 2.0 fallback) skip both
 * state mutation and uploads. IEEE-754 `Float.NaN != Float.NaN` naturally forces re-upload.
 */
internal class GlesDrawShadowState {
    var activeTextureUnit: Int = -1
        private set

    private var lastUboBoneMatrices: FloatArray? = null
    private var lastUboBoneCount: Int = -1
    private var entryCullEnabled: Boolean = true
    private var currentCullEnabled: Boolean = true
    private var entryCullFaceMode: Int = GLES20.GL_BACK
    private var currentCullFaceMode: Int = GLES20.GL_BACK

    val isCullFaceEnabled: Boolean get() = currentCullEnabled
    val cullFaceMode: Int get() = currentCullFaceMode

    private var lastBoneMatrices: FloatArray? = null
    private var lastBoneCount: Int = -1

    private var pbrParamsValid = false
    private var lastMetallic = 0f
    private var lastRoughness = 0f
    private var lastIsPbrFlag = 0f

    private var lastPbrMapFlagsMask = -1
    private var lastPbrMapFlipYMask = -1
    private var lastSpecularMapParamsMask = -1

    private var normalScaleValid = false
    private var lastNormalScale = 1f

    private var occlusionStrengthValid = false
    private var lastOcclusionStrength = 0f

    private var iorValid = false
    private var lastIor = GltfMaterial.DEFAULT_IOR

    private var gltfSpecularValid = false
    private var lastGltfSpecR = 1f
    private var lastGltfSpecG = 1f
    private var lastGltfSpecB = 1f
    private var lastGltfSpecFactor = 1f

    private var clearCoatParamsValid = false
    private var lastClearCoatFactor = 0f
    private var lastClearCoatRoughness = 0f

    private var sheenParamsValid = false
    private var lastSheenColorR = 0f
    private var lastSheenColorG = 0f
    private var lastSheenColorB = 0f
    private var lastSheenRoughness = 0f

    private var extMapFlagsValid = false
    private var lastExtHasClearcoat = 0f
    private var lastExtHasClearcoatNormal = 0f
    private var lastExtHasSheen = 0f
    private var lastExtHasAnisotropy = 0f

    private var lastExtMapFlipYMask = -1

    private var extChannelParamsValid = false
    private var lastClearcoatChannelMask = 0f
    private var lastSheenChannelMask = 0f
    private var lastClearcoatNormalScale = 1f
    private var lastDiffuseTransmissionChannelMask = 0f

    private var anisotropyParamsValid = false
    private var lastAnisoStrength = 0f
    private var lastAnisoCosRot = 1f
    private var lastAnisoSinRot = 0f

    private var iridescenceParamsValid = false
    private var lastIridFactor = 0f
    private var lastIridIor = 1.3f
    private var lastIridThickness = 0f

    private var subsurfaceParamsValid = false
    private var lastSubsurfaceThickness = 0f
    private var lastSubsurfacePower = 0f

    private var subsurfaceColorValid = false
    private var lastSubsurfaceColorR = 0f
    private var lastSubsurfaceColorG = 0f
    private var lastSubsurfaceColorB = 0f

    private var transmissionParamsValid = false
    private var lastTransmissionFactor = 0f
    private var lastThicknessFactor = 0f
    private var lastRefractAvailable = 0f

    private var volumeAbsorptionValid = false
    private var lastAbsorptionR = 0f
    private var lastAbsorptionG = 0f
    private var lastAbsorptionB = 0f

    private var lastTransmissionMapParamsMask = -1

    private val khrXformValid = BooleanArray(KHR_SLOT_COUNT)
    private val khrOffsetU = FloatArray(KHR_SLOT_COUNT)
    private val khrOffsetV = FloatArray(KHR_SLOT_COUNT)
    private val khrScaleU = FloatArray(KHR_SLOT_COUNT)
    private val khrScaleV = FloatArray(KHR_SLOT_COUNT)

    private val khrRotValid = BooleanArray(KHR_SLOT_COUNT)
    private val khrRotation = FloatArray(KHR_SLOT_COUNT)

    private var emissiveValid = false
    private var lastEmissiveR = 0f
    private var lastEmissiveG = 0f
    private var lastEmissiveB = 0f

    private var lastEmissiveMask = -1
    private var lastLegacyNormalUv = -1
    private var lastLegacySpecularMode = -1

    private var specColorValid = false
    private var lastSpecColorR = 0f
    private var lastSpecColorG = 0f
    private var lastSpecColorB = 0f

    private var specExpValid = false
    private var lastSpecExp = 0f

    private var envIntensityValid = false
    private var lastEnvIntensity = 0f

    private var lastModelMatrix: FloatArray? = null

    private var colorValid = false
    private var lastColorR = 0f
    private var lastColorG = 0f
    private var lastColorB = 0f
    private var lastColorA = 0f

    private var uvTransformValid = false
    private var lastRepeatU = 0f
    private var lastRepeatV = 0f
    private var lastOffsetU = 0f
    private var lastOffsetV = 0f

    private var uvRotValid = false
    private var lastCosRot = 0f
    private var lastSinRot = 0f

    private var lastTexFlipY = -1
    private var lastColorTexLinearMask = -1

    private var alphaCutoffValid = false
    private var lastAlphaCutoff = 0f

    private var glowValid = false
    private var lastGlow = 0f

    private var lastFullbright = -1

    /**
     * Reset all per-program uniform shadow state, pass-level UBO bone tracking, cull-face state,
     * and mark the active texture unit unknown for a new bucket pass.
     */
    fun beginPass(
        initialCullEnabled: Boolean = true,
        initialCullFaceMode: Int = GLES20.GL_BACK,
    ) {
        reset()
        activeTextureUnit = -1
        lastUboBoneMatrices = null
        lastUboBoneCount = -1
        entryCullEnabled = initialCullEnabled
        currentCullEnabled = initialCullEnabled
        entryCullFaceMode = initialCullFaceMode
        currentCullFaceMode = initialCullFaceMode
    }

    /** Reset all per-program uniform shadow state (called on every `prog !== activeProg` switch or new pass). */
    fun reset() {
        lastBoneMatrices = null
        lastBoneCount = -1
        pbrParamsValid = false
        lastPbrMapFlagsMask = -1
        lastPbrMapFlipYMask = -1
        lastSpecularMapParamsMask = -1
        normalScaleValid = false
        occlusionStrengthValid = false
        iorValid = false
        gltfSpecularValid = false
        clearCoatParamsValid = false
        sheenParamsValid = false
        extMapFlagsValid = false
        lastExtMapFlipYMask = -1
        extChannelParamsValid = false
        anisotropyParamsValid = false
        iridescenceParamsValid = false
        subsurfaceParamsValid = false
        subsurfaceColorValid = false
        transmissionParamsValid = false
        volumeAbsorptionValid = false
        lastTransmissionMapParamsMask = -1
        khrXformValid.fill(false)
        khrRotValid.fill(false)
        emissiveValid = false
        lastEmissiveMask = -1
        lastLegacyNormalUv = -1
        lastLegacySpecularMode = -1
        specColorValid = false
        specExpValid = false
        envIntensityValid = false
        lastModelMatrix = null
        colorValid = false
        uvTransformValid = false
        uvRotValid = false
        lastTexFlipY = -1
        lastColorTexLinearMask = -1
        alphaCutoffValid = false
        glowValid = false
        lastFullbright = -1
    }

    fun shouldActivateTextureUnit(unit: Int): Boolean {
        if (activeTextureUnit == unit) return false
        activeTextureUnit = unit
        return true
    }

    /**
     * Returns true if a non-zero texture unit (1..7) is currently active so `drawBucket()` can
     * restore `GL_TEXTURE0` before returning to downstream passes (water, particles, HUD).
     */
    fun shouldRestoreTextureUnit0(): Boolean {
        if (activeTextureUnit <= 0) return false
        activeTextureUnit = 0
        return true
    }

    fun shouldChangeCullFace(wantCull: Boolean): Boolean {
        if (wantCull == currentCullEnabled) return false
        currentCullEnabled = wantCull
        return true
    }

    /**
     * Returns true if `GL_CULL_FACE` currently differs from the pass-entry state so `drawBucket()`
     * can restore it before returning to downstream passes.
     */
    fun shouldRestoreCullFace(): Boolean {
        if (currentCullEnabled == entryCullEnabled) return false
        currentCullEnabled = entryCullEnabled
        return true
    }

    fun shouldChangeCullFaceMode(wantMode: Int): Boolean {
        if (wantMode == currentCullFaceMode) return false
        currentCullFaceMode = wantMode
        return true
    }

    /**
     * Returns true if the cull-face mode (`glCullFace`) currently differs from the pass-entry
     * mode so `drawBucket()` can restore `GL_BACK` before returning to downstream passes.
     */
    fun shouldRestoreCullFaceMode(): Boolean {
        if (currentCullFaceMode == entryCullFaceMode) return false
        currentCullFaceMode = entryCullFaceMode
        return true
    }

    /**
     * Pass-level UBO bone upload tracker: returns true when either the bone array reference or
     * uploaded bone [count] differs from the last UBO upload in this pass. Persists across
     * per-program [reset] calls because the bone UBO binding is shared across programs.
     */
    fun shouldUploadBoneUbo(boneMatrices: FloatArray, count: Int): Boolean {
        if (count <= 0) return false
        if (lastUboBoneMatrices === boneMatrices && lastUboBoneCount == count) return false
        lastUboBoneMatrices = boneMatrices
        lastUboBoneCount = count
        return true
    }

    fun shouldUploadBones(loc: Int, boneMatrices: FloatArray, count: Int): Boolean {
        if (loc < 0) return false
        if (lastBoneMatrices === boneMatrices && lastBoneCount == count) return false
        lastBoneMatrices = boneMatrices
        lastBoneCount = count
        return true
    }

    fun shouldUploadPbrParams(loc: Int, metallic: Float, roughness: Float, isPbrFlag: Float): Boolean {
        if (loc < 0) return false
        if (pbrParamsValid &&
            lastMetallic == metallic &&
            lastRoughness == roughness &&
            lastIsPbrFlag == isPbrFlag
        ) {
            return false
        }
        pbrParamsValid = true
        lastMetallic = metallic
        lastRoughness = roughness
        lastIsPbrFlag = isPbrFlag
        return true
    }

    fun shouldUploadPbrMapFlags(
        loc: Int,
        hasNormalMap: Boolean,
        hasMrMap: Boolean,
        hasEmissiveMap: Boolean,
        occlusionMode: Float = LitMaterial.OCCLUSION_MODE_NONE,
    ): Boolean {
        if (loc < 0) return false
        val occBits =
            when {
                occlusionMode > 1.5f -> 2
                occlusionMode > 0.5f -> 1
                else -> 0
            }
        val mask =
            (if (hasNormalMap) 1 else 0) or
                (if (hasMrMap) 2 else 0) or
                (if (hasEmissiveMap) 4 else 0) or
                (occBits shl 3)
        if (mask == lastPbrMapFlagsMask) return false
        lastPbrMapFlagsMask = mask
        return true
    }

    fun shouldUploadPbrMapFlipY(
        loc: Int,
        normalFlip: Boolean,
        mrFlip: Boolean,
        emissiveFlip: Boolean,
        occlusionFlip: Boolean = false,
    ): Boolean {
        if (loc < 0) return false
        val mask =
            (if (normalFlip) 1 else 0) or
                (if (mrFlip) 2 else 0) or
                (if (emissiveFlip) 4 else 0) or
                (if (occlusionFlip) 8 else 0)
        if (mask == lastPbrMapFlipYMask) return false
        lastPbrMapFlipYMask = mask
        return true
    }

    fun shouldUploadSpecularMapParams(
        loc: Int,
        hasSpecularMap: Boolean,
        specularFlipY: Boolean,
        specularTexLinear: Boolean,
        specularChannelMask: Float = if (hasSpecularMap) 3f else 0f,
    ): Boolean {
        if (loc < 0) return false
        val channelBits =
            when {
                !hasSpecularMap || specularChannelMask < 0.5f -> 0
                specularChannelMask < 1.5f -> 1
                specularChannelMask < 2.5f -> 2
                else -> 3
            }
        val mask =
            (if (hasSpecularMap) 1 else 0) or
                (if (specularFlipY) 2 else 0) or
                (if (specularTexLinear) 4 else 0) or
                (channelBits shl 3)
        if (mask == lastSpecularMapParamsMask) return false
        lastSpecularMapParamsMask = mask
        return true
    }

    fun shouldUploadNormalScale(loc: Int, normalScale: Float): Boolean {
        if (loc < 0) return false
        if (normalScaleValid && lastNormalScale == normalScale) return false
        normalScaleValid = true
        lastNormalScale = normalScale
        return true
    }

    fun shouldUploadOcclusionStrength(loc: Int, occlusionStrength: Float): Boolean {
        if (loc < 0) return false
        if (occlusionStrengthValid && lastOcclusionStrength == occlusionStrength) return false
        occlusionStrengthValid = true
        lastOcclusionStrength = occlusionStrength
        return true
    }

    fun shouldUploadIor(loc: Int, ior: Float): Boolean {
        if (loc < 0) return false
        if (iorValid && lastIor == ior) return false
        iorValid = true
        lastIor = ior
        return true
    }

    fun shouldUploadGltfSpecular(
        loc: Int,
        r: Float,
        g: Float,
        b: Float,
        factor: Float,
    ): Boolean {
        if (loc < 0) return false
        if (gltfSpecularValid &&
            lastGltfSpecR == r &&
            lastGltfSpecG == g &&
            lastGltfSpecB == b &&
            lastGltfSpecFactor == factor
        ) {
            return false
        }
        gltfSpecularValid = true
        lastGltfSpecR = r
        lastGltfSpecG = g
        lastGltfSpecB = b
        lastGltfSpecFactor = factor
        return true
    }

    fun shouldUploadClearCoatParams(
        loc: Int,
        factor: Float,
        roughness: Float,
    ): Boolean {
        if (loc < 0) return false
        if (clearCoatParamsValid &&
            lastClearCoatFactor == factor &&
            lastClearCoatRoughness == roughness
        ) {
            return false
        }
        clearCoatParamsValid = true
        lastClearCoatFactor = factor
        lastClearCoatRoughness = roughness
        return true
    }

    fun shouldUploadSheenParams(
        loc: Int,
        r: Float,
        g: Float,
        b: Float,
        roughness: Float,
    ): Boolean {
        if (loc < 0) return false
        if (sheenParamsValid &&
            lastSheenColorR == r &&
            lastSheenColorG == g &&
            lastSheenColorB == b &&
            lastSheenRoughness == roughness
        ) {
            return false
        }
        sheenParamsValid = true
        lastSheenColorR = r
        lastSheenColorG = g
        lastSheenColorB = b
        lastSheenRoughness = roughness
        return true
    }

    fun shouldUploadSubsurfaceParams(
        loc: Int,
        thickness: Float,
        power: Float,
    ): Boolean {
        if (loc < 0) return false
        if (subsurfaceParamsValid &&
            lastSubsurfaceThickness == thickness &&
            lastSubsurfacePower == power
        ) {
            return false
        }
        subsurfaceParamsValid = true
        lastSubsurfaceThickness = thickness
        lastSubsurfacePower = power
        return true
    }

    fun shouldUploadSubsurfaceColor(
        loc: Int,
        r: Float,
        g: Float,
        b: Float,
    ): Boolean {
        if (loc < 0) return false
        if (subsurfaceColorValid &&
            lastSubsurfaceColorR == r &&
            lastSubsurfaceColorG == g &&
            lastSubsurfaceColorB == b
        ) {
            return false
        }
        subsurfaceColorValid = true
        lastSubsurfaceColorR = r
        lastSubsurfaceColorG = g
        lastSubsurfaceColorB = b
        return true
    }

    fun shouldUploadTransmissionParams(
        loc: Int,
        transmissionFactor: Float,
        thicknessFactor: Float,
        refractAvailable: Float,
    ): Boolean {
        if (loc < 0) return false
        if (transmissionParamsValid &&
            lastTransmissionFactor == transmissionFactor &&
            lastThicknessFactor == thicknessFactor &&
            lastRefractAvailable == refractAvailable
        ) {
            return false
        }
        transmissionParamsValid = true
        lastTransmissionFactor = transmissionFactor
        lastThicknessFactor = thicknessFactor
        lastRefractAvailable = refractAvailable
        return true
    }

    fun shouldUploadVolumeAbsorption(
        loc: Int,
        r: Float,
        g: Float,
        b: Float,
    ): Boolean {
        if (loc < 0) return false
        if (volumeAbsorptionValid &&
            lastAbsorptionR == r &&
            lastAbsorptionG == g &&
            lastAbsorptionB == b
        ) {
            return false
        }
        volumeAbsorptionValid = true
        lastAbsorptionR = r
        lastAbsorptionG = g
        lastAbsorptionB = b
        return true
    }

    fun shouldUploadTransmissionMapParams(
        loc: Int,
        hasMap: Boolean,
        flipY: Boolean,
        channelMask: Float,
    ): Boolean {
        if (loc < 0) return false
        val channelBits =
            when {
                !hasMap || channelMask < 0.5f -> 0
                channelMask < 1.5f -> 1
                channelMask < 2.5f -> 2
                else -> 3
            }
        val mask =
            (if (hasMap) 1 else 0) or
                (if (flipY) 2 else 0) or
                (channelBits shl 2)
        if (mask == lastTransmissionMapParamsMask) return false
        lastTransmissionMapParamsMask = mask
        return true
    }

    fun shouldUploadKhrXform(
        slot: Int,
        loc: Int,
        offsetU: Float,
        offsetV: Float,
        scaleU: Float,
        scaleV: Float,
    ): Boolean {
        if (loc < 0) return false
        if (khrXformValid[slot] &&
            khrOffsetU[slot] == offsetU &&
            khrOffsetV[slot] == offsetV &&
            khrScaleU[slot] == scaleU &&
            khrScaleV[slot] == scaleV
        ) {
            return false
        }
        khrXformValid[slot] = true
        khrOffsetU[slot] = offsetU
        khrOffsetV[slot] = offsetV
        khrScaleU[slot] = scaleU
        khrScaleV[slot] = scaleV
        return true
    }

    fun shouldUploadKhrRot(slot: Int, loc: Int, rotation: Float): Boolean {
        if (loc < 0) return false
        if (khrRotValid[slot] && khrRotation[slot] == rotation) return false
        khrRotValid[slot] = true
        khrRotation[slot] = rotation
        return true
    }

    fun shouldUploadEmissiveFactor(loc: Int, r: Float, g: Float, b: Float): Boolean {
        if (loc < 0) return false
        if (emissiveValid && lastEmissiveR == r && lastEmissiveG == g && lastEmissiveB == b) {
            return false
        }
        emissiveValid = true
        lastEmissiveR = r
        lastEmissiveG = g
        lastEmissiveB = b
        return true
    }

    fun shouldUploadEmissiveMask(loc: Int, emissiveMask: Boolean): Boolean {
        if (loc < 0) return false
        val v = if (emissiveMask) 1 else 0
        if (v == lastEmissiveMask) return false
        lastEmissiveMask = v
        return true
    }

    fun shouldUploadLegacyNormalUv(loc: Int, legacyNormalUv: Boolean): Boolean {
        if (loc < 0) return false
        val v = if (legacyNormalUv) 1 else 0
        if (v == lastLegacyNormalUv) return false
        lastLegacyNormalUv = v
        return true
    }

    fun shouldUploadLegacySpecularMode(loc: Int, legacySpecularMode: Boolean): Boolean {
        if (loc < 0) return false
        val v = if (legacySpecularMode) 1 else 0
        if (v == lastLegacySpecularMode) return false
        lastLegacySpecularMode = v
        return true
    }

    fun shouldUploadSpecColor(loc: Int, r: Float, g: Float, b: Float): Boolean {
        if (loc < 0) return false
        if (specColorValid && lastSpecColorR == r && lastSpecColorG == g && lastSpecColorB == b) {
            return false
        }
        specColorValid = true
        lastSpecColorR = r
        lastSpecColorG = g
        lastSpecColorB = b
        return true
    }

    fun shouldUploadSpecExp(loc: Int, specExp: Float): Boolean {
        if (loc < 0) return false
        if (specExpValid && lastSpecExp == specExp) return false
        specExpValid = true
        lastSpecExp = specExp
        return true
    }

    fun shouldUploadEnvIntensity(loc: Int, envIntensity: Float): Boolean {
        if (loc < 0) return false
        if (envIntensityValid && lastEnvIntensity == envIntensity) return false
        envIntensityValid = true
        lastEnvIntensity = envIntensity
        return true
    }

    fun shouldUploadModel(loc: Int, modelMatrix: FloatArray): Boolean {
        if (loc < 0) return false
        if (lastModelMatrix === modelMatrix) return false
        lastModelMatrix = modelMatrix
        return true
    }

    fun shouldUploadColor(loc: Int, r: Float, g: Float, b: Float, a: Float): Boolean {
        if (loc < 0) return false
        if (colorValid && lastColorR == r && lastColorG == g && lastColorB == b && lastColorA == a) {
            return false
        }
        colorValid = true
        lastColorR = r
        lastColorG = g
        lastColorB = b
        lastColorA = a
        return true
    }

    fun shouldUploadUvTransform(
        loc: Int,
        repeatU: Float,
        repeatV: Float,
        offsetU: Float,
        offsetV: Float,
    ): Boolean {
        if (loc < 0) return false
        if (uvTransformValid &&
            lastRepeatU == repeatU &&
            lastRepeatV == repeatV &&
            lastOffsetU == offsetU &&
            lastOffsetV == offsetV
        ) {
            return false
        }
        uvTransformValid = true
        lastRepeatU = repeatU
        lastRepeatV = repeatV
        lastOffsetU = offsetU
        lastOffsetV = offsetV
        return true
    }

    fun shouldUploadUvRot(loc: Int, cosRot: Float, sinRot: Float): Boolean {
        if (loc < 0) return false
        if (uvRotValid && lastCosRot == cosRot && lastSinRot == sinRot) return false
        uvRotValid = true
        lastCosRot = cosRot
        lastSinRot = sinRot
        return true
    }

    fun shouldUploadTexFlipY(loc: Int, flipY: Boolean): Boolean {
        if (loc < 0) return false
        val v = if (flipY) 1 else 0
        if (v == lastTexFlipY) return false
        lastTexFlipY = v
        return true
    }

    fun shouldUploadColorTexLinear(
        loc: Int,
        baseLinear: Boolean,
        emissiveLinear: Boolean,
    ): Boolean {
        if (loc < 0) return false
        val mask = (if (baseLinear) 1 else 0) or (if (emissiveLinear) 2 else 0)
        if (mask == lastColorTexLinearMask) return false
        lastColorTexLinearMask = mask
        return true
    }

    fun shouldUploadAlphaCutoff(loc: Int, alphaCutoff: Float): Boolean {
        if (loc < 0) return false
        if (alphaCutoffValid && lastAlphaCutoff == alphaCutoff) return false
        alphaCutoffValid = true
        lastAlphaCutoff = alphaCutoff
        return true
    }

    fun shouldUploadGlow(loc: Int, glow: Float): Boolean {
        if (loc < 0) return false
        if (glowValid && lastGlow == glow) return false
        glowValid = true
        lastGlow = glow
        return true
    }

    fun shouldUploadFullbright(loc: Int, fullbright: Boolean): Boolean {
        if (loc < 0) return false
        val v = if (fullbright) 1 else 0
        if (v == lastFullbright) return false
        lastFullbright = v
        return true
    }

    fun shouldUploadExtMapFlags(
        loc: Int,
        hasClearcoat: Float,
        hasClearcoatNormal: Float,
        hasSheen: Float,
        hasAnisotropy: Float,
    ): Boolean {
        if (loc < 0) return false
        if (extMapFlagsValid &&
            lastExtHasClearcoat == hasClearcoat &&
            lastExtHasClearcoatNormal == hasClearcoatNormal &&
            lastExtHasSheen == hasSheen &&
            lastExtHasAnisotropy == hasAnisotropy
        ) {
            return false
        }
        extMapFlagsValid = true
        lastExtHasClearcoat = hasClearcoat
        lastExtHasClearcoatNormal = hasClearcoatNormal
        lastExtHasSheen = hasSheen
        lastExtHasAnisotropy = hasAnisotropy
        return true
    }

    fun shouldUploadExtMapFlipY(
        loc: Int,
        clearcoatFlipY: Boolean,
        clearcoatNormalFlipY: Boolean,
        sheenFlipY: Boolean,
        anisotropyFlipY: Boolean,
    ): Boolean {
        if (loc < 0) return false
        val mask =
            (if (clearcoatFlipY) 1 else 0) or
                (if (clearcoatNormalFlipY) 2 else 0) or
                (if (sheenFlipY) 4 else 0) or
                (if (anisotropyFlipY) 8 else 0)
        if (mask == lastExtMapFlipYMask) return false
        lastExtMapFlipYMask = mask
        return true
    }

    fun shouldUploadExtChannelParams(
        loc: Int,
        clearcoatMask: Float,
        sheenMask: Float,
        clearcoatNormalScale: Float,
        diffuseTransmissionMask: Float = 0f,
    ): Boolean {
        if (loc < 0) return false
        if (extChannelParamsValid &&
            lastClearcoatChannelMask == clearcoatMask &&
            lastSheenChannelMask == sheenMask &&
            lastClearcoatNormalScale == clearcoatNormalScale &&
            lastDiffuseTransmissionChannelMask == diffuseTransmissionMask
        ) {
            return false
        }
        extChannelParamsValid = true
        lastClearcoatChannelMask = clearcoatMask
        lastSheenChannelMask = sheenMask
        lastClearcoatNormalScale = clearcoatNormalScale
        lastDiffuseTransmissionChannelMask = diffuseTransmissionMask
        return true
    }

    fun shouldUploadAnisotropyParams(
        loc: Int,
        strength: Float,
        cosRot: Float,
        sinRot: Float,
    ): Boolean {
        if (loc < 0) return false
        if (anisotropyParamsValid &&
            lastAnisoStrength == strength &&
            lastAnisoCosRot == cosRot &&
            lastAnisoSinRot == sinRot
        ) {
            return false
        }
        anisotropyParamsValid = true
        lastAnisoStrength = strength
        lastAnisoCosRot = cosRot
        lastAnisoSinRot = sinRot
        return true
    }

    fun shouldUploadIridescenceParams(
        loc: Int,
        factor: Float,
        ior: Float,
        thickness: Float,
    ): Boolean {
        if (loc < 0) return false
        if (iridescenceParamsValid &&
            lastIridFactor == factor &&
            lastIridIor == ior &&
            lastIridThickness == thickness
        ) {
            return false
        }
        iridescenceParamsValid = true
        lastIridFactor = factor
        lastIridIor = ior
        lastIridThickness = thickness
        return true
    }

    companion object {
        const val KHR_SLOT_BASE = 0
        const val KHR_SLOT_NORMAL = 1
        const val KHR_SLOT_MR = 2
        const val KHR_SLOT_EMISSIVE = 3
        const val KHR_SLOT_OCCLUSION = 4
        const val KHR_SLOT_SPECULAR = 5
        const val KHR_SLOT_TRANSMISSION = 6
        const val KHR_SLOT_THICKNESS = 7
        const val KHR_SLOT_CLEARCOAT = 8
        const val KHR_SLOT_CLEARCOAT_NORMAL = 9
        const val KHR_SLOT_SHEEN = 10
        const val KHR_SLOT_ANISOTROPY = 11
        const val KHR_SLOT_COUNT = 12
    }
}

/**
 * Executes a bucket draw item with the GLES face-culling policy:
 * - Transparent double-sided items render in two passes in place (`GL_FRONT` culled for back
 *   faces, then `GL_BACK` culled for front faces) to prevent inside-out self-sorting while
 *   preserving back-to-front inter-item order.
 * - Transparent single-sided items render once with `GL_BACK` culled.
 * - Opaque / alpha-masked items keep face culling enabled (`GL_BACK`) for single-sided meshes
 *   and disabled for double-sided meshes.
 */
internal inline fun drawGlesItemWithCullPolicy(
    isTransparentPass: Boolean,
    doubleSided: Boolean,
    shadowState: GlesDrawShadowState,
    setCullEnabled: (Boolean) -> Unit,
    setCullFaceMode: (Int) -> Unit,
    drawOnce: () -> Unit,
) {
    if (isTransparentPass) {
        if (shadowState.shouldChangeCullFace(true)) {
            setCullEnabled(true)
        }
        if (doubleSided) {
            if (shadowState.shouldChangeCullFaceMode(GLES20.GL_FRONT)) {
                setCullFaceMode(GLES20.GL_FRONT)
            }
            drawOnce()
            if (shadowState.shouldChangeCullFaceMode(GLES20.GL_BACK)) {
                setCullFaceMode(GLES20.GL_BACK)
            }
            drawOnce()
        } else {
            if (shadowState.shouldChangeCullFaceMode(GLES20.GL_BACK)) {
                setCullFaceMode(GLES20.GL_BACK)
            }
            drawOnce()
        }
    } else {
        val wantCull = !doubleSided
        if (shadowState.shouldChangeCullFace(wantCull)) {
            setCullEnabled(wantCull)
        }
        if (wantCull && shadowState.shouldChangeCullFaceMode(GLES20.GL_BACK)) {
            setCullFaceMode(GLES20.GL_BACK)
        }
        drawOnce()
    }
}

/**
 * Binds alpha-masked sun-shadow texture and UV/KHR/color/cutoff uniforms for [item], updating
 * [shadowState] and returning the newly bound texture ID on `GL_TEXTURE0`.
 */
internal fun bindGlesShadowMaskedUniforms(
    prog: GlesProgram,
    item: GlesDrawItem<*>,
    shadowState: GlesDrawShadowState,
    boundTex: Int,
    whiteTextureId: Int,
    evaluateAnimatedUv: Boolean,
    elapsedSeconds: Float,
    nowNanos: Long,
    uvScratch: FloatArray,
    camX: Float = Float.NaN,
    camY: Float = Float.NaN,
    camZ: Float = Float.NaN,
    frameIndex: Long = 0L,
    stepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
    maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
): Int {
    val texId = if (item.textureGlId != 0) item.textureGlId else whiteTextureId
    var nextBoundTex = boundTex
    if (texId != nextBoundTex) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        nextBoundTex = texId
    }
    val uvTransformLoc = prog.uUvTransformLoc
    val uvRotLoc = prog.uUvRotLoc
    if (evaluateAnimatedUv && item.textureAnim != null) {
        evaluateDrawItemUv(
            item = item,
            elapsedSeconds = elapsedSeconds,
            outUv = uvScratch,
            nowNanos = nowNanos,
            camX = camX,
            camY = camY,
            camZ = camZ,
            frameIndex = frameIndex,
            stepDivisor = stepDivisor,
            maxDistanceMeters = maxDistanceMeters,
        )
        val repU = uvScratch[DRAW_UV_REPEAT_U]
        val repV = uvScratch[DRAW_UV_REPEAT_V]
        val offU = uvScratch[DRAW_UV_OFFSET_U]
        val offV = uvScratch[DRAW_UV_OFFSET_V]
        if (shadowState.shouldUploadUvTransform(uvTransformLoc, repU, repV, offU, offV)) {
            GLES20.glUniform4f(uvTransformLoc, repU, repV, offU, offV)
        }
        val cosR = uvScratch[DRAW_UV_COS_ROT]
        val sinR = uvScratch[DRAW_UV_SIN_ROT]
        if (shadowState.shouldUploadUvRot(uvRotLoc, cosR, sinR)) {
            GLES20.glUniform2f(uvRotLoc, cosR, sinR)
        }
    } else {
        if (shadowState.shouldUploadUvTransform(
                uvTransformLoc,
                item.repeatU,
                item.repeatV,
                item.offsetU,
                item.offsetV,
            )
        ) {
            GLES20.glUniform4f(uvTransformLoc, item.repeatU, item.repeatV, item.offsetU, item.offsetV)
        }
        if (shadowState.shouldUploadUvRot(uvRotLoc, item.cosRot, item.sinRot)) {
            GLES20.glUniform2f(uvRotLoc, item.cosRot, item.sinRot)
        }
    }
    val khrXformLoc = prog.uKhrBaseXformLoc
    val khrRotLoc = prog.uKhrBaseRotLoc
    val baseKhr = item.baseKhr
    val khrOffsetU = baseKhr?.offsetU ?: 0f
    val khrOffsetV = baseKhr?.offsetV ?: 0f
    val khrScaleU = baseKhr?.scaleU ?: 1f
    val khrScaleV = baseKhr?.scaleV ?: 1f
    if (shadowState.shouldUploadKhrXform(
            GlesDrawShadowState.KHR_SLOT_BASE,
            khrXformLoc,
            khrOffsetU,
            khrOffsetV,
            khrScaleU,
            khrScaleV,
        )
    ) {
        GLES20.glUniform4f(khrXformLoc, khrOffsetU, khrOffsetV, khrScaleU, khrScaleV)
    }
    val khrRot = baseKhr?.rotation ?: 0f
    if (shadowState.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_BASE, khrRotLoc, khrRot)) {
        if (khrRot != 0f) {
            GLES20.glUniform2f(khrRotLoc, cos(khrRot), sin(khrRot))
        } else {
            GLES20.glUniform2f(khrRotLoc, 1f, 0f)
        }
    }
    val texFlipLoc = prog.uTexFlipYLoc
    val texFlip = item.textureGlId != 0 && item.textureFlipY
    if (shadowState.shouldUploadTexFlipY(texFlipLoc, texFlip)) {
        GLES20.glUniform1f(texFlipLoc, if (texFlip) 1f else 0f)
    }
    val colorLoc = prog.uColorLoc
    if (shadowState.shouldUploadColor(colorLoc, item.colorR, item.colorG, item.colorB, item.colorA)) {
        GLES20.glUniform4f(colorLoc, item.colorR, item.colorG, item.colorB, item.colorA)
    }
    val alphaCutoffLoc = prog.uAlphaCutoffLoc
    if (shadowState.shouldUploadAlphaCutoff(alphaCutoffLoc, item.alphaCutoff)) {
        GLES20.glUniform1f(alphaCutoffLoc, item.alphaCutoff)
    }
    return nextBoundTex
}

internal inline fun uploadKhrUniformWithShadowState(
    shadowState: GlesDrawShadowState,
    slot: Int,
    xLoc: Int,
    rLoc: Int,
    khr: app.linkpoint.core.scene.TextureTransform?,
    uploadXform: (loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) -> Unit,
    uploadRot: (loc: Int, cosRot: Float, sinRot: Float) -> Unit,
) {
    val ou = khr?.offsetU ?: 0f
    val ov = khr?.offsetV ?: 0f
    val su = khr?.scaleU ?: 1f
    val sv = khr?.scaleV ?: 1f
    if (shadowState.shouldUploadKhrXform(slot, xLoc, ou, ov, su, sv)) {
        uploadXform(xLoc, ou, ov, su, sv)
    }
    val rot = khr?.rotation ?: 0f
    if (shadowState.shouldUploadKhrRot(slot, rLoc, rot)) {
        if (rot != 0f) {
            uploadRot(rLoc, cos(rot), sin(rot))
        } else {
            uploadRot(rLoc, 1f, 0f)
        }
    }
}
