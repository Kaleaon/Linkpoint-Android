package app.linkpoint.viewer

import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyShieldPolicyRedactionTest {

    @Test
    fun stateEffectiveHoverTextAndSpatialPinsHonorShieldAndRlvaFlags() {
        val activeShield = PrivacyShieldState(manualEnabled = true)
        assertFalse(activeShield.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = true))
        assertFalse(activeShield.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = true))
        assertFalse(activeShield.effectiveShowSpatialPins(rlvaAllowsLocation = true))

        val inactiveShield = PrivacyShieldState(manualEnabled = false)
        assertFalse(inactiveShield.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = false))
        assertTrue(inactiveShield.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = true))
        assertFalse(inactiveShield.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = false))
        assertTrue(inactiveShield.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = true))
        assertFalse(inactiveShield.effectiveShowHoverTextWorld(savedShowHoverText = false, rlvaAllowsWorldHoverText = true))
        assertFalse(inactiveShield.effectiveShowSpatialPins(rlvaAllowsLocation = false))
        assertTrue(inactiveShield.effectiveShowSpatialPins(rlvaAllowsLocation = true))
    }

    @Test
    fun redactConferenceTitleMasksNameDerivedTitlesWhenHidden() {
        assertEquals(
            "Conference",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "Alice Resident's Conference",
                hideNames = true,
            ),
        )
        assertEquals(
            "Private Group",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "Alice Resident's Conference",
                hideNames = true,
                fallback = "Private Group",
            ),
        )
        assertEquals(
            "Alice Resident's Conference",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "Alice Resident's Conference",
                hideNames = false,
            ),
        )
        assertEquals(
            "Conference",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "   ",
                hideNames = false,
            ),
        )
    }

    @Test
    fun redactSpatialSummaryClearsWhenLocationHidden() {
        assertEquals(
            "(128, 128, 30)",
            PrivacyShieldPolicy.redactSpatialSummary("(128, 128, 30)", hideLocation = false),
        )
        assertNull(PrivacyShieldPolicy.redactSpatialSummary("(128, 128, 30)", hideLocation = true))
        assertNull(PrivacyShieldPolicy.redactSpatialSummary("   ", hideLocation = false))
    }

    @Test
    fun systemChatRedactionMasksResidentDerivedLinesAndPreservesGenericNotices() {
        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Alice Resident offered you an item: Cozy Scarf"))
        assertEquals(
            "Resident offered you an item: Cozy Scarf",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Alice Resident offered you an item: Cozy Scarf",
                hideNames = true,
            ),
        )

        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Bob Resident invited you to conference Bob's Party"))
        assertEquals(
            "Resident invited you to conference Conference",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Bob Resident invited you to conference Bob's Party",
                hideNames = true,
            ),
        )

        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Conference \"Alice Resident's Conference\" closed (no longer active)."))
        assertEquals(
            "Conference \"Conference\" closed (no longer active).",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Conference \"Alice Resident's Conference\" closed (no longer active).",
                hideNames = true,
            ),
        )

        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Auto-accepted teleport offer from Carol Resident (RLVa)"))
        assertEquals(
            "Auto-accepted teleport offer from Resident (RLVa)",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Auto-accepted teleport offer from Carol Resident (RLVa)",
                hideNames = true,
            ),
        )

        // When hideNames is false, original text is preserved.
        assertEquals(
            "Alice Resident offered you an item: Cozy Scarf",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Alice Resident offered you an item: Cozy Scarf",
                hideNames = false,
            ),
        )

        // Generic system notices must remain readable even when hideNames is true.
        val genericNotices = listOf(
            "Region restart in 5 minutes.",
            "Connected to simulator.",
            "Draw distance set to 128 m.",
        )
        for (notice in genericNotices) {
            assertFalse("Expected generic notice: $notice", PrivacyShieldPolicy.isResidentDerivedSystemChat(notice))
            assertEquals(
                notice,
                PrivacyShieldPolicy.redactSystemChatText(
                    rawText = notice,
                    hideNames = true,
                ),
            )
        }
    }

    @Test
    fun redactLocationLabelAndLureBodyHonorHideLocationFlag() {
        assertEquals(
            "Location hidden",
            PrivacyShieldPolicy.redactLocationLabel("Secret Sim", hideLocation = true),
        )
        assertEquals(
            "Hidden location",
            PrivacyShieldPolicy.redactLocationLabel(
                rawLocation = "Secret Sim",
                hideLocation = true,
                hiddenFallback = "Hidden location",
            ),
        )
        assertEquals(
            "Secret Sim",
            PrivacyShieldPolicy.redactLocationLabel("Secret Sim", hideLocation = false),
        )
        assertEquals(
            "—",
            PrivacyShieldPolicy.redactLocationLabel("   ", hideLocation = false, emptyFallback = "—"),
        )

        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY,
            PrivacyShieldPolicy.redactLureBody(
                rawBody = "Join me at Secret Island (128, 64, 22)",
                hideLocation = true,
            ),
        )
        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
            PrivacyShieldPolicy.redactLureBody(
                rawBody = "Please bring me to Secret Island",
                hideLocation = true,
                hiddenFallback = PrivacyShieldPolicy.DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
            ),
        )
        assertEquals(
            "Join me at Secret Island (128, 64, 22)",
            PrivacyShieldPolicy.redactLureBody(
                rawBody = "Join me at Secret Island (128, 64, 22)",
                hideLocation = false,
            ),
        )
    }

    @Test
    fun notificationCardHelpersRedactResidentNamesAndLocationsWhilePreservingExemptions() {
        val lureOffer = NotificationRecord(
            id = "n-lure",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Teleport offer",
            subtitle = "Alice Secret",
            body = "Come visit Emerald Cove (128, 128, 30)",
            timestampMs = 1_000L,
            senderName = "Alice Secret",
            offerSubtype = NotificationOfferSubtype.LURE,
        )
        val taskOffer = NotificationRecord(
            id = "n-task",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Inventory offer",
            subtitle = "Vendor Kiosk",
            body = "Starter Box",
            timestampMs = 2_000L,
            senderName = "Vendor Kiosk",
            senderIsObject = true,
            offerSubtype = NotificationOfferSubtype.INVENTORY,
        )
        val groupInvite = NotificationRecord(
            id = "n-group",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Group invitation",
            subtitle = "Builders Guild",
            body = "Join our guild",
            timestampMs = 3_000L,
            offerSubtype = NotificationOfferSubtype.GROUP_INVITATION,
        )
        val groupNotice = NotificationRecord(
            id = "n-notice",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.GROUP_NOTICE,
            title = "Weekly Meeting",
            subtitle = "Builders Guild · From Bob Private",
            body = "Meet at Main Stage",
            timestampMs = 4_000L,
            senderName = "Bob Private",
        )
        val missedVoice = NotificationRecord(
            id = "n-voice",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.MISSED_VOICE_CALL,
            title = "Carol Caller",
            subtitle = "Missed voice call",
            body = "Missed voice call from Carol Caller",
            timestampMs = 5_000L,
            senderName = "Carol Caller",
        )
        val missedGroupVoice = NotificationRecord(
            id = "n-group-voice",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.MISSED_VOICE_CALL,
            title = "Builders Guild",
            subtitle = "Group voice call · Carol Caller",
            body = "Missed group voice call from Carol Caller",
            timestampMs = 6_000L,
            senderName = "Carol Caller",
            voiceIsGroupCall = true,
        )
        val friendPresence = NotificationRecord(
            id = "n-friend",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.FRIEND_PRESENCE,
            title = "Dave Friend",
            subtitle = "Dave Friend",
            body = "Dave Friend is now online",
            timestampMs = 7_000L,
            senderName = "Dave Friend",
        )
        val tpRequest = NotificationRecord(
            id = "n-tp-req",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Teleport request",
            subtitle = "Eve Requester",
            body = "Teleport me to Emerald Cove",
            timestampMs = 8_000L,
            senderName = "Eve Requester",
            offerSubtype = NotificationOfferSubtype.TELEPORT_REQUEST,
        )

        // Resident offers anonymized; scripted objects and group invites preserved.
        assertEquals("Resident", PrivacyShieldPolicy.redactNotificationSubtitle(lureOffer, hideNames = true))
        assertEquals("Vendor Kiosk", PrivacyShieldPolicy.redactNotificationSubtitle(taskOffer, hideNames = true))
        assertEquals("Builders Guild", PrivacyShieldPolicy.redactNotificationSubtitle(groupInvite, hideNames = true))

        // Group notice subtitle redacts only the resident sender, keeping group name.
        assertEquals(
            "Builders Guild · From Resident",
            PrivacyShieldPolicy.redactNotificationSubtitle(groupNotice, hideNames = true),
        )

        // Missed voice calls: 1:1 caller anonymized, group voice keeps group title but redacts caller.
        assertEquals("Resident", PrivacyShieldPolicy.redactNotificationTitle(missedVoice, hideNames = true))
        assertEquals("Builders Guild", PrivacyShieldPolicy.redactNotificationTitle(missedGroupVoice, hideNames = true))
        assertEquals(
            "Group voice call · Resident",
            PrivacyShieldPolicy.redactNotificationSubtitle(missedGroupVoice, hideNames = true),
        )

        // Friend presence redacts resident name across title, subtitle, and body.
        assertEquals("Resident", PrivacyShieldPolicy.redactNotificationTitle(friendPresence, hideNames = true))
        assertEquals("Resident", PrivacyShieldPolicy.redactNotificationSubtitle(friendPresence, hideNames = true))
        assertEquals(
            "Resident is now online",
            PrivacyShieldPolicy.redactNotificationBody(friendPresence, hideNames = true, hideLocation = false),
        )

        // Lure & teleport request bodies redacted under hideLocation.
        val redactedLure = PrivacyShieldPolicy.redactNotificationBody(
            item = lureOffer,
            hideNames = false,
            hideLocation = true,
        )
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY, redactedLure)
        assertFalse(redactedLure.contains("Emerald Cove"))

        val redactedTpReq = PrivacyShieldPolicy.redactNotificationBody(
            item = tpRequest,
            hideNames = false,
            hideLocation = true,
        )
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_TELEPORT_REQUEST_BODY, redactedTpReq)

        // Background notification record line redaction.
        val voiceLine = PrivacyShieldPolicy.formatNotificationRecordLine(
            record = missedVoice,
            hideNames = true,
            hideLocation = false,
        )
        assertFalse(voiceLine.contains("Carol"))
        assertTrue(voiceLine.contains("Resident"))

        val lureLine = PrivacyShieldPolicy.formatNotificationRecordLine(
            record = lureOffer,
            hideNames = true,
            hideLocation = true,
        )
        assertFalse(lureLine.contains("Alice"))
        assertFalse(lureLine.contains("Emerald Cove"))
        assertTrue(lureLine.contains(PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY))
    }
}
