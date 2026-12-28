package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ConferencePrivacyRedactionTest {

    @Test
    fun wearCompanionSnapshotMapperRedactsConferenceSessionNameWhenNamesHidden() {
        val offer = PendingOffer.ConferenceInvitation(
            id = UUID(1L, 42L),
            fromId = UUID(2L, 99L),
            fromName = "Alice Secret",
            sessionId = UUID(3L, 7L),
            sessionName = "Alice Secret's Conference",
            text = "Join us!",
        )

        val unrestricted = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = ConnectionState.CONNECTED,
            offers = listOf(offer),
            privacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        )
        assertEquals(1, unrestricted.offers.size)
        assertEquals("Alice Secret's Conference", unrestricted.offers[0].fromName)
        assertEquals("Alice Secret", unrestricted.offers[0].detailLabel)

        val restricted = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = ConnectionState.CONNECTED,
            offers = listOf(offer),
            privacyPolicy = WearCompanionPrivacyPolicy(hideNames = true),
            redactedResidentLabel = "Resident",
            redactedConferenceLabel = "Conference",
        )
        assertEquals(1, restricted.offers.size)
        assertEquals("Conference", restricted.offers[0].fromName)
        assertEquals("Resident", restricted.offers[0].detailLabel)
        assertFalse(restricted.offers[0].fromName.contains("Alice"))
    }

    @Test
    fun backgroundNotificationOfferLineRedactsConferenceSessionNameWhenNamesHidden() {
        val offer = PendingOffer.ConferenceInvitation(
            id = UUID(1L, 43L),
            fromId = UUID(2L, 100L),
            fromName = "Bob Private",
            sessionId = UUID(3L, 8L),
            sessionName = "Bob Private's Conference",
            text = "Come chat",
        )

        val visibleLine = formatBackgroundOfferLine(offer = offer, canShowNames = true)
        assertTrue(visibleLine.contains("Bob Private's Conference"))
        assertTrue(visibleLine.contains("Bob Private"))

        val redactedLine = formatBackgroundOfferLine(offer = offer, canShowNames = false)
        assertFalse("Redacted line must not leak conference title: $redactedLine", redactedLine.contains("Bob"))
        assertTrue("Redacted line should use conference fallback: $redactedLine", redactedLine.contains("Conference"))
        assertTrue("Redacted line should use resident fallback: $redactedLine", redactedLine.contains("Resident"))
    }
}
