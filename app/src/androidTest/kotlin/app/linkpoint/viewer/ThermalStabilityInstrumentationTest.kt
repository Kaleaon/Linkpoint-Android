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
import app.linkpoint.core.benchmark.CanonicalLoopbackEngine
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.ThermalHealthLevel
import app.linkpoint.viewer.net.ThermalPresetCoordinator
import app.linkpoint.viewer.net.ThermalStepDownReason
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GameModeBridge
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.ThermalHeadroomPoller
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.runBoundedCloseAction
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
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

            // 4. Deterministic on-device governor ramp fed by real DevicePowerDisplayMonitor telemetry.
            val rampResult = runDeterministicGovernorRamp(monitor)
            val ramp = rampResult.summary
            assertTrue("Expected FULL -> BALANCED -> CONSERVE step-down in ramp: $ramp", ramp.sawFullToBalanced && ramp.sawBalancedToConserve)
            assertTrue("Expected CONSERVE -> BALANCED -> FULL recovery in ramp: $ramp", ramp.sawConserveToBalanced && ramp.sawBalancedToFull)
            assertTrue("Expected ADPF preferPowerEfficiency to engage under thermal pressure", ramp.sawPreferPowerEfficiencyTrue)
            assertTrue("Expected ADPF preferPowerEfficiency to clear after thermal recovery", ramp.sawPreferPowerEfficiencyFalseAfterRecovery)
            assertTrue(
                "Governor ramp oscillation count ${ramp.oscillationCount} exceeded limit $MAX_RAMP_OSCILLATIONS",
                ramp.oscillationCount <= MAX_RAMP_OSCILLATIONS,
            )

            // 5. Feed real DevicePowerDisplayMonitor + AdaptiveFrameGovernor telemetry into
            // ThermalPresetCoordinator and CellularDataSaverPolicy.resolveRuntime.
            val presetSummary = runThermalPresetCoordinationSoak(
                nominalTelemetry = rampResult.nominalTelemetry,
                elevatedTelemetry = rampResult.elevatedTelemetry,
                throttlingTelemetry = rampResult.throttlingTelemetry,
                recoveryTelemetry = rampResult.recoveryTelemetry,
            )
            assertThermalPresetCoordinationSummary(presetSummary, suiteContext = "deterministic-bridge")
            val presetReportJson = presetSummary.toJson()
            writeArtifactFile(context, "thermal-preset-coordination-bridge-report.json", presetReportJson)
        } finally {
            monitor.setThermalOverrideForTesting(null)
            monitor.stop()
        }
    }

    @Test
    fun thermalPresetCoordinationAndCellularDataSaverSoakOnAndroid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val monitor = DevicePowerDisplayMonitor(context)
        try {
            monitor.start(defaultDisplay)
            monitor.refresh(displayOverride = defaultDisplay)
            val rampResult = runDeterministicGovernorRamp(monitor)
            val presetSummary = runThermalPresetCoordinationSoak(
                nominalTelemetry = rampResult.nominalTelemetry,
                elevatedTelemetry = rampResult.elevatedTelemetry,
                throttlingTelemetry = rampResult.throttlingTelemetry,
                recoveryTelemetry = rampResult.recoveryTelemetry,
            )
            assertThermalPresetCoordinationSummary(presetSummary, suiteContext = "standalone-soak")
            val reportJson = presetSummary.toJson()
            writeArtifactFile(context, "thermal-preset-coordination-soak-report.json", reportJson)
        } finally {
            monitor.setThermalOverrideForTesting(null)
            monitor.stop()
        }
    }

    @Test
    fun executionConfigPreservesRealisticEmulatorWorkloadAndStrictHardwarePacingGates() {
        val standardEmulator = resolveExecutionConfig(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
            totalDeviceRamBytes = 4L * 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EXECUTION_PROFILE_SOFTWARE_EMULATOR, standardEmulator.executionProfile)
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL, standardEmulator.soakClassification)
        assertEquals(ThermalSoakExecutionConfig.PACING_GATE_EMULATOR_FUNCTIONAL, standardEmulator.pacingGateMode)
        assertFalse(standardEmulator.enforceStrictHardwarePacingGate)
        assertFalse(standardEmulator.useFullViewport)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, standardEmulator.textureSizePx)
        assertEquals(null, standardEmulator.textureDimensionsOverride)
        assertTrue(
            "Expected emulator sampling window > 1400ms, got ${standardEmulator.phaseSamplingWindowMs}ms",
            standardEmulator.phaseSamplingWindowMs > 1_400L,
        )

        val constrainedEmulator = resolveExecutionConfig(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.CONSTRAINED,
            totalDeviceRamBytes = 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX, constrainedEmulator.textureSizePx)
        assertEquals(
            listOf(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX),
            constrainedEmulator.textureDimensionsOverride,
        )
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL, constrainedEmulator.soakClassification)
        assertFalse(constrainedEmulator.useFullViewport)
        assertTrue(constrainedEmulator.phaseSamplingWindowMs > 1_400L)

        val physicalDevice = resolveExecutionConfig(
            isSoftwareEmulator = false,
            detectedDeviceTier = DeviceTier.HIGH_END,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE, physicalDevice.executionProfile)
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE, physicalDevice.soakClassification)
        assertEquals(ThermalSoakExecutionConfig.PACING_GATE_PHYSICAL_STRICT, physicalDevice.pacingGateMode)
        assertTrue(physicalDevice.enforceStrictHardwarePacingGate)
        assertTrue(physicalDevice.useFullViewport)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, physicalDevice.textureSizePx)
        assertEquals(null, physicalDevice.textureDimensionsOverride)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_NOMINAL_MAX_PACING_RATIO, physicalDevice.nominalMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_ELEVATED_MAX_PACING_RATIO, physicalDevice.elevatedMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_THROTTLING_MAX_PACING_RATIO, physicalDevice.throttlingMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_RECOVERY_MAX_PACING_RATIO, physicalDevice.recoveryMaxPacingRatio)
    }

    @Test
    fun filamentThermalStabilityAndDiagnosticsExport() {
        runLiveBackendThermalStability(
            backendName = "filament",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
        )
    }

    @Test
    fun filamentVulkanThermalStabilityAndDiagnosticsExport() {
        requireOrAssumeHardwareVulkan("Filament Vulkan thermal stability test")
        runLiveBackendThermalStability(
            backendName = "filament-vulkan",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.VULKAN,
        )
    }

    @Test
    fun filamentRegionCrossingThermalStabilityAndDiagnosticsExport() {
        runLiveBackendThermalStability(
            backendName = "filament",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.OPENGL_ES,
            useRegionCrossing = true,
        )
    }

    @Test
    fun filamentVulkanRegionCrossingThermalStabilityAndDiagnosticsExport() {
        requireOrAssumeHardwareVulkan("Filament Vulkan region-crossing thermal stability test")
        runLiveBackendThermalStability(
            backendName = "filament-vulkan",
            useGles = false,
            requestedFilamentApi = FilamentBackendApi.VULKAN,
            useRegionCrossing = true,
        )
    }

    @Test
    fun glesRegionCrossingThermalStabilityAndDiagnosticsExport() {
        runLiveBackendThermalStability(
            backendName = "gles",
            useGles = true,
            useRegionCrossing = true,
        )
    }

    private fun requireOrAssumeHardwareVulkan(suiteLabel: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requireHardwareVulkan = isRequireHardwareVulkanEnabled()
        val isSoftwareEmulator = isSoftwareEmulatorBuild()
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
    fun liveThermalSoakConfigAndGridStrideBounds() {
        val disabled = LiveThermalSoakConfig.resolve(enableRaw = null)
        assertFalse(disabled.enabled)
        assertEquals(LiveThermalSoakConfig.DEFAULT_DURATION_SECONDS, disabled.durationSeconds)
        assertEquals(LiveThermalSoakConfig.DEFAULT_TEXTURE_SIZE_PX, disabled.textureSizePx)

        val enabled = LiveThermalSoakConfig.resolve(
            enableRaw = "true",
            durationSecondsRaw = "210",
            teleportIntervalSecondsRaw = "40",
            sampleIntervalMsRaw = "1000",
        )
        assertTrue(enabled.enabled)
        assertEquals(210, enabled.durationSeconds)
        assertEquals(40, enabled.teleportIntervalSeconds)
        assertEquals(1_000L, enabled.sampleIntervalMs)

        val teleportChurnTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val defaultGrid = AndroidLoopbackMultiRegionGrid(regionCount = 2)
        assertEquals(teleportChurnTier.id, defaultGrid.workloadTier.id)
        assertEquals(
            CanonicalLoopbackEngine.expectedRegionObjectCount(teleportChurnTier),
            defaultGrid.regions.first().expectedObjectCount,
        )
        assertEquals(teleportChurnTier.textureBudgetPerRegion, defaultGrid.regions.first().primTextureIds.size)
        assertEquals(
            teleportChurnTier.textureDimensions.toSet(),
            defaultGrid.regions.first().primTextureIds.mapNotNull { defaultGrid.textureDimensionFor(it) }.toSet(),
        )
        assertTrue(
            "Expected default grid local-ID stride >= canonical per-region slots",
            defaultGrid.regionLocalIdStride >= teleportChurnTier.totalPrimCount.toLong() +
                teleportChurnTier.remoteAvatarCount.toLong() * 2L,
        )

        val denseTier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID)
        val denseGrid = AndroidLoopbackMultiRegionGrid(
            workloadTier = denseTier,
            regionCount = 2,
        )
        assertEquals(
            CanonicalLoopbackEngine.expectedRegionObjectCount(denseTier),
            denseGrid.regions.first().expectedObjectCount,
        )
        assertEquals(denseTier.textureBudgetPerRegion, denseGrid.regions.first().primTextureIds.size)
        assertTrue(
            "Expected dense grid local-ID stride >= ${denseTier.totalPrimCount}, got ${denseGrid.regionLocalIdStride}",
            denseGrid.regionLocalIdStride >= denseTier.totalPrimCount.toLong() +
                denseTier.remoteAvatarCount.toLong() * 2L,
        )

        val crowdedTier = CanonicalWorkloads.tierById(CanonicalWorkloads.CROWDED_AVATARS_ID)
        val crowdedGrid = AndroidLoopbackMultiRegionGrid(
            workloadTier = crowdedTier,
            regionCount = 2,
        )
        assertEquals(
            CanonicalLoopbackEngine.expectedRegionObjectCount(crowdedTier),
            crowdedGrid.regions.first().expectedObjectCount,
        )
        assertTrue(
            "Expected crowded grid local-ID stride >= canonical per-region slots",
            crowdedGrid.regionLocalIdStride >= crowdedTier.totalPrimCount.toLong() +
                crowdedTier.remoteAvatarCount.toLong() * 2L,
        )
    }

    @Test
    fun filamentLiveSensorThermalSoakAndDiagnosticsExport() {
        val soakSpec = resolveLiveThermalSoakSpec()
        assumeTrue(
            "Skipping live-sensor thermal soak (${LiveThermalSoakConfig.ARG_ENABLE_LIVE_THERMAL_SOAK} != true)",
            soakSpec.enabled,
        )
        val isSoftwareEmulator = isSoftwareEmulatorBuild()
        assumeTrue(
            "Skipping live-sensor thermal soak on software emulator / swiftshader_indirect",
            !isSoftwareEmulator,
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requireHardwareVulkan = isRequireHardwareVulkanEnabled()
        val capability = RenderBackendProbe.detectDeviceVulkanCapability(context)
        val hardwareVulkanSupported = capability.isVulkan11OrHigher &&
            capability.hardwareLevel >= 0 &&
            !RenderBackendProbe.isVulkanDriverDenylisted(capability)
        if (requireHardwareVulkan) {
            assertTrue(
                "Hardware Vulkan required ($ARG_REQUIRE_HARDWARE_VULKAN=true) for live-sensor thermal soak",
                hardwareVulkanSupported,
            )
        }
        val (backendName, requestedApi) = if (hardwareVulkanSupported) {
            "filament-vulkan" to FilamentBackendApi.VULKAN
        } else {
            "filament" to FilamentBackendApi.OPENGL_ES
        }
        runLiveSensorThermalSoak(
            backendName = backendName,
            useGles = false,
            requestedFilamentApi = requestedApi,
            soakSpec = soakSpec,
        )
    }

    @Test
    fun glesLiveSensorThermalSoakAndDiagnosticsExport() {
        val soakSpec = resolveLiveThermalSoakSpec()
        assumeTrue(
            "Skipping GLES live-sensor thermal soak (${LiveThermalSoakConfig.ARG_ENABLE_LIVE_THERMAL_SOAK} != true)",
            soakSpec.enabled,
        )
        val isSoftwareEmulator = isSoftwareEmulatorBuild()
        assumeTrue(
            "Skipping GLES live-sensor thermal soak on software emulator / swiftshader_indirect",
            !isSoftwareEmulator,
        )
        runLiveSensorThermalSoak(
            backendName = "gles",
            useGles = true,
            soakSpec = soakSpec,
        )
    }

    @Test
    fun glesThermalStabilityAndDiagnosticsExport() {
        runLiveBackendThermalStability(backendName = "gles", useGles = true)
    }

    private fun runLiveBackendThermalStability(
        backendName: String,
        useGles: Boolean,
        requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
        useRegionCrossing: Boolean = false,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp application instance", context is LinkpointApp)
        val app = context as LinkpointApp
        val host = app.host

        // Stage progress markers & wedge watchdog modeled on MultiTeleportPssSoakInstrumentationTest.
        val progressFileName = RegionCrossingPolicy.thermalStabilityProgressFileName(
            backendName = backendName,
            useRegionCrossing = useRegionCrossing,
        )
        val currentStage = AtomicReference("start")
        val stageSinceMs = AtomicLong(System.currentTimeMillis())
        fun markStage(stage: String) {
            currentStage.set(stage)
            stageSinceMs.set(System.currentTimeMillis())
            Log.i(LOG_TAG, "stage[$backendName]: $stage")
            val _ = runCatching {
                val dir = resolveOutputDir(context)
                val _ = dir.mkdirs()
                val progressFile = File(dir, progressFileName)
                java.io.FileOutputStream(progressFile, true).use { fos ->
                    fos.write("$stage\n".toByteArray(Charsets.UTF_8))
                    fos.flush()
                    val _ = runCatching { fos.fd.sync() }
                }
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

        val initialProfile = MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = host.prefs.vramBudgetMb,
            deviceTier = app.deviceTier,
        )
        val execConfig = resolveExecutionConfig(
            isSoftwareEmulator = isSoftwareEmulatorBuild(),
            detectedDeviceTier = app.deviceTier,
            totalDeviceRamBytes = initialProfile.totalDeviceRamBytes,
        )
        val profile = MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = host.prefs.vramBudgetMb,
            deviceTier = execConfig.deviceTier,
        )
        val workloadTierId = if (useRegionCrossing) {
            CanonicalWorkloads.REGION_CROSSING_ID
        } else {
            CanonicalWorkloads.TELEPORT_CHURN_ID
        }
        val workloadTier = CanonicalWorkloads.tierById(workloadTierId)
        val localGrid = AndroidLoopbackMultiRegionGrid(
            workloadTier = workloadTier,
            regionCount = if (useRegionCrossing) maxOf(MOCK_GRID_REGION_COUNT, workloadTier.regionCount) else MOCK_GRID_REGION_COUNT,
            textureDimensionsOverride = execConfig.textureDimensionsOverride,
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
            timeoutSeconds: Long = 30L,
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
                // past the previous 20s bound, so a wedge here previously
                // left no stack (and no backend) in the report.
                val mainThread = Looper.getMainLooper().thread
                val stack = mainThread.stackTrace.take(24)
                    .joinToString(separator = "\n") { frame -> "  at $frame" }
                val message = "Main thread wedged >${timeoutSeconds}s during $label " +
                    "at stage ${currentStage.get()} [$backendName] " +
                    "main state=${mainThread.state}\n$stack"
                Log.e(LOG_TAG, message)
                throw AssertionError(message)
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
                var surfaceViewRef: WorldSurfaceView? = null
                val surfaceLayoutParams = if (execConfig.useFullViewport) {
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                } else {
                    ViewGroup.LayoutParams(TEST_SURFACE_SIZE_PX, TEST_SURFACE_SIZE_PX)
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
                                deviceTier = execConfig.deviceTier,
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
                                deviceTier = execConfig.deviceTier,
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
                    runOnMainBounded("measureViewport") {
                        viewportWidthPx = surfaceViewRef?.width ?: 0
                        viewportHeightPx = surfaceViewRef?.height ?: 0
                    }
                }
                if (execConfig.useFullViewport) {
                    assertTrue(
                        "Expected full-viewport MATCH_PARENT $backendName surface dimensions > 0 and not " +
                            "${TEST_SURFACE_SIZE_PX}x$TEST_SURFACE_SIZE_PX (actual=${viewportWidthPx}x$viewportHeightPx)",
                        viewportWidthPx > 0 &&
                            viewportHeightPx > 0 &&
                            !(viewportWidthPx == TEST_SURFACE_SIZE_PX && viewportHeightPx == TEST_SURFACE_SIZE_PX),
                    )
                } else {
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

                    fun captureSnapshot(): SceneDiagnosticsSnapshot {
                        val ref = AtomicReference<SceneDiagnosticsSnapshot>()
                        runOnMainBounded("captureSceneDiagnostics") {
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

                    fun snapshotResidency(): RendererMemoryResidency {
                        val ref = AtomicReference(RendererMemoryResidency(0L, 0L, false, 0))
                        runOnMainBounded("snapshotResidency") {
                            ref.set(
                                if (useGles) {
                                    glesRenderer?.memoryResidencySnapshot() ?: RendererMemoryResidency(0L, 0L, false, 0)
                                } else {
                                    filamentRenderer?.memoryResidencySnapshot() ?: RendererMemoryResidency(0L, 0L, false, 0)
                                },
                            )
                        }
                        return ref.get()
                    }

                    fun frameRegion() {
                        val rig = if (useGles) glesRenderer?.cameraRig else filamentRenderer?.cameraRig
                        checkNotNull(rig) { "Missing camera rig for $backendName" }
                        val positions = localGrid.fixtureObjectPositions()
                        runOnMainBounded("frameFixtureRegion") {
                            AndroidRegionCrossingRunner.frameFixture(rig, positions)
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

                    val isSoftwareEmulator = execConfig.isSoftwareEmulator
                    val executionProfile = execConfig.executionProfile
                    val nominalMaxPacingRatio = execConfig.nominalMaxPacingRatio
                    val elevatedMaxPacingRatio = execConfig.elevatedMaxPacingRatio
                    val throttlingMaxPacingRatio = execConfig.throttlingMaxPacingRatio
                    val recoveryMaxPacingRatio = execConfig.recoveryMaxPacingRatio

                    val powerManager = context.getSystemService(PowerManager::class.java)
                    val osBatterySaverActive = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
                    val nominalOverride = DevicePowerDisplayMonitor.ThermalSensorOverride(
                        thermalHeadroom = 0.25f,
                        thermalThrottling = false,
                        isSevereThermal = false,
                    )

                    // Bounded warmup loop: apply nominal thermal override and let initial scene upload
                    // and shader/rasterizer spikes settle back to BudgetTier.FULL before entering Phase
                    // nominal so EMA pacing and ramp transitions reflect steady-state rendering.
                    markStage("warmup")
                    applyThermalOverride(nominalOverride)
                    val warmupStartMs = System.currentTimeMillis()
                    val warmupDeadlineMs = warmupStartMs + execConfig.warmupMaxDurationMs
                    var settledWarmupSamples = 0
                    var lastWarmupEmaMs = Float.NaN
                    var lastWarmupRatio = Float.NaN
                    var lastWarmupTier = "UNKNOWN"
                    while (true) {
                        Thread.sleep(WARMUP_POLL_INTERVAL_MS)
                        val tg = captureSnapshot().thermalGovernor
                        if (tg != null && tg.emaFrameTimeMs.isFinite() && tg.emaFrameTimeMs > 0f && tg.targetFrameTimeMs > 0f) {
                            lastWarmupEmaMs = tg.emaFrameTimeMs
                            lastWarmupRatio = tg.emaFrameTimeMs / tg.targetFrameTimeMs
                            lastWarmupTier = tg.budgetTier
                            if (lastWarmupRatio <= nominalMaxPacingRatio && tg.budgetTier == BudgetTier.FULL.name) {
                                settledWarmupSamples++
                            } else {
                                settledWarmupSamples = 0
                            }
                        } else {
                            settledWarmupSamples = 0
                        }
                        val nowMs = System.currentTimeMillis()
                        val minElapsed = (nowMs - warmupStartMs) >= execConfig.warmupMinDurationMs
                        if ((minElapsed && settledWarmupSamples >= WARMUP_SETTLED_CONSECUTIVE_SAMPLES) || nowMs >= warmupDeadlineMs) {
                            break
                        }
                    }
                    val warmupDurationMs = System.currentTimeMillis() - warmupStartMs
                    Log.i(
                        LOG_TAG,
                        "warmup[$backendName]: profile=$executionProfile durationMs=$warmupDurationMs " +
                            "settledSamples=$settledWarmupSamples tier=$lastWarmupTier emaMs=$lastWarmupEmaMs " +
                            "ratio=$lastWarmupRatio limit=$nominalMaxPacingRatio",
                    )

                    val phases = listOf(
                        ThermalPhaseSpec(
                            name = "nominal",
                            override = nominalOverride,
                            expectedPressure = "NONE",
                            expectedHeadroomTier = "NORMAL",
                            expectedPreferPowerEfficiency = osBatterySaverActive,
                            maxAllowedPacingRatio = nominalMaxPacingRatio,
                            maxPeakPacingRatio = maxOf(execConfig.maxPeakPacingRatio, nominalMaxPacingRatio),
                            maxJankPercent = execConfig.maxJankPercent,
                            maxP95FrameTimeMs = execConfig.maxP95FrameTimeMs,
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
                            maxAllowedPacingRatio = elevatedMaxPacingRatio,
                            maxPeakPacingRatio = maxOf(execConfig.maxPeakPacingRatio, elevatedMaxPacingRatio),
                            maxJankPercent = execConfig.maxJankPercent,
                            maxP95FrameTimeMs = execConfig.maxP95FrameTimeMs,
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
                            maxAllowedPacingRatio = throttlingMaxPacingRatio,
                            maxPeakPacingRatio = maxOf(execConfig.maxPeakPacingRatio, throttlingMaxPacingRatio),
                            maxJankPercent = execConfig.maxJankPercent,
                            maxP95FrameTimeMs = execConfig.maxP95FrameTimeMs,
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
                            maxAllowedPacingRatio = recoveryMaxPacingRatio,
                            maxPeakPacingRatio = maxOf(execConfig.maxPeakPacingRatio, recoveryMaxPacingRatio),
                            maxJankPercent = execConfig.maxJankPercent,
                            maxP95FrameTimeMs = execConfig.maxP95FrameTimeMs,
                        ),
                    )

                    val phaseSummaries = ArrayList<ThermalPhaseSummary>(phases.size)
                    val phaseTelemetryByName = LinkedHashMap<String, ThermalGovernorTelemetry>(phases.size)
                    val phaseTierViolations = ArrayList<String>()
                    val pacingFailures = ArrayList<String>()
                    val observedTierSequence = ArrayList<String>()
                    var sawPreferPowerEfficiencyTrue = false
                    var sawPreferPowerEfficiencyFalseAfterRecovery = false
                    var activeRegionIndex = 0
                    val crossingTargetSequence = listOf(1, 2, 1)
                    if (useRegionCrossing) {
                        host.session.setFlying(true)
                        assertTrue(
                            "[$backendName] Expected flight enabled before region-crossing thermal phases",
                            host.session.isFlying.value,
                        )
                    }

                    for ((phaseIdx, phase) in phases.withIndex()) {
                        if (useRegionCrossing && phaseIdx > 0) {
                            val targetIndex = crossingTargetSequence[(phaseIdx - 1) % crossingTargetSequence.size]
                                .coerceAtMost(localGrid.regions.lastIndex)
                            val departedRegionIndex = activeRegionIndex
                            markStage("crossing-before-${phase.name}")
                            val _ = AndroidRegionCrossingRunner.executeRegionCrossingAndSettle(
                                backendName = backendName,
                                workloadTier = workloadTier,
                                host = host,
                                localGrid = localGrid,
                                sourceRegionIndex = departedRegionIndex,
                                targetRegionIndex = targetIndex,
                                contextLabel = "before ${phase.name}",
                                logTag = LOG_TAG,
                                snapshotResidency = ::snapshotResidency,
                                frameFixtureRegion = ::frameRegion,
                                frameDiagnostics = ::frameDiagnosticsSummary,
                                baseDeviceTier = execConfig.deviceTier,
                            )
                            if (ThermalSoakExecutionConfig.shouldProactivelyEvictDepartedFilamentAssets(
                                    useGles = useGles,
                                    isSoftwareEmulator = isSoftwareEmulator,
                                ) &&
                                departedRegionIndex != targetIndex
                            ) {
                                // Proactively evict the departed region's textures and meshes from
                                // Filament after settling in the target region so SwiftShader never
                                // retains two regions' worth of native allocations simultaneously.
                                val departedRegion = localGrid.regions[departedRegionIndex]
                                filamentRenderer?.let { renderer ->
                                    val framesBeforeEvict = renderer.renderedFrameCount
                                    renderer.evictTextures(departedRegion.primTextureIds)
                                    renderer.evictMeshes(departedRegion.meshAssetIds)
                                    val _ = awaitCondition(timeoutMs = 2_000L) {
                                        renderer.renderedFrameCount > framesBeforeEvict
                                    }
                                }
                            }
                            activeRegionIndex = targetIndex
                        }
                        markStage("phase-${phase.name}")
                        applyThermalOverride(phase.override)

                        // Wait until the live render loop syncs the injected thermal phase (bounded for SwiftShader).
                        val synced = awaitCondition(timeoutMs = PHASE_SYNC_TIMEOUT_MS) {
                            val tg = captureSnapshot().thermalGovernor
                            tg != null &&
                                tg.thermalPressure == phase.expectedPressure &&
                                tg.thermalHeadroomTier == phase.expectedHeadroomTier &&
                                tg.preferPowerEfficiency == phase.expectedPreferPowerEfficiency
                        }
                        assertTrue(
                            "[$backendName] Phase ${phase.name} did not sync expected thermal state in live render loop",
                            synced,
                        )

                        // Capture sustained samples across the phase so AdaptiveFrameGovernor hysteresis
                        // (DEFAULT_STEP_UP_FRAMES = 45) can settle and live transitions are observed.
                        val sampleTiers = ArrayList<String>(execConfig.samplesPerPhase)
                        var maxEmaFrameTimeMs = 0f
                        var lastSnapshot: SceneDiagnosticsSnapshot? = null

                        fun recordSample(): SceneDiagnosticsSnapshot {
                            val snap = captureSnapshot()
                            lastSnapshot = snap
                            val tg = requireNotNull(snap.thermalGovernor) {
                                "[$backendName] Expected thermalGovernor in SceneDiagnosticsSnapshot"
                            }
                            sampleTiers += tg.budgetTier
                            observedTierSequence += tg.budgetTier
                            if (tg.emaFrameTimeMs.isFinite() && tg.emaFrameTimeMs > maxEmaFrameTimeMs) {
                                maxEmaFrameTimeMs = tg.emaFrameTimeMs
                            }
                            if (tg.preferPowerEfficiency) {
                                sawPreferPowerEfficiencyTrue = true
                            }
                            if (phase.name == "recovery" && (!tg.preferPowerEfficiency || osBatterySaverActive)) {
                                sawPreferPowerEfficiencyFalseAfterRecovery = true
                            }
                            return snap
                        }

                        if (phase.name == "recovery") {
                            // Poll until live tier recovery reaches FULL (bounded for SwiftShader),
                            // then ensure at least execConfig.samplesPerPhase total samples for stability.
                            val recoveryDeadline = System.currentTimeMillis() +
                                maxOf(
                                    RECOVERY_STEP_UP_TIMEOUT_MS,
                                    execConfig.samplesPerPhase * execConfig.phaseSampleIntervalMs + 5_000L,
                                )
                            var recoveredToFull = false
                            var sampleIdx = 0
                            while (true) {
                                if (sampleIdx > 0) Thread.sleep(execConfig.phaseSampleIntervalMs)
                                val snap = recordSample()
                                val tier = requireNotNull(snap.thermalGovernor).budgetTier
                                if (tier == BudgetTier.FULL.name) {
                                    recoveredToFull = true
                                }
                                sampleIdx++
                                val enoughSamples = sampleIdx >= execConfig.samplesPerPhase
                                val timedOut = System.currentTimeMillis() >= recoveryDeadline
                                if ((recoveredToFull && enoughSamples) || timedOut) {
                                    break
                                }
                            }
                        } else {
                            repeat(execConfig.samplesPerPhase) { sampleIdx ->
                                if (sampleIdx > 0) Thread.sleep(execConfig.phaseSampleIntervalMs)
                                val _ = recordSample()
                            }
                        }

                        val finalSnap = requireNotNull(lastSnapshot)
                        val finalTg = requireNotNull(finalSnap.thermalGovernor)
                        val frameTelemetry = finalSnap.frameTelemetry
                        phaseTelemetryByName[phase.name] = finalTg
                        val finalEmaFrameTimeMs = finalTg.emaFrameTimeMs
                        val effectiveMaxEmaFrameTimeMs = if (finalEmaFrameTimeMs.isFinite()) {
                            maxOf(maxEmaFrameTimeMs, finalEmaFrameTimeMs)
                        } else {
                            maxEmaFrameTimeMs
                        }
                        val jankPercent = frameTelemetry?.jankPercent?.takeIf { it.isFinite() } ?: 0f
                        val p95Ms = frameTelemetry?.p95FrameMs?.takeIf { it.isFinite() } ?: 0f
                        val p99Ms = frameTelemetry?.p99FrameMs?.takeIf { it.isFinite() } ?: 0f
                        val pacingEval = ThermalSoakExecutionConfig.evaluatePhasePacingBudget(
                            finalEmaFrameTimeMs = finalEmaFrameTimeMs,
                            maxEmaFrameTimeMs = effectiveMaxEmaFrameTimeMs,
                            targetFrameTimeMs = finalTg.targetFrameTimeMs,
                            maxAllowedPacingRatio = phase.maxAllowedPacingRatio,
                            maxPeakPacingRatio = phase.maxPeakPacingRatio,
                            jankPercent = jankPercent,
                            maxJankPercent = phase.maxJankPercent,
                            p95Ms = p95Ms,
                            maxP95FrameTimeMs = phase.maxP95FrameTimeMs,
                        )
                        val pacingRatio = pacingEval.finalPacingRatio
                        val peakPacingRatio = pacingEval.peakPacingRatio
                        val pacingBudgetPassed = pacingEval.passed

                        val diagnosticsJson = SceneDiagnosticsFormatter.toJson(finalSnap, prettyPrint = false)
                        val diagnosticsFileName = if (useRegionCrossing) {
                            "thermal-stability-region-crossing-diagnostics-$backendName-${phase.name}.json"
                        } else {
                            "thermal-stability-diagnostics-$backendName-${phase.name}.json"
                        }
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

                        if (phase.name == "elevated" &&
                            finalTg.budgetTier != BudgetTier.BALANCED.name &&
                            finalTg.budgetTier != BudgetTier.CONSERVE.name
                        ) {
                            val violationMsg = "[$backendName] Elevated phase must step down from FULL (got ${finalTg.budgetTier})"
                            Log.w(LOG_TAG, violationMsg)
                            phaseTierViolations += violationMsg
                        }
                        if (phase.name == "throttling" && finalTg.budgetTier != BudgetTier.CONSERVE.name) {
                            val violationMsg = "[$backendName] Throttling phase must force CONSERVE (got ${finalTg.budgetTier})"
                            Log.w(LOG_TAG, violationMsg)
                            phaseTierViolations += violationMsg
                        }
                        if (phase.name == "recovery" && finalTg.budgetTier != BudgetTier.FULL.name) {
                            val violationMsg = "[$backendName] Recovery phase must step up from CONSERVE to FULL " +
                                "(got ${finalTg.budgetTier}, sampledTiers=$sampleTiers, finalEma=${finalEmaFrameTimeMs}ms, " +
                                "target=${finalTg.targetFrameTimeMs}ms)"
                            Log.w(LOG_TAG, violationMsg)
                            phaseTierViolations += violationMsg
                        }
                        if (!pacingBudgetPassed) {
                            val failureMsg = "[$backendName] Phase ${phase.name} exceeded pacing budget " +
                                "(profile=$executionProfile): finalEma=${finalEmaFrameTimeMs}ms, " +
                                "maxEma=${effectiveMaxEmaFrameTimeMs}ms, target=${finalTg.targetFrameTimeMs}ms, " +
                                "ratio=$pacingRatio (limit=${phase.maxAllowedPacingRatio}), " +
                                "peakRatio=$peakPacingRatio (limit=${phase.maxPeakPacingRatio}), " +
                                "jank=$jankPercent% (limit=${phase.maxJankPercent}%), " +
                                "p95=${p95Ms}ms (limit=${phase.maxP95FrameTimeMs}ms), " +
                                "reasons=${pacingEval.violations.joinToString("; ")}"
                            Log.w(LOG_TAG, failureMsg)
                            pacingFailures += failureMsg
                        }

                        phaseSummaries += ThermalPhaseSummary(
                            phase = phase.name,
                            budgetTier = finalTg.budgetTier,
                            emaFrameTimeMs = finalEmaFrameTimeMs,
                            finalEmaFrameTimeMs = finalEmaFrameTimeMs,
                            maxEmaFrameTimeMs = effectiveMaxEmaFrameTimeMs,
                            targetFrameTimeMs = finalTg.targetFrameTimeMs,
                            pacingRatio = pacingRatio,
                            maxAllowedPacingRatio = phase.maxAllowedPacingRatio,
                            peakPacingRatio = peakPacingRatio,
                            maxAllowedPeakPacingRatio = phase.maxPeakPacingRatio,
                            maxAllowedJankPercent = phase.maxJankPercent,
                            maxAllowedP95FrameTimeMs = phase.maxP95FrameTimeMs,
                            pacingBudgetPassed = pacingBudgetPassed,
                            sampleCount = sampleTiers.size,
                            jankPercent = jankPercent,
                            p95Ms = p95Ms,
                            p99Ms = p99Ms,
                            gpuSampleCount = frameTelemetry?.gpuDurationSampleCount ?: 0,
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
                    val liveSnapshot = captureSnapshot()
                    assertNotNull("Live sensor snapshot must include thermalGovernor", liveSnapshot.thermalGovernor)

                    // Derive governorRamp directly from live renderer phase snapshots.
                    val liveTransitions = buildTransitionSequence(observedTierSequence)
                    val oscillationCount = countTierTransitions(observedTierSequence)
                    val sawFullToBalanced = hasDirectedEdge(
                        liveTransitions,
                        BudgetTier.FULL.name,
                        BudgetTier.BALANCED.name,
                    )
                    val sawBalancedToConserve = hasDirectedEdge(
                        liveTransitions,
                        BudgetTier.BALANCED.name,
                        BudgetTier.CONSERVE.name,
                    )
                    val sawConserveToBalanced = hasDirectedEdge(
                        liveTransitions,
                        BudgetTier.CONSERVE.name,
                        BudgetTier.BALANCED.name,
                    ) || hasDirectedEdge(
                        liveTransitions,
                        BudgetTier.CONSERVE.name,
                        BudgetTier.FULL.name,
                    )
                    val sawBalancedToFull = hasDirectedEdge(
                        liveTransitions,
                        BudgetTier.BALANCED.name,
                        BudgetTier.FULL.name,
                    )
                    val governorRamp = GovernorRampSummary(
                        provenance = PROVENANCE_LIVE_RENDERER,
                        tierTransitions = liveTransitions,
                        oscillationCount = oscillationCount,
                        sawFullToBalanced = sawFullToBalanced,
                        sawBalancedToConserve = sawBalancedToConserve,
                        sawConserveToBalanced = sawConserveToBalanced,
                        sawBalancedToFull = sawBalancedToFull,
                        sawPreferPowerEfficiencyTrue = sawPreferPowerEfficiencyTrue,
                        sawPreferPowerEfficiencyFalseAfterRecovery = sawPreferPowerEfficiencyFalseAfterRecovery,
                    )

                    val rampViolations = ArrayList<String>()
                    if (!governorRamp.sawFullToBalanced) {
                        rampViolations += "[$backendName] governorRamp.sawFullToBalanced was false"
                    }
                    if (!governorRamp.sawBalancedToConserve) {
                        rampViolations += "[$backendName] governorRamp.sawBalancedToConserve was false"
                    }
                    if (!governorRamp.sawConserveToBalanced) {
                        rampViolations += "[$backendName] governorRamp.sawConserveToBalanced was false"
                    }
                    if (!governorRamp.sawBalancedToFull) {
                        rampViolations += "[$backendName] governorRamp.sawBalancedToFull was false"
                    }
                    if (!governorRamp.sawPreferPowerEfficiencyTrue) {
                        rampViolations += "[$backendName] governorRamp.sawPreferPowerEfficiencyTrue was false"
                    }
                    if (!governorRamp.sawPreferPowerEfficiencyFalseAfterRecovery) {
                        rampViolations += "[$backendName] governorRamp.sawPreferPowerEfficiencyFalseAfterRecovery was false"
                    }

                    val baselineCaptureMode = isBaselineCaptureModeEnabled()
                    val gateDecision = BaselineCaptureGate.evaluateThermalStabilityOutcome(
                        backendName = backendName,
                        oscillationCount = oscillationCount,
                        maxAllowedOscillations = MAX_LIVE_OSCILLATIONS,
                        observedTierSequence = observedTierSequence,
                        phaseTierViolations = phaseTierViolations,
                        pacingFailures = pacingFailures,
                        rampViolations = rampViolations,
                        baselineCaptureMode = baselineCaptureMode,
                    )
                    val passed = gateDecision.passed

                    val thermalPresetCoordination = runThermalPresetCoordinationSoak(
                        nominalTelemetry = requireNotNull(phaseTelemetryByName["nominal"]) {
                            "[$backendName] Missing nominal ThermalGovernorTelemetry"
                        },
                        elevatedTelemetry = requireNotNull(phaseTelemetryByName["elevated"]) {
                            "[$backendName] Missing elevated ThermalGovernorTelemetry"
                        },
                        throttlingTelemetry = requireNotNull(phaseTelemetryByName["throttling"]) {
                            "[$backendName] Missing throttling ThermalGovernorTelemetry"
                        },
                        recoveryTelemetry = requireNotNull(phaseTelemetryByName["recovery"]) {
                            "[$backendName] Missing recovery ThermalGovernorTelemetry"
                        },
                    )
                    assertThermalPresetCoordinationSummary(
                        summary = thermalPresetCoordination,
                        suiteContext = backendName,
                    )

                    val activeGraphicsApi = if (useGles) {
                        "GLES"
                    } else {
                        filamentRenderer?.activeFilamentApi?.name ?: requestedFilamentApi.name
                    }
                    val usedSoftwareGlFallback = isSoftwareEmulator || (
                        (useGles || filamentRenderer?.activeFilamentApi == FilamentBackendApi.OPENGL_ES) &&
                            !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context)
                        )
                    val report = ThermalStabilityReport(
                        schemaVersion = 1,
                        suiteName = "ThermalStabilityInstrumentationTest",
                        backend = backendName,
                        activeGraphicsApi = activeGraphicsApi,
                        deviceSdkInt = Build.VERSION.SDK_INT,
                        deviceTier = execConfig.deviceTier.name,
                        executionProfile = executionProfile,
                        soakClassification = execConfig.soakClassification,
                        usedSoftwareGlFallback = usedSoftwareGlFallback,
                        workloadContract = CanonicalWorkloads.contractFor(workloadTierId),
                        thermalOverrideActive = true,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        pacingGateMode = execConfig.pacingGateMode,
                        enforceStrictHardwarePacingGate = execConfig.enforceStrictHardwarePacingGate,
                        isSoftwareEmulator = isSoftwareEmulator,
                        textureSizePx = localGrid.effectiveTextureDimensions.first(),
                        textureDimensionsPx = localGrid.effectiveTextureDimensions,
                        phaseSampleCount = execConfig.samplesPerPhase,
                        phaseSampleIntervalMs = execConfig.phaseSampleIntervalMs,
                        phaseSamplingWindowMs = execConfig.phaseSamplingWindowMs,
                        phases = phaseSummaries,
                        oscillationCount = oscillationCount,
                        maxAllowedOscillations = MAX_LIVE_OSCILLATIONS,
                        governorRamp = governorRamp,
                        thermalPresetCoordination = thermalPresetCoordination,
                        passed = passed,
                        violations = gateDecision.violations,
                    )
                    val reportJson = report.toJson()
                    markStage("report-emitted")
                    val reportFileName = if (useRegionCrossing) {
                        "thermal-stability-region-crossing-report-$backendName.json"
                    } else {
                        "thermal-stability-report-$backendName.json"
                    }
                    writeArtifactFile(context, reportFileName, reportJson)
                    Log.i(
                        LOG_TAG,
                        "THERMAL_STABILITY_REPORT[$backendName]: profile=$executionProfile " +
                            "usedSoftwareGlFallback=$usedSoftwareGlFallback " +
                            "pacingGate=${execConfig.pacingGateMode} textureSizePx=${report.textureSizePx} " +
                            "textureDimensionsPx=${report.textureDimensionsPx} " +
                            "windowMs=${execConfig.phaseSamplingWindowMs} passed=$passed oscillations=$oscillationCount " +
                            "violations=${gateDecision.violations.size}",
                    )

                    if (!isSoftwareEmulator) {
                        assertFalse(
                            "[$backendName] Software GL fallback triggered on physical hardware " +
                                "(soakClassification=${execConfig.soakClassification})",
                            usedSoftwareGlFallback,
                        )
                    }

                    gateDecision.enforceOrReport { violationSummary ->
                        Log.w(
                            LOG_TAG,
                            "baselineCaptureMode[$backendName]: recorded thermal stability threshold/pacing violation(s) " +
                                "without failing instrumentation test: $violationSummary",
                        )
                    }
                } catch (t: Throwable) {
                    Log.e(LOG_TAG, "thermal-failure[$backendName] stage=${currentStage.get()}: $t")
                    throw t
                } finally {
                    val teardownStartMs = System.currentTimeMillis()
                    markStage("teardown-stop-renderers")
                    val teardownHandler = Handler(Looper.getMainLooper())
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
                        val mainThread = Looper.getMainLooper().thread
                        Log.e(LOG_TAG, "teardown[$backendName]: renderer destroy timed out; main state=${mainThread.state}")
                        for (frame in mainThread.stackTrace.take(24)) {
                            Log.e(LOG_TAG, "teardown[$backendName]:   at $frame")
                        }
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
                    threadName = "thermal-scenario-close-$backendName",
                    action = { scenario.close() },
                    onError = { err ->
                        Log.w(LOG_TAG, "scenario-close[$backendName]: error closing ActivityScenario", err)
                    },
                    onTimeout = {
                        val mainThread = Looper.getMainLooper().thread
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

    private fun runLiveSensorThermalSoak(
        backendName: String,
        useGles: Boolean = false,
        requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
        soakSpec: LiveThermalSoakConfig.Spec,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp application instance", context is LinkpointApp)
        val app = context as LinkpointApp
        val host = app.host

        val currentStage = AtomicReference("start")
        val stageSinceMs = AtomicLong(System.currentTimeMillis())
        fun markStage(stage: String) {
            currentStage.set(stage)
            stageSinceMs.set(System.currentTimeMillis())
            Log.i(LOG_TAG, "live-soak[$backendName]: $stage")
            val _ = runCatching {
                val dir = resolveOutputDir(context)
                val _ = dir.mkdirs()
                File(dir, "thermal-live-soak-progress-$backendName.txt")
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
                Log.i(LOG_TAG, "live-soak-watchdog[$backendName]: stage=${currentStage.get()} ageMs=$stageAgeMs")
                val dumpThresholdMs = if (currentStage.get() == "teardown" || currentStage.get() == "scenario-close") 8_000L else 20_000L
                if (stageAgeMs > dumpThresholdMs) {
                    val mainThread = Looper.getMainLooper().thread
                    Log.e(LOG_TAG, "live-soak-wedge[$backendName]: stage=${currentStage.get()} ageMs=$stageAgeMs main state=${mainThread.state}")
                    for (frame in mainThread.stackTrace.take(24)) {
                        Log.e(LOG_TAG, "live-soak-wedge[$backendName]:   at $frame")
                    }
                }
            }
        }
        watchdog.isDaemon = true
        watchdog.name = "thermal-live-soak-watchdog-$backendName"
        watchdog.start()

        val profile = MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = host.prefs.vramBudgetMb,
            deviceTier = app.deviceTier,
        )
        val localGrid = AndroidLoopbackMultiRegionGrid(
            workloadTier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID),
            regionCount = soakSpec.regionCount,
        ).start()
        var filamentRenderer: WorldRenderer? = null
        var glesRenderer: GlesWorldRenderer? = null
        var surfaceViewRef: WorldSurfaceView? = null

        fun stopRendererOnMainThread() {
            filamentRenderer?.let { renderer ->
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
            }
            glesRenderer?.let { renderer ->
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
            }
        }

        fun destroyRendererOnMainThread() {
            filamentRenderer?.let { renderer ->
                filamentRenderer = null
                val _ = runCatching { host.unregisterActiveRenderEngine(renderer) }
                val _ = runCatching { renderer.stop() }
                val _ = runCatching { renderer.destroy() }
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
            timeoutSeconds: Long = 30L,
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
                val mainThread = Looper.getMainLooper().thread
                val stack = mainThread.stackTrace.take(24)
                    .joinToString(separator = "\n") { frame -> "  at $frame" }
                val message = "Main thread wedged >${timeoutSeconds}s during $label " +
                    "at stage ${currentStage.get()} [$backendName] " +
                    "main state=${mainThread.state}\n$stack"
                Log.e(LOG_TAG, message)
                throw AssertionError(message)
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
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        }
                        surfaceViewRef = surfaceView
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
                                deviceTier = app.deviceTier,
                            )
                            renderer.backgroundWarmupEnabled = false
                            renderer.setThermalOverrideForTesting(null)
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
                            renderer.setThermalOverrideForTesting(null)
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
                if (!useGles && requestedFilamentApi == FilamentBackendApi.VULKAN) {
                    assertEquals(
                        "Expected Filament renderer to initialize with Vulkan backend",
                        FilamentBackendApi.VULKAN,
                        filamentRenderer?.activeFilamentApi,
                    )
                }

                var viewportWidthPx = 0
                var viewportHeightPx = 0
                runOnMainBounded("measureViewport") {
                    viewportWidthPx = surfaceViewRef?.width ?: 0
                    viewportHeightPx = surfaceViewRef?.height ?: 0
                }
                assertTrue(
                    "Expected full-viewport WorldSurfaceView dimensions > 0, got ${viewportWidthPx}x$viewportHeightPx",
                    viewportWidthPx > 0 && viewportHeightPx > 0,
                )

                try {
                    host.login(
                        grid = Grid("thermal-soak", "Thermal Live Soak Grid", localGrid.loginUrl),
                        name = "Thermal Soak Resident",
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

                    // Explicitly keep live PowerManager thermal reads active for the entire soak.
                    runOnMainBounded("clearThermalOverride") {
                        if (useGles) {
                            glesRenderer?.setThermalOverrideForTesting(null)
                        } else {
                            filamentRenderer?.setThermalOverrideForTesting(null)
                        }
                    }

                    fun captureSnapshot(): SceneDiagnosticsSnapshot {
                        val ref = AtomicReference<SceneDiagnosticsSnapshot>()
                        runOnMainBounded("captureSceneDiagnostics") {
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

                    // Bounded region-settle and EMA-warmup loop: wait for initial region load,
                    // render loop telemetry, and steady-state EMA pacing before starting the soak timer.
                    markStage("live-soak-warmup")
                    val warmupStartMs = System.currentTimeMillis()
                    val warmupDeadlineMs = warmupStartMs + ThermalSoakExecutionConfig.HARDWARE_WARMUP_MAX_DURATION_MS
                    var settledWarmupSamples = 0
                    var lastWarmupEmaMs = Float.NaN
                    var lastWarmupRatio = Float.NaN
                    var lastWarmupRegionName = host.session.region.value?.name ?: "none"
                    while (true) {
                        stageSinceMs.set(System.currentTimeMillis())
                        Thread.sleep(WARMUP_POLL_INTERVAL_MS)
                        val regionSettled = host.session.state.value == ConnectionState.CONNECTED &&
                            host.session.region.value != null
                        lastWarmupRegionName = host.session.region.value?.name ?: "none"
                        val warmupSnap = captureSnapshot()
                        val tg = warmupSnap.thermalGovernor
                        val hasFrameSamples = (warmupSnap.frameTelemetry?.sampleCount ?: 0) > 0
                        if (regionSettled &&
                            hasFrameSamples &&
                            tg != null &&
                            tg.emaFrameTimeMs.isFinite() &&
                            tg.emaFrameTimeMs > 0f &&
                            tg.targetFrameTimeMs > 0f
                        ) {
                            lastWarmupEmaMs = tg.emaFrameTimeMs
                            lastWarmupRatio = tg.emaFrameTimeMs / tg.targetFrameTimeMs
                            if (lastWarmupRatio <= soakSpec.maxAllowedPacingRatio) {
                                settledWarmupSamples++
                            } else {
                                settledWarmupSamples = 0
                            }
                        } else {
                            settledWarmupSamples = 0
                        }
                        val nowMs = System.currentTimeMillis()
                        val minElapsed = (nowMs - warmupStartMs) >= ThermalSoakExecutionConfig.HARDWARE_WARMUP_MIN_DURATION_MS
                        if ((minElapsed && settledWarmupSamples >= WARMUP_SETTLED_CONSECUTIVE_SAMPLES) || nowMs >= warmupDeadlineMs) {
                            break
                        }
                    }
                    val warmupDurationMs = System.currentTimeMillis() - warmupStartMs
                    Log.i(
                        LOG_TAG,
                        "live-soak-warmup[$backendName]: durationMs=$warmupDurationMs region=$lastWarmupRegionName " +
                            "settledSamples=$settledWarmupSamples emaMs=$lastWarmupEmaMs " +
                            "ratio=$lastWarmupRatio limit=${soakSpec.maxAllowedPacingRatio}",
                    )

                    val powerManager = context.getSystemService(PowerManager::class.java)
                    val soakStartMs = System.currentTimeMillis()
                    val soakDeadlineMs = soakStartMs + soakSpec.durationMs
                    var nextTeleportAtMs = soakStartMs + soakSpec.teleportIntervalMs
                    var nextRegionIndex = 1
                    var teleportsCompleted = 0
                    var cameraOrbitSteps = 0
                    var orbitYaw = 0f

                    val observedTierSequence = ArrayList<String>()
                    val observedBudgetTiers = LinkedHashSet<String>()
                    val observedThermalPressures = LinkedHashSet<String>()
                    val observedHeadroomTiers = LinkedHashSet<String>()

                    var initialHeadroom: Float? = null
                    var finalHeadroom: Float? = null
                    var minHeadroom: Float? = null
                    var maxHeadroom: Float? = null
                    var validHeadroomSampleCount = 0
                    var invalidHeadroomCount = 0
                    var maxOsThermalStatus = PowerManager.THERMAL_STATUS_NONE
                    var sawPreferPowerEfficiencyTrue = false

                    var emaSum = 0.0
                    var emaSampleCount = 0
                    var maxEmaFrameTimeMs = 0f
                    var lastSnapshot: SceneDiagnosticsSnapshot? = null

                    markStage("live-soak-running")
                    while (true) {
                        stageSinceMs.set(System.currentTimeMillis())
                        orbitYaw = ((orbitYaw + LIVE_SOAK_YAW_STEP_RAD) % (2.0 * PI).toFloat())
                        val orbitPitch = -0.08f + (0.06f * sin(orbitYaw.toDouble()).toFloat())
                        runOnMainBounded("driveCameraOrbit") {
                            val activeRenderer = if (useGles) glesRenderer else filamentRenderer
                            activeRenderer?.let { renderer ->
                                renderer.yaw = orbitYaw
                                renderer.pitch = orbitPitch
                            }
                        }
                        cameraOrbitSteps++

                        val nowMs = System.currentTimeMillis()
                        if (nowMs >= nextTeleportAtMs && nowMs < soakDeadlineMs - 5_000L) {
                            val targetRegion = localGrid.regions[nextRegionIndex % localGrid.regions.size]
                            nextRegionIndex++
                            markStage("live-soak-teleport-${teleportsCompleted + 1}")
                            runBlocking {
                                host.session.teleport(targetRegion.name)
                            }
                            val arrived = awaitCondition(timeoutMs = LIVE_SOAK_TELEPORT_TIMEOUT_MS) {
                                host.session.region.value?.name == targetRegion.name
                            }
                            if (arrived) {
                                teleportsCompleted++
                            } else {
                                Log.w(LOG_TAG, "live-soak[$backendName]: teleport to ${targetRegion.name} timed out")
                            }
                            nextTeleportAtMs = System.currentTimeMillis() + soakSpec.teleportIntervalMs
                            markStage("live-soak-running")
                        }

                        val snap = captureSnapshot()
                        lastSnapshot = snap
                        val tg = requireNotNull(snap.thermalGovernor) {
                            "[$backendName] Expected thermalGovernor in live-soak SceneDiagnosticsSnapshot"
                        }
                        observedTierSequence += tg.budgetTier
                        val _ = observedBudgetTiers.add(tg.budgetTier)
                        val _ = observedThermalPressures.add(tg.thermalPressure)
                        val _ = observedHeadroomTiers.add(tg.thermalHeadroomTier)
                        if (tg.preferPowerEfficiency) {
                            sawPreferPowerEfficiencyTrue = true
                        }
                        val osThermalStatus = runCatching {
                            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
                        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
                        if (osThermalStatus > maxOsThermalStatus) {
                            maxOsThermalStatus = osThermalStatus
                        }

                        val headroom = tg.thermalHeadroom
                        if (headroom != null) {
                            if (headroom.isFinite() && headroom >= 0f) {
                                validHeadroomSampleCount++
                                if (initialHeadroom == null) initialHeadroom = headroom
                                finalHeadroom = headroom
                                minHeadroom = if (minHeadroom == null) headroom else minOf(minHeadroom, headroom)
                                maxHeadroom = if (maxHeadroom == null) headroom else maxOf(maxHeadroom, headroom)
                            } else {
                                invalidHeadroomCount++
                            }
                        }

                        if (tg.emaFrameTimeMs.isFinite() && tg.emaFrameTimeMs > 0f) {
                            emaSum += tg.emaFrameTimeMs.toDouble()
                            emaSampleCount++
                            if (tg.emaFrameTimeMs > maxEmaFrameTimeMs) {
                                maxEmaFrameTimeMs = tg.emaFrameTimeMs
                            }
                        }

                        val afterSampleMs = System.currentTimeMillis()
                        if (afterSampleMs >= soakDeadlineMs) {
                            break
                        }
                        val sleepMs = minOf(soakSpec.sampleIntervalMs, soakDeadlineMs - afterSampleMs).coerceAtLeast(50L)
                        Thread.sleep(sleepMs)
                    }

                    val actualDurationMs = (System.currentTimeMillis() - soakStartMs).coerceAtLeast(1L)
                    val finalSnap = requireNotNull(lastSnapshot) {
                        "[$backendName] Live soak completed without capturing any SceneDiagnosticsSnapshot"
                    }
                    val finalTg = requireNotNull(finalSnap.thermalGovernor)
                    val frameTelemetry = finalSnap.frameTelemetry
                    val finalEmaFrameTimeMs = finalTg.emaFrameTimeMs
                    val effectiveMaxEmaFrameTimeMs = if (finalEmaFrameTimeMs.isFinite()) {
                        maxOf(maxEmaFrameTimeMs, finalEmaFrameTimeMs)
                    } else {
                        maxEmaFrameTimeMs
                    }
                    val meanEmaFrameTimeMs = if (emaSampleCount > 0) (emaSum / emaSampleCount).toFloat() else finalEmaFrameTimeMs
                    val targetFrameTimeMs = finalTg.targetFrameTimeMs
                    val finalPacingRatio = if (targetFrameTimeMs > 0f) {
                        finalEmaFrameTimeMs / targetFrameTimeMs
                    } else {
                        Float.POSITIVE_INFINITY
                    }
                    val peakPacingRatio = if (targetFrameTimeMs > 0f) {
                        effectiveMaxEmaFrameTimeMs / targetFrameTimeMs
                    } else {
                        Float.POSITIVE_INFINITY
                    }
                    val jankPercent = frameTelemetry?.jankPercent?.takeIf { it.isFinite() } ?: 0f
                    val p95Ms = frameTelemetry?.p95FrameMs?.takeIf { it.isFinite() } ?: 0f
                    val p99Ms = frameTelemetry?.p99FrameMs?.takeIf { it.isFinite() } ?: 0f
                    val tierTransitions = buildTransitionSequence(observedTierSequence)
                    val oscillationCount = countTierTransitions(observedTierSequence)

                    val diagnosticsFileName = "thermal-live-soak-diagnostics-$backendName.json"
                    val diagnosticsJson = SceneDiagnosticsFormatter.toJson(finalSnap, prettyPrint = false)
                    writeArtifactFile(context, diagnosticsFileName, diagnosticsJson)

                    val gateDecision = LiveThermalSoakConfig.evaluateLiveSoakOutcome(
                        backendName = backendName,
                        thermalOverrideActive = false,
                        sampleCount = observedTierSequence.size,
                        observedBudgetTiers = observedBudgetTiers,
                        observedThermalPressures = observedThermalPressures,
                        observedHeadroomTiers = observedHeadroomTiers,
                        invalidHeadroomCount = invalidHeadroomCount,
                        maxOsThermalStatus = maxOsThermalStatus,
                        finalEmaFrameTimeMs = finalEmaFrameTimeMs,
                        maxEmaFrameTimeMs = effectiveMaxEmaFrameTimeMs,
                        targetFrameTimeMs = targetFrameTimeMs,
                        maxAllowedPacingRatio = soakSpec.maxAllowedPacingRatio,
                        maxPeakPacingRatio = soakSpec.maxPeakPacingRatio,
                        teleportsCompleted = teleportsCompleted,
                        minRequiredTeleports = soakSpec.minRequiredTeleports,
                        jankPercent = jankPercent,
                        maxJankPercent = soakSpec.maxJankPercent,
                        p95Ms = p95Ms,
                        maxP95FrameTimeMs = soakSpec.maxP95FrameTimeMs,
                        p99Ms = p99Ms,
                        maxP99FrameTimeMs = soakSpec.maxP99FrameTimeMs,
                        oscillationCount = oscillationCount,
                        maxAllowedOscillations = soakSpec.maxAllowedOscillations,
                        baselineCaptureMode = isBaselineCaptureModeEnabled(),
                    )

                    val activeGraphicsApi = if (useGles) {
                        "GLES"
                    } else {
                        filamentRenderer?.activeFilamentApi?.name ?: requestedFilamentApi.name
                    }
                    val isSoftwareEmulator = isSoftwareEmulatorBuild()
                    val usedSoftwareGlFallback = isSoftwareEmulator || (
                        (useGles || filamentRenderer?.activeFilamentApi == FilamentBackendApi.OPENGL_ES) &&
                            !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context)
                        )
                    val headroomDelta = if (initialHeadroom != null && finalHeadroom != null) {
                        finalHeadroom - initialHeadroom
                    } else {
                        null
                    }
                    val report = LiveThermalSoakReport(
                        schemaVersion = 1,
                        suiteName = "ThermalStabilityInstrumentationTest",
                        mode = LIVE_SOAK_MODE,
                        thermalOverrideActive = false,
                        backend = backendName,
                        activeGraphicsApi = activeGraphicsApi,
                        deviceSdkInt = Build.VERSION.SDK_INT,
                        deviceTier = app.deviceTier.name,
                        executionProfile = ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE,
                        soakClassification = ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE,
                        usedSoftwareGlFallback = usedSoftwareGlFallback,
                        workloadContract = CanonicalWorkloads.contractFor(CanonicalWorkloads.DENSE_PBR_ID),
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        workload = LiveThermalSoakWorkload(
                            textureSizePx = localGrid.effectiveTextureDimensions.first(),
                            textureDimensionsPx = localGrid.effectiveTextureDimensions,
                            primTexturesPerRegion = soakSpec.primTexturesPerRegion,
                            meshesPerRegion = soakSpec.meshesPerRegion,
                            extraAvatarsPerRegion = soakSpec.extraAvatarsPerRegion,
                            regionCount = soakSpec.regionCount,
                        ),
                        durationMs = actualDurationMs,
                        sampleCount = observedTierSequence.size,
                        teleportsCompleted = teleportsCompleted,
                        cameraOrbitSteps = cameraOrbitSteps,
                        thermalTelemetry = LiveThermalSoakThermalTelemetry(
                            initialThermalHeadroom = initialHeadroom,
                            finalThermalHeadroom = finalHeadroom,
                            minThermalHeadroom = minHeadroom,
                            maxThermalHeadroom = maxHeadroom,
                            headroomDelta = headroomDelta,
                            validHeadroomSampleCount = validHeadroomSampleCount,
                            maxOsThermalStatus = maxOsThermalStatus,
                            observedThermalPressures = observedThermalPressures.toList(),
                            observedHeadroomTiers = observedHeadroomTiers.toList(),
                            sawPreferPowerEfficiencyTrue = sawPreferPowerEfficiencyTrue,
                        ),
                        framePacing = LiveThermalSoakFramePacing(
                            finalEmaFrameTimeMs = finalEmaFrameTimeMs,
                            maxEmaFrameTimeMs = effectiveMaxEmaFrameTimeMs,
                            meanEmaFrameTimeMs = meanEmaFrameTimeMs,
                            targetFrameTimeMs = targetFrameTimeMs,
                            finalPacingRatio = finalPacingRatio,
                            maxAllowedPacingRatio = soakSpec.maxAllowedPacingRatio,
                            peakPacingRatio = peakPacingRatio,
                            maxAllowedPeakPacingRatio = soakSpec.maxPeakPacingRatio,
                            jankPercent = jankPercent,
                            maxAllowedJankPercent = soakSpec.maxJankPercent,
                            p95Ms = p95Ms,
                            maxAllowedP95FrameTimeMs = soakSpec.maxP95FrameTimeMs,
                            p99Ms = p99Ms,
                            maxAllowedP99FrameTimeMs = soakSpec.maxP99FrameTimeMs,
                            gpuSampleCount = frameTelemetry?.gpuDurationSampleCount ?: 0,
                        ),
                        oscillationCount = oscillationCount,
                        maxAllowedOscillations = soakSpec.maxAllowedOscillations,
                        tierTransitions = tierTransitions,
                        diagnosticsArtifact = diagnosticsFileName,
                        passed = gateDecision.passed,
                        violations = gateDecision.violations,
                    )
                    val reportJson = report.toJson()
                    markStage("report-emitted")
                    writeArtifactFile(context, "thermal-live-soak-report-$backendName.json", reportJson)
                    Log.i(
                        LOG_TAG,
                        "THERMAL_LIVE_SOAK_REPORT[$backendName]: api=$activeGraphicsApi " +
                            "usedSoftwareGlFallback=$usedSoftwareGlFallback " +
                            "viewport=${viewportWidthPx}x$viewportHeightPx durationMs=$actualDurationMs " +
                            "samples=${observedTierSequence.size} teleports=$teleportsCompleted " +
                            "headroom=$initialHeadroom->$finalHeadroom (max=$maxHeadroom) " +
                            "maxOsThermal=$maxOsThermalStatus pacingRatio=$finalPacingRatio " +
                            "oscillations=$oscillationCount passed=${gateDecision.passed}",
                    )
                    if (!isSoftwareEmulator) {
                        assertFalse(
                            "[$backendName] Software GL fallback triggered on physical hardware " +
                                "(soakClassification=${ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE})",
                            usedSoftwareGlFallback,
                        )
                    }
                    gateDecision.enforceOrReport { violationSummary ->
                        Log.w(
                            LOG_TAG,
                            "baselineCaptureMode[$backendName]: recorded live thermal soak violation(s) " +
                                "without failing instrumentation test: $violationSummary",
                        )
                    }
                } catch (t: Throwable) {
                    Log.e(LOG_TAG, "live-soak-failure[$backendName] stage=${currentStage.get()}: $t")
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
                            filamentRenderer?.let { renderer ->
                                surfaceViewRef?.holder?.removeCallback(renderer)
                            }
                            stopRendererOnMainThread()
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
                            destroyRendererOnMainThread()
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
                    threadName = "thermal-live-soak-scenario-close-$backendName",
                    action = { scenario.close() },
                    onError = { err ->
                        Log.w(LOG_TAG, "live-soak-scenario-close[$backendName]: error closing ActivityScenario", err)
                    },
                    onTimeout = {
                        Log.e(LOG_TAG, "live-soak-scenario-close[$backendName]: ActivityScenario.close() timed out")
                    },
                )
            }
        } finally {
            if (filamentRenderer != null || glesRenderer != null) {
                val cleanupLatch = CountDownLatch(1)
                val _ = Handler(Looper.getMainLooper()).post {
                    try {
                        destroyRendererOnMainThread()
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

    private fun runDeterministicGovernorRamp(
        monitor: DevicePowerDisplayMonitor,
    ): DeterministicGovernorRampResult {
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            vsyncController = AdaptiveVSyncController(),
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 3,
                stepUpThresholdFrames = 5,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        val tierHistory = ArrayList<String>()
        var sawPreferPowerEfficiencyTrue = false
        var sawPreferPowerEfficiencyFalseAfterRecovery = false
        var nowNs = 1_000_000_000L
        val healthyFrameWorkNs = 6_000_000L

        fun pumpPhase(
            override: DevicePowerDisplayMonitor.ThermalSensorOverride,
            frames: Int,
            isRecovery: Boolean = false,
        ): ThermalGovernorTelemetry {
            monitor.setThermalOverrideForTesting(override)
            val telemetry = monitor.telemetry.value.copy(
                refreshRateHz = 60f,
                powerState = monitor.telemetry.value.powerState.copy(
                    osPowerSaveMode = false,
                    appBatterySaver = false,
                    isCharging = true,
                    batteryPercent = 100,
                ),
            )
            val sync = coordinator.syncDisplayTelemetry(
                telemetry = telemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = true,
            )
            if (sync.preferPowerEfficiency) {
                sawPreferPowerEfficiencyTrue = true
            }
            if (isRecovery && !sync.preferPowerEfficiency) {
                sawPreferPowerEfficiencyFalseAfterRecovery = true
            }
            tierHistory += coordinator.currentBudget.tier.name
            val intervalNs = (1_000_000_000.0 / sync.decision.targetFps.coerceIn(24f, 144f)).toLong()
            repeat(frames) {
                nowNs += intervalNs
                val res = coordinator.recordRenderedFrame(
                    frameTimeNanos = nowNs,
                    workNanos = healthyFrameWorkNs,
                    batterySaverEnabled = false,
                    thermalPressure = telemetry.powerState.thermalPressure,
                    targetFps = sync.decision.targetFps,
                )
                tierHistory += res.budget.tier.name
            }
            return coordinator.buildThermalGovernorTelemetry(telemetry.powerState)
        }

        // Phase 1: Nominal (FULL)
        val nominalTelemetry = pumpPhase(
            override = DevicePowerDisplayMonitor.ThermalSensorOverride(thermalHeadroom = 0.25f),
            frames = 6,
        )
        // Phase 2: Elevated (FULL -> BALANCED)
        val elevatedTelemetry = pumpPhase(
            override = DevicePowerDisplayMonitor.ThermalSensorOverride(thermalHeadroom = 0.82f),
            frames = 8,
        )
        // Phase 3: Throttling (BALANCED -> CONSERVE)
        val throttlingTelemetry = pumpPhase(
            override = DevicePowerDisplayMonitor.ThermalSensorOverride(
                thermalHeadroom = 0.96f,
                thermalThrottling = true,
                isSevereThermal = true,
            ),
            frames = 8,
        )
        // Phase 4: Recovery (CONSERVE -> BALANCED -> FULL)
        val recoveryTelemetry = pumpPhase(
            override = DevicePowerDisplayMonitor.ThermalSensorOverride(thermalHeadroom = 0.20f),
            frames = 25,
            isRecovery = true,
        )

        val transitions = buildTransitionSequence(tierHistory)
        val summary = GovernorRampSummary(
            provenance = PROVENANCE_DETERMINISTIC_BRIDGE,
            tierTransitions = transitions,
            oscillationCount = (transitions.size - 1).coerceAtLeast(0),
            sawFullToBalanced = hasDirectedEdge(transitions, BudgetTier.FULL.name, BudgetTier.BALANCED.name),
            sawBalancedToConserve = hasDirectedEdge(transitions, BudgetTier.BALANCED.name, BudgetTier.CONSERVE.name),
            sawConserveToBalanced = hasDirectedEdge(transitions, BudgetTier.CONSERVE.name, BudgetTier.BALANCED.name),
            sawBalancedToFull = hasDirectedEdge(transitions, BudgetTier.BALANCED.name, BudgetTier.FULL.name),
            sawPreferPowerEfficiencyTrue = sawPreferPowerEfficiencyTrue,
            sawPreferPowerEfficiencyFalseAfterRecovery = sawPreferPowerEfficiencyFalseAfterRecovery,
        )
        return DeterministicGovernorRampResult(
            summary = summary,
            nominalTelemetry = nominalTelemetry,
            elevatedTelemetry = elevatedTelemetry,
            throttlingTelemetry = throttlingTelemetry,
            recoveryTelemetry = recoveryTelemetry,
        )
    }

    private fun runThermalPresetCoordinationSoak(
        nominalTelemetry: ThermalGovernorTelemetry,
        elevatedTelemetry: ThermalGovernorTelemetry,
        throttlingTelemetry: ThermalGovernorTelemetry,
        recoveryTelemetry: ThermalGovernorTelemetry,
    ): ThermalPresetCoordinationSummary {
        assertEquals(
            "ThermalPresetCoordinator default step-down hold must remain 15,000 ms",
            15_000L,
            ThermalPresetCoordinator.DEFAULT_STEP_DOWN_HOLD_MS,
        )
        assertEquals(
            "ThermalPresetCoordinator default cooldown hold must remain 45,000 ms",
            45_000L,
            ThermalPresetCoordinator.DEFAULT_COOLDOWN_HOLD_MS,
        )

        val savedMaxTextureDim = 1024
        val savedPredictivePreloading = true
        val baseMeshMaxConcurrent = 6
        val baseMeshMaxDecodeConcurrent = 3

        val coordinator = ThermalPresetCoordinator()
        val observedPresets = ArrayList<String>()

        fun resolve(
            saverActive: Boolean,
            preset: CellularDataSaverPreset,
        ) = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = savedMaxTextureDim,
            savedPredictivePreloading = savedPredictivePreloading,
            baseMeshMaxConcurrent = baseMeshMaxConcurrent,
            baseMeshMaxDecodeConcurrent = baseMeshMaxDecodeConcurrent,
            saverActive = saverActive,
            preset = preset,
        )

        // 1. Opt-in gating: disabled coordination never steps down even under sustained throttling.
        val optInDisabled = coordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 50_000L,
            thermalCoordinationEnabled = false,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        val optInDisabledRuntime = resolve(optInDisabled.effectiveSaverActive, optInDisabled.effectivePreset)
        val optInGatingVerified = !optInDisabled.coordinationEnabled &&
            !optInDisabled.thermalStepDownActive &&
            !optInDisabled.effectiveSaverActive &&
            optInDisabled.effectivePreset == CellularDataSaverPreset.BALANCED &&
            optInDisabled.reason == ThermalStepDownReason.NONE &&
            optInDisabledRuntime.maxTextureDimension == savedMaxTextureDim &&
            optInDisabledRuntime.predictivePreloadingEnabled &&
            optInDisabledRuntime.meshMaxConcurrent == baseMeshMaxConcurrent &&
            optInDisabledRuntime.meshMaxDecodeConcurrent == baseMeshMaxDecodeConcurrent &&
            !optInDisabledRuntime.parcelAudioGated &&
            optInDisabledRuntime.maxVoiceBitrateBps == null

        // Isolate the thermal hysteresis soak from SwiftShader software-GL frame-time
        // gpuOverloaded contamination so nominal/recovery samples verify the < 15,000 ms
        // brief-spike rejection and 45,000 ms cooldown hold accurately.
        val baselineTelemetry = nominalTelemetry.copy(gpuOverloaded = false)
        val coolRecoveryTelemetry = recoveryTelemetry.copy(gpuOverloaded = false)

        // 2. Nominal baseline on Wi-Fi (userSaverActive = false, saved BALANCED preset).
        val baseline = coordinator.evaluate(
            telemetry = baselineTelemetry,
            nowMs = 100_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += baseline.effectivePreset.name

        // 3. Brief thermal spike (< 15,000 ms) must be rejected without stepping down.
        val spikeStart = coordinator.evaluate(
            telemetry = elevatedTelemetry,
            nowMs = 110_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += spikeStart.effectivePreset.name

        val spikeBeforeHold = coordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 124_999L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += spikeBeforeHold.effectivePreset.name
        val briefSpikeRejected = !spikeStart.thermalStepDownActive &&
            !spikeBeforeHold.thermalStepDownActive &&
            spikeBeforeHold.effectivePreset == CellularDataSaverPreset.BALANCED

        // 4. Sustained thermal pressure (>= 15,000 ms) steps down BALANCED -> STRICT.
        val steppedDownHot = coordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 125_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += steppedDownHot.effectivePreset.name
        val strictRuntime = resolve(steppedDownHot.effectiveSaverActive, steppedDownHot.effectivePreset)
        val balancedToStrictVerified = steppedDownHot.thermalStepDownActive &&
            steppedDownHot.effectiveSaverActive &&
            steppedDownHot.effectivePreset == CellularDataSaverPreset.STRICT &&
            steppedDownHot.healthLevel == ThermalHealthLevel.HOT &&
            steppedDownHot.reason != ThermalStepDownReason.NONE &&
            strictRuntime.maxTextureDimension == CellularDataSaverPreset.STRICT.maxTextureDimension &&
            !strictRuntime.predictivePreloadingEnabled &&
            strictRuntime.meshMaxConcurrent == CellularDataSaverPreset.STRICT.meshMaxConcurrent &&
            strictRuntime.meshMaxDecodeConcurrent == CellularDataSaverPreset.STRICT.meshMaxDecodeConcurrent &&
            strictRuntime.parcelAudioGated &&
            strictRuntime.maxVoiceBitrateBps == CellularDataSaverPreset.STRICT.maxVoiceBitrateBps

        // 5. When user saver is active on STRICT, active thermal step-down clamps STRICT -> ULTRA.
        val strictUserCoordinator = ThermalPresetCoordinator()
        val _ = strictUserCoordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 200_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        val steppedDownUltra = strictUserCoordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 215_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        val ultraRuntime = resolve(steppedDownUltra.effectiveSaverActive, steppedDownUltra.effectivePreset)
        val strictToUltraVerified = steppedDownUltra.thermalStepDownActive &&
            steppedDownUltra.effectiveSaverActive &&
            steppedDownUltra.effectivePreset == CellularDataSaverPreset.ULTRA &&
            ultraRuntime.maxTextureDimension == CellularDataSaverPreset.ULTRA.maxTextureDimension &&
            !ultraRuntime.predictivePreloadingEnabled &&
            ultraRuntime.meshMaxConcurrent == CellularDataSaverPreset.ULTRA.meshMaxConcurrent &&
            ultraRuntime.meshMaxDecodeConcurrent == CellularDataSaverPreset.ULTRA.meshMaxDecodeConcurrent &&
            ultraRuntime.parcelAudioGated &&
            ultraRuntime.maxVoiceBitrateBps == CellularDataSaverPreset.ULTRA.maxVoiceBitrateBps

        // 6. Cooldown recovery: hold STRICT for 44,999 ms without oscillation, restore at 45,000 ms.
        val coolStart = coordinator.evaluate(
            telemetry = coolRecoveryTelemetry,
            nowMs = 130_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += coolStart.effectivePreset.name

        val coolMid = coordinator.evaluate(
            telemetry = coolRecoveryTelemetry,
            nowMs = 155_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += coolMid.effectivePreset.name

        val coolBeforeCooldown = coordinator.evaluate(
            telemetry = coolRecoveryTelemetry,
            nowMs = 174_999L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += coolBeforeCooldown.effectivePreset.name

        val recovered = coordinator.evaluate(
            telemetry = coolRecoveryTelemetry,
            nowMs = 175_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        observedPresets += recovered.effectivePreset.name

        val cooldownHoldVerified = coolStart.thermalStepDownActive &&
            coolStart.effectivePreset == CellularDataSaverPreset.STRICT &&
            coolMid.thermalStepDownActive &&
            coolMid.effectivePreset == CellularDataSaverPreset.STRICT &&
            coolBeforeCooldown.thermalStepDownActive &&
            coolBeforeCooldown.effectivePreset == CellularDataSaverPreset.STRICT &&
            !recovered.thermalStepDownActive &&
            !recovered.effectiveSaverActive &&
            recovered.effectivePreset == CellularDataSaverPreset.BALANCED &&
            recovered.reason == ThermalStepDownReason.NONE

        val restoredWifiRuntime = resolve(recovered.effectiveSaverActive, recovered.effectivePreset)
        val savedWifiPrefsPreserved = !restoredWifiRuntime.saverActive &&
            restoredWifiRuntime.effectivePreset == CellularDataSaverPreset.BALANCED &&
            restoredWifiRuntime.maxTextureDimension == savedMaxTextureDim &&
            restoredWifiRuntime.predictivePreloadingEnabled == savedPredictivePreloading &&
            restoredWifiRuntime.meshMaxConcurrent == baseMeshMaxConcurrent &&
            restoredWifiRuntime.meshMaxDecodeConcurrent == baseMeshMaxDecodeConcurrent &&
            !restoredWifiRuntime.parcelAudioGated &&
            restoredWifiRuntime.maxVoiceBitrateBps == null

        val presetTransitions = buildTransitionSequence(observedPresets)
        val oscillationCount = (presetTransitions.size - 1).coerceAtLeast(0)
        return ThermalPresetCoordinationSummary(
            stepDownHoldMs = ThermalPresetCoordinator.DEFAULT_STEP_DOWN_HOLD_MS,
            cooldownHoldMs = ThermalPresetCoordinator.DEFAULT_COOLDOWN_HOLD_MS,
            optInGatingVerified = optInGatingVerified,
            briefSpikeRejected = briefSpikeRejected,
            balancedToStrictVerified = balancedToStrictVerified,
            strictToUltraVerified = strictToUltraVerified,
            cooldownHoldVerified = cooldownHoldVerified,
            savedWifiPrefsPreserved = savedWifiPrefsPreserved,
            presetTransitions = presetTransitions,
            oscillationCount = oscillationCount,
        )
    }

    private fun assertThermalPresetCoordinationSummary(
        summary: ThermalPresetCoordinationSummary,
        suiteContext: String,
    ) {
        assertTrue("[$suiteContext] Expected opt-in gating verification to pass: $summary", summary.optInGatingVerified)
        assertTrue("[$suiteContext] Expected brief thermal spike (<15s) rejection to pass: $summary", summary.briefSpikeRejected)
        assertTrue("[$suiteContext] Expected BALANCED -> STRICT step-down verification to pass: $summary", summary.balancedToStrictVerified)
        assertTrue("[$suiteContext] Expected STRICT -> ULTRA step-down verification to pass: $summary", summary.strictToUltraVerified)
        assertTrue("[$suiteContext] Expected 45s cooldown hold and recovery without oscillation: $summary", summary.cooldownHoldVerified)
        assertTrue("[$suiteContext] Expected saved user Wi-Fi preferences to remain preserved: $summary", summary.savedWifiPrefsPreserved)
        assertEquals(
            "[$suiteContext] Expected clean BALANCED -> STRICT -> BALANCED preset transition sequence",
            listOf(
                CellularDataSaverPreset.BALANCED.name,
                CellularDataSaverPreset.STRICT.name,
                CellularDataSaverPreset.BALANCED.name,
            ),
            summary.presetTransitions,
        )
        assertEquals(
            "[$suiteContext] Expected zero extra preset oscillations (2 clean transitions: step-down + recovery)",
            2,
            summary.oscillationCount,
        )
    }

    private fun buildTransitionSequence(samples: List<String>): List<String> {
        val result = ArrayList<String>()
        for (tier in samples) {
            if (result.isEmpty() || result.last() != tier) {
                result += tier
            }
        }
        return result
    }

    private fun hasDirectedEdge(
        transitions: List<String>,
        from: String,
        to: String,
    ): Boolean {
        for (i in 0 until transitions.lastIndex) {
            if (transitions[i] == from && transitions[i + 1] == to) return true
        }
        return false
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
        val maxAllowedPacingRatio: Float,
        val maxPeakPacingRatio: Float,
        val maxJankPercent: Float,
        val maxP95FrameTimeMs: Float,
    )

    private data class DeterministicGovernorRampResult(
        val summary: GovernorRampSummary,
        val nominalTelemetry: ThermalGovernorTelemetry,
        val elevatedTelemetry: ThermalGovernorTelemetry,
        val throttlingTelemetry: ThermalGovernorTelemetry,
        val recoveryTelemetry: ThermalGovernorTelemetry,
    )

    companion object {
        private const val LOG_TAG = "ThermalStabilitySuite"
        private const val LIVE_SOAK_MODE = "live_sensor_soak"
        private const val LIVE_SOAK_TELEPORT_TIMEOUT_MS = 10_000L
        private const val LIVE_SOAK_YAW_STEP_RAD = 0.18f
        private const val MOCK_GRID_REGION_COUNT = 6
        private const val WARMUP_POLL_INTERVAL_MS = 200L
        private const val WARMUP_SETTLED_CONSECUTIVE_SAMPLES = 3
        private const val PHASE_SYNC_TIMEOUT_MS = 8_000L
        private const val RECOVERY_STEP_UP_TIMEOUT_MS = 15_000L
        private const val PROVENANCE_LIVE_RENDERER = "live_renderer"
        private const val PROVENANCE_DETERMINISTIC_BRIDGE = "deterministic_bridge"
        private const val MAX_LIVE_OSCILLATIONS = 4
        private const val MAX_RAMP_OSCILLATIONS = 6
        private const val SCENARIO_CLOSE_TIMEOUT_MS = 15_000L

        internal fun resolveExecutionConfig(
            isSoftwareEmulator: Boolean,
            detectedDeviceTier: DeviceTier,
            totalDeviceRamBytes: Long = 0L,
        ): ThermalSoakExecutionConfig.Config = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = isSoftwareEmulator,
            detectedDeviceTier = detectedDeviceTier,
            totalDeviceRamBytes = totalDeviceRamBytes,
        )

        private val EMULATOR_HARDWARE_TOKENS = listOf(
            "goldfish",
            "ranchu",
            "cutf_cvm",
            "vbox86",
        )
        private val EMULATOR_PRODUCT_TOKENS = listOf(
            "sdk_gphone",
            "sdk_slim",
            "sdk_x86",
            "sdk_google",
            "google_sdk",
            "emulator64",
            "emulator",
            "vbox86p",
            "simulator",
        )
        private val EMULATOR_MODEL_TOKENS = listOf(
            "google_sdk",
            "emulator64",
            "emulator",
            "android sdk built for",
            "sdk_gphone",
            "sdk_slim",
        )
        private val EMULATOR_FINGERPRINT_TOKENS = listOf(
            "sdk_gphone",
            "sdk_slim",
            "emulator64",
            "emulator",
        )

        private const val TEST_SURFACE_SIZE_PX = 512
        internal const val ARG_REQUIRE_HARDWARE_VULKAN = "linkpoint.requireHardwareVulkan"
        internal const val ARG_BASELINE_CAPTURE_MODE = BaselineCaptureGate.ARG_BASELINE_CAPTURE_MODE

        internal fun isRequireHardwareVulkanEnabled(): Boolean = InstrumentationRegistry.getArguments()
            .getString(ARG_REQUIRE_HARDWARE_VULKAN)
            ?.trim()
            .equals("true", ignoreCase = true)

        internal fun isBaselineCaptureModeEnabled(): Boolean = BaselineCaptureGate.parseBaselineCaptureMode(
            InstrumentationRegistry.getArguments().getString(ARG_BASELINE_CAPTURE_MODE),
        )

        internal fun resolveLiveThermalSoakSpec(): LiveThermalSoakConfig.Spec {
            val args = InstrumentationRegistry.getArguments()
            return LiveThermalSoakConfig.resolve(
                enableRaw = args.getString(LiveThermalSoakConfig.ARG_ENABLE_LIVE_THERMAL_SOAK),
                durationSecondsRaw = args.getString(LiveThermalSoakConfig.ARG_LIVE_THERMAL_SOAK_DURATION_SECONDS),
                teleportIntervalSecondsRaw = args.getString(
                    LiveThermalSoakConfig.ARG_LIVE_THERMAL_SOAK_TELEPORT_INTERVAL_SECONDS,
                ),
                sampleIntervalMsRaw = args.getString(LiveThermalSoakConfig.ARG_LIVE_THERMAL_SOAK_SAMPLE_INTERVAL_MS),
            )
        }

        internal fun isSoftwareEmulatorBuild(
            fingerprint: String = Build.FINGERPRINT.orEmpty(),
            model: String = Build.MODEL.orEmpty(),
            hardware: String = Build.HARDWARE.orEmpty(),
            product: String = Build.PRODUCT.orEmpty(),
            brand: String = Build.BRAND.orEmpty(),
            device: String = Build.DEVICE.orEmpty(),
        ): Boolean {
            val fp = fingerprint.lowercase()
            val mdl = model.lowercase()
            val hw = hardware.lowercase()
            val prod = product.lowercase()
            val br = brand.lowercase()
            val dev = device.lowercase()
            return fp.startsWith("generic") ||
                fp.startsWith("unknown") ||
                EMULATOR_FINGERPRINT_TOKENS.any { fp.contains(it) } ||
                EMULATOR_HARDWARE_TOKENS.any { hw.contains(it) } ||
                EMULATOR_PRODUCT_TOKENS.any { prod.contains(it) } ||
                EMULATOR_MODEL_TOKENS.any { mdl.contains(it) } ||
                (br.startsWith("generic") && dev.startsWith("generic"))
        }
    }
}
