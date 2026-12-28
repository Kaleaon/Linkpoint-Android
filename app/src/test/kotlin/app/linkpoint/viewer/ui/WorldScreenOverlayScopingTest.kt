package app.linkpoint.viewer.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class WorldScreenOverlayScopingTest {
    private object EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun insertBottomUp(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun remove(
            index: Int,
            count: Int,
        ) = Unit

        override fun move(
            from: Int,
            to: Int,
            count: Int,
        ) = Unit

        override fun onClear() = Unit
    }

    private object ImmediateFrameClock : MonotonicFrameClock {
        private var frameTimeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frameTimeNanos += 16_000_000L
            return onFrame(frameTimeNanos)
        }
    }

    private fun startedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.STARTED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    @Composable
    private fun ScopedMinimapGuardHarness(
        miniMapState: MiniMapState,
        nearbyFlow: StateFlow<List<NearbyAvatar>>,
        onChildComposed: (Int) -> Unit,
    ) {
        if (!miniMapState.visible) return
        val nearbyAvatars by nearbyFlow.collectAsStateWithLifecycle()
        onChildComposed(nearbyAvatars.size)
    }

    @Composable
    private fun ScopedLagMeterGuardHarness(
        showLagMeter: Boolean,
        simTelemetryFlow: StateFlow<SimTelemetry>,
        onChildComposed: (Long) -> Unit,
    ) {
        if (!showLagMeter) return
        val simTelemetry by simTelemetryFlow.collectAsStateWithLifecycle()
        onChildComposed(simTelemetry.updatedAtMs)
    }

    private fun readWorldUiSource(filename: String): String = listOf(
        File("src/main/kotlin/app/linkpoint/viewer/ui/$filename"),
        File("app/src/main/kotlin/app/linkpoint/viewer/ui/$filename"),
    ).first { it.exists() }.readText()

    private fun readWorldStatsOverlaySource(): String {
        val file =
            listOf(
                File("src/main/kotlin/app/linkpoint/viewer/ui/WorldStatsOverlay.kt"),
                File("app/src/main/kotlin/app/linkpoint/viewer/ui/WorldStatsOverlay.kt"),
            ).first { it.exists() }
        return file.readText()
    }

    private fun readWorldMinimapHudSource(): String {
        val file =
            listOf(
                File("src/main/kotlin/app/linkpoint/viewer/ui/WorldMinimapHud.kt"),
                File("app/src/main/kotlin/app/linkpoint/viewer/ui/WorldMinimapHud.kt"),
            ).first { it.exists() }
        return file.readText()
    }

    @Test
    fun hiddenOverlaysDoNotRecomposeRootScopeOnNearbyOrTelemetryEmissions() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val nearbyFlow = MutableStateFlow<List<NearbyAvatar>>(emptyList())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val latestWorldStatsFlow = MutableStateFlow(WorldStats())
        val simTelemetryFlow = MutableStateFlow(SimTelemetry())

        var miniMapState by mutableStateOf(MiniMapState(visible = false))
        var perfMonitorEnabled by mutableStateOf(false)
        var showRenderStats by mutableStateOf(false)
        var showLagMeter by mutableStateOf(false)
        var lagMeterHarnessVisible by mutableStateOf(false)

        var rootRecompositions = 0
        var minimapChildRecompositions = 0
        var lastMinimapAvatarCount = -1
        var lagMeterChildRecompositions = 0
        var lastLagMeterUpdatedAtMs = -1L

        fun TestScope.flushCompose() {
            Snapshot.sendApplyNotifications()
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            advanceUntilIdle()
        }

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    rootRecompositions++
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = perfMonitorEnabled,
                        showRenderStats = showRenderStats,
                        latestWorldStatsFlow = latestWorldStatsFlow,
                        preloadTelemetryFlow = preloadTelemetryFlow,
                        vramBudgetMb = 256,
                        developerMode = false,
                        onDisablePerfMonitor = { perfMonitorEnabled = false },
                        showLagMeter = showLagMeter,
                        simTelemetryFlow = simTelemetryFlow,
                    )
                    ScopedMinimapGuardHarness(
                        miniMapState = miniMapState,
                        nearbyFlow = nearbyFlow,
                        onChildComposed = { count ->
                            minimapChildRecompositions++
                            lastMinimapAvatarCount = count
                        },
                    )
                    ScopedLagMeterGuardHarness(
                        showLagMeter = lagMeterHarnessVisible,
                        simTelemetryFlow = simTelemetryFlow,
                        onChildComposed = { updatedAtMs ->
                            lagMeterChildRecompositions++
                            lastLagMeterUpdatedAtMs = updatedAtMs
                        },
                    )
                }
            }
            flushCompose()

            assertEquals("Initial composition must run root once", 1, rootRecompositions)
            assertEquals("Hidden minimap child must not collect or render", 0, minimapChildRecompositions)
            assertEquals("Hidden minimap must not subscribe to nearbyFlow", 0, nearbyFlow.subscriptionCount.value)
            assertEquals(
                "Hidden perf monitor must not subscribe to preloadTelemetryFlow",
                0,
                preloadTelemetryFlow.subscriptionCount.value,
            )
            assertEquals(
                "Hidden stats overlays must not subscribe to latestWorldStatsFlow",
                0,
                latestWorldStatsFlow.subscriptionCount.value,
            )
            assertEquals(
                "Hidden lag meter must not subscribe to simTelemetryFlow",
                0,
                simTelemetryFlow.subscriptionCount.value,
            )

            // Emit multiple CoarseLocationUpdate nearby lists, preload telemetry updates, world stats, and 1 Hz simTelemetry updates.
            repeat(5) { idx ->
                nearbyFlow.value =
                    listOf(
                        NearbyAvatar(
                            id = UUID(0L, idx.toLong() + 1L),
                            name = "Resident $idx",
                            x = 128 + idx,
                            y = 128,
                            z = 25,
                            distance = 5.0 + idx,
                        ),
                    )
                preloadTelemetryFlow.value =
                    PredictivePreloadTelemetry(
                        enabled = true,
                        outerZoneObjects = idx + 1,
                        queuedThisPass = idx,
                        totalMipsQueued = idx.toLong(),
                        lastPassTimestampMs = 1_000L + idx * 120L,
                    )
                latestWorldStatsFlow.value = WorldStats(fps = 60 - idx, drawn = 100 + idx)
                simTelemetryFlow.value =
                    SimTelemetry(
                        simFps = 45.0f - idx,
                        timeDilation = 1.0f - idx * 0.02f,
                        updatedAtMs = 1_000L + idx * 1_000L,
                    )
                flushCompose()
            }

            assertEquals(
                "Root scope must not recompose when nearby, telemetry, stats, or simTelemetry emit while overlays are hidden",
                1,
                rootRecompositions,
            )
            assertEquals(0, minimapChildRecompositions)
            assertEquals(0, lagMeterChildRecompositions)
            assertEquals(0, simTelemetryFlow.subscriptionCount.value)

            // Showing the minimap should subscribe only in the child scope; subsequent nearby emissions must not recompose root.
            miniMapState = MiniMapState(visible = true)
            flushCompose()
            val rootCountAfterToggle = rootRecompositions
            assertEquals(1, minimapChildRecompositions)
            assertEquals(1, lastMinimapAvatarCount)
            assertEquals(1, nearbyFlow.subscriptionCount.value)

            nearbyFlow.value =
                listOf(
                    NearbyAvatar(
                        id = UUID(0L, 100L),
                        name = "Resident A",
                        x = 130,
                        y = 128,
                        z = 25,
                        distance = 2.0,
                    ),
                    NearbyAvatar(
                        id = UUID(0L, 101L),
                        name = "Resident B",
                        x = 135,
                        y = 128,
                        z = 25,
                        distance = 7.0,
                    ),
                )
            flushCompose()

            assertEquals(
                "Emitting to nearbyFlow while minimap is visible must not recompose the root scope",
                rootCountAfterToggle,
                rootRecompositions,
            )
            assertEquals(2, minimapChildRecompositions)
            assertEquals(2, lastMinimapAvatarCount)

            // Showing the lag meter should subscribe to simTelemetryFlow only in the child scope; subsequent 1 Hz emissions must not recompose root.
            lagMeterHarnessVisible = true
            flushCompose()
            val rootCountAfterLagMeterToggle = rootRecompositions
            assertEquals(1, lagMeterChildRecompositions)
            assertEquals(5_000L, lastLagMeterUpdatedAtMs)
            assertEquals(1, simTelemetryFlow.subscriptionCount.value)

            simTelemetryFlow.value =
                SimTelemetry(
                    simFps = 42.5f,
                    timeDilation = 0.96f,
                    updatedAtMs = 6_000L,
                )
            flushCompose()

            assertEquals(
                "Emitting to simTelemetryFlow while lag meter is visible must not recompose the root scope",
                rootCountAfterLagMeterToggle,
                rootRecompositions,
            )
            assertEquals(2, lagMeterChildRecompositions)
            assertEquals(6_000L, lastLagMeterUpdatedAtMs)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun worldScreenRootDoesNotCollectOverlayFlowsAndGatesStatsPolling() {
        val root = readWorldUiSource("WorldScreen.kt")
        val active = readWorldUiSource("WorldScreenActiveContent.kt")
        val viewport = readWorldUiSource("WorldViewportAndOverlayHost.kt")
        val topHud = readWorldUiSource("WorldHudTopOverlay.kt")
        val inputEffects = readWorldUiSource("WorldInputHandlerEffects.kt")
        val statsSrc = readWorldStatsOverlaySource()
        val minimapSrc = readWorldMinimapHudSource()
        val overlayHelpersStart = statsSrc.indexOf("internal fun WorldStatsAndPerformanceOverlay(")
        assertTrue("WorldStatsAndPerformanceOverlay must exist in WorldStatsOverlay.kt", overlayHelpersStart >= 0)
        val rootBody = listOf(
            root,
            active,
            viewport,
            topHud,
            inputEffects,
            KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui", symbolName = "WorldScreenState"),
            KotlinPackageSourceLookup.readPackageSource(
                "app",
                "app.linkpoint.viewer.ui",
                symbolName = "SyncRendererGraphicsAndDeviceSettings",
            ),
            KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui", symbolName = "solveActive2dClusterLayout"),
        ).joinToString("\n")

        val forbiddenRootSnippets =
            listOf(
                "host.session.nearby.collectAsStateWithLifecycle()",
                "host.predictivePreloadTelemetry.collectAsStateWithLifecycle()",
                "host.latestWorldStats.collectAsStateWithLifecycle()",
                "host.session.simTelemetry.collectAsStateWithLifecycle()",
                "var stats by remember { mutableStateOf(renderer.stats) }",
            )
        forbiddenRootSnippets.forEach { snippet ->
            assertFalse("WorldScreen root must not contain $snippet", rootBody.contains(snippet))
        }
        val requiredRootSnippets = listOf(
            root to "WorldScreenActiveContent(",
            active to "WorldViewportAndOverlayHost(",
            active to "WorldInputHandlerEffects()",
            viewport to "WorldHudTopOverlay(",
            topHud to "WorldStatsAndPerformanceOverlay(",
            inputEffects to "val hasActiveStatsConsumer =",
            inputEffects to "host.latestWorldStats.subscriptionCount.value > 0",
            inputEffects to "if (hasActiveStatsConsumer) {\n                host.updateLatestWorldStats(renderer.stats)",
        )
        requiredRootSnippets.forEach { (source, snippet) ->
            assertTrue("WorldScreen extracted host must contain $snippet", source.contains(snippet))
        }

        val hudStart = minimapSrc.indexOf("fun BoxScope.WorldMinimapHud(")
        assertTrue("WorldMinimapHud must exist in WorldMinimapHud.kt", hudStart >= 0)
        val hudBody = minimapSrc.substring(hudStart)
        val guardIdx = hudBody.indexOf("if (!showMinimap || !miniMapState.visible || !rlvaCanShowMinimap) return")
        val nearbyIdx = hudBody.indexOf("val nearbyAvatars by host.session.nearby.collectAsStateWithLifecycle()")
        assertTrue("WorldMinimapHud must keep visibility guard", guardIdx >= 0)
        assertTrue(
            "WorldMinimapHud must collect host.session.nearby strictly after the visibility guard",
            nearbyIdx > guardIdx,
        )

        val statsOverlayEnd = statsSrc.indexOf("private fun WorldScopedPerformanceMonitorOverlay(")
        val lagMeterOverlayStart = statsSrc.indexOf("private fun WorldScopedLagMeterOverlay(")
        assertTrue("WorldScopedPerformanceMonitorOverlay must exist in WorldStatsOverlay.kt", statsOverlayEnd > overlayHelpersStart)
        assertTrue("WorldScopedLagMeterOverlay must follow WorldScopedPerformanceMonitorOverlay", lagMeterOverlayStart > statsOverlayEnd)
        val statsOverlayBody = statsSrc.substring(overlayHelpersStart, statsOverlayEnd)
        val statsGuardIdx = statsOverlayBody.indexOf("if (!perfMonitorEnabled && !showRenderStats) return")
        val statsCollectIdx = statsOverlayBody.indexOf("val stats by latestWorldStatsFlow.collectAsStateWithLifecycle()")
        assertTrue(
            "WorldStatsAndPerformanceOverlay must collect latestWorldStatsFlow strictly after visibility guard",
            statsGuardIdx >= 0 && statsCollectIdx > statsGuardIdx,
        )

        val perfOverlayBody = statsSrc.substring(statsOverlayEnd, lagMeterOverlayStart)
        val lagMeterOverlayBody = statsSrc.substring(lagMeterOverlayStart)
        listOf(
            "val preloadTelemetry by preloadTelemetryFlow.collectAsStateWithLifecycle()",
            "val simTelemetry by simTelemetryFlow.collectAsStateWithLifecycle()",
        ).forEach { snippet ->
            assertTrue(
                "WorldScopedPerformanceMonitorOverlay must collect $snippet inside the scoped child",
                perfOverlayBody.contains(snippet),
            )
        }
        assertTrue(
            "WorldScopedLagMeterOverlay must collect simTelemetryFlow inside the scoped child",
            lagMeterOverlayBody.contains("val simTelemetry by simTelemetryFlow.collectAsStateWithLifecycle()"),
        )
    }
}
