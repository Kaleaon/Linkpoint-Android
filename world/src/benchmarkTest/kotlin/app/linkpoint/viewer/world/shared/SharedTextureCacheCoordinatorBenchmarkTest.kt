package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic JVM benchmark for [SharedTextureCacheCoordinator] covering per-frame priority
 * upload draining with VRAM-bounded LRU eviction and steady-state resident cache lookups/touches.
 */
class SharedTextureCacheCoordinatorBenchmarkTest {

    private data class FakeHandle(
        val handleId: Int,
        val isPreview: Boolean,
        val width: Int,
        val height: Int,
        val targetMaxDimension: Int = maxOf(width, height),
        val backingRgba: ByteArray? = null,
    )

    private class FakeBackend : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)
        var evictedCount = 0
            private set
        var uploadedMediaBytes = 0L
            private set

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview

        override fun targetMaxDimension(texture: FakeHandle): Int = texture.targetMaxDimension

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format == TexturePixelFormat.RGBA8

        override fun isValid(texture: FakeHandle): Boolean = texture.handleId != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
        ): FakeHandle = FakeHandle(
            handleId = nextId.getAndIncrement(),
            isPreview = data.isPreviewMip,
            width = data.width,
            height = data.height,
            targetMaxDimension = data.targetMaxDimension,
        )

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
        ): FakeHandle = FakeHandle(
            handleId = nextId.getAndIncrement(),
            isPreview = false,
            width = width,
            height = height,
            backingRgba = ByteArray(width * height * 4),
        )

        override fun uploadMediaSubRect(texture: FakeHandle, frame: MediaFrame) {
            val dst = texture.backingRgba ?: return
            val dstRowBytes = texture.width * 4
            val srcRowBytes = frame.dirtyWidth * 4
            if (frame.dirtyX == 0 && frame.dirtyY == 0 && frame.dirtyWidth == texture.width && frame.dirtyHeight == texture.height) {
                System.arraycopy(frame.rgba, 0, dst, 0, minOf(frame.rgba.size, dst.size))
                uploadedMediaBytes += frame.rgba.size.toLong()
                return
            }
            for (row in 0 until frame.dirtyHeight) {
                val srcOffset = row * srcRowBytes
                val dstOffset = ((frame.dirtyY + row) * dstRowBytes) + (frame.dirtyX * 4)
                if (dstOffset + srcRowBytes <= dst.size && srcOffset + srcRowBytes <= frame.rgba.size) {
                    System.arraycopy(frame.rgba, srcOffset, dst, dstOffset, srcRowBytes)
                    uploadedMediaBytes += srcRowBytes.toLong()
                }
            }
        }

        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) = Unit

        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) = Unit

        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeHandle) = Unit

        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeHandle) {
            evictedCount++
        }

        override fun destroyOnTeardown(texture: FakeHandle) = Unit
    }

    private fun dummyHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun sampleTexture(size: Int): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = false,
        levels = listOf(ByteArray(size * size * 4) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = size,
        pixelFormat = TexturePixelFormat.RGBA8,
    )

    @Test
    fun benchmarkUploadDrainEvictionAndResidentLookup() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val textureCount = 256
            val textureIds = Array(textureCount) { idx -> UUID(0x7E00L, idx.toLong() + 1L) }
            val sharedData = sampleTexture(64)
            val perTexBytes = TextureEviction.gpuBytes(sharedData)
            for (id in textureIds) {
                pool.putTexture(id, sharedData)
            }

            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            var nowMs = 1_000L

            fun createCoordinator(budgetBytes: Long): SharedTextureCacheCoordinator<FakeHandle> = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
                maxPreloadUploadsPerFrame = 16,
                maxUploadBytesPerFrame = 64L * 1024L * 1024L,
                clockMs = { nowMs },
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
                initialBudgetBytes = budgetBytes,
            )

            // Steady-state resident coordinator for lookup/touch benchmark.
            val residentCoordinator = createCoordinator(budgetBytes = perTexBytes * textureCount * 2L)
            residentCoordinator.beginFrameBudget()
            for (i in 0 until textureCount) {
                val id = textureIds[i]
                residentCoordinator.enqueuePriorityLocal(
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = (i + 1).toFloat(),
                    targetMaxDimension = 64,
                    highPriority = false,
                    colorSpace = TextureColorSpace.SRGB,
                )
            }
            repeat(textureCount / 64 + 1) {
                nowNs += 16_000_000L
                residentCoordinator.beginFrameBudget()
                val _ = residentCoordinator.drainPriorityQueueAndCollectUploaded(maxItems = 64)
            }

            fun runUploadAndEvictCycle(blackhole: BenchmarkBlackhole): Int {
                // Budget holds half of the textures so enforceBudget() exercises LRU eviction.
                val coord = createCoordinator(budgetBytes = perTexBytes * (textureCount / 2))
                var uploadedTotal = 0
                for (i in 0 until textureCount) {
                    val id = textureIds[i]
                    val cs = if (i % 3 == 0) TextureColorSpace.LINEAR else TextureColorSpace.SRGB
                    coord.enqueuePriorityLocal(
                        id = id,
                        priorityTier = if (i < 16) PriorityTextureLoadQueue.TIER_SELF_AVATAR else PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                        distanceSq = (i + 1).toFloat(),
                        targetMaxDimension = 64,
                        highPriority = i < 16,
                        colorSpace = cs,
                    )
                }
                repeat(4) {
                    nowNs += 16_000_000L
                    nowMs += 16L
                    coord.beginFrameBudget()
                    val uploaded = coord.drainPriorityQueueAndCollectUploaded(maxItems = 64)
                    uploadedTotal += uploaded.size
                    coord.enforceBudget()
                }
                blackhole.consume(uploadedTotal)
                blackhole.consume(coord.gpuTextureEvictions)
                return uploadedTotal
            }

            fun runResidentLookupBatch(blackhole: BenchmarkBlackhole): Int {
                var hits = 0
                nowNs += 16_000_000L
                residentCoordinator.beginFrameBudget()
                for (i in 0 until 1_000) {
                    val id = textureIds[i % textureCount]
                    val handle = residentCoordinator.peekResident(id, colorSpace = TextureColorSpace.SRGB)
                    if (handle != null) {
                        residentCoordinator.touch(id)
                        hits++
                        blackhole.consume(handle.handleId)
                    }
                }
                return hits
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            val warmupRounds = 60
            repeat(warmupRounds) {
                val _ = runUploadAndEvictCycle(blackhole)
            }

            val samples = 40
            val uploadBatch = 8
            val lookupBatch = 30
            val uploadSamplesNs = LongArray(samples)
            val lookupSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                repeat(uploadBatch) {
                    val uploaded = runUploadAndEvictCycle(blackhole)
                    blackhole.consume(uploaded)
                }
                uploadSamplesNs[s] = (System.nanoTime() - t0) / uploadBatch
            }

            repeat(warmupRounds) {
                val _ = runResidentLookupBatch(blackhole)
            }

            for (s in 0 until samples) {
                val t1 = System.nanoTime()
                repeat(lookupBatch) {
                    val hits = runResidentLookupBatch(blackhole)
                    blackhole.consume(hits)
                }
                lookupSamplesNs[s] = (System.nanoTime() - t1) / lookupBatch
            }

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected evictions during upload/evict benchmark", backend.evictedCount > 0)
            assertTrue("Expected blackhole to consume texture cache results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "upload_drain_and_eviction_256_textures",
                samplesNanos = uploadSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "resident_lookup_and_touch_1000_hits",
                samplesNanos = lookupSamplesNs,
                unit = "ms",
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun benchmarkMediaFrameUploads() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            var nowMs = 1_000L
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
                maxPreloadUploadsPerFrame = 16,
                maxUploadBytesPerFrame = 64L * 1024L * 1024L,
                clockMs = { nowMs },
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
                initialBudgetBytes = 64L * 1024L * 1024L,
            )

            val mediaId = UUID(0x7E01L, 42L)
            val width = 512
            val height = 288
            val fullPixels = ByteArray(width * height * 4) { idx -> (idx and 0xFF).toByte() }
            val fullFrame = MediaFrame(
                textureWidth = width,
                textureHeight = height,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = width,
                dirtyHeight = height,
                rgba = fullPixels,
            )
            // Initial creation outside measured loop.
            assertTrue(
                coordinator.updateMediaFrame(
                    id = mediaId,
                    frameData = fullFrame,
                    backgroundColorArgb = 0xFF000000.toInt(),
                    clearFirst = true,
                ),
            )

            fun runMediaUploadBatch(blackhole: BenchmarkBlackhole): Long {
                var uploaded = 0L
                repeat(8) { frameIdx ->
                    nowNs += 16_000_000L
                    nowMs += 16L
                    fullPixels[0] = (frameIdx and 0xFF).toByte()
                    val ok = coordinator.updateMediaFrame(
                        id = mediaId,
                        frameData = fullFrame,
                        backgroundColorArgb = 0xFF000000.toInt(),
                        clearFirst = false,
                    )
                    if (ok) uploaded += fullPixels.size.toLong()
                }
                val handle = coordinator.peekResident(mediaId, colorSpace = TextureColorSpace.SRGB)
                blackhole.consume(uploaded)
                blackhole.consume(handle?.backingRgba?.get(0)?.toInt() ?: 0)
                return uploaded
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            repeat(30) {
                val _ = runMediaUploadBatch(blackhole)
            }

            val samples = 40
            val batch = 4
            val mediaSamplesNs = LongArray(samples)
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                repeat(batch) {
                    val bytes = runMediaUploadBatch(blackhole)
                    blackhole.consume(bytes)
                }
                mediaSamplesNs[s] = (System.nanoTime() - t0) / batch
            }

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected non-stubbed media uploads to copy bytes", backend.uploadedMediaBytes > 0L)
            assertTrue("Expected blackhole to consume media upload results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "update_media_frame_512x288_8_frames",
                samplesNanos = mediaSamplesNs,
                unit = "ms",
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    private class SyntheticDrawnObject(
        val applied: Array<UUID?>,
        val appliedNormal: Array<UUID?>,
        val appliedMr: Array<UUID?>,
        val appliedOcclusion: Array<UUID?>,
        val appliedEmissive: Array<UUID?>,
        val appliedSpecular: Array<UUID?>,
        val appliedSpecularColor: Array<UUID?>,
        val appliedClearcoat: Array<UUID?>,
        val appliedClearcoatNormal: Array<UUID?>,
        val appliedSheen: Array<UUID?>,
        val appliedAnisotropy: Array<UUID?>,
        val appliedIridescence: Array<UUID?>,
        val appliedIridescenceThickness: Array<UUID?>,
        val appliedTransmission: Array<UUID?>,
        val appliedThickness: Array<UUID?>,
    )

    @Test
    fun benchmarkOverBudgetActiveTextureScanCaching() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val drawnObjectCount = 1_000
            val facesPerObject = 4
            val uploadsPerFrame = 8

            // Build 1,000 drawn objects with 4 faces each across 15 face-texture arrays (matching Filament).
            val sceneTexturePool = Array(512) { idx -> UUID(0x7F00L, idx.toLong() + 1L) }
            val drawnObjects = Array(drawnObjectCount) { objIdx ->
                fun faceArray(slotOffset: Int, dense: Boolean): Array<UUID?> = Array(facesPerObject) { faceIdx ->
                    if (dense || ((objIdx + faceIdx + slotOffset) and 3) == 0) {
                        sceneTexturePool[(objIdx * facesPerObject + faceIdx + slotOffset) % sceneTexturePool.size]
                    } else {
                        null
                    }
                }
                SyntheticDrawnObject(
                    applied = faceArray(0, dense = true),
                    appliedNormal = faceArray(1, dense = false),
                    appliedMr = faceArray(2, dense = false),
                    appliedOcclusion = faceArray(3, dense = false),
                    appliedEmissive = faceArray(4, dense = false),
                    appliedSpecular = faceArray(5, dense = false),
                    appliedSpecularColor = faceArray(6, dense = false),
                    appliedClearcoat = faceArray(7, dense = false),
                    appliedClearcoatNormal = faceArray(8, dense = false),
                    appliedSheen = faceArray(9, dense = false),
                    appliedAnisotropy = faceArray(10, dense = false),
                    appliedIridescence = faceArray(11, dense = false),
                    appliedIridescenceThickness = faceArray(12, dense = false),
                    appliedTransmission = faceArray(13, dense = false),
                    appliedThickness = faceArray(14, dense = false),
                )
            }

            fun populateActiveTexturesInto(active: MutableSet<UUID>) {
                for (d in drawnObjects) {
                    for (id in d.applied) if (id != null) active += id
                    for (id in d.appliedNormal) if (id != null) active += id
                    for (id in d.appliedMr) if (id != null) active += id
                    for (id in d.appliedOcclusion) if (id != null) active += id
                    for (id in d.appliedEmissive) if (id != null) active += id
                    for (id in d.appliedSpecular) if (id != null) active += id
                    for (id in d.appliedSpecularColor) if (id != null) active += id
                    for (id in d.appliedClearcoat) if (id != null) active += id
                    for (id in d.appliedClearcoatNormal) if (id != null) active += id
                    for (id in d.appliedSheen) if (id != null) active += id
                    for (id in d.appliedAnisotropy) if (id != null) active += id
                    for (id in d.appliedIridescence) if (id != null) active += id
                    for (id in d.appliedIridescenceThickness) if (id != null) active += id
                    for (id in d.appliedTransmission) if (id != null) active += id
                    for (id in d.appliedThickness) if (id != null) active += id
                }
            }

            val sharedData = sampleTexture(16)
            val perTexBytes = TextureEviction.gpuBytes(sharedData)
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            val nowMs = 10_000L

            var baselineHashSetAllocations = 0
            var baselineCollectorInvocations = 0
            var patchedHashSetAllocations = 0
            var patchedCollectorInvocations = 0
            val patchedScratchSetIdentity = HashSet<Int>()

            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = uploadsPerFrame,
                clockMs = { nowMs },
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
                initialBudgetBytes = perTexBytes * 4L,
                collectActiveTextureIdsInto = { out ->
                    patchedCollectorInvocations++
                    val _ = patchedScratchSetIdentity.add(System.identityHashCode(out))
                    populateActiveTexturesInto(out)
                },
            )

            // Seed 8 active textures so coordinator stays over budget (8 > 4) across all 8 eviction calls per frame.
            coordinator.budgetBytes = perTexBytes * 32L
            coordinator.beginFrameBudget()
            for (i in 0 until uploadsPerFrame) {
                val id = sceneTexturePool[i]
                val _ = pool.putTexture(id, sharedData)
                val _ = coordinator.get(id)
            }
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.budgetBytes = perTexBytes * 4L

            fun runBaselineFrame(blackhole: BenchmarkBlackhole): Int {
                var totalActiveSeen = 0
                repeat(uploadsPerFrame) {
                    // Baseline behavior before patch: allocate a fresh HashSet and scan all 1,000 objects on every eviction.
                    baselineCollectorInvocations++
                    baselineHashSetAllocations++
                    val active = HashSet<UUID>(drawnObjects.size * 2)
                    populateActiveTexturesInto(active)
                    totalActiveSeen += active.size
                }
                blackhole.consume(totalActiveSeen)
                return totalActiveSeen
            }

            fun runPatchedFrame(blackhole: BenchmarkBlackhole): Int {
                nowNs += 16_000_000L
                coordinator.beginFrameBudget()
                repeat(uploadsPerFrame) {
                    coordinator.evictFor(perTexBytes)
                }
                val activeCount = coordinator.cachedFrameActiveTextureIds?.size ?: 0
                blackhole.consume(activeCount)
                return activeCount
            }

            val blackhole = BenchmarkBlackhole()
            val warmupRounds = 40
            repeat(warmupRounds) {
                val _ = runBaselineFrame(blackhole)
                val _ = runPatchedFrame(blackhole)
            }

            baselineHashSetAllocations = 0
            baselineCollectorInvocations = 0
            patchedHashSetAllocations = 0
            patchedCollectorInvocations = 0
            patchedScratchSetIdentity.clear()

            val samples = 40
            val framesPerSample = 4
            val baselineSamplesNs = LongArray(samples)
            val patchedSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                repeat(framesPerSample) {
                    val _ = runBaselineFrame(blackhole)
                }
                baselineSamplesNs[s] = (System.nanoTime() - t0) / framesPerSample

                val t1 = System.nanoTime()
                repeat(framesPerSample) {
                    val _ = runPatchedFrame(blackhole)
                }
                patchedSamplesNs[s] = (System.nanoTime() - t1) / framesPerSample
            }

            val totalMeasuredFrames = samples * framesPerSample
            val baselineSorted = baselineSamplesNs.sorted()
            val patchedSorted = patchedSamplesNs.sorted()
            val baselineMedianNs = baselineSorted[baselineSorted.size / 2]
            val patchedMedianNs = patchedSorted[patchedSorted.size / 2]
            val reductionPct = (1.0 - patchedMedianNs.toDouble() / baselineMedianNs.toDouble()) * 100.0

            println(
                (
                    "ActiveTextureScanBenchmark (1000 objects x 4 faces x 8 over-budget uploads/frame): " +
                        "baselineMedianUs=%.2f patchedMedianUs=%.2f reduction=%.2f%% " +
                        "baselineHashSetAllocs=%d patchedHashSetAllocs=%d " +
                        "baselineScans=%d patchedScans=%d uniqueScratchSets=%d"
                    ).format(
                    baselineMedianNs / 1_000.0,
                    patchedMedianNs / 1_000.0,
                    reductionPct,
                    baselineHashSetAllocations,
                    patchedHashSetAllocations,
                    baselineCollectorInvocations,
                    patchedCollectorInvocations,
                    patchedScratchSetIdentity.size,
                ),
            )

            assertTrue(
                "Expected >= 85%% eviction scan latency reduction, got %.2f%% (baseline=%dns, patched=%dns)".format(
                    reductionPct,
                    baselineMedianNs,
                    patchedMedianNs,
                ),
                reductionPct >= 85.0,
            )
            assertTrue(
                "Patched path must execute collector at most once per frame (expected $totalMeasuredFrames, got $patchedCollectorInvocations)",
                patchedCollectorInvocations == totalMeasuredFrames,
            )
            assertTrue(
                "Patched path must reuse a single scratch HashSet across all frames (unique sets=${patchedScratchSetIdentity.size})",
                patchedScratchSetIdentity.size == 1,
            )
            assertTrue(
                "Baseline must allocate 8 HashSets per frame (expected ${totalMeasuredFrames * uploadsPerFrame}, got $baselineHashSetAllocations)",
                baselineHashSetAllocations == totalMeasuredFrames * uploadsPerFrame,
            )

            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "over_budget_eviction_scan_baseline_1000_objects_8_uploads",
                samplesNanos = baselineSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "over_budget_eviction_scan_patched_1000_objects_8_uploads",
                samplesNanos = patchedSamplesNs,
                unit = "ms",
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun benchmarkStaleActiveTextureInvalidationAndSameFrameMediaProtection() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val textureCount = 64
            val mediaCount = 4
            val regularIds = Array(textureCount) { idx -> UUID(0x7E10L, idx.toLong() + 1L) }
            val mediaIds = Array(mediaCount) { idx -> UUID(0x7E20L, idx.toLong() + 1L) }
            val regularData = sampleTexture(64)
            val perRegularBytes = TextureEviction.gpuBytes(regularData)
            for (id in regularIds) {
                val _ = pool.putTexture(id, regularData)
            }

            val mediaWidth = 64
            val mediaHeight = 64
            val mediaPixels = ByteArray(mediaWidth * mediaHeight * 4) { idx -> (idx and 0xFF).toByte() }
            val mediaFrame = MediaFrame(
                textureWidth = mediaWidth,
                textureHeight = mediaHeight,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = mediaWidth,
                dirtyHeight = mediaHeight,
                rgba = mediaPixels,
            )

            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            var nowMs = 10_000L
            var collectorInvocations = 0
            val activeIdsBacking = regularIds.take(16)

            val staleCoordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
                clockMs = { nowMs },
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
                initialBudgetBytes = perRegularBytes * 128L,
                collectActiveTextureIdsInto = { out ->
                    collectorInvocations++
                    for (id in activeIdsBacking) {
                        val _ = out.add(id)
                    }
                },
            )

            staleCoordinator.beginFrameBudget()
            for (i in 0 until 16) {
                val _ = staleCoordinator.get(regularIds[i])
            }
            staleCoordinator.beginFrameBudget()
            staleCoordinator.beginFrameBudget()
            // Force over-budget with all 16 resident textures active so eviction exhausts and relies on TTL invalidation.
            staleCoordinator.budgetBytes = perRegularBytes * 4L

            fun runStaleInvalidationCycle(blackhole: BenchmarkBlackhole): Int {
                var recollected = 0
                repeat(20) {
                    val before = collectorInvocations
                    // Advance past ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS to expire stale active-texture cache & exhaustion flag.
                    nowMs += SharedTextureCacheCoordinator.ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS + 1L
                    staleCoordinator.evictFor(0L)
                    if (collectorInvocations > before) {
                        recollected++
                    }
                }
                blackhole.consume(recollected)
                return recollected
            }

            fun runSameFrameMediaProtectionCycle(blackhole: BenchmarkBlackhole): Int {
                val coord = SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 64,
                    clockMs = { nowMs },
                    clockNs = { nowNs },
                    maxUploadTimeBudgetNs = 0L,
                    initialBudgetBytes = perRegularBytes * 128L,
                    collectActiveTextureIdsInto = { _ -> },
                )
                nowNs += 16_000_000L
                nowMs += 16L
                coord.beginFrameBudget()
                for (id in regularIds) {
                    val _ = coord.get(id)
                }
                // Advance two frames so regular textures are no longer same-frame protected.
                repeat(2) {
                    nowNs += 16_000_000L
                    nowMs += 16L
                    coord.beginFrameBudget()
                }
                // Upload media frames in the current frame so they must remain protected during eviction.
                for (mediaId in mediaIds) {
                    val _ = coord.updateMediaFrame(
                        id = mediaId,
                        frameData = mediaFrame,
                        backgroundColorArgb = 0xFF000000.toInt(),
                        clearFirst = true,
                    )
                }
                // Tighten budget below total resident bytes and trigger eviction + normal trim.
                coord.budgetBytes = perRegularBytes * (mediaCount + 4L)
                coord.evictFor(0L)
                coord.trimMemory(MemoryTrimTier.NORMAL, protectActiveFrame = true)

                var protectedMediaResident = 0
                for (mediaId in mediaIds) {
                    if (coord.peekResident(mediaId, colorSpace = TextureColorSpace.SRGB) != null) {
                        protectedMediaResident++
                    }
                }
                blackhole.consume(protectedMediaResident)
                blackhole.consume(coord.gpuTextureEvictions)
                return protectedMediaResident
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            repeat(30) {
                val recollected = runStaleInvalidationCycle(blackhole)
                assertTrue("Expected stale active-texture cache to recollect on expiry", recollected == 20)
                val survivingMedia = runSameFrameMediaProtectionCycle(blackhole)
                assertTrue("Expected all $mediaCount same-frame media textures to remain resident", survivingMedia == mediaCount)
            }

            val samples = 40
            val staleSamplesNs = LongArray(samples)
            val mediaProtectionSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val v0 = runStaleInvalidationCycle(blackhole)
                staleSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(v0)

                val t1 = System.nanoTime()
                val v1 = runSameFrameMediaProtectionCycle(blackhole)
                mediaProtectionSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(v1)
            }

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected blackhole to consume eviction benchmark results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "stale_active_texture_invalidation_20_expirations",
                samplesNanos = staleSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "same_frame_media_protection_eviction_64_textures",
                samplesNanos = mediaProtectionSamplesNs,
                unit = "ms",
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
