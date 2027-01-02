package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.Quatd
import app.linkpoint.core.worlds.Vec3d
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI

class PlanetRendererOptimizationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath), File("../app", relPath), File("world", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `writeAvatarTransform produces identity rotation and translation and clears stale entries`() {
        val m = FloatArray(16) { 99f }
        writeAvatarTransform(Vec3d(10.5, -2.25, 64.0), Quatd.IDENTITY, m)

        val expected = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            10.5f, -2.25f, 64.0f, 1f,
        )
        for (i in 0 until 16) {
            assertEquals("element $i", expected[i], m[i], 1e-6f)
        }
    }

    @Test
    fun `writeAvatarTransform matches column-major rotation for 90-degree yaw`() {
        val q = Quatd.fromAxisAngle(Vec3d.Y, PI / 2.0)
        val m = FloatArray(16)
        writeAvatarTransform(Vec3d(1.0, 2.0, 3.0), q, m)

        // +90 deg around +Y maps +X -> -Z, +Y -> +Y, +Z -> +X (column-major).
        assertEquals(0f, m[0], 1e-5f)
        assertEquals(0f, m[1], 1e-5f)
        assertEquals(-1f, m[2], 1e-5f)
        assertEquals(0f, m[3], 1e-5f)

        assertEquals(0f, m[4], 1e-5f)
        assertEquals(1f, m[5], 1e-5f)
        assertEquals(0f, m[6], 1e-5f)
        assertEquals(0f, m[7], 1e-5f)

        assertEquals(1f, m[8], 1e-5f)
        assertEquals(0f, m[9], 1e-5f)
        assertEquals(0f, m[10], 1e-5f)
        assertEquals(0f, m[11], 1e-5f)

        assertEquals(1f, m[12], 1e-5f)
        assertEquals(2f, m[13], 1e-5f)
        assertEquals(3f, m[14], 1e-5f)
        assertEquals(1f, m[15], 1e-5f)
    }

    @Test
    fun `PlanetMeshLoader generates off-thread and uploads on uploadDispatcher`() = runBlocking {
        val computeThreadName = AtomicReference<String?>()
        val uploadThreadName = AtomicReference<String?>()
        val computeExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "planet-compute-test") }
        val uploadExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "planet-upload-test") }
        val computeDispatcher = computeExecutor.asCoroutineDispatcher()
        val uploadDispatcher = uploadExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + computeDispatcher)

        try {
            val baseSession = LocalWorldSession(PlanetParams(seed = 42L), "Tester")
            val instrumentedSession = object : app.linkpoint.core.worlds.WorldSession by baseSession {
                override fun heightAt(direction: Vec3d): Double {
                    computeThreadName.compareAndSet(null, Thread.currentThread().name)
                    return baseSession.heightAt(direction)
                }
            }
            val uploaded = CompletableDeferred<GeneratedPlanetMeshes>()

            val job = PlanetMeshLoader.launchLoad(
                scope = scope,
                session = instrumentedSession,
                computeDispatcher = computeDispatcher,
                uploadDispatcher = uploadDispatcher,
                isDestroyed = { false },
                onReady = { meshes ->
                    uploadThreadName.set(Thread.currentThread().name)
                    val _ = uploaded.complete(meshes)
                },
            )

            val meshes = uploaded.await()
            job.join()

            assertTrue(
                "Expected compute thread prefix, got ${computeThreadName.get()}",
                computeThreadName.get()?.startsWith("planet-compute-test") == true,
            )
            assertTrue(
                "Expected upload thread prefix, got ${uploadThreadName.get()}",
                uploadThreadName.get()?.startsWith("planet-upload-test") == true,
            )
            assertEquals(
                6 * (PlanetMeshLoader.TERRAIN_RESOLUTION + 1) * (PlanetMeshLoader.TERRAIN_RESOLUTION + 1),
                meshes.terrain.vertexCount,
            )
            assertEquals(
                6 * (PlanetMeshLoader.SEA_RESOLUTION + 1) * (PlanetMeshLoader.SEA_RESOLUTION + 1),
                meshes.sea.vertexCount,
            )
        } finally {
            scope.cancel()
            computeDispatcher.close()
            uploadDispatcher.close()
            computeExecutor.shutdownNow()
            uploadExecutor.shutdownNow()
        }
    }

    @Test
    fun `PlanetMeshLoader skips upload when renderer is destroyed before completion`() = runBlocking {
        val destroyed = AtomicBoolean(false)
        val uploaded = AtomicBoolean(false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        try {
            val baseSession = LocalWorldSession(PlanetParams(seed = 7L), "Tester")
            val session = object : app.linkpoint.core.worlds.WorldSession by baseSession {
                override fun heightAt(direction: Vec3d): Double {
                    destroyed.set(true)
                    return baseSession.heightAt(direction)
                }
            }

            val job = PlanetMeshLoader.launchLoad(
                scope = scope,
                session = session,
                computeDispatcher = Dispatchers.Default,
                uploadDispatcher = Dispatchers.Default,
                isDestroyed = { destroyed.get() },
                onReady = { uploaded.set(true) },
            )
            job.join()

            assertFalse("onReady must not run after renderer is destroyed", uploaded.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `PlanetRenderer pre-allocates avatarTransform and avoids per-frame allocations in doFrame`() {
        val source = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/PlanetRenderer.kt")
        assertTrue(
            "PlanetRenderer must pre-allocate avatarTransform = FloatArray(16)",
            source.contains("private val avatarTransform = FloatArray(16)"),
        )
        assertTrue(
            "PlanetRenderer must offload mesh generation to Dispatchers.Default",
            source.contains("Dispatchers.Default"),
        )

        val doFrameStart = source.indexOf("override fun doFrame(")
        val destroyStart = source.indexOf("fun destroy()", startIndex = doFrameStart)
        assertTrue(doFrameStart > 0 && destroyStart > doFrameStart)
        val doFrameBody = source.substring(doFrameStart, destroyStart)

        assertFalse("doFrame must not allocate FloatArray(16)", doFrameBody.contains("FloatArray(16)"))
        assertFalse("doFrame must not allocate listOf(...)", doFrameBody.contains("listOf("))
        assertFalse("doFrame must not allocate DynamicResolutionOptions", doFrameBody.contains("DynamicResolutionOptions("))
        assertTrue(
            "doFrame must gate rendering via WorldRenderOptimization.shouldRenderFrame",
            doFrameBody.contains("WorldRenderOptimization.shouldRenderFrame("),
        )
        assertNotNull(doFrameBody)
    }

    @Test
    fun `PlanetRenderer 30 FPS pacing skips intermediate 60Hz vsyncs under CONSTRAINED, Battery Saver, and THROTTLED`() {
        val frameStep60HzNs = 16_666_667L
        val cappedProfiles = listOf(
            PlanetRendererConfig.resolveRenderProfile(DeviceTier.CONSTRAINED),
            PlanetRendererConfig.resolveRenderProfile(DeviceTier.STANDARD, batterySaverEnabled = true),
            PlanetRendererConfig.resolveRenderProfile(DeviceTier.HIGH_END, thermalTier = ThermalHeadroomTier.THROTTLED),
        )

        for (profile in cappedProfiles) {
            assertTrue("Expected capTo30Fps=true for $profile", profile.capTo30Fps)
            var renderedFrames = 0
            var lastRenderedNs = 0L
            for (tick in 0 until 60) {
                val frameTimeNs = 1_000_000_000L + tick * frameStep60HzNs
                if (WorldRenderOptimization.shouldRenderFrame(
                        frameTimeNanos = frameTimeNs,
                        lastRenderedFrameNanos = lastRenderedNs,
                        batterySaverEnabled = profile.capTo30Fps,
                    )
                ) {
                    renderedFrames++
                    lastRenderedNs = frameTimeNs
                }
            }
            assertEquals("60 Hz display capped to 30 FPS must render 30 of 60 vsyncs", 30, renderedFrames)
        }

        val uncappedProfile = PlanetRendererConfig.resolveRenderProfile(DeviceTier.STANDARD)
        assertFalse(uncappedProfile.capTo30Fps)
        var uncappedRendered = 0
        var lastUncappedNs = 0L
        for (tick in 0 until 60) {
            val frameTimeNs = 1_000_000_000L + tick * frameStep60HzNs
            if (WorldRenderOptimization.shouldRenderFrame(
                    frameTimeNanos = frameTimeNs,
                    lastRenderedFrameNanos = lastUncappedNs,
                    batterySaverEnabled = uncappedProfile.capTo30Fps,
                )
            ) {
                uncappedRendered++
                lastUncappedNs = frameTimeNs
            }
        }
        assertEquals("Uncapped STANDARD profile renders all 60 vsyncs", 60, uncappedRendered)
    }

    @Test
    fun `RenderThreadTrimDispatcher drains trim when started or stopped and never runs after destroy`() {
        val pendingTrim = PendingTrimSignal()
        val posted = ArrayDeque<Runnable>()
        var started = true
        var destroyed = false
        val drainedTiers = mutableListOf<MemoryTrimTier>()

        val dispatcher = RenderThreadTrimDispatcher(
            pendingTrim = pendingTrim,
            postToMain = { posted.addLast(it) },
            removeFromMain = { posted.remove(it) },
            isStarted = { started },
            isDestroyed = { destroyed },
            onDrainStopped = {
                pendingTrim.consumeTier()?.let { drainedTiers += it }
            },
        )

        // While started, trim stays pending for doFrame rather than posting a stopped drain.
        dispatcher.requestTrim(MemoryTrimTier.MODERATE)
        assertTrue(pendingTrim.isPending)
        assertTrue("No stopped drain posted while started", posted.isEmpty())
        assertEquals(MemoryTrimTier.MODERATE, pendingTrim.consumeTier())

        // While stopped, trim posts a single coalesced drain runnable to the main thread.
        started = false
        dispatcher.requestTrim(MemoryTrimTier.NORMAL)
        dispatcher.requestTrim(MemoryTrimTier.AGGRESSIVE)
        assertEquals("Coalesced to a single main-thread drain runnable", 1, posted.size)
        posted.removeFirst().run()
        assertEquals(listOf(MemoryTrimTier.AGGRESSIVE), drainedTiers)

        // Pending trim requested just before stop() drains via onStopped().
        started = true
        dispatcher.requestTrim(MemoryTrimTier.NORMAL)
        started = false
        dispatcher.onStopped()
        assertEquals(1, posted.size)
        posted.removeFirst().run()
        assertEquals(listOf(MemoryTrimTier.AGGRESSIVE, MemoryTrimTier.NORMAL), drainedTiers)

        // After cancel() / destroy(), queued or new trim requests must not execute.
        dispatcher.requestTrim(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, posted.size)
        destroyed = true
        dispatcher.cancel()
        assertTrue("cancel() removes queued main-thread drain runnable", posted.isEmpty())
        dispatcher.requestTrim(MemoryTrimTier.AGGRESSIVE)
        assertTrue("No drain scheduled after destroy()", posted.isEmpty())
        assertFalse(pendingTrim.isPending)
    }

    @Test
    fun `PlanetScreen uses lifecycle-scoped coroutine instead of raw Thread sleep for jump impulse`() {
        val source = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PlanetScreen.kt")
        assertFalse("PlanetScreen must not spawn raw Thread { ... }", source.contains("Thread {"))
        assertFalse("PlanetScreen must not call Thread.sleep", source.contains("Thread.sleep"))
        assertTrue(
            "PlanetScreen must scope HoldPad tap impulses to rememberCoroutineScope",
            source.contains("rememberCoroutineScope()") && source.contains("tapPulseJob"),
        )
    }

    @Test
    fun `PlanetRendererConfig resolveQualityPostOptions keeps screenSpaceRefractionEnabled false on all tiers`() {
        for (tier in DeviceTier.entries) {
            val profile = PlanetRendererConfig.resolveQualityPostOptions(
                deviceTier = tier,
                postProcessingSupported = true,
            )
            assertFalse(
                "PlanetRenderer has no refractive materials so screenSpaceRefractionEnabled must be false on $tier",
                profile.screenSpaceRefractionEnabled,
            )
        }
    }

    @Test
    fun `PlanetRendererConfig resolveMsaaCustomResolve enables custom resolve only on unthrottled HIGH_END HDR MSAA views`() {
        assertTrue(
            "Unthrottled HIGH_END HDR MSAA view must enable customResolve",
            PlanetRendererConfig.resolveMsaaCustomResolve(
                msaaSampleCount = 4,
                deviceTier = DeviceTier.HIGH_END,
                postProcessingEnabled = true,
                throttled = false,
            ),
        )
        assertFalse(
            "STANDARD tier must keep customResolve disabled",
            PlanetRendererConfig.resolveMsaaCustomResolve(
                msaaSampleCount = 4,
                deviceTier = DeviceTier.STANDARD,
                postProcessingEnabled = true,
                throttled = false,
            ),
        )
        assertFalse(
            "CONSTRAINED tier must keep customResolve disabled",
            PlanetRendererConfig.resolveMsaaCustomResolve(
                msaaSampleCount = 4,
                deviceTier = DeviceTier.CONSTRAINED,
                postProcessingEnabled = true,
                throttled = false,
            ),
        )
        assertFalse(
            "Throttled HIGH_END view must keep customResolve disabled",
            PlanetRendererConfig.resolveMsaaCustomResolve(
                msaaSampleCount = 4,
                deviceTier = DeviceTier.HIGH_END,
                postProcessingEnabled = true,
                throttled = true,
            ),
        )
        assertFalse(
            "LDR / post-processing-disabled view must keep customResolve disabled",
            PlanetRendererConfig.resolveMsaaCustomResolve(
                msaaSampleCount = 4,
                deviceTier = DeviceTier.HIGH_END,
                postProcessingEnabled = false,
                throttled = false,
            ),
        )
        assertFalse(
            "Non-MSAA view (sampleCount <= 1) must keep customResolve disabled",
            PlanetRendererConfig.resolveMsaaCustomResolve(
                msaaSampleCount = 1,
                deviceTier = DeviceTier.HIGH_END,
                postProcessingEnabled = true,
                throttled = false,
            ),
        )
    }

    @Test
    fun `PlanetMeshReloadCoordinator swaps terrain and sea handles on tier, battery saver, and preset changes while preserving avatar`() {
        data class FakeMeshHandle(
            val kind: String,
            val resolution: Int,
            val ownedMaterialId: String? = null,
        )

        val avatarHandle = FakeMeshHandle(kind = "avatar", resolution = 0)
        val destroyedHandles = mutableListOf<FakeMeshHandle>()
        val coordinator = PlanetMeshReloadCoordinator<FakeMeshHandle>()

        fun applyResolution(resolution: PlanetMeshResolution): Boolean = coordinator.requestReloadIfNeeded(resolution) { gen, res ->
            val replaced = coordinator.replaceHandlesIfCurrent(
                expectedGeneration = gen,
                destroyed = false,
                destroyHandle = { destroyedHandles += it },
                uploadTerrain = { FakeMeshHandle(kind = "terrain", resolution = res.terrain) },
                uploadSea = {
                    FakeMeshHandle(
                        kind = "sea",
                        resolution = res.sea,
                        ownedMaterialId = "sea-mat-${res.sea}",
                    )
                },
            )
            assertTrue("Expected current generation $gen to apply", replaced)
            null
        }

        // Initial load on STANDARD + HIGH resolves 48/32.
        val initialRes = PlanetRendererConfig.resolveMeshResolution(
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH),
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(applyResolution(initialRes))
        assertEquals(FakeMeshHandle("terrain", 48), coordinator.terrainHandle)
        assertEquals(FakeMeshHandle("sea", 32, "sea-mat-32"), coordinator.seaHandle)
        assertTrue(destroyedHandles.isEmpty())

        // Tier downgrade to CONSTRAINED resolves 24/16 and destroys old terrain + sea (including owned sea material).
        val constrainedRes = PlanetRendererConfig.resolveMeshResolution(
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH),
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(applyResolution(constrainedRes))
        assertEquals(FakeMeshHandle("terrain", 24), coordinator.terrainHandle)
        assertEquals(FakeMeshHandle("sea", 16, "sea-mat-16"), coordinator.seaHandle)
        assertEquals(
            listOf(FakeMeshHandle("terrain", 48), FakeMeshHandle("sea", 32, "sea-mat-32")),
            destroyedHandles,
        )
        assertFalse("avatar handle must never be destroyed on mesh swap", avatarHandle in destroyedHandles)

        // Enabling battery saver while already CONSTRAINED keeps 24/16 -> no redundant reload.
        val batteryRes = PlanetRendererConfig.resolveMeshResolution(
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH, batterySaverEnabled = true),
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse("same resolved resolution must not trigger reload", applyResolution(batteryRes))

        // Restoring STANDARD + LOW_MID reloads to 36/24 and destroys previous 24/16 handles.
        val lowMidRes = PlanetRendererConfig.resolveMeshResolution(
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.LOW_MID),
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(applyResolution(lowMidRes))
        assertEquals(FakeMeshHandle("terrain", 36), coordinator.terrainHandle)
        assertEquals(FakeMeshHandle("sea", 24, "sea-mat-24"), coordinator.seaHandle)
        assertEquals(
            listOf(
                FakeMeshHandle("terrain", 48),
                FakeMeshHandle("sea", 32, "sea-mat-32"),
                FakeMeshHandle("terrain", 24),
                FakeMeshHandle("sea", 16, "sea-mat-16"),
            ),
            destroyedHandles,
        )

        // Teardown destroys active terrain and sea handles cleanly, and abandon clears CPU references only.
        coordinator.destroyHandles { destroyedHandles += it }
        assertEquals(null, coordinator.terrainHandle)
        assertEquals(null, coordinator.seaHandle)
        assertEquals(6, destroyedHandles.size)

        coordinator.setInitialHandles(
            resolution = PlanetMeshResolution(48, 32),
            terrain = FakeMeshHandle("terrain", 48),
            sea = FakeMeshHandle("sea", 32, "sea-mat-32"),
        )
        coordinator.abandonHandlesCpuOnly()
        assertEquals(null, coordinator.terrainHandle)
        assertEquals(null, coordinator.seaHandle)
        assertEquals("abandonHandlesCpuOnly must not invoke native destroy", 6, destroyedHandles.size)
    }

    @Test
    fun `PlanetMeshReloadCoordinator cancels and drops stale PlanetMeshLoader loads and destroyed callbacks`() = runBlocking {
        val computeExecutor = Executors.newFixedThreadPool(2) { r -> Thread(r, "planet-reload-compute") }
        val uploadExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "planet-reload-upload") }
        val computeDispatcher = computeExecutor.asCoroutineDispatcher()
        val uploadDispatcher = uploadExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + computeDispatcher)

        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val blockFirst = AtomicBoolean(true)
        val secondUploaded = CompletableDeferred<Unit>()
        val coordinator = PlanetMeshReloadCoordinator<Int>()
        val destroyedFlag = AtomicBoolean(false)
        val uploadedVertexCounts = mutableListOf<Int>()
        val destroyedHandles = mutableListOf<Int>()

        try {
            val baseSession = LocalWorldSession(PlanetParams(seed = 42L), "Tester")
            val session = object : app.linkpoint.core.worlds.WorldSession by baseSession {
                override fun heightAt(direction: Vec3d): Double {
                    if (blockFirst.compareAndSet(true, false)) {
                        firstStarted.countDown()
                        val _ = releaseFirst.await(5, TimeUnit.SECONDS)
                    }
                    return baseSession.heightAt(direction)
                }
            }

            // Launch first load (36/24) and wait until it is in flight.
            val startedFirst = coordinator.requestReloadIfNeeded(PlanetMeshResolution(36, 24)) { gen, res ->
                PlanetMeshLoader.launchLoad(
                    scope = scope,
                    session = session,
                    computeDispatcher = computeDispatcher,
                    uploadDispatcher = uploadDispatcher,
                    terrainResolution = res.terrain,
                    seaResolution = res.sea,
                    isDestroyed = { destroyedFlag.get() || !coordinator.isGenerationCurrent(gen) },
                    onReady = { meshes ->
                        val _ = coordinator.replaceHandlesIfCurrent(
                            expectedGeneration = gen,
                            destroyed = destroyedFlag.get(),
                            destroyHandle = { destroyedHandles += it },
                            uploadTerrain = { meshes.terrain.vertexCount.also { uploadedVertexCounts += it } },
                            uploadSea = { meshes.sea.vertexCount.also { uploadedVertexCounts += it } },
                        )
                    },
                )
            }
            assertTrue(startedFirst)
            assertTrue("first load entered heightAt", firstStarted.await(5, TimeUnit.SECONDS))

            // Supersede with 24/16 load before first completes.
            val startedSecond = coordinator.requestReloadIfNeeded(PlanetMeshResolution(24, 16)) { gen, res ->
                PlanetMeshLoader.launchLoad(
                    scope = scope,
                    session = session,
                    computeDispatcher = computeDispatcher,
                    uploadDispatcher = uploadDispatcher,
                    terrainResolution = res.terrain,
                    seaResolution = res.sea,
                    isDestroyed = { destroyedFlag.get() || !coordinator.isGenerationCurrent(gen) },
                    onReady = { meshes ->
                        val applied = coordinator.replaceHandlesIfCurrent(
                            expectedGeneration = gen,
                            destroyed = destroyedFlag.get(),
                            destroyHandle = { destroyedHandles += it },
                            uploadTerrain = { meshes.terrain.vertexCount.also { uploadedVertexCounts += it } },
                            uploadSea = { meshes.sea.vertexCount.also { uploadedVertexCounts += it } },
                        )
                        if (applied) {
                            val _ = secondUploaded.complete(Unit)
                        }
                    },
                )
            }
            assertTrue(startedSecond)
            secondUploaded.await()

            // Release the stale first load and verify it is completely ignored.
            releaseFirst.countDown()
            val drained = CountDownLatch(1)
            uploadExecutor.execute { drained.countDown() }
            assertTrue(drained.await(5, TimeUnit.SECONDS))

            assertEquals(listOf(6 * 25 * 25, 6 * 17 * 17), uploadedVertexCounts)
            assertEquals(6 * 25 * 25, coordinator.terrainHandle)
            assertEquals(6 * 17 * 17, coordinator.seaHandle)
            assertTrue(destroyedHandles.isEmpty())

            // Late callback after destroyed=true must not swap handles.
            destroyedFlag.set(true)
            coordinator.cancelLoads()
            val appliedAfterDestroy = coordinator.replaceHandlesIfCurrent(
                expectedGeneration = 2L,
                destroyed = true,
                destroyHandle = { destroyedHandles += it },
                uploadTerrain = { 999 },
                uploadSea = { 888 },
            )
            assertFalse(appliedAfterDestroy)
            assertTrue(destroyedHandles.isEmpty())
        } finally {
            releaseFirst.countDown()
            scope.cancel()
            computeDispatcher.close()
            uploadDispatcher.close()
            computeExecutor.shutdownNow()
            uploadExecutor.shutdownNow()
        }
    }

    @Test
    fun `PlanetRenderer propagates spatialUpscalingActive and suppresses FXAA and temporal dithering`() {
        val standardProfile = PlanetRendererConfig.resolveRenderProfile(DeviceTier.STANDARD)
        assertTrue(standardProfile.resolutionProfile.spatialUpscalingActive)
        assertFalse(
            "PlanetRenderProfile must disable temporal dithering when spatial upscaling is active",
            standardProfile.temporalDitheringEnabled,
        )

        val midSettings = PlanetRenderSettings.fromPreset(GraphicsPreset.MID)
        val resProfile = PlanetRendererConfig.resolveDynamicResolutionProfile(
            settings = midSettings,
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(resProfile.spatialUpscalingActive)
        val qualityPost = PlanetRendererConfig.resolveQualityPostOptions(
            settings = midSettings,
            dynamicResolutionActive = resProfile.enabled,
            fsrUpscalingActive = resProfile.spatialUpscalingActive,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse("PlanetRenderer must suppress FXAA when spatial upscaling is active", qualityPost.fxaaEnabled)
        assertEquals("PlanetRenderer must stay single-sample (1x MSAA) when spatial upscaling suppresses FXAA", 1, qualityPost.msaaSampleCount)

        val preThrottlePower = DevicePowerState(thermalHeadroom = 0.80f)
        assertEquals(ThermalHeadroomTier.PRE_THROTTLE, preThrottlePower.thermalTier)
        assertFalse(preThrottlePower.isThermalProtectionActive)
        assertTrue(
            "PlanetRenderer must treat PRE_THROTTLE as thermally throttled to match WorldRenderer",
            PlanetRendererConfig.isThermalThrottlingActive(preThrottlePower),
        )
        val preThrottleRes = PlanetRendererConfig.resolveDynamicResolutionProfile(
            settings = midSettings,
            thermalTier = preThrottlePower.thermalTier,
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(preThrottleRes.spatialUpscalingActive)
        val preThrottlePost = PlanetRendererConfig.resolveQualityPostOptions(
            settings = midSettings,
            thermalThrottling = PlanetRendererConfig.isThermalThrottlingActive(preThrottlePower),
            dynamicResolutionActive = preThrottleRes.enabled,
            fsrUpscalingActive = preThrottleRes.spatialUpscalingActive,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse("PlanetRenderer PRE_THROTTLE must suppress FXAA during spatial upscaling", preThrottlePost.fxaaEnabled)
        assertEquals("PlanetRenderer PRE_THROTTLE must keep single-sample MSAA", 1, preThrottlePost.msaaSampleCount)

        val msaaSettings = midSettings.copy(antiAliasingMode = AntiAliasingMode.MSAA_4X)
        val preThrottleMsaaPost = PlanetRendererConfig.resolveQualityPostOptions(
            settings = msaaSettings,
            thermalThrottling = PlanetRendererConfig.isThermalThrottlingActive(preThrottlePower),
            dynamicResolutionActive = preThrottleRes.enabled,
            fsrUpscalingActive = preThrottleRes.spatialUpscalingActive,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals("PlanetRenderer PRE_THROTTLE must shed explicit MSAA_4X to 1x", 1, preThrottleMsaaPost.msaaSampleCount)

        val source = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/PlanetRenderer.kt")
        assertTrue(
            "PlanetRenderer must propagate resProfile.spatialUpscalingActive",
            source.contains("val spatialUpscalingActive = resProfile.spatialUpscalingActive"),
        )
        assertTrue(
            "PlanetRenderer must use PlanetRendererConfig.isThermalThrottlingActive(powerState)",
            source.contains("val thermalThrottling = PlanetRendererConfig.isThermalThrottlingActive(powerState)"),
        )
        assertFalse(
            "PlanetRenderer must not hardcode fsrUpscalingActive = false in syncViewQuality",
            source.contains("fsrUpscalingActive = false,"),
        )
        assertTrue(
            "PlanetRenderer must apply shared upscalingQuality",
            source.contains("dynResOptions.quality = resProfile.upscalingQuality.toFilamentViewQualityLevel()"),
        )
    }
}
