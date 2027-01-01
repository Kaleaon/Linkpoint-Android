package app.linkpoint.viewer.diagnostics

import android.content.SharedPreferences
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexityEntry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.TextureDecodeTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.bugAutoUploadEnabled
import app.linkpoint.viewer.data.bugUploadEndpoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class AutoBugReporterDeferralAndTrimTest {
    private class SimpleInMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = synchronized(data) { LinkedHashMap(data) }

        override fun getString(key: String?, defValue: String?): String? = synchronized(data) { (data[key] as? String) ?: defValue }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = synchronized(data) { (data[key] as? Set<String>)?.toMutableSet() ?: defValues }

        override fun getInt(key: String?, defValue: Int): Int = synchronized(data) { (data[key] as? Int) ?: defValue }

        override fun getLong(key: String?, defValue: Long): Long = synchronized(data) { (data[key] as? Long) ?: defValue }

        override fun getFloat(key: String?, defValue: Float): Float = synchronized(data) { (data[key] as? Float) ?: defValue }

        override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(data) { (data[key] as? Boolean) ?: defValue }

        override fun contains(key: String?): Boolean = synchronized(data) { data.containsKey(key) }

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                if (value == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = value
                }
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (values == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = values.toSet()
                }
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun remove(key: String): SharedPreferences.Editor = apply {
                staged.remove(key)
                removals += key
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                staged.clear()
                removals.clear()
            }

            private fun flush() {
                synchronized(data) {
                    if (clearAll) data.clear()
                    removals.forEach { data.remove(it) }
                    data.putAll(staged)
                }
            }

            override fun commit(): Boolean {
                flush()
                return true
            }

            override fun apply() {
                flush()
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    @Test
    fun deferredStartupSkipsDiskHydrationSessionContextAndUploadUntilInteractiveActivation() {
        val reportsDir = Files.createTempDirectory("bug-reporter-deferred-activation").toFile()
        try {
            val prefs = Prefs(SimpleInMemorySharedPreferences()).apply {
                bugUploadEndpoint = "https://example.invalid/report"
                bugAutoUploadEnabled = true
            }
            val seedDispatcher = StandardTestDispatcher()
            val seeder = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                ioDispatcher = seedDispatcher,
            )
            val seeded = seeder.captureException(
                throwable = IllegalStateException("Prior run crash"),
                severity = BugReportSeverity.FATAL_CRASH,
                title = "Prior run crash",
                syncToDisk = true,
            )
            assertNotNull(seeded)
            // Remove .session_context so we can verify deferred startup does not create it.
            val sessionContextFile = File(reportsDir, ".session_context")
            val _ = sessionContextFile.delete()
            assertFalse(sessionContextFile.exists())

            val uploads = AtomicInteger(0)
            val deferredDispatcher = StandardTestDispatcher()
            val reporter = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                appKey = "test-key",
                reportUploader = { _, _, _ ->
                    val _ = uploads.incrementAndGet()
                    200
                },
                ioDispatcher = deferredDispatcher,
                deferStartupActivation = true,
            )

            // Routine breadcrumbs during headless wake stay in memory without writing .session_context.
            reporter.recordBreadcrumb("widget", "Refreshed glance widget")
            reporter.noteCurrentScreen("Widget")
            deferredDispatcher.scheduler.advanceUntilIdle()

            assertEquals("Deferred startup must not load reports from disk", 0, reporter.diskLoadCount.get())
            assertTrue("Deferred startup must leave _reports empty", reporter.reports.value.isEmpty())
            assertFalse("Deferred startup must not write .session_context", sessionContextFile.exists())
            assertEquals("Deferred startup must not trigger launch auto-upload", 0, uploads.get())
            assertFalse("Deferred startup must not initialize uploadHttpClient", reporter.isUploadHttpClientInitialized)
            assertTrue(
                "In-memory lifecycle and widget breadcrumbs must still be recorded",
                reporter.recentBreadcrumbs().any { it.message == "Refreshed glance widget" },
            )

            // Interactive activation is idempotent and runs hydration, session context persist, and launch upload.
            reporter.activateInteractiveSession()
            reporter.activateInteractiveSession()
            deferredDispatcher.scheduler.advanceUntilIdle()

            assertEquals("Interactive activation must hydrate from disk exactly once", 1, reporter.diskLoadCount.get())
            assertEquals(1, reporter.reports.value.size)
            assertTrue("Interactive activation must persist .session_context", sessionContextFile.isFile)
            assertEquals("Interactive activation must run launch auto-upload", 1, uploads.get())
            assertEquals(BugReportStatus.SENT, reporter.reports.value.single().status)
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun fatalCrashStillPersistsSessionContextSynchronouslyBeforeInteractiveActivation() {
        val reportsDir = Files.createTempDirectory("bug-reporter-headless-fatal").toFile()
        try {
            val prefs = Prefs(SimpleInMemorySharedPreferences())
            val dispatcher = StandardTestDispatcher()
            val reporter = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                ioDispatcher = dispatcher,
                deferStartupActivation = true,
            )
            reporter.recordBreadcrumb("headless", "Handling reminder broadcast")
            dispatcher.scheduler.advanceUntilIdle()

            val sessionContextFile = File(reportsDir, ".session_context")
            assertFalse("Routine breadcrumb must not write .session_context before activation", sessionContextFile.exists())

            reporter.createUncaughtExceptionHandler(null)
                .uncaughtException(Thread("main"), IllegalStateException("Headless fatal crash"))

            assertTrue("Fatal crash path must still persist .session_context synchronously", sessionContextFile.isFile)
            assertNotNull("Fatal crash must still set pendingCrashPrompt", reporter.pendingCrashPrompt.value)
            val jsonFiles = reportsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            assertEquals("Fatal crash JSON must be persisted synchronously", 1, jsonFiles.size)
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun trimMemoryReleasesHydratedReportsOnNormalAndAggressivePreservesPromptAndReloadsOnAccess() {
        val reportsDir = Files.createTempDirectory("bug-reporter-trim-reload").toFile()
        try {
            val prefs = Prefs(SimpleInMemorySharedPreferences()).apply {
                bugAutoUploadEnabled = false
            }
            val dispatcher = StandardTestDispatcher()
            val reporter = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                ioDispatcher = dispatcher,
            )
            dispatcher.scheduler.advanceUntilIdle()

            val fatal = reporter.captureException(
                throwable = IllegalStateException("Crash to preserve"),
                severity = BugReportSeverity.FATAL_CRASH,
                title = "Crash to preserve",
                syncToDisk = true,
            )
            assertNotNull(fatal)
            assertEquals(1, reporter.reports.value.size)
            assertEquals(fatal!!.id, reporter.pendingCrashPrompt.value?.id)
            assertEquals(1, reporter.diskLoadCount.get())

            // MODERATE trim retains hydrated reports and never forces uploadHttpClient init.
            reporter.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals(1, reporter.reports.value.size)
            assertEquals(fatal.id, reporter.pendingCrashPrompt.value?.id)
            assertFalse(reporter.isUploadHttpClientInitialized)

            // NORMAL trim releases _reports in RAM, preserves _pendingCrashPrompt and disk files.
            reporter.trimMemory(MemoryTrimTier.NORMAL)
            assertTrue("NORMAL trim must release hydrated _reports from RAM", reporter.reports.value.isEmpty())
            assertEquals("NORMAL trim must preserve _pendingCrashPrompt", fatal.id, reporter.pendingCrashPrompt.value?.id)
            assertTrue("NORMAL trim must preserve report JSON on disk", File(reportsDir, "${fatal.id}.json").isFile)
            assertFalse("NORMAL trim must not force uploadHttpClient init", reporter.isUploadHttpClientInitialized)

            // Lazy UI hydration reloads from disk cleanly.
            reporter.ensureReportsHydratedAsync()
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(2, reporter.diskLoadCount.get())
            assertEquals(1, reporter.reports.value.size)
            assertEquals(fatal.id, reporter.reports.value.single().id)

            // AGGRESSIVE trim releases _reports again; explicit read (snapshotReports) reloads from disk.
            reporter.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertTrue("AGGRESSIVE trim must release hydrated _reports from RAM", reporter.reports.value.isEmpty())
            assertEquals("AGGRESSIVE trim must preserve _pendingCrashPrompt", fatal.id, reporter.pendingCrashPrompt.value?.id)

            val snapshot = reporter.snapshotReports()
            assertEquals(3, reporter.diskLoadCount.get())
            assertEquals(1, snapshot.reports.size)
            assertEquals(fatal.id, snapshot.reports.single().id)
            assertEquals(1, reporter.reports.value.size)

            // Another trim followed by uploadPendingReportsNow() reloads from disk before uploading.
            reporter.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertTrue(reporter.reports.value.isEmpty())
            val uploadDispatcher = StandardTestDispatcher()
            val uploadCalls = AtomicInteger(0)
            val uploadPrefs = Prefs(SimpleInMemorySharedPreferences()).apply {
                bugUploadEndpoint = "https://example.invalid/report"
                bugAutoUploadEnabled = false
            }
            val deferredUploader = AutoBugReporter(
                context = null,
                prefs = uploadPrefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                appKey = "test-key",
                reportUploader = { _, _, _ ->
                    val _ = uploadCalls.incrementAndGet()
                    200
                },
                ioDispatcher = uploadDispatcher,
                deferStartupActivation = true,
            )
            assertEquals(0, deferredUploader.diskLoadCount.get())
            var batch: AutoBugReporter.UploadBatchResult? = null
            runTest(uploadDispatcher) {
                batch = deferredUploader.uploadPendingReportsNow()
            }
            assertEquals(1, deferredUploader.diskLoadCount.get())
            assertEquals(1, batch!!.sent)
            assertEquals(1, uploadCalls.get())
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun exportSessionLogToDownloadsIncludesSanitizedThermalSimTimesVramEvictionsAndSculptTelemetry() {
        val reportsDir = Files.createTempDirectory("linkpoint-autobugreporter-telemetry-export-test").toFile()
        try {
            var exportedMarkdown = ""
            val reporter = AutoBugReporter(
                context = null,
                prefs = Prefs(SimpleInMemorySharedPreferences()),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                downloadsExporter = { _, fileName, markdown ->
                    exportedMarkdown = markdown
                    BugReportSaveResult.Saved(fileName, "/tmp/$fileName")
                },
            )
            val heaviestAvatarId = UUID(0L, 4242L)
            reporter.contextProvider = {
                AutoBugReporter.SessionContextSnapshot(
                    gridName = "Second Life",
                    regionName = "Sandbox",
                    connectionState = "Connected",
                    pipelineTelemetry = RenderPipelineTelemetry(
                        backendLabel = "Filament (Vulkan)",
                        maxRenderScalePercent = 85,
                        skipFrameIdleCount = 11L,
                        skipFrameSpuriousCount = 2L,
                        skipFrameDisplayStuffedCount = 3L,
                        skipFrameReclaimMemoryCount = 1L,
                        pboStagingBytes = 4096L,
                        pboUploadCount = 19L,
                        pboCpuFallbackCount = 0L,
                    ),
                    frameTelemetry = FramePerformanceTelemetry(
                        fps = 58,
                        targetFps = 60,
                        meanFrameMs = 17.2f,
                        cpuFrameMs = 9.4f,
                        gpuFrameMs = 6.8f,
                        p50FrameMs = 16.5f,
                        p95FrameMs = 21.3f,
                        p99FrameMs = 27.8f,
                        jankFrames = 4,
                        sampleCount = 100,
                        jankPercent = 4.0f,
                        syncPhaseMs = 2.1f,
                        avatarSkinPhaseMs = 3.2f,
                        uiPhaseMs = 1.4f,
                        swapPhaseMs = 2.7f,
                        drawCalls = 310,
                        triangleCount = 245_000,
                        textureMemoryMb = 128,
                        geometryMemoryMb = 42,
                        shadowBufferMemoryMb = 16,
                        trackedGpuMemoryMb = 186,
                        nativePssMb = 312,
                        graphicsPssMb = 204,
                        totalPssMb = 640,
                        gpuDurationMeanMs = 6.5f,
                        gpuDurationP50Ms = 6.2f,
                        gpuDurationP95Ms = 9.1f,
                        gpuDurationSampleCount = 60,
                        gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
                    ),
                    uiFrameTelemetry = UiFramePerformanceTelemetry(
                        cpuFrameMs = 3.2f,
                        gpuFrameMs = 2.4f,
                        p50FrameMs = 4.1f,
                        p95FrameMs = 8.9f,
                        p99FrameMs = 13.5f,
                        uiToSwapMs = 5.6f,
                        jankFrames = 2,
                        sampleCount = 80,
                        jankPercent = 2.5f,
                    ),
                    textureDecodeTelemetry = TextureDecodeTelemetry(
                        j2kDecodeCount = 120L,
                        j2kMeanDecodeMs = 4.8f,
                        j2kP95DecodeMs = 11.2f,
                        j2kNativeDecodeCount = 118L,
                        j2kDecodeMegapixelsPerSec = 42.5f,
                        j2kDecodeMegabytesPerSec = 170.0f,
                        textureCacheHits = 300L,
                        textureCacheMisses = 50L,
                        textureCacheHitRate = 0.8571f,
                    ),
                    streamerStats = TextureStreamerTelemetry(
                        queuedCount = 6,
                        activeCount = 2,
                        readyForGpuCount = 5,
                        readyForGpuBytes = 12L * 1024L * 1024L,
                        asyncStreamsCompleted = 91L,
                        asyncPrefetchesCompleted = 14L,
                        failedStreams = 1L,
                    ),
                    avatarComplexity = AvatarComplexitySummary(
                        nearbyAvatarCount = 5,
                        totalNearbyArc = 420_000L,
                        selfArc = 68_000,
                        jellyDollCount = 1,
                        overLimitCount = 2,
                        maxComplexityLimit = 100_000,
                        topHeaviestAvatars = listOf(
                            AvatarComplexityEntry(
                                avatarId = heaviestAvatarId,
                                score = 185_000,
                                attachmentCount = 18,
                                triangleEstimate = 140_000,
                                isJellyDoll = true,
                                isOverLimit = true,
                            ),
                        ),
                    ),
                    thermalGovernor = ThermalGovernorTelemetry(
                        budgetTier = "REDUCED",
                        emaFrameTimeMs = 18.5f,
                        targetFrameTimeMs = 16.7f,
                        thermalPressure = "MODERATE",
                        thermalHeadroom = 0.65f,
                        thermalHeadroomTier = "WARM",
                        effectiveBatterySaver = true,
                        androidGameMode = "BATTERY",
                        preferPowerEfficiency = true,
                        gpuOverloaded = false,
                    ),
                    simTelemetry = SimTelemetry(
                        simFps = 44.5f,
                        timeDilation = 0.98f,
                        physicsFps = 44.5f,
                        pingRttMs = 68L,
                        packetLossRatio = 0.015f,
                        activeAgents = 12,
                        activeScripts = 250,
                        updatedAtMs = 1_000L,
                        frameTimeMs = 22.4f,
                        netTimeMs = 1.2f,
                        physicsTimeMs = 4.1f,
                        scriptsTimeMs = 11.3f,
                        agentTimeMs = 2.6f,
                        imageTimeMs = 0.9f,
                        simObjects = 4321,
                        activeObjects = 87,
                        spareTimeMs = 3.25f,
                        sleepTimeMs = 0.65f,
                        scriptIps = 12450.5f,
                        inPps = 312.4f,
                        outPps = 489.75f,
                    ),
                    networkTelemetry = NetworkTelemetry(
                        udpInKbps = 96.0f,
                        udpOutKbps = 18.5f,
                        eventQueuePollCount = 10L,
                        eventQueueLastPollMs = 85L,
                        eventQueueAvgPollMs = 95.0f,
                        eventQueueMaxPollMs = 190L,
                        eventQueueIdleTimeouts = 6L,
                        eventQueueErrorPollCount = 3L,
                    ),
                    assetTelemetry = AssetPipelineTelemetry(
                        textures = AssetFetcherTelemetry(
                            ramHits = 50L,
                            misses = 10L,
                            httpErrors = 4L,
                            httpErrors429 = 2L,
                            httpErrors5xx = 1L,
                            httpErrors4xx = 1L,
                            httpTimeouts = 3L,
                            httpRetries = 5L,
                            windowHttpRequests = 40L,
                            windowHttpErrors = 4L,
                            decodeCount = 10L,
                            decodeAvgMs = 4.2f,
                            decodeMaxMs = 9.5f,
                            decodeP50Ms = 3.5f,
                            decodeP95Ms = 8.9f,
                            httpFetchCount = 12L,
                            httpFetchAvgMs = 41.25f,
                            httpFetchMaxMs = 91.0f,
                            httpFetchLastMs = 28.0f,
                            httpFetchP50Ms = 35.0f,
                            httpFetchP95Ms = 82.5f,
                            httpBytesIn = 524_288L,
                            httpInKbps = 420.5f,
                        ),
                        meshes = AssetFetcherTelemetry(
                            ramHits = 20L,
                            misses = 5L,
                            httpErrors = 2L,
                            httpErrors5xx = 2L,
                            httpTimeouts = 1L,
                            httpRetries = 2L,
                            windowHttpRequests = 10L,
                            windowHttpErrors = 1L,
                            decodeCount = 5L,
                            decodeAvgMs = 2.1f,
                            decodeMaxMs = 4.8f,
                            decodeP50Ms = 1.9f,
                            decodeP95Ms = 4.3f,
                            httpFetchCount = 6L,
                            httpFetchAvgMs = 24.5f,
                            httpFetchMaxMs = 52.0f,
                            httpFetchLastMs = 19.0f,
                            httpFetchP50Ms = 21.0f,
                            httpFetchP95Ms = 49.0f,
                        ),
                        materials = AssetFetcherTelemetry(
                            decodeCount = 3L,
                            decodeAvgMs = 1.4f,
                            decodeMaxMs = 2.9f,
                            decodeP50Ms = 1.2f,
                            decodeP95Ms = 2.6f,
                            httpFetchCount = 4L,
                            httpFetchAvgMs = 14.0f,
                            httpFetchMaxMs = 24.0f,
                            httpFetchLastMs = 12.0f,
                            httpFetchP50Ms = 12.5f,
                            httpFetchP95Ms = 22.0f,
                        ),
                        sculpts = AssetFetcherTelemetry(
                            ramHits = 4L,
                            misses = 2L,
                            decodeCount = 2L,
                            decodeAvgMs = 3.75f,
                            decodeMaxMs = 5.5f,
                            decodeP50Ms = 3.1f,
                            decodeP95Ms = 5.2f,
                            httpFetchCount = 2L,
                            httpFetchAvgMs = 18.75f,
                            httpFetchMaxMs = 31.0f,
                            httpFetchLastMs = 17.0f,
                            httpFetchP50Ms = 16.5f,
                            httpFetchP95Ms = 29.0f,
                        ),
                    ),
                    gpuTextureEvictions = 23L,
                    gpuTextureEvictedBytes = 8L * 1024L * 1024L,
                )
            }

            val result = reporter.exportSessionLogToDownloads(
                ctx = null,
                extraDiagnosticsLines = listOf("cap=https://sim.agni.lindenlab.com/cap/secret-token-12345"),
            )
            assertTrue("Expected Saved result, got $result", result is BugReportSaveResult.Saved)
            assertTrue("Missing Pipeline section", exportedMarkdown.contains("## Render Pipeline & Post-Processing Telemetry"))
            assertTrue("Missing backend label", exportedMarkdown.contains("Filament (Vulkan)"))
            assertTrue("Missing Frame Pacing section", exportedMarkdown.contains("## Frame Pacing, Phase Splits & Memory Telemetry"))
            assertTrue("Missing frame percentiles", exportedMarkdown.contains("fps=`58/60`"))
            assertTrue("Missing frame p95/p99", exportedMarkdown.contains("p50=`16.50 ms`, p95=`21.30 ms`, p99=`27.80 ms`"))
            assertTrue("Missing GPU & PSS memory", exportedMarkdown.contains("trackedGpu=`186 MB`") && exportedMarkdown.contains("total=`640 MB`"))
            assertTrue("Missing Compose UI jank", exportedMarkdown.contains("- **Compose UI Frame Pacing:**") && exportedMarkdown.contains("jank=`2/80` (`2.50%`)"))
            assertTrue("Missing J2K Decode section", exportedMarkdown.contains("## JPEG 2000 Decode & Texture Cache Telemetry"))
            assertTrue("Missing J2K throughput", exportedMarkdown.contains("throughput=`42.50 MP/s / 170.00 MB/s`"))
            assertTrue("Missing Asset Pipeline section", exportedMarkdown.contains("## Asset Pipeline & Texture Streamer Telemetry"))
            assertTrue(
                "Missing categorized HTTP errors and windowErrRate",
                exportedMarkdown.contains(
                    "httpErrors=`6` (429=2, 5xx=3, 4xx=1, timeouts=4, retries=7, windowErrRate=`10.00%`)",
                ),
            )
            assertTrue(
                "Missing texture decode percentiles",
                exportedMarkdown.contains("tex=`avg 4.20 ms / max 9.50 ms` (n=10) [p50 3.50 ms / p95 8.90 ms]"),
            )
            assertTrue(
                "Missing sculpt decode percentiles",
                exportedMarkdown.contains("sculpt=`avg 3.75 ms / max 5.50 ms` (n=2) [p50 3.10 ms / p95 5.20 ms]"),
            )
            assertTrue(
                "Missing httpFetch telemetry line",
                exportedMarkdown.contains("tex=`avg 41.25 ms / max 91.00 ms / last 28.00 ms` (n=12) [p50 35.00 ms / p95 82.50 ms]"),
            )
            assertTrue("Missing HTTP asset bandwidth", exportedMarkdown.contains("HTTP Asset Bandwidth"))
            assertTrue("Missing VRAM evictions", exportedMarkdown.contains("count=`23`, evictedBytes=`8388608` (8.00 MB)"))
            assertTrue("Missing Texture Streamer", exportedMarkdown.contains("- **Texture Streamer:** queued=`6`, active=`2`, readyForGpu=`5` (12 MB)"))
            assertTrue("Missing Network & Simulator section", exportedMarkdown.contains("## Network & Simulator Telemetry"))
            assertTrue("Missing EventQueue idleTimeouts", exportedMarkdown.contains("idleTimeouts=`6`"))
            assertTrue("Missing EventQueue errorPolls", exportedMarkdown.contains("errorPolls=`3`"))
            assertTrue("Missing sim ping & packetLoss", exportedMarkdown.contains("ping=`68 ms`, packetLoss=`1.50%`"))
            assertTrue("Missing sim frame/net/physics/scripts/agent/image/spare/sleep times", exportedMarkdown.contains("frame=`22.40 ms`, net=`1.20 ms`, physics=`4.10 ms`, scripts=`11.30 ms`, agent=`2.60 ms`, image=`0.90 ms`, spare=`3.25 ms`, sleep=`0.65 ms`"))
            assertTrue("Missing sim load & packets", exportedMarkdown.contains("simObjects=`4321`, activeObjects=`87`, scriptIps=`12450.50`, inPps=`312.40`, outPps=`489.75`"))
            assertTrue("Missing Thermal Governor section", exportedMarkdown.contains("## Thermal, Power & Frame Governor Telemetry"))
            assertTrue("Missing thermal tier", exportedMarkdown.contains("budgetTier=`REDUCED`"))
            assertTrue("Missing thermal headroom", exportedMarkdown.contains("headroom=`0.650` (tier=`WARM`)"))
            assertTrue("Missing Avatar Complexity section", exportedMarkdown.contains("## Avatar Complexity (ARC) Telemetry"))
            assertTrue("Missing ARC summary", exportedMarkdown.contains("nearbyAvatars=`5`, totalNearbyArc=`420000`, selfArc=`68000`"))
            assertTrue("Missing heaviest avatar entry", exportedMarkdown.contains("$heaviestAvatarId=185000"))
            assertFalse("Capability secret token must be sanitized", exportedMarkdown.contains("secret-token-12345"))
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun exportSessionLogToDownloadsGuardsNonFiniteAssetLatenciesAndErrorRates() {
        val reportsDir = Files.createTempDirectory("linkpoint-autobugreporter-nonfinite-test").toFile()
        try {
            var exportedMarkdown = ""
            val reporter = AutoBugReporter(
                context = null,
                prefs = Prefs(SimpleInMemorySharedPreferences()),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                downloadsExporter = { _, fileName, markdown ->
                    exportedMarkdown = markdown
                    BugReportSaveResult.Saved(fileName, "/tmp/$fileName")
                },
            )
            reporter.contextProvider = {
                AutoBugReporter.SessionContextSnapshot(
                    gridName = "Second Life",
                    regionName = "Sandbox",
                    connectionState = "Connected",
                    assetTelemetry = AssetPipelineTelemetry(
                        textures = AssetFetcherTelemetry(
                            ramHits = 5L,
                            windowHttpErrorRate = Float.NaN,
                            decodeCount = 3L,
                            decodeAvgMs = 4.0f,
                            decodeP50Ms = Float.NaN,
                            decodeP95Ms = Float.POSITIVE_INFINITY,
                            httpFetchCount = 2L,
                            httpFetchAvgMs = Float.NaN,
                            httpFetchP50Ms = Float.NEGATIVE_INFINITY,
                            httpFetchP95Ms = Float.NaN,
                        ),
                    ),
                )
            }

            val result = reporter.exportSessionLogToDownloads(ctx = null)
            assertTrue("Expected Saved result, got $result", result is BugReportSaveResult.Saved)
            assertFalse("Exported markdown must not contain NaN", exportedMarkdown.contains("NaN"))
            assertFalse("Exported markdown must not contain Infinity", exportedMarkdown.contains("Infinity"))
            assertTrue("Expected em-dash for non-finite windowErrRate", exportedMarkdown.contains("windowErrRate=`—`"))
            assertTrue(
                "Expected em-dash for non-finite decode percentiles",
                exportedMarkdown.contains("tex=`avg 4.00 ms / max 0.00 ms` (n=3) [p50 — / p95 —]"),
            )
            assertTrue(
                "Expected em-dash for non-finite httpFetch",
                exportedMarkdown.contains("tex=`avg — / max 0.00 ms / last 0.00 ms` (n=2) [p50 — / p95 —]"),
            )
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }
}
