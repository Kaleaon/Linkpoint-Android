package app.linkpoint.macrobenchmark

import app.linkpoint.core.llsd.LlsdBinary
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun buildRiggedSphereLodBlock(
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
        // Blend smoothly across the skeleton bones from z=-0.5 to z=+0.5.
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

internal fun u16LeBytes(values: List<Int>): ByteArray {
    val out = ByteArray(values.size * 2)
    values.forEachIndexed { idx, v ->
        out[idx * 2] = (v and 0xFF).toByte()
        out[idx * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
    }
    return out
}
