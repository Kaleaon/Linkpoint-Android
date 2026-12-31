package app.linkpoint.viewer

import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.ui.BuildStudioRecentSwatchSession
import app.linkpoint.viewer.ui.SampledSrgbColor
import app.linkpoint.viewer.update.ReleaseInfo
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.RenderBackendProbe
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
import java.util.Properties
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Guardrail verifying that [TestLinkpointApp.onTerminate] resets every tracked process-global
 * singleton and drains [TestResetRegistry], and that every Android and Wear module declares an
 * `application=` hook in `src/test/resources/robolectric.properties` backed by a `src/test/kotlin`
 * source file.
 */
@RunWith(RobolectricTestRunner::class)
class SingletonTeardownGuardrailTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun testLinkpointAppOnTerminateResetsAllTrackedSingletonsAndDrainsRegistry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        // 1. RenderBackendProbe
        RenderBackendProbe.gpuRendererEglProbeOverrideForTests = { "GuardrailTestGPU" }
        assertNotNull(RenderBackendProbe.gpuRendererEglProbeOverrideForTests)

        // 2. UpdateNotifications
        UpdateNotifications.activeRelease = ReleaseInfo(
            tag = "v2.0.0.999",
            name = "Guardrail Release",
            run = 999,
            apk = null,
        )
        assertNotNull(UpdateNotifications.activeRelease)

        // 3. VoiceCallNotifications
        val callNotification = VoiceCallNotifications.ActiveVoiceCallNotification(
            call = IncomingVoiceCall(callId = "guardrail-call", sessionId = UUID.randomUUID()),
            channelRevision = 1,
        )
        VoiceCallNotifications.activeIncomingCall = callNotification
        VoiceCallNotifications.activeMissedCalls["guardrail-call"] = callNotification
        assertNotNull(VoiceCallNotifications.activeIncomingCall)
        assertEquals(1, VoiceCallNotifications.activeMissedCalls.size)

        // 4. MobileMaterialCompiler
        MobileMaterialCompiler.onCompileFailure = { _, _ -> }
        assertNotNull(MobileMaterialCompiler.onCompileFailure)

        // 5. NativeJ2kDecoder
        val decoded = NativeJ2kDecoder.decodeWithTiming(
            bytes = byteArrayOf(1),
            discardLevels = 0,
            maxSourcePixels = 1024L,
        ) { _, _, _, outMeta ->
            outMeta[0] = 0
            outMeta[1] = 1
            outMeta[2] = 1
            outMeta[3] = 4
            byteArrayOf(1, 2, 3, 4)
        }
        assertNotNull(decoded)
        assertEquals(1L, NativeJ2kDecoder.telemetrySnapshot().decodeCount)

        // 6. AppLocaleController (SDK 35 defers refresh until config change, setting pendingConfigRefresh = true)
        AppLocaleController.applyAppLocaleAndRefresh(context = app, languageTag = "fr")

        // 7. McpRuntime
        McpRuntime.updateStatus(McpRuntimeStatus.Failed(McpRuntimeFailureReason.ServerStartFailed("guardrail failure")))
        McpRuntime.updateRelayState(
            McpRelayConnectionState(
                active = true,
                connected = true,
                relayUrl = "wss://relay.example.test",
                statusText = "Connected",
            ),
        )
        McpRuntime.routinesProvider = { emptyList() }
        McpRuntime.appFunctionsEnabledProvider = { false }
        McpRuntime.externalRoutineIntentEnabledProvider = { true }
        McpRuntime.externalRoutineTriggerTokenProvider = { "guardrail-token" }
        McpRuntime.isSessionConnected = { true }
        assertTrue(McpRuntime.status.value is McpRuntimeStatus.Failed)
        assertTrue(McpRuntime.relayState.value.connected)

        // 8. EventReminderStore
        val savedReminders = EventReminderStore.upsert(
            context = app,
            reminder = ScheduledEventReminder(
                id = "guardrail-event-1",
                title = "Guardrail Event",
                regionName = "Sandbox",
                localX = 128,
                localY = 128,
                localZ = 25,
                slurl = "secondlife://Sandbox/128/128/25",
                startTimeUtcMs = 2_000_000L,
                endTimeUtcMs = 3_000_000L,
                leadTimeMinutes = 10,
                triggerAtUtcMs = 1_400_000L,
            ),
        )
        assertEquals(1, savedReminders.size)

        // 9. SessionPresenceStore
        SessionPresenceStore.widgetRefreshDispatcher = { _, _ -> }
        SessionPresenceStore.tileRefreshDispatcher = { _, _ -> }
        SessionPresenceStore.wearSyncDispatcher = { _, _ -> }
        val published = SessionPresenceStore.publish(
            context = app,
            candidate = SessionPresenceSnapshot(
                connected = true,
                regionName = "Guardrail Region",
                onlineFriendsCount = 3,
                unreadImCount = 1,
                voiceActive = false,
                voiceMuted = false,
            ),
            forceImmediate = true,
        )
        assertTrue(published)
        assertTrue(SessionPresenceStore.snapshot.value.connected)

        // 10. WebViewLocaleGuard
        val guardInvocations = AtomicInteger(0)
        WebViewLocaleGuard.createWebViewInternal(
            context = app,
            sdkInt = Build.VERSION_CODES.S_V2,
            storedTagProvider = {
                guardInvocations.incrementAndGet()
                ""
            },
            webViewFactory = { Unit },
        )
        assertEquals(1, guardInvocations.get())
        // While guarded, a second call must not invoke storedTagProvider.
        WebViewLocaleGuard.createWebViewInternal(
            context = app,
            sdkInt = Build.VERSION_CODES.S_V2,
            storedTagProvider = {
                guardInvocations.incrementAndGet()
                ""
            },
            webViewFactory = { Unit },
        )
        assertEquals(1, guardInvocations.get())

        // 11. BuildStudioRecentSwatchSession
        BuildStudioRecentSwatchSession.record(SampledSrgbColor(0.25f, 0.5f, 0.75f))
        assertEquals(1, BuildStudioRecentSwatchSession.swatches.value.size)

        // 12. TestResetRegistry
        val registryDrainedCount = AtomicInteger(0)
        TestResetRegistry.register { registryDrainedCount.incrementAndGet() }

        // Invoke centralized teardown
        app.onTerminate()

        // Verify all tracked singletons and registry returned to clean default state
        assertNull(RenderBackendProbe.gpuRendererEglProbeOverrideForTests)
        assertNull(UpdateNotifications.activeRelease)
        assertNull(VoiceCallNotifications.activeIncomingCall)
        assertTrue(VoiceCallNotifications.activeMissedCalls.isEmpty())
        assertNull(MobileMaterialCompiler.onCompileFailure)
        assertTrue(MobileMaterialCompiler.records.value.isEmpty())
        assertEquals(0L, NativeJ2kDecoder.telemetrySnapshot().decodeCount)
        assertEquals(0L, NativeJ2kDecoder.telemetrySnapshot().failureCount)
        assertFalse(AppLocaleController.consumePendingConfigRefresh())
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertEquals(McpRelayConnectionState(), McpRuntime.relayState.value)
        assertNull(McpRuntime.policyController)
        assertNull(McpRuntime.sessionBridge)
        assertNull(McpRuntime.quickRoutineRunner)
        assertEquals(BuiltInRoutines.ALL, McpRuntime.routinesProvider())
        assertTrue(McpRuntime.appFunctionsEnabledProvider())
        assertFalse(McpRuntime.externalRoutineIntentEnabledProvider())
        assertEquals("", McpRuntime.externalRoutineTriggerTokenProvider())
        assertFalse(McpRuntime.isSessionConnected())
        assertTrue(EventReminderStore.loadAll(app).isEmpty())
        assertEquals(SessionPresenceSnapshot.OFFLINE, SessionPresenceStore.snapshot.value)
        assertTrue(BuildStudioRecentSwatchSession.swatches.value.isEmpty())
        assertEquals(1, registryDrainedCount.get())

        // After reset, WebViewLocaleGuard must guard first init again.
        WebViewLocaleGuard.createWebViewInternal(
            context = app,
            sdkInt = Build.VERSION_CODES.S_V2,
            storedTagProvider = {
                guardInvocations.incrementAndGet()
                ""
            },
            webViewFactory = { Unit },
        )
        assertEquals(2, guardInvocations.get())
    }

    @Test
    fun allAndroidAndWearModulesDeclareApplicationInRobolectricProperties() {
        val repoRoot = resolveRepoRoot()
        val excludedDirNames = setOf("build", ".gradle", ".git")
        val propsFiles = repoRoot
            .walkTopDown()
            .onEnter { dir -> dir.name !in excludedDirNames }
            .filter { file -> file.isFile && file.name == "robolectric.properties" }
            .sortedBy { file -> file.relativeTo(repoRoot).invariantSeparatorsPath }
            .toList()

        assertTrue(
            "Expected to discover at least one robolectric.properties file under $repoRoot",
            propsFiles.isNotEmpty(),
        )

        val discoveredModules = mutableSetOf<String>()
        for (propsFile in propsFiles) {
            val relPath = propsFile.relativeTo(repoRoot).invariantSeparatorsPath
            val suffix = "/src/test/resources/robolectric.properties"
            assertTrue(
                "Unexpected robolectric.properties location (expected <module>$suffix): $relPath",
                relPath.endsWith(suffix),
            )
            val module = relPath.removeSuffix(suffix)
            discoveredModules += module

            val props = Properties().apply { propsFile.inputStream().use { load(it) } }
            val configuredApp = props.getProperty("application")?.trim()
            assertFalse(
                ":$module robolectric.properties must declare a non-blank application=",
                configuredApp.isNullOrBlank(),
            )
            val appClassName = checkNotNull(configuredApp)
            if (module == "app") {
                assertEquals(
                    ":app robolectric.properties must point to app.linkpoint.viewer.TestLinkpointApp",
                    "app.linkpoint.viewer.TestLinkpointApp",
                    appClassName,
                )
            }
            val expectedSourceFile = File(
                repoRoot,
                "$module/src/test/kotlin/${appClassName.replace('.', '/')}.kt",
            )
            assertTrue(
                ":$module robolectric.properties application=$appClassName source file missing at " +
                    expectedSourceFile.relativeTo(repoRoot).invariantSeparatorsPath,
                expectedSourceFile.isFile,
            )
        }

        assertTrue(
            "Expected :app to be discovered among robolectric.properties modules: $discoveredModules",
            "app" in discoveredModules,
        )
        assertTrue(
            "Expected :viewer-host to be discovered among robolectric.properties modules: $discoveredModules",
            "viewer-host" in discoveredModules,
        )
        assertTrue(
            "Expected :viewer-ui-components to be discovered among robolectric.properties modules: $discoveredModules",
            "viewer-ui-components" in discoveredModules,
        )
        assertFalse(
            "Pure-JVM :feature-settings should not declare robolectric.properties: $discoveredModules",
            "feature-settings" in discoveredModules,
        )
        assertFalse(
            "Pure-JVM :viewer-ui-state should not declare robolectric.properties: $discoveredModules",
            "viewer-ui-state" in discoveredModules,
        )
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repository root containing settings.gradle.kts")
    }
}
