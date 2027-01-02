package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.data.IgnoredAlertRecord
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ignoredSimulatorAlerts
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IgnoredSimulatorAlertsHostTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private fun alertRecord(
        id: String,
        body: String,
        subtitle: String = "",
        senderIsObject: Boolean = false,
        modal: Boolean = false,
        requiresCaution: Boolean = false,
    ): NotificationRecord = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = if (senderIsObject) "Object Alert" else "Simulator Alert",
        subtitle = subtitle,
        body = body,
        timestampMs = 1_700_000_000_000L,
        senderIsObject = senderIsObject,
        modal = modal,
        requiresCaution = requiresCaution,
    )

    @Test
    fun hostIgnoresRestoresAndRefusesRestartAndCautionAlerts() {
        val host = createHost("ignored_alerts_host_test")
        val parcelAlert = alertRecord(
            id = "alert:1",
            subtitle = "Parcel Entry Notice",
            body = "You are entering a private parcel.",
        )
        val objectAlert = alertRecord(
            id = "alert:2",
            subtitle = "Script Inventory Notice",
            body = "Object gave you a notecard.",
            senderIsObject = true,
        )
        val restartAlert = alertRecord(
            id = "alert:3",
            body = "Region will restart in 5 minutes.",
        )
        val cautionAlert = alertRecord(
            id = "alert:4",
            body = "High risk debit prompt.",
            requiresCaution = true,
        )

        assertTrue(host.ignoreSimulatorAlert(parcelAlert, ignoredAtMs = 1_700_000_100_000L))
        assertTrue(host.ignoreSimulatorAlert(objectAlert, ignoredAtMs = 1_700_000_200_000L))
        assertFalse(host.ignoreSimulatorAlert(restartAlert, ignoredAtMs = 1_700_000_300_000L))
        assertFalse(host.ignoreSimulatorAlert(cautionAlert, ignoredAtMs = 1_700_000_400_000L))

        assertEquals(2, host.ignoredSimulatorAlerts.value.size)
        assertEquals(2, host.prefs.ignoredSimulatorAlerts.size)
        assertEquals("Script Inventory Notice", host.ignoredSimulatorAlerts.value[0].label)
        assertEquals("Parcel Entry Notice", host.ignoredSimulatorAlerts.value[1].label)

        host.restoreIgnoredSimulatorAlert(IgnoredAlertRecord.alertKeyFor(parcelAlert))
        assertEquals(1, host.ignoredSimulatorAlerts.value.size)
        assertEquals("Script Inventory Notice", host.ignoredSimulatorAlerts.value[0].label)

        host.restoreAllIgnoredSimulatorAlerts()
        assertTrue(host.ignoredSimulatorAlerts.value.isEmpty())
        assertTrue(host.prefs.ignoredSimulatorAlerts.isEmpty())
    }

    @Test
    fun presentationCoordinatorSuppressesIgnoredGeneralAlertsButAlwaysShowsRegionRestarts() = runTest {
        val playedSounds = mutableListOf<String>()
        val suppressedKeys = mutableSetOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { playedSounds += it.id },
            onMarkNotificationRead = {},
            isAlertSuppressed = { IgnoredAlertRecord.alertKeyFor(it) in suppressedKeys },
        )

        val generalToast = alertRecord(id = "a1", body = "Parcel entry notice", modal = false)
        val generalModal = alertRecord(id = "a2", body = "Teleport fee confirmation", modal = true)
        val restartModal = alertRecord(id = "a3", body = "Region will restart in 2 minutes.", modal = true)

        suppressedKeys += IgnoredAlertRecord.alertKeyFor(generalToast)
        suppressedKeys += IgnoredAlertRecord.alertKeyFor(generalModal)
        suppressedKeys += IgnoredAlertRecord.alertKeyFor(restartModal)

        coordinator.onLiveNotification(generalToast)
        coordinator.onLiveNotification(generalModal)
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertNull(coordinator.activeModalAlert.value)
        assertTrue(playedSounds.isEmpty())

        coordinator.onLiveNotification(restartModal)
        assertEquals("a3", coordinator.activeModalAlert.value?.id)
        assertEquals(listOf("a3"), playedSounds)
    }
}
