package app.linkpoint.viewer

import android.app.AlarmManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class ExactAlarmPermissionResyncRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun runtimePermissionBroadcastSyncsViewerHostKeepaliveEvenWhenBootReceiverIsDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        // Ensure manifest EventReminderBootReceiver is disabled.
        val bootComponent = ComponentName(app, EventReminderBootReceiver::class.java)
        app.packageManager.setComponentEnabledSetting(
            bootComponent,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            app.packageManager.getComponentEnabledSetting(bootComponent),
        )

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val host = app.host
        try {
            // Arm an inexact keepalive alarm while permission is denied.
            host.backgroundKeepaliveScheduler.sync(
                state = ConnectionState.CONNECTED,
                agentPaused = true,
                online = true,
                inForeground = false,
            )
            assertTrue(host.backgroundKeepaliveExactAlarmState.value.isArmed)
            assertFalse(host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms)
            assertFalse(host.backgroundKeepaliveExactAlarmState.value.armedWithExactAlarm)
            assertTrue(host.backgroundKeepaliveExactAlarmState.value.isDegradedToInexact)

            // Flip exact-alarm permission to granted and deliver runtime system broadcast.
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            app.sendBroadcast(Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
            ShadowLooper.idleMainLooper()

            assertTrue(
                "ViewerHost dynamic receiver must sync exact-alarm permission state even when EventReminderBootReceiver is disabled",
                host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms,
            )

            // Flip permission back to denied and deliver broadcast -> live state updates immediately.
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            app.sendBroadcast(Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
            ShadowLooper.idleMainLooper()

            assertFalse(host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms)
        } finally {
            host.cancelBackgroundKeepalive()
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @Test
    fun viewerServiceObservesPermissionBroadcastAndForwardsToHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val host = app.host
        host.syncBackgroundKeepalive()
        assertFalse(host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms)

        val serviceController = Robolectric.buildService(ViewerService::class.java).create()
        try {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            app.sendBroadcast(Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
            ShadowLooper.idleMainLooper()

            assertTrue(host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms)
        } finally {
            serviceController.destroy()
            host.cancelBackgroundKeepalive()
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @Test
    fun eventReminderBootReceiverForwardsToRunningHostWithoutLazilyCreatingHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        // When host is not instantiated, handleBootWork must NOT lazily instantiate ViewerHost.
        assertNull(app.hostOrNull)
        runBlocking { EventReminderBootReceiver.handleBootWork(app) }
        assertNull("EventReminderBootReceiver must not instantiate ViewerHost when hostOrNull is null", app.hostOrNull)

        // When host is already running, handleBootWork forwards syncBackgroundKeepalive().
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val host = app.host
        try {
            host.syncBackgroundKeepalive()
            assertFalse(host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms)

            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            runBlocking { EventReminderBootReceiver.handleBootWork(app) }

            assertTrue(
                "EventReminderBootReceiver must forward exact-alarm sync to already-running ViewerHost",
                host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms,
            )
        } finally {
            host.cancelBackgroundKeepalive()
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }
}
