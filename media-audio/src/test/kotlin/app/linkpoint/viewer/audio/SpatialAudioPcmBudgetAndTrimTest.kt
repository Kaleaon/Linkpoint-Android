package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.ChannelSpatialState
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SpatialAudioPcmBudgetAndTrimTest {

    private companion object {
        const val MIB: Long = 1024L * 1024L
        const val GIB: Long = 1024L * 1024L * 1024L
        val DEFAULT_SPATIAL = ChannelSpatialState(
            worldPosition = Vec3.ZERO,
            relativeRight = 1f,
            relativeForward = 2f,
            relativeUp = 0f,
            distanceMeters = 2.236f,
            attenuation = 0.8f,
        )
    }

    @Test
    fun `AndroidSpatialAudioEngine enforces injected maxPcmCacheBytes with LRU eviction and skips oversized clips`() {
        val tempDir = Files.createTempDirectory("spatial-pcm-budget-test").toFile()
        try {
            val clipSamples = 1_000 // 2,000 bytes as 16-bit PCM
            val clipBytes = clipSamples * 2L
            val budgetBytes = clipBytes * 2L // fits at most 2 clips (4,000 bytes)
            val decodedByPath = HashMap<String, ShortArray>()
            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = budgetBytes,
                decodeOgg = { file -> decodedByPath[file.absolutePath] },
                enableRenderThread = false,
            )
            try {
                assertEquals(budgetBytes, engine.maxPcmCacheBytesLimit)

                val ids = List(4) { UUID.randomUUID() }
                ids.forEachIndexed { idx, id ->
                    val ogg = File(tempDir, "$id.ogg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
                    decodedByPath[ogg.absolutePath] = ShortArray(clipSamples) { (idx + 1).toShort() }
                    assertTrue(engine.startVoice(channel = idx + 1, soundId = id, oggFile = ogg, loop = false, initialSpatial = DEFAULT_SPATIAL))
                    engine.stopVoice(channel = idx + 1)
                    assertTrue(
                        "Spatial pcmCacheBytes (${engine.cachedPcmBytes}) must never exceed $budgetBytes",
                        engine.cachedPcmBytes <= budgetBytes,
                    )
                }

                assertEquals(2, engine.cachedPcmCount)
                assertEquals(budgetBytes, engine.cachedPcmBytes)
                assertFalse("Oldest entry should have been evicted", engine.isPcmCached(ids[0]))
                assertFalse("Second oldest entry should have been evicted", engine.isPcmCached(ids[1]))
                assertTrue("Most recent entries should remain cached", engine.isPcmCached(ids[2]))
                assertTrue("Most recent entries should remain cached", engine.isPcmCached(ids[3]))

                // Oversized clip (> budgetBytes) plays without exceeding the cache budget.
                val hugeId = UUID.randomUUID()
                val hugeOgg = File(tempDir, "$hugeId.ogg").apply { writeBytes(byteArrayOf(9, 9, 9)) }
                decodedByPath[hugeOgg.absolutePath] = ShortArray(clipSamples * 3) { 7 } // 6,000 bytes > 4,000
                assertTrue(engine.startVoice(channel = 10, soundId = hugeId, oggFile = hugeOgg, loop = false, initialSpatial = DEFAULT_SPATIAL))
                assertFalse("Oversized clip must not be inserted into pcmCache", engine.isPcmCached(hugeId))
                assertTrue(
                    "Spatial pcmCacheBytes (${engine.cachedPcmBytes}) must remain <= $budgetBytes",
                    engine.cachedPcmBytes <= budgetBytes,
                )
            } finally {
                engine.release()
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine trimMemory evicts LRU idle entries on normal and all idle on aggressive while preserving active voices and staged files`() {
        val tempDir = Files.createTempDirectory("spatial-pcm-trim-test").toFile()
        try {
            val clipSamples = 1_000 // 2,000 bytes each
            val clipBytes = clipSamples * 2L
            val budgetBytes = clipBytes * 5L // 10,000 bytes
            val decodedByPath = HashMap<String, ShortArray>()
            val engine = AndroidSpatialAudioEngine(
                maxVoices = 8,
                maxPcmCacheBytes = budgetBytes,
                decodeOgg = { file -> decodedByPath[file.absolutePath] },
                enableRenderThread = false,
            )
            try {
                // Start an active looping voice FIRST so it is the oldest entry in LRU order.
                val activeId = UUID.randomUUID()
                val activeOgg = File(tempDir, "$activeId.ogg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
                decodedByPath[activeOgg.absolutePath] = ShortArray(clipSamples) { 42 }
                assertTrue(engine.startVoice(channel = 1, soundId = activeId, oggFile = activeOgg, loop = true, initialSpatial = DEFAULT_SPATIAL))

                // Populate 4 idle entries by starting and stopping voices.
                val idleIds = List(4) { UUID.randomUUID() }
                val idleFiles = idleIds.mapIndexed { idx, id ->
                    val ogg = File(tempDir, "$id.ogg").apply { writeBytes(byteArrayOf(5, 6, 7, idx.toByte())) }
                    decodedByPath[ogg.absolutePath] = ShortArray(clipSamples) { (idx + 10).toShort() }
                    assertTrue(engine.startVoice(channel = idx + 2, soundId = id, oggFile = ogg, loop = false, initialSpatial = DEFAULT_SPATIAL))
                    engine.stopVoice(channel = idx + 2)
                    ogg
                }

                assertEquals(5, engine.cachedPcmCount)
                assertEquals(clipBytes * 5L, engine.cachedPcmBytes)
                assertEquals(1, engine.activeVoiceCount)

                // Normal trim: evicts LRU idle entries down to <= min(50% current, 50% limit) = 5,000 bytes.
                val bytesBeforeNormal = engine.cachedPcmBytes
                engine.trimMemory(aggressive = false)
                assertTrue(
                    "Normal trim must shrink spatial PCM cache (${engine.cachedPcmBytes}) to <= ${bytesBeforeNormal / 2L}",
                    engine.cachedPcmBytes <= bytesBeforeNormal / 2L,
                )
                assertTrue("Active voice sound must remain cached after normal trim", engine.isPcmCached(activeId))
                assertEquals("Active voice must not be stopped by normal trim", 1, engine.activeVoiceCount)
                assertFalse("Oldest idle sound must be evicted first on normal trim", engine.isPcmCached(idleIds[0]))
                assertFalse("Second oldest idle sound must be evicted on normal trim", engine.isPcmCached(idleIds[1]))
                assertTrue("Newest idle sound should survive normal trim", engine.isPcmCached(idleIds[3]))

                // Aggressive trim: evicts ALL remaining idle entries while keeping active voice intact.
                engine.trimMemory(aggressive = true)
                assertEquals(1, engine.cachedPcmCount)
                assertEquals(clipBytes, engine.cachedPcmBytes)
                assertTrue("Active voice sound must survive aggressive trim", engine.isPcmCached(activeId))
                assertEquals("Active voice must not be stopped by aggressive trim", 1, engine.activeVoiceCount)
                for (idleId in idleIds) {
                    assertFalse("Idle sound $idleId must be evicted on aggressive trim", engine.isPcmCached(idleId))
                }

                // Staged .ogg files on disk must remain untouched.
                assertTrue("Active staged .ogg must remain on disk", activeOgg.isFile)
                for (f in idleFiles) {
                    assertTrue("Idle staged .ogg ${f.name} must remain on disk", f.isFile)
                }
            } finally {
                engine.release()
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine normal trim targets 50 percent of current bytes when already below 50 percent of limit`() {
        val tempDir = Files.createTempDirectory("spatial-pcm-trim-half-current-test").toFile()
        try {
            val clipSamples = 1_000 // 2,000 bytes
            val clipBytes = clipSamples * 2L
            val budgetBytes = clipBytes * 10L // 20,000 bytes (50% of limit = 10,000 bytes)
            val decodedByPath = HashMap<String, ShortArray>()
            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = budgetBytes,
                decodeOgg = { file -> decodedByPath[file.absolutePath] },
                enableRenderThread = false,
            )
            try {
                // Populate only 4,000 bytes (already well below 50% of limit = 10,000 bytes).
                val ids = List(2) { UUID.randomUUID() }
                ids.forEachIndexed { idx, id ->
                    val ogg = File(tempDir, "$id.ogg").apply { writeBytes(byteArrayOf(1)) }
                    decodedByPath[ogg.absolutePath] = ShortArray(clipSamples) { 1 }
                    assertTrue(engine.startVoice(channel = idx + 1, soundId = id, oggFile = ogg, loop = false, initialSpatial = DEFAULT_SPATIAL))
                    engine.stopVoice(channel = idx + 1)
                }
                assertEquals(clipBytes * 2L, engine.cachedPcmBytes)

                // Normal trim must still cut current idle bytes by at least 50% (<= 2,000 bytes).
                engine.trimMemory(aggressive = false)
                assertEquals(clipBytes, engine.cachedPcmBytes)
                assertFalse("Oldest idle entry must be evicted", engine.isPcmCached(ids[0]))
                assertTrue("Newest idle entry should remain", engine.isPcmCached(ids[1]))
            } finally {
                engine.release()
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine discards stale decoded PCM and skips voice activation when clearCache runs during decode`() {
        val tempDir = Files.createTempDirectory("spatial-pcm-clear-race-test").toFile()
        val decodeEntered = CountDownLatch(1)
        val allowDecodeFinish = CountDownLatch(1)
        try {
            val soundId = UUID.randomUUID()
            val staleOgg = File(tempDir, "$soundId-old.ogg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val newOgg = File(tempDir, "$soundId-new.ogg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val stalePcm = ShortArray(1_000) { 11 } // 2,000 bytes
            val newPcm = ShortArray(1_500) { 22 } // 3,000 bytes
            val decodeCount = AtomicInteger(0)

            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { file ->
                    val call = decodeCount.incrementAndGet()
                    if (call == 1) {
                        decodeEntered.countDown()
                        val _ = allowDecodeFinish.await(5, TimeUnit.SECONDS)
                        stalePcm
                    } else if (file == newOgg) {
                        newPcm
                    } else {
                        null
                    }
                },
                enableRenderThread = false,
            )
            try {
                val startResult = AtomicReference<Boolean?>(null)
                val worker = Thread {
                    startResult.set(
                        engine.startVoice(
                            channel = 1,
                            soundId = soundId,
                            oggFile = staleOgg,
                            loop = false,
                            initialSpatial = DEFAULT_SPATIAL,
                        ),
                    )
                }
                worker.start()

                assertTrue("Expected decodeOgg to be entered off-lock", decodeEntered.await(3, TimeUnit.SECONDS))

                // Simulate grid switch / sound cache clear while decodeOgg is still in flight.
                engine.clearCache()
                allowDecodeFinish.countDown()
                worker.join(3_000L)
                assertFalse("Decode worker thread should have completed", worker.isAlive)

                assertEquals("Stale startVoice must return false after concurrent clearCache", false, startResult.get())
                assertEquals("Stale decoded PCM must not populate pcmCache", 0, engine.cachedPcmCount)
                assertEquals("pcmCacheBytes must remain 0 after discarding stale PCM", 0L, engine.cachedPcmBytes)
                assertFalse("Stale soundId must not be cached", engine.isPcmCached(soundId))
                assertEquals("No voice may be activated for stale decode", 0, engine.activeVoiceCount)

                // A subsequent decode for the same UUID must succeed and cache the new PCM.
                assertTrue(
                    "Subsequent startVoice for the same UUID must succeed",
                    engine.startVoice(
                        channel = 2,
                        soundId = soundId,
                        oggFile = newOgg,
                        loop = false,
                        initialSpatial = DEFAULT_SPATIAL,
                    ),
                )
                assertEquals(2, decodeCount.get())
                assertTrue("New PCM for the same UUID must be cached", engine.isPcmCached(soundId))
                assertEquals(1, engine.cachedPcmCount)
                assertEquals(newPcm.size.toLong() * 2L, engine.cachedPcmBytes)
                assertEquals(1, engine.activeVoiceCount)
            } finally {
                allowDecodeFinish.countDown()
                engine.release()
            }
        } finally {
            allowDecodeFinish.countDown()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine stale decode finishing after clearCache and new decode for same UUID does not clobber new cache entry or voice`() {
        val tempDir = Files.createTempDirectory("spatial-pcm-overlap-race-test").toFile()
        val staleDecodeEntered = CountDownLatch(1)
        val allowStaleDecodeFinish = CountDownLatch(1)
        try {
            val soundId = UUID.randomUUID()
            val staleOgg = File(tempDir, "$soundId-old.ogg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val newOgg = File(tempDir, "$soundId-new.ogg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val stalePcm = ShortArray(1_000) { 11 } // 2,000 bytes
            val newPcm = ShortArray(1_500) { 22 } // 3,000 bytes

            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { file ->
                    when (file) {
                        staleOgg -> {
                            staleDecodeEntered.countDown()
                            val _ = allowStaleDecodeFinish.await(5, TimeUnit.SECONDS)
                            stalePcm
                        }

                        newOgg -> newPcm

                        else -> null
                    }
                },
                enableRenderThread = false,
            )
            try {
                val staleResult = AtomicReference<Boolean?>(null)
                val staleWorker = Thread {
                    staleResult.set(
                        engine.startVoice(
                            channel = 1,
                            soundId = soundId,
                            oggFile = staleOgg,
                            loop = false,
                            initialSpatial = DEFAULT_SPATIAL,
                        ),
                    )
                }
                staleWorker.start()
                assertTrue("Expected stale decodeOgg to start", staleDecodeEntered.await(3, TimeUnit.SECONDS))

                // Clear cache and start a new-grid voice for the same UUID before the stale decode completes.
                engine.clearCache()
                assertTrue(
                    "New-grid startVoice must succeed after clearCache",
                    engine.startVoice(
                        channel = 1,
                        soundId = soundId,
                        oggFile = newOgg,
                        loop = false,
                        initialSpatial = DEFAULT_SPATIAL,
                    ),
                )
                assertEquals(newPcm.size.toLong() * 2L, engine.cachedPcmBytes)
                assertEquals(1, engine.activeVoiceCount)

                // Now let the stale decode finish: it must return false without clobbering the new cache entry or voice.
                allowStaleDecodeFinish.countDown()
                staleWorker.join(3_000L)
                assertFalse("Stale worker thread should have completed", staleWorker.isAlive)

                assertEquals("Stale startVoice must return false", false, staleResult.get())
                assertTrue("New PCM must remain cached", engine.isPcmCached(soundId))
                assertEquals(1, engine.cachedPcmCount)
                assertEquals(
                    "Cached PCM byte count must remain the new-grid clip size",
                    newPcm.size.toLong() * 2L,
                    engine.cachedPcmBytes,
                )
                assertEquals("New-grid active voice must remain active", 1, engine.activeVoiceCount)
            } finally {
                allowStaleDecodeFinish.countDown()
                engine.release()
            }
        } finally {
            allowStaleDecodeFinish.countDown()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSoundBackend partitions PCM cache budget when spatial engine is active and keeps 100 percent when inactive`() {
        for (heapMb in listOf(128L, 192L, 256L, 512L, 1024L)) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = heapMb * MIB,
                totalDeviceRamBytes = 4L * GIB,
                vramBudgetMb = 256,
            )
            val totalBudget = profile.soundPcmCacheBytes

            // With active spatial engine (maxVoices > 0): binaural + spatial <= soundPcmCacheBytes.
            val (binauralLimit, spatialLimit) = AndroidSoundBackend.partitionPcmCacheBudget(
                totalMaxPcmCacheBytes = totalBudget,
                hasSpatialEngine = true,
            )
            val spatialEngine = AndroidSpatialAudioEngine(
                maxVoices = 8,
                maxPcmCacheBytes = spatialLimit,
                enableRenderThread = false,
            )
            val backendWithSpatial = createTestBackend(
                spatialAudioEngine = spatialEngine,
                maxPcmCacheBytes = totalBudget,
            )
            try {
                assertEquals(binauralLimit, backendWithSpatial.maxPcmCacheBytesLimit)
                assertEquals(spatialLimit, spatialEngine.maxPcmCacheBytesLimit)
                assertTrue("Binaural limit must be positive", backendWithSpatial.maxPcmCacheBytesLimit > 0L)
                assertTrue("Spatial limit must be positive", spatialEngine.maxPcmCacheBytesLimit > 0L)
                assertTrue(
                    "Combined binaural (${backendWithSpatial.maxPcmCacheBytesLimit}) + spatial (${spatialEngine.maxPcmCacheBytesLimit}) must be <= $totalBudget on $heapMb MiB heap",
                    backendWithSpatial.maxPcmCacheBytesLimit + spatialEngine.maxPcmCacheBytesLimit <= totalBudget,
                )
                if (heapMb <= 256L) {
                    assertTrue(
                        "Spatial PCM cache limit (${spatialEngine.maxPcmCacheBytesLimit}) must scale below 10 MiB on $heapMb MiB heap",
                        spatialEngine.maxPcmCacheBytesLimit < 10L * MIB,
                    )
                }
            } finally {
                backendWithSpatial.close()
            }

            // With inactive NoOpSpatialAudioEngine (maxVoices == 0): 100% goes to binaural.
            val backendWithoutSpatial = createTestBackend(
                spatialAudioEngine = NoOpSpatialAudioEngine(),
                maxPcmCacheBytes = totalBudget,
            )
            try {
                assertEquals(
                    "Binaural limit must receive 100% of soundPcmCacheBytes when spatial maxVoices == 0",
                    totalBudget,
                    backendWithoutSpatial.maxPcmCacheBytesLimit,
                )
            } finally {
                backendWithoutSpatial.close()
            }
        }
    }

    @Test
    fun `AndroidSoundBackend trimMemory always delegates to spatialAudioEngine even when binaural pcmCache is empty and releases lock first`() {
        val trimEntered = CountDownLatch(1)
        val allowTrimFinish = CountDownLatch(1)
        val trimCalls = CopyOnWriteArrayList<Boolean>()
        val blockNextTrim = AtomicBoolean(false)

        val recordingSpatialEngine = object : SpatialAudioEngine {
            override val maxVoices: Int = 8
            override fun setOnVoiceFinished(listener: (Int) -> Unit) = Unit
            override fun startVoice(
                channel: Int,
                soundId: UUID,
                oggFile: File,
                loop: Boolean,
                initialSpatial: ChannelSpatialState,
            ): Boolean = false

            override fun updateSpatial(channel: Int, spatial: ChannelSpatialState) = Unit
            override fun stopVoice(channel: Int) = Unit
            override fun stopAllVoices() = Unit
            override fun clearCache() = Unit

            override fun trimMemory(aggressive: Boolean) {
                trimCalls += aggressive
                if (blockNextTrim.compareAndSet(true, false)) {
                    trimEntered.countDown()
                    val _ = allowTrimFinish.await(5, TimeUnit.SECONDS)
                }
            }

            override fun release() = Unit
        }

        val harness = createTestBackend(
            spatialAudioEngine = recordingSpatialEngine,
            maxPcmCacheBytes = 4L * MIB,
        )
        try {
            assertEquals("Binaural pcmCache must start empty", 0, harness.backend.cachedPcmCount)

            // Both normal and aggressive trims must delegate when binaural pcmCache is empty.
            harness.backend.trimMemory(aggressive = false)
            harness.backend.trimMemory(aggressive = true)
            assertEquals(listOf(false, true), trimCalls.toList())

            // Behavioral lock-order verification: while spatialAudioEngine.trimMemory is executing,
            // another thread must be able to acquire AndroidSoundBackend.lock (via cachedPcmCount) without blocking.
            blockNextTrim.set(true)
            val trimThread = Thread { harness.backend.trimMemory(aggressive = false) }
            trimThread.start()
            assertTrue("Expected spatialAudioEngine.trimMemory to be entered", trimEntered.await(3, TimeUnit.SECONDS))

            val lockFreeCheck = CountDownLatch(1)
            val probeThread = Thread {
                val _ = harness.backend.cachedPcmCount
                lockFreeCheck.countDown()
            }
            probeThread.start()
            assertTrue(
                "AndroidSoundBackend.lock must not be held while calling spatialAudioEngine.trimMemory",
                lockFreeCheck.await(3, TimeUnit.SECONDS),
            )

            allowTrimFinish.countDown()
            trimThread.join(3_000L)
            probeThread.join(3_000L)
            assertEquals(listOf(false, true, false), trimCalls.toList())

            // After release(), trimMemory must be a no-op and not invoke spatialAudioEngine.trimMemory.
            harness.backend.release()
            harness.backend.trimMemory(aggressive = true)
            assertEquals(listOf(false, true, false), trimCalls.toList())
        } finally {
            allowTrimFinish.countDown()
            harness.close()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine mixBlock releases lock during PCM accumulation so updateSpatial trimMemory and stopVoice do not block`() {
        val tempDir = Files.createTempDirectory("spatial-mix-offlock-test").toFile()
        val mixEntered = CountDownLatch(1)
        val allowMixFinish = CountDownLatch(1)
        try {
            val decodedByPath = HashMap<String, ShortArray>()
            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { file -> decodedByPath[file.absolutePath] },
                enableRenderThread = false,
            )
            try {
                val id1 = UUID.randomUUID()
                val ogg1 = File(tempDir, "$id1.ogg").apply { writeBytes(byteArrayOf(1)) }
                decodedByPath[ogg1.absolutePath] = ShortArray(2_048) { 4_000 }

                val id2 = UUID.randomUUID()
                val ogg2 = File(tempDir, "$id2.ogg").apply { writeBytes(byteArrayOf(2)) }
                decodedByPath[ogg2.absolutePath] = ShortArray(2_048) { 2_000 }

                val idleId = UUID.randomUUID()
                val idleOgg = File(tempDir, "$idleId.ogg").apply { writeBytes(byteArrayOf(3)) }
                decodedByPath[idleOgg.absolutePath] = ShortArray(2_048) { 1_000 }

                assertTrue(engine.startVoice(channel = 1, soundId = id1, oggFile = ogg1, loop = true, initialSpatial = DEFAULT_SPATIAL))
                assertTrue(engine.startVoice(channel = 2, soundId = id2, oggFile = ogg2, loop = true, initialSpatial = DEFAULT_SPATIAL))
                assertTrue(engine.startVoice(channel = 3, soundId = idleId, oggFile = idleOgg, loop = false, initialSpatial = DEFAULT_SPATIAL))
                engine.stopVoice(channel = 3)
                assertTrue(engine.isPcmCached(idleId))

                val mixFloat = FloatArray(AndroidSpatialAudioEngine.MIX_BUFFER_SAMPLES)
                val mixResult = AtomicReference<AndroidSpatialAudioEngine.MixBlockResult?>(null)
                val mixerThread = Thread {
                    mixResult.set(
                        engine.mixBlock(mixFloat) {
                            mixEntered.countDown()
                            val _ = allowMixFinish.await(5, TimeUnit.SECONDS)
                        },
                    )
                }
                mixerThread.start()
                assertTrue("Expected mixBlock to enter off-lock accumulation", mixEntered.await(3, TimeUnit.SECONDS))

                // While mixBlock is paused mid-accumulation, caller operations must complete without blocking.
                val updatedSpatial = ChannelSpatialState(
                    worldPosition = Vec3.ZERO,
                    relativeRight = -2f,
                    relativeForward = 0f,
                    relativeUp = 0f,
                    distanceMeters = 2f,
                    attenuation = 0f,
                )
                val callerDone = CountDownLatch(1)
                val callerThread = Thread {
                    engine.updateSpatial(channel = 1, spatial = updatedSpatial)
                    engine.trimMemory(aggressive = true)
                    engine.stopVoice(channel = 2)
                    callerDone.countDown()
                }
                callerThread.start()
                assertTrue(
                    "updateSpatial, trimMemory, and stopVoice must not block while mixBlock is accumulating PCM",
                    callerDone.await(3, TimeUnit.SECONDS),
                )

                allowMixFinish.countDown()
                mixerThread.join(3_000L)
                callerThread.join(3_000L)
                assertFalse("Mixer thread should have completed", mixerThread.isAlive)
                assertEquals(AndroidSpatialAudioEngine.MixBlockResult.ACTIVE, mixResult.get())
                assertEquals(1, engine.activeVoiceCount)
                assertFalse("Idle PCM cache entry should have been evicted by concurrent trimMemory", engine.isPcmCached(idleId))

                // Next mixBlock must observe the updated zero-attenuation gains on channel 1.
                val nextMix = FloatArray(AndroidSpatialAudioEngine.MIX_BUFFER_SAMPLES)
                assertEquals(AndroidSpatialAudioEngine.MixBlockResult.ACTIVE, engine.mixBlock(nextMix))
                assertTrue("Updated zero-attenuation gains must silence channel 1 on next block", nextMix.all { it == 0f })
            } finally {
                allowMixFinish.countDown()
                engine.release()
            }
        } finally {
            allowMixFinish.countDown()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine replacing channel during off-lock mix preserves new voice and skips stale onVoiceFinished`() {
        val tempDir = Files.createTempDirectory("spatial-mix-replace-race-test").toFile()
        val mixEntered = CountDownLatch(1)
        val allowMixFinish = CountDownLatch(1)
        try {
            val decodedByPath = HashMap<String, ShortArray>()
            val finishedChannels = CopyOnWriteArrayList<Int>()
            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { file -> decodedByPath[file.absolutePath] },
                enableRenderThread = false,
            )
            engine.setOnVoiceFinished { ch -> finishedChannels += ch }
            try {
                val oldId = UUID.randomUUID()
                val oldOgg = File(tempDir, "$oldId.ogg").apply { writeBytes(byteArrayOf(1)) }
                decodedByPath[oldOgg.absolutePath] = ShortArray(128) { 1_000 }

                val newId = UUID.randomUUID()
                val newOgg = File(tempDir, "$newId.ogg").apply { writeBytes(byteArrayOf(2)) }
                decodedByPath[newOgg.absolutePath] = ShortArray(2_048) { 10_000 }

                assertTrue(engine.startVoice(channel = 1, soundId = oldId, oggFile = oldOgg, loop = false, initialSpatial = DEFAULT_SPATIAL))

                val mixFloat = FloatArray(AndroidSpatialAudioEngine.MIX_BUFFER_SAMPLES)
                val mixResult = AtomicReference<AndroidSpatialAudioEngine.MixBlockResult?>(null)
                val mixerThread = Thread {
                    mixResult.set(
                        engine.mixBlock(mixFloat) {
                            mixEntered.countDown()
                            val _ = allowMixFinish.await(5, TimeUnit.SECONDS)
                        },
                    )
                }
                mixerThread.start()
                assertTrue("Expected mixBlock to enter off-lock accumulation", mixEntered.await(3, TimeUnit.SECONDS))

                // Replace channel 1 while the old short voice is mid-mix and about to finish.
                engine.stopVoice(channel = 1)
                assertTrue(engine.startVoice(channel = 1, soundId = newId, oggFile = newOgg, loop = true, initialSpatial = DEFAULT_SPATIAL))

                allowMixFinish.countDown()
                mixerThread.join(3_000L)
                assertFalse("Mixer thread should have completed", mixerThread.isAlive)
                assertEquals(AndroidSpatialAudioEngine.MixBlockResult.ACTIVE, mixResult.get())

                assertTrue("Stale onVoiceFinished callback must not fire for replaced channel", finishedChannels.isEmpty())
                assertEquals("Replacement voice must remain active", 1, engine.activeVoiceCount)

                // Verify the replacement voice (amplitude 10_000) renders on the next block.
                val nextMix = FloatArray(AndroidSpatialAudioEngine.MIX_BUFFER_SAMPLES)
                assertEquals(AndroidSpatialAudioEngine.MixBlockResult.ACTIVE, engine.mixBlock(nextMix))
                val expectedGains = FloatArray(Spatial51Panning.CHANNEL_COUNT)
                Spatial51Panning.computeGains(DEFAULT_SPATIAL, expectedGains)
                assertEquals(10_000f * expectedGains[Spatial51Panning.CH_FR], nextMix[Spatial51Panning.CH_FR], 1e-2f)
            } finally {
                allowMixFinish.countDown()
                engine.release()
            }
        } finally {
            allowMixFinish.countDown()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine concurrent release during off-lock mix suppresses onVoiceFinished callbacks`() {
        val tempDir = Files.createTempDirectory("spatial-mix-release-race-test").toFile()
        val mixEntered = CountDownLatch(1)
        val allowMixFinish = CountDownLatch(1)
        try {
            val decodedByPath = HashMap<String, ShortArray>()
            val finishedChannels = CopyOnWriteArrayList<Int>()
            val engine = AndroidSpatialAudioEngine(
                maxVoices = 4,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { file -> decodedByPath[file.absolutePath] },
                enableRenderThread = false,
            )
            engine.setOnVoiceFinished { ch -> finishedChannels += ch }
            try {
                val id = UUID.randomUUID()
                val ogg = File(tempDir, "$id.ogg").apply { writeBytes(byteArrayOf(1)) }
                decodedByPath[ogg.absolutePath] = ShortArray(128) { 1_000 }
                assertTrue(engine.startVoice(channel = 1, soundId = id, oggFile = ogg, loop = false, initialSpatial = DEFAULT_SPATIAL))

                val mixFloat = FloatArray(AndroidSpatialAudioEngine.MIX_BUFFER_SAMPLES)
                val mixResult = AtomicReference<AndroidSpatialAudioEngine.MixBlockResult?>(null)
                val mixerThread = Thread {
                    mixResult.set(
                        engine.mixBlock(mixFloat) {
                            mixEntered.countDown()
                            val _ = allowMixFinish.await(5, TimeUnit.SECONDS)
                        },
                    )
                }
                mixerThread.start()
                assertTrue("Expected mixBlock to enter off-lock accumulation", mixEntered.await(3, TimeUnit.SECONDS))

                engine.release()
                allowMixFinish.countDown()
                mixerThread.join(3_000L)
                assertFalse("Mixer thread should have completed", mixerThread.isAlive)
                assertEquals(AndroidSpatialAudioEngine.MixBlockResult.RELEASED, mixResult.get())
                assertTrue("onVoiceFinished must not fire after release()", finishedChannels.isEmpty())
                assertEquals(0, engine.activeVoiceCount)
            } finally {
                allowMixFinish.countDown()
                engine.release()
            }
        } finally {
            allowMixFinish.countDown()
            val _ = tempDir.deleteRecursively()
        }
    }

    private class MinimalBackendHarness(
        val backend: AndroidSoundBackend,
        private val dir: File,
        private val scope: CoroutineScope,
        private val ioExecutor: ExecutorService,
    ) {
        val maxPcmCacheBytesLimit: Long
            get() = backend.maxPcmCacheBytesLimit

        fun close() {
            backend.release()
            val _ = runCatching { ioExecutor.awaitTermination(5, TimeUnit.SECONDS) }
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    private fun createTestBackend(
        spatialAudioEngine: SpatialAudioEngine,
        maxPcmCacheBytes: Long,
    ): MinimalBackendHarness {
        val dir = Files.createTempDirectory("sound-backend-budget-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dummyHttp = object : Http {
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
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val sounds = SoundFetcher(
            http = dummyHttp,
            scope = scope,
            capability = { "https://example.invalid/asset" },
        )
        val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "SpatialBudgetTestIo").apply { isDaemon = true }
        }
        val scheduler = object : AndroidSoundBackend.CallbackScheduler {
            override fun post(action: Runnable) = action.run()
            override fun postDelayed(action: Runnable, delayMs: Long) = Unit
            override fun removeCallbacks(action: Runnable) = Unit
            override fun shutdown() = Unit
        }
        val sink = object : AndroidSoundBackend.StereoAudioSink {
            override val bufferFrames: Int = 256
            override fun play() = Unit
            override fun pauseAndFlush() = Unit
            override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int = count
            override fun stopAndRelease() = Unit
        }
        val headTracker = object : AndroidSoundBackend.HeadTrackerHandle {
            override fun start() = Unit
            override fun recenter() = Unit
            override fun stop() = Unit
        }
        val backend = AndroidSoundBackend(
            dir = dir,
            sounds = sounds,
            pcmDecoder = AndroidSoundBackend.PcmDecoder { _, _ -> null },
            audioSinkFactory = { sink },
            headTrackerFactory = { headTracker },
            callbackScheduler = scheduler,
            ioExecutor = ioExecutor,
            shutdownIoExecutorOnRelease = true,
            spatialAudioEngine = spatialAudioEngine,
            maxPcmCacheBytes = maxPcmCacheBytes,
        )
        return MinimalBackendHarness(backend, dir, scope, ioExecutor)
    }
}
