package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import com.google.android.filament.*
import java.util.UUID
import kotlin.math.abs

internal const val WORLD_AVATAR_SKIN_DISTANCE = 48f
internal const val WORLD_AVATAR_GPU_SKIN_DISTANCE = 96f

/**
 * Extended `engine.flushAndWait` budget used during `WorldRenderer.destroy()` on software OpenGL ES
 * renderers (e.g. SwiftShader on Android emulators, where `postProcessingSupported == false`),
 * where flushing a full scene frame routinely exceeds 1.2s. Kept strictly below Android's 5s ANR
 * threshold so teardown still degrades safely if the driver stalls.
 */
internal const val WORLD_SOFTWARE_DESTROY_FLUSH_TIMEOUT_NS = 4_000_000_000L

internal fun resolveWorldDestroyFlushTimeoutNanos(
    postProcessingSupported: Boolean,
    hardwareTimeoutNanos: Long = WorldRenderer.DESTROY_FLUSH_TIMEOUT_NS,
    softwareTimeoutNanos: Long = WORLD_SOFTWARE_DESTROY_FLUSH_TIMEOUT_NS,
): Long = if (postProcessingSupported) hardwareTimeoutNanos else maxOf(hardwareTimeoutNanos, softwareTimeoutNanos)

/**
 * Resolves the live self avatar in [scene] by [selfId] via [SceneStore.findByFullId], returning
 * `null` if [selfId] is absent or maps to a non-avatar object.
 */
internal fun resolveLiveSelfAvatar(scene: SceneStore, selfId: UUID?): SimObject? = selfId?.let { scene.findByFullId(it)?.takeIf { obj -> obj.isAvatar } }

/**
 * Executes the secondary external-display mirror passes inside `renderer.beginFrame`/`endFrame`,
 * ensuring the opaque ARCore camera background renders before the translucent main 3D view when
 * [arCoreSessionActive] is true.
 */
internal inline fun renderSecondaryExternalFramePasses(
    arCoreSessionActive: Boolean,
    renderArCoreBackground: () -> Unit,
    renderMainView: () -> Unit,
    shouldRenderHuds: Boolean,
    renderHuds: () -> Unit,
) {
    if (arCoreSessionActive) {
        renderArCoreBackground()
    }
    renderMainView()
    if (shouldRenderHuds) {
        renderHuds()
    }
}

internal fun effectiveWorldLodFactor(
    lodFactor: Float,
    lodScaleMultiplier: Float,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Float {
    val tierCapped = if (deviceTier == DeviceTier.CONSTRAINED) {
        minOf(lodFactor, DeviceTierDefaults.CONSTRAINED.lodFactor)
    } else {
        lodFactor
    }
    return (tierCapped * lodScaleMultiplier).coerceAtLeast(0.25f)
}

internal fun avatarReskinMaxDistanceSq(
    isGpuSkinned: Boolean,
    maxSkinD2: Float = WORLD_AVATAR_SKIN_DISTANCE * WORLD_AVATAR_SKIN_DISTANCE,
    maxGpuSkinD2: Float = WORLD_AVATAR_GPU_SKIN_DISTANCE * WORLD_AVATAR_GPU_SKIN_DISTANCE,
): Float = if (isGpuSkinned) maxGpuSkinD2 else maxSkinD2

/**
 * Resolves and composes a Shared Media auto-scale UV transform onto [baseTransform] for a face
 * whose resident media texture has dimensions [residentTextureWidth] x [residentTextureHeight].
 */
internal fun resolveFaceMediaAutoScaleTransform(
    obj: SimObject,
    faceIndex: Int,
    mediaImpl: ObjectMediaPlayback.MediaImplState?,
    residentTextureWidth: Int,
    residentTextureHeight: Int,
    flipV: Boolean = false,
    baseTransform: TextureTransform? = null,
): TextureTransform? {
    val mediaEntry = obj.mediaEntries.getOrNull(faceIndex)
    val autoScale = mediaImpl?.autoScale ?: mediaEntry?.autoScale ?: false
    val widthPx = mediaImpl?.widthPx ?: mediaEntry?.widthPx ?: 0
    val heightPx = mediaImpl?.heightPx ?: mediaEntry?.heightPx ?: 0
    val (scaleU, scaleV) = ObjectMediaPlayback.resolveAutoScaleUvRatios(
        autoScale = autoScale,
        widthPx = widthPx,
        heightPx = heightPx,
        textureWidth = residentTextureWidth,
        textureHeight = residentTextureHeight,
    )
    return ObjectMediaPlayback.composeMediaAutoScaleTransform(
        baseTransform = baseTransform,
        scaleU = scaleU,
        scaleV = scaleV,
        flipV = flipV,
    )
}

internal fun resolveWorldMeshLod(
    distance: Float,
    radius: Float,
    lodFactor: Float,
    preferredLod: String? = null,
    fovDegrees: Float = CameraRig.DEFAULT_FOV_DEGREES,
    maxFovZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
): String = preferredLod ?: MeshLod.selectLodName(
    distance = distance,
    radius = radius,
    lodFactor = lodFactor,
    fovDegrees = fovDegrees,
    maxFovZoomMultiplier = maxFovZoomMultiplier,
)

@Suppress("UNUSED_PARAMETER")
internal fun materialIsolationKeyForFace(o: SimObject, faceIndex: Int, hud: Boolean): Long = if (o.textureAnim?.appliesToFace(faceIndex) == true) o.localId else 0L

internal fun textureAnimSignaturePart(anim: TextureAnimParams?): Int = if (anim?.isEnabled == true) anim.face + 2 else 0

internal fun resolveInitialDrawnBounds(
    minX: Float,
    minY: Float,
    minZ: Float,
    maxX: Float,
    maxY: Float,
    maxZ: Float,
    isGpuSkinnedRigged: Boolean,
    initialPosedBounds: FloatArray?,
): Pair<Vec3, Box> {
    if (isGpuSkinnedRigged && initialPosedBounds != null && initialPosedBounds.size >= MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE) {
        val cx = initialPosedBounds[0]
        val cy = initialPosedBounds[1]
        val cz = initialPosedBounds[2]
        val hx = initialPosedBounds[3]
        val hy = initialPosedBounds[4]
        val hz = initialPosedBounds[5]
        if (cx.isFinite() && cy.isFinite() && cz.isFinite() &&
            hx.isFinite() && hy.isFinite() && hz.isFinite()
        ) {
            val safeHx = hx.coerceIn(MeshSkinner.MIN_POSED_HALF_EXTENT, MeshSkinner.MAX_POSED_HALF_EXTENT)
            val safeHy = hy.coerceIn(MeshSkinner.MIN_POSED_HALF_EXTENT, MeshSkinner.MAX_POSED_HALF_EXTENT)
            val safeHz = hz.coerceIn(MeshSkinner.MIN_POSED_HALF_EXTENT, MeshSkinner.MAX_POSED_HALF_EXTENT)
            return Vec3(safeHx, safeHy, safeHz) to Box(cx, cy, cz, safeHx, safeHy, safeHz)
        }
    }
    val rawHalfExtents = Vec3(
        ((maxX - minX) * 0.5f).coerceAtLeast(0.02f),
        ((maxY - minY) * 0.5f).coerceAtLeast(0.02f),
        ((maxZ - minZ) * 0.5f).coerceAtLeast(0.02f),
    )
    val localBox = Box(
        (minX + maxX) / 2f,
        (minY + maxY) / 2f,
        (minZ + maxZ) / 2f,
        ((maxX - minX) / 2f).coerceAtLeast(1e-3f),
        ((maxY - minY) / 2f).coerceAtLeast(1e-3f),
        ((maxZ - minZ) / 2f).coerceAtLeast(1e-3f),
    )
    return rawHalfExtents to localBox
}

internal fun cullingLocalHalfExtentsFromBox(
    rawLocalHalfExtents: Vec3,
    localBoundingBox: Box,
): Vec3 {
    val ctr = localBoundingBox.center
    val he = localBoundingBox.halfExtent
    return Vec3(
        maxOf(abs(rawLocalHalfExtents.x), abs(ctr[0]) + abs(he[0])),
        maxOf(abs(rawLocalHalfExtents.y), abs(ctr[1]) + abs(he[1])),
        maxOf(abs(rawLocalHalfExtents.z), abs(ctr[2]) + abs(he[2])),
    )
}

/** Resolves static geometry keys for [WorldRenderer.resolveStaticGeometryKey] and [StaticInstancePool]. */
internal fun resolveStaticGeometryKey(
    o: SimObject,
    meshLod: String?,
    heightmap: Heightmap? = null,
): SharedGeometryKey? {
    if (o.isAvatar) return SharedGeometryKey.AvatarJellyDollSilhouette
    val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    if (PCode.isFoliage(o.pcode)) {
        val detailTier = MeshLod.detailFromName(meshLod) ?: 3
        val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
        val terrainKey = if (heightmap != null) FoliageMeshGenerator.terrainConformanceKey(o, heightmap) else 0L
        return SharedGeometryKey.Foliage(o.pcode, species, detailTier, mask, terrainKey)
    }
    val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
    val s = o.sculpt
    return if (s != null) {
        if (s.kind == SculptKind.MESH) {
            val lod = meshLod ?: return null
            SharedGeometryKey.Mesh(s.assetId, lod, mask, planarKey)
        } else {
            SharedGeometryKey.Sculpt(s.assetId, s.type, mask, MeshLod.sculptGridForLodName(meshLod), planarKey)
        }
    } else {
        SharedGeometryKey.Prim(
            o.params,
            mask,
            MeshLod.primDetailForLodName(meshLod),
            planarKey,
        )
    }
}

/**
 * Pure-Kotlin geometry/material cache signature backing [WorldRenderer.signature].
 * Includes [attachmentPoint] so moving an attachment between slots invalidates cached render state.
 */
fun computeWorldObjectSignature(
    o: SimObject,
    meshLod: String? = null,
    ownerKey: Long = 0L,
    attachmentPoint: Int = 0,
    gpuSkinningEnabled: Boolean = false,
    cpuSkinRequired: Boolean = false,
    pbrOverridesHash: Int = 0,
    animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    foliageTerrainKey: Long = 0L,
    isJellyDolled: Boolean = false,
): Int {
    // System avatars keep a stable entity signature across appearance changes; baked textures
    // and BoM hiding update in-place inside refreshTextures without reallocating vertex buffers.
    // JellyDoll state IS included so transitioning between full-detail and silhouette triggers
    // clean renderable replacement.
    if (o.isAvatar) {
        val gpuFlag = if (gpuSkinningEnabled) 1 else 0
        val jellyFlag = if (isJellyDolled) 2 else 0
        return 0x41564154 xor gpuFlag xor jellyFlag
    }
    var h = o.params.hashCode()
    h = h * 31 + o.pcode
    h = h * 31 + (o.treeSpecies ?: -1)
    h = h * 31 + foliageTerrainKey.hashCode()
    h = h * 31 + ownerKey.hashCode()
    h = h * 31 + attachmentPoint
    h = h * 31 + animeshRootLocalId.hashCode()
    h = h * 31 + (o.sculpt?.assetId?.hashCode() ?: 0)
    h = h * 31 + (o.sculpt?.type ?: 0)
    h = h * 31 + Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    h = h * 31 + (PlanarUvProjector.cacheKey(o.textures, o.scale)?.hashCode() ?: 0)
    h = h * 31 + (meshLod?.hashCode() ?: 0)
    val te = o.textures
    if (te != null) {
        h = h * 31 + te.default.hashCode()
        for (f in te.explicitFaces.sorted()) h = h * 31 + f * 7 + te.face(f).hashCode()
    }
    // Per-face PBR overrides (design §6, step 3a): a 0x4175 message bumps the scene
    // version, and the changed override map must rebuild the cached Drawn.
    h = h * 31 + pbrOverridesHash
    // Per-face base material ids (design §6, step 3b): a Full update replaces the
    // object with new ids, so the cached Drawn must rebuild to re-resolve them.
    h = h * 31 + o.materialIds.hashCode()
    // Re-evaluate rigged meshes if GPU skinning is toggled or a face fell back to CPU skinning.
    if (o.sculpt?.kind == SculptKind.MESH) {
        h = h * 31 + if (gpuSkinningEnabled) 1 else 0
        h = h * 31 + if (cpuSkinRequired) 1 else 0
    }
    // Texture animation transitions a prim between shared (0L) and per-object isolated materials.
    h = h * 31 + textureAnimSignaturePart(o.textureAnim)
    return h
}

/**
 * Pure-Kotlin helper returning the current [LegacyMaterialFetcher.completionVersion], or `0L` when
 * legacy material fetching is disabled (null fetcher).
 */
internal fun resolveLegacyMaterialCompletionVersion(
    legacyMaterialFetcher: LegacyMaterialFetcher?,
): Long = legacyMaterialFetcher?.completionVersion ?: 0L

/**
 * Pure-Kotlin helper reporting whether [legacyMaterialFetcher] has queued or in-flight requests.
 */
internal fun hasPendingLegacyMaterials(
    legacyMaterialFetcher: LegacyMaterialFetcher?,
): Boolean = (legacyMaterialFetcher?.pending ?: 0) > 0

/**
 * Returns `true` when [textureId] matches a non-null, non-[FaceAppearance.NULL_ID] viewer-local
 * Shared Media UUID ([SimObject.mediaTextureIds]).
 */
internal fun isSyntheticMediaTextureId(
    textureId: UUID?,
    mediaId: UUID?,
): Boolean {
    val sanitizedMediaId = mediaId?.takeUnless { it == FaceAppearance.NULL_ID } ?: return false
    return textureId == sanitizedMediaId
}

/**
 * Returns the sanitized viewer-local Shared Media UUID from [mediaId] only when [getResidentMedia]
 * finds a resident GPU media frame. When Shared Media is idle, disabled, out of the active WebView
 * pool, or evicted, this returns `null` so `effectiveBaseColorTexture` and `effectiveSlotTexture`
 * fall back to the face's diffuse or PBR texture (matching the official viewer's `switchTexture`
 * behavior).
 */
internal inline fun <T> resolveResidentMediaTextureId(
    mediaId: UUID?,
    getResidentMedia: (UUID) -> T?,
): UUID? {
    val sanitizedMediaId = mediaId?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
    return if (getResidentMedia(sanitizedMediaId) != null) sanitizedMediaId else null
}

/**
 * Resolve a Filament prim face texture slot (base color or PBR emissive).
 *
 * Synthetic Shared Media UUIDs from [SimObject.mediaTextureIds] are looked up via
 * [getResidentMedia] and never call [getTexture] or [enqueuePriority] when no media frame has
 * arrived yet. Ordinary asset UUIDs continue normal [getTexture] and [enqueuePriority] fetching.
 */
internal inline fun <T> resolveFilamentFaceTextureSlot(
    textureId: UUID?,
    mediaId: UUID?,
    getResidentMedia: (UUID) -> T?,
    getTexture: (UUID) -> T?,
    isPreviewMip: (T) -> Boolean,
    enqueuePriority: (UUID) -> Unit,
): T? {
    if (textureId == null) return null
    if (isSyntheticMediaTextureId(textureId, mediaId)) {
        return getResidentMedia(textureId)
    }
    val res = getTexture(textureId)
    if (res == null || isPreviewMip(res)) {
        enqueuePriority(textureId)
    }
    return res
}

/**
 * Compute the desired pending texture UUID to record in a face's `desiredBase`/`desiredEmissive`
 * slot. Synthetic Shared Media UUIDs never stay pending while awaiting their first media frame so
 * [HudSyncGate.hasPendingTextures] does not poll continuously.
 */
internal fun pendingDesiredTextureId(
    textureId: UUID?,
    isMedia: Boolean,
    isPending: Boolean,
): UUID? = if (textureId != null && !isMedia && isPending) textureId else null
