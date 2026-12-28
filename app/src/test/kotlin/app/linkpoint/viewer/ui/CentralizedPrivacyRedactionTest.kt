package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.RegionDebugConsoleEntry
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class CentralizedPrivacyRedactionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun viewerHostDisplayPrivacyPolicyReactsToRlvaAndPrivacyShieldAndRestoresWhenLifted() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObj = UUID(42L, 1L)

        // Initially unrestricted.
        host.setPrivacyShieldManualEnabled(false)
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(lockObj, "TestCuff", "@clear")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val initial = withTimeout(2_000L) {
            host.displayPrivacyPolicy.first { it == NotificationPrivacyPolicy.UNRESTRICTED }
        }
        assertEquals(NotificationPrivacyPolicy.UNRESTRICTED, initial)

        // Applying @shownames=n updates displayPrivacyPolicy reactively.
        val _ = host.session.rlva.processCommand(lockObj, "TestCuff", "@shownames=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val namesHidden = withTimeout(2_000L) {
            host.displayPrivacyPolicy.first { it.hideNames }
        }
        assertTrue(namesHidden.hideNames)
        assertFalse(namesHidden.hideLocation)

        // Applying @showloc=n updates hideLocation reactively.
        val _ = host.session.rlva.processCommand(lockObj, "TestCuff", "@showloc=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val bothHidden = withTimeout(2_000L) {
            host.displayPrivacyPolicy.first { it.hideNames && it.hideLocation }
        }
        assertTrue(bothHidden.hideNames)
        assertTrue(bothHidden.hideLocation)

        // Lifting RLVa restrictions restores unrestricted policy immediately.
        val _ = host.session.rlva.processCommand(lockObj, "TestCuff", "@clear")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val restored = withTimeout(2_000L) {
            host.displayPrivacyPolicy.first { it == NotificationPrivacyPolicy.UNRESTRICTED }
        }
        assertEquals(NotificationPrivacyPolicy.UNRESTRICTED, restored)

        // Privacy Shield takes precedence even when RLVa is unrestricted.
        host.setPrivacyShieldManualEnabled(true)
        val shielded = withTimeout(2_000L) {
            host.displayPrivacyPolicy.first { it.hideNames && it.hideLocation }
        }
        assertTrue(shielded.hideNames)
        assertTrue(shielded.hideLocation)
        assertTrue(shielded.requiresPrivateVisibility)

        host.setPrivacyShieldManualEnabled(false)
        val afterShield = withTimeout(2_000L) {
            host.displayPrivacyPolicy.first { it == NotificationPrivacyPolicy.UNRESTRICTED }
        }
        assertEquals(NotificationPrivacyPolicy.UNRESTRICTED, afterShield)
    }

    @Test
    fun nearbyChatOverlayPreviewRedactsOtherResidentsPreservesSelfAndObjectAndHonorsPrivacyShield() {
        val selfId = UUID(1L, 1L)
        val otherId = UUID(2L, 2L)
        val objectId = UUID(3L, 3L)

        val otherEntry = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = otherId,
            fromName = "Alice Secret",
            text = "Hello there",
            timestampMs = 1_000L,
        )
        val selfEntry = ChatEntry(
            id = 2L,
            kind = ChatKind.LOCAL,
            fromId = selfId,
            fromName = "Self Avatar",
            text = "My message",
            timestampMs = 2_000L,
        )
        val objectEntry = ChatEntry(
            id = 3L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "Greeter Bot",
            text = "Welcome!",
            timestampMs = 3_000L,
        )
        val systemOfferEntry = ChatEntry(
            id = 4L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Alice Secret offered you an item: Magic Wand",
            timestampMs = 4_000L,
        )

        // RLVa @shownames=n redacts other resident, keeps self & object.
        val (otherSender, otherBody) = formatNearbyChatToastPreview(
            entry = otherEntry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Incoming · Resident", otherSender)
        assertFalse(otherSender.contains("Alice"))
        assertEquals("Hello there", otherBody)

        val (selfSender, _) = formatNearbyChatToastPreview(
            entry = selfEntry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Incoming · Self Avatar", selfSender)

        val (objSender, _) = formatNearbyChatToastPreview(
            entry = objectEntry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Incoming · Greeter Bot", objSender)

        val (_, sysBody) = formatNearbyChatToastPreview(
            entry = systemOfferEntry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertFalse("System offer toast must not leak resident name: $sysBody", sysBody.contains("Alice"))
        assertTrue(sysBody.contains("Resident"))

        // Privacy Shield takes stricter precedence (hides body too).
        val (shieldSender, shieldBody) = formatNearbyChatToastPreview(
            entry = otherEntry,
            translatedBody = null,
            privacyShieldActive = true,
            redactedSender = "Private",
            redactedBody = "Message hidden",
            hideNames = true,
            selfId = selfId,
            anonymousResidentLabel = "Resident",
        )
        assertEquals("Private", shieldSender)
        assertEquals("Message hidden", shieldBody)

        // Original ChatEntry is never mutated.
        assertEquals("Alice Secret", otherEntry.fromName)
        assertEquals("Alice Secret offered you an item: Magic Wand", systemOfferEntry.text)
    }

    @Test
    fun voicePrivacyRedactionMasksResidentCallersAndSpeakersWhilePreservingGroupLabelsAndSelf() {
        val selfId = UUID(1L, 10L)
        val otherId = UUID(2L, 20L)

        val directCall = IncomingVoiceCall(
            callId = "call-1",
            sessionId = UUID(9L, 1L),
            callerId = otherId,
            callerName = "Alice Secret",
            sessionName = "Alice Secret",
            isGroupCall = false,
        )
        val groupCall = IncomingVoiceCall(
            callId = "call-2",
            sessionId = UUID(9L, 2L),
            callerId = otherId,
            callerName = "Alice Secret",
            sessionName = "Builders Guild",
            isGroupCall = true,
        )

        val redactedDirect = resolveIncomingVoiceCallDisplay(directCall, hideNames = true, anonymousResidentLabel = "Resident")
        assertEquals("Resident", redactedDirect.primaryLabel)
        assertNull(redactedDirect.secondaryFromName)

        val redactedGroup = resolveIncomingVoiceCallDisplay(groupCall, hideNames = true, anonymousResidentLabel = "Resident")
        assertEquals("Builders Guild", redactedGroup.primaryLabel)
        assertEquals("Resident", redactedGroup.secondaryFromName)

        val visibleGroup = resolveIncomingVoiceCallDisplay(groupCall, hideNames = false, anonymousResidentLabel = "Resident")
        assertEquals("Builders Guild", visibleGroup.primaryLabel)
        assertEquals("Alice Secret", visibleGroup.secondaryFromName)

        assertEquals(
            "Self Avatar",
            resolveVoiceSpeakerDisplayName("Self Avatar", selfId, selfId, hideNames = true, anonymousResidentLabel = "Resident"),
        )
        assertEquals(
            "Resident",
            resolveVoiceSpeakerDisplayName("Alice Secret", otherId, selfId, hideNames = true, anonymousResidentLabel = "Resident"),
        )
    }

    @Test
    fun groupRosterParticipantsRedactNamesAndSuppressNearbyBadgeWhenNamesHidden() {
        val selfId = UUID(1L, 100L)
        val otherId = UUID(2L, 200L)
        val lines = listOf(
            GroupChatEntry(
                id = 1L,
                groupId = UUID(3L, 300L),
                fromId = selfId,
                fromName = "Self Avatar",
                text = "Hi",
                timestampMs = 1_000L,
            ),
            GroupChatEntry(
                id = 2L,
                groupId = UUID(3L, 300L),
                fromId = otherId,
                fromName = "Alice Secret",
                text = "Hey",
                timestampMs = 2_000L,
            ),
        )
        val nearby = listOf(
            NearbyAvatar(
                id = otherId,
                name = "Alice Secret",
                x = 128,
                y = 128,
                z = 25,
                distance = 4.2,
            ),
        )
        val friends = listOf(
            Friend(id = otherId, name = "Alice Secret", online = true, rightsGiven = 0, rightsHas = 0),
        )

        val hidden = buildGroupRosterParticipants(
            lines = lines,
            friends = friends,
            nearby = nearby,
            contacts = emptyList(),
            mutedIds = emptySet(),
            selfId = selfId,
            residentFallback = "Resident",
            hideNames = true,
        )
        val otherHidden = hidden.first { it.id == otherId }
        val selfHidden = hidden.first { it.id == selfId }
        assertEquals("Resident", otherHidden.name)
        assertFalse("isNearby must be suppressed under hideNames", otherHidden.isNearby)
        assertEquals("Self Avatar", selfHidden.name)

        val visible = buildGroupRosterParticipants(
            lines = lines,
            friends = friends,
            nearby = nearby,
            contacts = emptyList(),
            mutedIds = emptySet(),
            selfId = selfId,
            residentFallback = "Resident",
            hideNames = false,
        )
        val otherVisible = visible.first { it.id == otherId }
        assertEquals("Alice Secret", otherVisible.name)
        assertTrue(otherVisible.isNearby)
    }

    @Test
    fun regionDebugConsoleCopyPayloadRedactsRegionDividersUnderHideLocation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entries = listOf(
            RegionDebugConsoleEntry(
                id = 1L,
                kind = RegionDebugConsoleEntryKind.REGION_DIVIDER,
                text = "Secret Sandbox Estate",
                timestampMs = 1_000L,
            ),
            RegionDebugConsoleEntry(
                id = 2L,
                kind = RegionDebugConsoleEntryKind.COMMAND,
                text = "get region_info",
                timestampMs = 2_000L,
            ),
        )

        val hiddenPayload = formatRegionDebugConsoleCopyPayload(
            context = app,
            entries = entries,
            hideLocation = true,
        )
        assertFalse("Copy payload must not leak region name: $hiddenPayload", hiddenPayload.contains("Secret Sandbox Estate"))
        assertTrue(hiddenPayload.contains("get region_info"))

        val visiblePayload = formatRegionDebugConsoleCopyPayload(
            context = app,
            entries = entries,
            hideLocation = false,
        )
        assertTrue(visiblePayload.contains("Secret Sandbox Estate"))
    }

    @Test
    fun groupNoticeCardAndNotificationCardBodyReactivelyRedactAndRestoreWithoutMutatingModels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val otherId = UUID(5L, 50L)
        val notice = GroupNotice(
            id = UUID(5L, 51L),
            groupId = UUID(5L, 52L),
            groupName = "Builders Guild",
            senderName = "Alice Secret",
            subject = "Build Contest",
            body = "Contact secondlife:///app/agent/$otherId/about for rules",
            timestampMs = 1_700_000_000_000L,
        )
        val lureRecord = NotificationRecord(
            id = "lure-card-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Teleport offer",
            subtitle = "Alice Secret",
            body = "Join me at Emerald Cove (128, 64, 22)",
            timestampMs = 1_700_000_000_000L,
            senderId = otherId.toString(),
            senderName = "Alice Secret",
            offerSubtype = NotificationOfferSubtype.LURE,
        )

        var policyState by mutableStateOf(
            NotificationPrivacyPolicy(hideNames = true, hideLocation = true),
        )
        val exportScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalDisplayPrivacyPolicy provides policyState) {
                        GroupNoticeCard(
                            notice = notice,
                            host = host,
                            exportScope = exportScope,
                        )
                        NotificationCardBodyContent(
                            host = host,
                            item = lureRecord,
                            isCautionCard = false,
                            hideNames = policyState.hideNames,
                            hideLocation = policyState.hideLocation,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Under hideNames + hideLocation, neither Alice Secret nor Emerald Cove should appear.
            assertEquals(0, composeRule.onAllNodesWithText("Alice Secret", substring = true).fetchSemanticsNodes().size)
            assertEquals(0, composeRule.onAllNodesWithText("Emerald Cove", substring = true).fetchSemanticsNodes().size)

            // Lift restrictions reactively: raw names and lure destination immediately reappear.
            composeRule.runOnIdle {
                policyState = NotificationPrivacyPolicy.UNRESTRICTED
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Join me at Emerald Cove (128, 64, 22)", substring = true).assertIsDisplayed()
            assertTrue(composeRule.onAllNodesWithText("Alice Secret", substring = true).fetchSemanticsNodes().isNotEmpty())

            // Stored models remain untouched.
            assertEquals("Alice Secret", notice.senderName)
            assertEquals("Alice Secret", lureRecord.subtitle)
            assertEquals("Join me at Emerald Cove (128, 64, 22)", lureRecord.body)
        } finally {
            exportScope.cancel()
        }
    }
}
