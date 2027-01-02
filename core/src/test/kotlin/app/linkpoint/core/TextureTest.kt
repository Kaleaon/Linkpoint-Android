package app.linkpoint.core

import app.linkpoint.core.image.*
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class TextureTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun fixture(name: String) = File(javaClass.getResource("/j2k/$name")!!.toURI()).readBytes()

    @Test fun imageIsFlippedAndMipped() {
        // 2x2 RGB: top row red,green; bottom row blue,white.
        val img = J2kImage(2, 2, 3, byteArrayOf(-1, 0, 0, 0, -1, 0, 0, 0, -1, -1, -1, -1))
        val t = TextureOps.fromImage(img)
        assertEquals(2, t.levels.size) // 2x2 and 1x1
        // Row 0 of the texture is the bottom of the image: blue, white.
        assertArrayEquals(byteArrayOf(0, 0, -1, -1, -1, -1, -1, -1), t.levels[0].copyOfRange(0, 8))
        assertFalse(t.hasAlpha)
        assertEquals(4, t.levels[1].size)
        // Average of the four texels: R = (255+0+0+255)/4.
        assertEquals(128, t.levels[1][0].toInt() and 0xFF)
    }

    @Test fun greyAndAlphaExpand() {
        val g = TextureOps.fromImage(J2kImage(1, 1, 1, byteArrayOf(100)))
        assertArrayEquals(byteArrayOf(100, 100, 100, -1), g.levels[0])
        val a = TextureOps.fromImage(J2kImage(1, 1, 4, byteArrayOf(1, 2, 3, 7)))
        assertTrue(a.hasAlpha)
        assertEquals(7, a.levels[0][3].toInt())
    }

    @Test fun headerSizeIsReadWithoutDecoding() {
        assertEquals(61 to 37, J2kHeader.size(fixture("rev5.j2k")))
        assertNull(J2kHeader.size(byteArrayOf(1, 2, 3)))
    }

    @Test(timeout = 5_000L)
    fun headerSizeRejectsMalformedJp2BoxesAndOverflowDimensions() {
        val zeroStepBox = byteArrayOf(0, 0, 0, 1, 0x6A, 0x50, 0x20, 0x20, 0, 0, 0, 1, 0, 0, 0, 0)
        assertNull(J2kHeader.size(zeroStepBox))

        val truncatedExtBox = byteArrayOf(0, 0, 0, 1, 0x6A, 0x50, 0x20, 0x20, 0, 0, 0, 0)
        assertNull(J2kHeader.size(truncatedExtBox))

        val zeroExtLenBox = byteArrayOf(0, 0, 0, 1, 0x6A, 0x50, 0x20, 0x20, 0, 0, 0, 0, 0, 0, 0, 0)
        assertNull(J2kHeader.size(zeroExtLenBox))

        // Valid JP2 with len == 0 on the final jp2c box (extends to EOF) must still parse.
        val cs = fixture("rev5.j2k")
        val jp2Sig = byteArrayOf(0, 0, 0, 12, 0x6A, 0x50, 0x20, 0x20, 0x0D, 0x0A, 0x87.toByte(), 0x0A)
        val jp2cZeroLen = byteArrayOf(0, 0, 0, 0, 0x6A, 0x70, 0x32, 0x63) + cs
        assertEquals(61 to 37, J2kHeader.size(jp2Sig + jp2cZeroLen))

        // SIZ with xo > xsiz (unsigned) must not wrap to a positive width.
        val overflowSiz = ByteArray(48)
        overflowSiz[0] = 0xFF.toByte()
        overflowSiz[1] = 0x4F
        overflowSiz[2] = 0xFF.toByte()
        overflowSiz[3] = 0x51
        overflowSiz[11] = 64 // xsiz = 64
        overflowSiz[15] = 64 // ysiz = 64
        overflowSiz[16] = 0xFF.toByte()
        overflowSiz[17] = 0xFF.toByte()
        overflowSiz[18] = 0xFF.toByte()
        overflowSiz[19] = 0xF0.toByte()
        assertNull(J2kHeader.size(overflowSiz))
    }

    @Test fun fetcherDownloadsDecodesAndRemembersFailures() = runBlocking {
        val good = UUID.randomUUID()
        val bad = UUID.randomUUID()
        val bytes = fixture("rev5.j2k")
        val http = FakeHttp { url, _ -> if (url.contains(good.toString())) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0)) }
        val scope = liveIoTestScope()
        val f = TextureFetcher(http, scope, { "https://sim/gettexture" })
        assertTrue(f.request(good))
        assertTrue(f.request(bad))
        scope.awaitIdle(timeoutMs = 5_000L, what = "good texture and bad failure")
        val tex = f.peek(good)!!
        assertEquals(61, tex.width)
        assertEquals(37, tex.height)
        assertTrue(f.failure(bad) is java.io.IOException)
        assertEquals(listOf("https://sim/gettexture?texture_id=$good"), http.requests.map { it.first }.filter { it.contains(good.toString()) }.distinct())
        f.request(good) // already known: no second download
        assertEquals(1, http.requests.count { it.first.contains(good.toString()) })
        assertFalse(TextureFetcher(http, scope, { null }).request(good)) // no capability yet
        scope.cancel()
    }

    @Test fun fetcherDownscalesLargeTextures() = runBlocking {
        val id = UUID.randomUUID()
        val http = FakeHttp { _, _ -> HttpResponse(200, fixture("rev5.j2k")) }
        val scope = liveIoTestScope()
        val f = TextureFetcher(http, scope, { "https://sim/t" }, maxDimension = 20)
        val _ = f.request(id)
        scope.awaitIdle(timeoutMs = 5_000L, what = "downscaled texture")
        val t = f.peek(id)!!
        assertTrue("61x37 reduced to fit 20, was ${t.width}x${t.height}", maxOf(t.width, t.height) <= 20)
        scope.cancel()
    }

    @Test fun fetcherEnforcesDecodedByteBudgetAndTrimMemory() = runBlocking {
        val bytes = fixture("rev5.j2k")
        val http = FakeHttp { _, _ -> HttpResponse(200, bytes) }
        val scope = liveIoTestScope()
        // rev5.j2k is 61x37 -> ~12 KB decoded with mips; cap at 16 KB so only 1 texture fits in RAM.
        val f = TextureFetcher(
            http = http,
            scope = scope,
            capability = { "https://sim/gettexture" },
            maxDecodedCacheBytes = 16_000L,
        )
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        assertTrue(f.request(first))
        scope.awaitIdle(timeoutMs = 5_000L, what = "first texture")
        assertNotNull(f.peek(first))
        assertTrue(f.decodedFullBytes > 0L)

        assertTrue(f.request(second))
        scope.awaitIdle(timeoutMs = 5_000L, what = "second texture")
        assertNotNull(f.peek(second))
        assertNull("oldest decoded texture should be evicted once budget exceeded", f.peek(first))
        assertTrue("decodedFullBytes should stay bounded", f.decodedFullBytes <= 16_000L)

        f.trimMemory()
        assertNull(f.peek(second))
        assertEquals(0L, f.decodedFullBytes)
        assertEquals(0L, f.decodedMipBytes)
        scope.cancel()
    }

    @Test fun faceDirectionIntoMatchesFaceDirection() {
        val scratch = DoubleArray(3)
        for (face in 0 until app.linkpoint.core.env.DynamicCubemap.FACE_COUNT) {
            for (u in listOf(0.1, 0.5, 0.9)) {
                for (v in listOf(0.2, 0.5, 0.8)) {
                    val expected = app.linkpoint.core.env.DynamicCubemap.faceDirection(face, u, v)
                    app.linkpoint.core.env.DynamicCubemap.faceDirectionInto(face, u, v, scratch)
                    assertArrayEquals("face=$face u=$u v=$v", expected, scratch, 1e-12)
                }
            }
        }
    }

    // ---- sculpts --------------------------------------------------------------------------------

    /** A sphere sculpt map: rows run bottom to top in the image as stored, columns around the shape. */
    private fun sphereMap(size: Int): J2kImage {
        val d = ByteArray(size * size * 3)
        for (row in 0 until size) {
            for (col in 0 until size) {
                // Image row 0 is the TOP; sculpt rows run from the bottom up.
                val v = (size - 1 - row) / (size - 1f)
                val u = col / (size - 1f)
                val phi = (v * Math.PI).toFloat()
                val theta = (u * 2 * Math.PI).toFloat()
                val x = 0.5f * sin(phi) * cos(theta)
                val y = 0.5f * sin(phi) * sin(theta)
                val z = -0.5f * cos(phi)
                val o = (row * size + col) * 3
                d[o] = Math.round((x + 0.5f) * 255).toByte()
                d[o + 1] = Math.round((y + 0.5f) * 255).toByte()
                d[o + 2] = Math.round((z + 0.5f) * 255).toByte()
            }
        }
        return J2kImage(size, size, 3, d)
    }

    @Test fun sphereSculptIsABallWithOutwardNormals() {
        val f = Sculpt.build(sphereMap(64), 1)
        assertEquals(32 * 32, f.vertexCount)
        var worstRadius = 0f
        for (i in 0 until f.vertexCount) {
            val x = f.positions[i * 3]
            val y = f.positions[i * 3 + 1]
            val z = f.positions[i * 3 + 2]
            worstRadius = maxOf(worstRadius, abs(sqrt(x * x + y * y + z * z) - 0.5f))
            if (sqrt(x * x + y * y + z * z) > 0.3f) {
                val dot = (x * f.normals[i * 3] + y * f.normals[i * 3 + 1] + z * f.normals[i * 3 + 2]) / sqrt(x * x + y * y + z * z)
                assertTrue("normal should point outward, dot=$dot", dot > 0.8f)
            }
        }
        assertTrue("radius error $worstRadius", worstRadius < 0.03f)
        assertTrue(f.indices.size >= 30 * 31 * 6 - 200)
        assertTrue(f.indices.all { it in 0 until f.vertexCount })
    }

    @Test fun mirrorKeepsOutwardFacingAndFlipsX() {
        val a = Sculpt.build(sphereMap(64), 1)
        val m = Sculpt.build(sphereMap(64), 1 or 0x80)
        var checked = 0
        for (i in 0 until m.vertexCount) {
            val x = m.positions[i * 3]
            val y = m.positions[i * 3 + 1]
            val z = m.positions[i * 3 + 2]
            val r = sqrt(x * x + y * y + z * z)
            if (r < 0.3f) continue
            assertTrue((x * m.normals[i * 3] + y * m.normals[i * 3 + 1] + z * m.normals[i * 3 + 2]) / r > 0.8f)
            checked++
        }
        assertTrue(checked > 100)
        assertEquals(a.vertexCount, m.vertexCount)
    }

    // ---- texture entry fields ---------------------------------------------------------------------

    @Test fun textureEntryCarriesOffsetRotationAndFullbright() {
        val w = app.linkpoint.core.net.WireWriter()
        w.uuid(UUID(5, 6)).u8(0)
        w.bytes(byteArrayOf(0, 0, 0, 0)).u8(0) // colour: opaque white (inverted zeros)... alpha stored inverted too
        w.f32(2f).u8(0).f32(3f).u8(0) // repeat u, v
        w.u16(16384).u8(0) // offset u = ~0.5
        w.u16(0).u8(0) // offset v
        w.u16(8192).u8(0) // rotation = quarter turn
        w.u8(0x20).u8(0) // material: fullbright
        w.u8(0).u8(0) // media
        w.u8(51).u8(0) // glow 0.2
        val t = TextureEntry.parse(w.toByteArray())!!
        val f = t.face(0)
        assertEquals(2f, f.repeatU, 1e-4f)
        assertEquals(3f, f.repeatV, 1e-4f)
        assertEquals(0.5f, f.offsetU, 1e-3f)
        assertEquals(0f, f.offsetV, 1e-6f)
        assertEquals((Math.PI / 2).toFloat(), f.rotation, 1e-3f)
        assertTrue(f.fullbright)
        assertEquals(0.2f, f.glow, 1e-3f)
        assertTrue(f.hasTexture)
        assertFalse(FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f).hasTexture)
    }

    @Test fun textureEntrySerializeHandlesNaNFieldsLikeMathRound() {
        val nanFace = FaceAppearance(
            textureId = UUID(1, 2),
            color = floatArrayOf(Float.NaN, 0.5f, Float.NaN, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = Float.NaN,
            offsetU = Float.NaN,
            offsetV = Float.NaN,
            rotation = Float.NaN,
        )
        val encoded = TextureEntry(nanFace, emptyMap()).serialize()
        val parsed = TextureEntry.parse(encoded)!!
        val face = parsed.face(0)
        // Math.round(Float.NaN) == 0: color encodes 255 - 0 = 255 (decodes to 0f), offsets/rotation/glow encode 0.
        assertEquals(0f, face.color[0], 1e-6f)
        assertEquals(0.5f, face.color[1], 1f / 255f)
        assertEquals(0f, face.color[2], 1e-6f)
        assertEquals(1f, face.color[3], 1e-6f)
        assertEquals(0f, face.offsetU, 1e-6f)
        assertEquals(0f, face.offsetV, 1e-6f)
        assertEquals(0f, face.rotation, 1e-6f)
        assertEquals(0f, face.glow, 1e-6f)
    }

    @Test fun updateMaxDimensionClampsAndReconcilesCachesWithoutExtraHttp() = runBlocking {
        val tempDir = java.nio.file.Files.createTempDirectory("linkpoint-tex-cap-test").toFile()
        val scope = liveIoTestScope()
        try {
            val diskCache = app.linkpoint.core.cache.DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
            val id = UUID.randomUUID()
            var httpCalls = 0
            val http = FakeHttp { _, _ ->
                httpCalls++
                HttpResponse(200, checker128)
            }
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim/gettexture" },
                maxDimension = 64,
                diskCache = diskCache,
            )

            // Clamping bounds: [32, min(1024, hardwareMaxDimension)]
            fetcher.updateMaxDimension(8)
            assertEquals(32, fetcher.maxDimension)
            fetcher.updateMaxDimension(4096)
            assertEquals(1024, fetcher.maxDimension)
            fetcher.updateHardwareMaxDimension(256)
            assertEquals(256, fetcher.maxDimension)
            fetcher.updateMaxDimension(1024)
            assertEquals(256, fetcher.maxDimension)
            fetcher.updateHardwareMaxDimension(2048)
            assertEquals(1024, fetcher.maxDimension)

            // Decode at 64px first, then raise to 128px and verify upgrade from disk cache with 0 extra HTTP calls.
            fetcher.updateMaxDimension(64)
            assertTrue(fetcher.request(id))
            scope.awaitIdle(timeoutMs = 5_000L, what = "initial 64px decode")
            val first = fetcher.peek(id)!!
            assertTrue("Expected <= 64px, got ${first.width}x${first.height}", maxOf(first.width, first.height) <= 64)
            assertEquals(1, httpCalls)

            fetcher.updateMaxDimension(128)
            assertNull("requestedTargets below raised cap must be cleared", fetcher.requestedTargetDimension(id))
            assertTrue(fetcher.request(id))
            scope.awaitIdle(timeoutMs = 5_000L, what = "upgraded 128px decode")
            val upgraded = fetcher.peek(id)!!
            assertEquals(128, maxOf(upgraded.width, upgraded.height))
            assertEquals("Upgrading from cached J2K must not issue extra HTTP calls", 1, httpCalls)

            // Lowering cap evicts oversized fullCache entry and allows re-decoding at lower cap with 0 extra HTTP calls.
            fetcher.updateMaxDimension(32)
            assertNull("Oversized entry must be evicted when cap is lowered", fetcher.peek(id))
            assertTrue(fetcher.request(id))
            scope.awaitIdle(timeoutMs = 5_000L, what = "lowered 32px decode")
            val lowered = fetcher.peek(id)!!
            assertTrue("Expected <= 32px, got ${lowered.width}x${lowered.height}", maxOf(lowered.width, lowered.height) <= 32)
            assertEquals("Re-decoding at lowered cap from disk cache must not hit HTTP", 1, httpCalls)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test fun capIncreaseReDecodesCompletedFullCacheEntryFromDiskCache() = runBlocking {
        val tempDir = java.nio.file.Files.createTempDirectory("linkpoint-tex-cap-upgrade-test").toFile()
        val scope = liveIoTestScope()
        try {
            val diskCache = app.linkpoint.core.cache.DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
            val id = UUID.randomUUID()
            var httpCalls = 0
            val http = FakeHttp { _, _ ->
                httpCalls++
                HttpResponse(200, checker128)
            }
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim/gettexture" },
                maxDimension = 64,
                diskCache = diskCache,
            )

            // Decode at the initial 64px cap: completes as a non-preview fullCache entry with targetMaxDimension=64.
            assertTrue(fetcher.requestForDistance(id, targetMaxDimension = 64))
            scope.awaitIdle(timeoutMs = 5_000L, what = "initial 64px fullCache decode")
            val initial = fetcher.peek(id)!!
            assertFalse("Initial decode at active cap must not be marked as preview mip", initial.isPreviewMip)
            assertEquals(64, initial.targetMaxDimension)
            assertEquals(64, maxOf(initial.width, initial.height))
            assertEquals(1, httpCalls)

            // Raise the cap to 128px: reconcileCachesForCapChange() retains the 64px fullCache entry,
            // so requestForDistance() must still re-decode from cached raw J2K bytes without extra HTTP.
            fetcher.updateMaxDimension(128)
            assertTrue(fetcher.requestForDistance(id, targetMaxDimension = 128))
            scope.awaitIdle(timeoutMs = 5_000L, what = "cap-increase 128px re-decode")
            val upgraded = fetcher.peek(id)!!
            assertFalse(upgraded.isPreviewMip)
            assertEquals(128, upgraded.targetMaxDimension)
            assertEquals(128, maxOf(upgraded.width, upgraded.height))
            assertEquals("Cap-increase re-decode must reuse cached raw J2K bytes", 1, httpCalls)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test fun srgbMipChainAveragesCheckerboardNear188ForRgba8AndRgb565() {
        // 2x2 checkerboard of black (0,0,0,255) and white (255,255,255,255):
        // linear average is 0.5 -> sRGB ~188 (not linear byte average 128).
        val checker = byteArrayOf(
            0x00, 0x00, 0x00, 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0x00, 0xFF.toByte(),
        )

        val rgbaMips = TextureOps.buildSrgbMipChain(checker, w = 2, h = 2, flipSourceVertically = false, packRgb565 = false)
        assertEquals(2, rgbaMips.size)
        assertEquals(16, rgbaMips[0].size)
        assertEquals(4, rgbaMips[1].size)
        val r = rgbaMips[1][0].toInt() and 0xFF
        val g = rgbaMips[1][1].toInt() and 0xFF
        val b = rgbaMips[1][2].toInt() and 0xFF
        val a = rgbaMips[1][3].toInt() and 0xFF
        assertTrue("Expected sRGB R near 188, was $r", r in 186..190)
        assertTrue("Expected sRGB G near 188, was $g", g in 186..190)
        assertTrue("Expected sRGB B near 188, was $b", b in 186..190)
        assertEquals(255, a)

        val rgb565Mips = TextureOps.buildSrgbMipChain(checker, w = 2, h = 2, flipSourceVertically = false, packRgb565 = true)
        assertEquals(2, rgb565Mips.size)
        assertEquals(8, rgb565Mips[0].size)
        assertEquals(2, rgb565Mips[1].size)
        val packed = java.nio.ByteBuffer.wrap(rgb565Mips[1]).order(java.nio.ByteOrder.nativeOrder()).short.toInt() and 0xFFFF
        val r5Expanded = ((packed ushr 11) and 0x1F) * 255 / 31
        val g6Expanded = ((packed ushr 5) and 0x3F) * 255 / 63
        val b5Expanded = (packed and 0x1F) * 255 / 31
        assertTrue("Expected RGB565 R near 188, was $r5Expanded", r5Expanded in 184..194)
        assertTrue("Expected RGB565 G near 188, was $g6Expanded", g6Expanded in 184..194)
        assertTrue("Expected RGB565 B near 188, was $b5Expanded", b5Expanded in 184..194)
    }

    @Test fun srgbMipChainFlipsBottomUpSourceAndPreservesLinearAlpha() {
        // 2x2 bottom-up opaque RGBA8:
        // row 0 (bottom): red alpha=255, red alpha=255
        // row 1 (top): blue alpha=255, blue alpha=255
        val bottomUp = byteArrayOf(
            0xFF.toByte(), 0x00, 0x00, 0xFF.toByte(),
            0xFF.toByte(), 0x00, 0x00, 0xFF.toByte(),
            0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(),
        )
        val mips = TextureOps.buildSrgbMipChain(bottomUp, w = 2, h = 2, flipSourceVertically = true, packRgb565 = false)
        assertEquals(2, mips.size)
        // Level 0 top row (y=0) must be blue (from bottom-up row 1).
        assertEquals(0, mips[0][0].toInt() and 0xFF)
        assertEquals(255, mips[0][2].toInt() and 0xFF)
        assertEquals(255, mips[0][3].toInt() and 0xFF)
        // Level 0 bottom row (y=1) must be red (from bottom-up row 0).
        assertEquals(255, mips[0][8].toInt() and 0xFF)
        assertEquals(0, mips[0][10].toInt() and 0xFF)
        assertEquals(255, mips[0][11].toInt() and 0xFF)
        // Level 1: R and B each average linear 0.5 -> sRGB ~188, while alpha stays 255.
        assertTrue((mips[1][0].toInt() and 0xFF) in 186..190)
        assertEquals(0, mips[1][1].toInt() and 0xFF)
        assertTrue((mips[1][2].toInt() and 0xFF) in 186..190)
        assertEquals(255, mips[1][3].toInt() and 0xFF)
        // Original bottom-up array must remain untouched.
        assertEquals(255, bottomUp[0].toInt() and 0xFF)

        // Blend/default mode with transparent red + opaque blue keeps linear alpha 128 without red bleed.
        val blendBottomUp = byteArrayOf(
            0xFF.toByte(), 0x00, 0x00, 0x00,
            0xFF.toByte(), 0x00, 0x00, 0x00,
            0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(),
        )
        val blendMips = TextureOps.buildSrgbMipChain(
            blendBottomUp,
            w = 2,
            h = 2,
            flipSourceVertically = true,
            packRgb565 = false,
        )
        assertEquals(0, blendMips[1][0].toInt() and 0xFF)
        assertEquals(0, blendMips[1][1].toInt() and 0xFF)
        assertEquals(255, blendMips[1][2].toInt() and 0xFF)
        assertEquals(128, blendMips[1][3].toInt() and 0xFF)
    }

    @Test fun srgbMipChainPreventsAlphaBleedAndHandlesAllZeroAlphaFallback() {
        // 2x2: one opaque green (0, 255, 0, 255) + three transparent black (0, 0, 0, 0) -> pure green (0, 255, 0).
        val greenWithBlackBorder = byteArrayOf(
            0x00, 0xFF.toByte(), 0x00, 0xFF.toByte(),
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
        )
        val bleedMips = TextureOps.buildSrgbMipChain(greenWithBlackBorder, w = 2, h = 2)
        assertEquals(2, bleedMips.size)
        assertEquals(0, bleedMips[1][0].toInt() and 0xFF)
        assertEquals(255, bleedMips[1][1].toInt() and 0xFF)
        assertEquals(0, bleedMips[1][2].toInt() and 0xFF)
        assertEquals(64, bleedMips[1][3].toInt() and 0xFF)

        // 2x2: all four pixels have alpha == 0 -> unweighted linear-light fallback (~188) without division by zero.
        val allZeroAlpha = byteArrayOf(
            0x00, 0x00, 0x00, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00,
            0x00, 0x00, 0x00, 0x00,
        )
        val zeroMips = TextureOps.buildSrgbMipChain(allZeroAlpha, w = 2, h = 2)
        assertEquals(2, zeroMips.size)
        for (k in 0..2) {
            val v = zeroMips[1][k].toInt() and 0xFF
            assertTrue("Expected all-zero alpha fallback channel $k near 188, got $v", v in 186..190)
        }
        assertEquals(0, zeroMips[1][3].toInt() and 0xFF)
    }

    @Test fun srgbMipChainPreservesCutoutAlphaCoverageWhenEnabled() {
        // 32x32 anti-aliased radial leaf cutout surrounded by transparent black (0, 0, 0, 0).
        val w = 32
        val h = 32
        val rgba = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x + 0.5f) - 16.0f
                val dy = (y + 0.5f) - 16.0f
                val dist = sqrt(dx * dx + dy * dy)
                val t = ((14.0f - dist) / 6.0f).coerceIn(0f, 1f)
                val alpha = (t * 255.0f).roundToInt().coerceIn(0, 255)
                val o = (y * w + x) * 4
                if (alpha > 0) {
                    rgba[o] = 0
                    rgba[o + 1] = 0xFF.toByte()
                    rgba[o + 2] = 0
                    rgba[o + 3] = alpha.toByte()
                }
            }
        }

        val targetCoverage = TextureOps.computeAlphaCoverage(rgba, w, h)
        assertTrue("Expected partial cutout coverage, got $targetCoverage", targetCoverage in 0.25f..0.65f)

        val maskMips = TextureOps.buildSrgbMipChain(
            rgba = rgba,
            w = w,
            h = h,
            preserveAlphaCoverage = true,
        )
        assertEquals(6, maskMips.size)
        val mip1Cov = TextureOps.computeAlphaCoverage(maskMips[1], 16, 16)
        val mip2Cov = TextureOps.computeAlphaCoverage(maskMips[2], 8, 8)
        assertTrue("Expected mip 1 coverage near $targetCoverage, got $mip1Cov", abs(mip1Cov - targetCoverage) <= 0.05f)
        assertTrue("Expected mip 2 coverage near $targetCoverage, got $mip2Cov", abs(mip2Cov - targetCoverage) <= 0.06f)

        // Verify RGB stayed pure green on every non-zero-alpha texel in mip 1.
        for (i in 0 until 16 * 16) {
            if ((maskMips[1][i * 4 + 3].toInt() and 0xFF) > 0) {
                assertEquals(0, maskMips[1][i * 4].toInt() and 0xFF)
                assertEquals(255, maskMips[1][i * 4 + 1].toInt() and 0xFF)
                assertEquals(0, maskMips[1][i * 4 + 2].toInt() and 0xFF)
            }
        }

        // TextureOps.mipChain with SRGB_COLOR_ALPHA_MASK must match buildSrgbMipChain(preserveAlphaCoverage = true).
        val dispatchedMaskMips = TextureOps.mipChain(rgba, w, h, usage = TextureUsage.SRGB_COLOR_ALPHA_MASK)
        assertEquals(maskMips.size, dispatchedMaskMips.size)
        for (level in maskMips.indices) {
            assertArrayEquals(maskMips[level], dispatchedMaskMips[level])
        }
    }

    @Test fun flipRgbaVerticalFlipsActivePrefixForOversizedBuffer() {
        // 2x2 bottom-up RGBA8 (16 bytes) followed by 8 trailing padding bytes.
        val oversized = byteArrayOf(
            0xFF.toByte(), 0x00, 0x00, 0xFF.toByte(),
            0xFF.toByte(), 0x00, 0x00, 0xFF.toByte(),
            0x00, 0xFF.toByte(), 0x00, 0xFF.toByte(),
            0x00, 0xFF.toByte(), 0x00, 0xFF.toByte(),
            0x7F, 0x7F, 0x7F, 0x7F,
            0x7F, 0x7F, 0x7F, 0x7F,
        )
        val flipped = TextureOps.flipRgbaVertical(oversized, w = 2, h = 2)
        assertEquals(16, flipped.size)
        // Top row (y=0) must be green (from row 1).
        assertEquals(0, flipped[0].toInt() and 0xFF)
        assertEquals(255, flipped[1].toInt() and 0xFF)
        // Bottom row (y=1) must be red (from row 0).
        assertEquals(255, flipped[8].toInt() and 0xFF)
        assertEquals(0, flipped[9].toInt() and 0xFF)

        // Single-row oversized buffer returns only the active prefix.
        val singleRow = TextureOps.flipRgbaVertical(oversized, w = 2, h = 1)
        assertEquals(8, singleRow.size)
        assertEquals(255, singleRow[0].toInt() and 0xFF)
    }

    @Test fun mipChainAndFromImageDispatchByTextureUsageAsRgba8() {
        // 2x2 opaque black/white checkerboard (alpha = 255) for pure linear-light sRGB gamma averaging.
        val opaqueCheckerRgba = byteArrayOf(
            0x00, 0x00, 0x00, 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0x00, 0xFF.toByte(),
        )
        // 2x2 black/white checkerboard with alpha 0 and 255 for linear data averaging.
        val checkerRgba = byteArrayOf(
            0x00, 0x00, 0x00, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0x00, 0x00,
        )

        val srgbMips = TextureOps.mipChain(opaqueCheckerRgba, w = 2, h = 2, usage = TextureUsage.SRGB_COLOR)
        assertEquals(2, srgbMips.size)
        assertEquals(16, srgbMips[0].size)
        assertEquals(4, srgbMips[1].size)
        assertArrayEquals(opaqueCheckerRgba, srgbMips[0])
        for (k in 0..2) {
            val v = srgbMips[1][k].toInt() and 0xFF
            assertTrue("Expected SRGB_COLOR mip channel $k near 188, got $v", v in 186..190)
        }
        assertEquals(255, srgbMips[1][3].toInt() and 0xFF)

        val linearMips = TextureOps.mipChain(checkerRgba, w = 2, h = 2, usage = TextureUsage.LINEAR_DATA)
        assertEquals(2, linearMips.size)
        assertEquals(4, linearMips[1].size)
        for (k in 0..3) {
            assertEquals(128, linearMips[1][k].toInt() and 0xFF)
        }

        // Tangent-space normals: (+0.6, 0, +0.8, 100) and (-0.6, 0, +0.8, 200) -> renormalized (0, 0, 1, 150) as RGBA8.
        fun encodeChannel(v: Float): Byte = ((v * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255).toByte()
        val posX = byteArrayOf(encodeChannel(0.6f), encodeChannel(0f), encodeChannel(0.8f), 100.toByte())
        val negX = byteArrayOf(encodeChannel(-0.6f), encodeChannel(0f), encodeChannel(0.8f), 200.toByte())
        val normalRgba = posX + negX + posX + negX

        val normalMips = TextureOps.mipChain(normalRgba, w = 2, h = 2, usage = TextureUsage.TANGENT_NORMAL)
        assertEquals(2, normalMips.size)
        assertEquals(16, normalMips[0].size)
        assertEquals(4, normalMips[1].size)
        val nx = (normalMips[1][0].toInt() and 0xFF) / 255f * 2f - 1f
        val ny = (normalMips[1][1].toInt() and 0xFF) / 255f * 2f - 1f
        val nz = (normalMips[1][2].toInt() and 0xFF) / 255f * 2f - 1f
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        assertTrue("Expected unit-length normal mip, got $len", abs(len - 1f) < 0.02f)
        assertTrue("Expected renormalized nz > 0.98, got $nz", nz > 0.98f)
        assertEquals(150, normalMips[1][3].toInt() and 0xFF)

        // Zero-dimension inputs stay consistent across all usages.
        val empty = ByteArray(0)
        for (usage in listOf(TextureUsage.LINEAR_DATA, TextureUsage.SRGB_COLOR, TextureUsage.TANGENT_NORMAL)) {
            val zeroMips = TextureOps.mipChain(empty, w = 0, h = 0, usage = usage)
            assertEquals(1, zeroMips.size)
            assertSame(empty, zeroMips[0])
        }

        // TextureOps.fromImage dispatches CPU mip chains according to usage while keeping 4-channel RGBA8.
        val srgbFromImg = TextureOps.fromImage(
            img = J2kImage(2, 2, 4, opaqueCheckerRgba),
            generateCpuMipChain = true,
            usage = TextureUsage.SRGB_COLOR,
        )
        assertEquals(TextureUsage.SRGB_COLOR, srgbFromImg.usage)
        assertEquals(2, srgbFromImg.levels.size)
        assertEquals(4, srgbFromImg.levels[1].size)
        for (k in 0..2) {
            val v = srgbFromImg.levels[1][k].toInt() and 0xFF
            assertTrue("Expected fromImage SRGB_COLOR mip channel $k near 188, got $v", v in 186..190)
        }
        assertEquals(255, srgbFromImg.levels[1][3].toInt() and 0xFF)

        val normalFromImg = TextureOps.fromImage(
            img = J2kImage(2, 2, 4, normalRgba),
            generateCpuMipChain = true,
            usage = TextureUsage.TANGENT_NORMAL,
        )
        assertEquals(TextureUsage.TANGENT_NORMAL, normalFromImg.usage)
        assertEquals(2, normalFromImg.levels.size)
        assertEquals(16, normalFromImg.levels[0].size)
        assertEquals(4, normalFromImg.levels[1].size)
        val fromNz = (normalFromImg.levels[1][2].toInt() and 0xFF) / 255f * 2f - 1f
        assertTrue("Expected fromImage TANGENT_NORMAL mip nz > 0.98, got $fromNz", fromNz > 0.98f)
        assertEquals(150, normalFromImg.levels[1][3].toInt() and 0xFF)

        val linearFromImg = TextureOps.fromImage(
            img = J2kImage(2, 2, 4, checkerRgba),
            generateCpuMipChain = true,
            usage = TextureUsage.LINEAR_DATA,
        )
        assertEquals(TextureUsage.LINEAR_DATA, linearFromImg.usage)
        assertEquals(2, linearFromImg.levels.size)
        for (k in 0..3) {
            assertEquals(128, linearFromImg.levels[1][k].toInt() and 0xFF)
        }
    }
}
