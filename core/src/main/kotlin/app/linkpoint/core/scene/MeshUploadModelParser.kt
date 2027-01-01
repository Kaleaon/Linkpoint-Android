package app.linkpoint.core.scene

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.encoding.Base64

/**
 * COLLADA, glTF, and GLB model parsing, embedded texture extraction, and Z-up normalization
 * helpers extracted from [MeshUploadEncoder].
 */
internal object MeshUploadModelParser {
    /** Parse a `.glb` (magic `glTF`), `.gltf` (glTF 2.0 JSON), or `.dae` (Collada XML) payload into normalized submeshes. */
    fun parseModel(bytes: ByteArray, fileName: String = "mesh.dae"): MeshUploadEncoder.ParsedModel {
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

    fun parseCollada(xmlBytes: ByteArray, fileName: String = "mesh.dae"): MeshUploadEncoder.ParsedModel {
        val doc = ColladaDomParser.parseDocument(xmlBytes, wrapErrors = false)
        val asset = ColladaDomParser.parseAssetMetadata(doc)
        val unitScale = asset.unitMeterScale
        val upAxis = asset.upAxis
        var parsedSkin: LlMesh.MeshSkin? = null
        val materialTable = ColladaDomParser.parseMaterials(doc)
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
            val primSkin = prim.skin
            if (parsedSkin == null && primSkin != null && primSkin.jointNames.isNotEmpty()) {
                val mappedNames = primSkin.jointNames.map(MeshUploadEncoder::normalizeAvatarJointName)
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
            val matInfo = materialTable.resolveMaterial(prim.materialSymbol)
            val materialKey = matInfo?.name ?: prim.materialSymbol
            val diffuseColor = matInfo?.baseColorFactor?.copyOf() ?: floatArrayOf(1f, 1f, 1f, 1f)
            val textureIndex = matInfo?.textureIndex ?: -1
            MeshUploadEncoder.SubmeshInput(
                name = prim.name,
                positions = positions,
                normals = normArr,
                uvs = prim.uvs,
                indices = prim.indices,
                skinJoints = prim.skinJoints,
                skinWeights = prim.skinWeights,
                materialKey = materialKey,
                diffuseColor = diffuseColor,
                textureIndex = textureIndex,
            )
        }
        return MeshUploadEncoder.ParsedModel(
            name = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "ColladaMesh" },
            submeshes = submeshes,
            skin = parsedSkin,
        )
    }

    /**
     * Normalize all submesh positions and normals in [model] from [sourceUpAxis] (`Y_UP`, `X_UP`, or `Z_UP`)
     * into Second Life / OpenSim's right-handed `Z_UP` coordinate space. Preserves `Z_UP` verbatim.
     */
    fun normalizeModelToZUp(model: MeshUploadEncoder.ParsedModel, sourceUpAxis: String): MeshUploadEncoder.ParsedModel {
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
    ): MeshUploadEncoder.ParsedModel {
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
    ): MeshUploadEncoder.ParsedModel {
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
        val skinJoints: IntArray? = null,
        val skinWeights: FloatArray? = null,
        val materialKey: String,
        val diffuseColor: FloatArray,
        val textureIndex: Int,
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
    ): MeshUploadEncoder.ParsedModel {
        val root = Json.parseToJsonElement(jsonStr).jsonObject
        val accessors = root["accessors"]?.jsonArray.orEmpty()
        val bufferViews = root["bufferViews"]?.jsonArray.orEmpty()
        val meshes = root["meshes"]?.jsonArray.orEmpty()
        val nodes = root["nodes"]?.jsonArray.orEmpty()
        val scenes = root["scenes"]?.jsonArray.orEmpty()
        val skins = root["skins"]?.jsonArray.orEmpty()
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
                MeshUploadEncoder.clampDiffuseColor(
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
        val submeshes = ArrayList<MeshUploadEncoder.SubmeshInput>()
        var resolvedSkin: LlMesh.MeshSkin? = null

        fun readFloats(accessorIdx: Int, components: Int): FloatArray? = MeshUploadSourceDecodeGuards.readGltfFloats(accessorIdx, components, accessors, bufferViews, buffers)

        fun readIndices(accessorIdx: Int): IntArray? = MeshUploadSourceDecodeGuards.readGltfIndices(accessorIdx, accessors, bufferViews, buffers)

        fun readJoints4(accessorIdx: Int): IntArray? = MeshUploadRiggingAndLocalCodec.readGltfJoints4(accessorIdx, accessors, bufferViews, buffers)

        fun readWeights4(accessorIdx: Int): FloatArray? = MeshUploadRiggingAndLocalCodec.readGltfWeights4(accessorIdx, accessors, bufferViews, buffers)

        fun parseGltfSkin(skinIdx: Int): LlMesh.MeshSkin? {
            val rawSkin = MeshUploadRiggingAndLocalCodec.parseGltfSkin(skinIdx, skins, nodes, ::readFloats) ?: return null
            return if (convertYUpToZUp) transformSkinToZUp(rawSkin, "Y_UP") else rawSkin
        }

        // Pre-decode all meshes so multiple node instances can share decoded accessor arrays.
        val rawBudget = ColladaDomParser.SceneGraphBudget()
        val parsedMeshes = ArrayList<List<RawGltfPrimitive>>(minOf(meshes.size, MeshUploadEncoder.MAX_MODEL_SUBMESHES))
        for ((mIdx, mElem) in meshes.withIndex()) {
            val mObj = mElem.jsonObject
            val mName = mObj["name"]?.jsonPrimitive?.content ?: "Mesh #$mIdx"
            val primitives = mObj["primitives"]?.jsonArray.orEmpty()
            val meshPrims = ArrayList<RawGltfPrimitive>(minOf(primitives.size, MeshUploadEncoder.MAX_MODEL_SUBMESHES))
            for ((pIdx, pElem) in primitives.withIndex()) {
                val pObj = pElem.jsonObject
                val attrs = pObj["attributes"]?.jsonObject ?: continue
                val validated = MeshUploadSourceDecodeGuards.validatePrimitiveBounds(attrs, pObj, accessors, rawBudget) ?: continue
                val positions = readFloats(validated.positionAccessorIndex, 3) ?: continue
                val vertCount = positions.size / 3
                val indices = if (validated.indexAccessorIndex != null) {
                    requireNotNull(readIndices(validated.indexAccessorIndex)) { "glTF index accessor has no valid buffer view" }
                } else {
                    IntArray(vertCount) { it }
                }
                require(indices.all { it in 0 until vertCount }) { "glTF index accessor references a vertex outside its primitive" }
                val normals = MeshUploadSourceDecodeGuards.readMatchingAttribute(
                    "NORMAL",
                    3,
                    attrs,
                    accessors,
                    validated.declaredVertices,
                    bufferViews,
                    buffers,
                )
                val rawUvs = MeshUploadSourceDecodeGuards.readMatchingAttribute(
                    "TEXCOORD_0",
                    2,
                    attrs,
                    accessors,
                    validated.declaredVertices,
                    bufferViews,
                    buffers,
                )
                val uvs = if (rawUvs != null) {
                    // glTF 2.0 uses top-left UV origin; Second Life LLMesh uses bottom-left UV origin.
                    FloatArray(rawUvs.size).also { flipped ->
                        var uvIdx = 0
                        while (uvIdx + 1 < rawUvs.size) {
                            flipped[uvIdx] = rawUvs[uvIdx]
                            flipped[uvIdx + 1] = 1f - rawUvs[uvIdx + 1]
                            uvIdx += 2
                        }
                    }
                } else {
                    FloatArray(vertCount * 2)
                }
                val joints0 = attrs["JOINTS_0"]?.jsonPrimitive?.intOrNull?.let(::readJoints4)
                val weights0 = attrs["WEIGHTS_0"]?.jsonPrimitive?.intOrNull?.let(::readWeights4)
                val matBinding = pObj["material"]?.jsonPrimitive?.intOrNull?.let { parsedMaterials.getOrNull(it) }
                meshPrims += RawGltfPrimitive(
                    name = "$mName #$pIdx",
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                    skinJoints = joints0,
                    skinWeights = weights0,
                    materialKey = matBinding?.materialKey.orEmpty(),
                    diffuseColor = matBinding?.diffuseColor ?: floatArrayOf(1f, 1f, 1f, 1f),
                    textureIndex = matBinding?.textureIndex ?: -1,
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
                budget.recordPrimitiveEmission(prim.positions.size / 3, "glTF", prim.indices.size)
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
                submeshes += MeshUploadEncoder.SubmeshInput(
                    name = prim.name,
                    positions = positions,
                    normals = normals,
                    uvs = prim.uvs.copyOf(),
                    indices = indices,
                    skinJoints = prim.skinJoints?.copyOf(),
                    skinWeights = prim.skinWeights?.copyOf(),
                    materialKey = prim.materialKey,
                    diffuseColor = prim.diffuseColor.copyOf(),
                    textureIndex = prim.textureIndex,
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

        return MeshUploadEncoder.ParsedModel(
            name = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "GltfMesh" },
            submeshes = submeshes,
            skin = resolvedSkin,
        )
    }
}
