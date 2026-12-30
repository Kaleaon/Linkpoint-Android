package app.linkpoint.viewer

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.update.ReleaseInfo
import app.linkpoint.viewer.update.UpdateUiState
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class BenchmarkIntentHandlingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun benchmarkWorkloadIntentSelectsBackendLocalGridAndWorldTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        val activity = MainActivity()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_backend", "opengl_es")
            val _ = putExtra("benchmark_workload", "local")
        }

        activity.handleBenchmarkIntent(host, intent)

        assertEquals(RenderEngineBackend.OPENGL_ES, host.renderEngineBackend.value)
        assertEquals("WORLD", host.debugTab.value)
        assertEquals(Grid.LOCAL.key, host.prefs.gridKey)
        assertTrue(host.updates.isAutoCheckSuppressed)
        assertTrue(host.bugReporter.isCrashPromptSuppressed)
    }

    @Test
    fun benchmarkModeSuppressesAutoUpdateChecksAndDismissesAvailableDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.updates.setStateForTest(
            UpdateUiState.Available(
                release = ReleaseInfo(
                    tag = "v2.0.0.688",
                    name = "Linkpoint 2.0.688",
                    run = 688,
                    apk = null,
                ),
                currentVersionName = "2.0.0",
            ),
        )
        val activity = MainActivity()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_mode", true)
        }

        activity.handleBenchmarkIntent(host, intent)

        assertTrue(host.updates.isAutoCheckSuppressed)
        assertTrue(host.bugReporter.isCrashPromptSuppressed)
        assertEquals(UpdateUiState.Idle, host.updates.state.value)
        assertNull(host.debugTab.value)
    }

    @Test
    fun benchmarkModeSuppressesExistingAndSubsequentCrashPromptsWithoutDroppingReports() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val existingCrash = host.bugReporter.captureEvent(
            severity = BugReportSeverity.NATIVE_OR_ANR,
            title = "Previous ANR",
            message = "Application Not Responding (ANR) in app.linkpoint.viewer",
        )
        assertNotNull(existingCrash)
        assertEquals(existingCrash!!.id, host.bugReporter.pendingCrashPrompt.value?.id)

        val activity = MainActivity()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_mode", true)
        }

        activity.handleBenchmarkIntent(host, intent)

        assertTrue(host.bugReporter.isCrashPromptSuppressed)
        assertNull(host.bugReporter.pendingCrashPrompt.value)
        assertTrue(host.bugReporter.reports.value.any { it.id == existingCrash.id })

        val subsequentCrash = host.bugReporter.captureEvent(
            severity = BugReportSeverity.NATIVE_OR_ANR,
            title = "Subsequent ANR during benchmark",
            message = "Input dispatching timed out",
        )
        assertNotNull(subsequentCrash)
        assertNull(host.bugReporter.pendingCrashPrompt.value)
        assertTrue(host.bugReporter.reports.value.any { it.id == subsequentCrash!!.id })
    }

    @Test
    fun suppressedBugReporterSkipsPendingCrashPromptWhenLoadingFromDisk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = app.getSharedPreferences("benchmark_crash_prompt_suppress_test", android.content.Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val reportsDir: File = Files.createTempDirectory("benchmark-crash-suppress-").toFile()
        try {
            val writerDispatcher = StandardTestDispatcher()
            val writer = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                reportUploader = { _, _, _ -> error("Unexpected upload in test") },
                ioDispatcher = writerDispatcher,
            )
            writerDispatcher.scheduler.advanceUntilIdle()
            val persistedCrash = writer.captureEvent(
                severity = BugReportSeverity.NATIVE_OR_ANR,
                title = "Persisted ANR",
                message = "ANR persisted before benchmark restart",
            )
            writerDispatcher.scheduler.advanceUntilIdle()
            assertNotNull(persistedCrash)
            assertEquals(persistedCrash!!.id, Prefs(sp).unacknowledgedCrashId)

            val readerDispatcher = StandardTestDispatcher()
            val reader = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                reportUploader = { _, _, _ -> error("Unexpected upload in test") },
                ioDispatcher = readerDispatcher,
            )
            // Suppress before async loadFromDisk completes, matching MainActivity.handleBenchmarkIntent.
            reader.setCrashPromptSuppressed(true)
            readerDispatcher.scheduler.advanceUntilIdle()

            assertTrue(reader.isCrashPromptSuppressed)
            assertNull(reader.pendingCrashPrompt.value)
            assertTrue(reader.reports.value.any { it.id == persistedCrash.id })
            assertEquals(persistedCrash.id, Prefs(sp).unacknowledgedCrashId)

            // Unsuppressing restores the unacknowledged crash prompt.
            reader.setCrashPromptSuppressed(false)
            assertEquals(persistedCrash.id, reader.pendingCrashPrompt.value?.id)
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun benchmarkExplicitTabOverridesDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_backend", "filament")
            val _ = putExtra("benchmark_workload", "dense-pbr")
            val _ = putExtra("benchmark_tab", "WORLD")
        }

        activity.handleBenchmarkIntent(host, intent)

        assertEquals(RenderEngineBackend.FILAMENT, host.renderEngineBackend.value)
        assertEquals("WORLD", host.debugTab.value)
        assertTrue(host.updates.isAutoCheckSuppressed)
        assertTrue(host.bugReporter.isCrashPromptSuppressed)
    }

    @Test
    fun benchmarkIntentWithoutWorkloadOrTabLeavesDebugTabAndUpdatesUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val existingCrash = host.bugReporter.captureEvent(
            severity = BugReportSeverity.NATIVE_OR_ANR,
            title = "Normal launch ANR",
            message = "Should remain visible for non-benchmark launches",
        )
        assertNotNull(existingCrash)
        val activity = MainActivity()

        activity.handleBenchmarkIntent(host, Intent())

        assertNull(host.debugTab.value)
        assertFalse(host.updates.isAutoCheckSuppressed)
        assertFalse(host.bugReporter.isCrashPromptSuppressed)
        assertEquals(existingCrash!!.id, host.bugReporter.pendingCrashPrompt.value?.id)
    }

    @Test
    fun benchmarkIntentRejectsNonLoopbackLoginUrl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_workload", "dense-pbr")
            val _ = putExtra("benchmark_login_url", "https://example.com/login")
        }

        activity.handleBenchmarkIntent(host, intent)

        assertEquals(LoginUi.Idle, host.loginUi.value)
        assertEquals("WORLD", host.debugTab.value)
    }

    @Test
    fun benchmarkPbrWorkloadsEnablePbrMaterialsRegardlessOfSeparatorOrCase() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()

        val workloads = listOf(
            "dense-pbr",
            "dense_pbr",
            "DENSE-PBR",
            "crowded-avatars",
            "crowded_avatars",
            "Crowded_Avatars",
            "teleport-churn",
            "teleport_churn",
            "Teleport_Churn",
        )
        for (workload in workloads) {
            host.setPbrMaterialsEnabled(false)
            assertFalse(host.pbrMaterialsEnabled.value)

            val intent = Intent().apply {
                val _ = putExtra("benchmark_workload", workload)
            }
            activity.handleBenchmarkIntent(host, intent)

            assertTrue("Expected PBR enabled for workload '$workload'", host.pbrMaterialsEnabled.value)
            assertTrue("Expected PBR pref enabled for workload '$workload'", host.prefs.pbrMaterialsEnabled)
        }
    }

    @Test
    fun benchmarkBaselineWorkloadsDisablePbrMaterialsRegardlessOfSeparatorOrCase() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()

        val workloads = listOf(
            "sparse-baseline",
            "sparse_baseline",
            "SPARSE-BASELINE",
            "local",
            "LOCAL",
        )
        for (workload in workloads) {
            for (initialEnabled in listOf(false, true)) {
                host.setPbrMaterialsEnabled(initialEnabled)
                val intent = Intent().apply {
                    val _ = putExtra("benchmark_workload", workload)
                }
                activity.handleBenchmarkIntent(host, intent)

                assertFalse("Expected PBR disabled for workload '$workload'", host.pbrMaterialsEnabled.value)
                assertFalse("Expected PBR pref disabled for workload '$workload'", host.prefs.pbrMaterialsEnabled)
            }
        }
    }

    @Test
    fun benchmarkAbsentUnknownOrTeleportOnlyIntentsLeavePbrMaterialsUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()

        for (initialEnabled in listOf(false, true)) {
            host.setPbrMaterialsEnabled(initialEnabled)
            activity.handleBenchmarkIntent(host, Intent())
            assertEquals(initialEnabled, host.pbrMaterialsEnabled.value)
            assertEquals(initialEnabled, host.prefs.pbrMaterialsEnabled)

            host.setPbrMaterialsEnabled(initialEnabled)
            val unknownWorkloadIntent = Intent().apply {
                val _ = putExtra("benchmark_workload", "unknown-workload")
            }
            activity.handleBenchmarkIntent(host, unknownWorkloadIntent)
            assertEquals(initialEnabled, host.pbrMaterialsEnabled.value)
            assertEquals(initialEnabled, host.prefs.pbrMaterialsEnabled)

            host.setPbrMaterialsEnabled(initialEnabled)
            val teleportOnlyIntent = Intent().apply {
                val _ = putExtra("benchmark_teleport_region", "BenchmarkRegionB")
            }
            activity.handleBenchmarkIntent(host, teleportOnlyIntent)
            assertEquals(initialEnabled, host.pbrMaterialsEnabled.value)
            assertEquals(initialEnabled, host.prefs.pbrMaterialsEnabled)
        }
    }

    @Test
    fun benchmarkFilamentVulkanBackendSelectsFilamentAndVulkanGraphicsApi() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRenderEngineBackend(RenderEngineBackend.OPENGL_ES)
        host.setFilamentGraphicsApi(FilamentGraphicsApi.OPENGL_ES)
        val activity = MainActivity()

        val intent = Intent().apply {
            val _ = putExtra("benchmark_backend", "filament_vulkan")
            val _ = putExtra("benchmark_workload", "dense-pbr")
        }
        activity.handleBenchmarkIntent(host, intent)

        assertEquals(RenderEngineBackend.FILAMENT, host.renderEngineBackend.value)
        assertEquals(FilamentGraphicsApi.VULKAN, host.filamentGraphicsApi.value)
        assertEquals(FilamentGraphicsApi.VULKAN.key, host.prefs.filamentGraphicsApiKey)
        assertTrue(host.pbrMaterialsEnabled.value)
        assertEquals("WORLD", host.debugTab.value)
        assertTrue(host.updates.isAutoCheckSuppressed)
    }

    @Test
    fun benchmarkFilamentApiExtraOverridesAndResetsPersistedGraphicsApi() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRenderEngineBackend(RenderEngineBackend.FILAMENT)
        host.setFilamentGraphicsApi(FilamentGraphicsApi.AUTO)
        val activity = MainActivity()

        val vulkanIntent = Intent().apply {
            val _ = putExtra("benchmark_backend", "filament")
            val _ = putExtra("benchmark_filament_api", "vulkan")
            val _ = putExtra("benchmark_workload", "local")
        }
        activity.handleBenchmarkIntent(host, vulkanIntent)
        assertEquals(RenderEngineBackend.FILAMENT, host.renderEngineBackend.value)
        assertEquals(FilamentGraphicsApi.VULKAN, host.filamentGraphicsApi.value)

        val glesApiIntent = Intent().apply {
            val _ = putExtra("benchmark_backend", "filament")
            val _ = putExtra("benchmark_filament_api", "opengl_es")
            val _ = putExtra("benchmark_workload", "local")
        }
        activity.handleBenchmarkIntent(host, glesApiIntent)
        assertEquals(RenderEngineBackend.FILAMENT, host.renderEngineBackend.value)
        assertEquals(FilamentGraphicsApi.OPENGL_ES, host.filamentGraphicsApi.value)
    }

    @Test
    fun benchmarkEmptyIntentLeavesFilamentGraphicsApiUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setFilamentGraphicsApi(FilamentGraphicsApi.AUTO)
        val activity = MainActivity()

        activity.handleBenchmarkIntent(host, Intent())

        assertEquals(FilamentGraphicsApi.AUTO, host.filamentGraphicsApi.value)
        assertFalse(host.updates.isAutoCheckSuppressed)
    }

    @Test
    fun benchmarkFilamentApiExtraSelectsVulkanOpenglEsAndAuto() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()

        val cases = listOf(
            "vulkan" to FilamentGraphicsApi.VULKAN,
            "opengl_es" to FilamentGraphicsApi.OPENGL_ES,
            "auto" to FilamentGraphicsApi.AUTO,
            " VULKAN " to FilamentGraphicsApi.VULKAN,
            "OpenGL_ES" to FilamentGraphicsApi.OPENGL_ES,
        )
        for ((rawExtra, expected) in cases) {
            val intent = Intent().apply {
                val _ = putExtra("benchmark_backend", "filament")
                val _ = putExtra("benchmark_filament_api", rawExtra)
            }
            activity.handleBenchmarkIntent(host, intent)

            assertEquals(RenderEngineBackend.FILAMENT, host.renderEngineBackend.value)
            assertEquals("Expected $expected for extra '$rawExtra'", expected, host.filamentGraphicsApi.value)
            assertEquals("Expected pref ${expected.key} for extra '$rawExtra'", expected.key, host.prefs.filamentGraphicsApiKey)
            assertTrue(host.updates.isAutoCheckSuppressed)
            assertTrue(host.bugReporter.isCrashPromptSuppressed)
        }
    }

    @Test
    fun benchmarkOmittedOrBlankFilamentApiLeavesExistingPreferenceUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()

        for (initial in listOf(FilamentGraphicsApi.VULKAN, FilamentGraphicsApi.OPENGL_ES, FilamentGraphicsApi.AUTO)) {
            host.setFilamentGraphicsApi(initial)
            val omittedIntent = Intent().apply {
                val _ = putExtra("benchmark_backend", "filament")
            }
            activity.handleBenchmarkIntent(host, omittedIntent)
            assertEquals(initial, host.filamentGraphicsApi.value)
            assertEquals(initial.key, host.prefs.filamentGraphicsApiKey)

            val blankIntent = Intent().apply {
                val _ = putExtra("benchmark_backend", "filament")
                val _ = putExtra("benchmark_filament_api", "   ")
            }
            activity.handleBenchmarkIntent(host, blankIntent)
            assertEquals(initial, host.filamentGraphicsApi.value)
            assertEquals(initial.key, host.prefs.filamentGraphicsApiKey)
        }
    }

    @Test
    fun benchmarkUnknownFilamentApiExtraLeavesExistingPreferenceUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setFilamentGraphicsApi(FilamentGraphicsApi.VULKAN)
        val activity = MainActivity()

        val intent = Intent().apply {
            val _ = putExtra("benchmark_filament_api", "metal")
        }
        activity.handleBenchmarkIntent(host, intent)

        assertEquals(FilamentGraphicsApi.VULKAN, host.filamentGraphicsApi.value)
        assertEquals(FilamentGraphicsApi.VULKAN.key, host.prefs.filamentGraphicsApiKey)
        assertTrue(host.updates.isAutoCheckSuppressed)
        assertTrue(host.bugReporter.isCrashPromptSuppressed)

        // An unknown API extra does not block a backend-inferred API.
        host.setFilamentGraphicsApi(FilamentGraphicsApi.OPENGL_ES)
        val inferredIntent = Intent().apply {
            val _ = putExtra("benchmark_backend", "filament_vulkan")
            val _ = putExtra("benchmark_filament_api", "metal")
        }
        activity.handleBenchmarkIntent(host, inferredIntent)

        assertEquals(RenderEngineBackend.FILAMENT, host.renderEngineBackend.value)
        assertEquals(FilamentGraphicsApi.VULKAN, host.filamentGraphicsApi.value)
        assertEquals(FilamentGraphicsApi.VULKAN.key, host.prefs.filamentGraphicsApiKey)
    }

    @Test
    fun benchmarkUnknownBackendExtraLeavesExistingPreferenceUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRenderEngineBackend(RenderEngineBackend.OPENGL_ES)
        val activity = MainActivity()

        val intent = Intent().apply {
            val _ = putExtra("benchmark_backend", "metal")
        }
        activity.handleBenchmarkIntent(host, intent)

        assertEquals(RenderEngineBackend.OPENGL_ES, host.renderEngineBackend.value)
        assertTrue(host.updates.isAutoCheckSuppressed)
        assertTrue(host.bugReporter.isCrashPromptSuppressed)
    }

    @Test
    fun benchmarkTeleportIntentPreservesRawSpacedRegionName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()
        val dispatched = mutableListOf<String>()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_teleport_region", "Bench teleport-churn 01")
        }

        activity.handleBenchmarkIntent(host, intent) { dispatched += it }

        assertEquals(listOf("Bench teleport-churn 01"), dispatched)
        assertTrue(host.updates.isAutoCheckSuppressed)
        assertTrue(host.bugReporter.isCrashPromptSuppressed)
    }

    @Test
    fun benchmarkTeleportIntentDecodesPercentEncodedRegionNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()
        val cases = listOf(
            "Bench teleport-churn 01",
            "Bench teleport-churn 02",
            "Bench + #1/Alpha",
        )

        for (regionName in cases) {
            val encoded = Uri.encode(regionName)
            assertFalse("Encoded region must not contain whitespace: $encoded", encoded.any { it.isWhitespace() })
            val dispatched = mutableListOf<String>()
            host.setPbrMaterialsEnabled(true)
            val intent = Intent().apply {
                val _ = putExtra("benchmark_teleport_region_encoded", encoded)
            }

            activity.handleBenchmarkIntent(host, intent) { dispatched += it }

            assertEquals(listOf(regionName), dispatched)
            assertTrue(host.pbrMaterialsEnabled.value)
            assertTrue(host.updates.isAutoCheckSuppressed)
            assertTrue(host.bugReporter.isCrashPromptSuppressed)
        }
    }

    @Test
    fun benchmarkTeleportIntentIgnoresBlankPercentEncodedRegionName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activity = MainActivity()
        val dispatched = mutableListOf<String>()
        val intent = Intent().apply {
            val _ = putExtra("benchmark_teleport_region_encoded", "%20%20")
        }

        activity.handleBenchmarkIntent(host, intent) { dispatched += it }

        assertTrue(dispatched.isEmpty())
        assertNull(resolveBenchmarkTeleportRegion(intent))
        assertFalse(host.updates.isAutoCheckSuppressed)
        assertFalse(host.bugReporter.isCrashPromptSuppressed)
    }

    @Test
    fun benchmarkTeleportIntentPrefersRawRegionOverEncodedWhenBothPresent() {
        val intent = Intent().apply {
            val _ = putExtra("benchmark_teleport_region", "Raw Region 01")
            val _ = putExtra("benchmark_teleport_region_encoded", Uri.encode("Encoded Region 02"))
        }

        assertEquals("Raw Region 01", resolveBenchmarkTeleportRegion(intent))
    }
}
