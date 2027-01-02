package app.linkpoint.wear

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearOffWristAwayController
import app.linkpoint.wear.data.WearOffWristAwayCoordinator
import app.linkpoint.wear.data.WearOffWristAwayMonitor
import app.linkpoint.wear.data.WearOffWristAwayService
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.ui.WearMainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.SensorEventBuilder

@RunWith(RobolectricTestRunner::class)
class WearOffWristAwayServiceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("linkpoint_wear_presence", Context.MODE_PRIVATE).edit().clear().commit()
        WearPresenceStore.resetForTesting()
        WearOffWristAwayCoordinator.resetForTesting()
        WearOffWristAwayService.resetForTesting()
        WearCommandSender.resetForTesting()
    }

    @After
    fun tearDown() {
        WearCommandSender.resetForTesting()
        WearOffWristAwayService.resetForTesting()
        WearOffWristAwayCoordinator.resetForTesting()
        WearPresenceStore.resetForTesting()
        context.getSharedPreferences("linkpoint_wear_presence", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `controller restores online after process restart and preserves manual away and busy overrides`() {
        val commands = mutableListOf<WearCommand.SetPresence>()
        val autoAwayEvents = mutableListOf<Boolean>()
        var pendingTask: (() -> Unit)? = null

        // Simulated restart while already off-wrist with persisted autoAwayActive = true.
        val restoredController = WearOffWristAwayController(
            debounceMs = 15_000L,
            initialAutoAwayActive = true,
            scheduleDebounce = { _, task ->
                pendingTask = task
                { pendingTask = null }
            },
            onSendPresenceCommand = { commands += it },
            onAutoAwayActiveChanged = { autoAwayEvents += it },
        )
        restoredController.updatePolicy(
            enabled = true,
            sessionConnected = true,
            presenceStatus = PresenceStatus.AWAY,
        )
        assertTrue(restoredController.isAutoAwayActive)

        // Watch returns on-wrist -> restores ONLINE and clears autoAwayActive.
        restoredController.onBodyStateChanged(isOnBody = true)
        assertEquals(listOf(WearCommand.SetPresence(PresenceStatus.ONLINE)), commands)
        assertEquals(listOf(false), autoAwayEvents)
        assertFalse(restoredController.isAutoAwayActive)

        // Manual AWAY override: removing watch does not claim autoAwayActive or restore ONLINE.
        restoredController.updatePolicy(
            enabled = true,
            sessionConnected = true,
            presenceStatus = PresenceStatus.AWAY,
        )
        restoredController.onBodyStateChanged(isOnBody = false)
        pendingTask?.invoke()
        assertEquals(1, commands.size)
        assertFalse(restoredController.isAutoAwayActive)
        restoredController.onBodyStateChanged(isOnBody = true)
        assertEquals(1, commands.size)

        // Manual BUSY override: removing watch does not claim autoAwayActive or restore ONLINE.
        restoredController.updatePolicy(
            enabled = true,
            sessionConnected = true,
            presenceStatus = PresenceStatus.BUSY,
        )
        restoredController.onBodyStateChanged(isOnBody = false)
        pendingTask?.invoke()
        assertEquals(1, commands.size)
        assertFalse(restoredController.isAutoAwayActive)
        restoredController.onBodyStateChanged(isOnBody = true)
        assertEquals(1, commands.size)

        // reset() does not notify onAutoAwayActiveChanged(false) so OS service restarts preserve persistence.
        val persistedEvents = mutableListOf<Boolean>()
        val restartable = WearOffWristAwayController(
            debounceMs = 15_000L,
            initialAutoAwayActive = true,
            scheduleDebounce = { _, task ->
                pendingTask = task
                { pendingTask = null }
            },
            onSendPresenceCommand = { commands += it },
            onAutoAwayActiveChanged = { persistedEvents += it },
        )
        restartable.reset()
        assertTrue("reset() must not clear persisted autoAwayActive callback", persistedEvents.isEmpty())
    }

    @Test
    fun `presence store persists autoAwayActive across restarts and clears it on opt-out or disconnect`() {
        WearPresenceStore.offWristCoordinatorReconciler = {}
        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(connected = true, regionName = "Ahern", presenceStatus = PresenceStatus.AWAY),
        )
        WearPresenceStore.setOffWristAwayEnabled(context, true)
        WearPresenceStore.setOffWristAutoAwayActive(context, true)
        assertTrue(WearPresenceStore.offWristAutoAwayActive.value)

        // Simulate process restart by resetting in-memory cache while preserving SharedPreferences.
        WearPresenceStore.resetForTesting()
        WearPresenceStore.offWristCoordinatorReconciler = {}
        assertTrue(WearPresenceStore.readOffWristAutoAwayActive(context))

        // Disconnecting clears autoAwayActive in memory and on disk.
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE)
        assertFalse(WearPresenceStore.offWristAutoAwayActive.value)
        WearPresenceStore.resetForTesting()
        WearPresenceStore.offWristCoordinatorReconciler = {}
        assertFalse(WearPresenceStore.readOffWristAutoAwayActive(context))

        // Reconnect + opt-in + autoAwayActive, then opt-out clears autoAwayActive.
        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(connected = true, regionName = "Ahern", presenceStatus = PresenceStatus.AWAY),
        )
        WearPresenceStore.setOffWristAutoAwayActive(context, true)
        assertTrue(WearPresenceStore.readOffWristAutoAwayActive(context))

        WearPresenceStore.setOffWristAwayEnabled(context, false)
        assertFalse(WearPresenceStore.offWristAutoAwayActive.value)
        WearPresenceStore.resetForTesting()
        WearPresenceStore.offWristCoordinatorReconciler = {}
        assertFalse(WearPresenceStore.readOffWristAutoAwayActive(context))
    }

    @Test
    fun `coordinator starts service only when enabled connected and sensor available and stops on disconnect or opt-out`() {
        val startedIntents = mutableListOf<Intent>()
        val stoppedIntents = mutableListOf<Intent>()
        var sensorAvailable = false
        var serviceRunning = false

        WearOffWristAwayCoordinator.sensorAvailabilityProvider = { sensorAvailable }
        WearOffWristAwayCoordinator.serviceStarter = { _, intent ->
            startedIntents += intent
            serviceRunning = true
        }
        WearOffWristAwayCoordinator.serviceStopper = { _, intent ->
            stoppedIntents += intent
            serviceRunning = false
        }
        WearOffWristAwayCoordinator.runningStateProvider = { serviceRunning }

        // Connected + enabled, but no sensor -> stopped, never started.
        WearPresenceStore.update(context, WearPresenceSnapshot(connected = true, regionName = "Ahern"))
        WearPresenceStore.setOffWristAwayEnabled(context, true)
        assertTrue(startedIntents.isEmpty())
        assertTrue(stoppedIntents.isNotEmpty())

        // Sensor available while connected + enabled -> starts service.
        sensorAvailable = true
        val startResult = WearOffWristAwayCoordinator.reconcile(context)
        assertEquals(WearOffWristAwayCoordinator.ReconcileResult.STARTED, startResult)
        assertEquals(1, startedIntents.size)

        // Subsequent snapshot while already running does not re-invoke startForegroundService.
        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 3),
        )
        assertEquals(1, startedIntents.size)

        // Disconnect stops the service.
        val stopsBeforeDisconnect = stoppedIntents.size
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE)
        assertEquals(stopsBeforeDisconnect + 1, stoppedIntents.size)
        assertFalse(serviceRunning)

        // Reconnect starts again; opt-out stops it.
        WearPresenceStore.update(context, WearPresenceSnapshot(connected = true, regionName = "Ahern"))
        assertEquals(2, startedIntents.size)
        assertTrue(serviceRunning)

        val stopsBeforeOptOut = stoppedIntents.size
        WearPresenceStore.setOffWristAwayEnabled(context, false)
        assertEquals(stopsBeforeOptOut + 1, stoppedIntents.size)
        assertFalse(serviceRunning)
    }

    @Test
    fun `coordinator catches background start restriction defers safely and starts on foreground reconcile`() {
        var blockStart = true
        var startAttempts = 0
        WearOffWristAwayCoordinator.sensorAvailabilityProvider = { true }
        WearOffWristAwayCoordinator.runningStateProvider = { false }
        WearOffWristAwayCoordinator.serviceStarter = { _, _ ->
            startAttempts++
            if (blockStart) {
                throw SecurityException("Background foreground service start blocked")
            }
        }
        WearOffWristAwayCoordinator.serviceStopper = { _, _ -> }

        WearPresenceStore.offWristCoordinatorReconciler = {}
        WearPresenceStore.setOffWristAwayEnabled(context, true)
        WearPresenceStore.update(context, WearPresenceSnapshot(connected = true, regionName = "Ahern"))

        val deferredResult = WearOffWristAwayCoordinator.reconcile(context)
        assertEquals(WearOffWristAwayCoordinator.ReconcileResult.DEFERRED_BACKGROUND_START, deferredResult)
        assertTrue(WearOffWristAwayCoordinator.startDeferred.value)
        assertEquals(1, startAttempts)

        // Foreground launch clears deferral and starts the service.
        blockStart = false
        val promotedResult = WearOffWristAwayCoordinator.reconcile(context)
        assertEquals(WearOffWristAwayCoordinator.ReconcileResult.STARTED, promotedResult)
        assertFalse(WearOffWristAwayCoordinator.startDeferred.value)
        assertEquals(2, startAttempts)
    }

    @Test
    fun `foreground service posts ongoing notification registers off-body sensor and handles stop action`() {
        val offBodySensor = installShadowOffBodySensor()
        WearPresenceStore.offWristCoordinatorReconciler = {}
        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(connected = true, regionName = "Ahern", presenceStatus = PresenceStatus.ONLINE),
        )
        WearPresenceStore.setOffWristAwayEnabled(context, true)

        val controller = Robolectric.buildService(
            WearOffWristAwayService::class.java,
            WearOffWristAwayService.createStartIntent(context),
        ).create().startCommand(0, 1)
        val service = controller.get()

        assertTrue(WearOffWristAwayService.isRunning)
        assertTrue(service.monitor?.isSensorRegistered == true)

        val shadowService = shadowOf(service)
        val notification = shadowService.lastForegroundNotification
        assertNotNull("Expected foreground notification", notification)
        assertEquals(WearOffWristAwayService.NOTIFICATION_ID, shadowService.lastForegroundNotificationId)
        assertTrue(
            "Expected ongoing notification flag",
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
        )
        assertEquals(WearOffWristAwayService.CHANNEL_ID, notification.channelId)
        assertEquals(
            WearMainActivity::class.java.name,
            shadowOf(notification.contentIntent).savedIntent.component?.className,
        )
        assertEquals(1, notification.actions?.size)
        val stopActionIntent = shadowOf(notification.actions[0].actionIntent).savedIntent
        assertEquals(WearOffWristAwayService.ACTION_DISABLE_AUTO_AWAY, stopActionIntent.action)

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val channel = notificationManager?.getNotificationChannel(WearOffWristAwayService.CHANNEL_ID)
        assertNotNull("Expected notification channel", channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel?.importance)

        // Verify sensor manager actually has the listener registered.
        val sensorManager = context.getSystemService(SensorManager::class.java)
        assertTrue(shadowOf(sensorManager).hasListener(service.monitor, offBodySensor))

        // Triggering the stop action disables Auto Away, unregisters sensor, and stops service.
        val _ = service.onStartCommand(
            Intent(context, WearOffWristAwayService::class.java).apply {
                action = WearOffWristAwayService.ACTION_DISABLE_AUTO_AWAY
            },
            0,
            2,
        )
        assertFalse(WearPresenceStore.offWristAwayEnabled.value)
        assertFalse(WearOffWristAwayService.isRunning)
        assertFalse(shadowOf(sensorManager).hasListener(service.monitor, offBodySensor))
        assertTrue(shadowService.isStoppedBySelf)

        val _ = controller.destroy()
    }

    @Test
    fun `foreground service dispatches away restores online across restart and stops on disconnect`() {
        val offBodySensor = installShadowOffBodySensor()
        val dispatched = mutableListOf<WearCommand>()
        WearCommandSender.dispatcher = { _, command, onResult ->
            dispatched += command
            onResult(WearCommandResult.Sent)
        }
        WearPresenceStore.offWristCoordinatorReconciler = {}

        var scheduledDebounceTask: (() -> Unit)? = null
        WearOffWristAwayService.monitorFactory = { ctx, initialAutoAway, onSend, onAutoAwayChanged ->
            WearOffWristAwayMonitor(
                context = ctx,
                debounceMs = 15_000L,
                initialAutoAwayActive = initialAutoAway,
                onSendPresenceCommand = onSend,
                onAutoAwayActiveChanged = onAutoAwayChanged,
                scheduleDebounceOverride = { _, task ->
                    scheduledDebounceTask = task
                    { scheduledDebounceTask = null }
                },
            )
        }

        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(connected = true, regionName = "Ahern", presenceStatus = PresenceStatus.ONLINE),
        )
        WearPresenceStore.setOffWristAwayEnabled(context, true)

        val firstController = Robolectric.buildService(
            WearOffWristAwayService::class.java,
            WearOffWristAwayService.createStartIntent(context),
        ).create().startCommand(0, 1)
        val firstService = firstController.get()

        // Off-wrist reading -> debounce elapses -> AWAY sent and autoAwayActive persisted.
        firstService.monitor?.onSensorChanged(buildOffBodyEvent(offBodySensor, isOnBody = false))
        assertNotNull("Expected debounce task to be scheduled", scheduledDebounceTask)
        scheduledDebounceTask?.invoke()
        assertEquals(listOf(WearCommand.SetPresence(PresenceStatus.AWAY)), dispatched)
        assertTrue(WearPresenceStore.readOffWristAutoAwayActive(context))

        // Simulate OS service/process restart while watch is still off-wrist.
        val _ = firstController.destroy()
        assertTrue(
            "Service destroy during restart must preserve persisted autoAwayActive",
            WearPresenceStore.readOffWristAutoAwayActive(context),
        )
        WearPresenceStore.resetForTesting()
        WearPresenceStore.offWristCoordinatorReconciler = {}

        val restartedController = Robolectric.buildService(
            WearOffWristAwayService::class.java,
            null,
        ).create().startCommand(0, 2)
        val restartedService = restartedController.get()
        assertTrue(WearOffWristAwayService.isRunning)

        // Watch returns on-wrist -> ONLINE restored automatically without opening WearMainActivity.
        restartedService.monitor?.onSensorChanged(buildOffBodyEvent(offBodySensor, isOnBody = true))
        assertEquals(
            listOf(
                WearCommand.SetPresence(PresenceStatus.AWAY),
                WearCommand.SetPresence(PresenceStatus.ONLINE),
            ),
            dispatched,
        )
        assertFalse(WearPresenceStore.readOffWristAutoAwayActive(context))

        // Disconnecting phone session immediately stops the service and unregisters the sensor.
        val sensorManager = context.getSystemService(SensorManager::class.java)
        val monitorRef = restartedService.monitor
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE)
        assertFalse(WearOffWristAwayService.isRunning)
        assertFalse(shadowOf(sensorManager).hasListener(monitorRef, offBodySensor))
        assertTrue(shadowOf(restartedService).isStoppedBySelf)

        val _ = restartedController.destroy()
    }

    @Test
    fun `computeForegroundServiceType uses remoteMessaging on API 34 plus and zero on API 30 to 33`() {
        assertEquals(0, WearOffWristAwayService.computeForegroundServiceType(Build.VERSION_CODES.R))
        assertEquals(0, WearOffWristAwayService.computeForegroundServiceType(Build.VERSION_CODES.TIRAMISU))
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            WearOffWristAwayService.computeForegroundServiceType(Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
    }

    private fun installShadowOffBodySensor(): Sensor {
        val sensorManager = context.getSystemService(SensorManager::class.java)!!
        val sensor = SensorBuilder.newBuilder().setType(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT).build()
        shadowOf(sensorManager).addSensor(sensor)
        return sensor
    }

    private fun buildOffBodyEvent(sensor: Sensor, isOnBody: Boolean): SensorEvent = SensorEventBuilder.newBuilder(
        sensor,
        floatArrayOf(if (isOnBody) 1f else 0f),
    ).build()
}
