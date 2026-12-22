package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.NearbyLight
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.projectorLod
import app.linkpoint.core.scene.resolveFilamentLightsInto
import app.linkpoint.core.scene.resolveSpotProjector
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import java.util.UUID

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
internal data class GlesActiveProjector(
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

/**
 * Resolve up to [resolveGlesProjectorBudget] nearest ES 3.0 [SpotProjector]s with resident
 * projection textures from [entries]. Non-resident candidates within budget are returned in
 * [GlesResolvedSpotProjectors.prefetchTextureIds] and excluded from [GlesResolvedSpotProjectors.activeLocalIds]
 * so they remain in the point-light fallback pool without blanking.
 */
internal fun resolveGlesSpotProjectors(
    entries: List<GlesLightSceneEntry>,
    eye: Vec3,
    effectsBudget: ResolvedEffectsBudget,
    isEs3: Boolean,
    resolveTexture: (UUID) -> GlesProjectorTextureHandle?,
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

    val spotEntries = ArrayList<Pair<Float, GlesLightSceneEntry>>()
    for (entry in entries) {
        if (entry.light.radius <= 0.05f || entry.light.intensity <= 0.01f) continue
        val image = entry.lightImage ?: continue
        if (!image.isSpotlight) continue
        val dist = (entry.position - eye).length()
        if (dist <= effectsBudget.maxLightRangeMeters) {
            spotEntries += dist to entry
        }
    }
    spotEntries.sortWith(compareBy<Pair<Float, GlesLightSceneEntry>> { it.first }.thenBy { it.second.localId })

    if (spotEntries.isNotEmpty()) {
        val entryById = HashMap<Long, GlesLightSceneEntry>(spotEntries.size * 2)
        val nearby = ArrayList<NearbyLight>(spotEntries.size)
        for ((dist, entry) in spotEntries) {
            entryById[entry.localId] = entry
            nearby += NearbyLight(
                localId = entry.localId,
                position = entry.position,
                params = entry.light,
                distance = dist,
                rotation = entry.rotation,
                lightImage = entry.lightImage,
            )
        }
        val specs = ArrayList<FilamentLightSpec>(nearby.size)
        resolveFilamentLightsInto(nearby, specs)

        val seenPrefetch = HashSet<UUID>(maxProjectors * 2)
        for (spec in specs) {
            if (activeProjectors.size >= maxProjectors) break
            val texId = spec.projectionTexture ?: continue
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

/** Default slope-scaled depth bias for the ES 3.0 primary spotlight projector shadow map. */
internal const val GLES_PROJECTOR_SHADOW_BIAS: Float = 0.002f

/** Full occlusion strength for the ES 3.0 primary spotlight projector shadow map. */
internal const val GLES_PROJECTOR_SHADOW_STRENGTH: Float = 1.0f

/** Returns the texture unit immediately after `uProjMap1` used for `uProjShadowMap`. */
internal fun resolveGlesProjectorShadowTextureUnit(firstTextureUnit: Int): Int = firstTextureUnit + GlesShaderCatalog.MAX_SPOT_PROJECTORS

/** Reusable scratch arrays for uploading ES 3.0 [SpotProjector] frustum and shadow uniforms without per-frame allocation. */
internal class GlesProjectorUniformBuffers {
    val originNear = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val axisTanHalf = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val rightAspect = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val upRange = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val centerSize = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val colorFalloff = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val focusAmbLodFlip = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 4)
    val shadowViewProj = FloatArray(16)
    val shadowParams = FloatArray(4)
    var shadowMapTexId: Int = 0
        private set
    var shadowActive: Boolean = false
        private set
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
        shadowActive = false
        shadowMapTexId = 0
        shadowViewProj.fill(0f)
        shadowParams.fill(0f)
    }

    fun packShadow(
        active: Boolean,
        lightViewProj: FloatArray?,
        shadowMapTexId: Int,
        shadowMapSize: Int,
        bias: Float = GLES_PROJECTOR_SHADOW_BIAS,
        strength: Float = GLES_PROJECTOR_SHADOW_STRENGTH,
    ) {
        if (!active || lightViewProj == null || lightViewProj.size < 16 || shadowMapTexId == 0 || shadowMapSize <= 0) {
            clearShadow()
            return
        }
        shadowActive = true
        this.shadowMapTexId = shadowMapTexId
        lightViewProj.copyInto(shadowViewProj, destinationOffset = 0, startIndex = 0, endIndex = 16)
        shadowParams[0] = 1f
        shadowParams[1] = 1f / shadowMapSize.toFloat()
        shadowParams[2] = bias
        shadowParams[3] = strength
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
    val prevPrimaryLocalId = activeProjectors.firstOrNull()?.projector?.localId
    val validReplacement = replacementGlId?.takeIf { it != 0 }
    val updatedProjLod = replacementWidth?.takeIf { it > 0 }?.let { projectorLod(it) }
    var changed = false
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
            val _ = activeProjectors.removeAt(i)
        }
    }
    if (changed) {
        buffers.pack(activeProjectors)
        if (activeProjectors.firstOrNull()?.projector?.localId != prevPrimaryLocalId) {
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

/** Upload ES 3.0 spotlight projector frustum/shadow uniforms and bind 2D projection + shadow textures to consecutive units. */
internal fun uploadGlesProjectorUniforms(
    program: GlesProgram,
    projectors: List<GlesActiveProjector>,
    buffers: GlesProjectorUniformBuffers,
    firstTextureUnit: Int,
    whiteTextureId: Int,
    activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
    bindTexture2D: (Int) -> Unit = { glId -> GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glId) },
    uniform1i: (Int, Int) -> Unit = { loc, value -> GLES20.glUniform1i(loc, value) },
    uniform4f: (Int, Float, Float, Float, Float) -> Unit = { loc, x, y, z, w -> GLES20.glUniform4f(loc, x, y, z, w) },
    uniform4fv: (Int, Int, FloatArray) -> Unit = { loc, count, values -> GLES20.glUniform4fv(loc, count, values, 0) },
    uniformMatrix4fv: (Int, FloatArray) -> Unit = { loc, values -> GLES20.glUniformMatrix4fv(loc, 1, false, values, 0) },
    lookupUniform: (String) -> Int = { name -> program.uniform(name) },
) {
    val count = minOf(projectors.size, buffers.activeCount, GlesShaderCatalog.MAX_SPOT_PROJECTORS)
    val countLoc = lookupUniform("uProjCount")
    if (countLoc >= 0) {
        uniform1i(countLoc, count)
    }
    if (count > 0) {
        val originLoc = lookupUniform("uProjOriginNear")
        if (originLoc >= 0) uniform4fv(originLoc, count, buffers.originNear)
        val axisLoc = lookupUniform("uProjAxisTanHalf")
        if (axisLoc >= 0) uniform4fv(axisLoc, count, buffers.axisTanHalf)
        val rightLoc = lookupUniform("uProjRightAspect")
        if (rightLoc >= 0) uniform4fv(rightLoc, count, buffers.rightAspect)
        val upLoc = lookupUniform("uProjUpRange")
        if (upLoc >= 0) uniform4fv(upLoc, count, buffers.upRange)
        val centerLoc = lookupUniform("uProjCenterSize")
        if (centerLoc >= 0) uniform4fv(centerLoc, count, buffers.centerSize)
        val colorLoc = lookupUniform("uProjColorFalloff")
        if (colorLoc >= 0) uniform4fv(colorLoc, count, buffers.colorFalloff)
        val focusLoc = lookupUniform("uProjFocusAmbLodFlip")
        if (focusLoc >= 0) uniform4fv(focusLoc, count, buffers.focusAmbLodFlip)
    }
    for (i in 0 until GlesShaderCatalog.MAX_SPOT_PROJECTORS) {
        val samplerLoc = lookupUniform("uProjMap$i")
        if (samplerLoc >= 0) {
            val unit = firstTextureUnit + i
            activateTextureUnit(unit)
            val glId = if (i < count && projectors[i].textureGlId != 0) projectors[i].textureGlId else whiteTextureId
            bindTexture2D(glId)
            uniform1i(samplerLoc, unit)
        }
    }
    val shadowActive = count > 0 && buffers.shadowActive && buffers.shadowMapTexId != 0
    val shadowViewProjLoc = lookupUniform("uProjShadowViewProj")
    if (shadowViewProjLoc >= 0) {
        uniformMatrix4fv(shadowViewProjLoc, buffers.shadowViewProj)
    }
    val shadowParamsLoc = lookupUniform("uProjShadowParams")
    if (shadowParamsLoc >= 0) {
        uniform4f(
            shadowParamsLoc,
            if (shadowActive) buffers.shadowParams[0] else 0f,
            buffers.shadowParams[1],
            buffers.shadowParams[2],
            buffers.shadowParams[3],
        )
    }
    val shadowMapLoc = lookupUniform("uProjShadowMap")
    if (shadowMapLoc >= 0) {
        val shadowUnit = resolveGlesProjectorShadowTextureUnit(firstTextureUnit)
        activateTextureUnit(shadowUnit)
        bindTexture2D(if (shadowActive) buffers.shadowMapTexId else whiteTextureId)
        uniform1i(shadowMapLoc, shadowUnit)
    }
}
