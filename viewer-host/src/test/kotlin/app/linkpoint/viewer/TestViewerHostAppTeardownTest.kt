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
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral verification that [TestViewerHostApp.onTerminate] resets all viewer-host, world, and
 * media-audio singletons and drains [TestResetRegistry].
 */
@RunWith(RobolectricTestRunner::class)
class TestViewerHostAppTeardownTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun onTerminateResetsTrackedSingletonsAndDrainsRegistry() {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()

        RenderBackendProbe.gpuRendererEglProbeOverrideForTests = { "ViewerHostTestGPU" }
        UpdateNotifications.activeRelease = ReleaseInfo(
            tag = "v2.0.0.999",
            name = "Test Release",
            run = 999,
            apk = null,
        )
        val callNotification = VoiceCallNotifications.ActiveVoiceCallNotification(
            call = IncomingVoiceCall(callId = "vh-call", sessionId = UUID.randomUUID()),
            channelRevision = 1,
        )
        VoiceCallNotifications.activeIncomingCall = callNotification
        VoiceCallNotifications.activeMissedCalls["vh-call"] = callNotification
        MobileMaterialCompiler.onCompileFailure = { _, _ -> }
        assertNotNull(MobileMaterialCompiler.onCompileFailure)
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
        AppLocaleController.applyAppLocaleAndRefresh(context = app, languageTag = "fr")

        McpRuntime.updateStatus(McpRuntimeStatus.Failed(McpRuntimeFailureReason.ServerStartFailed("vh failure")))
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
        McpRuntime.externalRoutineTriggerTokenProvider = { "vh-token" }
        McpRuntime.isSessionConnected = { true }

        val saved = EventReminderStore.upsert(
            context = app,
            reminder = ScheduledEventReminder(
                id = "vh-event-1",
                title = "VH Event",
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
        assertEquals(1, saved.size)

        SessionPresenceStore.widgetRefreshDispatcher = { _, _ -> }
        SessionPresenceStore.tileRefreshDispatcher = { _, _ -> }
        SessionPresenceStore.wearSyncDispatcher = { _, _ -> }
        assertTrue(
            SessionPresenceStore.publish(
                context = app,
                candidate = SessionPresenceSnapshot(
                    connected = true,
                    regionName = "VH Region",
                    onlineFriendsCount = 2,
                    unreadImCount = 1,
                    voiceActive = false,
                    voiceMuted = false,
                ),
                forceImmediate = true,
            ),
        )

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

        val registryDrained = AtomicInteger(0)
        TestResetRegistry.register { registryDrained.incrementAndGet() }

        app.onTerminate()

        assertNull(RenderBackendProbe.gpuRendererEglProbeOverrideForTests)
        assertNull(UpdateNotifications.activeRelease)
        assertNull(VoiceCallNotifications.activeIncomingCall)
        assertTrue(VoiceCallNotifications.activeMissedCalls.isEmpty())
        assertNull(MobileMaterialCompiler.onCompileFailure)
        assertTrue(MobileMaterialCompiler.records.value.isEmpty())
        assertEquals(0L, NativeJ2kDecoder.telemetrySnapshot().decodeCount)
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
        assertEquals(1, registryDrained.get())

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
}
