package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_PBR
import app.linkpoint.viewer.world.WorldRenderer.Companion.WHITE_APPEARANCE
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.baseTextureUsageForFace
import app.linkpoint.viewer.world.shared.canPackTransmissionThicknessTransforms
import app.linkpoint.viewer.world.shared.isKnownAlphaMaskedFace
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import com.google.android.filament.*
import java.util.UUID

internal fun WorldRendererSceneSyncDelegate.computeLocalHalfExtents(faces: List<GpuFace>): Vec3 {
    with(host) {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (f in faces) {
            val ctr = f.bounds.center
            val h = f.bounds.halfExtent
            minX = minOf(minX, ctr[0] - h[0])
            minY = minOf(minY, ctr[1] - h[1])
            minZ = minOf(minZ, ctr[2] - h[2])
            maxX = maxOf(maxX, ctr[0] + h[0])
            maxY = maxOf(maxY, ctr[1] + h[1])
            maxZ = maxOf(maxZ, ctr[2] + h[2])
        }
        return Vec3(
            ((maxX - minX) * 0.5f).coerceAtLeast(0.02f),
            ((maxY - minY) * 0.5f).coerceAtLeast(0.02f),
            ((maxZ - minZ) * 0.5f).coerceAtLeast(0.02f),
        )
    }
}

private fun effectiveStaticInstanceScale(o: SimObject): Vec3 = if (o.isAvatar) {
    val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
    Vec3(hScale, hScale, hScale)
} else {
    o.scale
}

private fun WorldRendererSceneSyncDelegate.buildStaticCandidateFingerprint(
    o: SimObject,
    localHalfExtents: Vec3,
    distMeters: Float,
    sig: Int,
    meshLod: String?,
    castShadows: Boolean,
    tierPolicy: RenderTierPolicy,
    allowLitBlend: Boolean,
    allowTwoPassBlend: Boolean,
    pbrMaterialVersion: Long,
    legacyMaterialVersion: Long,
): StaticCandidateFingerprintPlan = with(host) {
    computeStaticCandidateFingerprintPlan(
        scale = effectiveStaticInstanceScale(o),
        localHalfExtents = localHalfExtents,
        distMeters = distMeters,
        maxTextureDimension = textureFetcherRef.maxDimension,
        sig = sig,
        meshLod = meshLod,
        castShadows = castShadows,
        tierPolicy = tierPolicy,
        budget = currentBudget,
        allowLitBlend = allowLitBlend,
        allowTwoPassBlend = allowTwoPassBlend,
        pbrMaterialVersion = pbrMaterialVersion,
        legacyMaterialVersion = legacyMaterialVersion,
        localProbeId = resolveObjectLocalProbeId(o, hud = false),
        allowLitRefraction = isLitRefractionAllowed(),
    )
}

internal fun WorldRendererSceneSyncDelegate.tryReuseCachedStaticInstanceCandidate(
    candidate: SceneDrawCandidate,
    distMeters: Float,
    sig: Int,
    meshLod: String?,
    castShadows: Boolean,
    tierPolicy: RenderTierPolicy,
    allowLitBlend: Boolean,
    allowTwoPassBlend: Boolean,
    pbrMaterialVersion: Long,
    legacyMaterialVersion: Long,
): PendingStaticInstance? {
    with(host) {
        val o = candidate.obj
        val existingCached = preparedStaticCandidateCache.peek(o.localId) ?: return null
        val plan = buildStaticCandidateFingerprint(
            o = o,
            localHalfExtents = existingCached.localHalfExtents,
            distMeters = distMeters,
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            tierPolicy = tierPolicy,
            allowLitBlend = allowLitBlend,
            allowTwoPassBlend = allowTwoPassBlend,
            pbrMaterialVersion = pbrMaterialVersion,
            legacyMaterialVersion = legacyMaterialVersion,
        )
        val cached = preparedStaticCandidateCache.getIfValid(o.localId, plan.fingerprint) {
            it.faces.isNotEmpty() && it.materialInstances.all { mi -> safeMaterialNativeObject(mi) != 0L }
        } ?: return null
        return PendingStaticInstance(
            candidate = candidate,
            distMeters = distMeters,
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            faces = cached.faces,
            materialInstances = cached.materialInstances,
            faceColors = cached.faceColors,
            shaderPaths = cached.shaderPaths,
            referencedTextures = cached.referencedTextures,
            hasPreviewMip = false,
            localHalfExtents = cached.localHalfExtents,
            geomKind = cached.geomKind,
            assetStr = cached.assetStr,
            batchKey = StaticInstancingPolicy.withSpatialCell(
                key = cached.batchKey,
                pos = candidate.pos,
                scale = effectiveStaticInstanceScale(o),
                localHalfExtents = cached.localHalfExtents,
            ),
            reusedFromCache = true,
            usesSecondaryMaterialMaps = cached.usesSecondaryMaterialMaps,
        )
    }
}

internal fun WorldRendererSceneSyncDelegate.resolveOrPrepareStaticInstanceCandidate(
    candidate: SceneDrawCandidate,
    distMeters: Float,
    sig: Int,
    meshLod: String?,
    castShadows: Boolean,
    faces: List<GpuFace>,
    geomKind: String,
    assetStr: String?,
    tierPolicy: RenderTierPolicy,
    allowLitBlend: Boolean,
    allowTwoPassBlend: Boolean,
    pbrMaterialVersion: Long,
    legacyMaterialVersion: Long,
): PendingStaticInstance? {
    with(host) {
        if (faces.isEmpty()) return null
        val o = candidate.obj
        val existingCached = preparedStaticCandidateCache.peek(o.localId)
        val localHalfExtents = if (existingCached != null && existingCached.faces == faces) {
            existingCached.localHalfExtents
        } else {
            computeLocalHalfExtents(faces)
        }
        val plan = buildStaticCandidateFingerprint(
            o = o,
            localHalfExtents = localHalfExtents,
            distMeters = distMeters,
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            tierPolicy = tierPolicy,
            allowLitBlend = allowLitBlend,
            allowTwoPassBlend = allowTwoPassBlend,
            pbrMaterialVersion = pbrMaterialVersion,
            legacyMaterialVersion = legacyMaterialVersion,
        )
        val cached = preparedStaticCandidateCache.getIfValid(o.localId, plan.fingerprint) {
            it.faces == faces && it.materialInstances.all { mi -> safeMaterialNativeObject(mi) != 0L }
        }
        if (cached != null) {
            return PendingStaticInstance(
                candidate = candidate,
                distMeters = distMeters,
                sig = sig,
                meshLod = meshLod,
                castShadows = castShadows,
                faces = cached.faces,
                materialInstances = cached.materialInstances,
                faceColors = cached.faceColors,
                shaderPaths = cached.shaderPaths,
                referencedTextures = cached.referencedTextures,
                hasPreviewMip = false,
                localHalfExtents = cached.localHalfExtents,
                geomKind = cached.geomKind,
                assetStr = cached.assetStr,
                batchKey = StaticInstancingPolicy.withSpatialCell(
                    key = cached.batchKey,
                    pos = candidate.pos,
                    scale = effectiveStaticInstanceScale(o),
                    localHalfExtents = cached.localHalfExtents,
                ),
                reusedFromCache = true,
                usesSecondaryMaterialMaps = cached.usesSecondaryMaterialMaps,
            )
        }
        return prepareStaticInstanceCandidate(
            candidate = candidate,
            distMeters = distMeters,
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            faces = faces,
            geomKind = geomKind,
            assetStr = assetStr,
            localHalfExtents = localHalfExtents,
            targetDim = plan.targetDim,
            fingerprint = plan.fingerprint,
        )
    }
}

private class StaticFaceSecondaryMapPlan(
    val normalId: UUID?,
    val mrId: UUID?,
    val occlusionId: UUID?,
    val emissiveId: UUID?,
    val specularId: UUID?,
    val specularColorId: UUID?,
    val specularMode: SpecularChannelMode,
    val staticExtPlan: ExtendedPbrPlan,
    val allowExtendedPbrPasses: Boolean,
    val transmissionId: UUID?,
    val thicknessId: UUID?,
    val usesSecondaryMaterialMaps: Boolean,
)

private fun WorldRendererSceneSyncDelegate.resolveStaticFaceSecondaryMapPlan(
    o: SimObject,
    app: FaceAppearance?,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
    fingerprint: StaticCandidateInputFingerprint,
): StaticFaceSecondaryMapPlan {
    val allowSecondaryMaps = fingerprint.allowSecondaryMaps
    val candidateNormalId = AvatarAppearanceResolver.resolveSecondaryTexture(
        resolveEffectiveNormalTextureId(pbr, legacyMat, null),
        hasOwnerAvatar = false,
    )
    val normalId = if (allowSecondaryMaps) candidateNormalId else null
    val candidateMrId = AvatarAppearanceResolver.resolveSecondaryTexture(
        resolveEffectiveMrOrSpecTextureId(pbr, legacyMat, null, hud = false),
        hasOwnerAvatar = false,
    )
    val mrId = if (allowSecondaryMaps) candidateMrId else null
    val candidateOcclusionId = AvatarAppearanceResolver.resolveSecondaryTexture(
        effectiveSlotTexture(pbr, TextureSlot.OCCLUSION, null),
        hasOwnerAvatar = false,
    )
    val occlusionId = if (allowSecondaryMaps) candidateOcclusionId else null
    val candidateEmissiveId = AvatarAppearanceResolver.resolveSecondaryTexture(
        effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, null),
        hasOwnerAvatar = false,
    )
    val emissiveId = if (allowSecondaryMaps) candidateEmissiveId else null
    val candidateSpecularId = AvatarAppearanceResolver.resolveSecondaryTexture(
        pbr?.specularTextureId,
        hasOwnerAvatar = false,
    )
    val specularId = if (allowSecondaryMaps) candidateSpecularId else null
    val candidateSpecularColorId = AvatarAppearanceResolver.resolveSecondaryTexture(
        pbr?.specularColorTextureId,
        hasOwnerAvatar = false,
    )
    val specularColorId = if (allowSecondaryMaps) candidateSpecularColorId else null
    val specularMode = if (pbr != null && allowSecondaryMaps) {
        SpecularChannelMode.derive(
            specularTextureId = specularId,
            specularTextureTransform = pbr.specularTextureTransform,
            specularColorTextureId = specularColorId,
            specularColorTextureTransform = pbr.specularColorTextureTransform,
        )
    } else {
        SpecularChannelMode.NONE
    }
    val candidateExtPlan = resolveExtendedPbrPlan(
        pbr = pbr,
        mediaId = null,
        allowSecondaryMaps = true,
        allowExtendedPbr = fingerprint.allowExtendedPbr,
    ) { id -> AvatarAppearanceResolver.resolveSecondaryTexture(id, hasOwnerAvatar = false) }
    val staticExtPlan = if (allowSecondaryMaps) candidateExtPlan else ExtendedPbrPlan()
    val allowExtendedPbrPasses = host.resolveExtendedPbrPassesAllowed(o, hud = false)
    val canUseRefractionMaps = fingerprint.allowScreenSpaceRefraction && allowExtendedPbrPasses
    val candidateTransmissionId = if (canUseRefractionMaps && pbr != null && pbr.transmissionFactor > 0f) {
        AvatarAppearanceResolver.resolveSecondaryTexture(
            pbr.transmissionTextureId,
            hasOwnerAvatar = false,
        )
    } else {
        null
    }
    val candidateThicknessId = if (canUseRefractionMaps && pbr != null && pbr.transmissionFactor > 0f) {
        AvatarAppearanceResolver.resolveSecondaryTexture(
            pbr.thicknessTextureId,
            hasOwnerAvatar = false,
        )
    } else {
        null
    }
    val hasLegacyBump = resolveEffectiveLegacyBumpiness(
        pbr = pbr,
        legacyMaterial = legacyMat,
        bumpiness = app?.bumpiness ?: LegacySurfaceMaterial.BUMP_NONE,
        hud = false,
        allowSecondaryMaps = true,
    ) != LegacySurfaceMaterial.BUMP_NONE
    val usesSecondary = candidateNormalId != null ||
        candidateMrId != null ||
        candidateOcclusionId != null ||
        candidateEmissiveId != null ||
        candidateSpecularId != null ||
        candidateSpecularColorId != null ||
        candidateExtPlan.hasAnyId ||
        candidateTransmissionId != null ||
        candidateThicknessId != null ||
        hasLegacyBump
    return StaticFaceSecondaryMapPlan(
        normalId = normalId,
        mrId = mrId,
        occlusionId = occlusionId,
        emissiveId = emissiveId,
        specularId = specularId,
        specularColorId = specularColorId,
        specularMode = specularMode,
        staticExtPlan = staticExtPlan,
        allowExtendedPbrPasses = allowExtendedPbrPasses,
        transmissionId = if (allowSecondaryMaps) candidateTransmissionId else null,
        thicknessId = if (allowSecondaryMaps) candidateThicknessId else null,
        usesSecondaryMaterialMaps = usesSecondary,
    )
}

private fun WorldRendererSceneSyncDelegate.prepareStaticInstanceCandidate(
    candidate: SceneDrawCandidate,
    distMeters: Float,
    sig: Int,
    meshLod: String?,
    castShadows: Boolean,
    faces: List<GpuFace>,
    geomKind: String,
    assetStr: String?,
    localHalfExtents: Vec3,
    targetDim: Int,
    fingerprint: StaticCandidateInputFingerprint,
): PendingStaticInstance? {
    with(host) {
        if (faces.isEmpty()) return null
        val o = candidate.obj
        val geometryKey = resolveStaticGeometryKey(o, meshLod) ?: return null
        val allowSecondaryMaps = fingerprint.allowSecondaryMaps
        val secondaryTargetMaxDimension = fingerprint.secondaryTargetMaxDimension
        val allowLitBlend = fingerprint.allowLitBlend
        val prioTier = if (distMeters <= 36f) PriorityTextureLoadQueue.TIER_WORLD_NEAR else PriorityTextureLoadQueue.TIER_WORLD_DISTANT
        val materialInstances = ArrayList<MaterialInstance>(faces.size)
        val faceColors = FloatArray(faces.size * 4) { 1f }
        val shaderPaths = Array(faces.size) { "uninitialized" }
        val referencedTextures = HashSet<UUID>()
        var hasPreviewMip = false
        var hasUnresolvedPbrMaterial = false
        var hasUnresolvedLegacyMaterial = false
        var usesSecondaryMaterialMaps = false
        var matSig = faces.size
        if (o.isAvatar) {
            val jellyRgba = AvatarComplexity.jellyDollColor(o.fullId ?: UUID(0, o.localId))
            val mi: MaterialInstance
            val shaderLabel: String
            if (litMaterialSupported) {
                mi = materials.faceLit(WHITE_APPEARANCE, null, AVATAR_SKIN_PBR)
                shaderLabel = "prim_lit"
            } else {
                mi = materials.face(WHITE_APPEARANCE, null, blend = false, lighting, outputLinear = postProcessingSupported)
                shaderLabel = "prim"
            }
            val miHandle = safeMaterialNativeObject(mi)
            for (i in faces.indices) {
                val colorBase = i * 4
                faceColors[colorBase] = jellyRgba[0]
                faceColors[colorBase + 1] = jellyRgba[1]
                faceColors[colorBase + 2] = jellyRgba[2]
                faceColors[colorBase + 3] = 1f
                materialInstances += mi
                shaderPaths[i] = shaderLabel
                matSig = matSig * 31 + miHandle.hashCode()
                matSig = matSig * 31 + shaderLabel.hashCode()
            }
        } else {
            for ((i, f) in faces.withIndex()) {
                val app = faceApp(o, f)
                val pbrId = o.materialIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                val pbr = resolvePbr(o, f)
                if (pbrId != null && !isMaterialResolved(pbrId)) {
                    hasUnresolvedPbrMaterial = true
                }
                val legacyId = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID }
                val legacyMat = resolveLegacyMaterial(o, f.faceIndex, app)
                if (legacyId != null && legacyMaterialFetcher != null && legacyMat == null) {
                    hasUnresolvedLegacyMaterial = true
                }
                val faceTexId = if (app?.hasTexture == true) app.textureId else null
                val rawEffectiveId = effectiveBaseColorTexture(pbr, faceTexId, null)
                val resolvedBase = AvatarAppearanceResolver.resolveFaceTexture(rawEffectiveId, hasOwnerAvatar = false)
                val rawFaceAlpha = app?.color?.getOrElse(3) { 1f } ?: 1f
                val faceAlpha = if (pbr != null) {
                    (rawFaceAlpha * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
                } else {
                    rawFaceAlpha
                }
                val staticHidden = WorldRenderOptimization.shouldHideTransparentFace(
                    hud = false,
                    isInvisibleTexture = resolvedBase.isInvisible,
                    alpha = faceAlpha,
                    isBom = resolvedBase.isBom,
                    pbrAlphaMode = pbr?.alphaMode,
                    textureFullyTransparent = false,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                )
                val mi: MaterialInstance
                val shaderLabel: String
                if (staticHidden) {
                    mi = hiddenFaceMaterial()
                    shaderLabel = "hidden"
                } else {
                    val effectiveId = resolvedBase.textureId
                    val secondaryPlan = resolveStaticFaceSecondaryMapPlan(
                        o = o,
                        app = app,
                        pbr = pbr,
                        legacyMat = legacyMat,
                        fingerprint = fingerprint,
                    )
                    if (secondaryPlan.usesSecondaryMaterialMaps) {
                        usesSecondaryMaterialMaps = true
                    }
                    val normalId = secondaryPlan.normalId
                    val mrId = secondaryPlan.mrId
                    val occlusionId = secondaryPlan.occlusionId
                    val emissiveId = secondaryPlan.emissiveId
                    val specularId = secondaryPlan.specularId
                    val specularColorId = secondaryPlan.specularColorId
                    val specularMode = secondaryPlan.specularMode
                    val staticExtPlan = secondaryPlan.staticExtPlan
                    val allowExtendedPbrPasses = secondaryPlan.allowExtendedPbrPasses
                    val transmissionId = secondaryPlan.transmissionId
                    val thicknessId = secondaryPlan.thicknessId
                    val resolvedStaticBase = resolveStaticFaceBaseTexture(
                        effectiveId = effectiveId,
                        fullbright = app?.fullbright == true,
                        glow = app?.glow ?: 0f,
                        allowLitBlend = allowLitBlend,
                        faceAlpha = faceAlpha,
                        pbr = pbr,
                        legacyMat = legacyMat,
                        isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, f.faceIndex),
                        prioTier = prioTier,
                        distMeters = distMeters,
                        targetDim = targetDim,
                        referencedTextures = referencedTextures,
                    )
                    val baseColorSpace = resolvedStaticBase.colorSpace
                    val baseUsage = resolvedStaticBase.usage
                    val tex = resolvedStaticBase.texture
                    if (normalId != null) {
                        referencedTextures += normalId
                        val _ = fetchLinearSecondaryTexture(
                            id = normalId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                            usage = TextureUsage.TANGENT_NORMAL,
                        )
                    }
                    if (mrId != null) {
                        referencedTextures += mrId
                        val _ = fetchLinearSecondaryTexture(
                            id = mrId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (occlusionId != null && occlusionId != mrId) {
                        referencedTextures += occlusionId
                        val _ = fetchLinearSecondaryTexture(
                            id = occlusionId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (emissiveId != null) {
                        referencedTextures += emissiveId
                        val _ = fetchEmissiveSecondaryTexture(
                            emissiveId = emissiveId,
                            mediaId = null,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (specularId != null) {
                        referencedTextures += specularId
                        val _ = fetchSpecularSecondaryTexture(
                            id = specularId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (specularColorId != null && specularColorId != specularId) {
                        referencedTextures += specularColorId
                        val _ = fetchSpecularSecondaryTexture(
                            id = specularColorId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (staticExtPlan.hasAnyId) {
                        staticExtPlan.clearcoatId?.let { referencedTextures += it }
                        staticExtPlan.clearcoatRoughnessId?.let { referencedTextures += it }
                        staticExtPlan.clearcoatNormalId?.let { referencedTextures += it }
                        staticExtPlan.sheenId?.let { referencedTextures += it }
                        staticExtPlan.sheenRoughnessId?.let { referencedTextures += it }
                        staticExtPlan.anisotropyId?.let { referencedTextures += it }
                        staticExtPlan.iridescenceId?.let { referencedTextures += it }
                        staticExtPlan.iridescenceThicknessId?.let { referencedTextures += it }
                        staticExtPlan.diffuseTransmissionId?.let { referencedTextures += it }
                        staticExtPlan.diffuseTransmissionColorId?.let { referencedTextures += it }
                        val _ = fetchExtendedPbrTextures(
                            plan = staticExtPlan,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (transmissionId != null) {
                        referencedTextures += transmissionId
                        val _ = fetchLinearSecondaryTexture(
                            id = transmissionId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    if (thicknessId != null && thicknessId != transmissionId) {
                        referencedTextures += thicknessId
                        val _ = fetchLinearSecondaryTexture(
                            id = thicknessId,
                            prioritize = false,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = secondaryTargetMaxDimension,
                        )
                    }
                    val liveTex = if (effectiveId != null) gpuTextures.peekResident(effectiveId, baseColorSpace, baseUsage) else null
                    val liveNormalTex = if (normalId != null) gpuTextures.peekResident(normalId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false) else null
                    val liveMrTex = if (mrId != null) gpuTextures.peekResident(mrId, TextureColorSpace.LINEAR, allowCompactRgb565 = false) else null
                    val liveOcclusionTex = if (occlusionId != null) gpuTextures.peekResident(occlusionId, TextureColorSpace.LINEAR, allowCompactRgb565 = false) else null
                    val liveEmissiveTex = if (emissiveId != null) gpuTextures.peekResident(emissiveId, TextureColorSpace.SRGB) else null
                    val liveSpecAlphaTex = if (specularId != null) gpuTextures.peekResident(specularId, TextureColorSpace.SRGB, allowCompactRgb565 = false) else null
                    val liveSpecColorTex = when {
                        specularColorId == null -> null
                        specularColorId == specularId -> liveSpecAlphaTex
                        else -> gpuTextures.peekResident(specularColorId, TextureColorSpace.SRGB, allowCompactRgb565 = false)
                    }
                    val staticPackedEntry = if (specularMode == SpecularChannelMode.SPLIT && specularId != null && specularColorId != null && pbr != null) {
                        val splitKey = SplitSpecularKey(
                            specularTextureId = specularId,
                            specularTextureTransform = pbr.specularTextureTransform,
                            specularColorTextureId = specularColorId,
                            specularColorTextureTransform = pbr.specularColorTextureTransform,
                            targetMaxDimension = secondaryTargetMaxDimension,
                        )
                        val packedCpu = splitSpecularPackCache.getOrEnqueue(
                            key = splitKey,
                            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
                            onReady = { forceSync = true },
                        )
                        if (packedCpu != null) splitSpecularGpuCache.getOrUpload(splitKey, packedCpu) else null
                    } else {
                        null
                    }
                    val staticSpecSel = resolveProgressiveSpecular(
                        mode = specularMode,
                        specularTexture = liveSpecAlphaTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                        specularTransform = pbr?.specularTextureTransform ?: TextureTransform(),
                        specularColorTexture = liveSpecColorTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                        specularColorTransform = pbr?.specularColorTextureTransform ?: TextureTransform(),
                        packedTexture = staticPackedEntry?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, false) },
                        packedTransform = staticPackedEntry?.outputTransform,
                    )
                    val liveStaticExtPbr = peekResidentExtendedPbrTextures(staticExtPlan, secondaryTargetMaxDimension)
                    val staticOrmSel = resolveOrmRepackForFace(
                        pbr = pbr,
                        wantsExtendedPbr = staticExtPlan.hasAnyId,
                        mrId = mrId,
                        occlusionId = occlusionId,
                        mrTex = liveMrTex,
                        occlusionTex = liveOcclusionTex,
                        secondaryTargetDim = secondaryTargetMaxDimension,
                    )
                    val liveTransmissionTex = if (transmissionId != null) {
                        gpuTextures.peekResident(transmissionId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                    } else {
                        null
                    }
                    val liveThicknessTex = when {
                        thicknessId == null -> null
                        thicknessId == transmissionId -> liveTransmissionTex
                        else -> gpuTextures.peekResident(thicknessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                    }
                    val staticPackedRefractEntry = if (transmissionId != null && thicknessId != null && transmissionId != thicknessId && pbr != null &&
                        canPackTransmissionThicknessTransforms(pbr.transmissionTextureTransform, pbr.thicknessTextureTransform)
                    ) {
                        val splitKey = SplitTransmissionThicknessKey(
                            transmissionTextureId = transmissionId,
                            transmissionTransform = pbr.transmissionTextureTransform,
                            thicknessTextureId = thicknessId,
                            thicknessTransform = pbr.thicknessTextureTransform,
                            targetMaxDimension = secondaryTargetMaxDimension,
                        )
                        val packedCpu = splitTransmissionThicknessPackCache.getOrEnqueue(
                            key = splitKey,
                            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
                            onReady = { forceSync = true },
                        )
                        if (packedCpu != null) splitTransmissionThicknessGpuCache.getOrUpload(splitKey, packedCpu) else null
                    } else {
                        null
                    }
                    val staticRefractSel = resolveProgressiveTransmissionThickness(
                        transmissionTextureId = transmissionId,
                        transmissionTransform = pbr?.transmissionTextureTransform ?: TextureTransform(),
                        thicknessTextureId = thicknessId,
                        thicknessTransform = pbr?.thicknessTextureTransform ?: TextureTransform(),
                        transmissionTexture = liveTransmissionTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                        thicknessTexture = liveThicknessTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                        packedTexture = staticPackedRefractEntry?.let { FilamentTransmissionThicknessBinding(it.texture, false) },
                        packedTransform = staticPackedRefractEntry?.outputTransform,
                    )
                    if (liveTex?.isPreviewMip == true || liveNormalTex?.isPreviewMip == true ||
                        liveMrTex?.isPreviewMip == true || liveOcclusionTex?.isPreviewMip == true ||
                        liveEmissiveTex?.isPreviewMip == true || staticSpecSel.texture?.isPreviewMip == true ||
                        liveStaticExtPbr.hasPreviewMip || staticRefractSel.texture?.isPreviewMip == true
                    ) {
                        hasPreviewMip = true
                    }
                    val isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, f.faceIndex)
                    val effectivePbrAlphaMode = pbr?.alphaMode ?: if (isFoliageCard && legacyMat?.diffuseAlphaMode == null) AlphaMode.MASK else null
                    val effectivePbrAlphaCutoff = if (pbr?.alphaMode != null) pbr.alphaCutoff else FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF
                    val resolvedAlpha = AlphaResolver.resolve(
                        hud = false,
                        isInvisibleTexture = resolvedBase.isInvisible,
                        faceAlpha = faceAlpha,
                        isBom = false,
                        textureHasAlpha = liveTex?.hasAlpha == true,
                        textureFullyTransparent = liveTex?.isFullyTransparent == true,
                        pbrAlphaMode = effectivePbrAlphaMode,
                        pbrAlphaCutoff = effectivePbrAlphaCutoff,
                        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                        legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                    )
                    val faceShader = WorldRenderOptimization.selectFilamentFaceShader(
                        resolvedAlpha = resolvedAlpha,
                        fullbright = app?.fullbright == true,
                        glow = app?.glow ?: 0f,
                        hud = false,
                        allowLitBlend = allowLitBlend,
                        allowLit = litMaterialSupported,
                        isUnlit = pbr?.unlit == true,
                        transmissionFactor = if (allowExtendedPbrPasses) pbr?.transmissionFactor ?: 0f else 0f,
                        allowLitRefraction = fingerprint.allowScreenSpaceRefraction && allowExtendedPbrPasses,
                        thicknessFactor = if (allowExtendedPbrPasses) pbr?.thicknessFactor ?: 0f else 0f,
                    )
                    if (!StaticInstancingPolicy.isFaceShaderEligibleForStaticInstancing(faceShader)) {
                        preparedStaticCandidateCache.remove(o.localId)
                        return null
                    }
                    val resolvedPair = instanceForWithLabel(
                        o = o,
                        f = f,
                        tex = liveTex,
                        pbr = pbr,
                        hud = false,
                        normalTex = liveNormalTex,
                        mrTex = staticOrmSel.mrTexture,
                        emissiveTex = liveEmissiveTex,
                        legacyMaterial = legacyMat,
                        occlusionTex = staticOrmSel.occlusionTexture,
                        mrKhrOverride = if (staticOrmSel.usingPackedOrm) staticOrmSel.occlusionTransform else null,
                        occlusionKhrOverride = if (staticOrmSel.usingPackedOrm) staticOrmSel.occlusionTransform else null,
                        specularTextureOverride = staticSpecSel.texture?.texture,
                        specularRequiresSrgbOverride = staticSpecSel.texture?.requiresShaderSrgbDecode,
                        specularKhrOverride = if (staticSpecSel.texture != null) staticSpecSel.transform else null,
                        specularChannelMask = staticSpecSel.channelMask,
                        extendedPbrTextures = liveStaticExtPbr,
                        transmissionThicknessTextureOverride = staticRefractSel.texture?.texture,
                        transmissionKhrOverride = if (staticRefractSel.texture != null) staticRefractSel.transmissionTransform else null,
                        thicknessKhrOverride = if (staticRefractSel.texture != null) staticRefractSel.thicknessTransform else null,
                        transmissionThicknessChannelMask = staticRefractSel.channelMask,
                        allowSecondaryMaps = allowSecondaryMaps,
                        resolvedBase = resolvedBase,
                        canonicalUntinted = true,
                    )
                    mi = resolvedPair.first
                    shaderLabel = resolvedPair.second
                    if (StaticInstancingPolicy.supportsPerInstanceTint(shaderLabel) &&
                        safeMaterialNativeObject(mi) != 0L &&
                        mi.material.hasParameter("uInstanceColors")
                    ) {
                        val tint = LitMaterial.resolveFaceTint(app ?: WHITE_APPEARANCE, pbr)
                        val colorBase = i * 4
                        faceColors[colorBase] = tint[0]
                        faceColors[colorBase + 1] = tint[1]
                        faceColors[colorBase + 2] = tint[2]
                        faceColors[colorBase + 3] = tint[3]
                    }
                }
                materialInstances += mi
                shaderPaths[i] = shaderLabel
                val miHandle = safeMaterialNativeObject(mi)
                matSig = matSig * 31 + miHandle.hashCode()
                matSig = matSig * 31 + shaderLabel.hashCode()
            }
        }
        // A static batch has a shared union bound and stable instance order, not a depth-sorted
        // transparent draw for each member. Reject any blended face so the per-object split
        // path retains transparent ordering across objects and all-blend Issue #51 hiding.
        if (!StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(shaderPaths)) {
            preparedStaticCandidateCache.remove(o.localId)
            return null
        }
        val splitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = shaderPaths,
            isMirror = false,
            hud = false,
        )
        val batchKey = StaticInstancingPolicy.withSpatialCell(
            key = StaticInstanceBatchKey(
                geometryKey = geometryKey,
                materialSignature = matSig,
                castShadows = castShadows,
                renderPriority = splitPlan.primaryPriority,
                nonCasterLayer = splitPlan.primaryWaterLayerMaskValues == WaterRenderLayers.NON_CASTER_LAYER_VALUES,
                hasMixedBlendCompanion = splitPlan.isMixed,
            ),
            pos = candidate.pos,
            scale = effectiveStaticInstanceScale(o),
            localHalfExtents = localHalfExtents,
        )
        preparedStaticCandidateCache.put(
            localId = o.localId,
            value = CachedPreparedStaticCandidate(
                faces = faces,
                materialInstances = materialInstances,
                faceColors = faceColors,
                shaderPaths = shaderPaths,
                referencedTextures = referencedTextures,
                localHalfExtents = localHalfExtents,
                geomKind = geomKind,
                assetStr = assetStr,
                batchKey = batchKey,
                usesSecondaryMaterialMaps = usesSecondaryMaterialMaps,
            ),
            fingerprint = fingerprint,
            referencedTextures = referencedTextures,
            hasPreviewMip = hasPreviewMip,
            hasUnresolvedPbrMaterial = hasUnresolvedPbrMaterial,
            hasUnresolvedLegacyMaterial = hasUnresolvedLegacyMaterial,
            usesSecondaryMaterialMaps = usesSecondaryMaterialMaps,
        )
        return PendingStaticInstance(
            candidate = candidate,
            distMeters = distMeters,
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            faces = faces,
            materialInstances = materialInstances,
            faceColors = faceColors,
            shaderPaths = shaderPaths,
            referencedTextures = referencedTextures,
            hasPreviewMip = hasPreviewMip,
            localHalfExtents = localHalfExtents,
            geomKind = geomKind,
            assetStr = assetStr,
            batchKey = batchKey,
            reusedFromCache = false,
            usesSecondaryMaterialMaps = usesSecondaryMaterialMaps,
        )
    }
}

internal fun WorldRendererSceneSyncDelegate.buildDrawnImpl(
    o: SimObject,
    sig: Int,
    faces: List<GpuFace>,
    target: Scene = host.scene,
    hud: Boolean = false,
    ownsFaces: Boolean = false,
    ownedFaces: BooleanArray? = null,
    isRiggedAttachment: Boolean = false,
    isAnimesh: Boolean = false,
    animeshRootLocalId: Long? = null,
    ownerAvatarLocalId: Long? = null,
    riggedSkin: LlMesh.MeshSkin? = null,
    jointBounds: MeshSkinner.JointBounds? = null,
    initialPosedBounds: FloatArray? = null,
    cpuSkinningFaces: List<MeshFace>? = null,
    baseFlexMesh: List<MeshFace>? = null,
    isGpuSkinned: Boolean = false,
    boneCount: Int = 0,
    activeJointIndices: IntArray? = null,
    castShadows: Boolean = !hud,
    isSelfAvatar: Boolean = false,
    isBodyAttachment: Boolean = false,
    isSelfAttachment: Boolean = false,
    attachmentPointName: String? = null,
    meshAssetId: String? = null,
    meshLod: String? = null,
    geometryKind: String = "Prim",
    pendingSceneAdditions: EntityBatchBuffer? = null,
    morphTargetBuffer: MorphTargetBuffer? = null,
    isJellyDolled: Boolean = false,
    mouselookSelfHidden: Boolean = false,
    classicHeadMouselookHidden: Boolean = false,
    sceneStore: SceneStore = host.session.scene,
): Drawn? {
    with(host) {
        if (faces.isEmpty()) return null
        val entity = EntityManager.get().create()
        tm.create(entity) // object transforms are set per frame
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        val apps = ArrayList<FaceAppearance?>(faces.size)
        val initialMaterials = arrayOfNulls<MaterialInstance>(faces.size)
        val initialShaderPaths = Array(faces.size) { "uninitialized" }
        val initialPbrAlpha = arrayOfNulls<String>(faces.size)
        val initialInvisibleTex = BooleanArray(faces.size)
        val initialFaceAlpha = FloatArray(faces.size) { 1f }
        val initialFaceLocalSortCenters = FloatArray(faces.size * 3)
        val ownerAvatar = if (!o.isAvatar && !hud && ownerAvatarLocalId != null) {
            sceneStore.get(ownerAvatarLocalId)
        } else {
            null
        }
        val ownerAppearance = ownerAvatar?.let { sceneStore.avatarAppearance(it.fullId) }
        val ownerBomOverride: ((Int) -> UUID?)? = if (sceneStore === session.scene && ownerAvatar != null && ownerAvatar.fullId == session.selfId) {
            session.localTextures::resolveBomOverride
        } else {
            null
        }
        for ((i, f) in faces.withIndex()) {
            val app = faceApp(o, f)
            apps += app
            val pbr = if (o.isAvatar) null else resolvePbr(o, f, sceneStore)
            val rawMediaId = o.mediaTextureIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val mediaId = resolveResidentMediaTextureId(rawMediaId) {
                gpuTextures.getResidentMedia(it, TextureColorSpace.SRGB)
            }
            val rawTexId = effectiveBaseColorTexture(pbr, if (app?.hasTexture == true) app.textureId else null, mediaId)
            val resolvedBase = if (o.isAvatar) {
                null
            } else {
                AvatarAppearanceResolver.resolveFaceTexture(
                    id = rawTexId,
                    hasOwnerAvatar = ownerAvatar != null,
                    state = ownerAppearance,
                    avatarObjectTextures = ownerAvatar?.textures,
                    localBomOverride = ownerBomOverride,
                )
            }
            val (mi, shaderLabel) = instanceForWithLabel(
                o,
                f,
                null,
                pbr,
                hud = hud,
                isBom = resolvedBase?.isBom == true,
                allowSecondaryMaps = false,
                resolvedBase = resolvedBase,
            )
            initialMaterials[i] = mi
            initialShaderPaths[i] = shaderLabel
            initialPbrAlpha[i] = pbr?.alphaMode?.name
            initialFaceAlpha[i] = app?.color?.getOrElse(3) { 1f } ?: 1f
            initialInvisibleTex[i] = resolvedBase?.isInvisible ?: AvatarTextureSlots.isInvisibleTexture(rawTexId)
            val bx = f.bounds
            val ctr = bx.center
            val h = bx.halfExtent
            val centerBase = i * 3
            initialFaceLocalSortCenters[centerBase] = if (ctr[0].isFinite()) ctr[0] else 0f
            initialFaceLocalSortCenters[centerBase + 1] = if (ctr[1].isFinite()) ctr[1] else 0f
            initialFaceLocalSortCenters[centerBase + 2] = if (ctr[2].isFinite()) ctr[2] else 0f
            minX = minOf(minX, ctr[0] - h[0])
            minY = minOf(minY, ctr[1] - h[1])
            minZ = minOf(minZ, ctr[2] - h[2])
            maxX = maxOf(maxX, ctr[0] + h[0])
            maxY = maxOf(maxY, ctr[1] + h[1])
            maxZ = maxOf(maxZ, ctr[2] + h[2])
        }
        val (rawLocalHalfExtents, localBoundingBox) = resolveInitialDrawnBounds(
            minX = minX,
            minY = minY,
            minZ = minZ,
            maxX = maxX,
            maxY = maxY,
            maxZ = maxZ,
            isGpuSkinnedRigged = isGpuSkinned && (isRiggedAttachment || isAnimesh || o.isAvatar),
            initialPosedBounds = initialPosedBounds,
        )
        val cullingLocalHalfExtents = cullingLocalHalfExtentsFromBox(rawLocalHalfExtents, localBoundingBox)
        // Spot/sun shadows: HUD prims never cast/receive; distant/tiny/alpha prims skip shadow casting.
        val effectiveCastShadows = !hud && castShadows && shadowsSupported
        val transparentShadowsEnabled = !hud && WorldRenderOptimization.isTransparentShadowCastingEnabled(
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            batterySaverEnabled = effectiveBatterySaver,
        )
        val isMirror = !hud && o.reflectionProbe?.isMirror == true
        val splitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = initialShaderPaths,
            isMirror = isMirror,
            hud = hud,
        )
        val allowSkinningAndMorphs = StaticInstancingPolicy.shouldAllocateAvatarSkinningAndMorphs(
            isAvatar = o.isAvatar,
            isGpuSkinned = isGpuSkinned,
            boneCount = boneCount,
            isJellyDolled = isJellyDolled,
        )
        var skinningSlice: AvatarSkinningAtlas.SliceHandle<SkinningBuffer>? = null
        var skinningBufferOffset = 0
        val skinningBuffer = if (allowSkinningAndMorphs) {
            val poolKey = AvatarSkinningAtlas.resolvePoolKey(
                isAvatar = o.isAvatar,
                isRiggedAttachment = isRiggedAttachment,
                isAnimesh = isAnimesh,
                objectLocalId = o.localId,
                ownerAvatarLocalId = ownerAvatarLocalId,
                animeshRootLocalId = animeshRootLocalId,
                hasSkin = riggedSkin != null,
            )
            if (poolKey != null && riggedSkin != null) {
                val acquired = avatarRenderer.acquireSkinningSlice(
                    ownerKind = poolKey.kind,
                    ownerLocalId = poolKey.ownerLocalId,
                    skin = riggedSkin,
                    activeJointIndices = activeJointIndices,
                    boneCount = boneCount,
                )
                skinningSlice = acquired
                skinningBufferOffset = acquired.offset
                acquired.buffer
            } else {
                SkinningBuffer.Builder()
                    .boneCount(boneCount)
                    .initialize(true)
                    .build(engine)
            }
        } else {
            null
        }
        val effectiveMorphTargetBuffer = if (o.isAvatar && isJellyDolled) null else morphTargetBuffer
        val headSplitPlan = if (isSelfAvatar && o.isAvatar && !isJellyDolled && !hud && !splitPlan.isMixed) {
            val bakedSlots = IntArray(faces.size) { idx ->
                AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrElse(faces[idx].faceIndex) { AvatarTextureSlots.UPPER_BAKED }
            }
            WorldRenderOptimization.resolveClassicAvatarHeadSplitPlan(bakedSlots).takeIf { it.isSplit }
        } else {
            null
        }
        val primaryFaceIndices = headSplitPlan?.bodyFaceIndices ?: splitPlan.primaryFaceIndices
        val headFaceIndices = headSplitPlan?.headFaceIndices ?: IntArray(0)
        val b = RenderableManager.Builder(primaryFaceIndices.size)
        if (skinningBuffer != null) {
            b.skinning(skinningBuffer, boneCount, skinningBufferOffset)
        }
        val morphFaceOffsets = if (effectiveMorphTargetBuffer != null) {
            b.morphing(effectiveMorphTargetBuffer)
            AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets
        } else {
            null
        }
        val wireframe = !hud && renderDebugFilter.showWireframe
        val assignPrimaryBlendOrder = !hud &&
            !splitPlan.isMixed &&
            headSplitPlan == null &&
            splitPlan.primaryPriority == FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES &&
            primaryFaceIndices.size >= 2
        val initialPrimaryBlendOrders = if (assignPrimaryBlendOrder) {
            IntArray(primaryFaceIndices.size) { idx ->
                idx.coerceAtMost(WorldRenderOptimization.DynamicBlendOrder.MAX_BLEND_ORDER)
            }
        } else {
            null
        }
        for ((primIdx, faceIdx) in primaryFaceIndices.withIndex()) {
            val f = faces[faceIdx]
            bindFaceGeometry(b, primIdx, f, wireframe)
            b.material(primIdx, initialMaterials[faceIdx]!!)
            if (initialPrimaryBlendOrders != null) {
                b.blendOrder(primIdx, initialPrimaryBlendOrders[primIdx])
            }
            if (morphFaceOffsets != null) {
                b.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
            }
        }
        b.boundingBox(localBoundingBox)
            .priority(splitPlan.primaryPriority)
            .culling(true)
            .castShadows(effectiveCastShadows)
            .receiveShadows(!hud && shadowsSupported)
        if (isMirror) {
            b.layerMask(WaterRenderLayers.MIRROR_LAYER_SELECT, WaterRenderLayers.MIRROR_LAYER_VALUES)
        } else if (!hud && mouselookSelfHidden) {
            b.layerMask(
                WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES,
            )
        } else {
            splitPlan.primaryWaterLayerMaskValues?.let { layerValues ->
                b.layerMask(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT, layerValues)
            }
        }
        b.build(engine, entity)
        if (pendingSceneAdditions != null) {
            pendingSceneAdditions.add(entity)
        } else {
            target.addEntity(entity)
        }

        var headEntity = 0
        if (headSplitPlan != null) {
            headEntity = EntityManager.get().create()
            tm.create(headEntity)
            val hb = RenderableManager.Builder(headFaceIndices.size)
            if (skinningBuffer != null) {
                hb.skinning(skinningBuffer, boneCount, skinningBufferOffset)
            }
            if (effectiveMorphTargetBuffer != null) {
                hb.morphing(effectiveMorphTargetBuffer)
            }
            for ((primIdx, faceIdx) in headFaceIndices.withIndex()) {
                val f = faces[faceIdx]
                bindFaceGeometry(hb, primIdx, f, wireframe)
                hb.material(primIdx, initialMaterials[faceIdx]!!)
                if (morphFaceOffsets != null) {
                    hb.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
                }
            }
            hb.boundingBox(localBoundingBox)
                .priority(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD)
                .culling(true)
                .castShadows(effectiveCastShadows)
                .receiveShadows(!hud && shadowsSupported)
                .layerMask(
                    WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                    if (mouselookSelfHidden || classicHeadMouselookHidden) {
                        WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES
                    } else {
                        WaterRenderLayers.CASTER_LAYER_VALUES
                    },
                )
            hb.build(engine, headEntity)
            if (pendingSceneAdditions != null) {
                pendingSceneAdditions.add(headEntity)
            } else {
                target.addEntity(headEntity)
            }
        }

        var blendEntity = 0
        var initialCompanionBlendOrders: IntArray? = null
        if (splitPlan.isMixed) {
            blendEntity = EntityManager.get().create()
            tm.create(blendEntity)
            val bb = RenderableManager.Builder(splitPlan.blendFaceIndices.size)
            if (skinningBuffer != null) {
                bb.skinning(skinningBuffer, boneCount, skinningBufferOffset)
            }
            if (effectiveMorphTargetBuffer != null) {
                bb.morphing(effectiveMorphTargetBuffer)
            }
            if (!hud && splitPlan.blendFaceIndices.size >= 2) {
                initialCompanionBlendOrders = IntArray(splitPlan.blendFaceIndices.size) { idx ->
                    idx.coerceAtMost(WorldRenderOptimization.DynamicBlendOrder.MAX_BLEND_ORDER)
                }
            }
            for ((primIdx, faceIdx) in splitPlan.blendFaceIndices.withIndex()) {
                val f = faces[faceIdx]
                bindFaceGeometry(bb, primIdx, f, wireframe)
                bb.material(primIdx, initialMaterials[faceIdx]!!)
                if (initialCompanionBlendOrders != null) {
                    bb.blendOrder(primIdx, initialCompanionBlendOrders[primIdx])
                }
                if (morphFaceOffsets != null) {
                    bb.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
                }
            }
            bb.boundingBox(localBoundingBox)
                .priority(splitPlan.blendPriority ?: FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(true)
                .castShadows(
                    WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                        isCompanionBlendEntity = true,
                        objectCastShadows = effectiveCastShadows,
                        transparentShadowsEnabled = transparentShadowsEnabled,
                    ),
                )
                .receiveShadows(!hud && shadowsSupported)
            if (!hud && mouselookSelfHidden) {
                bb.layerMask(
                    WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                    WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES,
                )
            } else {
                splitPlan.blendWaterLayerMaskValues?.let { layerValues ->
                    bb.layerMask(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT, layerValues)
                }
            }
            bb.build(engine, blendEntity)
            if (pendingSceneAdditions != null) {
                pendingSceneAdditions.add(blendEntity)
            } else {
                target.addEntity(blendEntity)
            }
        }
        return Drawn(
            entity = entity,
            signature = sig,
            faces = faces,
            apps = apps,
            owner = target,
            ownsFaces = ownsFaces,
            ownedFaces = ownedFaces,
            isRiggedAttachment = isRiggedAttachment,
            isAnimesh = isAnimesh,
            animeshRootLocalId = animeshRootLocalId,
            ownerAvatarLocalId = ownerAvatarLocalId,
            riggedSkin = riggedSkin,
            jointBounds = jointBounds,
            cpuSkinningFaces = cpuSkinningFaces,
            baseFlexMesh = baseFlexMesh,
            isGpuSkinned = allowSkinningAndMorphs,
            boneCount = if (allowSkinningAndMorphs) boneCount else 0,
            skinningBuffer = skinningBuffer,
            skinningBufferOffset = skinningBufferOffset,
            skinningSlice = skinningSlice,
            morphTargetBuffer = effectiveMorphTargetBuffer,
            activeJointIndices = activeJointIndices,
            appliedCastShadows = effectiveCastShadows,
            appliedTransparentShadows = transparentShadowsEnabled,
            isSelfAvatar = isSelfAvatar,
            isBodyAttachment = isBodyAttachment,
            isSelfAttachment = isSelfAttachment,
            attachmentPointName = attachmentPointName,
            meshAssetId = meshAssetId,
            meshLod = meshLod,
            geometryKind = geometryKind,
            localHalfExtents = rawLocalHalfExtents,
            cullingLocalHalfExtents = cullingLocalHalfExtents,
            isolatedMaterialKey = if (o.textureAnim?.isEnabled == true) o.localId else 0L,
            mirrorLocalId = if (isMirror) o.localId else 0L,
        ).also { d ->
            d.blendEntity = blendEntity
            d.headEntity = headEntity
            d.primaryFaceIndices = primaryFaceIndices
            d.blendFaceIndices = splitPlan.blendFaceIndices
            d.headFaceIndices = headFaceIndices
            d.mouselookSelfHidden = !hud && !isMirror && mouselookSelfHidden
            d.classicHeadMouselookHidden = headEntity != 0 && classicHeadMouselookHidden
            d.localBoundingBox = localBoundingBox
            initialFaceLocalSortCenters.copyInto(d.faceLocalSortCenters)
            val blendOrderTargetEntity = WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = d.entity,
                blendEntity = blendEntity,
                primaryFaceIndices = primaryFaceIndices,
                blendFaceIndices = splitPlan.blendFaceIndices,
                plan = splitPlan,
                hud = hud,
            )
            if (blendOrderTargetEntity != 0) {
                d.blendOrderEntity = blendOrderTargetEntity
                d.blendOrderFaceIndices = WorldRenderOptimization.DynamicBlendOrder.resolveTargetFaceIndices(
                    primaryFaceIndices = primaryFaceIndices,
                    blendFaceIndices = splitPlan.blendFaceIndices,
                    plan = splitPlan,
                    hud = hud,
                )
                d.appliedBlendOrders = initialCompanionBlendOrders ?: initialPrimaryBlendOrders
                d.blendOrderState = DynamicBlendOrder.ObjectSortState()
            }
            if (skinningSlice != null) {
                avatarRenderer.bindAttachmentSkinningSlice(skinningSlice) { newBuffer, newOffset ->
                    d.skinningBuffer = newBuffer
                    d.skinningBufferOffset = newOffset
                    WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity, d.headEntity) { ent ->
                        val inst = rm.getInstance(ent)
                        if (inst != 0) {
                            rm.setSkinningBuffer(inst, newBuffer, d.boneCount, newOffset)
                        }
                    }
                }
            }
            if (isAnimesh && riggedSkin != null) {
                if (initialPosedBounds != null && initialPosedBounds.size >= MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE) {
                    d.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                        initialPosedBounds[0],
                        initialPosedBounds[1],
                        initialPosedBounds[2],
                        initialPosedBounds[3],
                        initialPosedBounds[4],
                        initialPosedBounds[5],
                    )
                } else if (!isGpuSkinned) {
                    val ctr = localBoundingBox.center
                    val he = localBoundingBox.halfExtent
                    d.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                        ctr[0],
                        ctr[1],
                        ctr[2],
                        he[0],
                        he[1],
                        he[2],
                    )
                }
            }
            val initialLitBlendAllowed = isLitBlendAllowed()
            val initialTwoPassBlendAllowed = !hud && isTwoPassBlendAllowed(initialLitBlendAllowed)
            val initialCoreLitGeneration = materials.coreLitMaterialGeneration
            for (i in faces.indices) {
                d.faceMaterials[i] = initialMaterials[i]
                d.appliedShaderPath[i] = initialShaderPaths[i]
                d.appliedPbrAlpha[i] = initialPbrAlpha[i]
                d.appliedInvisibleTex[i] = initialInvisibleTex[i]
                d.appliedFaceAlpha[i] = initialFaceAlpha[i]
                d.appliedLitBlendAllowed[i] = initialLitBlendAllowed
                d.appliedTwoPassBlendAllowed[i] = initialTwoPassBlendAllowed
                d.appliedAllowSecondaryMaps[i] = false
                d.appliedCoreLitGeneration[i] = initialCoreLitGeneration
            }
            d.appliedLocalProbeId = resolveObjectLocalProbeId(o, hud)
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.resolveObjectLocalProbeIdImpl(o: SimObject, hud: Boolean): Long = with(host) {
    if (hud || activeLocalProbes.isEmpty()) return@with 0L
    if (!session.scene.worldPosition(o, objectLocalProbePosScratch)) return@with 0L
    ReflectionProbeEvaluator.findEnclosingProbeAmong(
        scene = session.scene,
        pointX = objectLocalProbePosScratch[0],
        pointY = objectLocalProbePosScratch[1],
        pointZ = objectLocalProbePosScratch[2],
        candidates = activeLocalProbes,
        boxOnly = false,
    )?.localId ?: 0L
}

internal fun WorldRendererSceneSyncDelegate.ensureSharedAvatarMorphTargetBuffer(): MorphTargetBuffer = with(host) {
    val table = AvatarBodyMesh.MORPH_TARGETS
    val estimatedBytes = estimateMorphTargetBufferGpuBytes(
        vertexCount = table.totalVertices,
        targetCount = table.targetCount,
        withPositions = true,
        withTangents = true,
    )
    sharedAvatarMorphTargetBufferCache.getOrCreate(estimatedBytes = estimatedBytes) {
        val mtb = MorphTargetBuffer.Builder()
            .vertexCount(table.totalVertices)
            .count(table.targetCount)
            .withPositions(true)
            .withTangents(true)
            .build(engine)
        try {
            for (target in table.targets) {
                mtb.setPositionsAt(engine, target.targetIndex, target.positionDeltas, table.totalVertices)
                mtb.setTangentsAt(engine, target.targetIndex, target.morphedTangents, table.totalVertices)
            }
            mtb
        } catch (t: Throwable) {
            engine.destroyMorphTargetBuffer(mtb)
            throw t
        }
    }
}

private data class ResolvedStaticBaseFaceTexture(
    val colorSpace: TextureColorSpace,
    val usage: TextureUsage,
    val texture: GpuTexture?,
)

private fun WorldRenderer.resolveStaticFaceBaseTexture(
    effectiveId: UUID?,
    fullbright: Boolean,
    glow: Float,
    allowLitBlend: Boolean,
    faceAlpha: Float,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
    isFoliageCard: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
    referencedTextures: MutableSet<UUID>,
): ResolvedStaticBaseFaceTexture {
    val initialBaseColorSpace = baseColorSpaceForFace(
        hud = false,
        fullbright = fullbright,
        glow = glow,
        allowLitBlend = allowLitBlend,
        faceAlpha = faceAlpha,
        isBom = false,
        textureHasAlpha = false,
        textureFullyTransparent = false,
        pbr = pbr,
        legacyMat = legacyMat,
    )
    val isAlphaMasked = isKnownAlphaMaskedFace(
        pbrAlphaMode = pbr?.alphaMode,
        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
        isFoliageCard = isFoliageCard,
    )
    var baseColorSpace = initialBaseColorSpace
    var baseUsage = baseTextureUsageForFace(baseColorSpace, isAlphaMasked)
    var tex: GpuTexture? = null
    if (effectiveId != null) {
        referencedTextures += effectiveId
        tex = fetchResolvedBaseFaceTexture(
            effectiveId = effectiveId,
            isBaseMedia = false,
            colorSpace = initialBaseColorSpace,
            prioritize = false,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
            usage = baseUsage,
        )
    }
    if (effectiveId != null && tex != null) {
        val resolvedBaseColorSpace = baseColorSpaceForFace(
            hud = false,
            fullbright = fullbright,
            glow = glow,
            allowLitBlend = allowLitBlend,
            faceAlpha = faceAlpha,
            isBom = false,
            textureHasAlpha = tex.hasAlpha,
            textureFullyTransparent = tex.isFullyTransparent,
            pbr = pbr,
            legacyMat = legacyMat,
        )
        if (resolvedBaseColorSpace != initialBaseColorSpace) {
            baseColorSpace = resolvedBaseColorSpace
            baseUsage = baseTextureUsageForFace(baseColorSpace, isAlphaMasked)
            tex = fetchResolvedBaseFaceTexture(
                effectiveId = effectiveId,
                isBaseMedia = false,
                colorSpace = resolvedBaseColorSpace,
                prioritize = false,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
                usage = baseUsage,
            )
        }
    }
    return ResolvedStaticBaseFaceTexture(baseColorSpace, baseUsage, tex)
}
