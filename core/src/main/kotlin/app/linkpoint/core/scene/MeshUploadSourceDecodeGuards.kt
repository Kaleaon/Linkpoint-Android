package app.linkpoint.core.scene

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bounded glTF accessor span validation and primitive attribute decode guards extracted from
 * [MeshUploadEncoder] so source-side vertex/index caps are enforced before buffer allocations.
 */
internal object MeshUploadSourceDecodeGuards {

    data class ValidatedPrimitiveAccessorBounds(
        val positionAccessorIndex: Int,
        val declaredVertices: Int,
        val indexAccessorIndex: Int?,
    )

    fun validateAccessorSpan(
        view: JsonObject,
        bin: ByteArray,
        viewOffset: Int,
        accOffset: Int,
        count: Int,
        stride: Int,
        elementBytes: Int,
    ) {
        val viewLength = view["byteLength"]?.jsonPrimitive?.intOrNull ?: (bin.size - viewOffset)
        require(viewOffset >= 0 && accOffset >= 0 && viewLength >= 0 && stride >= elementBytes) {
            "glTF accessor has invalid offsets, view length or stride"
        }
        val viewEnd = viewOffset.toLong() + viewLength
        val accessorEnd = accOffset.toLong() + (count - 1L) * stride + elementBytes
        require(viewEnd <= bin.size && accessorEnd <= viewLength) {
            "glTF accessor span exceeds its buffer view"
        }
    }

    fun readGltfFloats(
        accessorIdx: Int,
        components: Int,
        accessors: List<JsonElement>,
        bufferViews: List<JsonElement>,
        buffers: List<ByteArray>,
    ): FloatArray? {
        val acc = accessors.getOrNull(accessorIdx)?.jsonObject ?: return null
        val bvIdx = acc["bufferView"]?.jsonPrimitive?.intOrNull ?: return null
        val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: return null
        val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
        val bin = buffers.getOrNull(bufIdx) ?: return null
        val viewOffset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
        val accOffset = acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
        val byteStride = bv["byteStride"]?.jsonPrimitive?.intOrNull ?: (components * 4)
        val count = acc["count"]?.jsonPrimitive?.int ?: return null
        require(count in 1..MeshUploadEncoder.MAX_SUBMESH_VERTICES) {
            "glTF vertex accessor count $count exceeds maximum (${MeshUploadEncoder.MAX_SUBMESH_VERTICES})"
        }
        validateAccessorSpan(bv, bin, viewOffset, accOffset, count, byteStride, components * 4)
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

    fun readGltfIndices(
        accessorIdx: Int,
        accessors: List<JsonElement>,
        bufferViews: List<JsonElement>,
        buffers: List<ByteArray>,
    ): IntArray? {
        val acc = accessors.getOrNull(accessorIdx)?.jsonObject ?: return null
        val bvIdx = acc["bufferView"]?.jsonPrimitive?.intOrNull ?: return null
        val bv = bufferViews.getOrNull(bvIdx)?.jsonObject ?: return null
        val bufIdx = bv["buffer"]?.jsonPrimitive?.intOrNull ?: 0
        val bin = buffers.getOrNull(bufIdx) ?: return null
        val viewOffset = bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
        val accOffset = acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0
        val count = acc["count"]?.jsonPrimitive?.int ?: return null
        val compType = acc["componentType"]?.jsonPrimitive?.int ?: return null
        val elementBytes = when (compType) {
            5121 -> 1
            5123 -> 2
            5125 -> 4
            else -> throw IllegalArgumentException("glTF index accessor has unsupported component type $compType")
        }
        require(count in 1..MeshUploadEncoder.MAX_MODEL_TOTAL_INDICES) {
            "glTF index accessor count $count exceeds maximum (${MeshUploadEncoder.MAX_MODEL_TOTAL_INDICES})"
        }
        validateAccessorSpan(bv, bin, viewOffset, accOffset, count, elementBytes, elementBytes)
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

    fun validatePrimitiveBounds(
        attrs: JsonObject,
        primitiveObj: JsonObject,
        accessors: List<JsonElement>,
        rawBudget: ColladaDomParser.SceneGraphBudget,
    ): ValidatedPrimitiveAccessorBounds? {
        val posIdx = attrs["POSITION"]?.jsonPrimitive?.intOrNull ?: return null
        val posAccessor = accessors.getOrNull(posIdx)?.jsonObject ?: return null
        val declaredVertices = posAccessor["count"]?.jsonPrimitive?.int ?: return null
        require(declaredVertices in 1..MeshUploadEncoder.MAX_SUBMESH_VERTICES) {
            "glTF vertex accessor count $declaredVertices exceeds maximum (${MeshUploadEncoder.MAX_SUBMESH_VERTICES})"
        }
        rawBudget.recordPrimitiveEmission(declaredVertices, "glTF source")
        val idxAccessorIndex = primitiveObj["indices"]?.jsonPrimitive?.intOrNull
        val declaredIndices = if (idxAccessorIndex != null) {
            requireNotNull(accessors.getOrNull(idxAccessorIndex)?.jsonObject?.get("count")?.jsonPrimitive?.intOrNull) {
                "glTF index accessor has no valid count"
            }
        } else {
            declaredVertices
        }
        require(declaredIndices > 0) { "glTF index accessor has no indices" }
        rawBudget.recordIndices(declaredIndices, "glTF source")
        return ValidatedPrimitiveAccessorBounds(
            positionAccessorIndex = posIdx,
            declaredVertices = declaredVertices,
            indexAccessorIndex = idxAccessorIndex,
        )
    }

    fun readMatchingAttribute(
        semantic: String,
        components: Int,
        attrs: JsonObject,
        accessors: List<JsonElement>,
        declaredVertices: Int,
        bufferViews: List<JsonElement>,
        buffers: List<ByteArray>,
    ): FloatArray? {
        val attributeIndex = attrs[semantic]?.jsonPrimitive?.intOrNull ?: return null
        val attributeCount = accessors.getOrNull(attributeIndex)?.jsonObject?.get("count")?.jsonPrimitive?.intOrNull
        require(attributeCount == declaredVertices) { "glTF $semantic accessor count does not match POSITION" }
        return readGltfFloats(attributeIndex, components, accessors, bufferViews, buffers)
    }
}
