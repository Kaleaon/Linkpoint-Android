package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BackgroundNotificationPrivacyRedactionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val senderId = UUID(10, 20)
    private val sessionId = UUID(30, 40)

    @Test
    fun formatBackgroundOfferLineRedactsLureAndTeleportRequestUnderShowLocAndShowNames() {
        val lure = PendingOffer.Lure(
            id = sessionId,
            fromName = "Alice Resident",
            text = "Come to Secret Sim (128, 64, 25)",
            fromAgentId = senderId,
        )
        val redactedLure = formatBackgroundOfferLine(
            offer = lure,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse("Should hide sender name: $redactedLure", redactedLure.contains("Alice"))
        assertFalse("Should hide destination body: $redactedLure", redactedLure.contains("Secret Sim"))
        assertTrue("Should use lure fallback: $redactedLure", redactedLure.contains("Offered a teleport"))

        val visibleLure = formatBackgroundOfferLine(
            offer = lure,
            canShowNames = true,
            canShowLocation = true,
        )
        assertTrue(visibleLure.contains("Alice Resident"))
        assertTrue(visibleLure.contains("Secret Sim"))

        val tpRequest = PendingOffer.TeleportRequest(
            id = UUID(50, 60),
            fromName = "Bob Resident",
            text = "Teleport me to Secret Parcel",
            fromId = senderId,
        )
        val redactedTp = formatBackgroundOfferLine(
            offer = tpRequest,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse("Should hide requester name: $redactedTp", redactedTp.contains("Bob"))
        assertFalse("Should hide parcel text: $redactedTp", redactedTp.contains("Secret Parcel"))
        assertTrue("Should use teleport request fallback: $redactedTp", redactedTp.contains("Requested a teleport"))
    }

    @Test
    fun formatBackgroundOfferLinePreservesTaskInventoryObjectSenderWhileRedactingResident() {
        val objectOffer = PendingOffer.InventoryOffer(
            id = UUID(70, 80),
            fromName = "Vendor Box",
            text = "Starter Kit",
            fromId = senderId,
            assetType = 0,
            isTaskOffer = true,
        )
        val objectLine = formatBackgroundOfferLine(
            offer = objectOffer,
            canShowNames = false,
            canShowLocation = false,
        )
        assertTrue("Scripted object sender should remain visible: $objectLine", objectLine.contains("Vendor Box"))

        val residentOffer = objectOffer.copy(
            id = UUID(90, 100),
            fromName = "Carol Resident",
            isTaskOffer = false,
        )
        val residentLine = formatBackgroundOfferLine(
            offer = residentOffer,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse("Resident sender should be redacted: $residentLine", residentLine.contains("Carol"))
    }

    @Test
    fun formatNotificationRecordLineRedactsNamesAndLocations() {
        val record = NotificationRecord(
            id = "notif-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            offerSubtype = NotificationOfferSubtype.LURE,
            title = "Teleport offer from Alice Resident",
            subtitle = "Alice Resident",
            body = "Meet me at secondlife://Secret%20Sim/128/128/25",
            senderName = "Alice Resident",
            timestampMs = 5_000L,
        )
        val redacted = BackgroundNotificationManager.formatNotificationRecordLine(
            record = record,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse("Should redact sender name: $redacted", redacted.contains("Alice"))
        assertFalse("Should redact destination SLURL: $redacted", redacted.contains("Secret"))

        val restored = BackgroundNotificationManager.formatNotificationRecordLine(
            record = record,
            canShowNames = true,
            canShowLocation = true,
        )
        assertTrue("Should restore sender name: $restored", restored.contains("Alice Resident"))
        assertTrue("Should restore destination SLURL: $restored", restored.contains("Secret%20Sim"))
    }
}
