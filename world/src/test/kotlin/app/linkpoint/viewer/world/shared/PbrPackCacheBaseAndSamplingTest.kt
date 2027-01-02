package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class PbrPackCacheBaseAndSamplingTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun localTextureId(name: String = "LocalTex"): UUID {
        val registry = LocalTextureRegistry()
        val (entry, _) = registry.register(
            displayName = name,
            width = 2,
            height = 2,
            rgbaBottomUp = ByteArray(2 * 2 * 4) { 0x7F },
            hasAlpha = true,
            pngBytes = byteArrayOf(1, 2, 3, 4),
        )
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))
        return entry.id
    }

    private fun solidRgbaTexture(r: Int = 128, g: Int = 128, b: Int = 128, a: Int = 255): TextureData = TextureData(
        width = 2,
        height = 2,
        levels = listOf(
            ByteArray(16) { idx ->
                when (idx % 4) {
                    0 -> r.toByte()
                    1 -> g.toByte()
                    2 -> b.toByte()
                    else -> a.toByte()
                }
            },
        ),
        hasAlpha = true,
        isTopDown = false,
        pixelFormat = TexturePixelFormat.RGBA8,
    )

    @Test
    fun ormRepackCacheEvictsLocalTexturesAndCancelsMatchingInFlightJobs() = runTest {
        val localId = localTextureId("OrmLocal")
        val remoteA = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val remoteB = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val remoteC = UUID.fromString("33333333-3333-4333-8333-333333333333")

        val cache = OrmRepackCache(
            maxEntries = 8,
            maxBytes = 1024L * 1024L,
            workerScope = this,
            ownsScope = false,
            workerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 4),
        )

        val localMrKey = OrmRepackKey(mrTextureId = localId, occlusionTextureId = remoteA, targetMaxDimension = 64)
        val localOccKey = OrmRepackKey(mrTextureId = null, occlusionTextureId = localId, targetMaxDimension = 64)
        val remoteKey = OrmRepackKey(mrTextureId = remoteA, occlusionTextureId = remoteB, targetMaxDimension = 64)

        assertTrue(localMrKey.referencesLocalTexture())
        assertTrue(localOccKey.referencesLocalTexture())
        assertFalse(remoteKey.referencesLocalTexture())

        val dummyResult = OrmRepackResult(
            data = solidRgbaTexture(),
            outputTransform = TextureTransform(),
            estimatedBytes = 64L,
        )
        val _ = cache.put(localMrKey, dummyResult)
        val _ = cache.put(localOccKey, dummyResult)
        val _ = cache.put(remoteKey, dummyResult)

        val inFlightLocalKey = OrmRepackKey(mrTextureId = localId, occlusionTextureId = remoteC, targetMaxDimension = 64)
        val inFlightRemoteKey = OrmRepackKey(mrTextureId = remoteB, occlusionTextureId = remoteC, targetMaxDimension = 64)

        val localGate = CompletableDeferred<TextureData>()
        val remoteGate = CompletableDeferred<TextureData>()
        val localReady = mutableListOf<OrmRepackKey>()
        val remoteReady = mutableListOf<OrmRepackKey>()

        assertNull(
            cache.getOrEnqueue(
                key = inFlightLocalKey,
                fetchUncompressed = { _, _ -> localGate.await() },
                onReady = { localReady += it },
            ),
        )
        assertNull(
            cache.getOrEnqueue(
                key = inFlightRemoteKey,
                fetchUncompressed = { _, _ -> remoteGate.await() },
                onReady = { remoteReady += it },
            ),
        )
        runCurrent()
        assertEquals(2, cache.pendingJobCount)

        val evicted = cache.evictLocalTextures()
        assertEquals(2, evicted)
        assertNull(cache.get(localMrKey))
        assertNull(cache.get(localOccKey))
        assertNotNull(cache.get(remoteKey))
        assertEquals(1, cache.pendingJobCount)

        // Completing the canceled local gate must not store or notify; remote job still completes.
        val _ = localGate.complete(solidRgbaTexture())
        val _ = remoteGate.complete(solidRgbaTexture())
        runCurrent()

        assertNull(cache.get(inFlightLocalKey))
        assertNotNull(cache.get(inFlightRemoteKey))
        assertEquals(emptyList<OrmRepackKey>(), localReady)
        assertEquals(listOf(inFlightRemoteKey), remoteReady)
        assertEquals(0, cache.pendingJobCount)
    }

    @Test
    fun clearcoatIridescencePackCacheEvictsLocalTexturesAndCancelsMatchingInFlightJobs() = runTest {
        val localId = localTextureId("ClearcoatIridLocal")
        val remoteA = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val remoteB = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val remoteC = UUID.fromString("66666666-6666-4666-8666-666666666666")

        val cache = ClearcoatIridescencePackCache(
            maxEntries = 8,
            maxBytes = 1024L * 1024L,
            workerScope = this,
            ownsScope = false,
            workerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 4),
        )

        val localCcKey = ClearcoatIridescencePackKey(
            clearcoatTextureId = localId,
            iridescenceTextureId = remoteA,
            iridescenceThicknessTextureId = null,
            targetMaxDimension = 64,
        )
        val localIridKey = ClearcoatIridescencePackKey(
            clearcoatTextureId = null,
            iridescenceTextureId = localId,
            iridescenceThicknessTextureId = remoteB,
            targetMaxDimension = 64,
        )
        val localThickKey = ClearcoatIridescencePackKey(
            clearcoatTextureId = remoteA,
            iridescenceTextureId = null,
            iridescenceThicknessTextureId = localId,
            targetMaxDimension = 64,
        )
        val remoteKey = ClearcoatIridescencePackKey(
            clearcoatTextureId = remoteA,
            iridescenceTextureId = remoteB,
            iridescenceThicknessTextureId = remoteC,
            targetMaxDimension = 64,
        )

        assertTrue(localCcKey.referencesLocalTexture())
        assertTrue(localIridKey.referencesLocalTexture())
        assertTrue(localThickKey.referencesLocalTexture())
        assertFalse(remoteKey.referencesLocalTexture())

        val dummyResult = PackedClearcoatIridescenceResult(
            data = solidRgbaTexture(),
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = 64L,
        )
        val _ = cache.put(localCcKey, dummyResult)
        val _ = cache.put(localIridKey, dummyResult)
        val _ = cache.put(localThickKey, dummyResult)
        val _ = cache.put(remoteKey, dummyResult)

        val inFlightLocalKey = ClearcoatIridescencePackKey(
            clearcoatTextureId = null,
            iridescenceTextureId = remoteA,
            iridescenceThicknessTextureId = localId,
            targetMaxDimension = 64,
        )
        val inFlightRemoteKey = ClearcoatIridescencePackKey(
            clearcoatTextureId = null,
            iridescenceTextureId = remoteA,
            iridescenceThicknessTextureId = remoteC,
            targetMaxDimension = 64,
        )

        val localGate = CompletableDeferred<TextureData>()
        val remoteGate = CompletableDeferred<TextureData>()
        val localReady = mutableListOf<ClearcoatIridescencePackKey>()
        val remoteReady = mutableListOf<ClearcoatIridescencePackKey>()

        assertNull(
            cache.getOrEnqueue(
                key = inFlightLocalKey,
                fetchUncompressed = { _, _ -> localGate.await() },
                onReady = { localReady += it },
            ),
        )
        assertNull(
            cache.getOrEnqueue(
                key = inFlightRemoteKey,
                fetchUncompressed = { _, _ -> remoteGate.await() },
                onReady = { remoteReady += it },
            ),
        )
        runCurrent()
        assertEquals(2, cache.pendingJobCount)

        val evicted = cache.evictLocalTextures()
        assertEquals(3, evicted)
        assertNull(cache.get(localCcKey))
        assertNull(cache.get(localIridKey))
        assertNull(cache.get(localThickKey))
        assertNotNull(cache.get(remoteKey))
        assertEquals(1, cache.pendingJobCount)

        val _ = localGate.complete(solidRgbaTexture())
        val _ = remoteGate.complete(solidRgbaTexture())
        runCurrent()

        assertNull(cache.get(inFlightLocalKey))
        assertNotNull(cache.get(inFlightRemoteKey))
        assertEquals(emptyList<ClearcoatIridescencePackKey>(), localReady)
        assertEquals(listOf(inFlightRemoteKey), remoteReady)
        assertEquals(0, cache.pendingJobCount)
    }

    @Test
    fun diffuseTransmissionPackCacheEvictsLocalTexturesAndCancelsMatchingInFlightJobs() = runTest {
        val localId = localTextureId("DiffuseTransmissionLocal")
        val remoteA = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val remoteB = UUID.fromString("88888888-8888-4888-8888-888888888888")
        val remoteC = UUID.fromString("99999999-9999-4999-8999-999999999999")

        val cache = DiffuseTransmissionPackCache(
            maxEntries = 8,
            maxBytes = 1024L * 1024L,
            workerScope = this,
            ownsScope = false,
            workerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 4),
        )

        val localColorKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = localId,
            diffuseTransmissionTextureId = remoteA,
            targetMaxDimension = 64,
        )
        val localFactorKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = remoteA,
            diffuseTransmissionTextureId = localId,
            targetMaxDimension = 64,
        )
        val remoteKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = remoteA,
            diffuseTransmissionTextureId = remoteB,
            targetMaxDimension = 64,
        )

        assertTrue(localColorKey.referencesLocalTexture())
        assertTrue(localFactorKey.referencesLocalTexture())
        assertFalse(remoteKey.referencesLocalTexture())

        val dummyResult = PackedDiffuseTransmissionResult(
            data = solidRgbaTexture(),
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = 64L,
        )
        val _ = cache.put(localColorKey, dummyResult)
        val _ = cache.put(localFactorKey, dummyResult)
        val _ = cache.put(remoteKey, dummyResult)

        val inFlightLocalKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = localId,
            diffuseTransmissionTextureId = remoteC,
            targetMaxDimension = 64,
        )
        val inFlightRemoteKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = remoteB,
            diffuseTransmissionTextureId = remoteC,
            targetMaxDimension = 64,
        )

        val localGate = CompletableDeferred<TextureData>()
        val remoteGate = CompletableDeferred<TextureData>()
        val localReady = mutableListOf<DiffuseTransmissionPackKey>()
        val remoteReady = mutableListOf<DiffuseTransmissionPackKey>()

        assertNull(
            cache.getOrEnqueue(
                key = inFlightLocalKey,
                fetchUncompressed = { _, _ -> localGate.await() },
                onReady = { localReady += it },
            ),
        )
        assertNull(
            cache.getOrEnqueue(
                key = inFlightRemoteKey,
                fetchUncompressed = { _, _ -> remoteGate.await() },
                onReady = { remoteReady += it },
            ),
        )
        runCurrent()
        assertEquals(2, cache.pendingJobCount)

        val evicted = cache.evictLocalTextures()
        assertEquals(2, evicted)
        assertNull(cache.get(localColorKey))
        assertNull(cache.get(localFactorKey))
        assertNotNull(cache.get(remoteKey))
        assertEquals(1, cache.pendingJobCount)

        val _ = localGate.complete(solidRgbaTexture())
        val _ = remoteGate.complete(solidRgbaTexture())
        runCurrent()

        assertNull(cache.get(inFlightLocalKey))
        assertNotNull(cache.get(inFlightRemoteKey))
        assertEquals(emptyList<DiffuseTransmissionPackKey>(), localReady)
        assertEquals(listOf(inFlightRemoteKey), remoteReady)
        assertEquals(0, cache.pendingJobCount)
    }

    @Test
    fun samplingUtilsPreserveUnitPeriodicChecksAndDistinctLinearVsSrgbBilinearBehavior() {
        assertTrue(isUnitPeriodicTransform(TextureTransform(offsetU = 0.25f, offsetV = -0.5f, scaleU = 2f, scaleV = -3f)))
        assertFalse(isUnitPeriodicTransform(TextureTransform(rotation = 0.1f)))
        assertFalse(isUnitPeriodicTransform(TextureTransform(scaleU = 1.5f)))
        assertFalse(isUnitPeriodicTransform(TextureTransform(offsetU = Float.NaN)))

        // 2x1 RGBA8 image: pixel 0 = (0, 0, 0, 100), pixel 1 = (255, 255, 255, 200).
        val src = byteArrayOf(
            0,
            0,
            0,
            100,
            255.toByte(),
            255.toByte(),
            255.toByte(),
            200.toByte(),
        )

        // Exact midpoint between pixel 0 (u=0.25) and pixel 1 (u=0.75) is u=0.5.
        val alphaMid = sampleSplitPackBilinearChannel(
            src = src,
            width = 2,
            height = 1,
            stride = 4,
            channelOffset = 3,
            isTopDown = false,
            u = 0.5f,
            v = 0.5f,
        ).toInt() and 0xFF
        assertEquals(150, alphaMid)

        val linearOut = ByteArray(3)
        sampleLinearBilinearRgb(
            src = src,
            width = 2,
            height = 1,
            isTopDown = false,
            u = 0.5f,
            v = 0.5f,
            dst = linearOut,
            dstOffset = 0,
        )
        // Direct byte-space midpoint of 0 and 255 is 128.
        assertEquals(128, linearOut[0].toInt() and 0xFF)
        assertEquals(128, linearOut[1].toInt() and 0xFF)
        assertEquals(128, linearOut[2].toInt() and 0xFF)

        val srgbOut = ByteArray(3)
        sampleSrgbBilinearRgb(
            src = src,
            width = 2,
            height = 1,
            isTopDown = false,
            u = 0.5f,
            v = 0.5f,
            dst = srgbOut,
            dstOffset = 0,
        )
        // Linear-light midpoint of sRGB 0 (0.0) and 255 (1.0) is 0.5 -> sRGB ~188.
        val srgbR = srgbOut[0].toInt() and 0xFF
        assertTrue("Expected sRGB-aware midpoint near 188, got $srgbR", srgbR in 185..190)
        assertEquals(srgbR, srgbOut[1].toInt() and 0xFF)
        assertEquals(srgbR, srgbOut[2].toInt() and 0xFF)
    }
}
