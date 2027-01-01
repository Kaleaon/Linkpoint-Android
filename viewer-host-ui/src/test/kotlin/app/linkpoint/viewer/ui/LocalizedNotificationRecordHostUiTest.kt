package app.linkpoint.viewer.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationResolutionReason
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.PrivacyShieldPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalizedNotificationRecordHostUiTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun resolvesAllPayloadTypesAndFallbackLegacyRecordsCleanly() {
        val debitRecord = NotificationRecord(
            id = "host-debit-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.SCRIPT_PERMISSION,
            title = "L\$ Debit Permission Warning",
            subtitle = "Vendor Box (owned by Alice Resident)",
            body = "Fallback body",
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

        assertEquals(
            "L\$ Debit Permission Warning",
            LocalizedNotificationRecord.resolveTitle(app, debitRecord),
        )
        assertEquals(
            "Vendor Box · Owner: Alice Resident",
            LocalizedNotificationRecord.resolveSubtitle(app, debitRecord),
        )
        assertEquals(
            "Granting Debit L\$ lets this script take L\$ from your account. Deny unless you trust the owner.",
            LocalizedNotificationRecord.resolveBody(app, debitRecord),
        )
        assertEquals(
            "Denied",
            LocalizedNotificationRecord.resolveResolutionSummary(app, debitRecord),
        )

        val legacyRecord = NotificationRecord(
            id = "host-legacy-1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Legacy Alert",
            subtitle = "Legacy Sender",
            body = "Legacy verbatim prose",
            timestampMs = 1_700_000_001_000L,
            status = NotificationStatus.DISMISSED,
            resolutionSummary = "Dismissed",
            payload = null,
            resolutionReason = null,
        )
        assertEquals("Legacy Alert", LocalizedNotificationRecord.resolveTitle(app, legacyRecord))
        assertEquals("Legacy Sender", LocalizedNotificationRecord.resolveSubtitle(app, legacyRecord))
        assertEquals("Legacy verbatim prose", LocalizedNotificationRecord.resolveBody(app, legacyRecord))
        assertEquals("Dismissed", LocalizedNotificationRecord.resolveResolutionSummary(app, legacyRecord))
    }

    @Test
    fun rlvaRedactsResidentNamesAndLocationsAfterPayloadLocalization() {
        val lureRecord = NotificationRecord(
            id = "host-lure-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            offerSubtype = NotificationOfferSubtype.LURE,
            title = "Teleport Offer",
            subtitle = "From Dana Friend",
            body = "Come to secondlife://HiddenRegion/128/128/25",
            timestampMs = 1_700_000_002_000L,
            senderName = "Dana Friend",
            payload = NotificationPayload.LureOffer(
                fromName = "Dana Friend",
                message = "Come to secondlife://HiddenRegion/128/128/25",
            ),
        )

        val redactedSubtitle = resolveNotificationCardSubtitle(
            item = lureRecord,
            hideNames = true,
            anonymousResidentLabel = "Anonymous",
            context = app,
        )
        assertFalse(redactedSubtitle.contains("Dana Friend"))
        assertTrue(redactedSubtitle.contains("Anonymous"))

        val redactedBody = resolveNotificationCardBody(
            item = lureRecord,
            hideNames = true,
            hideLocation = true,
            anonymousResidentLabel = "Anonymous",
            context = app,
        )
        assertFalse(redactedBody.contains("HiddenRegion"))
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY, redactedBody)
    }
}
