package app.linkpoint.viewer.notifications

import app.linkpoint.viewer.host.R as ViewerHostR
import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.BackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationStrings
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadLine
import app.linkpoint.viewer.UnreadSummarySnapshot
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AndroidAutoMessagingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val managedScopes = ArrayList<CoroutineScope>()

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as android.app.Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = context.getSystemService(NotificationManager::class.java)
    }

    private fun compatActionsOf(notification: android.app.Notification): List<NotificationCompat.Action> {
        val count = NotificationCompat.getActionCount(notification)
        return (0 until count).mapNotNull { NotificationCompat.getAction(notification, it) }
    }

    @Test
    fun markAsReadIntentAndActionAreExplicitImmutableAndNonUi() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice")

        val intent = ChatDirectReply.createMarkAsReadIntent(
            context = context,
            target = target,
            notificationId = 2501,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountId,
        )
        assertEquals(ChatDirectReply.ACTION_MARK_AS_READ, intent.action)
        assertEquals(ChatDirectReplyReceiver::class.java.name, intent.component?.className)

        val parsed = ChatDirectReply.parseMarkAsReadIntent(intent)
        assertNotNull(parsed)
        assertEquals(target, parsed!!.target)
        assertEquals(2501, parsed.notificationId)
        assertEquals(ChatSessionScope.ofOrNull("agni", accountId), parsed.sessionScope)

        assertEquals(
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ChatDirectReply.markAsReadPendingIntentFlags(),
        )
        assertNotEquals(
            ChatDirectReply.requestCodeFor(target, 2501),
            ChatDirectReply.markAsReadRequestCodeFor(target, 2501),
        )

        val action = ChatDirectReply.buildMarkAsReadAction(
            context = context,
            target = target,
            notificationId = 2501,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountId,
        )
        assertNotNull(action)
        assertEquals(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ, action!!.semanticAction)
        assertFalse(action.showsUserInterface)
        assertNull(action.remoteInputs)
    }

    @Test
    fun dispatcherMarkAsReadVerifiesScopeAndClearsImAndGroupConversations() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val activeScope = DirectReplySessionScope.ofOrNull("agni", accountId)!!

        val markedIm = mutableListOf<Pair<UUID, UUID?>>()
        val markedGroup = mutableListOf<UUID>()
        val cleared = mutableListOf<MarkAsReadRequest>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { null },
            sendPrivateIm = { _, _, _ -> },
            sendGroupChat = { _, _ -> },
            onReplySent = {},
            onReplyDisconnected = {},
            markImRead = { p, s -> markedIm += (p to s) },
            markGroupRead = { g -> markedGroup += g },
            activeSessionScope = { activeScope },
            onMarkedRead = { cleared += it },
        )

        val staleRequest = MarkAsReadRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            notificationId = 2600,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "aditi",
            accountId = accountId,
        )
        val staleOutcome = dispatcher.dispatchMarkAsRead(staleRequest)
        assertTrue(staleOutcome is MarkAsReadOutcome.StaleSession)
        assertTrue(markedIm.isEmpty())
        assertTrue(cleared.isEmpty())

        val imRequest = staleRequest.copy(gridKey = "agni")
        val imOutcome = dispatcher.dispatchMarkAsRead(imRequest)
        assertTrue(imOutcome is MarkAsReadOutcome.MarkedRead)
        assertEquals(listOf(peerId to sessionId), markedIm)
        assertEquals(listOf(imRequest), cleared)

        val groupRequest = MarkAsReadRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            notificationId = 2601,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountId,
        )
        val groupOutcome = dispatcher.dispatchMarkAsRead(groupRequest)
        assertTrue(groupOutcome is MarkAsReadOutcome.MarkedRead)
        assertEquals(listOf(groupId), markedGroup)
        assertEquals(2, cleared.size)
    }

    @Test
    fun dispatcherBlocksRepliesUnderPrivacyShieldOrRlvaSendImRestriction() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val scope = DirectReplySessionScope.ofOrNull("agni", accountId)!!
        val sent = mutableListOf<String>()
        val blocked = mutableListOf<DirectReplyRequest>()
        var shieldActive = true
        var allowSendIm = true

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { null },
            sendPrivateIm = { _, text, _ -> sent += text },
            sendGroupChat = { _, text -> sent += text },
            onReplySent = {},
            onReplyDisconnected = {},
            activeSessionScope = { scope },
            isPrivacyShieldActive = { shieldActive },
            canSendIm = { allowSendIm },
            onReplyBlocked = { blocked += it },
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "On my way",
            notificationId = 2610,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountId,
        )

        val shieldOutcome = dispatcher.dispatch(request)
        assertTrue(shieldOutcome is DirectReplyOutcome.Blocked)
        assertTrue(sent.isEmpty())
        assertEquals(1, blocked.size)

        shieldActive = false
        allowSendIm = false
        val rlvaOutcome = dispatcher.dispatch(request)
        assertTrue(rlvaOutcome is DirectReplyOutcome.Blocked)
        assertTrue(sent.isEmpty())
        assertEquals(2, blocked.size)

        allowSendIm = true
        val okOutcome = dispatcher.dispatch(request)
        assertTrue(okOutcome is DirectReplyOutcome.Sent)
        assertEquals(listOf("On my way"), sent)
    }

    @Test
    fun postedConversationNotificationIncludesReplyAndMarkAsReadAndSuppressesReplyWhenBlocked() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val scope = ChatSessionScope.ofOrNull("agni", accountId)

        var shieldActive = false
        var allowSendIm = true

        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            sessionScopeProvider = { scope },
            isPrivacyShieldActive = { shieldActive },
            canSendIm = { allowSendIm },
        )

        val imSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = 7100,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Alice",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerId,
                displayName = "Alice",
            ),
            totalUnreadCount = 1,
            inboxLines = listOf("Meet at the dock?"),
            latestLine = "Meet at the dock?",
            latestTimestampMs = 10_000L,
            messages = listOf(UnreadLine(text = "Meet at the dock?", timestampMs = 10_000L, senderName = "Alice")),
            replyPeerId = peerId,
            replySessionId = sessionId,
        )

        // Normal mode: both SEMANTIC_ACTION_REPLY and SEMANTIC_ACTION_MARK_AS_READ are attached.
        poster.postConversation(imSnapshot)
        val normalPosted = shadowOf(notificationManager).getNotification(7100)
        assertNotNull(normalPosted)
        val normalActions = compatActionsOf(normalPosted)
        val replyAction = normalActions.firstOrNull { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY }
        val markReadAction = normalActions.firstOrNull { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ }
        assertNotNull("Expected SEMANTIC_ACTION_REPLY on IM notification", replyAction)
        assertNotNull("Expected SEMANTIC_ACTION_MARK_AS_READ on IM notification", markReadAction)
        assertFalse(replyAction!!.showsUserInterface)
        assertFalse(markReadAction!!.showsUserInterface)

        // Group chat also attaches both actions when allowed.
        val groupSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.groupChatKey(groupId),
            notificationId = 7101,
            baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
            title = "Builders",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.GROUP_CHAT,
                targetId = groupId,
                displayName = "Builders",
            ),
            totalUnreadCount = 1,
            inboxLines = listOf("Bob: Ready?"),
            latestLine = "Bob: Ready?",
            latestTimestampMs = 11_000L,
            messages = listOf(UnreadLine(text = "Ready?", timestampMs = 11_000L, senderName = "Bob")),
        )
        poster.postConversation(groupSnapshot)
        val groupPosted = shadowOf(notificationManager).getNotification(7101)
        assertNotNull(groupPosted)
        val groupActions = compatActionsOf(groupPosted)
        assertTrue(groupActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(groupActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })

        // RLVa @sendim=n suppresses REPLY but retains MARK_AS_READ.
        allowSendIm = false
        poster.postConversation(imSnapshot.copy(notificationId = 7102))
        val rlvaPosted = shadowOf(notificationManager).getNotification(7102)
        assertNotNull(rlvaPosted)
        val rlvaActions = compatActionsOf(rlvaPosted)
        assertFalse(rlvaActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(rlvaActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })

        // Privacy Shield redacts title/body/sender and suppresses REPLY while keeping MARK_AS_READ.
        allowSendIm = true
        shieldActive = true
        poster.postConversation(imSnapshot.copy(notificationId = 7103))
        val shieldPosted = shadowOf(notificationManager).getNotification(7103)
        assertNotNull(shieldPosted)
        val shieldActions = compatActionsOf(shieldPosted)
        assertFalse(shieldActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(shieldActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })
        val shieldStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shieldPosted)
        assertNotNull(shieldStyle)
        val redactedSender = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)
        val redactedBody = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_body)
        assertEquals(redactedSender, shieldStyle!!.conversationTitle?.toString())
        assertEquals(redactedBody, shieldStyle.messages.single().text.toString())
        assertFalse(shieldStyle.messages.single().text.toString().contains("dock"))
    }

    @Test
    fun managerRedactsUnderPrivacyShieldAnonymizesUnderRlvaAndClearsOnMarkAsRead() {
        val posted = mutableListOf<UnreadConversationSnapshot>()
        val cancelled = mutableListOf<Int>()
        val fakePoster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit
            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) {
                posted += snapshot
            }
            override fun postSummary(snapshot: UnreadSummarySnapshot) = Unit
            override fun cancel(notificationId: Int) {
                cancelled += notificationId
            }
        }

        var shieldActive = false
        var canShowNames = false
        var canSendIm = false

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { val _ = managedScopes.add(it) }
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = fakePoster,
            clock = { 50_000L },
            stringsProvider = { BackgroundNotificationStrings() },
            ioDispatcher = Dispatchers.Unconfined,
            isPrivacyShieldActive = { shieldActive },
            canShowNames = { canShowNames },
            canSendIm = { canSendIm },
        )

        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        manager.onIncomingChatEntry(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Secret Resident",
                text = "Private details",
                sessionId = sessionId,
                timestampMs = 50_000L,
            ),
        )

        val rlvaSnapshot = posted.last()
        assertFalse(rlvaSnapshot.title.contains("Secret"))
        assertFalse(rlvaSnapshot.allowReply)
        assertEquals("Private details", rlvaSnapshot.messages.last().text)

        // Marking as read clears the tracked conversation and cancels its notification.
        manager.onDirectReplyMarkedRead(
            MarkAsReadRequest(
                target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = rlvaSnapshot.title),
                notificationId = rlvaSnapshot.notificationId,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            ),
        )
        assertTrue(cancelled.contains(rlvaSnapshot.notificationId))

        // Privacy Shield redacts both sender name and message body.
        shieldActive = true
        canShowNames = true
        canSendIm = true
        val peer2 = UUID.randomUUID()
        manager.onIncomingChatEntry(
            ChatEntry(
                id = 2L,
                kind = ChatKind.IM,
                fromId = peer2,
                fromName = "Alice",
                text = "Top secret coordinates",
                sessionId = peer2,
                timestampMs = 51_000L,
            ),
        )
        val shieldSnapshot = posted.last()
        assertFalse(shieldSnapshot.title.contains("Alice"))
        assertFalse(shieldSnapshot.latestLine.contains("coordinates"))
        assertFalse(shieldSnapshot.allowReply)
    }

    @Test
    fun postDirectReplyBlockedClearsSpinnerAndRedactsTitleUnderPrivacyShield() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        var shieldActive = false

        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = { shieldActive },
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "On my way",
            notificationId = 7110,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        val expectedBlockedText = context.getString(ViewerHostR.string.notif_direct_reply_blocked_text)

        // When Privacy Shield is off (e.g. RLVa @sendim=n), show conversation title and no RemoteInput action.
        poster.postDirectReplyBlocked(request)
        val rlvaPosted = shadowOf(notificationManager).getNotification(7110)
        assertNotNull(rlvaPosted)
        assertEquals(NotificationCompat.CATEGORY_ERROR, rlvaPosted.category)
        assertTrue(rlvaPosted.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue(rlvaPosted.flags and android.app.Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals("Alice", rlvaPosted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        assertEquals(expectedBlockedText, rlvaPosted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertTrue(compatActionsOf(rlvaPosted).none { !it.remoteInputs.isNullOrEmpty() })

        // When Privacy Shield is active, redact the title to prevent leaking the sender name.
        shieldActive = true
        poster.postDirectReplyBlocked(request)
        val shieldPosted = shadowOf(notificationManager).getNotification(7110)
        assertNotNull(shieldPosted)
        assertEquals(NotificationCompat.CATEGORY_ERROR, shieldPosted.category)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldPosted.visibility)
        assertEquals(
            context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender),
            shieldPosted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString(),
        )
        assertEquals(expectedBlockedText, shieldPosted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertTrue(compatActionsOf(shieldPosted).none { !it.remoteInputs.isNullOrEmpty() })
    }

    @Test
    fun postDirectReplySentRedactsContentSuppressesBubblesAndAppliesPrivateVisibilityUnderPrivacyShield() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        var shieldActive = false
        var privacyChecks = 0

        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = {
                privacyChecks++
                shieldActive
            },
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "Meet me at secret parcel 42",
            notificationId = 7112,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        // With Privacy Shield active: redact title, body, sender, suppress bubbles/shortcuts and inline Reply.
        shieldActive = true
        privacyChecks = 0
        poster.postDirectReplySent(request, senderName = "SecretAvatar", timestampMs = 12_000L)
        assertEquals(1, privacyChecks)

        val shieldPosted = shadowOf(notificationManager).getNotification(7112)
        assertNotNull(shieldPosted)
        val redactedSender = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)
        val redactedBody = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_body)
        val selfLabel = context.getString(ViewerHostR.string.notif_direct_reply_you)

        assertEquals(NotificationCompat.CATEGORY_MESSAGE, shieldPosted.category)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldPosted.visibility)
        val shieldExtraTitle = shieldPosted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue(shieldExtraTitle.startsWith(redactedSender))
        assertFalse(shieldExtraTitle.contains("Alice"))
        assertFalse(shieldExtraTitle.contains("SecretAvatar"))
        assertEquals(redactedBody, shieldPosted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertNull(shieldPosted.bubbleMetadata)
        assertNull(shieldPosted.shortcutId)
        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).none { it.id == "conv_im_$peerId" })

        val shieldStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shieldPosted)
        assertNotNull(shieldStyle)
        assertEquals(redactedSender, shieldStyle!!.conversationTitle?.toString())
        assertEquals(1, shieldStyle.messages.size)
        assertEquals(redactedBody, shieldStyle.messages.single().text.toString())
        assertEquals(selfLabel, shieldStyle.messages.single().person?.name?.toString())
        assertFalse(shieldStyle.messages.single().text.toString().contains("secret parcel"))

        val shieldActions = compatActionsOf(shieldPosted)
        assertFalse(shieldActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(shieldActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })

        // With Privacy Shield inactive: keep plaintext title, body, sender, bubble/shortcut, and inline Reply.
        shieldActive = false
        privacyChecks = 0
        poster.postDirectReplySent(request.copy(notificationId = 7113), senderName = "SecretAvatar", timestampMs = 13_000L)
        assertEquals(1, privacyChecks)

        val normalPosted = shadowOf(notificationManager).getNotification(7113)
        assertNotNull(normalPosted)
        assertTrue(
            normalPosted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty().startsWith("Alice"),
        )
        assertEquals("Meet me at secret parcel 42", normalPosted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertEquals("conv_im_$peerId", normalPosted.shortcutId)
        assertNotNull(normalPosted.bubbleMetadata)
        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).any { it.id == "conv_im_$peerId" })

        val normalStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(normalPosted)
        assertNotNull(normalStyle)
        assertEquals("Alice", normalStyle!!.conversationTitle?.toString())
        assertEquals("Meet me at secret parcel 42", normalStyle.messages.single().text.toString())
        assertEquals("SecretAvatar", normalStyle.messages.single().person?.name?.toString())

        val normalActions = compatActionsOf(normalPosted)
        assertTrue(normalActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(normalActions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })
    }

    @Test
    fun shieldActivationCancelsStandalonePlaintextResultsAndRepostsTrackedConversation() {
        var shieldActive = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = { shieldActive },
        )
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            ioDispatcher = Dispatchers.Unconfined,
            isPrivacyShieldActive = { shieldActive },
        )
        val peer = UUID.randomUUID()
        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peer, sessionId = peer, peerName = "Fixture Peer"),
            replyText = "Fixture reply",
            notificationId = 7300,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        try {
            poster.postDirectReplySent(request, "Fixture Self", 10_000L)
            poster.postDirectReplyQueued(request.copy(notificationId = 7301), "Fixture Self", 10_001L, null)
            poster.postDirectReplyDisconnected(request.copy(notificationId = 7302))
            poster.postDirectReplyStaleSession(request.copy(notificationId = 7303))
            poster.postDirectReplyBlocked(request.copy(notificationId = 7304))
            val unrelatedId = 7305
            val unrelated = NotificationCompat.Builder(context, BackgroundNotificationChannel.PRIVATE_IM.channelId)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Unrelated fixture")
                .build()
            notificationManager.notify(unrelatedId, unrelated)
            for (id in 7300..7305) {
                assertNotNull("Fixture notification $id posted before Shield", shadowOf(notificationManager).getNotification(id))
            }
            assertTrue(manager.store.activeConversations().isEmpty())

            // Existing activation returned early for the empty store and leaked these cards.
            shieldActive = true
            manager.onPrivacyShieldStateChanged(true)
            for (id in 7300..7304) {
                assertNull("Standalone unredacted direct result $id must be dismissed", shadowOf(notificationManager).getNotification(id))
            }
            assertNotNull(shadowOf(notificationManager).getNotification(unrelatedId))

            // A live tracked card uses its normal redaction/repost path, never cancellation.
            shieldActive = false
            manager.onIncomingChatEntry(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peer,
                    fromName = "Fixture Peer",
                    text = "Fixture incoming",
                    sessionId = peer,
                    timestampMs = 10_002L,
                ),
            )
            val trackedId = manager.store.activeConversations().single().notificationId
            poster.postDirectReplySent(request.copy(notificationId = trackedId), "Fixture Self", 10_003L)
            shieldActive = true
            manager.onPrivacyShieldStateChanged(true)
            val reposted = shadowOf(notificationManager).getNotification(trackedId)
            assertNotNull(reposted)
            val repostedTitle = reposted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
            assertTrue(repostedTitle.startsWith(context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)))
            assertFalse(repostedTitle.contains("Fixture"))
            assertFalse(reposted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty().contains("Fixture"))
            assertNotNull(shadowOf(notificationManager).getNotification(unrelatedId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postDirectReplyDisconnectedAndStaleSessionRedactTitleAndApplyPrivateVisibilityUnderPrivacyShield() {
        val groupId = UUID.randomUUID()
        var shieldActive = false
        var privacyChecks = 0

        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = {
                privacyChecks++
                shieldActive
            },
        )

        val disconnectedRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Secret Builders"),
            replyText = "On my way",
            notificationId = 7114,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val staleRequest = disconnectedRequest.copy(notificationId = 7115)
        val redactedSender = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)
        val expectedDisconnectedText = context.getString(ViewerHostR.string.notif_direct_reply_disconnected_text)
        val expectedReconnectLabel = context.getString(ViewerHostR.string.notif_direct_reply_disconnected_action)
        val expectedStaleText = context.getString(ViewerHostR.string.notif_direct_reply_session_changed_text)

        // Non-shield parity: plaintext group title preserved.
        privacyChecks = 0
        poster.postDirectReplyDisconnected(disconnectedRequest)
        assertEquals(1, privacyChecks)
        val normalDisconnected = shadowOf(notificationManager).getNotification(7114)
        assertNotNull(normalDisconnected)
        assertEquals(NotificationCompat.CATEGORY_ERROR, normalDisconnected.category)
        assertEquals("Secret Builders", normalDisconnected.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        assertEquals(expectedDisconnectedText, normalDisconnected.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertTrue(compatActionsOf(normalDisconnected).any { it.title?.toString() == expectedReconnectLabel })

        privacyChecks = 0
        poster.postDirectReplyStaleSession(staleRequest)
        assertEquals(1, privacyChecks)
        val normalStale = shadowOf(notificationManager).getNotification(7115)
        assertNotNull(normalStale)
        assertEquals(NotificationCompat.CATEGORY_ERROR, normalStale.category)
        assertEquals("Secret Builders", normalStale.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        assertEquals(expectedStaleText, normalStale.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())

        // Privacy Shield active: redact title and enforce VISIBILITY_PRIVATE while retaining Reconnect action.
        shieldActive = true
        privacyChecks = 0
        poster.postDirectReplyDisconnected(disconnectedRequest)
        assertEquals(1, privacyChecks)
        val shieldDisconnected = shadowOf(notificationManager).getNotification(7114)
        assertNotNull(shieldDisconnected)
        assertEquals(NotificationCompat.CATEGORY_ERROR, shieldDisconnected.category)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldDisconnected.visibility)
        assertEquals(redactedSender, shieldDisconnected.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        assertEquals(expectedDisconnectedText, shieldDisconnected.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertTrue(compatActionsOf(shieldDisconnected).any { it.title?.toString() == expectedReconnectLabel })
        assertTrue(compatActionsOf(shieldDisconnected).none { !it.remoteInputs.isNullOrEmpty() })

        privacyChecks = 0
        poster.postDirectReplyStaleSession(staleRequest)
        assertEquals(1, privacyChecks)
        val shieldStale = shadowOf(notificationManager).getNotification(7115)
        assertNotNull(shieldStale)
        assertEquals(NotificationCompat.CATEGORY_ERROR, shieldStale.category)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldStale.visibility)
        assertEquals(redactedSender, shieldStale.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        assertEquals(expectedStaleText, shieldStale.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertTrue(compatActionsOf(shieldStale).none { !it.remoteInputs.isNullOrEmpty() })
    }

    @Test
    fun managerOnDirectReplyBlockedDelegatesToPoster() {
        val blockedRequests = mutableListOf<DirectReplyRequest>()
        val fakePoster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit
            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) = Unit
            override fun postSummary(snapshot: UnreadSummarySnapshot) = Unit
            override fun cancel(notificationId: Int) = Unit
            override fun postDirectReplyBlocked(request: DirectReplyRequest) {
                blockedRequests += request
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { val _ = managedScopes.add(it) }
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = fakePoster,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = UUID.randomUUID(), sessionId = UUID.randomUUID(), peerName = "Alice"),
            replyText = "Blocked reply",
            notificationId = 7111,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        manager.onDirectReplyBlocked(request)
        assertEquals(listOf(request), blockedRequests)
    }

    @Test
    fun receiverDismissesStaleMarkAsReadNotificationWhenHostIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val staleNotificationId = 7120
        val staleScope = ChatSessionScope.ofOrNull("agni", accountId)

        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            sessionScopeProvider = { staleScope },
        )
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = BackgroundNotificationManager.privateImKey(peerId),
                notificationId = staleNotificationId,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alice",
                deepLink = NotificationDeepLink(
                    destination = NotificationDestination.PRIVATE_IM,
                    targetId = peerId,
                    displayName = "Alice",
                ),
                totalUnreadCount = 1,
                inboxLines = listOf("Are you still online?"),
                latestLine = "Are you still online?",
                latestTimestampMs = 60_000L,
                messages = listOf(UnreadLine(text = "Are you still online?", timestampMs = 60_000L, senderName = "Alice")),
                replyPeerId = peerId,
                replySessionId = sessionId,
            ),
        )
        assertNotNull(
            "Precondition: stale notification should be posted before mark-as-read broadcast",
            shadowOf(notificationManager).getNotification(staleNotificationId),
        )

        val intent = ChatDirectReply.createMarkAsReadIntent(
            context = app,
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            notificationId = staleNotificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountId,
        )
        ChatDirectReplyReceiver().onReceive(app, intent)
        runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

        assertNull(
            "Stale mark-as-read broadcast with null host must cancel the notification",
            shadowOf(notificationManager).getNotification(staleNotificationId),
        )
        assertNull(
            "Handling stale mark-as-read must not initialize ViewerHost",
            app.hostOrNull,
        )
    }

    @Test
    fun receiverDismissesStaleMarkAsReadNotificationWhenSessionScopeMismatchesWithoutTouchingActiveSession() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activeAccountId = UUID.randomUUID()
        val staleAccountId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val staleNotificationId = 7121

        host.prefs.gridKey = "agni"
        setAgentId(host, activeAccountId)
        sessionStateFlow(host).value = ConnectionState.CONNECTED
        assertEquals(ChatSessionScope("agni", activeAccountId), host.activeDirectReplySessionScope())

        // Seed active session unread state and tracked notification for the same peer/session.
        seedUnreadImCount(host, sessionId, count = 1)
        host.backgroundNotifications.onIncomingChatEntry(
            ChatEntry(
                id = 101L,
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Alice",
                text = "Active session message",
                sessionId = sessionId,
                timestampMs = 70_000L,
            ),
        )
        runBlocking { host.backgroundNotifications.awaitPendingIpc() }
        val activeKey = BackgroundNotificationManager.privateImKey(peerId)
        val activeNotificationId = notificationManager.activeNotifications
            .firstOrNull { sbn ->
                sbn.id != staleNotificationId &&
                    (
                        sbn.notification.extras.getString(NotificationCompat.EXTRA_TITLE) == "Alice" ||
                            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(sbn.notification)
                                ?.conversationTitle?.toString() == "Alice"
                        )
            }
            ?.id
        assertNotNull("Precondition: active session notification should be posted", activeNotificationId)

        // Post a separate stale notification from a previous grid/account session.
        val stalePoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            sessionScopeProvider = { ChatSessionScope.ofOrNull("aditi", staleAccountId) },
        )
        stalePoster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = activeKey,
                notificationId = staleNotificationId,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alice",
                deepLink = NotificationDeepLink(
                    destination = NotificationDestination.PRIVATE_IM,
                    targetId = peerId,
                    displayName = "Alice",
                ),
                totalUnreadCount = 1,
                inboxLines = listOf("Old grid message"),
                latestLine = "Old grid message",
                latestTimestampMs = 65_000L,
                messages = listOf(UnreadLine(text = "Old grid message", timestampMs = 65_000L, senderName = "Alice")),
                replyPeerId = peerId,
                replySessionId = sessionId,
            ),
        )
        assertNotNull(
            "Precondition: stale notification should be posted before mark-as-read broadcast",
            shadowOf(notificationManager).getNotification(staleNotificationId),
        )

        val staleIntent = ChatDirectReply.createMarkAsReadIntent(
            context = app,
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            notificationId = staleNotificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "aditi",
            accountId = staleAccountId,
        )
        ChatDirectReplyReceiver().onReceive(app, staleIntent)
        runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

        assertNull(
            "Stale mark-as-read broadcast with mismatched scope must cancel the stale notification",
            shadowOf(notificationManager).getNotification(staleNotificationId),
        )
        assertNotNull(
            "Active session notification must remain intact when stale mark-as-read is dismissed",
            shadowOf(notificationManager).getNotification(activeNotificationId!!),
        )
        assertEquals(
            "Active session unread IM count must remain untouched",
            1,
            host.session.unreadImCounts.value[sessionId],
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionStateFlow(host: ViewerHost): MutableStateFlow<ConnectionState> {
        val field = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        return field.get(host.session) as MutableStateFlow<ConnectionState>
    }

    private fun setAgentId(host: ViewerHost, agentId: UUID?) {
        host.session.javaClass.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(host.session, agentId)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedUnreadImCount(host: ViewerHost, sessionId: UUID, count: Int) {
        val socialField = host.session.javaClass.getDeclaredField("socialState").apply { isAccessible = true }
        val socialState = checkNotNull(socialField.get(host.session))
        val backingField = socialState.javaClass.getDeclaredField("unreadImCountsBacking").apply { isAccessible = true }
        val backing = backingField.get(socialState) as MutableMap<UUID, Int>
        backing[sessionId] = count
        val flowField = socialState.javaClass.getDeclaredField("_unreadImCounts").apply { isAccessible = true }
        val flow = flowField.get(socialState) as MutableStateFlow<Map<UUID, Int>>
        flow.value = LinkedHashMap(backing)
    }
}
