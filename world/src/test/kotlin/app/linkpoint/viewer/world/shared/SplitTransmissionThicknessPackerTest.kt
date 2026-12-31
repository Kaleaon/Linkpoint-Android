package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SplitTransmissionThicknessPackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val transId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val thickId = UUID.fromString("22222222-2222-2222-2222-222222222222")

    private fun solidRgba(width: Int, height: Int, r: Int, g: Int, b: Int = 0, a: Int = 255): TextureData {
        val pixels = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            pixels[i * 4] = r.toByte()
            pixels[i * 4 + 1] = g.toByte()
            pixels[i * 4 + 2] = b.toByte()
            pixels[i * 4 + 3] = a.toByte()
        }
        return TextureData(width = width, height = height, hasAlpha = a < 255, levels = listOf(pixels))
    }

    @Test
    fun resolveProgressiveHandlesEmptySingleSharedAndSplitSlots() {
        val id = TextureTransform()
        val transXf = TextureTransform(offsetU = 0.1f, scaleU = 2f)
        val thickXf = TextureTransform(offsetV = 0.25f, scaleV = 3f)

        val empty = resolveProgressiveTransmissionThickness<String>(
            transmissionTextureId = null,
            transmissionTransform = transXf,
            thicknessTextureId = null,
            thicknessTransform = thickXf,
            transmissionTexture = null,
            thicknessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertNull(empty.texture)
        assertEquals(TransmissionThicknessChannelMask.NONE, empty.channelMask, 1e-6f)
        assertFalse(empty.usingPackedRg)
        assertFalse(empty.needsPacking)

        val transOnly = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transId,
            transmissionTransform = transXf,
            thicknessTextureId = null,
            thicknessTransform = id,
            transmissionTexture = "T",
            thicknessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("T", transOnly.texture)
        assertEquals(transXf, transOnly.transmissionTransform)
        assertEquals(TransmissionThicknessChannelMask.TRANSMISSION, transOnly.channelMask, 1e-6f)
        assertFalse(transOnly.usingPackedRg)
        assertFalse(transOnly.needsPacking)

        val thickOnly = resolveProgressiveTransmissionThickness(
            transmissionTextureId = null,
            transmissionTransform = id,
            thicknessTextureId = thickId,
            thicknessTransform = thickXf,
            transmissionTexture = null,
            thicknessTexture = "H",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("H", thickOnly.texture)
        assertEquals(thickXf, thickOnly.thicknessTransform)
        assertEquals(TransmissionThicknessChannelMask.THICKNESS, thickOnly.channelMask, 1e-6f)
        assertFalse(thickOnly.usingPackedRg)
        assertFalse(thickOnly.needsPacking)

        val shared = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transId,
            transmissionTransform = transXf,
            thicknessTextureId = transId,
            thicknessTransform = thickXf,
            transmissionTexture = "SHARED",
            thicknessTexture = "SHARED",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("SHARED", shared.texture)
        assertEquals(transXf, shared.transmissionTransform)
        assertEquals(thickXf, shared.thicknessTransform)
        assertEquals(TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS, shared.channelMask, 1e-6f)
        assertFalse(shared.usingPackedRg)
        assertFalse(shared.needsPacking)

        val splitFallback = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transId,
            transmissionTransform = transXf,
            thicknessTextureId = thickId,
            thicknessTransform = thickXf,
            transmissionTexture = "T",
            thicknessTexture = "H",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("T", splitFallback.texture)
        assertEquals(TransmissionThicknessChannelMask.TRANSMISSION, splitFallback.channelMask, 1e-6f)
        assertFalse(splitFallback.usingPackedRg)
        assertTrue(splitFallback.needsPacking)

        val splitFallbackThickOnly = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transId,
            transmissionTransform = transXf,
            thicknessTextureId = thickId,
            thicknessTransform = thickXf,
            transmissionTexture = null,
            thicknessTexture = "H",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("H", splitFallbackThickOnly.texture)
        assertEquals(TransmissionThicknessChannelMask.THICKNESS, splitFallbackThickOnly.channelMask, 1e-6f)
        assertFalse(splitFallbackThickOnly.usingPackedRg)
        assertTrue(splitFallbackThickOnly.needsPacking)

        val splitPacked = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transId,
            transmissionTransform = transXf,
            thicknessTextureId = thickId,
            thicknessTransform = thickXf,
            transmissionTexture = "T",
            thicknessTexture = "H",
            packedTexture = "PACKED",
            packedTransform = id,
        )
        assertEquals("PACKED", splitPacked.texture)
        assertEquals(id, splitPacked.transmissionTransform)
        assertEquals(id, splitPacked.thicknessTransform)
        assertEquals(TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS, splitPacked.channelMask, 1e-6f)
        assertTrue(splitPacked.usingPackedRg)
        assertFalse(splitPacked.needsPacking)
    }

    @Test
    fun packSplitTransmissionThicknessRgPreservesChannelsFastPathAndMips() {
        val xf = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 2f)
        val trans = solidRgba(width = 4, height = 4, r = 200, g = 10)
        val thick = solidRgba(width = 4, height = 4, r = 50, g = 120)

        val packed = requireNotNull(
            packSplitTransmissionThicknessRg(
                transmissionData = trans,
                thicknessData = thick,
                transmissionTransform = xf,
                thicknessTransform = xf,
                maxDimension = 64,
            ),
        )
        assertFalse("Matching transforms and dims should use fast path", packed.bakedTransforms)
        assertEquals(xf, packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(4, packed.data.height)
        assertEquals(TexturePixelFormat.RG8, packed.data.pixelFormat)
        assertEquals(3, packed.data.levels.size)
        val level0 = packed.data.levels[0]
        assertEquals(4 * 4 * 2, level0.size)
        for (i in 0 until 16) {
            assertEquals(200, level0[i * 2].toInt() and 0xFF)
            assertEquals(120, level0[i * 2 + 1].toInt() and 0xFF)
        }
    }

    @Test
    fun packSplitTransmissionThicknessRgBakesDistinctTransformsAndDifferentDims() {
        // 2x1 transmission: left pixel R=40, right pixel R=220
        val trans = TextureData(
            width = 2,
            height = 1,
            hasAlpha = false,
            levels = listOf(
                byteArrayOf(
                    40.toByte(),
                    0,
                    0,
                    255.toByte(),
                    220.toByte(),
                    0,
                    0,
                    255.toByte(),
                ),
            ),
        )
        // 4x2 solid thickness: G=180
        val thick = solidRgba(width = 4, height = 2, r = 0, g = 180)
        val shiftedXf = TextureTransform(offsetU = 0.5f)

        val packed = requireNotNull(
            packSplitTransmissionThicknessRg(
                transmissionData = trans,
                thicknessData = thick,
                transmissionTransform = shiftedXf,
                thicknessTransform = TextureTransform(),
                maxDimension = 4,
            ),
        )
        assertTrue("Distinct transforms must be baked into packed RG texture", packed.bakedTransforms)
        assertEquals(TextureTransform(), packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(2, packed.data.height)
        assertEquals(TexturePixelFormat.RG8, packed.data.pixelFormat)
        val level0 = packed.data.levels[0]
        // All G channels must be 180
        for (i in 0 until 8) {
            assertEquals(180, level0[i * 2 + 1].toInt() and 0xFF)
        }
    }

    @Test
    fun nonPeriodicDistinctTransformsNeverBakeOrUseWrongRepeatingTile() {
        val fractional = TextureTransform(scaleU = 0.5f)
        val rotated = TextureTransform(rotation = 0.3f)
        val identity = TextureTransform()
        val trans = solidRgba(width = 4, height = 4, r = 200, g = 10)
        val thick = solidRgba(width = 4, height = 4, r = 50, g = 120)

        // Mesh UVs are not restricted to [0,1]. A half-scale map repeats every 2 original
        // UV units, so baking one unit and then repeating it cannot reproduce the source.
        // At U=1.2, the real map samples U=0.6, not the baked tile's wrapped U=0.1.
        assertEquals(0.6f, 1.2f * fractional.scaleU, 1e-6f)
        assertEquals(0.1f, (1.2f - 1f) * fractional.scaleU, 1e-6f)
        assertFalse(canPackTransmissionThicknessTransforms(fractional, identity))
        assertFalse(canPackTransmissionThicknessTransforms(rotated, identity))
        assertTrue(canPackTransmissionThicknessTransforms(fractional, fractional))
        assertTrue(canPackTransmissionThicknessTransforms(TextureTransform(scaleU = 2f), identity))
        assertNull(packSplitTransmissionThicknessRg(trans, thick, fractional, identity))
        assertNull(packSplitTransmissionThicknessRg(trans, thick, rotated, identity))
        val shared = requireNotNull(packSplitTransmissionThicknessRg(trans, thick, fractional, fractional))
        assertEquals(fractional, shared.outputTransform)
        assertFalse(shared.bakedTransforms)

        val fallback = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transId,
            transmissionTransform = fractional,
            thicknessTextureId = thickId,
            thicknessTransform = identity,
            transmissionTexture = "T",
            thicknessTexture = "H",
            packedTexture = "UNSAFE",
            packedTransform = identity,
        )
        assertEquals("T", fallback.texture)
        assertEquals(fractional, fallback.transmissionTransform)
        assertEquals(TransmissionThicknessChannelMask.TRANSMISSION, fallback.channelMask, 0f)
        assertFalse(fallback.usingPackedRg)
        assertFalse(fallback.needsPacking)

        val cache = SplitTransmissionThicknessPackCache()
        try {
            val fetches = AtomicInteger()
            val key = SplitTransmissionThicknessKey(transId, fractional, thickId, identity, 16)
            assertNull(
                cache.getOrEnqueue(
                    key = key,
                    fetchUncompressed = { _, _ ->
                        val _ = fetches.incrementAndGet()
                        trans
                    },
                ),
            )
            assertEquals(0, fetches.get())
        } finally {
            cache.close()
        }
    }

    @Test
    fun splitTransmissionThicknessPackCacheRejectsDisallowedIdsAndCachesAsyncResults() {
        val cache = SplitTransmissionThicknessPackCache()
        try {
            val fetchCalls = AtomicInteger(0)
            val disallowedKey = SplitTransmissionThicknessKey(
                transmissionTextureId = UUID(0L, 0L),
                transmissionTransform = TextureTransform(),
                thicknessTextureId = thickId,
                thicknessTransform = TextureTransform(),
                targetMaxDimension = 16,
            )
            assertTrue(disallowedKey.hasDisallowedTextureId())
            assertNull(
                cache.getOrEnqueue(
                    key = disallowedKey,
                    fetchUncompressed = { _, _ ->
                        fetchCalls.incrementAndGet()
                        null
                    },
                    onReady = {},
                ),
            )
            assertEquals(0, fetchCalls.get())

            val validKey = SplitTransmissionThicknessKey(
                transmissionTextureId = transId,
                transmissionTransform = TextureTransform(),
                thicknessTextureId = thickId,
                thicknessTransform = TextureTransform(),
                targetMaxDimension = 16,
            )
            val readyLatch = CountDownLatch(1)
            val first = cache.getOrEnqueue(
                key = validKey,
                fetchUncompressed = { id, _ ->
                    fetchCalls.incrementAndGet()
                    if (id == transId) solidRgba(4, 4, r = 210, g = 0) else solidRgba(4, 4, r = 0, g = 90)
                },
                onReady = { readyLatch.countDown() },
            )
            assertNull(first)
            assertTrue("Async pack should complete promptly", readyLatch.await(5, TimeUnit.SECONDS))
            val second = cache.getOrEnqueue(
                key = validKey,
                fetchUncompressed = { _, _ ->
                    fetchCalls.incrementAndGet()
                    null
                },
                onReady = {},
            )
            assertNotNull(second)
            assertSame(second, cache.get(validKey))
            assertEquals(2, fetchCalls.get())
            assertTrue(cache.totalBytes > 0L)

            cache.clear()
            assertNull(cache.get(validKey))
            assertEquals(0L, cache.totalBytes)
        } finally {
            cache.close()
        }
    }

    @Test
    fun sharedWorkerPermitLimiterCapsCombinedSpecularAndTransmissionJobsPerDeviceTier() = runBlocking {
        val processors = 8
        for (tier in listOf(DeviceTier.CONSTRAINED, DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val expectedLimit = SharedTextureStreamer.workerCountForDeviceTier(
                deviceTier = tier,
                availableProcessors = processors,
            )
            val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = expectedLimit)
            val limiterSignal = TestSignal()
            limiter.onStateChanged = { limiterSignal.signal() }
            val specCache = SplitSpecularPackCache(workerPermitLimiter = limiter)
            val transCache = SplitTransmissionThicknessPackCache(workerPermitLimiter = limiter)
            try {
                assertEquals(expectedLimit, specCache.maxConcurrentWorkers)
                assertEquals(expectedLimit, transCache.maxConcurrentWorkers)

                val totalJobsPerCache = expectedLimit + 2
                val totalJobs = totalJobsPerCache * 2
                val activeJobs = AtomicInteger(0)
                val maxObservedActive = AtomicInteger(0)
                val firstWaveEntered = CountDownLatch(expectedLimit)
                val releaseGate = CompletableDeferred<Unit>()
                val allCompleted = CountDownLatch(totalJobs)

                val recordEntryAndWait: suspend (UUID, Int) -> TextureData = { _, _ ->
                    val current = activeJobs.incrementAndGet()
                    val _ = maxObservedActive.accumulateAndGet(current, ::maxOf)
                    firstWaveEntered.countDown()
                    try {
                        releaseGate.await()
                    } finally {
                        val _ = activeJobs.decrementAndGet()
                    }
                    solidRgba(4, 4, r = 180, g = 110, b = 60, a = 200)
                }

                val specKeys = List(totalJobsPerCache) {
                    SplitSpecularKey(
                        specularTextureId = UUID.randomUUID(),
                        specularTextureTransform = TextureTransform(),
                        specularColorTextureId = UUID.randomUUID(),
                        specularColorTextureTransform = TextureTransform(),
                        targetMaxDimension = 8,
                    )
                }
                val transKeys = List(totalJobsPerCache) {
                    SplitTransmissionThicknessKey(
                        transmissionTextureId = UUID.randomUUID(),
                        transmissionTransform = TextureTransform(),
                        thicknessTextureId = UUID.randomUUID(),
                        thicknessTransform = TextureTransform(),
                        targetMaxDimension = 8,
                    )
                }

                for (i in 0 until totalJobsPerCache) {
                    assertNull(
                        specCache.getOrEnqueue(
                            key = specKeys[i],
                            fetchUncompressed = { id, dim ->
                                // Suspend only on the first fetch call per job so each job holds 1 permit cleanly.
                                if (id == specKeys[i].specularColorTextureId) {
                                    recordEntryAndWait(id, dim)
                                } else {
                                    solidRgba(4, 4, r = 180, g = 110, b = 60, a = 200)
                                }
                            },
                            onReady = { allCompleted.countDown() },
                        ),
                    )
                    assertNull(
                        transCache.getOrEnqueue(
                            key = transKeys[i],
                            fetchUncompressed = { id, dim ->
                                if (id == transKeys[i].transmissionTextureId) {
                                    recordEntryAndWait(id, dim)
                                } else {
                                    solidRgba(4, 4, r = 0, g = 90)
                                }
                            },
                            onReady = { allCompleted.countDown() },
                        ),
                    )
                }

                assertTrue(
                    "First wave of $expectedLimit workers should enter promptly on tier $tier",
                    firstWaveEntered.await(5, TimeUnit.SECONDS),
                )
                // Wait until all remaining queued coroutines have parked on the shared permit limiter.
                limiterSignal.awaitConditionBlocking(
                    timeoutMs = 5_000L,
                    what = "${totalJobs - expectedLimit} queued waiters on $tier",
                ) {
                    limiter.pendingWaiterCount >= totalJobs - expectedLimit
                }
                assertTrue(
                    "Combined active workers (${maxObservedActive.get()}) must not exceed $expectedLimit on $tier",
                    maxObservedActive.get() <= expectedLimit,
                )
                assertEquals(expectedLimit, limiter.activeWorkerCount)

                val _ = releaseGate.complete(Unit)
                assertTrue(
                    "All $totalJobs specular and transmission pack jobs should complete on $tier",
                    allCompleted.await(5, TimeUnit.SECONDS),
                )
                assertTrue(
                    "Peak combined concurrency (${maxObservedActive.get()}) must never exceed $expectedLimit on $tier",
                    maxObservedActive.get() <= expectedLimit,
                )
                limiterSignal.awaitConditionBlocking(timeoutMs = 2_000L, what = "limiter activeWorkerCount == 0") {
                    limiter.activeWorkerCount == 0
                }
                assertEquals(0, limiter.activeWorkerCount)
            } finally {
                specCache.close()
                transCache.close()
            }
        }
    }

    @Test
    fun sharedRenderResourcePoolSizesTransmissionCacheFromDedicatedBudgetAndSharesWorkerCap() {
        val pool = SharedRenderResourcePool(isLowRamDevice = true)
        try {
            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 192L * 1024L * 1024L,
                totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
                vramBudgetMb = 256,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            pool.applyBudgetProfile(constrainedProfile)

            assertNotEquals(
                "Transmission and specular CPU byte budgets should be distinct",
                constrainedProfile.splitSpecularPackCacheBytes,
                constrainedProfile.splitTransmissionThicknessPackCacheBytes,
            )
            assertEquals(
                constrainedProfile.splitTransmissionThicknessPackCacheBytes,
                pool.splitTransmissionThicknessPackCache.maxBytes,
            )
            assertEquals(
                constrainedProfile.splitTransmissionThicknessPackCacheEntries,
                pool.splitTransmissionThicknessPackCache.maxEntries,
            )
            assertEquals(1, pool.splitSpecularPackCache.maxConcurrentWorkers)
            assertEquals(1, pool.splitTransmissionThicknessPackCache.maxConcurrentWorkers)

            val poolLimiterSignal = TestSignal()
            pool.splitPackWorkerPermitLimiter.onStateChanged = { poolLimiterSignal.signal() }
            val active = AtomicInteger(0)
            val maxObserved = AtomicInteger(0)
            val entered = CountDownLatch(1)
            val releaseGate = CompletableDeferred<Unit>()
            val completed = CountDownLatch(2)

            val specKey = SplitSpecularKey(
                specularTextureId = UUID.randomUUID(),
                specularTextureTransform = TextureTransform(),
                specularColorTextureId = UUID.randomUUID(),
                specularColorTextureTransform = TextureTransform(),
                targetMaxDimension = 8,
            )
            val transKey = SplitTransmissionThicknessKey(
                transmissionTextureId = UUID.randomUUID(),
                transmissionTransform = TextureTransform(),
                thicknessTextureId = UUID.randomUUID(),
                thicknessTransform = TextureTransform(),
                targetMaxDimension = 8,
            )

            assertNull(
                pool.splitSpecularPackCache.getOrEnqueue(
                    key = specKey,
                    fetchUncompressed = { id, _ ->
                        if (id == specKey.specularColorTextureId) {
                            val current = active.incrementAndGet()
                            val _ = maxObserved.accumulateAndGet(current, ::maxOf)
                            entered.countDown()
                            try {
                                releaseGate.await()
                            } finally {
                                val _ = active.decrementAndGet()
                            }
                        }
                        solidRgba(4, 4, r = 200, g = 100, b = 50, a = 255)
                    },
                    onReady = { completed.countDown() },
                ),
            )
            assertNull(
                pool.splitTransmissionThicknessPackCache.getOrEnqueue(
                    key = transKey,
                    fetchUncompressed = { id, _ ->
                        if (id == transKey.transmissionTextureId) {
                            val current = active.incrementAndGet()
                            val _ = maxObserved.accumulateAndGet(current, ::maxOf)
                            entered.countDown()
                            try {
                                releaseGate.await()
                            } finally {
                                val _ = active.decrementAndGet()
                            }
                        }
                        solidRgba(4, 4, r = 200, g = 120)
                    },
                    onReady = { completed.countDown() },
                ),
            )

            assertTrue(entered.await(5, TimeUnit.SECONDS))
            poolLimiterSignal.awaitConditionBlocking(timeoutMs = 5_000L, what = "second pack job queued on shared limiter") {
                pool.splitPackWorkerPermitLimiter.pendingWaiterCount >= 1
            }
            assertEquals(1, maxObserved.get())

            val _ = releaseGate.complete(Unit)
            assertTrue(completed.await(5, TimeUnit.SECONDS))
            assertEquals(1, maxObserved.get())
        } finally {
            pool.shutdown()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun boundedAdmissionAndClearCancelStaleSharedPermitWork() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 1)
        val specCache = SplitSpecularPackCache(maxEntries = 2, workerScope = scope, ownsScope = false, workerPermitLimiter = limiter)
        val transCache = SplitTransmissionThicknessPackCache(maxEntries = 2, workerScope = scope, ownsScope = false, workerPermitLimiter = limiter)
        var staleFetches = 0
        val neverReady: suspend (UUID, Int) -> TextureData? = { _, _ ->
            staleFetches++
            awaitCancellation()
        }
        fun specKey() = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        fun transKey() = SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        try {
            repeat(100) {
                assertNull(specCache.getOrEnqueue(specKey(), neverReady))
                assertNull(transCache.getOrEnqueue(transKey(), neverReady))
            }
            assertEquals(2, specCache.pendingJobCount)
            assertEquals(2, transCache.pendingJobCount)
            runCurrent()
            // 1 active worker starts both paired texture fetches concurrently under its single permit.
            assertEquals(2, staleFetches)
            assertEquals(1, limiter.activeWorkerCount)

            specCache.clear()
            transCache.clear()
            assertEquals(0, specCache.pendingJobCount)
            assertEquals(0, transCache.pendingJobCount)
            val next = transKey()
            assertNull(transCache.getOrEnqueue(next, { _, _ -> solidRgba(4, 4, r = 200, g = 120) }))
            runCurrent()
            assertNotNull(transCache.get(next))
            assertEquals(2, staleFetches)
            assertEquals(0, limiter.activeWorkerCount)
            assertEquals(0, transCache.pendingJobCount)

            // Cancellation before the worker body starts must also release admission.
            val beforeStart = specKey()
            assertNull(specCache.getOrEnqueue(beforeStart, neverReady))
            assertEquals(1, specCache.pendingJobCount)
            scope.cancel()
            runCurrent()
            assertEquals(0, specCache.pendingJobCount)
            assertEquals(2, staleFetches)
            assertEquals(0, limiter.activeWorkerCount)
        } finally {
            specCache.close()
            transCache.close()
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun canceledHandedOffWaiterReleasesPermitToFollowingWaiter() = runTest {
        val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 1)
        limiter.acquire()
        var secondEntered = false
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.acquire()
            try {
                awaitCancellation()
            } finally {
                limiter.release()
            }
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.acquire()
            try {
                secondEntered = true
            } finally {
                limiter.release()
            }
        }
        limiter.release()
        first.cancel()
        runCurrent()
        assertTrue(secondEntered)
        assertTrue(second.isCompleted)
        assertEquals(0, limiter.activeWorkerCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun splitTransmissionThicknessPackCacheFetchesPairConcurrentlyCancelsSiblingOnNullAndDeduplicatesSameId() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 1)
        val cache = SplitTransmissionThicknessPackCache(
            maxEntries = 4,
            workerScope = scope,
            ownsScope = false,
            workerPermitLimiter = limiter,
        )
        try {
            // 1. Both source fetches must start concurrently; awaiting each other's start barrier fails if serial.
            val transStarted = CompletableDeferred<Unit>()
            val thickStarted = CompletableDeferred<Unit>()
            val key = SplitTransmissionThicknessKey(transId, TextureTransform(), thickId, TextureTransform(), 8)
            var readyCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = key,
                    fetchUncompressed = { id, _ ->
                        if (id == transId) {
                            val _ = transStarted.complete(Unit)
                            thickStarted.await()
                            solidRgba(4, 4, r = 210, g = 0)
                        } else {
                            val _ = thickStarted.complete(Unit)
                            transStarted.await()
                            solidRgba(4, 4, r = 0, g = 90)
                        }
                    },
                    onReady = { readyCount++ },
                ),
            )
            runCurrent()
            assertTrue("Transmission fetch must have started", transStarted.isCompleted)
            assertTrue("Thickness fetch must have started concurrently", thickStarted.isCompleted)
            assertEquals(1, readyCount)
            assertNotNull(cache.get(key))
            assertEquals(0, limiter.activeWorkerCount)

            // 2. When either fetch returns null, the sibling fetch cancels immediately and nothing is cached.
            val failTransId = UUID.randomUUID()
            val failThickId = UUID.randomUUID()
            val failKey = SplitTransmissionThicknessKey(failTransId, TextureTransform(), failThickId, TextureTransform(), 8)
            val siblingStarted = CompletableDeferred<Unit>()
            var siblingCancelled = false
            var failReadyCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = failKey,
                    fetchUncompressed = { id, _ ->
                        if (id == failTransId) {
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
            assertTrue("Sibling fetch must be cancelled when first fetch returns null", siblingCancelled)
            assertEquals(0, failReadyCount)
            assertNull(cache.get(failKey))
            assertEquals(0, limiter.activeWorkerCount)

            // 3. Identical transmission and thickness IDs issue a single fetchUncompressed call.
            val sharedId = UUID.randomUUID()
            val sameIdKey = SplitTransmissionThicknessKey(sharedId, TextureTransform(), sharedId, TextureTransform(), 8)
            var sameIdFetchCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = sameIdKey,
                    fetchUncompressed = { id, _ ->
                        assertEquals(sharedId, id)
                        sameIdFetchCount++
                        solidRgba(4, 4, r = 180, g = 75)
                    },
                ),
            )
            runCurrent()
            assertEquals(1, sameIdFetchCount)
            assertNotNull(cache.get(sameIdKey))
        } finally {
            cache.close()
            scope.cancel()
        }
    }
}
