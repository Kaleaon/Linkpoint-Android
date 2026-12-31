package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.NearbyLight
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.projectorLod
import app.linkpoint.core.scene.resolveFilamentLightsInto
import app.linkpoint.core.scene.resolveSpotProjector
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import java.util.UUID
import kotlin.math.sqrt

/** One scene object light entry collected by [GlesWorldRenderer.syncLights]. */
internal data class GlesLightSceneEntry(
    val localId: Long,
    val position: Vec3,
    val rotation: Quat,
    val scale: Vec3,
    val light: LightParams,
    val lightImage: LightImageParams?,
)

/** Resident GLES 2D texture handle and metadata for a spotlight projector map. */
internal data class GlesProjectorTextureHandle(
    val glId: Int,
    val width: Int,
    val flipY: Boolean,
)

/** One active ES 3.0 spotlight projector bound for the current frame. */
data class GlesActiveProjector(
    val projector: SpotProjector,
    val textureGlId: Int,
    val flipY: Boolean,
)

/**
 * Determine the maximum number of simultaneous ES 3.0 spotlight projectors allowed by [effectsBudget].
 * Returns `0` on ES 2.0, when projector prefetching is disabled by the effects budget, or when the
 * local light budget is exhausted.
 */
internal fun resolveGlesProjectorBudget(
    effectsBudget: ResolvedEffectsBudget,
    isEs3: Boolean,
): Int {
    if (!isEs3 || !effectsBudget.allowProjectorPrefetch) return 0
    val localLights = effectsBudget.maxGlesLocalLights
    if (localLights <= 0) return 0
    if (localLights <= 2) return 1
    return GlesShaderCatalog.MAX_SPOT_PROJECTORS
}

/** Resolved ES 3.0 spotlight projectors, their local IDs (excluded from point lights), and textures to prefetch. */
internal data class GlesResolvedSpotProjectors(
    val projectors: List<GlesActiveProjector>,
    val activeLocalIds: Set<Long>,
    val prefetchTextureIds: List<UUID>,
)

private class ScoredGlesSpotEntry(
    val score: Float,
    val distance: Float,
    val entry: GlesLightSceneEntry,
)

/**
 * Resolve up to [resolveGlesProjectorBudget] highest-priority ES 3.0 [SpotProjector]s with resident
 * projection textures from [entries]. Non-resident candidates within budget are returned in
 * [GlesResolvedSpotProjectors.prefetchTextureIds] and excluded from [GlesResolvedSpotProjectors.activeLocalIds]
 * so they remain in the point-light fallback pool without blanking.
 *
 * When [frustumCuller] is provided, spotlight projectors whose influence spheres lie completely
 * outside the view frustum are discarded before slot or prefetch selection. When [cameraForward]
 * is provided, frustum-intersecting projectors that do not contain [eye] receive the same bounded
 * forward-direction weighting as [LocalLightBudgeter].
 */
internal fun resolveGlesSpotProjectors(
    entries: List<GlesLightSceneEntry>,
    eye: Vec3,
    effectsBudget: ResolvedEffectsBudget,
    isEs3: Boolean,
    resolveTexture: (UUID) -> GlesProjectorTextureHandle?,
    frustumCuller: FrustumCuller? = null,
    cameraForward: Vec3? = null,
    previousActiveIds: LongArray? = null,
    previousActiveCount: Int = previousActiveIds?.size ?: 0,
    rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null,
): GlesResolvedSpotProjectors {
    val maxProjectors = resolveGlesProjectorBudget(effectsBudget, isEs3)
    if (maxProjectors <= 0) {
        return GlesResolvedSpotProjectors(
            projectors = emptyList(),
            activeLocalIds = emptySet(),
            prefetchTextureIds = emptyList(),
        )
    }

    val activeProjectors = ArrayList<GlesActiveProjector>(maxProjectors)
    val activeProjectorIds = HashSet<Long>(maxProjectors * 2)
    val prefetchTextureIds = ArrayList<UUID>(maxProjectors)

    var hasForward = false
    var fwdX = 0f
    var fwdY = 0f
    var fwdZ = 0f
    if (cameraForward != null) {
        val lenSq =
            cameraForward.x * cameraForward.x +
                cameraForward.y * cameraForward.y +
                cameraForward.z * cameraForward.z
        if (lenSq > 1e-12f) {
            val invLen = 1f / sqrt(lenSq)
            fwdX = cameraForward.x * invLen
            fwdY = cameraForward.y * invLen
            fwdZ = cameraForward.z * invLen
            hasForward = true
        }
    }
    val prevCount = if (previousActiveIds != null) minOf(previousActiveCount, previousActiveIds.size) else 0

    val spotEntries = ArrayList<ScoredGlesSpotEntry>()
    for (entry in entries) {
        val radius = entry.light.radius
        if (radius <= 0.05f || entry.light.intensity <= 0.01f) continue
        val image = entry.lightImage ?: continue
        if (!image.isSpotlight) continue
        val dx = entry.position.x - eye.x
        val dy = entry.position.y - eye.y
        val dz = entry.position.z - eye.z
        val distSq = dx * dx + dy * dy + dz * dz
        val dist = sqrt(distSq)
        if (dist > effectsBudget.maxLightRangeMeters) continue
        if (frustumCuller != null && !frustumCuller.intersectsSphere(entry.position.x, entry.position.y, entry.position.z, radius)) continue
        var score = dist
        if (hasForward) {
            score *= LocalLightBudgeter.forwardPenaltyMultiplier(dx, dy, dz, distSq, radius, fwdX, fwdY, fwdZ)
        }
        if (prevCount > 0 && LocalLightBudgeter.containsId(previousActiveIds, prevCount, entry.localId)) {
            score *= LocalLightBudgeter.HYSTERESIS_SCORE_MULTIPLIER
        }
        spotEntries += ScoredGlesSpotEntry(score = score, distance = dist, entry = entry)
    }
    spotEntries.sortWith(compareBy<ScoredGlesSpotEntry> { it.score }.thenBy { it.entry.localId })

    if (spotEntries.isNotEmpty()) {
        val entryById = HashMap<Long, GlesLightSceneEntry>(spotEntries.size * 2)
        val nearby = ArrayList<NearbyLight>(spotEntries.size)
        for (scored in spotEntries) {
            val entry = scored.entry
            entryById[entry.localId] = entry
            nearby += NearbyLight(
                localId = entry.localId,
                position = entry.position,
                params = entry.light,
                distance = scored.distance,
                rotation = entry.rotation,
                lightImage = entry.lightImage,
            )
        }
        val specs = ArrayList<FilamentLightSpec>(nearby.size)
        resolveFilamentLightsInto(nearby, specs)

        val seenPrefetch = HashSet<UUID>(maxProjectors * 2)
        for (spec in specs) {
            if (activeProjectors.size >= maxProjectors) break
            val texId = app.linkpoint.viewer.world.resolveRlvaSpotProjectorTextureId(
                projectorTextureId = spec.projectionTexture,
                override = rlvaCameraTextureOverride,
            ) ?: continue
            val entry = entryById[spec.localId] ?: continue
            val image = entry.lightImage ?: continue
            val handle = resolveTexture(texId)
            if (handle == null || handle.glId == 0 || handle.width <= 0) {
                if (prefetchTextureIds.size < maxProjectors && seenPrefetch.add(texId)) {
                    prefetchTextureIds += texId
                }
                continue
            }
            val projector = resolveSpotProjector(
                spec = spec,
                image = image,
                rotation = entry.rotation,
                scale = entry.scale,
                textureWidth = handle.width,
            ) ?: continue
            activeProjectors += GlesActiveProjector(
                projector = projector,
                textureGlId = handle.glId,
                flipY = handle.flipY,
            )
            activeProjectorIds += entry.localId
        }
    }

    return GlesResolvedSpotProjectors(
        projectors = activeProjectors,
        activeLocalIds = activeProjectorIds,
        prefetchTextureIds = prefetchTextureIds,
    )
}

/** Default per-slot resolution of the ES 3.0 two-slot spotlight projector shadow atlas. */
internal const val GLES_PROJECTOR_SHADOW_MAP_SIZE: Int = 512

/** Default depth bias for the ES 3.0 spotlight projector shadow 2x2 PCF comparison. */
internal const val GLES_PROJECTOR_SHADOW_BIAS: Float = 0.0025f

/** Default shadow occlusion strength (`1.0` = full occlusion) for ES 3.0 spotlight projectors. */
internal const val GLES_PROJECTOR_SHADOW_STRENGTH: Float = 1.0f

/**
 * Resolve the texture unit bound to `uProjShadowMap`, immediately after the last projector color
 * map (`uProjMap0`, `uProjMap1`).
 *
 * - Lit prim/avatar pass (`firstTextureUnit = 5`): unit `7` (8 total fragment texture units).
 * - ES 3.0 terrain pass (`firstTextureUnit = 6`): unit `8` (9 total fragment texture units).
 */
internal fun resolveGlesProjectorShadowTextureUnit(firstTextureUnit: Int): Int = firstTextureUnit + GlesShaderCatalog.MAX_SPOT_PROJECTORS

/** Reusable scratch arrays for uploading ES 3.0 [SpotProjector] frustum and shadow uniforms without per-frame allocation. */
class GlesProjectorUniformBuffers {
    val originNear = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val axisTanHalf = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val rightAspect = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val upRange = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val centerSize = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val colorFalloff = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val focusAmbLodFlip = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val shadowViewProj = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 16)
    val shadowParams = FloatArray(4)
    var shadowMapTexId: Int = 0
        private set
    var shadowActiveSlotCount: Int = 0
        private set
    val isShadowEnabled: Boolean
        get() = shadowActiveSlotCount > 0 && shadowParams[0] > 0.5f && shadowMapTexId != 0
    var activeCount: Int = 0
        private set

    fun clear() {
        activeCount = 0
        originNear.fill(0f)
        axisTanHalf.fill(0f)
        rightAspect.fill(0f)
        upRange.fill(0f)
        centerSize.fill(0f)
        colorFalloff.fill(0f)
        focusAmbLodFlip.fill(0f)
        clearShadow()
    }

    fun clearShadow() {
        shadowViewProj.fill(0f)
        shadowParams.fill(0f)
        shadowMapTexId = 0
        shadowActiveSlotCount = 0
    }

    fun packShadow(
        enabled: Boolean,
        viewProj: FloatArray?,
        shadowMapTexId: Int,
        shadowMapSize: Int = GLES_PROJECTOR_SHADOW_MAP_SIZE,
        activeSlotCount: Int = 1,
        bias: Float = GLES_PROJECTOR_SHADOW_BIAS,
        strength: Float = GLES_PROJECTOR_SHADOW_STRENGTH,
    ) {
        val clampedSlots = activeSlotCount.coerceIn(0, GlesShaderCatalog.MAX_SPOT_PROJECTORS)
        if (!enabled ||
            clampedSlots <= 0 ||
            viewProj == null ||
            viewProj.size < clampedSlots * 16 ||
            shadowMapTexId == 0 ||
            shadowMapSize <= 0
        ) {
            clearShadow()
            return
        }
        val copyFloats = clampedSlots * 16
        viewProj.copyInto(shadowViewProj, destinationOffset = 0, startIndex = 0, endIndex = copyFloats)
        if (copyFloats < shadowViewProj.size) {
            shadowViewProj.fill(0f, fromIndex = copyFloats, toIndex = shadowViewProj.size)
        }
        shadowParams[0] = clampedSlots.toFloat()
        shadowParams[1] = 1f / shadowMapSize.toFloat()
        shadowParams[2] = bias
        shadowParams[3] = strength
        this.shadowMapTexId = shadowMapTexId
        this.shadowActiveSlotCount = clampedSlots
    }

    fun pack(projectors: List<GlesActiveProjector>) {
        val count = minOf(projectors.size, GlesShaderCatalog.MAX_SPOT_PROJECTORS)
        activeCount = count
        for (i in 0 until count) {
            val active = projectors[i]
            val p = active.projector
            val off = i * 4
            originNear[off] = p.origin.x
            originNear[off + 1] = p.origin.y
            originNear[off + 2] = p.origin.z
            originNear[off + 3] = p.near

            axisTanHalf[off] = p.axis.x
            axisTanHalf[off + 1] = p.axis.y
            axisTanHalf[off + 2] = p.axis.z
            axisTanHalf[off + 3] = p.tanHalfFov

            rightAspect[off] = p.right.x
            rightAspect[off + 1] = p.right.y
            rightAspect[off + 2] = p.right.z
            rightAspect[off + 3] = p.aspect

            upRange[off] = p.up.x
            upRange[off + 1] = p.up.y
            upRange[off + 2] = p.up.z
            upRange[off + 3] = p.range

            centerSize[off] = p.center.x
            centerSize[off + 1] = p.center.y
            centerSize[off + 2] = p.center.z
            centerSize[off + 3] = p.size

            colorFalloff[off] = p.colorR
            colorFalloff[off + 1] = p.colorG
            colorFalloff[off + 2] = p.colorB
            colorFalloff[off + 3] = p.falloff

            focusAmbLodFlip[off] = p.focus
            focusAmbLodFlip[off + 1] = p.ambiance
            focusAmbLodFlip[off + 2] = p.projLod
            focusAmbLodFlip[off + 3] = if (active.flipY) 1f else 0f
        }
    }
}

/** Add all active spotlight projector texture UUIDs into [out] for texture-cache eviction protection. */
internal fun collectActiveGlesProjectorTextures(
    projectors: List<GlesActiveProjector>,
    out: MutableSet<UUID>,
) {
    for (i in projectors.indices) {
        val _ = out.add(projectors[i].projector.texture)
    }
}

/**
 * Scrub [activeProjectors] when GL texture [oldGlId] is about to be destroyed.
 *
 * When [replacementGlId] is a valid non-zero handle (preview-mip promotion or media texture
 * replacement), matching entries are updated in place with the replacement handle,
 * [replacementFlipY], and updated `projLod` (when [replacementWidth] is positive). When
 * [replacementGlId] is null or zero (eviction/pruning), matching entries are removed. Whenever any
 * entry changes, [buffers] is re-packed so subsequent draw passes never bind a deleted handle.
 */
internal fun scrubGlesActiveProjectorsOnTextureDestroy(
    activeProjectors: MutableList<GlesActiveProjector>,
    buffers: GlesProjectorUniformBuffers,
    oldGlId: Int,
    replacementGlId: Int?,
    replacementFlipY: Boolean = false,
    replacementWidth: Int? = null,
): Boolean {
    if (oldGlId == 0 || activeProjectors.isEmpty()) return false
    val validReplacement = replacementGlId?.takeIf { it != 0 }
    val updatedProjLod = replacementWidth?.takeIf { it > 0 }?.let { projectorLod(it) }
    var changed = false
    var anyRemoved = false
    for (i in activeProjectors.lastIndex downTo 0) {
        val entry = activeProjectors[i]
        if (entry.textureGlId != oldGlId) continue
        changed = true
        if (validReplacement != null) {
            val updatedProjector =
                if (updatedProjLod != null) {
                    entry.projector.copy(projLod = updatedProjLod)
                } else {
                    entry.projector
                }
            activeProjectors[i] =
                entry.copy(
                    projector = updatedProjector,
                    textureGlId = validReplacement,
                    flipY = replacementFlipY,
                )
        } else {
            anyRemoved = true
            val _ = activeProjectors.removeAt(i)
        }
    }
    if (changed) {
        buffers.pack(activeProjectors)
        if (anyRemoved || activeProjectors.isEmpty()) {
            buffers.clearShadow()
        }
    }
    return changed
}

/** Clear [activeProjectors] and reset [buffers] without issuing GL calls (safe for context loss and teardown). */
internal fun clearGlesActiveProjectors(
    activeProjectors: MutableList<GlesActiveProjector>,
    buffers: GlesProjectorUniformBuffers,
) {
    activeProjectors.clear()
    buffers.clear()
}

/** Upload ES 3.0 spotlight projector frustum uniforms and bind 2D projection textures to consecutive units. */
internal fun uploadGlesProjectorUniforms(
    program: GlesProgram,
    projectors: List<GlesActiveProjector>,
    buffers: GlesProjectorUniformBuffers,
    firstTextureUnit: Int,
    whiteTextureId: Int,
    activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
) {
    val count = minOf(projectors.size, buffers.activeCount, GlesShaderCatalog.MAX_SPOT_PROJECTORS)
    val countLoc = program.uniform("uProjCount")
    if (countLoc >= 0) {
        GLES20.glUniform1i(countLoc, count)
    }
    if (count > 0) {
        val originLoc = program.uniform("uProjOriginNear")
        if (originLoc >= 0) GLES20.glUniform4fv(originLoc, count, buffers.originNear, 0)
        val axisLoc = program.uniform("uProjAxisTanHalf")
        if (axisLoc >= 0) GLES20.glUniform4fv(axisLoc, count, buffers.axisTanHalf, 0)
        val rightLoc = program.uniform("uProjRightAspect")
        if (rightLoc >= 0) GLES20.glUniform4fv(rightLoc, count, buffers.rightAspect, 0)
        val upLoc = program.uniform("uProjUpRange")
        if (upLoc >= 0) GLES20.glUniform4fv(upLoc, count, buffers.upRange, 0)
        val centerLoc = program.uniform("uProjCenterSize")
        if (centerLoc >= 0) GLES20.glUniform4fv(centerLoc, count, buffers.centerSize, 0)
        val colorLoc = program.uniform("uProjColorFalloff")
        if (colorLoc >= 0) GLES20.glUniform4fv(colorLoc, count, buffers.colorFalloff, 0)
        val focusLoc = program.uniform("uProjFocusAmbLodFlip")
        if (focusLoc >= 0) GLES20.glUniform4fv(focusLoc, count, buffers.focusAmbLodFlip, 0)
    }
    for (i in 0 until GlesShaderCatalog.MAX_SPOT_PROJECTORS) {
        val samplerLoc = program.uniform("uProjMap$i")
        if (samplerLoc >= 0) {
            val unit = firstTextureUnit + i
            activateTextureUnit(unit)
            val glId = if (i < count && projectors[i].textureGlId != 0) projectors[i].textureGlId else whiteTextureId
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
            GLES20.glUniform1i(samplerLoc, unit)
        }
    }
    val shadowSlotCount = if (count > 0 && buffers.isShadowEnabled) {
        minOf(count, buffers.shadowActiveSlotCount)
    } else {
        0
    }
    val shadowActive = shadowSlotCount > 0
    val shadowVpLoc = program.uniform("uProjShadowViewProj")
    if (shadowVpLoc >= 0) {
        GLES20.glUniformMatrix4fv(
            shadowVpLoc,
            GlesShaderCatalog.MAX_SPOT_PROJECTORS,
            false,
            buffers.shadowViewProj,
            0,
        )
    }
    val shadowParamsLoc = program.uniform("uProjShadowParams")
    if (shadowParamsLoc >= 0) {
        if (shadowActive) {
            GLES20.glUniform4f(
                shadowParamsLoc,
                shadowSlotCount.toFloat(),
                buffers.shadowParams[1],
                buffers.shadowParams[2],
                buffers.shadowParams[3],
            )
        } else {
            GLES20.glUniform4f(shadowParamsLoc, 0f, 0f, 0f, 0f)
        }
    }
    val shadowMapLoc = program.uniform("uProjShadowMap")
    if (shadowMapLoc >= 0) {
        val shadowUnit = resolveGlesProjectorShadowTextureUnit(firstTextureUnit)
        activateTextureUnit(shadowUnit)
        val shadowGlId = if (shadowActive) buffers.shadowMapTexId else whiteTextureId
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, shadowGlId)
        GLES20.glUniform1i(shadowMapLoc, shadowUnit)
    }
}

/**
 * Bind ES 3.0 lit-program PBR sampler units (`uNormalMap`, `uMetallicRoughnessMap`, `uEmissiveMap`,
 * `uOcclusionMap`, `uSpecularMap` on unit 12), directional sun shadow map + matrix/parameters
 * (`uShadowMap`, `uLightViewProj`, `uShadowParams`), and active spotlight projector uniforms/textures
 * on consecutive texture units starting at 5.
 */
internal fun bindGlesLitEs3MapsShadowAndProjectors(
    program: GlesProgram,
    shadowActive: Boolean,
    shadowMapTexId: Int,
    whiteTextureId: Int,
    lightViewProjMatrix: FloatArray,
    shadowTexel: Float,
    projectors: List<GlesActiveProjector>,
    projectorUniformBuffers: GlesProjectorUniformBuffers,
    activateTextureUnit: (Int) -> Unit,
    refractColorTexId: Int = 0,
) {
    val normLoc = program.uniform("uNormalMap")
    if (normLoc >= 0) GLES20.glUniform1i(normLoc, 1)
    val mrLoc = program.uniform("uMetallicRoughnessMap")
    if (mrLoc >= 0) GLES20.glUniform1i(mrLoc, 2)
    val emLoc = program.uniform("uEmissiveMap")
    if (emLoc >= 0) GLES20.glUniform1i(emLoc, 3)
    val occLoc = program.uniform("uOcclusionMap")
    if (occLoc >= 0) GLES20.glUniform1i(occLoc, 8)
    val refractLoc = program.uniform("uRefractColorTex")
    if (refractLoc >= 0) {
        activateTextureUnit(GlesSkyIblManager.LIT_REFRACT_COLOR_TEXTURE_UNIT)
        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (refractColorTexId != 0) refractColorTexId else whiteTextureId,
        )
        GLES20.glUniform1i(refractLoc, GlesSkyIblManager.LIT_REFRACT_COLOR_TEXTURE_UNIT)
    }
    val specLoc = program.uniform("uSpecularMap")
    if (specLoc >= 0) GLES20.glUniform1i(specLoc, 12)
    val transThickLoc = program.uniform("uTransmissionThicknessMap")
    if (transThickLoc >= 0) {
        GLES20.glUniform1i(transThickLoc, GlesSkyIblManager.LIT_TRANSMISSION_THICKNESS_TEXTURE_UNIT)
    }
    val ccMapLoc = program.uniform("uClearcoatMap")
    if (ccMapLoc >= 0) {
        GLES20.glUniform1i(ccMapLoc, GlesSkyIblManager.LIT_EXT_CLEARCOAT_TEXTURE_UNIT)
    }
    val ccNormMapLoc = program.uniform("uClearcoatNormalMap")
    if (ccNormMapLoc >= 0) {
        GLES20.glUniform1i(ccNormMapLoc, GlesSkyIblManager.LIT_EXT_CLEARCOAT_NORMAL_TEXTURE_UNIT)
    }
    val sheenMapLoc = program.uniform("uSheenMap")
    if (sheenMapLoc >= 0) {
        GLES20.glUniform1i(sheenMapLoc, GlesSkyIblManager.LIT_EXT_SHEEN_TEXTURE_UNIT)
    }
    val anisoMapLoc = program.uniform("uAnisotropyMap")
    if (anisoMapLoc >= 0) {
        GLES20.glUniform1i(anisoMapLoc, GlesSkyIblManager.LIT_EXT_ANISOTROPY_TEXTURE_UNIT)
    }
    val shLoc = program.uniform("uShadowMap")
    if (shLoc >= 0) {
        activateTextureUnit(4)
        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (shadowActive) shadowMapTexId else whiteTextureId,
        )
        GLES20.glUniform1i(shLoc, 4)
    }
    val lvpLoc = program.uniform("uLightViewProj")
    if (lvpLoc >= 0) {
        GLES20.glUniformMatrix4fv(lvpLoc, 1, false, lightViewProjMatrix, 0)
    }
    val spLoc = program.uniform("uShadowParams")
    if (spLoc >= 0) {
        GLES20.glUniform4f(
            spLoc,
            if (shadowActive) 1f else 0f,
            shadowTexel,
            0.0025f,
            0.68f,
        )
    }
    uploadGlesProjectorUniforms(
        program = program,
        projectors = projectors,
        buffers = projectorUniformBuffers,
        firstTextureUnit = 5,
        whiteTextureId = whiteTextureId,
        activateTextureUnit = activateTextureUnit,
    )
}

internal fun spotProjectorDeclsSnippet(indent: String): String =
    """
        uniform int uProjCount;
        uniform highp vec4 uProjOriginNear[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjAxisTanHalf[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjRightAspect[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjUpRange[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjCenterSize[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjColorFalloff[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjFocusAmbLodFlip[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform sampler2D uProjMap0;
        uniform sampler2D uProjMap1;
        uniform highp mat4 uProjShadowViewProj[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];
        uniform highp vec4 uProjShadowParams;
        uniform highp sampler2D uProjShadowMap;
    """.trimIndent().prependIndent(indent).trimStart()

internal fun spotProjectorCommonHelpersSnippet(indent: String): String =
    """
        vec4 sampleProjectorMap(int idx, vec2 tc, float lod) {
            if (idx == 0) return textureLod(uProjMap0, tc, lod);
            return textureLod(uProjMap1, tc, lod);
        }

        float sampleProjectorShadowPcf(int idx, highp vec3 worldPos, float projNl) {
            if (float(idx) >= uProjShadowParams.x - 0.5) return 1.0;
            highp mat4 shadowVp = (idx == 0) ? uProjShadowViewProj[0] : uProjShadowViewProj[1];
            highp vec4 lightClip = shadowVp * vec4(worldPos, 1.0);
            if (lightClip.w <= 1e-5) return 1.0;
            highp vec3 proj = (lightClip.xyz / lightClip.w) * 0.5 + 0.5;
            if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) {
                return 1.0;
            }
            highp float bias = max(uProjShadowParams.z * (1.0 - projNl), uProjShadowParams.z * 0.35);
            highp float texelV = uProjShadowParams.y;
            highp float texelU = 0.5 * texelV;
            highp float halfTexelU = 0.5 * texelU;
            highp float halfTexelV = 0.5 * texelV;
            highp float tileOriginU = (idx == 0) ? 0.0 : 0.5;
            highp vec2 tileMin = vec2(tileOriginU + halfTexelU, halfTexelV);
            highp vec2 tileMax = vec2(tileOriginU + 0.5 - halfTexelU, 1.0 - halfTexelV);
            highp vec2 atlasUv = vec2(proj.x * 0.5 + tileOriginU, proj.y);
            highp vec2 offset = vec2(halfTexelU, halfTexelV);
            float lit = 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, clamp(atlasUv + vec2(-offset.x, -offset.y), tileMin, tileMax)).r) ? 1.0 : 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, clamp(atlasUv + vec2( offset.x, -offset.y), tileMin, tileMax)).r) ? 1.0 : 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, clamp(atlasUv + vec2(-offset.x,  offset.y), tileMin, tileMax)).r) ? 1.0 : 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, clamp(atlasUv + vec2( offset.x,  offset.y), tileMin, tileMax)).r) ? 1.0 : 0.0;
            return mix(1.0, lit * 0.25, uProjShadowParams.w);
        }
    """.trimIndent().prependIndent(indent).trimStart()

internal fun spotProjectorDiffuseHelperSnippet(
    indent: String,
    includeSubsurface: Boolean = false,
): String {
    val extraParams = if (includeSubsurface) ", vec3 viewDir" else ""
    val subsurfaceHoist = if (includeSubsurface) {
        "\n" +
            """
            bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;
            float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);
            float sssPower = max(uSubsurfaceParams.y, 1.0);
            vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));
            """.trimIndent().prependIndent("            ")
    } else {
        ""
    }
    val subsurfaceAccum = if (includeSubsurface) {
        """
                total += (projDiffuse + projAmb) * projVis;
                if (hasSss) {
                    total += evalSkinSubsurface(
                        n,
                        viewDir,
                        projL,
                        dlit * (3.25 * distAtten / 3.14159265),
                        albedoLin,
                        sssColor,
                        sssThickness,
                        sssPower
                    ) * projVis;
                }
        """.trimIndent().prependIndent("                ").trimStart()
    } else {
        "total += (projDiffuse + projAmb) * projVis;"
    }
    return """
        vec3 evalSpotProjectorsDiffuse(highp vec3 worldPos, vec3 n, vec3 albedoLin$extraParams) {
            if (uProjCount <= 0) return vec3(0.0);
            vec3 total = vec3(0.0);$subsurfaceHoist
            for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {
                if (i >= uProjCount) break;
                highp vec3 origin = uProjOriginNear[i].xyz;
                highp float nearPlane = uProjOriginNear[i].w;
                highp vec3 axis = uProjAxisTanHalf[i].xyz;
                highp float tanHalf = uProjAxisTanHalf[i].w;
                highp vec3 rightAxis = uProjRightAspect[i].xyz;
                highp float aspect = uProjRightAspect[i].w;
                highp vec3 upAxis = uProjUpRange[i].xyz;
                highp float projRange = max(uProjUpRange[i].w, 1e-3);
                highp vec3 center = uProjCenterSize[i].xyz;
                highp float size = max(uProjCenterSize[i].w, 1e-3);
                highp float centerDist = length(worldPos - center);
                highp vec3 rel = worldPos - origin;
                highp float projZ = dot(rel, axis);
                if (centerDist >= size || projZ < nearPlane) continue;
                highp float projU = 0.5 + 0.5 * (dot(rel, rightAxis) / max(projZ * tanHalf * aspect, 1e-5));
                highp float projV = 0.5 + 0.5 * (dot(rel, upAxis) / max(projZ * tanHalf, 1e-5));
                if (projU <= 0.0 || projU >= 1.0 || projV <= 0.0 || projV >= 1.0) continue;
                float focus = uProjFocusAmbLodFlip[i].x;
                float ambiance = uProjFocusAmbLodFlip[i].y;
                float maxLod = uProjFocusAmbLodFlip[i].z;
                float flipY = uProjFocusAmbLodFlip[i].w;
                vec2 projTc = vec2(projU, mix(projV, 1.0 - projV, flipY));
                highp float lDist = dot(worldPos - center, axis);
                float diff = clamp((lDist - focus) / projRange, 0.0, 1.0);
                float lod = diff * maxLod;
                vec4 plcol = sampleProjectorMap(i, projTc, lod);
                plcol.rgb = srgbToLinear(plcol.rgb);
                float det = maxLod > 0.0 ? min(lod / (maxLod * 0.5), 1.0) : 1.0;
                float edge = 0.25 * det;
                float dmin = min(0.5 - abs(projU - 0.5), 0.5 - abs(projV - 0.5));
                float edgeFade = edge > 0.0 ? clamp(dmin / edge, 0.0, 1.0) : 1.0;
                float falloff = uProjColorFalloff[i].w;
                float distN = centerDist / size;
                float atten = 1.0 - clamp((distN + falloff) / (1.0 + falloff), 0.0, 1.0);
                float distAtten = atten * atten * 2.0;
                vec3 projL = normalize(origin - worldPos);
                float projNl = max(dot(n, projL), 0.0);
                float projVis = sampleProjectorShadowPcf(i, worldPos, projNl);
                vec3 projColor = uProjColorFalloff[i].xyz;
                vec3 dlit = projColor * plcol.rgb * plcol.a * edgeFade;
                vec3 projDiffuse = dlit * (3.25 * distAtten * projNl) * (albedoLin / 3.14159265);
                vec4 ambTex = sampleProjectorMap(i, projTc, maxLod);
                ambTex.rgb = srgbToLinear(ambTex.rgb);
                vec2 ambOff = vec2(projU, projV) - vec2(0.5);
                float radial = clamp((0.25 - dot(ambOff, ambOff)) / 0.25, 0.0, 1.0);
                float ambDa = min(ambiance * (1.0 + (projNl * projNl * 0.5 + 0.5)) * distAtten, max(1.0 - projNl, 0.0));
                vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265);
                $subsurfaceAccum
            }
            return total;
        }
    """.trimIndent().prependIndent(indent).trimStart()
}

internal fun spotProjectorPbrHelperSnippet(
    indent: String,
    includeClearcoatSheen: Boolean = false,
    includeSubsurface: Boolean = false,
): String {
    val extraParams = if (includeClearcoatSheen) {
        """,
            vec3 ccN,
            float clearcoat,
            float ccRoughness,
            vec3 sheenColor,
            float sheenRoughness,
            float sheenMax"""
    } else {
        ""
    }
    val directEval = if (includeClearcoatSheen) {
        "evalPbrLightLayered(n, ccN, viewDir, projL, projRadiance, albedoLin, metallic, roughness, F0, clearcoat, ccRoughness, sheenColor, sheenRoughness, sheenMax)"
    } else {
        "evalPbrLightF0(n, viewDir, projL, projRadiance, albedoLin, metallic, roughness, F0)"
    }
    val subsurfaceHoist = if (includeSubsurface) {
        "\n" +
            """
            bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;
            float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);
            float sssPower = max(uSubsurfaceParams.y, 1.0);
            vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));
            """.trimIndent().prependIndent("            ")
    } else {
        ""
    }
    val subsurfaceAccum = if (includeSubsurface) {
        """
                total += (projDirect + projAmb) * projVis;
                if (hasSss) {
                    total += evalSkinSubsurface(
                        n,
                        viewDir,
                        projL,
                        projRadiance,
                        albedoLin,
                        sssColor,
                        sssThickness,
                        sssPower
                    ) * ((1.0 - metallic) * projVis);
                }
        """.trimIndent().prependIndent("                ").trimStart()
    } else {
        "total += (projDirect + projAmb) * projVis;"
    }
    return """
        vec3 evalSpotProjectorsPbr(
            highp vec3 worldPos,
            vec3 n,
            vec3 viewDir,
            vec3 albedoLin,
            float metallic,
            float roughness,
            vec3 F0,
            float ao$extraParams
        ) {
            if (uProjCount <= 0) return vec3(0.0);
            vec3 total = vec3(0.0);$subsurfaceHoist
            for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {
                if (i >= uProjCount) break;
                highp vec3 origin = uProjOriginNear[i].xyz;
                highp float nearPlane = uProjOriginNear[i].w;
                highp vec3 axis = uProjAxisTanHalf[i].xyz;
                highp float tanHalf = uProjAxisTanHalf[i].w;
                highp vec3 rightAxis = uProjRightAspect[i].xyz;
                highp float aspect = uProjRightAspect[i].w;
                highp vec3 upAxis = uProjUpRange[i].xyz;
                highp float projRange = max(uProjUpRange[i].w, 1e-3);
                highp vec3 center = uProjCenterSize[i].xyz;
                highp float size = max(uProjCenterSize[i].w, 1e-3);
                highp float centerDist = length(worldPos - center);
                highp vec3 rel = worldPos - origin;
                highp float projZ = dot(rel, axis);
                if (centerDist >= size || projZ < nearPlane) continue;
                highp float projU = 0.5 + 0.5 * (dot(rel, rightAxis) / max(projZ * tanHalf * aspect, 1e-5));
                highp float projV = 0.5 + 0.5 * (dot(rel, upAxis) / max(projZ * tanHalf, 1e-5));
                if (projU <= 0.0 || projU >= 1.0 || projV <= 0.0 || projV >= 1.0) continue;
                float focus = uProjFocusAmbLodFlip[i].x;
                float ambiance = uProjFocusAmbLodFlip[i].y;
                float maxLod = uProjFocusAmbLodFlip[i].z;
                float flipY = uProjFocusAmbLodFlip[i].w;
                vec2 projTc = vec2(projU, mix(projV, 1.0 - projV, flipY));
                highp float lDist = dot(worldPos - center, axis);
                float diff = clamp((lDist - focus) / projRange, 0.0, 1.0);
                float lod = diff * maxLod;
                vec4 plcol = sampleProjectorMap(i, projTc, lod);
                plcol.rgb = srgbToLinear(plcol.rgb);
                float det = maxLod > 0.0 ? min(lod / (maxLod * 0.5), 1.0) : 1.0;
                float edge = 0.25 * det;
                float dmin = min(0.5 - abs(projU - 0.5), 0.5 - abs(projV - 0.5));
                float edgeFade = edge > 0.0 ? clamp(dmin / edge, 0.0, 1.0) : 1.0;
                float falloff = uProjColorFalloff[i].w;
                float distN = centerDist / size;
                float atten = 1.0 - clamp((distN + falloff) / (1.0 + falloff), 0.0, 1.0);
                float distAtten = atten * atten * 2.0;
                vec3 projL = normalize(origin - worldPos);
                float projNl = max(dot(n, projL), 0.0);
                float projVis = sampleProjectorShadowPcf(i, worldPos, projNl);
                vec3 projColor = uProjColorFalloff[i].xyz;
                vec3 dlit = projColor * plcol.rgb * plcol.a * edgeFade;
                vec3 projRadiance = dlit * (3.25 * distAtten);
                vec3 projDirect = $directEval;
                vec4 ambTex = sampleProjectorMap(i, projTc, maxLod);
                ambTex.rgb = srgbToLinear(ambTex.rgb);
                vec2 ambOff = vec2(projU, projV) - vec2(0.5);
                float radial = clamp((0.25 - dot(ambOff, ambOff)) / 0.25, 0.0, 1.0);
                float ambDa = min(ambiance * (1.0 + (projNl * projNl * 0.5 + 0.5)) * distAtten, max(1.0 - projNl, 0.0));
                vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265) * (1.0 - metallic) * ao;
                $subsurfaceAccum
            }
            return total;
        }
    """.trimIndent().prependIndent(indent).trimStart()
}
