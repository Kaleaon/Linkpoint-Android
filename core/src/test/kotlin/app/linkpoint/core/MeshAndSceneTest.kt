package app.linkpoint.core

import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt

/** Minimal binary-LLSD writer for building fixtures. */
private class B {
    val out = ByteArrayOutputStream()
    fun raw(vararg b: Int) = apply { b.forEach { out.write(it) } }
    fun i32(v: Int) = apply { out.write(ByteBuffer.allocate(4).putInt(v).array()) }
    fun key(k: String) = apply {
        raw('k'.code).i32(k.length)
        out.write(k.toByteArray())
    }
    fun int(v: Int) = apply { raw('i'.code).i32(v) }
    fun real(v: Double) = apply {
        raw('r'.code)
        out.write(ByteBuffer.allocate(8).putDouble(v).array())
    }
    fun bin(b: ByteArray) = apply {
        raw('b'.code).i32(b.size)
        out.write(b)
    }
    fun bool(v: Boolean) = raw(if (v) '1'.code else '0'.code)
    fun map(n: Int) = raw('{'.code).i32(n)
    fun endMap() = raw('}'.code)
    fun arr(n: Int) = raw('['.code).i32(n)
    fun endArr() = raw(']'.code)
    fun bytes() = out.toByteArray()
}

private fun u16s(vararg v: Int): ByteArray {
    val o = ByteArrayOutputStream()
    for (x in v) {
        o.write(x and 0xFF)
        o.write(x ushr 8)
    }
    return o.toByteArray()
}

private fun deflate(b: ByteArray): ByteArray {
    val d = Deflater()
    d.setInput(b)
    d.finish()
    val out = ByteArrayOutputStream()
    val buf = ByteArray(1024)
    while (!d.finished()) out.write(buf, 0, d.deflate(buf))
    d.end()
    return out.toByteArray()
}

class MeshAndSceneTest {
    private fun meshAsset(): ByteArray {
        // One submesh: a single triangle spanning the unit cube domain.
        val sub = B().arr(1).map(5)
            .key("Position").bin(u16s(0, 0, 0, 65535, 0, 0, 0, 65535, 0))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535))
            .key("TriangleList").bin(u16s(0, 1, 2))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap().endMap().endArr().bytes()
        val block = deflate(sub)
        val header = B().map(2).key("high_lod").map(2).key("offset").int(0).key("size").int(block.size).endMap()
            .key("physics_mesh").map(2).key("offset").int(0).key("size").int(0).endMap().endMap().bytes()
        return header + block
    }

    @Test fun meshAssetDecodes() {
        val d = LlMesh.decode(meshAsset())
        assertEquals("high_lod", d.lod)
        val f = d.faces.single()
        assertEquals(3, f.vertexCount)
        assertArrayEquals(intArrayOf(0, 1, 2), f.indices)
        assertEquals(-0.5f, f.positions[0], 1e-4f)
        assertEquals(0.5f, f.positions[3], 1e-4f)
        assertEquals(0.5f, f.positions[7], 1e-4f)
        assertEquals(1f, f.normals[2], 1e-3f)
        assertEquals(1f, f.uvs[2], 1e-4f)
    }

    @Test fun truncatedHighLodFallsBackToALowerOne() {
        // As seen in a real archive: the header promises a high LOD that the file does not contain.
        val sub = B().arr(1).map(3)
            .key("Position").bin(u16s(0, 0, 0, 65535, 0, 0, 0, 65535, 0)).key("TriangleList").bin(u16s(0, 1, 2))
            .key("PositionDomain").map(2).key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr().key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap().endMap().endArr().bytes()
        val block = deflate(sub)
        val header = B().map(2).key("high_lod").map(2).key("offset").int(block.size).key("size").int(5000).endMap()
            .key("low_lod").map(2).key("offset").int(0).key("size").int(block.size).endMap().endMap().bytes()
        val d = LlMesh.decode(header + block)
        assertEquals("low_lod", d.lod)
        assertEquals(1, d.faces.size)
        // With nothing usable at all it still fails with a normal exception.
        val none = B().map(1).key("high_lod").map(2).key("offset").int(0).key("size").int(5000).endMap().endMap().bytes()
        assertThrows(IllegalArgumentException::class.java) { LlMesh.decode(none) }
    }

    @Test fun meshWithSentinelHeaderDecodes() {
        val raw = meshAsset()
        val withSentinel = "<? LLSD/Binary ?>\n".toByteArray() + raw
        assertEquals(1, LlMesh.decode(withSentinel).faces.size)
    }

    @Test fun malformedMeshesAreRejectedNotCrashed() {
        assertThrows(IllegalArgumentException::class.java) { LlMesh.decode(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { LlMesh.decode(meshAsset().copyOf(40)) }
        val bad = meshAsset()
        bad[bad.size - 5] = (bad[bad.size - 5] + 1).toByte()
        val _ = runCatching { LlMesh.decode(bad) } // corrupt zlib must throw a normal exception, never hang

        // Truncated notation UUID, out-of-bounds start/binary lengths, and deeply nested containers must fail with IllegalArgumentException.
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse("{'a':u123}".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse(ByteArray(0), start = -1) }
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse(ByteArray(0), start = 1) }
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse("{'a':b(-1)\"\"}".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse("{'a':b(2147483647)\"\"}".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse("{'a':b(10)\"123\"}".toByteArray()) }

        val deepNotation = "{'a':" + "[".repeat(100) + "]".repeat(100) + "}"
        assertThrows(IllegalArgumentException::class.java) { LlsdBinary.parse(deepNotation.toByteArray()) }

        // 6000 nested binary '[' arrays inside a mesh LOD block must throw IllegalArgumentException, not StackOverflowError.
        val deepBlock = B().apply {
            repeat(6000) { arr(1) }
            raw('!'.code)
            repeat(6000) { endArr() }
        }.bytes()
        val deflatedDeep = deflate(deepBlock)
        val deepHeader = B().map(1).key("high_lod").map(2)
            .key("offset").int(0).key("size").int(deflatedDeep.size)
            .endMap().endMap().bytes()
        assertThrows(IllegalArgumentException::class.java) { LlMesh.decode(deepHeader + deflatedDeep) }
    }

    @Test fun outOfRangeTrianglesAreTrimmedAndHighVertexIndicesDecodeWithoutBoxingLoss() {
        // 200 vertices so indices > 127 are exercised on both full-valid and trimmed paths.
        val vertexCount = 200
        val posValues = IntArray(vertexCount * 3) { i -> (i * 131) and 0xFFFF }
        val positions = u16s(*posValues)

        // Mix valid triangles (including indices > 127) with out-of-range triangles (index == vertexCount or 65535).
        val mixedTris = u16s(
            0, 1, 2,
            10, vertexCount, 12,
            130, 150, 199,
            65535, 0, 1,
            198, 197, 196,
        )
        val trimmedSub = B().arr(1).map(2)
            .key("Position").bin(positions)
            .key("TriangleList").bin(mixedTris)
            .endMap().endArr().bytes()
        val trimmedBlock = deflate(trimmedSub)
        val trimmedHeader = B().map(1).key("high_lod").map(2)
            .key("offset").int(0).key("size").int(trimmedBlock.size)
            .endMap().endMap().bytes()

        val trimmed = LlMesh.decode(trimmedHeader + trimmedBlock).faces.single()
        assertEquals(vertexCount, trimmed.vertexCount)
        assertArrayEquals(intArrayOf(0, 1, 2, 130, 150, 199, 198, 197, 196), trimmed.indices)

        // All-valid triangles return exact indices without trimming.
        val validTris = u16s(0, 128, 199, 150, 160, 170)
        val validSub = B().arr(1).map(2)
            .key("Position").bin(positions)
            .key("TriangleList").bin(validTris)
            .endMap().endArr().bytes()
        val validBlock = deflate(validSub)
        val validHeader = B().map(1).key("high_lod").map(2)
            .key("offset").int(0).key("size").int(validBlock.size)
            .endMap().endMap().bytes()

        val valid = LlMesh.decode(validHeader + validBlock).faces.single()
        assertArrayEquals(intArrayOf(0, 128, 199, 150, 160, 170), valid.indices)
    }

    @Test fun emptyAndIncompleteTriangleListsDecodeToEmptyIndices() {
        val positions = u16s(0, 0, 0, 65535, 0, 0, 0, 65535, 0)
        val sub = B().arr(3)
            .map(2)
            .key("Position").bin(positions)
            .key("TriangleList").bin(ByteArray(0))
            .endMap()
            .map(2)
            .key("Position").bin(positions)
            .key("TriangleList").bin(u16s(0, 1)) // fewer than 3 indices
            .endMap()
            .map(2)
            .key("Position").bin(positions)
            .key("TriangleList").bin(u16s(3, 4, 5)) // all out of range
            .endMap()
            .endArr().bytes()
        val block = deflate(sub)
        val header = B().map(1).key("high_lod").map(2)
            .key("offset").int(0).key("size").int(block.size)
            .endMap().endMap().bytes()

        val decoded = LlMesh.decode(header + block)
        assertEquals(3, decoded.faces.size)
        assertEquals(0, decoded.faces[0].indices.size)
        assertEquals(0, decoded.faces[1].indices.size)
        assertEquals(0, decoded.faces[2].indices.size)
    }

    @Test fun corruptZlibHighLodFallsBackCleanlyToLowerLodAndSkin() {
        val corruptHighLod = byteArrayOf(0x78, 0x9C.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00, 0x01, 0x02, 0x03)
        val validSub = B().arr(1).map(2)
            .key("Position").bin(u16s(0, 0, 0, 65535, 0, 0, 0, 65535, 0))
            .key("TriangleList").bin(u16s(0, 1, 2))
            .endMap().endArr().bytes()
        val lowLodBlock = deflate(validSub)
        val identity = listOf(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0,
        )
        val skinBlock = deflate(
            LlsdBinary.encode(
                mapOf(
                    "joint_names" to listOf("mPelvis"),
                    "bind_shape_matrix" to identity,
                    "inverse_bind_matrix" to listOf(identity),
                ),
            ),
        )
        val header = B().map(3)
            .key("high_lod").map(2).key("offset").int(0).key("size").int(corruptHighLod.size).endMap()
            .key("low_lod").map(2).key("offset").int(corruptHighLod.size).key("size").int(lowLodBlock.size).endMap()
            .key("skin").map(2).key("offset").int(corruptHighLod.size + lowLodBlock.size).key("size").int(skinBlock.size).endMap()
            .endMap().bytes()

        val decoded = LlMesh.decode(header + corruptHighLod + lowLodBlock + skinBlock)
        assertEquals("low_lod", decoded.lod)
        assertEquals(1, decoded.faces.size)
        assertArrayEquals(intArrayOf(0, 1, 2), decoded.faces.single().indices)
        assertTrue(decoded.hasSkin)
        assertEquals(listOf("mPelvis"), decoded.skin?.jointNames)
    }

    @Test fun maxInflatedBytesRejectsOversizedMeshBlocksIncludingSmallLimits() {
        val asset = meshAsset()
        // Inflated payload is larger than 32 bytes; limit below 4096 also verifies lower-bound clamping.
        val err = assertThrows(IllegalArgumentException::class.java) {
            LlMesh.decode(asset, maxInflatedBytes = 32)
        }
        assertTrue("Unexpected error message: ${err.message}", err.message?.contains("too large") == true)

        // Non-positive limits are coerced to 1 and still reject oversized blocks cleanly.
        assertThrows(IllegalArgumentException::class.java) {
            LlMesh.decode(asset, maxInflatedBytes = 0)
        }
    }

    @Test fun notationHeaderParses() {
        val text = "{'version':i1,'high_lod':{'offset':i0,'size':i12},'name':'x y','ok':true}"
        val p = LlsdBinary.parse(text.toByteArray())
        val m = p.value as Map<*, *>
        assertEquals(1, m["version"])
        assertEquals("x y", m["name"])
        assertEquals(true, m["ok"])
        assertEquals(12, ((m["high_lod"] as Map<*, *>)["size"]))
        assertEquals(text.length, p.end)
    }

    // ---- object decoding ------------------------------------------------------------------------

    private fun te(color: Int): ByteArray {
        val w = WireWriter()
        w.uuid(UUID(1, 2)) // default texture
        w.u8(0) // end of texture exceptions
        // default colour (stored inverted), then an exception for face 1 only
        w.bytes(byteArrayOf((255 - 255).toByte(), (255 - 0).toByte(), (255 - 0).toByte(), (255 - 255).toByte()))
        w.u8(0x02).bytes(byteArrayOf((255 - 0).toByte(), (255 - 0).toByte(), (255 - color).toByte(), (255 - 255).toByte())).u8(0)
        w.f32(1f).u8(0) // repeat U
        w.f32(1f).u8(0) // repeat V
        w.u16(0).u8(0).u16(0).u8(0).u16(0).u8(0) // offsets, rotation
        w.u8(0).u8(0) // material
        w.u8(0).u8(0) // media
        w.u8(0).u8(0) // glow
        return w.toByteArray()
    }

    @Test fun textureEntryColoursAreUninvertedAndPerFace() {
        val t = TextureEntry.parse(te(200))!!
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), t.face(0).color, 1e-3f)
        assertEquals(200 / 255f, t.face(1).color[2], 1e-3f)
        assertEquals(UUID(1, 2), t.face(3).textureId)
        assertNull(TextureEntry.parse(ByteArray(4)))
    }

    private fun fullUpdate(
        localId: Long,
        x: Float,
        y: Float,
        z: Float,
        parent: Long = 0,
        crc: Long = 0,
        updateFlags: Long = 0,
    ): ByteArray {
        val motion = WireWriter().vec3(x, y, z).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).toByteArray()
        val w = WireWriter().u64(0).u16(0).u8(1)
        w.u32(localId).u8(0).uuid(UUID(7, localId)).u32(crc).u8(PCode.PRIM).u8(0).u8(0).vec3(2f, 3f, 4f).bin1(motion)
        w.u32(parent).u32(updateFlags)
        w.u8(0x10).u8(1).u16(0).u16(0).u8(100).u8(100).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u16(0).u16(0).u16(0)
        w.bin2(te(255)).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
        w.str1("hello").bytes(ByteArray(4)).str1("").bin1(ByteArray(0)).bin1(ByteArray(0))
        w.uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        return w.toByteArray()
    }

    private fun compressedUpdate(
        localId: Long,
        crc: Long,
        updateFlags: Long,
    ): ByteArray {
        val d = WireWriter()
            .uuid(UUID(9, localId))
            .u32(localId)
            .u8(PCode.PRIM)
            .u8(0)
            .u32(crc)
            .u8(0)
            .u8(0)
            .vec3(1f, 1f, 1f)
            .vec3(10f, 20f, 30f)
            .vec3(0f, 0f, 0f)
            .u32(0L)
            .uuid(UUID(0, 0))
            .u8(0) // extra params count
            .u8(0x10).u16(0).u16(0).u8(100).u8(100)
            .u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0)
            .u8(1).u16(0).u16(0).u16(0)
            .u32(0L) // texture entry length
            .toByteArray()
        return WireWriter()
            .u64(0)
            .u16(0)
            .u8(1)
            .u32(updateFlags)
            .bin2(d)
            .toByteArray()
    }

    @Test fun fullObjectUpdateDecodes() {
        val changes = ObjectDecoder.decode(Msg.ObjectUpdate, fullUpdate(42, 10f, 20f, 30f))
        val o = (changes.single() as ObjectChange.Full).obj
        assertEquals(42, o.localId)
        assertEquals(Vec3(10f, 20f, 30f), o.position)
        assertEquals(Vec3(2f, 3f, 4f), o.scale)
        assertEquals("hello", o.text)
        assertEquals(0x10, o.params.pathCurve)
        assertEquals(1, o.params.profileCurve)
        assertEquals(1f, o.params.pathScaleX, 1e-4f)
        assertEquals(1f, o.params.pathEnd, 1e-4f)
        assertNotNull(o.textures)
    }

    @Test fun truncatedUpdateIsDroppedNotThrown() {
        val b = fullUpdate(1, 0f, 0f, 0f)
        assertTrue(ObjectDecoder.decode(Msg.ObjectUpdate, b.copyOf(b.size / 2)).isEmpty())
    }

    @Test fun terseUpdateMovesAnObjectAndUnknownOnesAreRequested() {
        val store = SceneStore()
        store.process(Received(Msg.ObjectUpdate, fullUpdate(5, 1f, 2f, 3f)))
        val targetRot = Quat.aroundZ(1.1f)
        val vel = Vec3(3.5f, -2.25f, 0.5f)
        val acc = Vec3(0.75f, -0.5f, -9.8f)
        val angVel = Vec3(0.1f, -0.2f, 1.5f)
        val plane = app.linkpoint.core.scene.Vec4(0.1f, -0.2f, 0.9746794f, -24.5f)
        val pkt = app.linkpoint.core.mock.ObjectPackets.terse(
            localId = 5L,
            pos = Vec3(77f, 9f, 25f),
            rot = targetRot,
            avatar = true,
            velocity = vel,
            acceleration = acc,
            angularVelocity = angVel,
            collisionPlane = plane,
        )
        assertTrue(store.process(Received(Msg.ImprovedTerseObjectUpdate, pkt)).isEmpty())
        val obj = store.get(5)!!
        assertEquals(77f, obj.position.x, 1e-4f)
        assertEquals(9f, obj.position.y, 1e-4f)
        assertEquals(25f, obj.position.z, 1e-4f)
        assertEquals(targetRot.x, obj.rotation.x, 1e-3f)
        assertEquals(targetRot.y, obj.rotation.y, 1e-3f)
        assertEquals(targetRot.z, obj.rotation.z, 1e-3f)
        assertEquals(targetRot.w, obj.rotation.w, 1e-3f)
        assertEquals(vel.x, obj.velocity.x, 1e-2f)
        assertEquals(vel.y, obj.velocity.y, 1e-2f)
        assertEquals(vel.z, obj.velocity.z, 1e-2f)
        assertEquals(acc.x, obj.acceleration.x, 1e-2f)
        assertEquals(acc.y, obj.acceleration.y, 1e-2f)
        assertEquals(acc.z, obj.acceleration.z, 1e-2f)
        assertEquals(angVel.x, obj.angularVelocity.x, 1e-2f)
        assertEquals(angVel.y, obj.angularVelocity.y, 1e-2f)
        assertEquals(angVel.z, obj.angularVelocity.z, 1e-2f)
        assertEquals(plane, obj.collisionPlane)
        assertEquals(
            listOf(99L),
            store.process(Received(Msg.ImprovedTerseObjectUpdate, app.linkpoint.core.mock.ObjectPackets.terse(99L, Vec3(1f, 9f, 9f)))),
        )
    }

    @Test fun fullUpdateMotionBlocksDecodeAllFourSizes() {
        fun wrapFull(localId: Long, pcode: Int, motion: ByteArray): ByteArray {
            val w = WireWriter().u64(0).u16(0).u8(1)
            w.u32(localId).u8(0).uuid(UUID(8, localId)).u32(0).u8(pcode).u8(0).u8(0).vec3(1f, 1f, 1.9f).bin1(motion)
            w.u32(0).u32(0)
            w.u8(0x10).u8(1).u16(0).u16(0).u8(100).u8(100).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u16(0).u16(0).u16(0)
            w.bin2(ByteArray(0)).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
            w.str1("").bytes(ByteArray(4)).str1("").bin1(ByteArray(0)).bin1(ByteArray(0))
            w.uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
            return w.toByteArray()
        }
        fun u16(v: Float, lo: Float, hi: Float) = kotlin.math.round((v - lo) / (hi - lo) * 65535f).toInt().coerceIn(0, 65535)

        val rot = Quat.aroundZ(0.8f)
        val plane = app.linkpoint.core.scene.Vec4(0f, 0.25f, 0.9682458f, -22f)
        val pos = Vec3(120f, 130f, 25f)
        val vel = Vec3(4f, -1.5f, 0.25f)
        val acc = Vec3(-0.5f, 1.25f, -9.8f)
        val ang = Vec3(0.2f, 0.3f, -1.1f)

        // 76-byte (avatar uncompressed)
        val m76 = WireWriter()
            .f32(plane.x).f32(plane.y).f32(plane.z).f32(plane.w)
            .vec3(pos.x, pos.y, pos.z).vec3(vel.x, vel.y, vel.z).vec3(acc.x, acc.y, acc.z)
            .vec3(rot.x, rot.y, rot.z).vec3(ang.x, ang.y, ang.z).toByteArray()
        assertEquals(76, m76.size)
        val o76 = (ObjectDecoder.decode(Msg.ObjectUpdate, wrapFull(76, PCode.AVATAR, m76)).single() as ObjectChange.Full).obj
        assertEquals(plane, o76.collisionPlane)
        assertEquals(pos, o76.position)
        assertEquals(vel, o76.velocity)
        assertEquals(acc, o76.acceleration)
        assertEquals(rot.z, o76.rotation.z, 1e-5f)
        assertEquals(rot.w, o76.rotation.w, 1e-5f)
        assertEquals(ang, o76.angularVelocity)

        // 60-byte (object uncompressed)
        val m60 = WireWriter()
            .vec3(pos.x, pos.y, pos.z).vec3(vel.x, vel.y, vel.z).vec3(acc.x, acc.y, acc.z)
            .vec3(rot.x, rot.y, rot.z).vec3(ang.x, ang.y, ang.z).toByteArray()
        assertEquals(60, m60.size)
        val o60 = (ObjectDecoder.decode(Msg.ObjectUpdate, wrapFull(60, PCode.PRIM, m60)).single() as ObjectChange.Full).obj
        assertNull(o60.collisionPlane)
        assertEquals(pos, o60.position)
        assertEquals(vel, o60.velocity)
        assertEquals(acc, o60.acceleration)
        assertEquals(rot.z, o60.rotation.z, 1e-5f)
        assertEquals(ang, o60.angularVelocity)

        // 48-byte (avatar u16-quantized)
        val m48 = WireWriter()
            .f32(plane.x).f32(plane.y).f32(plane.z).f32(plane.w)
            .u16(u16(pos.x, -128f, 384f)).u16(u16(pos.y, -128f, 384f)).u16(u16(pos.z, -256f, 768f))
            .u16(u16(vel.x, -256f, 256f)).u16(u16(vel.y, -256f, 256f)).u16(u16(vel.z, -256f, 256f))
            .u16(u16(acc.x, -64f, 64f)).u16(u16(acc.y, -64f, 64f)).u16(u16(acc.z, -64f, 64f))
            .u16(u16(rot.x, -1f, 1f)).u16(u16(rot.y, -1f, 1f)).u16(u16(rot.z, -1f, 1f)).u16(u16(rot.w, -1f, 1f))
            .u16(u16(ang.x, -64f, 64f)).u16(u16(ang.y, -64f, 64f)).u16(u16(ang.z, -64f, 64f)).toByteArray()
        assertEquals(48, m48.size)
        val o48 = (ObjectDecoder.decode(Msg.ObjectUpdate, wrapFull(48, PCode.AVATAR, m48)).single() as ObjectChange.Full).obj
        assertEquals(plane, o48.collisionPlane)
        assertEquals(pos.x, o48.position.x, 0.02f)
        assertEquals(vel.x, o48.velocity.x, 0.02f)
        assertEquals(acc.z, o48.acceleration.z, 0.01f)
        assertEquals(rot.z, o48.rotation.z, 1e-3f)
        assertEquals(ang.z, o48.angularVelocity.z, 0.01f)

        // 32-byte (object u16-quantized)
        val m32 = WireWriter()
            .u16(u16(pos.x, -128f, 384f)).u16(u16(pos.y, -128f, 384f)).u16(u16(pos.z, -256f, 768f))
            .u16(u16(vel.x, -256f, 256f)).u16(u16(vel.y, -256f, 256f)).u16(u16(vel.z, -256f, 256f))
            .u16(u16(acc.x, -64f, 64f)).u16(u16(acc.y, -64f, 64f)).u16(u16(acc.z, -64f, 64f))
            .u16(u16(rot.x, -1f, 1f)).u16(u16(rot.y, -1f, 1f)).u16(u16(rot.z, -1f, 1f)).u16(u16(rot.w, -1f, 1f))
            .u16(u16(ang.x, -64f, 64f)).u16(u16(ang.y, -64f, 64f)).u16(u16(ang.z, -64f, 64f)).toByteArray()
        assertEquals(32, m32.size)
        val o32 = (ObjectDecoder.decode(Msg.ObjectUpdate, wrapFull(32, PCode.PRIM, m32)).single() as ObjectChange.Full).obj
        assertNull(o32.collisionPlane)
        assertEquals(pos.y, o32.position.y, 0.02f)
        assertEquals(vel.y, o32.velocity.y, 0.02f)
        assertEquals(acc.y, o32.acceleration.y, 0.01f)
        assertEquals(rot.w, o32.rotation.w, 1e-3f)
        assertEquals(ang.x, o32.angularVelocity.x, 0.01f)
    }

    @Test fun killAndCachedMessages() {
        val store = SceneStore()
        val _ = store.process(Received(Msg.ObjectUpdate, fullUpdate(5, 1f, 2f, 3f)))
        val cached = WireWriter().u64(0).u16(0).u8(2).u32(5).u32(0).u32(0).u32(6).u32(0).u32(0).toByteArray()
        assertEquals(listOf(6L), store.process(Received(Msg.ObjectUpdateCached, cached))) // 5 is known, 6 is not
        val _ = store.process(Received(Msg.KillObject, WireWriter().u8(1).u32(5).toByteArray()))
        assertNull(store.get(5))
    }

    @Test fun cachedUpdateValidatesCrcAdoptsUpdateFlagsAndDeduplicates() {
        val fullCrc = 0xDEAD_BEEFL
        val fullFlags = 0x8000_0001L
        val compCrc = 0xCAFE_BABEL
        val compFlags = 0x2000_0004L

        val decodedFull = (ObjectDecoder.decode(Msg.ObjectUpdate, fullUpdate(10, 1f, 2f, 3f, crc = fullCrc, updateFlags = fullFlags)).single() as ObjectChange.Full).obj
        assertEquals(fullCrc, decodedFull.crc)
        assertEquals(fullFlags, decodedFull.updateFlags)

        val decodedComp = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, compressedUpdate(20, crc = compCrc, updateFlags = compFlags)).single() as ObjectChange.Full).obj
        assertEquals(compCrc, decodedComp.crc)
        assertEquals(compFlags, decodedComp.updateFlags)

        val cachedPacket = WireWriter()
            .u64(0).u16(0).u8(2)
            .u32(10).u32(fullCrc).u32(fullFlags)
            .u32(20).u32(compCrc).u32(compFlags)
            .toByteArray()
        val decodedCached = ObjectDecoder.decode(Msg.ObjectUpdateCached, cachedPacket).single() as ObjectChange.NeedsFull
        assertEquals(
            listOf(
                CachedObjectRef(localId = 10L, crc = fullCrc, updateFlags = fullFlags),
                CachedObjectRef(localId = 20L, crc = compCrc, updateFlags = compFlags),
            ),
            decodedCached.entries,
        )

        val store = SceneStore()
        assertTrue(store.process(Received(Msg.ObjectUpdate, fullUpdate(10, 1f, 2f, 3f, crc = fullCrc, updateFlags = fullFlags))).isEmpty())
        assertTrue(store.process(Received(Msg.ObjectUpdateCompressed, compressedUpdate(20, crc = compCrc, updateFlags = compFlags))).isEmpty())

        // Matching CRC and UpdateFlags on both full- and compressed-decoded objects: skip refresh.
        assertTrue(store.process(Received(Msg.ObjectUpdateCached, cachedPacket)).isEmpty())

        // Changed CRC on known object 10 triggers refresh.
        val changedCrcPacket = WireWriter()
            .u64(0).u16(0).u8(1)
            .u32(10).u32(fullCrc + 1L).u32(fullFlags)
            .toByteArray()
        assertEquals(listOf(10L), store.process(Received(Msg.ObjectUpdateCached, changedCrcPacket)))

        // Changed UpdateFlags with matching CRC: no refresh -- the probe's
        // flags are the object's current flags and are adopted in place
        // (official probeCache compares CRC only).
        val changedFlagsPacket = WireWriter()
            .u64(0).u16(0).u8(1)
            .u32(20).u32(compCrc).u32(compFlags xor 0x10L)
            .toByteArray()
        assertTrue(store.process(Received(Msg.ObjectUpdateCached, changedFlagsPacket)).isEmpty())
        assertEquals(compFlags xor 0x10L, store.get(20)!!.updateFlags)

        // Duplicate stale/missing IDs in a single packet are deduplicated while preserving order.
        val duplicatePacket = WireWriter()
            .u64(0).u16(0).u8(5)
            .u32(10).u32(fullCrc + 2L).u32(fullFlags)
            .u32(20).u32(compCrc).u32(compFlags) // unchanged -> omitted
            .u32(30).u32(0x1234L).u32(0L) // unknown -> requested
            .u32(10).u32(fullCrc + 3L).u32(fullFlags) // duplicate stale -> deduplicated
            .u32(30).u32(0x1234L).u32(0L) // duplicate unknown -> deduplicated
            .toByteArray()
        assertEquals(listOf(10L, 30L), store.process(Received(Msg.ObjectUpdateCached, duplicatePacket)))
        // The duplicate packet's entry for 20 carried the original flags, adopted back on the CRC hit.
        assertEquals(compFlags, store.get(20)!!.updateFlags)

        // Once the refreshed object update arrives with the new CRC, a matching cached packet is skipped again.
        assertTrue(store.process(Received(Msg.ObjectUpdate, fullUpdate(10, 1f, 2f, 3f, crc = fullCrc + 1L, updateFlags = fullFlags))).isEmpty())
        assertTrue(store.process(Received(Msg.ObjectUpdateCached, changedCrcPacket)).isEmpty())
    }

    @Test fun linksetChildrenComposeWithTheirParent() {
        val store = SceneStore()
        store.process(Received(Msg.ObjectUpdate, fullUpdate(1, 100f, 100f, 20f)))
        store.process(Received(Msg.ObjectUpdate, fullUpdate(2, 1f, 0f, 0f, parent = 1)))
        val (pos, _) = store.worldTransform(store.get(2)!!)!!
        assertEquals(101f, pos.x, 1e-4f)
        store.process(Received(Msg.KillObject, WireWriter().u8(1).u32(1).toByteArray()))
        assertNull(store.get(1))
        assertNull(store.get(2)) // descendant child prim is cleaned up on root kill
        store.process(Received(Msg.ObjectUpdate, fullUpdate(3, 1f, 0f, 0f, parent = 999)))
        assertNull(store.worldTransform(store.get(3)!!)) // orphan: parent unknown
    }

    // ---- particles ---------------------------------------------------------------------------------

    @Test fun particleBlockDecodesFixedPointFields() {
        val w = WireWriter()
        w.u32(0).u32(1).u8(ParticleParams.PATTERN_EXPLODE)
        w.u16(0).u16(0).u8(0).u8(0)
        w.u16(128) // burst rate 0.5
        w.u16(0) // radius
        w.u16(256).u16(512) // speed 1..2
        w.u8(3)
        repeat(3) { w.u16(256 * 128) } // angular velocity 0
        w.u16(256 * 128).u16(256 * 128).u16(256 * 128 - 128) // acceleration (0, 0, -1)
        w.uuid(UUID(3, 4)).uuid(UUID(0, 0))
        w.u32(0x103) // data flags: interp colour + scale + emissive
        w.u16(256 * 2) // part max age 2 s
        w.bytes(byteArrayOf(-1, 0, 0, -1)).bytes(byteArrayOf(0, 0, -1, 0))
        w.u8(32).u8(32).u8(64).u8(64) // scales 1,1,2,2
        val p = ParticleParams.parse(w.toByteArray())!!
        assertEquals(86, w.toByteArray().size)
        assertEquals(0.5f, p.burstRate, 1e-4f)
        assertEquals(1f, p.burstSpeedMin, 1e-4f)
        assertEquals(2f, p.burstSpeedMax, 1e-4f)
        assertEquals(3, p.burstPartCount)
        assertEquals(-1f, p.partAcceleration.z, 1e-4f)
        assertEquals(UUID(3, 4), p.textureId)
        assertTrue(p.interpColor && p.interpScale && p.emissive)
        assertEquals(2f, p.partMaxAge, 1e-4f)
        assertEquals(2f, p.endScaleX, 1e-4f)
        assertNull(ParticleParams.parse(ByteArray(10)))
    }

    @Test fun bomSentinelParticleTextureMasksLikeNil() {
        // A BoM sentinel (IMG_USE_BAKED_*) names no particle texture:
        // masked to the null id on parse, exactly like a wire nil.
        // Blank/invisible stay real.
        fun block(texture: UUID): ByteArray {
            val w = WireWriter()
            w.u32(0).u32(1).u8(ParticleParams.PATTERN_EXPLODE)
            w.u16(0).u16(0).u8(0).u8(0)
            w.u16(128).u16(0).u16(256).u16(512).u8(3)
            repeat(6) { w.u16(256 * 128) }
            w.uuid(texture).uuid(UUID(0, 0))
            w.u32(0).u16(256 * 2)
            w.bytes(byteArrayOf(-1, -1, -1, -1)).bytes(byteArrayOf(-1, -1, -1, -1))
            w.u8(32).u8(32).u8(32).u8(32)
            return w.toByteArray()
        }
        val bomUpper = UUID.fromString("ae2de45c-d252-50b8-5c6e-19f39ce79317")
        assertEquals(UUID(0, 0), ParticleParams.parse(block(bomUpper))!!.textureId)
        val invisible = UUID.fromString("38b86f85-2575-52a9-a531-23108d8da837")
        assertEquals(invisible, ParticleParams.parse(block(invisible))!!.textureId)
    }

    @Test fun emitterBurstsAgesAndDies() {
        val w = WireWriter()
        w.u32(0).u32(0).u8(ParticleParams.PATTERN_EXPLODE).u16(0).u16(0).u8(0).u8(0).u16(128).u16(0).u16(256).u16(512).u8(3)
        repeat(3) { w.u16(256 * 128) }
        repeat(3) { w.u16(256 * 128) }
        w.uuid(UUID(0, 0)).uuid(UUID(0, 0)).u32(0x3).u16(256).bytes(byteArrayOf(-1, -1, -1, -1)).bytes(byteArrayOf(-1, -1, -1, 0)).u8(32).u8(32).u8(32).u8(32)
        val e = ParticleEmitter(ParticleParams.parse(w.toByteArray())!!, seed = 1)
        e.step(0.5f, Vec3(10f, 10f, 10f), Quat.IDENTITY)
        assertEquals(3, e.count)
        val s = e.sprites()
        assertEquals(3, s.size)
        for (i in 1..4) e.step(0.5f, Vec3(10f, 10f, 10f), Quat.IDENTITY)
        assertTrue(e.count <= 400)
        // Particles live 1 s and bursts come every 0.5 s: at steady state about 6 are alive.
        assertTrue("alive=${e.count}", e.count in 3..9)
    }

    private fun coneParticleParams(
        pattern: Int,
        innerAngle: Float,
        outerAngle: Float,
        burstPartCount: Int = 64,
    ): ParticleParams = ParticleParams(
        partFlags = 0L,
        pattern = pattern,
        maxAge = 0f,
        startAge = 0f,
        innerAngle = innerAngle,
        outerAngle = outerAngle,
        burstRate = 0.5f,
        burstRadius = 0f,
        burstSpeedMin = 1f,
        burstSpeedMax = 1f,
        burstPartCount = burstPartCount,
        angularVelocity = Vec3.ZERO,
        partAcceleration = Vec3.ZERO,
        textureId = UUID(0L, 0L),
        targetId = UUID(0L, 0L),
        dataFlags = 0L,
        partMaxAge = 2f,
        startColor = floatArrayOf(1f, 1f, 1f, 1f),
        endColor = floatArrayOf(1f, 1f, 1f, 1f),
        startScaleX = 1f,
        startScaleY = 1f,
        endScaleX = 1f,
        endScaleY = 1f,
    )

    private fun polarAnglesFromZ(sprites: List<ParticleSprite>): List<Float> = sprites.map { s ->
        val len = sqrt(s.x * s.x + s.y * s.y + s.z * s.z)
        assertTrue("expected non-zero displacement, got $len", len > 1e-4f)
        acos((s.z / len).coerceIn(-1f, 1f))
    }

    @Test fun coneEmitterSamplesRadianAnglesForAngleAndAngleConePatterns() {
        for (pattern in listOf(ParticleParams.PATTERN_ANGLE, ParticleParams.PATTERN_ANGLE_CONE)) {
            val emitter = ParticleEmitter(
                coneParticleParams(pattern = pattern, innerAngle = 0.25f, outerAngle = 0.75f),
                seed = 42L,
            )
            emitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
            val sprites = emitter.sprites()
            val angles = polarAnglesFromZ(sprites)
            assertEquals(64, angles.size)
            for (theta in angles) {
                assertTrue("pattern=$pattern theta=$theta outside [0.25, 0.75]", theta in 0.25f - 1e-4f..0.75f + 1e-4f)
            }
            assertTrue("pattern=$pattern expected angle spread", angles.max() - angles.min() > 0.2f)
            if (pattern == ParticleParams.PATTERN_ANGLE) {
                for (s in sprites) {
                    assertEquals("PATTERN_ANGLE must lie in local XZ plane (y == 0)", 0f, s.y, 1e-5f)
                    assertEquals("PATTERN_ANGLE velocity must lie in local XZ plane (vy == 0)", 0f, s.vy, 1e-5f)
                }
                assertTrue("PATTERN_ANGLE should emit on +X side of +Z", sprites.any { it.x > 0.1f })
                assertTrue("PATTERN_ANGLE should emit on -X side of +Z", sprites.any { it.x < -0.1f })
            } else {
                assertTrue("PATTERN_ANGLE_CONE should emit in 3D with non-zero Y spread", sprites.any { it.y > 0.1f } && sprites.any { it.y < -0.1f })
            }
        }
    }

    @Test fun coneEmptyEmitterExcludesInnerOuterBandAndHandlesEdgeCases() {
        val pi = PI.toFloat()

        // 1. Standard band (0.6, 2.2): all polar angles must lie in [0, 0.6] U [2.2, PI], with both caps populated and full 3D azimuth.
        val emitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
                innerAngle = 0.6f,
                outerAngle = 2.2f,
                burstPartCount = 128,
            ),
            seed = 101L,
        )
        emitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val sprites = emitter.sprites()
        val angles = polarAnglesFromZ(sprites)
        assertEquals(128, angles.size)
        for (theta in angles) {
            assertTrue(
                "PATTERN_ANGLE_CONE_EMPTY theta=$theta must be outside (0.6, 2.2)",
                theta <= 0.6f + 1e-4f || theta >= 2.2f - 1e-4f,
            )
        }
        assertTrue("Expected samples in lower cap [0, 0.6]", angles.any { it <= 0.6f + 1e-4f })
        assertTrue("Expected samples in upper cap [2.2, PI]", angles.any { it >= 2.2f - 1e-4f })
        assertTrue("Expected full 3D azimuth spread", sprites.any { it.y > 0.1f } && sprites.any { it.y < -0.1f })

        // 2. Inverted bounds (2.4, 0.5) and out-of-range bounds (> PI) normalize and clamp cleanly.
        val invertedEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
                innerAngle = 2.4f,
                outerAngle = 0.5f,
                burstPartCount = 96,
            ),
            seed = 102L,
        )
        invertedEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val invertedAngles = polarAnglesFromZ(invertedEmitter.sprites())
        assertEquals(96, invertedAngles.size)
        for (theta in invertedAngles) {
            assertTrue(
                "Inverted PATTERN_ANGLE_CONE_EMPTY theta=$theta must be outside (0.5, 2.4)",
                theta <= 0.5f + 1e-4f || theta >= 2.4f - 1e-4f,
            )
        }

        // 3. Single-sided complement: minAngle = 0, maxAngle = 1.0 -> all angles in [1.0, PI].
        val upperOnlyEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
                innerAngle = 0f,
                outerAngle = 1.0f,
                burstPartCount = 64,
            ),
            seed = 103L,
        )
        upperOnlyEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val upperOnlyAngles = polarAnglesFromZ(upperOnlyEmitter.sprites())
        assertEquals(64, upperOnlyAngles.size)
        for (theta in upperOnlyAngles) {
            assertTrue("Expected theta in [1.0, PI], got $theta", theta in 1.0f - 1e-4f..pi + 1e-4f)
        }

        // 4. Single-sided complement with upper bound clamped above PI: minAngle = 0.8, outerAngle = 5.0 -> all angles in [0, 0.8].
        val lowerOnlyEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
                innerAngle = 0.8f,
                outerAngle = 5.0f,
                burstPartCount = 64,
            ),
            seed = 104L,
        )
        lowerOnlyEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val lowerOnlyAngles = polarAnglesFromZ(lowerOnlyEmitter.sprites())
        assertEquals(64, lowerOnlyAngles.size)
        for (theta in lowerOnlyAngles) {
            assertTrue("Expected theta in [0, 0.8], got $theta", theta in -1e-4f..0.8f + 1e-4f)
        }

        // 5. Full-sphere exclusion (minAngle == 0, maxAngle >= PI) produces finite, in-range values without NaN.
        val fullExcludeEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
                innerAngle = 0f,
                outerAngle = 4.0f,
                burstPartCount = 16,
            ),
            seed = 105L,
        )
        fullExcludeEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val fullExcludeSprites = fullExcludeEmitter.sprites()
        assertEquals(16, fullExcludeSprites.size)
        for (s in fullExcludeSprites) {
            assertTrue("Expected finite position", s.x.isFinite() && s.y.isFinite() && s.z.isFinite())
            assertTrue("Expected finite velocity", s.vx.isFinite() && s.vy.isFinite() && s.vz.isFinite())
            assertEquals(0f, s.x, 1e-5f)
            assertEquals(0f, s.y, 1e-5f)
            assertEquals(0f, s.z, 1e-5f)
        }
    }

    @Test fun coneEmitterNormalizesInvertedAngleBounds() {
        val emitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                innerAngle = 0.9f,
                outerAngle = 0.3f,
            ),
            seed = 7L,
        )
        emitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val angles = polarAnglesFromZ(emitter.sprites())
        assertEquals(64, angles.size)
        for (theta in angles) {
            assertTrue("theta=$theta outside [0.3, 0.9]", theta in 0.3f - 1e-4f..0.9f + 1e-4f)
        }
        assertTrue("inverted bounds should not collapse to a single ring", angles.max() - angles.min() > 0.2f)
    }

    @Test fun coneEmitterHandlesEqualBoundsAndClampsAnglesAbovePi() {
        // Equal non-zero bounds emit on a single ring at theta = 0.5 rad.
        val ringEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                innerAngle = 0.5f,
                outerAngle = 0.5f,
                burstPartCount = 32,
            ),
            seed = 11L,
        )
        ringEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val ringAngles = polarAnglesFromZ(ringEmitter.sprites())
        assertEquals(32, ringAngles.size)
        for (theta in ringAngles) {
            assertEquals(0.5f, theta, 1e-4f)
        }

        // Equal zero bounds emit strictly along +Z.
        val axisEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 16,
            ),
            seed = 13L,
        )
        axisEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val axisSprites = axisEmitter.sprites()
        assertEquals(16, axisSprites.size)
        for (s in axisSprites) {
            assertEquals(0f, s.x, 1e-5f)
            assertEquals(0f, s.y, 1e-5f)
            assertEquals(0.5f, s.z, 1e-5f)
        }

        // Angles above PI clamp to PI without wrapping past -Z.
        val pi = PI.toFloat()
        val partialClampEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                innerAngle = 2.5f,
                outerAngle = 5.0f,
            ),
            seed = 17L,
        )
        partialClampEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val partialAngles = polarAnglesFromZ(partialClampEmitter.sprites())
        assertEquals(64, partialAngles.size)
        for (theta in partialAngles) {
            assertTrue("theta=$theta outside [2.5, PI]", theta in 2.5f - 1e-4f..pi + 1e-4f)
        }
        assertTrue("expected spread in [2.5, PI]", partialAngles.max() - partialAngles.min() > 0.2f)

        val fullClampEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                innerAngle = 4.0f,
                outerAngle = 6.0f,
                burstPartCount = 16,
            ),
            seed = 19L,
        )
        fullClampEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val fullClampSprites = fullClampEmitter.sprites()
        assertEquals(16, fullClampSprites.size)
        for (s in fullClampSprites) {
            assertEquals(0f, s.x, 1e-4f)
            assertEquals(0f, s.y, 1e-4f)
            assertEquals(-0.5f, s.z, 1e-4f)
        }
    }

    @Test fun particleParamsEqualsAndHashCodeUseColorArrayContents() {
        val base = ParticleParams(
            partFlags = 0x01L,
            pattern = ParticleParams.PATTERN_EXPLODE,
            maxAge = 0f,
            startAge = 0f,
            innerAngle = 0.1f,
            outerAngle = 0.5f,
            burstRate = 0.25f,
            burstRadius = 0.5f,
            burstSpeedMin = 1f,
            burstSpeedMax = 2f,
            burstPartCount = 4,
            angularVelocity = Vec3(0f, 0f, 1f),
            partAcceleration = Vec3(0f, 0f, -1f),
            textureId = UUID(1L, 2L),
            targetId = UUID(0L, 0L),
            dataFlags = 0x103L,
            partMaxAge = 2f,
            startColor = floatArrayOf(1f, 0.5f, 0.25f, 1f),
            endColor = floatArrayOf(0f, 0.25f, 1f, 0f),
            startScaleX = 0.5f,
            startScaleY = 0.5f,
            endScaleX = 1f,
            endScaleY = 1f,
            startGlow = 0.2f,
            endGlow = 0.8f,
        )
        val sameContents = base.copy(
            startColor = floatArrayOf(1f, 0.5f, 0.25f, 1f),
            endColor = floatArrayOf(0f, 0.25f, 1f, 0f),
        )
        val diffStartColor = base.copy(startColor = floatArrayOf(0f, 0.5f, 0.25f, 1f))
        val diffEndColor = base.copy(endColor = floatArrayOf(0f, 0.25f, 0.5f, 0f))

        assertEquals(base, sameContents)
        assertEquals(base.hashCode(), sameContents.hashCode())
        assertFalse(base == diffStartColor)
        assertFalse(base.hashCode() == diffStartColor.hashCode())
        assertFalse(base == diffEndColor)
        assertFalse(base.hashCode() == diffEndColor.hashCode())
    }

    @Test fun particleEmitterSpritesPropagateGlowEmissiveFollowVelocityAndVelocity() {
        val params = ParticleParams(
            partFlags = 0L,
            pattern = ParticleParams.PATTERN_DROP,
            maxAge = 0f,
            startAge = 0f,
            innerAngle = 0f,
            outerAngle = 0f,
            burstRate = 0.5f,
            burstRadius = 0f,
            burstSpeedMin = 0f,
            burstSpeedMax = 0f,
            burstPartCount = 1,
            angularVelocity = Vec3.ZERO,
            partAcceleration = Vec3(2f, -4f, 6f),
            textureId = UUID(0L, 0L),
            targetId = UUID(0L, 0L),
            // interpColor (0x001) + followVelocity (0x020) + emissive (0x100)
            dataFlags = 0x121L,
            partMaxAge = 2f,
            startColor = floatArrayOf(1f, 0.5f, 0f, 1f),
            endColor = floatArrayOf(0f, 0.5f, 1f, 0f),
            startScaleX = 1f,
            startScaleY = 1f,
            endScaleX = 1f,
            endScaleY = 1f,
            startGlow = 0.2f,
            endGlow = 0.8f,
        )
        assertTrue(params.interpColor)
        assertTrue(params.followVelocity)
        assertTrue(params.emissive)

        val emitter = ParticleEmitter(params, seed = 42L)
        emitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val sprites = emitter.sprites()
        assertEquals(1, sprites.size)
        val s = sprites.single()
        // At t = 0.5 / 2.0 = 0.25, glow = 0.2 + (0.8 - 0.2) * 0.25 = 0.35
        assertEquals(0.35f, s.glow, 1e-5f)
        assertTrue(s.emissive)
        assertTrue(s.followVelocity)
        // Velocity = acc * dt = (2, -4, 6) * 0.5 = (1, -2, 3)
        assertEquals(1f, s.vx, 1e-5f)
        assertEquals(-2f, s.vy, 1e-5f)
        assertEquals(3f, s.vz, 1e-5f)

        // Without interpColor, color/alpha stay at startColor while glow still interpolates independently,
        // and flags reflect dataFlags = 0.
        val noInterpColorParams = params.copy(dataFlags = 0L)
        assertFalse(noInterpColorParams.interpColor)
        assertFalse(noInterpColorParams.followVelocity)
        assertFalse(noInterpColorParams.emissive)
        val noInterpColorEmitter = ParticleEmitter(noInterpColorParams, seed = 42L)
        noInterpColorEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        val noInterpColorSprite = noInterpColorEmitter.sprites().single()
        assertEquals(0.35f, noInterpColorSprite.glow, 1e-5f)
        assertEquals(1f, noInterpColorSprite.r, 1e-5f)
        assertEquals(0.5f, noInterpColorSprite.g, 1e-5f)
        assertEquals(0f, noInterpColorSprite.b, 1e-5f)
        assertEquals(1f, noInterpColorSprite.a, 1e-5f)
        assertFalse(noInterpColorSprite.emissive)
        assertFalse(noInterpColorSprite.followVelocity)

        // When startGlow == endGlow, glow stays constant across particle lifetime.
        val constantGlowParams = noInterpColorParams.copy(startGlow = 0.4f, endGlow = 0.4f)
        val constantGlowEmitter = ParticleEmitter(constantGlowParams, seed = 42L)
        constantGlowEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(0.4f, constantGlowEmitter.sprites().single().glow, 1e-5f)
    }

    @Test fun particleSpriteBufferDecodesPackedFloatStrideAndRoundTripsFlagsWithBoundsChecks() {
        val buf = ParticleSpriteBuffer(initialCapacity = 2)
        assertTrue(buf.isEmpty)
        assertEquals(13, ParticleSpriteBuffer.FLOAT_STRIDE)

        // Verify all four bit-packed flag combinations round-trip cleanly and ignore upper bits.
        for (emissive in listOf(false, true)) {
            for (followVelocity in listOf(false, true)) {
                val packed = ParticleSpriteBuffer.packFlags(emissive = emissive, followVelocity = followVelocity)
                assertEquals(emissive, ParticleSpriteBuffer.isEmissiveFlag(packed))
                assertEquals(followVelocity, ParticleSpriteBuffer.isFollowVelocityFlag(packed))
            }
        }

        // Insert 4 sprites (forces geometric growth beyond initialCapacity = 2).
        val combinations = listOf(
            false to false,
            true to false,
            false to true,
            true to true,
        )
        for ((idx, combo) in combinations.withIndex()) {
            val base = (idx + 1).toFloat()
            buf.add(
                x = base * 1f,
                y = base * 2f,
                z = base * 3f,
                r = base * 0.1f,
                g = base * 0.15f,
                b = base * 0.2f,
                a = base * 0.25f,
                sizeX = base * 0.5f,
                sizeY = base * 0.75f,
                glow = base * 0.2f,
                emissive = combo.first,
                followVelocity = combo.second,
                vx = base * -1f,
                vy = base * -2f,
                vz = base * -3f,
            )
        }
        assertEquals(4, buf.size)
        assertTrue(buf.capacity >= 4)

        for ((idx, combo) in combinations.withIndex()) {
            val base = (idx + 1).toFloat()
            assertEquals(base * 1f, buf.x(idx), 1e-6f)
            assertEquals(base * 2f, buf.y(idx), 1e-6f)
            assertEquals(base * 3f, buf.z(idx), 1e-6f)
            assertEquals(base * 0.1f, buf.r(idx), 1e-6f)
            assertEquals(base * 0.15f, buf.g(idx), 1e-6f)
            assertEquals(base * 0.2f, buf.b(idx), 1e-6f)
            assertEquals(base * 0.25f, buf.a(idx), 1e-6f)
            assertEquals(base * 0.5f, buf.sizeX(idx), 1e-6f)
            assertEquals(base * 0.75f, buf.sizeY(idx), 1e-6f)
            assertEquals(base * 0.2f, buf.glow(idx), 1e-6f)
            assertEquals(combo.first, buf.isEmissive(idx))
            assertEquals(combo.second, buf.isFollowVelocity(idx))
            assertEquals(base * -1f, buf.vx(idx), 1e-6f)
            assertEquals(base * -2f, buf.vy(idx), 1e-6f)
            assertEquals(base * -3f, buf.vz(idx), 1e-6f)

            val sprite = buf.toSprite(idx)
            assertEquals(buf.x(idx), sprite.x, 1e-6f)
            assertEquals(buf.glow(idx), sprite.glow, 1e-6f)
            assertEquals(combo.first, sprite.emissive)
            assertEquals(combo.second, sprite.followVelocity)
        }

        // Bounds checks prevent out-of-range reads.
        var threwNegative = false
        try {
            val _ = buf.x(-1)
        } catch (_: IndexOutOfBoundsException) {
            threwNegative = true
        }
        assertTrue("Expected IndexOutOfBoundsException for index -1", threwNegative)

        var threwPastEnd = false
        try {
            val _ = buf.flags(4)
        } catch (_: IndexOutOfBoundsException) {
            threwPastEnd = true
        }
        assertTrue("Expected IndexOutOfBoundsException for index == size", threwPastEnd)

        // clear() resets size while retaining backing capacity.
        val prevCapacity = buf.capacity
        buf.clear()
        assertEquals(0, buf.size)
        assertEquals(prevCapacity, buf.capacity)
    }

    @Test fun particleBatchSetReusesPooledBuffersAndEmitterPackSpritesTruncatesToRemaining() {
        val texA = UUID(1L, 10L)
        val texB = UUID(2L, 20L)
        val addBlend = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        val batchSet = ParticleBatchSet(initialBatchCapacity = 2)
        val bufA = batchSet.getOrCreate(texA, blendMode = ParticleParams.DEFAULT_BLEND_MODE, expectedAdditionalSprites = 8)
        val bufB = batchSet.getOrCreate(texB, blendMode = addBlend, expectedAdditionalSprites = 8)
        assertEquals(2, batchSet.batchCount)
        assertTrue(batchSet.contains(texA, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(batchSet.contains(texB, addBlend))
        assertFalse(batchSet.contains(texA, addBlend))
        assertEquals(ParticleParams.DEFAULT_BLEND_MODE, batchSet.blendModeAt(0))
        assertEquals(addBlend, batchSet.blendModeAt(1))

        val emitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                innerAngle = 0.1f,
                outerAngle = 0.5f,
                burstPartCount = 20,
            ),
            seed = 99L,
        )
        emitter.step(0.5f, Vec3(1f, 2f, 3f), Quat.IDENTITY)
        assertEquals(20, emitter.count)

        val written = emitter.packSprites(bufA, maxCount = 7)
        assertEquals(7, written)
        assertEquals(7, bufA.size)
        assertEquals(7, batchSet.totalSprites)
        assertTrue(batchSet.hasAnySprites())

        val legacySprites = emitter.sprites()
        assertEquals(20, legacySprites.size)
        for (i in 0 until 7) {
            assertEquals(legacySprites[i].x, bufA.x(i), 1e-6f)
            assertEquals(legacySprites[i].y, bufA.y(i), 1e-6f)
            assertEquals(legacySprites[i].z, bufA.z(i), 1e-6f)
            assertEquals(legacySprites[i].vx, bufA.vx(i), 1e-6f)
            assertEquals(legacySprites[i].vy, bufA.vy(i), 1e-6f)
            assertEquals(legacySprites[i].vz, bufA.vz(i), 1e-6f)
        }

        // Clearing and re-acquiring reuses the exact same pooled ParticleSpriteBuffer instances.
        batchSet.clear()
        assertEquals(0, batchSet.batchCount)
        assertEquals(0, batchSet.totalSprites)
        assertFalse(batchSet.hasAnySprites())
        val reusedA = batchSet.getOrCreate(texA, blendMode = ParticleParams.DEFAULT_BLEND_MODE)
        val reusedB = batchSet.getOrCreate(texB, blendMode = addBlend)
        assertTrue("Expected pooled buffer instance reuse for slot 0", reusedA === bufA)
        assertTrue("Expected pooled buffer instance reuse for slot 1", reusedB === bufB)
    }

    private fun buildRawParticleBlock(
        extended: Boolean,
        dataFlags: Long,
        startGlowByte: Int? = null,
        endGlowByte: Int? = null,
        blendSrcByte: Int? = null,
        blendDstByte: Int? = null,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun u8(v: Int) = out.write(v and 0xFF)
        fun u16(v: Int) {
            u8(v)
            u8(v ushr 8)
        }
        fun u32(v: Long) {
            u16((v and 0xFFFFL).toInt())
            u16(((v ushr 16) and 0xFFFFL).toInt())
        }
        if (extended) u32(ParticleParams.SYS_SIZE.toLong())
        u32(0L) // crc
        u32(0L) // partFlags
        u8(ParticleParams.PATTERN_DROP) // pattern
        u16(0) // maxAge
        u16(0) // startAge
        u8(0) // innerAngle
        u8(0) // outerAngle
        u16(64) // burstRate (0.25)
        u16(0) // burstRadius
        u16(0) // speedMin
        u16(0) // speedMax
        u8(1) // burstPartCount
        repeat(6) { u16(128 shl 7) } // angularVelocity + partAcceleration = 0
        repeat(32) { u8(0) } // textureId + targetId
        if (extended) {
            val partDataLen = 18 +
                (if (startGlowByte != null && endGlowByte != null) 2 else 0) +
                (if (blendSrcByte != null && blendDstByte != null) 2 else 0)
            u32(partDataLen.toLong())
        }
        u32(dataFlags)
        u16(256 * 2) // partMaxAge = 2.0
        repeat(4) { u8(255) } // startColor
        repeat(4) { u8(128) } // endColor
        repeat(4) { u8(16) } // scales = 0.5
        if (extended && startGlowByte != null && endGlowByte != null) {
            u8(startGlowByte)
            u8(endGlowByte)
        }
        if (extended && blendSrcByte != null && blendDstByte != null) {
            u8(blendSrcByte)
            u8(blendDstByte)
        }
        return out.toByteArray()
    }

    @Test fun particleParamsParseDecodesLegacyAndExtendedFlagsAndBlendBytes() {
        val allPartFlags = ParticleParams.FLAG_INTERP_COLOR or
            ParticleParams.FLAG_WIND or
            ParticleParams.FLAG_FOLLOW_SRC or
            ParticleParams.FLAG_TARGET_POS or
            ParticleParams.FLAG_TARGET_LINEAR or
            ParticleParams.FLAG_RIBBON

        val legacyBytes = buildRawParticleBlock(extended = false, dataFlags = allPartFlags)
        assertEquals(ParticleParams.LEGACY_SIZE, legacyBytes.size)
        val legacy = ParticleParams.parse(legacyBytes)
        assertNotNull(legacy)
        assertTrue(legacy!!.wind)
        assertTrue(legacy.followSrc)
        assertTrue(legacy.targetPos)
        assertTrue(legacy.targetLinear)
        assertTrue(legacy.ribbon)
        assertEquals(ParticleParams.BF_SOURCE_ALPHA, legacy.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA, legacy.blendFuncDest)
        assertEquals(ParticleParams.DEFAULT_BLEND_MODE, legacy.blendMode)

        val extended98 = buildRawParticleBlock(
            extended = true,
            dataFlags = allPartFlags or ParticleParams.FLAG_GLOW_EXT or ParticleParams.FLAG_BLEND_EXT,
            startGlowByte = 51,
            endGlowByte = 204,
            blendSrcByte = ParticleParams.BF_ONE,
            blendDstByte = ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
        )
        assertEquals(ParticleParams.MAX_SIZE, extended98.size)
        val parsed98 = ParticleParams.parse(extended98)
        assertNotNull(parsed98)
        assertTrue(parsed98!!.wind)
        assertTrue(parsed98.followSrc)
        assertTrue(parsed98.targetPos)
        assertTrue(parsed98.targetLinear)
        assertTrue(parsed98.ribbon)
        assertEquals(51f / 255f, parsed98.startGlow, 1e-4f)
        assertEquals(204f / 255f, parsed98.endGlow, 1e-4f)
        assertEquals(ParticleParams.BF_ONE, parsed98.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE_MINUS_SOURCE_COLOR, parsed98.blendFuncDest)
        assertEquals(
            ParticleParams.packBlendMode(ParticleParams.BF_ONE, ParticleParams.BF_ONE_MINUS_SOURCE_COLOR),
            parsed98.blendMode,
        )

        // Blend-only 96-byte extended block without glow extension, plus invalid factor fallback.
        val blendOnly96 = buildRawParticleBlock(
            extended = true,
            dataFlags = ParticleParams.FLAG_BLEND_EXT,
            blendSrcByte = ParticleParams.BF_DEST_COLOR,
            blendDstByte = 6, // invalid LSL factor -> falls back to BF_ONE_MINUS_SOURCE_ALPHA
        )
        assertEquals(96, blendOnly96.size)
        val parsed96 = ParticleParams.parse(blendOnly96)
        assertNotNull(parsed96)
        assertEquals(0f, parsed96!!.startGlow, 1e-6f)
        assertEquals(ParticleParams.BF_DEST_COLOR, parsed96.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA, parsed96.blendFuncDest)
    }

    @Test fun particleEmitterSupportsFollowSrcAngularVelocityWindTargetPosTargetLinearAndRibbonOrder() {
        // 1. FOLLOW_SRC shifts live particles by the emitter origin delta.
        val followEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_DROP,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = ParticleParams.FLAG_FOLLOW_SRC,
                burstRate = 1f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                partMaxAge = 5f,
            ),
            seed = 1L,
        )
        followEmitter.step(1f, Vec3(10f, 20f, 30f), Quat.IDENTITY)
        assertEquals(1, followEmitter.count)
        followEmitter.step(0.1f, Vec3(15f, 22f, 29f), Quat.IDENTITY)
        val moved = followEmitter.sprites().first()
        assertEquals(15f, moved.x, 1e-4f)
        assertEquals(22f, moved.y, 1e-4f)
        assertEquals(29f, moved.z, 1e-4f)

        // 1b. FOLLOW_SRC ignores non-zero burstRadius at spawn while keeping velocity and origin tracking.
        val followBurstEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = ParticleParams.FLAG_FOLLOW_SRC,
                burstRadius = 5f,
                burstRate = 0.5f,
                burstSpeedMin = 4f,
                burstSpeedMax = 4f,
                partMaxAge = 5f,
            ),
            seed = 11L,
        )
        followBurstEmitter.step(0.5f, Vec3(10f, 20f, 30f), Quat.IDENTITY)
        assertEquals(1, followBurstEmitter.count)
        val followSpawned = followBurstEmitter.sprites().first()
        // Direction is +Z, speed is 4 m/s, burstRadius=5m must be ignored so z = 30 + 4 * 0.5 = 32 (not 37).
        assertEquals(10f, followSpawned.x, 1e-4f)
        assertEquals(20f, followSpawned.y, 1e-4f)
        assertEquals(32f, followSpawned.z, 1e-4f)
        assertEquals(0f, followSpawned.vx, 1e-4f)
        assertEquals(0f, followSpawned.vy, 1e-4f)
        assertEquals(4f, followSpawned.vz, 1e-4f)
        // Subsequent origin delta (+5, +2, -1) still translates the live particle plus 0.1s velocity (+0.4 on Z).
        followBurstEmitter.step(0.1f, Vec3(15f, 22f, 29f), Quat.IDENTITY)
        val followTracked = followBurstEmitter.sprites().first()
        assertEquals(15f, followTracked.x, 1e-4f)
        assertEquals(22f, followTracked.y, 1e-4f)
        assertEquals(31.4f, followTracked.z, 1e-4f)

        // Control: without FOLLOW_SRC, burstRadius still offsets spawn position along +Z (30 + 5 + 4 * 0.5 = 37).
        val nonFollowBurstEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = 0L,
                burstRadius = 5f,
                burstRate = 0.5f,
                burstSpeedMin = 4f,
                burstSpeedMax = 4f,
                partMaxAge = 5f,
            ),
            seed = 11L,
        )
        nonFollowBurstEmitter.step(0.5f, Vec3(10f, 20f, 30f), Quat.IDENTITY)
        val nonFollowSpawned = nonFollowBurstEmitter.sprites().first()
        assertEquals(10f, nonFollowSpawned.x, 1e-4f)
        assertEquals(20f, nonFollowSpawned.y, 1e-4f)
        assertEquals(37f, nonFollowSpawned.z, 1e-4f)

        // 2. angularVelocity rotates emission direction over time.
        val spinEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_ANGLE,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                angularVelocity = Vec3(kotlin.math.PI.toFloat() * 0.5f, 0f, 0f), // 90 deg/s around +X
                burstRate = 1f,
                burstSpeedMin = 4f,
                burstSpeedMax = 4f,
                partMaxAge = 5f,
            ),
            seed = 2L,
        )
        // After dt = 1.0s, +Z rotates 90 deg around +X toward -Y.
        spinEmitter.step(1f, Vec3.ZERO, Quat.IDENTITY)
        val spun = spinEmitter.sprites().first()
        assertEquals(0f, spun.vx, 1e-3f)
        assertTrue("Expected angularVelocity to rotate +Z toward -Y, got vy=${spun.vy}", spun.vy < -3.5f)
        assertEquals(0f, spun.vz, 1e-3f)

        // 3. WIND accelerates particles toward region wind vector.
        val windEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_DROP,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = ParticleParams.FLAG_WIND,
                burstRate = 0.5f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                partMaxAge = 5f,
            ),
            seed = 3L,
        )
        windEmitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY, wind = Vec3(8f, 0f, 0f))
        val windSprite = windEmitter.sprites().first()
        assertTrue("Expected WIND particle to accelerate along +X, got vx=${windSprite.vx}", windSprite.vx > 3.5f)

        // 4. TARGET_POS steers emitted particles toward the resolved target position.
        val target = Vec3(10f, 0f, 0f)
        val steeredEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_DROP,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = ParticleParams.FLAG_TARGET_POS,
                burstRate = 0.25f,
                maxAge = 0.3f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                partMaxAge = 1f,
            ),
            seed = 4L,
        )
        steeredEmitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY, targetPos = target)
        steeredEmitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY, targetPos = target)
        steeredEmitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY, targetPos = target)
        steeredEmitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY, targetPos = target)
        val steered = steeredEmitter.sprites().first()
        assertTrue("Expected TARGET_POS particle to steer close to target x=10, got x=${steered.x}", steered.x > 8.5f)

        // 5. TARGET_LINEAR interpolates particle position linearly from origin to target.
        val linearEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_DROP,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = ParticleParams.FLAG_TARGET_LINEAR,
                burstRate = 1f,
                maxAge = 1.1f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                partMaxAge = 2f,
            ),
            seed = 5L,
        )
        linearEmitter.step(1f, Vec3(0f, 0f, 0f), Quat.IDENTITY, targetPos = Vec3(20f, 4f, 0f))
        val linearMid = linearEmitter.sprites().first()
        assertEquals(10f, linearMid.x, 1e-3f)
        assertEquals(2f, linearMid.y, 1e-3f)

        // 6. RIBBON preserves chronological order across expiry and sets FLAG_RIBBON_START on index 0 only.
        val ribbonEmitter = ParticleEmitter(
            coneParticleParams(
                pattern = ParticleParams.PATTERN_DROP,
                innerAngle = 0f,
                outerAngle = 0f,
                burstPartCount = 1,
            ).copy(
                dataFlags = ParticleParams.FLAG_RIBBON,
                burstRate = 0.25f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                partMaxAge = 1.05f,
            ),
            seed = 6L,
        )
        for (stepIdx in 1..6) {
            ribbonEmitter.step(0.25f, Vec3(stepIdx.toFloat(), 0f, 0f), Quat.IDENTITY)
        }
        val ribbonBuf = ParticleSpriteBuffer(16)
        val packed = ribbonEmitter.packSprites(ribbonBuf)
        assertEquals(4, packed)
        assertTrue(ribbonBuf.isRibbon(0))
        assertTrue(ribbonBuf.isRibbonStart(0))
        for (i in 1 until packed) {
            assertTrue(ribbonBuf.isRibbon(i))
            assertFalse("Only index 0 should have FLAG_RIBBON_START", ribbonBuf.isRibbonStart(i))
            assertTrue(
                "Ribbon particles must stay strictly in chronological order (x[${i - 1}]=${ribbonBuf.x(i - 1)} < x[$i]=${ribbonBuf.x(i)})",
                ribbonBuf.x(i - 1) < ribbonBuf.x(i),
            )
        }
    }

    @Test fun startAgeActsAsElapsedAgeForInfiniteAndFiniteEmitters() {
        val base = coneParticleParams(
            pattern = ParticleParams.PATTERN_DROP,
            innerAngle = 0f,
            outerAngle = 0f,
            burstPartCount = 2,
        ).copy(
            burstRate = 0.25f,
            burstSpeedMin = 0f,
            burstSpeedMax = 0f,
            partMaxAge = 5f,
        )

        // 1. Infinite emitter (maxAge == 0) with large non-zero startAge emits immediately.
        val infiniteEmitter = ParticleEmitter(base.copy(maxAge = 0f, startAge = 120f), seed = 11L)
        infiniteEmitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(2, infiniteEmitter.count)

        // 2. Finite emitter with partial startAge emits for (maxAge - startAge), then stops while
        // existing particles continue aging out naturally.
        val partialFinite = ParticleEmitter(base.copy(maxAge = 2f, startAge = 1.5f), seed = 12L)
        partialFinite.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(2, partialFinite.count)
        partialFinite.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(4, partialFinite.count)
        // Elapsed 0.75s + startAge 1.5s = 2.25s > maxAge 2.0s -> no new particles emitted.
        partialFinite.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(4, partialFinite.count)
        // Existing live particles still age out after partMaxAge (5s).
        partialFinite.step(5f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(0, partialFinite.count)

        // 3. Finite emitter with startAge >= maxAge emits zero particles on the first step.
        val exactExpired = ParticleEmitter(base.copy(maxAge = 2f, startAge = 2f), seed = 13L)
        exactExpired.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(0, exactExpired.count)

        val pastExpired = ParticleEmitter(base.copy(maxAge = 2f, startAge = 5f), seed = 14L)
        pastExpired.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(0, pastExpired.count)

        // 4. Negative startAge is clamped to 0f and does not extend finite emitter lifetime.
        val negativeStart = ParticleEmitter(base.copy(maxAge = 0.5f, startAge = -5f), seed = 15L)
        negativeStart.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(4, negativeStart.count)
        negativeStart.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(4, negativeStart.count)
    }

    @Test fun updateParamsPreservesLiveParticlesAndOnlyResetsFiniteAgeWhenBoundsChange() {
        val base = coneParticleParams(
            pattern = ParticleParams.PATTERN_DROP,
            innerAngle = 0f,
            outerAngle = 0f,
            burstPartCount = 2,
        ).copy(
            maxAge = 1f,
            startAge = 0f,
            burstRate = 0.25f,
            burstSpeedMin = 0f,
            burstSpeedMax = 0f,
            partMaxAge = 5f,
            dataFlags = ParticleParams.FLAG_INTERP_COLOR,
            startColor = floatArrayOf(1f, 0f, 0f, 1f),
            endColor = floatArrayOf(0f, 0f, 1f, 0f),
        )
        val emitter = ParticleEmitter(base, seed = 21L)
        emitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(4, emitter.count)

        // Updating non-age parameters keeps live particles and does not reset finite systemAge.
        val recolored = base.copy(startColor = floatArrayOf(0f, 1f, 0f, 1f))
        emitter.updateParams(recolored)
        assertEquals(recolored, emitter.params)
        emitter.step(0.5f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(8, emitter.count)
        // Next step exceeds maxAge = 1f -> stops emitting, proving systemAge was not reset.
        emitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(8, emitter.count)

        // Updating startAge on a finite emitter re-anchors local elapsed systemAge to 0f without
        // discarding existing live particles.
        val reanchored = recolored.copy(startAge = 0.5f)
        emitter.updateParams(reanchored)
        emitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(10, emitter.count)
        emitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(12, emitter.count)
        // Now 0.5f + 0.75f > 1f -> expired again.
        emitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        assertEquals(12, emitter.count)
    }

    @Test
    fun particleWireConstantsMatchOfficialAssignments() {
        // PSBlock sizes (llpartdata): legacy header, legacy block, extended.
        assertEquals(68, ParticleParams.SYS_SIZE)
        assertEquals(86, ParticleParams.LEGACY_SIZE)
        assertEquals(98, ParticleParams.MAX_SIZE)
        // PSYS_SRC_PATTERN_* values.
        assertEquals(0x01, ParticleParams.PATTERN_DROP)
        assertEquals(0x02, ParticleParams.PATTERN_EXPLODE)
        assertEquals(0x04, ParticleParams.PATTERN_ANGLE)
        assertEquals(0x08, ParticleParams.PATTERN_ANGLE_CONE)
        assertEquals(0x10, ParticleParams.PATTERN_ANGLE_CONE_EMPTY)
        // PSYS_PART_* data flags; 0x200 carries no named flag.
        assertEquals(0x001L, ParticleParams.FLAG_INTERP_COLOR)
        assertEquals(0x002L, ParticleParams.FLAG_INTERP_SCALE)
        assertEquals(0x004L, ParticleParams.FLAG_BOUNCE)
        assertEquals(0x008L, ParticleParams.FLAG_WIND)
        assertEquals(0x010L, ParticleParams.FLAG_FOLLOW_SRC)
        assertEquals(0x020L, ParticleParams.FLAG_FOLLOW_VELOCITY)
        assertEquals(0x040L, ParticleParams.FLAG_TARGET_POS)
        assertEquals(0x080L, ParticleParams.FLAG_TARGET_LINEAR)
        assertEquals(0x100L, ParticleParams.FLAG_EMISSIVE)
        assertEquals(0x400L, ParticleParams.FLAG_RIBBON)
        assertEquals(0x10000L, ParticleParams.FLAG_GLOW_EXT)
        assertEquals(0x20000L, ParticleParams.FLAG_BLEND_EXT)
        val partFlags = listOf(
            ParticleParams.FLAG_INTERP_COLOR,
            ParticleParams.FLAG_INTERP_SCALE,
            ParticleParams.FLAG_BOUNCE,
            ParticleParams.FLAG_WIND,
            ParticleParams.FLAG_FOLLOW_SRC,
            ParticleParams.FLAG_FOLLOW_VELOCITY,
            ParticleParams.FLAG_TARGET_POS,
            ParticleParams.FLAG_TARGET_LINEAR,
            ParticleParams.FLAG_EMISSIVE,
            ParticleParams.FLAG_RIBBON,
            ParticleParams.FLAG_GLOW_EXT,
            ParticleParams.FLAG_BLEND_EXT,
        )
        assertEquals(partFlags.size, partFlags.toSet().size)
        assertTrue(partFlags.all { it.countOneBits() == 1 })
        assertEquals(0L, partFlags.fold(0L) { acc, bit -> acc or bit } and 0x200L)
        // PSYS_PART_BF_* blend factors; 6 and 8 are not valid factors.
        assertEquals(0, ParticleParams.BF_ONE)
        assertEquals(1, ParticleParams.BF_ZERO)
        assertEquals(2, ParticleParams.BF_DEST_COLOR)
        assertEquals(3, ParticleParams.BF_SOURCE_COLOR)
        assertEquals(4, ParticleParams.BF_ONE_MINUS_DEST_COLOR)
        assertEquals(5, ParticleParams.BF_ONE_MINUS_SOURCE_COLOR)
        assertEquals(7, ParticleParams.BF_SOURCE_ALPHA)
        assertEquals(9, ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA)
        assertFalse(ParticleParams.isValidBlendFunc(6))
        assertFalse(ParticleParams.isValidBlendFunc(8))
    }

    @Test
    fun particleEmitterMaxLiveDistanceFromTracksLiveExtent() {
        val params = ParticleParams(
            partFlags = 0L,
            pattern = ParticleParams.PATTERN_DROP,
            maxAge = 0f,
            startAge = 0f,
            innerAngle = 0f,
            outerAngle = 0f,
            burstRate = 0.25f,
            burstRadius = 0f,
            burstSpeedMin = 0f,
            burstSpeedMax = 0f,
            burstPartCount = 1,
            angularVelocity = Vec3.ZERO,
            partAcceleration = Vec3(0f, 0f, 4f),
            textureId = UUID(1L, 2L),
            targetId = UUID(0L, 0L),
            dataFlags = 0L,
            partMaxAge = 5f,
            startColor = floatArrayOf(1f, 1f, 1f, 1f),
            endColor = floatArrayOf(1f, 1f, 1f, 1f),
            startScaleX = 0.5f,
            startScaleY = 0.5f,
            endScaleX = 0.5f,
            endScaleY = 0.5f,
        )
        val emitter = ParticleEmitter(params, seed = 7L)
        val origin = Vec3(10f, 20f, 30f)

        // Empty emitter reports zero live extent.
        assertEquals(0f, emitter.maxLiveDistanceFrom(origin.x, origin.y, origin.z), 1e-5f)

        // Step twice so older particle travels farther along +Z than newer particle.
        emitter.step(0.5f, origin, Quat.IDENTITY)
        emitter.step(0.5f, origin, Quat.IDENTITY)
        assertTrue(emitter.count > 0)

        val expectedMax = emitter.sprites().maxOf { sprite ->
            val dx = sprite.x - origin.x
            val dy = sprite.y - origin.y
            val dz = sprite.z - origin.z
            kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        }
        assertTrue(expectedMax > 1f)
        assertEquals(expectedMax, emitter.maxLiveDistanceFrom(origin.x, origin.y, origin.z), 1e-4f)

        // Non-finite origin coordinates return 0f safely.
        assertEquals(0f, emitter.maxLiveDistanceFrom(Float.NaN, origin.y, origin.z), 1e-5f)
        assertEquals(0f, emitter.maxLiveDistanceFrom(origin.x, Float.POSITIVE_INFINITY, origin.z), 1e-5f)
    }
}
