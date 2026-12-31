package app.linkpoint.viewer.world

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.parcel.ParcelOverlayGeometry
import app.linkpoint.core.scene.*
import app.linkpoint.core.tools.RlvaCameraTextureOverride
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_GPU_SKIN_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.MAX_A11Y_SCENE_DISTANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.MAX_VIRTUAL_SCENE_NODES
import app.linkpoint.viewer.world.WorldRenderer.Companion.WHITE_APPEARANCE
import app.linkpoint.viewer.world.shared.AvatarVisibilityFilter
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import app.linkpoint.viewer.world.shared.SharedSceneDiagnostics
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.VirtualAccessibilityTarget
import com.google.android.filament.*
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Resolve the effective Filament spotlight projector gobo texture UUID under active RLVa
 * `@camtextures`. Non-projector lights (`rawProjectionTexture == null`) remain `null` even when
 * `@camtextures:<uuid>` is active so point lights and plain spotlights are never promoted into
 * projectors.
 */
internal fun resolveFilamentSpotProjectorTextureId(
    rawProjectionTexture: UUID?,
    override: RlvaCameraTextureOverride?,
): UUID? {
    val rawTex = rawProjectionTexture ?: return null
    return resolveRlvaSpotProjectorTextureId(rawTex, override)
}

internal class WorldRendererAvatarEffectsDelegate(
    private val host: WorldRenderer,
) {
    /**
     * Select a bounded set (<= [MAX_VIRTUAL_SCENE_NODES]) of nearby frustum-visible avatars and
     * interactive/named/scripted root objects from the already-sorted [candidates] list (<= 1 Hz)
     * so 15,000-object scenes never stall TalkBack exploration on the UI thread.
     */
    fun selectInteractiveTargets(candidates: List<SceneDrawCandidate>): List<VirtualAccessibilityTarget> {
        with(host) {
            val prioritized = ArrayList<VirtualAccessibilityTarget>(MAX_VIRTUAL_SCENE_NODES)
            val fallbackPrims = ArrayList<VirtualAccessibilityTarget>(MAX_VIRTUAL_SCENE_NODES)
            val self = ownLocalId

            val a11yStrings = app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings.fromContext(context)
            for (c in candidates) {
                val o = c.obj
                if (o.localId == self) continue
                if (c.ownerAvatar != null || c.attachRoot != null) continue
                if (!o.isAvatar && o.parentId != 0L) continue
                if (c.distSq > MAX_A11Y_SCENE_DISTANCE * MAX_A11Y_SCENE_DISTANCE) break

                val (target, isPrioritized) = SharedSceneDiagnostics.resolveVirtualAccessibilityTarget(
                    session = session,
                    obj = o,
                    worldPos = c.pos,
                    worldRot = c.rot,
                    distMeters = sqrt(c.distSq),
                    strings = a11yStrings,
                )
                if (isPrioritized) {
                    prioritized += target
                } else if (fallbackPrims.size < MAX_VIRTUAL_SCENE_NODES) {
                    fallbackPrims += target
                }
                if (prioritized.size >= MAX_VIRTUAL_SCENE_NODES) break
            }

            if (prioritized.size < MAX_VIRTUAL_SCENE_NODES && fallbackPrims.isNotEmpty()) {
                for (fb in fallbackPrims) {
                    prioritized += fb
                    if (prioritized.size >= MAX_VIRTUAL_SCENE_NODES) break
                }
            }
            return prioritized
        }
    }

    fun interactiveTargetsChanged(
        previous: List<VirtualAccessibilityTarget>,
        next: List<VirtualAccessibilityTarget>,
    ): Boolean {
        with(host) {
            if (previous.size != next.size) return true
            for (i in previous.indices) {
                val a = previous[i]
                val b = next[i]
                if (a.obj.localId != b.obj.localId || a.label != b.label || a.roleDescription != b.roleDescription) return true
                if (abs(a.worldPos.x - b.worldPos.x) > 0.05f ||
                    abs(a.worldPos.y - b.worldPos.y) > 0.05f ||
                    abs(a.worldPos.z - b.worldPos.z) > 0.05f
                ) {
                    return true
                }
            }
            return false
        }
    }

    fun buildVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> {
        with(host) {
            if (destroyed || viewWidth <= 0 || viewHeight <= 0) return emptyList()
            val isStereo = isEffectiveStereoPreviewActive(viewWidth)
            val hudNodes = if (isStereo) emptyList() else hudRenderer.virtualNodes(viewWidth, viewHeight)
            val targets = nearbyInteractiveTargets
            if (targets.isEmpty()) return hudNodes

            val stereoEyes = if (isStereo) {
                lastStereoEyes ?: cameraRig.resolveStereoEyes(
                    Vec3(targetX, targetY, targetZ),
                    headTrackingPaused = stereoHeadTrackingPaused,
                )
            } else {
                null
            }
            val vpWidth = if (isStereo) (viewWidth / 2).coerceAtLeast(1) else viewWidth
            val pose = stereoEyes?.first ?: lastCameraPose
            val sceneNodes = SharedSceneDiagnostics.buildVirtualAccessibilityNodes(
                session = session,
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = CAMERA_NEAR,
                farPlane = CAMERA_FAR,
                selfLocalId = ownLocalId,
                width = viewWidth,
                height = viewHeight,
                maxNodes = MAX_VIRTUAL_SCENE_NODES,
                viewportOffsetX = 0,
                viewportWidth = vpWidth,
                maxDistanceMeters = MAX_A11Y_SCENE_DISTANCE,
                preselectedTargets = targets,
                strings = app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings.fromContext(context),
            )

            if (hudNodes.isEmpty()) return sceneNodes
            val combined = ArrayList<VirtualWorldNode>(hudNodes.size + sceneNodes.size)
            combined.addAll(hudNodes)
            combined.addAll(sceneNodes)
            return combined
        }
    }

    fun handleVirtualNodeClick(node: VirtualWorldNode, viewWidth: Int, viewHeight: Int): Boolean {
        with(host) {
            if (destroyed) return false
            if (node.isHudPrim) {
                return hudRenderer.activateVirtualPrim(node.localId, node.centerXPx, node.centerYPx, viewWidth, viewHeight)
            }
            if (diagnosticPickMode) {
                val sv = attachedSurface ?: return false
                return dispatchViewportTap(sv, node.centerXPx, node.centerYPx)
            }
            val obj = session.scene.get(node.localId) ?: return false
            val wt = session.scene.worldTransform(obj) ?: return false
            val eye = (if (isEffectiveStereoPreviewActive(viewWidth)) lastStereoEyes?.first else null)?.eye ?: lastCameraPose.eye
            val dx = wt.first.x - eye.x
            val dy = wt.first.y - eye.y
            val dz = wt.first.z - eye.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            val picked = pickAtScreen(node.centerXPx, node.centerYPx, viewWidth, viewHeight)
                ?.takeIf { it.obj.localId == obj.localId }
                ?: WorldPicker.defaultTouchHit(obj, wt.first, dist)
            onWorldPick?.invoke(picked)
            return true
        }
    }

    /** True when [decoded] can run on Filament's hardware GPU skinning path. */
    private fun canUseGpuSkinning(
        o: SimObject,
        decoded: LlMesh.Decoded,
        ownerAvatar: SimObject?,
        boneCountOverride: Int? = null,
    ): Boolean {
        with(host) {
            val boneCount = boneCountOverride ?: decoded.skin?.jointNames?.size ?: 0
            val allFacesRigged = decoded.faces.isNotEmpty() && decoded.faces.all { it.isRigged }
            val ownerAppearance = ownerAvatar?.let { session.scene.avatarAppearance(it.fullId) }
            val ownerBomOverride: ((Int) -> UUID?)? = if (ownerAvatar != null && ownerAvatar.fullId == session.selfId) {
                session.localTextures::resolveBomOverride
            } else {
                null
            }
            var anyFaceRequiresCpu = false
            for (face in decoded.faces) {
                val app = o.textures?.face(face.faceIndex) ?: WHITE_APPEARANCE
                val pbr = resolvePbr(o, face.faceIndex)
                val legacyMat = resolveLegacyMaterial(o, face.faceIndex, app)
                val faceTexId = if (app.hasTexture) app.textureId else null
                val mediaId = o.mediaTextureIds.getOrNull(face.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                val rawTexId = effectiveBaseColorTexture(pbr, faceTexId, mediaId)
                val resolved = AvatarAppearanceResolver.resolveFaceTexture(
                    id = rawTexId,
                    hasOwnerAvatar = ownerAvatar != null,
                    state = ownerAppearance,
                    avatarObjectTextures = ownerAvatar?.textures,
                    localBomOverride = ownerBomOverride,
                )
                val resident = resolved.textureId?.let { gpuTextures.peekAnyResident(it) }
                val effectiveAlpha = if (pbr != null) {
                    (app.color[3] * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
                } else {
                    app.color[3]
                }
                if (WorldRenderOptimization.faceRequiresCpuSkinning(
                        fullbright = app.fullbright,
                        alpha = effectiveAlpha,
                        isInvisible = resolved.isInvisible,
                        isBom = resolved.isBom,
                        textureHasAlpha = resident?.hasAlpha == true,
                        textureFullyTransparent = resident?.isFullyTransparent == true,
                        alphaMode = pbr?.alphaMode,
                        glow = app.glow,
                        hasMaskedSkinnedShader = true,
                        hasUnlitSkinnedShader = true,
                        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                        legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                        pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                        hasBlendSkinnedShader = true,
                        allowLitBlend = isLitBlendAllowed(),
                        isUnlit = pbr?.unlit == true,
                    )
                ) {
                    anyFaceRequiresCpu = true
                    break
                }
            }
            return WorldRenderOptimization.canUseOpaqueGpuSkinning(
                gpuSkinningEnabled = gpuSkinningEnabled,
                gpuSkinningSupported = gpuSkinningSupported,
                materialReady = true,
                cpuSkinRequired = o.localId in cpuSkinRequiredIds,
                boneCount = boneCount,
                allFacesRigged = allFacesRigged,
                anyFaceRequiresCpu = anyFaceRequiresCpu,
            )
        }
    }

    /** Push `alt_inverse_bind_matrix` joint position overrides and `pelvis_offset` shifts from drawn rigged meshes into [avatarRenderer]. */
    fun syncAvatarJointOverrides() {
        with(host) {
            val avatarSkins = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
            val animeshSkins = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
            for (localId in animatedDrawnIds) {
                val d = drawn[localId] ?: continue
                val skin = d.riggedSkin ?: continue
                if (!skin.hasSkeletonOverrides) continue
                val candidate = SharedAvatarPoseCoordinator.createRiggedSkinCandidate(session.scene, localId, skin)
                if (d.isAnimesh) {
                    animeshSkins.getOrPut(d.animeshRootLocalId ?: localId) { ArrayList() }.add(candidate)
                } else if (d.isRiggedAttachment && d.ownerAvatarLocalId != null) {
                    avatarSkins.getOrPut(d.ownerAvatarLocalId) { ArrayList() }.add(candidate)
                }
            }
            val sortedAvatarSkins = SharedAvatarPoseCoordinator.sortRiggedSkins(avatarSkins)
            val sortedAnimeshSkins = SharedAvatarPoseCoordinator.sortRiggedSkins(animeshSkins)
            avatarRenderer.updateJointOverrides(sortedAvatarSkins, sortedAnimeshSkins)
        }
    }

    /**
     * Advance avatar & Animesh skeletal animations, re-skin nearby avatars & rigged mesh
     * attachments in place, and keep all rigid attachment bones synchronized every frame.
     */
    fun updateAvatarsEveryFrame(dt: Float, now: Long, posesAlreadyUpdated: Boolean = false) {
        with(host) {
            val avatars = session.scene.avatars()
            val animesh = session.scene.animeshObjects()
            if (avatars.isEmpty() && animesh.isEmpty() && animatedDrawnIds.isEmpty()) return
            val avatarQuality = resolveAvatarQualityPolicy()
            val isolatedLocalId = renderDebugFilter.isolatedLocalId
            val worldDrawDist = effectiveDrawDistanceMeters()
            val avatarSkinDrawCeiling = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
                effectiveWorldDrawDistanceMeters = worldDrawDist,
                effectiveAvatarDrawDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
            )
            val worldSkinDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
                deviceTier = deviceTier,
                budgetTier = currentBudget.tier,
                batterySaverEnabled = effectiveBatterySaver,
                drawDistanceMeters = worldDrawDist,
                baseCpuDistanceMeters = AVATAR_SKIN_DISTANCE,
                baseGpuDistanceMeters = AVATAR_GPU_SKIN_DISTANCE,
            )
            val avatarSkinDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
                deviceTier = deviceTier,
                budgetTier = currentBudget.tier,
                batterySaverEnabled = effectiveBatterySaver,
                drawDistanceMeters = avatarSkinDrawCeiling,
                baseCpuDistanceMeters = AVATAR_SKIN_DISTANCE,
                baseGpuDistanceMeters = AVATAR_GPU_SKIN_DISTANCE,
            ).clampedToMaxDistance(avatarQuality.effectiveAvatarDrawDistanceMeters)
            if (!posesAlreadyUpdated) {
                val effectiveMaxArc = effectiveMaxAvatarComplexity()
                lastEffectiveMaxAvatarComplexity = effectiveMaxArc
                val crowdBudget = SharedCrowdBudgetPolicy.resolve(
                    tierPolicy = RenderTierPolicy.forTier(deviceTier),
                    budget = currentBudget,
                    userMaxNonImpostorAvatars = maxNonImpostorAvatars,
                )
                avatarRenderer.updatePoses(
                    scene = session.scene,
                    dt = dt,
                    nowNanos = now,
                    ownAvatarId = session.selfId,
                    cameraPos = activeFrameCubemapToken.pose?.eye ?: Vec3(camPos[0], camPos[1], camPos[2]),
                    readyAttachmentIds = drawn.keys,
                    readyAttachmentsVersion = readyAttachmentsVersion,
                    materialVersion = materialFetcher.completionVersion,
                    baseColorResolver = ::resolveBaseColorNoFetch,
                    pbrFaceVisibleResolver = ::isPbrFaceVisibleNoFetch,
                    triangleLookup = attachmentTriangleLookup,
                    meshDecodeVersion = meshes.decodeCompletionVersion,
                    frustumCuller = frustumCuller,
                    batterySaverEnabled = effectiveBatterySaver,
                    governorTier = currentBudget.tier,
                    maxSkinDistanceMeters = maxOf(
                        worldSkinDistances.activeDistanceMeters(effectiveGpuSkinningEnabled),
                        avatarSkinDistances.activeDistanceMeters(effectiveGpuSkinningEnabled),
                    ),
                    nameLookup = attachmentNameLookup,
                    effectiveMaxAvatarComplexity = effectiveMaxArc,
                    faceCountLookup = attachmentFaceCountLookup,
                    isRiggedLookup = attachmentIsRiggedLookup,
                    maxNonImpostorAvatars = crowdBudget.maxNonImpostorAvatars,
                    maxActiveWorldAnimesh = crowdBudget.maxActiveWorldAnimesh,
                    exemptMaxAvatarComplexity = crowdBudget.exemptMaxAvatarComplexity,
                    maxMorphedRemoteAvatars = crowdBudget.maxMorphedRemoteAvatars,
                    avatarMorphMaxDistanceMeters = crowdBudget.avatarMorphMaxDistanceMeters,
                    gpuMorphTargetsSupported = effectiveGpuSkinningEnabled,
                    animeshCullRadiusLookup = refreshAnimeshCullRadii(),
                    deviceTier = deviceTier,
                    secondaryVisibility = secondaryPassVisibility,
                    maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
                    isolatedLocalId = isolatedLocalId,
                    avatarVisibilityFilter = AvatarVisibilityFilter(
                        renderFriendsOnly = renderDebugFilter.renderFriendsOnly,
                        friendAvatarIds = friendAvatarIds,
                        maxAvatarDistanceMeters = avatarQuality.effectiveAvatarDrawDistanceMeters,
                        isolatedLocalId = isolatedLocalId,
                        selfLocalId = ownLocalId,
                        ownAvatarId = session.selfId,
                    ),
                )
            }
            ownerTransformCache.beginFrame()
            val worldMaxSkinD2 = worldSkinDistances.cpuDistanceSq
            val worldMaxGpuSkinD2 = worldSkinDistances.gpuDistanceSq
            val avatarMaxSkinD2 = avatarSkinDistances.cpuDistanceSq
            val avatarMaxGpuSkinD2 = avatarSkinDistances.gpuDistanceSq
            if (animatedDrawnIds.isEmpty()) return
            avatarRenderer.beginSkinningFrame()
            try {
                batchScope.withLocalTransformTransaction {
                    for (localId in animatedDrawnIds) {
                        val d = drawn[localId] ?: continue
                        if (d.isAnimesh && d.riggedSkin != null) {
                            val o = session.scene.get(localId) ?: continue
                            val animeshRootId = d.animeshRootLocalId ?: localId
                            if (d.ownerAvatarLocalId != null) {
                                val attachRoot = session.scene.attachmentRoot(o) ?: continue
                                val ownerEntry = avatarRenderer.resolveOwnerTransform(
                                    ownerTransformCache,
                                    d.ownerAvatarLocalId,
                                    session.scene,
                                    now,
                                ) ?: continue
                                val owner = ownerEntry.avatar ?: continue
                                val attachSig = SharedAvatarPoseCoordinator.attachmentTransformSignature(
                                    avatar = owner,
                                    avatarWorldPos = ownerEntry.worldPos,
                                    avatarWorldRot = ownerEntry.worldRot,
                                    ownerPoseRevision = ownerEntry.poseRevision,
                                    attachRoot = attachRoot,
                                    member = o,
                                    scene = session.scene,
                                    isRigged = false,
                                    isAnimesh = true,
                                    nowNanos = now,
                                )
                                if (attachSig == SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE ||
                                    d.appliedAttachmentTransformSignature != attachSig
                                ) {
                                    if (!avatarRenderer.attachmentWorldTransformInto(
                                            avatar = owner,
                                            avatarWorldPos = ownerEntry.worldPos,
                                            avatarWorldRot = ownerEntry.worldRot,
                                            attachRoot = attachRoot,
                                            member = o,
                                            scene = session.scene,
                                            isRigged = false,
                                            out = attachmentTransformScratch,
                                            isAnimesh = true,
                                            nowNanos = now,
                                        )
                                    ) {
                                        continue
                                    }
                                    applyTransformAndMarkProjectorShadow(
                                        d,
                                        attachmentTransformScratch.px,
                                        attachmentTransformScratch.py,
                                        attachmentTransformScratch.pz,
                                        attachmentTransformScratch.qx,
                                        attachmentTransformScratch.qy,
                                        attachmentTransformScratch.qz,
                                        attachmentTransformScratch.qw,
                                        attachmentTransformScratch.sx,
                                        attachmentTransformScratch.sy,
                                        attachmentTransformScratch.sz,
                                        isAvatar = true,
                                        isAvatarOrAnimeshBounds = true,
                                    )
                                    if (attachSig != SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
                                        d.appliedAttachmentTransformSignature = attachSig
                                    }
                                }
                                val prevPoseRev = d.appliedPoseRevision
                                val isSelfOwner = d.ownerAvatarLocalId == ownLocalId
                                val isDistanceExempt = isSelfOwner ||
                                    (isolatedLocalId != null && (d.ownerAvatarLocalId == isolatedLocalId || localId == isolatedLocalId))
                                reskinRiggedIfWithinDistance(
                                    ownerLocalId = animeshRootId,
                                    isAnimesh = true,
                                    worldPos = d.worldCenterPos,
                                    d = d,
                                    maxSkinD2 = if (isDistanceExempt) worldMaxSkinD2 else avatarMaxSkinD2,
                                    maxGpuSkinD2 = if (isDistanceExempt) worldMaxGpuSkinD2 else avatarMaxGpuSkinD2,
                                    cullRadius = drawnBoundRadius(d, isAvatarOrAnimesh = true).coerceAtLeast(1.0f),
                                    isSelf = isSelfOwner,
                                )
                                if (d.appliedPoseRevision != prevPoseRev) {
                                    markProjectorShadowDirtyIfInFrustum(
                                        d.worldCenterPos.x,
                                        d.worldCenterPos.y,
                                        d.worldCenterPos.z,
                                        drawnBoundRadius(d, isAvatarOrAnimesh = true),
                                        isAvatar = true,
                                    )
                                }
                            } else {
                                val poseRoot = session.scene.get(animeshRootId) ?: o
                                val wt = session.scene.interpolatedWorldTransform(poseRoot, now) ?: continue
                                val prevPoseRev = d.appliedPoseRevision
                                reskinRiggedIfWithinDistance(
                                    ownerLocalId = animeshRootId,
                                    isAnimesh = true,
                                    worldPos = wt.first,
                                    d = d,
                                    maxSkinD2 = worldMaxSkinD2,
                                    maxGpuSkinD2 = worldMaxGpuSkinD2,
                                    cullRadius = drawnBoundRadius(d, isAvatarOrAnimesh = true).coerceAtLeast(1.0f),
                                )
                                if (d.appliedPoseRevision != prevPoseRev) {
                                    markProjectorShadowDirtyIfInFrustum(
                                        wt.first.x,
                                        wt.first.y,
                                        wt.first.z,
                                        drawnBoundRadius(d, isAvatarOrAnimesh = true),
                                        isAvatar = true,
                                    )
                                }
                                if (animeshRootId != localId) {
                                    applyTransformAndMarkProjectorShadow(
                                        d,
                                        wt.first.x,
                                        wt.first.y,
                                        wt.first.z,
                                        wt.second.x,
                                        wt.second.y,
                                        wt.second.z,
                                        wt.second.w,
                                        1f,
                                        1f,
                                        1f,
                                        isAvatar = true,
                                        isAvatarOrAnimeshBounds = true,
                                    )
                                }
                            }
                            continue
                        }
                        val ownerId = d.ownerAvatarLocalId ?: continue
                        val o = session.scene.get(localId) ?: continue
                        if (o.isAvatar) {
                            val ownerEntry = avatarRenderer.resolveOwnerTransform(
                                ownerTransformCache,
                                o.localId,
                                session.scene,
                                now,
                            ) ?: continue
                            val avPos = ownerEntry.worldPos
                            val avRot = ownerEntry.worldRot
                            val dx = avPos.x - camPos[0]
                            val dy = avPos.y - camPos[1]
                            val dz = avPos.z - camPos[2]
                            val prevPoseRev = d.appliedPoseRevision
                            val isSelfAvatar = o.localId == ownLocalId
                            val isDistanceExempt = isSelfAvatar || (isolatedLocalId != null && o.localId == isolatedLocalId)
                            val limitD2 = avatarReskinMaxDistanceSq(
                                isGpuSkinned = d.isGpuSkinned,
                                maxSkinD2 = if (isDistanceExempt) worldMaxSkinD2 else avatarMaxSkinD2,
                                maxGpuSkinD2 = if (isDistanceExempt) worldMaxGpuSkinD2 else avatarMaxGpuSkinD2,
                            )
                            if (isSelfAvatar || dx * dx + dy * dy + dz * dz <= limitD2) {
                                avatarRenderer.reskinAvatarBodyIfNeeded(o.localId, d, rm)
                            }
                            if (d.appliedPoseRevision != prevPoseRev) {
                                markProjectorShadowDirtyIfInFrustum(
                                    avPos.x,
                                    avPos.y,
                                    avPos.z,
                                    drawnBoundRadius(d, isAvatarOrAnimesh = true),
                                    isAvatar = true,
                                )
                            }
                            applyTransformAndMarkProjectorShadow(
                                d,
                                avPos.x,
                                avPos.y,
                                avPos.z,
                                avRot.x,
                                avRot.y,
                                avRot.z,
                                avRot.w,
                                1f,
                                1f,
                                1f,
                                isAvatar = true,
                                isAvatarOrAnimeshBounds = true,
                            )
                            syncAvatarSilhouetteOverlayTransformAndBones(o.localId, d)
                        } else {
                            val attachRoot = session.scene.attachmentRoot(o) ?: continue
                            val ownerEntry = avatarRenderer.resolveOwnerTransform(
                                ownerTransformCache,
                                ownerId,
                                session.scene,
                                now,
                            ) ?: continue
                            val owner = ownerEntry.avatar ?: continue
                            val prevPoseRev = d.appliedPoseRevision
                            val avatarCullRadius = conservativeAvatarCullRadius(owner.scale.z)
                            if (d.isRiggedAttachment && d.riggedSkin != null) {
                                val isSelfOwner = owner.localId == ownLocalId
                                val isDistanceExempt = isSelfOwner ||
                                    (isolatedLocalId != null && (owner.localId == isolatedLocalId || localId == isolatedLocalId))
                                reskinRiggedIfWithinDistance(
                                    ownerLocalId = owner.localId,
                                    isAnimesh = false,
                                    worldPos = ownerEntry.worldPos,
                                    d = d,
                                    maxSkinD2 = if (isDistanceExempt) worldMaxSkinD2 else avatarMaxSkinD2,
                                    maxGpuSkinD2 = if (isDistanceExempt) worldMaxGpuSkinD2 else avatarMaxGpuSkinD2,
                                    cullRadius = avatarCullRadius,
                                    isSelf = isSelfOwner,
                                )
                            }
                            if (d.appliedPoseRevision != prevPoseRev) {
                                markProjectorShadowDirtyIfInFrustum(
                                    ownerEntry.worldPos.x,
                                    ownerEntry.worldPos.y,
                                    ownerEntry.worldPos.z,
                                    maxOf(2.5f, avatarCullRadius),
                                    isAvatar = true,
                                )
                            }
                            val attachSig = SharedAvatarPoseCoordinator.attachmentTransformSignature(
                                avatar = owner,
                                avatarWorldPos = ownerEntry.worldPos,
                                avatarWorldRot = ownerEntry.worldRot,
                                ownerPoseRevision = ownerEntry.poseRevision,
                                attachRoot = attachRoot,
                                member = o,
                                scene = session.scene,
                                isRigged = d.isRiggedAttachment,
                                nowNanos = now,
                            )
                            if (attachSig == SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE ||
                                d.appliedAttachmentTransformSignature != attachSig
                            ) {
                                if (!avatarRenderer.attachmentWorldTransformInto(
                                        avatar = owner,
                                        avatarWorldPos = ownerEntry.worldPos,
                                        avatarWorldRot = ownerEntry.worldRot,
                                        attachRoot = attachRoot,
                                        member = o,
                                        scene = session.scene,
                                        isRigged = d.isRiggedAttachment,
                                        out = attachmentTransformScratch,
                                        nowNanos = now,
                                    )
                                ) {
                                    continue
                                }
                                applyTransformAndMarkProjectorShadow(
                                    d,
                                    attachmentTransformScratch.px,
                                    attachmentTransformScratch.py,
                                    attachmentTransformScratch.pz,
                                    attachmentTransformScratch.qx,
                                    attachmentTransformScratch.qy,
                                    attachmentTransformScratch.qz,
                                    attachmentTransformScratch.qw,
                                    attachmentTransformScratch.sx,
                                    attachmentTransformScratch.sy,
                                    attachmentTransformScratch.sz,
                                    isAvatar = true,
                                    isAvatarOrAnimeshBounds = false,
                                )
                                if (attachSig != SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
                                    d.appliedAttachmentTransformSignature = attachSig
                                }
                            }
                        }
                    }
                }
            } finally {
                avatarRenderer.flushPendingSkinningUploads(rm)
            }
        }
    }

    /** Unified setup for rigged mesh attachments and Animesh objects (with static mesh fallback). */
    fun buildRiggedOrStaticMeshDrawn(
        o: SimObject,
        ownerAvatar: SimObject?,
        animeshRoot: SimObject?,
        sig: Int,
        lod: String,
        dist: Float,
        selfLocalId: Long?,
        castShadows: Boolean,
        isSelfAttachment: Boolean,
        attachmentPointName: String?,
        assetStr: String?,
        geomKind: String,
        onMissingAsset: (UUID) -> Unit,
        pendingSceneAdditions: EntityBatchBuffer? = null,
        mouselookSelfHidden: Boolean = false,
    ): Drawn? {
        with(host) {
            val isAnimesh = animeshRoot != null
            val isBodyAttachment = ownerAvatar != null
            val assetId = o.sculpt!!.assetId
            val priority = WorldMeshRequestTracker.priorityForAvatarOrAnimesh(
                isSelfAvatar = ownerAvatar?.localId == selfLocalId,
                isAvatarAttachment = isBodyAttachment,
                progressiveAvatarStreaming = auroraSettings.progressiveAvatarStreaming,
                distanceMeters = dist,
                meshRadiusMeters = meshRadius(o),
            )
            sceneSyncDelegate.meshRequestTracker.recordRequested(o.localId, assetId, lod, meshes)
            val _ = meshes.request(assetId, preferredLod = lod, priority = priority, ownerId = o.localId)
            val decoded = meshes.peekNonBlocking(assetId, lod, priority = priority, ownerId = o.localId)
            if (decoded == null) {
                if (ownerAvatar != null && !isAnimesh && meshes.failure(assetId) == null) {
                    pendingRiggedAttachmentOwners += ownerAvatar.localId
                }
                onMissingAsset(assetId)
                return null
            }
            val isRigged = decoded.skin != null && decoded.faces.any { it.isRigged }
            if (isRigged) {
                val displayGated = ownerAvatar != null && !isAnimesh &&
                    renderDebugFilter.isolatedLocalId != o.localId &&
                    avatarRevealCoordinator.isAttachmentDisplayGated(ownerAvatar.localId)
                val skin = decoded.skin!!
                val skinJointCount = skin.jointNames.size
                val maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES
                val useGpu = canUseGpuSkinning(
                    o,
                    decoded,
                    if (isAnimesh) null else ownerAvatar,
                    boneCountOverride = if (skinJointCount > 0) skinJointCount.coerceAtMost(maxBones) else 0,
                )
                val poseOwnerId = if (isAnimesh) animeshRoot.localId else ownerAvatar!!.localId
                val fallbackScaleZ = if (isAnimesh) animeshRoot.scale.z else ownerAvatar!!.scale.z
                val activeJointIndices: IntArray?
                val jointBounds: MeshSkinner.JointBounds?
                val effectiveBoneCount: Int
                val faces = if (useGpu) {
                    val resolved = resolveOrEnqueueGpuRiggedMesh(
                        assetId = assetId,
                        lod = lod,
                        decoded = decoded,
                        skinJointCount = skinJointCount,
                        maxBones = maxBones,
                        distanceSq = dist * dist,
                        localId = o.localId,
                        ownerAvatarLocalId = if (!isAnimesh) ownerAvatar?.localId else null,
                        includeCpuFaces = sharedPool.isBackendSwapPinned,
                        riggedMeshCache = riggedMeshCache,
                        riggedCompactedActiveJoints = riggedCompactedActiveJoints,
                        riggedCompactedJointBounds = riggedCompactedJointBounds,
                        geometryWorker = geometryWorker,
                        pendingRiggedAttachmentOwners = pendingRiggedAttachmentOwners,
                        onRequestFollowUpSync = { forceSync = true },
                    ) ?: return null
                    if (displayGated) {
                        // Keep streaming/uploading active while suppressing premature display
                        // of rigged attachments until REVEALING/READY.
                        return null
                    }
                    activeJointIndices = resolved.activeJointIndices
                    jointBounds = resolved.jointBounds
                    effectiveBoneCount = resolved.boneCount
                    resolved.faces
                } else {
                    if (displayGated) {
                        // Keep streaming active (meshes.request() already ran above) while suppressing
                        // premature display of incomplete rigged attachments until REVEALING/READY.
                        return null
                    }
                    activeJointIndices = null
                    jointBounds = decoded.jointBounds
                    effectiveBoneCount = skinJointCount
                    avatarRenderer.buildRiggedFaces(
                        poseOwnerId,
                        isAnimesh,
                        decoded,
                        fallbackScaleZ,
                        retainWireframeIndices = renderDebugFilter.showWireframe,
                    )
                } ?: return null
                val boneCount = if (useGpu) effectiveBoneCount else 0
                val hasInitialBounds = useGpu &&
                    avatarRenderer.evaluateInitialRiggedBounds(
                        ownerAvatarLocalId = ownerAvatar?.localId,
                        objectLocalId = poseOwnerId,
                        isAnimesh = isAnimesh,
                        fallbackScaleZ = fallbackScaleZ,
                        skin = skin,
                        jointBounds = jointBounds,
                        outBounds = initialPosedBoundsScratch,
                        activeJointIndices = activeJointIndices,
                    )
                val built = buildDrawn(
                    o, sig, faces,
                    ownsFaces = !useGpu,
                    isRiggedAttachment = ownerAvatar != null && !isAnimesh,
                    isAnimesh = isAnimesh,
                    animeshRootLocalId = animeshRoot?.localId,
                    ownerAvatarLocalId = ownerAvatar?.localId,
                    riggedSkin = skin,
                    jointBounds = jointBounds,
                    initialPosedBounds = if (hasInitialBounds) initialPosedBoundsScratch else null,
                    cpuSkinningFaces = if (useGpu) null else decoded.faces,
                    isGpuSkinned = useGpu,
                    boneCount = boneCount,
                    activeJointIndices = activeJointIndices,
                    castShadows = castShadows,
                    isBodyAttachment = isBodyAttachment,
                    isSelfAttachment = if (isBodyAttachment) isSelfAttachment else false,
                    attachmentPointName = if (isBodyAttachment) attachmentPointName else null,
                    meshAssetId = assetStr,
                    meshLod = lod,
                    geometryKind = geomKind,
                    pendingSceneAdditions = pendingSceneAdditions,
                    mouselookSelfHidden = mouselookSelfHidden,
                ) ?: return null
                if (useGpu) {
                    avatarRenderer.uploadInitialBones(ownerAvatar?.localId, poseOwnerId, isAnimesh = isAnimesh, fallbackScaleZ, built, rm)
                }
                built.appliedPoseRevision = if (isAnimesh) {
                    avatarRenderer.animeshPoseRevision(poseOwnerId)
                } else {
                    avatarRenderer.stateFor(ownerAvatar!!.localId)?.poseRevision ?: -1L
                }
                return built
            }
            val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
            val faces = uploadCachedMeshFaces(
                assetId = assetId,
                lod = lod,
                mask = mask,
                scale = o.scale,
                textures = o.textures,
                rawFaces = decoded.faces,
                distanceSq = dist * dist,
                localId = o.localId,
            ) ?: return null
            return buildDrawn(
                o, sig, faces,
                ownerAvatarLocalId = ownerAvatar?.localId,
                castShadows = castShadows,
                isBodyAttachment = isBodyAttachment,
                isSelfAttachment = if (isBodyAttachment) isSelfAttachment else false,
                attachmentPointName = if (isBodyAttachment) attachmentPointName else null,
                meshAssetId = assetStr,
                meshLod = lod,
                geometryKind = geomKind,
                pendingSceneAdditions = pendingSceneAdditions,
                mouselookSelfHidden = mouselookSelfHidden,
            )
        }
    }

    /** Distance- and visibility-gated per-frame reskin dispatch shared by rigged attachments and Animesh objects. */
    private fun reskinRiggedIfWithinDistance(
        ownerLocalId: Long,
        isAnimesh: Boolean,
        worldPos: Vec3,
        d: Drawn,
        maxSkinD2: Float,
        maxGpuSkinD2: Float,
        cullRadius: Float = 2.5f,
        isSelf: Boolean = false,
    ) {
        with(host) {
            val skin = d.riggedSkin ?: return
            val dx = worldPos.x - camPos[0]
            val dy = worldPos.y - camPos[1]
            val dz = worldPos.z - camPos[2]
            val limitD2 = avatarReskinMaxDistanceSq(d.isGpuSkinned, maxSkinD2, maxGpuSkinD2)
            if (dx * dx + dy * dy + dz * dz <= limitD2 &&
                shouldReskinRiggedInFrustum(
                    frustumCuller = frustumCuller,
                    cx = worldPos.x,
                    cy = worldPos.y,
                    cz = worldPos.z,
                    radius = cullRadius,
                    isSelf = isSelf,
                    secondaryVisibility = secondaryPassVisibility,
                )
            ) {
                avatarRenderer.reskinRiggedIfNeeded(ownerLocalId, isAnimesh, skin, d.cpuSkinningFaces, d, rm)
            }
        }
    }

    /** Tick live `llSetTextureAnim` UV offsets and `PARAMS_FLEXIBLE` spine bends on drawn prims. */
    fun stepDynamicEffects(nowNanos: Long) {
        with(host) {
            val effectsBudget = resolveEffectsBudget()
            hudRenderer.stepTextureAnims(
                elapsedSeconds = elapsedSeconds,
                rm = rm,
                nowNanos = nowNanos,
                stepDivisor = effectsBudget.hudTextureAnimStepDivisor,
            )
            hudRenderer.stepAngularKinematics(nowNanos)
            if (flexDrawnIds.isEmpty() && texAnimDrawnIds.isEmpty()) return
            if (flexDrawnIds.isNotEmpty()) {
                val _ = FilamentFlexiStepper.step(
                    flexDrawnIds = flexDrawnIds,
                    drawn = drawn,
                    scene = session.scene,
                    elapsedSeconds = elapsedSeconds,
                    camPos = camPos,
                    frustumCuller = frustumCuller,
                    frameIndex = flexiFrameCounter++,
                    stepDivisor = effectsBudget.flexiStepDivisor,
                    scratch = flexiScratch,
                    maxDistanceMeters = effectsBudget.maxFlexiDistanceMeters,
                    maxUpdatesPerFrame = effectsBudget.maxFlexiUpdatesPerFrame,
                    windDir = SharedFlexiblePrimPolicy.resolveWorldWindDir(latestWeatherFrame),
                    baseFlexMeshOf = { it.baseFlexMesh },
                    facesOf = { it.faces },
                    worldCenterPosOf = { it.worldCenterPos },
                    worldCenterRotOf = { it.worldCenterRot },
                    worldHalfExtentsOf = { it.worldHalfExtents },
                    scaleOf = { it.appliedScale },
                    updateFaceVertices = { gpuFace, vertexCount, positions, normals, uvs, indices, boundsMinMax ->
                        Geometry.updateVertices(engine, gpuFace, vertexCount, positions, normals, uvs, indices, boundsMinMax)
                    },
                    onObjectBoundsUpdated = { d, minX, minY, minZ, maxX, maxY, maxZ ->
                        val ri = rm.getInstance(d.entity)
                        if (ri != 0) {
                            rm.setAxisAlignedBoundingBox(ri, buildClampedFlexiAabb(minX, minY, minZ, maxX, maxY, maxZ))
                        }
                        val box = buildClampedFlexiAabb(minX, minY, minZ, maxX, maxY, maxZ)
                        d.localBoundingBox = box
                        d.cullingLocalHalfExtents = cullingLocalHalfExtentsFromBox(d.localHalfExtents, box)
                        d.cullingWorldHalfExtents = Vec3(
                            maxOf(0.04f, abs(d.appliedScale.x) * d.cullingLocalHalfExtents.x),
                            maxOf(0.04f, abs(d.appliedScale.y) * d.cullingLocalHalfExtents.y),
                            maxOf(0.04f, abs(d.appliedScale.z) * d.cullingLocalHalfExtents.z),
                        )
                        if (d.blendEntity != 0) {
                            val blendRi = rm.getInstance(d.blendEntity)
                            if (blendRi != 0) rm.setAxisAlignedBoundingBox(blendRi, box)
                        }
                    },
                )
            }
            if (texAnimDrawnIds.isNotEmpty()) {
                val _ = FilamentTextureAnimStepper.step(
                    texAnimDrawnIds = texAnimDrawnIds,
                    drawn = drawn,
                    scene = session.scene,
                    elapsedSeconds = elapsedSeconds,
                    nowNanos = nowNanos,
                    frustumCuller = frustumCuller,
                    uvScratch = texAnimUvScratch,
                    defaultAppearance = WHITE_APPEARANCE,
                    faceCountOf = { it.faces.size },
                    faceIndexOf = { d, faceSlot -> d.faces[faceSlot].faceIndex },
                    appearanceOf = { d, faceSlot -> d.apps.getOrNull(faceSlot) },
                    worldCenterPosOf = { it.worldCenterPos },
                    worldCenterRotOf = { it.worldCenterRot },
                    worldHalfExtentsOf = { it.cullingWorldHalfExtents },
                    ensureAppliedUvCacheOf = { it.ensureAppliedTexAnimUv() },
                    applyFaceUv = { d, faceSlot, repeatU, repeatV, offsetU, offsetV, rotation ->
                        val mi = materialInstanceForFace(d, faceSlot)
                        if (mi == null) {
                            false
                        } else {
                            runCatching {
                                mi.setParameter("uUvXform", repeatU, repeatV, offsetU, offsetV)
                                mi.setParameter("uRotation", rotation)
                            }.isSuccess
                        }
                    },
                    visualComfort = effectiveVisualComfortSettings(),
                    griefGuard = griefGuard,
                    selfAvatarId = session.selfId,
                    selfLocalId = ownLocalId ?: 0L,
                    camPos = camPos,
                    frameIndex = texAnimFrameCounter++,
                    stepDivisor = effectsBudget.textureAnimStepDivisor,
                    maxDistanceMeters = effectsBudget.maxTextureAnimDistanceMeters,
                )
            }
        }
    }

    fun setDrawnCastShadows(
        d: Drawn,
        castShadows: Boolean,
        transparentShadowsEnabled: Boolean = WorldRenderOptimization.isTransparentShadowCastingEnabled(
            deviceTier = host.deviceTier,
            budgetTier = host.currentBudget.tier,
            batterySaverEnabled = host.effectiveBatterySaver,
        ),
    ) {
        with(host) {
            val primaryInst = rm.getInstance(d.entity)
            if (primaryInst != 0) rm.setCastShadows(primaryInst, castShadows)
            if (d.blendEntity != 0) {
                val blendInst = rm.getInstance(d.blendEntity)
                if (blendInst != 0) {
                    rm.setCastShadows(
                        blendInst,
                        WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                            isCompanionBlendEntity = true,
                            objectCastShadows = castShadows,
                            transparentShadowsEnabled = transparentShadowsEnabled,
                        ),
                    )
                }
            }
            if (d.headEntity != 0) {
                val headInst = rm.getInstance(d.headEntity)
                if (headInst != 0) rm.setCastShadows(headInst, castShadows)
            }
        }
    }

    fun setDrawnSceneHidden(
        d: Drawn,
        hide: Boolean,
        hideBatch: EntityBatchBuffer? = null,
        showBatch: EntityBatchBuffer? = null,
    ) {
        with(host) {
            if (hide) {
                if (hideBatch != null && d.owner === scene) {
                    hideBatch.add(d.entity)
                    hideBatch.add(d.blendEntity)
                    hideBatch.add(d.headEntity)
                } else {
                    d.owner.remove(d.entity)
                    if (d.blendEntity != 0) d.owner.remove(d.blendEntity)
                    if (d.headEntity != 0) d.owner.remove(d.headEntity)
                }
            } else {
                if (showBatch != null && d.owner === scene) {
                    showBatch.add(d.entity)
                    showBatch.add(d.blendEntity)
                    showBatch.add(d.headEntity)
                } else {
                    d.owner.addEntity(d.entity)
                    if (d.blendEntity != 0) d.owner.addEntity(d.blendEntity)
                    if (d.headEntity != 0) d.owner.addEntity(d.headEntity)
                }
            }
        }
    }

    private fun ensureBeaconFace(): GpuFace? {
        with(host) {
            beaconFace?.let { return it }
            val cyl = PrimVolume.build(PrimParams(profileCurve = 0x00, pathCurve = 16)).faces.firstOrNull() ?: return null
            return Geometry.upload(engine, cyl).also { beaconFace = it }
        }
    }

    private fun categoryBeaconMaterial(category: BeaconCategory): MaterialInstance {
        with(host) {
            categoryBeaconMaterials[category]?.let { return it }
            val customMi = materials.createBeaconInstance(category.r, category.g, category.b, category.a)
            val mi = customMi ?: materials.face(
                FaceAppearance(
                    textureId = UUID(0L, 0L),
                    color = floatArrayOf(category.r, category.g, category.b, 0.48f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0.85f,
                    fullbright = true,
                ),
                null,
                blend = true,
                light = lighting,
            )
            categoryBeaconMaterials[category] = mi
            categoryBeaconCustomFilamat[category] = customMi != null
            return mi
        }
    }

    /** Keep the 3D Area Search sky-column beacon and pooled category beacons synced. */
    fun syncBeacon(now: Long) {
        with(host) {
            val b = activeBeacon
            if (b == null) {
                if (beaconAddedToScene && beaconEntity != 0) {
                    scene.remove(beaconEntity)
                    beaconAddedToScene = false
                }
            } else {
                if (beaconEntity == 0) {
                    val face = ensureBeaconFace()
                    if (face != null) {
                        val customMi = materials.createBeaconInstance(0.15f, 0.92f, 1.0f, 0.78f)
                        val mi = customMi ?: materials.face(
                            FaceAppearance(
                                textureId = UUID(0L, 0L),
                                color = floatArrayOf(0.15f, 0.92f, 1.0f, 0.42f),
                                repeatU = 1f,
                                repeatV = 1f,
                                glow = 0.85f,
                                fullbright = true,
                            ),
                            null,
                            blend = true,
                            light = lighting,
                        )
                        beaconUsesCustomFilamat = customMi != null
                        val ent = EntityManager.get().create()
                        tm.create(ent)
                        RenderableManager.Builder(1)
                            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
                            .material(0, mi)
                            .boundingBox(Box(0f, 0f, 0f, 1f, 1f, 40f))
                            .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                            .culling(false)
                            .castShadows(false)
                            .receiveShadows(false)
                            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                            .build(engine, ent)
                        beaconEntity = ent
                        beaconMaterial = mi
                    }
                }
                if (beaconEntity != 0) {
                    if (!beaconAddedToScene) {
                        scene.addEntity(beaconEntity)
                        beaconAddedToScene = true
                    }
                    if (beaconUsesCustomFilamat) {
                        beaconMaterial?.setParameter("timeSeconds", elapsedSeconds)
                    }
                    val pulse = 0.22f + 0.06f * sin(elapsedSeconds * 3.5f)
                    Geometry.transform(
                        b.position.x, b.position.y, b.position.z + 24f,
                        0f, 0f, 0f, 1f,
                        pulse, pulse, 48f,
                        out = scratchTx,
                    )
                    tm.setTransform(tm.getInstance(beaconEntity), scratchTx)
                }
            }

            syncCategoryBeacons(renderDebugFilter, now)
            syncObjectUpdateBlips(renderDebugFilter, now)
            physicsOverlayRenderer.sync(
                engine = engine,
                scene = scene,
                tm = tm,
                materials = materials,
                lighting = lighting,
                filter = renderDebugFilter,
                cameraPos = Vec3(camPos[0], camPos[1], camPos[2]),
                maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
                nowNanos = now,
            )
            parcelHighlightOverlayRenderer.sync(
                engine = engine,
                scene = scene,
                tm = tm,
                materials = materials,
                lighting = lighting,
                highlightedLocalIds = parcelHighlightedLocalIds,
                cameraPos = Vec3(camPos[0], camPos[1], camPos[2]),
                deviceTier = deviceTier,
                nowNanos = now,
            )
            val metaCamPos = Vec3(camPos[0], camPos[1], camPos[2])
            val metaCamForward = (lastCameraPose.center - lastCameraPose.eye)
                .normalized(1e-6f, Vec3(1f, 0f, 0f))
            renderMetadataOverlayRenderer.sync(
                engine = engine,
                scene = scene,
                materials = materials,
                filter = renderDebugFilter,
                cameraPos = metaCamPos,
                cameraForward = metaCamForward,
                maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
                nowNanos = now,
                avatarPoseProvider = { avatarRenderer.poseFor(it) },
                meshFacesProvider = { obj ->
                    obj.sculpt?.takeIf { it.kind == app.linkpoint.core.scene.SculptKind.MESH }
                        ?.let { meshes.peek(it.assetId)?.faces }
                },
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
                budgetTier = currentBudget.tier,
            )
            syncParcelOverlay()
        }
    }

    fun resetParcelOverlaySyncState() {
        with(host) {
            lastParcelOverlayVersion = -1
            lastParcelTerrainVersion = -1
            lastParcelShowPropertyLines = false
            lastParcelShowLandOwners = false
            lastParcelBanLineMode = BanLineMode.HIDE
            lastParcelAvatarCellX = -1
            lastParcelAvatarCellY = -1
        }
    }

    fun clearParcelOverlayRenderables(resetSyncState: Boolean = false) {
        with(host) {
            for (ent in parcelOverlayEntities) {
                scene.remove(ent)
                engine.destroyEntity(ent)
                EntityManager.get().destroy(ent)
            }
            parcelOverlayEntities.clear()
            for (face in parcelOverlayFaces) {
                face.destroy(engine)
            }
            parcelOverlayFaces.clear()
            parcelOverlayGeometryBytes = 0L
            if (resetSyncState) {
                resetParcelOverlaySyncState()
            }
        }
    }

    /**
     * Keep 3D terrain-draped parcel property lines, land ownership tints, and 40m ban-line fences
     * synced with [ViewerSession.parcelOverlay] and [ViewerSession.heightmap], rebuilding only
     * when version, toggles, or quantized avatar cell (for ban lines) change.
     */
    private fun syncParcelOverlay() {
        with(host) {
            val filter = renderDebugFilter
            val effectivePropertyLines = showPropertyLines || filter.showPropertyLines
            val effectiveLandOwners = showLandOwners || filter.showLandOwners
            val effectiveBanMode = if (banLineMode != BanLineMode.HIDE) banLineMode else filter.banLineMode

            if (!effectivePropertyLines && !effectiveLandOwners && effectiveBanMode == BanLineMode.HIDE) {
                if (parcelOverlayEntities.isNotEmpty() || lastParcelOverlayVersion != -1) {
                    clearParcelOverlayRenderables(resetSyncState = true)
                }
                return
            }

            val avatarPos = session.agentPosition.value
            val trackAvatarCell = effectiveBanMode != BanLineMode.HIDE &&
                avatarPos != null &&
                session.parcelOverlayState.hasAnyRestrictedCells
            val cellX = if (trackAvatarCell) {
                ParcelOverlayGeometry.quantizeAvatarCoord(avatarPos.x, effectiveBanMode)
            } else {
                -1
            }
            val cellY = if (trackAvatarCell) {
                ParcelOverlayGeometry.quantizeAvatarCoord(avatarPos.y, effectiveBanMode)
            } else {
                -1
            }

            val overlayVersion = session.parcelOverlayState.version
            val terrainVersion = session.heightmap.version
            if (
                overlayVersion == lastParcelOverlayVersion &&
                terrainVersion == lastParcelTerrainVersion &&
                effectivePropertyLines == lastParcelShowPropertyLines &&
                effectiveLandOwners == lastParcelShowLandOwners &&
                effectiveBanMode == lastParcelBanLineMode &&
                cellX == lastParcelAvatarCellX &&
                cellY == lastParcelAvatarCellY
            ) {
                return
            }

            clearParcelOverlayRenderables()
            lastParcelOverlayVersion = overlayVersion
            lastParcelTerrainVersion = terrainVersion
            lastParcelShowPropertyLines = effectivePropertyLines
            lastParcelShowLandOwners = effectiveLandOwners
            lastParcelBanLineMode = effectiveBanMode
            lastParcelAvatarCellX = cellX
            lastParcelAvatarCellY = cellY

            val meshSet = ParcelOverlayGeometry.build(
                snapshot = session.parcelOverlayState.snapshot(),
                heightmap = session.heightmap,
                showPropertyLines = effectivePropertyLines,
                showLandOwners = effectiveLandOwners,
                banLineMode = effectiveBanMode,
                avatarPos = avatarPos,
            )
            if (meshSet.isEmpty) return

            for (layer in meshSet.allLayers()) {
                val gpuFace = Geometry.upload(engine, layer.face)
                val mi = materials.face(
                    FaceAppearance(
                        textureId = UUID(0L, 0L),
                        color = layer.color,
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0.25f,
                        fullbright = true,
                    ),
                    null,
                    blend = true,
                    light = lighting,
                    doubleSided = true,
                )
                val ent = EntityManager.get().create()
                tm.create(ent)
                RenderableManager.Builder(1)
                    .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, gpuFace.indexOffset, gpuFace.indexCount)
                    .material(0, mi)
                    .boundingBox(gpuFace.bounds)
                    .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(false)
                    .castShadows(false)
                    .receiveShadows(false)
                    .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                    .build(engine, ent)
                scene.addEntity(ent)
                parcelOverlayEntities.add(ent)
                parcelOverlayFaces.add(gpuFace)
                parcelOverlayGeometryBytes += gpuFace.estimatedGpuBytes()
            }
        }
    }

    fun destroyCategoryBeaconResources() {
        with(host) {
            for (i in categoryBeaconEntities.indices) {
                val ent = categoryBeaconEntities[i]
                if (categoryBeaconInScene[i]) scene.remove(ent)
                engine.destroyEntity(ent)
                EntityManager.get().destroy(ent)
            }
            categoryBeaconEntities.clear()
            categoryBeaconInScene.clear()
            categoryBeaconAssignedCategory.clear()
            for ((cat, mi) in categoryBeaconMaterials) {
                if (categoryBeaconCustomFilamat[cat] == true) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            categoryBeaconMaterials.clear()
            categoryBeaconCustomFilamat.clear()
            categoryBeaconCollector.clear()
        }
    }

    private fun trimCategoryBeaconEntities(maxEntities: Int) {
        with(host) {
            val targetSize = maxEntities.coerceAtLeast(0)
            while (categoryBeaconEntities.size > targetSize) {
                val lastIdx = categoryBeaconEntities.lastIndex
                val ent = categoryBeaconEntities.removeAt(lastIdx)
                val inScene = categoryBeaconInScene.removeAt(lastIdx)
                categoryBeaconAssignedCategory.removeAt(lastIdx)
                if (inScene) scene.remove(ent)
                engine.destroyEntity(ent)
                EntityManager.get().destroy(ent)
            }
        }
    }

    private fun syncCategoryBeacons(filter: RenderDebugFilter, now: Long) {
        with(host) {
            if (!filter.hasActiveCategoryBeacons) {
                if (categoryBeaconEntities.isNotEmpty() || categoryBeaconMaterials.isNotEmpty()) {
                    destroyCategoryBeaconResources()
                } else {
                    categoryBeaconCollector.clear()
                }
                return
            }
            val effectsBudget = resolveEffectsBudget()
            val maxBeacons = effectsBudget.maxCategoryBeacons
            trimCategoryBeaconEntities(maxBeacons)
            val effectiveRangeMeters = minOf(filter.beaconRangeMeters, effectiveDrawDistanceMeters()).coerceAtLeast(0f)
            val baseWidth = filter.beaconWidthMeters.coerceIn(
                RenderDebugFilter.MIN_BEACON_WIDTH_METERS,
                RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
            )
            val lookAt = lastCameraPose.center
            val beacons = categoryBeaconCollector.collect(
                scene = session.scene,
                cameraPosX = camPos[0],
                cameraPosY = camPos[1],
                cameraPosZ = camPos[2],
                cameraLookAtX = lookAt.x,
                cameraLookAtY = lookAt.y,
                cameraLookAtZ = lookAt.z,
                enabledCategoryMask = filter.enabledBeaconCategoryMask,
                maxRangeMeters = effectiveRangeMeters,
                maxBeacons = maxBeacons,
                refreshIntervalNs = effectsBudget.categoryBeaconRefreshIntervalNs,
                nowNanos = now,
                frustumCuller = frustumCuller,
                columnHeightMeters = BeaconClassifier.DEFAULT_COLUMN_HEIGHT_METERS,
                columnHalfWidthMeters = baseWidth,
            )
            if (beacons.isEmpty()) {
                for (i in categoryBeaconEntities.indices) {
                    if (categoryBeaconInScene[i]) {
                        scene.remove(categoryBeaconEntities[i])
                        categoryBeaconInScene[i] = false
                    }
                }
                return
            }
            val face = ensureBeaconFace() ?: return
            val pulseScale = baseWidth * (1f + 0.12f * sin(elapsedSeconds * 3.5f))
            for ((cat, mi) in categoryBeaconMaterials) {
                if (categoryBeaconCustomFilamat[cat] == true) {
                    mi.setParameter("timeSeconds", elapsedSeconds)
                }
            }
            for (i in beacons.indices) {
                val cb = beacons[i]
                val mi = categoryBeaconMaterial(cb.category)
                if (i >= categoryBeaconEntities.size) {
                    val ent = EntityManager.get().create()
                    tm.create(ent)
                    RenderableManager.Builder(1)
                        .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
                        .material(0, mi)
                        .boundingBox(face.bounds)
                        .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                        .culling(true)
                        .castShadows(false)
                        .receiveShadows(false)
                        .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                        .build(engine, ent)
                    categoryBeaconEntities.add(ent)
                    categoryBeaconInScene.add(false)
                    categoryBeaconAssignedCategory.add(cb.category)
                }
                val ent = categoryBeaconEntities[i]
                if (categoryBeaconAssignedCategory[i] != cb.category) {
                    val ri = rm.getInstance(ent)
                    if (ri != 0) rm.setMaterialInstanceAt(ri, 0, mi)
                    categoryBeaconAssignedCategory[i] = cb.category
                }
                if (!categoryBeaconInScene[i]) {
                    scene.addEntity(ent)
                    categoryBeaconInScene[i] = true
                }
                Geometry.transform(
                    cb.position.x,
                    cb.position.y,
                    cb.position.z + BeaconClassifier.DEFAULT_COLUMN_HEIGHT_METERS * 0.5f,
                    0f,
                    0f,
                    0f,
                    1f,
                    pulseScale,
                    pulseScale,
                    BeaconClassifier.DEFAULT_COLUMN_HEIGHT_METERS,
                    out = scratchTx,
                )
                tm.setTransform(tm.getInstance(ent), scratchTx)
            }
            for (i in beacons.size until categoryBeaconEntities.size) {
                if (categoryBeaconInScene[i]) {
                    scene.remove(categoryBeaconEntities[i])
                    categoryBeaconInScene[i] = false
                }
            }
        }
    }

    fun destroyObjectUpdateBlipResources() {
        host.destroyObjectUpdateBlipResourcesImpl()
    }

    /**
     * Punctual lights (design §6, E-3 renderer remainder + fade): the nearby
     * lights become Filament point/spot entities, ticked EVERY frame (the
     * fade advances by the frame interval — see the cadence note in
     * [update]). Selection is the deferred-mode `selectNearbyLights` (farClip
     * 256f, cap 256 — the trunk's batching; Filament forward+ clusters all
     * scene lights, so there is no 16-per-pass batching to do), wrapped in
     * the [NearbyLightFader]'s UPDATE/FIND/INSERT/TICK so a light fades in
     * over LIGHT_FADE_TIME instead of popping, and a light that leaves
     * range keeps fading out rather than vanishing. The trunk is a forward
     * renderer, so the fade scales entity intensity per frame (the
     * `setupHWLights` forward-path behaviour) — it does not gate
     * membership the way the viewer's deferred path does. Attached lights
     * are included via their world transform (the viewer renders attached
     * lights when `sRenderAttachedLights`); HUD attachments are now
     * distinguishable (the attach-point decode landed with the HUD work),
     * but their lights still illuminate from the avatar's position here —
     * excluding them is a follow-up, not part of the HUD presentation.
     * Movement/selection are not tracked by the trunk, so `isMoving`/
     * `isSelected` stay false.
     *
     * Per-frame cost is one scene snapshot (a reference copy) plus a
     * world transform per light-bearing object — light-bearing objects are
     * rare, and the entity reconcile only re-issues what moved (spec
     * change) or what faded (intensity change).
     */
    fun syncLights(
        dt: Float,
        shouldSyncNow: Boolean,
        regionHandle: Long = host.session.region.value?.handle ?: 0L,
        nowNanos: Long = host.session.scene.currentTimeNanos(),
        effectsBudget: ResolvedEffectsBudget = host.resolveEffectsBudget(),
        maxWorldLocalLights: Int = effectsBudget.maxFilamentLocalLights,
    ) {
        with(host) {
            if (regionHandle != lastLightRegionHandle) {
                val previousRegion = lastLightRegionHandle
                lastLightRegionHandle = regionHandle
                lightFader.reset()
                lightSyncGate.invalidate()
                lastBudgetedLightCount = 0
                if (previousRegion != 0L) {
                    freezeFrameEnabled = false
                    evictInactiveCachesOnRegionChange()
                }
            }
            if (!session.scene.hasLights &&
                lightEntities.isEmpty() &&
                !lightFader.hasActiveFades &&
                activeBoundProjectors.isEmpty() &&
                !projectorShadowEnabledThisFrame
            ) {
                lightSyncGate.invalidate()
                lastBudgetedLightCount = 0
                if (stats.lights != 0) {
                    stats = stats.copy(lights = 0)
                }
                return
            }
            val effectiveMaxWorldLocalLights = maxWorldLocalLights.coerceIn(0, effectsBudget.maxFilamentLocalLights)
            val gpuOverloaded = framePacing.isGpuOverloaded
            val powerLoadPolicy = currentPowerLoadPolicy()
            val effectiveSpotShadowDetail = if (!currentBudget.allowSpotShadows || gpuOverloaded || effectiveBatterySaver) {
                0
            } else {
                effectiveShadowDetail
            }
            val spotShadowMapSize = resolveSpotShadowMapSize(
                deviceTier = deviceTier,
                shadowDetail = effectiveSpotShadowDetail,
                shadowResolutionScale = shadowResolutionScale,
                gpuOverloaded = gpuOverloaded,
                batterySaverEnabled = effectiveBatterySaver,
            )
            val spotContactShadows = resolveSpotShadowContactShadows(
                shadowDetail = effectiveSpotShadowDetail,
                gpuOverloaded = gpuOverloaded,
                batterySaverEnabled = effectiveBatterySaver,
                deviceTier = deviceTier,
            )
            val maxPointShadows = resolveMaxPointShadowLights(
                deviceTier = deviceTier,
                shadowDetail = effectiveShadowDetail,
                allowSpotShadows = currentBudget.allowSpotShadows,
                powerPolicy = powerLoadPolicy,
            )
            val pointShadowMapSize = resolvePointShadowMapSize(
                deviceTier = deviceTier,
                shadowDetail = effectiveShadowDetail,
                shadowResolutionScale = shadowResolutionScale,
                gpuOverloaded = gpuOverloaded,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = powerLoadPolicy.thermalThrottling,
            )
            val pointContactShadows = resolvePointShadowContactShadows(
                shadowDetail = effectiveShadowDetail,
                gpuOverloaded = gpuOverloaded,
                batterySaverEnabled = effectiveBatterySaver,
                thermalThrottling = powerLoadPolicy.thermalThrottling,
                deviceTier = deviceTier,
            )
            val sceneVersion = session.scene.lightVersion
            val dynamicLightRevision = app.linkpoint.viewer.world.shared.SharedWorldLightResolver.computeDynamicLightRevision(
                scene = session.scene,
                poseCoordinator = avatarRenderer.poseCoordinator,
                nowNanos = nowNanos,
            )
            val activeCubemapPose = activeFrameCubemapToken.pose
            val stereoActive = activeCubemapPose == null && isEffectiveStereoPreviewActive()
            val activePose = activeCubemapPose ?: lastCameraPose
            val cam = activePose.eye
            val lookAt = activePose.center
            val camX = cam.x
            val camY = cam.y
            val camZ = cam.z
            val lookX = lookAt.x
            val lookY = lookAt.y
            val lookZ = lookAt.z
            val effectiveFovDegrees = if (activeCubemapPose != null) {
                CubemapCaptureCoordinator.CUBEMAP_FOV_Y_DEGREES
            } else {
                fovDegrees
            }
            val effectiveAspect = if (activeCubemapPose != null) {
                CubemapCaptureCoordinator.CUBEMAP_ASPECT
            } else {
                aspect.toFloat()
            }
            if (!lightSyncGate.shouldSync(
                    sceneVersion = sceneVersion,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    targetX = lookX,
                    targetY = lookY,
                    targetZ = lookZ,
                    maxLocalLights = effectiveMaxWorldLocalLights,
                    maxLightRangeMeters = effectsBudget.maxLightRangeMeters,
                    allowProjectorPrefetch = effectsBudget.allowProjectorPrefetch,
                    effectiveSpotShadowDetail = effectiveSpotShadowDetail,
                    effectiveBatterySaver = effectiveBatterySaver,
                    gpuOverloaded = gpuOverloaded,
                    hasActiveFades = lightFader.hasActiveFades,
                    allowPendingProjectorRetry = shouldSyncNow,
                    spotShadowMapSize = spotShadowMapSize,
                    maxPointShadows = maxPointShadows,
                    pointShadowMapSize = pointShadowMapSize,
                    thermalThrottling = powerLoadPolicy.thermalThrottling,
                    dynamicLightRevision = dynamicLightRevision,
                    fovYDegrees = effectiveFovDegrees,
                    aspect = effectiveAspect,
                    stereoPreviewActive = stereoActive,
                    cubemapCaptureActive = activeCubemapPose != null,
                )
            ) {
                for (i in activeBoundProjectors.indices) {
                    gpuTextures.touch(activeBoundProjectors[i].texture)
                }
                return
            }
            val camAt = (lookAt - cam).normalized(1e-6f, Vec3(1f, 0f, 0f))
            val candidates = lightCandidatesScratch
            candidates.clear()
            // Projector inputs (design §6, E-3 material pass): rotation + scale +
            // image block per light, for the bound-projector resolve below.
            // SharedWorldLightResolver excludes HUD lights, composes body-attached
            // root/child bone transforms, and interpolates unattached world lights.
            val projectorInputs = projectorInputsScratch
            projectorInputs.clear()
            app.linkpoint.viewer.world.shared.SharedWorldLightResolver.forEachResolvedWorldLight(
                scene = session.scene,
                poseCoordinator = avatarRenderer.poseCoordinator,
                ownerTransformCache = ownerTransformCache,
                attachmentScratch = attachmentTransformScratch,
                nowNanos = nowNanos,
            ) { o, light, position, rotation ->
                candidates += LightCandidate(o.localId, position, light, rotation = rotation, lightImage = o.lightImage)
                o.lightImage?.let { projectorInputs[o.localId] = Triple(rotation, o.scale, it) }
            }
            val budgetedCandidates = budgetedLightCandidatesScratch
            LocalLightBudgeter.selectTopLightsInto(
                candidates = candidates,
                cameraPos = cam,
                maxLights = effectiveMaxWorldLocalLights,
                maxRangeMeters = effectsBudget.maxLightRangeMeters,
                out = budgetedCandidates,
                scratch = lightBudgetScratch,
                idOf = { it.localId },
                posOf = { it.position },
                radiusOf = { it.params.radius },
                intensityOf = { it.params.intensity },
                frustumCuller = frustumCuller,
                cameraForward = camAt,
                previousActiveIds = lastBudgetedLightIds,
                previousActiveCount = lastBudgetedLightCount,
            )
            if (budgetedCandidates.size > lastBudgetedLightIds.size) {
                lastBudgetedLightIds = LongArray(budgetedCandidates.size)
            }
            for (i in 0 until budgetedCandidates.size) {
                lastBudgetedLightIds[i] = budgetedCandidates[i].localId
            }
            lastBudgetedLightCount = budgetedCandidates.size
            val faded = fadedLightsScratch
            lightFader.updateInto(
                out = faded,
                candidates = budgetedCandidates,
                cameraPos = cam,
                farClip = effectsBudget.maxLightRangeMeters,
                deferred = true,
                frameIntervalSeconds = dt,
            )
            val nearby = nearbyLightsScratch
            nearby.clear()
            for (i in 0 until faded.size) {
                val f = faded[i]
                nearby += NearbyLight(f.localId, f.position, f.params, f.distance, f.rotation, f.lightImage)
            }
            val specs = lightSpecsScratch
            resolveFilamentLightsInto(nearby, specs)
            // Projector pass (design §6, E-3 material pass): prefetch each textured
            // spot's projection texture so the material-side `postLighting` term can
            // bind it when resident. `get` returns null while downloading /
            // decoding / failed and retries on the next sync — the same
            // no-back-off policy as the other binds; a resident texture is a
            // HashMap hit that marks it used-this-frame (eviction protection).
            // Residency is remembered here so the bound-projector resolve below
            // (and the width it needs for PROJECTOR_LOD) costs no second fetch.
            val residentProjectorTextures = residentProjectorTexturesScratch
            residentProjectorTextures.clear()
            var pendingProjectorTextures = false
            if (effectsBudget.allowProjectorPrefetch) {
                for (i in 0 until specs.size) {
                    val tex = resolveFilamentSpotProjectorTextureId(
                        specs[i].projectionTexture,
                        rlvaCameraTextureOverride,
                    ) ?: continue
                    val resident = gpuTextures.get(tex, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                    if (resident != null) {
                        residentProjectorTextures[tex] = resident
                    } else if (!gpuTextures.failed(tex)) {
                        pendingProjectorTextures = true
                    }
                }
            }
            // The bound projector is the FIRST textured spot in selection order
            // (closest-first) whose texture is resident. Its Filament entity is
            // suppressed below — the light IS the material term — and it is
            // excluded from the spot shadow slots: no shadow map exists for a
            // suppressed entity, and the next spots still win shadows.
            val projectorCandidates = projectorCandidatesScratch
            projectorCandidates.clear()
            for (i in 0 until specs.size) {
                val spec = specs[i]
                if (!spec.isSpot) continue
                val effectiveProjectionTexture = resolveFilamentSpotProjectorTextureId(
                    spec.projectionTexture,
                    rlvaCameraTextureOverride,
                ) ?: continue
                val (rotation, scale, image) = projectorInputs[spec.localId] ?: continue
                val effectiveSpec = if (effectiveProjectionTexture == spec.projectionTexture) {
                    spec
                } else {
                    spec.copy(projectionTexture = effectiveProjectionTexture)
                }
                projectorCandidates += ProjectorCandidate(effectiveSpec, image, rotation, scale)
            }
            val maxBoundProjectors = resolveMaxBoundProjectors(
                deviceTier = deviceTier,
                gpuOverloaded = gpuOverloaded,
                batterySaverEnabled = effectiveBatterySaver,
            )
            val selectedProjectors = selectBoundProjectors(
                candidates = projectorCandidates,
                maxProjectors = maxBoundProjectors,
                textureWidth = { residentProjectorTextures[it]?.width },
            )
            val boundProjectorIds = boundProjectorIdsScratch
            boundProjectorIds.clear()
            val boundProjectorTextures = boundProjectorTexturesScratch
            boundProjectorTextures.clear()
            val boundProjectorSrgb = boundProjectorSrgbScratch
            boundProjectorSrgb.clear()
            val activeProjectorsList = ArrayList<SpotProjector>(selectedProjectors.size)
            for (i in selectedProjectors.indices) {
                val proj = selectedProjectors[i]
                val gpuTex = gpuTextures.peekResident(proj.texture, TextureColorSpace.SRGB, allowCompactRgb565 = false)
                val tex = gpuTex?.texture ?: continue
                activeProjectorsList += proj
                boundProjectorIds += proj.localId
                boundProjectorTextures += tex
                boundProjectorSrgb += gpuTex.requiresShaderSrgbDecode
            }
            // Spot shadow slots (design §6, E-3 spot shadows): the ≤ 2 winning
            // spots by projected pixel area, gated on shadowDetail ≥ 2.
            val shadowCandidateSpecs = shadowCandidateSpecsScratch
            shadowCandidateSpecs.clear()
            for (i in 0 until specs.size) {
                val spec = specs[i]
                if (spec.localId !in boundProjectorIds) {
                    shadowCandidateSpecs += spec
                }
            }
            val previousShadowWinners = previousShadowWinnersScratch
            previousShadowWinners.clear()
            for ((localId, casts) in appliedLightShadow) {
                if (casts) previousShadowWinners += localId
            }
            val shadowWinners = selectSpotShadowLights(shadowCandidateSpecs, cam, camAt, effectiveSpotShadowDetail, previousWinners = previousShadowWinners)
            val pointShadowWinners = selectPointShadowLights(
                specs = shadowCandidateSpecs,
                camera = cam,
                cameraAt = camAt,
                maxPointShadows = maxPointShadows,
                previousWinners = previousShadowWinners,
            )
            val visibilityById = lightVisibilityByIdScratch
            visibilityById.clear()
            for (i in 0 until faded.size) {
                val f = faded[i]
                visibilityById[f.localId] = f.visibility
            }
            val keep = keepLightsScratch
            keep.clear()
            for (i in 0 until specs.size) {
                val spec = specs[i]
                // Suppressed: each bound projector's light is the material-side
                // `postLighting` term, not a Filament entity — keeping the entity
                // would double-count it, and dropping the term would leave the
                // spot dark. Skipping it here also leaves it out of `keep`, so
                // the stale sweep below destroys any entity it had.
                if (spec.localId in boundProjectorIds) continue
                keep += spec.localId
                val visibility = visibilityById.getValue(spec.localId)
                val castsShadow = if (spec.isSpot) {
                    spec.localId in shadowWinners
                } else {
                    spec.localId in pointShadowWinners
                }
                val existing = lightEntities[spec.localId]
                val targetShadowMapSize = when {
                    !castsShadow -> 0
                    spec.isSpot -> spotShadowMapSize
                    else -> pointShadowMapSize
                }
                val targetContactShadows = castsShadow && if (spec.isSpot) spotContactShadows else pointContactShadows
                if (existing == null) {
                    lightEntities[spec.localId] = createLightEntity(
                        spec,
                        visibility,
                        castsShadow,
                        targetShadowMapSize,
                        targetContactShadows,
                    )
                    appliedLightSpecs[spec.localId] = spec
                    appliedLightVisibility[spec.localId] = visibility
                    appliedLightShadow[spec.localId] = castsShadow
                    appliedLightShadowMapSize[spec.localId] = targetShadowMapSize
                    appliedLightShadowContactShadows[spec.localId] = targetContactShadows
                } else {
                    val applied = appliedLightSpecs[spec.localId]
                    val specChanged = applied != spec
                    val shadowCasterChanged = appliedLightShadow[spec.localId] != castsShadow
                    val shadowOptionsChanged = castsShadow && (
                        shadowCasterChanged ||
                            appliedLightShadowMapSize[spec.localId] != targetShadowMapSize ||
                            appliedLightShadowContactShadows[spec.localId] != targetContactShadows ||
                            applied?.falloff != spec.falloff
                        )
                    if (specChanged || shadowCasterChanged) {
                        if (shouldRebuildLightEntity(applied?.isSpot, spec.isSpot)) {
                            // No LightManager.setType: a point↔spot flip rebuilds the entity.
                            destroyLightEntity(spec.localId)
                            lightEntities[spec.localId] = createLightEntity(
                                spec,
                                visibility,
                                castsShadow,
                                targetShadowMapSize,
                                targetContactShadows,
                            )
                        } else {
                            val li = lm.getInstance(existing)
                            if (li != 0) {
                                lm.setPosition(li, spec.position.x, spec.position.y, spec.position.z)
                                lm.setColor(li, spec.colorR, spec.colorG, spec.colorB)
                                lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                                lm.setFalloff(li, spec.falloff)
                                if (spec.isSpot) {
                                    val d = spec.direction!!
                                    lm.setDirection(li, d.x, d.y, d.z)
                                    lm.setSpotLightCone(li, spec.spotInner, spec.spotOuter)
                                }
                                if (shadowOptionsChanged) {
                                    val shadowOptions = if (spec.isSpot) {
                                        buildSpotShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                                    } else {
                                        buildPointShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                                    }
                                    lm.setShadowOptions(li, shadowOptions)
                                }
                                if (shadowCasterChanged) {
                                    lm.setShadowCaster(li, castsShadow)
                                }
                            }
                        }
                        appliedLightSpecs[spec.localId] = spec
                        appliedLightVisibility[spec.localId] = visibility
                        appliedLightShadow[spec.localId] = castsShadow
                        appliedLightShadowMapSize[spec.localId] = targetShadowMapSize
                        appliedLightShadowContactShadows[spec.localId] = targetContactShadows
                    } else if (shadowOptionsChanged) {
                        // Shadow budget, scale, or contact-shadow tier changed: update ShadowOptions in place.
                        val li = lm.getInstance(existing)
                        if (li != 0) {
                            val shadowOptions = if (spec.isSpot) {
                                buildSpotShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                            } else {
                                buildPointShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                            }
                            lm.setShadowOptions(li, shadowOptions)
                            if (appliedLightVisibility[spec.localId] != visibility) {
                                lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                                appliedLightVisibility[spec.localId] = visibility
                            }
                        }
                        appliedLightShadowMapSize[spec.localId] = targetShadowMapSize
                        appliedLightShadowContactShadows[spec.localId] = targetContactShadows
                    } else if (appliedLightVisibility[spec.localId] != visibility) {
                        // Fade tick only: the spec is unchanged, only the visibility moved.
                        val li = lm.getInstance(existing)
                        if (li != 0) lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                        appliedLightVisibility[spec.localId] = visibility
                    }
                }
            }
            // Collect first: destroyLightEntity removes from lightEntities, which
            // must not happen while iterating its entries.
            val stale = staleLightsScratch
            stale.clear()
            for (localId in lightEntities.keys) {
                if (localId !in keep) stale += localId
            }
            for (i in 0 until stale.size) destroyLightEntity(stale[i])
            // Bind (or unbind) up to two projectors into every lit material instance —
            // empty list when no textured spot is resident, which clears both terms.
            activeProjectorShadowSlotSize = spotShadowMapSize
            if (activeProjectorsList != activeBoundProjectors) {
                activeBoundProjectors = activeProjectorsList
                activeProjectorFrustums = activeProjectorsList.map { FrustumCuller.fromSpotProjector(it) }
            }
            projectorShadowEnabledThisFrame = ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = activeProjectorsList.isNotEmpty(),
                effectiveSpotShadowDetail = effectiveSpotShadowDetail,
                batterySaverEnabled = effectiveBatterySaver,
                gpuOverloaded = gpuOverloaded,
            )
            val hadActiveProjector = materials.hasActiveProjector
            materials.reproject(
                projectors = activeProjectorsList,
                textures = boundProjectorTextures,
                requiresShaderSrgbDecode = boundProjectorSrgb,
            )
            if (hadActiveProjector != materials.hasActiveProjector) {
                forceSync = true
            }
            if (stats.lights != lightEntities.size) {
                stats = stats.copy(lights = lightEntities.size)
            }
            lightSyncGate.recordSynced(
                sceneVersion = sceneVersion,
                camX = camX,
                camY = camY,
                camZ = camZ,
                targetX = lookX,
                targetY = lookY,
                targetZ = lookZ,
                maxLocalLights = effectiveMaxWorldLocalLights,
                maxLightRangeMeters = effectsBudget.maxLightRangeMeters,
                allowProjectorPrefetch = effectsBudget.allowProjectorPrefetch,
                effectiveSpotShadowDetail = effectiveSpotShadowDetail,
                effectiveBatterySaver = effectiveBatterySaver,
                gpuOverloaded = gpuOverloaded,
                hasPendingProjectorTextures = pendingProjectorTextures,
                spotShadowMapSize = spotShadowMapSize,
                maxPointShadows = maxPointShadows,
                pointShadowMapSize = pointShadowMapSize,
                thermalThrottling = powerLoadPolicy.thermalThrottling,
                dynamicLightRevision = dynamicLightRevision,
                fovYDegrees = effectiveFovDegrees,
                aspect = effectiveAspect,
                stereoPreviewActive = stereoActive,
                cubemapCaptureActive = activeCubemapPose != null,
            )
            clearLightSyncScratch()
        }
    }

    fun clearLightSyncScratch() {
        with(host) {
            lightCandidatesScratch.clear()
            budgetedLightCandidatesScratch.clear()
            fadedLightsScratch.clear()
            nearbyLightsScratch.clear()
            lightSpecsScratch.clear()
            projectorInputsScratch.clear()
            residentProjectorTexturesScratch.clear()
            projectorCandidatesScratch.clear()
            shadowCandidateSpecsScratch.clear()
            previousShadowWinnersScratch.clear()
            lightVisibilityByIdScratch.clear()
            keepLightsScratch.clear()
            staleLightsScratch.clear()
        }
    }

    private fun createLightEntity(
        spec: FilamentLightSpec,
        visibility: Float,
        castsShadow: Boolean,
        shadowMapSize: Int = SPOT_SHADOW_MAP_SIZE_DEFAULT,
        contactShadows: Boolean = false,
    ): Int {
        with(host) {
            val entity = EntityManager.get().create()
            val b = if (spec.isSpot) {
                LightManager.Builder(LightManager.Type.SPOT)
            } else {
                LightManager.Builder(LightManager.Type.POINT)
            }
            b.position(spec.position.x, spec.position.y, spec.position.z)
                .color(spec.colorR, spec.colorG, spec.colorB)
                .intensityCandela(spec.intensityCandela * visibility)
                .falloff(spec.falloff)
                .castShadows(castsShadow)
            if (spec.isSpot) {
                val d = spec.direction!!
                b.direction(d.x, d.y, d.z).spotLightCone(spec.spotInner, spec.spotOuter)
                if (castsShadow) {
                    b.shadowOptions(buildSpotShadowOptions(shadowMapSize, spec.falloff, contactShadows))
                }
            } else if (castsShadow) {
                b.shadowOptions(buildPointShadowOptions(shadowMapSize, spec.falloff, contactShadows))
            }
            b.build(engine, entity)
            scene.addEntity(entity)
            return entity
        }
    }

    fun destroyLightEntity(localId: Long) {
        with(host) {
            val entity = lightEntities.remove(localId) ?: return
            appliedLightSpecs.remove(localId)
            appliedLightVisibility.remove(localId)
            appliedLightShadow.remove(localId)
            appliedLightShadowMapSize.remove(localId)
            appliedLightShadowContactShadows.remove(localId)
            scene.remove(entity)
            lm.destroy(entity)
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
    }
}
