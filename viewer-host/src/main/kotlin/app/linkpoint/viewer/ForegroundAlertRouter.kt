package app.linkpoint.viewer

import app.linkpoint.core.ReconnectRestoreWatermark
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.model.ScriptTeleportRequestEvent
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.viewer.audio.SpokenAlertEvent
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.GroupNotificationPolicyEvaluator
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.LocalWallClockTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin centralized foreground sound router owned by [ViewerHost].
 *
 * Observes live session flows after initial state replay (seeding seen IDs on the first emission
 * without playing historical chimes) and routes every foreground event through
 * [AlertEventClassifier] to [playSound], which enforces [app.linkpoint.viewer.audio.UiSoundPolicy].
 */
class ForegroundAlertRouter(
    private val scope: CoroutineScope,
    private val chat: StateFlow<List<ChatEntry>>,
    private val groupChat: StateFlow<Map<UUID, List<GroupChatEntry>>>,
    private val conferenceChat: StateFlow<Map<UUID, List<ConferenceChatEntry>>>,
    private val offers: StateFlow<List<PendingOffer>>,
    private val dialogs: StateFlow<List<ScriptDialog>>,
    private val scriptPermissions: StateFlow<List<ScriptPermissionPrompt>>,
    private val paymentNotices: StateFlow<List<PaymentNotice>>,
    private val groupNotices: StateFlow<List<GroupNotice>>,
    private val playSound: (
        effect: UiSoundEffect,
        senderId: UUID?,
        respectDoNotDisturb: Boolean,
        bypassSystemDnd: Boolean,
        channel: AlertBackgroundChannel?,
        cooldownBucket: UiSoundCooldownBucket,
    ) -> Unit,
    private val radarPresenceEvents: SharedFlow<RadarPresenceEvent> = MutableSharedFlow(),
    private val shouldPlayRadarPresenceSound: (RadarPresenceEvent) -> Boolean = { false },
    private val keywordMatcherProvider: () -> KeywordAlertMatcher? = { null },
    private val scriptTeleportRequests: SharedFlow<ScriptTeleportRequestEvent> = MutableSharedFlow(),
    private val isGroupMuted: (UUID) -> Boolean = { false },
    private val mcpPendingApprovals: StateFlow<List<McpPendingApproval>> = MutableStateFlow(emptyList()),
    private val isMcpApprovalsEnabled: () -> Boolean = { true },
    private val isInPictureInPictureMode: () -> Boolean = { false },
    private val isPrivacyShieldActive: () -> Boolean = { false },
    private val experiencePermissions: StateFlow<List<ExperiencePermissionPrompt>> = MutableStateFlow(emptyList()),
    private val onSpokenAlert: (SpokenAlertEvent) -> Unit = {},
    private val shouldSpeakRadarPresence: (RadarPresenceEvent) -> Boolean = shouldPlayRadarPresenceSound,
    private val isAppInForeground: () -> Boolean = { true },
    private val isConversationOpenInBubble: (String) -> Boolean = { false },
    private val isVipFriend: (UUID) -> Boolean = { false },
    private val playCompanionSound: (
        accountScope: String,
        effect: UiSoundEffect,
        senderId: UUID?,
        respectDoNotDisturb: Boolean,
        bypassSystemDnd: Boolean,
        channel: AlertBackgroundChannel?,
        cooldownBucket: UiSoundCooldownBucket,
    ) -> Unit = { _, effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
        playSound(effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket)
    },
    private val companionFilterPolicy: CompanionAlertFilterResolver = object : CompanionAlertFilterResolver {
        override fun isDoNotDisturb(accountScope: String): Boolean = false

        override fun mutedIds(accountScope: String): Set<UUID> = emptySet()

        override fun isVipFriend(accountScope: String, senderId: UUID): Boolean = isVipFriend(senderId)

        override fun isGroupMuted(accountScope: String, groupId: UUID, nowMs: Long): Boolean = isGroupMuted(groupId)

        override fun keywordMatcher(accountScope: String): KeywordAlertMatcher? = keywordMatcherProvider()
    },
    private val reconnectRestoreWatermark: StateFlow<ReconnectRestoreWatermark> =
        MutableStateFlow(ReconnectRestoreWatermark.EMPTY),
    private val moneyChangeSoundThresholdProvider: () -> Int = {
        app.linkpoint.viewer.audio.AudioSettings.DEFAULT_MONEY_CHANGE_SOUND_THRESHOLD
    },
    private val isPrimaryDoNotDisturb: () -> Boolean = { false },
    private val groupNotificationRuleProvider: (UUID) -> GroupNotificationRule = { GroupNotificationRule() },
    private val isGroupUntilRelogSnoozed: (UUID) -> Boolean = { false },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val localTimeProvider: (Long) -> LocalWallClockTime = { LocalWallClockTime.fromEpochMs(it) },
    private val selfNameProvider: () -> String? = { null },
    private val resolveWatchlistEntry: (UUID) -> SafetyWatchlistEntry? = { null },
) {
    private val started = AtomicBoolean(false)

    /** Starts collecting all foreground alert flows idempotently. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        observeChat()
        observeGroupChat()
        observeConferenceChat()
        observeOffers()
        observeDialogs()
        observeScriptPermissions()
        observeExperiencePermissions()
        observePaymentNotices()
        observeGroupNotices()
        observeRadarPresence()
        observeMcpPendingApprovals()
        observeScriptTeleportRequests()
    }

    /**
     * Sound callback invoked by [NotificationPresentationCoordinator] when a live notification is
     * presented on screen. Plays [UiSoundEffect.ALERT] for `SIMULATOR_ALERT` and `WEB_LINK` while
     * skipping `GROUP_NOTICE` so live group notices emit a single `GROUP_NOTICE` chime from
     * [observeGroupNotices].
     */
    fun onNotificationPresented(record: NotificationRecord) {
        dispatch(AlertEventClassifier.classifyPresentedNotification(record))
    }

    private fun dispatch(
        classification: AlertClassification?,
        bubbleConversationKey: String? = null,
        companionAccountScope: String? = null,
    ) {
        if (classification == null) return
        if (!isAppInForeground()) {
            if (bubbleConversationKey == null || !isConversationOpenInBubble(bubbleConversationKey)) {
                return
            }
        }
        if (PrivacyShieldPolicy.shouldSuppressAlertSound(classification.soundEffect, isPrivacyShieldActive())) {
            return
        }
        val channel = classification.backgroundChannel.takeIf {
            when (classification.soundEffect) {
                UiSoundEffect.MONEY_INCREASE -> it == AlertBackgroundChannel.LINDEN_SALES
                UiSoundEffect.MONEY_DECREASE -> false
                else -> true
            }
        }
        if (companionAccountScope != null) {
            playCompanionSound(
                companionAccountScope,
                classification.soundEffect,
                classification.senderId,
                classification.respectDoNotDisturb,
                classification.bypassSystemDnd,
                channel,
                classification.cooldownBucket,
            )
        } else {
            playSound(
                classification.soundEffect,
                classification.senderId,
                classification.respectDoNotDisturb,
                classification.bypassSystemDnd,
                channel,
                classification.cooldownBucket,
            )
        }
    }

    private fun observeChat() {
        val _ = scope.launch {
            var lastSoundedChatId = Long.MIN_VALUE
            var firstEmission = true
            chat.collect { entries ->
                if (firstEmission) {
                    firstEmission = false
                    lastSoundedChatId = entries.latestLiveChatId() ?: Long.MIN_VALUE
                    return@collect
                }
                if (entries.isEmpty()) {
                    lastSoundedChatId = Long.MIN_VALUE
                    return@collect
                }
                val restoredMaxChatId = reconnectRestoreWatermark.value.maxChatId
                if (restoredMaxChatId >= 0L && restoredMaxChatId > lastSoundedChatId) {
                    lastSoundedChatId = restoredMaxChatId
                }
                lastSoundedChatId = entries.forEachNewLiveChatEntry(lastSoundedChatId) { entry ->
                    val classification = AlertEventClassifier.classifyChat(
                        entry,
                        keywordMatcher = keywordMatcherProvider(),
                        isVipFriend = isVipFriend,
                    )
                    val bubbleKey = if (entry.kind == ChatKind.IM) {
                        (entry.fromId ?: entry.sessionId)?.let(BackgroundNotificationManager::privateImKey)
                    } else {
                        null
                    }
                    dispatch(classification, bubbleConversationKey = bubbleKey)
                    if (classification != null) {
                        onSpokenAlert(SpokenAlertEvent.Chat(entry = entry, classification = classification))
                    }
                }
            }
        }
    }

    private fun observeGroupChat() {
        val _ = scope.launch {
            val lastSoundedGroupIds = HashMap<UUID, Long>()
            var firstEmission = true
            groupChat.collect { byGroup ->
                if (firstEmission) {
                    firstEmission = false
                    for ((gid, list) in byGroup) {
                        list.latestLiveGroupChatId()?.let { maxId ->
                            lastSoundedGroupIds[gid] = maxId
                        }
                    }
                    return@collect
                }
                if (byGroup.isEmpty()) {
                    lastSoundedGroupIds.clear()
                    return@collect
                }
                val restoredMaxIds = reconnectRestoreWatermark.value.maxGroupChatIds
                val _ = lastSoundedGroupIds.keys.retainAll(byGroup.keys)
                for ((gid, list) in byGroup) {
                    val lastId = maxOf(
                        lastSoundedGroupIds[gid] ?: Long.MIN_VALUE,
                        restoredMaxIds[gid] ?: Long.MIN_VALUE,
                    )
                    val updatedId = list.forEachNewLiveGroupChatEntry(lastId) { entry ->
                        if (!isGroupMuted(gid)) {
                            val nowMs = clock()
                            val keywordMatcher = keywordMatcherProvider()
                            val decision = GroupNotificationPolicyEvaluator.evaluate(
                                text = entry.text,
                                rule = groupNotificationRuleProvider(gid),
                                isUntilRelogSnoozed = isGroupUntilRelogSnoozed(gid),
                                nowMs = nowMs,
                                localTime = localTimeProvider(nowMs),
                                globalKeywordMatcher = keywordMatcher,
                                avatarName = selfNameProvider(),
                            )
                            val classification = AlertEventClassifier.classifyGroupChat(
                                entry = entry,
                                keywordMatcher = keywordMatcher,
                                policyDecision = decision,
                            )
                            dispatch(
                                classification,
                                bubbleConversationKey = BackgroundNotificationManager.groupChatKey(gid),
                            )
                            if (classification != null) {
                                onSpokenAlert(SpokenAlertEvent.GroupChat(entry = entry, classification = classification))
                            }
                        }
                    }
                    if (updatedId != Long.MIN_VALUE) {
                        lastSoundedGroupIds[gid] = updatedId
                    }
                }
            }
        }
    }

    private fun observeConferenceChat() {
        val _ = scope.launch {
            val lastSoundedConferenceIds = HashMap<UUID, Long>()
            var firstEmission = true
            conferenceChat.collect { byConference ->
                if (firstEmission) {
                    firstEmission = false
                    for ((sid, list) in byConference) {
                        list.latestConferenceChatId()?.let { maxId ->
                            lastSoundedConferenceIds[sid] = maxId
                        }
                    }
                    return@collect
                }
                if (byConference.isEmpty()) {
                    lastSoundedConferenceIds.clear()
                    return@collect
                }
                val restoredMaxIds = reconnectRestoreWatermark.value.maxConferenceChatIds
                val _ = lastSoundedConferenceIds.keys.retainAll(byConference.keys)
                for ((sid, list) in byConference) {
                    if (list.isEmpty()) {
                        val _ = lastSoundedConferenceIds.remove(sid)
                        continue
                    }
                    val lastId = maxOf(
                        lastSoundedConferenceIds[sid] ?: Long.MIN_VALUE,
                        restoredMaxIds[sid] ?: Long.MIN_VALUE,
                    )
                    val updatedId = list.forEachNewConferenceChatEntry(lastId) { entry ->
                        val classification = AlertEventClassifier.classifyConferenceChat(entry, keywordMatcher = keywordMatcherProvider())
                        dispatch(
                            classification,
                            bubbleConversationKey = BackgroundNotificationManager.conferenceChatKey(sid),
                        )
                        if (classification != null) {
                            onSpokenAlert(SpokenAlertEvent.ConferenceChat(entry = entry, classification = classification))
                        }
                    }
                    if (updatedId != Long.MIN_VALUE) {
                        lastSoundedConferenceIds[sid] = updatedId
                    }
                }
            }
        }
    }

    private fun observeOffers() {
        val _ = scope.launch {
            var activeOfferIds = emptySet<UUID>()
            var firstEmission = true
            offers.collect { currentOffers ->
                val currentIds = currentOffers.mapTo(HashSet()) { it.id }
                if (firstEmission) {
                    firstEmission = false
                    activeOfferIds = currentIds
                    return@collect
                }
                if (currentOffers.isEmpty()) {
                    activeOfferIds = emptySet()
                    return@collect
                }
                for (offer in currentOffers) {
                    if (offer.id !in activeOfferIds) {
                        dispatch(AlertEventClassifier.classifyOffer(offer))
                    }
                }
                activeOfferIds = currentIds
            }
        }
    }

    private fun observeDialogs() {
        val _ = scope.launch {
            var activeDialogKeys = emptySet<String>()
            var firstEmission = true
            dialogs.collect { currentDialogs ->
                val currentKeys = currentDialogs.mapTo(HashSet()) { dialogKey(it) }
                if (firstEmission) {
                    firstEmission = false
                    activeDialogKeys = currentKeys
                    return@collect
                }
                if (currentDialogs.isEmpty()) {
                    activeDialogKeys = emptySet()
                    return@collect
                }
                for (dialog in currentDialogs) {
                    if (dialogKey(dialog) !in activeDialogKeys) {
                        val classification = AlertEventClassifier.classifyDialog(dialog)
                        dispatch(classification)
                        onSpokenAlert(SpokenAlertEvent.ScriptDialogAlert(dialog = dialog, classification = classification))
                    }
                }
                activeDialogKeys = currentKeys
            }
        }
    }

    private fun observeScriptPermissions() {
        val _ = scope.launch {
            var activePermissionKeys = emptySet<String>()
            var firstEmission = true
            scriptPermissions.collect { prompts ->
                val currentKeys = prompts.mapTo(HashSet()) { permissionKey(it) }
                if (firstEmission) {
                    firstEmission = false
                    activePermissionKeys = currentKeys
                    return@collect
                }
                if (prompts.isEmpty()) {
                    activePermissionKeys = emptySet()
                    return@collect
                }
                for (prompt in prompts) {
                    if (permissionKey(prompt) !in activePermissionKeys) {
                        dispatch(AlertEventClassifier.classifyScriptPermission(prompt))
                    }
                }
                activePermissionKeys = currentKeys
            }
        }
    }

    private fun observeExperiencePermissions() {
        val _ = scope.launch {
            var activeExperienceIds = emptySet<UUID>()
            var firstEmission = true
            experiencePermissions.collect { prompts ->
                val currentIds = prompts.mapTo(HashSet()) { it.experienceId }
                if (firstEmission) {
                    firstEmission = false
                    activeExperienceIds = currentIds
                    return@collect
                }
                if (prompts.isEmpty()) {
                    activeExperienceIds = emptySet()
                    return@collect
                }
                for (prompt in prompts) {
                    if (prompt.experienceId !in activeExperienceIds) {
                        dispatch(AlertEventClassifier.classifyExperiencePermission(prompt))
                    }
                }
                activeExperienceIds = currentIds
            }
        }
    }

    private fun observePaymentNotices() {
        val _ = scope.launch {
            val seenReceivedIds = HashSet<Long>()
            val seenConfirmedIds = HashSet<Long>()
            var firstEmission = true
            paymentNotices.collect { notices ->
                if (firstEmission) {
                    firstEmission = false
                    for (notice in notices) {
                        when (notice.status) {
                            PaymentStatus.RECEIVED -> {
                                val _ = seenReceivedIds.add(notice.id)
                            }

                            PaymentStatus.CONFIRMED -> {
                                val _ = seenConfirmedIds.add(notice.id)
                            }

                            PaymentStatus.SENT,
                            PaymentStatus.FAILED,
                            -> Unit
                        }
                    }
                    return@collect
                }
                if (notices.isEmpty()) {
                    seenReceivedIds.clear()
                    seenConfirmedIds.clear()
                    return@collect
                }
                for (notice in notices) {
                    val isNew = when (notice.status) {
                        PaymentStatus.RECEIVED -> seenReceivedIds.add(notice.id)
                        PaymentStatus.CONFIRMED -> seenConfirmedIds.add(notice.id)
                        PaymentStatus.SENT, PaymentStatus.FAILED -> false
                    }
                    if (isNew) {
                        dispatch(
                            AlertEventClassifier.classifyPaymentNotice(
                                notice = notice,
                                moneyChangeThreshold = moneyChangeSoundThresholdProvider(),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun observeGroupNotices() {
        val _ = scope.launch {
            val seenNoticeIds = HashSet<UUID>()
            var firstEmission = true
            groupNotices.collect { notices ->
                if (firstEmission) {
                    firstEmission = false
                    for (notice in notices) {
                        val _ = seenNoticeIds.add(notice.id)
                    }
                    return@collect
                }
                if (notices.isEmpty()) {
                    seenNoticeIds.clear()
                    return@collect
                }
                val restoredNoticeIds = reconnectRestoreWatermark.value.restoredNoticeIds
                if (restoredNoticeIds.isNotEmpty()) {
                    val _ = seenNoticeIds.addAll(restoredNoticeIds)
                }
                for (notice in notices) {
                    if (seenNoticeIds.add(notice.id)) {
                        if (isGroupMuted(notice.groupId)) continue
                        val nowMs = clock()
                        val keywordMatcher = keywordMatcherProvider()
                        val decision = GroupNotificationPolicyEvaluator.evaluate(
                            text = "${notice.subject} ${notice.body}".trim(),
                            rule = groupNotificationRuleProvider(notice.groupId),
                            isUntilRelogSnoozed = isGroupUntilRelogSnoozed(notice.groupId),
                            nowMs = nowMs,
                            localTime = localTimeProvider(nowMs),
                            globalKeywordMatcher = keywordMatcher,
                            avatarName = selfNameProvider(),
                        )
                        val classification = AlertEventClassifier.classifyGroupNotice(
                            notice = notice,
                            keywordMatcher = keywordMatcher,
                            policyDecision = decision,
                        )
                        dispatch(
                            classification,
                            bubbleConversationKey = BackgroundNotificationManager.groupChatKey(notice.groupId),
                        )
                    }
                }
            }
        }
    }

    private fun observeRadarPresence() {
        val _ = scope.launch {
            radarPresenceEvents.collect { event ->
                val playChime = shouldPlayRadarPresenceSound(event)
                val speak = shouldSpeakRadarPresence(event)
                if (playChime || speak) {
                    val watchlistEntry = resolveWatchlistEntry(event.avatarId)
                    val matchedWatchlist = watchlistEntry?.takeIf {
                        RadarAlertFormatter.isWatchlistAlertTrigger(event, it)
                    }
                    val classification = AlertEventClassifier.classifyRadarPresence(
                        event = event,
                        watchlistEntry = matchedWatchlist,
                    )
                    if (playChime) {
                        dispatch(classification)
                    }
                    if (speak) {
                        onSpokenAlert(
                            SpokenAlertEvent.RadarPresence(
                                event = event,
                                classification = classification,
                                watchlistTier = matchedWatchlist?.tier,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun observeMcpPendingApprovals() {
        val _ = scope.launch {
            var activeApprovalIds = emptySet<String>()
            var firstEmission = true
            mcpPendingApprovals.collect { approvals ->
                val currentIds = approvals.mapTo(HashSet()) { it.id }
                if (firstEmission) {
                    firstEmission = false
                    activeApprovalIds = currentIds
                    return@collect
                }
                if (approvals.isEmpty()) {
                    activeApprovalIds = emptySet()
                    return@collect
                }
                for (approval in approvals) {
                    if (approval.id !in activeApprovalIds && isMcpApprovalsEnabled() && !isInPictureInPictureMode()) {
                        dispatch(AlertEventClassifier.classifyMcpApproval(approval))
                    }
                }
                activeApprovalIds = currentIds
            }
        }
    }

    private fun observeScriptTeleportRequests() {
        val _ = scope.launch {
            scriptTeleportRequests.collect { request ->
                dispatch(AlertEventClassifier.classifyScriptTeleportRequest(request))
            }
        }
    }

    /**
     * Routes a live IM received on a headless companion alt session through [AlertEventClassifier]
     * using an account-scoped conversation key so companion alerts never collide with the primary session.
     */
    fun onCompanionIncomingIm(
        accountScope: String,
        entry: ChatEntry,
    ) {
        if (entry.isHistorical) return
        val senderId = entry.fromId
        if (senderId != null && senderId in companionFilterPolicy.mutedIds(accountScope)) return
        val isCompanionVipFriend: (UUID) -> Boolean = { companionFilterPolicy.isVipFriend(accountScope, it) }
        val classification = AlertEventClassifier.classifyChat(
            entry,
            keywordMatcher = companionFilterPolicy.keywordMatcher(accountScope),
            isVipFriend = isCompanionVipFriend,
        ) ?: return
        if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
        val targetId = entry.fromId ?: entry.sessionId
        val convoKey = if (targetId != null) {
            BackgroundNotificationManager.companionImKey(accountScope, targetId)
        } else {
            BackgroundNotificationManager.companionImNameKey(accountScope, entry.fromName)
        }
        dispatch(
            classification,
            bubbleConversationKey = convoKey,
            companionAccountScope = accountScope,
        )
        onSpokenAlert(
            SpokenAlertEvent.Chat(
                entry = entry,
                classification = classification,
                accountScope = accountScope,
            ),
        )
    }

    /** Routes a live inventory offer received on a headless companion alt session. */
    fun onCompanionInventoryOffer(
        accountScope: String,
        offer: PendingOffer.InventoryOffer,
    ) {
        val classification = AlertEventClassifier.classifyOffer(offer)
        if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
        val senderId = classification.senderId
        if (senderId != null && senderId in companionFilterPolicy.mutedIds(accountScope)) return
        dispatch(
            classification,
            bubbleConversationKey = BackgroundNotificationManager.companionInventoryOfferKey(accountScope),
            companionAccountScope = accountScope,
        )
    }

    /** Routes a live payment notice received on a headless companion alt session. */
    fun onCompanionPaymentNotice(
        accountScope: String,
        notice: PaymentNotice,
    ) {
        if (notice.status != PaymentStatus.RECEIVED && notice.status != PaymentStatus.CONFIRMED) return
        val classification = AlertEventClassifier.classifyPaymentNotice(
            notice = notice,
            moneyChangeThreshold = moneyChangeSoundThresholdProvider(),
        ) ?: return
        if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
        val senderId = classification.senderId
        if (senderId != null && senderId in companionFilterPolicy.mutedIds(accountScope)) return
        dispatch(
            classification,
            bubbleConversationKey = BackgroundNotificationManager.companionPaymentKey(accountScope),
            companionAccountScope = accountScope,
        )
    }

    /** Routes a live group notice received on a headless companion alt session. */
    fun onCompanionGroupNotice(
        accountScope: String,
        notice: GroupNotice,
    ) {
        val nowMs = clock()
        if (companionFilterPolicy.isGroupMuted(accountScope, notice.groupId, nowMs)) return
        val mutedIds = companionFilterPolicy.mutedIds(accountScope)
        if (notice.groupId in mutedIds) return
        val keywordMatcher = companionFilterPolicy.keywordMatcher(accountScope)
        val decision = GroupNotificationPolicyEvaluator.evaluate(
            text = "${notice.subject} ${notice.body}".trim(),
            rule = companionFilterPolicy.groupNotificationRule(accountScope, notice.groupId, nowMs),
            isUntilRelogSnoozed = companionFilterPolicy.isGroupUntilRelogSnoozed(accountScope, notice.groupId),
            nowMs = nowMs,
            localTime = localTimeProvider(nowMs),
            globalKeywordMatcher = keywordMatcher,
            avatarName = companionFilterPolicy.avatarName(accountScope),
        )
        val classification = AlertEventClassifier.classifyGroupNotice(
            notice = notice,
            keywordMatcher = keywordMatcher,
            policyDecision = decision,
        ) ?: return
        if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
        val senderId = classification.senderId
        if (senderId != null && senderId in mutedIds) return
        dispatch(
            classification,
            bubbleConversationKey = BackgroundNotificationManager.companionGroupNoticeKey(accountScope, notice.groupId),
            companionAccountScope = accountScope,
        )
    }

    /** Routes a companion alt disconnect (auto-reconnect stopped) alert. */
    fun onCompanionDisconnectAlert(accountScope: String) {
        if (isPrivacyShieldActive()) return
        val classification = AlertEventClassifier.classifyCompanionDisconnect()
        if (classification.respectDoNotDisturb &&
            (isPrimaryDoNotDisturb() || companionFilterPolicy.isDoNotDisturb(accountScope))
        ) {
            return
        }
        dispatch(
            classification,
            bubbleConversationKey = BackgroundNotificationManager.companionStatusKey(accountScope),
            companionAccountScope = accountScope,
        )
    }

    companion object {
        fun dialogKey(dialog: ScriptDialog): String = "dlg:${dialog.objectId}:${dialog.channel}:${dialog.receivedAt}"

        fun permissionKey(prompt: ScriptPermissionPrompt): String = "perm:${prompt.taskId}:${prompt.itemId}:${prompt.questions}:${prompt.receivedAt}"
    }
}
