package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Behavioral unit tests for [OfflineDressingRoomRenderer]'s mipmap calculation, format mipmap
 * guards, bounded [DressingRoomStagingBufferPool] checkout/return lifecycle and cap enforcement,
 * sampler anisotropy profile, and trim pool cleanup.
 */
class OfflineDressingRoomTextureUploadTest {

    @Test
    fun computeMipLevelsMatchesFloorLog2MaxDimPlusOne() {
        assertEquals(1, computeMipLevels(0, 0))
        assertEquals(1, computeMipLevels(-16, 1))
        assertEquals(1, computeMipLevels(1, 1))
        assertEquals(2, computeMipLevels(2, 2))
        assertEquals(2, computeMipLevels(3, 2))
        assertEquals(3, computeMipLevels(4, 4))
        assertEquals(3, computeMipLevels(5, 3))
        assertEquals(8, computeMipLevels(128, 64))
        assertEquals(9, computeMipLevels(256, 256))
        assertEquals(10, computeMipLevels(512, 512))
        assertEquals(10, computeMipLevels(128, 512))
        assertEquals(10, computeMipLevels(300, 512))
        assertEquals(11, computeMipLevels(1024, 1024))
    }

    @Test
    fun resolveDressingRoomMipPlanEnablesFullMipChainOnlyForMipmappableUncompressedFormats() {
        val rgbaPlan = resolveDressingRoomMipPlan(
            width = 512,
            height = 256,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(10, rgbaPlan.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, rgbaPlan.usage)
        assertTrue(rgbaPlan.generateMipmaps)

        val srgbPlan = resolveDressingRoomMipPlan(
            width = 256,
            height = 256,
            internalFormat = Texture.InternalFormat.SRGB8_A8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(9, srgbPlan.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, srgbPlan.usage)
        assertTrue(srgbPlan.generateMipmaps)

        // 1x1 textures have a single level and must not invoke generateMipmaps.
        val oneByOnePlan = resolveDressingRoomMipPlan(
            width = 1,
            height = 1,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(1, oneByOnePlan.levels)
        assertEquals(Texture.Usage.DEFAULT, oneByOnePlan.usage)
        assertFalse(oneByOnePlan.generateMipmaps)

        // Compressed formats (ASTC/ETC2/EAC) and depth formats must never call generateMipmaps.
        val nonColorRenderableFormats = listOf(
            Texture.InternalFormat.ETC2_EAC_RGBA8,
            Texture.InternalFormat.ETC2_EAC_SRGBA8,
            Texture.InternalFormat.RGBA_ASTC_4x4,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            Texture.InternalFormat.DEPTH24,
        )
        for (format in nonColorRenderableFormats) {
            assertFalse(
                "Format $format must not be treated as uncompressed color-renderable",
                isUncompressedColorRenderableFormat(format),
            )
            val compressedPlan = resolveDressingRoomMipPlan(
                width = 512,
                height = 512,
                internalFormat = format,
                allowGpuMipmapGeneration = true,
                formatMipmappable = true,
            )
            assertEquals(1, compressedPlan.levels)
            assertEquals(Texture.Usage.DEFAULT, compressedPlan.usage)
            assertFalse(compressedPlan.generateMipmaps)
        }

        // Software OpenGL ES (allowGpuMipmapGeneration = false) clamps to level 1.
        val swGlesPlan = resolveDressingRoomMipPlan(
            width = 512,
            height = 512,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = false,
            formatMipmappable = true,
        )
        assertEquals(1, swGlesPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, swGlesPlan.usage)
        assertFalse(swGlesPlan.generateMipmaps)

        // Non-mipmappable driver probe clamps to level 1 so LINEAR_MIPMAP_LINEAR never reads black mips.
        val unsupportedFormatPlan = resolveDressingRoomMipPlan(
            width = 512,
            height = 512,
            internalFormat = Texture.InternalFormat.SRGB8_A8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = false,
        )
        assertEquals(1, unsupportedFormatPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, unsupportedFormatPlan.usage)
        assertFalse(unsupportedFormatPlan.generateMipmaps)
    }

    @Test
    fun stagingPoolCheckoutAndCallbackReturnLifecycleReusesBuffersWithoutAliasingInFlightUploads() {
        val pool = DressingRoomStagingBufferPool(maxBuffers = 4, maxTotalBytes = 64L * 1024L)

        // Two concurrent in-flight uploads must receive distinct direct native-order buffers.
        val first = pool.acquire(1024)
        val second = pool.acquire(1024)
        assertTrue(first.isDirect)
        assertTrue(second.isDirect)
        assertEquals(ByteOrder.nativeOrder(), first.order())
        assertEquals(1024, first.limit())
        assertEquals(1024, second.limit())
        assertNotSame(first, second)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)
        assertEquals(0L, pool.hitCount)
        assertEquals(2L, pool.missCount)

        // Simulate Filament PixelBufferDescriptor completion callback returning the first buffer.
        pool.release(first)
        assertEquals(1, pool.pooledCount)
        assertEquals(1024L, pool.pooledBytes)

        // Duplicate release of the same instance must be ignored.
        pool.release(first)
        assertEquals(1, pool.pooledCount)
        assertEquals(1024L, pool.pooledBytes)

        // Next acquire for equal or smaller size must reuse `first` with updated limit.
        val reused = pool.acquire(512)
        assertSame(first, reused)
        assertEquals(0, reused.position())
        assertEquals(512, reused.limit())
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)
        assertEquals(1L, pool.hitCount)

        // Best-fit reuse picks the smallest idle buffer that fits the request.
        val large = pool.acquire(4096)
        pool.release(large)
        pool.release(reused)
        assertEquals(2, pool.pooledCount)
        assertEquals(5120L, pool.pooledBytes)

        val smallFit = pool.acquire(768)
        assertSame("Best-fit must select the 1024-byte slab over the 4096-byte slab", reused, smallFit)
        assertEquals(1, pool.pooledCount)
        assertEquals(4096L, pool.pooledBytes)

        val largeFit = pool.acquire(2048)
        assertSame(large, largeFit)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)
    }

    @Test
    fun stagingPoolEnforcesMaxBufferCountMaxTotalBytesAndIgnoresNonDirectOrOversizedBuffers() {
        val pool = DressingRoomStagingBufferPool(maxBuffers = 3, maxTotalBytes = 4096L)

        // Non-direct heap buffers and buffers exceeding maxTotalBytes must never be retained.
        pool.release(ByteBuffer.allocate(256))
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)

        val oversized = pool.acquire(8192)
        pool.release(oversized)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)

        // Max buffer count cap (3 buffers of 1024 bytes = 3072 <= 4096).
        val b1 = pool.acquire(1024)
        val b2 = pool.acquire(1024)
        val b3 = pool.acquire(1024)
        val b4 = pool.acquire(1024)
        pool.release(b1)
        pool.release(b2)
        pool.release(b3)
        assertEquals(3, pool.pooledCount)
        assertEquals(3072L, pool.pooledBytes)

        // Releasing a 4th buffer evicts oldest to stay within maxBuffers = 3.
        pool.release(b4)
        assertEquals(3, pool.pooledCount)
        assertEquals(3072L, pool.pooledBytes)

        // Releasing a 3072-byte buffer must evict enough older entries to keep pooledBytes <= 4096.
        val big = pool.acquire(3072)
        pool.release(big)
        assertTrue("pooledBytes (${pool.pooledBytes}) must stay <= 4096", pool.pooledBytes <= 4096L)
        assertEquals(2, pool.pooledCount)
        assertEquals(4096L, pool.pooledBytes)
    }

    @Test
    fun stagingPoolClearResetsIdleEntriesAndCloseDropsLateCallbacks() {
        val pool = DressingRoomStagingBufferPool(maxBuffers = 4, maxTotalBytes = 16L * 1024L)
        val a = pool.acquire(1024)
        val b = pool.acquire(2048)
        pool.release(a)
        assertEquals(1, pool.pooledCount)
        assertEquals(1024L, pool.pooledBytes)

        // clear() drops idle buffers on memory trim while keeping the pool usable.
        pool.clear()
        assertFalse(pool.isClosed)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)

        pool.release(b)
        assertEquals(1, pool.pooledCount)
        assertEquals(2048L, pool.pooledBytes)

        // close() on destroy drops all idle buffers and rejects late completion callbacks.
        val inFlight = pool.acquire(512)
        pool.close()
        assertTrue(pool.isClosed)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)

        pool.release(inFlight)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)
    }

    @Test
    fun renderProfileResolvesHardwareAnisotropyAcrossTiersAndThermalStates() {
        val highEnd = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
        )
        assertEquals(8f, highEnd.anisotropyLevel, 0.001f)

        val standard = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertEquals(4f, standard.anisotropyLevel, 0.001f)

        val highEndPreThrottle = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertEquals(4f, highEndPreThrottle.anisotropyLevel, 0.001f)

        val constrained = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
        )
        assertEquals(0f, constrained.anisotropyLevel, 0.001f)

        val batterySaver = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            batterySaverEnabled = true,
        )
        assertEquals(0f, batterySaver.anisotropyLevel, 0.001f)

        val throttled = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertEquals(0f, throttled.anisotropyLevel, 0.001f)

        val softwareGles = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = false,
        )
        assertEquals(0f, softwareGles.anisotropyLevel, 0.001f)
    }

    @Test
    fun trimCoordinatorClearsStagingPoolOnNormalAndAggressiveTrims() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val coordinator = DressingRoomTrimCoordinator(cache)
        var clearCount = 0

        assertTrue(
            coordinator.executeTrim(
                tier = MemoryTrimTier.NORMAL,
                nonEssentialPbrTextureIds = emptySet(),
                fromStoppedHandler = false,
                isFrameCallbackScheduled = true,
                clearDrawnScene = {},
                flushAndWait = { true },
                onBeforeDestroyTexture = {},
                destroyTexture = {},
                trimMaterials = {},
                reclaimRetiredMaterials = {},
                markSceneDirty = {},
                clearStagingPool = { clearCount++ },
            ),
        )
        assertEquals(1, clearCount)

        assertTrue(
            coordinator.executeTrim(
                tier = MemoryTrimTier.AGGRESSIVE,
                nonEssentialPbrTextureIds = setOf(UUID.randomUUID()),
                fromStoppedHandler = false,
                isFrameCallbackScheduled = true,
                clearDrawnScene = {},
                flushAndWait = { true },
                onBeforeDestroyTexture = {},
                destroyTexture = {},
                trimMaterials = {},
                reclaimRetiredMaterials = {},
                markSceneDirty = {},
                clearStagingPool = { clearCount++ },
            ),
        )
        assertEquals(2, clearCount)
    }

    @Test
    fun trimCoordinatorFlushTimeoutSkipsNativeTeardownMarksSceneDirtyAndRearmsPendingTrim() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val baseId = UUID.randomUUID()
        val pbrId = UUID.randomUUID()
        val texData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(2 * 2 * 4) { 0x7F.toByte() }),
        )
        cache.uploadMissing(
            keys = listOf(
                DressingRoomTextureKey(baseId, TextureColorSpace.SRGB),
                DressingRoomTextureKey(pbrId, TextureColorSpace.LINEAR),
            ),
            decoded = mapOf(baseId to texData, pbrId to texData),
            createTexture = { _, format -> "tex_${format.name}_${cache.size}" },
        )
        assertEquals(2, cache.size)

        val coordinator = DressingRoomTrimCoordinator(cache)
        val pendingTrim = PendingTrimSignal()
        pendingTrim.request(MemoryTrimTier.AGGRESSIVE)

        val consumedAggressive = pendingTrim.consumeTier()!!
        val destroyed = ArrayList<String>()
        var reclaimCalls = 0
        var clearStagingCalls = 0
        var markDirtyCalls = 0
        var clearSceneCalls = 0

        val aggressiveCompleted = coordinator.executeTrim(
            tier = consumedAggressive,
            nonEssentialPbrTextureIds = setOf(pbrId),
            fromStoppedHandler = true,
            isFrameCallbackScheduled = false,
            clearDrawnScene = { clearSceneCalls++ },
            flushAndWait = { false },
            onBeforeDestroyTexture = {},
            destroyTexture = { tex -> val _ = destroyed.add(tex) },
            trimMaterials = {},
            reclaimRetiredMaterials = { reclaimCalls++ },
            markSceneDirty = { markDirtyCalls++ },
            clearStagingPool = { clearStagingCalls++ },
        )
        if (!aggressiveCompleted) {
            pendingTrim.request(consumedAggressive)
        }

        assertFalse(aggressiveCompleted)
        assertEquals(1, clearSceneCalls)
        assertEquals(1, markDirtyCalls)
        assertEquals(1, clearStagingCalls)
        assertTrue(destroyed.isEmpty())
        assertEquals(0, reclaimCalls)
        assertEquals(2, cache.size)
        assertFalse(coordinator.texturesEvictedByTrim)
        assertTrue(pendingTrim.isPending)
        assertEquals(MemoryTrimTier.AGGRESSIVE, pendingTrim.consumeTier())

        // Non-aggressive trim with cached non-essential PBR textures also skips GPU destruction on timeout.
        pendingTrim.request(MemoryTrimTier.NORMAL)
        val consumedNormal = pendingTrim.consumeTier()!!
        val normalPbrCompleted = coordinator.executeTrim(
            tier = consumedNormal,
            nonEssentialPbrTextureIds = setOf(pbrId),
            fromStoppedHandler = false,
            isFrameCallbackScheduled = true,
            clearDrawnScene = { clearSceneCalls++ },
            flushAndWait = { false },
            onBeforeDestroyTexture = {},
            destroyTexture = { tex -> val _ = destroyed.add(tex) },
            trimMaterials = {},
            reclaimRetiredMaterials = { reclaimCalls++ },
            markSceneDirty = { markDirtyCalls++ },
            clearStagingPool = { clearStagingCalls++ },
        )
        if (!normalPbrCompleted) {
            pendingTrim.request(consumedNormal)
        }

        assertFalse(normalPbrCompleted)
        assertEquals(2, clearSceneCalls)
        assertEquals(2, markDirtyCalls)
        assertEquals(2, clearStagingCalls)
        assertTrue(destroyed.isEmpty())
        assertEquals(0, reclaimCalls)
        assertNotNull(cache.linearTexture(pbrId))
        assertFalse(coordinator.texturesEvictedByTrim)
        assertTrue(pendingTrim.isPending)

        // Retry once flush succeeds: PBR texture is evicted and retired materials are reclaimed.
        val retryTier = pendingTrim.consumeTier()!!
        val retryCompleted = coordinator.executeTrim(
            tier = retryTier,
            nonEssentialPbrTextureIds = setOf(pbrId),
            fromStoppedHandler = false,
            isFrameCallbackScheduled = true,
            clearDrawnScene = { clearSceneCalls++ },
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = { tex -> val _ = destroyed.add(tex) },
            trimMaterials = {},
            reclaimRetiredMaterials = { reclaimCalls++ },
            markSceneDirty = { markDirtyCalls++ },
            clearStagingPool = { clearStagingCalls++ },
        )

        assertTrue(retryCompleted)
        assertEquals(1, destroyed.size)
        assertEquals(1, reclaimCalls)
        assertNull(cache.linearTexture(pbrId))
        assertNotNull(cache.colorTexture(baseId))
        assertTrue(coordinator.texturesEvictedByTrim)
        assertFalse(pendingTrim.isPending)
    }

    @Test
    fun trimCoordinatorNonAggressiveWithoutCachedPbrFlushesBeforeReclaimAndSkipsOnTimeout() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val coordinator = DressingRoomTrimCoordinator(cache)
        val events = ArrayList<String>()

        val timedOut = coordinator.executeTrim(
            tier = MemoryTrimTier.NORMAL,
            nonEssentialPbrTextureIds = emptySet(),
            fromStoppedHandler = false,
            isFrameCallbackScheduled = true,
            clearDrawnScene = { val _ = events.add("clearDrawnScene") },
            flushAndWait = {
                val _ = events.add("flush:false")
                false
            },
            onBeforeDestroyTexture = { val _ = events.add("unbind") },
            destroyTexture = { val _ = events.add("destroy") },
            trimMaterials = { val _ = events.add("trimMaterials") },
            reclaimRetiredMaterials = { val _ = events.add("reclaimRetired") },
            markSceneDirty = { val _ = events.add("markSceneDirty") },
            clearStagingPool = { val _ = events.add("clearStagingPool") },
        )

        assertFalse(timedOut)
        assertEquals(listOf("flush:false", "clearStagingPool"), events)
        assertFalse(coordinator.texturesEvictedByTrim)

        events.clear()
        val succeeded = coordinator.executeTrim(
            tier = MemoryTrimTier.NORMAL,
            nonEssentialPbrTextureIds = emptySet(),
            fromStoppedHandler = false,
            isFrameCallbackScheduled = true,
            clearDrawnScene = { val _ = events.add("clearDrawnScene") },
            flushAndWait = {
                val _ = events.add("flush:true")
                true
            },
            onBeforeDestroyTexture = { val _ = events.add("unbind") },
            destroyTexture = { val _ = events.add("destroy") },
            trimMaterials = { val _ = events.add("trimMaterials") },
            reclaimRetiredMaterials = { val _ = events.add("reclaimRetired") },
            markSceneDirty = { val _ = events.add("markSceneDirty") },
            clearStagingPool = { val _ = events.add("clearStagingPool") },
        )

        assertTrue(succeeded)
        assertEquals(
            listOf("flush:true", "trimMaterials", "reclaimRetired", "clearStagingPool"),
            events,
        )
    }

    @Test
    fun trimDispatcherRetriesTimedOutDressingRoomTrimUntilFlushSucceedsOrCapReached() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val coordinator = DressingRoomTrimCoordinator(cache)
        val pendingTrim = PendingTrimSignal()
        val immediateQueue = ArrayList<Runnable>()
        val delayedQueue = ArrayList<Pair<Runnable, Long>>()
        var flushCalls = 0
        var reclaimCalls = 0
        var succeedOnCall = 3

        lateinit var dispatcher: RenderThreadTrimDispatcher
        dispatcher = RenderThreadTrimDispatcher(
            pendingTrim = pendingTrim,
            postToMain = { runnable -> val _ = immediateQueue.add(runnable) },
            removeFromMain = { runnable ->
                val _ = immediateQueue.removeAll { it === runnable }
                val _ = delayedQueue.removeAll { it.first === runnable }
            },
            isStarted = { false },
            isDestroyed = { false },
            onDrainStopped = {
                val tier = pendingTrim.consumeTier() ?: return@RenderThreadTrimDispatcher
                val completed = coordinator.executeTrim(
                    tier = tier,
                    nonEssentialPbrTextureIds = emptySet(),
                    fromStoppedHandler = true,
                    isFrameCallbackScheduled = false,
                    clearDrawnScene = {},
                    flushAndWait = {
                        flushCalls++
                        flushCalls >= succeedOnCall
                    },
                    onBeforeDestroyTexture = {},
                    destroyTexture = {},
                    trimMaterials = {},
                    reclaimRetiredMaterials = { reclaimCalls++ },
                    markSceneDirty = {},
                    clearStagingPool = {},
                )
                if (!completed) {
                    val _ = dispatcher.scheduleRetry(tier)
                } else {
                    dispatcher.resetRetries()
                }
            },
            postDelayedToMain = { runnable, delayMs -> val _ = delayedQueue.add(runnable to delayMs) },
            maxRetryAttempts = 3,
            initialRetryDelayMs = 200L,
        )

        // Initial stopped normal trim without PBR cache times out twice, then succeeds on 2nd delayed retry.
        dispatcher.requestTrim(MemoryTrimTier.NORMAL)
        assertEquals(1, immediateQueue.size)
        immediateQueue.removeAt(0).run()
        assertEquals(1, flushCalls)
        assertEquals(0, reclaimCalls)
        assertEquals(listOf(200L), delayedQueue.map { it.second })

        delayedQueue.removeAt(0).first.run()
        assertEquals(2, flushCalls)
        assertEquals(0, reclaimCalls)
        assertEquals(listOf(400L), delayedQueue.map { it.second })

        delayedQueue.removeAt(0).first.run()
        assertEquals(3, flushCalls)
        assertEquals(1, reclaimCalls)
        assertTrue(delayedQueue.isEmpty())
        assertEquals(0, dispatcher.retryAttemptCount)
        assertFalse(pendingTrim.isPending)

        // When flush never succeeds, retries stop cleanly after maxRetryAttempts (3).
        flushCalls = 0
        reclaimCalls = 0
        succeedOnCall = Int.MAX_VALUE
        dispatcher.requestTrim(MemoryTrimTier.NORMAL)
        immediateQueue.removeAt(0).run()
        var delayedRuns = 0
        while (delayedQueue.isNotEmpty()) {
            delayedQueue.removeAt(0).first.run()
            delayedRuns++
        }
        assertEquals(3, delayedRuns)
        assertEquals(4, flushCalls) // 1 initial + 3 bounded retries
        assertEquals(0, reclaimCalls)
        assertEquals(3, dispatcher.retryAttemptCount)
        assertFalse(pendingTrim.isPending)
    }

    @Test
    fun tierDowngradeEnforceTierCapEvictsExcessTexturesFromHighEndAndStandardToConstrained() {
        val texBytes = 64L * 64L * 4L
        val texData = TextureData(
            width = 64,
            height = 64,
            hasAlpha = true,
            levels = listOf(ByteArray(texBytes.toInt()) { 0x5A.toByte() }),
        )

        // Stepwise downgrade: HIGH_END (48) -> STANDARD (32) -> CONSTRAINED (16).
        val stepwiseCache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val stepwiseController = BuildStudioTextureBudgetController(stepwiseCache)
        val ids = List(48) { UUID.randomUUID() }
        val decoded = LinkedHashMap<UUID, TextureData>(ids.size).apply {
            for (id in ids) {
                this[id] = texData
            }
        }
        val uploaded = stepwiseController.commitDecodedTextures(
            decoded = decoded,
            deviceTier = DeviceTier.HIGH_END,
            createTexture = { _, format -> "tex_${format.name}_${stepwiseCache.size}" },
        )
        assertEquals(48, uploaded)
        assertEquals(48, stepwiseCache.size)
        assertEquals(48, stepwiseController.residentCount)
        assertEquals(48L * texBytes, stepwiseController.residentBytes)

        val events = ArrayList<String>()
        val evictedToStandard = stepwiseController.enforceTierCap(
            deviceTier = DeviceTier.STANDARD,
            flushAndWait = {
                val _ = events.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(16, evictedToStandard)
        assertEquals(32, stepwiseCache.size)
        assertEquals(32, stepwiseController.residentCount)
        assertEquals(32L * texBytes, stepwiseController.residentBytes)
        assertEquals("flush", events.first())
        assertEquals(1 + 16 * 2, events.size)
        for (i in 0 until 16) {
            val unbind = events[1 + i * 2]
            val destroy = events[2 + i * 2]
            assertTrue(unbind.startsWith("unbind:"))
            assertEquals(unbind.removePrefix("unbind:"), destroy.removePrefix("destroy:"))
        }

        val evictedToConstrained = stepwiseController.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
        )
        assertEquals(16, evictedToConstrained)
        assertEquals(16, stepwiseCache.size)
        assertEquals(16, stepwiseController.residentCount)
        assertEquals(16L * texBytes, stepwiseController.residentBytes)

        // Direct downgrade: HIGH_END (48) -> CONSTRAINED (16).
        val directCache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val directController = BuildStudioTextureBudgetController(directCache)
        val directUploaded = directController.commitDecodedTextures(
            decoded = decoded,
            deviceTier = DeviceTier.HIGH_END,
            createTexture = { _, format -> "direct_${format.name}_${directCache.size}" },
        )
        assertEquals(48, directUploaded)
        val directEvicted = directController.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
        )
        assertEquals(32, directEvicted)
        assertEquals(16, directCache.size)
        assertEquals(16, directController.residentCount)
        assertEquals(16L * texBytes, directController.residentBytes)
    }

    @Test
    fun tierDowngradeFlushTimeoutDefersEvictionWithoutUnbindingOrDestroyingTextures() {
        val texBytes = 32L * 32L * 4L
        val texData = TextureData(
            width = 32,
            height = 32,
            hasAlpha = false,
            levels = listOf(ByteArray(texBytes.toInt()) { 0x33.toByte() }),
        )
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val decoded = LinkedHashMap<UUID, TextureData>(32).apply {
            repeat(32) { this[UUID.randomUUID()] = texData }
        }
        assertEquals(
            32,
            controller.commitDecodedTextures(
                decoded = decoded,
                deviceTier = DeviceTier.STANDARD,
                createTexture = { _, format -> "std_${format.name}_${cache.size}" },
            ),
        )

        val unbound = ArrayList<String>()
        val destroyed = ArrayList<String>()
        val timedOutEvicted = controller.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = { false },
            onBeforeDestroyTexture = { tex -> val _ = unbound.add(tex) },
            destroyTexture = { tex -> val _ = destroyed.add(tex) },
        )
        assertEquals(0, timedOutEvicted)
        assertTrue(unbound.isEmpty())
        assertTrue(destroyed.isEmpty())
        assertEquals(32, cache.size)
        assertEquals(32, controller.residentCount)
        assertEquals(32L * texBytes, controller.residentBytes)

        // Subsequent retry when flush succeeds evicts down to CONSTRAINED cap (16).
        val retryEvicted = controller.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = { true },
            onBeforeDestroyTexture = { tex -> val _ = unbound.add(tex) },
            destroyTexture = { tex -> val _ = destroyed.add(tex) },
        )
        assertEquals(16, retryEvicted)
        assertEquals(16, unbound.size)
        assertEquals(16, destroyed.size)
        assertEquals(16, cache.size)
        assertEquals(16, controller.residentCount)
        assertEquals(16L * texBytes, controller.residentBytes)
    }

    @Test
    fun trimCoordinatorWithBudgetControllerKeepsResidentCountsAndBytesSynchronizedAcrossTrimsAndGpuFlush() {
        val texBytes = 16L * 16L * 4L
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = true,
            levels = listOf(ByteArray(texBytes.toInt()) { 0x44.toByte() }),
        )
        val baseId1 = UUID.randomUUID()
        val baseId2 = UUID.randomUUID()
        val pbrLinearId = UUID.randomUUID()
        val pbrDualId = UUID.randomUUID()

        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = DressingRoomTrimCoordinator(cache, controller)

        val requiredColorSpaces = mapOf(
            baseId1 to setOf(TextureColorSpace.SRGB),
            baseId2 to setOf(TextureColorSpace.SRGB),
            pbrLinearId to setOf(TextureColorSpace.LINEAR),
            pbrDualId to setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR),
        )
        val decoded = linkedMapOf(
            baseId1 to texData,
            baseId2 to texData,
            pbrLinearId to texData,
            pbrDualId to texData,
        )
        val uploaded = controller.commitDecodedTextures(
            decoded = decoded,
            deviceTier = DeviceTier.STANDARD,
            requiredColorSpaces = requiredColorSpaces,
            createTexture = { _, format -> "trim_${format.name}_${cache.size}" },
        )
        assertEquals(5, uploaded)
        assertEquals(5, cache.size)
        assertEquals(5, controller.residentCount)
        assertEquals(5L * texBytes, controller.residentBytes)

        // Non-aggressive trim removes non-essential PBR textures and clears their tracked bytes.
        val normalCompleted = coordinator.executeTrim(
            tier = MemoryTrimTier.NORMAL,
            nonEssentialPbrTextureIds = setOf(pbrLinearId, pbrDualId),
            fromStoppedHandler = false,
            isFrameCallbackScheduled = true,
            clearDrawnScene = {},
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
            trimMaterials = {},
            reclaimRetiredMaterials = {},
            markSceneDirty = {},
        )
        assertTrue(normalCompleted)
        assertTrue(coordinator.texturesEvictedByTrim)
        assertEquals(2, cache.size)
        assertEquals(2, controller.residentCount)
        assertEquals(2L * texBytes, controller.residentBytes)
        assertNotNull(controller.colorTexture(baseId1))
        assertNotNull(controller.colorTexture(baseId2))
        assertNull(controller.linearTexture(pbrLinearId))
        assertNull(controller.colorTexture(pbrDualId))
        assertNull(controller.linearTexture(pbrDualId))
        assertFalse(pbrLinearId in controller.attemptedTextureIds)
        assertFalse(pbrDualId in controller.attemptedTextureIds)

        // Aggressive trim evicts all remaining textures and zeroes tracked bytes.
        val aggressiveCompleted = coordinator.executeTrim(
            tier = MemoryTrimTier.AGGRESSIVE,
            nonEssentialPbrTextureIds = emptySet(),
            fromStoppedHandler = false,
            isFrameCallbackScheduled = true,
            clearDrawnScene = {},
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
            trimMaterials = {},
            reclaimRetiredMaterials = {},
            markSceneDirty = {},
        )
        assertTrue(aggressiveCompleted)
        assertEquals(0, cache.size)
        assertEquals(0, controller.residentCount)
        assertEquals(0L, controller.residentBytes)

        // Re-upload and verify GPU cache flush also clears budget controller tracking.
        assertEquals(
            5,
            controller.commitDecodedTextures(
                decoded = decoded,
                deviceTier = DeviceTier.STANDARD,
                requiredColorSpaces = requiredColorSpaces,
                createTexture = { _, format -> "reload_${format.name}_${cache.size}" },
            ),
        )
        assertEquals(5, controller.residentCount)
        assertEquals(5L * texBytes, controller.residentBytes)

        val flushCompleted = coordinator.executeGpuCacheFlush(
            flushTextures = true,
            flushGeometry = true,
            cancelAssetLoad = {},
            clearDrawnScene = {},
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
            trimMaterials = {},
            reclaimRetiredMaterials = {},
            clearDecodedAssets = {},
            markSceneDirty = {},
        )
        assertTrue(flushCompleted)
        assertEquals(0, cache.size)
        assertEquals(0, controller.residentCount)
        assertEquals(0L, controller.residentBytes)
    }
}
