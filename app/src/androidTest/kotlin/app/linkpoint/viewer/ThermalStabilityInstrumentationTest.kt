package app.linkpoint.viewer

import android.Manifest
import android.app.GameManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Display
import android.view.SurfaceHolder
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.GameModeBridge
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.ThermalHeadroomPoller
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.runBoundedCloseAction
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sin

/**
 * On-device thermal stability and telemetry export instrumentation suite.
 *
 * Exercises real [DevicePowerDisplayMonitor] (`PowerManager.currentThermalStatus`,
 * `PowerManager.getThermalHeadroom(10)`, `DisplayManager`, `BatteryManager`, `GameManager`),
 * [ThermalHeadroomPoller], [GameModeBridge], [SharedFramePacingCoordinator],
 * [AdaptiveFrameGovernor], and live [WorldRenderer] (Filament) / [GlesWorldRenderer] (GLES)
 * render loops against [AndroidLoopbackMultiRegionGrid].
 *
 * Supports live hardware thermal sensor reads on physical devices and deterministic thermal step
 * injection on GMD emulators (`pixel6Api34Atd` with `swiftshader_indirect`), writes both the
 * thermal stability summary JSON and captured [SceneDiagnosticsSnapshot] JSON files into
 * `additionalTestOutputDir`, and validates tier step-down, ADPF `preferPowerEfficiency` toggles,
 * and bounded oscillation.
 */
@RunWith(AndroidJUnit4::class)
class ThermalStabilityInstrumentationTest {

    @get:Rule
    val grantNotificationPermissionRule: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            GrantPermissionRule.grant()
        }

    @Test
    fun devicePowerDisplayMonitorLifecycleAndPlatformBridgesOnAndroid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val powerManager = context.getSystemService(PowerManager::class.java)
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)

        // 1. Live PowerManager.currentThermalStatus and PowerManager.getThermalHeadroom(10) reads.
        val liveThermalStatus = runCatching {
            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        assertTrue("Expected non-negative thermal status, got $liveThermalStatus", liveThermalStatus >= PowerManager.THERMAL_STATUS_NONE)

        val poller = ThermalHeadroomPoller(
            sdkInt = Build.VERSION.SDK_INT,
            headroomProvider = { forecastSeconds ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    powerManager?.getThermalHeadroom(forecastSeconds)
                } else {
                    null
                }
            },
        )
        val polledHeadroom = poller.poll()
        if (polledHeadroom != null) {
            assertTrue("Sanitized thermal headroom must be finite and >= 0f", polledHeadroom.isFinite() && polledHeadroom >= 0f)
        }

        // 2. Live GameModeBridge query & state reporting without crashing on API 34.
        val gameManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { context.getSystemService(GameManager::class.java) }.getOrNull()
        } else {
            null
        }
        val gameModeBridge = GameModeBridge(
            sdkInt = Build.VERSION.SDK_INT,
            platformModeProvider = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) gameManager?.gameMode else null
            },
            platformStateReporter = { _, _ -> },
        )
        assertNotNull(gameModeBridge.queryGameMode())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(gameModeBridge.reportGameState(isLoading = true, interactive = false))
            assertFalse("Duplicate game state report should be deduplicated", gameModeBridge.reportGameState(isLoading = true, interactive = false))
            assertTrue(gameModeBridge.reportGameState(isLoading = false, interactive = true))
        }

        // 3. Real DevicePowerDisplayMonitor lifecycle registration (start -> refresh -> override -> stop).
        val monitor = DevicePowerDisplayMonitor(context)
        try {
            monitor.start(defaultDisplay)
            monitor.refresh(displayOverride = defaultDisplay)
            monitor.reportGameState(isLoading = true, interactive = false)
            monitor.reportGameState(isLoading = false, interactive = true)
            monitor.updateAppBatterySaver(true)
            assertTrue(monitor.telemetry.value.powerState.appBatterySaver)
            monitor.updateAppBatterySaver(false)
            assertFalse(monitor.telemetry.value.powerState.appBatterySaver)

            // 4. Verify thermal override propagation and reset on real DevicePowerDisplayMonitor.
            monitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(
                    thermalHeadroom = 0.96f,
                    thermalThrottling = true,
                    isSevereThermal = true,
                ),
            )
            assertTrue(monitor.telemetry.value.powerState.thermalThrottling)
            monitor.setThermalOverrideForTesting(null)
            monitor.refresh(displayOverride = defaultDisplay)
        } finally {
            monitor.setThermalOverrideForTesting(null)
            monitor.stop()
        }
    }

    @Test
    fun filamentThermalStabilityAndDiagnosticsExport() {
        runLiveBackendThermalStability(backendName = "filament", useGles = false)
    }

    @Test
    fun glesThermalStabilityAndDiagnosticsExport() {
        runLiveBackendThermalStability(backendName = "gles", useGles = true)
    }

    private fun runLiveBackendThermalStability(
        backendName: String,
        useGles: Boolean,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp application instance", context is LinkpointApp)
        val app = context as LinkpointApp
        val host = app.host

        // Stage progress markers & wedge watchdog modeled on MultiTeleportPssSoakInstrumentationTest.
        val currentStage = AtomicReference("start")
        val stageSinceMs = AtomicLong(System.currentTimeMillis())
        fun markStage(stage: String) {
            currentStage.set(stage)
            stageSinceMs.set(System.currentTimeMillis())
            Log.i(LOG_TAG, "stage[$backendName]: $stage")
            val _ = runCatching {
                val dir = resolveOutputDir(context)
                val _ = dir.mkdirs()
                File(dir, "thermal-stability-progress-$backendName.txt")
                    .appendText("$stage\n", Charsets.UTF_8)
            }
        }
        markStage("start")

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
                Log.i(LOG_TAG, "watchdog[$backendName]: stage=${currentStage.get()} ageMs=$stageAgeMs")
                val dumpThresholdMs = if (currentStage.get() == "teardown" || currentStage.get() == "scenario-close") 8_000L else 12_000L
                if (stageAgeMs > dumpThresholdMs) {
                    val mainThread = Looper.getMainLooper().thread
                    Log.e(LOG_TAG, "wedge-watchdog[$backendName]: stage=${currentStage.get()} ageMs=$stageAgeMs main state=${mainThread.state}")
                    for (frame in mainThread.stackTrace.take(24)) {
                        Log.e(LOG_TAG, "wedge-watchdog[$backendName]:   at $frame")
                    }
                }
            }
        }
        watchdog.isDaemon = true
        watchdog.name = "thermal-stability-watchdog-$backendName"
        watchdog.start()

        val profile = MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = host.prefs.vramBudgetMb,
            deviceTier = DeviceTier.STANDARD,
        )
        val localGrid = AndroidLoopbackMultiRegionGrid(
            regionCount = 2,
            textureSizePx = SCENE_TEXTURE_SIZE_PX,
            extraPrimCount = SCENE_EXTRA_PRIM_COUNT,
        ).start()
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

        fun runOnMainBounded(
            label: String,
            timeoutSeconds: Long = 20L,
            block: () -> Unit,
        ) {
            val latch = CountDownLatch(1)
            val err = AtomicReference<Throwable?>()
            val _ = Handler(Looper.getMainLooper()).post {
                try {
                    block()
                } catch (t: Throwable) {
                    err.set(t)
                } finally {
                    latch.countDown()
                }
            }
            if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
                // Capture where the main thread actually is before
                // failing: the stage watchdog previously dumped after 25s,
                // past this 20s bound, so a wedge here previously
                // left no stack (and no backend) in the report.
                val mainThread = Looper.getMainLooper().thread
                val stack = mainThread.stackTrace.take(24)
                    .joinToString(separator = "\n") { frame -> "  at $frame" }
                throw AssertionError(
                    "Main thread wedged >${timeoutSeconds}s during $label " +
                        "at stage ${currentStage.get()} [$backendName] " +
                        "main state=${mainThread.state}\n$stack",
                )
            }
            err.get()?.let { throw AssertionError("Error during $label", it) }
        }

        try {
            if (host.session.state.value != ConnectionState.DISCONNECTED) {
                host.logout()
                val _ = awaitCondition(timeoutMs = 3_000L) {
                    host.session.state.value == ConnectionState.DISCONNECTED
                }
            }

            val scenario = ActivityScenario.launch(MainActivity::class.java)
            try {
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                val attachError = AtomicReference<Throwable?>()
                val surfaceAttached = CountDownLatch(1)
                val surfaceReady = CountDownLatch(1)
                val surfaceReadyCallbackRef = AtomicReference<Pair<SurfaceHolder, SurfaceHolder.Callback>?>(null)

                scenario.onActivity { activity ->
                    try {
                        val surfaceView = WorldSurfaceView(activity).apply {
                            layoutParams = ViewGroup.LayoutParams(512, 512)
                        }
                        val holder = surfaceView.holder
                        val readyCallback = object : SurfaceHolder.Callback {
                            override fun surfaceCreated(h: SurfaceHolder) {
                                surfaceReady.countDown()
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
                        activity.setContentView(surfaceView)
                        if (holder.surface?.isValid == true) {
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
                                deviceTier = DeviceTier.STANDARD,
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
                                requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
                                memoryBudgetProfile = profile,
                                deviceTier = DeviceTier.STANDARD,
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

                try {
                    host.login(
                        grid = Grid("thermal", "Thermal Mock Grid", localGrid.loginUrl),
                        name = "Thermal Resident",
                        password = "pw",
                        remember = false,
                        start = "last",
                        mfaToken = "",
                        tosAccepted = true,
                    )
                    markStage("login-dispatched")
                    assertTrue(
                        "Timed out connecting to loopback grid (state=${host.session.state.value})",
                        awaitCondition(timeoutMs = 20_000L) {
                            host.session.state.value == ConnectionState.CONNECTED &&
                                host.session.region.value != null
                        },
                    )
                    markStage("connected")
                    fun applyThermalOverride(override: DevicePowerDisplayMonitor.ThermalSensorOverride?) {
                        runOnMainBounded("setThermalOverride") {
                            if (useGles) {
                                glesRenderer?.setThermalOverrideForTesting(override)
                            } else {
                                filamentRenderer?.setThermalOverrideForTesting(override)
                            }
                        }
                    }

                    fun orbitCameraAndCaptureSnapshot(
                        orbitStepIndex: Int? = null,
                    ): SceneDiagnosticsSnapshot {
                        val ref = AtomicReference<SceneDiagnosticsSnapshot>()
                        runOnMainBounded("captureSceneDiagnostics") {
                            if (orbitStepIndex != null) {
                                val pitchDelta = (sin(orbitStepIndex * 0.4) * CAMERA_ORBIT_PITCH_AMPLITUDE_RAD).toFloat()
                                if (useGles) {
                                    glesRenderer!!.cameraRig.orbit(CAMERA_ORBIT_YAW_STEP_RAD, pitchDelta)
                                } else {
                                    filamentRenderer!!.cameraRig.orbit(CAMERA_ORBIT_YAW_STEP_RAD, pitchDelta)
                                }
                            }
                            val snap = if (useGles) {
                                glesRenderer!!.captureSceneDiagnostics(
                                    includeMeshIntegrityCheck = false,
                                    includeAllRegionObjects = false,
                                )
                            } else {
                                filamentRenderer!!.captureSceneDiagnostics(
                                    includeMeshIntegrityCheck = false,
                                    includeAllRegionObjects = false,
                                )
                            }
                            ref.set(snap)
                        }
                        return ref.get()
                    }

                    // Wait for populated region objects to arrive and initial frames to pump on the live render loop.
                    val populated = awaitCondition(timeoutMs = 8_000L) {
                        orbitCameraAndCaptureSnapshot().regionObjectCount >= MIN_POPULATED_REGION_OBJECTS
                    }
                    assertTrue(
                        "[$backendName] Timed out waiting for populated scene objects (>= $MIN_POPULATED_REGION_OBJECTS)",
                        populated,
                    )
                    Thread.sleep(600L)

                    val powerManager = context.getSystemService(PowerManager::class.java)
                    val osBatterySaverActive = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
                    val phases = listOf(
                        ThermalPhaseSpec(
                            name = "nominal",
                            override = DevicePowerDisplayMonitor.ThermalSensorOverride(
                                thermalHeadroom = 0.25f,
                                thermalThrottling = false,
                                isSevereThermal = false,
                            ),
                            expectedPressure = "NONE",
                            expectedHeadroomTier = "NORMAL",
                            expectedPreferPowerEfficiency = osBatterySaverActive,
                            allowedFinalBudgetTiers = setOf(BudgetTier.FULL.name),
                            maxEmaFrameTimeMs = if (useGles) 120f else 140f,
                            maxEmaToTargetRatio = if (useGles) 7.5f else 8.5f,
                            maxDroppedFrameRatio = 0.90f,
                            maxGpuOverloadedRatio = 0.65f,
                        ),
                        ThermalPhaseSpec(
                            name = "elevated",
                            override = DevicePowerDisplayMonitor.ThermalSensorOverride(
                                thermalHeadroom = 0.82f,
                                thermalThrottling = false,
                                isSevereThermal = false,
                            ),
                            expectedPressure = "ELEVATED",
                            expectedHeadroomTier = "PRE_THROTTLE",
                            expectedPreferPowerEfficiency = true,
                            allowedFinalBudgetTiers = setOf(BudgetTier.BALANCED.name, BudgetTier.CONSERVE.name),
                            maxEmaFrameTimeMs = if (useGles) 130f else 150f,
                            maxEmaToTargetRatio = if (useGles) 8.0f else 9.0f,
                            maxDroppedFrameRatio = 0.92f,
                            maxGpuOverloadedRatio = 0.80f,
                        ),
                        ThermalPhaseSpec(
                            name = "throttling",
                            override = DevicePowerDisplayMonitor.ThermalSensorOverride(
                                thermalHeadroom = 0.96f,
                                thermalThrottling = true,
                                isSevereThermal = true,
                            ),
                            expectedPressure = "THROTTLING",
                            expectedHeadroomTier = "THROTTLED",
                            expectedPreferPowerEfficiency = true,
                            allowedFinalBudgetTiers = setOf(BudgetTier.CONSERVE.name),
                            maxEmaFrameTimeMs = if (useGles) 150f else 170f,
                            maxEmaToTargetRatio = if (useGles) 5.0f else 5.5f,
                            maxDroppedFrameRatio = 0.95f,
                            maxGpuOverloadedRatio = 0.85f,
                        ),
                        ThermalPhaseSpec(
                            name = "recovery",
                            override = DevicePowerDisplayMonitor.ThermalSensorOverride(
                                thermalHeadroom = 0.20f,
                                thermalThrottling = false,
                                isSevereThermal = false,
                            ),
                            expectedPressure = "NONE",
                            expectedHeadroomTier = "NORMAL",
                            expectedPreferPowerEfficiency = osBatterySaverActive,
                            allowedFinalBudgetTiers = setOf(BudgetTier.FULL.name),
                            maxEmaFrameTimeMs = if (useGles) 120f else 140f,
                            maxEmaToTargetRatio = if (useGles) 7.5f else 8.5f,
                            maxDroppedFrameRatio = 0.90f,
                            maxGpuOverloadedRatio = 0.65f,
                        ),
                    )

                    val phaseSummaries = ArrayList<ThermalPhaseSummary>(phases.size)
                    val observedTierSequence = ArrayList<String>()

                    for (phase in phases) {
                        markStage("phase-${phase.name}")
                        applyThermalOverride(phase.override)

                        // Wait until the live render loop syncs the injected thermal phase (bounded for SwiftShader).
                        val synced = awaitCondition(timeoutMs = 8_000L) {
                            val tg = orbitCameraAndCaptureSnapshot().thermalGovernor
                            tg != null &&
                                tg.thermalPressure == phase.expectedPressure &&
                                tg.thermalHeadroomTier == phase.expectedHeadroomTier &&
                                tg.preferPowerEfficiency == phase.expectedPreferPowerEfficiency
                        }
                        assertTrue(
                            "[$backendName] Phase ${phase.name} did not sync expected thermal state in live render loop",
                            synced,
                        )

                        // Sustained 5s-10s dwell with continuous cameraRig orbit and >= 20 live samples.
                        val sampleTiers = ArrayList<String>(SAMPLES_PER_PHASE)
                        val p95Samples = ArrayList<Float>(SAMPLES_PER_PHASE)
                        val droppedRatioSamples = ArrayList<Float>(SAMPLES_PER_PHASE)
                        var gpuOverloadedCount = 0
                        var lastSnapshot: SceneDiagnosticsSnapshot? = null
                        val dwellStartMs = System.currentTimeMillis()
                        repeat(SAMPLES_PER_PHASE) { sampleIdx ->
                            if (sampleIdx > 0) Thread.sleep(PHASE_SAMPLE_INTERVAL_MS)
                            val snap = orbitCameraAndCaptureSnapshot(orbitStepIndex = sampleIdx)
                            lastSnapshot = snap
                            val tg = requireNotNull(snap.thermalGovernor) {
                                "[$backendName] Expected thermalGovernor in SceneDiagnosticsSnapshot"
                            }
                            sampleTiers += tg.budgetTier
                            observedTierSequence += tg.budgetTier
                            if (tg.gpuOverloaded) {
                                gpuOverloadedCount++
                            }
                            snap.frameTelemetry?.let { ft ->
                                if (ft.p95FrameMs.isFinite() && ft.p95FrameMs >= 0f) {
                                    p95Samples += ft.p95FrameMs
                                }
                                val ratio = if (ft.sampleCount > 0) {
                                    (ft.jankFrames.toFloat() / ft.sampleCount.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    (ft.jankPercent / 100f).coerceIn(0f, 1f)
                                }
                                if (ratio.isFinite()) {
                                    droppedRatioSamples += ratio
                                }
                            }
                        }
                        val dwellDurationMs = (System.currentTimeMillis() - dwellStartMs).coerceAtLeast(0L)
                        val sampleCount = sampleTiers.size
                        val p95FrameMs = if (p95Samples.isNotEmpty()) {
                            p95Samples.sorted()[p95Samples.size / 2]
                        } else {
                            0f
                        }
                        val droppedFrameRatio = if (droppedRatioSamples.isNotEmpty()) {
                            (droppedRatioSamples.sum() / droppedRatioSamples.size.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val gpuOverloadedRatio = if (sampleCount > 0) {
                            (gpuOverloadedCount.toFloat() / sampleCount.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }

                        val finalSnap = requireNotNull(lastSnapshot)
                        val finalTg = requireNotNull(finalSnap.thermalGovernor)
                        val diagnosticsJson = SceneDiagnosticsFormatter.toJson(finalSnap, prettyPrint = false)
                        val diagnosticsFileName = "thermal-stability-diagnostics-$backendName-${phase.name}.json"
                        writeArtifactFile(context, diagnosticsFileName, diagnosticsJson)

                        // Validate exported SceneDiagnostics JSON schema immediately.
                        val parsedTg = Json.parseToJsonElement(diagnosticsJson).jsonObject["thermalGovernor"]!!.jsonObject
                        assertEquals(finalTg.budgetTier, parsedTg["budgetTier"]!!.jsonPrimitive.content)
                        assertEquals(phase.expectedPressure, parsedTg["thermalPressure"]!!.jsonPrimitive.content)
                        assertEquals(phase.expectedHeadroomTier, parsedTg["thermalHeadroomTier"]!!.jsonPrimitive.content)
                        assertEquals(
                            phase.expectedPreferPowerEfficiency.toString(),
                            parsedTg["preferPowerEfficiency"]!!.jsonPrimitive.content,
                        )

                        assertTrue(
                            "[$backendName] Phase ${phase.name} collected $sampleCount samples, expected >= $MIN_SAMPLES_PER_PHASE",
                            sampleCount >= MIN_SAMPLES_PER_PHASE,
                        )
                        assertTrue(
                            "[$backendName] Phase ${phase.name} dwell ${dwellDurationMs}ms was shorter than ${MIN_PHASE_DWELL_MS}ms",
                            dwellDurationMs >= MIN_PHASE_DWELL_MS,
                        )
                        assertTrue(
                            "[$backendName] Phase ${phase.name} final budgetTier=${finalTg.budgetTier} not in ${phase.allowedFinalBudgetTiers} (tiers=$sampleTiers)",
                            finalTg.budgetTier in phase.allowedFinalBudgetTiers,
                        )
                        if (phase.name == "throttling") {
                            assertTrue(
                                "[$backendName] Throttling phase must hold CONSERVE across dwell (tiers=$sampleTiers)",
                                sampleTiers.all { it == BudgetTier.CONSERVE.name },
                            )
                        }
                        assertTrue(
                            "[$backendName] Phase ${phase.name} emaFrameTimeMs=${finalTg.emaFrameTimeMs} exceeded budget ${phase.maxEmaFrameTimeMs}",
                            finalTg.emaFrameTimeMs.isFinite() && finalTg.emaFrameTimeMs <= phase.maxEmaFrameTimeMs,
                        )
                        val emaToTargetRatio = if (finalTg.targetFrameTimeMs > 0f) {
                            finalTg.emaFrameTimeMs / finalTg.targetFrameTimeMs
                        } else {
                            Float.POSITIVE_INFINITY
                        }
                        assertTrue(
                            "[$backendName] Phase ${phase.name} ema/target ratio=$emaToTargetRatio exceeded budget ${phase.maxEmaToTargetRatio}",
                            emaToTargetRatio.isFinite() && emaToTargetRatio <= phase.maxEmaToTargetRatio,
                        )
                        assertTrue(
                            "[$backendName] Phase ${phase.name} droppedFrameRatio=$droppedFrameRatio exceeded budget ${phase.maxDroppedFrameRatio}",
                            droppedFrameRatio <= phase.maxDroppedFrameRatio,
                        )
                        assertTrue(
                            "[$backendName] Phase ${phase.name} gpuOverloadedRatio=$gpuOverloadedRatio exceeded budget ${phase.maxGpuOverloadedRatio}",
                            gpuOverloadedRatio <= phase.maxGpuOverloadedRatio,
                        )

                        phaseSummaries += ThermalPhaseSummary(
                            phase = phase.name,
                            sampleCount = sampleCount,
                            dwellDurationMs = dwellDurationMs,
                            budgetTier = finalTg.budgetTier,
                            emaFrameTimeMs = finalTg.emaFrameTimeMs,
                            targetFrameTimeMs = finalTg.targetFrameTimeMs,
                            p95FrameMs = p95FrameMs,
                            droppedFrameRatio = droppedFrameRatio,
                            gpuOverloadedRatio = gpuOverloadedRatio,
                            thermalPressure = finalTg.thermalPressure,
                            thermalHeadroom = finalTg.thermalHeadroom,
                            thermalHeadroomTier = finalTg.thermalHeadroomTier,
                            effectiveBatterySaver = finalTg.effectiveBatterySaver,
                            androidGameMode = finalTg.androidGameMode,
                            preferPowerEfficiency = finalTg.preferPowerEfficiency,
                            gpuOverloaded = finalTg.gpuOverloaded,
                            diagnosticsArtifact = diagnosticsFileName,
                            sampledBudgetTiers = sampleTiers,
                        )
                    }

                    // Restore live hardware sensor reads and confirm snapshot capture remains healthy.
                    markStage("restore-live-sensors")
                    applyThermalOverride(null)
                    val liveSnapshot = orbitCameraAndCaptureSnapshot()
                    assertNotNull("Live sensor snapshot must include thermalGovernor", liveSnapshot.thermalGovernor)

                    val oscillationCount = countTierTransitions(observedTierSequence)
                    val passed = oscillationCount <= MAX_LIVE_OSCILLATIONS

                    val report = ThermalStabilityReport(
                        schemaVersion = REPORT_SCHEMA_VERSION,
                        suiteName = "ThermalStabilityInstrumentationTest",
                        backend = backendName,
                        deviceSdkInt = Build.VERSION.SDK_INT,
                        phases = phaseSummaries,
                        oscillationCount = oscillationCount,
                        maxAllowedOscillations = MAX_LIVE_OSCILLATIONS,
                        passed = passed,
                    )
                    val reportJson = reportJsonEncoder.encodeToString(report)
                    markStage("report-emitted")
                    writeArtifactFile(context, "thermal-stability-report-$backendName.json", reportJson)
                    Log.i(LOG_TAG, "THERMAL_STABILITY_REPORT[$backendName]: passed=$passed oscillations=$oscillationCount")

                    assertTrue(
                        "[$backendName] Live tier oscillation count $oscillationCount exceeded max $MAX_LIVE_OSCILLATIONS (tiers=$observedTierSequence)",
                        oscillationCount <= MAX_LIVE_OSCILLATIONS,
                    )
                    assertTrue("[$backendName] Thermal stability report did not pass: $reportJson", passed)
                } catch (t: Throwable) {
                    Log.e(LOG_TAG, "thermal-failure[$backendName] stage=${currentStage.get()}: $t")
                    throw t
                } finally {
                    markStage("teardown")
                    val teardownHandler = Handler(Looper.getMainLooper())
                    val stopLatch = CountDownLatch(1)
                    val _ = teardownHandler.post {
                        try {
                            surfaceReadyCallbackRef.getAndSet(null)?.let { (holder, callback) ->
                                holder.removeCallback(callback)
                            }
                            stopActiveRenderersOnMainThread()
                        } finally {
                            stopLatch.countDown()
                        }
                    }
                    val _ = stopLatch.await(5, TimeUnit.SECONDS)
                    if (host.session.state.value != ConnectionState.DISCONNECTED) {
                        val _ = runCatching { host.logout() }
                        val _ = awaitCondition(timeoutMs = 3_000L) {
                            host.session.state.value == ConnectionState.DISCONNECTED
                        }
                    }
                    val teardownLatch = CountDownLatch(1)
                    val _ = teardownHandler.post {
                        try {
                            destroyActiveRenderersOnMainThread()
                        } finally {
                            teardownLatch.countDown()
                        }
                    }
                    val _ = teardownLatch.await(20, TimeUnit.SECONDS)
                    markStage("scenario-close")
                }
            } finally {
                val _ = runBoundedCloseAction(
                    timeoutMs = SCENARIO_CLOSE_TIMEOUT_MS,
                    threadName = "thermal-scenario-close-$backendName",
                    action = { scenario.close() },
                    onError = { err ->
                        Log.w(LOG_TAG, "scenario-close[$backendName]: error closing ActivityScenario", err)
                    },
                    onTimeout = {
                        Log.e(LOG_TAG, "scenario-close[$backendName]: ActivityScenario.close() timed out")
                    },
                )
            }
        } finally {
            if (filamentRenderer != null || glesRenderer != null) {
                val cleanupLatch = CountDownLatch(1)
                val _ = Handler(Looper.getMainLooper()).post {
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
            localGrid.close()
            watchdogStop.set(true)
            watchdog.interrupt()
        }
    }

    private fun countTierTransitions(samples: List<String>): Int {
        var count = 0
        for (i in 1 until samples.size) {
            if (samples[i] != samples[i - 1]) count++
        }
        return count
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

    private fun resolveOutputDir(context: Context): File {
        val additionalDir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        return if (!additionalDir.isNullOrBlank()) {
            File(additionalDir)
        } else {
            File(context.filesDir, "thermal_reports")
        }
    }

    private fun writeArtifactFile(
        context: Context,
        fileName: String,
        content: String,
    ) {
        val additionalDir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        if (!additionalDir.isNullOrBlank()) {
            val _ = runCatching {
                val dir = File(additionalDir)
                val _ = dir.mkdirs()
                File(dir, fileName).writeText(content, Charsets.UTF_8)
            }
        }
        val _ = runCatching {
            val fallbackDir = File(context.filesDir, "thermal_reports")
            val _ = fallbackDir.mkdirs()
            File(fallbackDir, fileName).writeText(content, Charsets.UTF_8)
        }
    }

    private data class ThermalPhaseSpec(
        val name: String,
        val override: DevicePowerDisplayMonitor.ThermalSensorOverride,
        val expectedPressure: String,
        val expectedHeadroomTier: String,
        val expectedPreferPowerEfficiency: Boolean,
        val allowedFinalBudgetTiers: Set<String>,
        val maxEmaFrameTimeMs: Float,
        val maxEmaToTargetRatio: Float,
        val maxDroppedFrameRatio: Float,
        val maxGpuOverloadedRatio: Float,
    )

    @Serializable
    private data class ThermalPhaseSummary(
        val phase: String,
        val sampleCount: Int,
        val dwellDurationMs: Long,
        val budgetTier: String,
        val emaFrameTimeMs: Float,
        val targetFrameTimeMs: Float,
        val p95FrameMs: Float,
        val droppedFrameRatio: Float,
        val gpuOverloadedRatio: Float,
        val thermalPressure: String,
        val thermalHeadroom: Float?,
        val thermalHeadroomTier: String,
        val effectiveBatterySaver: Boolean,
        val androidGameMode: String,
        val preferPowerEfficiency: Boolean,
        val gpuOverloaded: Boolean,
        val diagnosticsArtifact: String,
        val sampledBudgetTiers: List<String>,
    )

    @Serializable
    private data class ThermalStabilityReport(
        val schemaVersion: Int,
        val suiteName: String,
        val backend: String,
        val deviceSdkInt: Int,
        val phases: List<ThermalPhaseSummary>,
        val oscillationCount: Int,
        val maxAllowedOscillations: Int,
        val passed: Boolean,
    )

    companion object {
        private const val LOG_TAG = "ThermalStabilitySuite"
        private const val REPORT_SCHEMA_VERSION = 2
        private const val SCENE_TEXTURE_SIZE_PX = 128
        private const val SCENE_EXTRA_PRIM_COUNT = 18
        private const val MIN_POPULATED_REGION_OBJECTS = 12
        private const val SAMPLES_PER_PHASE = 24
        private const val MIN_SAMPLES_PER_PHASE = 20
        private const val PHASE_SAMPLE_INTERVAL_MS = 250L
        private const val MIN_PHASE_DWELL_MS = 5_000L
        private const val CAMERA_ORBIT_YAW_STEP_RAD = 0.22f
        private const val CAMERA_ORBIT_PITCH_AMPLITUDE_RAD = 0.015f
        private const val MAX_LIVE_OSCILLATIONS = 8
        private const val SCENARIO_CLOSE_TIMEOUT_MS = 15_000L

        private val reportJsonEncoder = Json {
            prettyPrint = true
            encodeDefaults = true
            explicitNulls = true
        }
    }
}
