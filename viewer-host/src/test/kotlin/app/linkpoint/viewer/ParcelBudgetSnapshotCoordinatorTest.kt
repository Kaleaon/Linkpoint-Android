package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.LandScriptObjectEntry
import app.linkpoint.core.model.ParcelBudgetFootprint
import app.linkpoint.core.model.ParcelBudgetScope
import app.linkpoint.core.model.ScriptResourceSummary
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetAggregator
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ParcelBudgetSnapshotCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun fullRegionFootprint(): ParcelBudgetFootprint {
        val bitmap = ByteArray(512) { 0xFF.toByte() }
        return requireNotNull(ParcelBudgetFootprint.fromBitmap(bitmap))
    }

    private fun halfRegionFootprint(): ParcelBudgetFootprint {
        // Only x < 128m (cells 0..31 in each 64-cell row = first 4 bytes of each 8-byte row).
        val bitmap = ByteArray(512) { index ->
            if ((index % 8) < 4) 0xFF.toByte() else 0
        }
        return requireNotNull(ParcelBudgetFootprint.fromBitmap(bitmap))
    }

    private fun testScope(
        agentId: UUID = UUID(1L, 1L),
        regionHandle: Long = 1000L,
        localId: Int = 7,
        revision: Long = 1L,
        footprint: ParcelBudgetFootprint = fullRegionFootprint(),
        gridKey: String = GridCacheKey.DEFAULT,
    ): ParcelBudgetScope = ParcelBudgetScope(
        agentId = agentId,
        regionHandle = regionHandle,
        localId = localId,
        revision = revision,
        footprint = footprint,
        gridKey = gridKey,
    )

    @Test
    fun motionOnlySceneUpdatesTriggerZeroRebuildsWhileStructuralAndCostDataUpdatesRefresh() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scene = SceneStore()
        val objFullId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = objFullId,
                pcode = PCode.PRIM,
                position = Vec3(32f, 32f, 25f),
            ),
        )
        val activeScope = testScope()
        val buildCount = AtomicInteger(0)

        val coordinator = ParcelBudgetSnapshotCoordinator(
            scope = backgroundScope,
            sceneProvider = { scene },
            connectionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
            regionFlow = MutableStateFlow(null),
            parcelFlow = MutableStateFlow(null),
            agentPositionFlow = MutableStateFlow(Vec3(32f, 32f, 25f)),
            parcelPropertiesRevisionFlow = MutableStateFlow(1L),
            landResourcesReportFlow = MutableStateFlow(null),
            currentScopeProvider = { activeScope },
            referencePosProvider = { Vec3(32f, 32f, 25f) },
            residentTextureBytesLookup = { null },
            computeDispatcher = dispatcher,
            debounceMs = 120L,
            fallbackRefreshIntervalMs = 0L,
            snapshotBuilder = { s, refPos, report, texLookup, metric, includeRoot ->
                val _ = buildCount.incrementAndGet()
                ParcelBudgetAggregator.buildSnapshot(
                    scene = s,
                    referencePos = refPos,
                    landResourcesReport = report,
                    residentTextureBytesLookup = texLookup,
                    sortMetric = metric,
                    includeRoot = includeRoot,
                )
            },
        )

        val job = launch { coordinator.snapshotState.collect {} }
        runCurrent()
        assertEquals(1, buildCount.get())
        assertEquals(1, coordinator.snapshotState.value.snapshot.rows.size)
        assertNull(coordinator.snapshotState.value.snapshot.rows.single().landImpact)

        // Motion-only terse updates bump SceneStore.version but NOT structuralRevision -> 0 rebuilds.
        val versionBefore = scene.version
        val structuralBefore = scene.structuralRevision.value
        repeat(10) { step ->
            scene.process(
                Received(
                    Msg.ImprovedTerseObjectUpdate,
                    ObjectPackets.terse(101L, Vec3(32f + step * 0.2f, 32f, 25f)),
                ),
            )
        }
        assertTrue("SceneStore.version must bump on motion packets", scene.version > versionBefore)
        assertEquals("SceneStore.structuralRevision must stay unchanged on motion", structuralBefore, scene.structuralRevision.value)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals("Motion-only updates must trigger zero snapshot rebuilds", 1, buildCount.get())

        // Cost data update via updateObjectLocal bumps structuralRevision -> triggers rebuild after debounce.
        scene.updateObjectLocal(101L) { obj ->
            obj.copy(
                costData = ObjectCostData(
                    downloadWeight = 42.0,
                    physicsWeight = 1.0,
                    serverWeight = 1.0,
                    resourceCost = 42.0,
                ),
            )
        }
        advanceTimeBy(120L)
        runCurrent()
        assertEquals(2, buildCount.get())
        assertEquals(42, coordinator.snapshotState.value.snapshot.rows.single().landImpact)

        // Structural object add -> triggers rebuild after debounce.
        scene.putForTest(
            SimObject(
                localId = 202L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(40f, 40f, 25f),
            ),
        )
        advanceTimeBy(120L)
        runCurrent()
        assertEquals(3, buildCount.get())
        assertEquals(2, coordinator.snapshotState.value.snapshot.rows.size)

        job.cancel()
    }

    @Test
    fun avatarMovementInsideSameParcelTriggersZeroRebuildsAndLeavingParcelUpdatesScope() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(20f, 20f, 25f),
            ),
        )
        val footprint = halfRegionFootprint()
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(20f, 20f, 25f))
        val parcelRevisionFlow = MutableStateFlow(1L)
        val baseScope = testScope(footprint = footprint)
        val buildCount = AtomicInteger(0)

        val coordinator = ParcelBudgetSnapshotCoordinator(
            scope = backgroundScope,
            sceneProvider = { scene },
            connectionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
            regionFlow = MutableStateFlow(null),
            parcelFlow = MutableStateFlow(null),
            agentPositionFlow = agentPosFlow,
            parcelPropertiesRevisionFlow = parcelRevisionFlow,
            landResourcesReportFlow = MutableStateFlow(null),
            currentScopeProvider = {
                val pos = agentPosFlow.value
                if (pos != null && footprint.contains(pos)) {
                    baseScope.copy(revision = parcelRevisionFlow.value)
                } else {
                    null
                }
            },
            referencePosProvider = { agentPosFlow.value },
            residentTextureBytesLookup = { null },
            computeDispatcher = dispatcher,
            debounceMs = 120L,
            fallbackRefreshIntervalMs = 0L,
            snapshotBuilder = { s, refPos, report, texLookup, metric, includeRoot ->
                val _ = buildCount.incrementAndGet()
                ParcelBudgetAggregator.buildSnapshot(
                    scene = s,
                    referencePos = refPos,
                    landResourcesReport = report,
                    residentTextureBytesLookup = texLookup,
                    sortMetric = metric,
                    includeRoot = includeRoot,
                )
            },
        )

        val job = launch { coordinator.snapshotState.collect {} }
        runCurrent()
        assertEquals(1, buildCount.get())
        assertEquals(baseScope, coordinator.snapshotState.value.scope)

        // Walking inside the same parcel (x < 128m) must trigger zero rebuilds.
        agentPosFlow.value = Vec3(21.5f, 20.5f, 25f)
        agentPosFlow.value = Vec3(50f, 60f, 25f)
        agentPosFlow.value = Vec3(100f, 120f, 25f)
        advanceTimeBy(500L)
        runCurrent()
        assertEquals("Same-parcel avatar movement must trigger zero rebuilds", 1, buildCount.get())

        // Leaving the parcel (x >= 128m) clears scope to null without scanning.
        agentPosFlow.value = Vec3(200f, 20f, 25f)
        runCurrent()
        assertNull(coordinator.snapshotState.value.scope)
        assertTrue(coordinator.snapshotState.value.snapshot.rows.isEmpty())
        assertEquals(1, buildCount.get())

        // Re-entering parcel rebuilds immediately.
        agentPosFlow.value = Vec3(40f, 40f, 25f)
        runCurrent()
        assertNotNull(coordinator.snapshotState.value.scope)
        assertEquals(2, buildCount.get())

        job.cancel()
    }

    @Test
    fun sharedSubscribersReuseSingleBuildAndUnsubscribingStopsBackgroundWork() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(20f, 20f, 25f),
            ),
        )
        val activeScope = testScope()
        val buildCount = AtomicInteger(0)

        val coordinator = ParcelBudgetSnapshotCoordinator(
            scope = backgroundScope,
            sceneProvider = { scene },
            connectionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
            regionFlow = MutableStateFlow(null),
            parcelFlow = MutableStateFlow(null),
            agentPositionFlow = MutableStateFlow(Vec3(20f, 20f, 25f)),
            parcelPropertiesRevisionFlow = MutableStateFlow(1L),
            landResourcesReportFlow = MutableStateFlow(null),
            currentScopeProvider = { activeScope },
            referencePosProvider = { Vec3(20f, 20f, 25f) },
            residentTextureBytesLookup = { null },
            computeDispatcher = dispatcher,
            debounceMs = 120L,
            fallbackRefreshIntervalMs = 4_000L,
            snapshotBuilder = { s, refPos, report, texLookup, metric, includeRoot ->
                val _ = buildCount.incrementAndGet()
                ParcelBudgetAggregator.buildSnapshot(
                    scene = s,
                    referencePos = refPos,
                    landResourcesReport = report,
                    residentTextureBytesLookup = texLookup,
                    sortMetric = metric,
                    includeRoot = includeRoot,
                )
            },
        )

        // Zero builds while unsubscribed even as time advances and scene changes.
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(0, buildCount.get())

        // First subscriber (e.g. X-Ray) triggers one build.
        val xrayJob = launch { coordinator.snapshotState.collect {} }
        runCurrent()
        assertEquals(1, buildCount.get())

        // Second subscriber (e.g. Inspector sheet) reuses the live snapshot with zero duplicate scan.
        val inspectorJob = launch { coordinator.snapshotState.collect {} }
        runCurrent()
        assertEquals(1, buildCount.get())

        // Structural change while both subscribers are active triggers ONE shared build.
        scene.putForTest(
            SimObject(
                localId = 202L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(24f, 24f, 25f),
            ),
        )
        advanceTimeBy(120L)
        runCurrent()
        assertEquals(2, buildCount.get())

        // Unsubscribing both stops all background work including fallback refresh timer.
        xrayJob.cancel()
        inspectorJob.cancel()
        runCurrent()
        assertFalse(coordinator.snapshotState.value.initialized)

        scene.putForTest(
            SimObject(
                localId = 303L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(28f, 28f, 25f),
            ),
        )
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals("Background work must stop when all subscribers detach", 2, buildCount.get())
    }

    @Test
    fun landResourcesUpdatesExplicitRefreshFallbackTickAndRapidBurstsWorkAsExpected() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scene = SceneStore()
        val objId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(20f, 20f, 25f),
            ),
        )
        val activeScope = testScope()
        val landResourcesFlow = MutableStateFlow<Pair<ParcelBudgetScope, LandResourcesReport>?>(null)
        val buildCount = AtomicInteger(0)

        val coordinator = ParcelBudgetSnapshotCoordinator(
            scope = backgroundScope,
            sceneProvider = { scene },
            connectionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
            regionFlow = MutableStateFlow(null),
            parcelFlow = MutableStateFlow(null),
            agentPositionFlow = MutableStateFlow(Vec3(20f, 20f, 25f)),
            parcelPropertiesRevisionFlow = MutableStateFlow(1L),
            landResourcesReportFlow = landResourcesFlow,
            currentScopeProvider = { activeScope },
            referencePosProvider = { Vec3(20f, 20f, 25f) },
            residentTextureBytesLookup = { null },
            computeDispatcher = dispatcher,
            debounceMs = 120L,
            fallbackRefreshIntervalMs = 4_000L,
            snapshotBuilder = { s, refPos, report, texLookup, metric, includeRoot ->
                val _ = buildCount.incrementAndGet()
                ParcelBudgetAggregator.buildSnapshot(
                    scene = s,
                    referencePos = refPos,
                    landResourcesReport = report,
                    residentTextureBytesLookup = texLookup,
                    sortMetric = metric,
                    includeRoot = includeRoot,
                )
            },
        )

        val job = launch { coordinator.snapshotState.collect {} }
        runCurrent()
        assertEquals(1, buildCount.get())

        // Rapid structural burst coalesces into one rebuild.
        repeat(5) { idx ->
            scene.putForTest(
                SimObject(
                    localId = 200L + idx,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(25f + idx, 25f, 25f),
                ),
            )
            advanceTimeBy(20L)
        }
        advanceTimeBy(120L)
        runCurrent()
        assertEquals("Rapid structural burst must coalesce into one rebuild", 2, buildCount.get())
        assertEquals(6, coordinator.snapshotState.value.snapshot.rows.size)

        // LandResources update triggers immediate rebuild.
        val report = LandResourcesReport(
            summary = ScriptResourceSummary(
                usedMemoryBytes = 128L * 1024L,
                availableMemoryBytes = 1024L * 1024L,
                usedUrls = 2,
                availableUrls = 20,
            ),
            objects = listOf(
                LandScriptObjectEntry(
                    objectId = objId,
                    name = "Scripted Fountain",
                    ownerId = null,
                    memoryBytes = 128L * 1024L,
                    urls = 2,
                ),
            ),
        )
        landResourcesFlow.value = activeScope to report
        runCurrent()
        assertEquals(3, buildCount.get())
        assertEquals(128L, coordinator.snapshotState.value.snapshot.totalScriptMemoryKb)

        // Explicit refresh triggers immediate rebuild.
        coordinator.requestRefresh()
        runCurrent()
        assertEquals(4, buildCount.get())

        // Low-frequency fallback refresh fires after fallbackRefreshIntervalMs.
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(5, buildCount.get())

        job.cancel()
    }

    @Test
    fun buildSnapshotExecutesOffCallingThreadOnComputeDispatcher() = runBlocking {
        // Executor-backed dispatcher, not a real dispatcher (guardrail).
        val bgExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "parcel-budget-bg-worker").apply { isDaemon = true }
        }
        val bgDispatcher = bgExecutor.asCoroutineDispatcher()
        val hostScope = CoroutineScope(SupervisorJob() + bgDispatcher)
        val callingThreadName = Thread.currentThread().name
        val observedBuildThread = CompletableDeferred<String>()
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(20f, 20f, 25f),
            ),
        )
        val activeScope = testScope()

        try {
            val coordinator = ParcelBudgetSnapshotCoordinator(
                scope = hostScope,
                sceneProvider = { scene },
                connectionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
                regionFlow = MutableStateFlow(null),
                parcelFlow = MutableStateFlow(null),
                agentPositionFlow = MutableStateFlow(Vec3(20f, 20f, 25f)),
                parcelPropertiesRevisionFlow = MutableStateFlow(1L),
                landResourcesReportFlow = MutableStateFlow(null),
                currentScopeProvider = { activeScope },
                referencePosProvider = { Vec3(20f, 20f, 25f) },
                residentTextureBytesLookup = { null },
                computeDispatcher = bgDispatcher,
                debounceMs = 0L,
                fallbackRefreshIntervalMs = 0L,
                snapshotBuilder = { s, refPos, report, texLookup, metric, includeRoot ->
                    val _ = observedBuildThread.complete(Thread.currentThread().name)
                    ParcelBudgetAggregator.buildSnapshot(
                        scene = s,
                        referencePos = refPos,
                        landResourcesReport = report,
                        residentTextureBytesLookup = texLookup,
                        sortMetric = metric,
                        includeRoot = includeRoot,
                    )
                },
            )

            val collectJob = launch { coordinator.snapshotState.collect {} }
            val buildThread = withTimeout(5_000L) { observedBuildThread.await() }
            assertTrue(
                "Expected build on compute dispatcher thread, got '$buildThread'",
                buildThread.startsWith("parcel-budget-bg-worker"),
            )
            assertNotEquals(callingThreadName, buildThread)
            collectJob.cancel()
        } finally {
            hostScope.cancel()
            bgExecutor.shutdownNow()
        }
    }

    @Test
    fun gridCapabilityProfileChangeRecomputesScopeAndIgnoresCachedLandResourcesReportFromPriorGrid() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scene = SceneStore()
        val objId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(20f, 20f, 25f),
            ),
        )
        val footprint = fullRegionFootprint()
        val gridProfileFlow = MutableStateFlow(GridCapabilityProfile(gridCacheKey = "osgrid"))
        val scopeOnOsgrid = testScope(footprint = footprint, gridKey = "osgrid")
        val scopeOnKitely = testScope(footprint = footprint, gridKey = "kitely")
        val reportOnOsgrid = LandResourcesReport(
            summary = ScriptResourceSummary(
                usedMemoryBytes = 256L * 1024L,
                availableMemoryBytes = 1024L * 1024L,
                usedUrls = 3,
                availableUrls = 20,
            ),
            objects = listOf(
                LandScriptObjectEntry(
                    objectId = objId,
                    name = "OSGrid Scripted Fountain",
                    ownerId = null,
                    memoryBytes = 256L * 1024L,
                    urls = 3,
                ),
            ),
        )
        val landResourcesFlow = MutableStateFlow<Pair<ParcelBudgetScope, LandResourcesReport>?>(
            scopeOnOsgrid to reportOnOsgrid,
        )
        val buildCount = AtomicInteger(0)

        val coordinator = ParcelBudgetSnapshotCoordinator(
            scope = backgroundScope,
            sceneProvider = { scene },
            connectionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
            regionFlow = MutableStateFlow(null),
            parcelFlow = MutableStateFlow(null),
            agentPositionFlow = MutableStateFlow(Vec3(20f, 20f, 25f)),
            parcelPropertiesRevisionFlow = MutableStateFlow(1L),
            landResourcesReportFlow = landResourcesFlow,
            currentScopeProvider = {
                testScope(footprint = footprint, gridKey = gridProfileFlow.value.gridCacheKey)
            },
            referencePosProvider = { Vec3(20f, 20f, 25f) },
            residentTextureBytesLookup = { null },
            gridCapabilityProfileFlow = gridProfileFlow,
            computeDispatcher = dispatcher,
            debounceMs = 0L,
            fallbackRefreshIntervalMs = 0L,
            snapshotBuilder = { s, refPos, report, texLookup, metric, includeRoot ->
                val _ = buildCount.incrementAndGet()
                ParcelBudgetAggregator.buildSnapshot(
                    scene = s,
                    referencePos = refPos,
                    landResourcesReport = report,
                    residentTextureBytesLookup = texLookup,
                    sortMetric = metric,
                    includeRoot = includeRoot,
                )
            },
        )

        val job = launch { coordinator.snapshotState.collect {} }
        runCurrent()
        assertEquals(1, buildCount.get())
        assertEquals(scopeOnOsgrid, coordinator.snapshotState.value.scope)
        assertEquals(256L, coordinator.snapshotState.value.snapshot.totalScriptMemoryKb)

        // Switching grid capability profile recomputes scope and drops prior-grid LandResourcesReport.
        gridProfileFlow.value = GridCapabilityProfile(gridCacheKey = "kitely")
        runCurrent()
        assertEquals(2, buildCount.get())
        assertEquals(scopeOnKitely, coordinator.snapshotState.value.scope)
        assertNull(coordinator.snapshotState.value.snapshot.totalScriptMemoryKb)

        job.cancel()
    }
}
