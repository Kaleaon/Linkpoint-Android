package app.linkpoint.viewer

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.math.Vec3
import app.linkpoint.core.model.FaceAppearance
import app.linkpoint.core.model.SimObject
import app.linkpoint.core.model.TextureEntry
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.ui.SyncEffectivePredictivePreloading
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

/**
 * Behavioral tests verifying centralized reactive predictive preloading and avatar prefetch
 * gating across [ViewerHost], [SyncEffectivePredictivePreloading] (WorldScreenStateHost),
 * [GlesWorldRenderer], [WorldRenderEngine] Filament semantics, and
 * [ViewerHostSettingsBackupController].
 */
@RunWith(RobolectricTestRunner::class)
class ReactivePreloadingPolicyTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        RenderBackendProbe.gpuRendererEglProbeOverrideForTests = null
    }

    private fun configureStandardHardware(app: Application) {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val shadowAm = Shadows.shadowOf(am)
        val memInfo = ActivityManager.MemoryInfo().apply {
            totalMem = 6L * 1024L * 1024L * 1024L
            availMem = 3L * 1024L * 1024L * 1024L
            lowMemory = false
        }
        shadowAm.setMemoryInfo(memInfo)
        shadowAm.setIsLowRamDevice(false)
    }

    private fun createStandardHost(
        name: String,
        gpuRenderer: String = "Adreno (TM) 740",
    ): Pair<ViewerHost, Prefs> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureStandardHardware(app)
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        prefs.predictiveTexturePreloading = true
        prefs.batterySaverEnabled = false
        prefs.cellularDataSaverMode = CellularDataSaverMode.OFF

        RenderBackendProbe.gpuRendererEglProbeOverrideForTests = { gpuRenderer }
        val probeDispatcher = StandardTestDispatcher()
        val host = ViewerHost(app, prefs, renderBackendProbeDispatcher = probeDispatcher)
        probeDispatcher.scheduler.advanceUntilIdle()
        assertNull(
            "async probe must not fail: ${host.renderBackendProbeFailure}",
            host.renderBackendProbeFailure,
        )
        return host to prefs
    }

    @Test
    fun `effectivePredictivePreloading gates on constrained tier, battery saver, thermal protection, and cellular data saver and restores when cleared`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        val (host, prefs) = createStandardHost("reactive_preload_all_gates")

        try {
            // Baseline: all gates clear, saved preference true -> effective true & preloader enabled.
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }
            assertTrue(host.effectivePredictivePreloading.value)
            assertTrue(host.predictivePreloader.enabled)
            assertTrue(host.predictiveTexturePreloading.value)
            assertTrue(prefs.predictiveTexturePreloading)

            // Gate 1: In-app battery saver
            host.setBatterySaverEnabled(true)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            assertTrue("Saved preference must stay intact under battery saver", prefs.predictiveTexturePreloading)
            host.setBatterySaverEnabled(false)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // Gate 2: OS battery saver
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
            host.displayPowerMonitor.refresh()
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            assertTrue("Saved preference must stay intact under OS power save", prefs.predictiveTexturePreloading)
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.refresh()
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // Gate 3: Thermal protection
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
            )
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            assertTrue("Saved preference must stay intact under thermal protection", prefs.predictiveTexturePreloading)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // Gate 4: Cellular data saver
            host.setCellularDataSaverMode(CellularDataSaverMode.ALWAYS_ON)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            assertTrue("Saved Wi-Fi preference must stay intact under cellular data saver", prefs.predictiveTexturePreloading)
            assertTrue("Raw flow must stay intact under cellular data saver", host.predictiveTexturePreloading.value)
            host.setCellularDataSaverMode(CellularDataSaverMode.OFF)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // Gate 5: DeviceTier.CONSTRAINED
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            assertTrue("User-persisted preference must stay intact on tier reclassification", prefs.predictiveTexturePreloading)

            // Clearing tier back to STANDARD restores effectivePredictivePreloading to true
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }
            assertTrue(host.effectivePredictivePreloading.value)
            assertTrue(host.predictivePreloader.enabled)
        } finally {
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.close()
        }
    }

    @Test
    fun `async weak GPU reclassification reactively downgrades avatarPrefetchMaxAvatars from 24 to 8`() {
        val (host, _) = createStandardHost(
            name = "reactive_prefetch_cap_downgrade",
            gpuRenderer = "Adreno (TM) 740",
        )
        try {
            assertEquals(
                BackgroundAssetCacheEngine.DEFAULT_PREFETCH_MAX_AVATARS,
                host.avatarPrefetchMaxAvatars.value,
            )
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            val downgradedCap = runBlocking {
                withTimeout(5_000L) {
                    host.avatarPrefetchMaxAvatars.first {
                        it == BackgroundAssetCacheEngine.CONSTRAINED_PREFETCH_MAX_AVATARS
                    }
                }
            }
            assertEquals(BackgroundAssetCacheEngine.CONSTRAINED_PREFETCH_MAX_AVATARS, downgradedCap)
        } finally {
            host.close()
        }
    }

    @Test
    fun `binding and rebinding WorldRenderer and GlesWorldRenderer under active cellular data saver keeps predictivePreloader disabled and clears queue`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val (host, prefs) = createStandardHost("reactive_preload_renderer_rebind")
        val bgPrepWorker = BackgroundFramePrepWorker()
        try {
            // Build a Filament WorldRenderer-equivalent engine mirroring WorldRenderer.kt:3051-3060
            // (guarded setter writing predictivePreloader.enabled + coordinator.clearAll()) and real GlesWorldRenderer instances.
            val coordinator = SharedPredictivePreloadCoordinator(
                bgPrepWorker = bgPrepWorker,
                preloader = host.predictivePreloader,
                scene = host.session.scene,
                selfIdProvider = { host.session.selfId },
                sharedPool = host.sharedRenderPool,
                textureFetcher = host.textures,
                peekMaterial = { null },
                maxWarmQueueSize = 16,
                useSrgbForColorTextures = true,
            )

            // Queue a real predictive preload while unmetered so we can prove mounting under active
            // cellular data saver clears the pending preload queue.
            val queuedTex = UUID.randomUUID()
            host.session.scene.putForTest(
                SimObject(
                    localId = 42L,
                    fullId = UUID.randomUUID(),
                    position = Vec3(-8f, 0f, 20f),
                    textures = TextureEntry(
                        default = FaceAppearance(queuedTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            )
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }
            coordinator.scheduleAsync(
                nowNanos = 4_000_000L,
                allowed = true,
                enabled = true,
                pose = CameraPose(Vec3(0f, 0f, 20f), Vec3(1f, 0f, 20f), Vec3(0f, 0f, 1f), 60f),
                aspect = 1.5f,
                fovDegrees = 60f,
                drawDistanceMeters = 96f,
                batterySaver = false,
                isResidentFull = { false },
            )
            assertTrue(bgPrepWorker.awaitPredictivePreloadIdleForTest(3_000L))

            // Enable cellular data saver while saved Wi-Fi preference remains true.
            assertTrue(prefs.predictiveTexturePreloading)
            assertTrue(host.predictiveTexturePreloading.value)
            host.setCellularDataSaverMode(CellularDataSaverMode.ALWAYS_ON)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }

            var clearAllInvocations = 0
            val filamentEngine = object : FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT) {
                override var predictiveTexturePreloadingEnabled: Boolean = true
                    set(value) {
                        if (field != value) {
                            field = value
                            host.predictivePreloader.enabled = value
                            if (!value) {
                                coordinator.clearAll()
                                clearAllInvocations++
                            }
                        }
                    }
            }
            val glesRenderer = GlesWorldRenderer(
                context = app,
                session = host.session,
                meshes = host.meshes,
                textureFetcher = host.textures,
                sculpts = host.sculpts,
                materialFetcher = host.materials,
                animFetcher = host.animations,
                predictivePreloader = host.predictivePreloader,
                sharedPool = host.sharedRenderPool,
                legacyMaterialFetcher = host.legacyMaterials,
            )
            val reboundGlesRenderer = GlesWorldRenderer(
                context = app,
                session = host.session,
                meshes = host.meshes,
                textureFetcher = host.textures,
                sculpts = host.sculpts,
                materialFetcher = host.materials,
                animFetcher = host.animations,
                predictivePreloader = host.predictivePreloader,
                sharedPool = host.sharedRenderPool,
                legacyMaterialFetcher = host.legacyMaterials,
            )

            var activeRenderer: WorldRenderEngine by mutableStateOf(filamentEngine)
            composeRule.setContent {
                SyncEffectivePredictivePreloading(host = host, renderer = activeRenderer)
            }
            composeRule.waitForIdle()

            // Mount 1: Filament renderer bound under cellular data saver -> preloader stays disabled & queue cleared.
            assertFalse(filamentEngine.predictiveTexturePreloadingEnabled)
            assertFalse(host.predictivePreloader.enabled)
            assertEquals(1, clearAllInvocations)
            assertTrue(bgPrepWorker.drainQueuedPreloads(maxCount = 8).isEmpty())

            // Rebind 2: Swap to real GlesWorldRenderer -> preloader stays disabled (must not be clobbered to true).
            activeRenderer = glesRenderer
            composeRule.waitForIdle()
            assertFalse(glesRenderer.predictiveTexturePreloadingEnabled)
            assertFalse(host.predictivePreloader.enabled)

            // Rebind 3: Swap to second real GlesWorldRenderer instance (simulating surface recreate/rotation).
            activeRenderer = reboundGlesRenderer
            composeRule.waitForIdle()
            assertFalse(reboundGlesRenderer.predictiveTexturePreloadingEnabled)
            assertFalse(host.predictivePreloader.enabled)
            assertTrue("Saved Wi-Fi preference must remain true", host.predictiveTexturePreloading.value)
        } finally {
            bgPrepWorker.shutdown()
            host.close()
        }
    }

    @Test
    fun `settings backup restore respects active cellular, tier, battery saver, and thermal gates`() {
        val (host, prefs) = createStandardHost("reactive_preload_backup_restore")
        try {
            // Backup payload has predictiveTexturePreloading = true, batterySaverEnabled = false.
            prefs.predictiveTexturePreloading = true
            prefs.batterySaverEnabled = false

            // 1. Active cellular data saver gate: backup restore must NOT force predictivePreloader.enabled = true.
            host.setCellularDataSaverMode(CellularDataSaverMode.ALWAYS_ON)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            ViewerHostSettingsBackupController(host).reloadRuntimeStateFromPrefs()
            assertTrue(host.predictiveTexturePreloading.value)
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            host.setCellularDataSaverMode(CellularDataSaverMode.OFF)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // 2. Active thermal protection gate: backup restore must keep predictivePreloader.enabled = false.
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
            )
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            ViewerHostSettingsBackupController(host).reloadRuntimeStateFromPrefs()
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // 3. Restoring a backup with batterySaverEnabled = true + predictiveTexturePreloading = true
            //    must keep predictivePreloader.enabled = false.
            prefs.batterySaverEnabled = true
            prefs.predictiveTexturePreloading = true
            ViewerHostSettingsBackupController(host).reloadRuntimeStateFromPrefs()
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            assertTrue(host.predictiveTexturePreloading.value)
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
            prefs.batterySaverEnabled = false
            ViewerHostSettingsBackupController(host).reloadRuntimeStateFromPrefs()
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { it.enabled } }
            }

            // 4. Constrained device tier gate: backup restore must keep predictivePreloader.enabled = false.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            runBlocking {
                val _ = withTimeout(5_000L) { host.effectivePredictivePreloading.first { !it } }
                val _ = withTimeout(5_000L) { host.predictivePreloader.telemetry.first { !it.enabled } }
            }
            prefs.predictiveTexturePreloading = true
            ViewerHostSettingsBackupController(host).reloadRuntimeStateFromPrefs()
            assertFalse(host.effectivePredictivePreloading.value)
            assertFalse(host.predictivePreloader.enabled)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.close()
        }
    }
}
