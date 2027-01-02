package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.Geometry
import app.linkpoint.viewer.world.LocalBoxProbeBindingLogic
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.resolveEffectiveMrOrSpecTextureId
import app.linkpoint.viewer.world.resolveEffectiveNormalTextureId
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Tracks the subset of drawn OpenGL ES objects that require per-frame dynamic updates
 * (avatars, body attachments, rigged Animesh, and flexible prims) so
 * [GlesWorldRenderer.GlesDynamicGeometryStepper] avoids scanning static world prims on every 60 Hz frame.
 */
internal class GlesDynamicDrawnIndex {
    val animatedDrawnIds = HashSet<Long>()
    val flexDrawnIds = HashSet<Long>()

    fun register(
        o: SimObject,
        d: GlesDrawnObject,
    ) {
        val id = o.localId
        if (o.isAvatar ||
            (d.isBodyAttachment && d.ownerAvatarLocalId != null) ||
            (d.isAnimesh && d.riggedSkin != null)
        ) {
            animatedDrawnIds += id
        } else {
            animatedDrawnIds.remove(id)
        }
        if (d.baseFlexMesh != null && o.flexible != null) {
            flexDrawnIds += id
        } else {
            flexDrawnIds.remove(id)
        }
    }

    fun remove(localId: Long) {
        animatedDrawnIds.remove(localId)
        flexDrawnIds.remove(localId)
    }

    fun clear() {
        animatedDrawnIds.clear()
        flexDrawnIds.clear()
    }
}

/**
 * Returns `null` when every uploaded face is GPU-skinned (all entries `null`), or retains the
 * sparse per-face list containing only non-GPU-skinned [MeshFace]s for per-frame CPU skinning.
 */
internal fun selectGlesCpuSkinningFaces(uploadedCpuFaces: List<MeshFace?>): List<MeshFace?>? = if (uploadedCpuFaces.any { it != null }) uploadedCpuFaces else null

/**
 * Updates bone palettes or CPU-skinned vertices in place for a rigged [GlesDrawnObject].
 *
 * Returns `true` only when a backing `FloatArray` (or `faceBoneScratch` array) reference changed
 * (first allocation or size growth), indicating that cached [GlesDrawItem.boneMatrices] pointers
 * must be rebuilt. Steady-state in-place updates return `false`.
 */
internal fun computeGlesInitialPosedHalfExtents(
    jointBounds: MeshSkinner.JointBounds?,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    flattenBonePalette: (LlMesh.MeshSkin, AvatarPose) -> FloatArray,
    boundsScratch: FloatArray = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
    fallback: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    margin: Float = MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN,
    onPosedBoundsEvaluated: ((cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float) -> Unit)? = null,
): Vec3 {
    if (jointBounds == null) return fallback
    val flat = flattenBonePalette(skin, pose)
    if (!MeshSkinner.evaluatePosedBounds(jointBounds, flat, boundsScratch, margin = margin)) {
        return fallback
    }
    val cx = boundsScratch[0]
    val cy = boundsScratch[1]
    val cz = boundsScratch[2]
    val bx = boundsScratch[3]
    val by = boundsScratch[4]
    val bz = boundsScratch[5]
    val hx = abs(cx) + abs(bx)
    val hy = abs(cy) + abs(by)
    val hz = abs(cz) + abs(bz)
    if (!hx.isFinite() || !hy.isFinite() || !hz.isFinite()) {
        return fallback
    }
    onPosedBoundsEvaluated?.invoke(cx, cy, cz, bx, by, bz)
    return Vec3(hx, hy, hz)
}

internal fun updateGlesPosedBoundsFromPalette(
    d: GlesDrawnObject,
    flatPalette: FloatArray,
    boundsScratch: FloatArray,
    margin: Float = MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN,
    jointBounds: MeshSkinner.JointBounds? = d.jointBounds,
): Boolean {
    val jb = jointBounds ?: return false
    if (!MeshSkinner.evaluatePosedBounds(jb, flatPalette, boundsScratch, margin = margin)) {
        return false
    }
    val cx = boundsScratch[0]
    val cy = boundsScratch[1]
    val cz = boundsScratch[2]
    val bx = boundsScratch[3]
    val by = boundsScratch[4]
    val bz = boundsScratch[5]
    val hx = abs(cx) + abs(bx)
    val hy = abs(cy) + abs(by)
    val hz = abs(cz) + abs(bz)
    if (!hx.isFinite() || !hy.isFinite() || !hz.isFinite()) {
        return false
    }
    if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
        d.localPosedCenter[0] = cx
        d.localPosedCenter[1] = cy
        d.localPosedCenter[2] = cz
        d.hasLocalPosedCenter = true
    }
    if (d.isAnimesh) {
        d.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(cx, cy, cz, bx, by, bz)
    }
    if (abs(d.localHalfExtents.x - hx) <= 1e-4f &&
        abs(d.localHalfExtents.y - hy) <= 1e-4f &&
        abs(d.localHalfExtents.z - hz) <= 1e-4f
    ) {
        return false
    }
    d.localHalfExtents = Vec3(hx, hy, hz)
    d.worldHalfExtents = Vec3(
        maxOf(0.04f, abs(d.appliedScale.x) * hx),
        maxOf(0.04f, abs(d.appliedScale.y) * hy),
        maxOf(0.04f, abs(d.appliedScale.z) * hz),
    )
    return true
}

internal fun computeGlesTextureTargetDimension(
    d: GlesDrawnObject,
    distMeters: Float,
    maxDimension: Int,
    discardBoost: Int,
    isAvatarOrAttachment: Boolean,
): Int {
    val radMeters = d.worldHalfExtents.length().coerceAtLeast(0.5f)
    return J2kHeader.recommendedTargetDimension(
        distanceMeters = distMeters,
        boundingRadiusMeters = radMeters,
        maxDimension = maxDimension,
        discardBoost = discardBoost,
        isAvatarOrAttachment = isAvatarOrAttachment,
    )
}

internal fun updateGlesRiggedPoseInPlace(
    d: GlesDrawnObject,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    rawFaces: List<MeshFace?>?,
    flattenBonePalette: (LlMesh.MeshSkin, AvatarPose, FloatArray?) -> FloatArray,
    updateStaticVertices: (GlesMeshBuffer, MeshFace) -> Unit,
): Boolean = updateGlesRiggedPoseInPlace(
    d = d,
    skin = skin,
    pose = pose,
    rawFaces = rawFaces,
    flattenBonePalette = flattenBonePalette,
    boundsScratch = null,
    updateStaticVertices = updateStaticVertices,
)

internal fun updateGlesRiggedPoseInPlace(
    d: GlesDrawnObject,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    rawFaces: List<MeshFace?>?,
    flattenBonePalette: (LlMesh.MeshSkin, AvatarPose, FloatArray?) -> FloatArray,
    boundsScratch: FloatArray?,
    updateStaticVertices: (GlesMeshBuffer, MeshFace) -> Unit,
    cpuSkinScratch: MeshSkinner.CpuSkinScratch? = null,
    updateStaticVerticesRaw: GlesWorldRenderer.GlesDynamicGeometryStepper.FlexiVertexUploader? = null,
): Boolean {
    fun skinAndUploadCpuFace(buffer: GlesMeshBuffer, rawFace: MeshFace, flatPal: FloatArray) {
        if (cpuSkinScratch != null && updateStaticVerticesRaw != null) {
            val written = MeshSkinner.skinFaceInto(rawFace, skin, pose, flatPal, cpuSkinScratch)
            if (written > 0) {
                updateStaticVerticesRaw.upload(
                    buffer,
                    written,
                    cpuSkinScratch.positions,
                    cpuSkinScratch.normals,
                    rawFace.uvs,
                    cpuSkinScratch.boundsMinMax,
                    rawFace.indices,
                    cpuSkinScratch.tangents,
                    cpuSkinScratch.bitangents,
                )
            }
            return
        }
        val n = rawFace.vertexCount
        val outPos = FloatArray(n * 3)
        val outNrm = FloatArray(n * 3)
        val _ = MeshSkinner.skinFaceInto(rawFace, skin, pose, flatPal, outPos, outNrm, cpuSkinScratch)
        updateStaticVertices(
            buffer,
            MeshFace(
                rawFace.faceIndex,
                outPos,
                outNrm,
                rawFace.uvs,
                rawFace.indices,
                rawFace.skinJoints,
                rawFace.skinWeights,
            ),
        )
    }

    val meshJoints = d.meshActiveJoints
    if (meshJoints != null) {
        val flatPal = flattenBonePalette(skin, pose, d.fullBoneScratch)
        d.fullBoneScratch = flatPal
        if (d.jointBounds != null) {
            val _ = updateGlesPosedBoundsFromPalette(
                d = d,
                flatPalette = flatPal,
                boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
            )
        }
        val prevBoneScratch = d.boneScratch
        val nextBoneScratch = MeshSkinner.flattenCompactedPalette(flatPal, meshJoints, prevBoneScratch)
        d.boneScratch = nextBoneScratch
        return nextBoneScratch !== prevBoneScratch
    }
    val faceJoints = d.faceActiveJoints
    if (faceJoints != null) {
        val prevBoneScratch = d.boneScratch
        val flatPal = flattenBonePalette(skin, pose, prevBoneScratch)
        d.boneScratch = flatPal
        var refChanged = flatPal !== prevBoneScratch
        if (d.jointBounds != null) {
            val _ = updateGlesPosedBoundsFromPalette(
                d = d,
                flatPalette = flatPal,
                boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
            )
        }
        val prevFaceScratch = d.faceBoneScratch
        val scratch =
            prevFaceScratch?.takeIf { it.size == d.faces.size }
                ?: arrayOfNulls<FloatArray?>(d.faces.size).also {
                    d.faceBoneScratch = it
                    refChanged = true
                }
        for (i in d.faces.indices) {
            val active = faceJoints.getOrNull(i)
            if (active != null && d.faces[i].isRigged) {
                val prevFaceArr = scratch[i]
                val nextFaceArr = MeshSkinner.flattenCompactedPalette(flatPal, active, prevFaceArr)
                scratch[i] = nextFaceArr
                if (nextFaceArr !== prevFaceArr) {
                    refChanged = true
                }
            } else if (rawFaces != null) {
                val rawFace =
                    rawFaces.getOrNull(i)?.takeIf { it.faceIndex == d.faces[i].faceIndex }
                        ?: rawFaces.firstOrNull { it != null && it.faceIndex == d.faces[i].faceIndex }
                        ?: rawFaces.getOrNull(i)
                if (rawFace != null) {
                    skinAndUploadCpuFace(d.faces[i], rawFace, flatPal)
                }
            }
        }
        return refChanged
    }
    if (d.isGpuSkinned) {
        val prevBoneScratch = d.boneScratch
        val flatPal = flattenBonePalette(skin, pose, prevBoneScratch)
        d.boneScratch = flatPal
        if (d.jointBounds != null) {
            val _ = updateGlesPosedBoundsFromPalette(
                d = d,
                flatPalette = flatPal,
                boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
            )
        }
        return flatPal !== prevBoneScratch
    }
    if (d.jointBounds == null && rawFaces == null) return false
    val flatPal = flattenBonePalette(skin, pose, d.boneScratch)
    d.boneScratch = flatPal
    if (d.jointBounds != null) {
        val _ = updateGlesPosedBoundsFromPalette(
            d = d,
            flatPalette = flatPal,
            boundsScratch = boundsScratch ?: FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
        )
    }
    if (rawFaces == null) return false
    for (i in d.faces.indices) {
        val rawFace = rawFaces.getOrNull(i) ?: continue
        skinAndUploadCpuFace(d.faces[i], rawFace, flatPal)
    }
    return false
}

/**
 * Resolves live silhouette shader uniforms `[lightweightFlag, pulsePhase, revealWorldZ]` into
 * [outParams] (length >= 3) from [liveSnapshot] while the avatar is `LOADING` or `REVEALING`,
 * falling back to the baked fields on [item] otherwise.
 *
 * Reading live uniforms from [SharedAvatarRevealCoordinator.snapshotFor] decouples per-frame
 * pulse and vertical feet-to-head reveal sweep animation from [RetainedGlesDrawCache] rebuilds.
 */
internal fun <T> resolveLiveGlesSilhouetteUniforms(
    item: GlesDrawItem<T>,
    liveSnapshot: app.linkpoint.viewer.world.shared.AvatarRevealSnapshot,
    outParams: FloatArray,
) {
    if (liveSnapshot.showSilhouette) {
        outParams[0] = if (liveSnapshot.useLightweightFallback) 1f else 0f
        outParams[1] = liveSnapshot.pulsePhase
        outParams[2] = liveSnapshot.revealWorldZ
    } else {
        outParams[0] = if (item.silhouetteLightweight) 1f else 0f
        outParams[1] = item.silhouettePulsePhase
        outParams[2] = item.silhouetteRevealHeight
    }
}

/**
 * Pure-Kotlin helper deciding whether [RetainedGlesDrawCache] should be invalidated before drawing
 * a frame based on whether an incremental texture-binding update encountered a structural change
 * (avatar loading silhouette reveal, fully transparent face hide, or debug highlight transition) or
 * whether new PBR / legacy materials arrived, rather than invalidating on every texture upload.
 */
internal fun shouldInvalidateDrawCacheForTextures(
    textureUpdateRequiresRebuild: Boolean,
    hasPendingDrawTextures: Boolean,
    materialVersion: Long,
    lastMaterialVersion: Long,
    legacyMaterialVersion: Long = 0L,
    lastLegacyMaterialVersion: Long = 0L,
): Boolean = textureUpdateRequiresRebuild ||
    (hasPendingDrawTextures && materialVersion != lastMaterialVersion) ||
    legacyMaterialVersion != lastLegacyMaterialVersion

/**
 * Resolve the OpenGL ES surface render scale factor from [RenderTierPolicy], Battery Saver,
 * thermal throttling, Picture-in-Picture, and the mandatory frame-governor ceiling.
 * Returns native scale on STANDARD/HIGH_END when none of those caps is active.
 */
internal fun resolveGlesSurfaceScale(
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean = false,
    pictureInPictureMode: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    governorMaxScale: Float = 1.0f,
): Float {
    val policy = RenderTierPolicy.forTier(deviceTier)
    val modeCap = when {
        pictureInPictureMode -> WorldRenderOptimization.PIP_MAX_RES_SCALE

        batterySaverEnabled || thermalTier == ThermalHeadroomTier.THROTTLED ->
            WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE

        else -> policy.dynamicResMaxScale
    }
    // The same protective ceiling governs the offscreen ES3 path. Falling back to a
    // fixed buffer must not silently discard that relief when GPU/CPU load is sustained.
    val governorCap = if (governorMaxScale.isFinite()) governorMaxScale.coerceIn(0.50f, 1.0f) else 1.0f
    return minOf(policy.dynamicResMaxScale, modeCap, governorCap)
}

/**
 * Compute scaled pixel dimensions for `SurfaceHolder.setFixedSize` clamped to at least 1x1 px.
 */
internal fun resolveGlesScaledSurfaceSize(
    nativeWidth: Int,
    nativeHeight: Int,
    scale: Float,
): Pair<Int, Int> {
    val clampedScale = scale.coerceIn(0.50f, 1.0f)
    val scaledW = (nativeWidth.coerceAtLeast(1) * clampedScale).roundToInt().coerceAtLeast(1)
    val scaledH = (nativeHeight.coerceAtLeast(1) * clampedScale).roundToInt().coerceAtLeast(1)
    return scaledW to scaledH
}

/**
 * Pure-Kotlin gate deciding whether [GlesWorldRenderer] should allocate an offscreen scaled
 * `sceneFbo` and blit to default framebuffer `0`.
 *
 * [DeviceTier.CONSTRAINED] devices already disallow optional post-processing and scale directly
 * through `SurfaceHolder.setFixedSize`, so bypassing offscreen `sceneFbo` avoids VRAM allocation
 * and per-frame full-screen blits while preserving offscreen scaling on [DeviceTier.STANDARD] and
 * [DeviceTier.HIGH_END].
 */
internal fun shouldUseGlesOffscreenScaledScene(
    isEs3: Boolean,
    fboBroken: Boolean,
    targetScale: Float,
    deviceTier: DeviceTier,
    fixedSurfaceScaled: Boolean,
    allowOptionalPost: Boolean,
): Boolean {
    if (!isEs3 || fboBroken || targetScale >= 0.999f) return false
    if (deviceTier == DeviceTier.CONSTRAINED && fixedSurfaceScaled && !allowOptionalPost) return false
    return true
}

/**
 * Resolve the offscreen `sceneFbo` dimensions for [GlesWorldRenderer].
 *
 * When [wantOffscreenScene] is `false`, or when [fixedSurfaceScaled] is `true` (meaning the
 * `SurfaceHolder` buffer is already scaled via `setFixedSize`), returns
 * `viewportWidth to viewportHeight` so offscreen [targetScale] is never multiplied onto an
 * already downscaled surface.
 */
internal fun resolveGlesOffscreenSceneDimensions(
    viewportWidth: Int,
    viewportHeight: Int,
    targetScale: Float,
    wantOffscreenScene: Boolean,
    fixedSurfaceScaled: Boolean,
): Pair<Int, Int> = if (wantOffscreenScene && !fixedSurfaceScaled) {
    GlesRenderScaleController.scaledDimensions(viewportWidth, viewportHeight, targetScale)
} else {
    viewportWidth to viewportHeight
}

/**
 * Resolve the next [GlesSurfaceScaleAction] for [GlesWorldRenderer] across all device tiers.
 *
 * Healthy OpenGL ES 3.0 devices on [DeviceTier.STANDARD] and [DeviceTier.HIGH_END] scale offscreen
 * in [GlesPostBloomPass] instead of mutating the `SurfaceHolder` buffer size; if fixed-size scaling
 * was previously active (e.g. before upgrading from [DeviceTier.CONSTRAINED] or entering healthy
 * ES 3.0 mode), this resets [surfaceScaleState] and returns [GlesSurfaceScaleAction.RESTORE_NATIVE]
 * once so the caller restores layout sizing via `SurfaceHolder.setSizeFromLayout()`.
 *
 * [DeviceTier.CONSTRAINED] devices always use fixed-size surface scaling even on healthy ES 3.0
 * contexts so the display compositor handles scaling without offscreen `sceneFbo` VRAM or blit
 * overhead.
 */
internal fun resolveGlesWorldSurfaceScaleAction(
    surfaceScaleState: GlesSurfaceScaleState,
    isHealthyEs3Fbo: Boolean,
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean = false,
    pictureInPictureMode: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    governorMaxScale: Float = 1.0f,
): GlesSurfaceScaleAction {
    if (isHealthyEs3Fbo && deviceTier != DeviceTier.CONSTRAINED) {
        if (!surfaceScaleState.fixedSizeApplied) return GlesSurfaceScaleAction.NO_OP
        surfaceScaleState.reset()
        return GlesSurfaceScaleAction.RESTORE_NATIVE
    }
    return surfaceScaleState.resolveAction(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        pictureInPictureMode = pictureInPictureMode,
        thermalTier = thermalTier,
        governorMaxScale = governorMaxScale,
    )
}

/**
 * Pure-Kotlin transform updater backing `GlesWorldRenderer.updateObjectTransform`.
 * Returns early without mutating [d] when `attachmentWorldTransform` returns `null`
 * (e.g. a linkset child arriving before its attachment root), matching Filament's `WorldRenderer`.
 */
internal fun updateGlesObjectTransform(
    d: GlesDrawnObject,
    o: SimObject,
    pos: Vec3,
    rot: Quat,
    ownerAv: SimObject?,
    attachRoot: SimObject?,
    avatarTracker: SharedAvatarPoseCoordinator,
    scene: SceneStore,
    attachmentScratch: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch? = null,
    txScratch: FloatArray? = null,
    nowNanos: Long? = null,
) {
    val px: Float
    val py: Float
    val pz: Float
    val qx: Float
    val qy: Float
    val qz: Float
    val qw: Float
    val sx: Float
    val sy: Float
    val sz: Float
    when {
        o.isAvatar -> {
            px = pos.x
            py = pos.y
            pz = pos.z
            if (d.appliedJellyDoll && !d.isGpuSkinned && d.faces.size == 1) {
                val yawRot = app.linkpoint.viewer.world.StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(rot)
                val hScale = app.linkpoint.viewer.world.StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
                qx = yawRot.x
                qy = yawRot.y
                qz = yawRot.z
                qw = yawRot.w
                sx = hScale
                sy = hScale
                sz = hScale
            } else {
                qx = rot.x
                qy = rot.y
                qz = rot.z
                qw = rot.w
                sx = 1f
                sy = 1f
                sz = 1f
            }
        }

        ownerAv != null && attachRoot != null -> {
            val scratch = attachmentScratch ?: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
            val ok =
                avatarTracker.attachmentWorldTransformInto(
                    avatar = ownerAv,
                    avatarWorldPos = pos,
                    avatarWorldRot = rot,
                    attachRoot = attachRoot,
                    member = o,
                    scene = scene,
                    isRigged = d.isRiggedAttachment,
                    out = scratch,
                    isAnimesh = d.isAnimesh && d.riggedSkin != null,
                    nowNanos = nowNanos ?: scene.currentTimeNanos(),
                )
            if (!ok) return
            px = scratch.px
            py = scratch.py
            pz = scratch.pz
            qx = scratch.qx
            qy = scratch.qy
            qz = scratch.qz
            qw = scratch.qw
            sx = scratch.sx
            sy = scratch.sy
            sz = scratch.sz
        }

        d.isAnimesh -> {
            val rootWt = if (d.animeshRootLocalId != null && d.animeshRootLocalId != o.localId) {
                scene.get(d.animeshRootLocalId)?.let { root ->
                    if (nowNanos != null) {
                        scene.interpolatedWorldTransform(root, nowNanos)
                    } else {
                        scene.worldTransform(root)
                    }
                }
            } else {
                null
            }
            val effectivePos = rootWt?.first ?: pos
            val effectiveRot = rootWt?.second ?: rot
            px = effectivePos.x
            py = effectivePos.y
            pz = effectivePos.z
            qx = effectiveRot.x
            qy = effectiveRot.y
            qz = effectiveRot.z
            qw = effectiveRot.w
            sx = 1f
            sy = 1f
            sz = 1f
        }

        else -> {
            px = pos.x
            py = pos.y
            pz = pos.z
            qx = rot.x
            qy = rot.y
            qz = rot.z
            qw = rot.w
            sx = abs(o.scale.x)
            sy = abs(o.scale.y)
            sz = abs(o.scale.z)
        }
    }
    val matrixOut = txScratch ?: FloatArray(16)
    Geometry.transform(px, py, pz, qx, qy, qz, qw, sx, sy, sz, out = matrixOut)
    if (matrixOut.contentEquals(d.tx)) {
        return
    }
    matrixOut.copyInto(d.tx, destinationOffset = 0, startIndex = 0, endIndex = 16)
    d.appliedAttachmentTransformSignature = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
    d.worldCenterPos = Vec3(px, py, pz)
    d.worldCenterRot = Quat(qx, qy, qz, qw)
    d.appliedScale = Vec3(sx, sy, sz)
    d.worldHalfExtents =
        Vec3(
            maxOf(0.04f, abs(sx) * d.localHalfExtents.x),
            maxOf(0.04f, abs(sy) * d.localHalfExtents.y),
            maxOf(0.04f, abs(sz) * d.localHalfExtents.z),
        )
}

/**
 * Pure-Kotlin GPU/CPU skinning strategy selected for a rigged mesh or [AvatarBodyMesh]
 * under a backend bone budget.
 */
internal sealed class GlesRiggedSkinningPlan {
    /** All faces upload with original joint indices and share one full `boneScratch` palette. */
    data class DirectGpu(
        val faces: List<MeshFace>,
        val boneCount: Int,
    ) : GlesRiggedSkinningPlan()

    /** All faces share one mesh-level compacted palette via [MeshSkinner.compactMeshJoints]. */
    data class MeshCompacted(
        val compacted: MeshSkinner.CompactedRiggedMesh,
    ) : GlesRiggedSkinningPlan()

    /** Per-face compaction via [MeshSkinner.compactFaceJoints] (all-GPU or mixed GPU/CPU). */
    data class PerFaceCompacted(
        val compactedFaces: List<MeshSkinner.CompactedRiggedFace?>,
        val allFacesCompacted: Boolean,
    ) : GlesRiggedSkinningPlan()

    /** CPU vertex skinning via [MeshSkinner.skinFace]. */
    data object CpuOnly : GlesRiggedSkinningPlan()
}

internal fun planGlesRiggedMeshSkinning(
    faces: List<MeshFace>,
    skinJointCount: Int,
    canGpuSkin: Boolean,
    maxBonesSupported: Int,
): GlesRiggedSkinningPlan {
    if (!canGpuSkin || faces.isEmpty() || skinJointCount <= 0 || maxBonesSupported <= 0) {
        return GlesRiggedSkinningPlan.CpuOnly
    }
    val allFacesRigged = faces.all { it.isRigged }
    if (allFacesRigged && skinJointCount <= maxBonesSupported) {
        return GlesRiggedSkinningPlan.DirectGpu(faces = faces, boneCount = skinJointCount)
    }
    if (allFacesRigged) {
        val meshCompacted = MeshSkinner.compactMeshJoints(faces, skinJointCount, maxBonesSupported)
        if (meshCompacted != null) {
            return GlesRiggedSkinningPlan.MeshCompacted(compacted = meshCompacted)
        }
    }
    val compacted =
        faces.map { face ->
            if (face.isRigged) {
                MeshSkinner.compactFaceJoints(face, skinJointCount, maxBonesSupported)
            } else {
                null
            }
        }
    if (compacted.any { it != null }) {
        return GlesRiggedSkinningPlan.PerFaceCompacted(
            compactedFaces = compacted,
            allFacesCompacted = allFacesRigged && compacted.all { it != null },
        )
    }
    return GlesRiggedSkinningPlan.CpuOnly
}

internal fun planGlesAvatarBodySkinning(
    canGpuSkin: Boolean,
    maxBonesSupported: Int,
    faces: List<MeshFace> = AvatarBodyMesh.FACES,
    skinJointCount: Int = AvatarBodyMesh.SKIN.jointNames.size,
): GlesRiggedSkinningPlan {
    if (!canGpuSkin || faces.isEmpty() || skinJointCount <= 0 || maxBonesSupported <= 0) {
        return GlesRiggedSkinningPlan.CpuOnly
    }
    if (skinJointCount <= maxBonesSupported) {
        return GlesRiggedSkinningPlan.DirectGpu(faces = faces, boneCount = skinJointCount)
    }
    val compacted =
        faces.map { face ->
            MeshSkinner.compactFaceJoints(face, skinJointCount, maxBonesSupported)
        }
    return if (compacted.all { it != null }) {
        GlesRiggedSkinningPlan.PerFaceCompacted(
            compactedFaces = compacted,
            allFacesCompacted = true,
        )
    } else {
        GlesRiggedSkinningPlan.CpuOnly
    }
}

/**
 * Pure-Kotlin geometry signature helper for [GlesWorldRenderer] and [GlesHudPass].
 * Keyed by [maxBonesSupported] so rigged VBOs rebuild immediately if deferred `RIGGED_MESH`
 * compilation falls back from ES 3.0 (255 bones) to ES 2.0 (24 bones), while callers that omit
 * [maxBonesSupported] (such as HUD prims) keep a stable default signature.
 * Includes [attachmentPoint] so moving an attachment between slots invalidates cached render state.
 */
fun computeGlesObjectSignature(
    o: SimObject,
    lod: String?,
    ownerKey: Long,
    gpuSkinningEnabled: Boolean = false,
    maxBonesSupported: Int = GlesShaderCatalog.MAX_GPU_BONES_ES3,
    attachmentPoint: Int = 0,
    animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    foliageTerrainKey: Long = 0L,
    isJellyDolled: Boolean = false,
): Int {
    var h = o.pcode.hashCode()
    h = h * 31 + (o.treeSpecies ?: -1)
    h = h * 31 + foliageTerrainKey.hashCode()
    h = h * 31 + (o.sculpt?.hashCode() ?: o.params.hashCode())
    h = h * 31 + (lod?.hashCode() ?: 0)
    h = h * 31 + Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    h = h * 31 + (PlanarUvProjector.cacheKey(o.textures, o.scale)?.hashCode() ?: 0)
    h = h * 31 + ownerKey.hashCode()
    h = h * 31 + attachmentPoint
    h = h * 31 + (if (o.flexible != null) 1 else 0)
    h = h * 31 + (if (o.isAnimesh) 1 else 0)
    h = h * 31 + animeshRootLocalId.hashCode()
    h = h * 31 + (if (gpuSkinningEnabled) 1 else 0)
    h = h * 31 + maxBonesSupported
    if (o.isAvatar && isJellyDolled) {
        h = h * 31 + 1
    }
    return h
}

/**
 * Resolve the effective normal-map texture UUID for a GLES draw item on ES 3.0.
 *
 * Returns `null` on ES 2.0 or for ARC JellyDolls. Otherwise delegates glTF PBR precedence and
 * legacy `RenderMaterials` `NormMap` fallback to [resolveEffectiveNormalTextureId] and resolves
 * Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through [AvatarAppearanceResolver.resolveTexture]
 * when the face belongs to an avatar attachment.
 */
fun resolveGlesNormalTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly) return null
    val rawNormalId = resolveEffectiveNormalTextureId(pbr, legacyMaterial, mediaTextureId)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawNormalId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Resolve the effective metallic-roughness or legacy specular-map texture UUID bound to unit 2
 * (`uMetallicRoughnessMap`) for a GLES draw item on ES 3.0.
 *
 * Returns `null` on ES 2.0 or for ARC JellyDolls. Otherwise enforces strict glTF PBR precedence
 * over legacy `RenderMaterials` `SpecMap` via [resolveEffectiveMrOrSpecTextureId] and resolves
 * Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through [AvatarAppearanceResolver.resolveTexture]
 * when the face belongs to an avatar attachment.
 */
internal fun resolveGlesMrOrSpecTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly) return null
    val rawMrOrSpecId = resolveEffectiveMrOrSpecTextureId(pbr, legacyMaterial, mediaTextureId, hud = false)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawMrOrSpecId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Pure-Kotlin teardown helper for [GlesWorldRenderer] pass 0c (`planarMirrorPass`) when
 * [canRunMirror] is `false`. Releases allocated mirror FBO targets immediately so VRAM is not
 * retained under `BudgetTier.BALANCED` or after teleporting to probe-less regions, and marks the
 * pass skipped when unallocated.
 */
internal fun handleGlesPlanarMirrorDisabled(
    canRunMirror: Boolean,
    hasAllocatedTargets: Boolean,
    releaseTargets: () -> Unit,
    markSkippedThisFrame: () -> Unit,
    resetCullingState: () -> Unit = {},
): Boolean {
    if (canRunMirror) return false
    return if (hasAllocatedTargets) {
        releaseTargets()
        resetCullingState()
        true
    } else {
        markSkippedThisFrame()
        resetCullingState()
        false
    }
}

/**
 * Pure-Kotlin teardown helper for [GlesWorldRenderer] pass 0 (`waterReflectionPass`) when
 * [canRunWaterReflection] is `false`. Releases allocated half-resolution water reflection FBO
 * targets immediately so VRAM is not retained under `BudgetTier.BALANCED` or disabled modes, and
 * marks the pass skipped when unallocated.
 */
internal fun handleGlesWaterPlanarReflectionDisabled(
    canRunWaterReflection: Boolean,
    hasAllocatedTargets: Boolean,
    releaseTargets: () -> Unit,
    markSkippedThisFrame: () -> Unit,
    resetCullingState: () -> Unit = {},
): Boolean {
    if (canRunWaterReflection) return false
    return if (hasAllocatedTargets) {
        releaseTargets()
        resetCullingState()
        true
    } else {
        markSkippedThisFrame()
        resetCullingState()
        false
    }
}

/**
 * Outcome of [runGlesDeviceTierSwitch] coordinating EGL context acquisition around runtime
 * [DeviceTier] transitions in [GlesWorldRenderer.drainPendingDeviceTier].
 */
internal enum class GlesDeviceTierSwitchResult {
    /** GL was not yet initialized; only non-GL tier state was updated. */
    APPLIED_NON_GL_ONLY,

    /** EGL context was made current and both non-GL and GL cleanup completed. */
    APPLIED_WITH_GL,

    /** EGL reported `CONTEXT_LOST`; non-GL tier state was updated and [onContextLost] ran without GL deletes. */
    CONTEXT_LOST,

    /** EGL reported `NOT_READY` or `SURFACE_ERROR`; tier change was re-queued for the next ready frame. */
    DEFERRED,
}

/**
 * Pure-Kotlin coordinator that guards all GPU deletes and evictions during
 * [GlesWorldRenderer.drainPendingDeviceTier] behind a single EGL `makeCurrent` check.
 *
 * - When [glInitialized] is `false`, updates only non-GL state without touching EGL.
 * - On [GlesEglStatus.OK], updates non-GL state and runs [applyGlCleanup] under the current context.
 * - On [GlesEglStatus.CONTEXT_LOST], updates non-GL state so recovery `initGl` picks up the new tier
 *   and delegates to [onContextLost] without issuing GL deletes.
 * - On [GlesEglStatus.NOT_READY] or [GlesEglStatus.SURFACE_ERROR], re-queues [nextTier] via
 *   [requeueTier] without committing tier state or issuing GL deletes so the next ready frame completes.
 */
internal fun runGlesDeviceTierSwitch(
    nextTier: DeviceTier,
    glInitialized: Boolean,
    makeCurrentStatus: () -> GlesEglStatus,
    applyNonGlState: (DeviceTier) -> Unit,
    applyGlCleanup: (DeviceTier) -> Unit,
    onContextLost: () -> Unit,
    requeueTier: (DeviceTier) -> Unit,
): GlesDeviceTierSwitchResult {
    if (!glInitialized) {
        applyNonGlState(nextTier)
        return GlesDeviceTierSwitchResult.APPLIED_NON_GL_ONLY
    }
    return when (makeCurrentStatus()) {
        GlesEglStatus.OK -> {
            applyNonGlState(nextTier)
            applyGlCleanup(nextTier)
            GlesDeviceTierSwitchResult.APPLIED_WITH_GL
        }

        GlesEglStatus.CONTEXT_LOST -> {
            applyNonGlState(nextTier)
            onContextLost()
            GlesDeviceTierSwitchResult.CONTEXT_LOST
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> {
            requeueTier(nextTier)
            GlesDeviceTierSwitchResult.DEFERRED
        }
    }
}

/**
 * Pure-Kotlin coordinator for releasing GLES offscreen FBO targets when
 * [GlesWorldRenderer.drainPendingDeviceTier] downgrades to [DeviceTier.CONSTRAINED].
 *
 * Ensures an EGL context is current before invoking `glDelete*` calls, skips GL deletion safely
 * when no targets are allocated or on `NOT_READY`/`SURFACE_ERROR`, and delegates `CONTEXT_LOST`
 * to [onContextLost].
 */
internal fun runGlesConstrainedTierOffscreenRelease(
    nextTier: DeviceTier,
    glInitialized: Boolean,
    hasAllocatedTargets: Boolean,
    makeCurrentStatus: () -> GlesEglStatus,
    releaseOffscreenTargets: () -> Unit,
    resetLocalProbeBinding: () -> Unit,
    refreshGpuMemoryStats: () -> Unit,
    onContextLost: () -> Unit,
): Boolean {
    if (nextTier != DeviceTier.CONSTRAINED) return false
    resetLocalProbeBinding()
    if (!glInitialized || !hasAllocatedTargets) return false
    return when (makeCurrentStatus()) {
        GlesEglStatus.OK -> {
            releaseOffscreenTargets()
            refreshGpuMemoryStats()
            true
        }

        GlesEglStatus.CONTEXT_LOST -> {
            onContextLost()
            false
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> false
    }
}

/**
 * Pure-Kotlin coordinator for switching [GlesShaderLibrary.shaderProfile] when
 * [GlesWorldRenderer.drainPendingDeviceTier] transitions into or out of [DeviceTier.CONSTRAINED].
 *
 * Ensures an EGL context is current before deleting evicted GL programs, skips safely when the
 * profile is unchanged or the surface is not yet ready (letting the next `renderFrame` complete
 * the switch), and delegates `CONTEXT_LOST` to [onContextLost].
 */
internal fun runGlesShaderProfileSwitch(
    nextTier: DeviceTier,
    currentProfile: GlesShaderProfile?,
    glInitialized: Boolean,
    makeCurrentStatus: () -> GlesEglStatus,
    switchProfile: (DeviceTier) -> Unit,
    onContextLost: () -> Unit,
): Boolean {
    val targetProfile = GlesShaderProfile.forDeviceTier(nextTier)
    if (!glInitialized || currentProfile == null || currentProfile == targetProfile) return false
    return when (makeCurrentStatus()) {
        GlesEglStatus.OK -> {
            switchProfile(nextTier)
            true
        }

        GlesEglStatus.CONTEXT_LOST -> {
            onContextLost()
            false
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> false
    }
}

/**
 * Resolved active GLES local box reflection probe binding for a single frame.
 */
internal data class GlesLocalProbeBindingState(
    val texId: Int = 0,
    val uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms? = null,
)

internal const val GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT: Float = 1e-4f

/**
 * Pure-Kotlin coordinator that advances [crossFade] and resolves the active GLES local box
 * reflection probe binding.
 *
 * When the camera leaves a ready box probe (`hasReadyBoxProbe == false`), preserves the previous
 * live cached cubemap handle and uniforms with the decaying [GlesLocalProbeCrossFade] weight until
 * the fade completes (`<= 1e-4f`) or the cached cubemap is evicted/retired/released.
 */
internal inline fun resolveGlesLocalProbeBinding(
    crossFade: GlesLocalProbeCrossFade,
    dtSeconds: Float,
    readyProbeTex: Int,
    hasReadyBoxProbe: Boolean,
    previousTexId: Int,
    previousUniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    isTextureCached: (Int) -> Boolean,
    buildReadyUniforms: (weight: Float) -> LocalBoxProbeBindingLogic.BoxProbeUniforms,
): GlesLocalProbeBindingState {
    val effectiveHasReadyBoxProbe = hasReadyBoxProbe && readyProbeTex != 0
    val fadeWeight = crossFade.update(effectiveHasReadyBoxProbe, dtSeconds)
    if (effectiveHasReadyBoxProbe && fadeWeight > GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT) {
        return GlesLocalProbeBindingState(
            texId = readyProbeTex,
            uniforms = buildReadyUniforms(fadeWeight),
        )
    }
    if (!effectiveHasReadyBoxProbe &&
        fadeWeight > GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT &&
        previousTexId != 0 &&
        previousUniforms != null &&
        isTextureCached(previousTexId)
    ) {
        return GlesLocalProbeBindingState(
            texId = previousTexId,
            uniforms = previousUniforms.copy(weight = fadeWeight),
        )
    }
    if (!effectiveHasReadyBoxProbe && fadeWeight > GLES_LOCAL_PROBE_MIN_ACTIVE_WEIGHT) {
        crossFade.reset()
    }
    return GlesLocalProbeBindingState()
}

/**
 * Resolves effective GLES world-face fullbright state, matching Filament's
 * [Materials.resolveUnlitFullbright] so `KHR_materials_unlit` glTF faces render unlit
 * even when `FaceAppearance.fullbright` is `false`, while suppressing unlit PBR routing
 * on ARC JellyDolls (`isJelly == true`).
 */
internal fun resolveGlesFaceFullbright(
    appFullbright: Boolean,
    pbr: ResolvedPbr?,
    isJelly: Boolean = false,
): Boolean = Materials.resolveUnlitFullbright(
    hud = false,
    fullbright = appFullbright,
    unlit = !isJelly && pbr?.unlit == true,
) > 0.5f

/**
 * Returns `true` when a captured GLES local reflection probe cubemap is ready to bind for shading.
 * Accepts both oriented-box (`isBox = true`) and sphere/ellipsoid (`isBox = false`) non-mirror
 * probes while rejecting planar mirrors (`isMirror = true`) and missing transforms/textures.
 */
internal fun isGlesLocalProbeReadyToBind(
    readyProbeTex: Int,
    probeParams: ReflectionProbeParams?,
    hasProbeTransform: Boolean,
): Boolean = readyProbeTex != 0 && probeParams != null && !probeParams.isMirror && hasProbeTransform

/**
 * Builds [LocalBoxProbeBindingLogic.BoxProbeUniforms] for a ready GLES non-mirror local reflection
 * probe, propagating `isSphere = !probeParams.isBox` so ES 3.0 shaders select ellipsoid vs box
 * falloff and parallax correction.
 */
internal fun buildGlesLocalProbeUniforms(
    probeParams: ReflectionProbeParams,
    center: Vec3,
    rotation: Quat,
    scale: Vec3,
    cubemapLevels: Int,
    reflectionProbeAmbiance: Double,
    weight: Float,
): LocalBoxProbeBindingLogic.BoxProbeUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
    center = center,
    rotation = rotation,
    halfExtents = Vec3(
        scale.x * 0.5f,
        scale.y * 0.5f,
        scale.z * 0.5f,
    ),
    maxMipLevel = (cubemapLevels - 1).coerceAtLeast(0).toFloat(),
    iblIntensity = LocalBoxProbeBindingLogic.resolveRadianceScale(reflectionProbeAmbiance),
    weight = weight,
    isSphere = !probeParams.isBox,
)
