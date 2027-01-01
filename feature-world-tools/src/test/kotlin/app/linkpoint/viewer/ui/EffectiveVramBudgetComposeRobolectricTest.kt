package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class EffectiveVramBudgetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    private fun installResourceBridge(fallbackToPlaceholder: Boolean = false) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0 || !fallbackToPlaceholder) {
                    id
                } else {
                    FeatureWorldToolsR.string.world_perf_overlay_mobile_health_title
                }
            },
            pluralProvider = { name -> app.resources.getIdentifier(name, "plurals", app.packageName) },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Before
    fun setUpResourceBridge() {
        installResourceBridge(fallbackToPlaceholder = false)
    }

    @Composable
    private fun WithViewerFallbackResources(content: @Composable () -> Unit) {
        val baseContext = LocalContext.current
        val baseResources = baseContext.resources
        val wrappedResources = remember(baseContext, baseResources) {
            @Suppress("DEPRECATION")
            object : Resources(baseResources.assets, baseResources.displayMetrics, baseResources.configuration) {
                override fun getText(id: Int): CharSequence = if (ViewerResourceBridge.isSyntheticFallbackId(id)) {
                    ViewerResourceBridge.resolveStringById(baseContext, id)
                } else {
                    baseResources.getText(id)
                }

                override fun getString(id: Int): String = if (ViewerResourceBridge.isSyntheticFallbackId(id)) {
                    ViewerResourceBridge.resolveStringById(baseContext, id)
                } else {
                    baseResources.getString(id)
                }

                override fun getString(
                    id: Int,
                    vararg formatArgs: Any?,
                ): String = if (ViewerResourceBridge.isSyntheticFallbackId(id)) {
                    ViewerResourceBridge.resolveStringById(
                        baseContext,
                        id,
                        *formatArgs.map { it ?: "" }.toTypedArray(),
                    )
                } else {
                    baseResources.getString(id, *formatArgs)
                }
            }
        }
        val wrappedContext = remember(baseContext, wrappedResources) {
            object : ContextWrapper(baseContext) {
                override fun getResources(): Resources = wrappedResources
            }
        }
        CompositionLocalProvider(
            LocalContext provides wrappedContext,
            content = content,
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun configureDeviceMemory(
        app: Application,
        totalRamGb: Long,
        isLowRam: Boolean = false,
    ) {
        val am = app.getSystemService(ActivityManager::class.java)
        val shadowAm = Shadows.shadowOf(am)
        shadowAm.setIsLowRamDevice(isLowRam)
        shadowAm.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = totalRamGb * 1024L * 1024L * 1024L
            },
        )
    }

    private fun createHost(
        tier: DeviceTier,
        totalRamGb: Long,
        isLowRam: Boolean = false,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceMemory(app = app, totalRamGb = totalRamGb, isLowRam = isLowRam)
        val sp = app.getSharedPreferences("effective_vram_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    @Test
    fun textureConsoleHostSheetUsesEffectiveVramBudgetAndReportsCriticalAtFull256MbCap() {
        installResourceBridge(fallbackToPlaceholder = true)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val criticalLabel = app.getString(FeatureWorldToolsR.string.texture_console_vram_tier_critical)
        val host = createHost(tier = DeviceTier.CONSTRAINED, totalRamGb = 8L)
        host.setVramBudgetMb(1024)
        host.latestWorldStats.value = WorldStats(
            trackedGpuMemoryMb = 256,
            vramUsedMb = 256,
        )

        composeRule.setContent {
            WithViewerFallbackResources {
                LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                    TextureConsoleHostSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_console_vram_bar")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 1f, range = 0f..1f))
        val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
            .assertIsDisplayed()
            .assertTextContains(criticalLabel)
        val _ = composeRule.onNodeWithText("100%", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("256 / 256 MB", substring = true).assertIsDisplayed()
    }

    @Test
    fun statsPerformanceAndLagMeterOverlaysUseEffectiveVramBudgetAndRaiseClientHighVram() {
        val host = createHost(tier = DeviceTier.STANDARD, totalRamGb = 4L)
        host.setVramBudgetMb(1024)
        assertEquals(256, host.effectiveVramBudgetMb.value)

        val statsFlow = MutableStateFlow(
            WorldStats(
                fps = 12,
                targetFps = 60,
                frameTimeMs = 83.3f,
                trackedGpuMemoryMb = 256,
                vramUsedMb = 256,
                textureMemoryMb = 220,
                geometryMemoryMb = 28,
                shadowBufferMemoryMb = 8,
            ),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simFlow = MutableStateFlow(
            SimTelemetry(
                simFps = 45.0f,
                timeDilation = 1.0f,
                physicsFps = 45.0f,
                pingRttMs = 45L,
                packetLossRatio = 0f,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )

        composeRule.setContent {
            WithViewerFallbackResources {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val effectiveVramMb by host.effectiveVramBudgetMb.collectAsStateWithLifecycle()
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = true,
                        showRenderStats = false,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = effectiveVramMb,
                        developerMode = true,
                        onDisablePerfMonitor = {},
                        showLagMeter = true,
                        simTelemetryFlow = simFlow,
                        regionName = "Sandbox",
                        onDisableLagMeter = {},
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
            .assertTextContains("256/256MB", substring = true)
        val _ = composeRule.onNodeWithText("VRAM: 256/256MB", substring = true)
            .assertExists()

        // Expand Lag Meter to verify CLIENT_HIGH_VRAM cause is raised against the 256 MB cap.
        val lagPill = composeRule.onNodeWithTag("world_lag_meter_pill")
        val _ = lagPill.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("high graphics memory usage", substring = true, ignoreCase = true)
            .assertExists()
    }
}
