package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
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
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import app.linkpoint.viewer.world.shared.SharedSceneDiagnostics
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.VirtualAccessibilityTarget
import com.google.android.filament.*
import java.util.UUID
import kotlin.math.abs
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
    internal val host: WorldRenderer,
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
                val rawMediaId = o.mediaTextureIds.getOrNull(face.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                val mediaId = resolveResidentMediaTextureId(rawMediaId) {
                    gpuTextures.getResidentMedia(it, TextureColorSpace.SRGB)
                }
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
                fovDegrees = effectiveLodFovDegrees(),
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
                val gpuRiggedFailed = hasFailedGpuRiggedMesh(
                    assetId = assetId,
                    lod = lod,
                    skinJointCount = skinJointCount,
                    maxBones = maxBones,
                    geometryWorker = geometryWorker,
                )
                val useGpu = !gpuRiggedFailed && canUseGpuSkinning(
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
}
