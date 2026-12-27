package app.linkpoint.core.benchmark

import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.renderMaterialPayload
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-JVM deterministic asset and SL/OpenSim packet encoders shared across
 * `:macrobenchmark` (`BenchmarkWorkloadServer`) and `:app` `androidTest`
 * (`AndroidLoopbackMultiRegionGrid`).
 */
object CanonicalLoopbackCodec {
    const val STATIC_MESH_VARIANTS_PER_REGION: Int = 4
    const val RIGGED_MESH_VARIANTS_PER_REGION: Int = 4
    const val ATTACHMENT_POINT_CHEST: Int = 1
    const val SCULPT_TYPE_SPHERE: Int = 1
    private const val PARAMS_SCULPT: Int = 0x30
    private const val SCULPT_TYPE_MESH: Int = 5

    val BENCHMARK_ANIMATION_IDS: List<UUID> = listOf(
        AvatarAnimations.WALK_ID,
        AvatarAnimations.RUN_ID,
        AvatarAnimations.TYPE_ANIM_ID,
        AvatarAnimations.HOVER_ID,
    )

    val RIGGED_JOINT_SETS: List<List<String>> = listOf(
        listOf("mPelvis", "mTorso", "mChest", "mHead"),
        listOf("mShoulderLeft", "mElbowLeft", "mWristLeft", "mHandThumb1Left"),
        listOf("mShoulderRight", "mElbowRight", "mWristRight", "mHandThumb1Right"),
        listOf("mHipLeft", "mKneeLeft", "mAnkleLeft", "mFootLeft"),
    )

    private val IDENTITY_MATRIX_16: List<Double> = listOf(
        1.0, 0.0, 0.0, 0.0,
        0.0, 1.0, 0.0, 0.0,
        0.0, 0.0, 1.0, 0.0,
        0.0, 0.0, 0.0, 1.0,
    )

    private val globalTextureCache = ConcurrentHashMap<Long, ByteArray>()

    val STATIC_MULTI_LOD_MESHES: List<ByteArray> = List(STATIC_MESH_VARIANTS_PER_REGION) { variant ->
        buildMultiLodStaticLlMesh(variant)
    }

    val RIGGED_MULTI_LOD_MESHES: List<ByteArray> = RIGGED_JOINT_SETS.mapIndexed { variant, jointNames ->
        buildMultiLodRiggedLlMesh(variant = variant, jointNames = jointNames)
    }

    fun regionUuid(prefix: Long, regionIndex: Int, slot: Int): UUID {
        val hi = ((prefix and 0xFFFFFFFFL) shl 32) or ((regionIndex.toLong() and 0xFFFFL) shl 16) or 0x4000L
        val lo = (0x8000L shl 48) or (slot.toLong() and 0xFFFFFFFFFFFFL)
        return UUID(hi, lo)
    }

    fun getOrEncodeSyntheticJ2k(seed: Int, dimension: Int): ByteArray {
        val cacheKey = (dimension.toLong() shl 32) or (seed.toLong() and 0xFFFFFFFFL)
        return globalTextureCache.computeIfAbsent(cacheKey) {
            encodeSyntheticJ2k(seed = seed, dimension = dimension)
        }
    }

    fun encodeSyntheticJ2k(seed: Int, dimension: Int): ByteArray {
        val w = dimension
        val h = dimension
        val pixels = ByteArray(w * h * 4) { index ->
            val px = index / 4
            val x = px % w
            val y = px / w
            when (index % 4) {
                0 -> (((x * 4 + seed * 37) xor (y * 3)) and 0xFF).toByte()
                1 -> (((y * 4 + seed * 53) xor (x * 5)) and 0xFF).toByte()
                2 -> ((((x + y) * 3 + seed * 71)) and 0xFF).toByte()
                else -> 0xFF.toByte()
            }
        }
        return J2kEncoder.encodeCodestream(
            pixels = pixels,
            width = w,
            height = h,
            components = 4,
        )
    }

    fun buildPbrMaterialPayload(textures: List<UUID>, slot: Int): ByteArray {
        val baseTex = textures[slot % textures.size]
        val normalTex = textures[(slot + 1) % textures.size]
        val mrTex = textures[(slot + 2) % textures.size]
        val style = slot % 4
        val emissiveTex = if (style == 3) textures[(slot + 3) % textures.size] else null
        val materialTextures = buildMap {
            put(TextureSlot.BASE_COLOR, baseTex)
            put(TextureSlot.NORMAL, normalTex)
            put(TextureSlot.METALLIC_ROUGHNESS, mrTex)
            put(TextureSlot.OCCLUSION, mrTex)
            if (emissiveTex != null) {
                put(TextureSlot.EMISSIVE, emissiveTex)
            }
        }
        val gltf = GltfMaterial(
            baseColor = floatArrayOf(
                0.75f + (slot % 2) * 0.2f,
                0.68f + ((slot + 1) % 3) * 0.1f,
                0.62f + (slot % 3) * 0.12f,
                1.0f,
            ),
            metallicFactor = if (slot % 2 == 0) 0.15f else 0.85f,
            roughnessFactor = (0.25f + style * 0.18f).coerceIn(0.05f, 1.0f),
            emissive = if (emissiveTex != null) floatArrayOf(0.25f, 0.35f, 0.55f) else floatArrayOf(0f, 0f, 0f),
            alphaMode = if (style == 2) AlphaMode.MASK else AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = style == 2,
            textures = materialTextures,
            normalScale = 1.0f,
            occlusionStrength = 0.85f,
            clearcoatFactor = when (style) {
                0 -> 0.85f
                2 -> 0.5f
                else -> 0f
            },
            clearcoatRoughnessFactor = when (style) {
                0 -> 0.15f
                2 -> 0.25f
                else -> 0f
            },
            sheenColorFactor = if (style == 1) floatArrayOf(0.8f, 0.72f, 0.65f) else floatArrayOf(0f, 0f, 0f),
            sheenRoughnessFactor = if (style == 1) 0.45f else 0f,
            unlit = style == 3,
        )
        val envelope = mapOf(
            "version" to "1.1",
            "type" to GltfMaterial.ASSET_TYPE,
            "data" to gltf.toGltfJson(),
        )
        return LlsdBinary.encode(envelope)
    }

    fun buildLegacyMaterialMap(textures: List<UUID>, slot: Int): Map<String, Any> {
        val normTex = textures[(slot + 1) % textures.size]
        val specTex = textures[(slot + 2) % textures.size]
        val alphaMode = when (slot) {
            1 -> LegacyAlphaMode.MASK
            2 -> LegacyAlphaMode.BLEND
            else -> LegacyAlphaMode.NONE
        }
        return mapOf(
            "DiffuseAlphaMode" to alphaMode.wireValue,
            "AlphaMaskCutoff" to if (alphaMode == LegacyAlphaMode.MASK) 128 else 0,
            "NormMap" to normTex,
            "SpecMap" to specTex,
            "SpecColor" to listOf(220, 230, 255, 255),
            "SpecExp" to (64 + slot * 32).coerceAtMost(255),
            "EnvIntensity" to (24 + slot * 20).coerceAtMost(255),
        )
    }

    fun buildRenderMaterialsResponse(
        requestBody: ByteArray,
        legacyMaterialMaps: Map<UUID, Map<String, Any>>,
    ): ByteArray {
        val requestedIds = parseRequestedLegacyMaterialIds(requestBody)
        val idsToServe = if (requestedIds.isNotEmpty()) {
            requestedIds.filter { it in legacyMaterialMaps }
        } else {
            legacyMaterialMaps.keys.toList()
        }
        val entries = idsToServe.mapNotNull { id ->
            val mat = legacyMaterialMaps[id] ?: return@mapNotNull null
            mapOf(
                "ID" to LegacyMaterialCodec.uuidToBytes(id),
                "Material" to mat,
            )
        }
        val zipped = zlibCompress(LlsdBinary.encode(entries))
        return Llsd.toXml(mapOf("Zipped" to zipped)).toByteArray(Charsets.UTF_8)
    }

    fun parseRequestedLegacyMaterialIds(requestBody: ByteArray): List<UUID> {
        if (requestBody.isEmpty()) return emptyList()
        val parsed = runCatching { Llsd.parseXml(requestBody) }.getOrNull() as? Map<*, *> ?: return emptyList()
        val zipped = parsed["Zipped"] as? ByteArray ?: return emptyList()
        val inflated = runCatching { zlibDecompress(zipped) }.getOrNull() ?: return emptyList()
        val idList = runCatching { LlsdBinary.parse(inflated).value }.getOrNull() as? List<*> ?: return emptyList()
        return idList.mapNotNull { raw ->
            when (raw) {
                is ByteArray -> LegacyMaterialCodec.bytesToUuid(raw)
                is UUID -> raw
                is String -> runCatching { UUID.fromString(raw) }.getOrNull()
                else -> null
            }
        }
    }

    fun encodeSingleTextureEntry(
        textureId: UUID,
        legacyMaterialId: UUID = FaceAppearance.NULL_ID,
    ): ByteArray = TextureEntry(
        default = FaceAppearance(
            textureId = textureId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            materialId = legacyMaterialId,
        ),
        faces = emptyMap(),
    ).serialize()

    fun buildBomBakedTextureMap(
        textures: List<UUID>,
        offset: Int = 0,
    ): Map<Int, UUID> {
        val count = textures.size.coerceAtLeast(1)
        return mapOf(
            AvatarTextureSlots.HEAD_BAKED to textures[offset % count],
            AvatarTextureSlots.UPPER_BAKED to textures[(offset + 1) % count],
            AvatarTextureSlots.LOWER_BAKED to textures[(offset + 2) % count],
            AvatarTextureSlots.EYES_BAKED to textures[(offset + 3) % count],
            AvatarTextureSlots.HAIR_BAKED to textures[(offset + 4) % count],
        )
    }

    fun buildBomWearables(
        textures: List<UUID>,
        ownerId: UUID,
        offset: Int = 0,
    ): List<LLWearable> {
        val count = textures.size.coerceAtLeast(1)
        val layers = listOf(
            WearableType.SKIN to AvatarTextureSlots.UPPER_BODYPAINT,
            WearableType.SHIRT to AvatarTextureSlots.UPPER_SHIRT,
            WearableType.PANTS to AvatarTextureSlots.LOWER_PANTS,
            WearableType.TATTOO to AvatarTextureSlots.HEAD_BODYPAINT,
        )
        return layers.mapIndexed { layerIdx, (wearableType, teSlot) ->
            val base = LLWearable.createDefault(
                wearableType = wearableType,
                name = "Bench BoM ${wearableType.label} ${offset + 1}",
                description = "Canonical crowded-avatars BoM layer ${layerIdx + 1}",
                creatorId = ownerId,
                ownerId = ownerId,
            ).withTexture(teSlot, textures[(offset + layerIdx) % count])
            val firstSlider = VisualParams.slidersFor(wearableType).firstOrNull()
            if (firstSlider != null) {
                val normalized = (0.35f + ((offset + layerIdx) % 5) * 0.1f).coerceIn(0.05f, 0.95f)
                base.withSliderNormalized(firstSlider, normalized)
            } else {
                base
            }
        }
    }

    fun buildBomVisualParams(
        textures: List<UUID>,
        ownerId: UUID,
        offset: Int = 0,
    ): ByteArray {
        var params = ByteArray(VisualParams.STANDARD_PARAM_COUNT) { 128.toByte() }
        for (wearable in buildBomWearables(textures = textures, ownerId = ownerId, offset = offset)) {
            params = wearable.applyToVisualParams(params)
        }
        params[VisualParams.IDX_HEIGHT] = (116 + (offset % 9) * 4).coerceIn(0, 255).toByte()
        params[VisualParams.IDX_BODY_THICKNESS] = (120 + (offset % 5) * 6).coerceIn(0, 255).toByte()
        return params
    }

    fun encodeAvatarAnimation(
        avatarId: UUID,
        animationIds: List<UUID>,
        sequenceBase: Int = 1,
    ): ByteArray {
        val w = WireWriter().uuid(avatarId).u8(animationIds.size)
        animationIds.forEachIndexed { idx, animId ->
            val _ = w.uuid(animId).s32(sequenceBase + idx)
        }
        val _ = w.u8(animationIds.size)
        repeat(animationIds.size) {
            val _ = w.uuid(avatarId)
        }
        return w.toByteArray()
    }

    fun encodeObjectAnimation(
        objectId: UUID,
        animationIds: List<UUID>,
        sequenceBase: Int = 1,
    ): ByteArray {
        val w = WireWriter().uuid(objectId).u8(animationIds.size)
        animationIds.forEachIndexed { idx, animId ->
            val _ = w.uuid(animId).s32(sequenceBase + idx)
        }
        return w.toByteArray()
    }

    fun encodeAvatarAppearance(
        avatarId: UUID,
        bakedTextures: Map<Int, UUID>,
        defaultTextureId: UUID,
        visualParams: ByteArray = ByteArray(0),
    ): ByteArray {
        val textureEntry = TextureEntry(
            default = FaceAppearance(
                textureId = defaultTextureId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = bakedTextures.mapValues { (_, texId) ->
                FaceAppearance(
                    textureId = texId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                )
            },
        ).serialize()
        return WireWriter()
            .uuid(avatarId)
            .bool(false)
            .bin2(textureEntry)
            .u8(visualParams.size)
            .bytes(visualParams)
            .u8(1).u8(1).s32(1).u32(0L)
            .u8(1).vec3(0f, 0f, 0f)
            .u8(0)
            .toByteArray()
    }

    fun encodeParticleBlock(textureId: UUID): ByteArray {
        fun fixedU8(value: Float, fracBits: Int): Int = (value * (1 shl fracBits)).roundToInt().coerceIn(0, 0xFF)

        fun fixedU16(value: Float, fracBits: Int): Int = (value * (1 shl fracBits)).roundToInt().coerceIn(0, 0xFFFF)

        fun fixedS16(value: Float, intBits: Int, fracBits: Int): Int = ((value + (1 shl intBits).toFloat()) * (1 shl fracBits)).roundToInt().coerceIn(0, 0xFFFF)

        val dataFlags = ParticleParams.FLAG_INTERP_COLOR or
            ParticleParams.FLAG_INTERP_SCALE or
            ParticleParams.FLAG_EMISSIVE
        return WireWriter()
            .u32(0L)
            .u32(0L)
            .u8(ParticleParams.PATTERN_EXPLODE)
            .u16(fixedU16(0f, 8))
            .u16(fixedU16(0f, 8))
            .u8(fixedU8(0.25f, 5))
            .u8(fixedU8(1.0f, 5))
            .u16(fixedU16(0.25f, 8))
            .u16(fixedU16(0.35f, 8))
            .u16(fixedU16(0.2f, 8))
            .u16(fixedU16(0.8f, 8))
            .u8(4)
            .u16(fixedS16(0f, 8, 7))
            .u16(fixedS16(0f, 8, 7))
            .u16(fixedS16(0f, 8, 7))
            .u16(fixedS16(0f, 8, 7))
            .u16(fixedS16(0f, 8, 7))
            .u16(fixedS16(0.25f, 8, 7))
            .uuid(textureId)
            .uuid(FaceAppearance.NULL_ID)
            .u32(dataFlags)
            .u16(fixedU16(2.0f, 8))
            .u8(255).u8(220).u8(140).u8(220)
            .u8(100).u8(160).u8(255).u8(0)
            .u8(fixedU8(0.25f, 5))
            .u8(fixedU8(0.25f, 5))
            .u8(fixedU8(0.5f, 5))
            .u8(fixedU8(0.5f, 5))
            .toByteArray()
    }

    fun encodeImprovedTerseObjectUpdate(
        regionHandle: Long,
        localId: Long,
        position: Vec3,
        velocity: Vec3,
        rotation: Quat,
        isAvatar: Boolean,
        state: Int = 0,
    ): ByteArray {
        fun quantizeU16(value: Float, lo: Float, hi: Float): Int = (((value - lo) / (hi - lo)) * 65535f).roundToInt().coerceIn(0, 65535)

        val data = WireWriter()
            .u32(localId)
            .u8(state)
            .u8(if (isAvatar) 1 else 0)
        if (isAvatar) {
            val _ = data.f32(0f).f32(0f).f32(1f).f32(0f)
        }
        val q = rotation.normalized()
        val _ = data
            .vec3(position.x, position.y, position.z)
            .u16(quantizeU16(velocity.x, -128f, 128f))
            .u16(quantizeU16(velocity.y, -128f, 128f))
            .u16(quantizeU16(velocity.z, -128f, 128f))
            .u16(quantizeU16(0f, -64f, 64f))
            .u16(quantizeU16(0f, -64f, 64f))
            .u16(quantizeU16(0f, -64f, 64f))
            .u16(quantizeU16(q.x, -1f, 1f))
            .u16(quantizeU16(q.y, -1f, 1f))
            .u16(quantizeU16(q.z, -1f, 1f))
            .u16(quantizeU16(q.w, -1f, 1f))
            .u16(quantizeU16(0f, -64f, 64f))
            .u16(quantizeU16(0f, -64f, 64f))
            .u16(quantizeU16(0f, -64f, 64f))
        return WireWriter()
            .u64(regionHandle)
            .u16(0)
            .u8(1)
            .bin1(data.toByteArray())
            .bin2(ByteArray(0))
            .toByteArray()
    }

    fun encodeFullObjectUpdate(
        localId: Long,
        fullId: UUID,
        pcode: Int,
        position: Vec3,
        scale: Vec3,
        textureEntry: ByteArray,
        meshAssetId: UUID?,
        pbrMaterialId: UUID?,
        state: Int = 0,
        parentId: Long = 0L,
        isAnimesh: Boolean = false,
        particleBlock: ByteArray = ByteArray(0),
        sculptAssetId: UUID? = null,
        sculptType: Int = SCULPT_TYPE_SPHERE,
    ): ByteArray {
        val params = PrimParams()
        val motion = if (pcode == PCode.AVATAR) {
            WireWriter()
                .f32(0f).f32(0f).f32(1f).f32(0f)
                .vec3(position.x, position.y, position.z)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .toByteArray()
        } else {
            WireWriter()
                .vec3(position.x, position.y, position.z)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .toByteArray()
        }
        val extraBlocks = ArrayList<Pair<Int, ByteArray>>(3)
        when {
            meshAssetId != null -> {
                val _ = extraBlocks.add(PARAMS_SCULPT to WireWriter().uuid(meshAssetId).u8(SCULPT_TYPE_MESH).toByteArray())
            }

            sculptAssetId != null -> {
                val _ = extraBlocks.add(PARAMS_SCULPT to WireWriter().uuid(sculptAssetId).u8(sculptType).toByteArray())
            }
        }
        if (isAnimesh) {
            val _ = extraBlocks.add(
                ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH to
                    WireWriter().u32(ExtendedMeshFlags.FLAG_ANIMESH).toByteArray(),
            )
        }
        if (pbrMaterialId != null) {
            val _ = extraBlocks.add(PARAMS_RENDER_MATERIAL to renderMaterialPayload(listOf(pbrMaterialId)))
        }
        val extraParams = if (extraBlocks.isEmpty()) {
            byteArrayOf(0)
        } else {
            val ew = WireWriter().u8(extraBlocks.size)
            for ((type, payload) in extraBlocks) {
                val _ = ew.u16(type).u32(payload.size.toLong()).bytes(payload)
            }
            ew.toByteArray()
        }
        val q = intArrayOf(
            (params.pathBegin / 0.00002f).roundToInt(),
            50000 - (params.pathEnd / 0.00002f).roundToInt(),
            200 - (params.pathScaleX / 0.01f).roundToInt(),
            200 - (params.pathScaleY / 0.01f).roundToInt(),
            0, 0, 0, 0, 0, 0, 0, 0, 0,
            (params.profileBegin / 0.00002f).roundToInt(),
            50000 - (params.profileEnd / 0.00002f).roundToInt(),
            (params.profileHollow / 0.00002f).roundToInt(),
        )
        val w = WireWriter().u64(0).u16(0).u8(1)
        val _ = w.u32(localId).u8(state).uuid(fullId).u32(0).u8(pcode).u8(0).u8(ClickAction.TOUCH)
            .vec3(scale.x, scale.y, scale.z).bin1(motion)
        val _ = w.u32(parentId).u32(0L)
        val _ = w.u8(params.pathCurve).u8(params.profileCurve).u16(q[0]).u16(q[1]).u8(q[2]).u8(q[3])
        for (i in 4..12) {
            val _ = w.u8(q[i] and 0xFF)
        }
        val _ = w.u16(q[13]).u16(q[14]).u16(q[15])
        val _ = w.bin2(textureEntry).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
        val textRgba = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val _ = w.str1("").bytes(textRgba).str1("").bin1(particleBlock).bin1(extraParams)
        val _ = w.uuid(FaceAppearance.NULL_ID).uuid(FaceAppearance.NULL_ID).f32(0f).u8(0).f32(0f)
            .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        return w.toByteArray()
    }

    fun buildMultiLodStaticLlMesh(variant: Int): ByteArray {
        val lodSpecs = listOf(
            "high_lod" to (16 + (variant % 4) * 2),
            "medium_lod" to (12 + (variant % 4)),
            "low_lod" to 8,
            "lowest_lod" to 6,
        )
        val blocks = LinkedHashMap<String, ByteArray>(lodSpecs.size)
        for ((lodName, sides) in lodSpecs) {
            blocks[lodName] = zlibCompress(buildStaticPrismLodBlock(variant = variant, sides = sides))
        }

        val headerMap = LinkedHashMap<String, Map<String, Int>>(blocks.size)
        val body = ByteArrayOutputStream()
        var offset = 0
        for ((name, block) in blocks) {
            headerMap[name] = mapOf("offset" to offset, "size" to block.size)
            body.write(block)
            offset += block.size
        }
        return LlsdBinary.encode(headerMap) + body.toByteArray()
    }

    fun buildMultiLodRiggedLlMesh(
        variant: Int = 0,
        jointNames: List<String> = RIGGED_JOINT_SETS.first(),
    ): ByteArray {
        val variantIndex = ((variant % RIGGED_MESH_VARIANTS_PER_REGION) + RIGGED_MESH_VARIANTS_PER_REGION) %
            RIGGED_MESH_VARIANTS_PER_REGION
        val lodSpecs = listOf(
            Triple("high_lod", 16 + variantIndex * 2, 12 + variantIndex),
            Triple("medium_lod", 12 + variantIndex, 8 + (variantIndex / 2)),
            Triple("low_lod", 8, 6),
            Triple("lowest_lod", 6, 4),
        )
        val blocks = LinkedHashMap<String, ByteArray>(lodSpecs.size + 1)
        for ((lodName, lonSegments, latSegments) in lodSpecs) {
            blocks[lodName] = zlibCompress(
                buildRiggedSphereLodBlock(
                    lonSegments = lonSegments,
                    latSegments = latSegments,
                    variantIndex = variantIndex,
                    jointCount = jointNames.size,
                ),
            )
        }
        val skinMap = mapOf(
            "joint_names" to jointNames,
            "bind_shape_matrix" to IDENTITY_MATRIX_16,
            "inverse_bind_matrix" to List(jointNames.size) { IDENTITY_MATRIX_16 },
        )
        blocks["skin"] = zlibCompress(LlsdBinary.encode(skinMap))

        val headerMap = LinkedHashMap<String, Map<String, Int>>(blocks.size)
        val body = ByteArrayOutputStream()
        var offset = 0
        for ((name, block) in blocks) {
            headerMap[name] = mapOf("offset" to offset, "size" to block.size)
            body.write(block)
            offset += block.size
        }
        return LlsdBinary.encode(headerMap) + body.toByteArray()
    }

    private fun buildStaticPrismLodBlock(variant: Int, sides: Int): ByteArray {
        val variantIndex = ((variant % STATIC_MESH_VARIANTS_PER_REGION) + STATIC_MESH_VARIANTS_PER_REGION) %
            STATIC_MESH_VARIANTS_PER_REGION
        val radiusTop = when (variantIndex) {
            0 -> 0.42f
            1 -> 0.10f
            2 -> 0.25f
            else -> 0.35f
        }
        val radiusMid = when (variantIndex) {
            0 -> 0.44f
            1 -> 0.28f
            2 -> 0.48f
            else -> 0.40f
        }
        val radiusBot = 0.45f
        val twistRad = variantIndex * 0.25f
        val rings = 3
        val ringRadii = floatArrayOf(radiusBot, radiusMid, radiusTop)
        val ringZ = floatArrayOf(-0.48f, 0.0f, 0.48f)
        val ringTwist = floatArrayOf(0f, twistRad * 0.5f, twistRad)

        val cols = sides + 1
        val positions = ArrayList<Int>(rings * cols * 3 + 2 * (sides + 2) * 3)
        val normals = ArrayList<Int>(rings * cols * 3 + 2 * (sides + 2) * 3)
        val uvs = ArrayList<Int>(rings * cols * 2 + 2 * (sides + 2) * 2)
        val tris = ArrayList<Int>((rings - 1) * sides * 6 + sides * 6)

        fun qPos(v: Float): Int = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
        fun qNorm(v: Float): Int = (((v + 1f) * 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
        fun qUv(v: Float): Int = (v * 65535f).roundToInt().coerceIn(0, 65535)

        for (r in 0 until rings) {
            val radius = ringRadii[r]
            val z = ringZ[r]
            val v = r.toFloat() / (rings - 1).toFloat()
            for (s in 0..sides) {
                val u = s.toFloat() / sides.toFloat()
                val angle = (u * 2.0 * PI).toFloat() + ringTwist[r]
                val nx = cos(angle)
                val ny = sin(angle)
                val px = nx * radius
                val py = ny * radius
                val _ = positions.add(qPos(px))
                val _ = positions.add(qPos(py))
                val _ = positions.add(qPos(z))
                val _ = normals.add(qNorm(nx))
                val _ = normals.add(qNorm(ny))
                val _ = normals.add(qNorm(0f))
                val _ = uvs.add(qUv(u))
                val _ = uvs.add(qUv(v))
            }
        }
        for (r in 0 until rings - 1) {
            for (s in 0 until sides) {
                val a = r * cols + s
                val b = a + 1
                val c = (r + 1) * cols + s
                val d = c + 1
                val _ = tris.add(a)
                val _ = tris.add(b)
                val _ = tris.add(c)
                val _ = tris.add(b)
                val _ = tris.add(d)
                val _ = tris.add(c)
            }
        }

        val topCenterIdx = positions.size / 3
        val _ = positions.add(qPos(0f))
        val _ = positions.add(qPos(0f))
        val _ = positions.add(qPos(ringZ.last()))
        val _ = normals.add(qNorm(0f))
        val _ = normals.add(qNorm(0f))
        val _ = normals.add(qNorm(1f))
        val _ = uvs.add(qUv(0.5f))
        val _ = uvs.add(qUv(0.5f))
        val topRingStart = positions.size / 3
        for (s in 0..sides) {
            val u = s.toFloat() / sides.toFloat()
            val angle = (u * 2.0 * PI).toFloat() + ringTwist.last()
            val px = cos(angle) * radiusTop
            val py = sin(angle) * radiusTop
            val _ = positions.add(qPos(px))
            val _ = positions.add(qPos(py))
            val _ = positions.add(qPos(ringZ.last()))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(1f))
            val _ = uvs.add(qUv(0.5f + px))
            val _ = uvs.add(qUv(0.5f + py))
        }
        for (s in 0 until sides) {
            val _ = tris.add(topCenterIdx)
            val _ = tris.add(topRingStart + s)
            val _ = tris.add(topRingStart + s + 1)
        }

        val botCenterIdx = positions.size / 3
        val _ = positions.add(qPos(0f))
        val _ = positions.add(qPos(0f))
        val _ = positions.add(qPos(ringZ.first()))
        val _ = normals.add(qNorm(0f))
        val _ = normals.add(qNorm(0f))
        val _ = normals.add(qNorm(-1f))
        val _ = uvs.add(qUv(0.5f))
        val _ = uvs.add(qUv(0.5f))
        val botRingStart = positions.size / 3
        for (s in 0..sides) {
            val u = s.toFloat() / sides.toFloat()
            val angle = (u * 2.0 * PI).toFloat()
            val px = cos(angle) * radiusBot
            val py = sin(angle) * radiusBot
            val _ = positions.add(qPos(px))
            val _ = positions.add(qPos(py))
            val _ = positions.add(qPos(ringZ.first()))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(-1f))
            val _ = uvs.add(qUv(0.5f + px))
            val _ = uvs.add(qUv(0.5f + py))
        }
        for (s in 0 until sides) {
            val _ = tris.add(botCenterIdx)
            val _ = tris.add(botRingStart + s + 1)
            val _ = tris.add(botRingStart + s)
        }

        val submesh = mapOf(
            "Position" to u16LeBytes(positions),
            "Normal" to u16LeBytes(normals),
            "TexCoord0" to u16LeBytes(uvs),
            "TriangleList" to u16LeBytes(tris),
            "PositionDomain" to mapOf(
                "Min" to listOf(-0.5, -0.5, -0.5),
                "Max" to listOf(0.5, 0.5, 0.5),
            ),
            "TexCoord0Domain" to mapOf(
                "Min" to listOf(0.0, 0.0),
                "Max" to listOf(1.0, 1.0),
            ),
        )
        return LlsdBinary.encode(listOf(submesh))
    }

    private fun buildRiggedSphereLodBlock(
        lonSegments: Int,
        latSegments: Int,
        variantIndex: Int,
        jointCount: Int,
    ): ByteArray {
        val rows = latSegments + 1
        val cols = lonSegments + 1
        val vertexCount = rows * cols
        val positions = ArrayList<Int>(vertexCount * 3)
        val normals = ArrayList<Int>(vertexCount * 3)
        val uvs = ArrayList<Int>(vertexCount * 2)
        val weightsOut = ByteArrayOutputStream(vertexCount * 7)
        val scaleX = when (variantIndex) {
            0 -> 0.48f
            1 -> 0.34f
            2 -> 0.36f
            else -> 0.30f
        }
        val scaleY = when (variantIndex) {
            0 -> 0.44f
            1 -> 0.30f
            2 -> 0.32f
            else -> 0.38f
        }
        val scaleZ = 0.48f
        val safeJointCount = jointCount.coerceAtLeast(1)

        fun qPos(v: Float): Int = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
        fun qNorm(v: Float): Int = (((v + 1f) * 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
        fun qUv(v: Float): Int = (v * 65535f).roundToInt().coerceIn(0, 65535)

        for (lat in 0..latSegments) {
            val v = lat.toFloat() / latSegments.toFloat()
            val phi = v * PI
            val sinPhi = sin(phi).toFloat()
            val cosPhi = cos(phi).toFloat()
            val zNorm = (0.5f * cosPhi + 0.5f).coerceIn(0f, 1f)
            val scaledBone = zNorm * (safeJointCount - 1)
            val boneA = scaledBone.toInt().coerceIn(0, safeJointCount - 1)
            val boneB = (boneA + 1).coerceAtMost(safeJointCount - 1)
            val fracB = (scaledBone - boneA).coerceIn(0f, 1f)
            val wA = ((1f - fracB) * 65535f).roundToInt().coerceIn(1, 65535)
            val wB = (65535 - wA).coerceIn(0, 65535)

            for (lon in 0..lonSegments) {
                val u = lon.toFloat() / lonSegments.toFloat()
                val theta = u * (2.0 * PI)
                val nx = sinPhi * cos(theta).toFloat()
                val ny = sinPhi * sin(theta).toFloat()
                val nz = cosPhi
                val px = nx * scaleX
                val py = ny * scaleY
                val pz = nz * scaleZ

                val _ = positions.add(qPos(px))
                val _ = positions.add(qPos(py))
                val _ = positions.add(qPos(pz))

                val _ = normals.add(qNorm(nx))
                val _ = normals.add(qNorm(ny))
                val _ = normals.add(qNorm(nz))

                val _ = uvs.add(qUv(u))
                val _ = uvs.add(qUv(v))

                weightsOut.write(boneA and 0xFF)
                weightsOut.write(wA and 0xFF)
                weightsOut.write((wA ushr 8) and 0xFF)
                if (boneB != boneA && wB > 0) {
                    weightsOut.write(boneB and 0xFF)
                    weightsOut.write(wB and 0xFF)
                    weightsOut.write((wB ushr 8) and 0xFF)
                }
                weightsOut.write(0xFF)
            }
        }

        val tris = ArrayList<Int>(latSegments * lonSegments * 6)
        for (lat in 0 until latSegments) {
            for (lon in 0 until lonSegments) {
                val a = lat * cols + lon
                val b = a + 1
                val c = (lat + 1) * cols + lon
                val d = c + 1
                val _ = tris.add(a)
                val _ = tris.add(c)
                val _ = tris.add(b)
                val _ = tris.add(b)
                val _ = tris.add(c)
                val _ = tris.add(d)
            }
        }

        val submesh = mapOf(
            "Position" to u16LeBytes(positions),
            "Normal" to u16LeBytes(normals),
            "TexCoord0" to u16LeBytes(uvs),
            "TriangleList" to u16LeBytes(tris),
            "Weights" to weightsOut.toByteArray(),
            "PositionDomain" to mapOf(
                "Min" to listOf(-0.5, -0.5, -0.5),
                "Max" to listOf(0.5, 0.5, 0.5),
            ),
            "TexCoord0Domain" to mapOf(
                "Min" to listOf(0.0, 0.0),
                "Max" to listOf(1.0, 1.0),
            ),
        )
        return LlsdBinary.encode(listOf(submesh))
    }

    private fun u16LeBytes(values: List<Int>): ByteArray {
        val out = ByteArray(values.size * 2)
        values.forEachIndexed { idx, v ->
            out[idx * 2] = (v and 0xFF).toByte()
            out[idx * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater()
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(maxOf(64, input.size))
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun zlibDecompress(input: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(maxOf(64, input.size * 2))
            val buf = ByteArray(2048)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
