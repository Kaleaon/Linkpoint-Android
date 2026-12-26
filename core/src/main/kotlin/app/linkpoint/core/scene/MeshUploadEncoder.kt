package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import kotlin.io.encoding.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Level-of-detail tier in a Second Life / OpenSim `LLMesh` package. */
enum class MeshLodTier {
    HIGH,
    MEDIUM,
    LOW,
    LOWEST,
}

/** Source rule for generating or supplying geometry for a single [MeshLodTier]. */
enum class MeshLodSourceMode {
    AUTO_GENERATE,
    USE_LOD_ABOVE,
    LOAD_FROM_FILE,
}

/** Per-LOD configuration for [MeshUploadOptions]. */
data class MeshLodLevelOption(
    val mode: MeshLodSourceMode = MeshLodSourceMode.AUTO_GENERATE,
    val triangleLimit: Int? = null,
    val targetRatio: Float = 1.0f,
    val customModel: MeshUploadEncoder.ParsedModel? = null,
    val customFileName: String? = null,
)

/** Geometry source used to build the physics shape for an uploaded mesh. */
enum class MeshPhysicsSource {
    HIGH,
    MEDIUM,
    LOW,
    LOWEST,
    CUSTOM_FILE,
}

/** Physics representation encoded into the `LLMesh` archive and `asset_resources`. */
enum class MeshPhysicsShapeMode {
    CONVEX_HULL,
    TRIANGLE_MESH,
}

/** Analyze/Simplify decomposition preset used when [MeshPhysicsShapeMode.CONVEX_HULL] is selected. */
enum class MeshPhysicsDecompositionMode {
    SINGLE_HULL,
    BOUNDING_BOX,
    MULTI_HULL,
}

/**
 * Creator-configurable LOD, physics, scale, texture, and rigging options for 3D mesh uploads.
 * Defaults preserve the legacy auto-decimation (`0.50` / `0.50` / `0.40`) and single convex hull
 * behavior so callers omitting [MeshUploadOptions] remain backward compatible.
 */
data class MeshUploadOptions(
    val highLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 1.0f,
    ),
    val mediumLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 0.50f,
    ),
    val lowLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 0.50f,
    ),
    val lowestLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 0.40f,
    ),
    val physicsSource: MeshPhysicsSource = MeshPhysicsSource.HIGH,
    val physicsShapeMode: MeshPhysicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL,
    val physicsDecompositionMode: MeshPhysicsDecompositionMode = MeshPhysicsDecompositionMode.SINGLE_HULL,
    val customPhysicsModel: MeshUploadEncoder.ParsedModel? = null,
    val customPhysicsFileName: String? = null,
    val scaleMultiplier: Float = 1.0f,
    val includeTextures: Boolean = false,
    val includeSkinWeights: Boolean = false,
    val includeJointPositions: Boolean = false,
    val skin: LlMesh.MeshSkin? = null,
) {
    fun lodOption(tier: MeshLodTier): MeshLodLevelOption = when (tier) {
        MeshLodTier.HIGH -> highLod
        MeshLodTier.MEDIUM -> mediumLod
        MeshLodTier.LOW -> lowLod
        MeshLodTier.LOWEST -> lowestLod
    }

    fun withLodOption(tier: MeshLodTier, option: MeshLodLevelOption): MeshUploadOptions = when (tier) {
        MeshLodTier.HIGH -> copy(highLod = option)
        MeshLodTier.MEDIUM -> copy(mediumLod = option)
        MeshLodTier.LOW -> copy(lowLod = option)
        MeshLodTier.LOWEST -> copy(lowestLod = option)
    }
}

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
        val materialKey: String = "",
        val diffuseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        val textureIndex: Int = -1,
        val skinJoints: IntArray? = null,
        val skinWeights: FloatArray? = null,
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
    fun parseModel(bytes: ByteArray, fileName: String = "mesh.dae"): ParsedModel {
        val isGlb = bytes.size >= 12 &&
            bytes[0] == 0x67.toByte() && bytes[1] == 0x6C.toByte() &&
            bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()
        val lower = fileName.lowercase()
        val startsWithJson = bytes.firstOrNull { !it.toInt().toChar().isWhitespace() } == '{'.code.toByte()
        return when {
            isGlb || lower.endsWith(".glb") -> parseGlb(bytes, fileName)
            lower.endsWith(".gltf") || startsWithJson -> parseGltfJson(bytes, fileName)
            else -> parseCollada(bytes, fileName)
        }
    }

    /**
     * Decode all four LOD tiers (`high_lod`, `medium_lod`, `low_lod`, `lowest_lod`) from an encoded
     * `LLMesh` binary package into a map of LOD name -> [LlMesh.Decoded] for zero-network Local Mesh
     * rendering.
     */
    fun decodeAllLods(llMeshBytes: ByteArray): Map<String, LlMesh.Decoded> {
        val out = LinkedHashMap<String, LlMesh.Decoded>(LlMesh.LODS.size)
        for (lod in LlMesh.LODS) {
            out[lod] = LlMesh.decode(llMeshBytes, preferred = lod)
        }
        return out
    }

    /**
     * Normalize a DCC / Collada / glTF joint name to a canonical Second Life avatar skeleton joint
     * name matching Firestorm Viewer's `fslocalmeshimportbase.cpp` alias table. Unknown or Bento
     * joint names are returned trimmed verbatim.
     */
    fun normalizeAvatarJointName(rawName: String): String {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return trimmed
        if (AvatarSkeleton.isKnown(trimmed)) return trimmed
        val stripped = trimmed
            .substringAfterLast(':')
            .substringAfterLast('/')
            .removePrefix("Armature_")
            .removePrefix("armature_")
        if (AvatarSkeleton.isKnown(stripped)) return stripped
        CANONICAL_JOINT_BY_LOWER[stripped.lowercase()]?.let { return it }
        val compact = stripped.lowercase().replace("_", "").replace("-", "").replace(" ", "")
        JOINT_ALIAS_MAP[compact]?.let { return it }
        return stripped
    }

    private val CANONICAL_JOINT_BY_LOWER: Map<String, String> =
        (AvatarSkeleton.BONES + AvatarSkeleton.COLLISION_VOLUMES).associateBy { it.lowercase() }

    private val JOINT_ALIAS_MAP: Map<String, String> = mapOf(
        "hip" to "mPelvis",
        "hips" to "mPelvis",
        "pelvis" to "mPelvis",
        "abdomen" to "mTorso",
        "spine" to "mTorso",
        "torso" to "mTorso",
        "chest" to "mChest",
        "spine1" to "mSpine1",
        "spine2" to "mSpine2",
        "spine3" to "mSpine3",
        "spine4" to "mSpine4",
        "upperchest" to "mChest",
        "neck" to "mNeck",
        "head" to "mHead",
        "skull" to "mSkull",
        "leye" to "mEyeLeft",
        "lefteye" to "mEyeLeft",
        "eyel" to "mEyeLeft",
        "reye" to "mEyeRight",
        "righteye" to "mEyeRight",
        "eyer" to "mEyeRight",
        "lcollar" to "mCollarLeft",
        "leftcollar" to "mCollarLeft",
        "leftshoulder" to "mCollarLeft",
        "collarl" to "mCollarLeft",
        "rcollar" to "mCollarRight",
        "rightcollar" to "mCollarRight",
        "rightshoulder" to "mCollarRight",
        "collarr" to "mCollarRight",
        "lshldr" to "mShoulderLeft",
        "lshoulder" to "mShoulderLeft",
        "leftarm" to "mShoulderLeft",
        "leftupperarm" to "mShoulderLeft",
        "upperarml" to "mShoulderLeft",
        "rshldr" to "mShoulderRight",
        "rshoulder" to "mShoulderRight",
        "rightarm" to "mShoulderRight",
        "rightupperarm" to "mShoulderRight",
        "upperarmr" to "mShoulderRight",
        "lforearm" to "mElbowLeft",
        "leftforearm" to "mElbowLeft",
        "leftlowerarm" to "mElbowLeft",
        "lowerarml" to "mElbowLeft",
        "rforearm" to "mElbowRight",
        "rightforearm" to "mElbowRight",
        "rightlowerarm" to "mElbowRight",
        "lowerarmr" to "mElbowRight",
        "lhand" to "mWristLeft",
        "lefthand" to "mWristLeft",
        "handl" to "mWristLeft",
        "rhand" to "mWristRight",
        "righthand" to "mWristRight",
        "handr" to "mWristRight",
        "lthigh" to "mHipLeft",
        "leftthigh" to "mHipLeft",
        "leftupleg" to "mHipLeft",
        "leftupperleg" to "mHipLeft",
        "thighl" to "mHipLeft",
        "rthigh" to "mHipRight",
        "rightthigh" to "mHipRight",
        "rightupleg" to "mHipRight",
        "rightupperleg" to "mHipRight",
        "thighr" to "mHipRight",
        "lshin" to "mKneeLeft",
        "leftshin" to "mKneeLeft",
        "leftleg" to "mKneeLeft",
        "leftlowerleg" to "mKneeLeft",
        "shinl" to "mKneeLeft",
        "rshin" to "mKneeRight",
        "rightshin" to "mKneeRight",
        "rightleg" to "mKneeRight",
        "rightlowerleg" to "mKneeRight",
        "shinr" to "mKneeRight",
        "lfoot" to "mAnkleLeft",
        "leftfoot" to "mAnkleLeft",
        "footl" to "mAnkleLeft",
        "rfoot" to "mAnkleRight",
        "rightfoot" to "mAnkleRight",
        "footr" to "mAnkleRight",
        "ltoe" to "mToeLeft",
        "lefttoe" to "mToeLeft",
        "lefttoebase" to "mToeLeft",
        "toel" to "mToeLeft",
        "rtoe" to "mToeRight",
        "righttoe" to "mToeRight",
        "righttoebase" to "mToeRight",
        "toer" to "mToeRight",
    )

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
            val physConvex = buildPhysicsConvexBlock(physicsSubs, options.physicsDecompositionMode)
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

    private fun clampDiffuseColor(rgba: FloatArray): FloatArray = floatArrayOf(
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
            for (v in 0 until vCount) {
                val dstV = vertCursor + v
                outNormals[dstV * 3] = sm.normals.getOrElse(v * 3) { 0f }
                outNormals[dstV * 3 + 1] = sm.normals.getOrElse(v * 3 + 1) { 0f }
                outNormals[dstV * 3 + 2] = sm.normals.getOrElse(v * 3 + 2) { 1f }
                outUvs[dstV * 2] = sm.uvs.getOrElse(v * 2) { 0f }
                outUvs[dstV * 2 + 1] = sm.uvs.getOrElse(v * 2 + 1) { 0f }
            }
            val srcJoints = sm.skinJoints
            val srcWeights = sm.skinWeights
            if (outSkinJoints != null && outSkinWeights != null &&
                srcJoints != null && srcWeights != null &&
                srcJoints.size >= vCount * 4 && srcWeights.size >= vCount * 4
            ) {
                srcJoints.copyInto(outSkinJoints, destinationOffset = vertCursor * 4, endIndex = vCount * 4)
                srcWeights.copyInto(outSkinWeights, destinationOffset = vertCursor * 4, endIndex = vCount * 4)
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
            materialKey = matKey,
            diffuseColor = color,
            textureIndex = texIdx,
            skinJoints = outSkinJoints,
            skinWeights = outSkinWeights,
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
    internal fun decimateSubmesh(sm: SubmeshInput, targetRatio: Float, gridCells: Int): SubmeshInput {
        val triCount = sm.indices.size / 3
        if (triCount <= 2) return sm
        val targetTris = max(1, (triCount * targetRatio).roundToInt())
        val vertCount = sm.positions.size / 3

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
        val spanX = max(maxX - minX, 1e-4f)
        val spanY = max(maxY - minY, 1e-4f)
        val spanZ = max(maxZ - minZ, 1e-4f)

        val cellToCluster = LinkedHashMap<Long, Int>()
        val vertToCluster = IntArray(vertCount)
        val sumPos = ArrayList<Float>()
        val sumNorm = ArrayList<Float>()
        val sumUv = ArrayList<Float>()
        val counts = ArrayList<Int>()

        val hasSkinWeights = sm.skinJoints != null &&
            sm.skinWeights != null &&
            sm.skinJoints.size >= vertCount * 4 &&
            sm.skinWeights.size >= vertCount * 4
        val clusterRepVert = if (hasSkinWeights) ArrayList<Int>() else null

        for (i in 0 until vertCount) {
            val x = sm.positions[i * 3]
            val y = sm.positions[i * 3 + 1]
            val z = sm.positions[i * 3 + 2]
            val gx = (((x - minX) / spanX) * gridCells).toInt().coerceIn(0, gridCells)
            val gy = (((y - minY) / spanY) * gridCells).toInt().coerceIn(0, gridCells)
            val gz = (((z - minZ) / spanZ) * gridCells).toInt().coerceIn(0, gridCells)
            val key = (gx.toLong() shl 40) or (gy.toLong() shl 20) or gz.toLong()
            val cid = cellToCluster.getOrPut(key) {
                val id = counts.size
                sumPos += 0f
                sumPos += 0f
                sumPos += 0f
                sumNorm += 0f
                sumNorm += 0f
                sumNorm += 0f
                sumUv += 0f
                sumUv += 0f
                counts += 0
                clusterRepVert?.add(i)
                id
            }
            vertToCluster[i] = cid
            sumPos[cid * 3] += x
            sumPos[cid * 3 + 1] += y
            sumPos[cid * 3 + 2] += z
            sumNorm[cid * 3] += sm.normals.getOrElse(i * 3) { 0f }
            sumNorm[cid * 3 + 1] += sm.normals.getOrElse(i * 3 + 1) { 0f }
            sumNorm[cid * 3 + 2] += sm.normals.getOrElse(i * 3 + 2) { 1f }
            sumUv[cid * 2] += sm.uvs.getOrElse(i * 2) { 0f }
            sumUv[cid * 2 + 1] += sm.uvs.getOrElse(i * 2 + 1) { 0f }
            counts[cid] = counts[cid] + 1
        }

        val keptIndices = ArrayList<Int>(targetTris * 3)
        val seenTris = HashSet<Long>()
        var t = 0
        while (t + 2 < sm.indices.size) {
            val a = vertToCluster[sm.indices[t].coerceIn(0, vertCount - 1)]
            val b = vertToCluster[sm.indices[t + 1].coerceIn(0, vertCount - 1)]
            val c = vertToCluster[sm.indices[t + 2].coerceIn(0, vertCount - 1)]
            if (a != b && b != c && a != c) {
                val triKey = (min(a, min(b, c)).toLong() shl 32) or (max(a, max(b, c)).toLong() shl 16) or (a + b + c).toLong()
                if (seenTris.add(triKey)) {
                    keptIndices += a
                    keptIndices += b
                    keptIndices += c
                }
            }
            t += 3
        }

        // If clustering didn't reduce enough, stride-subsample remaining triangles down to targetTris.
        val finalIndices = if (keptIndices.size >= 3) {
            val keptTriCount = keptIndices.size / 3
            if (keptTriCount > targetTris) {
                val step = keptTriCount.toFloat() / targetTris.toFloat()
                val sub = IntArray(targetTris * 3)
                for (k in 0 until targetTris) {
                    val srcTri = (k * step).toInt().coerceIn(0, keptTriCount - 1)
                    sub[k * 3] = keptIndices[srcTri * 3]
                    sub[k * 3 + 1] = keptIndices[srcTri * 3 + 1]
                    sub[k * 3 + 2] = keptIndices[srcTri * 3 + 2]
                }
                sub
            } else {
                keptIndices.toIntArray()
            }
        } else {
            // Fall back to keeping the first triangle from the original submesh.
            return SubmeshInput(
                name = sm.name,
                positions = sm.positions,
                normals = sm.normals,
                uvs = sm.uvs,
                indices = intArrayOf(sm.indices[0], sm.indices[1], sm.indices[2]),
                materialKey = sm.materialKey,
                diffuseColor = sm.diffuseColor.copyOf(),
                textureIndex = sm.textureIndex,
                skinJoints = sm.skinJoints,
                skinWeights = sm.skinWeights,
            )
        }

        val clusterCount = counts.size
        val outPos = FloatArray(clusterCount * 3)
        val outNorm = FloatArray(clusterCount * 3)
        val outUv = FloatArray(clusterCount * 2)
        for (i in 0 until clusterCount) {
            val inv = 1f / counts[i].coerceAtLeast(1)
            outPos[i * 3] = sumPos[i * 3] * inv
            outPos[i * 3 + 1] = sumPos[i * 3 + 1] * inv
            outPos[i * 3 + 2] = sumPos[i * 3 + 2] * inv

            val nx = sumNorm[i * 3]
            val ny = sumNorm[i * 3 + 1]
            val nz = sumNorm[i * 3 + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-6f) {
                outNorm[i * 3] = nx / len
                outNorm[i * 3 + 1] = ny / len
                outNorm[i * 3 + 2] = nz / len
            } else {
                outNorm[i * 3 + 2] = 1f
            }

            outUv[i * 2] = sumUv[i * 2] * inv
            outUv[i * 2 + 1] = sumUv[i * 2 + 1] * inv
        }

        val outSkinJoints: IntArray?
        val outSkinWeights: FloatArray?
        if (hasSkinWeights && clusterRepVert != null) {
            val srcJ = sm.skinJoints
            val srcW = sm.skinWeights
            outSkinJoints = IntArray(clusterCount * 4)
            outSkinWeights = FloatArray(clusterCount * 4)
            for (i in 0 until clusterCount) {
                val rep = clusterRepVert[i]
                for (k in 0 until 4) {
                    outSkinJoints[i * 4 + k] = srcJ[rep * 4 + k]
                    outSkinWeights[i * 4 + k] = srcW[rep * 4 + k]
                }
            }
        } else {
            outSkinJoints = null
            outSkinWeights = null
        }

        return SubmeshInput(
            name = sm.name,
            positions = outPos,
            normals = outNorm,
            uvs = outUv,
            indices = finalIndices,
            materialKey = sm.materialKey,
            diffuseColor = sm.diffuseColor.copyOf(),
            textureIndex = sm.textureIndex,
            skinJoints = outSkinJoints,
            skinWeights = outSkinWeights,
        )
    }

    /**
     * Collect extremal convex-hull vertices along 26 cardinal/diagonal directions (plus AABB corners
     * if needed) along with bounding-box metadata for both LLMesh `physics_convex` encoding and
     * COLLADA physics export.
     */
    internal fun computePhysicsConvexHull(submeshes: List<SubmeshInput>): PhysicsConvexHull {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        val allVerts = ArrayList<FloatArray>()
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
                allVerts += floatArrayOf(x, y, z)
            }
        }
        val sizeX = (maxX - minX).coerceAtLeast(1e-4f)
        val sizeY = (maxY - minY).coerceAtLeast(1e-4f)
        val sizeZ = (maxZ - minZ).coerceAtLeast(1e-4f)
        if (maxX - minX < 1e-6f) maxX = minX + 1e-4f
        if (maxY - minY < 1e-6f) maxY = minY + 1e-4f
        if (maxZ - minZ < 1e-6f) maxZ = minZ + 1e-4f

        // Collect unique extremal hull vertices along 26 unit directions (all combinations of -1, 0, +1).
        val hullSet = LinkedHashMap<String, FloatArray>()
        for (dx in -1..1) {
            for (dy in -1..1) {
                for (dz in -1..1) {
                    if (dx == 0 && dy == 0 && dz == 0) continue
                    var bestDot = Float.NEGATIVE_INFINITY
                    var best: FloatArray? = null
                    for (v in allVerts) {
                        val dot = v[0] * dx + v[1] * dy + v[2] * dz
                        if (dot > bestDot) {
                            bestDot = dot
                            best = v
                        }
                    }
                    if (best != null) {
                        val qx = quantize(best[0], minX, maxX)
                        val qy = quantize(best[1], minY, maxY)
                        val qz = quantize(best[2], minZ, maxZ)
                        val _ = hullSet.putIfAbsent("$qx:$qy:$qz", best)
                    }
                }
            }
        }

        // Ensure at least 4 hull vertices (pad with AABB corners for tiny/flat meshes).
        if (hullSet.size < 4) {
            val corners = listOf(
                floatArrayOf(minX, minY, minZ),
                floatArrayOf(maxX, minY, minZ),
                floatArrayOf(minX, maxY, minZ),
                floatArrayOf(minX, minY, maxZ),
            )
            for (c in corners) {
                val qx = quantize(c[0], minX, maxX)
                val qy = quantize(c[1], minY, maxY)
                val qz = quantize(c[2], minZ, maxZ)
                val _ = hullSet.putIfAbsent("$qx:$qy:$qz", c)
            }
        }

        return PhysicsConvexHull(
            vertices = hullSet.values.toList(),
            min = floatArrayOf(minX, minY, minZ),
            max = floatArrayOf(maxX, maxY, maxZ),
            boundsSize = floatArrayOf(sizeX, sizeY, sizeZ),
        )
    }

    private data class PhysicsConvexBlockResult(
        val blockBytes: ByteArray,
        val vertexCount: Int,
        val hullCount: Int,
        val boundsSize: FloatArray,
    )

    /**
     * Build a 3D convex-hull `physics_convex` block (`Min`, `Max`, quantized `BoundingVerts`, and
     * optional `HullList` + `Positions` for [MeshPhysicsDecompositionMode.MULTI_HULL]).
     */
    private fun buildPhysicsConvexBlock(
        submeshes: List<SubmeshInput>,
        decompositionMode: MeshPhysicsDecompositionMode,
    ): PhysicsConvexBlockResult {
        val hull = computePhysicsConvexHull(submeshes)
        val minX = hull.min[0]
        val minY = hull.min[1]
        val minZ = hull.min[2]
        val maxX = hull.max[0]
        val maxY = hull.max[1]
        val maxZ = hull.max[2]

        val boundingVerts = when (decompositionMode) {
            MeshPhysicsDecompositionMode.BOUNDING_BOX -> listOf(
                floatArrayOf(minX, minY, minZ),
                floatArrayOf(maxX, minY, minZ),
                floatArrayOf(minX, maxY, minZ),
                floatArrayOf(maxX, maxY, minZ),
                floatArrayOf(minX, minY, maxZ),
                floatArrayOf(maxX, minY, maxZ),
                floatArrayOf(minX, maxY, maxZ),
                floatArrayOf(maxX, maxY, maxZ),
            )

            MeshPhysicsDecompositionMode.SINGLE_HULL,
            MeshPhysicsDecompositionMode.MULTI_HULL,
            -> hull.vertices
        }

        val boundingVertBytes = ByteArray(boundingVerts.size * 6)
        for ((i, v) in boundingVerts.withIndex()) {
            putU16(boundingVertBytes, i * 6, quantize(v[0], minX, maxX))
            putU16(boundingVertBytes, i * 6 + 2, quantize(v[1], minY, maxY))
            putU16(boundingVertBytes, i * 6 + 4, quantize(v[2], minZ, maxZ))
        }

        val physMap = linkedMapOf<String, Any?>(
            "Min" to listOf(minX.toDouble(), minY.toDouble(), minZ.toDouble()),
            "Max" to listOf(maxX.toDouble(), maxY.toDouble(), maxZ.toDouble()),
            "BoundingVerts" to boundingVertBytes,
        )

        var totalVerts = boundingVerts.size
        var hullCount = 1
        if (decompositionMode == MeshPhysicsDecompositionMode.MULTI_HULL) {
            val subHulls = computeMultiHullDecomposition(submeshes, hull)
            if (subHulls.isNotEmpty()) {
                val hullListBytes = ByteArray(subHulls.size)
                val totalSubHullVerts = subHulls.sumOf { it.size }
                val positionsBytes = ByteArray(totalSubHullVerts * 6)
                var posCursor = 0
                for ((hIdx, verts) in subHulls.withIndex()) {
                    val clampedCount = verts.size.coerceAtMost(255)
                    hullListBytes[hIdx] = clampedCount.toByte()
                    for (i in 0 until clampedCount) {
                        val v = verts[i]
                        putU16(positionsBytes, posCursor * 6, quantize(v[0], minX, maxX))
                        putU16(positionsBytes, posCursor * 6 + 2, quantize(v[1], minY, maxY))
                        putU16(positionsBytes, posCursor * 6 + 4, quantize(v[2], minZ, maxZ))
                        posCursor++
                    }
                }
                physMap["HullList"] = hullListBytes
                physMap["Positions"] = positionsBytes.copyOf(posCursor * 6)
                totalVerts = posCursor
                hullCount = subHulls.size
            }
        }

        val compressed = deflate(LlsdBinary.encode(physMap))
        return PhysicsConvexBlockResult(
            blockBytes = compressed,
            vertexCount = totalVerts,
            hullCount = hullCount,
            boundsSize = hull.boundsSize,
        )
    }

    private fun computeMultiHullDecomposition(
        submeshes: List<SubmeshInput>,
        overallHull: PhysicsConvexHull,
    ): List<List<FloatArray>> {
        if (submeshes.size > 1) {
            return submeshes.map { sm -> computePhysicsConvexHull(listOf(sm)).vertices }
        }
        val only = submeshes.firstOrNull() ?: return listOf(overallHull.vertices)
        val vertCount = only.positions.size / 3
        if (vertCount < 6) {
            return listOf(overallHull.vertices)
        }
        val spanX = overallHull.max[0] - overallHull.min[0]
        val spanY = overallHull.max[1] - overallHull.min[1]
        val spanZ = overallHull.max[2] - overallHull.min[2]
        val splitAxis = when {
            spanX >= spanY && spanX >= spanZ -> 0
            spanY >= spanZ -> 1
            else -> 2
        }
        val mid = (overallHull.min[splitAxis] + overallHull.max[splitAxis]) * 0.5f
        val leftVerts = ArrayList<Float>()
        val rightVerts = ArrayList<Float>()
        for (i in 0 until vertCount) {
            val x = only.positions[i * 3]
            val y = only.positions[i * 3 + 1]
            val z = only.positions[i * 3 + 2]
            val coord = when (splitAxis) {
                0 -> x
                1 -> y
                else -> z
            }
            val target = if (coord <= mid) leftVerts else rightVerts
            target += x
            target += y
            target += z
        }
        if (leftVerts.size < 9 || rightVerts.size < 9) {
            return listOf(overallHull.vertices)
        }
        val leftSub = SubmeshInput("hull_a", leftVerts.toFloatArray(), FloatArray(0), FloatArray(0), intArrayOf(0, 1, 2))
        val rightSub = SubmeshInput("hull_b", rightVerts.toFloatArray(), FloatArray(0), FloatArray(0), intArrayOf(0, 1, 2))
        return listOf(
            computePhysicsConvexHull(listOf(leftSub)).vertices,
            computePhysicsConvexHull(listOf(rightSub)).vertices,
        )
    }

    /**
     * Extract embedded image payloads from a `.glb` or self-contained `.gltf` payload when present,
     * returning raw image bytes in glTF `images[]` order.
     */
    fun extractEmbeddedTexturesFromGltf(bytes: ByteArray, fileName: String = "model.glb"): List<ByteArray> = try {
        val isGlb = bytes.size >= 20 &&
            bytes[0] == 0x67.toByte() && bytes[1] == 0x6C.toByte() &&
            bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()
        if (isGlb) {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.int // magic
            buf.int // version
            buf.int // length
            var jsonText: String? = null
            var binChunk: ByteArray? = null
            while (buf.remaining() >= 8) {
                val chunkLen = buf.int
                val chunkType = buf.int
                if (chunkLen < 0 || chunkLen > buf.remaining()) break
                val data = ByteArray(chunkLen)
                buf.get(data)
                when (chunkType) {
                    0x4E4F534A -> jsonText = data.toString(Charsets.UTF_8)
                    0x004E4942 -> binChunk = data
                }
            }
            if (jsonText != null) {
                extractImagesFromGltfJson(jsonText, listOf(binChunk ?: ByteArray(0)))
            } else {
                emptyList()
            }
        } else if (fileName.lowercase().endsWith(".gltf") ||
            bytes.firstOrNull { !it.toInt().toChar().isWhitespace() } == '{'.code.toByte()
        ) {
            val jsonStr = bytes.toString(Charsets.UTF_8)
            val root = Json.parseToJsonElement(jsonStr).jsonObject
            val buffers = root["buffers"]?.jsonArray.orEmpty().map { elem ->
                val uri = elem.jsonObject["uri"]?.jsonPrimitive?.content.orEmpty()
                val marker = ";base64,"
                val idx = uri.indexOf(marker)
                if (uri.startsWith("data:") && idx >= 0) {
                    Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
                        .decode(uri.substring(idx + marker.length).trim())
                } else {
                    ByteArray(0)
                }
            }
            extractImagesFromGltfJson(jsonStr, buffers)
        } else {
            emptyList()
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun extractImagesFromGltfJson(jsonStr: String, buffers: List<ByteArray>): List<ByteArray> {
        val root = Json.parseToJsonElement(jsonStr).jsonObject
        val images = root["images"]?.jsonArray.orEmpty()
        if (images.isEmpty()) return emptyList()
        val bufferViews = root["bufferViews"]?.jsonArray.orEmpty()
        val out = ArrayList<ByteArray>(images.size)
        for (imgElem in images) {
            val imgObj = imgElem.jsonObject
            val bvIdx = imgObj["bufferView"]?.jsonPrimitive?.intOrNull
            if (bvIdx != null) {
                val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: continue
                val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
                val bin = buffers.getOrNull(bufIdx) ?: continue
                val offset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
                val length = bv["byteLength"]?.jsonPrimitive?.intOrNull ?: continue
                if (offset >= 0 && length > 0 && offset + length <= bin.size) {
                    out += bin.copyOfRange(offset, offset + length)
                }
            } else {
                val uri = imgObj["uri"]?.jsonPrimitive?.content.orEmpty()
                val marker = ";base64,"
                val idx = uri.indexOf(marker)
                if (uri.startsWith("data:") && idx >= 0) {
                    val decoded = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
                        .decode(uri.substring(idx + marker.length).trim())
                    if (decoded.isNotEmpty()) out += decoded
                }
            }
        }
        return out
    }

    fun parseCollada(xmlBytes: ByteArray, fileName: String = "mesh.dae"): ParsedModel {
        val doc = ColladaDomParser.parseDocument(xmlBytes, wrapErrors = false)
        val asset = ColladaDomParser.parseAssetMetadata(doc)
        val unitScale = asset.unitMeterScale
        val upAxis = asset.upAxis
        val materialTable = ColladaDomParser.parseMaterials(doc)
        var parsedSkin: LlMesh.MeshSkin? = null
        val submeshes = ColladaDomParser.parseScenePrimitives(doc).map { prim ->
            val positions = transformVec3ToZUp(prim.positions, upAxis = upAxis, scale = unitScale)
            val normArr = if (prim.normals != null) {
                val rotated = transformVec3ToZUp(prim.normals, upAxis = upAxis, scale = 1f)
                normalizeVec3Array(rotated, fallback = Vec3(0f, 0f, 1f))
            } else {
                ColladaDomParser.computeNormals(
                    positions,
                    prim.indices,
                    fallbackY = 0f,
                    fallbackZ = 1f,
                )
            }
            val matInfo = materialTable.resolveMaterial(prim.materialSymbol)
            val materialKey = matInfo?.name ?: prim.materialSymbol
            val diffuseColor = matInfo?.baseColorFactor?.copyOf() ?: floatArrayOf(1f, 1f, 1f, 1f)
            val textureIndex = matInfo?.textureIndex ?: -1
            val primSkin = prim.skin
            if (parsedSkin == null && primSkin != null && primSkin.jointNames.isNotEmpty()) {
                val mappedNames = primSkin.jointNames.map(::normalizeAvatarJointName)
                parsedSkin = transformSkinToZUp(
                    LlMesh.MeshSkin(
                        jointNames = mappedNames,
                        bindShape = primSkin.bindShapeMatrix,
                        inverseBind = primSkin.inverseBindMatrices,
                        altInverseBind = null,
                        pelvisOffset = null,
                    ),
                    sourceUpAxis = upAxis,
                    unitScale = unitScale,
                )
            }
            SubmeshInput(
                name = prim.name,
                positions = positions,
                normals = normArr,
                uvs = prim.uvs,
                indices = prim.indices,
                materialKey = materialKey,
                diffuseColor = diffuseColor,
                textureIndex = textureIndex,
                skinJoints = prim.skinJoints,
                skinWeights = prim.skinWeights,
            )
        }
        return ParsedModel(
            name = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "ColladaMesh" },
            submeshes = submeshes,
            skin = parsedSkin,
        )
    }

    /**
     * Normalize all submesh positions and normals in [model] from [sourceUpAxis] (`Y_UP`, `X_UP`, or `Z_UP`)
     * into Second Life / OpenSim's right-handed `Z_UP` coordinate space. Preserves `Z_UP` verbatim.
     */
    fun normalizeModelToZUp(model: ParsedModel, sourceUpAxis: String): ParsedModel {
        val axis = sourceUpAxis.trim().uppercase()
        if (axis == "Z_UP" || (axis != "Y_UP" && axis != "X_UP")) {
            return model
        }
        return model.copy(
            submeshes = model.submeshes.map { sm ->
                val positions = transformVec3ToZUp(sm.positions, upAxis = axis, scale = 1f)
                val normals = if (sm.normals.isNotEmpty()) {
                    normalizeVec3Array(
                        transformVec3ToZUp(sm.normals, upAxis = axis, scale = 1f),
                        fallback = Vec3(0f, 0f, 1f),
                    )
                } else {
                    sm.normals
                }
                sm.copy(positions = positions, normals = normals)
            },
            skin = model.skin?.let { transformSkinToZUp(it, axis) },
        )
    }

    /**
     * Match the basis/unit transform applied to the vertices: every column-major skin matrix
     * becomes C * M * C^-1, so inverse-bind * bind-shape * converted position equals the
     * original bind-space result expressed in the viewer's Z-up meter coordinates.
     */
    private fun transformSkinToZUp(
        skin: LlMesh.MeshSkin,
        sourceUpAxis: String,
        unitScale: Float = 1f,
    ): LlMesh.MeshSkin {
        val axis = sourceUpAxis.trim().uppercase()
        if (axis != "X_UP" && axis != "Y_UP" && unitScale == 1f) return skin
        require(unitScale.isFinite() && unitScale > 0f && (1f / unitScale).isFinite()) {
            "Invalid rigged mesh unit scale"
        }
        val basis = identityMat4()
        val transformed = transformVec3ToZUp(
            floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
            upAxis = axis,
            scale = unitScale,
        )
        for (col in 0..2) {
            for (row in 0..2) {
                basis[col * 4 + row] = transformed[col * 3 + row]
            }
        }
        val inverse = identityMat4()
        for (col in 0..2) {
            for (row in 0..2) {
                inverse[col * 4 + row] = (basis[row * 4 + col] / unitScale) / unitScale
            }
        }
        fun normalize(matrix: FloatArray): FloatArray = multiplyMat4(multiplyMat4(basis, matrix), inverse).also { converted ->
            require(converted.all { it.isFinite() }) { "Rigged mesh bind matrix exceeds supported coordinate range" }
        }
        return LlMesh.MeshSkin(
            jointNames = skin.jointNames,
            bindShape = normalize(skin.bindShape),
            inverseBind = skin.inverseBind.map(::normalize),
            altInverseBind = skin.altInverseBind?.map(::normalize),
            pelvisOffset = skin.pelvisOffset?.times(unitScale),
        )
    }

    private fun transformVec3ToZUp(src: FloatArray, upAxis: String, scale: Float): FloatArray {
        val axis = upAxis.trim().uppercase()
        val rotateYUp = axis == "Y_UP"
        val rotateXUp = axis == "X_UP"
        if (!rotateYUp && !rotateXUp && scale == 1f) {
            return src.copyOf()
        }
        val dst = FloatArray(src.size)
        var i = 0
        while (i + 2 < src.size) {
            val x = src[i] * scale
            val y = src[i + 1] * scale
            val z = src[i + 2] * scale
            when {
                rotateYUp -> {
                    // Right-handed Y-up -> Z-up (+90° around X): (x, y, z) -> (x, -z, y)
                    dst[i] = x
                    dst[i + 1] = -z
                    dst[i + 2] = y
                }

                rotateXUp -> {
                    // Right-handed X-up -> Z-up (matches Collada 1.4.1 basis & X_UP -> Y_UP -> Z_UP):
                    // (x, y, z) -> (-y, -z, x)
                    dst[i] = -y
                    dst[i + 1] = -z
                    dst[i + 2] = x
                }

                else -> {
                    dst[i] = x
                    dst[i + 1] = y
                    dst[i + 2] = z
                }
            }
            i += 3
        }
        return dst
    }

    private fun rotateYUpToZUpInPlace(arr: FloatArray): FloatArray {
        var i = 0
        while (i + 2 < arr.size) {
            val y = arr[i + 1]
            val z = arr[i + 2]
            arr[i + 1] = -z
            arr[i + 2] = y
            i += 3
        }
        return arr
    }

    /**
     * Parse a binary glTF 2.0 (`.glb`) payload into submeshes.
     * By default ([convertYUpToZUp] = `true`), rotates canonical glTF `Y_UP` positions and normals
     * into Second Life / OpenSim `Z_UP` via `(x, y, z) -> (x, -z, y)`.
     */
    fun parseGlb(
        bytes: ByteArray,
        fileName: String = "model.glb",
        convertYUpToZUp: Boolean = true,
    ): ParsedModel {
        require(bytes.size >= 20) { "GLB file too small" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        require(magic == 0x46546C67) { "Not a valid binary glTF (.glb) file" }
        buf.int // version
        buf.int // total length

        var jsonText: String? = null
        var binChunk: ByteArray? = null
        while (buf.remaining() >= 8) {
            val chunkLen = buf.int
            val chunkType = buf.int
            require(chunkLen >= 0 && chunkLen <= buf.remaining()) { "Truncated GLB chunk" }
            val data = ByteArray(chunkLen)
            buf.get(data)
            when (chunkType) {
                0x4E4F534A -> jsonText = data.toString(Charsets.UTF_8)
                0x004E4942 -> binChunk = data
            }
        }
        val jsonStr = jsonText ?: throw IllegalArgumentException("GLB missing JSON chunk")
        val bin = binChunk ?: ByteArray(0)
        return parseGltfDocument(jsonStr, listOf(bin), fileName, convertYUpToZUp = convertYUpToZUp)
    }

    /**
     * Parse a standalone `.gltf` JSON file whose `buffers[].uri` uses embedded base64 `data:` URIs.
     * By default ([convertYUpToZUp] = `true`), rotates canonical glTF `Y_UP` positions and normals
     * into Second Life / OpenSim `Z_UP` via `(x, y, z) -> (x, -z, y)`.
     */
    fun parseGltfJson(
        bytes: ByteArray,
        fileName: String = "model.gltf",
        convertYUpToZUp: Boolean = true,
    ): ParsedModel {
        val jsonStr = bytes.toString(Charsets.UTF_8)
        val root = Json.parseToJsonElement(jsonStr).jsonObject
        val buffersArr = root["buffers"]?.jsonArray.orEmpty()
        val decodedBuffers = buffersArr.map { elem ->
            val uri = elem.jsonObject["uri"]?.jsonPrimitive?.content.orEmpty()
            val marker = ";base64,"
            val idx = uri.indexOf(marker)
            if (uri.startsWith("data:") && idx >= 0) {
                Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
                    .decode(uri.substring(idx + marker.length).trim())
            } else {
                throw IllegalArgumentException(
                    "External .bin buffers in .gltf files are not self-contained. Export as binary .glb or embedded .gltf.",
                )
            }
        }
        return parseGltfDocument(jsonStr, decodedBuffers, fileName, convertYUpToZUp = convertYUpToZUp)
    }

    private data class GltfMaterialBinding(
        val materialKey: String,
        val diffuseColor: FloatArray,
        val textureIndex: Int,
    )

    private data class RawGltfPrimitive(
        val name: String,
        val positions: FloatArray,
        val normals: FloatArray?,
        val uvs: FloatArray,
        val indices: IntArray,
        val materialKey: String,
        val diffuseColor: FloatArray,
        val textureIndex: Int,
        val skinJoints: IntArray? = null,
        val skinWeights: FloatArray? = null,
    )

    private fun parseGltfNodeLocalMatrix(nodeObj: JsonObject): FloatArray {
        val matrixArr = nodeObj["matrix"]?.jsonArray
        if (matrixArr != null && matrixArr.size >= 16) {
            val mat = FloatArray(16)
            var valid = true
            for (i in 0 until 16) {
                val v = matrixArr[i].jsonPrimitive.floatOrNull
                if (v == null || !v.isFinite()) {
                    valid = false
                    break
                }
                mat[i] = v
            }
            if (valid) return mat
        }

        val transArr = nodeObj["translation"]?.jsonArray
        val rotArr = nodeObj["rotation"]?.jsonArray
        val scaleArr = nodeObj["scale"]?.jsonArray
        if (transArr == null && rotArr == null && scaleArr == null) {
            return identityMat4()
        }

        val tx = transArr?.getOrNull(0)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 0f
        val ty = transArr?.getOrNull(1)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 0f
        val tz = transArr?.getOrNull(2)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 0f

        val rx = rotArr?.getOrNull(0)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 0f
        val ry = rotArr?.getOrNull(1)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 0f
        val rz = rotArr?.getOrNull(2)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 0f
        val rw = rotArr?.getOrNull(3)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 1f
        val quat = Quat(rx, ry, rz, rw).normalized()

        val sx = scaleArr?.getOrNull(0)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 1f
        val sy = scaleArr?.getOrNull(1)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 1f
        val sz = scaleArr?.getOrNull(2)?.jsonPrimitive?.floatOrNull?.takeIf { it.isFinite() } ?: 1f

        return composeTrsMatrix(Vec3(tx, ty, tz), quat, sx, sy, sz)
    }

    private fun parseGltfDocument(
        jsonStr: String,
        buffers: List<ByteArray>,
        fileName: String,
        convertYUpToZUp: Boolean = true,
    ): ParsedModel {
        val root = Json.parseToJsonElement(jsonStr).jsonObject
        val accessors = root["accessors"]?.jsonArray.orEmpty()
        val bufferViews = root["bufferViews"]?.jsonArray.orEmpty()
        val meshes = root["meshes"]?.jsonArray.orEmpty()
        val nodes = root["nodes"]?.jsonArray.orEmpty()
        val scenes = root["scenes"]?.jsonArray.orEmpty()
        val textures = root["textures"]?.jsonArray.orEmpty()
        val materials = root["materials"]?.jsonArray.orEmpty()
        val parsedMaterials = materials.mapIndexed { matIdx, matElem ->
            val matObj = matElem.jsonObject
            val matName = matObj["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val materialKey = matName.ifBlank { "material_$matIdx" }
            val pbrObj = matObj["pbrMetallicRoughness"]?.jsonObject
            val specGlossObj = matObj["extensions"]?.jsonObject
                ?.get("KHR_materials_pbrSpecularGlossiness")?.jsonObject
            val colorArr = pbrObj?.get("baseColorFactor")?.jsonArray
                ?: specGlossObj?.get("diffuseFactor")?.jsonArray
            val diffuseColor = if (colorArr != null && colorArr.size >= 3) {
                clampDiffuseColor(
                    floatArrayOf(
                        colorArr.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 1f,
                        colorArr.getOrNull(1)?.jsonPrimitive?.floatOrNull ?: 1f,
                        colorArr.getOrNull(2)?.jsonPrimitive?.floatOrNull ?: 1f,
                        colorArr.getOrNull(3)?.jsonPrimitive?.floatOrNull ?: 1f,
                    ),
                )
            } else {
                floatArrayOf(1f, 1f, 1f, 1f)
            }
            val texIdx = pbrObj?.get("baseColorTexture")?.jsonObject?.get("index")?.jsonPrimitive?.intOrNull
                ?: specGlossObj?.get("diffuseTexture")?.jsonObject?.get("index")?.jsonPrimitive?.intOrNull
            val imageIdx = texIdx?.let { idx ->
                textures.getOrNull(idx)?.jsonObject?.get("source")?.jsonPrimitive?.intOrNull
            }?.takeIf { it >= 0 } ?: -1
            GltfMaterialBinding(
                materialKey = materialKey,
                diffuseColor = diffuseColor,
                textureIndex = imageIdx,
            )
        }
        val skins = root["skins"]?.jsonArray.orEmpty()
        val submeshes = ArrayList<SubmeshInput>()
        var resolvedSkin: LlMesh.MeshSkin? = null

        fun readFloats(accessorIdx: Int, components: Int): FloatArray? {
            val acc = accessors.getOrNull(accessorIdx)?.jsonObject ?: return null
            val bvIdx = acc["bufferView"]?.jsonPrimitive?.intOrNull ?: return null
            val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: return null
            val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
            val bin = buffers.getOrNull(bufIdx) ?: return null
            val viewOffset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val accOffset = acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val byteStride = bv["byteStride"]?.jsonPrimitive?.intOrNull ?: (components * 4)
            val count = acc["count"]?.jsonPrimitive?.int ?: return null
            val out = FloatArray(count * components)
            val bBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                val base = viewOffset + accOffset + i * byteStride
                if (base + components * 4 > bin.size) break
                for (c in 0 until components) {
                    out[i * components + c] = bBuf.getFloat(base + c * 4)
                }
            }
            return out
        }

        fun readIndices(accessorIdx: Int): IntArray? {
            val acc = accessors.getOrNull(accessorIdx)?.jsonObject ?: return null
            val bvIdx = acc["bufferView"]?.jsonPrimitive?.intOrNull ?: return null
            val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: return null
            val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
            val bin = buffers.getOrNull(bufIdx) ?: return null
            val viewOffset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val accOffset = acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val count = acc["count"]?.jsonPrimitive?.int ?: return null
            val compType = acc["componentType"]?.jsonPrimitive?.int ?: return null
            val out = IntArray(count)
            val bBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                when (compType) {
                    5121 -> out[i] = bin.getOrElse(viewOffset + accOffset + i) { 0 }.toInt() and 0xFF

                    5123 -> {
                        val pos = viewOffset + accOffset + i * 2
                        if (pos + 2 <= bin.size) out[i] = bBuf.getShort(pos).toInt() and 0xFFFF
                    }

                    5125 -> {
                        val pos = viewOffset + accOffset + i * 4
                        if (pos + 4 <= bin.size) out[i] = bBuf.getInt(pos)
                    }
                }
            }
            return out
        }

        fun readJoints4(accessorIdx: Int): IntArray? {
            val acc = accessors.getOrNull(accessorIdx)?.jsonObject ?: return null
            val bvIdx = acc["bufferView"]?.jsonPrimitive?.intOrNull ?: return null
            val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: return null
            val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
            val bin = buffers.getOrNull(bufIdx) ?: return null
            val viewOffset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val accOffset = acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val count = acc["count"]?.jsonPrimitive?.int ?: return null
            val compType = acc["componentType"]?.jsonPrimitive?.int ?: return null
            val elemSize = when (compType) {
                5121 -> 1
                5123 -> 2
                else -> return null
            }
            val byteStride = bv["byteStride"]?.jsonPrimitive?.intOrNull ?: (elemSize * 4)
            val out = IntArray(count * 4)
            val bBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                val base = viewOffset + accOffset + i * byteStride
                if (base + elemSize * 4 > bin.size) break
                for (c in 0 until 4) {
                    out[i * 4 + c] = when (compType) {
                        5121 -> bin[base + c].toInt() and 0xFF
                        5123 -> bBuf.getShort(base + c * 2).toInt() and 0xFFFF
                        else -> 0
                    }
                }
            }
            return out
        }

        fun readWeights4(accessorIdx: Int): FloatArray? {
            val acc = accessors.getOrNull(accessorIdx)?.jsonObject ?: return null
            val bvIdx = acc["bufferView"]?.jsonPrimitive?.intOrNull ?: return null
            val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: return null
            val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
            val bin = buffers.getOrNull(bufIdx) ?: return null
            val viewOffset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val accOffset = acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
            val count = acc["count"]?.jsonPrimitive?.int ?: return null
            val compType = acc["componentType"]?.jsonPrimitive?.int ?: return null
            val elemSize = when (compType) {
                5121 -> 1
                5123 -> 2
                5126 -> 4
                else -> return null
            }
            val byteStride = bv["byteStride"]?.jsonPrimitive?.intOrNull ?: (elemSize * 4)
            val out = FloatArray(count * 4)
            val bBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                val base = viewOffset + accOffset + i * byteStride
                if (base + elemSize * 4 > bin.size) break
                var sum = 0f
                for (c in 0 until 4) {
                    val w = when (compType) {
                        5121 -> (bin[base + c].toInt() and 0xFF) / 255f
                        5123 -> (bBuf.getShort(base + c * 2).toInt() and 0xFFFF) / 65535f
                        5126 -> bBuf.getFloat(base + c * 4).takeIf { it.isFinite() } ?: 0f
                        else -> 0f
                    }.coerceAtLeast(0f)
                    out[i * 4 + c] = w
                    sum += w
                }
                if (sum > 1e-6f) {
                    for (c in 0 until 4) out[i * 4 + c] /= sum
                }
            }
            return out
        }

        fun parseGltfSkin(skinIdx: Int): LlMesh.MeshSkin? {
            val skinObj = skins.getOrNull(skinIdx)?.jsonObject ?: return null
            val jointIndices = skinObj["joints"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty()
            if (jointIndices.isEmpty() || jointIndices.size > 255) return null
            val jointNames = jointIndices.mapIndexed { idx, nodeIdx ->
                val rawName = nodes.getOrNull(nodeIdx)?.jsonObject?.get("name")?.jsonPrimitive?.content
                    ?.takeIf { it.isNotBlank() }
                    ?: "Joint_$idx"
                normalizeAvatarJointName(rawName)
            }
            val ibmAccessorIdx = skinObj["inverseBindMatrices"]?.jsonPrimitive?.intOrNull
            val rawIbms = ibmAccessorIdx?.let { readFloats(it, 16) }
            val inverseBinds = List(jointNames.size) { jIdx ->
                if (rawIbms != null && (jIdx + 1) * 16 <= rawIbms.size) {
                    val mat = FloatArray(16) { k -> rawIbms[jIdx * 16 + k] }
                    if (mat.all { it.isFinite() }) mat else identityMat4()
                } else {
                    identityMat4()
                }
            }
            val rawSkin = LlMesh.MeshSkin(
                jointNames = jointNames,
                bindShape = identityMat4(),
                inverseBind = inverseBinds,
                altInverseBind = null,
                pelvisOffset = null,
            )
            return if (convertYUpToZUp) transformSkinToZUp(rawSkin, "Y_UP") else rawSkin
        }

        // Pre-decode all meshes so multiple node instances can share decoded accessor arrays.
        val parsedMeshes = ArrayList<List<RawGltfPrimitive>>(meshes.size)
        for ((mIdx, mElem) in meshes.withIndex()) {
            val mObj = mElem.jsonObject
            val mName = mObj["name"]?.jsonPrimitive?.content ?: "Mesh #$mIdx"
            val primitives = mObj["primitives"]?.jsonArray.orEmpty()
            val meshPrims = ArrayList<RawGltfPrimitive>(primitives.size)
            for ((pIdx, pElem) in primitives.withIndex()) {
                val pObj = pElem.jsonObject
                val attrs = pObj["attributes"]?.jsonObject ?: continue
                val posIdx = attrs["POSITION"]?.jsonPrimitive?.intOrNull ?: continue
                val positions = readFloats(posIdx, 3) ?: continue
                val vertCount = positions.size / 3
                val indices = pObj["indices"]?.jsonPrimitive?.intOrNull?.let(::readIndices)
                    ?: IntArray(vertCount) { it }
                val normals = attrs["NORMAL"]?.jsonPrimitive?.intOrNull?.let { readFloats(it, 3) }
                val uvs = attrs["TEXCOORD_0"]?.jsonPrimitive?.intOrNull?.let { readFloats(it, 2) }
                    ?: FloatArray(vertCount * 2)
                val matBinding = pObj["material"]?.jsonPrimitive?.intOrNull?.let { parsedMaterials.getOrNull(it) }
                val joints0 = attrs["JOINTS_0"]?.jsonPrimitive?.intOrNull?.let(::readJoints4)
                val weights0 = attrs["WEIGHTS_0"]?.jsonPrimitive?.intOrNull?.let(::readWeights4)
                meshPrims += RawGltfPrimitive(
                    name = "$mName #$pIdx",
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                    materialKey = matBinding?.materialKey.orEmpty(),
                    diffuseColor = matBinding?.diffuseColor ?: floatArrayOf(1f, 1f, 1f, 1f),
                    textureIndex = matBinding?.textureIndex ?: -1,
                    skinJoints = joints0,
                    skinWeights = weights0,
                )
            }
            parsedMeshes += meshPrims
        }

        val budget = ColladaDomParser.SceneGraphBudget()

        fun emitMeshInstance(meshIdx: Int, worldMat: FloatArray, skinIdx: Int? = null) {
            val rawPrims = parsedMeshes.getOrNull(meshIdx) ?: return
            val nodeSkin = skinIdx?.let(::parseGltfSkin)
            if (resolvedSkin == null && nodeSkin != null) {
                resolvedSkin = nodeSkin
            }
            val effectiveMat = if (nodeSkin != null) identityMat4() else worldMat
            val isIdentity = isIdentityMat4(effectiveMat)
            val negDet = !isIdentity && mat4Determinant3x3(effectiveMat) < 0f
            for (prim in rawPrims) {
                budget.recordPrimitiveEmission(prim.positions.size / 3, "glTF")
                val worldPositions = if (isIdentity) {
                    prim.positions.copyOf()
                } else {
                    transformPositions(prim.positions, effectiveMat)
                }
                val positions = if (convertYUpToZUp) {
                    rotateYUpToZUpInPlace(worldPositions)
                } else {
                    worldPositions
                }
                val indices = if (negDet) {
                    flipTriangleWinding(prim.indices)
                } else {
                    prim.indices.copyOf()
                }
                val normals = if (prim.normals != null) {
                    val worldNormals = if (isIdentity) {
                        prim.normals.copyOf()
                    } else {
                        transformNormals(prim.normals, effectiveMat)
                    }
                    if (convertYUpToZUp) {
                        rotateYUpToZUpInPlace(worldNormals)
                    } else {
                        worldNormals
                    }
                } else {
                    computeSmoothNormals(positions, indices)
                }
                submeshes += SubmeshInput(
                    name = prim.name,
                    positions = positions,
                    normals = normals,
                    uvs = prim.uvs.copyOf(),
                    indices = indices,
                    materialKey = prim.materialKey,
                    diffuseColor = prim.diffuseColor.copyOf(),
                    textureIndex = prim.textureIndex,
                    skinJoints = prim.skinJoints?.copyOf(),
                    skinWeights = prim.skinWeights?.copyOf(),
                )
            }
        }

        if (nodes.isNotEmpty()) {
            var usingCycleFallbackRoots = false
            val rootNodeIndices = if (scenes.isNotEmpty()) {
                val activeSceneIdx = root["scene"]?.jsonPrimitive?.intOrNull ?: 0
                val sceneObj = scenes.getOrNull(activeSceneIdx)?.jsonObject ?: scenes.firstOrNull()?.jsonObject
                sceneObj?.get("nodes")?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty()
            } else {
                val childSet = HashSet<Int>()
                for (nElem in nodes) {
                    val children = nElem.jsonObject["children"]?.jsonArray.orEmpty()
                    for (c in children) {
                        c.jsonPrimitive.intOrNull?.let { val _ = childSet.add(it) }
                    }
                }
                val roots = nodes.indices.filter { it !in childSet }
                if (roots.isEmpty()) {
                    usingCycleFallbackRoots = true
                    nodes.indices.toList()
                } else {
                    roots
                }
            }

            val activePath = HashSet<Int>()
            val visitedNodes = HashSet<Int>()
            val rootIdentity = identityMat4()

            fun traverseNode(nodeIdx: Int, parentWorld: FloatArray, depth: Int) {
                if (depth > ColladaDomParser.MAX_SCENE_GRAPH_DEPTH || nodeIdx !in nodes.indices) return
                if (nodeIdx in activePath) return
                if (!visitedNodes.add(nodeIdx)) {
                    throw IllegalArgumentException(
                        "glTF scene graph violates single-parent tree invariant: node $nodeIdx is referenced more than once",
                    )
                }
                budget.recordNodeVisit("glTF")
                val _ = activePath.add(nodeIdx)
                try {
                    val nodeObj = nodes[nodeIdx].jsonObject
                    val localMat = parseGltfNodeLocalMatrix(nodeObj)
                    val worldMat = when {
                        isIdentityMat4(parentWorld) -> localMat
                        isIdentityMat4(localMat) -> parentWorld
                        else -> multiplyMat4(parentWorld, localMat)
                    }
                    val meshIdx = nodeObj["mesh"]?.jsonPrimitive?.intOrNull
                    val skinIdx = nodeObj["skin"]?.jsonPrimitive?.intOrNull
                    if (meshIdx != null) {
                        emitMeshInstance(meshIdx, worldMat, skinIdx = skinIdx)
                    }
                    val children = nodeObj["children"]?.jsonArray.orEmpty()
                    for (childElem in children) {
                        val childIdx = childElem.jsonPrimitive.intOrNull ?: continue
                        traverseNode(childIdx, worldMat, depth + 1)
                    }
                } finally {
                    val _ = activePath.remove(nodeIdx)
                }
            }

            for (rootIdx in rootNodeIndices) {
                if (usingCycleFallbackRoots && rootIdx in visitedNodes) continue
                traverseNode(rootIdx, rootIdentity, depth = 0)
            }
        }

        // Fallback for scene-less glTF files (no `nodes` or no mesh-referencing nodes).
        if (submeshes.isEmpty()) {
            val identity = identityMat4()
            val fallbackSkinIdx = if (skins.isNotEmpty()) 0 else null
            for (mIdx in parsedMeshes.indices) {
                emitMeshInstance(mIdx, identity, skinIdx = fallbackSkinIdx)
            }
        }

        return ParsedModel(
            name = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "GltfMesh" },
            submeshes = submeshes,
            skin = resolvedSkin,
        )
    }

    private fun quantize(v: Float, minV: Float, maxV: Float): Int {
        val span = maxV - minV
        if (span <= 1e-7f) return 0
        return (((v - minV) / span).coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
    }

    private fun putU16(dst: ByteArray, offset: Int, v: Int) {
        dst[offset] = (v and 0xFF).toByte()
        dst[offset + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun deflate(raw: ByteArray): ByteArray {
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
