package app.linkpoint.core.benchmark

import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

data class CanonicalTextureSpec(
    val seed: Int,
    val dimension: Int,
    val regionIndex: Int,
)

data class CanonicalDynamicMotionTarget(
    val localId: Long,
    val basePosition: Vec3,
    val isAvatar: Boolean,
    val phaseOffset: Double,
)

data class CanonicalLoopbackRegion(
    val index: Int,
    val name: String,
    val gridX: Int,
    val gridY: Int,
    val primTextureIds: List<UUID>,
    val primTextureDimensions: List<Int>,
    val terrainTextureIds: List<UUID>,
    val terrainTextureDimension: Int,
    val staticMeshAssetIds: List<UUID>,
    val riggedMeshAssetIds: List<UUID>,
    val pbrMaterialIds: List<UUID>,
    val legacyMaterialIds: List<UUID>,
    val sculptTextureId: UUID? = null,
    val sculptTextureDimension: Int? = null,
    val expectedObjectCount: Int = 0,
) {
    val meshAssetId: UUID
        get() = staticMeshAssetIds.first()

    val avatarMeshAssetId: UUID
        get() = riggedMeshAssetIds.first()

    val regionHandle: Long
        get() = ((gridX.toLong() * 256L) shl 32) or (gridY.toLong() * 256L)

    val uncompressedPrimTextureBytes: Long
        get() = primTextureDimensions.sumOf { dim -> dim.toLong() * dim.toLong() * 4L }

    val uncompressedTerrainTextureBytes: Long
        get() = terrainTextureIds.size.toLong() *
            terrainTextureDimension.toLong() * terrainTextureDimension.toLong() * 4L

    val uncompressedSculptTextureBytes: Long
        get() = sculptTextureDimension?.let { dim -> dim.toLong() * dim.toLong() * 4L } ?: 0L

    val uncompressedTotalTextureBytes: Long
        get() = uncompressedPrimTextureBytes + uncompressedTerrainTextureBytes + uncompressedSculptTextureBytes
}

data class CanonicalRegionExpectedAssets(
    val textureIds: Set<UUID>,
    val meshIds: Set<UUID>,
    val pbrMaterialIds: Set<UUID>,
    val legacyMaterialIds: Set<UUID>,
) {
    val totalCount: Int
        get() = textureIds.size + meshIds.size + pbrMaterialIds.size + legacyMaterialIds.size
}

data class CanonicalLoopbackScenePlan(
    val packets: List<Outgoing>,
    val dynamicTargets: List<CanonicalDynamicMotionTarget>,
    val objectUpdateCount: Int,
    val animeshObjectCount: Int,
    val particleObjectCount: Int,
    val avatarAppearancePacketCount: Int,
    val avatarAnimationPacketCount: Int,
    val assignedLocalIds: List<Long>,
)

/**
 * Pure-JVM canonical loopback scene and asset engine shared by `:macrobenchmark`
 * (`BenchmarkWorkloadServer`) and `:app` `androidTest` (`AndroidLoopbackMultiRegionGrid`).
 *
 * Consumes every canonical budget field from [CanonicalWorkloadTier] (linksets, linked children,
 * standalone prims, sculpts, static/rigged multi-LOD meshes, PBR & legacy materials, mixed
 * `textureDimensions`, BoM wearable visual params, animesh, particles, remote avatars, and
 * periodic `ImprovedTerseObjectUpdate` targets) with collision-free sequential per-region local IDs.
 */
class CanonicalLoopbackEngine(
    val tierSpec: CanonicalWorkloadTier,
    regionCount: Int = tierSpec.regionCount,
    regionNameProvider: (Int) -> String = { idx -> "Bench ${tierSpec.id} %02d".format(idx) },
    textureDimensionsOverride: List<Int>? = null,
    private val assetNamespace: UUID? = null,
    private val localAgentId: UUID = DEFAULT_AGENT_ID,
    private val j2kSeedBands: Int? = null,
) {
    val effectiveRegionCount: Int = regionCount.coerceAtLeast(1)

    val effectiveTextureDimensions: List<Int> = (
        textureDimensionsOverride?.takeIf { it.isNotEmpty() }
            ?: tierSpec.textureDimensions
        ).also { dims ->
        require(dims.all { it > 0 }) { "Texture dimensions must be positive (was $dims)" }
    }

    val regionLocalIdStride: Long = computeRegionLocalIdStride(tierSpec)

    private fun assetId(prefix: Long, regionIndex: Int, slot: Int): UUID {
        val base = CanonicalLoopbackCodec.regionUuid(prefix, regionIndex, slot)
        return if (assetNamespace != null) {
            UUID.nameUUIDFromBytes("$assetNamespace:$base".toByteArray(Charsets.UTF_8))
        } else {
            base
        }
    }

    val regions: List<CanonicalLoopbackRegion> = List(effectiveRegionCount) { idx ->
        val primDims = List(tierSpec.textureBudgetPerRegion) { slot ->
            effectiveTextureDimensions[slot % effectiveTextureDimensions.size]
        }
        val terrainDim = effectiveTextureDimensions.first()
        val hasSculpt = tierSpec.sculptCount > 0
        CanonicalLoopbackRegion(
            index = idx,
            name = regionNameProvider(idx),
            gridX = 1000 + idx,
            gridY = 1001,
            primTextureIds = List(tierSpec.textureBudgetPerRegion) { slot ->
                assetId(0xB0B0B0B0L, idx, slot + 1)
            },
            primTextureDimensions = primDims,
            terrainTextureIds = List(4) { slot ->
                assetId(0xB0B0B0B1L, idx, slot + 1)
            },
            terrainTextureDimension = terrainDim,
            staticMeshAssetIds = List(maxOf(1, tierSpec.staticMeshVariantCount)) { slot ->
                assetId(0xB1B1B1B1L, idx, slot + 1)
            },
            riggedMeshAssetIds = List(maxOf(1, tierSpec.riggedMeshVariantCount)) { slot ->
                assetId(0xB1B1B1B2L, idx, slot + 1)
            },
            pbrMaterialIds = List(tierSpec.pbrMaterialCount) { slot ->
                assetId(0xB2B2B2B2L, idx, slot + 1)
            },
            legacyMaterialIds = List(LEGACY_MATERIALS_PER_REGION) { slot ->
                assetId(0xB3B3B3B3L, idx, slot + 1)
            },
            sculptTextureId = if (hasSculpt) assetId(0xB4B4B4B4L, idx, 1) else null,
            sculptTextureDimension = if (hasSculpt) terrainDim else null,
            expectedObjectCount = expectedRegionObjectCount(tierSpec),
        )
    }

    val regionByHandle: Map<Long, CanonicalLoopbackRegion> = regions.associateBy { it.regionHandle }
    val regionByLowerName: Map<String, CanonicalLoopbackRegion> = regions.associateBy { it.name.lowercase() }

    val textureSpecById: Map<UUID, CanonicalTextureSpec> = buildMap {
        val bandStride = maxOf(64, tierSpec.textureBudgetPerRegion + 8)
        for (region in regions) {
            val seedBand = if (j2kSeedBands != null && j2kSeedBands > 0) {
                region.index % j2kSeedBands
            } else {
                region.index
            }
            region.primTextureIds.forEachIndexed { slot, id ->
                val dim = region.primTextureDimensions[slot]
                val seed = if (j2kSeedBands != null && j2kSeedBands > 0) {
                    seedBand * bandStride + slot + 1
                } else {
                    region.index * 37 + slot + 1
                }
                put(id, CanonicalTextureSpec(seed = seed, dimension = dim, regionIndex = region.index))
            }
            region.terrainTextureIds.forEachIndexed { slot, id ->
                val seed = if (j2kSeedBands != null && j2kSeedBands > 0) {
                    seedBand * bandStride + tierSpec.textureBudgetPerRegion + slot + 1
                } else {
                    region.index * 37 + slot + 19
                }
                put(id, CanonicalTextureSpec(seed = seed, dimension = region.terrainTextureDimension, regionIndex = region.index))
            }
            region.sculptTextureId?.let { id ->
                val seed = if (j2kSeedBands != null && j2kSeedBands > 0) {
                    seedBand * bandStride + tierSpec.textureBudgetPerRegion + 5
                } else {
                    region.index * 37 + 99
                }
                put(id, CanonicalTextureSpec(seed = seed, dimension = region.sculptTextureDimension ?: region.terrainTextureDimension, regionIndex = region.index))
            }
        }
    }

    val meshPayloadsById: Map<UUID, ByteArray> = buildMap {
        for (region in regions) {
            region.staticMeshAssetIds.forEachIndexed { slot, id ->
                put(id, CanonicalLoopbackCodec.STATIC_MULTI_LOD_MESHES[slot % CanonicalLoopbackCodec.STATIC_MULTI_LOD_MESHES.size])
            }
            region.riggedMeshAssetIds.forEachIndexed { slot, id ->
                put(id, CanonicalLoopbackCodec.RIGGED_MULTI_LOD_MESHES[slot % CanonicalLoopbackCodec.RIGGED_MULTI_LOD_MESHES.size])
            }
        }
    }

    val meshRegionById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            for (id in region.staticMeshAssetIds) {
                put(id, region.index)
            }
            for (id in region.riggedMeshAssetIds) {
                put(id, region.index)
            }
        }
    }

    val pbrMaterialPayloads: Map<UUID, ByteArray> = buildMap {
        for (region in regions) {
            region.pbrMaterialIds.forEachIndexed { slot, matId ->
                put(matId, CanonicalLoopbackCodec.buildPbrMaterialPayload(region.primTextureIds, slot))
            }
        }
    }

    val pbrMaterialRegionById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            for (matId in region.pbrMaterialIds) {
                put(matId, region.index)
            }
        }
    }

    val legacyMaterialMaps: Map<UUID, Map<String, Any>> = buildMap {
        for (region in regions) {
            region.legacyMaterialIds.forEachIndexed { slot, matId ->
                put(matId, CanonicalLoopbackCodec.buildLegacyMaterialMap(region.primTextureIds, slot))
            }
        }
    }

    val legacyMaterialRegionById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            for (matId in region.legacyMaterialIds) {
                put(matId, region.index)
            }
        }
    }

    fun textureDimensionFor(id: UUID): Int? = textureSpecById[id]?.dimension

    fun textureRegionFor(id: UUID): Int? = textureSpecById[id]?.regionIndex

    fun meshRegionFor(id: UUID): Int? = meshRegionById[id]

    fun pbrMaterialRegionFor(id: UUID): Int? = pbrMaterialRegionById[id]

    fun legacyMaterialRegionFor(id: UUID): Int? = legacyMaterialRegionById[id]

    fun expectedSceneAssetsForRegion(regionIndex: Int): CanonicalRegionExpectedAssets {
        val region = regions[regionIndex]
        val expectedTextures = LinkedHashSet<UUID>(
            region.primTextureIds.size + region.terrainTextureIds.size + if (region.sculptTextureId != null) 1 else 0,
        ).apply {
            val _ = addAll(region.primTextureIds)
            val _ = addAll(region.terrainTextureIds)
            region.sculptTextureId?.let { val _ = add(it) }
        }
        val expectedMeshes = LinkedHashSet<UUID>().apply {
            val usesStaticMeshes = tierSpec.linksetMeshChildCount > 0 ||
                (
                    tierSpec.rootMeshCount > tierSpec.animeshCount &&
                        (tierSpec.staticMeshVariantCount > 0 || tierSpec.riggedMeshVariantCount == 0)
                    )
            val usesRiggedMeshes = tierSpec.animeshCount > 0 ||
                tierSpec.remoteAvatarCount > 0 ||
                (tierSpec.rootMeshCount > 0 && tierSpec.riggedMeshVariantCount > 0 && tierSpec.staticMeshVariantCount == 0)
            if (usesStaticMeshes) {
                val _ = addAll(region.staticMeshAssetIds)
            }
            if (usesRiggedMeshes) {
                val _ = addAll(region.riggedMeshAssetIds)
            }
        }
        return CanonicalRegionExpectedAssets(
            textureIds = expectedTextures,
            meshIds = expectedMeshes,
            pbrMaterialIds = region.pbrMaterialIds.toSet(),
            legacyMaterialIds = region.legacyMaterialIds.toSet(),
        )
    }

    fun resolveTexturePayload(id: UUID): ByteArray? {
        val spec = textureSpecById[id] ?: return null
        return CanonicalLoopbackCodec.getOrEncodeSyntheticJ2k(spec.seed, spec.dimension)
    }

    fun resolveMeshPayload(id: UUID): ByteArray? = meshPayloadsById[id]

    fun resolvePbrMaterialPayload(id: UUID): ByteArray? = pbrMaterialPayloads[id]

    fun buildRenderMaterialsResponse(requestBody: ByteArray): ByteArray = CanonicalLoopbackCodec.buildRenderMaterialsResponse(requestBody, legacyMaterialMaps)

    fun buildRegionScene(
        region: CanonicalLoopbackRegion,
        agentId: UUID = localAgentId,
        localAvatarFlying: Boolean = false,
    ): CanonicalLoopbackScenePlan {
        val packets = ArrayList<Outgoing>(expectedRegionObjectCount(tierSpec) + tierSpec.remoteAvatarCount * 2 + 8)
        val assignedLocalIds = ArrayList<Long>(expectedRegionObjectCount(tierSpec))
        val dynamicTargets = ArrayList<CanonicalDynamicMotionTarget>()
        val fallbackDynamicTargets = ArrayList<CanonicalDynamicMotionTarget>()

        var remainingParticles = tierSpec.particleEmitterCount
        var remainingLinksetMeshChildren = tierSpec.linksetMeshChildCount
        var objectUpdateCount = 0
        var animeshCount = 0
        var particleCount = 0
        var avatarAppearanceCount = 0
        var avatarAnimationCount = 0

        var nextLocalId = REGION_LOCAL_ID_BASE + region.index.toLong() * regionLocalIdStride
        var nextPrimTextureIndex = 0

        fun allocLocalId(): Long {
            val id = nextLocalId
            nextLocalId += 1L
            val _ = assignedLocalIds.add(id)
            return id
        }

        fun nextPrimTextureId(): UUID {
            require(region.primTextureIds.isNotEmpty()) {
                "Region ${region.index} in tier '${tierSpec.id}' must define at least one prim texture"
            }
            val id = region.primTextureIds[nextPrimTextureIndex % region.primTextureIds.size]
            nextPrimTextureIndex += 1
            return id
        }

        fun nextParticleBlock(texId: UUID): ByteArray = if (remainingParticles > 0) {
            remainingParticles -= 1
            particleCount += 1
            CanonicalLoopbackCodec.encodeParticleBlock(texId)
        } else {
            ByteArray(0)
        }

        fun recordFallback(localId: Long, position: Vec3, idx: Int) {
            if (fallbackDynamicTargets.size < MAX_FALLBACK_TERSE_TARGETS) {
                val _ = fallbackDynamicTargets.add(
                    CanonicalDynamicMotionTarget(
                        localId = localId,
                        basePosition = position,
                        isAvatar = false,
                        phaseOffset = idx.toDouble() * 0.55,
                    ),
                )
            }
        }

        // 1. Canonical linksets (each root prim has `primsPerLinkset - 1` linked children).
        for (lsIdx in 0 until tierSpec.linksetCount) {
            val rootLocalId = allocLocalId()
            val rootFullId = CanonicalLoopbackCodec.regionUuid(0x12340010L, region.index, lsIdx + 1)
            val texId = nextPrimTextureId()
            val rootPos = linksetRootPosition(lsIdx)
            val rootPbrMatId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[lsIdx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val rootLegacyMatId = if (!tierSpec.usesPbrMaterials || lsIdx % 4 == 3) {
                region.legacyMaterialIds[lsIdx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            val _ = packets.add(
                Outgoing(
                    Msg.ObjectUpdate,
                    CanonicalLoopbackCodec.encodeFullObjectUpdate(
                        localId = rootLocalId,
                        fullId = rootFullId,
                        pcode = PCode.PRIM,
                        position = rootPos,
                        scale = Vec3(2.0f, 2.0f, 2.0f),
                        textureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(texId, rootLegacyMatId),
                        meshAssetId = null,
                        pbrMaterialId = rootPbrMatId,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
            )
            objectUpdateCount += 1

            val childCount = (tierSpec.primsPerLinkset - 1).coerceAtLeast(0)
            val remainingLinksetsAfterThis = tierSpec.linksetCount - lsIdx - 1
            for (childIdx in 0 until childCount) {
                val childLocalId = allocLocalId()
                val childTexId = nextPrimTextureId()
                val isMeshChild = remainingLinksetMeshChildren > 0 &&
                    (childIdx == 0 || remainingLinksetMeshChildren > remainingLinksetsAfterThis)
                if (isMeshChild) {
                    remainingLinksetMeshChildren -= 1
                }
                val childMeshId = if (isMeshChild) {
                    region.staticMeshAssetIds[(lsIdx + childIdx) % region.staticMeshAssetIds.size]
                } else {
                    null
                }
                val childPbrMatId = if (tierSpec.usesPbrMaterials) {
                    region.pbrMaterialIds[(lsIdx + childIdx + 1) % region.pbrMaterialIds.size]
                } else {
                    null
                }
                val childLegacyMatId = if (!tierSpec.usesPbrMaterials || (lsIdx + childIdx) % 3 == 0) {
                    region.legacyMaterialIds[(lsIdx + childIdx) % region.legacyMaterialIds.size]
                } else {
                    FaceAppearance.NULL_ID
                }
                val _ = packets.add(
                    Outgoing(
                        Msg.ObjectUpdate,
                        CanonicalLoopbackCodec.encodeFullObjectUpdate(
                            localId = childLocalId,
                            fullId = CanonicalLoopbackCodec.regionUuid(0x12340011L, region.index, lsIdx * 8 + childIdx + 1),
                            pcode = PCode.PRIM,
                            position = linksetChildOffset(childIdx),
                            scale = Vec3(1.25f, 1.25f, 1.25f),
                            textureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(childTexId, childLegacyMatId),
                            meshAssetId = childMeshId,
                            pbrMaterialId = childPbrMatId,
                            parentId = rootLocalId,
                            particleBlock = nextParticleBlock(childTexId),
                        ),
                        false,
                    ),
                )
                objectUpdateCount += 1
            }
        }

        // 2. Standalone root prims.
        for (idx in 0 until tierSpec.standaloneRootPrimCount) {
            val texId = nextPrimTextureId()
            val primPos = standalonePrimPosition(idx)
            val useLegacyOnThisPrim = tierSpec.usesPbrMaterials && (idx % 4 == 3)
            val pbrMaterialId = if (tierSpec.usesPbrMaterials && !useLegacyOnThisPrim) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = if (!tierSpec.usesPbrMaterials || useLegacyOnThisPrim) {
                region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            val primLocalId = allocLocalId()
            val _ = packets.add(
                Outgoing(
                    Msg.ObjectUpdate,
                    CanonicalLoopbackCodec.encodeFullObjectUpdate(
                        localId = primLocalId,
                        fullId = CanonicalLoopbackCodec.regionUuid(0x12340000L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = primPos,
                        scale = Vec3(2.0f, 2.0f, 2.0f + (idx % 3) * 0.5f),
                        textureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = null,
                        pbrMaterialId = pbrMaterialId,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
            )
            objectUpdateCount += 1
            recordFallback(primLocalId, primPos, idx)
        }

        // 3. Standalone root sculpts.
        val sculptTexId = region.sculptTextureId
        for (idx in 0 until tierSpec.sculptCount) {
            val texId = nextPrimTextureId()
            val sculptPos = sculptPosition(idx)
            val pbrMaterialId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = if (!tierSpec.usesPbrMaterials || idx % 3 == 0) {
                region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            val sculptLocalId = allocLocalId()
            val _ = packets.add(
                Outgoing(
                    Msg.ObjectUpdate,
                    CanonicalLoopbackCodec.encodeFullObjectUpdate(
                        localId = sculptLocalId,
                        fullId = CanonicalLoopbackCodec.regionUuid(0x12340004L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = sculptPos,
                        scale = Vec3(1.8f, 1.8f, 1.8f),
                        textureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = null,
                        pbrMaterialId = pbrMaterialId,
                        sculptAssetId = sculptTexId,
                        sculptType = CanonicalLoopbackCodec.SCULPT_TYPE_SPHERE,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
            )
            objectUpdateCount += 1
        }

        // 4. Standalone root meshes (first `animeshCount` are rigged Animesh with ObjectAnimation).
        for (idx in 0 until tierSpec.rootMeshCount) {
            val texId = nextPrimTextureId()
            val meshPos = rootMeshPosition(idx, tierSpec.rootMeshCount)
            val isAnimesh = idx < tierSpec.animeshCount
            val localId = allocLocalId()
            val fullId = CanonicalLoopbackCodec.regionUuid(0x12340001L, region.index, idx + 1)
            val pbrMaterialId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = if (!tierSpec.usesPbrMaterials || idx % 3 == 0) {
                region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            val useRiggedVariant = isAnimesh ||
                (tierSpec.riggedMeshVariantCount > 0 && tierSpec.staticMeshVariantCount == 0)
            val meshAssetId = if (useRiggedVariant) {
                region.riggedMeshAssetIds[idx % region.riggedMeshAssetIds.size]
            } else {
                region.staticMeshAssetIds[idx % region.staticMeshAssetIds.size]
            }
            val _ = packets.add(
                Outgoing(
                    Msg.ObjectUpdate,
                    CanonicalLoopbackCodec.encodeFullObjectUpdate(
                        localId = localId,
                        fullId = fullId,
                        pcode = PCode.PRIM,
                        position = meshPos,
                        scale = Vec3(2.8f, 2.8f, 2.8f),
                        textureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = meshAssetId,
                        pbrMaterialId = pbrMaterialId,
                        isAnimesh = isAnimesh,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
            )
            objectUpdateCount += 1
            if (isAnimesh) {
                animeshCount += 1
                val animId = CanonicalLoopbackCodec.BENCHMARK_ANIMATION_IDS[idx % CanonicalLoopbackCodec.BENCHMARK_ANIMATION_IDS.size]
                val _ = packets.add(
                    Outgoing(
                        Msg.ObjectAnimation,
                        CanonicalLoopbackCodec.encodeObjectAnimation(
                            objectId = fullId,
                            animationIds = listOf(animId),
                            sequenceBase = idx + 1,
                        ),
                        false,
                    ),
                )
                val _ = dynamicTargets.add(
                    CanonicalDynamicMotionTarget(
                        localId = localId,
                        basePosition = meshPos,
                        isAvatar = false,
                        phaseOffset = idx.toDouble() * 0.7,
                    ),
                )
            } else {
                recordFallback(localId, meshPos, idx)
            }
        }

        // 5. Remote avatars (canonical `remoteAvatarCount`).
        for (idx in 0 until tierSpec.remoteAvatarCount) {
            val avatarPos = remoteAvatarPosition(idx)
            val avatarLocalId = allocLocalId()
            val attachmentLocalId = allocLocalId()
            val avatarFullId = CanonicalLoopbackCodec.regionUuid(0x12340002L, region.index, idx + 1)
            val avatarTexId = nextPrimTextureId()
            val avatarLegacyMatId = region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            val avatarPbrMatId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val avatarTextureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(avatarTexId, avatarLegacyMatId)
            val attachmentTextureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(AvatarTextureSlots.BOM_UPPER, avatarLegacyMatId)
            val avatarMeshId = region.riggedMeshAssetIds[idx % region.riggedMeshAssetIds.size]
            val attachmentMeshId = region.riggedMeshAssetIds[(idx + 1) % region.riggedMeshAssetIds.size]
            val avatarVisualParams = if (tierSpec.usesWearableBakedVisualParams) {
                CanonicalLoopbackCodec.buildBomVisualParams(region.primTextureIds, avatarFullId, idx)
            } else {
                ByteArray(0)
            }
            val _ = packets.add(
                Outgoing(
                    Msg.ObjectUpdate,
                    CanonicalLoopbackCodec.encodeFullObjectUpdate(
                        localId = avatarLocalId,
                        fullId = avatarFullId,
                        pcode = PCode.AVATAR,
                        position = avatarPos,
                        scale = Vec3(0.45f, 0.6f, 1.85f),
                        textureEntry = avatarTextureEntry,
                        meshAssetId = avatarMeshId,
                        pbrMaterialId = avatarPbrMatId,
                    ),
                    false,
                ),
            )
            objectUpdateCount += 1
            val _ = packets.add(
                Outgoing(
                    Msg.ObjectUpdate,
                    CanonicalLoopbackCodec.encodeFullObjectUpdate(
                        localId = attachmentLocalId,
                        fullId = CanonicalLoopbackCodec.regionUuid(0x12340003L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(0f, 0f, 0f),
                        scale = Vec3(0.55f, 0.55f, 1.65f),
                        textureEntry = attachmentTextureEntry,
                        meshAssetId = attachmentMeshId,
                        pbrMaterialId = avatarPbrMatId,
                        state = CanonicalLoopbackCodec.ATTACHMENT_POINT_CHEST,
                        parentId = avatarLocalId,
                    ),
                    false,
                ),
            )
            objectUpdateCount += 1
            val _ = packets.add(
                Outgoing(
                    Msg.AvatarAppearance,
                    CanonicalLoopbackCodec.encodeAvatarAppearance(
                        avatarId = avatarFullId,
                        bakedTextures = CanonicalLoopbackCodec.buildBomBakedTextureMap(region.primTextureIds, idx),
                        defaultTextureId = avatarTexId,
                        visualParams = avatarVisualParams,
                    ),
                    false,
                ),
            )
            avatarAppearanceCount += 1
            val primaryAnim = CanonicalLoopbackCodec.BENCHMARK_ANIMATION_IDS[idx % CanonicalLoopbackCodec.BENCHMARK_ANIMATION_IDS.size]
            val _ = packets.add(
                Outgoing(
                    Msg.AvatarAnimation,
                    CanonicalLoopbackCodec.encodeAvatarAnimation(
                        avatarId = avatarFullId,
                        animationIds = listOf(AvatarAnimations.STAND_ID, primaryAnim).distinct(),
                        sequenceBase = idx + 1,
                    ),
                    false,
                ),
            )
            avatarAnimationCount += 1
            val _ = dynamicTargets.add(
                CanonicalDynamicMotionTarget(
                    localId = avatarLocalId,
                    basePosition = avatarPos,
                    isAvatar = true,
                    phaseOffset = idx.toDouble() * 0.45,
                ),
            )
        }

        // 6. Local self avatar.
        val agentTexId = region.primTextureIds.first()
        val agentLegacyMatId = region.legacyMaterialIds.first()
        val agentPbrMatId = region.pbrMaterialIds.firstOrNull()
        val agentVisualParams = if (tierSpec.usesWearableBakedVisualParams) {
            CanonicalLoopbackCodec.buildBomVisualParams(region.primTextureIds, agentId, 0)
        } else {
            ByteArray(0)
        }
        val _ = assignedLocalIds.add(LOCAL_AGENT_LOCAL_ID)
        val localAvatarPos = if (localAvatarFlying) Vec3(122f, 122f, 36f) else Vec3(122f, 122f, 26f)
        val localAvatarAnimId = if (localAvatarFlying) AvatarAnimations.FLY_ID else AvatarAnimations.STAND_ID
        val _ = packets.add(
            Outgoing(
                Msg.ObjectUpdate,
                CanonicalLoopbackCodec.encodeFullObjectUpdate(
                    localId = LOCAL_AGENT_LOCAL_ID,
                    fullId = agentId,
                    pcode = PCode.AVATAR,
                    position = localAvatarPos,
                    scale = Vec3(0.45f, 0.6f, 1.9f),
                    textureEntry = CanonicalLoopbackCodec.encodeSingleTextureEntry(agentTexId, agentLegacyMatId),
                    meshAssetId = region.avatarMeshAssetId,
                    pbrMaterialId = agentPbrMatId,
                ),
                false,
            ),
        )
        objectUpdateCount += 1
        val _ = packets.add(
            Outgoing(
                Msg.AvatarAppearance,
                CanonicalLoopbackCodec.encodeAvatarAppearance(
                    avatarId = agentId,
                    bakedTextures = CanonicalLoopbackCodec.buildBomBakedTextureMap(region.primTextureIds, 0),
                    defaultTextureId = agentTexId,
                    visualParams = agentVisualParams,
                ),
                false,
            ),
        )
        avatarAppearanceCount += 1
        val _ = packets.add(
            Outgoing(
                Msg.AvatarAnimation,
                CanonicalLoopbackCodec.encodeAvatarAnimation(
                    avatarId = agentId,
                    animationIds = listOf(localAvatarAnimId),
                    sequenceBase = 1,
                ),
                false,
            ),
        )
        avatarAnimationCount += 1

        val resolvedTerseTargets = resolveTerseMotionTargets(
            terseUpdateIntervalMs = tierSpec.terseUpdateIntervalMs,
            primaryTargets = dynamicTargets,
            fallbackCandidates = fallbackDynamicTargets,
        )

        return CanonicalLoopbackScenePlan(
            packets = packets,
            dynamicTargets = resolvedTerseTargets,
            objectUpdateCount = objectUpdateCount,
            animeshObjectCount = animeshCount,
            particleObjectCount = particleCount,
            avatarAppearancePacketCount = avatarAppearanceCount,
            avatarAnimationPacketCount = avatarAnimationCount,
            assignedLocalIds = assignedLocalIds,
        )
    }

    fun encodeTerseUpdateStep(
        region: CanonicalLoopbackRegion,
        targets: List<CanonicalDynamicMotionTarget>,
        step: Int,
    ): List<Outgoing> {
        val t = step * 0.35
        return targets.map { item ->
            val angle = t + item.phaseOffset
            val dx = (cos(angle) * 0.45).toFloat()
            val dy = (sin(angle) * 0.45).toFloat()
            val vx = (-sin(angle) * 0.6).toFloat()
            val vy = (cos(angle) * 0.6).toFloat()
            val halfYaw = angle * 0.5
            val rot = Quat(0f, 0f, sin(halfYaw).toFloat(), cos(halfYaw).toFloat())
            Outgoing(
                Msg.ImprovedTerseObjectUpdate,
                CanonicalLoopbackCodec.encodeImprovedTerseObjectUpdate(
                    regionHandle = region.regionHandle,
                    localId = item.localId,
                    position = Vec3(
                        item.basePosition.x + dx,
                        item.basePosition.y + dy,
                        item.basePosition.z,
                    ),
                    velocity = Vec3(vx, vy, 0f),
                    rotation = rot,
                    isAvatar = item.isAvatar,
                ),
                false,
            )
        }
    }

    companion object {
        const val LOCAL_AGENT_LOCAL_ID: Long = 40L
        const val REGION_LOCAL_ID_BASE: Long = 100L
        const val MIN_REGION_LOCAL_ID_STRIDE: Long = 64L
        const val LEGACY_MATERIALS_PER_REGION: Int = 4
        const val MAX_FALLBACK_TERSE_TARGETS: Int = 8

        val DEFAULT_AGENT_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        private const val GRID_COLS: Int = 6

        fun linksetRootPosition(index: Int): Vec3 = Vec3(
            125f + (index % GRID_COLS) * 3.6f,
            124f + (index / GRID_COLS) * 3.6f,
            25f + (index % 3) * 0.9f,
        )

        fun linksetChildOffset(childIndex: Int): Vec3 = Vec3(
            0.9f * (childIndex + 1),
            0f,
            0.45f * (childIndex + 1),
        )

        fun standalonePrimPosition(index: Int): Vec3 = Vec3(
            125f + (index % GRID_COLS) * 3.2f,
            142f + (index / GRID_COLS) * 3.2f,
            25f + (index % 3) * 1.1f,
        )

        fun sculptPosition(index: Int): Vec3 = Vec3(
            104f + (index % GRID_COLS) * 3.2f,
            124f + (index / GRID_COLS) * 3.2f,
            25.5f + (index % 3) * 0.8f,
        )

        fun rootMeshPosition(index: Int, rootMeshCount: Int): Vec3 {
            val angle = (index.toDouble() / rootMeshCount.coerceAtLeast(1)) * (2.0 * Math.PI)
            return Vec3(
                132f + (cos(angle) * 8.0).toFloat(),
                130f + (sin(angle) * 8.0).toFloat(),
                26f,
            )
        }

        fun remoteAvatarPosition(index: Int): Vec3 {
            val ring = 1 + (index / 8)
            val angle = ((index % 8).toDouble() / 8.0) * (2.0 * Math.PI)
            return Vec3(
                128f + (cos(angle) * (4.0 * ring)).toFloat(),
                128f + (sin(angle) * (4.0 * ring)).toFloat(),
                26f,
            )
        }

        /**
         * Returns the exact world positions of all non-local-agent objects emitted by
         * [buildRegionScene] for [tier], so soak tests can frame real scene geometry.
         */
        fun fixtureObjectPositions(tier: CanonicalWorkloadTier): List<Vec3> = buildList {
            val childCount = (tier.primsPerLinkset - 1).coerceAtLeast(0)
            for (lsIdx in 0 until tier.linksetCount) {
                val rootPos = linksetRootPosition(lsIdx)
                this += rootPos
                for (childIdx in 0 until childCount) {
                    val offset = linksetChildOffset(childIdx)
                    this += Vec3(rootPos.x + offset.x, rootPos.y + offset.y, rootPos.z + offset.z)
                }
            }
            for (idx in 0 until tier.standaloneRootPrimCount) {
                this += standalonePrimPosition(idx)
            }
            for (idx in 0 until tier.sculptCount) {
                this += sculptPosition(idx)
            }
            for (idx in 0 until tier.rootMeshCount) {
                this += rootMeshPosition(idx, tier.rootMeshCount)
            }
            for (idx in 0 until tier.remoteAvatarCount) {
                this += remoteAvatarPosition(idx)
            }
        }

        fun expectedRegionObjectCount(tier: CanonicalWorkloadTier): Int = tier.totalPrimCount + tier.remoteAvatarCount * 2 + 1

        fun computeRegionLocalIdStride(
            tier: CanonicalWorkloadTier,
            minStride: Long = MIN_REGION_LOCAL_ID_STRIDE,
        ): Long {
            val perRegionSlots = tier.totalPrimCount.toLong() + tier.remoteAvatarCount.toLong() * 2L
            val aligned = ((perRegionSlots + 15L) / 16L) * 16L
            return maxOf(minStride, aligned)
        }

        fun resolveTerseMotionTargets(
            terseUpdateIntervalMs: Long,
            primaryTargets: List<CanonicalDynamicMotionTarget>,
            fallbackCandidates: List<CanonicalDynamicMotionTarget>,
            maxFallbackTargets: Int = MAX_FALLBACK_TERSE_TARGETS,
        ): List<CanonicalDynamicMotionTarget> {
            if (terseUpdateIntervalMs <= 0L) return emptyList()
            if (primaryTargets.isNotEmpty()) return primaryTargets
            return fallbackCandidates.take(maxFallbackTargets.coerceAtLeast(0))
        }
    }
}
