package app.linkpoint.viewer.diagnostics

import android.content.SharedPreferences
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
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
            reporter.contextProvider = {
                AutoBugReporter.SessionContextSnapshot(
                    gridName = "Second Life",
                    regionName = "Sandbox",
                    connectionState = "Connected",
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
                        activeAgents = 12,
                        activeScripts = 250,
                        updatedAtMs = 1_000L,
                        frameTimeMs = 22.4f,
                        netTimeMs = 1.2f,
                        physicsTimeMs = 4.1f,
                        scriptsTimeMs = 11.3f,
                        agentTimeMs = 2.6f,
                        imageTimeMs = 0.9f,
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
                            decodeP50Ms = 3.5f,
                            decodeP95Ms = 8.9f,
                            httpFetchCount = 12L,
                            httpFetchAvgMs = 41.25f,
                            httpFetchP50Ms = 35.0f,
                            httpFetchP95Ms = 82.5f,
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
                            decodeP50Ms = 1.9f,
                            decodeP95Ms = 4.3f,
                            httpFetchCount = 6L,
                            httpFetchAvgMs = 24.5f,
                            httpFetchP50Ms = 21.0f,
                            httpFetchP95Ms = 49.0f,
                        ),
                        materials = AssetFetcherTelemetry(
                            decodeCount = 3L,
                            decodeAvgMs = 1.4f,
                            decodeP50Ms = 1.2f,
                            decodeP95Ms = 2.6f,
                            httpFetchCount = 4L,
                            httpFetchAvgMs = 14.0f,
                            httpFetchP50Ms = 12.5f,
                            httpFetchP95Ms = 22.0f,
                        ),
                        sculpts = AssetFetcherTelemetry(
                            ramHits = 4L,
                            misses = 2L,
                            decodeCount = 2L,
                            decodeAvgMs = 3.75f,
                            decodeP50Ms = 3.1f,
                            decodeP95Ms = 5.2f,
                            httpFetchCount = 2L,
                            httpFetchAvgMs = 18.75f,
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
            assertTrue("Missing Thermal Governor section", exportedMarkdown.contains("## Thermal Governor"))
            assertTrue("Missing thermal tier", exportedMarkdown.contains("tier=REDUCED"))
            assertTrue("Missing thermal headroom", exportedMarkdown.contains("headroom=0.65 (WARM)"))
            assertTrue("Missing Simulator Telemetry section", exportedMarkdown.contains("## Simulator Telemetry"))
            assertTrue("Missing frameTimeMs", exportedMarkdown.contains("frameTimeMs=22.40ms"))
            assertTrue("Missing netTimeMs", exportedMarkdown.contains("netTimeMs=1.20ms"))
            assertTrue("Missing physicsTimeMs", exportedMarkdown.contains("physicsTimeMs=4.10ms"))
            assertTrue("Missing scriptsTimeMs", exportedMarkdown.contains("scriptsTimeMs=11.30ms"))
            assertTrue("Missing agentTimeMs", exportedMarkdown.contains("agentTimeMs=2.60ms"))
            assertTrue("Missing imageTimeMs", exportedMarkdown.contains("imageTimeMs=0.90ms"))
            assertTrue("Missing EventQueue idleTimeouts", exportedMarkdown.contains("idleTimeouts=6"))
            assertTrue("Missing EventQueue errorPolls", exportedMarkdown.contains("errorPolls=3"))
            assertTrue(
                "Missing categorized HTTP errors and windowErrRate",
                exportedMarkdown.contains(
                    "httpErrors=6 (429=2, 5xx=3, 4xx=1, timeouts=4, retries=7, windowErrRate=10.00%)",
                ),
            )
            assertTrue(
                "Missing texture decode percentiles",
                exportedMarkdown.contains("textures=10 (4.20ms) [p50=3.50ms, p95=8.90ms]"),
            )
            assertTrue("Missing sculpt decode summary", exportedMarkdown.contains("sculpts=2 (3.75ms)"))
            assertTrue(
                "Missing sculpt decode percentiles",
                exportedMarkdown.contains("sculpts=2 (3.75ms) [p50=3.10ms, p95=5.20ms]"),
            )
            assertTrue(
                "Missing httpFetch telemetry line",
                exportedMarkdown.contains(
                    "httpFetch: textures=12 (41.25ms) [p50=35.00ms, p95=82.50ms], " +
                        "meshes=6 (24.50ms) [p50=21.00ms, p95=49.00ms], " +
                        "materials=4 (14.00ms) [p50=12.50ms, p95=22.00ms], " +
                        "sculpts=2 (18.75ms) [p50=16.50ms, p95=29.00ms]",
                ),
            )
            assertTrue("Missing VRAM evictions count", exportedMarkdown.contains("vramTextureEvictions=23"))
            assertTrue("Missing VRAM evicted MB", exportedMarkdown.contains("vramTextureEvictedMb=8.00MB"))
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
            assertTrue("Expected em-dash for non-finite windowErrRate", exportedMarkdown.contains("windowErrRate=—"))
            assertTrue("Expected avg-only decode when percentiles are non-finite", exportedMarkdown.contains("textures=3 (4.00ms),"))
            assertTrue("Expected em-dash for non-finite httpFetch", exportedMarkdown.contains("httpFetch: textures=—"))
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }
}
