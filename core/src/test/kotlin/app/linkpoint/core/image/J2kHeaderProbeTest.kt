package app.linkpoint.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class J2kHeaderProbeTest {

    private fun encodeSolidCodestream(
        width: Int,
        height: Int,
        components: Int,
        levels: Int = 1,
    ): ByteArray {
        val pixels = ByteArray(width * height * components) { idx -> ((idx * 31) and 0xFF).toByte() }
        return J2kEncoder.encodeCodestream(
            pixels = pixels,
            width = width,
            height = height,
            components = components,
            levels = levels,
        )
    }

    private fun wrapInJp2(codestream: ByteArray, zeroLengthCodestreamBox: Boolean = false): ByteArray {
        val jp2Sig = byteArrayOf(
            0, 0, 0, 12,
            0x6A, 0x50, 0x20, 0x20,
            0x0D, 0x0A, 0x87.toByte(), 0x0A,
        )
        val boxLen = if (zeroLengthCodestreamBox) 0 else (8 + codestream.size)
        val jp2cHeader = ByteBuffer.allocate(8)
            .putInt(boxLen)
            .putInt(0x6A703263) // 'jp2c'
            .array()
        return jp2Sig + jp2cHeader + codestream
    }

    @Test
    fun probeReadsDimensionsAndComponentsForRawCodestreamsAndJp2WithoutDecodingPixels() {
        J2kDecoder.resetTelemetry()
        val beforeCount = J2kDecoder.telemetrySnapshot().decodeCount

        val cases = listOf(
            Triple(37, 29, 1),
            Triple(64, 48, 3),
            Triple(96, 32, 4),
        )
        for ((w, h, comp) in cases) {
            val raw = encodeSolidCodestream(width = w, height = h, components = comp)
            val rawMeta = J2kHeader.probe(raw)
            assertEquals("Raw codestream ($w x $h, c=$comp)", J2kHeader.Metadata(w, h, comp), rawMeta)

            val jp2 = wrapInJp2(raw)
            val jp2Meta = J2kHeader.probe(jp2)
            assertEquals("JP2 container ($w x $h, c=$comp)", J2kHeader.Metadata(w, h, comp), jp2Meta)

            val jp2ZeroLen = wrapInJp2(raw, zeroLengthCodestreamBox = true)
            val jp2ZeroMeta = J2kHeader.probe(jp2ZeroLen)
            assertEquals("JP2 zero-length box ($w x $h, c=$comp)", J2kHeader.Metadata(w, h, comp), jp2ZeroMeta)
        }

        assertEquals(
            "Header-only probe must not invoke pixel decoding",
            beforeCount,
            J2kDecoder.telemetrySnapshot().decodeCount,
        )
    }

    @Test
    fun probeRejectsTruncatedAndMalformedHeadersWithoutDecodingPixels() {
        J2kDecoder.resetTelemetry()
        val beforeCount = J2kDecoder.telemetrySnapshot().decodeCount

        val valid4Comp = encodeSolidCodestream(width = 32, height = 32, components = 4)

        // Empty and tiny buffers
        assertNull(J2kHeader.probe(ByteArray(0)))
        assertNull(J2kHeader.probe(byteArrayOf(0xFF.toByte(), 0x4F, 0xFF.toByte(), 0x51)))

        // Truncated before Csiz (offset 40..41)
        assertNull(J2kHeader.probe(valid4Comp.copyOf(41)))

        // Truncated inside component table (Lsiz = 38 + 4*3 = 50 -> needs 54 bytes from SOC)
        assertNull(J2kHeader.probe(valid4Comp.copyOf(42)))
        assertNull(J2kHeader.probe(valid4Comp.copyOf(53)))

        // Valid minimal slice through end of SIZ marker succeeds without tile packets
        assertEquals(J2kHeader.Metadata(32, 32, 4), J2kHeader.probe(valid4Comp.copyOf(54)))

        // Declared Lsiz smaller than 38 + csiz * 3
        val badLsiz = valid4Comp.copyOf(54)
        badLsiz[4] = 0
        badLsiz[5] = 40 // < 38 + 4*3 = 50
        assertNull(J2kHeader.probe(badLsiz))

        // Zero components (csiz == 0)
        val zeroComp = valid4Comp.copyOf(54)
        zeroComp[40] = 0
        zeroComp[41] = 0
        assertNull(J2kHeader.probe(zeroComp))

        // Truncated JP2 codestream box
        val truncatedJp2 = wrapInJp2(valid4Comp.copyOf(42))
        assertNull(J2kHeader.probe(truncatedJp2))

        assertEquals(
            "Malformed header probe must not invoke pixel decoding",
            beforeCount,
            J2kDecoder.telemetrySnapshot().decodeCount,
        )
    }
}
