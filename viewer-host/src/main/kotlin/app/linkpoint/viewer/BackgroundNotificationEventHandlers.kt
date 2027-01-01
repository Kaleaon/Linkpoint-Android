package app.linkpoint.viewer

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionGroupNoticeKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionImKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionImNameKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionInventoryOfferKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionPaymentKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionPrefix
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.companionStatusKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.conferenceChatKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatGroupNoticeLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatOfferLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatPaymentNoticeLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.groupChatKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.groupNoticeKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.offerAlertKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.prefixCompanionTitle
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.privateImKey
import app.linkpoint.viewer.data.*
import java.util.UUID

internal fun BackgroundNotificationManager.onIncomingChatEntryImpl(entry: ChatEntry) {
    if (appInForeground.value) return
    val senderId = entry.fromId
    val isVipIm = entry.kind == ChatKind.IM && senderId != null && isVipFriend(senderId)
    if (session.doNotDisturb.value && !isVipIm) return
    if (senderId != null && senderId in mutedIdsProvider()) return
    val classification = AlertEventClassifier.classifyChat(
        entry,
        keywordMatcher = keywordMatcherProvider(),
        isVipFriend = isVipFriend,
    ) ?: return
    val isKeywordMatch = classification.backgroundChannel == AlertBackgroundChannel.KEYWORD_ALERTS
    val deliveryChannel = classification.backgroundChannel.toNotificationChannel()
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val fromSelf = session.selfId != null && entry.fromId == session.selfId
    when (entry.kind) {
        ChatKind.IM -> {
            if (!shouldAllowIncomingImNotification(entry.fromId ?: entry.sessionId, entry.fromName, canReceiveIm)) return
            if (isVipIm) {
                if (!isKeywordMatch && !notifyVipFriendIm.value) return
            } else {
                if (!isKeywordMatch && !notifyPrivateIm.value) return
            }
            val effectiveDeliveryChannel = if (isVipIm) {
                BackgroundNotificationChannel.VIP_FRIEND_IM
            } else {
                deliveryChannel
            }
            val targetId = entry.fromId ?: entry.sessionId
            val rawSenderName = entry.fromName.ifBlank {
                targetId?.let { session.knownName(it) } ?: strings.fallbackResident
            }
            val visibleSenderName = when {
                privacyShieldActive -> strings.redactedChatSender
                showNames || fromSelf -> rawSenderName
                else -> strings.fallbackResident
            }
            val visibleText = if (privacyShieldActive) strings.redactedChatBody else entry.text
            val convoKey = targetId?.let { privateImKey(it) } ?: "im:name:${rawSenderName.lowercase()}"
            val isOpenInBubble = isConversationOpenInBubble(convoKey)
            val baseChannel = if (isVipIm) {
                BackgroundNotificationChannel.VIP_FRIEND_IM
            } else {
                BackgroundNotificationChannel.PRIVATE_IM
            }
            val snapshot = store.appendMessage(
                conversationKey = convoKey,
                baseChannel = baseChannel,
                deliveryChannel = effectiveDeliveryChannel,
                title = visibleSenderName,
                lineText = visibleText,
                timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
                deepLink = NotificationDeepLink(
                    destination = NotificationDestination.PRIVATE_IM,
                    targetId = targetId,
                    displayName = visibleSenderName,
                ),
                senderName = visibleSenderName,
                replyPeerId = entry.fromId,
                replySessionId = entry.sessionId,
                countAsUnread = !isOpenInBubble,
                accountScope = activeAccountScopeProvider(),
            ) ?: return
            val replyAllowed = !privacyShieldActive && canSendIm(targetId)
            val postSnapshot = snapshot.copy(
                suppressBubbleNotification = isOpenInBubble || snapshot.suppressBubbleNotification,
                allowReply = replyAllowed,
            )
            postIncomingConversation(
                snapshot = postSnapshot,
                bypassCooldown = isKeywordMatch || isVipIm,
                suppressForOpenBubble = isOpenInBubble,
            )
            syncSummary()
        }

        ChatKind.OBJECT_IM -> {
            if (!isKeywordMatch && !notifyPrivateIm.value) return
            val rawObjectName = entry.fromName.ifBlank { strings.fallbackScriptedObject }
            val visibleObjectName = if (privacyShieldActive) strings.redactedNotificationTitle else rawObjectName
            val visibleText = if (privacyShieldActive) strings.redactedNotificationBody else entry.text
            val targetId = entry.fromId ?: entry.sessionId
            val convoKey = targetId?.let { "obj_im:$it" } ?: "obj_im:name:${rawObjectName.lowercase()}"
            val snapshot = store.appendMessage(
                conversationKey = convoKey,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                deliveryChannel = deliveryChannel,
                title = visibleObjectName,
                lineText = visibleText,
                timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
                deepLink = NotificationDeepLink(
                    destination = NotificationDestination.LOCAL_CHAT,
                    targetId = targetId,
                    displayName = visibleObjectName,
                ),
                accountScope = activeAccountScopeProvider(),
            ) ?: return
            postIncomingConversation(snapshot.copy(allowReply = false), bypassCooldown = isKeywordMatch)
            syncSummary()
        }

        ChatKind.LOCAL -> {
            if (!isKeywordMatch && !notifyLocalChat.value) return
            val rawSenderName = entry.fromName.ifBlank { strings.fallbackNearby }
            val visibleSenderName = when {
                privacyShieldActive -> strings.redactedChatSender
                showNames || fromSelf -> rawSenderName
                else -> strings.fallbackResident
            }
            val visibleTitle = if (privacyShieldActive) strings.redactedChatSender else strings.localChatTitle
            val visibleLine = if (privacyShieldActive) {
                strings.redactedChatBody
            } else {
                "$visibleSenderName: ${entry.text}"
            }
            val snapshot = store.appendMessage(
                conversationKey = NotificationIdAllocator.KEY_LOCAL_CHAT,
                baseChannel = BackgroundNotificationChannel.LOCAL_CHAT,
                deliveryChannel = deliveryChannel,
                title = visibleTitle,
                lineText = visibleLine,
                timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
                deepLink = NotificationDeepLink(
                    destination = NotificationDestination.LOCAL_CHAT,
                    displayName = visibleTitle,
                ),
                accountScope = activeAccountScopeProvider(),
            ) ?: return
            postIncomingConversation(snapshot.copy(allowReply = false), bypassCooldown = isKeywordMatch)
            syncSummary()
        }

        ChatKind.SYSTEM -> Unit
    }
}

internal fun BackgroundNotificationManager.onIncomingConferenceMessageImpl(sessionId: UUID, title: String, entry: ConferenceChatEntry) {
    if (appInForeground.value || session.doNotDisturb.value) return
    val senderId = entry.fromId
    if (senderId != null && senderId in mutedIdsProvider()) return
    if (!shouldAllowIncomingGroupOrConferenceNotification(sessionId, senderId, entry.fromName, canReceiveIm)) return
    val classification = AlertEventClassifier.classifyConferenceChat(entry, keywordMatcher = keywordMatcherProvider()) ?: return
    val isKeywordMatch = classification.backgroundChannel == AlertBackgroundChannel.KEYWORD_ALERTS
    if (!isKeywordMatch && !notifyPrivateIm.value) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val fromSelf = session.selfId != null && entry.fromId == session.selfId
    val cleanTitle = when {
        privacyShieldActive -> strings.redactedChatSender
        showNames -> title.ifBlank { strings.fallbackConference }
        else -> strings.fallbackConference
    }
    val sender = when {
        privacyShieldActive -> strings.redactedChatSender
        showNames || fromSelf -> entry.fromName.ifBlank { strings.fallbackResident }
        else -> strings.fallbackResident
    }
    val visibleText = if (privacyShieldActive) strings.redactedChatBody else entry.text
    val convoKey = conferenceChatKey(sessionId)
    val isOpenInBubble = isConversationOpenInBubble(convoKey)
    val snapshot = store.appendMessage(
        conversationKey = convoKey,
        baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
        deliveryChannel = classification.backgroundChannel.toNotificationChannel(),
        title = cleanTitle,
        lineText = visibleText,
        timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.CONFERENCE_CHAT,
            targetId = sessionId,
            displayName = cleanTitle,
        ),
        senderName = sender,
        countAsUnread = !isOpenInBubble,
        accountScope = activeAccountScopeProvider(),
    ) ?: return
    val replyAllowed = !privacyShieldActive && canSendIm(sessionId)
    val postSnapshot = snapshot.copy(
        suppressBubbleNotification = isOpenInBubble || snapshot.suppressBubbleNotification,
        allowReply = replyAllowed,
    )
    postIncomingConversation(
        snapshot = postSnapshot,
        bypassCooldown = isKeywordMatch,
        suppressForOpenBubble = isOpenInBubble,
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onIncomingGroupMessageImpl(groupId: UUID, groupName: String, entry: GroupChatEntry) {
    val nowMs = clock()
    flushPendingGroupDigests(nowMs)
    if (appInForeground.value || session.doNotDisturb.value) return
    if (isGroupMuted(groupId)) return
    val senderId = entry.fromId
    if (senderId != null && senderId in mutedIdsProvider()) return
    if (!shouldAllowIncomingGroupOrConferenceNotification(groupId, senderId, entry.fromName, canReceiveIm)) return
    if (entry.outgoing || entry.isHistorical) return
    val rule = groupNotificationRuleProvider(groupId)
    val keywordMatcher = keywordMatcherProvider()
    val policyDecision = GroupNotificationPolicyEvaluator.evaluate(
        text = entry.text,
        rule = rule,
        isUntilRelogSnoozed = isGroupUntilRelogSnoozed(groupId),
        nowMs = nowMs,
        localTime = localTimeProvider(nowMs),
        globalKeywordMatcher = keywordMatcher,
        avatarName = selfNameProvider(),
    )
    if (!policyDecision.shouldAlertImmediately && !policyDecision.shouldQueueDigest) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val fromSelf = session.selfId != null && entry.fromId == session.selfId
    val cleanGroup = if (privacyShieldActive) {
        strings.redactedChatSender
    } else {
        groupName.ifBlank { strings.fallbackGroup }
    }
    val sender = when {
        privacyShieldActive -> strings.redactedChatSender
        showNames || fromSelf -> entry.fromName.ifBlank { strings.fallbackMember }
        else -> strings.fallbackMember
    }
    val visibleText = if (privacyShieldActive) strings.redactedChatBody else entry.text
    val convoKey = groupChatKey(groupId)
    val isOpenInBubble = isConversationOpenInBubble(convoKey)
    val replyAllowed = !privacyShieldActive && canSendIm(groupId)
    val timestampMs = entry.timestampMs.takeIf { it > 0L } ?: nowMs
    val deepLink = NotificationDeepLink(
        destination = NotificationDestination.GROUP_CHAT,
        targetId = groupId,
        displayName = cleanGroup,
    )
    if (policyDecision.shouldQueueDigest) {
        if (!notifyGroupChat.value) return
        enqueueGroupDigestEntry(
            entry = BackgroundNotificationManager.PendingGroupDigestEntry(
                groupId = groupId,
                cleanGroup = cleanGroup,
                senderName = sender,
                lineText = visibleText,
                timestampMs = timestampMs,
                deepLink = deepLink,
                allowReply = replyAllowed,
                isOpenInBubble = isOpenInBubble,
            ),
            rule = rule,
            nowMs = nowMs,
        )
        return
    }
    val classification = AlertEventClassifier.classifyGroupChat(
        entry = entry,
        keywordMatcher = keywordMatcher,
        policyDecision = policyDecision,
    ) ?: return
    val isKeywordMatch = classification.backgroundChannel == AlertBackgroundChannel.KEYWORD_ALERTS
    if (!isKeywordMatch && !notifyGroupChat.value) return
    val snapshot = store.appendMessage(
        conversationKey = convoKey,
        baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
        deliveryChannel = classification.backgroundChannel.toNotificationChannel(),
        title = cleanGroup,
        lineText = visibleText,
        timestampMs = timestampMs,
        deepLink = deepLink,
        senderName = sender,
        countAsUnread = !isOpenInBubble,
        accountScope = activeAccountScopeProvider(),
    ) ?: return
    val postSnapshot = snapshot.copy(
        suppressBubbleNotification = isOpenInBubble || snapshot.suppressBubbleNotification,
        allowReply = replyAllowed,
    )
    postIncomingConversation(
        snapshot = postSnapshot,
        bypassCooldown = isKeywordMatch,
        suppressForOpenBubble = isOpenInBubble,
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onIncomingGroupNoticeImpl(notice: GroupNotice) {
    val nowMs = clock()
    flushPendingGroupDigests(nowMs)
    if (appInForeground.value || session.doNotDisturb.value) return
    if (isGroupMuted(notice.groupId)) return
    if (notice.groupId in mutedIdsProvider()) return
    val rule = groupNotificationRuleProvider(notice.groupId)
    val keywordMatcher = keywordMatcherProvider()
    val policyDecision = GroupNotificationPolicyEvaluator.evaluate(
        text = "${notice.subject} ${notice.body}".trim(),
        rule = rule,
        isUntilRelogSnoozed = isGroupUntilRelogSnoozed(notice.groupId),
        nowMs = nowMs,
        localTime = localTimeProvider(nowMs),
        globalKeywordMatcher = keywordMatcher,
        avatarName = selfNameProvider(),
    )
    if (!policyDecision.shouldAlertImmediately && !policyDecision.shouldQueueDigest) return
    if (!policyDecision.isCritical && !notifyGroupChat.value) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val rawGroup = notice.groupName.trim().takeIf { it.isNotEmpty() && it != "—" }
        ?: session.groups.value.firstOrNull { it.id == notice.groupId }?.name?.trim()?.takeIf { it.isNotEmpty() }
        ?: strings.fallbackGroup
    val cleanGroup = if (privacyShieldActive) strings.redactedNotificationTitle else rawGroup
    val sender = when {
        privacyShieldActive -> strings.redactedNotificationTitle
        showNames -> notice.senderName.trim().ifBlank { rawGroup }
        else -> strings.fallbackMember
    }
    val noticeBody = if (privacyShieldActive) {
        strings.redactedNotificationBody
    } else {
        formatGroupNoticeLine(notice, strings)
    }
    val convoKey = groupChatKey(notice.groupId)
    val isOpenInBubble = isConversationOpenInBubble(convoKey)
    val timestampMs = notice.timestampMs.takeIf { it > 0L } ?: nowMs
    val deepLink = NotificationDeepLink(
        destination = NotificationDestination.GROUP_CHAT,
        targetId = notice.groupId,
        displayName = cleanGroup,
        showNotices = true,
    )
    val lineText = if (privacyShieldActive) noticeBody else "$sender: $noticeBody"
    val allowReply = !privacyShieldActive && canSendIm(notice.groupId)
    if (policyDecision.shouldQueueDigest) {
        enqueueGroupDigestEntry(
            entry = BackgroundNotificationManager.PendingGroupDigestEntry(
                groupId = notice.groupId,
                cleanGroup = cleanGroup,
                senderName = null,
                lineText = lineText,
                timestampMs = timestampMs,
                deepLink = deepLink,
                entryKey = groupNoticeKey(notice),
                allowReply = allowReply,
                isOpenInBubble = isOpenInBubble,
            ),
            rule = rule,
            nowMs = nowMs,
        )
        return
    }
    val classification = AlertEventClassifier.classifyGroupNotice(
        notice = notice,
        keywordMatcher = keywordMatcher,
        policyDecision = policyDecision,
    ) ?: return
    val isCritical = classification.backgroundChannel == AlertBackgroundChannel.KEYWORD_ALERTS
    val snapshot = store.appendMessage(
        conversationKey = convoKey,
        baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
        deliveryChannel = classification.backgroundChannel.toNotificationChannel(),
        title = cleanGroup,
        lineText = lineText,
        timestampMs = timestampMs,
        deepLink = deepLink,
        entryKey = groupNoticeKey(notice),
        countAsUnread = !isOpenInBubble,
        accountScope = activeAccountScopeProvider(),
    ) ?: return
    val postSnapshot = snapshot.copy(
        suppressBubbleNotification = isOpenInBubble || snapshot.suppressBubbleNotification,
        allowReply = allowReply,
    )
    postIncomingConversation(
        snapshot = postSnapshot,
        bypassCooldown = isCritical,
        suppressForOpenBubble = isOpenInBubble,
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onNewInventoryOfferImpl(alertKey: String, summaryLine: String, timestampMs: Long = clock()) {
    val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
    if (!newlySeen) return
    if (appInForeground.value || session.doNotDisturb.value || !notifyInventoryOffers.value) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val title = if (privacyShieldActive) strings.redactedNotificationTitle else strings.inventoryOffersTitle
    val line = if (privacyShieldActive) strings.redactedNotificationBody else summaryLine
    val snapshot = store.appendMessage(
        conversationKey = NotificationIdAllocator.KEY_INVENTORY_OFFERS,
        baseChannel = BackgroundNotificationChannel.INVENTORY_OFFERS,
        title = title,
        lineText = line,
        timestampMs = timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.WORLD_ALERTS,
            displayName = title,
        ),
        entryKey = alertKey,
        accountScope = activeAccountScopeProvider(),
    ) ?: return
    postIncomingConversation(snapshot)
    syncSummary()
}

internal fun BackgroundNotificationManager.onNewWorldAlertImpl(alertKey: String, summaryLine: String, timestampMs: Long = clock()) {
    val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
    if (!newlySeen) return
    if (appInForeground.value || session.doNotDisturb.value || !notifyWorldAlerts.value) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val title = if (privacyShieldActive) strings.redactedNotificationTitle else strings.worldAlertsTitle
    val line = if (privacyShieldActive) strings.redactedNotificationBody else summaryLine
    val snapshot = store.appendMessage(
        conversationKey = NotificationIdAllocator.KEY_WORLD_ALERTS,
        baseChannel = BackgroundNotificationChannel.WORLD_ALERTS,
        title = title,
        lineText = line,
        timestampMs = timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.WORLD_ALERTS,
            displayName = title,
        ),
        entryKey = alertKey,
        accountScope = activeAccountScopeProvider(),
    ) ?: return
    postIncomingConversation(snapshot)
    syncSummary()
}

internal fun BackgroundNotificationManager.onRadarPresenceAlertImpl(alertKey: String, summaryLine: String, timestampMs: Long = clock()) {
    val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
    if (!newlySeen) return
    if (appInForeground.value || session.doNotDisturb.value || !notifyRadarAlerts.value) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val title = if (privacyShieldActive) strings.redactedNotificationTitle else strings.radarAlertsTitle
    val line = if (privacyShieldActive) strings.redactedNotificationBody else summaryLine
    val snapshot = store.appendMessage(
        conversationKey = NotificationIdAllocator.KEY_RADAR_ALERTS,
        baseChannel = BackgroundNotificationChannel.RADAR_ALERTS,
        title = title,
        lineText = line,
        timestampMs = timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.LOCAL_CHAT,
            displayName = title,
        ),
        entryKey = alertKey,
        accountScope = activeAccountScopeProvider(),
    ) ?: return
    postIncomingConversation(snapshot)
    syncSummary()
}

internal fun BackgroundNotificationManager.onCompanionIncomingImImpl(
    accountScope: String,
    companionResidentName: String,
    entry: ChatEntry,
) {
    if (appInForeground.value || entry.isHistorical) return
    val senderId = entry.fromId
    val isCompanionVipFriend: (UUID) -> Boolean = { companionFilterPolicy.isVipFriend(accountScope, it) }
    val isVipIm = entry.kind == ChatKind.IM && senderId != null && isCompanionVipFriend(senderId)
    if (companionFilterPolicy.isDoNotDisturb(accountScope) && !isVipIm) return
    if (senderId != null && senderId in companionFilterPolicy.mutedIds(accountScope)) return
    val classification = AlertEventClassifier.classifyChat(
        entry,
        keywordMatcher = companionFilterPolicy.keywordMatcher(accountScope),
        isVipFriend = isCompanionVipFriend,
    ) ?: return
    val isKeywordMatch = classification.backgroundChannel == AlertBackgroundChannel.KEYWORD_ALERTS
    if (isVipIm) {
        if (!isKeywordMatch && !notifyVipFriendIm.value) return
    } else {
        if (!isKeywordMatch && !notifyPrivateIm.value) return
    }
    val deliveryChannel = classification.backgroundChannel.toNotificationChannel()
    val effectiveDeliveryChannel = if (isVipIm) {
        BackgroundNotificationChannel.VIP_FRIEND_IM
    } else {
        deliveryChannel
    }
    val baseChannel = if (isVipIm) {
        BackgroundNotificationChannel.VIP_FRIEND_IM
    } else {
        BackgroundNotificationChannel.PRIVATE_IM
    }
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val targetId = entry.fromId ?: entry.sessionId
    val rawSender = entry.fromName.ifBlank { strings.fallbackResident }
    val visibleSender = when {
        privacyShieldActive -> strings.redactedChatSender
        showNames -> rawSender
        else -> strings.fallbackResident
    }
    val visibleText = if (privacyShieldActive) strings.redactedChatBody else entry.text
    val title = if (privacyShieldActive) {
        strings.redactedNotificationTitle
    } else {
        prefixCompanionTitle(companionResidentName, visibleSender)
    }
    val convoKey = targetId?.let { companionImKey(accountScope, it) }
        ?: companionImNameKey(accountScope, rawSender)
    val resolvedAccountScope = companionNotificationScopeResolver(accountScope)
    val snapshot = store.appendMessage(
        conversationKey = convoKey,
        baseChannel = baseChannel,
        deliveryChannel = effectiveDeliveryChannel,
        title = title,
        lineText = visibleText,
        timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.ALT_MONITOR,
            targetId = targetId,
            displayName = companionResidentName,
        ),
        senderName = visibleSender,
        accountScope = resolvedAccountScope,
    ) ?: return
    postIncomingConversation(
        snapshot = snapshot.copy(
            allowReply = false,
            accountScope = resolvedAccountScope,
        ),
        bypassCooldown = isKeywordMatch || isVipIm,
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onCompanionGroupNoticeImpl(
    accountScope: String,
    companionResidentName: String,
    notice: GroupNotice,
) {
    val nowMs = clock()
    flushPendingGroupDigests(nowMs)
    if (appInForeground.value) return
    if (companionFilterPolicy.isGroupMuted(accountScope, notice.groupId, nowMs)) return
    val mutedIds = companionFilterPolicy.mutedIds(accountScope)
    if (notice.groupId in mutedIds) return
    val rule = companionFilterPolicy.groupNotificationRule(accountScope, notice.groupId, nowMs)
    val keywordMatcher = companionFilterPolicy.keywordMatcher(accountScope)
    val policyDecision = GroupNotificationPolicyEvaluator.evaluate(
        text = "${notice.subject} ${notice.body}".trim(),
        rule = rule,
        isUntilRelogSnoozed = companionFilterPolicy.isGroupUntilRelogSnoozed(accountScope, notice.groupId),
        nowMs = nowMs,
        localTime = localTimeProvider(nowMs),
        globalKeywordMatcher = keywordMatcher,
        avatarName = companionFilterPolicy.avatarName(accountScope)
            ?: companionResidentName.takeIf { it.isNotBlank() },
    )
    if (!policyDecision.shouldAlertImmediately && !policyDecision.shouldQueueDigest) return
    if (!policyDecision.isCritical && !notifyGroupChat.value) return
    if (companionFilterPolicy.isDoNotDisturb(accountScope)) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val rawGroup = notice.groupName.trim().takeIf { it.isNotEmpty() && it != "—" } ?: strings.fallbackGroup
    val title = if (privacyShieldActive) {
        strings.redactedNotificationTitle
    } else {
        prefixCompanionTitle(companionResidentName, rawGroup)
    }
    val sender = when {
        privacyShieldActive -> strings.redactedNotificationTitle
        showNames -> notice.senderName.trim().ifBlank { rawGroup }
        else -> strings.fallbackMember
    }
    val noticeBody = if (privacyShieldActive) {
        strings.redactedNotificationBody
    } else {
        formatGroupNoticeLine(notice, strings)
    }
    val convoKey = companionGroupNoticeKey(accountScope, notice.groupId)
    val timestampMs = notice.timestampMs.takeIf { it > 0L } ?: nowMs
    val deepLink = NotificationDeepLink(
        destination = NotificationDestination.ALT_MONITOR,
        targetId = notice.groupId,
        displayName = companionResidentName,
        showNotices = true,
    )
    val lineText = if (privacyShieldActive) noticeBody else "$sender: $noticeBody"
    val entryKey = "companion:$accountScope:${groupNoticeKey(notice)}"
    if (policyDecision.shouldQueueDigest) {
        enqueueGroupDigestEntry(
            entry = BackgroundNotificationManager.PendingGroupDigestEntry(
                groupId = notice.groupId,
                cleanGroup = title,
                senderName = null,
                lineText = lineText,
                timestampMs = timestampMs,
                deepLink = deepLink,
                entryKey = entryKey,
                allowReply = false,
                isOpenInBubble = false,
                accountScope = accountScope,
            ),
            rule = rule,
            nowMs = nowMs,
        )
        return
    }
    val classification = AlertEventClassifier.classifyGroupNotice(
        notice = notice,
        keywordMatcher = keywordMatcher,
        policyDecision = policyDecision,
    ) ?: return
    if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
    val senderId = classification.senderId
    if (senderId != null && senderId in mutedIds) return
    val isCritical = classification.backgroundChannel == AlertBackgroundChannel.KEYWORD_ALERTS
    val resolvedAccountScope = companionNotificationScopeResolver(accountScope)
    val snapshot = store.appendMessage(
        conversationKey = convoKey,
        baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
        deliveryChannel = classification.backgroundChannel.toNotificationChannel(),
        title = title,
        lineText = lineText,
        timestampMs = timestampMs,
        deepLink = deepLink,
        entryKey = entryKey,
        accountScope = resolvedAccountScope,
    ) ?: return
    postIncomingConversation(
        snapshot = snapshot.copy(
            allowReply = false,
            accountScope = resolvedAccountScope,
        ),
        bypassCooldown = isCritical,
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onCompanionInventoryOfferImpl(
    accountScope: String,
    companionResidentName: String,
    offer: PendingOffer.InventoryOffer,
    timestampMs: Long = clock(),
) {
    val alertKey = "companion:$accountScope:${offerAlertKey(offer)}"
    val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
    if (!newlySeen) return
    if (appInForeground.value || !notifyInventoryOffers.value) return
    val classification = AlertEventClassifier.classifyOffer(offer)
    if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
    val senderId = classification.senderId
    if (senderId != null && senderId in companionFilterPolicy.mutedIds(accountScope)) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val title = if (privacyShieldActive) {
        strings.redactedNotificationTitle
    } else {
        prefixCompanionTitle(companionResidentName, strings.inventoryOffersTitle)
    }
    val line = if (privacyShieldActive) {
        strings.redactedNotificationBody
    } else {
        formatOfferLine(
            offer = offer,
            strings = strings,
            canShowNames = canShowNames(),
            canShowLocation = canShowLocation(),
        )
    }
    val resolvedAccountScope = companionNotificationScopeResolver(accountScope)
    val snapshot = store.appendMessage(
        conversationKey = companionInventoryOfferKey(accountScope),
        baseChannel = classification.backgroundChannel.toNotificationChannel(),
        title = title,
        lineText = line,
        timestampMs = timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.ALT_MONITOR,
            displayName = companionResidentName,
        ),
        entryKey = alertKey,
        accountScope = resolvedAccountScope,
    ) ?: return
    postIncomingConversation(
        snapshot = snapshot.copy(
            allowReply = false,
            accountScope = resolvedAccountScope,
        ),
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onCompanionPaymentNoticeImpl(
    accountScope: String,
    companionResidentName: String,
    notice: PaymentNotice,
) {
    val threshold = if (notice.status == PaymentStatus.RECEIVED) {
        lindenSalesMinThresholdProvider().coerceAtLeast(0)
    } else {
        0
    }
    val classification = AlertEventClassifier.classifyPaymentNotice(
        notice = notice,
        moneyChangeThreshold = threshold,
    ) ?: return
    val isLindenSale = classification.backgroundChannel == AlertBackgroundChannel.LINDEN_SALES
    val alertKey = "companion:$accountScope:payment:${notice.id}"
    val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
    if (!newlySeen) return
    val channelEnabled = if (isLindenSale) notifyLindenSales.value else notifyInventoryOffers.value
    if (appInForeground.value || !channelEnabled) return
    if (classification.respectDoNotDisturb && companionFilterPolicy.isDoNotDisturb(accountScope)) return
    val senderId = classification.senderId
    if (senderId != null && senderId in companionFilterPolicy.mutedIds(accountScope)) return
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val title = if (privacyShieldActive) {
        strings.redactedNotificationTitle
    } else {
        prefixCompanionTitle(
            companionResidentName,
            if (isLindenSale) strings.lindenSalesTitle else strings.inventoryOffersTitle,
        )
    }
    val summaryLine = if (privacyShieldActive) {
        strings.redactedNotificationBody
    } else {
        formatPaymentNoticeLine(notice, strings = strings, canShowNames = canShowNames())
    }
    val resolvedAccountScope = companionNotificationScopeResolver(accountScope)
    val snapshot = store.appendMessage(
        conversationKey = companionPaymentKey(accountScope),
        baseChannel = classification.backgroundChannel.toNotificationChannel(),
        title = title,
        lineText = summaryLine,
        timestampMs = notice.timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.ALT_MONITOR,
            displayName = companionResidentName,
        ),
        entryKey = alertKey,
        accountScope = resolvedAccountScope,
    ) ?: return
    postIncomingConversation(
        snapshot = snapshot.copy(
            allowReply = false,
            accountScope = resolvedAccountScope,
        ),
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.onCompanionDisconnectAlertImpl(
    accountScope: String,
    companionResidentName: String,
    reason: CompanionDisconnectReason,
    detail: String? = null,
) {
    if (appInForeground.value || !notifyWorldAlerts.value) return
    val classification = AlertEventClassifier.classifyCompanionDisconnect()
    if (classification.respectDoNotDisturb &&
        (session.doNotDisturb.value || companionFilterPolicy.isDoNotDisturb(accountScope))
    ) {
        return
    }
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val title = if (privacyShieldActive) {
        strings.redactedNotificationTitle
    } else {
        prefixCompanionTitle(companionResidentName, strings.worldAlertsTitle)
    }
    val line = if (privacyShieldActive) {
        strings.redactedNotificationBody
    } else {
        val baseMessage = when (reason) {
            CompanionDisconnectReason.RETRY_EXHAUSTED -> strings.companionReconnectExhausted
            CompanionDisconnectReason.MFA_REQUIRED -> strings.companionReconnectMfaRequired
            CompanionDisconnectReason.AUTH_REFUSED -> strings.companionReconnectAuthRefused
            CompanionDisconnectReason.KICKED -> strings.companionDisconnectedKicked
        }
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null && reason == CompanionDisconnectReason.AUTH_REFUSED) {
            "$baseMessage — $cleanDetail"
        } else {
            baseMessage
        }
    }
    val timestampMs = clock()
    val alertKey = "companion:$accountScope:status:${reason.name}:$timestampMs"
    val resolvedAccountScope = companionNotificationScopeResolver(accountScope)
    val snapshot = store.appendMessage(
        conversationKey = companionStatusKey(accountScope),
        baseChannel = classification.backgroundChannel.toNotificationChannel(),
        title = title,
        lineText = line,
        timestampMs = timestampMs,
        deepLink = NotificationDeepLink(
            destination = NotificationDestination.ALT_MONITOR,
            displayName = companionResidentName,
        ),
        entryKey = alertKey,
        accountScope = resolvedAccountScope,
    ) ?: return
    postIncomingConversation(
        snapshot = snapshot.copy(
            allowReply = false,
            accountScope = resolvedAccountScope,
        ),
        bypassCooldown = true,
    )
    syncSummary()
}

internal fun BackgroundNotificationManager.clearCompanionNotificationsImpl(accountScope: String) {
    clearPendingCompanionGroupDigests(accountScope)
    val prefix = companionPrefix(accountScope)
    val idsToCancel = store.clearConversationsWithPrefix(prefix)
    synchronized(seenWorldAlertKeys) {
        val _ = seenWorldAlertKeys.removeAll { it.startsWith(prefix) }
    }
    synchronized(lastAlertTimeByConversation) {
        val _ = lastAlertTimeByConversation.keys.removeAll { it.startsWith(prefix) }
    }
    notificationIpcQueue.enqueue {
        for (id in idsToCancel) {
            if (id != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
                poster.cancel(id)
            }
        }
        syncSummaryNow()
    }
}

internal fun BackgroundNotificationManager.onWorldAlertResolvedImpl(alertKey: String) {
    val _ = synchronized(seenWorldAlertKeys) {
        seenWorldAlertKeys.remove(alertKey)
    }
    val keysToCheck = listOf(
        NotificationIdAllocator.KEY_WORLD_ALERTS,
        NotificationIdAllocator.KEY_INVENTORY_OFFERS,
    )
    var changed = false
    val cancelledIds = mutableListOf<Int>()
    val updatedSnapshots = mutableListOf<UnreadConversationSnapshot>()
    for (conversationKey in keysToCheck) {
        val (cancelledId, updatedSnapshot) = store.removeEntry(
            conversationKey = conversationKey,
            entryKey = alertKey,
        )
        if (cancelledId != null) {
            clearAlertCooldown(conversationKey)
            if (cancelledId != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
                cancelledIds += cancelledId
            }
            changed = true
        } else if (updatedSnapshot != null) {
            updatedSnapshots += updatedSnapshot
            changed = true
        }
    }
    if (changed) {
        notificationIpcQueue.enqueue {
            for (id in cancelledIds) {
                poster.cancel(id)
            }
            for (snapshot in updatedSnapshots) {
                poster.postConversation(snapshot, onlyAlertOnce = true)
            }
            syncSummaryNow()
        }
    }
}

internal fun BackgroundNotificationManager.postIncomingConversation(
    snapshot: UnreadConversationSnapshot,
    bypassCooldown: Boolean = false,
    suppressForOpenBubble: Boolean = false,
) {
    val effectiveSnapshot = if (snapshot.accountScope == null) {
        val activeScope = activeAccountScopeProvider()?.trim()?.takeIf { it.isNotEmpty() }
        if (activeScope != null) snapshot.copy(accountScope = activeScope) else snapshot
    } else {
        snapshot
    }
    val onlyAlertOnce = if (suppressForOpenBubble) {
        true
    } else {
        shouldSilenceBurst(
            conversationKey = effectiveSnapshot.conversationKey,
            nowMs = clock(),
            bypassCooldown = bypassCooldown,
        )
    }
    notificationIpcQueue.enqueue {
        poster.postConversation(
            effectiveSnapshot,
            onlyAlertOnce = onlyAlertOnce,
            silent = suppressForOpenBubble,
        )
    }
}

internal fun BackgroundNotificationManager.shouldSilenceBurst(
    conversationKey: String,
    nowMs: Long,
    bypassCooldown: Boolean = false,
): Boolean {
    if (alertCooldownMs <= 0L) return false
    return synchronized(lastAlertTimeByConversation) {
        if (bypassCooldown) {
            lastAlertTimeByConversation[conversationKey] = nowMs
            return@synchronized false
        }
        val lastAlertMs = lastAlertTimeByConversation[conversationKey]
        val withinCooldown = lastAlertMs != null && nowMs >= lastAlertMs && (nowMs - lastAlertMs) < alertCooldownMs
        if (!withinCooldown) {
            lastAlertTimeByConversation[conversationKey] = nowMs
        }
        withinCooldown
    }
}

internal fun BackgroundNotificationManager.clearAlertCooldown(conversationKey: String) {
    synchronized(lastAlertTimeByConversation) {
        lastAlertTimeByConversation.remove(conversationKey)
        Unit
    }
}

internal fun BackgroundNotificationManager.syncSummary() {
    notificationIpcQueue.enqueue {
        syncSummaryNow()
    }
}

internal fun BackgroundNotificationManager.syncSummaryNow() {
    val summary = store.summarySnapshot()
    if (summary == null) {
        poster.cancel(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID)
    } else {
        val effectiveSummary = if (isPrivacyShieldActive()) {
            redactSummarySnapshotForPrivacyShield(
                snapshot = summary,
                redactedBody = stringsProvider().redactedNotificationBody,
            )
        } else {
            summary
        }
        poster.postSummary(effectiveSummary)
    }
}
