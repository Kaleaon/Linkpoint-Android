package app.linkpoint.core.sim

import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.PARAMS_LIGHT
import app.linkpoint.core.scene.PARAMS_LIGHT_IMAGE
import app.linkpoint.core.scene.PARAMS_REFLECTION_PROBE
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.renderMaterialPayload
import app.linkpoint.core.terrain.BitWriter
import app.linkpoint.core.terrain.TerrainDecoder
import app.linkpoint.core.tools.MapTiles
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

private const val CUT_STEP = 0.00002f

internal object FlatTerrainEncoder {
    private val quantize = FloatArray(256) { 1f / (1f + 2f * ((it % 16) + (it / 16))) }
    private val cosines = FloatArray(256).also { table ->
        val halfPiOver16 = PI.toFloat() * 0.5f / 16f
        for (u in 0 until 16) for (n in 0 until 16) table[u * 16 + n] = cos((2f * n + 1f) * u * halfPiOver16)
    }
    private const val INV_SQRT2 = 0.7071067811865475f

    fun layer(x: Int, y: Int, heights: FloatArray): ByteArray {
        require(heights.size == 256)
        val min = heights.min()
        val max = heights.max()
        val range = ((max - min) + 1f).toInt()
        val prequant = 10
        val premult = (1f / range) * (1 shl prequant)
        val offset = (1 shl (prequant - 1)).toFloat() + min * premult
        val block = FloatArray(256) { heights[it] * premult - offset }
        val temp = FloatArray(256)
        for (row in 0 until 16) {
            val start = row * 16
            var total = 0f
            for (n in 0 until 16) total += block[start + n]
            temp[start] = INV_SQRT2 * total
            for (u in 1 until 16) {
                total = 0f
                for (n in 0 until 16) total += block[start + n] * cosines[u * 16 + n]
                temp[start + u] = total
            }
        }
        val coefficients = IntArray(256)
        val zigzag = TerrainDecoder.copyMatrix
        for (col in 0 until 16) {
            var total = 0f
            for (n in 0 until 16) total += temp[16 * n + col]
            coefficients[zigzag[col]] = (INV_SQRT2 * total * (2f / 16f) * quantize[col]).toInt()
            for (u in 1 until 16) {
                total = 0f
                for (n in 0 until 16) total += temp[16 * n + col] * cosines[u * 16 + n]
                coefficients[zigzag[16 * u + col]] = (total * (2f / 16f) * quantize[16 * u + col]).toInt()
            }
        }
        var wordBits = 2
        for (v in coefficients) {
            var value = abs(v)
            var bits = 0
            while (value > 0) {
                bits++
                value = value shr 1
            }
            wordBits = maxOf(wordBits, bits + 1)
        }
        val writer = BitWriter()
        writer.bits(264, 16)
        writer.bits(16, 8)
        writer.bits(TerrainDecoder.LAYER_LAND, 8)
        writer.bits((136 and 0xF0) or (wordBits - 2), 8)
        writer.float(min)
        writer.bits(range, 16)
        writer.bits((y and 0x1F) + (x shl 5), 10)
        for (i in coefficients.indices) {
            val value = coefficients[i]
            when {
                value == 0 && (i until coefficients.size).all { coefficients[it] == 0 } -> {
                    writer.bits(2, 2)
                    break
                }

                value == 0 -> writer.bits(0, 1)

                else -> {
                    writer.bits(if (value < 0) 7 else 6, 3)
                    writer.bits(abs(value), wordBits)
                }
            }
        }
        writer.bits(97, 8)
        return writer.toByteArray()
    }
}

internal fun generateLocalGridTerrainMapTilePng(
    sceneObjects: List<LocalScenePrim>,
    terrainHeight: Float,
    waterHeight: Float,
    size: Int = 128,
): ByteArray {
    val heights = FloatArray(256 * 256) { terrainHeight }
    val footprints = sceneObjects.map { obj ->
        Triple(obj.x, obj.y, maxOf(obj.sx, obj.sy) * 1.5f)
    }
    val pixels = MapTiles.renderTerrainTileArgb(
        heights = heights,
        waterHeight = waterHeight,
        size = size,
        objectFootprints = footprints,
    )
    return MapTiles.encodePng(size, size, pixels)
}

internal fun encodeLocalGridPrimitiveUpdate(obj: LocalScenePrim): Outgoing {
    val p = obj.params
    val rot = obj.rotation.toPackedXyz()
    val pathBegin = (p.pathBegin / CUT_STEP).roundToInt().coerceIn(0, 50_000)
    val pathEnd = (50_000 - (p.pathEnd / CUT_STEP).roundToInt()).coerceIn(0, 50_000)
    val pathScaleX = (200 - (p.pathScaleX * 100f).roundToInt()).coerceIn(0, 255)
    val pathScaleY = (200 - (p.pathScaleY * 100f).roundToInt()).coerceIn(0, 255)
    fun s8(v: Float): Int = (v * 100f).roundToInt().coerceIn(-128, 127) and 0xFF
    val revolutions = ((p.revolutions - 1f) / 0.015f).roundToInt().coerceIn(0, 255)
    val profileBegin = (p.profileBegin / CUT_STEP).roundToInt().coerceIn(0, 50_000)
    val profileEnd = (50_000 - (p.profileEnd / CUT_STEP).roundToInt()).coerceIn(0, 50_000)
    val profileHollow = (p.profileHollow / CUT_STEP).roundToInt().coerceIn(0, 50_000)

    val motion = WireWriter()
        .vec3(obj.x, obj.y, obj.z)
        .vec3(0f, 0f, 0f)
        .vec3(0f, 0f, 0f)
        .vec3(rot.x, rot.y, rot.z)
        .vec3(0f, 0f, 0f)
        .toByteArray()

    val teBytes = obj.textures?.serialize() ?: ByteArray(0)
    val taBytes = obj.textureAnim?.let(::encodeTextureAnim) ?: ByteArray(0)
    val extraBytes = encodeExtraParams(obj)
    val textRgba = byteArrayOf(
        ((obj.textColor ushr 16) and 0xFF).toByte(),
        ((obj.textColor ushr 8) and 0xFF).toByte(),
        (obj.textColor and 0xFF).toByte(),
        ((obj.textColor ushr 24) and 0xFF).toByte(),
    )

    val body = WireWriter().u64(0).u16(0).u8(1)
        .u32(obj.localId).u8(0).uuid(obj.fullId).u32(0)
        .u8(obj.pcode and 0xFF).u8(obj.physicalMaterial and PhysicalMaterial.MASK).u8(obj.clickAction and 0xFF)
        .vec3(obj.sx, obj.sy, obj.sz)
        .bin1(motion)
        .u32(obj.parentId).u32(obj.updateFlags)
        .u8(p.pathCurve and 0xFF).u8(p.profileCurve and 0xFF)
        .u16(pathBegin).u16(pathEnd)
        .u8(pathScaleX).u8(pathScaleY)
        .u8(s8(p.shearX)).u8(s8(p.shearY))
        .u8(s8(p.twist)).u8(s8(p.twistBegin))
        .u8(s8(p.radiusOffset))
        .u8(s8(p.taperX)).u8(s8(p.taperY))
        .u8(revolutions).u8(s8(p.skew))
        .u16(profileBegin).u16(profileEnd).u16(profileHollow)
        .bin2(teBytes)
        .bin1(taBytes)
        .bin2(ByteArray(0)).bin2(ByteArray(0))
        .str1(obj.text.orEmpty()).bytes(textRgba).str1("")
        .bin1(ByteArray(0))
        .bin1(extraBytes)
        .uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0)
        .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
    return Outgoing(Msg.ObjectUpdate, body.toByteArray(), false)
}

internal fun encodeTextureAnim(anim: TextureAnimParams): ByteArray = WireWriter()
    .u8(anim.mode and 0xFF)
    .u8(if (anim.face == TextureAnimParams.ALL_SIDES) 0xFF else anim.face and 0xFF)
    .u8(anim.sizeX and 0xFF)
    .u8(anim.sizeY and 0xFF)
    .f32(anim.start)
    .f32(anim.length)
    .f32(anim.rate)
    .toByteArray()

private fun encodeExtraParams(obj: LocalScenePrim): ByteArray {
    val blocks = ArrayList<Pair<Int, ByteArray>>()
    obj.flexible?.let { blocks += FlexibleParams.EXTRA_PARAM_FLEXIBLE to it.encode() }
    obj.light?.let { blocks += PARAMS_LIGHT to it.encode() }
    obj.lightImage?.let { blocks += PARAMS_LIGHT_IMAGE to it.encode() }
    obj.sculpt?.let { sculpt ->
        val payload = WireWriter().uuid(sculpt.assetId).u8(sculpt.type and 0xFF).toByteArray()
        blocks += 0x30 to payload
    }
    if (obj.isAnimesh) {
        blocks += ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH to
            WireWriter().u32(ExtendedMeshFlags.FLAG_ANIMESH).toByteArray()
    }
    if (obj.materialIds.isNotEmpty() && obj.materialIds.size <= 255) {
        blocks += PARAMS_RENDER_MATERIAL to renderMaterialPayload(obj.materialIds)
    }
    obj.reflectionProbe?.let { blocks += PARAMS_REFLECTION_PROBE to it.encode() }
    if (blocks.isEmpty()) return byteArrayOf(0)

    val fitting = ArrayList<Pair<Int, ByteArray>>(blocks.size)
    var byteBudget = 1 // leading u8 count
    for (block in blocks) {
        val needed = 2 + 4 + block.second.size
        if (byteBudget + needed <= 255) {
            fitting += block
            byteBudget += needed
        }
    }
    val writer = WireWriter().u8(fitting.size)
    for ((type, payload) in fitting) {
        writer.u16(type).u32(payload.size.toLong()).bytes(payload)
    }
    return writer.toByteArray()
}
