package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestSignal
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.FilamentPreparationConfig
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import app.linkpoint.viewer.world.shared.TextureStreamState
import app.linkpoint.viewer.world.shared.toTextureStreamerTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class SharedTextureStreamerWorkerPoolTest {
    private fun loadJ2kFixture(): ByteArray {
        val j2kFile = listOf(
            File("core/src/test/resources/j2k/rev5.j2k"),
            File("../core/src/test/resources/j2k/rev5.j2k"),
        ).firstOrNull { it.exists() }
            ?: error("Could not locate rev5.j2k fixture from ${File(".").absolutePath}")
        return j2kFile.readBytes()
    }

    private fun stubHttp(j2kBytes: ByteArray): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, j2kBytes)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private class CapturingManualExecutor : AbstractExecutorService() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        private val shutDown = AtomicBoolean(false)
        val taskSubmitted = TestSignal()

        val pendingCount: Int get() = queue.size

        override fun execute(command: Runnable) {
            val _ = queue.add(command)
            taskSubmitted.signal()
        }

        fun pollAll(): List<Runnable> {
            val drained = ArrayList<Runnable>()
            while (true) {
                val task = queue.poll() ?: break
                drained += task
            }
            return drained
        }

        override fun shutdown() {
            shutDown.set(true)
        }

        override fun shutdownNow(): MutableList<Runnable> {
            shutDown.set(true)
            return pollAll().toMutableList()
        }

        override fun isShutdown(): Boolean = shutDown.get()

        override fun isTerminated(): Boolean = shutDown.get() && queue.isEmpty()

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = isTerminated
    }

    @Test
    fun workerCountForDeviceTierMatchesTierAndProcessorCaps() {
        for (processors in listOf(0, 1, 2, 3, 4, 6, 8, 12, 16, 32)) {
            assertEquals(
                "CONSTRAINED must always stay capped at 1 worker for processors=$processors",
                1,
                SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.CONSTRAINED, processors),
            )
        }

        assertEquals(1, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 1))
        assertEquals(1, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 2))
        assertEquals(1, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 3))
        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 4))
        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 6))
        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 8))
        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD, 16))

        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 1))
        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 2))
        assertEquals(2, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 4))
        assertEquals(3, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 6))
        assertEquals(4, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 8))
        assertEquals(4, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 12))
        assertEquals(4, SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END, 32))
    }

    @Test
    fun applyBudgetProfileResizesOwnedPoolAndIgnoresExternalExecutor() {
        val ownedPool = SharedRenderResourcePool()
        val lowRamPool = SharedRenderResourcePool(isLowRamDevice = true)
        val externalExecutor = ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
        )
        val injectedPool = SharedRenderResourcePool(streamerWorkerExecutor = externalExecutor)
        try {
            assertTrue(
                "Owned worker pool must enable core thread timeout",
                ownedPool.textureStreamer.allowsWorkerCoreThreadTimeOut(),
            )
            assertEquals(1, lowRamPool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(1, lowRamPool.textureStreamer.currentWorkerPoolMaxSize())

            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 256L * 1024L * 1024L,
                totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
                isLowRamDevice = true,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            val standardProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * 1024L * 1024L,
                totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
                deviceTier = DeviceTier.STANDARD,
            )
            val highEndProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * 1024L * 1024L,
                totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
                deviceTier = DeviceTier.HIGH_END,
            )

            ownedPool.applyBudgetProfile(constrainedProfile)
            assertEquals(1, ownedPool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(1, ownedPool.textureStreamer.currentWorkerPoolMaxSize())

            val expectedHighEnd = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END)
            ownedPool.applyBudgetProfile(highEndProfile)
            assertEquals(expectedHighEnd, ownedPool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(expectedHighEnd, ownedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertTrue(expectedHighEnd in 2..SharedTextureStreamer.MAX_WORKER_THREADS)

            val expectedStandard = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD)
            ownedPool.applyBudgetProfile(standardProfile)
            assertEquals(expectedStandard, ownedPool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(expectedStandard, ownedPool.textureStreamer.currentWorkerPoolMaxSize())

            // Shrinking back to CONSTRAINED must lower core before max cleanly.
            ownedPool.applyBudgetProfile(constrainedProfile)
            assertEquals(1, ownedPool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(1, ownedPool.textureStreamer.currentWorkerPoolMaxSize())

            // External executor must not be resized by applyBudgetProfile or shut down by pool.shutdown().
            injectedPool.applyBudgetProfile(highEndProfile)
            assertEquals(1, externalExecutor.corePoolSize)
            assertEquals(1, externalExecutor.maximumPoolSize)
            injectedPool.shutdown()
            assertFalse("Injected executor must not be shut down by SharedRenderResourcePool.shutdown()", externalExecutor.isShutdown)
        } finally {
            ownedPool.shutdown()
            lowRamPool.shutdown()
            externalExecutor.shutdownNow()
        }
    }

    @Test
    fun highEndOwnedPoolPreparesTexturesConcurrentlyWithNamedDaemonThreadsAndShutsDownCleanly() {
        val j2kBytes = loadJ2kFixture()
        val fetcherExecutor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(stubHttp(j2kBytes), scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 8L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
        )
        try {
            pool.applyBudgetProfile(
                MemoryBudgetProfile.forDevice(
                    maxHeapBytes = 512L * 1024L * 1024L,
                    totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
                    deviceTier = DeviceTier.HIGH_END,
                ),
            )
            assertTrue(pool.textureStreamer.currentWorkerPoolMaxSize() >= 2)

            val parallelBarrier = CyclicBarrier(2)
            val completedLatch = CountDownLatch(2)
            val workerNames = ConcurrentHashMap.newKeySet<String>()
            val allDaemon = AtomicBoolean(true)

            pool.textureStreamer.onTexturePooled = { _, _ ->
                val current = Thread.currentThread()
                val _ = workerNames.add(current.name)
                if (!current.isDaemon) {
                    allDaemon.set(false)
                }
                val _ = parallelBarrier.await(5L, TimeUnit.SECONDS)
                completedLatch.countDown()
            }

            val idA = UUID.fromString("11111111-0000-0000-0000-000000000001")
            val idB = UUID.fromString("11111111-0000-0000-0000-000000000002")
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = idA,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = idB,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 2f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(2, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertTrue(
                "Two worker threads must reach the parallel barrier concurrently on HIGH_END tier",
                completedLatch.await(10L, TimeUnit.SECONDS),
            )
            assertTrue("Expected at least 2 distinct worker threads, got $workerNames", workerNames.size >= 2)
            assertTrue(
                "All worker threads must match linkpoint-shared-tex-stream-<n>, got $workerNames",
                workerNames.all { it.matches(Regex("linkpoint-shared-tex-stream-\\d+")) },
            )
            assertTrue("All worker threads must be daemon threads", allDaemon.get())

            pool.shutdown()
            assertTrue(
                "SharedTextureStreamer.shutdown() must terminate all owned worker threads cleanly",
                pool.textureStreamer.awaitWorkerTermination(5L, TimeUnit.SECONDS),
            )
        } finally {
            pool.shutdown()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }

    @Test
    fun concurrentPreviewAndFullCompletionNeverDowngradesStatusOrCorruptsReadyBytes() {
        val j2kBytes = loadJ2kFixture()
        val fetcherExecutor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(stubHttp(j2kBytes), scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
        val capturingExecutor = CapturingManualExecutor()
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 8L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
            streamerWorkerExecutor = capturingExecutor,
        )
        val raceExecutor = Executors.newFixedThreadPool(2)
        try {
            // Case 1: Deterministic reverse-order race (full commits first, slower preview runs second).
            val idSeq = UUID.fromString("22222222-0000-0000-0000-000000000001")
            assertTrue(pool.prefetchTextureMipAsync(fetcher, idSeq, targetMaxDimension = 32, priorityScore = 1f))
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            capturingExecutor.taskSubmitted.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "preview mip task submitted",
            ) { capturingExecutor.pendingCount >= 1 }
            val previewTask = capturingExecutor.pollAll().single()

            // Upgrade same UUID to full resolution before preview commits.
            val immediatePreview = pool.requestTextureAsync(
                fetcher = fetcher,
                id = idSeq,
                priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                distanceSq = 0f,
                targetMaxDimension = 128,
                highPriority = true,
            )
            if (immediatePreview != null) {
                assertTrue(immediatePreview.data.isPreviewMip)
            }
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            capturingExecutor.taskSubmitted.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "full-res task submitted",
            ) { capturingExecutor.pendingCount >= 1 }
            val fullTask = capturingExecutor.pollAll().single()

            // Run full-resolution task first, then slower preview task.
            fullTask.run()
            val fullEntry = pool.peekTexture(idSeq)
            assertNotNull(fullEntry)
            assertFalse(fullEntry!!.data.isPreviewMip)
            assertEquals(TextureStreamState.POOLED_FULL, pool.textureStreamer.streamState(idSeq))
            val fullReadyBytes = pool.textureStreamer.readyForGpuBytes
            assertEquals(fullEntry.totalBytes, fullReadyBytes)

            previewTask.run()
            val afterPreview = pool.peekTexture(idSeq)
            assertNotNull(afterPreview)
            assertFalse("Slower preview mip must not replace full-res entry", afterPreview!!.data.isPreviewMip)
            assertEquals(
                "Slower preview mip must not downgrade StreamTrack.status from POOLED_FULL",
                TextureStreamState.POOLED_FULL,
                pool.textureStreamer.streamState(idSeq),
            )
            assertEquals(
                "Slower preview mip must not overwrite full-res readyForGpuBytes",
                fullReadyBytes,
                pool.textureStreamer.readyForGpuBytes,
            )

            // Case 2: True parallel race across two threads using a CyclicBarrier.
            repeat(8) { iteration ->
                pool.clear()
                val raceId = UUID.fromString("33333333-0000-0000-0000-${String.format(Locale.ROOT, "%012d", iteration)}")
                assertTrue(pool.prefetchTextureMipAsync(fetcher, raceId, targetMaxDimension = 32, priorityScore = 1f))
                assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
                capturingExecutor.taskSubmitted.awaitConditionBlocking(
                    timeoutMs = 5_000L,
                    what = "race preview task submitted",
                ) { capturingExecutor.pendingCount >= 1 }
                val racePreviewTask = capturingExecutor.pollAll().single()

                val raceImmediatePreview = pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = raceId,
                    priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                    distanceSq = 0f,
                    targetMaxDimension = 128,
                    highPriority = true,
                )
                if (raceImmediatePreview != null) {
                    assertTrue(raceImmediatePreview.data.isPreviewMip)
                }
                assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
                capturingExecutor.taskSubmitted.awaitConditionBlocking(
                    timeoutMs = 5_000L,
                    what = "race full task submitted",
                ) { capturingExecutor.pendingCount >= 1 }
                val raceFullTask = capturingExecutor.pollAll().single()

                val startBarrier = CyclicBarrier(2)
                val doneLatch = CountDownLatch(2)
                raceExecutor.execute {
                    val _ = startBarrier.await(5L, TimeUnit.SECONDS)
                    racePreviewTask.run()
                    doneLatch.countDown()
                }
                raceExecutor.execute {
                    val _ = startBarrier.await(5L, TimeUnit.SECONDS)
                    raceFullTask.run()
                    doneLatch.countDown()
                }
                assertTrue(doneLatch.await(10L, TimeUnit.SECONDS))

                val finalEntry = pool.peekTexture(raceId)
                assertNotNull(finalEntry)
                assertFalse(finalEntry!!.data.isPreviewMip)
                assertEquals(TextureStreamState.POOLED_FULL, pool.textureStreamer.streamState(raceId))
                assertEquals(finalEntry.totalBytes, pool.textureStreamer.readyForGpuBytes)
            }
        } finally {
            pool.shutdown()
            capturingExecutor.shutdown()
            raceExecutor.shutdownNow()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }

    @Test
    fun epochFencingBlocksConcurrentStaleWorkersOnClearAndTrimMemory() {
        val j2kBytes = loadJ2kFixture()
        val fetcherExecutor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(stubHttp(j2kBytes), scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
        val capturingExecutor = CapturingManualExecutor()
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 8L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
            streamerWorkerExecutor = capturingExecutor,
        )
        val workerThreads = Executors.newFixedThreadPool(2)
        val pooledCallbacks = AtomicInteger(0)
        pool.textureStreamer.onTexturePooled = { _, _ ->
            val _ = pooledCallbacks.incrementAndGet()
        }
        try {
            fun verifyMultiWorkerEpochFence(clearAction: () -> Unit, prefix: String) {
                val id1 = UUID.fromString("$prefix-0000-0000-0000-000000000001")
                val id2 = UUID.fromString("$prefix-0000-0000-0000-000000000002")
                assertNull(pool.requestTextureAsync(fetcher, id1, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, 128))
                assertNull(pool.requestTextureAsync(fetcher, id2, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 2f, 128))
                assertEquals(2, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
                capturingExecutor.taskSubmitted.awaitConditionBlocking(
                    timeoutMs = 5_000L,
                    what = "both worker tasks queued before epoch fence",
                ) { capturingExecutor.pendingCount >= 2 }
                val tasks = capturingExecutor.pollAll()
                assertEquals(2, tasks.size)

                clearAction()

                val startBarrier = CyclicBarrier(2)
                val doneLatch = CountDownLatch(2)
                for (task in tasks) {
                    workerThreads.execute {
                        val _ = startBarrier.await(5L, TimeUnit.SECONDS)
                        task.run()
                        doneLatch.countDown()
                    }
                }
                assertTrue(doneLatch.await(10L, TimeUnit.SECONDS))
                assertNull(pool.peekTexture(id1))
                assertNull(pool.peekTexture(id2))
                assertEquals(0L, pool.textureStreamer.readyForGpuBytes)
                assertEquals(0, pool.stats().readyForGpuCount)
                assertEquals(0, pooledCallbacks.get())
            }

            verifyMultiWorkerEpochFence({ pool.clear() }, "44444444")
            verifyMultiWorkerEpochFence({ pool.trimMemory(aggressive = true) }, "55555555")
        } finally {
            pool.shutdown()
            capturingExecutor.shutdown()
            workerThreads.shutdownNow()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }

    @Test
    fun selfAvatarPreparationPreemptsQueuedPreviewMipTasksOnPriorityPool() {
        val j2kBytes = loadJ2kFixture()
        val fetcherExecutor = Executors.newFixedThreadPool(4)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(stubHttp(j2kBytes), scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
        // Use 1 owned worker thread backed by PriorityBlockingQueue so queued tasks are drained deterministically.
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 16L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
            isLowRamDevice = true,
        )
        try {
            assertTrue(
                "Owned worker pool must use PriorityBlockingQueue",
                pool.textureStreamer.isPriorityWorkerQueue(),
            )
            assertEquals(1, pool.textureStreamer.currentWorkerPoolMaxSize())

            val blockerId = UUID.fromString("66666666-0000-0000-0000-000000000000")
            val previewIds = listOf(
                UUID.fromString("66666666-0000-0000-0000-000000000001"),
                UUID.fromString("66666666-0000-0000-0000-000000000002"),
                UUID.fromString("66666666-0000-0000-0000-000000000003"),
            )
            val selfAvatarId = UUID.fromString("66666666-0000-0000-0000-000000000004")

            val blockerStarted = CountDownLatch(1)
            val releaseBlocker = CountDownLatch(1)
            val allDone = CountDownLatch(5)
            val completionOrder = Collections.synchronizedList(ArrayList<UUID>())

            pool.textureStreamer.onTexturePooled = { id, _ ->
                completionOrder += id
                if (id == blockerId) {
                    blockerStarted.countDown()
                    val _ = releaseBlocker.await(10L, TimeUnit.SECONDS)
                }
                allDone.countDown()
            }

            // 1. Occupy the single worker thread with blockerId.
            val workerQueueSignal = TestSignal()
            pool.textureStreamer.onWorkerTaskQueued = { workerQueueSignal.signal() }
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = blockerId,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 10f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertTrue("Blocker task must enter worker thread", blockerStarted.await(10L, TimeUnit.SECONDS))

            // 2. Enqueue 3 TIER_PREVIEW_MIP background prefetches first so they wait in PriorityBlockingQueue.
            for ((index, previewId) in previewIds.withIndex()) {
                assertTrue(
                    pool.prefetchTextureMipAsync(
                        fetcher = fetcher,
                        id = previewId,
                        targetMaxDimension = 32,
                        priorityScore = index.toFloat(),
                    ),
                )
            }
            assertEquals(3, pool.pumpAsyncStreams(fetcher, maxDispatches = 8, maxConcurrentPrefetchActive = 8))
            workerQueueSignal.awaitConditionBlocking(timeoutMs = 10_000L, what = "3 queued preview worker tasks") {
                pool.textureStreamer.pendingWorkerTaskCount() >= 3
            }
            assertEquals(3, pool.textureStreamer.pendingWorkerTaskCount())

            // 3. Submit a TIER_SELF_AVATAR texture while the 3 preview tasks are queued.
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = selfAvatarId,
                    priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                    distanceSq = 0f,
                    targetMaxDimension = 128,
                    highPriority = true,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 8))
            workerQueueSignal.awaitConditionBlocking(timeoutMs = 10_000L, what = "4 queued worker tasks") {
                pool.textureStreamer.pendingWorkerTaskCount() >= 4
            }
            assertEquals(4, pool.textureStreamer.pendingWorkerTaskCount())

            // 4. Release the blocker and verify TIER_SELF_AVATAR runs immediately ahead of all queued previews.
            releaseBlocker.countDown()
            assertTrue("All 5 preparation tasks must complete", allDone.await(10L, TimeUnit.SECONDS))
            assertEquals(5, completionOrder.size)
            assertEquals(blockerId, completionOrder[0])
            assertEquals(
                "TIER_SELF_AVATAR must preempt queued TIER_PREVIEW_MIP tasks in PriorityBlockingQueue",
                selfAvatarId,
                completionOrder[1],
            )
        } finally {
            pool.shutdown()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }

    @Test
    fun unpinnedNonPreviewFilamentEntriesDropRawLevelsAndDoubleReadyQueueCapacity() {
        val j2kBytes = loadJ2kFixture()
        val fetcherExecutor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(stubHttp(j2kBytes), scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
        val capturingExecutor = CapturingManualExecutor()
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 64L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
            streamerWorkerExecutor = capturingExecutor,
        )
        try {
            // 1. Unpinned non-preview Filament entry drops raw levels and counts only overhead + prepared bytes.
            pool.textureStreamer.updateFilamentPreparationConfig(
                preferCompactOpaqueRgb565 = false,
                supportsSrgb8A8 = true,
                supportsRgb565 = true,
                enabled = true,
            )
            val unpinnedId = UUID.fromString("77777777-0000-0000-0000-000000000001")
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = unpinnedId,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            capturingExecutor.taskSubmitted.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "unpinned filament task submitted",
            ) { capturingExecutor.pendingCount >= 1 }
            capturingExecutor.pollAll().forEach { it.run() }

            val unpinnedEntry = pool.peekTexture(unpinnedId)!!
            val unpinnedPrepared = unpinnedEntry.currentFilamentPrepared()!!
            assertTrue("Unpinned non-preview Filament entry must drop raw levels", unpinnedEntry.data.levels.isEmpty())
            assertEquals(SharedRenderResourcePool.TEXTURE_OBJECT_OVERHEAD_BYTES, unpinnedEntry.dataBytes)
            assertEquals(
                SharedRenderResourcePool.TEXTURE_OBJECT_OVERHEAD_BYTES + unpinnedPrepared.byteSize,
                unpinnedEntry.totalBytes,
            )

            // 2. Pinned entry (backend swap pin active) retains raw levels alongside prepared buffers.
            pool.beginBackendSwapPin()
            val pinnedId = UUID.fromString("77777777-0000-0000-0000-000000000002")
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = pinnedId,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 2f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            capturingExecutor.taskSubmitted.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "pinned filament task submitted",
            ) { capturingExecutor.pendingCount >= 1 }
            capturingExecutor.pollAll().forEach { it.run() }

            val pinnedEntry = pool.peekTexture(pinnedId)!!
            assertNotNull(pinnedEntry.currentFilamentPrepared())
            assertTrue("Pinned entry must retain raw bottom-up levels for zero-redecode GLES swap", pinnedEntry.data.levels.isNotEmpty())
            assertTrue(pinnedEntry.dataBytes > SharedRenderResourcePool.TEXTURE_OBJECT_OVERHEAD_BYTES)
            pool.endBackendSwapPin()

            // 3. Preview mip entry retains raw levels.
            val previewId = UUID.fromString("77777777-0000-0000-0000-000000000003")
            assertTrue(pool.prefetchTextureMipAsync(fetcher, previewId, targetMaxDimension = 32, priorityScore = 1f))
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            capturingExecutor.taskSubmitted.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "preview mip task submitted",
            ) { capturingExecutor.pendingCount >= 1 }
            capturingExecutor.pollAll().forEach { it.run() }

            val previewEntry = pool.peekTexture(previewId)!!
            assertTrue(previewEntry.data.isPreviewMip)
            assertTrue("Preview mip entry must retain raw levels", previewEntry.data.levels.isNotEmpty())

            // 4. GLES mode (enabled = false) skips preparation and retains raw levels.
            pool.textureStreamer.updateFilamentPreparationConfig(enabled = false)
            val glesId = UUID.fromString("77777777-0000-0000-0000-000000000004")
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = glesId,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 3f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            capturingExecutor.taskSubmitted.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "gles mode task submitted",
            ) { capturingExecutor.pendingCount >= 1 }
            capturingExecutor.pollAll().forEach { it.run() }

            val glesEntry = pool.peekTexture(glesId)!!
            assertNull(glesEntry.currentFilamentPrepared())
            assertTrue("GLES mode must retain raw bottom-up levels", glesEntry.data.levels.isNotEmpty())

            // 5. Verify 512x512 ready-queue capacity doubles at the 32 MiB maxReadyForGpuBytes cap.
            pool.clear()
            assertEquals(SharedTextureStreamer.DEFAULT_MAX_READY_FOR_GPU_BYTES, pool.textureStreamer.maxReadyForGpuBytes)
            val raw512 = TextureData(
                width = 512,
                height = 512,
                hasAlpha = false,
                levels = listOf(ByteArray(512 * 512 * 4) { 0xCC.toByte() }),
                usage = TextureUsage.SRGB_COLOR,
            )
            val preparedLevel0Rgba = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw512,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            val preparedSrgbMips = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw512,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = false,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            val raw512Linear = TextureData(
                width = 512,
                height = 512,
                hasAlpha = false,
                levels = raw512.levels,
                usage = TextureUsage.LINEAR_DATA,
            )
            val preparedLevel0Rgb565 = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw512Linear,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!

            val stripped512 = SharedTextureStreamer.stripRawLevels(raw512)
            assertEquals(
                SharedRenderResourcePool.TEXTURE_OBJECT_OVERHEAD_BYTES + preparedLevel0Rgba.byteSize,
                SharedRenderResourcePool.estimateTextureBytes(stripped512) + preparedLevel0Rgba.byteSize,
            )
            assertTrue(
                "Stripped 512x512 level-0 RGBA8 must be ~1.00 MiB (not 2.00 MiB)",
                SharedRenderResourcePool.estimateTextureBytes(stripped512) + preparedLevel0Rgba.byteSize < 1_060_000L,
            )
            assertTrue(
                "Stripped 512x512 10-level sRGB mip chain must be ~1.33 MiB (not 2.33 MiB)",
                SharedRenderResourcePool.estimateTextureBytes(stripped512) + preparedSrgbMips.byteSize < 1_410_000L,
            )
            assertTrue(
                "Stripped 512x512 level-0 RGB565 must be ~0.50 MiB (not 1.50 MiB)",
                SharedRenderResourcePool.estimateTextureBytes(stripped512) + preparedLevel0Rgb565.byteSize < 530_000L,
            )

            // 31 stripped 512x512 level-0 RGBA8 entries (~31.007 MiB) fit inside the 32 MiB ready-queue cap
            // without evicting any entry (whereas dual-buffered ~2.00 MiB entries capped out at 15-16).
            for (i in 0 until 31) {
                val id = UUID(0x7777_0000L, i.toLong())
                val _ = pool.putTexture(id, stripped512, filamentPrepared = preparedLevel0Rgba)
                assertTrue(
                    pool.enqueueReadyForGpuIfPooled(
                        id = id,
                        priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                        distanceSq = i.toFloat(),
                    ),
                )
            }
            assertEquals(
                "31 stripped 512x512 level-0 RGBA8 entries must fit inside the 32 MiB ready-queue cap",
                31,
                pool.stats().readyForGpuCount,
            )
            assertTrue(pool.textureStreamer.readyForGpuBytes <= pool.textureStreamer.maxReadyForGpuBytes)
        } finally {
            pool.shutdown()
            capturingExecutor.shutdown()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }

    @Test
    fun regressionGuardsPriorityMultiThreadPoolAndSingleBufferAccounting() {
        val pool = SharedRenderResourcePool()
        try {
            assertTrue(
                "SharedTextureStreamer must back its worker pool with PriorityBlockingQueue",
                pool.textureStreamer.isPriorityWorkerQueue(),
            )
            pool.applyBudgetProfile(
                MemoryBudgetProfile.forDevice(
                    maxHeapBytes = 512L * 1024L * 1024L,
                    totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
                    deviceTier = DeviceTier.HIGH_END,
                ),
            )
            assertTrue(
                "SharedTextureStreamer must not revert to single-thread execution on HIGH_END",
                pool.textureStreamer.currentWorkerPoolMaxSize() >= 2,
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun statsAndDiagnosticsTelemetryExposeLiveWorkerPoolSizing() {
        val pool = SharedRenderResourcePool()
        try {
            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 256L * 1024L * 1024L,
                totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
                isLowRamDevice = true,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            pool.applyBudgetProfile(constrainedProfile)
            assertEquals(1, pool.textureStreamer.stats().workerPoolCoreSize)
            assertEquals(1, pool.textureStreamer.stats().workerPoolMaxSize)
            val constrainedStats = pool.stats()
            assertEquals(1, constrainedStats.workerPoolCoreSize)
            assertEquals(1, constrainedStats.workerPoolMaxSize)
            val constrainedDiag = constrainedStats.toTextureStreamerTelemetry()
            assertEquals(1, constrainedDiag.workerPoolCoreSize)
            assertEquals(1, constrainedDiag.workerPoolMaxSize)

            val expectedHighEnd = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.HIGH_END)
            val highEndProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * 1024L * 1024L,
                totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
                deviceTier = DeviceTier.HIGH_END,
            )
            pool.applyBudgetProfile(highEndProfile)
            assertEquals(expectedHighEnd, pool.textureStreamer.stats().workerPoolCoreSize)
            assertEquals(expectedHighEnd, pool.textureStreamer.stats().workerPoolMaxSize)
            val highEndDiag = pool.stats().toTextureStreamerTelemetry()
            assertEquals(expectedHighEnd, highEndDiag.workerPoolCoreSize)
            assertEquals(expectedHighEnd, highEndDiag.workerPoolMaxSize)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun requestStreamAsyncRetriesTransientFailureAfterFetcherCooldownExpires() {
        val j2kBytes = loadJ2kFixture()
        val nowMs = AtomicLong(1_000L)
        val failHttp = AtomicBoolean(true)
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                return if (failHttp.get()) {
                    HttpResponse(503, ByteArray(0))
                } else {
                    HttpResponse(200, j2kBytes)
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val fetcherExecutor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(
            http = http,
            scope = scope,
            capability = { "https://sim.test/GetTexture" },
            maxDimension = 128,
            failureRetryAfterMs = 30_000L,
            failureClock = { nowMs.get() },
        )
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 8L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
        )
        try {
            val id = UUID.fromString("91000000-0000-0000-0000-000000000001")
            val failedLatch = CountDownLatch(1)
            val pooledLatch = CountDownLatch(1)
            pool.textureStreamer.onTextureFailed = { failedId ->
                if (failedId == id) failedLatch.countDown()
            }
            pool.textureStreamer.onTexturePooled = { pooledId, _ ->
                if (pooledId == id) pooledLatch.countDown()
            }

            // 1. Initial request fails transiently -> track marked FAILED and fetcher records cooldown tombstone.
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertTrue("Initial fetch must transition to FAILED", failedLatch.await(5L, TimeUnit.SECONDS))
            assertEquals(TextureStreamState.FAILED, pool.textureStreamer.streamState(id))
            assertNotNull("TextureFetcher must record a cooldown failure tombstone", fetcher.failure(id))
            val callsAfterFailure = httpCalls.get()
            assertTrue("Expected at least one HTTP attempt before failure", callsAfterFailure >= 1)

            // 2. While cooldown is active, requestStreamAsync short-circuits without re-queueing.
            val _ = nowMs.addAndGet(10_000L)
            assertNotNull(fetcher.failure(id))
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(TextureStreamState.FAILED, pool.textureStreamer.streamState(id))
            assertEquals(0, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertEquals(callsAfterFailure, httpCalls.get())

            // 3. Once cooldown expires, requestStreamAsync resets FAILED -> QUEUED and retries cleanly.
            failHttp.set(false)
            val _ = nowMs.addAndGet(20_000L)
            assertNull("Fetcher failure tombstone must expire after cooldown", fetcher.failure(id))
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                    targetMaxDimension = 128,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertEquals(TextureStreamState.QUEUED, pool.textureStreamer.streamState(id))
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertTrue("Retried texture must decode and pool after cooldown expiry", pooledLatch.await(10L, TimeUnit.SECONDS))
            assertEquals(TextureStreamState.POOLED_FULL, pool.textureStreamer.streamState(id))
            assertNotNull(pool.peekTexture(id))
            assertTrue("Retry must issue a new HTTP fetch", httpCalls.get() > callsAfterFailure)
        } finally {
            pool.shutdown()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }

    @Test
    fun prefetchMipAsyncRetriesTransientFailureAfterFetcherCooldownExpires() {
        val j2kBytes = loadJ2kFixture()
        val nowMs = AtomicLong(1_000L)
        val failHttp = AtomicBoolean(true)
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                return if (failHttp.get()) {
                    HttpResponse(503, ByteArray(0))
                } else {
                    HttpResponse(200, j2kBytes)
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val fetcherExecutor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + fetcherExecutor.asCoroutineDispatcher())
        val fetcher = TextureFetcher(
            http = http,
            scope = scope,
            capability = { "https://sim.test/GetTexture" },
            maxDimension = 128,
            failureRetryAfterMs = 30_000L,
            failureClock = { nowMs.get() },
        )
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 8L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
        )
        try {
            val id = UUID.fromString("92000000-0000-0000-0000-000000000001")
            val failedLatch = CountDownLatch(1)
            val pooledLatch = CountDownLatch(1)
            pool.textureStreamer.onTextureFailed = { failedId ->
                if (failedId == id) failedLatch.countDown()
            }
            pool.textureStreamer.onTexturePooled = { pooledId, _ ->
                if (pooledId == id) pooledLatch.countDown()
            }

            // 1. Initial prefetch fails transiently -> track marked FAILED and fetcher records cooldown tombstone.
            assertTrue(pool.prefetchTextureMipAsync(fetcher, id, targetMaxDimension = 32, priorityScore = 1f))
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertTrue("Initial mip prefetch must transition to FAILED", failedLatch.await(5L, TimeUnit.SECONDS))
            assertEquals(TextureStreamState.FAILED, pool.textureStreamer.streamState(id))
            assertNotNull("TextureFetcher must record a cooldown failure tombstone", fetcher.failure(id))
            val callsAfterFailure = httpCalls.get()
            assertTrue("Expected at least one HTTP attempt before failure", callsAfterFailure >= 1)

            // 2. While cooldown is active, prefetchMipAsync returns false without re-queueing.
            val _ = nowMs.addAndGet(10_000L)
            assertNotNull(fetcher.failure(id))
            assertFalse(pool.prefetchTextureMipAsync(fetcher, id, targetMaxDimension = 32, priorityScore = 1f))
            assertEquals(TextureStreamState.FAILED, pool.textureStreamer.streamState(id))
            assertEquals(0, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertEquals(callsAfterFailure, httpCalls.get())

            // 3. Once cooldown expires, prefetchMipAsync returns true, resets FAILED -> QUEUED, and retries cleanly.
            failHttp.set(false)
            val _ = nowMs.addAndGet(20_000L)
            assertNull("Fetcher failure tombstone must expire after cooldown", fetcher.failure(id))
            assertTrue(pool.prefetchTextureMipAsync(fetcher, id, targetMaxDimension = 32, priorityScore = 1f))
            assertEquals(TextureStreamState.QUEUED, pool.textureStreamer.streamState(id))
            assertEquals(1, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertTrue("Retried mip prefetch must decode and pool after cooldown expiry", pooledLatch.await(10L, TimeUnit.SECONDS))
            assertEquals(TextureStreamState.POOLED_PREVIEW, pool.textureStreamer.streamState(id))
            assertNotNull(pool.peekTexture(id))
            assertTrue("Retry must issue a new HTTP fetch", httpCalls.get() > callsAfterFailure)
        } finally {
            pool.shutdown()
            scope.cancel()
            fetcherExecutor.shutdownNow()
        }
    }
}
