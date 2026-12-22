package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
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
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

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

/** Fixed 512x512 resolution for the OpenGL ES 3.0 primary spotlight projector shadow map. */
internal const val GLES_PROJECTOR_SHADOW_MAP_SIZE: Int = 512

/** Minimum shadow detail required for the ES 3.0 primary spotlight projector shadow pass. */
internal const val GLES_PROJECTOR_SHADOW_MIN_DETAIL: Int = 2

/** Minimum projector origin delta (meters) that forces an immediate projector shadow redraw. */
internal const val GLES_PROJECTOR_SHADOW_ORIGIN_EPSILON_METERS: Float = 0.001f

/** Minimum normalized projector orientation delta (`1 - dot`) that forces an immediate redraw. */
internal const val GLES_PROJECTOR_SHADOW_DIR_EPSILON: Float = 0.0001f

/** Minimum projector frustum parameter delta (`tanHalfFov`, `aspect`, `near`, `far`) forcing redraw. */
internal const val GLES_PROJECTOR_SHADOW_FRUSTUM_EPSILON: Float = 0.0005f

internal fun spotProjectorDeclsSnippet(indent: String): String = GlesShaderCatalog.indentBlock(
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
        uniform highp mat4 uProjShadowViewProj;
        uniform highp vec4 uProjShadowParams;
        uniform highp sampler2D uProjShadowMap;
        """,
    indent,
)

internal fun spotProjectorSamplingHelperSnippet(indent: String): String = GlesShaderCatalog.indentBlock(
    """
        vec4 sampleProjectorMap(int idx, vec2 tc, float lod) {
            if (idx == 0) return textureLod(uProjMap0, tc, lod);
            return textureLod(uProjMap1, tc, lod);
        }

        float sampleProjectorShadowPcf(highp vec3 worldPos, float ndl) {
            if (uProjShadowParams.x < 0.5) return 1.0;
            highp vec4 lightClip = uProjShadowViewProj * vec4(worldPos, 1.0);
            if (lightClip.w <= 1e-5) return 1.0;
            highp vec3 proj = (lightClip.xyz / lightClip.w) * 0.5 + 0.5;
            if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) {
                return 1.0;
            }
            highp float bias = max(uProjShadowParams.z * (1.0 - ndl), uProjShadowParams.z * 0.25);
            highp float t = uProjShadowParams.y;
            float lit = 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, proj.xy + vec2(-0.5 * t, -0.5 * t)).r) ? 1.0 : 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, proj.xy + vec2( 0.5 * t, -0.5 * t)).r) ? 1.0 : 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, proj.xy + vec2(-0.5 * t,  0.5 * t)).r) ? 1.0 : 0.0;
            lit += (proj.z - bias <= texture(uProjShadowMap, proj.xy + vec2( 0.5 * t,  0.5 * t)).r) ? 1.0 : 0.0;
            return mix(1.0, lit * 0.25, uProjShadowParams.w);
        }
        """,
    indent,
)

internal fun spotProjectorDiffuseHelperSnippet(indent: String): String = GlesShaderCatalog.indentBlock(
    """
        vec3 evalSpotProjectorsDiffuse(highp vec3 worldPos, vec3 n, vec3 albedoLin) {
            if (uProjCount <= 0) return vec3(0.0);
            vec3 total = vec3(0.0);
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
                float projShadow = (i == 0 && uProjShadowParams.x > 0.5) ? sampleProjectorShadowPcf(worldPos, projNl) : 1.0;
                vec3 projColor = uProjColorFalloff[i].xyz;
                vec3 dlit = projColor * plcol.rgb * plcol.a * edgeFade;
                vec3 projDiffuse = dlit * (3.25 * distAtten * projNl) * (albedoLin / 3.14159265);
                vec4 ambTex = sampleProjectorMap(i, projTc, maxLod);
                ambTex.rgb = srgbToLinear(ambTex.rgb);
                vec2 ambOff = vec2(projU, projV) - vec2(0.5);
                float radial = clamp((0.25 - dot(ambOff, ambOff)) / 0.25, 0.0, 1.0);
                float ambDa = min(ambiance * (1.0 + (projNl * projNl * 0.5 + 0.5)) * distAtten, max(1.0 - projNl, 0.0));
                vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265);
                total += (projDiffuse + projAmb) * projShadow;
            }
            return total;
        }
        """,
    indent,
)

internal fun spotProjectorPbrHelperSnippet(indent: String): String = GlesShaderCatalog.indentBlock(
    """
        vec3 evalSpotProjectorsPbr(
            highp vec3 worldPos,
            vec3 n,
            vec3 viewDir,
            vec3 albedoLin,
            float metallic,
            float roughness,
            vec3 F0,
            float ao
        ) {
            if (uProjCount <= 0) return vec3(0.0);
            vec3 total = vec3(0.0);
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
                float projShadow = (i == 0 && uProjShadowParams.x > 0.5) ? sampleProjectorShadowPcf(worldPos, projNl) : 1.0;
                vec3 projColor = uProjColorFalloff[i].xyz;
                vec3 dlit = projColor * plcol.rgb * plcol.a * edgeFade;
                vec3 projRadiance = dlit * (3.25 * distAtten);
                vec3 projDirect = evalPbrLightF0(n, viewDir, projL, projRadiance, albedoLin, metallic, roughness, F0);
                vec4 ambTex = sampleProjectorMap(i, projTc, maxLod);
                ambTex.rgb = srgbToLinear(ambTex.rgb);
                vec2 ambOff = vec2(projU, projV) - vec2(0.5);
                float radial = clamp((0.25 - dot(ambOff, ambOff)) / 0.25, 0.0, 1.0);
                float ambDa = min(ambiance * (1.0 + (projNl * projNl * 0.5 + 0.5)) * distAtten, max(1.0 - projNl, 0.0));
                vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265) * (1.0 - metallic) * ao;
                total += (projDirect + projAmb) * projShadow;
            }
            return total;
        }
        """,
    indent,
)

/**
 * Pure-Kotlin gate deciding whether the ES 3.0 primary spotlight projector depth pass should run,
 * matching `ProjectorShadowPass.shouldRenderShadowMap` plus ES 3.0 requirement.
 */
internal fun shouldRenderGlesProjectorShadowMap(
    isEs3: Boolean,
    hasActiveProjector: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    gpuOverloaded: Boolean = false,
): Boolean = isEs3 &&
    hasActiveProjector &&
    !batterySaverEnabled &&
    !gpuOverloaded &&
    shadowDetail >= GLES_PROJECTOR_SHADOW_MIN_DETAIL

/**
 * Pure-Kotlin helper deferring sun shadow shader lookups until [shouldRenderGlesSunShadowMap]
 * returns `true` so disabled shadow passes never consume per-frame compile budget.
 */
internal fun resolveGlesSunShadowPrograms(
    lib: GlesShaderLibrary,
    isEs3: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): GlesSunShadowPrograms {
    if (!shouldRenderGlesSunShadowMap(
            isEs3 = isEs3,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            sunCascadeReduction = sunCascadeReduction,
            gpuOverloaded = gpuOverloaded,
            deviceTier = deviceTier,
        )
    ) {
        return GlesSunShadowPrograms()
    }
    return GlesSunShadowPrograms(
        depth = lib[GlesShaderProgramId.SHADOW_DEPTH],
        riggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED],
        maskedDepth = lib[GlesShaderProgramId.SHADOW_DEPTH_MASKED],
        maskedRiggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED_MASKED],
    )
}

/**
 * Pure-Kotlin helper deferring projector shadow shader lookups until
 * [shouldRenderGlesProjectorShadowMap] returns `true` and reusing [existingSunPrograms] when the
 * directional sun shadow pass already resolved them this frame.
 */
internal fun resolveGlesProjectorShadowPrograms(
    lib: GlesShaderLibrary,
    isEs3: Boolean,
    hasActiveProjector: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    gpuOverloaded: Boolean = false,
    existingSunPrograms: GlesSunShadowPrograms = GlesSunShadowPrograms(),
): GlesSunShadowPrograms {
    if (!shouldRenderGlesProjectorShadowMap(
            isEs3 = isEs3,
            hasActiveProjector = hasActiveProjector,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            gpuOverloaded = gpuOverloaded,
        )
    ) {
        return GlesSunShadowPrograms()
    }
    if (existingSunPrograms.depth != null) {
        return existingSunPrograms
    }
    return GlesSunShadowPrograms(
        depth = lib[GlesShaderProgramId.SHADOW_DEPTH],
        riggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED],
        maskedDepth = lib[GlesShaderProgramId.SHADOW_DEPTH_MASKED],
        maskedRiggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED_MASKED],
    )
}

/**
 * Orchestrates the ES 3.0 primary spotlight projector shadow pass for one frame and packs its
 * uniforms into [projectorUniformBuffers]. Returns `true` when dynamic-motion dirty state should
 * be cleared.
 */
internal fun runGlesProjectorShadowPass(
    env: GlesEnvironmentPasses,
    lib: GlesShaderLibrary,
    isEs3: Boolean,
    activeProjectors: List<GlesActiveProjector>,
    projectorUniformBuffers: GlesProjectorUniformBuffers,
    existingSunPrograms: GlesSunShadowPrograms,
    whiteTextureId: Int,
    elapsedSeconds: Float,
    nowNanos: Long,
    uniformBuffers: GlesUniformBuffers,
    uboReady: Boolean,
    opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    renderTerrain: Boolean,
    sunCascadeReduction: Int,
    gpuOverloaded: Boolean,
    deviceTier: DeviceTier,
    structuralVersion: Long,
    hasDynamicSceneMotion: Boolean,
): Boolean {
    val primaryProjector = activeProjectors.firstOrNull()?.projector
    val projectorShadowPrograms = resolveGlesProjectorShadowPrograms(
        lib = lib,
        isEs3 = isEs3,
        hasActiveProjector = primaryProjector != null,
        shadowDetail = shadowDetail,
        batterySaverEnabled = batterySaverEnabled,
        gpuOverloaded = gpuOverloaded,
        existingSunPrograms = existingSunPrograms,
    )
    env.renderProjectorShadowMap(
        projector = primaryProjector,
        depthProgram = projectorShadowPrograms.depth,
        riggedDepthProgram = projectorShadowPrograms.riggedDepth,
        maskedDepthProgram = projectorShadowPrograms.maskedDepth,
        maskedRiggedDepthProgram = projectorShadowPrograms.maskedRiggedDepth,
        whiteTextureId = whiteTextureId,
        elapsedSeconds = elapsedSeconds,
        nowNanos = nowNanos,
        uniformBuffers = uniformBuffers,
        uboReady = uboReady,
        opaqueItems = opaqueItems,
        shadowDetail = shadowDetail,
        batterySaverEnabled = batterySaverEnabled,
        renderTerrain = renderTerrain,
        sunCascadeReduction = sunCascadeReduction,
        gpuOverloaded = gpuOverloaded,
        deviceTier = deviceTier,
        structuralVersion = structuralVersion,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
    )
    projectorUniformBuffers.packShadow(
        active = env.projectorShadowActiveThisFrame,
        lightViewProj = env.projectorShadowLightViewProjMatrix,
        shadowMapTexId = env.projectorShadowMapTexId,
        shadowMapSize = env.projectorShadowMapSize,
    )
    return env.projectorShadowRedrawnThisFrame || !env.projectorShadowActiveThisFrame
}

/**
 * Pure-Kotlin column-major standard OpenGL ES clip-depth (`[-1, 1]` mapped to `[0, 1]`)
 * perspective light-space matrix (`P * V`) for [projector], matching `ProjectorShadowPass`'s
 * FOV, aspect, near, and far clamping.
 */
internal fun buildGlesProjectorLightSpaceMatrix(
    projector: SpotProjector,
    out: FloatArray = FloatArray(16),
): FloatArray {
    require(out.size >= 16) { "out must have length >= 16, got ${out.size}" }
    val fovYDeg = Math.toDegrees(2.0 * atan(projector.tanHalfFov.toDouble().coerceAtLeast(1e-4)))
        .coerceIn(1.0, 179.0)
    val tanHalf = tan(Math.toRadians(fovYDeg * 0.5))
    val f = 1.0 / tanHalf
    val aspect = projector.aspect.toDouble().coerceIn(0.05, 20.0)
    val near = projector.near.toDouble().coerceAtLeast(1e-3)
    val far = maxOf(projector.far.toDouble(), near + 0.1)

    val a = projector.axis.normalized(1e-6f, Vec3(1f, 0f, 0f))
    val r = a.cross(projector.up).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val u = r.cross(a).normalized(1e-6f, Vec3(0f, 0f, 1f))
    val o = projector.origin

    val sx = f / aspect
    val sy = f
    val invDepth = 1.0 / (far - near)
    val depthA = -(far + near) * invDepth
    val depthB = -(2.0 * far * near) * invDepth
    val negDepthA = -depthA

    val rDotO = r.x.toDouble() * o.x + r.y.toDouble() * o.y + r.z.toDouble() * o.z
    val uDotO = u.x.toDouble() * o.x + u.y.toDouble() * o.y + u.z.toDouble() * o.z
    val aDotO = a.x.toDouble() * o.x + a.y.toDouble() * o.y + a.z.toDouble() * o.z

    out[0] = (sx * r.x).toFloat()
    out[1] = (sy * u.x).toFloat()
    out[2] = (negDepthA * a.x).toFloat()
    out[3] = a.x

    out[4] = (sx * r.y).toFloat()
    out[5] = (sy * u.y).toFloat()
    out[6] = (negDepthA * a.y).toFloat()
    out[7] = a.y

    out[8] = (sx * r.z).toFloat()
    out[9] = (sy * u.z).toFloat()
    out[10] = (negDepthA * a.z).toFloat()
    out[11] = a.z

    out[12] = (-sx * rDotO).toFloat()
    out[13] = (-sy * uDotO).toFloat()
    out[14] = (depthA * aDotO + depthB).toFloat()
    out[15] = (-aDotO).toFloat()
    return out
}

/**
 * Project [worldPos] by column-major standard-GL [lightSpaceMatrix] into `(u, v, depth01, clipW)`.
 */
internal fun projectGlesProjectorWorldPoint(
    lightSpaceMatrix: FloatArray,
    worldPos: Vec3,
): FloatArray {
    val cx = lightSpaceMatrix[0] * worldPos.x +
        lightSpaceMatrix[4] * worldPos.y +
        lightSpaceMatrix[8] * worldPos.z +
        lightSpaceMatrix[12]
    val cy = lightSpaceMatrix[1] * worldPos.x +
        lightSpaceMatrix[5] * worldPos.y +
        lightSpaceMatrix[9] * worldPos.z +
        lightSpaceMatrix[13]
    val cz = lightSpaceMatrix[2] * worldPos.x +
        lightSpaceMatrix[6] * worldPos.y +
        lightSpaceMatrix[10] * worldPos.z +
        lightSpaceMatrix[14]
    val cw = lightSpaceMatrix[3] * worldPos.x +
        lightSpaceMatrix[7] * worldPos.y +
        lightSpaceMatrix[11] * worldPos.z +
        lightSpaceMatrix[15]
    if (cw <= 1e-5f) return floatArrayOf(-1f, -1f, -1f, cw)
    val ndcX = cx / cw
    val ndcY = cy / cw
    val ndcZ = cz / cw
    return floatArrayOf(ndcX * 0.5f + 0.5f, ndcY * 0.5f + 0.5f, ndcZ * 0.5f + 0.5f, cw)
}

/**
 * Pure-Kotlin single-tap mirror of `sampleProjectorShadowPcf` for deterministic unit-test
 * verification (`0f` = occluded, `1f` = lit).
 */
internal fun evaluateGlesProjectorShadowVisibility(
    lightSpaceMatrix: FloatArray,
    worldPos: Vec3,
    surfaceNormal: Vec3,
    projectorOrigin: Vec3,
    sampledDepth: Float,
    baseBias: Float = GLES_PROJECTOR_SHADOW_BIAS,
    strength: Float = GLES_PROJECTOR_SHADOW_STRENGTH,
): Float {
    val proj = projectGlesProjectorWorldPoint(lightSpaceMatrix, worldPos)
    val u = proj[0]
    val v = proj[1]
    val depth01 = proj[2]
    val cw = proj[3]
    if (cw <= 1e-5f || u < 0f || u > 1f || v < 0f || v > 1f || depth01 < 0f || depth01 > 1f) {
        return 1f
    }
    val toLight = (projectorOrigin - worldPos).normalized()
    val ndl = max(surfaceNormal.dot(toLight), 0f)
    val bias = max(baseBias * (1f - ndl), baseBias * 0.25f)
    val lit = if (depth01 - bias <= sampledDepth) 1f else 0f
    return 1f + (lit - 1f) * strength
}

/** Returns `true` when the primary [SpotProjector]'s pose or frustum shifted beyond epsilon. */
internal fun hasGlesProjectorShadowPoseChanged(
    prevOriginX: Float,
    prevOriginY: Float,
    prevOriginZ: Float,
    prevAxisX: Float,
    prevAxisY: Float,
    prevAxisZ: Float,
    prevUpX: Float,
    prevUpY: Float,
    prevUpZ: Float,
    prevTanHalfFov: Float,
    prevAspect: Float,
    prevNear: Float,
    prevFar: Float,
    cur: SpotProjector,
    originEpsilon: Float = GLES_PROJECTOR_SHADOW_ORIGIN_EPSILON_METERS,
    dirEpsilon: Float = GLES_PROJECTOR_SHADOW_DIR_EPSILON,
    frustumEpsilon: Float = GLES_PROJECTOR_SHADOW_FRUSTUM_EPSILON,
): Boolean {
    if (!prevOriginX.isFinite() ||
        !prevOriginY.isFinite() ||
        !prevOriginZ.isFinite() ||
        !prevAxisX.isFinite() ||
        !prevAxisY.isFinite() ||
        !prevAxisZ.isFinite() ||
        !prevUpX.isFinite() ||
        !prevUpY.isFinite() ||
        !prevUpZ.isFinite() ||
        !prevTanHalfFov.isFinite() ||
        !prevAspect.isFinite() ||
        !prevNear.isFinite() ||
        !prevFar.isFinite()
    ) {
        return true
    }
    if (abs(cur.origin.x - prevOriginX) >= originEpsilon ||
        abs(cur.origin.y - prevOriginY) >= originEpsilon ||
        abs(cur.origin.z - prevOriginZ) >= originEpsilon
    ) {
        return true
    }
    val axisDot = (prevAxisX * cur.axis.x + prevAxisY * cur.axis.y + prevAxisZ * cur.axis.z).coerceIn(-1f, 1f)
    if (1f - axisDot >= dirEpsilon) return true
    val upDot = (prevUpX * cur.up.x + prevUpY * cur.up.y + prevUpZ * cur.up.z).coerceIn(-1f, 1f)
    if (1f - upDot >= dirEpsilon) return true
    return abs(cur.tanHalfFov - prevTanHalfFov) >= frustumEpsilon ||
        abs(cur.aspect - prevAspect) >= frustumEpsilon ||
        abs(cur.near - prevNear) >= frustumEpsilon ||
        abs(cur.far - prevFar) >= frustumEpsilon
}

/**
 * Pure-Kotlin redraw policy for the ES 3.0 primary spotlight projector shadow map, mirroring
 * [shouldRedrawGlesSunShadowMap].
 */
internal fun shouldRedrawGlesProjectorShadowMap(
    hasValidCachedShadow: Boolean,
    targetReallocated: Boolean,
    framesSinceLastRedraw: Int,
    projectorChanged: Boolean,
    structuralVersionChanged: Boolean,
    terrainVisibilityChanged: Boolean,
    hasDynamicSceneMotion: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    sunCascadeReduction: Int = 0,
    maxStaleFrames: Int = GLES_SUN_SHADOW_MAX_STALE_FRAMES,
): Boolean {
    if (!hasValidCachedShadow || targetReallocated) return true
    if (projectorChanged || structuralVersionChanged || terrainVisibilityChanged) return true
    if (hasDynamicSceneMotion) {
        val cadence = resolveGlesSunShadowMotionCadence(
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        return framesSinceLastRedraw >= minOf(cadence, maxStaleFrames)
    }
    return framesSinceLastRedraw >= maxStaleFrames
}

/**
 * Pure-Kotlin bounding-sphere frustum test for one [GlesDrawItem] against the primary spotlight
 * projector's [FrustumCuller], padding rigged casters by [GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS].
 */
internal fun <T> isDrawItemInGlesProjectorFrustum(
    item: GlesDrawItem<T>,
    frustumCuller: FrustumCuller,
): Boolean {
    val modelMatrix = item.modelMatrix
    if (modelMatrix.size < 16) return true
    val cx = modelMatrix[12]
    val cy = modelMatrix[13]
    val cz = modelMatrix[14]
    val radius = item.worldBoundingRadius
    if (!cx.isFinite() || !cy.isFinite() || !cz.isFinite() || !radius.isFinite() || radius < 0f) {
        return true
    }
    val effectiveRadius = radius + if (item.isRigged) GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS else 0f
    return frustumCuller.intersectsSphere(cx, cy, cz, effectiveRadius)
}

/** Collect opaque casters intersecting [frustumCuller] into [outCasters] without per-frame allocation. */
internal fun <T> collectGlesProjectorShadowCasters(
    opaqueItems: List<GlesDrawItem<T>>,
    frustumCuller: FrustumCuller,
    outCasters: MutableList<GlesDrawItem<T>>,
): Int {
    outCasters.clear()
    for (i in opaqueItems.indices) {
        val item = opaqueItems[i]
        if (isDrawItemInGlesProjectorFrustum(item, frustumCuller)) {
            val _ = outCasters.add(item)
        }
    }
    return outCasters.size
}

internal data class GlesShadowCasterDrawEndState(
    val cullEnabled: Boolean,
    val boundTex: Int,
)

internal fun drawGlesShadowCasters(
    casters: List<GlesDrawItem<GlesMeshBuffer>>,
    lightViewProj: FloatArray,
    depthProgram: GlesProgram,
    riggedDepthProgram: GlesProgram?,
    maskedDepthProgram: GlesProgram?,
    maskedRiggedDepthProgram: GlesProgram?,
    whiteTextureId: Int,
    elapsedSeconds: Float,
    nowNanos: Long,
    uniformBuffers: GlesUniformBuffers,
    uboReady: Boolean,
    drawState: GlesDrawShadowState,
    uvScratch: FloatArray,
    initialActiveProg: GlesProgram?,
    initialCullEnabled: Boolean,
    initialBoundTex: Int,
): GlesShadowCasterDrawEndState {
    val riggedAvailable = riggedDepthProgram != null
    val maskedStaticAvailable = maskedDepthProgram != null
    val maskedRiggedAvailable = maskedRiggedDepthProgram != null
    var activeProg = initialActiveProg
    var lastBoneMatrices: FloatArray? = null
    var lastBoneCount = -1
    var boundTex = initialBoundTex
    var cullEnabled = initialCullEnabled

    for (i in casters.indices) {
        val item = casters[i]
        val selectedId =
            GlesDrawListPlanner.resolveShadowProgramId(
                item = item,
                riggedAvailable = riggedAvailable,
                maskedStaticAvailable = maskedStaticAvailable,
                maskedRiggedAvailable = maskedRiggedAvailable,
            )
        val prog =
            when (selectedId) {
                GlesShaderProgramId.SHADOW_RIGGED_MASKED -> maskedRiggedDepthProgram ?: riggedDepthProgram ?: depthProgram
                GlesShaderProgramId.SHADOW_RIGGED -> riggedDepthProgram ?: depthProgram
                GlesShaderProgramId.SHADOW_DEPTH_MASKED -> maskedDepthProgram ?: depthProgram
                else -> depthProgram
            }
        val isRigged =
            selectedId == GlesShaderProgramId.SHADOW_RIGGED ||
                selectedId == GlesShaderProgramId.SHADOW_RIGGED_MASKED
        val isMasked =
            selectedId == GlesShaderProgramId.SHADOW_DEPTH_MASKED ||
                selectedId == GlesShaderProgramId.SHADOW_RIGGED_MASKED
        if (prog !== activeProg) {
            prog.use()
            activeProg = prog
            lastBoneMatrices = null
            lastBoneCount = -1
            drawState.reset()
            GLES20.glUniformMatrix4fv(prog.uniform("uLightViewProj"), 1, false, lightViewProj, 0)
            if (isMasked) {
                val texLoc = prog.uniform("uTex")
                if (texLoc >= 0) {
                    GLES20.glUniform1i(texLoc, 0)
                }
            }
        }
        val wantCull = !item.doubleSided
        if (wantCull != cullEnabled) {
            if (wantCull) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
            cullEnabled = wantCull
        }
        if (isRigged) {
            val bones = item.boneMatrices
            if (bones != null && item.boneCount > 0) {
                val count = minOf(item.boneCount, prog.maxBones)
                if (prog.usesBoneUbo && uboReady) {
                    if (bones !== lastBoneMatrices || count != lastBoneCount) {
                        uniformBuffers.uploadBones(bones, count)
                        lastBoneMatrices = bones
                        lastBoneCount = count
                    }
                } else {
                    val bonesLoc = if (prog.uBonesLoc >= 0) prog.uBonesLoc else prog.uniform("uBones")
                    if (drawState.shouldUploadBones(bonesLoc, bones, count)) {
                        GLES20.glUniformMatrix4fv(bonesLoc, count, false, bones, 0)
                    }
                }
            }
        }
        if (isMasked) {
            val texId = if (item.textureGlId != 0) item.textureGlId else whiteTextureId
            if (texId != boundTex) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                boundTex = texId
            }
            val uvTransformLoc = prog.uUvTransformLoc
            val uvRotLoc = prog.uUvRotLoc
            if (item.textureAnim != null) {
                evaluateDrawItemUv(item, elapsedSeconds, uvScratch, nowNanos = nowNanos)
                val repU = uvScratch[DRAW_UV_REPEAT_U]
                val repV = uvScratch[DRAW_UV_REPEAT_V]
                val offU = uvScratch[DRAW_UV_OFFSET_U]
                val offV = uvScratch[DRAW_UV_OFFSET_V]
                if (drawState.shouldUploadUvTransform(uvTransformLoc, repU, repV, offU, offV)) {
                    GLES20.glUniform4f(uvTransformLoc, repU, repV, offU, offV)
                }
                val cosR = uvScratch[DRAW_UV_COS_ROT]
                val sinR = uvScratch[DRAW_UV_SIN_ROT]
                if (drawState.shouldUploadUvRot(uvRotLoc, cosR, sinR)) {
                    GLES20.glUniform2f(uvRotLoc, cosR, sinR)
                }
            } else {
                if (drawState.shouldUploadUvTransform(
                        uvTransformLoc,
                        item.repeatU,
                        item.repeatV,
                        item.offsetU,
                        item.offsetV,
                    )
                ) {
                    GLES20.glUniform4f(uvTransformLoc, item.repeatU, item.repeatV, item.offsetU, item.offsetV)
                }
                if (drawState.shouldUploadUvRot(uvRotLoc, item.cosRot, item.sinRot)) {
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
            if (drawState.shouldUploadKhrXform(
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
            if (drawState.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_BASE, khrRotLoc, khrRot)) {
                if (khrRot != 0f) {
                    GLES20.glUniform2f(khrRotLoc, cos(khrRot), sin(khrRot))
                } else {
                    GLES20.glUniform2f(khrRotLoc, 1f, 0f)
                }
            }
            val texFlipLoc = prog.uTexFlipYLoc
            val texFlip = item.textureGlId != 0 && item.textureFlipY
            if (drawState.shouldUploadTexFlipY(texFlipLoc, texFlip)) {
                GLES20.glUniform1f(texFlipLoc, if (texFlip) 1f else 0f)
            }
            val colorLoc = prog.uColorLoc
            if (drawState.shouldUploadColor(colorLoc, item.colorR, item.colorG, item.colorB, item.colorA)) {
                GLES20.glUniform4f(colorLoc, item.colorR, item.colorG, item.colorB, item.colorA)
            }
            val alphaCutoffLoc = prog.uAlphaCutoffLoc
            if (drawState.shouldUploadAlphaCutoff(alphaCutoffLoc, item.alphaCutoff)) {
                GLES20.glUniform1f(alphaCutoffLoc, item.alphaCutoff)
            }
        }
        val modelLoc = if (prog.uModelLoc >= 0) prog.uModelLoc else prog.uniform("uModel")
        if (modelLoc >= 0) {
            GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
        }
        GlesGeometryBuilder.drawMesh(prog, item.mesh)
    }
    return GlesShadowCasterDrawEndState(cullEnabled = cullEnabled, boundTex = boundTex)
}

/**
 * Lazy 512x512 OpenGL ES 3.0 depth-only shadow pass delegate for the primary active
 * [SpotProjector], extracted from [GlesEnvironmentPasses].
 */
internal class GlesProjectorShadowPass(
    private val isEs3: Boolean,
) {
    private var fbo = 0
    private var depthTex = 0
    private var size = 0
    private val lightViewProj = FloatArray(16)
    private val drawState = GlesDrawShadowState()
    private val depthClear = floatArrayOf(1.0f)
    private var cacheValid = false
    private var lastOriginX = Float.NaN
    private var lastOriginY = Float.NaN
    private var lastOriginZ = Float.NaN
    private var lastAxisX = Float.NaN
    private var lastAxisY = Float.NaN
    private var lastAxisZ = Float.NaN
    private var lastUpX = Float.NaN
    private var lastUpY = Float.NaN
    private var lastUpZ = Float.NaN
    private var lastTanHalfFov = Float.NaN
    private var lastAspect = Float.NaN
    private var lastNear = Float.NaN
    private var lastFar = Float.NaN
    private var lastStructuralVersion = Long.MIN_VALUE
    private var lastRenderTerrain = false
    private var framesSinceLastRedraw = 0
    private val castersScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(128)

    var activeThisFrame: Boolean = false
        private set
    var redrawnThisFrame: Boolean = false
        private set
    val mapTexId: Int get() = depthTex
    val mapSize: Int get() = size
    val lightViewProjMatrix: FloatArray get() = lightViewProj

    fun render(
        projector: SpotProjector?,
        depthProgram: GlesProgram?,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        shadowDetail: Int,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
        drawTerrain: (GlesProgram, FloatArray, FrustumCuller) -> Boolean,
        drawCasters: (
            casters: List<GlesDrawItem<GlesMeshBuffer>>,
            lightViewProj: FloatArray,
            drawState: GlesDrawShadowState,
            initialActiveProg: GlesProgram?,
            initialCullEnabled: Boolean,
            initialBoundTex: Int,
        ) -> GlesShadowCasterDrawEndState,
    ) {
        activeThisFrame = false
        redrawnThisFrame = false
        if (projector == null ||
            !shouldRenderGlesProjectorShadowMap(
                isEs3 = isEs3,
                hasActiveProjector = true,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                gpuOverloaded = gpuOverloaded,
            )
        ) {
            destroyResources()
            return
        }
        if (depthProgram == null) {
            invalidateCache()
            return
        }

        val prevFbo = fbo
        val prevTex = depthTex
        val prevSize = size
        if (!ensureTarget()) {
            invalidateCache()
            return
        }
        val targetReallocated = fbo != prevFbo || depthTex != prevTex || size != prevSize

        val elapsedFrames = framesSinceLastRedraw + 1
        val projectorChanged =
            !cacheValid ||
                hasGlesProjectorShadowPoseChanged(
                    prevOriginX = lastOriginX,
                    prevOriginY = lastOriginY,
                    prevOriginZ = lastOriginZ,
                    prevAxisX = lastAxisX,
                    prevAxisY = lastAxisY,
                    prevAxisZ = lastAxisZ,
                    prevUpX = lastUpX,
                    prevUpY = lastUpY,
                    prevUpZ = lastUpZ,
                    prevTanHalfFov = lastTanHalfFov,
                    prevAspect = lastAspect,
                    prevNear = lastNear,
                    prevFar = lastFar,
                    cur = projector,
                )
        val mustRedraw = shouldRedrawGlesProjectorShadowMap(
            hasValidCachedShadow = cacheValid && fbo != 0 && depthTex != 0,
            targetReallocated = targetReallocated,
            framesSinceLastRedraw = elapsedFrames,
            projectorChanged = projectorChanged,
            structuralVersionChanged = structuralVersion != lastStructuralVersion,
            terrainVisibilityChanged = renderTerrain != lastRenderTerrain,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        if (!mustRedraw) {
            framesSinceLastRedraw = elapsedFrames
            activeThisFrame = true
            return
        }

        val _ = buildGlesProjectorLightSpaceMatrix(projector, lightViewProj)
        val projectorFrustum = FrustumCuller.fromSpotProjector(projector)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, size, size)
        GLES20.glColorMask(false, false, false, false)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES30.glClearBufferfv(GLES30.GL_DEPTH, 0, depthClear, 0)
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glPolygonOffset(2.0f, 4.0f)

        drawState.beginPass()
        var activeProg: GlesProgram? = null
        var boundTex = -1
        var cullEnabled = true
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        if (renderTerrain && drawTerrain(depthProgram, lightViewProj, projectorFrustum)) {
            activeProg = depthProgram
            cullEnabled = false
        }

        val _ = collectGlesProjectorShadowCasters(
            opaqueItems = opaqueItems,
            frustumCuller = projectorFrustum,
            outCasters = castersScratch,
        )
        try {
            val endState = drawCasters(
                castersScratch,
                lightViewProj,
                drawState,
                activeProg,
                cullEnabled,
                boundTex,
            )
            cullEnabled = endState.cullEnabled
            boundTex = endState.boundTex
        } finally {
            castersScratch.clear()
        }

        if (boundTex != -1) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (!cullEnabled) {
            GLES20.glEnable(GLES20.GL_CULL_FACE)
        }
        GLES20.glCullFace(GLES20.GL_BACK)
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glColorMask(true, true, true, true)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

        cacheValid = true
        lastOriginX = projector.origin.x
        lastOriginY = projector.origin.y
        lastOriginZ = projector.origin.z
        lastAxisX = projector.axis.x
        lastAxisY = projector.axis.y
        lastAxisZ = projector.axis.z
        lastUpX = projector.up.x
        lastUpY = projector.up.y
        lastUpZ = projector.up.z
        lastTanHalfFov = projector.tanHalfFov
        lastAspect = projector.aspect
        lastNear = projector.near
        lastFar = projector.far
        lastStructuralVersion = structuralVersion
        lastRenderTerrain = renderTerrain
        framesSinceLastRedraw = 0
        activeThisFrame = true
        redrawnThisFrame = true
    }

    private fun ensureTarget(): Boolean {
        if (!isEs3) return false
        val targetSize = GLES_PROJECTOR_SHADOW_MAP_SIZE
        if (fbo != 0 && depthTex != 0 && size == targetSize) {
            return true
        }
        destroyResources()

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        if (texId == 0) return false
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        val depthAllocated = allocateShadowDepthTextureWithFallback(
            glNoError = GLES20.GL_NO_ERROR,
            getError = GLES20::glGetError,
            allocate24Bit = {
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    0,
                    GLES30.GL_DEPTH_COMPONENT24,
                    targetSize,
                    targetSize,
                    0,
                    GLES20.GL_DEPTH_COMPONENT,
                    GLES20.GL_UNSIGNED_INT,
                    null,
                )
            },
            allocate16Bit = {
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    0,
                    GLES20.GL_DEPTH_COMPONENT16,
                    targetSize,
                    targetSize,
                    0,
                    GLES20.GL_DEPTH_COMPONENT,
                    GLES20.GL_UNSIGNED_SHORT,
                    null,
                )
            },
        )
        if (!depthAllocated) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            return false
        }
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES20.GL_NONE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        val fboIds = IntArray(1)
        GLES20.glGenFramebuffers(1, fboIds, 0)
        val fboId = fboIds[0]
        if (fboId == 0) {
            GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            return false
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_DEPTH_ATTACHMENT,
            GLES20.GL_TEXTURE_2D,
            texId,
            0,
        )
        GLES30.glDrawBuffers(1, intArrayOf(GLES20.GL_NONE), 0)
        GLES30.glReadBuffer(GLES20.GL_NONE)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
            GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            return false
        }
        fbo = fboId
        depthTex = texId
        size = targetSize
        return true
    }

    fun invalidateCache() {
        cacheValid = false
        lastOriginX = Float.NaN
        lastOriginY = Float.NaN
        lastOriginZ = Float.NaN
        lastAxisX = Float.NaN
        lastAxisY = Float.NaN
        lastAxisZ = Float.NaN
        lastUpX = Float.NaN
        lastUpY = Float.NaN
        lastUpZ = Float.NaN
        lastTanHalfFov = Float.NaN
        lastAspect = Float.NaN
        lastNear = Float.NaN
        lastFar = Float.NaN
        lastStructuralVersion = Long.MIN_VALUE
        lastRenderTerrain = false
        framesSinceLastRedraw = 0
        redrawnThisFrame = false
    }

    fun destroyResources() {
        if (fbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            fbo = 0
        }
        if (depthTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(depthTex), 0)
            depthTex = 0
        }
        size = 0
        activeThisFrame = false
        invalidateCache()
    }

    fun handleContextLost() {
        fbo = 0
        depthTex = 0
        size = 0
        activeThisFrame = false
        invalidateCache()
    }
}

/**
 * Bind ES 3.0 lit-program PBR sampler units (`uNormalMap`, `uMetallicRoughnessMap`, `uEmissiveMap`),
 * directional sun shadow map + matrix/parameters (`uShadowMap`, `uLightViewProj`, `uShadowParams`),
 * and active spotlight projector uniforms/textures on consecutive texture units starting at 5.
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
) {
    val normLoc = program.uniform("uNormalMap")
    if (normLoc >= 0) GLES20.glUniform1i(normLoc, 1)
    val mrLoc = program.uniform("uMetallicRoughnessMap")
    if (mrLoc >= 0) GLES20.glUniform1i(mrLoc, 2)
    val emLoc = program.uniform("uEmissiveMap")
    if (emLoc >= 0) GLES20.glUniform1i(emLoc, 3)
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
