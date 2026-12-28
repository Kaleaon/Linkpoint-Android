package app.linkpoint.core

import app.linkpoint.core.mock.*
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Encode an object with the fixture encoders, decode it with the viewer's decoders, compare. */
class ObjectCodecTest {
    private val params = PrimParams(
        pathCurve = 0x20, profileCurve = 0x11, pathBegin = 0.1f, pathEnd = 0.9f, pathScaleX = 0.75f, pathScaleY = 0.5f,
        shearX = 0.1f, shearY = -0.2f, twist = 0.3f, twistBegin = -0.1f, radiusOffset = 0.2f, taperX = 0.25f, taperY = -0.5f,
        revolutions = 2.5f, skew = 0.15f, profileBegin = 0.2f, profileEnd = 0.8f, profileHollow = 0.4f,
    )

    private fun check(o: SimObject, spec: ObjectSpec) {
        assertEquals(spec.localId, o.localId)
        assertEquals(spec.fullId, o.fullId)
        assertEquals(spec.pcode, o.pcode)
        assertEquals(spec.position.x, o.position.x, 1e-4f)
        assertEquals(spec.scale.z, o.scale.z, 1e-4f)
        val p = o.params
        val e = spec.params
        assertEquals(e.pathCurve, p.pathCurve)
        assertEquals(e.profileCurve, p.profileCurve)
        for ((a, b) in listOf(
            e.pathBegin to p.pathBegin, e.pathEnd to p.pathEnd, e.pathScaleX to p.pathScaleX, e.pathScaleY to p.pathScaleY,
            e.shearX to p.shearX, e.shearY to p.shearY, e.twist to p.twist, e.twistBegin to p.twistBegin, e.radiusOffset to p.radiusOffset,
            e.taperX to p.taperX, e.taperY to p.taperY, e.revolutions to p.revolutions, e.skew to p.skew,
            e.profileBegin to p.profileBegin, e.profileEnd to p.profileEnd, e.profileHollow to p.profileHollow,
        )) {
            assertEquals(a, b, 0.011f)
        }
    }

    private fun spec(extra: ObjectSpec.() -> Unit = {}) = ObjectSpec(
        77, fullId = UUID(5, 77), position = Vec3(10f, 20f, 30f), rotation = Quat.aroundZ(0.8f), scale = Vec3(1f, 2f, 3f), params = params,
        textureEntry = Wire.textureEntry(FaceSpec(UUID(1, 2), floatArrayOf(0.2f, 0.4f, 0.6f, 1f), repeatU = 2f), mapOf(2 to FaceSpec(color = floatArrayOf(1f, 0f, 0f, 0.5f), fullbright = true, glow = 0.5f))),
        sculpt = UUID(8, 8) to 5, text = "label", particles = Wire.particleBlock(textureId = UUID(9, 9)),
    ).also(extra)

    @Test fun fullAndCompressedUpdatesAgree() {
        val s = spec()
        for ((id, body) in listOf(Msg.ObjectUpdate to ObjectPackets.full(s), Msg.ObjectUpdateCompressed to ObjectPackets.compressed(s))) {
            val o = (ObjectDecoder.decode(id, body).single() as ObjectChange.Full).obj
            check(o, s)
            assertEquals("label", o.text)
            assertEquals(UUID(8, 8), o.sculpt!!.assetId)
            assertEquals(SculptKind.MESH, o.sculpt.kind)
            assertEquals(UUID(9, 9), o.particles!!.textureId)
            val te = o.textures!!
            assertEquals(UUID(1, 2), te.face(0).textureId)
            assertEquals(2f, te.face(0).repeatU, 1e-4f)
            assertEquals(0.5f, te.face(2).color[3], 0.01f)
            assertTrue(te.face(2).fullbright)
            assertFalse(te.face(0).fullbright)
            assertEquals(0.5f, te.face(2).glow, 0.01f)
            // Rotation about Z by 0.8 rad survives the packed-quaternion encoding.
            assertEquals(0.8, 2 * Math.asin(o.rotation.z.toDouble()), 1e-3)
        }
    }

    @Test fun parentedObjectsAndAvatars() {
        val child = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(spec { })).single() as ObjectChange.Full).obj
        assertEquals(0L, child.parentId)
        val linked = ObjectSpec(5, parent = 3, position = Vec3(1f, 0f, 2f))
        assertEquals(3L, (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(linked)).single() as ObjectChange.Full).obj.parentId)
        assertEquals(3L, (ObjectDecoder.decode(Msg.ObjectUpdate, ObjectPackets.full(linked)).single() as ObjectChange.Full).obj.parentId)
        val av = ObjectSpec(9, pcode = PCode.AVATAR, position = Vec3(4f, 5f, 6f))
        val o = (ObjectDecoder.decode(Msg.ObjectUpdate, ObjectPackets.full(av)).single() as ObjectChange.Full).obj
        assertTrue(o.isAvatar)
        assertEquals(5f, o.position.y, 1e-4f)
    }

    @Test fun textureEntryFaceBitfieldsSpanBytes() {
        // Faces beyond 7 need a two-byte bitfield.
        val te = TextureEntry.parse(Wire.textureEntry(FaceSpec(), mapOf(9 to FaceSpec(color = floatArrayOf(0f, 1f, 0f, 1f)), 3 to FaceSpec(color = floatArrayOf(0f, 1f, 0f, 1f)))))!!
        assertEquals(1f, te.face(9).color[1], 0.01f)
        assertEquals(1f, te.face(3).color[1], 0.01f)
        assertEquals(1f, te.face(4).color[0], 0.01f)
    }

    @Test fun clickActionDecodesInFullAndCompressedUpdatesAndSurvivesTerseUpdate() {
        val sitSpec = ObjectSpec(
            localId = 101L,
            fullId = UUID(7, 101L),
            clickAction = ClickAction.SIT,
            position = Vec3(12f, 24f, 36f),
        )
        val fullObj = (ObjectDecoder.decode(Msg.ObjectUpdate, ObjectPackets.full(sitSpec)).single() as ObjectChange.Full).obj
        assertEquals(ClickAction.SIT, fullObj.clickAction)

        val compressedObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(sitSpec)).single() as ObjectChange.Full).obj
        assertEquals(ClickAction.SIT, compressedObj.clickAction)

        val scene = SceneStore()
        assertTrue(scene.process(Received(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(sitSpec))).isEmpty())
        assertEquals(ClickAction.SIT, scene.get(101L)?.clickAction)

        assertTrue(
            scene.process(
                Received(
                    Msg.ImprovedTerseObjectUpdate,
                    ObjectPackets.terse(localId = 101L, pos = Vec3(13f, 25f, 37f)),
                ),
            ).isEmpty(),
        )
        val afterTerse = scene.get(101L)!!
        assertEquals(ClickAction.SIT, afterTerse.clickAction)
        assertEquals(13f, afterTerse.position.x, 1e-3f)
    }

    @Test fun physicalMaterialDecodesWithMaskInFullAndCompressedAndSurvivesTerseUpdate() {
        val maskedMaterialSpec = ObjectSpec(
            localId = 102L,
            fullId = UUID(7, 102L),
            physicalMaterial = 0xF0 or PhysicalMaterial.GLASS,
            position = Vec3(14f, 26f, 38f),
        )
        val fullObj = (ObjectDecoder.decode(Msg.ObjectUpdate, ObjectPackets.full(maskedMaterialSpec)).single() as ObjectChange.Full).obj
        assertEquals(PhysicalMaterial.GLASS, fullObj.physicalMaterial)

        val compressedObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(maskedMaterialSpec)).single() as ObjectChange.Full).obj
        assertEquals(PhysicalMaterial.GLASS, compressedObj.physicalMaterial)

        val scene = SceneStore()
        assertTrue(scene.process(Received(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(maskedMaterialSpec))).isEmpty())
        assertEquals(PhysicalMaterial.GLASS, scene.get(102L)?.physicalMaterial)

        assertTrue(
            scene.process(
                Received(
                    Msg.ImprovedTerseObjectUpdate,
                    ObjectPackets.terse(localId = 102L, pos = Vec3(15f, 27f, 39f)),
                ),
            ).isEmpty(),
        )
        val afterTerse = scene.get(102L)!!
        assertEquals(PhysicalMaterial.GLASS, afterTerse.physicalMaterial)
        assertEquals(15f, afterTerse.position.x, 1e-3f)
    }

    @Test fun terseStateByteDecodesAttachmentPoint() {
        fun encodeState(pointId: Int): Int = ((pointId and 0x0F) shl 4) or ((pointId and 0xF0) shr 4)

        val hudCenterState = encodeState(AttachmentPoint.HUD_CENTER) // 35 = 0x23 -> 0x32
        val hudMotion = ObjectDecoder.decode(
            Msg.ImprovedTerseObjectUpdate,
            ObjectPackets.terse(localId = 202L, pos = Vec3(1f, 2f, 3f), state = hudCenterState),
        ).single() as ObjectChange.Motion
        assertEquals(AttachmentPoint.HUD_CENTER, hudMotion.attachmentPoint)

        // Bit 7 after nibble swap (0x08 in State byte) is masked off by AttachmentPoint.fromState.
        val maskedMotion = ObjectDecoder.decode(
            Msg.ImprovedTerseObjectUpdate,
            ObjectPackets.terse(localId = 202L, pos = Vec3(1f, 2f, 3f), state = hudCenterState or 0x08),
        ).single() as ObjectChange.Motion
        assertEquals(AttachmentPoint.HUD_CENTER, maskedMotion.attachmentPoint)

        val chestMotion = ObjectDecoder.decode(
            Msg.ImprovedTerseObjectUpdate,
            ObjectPackets.terse(localId = 202L, pos = Vec3(1f, 2f, 3f), state = encodeState(1)),
        ).single() as ObjectChange.Motion
        assertEquals(1, chestMotion.attachmentPoint)

        val zeroMotion = ObjectDecoder.decode(
            Msg.ImprovedTerseObjectUpdate,
            ObjectPackets.terse(localId = 202L, pos = Vec3(1f, 2f, 3f), state = 0),
        ).single() as ObjectChange.Motion
        assertEquals(0, zeroMotion.attachmentPoint)
    }

    private fun extendedParticleBlock(
        textureId: UUID = UUID(0x11, 0x22),
        dataFlags: Long = ParticleParams.FLAG_INTERP_COLOR or
            ParticleParams.FLAG_RIBBON or
            ParticleParams.FLAG_GLOW_EXT or
            ParticleParams.FLAG_BLEND_EXT,
        startGlowByte: Int? = 64,
        endGlowByte: Int? = 192,
        blendSrcByte: Int? = ParticleParams.BF_ONE,
        blendDstByte: Int? = ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
    ): ByteArray {
        val w = app.linkpoint.core.net.WireWriter()
        w.u32(ParticleParams.SYS_SIZE.toLong())
        w.u32(0).u32(0).u8(ParticleParams.PATTERN_EXPLODE)
        w.u16(0).u16(0)
        w.u8(0).u8(0)
        w.u16(64).u16(0)
        w.u16(128).u16(384)
        w.u8(2)
        repeat(6) { w.u16(256 * 128) }
        w.uuid(textureId).uuid(UUID(0, 0))
        val partDataLen = 18 +
            (if (startGlowByte != null && endGlowByte != null) 2 else 0) +
            (if (blendSrcByte != null && blendDstByte != null) 2 else 0)
        w.u32(partDataLen.toLong())
        w.u32(dataFlags)
        w.u16(256 * 2)
        repeat(4) { w.u8(255) }
        repeat(4) { w.u8(128) }
        repeat(4) { w.u8(16) }
        if (startGlowByte != null && endGlowByte != null) {
            w.u8(startGlowByte).u8(endGlowByte)
        }
        if (blendSrcByte != null && blendDstByte != null) {
            w.u8(blendSrcByte).u8(blendDstByte)
        }
        return w.toByteArray()
    }

    private fun textureAnimBlock(
        mode: Int = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
        face: Int = TextureAnimParams.ALL_SIDES,
        sizeX: Int = 4,
        sizeY: Int = 2,
        start: Float = 0.5f,
        length: Float = 8f,
        rate: Float = 2.5f,
    ): ByteArray = app.linkpoint.core.net.WireWriter()
        .u8(mode)
        .u8(face and 0xFF)
        .u8(sizeX)
        .u8(sizeY)
        .f32(start)
        .f32(length)
        .f32(rate)
        .toByteArray()

    private fun rawCompressedPacket(
        localId: Long,
        flags: Long,
        legacyParticles: ByteArray? = null,
        trailing: app.linkpoint.core.net.WireWriter.() -> Unit,
    ): ByteArray {
        val d = app.linkpoint.core.net.WireWriter()
        d.uuid(UUID(0xAB, localId)).u32(localId).u8(PCode.PRIM).u8(0).u32(0)
            .u8(PhysicalMaterial.WOOD).u8(ClickAction.TOUCH)
        d.vec3(1f, 1f, 1f).vec3(10f, 20f, 30f).vec3(0f, 0f, 0f)
        d.u32(flags).uuid(UUID(0, 0))
        if (legacyParticles != null) d.bytes(legacyParticles)
        d.u8(0) // extra params count = 0
        // Prim path & profile fields (23 bytes)
        d.u8(0x10).u16(0).u16(0).u8(100).u8(100)
        repeat(7) { d.u8(0) }
        d.u8(0).u8(0)
        d.u8(0x01).u16(0).u16(0).u16(0)
        d.u32(0) // empty TextureEntry
        d.trailing()
        return app.linkpoint.core.net.WireWriter()
            .u64(0).u16(0).u8(1).u32(flags).bin2(d.toByteArray())
            .toByteArray()
    }

    @Test fun compressedExtendedParticlesDecodeMatchingFullUpdate() {
        val texId = UUID(0x42, 0x99)
        val psBlock = extendedParticleBlock(textureId = texId)
        assertEquals(ParticleParams.MAX_SIZE, psBlock.size)

        val spec = ObjectSpec(
            localId = 301L,
            fullId = UUID(9, 301L),
            position = Vec3(5f, 6f, 7f),
            particles = psBlock,
        )
        val fullObj = (ObjectDecoder.decode(Msg.ObjectUpdate, ObjectPackets.full(spec)).single() as ObjectChange.Full).obj
        val compressedObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(spec)).single() as ObjectChange.Full).obj

        val p = compressedObj.particles
        assertNotNull(p)
        assertEquals(fullObj.particles, p)
        assertEquals(texId, p!!.textureId)
        assertTrue(p.ribbon)
        assertEquals(64f / 255f, p.startGlow, 1e-4f)
        assertEquals(192f / 255f, p.endGlow, 1e-4f)
        assertEquals(ParticleParams.BF_ONE, p.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE_MINUS_SOURCE_COLOR, p.blendFuncDest)
    }

    @Test fun compressedExtendedParticlesDecodeAfterTextureAnimation() {
        val texId = UUID(0x77, 0x88)
        val taBytes = textureAnimBlock()
        val psBlock = extendedParticleBlock(
            textureId = texId,
            startGlowByte = 100,
            endGlowByte = 220,
            blendSrcByte = ParticleParams.BF_DEST_COLOR,
            blendDstByte = ParticleParams.BF_ONE,
        )

        val spec = ObjectSpec(
            localId = 302L,
            fullId = UUID(9, 302L),
            position = Vec3(8f, 9f, 10f),
            textureAnim = taBytes,
            particles = psBlock,
        )
        val o = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(spec)).single() as ObjectChange.Full).obj

        val ta = o.textureAnim
        assertNotNull(ta)
        assertEquals(TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH, ta!!.mode)
        assertEquals(TextureAnimParams.ALL_SIDES, ta.face)
        assertEquals(4, ta.sizeX)
        assertEquals(2, ta.sizeY)
        assertEquals(0.5f, ta.start, 1e-4f)
        assertEquals(8f, ta.length, 1e-4f)
        assertEquals(2.5f, ta.rate, 1e-4f)

        val p = o.particles
        assertNotNull(p)
        assertEquals(texId, p!!.textureId)
        assertTrue(p.ribbon)
        assertEquals(100f / 255f, p.startGlow, 1e-4f)
        assertEquals(220f / 255f, p.endGlow, 1e-4f)
        assertEquals(ParticleParams.BF_DEST_COLOR, p.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE, p.blendFuncDest)
    }

    @Test fun compressedLegacyParticlesDecodeWithTextureAnimation() {
        val legacyTex = UUID(0x12, 0x34)
        val spec = ObjectSpec(
            localId = 303L,
            fullId = UUID(9, 303L),
            position = Vec3(1f, 2f, 3f),
            textureAnim = textureAnimBlock(rate = 1.25f),
            particles = Wire.particleBlock(textureId = legacyTex),
        )
        val o = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(spec)).single() as ObjectChange.Full).obj

        assertNotNull(o.textureAnim)
        assertEquals(1.25f, o.textureAnim!!.rate, 1e-4f)
        assertNotNull(o.particles)
        assertEquals(legacyTex, o.particles!!.textureId)
        assertEquals(0f, o.particles.startGlow, 1e-6f)
    }

    @Test fun compressedBothLegacyAndNewParticleFlagsPreferValidNewAndFallbackOnInvalid() {
        val legacyTex = UUID(0x10, 0x01)
        val newTex = UUID(0x20, 0x02)
        val legacyBlock = Wire.particleBlock(textureId = legacyTex)
        val newBlock = extendedParticleBlock(textureId = newTex)

        val validBothBody = rawCompressedPacket(
            localId = 304L,
            flags = 0x08L or 0x0400L,
            legacyParticles = legacyBlock,
        ) {
            u32(newBlock.size.toLong()).bytes(newBlock)
        }
        val validBothObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, validBothBody).single() as ObjectChange.Full).obj
        assertEquals(newTex, validBothObj.particles!!.textureId)
        assertTrue(validBothObj.particles.ribbon)

        val invalidNewBody = rawCompressedPacket(
            localId = 305L,
            flags = 0x08L or 0x0400L,
            legacyParticles = legacyBlock,
        ) {
            u32(4).bytes(byteArrayOf(1, 2, 3, 4)) // too short to parse as ParticleParams
        }
        val invalidNewObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, invalidNewBody).single() as ObjectChange.Full).obj
        assertEquals(legacyTex, invalidNewObj.particles!!.textureId)
        assertFalse(invalidNewObj.particles.ribbon)

        val emptyNewBody = rawCompressedPacket(
            localId = 306L,
            flags = 0x08L or 0x0400L,
            legacyParticles = legacyBlock,
        ) {
            u32(0)
        }
        val emptyNewObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, emptyNewBody).single() as ObjectChange.Full).obj
        assertEquals(legacyTex, emptyNewObj.particles!!.textureId)
    }

    @Test fun compressedTruncatedOrMalformedTextureAnimAndParticleLengthsFailSafely() {
        val taBytes = textureAnimBlock()
        val psBlock = extendedParticleBlock()

        // 1. Truncated taLen (claims more bytes than remain) stops trailing 0x0400L read cleanly.
        val truncatedTaBody = rawCompressedPacket(
            localId = 307L,
            flags = 0x40L or 0x0400L,
        ) {
            u32(512).bytes(taBytes)
        }
        val truncatedTaObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, truncatedTaBody).single() as ObjectChange.Full).obj
        assertEquals(307L, truncatedTaObj.localId)
        assertNull(truncatedTaObj.textureAnim)
        assertNull(truncatedTaObj.particles)

        // 2. Negative/overflow taLen (0xFFFFFFFF) stops trailing 0x0400L read cleanly.
        val overflowTaBody = rawCompressedPacket(
            localId = 308L,
            flags = 0x40L or 0x0400L,
        ) {
            u32(0xFFFFFFFFL).u32(psBlock.size.toLong()).bytes(psBlock)
        }
        val overflowTaObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, overflowTaBody).single() as ObjectChange.Full).obj
        assertEquals(308L, overflowTaObj.localId)
        assertNull(overflowTaObj.textureAnim)
        assertNull(overflowTaObj.particles)

        // 3. Truncated psLen (claims 98 bytes when only 12 remain) leaves textureAnim intact and particles null.
        val truncatedPsBody = rawCompressedPacket(
            localId = 309L,
            flags = 0x40L or 0x0400L,
        ) {
            u32(taBytes.size.toLong()).bytes(taBytes)
            u32(psBlock.size.toLong()).bytes(psBlock.copyOf(12))
        }
        val truncatedPsObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, truncatedPsBody).single() as ObjectChange.Full).obj
        assertEquals(309L, truncatedPsObj.localId)
        assertNotNull(truncatedPsObj.textureAnim)
        assertNull(truncatedPsObj.particles)

        // 4. Negative/overflow psLen (0xFFFFFFFF) does not throw and leaves particles null.
        val overflowPsBody = rawCompressedPacket(
            localId = 310L,
            flags = 0x0400L,
        ) {
            u32(0xFFFFFFFFL).bytes(psBlock)
        }
        val overflowPsObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, overflowPsBody).single() as ObjectChange.Full).obj
        assertEquals(310L, overflowPsObj.localId)
        assertNull(overflowPsObj.particles)

        // 5. Truncated psLen header (< 4 bytes remaining) does not throw and leaves particles null.
        val shortPsHeaderBody = rawCompressedPacket(
            localId = 311L,
            flags = 0x0400L,
        ) {
            u16(0x1234)
        }
        val shortPsHeaderObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, shortPsHeaderBody).single() as ObjectChange.Full).obj
        assertEquals(311L, shortPsHeaderObj.localId)
        assertNull(shortPsHeaderObj.particles)
    }
}
