package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.viewer.world.AvatarSilhouetteBindingLogic
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.LocalBoxProbeBindingLogic
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import kotlin.math.cos
import kotlin.math.sin

internal data class GlesExtUnit12Binding(
    val useSpecularMap: Boolean,
    val useClearcoatNormalMap: Boolean,
    val textureGlId: Int,
)

/**
 * Resolves mutually exclusive texture unit 12 (`uClearcoatNormalMap`) binding for extended ES 3.0
 * PBR programs (`PRIM_LIT_EXT`, `RIGGED_MESH_EXT`). Specular maps take precedence over clearcoat
 * normal maps so `uExtMapFlags.y` and `uSpecularMapParams.x` are never active simultaneously.
 */
internal fun <T> resolveGlesExtUnit12Binding(
    item: GlesDrawItem<T>,
    allowLayeredPbr: Boolean,
    whiteTextureId: Int,
): GlesExtUnit12Binding {
    val useSpecularMap = !item.legacySpecularMode && item.hasSpecularMap && item.specularTexGlId != 0
    val useClearcoatNormalMap =
        !useSpecularMap &&
            allowLayeredPbr &&
            !item.legacySpecularMode &&
            item.hasClearcoatNormalMap &&
            item.clearcoatNormalTexGlId != 0
    val textureGlId = when {
        useSpecularMap -> item.specularTexGlId
        useClearcoatNormalMap -> item.clearcoatNormalTexGlId
        else -> whiteTextureId
    }
    return GlesExtUnit12Binding(
        useSpecularMap = useSpecularMap,
        useClearcoatNormalMap = useClearcoatNormalMap,
        textureGlId = textureGlId,
    )
}

internal fun GlesWorldRenderer.activateBucketProgram(
    prog: GlesProgram,
    isSilhouetteProg: Boolean,
    isLitProg: Boolean,
    isTransparentPass: Boolean,
    isEs3: Boolean,
    uboReady: Boolean,
    shadowActive: Boolean,
    directToneMap: Boolean,
    toneMapFlag: Float,
    fogCol: FloatArray,
    cameraPos: FloatArray,
    viewProj: FloatArray,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    aurora: AuroraAtmosphereFrame,
    suppressUnderwaterCamFog: Boolean = false,
    refractColorTexId: Int = 0,
) {
    prog.use()
    drawShadowState.reset()
    val premulAlphaLoc = prog.uPremulAlphaLoc
    if (premulAlphaLoc >= 0) {
        GLES20.glUniform1f(premulAlphaLoc, if (isTransparentPass) 1f else 0f)
    }
    if (!isSilhouetteProg) {
        if (drawShadowState.shouldActivateTextureUnit(0)) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }
        GLES20.glUniform1i(prog.uniform("uTex"), 0)
    }
    if (isEs3 && isSilhouetteProg) {
        val linearOutLoc = prog.uniform("uLinearOutput")
        if (linearOutLoc >= 0) {
            GLES20.glUniform1f(linearOutLoc, if (!directToneMap) 1f else 0f)
        }
    }
    if (isEs3 && isLitProg) {
        // Units 9, 12, 14, and 15 are shared between base lit (mirror/specular/refract/transmission)
        // and extended lit (clearcoat/clearcoat-normal/sheen/anisotropy). Invalidate their cached
        // GL bindings whenever a lit program activates so program switches never leave stale textures.
        bucketBoundTextures.fill(-1, 5, bucketBoundTextures.size)
        bindGlesLitEs3MapsShadowAndProjectors(
            program = prog,
            shadowActive = shadowActive,
            shadowMapTexId = env.resolveBoundShadowMapTexId(),
            whiteTextureId = tex.whiteTextureId,
            lightViewProjMatrix = env.lightViewProjMatrix,
            lightViewProjFarMatrix = env.lightViewProjFarMatrix,
            shadowAtlasWidth = env.shadowMapAtlasWidth,
            shadowTileSize = env.shadowMapSize,
            shadowCascadeCount = env.shadowMapCascadeCount,
            shadowNearTexelWorld = env.shadowNearTexelWorld,
            shadowFarTexelWorld = env.shadowFarTexelWorld,
            projectors = activeProjectors,
            projectorUniformBuffers = projectorUniformBuffers,
            activateTextureUnit = { unit ->
                if (drawShadowState.shouldActivateTextureUnit(unit)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
                }
            },
            refractColorTexId = if (offscreenReflectionPassActive) 0 else refractColorTexId,
        )
        val skyIbl = skyIblManager
        val activateUnit: (Int) -> Unit = { unit ->
            if (drawShadowState.shouldActivateTextureUnit(unit)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            }
        }
        if (skyIbl != null) {
            skyIbl.bindForProgram(
                program = prog,
                envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                ambiance = localProbeAmbiance.currentAmbiance,
                activateTextureUnit = activateUnit,
            )
            skyIbl.bindLocalBoxProbeForProgram(
                program = prog,
                localProbeTexId = if (offscreenReflectionPassActive) 0 else activeLocalProbeTexId,
                uniforms = if (offscreenReflectionPassActive) null else activeLocalProbeUniforms,
                localProbeUnit = GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT,
                activateTextureUnit = activateUnit,
            )
        } else {
            GlesSkyIblManager.bindDisabledForProgram(
                program = prog,
                envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                activateTextureUnit = activateUnit,
            )
            val probeWeightLoc = prog.uniform(LocalBoxProbeBindingLogic.PARAM_WEIGHT)
            if (probeWeightLoc >= 0) GLES20.glUniform1f(probeWeightLoc, 0f)
            val localProbeLoc = prog.uniform("uLocalProbeMap")
            if (localProbeLoc >= 0) {
                activateUnit(GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
                GLES20.glUniform1i(localProbeLoc, GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT)
                activateUnit(0)
            }
        }
        val mirrorMapLoc = prog.uniform("uMirrorMap")
        if (mirrorMapLoc >= 0) {
            val mirrorTexId = if (!offscreenReflectionPassActive) {
                planarMirrorPass?.reflectionTextureId?.takeIf { it != 0 } ?: tex.whiteTextureId
            } else {
                tex.whiteTextureId
            }
            activateUnit(GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mirrorTexId)
            GLES20.glUniform1i(mirrorMapLoc, GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT)
            activateUnit(0)
        }
        val mirrorParamsLoc = prog.uMirrorParamsLoc
        if (mirrorParamsLoc >= 0) {
            GLES20.glUniform4f(mirrorParamsLoc, 0f, 0f, 0f, 0f)
        }
        lastItemMirrorActive = false
    }
    if (!prog.usesFrameUbo || !uboReady) {
        val vpLoc = prog.uniform("uViewProj")
        if (vpLoc >= 0) GLES20.glUniformMatrix4fv(vpLoc, 1, false, viewProj, 0)
        val camLoc = prog.uniform("uCameraPos")
        if (camLoc >= 0) GLES20.glUniform3fv(camLoc, 1, cameraPos, 0)
        if (!isSilhouetteProg) {
            GLES20.glUniform3fv(prog.uniform("uFogColor"), 1, fogCol, 0)
            GLES20.glUniform1f(prog.uniform("uFogDensity"), aurora.skyFogDensity)
            GLES20.glUniform1f(prog.uniform("uFogHeightFalloff"), aurora.skyFogHeightFalloff)
            GLES20.glUniform1f(prog.uniform("uBloomStrength"), aurora.bloomStrength)
            GLES20.glUniform1f(prog.uniform("uToneMapEnabled"), toneMapFlag)
            GLES20.glUniform1f(prog.uniform("uWaterHeight"), lighting.waterHeight)
            GLES20.glUniform3fv(prog.uniform("uWaterFogColor"), 1, lighting.fogColor, 0)
            GLES20.glUniform1f(prog.uniform("uWaterFogDensity"), lighting.fogDensity)
            GLES20.glUniform1f(prog.uniform("uWaterFogKS"), lighting.fogKS)
            val suppressLoc = prog.uniform("uSuppressUnderwaterCamFog")
            if (suppressLoc >= 0) {
                GLES20.glUniform1f(suppressLoc, if (suppressUnderwaterCamFog) 1f else 0f)
            }
        }
        if (isLitProg) {
            GLES20.glUniform3fv(prog.uniform("uLightDir"), 1, lighting.lightDir, 0)
            GLES20.glUniform3fv(prog.uniform("uLightColor"), 1, lighting.lightColor, 0)
            GLES20.glUniform3fv(prog.uniform("uAmbientColor"), 1, lighting.ambient, 0)
            GLES20.glUniform3fv(prog.uniform("uFogInscatterColor"), 1, aurora.fogInscatterColor, 0)
            val clampedLights = activeLights.size.coerceIn(0, GlesShaderCatalog.MAX_POINT_LIGHTS_ES2)
            GLES20.glUniform1i(prog.uniform("uLightCount"), clampedLights)
            if (clampedLights > 0) {
                val posRangeLoc = prog.uniform("uLightPosRange")
                if (posRangeLoc >= 0) {
                    GLES20.glUniform4fv(posRangeLoc, clampedLights, lightPosRangeBuf, 0)
                }
                val colorIntLoc = prog.uniform("uLightColorInt")
                if (colorIntLoc >= 0) {
                    GLES20.glUniform4fv(colorIntLoc, clampedLights, lightColorIntBuf, 0)
                }
            }
        }
    }
}

internal fun GlesWorldRenderer.bindBucketItemMaterial(
    prog: GlesProgram,
    item: GlesDrawItem<GlesMeshBuffer>,
    isEs3: Boolean,
    isLitProg: Boolean,
    tex: GlesTextureCache,
    uploadModel: Boolean,
    cameraPos: FloatArray? = null,
    refractColorTexId: Int = 0,
) {
    val glTexId = if (item.textureGlId != 0) item.textureGlId else tex.whiteTextureId
    if (glTexId != bucketBoundTextures[0]) {
        if (drawShadowState.shouldActivateTextureUnit(0)) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTexId)
        bucketBoundTextures[0] = glTexId
    }
    if (isEs3 && isLitProg) {
        val normGlId =
            if (item.hasNormalMap && item.normalTexGlId != 0) {
                item.normalTexGlId
            } else {
                tex.whiteTextureId
            }
        if (normGlId != bucketBoundTextures[1]) {
            if (drawShadowState.shouldActivateTextureUnit(1)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, normGlId)
            bucketBoundTextures[1] = normGlId
        }
        val mrGlId = if (item.hasMrMap && item.mrTexGlId != 0) item.mrTexGlId else tex.whiteTextureId
        if (mrGlId != bucketBoundTextures[2]) {
            if (drawShadowState.shouldActivateTextureUnit(2)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mrGlId)
            bucketBoundTextures[2] = mrGlId
        }
        val emGlId =
            if (item.hasEmissiveMap && item.emissiveTexGlId != 0) {
                item.emissiveTexGlId
            } else {
                tex.whiteTextureId
            }
        if (emGlId != bucketBoundTextures[3]) {
            if (drawShadowState.shouldActivateTextureUnit(3)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, emGlId)
            bucketBoundTextures[3] = emGlId
        }
        val occlusionMode = resolveGlesOcclusionMode(item)
        val occGlId =
            if (occlusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE &&
                item.hasOcclusionMap &&
                item.occlusionTexGlId != 0
            ) {
                item.occlusionTexGlId
            } else {
                tex.whiteTextureId
            }
        if (occGlId != bucketBoundTextures[4]) {
            if (drawShadowState.shouldActivateTextureUnit(8)) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE8)
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, occGlId)
            bucketBoundTextures[4] = occGlId
        }
        val isExtLitProg =
            prog.id == GlesShaderProgramId.PRIM_LIT_EXT || prog.id == GlesShaderProgramId.RIGGED_MESH_EXT
        val allowLayeredPbr = isGlesClearcoatSheenAllowed(
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
            thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
        )
        val useSpecularMap = !item.legacySpecularMode && item.hasSpecularMap && item.specularTexGlId != 0
        val useTransmissionThicknessMap =
            !isExtLitProg &&
                !item.legacySpecularMode &&
                item.hasTransmissionThicknessMap &&
                item.transmissionThicknessTexGlId != 0
        if (isExtLitProg) {
            val useClearcoatMap =
                allowLayeredPbr && !item.legacySpecularMode && item.hasClearcoatMap && item.clearcoatTexGlId != 0
            val ccGlId = if (useClearcoatMap) item.clearcoatTexGlId else tex.whiteTextureId
            if (ccGlId != bucketBoundTextures[7]) {
                if (drawShadowState.shouldActivateTextureUnit(GlesSkyIblManager.LIT_EXT_CLEARCOAT_TEXTURE_UNIT)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + GlesSkyIblManager.LIT_EXT_CLEARCOAT_TEXTURE_UNIT)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ccGlId)
                bucketBoundTextures[7] = ccGlId
            }
            val unit12Binding = resolveGlesExtUnit12Binding(
                item = item,
                allowLayeredPbr = allowLayeredPbr,
                whiteTextureId = tex.whiteTextureId,
            )
            val useClearcoatNormalMap = unit12Binding.useClearcoatNormalMap
            val unit12GlId = unit12Binding.textureGlId
            if (unit12GlId != bucketBoundTextures[8]) {
                if (drawShadowState.shouldActivateTextureUnit(GlesSkyIblManager.LIT_EXT_CLEARCOAT_NORMAL_TEXTURE_UNIT)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + GlesSkyIblManager.LIT_EXT_CLEARCOAT_NORMAL_TEXTURE_UNIT)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, unit12GlId)
                bucketBoundTextures[8] = unit12GlId
            }
            val useSheenMap =
                allowLayeredPbr && !item.legacySpecularMode && item.hasSheenMap && item.sheenTexGlId != 0
            val sheenGlId = if (useSheenMap) item.sheenTexGlId else tex.whiteTextureId
            if (sheenGlId != bucketBoundTextures[9]) {
                if (drawShadowState.shouldActivateTextureUnit(GlesSkyIblManager.LIT_EXT_SHEEN_TEXTURE_UNIT)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + GlesSkyIblManager.LIT_EXT_SHEEN_TEXTURE_UNIT)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sheenGlId)
                bucketBoundTextures[9] = sheenGlId
            }
            val useAnisotropyMap =
                allowLayeredPbr && !item.legacySpecularMode && item.hasAnisotropyMap && item.anisotropyTexGlId != 0
            val anisoGlId = if (useAnisotropyMap) item.anisotropyTexGlId else tex.whiteTextureId
            if (anisoGlId != bucketBoundTextures[10]) {
                if (drawShadowState.shouldActivateTextureUnit(GlesSkyIblManager.LIT_EXT_ANISOTROPY_TEXTURE_UNIT)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + GlesSkyIblManager.LIT_EXT_ANISOTROPY_TEXTURE_UNIT)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, anisoGlId)
                bucketBoundTextures[10] = anisoGlId
            }
            val ccFlag = if (useClearcoatMap) 1f else 0f
            val ccNormFlag = if (useClearcoatNormalMap) 1f else 0f
            val sheenFlag = when {
                !useSheenMap -> 0f
                !item.sheenTexIsSrgb -> 2f
                else -> 1f
            }
            val anisoFlag = if (useAnisotropyMap) 1f else 0f
            val extMapFlagsLoc = prog.uExtMapFlagsLoc
            if (drawShadowState.shouldUploadExtMapFlags(extMapFlagsLoc, ccFlag, ccNormFlag, sheenFlag, anisoFlag)) {
                GLES20.glUniform4f(extMapFlagsLoc, ccFlag, ccNormFlag, sheenFlag, anisoFlag)
            }
            val ccFlip = useClearcoatMap && item.clearcoatTexFlipY
            val ccNormFlip = useClearcoatNormalMap && item.clearcoatNormalTexFlipY
            val sheenFlip = useSheenMap && item.sheenTexFlipY
            val anisoFlip = useAnisotropyMap && item.anisotropyTexFlipY
            val extMapFlipLoc = prog.uExtMapFlipYLoc
            if (drawShadowState.shouldUploadExtMapFlipY(extMapFlipLoc, ccFlip, ccNormFlip, sheenFlip, anisoFlip)) {
                GLES20.glUniform4f(
                    extMapFlipLoc,
                    if (ccFlip) 1f else 0f,
                    if (ccNormFlip) 1f else 0f,
                    if (sheenFlip) 1f else 0f,
                    if (anisoFlip) 1f else 0f,
                )
            }
            val ccMask = if (useClearcoatMap) item.clearcoatChannelMask else ClearcoatChannelMask.NONE
            val shMask = if (useSheenMap) item.sheenChannelMask else SheenChannelMask.NONE
            val ccNormScale = if (allowLayeredPbr) item.clearcoatNormalScale else 1f
            val dtMask = if (useSheenMap && !item.isTransparent && shMask <= 0.5f) {
                item.diffuseTransmissionChannelMask
            } else {
                DiffuseTransmissionChannelMask.NONE
            }
            val extChanLoc = prog.uExtChannelParamsLoc
            if (drawShadowState.shouldUploadExtChannelParams(extChanLoc, ccMask, shMask, ccNormScale, dtMask)) {
                GLES20.glUniform4f(extChanLoc, ccMask, shMask, ccNormScale, dtMask)
            }
            val effAnisoStrength = if (allowLayeredPbr && !item.legacySpecularMode) item.anisotropyStrength else 0f
            val cosAniso = if (effAnisoStrength > 0f && item.anisotropyRotation != 0f) cos(item.anisotropyRotation) else 1f
            val sinAniso = if (effAnisoStrength > 0f && item.anisotropyRotation != 0f) sin(item.anisotropyRotation) else 0f
            val anisoLoc = prog.uAnisotropyParamsLoc
            if (drawShadowState.shouldUploadAnisotropyParams(anisoLoc, effAnisoStrength, cosAniso, sinAniso)) {
                GLES20.glUniform4f(anisoLoc, effAnisoStrength, cosAniso, sinAniso, 0f)
            }
            val effIridFactor = if (allowLayeredPbr && !item.legacySpecularMode) item.iridescenceFactor else 0f
            val effIridIor = if (effIridFactor > 0f) item.iridescenceIor else 1.3f
            val effIridThickness = if (effIridFactor > 0f) item.iridescenceThickness else 0f
            val iridLoc = prog.uIridescenceParamsLoc
            if (drawShadowState.shouldUploadIridescenceParams(iridLoc, effIridFactor, effIridIor, effIridThickness)) {
                GLES20.glUniform4f(iridLoc, effIridFactor, effIridIor, effIridThickness, 0f)
            }
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_CLEARCOAT,
                prog.uKhrClearcoatXformLoc,
                prog.uKhrClearcoatRotLoc,
                item.clearcoatKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_CLEARCOAT_NORMAL,
                prog.uKhrClearcoatNormalXformLoc,
                prog.uKhrClearcoatNormalRotLoc,
                item.clearcoatNormalKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_SHEEN,
                prog.uKhrSheenXformLoc,
                prog.uKhrSheenRotLoc,
                item.sheenKhr,
            )
            uploadKhrUniform(
                GlesDrawShadowState.KHR_SLOT_ANISOTROPY,
                prog.uKhrAnisotropyXformLoc,
                prog.uKhrAnisotropyRotLoc,
                item.anisotropyKhr,
            )
        } else {
            val specGlId = if (useSpecularMap) item.specularTexGlId else tex.whiteTextureId
            if (specGlId != bucketBoundTextures[5]) {
                if (drawShadowState.shouldActivateTextureUnit(12)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE12)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, specGlId)
                bucketBoundTextures[5] = specGlId
            }
            val transThickGlId = if (useTransmissionThicknessMap) item.transmissionThicknessTexGlId else tex.whiteTextureId
            if (transThickGlId != bucketBoundTextures[6]) {
                if (drawShadowState.shouldActivateTextureUnit(GlesSkyIblManager.LIT_TRANSMISSION_THICKNESS_TEXTURE_UNIT)) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + GlesSkyIblManager.LIT_TRANSMISSION_THICKNESS_TEXTURE_UNIT)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transThickGlId)
                bucketBoundTextures[6] = transThickGlId
            }
        }
        val pbrParamsLoc = prog.uPbrParamsLoc
        val isPbrFlag = if (item.isPbr) 1f else 0f
        if (drawShadowState.shouldUploadPbrParams(pbrParamsLoc, item.metallic, item.roughness, isPbrFlag)) {
            GLES20.glUniform4f(pbrParamsLoc, item.metallic, item.roughness, isPbrFlag, 0f)
        }
        val pbrFlagsLoc = prog.uPbrMapFlagsLoc
        if (drawShadowState.shouldUploadPbrMapFlags(
                pbrFlagsLoc,
                item.hasNormalMap,
                item.hasMrMap,
                item.hasEmissiveMap,
                occlusionMode,
            )
        ) {
            GLES20.glUniform4f(
                pbrFlagsLoc,
                if (item.hasNormalMap) 1f else 0f,
                if (item.hasMrMap) 1f else 0f,
                if (item.hasEmissiveMap) 1f else 0f,
                occlusionMode,
            )
        }
        val pbrFlipLoc = prog.uPbrMapFlipYLoc
        val normalFlip = item.hasNormalMap && item.normalTexGlId != 0 && item.normalTexFlipY
        val mrFlip = item.hasMrMap && item.mrTexGlId != 0 && item.mrTexFlipY
        val emissiveFlip = item.hasEmissiveMap && item.emissiveTexGlId != 0 && item.emissiveTexFlipY
        val occlusionFlip =
            occlusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE &&
                item.hasOcclusionMap &&
                item.occlusionTexGlId != 0 &&
                item.occlusionTexFlipY
        if (drawShadowState.shouldUploadPbrMapFlipY(
                pbrFlipLoc,
                normalFlip,
                mrFlip,
                emissiveFlip,
                occlusionFlip,
            )
        ) {
            GLES20.glUniform4f(
                pbrFlipLoc,
                if (normalFlip) 1f else 0f,
                if (mrFlip) 1f else 0f,
                if (emissiveFlip) 1f else 0f,
                if (occlusionFlip) 1f else 0f,
            )
        }
        val specMapParamsLoc = prog.uSpecularMapParamsLoc
        val specularFlip = useSpecularMap && item.specularTexFlipY
        val specularTexLinear = useSpecularMap && !item.specularTexIsSrgb
        val specularChannelMask = if (useSpecularMap) item.specularChannelMask else SpecularChannelMode.MASK_NONE
        if (drawShadowState.shouldUploadSpecularMapParams(
                specMapParamsLoc,
                useSpecularMap,
                specularFlip,
                specularTexLinear,
                specularChannelMask,
            )
        ) {
            GLES20.glUniform4f(
                specMapParamsLoc,
                if (useSpecularMap) 1f else 0f,
                if (specularFlip) 1f else 0f,
                if (specularTexLinear) 1f else 0f,
                specularChannelMask,
            )
        }
        val normalScaleLoc = prog.uNormalScaleLoc
        if (drawShadowState.shouldUploadNormalScale(normalScaleLoc, item.normalScale)) {
            GLES20.glUniform1f(normalScaleLoc, item.normalScale)
        }
        val occlusionStrengthLoc = prog.uOcclusionStrengthLoc
        if (drawShadowState.shouldUploadOcclusionStrength(occlusionStrengthLoc, item.occlusionStrength)) {
            GLES20.glUniform1f(occlusionStrengthLoc, item.occlusionStrength)
        }
        val iorLoc = prog.uIorLoc
        if (drawShadowState.shouldUploadIor(iorLoc, item.ior)) {
            GLES20.glUniform1f(iorLoc, item.ior)
        }
        val gltfSpecularLoc = prog.uGltfSpecularLoc
        if (drawShadowState.shouldUploadGltfSpecular(
                gltfSpecularLoc,
                item.specularColorR,
                item.specularColorG,
                item.specularColorB,
                item.specularFactor,
            )
        ) {
            GLES20.glUniform4f(
                gltfSpecularLoc,
                item.specularColorR,
                item.specularColorG,
                item.specularColorB,
                item.specularFactor,
            )
        }
        uploadGlesClearcoatSheenUniforms(
            drawShadowState = drawShadowState,
            clearCoatLoc = prog.uClearCoatParamsLoc,
            sheenLoc = prog.uSheenParamsLoc,
            clearcoatFactor = item.clearcoatFactor,
            clearcoatRoughnessFactor = item.clearcoatRoughnessFactor,
            sheenColorR = item.sheenColorR,
            sheenColorG = item.sheenColorG,
            sheenColorB = item.sheenColorB,
            sheenRoughnessFactor = item.sheenRoughnessFactor,
            allowClearcoatSheen = allowLayeredPbr,
            uploadClearCoat = { loc, factor, roughness ->
                GLES20.glUniform2f(loc, factor, roughness)
            },
            uploadSheen = { loc, r, g, b, roughness ->
                GLES20.glUniform4f(loc, r, g, b, roughness)
            },
        )
        val allowSubsurface = isGlesAvatarSkinSubsurfaceAllowed(
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            budgetTier = currentBudget.tier,
            thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
        )
        uploadGlesSubsurfaceUniforms(
            drawShadowState = drawShadowState,
            subsurfaceParamsLoc = prog.uSubsurfaceParamsLoc,
            subsurfaceColorLoc = prog.uSubsurfaceColorLoc,
            avatarSkinSubsurface = item.avatarSkinSubsurface,
            pbrDiffuseTransmissionSubsurface = item.pbrDiffuseTransmissionSubsurface,
            subsurfaceThickness = item.subsurfaceThickness,
            subsurfacePower = item.subsurfacePower,
            subsurfaceColorR = item.subsurfaceColorR,
            subsurfaceColorG = item.subsurfaceColorG,
            subsurfaceColorB = item.subsurfaceColorB,
            isTransparent = item.isTransparent,
            allowSubsurface = allowSubsurface,
            uploadSubsurfaceParams = { loc, thickness, power ->
                GLES20.glUniform2f(loc, thickness, power)
            },
            uploadSubsurfaceColor = { loc, r, g, b ->
                GLES20.glUniform3f(loc, r, g, b)
            },
        )
        val effectiveRefractAvailable = if (!offscreenReflectionPassActive && refractColorTexId != 0) 1f else 0f
        val transParamsLoc = prog.uTransmissionParamsLoc
        if (drawShadowState.shouldUploadTransmissionParams(
                transParamsLoc,
                item.transmissionFactor,
                item.thicknessFactor,
                effectiveRefractAvailable,
            )
        ) {
            GLES20.glUniform4f(
                transParamsLoc,
                item.transmissionFactor,
                item.thicknessFactor,
                effectiveRefractAvailable,
                0f,
            )
        }
        val volumeAbsLoc = prog.uVolumeAbsorptionLoc
        if (drawShadowState.shouldUploadVolumeAbsorption(
                volumeAbsLoc,
                item.absorptionR,
                item.absorptionG,
                item.absorptionB,
            )
        ) {
            GLES20.glUniform3f(volumeAbsLoc, item.absorptionR, item.absorptionG, item.absorptionB)
        }
        val transMapParamsLoc = prog.uTransmissionMapParamsLoc
        val transMapFlip = useTransmissionThicknessMap && item.transmissionThicknessTexFlipY
        val transMapChannelMask =
            if (useTransmissionThicknessMap) {
                item.transmissionThicknessChannelMask
            } else {
                TransmissionThicknessChannelMask.NONE
            }
        if (drawShadowState.shouldUploadTransmissionMapParams(
                transMapParamsLoc,
                useTransmissionThicknessMap,
                transMapFlip,
                transMapChannelMask,
            )
        ) {
            GLES20.glUniform4f(
                transMapParamsLoc,
                if (useTransmissionThicknessMap) 1f else 0f,
                if (transMapFlip) 1f else 0f,
                transMapChannelMask,
                0f,
            )
        }
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_BASE,
            prog.uKhrBaseXformLoc,
            prog.uKhrBaseRotLoc,
            item.baseKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_NORMAL,
            prog.uKhrNormalXformLoc,
            prog.uKhrNormalRotLoc,
            item.normalKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_MR,
            prog.uKhrMrXformLoc,
            prog.uKhrMrRotLoc,
            item.mrKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_EMISSIVE,
            prog.uKhrEmissiveXformLoc,
            prog.uKhrEmissiveRotLoc,
            item.emissiveKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_OCCLUSION,
            prog.uKhrOcclusionXformLoc,
            prog.uKhrOcclusionRotLoc,
            item.occlusionKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_SPECULAR,
            prog.uKhrSpecularXformLoc,
            prog.uKhrSpecularRotLoc,
            item.specularKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_TRANSMISSION,
            prog.uKhrTransmissionXformLoc,
            prog.uKhrTransmissionRotLoc,
            item.transmissionKhr,
        )
        uploadKhrUniform(
            GlesDrawShadowState.KHR_SLOT_THICKNESS,
            prog.uKhrThicknessXformLoc,
            prog.uKhrThicknessRotLoc,
            item.thicknessKhr,
        )
        val legacyNormalUvLoc = prog.uLegacyNormalUvLoc
        if (drawShadowState.shouldUploadLegacyNormalUv(legacyNormalUvLoc, item.legacyNormalUv)) {
            GLES20.glUniform1f(legacyNormalUvLoc, if (item.legacyNormalUv) 1f else 0f)
        }
        val legacySpecularModeLoc = prog.uLegacySpecularModeLoc
        if (drawShadowState.shouldUploadLegacySpecularMode(legacySpecularModeLoc, item.legacySpecularMode)) {
            GLES20.glUniform1f(legacySpecularModeLoc, if (item.legacySpecularMode) 1f else 0f)
        }
        val specColorLoc = prog.uSpecColorLoc
        if (drawShadowState.shouldUploadSpecColor(
                specColorLoc,
                item.specColorR,
                item.specColorG,
                item.specColorB,
            )
        ) {
            GLES20.glUniform3f(specColorLoc, item.specColorR, item.specColorG, item.specColorB)
        }
        val specExpLoc = prog.uSpecExpLoc
        if (drawShadowState.shouldUploadSpecExp(specExpLoc, item.specExp)) {
            GLES20.glUniform1f(specExpLoc, item.specExp)
        }
        val envIntensityLoc = prog.uEnvIntensityLoc
        if (drawShadowState.shouldUploadEnvIntensity(envIntensityLoc, item.envIntensity)) {
            GLES20.glUniform1f(envIntensityLoc, item.envIntensity)
        }
        val mirrorParamsLoc = prog.uMirrorParamsLoc
        if (mirrorParamsLoc >= 0) {
            val mirrorState = if (!offscreenReflectionPassActive && item.regionHandle == 0L && item.isMirror) {
                planarMirrorPass?.bindingState
            } else {
                null
            }
            if (item.regionHandle == 0L && mirrorState != null && mirrorState.isActiveFor(item.localId)) {
                GLES20.glUniform4f(
                    mirrorParamsLoc,
                    1f,
                    mirrorState.currentStrength,
                    mirrorState.currentMaxLod,
                    0f,
                )
                val mirrorVpLoc = prog.uMirrorViewProjLoc
                if (mirrorVpLoc >= 0) {
                    GLES20.glUniformMatrix4fv(mirrorVpLoc, 1, false, mirrorState.currentMatrix, 0)
                }
                lastItemMirrorActive = true
            } else if (lastItemMirrorActive) {
                GLES20.glUniform4f(mirrorParamsLoc, 0f, 0f, 0f, 0f)
                lastItemMirrorActive = false
            }
        }
    }
    val itemUsesEs3Shader = isEs3 && prog.isEs3Shader
    val emissiveLoc = prog.uEmissiveFactorLoc
    if (emissiveLoc >= 0) {
        GlesPbrColorSpace.resolveEmissiveUniform(item, itemUsesEs3Shader, emissiveUniformBuf)
        if (drawShadowState.shouldUploadEmissiveFactor(
                emissiveLoc,
                emissiveUniformBuf[0],
                emissiveUniformBuf[1],
                emissiveUniformBuf[2],
            )
        ) {
            GLES20.glUniform3f(emissiveLoc, emissiveUniformBuf[0], emissiveUniformBuf[1], emissiveUniformBuf[2])
        }
    }
    val emissiveMaskLoc = prog.uEmissiveMaskLoc
    if (drawShadowState.shouldUploadEmissiveMask(emissiveMaskLoc, item.emissiveMask)) {
        GLES20.glUniform1f(emissiveMaskLoc, if (item.emissiveMask) 1f else 0f)
    }
    if (uploadModel) {
        val modelLoc = prog.uModelLoc
        if (drawShadowState.shouldUploadModel(modelLoc, item.modelMatrix)) {
            GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
        }
    }
    val colorLoc = prog.uColorLoc
    if (colorLoc >= 0) {
        GlesPbrColorSpace.resolveColorUniform(item, itemUsesEs3Shader, colorUniformBuf)
        if (drawShadowState.shouldUploadColor(
                colorLoc,
                colorUniformBuf[0],
                colorUniformBuf[1],
                colorUniformBuf[2],
                colorUniformBuf[3],
            )
        ) {
            GLES20.glUniform4f(
                colorLoc,
                colorUniformBuf[0],
                colorUniformBuf[1],
                colorUniformBuf[2],
                colorUniformBuf[3],
            )
        }
    }
    val uvTransformLoc = prog.uUvTransformLoc
    val uvRotLoc = prog.uUvRotLoc
    if (item.textureAnim != null) {
        val camX = if (cameraPos != null && cameraPos.size >= 3) cameraPos[0] else Float.NaN
        val camY = if (cameraPos != null && cameraPos.size >= 3) cameraPos[1] else Float.NaN
        val camZ = if (cameraPos != null && cameraPos.size >= 3) cameraPos[2] else Float.NaN
        evaluateDrawItemUv(
            item = item,
            elapsedSeconds = elapsedSeconds,
            outUv = uvAnimScratch,
            nowNanos = currentAnimNowNanos,
            camX = camX,
            camY = camY,
            camZ = camZ,
            frameIndex = currentTexAnimFrameIndex,
            stepDivisor = currentTexAnimStepDivisor,
            maxDistanceMeters = currentMaxTexAnimDistanceMeters,
        )
        val repU = uvAnimScratch[DRAW_UV_REPEAT_U]
        val repV = uvAnimScratch[DRAW_UV_REPEAT_V]
        val offU = uvAnimScratch[DRAW_UV_OFFSET_U]
        val offV = uvAnimScratch[DRAW_UV_OFFSET_V]
        if (drawShadowState.shouldUploadUvTransform(uvTransformLoc, repU, repV, offU, offV)) {
            GLES20.glUniform4f(uvTransformLoc, repU, repV, offU, offV)
        }
        val cosR = uvAnimScratch[DRAW_UV_COS_ROT]
        val sinR = uvAnimScratch[DRAW_UV_SIN_ROT]
        if (drawShadowState.shouldUploadUvRot(uvRotLoc, cosR, sinR)) {
            GLES20.glUniform2f(uvRotLoc, cosR, sinR)
        }
    } else {
        if (drawShadowState.shouldUploadUvTransform(
                uvTransformLoc,
                item.repeatU,
                item.repeatV,
                item.offsetU,
                item.offsetV,
            )
        ) {
            GLES20.glUniform4f(uvTransformLoc, item.repeatU, item.repeatV, item.offsetU, item.offsetV)
        }
        if (drawShadowState.shouldUploadUvRot(uvRotLoc, item.cosRot, item.sinRot)) {
            GLES20.glUniform2f(uvRotLoc, item.cosRot, item.sinRot)
        }
    }
    val texFlipLoc = prog.uTexFlipYLoc
    val texFlip = item.textureGlId != 0 && item.textureFlipY
    if (drawShadowState.shouldUploadTexFlipY(texFlipLoc, texFlip)) {
        GLES20.glUniform1f(texFlipLoc, if (texFlip) 1f else 0f)
    }
    val colorTexLinearLoc = prog.uColorTexLinearLoc
    val baseTexLinear = item.textureGlId != 0 && item.textureGlId != tex.whiteTextureId && !item.textureIsSrgb
    val emissiveTexLinear = item.hasEmissiveMap && item.emissiveTexGlId != 0 && !item.emissiveTexIsSrgb
    if (drawShadowState.shouldUploadColorTexLinear(colorTexLinearLoc, baseTexLinear, emissiveTexLinear)) {
        GLES20.glUniform2f(
            colorTexLinearLoc,
            if (baseTexLinear) 1f else 0f,
            if (emissiveTexLinear) 1f else 0f,
        )
    }
    val alphaCutoffLoc = prog.uAlphaCutoffLoc
    if (drawShadowState.shouldUploadAlphaCutoff(alphaCutoffLoc, item.alphaCutoff)) {
        GLES20.glUniform1f(alphaCutoffLoc, item.alphaCutoff)
    }
    val glowLoc = prog.uGlowLoc
    if (drawShadowState.shouldUploadGlow(glowLoc, item.glow)) {
        GLES20.glUniform1f(glowLoc, item.glow)
    }
    val fullbrightLoc = prog.uFullbrightLoc
    if (drawShadowState.shouldUploadFullbright(fullbrightLoc, item.fullbright)) {
        GLES20.glUniform1f(fullbrightLoc, if (item.fullbright) 1f else 0f)
    }
}

internal fun GlesWorldRenderer.drawBucketSingleItem(
    item: GlesDrawItem<GlesMeshBuffer>,
    activeProg: GlesProgram?,
    lib: GlesShaderLibrary,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    aurora: AuroraAtmosphereFrame,
    directToneMap: Boolean,
    toneMapFlag: Float,
    fogCol: FloatArray,
    isTransparentPass: Boolean,
    isEs3: Boolean,
    uboReady: Boolean,
    shadowActive: Boolean,
    cameraPos: FloatArray,
    viewProj: FloatArray,
    counters: GlesFrameCounters?,
    wireframe: Boolean = false,
    suppressUnderwaterCamFog: Boolean = false,
    refractColorTexId: Int = 0,
): GlesProgram? {
    val allowExtendedPbr = isEs3 && lib.shaderProfile == GlesShaderProfile.STANDARD
    val requestedProgId = GlesDrawListPlanner.resolveProgramId(item, allowExtendedPbr = allowExtendedPbr)
    val fallbackProgId = GlesDrawListPlanner.resolveFallbackProgramId(requestedProgId)
    val prog =
        lib[requestedProgId]
            ?: (if (fallbackProgId != requestedProgId) lib[fallbackProgId] else null)
            ?: return activeProg
    val progId = prog.id
    val isSilhouetteProg = progId == GlesShaderProgramId.AVATAR_SILHOUETTE
    val isLitProg = progId != GlesShaderProgramId.PRIM_UNLIT && !isSilhouetteProg
    var currentProg = activeProg
    if (prog !== currentProg) {
        activateBucketProgram(
            prog = prog,
            isSilhouetteProg = isSilhouetteProg,
            isLitProg = isLitProg,
            isTransparentPass = isTransparentPass,
            isEs3 = isEs3,
            uboReady = uboReady,
            shadowActive = shadowActive,
            directToneMap = directToneMap,
            toneMapFlag = toneMapFlag,
            fogCol = fogCol,
            cameraPos = cameraPos,
            viewProj = viewProj,
            tex = tex,
            env = env,
            aurora = aurora,
            suppressUnderwaterCamFog = suppressUnderwaterCamFog,
            refractColorTexId = refractColorTexId,
        )
        currentProg = prog
    }

    if (item.isRigged && item.boneMatrices != null && item.boneCount > 0) {
        val count = minOf(item.boneCount, prog.maxBones)
        if (prog.usesBoneUbo && uboReady) {
            if (drawShadowState.shouldUploadBoneUbo(item.boneMatrices, count)) {
                uniformBuffers.uploadBones(item.boneMatrices, count)
            }
        } else {
            val bonesLoc = prog.uBonesLoc
            if (drawShadowState.shouldUploadBones(bonesLoc, item.boneMatrices, count)) {
                GLES20.glUniformMatrix4fv(bonesLoc, count, false, item.boneMatrices, 0)
            }
        }
    }

    if (isSilhouetteProg) {
        val modelLoc = prog.uModelLoc
        if (drawShadowState.shouldUploadModel(modelLoc, item.modelMatrix)) {
            GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
        }
        val silColorLoc = prog.uSilhouetteColorLoc
        if (silColorLoc >= 0) {
            GLES20.glUniform4f(
                silColorLoc,
                AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_R,
                AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_G,
                AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_B,
                AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_A,
            )
        }
        val fillColorLoc = prog.uFillColorLoc
        if (fillColorLoc >= 0) {
            GLES20.glUniform4f(
                fillColorLoc,
                AvatarSilhouetteBindingLogic.DEFAULT_FILL_R,
                AvatarSilhouetteBindingLogic.DEFAULT_FILL_G,
                AvatarSilhouetteBindingLogic.DEFAULT_FILL_B,
                AvatarSilhouetteBindingLogic.DEFAULT_FILL_A,
            )
        }
        resolveLiveGlesSilhouetteUniforms(
            item = item,
            liveSnapshot = if (item.regionHandle == 0L) {
                avatarRevealCoordinator.snapshotFor(item.localId)
            } else {
                SharedAvatarRevealCoordinator.READY_SNAPSHOT
            },
            outParams = silhouetteUniformScratch,
        )
        val silParamsLoc = prog.uSilhouetteParamsLoc
        if (silParamsLoc >= 0) {
            GLES20.glUniform4f(
                silParamsLoc,
                AvatarSilhouetteBindingLogic.DEFAULT_FRESNEL_POWER,
                AvatarSilhouetteBindingLogic.DEFAULT_RIM_INTENSITY,
                silhouetteUniformScratch[0],
                silhouetteUniformScratch[1],
            )
        }
        val revealParamsLoc = prog.uRevealParamsLoc
        if (revealParamsLoc >= 0) {
            val useSkinFlag = if (item.isRigged && item.boneMatrices != null && item.boneCount > 0) 1f else 0f
            GLES20.glUniform4f(
                revealParamsLoc,
                silhouetteUniformScratch[2],
                SharedAvatarRevealCoordinator.DEFAULT_REVEAL_EDGE_WIDTH_M,
                item.silhouetteNormalOffset,
                useSkinFlag,
            )
        }
        drawGlesItemWithCullPolicy(
            isTransparentPass = isTransparentPass,
            doubleSided = item.doubleSided,
            shadowState = drawShadowState,
            setCullEnabled = { enabled ->
                if (enabled) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
            },
            setCullFaceMode = { mode -> GLES20.glCullFace(mode) },
            drawOnce = {
                GlesGeometryBuilder.drawMesh(prog, item.mesh)
                counters?.recordIndexedTriangles(item.mesh.indexCount)
            },
        )
        return currentProg
    }

    bindBucketItemMaterial(
        prog = prog,
        item = item,
        isEs3 = isEs3,
        isLitProg = isLitProg,
        tex = tex,
        uploadModel = true,
        cameraPos = cameraPos,
        refractColorTexId = refractColorTexId,
    )
    drawGlesItemWithCullPolicy(
        isTransparentPass = isTransparentPass,
        doubleSided = item.doubleSided,
        shadowState = drawShadowState,
        setCullEnabled = { enabled ->
            if (enabled) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
        },
        setCullFaceMode = { mode -> GLES20.glCullFace(mode) },
        drawOnce = {
            GlesGeometryBuilder.drawMesh(prog, item.mesh, wireframe = wireframe)
            counters?.recordIndexedTriangles(item.mesh.indexCount)
        },
    )
    return currentProg
}

internal fun GlesWorldRenderer.drawBucket(
    items: List<GlesDrawItem<GlesMeshBuffer>>,
    lib: GlesShaderLibrary,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    aurora: AuroraAtmosphereFrame,
    directToneMap: Boolean,
    isTransparentPass: Boolean,
    cameraPos: FloatArray,
    viewProj: FloatArray = viewProjMat,
    batches: List<GlesInstanceBatch<GlesMeshBuffer>> = emptyList(),
    counters: GlesFrameCounters? = null,
    wireframe: Boolean = false,
    suppressUnderwaterCamFog: Boolean = false,
    refractColorTexId: Int = 0,
) {
    val entryCullEnabled = true
    val entryCullFaceMode = GLES20.GL_BACK
    drawShadowState.beginPass(
        initialCullEnabled = entryCullEnabled,
        initialCullFaceMode = entryCullFaceMode,
    )
    var activeProg: GlesProgram? = null
    bucketBoundTextures.fill(-1)
    val fogCol = aurora.skyFogHorizonColor
    val toneMapFlag = if (directToneMap) 1f else 0f
    val isEs3 = useEs3Pipeline
    val uboReady = isEs3 && uniformBuffers.isReady
    val instanceUboReady = uboReady && uniformBuffers.isInstanceReady
    val shadowActive = isEs3 && env.shadowActiveThisFrame && env.shadowMapTexId != 0

    val allowExtendedPbr = isEs3 && lib.shaderProfile == GlesShaderProfile.STANDARD
    if (!isTransparentPass && batches.isNotEmpty()) {
        for (b in batches.indices) {
            val batch = batches[b]
            val batchItems = batch.items
            val rep = batch.representative
            val effectiveBatchProgId =
                if (!allowExtendedPbr) {
                    GlesDrawListPlanner.resolveFallbackProgramId(batch.programId)
                } else {
                    batch.programId
                }
            val fallbackBatchProgId = GlesDrawListPlanner.resolveFallbackProgramId(effectiveBatchProgId)
            val instProg =
                if (instanceUboReady && batch.isInstanced && rep.mesh.vao != 0) {
                    lib.getInstanced(effectiveBatchProgId)
                        ?: (if (fallbackBatchProgId != effectiveBatchProgId) lib.getInstanced(fallbackBatchProgId) else null)
                } else {
                    null
                }
            if (instProg != null && instProg.usesInstanceUbo) {
                val isLitProg = instProg.id != GlesShaderProgramId.PRIM_UNLIT
                if (instProg !== activeProg) {
                    activateBucketProgram(
                        prog = instProg,
                        isSilhouetteProg = false,
                        isLitProg = isLitProg,
                        isTransparentPass = false,
                        isEs3 = isEs3,
                        uboReady = uboReady,
                        shadowActive = shadowActive,
                        directToneMap = directToneMap,
                        toneMapFlag = toneMapFlag,
                        fogCol = fogCol,
                        cameraPos = cameraPos,
                        viewProj = viewProj,
                        tex = tex,
                        env = env,
                        aurora = aurora,
                        suppressUnderwaterCamFog = suppressUnderwaterCamFog,
                    )
                    activeProg = instProg
                }
                val wantCull = !rep.doubleSided
                if (drawShadowState.shouldChangeCullFace(wantCull)) {
                    if (wantCull) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
                }
                if (wantCull && drawShadowState.shouldChangeCullFaceMode(GLES20.GL_BACK)) {
                    GLES20.glCullFace(GLES20.GL_BACK)
                }
                bindBucketItemMaterial(
                    prog = instProg,
                    item = rep,
                    isEs3 = isEs3,
                    isLitProg = isLitProg,
                    tex = tex,
                    uploadModel = false,
                    cameraPos = cameraPos,
                )
                val uploaded = uniformBuffers.uploadInstances(batchItems)
                if (uploaded == batch.instanceCount && GlesGeometryBuilder.drawMeshInstanced(rep.mesh, uploaded, wireframe = wireframe)) {
                    counters?.recordTriangles((rep.mesh.indexCount / 3) * uploaded)
                    continue
                }
            }
            for (i in batchItems.indices) {
                activeProg =
                    drawBucketSingleItem(
                        item = batchItems[i],
                        activeProg = activeProg,
                        lib = lib,
                        tex = tex,
                        env = env,
                        aurora = aurora,
                        directToneMap = directToneMap,
                        toneMapFlag = toneMapFlag,
                        fogCol = fogCol,
                        isTransparentPass = false,
                        isEs3 = isEs3,
                        uboReady = uboReady,
                        shadowActive = shadowActive,
                        cameraPos = cameraPos,
                        viewProj = viewProj,
                        counters = counters,
                        wireframe = wireframe,
                        suppressUnderwaterCamFog = suppressUnderwaterCamFog,
                    )
            }
        }
    } else {
        for (i in items.indices) {
            activeProg =
                drawBucketSingleItem(
                    item = items[i],
                    activeProg = activeProg,
                    lib = lib,
                    tex = tex,
                    env = env,
                    aurora = aurora,
                    directToneMap = directToneMap,
                    toneMapFlag = toneMapFlag,
                    fogCol = fogCol,
                    isTransparentPass = isTransparentPass,
                    isEs3 = isEs3,
                    uboReady = uboReady,
                    shadowActive = shadowActive,
                    cameraPos = cameraPos,
                    viewProj = viewProj,
                    counters = counters,
                    wireframe = wireframe,
                    suppressUnderwaterCamFog = suppressUnderwaterCamFog,
                    refractColorTexId = refractColorTexId,
                )
        }
    }

    if (drawShadowState.shouldRestoreCullFaceMode()) {
        GLES20.glCullFace(entryCullFaceMode)
    }
    if (drawShadowState.shouldRestoreCullFace()) {
        if (entryCullEnabled) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
    }
    if (drawShadowState.shouldRestoreTextureUnit0()) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }
}
