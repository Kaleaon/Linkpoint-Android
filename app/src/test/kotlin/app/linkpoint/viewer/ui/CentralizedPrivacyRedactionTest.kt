package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CentralizedPrivacyRedactionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val selfId = UUID(1, 1)
    private val aliceId = UUID(2, 2)
    private val bobId = UUID(3, 3)

    @Test
    fun nearbyChatToastPreviewHonorsPrivacyShieldPrecedenceAndRlvaHideNames() {
        val residentEntry = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = aliceId,
            fromName = "Alice Resident",
            text = "Hello world!",
            timestampMs = 100L,
        )
        val selfEntry = residentEntry.copy(id = 2L, fromId = selfId, fromName = "My Avatar", outgoing = true)
        val objectEntry = residentEntry.copy(id = 3L, kind = ChatKind.OBJECT_IM, fromName = "Shop Bot")

        // Privacy Shield takes strictest precedence (hides both sender and body).
        val shielded = formatNearbyChatToastPreview(
            entry = residentEntry,
            translatedBody = null,
            privacyShieldActive = true,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Private" to "Message hidden", shielded)

        // RLVa @shownames=n (without Privacy Shield) keeps message body and redacts other resident name.
        val rlvaResident = formatNearbyChatToastPreview(
            entry = residentEntry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Incoming · Resident" to "Hello world!", rlvaResident)

        // Self and scripted objects remain exempt under @shownames=n.
        assertEquals(
            "You · My Avatar" to "Hello world!",
            formatNearbyChatToastPreview(
                entry = selfEntry,
                translatedBody = null,
                privacyShieldActive = false,
                redactedSender = "Private",
                redactedBody = "Message hidden",
                hideNames = true,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )
        assertEquals(
            "Incoming · Shop Bot" to "Hello world!",
            formatNearbyChatToastPreview(
                entry = objectEntry,
                translatedBody = null,
                privacyShieldActive = false,
                redactedSender = "Private",
                redactedBody = "Message hidden",
                hideNames = true,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )

        // Lifting @shownames=n immediately restores raw name without mutating ChatEntry.
        assertEquals(
            "Incoming · Alice Resident" to "Hello world!",
            formatNearbyChatToastPreview(
                entry = residentEntry,
                translatedBody = null,
                privacyShieldActive = false,
                redactedSender = "Private",
                redactedBody = "Message hidden",
                hideNames = false,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )
    }

    @Test
    fun worldChatMiniFeedLineRedactsResidentAndPreservesSelfAndObjects() {
        val residentEntry = ChatEntry(
            id = 10L,
            kind = ChatKind.LOCAL,
            fromId = aliceId,
            fromName = "Alice Resident",
            text = "See you at the plaza",
            timestampMs = 200L,
        )
        val selfEntry = residentEntry.copy(id = 11L, fromId = selfId, fromName = "My Avatar", outgoing = true)
        val objectEntry = residentEntry.copy(id = 12L, kind = ChatKind.OBJECT_IM, fromName = "Greeter Prim")

        assertEquals(
            "Incoming · Resident" to "See you at the plaza",
            formatWorldChatMiniFeedLine(
                entry = residentEntry,
                hideNames = true,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )
        assertEquals(
            "You · My Avatar" to "See you at the plaza",
            formatWorldChatMiniFeedLine(
                entry = selfEntry,
                hideNames = true,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )
        assertEquals(
            "Incoming · Greeter Prim" to "See you at the plaza",
            formatWorldChatMiniFeedLine(
                entry = objectEntry,
                hideNames = true,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )
        assertEquals(
            "Incoming · Alice Resident" to "See you at the plaza",
            formatWorldChatMiniFeedLine(
                entry = residentEntry,
                hideNames = false,
                selfId = selfId,
                anonymousResidentLabel = "Resident",
            ),
        )
    }

    @Test
    fun talkBackCoalescerUsesRedactedSenderDisplayLambda() {
        val coalescer = ChatAnnouncementCoalescer(labels = ChatAnnouncementLabels())
        // First call initializes cursor without announcing.
        val _ = coalescer.ingest(entries = emptyList())
        val residentEntry = ChatEntry(
            id = 20L,
            kind = ChatKind.LOCAL,
            fromId = aliceId,
            fromName = "Alice Resident",
            text = "Whispering quietly",
            timestampMs = 300L,
        )
        val hasPending = coalescer.ingest(
            entries = listOf(residentEntry),
            senderDisplay = { entry ->
                NearbyChatNamePolicy.displayChatEntrySender(
                    entry = entry,
                    selfId = selfId,
                    canShowNames = false,
                    localizedFallback = "Resident",
                )
            },
        )
        assertTrue(hasPending)
        val announcement = coalescer.flush(nowMs = 1_000L).orEmpty()
        assertFalse("TalkBack announcement should not leak resident name: $announcement", announcement.contains("Alice"))
        assertTrue("TalkBack announcement should include fallback sender: $announcement", announcement.contains("Resident"))
        assertTrue("TalkBack announcement should keep chat body: $announcement", announcement.contains("Whispering quietly"))
    }

    @Test
    fun voiceIncomingBannerAndParticipantRowRedactNonSelfResidentNames() {
        val directCall = IncomingVoiceCall(
            callId = "call-1",
            sessionId = UUID(5, 5),
            callerId = aliceId,
            callerName = "Alice Resident",
            isGroupCall = false,
        )
        val (directLabel, directCaller) = resolveIncomingVoiceCallDisplay(
            call = directCall,
            hideNames = true,
            anonymousResidentLabel = "Anonymous Resident",
        )
        assertEquals("Anonymous Resident", directLabel)
        assertNull(directCaller)

        val groupCall = IncomingVoiceCall(
            callId = "call-2",
            sessionId = UUID(6, 6),
            callerId = aliceId,
            callerName = "Alice Resident",
            sessionName = "Builders Guild",
            isGroupCall = true,
        )
        val (groupLabel, groupCaller) = resolveIncomingVoiceCallDisplay(
            call = groupCall,
            hideNames = true,
            anonymousResidentLabel = "Anonymous Resident",
        )
        assertEquals("Builders Guild", groupLabel)
        assertEquals("Anonymous Resident", groupCaller)

        assertEquals(
            "Anonymous Resident",
            resolveVoiceParticipantDisplayName(
                agentId = aliceId,
                rawName = "Alice Resident",
                selfId = selfId,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
        assertEquals(
            "My Avatar",
            resolveVoiceParticipantDisplayName(
                agentId = selfId,
                rawName = "My Avatar",
                selfId = selfId,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
    }

    @Test
    fun groupRosterRedactsNonSelfNamesAndSuppressesNearbyProximityWhenHidden() {
        val members = listOf(
            GroupMember(
                agentId = selfId,
                contribution = 0,
                onlineStatus = "Online",
                agentPowers = 0L,
                title = "Owner",
                isOwner = true,
            ),
            GroupMember(
                agentId = aliceId,
                contribution = 0,
                onlineStatus = "Online",
                agentPowers = 0L,
                title = "Member",
                isOwner = false,
            ),
        )
        val nearby = listOf(
            NearbyAvatar(id = aliceId, name = "Alice Resident", x = 128, y = 128, z = 25, distance = 8.0),
        )
        val liveParticipants = mapOf(
            selfId to GroupSessionParticipant(agentId = selfId, name = "My Avatar"),
            aliceId to GroupSessionParticipant(agentId = aliceId, name = "Alice Resident"),
        )
        val knownNames = mapOf(selfId to "My Avatar", aliceId to "Alice Resident")

        val hidden = buildGroupRosterParticipants(
            lines = emptyList(),
            friends = emptyList(),
            nearby = nearby,
            contacts = emptyList(),
            mutedIds = emptySet(),
            selfId = selfId,
            liveParticipants = liveParticipants,
            knownNames = knownNames,
            groupMembers = members,
            residentFallback = "Anonymous Resident",
            hideNames = true,
        )
        val selfRow = hidden.first { it.id == selfId }
        val aliceRow = hidden.first { it.id == aliceId }
        assertEquals("My Avatar", selfRow.name)
        assertEquals("Anonymous Resident", aliceRow.name)
        assertFalse("Nearby badge must be suppressed when hideNames is true", aliceRow.isNearby)

        val visible = buildGroupRosterParticipants(
            lines = emptyList(),
            friends = emptyList(),
            nearby = nearby,
            contacts = emptyList(),
            mutedIds = emptySet(),
            selfId = selfId,
            liveParticipants = liveParticipants,
            knownNames = knownNames,
            groupMembers = members,
            residentFallback = "Anonymous Resident",
            hideNames = false,
        )
        val restoredAlice = visible.first { it.id == aliceId }
        assertEquals("Alice Resident", restoredAlice.name)
        assertTrue("Nearby badge should be restored when hideNames is false", restoredAlice.isNearby)
    }

    @Test
    fun groupNoticeSenderAndNotificationCardHelpersRedactNamesAndLocations() {
        assertEquals(
            "Anonymous Resident",
            resolveGroupNoticeDisplaySender(
                rawSender = "Alice Resident",
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
        assertEquals(
            "Alice Resident",
            resolveGroupNoticeDisplaySender(
                rawSender = "Alice Resident",
                hideNames = false,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )

        val lure = NotificationRecord(
            id = "n1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            offerSubtype = NotificationOfferSubtype.LURE,
            title = "Teleport offer",
            subtitle = "Alice Resident",
            body = "Join me in Secret Sim",
            senderName = "Alice Resident",
            timestampMs = 400L,
        )
        assertEquals(
            "Anonymous Resident",
            resolveNotificationCardSubtitle(
                item = lure,
                hideNames = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY,
            resolveNotificationCardBody(
                item = lure,
                hideNames = true,
                hideLocation = true,
                anonymousResidentLabel = "Anonymous Resident",
            ),
        )
    }

    @Test
    fun profileParcelAdminAndRegionDebugConsoleHelpersHonorHideNamesAndHideLocation() {
        // Own profile preserves own identity and redacts region to "Location Hidden".
        val ownIdentity = resolveProfileDisplayIdentity(
            rawDisplayName = "My Avatar",
            rawHandleSource = "my.avatar",
            isOwnProfile = true,
            hideNames = true,
            anonymousLabel = "Anonymous Resident",
        )
        assertEquals("My Avatar", ownIdentity.displayName)
        assertEquals("@my.avatar", ownIdentity.handle)
        assertEquals(
            "Location Hidden",
            resolveProfileRegionName(
                activeRegionName = "Secret Sim",
                isOwnProfile = true,
                isTargetNearby = false,
                hideLocation = true,
                hiddenLocationLabel = "Location Hidden",
            ),
        )

        // Other resident profile redacts name/handle and suppresses nearby region.
        val otherIdentity = resolveProfileDisplayIdentity(
            rawDisplayName = "Alice Resident",
            rawHandleSource = "alice.resident",
            isOwnProfile = false,
            hideNames = true,
            anonymousLabel = "Anonymous Resident",
        )
        assertEquals("Anonymous Resident", otherIdentity.displayName)
        assertEquals("", otherIdentity.handle)
        assertNull(
            resolveProfileRegionName(
                activeRegionName = "Secret Sim",
                isOwnProfile = false,
                isTargetNearby = true,
                hideLocation = true,
                hiddenLocationLabel = "Location Hidden",
            ),
        )

        // Parcel admin header and access list resident labels.
        val redactedHeader = resolveParcelAdminHeader(
            parcelName = "Secret Sandbox",
            regionName = "Secret Sim",
            fallbackParcelTitle = "Parcel",
            landAndParcelTitle = "Land & Parcel",
            hideLocation = true,
            hiddenLocationLabel = "Location Hidden",
        )
        assertEquals("Location Hidden", redactedHeader.title)
        assertEquals("Location Hidden", redactedHeader.regionLabel)

        assertEquals(
            "Anonymous Resident",
            resolveParcelAccessResidentLabel(
                rawLabel = "Bob Resident",
                agentId = bobId,
                selfId = selfId,
                hideNames = true,
                anonymousLabel = "Anonymous Resident",
            ),
        )
        assertEquals(
            "My Avatar",
            resolveParcelAccessResidentLabel(
                rawLabel = "My Avatar",
                agentId = selfId,
                selfId = selfId,
                hideNames = true,
                anonymousLabel = "Anonymous Resident",
            ),
        )

        // Region Debug Console region name.
        assertEquals(
            "Location Hidden",
            resolveRegionDebugConsoleRegionName(
                rawRegionName = "Secret Sim",
                hideLocation = true,
                unknownRegionLabel = "Unknown region",
                hiddenLocationLabel = "Location Hidden",
            ),
        )
        assertEquals(
            "Secret Sim",
            resolveRegionDebugConsoleRegionName(
                rawRegionName = "Secret Sim",
                hideLocation = false,
                unknownRegionLabel = "Unknown region",
                hiddenLocationLabel = "Location Hidden",
            ),
        )
    }
}
