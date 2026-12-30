package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.ui.executeActiveWorldCapture
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.SnapshotSource
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
class WorldCaptureMainThreadConfinementTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Before
    fun setUp() {
        ShadowLog.clear()
    }

    @After
    fun tearDown() {
        ShadowLog.clear()
    }

    private fun newBridgeWithHost(): Pair<ViewerHost, McpSessionBridgeImpl> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rawPrefs = app.getSharedPreferences("capture_confinement_test_prefs", Context.MODE_PRIVATE)
        val _ = rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "capture_confinement_test_key") { key }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = false
        val host = ViewerHost(app, prefs)
        return host to McpSessionBridgeImpl(host)
    }

    private fun sampleSnapshot(
        missingNameRequests: List<Pair<Long, UUID?>> = emptyList(),
        drawnCount: Int = 7,
    ): SceneDiagnosticsSnapshot = SceneDiagnosticsSnapshot(
        timestampMs = 1_735_000_000_000L,
        regionName = "ConfinementTestRegion",
        waterHeight = 20.0f,
        cameraEye = Vec3(128f, 128f, 25f),
        cameraLookAt = Vec3(128f, 134f, 25f),
        cameraMode = "ORBIT",
        fovDegrees = 60f,
        drawDistanceMeters = 128f,
        drawnCount = drawnCount,
        inSightTotalCount = drawnCount,
        regionObjectCount = 12,
        avatarsCount = 1,
        attachmentsCount = 2,
        particlesCount = 0,
        lightsCount = 1,
        skyEnabled = true,
        cloudsActive = false,
        starsActive = false,
        terrainActive = true,
        waterActive = true,
        filter = RenderDebugFilter(),
        materialStatuses = emptyList(),
        objects = emptyList(),
        missingNameRequests = missingNameRequests,
    )

    @Test
    fun `executeActiveWorldCapture confines diagnostics and snapshot to main dispatcher while resolving names off main`() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-android-main") }
        val bgExecutor = Executors.newFixedThreadPool(2) { r -> Thread(r, "fake-bg-worker") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val bgDispatcher = bgExecutor.asCoroutineDispatcher()
        try {
            val diagThreads = mutableListOf<String>()
            val resolveThreadRef = AtomicReference<String?>()
            val complexityThreadRef = AtomicReference<String?>()
            val snapshotThreadRef = AtomicReference<String?>()
            val diagCallCount = AtomicInteger(0)

            val fakeSnapshot = CapturedSnapshot(
                jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
                width = 640,
                height = 360,
                thumbnailDataUri = "data:image/jpeg;base64,/9j/2Q==",
                source = SnapshotSource.LIVE_VIEWPORT,
            )

            val bundle = runBlocking(bgDispatcher) {
                executeActiveWorldCapture(
                    includeScene = true,
                    includeSnapshot = true,
                    resolveMissingNames = true,
                    captureDiagnostics = {
                        diagThreads += Thread.currentThread().name
                        if (diagCallCount.getAndIncrement() == 0) {
                            sampleSnapshot(missingNameRequests = listOf(101L to UUID.randomUUID()))
                        } else {
                            sampleSnapshot(missingNameRequests = emptyList(), drawnCount = 9)
                        }
                    },
                    resolveObjectNames = { missing ->
                        assertEquals(1, missing.size)
                        resolveThreadRef.set(Thread.currentThread().name)
                    },
                    avatarComplexitySummary = {
                        complexityThreadRef.set(Thread.currentThread().name)
                        null
                    },
                    captureViewportSnapshot = {
                        snapshotThreadRef.set(Thread.currentThread().name)
                        fakeSnapshot
                    },
                    mainDispatcher = mainDispatcher,
                    backgroundDispatcher = bgDispatcher,
                )
            }

            assertEquals(2, diagThreads.size)
            assertTrue(
                "Expected both diagnostics passes on main dispatcher, got $diagThreads",
                diagThreads.all { it.startsWith("fake-android-main") },
            )
            assertTrue(
                "Expected snapshot capture on main dispatcher, got ${snapshotThreadRef.get()}",
                snapshotThreadRef.get().orEmpty().startsWith("fake-android-main"),
            )
            assertTrue(
                "Expected resolveObjectNames on background dispatcher, got ${resolveThreadRef.get()}",
                resolveThreadRef.get().orEmpty().startsWith("fake-bg-worker"),
            )
            assertTrue(
                "Expected avatarComplexitySummary / formatting on background dispatcher, got ${complexityThreadRef.get()}",
                complexityThreadRef.get().orEmpty().startsWith("fake-bg-worker"),
            )
            assertEquals(9, bundle.sceneDrawnCount)
            assertEquals(12, bundle.sceneObjectCount)
            assertTrue(bundle.sceneReportMarkdown.contains("ConfinementTestRegion"))
            assertTrue(bundle.sceneReportJson.contains("ConfinementTestRegion"))
            assertEquals(fakeSnapshot, bundle.snapshot)
        } finally {
            mainDispatcher.close()
            bgDispatcher.close()
            mainExecutor.shutdownNow()
            bgExecutor.shutdownNow()
        }
    }

    @Test
    fun `concurrent background executeActiveWorldCapture calls serialize cleanly on main dispatcher`() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-android-main") }
        val bgExecutor = Executors.newFixedThreadPool(4) { r -> Thread(r, "fake-bg-worker") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val bgDispatcher = bgExecutor.asCoroutineDispatcher()
        try {
            val unsynchronizedSceneMap = HashMap<Long, String>()
            val completed = AtomicInteger(0)

            runBlocking(bgDispatcher) {
                val jobs = (0 until 12).map { idx ->
                    async {
                        val bundle = executeActiveWorldCapture(
                            includeScene = true,
                            includeSnapshot = true,
                            resolveMissingNames = false,
                            captureDiagnostics = {
                                assertTrue(
                                    "Expected diagnostics on main dispatcher, got ${Thread.currentThread().name}",
                                    Thread.currentThread().name.startsWith("fake-android-main"),
                                )
                                unsynchronizedSceneMap[idx.toLong()] = "obj-$idx"
                                val count = unsynchronizedSceneMap.entries.count { it.value.isNotEmpty() }
                                sampleSnapshot(drawnCount = count)
                            },
                            resolveObjectNames = {},
                            avatarComplexitySummary = { null },
                            captureViewportSnapshot = {
                                assertTrue(
                                    "Expected snapshot on main dispatcher, got ${Thread.currentThread().name}",
                                    Thread.currentThread().name.startsWith("fake-android-main"),
                                )
                                null
                            },
                            mainDispatcher = mainDispatcher,
                            backgroundDispatcher = bgDispatcher,
                        )
                        assertTrue(bundle.sceneDrawnCount >= 1)
                        completed.incrementAndGet()
                    }
                }
                val _ = jobs.awaitAll()
            }

            assertEquals(12, completed.get())
            assertEquals(12, unsynchronizedSceneMap.size)
        } finally {
            mainDispatcher.close()
            bgDispatcher.close()
            mainExecutor.shutdownNow()
            bgExecutor.shutdownNow()
        }
    }

    @Test
    fun `McpSessionBridgeImpl buildRenderStatsJson logs warning and falls back when captureSceneDiagnostics throws`() {
        val (host, bridge) = newBridgeWithHost()
        val failingEngine = Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "captureSceneDiagnostics" -> throw IllegalStateException("Timed out after 1000ms waiting for main thread")

                "getSupportsExternalPresentationDisplay" -> false

                "selfComplexityReport" -> null

                "setOnSelfComplexityUpdated" -> Unit

                "toString" -> "FailingWorldRenderEngine"

                "hashCode" -> 0

                "equals" -> false

                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as WorldRenderEngine

        host.registerActiveWorldRenderEngine(failingEngine)
        try {
            val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
            assertFalse("Expected fallback render-stats response to succeed", result.isError)
            val json = Json.parseToJsonElement(result.text).jsonObject
            assertNotNull("Expected valid fallback JSON payload", json["regionName"])

            val warnings = ShadowLog.getLogsForTag("McpSessionBridgeImpl")
                .filter { it.type == Log.WARN }
            assertTrue(
                "Expected Log.w warning when captureSceneDiagnostics fails, got $warnings",
                warnings.any { it.msg.contains("Timed out after 1000ms") },
            )
        } finally {
            host.unregisterActiveWorldRenderEngine(failingEngine)
        }
    }

    @Test
    fun `ViewerHost captureFullSceneForBugReport and captureOutfitCandidateBitmap log warnings and fall back on hook failure`() {
        val (host, _) = newBridgeWithHost()
        val bgExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-bg-caller") }
        val bgDispatcher = bgExecutor.asCoroutineDispatcher()
        try {
            host.activeWorldCaptureHook = { _, _, _ ->
                throw IllegalStateException("simulated-capture-hook-failure")
            }

            val bugReportBundle = runBlocking {
                withContext(bgDispatcher) {
                    host.captureFullSceneForBugReport(
                        includeScene = true,
                        includeSnapshot = true,
                        resolveMissingNames = false,
                    )
                }
            }
            assertNotNull(bugReportBundle)
            assertNull(bugReportBundle.snapshot)

            val outfitBitmap = runBlocking {
                withContext(bgDispatcher) {
                    host.captureOutfitCandidateBitmap()
                }
            }
            assertNull(outfitBitmap)

            val warnings = ShadowLog.getLogsForTag("ViewerHost")
                .filter { it.type == Log.WARN }
            assertTrue(
                "Expected bug-report capture failure warning in ViewerHost logs, got $warnings",
                warnings.any {
                    it.msg.contains("bug report") && it.msg.contains("simulated-capture-hook-failure")
                },
            )
            assertTrue(
                "Expected outfit capture failure warning in ViewerHost logs, got $warnings",
                warnings.any {
                    it.msg.contains("outfit candidate snapshot") && it.msg.contains("simulated-capture-hook-failure")
                },
            )
        } finally {
            host.activeWorldCaptureHook = null
            bgDispatcher.close()
            bgExecutor.shutdownNow()
        }
    }
}
