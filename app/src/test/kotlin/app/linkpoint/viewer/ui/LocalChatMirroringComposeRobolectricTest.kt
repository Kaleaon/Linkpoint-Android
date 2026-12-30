package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.showGroupChatInLocalChat
import app.linkpoint.viewer.data.showImsInLocalChat
import app.linkpoint.viewer.setShowGroupChatInLocalChat
import app.linkpoint.viewer.setShowImsInLocalChat
import app.linkpoint.viewer.showGroupChatInLocalChat
import app.linkpoint.viewer.showImsInLocalChat
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalChatMirroringComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun mergeLocalAndMirroredMessagesHonorsToggleGatingChronologyAndHistoryExclusion() {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        val local1 = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Welcome to the Friday build showcase.",
            timestampMs = 1_000L,
        )
        val local2 = ChatEntry(
            id = 2L,
            kind = ChatKind.LOCAL,
            fromId = UUID.randomUUID(),
            fromName = "Devon K.",
            text = "The new PBR water shader looks smooth.",
            timestampMs = 3_000L,
        )
        val liveIm = ChatEntry(
            id = 10L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Maya Lin",
            text = "Check the stage lighting after this?",
            sessionId = peerId,
            timestampMs = 2_000L,
            isHistorical = false,
        )
        val historicalIm = ChatEntry(
            id = 11L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Maya Lin",
            text = "Old IM transcript line",
            sessionId = peerId,
            timestampMs = 500L,
            isHistorical = true,
        )
        val confMsg = ConferenceChatEntry(
            id = 20L,
            sessionId = confId,
            fromId = UUID.randomUUID(),
            fromName = "Kai",
            text = "Conference check-in",
            timestampMs = 2_500L,
        )
        val liveGroup = GroupChatEntry(
            id = 30L,
            groupId = groupId,
            fromId = UUID.randomUUID(),
            fromName = "Samira",
            text = "Mesh upload queue is clear.",
            timestampMs = 4_000L,
            isHistorical = false,
        )
        val historicalGroup = GroupChatEntry(
            id = 31L,
            groupId = groupId,
            fromId = UUID.randomUUID(),
            fromName = "Samira",
            text = "Old group log line",
            timestampMs = 600L,
            isHistorical = true,
        )

        // Both toggles off -> only local entries.
        val disabled = mergeLocalAndMirroredMessages(
            localLines = listOf(local1, local2),
            showImsInLocalChat = false,
            showGroupChatInLocalChat = false,
            imLines = listOf(historicalIm, liveIm),
            conferenceChat = mapOf(confId to listOf(confMsg)),
            conferenceTitles = mapOf(confId to "Stage Crew"),
            groupChat = mapOf(groupId to listOf(historicalGroup, liveGroup)),
            groupNames = mapOf(groupId to "Builders Guild"),
        )
        assertEquals(listOf(1L, 2L), disabled.map { it.id })

        // Both toggles on -> live IM, conference, and group merged chronologically; historical excluded.
        val enabled = mergeLocalAndMirroredMessages(
            localLines = listOf(local1, local2),
            showImsInLocalChat = true,
            showGroupChatInLocalChat = true,
            imLines = listOf(historicalIm, liveIm),
            conferenceChat = mapOf(confId to listOf(confMsg)),
            conferenceTitles = mapOf(confId to "Stage Crew"),
            groupChat = mapOf(groupId to listOf(historicalGroup, liveGroup)),
            groupNames = mapOf(groupId to "Builders Guild"),
        )
        assertEquals(listOf(1L, 10L, 20L, 2L, 30L), enabled.map { it.id })

        val mirroredIm = enabled.first { it.id == 10L }
        assertEquals("IM · Maya Lin", mirroredIm.senderHeader)
        assertEquals(TranscriptChatChannel.IM, mirroredIm.channel)
        assertEquals(ChatColorSource.IM, mirroredIm.chatColorSource(emptySet()))
        assertTrue(mirroredIm.mirroredReplyTarget is MirroredReplyTarget.DirectIm)

        val mirroredConf = enabled.first { it.id == 20L }
        assertEquals("IM · Stage Crew · Kai", mirroredConf.senderHeader)
        assertEquals(TranscriptChatChannel.IM, mirroredConf.channel)
        assertEquals(ChatColorSource.IM, mirroredConf.chatColorSource(emptySet()))
        assertTrue(mirroredConf.mirroredReplyTarget is MirroredReplyTarget.Conference)

        val mirroredGroup = enabled.first { it.id == 30L }
        assertEquals("Builders Guild · Samira", mirroredGroup.senderHeader)
        assertEquals(TranscriptChatChannel.GROUP, mirroredGroup.channel)
        assertEquals(ChatColorSource.GROUP, mirroredGroup.chatColorSource(emptySet()))
        assertTrue(mirroredGroup.mirroredReplyTarget is MirroredReplyTarget.Group)
    }

    @Test
    fun mergeLocalAndMirroredMessagesRespectsMutesAndRlvaNameRedaction() {
        val mutedSender = UUID.randomUUID()
        val allowedSender = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()

        val merged = mergeLocalAndMirroredMessages(
            localLines = emptyList(),
            showImsInLocalChat = true,
            showGroupChatInLocalChat = true,
            imLines = listOf(
                ChatEntry(
                    id = 100L,
                    kind = ChatKind.IM,
                    fromId = mutedSender,
                    fromName = "Muted Griefer",
                    text = "Spam IM",
                    sessionId = mutedSender,
                    timestampMs = 1_000L,
                ),
                ChatEntry(
                    id = 101L,
                    kind = ChatKind.IM,
                    fromId = allowedSender,
                    fromName = "Maya Lin",
                    text = "Secret IM",
                    sessionId = allowedSender,
                    timestampMs = 2_000L,
                ),
            ),
            conferenceChat = mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 102L,
                        sessionId = confId,
                        fromId = mutedSender,
                        fromName = "Muted Griefer",
                        text = "Muted conf",
                        timestampMs = 2_100L,
                    ),
                    ConferenceChatEntry(
                        id = 103L,
                        sessionId = confId,
                        fromId = allowedSender,
                        fromName = "Maya Lin",
                        text = "Allowed conf",
                        timestampMs = 2_200L,
                    ),
                ),
            ),
            conferenceTitles = mapOf(confId to "Conference with Maya Lin"),
            groupChat = mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 104L,
                        groupId = groupId,
                        fromId = mutedSender,
                        fromName = "Muted Griefer",
                        text = "Muted group",
                        timestampMs = 2_300L,
                    ),
                    GroupChatEntry(
                        id = 105L,
                        groupId = groupId,
                        fromId = allowedSender,
                        fromName = "Samira",
                        text = "Allowed group",
                        timestampMs = 2_400L,
                    ),
                ),
            ),
            groupNames = mapOf(groupId to "Builders Guild"),
            mutedIds = setOf(mutedSender),
            hideLocalNames = true,
            hideMirroredNames = true,
            residentFallback = "Resident",
        )

        assertEquals(listOf(101L, 103L, 105L), merged.map { it.id })

        val redactedIm = merged.first { it.id == 101L }
        assertEquals("IM · Resident", redactedIm.senderHeader)
        assertTrue(redactedIm.namesHidden)
        assertEquals("Resident", redactedIm.mirroredReplyTarget?.accessibleTargetLabel)

        val redactedConf = merged.first { it.id == 103L }
        assertEquals("IM · Conference · Resident", redactedConf.senderHeader)
        assertTrue(redactedConf.namesHidden)
        assertEquals("Conference", redactedConf.mirroredReplyTarget?.accessibleTargetLabel)

        val redactedGroup = merged.first { it.id == 105L }
        assertEquals("Builders Guild · Resident", redactedGroup.senderHeader)
        assertTrue(redactedGroup.namesHidden)
    }

    @Test
    fun transcriptListMirroredRowsRender48dpReplyButtonsAndRouteToCanonicalThreads() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()

        val messages = mergeLocalAndMirroredMessages(
            localLines = listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Aria Vance",
                    text = "Local line",
                    timestampMs = 1_000L,
                ),
            ),
            showImsInLocalChat = true,
            showGroupChatInLocalChat = true,
            imLines = listOf(
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Maya Lin",
                    text = "Mirrored IM body",
                    sessionId = peerId,
                    timestampMs = 2_000L,
                ),
            ),
            conferenceChat = mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 3L,
                        sessionId = confId,
                        fromId = UUID.randomUUID(),
                        fromName = "Kai",
                        text = "Mirrored conference body",
                        timestampMs = 3_000L,
                    ),
                ),
            ),
            conferenceTitles = mapOf(confId to "Stage Crew"),
            groupChat = mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 4L,
                        groupId = groupId,
                        fromId = UUID.randomUUID(),
                        fromName = "Samira",
                        text = "Mirrored group body",
                        timestampMs = 4_000L,
                    ),
                ),
            ),
            groupNames = mapOf(groupId to "Builders Guild"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "chat_message_row_",
                    onQuickReplyMirrored = { target ->
                        openMirroredReplyTarget(host, target, residentFallback = "Resident")
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithText("IM · Maya Lin").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Builders Guild · Samira").assertIsDisplayed()

        // 1:1 IM quick-reply
        val _ = composeRule.onNodeWithTag("chat_mirrored_reply_2")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(peerId to "Maya Lin", host.imTarget.value)
        assertEquals("im", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))

        // Group chat quick-reply
        val _ = composeRule.onNodeWithTag("chat_mirrored_reply_4")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(groupId to "Builders Guild", host.groupTarget.value)
        assertEquals("group", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))

        // Conference quick-reply
        val _ = composeRule.onNodeWithTag("chat_mirrored_reply_3")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(confId to "Stage Crew", host.conferenceTarget.value)
        assertEquals("im", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))
    }

    @Test
    fun settingsChatDisplayMirroringTogglesPersistAndUpdateSubtitle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setShowImsInLocalChat(false)
        host.setShowGroupChatInLocalChat(false)

        var subtitleImOnly = ""
        var subtitleGroupOnly = ""
        var subtitleBoth = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                subtitleImOnly = settingsChatBehaviorSubtitle(
                    autoSendDictatedChat = false,
                    typingIndicatorsActive = false,
                    chatAutoReplaceEnabled = false,
                    showChatBubbles = false,
                    showChatTimestamps = false,
                    showImsInLocalChat = true,
                    showGroupChatInLocalChat = false,
                )
                subtitleGroupOnly = settingsChatBehaviorSubtitle(
                    autoSendDictatedChat = false,
                    typingIndicatorsActive = false,
                    chatAutoReplaceEnabled = false,
                    showChatBubbles = false,
                    showChatTimestamps = false,
                    showImsInLocalChat = false,
                    showGroupChatInLocalChat = true,
                )
                subtitleBoth = settingsChatBehaviorSubtitle(
                    autoSendDictatedChat = false,
                    typingIndicatorsActive = false,
                    chatAutoReplaceEnabled = false,
                    showChatBubbles = false,
                    showChatTimestamps = false,
                    showImsInLocalChat = true,
                    showGroupChatInLocalChat = true,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SettingsChatDisplaySection(host = host)
                }
            }
        }

        assertFalse(host.showImsInLocalChat.value)
        assertFalse(host.showGroupChatInLocalChat.value)
        assertTrue(subtitleImOnly.contains("IM mirroring"))
        assertTrue(subtitleGroupOnly.contains("Group mirroring"))
        assertTrue(subtitleBoth.contains("IM & group mirroring"))

        val _ = composeRule.onNodeWithTag("settings_show_ims_in_local_chat_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(host.showImsInLocalChat.value)
        assertTrue(host.prefs.showImsInLocalChat)

        val _ = composeRule.onNodeWithTag("settings_show_group_chat_in_local_chat_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(host.showGroupChatInLocalChat.value)
        assertTrue(host.prefs.showGroupChatInLocalChat)
        assertNotNull(host.showImsInLocalChat.value)
    }
}
