package app.linkpoint.viewer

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
    fun redactRegionOrParcelLabelAndLureBodyHonorHideLocation() {
        assertEquals(
            "Location Hidden",
            PrivacyShieldPolicy.redactRegionOrParcelLabel(
                rawLabel = "Secret Sim",
                hideLocation = true,
            ),
        )
        assertEquals(
            "Secret Sim",
            PrivacyShieldPolicy.redactRegionOrParcelLabel(
                rawLabel = "Secret Sim",
                hideLocation = false,
            ),
        )
        assertEquals(
            "—",
            PrivacyShieldPolicy.redactRegionOrParcelLabel(
                rawLabel = "   ",
                hideLocation = false,
            ),
        )
        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY,
            PrivacyShieldPolicy.redactLureBody(
                rawBody = "Come visit Secret Sim (128, 64, 25)",
                hideLocation = true,
            ),
        )
        assertEquals(
            "Come visit Secret Sim (128, 64, 25)",
            PrivacyShieldPolicy.redactLureBody(
                rawBody = "Come visit Secret Sim (128, 64, 25)",
                hideLocation = false,
            ),
        )
    }

    @Test
    fun redactNotificationSubtitleTitleBodyAndRecordLineRespectPrivacyFlagsAndExemptions() {
        val lureRecord = app.linkpoint.core.model.NotificationRecord(
            id = "lure-1",
            category = app.linkpoint.core.model.NotificationCategory.ACTIONABLE,
            kind = app.linkpoint.core.model.NotificationKind.OFFER,
            offerSubtype = app.linkpoint.core.model.NotificationOfferSubtype.LURE,
            title = "Teleport offer",
            subtitle = "Alice Resident",
            body = "Meet me at Secret Sim secondlife://Secret%20Sim/128/128/25",
            senderName = "Alice Resident",
            timestampMs = 1_000L,
        )
        assertEquals(
            "Anonymous Resident",
            PrivacyShieldPolicy.redactNotificationSubtitle(
                item = lureRecord,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
        assertEquals(
            "Alice Resident",
            PrivacyShieldPolicy.redactNotificationSubtitle(
                item = lureRecord,
                hideNames = false,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY,
            PrivacyShieldPolicy.redactNotificationBody(
                item = lureRecord,
                hideNames = false,
                hideLocation = true,
            ),
        )

        val objectOfferRecord = app.linkpoint.core.model.NotificationRecord(
            id = "obj-1",
            category = app.linkpoint.core.model.NotificationCategory.ACTIONABLE,
            kind = app.linkpoint.core.model.NotificationKind.OFFER,
            offerSubtype = app.linkpoint.core.model.NotificationOfferSubtype.INVENTORY,
            title = "Inventory offer",
            subtitle = "Vendor Box",
            body = "Free Hat",
            senderName = "Vendor Box",
            senderIsObject = true,
            timestampMs = 1_001L,
        )
        assertEquals(
            "Vendor Box",
            PrivacyShieldPolicy.redactNotificationSubtitle(
                item = objectOfferRecord,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )

        val presenceRecord = app.linkpoint.core.model.NotificationRecord(
            id = "presence-1",
            category = app.linkpoint.core.model.NotificationCategory.ALERTS,
            kind = app.linkpoint.core.model.NotificationKind.FRIEND_PRESENCE,
            title = "Alice Resident is online",
            subtitle = "Alice Resident",
            body = "Alice Resident signed in at secondlife://Secret%20Sim/10/20/30",
            senderName = "Alice Resident",
            timestampMs = 1_002L,
        )
        assertEquals(
            "Anonymous Resident",
            PrivacyShieldPolicy.redactNotificationSubtitle(
                item = presenceRecord,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
        val redactedLine = PrivacyShieldPolicy.formatNotificationRecordLine(
            record = presenceRecord,
            hideNames = true,
            hideLocation = true,
            anonymousResidentLabel = "Anonymous Resident",
            hiddenLocationLabel = "Location Hidden",
        )
        assertFalse("Should not leak resident name: $redactedLine", redactedLine.contains("Alice"))
        assertFalse("Should not leak SLURL: $redactedLine", redactedLine.contains("Secret%20Sim"))
        assertTrue("Should include redacted location: $redactedLine", redactedLine.contains("Location Hidden"))

        val directMissedCall = app.linkpoint.core.model.NotificationRecord(
            id = "voice-1",
            category = app.linkpoint.core.model.NotificationCategory.ALERTS,
            kind = app.linkpoint.core.model.NotificationKind.MISSED_VOICE_CALL,
            title = "Missed voice call",
            subtitle = "Bob Resident",
            body = "",
            senderName = "Bob Resident",
            voiceIsGroupCall = false,
            timestampMs = 1_003L,
        )
        assertEquals(
            "Anonymous Resident",
            PrivacyShieldPolicy.redactNotificationSubtitle(
                item = directMissedCall,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )

        val groupMissedCall = directMissedCall.copy(
            id = "voice-2",
            subtitle = "Builders Guild",
            voiceIsGroupCall = true,
        )
        assertEquals(
            "Builders Guild",
            PrivacyShieldPolicy.redactNotificationSubtitle(
                item = groupMissedCall,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
    }

    @Test
    fun redactNotificationToastForPolicyAppliesGranularNameAndLocationRedaction() {
        val friendToast = app.linkpoint.core.model.NotificationRecord(
            id = "fp-1",
            category = app.linkpoint.core.model.NotificationCategory.ALERTS,
            kind = app.linkpoint.core.model.NotificationKind.FRIEND_PRESENCE,
            title = "Maya Lin",
            subtitle = "",
            body = "is now online",
            senderId = "00000000-0000-0000-0000-000000000001",
            senderName = "Maya Lin",
            referenceId = app.linkpoint.core.model.NotificationRecord.FRIEND_PRESENCE_ONLINE,
            timestampMs = 2_000L,
        )

        assertEquals(
            friendToast,
            PrivacyShieldPolicy.redactNotificationToastForPolicy(
                record = friendToast,
                policy = NotificationPrivacyPolicy.UNRESTRICTED,
            ),
        )

        val hideNamesOnly = PrivacyShieldPolicy.redactNotificationToastForPolicy(
            record = friendToast,
            policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false),
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Resident", hideNamesOnly.title)
        assertEquals("is now online", hideNamesOnly.body)
        assertEquals(null, hideNamesOnly.senderId)
        assertEquals(null, hideNamesOnly.senderName)
        assertFalse(hideNamesOnly.body.contains("Privacy Shield"))

        val friendToastNoSenderName = friendToast.copy(senderName = null)
        val redactedNoSender = PrivacyShieldPolicy.redactNotificationToastForPolicy(
            record = friendToastNoSenderName,
            policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false),
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Resident", redactedNoSender.title)
        assertEquals(null, redactedNoSender.senderId)

        val slurlAlert = app.linkpoint.core.model.NotificationRecord(
            id = "sim-1",
            category = app.linkpoint.core.model.NotificationCategory.ALERTS,
            kind = app.linkpoint.core.model.NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            body = "Meet at secondlife://Secret%20Sim/128/128/25 now",
            senderId = "00000000-0000-0000-0000-000000000002",
            senderName = "Region Host",
            timestampMs = 2_001L,
        )
        val hideLocationOnly = PrivacyShieldPolicy.redactNotificationToastForPolicy(
            record = slurlAlert,
            policy = NotificationPrivacyPolicy(hideNames = false, hideLocation = true),
            hiddenLocationLabel = "Location Hidden",
        )
        assertEquals("Simulator Alert", hideLocationOnly.title)
        assertEquals("Meet at Location Hidden now", hideLocationOnly.body)
        assertEquals("00000000-0000-0000-0000-000000000002", hideLocationOnly.senderId)
        assertEquals("Region Host", hideLocationOnly.senderName)
    }
}
