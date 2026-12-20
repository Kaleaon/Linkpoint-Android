package app.linkpoint.core

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpResponse
import app.linkpoint.core.inventory.AisTransport
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveLatencyMetricsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun budgetsParseSplitCapabilityThresholdsAndPerTypeCompletionRatios() {
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_GET_TEXTURE_MS" to "1200",
                "OPENSIM_BUDGET_GET_MESH2_MS" to "1400",
                "OPENSIM_BUDGET_SCULPT_FETCH_MS" to "1100",
                "OPENSIM_BUDGET_VIEWER_ASSET_MS" to "1300",
                "OPENSIM_BUDGET_EVENT_QUEUE_DELIVERY_MS" to "900",
                "OPENSIM_BUDGET_AIS_OUTFIT_MS" to "800",
                "OPENSIM_BUDGET_MIN_ASSET_COMPLETION_RATIO" to "0.92",
                "OPENSIM_BUDGET_MIN_TEXTURE_COMPLETION_RATIO" to "0.95",
                "OPENSIM_BUDGET_MIN_MESH_COMPLETION_RATIO" to "0.98",
                "OPENSIM_BUDGET_MIN_SCULPT_COMPLETION_RATIO" to "0.90",
                "OPENSIM_BUDGET_MIN_VIEWER_ASSET_COMPLETION_RATIO" to "0.99",
            ),
        )

        assertEquals(BudgetEnforcementMode.STRICT, budgets.enforcementMode)
        assertEquals(1200L, budgets.getTextureMs)
        assertEquals(1400L, budgets.getMesh2Ms)
        assertEquals(1100L, budgets.sculptFetchMs)
        assertEquals(1300L, budgets.viewerAssetMs)
        assertEquals(900L, budgets.eventQueueDeliveryMs)
        assertEquals(800L, budgets.aisOutfitMs)
        assertEquals(0.92, budgets.minAssetCompletionRatio, 1e-6)
        assertEquals(0.95, budgets.minTextureCompletionRatio, 1e-6)
        assertEquals(0.98, budgets.minMeshCompletionRatio, 1e-6)
        assertEquals(0.90, budgets.minSculptCompletionRatio, 1e-6)
        assertEquals(0.99, budgets.minViewerAssetCompletionRatio, 1e-6)
    }

    @Test
    fun recorderPersistsSplitCapabilitiesPerTypeRatiosAndUnsupportedMarker() {
        val outDir = tempFolder.newFolder("split-metrics")
        var fakeClock = 5_000L
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_GET_TEXTURE_MS" to "1000",
                "OPENSIM_BUDGET_GET_MESH2_MS" to "1000",
                "OPENSIM_BUDGET_SCULPT_FETCH_MS" to "1000",
                "OPENSIM_BUDGET_VIEWER_ASSET_MS" to "1000",
                "OPENSIM_BUDGET_EVENT_QUEUE_DELIVERY_MS" to "1000",
                "OPENSIM_BUDGET_MIN_MESH_COMPLETION_RATIO" to "0.95",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "splitCapsPass",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { fakeClock },
            clockUtc = { "2026-12-19T00:00:00Z" },
        )
        fakeClock = 5_400L
        recorder.recordOperation("get_texture", 180L, budgets.getTextureMs)
        recorder.recordOperation("get_mesh2", 210L, budgets.getMesh2Ms)
        recorder.recordOperation("sculpt_fetch", 95L, budgets.sculptFetchMs)
        recorder.recordOperation("viewer_asset", 120L, budgets.viewerAssetMs)
        recorder.recordOperation("event_queue_get", 150L, budgets.eventQueueDeliveryMs)
        recorder.recordUnsupportedOperation("ais3_cof", "InventoryAPIv3 capability not advertised by simulator")
        recorder.recordTypedAssetCompletion("get_texture", requested = 10, decoded = 10, failed = 0)
        recorder.recordTypedAssetCompletion("get_mesh2", requested = 20, decoded = 20, failed = 0)
        recorder.recordAssetCompletion(requested = 30, decoded = 30, failed = 0)

        val report = recorder.finishAndEnforce()
        assertEquals("PASS", report.status)
        assertTrue(report.budgetViolations.isEmpty())

        val jsonFile = outDir.resolve("OpenSimLiveTest-splitCapsPass.json")
        assertTrue(jsonFile.isFile)
        val decoded = Json.decodeFromString<LiveLatencyReport>(jsonFile.readText(Charsets.UTF_8))
        assertEquals(report, decoded)
        val aisOp = decoded.operations.single { it.name == "ais3_cof" }
        assertEquals("UNSUPPORTED", aisOp.status)
        assertTrue(aisOp.withinBudget)
        assertEquals("InventoryAPIv3 capability not advertised by simulator", aisOp.note)
        assertEquals(20, decoded.assetsByType["get_mesh2"]?.decoded)
    }

    @Test
    fun typedAssetCompletionBreachThrowsInStrictMode() {
        val outDir = tempFolder.newFolder("typed-breach")
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_MIN_TEXTURE_COMPLETION_RATIO" to "0.95",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimWorkloadBenchmarkTest",
            testName = "dense-pbr",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { 100L },
            clockUtc = { "2026-12-19T00:00:00Z" },
        )
        recorder.recordTypedAssetCompletion("get_texture", requested = 10, decoded = 8, failed = 2)

        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected strict breach to throw AssertionError", err)
        assertTrue(err!!.message.orEmpty().contains("get_texture"))
        val report = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimWorkloadBenchmarkTest-dense-pbr.json").readText(Charsets.UTF_8),
        )
        assertEquals("FAIL", report.status)
        assertFalse(report.assetsByType.getValue("get_texture").withinBudget)
    }

    @Test
    fun eventQueueOnPollElapsedMeasuresTransientRecoveryAndDeliveryLatency() = runTest {
        var fakeClock = 1_000L
        var calls = 0
        val pollObservations = ArrayList<Pair<Long, Int>>()
        val transientFailures = ArrayList<Int>()
        val deliveredEvents = ArrayList<String>()

        val fakeHttp = object : Http {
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
            ): HttpResponse {
                calls++
                return if (calls == 1) {
                    fakeClock += 40L
                    HttpResponse(503, "transient error".toByteArray())
                } else {
                    fakeClock += 125L
                    val xml = Llsd.toXml(
                        mapOf(
                            "id" to 7,
                            "events" to listOf(
                                mapOf("message" to "TeleportFinish", "body" to mapOf("ok" to true)),
                            ),
                        ),
                    )
                    HttpResponse(200, xml.toByteArray())
                }
            }
        }

        val eq = EventQueue(
            http = fakeHttp,
            url = "http://127.0.0.1:9002/caps/eq",
            baseBackoffMs = 0L,
            clock = { fakeClock },
        )
        var exit: EventQueueExit? = null
        val job = launch {
            exit = eq.run(
                scope = this,
                onEvent = { ev ->
                    deliveredEvents += ev.message
                    this.cancel()
                },
                onTransientFailure = { count, _ -> transientFailures += count },
                onPollElapsed = { elapsedMs, status -> pollObservations += elapsedMs to status },
            )
        }
        job.join()

        assertEquals(listOf(1), transientFailures)
        assertEquals(listOf("TeleportFinish"), deliveredEvents)
        assertEquals(listOf(40L to 503, 125L to 200), pollObservations)
        assertTrue(exit == null || exit == EventQueueExit.CANCELLED)

        val outDir = tempFolder.newFolder("eq-metrics")
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_EVENT_QUEUE_DELIVERY_MS" to "500",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveSessionTest",
            testName = "eventQueueRecovery",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { fakeClock },
            clockUtc = { "2026-12-19T00:00:00Z" },
        )
        recorder.recordOperation(
            name = "event_queue_get",
            elapsedMs = pollObservations.last().first,
            budgetMs = budgets.eventQueueDeliveryMs,
            samplesMs = pollObservations.filter { it.second == 200 }.map { it.first },
        )
        val report = recorder.finishAndEnforce()
        assertEquals("PASS", report.status)
        assertEquals(125L, report.operations.single().elapsedMs)
    }

    @Test
    fun aisClientOperationLatencyCanBeRecordedAndStrictlyEnforced() = runTest {
        var fakeClock = 10_000L
        val transport = object : AisTransport {
            override suspend fun execute(
                method: String,
                url: String,
                body: String?,
                headers: Map<String, String>,
            ): AisHttpResponse {
                fakeClock += 320L
                val xml = Llsd.toXml(mapOf("category_id" to "11111111-1111-4111-8111-111111111111"))
                return AisHttpResponse(200, xml)
            }
        }
        val ais = AisClient(transport, "http://127.0.0.1:9002/caps/ais3", clockMs = { fakeClock }, delayFn = {})
        val start = fakeClock
        val created = ais.createFolder("00000000-0000-0000-0000-000000000001", "LinkpointLiveAisProbe")
        val elapsed = fakeClock - start
        assertEquals("11111111-1111-4111-8111-111111111111", created)

        val outDir = tempFolder.newFolder("ais-metrics")
        val strictBudgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_AIS_OUTFIT_MS" to "200",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveSessionTest",
            testName = "ais3CofBreach",
            budgets = strictBudgets,
            outputDir = outDir,
            monotonicMs = { fakeClock },
            clockUtc = { "2026-12-19T00:00:00Z" },
        )
        recorder.recordOperation("ais3_cof", elapsed, strictBudgets.aisOutfitMs)
        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected AIS3 budget breach to fail in strict mode", err)
        assertTrue(err!!.message.orEmpty().contains("ais3_cof"))
        assertTrue(err.message.orEmpty().contains("320ms"))
    }
}
