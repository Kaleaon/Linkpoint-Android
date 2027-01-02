package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioGpuCacheFlushTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun drainGpuCacheFlushClearsUploadedTexturesPreviouslyMissedAttemptsAndSplitExtendedPbrCaches() {
        val uploadedTexId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1")
        val missedTexId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2")
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)
        val loadQueue = BuildStudioTextureLoadQueue()
        val signal = PendingGpuCacheFlushSignal()

        val texData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(16)),
        )
        val uploadedCount = controller.commitDecodedTextures(
            decoded = mapOf(uploadedTexId to texData),
            deviceTier = DeviceTier.STANDARD,
            createTexture = { _, _ -> "gpu-$uploadedTexId" },
        )
        assertEquals(1, uploadedCount)
        controller.markAttempted(missedTexId)

        assertTrue(loadQueue.enqueue(listOf(uploadedTexId, missedTexId)))
        val batch = loadQueue.startNextBatch()
        assertNotNull(batch)
        assertTrue(loadQueue.completeBatch(batch!!, completedIds = listOf(uploadedTexId, missedTexId)))
        assertEquals(setOf(uploadedTexId, missedTexId), controller.attemptedTextureIds)
        assertEquals(setOf(uploadedTexId, missedTexId), loadQueue.attemptedTextureIds)

        val splitClearcoatCache = LinkedHashMap<SplitClearcoatKey, String>()
        val splitSheenCache = LinkedHashMap<SplitSheenKey, String>()
        val attemptedClearcoatKeys = LinkedHashSet<SplitClearcoatKey>()
        val attemptedSheenKeys = LinkedHashSet<SplitSheenKey>()
        val ccKey = SplitClearcoatKey(
            clearcoatTextureId = uploadedTexId,
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = uploadedTexId,
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val sheenKey = SplitSheenKey(
            sheenColorTextureId = uploadedTexId,
            sheenColorTransform = TextureTransform(),
            sheenRoughnessTextureId = uploadedTexId,
            sheenRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        splitClearcoatCache[ccKey] = "gpu-cc"
        splitSheenCache[sheenKey] = "gpu-sheen"
        val _ = attemptedClearcoatKeys.add(ccKey)
        val _ = attemptedSheenKeys.add(sheenKey)

        val events = ArrayList<String>()
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() {
                loadQueue.clearPendingAndInFlight()
                val _ = events.add("cancel")
            }

            override fun clearSceneGeometry() {
                val _ = events.add("clearScene")
            }

            override fun flushAndWait(reason: String): Boolean = true

            override fun onBeforeDestroyTexture(texture: String) {
                val _ = events.add("unbind:$texture")
            }

            override fun destroyTexture(texture: String) {
                val _ = events.add("destroy:$texture")
            }

            override fun evictAuxiliaryGpuTextures(): Int {
                val count = splitClearcoatCache.size + splitSheenCache.size
                splitClearcoatCache.clear()
                splitSheenCache.clear()
                attemptedClearcoatKeys.clear()
                attemptedSheenKeys.clear()
                val _ = events.add("evictAux:$count")
                return count
            }

            override fun trimMaterials(aggressive: Boolean) = Unit
            override fun reclaimRetiredMaterials() = Unit
            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = Unit
        }

        signal.request(flushTextures = true, flushGeometry = true, flushMedia = false)
        val result = coordinator.drainGpuCacheFlush(
            pendingSignal = signal,
            host = host,
            textureLoadQueue = loadQueue,
            fromStoppedHandler = true,
        )

        assertNotNull(result)
        assertTrue(result!!.completed)
        assertEquals(3, result.evictedTextures)
        assertEquals(0, controller.residentCount)
        assertTrue(
            "Expected textureBudgetController.attemptedTextureIds to be empty after GPU cache flush",
            controller.attemptedTextureIds.isEmpty(),
        )
        assertTrue(
            "Expected textureLoadQueue.attemptedTextureIds to be empty after GPU cache flush",
            loadQueue.attemptedTextureIds.isEmpty(),
        )
        assertEquals(
            listOf(uploadedTexId, missedTexId),
            controller.selectMissingIdsToLoad(listOf(uploadedTexId, missedTexId), DeviceTier.STANDARD),
        )
        assertTrue(splitClearcoatCache.isEmpty())
        assertTrue(splitSheenCache.isEmpty())
        assertTrue(attemptedClearcoatKeys.isEmpty())
        assertTrue(attemptedSheenKeys.isEmpty())
        assertTrue(coordinator.texturesEvictedByTrim)
        assertEquals(
            listOf("cancel", "clearScene", "unbind:gpu-$uploadedTexId", "destroy:gpu-$uploadedTexId", "evictAux:2"),
            events,
        )
    }

    @Test
    fun idleVisibleSurfaceDrainFromStoppedHandlerSchedulesPostDrainFrameAndTriggersReload() {
        assertTrue(
            OfflineBuildStudioRenderer.shouldRequestPostDrainFrame(
                started = true,
                paused = false,
                hasSwapChain = true,
            ),
        )
        assertTrue(
            OfflineBuildStudioRenderer.shouldRequestPostDrainFrame(
                started = true,
                paused = true,
                hasSwapChain = false,
            ),
        )
        assertFalse(
            OfflineBuildStudioRenderer.shouldRequestPostDrainFrame(
                started = false,
                paused = false,
                hasSwapChain = true,
            ),
        )
        assertFalse(
            OfflineBuildStudioRenderer.shouldRequestPostDrainFrame(
                started = true,
                paused = false,
                hasSwapChain = false,
            ),
        )

        var scheduledFrames = 0
        val framePacer = BuildStudioFramePacer(
            capTo30Fps = false,
            scheduleFrame = { scheduledFrames++ },
            cancelFrame = {},
        )
        // Drive the pacer into an idle visible state (has rendered, no frame scheduled or dirty).
        val initialRendered = framePacer.onDoFrame(
            frameTimeNanos = 1_000_000_000L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = { true },
        )
        assertTrue(initialRendered)
        assertFalse(framePacer.isFrameDirty)
        assertFalse(framePacer.isFrameScheduled)
        assertEquals(0, scheduledFrames)

        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)
        val loadQueue = BuildStudioTextureLoadQueue()
        val signal = PendingGpuCacheFlushSignal()
        val started = true
        val destroyed = false
        val hasSwapChain = true

        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit
            override fun clearSceneGeometry() = Unit
            override fun flushAndWait(reason: String): Boolean = true
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) = Unit
            override fun trimMaterials(aggressive: Boolean) = Unit
            override fun reclaimRetiredMaterials() = Unit
            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                if (
                    OfflineBuildStudioRenderer.shouldRequestPostDrainFrame(
                        started = started,
                        paused = framePacer.isPaused,
                        hasSwapChain = hasSwapChain,
                    )
                ) {
                    framePacer.markDirty(started = started, destroyed = destroyed)
                }
            }
        }

        signal.request(flushTextures = true, flushGeometry = true, flushMedia = false)
        val result = coordinator.drainGpuCacheFlush(
            pendingSignal = signal,
            host = host,
            textureLoadQueue = loadQueue,
            fromStoppedHandler = true,
        )
        assertNotNull(result)
        assertTrue(result!!.completed)
        assertTrue("Idle visible surface must mark frame pacer dirty after stopped-handler flush", framePacer.isFrameDirty)
        assertTrue("Idle visible surface must schedule a post-drain frame", framePacer.isFrameScheduled)
        assertEquals(1, scheduledFrames)

        var reloadTriggers = 0
        assertTrue(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = hasSwapChain,
                isLoadRunning = false,
                startTextureLoad = { reloadTriggers++ },
            ),
        )
        assertEquals(1, reloadTriggers)
        assertFalse(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = hasSwapChain,
                isLoadRunning = false,
                startTextureLoad = { reloadTriggers++ },
            ),
        )
    }

    @Test
    fun flushAndWaitTimeoutPreservesResidentTexturesAndRequeuesWithoutRequestingFrame() {
        val uploadedTexId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3")
        val missedTexId = UUID.fromString("dddddddd-dddd-dddd-dddd-ddddddddddd4")
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)
        val loadQueue = BuildStudioTextureLoadQueue()
        val signal = PendingGpuCacheFlushSignal()

        val texData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(16)),
        )
        assertEquals(
            1,
            controller.commitDecodedTextures(
                decoded = mapOf(uploadedTexId to texData),
                deviceTier = DeviceTier.STANDARD,
                createTexture = { _, _ -> "gpu-$uploadedTexId" },
            ),
        )
        controller.markAttempted(missedTexId)

        var frameRequested = false
        var destroyedTextures = 0
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit
            override fun clearSceneGeometry() = Unit
            override fun flushAndWait(reason: String): Boolean = false
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) {
                destroyedTextures++
            }
            override fun trimMaterials(aggressive: Boolean) = Unit
            override fun reclaimRetiredMaterials() = Unit
            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                frameRequested = true
            }
        }

        signal.request(flushTextures = true, flushGeometry = true, flushMedia = false)
        val timedOut = coordinator.drainGpuCacheFlush(
            pendingSignal = signal,
            host = host,
            textureLoadQueue = loadQueue,
            fromStoppedHandler = true,
        )

        assertNotNull(timedOut)
        assertFalse(timedOut!!.completed)
        assertEquals(0, timedOut.evictedTextures)
        assertEquals(0, destroyedTextures)
        assertEquals(1, controller.residentCount)
        assertTrue(signal.isPending)
        assertFalse(frameRequested)
        assertTrue(missedTexId in controller.attemptedTextureIds)
    }
}
