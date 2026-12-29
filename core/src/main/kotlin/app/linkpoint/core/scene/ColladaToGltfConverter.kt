package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.encoding.Base64

/**
 * Options controlling how Collada (`.dae`) geometry is normalized during conversion to glTF 2.0.
 */
data class ColladaToGltfOptions(
    /**
     * When true, converts `Z_UP` (Second Life / Blender Collada) or `X_UP` geometry into glTF 2.0's
     * canonical right-handed `Y_UP` coordinate system (`(x, y, z) -> (x, z, -y)` for `Z_UP`).
     */
    val convertToYUp: Boolean = true,
    /** When true, applies the Collada `<asset><unit meter="..."/>` scale factor so coordinates are in meters. */
    val applyUnitScale: Boolean = true,
)

/** Simple PBR material extracted from Collada `<library_effects>` / `<library_materials>`. */
data class ColladaMaterialInfo(
    val id: String,
    val name: String,
    val baseColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
    val metallicFactor: Float = 0f,
    val roughnessFactor: Float = 0.85f,
    val emissiveFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
    val textureIndex: Int = -1,
)

/**
 * Full result of converting a Collada (`.dae`) document into a spec-compliant glTF 2.0 binary (`.glb`)
 * plus inspectable JSON manifest, pre-flight 3D mesh diagnostics, and decoded [MeshUploadEncoder.ParsedModel].
 */
data class ColladaConversionResult(
    val modelName: String,
    val sourceUpAxis: String,
    val unitMeterScale: Float,
    val authoringTool: String,
    val convertedToYUp: Boolean,
    val appliedUnitScale: Boolean,
    val materials: List<ColladaMaterialInfo>,
    val gltfJson: String,
    val glbBytes: ByteArray,
    val parsedModel: MeshUploadEncoder.ParsedModel,
    val diagnostics: MeshAssetDiagnosticReport,
    val conversionMs: Long,
) {
    val submeshCount: Int get() = parsedModel.submeshes.size
    val totalVertices: Int get() = parsedModel.totalVertices
    val totalTriangles: Int get() = parsedModel.totalTriangles
}

/**
 * Pure-Kotlin Collada 1.4/1.5 (`.dae`) to glTF 2.0 Binary (`.glb`) converter.
 *
 * Parses `<asset>`, `<library_materials>`, `<library_effects>`, and `<library_geometries>`
 * (`<triangles>` and `<polylist>`), applies optional axis/unit normalization, packs 4-byte-aligned
 * `POSITION`, `NORMAL`, `TEXCOORD_0`, and index accessors into a valid `.glb` container, and runs
 * [MeshAssetDiagnostics] so callers can surface reversed normals or inverted UVs prior to grid upload.
 */
object ColladaToGltfConverter {

    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val GLB_VERSION = 2
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942 // "BIN\0"

    private const val COMPONENT_UNSIGNED_SHORT = 5123
    private const val COMPONENT_UNSIGNED_INT = 5125
    private const val COMPONENT_FLOAT = 5126

    private const val TARGET_ARRAY_BUFFER = 34962
    private const val TARGET_ELEMENT_ARRAY_BUFFER = 34963

    private const val GLTF_FILTER_LINEAR = 9729
    private const val GLTF_FILTER_LINEAR_MIPMAP_LINEAR = 9987
    private const val GLTF_WRAP_REPEAT = 10497

    /** Maximum byte size for any single image embedded into a generated `.glb` binary chunk. */
    const val MAX_EMBEDDED_IMAGE_BYTES: Int = 16 * 1024 * 1024

    /** Maximum aggregate byte size for all images embedded into a single generated `.glb`. */
    const val MAX_TOTAL_EMBEDDED_IMAGE_BYTES: Int = 48 * 1024 * 1024

    private val ALLOWED_IMAGE_MIME_TYPES: Set<String> = setOf(
        "image/png",
        "image/jpeg",
        "image/webp",
    )

    private val prettyJson = Json { prettyPrint = true }

    private data class PrimitiveWithMaterial(
        val submesh: MeshUploadEncoder.SubmeshInput,
        val materialIndex: Int?,
    )

    /**
     * Converts Collada `.dae` XML bytes into a glTF 2.0 `.glb` container and inspectable metadata.
     * Throws [IllegalArgumentException] when the XML is malformed or contains no triangle geometry.
     *
     * @param imageResolver Optional resolver for safe relative companion `<init_from>` image paths.
     *   Inline `data:` URIs are decoded directly without invoking [imageResolver].
     */
    fun convert(
        daeBytes: ByteArray,
        fileName: String = "mesh.dae",
        options: ColladaToGltfOptions = ColladaToGltfOptions(),
        imageResolver: ((String) -> ByteArray?)? = null,
    ): ColladaConversionResult {
        val startedNs = System.nanoTime()
        require(daeBytes.isNotEmpty()) { "Collada (.dae) payload is empty" }

        val doc = ColladaDomParser.parseDocument(daeBytes, wrapErrors = true)

        // 1. Parse <asset> metadata
        val asset = ColladaDomParser.parseAssetMetadata(doc)
        val upAxis = asset.upAxis
        val unitMeter = asset.unitMeterScale
        val authoringTool = asset.authoringTool

        val scale = if (options.applyUnitScale) unitMeter else 1f
        val rotateZUp = options.convertToYUp && upAxis == "Z_UP"
        val rotateXUp = options.convertToYUp && upAxis == "X_UP"

        // 2. Parse <library_images>, <library_effects>, and <library_materials>
        val materialTable = ColladaDomParser.parseMaterials(doc)
        val materials = materialTable.materials

        // 3. Parse resolved <library_visual_scenes> instances (or raw <library_geometries> fallback)
        val primitives = ColladaDomParser.parseScenePrimitives(doc).map { prim ->
            val posArr = transformVec3Array(
                prim.positions,
                scale = scale,
                rotateZUp = rotateZUp,
                rotateXUp = rotateXUp,
            )
            val normArr = if (prim.normals != null) {
                val rotatedNormals = transformVec3Array(
                    prim.normals,
                    scale = 1f,
                    rotateZUp = rotateZUp,
                    rotateXUp = rotateXUp,
                )
                normalizeVec3Array(rotatedNormals, fallback = Vec3(0f, 1f, 0f))
            } else {
                computeSmoothNormals(posArr, prim.indices, fallback = Vec3(0f, 1f, 0f))
            }
            val matIdx = materialTable.resolveMaterialIndex(prim.materialSymbol)
            val matInfo = matIdx?.let { materials.getOrNull(it) }
            val materialKey = matInfo?.name ?: prim.materialSymbol
            val diffuseColor = matInfo?.baseColorFactor?.copyOf() ?: floatArrayOf(1f, 1f, 1f, 1f)
            val textureIndex = matInfo?.textureIndex ?: -1
            PrimitiveWithMaterial(
                submesh = MeshUploadEncoder.SubmeshInput(
                    name = prim.name,
                    positions = posArr,
                    normals = normArr,
                    uvs = prim.uvs,
                    indices = prim.indices,
                    materialKey = materialKey,
                    diffuseColor = diffuseColor,
                    textureIndex = textureIndex,
                ),
                materialIndex = matIdx,
            )
        }

        require(primitives.isNotEmpty()) { "Collada file contains no triangulated mesh geometry" }

        val modelName = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "ColladaMesh" }
        val (gltfJson, glbBytes) = packGlb(
            modelName = modelName,
            primitives = primitives,
            materials = materials,
            images = materialTable.images,
            imageResolver = imageResolver,
        )
        val parsedModel = MeshUploadEncoder.ParsedModel(modelName, primitives.map { it.submesh })

        // Run pre-flight 3D asset diagnostics (reversed normals, inverted UVs, degenerate geometry).
        val diagFaces = primitives.mapIndexed { idx, p ->
            MeshFace(
                faceIndex = idx,
                positions = p.submesh.positions,
                normals = p.submesh.normals,
                uvs = p.submesh.uvs,
                indices = p.submesh.indices,
            )
        }
        val diagnostics = MeshAssetDiagnostics.analyzeAsset(
            assetId = "local:$fileName",
            name = modelName,
            sourceKind = MeshAssetSourceKind.LLMESH,
            lod = "HIGH",
            faces = diagFaces,
        )

        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
        return ColladaConversionResult(
            modelName = modelName,
            sourceUpAxis = upAxis,
            unitMeterScale = unitMeter,
            authoringTool = authoringTool,
            convertedToYUp = rotateZUp || rotateXUp,
            appliedUnitScale = options.applyUnitScale && unitMeter != 1f,
            materials = materials,
            gltfJson = gltfJson,
            glbBytes = glbBytes,
            parsedModel = parsedModel,
            diagnostics = diagnostics,
            conversionMs = elapsedMs,
        )
    }

    private data class BufferViewDef(val byteOffset: Int, val byteLength: Int, val target: Int?)
    private data class AccessorDef(
        val bufferView: Int,
        val componentType: Int,
        val count: Int,
        val type: String,
        val min: List<Float>? = null,
        val max: List<Float>? = null,
    )
    private data class GltfImageDef(
        val name: String,
        val bufferView: Int? = null,
        val mimeType: String? = null,
        val uri: String? = null,
    )

    private fun packGlb(
        modelName: String,
        primitives: List<PrimitiveWithMaterial>,
        materials: List<ColladaMaterialInfo>,
        images: List<ColladaDomParser.ColladaImageInfo> = emptyList(),
        imageResolver: ((String) -> ByteArray?)? = null,
    ): Pair<String, ByteArray> {
        val binOut = ByteArrayOutputStream()
        val bufferViews = ArrayList<BufferViewDef>()
        val accessors = ArrayList<AccessorDef>()

        fun padBinTo4() {
            val rem = binOut.size() % 4
            if (rem != 0) {
                repeat(4 - rem) { binOut.write(0) }
            }
        }

        fun appendRawBytes(bytes: ByteArray): Int {
            padBinTo4()
            val offset = binOut.size()
            binOut.write(bytes)
            val bvIdx = bufferViews.size
            bufferViews += BufferViewDef(offset, bytes.size, target = null)
            return bvIdx
        }

        fun appendFloats(arr: FloatArray, target: Int): Int {
            padBinTo4()
            val offset = binOut.size()
            val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in arr) bb.putFloat(v)
            binOut.write(bb.array())
            val bvIdx = bufferViews.size
            bufferViews += BufferViewDef(offset, arr.size * 4, target)
            return bvIdx
        }

        fun appendIndices(indices: IntArray, maxVert: Int): Pair<Int, Int> {
            padBinTo4()
            val offset = binOut.size()
            return if (maxVert <= 65535) {
                val bb = ByteBuffer.allocate(indices.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in indices) bb.putShort(i.coerceIn(0, 65535).toShort())
                binOut.write(bb.array())
                val bvIdx = bufferViews.size
                bufferViews += BufferViewDef(offset, indices.size * 2, TARGET_ELEMENT_ARRAY_BUFFER)
                bvIdx to COMPONENT_UNSIGNED_SHORT
            } else {
                val bb = ByteBuffer.allocate(indices.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in indices) bb.putInt(i.coerceAtLeast(0))
                binOut.write(bb.array())
                val bvIdx = bufferViews.size
                bufferViews += BufferViewDef(offset, indices.size * 4, TARGET_ELEMENT_ARRAY_BUFFER)
                bvIdx to COMPONENT_UNSIGNED_INT
            }
        }

        data class GltfPrimRef(
            val posAccessor: Int,
            val normAccessor: Int,
            val uvAccessor: Int,
            val idxAccessor: Int,
            val materialIdx: Int?,
        )

        val primRefs = ArrayList<GltfPrimRef>(primitives.size)
        for (prim in primitives) {
            val sm = prim.submesh
            val vCount = sm.positions.size / 3
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var minZ = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            var maxZ = Float.NEGATIVE_INFINITY
            for (i in 0 until vCount) {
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
            if (!minX.isFinite()) {
                minX = 0f
                minY = 0f
                minZ = 0f
                maxX = 0f
                maxY = 0f
                maxZ = 0f
            }

            val posBv = appendFloats(sm.positions, TARGET_ARRAY_BUFFER)
            val posAcc = accessors.size
            accessors += AccessorDef(
                bufferView = posBv,
                componentType = COMPONENT_FLOAT,
                count = vCount,
                type = "VEC3",
                min = listOf(minX, minY, minZ),
                max = listOf(maxX, maxY, maxZ),
            )

            val normBv = appendFloats(sm.normals, TARGET_ARRAY_BUFFER)
            val normAcc = accessors.size
            accessors += AccessorDef(
                bufferView = normBv,
                componentType = COMPONENT_FLOAT,
                count = vCount,
                type = "VEC3",
            )

            // Flip V from COLLADA bottom-left origin to glTF 2.0 top-left origin.
            val gltfUvs = FloatArray(sm.uvs.size)
            var uvIdx = 0
            while (uvIdx + 1 < sm.uvs.size) {
                gltfUvs[uvIdx] = sm.uvs[uvIdx]
                gltfUvs[uvIdx + 1] = 1f - sm.uvs[uvIdx + 1]
                uvIdx += 2
            }
            val uvBv = appendFloats(gltfUvs, TARGET_ARRAY_BUFFER)
            val uvAcc = accessors.size
            accessors += AccessorDef(
                bufferView = uvBv,
                componentType = COMPONENT_FLOAT,
                count = vCount,
                type = "VEC2",
            )

            val (idxBv, idxCompType) = appendIndices(sm.indices, (vCount - 1).coerceAtLeast(0))
            val idxAcc = accessors.size
            accessors += AccessorDef(
                bufferView = idxBv,
                componentType = idxCompType,
                count = sm.indices.size,
                type = "SCALAR",
            )

            primRefs += GltfPrimRef(posAcc, normAcc, uvAcc, idxAcc, prim.materialIndex)
        }

        val gltfImages = ArrayList<GltfImageDef>()
        val colladaImageToTextureIdx = HashMap<Int, Int>()
        var totalEmbeddedImageBytes = 0
        for ((colladaIdx, imgInfo) in images.withIndex()) {
            val rawInitFrom = imgInfo.initFrom.trim()
            if (rawInitFrom.isEmpty()) continue
            val resolvedDef = if (rawInitFrom.startsWith("data:", ignoreCase = true)) {
                val remainingBudget = (MAX_TOTAL_EMBEDDED_IMAGE_BYTES - totalEmbeddedImageBytes).coerceAtLeast(0)
                val maxAllowed = minOf(MAX_EMBEDDED_IMAGE_BYTES, remainingBudget)
                val decoded = if (maxAllowed > 0) decodeDataUriImage(rawInitFrom, maxAllowed) else null
                if (decoded != null) {
                    val (imgBytes, mimeType) = decoded
                    totalEmbeddedImageBytes += imgBytes.size
                    val bvIdx = appendRawBytes(imgBytes)
                    GltfImageDef(name = imgInfo.name, bufferView = bvIdx, mimeType = mimeType)
                } else {
                    null
                }
            } else {
                val safeRelative = sanitizeRelativeImagePath(rawInitFrom)
                if (safeRelative != null) {
                    val resolvedBytes = try {
                        imageResolver?.invoke(safeRelative)
                    } catch (_: Exception) {
                        null
                    }
                    if (resolvedBytes != null) {
                        val mimeType = if (
                            resolvedBytes.isNotEmpty() &&
                            resolvedBytes.size <= MAX_EMBEDDED_IMAGE_BYTES &&
                            totalEmbeddedImageBytes + resolvedBytes.size <= MAX_TOTAL_EMBEDDED_IMAGE_BYTES
                        ) {
                            detectAllowedImageMimeType(resolvedBytes)
                        } else {
                            null
                        }
                        if (mimeType != null) {
                            totalEmbeddedImageBytes += resolvedBytes.size
                            val bvIdx = appendRawBytes(resolvedBytes)
                            GltfImageDef(name = imgInfo.name, bufferView = bvIdx, mimeType = mimeType)
                        } else {
                            null
                        }
                    } else {
                        GltfImageDef(name = imgInfo.name, uri = safeRelative)
                    }
                } else {
                    null
                }
            }
            if (resolvedDef != null) {
                val gltfImgIdx = gltfImages.size
                gltfImages += resolvedDef
                colladaImageToTextureIdx[colladaIdx] = gltfImgIdx
            }
        }

        padBinTo4()
        val binBytes = binOut.toByteArray()

        val gltfRoot = buildJsonObject {
            putJsonObject("asset") {
                put("version", "2.0")
                put("generator", "Linkpoint Collada-to-glTF Converter")
            }
            put("scene", 0)
            putJsonArray("scenes") {
                addJsonObject {
                    put("name", modelName)
                    putJsonArray("nodes") { add(0) }
                }
            }
            putJsonArray("nodes") {
                addJsonObject {
                    put("name", modelName)
                    put("mesh", 0)
                }
            }
            putJsonArray("meshes") {
                addJsonObject {
                    put("name", modelName)
                    putJsonArray("primitives") {
                        for (pr in primRefs) {
                            addJsonObject {
                                putJsonObject("attributes") {
                                    put("POSITION", pr.posAccessor)
                                    put("NORMAL", pr.normAccessor)
                                    put("TEXCOORD_0", pr.uvAccessor)
                                }
                                put("indices", pr.idxAccessor)
                                put("mode", 4) // TRIANGLES
                                pr.materialIdx?.let { put("material", it) }
                            }
                        }
                    }
                }
            }
            if (materials.isNotEmpty()) {
                putJsonArray("materials") {
                    for (m in materials) {
                        addJsonObject {
                            put("name", m.name)
                            putJsonObject("pbrMetallicRoughness") {
                                putJsonArray("baseColorFactor") {
                                    for (c in m.baseColorFactor) add(JsonPrimitive(c))
                                }
                                val texIdx = colladaImageToTextureIdx[m.textureIndex]
                                if (texIdx != null) {
                                    putJsonObject("baseColorTexture") {
                                        put("index", texIdx)
                                    }
                                }
                                put("metallicFactor", m.metallicFactor)
                                put("roughnessFactor", m.roughnessFactor)
                            }
                            if (m.baseColorFactor.getOrElse(3) { 1f } < 1f) {
                                put("alphaMode", "BLEND")
                            }
                            if (m.emissiveFactor.any { it > 0.001f }) {
                                putJsonArray("emissiveFactor") {
                                    for (c in m.emissiveFactor) add(JsonPrimitive(c))
                                }
                            }
                        }
                    }
                }
            }
            if (gltfImages.isNotEmpty()) {
                putJsonArray("samplers") {
                    addJsonObject {
                        put("magFilter", GLTF_FILTER_LINEAR)
                        put("minFilter", GLTF_FILTER_LINEAR_MIPMAP_LINEAR)
                        put("wrapS", GLTF_WRAP_REPEAT)
                        put("wrapT", GLTF_WRAP_REPEAT)
                    }
                }
                putJsonArray("images") {
                    for (img in gltfImages) {
                        addJsonObject {
                            if (img.name.isNotBlank()) put("name", img.name)
                            if (img.bufferView != null && img.mimeType != null) {
                                put("bufferView", img.bufferView)
                                put("mimeType", img.mimeType)
                            } else if (img.uri != null) {
                                put("uri", img.uri)
                            }
                        }
                    }
                }
                putJsonArray("textures") {
                    for (imgIdx in gltfImages.indices) {
                        addJsonObject {
                            put("sampler", 0)
                            put("source", imgIdx)
                        }
                    }
                }
            }
            putJsonArray("buffers") {
                addJsonObject {
                    put("byteLength", binBytes.size)
                }
            }
            putJsonArray("bufferViews") {
                for (bv in bufferViews) {
                    addJsonObject {
                        put("buffer", 0)
                        put("byteOffset", bv.byteOffset)
                        put("byteLength", bv.byteLength)
                        bv.target?.let { put("target", it) }
                    }
                }
            }
            putJsonArray("accessors") {
                for (acc in accessors) {
                    addJsonObject {
                        put("bufferView", acc.bufferView)
                        put("componentType", acc.componentType)
                        put("count", acc.count)
                        put("type", acc.type)
                        acc.min?.let { mins ->
                            put("min", buildJsonArray { mins.forEach { add(JsonPrimitive(it)) } })
                        }
                        acc.max?.let { maxs ->
                            put("max", buildJsonArray { maxs.forEach { add(JsonPrimitive(it)) } })
                        }
                    }
                }
            }
        }

        val compactJsonBytes = gltfRoot.toString().toByteArray(Charsets.UTF_8)
        val jsonPadding = (4 - (compactJsonBytes.size % 4)) % 4
        val paddedJsonLen = compactJsonBytes.size + jsonPadding
        val totalLen = 12 + 8 + paddedJsonLen + 8 + binBytes.size

        val glb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        glb.putInt(GLB_MAGIC)
        glb.putInt(GLB_VERSION)
        glb.putInt(totalLen)

        // JSON chunk (padded with ASCII space 0x20 per glTF 2.0 spec §4.4.2.2)
        glb.putInt(paddedJsonLen)
        glb.putInt(CHUNK_JSON)
        glb.put(compactJsonBytes)
        repeat(jsonPadding) { glb.put(0x20.toByte()) }

        // BIN chunk (already 4-byte padded with 0x00)
        glb.putInt(binBytes.size)
        glb.putInt(CHUNK_BIN)
        glb.put(binBytes)

        val readableJson = prettyJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), gltfRoot)
        return readableJson to glb.array()
    }

    /**
     * Validate and normalize a COLLADA `<init_from>` relative image path.
     * Rejects path traversal (`..`), absolute paths, drive letters, NUL bytes, and network/scheme URIs.
     */
    internal fun sanitizeRelativeImagePath(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.indexOf('\u0000') >= 0) return null
        if (trimmed.contains("://") || trimmed.startsWith("//") || trimmed.contains(':')) return null
        if (trimmed.startsWith("/") || trimmed.startsWith("\\")) return null

        val decoded = try {
            URLDecoder.decode(trimmed, Charsets.UTF_8.name())
        } catch (_: Exception) {
            return null
        }
        if (decoded.isEmpty() || decoded.indexOf('\u0000') >= 0) return null
        if (decoded.contains("://") || decoded.startsWith("//") || decoded.contains(':')) return null
        if (decoded.startsWith("/") || decoded.startsWith("\\")) return null

        val normalized = decoded.replace('\\', '/')
        val rawNormalized = trimmed.replace('\\', '/')
        val rawSegments = rawNormalized.split('/')
        if (rawSegments.any { it == ".." }) return null

        val cleanSegments = ArrayList<String>()
        for (segment in normalized.split('/')) {
            if (segment.isEmpty() || segment == ".") continue
            if (segment == "..") return null
            cleanSegments += segment
        }
        if (cleanSegments.isEmpty()) return null
        return cleanSegments.joinToString("/")
    }

    /** Detect and validate an allowed image MIME type (`image/png`, `image/jpeg`, `image/webp`) from magic bytes. */
    internal fun detectAllowedImageMimeType(bytes: ByteArray): String? {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp"
        }
        return null
    }

    private fun decodeDataUriImage(uri: String, maxBytes: Int): Pair<ByteArray, String>? {
        if (!uri.startsWith("data:", ignoreCase = true)) return null
        val marker = ";base64,"
        val markerIdx = uri.indexOf(marker, ignoreCase = true)
        if (markerIdx < 0) return null
        val header = uri.substring(5, markerIdx).substringBefore(';').trim().lowercase()
        if (header !in ALLOWED_IMAGE_MIME_TYPES) return null
        val payload = buildString(uri.length - (markerIdx + marker.length)) {
            for (i in (markerIdx + marker.length) until uri.length) {
                val c = uri[i]
                if (!c.isWhitespace()) append(c)
            }
        }
        if (payload.isEmpty()) return null
        if ((payload.length.toLong() * 3L) / 4L > maxBytes.toLong() + 3L) return null
        val decoded = try {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(payload)
        } catch (_: Exception) {
            return null
        }
        if (decoded.isEmpty() || decoded.size > maxBytes) return null
        val detectedMime = detectAllowedImageMimeType(decoded) ?: return null
        return decoded to detectedMime
    }

    private fun transformVec3Array(
        src: FloatArray,
        scale: Float,
        rotateZUp: Boolean,
        rotateXUp: Boolean,
    ): FloatArray {
        val dst = FloatArray(src.size)
        var i = 0
        while (i + 2 < src.size) {
            val x = src[i] * scale
            val y = src[i + 1] * scale
            val z = src[i + 2] * scale
            when {
                rotateZUp -> {
                    // Right-handed Z-up -> Y-up (-90° around X): (x, y, z) -> (x, z, -y)
                    dst[i] = x
                    dst[i + 1] = z
                    dst[i + 2] = -y
                }

                rotateXUp -> {
                    // Right-handed X-up -> Y-up (+90° around Z): (x, y, z) -> (-y, x, z)
                    dst[i] = -y
                    dst[i + 1] = x
                    dst[i + 2] = z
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
}
