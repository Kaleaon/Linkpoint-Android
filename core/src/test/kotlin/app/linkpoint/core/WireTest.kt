package app.linkpoint.core

import app.linkpoint.core.net.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WireTest {
    @Test fun messageNumbersRoundTrip() {
        for (id in listOf(Msg.StartPingCheck, Msg.CoarseLocationUpdate, Msg.ChatFromSimulator, Msg.MapBlockReply, Msg.PacketAck)) {
            val p = PacketCodec.decode(PacketCodec.encode(7, PacketFlags.RELIABLE, id, byteArrayOf(1, 2, 3)))
            assertEquals(id, p.messageId)
            assertEquals(7, p.sequence)
            assertTrue(p.reliable)
            assertArrayEquals(byteArrayOf(1, 2, 3), p.body)
        }
    }

    @Test fun wireBytesMatchTemplate() {
        // UseCircuitCode is Low 3: FF FF 00 03 after the 6-byte header.
        val b = PacketCodec.encode(1, 0, Msg.UseCircuitCode, ByteArray(0))
        assertArrayEquals(byteArrayOf(0, 0, 0, 0, 1, 0, -1, -1, 0, 3), b)
        // PacketAck is Fixed 0xFFFFFFFB.
        val a = PacketCodec.encode(1, 0, Msg.PacketAck, ByteArray(0))
        assertArrayEquals(byteArrayOf(-1, -1, -1, -5), a.copyOfRange(6, 10))
    }

    @Test fun zeroCodingRoundTrips() {
        val body = ByteArray(300) { if (it % 50 < 40) 0 else (it % 7 + 1).toByte() }
        val enc = PacketCodec.encodeZeroCoded(9, 0, Msg.ChatFromSimulator, body)
        assertTrue(enc.size < body.size)
        val p = PacketCodec.decode(enc)
        assertEquals(Msg.ChatFromSimulator, p.messageId)
        assertArrayEquals(body, p.body)
    }

    @Test fun appendedAcksAreStripped() {
        val b = PacketCodec.encode(2, 0, Msg.StartPingCheck, byteArrayOf(5, 0, 0, 0, 0), listOf(10, 11))
        val p = PacketCodec.decode(b)
        assertEquals(listOf(10, 11), p.acks)
        assertEquals(5, p.body.size)
    }

    @Test fun uuidAndStringFields() {
        val id = UUID.randomUUID()
        val w = WireWriter().uuid(id).str1("Hello").str2("wörld").u32(0xFFFFFFFFL).f32(1.5f).u64(-2L)
        val r = WireReader(w.toByteArray())
        assertEquals(id, r.uuid())
        assertEquals("Hello", r.str1())
        assertEquals("wörld", r.str2())
        assertEquals(0xFFFFFFFFL, r.u32())
        assertEquals(1.5f, r.f32(), 0f)
        assertEquals(-2L, r.u64())
    }

    @Test fun chatFromSimulatorParses() {
        val src = UUID.randomUUID()
        val body = WireWriter().str1("Bob Resident").uuid(src).uuid(src).u8(1).u8(1).u8(1).vec3(1f, 2f, 3f).str2("hi there").toByteArray()
        val m = Messages.parse(Msg.ChatFromSimulator, body) as Incoming.ChatFromSimulator
        assertEquals("Bob Resident", m.fromName)
        assertEquals("hi there", m.message)
        assertEquals(src, m.sourceId)
    }

    @Test fun truncatedMessageIsUnhandledNotCrash() {
        assertTrue(Messages.parse(Msg.ChatFromSimulator, byteArrayOf(5, 1)) is Incoming.Unhandled)
    }

    @Test fun imSessionIdIsSymmetric() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        assertEquals(Messages.imSessionId(a, b), Messages.imSessionId(b, a))
    }

    @Test fun cameraConstraintEncodesAsHigh22AndParsesVec4IncludingZeroCoded() {
        // CameraConstraint is High 22: single byte 0x16 after the 6-byte packet header.
        assertEquals(22, Msg.CameraConstraint)
        val body = WireWriter().vec4(0f, 1f, 0f, -64f).toByteArray()
        assertEquals(16, body.size)

        val unencoded = PacketCodec.encode(1, 0, Msg.CameraConstraint, body)
        assertEquals(22.toByte(), unencoded[6])
        val decoded = PacketCodec.decode(unencoded)
        assertEquals(Msg.CameraConstraint, decoded.messageId)
        val parsed = Messages.parse(decoded.messageId, decoded.body) as Incoming.CameraConstraint
        assertEquals(0f, parsed.plane.x, 0f)
        assertEquals(1f, parsed.plane.y, 0f)
        assertEquals(0f, parsed.plane.z, 0f)
        assertEquals(-64f, parsed.plane.w, 0f)

        val zeroCoded = PacketCodec.encodeZeroCoded(2, 0, Msg.CameraConstraint, body)
        val decodedZero = PacketCodec.decode(zeroCoded)
        assertEquals(Msg.CameraConstraint, decodedZero.messageId)
        val parsedZero = Messages.parse(decodedZero.messageId, decodedZero.body) as Incoming.CameraConstraint
        assertEquals(parsed.plane, parsedZero.plane)
    }

    @Test fun cameraConstraintRejectsShortAndNonFinitePayloads() {
        assertTrue(Messages.parse(Msg.CameraConstraint, ByteArray(0)) is Incoming.Unhandled)
        assertTrue(Messages.parse(Msg.CameraConstraint, ByteArray(15)) is Incoming.Unhandled)

        val nanBody = WireWriter().vec4(Float.NaN, 0f, 1f, -10f).toByteArray()
        assertTrue(Messages.parse(Msg.CameraConstraint, nanBody) is Incoming.Unhandled)

        val posInfBody = WireWriter().vec4(1f, Float.POSITIVE_INFINITY, 0f, -10f).toByteArray()
        assertTrue(Messages.parse(Msg.CameraConstraint, posInfBody) is Incoming.Unhandled)

        val negInfBody = WireWriter().vec4(1f, 0f, 0f, Float.NEGATIVE_INFINITY).toByteArray()
        assertTrue(Messages.parse(Msg.CameraConstraint, negInfBody) is Incoming.Unhandled)
    }

    @Test fun zeroDecodeRejectsAmplificationPayload() {
        val buf = ByteArray(1_000)
        buf[0] = PacketFlags.ZEROCODE.toByte()
        buf[4] = 1 // sequence = 1
        buf[6] = 0x01 // High message ID 1
        var i = 7
        while (i + 1 < buf.size) {
            buf[i] = 0x00
            buf[i + 1] = 0xFF.toByte()
            i += 2
        }
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.decode(buf, buf.size)
        }
    }

    @Test fun zeroDecodeEnforcesExactMaxDecodedPacketBytesBoundary() {
        // High message ID (1 byte) + (MAX_DECODED_PACKET_BYTES - 1) body bytes = exact limit.
        val maxBody = ByteArray(PacketCodec.MAX_DECODED_PACKET_BYTES - 1)
        val encodedMax = PacketCodec.encodeZeroCoded(1, 0, Msg.StartPingCheck, maxBody)
        val decodedMax = PacketCodec.decode(encodedMax)
        assertEquals(Msg.StartPingCheck, decodedMax.messageId)
        assertArrayEquals(maxBody, decodedMax.body)

        // One byte over the limit must fail fast.
        val overBody = ByteArray(PacketCodec.MAX_DECODED_PACKET_BYTES)
        val encodedOver = PacketCodec.encodeZeroCoded(2, 0, Msg.StartPingCheck, overBody)
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.decode(encodedOver)
        }

        // Non-zero-coded payload over the limit must also fail fast.
        val rawOver = PacketCodec.encode(3, 0, Msg.StartPingCheck, overBody)
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.decode(rawOver)
        }
    }

    @Test fun zeroDecodeHandlesEdgeRunsWithinAndAtLimit() {
        // [0x00, 0x00] produces 0 bytes; trailing [0x00] produces 1 zero byte.
        assertArrayEquals(
            byteArrayOf(1, 2, 0),
            PacketCodec.zeroDecode(byteArrayOf(1, 0, 0, 2, 0), 0, 5, maxBytes = 3),
        )
        // Trailing [0x00] at exact limit fails when it would add 1 byte past maxBytes.
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.zeroDecode(byteArrayOf(1, 2, 3, 0), 0, 4, maxBytes = 3)
        }
        // Literal byte at exact limit fails when it would exceed maxBytes.
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.zeroDecode(byteArrayOf(1, 2, 3, 4), 0, 4, maxBytes = 3)
        }
    }
}
