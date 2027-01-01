package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.OrmRepackCache
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.OrmRepackResult
import app.linkpoint.viewer.world.shared.canRepackOrm
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.packOrmRgba
import app.linkpoint.viewer.world.shared.resolveProgressiveOrm
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OrmRepackerAndFl2RoutingTest {

    private fun makeRgbaTexture(
        width: Int,
        height: Int,
        isTopDown: Boolean = false,
        fill: (x: Int, y: Int) -> IntArray,
    ): TextureData {
        val pixels = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val rgba = fill(x, y)
                val off = (y * width + x) * 4
                pixels[off] = rgba[0].toByte()
                pixels[off + 1] = rgba[1].toByte()
                pixels[off + 2] = rgba[2].toByte()
                pixels[off + 3] = rgba[3].toByte()
            }
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = listOf(pixels),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = maxOf(width, height),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = isTopDown,
        )
    }

    @Test
    fun packOrmRgbaCombinesOcclusionRWithMetallicRoughnessGBAndBuildsMipChain() {
        val mr = makeRgbaTexture(2, 2) { x, y ->
            // R ignored (noise 17), G = roughness, B = metallic, A ignored
            intArrayOf(17, 40 + x * 20, 120 + y * 40, 200)
        }
        val occ = makeRgbaTexture(2, 2) { x, y ->
            // R = occlusion, G/B/A ignored
            intArrayOf(80 + x * 40 + y * 20, 99, 55, 123)
        }
        val sharedXform = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 3f)

        val result = packOrmRgba(
            mrData = mr,
            occlusionData = occ,
            mrTransform = sharedXform,
            occlusionTransform = sharedXform,
            maxDimension = 1024,
            generateMipChain = true,
        )
        assertNotNull("packOrmRgba must succeed for valid RGBA8 inputs", result)
        val packed = result!!
        assertEquals(2, packed.data.width)
        assertEquals(2, packed.data.height)
        assertEquals(TexturePixelFormat.RGBA8, packed.data.pixelFormat)
        assertEquals(TextureUsage.LINEAR_DATA, packed.data.usage)
        assertFalse(packed.data.isTopDown)
        assertEquals(sharedXform, packed.outputTransform)
        assertEquals("2x2 image should produce 2 mip levels (2x2 and 1x1)", 2, packed.data.levels.size)

        val base = packed.data.levels[0]
        for (y in 0 until 2) {
            for (x in 0 until 2) {
                val off = (y * 2 + x) * 4
                assertEquals("R must come from occlusion.r", 80 + x * 40 + y * 20, base[off].toInt() and 0xFF)
                assertEquals("G must come from mr.g", 40 + x * 20, base[off + 1].toInt() and 0xFF)
                assertEquals("B must come from mr.b", 120 + y * 40, base[off + 2].toInt() and 0xFF)
                assertEquals("A must be 255", 255, base[off + 3].toInt() and 0xFF)
            }
        }

        // Mip 1 (1x1) is the rounded 2x2 box average of base pixels:
        // R: (80 + 120 + 100 + 140 + 2) / 4 = 110
        // G: (40 + 60 + 40 + 60 + 2) / 4 = 50
        // B: (120 + 120 + 160 + 160 + 2) / 4 = 140
        val mip1 = packed.data.levels[1]
        assertEquals(4, mip1.size)
        assertEquals(110, mip1[0].toInt() and 0xFF)
        assertEquals(50, mip1[1].toInt() and 0xFF)
        assertEquals(140, mip1[2].toInt() and 0xFF)
        assertEquals(255, mip1[3].toInt() and 0xFF)
    }

    @Test
    fun packOrmRgbaResamplesSmallerOcclusionOntoLargerMrDimensions() {
        val mr = makeRgbaTexture(4, 4) { x, y ->
            intArrayOf(0, 30 + x * 10, 100 + y * 15, 255)
        }
        val occ = makeRgbaTexture(2, 2) { x, _ ->
            // Left column 60, right column 180
            intArrayOf(if (x == 0) 60 else 180, 0, 0, 255)
        }

        val packed = packOrmRgba(mr, occ, generateMipChain = false)
        assertNotNull(packed)
        assertEquals(4, packed!!.data.width)
        assertEquals(4, packed.data.height)

        val base = packed.data.levels[0]
        // Exact MR channels preserved on all 4x4 texels
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val off = (y * 4 + x) * 4
                assertEquals(30 + x * 10, base[off + 1].toInt() and 0xFF)
                assertEquals(100 + y * 15, base[off + 2].toInt() and 0xFF)
                assertEquals(255, base[off + 3].toInt() and 0xFF)
            }
        }
        // Bilinearly upsampled occlusion: x=0/x=1 are closer to left column (60), x=2/x=3 closer to right (180)
        val rLeft = base[0].toInt() and 0xFF
        val rRight = base[2 * 4].toInt() and 0xFF
        assertTrue("Expected left occlusion ($rLeft) < right occlusion ($rRight)", rLeft < rRight)
        assertTrue("Expected upsampled occlusion in [60, 180]", rLeft in 60..120 && rRight in 120..180)
    }

    @Test
    fun packOrmRgbaResamplesSmallerMrOntoLargerOcclusionAndClampsMaxDimension() {
        val mr = makeRgbaTexture(2, 2) { _, _ -> intArrayOf(0, 128, 64, 255) }
        val occ = makeRgbaTexture(8, 4) { _, _ -> intArrayOf(210, 0, 0, 255) }

        val packed = packOrmRgba(mr, occ, maxDimension = 4, generateMipChain = false)
        assertNotNull(packed)
        assertEquals(4, packed!!.data.width)
        assertEquals(2, packed.data.height)

        val base = packed.data.levels[0]
        for (p in 0 until 4 * 2) {
            val off = p * 4
            assertEquals(210, base[off].toInt() and 0xFF)
            assertEquals(128, base[off + 1].toInt() and 0xFF)
            assertEquals(64, base[off + 2].toInt() and 0xFF)
            assertEquals(255, base[off + 3].toInt() and 0xFF)
        }
    }

    @Test
    fun packOrmRgbaFlipsTopDownSourceToBottomUpOutput() {
        val mr = makeRgbaTexture(1, 2, isTopDown = true) { _, y ->
            // Top-down row 0 -> bottom-up row 1 (v=0.75), top-down row 1 -> bottom-up row 0 (v=0.25)
            intArrayOf(0, if (y == 0) 200 else 50, 100, 255)
        }
        val occ = makeRgbaTexture(1, 2, isTopDown = false) { _, y ->
            intArrayOf(if (y == 0) 90 else 190, 0, 0, 255)
        }

        val packed = packOrmRgba(mr, occ, generateMipChain = false)!!
        assertFalse(packed.data.isTopDown)
        val base = packed.data.levels[0]
        // Bottom row (y=0): occ row 0 = 90, mr top-down row 1 = 50
        assertEquals(90, base[0].toInt() and 0xFF)
        assertEquals(50, base[1].toInt() and 0xFF)
        // Top row (y=1): occ row 1 = 190, mr top-down row 0 = 200
        assertEquals(190, base[4].toInt() and 0xFF)
        assertEquals(200, base[5].toInt() and 0xFF)
    }

    @Test
    fun resolveProgressiveOrmGatesOnMatchingTransformsAndRoutesToPackedMrRMode() {
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val sharedXform = TextureTransform(scaleU = 2f, scaleV = 2f)
        val diffXform = TextureTransform(offsetU = 0.5f, scaleU = 2f, scaleV = 2f)

        assertTrue(canRepackOrm(TextureTransform(), TextureTransform()))
        assertTrue(canRepackOrm(sharedXform, sharedXform))
        assertFalse(canRepackOrm(sharedXform, diffXform))

        // Ready packed ORM -> binds packed texture to both MR and occlusion slots
        val ready = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = sharedXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = "packedOrmTex",
            packedTransform = sharedXform,
        )
        assertTrue(ready.usingPackedOrm)
        assertFalse(ready.needsPacking)
        assertEquals("packedOrmTex", ready.mrTexture)
        assertEquals("packedOrmTex", ready.occlusionTexture)
        assertEquals(sharedXform, ready.occlusionTransform)

        // Verify LitMaterial.resolveOcclusionMode selects OCCLUSION_MODE_PACKED_MR_R
        val occMode = LitMaterial.resolveOcclusionMode(
            hasLegacySpecular = false,
            occlusionStrength = 1f,
            mrNative = 42L,
            khrMr = sharedXform,
            occlusionNative = 42L,
            khrOcclusion = ready.occlusionTransform,
        )
        assertEquals(LitMaterial.OCCLUSION_MODE_PACKED_MR_R, occMode, 0f)
        assertEquals(LitMaterial.OCCLUSION_MODE_PACKED_ORM, LitMaterial.OCCLUSION_MODE_PACKED_MR_R, 0f)

        // Pending packed ORM -> keeps separate textures and signals needsPacking
        val pending = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = sharedXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = null,
            packedTransform = null,
        )
        assertFalse(pending.usingPackedOrm)
        assertTrue(pending.needsPacking)
        assertEquals("mrTex", pending.mrTexture)
        assertEquals("occTex", pending.occlusionTexture)

        // Mismatched UV transform -> eligible for ORM repacking with baked identity transform
        val mismatchedPending = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = diffXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = null,
            packedTransform = null,
        )
        assertFalse(mismatchedPending.usingPackedOrm)
        assertTrue(mismatchedPending.needsPacking)
        assertEquals("mrTex", mismatchedPending.mrTexture)
        assertEquals("occTex", mismatchedPending.occlusionTexture)

        val mismatchedReady = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = diffXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = "packedOrmTex",
            packedTransform = null,
        )
        assertTrue(mismatchedReady.usingPackedOrm)
        assertFalse(mismatchedReady.needsPacking)
        assertEquals("packedOrmTex", mismatchedReady.mrTexture)
        assertEquals("packedOrmTex", mismatchedReady.occlusionTexture)
        assertEquals(TextureTransform(), mismatchedReady.occlusionTransform)

        // Already-packed same UUID with matching transforms -> not eligible
        val alreadyPacked = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = mrId,
            occlusionTransform = sharedXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "mrTex",
            packedOrmTexture = "packedOrmTex",
            packedTransform = sharedXform,
        )
        assertFalse(alreadyPacked.usingPackedOrm)
        assertFalse(alreadyPacked.needsPacking)

        // Zero occlusion strength or missing occlusion UUID -> not eligible
        val zeroStrength = resolveProgressiveOrm(
            mrTextureId = null,
            mrTransform = TextureTransform(),
            occlusionTextureId = occId,
            occlusionTransform = diffXform,
            occlusionStrength = 0f,
            mrTexture = null,
            occlusionTexture = "occTex",
            packedOrmTexture = "packedOrmTex",
            packedTransform = diffXform,
        )
        assertFalse(zeroStrength.usingPackedOrm)
        assertFalse(zeroStrength.needsPacking)
    }

    @Test
    fun packOrmRgbaStandaloneOcclusionPacksNeutralRoughnessAndMetallicWithPreservedTransform() {
        val occXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val occ = makeRgbaTexture(2, 2) { x, y ->
            intArrayOf(50 + x * 40 + y * 80, 12, 34, 99)
        }

        // Fast path: bottom-up exact dimensions
        val packed = packOrmRgba(
            mrData = null,
            occlusionData = occ,
            mrTransform = TextureTransform(scaleU = 5f),
            occlusionTransform = occXform,
            maxDimension = 1024,
            generateMipChain = true,
        )
        assertNotNull(packed)
        assertEquals(2, packed!!.data.width)
        assertEquals(2, packed.data.height)
        assertEquals(occXform, packed.outputTransform)
        assertFalse(packed.data.isTopDown)
        val base = packed.data.levels[0]
        for (y in 0 until 2) {
            for (x in 0 until 2) {
                val off = (y * 2 + x) * 4
                assertEquals(50 + x * 40 + y * 80, base[off].toInt() and 0xFF)
                assertEquals("Standalone occlusion must write G=255 (neutral roughness multiplier)", 255, base[off + 1].toInt() and 0xFF)
                assertEquals("Standalone occlusion must write B=255 (neutral metallic multiplier)", 255, base[off + 2].toInt() and 0xFF)
                assertEquals("Standalone occlusion must write A=255", 255, base[off + 3].toInt() and 0xFF)
            }
        }

        // Resample path: top-down standalone occlusion flipped to bottom-up
        val topDownOcc = makeRgbaTexture(1, 2, isTopDown = true) { _, y ->
            intArrayOf(if (y == 0) 200 else 60, 0, 0, 255)
        }
        val flipped = packOrmRgba(
            mrData = null,
            occlusionData = topDownOcc,
            occlusionTransform = occXform,
            generateMipChain = false,
        )!!
        assertEquals(occXform, flipped.outputTransform)
        val flippedBase = flipped.data.levels[0]
        assertEquals(60, flippedBase[0].toInt() and 0xFF)
        assertEquals(255, flippedBase[1].toInt() and 0xFF)
        assertEquals(255, flippedBase[2].toInt() and 0xFF)
        assertEquals(200, flippedBase[4].toInt() and 0xFF)
        assertEquals(255, flippedBase[5].toInt() and 0xFF)
        assertEquals(255, flippedBase[6].toInt() and 0xFF)

        // Standalone progressive routing preserves occlusionTransform and routes to OCCLUSION_MODE_PACKED_ORM
        val occId = UUID.randomUUID()
        val standaloneSelection = resolveProgressiveOrm(
            mrTextureId = null,
            mrTransform = TextureTransform(),
            occlusionTextureId = occId,
            occlusionTransform = occXform,
            occlusionStrength = 0.75f,
            mrTexture = null,
            occlusionTexture = "occTex",
            packedOrmTexture = "packedStandaloneOrm",
            packedTransform = packed.outputTransform,
        )
        assertTrue(standaloneSelection.usingPackedOrm)
        assertFalse(standaloneSelection.needsPacking)
        assertEquals("packedStandaloneOrm", standaloneSelection.mrTexture)
        assertEquals("packedStandaloneOrm", standaloneSelection.occlusionTexture)
        assertEquals(occXform, standaloneSelection.occlusionTransform)
        val occMode = LitMaterial.resolveOcclusionMode(
            hasLegacySpecular = false,
            occlusionStrength = 0.75f,
            mrNative = 77L,
            khrMr = standaloneSelection.occlusionTransform,
            occlusionNative = 77L,
            khrOcclusion = standaloneSelection.occlusionTransform,
        )
        assertEquals(LitMaterial.OCCLUSION_MODE_PACKED_ORM, occMode, 0f)
    }

    @Test
    fun packOrmRgbaBakesMismatchedKhrTransformsIntoIdentityOutput() {
        // 2x1 MR: left (u < 0.5) has G=40, B=80; right (u >= 0.5) has G=200, B=240
        val mr = makeRgbaTexture(2, 1) { x, _ ->
            if (x == 0) intArrayOf(0, 40, 80, 255) else intArrayOf(0, 200, 240, 255)
        }
        // 2x1 Occlusion: left has R=30, right has R=210
        val occ = makeRgbaTexture(2, 1) { x, _ ->
            if (x == 0) intArrayOf(30, 0, 0, 255) else intArrayOf(210, 0, 0, 255)
        }
        val mrXform = TextureTransform()
        val occXform = TextureTransform(offsetU = 0.5f)

        val packed = packOrmRgba(
            mrData = mr,
            occlusionData = occ,
            mrTransform = mrXform,
            occlusionTransform = occXform,
            generateMipChain = false,
        )
        assertNotNull(packed)
        assertEquals("Mismatched transforms must bake into identity outputTransform", TextureTransform(), packed!!.outputTransform)
        val base = packed.data.levels[0]
        // x=0 (u=0.25): MR sampled at u=0.25 (left: G=40, B=80), Occ sampled at u=0.75 (right: R=210)
        assertEquals(210, base[0].toInt() and 0xFF)
        assertEquals(40, base[1].toInt() and 0xFF)
        assertEquals(80, base[2].toInt() and 0xFF)
        assertEquals(255, base[3].toInt() and 0xFF)
        // x=1 (u=0.75): MR sampled at u=0.75 (right: G=200, B=240), Occ sampled at u=1.25 -> 0.25 (left: R=30)
        assertEquals(30, base[4].toInt() and 0xFF)
        assertEquals(200, base[5].toInt() and 0xFF)
        assertEquals(240, base[6].toInt() and 0xFF)
        assertEquals(255, base[7].toInt() and 0xFF)
    }

    @Test
    fun resolveProgressiveOrmAndPackOrmRgbaSupportSameUuidWithMismatchedTransforms() {
        val sharedId = UUID.randomUUID()
        val mrXform = TextureTransform()
        val occXform = TextureTransform(offsetU = 0.5f)
        val sharedTex = makeRgbaTexture(2, 1) { x, _ ->
            if (x == 0) intArrayOf(60, 100, 140, 255) else intArrayOf(180, 20, 220, 255)
        }

        val packed = packOrmRgba(
            mrData = sharedTex,
            occlusionData = sharedTex,
            mrTransform = mrXform,
            occlusionTransform = occXform,
            generateMipChain = false,
        )!!
        assertEquals(TextureTransform(), packed.outputTransform)
        val base = packed.data.levels[0]
        // x=0: R from right half (180), G/B from left half (100, 140)
        assertEquals(180, base[0].toInt() and 0xFF)
        assertEquals(100, base[1].toInt() and 0xFF)
        assertEquals(140, base[2].toInt() and 0xFF)
        // x=1: R from left half (60), G/B from right half (20, 220)
        assertEquals(60, base[4].toInt() and 0xFF)
        assertEquals(20, base[5].toInt() and 0xFF)
        assertEquals(220, base[6].toInt() and 0xFF)

        val selection = resolveProgressiveOrm(
            mrTextureId = sharedId,
            mrTransform = mrXform,
            occlusionTextureId = sharedId,
            occlusionTransform = occXform,
            occlusionStrength = 1f,
            mrTexture = "sharedTex",
            occlusionTexture = "sharedTex",
            packedOrmTexture = "packedSameUuid",
            packedTransform = packed.outputTransform,
        )
        assertTrue(selection.usingPackedOrm)
        assertFalse(selection.needsPacking)
        assertEquals("packedSameUuid", selection.mrTexture)
        assertEquals("packedSameUuid", selection.occlusionTexture)
        assertEquals(TextureTransform(), selection.occlusionTransform)
    }

    @Test
    fun ormRepackCacheIsolatesTransformKeysAndEvictsStandaloneOcclusionCleanly() {
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val xformA = TextureTransform(offsetU = 0.25f)
        val xformB = TextureTransform(offsetU = 0.75f)

        val keyA = OrmRepackKey(mrId, occId, 256, mrTransform = xformA, occlusionTransform = xformB)
        val keyB = OrmRepackKey(mrId, occId, 256, mrTransform = xformB, occlusionTransform = xformA)
        assertNotEquals("Different transforms must produce distinct cache keys", keyA, keyB)

        val standaloneKey = OrmRepackKey(
            mrTextureId = null,
            occlusionTextureId = occId,
            targetMaxDimension = 256,
            mrTransform = TextureTransform(),
            occlusionTransform = xformA,
        )
        assertFalse("Valid standalone occlusion key must not be disallowed", standaloneKey.hasDisallowedTextureId())
        assertTrue(
            "Null UUID occlusion key must be disallowed",
            OrmRepackKey(null, UUID(0L, 0L), 256).hasDisallowedTextureId(),
        )

        val occData = makeRgbaTexture(2, 2) { _, _ -> intArrayOf(123, 0, 0, 255) }
        val fetchCount = AtomicInteger(0)
        val readyLatch = CountDownLatch(1)
        val cache = OrmRepackCache(maxEntries = 4, maxBytes = 1024L * 1024L)
        try {
            // Enqueue standalone occlusion repack; must fetch only occlusionTextureId once
            assertNull(
                cache.getOrEnqueue(
                    key = standaloneKey,
                    fetchUncompressed = { id, _ ->
                        fetchCount.incrementAndGet()
                        assertEquals(occId, id)
                        occData
                    },
                    onReady = { readyLatch.countDown() },
                ),
            )
            assertTrue("Standalone ORM repack job must complete", readyLatch.await(5, TimeUnit.SECONDS))
            assertEquals(1, fetchCount.get())
            val cached = cache.get(standaloneKey)
            assertNotNull(cached)
            assertEquals(xformA, cached!!.outputTransform)
            assertEquals(123, cached.data.levels[0][0].toInt() and 0xFF)
            assertEquals(255, cached.data.levels[0][1].toInt() and 0xFF)
            assertEquals(255, cached.data.levels[0][2].toInt() and 0xFF)

            // Cache key isolation for differing transforms
            val dummyResult = OrmRepackResult(occData, TextureTransform(), estimatedBytes = 16L)
            assertTrue(cache.put(keyA, dummyResult).isEmpty())
            assertNotNull(cache.get(keyA))
            assertNull(cache.get(keyB))

            // Evicting by occlusion source ID removes both standalone and combined entries cleanly
            assertEquals(2, cache.evictBySourceTextureId(occId))
            assertNull(cache.get(standaloneKey))
            assertNull(cache.get(keyA))
        } finally {
            cache.close()
        }
    }

    @Test
    fun ormRepackCacheAndGpuCacheEnforceLruLimitsAndCleanUpOnSourceTextureEviction() {
        val mr1 = UUID.randomUUID()
        val occ1 = UUID.randomUUID()
        val mr2 = UUID.randomUUID()
        val occ2 = UUID.randomUUID()
        val mr3 = UUID.randomUUID()
        val occ3 = UUID.randomUUID()

        val key1 = OrmRepackKey(mr1, occ1, 512)
        val key2 = OrmRepackKey(mr2, occ2, 512)
        val key3 = OrmRepackKey(mr3, occ3, 512)

        val dummyData = makeRgbaTexture(2, 2) { _, _ -> intArrayOf(255, 128, 0, 255) }
        val result1 = OrmRepackResult(dummyData, TextureTransform(), estimatedBytes = 100L)
        val result2 = OrmRepackResult(dummyData, TextureTransform(), estimatedBytes = 100L)
        val result3 = OrmRepackResult(dummyData, TextureTransform(), estimatedBytes = 100L)

        // 1. CPU OrmRepackCache LRU eviction + evictBySourceTextureId
        val cpuCache = OrmRepackCache(maxEntries = 2, maxBytes = 1024L)
        try {
            assertTrue(cpuCache.put(key1, result1).isEmpty())
            assertTrue(cpuCache.put(key2, result2).isEmpty())
            // Touch key1 so key2 becomes LRU
            assertNotNull(cpuCache.get(key1))
            val evicted = cpuCache.put(key3, result3)
            assertEquals(listOf(key2), evicted)
            assertNotNull(cpuCache.get(key1))
            assertNull(cpuCache.get(key2))
            assertNotNull(cpuCache.get(key3))

            // Evicting by source texture ID removes matching ORM entry only
            assertEquals(1, cpuCache.evictBySourceTextureId(occ1))
            assertNull(cpuCache.get(key1))
            assertNotNull(cpuCache.get(key3))
        } finally {
            cpuCache.close()
        }

        // 2. GPU FilamentOrmRepackCacheBase LRU eviction + source-texture GPU cleanup
        val events = ArrayList<String>()
        var nextId = 1
        val gpuCache = FilamentOrmRepackCacheBase<String>(
            maxEntries = 2,
            maxBytes = 250L,
            uploadTexture = { res ->
                FilamentOrmRepackCacheBase.Entry(
                    texture = "gpu_orm_${nextId++}",
                    outputTransform = res.outputTransform,
                    gpuBytes = res.estimatedBytes,
                    width = res.data.width,
                    height = res.data.height,
                )
            },
            destroyTextureFn = { tex, immediate ->
                events += "destroy:$tex:$immediate"
            },
        )
        gpuCache.onBeforeDestroyTexture = { tex ->
            events += "beforeDestroy:$tex"
        }

        val e1 = gpuCache.getOrUpload(key1, result1)!!
        val e2 = gpuCache.getOrUpload(key2, result2)!!
        assertEquals("gpu_orm_1", e1.texture)
        assertEquals("gpu_orm_2", e2.texture)
        assertEquals(200L, gpuCache.estimatedGpuBytes)

        // Inserting key3 exceeds maxEntries (2) and maxBytes (250) -> evicts eldest (key1)
        val e3 = gpuCache.getOrUpload(key3, result3)!!
        assertEquals("gpu_orm_3", e3.texture)
        assertNull(gpuCache.peek(key1))
        assertEquals(listOf("beforeDestroy:gpu_orm_1", "destroy:gpu_orm_1:false"), events)

        // Evicting source texture mr2 destroys gpu_orm_2 while preserving gpu_orm_3
        events.clear()
        assertEquals(1, gpuCache.evictBySourceTextureId(mr2))
        assertNull(gpuCache.peek(key2))
        assertNotNull(gpuCache.peek(key3))
        assertEquals(100L, gpuCache.estimatedGpuBytes)
        assertEquals(listOf("beforeDestroy:gpu_orm_2", "destroy:gpu_orm_2:false"), events)

        // destroy() cleans up remaining entries with immediate = true
        events.clear()
        gpuCache.destroy()
        assertEquals(0, gpuCache.size)
        assertEquals(0L, gpuCache.estimatedGpuBytes)
        assertEquals(listOf("beforeDestroy:gpu_orm_3", "destroy:gpu_orm_3:true"), events)
    }

    @Test
    fun resolveExtendedPbrRoutingSelectsFl2ForAnisotropyWithProbeOrProjectorAndFallsBackCleanlyOnFl1() {
        val fl2Mat = "prim_lit_ext_fl2"
        val fl2TwoPass = "prim_lit_ext_fl2_blend_2pass"
        val projMat = "prim_lit_ext_proj"
        val probeMat = "prim_lit_ext_probe"
        val baseExtMat = "prim_lit_ext"

        // 1. FL2 supported + anisotropy + local probe -> routes to FL2, preserves localProbeId
        val fl2AnisoProbe = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { if (it) fl2TwoPass else fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl2AnisoProbe.useExtendedPbr)
        assertTrue(fl2AnisoProbe.useExtendedPbrFl2)
        assertFalse(fl2AnisoProbe.useExtendedPbrProj)
        assertFalse(fl2AnisoProbe.useExtendedPbrProbe)
        assertSame(fl2Mat, fl2AnisoProbe.selectedMaterial)
        assertEquals(77L, fl2AnisoProbe.effectiveLocalProbeId)

        // 2. FL2 supported + anisotropy + projector + two-pass -> routes to FL2 2-pass
        val fl2AnisoProj2Pass = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = true,
            localProbeId = 0L,
            useTwoPass = true,
            resolveFl2Material = { if (it) fl2TwoPass else fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl2AnisoProj2Pass.useExtendedPbrFl2)
        assertTrue(fl2AnisoProj2Pass.selectedTwoPass)
        assertSame(fl2TwoPass, fl2AnisoProj2Pass.selectedMaterial)

        // 3. FL2 supported + anisotropy ONLY (no probe, no projector) -> stays on FL1 prim_lit_ext
        val anisoOnly = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            localProbeId = 0L,
            useTwoPass = false,
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(anisoOnly.useExtendedPbr)
        assertFalse(anisoOnly.useExtendedPbrFl2)
        assertSame(baseExtMat, anisoOnly.selectedMaterial)

        // 4. FL1 only + anisotropy + local probe -> preserves FL1 fallback (base ext, probeId zeroed)
        val fl1AnisoProbe = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = false,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl1AnisoProbe.useExtendedPbr)
        assertFalse(fl1AnisoProbe.useExtendedPbrFl2)
        assertFalse(fl1AnisoProbe.useExtendedPbrProbe)
        assertSame(baseExtMat, fl1AnisoProbe.selectedMaterial)
        assertEquals(0L, fl1AnisoProbe.effectiveLocalProbeId)

        // 5. FL1 only + no anisotropy + local probe -> FL1 prim_lit_ext_probe with probeId preserved
        val fl1Probe = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = false,
            hasAnisotropyMap = false,
            hasActiveProjector = false,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl1Probe.useExtendedPbrProbe)
        assertFalse(fl1Probe.useExtendedPbrFl2)
        assertSame(probeMat, fl1Probe.selectedMaterial)
        assertEquals(77L, fl1Probe.effectiveLocalProbeId)

        // 6. FL2 supported but FL2 material unavailable -> gracefully falls back to FL1
        val fl2Unavailable = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = true,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { null },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl2Unavailable.useExtendedPbr)
        assertFalse(fl2Unavailable.useExtendedPbrFl2)
        assertSame(baseExtMat, fl2Unavailable.selectedMaterial)
        assertEquals(0L, fl2Unavailable.effectiveLocalProbeId)

        // 7. Instanced-tint base name & asset mapping for FL2
        val fl2LitBase = resolveLitInstancedTintBaseName(
            cacheKind = Materials.CacheKind.LIT,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT,
            useExtendedPbrFl2 = true,
        )
        assertEquals(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2, fl2LitBase)
        assertEquals(
            MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
            resolveInstancedTintMaterialNameImpl(fl2LitBase!!, DeviceTier.HIGH_END),
        )
        val fl2MaskBase = resolveLitInstancedTintBaseName(
            cacheKind = Materials.CacheKind.LIT_MASKED,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT_MASK,
            useExtendedPbrFl2 = true,
        )
        assertEquals(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK, fl2MaskBase)
        assertEquals(
            MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
            resolveInstancedTintMaterialNameImpl(fl2MaskBase!!, DeviceTier.HIGH_END),
        )
    }

    @Test
    fun featureLevelTwoExtendedPbrShadersParseWithFl2AndSimultaneousSamplers() {
        val repoRoot = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile) {
            it.parentFile
        }
            .first { java.io.File(it, "materials/prim_lit_ext_fl2.mat").isFile }
        val fl2MatNames = listOf(
            "prim_lit_ext_fl2.mat",
            "prim_lit_ext_fl2_mask.mat",
            "prim_lit_ext_fl2_blend.mat",
            "prim_lit_ext_fl2_blend_2pass.mat",
            "prim_lit_ext_fl2_instanced.mat",
            "prim_lit_ext_fl2_mask_instanced.mat",
        )
        for (name in fl2MatNames) {
            val file = java.io.File(repoRoot, "materials/$name")
            assertTrue("Expected $name to exist", file.isFile)
            val expanded = app.linkpoint.core.scene.MatFileParser.expandIncludes(file.readText()) { includeName ->
                val direct = java.io.File(file.parentFile, includeName)
                val inInclude = java.io.File(file.parentFile, "include/$includeName")
                when {
                    direct.isFile -> direct.readText()
                    inInclude.isFile -> inInclude.readText()
                    else -> null
                }
            }
            val parsed = app.linkpoint.core.scene.MatFileParser.parse(expanded)
            val samplers = parsed.parameters.filter { it.type.startsWith("sampler") }.map { it.name }
            assertEquals("$name must declare featureLevel : 2", 2, parsed.featureLevel)
            assertEquals("$name must declare 11 user samplers within FL2 budget", 11, samplers.size)
            assertTrue("$name must declare uAnisotropyMap", "uAnisotropyMap" in samplers)
            assertTrue("$name must declare uLocalProbeMap", "uLocalProbeMap" in samplers)
            assertTrue("$name must declare uProjMap", "uProjMap" in samplers)
            val matName = name.removeSuffix(".mat")
            if (!matName.endsWith("_instanced")) {
                assertTrue(
                    "$name must be enabled on HIGH_END",
                    RenderTierPolicy.HIGH_END.isMaterialEnabled(matName),
                )
                assertFalse(
                    "$name must be disabled on CONSTRAINED",
                    RenderTierPolicy.CONSTRAINED.isMaterialEnabled(matName),
                )
            }
        }
        assertTrue(RenderTierPolicy.isTwoPassBlendMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS))
    }

    @Test
    fun selectLitExtShaderPathRoutesFl2VariantsAndFallsBackCleanly() {
        // 1. Opaque FL2: anisotropy + local probe, anisotropy + projector, and projector + local probe.
        for ((aniso, proj, probe) in listOf(
            Triple(true, false, true),
            Triple(true, true, false),
            Triple(false, true, true),
            Triple(true, true, true),
        )) {
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = "prim_lit",
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                ),
            )
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = "prim_lit_mask",
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                ),
            )
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND,
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                ),
            )
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                    extFl2TwoPassMaterialReady = true,
                ),
            )
        }

        // 2. Two-pass FL2 unavailable falls back to single-pass FL2 before FL1 variants.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
                extProjTwoPassMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = false,
            ),
        )

        // 3. When FL2 is unsupported or FL2 materials are not ready, fall back cleanly to FL1.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = false,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                extProjTwoPassMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = false,
                extFl2TwoPassMaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = false,
            ),
        )
        // 4. Single-feature FL2 device stays on FL1 variants when needsFl2 is false.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = false,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
            ),
        )
    }

    @Test
    fun fl2ShaderPathsRegisteredInBlendCameraAlphaRefractAndCoreLitPolicies() {
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS))
        assertFalse(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2))
        assertFalse(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK))

        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS))

        val eye = Vec3(10f, 10f, 10f)
        val center = Vec3(10f, 10f, 10f)
        val half = Vec3(2f, 2f, 2f)
        assertTrue(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
                ),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )
        assertFalse(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )

        // Masked FL2 faces are exempt from refractive tier upgrades, whereas opaque/blend FL2 faces rebind.
        assertFalse(
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
                allowLitRefraction = true,
            ),
        )
        assertTrue(
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
                allowLitRefraction = true,
            ),
        )

        // Subsurface-eligible faces on FL2 opaque/masked fallbacks rebind when subsurface becomes available.
        assertTrue(
            shouldRebindForBomSkinSssTierChange(
                bomSkinSssEligible = true,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
                allowOpaqueSubsurface = true,
                allowMaskedSubsurface = false,
            ),
        )
        assertTrue(
            shouldRebindForBomSkinSssTierChange(
                bomSkinSssEligible = true,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
                allowOpaqueSubsurface = false,
                allowMaskedSubsurface = true,
            ),
        )
        assertFalse(
            shouldRebindForBomSkinSssTierChange(
                bomSkinSssEligible = true,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
                allowOpaqueSubsurface = false,
                allowMaskedSubsurface = true,
            ),
        )
    }

    @Test
    fun resolveExtendedPbrRoutingSelectsFl3ForMultiFeatureOrProjectorShadowsAndFallsBackCleanly() {
        val fl3Mat = "prim_lit_ext_fl3"
        val fl3TwoPass = "prim_lit_ext_fl3_blend_2pass"
        val fl2Mat = "prim_lit_ext_fl2"
        val fl2TwoPass = "prim_lit_ext_fl2_blend_2pass"
        val projMat = "prim_lit_ext_proj"
        val probeMat = "prim_lit_ext_probe"
        val baseExtMat = "prim_lit_ext"

        // 1. FL3 supported + active projector + projector shadows (single feature) -> promotes to FL3
        val fl3ProjShadow = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            supportsFeatureLevel3 = true,
            hasAnisotropyMap = false,
            hasActiveProjector = true,
            hasProjectorShadows = true,
            localProbeId = 0L,
            useTwoPass = false,
            resolveFl3Material = { if (it) fl3TwoPass else fl3Mat },
            resolveFl2Material = { if (it) fl2TwoPass else fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl3ProjShadow.useExtendedPbr)
        assertTrue(fl3ProjShadow.useExtendedPbrFl3)
        assertFalse(fl3ProjShadow.useExtendedPbrFl2)
        assertFalse(fl3ProjShadow.useExtendedPbrProj)
        assertSame(fl3Mat, fl3ProjShadow.selectedMaterial)

        // 2. FL3 supported + multi-feature combo (anisotropy + probe) without projector shadows -> promotes to FL3 for SSR
        val fl3MultiFeature = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            supportsFeatureLevel3 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            hasProjectorShadows = false,
            localProbeId = 99L,
            useTwoPass = true,
            resolveFl3Material = { if (it) fl3TwoPass else fl3Mat },
            resolveFl2Material = { if (it) fl2TwoPass else fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl3MultiFeature.useExtendedPbrFl3)
        assertFalse(fl3MultiFeature.useExtendedPbrFl2)
        assertTrue(fl3MultiFeature.selectedTwoPass)
        assertSame(fl3TwoPass, fl3MultiFeature.selectedMaterial)
        assertEquals(99L, fl3MultiFeature.effectiveLocalProbeId)

        // 3. FL3 supported + single feature without projector shadows -> stays on FL1 (which already has SSR)
        val fl3SingleFeature = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            supportsFeatureLevel3 = true,
            hasAnisotropyMap = false,
            hasActiveProjector = true,
            hasProjectorShadows = false,
            localProbeId = 0L,
            useTwoPass = false,
            resolveFl3Material = { fl3Mat },
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertFalse(fl3SingleFeature.useExtendedPbrFl3)
        assertFalse(fl3SingleFeature.useExtendedPbrFl2)
        assertTrue(fl3SingleFeature.useExtendedPbrProj)
        assertSame(projMat, fl3SingleFeature.selectedMaterial)

        // 4. FL3 supported but FL3 material unavailable -> falls back to FL2 for multi-feature, FL1 for single-feature projector+shadows
        val fl3UnavailableMulti = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            supportsFeatureLevel3 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = true,
            hasProjectorShadows = true,
            localProbeId = 55L,
            useTwoPass = false,
            resolveFl3Material = { null },
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertFalse(fl3UnavailableMulti.useExtendedPbrFl3)
        assertTrue(fl3UnavailableMulti.useExtendedPbrFl2)
        assertSame(fl2Mat, fl3UnavailableMulti.selectedMaterial)
        assertEquals(55L, fl3UnavailableMulti.effectiveLocalProbeId)

        val fl3UnavailableProjOnly = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            supportsFeatureLevel3 = true,
            hasAnisotropyMap = false,
            hasActiveProjector = true,
            hasProjectorShadows = true,
            localProbeId = 0L,
            useTwoPass = false,
            resolveFl3Material = { null },
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertFalse(fl3UnavailableProjOnly.useExtendedPbrFl3)
        assertFalse(fl3UnavailableProjOnly.useExtendedPbrFl2)
        assertTrue(fl3UnavailableProjOnly.useExtendedPbrProj)
        assertSame(projMat, fl3UnavailableProjOnly.selectedMaterial)

        // 5. FL2-only device with projector shadows -> unchanged FL2/FL1 routing, never FL3
        val fl2OnlyWithShadow = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            supportsFeatureLevel3 = false,
            hasAnisotropyMap = false,
            hasActiveProjector = true,
            hasProjectorShadows = true,
            localProbeId = 0L,
            useTwoPass = false,
            resolveFl3Material = { fl3Mat },
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertFalse(fl2OnlyWithShadow.useExtendedPbrFl3)
        assertFalse(fl2OnlyWithShadow.useExtendedPbrFl2)
        assertTrue(fl2OnlyWithShadow.useExtendedPbrProj)
        assertSame(projMat, fl2OnlyWithShadow.selectedMaterial)

        // 6. Instanced-tint base name & asset mapping for FL3
        val fl3LitBase = resolveLitInstancedTintBaseName(
            cacheKind = Materials.CacheKind.LIT,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT,
            useExtendedPbrFl2 = false,
            useExtendedPbrFl3 = true,
        )
        assertEquals(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3, fl3LitBase)
        assertEquals(
            MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
            resolveInstancedTintMaterialNameImpl(fl3LitBase!!, DeviceTier.HIGH_END),
        )
        val fl3MaskBase = resolveLitInstancedTintBaseName(
            cacheKind = Materials.CacheKind.LIT_MASKED,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT_MASK,
            useExtendedPbrFl2 = false,
            useExtendedPbrFl3 = true,
        )
        assertEquals(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK, fl3MaskBase)
        assertEquals(
            MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED,
            resolveInstancedTintMaterialNameImpl(fl3MaskBase!!, DeviceTier.HIGH_END),
        )
    }

    @Test
    fun featureLevelThreeExtendedPbrShadersParseWithFl3TwelveSamplersShadowMapAndSsr() {
        val repoRoot = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile) {
            it.parentFile
        }
            .first { java.io.File(it, "materials/prim_lit_ext_fl3.mat").isFile }
        val fl3DepthWriting = setOf(
            "prim_lit_ext_fl3.mat",
            "prim_lit_ext_fl3_mask.mat",
            "prim_lit_ext_fl3_instanced.mat",
            "prim_lit_ext_fl3_mask_instanced.mat",
        )
        val fl3MatNames = listOf(
            "prim_lit_ext_fl3.mat",
            "prim_lit_ext_fl3_mask.mat",
            "prim_lit_ext_fl3_blend.mat",
            "prim_lit_ext_fl3_blend_2pass.mat",
            "prim_lit_ext_fl3_instanced.mat",
            "prim_lit_ext_fl3_mask_instanced.mat",
        )
        for (name in fl3MatNames) {
            val file = java.io.File(repoRoot, "materials/$name")
            assertTrue("Expected $name to exist", file.isFile)
            val expanded = app.linkpoint.core.scene.MatFileParser.expandIncludes(file.readText()) { includeName ->
                val direct = java.io.File(file.parentFile, includeName)
                val inInclude = java.io.File(file.parentFile, "include/$includeName")
                when {
                    direct.isFile -> direct.readText()
                    inInclude.isFile -> inInclude.readText()
                    else -> null
                }
            }
            val parsed = app.linkpoint.core.scene.MatFileParser.parse(expanded)
            val samplers = parsed.parameters.filter { it.type.startsWith("sampler") }.map { it.name }
            assertEquals("$name must declare featureLevel : 3", 3, parsed.featureLevel)
            assertEquals("$name must declare 12 user samplers within FL3 budget", 12, samplers.size)
            assertTrue("$name must declare uAnisotropyMap", "uAnisotropyMap" in samplers)
            assertTrue("$name must declare uLocalProbeMap", "uLocalProbeMap" in samplers)
            assertTrue("$name must declare uProjMap", "uProjMap" in samplers)
            assertTrue("$name must declare uProjShadowMap", "uProjShadowMap" in samplers)
            assertEquals(
                "$name reflections policy must match",
                if (name in fl3DepthWriting) "screenspace" else "default",
                parsed.reflections,
            )
            val matName = name.removeSuffix(".mat")
            if (!matName.endsWith("_instanced")) {
                assertTrue(
                    "$name must be enabled on HIGH_END",
                    RenderTierPolicy.HIGH_END.isMaterialEnabled(matName),
                )
                assertFalse(
                    "$name must be disabled on CONSTRAINED",
                    RenderTierPolicy.CONSTRAINED.isMaterialEnabled(matName),
                )
            }
        }
        assertTrue(RenderTierPolicy.isTwoPassBlendMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS))
    }

    @Test
    fun selectLitExtShaderPathRoutesFl3VariantsAndTriggersRebindOnProjectorShadowTransition() {
        // 1. FL3 device with active projector + projector shadows promotes single-feature projector faces to FL3.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = true,
                extFl3MaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit_mask",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = false,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = false,
                extFl3MaterialReady = true,
            ),
        )
        // 2. Two-pass FL3 unavailable falls back to single-pass FL3 before FL2/FL1.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = true,
                extFl3MaterialReady = true,
                extFl3TwoPassMaterialReady = false,
            ),
        )
        // 3. When FL3 material is not ready yet, multi-feature falls back to FL2; projector+shadow falls back to FL1 proj.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = true,
                extFl3MaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = true,
                extFl3MaterialReady = false,
            ),
        )

        // 4. Rebind detection: enabling projector shadows on FL3 triggers rebind from FL1 proj -> FL3.
        assertTrue(
            shouldRebindForExtPbrRoutingChange(
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
                hasExtendedTexture = true,
                hasAnisotropyTexture = false,
                hasActiveProjector = true,
                hasLocalProbe = false,
                supportsFeatureLevel2 = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = true,
                extMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
                extProjMaterialReady = true,
                extProjTwoPassMaterialReady = true,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = true,
                extFl3MaterialReady = true,
                extFl3TwoPassMaterialReady = true,
            ),
        )
        // On FL2-only device, enabling projector shadows does NOT trigger rebind away from FL1 proj.
        assertFalse(
            shouldRebindForExtPbrRoutingChange(
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
                hasExtendedTexture = true,
                hasAnisotropyTexture = false,
                hasActiveProjector = true,
                hasLocalProbe = false,
                supportsFeatureLevel2 = true,
                supportsFeatureLevel3 = false,
                hasProjectorShadows = true,
                extMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
                extProjMaterialReady = true,
                extProjTwoPassMaterialReady = true,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = true,
                extFl3MaterialReady = true,
                extFl3TwoPassMaterialReady = true,
            ),
        )
    }

    @Test
    fun fl3ShaderPathsRegisteredInBlendCameraAlphaRefractSssAndDepthPolicies() {
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS))
        assertFalse(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3))
        assertFalse(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK))

        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS))

        assertTrue(isDepthOnlySwappableShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3))
        assertFalse(isDepthOnlySwappableShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK))

        val eye = Vec3(10f, 10f, 10f)
        val center = Vec3(10f, 10f, 10f)
        val half = Vec3(2f, 2f, 2f)
        assertTrue(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND,
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS,
                ),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )
        assertFalse(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )

        assertFalse(
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
                allowLitRefraction = true,
            ),
        )
        assertTrue(
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3,
                allowLitRefraction = true,
            ),
        )

        assertTrue(
            shouldRebindForBomSkinSssTierChange(
                bomSkinSssEligible = true,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3,
                allowOpaqueSubsurface = true,
                allowMaskedSubsurface = false,
            ),
        )
        assertTrue(
            shouldRebindForBomSkinSssTierChange(
                bomSkinSssEligible = true,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
                allowOpaqueSubsurface = false,
                allowMaskedSubsurface = true,
            ),
        )
    }

    @Test
    fun resolveRefractRoutingSelectsFl2WithLocalProbeAndFallsBackCleanlyToFl1() {
        val fl2Solid = "prim_lit_refract_fl2"
        val fl2Thin = "prim_lit_refract_thin_fl2"
        val fl1Solid = "prim_lit_refract"
        val fl1Thin = "prim_lit_refract_thin"

        // 1. FL2 supported + solid -> routes to FL2 solid and preserves localProbeId
        val solidFl2 = resolveRefractRouting(
            thin = false,
            supportsFeatureLevel2 = true,
            localProbeId = 99L,
            resolveFl2Material = { if (it) fl2Thin else fl2Solid },
            fl1Material = fl1Solid,
        )
        assertTrue(solidFl2.useRefractFl2)
        assertSame(fl2Solid, solidFl2.selectedMaterial)
        assertEquals(99L, solidFl2.effectiveLocalProbeId)

        // 2. FL2 supported + thin -> routes to FL2 thin and preserves localProbeId
        val thinFl2 = resolveRefractRouting(
            thin = true,
            supportsFeatureLevel2 = true,
            localProbeId = 123L,
            resolveFl2Material = { if (it) fl2Thin else fl2Solid },
            fl1Material = fl1Thin,
        )
        assertTrue(thinFl2.useRefractFl2)
        assertSame(fl2Thin, thinFl2.selectedMaterial)
        assertEquals(123L, thinFl2.effectiveLocalProbeId)

        // 3. FL1 device -> falls back to FL1 and clears effectiveLocalProbeId
        val fl1Only = resolveRefractRouting(
            thin = false,
            supportsFeatureLevel2 = false,
            localProbeId = 99L,
            resolveFl2Material = { if (it) fl2Thin else fl2Solid },
            fl1Material = fl1Solid,
        )
        assertFalse(fl1Only.useRefractFl2)
        assertSame(fl1Solid, fl1Only.selectedMaterial)
        assertEquals(0L, fl1Only.effectiveLocalProbeId)

        // 4. FL2 supported but FL2 variant unavailable -> falls back to FL1 and clears effectiveLocalProbeId
        val fl2Unavailable = resolveRefractRouting(
            thin = true,
            supportsFeatureLevel2 = true,
            localProbeId = 123L,
            resolveFl2Material = { null },
            fl1Material = fl1Thin,
        )
        assertFalse(fl2Unavailable.useRefractFl2)
        assertSame(fl1Thin, fl2Unavailable.selectedMaterial)
        assertEquals(0L, fl2Unavailable.effectiveLocalProbeId)

        // 5. Both FL2 and FL1 unavailable -> null material for blend fallback
        val noneAvailable = resolveRefractRouting<String>(
            thin = false,
            supportsFeatureLevel2 = true,
            localProbeId = 99L,
            resolveFl2Material = { null },
            fl1Material = null,
        )
        assertFalse(noneAvailable.useRefractFl2)
        assertNull(noneAvailable.selectedMaterial)
        assertEquals(0L, noneAvailable.effectiveLocalProbeId)

        // 6. LitMaterialKey.ofRefract distinguishes FL1 and FL2 entries
        val face = app.linkpoint.core.scene.FaceAppearance(
            textureId = java.util.UUID(0L, 0L),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            fullbright = false,
        )
        val id = TextureTransform()
        val pbr = app.linkpoint.core.scene.ResolvedPbr.resolve(null, null).copy(
            transmissionFactor = 0.9f,
            thicknessFactor = 0.25f,
        )
        val keyFl1 = LitMaterialKey.ofRefract(
            app = face,
            textureNative = 1L,
            resolved = pbr,
            khrBase = id,
            normalNative = 0L,
            khrNormal = id,
            mrNative = 0L,
            khrMr = id,
            emissiveNative = 0L,
            khrEmissive = id,
            localProbeId = 0L,
            useRefractFl2 = false,
        )
        val keyFl2 = LitMaterialKey.ofRefract(
            app = face,
            textureNative = 1L,
            resolved = pbr,
            khrBase = id,
            normalNative = 0L,
            khrNormal = id,
            mrNative = 0L,
            khrMr = id,
            emissiveNative = 0L,
            khrEmissive = id,
            localProbeId = 0L,
            useRefractFl2 = true,
        )
        assertNotEquals("FL1 and FL2 refractive cache keys must differ", keyFl1, keyFl2)
        assertFalse(keyFl1.useRefractFl2)
        assertTrue(keyFl2.useRefractFl2)
    }

    @Test
    fun featureLevelTwoRefractiveShadersParseWithFl2TenSamplersAndLocalProbeSupport() {
        val repoRoot = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile) {
            it.parentFile
        }
            .first { java.io.File(it, "materials/prim_lit_refract_fl2.mat").isFile }
        val fl2RefractSpecs = listOf(
            "prim_lit_refract_fl2.mat" to "solid",
            "prim_lit_refract_thin_fl2.mat" to "thin",
        )
        for ((name, expectedRefractionType) in fl2RefractSpecs) {
            val file = java.io.File(repoRoot, "materials/$name")
            assertTrue("Expected $name to exist", file.isFile)
            val expanded = app.linkpoint.core.scene.MatFileParser.expandIncludes(file.readText()) { includeName ->
                val direct = java.io.File(file.parentFile, includeName)
                val inInclude = java.io.File(file.parentFile, "include/$includeName")
                when {
                    direct.isFile -> direct.readText()
                    inInclude.isFile -> inInclude.readText()
                    else -> null
                }
            }
            val parsed = app.linkpoint.core.scene.MatFileParser.parse(expanded)
            val paramsByName = parsed.parameters.associateBy { it.name }
            val samplers = parsed.parameters.filter { it.type.startsWith("sampler") }.map { it.name }
            assertEquals("$name must declare featureLevel : 2", 2, parsed.featureLevel)
            assertEquals("$name must declare 10 user samplers within FL2 11-sampler budget", 10, samplers.size)
            assertEquals("$name: uTransmissionThicknessMap must be sampler2d", "sampler2d", paramsByName["uTransmissionThicknessMap"]?.type)
            assertEquals("$name: uLocalProbeMap must be samplerCubemap", "samplerCubemap", paramsByName["uLocalProbeMap"]?.type)
            assertEquals("$name: uIblDiffuseSh0 must be float3", "float3", paramsByName["uIblDiffuseSh0"]?.type)
            assertEquals("$name: uIblDiffuseSh1 must be float3", "float3", paramsByName["uIblDiffuseSh1"]?.type)
            assertEquals("$name: uIblDiffuseSh2 must be float3", "float3", paramsByName["uIblDiffuseSh2"]?.type)
            assertEquals("$name: uIblDiffuseSh3 must be float3", "float3", paramsByName["uIblDiffuseSh3"]?.type)
            assertTrue("$name must declare refractionType : $expectedRefractionType", expanded.contains("refractionType : $expectedRefractionType"))
            assertFalse("$name must not define PBR_LIT_SKIP_LOCAL_BOX_PROBE", expanded.contains("#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1"))
            if (expectedRefractionType == "thin") {
                assertFalse("$name must omit material.dispersion", expanded.contains("material.dispersion"))
            } else {
                assertTrue("$name must write material.dispersion", expanded.contains("material.dispersion = max(materialParams.uDispersion, 0.0);"))
            }
            val matName = name.removeSuffix(".mat")
            assertTrue("$matName must be enabled on STANDARD", RenderTierPolicy.STANDARD.isMaterialEnabled(matName))
            assertTrue("$matName must be enabled on HIGH_END", RenderTierPolicy.HIGH_END.isMaterialEnabled(matName))
            assertFalse("$matName must be disabled on CONSTRAINED", RenderTierPolicy.CONSTRAINED.isMaterialEnabled(matName))
            assertTrue(
                "$matName must trigger forceSync on attach",
                WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(matName),
            )
            assertEquals(
                "$matName must share the refractive warmup variant mask",
                MaterialVariantWarmupCoordinator.variantMaskFor(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
                MaterialVariantWarmupCoordinator.variantMaskFor(matName),
            )
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun ormRepackCacheFetchesPairConcurrentlyCancelsSiblingOnNullDeduplicatesSameIdAndCancelsOnEvict() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheScope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = OrmRepackCache(
            maxEntries = 4,
            maxBytes = 1024L * 1024L,
            workerScope = cacheScope,
            ownsScope = false,
        )
        try {
            // 1. Distinct MR and occlusion textures must be fetched concurrently (rendezvous fails if serial).
            val mrId = UUID.randomUUID()
            val occId = UUID.randomUUID()
            val mrStarted = CompletableDeferred<Unit>()
            val occStarted = CompletableDeferred<Unit>()
            val key = OrmRepackKey(mrId, occId, 8)
            var readyCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = key,
                    fetchUncompressed = { id, _ ->
                        if (id == occId) {
                            val _ = occStarted.complete(Unit)
                            mrStarted.await()
                            makeRgbaTexture(2, 2) { _, _ -> intArrayOf(110, 0, 0, 255) }
                        } else {
                            val _ = mrStarted.complete(Unit)
                            occStarted.await()
                            makeRgbaTexture(2, 2) { _, _ -> intArrayOf(0, 75, 195, 255) }
                        }
                    },
                    onReady = { readyCount++ },
                ),
            )
            runCurrent()
            assertTrue("Occlusion fetch must have started", occStarted.isCompleted)
            assertTrue("MR fetch must have started concurrently", mrStarted.isCompleted)
            assertEquals(1, readyCount)
            val packed = checkNotNull(cache.get(key))
            assertEquals(110, packed.data.levels[0][0].toInt() and 0xFF)
            assertEquals(75, packed.data.levels[0][1].toInt() and 0xFF)
            assertEquals(195, packed.data.levels[0][2].toInt() and 0xFF)

            // 2. Returning null from either fetch cancels the sibling immediately without caching.
            val failMrId = UUID.randomUUID()
            val failOccId = UUID.randomUUID()
            val failKey = OrmRepackKey(failMrId, failOccId, 8)
            val siblingStarted = CompletableDeferred<Unit>()
            var siblingCancelled = false
            var failReadyCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = failKey,
                    fetchUncompressed = { id, _ ->
                        if (id == failOccId) {
                            siblingStarted.await()
                            null
                        } else {
                            val _ = siblingStarted.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                siblingCancelled = true
                            }
                        }
                    },
                    onReady = { failReadyCount++ },
                ),
            )
            runCurrent()
            assertTrue("Sibling MR fetch must cancel immediately when occlusion returns null", siblingCancelled)
            assertEquals(0, failReadyCount)
            assertNull(cache.get(failKey))

            // 3. Same UUID with mismatched transforms issues only one fetchUncompressed call.
            val sharedId = UUID.randomUUID()
            val sameIdKey = OrmRepackKey(
                mrTextureId = sharedId,
                occlusionTextureId = sharedId,
                targetMaxDimension = 8,
                mrTransform = TextureTransform(),
                occlusionTransform = TextureTransform(offsetU = 0.5f),
            )
            var sameIdFetchCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = sameIdKey,
                    fetchUncompressed = { id, _ ->
                        assertEquals(sharedId, id)
                        sameIdFetchCount++
                        makeRgbaTexture(2, 2) { _, _ -> intArrayOf(90, 140, 210, 255) }
                    },
                ),
            )
            runCurrent()
            assertEquals(1, sameIdFetchCount)
            assertNotNull(cache.get(sameIdKey))

            // 4. evictBySourceTextureId cancels both in-flight fetches cleanly.
            val evictMrId = UUID.randomUUID()
            val evictOccId = UUID.randomUUID()
            val evictKey = OrmRepackKey(evictMrId, evictOccId, 8)
            var evictCancelledCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = evictKey,
                    fetchUncompressed = { _, _ ->
                        try {
                            awaitCancellation()
                        } finally {
                            evictCancelledCount++
                        }
                    },
                ),
            )
            runCurrent()
            val _ = cache.evictBySourceTextureId(evictMrId)
            runCurrent()
            assertEquals(2, evictCancelledCount)
            assertNull(cache.get(evictKey))
        } finally {
            cache.close()
            cacheScope.cancel()
        }
    }
}
