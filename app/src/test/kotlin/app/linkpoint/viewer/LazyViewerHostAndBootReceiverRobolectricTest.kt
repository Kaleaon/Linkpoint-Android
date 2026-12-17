package app.linkpoint.viewer

import android.appwidget.AppWidgetManager
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTierThresholds
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.notifications.ChatDirectReplyReceiver
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.notifications.EventReminderReceiver
import app.linkpoint.viewer.notifications.McpApprovalActionReceiver
import app.linkpoint.viewer.tiles.LinkpointAwayTileService
import app.linkpoint.viewer.tiles.LinkpointVoiceMuteTileService
import app.linkpoint.viewer.voice.VoiceCallActionReceiver
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.widgets.PresenceGlanceWidgetReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Robolectric [LinkpointApp] subclass that tracks lazy `installNativeJ2kDecoder()` invocations
 * while keeping [LinkpointApp.onCreate] lightweight (matching production behavior without `.so` loads).
 */
class LazyTrackingLinkpointApp : LinkpointApp() {
    val j2kInstallCalls = AtomicInteger(0)

    override fun probeDeviceHardwareProfile(): DeviceHardwareProfile = DeviceHardwareProfile(
        isLowRamDevice = false,
        totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
        memoryClassMb = 256,
        largeMemoryClassMb = 512,
        maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
    )

    override fun initNativeGraphics() {
        // Native Android .so libraries are not loaded on the host JVM.
    }

    override fun installNativeJ2kDecoder(): Boolean {
        val _ = j2kInstallCalls.incrementAndGet()
        return false
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = LazyTrackingLinkpointApp::class)
class LazyViewerHostAndBootReceiverRobolectricTest {

    private lateinit var app: LazyTrackingLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        EventReminderStore.clearAllForTesting(app)
    }

    @After
    fun tearDown() {
        EventReminderStore.clearAllForTesting(app)
    }

    @Test
    fun onCreateLeavesHostUninitializedAndSkipsNativeJ2kDecoder() {
        assertNull("LinkpointApp.onCreate() must not eagerly construct ViewerHost", app.hostOrNull)
        assertEquals(
            "LinkpointApp.onCreate() must not eagerly load NativeJ2kDecoder",
            0,
            app.j2kInstallCalls.get(),
        )
        assertNotNull("Lightweight bugReporter must still initialize in onCreate()", app.bugReporter)
    }

    @Test
    fun eventReminderReceiversDoNotInitializeViewerHostOrNativeJ2k() {
        val nowMs = System.currentTimeMillis()
        val dueReminder = ScheduledEventReminder(
            id = "lazy_boot_1",
            title = "Quiet Harbor Concert",
            regionName = "Quiet Harbor",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Quiet%20Harbor/128/128/25",
            startTimeUtcMs = nowMs + 15L * 60_000L,
            endTimeUtcMs = nowMs + 75L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs - 1_000L,
        )
        val _ = EventReminderStore.upsert(app, dueReminder)

        EventReminderBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        EventReminderBootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        val fireIntent = Intent(app, EventReminderReceiver::class.java).apply {
            action = EventReminderReceiver.ACTION_FIRE_REMINDER
            putExtra(EventReminderReceiver.EXTRA_REMINDER_ID, dueReminder.id)
        }
        EventReminderReceiver().onReceive(app, fireIntent)

        assertNull("Event reminder receivers must not initialize ViewerHost", app.hostOrNull)
        assertEquals(0, app.j2kInstallCalls.get())
    }

    @Test
    fun offlineWidgetAndQuickSettingsTilesDoNotInitializeViewerHost() {
        val widgetUpdate = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(1))
        }
        PresenceGlanceWidgetReceiver().onReceive(app, widgetUpdate)

        val voiceTile = Robolectric.buildService(LinkpointVoiceMuteTileService::class.java).create().get()
        val awayTile = Robolectric.buildService(LinkpointAwayTileService::class.java).create().get()
        voiceTile.onStartListening()
        voiceTile.onClick()
        awayTile.onStartListening()
        awayTile.onClick()

        assertNull("Offline widget and Quick Settings tiles must not initialize ViewerHost", app.hostOrNull)
        assertEquals(0, app.j2kInstallCalls.get())
    }

    @Test
    fun opportunisticReceiversLocaleRefreshAndMemoryCallbacksDoNotInitializeViewerHost() {
        LocaleRefreshCoordinator.refresh(app)
        AppLocaleController.setAppLocale(app, "fr")
        app.onConfigurationChanged(Configuration(app.resources.configuration))
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        app.onLowMemory()

        ChatDirectReplyReceiver().onReceive(app, Intent("app.linkpoint.viewer.action.DIRECT_REPLY"))
        McpApprovalActionReceiver().onReceive(
            app,
            Intent(McpApprovalNotificationActions.ACTION_DENY).apply {
                putExtra(McpApprovalNotificationActions.EXTRA_REQUEST_ID, "req-1")
                putExtra(McpApprovalNotificationActions.EXTRA_ACTION_NONCE, "nonce-1")
            },
        )
        VoiceCallActionReceiver().onReceive(
            app,
            Intent(VoiceCallNotifications.ACTION_TOGGLE_MUTE),
        )

        val voiceTrampoline = Robolectric.buildActivity(VoiceCallAcceptActivity::class.java).create()
        val shortcutTrampoline = Robolectric.buildActivity(LauncherShortcutActivity::class.java).create()
        try {
            assertTrue(voiceTrampoline.get().isFinishing)
            assertTrue(shortcutTrampoline.get().isFinishing)
        } finally {
            val _ = voiceTrampoline.destroy()
            val _ = shortcutTrampoline.destroy()
        }

        assertNull("Opportunistic callers must not initialize ViewerHost", app.hostOrNull)
        assertEquals(0, app.j2kInstallCalls.get())
    }

    @Test
    fun concurrentFirstHostAccessInitializesViewerHostAndNativeJ2kExactlyOnce() {
        assertNull(app.hostOrNull)
        val threadCount = 4
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val hosts = arrayOfNulls<ViewerHost>(threadCount)
        val errors = arrayOfNulls<Throwable>(threadCount)

        for (i in 0 until threadCount) {
            Thread {
                try {
                    val _ = startGate.await(5, TimeUnit.SECONDS)
                    hosts[i] = app.host
                } catch (t: Throwable) {
                    errors[i] = t
                } finally {
                    doneGate.countDown()
                }
            }.start()
        }
        startGate.countDown()
        assertTrue("Concurrent host init threads timed out", doneGate.await(15, TimeUnit.SECONDS))

        for (i in 0 until threadCount) {
            assertNull("Unexpected error on thread $i: ${errors[i]}", errors[i])
            assertNotNull("Thread $i received null host", hosts[i])
            assertSame("All concurrent callers must receive the exact same ViewerHost", hosts[0], hosts[i])
        }
        assertSame(hosts[0], app.hostOrNull)
        assertEquals("NativeJ2kDecoder must be installed exactly once", 1, app.j2kInstallCalls.get())
        assertTrue(
            "BackgroundAssetCacheEngine should start once ViewerHost is initialized",
            hosts[0]!!.backgroundCache.telemetry.value.running,
        )
    }

    @Test
    fun mainActivityInitializesHostOnceAndReconcilesPersistedBootReceiverState() {
        val bootComponent = ComponentName(app, EventReminderBootReceiver::class.java)
        app.packageManager.setComponentEnabledSetting(
            bootComponent,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        val nowMs = System.currentTimeMillis()
        val future = ScheduledEventReminder(
            id = "main_reconcile_1",
            title = "Foreground Reconcile Event",
            regionName = "Sun Island",
            localX = 64,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Sun%20Island/64/64/25",
            startTimeUtcMs = nowMs + 2L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 60L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, future)

        assertNull(app.hostOrNull)
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            assertNotNull("MainActivity must trigger lazy ViewerHost initialization", app.hostOrNull)
            assertEquals(1, app.j2kInstallCalls.get())
            assertEquals(
                "MainActivity must reconcile EventReminderBootReceiver for persisted future reminders",
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                app.packageManager.getComponentEnabledSetting(bootComponent),
            )
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun bubbleChatActivityInitializesHostOnceOnFirstAccess() {
        assertNull(app.hostOrNull)
        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java).create()
        try {
            assertNotNull("BubbleChatActivity must trigger lazy ViewerHost initialization", app.hostOrNull)
            assertEquals(1, app.j2kInstallCalls.get())
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun viewerServiceInitializesHostOnceOnFirstAccess() {
        assertNull(app.hostOrNull)
        val controller = Robolectric.buildService(ViewerService::class.java).create()
        try {
            val _ = controller.get().resolveHostEffectiveConnectionState()
            assertNotNull("ViewerService must trigger lazy ViewerHost initialization", app.hostOrNull)
            assertEquals(1, app.j2kInstallCalls.get())
        } finally {
            val _ = controller.destroy()
        }
    }
}
