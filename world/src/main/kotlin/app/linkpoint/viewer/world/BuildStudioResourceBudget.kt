package app.linkpoint.viewer.world

import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal val BUILD_STUDIO_EXTENDED_PBR_MATERIAL_NAMES: List<String> = listOf(
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
)

private val DEFAULT_BUILD_STUDIO_COLLECTION_FACE_APPEARANCE = FaceAppearance(
    textureId = FaceAppearance.NULL_ID,
    color = floatArrayOf(0.85f, 0.85f, 0.85f, 1f),
    repeatU = 1f,
    repeatV = 1f,
    glow = 0f,
)

/**
 * Returns the ordered list of extended PBR Filament materials (`prim_lit_ext*`) that are enabled
 * by [RenderTierPolicy] for [deviceTier], supported when [allowLit] is `true`, and not yet in
 * [loadedMaterialNames].
 */
internal fun selectBuildStudioExtendedPbrMaterialNames(
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
    loadedMaterialNames: Set<String> = emptySet(),
): List<String> {
    if (!allowLit) return emptyList()
    val policy = RenderTierPolicy.forTier(deviceTier)
    return BUILD_STUDIO_EXTENDED_PBR_MATERIAL_NAMES.filter { name ->
        name !in loadedMaterialNames && policy.isMaterialEnabled(name)
    }
}

/**
 * Returns whether Offline Build Studio can bind extended PBR Filament shaders (`prim_lit_ext*`)
 * for [deviceTier] when lit rendering is supported ([allowLit]).
 */
internal fun isBuildStudioExtendedPbrEnabled(
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
): Boolean = selectBuildStudioExtendedPbrMaterialNames(
    deviceTier = deviceTier,
    allowLit = allowLit,
).isNotEmpty()

/**
 * Returns whether [shader] accepts extended PBR clearcoat, sheen, and anisotropy samplers in
 * Offline Build Studio (`OPAQUE_LIT`, `MASKED_LIT`, and `BLEND_LIT`).
 *
 * `REFRACTIVE_LIT` (`Materials.faceLitRefract`), `UNLIT_*`, and `HIDDEN` shaders do not bind
 * extended PBR samplers.
 */
internal fun shaderSupportsBuildStudioExtendedPbr(
    shader: WorldRenderOptimization.FilamentFaceShader,
): Boolean = when (shader) {
    WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
    WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
    -> true

    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
    WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    -> false
}

/**
 * Resolves the packed extended PBR texture plan for Offline Build Studio using the shared
 * [resolveExtendedPbrPlan] clearcoat, sheen, anisotropy, and iridescence packing rules.
 */
internal fun resolveBuildStudioExtendedPbrPlan(
    pbr: ResolvedPbr?,
    allowExtendedPbr: Boolean = true,
): ExtendedPbrPlan = resolveExtendedPbrPlan(
    pbr = pbr,
    allowExtendedPbr = allowExtendedPbr,
) { resolvedPbr, slot ->
    resolvedPbr.textures[slot]?.takeUnless { it == FaceAppearance.NULL_ID }
}

/**
 * Returns the [TextureUsage] required for a bound glTF PBR [TextureSlot] on [deviceTier], or
 * `null` for slots that [OfflineBuildStudioRenderer] does not bind on that tier.
 */
internal fun buildStudioUsageForPbrSlot(
    slot: TextureSlot,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): TextureUsage? {
    val extendedEnabled = isBuildStudioExtendedPbrEnabled(deviceTier)
    return when (slot) {
        TextureSlot.BASE_COLOR,
        TextureSlot.EMISSIVE,
        -> TextureUsage.SRGB_COLOR

        TextureSlot.NORMAL -> TextureUsage.TANGENT_NORMAL

        TextureSlot.METALLIC_ROUGHNESS,
        TextureSlot.OCCLUSION,
        -> TextureUsage.LINEAR_DATA

        TextureSlot.SHEEN_COLOR,
        TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
        -> if (extendedEnabled) TextureUsage.SRGB_COLOR else null

        TextureSlot.CLEARCOAT_NORMAL ->
            if (extendedEnabled) TextureUsage.TANGENT_NORMAL else null

        TextureSlot.CLEARCOAT,
        TextureSlot.CLEARCOAT_ROUGHNESS,
        TextureSlot.SHEEN_ROUGHNESS,
        TextureSlot.ANISOTROPY,
        TextureSlot.IRIDESCENCE,
        TextureSlot.IRIDESCENCE_THICKNESS,
        TextureSlot.DIFFUSE_TRANSMISSION,
        -> if (extendedEnabled) TextureUsage.LINEAR_DATA else null

        TextureSlot.SPECULAR -> null
    }
}

/**
 * Returns the [TextureColorSpace] required for a bound glTF PBR [TextureSlot] on [deviceTier], or
 * `null` for slots that [OfflineBuildStudioRenderer] does not bind on that tier:
 * - [TextureColorSpace.SRGB] for `BASE_COLOR` and `EMISSIVE` on all tiers, and for `SHEEN_COLOR`
 *   when extended PBR shaders (`prim_lit_ext*`) are enabled for [deviceTier] (`STANDARD` /
 *   `HIGH_END`)
 * - [TextureColorSpace.LINEAR] for `NORMAL`, `METALLIC_ROUGHNESS`, and `OCCLUSION` on all tiers,
 *   and for `CLEARCOAT`, `CLEARCOAT_ROUGHNESS`, `CLEARCOAT_NORMAL`, `SHEEN_ROUGHNESS`, and
 *   `ANISOTROPY` when extended PBR shaders are enabled for [deviceTier] (`STANDARD` / `HIGH_END`)
 * - `null` for all six extended PBR slots on [DeviceTier.CONSTRAINED] (where [RenderTierPolicy]
 *   disables `prim_lit_ext*`) and for [TextureSlot.SPECULAR] on all tiers
 */
internal fun buildStudioColorSpaceForPbrSlot(
    slot: TextureSlot,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): TextureColorSpace? = buildStudioUsageForPbrSlot(slot, deviceTier)?.let(::studioTextureColorSpace)

private fun isBuildStudioBasePbrSlot(slot: TextureSlot): Boolean = when (slot) {
    TextureSlot.BASE_COLOR,
    TextureSlot.NORMAL,
    TextureSlot.METALLIC_ROUGHNESS,
    TextureSlot.EMISSIVE,
    TextureSlot.OCCLUSION,
    -> true

    TextureSlot.SPECULAR,
    TextureSlot.CLEARCOAT,
    TextureSlot.CLEARCOAT_ROUGHNESS,
    TextureSlot.CLEARCOAT_NORMAL,
    TextureSlot.SHEEN_COLOR,
    TextureSlot.SHEEN_ROUGHNESS,
    TextureSlot.ANISOTROPY,
    TextureSlot.IRIDESCENCE,
    TextureSlot.IRIDESCENCE_THICKNESS,
    TextureSlot.DIFFUSE_TRANSMISSION,
    TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
    -> false
}

/**
 * Collects all non-null texture [UUID]s referenced by renderable prims in [objects] along with the
 * required [TextureUsage]s for each UUID, preserving deterministic encounter order.
 */
internal fun collectActiveBuildStudioTextureUsages(
    objects: Iterable<SimObject>,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    legacyMaterialsForObject: (Long) -> Map<Int, LegacyMaterial>? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
    particlePreviewOverride: ParticlePreviewOverride? = null,
): LinkedHashMap<UUID, LinkedHashSet<TextureUsage>> {
    val active = LinkedHashMap<UUID, LinkedHashSet<TextureUsage>>()
    val extendedPbrTierEnabled = isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = allowLit)

    fun record(id: UUID?, usage: TextureUsage) {
        if (id == null || id == FaceAppearance.NULL_ID) return
        val usages = active.getOrPut(id) { LinkedHashSet() }
        val _ = usages.add(usage)
    }

    for (obj in objects) {
        if (obj.isAvatar || (obj.pcode != PCode.PRIM && !PCode.isFoliage(obj.pcode))) continue
        val textures = obj.textures
        if (textures != null) {
            record(textures.default.textureId, TextureUsage.SRGB_COLOR)
            for (faceIdx in textures.explicitFaces) {
                record(textures.face(faceIdx).textureId, TextureUsage.SRGB_COLOR)
            }
        }
        val overrides = overridesForObject(obj.localId)
        val matIds = obj.materialIds
        if (matIds.isNotEmpty() || !overrides.isNullOrEmpty()) {
            val faceIndices = LinkedHashSet<Int>(matIds.size + (overrides?.size ?: 0))
            for (idx in matIds.indices) {
                if (matIds[idx] != FaceAppearance.NULL_ID) {
                    val _ = faceIndices.add(idx)
                }
            }
            if (overrides != null) {
                for (faceIdx in overrides.keys) {
                    val _ = faceIndices.add(faceIdx)
                }
            }
            for (faceIdx in faceIndices) {
                val baseId = matIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
                val override = overrides?.get(faceIdx)
                if (baseId == null && override == null) continue
                val baseMat = baseId?.let(baseMaterialLookup)
                val resolved = ResolvedPbr.resolve(baseMat, override)
                for ((slot, texId) in resolved.textures) {
                    if (!isBuildStudioBasePbrSlot(slot)) continue
                    val usage = buildStudioUsageForPbrSlot(slot, deviceTier) ?: continue
                    record(texId, usage)
                }
                if (extendedPbrTierEnabled && resolved.hasExtendedPbrTextures) {
                    val faceApp = textures?.face(faceIdx) ?: DEFAULT_BUILD_STUDIO_COLLECTION_FACE_APPEARANCE
                    val decision = resolveBuildStudioFaceDecision(
                        faceApp = faceApp,
                        textureHasAlpha = false,
                        textureFullyTransparent = false,
                        allowLit = allowLit,
                        pbrAlphaMode = resolved.alphaMode,
                        pbrAlphaCutoff = resolved.alphaCutoff,
                        pbrBaseColorAlpha = resolved.baseColor.getOrElse(3) { 1f },
                        transmissionFactor = resolved.transmissionFactor,
                        allowLitRefraction = allowLitRefraction,
                        isUnlit = resolved.unlit,
                    )
                    if (shaderSupportsBuildStudioExtendedPbr(decision.shader)) {
                        val extPlan = resolveBuildStudioExtendedPbrPlan(
                            pbr = resolved,
                            allowExtendedPbr = true,
                        )
                        record(extPlan.clearcoatId, TextureUsage.LINEAR_DATA)
                        record(extPlan.clearcoatRoughnessId, TextureUsage.LINEAR_DATA)
                        record(extPlan.clearcoatNormalId, TextureUsage.TANGENT_NORMAL)
                        record(
                            extPlan.sheenId,
                            if (extPlan.sheenUsesSrgb) TextureUsage.SRGB_COLOR else TextureUsage.LINEAR_DATA,
                        )
                        record(extPlan.sheenRoughnessId, TextureUsage.LINEAR_DATA)
                        record(extPlan.anisotropyId, TextureUsage.LINEAR_DATA)
                        record(extPlan.iridescenceId, TextureUsage.LINEAR_DATA)
                        record(extPlan.iridescenceThicknessId, TextureUsage.LINEAR_DATA)
                        record(extPlan.diffuseTransmissionId, TextureUsage.LINEAR_DATA)
                        record(extPlan.diffuseTransmissionColorId, TextureUsage.SRGB_COLOR)
                    }
                }
            }
        }
        val legacyMaterials = legacyMaterialsForObject(obj.localId)
        if (!legacyMaterials.isNullOrEmpty()) {
            for ((faceIdx, legacyMat) in legacyMaterials) {
                val hasPbrBase = matIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID } != null
                val hasPbrOverride = overrides?.get(faceIdx) != null
                if (hasPbrBase || hasPbrOverride) continue
                record(legacyMat.normMap, TextureUsage.TANGENT_NORMAL)
                record(legacyMat.specMap, TextureUsage.LINEAR_DATA)
            }
        }
        record(obj.particles?.textureId, TextureUsage.SRGB_COLOR)
    }
    record(particlePreviewOverride?.params?.textureId, TextureUsage.SRGB_COLOR)
    return active
}

/**
 * Collects all non-null texture [UUID]s referenced by renderable prims in [objects] along with the
 * required [TextureColorSpace]s for each UUID, preserving deterministic encounter order.
 */
internal fun collectActiveBuildStudioTextureColorSpaces(
    objects: Iterable<SimObject>,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    legacyMaterialsForObject: (Long) -> Map<Int, LegacyMaterial>? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
    particlePreviewOverride: ParticlePreviewOverride? = null,
): LinkedHashMap<UUID, LinkedHashSet<TextureColorSpace>> {
    val usages = collectActiveBuildStudioTextureUsages(
        objects = objects,
        overridesForObject = overridesForObject,
        baseMaterialLookup = baseMaterialLookup,
        legacyMaterialsForObject = legacyMaterialsForObject,
        deviceTier = deviceTier,
        allowLit = allowLit,
        allowLitRefraction = allowLitRefraction,
        particlePreviewOverride = particlePreviewOverride,
    )
    val active = LinkedHashMap<UUID, LinkedHashSet<TextureColorSpace>>(usages.size)
    for ((id, idUsages) in usages) {
        val spaces = LinkedHashSet<TextureColorSpace>(idUsages.size)
        for (usage in idUsages) {
            val _ = spaces.add(studioTextureColorSpace(usage))
        }
        active[id] = spaces
    }
    return active
}

internal data class BuildStudioSplitExtendedPbrKeys(
    val clearcoatKeys: Set<SplitClearcoatKey> = emptySet(),
    val sheenKeys: Set<SplitSheenKey> = emptySet(),
) {
    val isEmpty: Boolean
        get() = clearcoatKeys.isEmpty() && sheenKeys.isEmpty()
}

internal fun collectActiveBuildStudioSplitExtendedPbrKeys(
    objects: Iterable<SimObject>,
    targetMaxDimension: Int,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
): BuildStudioSplitExtendedPbrKeys {
    if (!isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = allowLit)) {
        return BuildStudioSplitExtendedPbrKeys()
    }
    val clearcoatKeys = LinkedHashSet<SplitClearcoatKey>()
    val sheenKeys = LinkedHashSet<SplitSheenKey>()
    val dim = targetMaxDimension.coerceAtLeast(1)
    for (obj in objects) {
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val textures = obj.textures
        val overrides = overridesForObject(obj.localId)
        val matIds = obj.materialIds
        if (matIds.isEmpty() && overrides.isNullOrEmpty()) continue
        val faceIndices = LinkedHashSet<Int>(matIds.size + (overrides?.size ?: 0))
        for (idx in matIds.indices) {
            if (matIds[idx] != FaceAppearance.NULL_ID) {
                val _ = faceIndices.add(idx)
            }
        }
        if (overrides != null) {
            for (faceIdx in overrides.keys) {
                val _ = faceIndices.add(faceIdx)
            }
        }
        for (faceIdx in faceIndices) {
            val baseId = matIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
            val override = overrides?.get(faceIdx)
            if (baseId == null && override == null) continue
            val baseMat = baseId?.let(baseMaterialLookup)
            val resolved = ResolvedPbr.resolve(baseMat, override)
            if (!resolved.hasExtendedPbrTextures) continue
            val faceApp = textures?.face(faceIdx) ?: DEFAULT_BUILD_STUDIO_COLLECTION_FACE_APPEARANCE
            val decision = resolveBuildStudioFaceDecision(
                faceApp = faceApp,
                textureHasAlpha = false,
                textureFullyTransparent = false,
                allowLit = allowLit,
                pbrAlphaMode = resolved.alphaMode,
                pbrAlphaCutoff = resolved.alphaCutoff,
                pbrBaseColorAlpha = resolved.baseColor.getOrElse(3) { 1f },
                transmissionFactor = resolved.transmissionFactor,
                allowLitRefraction = allowLitRefraction,
                isUnlit = resolved.unlit,
            )
            if (!shaderSupportsBuildStudioExtendedPbr(decision.shader)) continue
            val extPlan = resolveBuildStudioExtendedPbrPlan(
                pbr = resolved,
                allowExtendedPbr = true,
            )
            if (extPlan.clearcoatNeedsPacked && extPlan.clearcoatId != null && extPlan.clearcoatRoughnessId != null) {
                val _ = clearcoatKeys.add(
                    SplitClearcoatKey(
                        clearcoatTextureId = extPlan.clearcoatId,
                        clearcoatTransform = extPlan.clearcoatKhr ?: TextureTransform(),
                        clearcoatRoughnessTextureId = extPlan.clearcoatRoughnessId,
                        clearcoatRoughnessTransform = extPlan.clearcoatRoughnessKhr ?: TextureTransform(),
                        targetMaxDimension = dim,
                    ),
                )
            }
            if (extPlan.sheenNeedsPacked && extPlan.sheenId != null && extPlan.sheenRoughnessId != null) {
                val _ = sheenKeys.add(
                    SplitSheenKey(
                        sheenColorTextureId = extPlan.sheenId,
                        sheenColorTransform = extPlan.sheenKhr ?: TextureTransform(),
                        sheenRoughnessTextureId = extPlan.sheenRoughnessId,
                        sheenRoughnessTransform = extPlan.sheenRoughnessKhr ?: TextureTransform(),
                        targetMaxDimension = dim,
                    ),
                )
            }
        }
    }
    return BuildStudioSplitExtendedPbrKeys(
        clearcoatKeys = clearcoatKeys,
        sheenKeys = sheenKeys,
    )
}

/**
 * Collects all non-null texture [UUID]s referenced by renderable prims in [objects], preserving
 * deterministic encounter order.
 */
internal fun collectActiveBuildStudioTextureIds(
    objects: Iterable<SimObject>,
    overridesForObject: (Long) -> Map<Int, MaterialOverride>? = { null },
    baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
    legacyMaterialsForObject: (Long) -> Map<Int, LegacyMaterial>? = { null },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    allowLit: Boolean = true,
    allowLitRefraction: Boolean = false,
    particlePreviewOverride: ParticlePreviewOverride? = null,
): LinkedHashSet<UUID> = LinkedHashSet(
    collectActiveBuildStudioTextureColorSpaces(
        objects = objects,
        overridesForObject = overridesForObject,
        baseMaterialLookup = baseMaterialLookup,
        legacyMaterialsForObject = legacyMaterialsForObject,
        deviceTier = deviceTier,
        allowLit = allowLit,
        allowLitRefraction = allowLitRefraction,
        particlePreviewOverride = particlePreviewOverride,
    ).keys,
)

/**
 * Selects up to `DeviceTierDefaults.forTier(deviceTier).maxDrawnObjects` renderable prims for
 * synchronous GPU upload in [OfflineBuildStudioRenderer], always returning them in priority order:
 * 1. Directly selected prims ([selectedLocalIds])
 * 2. Other prims belonging to selected linksets
 * 3. Remaining prims ordered by squared distance from world position to [cameraTarget]
 *
 * Ties within each priority bucket break deterministically by [SimObject.localId] ascending.
 */
internal fun selectBuildStudioPrimsForUpload(
    scene: SceneStore,
    selectedLocalIds: Collection<Long>,
    cameraTarget: Vec3,
    deviceTier: DeviceTier,
    objects: List<SimObject> = scene.snapshot(),
): List<SimObject> {
    val maxPrims = DeviceTierDefaults.forTier(deviceTier).maxDrawnObjects
    if (maxPrims <= 0) return emptyList()

    val renderable = ArrayList<SimObject>(objects.size)
    for (obj in objects) {
        if (!obj.isAvatar && (obj.pcode == PCode.PRIM || PCode.isFoliage(obj.pcode))) {
            val _ = renderable.add(obj)
        }
    }
    if (renderable.isEmpty()) return emptyList()

    val selectedSet = HashSet<Long>(selectedLocalIds.size * 2 + 1)
    for (id in selectedLocalIds) {
        val _ = selectedSet.add(id)
    }

    val selectedLinksetIds = HashSet<Long>(selectedSet.size * 2 + 1)
    for (id in selectedSet) {
        val _ = selectedLinksetIds.add(id)
        val obj = scene.get(id) ?: continue
        for (member in scene.linksetMembers(obj)) {
            val _ = selectedLinksetIds.add(member.localId)
        }
    }

    class ScoredPrim(
        val obj: SimObject,
        val priority: Int,
        val distanceSq: Float,
    )

    val scored = ArrayList<ScoredPrim>(renderable.size)
    for (obj in renderable) {
        val priority = when {
            obj.localId in selectedSet -> 0
            obj.localId in selectedLinksetIds -> 1
            else -> 2
        }
        val worldPos = scene.worldTransform(obj)?.first ?: obj.position
        val dx = worldPos.x - cameraTarget.x
        val dy = worldPos.y - cameraTarget.y
        val dz = worldPos.z - cameraTarget.z
        val rawDistSq = dx * dx + dy * dy + dz * dz
        val distSq = if (rawDistSq.isFinite()) rawDistSq else Float.POSITIVE_INFINITY
        val _ = scored.add(ScoredPrim(obj = obj, priority = priority, distanceSq = distSq))
    }

    scored.sortWith(
        compareBy<ScoredPrim> { it.priority }
            .thenBy { it.distanceSq }
            .thenBy { it.obj.localId },
    )

    val limit = minOf(scored.size, maxPrims)
    val result = ArrayList<SimObject>(limit)
    for (i in 0 until limit) {
        val _ = result.add(scored[i].obj)
    }
    return result
}

/**
 * Pure-Kotlin cumulative GPU texture budget, unreferenced eviction, and tier-cap controller for
 * [OfflineBuildStudioRenderer].
 *
 * Tracks resident GPU texture count and decoded byte footprint across multiple load passes against
 * [maxOfflineGpuTexturesForTier] and [DressingRoomTextureBudget.maxDecodedBytes], guaranteeing
 * flush + unbind-before-destroy whenever resident textures are evicted.
 */
internal class BuildStudioTextureBudgetController<T : Any>(
    private val textureCache: DressingRoomTextureCache<T>,
) {
    private val residentBytesByKey = LinkedHashMap<DressingRoomTextureKey, Long>()
    private val residentIdsOrder = LinkedHashSet<UUID>()
    private val textureMetadataMap = LinkedHashMap<UUID, TextureData>()
    private val attemptedIds = LinkedHashSet<UUID>()

    var residentBytes: Long = 0L
        private set

    val residentCount: Int
        get() = textureCache.size

    val colorRequiresShaderSrgbDecode: Boolean
        get() = textureCache.colorRequiresShaderSrgbDecode

    val attemptedTextureIds: Set<UUID>
        get() = attemptedIds

    val textureMetadata: Map<UUID, TextureData>
        get() = textureMetadataMap

    fun colorTexture(id: UUID): T? = textureCache.colorTexture(id)

    fun linearTexture(id: UUID): T? = textureCache.linearTexture(id)

    fun normalTexture(id: UUID): T? = textureCache.normalTexture(id)

    fun normalTextureIsRg8(id: UUID): Boolean = textureCache.normalTextureIsRg8(id)

    fun colorTextureRequiresShaderSrgbDecode(id: UUID): Boolean = textureCache.colorTextureRequiresShaderSrgbDecode(id)

    fun hasAllUsages(
        id: UUID,
        usages: Set<TextureUsage> = DEFAULT_SRGB_USAGES,
    ): Boolean {
        val effectiveUsages = if (usages.isEmpty()) DEFAULT_SRGB_USAGES else usages
        for (usage in effectiveUsages) {
            if (!textureCache.contains(DressingRoomTextureKey.forUsage(id, usage))) {
                return false
            }
        }
        return true
    }

    fun hasAllColorSpaces(
        id: UUID,
        spaces: Set<TextureColorSpace> = DEFAULT_SRGB_COLOR_SPACES,
    ): Boolean {
        val effectiveSpaces = if (spaces.isEmpty()) DEFAULT_SRGB_COLOR_SPACES else spaces
        for (space in effectiveSpaces) {
            if (!textureCache.contains(DressingRoomTextureKey(id, space))) {
                return false
            }
        }
        return true
    }

    fun metadataFor(id: UUID): TextureData? = textureMetadataMap[id]

    fun maxTextureCount(deviceTier: DeviceTier): Int = maxOfflineGpuTexturesForTier(deviceTier)

    fun maxDecodedBytes(deviceTier: DeviceTier): Long = DressingRoomTextureBudget.forDeviceTier(deviceTier).maxDecodedBytes

    fun remainingTextureSlots(deviceTier: DeviceTier): Int = (maxTextureCount(deviceTier) - residentCount).coerceAtLeast(0)

    fun remainingDecodedBytes(deviceTier: DeviceTier): Long = (maxDecodedBytes(deviceTier) - residentBytes).coerceAtLeast(0L)

    /**
     * Evicts any resident GPU texture whose [UUID] is no longer present in [activeTextureIds].
     * Flushes Filament once before unbinding and destroying evicted textures (both sRGB and linear
     * entries for each evicted UUID), and cleans up corresponding metadata and attempted-ID
     * entries. If [flushAndWait] returns `false`, defers eviction and returns `0` without unbinding
     * or destroying resident textures.
     */
    fun evictUnreferenced(
        activeTextureIds: Set<UUID>,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val toEvict = ArrayList<UUID>()
        for (id in residentIdsOrder) {
            if (id !in activeTextureIds) {
                val _ = toEvict.add(id)
            }
        }
        val staleAttempts = attemptedIds.filter { it !in activeTextureIds && it !in residentIdsOrder }
        for (id in staleAttempts) {
            val _ = attemptedIds.remove(id)
        }
        if (toEvict.isEmpty()) return 0

        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Enforces [deviceTier] texture count and decoded byte caps against currently resident GPU
     * textures (e.g. after a runtime downgrade in `drainPendingDeviceTier()`), with flush +
     * unbind-before-destroy. When [prioritizedTextureIds] is non-empty, evicts resident textures
     * absent from [prioritizedTextureIds] first and then lowest-priority entries first (retaining
     * selected and nearest prim textures); when empty, falls back to oldest-inserted eviction
     * order. If [flushAndWait] returns `false`, defers eviction and returns `0` without unbinding
     * or destroying resident textures.
     */
    fun enforceTierCap(
        deviceTier: DeviceTier,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
        prioritizedTextureIds: Iterable<UUID> = emptyList(),
    ): Int {
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var projectedCount = residentCount
        var projectedBytes = residentBytes
        val evictionCandidates = buildEvictionOrder(prioritizedTextureIds)
        val toEvict = ArrayList<UUID>()
        for (id in evictionCandidates) {
            if (projectedCount <= maxCount && projectedBytes <= maxBytes) break
            var idSlots = 0
            var idBytes = 0L
            for (usage in TextureUsage.entries) {
                val bytes = residentBytesByKey[DressingRoomTextureKey.forUsage(id, usage)] ?: continue
                idSlots++
                idBytes += bytes
            }
            val _ = toEvict.add(id)
            projectedCount = (projectedCount - idSlots).coerceAtLeast(0)
            projectedBytes = (projectedBytes - idBytes).coerceAtLeast(0L)
        }
        if (toEvict.isEmpty()) return 0

        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Evicts strictly lower-priority resident GPU textures when higher-priority textures in
     * [prioritizedTextureIds] are missing one or more required [TextureColorSpace]s and the
     * [deviceTier] slot cap or decoded byte budget cannot accommodate them.
     *
     * Flushes Filament once before unbinding and destroying evicted textures and clears their
     * metadata and [attemptedTextureIds] entries so they remain reloadable later. Never evicts
     * a resident texture for a missing texture of equal or lower priority. If [flushAndWait]
     * returns `false`, defers eviction and returns `0` without unbinding or destroying resident
     * textures.
     */
    fun evictLowerPriorityForMissing(
        prioritizedTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
        requiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap(),
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        if (residentIdsOrder.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        if (maxCount <= 0 || maxBytes <= 0L) return 0

        val priorityById = buildPriorityRankMap(prioritizedTextureIds)
        if (priorityById.isEmpty()) return 0

        class MissingEntry(
            val priorityRank: Int,
            val neededSlots: Int,
        )

        val missingEntries = ArrayList<MissingEntry>()
        for ((id, rank) in priorityById) {
            val spaces = requiredColorSpaces[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_COLOR_SPACES
            if (hasAllColorSpaces(id, spaces)) continue
            if (id in attemptedIds && id !in residentIdsOrder) continue
            var neededSlots = 0
            for (space in spaces) {
                if (!textureCache.contains(DressingRoomTextureKey(id, space))) {
                    neededSlots++
                }
            }
            if (neededSlots > 0) {
                val _ = missingEntries.add(MissingEntry(priorityRank = rank, neededSlots = neededSlots))
            }
        }
        if (missingEntries.isEmpty()) return 0

        class ResidentEntry(
            val id: UUID,
            val priorityRank: Int,
            val insertionIndex: Int,
            val residentSlots: Int,
            val residentBytes: Long,
        )

        val residentByLowestPriority = ArrayList<ResidentEntry>(residentIdsOrder.size)
        var insertionIndex = 0
        for (id in residentIdsOrder) {
            var idSlots = 0
            var idBytes = 0L
            for (usage in TextureUsage.entries) {
                val bytes = residentBytesByKey[DressingRoomTextureKey.forUsage(id, usage)] ?: continue
                idSlots++
                idBytes += bytes
            }
            val _ = residentByLowestPriority.add(
                ResidentEntry(
                    id = id,
                    priorityRank = priorityById[id] ?: Int.MAX_VALUE,
                    insertionIndex = insertionIndex++,
                    residentSlots = idSlots,
                    residentBytes = idBytes,
                ),
            )
        }
        residentByLowestPriority.sortWith(
            compareByDescending<ResidentEntry> { it.priorityRank }
                .thenBy { it.insertionIndex },
        )

        val avgBytesPerSlot = if (residentCount > 0 && residentBytes > 0L) {
            (residentBytes / residentCount.toLong()).coerceAtLeast(1L)
        } else {
            0L
        }

        var projectedCount = residentCount
        var projectedBytes = residentBytes
        var evictionCursor = 0
        val toEvict = ArrayList<UUID>()

        for (missing in missingEntries) {
            val estimatedNeededBytes = if (avgBytesPerSlot > 0L) {
                minOf(avgBytesPerSlot * missing.neededSlots.toLong(), maxBytes)
            } else {
                0L
            }
            while (
                evictionCursor < residentByLowestPriority.size &&
                residentByLowestPriority[evictionCursor].priorityRank > missing.priorityRank &&
                (projectedCount + missing.neededSlots > maxCount || projectedBytes + estimatedNeededBytes > maxBytes)
            ) {
                val victim = residentByLowestPriority[evictionCursor++]
                val _ = toEvict.add(victim.id)
                projectedCount = (projectedCount - victim.residentSlots).coerceAtLeast(0)
                projectedBytes = (projectedBytes - victim.residentBytes).coerceAtLeast(0L)
            }
            if (projectedCount + missing.neededSlots <= maxCount && projectedBytes + estimatedNeededBytes <= maxBytes) {
                projectedCount += missing.neededSlots
                projectedBytes += estimatedNeededBytes
            }
        }

        if (toEvict.isEmpty()) return 0
        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    private fun buildPriorityRankMap(prioritizedTextureIds: Iterable<UUID>): LinkedHashMap<UUID, Int> {
        val priorityById = LinkedHashMap<UUID, Int>()
        var rank = 0
        for (id in prioritizedTextureIds) {
            if (id !in priorityById) {
                priorityById[id] = rank++
            }
        }
        return priorityById
    }

    private fun buildEvictionOrder(prioritizedTextureIds: Iterable<UUID>): List<UUID> {
        val priorityById = buildPriorityRankMap(prioritizedTextureIds)
        if (priorityById.isEmpty()) {
            return residentIdsOrder.toList()
        }
        val indexed = residentIdsOrder.mapIndexed { idx, id -> id to idx }
        return indexed
            .sortedWith(
                compareByDescending<Pair<UUID, Int>> { priorityById[it.first] ?: Int.MAX_VALUE }
                    .thenBy { it.second },
            )
            .map { it.first }
    }

    /**
     * Clears non-resident entries from [attemptedTextureIds] so previously skipped or oversized
     * textures can be retried after a runtime [DeviceTier] upgrade.
     */
    fun clearUnresidentAttempts() {
        val iter = attemptedIds.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in residentIdsOrder) {
                iter.remove()
            }
        }
    }

    /**
     * Removes any resident [UUID] from [attemptedTextureIds] if it now requires an additional
     * [TextureColorSpace] that is not yet uploaded (for example, a texture already loaded in
     * `SRGB` that is subsequently bound to a `LINEAR` normal or metallic-roughness slot).
     */
    fun clearAttemptsForMissingColorSpaces(requiredColorSpaces: Map<UUID, Set<TextureColorSpace>>) {
        for ((id, spaces) in requiredColorSpaces) {
            if (id in residentIdsOrder && !hasAllColorSpaces(id, spaces)) {
                val _ = attemptedIds.remove(id)
            }
        }
    }

    /**
     * Removes any resident [UUID] from [attemptedTextureIds] if it now requires an additional
     * [TextureUsage] that is not yet uploaded (for example, a texture already loaded as
     * `LINEAR_DATA` that is subsequently bound to a `TANGENT_NORMAL` slot).
     */
    fun clearAttemptsForMissingUsages(requiredUsages: Map<UUID, Set<TextureUsage>>) {
        for ((id, usages) in requiredUsages) {
            if (id in residentIdsOrder && !hasAllUsages(id, usages)) {
                val _ = attemptedIds.remove(id)
            }
        }
    }

    /**
     * Usage-aware variant of [evictLowerPriorityForMissing] that evaluates missing
     * [TextureUsage] slots per texture UUID.
     */
    fun evictLowerPriorityForMissingUsages(
        prioritizedTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
        requiredUsages: Map<UUID, Set<TextureUsage>> = emptyMap(),
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        if (residentIdsOrder.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        if (maxCount <= 0 || maxBytes <= 0L) return 0

        val priorityById = buildPriorityRankMap(prioritizedTextureIds)
        if (priorityById.isEmpty()) return 0

        class MissingEntry(
            val priorityRank: Int,
            val neededSlots: Int,
        )

        val missingEntries = ArrayList<MissingEntry>()
        for ((id, rank) in priorityById) {
            val usages = requiredUsages[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_USAGES
            if (hasAllUsages(id, usages)) continue
            if (id in attemptedIds && id !in residentIdsOrder) continue
            var neededSlots = 0
            for (usage in usages) {
                if (!textureCache.contains(DressingRoomTextureKey.forUsage(id, usage))) {
                    neededSlots++
                }
            }
            if (neededSlots > 0) {
                val _ = missingEntries.add(MissingEntry(priorityRank = rank, neededSlots = neededSlots))
            }
        }
        if (missingEntries.isEmpty()) return 0

        class ResidentEntry(
            val id: UUID,
            val priorityRank: Int,
            val insertionIndex: Int,
            val residentSlots: Int,
            val residentBytes: Long,
        )

        val residentByLowestPriority = ArrayList<ResidentEntry>(residentIdsOrder.size)
        var insertionIndex = 0
        for (id in residentIdsOrder) {
            var idSlots = 0
            var idBytes = 0L
            for (usage in TextureUsage.entries) {
                val bytes = residentBytesByKey[DressingRoomTextureKey.forUsage(id, usage)] ?: continue
                idSlots++
                idBytes += bytes
            }
            val _ = residentByLowestPriority.add(
                ResidentEntry(
                    id = id,
                    priorityRank = priorityById[id] ?: Int.MAX_VALUE,
                    insertionIndex = insertionIndex++,
                    residentSlots = idSlots,
                    residentBytes = idBytes,
                ),
            )
        }
        residentByLowestPriority.sortWith(
            compareByDescending<ResidentEntry> { it.priorityRank }
                .thenBy { it.insertionIndex },
        )

        val avgBytesPerSlot = if (residentCount > 0 && residentBytes > 0L) {
            (residentBytes / residentCount.toLong()).coerceAtLeast(1L)
        } else {
            0L
        }

        var projectedCount = residentCount
        var projectedBytes = residentBytes
        var evictionCursor = 0
        val toEvict = ArrayList<UUID>()

        for (missing in missingEntries) {
            val estimatedNeededBytes = if (avgBytesPerSlot > 0L) {
                minOf(avgBytesPerSlot * missing.neededSlots.toLong(), maxBytes)
            } else {
                0L
            }
            while (
                evictionCursor < residentByLowestPriority.size &&
                residentByLowestPriority[evictionCursor].priorityRank > missing.priorityRank &&
                (projectedCount + missing.neededSlots > maxCount || projectedBytes + estimatedNeededBytes > maxBytes)
            ) {
                val victim = residentByLowestPriority[evictionCursor++]
                val _ = toEvict.add(victim.id)
                projectedCount = (projectedCount - victim.residentSlots).coerceAtLeast(0)
                projectedBytes = (projectedBytes - victim.residentBytes).coerceAtLeast(0L)
            }
            if (projectedCount + missing.neededSlots <= maxCount && projectedBytes + estimatedNeededBytes <= maxBytes) {
                projectedCount += missing.neededSlots
                projectedBytes += estimatedNeededBytes
            }
        }

        if (toEvict.isEmpty()) return 0
        if (!flushAndWait()) return 0
        for (id in toEvict) {
            val _ = evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Usage-aware variant of [selectMissingIdsToLoad] returning active texture IDs missing one or
     * more required [TextureUsage]s.
     */
    fun selectMissingIdsToLoadForUsages(
        activeTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
        requiredUsages: Map<UUID, Set<TextureUsage>> = emptyMap(),
    ): List<UUID> {
        if (remainingTextureSlots(deviceTier) <= 0 || remainingDecodedBytes(deviceTier) <= 0L) {
            return emptyList()
        }
        val missing = ArrayList<UUID>()
        for (id in activeTextureIds) {
            val usages = requiredUsages[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_USAGES
            if (hasAllUsages(id, usages)) continue
            if (id in attemptedIds && id !in residentIdsOrder) continue
            val _ = missing.add(id)
        }
        return missing
    }

    /**
     * Returns active texture IDs that are missing one or more required [TextureColorSpace]s and
     * are not permanently attempted, or an empty list when the cumulative tier count or byte
     * budget is already exhausted.
     */
    fun selectMissingIdsToLoad(
        activeTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
        requiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap(),
    ): List<UUID> {
        if (remainingTextureSlots(deviceTier) <= 0 || remainingDecodedBytes(deviceTier) <= 0L) {
            return emptyList()
        }
        val missing = ArrayList<UUID>()
        for (id in activeTextureIds) {
            val spaces = requiredColorSpaces[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_COLOR_SPACES
            if (hasAllColorSpaces(id, spaces)) continue
            if (id in attemptedIds && id !in residentIdsOrder) continue
            val _ = missing.add(id)
        }
        return missing
    }

    fun markAttempted(id: UUID) {
        val _ = attemptedIds.add(id)
    }

    /**
     * Uploads decoded textures to [textureCache] in each required [TextureColorSpace] (`SRGB`,
     * `LINEAR`, or both when reused across slots) while enforcing cumulative [deviceTier] count
     * and decoded byte ceilings. Textures skipped due to exhausted budget are NOT added to
     * [attemptedTextureIds] so they remain eligible once space opens up.
     *
     * Returns the number of GPU texture entries uploaded.
     */
    fun commitDecodedTextures(
        decoded: Map<UUID, TextureData>,
        deviceTier: DeviceTier,
        requiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap(),
        createTexture: (TextureData, Texture.InternalFormat) -> T?,
    ): Int {
        if (decoded.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var uploadedCount = 0
        for ((id, texData) in decoded) {
            val spaces = requiredColorSpaces[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_COLOR_SPACES
            val texBytes = texData.levels.sumOf { it.size.toLong() }
            if (texBytes <= 0L) continue
            var uploadedAnyForId = false
            for (space in spaces) {
                val key = DressingRoomTextureKey(id, space)
                if (textureCache.contains(key)) continue
                if (residentCount >= maxCount || residentBytes + texBytes > maxBytes) {
                    continue
                }
                textureCache.uploadMissing(
                    keys = listOf(key),
                    decoded = mapOf(id to texData),
                    createTexture = createTexture,
                )
                if (textureCache.contains(key)) {
                    residentBytesByKey[key] = texBytes
                    val _ = residentIdsOrder.add(id)
                    residentBytes += texBytes
                    uploadedCount++
                    uploadedAnyForId = true
                }
            }
            if (uploadedAnyForId) {
                textureMetadataMap[id] = TextureData(
                    width = texData.width,
                    height = texData.height,
                    hasAlpha = texData.hasAlpha,
                    levels = emptyList(),
                    isFullyTransparent = texData.isFullyTransparent,
                    isTopDown = texData.isTopDown,
                )
            }
            if (hasAllColorSpaces(id, spaces)) {
                val _ = attemptedIds.add(id)
            }
        }
        return uploadedCount
    }

    /**
     * Uploads usage-prepared mip-chain [TextureData] entries (compressed ASTC/ETC2, packed RG8/RGBA8
     * normals, or sRGB/linear mip chains) to [textureCache] while enforcing cumulative [deviceTier]
     * count and byte ceilings using the actual uploaded mip-chain GPU byte footprint.
     */
    fun commitPreparedTextures(
        prepared: Map<DressingRoomTextureKey, TextureData>,
        deviceTier: DeviceTier,
        requiredUsages: Map<UUID, Set<TextureUsage>> = emptyMap(),
        createTexture: (DressingRoomTextureKey, TextureData) -> StudioUploadedTexture<T>?,
    ): Int {
        if (prepared.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var uploadedCount = 0
        val touchedIds = LinkedHashSet<UUID>(prepared.size)
        for ((key, texData) in prepared) {
            val _ = touchedIds.add(key.id)
            if (textureCache.contains(key)) continue
            val estimatedBytes = TextureEviction.gpuBytes(texData).coerceAtLeast(
                texData.levels.sumOf { it.size.toLong() },
            )
            if (estimatedBytes <= 0L) continue
            if (residentCount >= maxCount || residentBytes + estimatedBytes > maxBytes) {
                continue
            }
            val uploaded = textureCache.uploadPreparedEntry(
                key = key,
                texData = texData,
                createTexture = createTexture,
            ) ?: continue
            val trackedBytes = uploaded.gpuBytes.coerceAtLeast(1L)
            residentBytesByKey[key] = trackedBytes
            val _ = residentIdsOrder.add(key.id)
            residentBytes += trackedBytes
            uploadedCount++
            if (key.usage.isSrgbColor || key.id !in textureMetadataMap) {
                textureMetadataMap[key.id] = TextureData(
                    width = texData.width,
                    height = texData.height,
                    hasAlpha = texData.hasAlpha,
                    levels = emptyList(),
                    isFullyTransparent = texData.isFullyTransparent,
                    isTopDown = texData.isTopDown,
                )
            }
        }
        for (id in touchedIds) {
            val usages = requiredUsages[id]?.takeIf { it.isNotEmpty() } ?: DEFAULT_SRGB_USAGES
            if (hasAllUsages(id, usages)) {
                val _ = attemptedIds.add(id)
            }
        }
        return uploadedCount
    }

    /**
     * Evicts any resident GPU textures matching [ids], unbinding each before destruction, and
     * clears their tracked byte counts, ordering, metadata, and attempted-ID entries.
     *
     * Returns the number of GPU texture entries destroyed.
     */
    fun evictIds(
        ids: Iterable<UUID>,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        var evictedCount = 0
        for (id in ids) {
            evictedCount += evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return evictedCount
    }

    /**
     * Evicts all resident GPU textures, unbinding each before destruction, and clears metadata and
     * evicted entries from [attemptedTextureIds].
     */
    fun evictAll(
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val evictedIds = residentIdsOrder.toList()
        textureCache.destroyAll { tex ->
            onBeforeDestroyTexture(tex)
            destroyTexture(tex)
        }
        residentBytesByKey.clear()
        residentIdsOrder.clear()
        residentBytes = 0L
        textureMetadataMap.clear()
        for (id in evictedIds) {
            val _ = attemptedIds.remove(id)
        }
        return evictedIds.size
    }

    /** Drops all CPU-side tracking without touching native GPU handles (abandoned teardown). */
    fun clearCpuOnly() {
        textureCache.clear()
        residentBytesByKey.clear()
        residentIdsOrder.clear()
        residentBytes = 0L
        textureMetadataMap.clear()
        attemptedIds.clear()
    }

    private fun evictSingleIdLocked(
        id: UUID,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val removed = textureCache.remove(id)
        for (tex in removed) {
            onBeforeDestroyTexture(tex)
            destroyTexture(tex)
        }
        var removedBytes = 0L
        for (usage in TextureUsage.entries) {
            removedBytes += residentBytesByKey.remove(DressingRoomTextureKey.forUsage(id, usage)) ?: 0L
        }
        val _ = residentIdsOrder.remove(id)
        residentBytes = (residentBytes - removedBytes).coerceAtLeast(0L)
        val _ = textureMetadataMap.remove(id)
        val _ = attemptedIds.remove(id)
        return removed.size
    }

    companion object {
        private val DEFAULT_SRGB_COLOR_SPACES: Set<TextureColorSpace> = setOf(TextureColorSpace.SRGB)
        private val DEFAULT_SRGB_USAGES: Set<TextureUsage> = setOf(TextureUsage.SRGB_COLOR)
    }
}

internal data class BuildStudioTrimResult(
    val completed: Boolean,
    val evictedTextures: Int,
)

/**
 * Shared Filament resource cleanup contract used by [BuildStudioTrimCoordinator] across
 * [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer].
 */
internal interface FilamentBuildStudioTrimHost<T : Any> {
    fun cancelTextureLoad()
    fun clearSceneGeometry()
    fun flushAndWait(reason: String): Boolean
    fun onBeforeDestroyTexture(texture: T)
    fun destroyTexture(texture: T)
    fun evictAuxiliaryGpuTextures(): Int = 0
    fun trimMaterials(aggressive: Boolean)
    fun reclaimRetiredMaterials()
    fun clearStagingPool()
    fun clearSessionCaches() = Unit
    fun releaseScratchBuffers() = Unit
    fun markSceneGeometryDirty()
    fun requestPostDrainFrame(fromStoppedHandler: Boolean)
}

/**
 * Reusable Filament-backed [FilamentBuildStudioTrimHost] implementation shared by
 * [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer].
 */
internal class FilamentEngineBuildStudioTrimHost(
    private val engine: Engine,
    private val logTag: String,
    private val logScope: String,
    private val materialsProvider: () -> Materials?,
    private val stagingBufferPool: DressingRoomStagingBufferPool,
    private val textureLoadQueue: BuildStudioTextureLoadQueue,
    private val onCancelTextureLoadJobs: () -> Unit,
    private val onClearSceneGeometry: () -> Unit,
    private val onEvictAuxiliaryGpuTextures: () -> Int = { 0 },
    private val onReclaimRetiredMaterials: () -> Unit,
    private val onClearSessionCaches: () -> Unit = {},
    private val onMarkSceneGeometryDirty: () -> Unit,
    private val onRequestPostDrainFrame: (fromStoppedHandler: Boolean) -> Unit,
) : FilamentBuildStudioTrimHost<Texture> {
    override fun cancelTextureLoad() {
        textureLoadQueue.clearPendingAndInFlight()
        onCancelTextureLoadJobs()
    }

    override fun clearSceneGeometry() = onClearSceneGeometry()

    override fun flushAndWait(reason: String): Boolean = flushFilamentEngineBounded(
        timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
        flushAndWait = { ns -> engine.flushAndWait(ns) },
        onTimeout = { waitedNanos ->
            Log.w(
                logTag,
                "Filament engine.flushAndWait($waitedNanos ns) timed out during $logScope $reason; deferring teardown",
            )
        },
    )

    override fun onBeforeDestroyTexture(texture: Texture) {
        materialsProvider()?.onBeforeDestroyTexture(texture, null)
    }

    override fun destroyTexture(texture: Texture) = engine.destroyTexture(texture)

    override fun evictAuxiliaryGpuTextures(): Int = onEvictAuxiliaryGpuTextures()

    override fun trimMaterials(aggressive: Boolean) {
        materialsProvider()?.trimCaches(aggressive = aggressive)
    }

    override fun reclaimRetiredMaterials() = onReclaimRetiredMaterials()

    override fun clearStagingPool() = stagingBufferPool.clear()

    override fun clearSessionCaches() = onClearSessionCaches()

    override fun releaseScratchBuffers() = Geometry.releaseScratchBuffers()

    override fun markSceneGeometryDirty() = onMarkSceneGeometryDirty()

    override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = onRequestPostDrainFrame(fromStoppedHandler)
}

/**
 * Pure-Kotlin coordinator for memory-trim eviction, GPU cache flushes, and lazy post-trim texture
 * reload across [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer].
 */
internal class BuildStudioTrimCoordinator<T : Any>(
    private val textureController: BuildStudioTextureBudgetController<T>,
) {
    @Volatile
    var texturesEvictedByTrim: Boolean = false
        private set

    fun executeNormalTrim(
        host: FilamentBuildStudioTrimHost<T>,
        aggressive: Boolean = false,
        fromStoppedHandler: Boolean = false,
        flushReason: String = "memory trim",
    ): BuildStudioTrimResult {
        host.cancelTextureLoad()
        if (!host.flushAndWait(flushReason)) {
            host.clearStagingPool()
            host.clearSessionCaches()
            host.releaseScratchBuffers()
            return BuildStudioTrimResult(completed = false, evictedTextures = 0)
        }
        host.clearSceneGeometry()
        val evictedMainCount = textureController.evictAll(
            onBeforeDestroyTexture = host::onBeforeDestroyTexture,
            destroyTexture = host::destroyTexture,
        )
        val evictedAuxiliaryCount = host.evictAuxiliaryGpuTextures().coerceAtLeast(0)
        val evictedCount = evictedMainCount + evictedAuxiliaryCount
        host.trimMaterials(aggressive = aggressive)
        host.reclaimRetiredMaterials()
        host.clearStagingPool()
        host.clearSessionCaches()
        host.releaseScratchBuffers()
        if (evictedCount > 0) {
            texturesEvictedByTrim = true
        }
        host.markSceneGeometryDirty()
        host.requestPostDrainFrame(fromStoppedHandler = fromStoppedHandler)
        return BuildStudioTrimResult(completed = true, evictedTextures = evictedCount)
    }

    /**
     * Executes a pending memory trim for [tier] through [host], synchronizes [textureLoadQueue]
     * with remaining attempted texture IDs, runs [onAggressiveTrimCompleted] if an aggressive
     * recoverable trim succeeded, and updates [trimDispatcher] retries based on completion.
     */
    fun drainTrim(
        tier: MemoryTrimTier,
        host: FilamentBuildStudioTrimHost<T>,
        textureLoadQueue: BuildStudioTextureLoadQueue,
        trimDispatcher: RenderThreadTrimDispatcher,
        fromStoppedHandler: Boolean = false,
        onAggressiveTrimCompleted: () -> Unit = {},
    ): BuildStudioTrimResult {
        val result = executeNormalTrim(
            host = host,
            aggressive = tier.isAggressive,
            fromStoppedHandler = fromStoppedHandler,
            flushReason = "memory trim ($tier)",
        )
        if (result.completed && tier.isAggressive) {
            onAggressiveTrimCompleted()
        }
        textureLoadQueue.retainAttempted(textureController.attemptedTextureIds)
        if (!result.completed) {
            val _ = trimDispatcher.scheduleRetry(tier)
        } else {
            trimDispatcher.resetRetries()
        }
        return result
    }

    /**
     * Executes a GPU cache invalidation flush (triggered by active-grid or bucket cache clears)
     * on the owning render thread.
     *
     * When [flushTextures] is true, waits for bounded Filament engine flush before destroying
     * uploaded GPU textures and returns `completed = false` on timeout so the caller can re-arm
     * its coalescing flush signal without leaking or tearing down live textures prematurely.
     */
    fun executeGpuCacheFlush(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        host: FilamentBuildStudioTrimHost<T>,
        fromStoppedHandler: Boolean = false,
        flushReason: String = "GPU cache flush",
    ): BuildStudioTrimResult {
        if (!flushTextures && !flushGeometry) {
            return BuildStudioTrimResult(completed = true, evictedTextures = 0)
        }
        host.cancelTextureLoad()
        if (flushTextures) {
            if (!host.flushAndWait(flushReason)) {
                host.clearStagingPool()
                host.clearSessionCaches()
                host.releaseScratchBuffers()
                return BuildStudioTrimResult(completed = false, evictedTextures = 0)
            }
            host.clearSceneGeometry()
            val evictedMainCount = textureController.evictAll(
                onBeforeDestroyTexture = host::onBeforeDestroyTexture,
                destroyTexture = host::destroyTexture,
            )
            textureController.clearUnresidentAttempts()
            val evictedAuxiliaryCount = host.evictAuxiliaryGpuTextures().coerceAtLeast(0)
            val evictedCount = evictedMainCount + evictedAuxiliaryCount
            host.trimMaterials(aggressive = false)
            host.reclaimRetiredMaterials()
            host.clearStagingPool()
            host.clearSessionCaches()
            host.releaseScratchBuffers()
            texturesEvictedByTrim = true
            host.markSceneGeometryDirty()
            host.requestPostDrainFrame(fromStoppedHandler = fromStoppedHandler)
            return BuildStudioTrimResult(completed = true, evictedTextures = evictedCount)
        }
        host.clearSceneGeometry()
        host.trimMaterials(aggressive = false)
        host.reclaimRetiredMaterials()
        host.clearStagingPool()
        host.clearSessionCaches()
        host.releaseScratchBuffers()
        texturesEvictedByTrim = true
        host.markSceneGeometryDirty()
        host.requestPostDrainFrame(fromStoppedHandler = fromStoppedHandler)
        return BuildStudioTrimResult(completed = true, evictedTextures = 0)
    }

    /**
     * Consumes and drains any pending GPU cache flush signal through [host], synchronizing
     * [textureLoadQueue], re-queueing the signal on timeout, and invoking [onFlushResult] so
     * callers can apply renderer-specific stopped-state retry policy.
     */
    fun drainGpuCacheFlush(
        pendingSignal: PendingGpuCacheFlushSignal,
        host: FilamentBuildStudioTrimHost<T>,
        textureLoadQueue: BuildStudioTextureLoadQueue,
        fromStoppedHandler: Boolean = false,
        onFlushResult: (completed: Boolean) -> Unit = {},
    ): BuildStudioTrimResult? {
        val request = pendingSignal.consume() ?: return null
        val result = executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            host = host,
            fromStoppedHandler = fromStoppedHandler,
        )
        textureLoadQueue.retainAttempted(textureController.attemptedTextureIds)
        if (!result.completed) {
            pendingSignal.request(
                flushTextures = request.flushTextures,
                flushGeometry = request.flushGeometry,
                flushMedia = request.flushMedia,
            )
        }
        onFlushResult(result.completed)
        return result
    }

    /**
     * Triggers [startTextureLoad] at most once after a normal trim evicted GPU textures, only when
     * rendering is active with a valid `SwapChain` and no texture load job is currently running.
     */
    fun reloadEvictedTexturesIfNeeded(
        hasValidSwapChain: Boolean,
        isLoadRunning: Boolean,
        startTextureLoad: () -> Unit,
    ): Boolean {
        if (!texturesEvictedByTrim || !hasValidSwapChain || isLoadRunning) {
            return false
        }
        texturesEvictedByTrim = false
        startTextureLoad()
        return true
    }

    fun onTexturesUploaded() {
        texturesEvictedByTrim = false
    }
}

/**
 * Pure-Kotlin ordering contract for device-tier transitions in [OfflineBuildStudioRenderer]:
 * when extended PBR disables, clears split clearcoat/sheen caches BEFORE reclaiming retired
 * `MaterialInstance` objects so newly retired materials reclaim in the same pass.
 */
internal fun applyBuildStudioTierTransitionCleanup(
    evictedTextures: Int,
    coreLitSwapped: Boolean,
    nextExtendedPbrEnabled: Boolean,
    clearSplitExtendedPbr: () -> Int,
    reclaimRetiredMaterials: () -> Unit,
    scheduleExtendedPbrAttachment: () -> Unit,
) {
    val clearedSplitTextures = if (!nextExtendedPbrEnabled) {
        clearSplitExtendedPbr().coerceAtLeast(0)
    } else {
        0
    }
    if (evictedTextures > 0 || coreLitSwapped || clearedSplitTextures > 0) {
        reclaimRetiredMaterials()
    }
    if (nextExtendedPbrEnabled) {
        scheduleExtendedPbrAttachment()
    }
}

internal data class BuildStudioSplitExtendedPbrPackBatch<C : Any, S : Any>(
    val packedClearcoat: Map<SplitClearcoatKey, C> = emptyMap(),
    val packedSheen: Map<SplitSheenKey, S> = emptyMap(),
)

/**
 * Pure-Kotlin coalescing scheduler for background split clearcoat/sheen PBR packing.
 *
 * Tracks a monotonic [currentGeneration] and a pending-reschedule flag so concurrent schedule
 * requests during an active pack job trigger one coalesced follow-up pass for any remaining
 * missing active keys, while trims, GPU cache flushes, grid changes, and extended PBR tier
 * downgrades invalidate in-flight results before upload.
 */
internal class BuildStudioSplitExtendedPbrPackScheduler<C : Any, S : Any>(
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private var generation: Long = 0L
    private var activeJob: Job? = null
    private var reschedulePending: Boolean = false
    private var lastGridKey: String? = null

    val currentGeneration: Long
        get() = generation

    val isActive: Boolean
        get() = activeJob?.isActive == true

    val hasPendingReschedule: Boolean
        get() = reschedulePending

    /**
     * Increments [currentGeneration], cancels any in-flight pack job, and clears pending
     * reschedules (unless [clearPendingReschedule] is false).
     */
    fun invalidate(clearPendingReschedule: Boolean = true) {
        generation++
        activeJob?.cancel()
        activeJob = null
        if (clearPendingReschedule) {
            reschedulePending = false
        }
    }

    fun schedule(
        scope: CoroutineScope,
        gridKey: () -> String,
        isDestroyed: () -> Boolean,
        isExtendedPbrEnabled: () -> Boolean,
        collectActiveKeys: () -> BuildStudioSplitExtendedPbrKeys,
        isClearcoatMissing: (SplitClearcoatKey) -> Boolean,
        isSheenMissing: (SplitSheenKey) -> Boolean,
        packWork: suspend (
            missingClearcoat: List<SplitClearcoatKey>,
            missingSheen: List<SplitSheenKey>,
            effectiveGridKey: String,
        ) -> BuildStudioSplitExtendedPbrPackBatch<C, S>,
        onClearcoatAttempted: (SplitClearcoatKey) -> Unit,
        onSheenAttempted: (SplitSheenKey) -> Unit,
        uploadClearcoat: (SplitClearcoatKey, C) -> Boolean,
        uploadSheen: (SplitSheenKey, S) -> Boolean,
        onUploadedAny: () -> Unit,
    ) {
        if (isDestroyed()) return
        val effectiveGrid = gridKey()
        val previousGrid = lastGridKey
        if (previousGrid != null && previousGrid != effectiveGrid) {
            invalidate(clearPendingReschedule = true)
        }
        lastGridKey = effectiveGrid
        if (!isExtendedPbrEnabled()) return
        if (activeJob?.isActive == true) {
            reschedulePending = true
            return
        }
        val activeKeys = collectActiveKeys()
        if (activeKeys.isEmpty) return
        val missingClearcoat = activeKeys.clearcoatKeys.filter(isClearcoatMissing)
        val missingSheen = activeKeys.sheenKeys.filter(isSheenMissing)
        if (missingClearcoat.isEmpty() && missingSheen.isEmpty()) return

        val launchGeneration = generation
        val launchGridKey = effectiveGrid
        var launchedJob: Job? = null
        launchedJob = scope.launch {
            val batch = packWork(missingClearcoat, missingSheen, launchGridKey)
            withContext(mainDispatcher) {
                val thisJob = launchedJob
                if (activeJob === thisJob) {
                    activeJob = null
                }
                val currentGrid = gridKey()
                val gridChanged = currentGrid != launchGridKey
                if (gridChanged && generation == launchGeneration) {
                    generation++
                    lastGridKey = currentGrid
                }
                val generationMatches = generation == launchGeneration
                if (!isDestroyed() && generationMatches && isExtendedPbrEnabled()) {
                    val currentActiveKeys = collectActiveKeys()
                    var uploadedAny = false
                    for (key in missingClearcoat) {
                        if (key !in currentActiveKeys.clearcoatKeys) continue
                        onClearcoatAttempted(key)
                        val packed = batch.packedClearcoat[key] ?: continue
                        if (uploadClearcoat(key, packed)) {
                            uploadedAny = true
                        }
                    }
                    for (key in missingSheen) {
                        if (key !in currentActiveKeys.sheenKeys) continue
                        onSheenAttempted(key)
                        val packed = batch.packedSheen[key] ?: continue
                        if (uploadSheen(key, packed)) {
                            uploadedAny = true
                        }
                    }
                    if (uploadedAny) {
                        onUploadedAny()
                    }
                }
                val shouldReschedule = (generationMatches && reschedulePending) || gridChanged
                if (generationMatches || gridChanged) {
                    reschedulePending = false
                }
                if (shouldReschedule && !isDestroyed() && isExtendedPbrEnabled()) {
                    schedule(
                        scope = scope,
                        gridKey = gridKey,
                        isDestroyed = isDestroyed,
                        isExtendedPbrEnabled = isExtendedPbrEnabled,
                        collectActiveKeys = collectActiveKeys,
                        isClearcoatMissing = isClearcoatMissing,
                        isSheenMissing = isSheenMissing,
                        packWork = packWork,
                        onClearcoatAttempted = onClearcoatAttempted,
                        onSheenAttempted = onSheenAttempted,
                        uploadClearcoat = uploadClearcoat,
                        uploadSheen = uploadSheen,
                        onUploadedAny = onUploadedAny,
                    )
                }
            }
        }
        activeJob = launchedJob
    }
}
