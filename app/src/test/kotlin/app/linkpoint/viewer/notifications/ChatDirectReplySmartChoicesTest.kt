package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestMention
import app.linkpoint.core.chat.ChatDigestMessage
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.core.chat.NotificationCatchUpSummary
import app.linkpoint.core.chat.SmartReplyKey
import app.linkpoint.core.chat.SmartReplySuggestion
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadLine
import app.linkpoint.viewer.UnreadNotificationStore
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.chat.ChatIntelligenceFormatter
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.chatAiDigestEnabled
import app.linkpoint.viewer.data.chatAiOptOutThreadIds
import app.linkpoint.viewer.data.chatAiSmartReplyEnabled
import app.linkpoint.viewer.data.saveChatAiOptOutThreadIds
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.ChatCatchUpDigestCard
import app.linkpoint.viewer.ui.ChatIntelligenceSettingsPanel
import app.linkpoint.viewer.ui.ChatThreadDigestHeader
import app.linkpoint.viewer.ui.SmartReplyChipStrip
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatDirectReplySmartChoicesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `unread notification store retains bounded burst buffer past 6 messages and emits catch-up summary`() {
        val store = UnreadNotificationStore()
        val peerId = UUID.randomUUID()
        val deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId)

        var snapshot = store.appendMessage(
            conversationKey = "im_$peerId",
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Maya",
            lineText = "First message",
            timestampMs = 1_000L,
            deepLink = deepLink,
            senderName = "Maya",
        )
        assertNotNull(snapshot)
        assertNull(snapshot!!.catchUpSummary)

        for (idx in 2..12) {
            snapshot = store.appendMessage(
                conversationKey = "im_$peerId",
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Maya",
                lineText = if (idx == 3) "Meet at secondlife://Moonbay/64/64/22" else "Message $idx",
                timestampMs = idx * 1_000L,
                deepLink = deepLink,
                senderName = "Maya",
            )
        }

        val finalSnapshot = snapshot!!
        assertEquals(UnreadNotificationStore.MAX_INBOX_LINES, finalSnapshot.messages.size)
        assertEquals(12, finalSnapshot.totalUnreadCount)
        assertEquals(12, finalSnapshot.burstMessageCount)
        val summary = requireNotNull(finalSnapshot.catchUpSummary)
        assertEquals(12, summary.unreadCount)
        assertEquals(1, summary.slurlCount)
        assertEquals(1, summary.speakerCount)
        assertEquals("Maya", summary.singleSpeakerName)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val formatted = ChatIntelligenceFormatter.formatNotificationCatchUp(context, summary)
        assertTrue(formatted.contains("12 unread"))
        assertTrue(formatted.contains("1 SLURL"))
    }

    @Test
    fun `buildReplyAction attaches up to 3 sanitized contextual choices to RemoteInput`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val target = DirectReplyTarget.PrivateIm(
            peerId = UUID.randomUUID(),
            sessionId = UUID.randomUUID(),
            peerName = "Maya",
        )

        val action = ChatDirectReply.buildReplyAction(
            context = context,
            target = target,
            notificationId = 2101,
            channelId = "im_channel",
            groupKey = "linkpoint_messages",
            smartReplyChoices = listOf("On my way!", "  ", "Send TP please", "On my way!", "Be there soon", "Extra fourth"),
        )

        assertNotNull(action)
        val remoteInputs = action!!.remoteInputs
        assertNotNull(remoteInputs)
        assertEquals(1, remoteInputs!!.size)
        val choices = remoteInputs[0].choices?.map { it.toString() }
        assertEquals(listOf("On my way!", "Send TP please", "Be there soon"), choices)
    }

    @Test
    fun `ChatCatchUpDigestCard and SmartReplyChipStrip render and invoke callbacks`() {
        var toggled = false
        var dismissed = false
        var selectedReply: String? = null

        val state = ChatDigestUiState.Ready(
            digest = ChatDigestResult(
                threadKey = "group_test",
                bullets = listOf(
                    ChatDigestBullet.TeleportWithRegion("Maya", "Moonbay", "Meet at Moonbay"),
                    ChatDigestBullet.Question("Liam", "Are we starting now?"),
                ),
                mentions = listOf(ChatDigestMention("Liam", "Kalea are you coming?")),
                slurls = listOf("secondlife://Moonbay/64/64/22"),
                speakerCount = 2,
                messageCount = 7,
                tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
                catchUpSummary = NotificationCatchUpSummary(
                    unreadCount = 7,
                    singleSpeakerName = null,
                    speakerCount = 2,
                    mentionCount = 1,
                    slurlCount = 1,
                    questionCount = 1,
                    highlightSnippet = "Kalea are you coming?",
                ),
            ),
            unreadCount = 7,
            expanded = true,
        )

        composeRule.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    ChatCatchUpDigestCard(
                        state = state,
                        onToggleExpanded = { toggled = true },
                        onDismiss = { dismissed = true },
                    )
                    SmartReplyChipStrip(
                        suggestions = listOf(
                            SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL),
                            SmartReplySuggestion.Contextual(SmartReplyKey.SEND_TP_PLEASE),
                            SmartReplySuggestion.Contextual(SmartReplyKey.SOUNDS_GOOD_EXCL),
                        ),
                        onSelectSuggestion = { selectedReply = it },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("chat_digest_card").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_bullet_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_digest_card_toggle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
            .performClick()
        composeRule.onNodeWithTag("chat_digest_card_dismiss").performClick()

        composeRule.onNodeWithTag("chat_smart_reply_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_smart_reply_chip_0").performClick()

        assertTrue(toggled)
        assertTrue(dismissed)
        assertEquals("On my way!", selectedReply)
    }

    @Test
    fun `SmartReplyChipStrip renders clickable hairline fallback under Metro chip-disabled pack`() {
        var selectedReply: String? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                SmartReplyChipStrip(
                    suggestions = listOf(
                        SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL),
                        SmartReplySuggestion.Contextual(SmartReplyKey.SEND_TP_PLEASE),
                        SmartReplySuggestion.Contextual(SmartReplyKey.SOUNDS_GOOD_EXCL),
                    ),
                    onSelectSuggestion = { selectedReply = it },
                )
            }
        }

        // Metro disables pill chip fills (look.chipsEnabled == false); hairline fallback must remain visible and clickable.
        composeRule.onNodeWithTag("chat_smart_reply_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_smart_reply_chip_0")
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()

        assertEquals("On my way!", selectedReply)
    }

    @Test
    fun `postConversation gates catchUpSummary on chatAiDigestEnabled and per-thread opt-out`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(context)
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )

        val peerId = UUID.randomUUID()
        val imNotificationId = 7301
        val catchUpSummary = NotificationCatchUpSummary(
            unreadCount = 10,
            singleSpeakerName = "Maya",
            speakerCount = 1,
            mentionCount = 0,
            slurlCount = 1,
            questionCount = 0,
            highlightSnippet = "Meet at Moonbay",
        )
        val catchUpText = ChatIntelligenceFormatter.formatNotificationCatchUp(context, catchUpSummary)
        val imSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = imNotificationId,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Maya",
            deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId, "Maya"),
            totalUnreadCount = 10,
            inboxLines = listOf("Maya: Hello"),
            latestLine = "Maya: Hello",
            latestTimestampMs = 2_000L,
            messages = listOf(UnreadLine(text = "Hello", timestampMs = 2_000L, senderName = "Maya")),
            replyPeerId = peerId,
            catchUpSummary = catchUpSummary,
            burstMessageCount = 10,
        )

        // Enabled and not opted out -> summary appears in MessagingStyle.
        prefs.chatAiDigestEnabled = true
        prefs.chatAiOptOutThreadIds = emptySet()
        poster.postConversation(imSnapshot, onlyAlertOnce = true)
        val enabledStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            requireNotNull(shadowOf(nm).getNotification(imNotificationId)),
        )
        assertNotNull(enabledStyle)
        assertTrue(enabledStyle!!.messages.any { it.text.toString() == catchUpText })

        // Globally disabled -> summary is omitted.
        prefs.chatAiDigestEnabled = false
        poster.postConversation(imSnapshot, onlyAlertOnce = true)
        val disabledStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            requireNotNull(shadowOf(nm).getNotification(imNotificationId)),
        )
        assertNotNull(disabledStyle)
        assertFalse(disabledStyle!!.messages.any { it.text.toString() == catchUpText })

        // Re-enabled, but thread opted out -> summary is omitted.
        prefs.chatAiDigestEnabled = true
        prefs.chatAiOptOutThreadIds = setOf(ChatIntelligenceController.imThreadKey(peerId.toString()))
        poster.postConversation(imSnapshot, onlyAlertOnce = true)
        val optedOutStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            requireNotNull(shadowOf(nm).getNotification(imNotificationId)),
        )
        assertNotNull(optedOutStyle)
        assertFalse(optedOutStyle!!.messages.any { it.text.toString() == catchUpText })

        // InboxStyle (non-reply target) also honors chatAiDigestEnabled = false.
        val localNotificationId = 7302
        val localSnapshot = UnreadConversationSnapshot(
            conversationKey = "local",
            notificationId = localNotificationId,
            baseChannel = BackgroundNotificationChannel.LOCAL_CHAT,
            title = "Local Chat",
            deepLink = NotificationDeepLink(NotificationDestination.LOCAL_CHAT),
            totalUnreadCount = 10,
            inboxLines = listOf("Maya: Hello"),
            latestLine = "Maya: Hello",
            latestTimestampMs = 2_000L,
            catchUpSummary = catchUpSummary,
            burstMessageCount = 10,
        )
        prefs.chatAiDigestEnabled = false
        poster.postConversation(localSnapshot, onlyAlertOnce = true)
        val localNotif = requireNotNull(shadowOf(nm).getNotification(localNotificationId))
        val textLines = localNotif.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertFalse(textLines.contains(catchUpText))
    }

    @Test
    fun `postConversation honors companion ALT_MONITOR IM and group notice opt-out on non-primary and underscore grids`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(context)
        prefs.gridKey = "agni"
        prefs.chatAiDigestEnabled = true
        prefs.saveChatAiOptOutThreadIds(emptySet(), gridScope = "agni")

        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )

        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val imKey = ChatIntelligenceController.imThreadKey(peerId.toString())
        val groupKey = ChatIntelligenceController.groupThreadKey(groupId.toString())
        prefs.saveChatAiOptOutThreadIds(setOf(imKey, groupKey), gridScope = "aditi")
        prefs.saveChatAiOptOutThreadIds(setOf(imKey), gridScope = "custom_grid_east")

        val catchUpSummary = NotificationCatchUpSummary(
            unreadCount = 9,
            singleSpeakerName = "Maya",
            speakerCount = 1,
            mentionCount = 0,
            slurlCount = 1,
            questionCount = 0,
            highlightSnippet = "Meet at Moonbay",
        )
        val catchUpText = ChatIntelligenceFormatter.formatNotificationCatchUp(context, catchUpSummary)

        // Companion PRIVATE_IM on aditi (opted out on aditi, persisted grid is agni) -> summary suppressed.
        val aditiImId = 7311
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = "companion:aditi_deadbeef:im_$peerId",
                notificationId = aditiImId,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alt: Maya",
                deepLink = NotificationDeepLink(NotificationDestination.ALT_MONITOR, peerId, "Alt"),
                totalUnreadCount = 9,
                inboxLines = listOf("Maya: Hello"),
                latestLine = "Maya: Hello",
                latestTimestampMs = 2_000L,
                allowReply = false,
                accountScope = "aditi_deadbeef",
                catchUpSummary = catchUpSummary,
                burstMessageCount = 9,
            ),
            onlyAlertOnce = true,
        )
        val aditiImLines = requireNotNull(shadowOf(nm).getNotification(aditiImId))
            .extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertFalse(aditiImLines.contains(catchUpText))

        // Companion VIP_FRIEND_IM on custom grid cache key containing underscores -> full prefix preserved and suppressed.
        val customVipId = 7312
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = "companion:custom_grid_east_a1b2c3d4:im_$peerId",
                notificationId = customVipId,
                baseChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
                title = "Alt: Maya",
                deepLink = NotificationDeepLink(NotificationDestination.ALT_MONITOR, peerId, "Alt"),
                totalUnreadCount = 9,
                inboxLines = listOf("Maya: Hello"),
                latestLine = "Maya: Hello",
                latestTimestampMs = 2_000L,
                allowReply = false,
                accountScope = "custom_grid_east_a1b2c3d4",
                catchUpSummary = catchUpSummary,
                burstMessageCount = 9,
            ),
            onlyAlertOnce = true,
        )
        val customVipLines = requireNotNull(shadowOf(nm).getNotification(customVipId))
            .extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertFalse(customVipLines.contains(catchUpText))

        // Companion GROUP_CHAT notice on aditi (opted out) -> summary suppressed.
        val aditiGroupId = 7313
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = "companion:aditi_deadbeef:group_$groupId",
                notificationId = aditiGroupId,
                baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
                title = "Alt: Builders",
                deepLink = NotificationDeepLink(NotificationDestination.ALT_MONITOR, groupId, "Alt", showNotices = true),
                totalUnreadCount = 9,
                inboxLines = listOf("Notice: Event starts now"),
                latestLine = "Notice: Event starts now",
                latestTimestampMs = 2_000L,
                allowReply = false,
                accountScope = "aditi_deadbeef",
                catchUpSummary = catchUpSummary,
                burstMessageCount = 9,
            ),
            onlyAlertOnce = true,
        )
        val aditiGroupLines = requireNotNull(shadowOf(nm).getNotification(aditiGroupId))
            .extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertFalse(aditiGroupLines.contains(catchUpText))

        // Same peer on agni (not opted out) -> summary remains visible.
        val agniImId = 7314
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = "companion:agni_deadbeef:im_$peerId",
                notificationId = agniImId,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alt: Maya",
                deepLink = NotificationDeepLink(NotificationDestination.ALT_MONITOR, peerId, "Alt"),
                totalUnreadCount = 9,
                inboxLines = listOf("Maya: Hello"),
                latestLine = "Maya: Hello",
                latestTimestampMs = 2_000L,
                allowReply = false,
                accountScope = "agni_deadbeef",
                catchUpSummary = catchUpSummary,
                burstMessageCount = 9,
            ),
            onlyAlertOnce = true,
        )
        val agniImLines = requireNotNull(shadowOf(nm).getNotification(agniImId))
            .extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertTrue(agniImLines.contains(catchUpText))

        // Non-chat ALT_MONITOR channel (WORLD_ALERTS) and null targetId stay unaffected and do not throw.
        val worldAlertId = 7315
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = "companion:aditi_deadbeef:alert",
                notificationId = worldAlertId,
                baseChannel = BackgroundNotificationChannel.WORLD_ALERTS,
                title = "Alt: World Alert",
                deepLink = NotificationDeepLink(NotificationDestination.ALT_MONITOR, peerId, "Alt"),
                totalUnreadCount = 9,
                inboxLines = listOf("Region restart"),
                latestLine = "Region restart",
                latestTimestampMs = 2_000L,
                allowReply = false,
                accountScope = "aditi_deadbeef",
                catchUpSummary = catchUpSummary,
                burstMessageCount = 9,
            ),
            onlyAlertOnce = true,
        )
        val worldAlertLines = requireNotNull(shadowOf(nm).getNotification(worldAlertId))
            .extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertTrue(worldAlertLines.contains(catchUpText))

        val missingTargetId = 7316
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = "companion:aditi_deadbeef:im_unknown",
                notificationId = missingTargetId,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alt: Unknown",
                deepLink = NotificationDeepLink(NotificationDestination.ALT_MONITOR, null, "Alt"),
                totalUnreadCount = 9,
                inboxLines = listOf("Unknown: Hello"),
                latestLine = "Unknown: Hello",
                latestTimestampMs = 2_000L,
                allowReply = false,
                accountScope = "aditi_deadbeef",
                catchUpSummary = catchUpSummary,
                burstMessageCount = 9,
            ),
            onlyAlertOnce = true,
        )
        val missingTargetLines = requireNotNull(shadowOf(nm).getNotification(missingTargetId))
            .extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertTrue(missingTargetLines.contains(catchUpText))
    }

    @Test
    fun `postConversation resolves primary session grid opt-out for catch-up summary and smart replies when sessionScope differs from persisted gridKey`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(context)
        prefs.gridKey = "agni"
        prefs.chatAiDigestEnabled = true
        prefs.chatAiSmartReplyEnabled = true
        prefs.saveChatAiOptOutThreadIds(emptySet(), gridScope = "agni")

        val peerId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        prefs.saveChatAiOptOutThreadIds(
            setOf(ChatIntelligenceController.imThreadKey(peerId.toString())),
            gridScope = "aditi",
        )

        val catchUpSummary = NotificationCatchUpSummary(
            unreadCount = 8,
            singleSpeakerName = "Maya",
            speakerCount = 1,
            mentionCount = 0,
            slurlCount = 1,
            questionCount = 1,
            highlightSnippet = "Are you coming to Moonbay?",
        )
        val catchUpText = ChatIntelligenceFormatter.formatNotificationCatchUp(context, catchUpSummary)
        val baseSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = 7321,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Maya",
            deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId, "Maya"),
            totalUnreadCount = 8,
            inboxLines = listOf("Maya: Are you coming?"),
            latestLine = "Maya: Are you coming?",
            latestTimestampMs = 2_000L,
            messages = listOf(UnreadLine(text = "Are you coming?", timestampMs = 2_000L, senderName = "Maya")),
            replyPeerId = peerId,
            allowReply = true,
            catchUpSummary = catchUpSummary,
            burstMessageCount = 8,
        )

        // Active session on aditi while persisted gridKey is agni: both summary and smart replies are suppressed.
        val aditiPoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            sessionScopeProvider = { ChatSessionScope(gridKey = "aditi", accountId = accountId) },
        )
        aditiPoster.postConversation(baseSnapshot, onlyAlertOnce = true)
        val aditiNotif = requireNotNull(shadowOf(nm).getNotification(7321))
        val aditiStyle = requireNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(aditiNotif))
        assertFalse(aditiStyle.messages.any { it.text.toString() == catchUpText })
        val aditiReplyChoices = aditiNotif.actions
            ?.flatMap { it.remoteInputs?.toList().orEmpty() }
            ?.flatMap { it.choices?.map { choice -> choice.toString() }.orEmpty() }
            .orEmpty()
        assertTrue(aditiReplyChoices.isEmpty())

        // Colon-delimited accountScope falls back safely to sessionScope.gridKey ("aditi") without throwing.
        aditiPoster.postConversation(
            baseSnapshot.copy(notificationId = 7322, accountScope = "legacy:agni:resident"),
            onlyAlertOnce = true,
        )
        val colonFallbackNotif = requireNotNull(shadowOf(nm).getNotification(7322))
        val colonFallbackStyle = requireNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(colonFallbackNotif))
        assertFalse(colonFallbackStyle.messages.any { it.text.toString() == catchUpText })

        // Opt-in notification on agni (same peer, different grid) retains both summary and smart replies.
        val agniPoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            sessionScopeProvider = { ChatSessionScope(gridKey = "agni", accountId = accountId) },
        )
        agniPoster.postConversation(baseSnapshot.copy(notificationId = 7323), onlyAlertOnce = true)
        val agniNotif = requireNotNull(shadowOf(nm).getNotification(7323))
        val agniStyle = requireNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(agniNotif))
        assertTrue(agniStyle.messages.any { it.text.toString() == catchUpText })
        val agniReplyChoices = agniNotif.actions
            ?.flatMap { it.remoteInputs?.toList().orEmpty() }
            ?.flatMap { it.choices?.map { choice -> choice.toString() }.orEmpty() }
            .orEmpty()
        assertTrue(agniReplyChoices.isNotEmpty())
    }

    @Test
    fun `ChatThreadDigestHeader cancels thread jobs on dispose and ViewerHost resets AI state on cancelLogin and logout`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val threadKey = ChatIntelligenceController.imThreadKey(UUID.randomUUID().toString())

        // Seed Loading state by manually checking dispose cancellation via ChatThreadDigestHeader.
        var showHeader by mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                if (showHeader) {
                    ChatThreadDigestHeader(host = host, threadKey = threadKey)
                }
            }
        }
        composeRule.waitForIdle()
        // Trigger a digest and immediately dispose header.
        val messages = (1..6).map { idx ->
            ChatDigestMessage(
                id = idx.toLong(),
                senderName = "Maya",
                text = "Message $idx?",
                timestampMs = idx * 1_000L,
            )
        }
        val _ = host.chatIntelligenceController.captureAndSummarizeUnread(
            threadKey = threadKey,
            threadTitle = "Maya",
            messages = messages,
            unreadCount = 6,
        )
        showHeader = false
        composeRule.waitForIdle()
        assertFalse(host.chatIntelligenceController.digestStates.value[threadKey] is ChatDigestUiState.Loading)

        // Verify cancelLogin and logout reset sessionEpoch and clear AI caches.
        val epochBeforeCancel = host.chatIntelligenceController.sessionEpoch.value
        host.cancelLogin()
        assertTrue(host.chatIntelligenceController.sessionEpoch.value > epochBeforeCancel)
        assertTrue(host.chatIntelligenceController.digestStates.value.isEmpty())
        assertTrue(host.chatIntelligenceController.smartReplies.value.isEmpty())

        val epochBeforeLogout = host.chatIntelligenceController.sessionEpoch.value
        host.logout()
        assertTrue(host.chatIntelligenceController.sessionEpoch.value > epochBeforeLogout)
        assertTrue(host.chatIntelligenceController.digestStates.value.isEmpty())
        assertTrue(host.chatIntelligenceController.smartReplies.value.isEmpty())
    }

    @Test
    fun `ChatCatchUpDigestCard mention and SLURL chips expand panels, route SLURLs, and reset on collapse or update`() {
        var openedSlurl: String? = null
        val firstDigest = ChatDigestResult(
            threadKey = "group_alpha",
            bullets = listOf(ChatDigestBullet.RawText("Maya shared Moonbay SLURL")),
            mentions = listOf(
                ChatDigestMention("Liam", "Kalea are you coming?"),
                ChatDigestMention("Nora", "Kalea check the map"),
            ),
            slurls = listOf("secondlife://Moonbay/64/64/22", "secondlife://Ahern/128/128/24"),
            speakerCount = 3,
            messageCount = 8,
            tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
            catchUpSummary = NotificationCatchUpSummary(
                unreadCount = 8,
                singleSpeakerName = null,
                speakerCount = 3,
                mentionCount = 2,
                slurlCount = 2,
                questionCount = 1,
                highlightSnippet = "Kalea are you coming?",
            ),
        )
        val secondDigest = firstDigest.copy(
            threadKey = "group_beta",
            mentions = listOf(ChatDigestMention("Sam", "Kalea pinged in Beta")),
        )
        var cardState by mutableStateOf<ChatDigestUiState>(
            ChatDigestUiState.Ready(digest = firstDigest, unreadCount = 8, expanded = true),
        )

        composeRule.setContent {
            MaterialTheme {
                ChatCatchUpDigestCard(
                    state = cardState,
                    onToggleExpanded = {
                        val ready = cardState as ChatDigestUiState.Ready
                        cardState = ready.copy(expanded = !ready.expanded)
                    },
                    onOpenSlurl = { openedSlurl = it },
                )
            }
        }

        // Detail panels start collapsed.
        composeRule.onNodeWithTag("chat_digest_card_mentions_panel").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_digest_card_slurls_panel").assertDoesNotExist()

        // Tap mentions chip -> reveals mention snippets.
        composeRule.onNodeWithTag("chat_digest_card_mentions_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chat_digest_card_mentions_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_mention_0")
            .assertIsDisplayed()
            .assertTextEquals("Liam: Kalea are you coming?")
        composeRule.onNodeWithTag("chat_digest_card_mention_1")
            .assertIsDisplayed()
            .assertTextEquals("Nora: Kalea check the map")

        // Tap SLURLs chip -> reveals clickable SLURL rows and invokes callback.
        composeRule.onNodeWithTag("chat_digest_card_slurls_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chat_digest_card_slurls_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_slurl_0")
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()
        assertEquals("secondlife://Moonbay/64/64/22", openedSlurl)

        // Collapse and re-expand card -> inline panels reset.
        composeRule.onNodeWithTag("chat_digest_card_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_digest_card_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_digest_card_mentions_panel").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_digest_card_slurls_panel").assertDoesNotExist()

        // Expand mentions again, then swap digest -> panel resets so stale details do not linger.
        composeRule.onNodeWithTag("chat_digest_card_mentions_chip").performClick()
        composeRule.onNodeWithTag("chat_digest_card_mentions_panel").assertIsDisplayed()
        cardState = ChatDigestUiState.Ready(digest = secondDigest, unreadCount = 4, expanded = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_digest_card_mentions_panel").assertDoesNotExist()
    }

    @Test
    fun `ChatCatchUpDigestCard renders extracted SLURLs as read-only when onOpenSlurl is null`() {
        val state = ChatDigestUiState.Ready(
            digest = ChatDigestResult(
                threadKey = "im_offline",
                bullets = listOf(ChatDigestBullet.RawText("Maya sent a landmark")),
                mentions = emptyList(),
                slurls = listOf("secondlife://Moonbay/64/64/22"),
                speakerCount = 1,
                messageCount = 5,
                tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
                catchUpSummary = null,
            ),
            unreadCount = 5,
            expanded = true,
        )

        composeRule.setContent {
            MaterialTheme {
                ChatCatchUpDigestCard(
                    state = state,
                    onToggleExpanded = {},
                    onOpenSlurl = null,
                    testTagPrefix = "post_disconnect_digest_card",
                )
            }
        }

        composeRule.onNodeWithTag("post_disconnect_digest_card_slurls_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("post_disconnect_digest_card_slurls_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("post_disconnect_digest_card_slurl_0")
            .assertIsDisplayed()
            .assertHasNoClickAction()
    }

    @Test
    fun `ChatIntelligenceSettingsPanel lists paused threads with labels, per-thread resume, and confirmed bulk reset`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearAllChatAiThreadOptOuts()

        val friendId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val knownNameId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val groupId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val uncachedImId = UUID.fromString("abcdef12-0000-0000-0000-000000000001")
        val uncachedGroupId = UUID.fromString("98765432-0000-0000-0000-000000000002")

        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendId, name = "Maya Lin", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        setSessionFlow(
            host.session,
            "_knownNames",
            mapOf(knownNameId to "Liam Vance"),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Sandbox Builders", acceptNotices = true)),
        )

        val friendKey = ChatIntelligenceController.imThreadKey(friendId.toString())
        val knownKey = ChatIntelligenceController.imThreadKey(knownNameId.toString())
        val groupKey = ChatIntelligenceController.groupThreadKey(groupId.toString())
        val uncachedImKey = ChatIntelligenceController.imThreadKey(uncachedImId.toString())
        val uncachedGroupKey = ChatIntelligenceController.groupThreadKey(uncachedGroupId.toString())
        val localKey = ChatIntelligenceController.localThreadKey()

        host.setChatAiThreadOptOut(friendKey, true)
        host.setChatAiThreadOptOut(knownKey, true)
        host.setChatAiThreadOptOut(groupKey, true)
        host.setChatAiThreadOptOut(uncachedImKey, true)
        host.setChatAiThreadOptOut(uncachedGroupKey, true)
        host.setChatAiThreadOptOut(localKey, true)

        composeRule.setContent {
            MaterialTheme {
                ChatIntelligenceSettingsPanel(
                    host = host,
                    presetGroup = PaletteFamily.TERMINAL_NEON,
                )
            }
        }

        // Verify resolved labels for cached friend, cached knownName, cached group, local chat, and uncached fallbacks.
        composeRule.onNodeWithTag("settings_chat_ai_paused_threads_header").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_label_$friendKey")
            .assertTextEquals("Maya Lin")
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_label_$knownKey")
            .assertTextEquals("Liam Vance")
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_label_$groupKey")
            .assertTextEquals("Sandbox Builders")
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_label_$localKey")
            .assertTextEquals("Local chat")
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_label_$uncachedImKey")
            .assertTextEquals("Direct message (abcdef12)")
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_label_$uncachedGroupKey")
            .assertTextEquals("Group chat (98765432)")

        // Per-thread resume removes only that thread.
        composeRule.onNodeWithTag("settings_chat_ai_resume_thread_$friendKey").performClick()
        composeRule.waitForIdle()
        assertFalse(friendKey in host.chatAiOptOutThreadIds.value)
        assertTrue(groupKey in host.chatAiOptOutThreadIds.value)
        composeRule.onNodeWithTag("settings_chat_ai_paused_thread_$friendKey").assertDoesNotExist()

        // Bulk reset opens confirmation dialog; cancel preserves remaining paused threads.
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_button").performClick()
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_dialog").assertDoesNotExist()
        assertEquals(5, host.chatAiOptOutThreadIds.value.size)

        // Confirming bulk reset clears all remaining paused threads.
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_button").performClick()
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_chat_ai_clear_optouts_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(host.chatAiOptOutThreadIds.value.isEmpty())
        composeRule.onNodeWithTag("settings_chat_ai_paused_threads_section").assertDoesNotExist()
    }

    @Test
    fun `ChatIntelligenceFormatter renders localized bullets, catch-up plurals, and smart replies in ja, de, and ar with BiDi isolation`() {
        val base = ApplicationProvider.getApplicationContext<android.content.Context>()
        val jaCtx = AppLocaleController.createTargetLocaleContext(base, "ja")
        val deCtx = AppLocaleController.createTargetLocaleContext(base, "de")
        val arCtx = AppLocaleController.createTargetLocaleContext(base, "ar")

        val mentionBullet = ChatDigestBullet.Mention(senderName = null, snippet = "Kalea?")
        val tpRegionBullet = ChatDigestBullet.TeleportWithRegion(
            senderName = "Maya",
            regionHint = "Moonbay",
            snippet = "Come join us!",
        )
        val summary = NotificationCatchUpSummary(
            unreadCount = 12,
            singleSpeakerName = null,
            speakerCount = 3,
            mentionCount = 2,
            slurlCount = 1,
            questionCount = 2,
            highlightSnippet = "Kalea are you coming?",
        )

        // Japanese
        val jaMention = ChatIntelligenceFormatter.formatBullet(jaCtx, mentionBullet)
        assertTrue("Expected Japanese resident fallback in '$jaMention'", jaMention.contains("住人"))
        assertFalse("Unexpected English prefix in '$jaMention'", jaMention.contains("Mention from"))
        val jaCatchUp = ChatIntelligenceFormatter.formatNotificationCatchUp(jaCtx, summary)
        assertTrue("Expected Japanese unread count in '$jaCatchUp'", jaCatchUp.contains("未読 12件"))
        assertTrue("Expected Japanese speaker count in '$jaCatchUp'", jaCatchUp.contains("発言者 3人"))
        assertEquals(
            "今向かっています！",
            ChatIntelligenceFormatter.formatSmartReply(jaCtx, SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL)),
        )

        // German
        val deTp = ChatIntelligenceFormatter.formatBullet(deCtx, tpRegionBullet)
        assertTrue("Expected German teleport prefix in '$deTp'", deTp.startsWith("Ort/TP von Maya (Moonbay):"))
        val deCatchUp = ChatIntelligenceFormatter.formatNotificationCatchUp(deCtx, summary)
        assertTrue("Expected German unread in '$deCatchUp'", deCatchUp.contains("12 ungelesen"))
        assertTrue("Expected German questions in '$deCatchUp'", deCatchUp.contains("2 Fragen"))
        assertEquals(
            "Bin unterwegs!",
            ChatIntelligenceFormatter.formatSmartReply(deCtx, SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL)),
        )

        // Arabic (RTL with BiDi isolate markers U+2068..U+2069 around dynamic names/snippets)
        val arTp = ChatIntelligenceFormatter.formatBullet(arCtx, tpRegionBullet)
        assertTrue("Expected Arabic prefix in '$arTp'", arTp.contains("موقع/انتقال من"))
        assertTrue("Expected FSI/PDI bidi isolation around Maya in '$arTp'", arTp.contains("\u2068Maya\u2069"))
        assertTrue("Expected FSI/PDI bidi isolation around Moonbay in '$arTp'", arTp.contains("\u2068Moonbay\u2069"))
        val arCatchUp = ChatIntelligenceFormatter.formatNotificationCatchUp(arCtx, summary)
        assertTrue("Expected Arabic speakers plural in '$arCatchUp'", arCatchUp.contains("متحدثين"))
        assertTrue("Expected Arabic questions dual in '$arCatchUp'", arCatchUp.contains("سؤالان"))
        assertTrue("Expected bidi-isolated highlight in '$arCatchUp'", arCatchUp.contains("\u2068Kalea are you coming?\u2069"))
        assertEquals(
            "أنا في طريقي!",
            ChatIntelligenceFormatter.formatSmartReply(arCtx, SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL)),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }
}
