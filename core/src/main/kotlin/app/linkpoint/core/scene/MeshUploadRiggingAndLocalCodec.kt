package app.linkpoint.core.scene

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Cohesive rigging, joint-alias normalization, glTF skinning accessor decoding, and
 * skin-weight-preserving LOD decimation helpers extracted from [MeshUploadEncoder] so
 * `MeshUploadEncoder.kt` stays under the 2,000-line ceiling.
 */
internal object MeshUploadRiggingAndLocalCodec {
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

    fun decodeAllLods(
        llMeshBytes: ByteArray,
        maxInflatedBytes: Int = LlMesh.DEFAULT_MAX_INFLATED_BYTES,
        maxTotalDecodedBytes: Long? = null,
    ): Map<String, LlMesh.Decoded> {
        val safeMaxInflatedBytes = maxInflatedBytes.coerceAtLeast(1)
        val safeMaxTotalDecodedBytes = maxTotalDecodedBytes?.coerceAtLeast(1L)
        val out = LinkedHashMap<String, LlMesh.Decoded>(LlMesh.LODS.size)
        var cumulativeDecodedBytes = 0L
        for (lod in LlMesh.LODS) {
            val decoded = LlMesh.decode(
                asset = llMeshBytes,
                preferred = lod,
                maxInflatedBytes = safeMaxInflatedBytes,
            )
            if (safeMaxTotalDecodedBytes != null) {
                val lodBytes = MeshFetcher.estimateDecodedMeshBytes(decoded)
                if (lodBytes > safeMaxTotalDecodedBytes - cumulativeDecodedBytes) {
                    throw LocalMeshBudgetExceededException(
                        maxBytes = safeMaxTotalDecodedBytes,
                        message = "Local mesh decoded LODs exceed resident mesh budget ($safeMaxTotalDecodedBytes bytes)",
                    )
                }
                cumulativeDecodedBytes += lodBytes
            }
            out[lod] = decoded
        }
        return out
    }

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

    fun decimateSubmesh(
        sm: MeshUploadEncoder.SubmeshInput,
        targetRatio: Float,
        gridCells: Int,
    ): MeshUploadEncoder.SubmeshInput {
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
            return MeshUploadEncoder.SubmeshInput(
                name = sm.name,
                positions = sm.positions,
                normals = sm.normals,
                uvs = sm.uvs,
                indices = intArrayOf(sm.indices[0], sm.indices[1], sm.indices[2]),
                skinJoints = sm.skinJoints,
                skinWeights = sm.skinWeights,
                materialKey = sm.materialKey,
                diffuseColor = sm.diffuseColor.copyOf(),
                textureIndex = sm.textureIndex,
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

        return MeshUploadEncoder.SubmeshInput(
            name = sm.name,
            positions = outPos,
            normals = outNorm,
            uvs = outUv,
            indices = finalIndices,
            skinJoints = outSkinJoints,
            skinWeights = outSkinWeights,
            materialKey = sm.materialKey,
            diffuseColor = sm.diffuseColor.copyOf(),
            textureIndex = sm.textureIndex,
        )
    }

    fun readGltfJoints4(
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

    fun readGltfWeights4(
        accessorIdx: Int,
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

    fun parseGltfSkin(
        skinIdx: Int,
        skins: List<JsonElement>,
        nodes: List<JsonElement>,
        readFloats: (Int, Int) -> FloatArray?,
    ): LlMesh.MeshSkin? {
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
        return LlMesh.MeshSkin(
            jointNames = jointNames,
            bindShape = identityMat4(),
            inverseBind = inverseBinds,
            altInverseBind = null,
            pelvisOffset = null,
        )
    }

    private fun identityMat4(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )
}
