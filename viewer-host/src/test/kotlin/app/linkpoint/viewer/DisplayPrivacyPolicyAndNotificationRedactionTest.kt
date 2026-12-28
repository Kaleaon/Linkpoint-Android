package app.linkpoint.viewer

import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.ui.NearbyChatNamePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class DisplayPrivacyPolicyAndNotificationRedactionTest {

    @Test
    fun nearbyChatNamePolicyDisplayResidentNameAndAgentResolverHonorSelfExemption() {
        val selfId = UUID(1L, 1L)
        val otherId = UUID(2L, 2L)

        // When canShowNames is false, other residents are anonymized but self is preserved.
        assertEquals(
            "Self Avatar",
            NearbyChatNamePolicy.displayResidentName(
                rawName = "Self Avatar",
                residentId = selfId,
                selfId = selfId,
                canShowNames = false,
                localizedFallback = "Resident",
            ),
        )
        assertEquals(
            "Resident",
            NearbyChatNamePolicy.displayResidentName(
                rawName = "Alice Secret",
                residentId = otherId,
                selfId = selfId,
                canShowNames = false,
                localizedFallback = "Resident",
            ),
        )
        assertEquals(
            "Alice Secret",
            NearbyChatNamePolicy.displayResidentName(
                rawName = "Alice Secret",
                residentId = otherId,
                selfId = selfId,
                canShowNames = true,
                localizedFallback = "Resident",
            ),
        )

        // agentNameResolver suppresses non-self lookups when canShowNames is false, preserves self.
        val rawLookup: (UUID) -> String? = { id ->
            when (id) {
                selfId -> "Self Avatar"
                otherId -> "Alice Secret"
                else -> null
            }
        }
        val restrictedResolver = NearbyChatNamePolicy.agentNameResolver(
            canShowNames = false,
            selfId = selfId,
            resolver = rawLookup,
        )
        assertEquals("Self Avatar", restrictedResolver(selfId))
        assertNull(restrictedResolver(otherId))

        val unrestrictedResolver = NearbyChatNamePolicy.agentNameResolver(
            canShowNames = true,
            selfId = selfId,
            resolver = rawLookup,
        )
        assertEquals("Self Avatar", unrestrictedResolver(selfId))
        assertEquals("Alice Secret", unrestrictedResolver(otherId))
    }

    @Test
    fun formatBackgroundOfferLineRedactsLureAndTeleportRequestBodiesUnderHideLocation() {
        val lure = PendingOffer.Lure(
            id = UUID(10L, 1L),
            fromName = "Alice Secret",
            text = "Meet me at Emerald Cove (128, 64, 22)",
            fromAgentId = UUID(10L, 2L),
        )
        val visibleLure = formatBackgroundOfferLine(
            offer = lure,
            canShowNames = true,
            canShowLocation = true,
        )
        assertTrue(visibleLure.contains("Alice Secret"))
        assertTrue(visibleLure.contains("Emerald Cove"))

        val locationHiddenLure = formatBackgroundOfferLine(
            offer = lure,
            canShowNames = true,
            canShowLocation = false,
        )
        assertTrue(locationHiddenLure.contains("Alice Secret"))
        assertFalse("Must not leak region in lure body: $locationHiddenLure", locationHiddenLure.contains("Emerald Cove"))
        assertTrue(locationHiddenLure.contains(PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY))

        val bothHiddenLure = formatBackgroundOfferLine(
            offer = lure,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse(bothHiddenLure.contains("Alice"))
        assertFalse(bothHiddenLure.contains("Emerald Cove"))

        val tpRequest = PendingOffer.TeleportRequest(
            id = UUID(11L, 1L),
            fromName = "Bob Secret",
            text = "Bring me to Hidden Sanctuary",
            fromId = UUID(11L, 2L),
        )
        val locationHiddenTp = formatBackgroundOfferLine(
            offer = tpRequest,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse(locationHiddenTp.contains("Bob"))
        assertFalse(locationHiddenTp.contains("Hidden Sanctuary"))
        assertTrue(locationHiddenTp.contains(PrivacyShieldPolicy.DEFAULT_REDACTED_TELEPORT_REQUEST_BODY))
    }

    @Test
    fun formatBackgroundOfferLinePreservesTaskInventoryObjectSenderWhenNamesHidden() {
        val taskOffer = PendingOffer.InventoryOffer(
            id = UUID(20L, 1L),
            fromName = "Freebie Dispenser",
            text = "Starter Hat",
            fromId = UUID(20L, 2L),
            assetType = 0,
            isTaskOffer = true,
        )
        val residentOffer = PendingOffer.InventoryOffer(
            id = UUID(21L, 1L),
            fromName = "Carol Resident",
            text = "Gift Box",
            fromId = UUID(21L, 2L),
            assetType = 0,
            isTaskOffer = false,
        )

        val taskLine = formatBackgroundOfferLine(offer = taskOffer, canShowNames = false, canShowLocation = false)
        assertTrue("Scripted object sender must be preserved: $taskLine", taskLine.contains("Freebie Dispenser"))

        val residentLine = formatBackgroundOfferLine(offer = residentOffer, canShowNames = false, canShowLocation = false)
        assertFalse("Resident sender must be anonymized: $residentLine", residentLine.contains("Carol"))
        assertTrue(residentLine.contains("Resident"))
    }

    @Test
    fun formatNotificationRecordLineRedactsNamesAndLocationBasedOnPolicy() {
        val missedVoice = NotificationRecord(
            id = "voice-1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.MISSED_VOICE_CALL,
            title = "Bob Caller",
            subtitle = "Missed voice call",
            body = "Missed voice call from Bob Caller",
            timestampMs = 2_000L,
            senderName = "Bob Caller",
        )
        val redactedVoice = BackgroundNotificationManager.formatNotificationRecordLine(
            record = missedVoice,
            canShowNames = false,
            canShowLocation = true,
        )
        assertFalse("Must not leak caller name: $redactedVoice", redactedVoice.contains("Bob"))
        assertTrue(redactedVoice.contains("Resident"))

        val lureRecord = NotificationRecord(
            id = "lure-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Teleport offer",
            subtitle = "Carol Secret",
            body = "Come to Secret Cove",
            timestampMs = 3_000L,
            senderName = "Carol Secret",
            offerSubtype = NotificationOfferSubtype.LURE,
        )
        val redactedLure = BackgroundNotificationManager.formatNotificationRecordLine(
            record = lureRecord,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse(redactedLure.contains("Carol"))
        assertFalse(redactedLure.contains("Secret Cove"))
        assertTrue(redactedLure.contains(PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY))

        // Lifting restrictions restores raw strings without mutating NotificationRecord.
        val restoredLure = BackgroundNotificationManager.formatNotificationRecordLine(
            record = lureRecord,
            canShowNames = true,
            canShowLocation = true,
        )
        assertTrue(restoredLure.contains("Come to Secret Cove"))
    }
}
