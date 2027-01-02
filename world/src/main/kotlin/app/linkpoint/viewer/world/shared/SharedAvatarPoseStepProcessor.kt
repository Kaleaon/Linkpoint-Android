package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

private fun SharedAvatarPoseCoordinator.resolveEffectiveVisibilityFilter(
    visibilityFilter: AvatarVisibilityFilter?,
    maxAvatarDistanceMeters: Float?,
    isolatedLocalId: Long?,
    ownAvatarId: UUID?,
): AvatarVisibilityFilter = visibilityFilter ?: AvatarVisibilityFilter(
    renderFriendsOnly = false,
    friendAvatarIds = friendAvatarIds,
    maxAvatarDistanceMeters = maxAvatarDistanceMeters,
    isolatedLocalId = isolatedLocalId,
    ownAvatarId = ownAvatarId,
    avatarOverrides = avatarOverrides,
)

internal fun SharedAvatarPoseCoordinator.processAnimesh(
    o: SimObject,
    scene: SceneStore,
    dt: Float,
    nowNanos: Long,
    cameraPos: Vec3?,
    frustumCuller: FrustumCuller?,
    batterySaverEnabled: Boolean,
    governorTier: AdaptiveFrameGovernor.BudgetTier,
    degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
    maxSkinDistanceMeters: Float = SharedAvatarPoseCoordinator.DEFAULT_MAX_SKIN_DISTANCE_METERS,
    crowdFrozen: Boolean = false,
    animeshCullRadiusLookup: ((Long) -> Float?)? = null,
    secondaryVisibility: SecondaryPassVisibilityVolumes? = null,
    ownAvatarId: UUID? = null,
    maxAvatarDistanceMeters: Float? = null,
    isolatedLocalId: Long? = null,
    visibilityFilter: AvatarVisibilityFilter? = null,
) {
    val attachRoot = scene.attachmentRoot(o)
    val ownerAvatar = attachRoot?.let { scene.get(it.parentId) }?.takeIf { it.isAvatar }
    val isWorldAnimesh = ownerAvatar == null
    val effectiveFilter = resolveEffectiveVisibilityFilter(
        visibilityFilter = visibilityFilter,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        ownAvatarId = ownAvatarId,
    )
    val hiddenByVisibilityFilter = !isWorldAnimesh &&
        !effectiveFilter.isWornAttachmentVisible(
            objLocalId = o.localId,
            attachRootLocalId = attachRoot.localId,
            attachmentPoint = attachRoot.attachmentPoint,
            ownerAvatar = ownerAvatar,
            ownerDistanceSq = null,
        )
    if (hiddenByVisibilityFilter) {
        animeshStates[o.localId]?.wasHiddenByVisibilityFilter = true
        return
    }
    val effectiveCrowdFrozen = isWorldAnimesh && crowdFrozen
    val pos = ownerAvatar?.let { scene.interpolatedWorldTransform(it, nowNanos)?.first }
        ?: scene.interpolatedWorldTransform(o, nowNanos)?.first
        ?: o.position
    val isOwnerSelf = ownerAvatar != null && effectiveFilter.isSelfAvatar(ownerAvatar)
    val isOwnerAlwaysRender = ownerAvatar != null && effectiveFilter.isAlwaysRenderAvatar(ownerAvatar.fullId)
    val isOwnerIsolated = ownerAvatar != null && effectiveFilter.isAttachmentIsolated(
        objLocalId = o.localId,
        attachRootLocalId = attachRoot.localId,
        ownerLocalId = ownerAvatar.localId,
    )
    val effectiveMaxSkinDistanceMeters = if (isWorldAnimesh) {
        maxSkinDistanceMeters
    } else {
        resolveEffectiveAvatarMaxSkinDistanceMeters(
            maxSkinDistanceMeters = maxSkinDistanceMeters,
            maxAvatarDistanceMeters = effectiveFilter.normalizedMaxAvatarDistanceMeters,
            isAvatarDistanceExempt = isOwnerSelf || isOwnerIsolated || isOwnerAlwaysRender,
        )
    }
    val maxSkinDistSq = effectiveMaxSkinDistanceMeters * effectiveMaxSkinDistanceMeters
    val camDistSq = distanceSquared(pos, cameraPos)
    val beyondSkinDistance = !isOwnerSelf && cameraPos != null && camDistSq > maxSkinDistSq
    val inMainFrustum: Boolean
    val inSecondaryPass: Boolean
    if (frustumCuller != null) {
        val primRadius = (maxOf(o.scale.x, o.scale.y, o.scale.z) * 0.87f).coerceAtLeast(1.5f)
        val posedRadius = animeshCullRadiusLookup?.invoke(o.localId)
        val radius = if (posedRadius != null && posedRadius.isFinite() && posedRadius > 0f) {
            maxOf(primRadius, posedRadius)
        } else {
            primRadius
        }
        inMainFrustum = frustumCuller.intersectsSphere(pos.x, pos.y, pos.z, radius)
        inSecondaryPass = !inMainFrustum && secondaryVisibility != null &&
            secondaryVisibility.intersectsAny(pos.x, pos.y, pos.z, radius)
    } else {
        inMainFrustum = true
        inSecondaryPass = false
    }
    val isVisibleInAnyPass = inMainFrustum || inSecondaryPass
    val ownerJellyDolled = ownerAvatar != null && states[ownerAvatar.localId]?.jellyDolled == true
    val objAnim = scene.objectAnimation(o.fullId)
    val activeAnimSequences = objAnim?.animationSequences.orEmpty()
    val animRevision = objAnim?.revision ?: -1L
    val animEpoch = scene.animationEpoch
    val st = animeshStates[o.localId]
    val overrides = animeshJointOverrides[o.localId].orEmpty()
    val pelvisOffsetZ = animeshPelvisOffsets[o.localId] ?: 0f
    if (st == null) {
        val player = AnimationPlayer()
        val workspace = AvatarPoseWorkspace()
        val indexedOverrides = IndexedJointPosOverrides.fromMap(overrides)
        val useWorkspaceAnim = !ownerJellyDolled && !effectiveCrowdFrozen && isVisibleInAnyPass && !beyondSkinDistance &&
            animFetcher != null && activeAnimSequences.isNotEmpty()
        if (useWorkspaceAnim) {
            AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
            stepAnimationsInto(player, activeAnimSequences, 0f, workspace, animEpoch)
        }
        val pose = AvatarRig.computeAnimeshPoseInto(
            workspace = workspace,
            indexedJointPosOverrides = indexedOverrides,
            useWorkspaceAnim = useWorkspaceAnim,
            pelvisOffsetZ = pelvisOffsetZ,
        )
        animeshStates[o.localId] = SharedAvatarPoseCoordinator.AnimeshState(
            localId = o.localId,
            pose = pose,
            poseRevision = 1L,
            lastSkinNanos = nowNanos,
            animPlayer = player,
            cachedAnimRevision = animRevision,
            jointPosOverrides = overrides,
            indexedJointPosOverrides = indexedOverrides,
            pelvisOffsetZ = pelvisOffsetZ,
            poseWorkspace = workspace,
            wasInFrustum = inMainFrustum,
            wasBeyondSkinDistance = beyondSkinDistance,
            wasOwnerJellyDolled = ownerJellyDolled,
            isWorldAnimesh = isWorldAnimesh,
            wasCrowdFrozen = effectiveCrowdFrozen,
            cachedAnimationEpoch = animEpoch,
        )
    } else {
        val revealedFromVisibilityFilter = st.wasHiddenByVisibilityFilter
        st.wasHiddenByVisibilityFilter = false
        st.isWorldAnimesh = isWorldAnimesh
        val unfrozen = st.wasCrowdFrozen && !effectiveCrowdFrozen
        st.wasCrowdFrozen = effectiveCrowdFrozen
        if (effectiveCrowdFrozen) {
            st.wasOwnerJellyDolled = ownerJellyDolled
            return
        }
        st.phaseSeconds += dt
        val unJellyDolled = st.wasOwnerJellyDolled && !ownerJellyDolled
        st.wasOwnerJellyDolled = ownerJellyDolled
        if (!isVisibleInAnyPass) {
            st.wasInFrustum = false
            return
        }
        val reenteredFrustum = inMainFrustum && !st.wasInFrustum
        st.wasInFrustum = inMainFrustum
        if (beyondSkinDistance) {
            st.wasBeyondSkinDistance = true
            return
        }
        val reenteredSkinRange = st.wasBeyondSkinDistance
        st.wasBeyondSkinDistance = false
        val animChanged = animRevision != st.cachedAnimRevision || animEpoch != st.cachedAnimationEpoch
        val hasAnims = st.animPlayer.hasTracks() || activeAnimSequences.isNotEmpty()
        val baseCadence = if (hasAnims) SharedAvatarPoseCoordinator.ACTIVE_SKIN_INTERVAL_NS else SharedAvatarPoseCoordinator.IDLE_SKIN_INTERVAL_NS
        val cadence = resolveSkinCadenceNs(
            baseCadenceNs = baseCadence,
            isSelf = false,
            isJellyDolled = ownerJellyDolled,
            camDistSq = camDistSq,
            batterySaverEnabled = batterySaverEnabled,
            governorTier = governorTier,
            secondaryPassOnly = !inMainFrustum,
            degradationPriority = if (isWorldAnimesh) GovernorDegradationPriority.BALANCED else degradationPriority,
        )
        val shouldRecompute = if (ownerJellyDolled) {
            reenteredFrustum || reenteredSkinRange || revealedFromVisibilityFilter || nowNanos - st.lastSkinNanos >= cadence
        } else {
            reenteredFrustum || reenteredSkinRange || revealedFromVisibilityFilter || unJellyDolled || unfrozen ||
                st.overridesDirty || animChanged || nowNanos - st.lastSkinNanos >= cadence
        }
        if (shouldRecompute) {
            st.overridesDirty = false
            st.cachedAnimRevision = animRevision
            st.cachedAnimationEpoch = animEpoch
            val useWorkspaceAnim = !ownerJellyDolled && animFetcher != null && hasAnims
            if (useWorkspaceAnim) {
                AvatarRig.resetWorkspaceLocalRotationsToIdentity(st.poseWorkspace)
                stepAnimationsInto(
                    st.animPlayer,
                    activeAnimSequences,
                    st.phaseSeconds,
                    st.poseWorkspace,
                    animEpoch,
                )
            }
            st.pose = AvatarRig.computeAnimeshPoseInto(
                workspace = st.poseWorkspace,
                indexedJointPosOverrides = st.indexedJointPosOverrides,
                useWorkspaceAnim = useWorkspaceAnim,
                pelvisOffsetZ = st.pelvisOffsetZ,
            )
            st.poseRevision++
            st.lastSkinNanos = nowNanos
        }
    }
}

internal fun SharedAvatarPoseCoordinator.processAvatar(
    o: SimObject,
    precomputedAttachments: List<SimObject>?,
    scene: SceneStore,
    dt: Float,
    nowNanos: Long,
    ownAvatarId: UUID?,
    cameraPos: Vec3?,
    readyAttachmentIds: Set<Long>?,
    pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
    readyAttachmentsVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    materialVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
    pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
    triangleLookup: ((SimObject) -> Int)? = null,
    meshDecodeVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    frustumCuller: FrustumCuller? = null,
    batterySaverEnabled: Boolean = false,
    governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    maxSkinDistanceMeters: Float = SharedAvatarPoseCoordinator.DEFAULT_MAX_SKIN_DISTANCE_METERS,
    degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
    nameLookup: ((SimObject) -> String?)? = null,
    effectiveMaxAvatarComplexity: Int = maxAvatarComplexity,
    exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
    faceCountLookup: ((SimObject) -> Int?)? = null,
    isRiggedLookup: ((SimObject) -> Boolean)? = null,
    crowdCapDemoted: Boolean = false,
    morphCapDemoted: Boolean = false,
    avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
    gpuMorphTargetsSupported: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    secondaryVisibility: SecondaryPassVisibilityVolumes? = null,
    maxAvatarDistanceMeters: Float? = null,
    isolatedLocalId: Long? = null,
    visibilityFilter: AvatarVisibilityFilter? = null,
) {
    val effectiveFilter = resolveEffectiveVisibilityFilter(
        visibilityFilter = visibilityFilter,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        ownAvatarId = ownAvatarId,
    )
    val existing = states[o.localId]
    if (effectiveFilter.isHiddenByFriendsOnly(o, scene)) {
        if (existing != null) {
            existing.wasHiddenByVisibilityFilter = true
            existing.vertexMorphEligible = false
            if (existing.wasPhysicsActive) {
                existing.physicsSolver.reset()
                existing.poseWorkspace.clearPhysicsOffsets()
                existing.wasPhysicsActive = false
                existing.lastPhysicsStepNanos = Long.MIN_VALUE
            }
        }
        return
    }
    val rawWt = scene.interpolatedWorldTransform(o, nowNanos) ?: return
    val appState = scene.avatarAppearance(o.fullId)
    val isSelf = effectiveFilter.isSelfAvatar(o)
    val isAlwaysRender = effectiveFilter.isAlwaysRenderAvatar(o.fullId)
    val isIsolated = effectiveFilter.isAvatarOrAttachmentIsolated(o.localId, scene)
    val (pos, rot) = applySpatialOffset(o.fullId, rawWt.first, rawWt.second, isSelf = isSelf)
    val effectiveMaxSkinDistanceMeters = resolveEffectiveAvatarMaxSkinDistanceMeters(
        maxSkinDistanceMeters = maxSkinDistanceMeters,
        maxAvatarDistanceMeters = effectiveFilter.normalizedMaxAvatarDistanceMeters,
        isAvatarDistanceExempt = isSelf || isIsolated || isAlwaysRender,
    )
    val maxSkinDistSq = effectiveMaxSkinDistanceMeters * effectiveMaxSkinDistanceMeters
    val structuralVer = scene.structuralVersion
    val settingsVer = complexitySettingsCounter.get()
    val poserOverridesVer = if (isSelf) selfPoserOverridesCounter.get() else Long.MIN_VALUE
    val avatarPoserVer = avatarPoserOverridesCounter.get()
    val hasAvatarPoserForAvatar = o.fullId != null && (
        !avatarPoserOverrides[o.fullId].isNullOrEmpty() ||
            !avatarPoserPositionOverrides[o.fullId].isNullOrEmpty()
        )
    val selfLiveFaceVer = if (isSelf) selfLiveFaceOverridesCounter.get() else Long.MIN_VALUE
    val voiceLipSyncVer = voiceLipSyncOverridesCounter.get()
    val voiceOverrideForAvatar = o.fullId?.let { voiceLipSyncOverrides[it] }?.takeUnless { it.isEmpty }
    val hasPbr = baseColorResolver != null || pbrResolver != null
    val effectiveReadyVer = if (readyAttachmentIds == null) SharedAvatarPoseCoordinator.NO_READY_FILTER_VERSION else readyAttachmentsVersion
    val effectiveMatVer = if (!hasPbr) SharedAvatarPoseCoordinator.NO_PBR_VERSION else materialVersion
    val effectiveMeshDecodeVer = if (triangleLookup == null) SharedAvatarPoseCoordinator.NO_MESH_TRIANGLE_VERSION else meshDecodeVersion
    val effectiveBomMeshDecodeVer = if (faceCountLookup == null && isRiggedLookup == null) SharedAvatarPoseCoordinator.NO_MESH_FACE_COUNT_VERSION else meshDecodeVersion
    val effectiveTriangleLookup = triangleLookup ?: SharedAvatarPoseCoordinator.DEFAULT_TRIANGLE_LOOKUP
    val inMainFrustum: Boolean
    val inSecondaryPass: Boolean
    if (isSelf || frustumCuller == null) {
        inMainFrustum = true
        inSecondaryPass = false
    } else {
        val avatarRadius = (o.scale.z.coerceIn(0.8f, 4.0f) * 1.25f).coerceAtLeast(1.8f)
        inMainFrustum = frustumCuller.intersectsSphere(pos.x, pos.y, pos.z, avatarRadius)
        inSecondaryPass = !inMainFrustum && secondaryVisibility != null &&
            secondaryVisibility.intersectsAny(pos.x, pos.y, pos.z, avatarRadius)
    }
    val isVisibleInAnyPass = inMainFrustum || inSecondaryPass
    val secondaryPassOnly = !isSelf && !inMainFrustum && inSecondaryPass

    if (existing == null) {
        val attachments = precomputedAttachments ?: scene.bodyAttachmentsOf(o.localId)
        val hasMeshAttachments = hasAnyMeshAttachment(attachments)
        val hidden = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = attachments,
            readyAttachmentIds = readyAttachmentIds,
            pbrResolver = pbrResolver,
            baseColorResolver = baseColorResolver,
            hasPbrOverrides = if (baseColorResolver != null) { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() } else null,
            faceCountLookup = faceCountLookup,
            pbrFaceVisibleResolver = pbrFaceVisibleResolver,
            isRiggedLookup = isRiggedLookup,
        )
        val override = o.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
        val isFriend = o.fullId != null && o.fullId in friendAvatarIds
        val guard = griefGuard
        val alreadyQuarantined = !isSelf && o.fullId != null && guard?.isAvatarQuarantined(o.fullId) == true
        val evaluatedReport = AvatarComplexity.evaluate(
            avatar = o,
            bodyAttachments = attachments,
            triangleLookup = effectiveTriangleLookup,
            maxComplexity = effectiveMaxAvatarComplexity,
            isSelf = isSelf,
            override = override,
            nameLookup = nameLookup,
            forceJellyDoll = !isSelf && (forceJellyDollNonSelf || alreadyQuarantined),
            wasJellyDolled = false,
            isFriend = isFriend,
            alwaysShowFriends = alwaysShowFriends,
            exemptMaxComplexity = exemptMaxAvatarComplexity,
        )
        val quarantineIncident = if (!isSelf && o.fullId != null && guard != null) {
            guard.recordAvatarComplexity(
                avatarId = o.fullId!!,
                report = evaluatedReport,
                avatarName = nameLookup?.invoke(o),
                position = pos,
                isSelf = false,
            )
        } else {
            null
        }
        val baseReport = if (quarantineIncident != null && !evaluatedReport.isJellyDoll) {
            evaluatedReport.copy(isJellyDoll = true)
        } else {
            evaluatedReport
        }
        val baseJelly = baseReport.isJellyDoll
        val crowdDemoted = !isSelf && !baseJelly && crowdCapDemoted
        val effectiveJelly = !isSelf && (baseJelly || crowdDemoted)
        val report = if (baseReport.isJellyDoll == effectiveJelly) {
            baseReport
        } else {
            baseReport.copy(isJellyDoll = effectiveJelly)
        }
        if (effectiveJelly) {
            val _ = jellyDollStateCounter.incrementAndGet()
        }
        if (isSelf) {
            publishSelfComplexity(report)
        }
        nearbyComplexityDirty = true
        val activeAnimIds = appState?.animations.orEmpty()
        val activeAnimSequences = appState?.animationSequences.orEmpty()
        val initialSpeed = if (o.parentId == 0L && o.motionTimestampNanos > 0L) {
            sqrt(o.velocity.x * o.velocity.x + o.velocity.y * o.velocity.y).coerceAtMost(12f)
        } else {
            0f
        }
        val motionHysteresis = PhysicsLocomotionResolver.RemoteMotionHysteresis()
        val effectiveCollisionPlane = if (o.parentId != 0L) null else o.collisionPlane
        val rawMotion = PhysicsLocomotionResolver.classifyRemoteMotion(
            activeAnimations = activeAnimIds,
            horizontalSpeedMps = initialSpeed,
            collisionPlane = effectiveCollisionPlane,
            avatarWorldPos = pos,
            velocity = o.velocity,
            acceleration = o.acceleration,
            parentId = o.parentId,
            dt = 0f,
            hysteresis = motionHysteresis,
            isInitial = true,
        )
        val motion = resolveSeatedMotion(o, rawMotion)
        val vpBytes = appState?.visualParams ?: SharedAvatarPoseCoordinator.EMPTY_BYTES
        val morph = VisualParams.decode(vpBytes)
        val initialCamDistSq = distanceSquared(pos, cameraPos)
        val initialBeyondSkinDistance = !isSelf && cameraPos != null && initialCamDistSq > maxSkinDistSq
        val player = AnimationPlayer()
        val allowCustomAnims = !report.isJellyDoll && isVisibleInAnyPass && !initialBeyondSkinDistance
        val overrides = avatarJointOverrides[o.localId].orEmpty()
        val indexedOverrides = IndexedJointPosOverrides.fromMap(overrides)
        val pelvisOffsetZ = avatarPelvisOffsets[o.localId] ?: 0f
        val (poser, poserPos) = resolveEffectiveBoneOverrides(o.fullId, isSelf, voiceOverrideForAvatar)
        val hoverZ = VisualParams.effectiveHoverHeightZ(appState?.hoverHeight?.z ?: 0f, morph.shapeHoverZ)
        val scaleZ = o.scale.z
        val animEpoch = scene.animationEpoch
        val localPreviewState = o.fullId?.let(scene::localPreviewAnimationState)
        val localPreviewRevision = localPreviewState?.transportRevision ?: Long.MIN_VALUE
        val workspace = AvatarPoseWorkspace()
        val useWorkspaceAnim = allowCustomAnims && animFetcher != null &&
            (activeAnimIds.isNotEmpty() || activeAnimSequences.isNotEmpty())
        if (useWorkspaceAnim) {
            AvatarRig.writeProceduralLocalRotationsInto(workspace, motion, 0f)
            stepAnimationsInto(player, activeAnimSequences, 0f, workspace, animEpoch, localPreviewState)
        }
        val pose = AvatarRig.computePoseInto(
            workspace = workspace,
            avatarScaleZ = scaleZ,
            hoverZ = hoverZ,
            motion = motion,
            phaseSeconds = 0f,
            shapeMorph = morph,
            poserOverrides = poser,
            poserPositionOverrides = poserPos,
            collisionPlane = effectiveCollisionPlane,
            avatarWorldPos = pos,
            avatarWorldRot = rot,
            indexedJointPosOverrides = indexedOverrides,
            useWorkspaceAnim = useWorkspaceAnim,
            pelvisOffsetZ = pelvisOffsetZ,
        )
        val initialWithinMorphDistance = isSelf || cameraPos == null ||
            RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
                distanceMeters = sqrt(initialCamDistSq),
                isSelf = false,
                currentlyMorphed = false,
                maxDistanceMeters = avatarMorphMaxDistanceMeters,
            )
        val initialMorphEligible = isSelf ||
            (
                inMainFrustum &&
                    !effectiveJelly &&
                    !initialBeyondSkinDistance &&
                    (gpuMorphTargetsSupported || (initialWithinMorphDistance && !morphCapDemoted))
                )
        val initialVertexMorphs = if (initialMorphEligible) {
            morph.vertexMorphs
        } else {
            ClassicVertexMorphWeights.NEUTRAL
        }
        val initialBodyMesh = if (gpuMorphTargetsSupported || initialVertexMorphs.isNeutral) {
            AvatarBodyMesh.COMPACTED_MESH
        } else {
            bodyMorphRebuildCount++
            AvatarBodyMesh.compactedMeshFor(initialVertexMorphs)
        }
        val initialVertexMorphRev = if (initialVertexMorphs.isNeutral) 0L else 1L
        val initialEffectivePhysicsDetail = if (inMainFrustum && !effectiveJelly && !initialBeyondSkinDistance) {
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = avatarPhysicsDetail,
                isSelf = isSelf,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
                camDistSq = initialCamDistSq,
                hasCamera = cameraPos != null,
                deviceTier = deviceTier,
                degradationPriority = degradationPriority,
            )
        } else {
            0f
        }
        val initialPhysicsActive = initialEffectivePhysicsDetail > 1e-4f && morph.physicsProfile.isActive
        val initialPhysicsSolver = AvatarPhysicsSolver()
        if (initialPhysicsActive) {
            stepAvatarPhysicsInto(
                solver = initialPhysicsSolver,
                profile = morph.physicsProfile,
                dt = dt.coerceAtMost(AvatarPhysicsSolver.MAX_FRAME_DT),
                effectiveDetail = initialEffectivePhysicsDetail,
                avatarWorldPos = pos,
                avatarWorldRot = rot,
                pose = pose,
                workspace = workspace,
            )
        }
        states[o.localId] = SharedAvatarPoseCoordinator.AvatarState(
            localId = o.localId,
            fullId = o.fullId,
            lastPos = pos,
            speedMps = initialSpeed,
            motion = motion,
            pose = pose,
            hiddenClassicSlots = hidden,
            poseRevision = 1L,
            lastSkinNanos = nowNanos,
            animPlayer = player,
            cachedVisualParams = vpBytes,
            cachedParamsHash = vpBytes.contentHashCode(),
            cachedHoverZ = hoverZ,
            cachedScaleZ = scaleZ,
            shapeMorph = morph,
            cachedBodyMorphWeights = initialVertexMorphs,
            cachedBodyCompactedMesh = initialBodyMesh,
            vertexMorphRevision = initialVertexMorphRev,
            vertexMorphEligible = initialMorphEligible,
            complexity = report,
            jellyDolled = report.isJellyDoll,
            baseJellyDolled = baseJelly,
            crowdCapJellyDolled = crowdDemoted,
            jointPosOverrides = overrides,
            indexedJointPosOverrides = indexedOverrides,
            pelvisOffsetZ = pelvisOffsetZ,
            poseWorkspace = workspace,
            cachedBomStructuralVersion = structuralVer,
            cachedArcStructuralVersion = structuralVer,
            cachedComplexitySettingsVersion = settingsVer,
            cachedEffectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity,
            cachedExemptMaxAvatarComplexity = exemptMaxAvatarComplexity,
            cachedPoserOverridesVersion = poserOverridesVer,
            cachedAvatarPoserOverridesVersion = avatarPoserVer,
            hadAvatarPoserOverride = hasAvatarPoserForAvatar,
            cachedSelfLiveFaceVersion = selfLiveFaceVer,
            cachedVoiceLipSyncVersion = voiceLipSyncVer,
            hadVoiceLipSyncOverride = voiceOverrideForAvatar != null,
            cachedMaterialVersion = effectiveMatVer,
            cachedReadyAttachmentsVersion = effectiveReadyVer,
            cachedMeshDecodeVersion = effectiveMeshDecodeVer,
            cachedBomMeshDecodeVersion = effectiveBomMeshDecodeVer,
            hasMeshAttachments = hasMeshAttachments,
            wasInFrustum = inMainFrustum,
            wasBeyondSkinDistance = initialBeyondSkinDistance,
            cachedIsSelf = isSelf,
            lastCollisionPlane = effectiveCollisionPlane,
            lastAvatarRot = rot,
            motionHysteresis = motionHysteresis,
            physicsSolver = initialPhysicsSolver,
            cachedPhysicsSettingsVersion = physicsSettingsCounter.get(),
            wasPhysicsActive = initialPhysicsActive,
            lastPhysicsStepNanos = if (initialPhysicsActive) nowNanos else Long.MIN_VALUE,
            cachedAnimationEpoch = animEpoch,
            cachedLocalPreviewRevision = localPreviewRevision,
        )
    } else {
        val revealedFromVisibilityFilter = existing.wasHiddenByVisibilityFilter
        existing.wasHiddenByVisibilityFilter = false
        val wasJellyDolled = existing.jellyDolled
        val readyDirty = (readyAttachmentIds != null && readyAttachmentsVersion < 0L) ||
            effectiveReadyVer != existing.cachedReadyAttachmentsVersion
        val matDirty = (hasPbr && materialVersion < 0L) ||
            effectiveMatVer != existing.cachedMaterialVersion
        val meshDecodeDirty = existing.hasMeshAttachments && (
            (triangleLookup != null && meshDecodeVersion < 0L) ||
                effectiveMeshDecodeVer != existing.cachedMeshDecodeVersion
            )
        val bomMeshDecodeDirty = existing.hasMeshAttachments && (
            ((faceCountLookup != null || isRiggedLookup != null) && meshDecodeVersion < 0L) ||
                effectiveBomMeshDecodeVer != existing.cachedBomMeshDecodeVersion
            )
        val bomDirty = structuralVer != existing.cachedBomStructuralVersion ||
            readyDirty || matDirty || bomMeshDecodeDirty
        val effectiveMaxArcChanged = effectiveMaxAvatarComplexity != existing.cachedEffectiveMaxAvatarComplexity
        val exemptMaxArcChanged = exemptMaxAvatarComplexity != existing.cachedExemptMaxAvatarComplexity
        val arcDirty = structuralVer != existing.cachedArcStructuralVersion ||
            settingsVer != existing.cachedComplexitySettingsVersion ||
            effectiveMaxArcChanged ||
            exemptMaxArcChanged ||
            isSelf != existing.cachedIsSelf ||
            o.fullId != existing.fullId ||
            meshDecodeDirty

        if (bomDirty || arcDirty) {
            val attachments = precomputedAttachments ?: scene.bodyAttachmentsOf(o.localId)
            if (bomDirty) {
                existing.hiddenClassicSlots = AvatarAppearanceResolver.hiddenClassicSlots(
                    attachments = attachments,
                    readyAttachmentIds = readyAttachmentIds,
                    pbrResolver = pbrResolver,
                    baseColorResolver = baseColorResolver,
                    hasPbrOverrides = if (baseColorResolver != null) { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() } else null,
                    faceCountLookup = faceCountLookup,
                    pbrFaceVisibleResolver = pbrFaceVisibleResolver,
                    isRiggedLookup = isRiggedLookup,
                )
                existing.cachedBomStructuralVersion = structuralVer
                existing.cachedReadyAttachmentsVersion = effectiveReadyVer
                existing.cachedMaterialVersion = effectiveMatVer
                existing.cachedBomMeshDecodeVersion = effectiveBomMeshDecodeVer
            }
            if (arcDirty) {
                val override = o.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
                val isFriend = o.fullId != null && o.fullId in friendAvatarIds
                val guard = griefGuard
                val alreadyQuarantined = !isSelf && o.fullId != null && guard?.isAvatarQuarantined(o.fullId) == true
                val evaluatedReport = AvatarComplexity.evaluate(
                    avatar = o,
                    bodyAttachments = attachments,
                    triangleLookup = effectiveTriangleLookup,
                    maxComplexity = effectiveMaxAvatarComplexity,
                    isSelf = isSelf,
                    override = override,
                    nameLookup = nameLookup,
                    forceJellyDoll = !isSelf && (forceJellyDollNonSelf || alreadyQuarantined),
                    wasJellyDolled = existing.baseJellyDolled,
                    isFriend = isFriend,
                    alwaysShowFriends = alwaysShowFriends,
                    exemptMaxComplexity = exemptMaxAvatarComplexity,
                )
                val quarantineIncident = if (!isSelf && o.fullId != null && guard != null) {
                    guard.recordAvatarComplexity(
                        avatarId = o.fullId!!,
                        report = evaluatedReport,
                        avatarName = nameLookup?.invoke(o),
                        position = pos,
                        isSelf = false,
                    )
                } else {
                    null
                }
                val report = if (quarantineIncident != null && !evaluatedReport.isJellyDoll) {
                    evaluatedReport.copy(isJellyDoll = true)
                } else {
                    evaluatedReport
                }
                if (existing.complexity != report) {
                    existing.complexity = report
                    nearbyComplexityDirty = true
                }
                existing.baseJellyDolled = report.isJellyDoll
                existing.hasMeshAttachments = hasAnyMeshAttachment(attachments)
                existing.cachedArcStructuralVersion = structuralVer
                existing.cachedComplexitySettingsVersion = settingsVer
                existing.cachedEffectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity
                existing.cachedExemptMaxAvatarComplexity = exemptMaxAvatarComplexity
                existing.cachedMeshDecodeVersion = effectiveMeshDecodeVer
                existing.cachedIsSelf = isSelf
                if (isSelf) {
                    publishSelfComplexity(report)
                }
            }
        }
        val crowdDemoted = !isSelf && !existing.baseJellyDolled && crowdCapDemoted
        val effectiveJelly = !isSelf && (existing.baseJellyDolled || crowdDemoted)
        existing.crowdCapJellyDolled = crowdDemoted
        existing.jellyDolled = effectiveJelly
        existing.complexity?.let { rep ->
            if (rep.isJellyDoll != effectiveJelly) {
                existing.complexity = rep.copy(isJellyDoll = effectiveJelly)
                nearbyComplexityDirty = true
            }
        }
        if (effectiveJelly != wasJellyDolled) {
            val _ = jellyDollStateCounter.incrementAndGet()
        }
        val unJellyDolled = wasJellyDolled && !existing.jellyDolled

        existing.fullId = o.fullId
        val instantSpeed = if (o.parentId == 0L && o.motionTimestampNanos > 0L) {
            sqrt(o.velocity.x * o.velocity.x + o.velocity.y * o.velocity.y)
        } else {
            val dx = pos.x - existing.lastPos.x
            val dy = pos.y - existing.lastPos.y
            if (dt > 1e-4f) sqrt(dx * dx + dy * dy) / dt else 0f
        }
        existing.speedMps = existing.speedMps * 0.78f + instantSpeed.coerceAtMost(12f) * 0.22f
        existing.lastPos = pos

        val vpBytes = appState?.visualParams ?: SharedAvatarPoseCoordinator.EMPTY_BYTES
        var morphChanged = false
        if (vpBytes !== existing.cachedVisualParams) {
            val previousVp = existing.cachedVisualParams
            existing.cachedVisualParams = vpBytes
            val vpHash = vpBytes.contentHashCode()
            if (vpHash != existing.cachedParamsHash || !vpBytes.contentEquals(previousVp)) {
                existing.cachedParamsHash = vpHash
                existing.shapeMorph = VisualParams.decode(vpBytes)
                existing.physicsSolver.reset()
                existing.poseWorkspace.clearPhysicsOffsets()
                existing.lastPhysicsStepNanos = Long.MIN_VALUE
                morphChanged = true
            }
        }

        val hoverZ = VisualParams.effectiveHoverHeightZ(
            appState?.hoverHeight?.z ?: 0f,
            existing.shapeMorph.shapeHoverZ,
        )
        val hoverChanged = abs(hoverZ - existing.cachedHoverZ) > 1e-4f
        if (hoverChanged) {
            existing.cachedHoverZ = hoverZ
        }

        val scaleZ = o.scale.z
        val scaleChanged = abs(scaleZ - existing.cachedScaleZ) > 1e-4f
        if (scaleChanged) {
            existing.cachedScaleZ = scaleZ
        }

        val activeAnimIds = appState?.animations.orEmpty()
        val activeAnimSequences = appState?.animationSequences.orEmpty()
        val plane = if (o.parentId != 0L) null else o.collisionPlane
        val rawMotion = PhysicsLocomotionResolver.classifyRemoteMotion(
            activeAnimations = activeAnimIds,
            horizontalSpeedMps = existing.speedMps,
            collisionPlane = plane,
            avatarWorldPos = pos,
            velocity = o.velocity,
            acceleration = o.acceleration,
            parentId = o.parentId,
            dt = dt,
            hysteresis = existing.motionHysteresis,
            isInitial = false,
        )
        val motion = resolveSeatedMotion(o, rawMotion)
        val motionChanged = motion != existing.motion
        val planeChanged = plane != existing.lastCollisionPlane
        val isSlopedPlane = plane != null && (abs(plane.x) > 1e-4f || abs(plane.y) > 1e-4f)
        val rotChangedOnSlope = isSlopedPlane && rot != existing.lastAvatarRot
        existing.motion = motion
        existing.lastCollisionPlane = plane
        existing.lastAvatarRot = rot
        existing.phaseSeconds += dt

        if (!isSelf && !isVisibleInAnyPass) {
            existing.wasInFrustum = false
            existing.vertexMorphEligible = false
            if (existing.wasPhysicsActive) {
                existing.physicsSolver.reset()
                existing.poseWorkspace.clearPhysicsOffsets()
                existing.wasPhysicsActive = false
                existing.lastPhysicsStepNanos = Long.MIN_VALUE
            }
            return
        }
        val reenteredFrustum = inMainFrustum && !existing.wasInFrustum
        existing.wasInFrustum = inMainFrustum

        val isJelly = existing.jellyDolled && !isSelf
        if (isJelly) {
            existing.vertexMorphEligible = false
            if (existing.wasPhysicsActive) {
                existing.physicsSolver.reset()
                existing.poseWorkspace.clearPhysicsOffsets()
                existing.wasPhysicsActive = false
                existing.lastPhysicsStepNanos = Long.MIN_VALUE
            }
            return
        }

        val camDistSq = distanceSquared(pos, cameraPos)
        if (!isSelf && cameraPos != null && camDistSq > maxSkinDistSq) {
            existing.wasBeyondSkinDistance = true
            existing.vertexMorphEligible = false
            if (existing.wasPhysicsActive) {
                existing.physicsSolver.reset()
                existing.poseWorkspace.clearPhysicsOffsets()
                existing.wasPhysicsActive = false
                existing.lastPhysicsStepNanos = Long.MIN_VALUE
            }
            return
        }
        val reenteredSkinRange = existing.wasBeyondSkinDistance
        existing.wasBeyondSkinDistance = false

        if (secondaryPassOnly) {
            existing.vertexMorphEligible = false
        } else {
            val currentlyMorphed = existing.vertexMorphEligible && !existing.cachedBodyMorphWeights.isNeutral
            val withinMorphDistance = isSelf || cameraPos == null ||
                RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
                    distanceMeters = sqrt(camDistSq),
                    isSelf = false,
                    currentlyMorphed = currentlyMorphed,
                    maxDistanceMeters = avatarMorphMaxDistanceMeters,
                )
            val morphAllowed = isSelf || gpuMorphTargetsSupported || (withinMorphDistance && !morphCapDemoted)
            existing.vertexMorphEligible = morphAllowed
            val targetMorphWeights = if (morphAllowed) {
                existing.shapeMorph.vertexMorphs
            } else {
                ClassicVertexMorphWeights.NEUTRAL
            }
            if (targetMorphWeights != existing.cachedBodyMorphWeights) {
                existing.cachedBodyMorphWeights = targetMorphWeights
                existing.cachedBodyCompactedMesh = if (gpuMorphTargetsSupported || targetMorphWeights.isNeutral) {
                    AvatarBodyMesh.COMPACTED_MESH
                } else {
                    bodyMorphRebuildCount++
                    AvatarBodyMesh.compactedMeshFor(targetMorphWeights)
                }
                existing.vertexMorphRevision++
            } else if (!gpuMorphTargetsSupported &&
                !targetMorphWeights.isNeutral &&
                existing.cachedBodyCompactedMesh === AvatarBodyMesh.COMPACTED_MESH
            ) {
                bodyMorphRebuildCount++
                existing.cachedBodyCompactedMesh = AvatarBodyMesh.compactedMeshFor(targetMorphWeights)
                existing.vertexMorphRevision++
            } else if (gpuMorphTargetsSupported && existing.cachedBodyCompactedMesh !== AvatarBodyMesh.COMPACTED_MESH) {
                existing.cachedBodyCompactedMesh = AvatarBodyMesh.COMPACTED_MESH
            }
        }

        val hasCustomAnims = existing.animPlayer.hasTracks() ||
            activeAnimIds.isNotEmpty() ||
            activeAnimSequences.isNotEmpty()
        val isActive = motion != AvatarMotionPose.STAND || hasCustomAnims
        val baseCadence = when {
            isSelf && isActive && batterySaverEnabled -> SharedAvatarPoseCoordinator.SELF_BATTERY_SAVER_SKIN_INTERVAL_NS
            isSelf && isActive -> SharedAvatarPoseCoordinator.SELF_ACTIVE_SKIN_INTERVAL_NS
            isActive -> SharedAvatarPoseCoordinator.ACTIVE_SKIN_INTERVAL_NS
            else -> SharedAvatarPoseCoordinator.IDLE_SKIN_INTERVAL_NS
        }
        val cadence = resolveSkinCadenceNs(
            baseCadenceNs = baseCadence,
            isSelf = isSelf,
            isJellyDolled = false,
            camDistSq = camDistSq,
            batterySaverEnabled = batterySaverEnabled,
            governorTier = governorTier,
            secondaryPassOnly = secondaryPassOnly,
            degradationPriority = degradationPriority,
        )
        val physicsVer = physicsSettingsCounter.get()
        val physicsSettingsDirty = physicsVer != existing.cachedPhysicsSettingsVersion
        val effectivePhysicsDetail = if (secondaryPassOnly) {
            0f
        } else {
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = avatarPhysicsDetail,
                isSelf = isSelf,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
                camDistSq = camDistSq,
                hasCamera = cameraPos != null,
                deviceTier = deviceTier,
                degradationPriority = degradationPriority,
            )
        }
        val physicsProfile = existing.shapeMorph.physicsProfile
        val physicsActive = effectivePhysicsDetail > 1e-4f && physicsProfile.isActive
        val physicsTransitionedOff = !physicsActive && existing.wasPhysicsActive
        if (!physicsActive) {
            existing.physicsSolver.reset()
            existing.poseWorkspace.clearPhysicsOffsets()
            existing.lastPhysicsStepNanos = Long.MIN_VALUE
        }
        val physicsNeedsRecompute = physicsTransitionedOff || (physicsActive && physicsSettingsDirty)

        val animEpoch = scene.animationEpoch
        val animEpochChanged = animEpoch != existing.cachedAnimationEpoch
        val localPreviewState = o.fullId?.let(scene::localPreviewAnimationState)
        val localPreviewRevision = localPreviewState?.transportRevision ?: Long.MIN_VALUE
        val localPreviewDirty = localPreviewRevision != existing.cachedLocalPreviewRevision
        val poserOverridesDirty = isSelf && poserOverridesVer != existing.cachedPoserOverridesVersion
        val avatarPoserDirty = avatarPoserVer != existing.cachedAvatarPoserOverridesVersion &&
            (hasAvatarPoserForAvatar || existing.hadAvatarPoserOverride)
        val selfLiveFaceDirty = isSelf && selfLiveFaceVer != existing.cachedSelfLiveFaceVersion
        val voiceLipSyncDirty = voiceLipSyncVer != existing.cachedVoiceLipSyncVersion &&
            (voiceOverrideForAvatar != null || existing.hadVoiceLipSyncOverride)
        val shouldRecompute = reenteredFrustum || reenteredSkinRange || unJellyDolled ||
            revealedFromVisibilityFilter ||
            motionChanged || morphChanged || hoverChanged || scaleChanged || planeChanged ||
            rotChangedOnSlope || existing.overridesDirty || poserOverridesDirty ||
            avatarPoserDirty || selfLiveFaceDirty || voiceLipSyncDirty ||
            physicsNeedsRecompute || animEpochChanged || localPreviewDirty ||
            nowNanos - existing.lastSkinNanos >= cadence

        if (shouldRecompute) {
            existing.overridesDirty = false
            existing.cachedPhysicsSettingsVersion = physicsVer
            existing.cachedAnimationEpoch = animEpoch
            existing.cachedLocalPreviewRevision = localPreviewRevision
            if (physicsActive) {
                if (reenteredFrustum || reenteredSkinRange || unJellyDolled || revealedFromVisibilityFilter || !existing.wasPhysicsActive) {
                    existing.physicsSolver.reset()
                    existing.lastPhysicsStepNanos = Long.MIN_VALUE
                }
                val physicsDt = resolvePhysicsStepDt(existing.lastPhysicsStepNanos, nowNanos, dt)
                stepAvatarPhysicsInto(
                    solver = existing.physicsSolver,
                    profile = physicsProfile,
                    dt = physicsDt,
                    effectiveDetail = effectivePhysicsDetail,
                    avatarWorldPos = pos,
                    avatarWorldRot = rot,
                    pose = existing.pose,
                    workspace = existing.poseWorkspace,
                )
                existing.lastPhysicsStepNanos = nowNanos
            }
            existing.wasPhysicsActive = physicsActive
            if (isSelf) {
                existing.cachedPoserOverridesVersion = poserOverridesVer
                existing.cachedSelfLiveFaceVersion = selfLiveFaceVer
            }
            existing.cachedAvatarPoserOverridesVersion = avatarPoserVer
            existing.hadAvatarPoserOverride = hasAvatarPoserForAvatar
            existing.cachedVoiceLipSyncVersion = voiceLipSyncVer
            existing.hadVoiceLipSyncOverride = voiceOverrideForAvatar != null
            val useWorkspaceAnim = animFetcher != null && hasCustomAnims
            if (useWorkspaceAnim) {
                AvatarRig.writeProceduralLocalRotationsInto(
                    existing.poseWorkspace,
                    motion,
                    existing.phaseSeconds,
                )
                stepAnimationsInto(
                    existing.animPlayer,
                    activeAnimSequences,
                    existing.phaseSeconds,
                    existing.poseWorkspace,
                    animEpoch,
                    localPreviewState,
                )
            }
            val (poser, poserPos) = resolveEffectiveBoneOverrides(o.fullId, isSelf, voiceOverrideForAvatar)
            existing.pose = AvatarRig.computePoseInto(
                workspace = existing.poseWorkspace,
                avatarScaleZ = scaleZ,
                hoverZ = hoverZ,
                motion = motion,
                phaseSeconds = existing.phaseSeconds,
                shapeMorph = existing.shapeMorph,
                poserOverrides = poser,
                poserPositionOverrides = poserPos,
                collisionPlane = plane,
                avatarWorldPos = pos,
                avatarWorldRot = rot,
                indexedJointPosOverrides = existing.indexedJointPosOverrides,
                useWorkspaceAnim = useWorkspaceAnim,
                pelvisOffsetZ = existing.pelvisOffsetZ,
            )
            existing.poseRevision++
            existing.lastSkinNanos = nowNanos
        }
    }
}

internal fun SharedAvatarPoseCoordinator.stepAnimationsInto(
    player: AnimationPlayer,
    animSequences: List<Pair<UUID, Int>>,
    nowSec: Float,
    workspace: AvatarPoseWorkspace,
    sequenceEpoch: Long,
    localPreviewState: app.linkpoint.core.scene.LocalPreviewAnimState? = null,
) {
    if (animFetcher == null) return
    player.syncActiveSequenced(animSequences, nowSec, sequenceEpoch = sequenceEpoch)
    player.syncLocalPreviewState(localPreviewState)
    if (!player.hasTracks()) return
    val _ = player.evaluateInto(nowSec, workspace, resolveAnim)
}
