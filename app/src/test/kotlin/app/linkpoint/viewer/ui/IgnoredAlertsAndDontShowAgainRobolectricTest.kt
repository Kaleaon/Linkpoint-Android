package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.IgnoredAlertRecord
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IgnoredAlertsAndDontShowAgainRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String, clear: Boolean = true): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        if (clear) {
            val _ = sp.edit().clear().commit()
        }
        return ViewerHost(app, Prefs(sp))
    }

    private fun simulatorAlert(
        id: String,
        subtitle: String = "",
        body: String,
        senderIsObject: Boolean = false,
        requiresCaution: Boolean = false,
    ): NotificationRecord = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = if (senderIsObject) "Object Alert" else "Simulator Alert",
        subtitle = subtitle,
        body = body,
        timestampMs = 1_700_000_000_000L,
        status = NotificationStatus.UNREAD,
        senderIsObject = senderIsObject,
        requiresCaution = requiresCaution,
    )

    @Test
    fun queueBuilderFiltersSuppressedAlertsWhileExemptingRestartsAndCautionPermissions() {
        val parcelAlert = simulatorAlert(
            id = "alert:parcel",
            subtitle = "Parcel Entry Notice",
            body = "Parcel entry is restricted.",
        )
        val otherAlert = simulatorAlert(
            id = "alert:other",
            subtitle = "Teleport Fee Confirmation",
            body = "Teleport will cost L$0.",
        )
        val restartAlert = simulatorAlert(
            id = "alert:restart",
            body = "This region will restart in 5 minutes.",
        )
        val cautionPerm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "Vendor",
            objectOwner = "Owner",
            questions = ScriptPermissionPrompt.PERM_DEBIT,
        )

        val suppressedKeys = setOf(
            IgnoredAlertRecord.alertKeyFor(parcelAlert),
            IgnoredAlertRecord.alertKeyFor(restartAlert),
        )

        val queue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = listOf(cautionPerm),
            notifications = listOf(parcelAlert, otherAlert, restartAlert),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = emptyList(),
            doNotDisturb = false,
            suppressedAlertKeys = suppressedKeys,
        )

        assertEquals(3, queue.size)
        assertTrue(queue[0] is SystemDialogMoment.CautionScriptPermission)
        assertTrue(queue[1] is SystemDialogMoment.RegionRestartAlert)
        assertTrue(queue[2] is SystemDialogMoment.SimulatorAlert)
        assertEquals("alert:other", (queue[2] as SystemDialogMoment.SimulatorAlert).record.id)
    }

    @Test
    fun simulatorAlertSheetCheckboxAndDismissSuppressesAlertAcrossAppRestarts() {
        val prefsName = "sim_alert_dont_show_again_restart_test"
        val host = createHost(prefsName, clear = true)
        val firstOccurrence = simulatorAlert(
            id = "alert:1",
            subtitle = "Parcel Entry Notice",
            body = "Welcome to the sandbox parcel.",
        )
        var dismissedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                SimulatorAlertSheetContent(
                    record = firstOccurrence,
                    queueSize = 1,
                    onDismiss = { dismissedCount++ },
                    onDismissAndIgnore = { displayLabel ->
                        val _ = host.ignoreSimulatorAlert(firstOccurrence, displayLabel = displayLabel)
                        dismissedCount++
                    },
                )
            }
        }

        val checkbox = composeRule.onNodeWithTag("simulator_alert_dont_show_again")
        val dismissButton = composeRule.onNodeWithTag("simulator_alert_dismiss")

        val _ = checkbox.assertIsDisplayed().assertIsOff().assertHeightIsAtLeast(48.dp)
        val _ = dismissButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val _ = checkbox.performClick()
        val _ = checkbox.assertIsOn()
        val _ = dismissButton.performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissedCount)
        assertEquals(1, host.ignoredSimulatorAlerts.value.size)

        // Simulate app restart with a fresh ViewerHost reading the same SharedPreferences
        val restartedHost = createHost(prefsName, clear = false)
        assertEquals(1, restartedHost.ignoredSimulatorAlerts.value.size)
        assertEquals("Parcel Entry Notice", restartedHost.ignoredSimulatorAlerts.value.first().label)

        val secondOccurrence = simulatorAlert(
            id = "alert:2",
            subtitle = "Parcel Entry Notice",
            body = "Welcome to the sandbox parcel.",
        )
        val suppressedKeys = restartedHost.ignoredSimulatorAlerts.value.mapTo(HashSet()) { it.alertKey }
        val queue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = emptyList(),
            notifications = listOf(secondOccurrence),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = emptyList(),
            doNotDisturb = false,
            suppressedAlertKeys = suppressedKeys,
        )
        assertTrue("Matching alert should remain suppressed across app restarts", queue.isEmpty())
    }

    @Test
    fun simulatorAlertSheetHidesCheckboxForNonSuppressibleRestartAlert() {
        val restartAlert = simulatorAlert(
            id = "alert:restart",
            body = "Region will restart in 3 minutes.",
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                SimulatorAlertSheetContent(
                    record = restartAlert,
                    queueSize = 1,
                    onDismiss = {},
                    onDismissAndIgnore = {},
                )
            }
        }

        composeRule.onNodeWithTag("simulator_alert_dont_show_again").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("simulator_alert_dismiss").assertIsDisplayed()
    }

    @Test
    fun notificationsSettingsPanelShowsEmptyStateAndRestoresSingleAndAllIgnoredAlerts() {
        val host = createHost("ignored_alerts_settings_panel_test", clear = true)

        val parcelAlert = simulatorAlert(
            id = "alert:1",
            subtitle = "Parcel Entry Notice",
            body = "Parcel entry restricted.",
        )
        val objectAlert = simulatorAlert(
            id = "alert:2",
            subtitle = "Script Inventory Notice",
            body = "Object sent an item.",
            senderIsObject = true,
        )
        val feeAlert = simulatorAlert(
            id = "alert:3",
            subtitle = "Teleport Fee Confirmation",
            body = "Confirm teleport fee.",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                    )
                }
            }
        }

        // Empty state initially
        val _ = composeRule.onNodeWithTag("settings_ignored_alerts_heading").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_ignored_alerts_empty").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_ignored_alerts_safety_note").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_ignored_alerts_restore_all").assertDoesNotExist()

        // Suppress three alerts
        assertTrue(host.ignoreSimulatorAlert(feeAlert, ignoredAtMs = 1_700_000_100_000L))
        assertTrue(host.ignoreSimulatorAlert(objectAlert, ignoredAtMs = 1_700_000_200_000L))
        assertTrue(host.ignoreSimulatorAlert(parcelAlert, ignoredAtMs = 1_700_000_300_000L))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Parcel Entry Notice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Script Inventory Notice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Teleport Fee Confirmation").performScrollTo().assertIsDisplayed()

        // Verify 48dp minimum touch targets on per-row Restore and Restore All
        val firstRestoreBtn = composeRule.onNodeWithTag("settings_ignored_alert_restore_0")
        val _ = firstRestoreBtn.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        assertEquals(2, host.ignoredSimulatorAlerts.value.size)
        assertFalse(host.ignoredSimulatorAlerts.value.any { it.label == "Parcel Entry Notice" })

        // Tap Restore All
        val restoreAllBtn = composeRule.onNodeWithTag("settings_ignored_alerts_restore_all")
        val _ = restoreAllBtn.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        assertTrue(host.ignoredSimulatorAlerts.value.isEmpty())
        val _ = composeRule.onNodeWithTag("settings_ignored_alerts_empty").performScrollTo().assertIsDisplayed()

        // Verify matching alerts immediately surface again
        val queueAfterRestore = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = emptyList(),
            notifications = listOf(parcelAlert, objectAlert, feeAlert),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = emptyList(),
            doNotDisturb = false,
            suppressedAlertKeys = host.ignoredSimulatorAlerts.value.mapTo(HashSet()) { it.alertKey },
        )
        assertEquals(3, queueAfterRestore.size)
    }
}
