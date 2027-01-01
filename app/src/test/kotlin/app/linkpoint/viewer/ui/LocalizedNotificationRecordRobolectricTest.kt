package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationResolutionReason
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class LocalizedNotificationRecordRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun localizedContext(languageTag: String): Context {
        val config = Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(languageTag))
        }
        return app.createConfigurationContext(config)
    }

    @Test
    fun resolvesTypedPayloadsAndResolutionReasonsAcrossLocalesAndPreservesVerbatimProse() {
        val enCtx = localizedContext("en-US")
        val deCtx = localizedContext("de-DE")
        val jaCtx = localizedContext("ja-JP")
        val arCtx = localizedContext("ar")

        val debitRecord = NotificationRecord(
            id = "debit-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.SCRIPT_PERMISSION,
            title = "L\$ Debit Permission Warning",
            subtitle = "Vendor Box (owned by Alice Resident)",
            body = "Requests: Take Linden Dollars (L\$) from you. WARNING: This script can withdraw L\$ from your account.",
            timestampMs = 1_700_000_000_000L,
            status = NotificationStatus.RESOLVED,
            resolutionSummary = "Denied",
            payload = NotificationPayload.ScriptPermission(
                objectName = "Vendor Box",
                ownerName = "Alice Resident",
                questions = ScriptPermissionPrompt.PERM_DEBIT,
                isDebitRequest = true,
                requiresCaution = true,
            ),
            resolutionReason = NotificationResolutionReason.Denied,
        )

        val enTitle = LocalizedNotificationRecord.resolveTitle(enCtx, debitRecord)
        val deTitle = LocalizedNotificationRecord.resolveTitle(deCtx, debitRecord)
        val jaTitle = LocalizedNotificationRecord.resolveTitle(jaCtx, debitRecord)
        val arTitle = LocalizedNotificationRecord.resolveTitle(arCtx, debitRecord)

        assertEquals(enCtx.getString(R.string.notif_payload_title_script_perm_debit), enTitle)
        assertEquals(deCtx.getString(R.string.notif_payload_title_script_perm_debit), deTitle)
        assertEquals(jaCtx.getString(R.string.notif_payload_title_script_perm_debit), jaTitle)
        assertEquals(arCtx.getString(R.string.notif_payload_title_script_perm_debit), arTitle)
        assertNotEquals(enTitle, deTitle)
        assertNotEquals(enTitle, jaTitle)
        assertNotEquals(enTitle, arTitle)
        // Arabic L$ warning must contain BiDi isolation characters around L$
        assertTrue(arTitle.contains("\u2066") && arTitle.contains("\u2069"))

        val deSubtitle = LocalizedNotificationRecord.resolveSubtitle(deCtx, debitRecord)
        assertTrue(deSubtitle.contains("Vendor Box"))
        assertTrue(deSubtitle.contains("Alice Resident"))
        assertFalse(deSubtitle.contains("Owner:"))

        val deBody = LocalizedNotificationRecord.resolveBody(deCtx, debitRecord)
        assertFalse(deBody.contains("Granting Debit"))
        assertEquals(
            deCtx.getString(R.string.notif_payload_body_script_perm_debit),
            deBody,
        )

        assertEquals(
            deCtx.getString(R.string.notif_resolution_denied),
            LocalizedNotificationRecord.resolveResolutionSummary(deCtx, debitRecord),
        )
        assertEquals(
            jaCtx.getString(R.string.notif_resolution_denied),
            LocalizedNotificationRecord.resolveResolutionSummary(jaCtx, debitRecord),
        )

        // Verbatim server-authored prose is preserved while chrome title localizes
        val alertRecord = NotificationRecord(
            id = "alert-1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "System",
            body = "Server prose must remain untouched.",
            timestampMs = 1_700_000_001_000L,
            payload = NotificationPayload.SimulatorAlert(
                senderIsObject = false,
                senderName = "System",
                message = "Server prose must remain untouched.",
            ),
        )
        assertEquals(
            jaCtx.getString(R.string.notif_payload_title_simulator_alert),
            LocalizedNotificationRecord.resolveTitle(jaCtx, alertRecord),
        )
        assertEquals(
            "Server prose must remain untouched.",
            LocalizedNotificationRecord.resolveBody(jaCtx, alertRecord),
        )
    }

    @Test
    fun legacyRecordWithoutPayloadFallsBackToStoredEnglishFields() {
        val deCtx = localizedContext("de-DE")
        val legacyRecord = NotificationRecord(
            id = "legacy-1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Legacy Title",
            subtitle = "Legacy Subtitle",
            body = "Legacy Body",
            timestampMs = 1_700_000_002_000L,
            status = NotificationStatus.DISMISSED,
            resolutionSummary = "Dismissed",
            payload = null,
            resolutionReason = null,
        )

        assertEquals("Legacy Title", LocalizedNotificationRecord.resolveTitle(deCtx, legacyRecord))
        assertEquals("Legacy Subtitle", LocalizedNotificationRecord.resolveSubtitle(deCtx, legacyRecord))
        assertEquals("Legacy Body", LocalizedNotificationRecord.resolveBody(deCtx, legacyRecord))
        assertEquals("Dismissed", LocalizedNotificationRecord.resolveResolutionSummary(deCtx, legacyRecord))
    }

    @Test
    fun rlvaAndPrivacyShieldRedactLocalizedSubtitlesAndBodiesAcrossLocales() {
        val deCtx = localizedContext("de-DE")
        val jaCtx = localizedContext("ja-JP")

        val lureRecord = NotificationRecord(
            id = "lure-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            offerSubtype = NotificationOfferSubtype.LURE,
            title = "Teleport Offer",
            subtitle = "From Dana Friend",
            body = "Meet me at secondlife://SecretSim/128/128/25",
            timestampMs = 1_700_000_003_000L,
            senderName = "Dana Friend",
            payload = NotificationPayload.LureOffer(
                fromName = "Dana Friend",
                message = "Meet me at secondlife://SecretSim/128/128/25",
            ),
        )

        val redactedDeSubtitle = resolveNotificationCardSubtitle(
            item = lureRecord,
            hideNames = true,
            anonymousResidentLabel = "Anonym",
            context = deCtx,
        )
        assertFalse(redactedDeSubtitle.contains("Dana Friend"))
        assertTrue(redactedDeSubtitle.contains("Anonym"))

        val redactedDeBody = resolveNotificationCardBody(
            item = lureRecord,
            hideNames = true,
            hideLocation = true,
            anonymousResidentLabel = "Anonym",
            context = deCtx,
        )
        assertFalse(redactedDeBody.contains("SecretSim"))
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY, redactedDeBody)

        val voiceRecord = NotificationRecord(
            id = "voice-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.MISSED_VOICE_CALL,
            title = "Alice Resident",
            subtitle = "Missed voice call",
            timestampMs = 1_700_000_004_000L,
            senderName = "Alice Resident",
            payload = NotificationPayload.MissedVoiceCall(
                isGroupCall = false,
                sessionName = "Alice Resident",
                callerName = "Alice Resident",
            ),
        )
        val redactedJaTitle = LocalizedNotificationRecord.resolveTitle(
            context = jaCtx,
            record = voiceRecord,
            hideNames = true,
            anonymousResidentLabel = "匿名",
        )
        assertEquals("匿名", redactedJaTitle)
    }

    @Test
    fun composeSheetsRelocalizeDynamicallyWhenLocaleChangesWithoutClearingRecords() {
        val enCtx = localizedContext("en-US")
        val deCtx = localizedContext("de-DE")
        val jaCtx = localizedContext("ja-JP")

        var activeContext by mutableStateOf(enCtx)

        val alertRecord = NotificationRecord(
            id = "sheet-alert-1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Object Alert",
            subtitle = "Greeter Bot",
            body = "Welcome to the plaza!",
            timestampMs = 1_700_000_005_000L,
            payload = NotificationPayload.SimulatorAlert(
                senderIsObject = true,
                senderName = "Greeter Bot",
                message = "Welcome to the plaza!",
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    SimulatorAlertSheetContent(
                        record = alertRecord,
                        queueSize = 1,
                        onDismiss = {},
                    )
                }
            }
        }

        val _ = composeRule
            .onNodeWithText(enCtx.getString(R.string.notif_payload_title_object_alert))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Welcome to the plaza!").assertIsDisplayed()

        composeRule.runOnUiThread {
            activeContext = deCtx
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithText(deCtx.getString(R.string.notif_payload_title_object_alert))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Welcome to the plaza!").assertIsDisplayed()

        composeRule.runOnUiThread {
            activeContext = jaCtx
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithText(jaCtx.getString(R.string.notif_payload_title_object_alert))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Welcome to the plaza!").assertIsDisplayed()
    }

    @Test
    fun regionRestartSheetRelocalizesCountdownBodyWhenLocaleChanges() {
        val enCtx = localizedContext("en-US")
        val deCtx = localizedContext("de-DE")
        var activeContext by mutableStateOf(enCtx)

        val restartRecord = NotificationRecord(
            id = "restart-1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "System",
            body = "Sandhaven will restart in 2m 00s.",
            timestampMs = 1_700_000_006_000L,
            payload = NotificationPayload.RegionRestart(
                regionName = "Sandhaven",
                countdownText = "2m 00s",
                senderName = "System",
            ),
        )
        val restartState = RegionRestartState(
            regionName = "Sandhaven",
            restartAtMs = 1_700_000_120_000L,
            rawMessage = "Sandhaven will restart in 2m 00s.",
            notificationId = "restart-1",
            updatedAtMs = 1_700_000_006_000L,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    RegionRestartEvacuationSheet(
                        record = restartRecord,
                        restartState = restartState,
                        landmarks = emptyList(),
                        onTeleportToLandmark = {},
                        onTeleportHome = {},
                        onStay = {},
                        onDismiss = {},
                        nowMsProvider = { 1_700_000_000_000L },
                    )
                }
            }
        }

        val _ = composeRule
            .onNodeWithText(enCtx.getString(R.string.notif_payload_body_region_restart_named_countdown, "Sandhaven", "2m 00s"))
            .assertIsDisplayed()

        composeRule.runOnUiThread {
            activeContext = deCtx
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithText(deCtx.getString(R.string.notif_payload_body_region_restart_named_countdown, "Sandhaven", "2m 00s"))
            .assertIsDisplayed()
    }
}
