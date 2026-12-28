package app.linkpoint.viewer.audio

import android.media.AudioTrack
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

    @Test
    fun `AndroidSoundBackend scales legacy SoundPool maxSamplesLimit with PCM budget and enforces it on load`() {
        assertEquals(1, AndroidSoundBackend.computeMaxSamplesLimit(0L))
        assertEquals(1, AndroidSoundBackend.computeMaxSamplesLimit(1024L))
        assertEquals(1, AndroidSoundBackend.computeMaxSamplesLimit(AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES - 1L))
        assertEquals(
            4,
            AndroidSoundBackend.computeMaxSamplesLimit(4L * MIB),
        )
        assertEquals(
            27,
            AndroidSoundBackend.computeMaxSamplesLimit(24L * MIB),
        )
        assertEquals(
            AndroidSoundBackend.MAX_SAMPLES,
            AndroidSoundBackend.computeMaxSamplesLimit(64L * MIB),
        )

        val budgetForThree = AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES * 3L
        val harness = createLegacyPoolBackend(maxPcmCacheBytes = budgetForThree)
        try {
            assertEquals(3, harness.backend.maxSamplesLimit)

            val ids = List(5) { UUID.randomUUID() }
            val files = ids.map { id -> harness.stageOgg(id) }
            ids.forEachIndexed { idx, id ->
                harness.backend.play(channel = idx + 1, soundId = id, loop = false, left = 0.5f, right = 0.5f)
                harness.drain()
                harness.backend.stop(channel = idx + 1)
                harness.drain()
                assertTrue(
                    "Loaded SoundPool samples (${harness.backend.cachedSampleCount}) must not exceed maxSamplesLimit (${harness.backend.maxSamplesLimit})",
                    harness.backend.cachedSampleCount <= 3,
                )
            }

            assertEquals(3, harness.backend.cachedSampleCount)
            assertFalse("Oldest idle sample must be evicted on load overflow", harness.backend.isSampleCached(ids[0]))
            assertFalse("Second oldest idle sample must be evicted on load overflow", harness.backend.isSampleCached(ids[1]))
            assertTrue("Newest 3 samples must remain cached", harness.backend.isSampleCached(ids[2]))
            assertTrue("Newest 3 samples must remain cached", harness.backend.isSampleCached(ids[3]))
            assertTrue("Newest 3 samples must remain cached", harness.backend.isSampleCached(ids[4]))

            val expectedUnloads = listOf(
                harness.pool.sampleIdFor(ids[0]),
                harness.pool.sampleIdFor(ids[1]),
            )
            assertEquals(expectedUnloads, harness.pool.unloadedSampleIds.toList())
            assertFalse("Load-overflow eviction should delete oldest staged .ogg", files[0].exists())
            assertFalse("Load-overflow eviction should delete second oldest staged .ogg", files[1].exists())
            assertTrue("Retained staged .ogg files must remain on disk", files[2].isFile)
            assertTrue("Retained staged .ogg files must remain on disk", files[3].isFile)
            assertTrue("Retained staged .ogg files must remain on disk", files[4].isFile)
        } finally {
            harness.close()
        }
    }

    @Test
    fun `AndroidSoundBackend updateCacheLimits shrinks maxSamplesLimit and unloads excess idle SoundPool samples off-lock without deleting staged files`() {
        val unloadEntered = CountDownLatch(1)
        val allowUnloadFinish = CountDownLatch(1)
        val blockNextUnload = AtomicBoolean(false)

        val harness = createLegacyPoolBackend(
            maxPcmCacheBytes = AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES * 6L,
            onUnload = {
                if (blockNextUnload.compareAndSet(true, false)) {
                    unloadEntered.countDown()
                    val _ = allowUnloadFinish.await(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            assertEquals(6, harness.backend.maxSamplesLimit)

            // Keep 1 active looping sample (oldest in LRU) + 4 idle samples.
            val activeId = UUID.randomUUID()
            val activeFile = harness.stageOgg(activeId)
            harness.backend.play(channel = 1, soundId = activeId, loop = true, left = 0.5f, right = 0.5f)
            harness.drain()

            val idleIds = List(4) { UUID.randomUUID() }
            val idleFiles = idleIds.mapIndexed { idx, id ->
                val f = harness.stageOgg(id)
                harness.backend.play(channel = idx + 2, soundId = id, loop = false, left = 0.5f, right = 0.5f)
                harness.drain()
                harness.backend.stop(channel = idx + 2)
                harness.drain()
                f
            }

            assertEquals(5, harness.backend.cachedSampleCount)
            assertTrue(harness.pool.unloadedSampleIds.isEmpty())

            // Shrink budget to allow 2 samples: should evict the 3 oldest idle samples (keeping activeId + newest idle).
            blockNextUnload.set(true)
            harness.backend.updateCacheLimits(AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES * 2L)
            assertEquals(2, harness.backend.maxSamplesLimit)
            assertTrue("Expected PoolHandle.unload to run asynchronously on callbackScheduler", unloadEntered.await(3, TimeUnit.SECONDS))

            // Verify AndroidSoundBackend.lock is NOT held while PoolHandle.unload executes.
            val lockFreeCheck = CountDownLatch(1)
            val probeThread = Thread {
                val _ = harness.backend.cachedSampleCount
                lockFreeCheck.countDown()
            }
            probeThread.start()
            assertTrue(
                "AndroidSoundBackend.lock must not be held while PoolHandle.unload executes",
                lockFreeCheck.await(3, TimeUnit.SECONDS),
            )

            allowUnloadFinish.countDown()
            probeThread.join(3_000L)
            harness.drain()

            assertEquals(2, harness.backend.cachedSampleCount)
            assertTrue("Active playing sample must remain cached", harness.backend.isSampleCached(activeId))
            assertFalse("Oldest idle sample must be evicted", harness.backend.isSampleCached(idleIds[0]))
            assertFalse("Second oldest idle sample must be evicted", harness.backend.isSampleCached(idleIds[1]))
            assertFalse("Third oldest idle sample must be evicted", harness.backend.isSampleCached(idleIds[2]))
            assertTrue("Newest idle sample must remain cached", harness.backend.isSampleCached(idleIds[3]))

            val expectedUnloads = listOf(
                harness.pool.sampleIdFor(idleIds[0]),
                harness.pool.sampleIdFor(idleIds[1]),
                harness.pool.sampleIdFor(idleIds[2]),
            )
            assertEquals(expectedUnloads, harness.pool.unloadedSampleIds.toList())
            assertTrue("Active channel must not be stopped by updateCacheLimits", harness.pool.stoppedStreams.none { it == harness.pool.streamFor(activeId) })

            // Staged .ogg files must remain on disk after updateCacheLimits eviction.
            assertTrue("Active staged .ogg must remain on disk", activeFile.isFile)
            for (f in idleFiles) {
                assertTrue("Evicted staged .ogg ${f.name} must remain on disk after updateCacheLimits", f.isFile)
            }
        } finally {
            allowUnloadFinish.countDown()
            harness.close()
        }
    }

    @Test
    fun `AndroidSoundBackend trimMemory evicts idle SoundPool samples on normal and aggressive trims while preserving active samples and staged files`() {
        val unloadEntered = CountDownLatch(1)
        val allowUnloadFinish = CountDownLatch(1)
        val blockNextUnload = AtomicBoolean(false)

        val harness = createLegacyPoolBackend(
            maxPcmCacheBytes = AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES * 8L,
            onUnload = {
                if (blockNextUnload.compareAndSet(true, false)) {
                    unloadEntered.countDown()
                    val _ = allowUnloadFinish.await(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            assertEquals(8, harness.backend.maxSamplesLimit)

            // Active looping sound (oldest in LRU order) + 4 idle sounds -> 5 cached samples.
            val activeId = UUID.randomUUID()
            val activeFile = harness.stageOgg(activeId)
            harness.backend.play(channel = 1, soundId = activeId, loop = true, left = 0.5f, right = 0.5f)
            harness.drain()

            val idleIds = List(4) { UUID.randomUUID() }
            val idleFiles = idleIds.mapIndexed { idx, id ->
                val f = harness.stageOgg(id)
                harness.backend.play(channel = idx + 2, soundId = id, loop = false, left = 0.5f, right = 0.5f)
                harness.drain()
                harness.backend.stop(channel = idx + 2)
                harness.drain()
                f
            }

            assertEquals(5, harness.backend.cachedSampleCount)
            assertTrue(harness.pool.unloadedSampleIds.isEmpty())

            // Normal trim: target = min(5 / 2, 8 / 2) = 2 -> evicts 3 oldest idle samples, leaving activeId + idleIds[3].
            blockNextUnload.set(true)
            harness.backend.trimMemory(aggressive = false)
            assertTrue("Expected PoolHandle.unload to run asynchronously on callbackScheduler", unloadEntered.await(3, TimeUnit.SECONDS))

            val lockFreeCheck = CountDownLatch(1)
            val probeThread = Thread {
                val _ = harness.backend.cachedSampleCount
                lockFreeCheck.countDown()
            }
            probeThread.start()
            assertTrue(
                "AndroidSoundBackend.lock must not be held during trimMemory PoolHandle.unload",
                lockFreeCheck.await(3, TimeUnit.SECONDS),
            )

            allowUnloadFinish.countDown()
            probeThread.join(3_000L)
            harness.drain()

            assertEquals(2, harness.backend.cachedSampleCount)
            assertTrue("Active playing sample must survive normal trim", harness.backend.isSampleCached(activeId))
            assertFalse("Oldest idle sample must be evicted on normal trim", harness.backend.isSampleCached(idleIds[0]))
            assertFalse("Second oldest idle sample must be evicted on normal trim", harness.backend.isSampleCached(idleIds[1]))
            assertFalse("Third oldest idle sample must be evicted on normal trim", harness.backend.isSampleCached(idleIds[2]))
            assertTrue("Newest idle sample must survive normal trim", harness.backend.isSampleCached(idleIds[3]))

            // Aggressive trim: evicts remaining idle sample (idleIds[3]) while keeping activeId intact.
            harness.backend.trimMemory(aggressive = true)
            harness.drain()

            assertEquals(1, harness.backend.cachedSampleCount)
            assertTrue("Active playing sample must survive aggressive trim", harness.backend.isSampleCached(activeId))
            for (idleId in idleIds) {
                assertFalse("Idle sample $idleId must be evicted on aggressive trim", harness.backend.isSampleCached(idleId))
            }
            assertEquals(
                idleIds.map { harness.pool.sampleIdFor(it) },
                harness.pool.unloadedSampleIds.toList(),
            )
            assertTrue("Active channel must not be stopped by trimMemory", harness.pool.stoppedStreams.none { it == harness.pool.streamFor(activeId) })

            // Staged .ogg files must remain on disk so evicted sounds reload cleanly on replay.
            assertTrue("Active staged .ogg must remain on disk", activeFile.isFile)
            for (f in idleFiles) {
                assertTrue("Idle staged .ogg ${f.name} must remain on disk after trimMemory", f.isFile)
            }

            // Replaying an evicted idle sound reloads cleanly from the preserved staged .ogg file.
            val loadsBeforeReplay = harness.pool.loadCount.get()
            harness.backend.play(channel = 9, soundId = idleIds[0], loop = false, left = 0.5f, right = 0.5f)
            harness.drain()
            assertTrue("Evicted sample must reload cleanly on replay", harness.pool.loadCount.get() > loadsBeforeReplay)
            assertTrue("Reloaded sample must be cached again", harness.backend.isSampleCached(idleIds[0]))
        } finally {
            allowUnloadFinish.countDown()
            harness.close()
        }
    }

    @Test
    fun `AndroidSoundBackend aggressive trimMemory and updateCacheLimits preserve in-flight staging SoundPool samples`() {
        val stagingId = UUID.randomUUID()
        val idleId = UUID.randomUUID()
        val loadStarted = CountDownLatch(1)
        val allowLoadFinish = CountDownLatch(1)

        val harness = createLegacyPoolBackend(
            maxPcmCacheBytes = AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES * 4L,
            onLoad = { path, _ ->
                if (path.endsWith("$stagingId.ogg")) {
                    loadStarted.countDown()
                    val _ = allowLoadFinish.await(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            val idleFile = harness.stageOgg(idleId)
            val stagingFile = harness.stageOgg(stagingId)

            // Load and stop idleId so it sits in samples as an idle entry.
            harness.backend.play(channel = 1, soundId = idleId, loop = false, left = 0.5f, right = 0.5f)
            harness.drain()
            harness.backend.stop(channel = 1)
            harness.drain()
            assertTrue(harness.backend.isSampleCached(idleId))

            // Start loading stagingId; pause inside PoolHandle.load() so stagingId is in stagingSamples.
            harness.backend.play(channel = 2, soundId = stagingId, loop = false, left = 0.5f, right = 0.5f)
            assertTrue("Expected SoundPool.load to enter for stagingId", loadStarted.await(3, TimeUnit.SECONDS))
            // Stop channel 2 so only stagingSamples protects stagingId.
            harness.backend.stop(channel = 2)

            // Trigger both updateCacheLimits and aggressive trimMemory while stagingId is in flight.
            harness.backend.updateCacheLimits(AndroidSoundBackend.SOUNDPOOL_MAX_PCM_BYTES)
            harness.backend.trimMemory(aggressive = true)

            // Release the paused load and drain queued async unloads.
            allowLoadFinish.countDown()
            harness.drain()

            assertFalse("Idle sample must have been evicted", harness.backend.isSampleCached(idleId))
            assertTrue("In-flight staging sample must complete loading and remain cached", harness.backend.isSampleCached(stagingId))
            assertEquals(listOf(harness.pool.sampleIdFor(idleId)), harness.pool.unloadedSampleIds.toList())
            assertTrue("Idle staged .ogg must remain on disk", idleFile.isFile)
            assertTrue("Staging .ogg must remain on disk", stagingFile.isFile)
        } finally {
            allowLoadFinish.countDown()
            harness.close()
        }
    }

    private class FakeLegacyPool(
        private val onLoad: ((path: String, sampleId: Int) -> Unit)? = null,
        private val onUnload: ((sampleId: Int) -> Unit)? = null,
    ) : AndroidSoundBackend.PoolHandle {
        private val nextSampleId = AtomicInteger(1)
        private val nextStreamId = AtomicInteger(100)
        private val sampleIdsByUuid = HashMap<UUID, Int>()
        private val streamIdsBySampleId = HashMap<Int, Int>()
        private var loadCompleteListener: ((sampleId: Int, status: Int) -> Unit)? = null

        val loadCount = AtomicInteger(0)
        val unloadedSampleIds = CopyOnWriteArrayList<Int>()
        val stoppedStreams = CopyOnWriteArrayList<Int>()

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            loadCompleteListener = listener
        }

        override fun load(path: String): Int {
            val id = nextSampleId.getAndIncrement()
            loadCount.incrementAndGet()
            val uuid = runCatching { UUID.fromString(File(path).name.removeSuffix(".ogg")) }.getOrNull()
            if (uuid != null) {
                synchronized(sampleIdsByUuid) {
                    sampleIdsByUuid[uuid] = id
                }
            }
            onLoad?.invoke(path, id)
            loadCompleteListener?.invoke(id, 0)
            return id
        }

        override fun unload(sampleId: Int) {
            onUnload?.invoke(sampleId)
            unloadedSampleIds += sampleId
        }

        override fun play(sampleId: Int, left: Float, right: Float, loop: Boolean): Int {
            val streamId = nextStreamId.getAndIncrement()
            synchronized(streamIdsBySampleId) {
                streamIdsBySampleId[sampleId] = streamId
            }
            return streamId
        }

        override fun setVolume(streamId: Int, left: Float, right: Float) = Unit

        override fun stop(streamId: Int) {
            stoppedStreams += streamId
        }

        override fun release() = Unit

        fun sampleIdFor(soundId: UUID): Int = synchronized(sampleIdsByUuid) {
            requireNotNull(sampleIdsByUuid[soundId]) { "No sampleId recorded for $soundId" }
        }

        fun streamFor(soundId: UUID): Int {
            val sampleId = sampleIdFor(soundId)
            return synchronized(streamIdsBySampleId) {
                requireNotNull(streamIdsBySampleId[sampleId]) { "No streamId recorded for $soundId" }
            }
        }
    }

    private class LegacyPoolBackendHarness(
        val backend: AndroidSoundBackend,
        val pool: FakeLegacyPool,
        private val dir: File,
        private val scope: CoroutineScope,
        private val ioExecutor: ExecutorService,
        private val callbackExecutor: ExecutorService,
    ) {
        fun stageOgg(soundId: UUID): File = File(dir, "$soundId.ogg").apply {
            writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        }

        fun drain() {
            // Drain ioExecutor -> callbackExecutor -> ioExecutor (for any follow-up conditional deletes).
            repeat(2) {
                val ioLatch = CountDownLatch(1)
                ioExecutor.execute { ioLatch.countDown() }
                assertTrue("Timed out draining ioExecutor", ioLatch.await(5, TimeUnit.SECONDS))

                val cbLatch = CountDownLatch(1)
                callbackExecutor.execute { cbLatch.countDown() }
                assertTrue("Timed out draining callbackExecutor", cbLatch.await(5, TimeUnit.SECONDS))
            }
        }

        fun close() {
            backend.release()
            val _ = runCatching { ioExecutor.awaitTermination(5, TimeUnit.SECONDS) }
            callbackExecutor.shutdown()
            val _ = runCatching { callbackExecutor.awaitTermination(5, TimeUnit.SECONDS) }
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    private fun createLegacyPoolBackend(
        maxPcmCacheBytes: Long,
        onLoad: ((path: String, sampleId: Int) -> Unit)? = null,
        onUnload: ((sampleId: Int) -> Unit)? = null,
    ): LegacyPoolBackendHarness {
        val dir = Files.createTempDirectory("sound-backend-legacy-pool-test").toFile()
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
            Thread(r, "LegacyPoolTestIo").apply { isDaemon = true }
        }
        val callbackExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "LegacyPoolTestCb").apply { isDaemon = true }
        }
        val scheduler = object : AndroidSoundBackend.CallbackScheduler {
            override fun post(action: Runnable) {
                if (!callbackExecutor.isShutdown) {
                    val _ = runCatching { callbackExecutor.execute(action) }
                }
            }

            override fun postDelayed(action: Runnable, delayMs: Long) = Unit
            override fun removeCallbacks(action: Runnable) = Unit
            override fun shutdown() = Unit
        }
        val pool = FakeLegacyPool(onLoad = onLoad, onUnload = onUnload)
        val fakePlayer = object : AndroidSoundBackend.PlayerHandle {
            override fun setDataSource(path: String) = Unit
            override fun setLooping(loop: Boolean) = Unit
            override fun setVolume(left: Float, right: Float) = Unit
            override fun setOnPreparedListener(listener: () -> Unit) = Unit
            override fun setOnCompletionListener(listener: () -> Unit) = Unit
            override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Unit) = Unit
            override fun prepareAsync() = Unit
            override fun start() = Unit
            override fun stopResetRelease() = Unit
        }
        val backend = AndroidSoundBackend(
            dir = dir,
            sounds = sounds,
            poolFactory = { pool },
            playerFactory = { fakePlayer },
            callbackScheduler = scheduler,
            ioExecutor = ioExecutor,
            shutdownIoExecutorOnRelease = true,
            maxPcmCacheBytes = maxPcmCacheBytes,
        )
        return LegacyPoolBackendHarness(backend, pool, dir, scope, ioExecutor, callbackExecutor)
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

    @Test
    fun `AndroidSpatialAudioEngine drains voices notifies onVoiceFinished and recovers maxVoices slots after negative write`() {
        val tempDir = Files.createTempDirectory("spatial-write-error-test").toFile()
        val allowWriteFailure = CountDownLatch(1)
        val firstTrackWriteStarted = CountDownLatch(1)
        val firstTrackReleased = CountDownLatch(1)
        val secondTrackWritten = CountDownLatch(1)
        try {
            val clip = ShortArray(4_800) { 1_000 }
            val trackCalls = AtomicInteger(0)
            val failingTrack = object : SpatialAudioTrackHandle {
                override fun play() = Unit

                override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int {
                    firstTrackWriteStarted.countDown()
                    val _ = allowWriteFailure.await(5, TimeUnit.SECONDS)
                    return AudioTrack.ERROR_DEAD_OBJECT
                }

                override fun stopAndRelease() {
                    firstTrackReleased.countDown()
                }
            }
            val healthyTrack = object : SpatialAudioTrackHandle {
                override fun play() = Unit

                override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int {
                    secondTrackWritten.countDown()
                    Thread.yield()
                    return count
                }

                override fun stopAndRelease() = Unit
            }

            val engine = AndroidSpatialAudioEngine(
                maxVoices = 2,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { clip },
                enableRenderThread = true,
                trackFactory = {
                    if (trackCalls.incrementAndGet() == 1) failingTrack else healthyTrack
                },
            )
            val finishedChannels = CopyOnWriteArrayList<Int>()
            val finishedLatch = CountDownLatch(2)
            val activeCountDuringCallback = CopyOnWriteArrayList<Int>()
            engine.setOnVoiceFinished { ch ->
                // Calling activeVoiceCount inside onVoiceFinished also confirms the callback runs outside lock.
                activeCountDuringCallback += engine.activeVoiceCount
                finishedChannels += ch
                finishedLatch.countDown()
            }

            try {
                val id1 = UUID.randomUUID()
                val id2 = UUID.randomUUID()
                val id3 = UUID.randomUUID()
                val ogg1 = File(tempDir, "$id1.ogg").apply { writeBytes(byteArrayOf(1)) }
                val ogg2 = File(tempDir, "$id2.ogg").apply { writeBytes(byteArrayOf(2)) }
                val ogg3 = File(tempDir, "$id3.ogg").apply { writeBytes(byteArrayOf(3)) }

                assertTrue(engine.startVoice(channel = 1, soundId = id1, oggFile = ogg1, loop = true, initialSpatial = DEFAULT_SPATIAL))
                assertTrue(engine.startVoice(channel = 2, soundId = id2, oggFile = ogg2, loop = true, initialSpatial = DEFAULT_SPATIAL))
                assertFalse(
                    "Third voice must be rejected while maxVoices=2 slots are occupied",
                    engine.startVoice(channel = 3, soundId = id3, oggFile = ogg3, loop = true, initialSpatial = DEFAULT_SPATIAL),
                )

                assertTrue("Expected render thread to enter write()", firstTrackWriteStarted.await(3, TimeUnit.SECONDS))
                allowWriteFailure.countDown()

                assertTrue("Expected failing track to be released", firstTrackReleased.await(3, TimeUnit.SECONDS))
                assertTrue("Expected onVoiceFinished for both orphaned voices", finishedLatch.await(3, TimeUnit.SECONDS))
                assertEquals(setOf(1, 2), finishedChannels.toSet())
                assertEquals("Voices must be cleared before onVoiceFinished fires", listOf(0, 0), activeCountDuringCallback.toList())
                assertEquals("Engine must have 0 active voices after write failure", 0, engine.activeVoiceCount)

                // Verify maxVoices slots are recovered and a fresh AudioTrack starts for new voices.
                assertTrue(
                    "Channel 3 must succeed after failed voices are cleared",
                    engine.startVoice(channel = 3, soundId = id3, oggFile = ogg3, loop = true, initialSpatial = DEFAULT_SPATIAL),
                )
                assertTrue(
                    "Channel 4 must fill the second recovered slot",
                    engine.startVoice(channel = 4, soundId = id1, oggFile = ogg1, loop = true, initialSpatial = DEFAULT_SPATIAL),
                )
                assertTrue("Expected recovered render thread to write to healthy track", secondTrackWritten.await(3, TimeUnit.SECONDS))
                assertEquals(2, trackCalls.get())
                assertEquals(2, engine.activeVoiceCount)
            } finally {
                allowWriteFailure.countDown()
                engine.release()
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AndroidSpatialAudioEngine drains voices notifies onVoiceFinished and recovers maxVoices slots when write throws`() {
        val tempDir = Files.createTempDirectory("spatial-write-throw-test").toFile()
        val allowWriteThrow = CountDownLatch(1)
        val firstTrackWriteStarted = CountDownLatch(1)
        val firstTrackReleased = CountDownLatch(1)
        val secondTrackWritten = CountDownLatch(1)
        try {
            val clip = ShortArray(4_800) { 1_000 }
            val trackCalls = AtomicInteger(0)
            val throwingTrack = object : SpatialAudioTrackHandle {
                override fun play() = Unit

                override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int {
                    firstTrackWriteStarted.countDown()
                    val _ = allowWriteThrow.await(5, TimeUnit.SECONDS)
                    error("simulated AudioTrack write exception")
                }

                override fun stopAndRelease() {
                    firstTrackReleased.countDown()
                }
            }
            val healthyTrack = object : SpatialAudioTrackHandle {
                override fun play() = Unit

                override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int {
                    secondTrackWritten.countDown()
                    Thread.yield()
                    return count
                }

                override fun stopAndRelease() = Unit
            }

            val engine = AndroidSpatialAudioEngine(
                maxVoices = 2,
                maxPcmCacheBytes = 64L * 1024L,
                decodeOgg = { clip },
                enableRenderThread = true,
                trackFactory = {
                    if (trackCalls.incrementAndGet() == 1) throwingTrack else healthyTrack
                },
            )
            val finishedChannels = CopyOnWriteArrayList<Int>()
            val finishedLatch = CountDownLatch(2)
            engine.setOnVoiceFinished { ch ->
                finishedChannels += ch
                finishedLatch.countDown()
            }

            try {
                val id1 = UUID.randomUUID()
                val id2 = UUID.randomUUID()
                val ogg1 = File(tempDir, "$id1.ogg").apply { writeBytes(byteArrayOf(1)) }
                val ogg2 = File(tempDir, "$id2.ogg").apply { writeBytes(byteArrayOf(2)) }

                assertTrue(engine.startVoice(channel = 10, soundId = id1, oggFile = ogg1, loop = true, initialSpatial = DEFAULT_SPATIAL))
                assertTrue(engine.startVoice(channel = 11, soundId = id2, oggFile = ogg2, loop = true, initialSpatial = DEFAULT_SPATIAL))

                assertTrue("Expected render thread to enter write()", firstTrackWriteStarted.await(3, TimeUnit.SECONDS))
                allowWriteThrow.countDown()

                assertTrue("Expected throwing track to be released", firstTrackReleased.await(3, TimeUnit.SECONDS))
                assertTrue("Expected onVoiceFinished for both voices after write exception", finishedLatch.await(3, TimeUnit.SECONDS))
                assertEquals(setOf(10, 11), finishedChannels.toSet())
                assertEquals(0, engine.activeVoiceCount)

                assertTrue(engine.startVoice(channel = 12, soundId = id1, oggFile = ogg1, loop = true, initialSpatial = DEFAULT_SPATIAL))
                assertTrue("Expected healthy replacement track to write", secondTrackWritten.await(3, TimeUnit.SECONDS))
                assertEquals(2, trackCalls.get())
            } finally {
                allowWriteThrow.countDown()
                engine.release()
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
