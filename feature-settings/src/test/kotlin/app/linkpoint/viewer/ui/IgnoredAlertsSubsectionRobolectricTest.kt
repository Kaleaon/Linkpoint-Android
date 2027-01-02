package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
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
import app.linkpoint.viewer.ViewerHost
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IgnoredAlertsSubsectionRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private fun simulatorAlert(
        id: String,
        subtitle: String,
        body: String,
        senderIsObject: Boolean = false,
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
    )

    @Test
    fun notificationsSettingsPanelShowsEmptyStateAndRestoresSingleAndAllIgnoredAlerts() {
        val host = createHost("feature_settings_ignored_alerts_panel_test")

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

        // Verify matching alerts immediately surface again in SystemDialogQueueBuilder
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
