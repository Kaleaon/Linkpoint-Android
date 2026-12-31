package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesEglStatus
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesLocalProbeCrossFade
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPendingTextureIndex
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesWaterRippleField
import app.linkpoint.viewer.world.gles.GlesWaterRippleGlOps
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.clearRetainedDrawCacheAndScratch
import app.linkpoint.viewer.world.gles.releaseOffscreenPostTargets
import app.linkpoint.viewer.world.gles.runGlesMemoryTrim
import app.linkpoint.viewer.world.gles.runGlesRegionChangeCacheEviction
import app.linkpoint.viewer.world.gles.runGlesStoppedTrimDrain
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.RegionObjectKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Pure-JVM behavioral unit tests covering the GLES `onLowMemory` / stopped-trim reclamation path:
 * - Synchronous `glFinish()` completion after stopped offscreen trim drain
 * - Context-loss and uninitialized-GL handling in stopped trim drain
 * - Full aggressive trim reclamation (textures, geometry caches, particle/weather/terrain staging,
 *   geometry scratch buffers, and bloom/shadow targets)
 * - Direct native staging buffer release in [GlesEnvironmentPasses], [GlesGeometryBuilder], and
 *   standalone [GlesTextureCache]
 */
class GlesLowMemoryTrimReclamationTest {

    @Test
    fun stoppedTrimDrainExecutesDrainThenSynchronousGlFinishOnOkStatus() {
        val events = mutableListOf<String>()
        runGlesStoppedTrimDrain(
            destroyed = false,
            isPending = true,
            glInitialized = true,
            consumePendingTier = { events += "consume" },
            makeCurrentOffscreenStatus = {
                events += "makeCurrentOffscreen"
                GlesEglStatus.OK
            },
            drainTrim = { events += "drainTrim" },
            finishGl = { events += "glFinish" },
            onContextLost = { events += "contextLost" },
        )
        assertEquals(
            listOf("makeCurrentOffscreen", "drainTrim", "glFinish"),
            events,
        )
    }

    @Test
    fun stoppedTrimDrainHandlesContextLostUninitializedDestroyedAndNotReady() {
        val contextLostEvents = mutableListOf<String>()
        runGlesStoppedTrimDrain(
            destroyed = false,
            isPending = true,
            glInitialized = true,
            consumePendingTier = { contextLostEvents += "consume" },
            makeCurrentOffscreenStatus = { GlesEglStatus.CONTEXT_LOST },
            drainTrim = { contextLostEvents += "drainTrim" },
            finishGl = { contextLostEvents += "glFinish" },
            onContextLost = { contextLostEvents += "contextLost" },
        )
        assertEquals(listOf("consume", "contextLost"), contextLostEvents)

        val uninitEvents = mutableListOf<String>()
        runGlesStoppedTrimDrain(
            destroyed = false,
            isPending = true,
            glInitialized = false,
            consumePendingTier = { uninitEvents += "consume" },
            makeCurrentOffscreenStatus = {
                uninitEvents += "makeCurrentOffscreen"
                GlesEglStatus.OK
            },
            drainTrim = { uninitEvents += "drainTrim" },
            finishGl = { uninitEvents += "glFinish" },
            onContextLost = { uninitEvents += "contextLost" },
        )
        assertEquals(listOf("consume"), uninitEvents)

        val notReadyEvents = mutableListOf<String>()
        runGlesStoppedTrimDrain(
            destroyed = false,
            isPending = true,
            glInitialized = true,
            consumePendingTier = { notReadyEvents += "consume" },
            makeCurrentOffscreenStatus = { GlesEglStatus.NOT_READY },
            drainTrim = { notReadyEvents += "drainTrim" },
            finishGl = { notReadyEvents += "glFinish" },
            onContextLost = { notReadyEvents += "contextLost" },
        )
        assertTrue("NOT_READY must leave trim pending without calling glFinish", notReadyEvents.isEmpty())

        val destroyedEvents = mutableListOf<String>()
        runGlesStoppedTrimDrain(
            destroyed = true,
            isPending = true,
            glInitialized = true,
            consumePendingTier = { destroyedEvents += "consume" },
            makeCurrentOffscreenStatus = {
                destroyedEvents += "makeCurrentOffscreen"
                GlesEglStatus.OK
            },
            drainTrim = { destroyedEvents += "drainTrim" },
            finishGl = { destroyedEvents += "glFinish" },
            onContextLost = { destroyedEvents += "contextLost" },
        )
        assertTrue("Destroyed renderer must ignore stopped trim drain", destroyedEvents.isEmpty())
    }

    @Test
    fun aggressiveStoppedMemoryTrimReclaimsAllGlesCachesStagingAndOffscreenTargets() {
        val events = mutableListOf<String>()
        var observedTier: MemoryTrimTier? = null
        var observedProtectActiveFrame: Boolean? = null
        var observedAggressiveGeometry: Boolean? = null

        runGlesMemoryTrim(
            tier = MemoryTrimTier.AGGRESSIVE,
            protectActiveFrame = false,
            trimTextures = { tier, protect ->
                observedTier = tier
                observedProtectActiveFrame = protect
                events += "trimTextures"
            },
            trimAndSweepGeometry = { aggressive ->
                observedAggressiveGeometry = aggressive
                events += "trimAndSweepGeometry"
            },
            releaseParticleBuffers = { events += "releaseParticleBuffers" },
            releaseWeatherBuffers = { events += "releaseWeatherBuffers" },
            releaseTerrainStagingBuffers = { events += "releaseTerrainStagingBuffers" },
            releaseGeometryScratchBuffers = { events += "releaseGeometryScratchBuffers" },
            clearSculptFaceCache = { events += "clearSculptFaceCache" },
            releasePostTargets = { events += "releasePostTargets" },
            releaseShadowTargets = { events += "releaseShadowTargets" },
            trimSkyIbl = { aggressive -> events += "trimSkyIbl:$aggressive" },
            refreshGpuMemoryStats = { events += "refreshGpuMemoryStats" },
        )

        assertEquals(MemoryTrimTier.AGGRESSIVE, observedTier)
        assertEquals(false, observedProtectActiveFrame)
        assertEquals(true, observedAggressiveGeometry)
        assertEquals(
            listOf(
                "trimTextures",
                "trimAndSweepGeometry",
                "releaseParticleBuffers",
                "releaseWeatherBuffers",
                "releaseTerrainStagingBuffers",
                "releaseGeometryScratchBuffers",
                "trimSkyIbl:true",
                "clearSculptFaceCache",
                "releasePostTargets",
                "releaseShadowTargets",
                "refreshGpuMemoryStats",
            ),
            events,
        )
    }

    @Test
    fun normalForegroundMemoryTrimReclaimsStagingBuffersWithoutDroppingOffscreenTargets() {
        val events = mutableListOf<String>()
        var observedProtectActiveFrame: Boolean? = null
        var observedAggressiveGeometry: Boolean? = null

        runGlesMemoryTrim(
            tier = MemoryTrimTier.NORMAL,
            protectActiveFrame = true,
            trimTextures = { _, protect ->
                observedProtectActiveFrame = protect
                events += "trimTextures"
            },
            trimAndSweepGeometry = { aggressive ->
                observedAggressiveGeometry = aggressive
                events += "trimAndSweepGeometry"
            },
            releaseParticleBuffers = { events += "releaseParticleBuffers" },
            releaseWeatherBuffers = { events += "releaseWeatherBuffers" },
            releaseTerrainStagingBuffers = { events += "releaseTerrainStagingBuffers" },
            releaseGeometryScratchBuffers = { events += "releaseGeometryScratchBuffers" },
            clearSculptFaceCache = { events += "clearSculptFaceCache" },
            releasePostTargets = { events += "releasePostTargets" },
            releaseShadowTargets = { events += "releaseShadowTargets" },
            trimSkyIbl = { aggressive -> events += "trimSkyIbl:$aggressive" },
            refreshGpuMemoryStats = { events += "refreshGpuMemoryStats" },
        )

        assertEquals(true, observedProtectActiveFrame)
        assertEquals(false, observedAggressiveGeometry)
        assertTrue("Expected terrain staging release on NORMAL trim", "releaseTerrainStagingBuffers" in events)
        assertTrue("Expected geometry scratch release on NORMAL trim", "releaseGeometryScratchBuffers" in events)
        assertTrue("Expected non-aggressive sky IBL trim on NORMAL trim", "trimSkyIbl:false" in events)
        assertTrue("Expected GPU memory stats refresh on NORMAL trim", "refreshGpuMemoryStats" in events)
        assertFalse("NORMAL trim should keep offscreen post targets", "releasePostTargets" in events)
        assertFalse("NORMAL trim should keep shadow targets", "releaseShadowTargets" in events)
        assertFalse("NORMAL trim should keep sculpt face cache", "clearSculptFaceCache" in events)
    }

    @Test
    fun recordGpuMemoryUpdatesTrackedVramAfterTrimWithoutMutatingFrameSamples() {
        val telemetry = FramePacingTelemetry()
        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 2_000_000L,
            drawCalls = 42,
            triangleCount = 12_000,
            textureBytes = 4L * 1024L * 1024L,
            geometryBytes = 2L * 1024L * 1024L,
            shadowBufferBytes = 16L * 1024L * 1024L,
        )
        val before = telemetry.snapshot(nowNanos = 100_000_000L)
        assertEquals(1, before.sampleCount)
        assertEquals(22, before.trackedGpuMemoryMb)
        assertEquals(4, before.textureMemoryMb)
        assertEquals(2, before.geometryMemoryMb)
        assertEquals(16, before.shadowBufferMemoryMb)

        // Simulate stopped aggressive trim evicting textures, geometry, and shadow/post targets.
        telemetry.recordGpuMemory(
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
        )
        val after = telemetry.snapshot(nowNanos = 200_000_000L)
        assertEquals(1, after.sampleCount)
        assertEquals(0, after.trackedGpuMemoryMb)
        assertEquals(0, after.textureMemoryMb)
        assertEquals(0, after.geometryMemoryMb)
        assertEquals(0, after.shadowBufferMemoryMb)
    }

    @Test
    fun releaseTerrainStagingAndGeometryScratchBuffersAreIdempotentAndClearRetainedBytes() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = object : Http {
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
                },
                scope = scope,
                capability = { null },
            )
            val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null)
            val envPasses = GlesEnvironmentPasses(textures = cache, isEs3 = true)

            envPasses.releaseTerrainStagingBuffers()
            assertEquals(0L, envPasses.terrainStagingPoolPooledBytes)

            GlesGeometryBuilder.releaseScratchBuffers()
            assertEquals(0L, GlesGeometryBuilder.scratchPoolPooledBytes)

            Geometry.releaseScratchBuffers()
            assertEquals(0L, Geometry.scratchPoolPooledBytes)

            cache.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertEquals(0L, cache.localUploadPoolPooledBytes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun regionChangeCacheEvictionReleasesParticleWeatherTerrainAndGeometryScratchBuffers() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = object : Http {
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
                },
                scope = scope,
                capability = { null },
            )
            val cache = GlesTextureCache(fetcher = fetcher, isEs3 = false, sharedPool = null)
            val envPasses = GlesEnvironmentPasses(textures = cache, isEs3 = false)
            envPasses.seedTerrainStagingBuffersForTest(compUploadBytes = 2048, uploadPoolSlabBytes = 8 * 1024)
            GlesGeometryBuilder.seedScratchPoolForTest(16 * 1024)
            assertTrue(envPasses.terrainStagingPoolPooledBytes >= 10_240L)
            assertTrue(GlesGeometryBuilder.scratchPoolPooledBytes >= 16L * 1024L)

            val events = mutableListOf<String>()
            envPasses.resetTerrainForRegionChange()
            runGlesRegionChangeCacheEviction(
                trimAndSweepGeometry = { events += "trimAndSweepGeometry" },
                clearSculptFaceCache = { events += "clearSculptFaceCache" },
                evictInactiveTextures = { events += "evictInactiveTextures" },
                releaseParticleBuffers = {
                    events += "releaseParticleBuffers"
                    envPasses.releaseParticleBuffers()
                },
                releaseWeatherBuffers = {
                    events += "releaseWeatherBuffers"
                    envPasses.releaseWeatherBuffers()
                },
                releaseGeometryScratchBuffers = {
                    events += "releaseGeometryScratchBuffers"
                    GlesGeometryBuilder.releaseScratchBuffers()
                },
            )

            assertEquals(
                listOf(
                    "trimAndSweepGeometry",
                    "clearSculptFaceCache",
                    "evictInactiveTextures",
                    "releaseParticleBuffers",
                    "releaseWeatherBuffers",
                    "releaseGeometryScratchBuffers",
                ),
                events,
            )
            assertEquals(
                "Region-change eviction must release terrain staging buffers",
                0L,
                envPasses.terrainStagingPoolPooledBytes,
            )
            assertEquals(
                "Region-change eviction must release GlesGeometryBuilder scratch slabs",
                0L,
                GlesGeometryBuilder.scratchPoolPooledBytes,
            )
        } finally {
            GlesGeometryBuilder.releaseScratchBuffers()
            scope.cancel()
        }
    }

    @Test
    fun memoryTrimAndRegionChangeEvictionClearSplitSpecularCache() {
        val trimEvents = mutableListOf<String>()
        runGlesMemoryTrim(
            tier = MemoryTrimTier.MODERATE,
            protectActiveFrame = true,
            trimTextures = { _, _ -> trimEvents += "trimTextures" },
            clearSplitSpecularCache = { trimEvents += "clearSplitSpecularCache" },
            trimAndSweepGeometry = { trimEvents += "trimAndSweepGeometry" },
            releaseParticleBuffers = { trimEvents += "releaseParticleBuffers" },
            releaseWeatherBuffers = { trimEvents += "releaseWeatherBuffers" },
            releaseTerrainStagingBuffers = { trimEvents += "releaseTerrainStagingBuffers" },
            releaseGeometryScratchBuffers = { trimEvents += "releaseGeometryScratchBuffers" },
            clearSculptFaceCache = { trimEvents += "clearSculptFaceCache" },
            releasePostTargets = { trimEvents += "releasePostTargets" },
            releaseShadowTargets = { trimEvents += "releaseShadowTargets" },
        )
        assertTrue("Memory trim must invoke clearSplitSpecularCache", "clearSplitSpecularCache" in trimEvents)
        assertTrue(
            "clearSplitSpecularCache must run immediately after trimTextures",
            trimEvents.indexOf("trimTextures") + 1 == trimEvents.indexOf("clearSplitSpecularCache"),
        )

        val regionEvents = mutableListOf<String>()
        runGlesRegionChangeCacheEviction(
            trimAndSweepGeometry = { regionEvents += "trimAndSweepGeometry" },
            clearSculptFaceCache = { regionEvents += "clearSculptFaceCache" },
            evictInactiveTextures = { regionEvents += "evictInactiveTextures" },
            clearSplitSpecularCache = { regionEvents += "clearSplitSpecularCache" },
            releaseParticleBuffers = { regionEvents += "releaseParticleBuffers" },
            releaseWeatherBuffers = { regionEvents += "releaseWeatherBuffers" },
            releaseGeometryScratchBuffers = { regionEvents += "releaseGeometryScratchBuffers" },
        )
        assertTrue("Region-change eviction must invoke clearSplitSpecularCache", "clearSplitSpecularCache" in regionEvents)
        assertTrue(
            "clearSplitSpecularCache must run immediately after evictInactiveTextures",
            regionEvents.indexOf("evictInactiveTextures") + 1 == regionEvents.indexOf("clearSplitSpecularCache"),
        )
    }

    @Test(timeout = 15_000L)
    fun releaseOffscreenPostTargetsDestroysWaterRippleFieldAndClearsAllocatedState() {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as Unsafe

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fetcher = TextureFetcher(
            http = object : Http {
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
            },
            scope = scope,
            capability = { null },
        )
        val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null)
        try {
            val deletedIds = mutableListOf<Int>()
            val fakeGlOps = object : GlesWaterRippleGlOps {
                private var nextId = 77
                override fun createTexture(dim: Int, initialRgba: ByteBuffer): Int = nextId++
                override fun uploadSubImage(textureId: Int, dim: Int, rgba: ByteBuffer) = Unit
                override fun deleteTexture(textureId: Int) {
                    deletedIds += textureId
                }
            }
            val rippleField = GlesWaterRippleField(fakeGlOps)
            val _ = rippleField.update(128f, 128f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
            assertEquals(32L * 32L * 4L, rippleField.allocatedBytes)

            val envPasses = GlesEnvironmentPasses(textures = cache, isEs3 = true)
            val baselineBytes = envPasses.estimatedGpuTextureBytes
            val waterRippleFieldProp = GlesEnvironmentPasses::class.java.getDeclaredField("waterRippleField")
            waterRippleFieldProp.isAccessible = true
            waterRippleFieldProp.set(envPasses, rippleField)

            val renderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
            val envPassesField = GlesWorldRenderer::class.java.getDeclaredField("envPasses")
            envPassesField.isAccessible = true
            envPassesField.set(renderer, envPasses)
            val crossFadeField = GlesWorldRenderer::class.java.getDeclaredField("localProbeCrossFade")
            crossFadeField.isAccessible = true
            crossFadeField.set(renderer, GlesLocalProbeCrossFade())

            assertTrue(envPasses.hasAllocatedWaterRippleField)
            assertTrue(renderer.hasAllocatedOffscreenPostTargets())
            assertEquals(baselineBytes + 32L * 32L * 4L, envPasses.estimatedGpuTextureBytes)

            renderer.releaseOffscreenPostTargets()

            assertFalse(envPasses.hasAllocatedWaterRippleField)
            assertFalse(renderer.hasAllocatedOffscreenPostTargets())
            assertEquals(baselineBytes, envPasses.estimatedGpuTextureBytes)
            assertEquals(listOf(77), deletedIds)
        } finally {
            cache.destroy()
            scope.cancel()
        }
    }

    @Test
    fun memoryTrimClearsRetainedDrawCacheBeforeTextureEvictionOnAggressiveOrStoppedTrims() {
        fun recordTrimEvents(
            tier: MemoryTrimTier,
            protectActiveFrame: Boolean,
        ): List<String> {
            val events = mutableListOf<String>()
            runGlesMemoryTrim(
                tier = tier,
                protectActiveFrame = protectActiveFrame,
                evictNeighbors = { events += "evictNeighbors" },
                clearRetainedDrawCache = { events += "clearRetainedDrawCache" },
                trimTextures = { _, _ -> events += "trimTextures" },
                clearSplitSpecularCache = { events += "clearSplitSpecularCache" },
                trimAndSweepGeometry = { events += "trimAndSweepGeometry" },
                releaseParticleBuffers = { events += "releaseParticleBuffers" },
                releaseWeatherBuffers = { events += "releaseWeatherBuffers" },
                releaseTerrainStagingBuffers = { events += "releaseTerrainStagingBuffers" },
                releaseGeometryScratchBuffers = { events += "releaseGeometryScratchBuffers" },
                clearSculptFaceCache = { events += "clearSculptFaceCache" },
                releasePostTargets = { events += "releasePostTargets" },
                releaseShadowTargets = { events += "releaseShadowTargets" },
            )
            return events
        }

        // Aggressive trims (both foreground and stopped) and non-protected stopped trims must clear before trimTextures.
        val clearCases = listOf(
            MemoryTrimTier.AGGRESSIVE to false,
            MemoryTrimTier.AGGRESSIVE to true,
            MemoryTrimTier.NORMAL to false,
            MemoryTrimTier.MODERATE to false,
        )
        for ((tier, protect) in clearCases) {
            val events = recordTrimEvents(tier, protect)
            val clearIndex = events.indexOf("clearRetainedDrawCache")
            val trimIndex = events.indexOf("trimTextures")
            assertTrue(
                "Expected clearRetainedDrawCache for tier=$tier protect=$protect",
                clearIndex >= 0,
            )
            assertTrue(
                "Expected clearRetainedDrawCache before trimTextures for tier=$tier protect=$protect",
                clearIndex < trimIndex,
            )
        }

        // Foreground MODERATE and NORMAL trims must keep the retained draw cache warm.
        val preserveCases = listOf(
            MemoryTrimTier.MODERATE to true,
            MemoryTrimTier.NORMAL to true,
        )
        for ((tier, protect) in preserveCases) {
            val events = recordTrimEvents(tier, protect)
            assertFalse(
                "Foreground tier=$tier trim with protectActiveFrame=true must not clear retained draw cache",
                "clearRetainedDrawCache" in events,
            )
        }
    }

    @Test
    fun regionChangeCacheEvictionClearsRetainedDrawCacheBeforeTextureEvictionAndSplitSpecularClear() {
        val events = mutableListOf<String>()
        runGlesRegionChangeCacheEviction(
            clearRetainedDrawCache = { events += "clearRetainedDrawCache" },
            trimAndSweepGeometry = { events += "trimAndSweepGeometry" },
            clearSculptFaceCache = { events += "clearSculptFaceCache" },
            evictInactiveTextures = { events += "evictInactiveTextures" },
            clearSplitSpecularCache = { events += "clearSplitSpecularCache" },
            releaseParticleBuffers = { events += "releaseParticleBuffers" },
            releaseWeatherBuffers = { events += "releaseWeatherBuffers" },
            releaseGeometryScratchBuffers = { events += "releaseGeometryScratchBuffers" },
        )

        val clearIndex = events.indexOf("clearRetainedDrawCache")
        val evictIndex = events.indexOf("evictInactiveTextures")
        val splitSpecIndex = events.indexOf("clearSplitSpecularCache")
        assertTrue("Region-change eviction must invoke clearRetainedDrawCache", clearIndex >= 0)
        assertTrue(
            "clearRetainedDrawCache must run before evictInactiveTextures",
            clearIndex < evictIndex,
        )
        assertTrue(
            "clearRetainedDrawCache must run before clearSplitSpecularCache",
            clearIndex < splitSpecIndex,
        )
    }

    @Test
    fun clearRetainedDrawCacheAndScratchClearsIdleStateAndRespectsActiveBuildGuards() {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as Unsafe

        val renderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
        val drawCache = RetainedGlesDrawCache<GlesMeshBuffer>()
        val pendingIndex = GlesPendingTextureIndex()
        val scratchDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
        val scratchObjectDrawItems = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
        val scratchAffectedObjectIds = HashSet<RegionObjectKey>()

        fun setField(name: String, value: Any?) {
            val field = GlesWorldRenderer::class.java.getDeclaredField(name)
            field.isAccessible = true
            field.set(renderer, value)
        }

        setField("retainedDrawCache", drawCache)
        setField("pendingTextureIndex", pendingIndex)
        setField("scratchDrawItems", scratchDrawItems)
        setField("scratchObjectDrawItems", scratchObjectDrawItems)
        setField("scratchAffectedObjectIds", scratchAffectedObjectIds)

        val dummyMesh = unsafe.allocateInstance(GlesMeshBuffer::class.java) as GlesMeshBuffer
        val texUuid = UUID.randomUUID()
        val objKey = RegionObjectKey(0L, 42L)
        val item = GlesDrawItem(
            localId = 42L,
            mesh = dummyMesh,
            modelMatrix = FloatArray(16),
            textureGlId = 99,
            diffuseTextureId = texUuid,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
        )

        fun populateAll() {
            val _ = drawCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(item)
            }
            pendingIndex.record(texUuid, objKey)
            scratchDrawItems.clear()
            scratchDrawItems += item
            scratchObjectDrawItems.clear()
            scratchObjectDrawItems += item
            scratchAffectedObjectIds.clear()
            val _ = scratchAffectedObjectIds.add(objKey)
        }

        // Guard 1: while isBuildingDrawItems is true, scratch lists must not be cleared.
        populateAll()
        renderer.isBuildingDrawItems = true
        renderer.isRebuildingObjectDrawItems = false
        renderer.clearRetainedDrawCacheAndScratch()
        assertFalse(drawCache.isTextureReferenced(99))
        assertFalse(pendingIndex.isNotEmpty)
        assertEquals(1, scratchDrawItems.size)
        assertEquals(1, scratchObjectDrawItems.size)

        // Guard 2: while isRebuildingObjectDrawItems is true, scratch lists must not be cleared.
        populateAll()
        renderer.isBuildingDrawItems = false
        renderer.isRebuildingObjectDrawItems = true
        renderer.clearRetainedDrawCacheAndScratch()
        assertFalse(drawCache.isTextureReferenced(99))
        assertFalse(pendingIndex.isNotEmpty)
        assertEquals(1, scratchDrawItems.size)
        assertEquals(1, scratchObjectDrawItems.size)

        // Idle: all retained and scratch state must be cleared.
        populateAll()
        renderer.isBuildingDrawItems = false
        renderer.isRebuildingObjectDrawItems = false
        renderer.clearRetainedDrawCacheAndScratch()
        assertFalse(drawCache.isTextureReferenced(99))
        assertFalse(drawCache.isTextureUuidReferenced(texUuid))
        assertFalse(pendingIndex.isNotEmpty)
        assertTrue(scratchDrawItems.isEmpty())
        assertTrue(scratchObjectDrawItems.isEmpty())
        assertTrue(scratchAffectedObjectIds.isEmpty())
    }
}
