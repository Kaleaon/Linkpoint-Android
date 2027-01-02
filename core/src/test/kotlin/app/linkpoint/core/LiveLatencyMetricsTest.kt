package app.linkpoint.core

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpResponse
import app.linkpoint.core.inventory.AisTransport
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.UrlConnectionHttp
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class LiveLatencyMetricsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun regionArrivalMeasuresBeforeConnectReturnsAndRejectsAlreadyReadyState() = runTest {
        val region = MutableStateFlow<String?>(null)
        var now = 1_000L
        val elapsed = measureConnectionArrivalNanos(
            state = region,
            arrived = { it != null },
            nanoTime = { now },
        ) {
            now = 12_001_000L
            region.value = "Ready"
            yield()
            now = 99_001_000L
        }
        assertEquals(12_000_000L, elapsed)
        assertEquals(12.0, LiveLatencyRecorder.nanosToElapsedMs(elapsed), 0.0)
        val rejected = runCatching {
            measureConnectionArrivalNanos(region, { it != null }, { now }) { error("Must not reconnect") }
        }
        assertTrue(rejected.exceptionOrNull() is IllegalStateException)
        region.value = null
        val zero = runCatching {
            measureConnectionArrivalNanos(region, { it != null }, { now }) { region.value = "Ready" }
        }
        assertTrue(zero.exceptionOrNull() is IllegalStateException)
    }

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
        val errorPollObservations = ArrayList<Pair<Long, Int>>()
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
                onErrorPoll = { elapsedMs, status -> errorPollObservations += elapsedMs to status },
            )
        }
        job.join()

        assertEquals(listOf(1), transientFailures)
        assertEquals(listOf("TeleportFinish"), deliveredEvents)
        assertEquals(listOf(40L to 503), errorPollObservations)
        assertEquals(listOf(125L to 200), pollObservations)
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
        assertEquals(125.0, report.operations.single().elapsedMs, 1e-6)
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

    @Test
    fun calibratedDefaultsAreTightAndComputeP50AndP95Accurately() {
        val defaults = LiveLatencyBudgets()
        assertEquals(5_000L, defaults.loginMs)
        assertEquals(10_000L, defaults.objectStreamingMs)
        assertEquals(12_000L, defaults.assetFetchMs)
        assertEquals(8_000L, defaults.getTextureMs)
        assertEquals(8_000L, defaults.getMesh2Ms)
        assertEquals(5_000L, defaults.eventQueueDeliveryMs)
        assertEquals(5_000L, defaults.aisOutfitMs)
        assertEquals(15_000L, defaults.chatEchoMs)
        assertEquals(45_000L, defaults.interRegionTeleportMs)
        assertEquals(150L, defaults.maxPingRttMs)
        assertEquals(0.01f, defaults.maxPacketLossRatio, 1e-6f)

        val envDefaults = LiveLatencyBudgets.fromEnv(emptyMap())
        assertEquals(defaults.chatEchoMs, envDefaults.chatEchoMs)
        assertEquals(defaults.interRegionTeleportMs, envDefaults.interRegionTeleportMs)

        val samples = listOf(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L)
        assertEquals(50L, LiveLatencyRecorder.computeP50(samples))
        assertEquals(100L, LiveLatencyRecorder.computeP95(samples))
        assertEquals(42L, LiveLatencyRecorder.computeP50(listOf(42L)))
        assertEquals(42L, LiveLatencyRecorder.computeP95(listOf(42L)))
    }

    @Test
    fun recordCapabilityLatencyTracksSeparateP50AndP95ForAllFourCapabilities() {
        val outDir = tempFolder.newFolder("cap-percentiles")
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_GET_TEXTURE_P50_MS" to "100",
                "OPENSIM_BUDGET_GET_TEXTURE_P95_MS" to "250",
                "OPENSIM_BUDGET_GET_MESH2_P50_MS" to "120",
                "OPENSIM_BUDGET_GET_MESH2_P95_MS" to "300",
                "OPENSIM_BUDGET_EVENT_QUEUE_GET_P50_MS" to "150",
                "OPENSIM_BUDGET_EVENT_QUEUE_GET_P95_MS" to "400",
                "OPENSIM_BUDGET_AIS3_P50_MS" to "80",
                "OPENSIM_BUDGET_AIS3_P95_MS" to "200",
            ),
        )
        assertEquals(100L, budgets.getTextureP50Ms)
        assertEquals(250L, budgets.getTextureP95Ms)
        assertEquals(120L, budgets.getMesh2P50Ms)
        assertEquals(300L, budgets.getMesh2P95Ms)
        assertEquals(150L, budgets.eventQueueGetP50Ms)
        assertEquals(400L, budgets.eventQueueGetP95Ms)
        assertEquals(80L, budgets.ais3P50Ms)
        assertEquals(200L, budgets.ais3P95Ms)

        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "capabilityPercentilesPass",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { 1_000L },
            clockUtc = { "2026-12-20T00:00:00Z" },
        )
        recorder.recordCapabilityLatency(
            capability = "GetTexture",
            elapsedMs = 400L,
            samplesMs = listOf(20L, 40L, 60L, 80L, 180L),
            budgetMs = budgets.getTextureMs,
            p50BudgetMs = budgets.getTextureP50Ms,
            p95BudgetMs = budgets.getTextureP95Ms,
        )
        recorder.recordCapabilityLatency(
            capability = "GetMesh2",
            elapsedMs = 450L,
            samplesMs = listOf(30L, 50L, 70L, 90L, 220L),
            budgetMs = budgets.getMesh2Ms,
            p50BudgetMs = budgets.getMesh2P50Ms,
            p95BudgetMs = budgets.getMesh2P95Ms,
        )
        recorder.recordCapabilityLatency(
            capability = "EventQueueGet",
            elapsedMs = 500L,
            samplesMs = listOf(40L, 60L, 90L, 120L, 350L),
            budgetMs = budgets.eventQueueDeliveryMs,
            p50BudgetMs = budgets.eventQueueGetP50Ms,
            p95BudgetMs = budgets.eventQueueGetP95Ms,
        )
        recorder.recordCapabilityLatency(
            capability = "AIS3",
            elapsedMs = 200L,
            samplesMs = listOf(15L, 25L, 35L, 45L, 110L),
            budgetMs = budgets.aisOutfitMs,
            p50BudgetMs = budgets.ais3P50Ms,
            p95BudgetMs = budgets.ais3P95Ms,
        )

        val report = recorder.finishAndEnforce()
        assertEquals("PASS", report.status)
        assertTrue(report.budgetViolations.isEmpty())
        val byName = report.operations.associateBy { it.name }
        assertEquals(60L, byName.getValue("get_texture").p50Ms)
        assertEquals(180L, byName.getValue("get_texture").p95Ms)
        assertEquals(70L, byName.getValue("get_mesh2").p50Ms)
        assertEquals(220L, byName.getValue("get_mesh2").p95Ms)
        assertEquals(90L, byName.getValue("event_queue_get").p50Ms)
        assertEquals(350L, byName.getValue("event_queue_get").p95Ms)
        assertEquals(35L, byName.getValue("ais3_cof").p50Ms)
        assertEquals(110L, byName.getValue("ais3_cof").p95Ms)
    }

    @Test
    fun capabilityP95BreachThrowsInStrictMode() {
        val outDir = tempFolder.newFolder("cap-p95-breach")
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_GET_TEXTURE_P50_MS" to "100",
                "OPENSIM_BUDGET_GET_TEXTURE_P95_MS" to "150",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "capabilityP95Breach",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { 2_000L },
            clockUtc = { "2026-12-20T00:00:00Z" },
        )
        recorder.recordCapabilityLatency(
            capability = "GetTexture",
            elapsedMs = 300L,
            samplesMs = listOf(20L, 30L, 40L, 50L, 260L),
            budgetMs = budgets.getTextureMs,
            p50BudgetMs = budgets.getTextureP50Ms,
            p95BudgetMs = budgets.getTextureP95Ms,
        )

        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected GetTexture P95 breach to fail in strict mode", err)
        assertTrue(err!!.message.orEmpty().contains("get_texture"))
        assertTrue(err.message.orEmpty().contains("P95 was 260ms"))
    }

    @Test
    fun liveLatencyRecorderWritesStructuredJsonAndEnforcesWarnVsStrictBudgets() {
        val outDir = tempFolder.newFolder("live-latency")
        var fakeClock = 1_000L

        val warnBudgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "warn",
                "OPENSIM_BUDGET_LOGIN_MS" to "100",
                "OPENSIM_BUDGET_PING_RTT_MS" to "50",
                "OPENSIM_BUDGET_PACKET_LOSS_RATIO" to "0.02",
                "OPENSIM_BUDGET_MIN_ASSET_COMPLETION_RATIO" to "0.95",
            ),
        )
        val warnRecorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "warnSample",
            budgets = warnBudgets,
            outputDir = outDir,
            monotonicMs = { fakeClock },
            clockUtc = { "2026-12-18T12:00:00Z" },
        )
        fakeClock = 1_250L
        warnRecorder.recordOperation("login", elapsedMs = 150L, budgetMs = warnBudgets.loginMs, samplesMs = listOf(80L, 120L, 150L))
        warnRecorder.recordCircuitMetrics(lastPingRttMs = 75L, packetLossRatio = 0.04f)
        warnRecorder.recordAssetCompletion(requested = 10, decoded = 9, failed = 1)
        val warnReport = warnRecorder.finishAndEnforce()

        assertEquals("WARN", warnReport.status)
        assertEquals("warn", warnReport.enforcementMode)
        assertEquals(250L, warnReport.totalElapsedMs)
        assertEquals(75L, warnReport.lastPingRttMs)
        assertEquals(120L, warnReport.operations.single().p50Ms)
        assertEquals(150L, warnReport.operations.single().p95Ms)
        assertEquals(4, warnReport.budgetViolations.size)

        val writtenFile = outDir.resolve("OpenSimLiveTest-warnSample.json")
        assertTrue("Expected JSON report file to exist", writtenFile.isFile)
        val decoded = Json.decodeFromString<LiveLatencyReport>(writtenFile.readText(Charsets.UTF_8))
        assertEquals(warnReport, decoded)

        val strictBudgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_STRICT_BUDGETS" to "1",
                "OPENSIM_BUDGET_CHAT_ECHO_MS" to "200",
            ),
        )
        val strictRecorder = LiveLatencyRecorder(
            suite = "OpenSimLiveSessionTest",
            testName = "strictSample",
            budgets = strictBudgets,
            outputDir = outDir,
            monotonicMs = { 2_000L },
            clockUtc = { "2026-12-18T12:01:00Z" },
        )
        strictRecorder.recordOperation("chat_echo", elapsedMs = 450L, budgetMs = strictBudgets.chatEchoMs)
        strictRecorder.recordCircuitMetrics(lastPingRttMs = null, packetLossRatio = 0f)
        val failure = try {
            val _ = strictRecorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected strict budget breach to throw AssertionError", failure)
        val message = failure!!.message.orEmpty()
        assertTrue("Expected measured value in assertion message: $message", message.contains("450ms"))
        assertTrue("Expected threshold in assertion message: $message", message.contains("<=200ms") || message.contains("<= 200ms"))

        val strictFile = outDir.resolve("OpenSimLiveSessionTest-strictSample.json")
        assertTrue("Expected strict failure JSON report to be written", strictFile.isFile)
        val strictDecoded = Json.decodeFromString<LiveLatencyReport>(strictFile.readText(Charsets.UTF_8))
        assertEquals("FAIL", strictDecoded.status)
        assertNull("Unknown ping RTT must stay null", strictDecoded.lastPingRttMs)
    }

    @Test
    fun measureAndRecordOperationNanosPreserveSubMillisecondResolution() {
        val outDir = tempFolder.newFolder("sub-ms")
        var fakeNanos = 10_000_000L
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "subMillisecondTiming",
            outputDir = outDir,
            monotonicMs = { fakeNanos / 1_000_000L },
            clockUtc = { "2026-12-23T00:00:00Z" },
            monotonicNs = { fakeNanos },
        )
        val result = recorder.measure("region_handshake", recorder.budgets.regionHandshakeMs) {
            fakeNanos += 250_000L
            "Test Isle"
        }
        assertEquals("Test Isle", result)
        recorder.recordOperationNanos("capabilities", elapsedNanos = 500L, budgetMs = recorder.budgets.capabilitiesMs)

        val report = recorder.finishAndEnforce()
        val byName = report.operations.associateBy { it.name }
        assertEquals(0.25, byName.getValue("region_handshake").elapsedMs, 1e-6)
        assertEquals(0.001, byName.getValue("capabilities").elapsedMs, 1e-6)

        val decoded = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimLiveTest-subMillisecondTiming.json").readText(Charsets.UTF_8),
        )
        assertEquals(0.25, decoded.operations.first { it.name == "region_handshake" }.elapsedMs, 1e-6)
        assertEquals(0.001, decoded.operations.first { it.name == "capabilities" }.elapsedMs, 1e-6)
    }

    @Test
    fun recordCapabilityLatencyNanosPreservesSubMillisecondPrecisionAndPercentiles() {
        val outDir = tempFolder.newFolder("cap-nanos")
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "capNanos",
            outputDir = outDir,
            monotonicMs = { 1_000L },
            clockUtc = { "2026-12-23T00:00:00Z" },
        )
        recorder.recordCapabilityLatencyNanos(
            capability = "GetTexture",
            elapsedNanos = 1_750_000L,
            samplesMs = listOf(1L, 2L, 3L),
        )
        recorder.recordCapabilityLatencyNanos(
            capability = "EventQueueGet",
            elapsedNanos = 450_000L,
        )

        val report = recorder.finishAndEnforce()
        val byName = report.operations.associateBy { it.name }
        val tex = byName.getValue("get_texture")
        assertEquals(1.75, tex.elapsedMs, 1e-6)
        assertEquals(2L, tex.p50Ms)
        assertEquals(3L, tex.p95Ms)
        assertTrue(tex.withinBudget)

        val eq = byName.getValue("event_queue_get")
        assertEquals(0.45, eq.elapsedMs, 1e-6)
        assertEquals(1L, eq.p50Ms)
        assertEquals(1L, eq.p95Ms)
        assertTrue(eq.withinBudget)
    }

    @Test
    fun nanosToSampleMsPreservesNonZeroMillisecondsForSubMillisecondDurations() {
        assertEquals(0L, LiveLatencyRecorder.nanosToSampleMs(-500L))
        assertEquals(0L, LiveLatencyRecorder.nanosToSampleMs(0L))
        assertEquals(1L, LiveLatencyRecorder.nanosToSampleMs(1L))
        assertEquals(1L, LiveLatencyRecorder.nanosToSampleMs(450_000L))
        assertEquals(1L, LiveLatencyRecorder.nanosToSampleMs(1_000_000L))
        assertEquals(2L, LiveLatencyRecorder.nanosToSampleMs(1_000_001L))
        assertEquals(2L, LiveLatencyRecorder.nanosToSampleMs(1_750_000L))
    }

    @Test
    fun recordCircuitMetricsRetainsPeakPingRttAcrossCallsAndEnforcesStrictBudget() {
        val outDir = tempFolder.newFolder("peak-rtt")
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_PING_RTT_MS" to "150",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimWorkloadBenchmarkTest",
            testName = "peakRttRetention",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { 1_000L },
            clockUtc = { "2026-12-31T00:00:00Z" },
        )
        recorder.recordCircuitMetrics(lastPingRttMs = 42L, packetLossRatio = 0.0f)
        recorder.recordCircuitMetrics(lastPingRttMs = 225L, packetLossRatio = 0.005f)
        // Lower teardown reading, null, and negative readings must not clear the prior peak spike.
        recorder.recordCircuitMetrics(lastPingRttMs = 18L, packetLossRatio = 0.0f)
        recorder.recordCircuitMetrics(lastPingRttMs = null, packetLossRatio = null)
        recorder.recordCircuitMetrics(lastPingRttMs = -1L, packetLossRatio = -0.1f)

        val preview = recorder.buildReport()
        assertEquals(225L, preview.lastPingRttMs)
        assertEquals(0.005f, preview.packetLossRatio ?: -1f, 1e-6f)

        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected peak ping RTT breach to throw in strict mode", err)
        assertTrue(err!!.message.orEmpty().contains("225ms"))

        val decoded = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimWorkloadBenchmarkTest-peakRttRetention.json").readText(Charsets.UTF_8),
        )
        assertEquals("FAIL", decoded.status)
        assertEquals(225L, decoded.lastPingRttMs)
        assertTrue(decoded.budgetViolations.any { it.metric == "circuit.lastPingRttMs" })
    }

    @Test
    fun capabilityTimingHttpCapturesSeedCapabilitiesAndUpdatesAcrossRegionChanges() = runTest {
        var fakeNanos = 1_000_000L
        val r1Seed = "http://127.0.0.1:9000/CAPS/seed-r1"
        val r1Eq = "http://127.0.0.1:9000/CAPS/eq-r1/"
        val r1Tex = "http://127.0.0.1:9000/CAPS/tex-r1/"
        val r1Mesh = "http://127.0.0.1:9000/CAPS/mesh-r1/"
        val r1Ais = "http://127.0.0.1:9000/CAPS/ais-r1/"
        val r2Tex = "http://127.0.0.1:9001/CAPS/tex-r2/"
        val r2Mesh2 = "http://127.0.0.1:9001/CAPS/mesh2-r2/"

        val seedXml = Llsd.toXml(
            mapOf(
                "EventQueueGet" to r1Eq,
                "GetTexture" to r1Tex,
                "GetMesh" to r1Mesh,
                "InventoryAPIv3" to r1Ais,
            ),
        )
        var eqPostCount = 0
        val delegate = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                fakeNanos += when {
                    url.startsWith(r1Tex) -> 12_000_000L
                    url.startsWith(r1Mesh) -> 18_000_000L
                    url.startsWith(r2Tex) -> 400_000L
                    url.startsWith(r2Mesh2) -> 27_500_000L
                    else -> 5_000_000L
                }
                return HttpResponse(200, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                r1Seed -> {
                    fakeNanos += 10_000_000L
                    HttpResponse(200, seedXml.toByteArray(Charsets.UTF_8))
                }

                r1Eq -> {
                    eqPostCount++
                    if (eqPostCount == 1) {
                        fakeNanos += 25_000_000_000L
                        HttpResponse(502, ByteArray(0))
                    } else {
                        fakeNanos += 35_000_000L
                        HttpResponse(200, ByteArray(0))
                    }
                }

                else -> HttpResponse(200, ByteArray(0))
            }

            override suspend fun delete(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                fakeNanos += 9_000_000L
                return HttpResponse(200, ByteArray(0))
            }
        }

        val timingHttp = CapabilityTimingHttp(delegate, monotonicNs = { fakeNanos })
        timingHttp.seedUrl.set(r1Seed)

        val seedResp = timingHttp.post(r1Seed, ByteArray(0), "application/llsd+xml")
        assertTrue(seedResp.ok)
        assertEquals(r1Eq, timingHttp.eventQueueUrl.get())
        assertEquals(r1Tex, timingHttp.getTextureUrl.get())
        assertEquals(r1Mesh, timingHttp.getMesh2Url.get())
        assertEquals(r1Ais, timingHttp.ais3Url.get())

        val _ = timingHttp.get("$r1Tex?texture_id=aaa")
        val _ = timingHttp.get("$r1Mesh?mesh_id=bbb")
        val _ = timingHttp.post(r1Eq, ByteArray(0), "application/llsd+xml") // 502 excluded
        val _ = timingHttp.post(r1Eq, ByteArray(0), "application/llsd+xml") // 200 recorded
        val _ = timingHttp.delete("$r1Ais/item/123")
        val _ = timingHttp.get("http://127.0.0.1:9000/unrelated")

        // Simulate teleport / border crossing updating active region capability URLs.
        timingHttp.updateCapabilities(
            mapOf(
                "GetTexture" to r2Tex,
                "GetMesh2" to r2Mesh2,
            ),
        )
        assertEquals(r2Tex, timingHttp.getTextureUrl.get())
        assertEquals(r2Mesh2, timingHttp.getMesh2Url.get())

        val _ = timingHttp.get("$r2Tex?texture_id=ccc")
        val _ = timingHttp.get("$r2Mesh2?mesh_id=ddd")

        assertEquals(listOf(12L, 1L), timingHttp.getTextureSamplesMs.toList())
        assertEquals(listOf(18L, 28L), timingHttp.getMesh2SamplesMs.toList())
        assertEquals(listOf(35L), timingHttp.eventQueueSamplesMs.toList())
        assertEquals(listOf(35_000_000L), timingHttp.eventQueueSamplesNs.toList())
        assertEquals(listOf(9L), timingHttp.ais3SamplesMs.toList())
    }

    @Test
    fun capabilityTimingHttpSamplesEnforceP50AndP95BudgetsInStrictMode() = runTest {
        var fakeNanos = 0L
        val texCap = "http://127.0.0.1:9000/CAPS/tex/"
        val meshCap = "http://127.0.0.1:9000/CAPS/mesh2/"
        val texDurationsNs = ArrayDeque(listOf(20_000_000L, 25_000_000L, 30_000_000L, 35_000_000L, 4_500_000_000L))
        val meshDurationsNs = ArrayDeque(listOf(30_000_000L, 35_000_000L, 40_000_000L, 45_000_000L, 4_200_000_000L))
        val delegate = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                fakeNanos += if (url.startsWith(texCap)) texDurationsNs.removeFirst() else meshDurationsNs.removeFirst()
                return HttpResponse(200, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val timingHttp = CapabilityTimingHttp(delegate, monotonicNs = { fakeNanos })
        timingHttp.updateCapabilities(mapOf("GetTexture" to texCap, "GetMesh2" to meshCap))

        val texStart = fakeNanos
        repeat(5) { idx -> val _ = timingHttp.get("$texCap?texture_id=$idx") }
        val texElapsedNs = fakeNanos - texStart

        val meshStart = fakeNanos
        repeat(5) { idx -> val _ = timingHttp.get("$meshCap?mesh_id=$idx") }
        val meshElapsedNs = fakeNanos - meshStart

        val outDir = tempFolder.newFolder("cap-timing-strict")
        val budgets = LiveLatencyBudgets(enforcementMode = BudgetEnforcementMode.STRICT)
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimWorkloadBenchmarkTest",
            testName = "tailSpikes",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { fakeNanos / 1_000_000L },
            clockUtc = { "2026-12-31T00:00:00Z" },
        )
        recorder.recordCapabilityLatencyNanos(
            capability = "GetTexture",
            elapsedNanos = texElapsedNs,
            samplesMs = timingHttp.getTextureSamplesMs.toList(),
        )
        recorder.recordCapabilityLatencyNanos(
            capability = "GetMesh2",
            elapsedNanos = meshElapsedNs,
            samplesMs = timingHttp.getMesh2SamplesMs.toList(),
        )

        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected P95 tail spikes to fail in strict mode", err)
        val decoded = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimWorkloadBenchmarkTest-tailSpikes.json").readText(Charsets.UTF_8),
        )
        val byName = decoded.operations.associateBy { it.name }
        val texOp = byName.getValue("get_texture")
        assertEquals(30L, texOp.p50Ms)
        assertEquals(4_500L, texOp.p95Ms)
        assertEquals(budgets.getTextureP50Ms, texOp.p50BudgetMs)
        assertEquals(budgets.getTextureP95Ms, texOp.p95BudgetMs)
        assertFalse(texOp.withinBudget)

        val meshOp = byName.getValue("get_mesh2")
        assertEquals(40L, meshOp.p50Ms)
        assertEquals(4_200L, meshOp.p95Ms)
        assertEquals(budgets.getMesh2P50Ms, meshOp.p50BudgetMs)
        assertEquals(budgets.getMesh2P95Ms, meshOp.p95BudgetMs)
        assertFalse(meshOp.withinBudget)

        assertTrue(decoded.budgetViolations.any { it.metric == "operation:get_texture:p95" })
        assertTrue(decoded.budgetViolations.any { it.metric == "operation:get_mesh2:p95" })
    }

    @Test
    fun regionTransitionPercentileBudgetsCatchSingleSlowOutlierDespitePassingMean() {
        val outDir = tempFolder.newFolder("region-transition-tail")
        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_INTER_REGION_TELEPORT_MS" to "1000",
                "OPENSIM_BUDGET_BORDER_CROSSING_MS" to "500",
            ),
        )
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimWorkloadBenchmarkTest",
            testName = "transitionTail",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { 5_000L },
            clockUtc = { "2026-12-31T00:00:00Z" },
        )

        // Four fast teleports (including one sub-ms) + one slow outlier: mean = 320.2ms <= 1000ms, P95 = 1200ms > 1000ms.
        val tpDurationsNs = listOf(500_000L, 100_000_000L, 150_000_000L, 150_000_000L, 1_200_000_000L)
        val tpSamplesMs = tpDurationsNs.map { LiveLatencyRecorder.nanosToSampleMs(it) }
        assertEquals(1L, tpSamplesMs.first())
        recorder.recordOperationNanos(
            name = "inter_region_teleport",
            elapsedNanos = tpDurationsNs.sum() / tpDurationsNs.size,
            budgetMs = budgets.interRegionTeleportMs,
            samplesMs = tpSamplesMs,
            p50BudgetMs = budgets.interRegionTeleportMs,
            p95BudgetMs = budgets.interRegionTeleportMs,
        )

        // Four fast crossings + one slow outlier: mean = 180.1ms <= 500ms, P95 = 700ms > 500ms.
        val crossDurationsNs = listOf(300_000L, 50_000_000L, 70_000_000L, 80_000_000L, 700_000_000L)
        val crossSamplesMs = crossDurationsNs.map { LiveLatencyRecorder.nanosToSampleMs(it) }
        assertEquals(1L, crossSamplesMs.first())
        recorder.recordOperationNanos(
            name = "border_crossing",
            elapsedNanos = crossDurationsNs.sum() / crossDurationsNs.size,
            budgetMs = budgets.borderCrossingMs,
            samplesMs = crossSamplesMs,
            p50BudgetMs = budgets.borderCrossingMs,
            p95BudgetMs = budgets.borderCrossingMs,
        )

        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected single slow teleport/crossing outlier to breach P95 in strict mode", err)
        val decoded = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimWorkloadBenchmarkTest-transitionTail.json").readText(Charsets.UTF_8),
        )
        val byName = decoded.operations.associateBy { it.name }
        val tpOp = byName.getValue("inter_region_teleport")
        assertEquals(150L, tpOp.p50Ms)
        assertEquals(1_200L, tpOp.p95Ms)
        assertEquals(1_000L, tpOp.p50BudgetMs)
        assertEquals(1_000L, tpOp.p95BudgetMs)
        assertFalse(tpOp.withinBudget)

        val crossOp = byName.getValue("border_crossing")
        assertEquals(70L, crossOp.p50Ms)
        assertEquals(700L, crossOp.p95Ms)
        assertEquals(500L, crossOp.p50BudgetMs)
        assertEquals(500L, crossOp.p95BudgetMs)
        assertFalse(crossOp.withinBudget)

        assertTrue(decoded.budgetViolations.any { it.metric == "operation:inter_region_teleport:p95" })
        assertTrue(decoded.budgetViolations.any { it.metric == "operation:border_crossing:p95" })
    }

    @Test
    fun bomBakeBudgetsParseFromEnvAndEnforcePerAvatarP50AndP95() {
        val defaults = LiveLatencyBudgets()
        assertEquals(15_000L, defaults.bomBakeMs)
        assertEquals(3_000L, defaults.bomBakeP50Ms)
        assertEquals(6_000L, defaults.bomBakeP95Ms)

        val budgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "strict",
                "OPENSIM_BUDGET_BOM_BAKE_MS" to "4000",
                "OPENSIM_BUDGET_BOM_BAKE_P50_MS" to "600",
                "OPENSIM_BUDGET_BOM_BAKE_P95_MS" to "900",
            ),
        )
        assertEquals(4_000L, budgets.bomBakeMs)
        assertEquals(600L, budgets.bomBakeP50Ms)
        assertEquals(900L, budgets.bomBakeP95Ms)

        val outDir = tempFolder.newFolder("bom-bake-tail")
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimWorkloadBenchmarkTest",
            testName = "crowded-avatars",
            budgets = budgets,
            outputDir = outDir,
            monotonicMs = { 6_000L },
            clockUtc = { "2027-01-01T00:00:00Z" },
        )
        // 5 fast avatars + 1 slow outlier: total = 3200ms <= 4000ms, P50 = 450ms <= 600ms, P95 = 1200ms > 900ms.
        recorder.recordOperationNanos(
            name = "bom_bake",
            elapsedNanos = 3_200_000_000L,
            budgetMs = budgets.bomBakeMs,
            samplesMs = listOf(350L, 400L, 450L, 400L, 400L, 1_200L),
            p50BudgetMs = budgets.bomBakeP50Ms,
            p95BudgetMs = budgets.bomBakeP95Ms,
        )

        val err = try {
            val _ = recorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected bom_bake P95 outlier to fail in strict mode", err)
        val decoded = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimWorkloadBenchmarkTest-crowded-avatars.json").readText(Charsets.UTF_8),
        )
        val bomOp = decoded.operations.single { it.name == "bom_bake" }
        assertEquals(400L, bomOp.p50Ms)
        assertEquals(1_200L, bomOp.p95Ms)
        assertEquals(4_000L, bomOp.budgetMs)
        assertEquals(600L, bomOp.p50BudgetMs)
        assertEquals(900L, bomOp.p95BudgetMs)
        assertFalse(bomOp.withinBudget)
        assertTrue(decoded.budgetViolations.any { it.metric == "operation:bom_bake:p95" })
    }

    @Test
    fun localLoopbackInventoryApiV3EnforcesAisOutfitAndTailBudgets() = runBlocking {
        val createdFolders = CopyOnWriteArrayList<String>()
        val deletedFolders = CopyOnWriteArrayList<String>()
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/CAPS/ais3/") { exchange ->
            val method = exchange.requestMethod.uppercase()
            val path = exchange.requestURI.path
            val _ = exchange.requestBody.use { it.readBytes() }
            val (status, payload) = when {
                method == "POST" && path.startsWith("/CAPS/ais3/category/") -> {
                    val createdId = UUID.randomUUID()
                    createdFolders += createdId.toString()
                    200 to Llsd.toXml(mapOf("category_id" to createdId))
                }

                method == "DELETE" && path.startsWith("/CAPS/ais3/category/") -> {
                    val folderId = path.removePrefix("/CAPS/ais3/category/")
                    deletedFolders += folderId
                    200 to Llsd.toXml(mapOf("deleted" to true))
                }

                else -> 404 to Llsd.toXml(mapOf("error" to "unexpected $method $path"))
            }
            val bytes = payload.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/llsd+xml")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val aisUrl = "http://127.0.0.1:${server.address.port}/CAPS/ais3"
            val parentId = UUID.randomUUID().toString()

            val timingHttp = CapabilityTimingHttp(UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL))
            timingHttp.updateCapabilities(mapOf("InventoryAPIv3" to aisUrl))
            val ais = AisClient(HttpAisTransport(timingHttp), aisUrl)

            val passDir = tempFolder.newFolder("ais3-loopback-pass")
            val strictBudgets = LiveLatencyBudgets(enforcementMode = BudgetEnforcementMode.STRICT)
            val passRecorder = LiveLatencyRecorder(
                suite = "Ais3LocalLoopbackLatencyTest",
                testName = "createAndDeleteFolderWithinBudgets",
                budgets = strictBudgets,
                outputDir = passDir,
            )
            val startNs = System.nanoTime()
            repeat(3) { idx ->
                val folderId = ais.createFolder(parentId = parentId, name = "LinkpointLoopbackAisProbe-$idx")
                assertTrue("Expected DELETE to succeed for $folderId", ais.deleteFolder(folderId))
            }
            val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1L)
            passRecorder.recordCapabilityLatencyNanos(
                capability = "AIS3",
                elapsedNanos = elapsedNs,
                samplesMs = timingHttp.ais3SamplesMs.toList(),
            )
            val passReport = passRecorder.finishAndEnforce()
            assertEquals("PASS", passReport.status)
            assertTrue(passReport.budgetViolations.isEmpty())
            assertEquals(3, createdFolders.size)
            assertEquals(createdFolders.toList(), deletedFolders.toList())
            assertEquals(6, timingHttp.ais3SamplesMs.size)
            val aisOp = passReport.operations.single { it.name == "ais3_cof" }
            assertNull(aisOp.status)
            assertTrue(aisOp.withinBudget)
            assertEquals(strictBudgets.aisOutfitMs, aisOp.budgetMs)
            assertEquals(strictBudgets.ais3P50Ms, aisOp.p50BudgetMs)
            assertEquals(strictBudgets.ais3P95Ms, aisOp.p95BudgetMs)
            assertNotNull(aisOp.p50Ms)
            assertNotNull(aisOp.p95Ms)

            // Verify strict mode rejects slow AIS3 loopback responses against aisOutfitMs, ais3P50Ms, and ais3P95Ms
            // using a deterministic monotonic clock (no wall-clock Thread.sleep).
            val fakeClockNs = AtomicLong(0L)
            val slowTimingHttp = CapabilityTimingHttp(
                delegate = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
                monotonicNs = { fakeClockNs.addAndGet(35_000_000L) },
            )
            slowTimingHttp.updateCapabilities(mapOf("InventoryAPIv3" to aisUrl))
            val slowAis = AisClient(HttpAisTransport(slowTimingHttp), aisUrl)
            val tightBudgets = LiveLatencyBudgets.fromEnv(
                mapOf(
                    "OPENSIM_BUDGET_MODE" to "strict",
                    "OPENSIM_BUDGET_AIS_OUTFIT_MS" to "15",
                    "OPENSIM_BUDGET_AIS3_P50_MS" to "10",
                    "OPENSIM_BUDGET_AIS3_P95_MS" to "10",
                ),
            )
            val failDir = tempFolder.newFolder("ais3-loopback-fail")
            val failRecorder = LiveLatencyRecorder(
                suite = "Ais3LocalLoopbackLatencyTest",
                testName = "slowLoopbackBreachesBudgets",
                budgets = tightBudgets,
                outputDir = failDir,
            )
            val slowStartNs = fakeClockNs.get()
            val slowFolderId = slowAis.createFolder(parentId = parentId, name = "LinkpointSlowAisProbe")
            assertTrue(slowAis.deleteFolder(slowFolderId))
            val slowElapsedNs = (fakeClockNs.get() - slowStartNs).coerceAtLeast(1L)
            failRecorder.recordCapabilityLatencyNanos(
                capability = "AIS3",
                elapsedNanos = slowElapsedNs,
                samplesMs = slowTimingHttp.ais3SamplesMs.toList(),
            )
            val err = try {
                val _ = failRecorder.finishAndEnforce()
                null
            } catch (e: AssertionError) {
                e
            }
            assertNotNull("Expected slow AIS3 loopback run to fail strict budgets", err)
            val failReport = Json.decodeFromString<LiveLatencyReport>(
                failDir.resolve("Ais3LocalLoopbackLatencyTest-slowLoopbackBreachesBudgets.json").readText(Charsets.UTF_8),
            )
            assertEquals("FAIL", failReport.status)
            assertTrue(failReport.budgetViolations.any { it.metric == "operation:ais3_cof" })
            assertTrue(failReport.budgetViolations.any { it.metric == "operation:ais3_cof:p50" })
            assertTrue(failReport.budgetViolations.any { it.metric == "operation:ais3_cof:p95" })
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
