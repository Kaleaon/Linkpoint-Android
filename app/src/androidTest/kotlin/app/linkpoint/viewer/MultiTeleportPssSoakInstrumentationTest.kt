package app.linkpoint.viewer

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Context
import android.opengl.GLES20
import android.os.Build
import android.os.Debug
import android.util.Log
import android.view.SurfaceHolder
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.CanonicalWorkloadTier
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.image.updateDecodeConcurrency
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.NativeTextureCompressor
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.gles.GlesContextManager
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.runBoundedCloseAction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * On-device multi-teleport PSS soak and memory-trim instrumentation suite.
 *
 * Exercises real `NativeJ2kDecoder` (`liblinkpoint_j2k.so`), `NativeTextureCompressor`
 * (`liblinkpoint_texcomp.so`), Filament [WorldRenderer], and [GlesWorldRenderer] across at least
 * 10 consecutive region teleports against a deterministic multi-region mock grid.
 *
 * Samples `android.os.Debug.MemoryInfo` (`dalvikPss`, `nativePss`, `summary.graphics`, `totalPss`)
 * after each teleport settles, asserts post-warmup PSS remains on a bounded plateau within ceilings
 * derived from [MemoryBudgetProfile], dispatches `TRIM_MEMORY_UI_HIDDEN`, `TRIM_MEMORY_BACKGROUND`,
 * and `onLowMemory` to [LinkpointApp], verifies active cache residency and graphics/native PSS
 * reclamation after `ViewerHost.trimMemory` and renderer `drainPendingTrim`, and emits structured
 * JSON reports for CI archiving.
 */
@RunWith(AndroidJUnit4::class)
class MultiTeleportPssSoakInstrumentationTest {

    @get:Rule
    val grantNotificationPermissionRule: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            GrantPermissionRule.grant()
        }

    @Test
    fun soakTextureWorkloadExceedsStandardGpuBudgetAndUiHiddenEnforcesCacheDropAcrossTiers() {
        val standardBudgetBytes = MemoryBudgetProfile.DEFAULT_VRAM_BUDGET_MB.toLong() * 1024L * 1024L
        val teleportChurnTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val teleportCount = resolveSoakTeleportCount(
            gpuTextureBudgetBytes = standardBudgetBytes,
            tier = teleportChurnTier,
        )
        val visitedRegions = teleportCount + 1
        val cumulativeBytes = visitedRegions.toLong() * canonicalRegionUncompressedTextureBytes(teleportChurnTier)
        assertTrue(
            "Expected cumulative soak texture bytes ($cumulativeBytes) across $visitedRegions canonical " +
                "${teleportChurnTier.id} regions to exceed 256 MiB standard budget ($standardBudgetBytes)",
            cumulativeBytes > standardBudgetBytes,
        )
        for (tier in DeviceTier.entries) {
            assertTrue(
                "Expected TRIM_MEMORY_UI_HIDDEN to enforce cache residency drop on deviceTier=$tier",
                expectsUiHiddenCacheDrop(tier),
            )
        }
    }

    @Test
    fun soakFramingIncludesEveryFixturePrimAndMeshAtPortraitAndSquareAspects() {
        val avatar = Vec3(122f, 122f, 26f)
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val positions = AndroidLoopbackMultiRegionGrid.fixtureObjectPositions(tier)
        assertEquals(tier.totalPrimCount + tier.remoteAvatarCount, positions.size)
        val defaultFrustum = FrustumCuller.fromCamera(CameraRig().resolveMono(avatar), aspect = 0.5f)
        assertTrue(
            "Default avatar-centered view does not frame all ${positions.size} canonical soak objects",
            positions.any { !defaultFrustum.intersectsSphere(it, 2f) },
        )
        val camera = CameraRig()
        frameFixture(camera, positions)
        for (aspect in listOf(0.5f, 1f)) {
            val frustum = FrustumCuller.fromCamera(camera.resolveMono(avatar), aspect = aspect)
            assertTrue(
                "Framed view must include all ${positions.size} canonical fixture prims and meshes at aspect $aspect",
                positions.all { frustum.intersectsSphere(it, 0f) },
            )
        }
    }

    @Test
    fun filamentMultiTeleportPssSoakAndTrimReclamation() {
        runMultiTeleportSoakAndTrim(
            backendName = "filament",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
        )
    }

    @Test
    fun filamentVulkanMultiTeleportPssSoakAndTrimReclamation() {
        requireOrAssumeHardwareVulkan("Filament Vulkan PSS soak")
        runMultiTeleportSoakAndTrim(
            backendName = "filament-vulkan",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.VULKAN,
        )
    }

    @Test
    fun glesMultiTeleportPssSoakAndTrimReclamation() {
        runMultiTeleportSoakAndTrim(backendName = "gles", useGles = true)
    }

    @Test
    fun filamentRegionCrossingPssSoakAndTrimReclamation() {
        runMultiTeleportSoakAndTrim(
            backendName = "filament",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
            useRegionCrossing = true,
        )
    }

    @Test
    fun filamentVulkanRegionCrossingPssSoakAndTrimReclamation() {
        requireOrAssumeHardwareVulkan("Filament Vulkan region-crossing PSS soak")
        runMultiTeleportSoakAndTrim(
            backendName = "filament-vulkan",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.VULKAN,
            useRegionCrossing = true,
        )
    }

    @Test
    fun glesRegionCrossingPssSoakAndTrimReclamation() {
        runMultiTeleportSoakAndTrim(
            backendName = "gles",
            useGles = true,
            useRegionCrossing = true,
        )
    }

    private fun requireOrAssumeHardwareVulkan(suiteLabel: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requireHardwareVulkan = ThermalStabilityInstrumentationTest.isRequireHardwareVulkanEnabled()
        val isSoftwareEmulator = ThermalStabilityInstrumentationTest.isSoftwareEmulatorBuild()
        if (requireHardwareVulkan) {
            assertTrue(
                "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true), " +
                    "but $suiteLabel is running on a software emulator / swiftshader_indirect",
                !isSoftwareEmulator,
            )
        } else {
            assumeTrue(
                "Skipping $suiteLabel on software emulator / swiftshader_indirect",
                !isSoftwareEmulator,
            )
        }
        val capability = RenderBackendProbe.detectDeviceVulkanCapability(context)
        val hardwareVulkanSupported = capability.isVulkan11OrHigher &&
            capability.hardwareLevel >= 0 &&
            !RenderBackendProbe.isVulkanDriverDenylisted(capability)
        val capabilityMessage =
            "Hardware Vulkan 1.1+ unavailable or denylisted " +
                "(vulkan11=${capability.isVulkan11OrHigher}, hwLevel=${capability.hardwareLevel}, " +
                "gpu=${capability.gpuRenderer}, model=${capability.deviceModel})"
        if (requireHardwareVulkan) {
            assertTrue(
                "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true): $capabilityMessage",
                hardwareVulkanSupported,
            )
        } else {
            assumeTrue("Skipping $suiteLabel: $capabilityMessage", hardwareVulkanSupported)
        }
    }

    @Test
    fun simulatedLeakAndBypassedTrimFailEvaluatorsOnDevice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = MemoryBudgetProfile.forAndroidContext(context)
        val ceiling = MemorySoakBudgetCeiling.fromProfile(profile, warmupCycles = 2)

        // Simulated leak: +16 MB retained every teleport across 10+ cycles.
        val leakingSamples = List(12) { idx ->
            val leakedKb = idx * 16_384
            PssMemorySample(
                label = "Leak Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = 100_000 + leakedKb / 2,
                graphicsPssKb = 50_000 + leakedKb / 2,
                totalPssKb = 210_000 + leakedKb,
                gpuTextureBytes = (16L + idx * 8L) * 1024L * 1024L,
                gpuGeometryBytes = (4L + idx * 2L) * 1024L * 1024L,
            )
        }
        val leakEval = MemorySoakEvaluator.evaluatePlateau(leakingSamples, ceiling)
        assertFalse("Simulated GPU/native leak must fail plateau evaluation", leakEval.passed)

        // Native+graphics ceiling breach must fail even when total PSS is flat and below maxTotalPssKb.
        val overNativeGraphicsKb = (ceiling.maxNativeAndGraphicsPssKb + 4_096L).toInt()
        val nativeCeilingSamples = List(8) { idx ->
            PssMemorySample(
                label = "Native Ceiling %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 16_384,
                nativePssKb = overNativeGraphicsKb,
                graphicsPssKb = 0,
                totalPssKb = overNativeGraphicsKb + 16_384,
            )
        }
        val nativeCeilingEval = MemorySoakEvaluator.evaluatePlateau(nativeCeilingSamples, ceiling)
        assertFalse(
            "Native+graphics PSS above ceiling must fail plateau evaluation",
            nativeCeilingEval.passed,
        )

        // Simulated bypassed trim: residency and PSS unchanged.
        val preTrim = leakingSamples.last()
        val bypassedEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "bypassed-onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(label = "post-bypass"),
        )
        assertFalse("Bypassed trim must fail reclamation evaluation", bypassedEval.passed)
    }

    @Test
    fun soakEvaluatorDetectsSimulatedGpuHandleLeakAcrossTeleports() {
        val glContext = GlesContextManager()
        assumeTrue("GLES offscreen EGL context unavailable", glContext.initialize() && glContext.makeCurrentOffscreen())
        val leakedTextureIds = ArrayList<Int>()
        val leakedNativeBuffers = ArrayList<ByteBuffer>()
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val ceiling = MemorySoakBudgetCeiling.fromProfile(
                profile = MemoryBudgetProfile.forAndroidContext(context),
                warmupCycles = WARMUP_CYCLES,
                maxPostWarmupSlopeKbPerCycle = 1_024.0,
                maxPostWarmupMedianGrowthKb = 4_096L,
            )
            val samples = ArrayList<PssMemorySample>()
            val leakChunkBytes = 2 * 1024 * 1024 // 2 MiB direct buffer + GPU texture retained per cycle
            val texSide = 512 // 512x512 RGBA = 1 MiB
            val totalCycles = WARMUP_CYCLES + TELEPORT_COUNT

            for (cycle in 0 until totalCycles) {
                val buf = ByteBuffer.allocateDirect(leakChunkBytes)
                for (i in 0 until leakChunkBytes step 4096) {
                    val _ = buf.put(i, ((cycle + i) and 0xFF).toByte())
                }
                leakedNativeBuffers += buf

                val texOut = IntArray(1)
                GLES20.glGenTextures(1, texOut, 0)
                if (texOut[0] != 0) {
                    leakedTextureIds += texOut[0]
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texOut[0])
                    val _ = buf.position(0)
                    val _ = buf.limit(texSide * texSide * 4)
                    GLES20.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        0,
                        GLES20.GL_RGBA,
                        texSide,
                        texSide,
                        0,
                        GLES20.GL_RGBA,
                        GLES20.GL_UNSIGNED_BYTE,
                        buf,
                    )
                    GLES20.glFinish()
                }
                val memInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memInfo)
                val graphicsKb = memInfo.getMemoryStat("summary.graphics")?.toIntOrNull() ?: 0
                // Combine live process PSS with retained leaked allocation footprint so driver pooling
                // cannot mask an intentional handle leak.
                val retainedLeakKb = (leakedNativeBuffers.size.toLong() * leakChunkBytes / 1024L).toInt()
                samples += PssMemorySample(
                    label = "Leak Region %02d".format(cycle),
                    cycleIndex = cycle,
                    dalvikPssKb = memInfo.dalvikPss,
                    nativePssKb = memInfo.nativePss + retainedLeakKb,
                    graphicsPssKb = graphicsKb,
                    totalPssKb = memInfo.totalPss + retainedLeakKb,
                    gpuTextureBytes = leakedTextureIds.size.toLong() * texSide * texSide * 4L,
                    sharedPoolBytes = leakedNativeBuffers.size.toLong() * leakChunkBytes,
                    timestampMs = System.currentTimeMillis(),
                )
            }

            val evaluation = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
            assertFalse(
                "Expected soak evaluator to fail when GPU handles leak across teleports " +
                    "(slope=${evaluation.slopeKbPerCycle}, medianGrowth=${evaluation.medianGrowthKb})",
                evaluation.passed,
            )
        } finally {
            if (leakedTextureIds.isNotEmpty()) {
                val arr = leakedTextureIds.toIntArray()
                GLES20.glDeleteTextures(arr.size, arr, 0)
                GLES20.glFinish()
            }
            leakedNativeBuffers.clear()
            glContext.destroy()
        }
    }

    @Test
    fun trimVerifierDetectsBypassedTrimAndDrain() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp", context is LinkpointApp)
        val app = context as LinkpointApp
        val host = app.host
        val emptyResidency = RendererMemoryResidency(0L, 0L, false, 0)

        // Sample live process PSS and shared pool without dispatching ViewerHost.trimMemory / drainPendingTrim.
        val beforeSample = captureMemorySample(
            label = "pre-bypassed-trim",
            cycleIndex = 0,
            host = host,
            residency = emptyResidency,
        )
        val afterSample = captureMemorySample(
            label = "post-bypassed-trim",
            cycleIndex = 1,
            host = host,
            residency = emptyResidency,
        )

        val evaluation = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "bypassed-trim-live",
            preTrimSample = beforeSample,
            postTrimSample = afterSample,
        )
        assertFalse(
            "Expected trim verifier to fail when ViewerHost.trimMemory and drainPendingTrim are bypassed",
            evaluation.passed,
        )
    }

    private fun runMultiTeleportSoakAndTrim(
        backendName: String,
        useGles: Boolean,
        requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
        useRegionCrossing: Boolean = false,
    ) {
        assertTrue(
            "Expected liblinkpoint_j2k.so to be available on Android runtime",
            NativeJ2kDecoder.isAvailable,
        )
        assertTrue(
            "Expected NativeJ2kDecoder.installIfAvailable() to succeed",
            NativeJ2kDecoder.installIfAvailable(),
        )
        assertTrue(
            "Expected liblinkpoint_texcomp.so to be available on Android runtime",
            NativeTextureCompressor.isAvailable,
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp application instance", context is LinkpointApp)
        val app = context as LinkpointApp
        val host = app.host

        // Crash-stage diagnostics (Publish #637-#644): this test dies with
        // "Process crashed" / status -1 and no stack, logcat, or soak JSON
        // reaches CI, so the faulting stage is unknown. Append a flushed
        // marker to the additional-test-output dir (pulled by AGP even when
        // the instrumentation process dies) before each stage; the last
        // marker in the uploaded artifact names where the process died.
        // Diagnostics only: no assertion, timeout, or workload change.
        val progressPrefix = if (useRegionCrossing) "region-crossing" else "multi-teleport"
        val currentStage = AtomicReference("start")
        val stageSinceMs = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        fun markStage(stage: String) {
            currentStage.set(stage)
            stageSinceMs.set(System.currentTimeMillis())
            Log.i(LOG_TAG, "stage[$backendName]: $stage")
            val _ = runCatching {
                val additionalDir = InstrumentationRegistry.getArguments()
                    .getString("additionalTestOutputDir")
                val dir = if (!additionalDir.isNullOrBlank()) {
                    File(additionalDir)
                } else {
                    File(context.filesDir, "soak_reports")
                }
                val _ = dir.mkdirs()
                val progressFile = File(dir, "$progressPrefix-soak-progress-$backendName.txt")
                java.io.FileOutputStream(progressFile, true).use { fos ->
                    fos.write("$stage\n".toByteArray(Charsets.UTF_8))
                    fos.flush()
                    val _ = runCatching { fos.fd.sync() }
                }
            }
        }
        markStage("start")

        // Wedge watchdog (Publish #649/#650): both runs hung ~139 s with no
        // logcat after a teleport-cycle marker and were killed by the
        // instrumentation timeout, leaving no stack. If a stage makes no
        // progress for 25 s, dump the main/render/test thread stacks to
        // logcat every 10 s so the wedge site reaches CI. Diagnostics only:
        // no assertion, timeout, or workload change.
        val watchdogStop = AtomicBoolean(false)
        val watchdog = Thread {
            while (!watchdogStop.get()) {
                try {
                    Thread.sleep(10_000L)
                } catch (_: InterruptedException) {
                    break
                }
                if (watchdogStop.get()) break
                val stageAgeMs = System.currentTimeMillis() - stageSinceMs.get()
                // Heartbeat every tick (Publish #651): the #650 watchdog's
                // single multi-KB dump never reached logcat, so heartbeat
                // lines prove whether this process is still scheduling.
                Log.i(
                    LOG_TAG,
                    "watchdog[$backendName]: stage=${currentStage.get()} ageMs=$stageAgeMs",
                )
                val dumpThresholdMs = if (currentStage.get() == "teardown" || currentStage.get() == "scenario-close") 8_000L else 25_000L
                if (stageAgeMs > dumpThresholdMs) {
                    val mainThread = android.os.Looper.getMainLooper().thread
                    Log.e(
                        LOG_TAG,
                        "wedge-watchdog[$backendName]: stage=${currentStage.get()} ageMs=$stageAgeMs main state=${mainThread.state}",
                    )
                    for (frame in mainThread.stackTrace.take(24)) {
                        Log.e(LOG_TAG, "wedge-watchdog[$backendName]:   at $frame")
                    }
                }
            }
        }
        watchdog.isDaemon = true
        watchdog.name = "pss-soak-wedge-watchdog"
        watchdog.start()

        val profile = MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = host.prefs.vramBudgetMb,
            deviceTier = app.deviceTier,
        )
        val ceiling = MemorySoakBudgetCeiling.fromProfile(profile, warmupCycles = WARMUP_CYCLES)
        val workloadTierId = if (useRegionCrossing) {
            CanonicalWorkloads.REGION_CROSSING_ID
        } else {
            CanonicalWorkloads.TELEPORT_CHURN_ID
        }
        val workloadTier = CanonicalWorkloads.tierById(workloadTierId)
        val teleportCount = resolveSoakTeleportCount(
            gpuTextureBudgetBytes = profile.gpuTextureBudgetBytes,
            tier = workloadTier,
        )
        val visitedRegionCount = teleportCount + 1

        val externalLoginUrl = InstrumentationRegistry.getArguments().getString("mockGridLoginUrl")
            ?.takeIf { it.isNotBlank() }
        val localGrid = if (externalLoginUrl == null) {
            AndroidLoopbackMultiRegionGrid(
                workloadTier = workloadTier,
                regionCount = teleportCount + 2,
            ).start()
        } else {
            null
        }
        val loginUrl = externalLoginUrl ?: localGrid!!.loginUrl

        var filamentRenderer: WorldRenderer? = null
        var glesRenderer: GlesWorldRenderer? = null
        val filamentTeardownAbandoned = AtomicBoolean(false)

        fun stopActiveRenderersOnMainThread() {
            filamentRenderer?.let { renderer ->
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
            }
            glesRenderer?.let { renderer ->
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
            }
        }

        fun destroyActiveRenderersOnMainThread() {
            filamentRenderer?.let { renderer ->
                filamentRenderer = null
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
                val _ = runCatching { renderer.destroy() }
                if (renderer.teardownAbandoned) {
                    filamentTeardownAbandoned.set(true)
                }
            }
            glesRenderer?.let { renderer ->
                glesRenderer = null
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
                val _ = runCatching { renderer.destroy() }
            }
        }

        fun frameDiagnosticsSummary(): String = if (useGles) {
            "backend=gles"
        } else {
            val r = filamentRenderer
            if (r == null) {
                "rendered=-1 skipped=-1 consecutiveSkipped=-1"
            } else {
                "rendered=${r.renderedFrameCount} skipped=${r.skippedBeginFrameCount} consecutiveSkipped=${r.consecutiveSkippedBeginFrames}"
            }
        }

        try {
            // Disconnect any prior session before launching MainActivity so Root composes only
            // LoginScreen rather than spinning up a competing WorldScreen/WorldRenderer instance
            // that would be torn down mid-initialization by activity.setContentView(surfaceView).
            if (host.session.state.value != ConnectionState.DISCONNECTED) {
                host.logout()
                val _ = awaitCondition(timeoutMs = 3_000L) {
                    host.session.state.value == ConnectionState.DISCONNECTED
                }
            }

            val scenario = ActivityScenario.launch(MainActivity::class.java)
            try {
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                val isSoftwareEmulator = ThermalStabilityInstrumentationTest.isSoftwareEmulatorBuild()
                val attachError = AtomicReference<Throwable?>()
                val surfaceAttached = CountDownLatch(1)
                val surfaceReady = CountDownLatch(1)
                val surfaceReadyCallbackRef = AtomicReference<Pair<SurfaceHolder, SurfaceHolder.Callback>?>(null)
                var surfaceViewRef: WorldSurfaceView? = null
                val surfaceLayoutParams = if (isSoftwareEmulator) {
                    ViewGroup.LayoutParams(TEST_SURFACE_SIZE_PX, TEST_SURFACE_SIZE_PX)
                } else {
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }

                scenario.onActivity { activity ->
                    try {
                        val surfaceView = WorldSurfaceView(activity).apply {
                            layoutParams = surfaceLayoutParams
                        }
                        surfaceViewRef = surfaceView
                        val holder = surfaceView.holder
                        val readyCallback = object : SurfaceHolder.Callback {
                            override fun surfaceCreated(h: SurfaceHolder) {
                                val frame = h.surfaceFrame
                                if (frame.width() > 0 && frame.height() > 0) {
                                    surfaceReady.countDown()
                                }
                            }

                            override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                                if (width > 0 && height > 0) {
                                    surfaceReady.countDown()
                                }
                            }

                            override fun surfaceDestroyed(h: SurfaceHolder) = Unit
                        }
                        holder.addCallback(readyCallback)
                        surfaceReadyCallbackRef.set(holder to readyCallback)
                        activity.setContentView(surfaceView, surfaceLayoutParams)
                        if (holder.surface?.isValid == true &&
                            holder.surfaceFrame.width() > 0 &&
                            holder.surfaceFrame.height() > 0
                        ) {
                            surfaceReady.countDown()
                        }
                        if (useGles) {
                            val renderer = GlesWorldRenderer(
                                context = activity,
                                session = host.session,
                                meshes = host.meshes,
                                textureFetcher = host.textures,
                                sculpts = host.sculpts,
                                materialFetcher = host.materials,
                                sharedPool = host.sharedRenderPool,
                                memoryBudgetProfile = profile,
                                deviceTier = app.deviceTier,
                            )
                            renderer.backgroundWarmupEnabled = false
                            glesRenderer = renderer
                            host.registerActiveRenderEngine(renderer)
                            renderer.attach(surfaceView)
                            renderer.start()
                        } else {
                            NativeGraphicsLoader.ensureInitialized(host.bugReporter)
                            val renderer = WorldRenderer(
                                context = activity,
                                session = host.session,
                                meshes = host.meshes,
                                textureFetcher = host.textures,
                                sculpts = host.sculpts,
                                materialFetcher = host.materials,
                                sharedPool = host.sharedRenderPool,
                                requestedFilamentApi = requestedFilamentApi,
                                memoryBudgetProfile = profile,
                                deviceTier = app.deviceTier,
                            )
                            renderer.backgroundWarmupEnabled = false
                            filamentRenderer = renderer
                            host.registerActiveRenderEngine(renderer)
                            renderer.attach(surfaceView)
                            renderer.start()
                        }
                    } catch (t: Throwable) {
                        attachError.set(t)
                        surfaceReady.countDown()
                    } finally {
                        surfaceAttached.countDown()
                    }
                }
                markStage("renderer-attached")
                assertTrue("Timed out attaching $backendName renderer", surfaceAttached.await(15, TimeUnit.SECONDS))
                attachError.get()?.let { throw AssertionError("Failed attaching $backendName renderer", it) }
                assertTrue("Timed out waiting for $backendName SurfaceView creation", surfaceReady.await(15, TimeUnit.SECONDS))
                val realizedFrame = requireNotNull(surfaceReadyCallbackRef.get()?.first?.surfaceFrame) {
                    "Missing SurfaceHolder for $backendName surface size verification"
                }
                var viewportWidthPx = realizedFrame.width()
                var viewportHeightPx = realizedFrame.height()
                if (viewportWidthPx <= 0 || viewportHeightPx <= 0) {
                    scenario.onActivity {
                        viewportWidthPx = surfaceViewRef?.width ?: 0
                        viewportHeightPx = surfaceViewRef?.height ?: 0
                    }
                }
                if (isSoftwareEmulator) {
                    assertEquals(
                        "Expected square ${TEST_SURFACE_SIZE_PX}x$TEST_SURFACE_SIZE_PX $backendName SurfaceHolder width " +
                            "(actual=${viewportWidthPx}x$viewportHeightPx); emulator surface must stay bounded",
                        TEST_SURFACE_SIZE_PX,
                        viewportWidthPx,
                    )
                    assertEquals(
                        "Expected square ${TEST_SURFACE_SIZE_PX}x$TEST_SURFACE_SIZE_PX $backendName SurfaceHolder height " +
                            "(actual=${viewportWidthPx}x$viewportHeightPx); emulator surface must stay bounded",
                        TEST_SURFACE_SIZE_PX,
                        viewportHeightPx,
                    )
                } else {
                    assertTrue(
                        "Expected full-viewport MATCH_PARENT $backendName surface dimensions > 0 and not " +
                            "${TEST_SURFACE_SIZE_PX}x$TEST_SURFACE_SIZE_PX (actual=${viewportWidthPx}x$viewportHeightPx)",
                        viewportWidthPx > 0 &&
                            viewportHeightPx > 0 &&
                            !(viewportWidthPx == TEST_SURFACE_SIZE_PX && viewportHeightPx == TEST_SURFACE_SIZE_PX),
                    )
                }
                if (!useGles && requestedFilamentApi == FilamentBackendApi.VULKAN) {
                    assertEquals(
                        "Expected Filament renderer to initialize with Vulkan backend",
                        FilamentBackendApi.VULKAN,
                        filamentRenderer?.activeFilamentApi,
                    )
                }

                try {
                    host.login(
                        grid = Grid("soak", "Soak Mock Grid", loginUrl),
                        name = "Soak Resident",
                        password = "pw",
                        remember = false,
                        start = "last",
                        mfaToken = "",
                        tosAccepted = true,
                    )
                    markStage("login-dispatched")
                    assertTrue(
                        "Timed out connecting to multi-region mock grid at $loginUrl (state=${host.session.state.value})",
                        awaitCondition(timeoutMs = 20_000L) {
                            host.session.state.value == ConnectionState.CONNECTED
                        },
                    )

                    fun snapshotResidency(): RendererMemoryResidency {
                        // Bounded main-thread hop (Publish #650): runOnMainSync
                        // blocks forever when the main thread wedges inside a
                        // frame, so the settle deadline is never rechecked and
                        // the run dies at the instrumentation timeout with no
                        // stack. Fail labelled instead; the wedge watchdog
                        // dumps the stacks.
                        val result = AtomicReference(RendererMemoryResidency(0L, 0L, false, 0))
                        val latch = CountDownLatch(1)
                        val handler = android.os.Handler(android.os.Looper.getMainLooper())
                        val _ = handler.post {
                            try {
                                result.set(
                                    if (useGles) {
                                        glesRenderer?.memoryResidencySnapshot() ?: RendererMemoryResidency(0L, 0L, false, 0)
                                    } else {
                                        filamentRenderer?.memoryResidencySnapshot() ?: RendererMemoryResidency(0L, 0L, false, 0)
                                    },
                                )
                            } finally {
                                latch.countDown()
                            }
                        }
                        assertTrue(
                            "Main thread wedged >30s during residency snapshot at stage ${currentStage.get()}",
                            latch.await(30, TimeUnit.SECONDS),
                        )
                        return result.get()
                    }

                    fun frameRegion() {
                        val rig = if (useGles) glesRenderer?.cameraRig else filamentRenderer?.cameraRig
                        checkNotNull(rig) { "Missing camera rig for $backendName" }
                        val positions = localGrid?.fixtureObjectPositions()
                            ?: AndroidLoopbackMultiRegionGrid.fixtureObjectPositions(workloadTier)
                        dispatchTrimOnMainThread(scenario) {
                            frameFixture(rig, positions)
                        }
                    }

                    markStage("connected")
                    // Wait for initial region 0 objects, capabilities, assets, and first render frames to settle.
                    waitForRegionSettled(
                        host = host,
                        expectedRegionName = localGrid?.regions?.first()?.name ?: "Mock Isle",
                        snapshotResidency = ::snapshotResidency,
                        localGrid = localGrid,
                        expectedRegion = localGrid?.regions?.first(),
                        frameFixtureRegion = ::frameRegion,
                        frameDiagnostics = ::frameDiagnosticsSummary,
                    )

                    val teleportSamples = ArrayList<PssMemorySample>(teleportCount + 1)
                    teleportSamples += captureMemorySample(
                        label = host.session.region.value?.name ?: "Region 00",
                        cycleIndex = 0,
                        host = host,
                        residency = snapshotResidency(),
                    )

                    // Execute >= 10 consecutive cross-region transitions (teleports or border crossings).
                    markStage("initial-region-settled")
                    if (useRegionCrossing) {
                        host.session.setFlying(true)
                        assertTrue(
                            "[$backendName] Expected flight to be enabled before region-crossing soak",
                            host.session.isFlying.value,
                        )
                    }
                    for (cycle in 1..teleportCount) {
                        markStage(if (useRegionCrossing) "crossing-cycle-$cycle" else "teleport-cycle-$cycle")
                        val targetRegion = localGrid?.regions?.get(cycle)
                        val targetName = targetRegion?.name ?: "Mock Region %02d".format(cycle)
                        if (useRegionCrossing && localGrid != null) {
                            val sourceRegionIndex = cycle - 1
                            localGrid.enableNeighbourSimulator(
                                targetRegionIndex = cycle,
                                sourceRegionIndex = sourceRegionIndex,
                            )
                            assertTrue(
                                "[$backendName] Timed out waiting for child simulator pre-warm for $targetName",
                                localGrid.waitForChildCircuitPrewarm(cycle, timeoutMs = 15_000L),
                            )
                            localGrid.triggerRegionCrossing(
                                sourceRegionIndex = sourceRegionIndex,
                                targetRegionIndex = cycle,
                            )
                        } else {
                            runBlocking {
                                host.session.teleport(targetName)
                            }
                        }
                        waitForRegionSettled(
                            host = host,
                            expectedRegionName = targetName,
                            snapshotResidency = ::snapshotResidency,
                            localGrid = localGrid,
                            expectedRegion = targetRegion,
                            frameFixtureRegion = ::frameRegion,
                            frameDiagnostics = ::frameDiagnosticsSummary,
                        )
                        markStage(if (useRegionCrossing) "crossing-cycle-$cycle-settled" else "teleport-cycle-$cycle-settled")
                        if (useRegionCrossing && localGrid != null) {
                            assertTrue(
                                "[$backendName] Region crossing must preserve flight (clearFlight=false) on cycle $cycle",
                                host.session.isFlying.value,
                            )
                            assertTrue(
                                "[$backendName] Expected >= $cycle completed region crossings, got ${localGrid.completedRegionCrossingCount}",
                                localGrid.completedRegionCrossingCount >= cycle,
                            )
                            assertTrue(
                                "[$backendName] Region-crossing soak must not fall back to TeleportFinish " +
                                    "(teleportHistory=${localGrid.teleportHistory})",
                                localGrid.teleportHistory.isEmpty(),
                            )
                            if (!useGles) {
                                // Proactively evict the departed region's textures and meshes from
                                // Filament before enabling the next neighbour simulator so SwiftShader
                                // never retains two regions' worth of native allocations simultaneously.
                                val departedRegion = localGrid.regions[cycle - 1]
                                filamentRenderer?.evictTextures(departedRegion.primTextureIds)
                                filamentRenderer?.evictMeshes(departedRegion.meshAssetIds)
                            }
                        }
                        android.util.Log.i(
                            "PssSoakSuite",
                            "cycle-$cycle assets texture=${localGrid?.textureRequests?.size} mesh=${localGrid?.meshRequests?.size} caps=${host.session.capabilities.value.keys} region=${host.session.region.value?.name} scene=${host.session.scene.snapshot().map { it.localId }} residency=${snapshotResidency()}",
                        )
                        requestGcAndSettle()
                        teleportSamples += captureMemorySample(
                            label = targetName,
                            cycleIndex = cycle,
                            host = host,
                            residency = snapshotResidency(),
                        )
                    }

                    if (localGrid != null) {
                        markStage("await-assets")
                        val minTextureRequests = teleportCount * workloadTier.textureBudgetPerRegion
                        val minMeshRequests = localGrid.regions
                            .take(teleportCount)
                            .sumOf { it.meshAssetIds.size }
                        val assetsRequested = awaitCondition(timeoutMs = 5_000L) {
                            localGrid.textureRequests.size >= minTextureRequests &&
                                localGrid.meshRequests.size >= minMeshRequests
                        }
                        val visitedRegions = localGrid.regions.take(visitedRegionCount)
                        val cumulativeUncompressedTextureBytes = visitedRegions.sumOf {
                            it.uncompressedTotalTextureBytes
                        }
                        val peakGpuTextureBytes = teleportSamples.maxOfOrNull { it.gpuTextureBytes } ?: 0L
                        val finalGpuTextureBytes = teleportSamples.lastOrNull()?.gpuTextureBytes ?: 0L
                        android.util.Log.i(
                            "PssSoakSuite",
                            "asset-wait requested=$assetsRequested texture=${localGrid.textureRequests.size}/$minTextureRequests mesh=${localGrid.meshRequests.size}/$minMeshRequests",
                        )
                        android.util.Log.i(
                            "PssSoakSuite",
                            "vram-pressure[$backendName]: cumulativeDecodedTextureBytes=$cumulativeUncompressedTextureBytes " +
                                "(${cumulativeUncompressedTextureBytes / (1024L * 1024L)}MiB) " +
                                "gpuTextureBudgetBytes=${profile.gpuTextureBudgetBytes} " +
                                "(${profile.gpuTextureBudgetBytes / (1024L * 1024L)}MiB) " +
                                "peakGpuTextureBytes=$peakGpuTextureBytes finalGpuTextureBytes=$finalGpuTextureBytes " +
                                "visitedRegions=$visitedRegionCount tier=${workloadTier.id} " +
                                "textureDimensions=${workloadTier.textureDimensions} " +
                                "primTexturesPerRegion=${workloadTier.textureBudgetPerRegion}",
                        )
                        android.util.Log.i(
                            "PssSoakSuite",
                            "asset-requests texture=${localGrid.textureRequests.size} mesh=${localGrid.meshRequests.size}",
                        )
                        android.util.Log.i("PssSoakSuite", "mesh-request-ids=${localGrid.meshRequests}")
                        android.util.Log.i("PssSoakSuite", "texture-request-ids=${localGrid.textureRequests}")
                        assertTrue(
                            "Expected >= $minTextureRequests texture requests across teleports, got ${localGrid.textureRequests.size}",
                            localGrid.textureRequests.size >= minTextureRequests,
                        )
                        assertTrue(
                            "Expected >= $minMeshRequests mesh requests across teleports, got ${localGrid.meshRequests.size}",
                            localGrid.meshRequests.size >= minMeshRequests,
                        )
                        assertTrue(
                            "[$backendName] Expected cumulative decoded texture load ($cumulativeUncompressedTextureBytes B) " +
                                "across $visitedRegionCount regions to exceed gpuTextureBudgetBytes (${profile.gpuTextureBudgetBytes} B)",
                            cumulativeUncompressedTextureBytes > profile.gpuTextureBudgetBytes,
                        )
                        assertTrue(
                            "[$backendName] Expected GPU texture LRU eviction to keep peakGpuTextureBytes ($peakGpuTextureBytes B) " +
                                "bounded within gpuTextureBudgetBytes (${profile.gpuTextureBudgetBytes} B) " +
                                "and below cumulative texture load ($cumulativeUncompressedTextureBytes B)",
                            peakGpuTextureBytes <= profile.gpuTextureBudgetBytes &&
                                peakGpuTextureBytes < cumulativeUncompressedTextureBytes,
                        )
                    }

                    markStage("teleports-complete")
                    val plateauEval = MemorySoakEvaluator.evaluatePlateau(teleportSamples, ceiling)

                    // Capture pre-trim baseline while the 3D scene and caches are populated.
                    val preTrimSample = captureMemorySample(
                        label = "pre-trim",
                        cycleIndex = teleportCount + 1,
                        host = host,
                        residency = snapshotResidency(),
                    )

                    val trimEvaluations = ArrayList<MemoryTrimEvaluation>()

                    markStage("trim-ui-hidden")
                    // Stage 1: TRIM_MEMORY_UI_HIDDEN
                    // Aligned with LinkpointApp.mapTrimMemoryLevel: CONSTRAINED devices escalate
                    // TRIM_MEMORY_UI_HIDDEN to MemoryTrimTier.AGGRESSIVE, while STANDARD/HIGH_END
                    // devices run MemoryTrimTier.NORMAL (trimming GPU textures toward 50% of budget
                    // and reclaiming idle shared-pool/cache residency). Enforce cache-residency
                    // reclamation across all device tiers.
                    val uiHiddenTier = mapTrimMemoryLevel(
                        level = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
                        deviceTier = app.deviceTier,
                    )
                    val uiHiddenExpectsCacheDrop = expectsUiHiddenCacheDrop(app.deviceTier)
                    dispatchTrimOnMainThread(scenario) {
                        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
                    }
                    waitForTrimDrained(::snapshotResidency)
                    requestGcAndSettle()
                    val postUiHidden = captureMemorySample(
                        label = "post-TRIM_MEMORY_UI_HIDDEN",
                        cycleIndex = teleportCount + 2,
                        host = host,
                        residency = snapshotResidency(),
                    )
                    val allowSoftwareGlFallback = isSoftwareEmulator
                    val uiHiddenTrimEval = MemorySoakEvaluator.evaluateTrimReclamation(
                        stageName = "TRIM_MEMORY_UI_HIDDEN",
                        preTrimSample = preTrimSample,
                        postTrimSample = postUiHidden,
                        requireCacheResidencyDrop = uiHiddenExpectsCacheDrop,
                        requireNativeOrGraphicsPssDrop = false,
                        allowSoftwareGlFallback = allowSoftwareGlFallback,
                    )
                    trimEvaluations += uiHiddenTrimEval

                    markStage("trim-background")
                    // Stage 2: TRIM_MEMORY_BACKGROUND (stop active rendering loop as Android backgrounds the UI)
                    dispatchTrimOnMainThread(scenario) {
                        if (useGles) glesRenderer?.stop() else filamentRenderer?.stop()
                        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
                    }
                    waitForTrimDrained(::snapshotResidency)
                    requestGcAndSettle()
                    val postBackground = captureMemorySample(
                        label = "post-TRIM_MEMORY_BACKGROUND",
                        cycleIndex = teleportCount + 3,
                        host = host,
                        residency = snapshotResidency(),
                    )
                    val backgroundTrimEval = MemorySoakEvaluator.evaluateTrimReclamation(
                        stageName = "TRIM_MEMORY_BACKGROUND",
                        preTrimSample = preTrimSample,
                        postTrimSample = postBackground,
                        requireCacheResidencyDrop = true,
                        requireNativeOrGraphicsPssDrop = true,
                        minCacheDropFraction = MemorySoakEvaluator.DEFAULT_BACKGROUND_MIN_CACHE_DROP_FRACTION,
                        allowSoftwareGlFallback = allowSoftwareGlFallback,
                    )
                    trimEvaluations += backgroundTrimEval

                    markStage("trim-on-low-memory")
                    // Stage 3: onLowMemory (AGGRESSIVE full cache reclamation)
                    dispatchTrimOnMainThread(scenario) {
                        app.onLowMemory()
                    }
                    waitForTrimDrained(::snapshotResidency)
                    requestGcAndSettle()
                    val postLowMemory = captureMemorySample(
                        label = "post-onLowMemory",
                        cycleIndex = teleportCount + 4,
                        host = host,
                        residency = snapshotResidency(),
                    )
                    val finalTrimEval = MemorySoakEvaluator.evaluateTrimReclamation(
                        stageName = "onLowMemory",
                        preTrimSample = preTrimSample,
                        postTrimSample = postLowMemory,
                        requireCacheResidencyDrop = true,
                        requireNativeOrGraphicsPssDrop = true,
                        minCacheDropFraction = MemorySoakEvaluator.DEFAULT_LOW_MEMORY_MIN_CACHE_DROP_FRACTION,
                        allowSoftwareGlFallback = allowSoftwareGlFallback,
                    )
                    trimEvaluations += finalTrimEval

                    val activeGraphicsApi = if (useGles) {
                        "GLES"
                    } else {
                        filamentRenderer?.activeFilamentApi?.name ?: requestedFilamentApi.name
                    }
                    val executionProfile = if (isSoftwareEmulator) {
                        ThermalSoakExecutionConfig.EXECUTION_PROFILE_SOFTWARE_EMULATOR
                    } else {
                        ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE
                    }
                    val soakClassification = if (isSoftwareEmulator) {
                        MemorySoakReport.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL
                    } else {
                        MemorySoakReport.SOAK_CLASSIFICATION_HARDWARE
                    }
                    val usedSoftwareGlFallback = trimEvaluations.any { it.usedSoftwareGlFallback }
                    val canonicalContract = CanonicalWorkloads.contractFor(workloadTierId)
                    val report = MemorySoakReport(
                        suiteName = "MultiTeleportPssSoakInstrumentationTest",
                        backend = backendName,
                        regionCount = teleportCount,
                        budgetCeiling = ceiling,
                        teleportSamples = teleportSamples,
                        plateauEvaluation = plateauEval,
                        trimEvaluations = trimEvaluations,
                        activeGraphicsApi = activeGraphicsApi,
                        executionProfile = executionProfile,
                        usedSoftwareGlFallback = usedSoftwareGlFallback,
                        soakClassification = soakClassification,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        workloadContract = WorkloadContractMetadata(
                            manifest = canonicalContract.manifest,
                            schemaVersion = canonicalContract.schemaVersion,
                            tierId = canonicalContract.tierId,
                            manifestSha256 = canonicalContract.manifestSha256,
                            tierFingerprint = canonicalContract.tierFingerprint,
                        ),
                    )
                    markStage("report-emitted")
                    val reportFileNamePrefix = if (useRegionCrossing) {
                        "region-crossing-pss-soak-report"
                    } else {
                        "multi-teleport-pss-soak-report"
                    }
                    emitSoakReport(context, backendName, report, reportFileNamePrefix)

                    if (!isSoftwareEmulator) {
                        assertFalse(
                            "[$backendName] Software GL fallback triggered on physical hardware " +
                                "(soakClassification=$soakClassification)",
                            usedSoftwareGlFallback,
                        )
                    }

                    val baselineCaptureMode = isBaselineCaptureModeEnabled()
                    val gateDecision = BaselineCaptureGate.evaluatePssSoakOutcome(
                        backendName = backendName,
                        plateauEvaluation = plateauEval,
                        trimEvaluations = trimEvaluations,
                        uiHiddenTierLabel = uiHiddenTier?.toString(),
                        baselineCaptureMode = baselineCaptureMode,
                    )
                    gateDecision.enforceOrReport { violationSummary ->
                        Log.w(
                            LOG_TAG,
                            "baselineCaptureMode[$backendName]: recorded PSS soak threshold violation(s) " +
                                "without failing instrumentation test: $violationSummary",
                        )
                    }
                } catch (t: Throwable) {
                    // Publish #667: all 10 teleports settled, then teardown
                    // wedged and the real failure never reported. Log it
                    // before teardown so logcat always carries the cause.
                    android.util.Log.i("PssSoakSuite", "soak-failure stage=${currentStage.get()}: $t")
                    throw t
                } finally {
                    markStage("teardown")
                    val teardownStartMs = System.currentTimeMillis()
                    val teardownHandler = android.os.Handler(android.os.Looper.getMainLooper())
                    // Stop Choreographer frame submission first so Filament's backend thread
                    // (SwiftShader) can drain any in-flight frame while we disconnect the session,
                    // before WorldRenderer.destroy() calls flushAndWait + engine.destroy().
                    markStage("teardown-stop-renderers")
                    val stopLatch = CountDownLatch(1)
                    val _ = teardownHandler.post {
                        try {
                            surfaceReadyCallbackRef.getAndSet(null)?.let { (holder, callback) ->
                                holder.removeCallback(callback)
                            }
                            filamentRenderer?.let { renderer ->
                                surfaceViewRef?.holder?.removeCallback(renderer)
                            }
                            stopActiveRenderersOnMainThread()
                        } finally {
                            stopLatch.countDown()
                        }
                    }
                    val stopped = stopLatch.await(5, TimeUnit.SECONDS)
                    markStage("teardown-logout")
                    if (host.session.state.value != ConnectionState.DISCONNECTED) {
                        val _ = runCatching { host.logout() }
                        val _ = awaitCondition(timeoutMs = 3_000L) {
                            host.session.state.value == ConnectionState.DISCONNECTED
                        }
                    }
                    // Destroy the renderer while MainActivity and its SurfaceView are still alive
                    // (before ActivityScenario.close() tears down the window/surface). Wait long
                    // enough for SwiftShader to finish engine.destroy() so ActivityScenario.close()
                    // never races with Filament teardown or hits an Activity destroy ANR.
                    markStage("teardown-destroy-renderers")
                    val teardownLatch = CountDownLatch(1)
                    val _ = teardownHandler.post {
                        try {
                            destroyActiveRenderersOnMainThread()
                        } finally {
                            teardownLatch.countDown()
                        }
                    }
                    var destroyed = teardownLatch.await(20, TimeUnit.SECONDS)
                    if (!destroyed) {
                        filamentTeardownAbandoned.set(true)
                        val mainThread = android.os.Looper.getMainLooper().thread
                        Log.e(LOG_TAG, "teardown[$backendName]: renderer destroy timed out; main state=${mainThread.state}")
                        for (frame in mainThread.stackTrace.take(24)) {
                            Log.e(LOG_TAG, "teardown[$backendName]:   at $frame")
                        }
                        // Allow a brief final grace window so an almost-finished engine.destroy()
                        // does not race ActivityScenario.close().
                        destroyed = teardownLatch.await(5, TimeUnit.SECONDS)
                    }
                    val teardownElapsedMs = System.currentTimeMillis() - teardownStartMs
                    Log.i(
                        LOG_TAG,
                        "teardown[$backendName]: stopped=$stopped destroyed=$destroyed abandoned=${filamentTeardownAbandoned.get()} elapsedMs=$teardownElapsedMs",
                    )
                    markStage(if (destroyed) "teardown-complete" else "teardown-destroy-timeout")
                    markStage("scenario-close")
                }
            } finally {
                val abandoned = filamentTeardownAbandoned.get()
                val closeStartMs = System.currentTimeMillis()
                val closed = runBoundedCloseAction(
                    timeoutMs = SCENARIO_CLOSE_TIMEOUT_MS,
                    threadName = "soak-scenario-close-$backendName",
                    action = { scenario.close() },
                    onError = { err ->
                        Log.w(LOG_TAG, "scenario-close[$backendName]: error closing ActivityScenario", err)
                    },
                    onTimeout = {
                        val mainThread = android.os.Looper.getMainLooper().thread
                        val state = runCatching { scenario.state }.getOrNull()
                        Log.e(
                            LOG_TAG,
                            "scenario-close[$backendName]: ActivityScenario.close() timed out after ${SCENARIO_CLOSE_TIMEOUT_MS}ms " +
                                "(state=$state abandoned=$abandoned mainState=${mainThread.state})",
                        )
                        for (frame in mainThread.stackTrace.take(24)) {
                            Log.e(LOG_TAG, "scenario-close[$backendName]:   at $frame")
                        }
                    },
                )
                Log.i(
                    LOG_TAG,
                    "scenario-close[$backendName]: closed=$closed abandoned=$abandoned elapsedMs=${System.currentTimeMillis() - closeStartMs}",
                )
                markStage(if (closed) "scenario-closed" else "scenario-close-timeout")
            }
        } finally {
            if (filamentRenderer != null || glesRenderer != null) {
                val cleanupLatch = CountDownLatch(1)
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                val _ = mainHandler.post {
                    try {
                        destroyActiveRenderersOnMainThread()
                    } finally {
                        cleanupLatch.countDown()
                    }
                }
                val _ = cleanupLatch.await(3, TimeUnit.SECONDS)
            }
            if (host.session.state.value != ConnectionState.DISCONNECTED) {
                val _ = runCatching { host.logout() }
                val _ = awaitCondition(timeoutMs = 3_000L) {
                    host.session.state.value == ConnectionState.DISCONNECTED
                }
            }
            localGrid?.close()
            watchdogStop.set(true)
            watchdog.interrupt()
        }
    }

    private fun dispatchTrimOnMainThread(
        scenario: ActivityScenario<MainActivity>,
        action: () -> Unit,
    ) {
        // Bounded main-thread hop: scenario.onActivity waits for main-thread
        // idle, which never arrives while the GLES renderer posts continuous
        // frame callbacks and can wedge inside eglSwapBuffers on SwiftShader
        // (observed 2026-12-21: 45+ minutes at trim-ui-hidden). Handler.post
        // queues behind the current frame; the latch bounds the wait so a
        // wedged main thread fails labelled instead of eating the job timeout.
        val latch = CountDownLatch(1)
        val _ = android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                action()
            } finally {
                latch.countDown()
            }
        }
        assertTrue("Timed out dispatching trim on main thread", latch.await(30, TimeUnit.SECONDS))
    }

    // The fixture contains more unique texture-bearing objects than fit in the
    // default avatar-centered view. Frame its actual positions via the renderer's
    // camera so every requested asset represents real scene traversal, not a prefetch.
    private fun frameFixture(rig: CameraRig, positions: List<Vec3>) {
        check(positions.isNotEmpty())
        val center = Vec3(
            (positions.minOf { it.x } + positions.maxOf { it.x }) * 0.5f,
            (positions.minOf { it.y } + positions.maxOf { it.y }) * 0.5f,
            (positions.minOf { it.z } + positions.maxOf { it.z }) * 0.5f,
        )
        rig.focusOn(center, focusDistance = 40f)
        rig.yaw = (Math.PI / 2.0).toFloat()
        rig.pitch = 1.1f
        rig.fovDegrees = 60f
        rig.rollDegrees = 0f
    }

    private fun waitForRegionSettled(
        host: ViewerHost,
        expectedRegionName: String,
        snapshotResidency: () -> RendererMemoryResidency,
        localGrid: AndroidLoopbackMultiRegionGrid? = null,
        expectedRegion: AndroidLoopbackMultiRegionGrid.SoakRegion? = null,
        timeoutMs: Long = RegionSettlePolicy.DEFAULT_TIMEOUT_MS,
        frameFixtureRegion: () -> Unit,
        frameDiagnostics: () -> String = { "" },
    ) {
        val minSceneSize = if (localGrid != null && expectedRegion != null) {
            expectedRegion.expectedObjectCount
        } else {
            6
        }
        val expectedMeshIds = expectedRegion?.meshAssetIds?.map { it.toString() }
        val expectedTexIds = expectedRegion?.primTextureIds?.map { it.toString() }
        val isSoftwareEmulator = ThermalStabilityInstrumentationTest.isSoftwareEmulatorBuild()
        val settlePolicy = RegionSettlePolicy.resolve(
            isSoftwareEmulator = isSoftwareEmulator,
            expectedTextureCount = expectedTexIds?.size ?: 0,
            baseTimeoutMs = timeoutMs,
        )
        val pollIntervalMs = if (isSoftwareEmulator) 200L else 100L
        val appDeviceTier = if (isSoftwareEmulator) {
            ApplicationProvider.getApplicationContext<LinkpointApp>().deviceTier
        } else {
            null
        }
        val baseTextureTier = appDeviceTier?.let { TextureMemoryTier.fromDeviceTier(it) }
        val baseAssetTier = appDeviceTier?.let { AssetStreamingTier.fromDeviceTier(it) }
        if (isSoftwareEmulator) {
            // Bound concurrent J2K texture and mesh decode allocations during region settle on
            // software emulators so ART heap does not hit 0% free while SwiftShader compiles.
            host.textures.updateDecodeConcurrency(
                maxConcurrent = 1,
                maxAvatarConcurrent = 1,
                maxPreloadConcurrent = 1,
                maxHttpConcurrent = 3,
            )
            host.meshes.updateTierLimits(AssetStreamingTier.CONSTRAINED)
        }
        val progressTracker = RegionSettlePolicy.ProgressTracker(
            config = settlePolicy,
            startTimeMs = System.currentTimeMillis(),
            trackAssetProgress = localGrid != null && expectedRegion != null,
        )
        var lastEvaluation = RegionSettlePolicy.Evaluation(
            status = RegionSettlePolicy.Status.CONTINUE,
            elapsedMs = 0L,
            idleMs = 0L,
        )
        try {
            var fixtureFramed = localGrid == null || expectedRegion == null
            while (true) {
                val currentRegion = host.session.region.value
                val sceneSize = host.session.scene.snapshot().size
                if (!fixtureFramed && expectedRegion != null &&
                    currentRegion?.name.equals(expectedRegionName, ignoreCase = true) &&
                    sceneSize >= minSceneSize
                ) {
                    frameFixtureRegion()
                    fixtureFramed = true
                }
                val residency = snapshotResidency()
                val assetsReady = if (localGrid != null && expectedMeshIds != null && expectedTexIds != null) {
                    localGrid.meshRequests.size >= expectedMeshIds.size &&
                        localGrid.textureRequests.size >= expectedTexIds.size &&
                        run {
                            val requestedMeshes = localGrid.meshRequests.toHashSet()
                            val requestedTextures = localGrid.textureRequests.toHashSet()
                            expectedMeshIds.all { it in requestedMeshes } &&
                                expectedTexIds.all { it in requestedTextures }
                        }
                } else {
                    true
                }
                if (currentRegion != null &&
                    currentRegion.name.equals(expectedRegionName, ignoreCase = true) &&
                    sceneSize >= minSceneSize &&
                    fixtureFramed &&
                    (residency.gpuTextureBytes > 0L || residency.drawnCount > 0) &&
                    assetsReady
                ) {
                    // Allow a brief settle window for remaining texture/mesh uploads to complete.
                    Thread.sleep(350L)
                    return
                }
                lastEvaluation = progressTracker.evaluate(
                    nowMs = System.currentTimeMillis(),
                    fixtureFramed = fixtureFramed,
                    textureRequestCount = localGrid?.textureRequests?.size ?: 0,
                    meshRequestCount = localGrid?.meshRequests?.size ?: 0,
                )
                if (lastEvaluation.shouldAbort) {
                    break
                }
                Thread.sleep(pollIntervalMs)
            }
        } finally {
            if (baseTextureTier != null) {
                host.textures.updateDecodeConcurrency(
                    maxConcurrent = baseTextureTier.maxConcurrent,
                    maxAvatarConcurrent = baseTextureTier.maxAvatarConcurrent,
                    maxPreloadConcurrent = baseTextureTier.maxPreloadConcurrent,
                    maxHttpConcurrent = baseTextureTier.maxHttpConcurrent,
                )
            }
            if (baseAssetTier != null) {
                host.meshes.updateTierLimits(baseAssetTier)
            }
        }
        val actual = host.session.region.value?.name ?: "<none>"
        val sceneSize = host.session.scene.snapshot().size
        val residency = runCatching { snapshotResidency() }.getOrNull()
        val capsSettled = host.session.capabilitiesSettled.value
        val meshRequestedCount = if (expectedMeshIds != null && localGrid != null) {
            val requestedMeshes = localGrid.meshRequests.toHashSet()
            expectedMeshIds.count { it in requestedMeshes }
        } else {
            -1
        }
        val texRequestedCount = if (expectedTexIds != null && localGrid != null) {
            val requestedTextures = localGrid.textureRequests.toHashSet()
            expectedTexIds.count { it in requestedTextures }
        } else {
            -1
        }
        val missingPrimTextureCount = if (expectedTexIds != null && texRequestedCount >= 0) {
            (expectedTexIds.size - texRequestedCount).coerceAtLeast(0)
        } else {
            -1
        }
        val poolStats = runCatching { host.sharedRenderPool.stats() }.getOrNull()
        val frameInfo = frameDiagnostics()
        val abortReason = if (lastEvaluation.status == RegionSettlePolicy.Status.STALLED) {
            "Stalled waiting to settle"
        } else {
            "Timed out waiting to settle"
        }
        android.util.Log.i(
            "PssSoakSuite",
            "settle-timeout reason=${lastEvaluation.status} expected=$expectedRegionName actual=$actual " +
                "effectiveTimeoutMs=${settlePolicy.effectiveTimeoutMs} elapsedMs=${lastEvaluation.elapsedMs} " +
                "idleMs=${lastEvaluation.idleMs} missingPrimTextures=$missingPrimTextureCount " +
                "sceneSize=$sceneSize/$minSceneSize residency=$residency " +
                "capsSettled=$capsSettled regionMeshRequested=$meshRequestedCount/${expectedMeshIds?.size ?: -1} " +
                "regionTexRequested=$texRequestedCount/${expectedTexIds?.size ?: -1} " +
                "totalTex=${localGrid?.textureRequests?.size ?: -1} " +
                "totalMesh=${localGrid?.meshRequests?.size ?: -1} " +
                "sharedRenderPoolStats=$poolStats " +
                frameInfo,
        )
        fail(
            "$abortReason in $expectedRegionName " +
                "(reason=${lastEvaluation.status}, effectiveTimeoutMs=${settlePolicy.effectiveTimeoutMs}, " +
                "elapsedMs=${lastEvaluation.elapsedMs}, idleMs=${lastEvaluation.idleMs}, " +
                "missingPrimTextures=$missingPrimTextureCount, actual=$actual, " +
                "sceneSize=$sceneSize/$minSceneSize, residency=$residency, " +
                "capsSettled=$capsSettled, regionMeshRequested=$meshRequestedCount/${expectedMeshIds?.size ?: -1}, " +
                "regionTexRequested=$texRequestedCount/${expectedTexIds?.size ?: -1}, " +
                "totalTex=${localGrid?.textureRequests?.size ?: -1}, " +
                "totalMesh=${localGrid?.meshRequests?.size ?: -1}, " +
                "sharedRenderPoolStats=$poolStats, $frameInfo)",
        )
    }

    private fun awaitCondition(
        timeoutMs: Long,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(50L)
        }
        return predicate()
    }

    private fun waitForTrimDrained(
        snapshotResidency: () -> RendererMemoryResidency,
        timeoutMs: Long = 10_000L,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!snapshotResidency().pendingTrim) {
                Thread.sleep(250L)
                return
            }
            Thread.sleep(50L)
        }
        assertFalse("Timed out waiting for renderer drainPendingTrim()", snapshotResidency().pendingTrim)
    }

    private fun requestGcAndSettle() {
        Runtime.getRuntime().gc()
        Thread.sleep(200L)
    }

    private fun captureMemorySample(
        label: String,
        cycleIndex: Int,
        host: ViewerHost,
        residency: RendererMemoryResidency,
    ): PssMemorySample {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val graphicsKb = memInfo.getMemoryStat("summary.graphics")?.toIntOrNull() ?: 0
        val sharedBytes = host.sharedRenderPool.texturePoolBytes + host.sharedRenderPool.geometryPoolBytes
        return PssMemorySample(
            label = label,
            cycleIndex = cycleIndex,
            dalvikPssKb = memInfo.dalvikPss,
            nativePssKb = memInfo.nativePss,
            graphicsPssKb = graphicsKb,
            totalPssKb = memInfo.totalPss,
            gpuTextureBytes = residency.gpuTextureBytes,
            gpuGeometryBytes = residency.gpuGeometryBytes,
            sharedPoolBytes = sharedBytes,
            activeDrawnCount = residency.drawnCount,
            timestampMs = System.currentTimeMillis(),
        )
    }

    private fun emitSoakReport(
        context: Context,
        backendName: String,
        report: MemorySoakReport,
        fileNamePrefix: String = "multi-teleport-pss-soak-report",
    ) {
        val json = report.toJson()
        val fileName = "$fileNamePrefix-$backendName.json"

        val additionalDir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        if (!additionalDir.isNullOrBlank()) {
            val _ = runCatching {
                val dir = File(additionalDir)
                val _ = dir.mkdirs()
                File(dir, fileName).writeText(json, Charsets.UTF_8)
            }
        }
        val _ = runCatching {
            val fallbackDir = File(context.filesDir, "soak_reports")
            val _ = fallbackDir.mkdirs()
            File(fallbackDir, fileName).writeText(json, Charsets.UTF_8)
        }

        Log.i(
            LOG_TAG,
            "backend=$backendName passed=${report.plateauEvaluation.passed} " +
                "peakTotalPssKb=${report.plateauEvaluation.peakTotalPssKb} " +
                "slopeKbPerCycle=${report.plateauEvaluation.slopeKbPerCycle} " +
                "medianGrowthKb=${report.plateauEvaluation.medianGrowthKb}",
        )
        println("PSS_SOAK_REPORT[$backendName]: $json")
    }

    companion object {
        private const val LOG_TAG = "PssSoakSuite"
        private const val TEST_SURFACE_SIZE_PX = 512
        private const val TELEPORT_COUNT = 10
        private const val WARMUP_CYCLES = 2
        internal const val SOAK_TEXTURE_SIZE_PX = 512
        internal const val SOAK_PRIM_TEXTURES_PER_REGION = 24
        private const val SOAK_TERRAIN_TEXTURES_PER_REGION = 4
        private const val MAX_SOAK_PRIM_TEXTURES_PER_REGION = 56
        private const val SCENARIO_CLOSE_TIMEOUT_MS = 15_000L
        internal const val ARG_BASELINE_CAPTURE_MODE = BaselineCaptureGate.ARG_BASELINE_CAPTURE_MODE

        internal fun isBaselineCaptureModeEnabled(): Boolean = BaselineCaptureGate.parseBaselineCaptureMode(
            InstrumentationRegistry.getArguments().getString(ARG_BASELINE_CAPTURE_MODE),
        )

        /**
         * Computes uncompressed RGBA8 texture bytes for a single canonical region using
         * the tier's exact `textureBudgetPerRegion`, mixed `textureDimensions`, 4 terrain
         * textures at `baseTextureDimension`, and optional sculpt texture.
         */
        internal fun canonicalRegionUncompressedTextureBytes(tier: CanonicalWorkloadTier): Long {
            val dims = tier.textureDimensions
            var total = 0L
            for (slot in 0 until tier.textureBudgetPerRegion) {
                val dim = dims[slot % dims.size].toLong()
                total += dim * dim * 4L
            }
            val baseDim = tier.baseTextureDimension.toLong()
            total += SOAK_TERRAIN_TEXTURES_PER_REGION.toLong() * baseDim * baseDim * 4L
            if (tier.sculptCount > 0) {
                total += baseDim * baseDim * 4L
            }
            return total
        }

        /**
         * Scales the number of cross-region teleports so cumulative uncompressed RGBA8 textures
         * across `teleportCount + 1` canonical regions strictly exceed [gpuTextureBudgetBytes]
         * without overriding canonical per-region texture counts or dimensions.
         */
        internal fun resolveSoakTeleportCount(
            gpuTextureBudgetBytes: Long,
            tier: CanonicalWorkloadTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID),
        ): Int {
            val perRegionBytes = canonicalRegionUncompressedTextureBytes(tier)
            if (perRegionBytes <= 0L) return TELEPORT_COUNT
            val requiredVisitedRegions = (gpuTextureBudgetBytes / perRegionBytes) + 1L
            return maxOf(TELEPORT_COUNT, (requiredVisitedRegions - 1L).toInt())
        }

        /**
         * `TRIM_MEMORY_UI_HIDDEN` maps to [app.linkpoint.core.MemoryTrimTier.AGGRESSIVE] on [DeviceTier.CONSTRAINED]
         * and [app.linkpoint.core.MemoryTrimTier.NORMAL] on [DeviceTier.STANDARD]/[DeviceTier.HIGH_END];
         * every mapped tier trims GPU/shared cache residency and must reduce tracked cache bytes.
         */
        internal fun expectsUiHiddenCacheDrop(deviceTier: DeviceTier): Boolean = mapTrimMemoryLevel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, deviceTier) != null
    }
}
