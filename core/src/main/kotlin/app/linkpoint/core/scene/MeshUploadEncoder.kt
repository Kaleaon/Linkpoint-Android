package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Parses Collada (`.dae`) and binary glTF 2.0 (`.glb`) 3D models into submeshes and encodes them
 * into the Second Life / OpenSim `LLMesh` binary format so they can be uploaded to inventory
 * and previewed/decoded identically via [LlMesh].
 */
object MeshUploadEncoder {

    const val MAX_SUBMESH_VERTICES: Int = 65535
    const val MAX_PRIM_FACES: Int = 8
    const val MAX_MODEL_SUBMESHES: Int = 512
    const val MAX_MODEL_TOTAL_VERTICES: Int = 500_000

    // Bound repeated triangle topology independently of the unique vertex budget.
    const val MAX_MODEL_TOTAL_INDICES: Int = 6_000_000
    const val PRIM_PHYSICS_SHAPE_PRIM: Int = 1
    const val PRIM_PHYSICS_SHAPE_CONVEX: Int = 2

    private val IDENTITY_MATRIX_16: FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    data class SubmeshInput(
        val name: String,
        val positions: FloatArray,
        val normals: FloatArray,
        val uvs: FloatArray,
        val indices: IntArray,
        val skinJoints: IntArray? = null,
        val skinWeights: FloatArray? = null,
        val materialKey: String = "",
        val diffuseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        val textureIndex: Int = -1,
    )

    /** Canonical material metadata for a single resolved `high_lod` face slot. */
    data class ResolvedFaceDescriptor(
        val materialKey: String = "",
        val diffuseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        val textureIndex: Int = -1,
    )

    data class ParsedModel(
        val name: String,
        val submeshes: List<SubmeshInput>,
        val skin: LlMesh.MeshSkin? = null,
    ) {
        val totalTriangles: Int get() = submeshes.sumOf { it.indices.size / 3 }
        val totalVertices: Int get() = submeshes.sumOf { it.positions.size / 3 }
        val isRigged: Boolean
            get() = skin != null && submeshes.any { it.skinJoints != null && it.skinWeights != null }
    }

    /** Full multi-LOD + physics (and optional skin) LLMesh package and per-LOD telemetry. */
    data class EncodedMeshPackage(
        val llMeshBytes: ByteArray,
        val highTriangles: Int,
        val mediumTriangles: Int,
        val lowTriangles: Int,
        val lowestTriangles: Int,
        val physicsHullVertices: Int,
        val boundsSize: FloatArray,
        val highVertices: Int = 0,
        val mediumVertices: Int = 0,
        val lowVertices: Int = 0,
        val lowestVertices: Int = 0,
        val physicsTriangles: Int = 0,
        val physicsHullCount: Int = 1,
        val physicsShapeMode: MeshPhysicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL,
        val hasSkinBlock: Boolean = false,
        val resolvedFaces: List<ResolvedFaceDescriptor> = emptyList(),
    )

    /** Parse a `.glb` (magic `glTF`), `.gltf` (glTF 2.0 JSON), or `.dae` (Collada XML) payload into normalized submeshes. */
    fun parseModel(bytes: ByteArray, fileName: String = "mesh.dae"): ParsedModel = MeshUploadModelParser.parseModel(bytes, fileName)

    /** Decode all four LOD tiers from an encoded `LLMesh` binary package for Local Mesh rendering. */
    fun decodeAllLods(
        llMeshBytes: ByteArray,
        maxInflatedBytes: Int = LlMesh.DEFAULT_MAX_INFLATED_BYTES,
        maxTotalDecodedBytes: Long? = null,
    ): Map<String, LlMesh.Decoded> = MeshUploadRiggingAndLocalCodec.decodeAllLods(
        llMeshBytes = llMeshBytes,
        maxInflatedBytes = maxInflatedBytes,
        maxTotalDecodedBytes = maxTotalDecodedBytes,
    )

    /** Normalize a DCC / Collada / glTF joint name to a canonical Second Life avatar skeleton joint name. */
    fun normalizeAvatarJointName(rawName: String): String = MeshUploadRiggingAndLocalCodec.normalizeAvatarJointName(rawName)

    /**
     * Encode [ParsedModel] into a Second Life / OpenSim `LLMesh` binary asset containing
     * `high_lod`, `medium_lod`, `low_lod`, `lowest_lod`, and `physics_convex` blocks.
     */
    fun encodeToLlMesh(model: ParsedModel): ByteArray = encodeMultiLodPackage(model).llMeshBytes

    /**
     * Validate that [model] contains at least one submesh, obeys the parser primitive cap
     * ([MAX_MODEL_SUBMESHES]), Second Life's 16-bit vertex index limit (`1..65535` vertices per
     * primitive and per merged canonical face), and Second Life's 8-face prim limit ([MAX_PRIM_FACES]).
     */
    fun validateModelGeometry(model: ParsedModel, label: String = model.name) {
        require(model.submeshes.isNotEmpty()) { "$label contains no triangle geometry" }
        require(model.submeshes.size <= MAX_MODEL_SUBMESHES) {
            "$label submesh count ${model.submeshes.size} exceeds maximum ($MAX_MODEL_SUBMESHES)"
        }
        var totalVertices = 0
        var totalIndices = 0
        val vertsByMaterial = LinkedHashMap<String, Int>()
        val firstNameByMaterial = HashMap<String, String>()
        for (sm in model.submeshes) {
            val vertCount = sm.positions.size / 3
            require(vertCount in 1..MAX_SUBMESH_VERTICES) {
                "Submesh '${sm.name}' vertex count $vertCount out of bounds (1..$MAX_SUBMESH_VERTICES)"
            }
            require(vertCount <= MAX_MODEL_TOTAL_VERTICES - totalVertices) {
                "$label total vertex count exceeds maximum ($MAX_MODEL_TOTAL_VERTICES)"
            }
            totalVertices += vertCount
            require(sm.indices.size >= 3) { "Submesh '${sm.name}' has no triangles" }
            require(sm.indices.size <= MAX_MODEL_TOTAL_INDICES - totalIndices) {
                "$label total index count exceeds maximum ($MAX_MODEL_TOTAL_INDICES)"
            }
            totalIndices += sm.indices.size
            val matKey = normalizeMaterialKey(sm.materialKey)
            val _ = firstNameByMaterial.putIfAbsent(matKey, sm.name)
            vertsByMaterial[matKey] = (vertsByMaterial[matKey] ?: 0) + vertCount
        }
        require(vertsByMaterial.size <= MAX_PRIM_FACES) {
            "$label has ${vertsByMaterial.size} distinct materials (faces), exceeding Second Life's $MAX_PRIM_FACES-face prim limit"
        }
        for ((matKey, mergedVerts) in vertsByMaterial) {
            require(mergedVerts in 1..MAX_SUBMESH_VERTICES) {
                val faceLabel = matKey.ifEmpty { firstNameByMaterial[matKey].orEmpty() }
                "Merged material face '$faceLabel' vertex count $mergedVerts exceeds maximum ($MAX_SUBMESH_VERTICES)"
            }
        }
    }

    /**
     * Generate multi-LOD (`high_lod`, `medium_lod`, `low_lod`, `lowest_lod`), physics
     * (`physics_mesh` or `physics_convex`), and optional `skin` blocks according to [options]
     * and pack them into a single Second Life `LLMesh` binary.
     */
    fun encodeMultiLodPackage(
        model: ParsedModel,
        options: MeshUploadOptions = MeshUploadOptions(),
    ): EncodedMeshPackage {
        validateModelGeometry(model, label = "Model")
        val baseFaces = groupSubmeshesByMaterial(model.submeshes, label = "Model")

        val highSubs = resolveHighLodSubmeshes(
            baseFaces = baseFaces,
            option = options.highLod,
        )
        val mediumSlots = resolveLowerLodSubmeshes(
            highFaces = highSubs,
            aboveSlots = highSubs,
            option = options.mediumLod,
            defaultRatio = 0.50f,
            gridCells = 24,
        )
        val lowSlots = resolveLowerLodSubmeshes(
            highFaces = highSubs,
            aboveSlots = mediumSlots,
            option = options.lowLod,
            defaultRatio = 0.50f,
            gridCells = 12,
        )
        val lowestSlots = resolveLowerLodSubmeshes(
            highFaces = highSubs,
            aboveSlots = lowSlots,
            option = options.lowestLod,
            defaultRatio = 0.40f,
            gridCells = 6,
        )

        val includeSkin = options.includeSkinWeights
        val highBlock = deflate(LlsdBinary.encode(encodeSubmeshList(highSubs, includeDefaultWeights = includeSkin)))
        val mediumBlock = deflate(LlsdBinary.encode(encodeSubmeshList(mediumSlots, includeDefaultWeights = includeSkin)))
        val lowBlock = deflate(LlsdBinary.encode(encodeSubmeshList(lowSlots, includeDefaultWeights = includeSkin)))
        val lowestBlock = deflate(LlsdBinary.encode(encodeSubmeshList(lowestSlots, includeDefaultWeights = includeSkin)))

        val mediumNonNull = mediumSlots.filterNotNull()
        val lowNonNull = lowSlots.filterNotNull()
        val lowestNonNull = lowestSlots.filterNotNull()

        val physicsSubs = resolvePhysicsSubmeshes(
            highSubs = highSubs,
            mediumSubs = mediumNonNull,
            lowSubs = lowNonNull,
            lowestSubs = lowestNonNull,
            options = options,
        )
        val highBoundsSize = computeBoundsSize(highSubs)

        val blocks = ArrayList<Pair<String, ByteArray>>(6)
        blocks += "high_lod" to highBlock
        blocks += "medium_lod" to mediumBlock
        blocks += "low_lod" to lowBlock
        blocks += "lowest_lod" to lowestBlock

        val physicsHullVertCount: Int
        val physicsTriCount: Int
        val physicsHullCount: Int
        if (options.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH) {
            val physMeshBlock = deflate(LlsdBinary.encode(encodePhysicsMeshList(physicsSubs)))
            blocks += "physics_mesh" to physMeshBlock
            physicsHullVertCount = physicsSubs.sumOf { it.positions.size / 3 }
            physicsTriCount = physicsSubs.sumOf { it.indices.size / 3 }
            physicsHullCount = 0
        } else {
            val physConvex = MeshUploadPhysicsHullBuilder.buildPhysicsConvexBlock(physicsSubs, options.physicsDecompositionMode)
            blocks += "physics_convex" to physConvex.blockBytes
            physicsHullVertCount = physConvex.vertexCount
            physicsTriCount = 0
            physicsHullCount = physConvex.hullCount
        }

        if (includeSkin) {
            val skinBlock = buildSkinBlock(
                explicitSkin = options.skin ?: model.skin,
                includeJointPositions = options.includeJointPositions,
            )
            blocks += "skin" to skinBlock
        }

        var offset = 0
        val headerMap = linkedMapOf<String, Any?>(
            "version" to 1,
            "creator" to "Linkpoint Mesh Uploader",
        )
        for ((key, block) in blocks) {
            headerMap[key] = linkedMapOf("offset" to offset, "size" to block.size)
            offset += block.size
        }

        val header = LlsdBinary.encode(headerMap)
        val out = ByteArray(header.size + offset)
        var cursor = 0
        header.copyInto(out, destinationOffset = cursor, startIndex = 0, endIndex = header.size)
        cursor += header.size
        for ((_, block) in blocks) {
            block.copyInto(out, destinationOffset = cursor, startIndex = 0, endIndex = block.size)
            cursor += block.size
        }

        val resolvedFaces = highSubs.map { sm ->
            ResolvedFaceDescriptor(
                materialKey = sm.materialKey,
                diffuseColor = clampDiffuseColor(sm.diffuseColor),
                textureIndex = sm.textureIndex,
            )
        }

        return EncodedMeshPackage(
            llMeshBytes = out,
            highTriangles = highSubs.sumOf { it.indices.size / 3 },
            mediumTriangles = mediumNonNull.sumOf { it.indices.size / 3 },
            lowTriangles = lowNonNull.sumOf { it.indices.size / 3 },
            lowestTriangles = lowestNonNull.sumOf { it.indices.size / 3 },
            physicsHullVertices = physicsHullVertCount,
            boundsSize = highBoundsSize,
            highVertices = highSubs.sumOf { it.positions.size / 3 },
            mediumVertices = mediumNonNull.sumOf { it.positions.size / 3 },
            lowVertices = lowNonNull.sumOf { it.positions.size / 3 },
            lowestVertices = lowestNonNull.sumOf { it.positions.size / 3 },
            physicsTriangles = physicsTriCount,
            physicsHullCount = physicsHullCount,
            physicsShapeMode = options.physicsShapeMode,
            hasSkinBlock = includeSkin,
            resolvedFaces = resolvedFaces,
        )
    }

    /** Returns true when [bytes] begins with the ISO 15444-1 JPEG 2000 SOC marker (`0xFF 0x4F`). */
    fun isJpeg2000Codestream(bytes: ByteArray): Boolean = bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0x4F.toByte()

    /**
     * Serialize an `asset_resources` LLSD map to UTF-8 LLSD XML bytes for `NewFileAgentInventory`
     * Step 2 mesh uploads (`Content-Type: application/llsd+xml`).
     */
    fun serializeAssetResourcesXml(assetResources: Map<String, Any?>): ByteArray = Llsd.toXml(assetResources).toByteArray(Charsets.UTF_8)

    private fun detectRawImageFormatHint(bytes: ByteArray): String? = when {
        bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() -> "PNG"

        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte() -> "JPEG"

        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte() -> "WebP"

        bytes.size >= 2 &&
            bytes[0] == 'B'.code.toByte() &&
            bytes[1] == 'M'.code.toByte() -> "BMP"

        bytes.size >= 3 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() -> "GIF"

        else -> null
    }

    /**
     * Build the `asset_resources` LLSD map (`wholeModelToLLSD`) sent in `NewFileAgentInventory`
     * step 1 and step 2 for mesh uploads per Official Viewer `llmeshrepository.cpp`.
     */
    fun buildAssetResources(
        model: ParsedModel,
        llMeshBytes: ByteArray,
        boundsSize: FloatArray = floatArrayOf(1f, 1f, 1f),
        embeddedTextures: List<ByteArray> = emptyList(),
        options: MeshUploadOptions = MeshUploadOptions(),
        resolvedFaces: List<ResolvedFaceDescriptor>? = null,
    ): Map<String, Any?> {
        val scaleMult = options.scaleMultiplier
            .takeIf { it.isFinite() && it > 0f }
            ?.coerceIn(0.01f, 64f)
            ?: 1f
        val sx = (boundsSize.getOrElse(0) { 1f } * scaleMult).coerceAtLeast(0.01f).toDouble()
        val sy = (boundsSize.getOrElse(1) { 1f } * scaleMult).coerceAtLeast(0.01f).toDouble()
        val sz = (boundsSize.getOrElse(2) { 1f } * scaleMult).coerceAtLeast(0.01f).toDouble()
        val activeTextures = if (options.includeTextures) {
            embeddedTextures.forEachIndexed { index, texBytes ->
                if (texBytes.isNotEmpty() && !isJpeg2000Codestream(texBytes)) {
                    val formatHint = detectRawImageFormatHint(texBytes)
                    val detail = formatHint?.let { " (detected raw $it)" } ?: ""
                    throw IllegalArgumentException(
                        "Embedded texture #$index is not a valid JPEG 2000 (.j2c) codestream$detail; " +
                            "transcode embedded textures to .j2c before building asset_resources.",
                    )
                }
            }
            embeddedTextures
        } else {
            emptyList()
        }
        val physicsShapeType = if (options.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH) {
            PRIM_PHYSICS_SHAPE_PRIM
        } else {
            PRIM_PHYSICS_SHAPE_CONVEX
        }
        val effectiveFaces = if (!resolvedFaces.isNullOrEmpty()) {
            resolvedFaces
        } else {
            val sourceSubmeshes = if (
                options.highLod.mode == MeshLodSourceMode.LOAD_FROM_FILE &&
                options.highLod.customModel != null
            ) {
                options.highLod.customModel.submeshes
            } else {
                model.submeshes
            }
            groupSubmeshesByMaterial(sourceSubmeshes, label = model.name).map { sm ->
                ResolvedFaceDescriptor(
                    materialKey = sm.materialKey,
                    diffuseColor = clampDiffuseColor(sm.diffuseColor),
                    textureIndex = sm.textureIndex,
                )
            }
        }
        val faceList = effectiveFaces.map { face ->
            val color = clampDiffuseColor(face.diffuseColor)
            val imageIndex = if (options.includeTextures && face.textureIndex in activeTextures.indices) {
                face.textureIndex
            } else {
                -1
            }
            linkedMapOf<String, Any?>(
                "diffuse_color" to listOf(
                    color[0].toDouble(),
                    color[1].toDouble(),
                    color[2].toDouble(),
                    color[3].toDouble(),
                ),
                "fullbright" to false,
                "image" to imageIndex,
            )
        }
        val instance = linkedMapOf<String, Any?>(
            "mesh" to 0,
            "mesh_name" to model.name.take(63),
            "position" to listOf(0.0, 0.0, 0.0),
            "rotation" to listOf(0.0, 0.0, 0.0, 1.0),
            "scale" to listOf(sx, sy, sz),
            "face_list" to faceList,
            "physics_shape_type" to physicsShapeType,
        )
        return linkedMapOf(
            "metric" to "MUT_Unspecified",
            "mesh_list" to listOf(llMeshBytes),
            "texture_list" to activeTextures,
            "instance_list" to listOf(instance),
        )
    }

    private fun normalizeMaterialKey(raw: String): String = raw.trim()

    internal fun clampDiffuseColor(rgba: FloatArray): FloatArray = floatArrayOf(
        rgba.getOrElse(0) { 1f }.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
        rgba.getOrElse(1) { 1f }.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
        rgba.getOrElse(2) { 1f }.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
        rgba.getOrElse(3) { 1f }.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
    )

    internal fun groupSubmeshesByMaterial(
        submeshes: List<SubmeshInput>,
        label: String = "Model",
    ): List<SubmeshInput> {
        val grouped = LinkedHashMap<String, MutableList<SubmeshInput>>()
        for (sm in submeshes) {
            val matKey = normalizeMaterialKey(sm.materialKey)
            grouped.getOrPut(matKey) { ArrayList() } += sm
        }
        require(grouped.size <= MAX_PRIM_FACES) {
            "$label has ${grouped.size} distinct materials (faces), exceeding Second Life's $MAX_PRIM_FACES-face prim limit"
        }
        return grouped.map { (matKey, group) ->
            mergeSubmeshGroup(matKey, group)
        }
    }

    private fun mergeSubmeshGroup(
        matKey: String,
        group: List<SubmeshInput>,
    ): SubmeshInput {
        val first = group.first()
        val color = clampDiffuseColor(first.diffuseColor)
        val texIdx = group.firstOrNull { it.textureIndex >= 0 }?.textureIndex ?: -1
        if (group.size == 1) {
            val vertCount = first.positions.size / 3
            require(vertCount in 1..MAX_SUBMESH_VERTICES) {
                val faceLabel = matKey.ifEmpty { first.name }
                "Merged material face '$faceLabel' vertex count $vertCount exceeds maximum ($MAX_SUBMESH_VERTICES)"
            }
            return first.copy(
                materialKey = matKey,
                diffuseColor = color,
                textureIndex = texIdx,
            )
        }
        val totalVerts = group.sumOf { it.positions.size / 3 }
        require(totalVerts in 1..MAX_SUBMESH_VERTICES) {
            val faceLabel = matKey.ifEmpty { first.name }
            "Merged material face '$faceLabel' vertex count $totalVerts exceeds maximum ($MAX_SUBMESH_VERTICES)"
        }
        val totalIndices = group.sumOf { it.indices.size - (it.indices.size % 3) }
        val outPositions = FloatArray(totalVerts * 3)
        val outNormals = FloatArray(totalVerts * 3)
        val outUvs = FloatArray(totalVerts * 2)
        val outIndices = IntArray(totalIndices)
        // Canonical material grouping must retain the skin tuple for every merged vertex.
        // Vertices with no valid source tuple use the encoder's existing joint-0 fallback.
        val hasSkin = group.any {
            val elements = it.positions.size / 3 * 4
            it.skinJoints != null && it.skinWeights != null &&
                it.skinJoints.size >= elements && it.skinWeights.size >= elements
        }
        val outSkinJoints = if (hasSkin) IntArray(totalVerts * 4) else null
        val outSkinWeights = if (hasSkin) FloatArray(totalVerts * 4) else null

        var vertCursor = 0
        var idxCursor = 0
        for (sm in group) {
            val vCount = sm.positions.size / 3
            sm.positions.copyInto(
                destination = outPositions,
                destinationOffset = vertCursor * 3,
                startIndex = 0,
                endIndex = vCount * 3,
            )
            val srcJ = sm.skinJoints
            val srcW = sm.skinWeights
            for (v in 0 until vCount) {
                val dstV = vertCursor + v
                outNormals[dstV * 3] = sm.normals.getOrElse(v * 3) { 0f }
                outNormals[dstV * 3 + 1] = sm.normals.getOrElse(v * 3 + 1) { 0f }
                outNormals[dstV * 3 + 2] = sm.normals.getOrElse(v * 3 + 2) { 1f }
                outUvs[dstV * 2] = sm.uvs.getOrElse(v * 2) { 0f }
                outUvs[dstV * 2 + 1] = sm.uvs.getOrElse(v * 2 + 1) { 0f }
                if (outSkinJoints != null && outSkinWeights != null) {
                    val dstBase = dstV * 4
                    if (srcJ != null && srcW != null && (v * 4 + 3) < srcJ.size && (v * 4 + 3) < srcW.size) {
                        for (k in 0 until 4) {
                            outSkinJoints[dstBase + k] = srcJ[v * 4 + k]
                            outSkinWeights[dstBase + k] = srcW[v * 4 + k]
                        }
                    } else {
                        outSkinJoints[dstBase] = 0
                        outSkinWeights[dstBase] = 1f
                    }
                }
            }
            val alignedIdxCount = sm.indices.size - (sm.indices.size % 3)
            for (i in 0 until alignedIdxCount) {
                outIndices[idxCursor++] = vertCursor + sm.indices[i].coerceIn(0, vCount - 1)
            }
            vertCursor += vCount
        }
        return SubmeshInput(
            name = matKey.ifEmpty { first.name },
            positions = outPositions,
            normals = outNormals,
            uvs = outUvs,
            indices = outIndices,
            skinJoints = outSkinJoints,
            skinWeights = outSkinWeights,
            materialKey = matKey,
            diffuseColor = color,
            textureIndex = texIdx,
        )
    }

    private fun resolveHighLodSubmeshes(
        baseFaces: List<SubmeshInput>,
        option: MeshLodLevelOption,
    ): List<SubmeshInput> = when (option.mode) {
        MeshLodSourceMode.LOAD_FROM_FILE -> {
            val custom = option.customModel
            if (custom != null) {
                val label = option.customFileName ?: "Custom high_lod"
                validateModelGeometry(custom, label = label)
                groupSubmeshesByMaterial(custom.submeshes, label = label)
            } else {
                baseFaces
            }
        }

        MeshLodSourceMode.USE_LOD_ABOVE -> baseFaces

        MeshLodSourceMode.AUTO_GENERATE -> {
            val explicitLimit = option.triangleLimit?.takeIf { it > 0 }
            if (explicitLimit == null) {
                baseFaces
            } else {
                decimateSlotsWithTriangleLimit(baseFaces, explicitLimit, gridCells = 32).filterNotNull()
            }
        }
    }

    private fun resolveLowerLodSubmeshes(
        highFaces: List<SubmeshInput>,
        aboveSlots: List<SubmeshInput?>,
        option: MeshLodLevelOption,
        defaultRatio: Float,
        gridCells: Int,
    ): List<SubmeshInput?> = when (option.mode) {
        MeshLodSourceMode.LOAD_FROM_FILE -> {
            val custom = option.customModel
            if (custom != null) {
                val label = option.customFileName ?: "Custom LOD"
                validateModelGeometry(custom, label = label)
                val customFaces = groupSubmeshesByMaterial(custom.submeshes, label = label)
                val highKeys = highFaces.mapTo(LinkedHashSet()) { it.materialKey }
                val customByKey = LinkedHashMap<String, SubmeshInput>(customFaces.size)
                for (face in customFaces) {
                    if (face.materialKey !in highKeys) {
                        val displayMat = face.materialKey.ifEmpty { "(default)" }
                        val allowed = highKeys.joinToString(", ") { it.ifEmpty { "(default)" } }
                        throw IllegalArgumentException(
                            "$label contains material '$displayMat' which is not in high_lod materials [$allowed]",
                        )
                    }
                    customByKey[face.materialKey] = face
                }
                highFaces.map { highFace -> customByKey[highFace.materialKey] }
            } else {
                aboveSlots
            }
        }

        MeshLodSourceMode.USE_LOD_ABOVE -> aboveSlots

        MeshLodSourceMode.AUTO_GENERATE -> {
            val explicitLimit = option.triangleLimit?.takeIf { it > 0 }
            if (explicitLimit != null) {
                decimateSlotsWithTriangleLimit(aboveSlots, explicitLimit, gridCells = gridCells)
            } else {
                val ratio = option.targetRatio.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.01f, 1.0f) ?: defaultRatio
                aboveSlots.map { sm -> sm?.let { decimateSubmesh(it, targetRatio = ratio, gridCells = gridCells) } }
            }
        }
    }

    private fun decimateSlotsWithTriangleLimit(
        sourceSlots: List<SubmeshInput?>,
        explicitLimit: Int,
        gridCells: Int,
    ): List<SubmeshInput?> {
        val nonNullCount = sourceSlots.count { it != null }
        if (nonNullCount == 0) return sourceSlots
        val totalSourceTris = sourceSlots.filterNotNull().sumOf { it.indices.size / 3 }.coerceAtLeast(1)
        if (explicitLimit >= totalSourceTris) {
            return sourceSlots
        }
        val ratio = (explicitLimit.toFloat() / totalSourceTris.toFloat()).coerceIn(0.01f, 1.0f)
        val adaptiveGrid = (gridCells * sqrt(ratio)).roundToInt().coerceIn(4, 32)
        var remainingBudget: Int = explicitLimit
        var remainingNonNull = nonNullCount
        return sourceSlots.map { sm ->
            if (sm == null) {
                null
            } else {
                val smTris = (sm.indices.size / 3).coerceAtLeast(1)
                val share = if (remainingNonNull == 1) {
                    remainingBudget.coerceAtLeast(1)
                } else {
                    max(1, (smTris * ratio).roundToInt()).coerceAtMost(max(1, remainingBudget - (remainingNonNull - 1)))
                }
                val subRatio = (share.toFloat() / smTris.toFloat()).coerceIn(0.01f, 1.0f)
                val decimated = decimateSubmesh(sm, targetRatio = subRatio, gridCells = adaptiveGrid)
                remainingBudget = (remainingBudget - (decimated.indices.size / 3)).coerceAtLeast(1)
                remainingNonNull--
                decimated
            }
        }
    }

    private fun resolvePhysicsSubmeshes(
        highSubs: List<SubmeshInput>,
        mediumSubs: List<SubmeshInput>,
        lowSubs: List<SubmeshInput>,
        lowestSubs: List<SubmeshInput>,
        options: MeshUploadOptions,
    ): List<SubmeshInput> = when (options.physicsSource) {
        MeshPhysicsSource.HIGH -> highSubs

        MeshPhysicsSource.MEDIUM -> mediumSubs

        MeshPhysicsSource.LOW -> lowSubs

        MeshPhysicsSource.LOWEST -> lowestSubs

        MeshPhysicsSource.CUSTOM_FILE -> {
            val custom = options.customPhysicsModel
            if (custom != null) {
                validateModelGeometry(custom, label = options.customPhysicsFileName ?: "Custom physics mesh")
                custom.submeshes
            } else {
                highSubs
            }
        }
    }

    private fun computeBoundsSize(submeshes: List<SubmeshInput>): FloatArray {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (sm in submeshes) {
            val count = sm.positions.size / 3
            for (i in 0 until count) {
                val x = sm.positions[i * 3]
                val y = sm.positions[i * 3 + 1]
                val z = sm.positions[i * 3 + 2]
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (z < minZ) minZ = z
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
            }
        }
        return floatArrayOf(
            (maxX - minX).coerceAtLeast(1e-4f),
            (maxY - minY).coerceAtLeast(1e-4f),
            (maxZ - minZ).coerceAtLeast(1e-4f),
        )
    }

    private fun buildSkinBlock(
        explicitSkin: LlMesh.MeshSkin?,
        includeJointPositions: Boolean,
    ): ByteArray {
        val jointNames = explicitSkin?.jointNames?.takeIf { it.isNotEmpty() && it.size <= 255 }
            ?: listOf("mPelvis")
        val bindShape = explicitSkin?.bindShape?.takeIf { it.size == 16 } ?: IDENTITY_MATRIX_16
        val inverseBind = explicitSkin?.inverseBind
            ?.takeIf { it.size == jointNames.size && it.all { m -> m.size == 16 } }
            ?: List(jointNames.size) { IDENTITY_MATRIX_16 }
        val skinMap = linkedMapOf<String, Any?>(
            "joint_names" to jointNames,
            "bind_shape_matrix" to bindShape.map { it.toDouble() },
            "inverse_bind_matrix" to inverseBind.map { mat -> mat.map { it.toDouble() } },
        )
        if (includeJointPositions || explicitSkin?.altInverseBind != null) {
            val altBind = explicitSkin?.altInverseBind
                ?.takeIf { it.size == jointNames.size && it.all { m -> m.size == 16 } }
                ?: inverseBind
            skinMap["alt_inverse_bind_matrix"] = altBind.map { mat -> mat.map { it.toDouble() } }
        }
        explicitSkin?.pelvisOffset?.takeIf { it.isFinite() }?.let { offset ->
            skinMap["pelvis_offset"] = offset.toDouble()
        }
        return deflate(LlsdBinary.encode(skinMap))
    }

    private fun encodePhysicsMeshList(submeshes: List<SubmeshInput>): List<Map<String, Any?>> = submeshes.map { sm ->
        val vertCount = sm.positions.size / 3
        require(vertCount in 1..MAX_SUBMESH_VERTICES) {
            "Physics submesh vertex count $vertCount out of bounds (1..$MAX_SUBMESH_VERTICES)"
        }
        require(sm.indices.size >= 3) { "Physics submesh has no triangles" }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vertCount) {
            val x = sm.positions[i * 3]
            val y = sm.positions[i * 3 + 1]
            val z = sm.positions[i * 3 + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }
        if (maxX - minX < 1e-6f) maxX = minX + 1e-4f
        if (maxY - minY < 1e-6f) maxY = minY + 1e-4f
        if (maxZ - minZ < 1e-6f) maxZ = minZ + 1e-4f

        val posBytes = ByteArray(vertCount * 6)
        for (i in 0 until vertCount) {
            putU16(posBytes, i * 6, quantize(sm.positions[i * 3], minX, maxX))
            putU16(posBytes, i * 6 + 2, quantize(sm.positions[i * 3 + 1], minY, maxY))
            putU16(posBytes, i * 6 + 4, quantize(sm.positions[i * 3 + 2], minZ, maxZ))
        }

        val triCountAligned = sm.indices.size - (sm.indices.size % 3)
        val triBytes = ByteArray(triCountAligned * 2)
        for (i in 0 until triCountAligned) {
            putU16(triBytes, i * 2, sm.indices[i].coerceIn(0, vertCount - 1))
        }

        linkedMapOf<String, Any?>(
            "PositionDomain" to linkedMapOf(
                "Min" to listOf(minX.toDouble(), minY.toDouble(), minZ.toDouble()),
                "Max" to listOf(maxX.toDouble(), maxY.toDouble(), maxZ.toDouble()),
            ),
            "Position" to posBytes,
            "TriangleList" to triBytes,
        )
    }

    private fun encodeSubmeshList(
        submeshes: List<SubmeshInput?>,
        includeDefaultWeights: Boolean = false,
    ): List<Map<String, Any?>> = submeshes.map { sm ->
        if (sm == null) {
            return@map linkedMapOf<String, Any?>("NoGeometry" to true)
        }
        val vertCount = sm.positions.size / 3
        require(vertCount > 0 && vertCount <= 65535) { "Submesh vertex count $vertCount out of bounds (1..65535)" }
        require(sm.indices.size >= 3) { "Submesh has no triangles" }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vertCount) {
            val x = sm.positions[i * 3]
            val y = sm.positions[i * 3 + 1]
            val z = sm.positions[i * 3 + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }
        if (maxX - minX < 1e-6f) maxX = minX + 1e-4f
        if (maxY - minY < 1e-6f) maxY = minY + 1e-4f
        if (maxZ - minZ < 1e-6f) maxZ = minZ + 1e-4f

        var minU = 0f
        var minV = 0f
        var maxU = 1f
        var maxV = 1f
        if (sm.uvs.size >= vertCount * 2) {
            minU = Float.POSITIVE_INFINITY
            minV = Float.POSITIVE_INFINITY
            maxU = Float.NEGATIVE_INFINITY
            maxV = Float.NEGATIVE_INFINITY
            for (i in 0 until vertCount) {
                val u = sm.uvs[i * 2]
                val v = sm.uvs[i * 2 + 1]
                if (u < minU) minU = u
                if (v < minV) minV = v
                if (u > maxU) maxU = u
                if (v > maxV) maxV = v
            }
        }
        if (maxU - minU < 1e-6f) maxU = minU + 1f
        if (maxV - minV < 1e-6f) maxV = minV + 1f

        val posBytes = ByteArray(vertCount * 6)
        val normBytes = ByteArray(vertCount * 6)
        val uvBytes = ByteArray(vertCount * 4)
        for (i in 0 until vertCount) {
            putU16(posBytes, i * 6, quantize(sm.positions[i * 3], minX, maxX))
            putU16(posBytes, i * 6 + 2, quantize(sm.positions[i * 3 + 1], minY, maxY))
            putU16(posBytes, i * 6 + 4, quantize(sm.positions[i * 3 + 2], minZ, maxZ))

            val nx = sm.normals.getOrElse(i * 3) { 0f }
            val ny = sm.normals.getOrElse(i * 3 + 1) { 0f }
            val nz = sm.normals.getOrElse(i * 3 + 2) { 1f }
            putU16(normBytes, i * 6, quantize(nx.coerceIn(-1f, 1f), -1f, 1f))
            putU16(normBytes, i * 6 + 2, quantize(ny.coerceIn(-1f, 1f), -1f, 1f))
            putU16(normBytes, i * 6 + 4, quantize(nz.coerceIn(-1f, 1f), -1f, 1f))

            val u = sm.uvs.getOrElse(i * 2) { 0f }
            val v = sm.uvs.getOrElse(i * 2 + 1) { 0f }
            putU16(uvBytes, i * 4, quantize(u, minU, maxU))
            putU16(uvBytes, i * 4 + 2, quantize(v, minV, maxV))
        }

        val triCountAligned = sm.indices.size - (sm.indices.size % 3)
        val triBytes = ByteArray(triCountAligned * 2)
        for (i in 0 until triCountAligned) {
            putU16(triBytes, i * 2, sm.indices[i].coerceIn(0, vertCount - 1))
        }

        val faceMap = linkedMapOf<String, Any?>(
            "PositionDomain" to linkedMapOf(
                "Min" to listOf(minX.toDouble(), minY.toDouble(), minZ.toDouble()),
                "Max" to listOf(maxX.toDouble(), maxY.toDouble(), maxZ.toDouble()),
            ),
            "Position" to posBytes,
            "Normal" to normBytes,
            "TexCoord0Domain" to linkedMapOf(
                "Min" to listOf(minU.toDouble(), minV.toDouble()),
                "Max" to listOf(maxU.toDouble(), maxV.toDouble()),
            ),
            "TexCoord0" to uvBytes,
            "TriangleList" to triBytes,
        )
        if (includeDefaultWeights) {
            val sj = sm.skinJoints
            val sw = sm.skinWeights
            if (sj != null && sw != null && sj.size >= vertCount * 4 && sw.size >= vertCount * 4) {
                val out = ByteArrayOutputStream(vertCount * 12)
                for (i in 0 until vertCount) {
                    var written = 0
                    for (k in 0 until 4) {
                        val w = sw[i * 4 + k]
                        val j = sj[i * 4 + k]
                        if (w.isFinite() && w > 0f && j in 0..254) {
                            val q = (w.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(1, 65535)
                            out.write(j and 0xFF)
                            out.write(q and 0xFF)
                            out.write((q ushr 8) and 0xFF)
                            written++
                        }
                    }
                    if (written == 0) {
                        // Fall back to 100% joint 0 so every vertex remains bound
                        out.write(0)
                        out.write(0xFF)
                        out.write(0xFF)
                        out.write(0xFF)
                    } else if (written < 4) {
                        out.write(0xFF)
                    }
                }
                faceMap["Weights"] = out.toByteArray()
            } else {
                // 1 full influence on joint 0 + 0xFF terminator per vertex (4 bytes/vertex)
                val weightBytes = ByteArray(vertCount * 4)
                for (i in 0 until vertCount) {
                    weightBytes[i * 4] = 0
                    putU16(weightBytes, i * 4 + 1, 65535)
                    weightBytes[i * 4 + 3] = 0xFF.toByte()
                }
                faceMap["Weights"] = weightBytes
            }
        }
        faceMap
    }

    internal data class PhysicsConvexHull(
        val vertices: List<FloatArray>,
        val min: FloatArray,
        val max: FloatArray,
        val boundsSize: FloatArray,
    )

    /**
     * Clean-room spatial vertex-clustering LOD decimation.
     * Collapses nearby vertices within a 3D quantization grid and drops degenerate triangles while
     * preserving at least one valid triangle per submesh.
     */
    internal fun decimateSubmesh(sm: SubmeshInput, targetRatio: Float, gridCells: Int): SubmeshInput = MeshUploadRiggingAndLocalCodec.decimateSubmesh(sm, targetRatio, gridCells)

    /**
     * Collect extremal convex-hull vertices along 26 cardinal/diagonal directions (plus AABB corners
     * if needed) along with bounding-box metadata for both LLMesh `physics_convex` encoding and
     * COLLADA physics export.
     */
    internal fun computePhysicsConvexHull(submeshes: List<SubmeshInput>): PhysicsConvexHull = MeshUploadPhysicsHullBuilder.computePhysicsConvexHull(submeshes)

    /**
     * Extract embedded image payloads from a `.glb` or self-contained `.gltf` payload when present,
     * returning raw image bytes in glTF `images[]` order.
     */
    fun extractEmbeddedTexturesFromGltf(bytes: ByteArray, fileName: String = "model.glb"): List<ByteArray> = MeshUploadModelParser.extractEmbeddedTexturesFromGltf(bytes, fileName)

    /**
     * Parse a Collada (`.dae`) XML document into normalized submeshes, honoring `<up_axis>` and
     * `<unit meter="...">` normalization to Second Life `Z_UP` meters.
     */
    fun parseCollada(xmlBytes: ByteArray, fileName: String = "mesh.dae"): ParsedModel = MeshUploadModelParser.parseCollada(xmlBytes, fileName)

    /** Normalize a [ParsedModel] from [sourceUpAxis] (`Y_UP`, `X_UP`, or `Z_UP`) into `Z_UP`. */
    fun normalizeModelToZUp(model: ParsedModel, sourceUpAxis: String): ParsedModel = MeshUploadModelParser.normalizeModelToZUp(model, sourceUpAxis)

    /**
     * Parse a binary glTF 2.0 (`.glb`) payload into submeshes.
     * By default ([convertYUpToZUp] = `true`), rotates canonical glTF `Y_UP` positions and normals
     * into Second Life / OpenSim `Z_UP` via `(x, y, z) -> (x, -z, y)`.
     */
    fun parseGlb(
        bytes: ByteArray,
        fileName: String = "model.glb",
        convertYUpToZUp: Boolean = true,
    ): ParsedModel = MeshUploadModelParser.parseGlb(bytes, fileName, convertYUpToZUp)

    /**
     * Parse a standalone `.gltf` JSON file whose `buffers[].uri` uses embedded base64 `data:` URIs.
     * By default ([convertYUpToZUp] = `true`), rotates canonical glTF `Y_UP` positions and normals
     * into Second Life / OpenSim `Z_UP` via `(x, y, z) -> (x, -z, y)`.
     */
    fun parseGltfJson(
        bytes: ByteArray,
        fileName: String = "model.gltf",
        convertYUpToZUp: Boolean = true,
    ): ParsedModel = MeshUploadModelParser.parseGltfJson(bytes, fileName, convertYUpToZUp)

    internal fun quantize(v: Float, minV: Float, maxV: Float): Int {
        val span = maxV - minV
        if (span <= 1e-7f) return 0
        return (((v - minV) / span).coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
    }

    internal fun putU16(dst: ByteArray, offset: Int, v: Int) {
        dst[offset] = (v and 0xFF).toByte()
        dst[offset + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    internal fun deflate(raw: ByteArray): ByteArray {
        val def = Deflater()
        return try {
            def.setInput(raw)
            def.finish()
            val out = ByteArrayOutputStream(raw.size)
            val buf = ByteArray(4096)
            while (!def.finished()) {
                val n = def.deflate(buf)
                if (n > 0) out.write(buf, 0, n) else break
            }
            out.toByteArray()
        } finally {
            def.end()
        }
    }
}
