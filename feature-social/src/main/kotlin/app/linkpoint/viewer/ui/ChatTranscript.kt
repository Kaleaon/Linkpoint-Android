package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import app.linkpoint.viewer.ui.components.SearchableTranscriptItem
import app.linkpoint.viewer.ui.components.TranscriptSearchMatch
import app.linkpoint.viewer.ui.components.TranscriptSearchState
import app.linkpoint.viewer.ui.components.computeTranscriptSearchMatches
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import java.util.UUID

enum class TranscriptChatChannel {
    LOCAL,
    IM,
    GROUP,
}

sealed interface MirroredReplyTarget {
    val channelLabel: String
    val accessibleTargetLabel: String
    val keyTag: String

    data class DirectIm(
        val peerId: UUID,
        val peerName: String,
        override val channelLabel: String,
        override val accessibleTargetLabel: String,
    ) : MirroredReplyTarget {
        override val keyTag: String get() = "im"
    }

    data class Group(
        val groupId: UUID,
        val groupName: String,
    ) : MirroredReplyTarget {
        override val channelLabel: String get() = groupName
        override val accessibleTargetLabel: String get() = groupName
        override val keyTag: String get() = "group"
    }

    data class Conference(
        val sessionId: UUID,
        val sessionTitle: String,
        override val channelLabel: String,
        override val accessibleTargetLabel: String,
    ) : MirroredReplyTarget {
        override val keyTag: String get() = "conf"
    }
}

data class TranscriptMessage(
    val id: Long,
    val timestampMs: Long,
    val outgoing: Boolean,
    val senderHeader: String,
    val bodyText: String,
    val senderId: UUID?,
    val actionSenderName: String,
    val isObject: Boolean,
    val isHistorical: Boolean,
    val isSystem: Boolean = false,
    val namesHidden: Boolean = false,
    val chatType: Int = 1,
    val channel: TranscriptChatChannel = TranscriptChatChannel.LOCAL,
    val mirroredReplyTarget: MirroredReplyTarget? = null,
)

const val TRANSCRIPT_CHAT_TYPE_WHISPER: Int = 0
const val TRANSCRIPT_CHAT_TYPE_SHOUT: Int = 2
private const val TRANSCRIPT_CHAT_TYPE_OWNER_SAY: Int = 8

/**
 * Applies Second Life nearby chat range typography to a message body [TextStyle]:
 * italic for local whispers ([TRANSCRIPT_CHAT_TYPE_WHISPER]) when dyslexia reading mode is off,
 * and bold for local shouts ([TRANSCRIPT_CHAT_TYPE_SHOUT]). Leaves `fontFamily`, `fontSize`,
 * `lineHeight`, and `color` untouched so theme typography and contrast floors remain intact.
 */
fun TextStyle.withChatRangeTypography(
    chatType: Int,
    channel: TranscriptChatChannel = TranscriptChatChannel.LOCAL,
    isSystem: Boolean = false,
    dyslexiaReadingModeEnabled: Boolean = false,
): TextStyle {
    if (isSystem || channel != TranscriptChatChannel.LOCAL) return this
    return when (chatType) {
        TRANSCRIPT_CHAT_TYPE_WHISPER -> if (dyslexiaReadingModeEnabled) this else copy(fontStyle = FontStyle.Italic)
        TRANSCRIPT_CHAT_TYPE_SHOUT -> copy(fontWeight = FontWeight.Bold)
        else -> this
    }
}

fun isObjectSourceMessage(
    isObject: Boolean,
    isSystem: Boolean,
    chatType: Int,
): Boolean = !isSystem && (isObject || chatType == TRANSCRIPT_CHAT_TYPE_OWNER_SAY)

fun TranscriptMessage.isObjectSource(): Boolean = isObjectSourceMessage(
    isObject = isObject,
    isSystem = isSystem,
    chatType = chatType,
)

fun ChatEntry.isObjectSource(): Boolean = isObjectSourceMessage(
    isObject = kind == ChatKind.OBJECT_IM,
    isSystem = kind == ChatKind.SYSTEM,
    chatType = chatType,
)

fun LocalChatSourceFilter.matchesTranscriptMessage(message: TranscriptMessage): Boolean = when (this) {
    LocalChatSourceFilter.ALL -> true
    LocalChatSourceFilter.RESIDENTS -> !message.isObjectSource()
    LocalChatSourceFilter.OBJECTS -> message.isObjectSource()
}

fun LocalChatSourceFilter.matchesChatEntry(entry: ChatEntry): Boolean = when (this) {
    LocalChatSourceFilter.ALL -> true
    LocalChatSourceFilter.RESIDENTS -> !entry.isObjectSource()
    LocalChatSourceFilter.OBJECTS -> entry.isObjectSource()
}

fun filterTranscriptMessagesBySource(
    messages: List<TranscriptMessage>,
    sourceFilter: LocalChatSourceFilter,
): List<TranscriptMessage> = if (sourceFilter == LocalChatSourceFilter.ALL) {
    messages
} else {
    messages.filter { sourceFilter.matchesTranscriptMessage(it) }
}

fun classifyChatColorSource(
    outgoing: Boolean,
    isSystem: Boolean,
    isObject: Boolean,
    chatType: Int,
    channel: TranscriptChatChannel,
    senderId: UUID?,
    friendIds: Set<UUID>,
): app.linkpoint.viewer.data.ChatColorSource = when {
    isSystem -> app.linkpoint.viewer.data.ChatColorSource.SYSTEM
    chatType == TRANSCRIPT_CHAT_TYPE_OWNER_SAY -> app.linkpoint.viewer.data.ChatColorSource.OWNER_SAY
    isObject -> app.linkpoint.viewer.data.ChatColorSource.OBJECTS
    outgoing -> app.linkpoint.viewer.data.ChatColorSource.OWN
    channel == TranscriptChatChannel.GROUP -> app.linkpoint.viewer.data.ChatColorSource.GROUP
    channel == TranscriptChatChannel.IM -> app.linkpoint.viewer.data.ChatColorSource.IM
    senderId != null && senderId in friendIds -> app.linkpoint.viewer.data.ChatColorSource.FRIENDS
    else -> app.linkpoint.viewer.data.ChatColorSource.OTHERS
}

fun TranscriptMessage.chatColorSource(friendIds: Set<UUID>): app.linkpoint.viewer.data.ChatColorSource = classifyChatColorSource(
    outgoing = outgoing,
    isSystem = isSystem,
    isObject = isObject,
    chatType = chatType,
    channel = channel,
    senderId = senderId,
    friendIds = friendIds,
)

fun ChatEntry.chatColorSource(friendIds: Set<UUID>): app.linkpoint.viewer.data.ChatColorSource = classifyChatColorSource(
    outgoing = outgoing,
    isSystem = kind == ChatKind.SYSTEM,
    isObject = kind == ChatKind.OBJECT_IM,
    chatType = chatType,
    channel = if (kind == ChatKind.IM) TranscriptChatChannel.IM else TranscriptChatChannel.LOCAL,
    senderId = fromId,
    friendIds = friendIds,
)

fun ChatEntry.toTranscriptMessage(
    hideNames: Boolean = false,
    localizedFallback: String = "Resident",
    selfId: UUID? = null,
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    canShowName: ((UUID?) -> Boolean)? = null,
): TranscriptMessage {
    val sanitizedSenderId =
        if (kind == ChatKind.SYSTEM) {
            null
        } else {
            fromId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
        }
    val isObject = kind == ChatKind.OBJECT_IM
    val isSystem = kind == ChatKind.SYSTEM
    val effectiveHideNames = if (isSystem || canShowName == null) {
        hideNames
    } else {
        hideNames && !canShowName(sanitizedSenderId)
    }
    val isGenericSystemSender = isSystem && (
        fromName.isBlank() ||
            fromName.equals("System", ignoreCase = true) ||
            fromName.equals(labels.systemSender, ignoreCase = true) ||
            fromName.equals(labels.systemNotice, ignoreCase = true)
        )
    val reason = systemReason
    val isResidentDerivedSystem = isSystem && (
        !isGenericSystemSender ||
            (reason != null && reason != reason.redactResidentNames(localizedFallback)) ||
            PrivacyShieldPolicy.isResidentDerivedSystemChat(text)
        )
    val displaySender = if (isGenericSystemSender) {
        labels.systemSender
    } else {
        NearbyChatNamePolicy.displaySender(
            name = fromName,
            senderId = sanitizedSenderId,
            selfId = selfId,
            isObject = isObject,
            canShowNames = !effectiveHideNames,
            localizedFallback = localizedFallback,
        )
    }
    val senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(
        fromName = displaySender,
        outgoing = outgoing,
        labels = labels,
    )
    val formattedBody = AccessibleControlsDefaults.formatChatBodyText(
        entry = this,
        labels = labels,
        hideNames = effectiveHideNames,
        residentFallback = localizedFallback,
    )
    val needsLegacySystemRedaction = isSystem && effectiveHideNames &&
        (systemReason == null || systemReason is app.linkpoint.core.model.SystemChatReason.RawServerNotice)
    val bodyText = if (needsLegacySystemRedaction) {
        PrivacyShieldPolicy.redactSystemChatText(
            rawText = formattedBody,
            hideNames = true,
            residentFallback = localizedFallback,
        )
    } else {
        formattedBody
    }
    return TranscriptMessage(
        id = id,
        timestampMs = timestampMs,
        outgoing = outgoing,
        senderHeader = senderHeader,
        bodyText = bodyText,
        senderId = sanitizedSenderId,
        actionSenderName = displaySender,
        isObject = isObject,
        isHistorical = isHistorical,
        isSystem = isSystem,
        namesHidden = effectiveHideNames && !isObject &&
            (selfId == null || sanitizedSenderId != selfId) &&
            (!isSystem || isResidentDerivedSystem),
        chatType = this.chatType,
        channel = if (kind == ChatKind.IM) TranscriptChatChannel.IM else TranscriptChatChannel.LOCAL,
    )
}

fun GroupChatEntry.toTranscriptMessage(
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    residentFallback: String = "Resident",
    hideNames: Boolean = false,
    selfId: UUID? = null,
    canShowName: ((UUID?) -> Boolean)? = null,
): TranscriptMessage {
    val sanitizedSenderId = fromId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
    val effectiveHideNames = if (canShowName == null) hideNames else hideNames && !canShowName(sanitizedSenderId)
    val displaySender = if (outgoing) {
        fromName.trim().ifBlank { labels.youSender }
    } else {
        NearbyChatNamePolicy.displaySender(
            name = fromName,
            senderId = sanitizedSenderId,
            selfId = selfId,
            isObject = false,
            canShowNames = !effectiveHideNames,
            localizedFallback = residentFallback,
        )
    }
    return TranscriptMessage(
        id = id,
        timestampMs = timestampMs,
        outgoing = outgoing,
        senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(
            fromName = displaySender,
            outgoing = outgoing,
            labels = labels,
        ),
        bodyText = text,
        senderId = sanitizedSenderId,
        actionSenderName = displaySender,
        isObject = false,
        isHistorical = isHistorical,
        namesHidden = effectiveHideNames && !outgoing && sanitizedSenderId != selfId,
        channel = TranscriptChatChannel.GROUP,
    )
}

fun ConferenceChatEntry.toTranscriptMessage(
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    residentFallback: String = "Resident",
    hideNames: Boolean = false,
    selfId: UUID? = null,
    canShowName: ((UUID?) -> Boolean)? = null,
): TranscriptMessage {
    val sanitizedSenderId = fromId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
    val effectiveHideNames = if (canShowName == null) hideNames else hideNames && !canShowName(sanitizedSenderId)
    val displaySender = if (outgoing) {
        fromName.trim().ifBlank { labels.youSender }
    } else {
        NearbyChatNamePolicy.displaySender(
            name = fromName,
            senderId = sanitizedSenderId,
            selfId = selfId,
            isObject = false,
            canShowNames = !effectiveHideNames,
            localizedFallback = residentFallback,
        )
    }
    return TranscriptMessage(
        id = id,
        timestampMs = timestampMs,
        outgoing = outgoing,
        senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(
            fromName = displaySender,
            outgoing = outgoing,
            labels = labels,
        ),
        bodyText = text,
        senderId = sanitizedSenderId,
        actionSenderName = displaySender,
        isObject = false,
        isHistorical = false,
        namesHidden = effectiveHideNames && !outgoing && sanitizedSenderId != selfId,
        channel = TranscriptChatChannel.IM,
    )
}

fun redactPeerDisplayName(
    name: String?,
    peerId: UUID?,
    selfId: UUID?,
    hideNames: Boolean,
    residentFallback: String = "Resident",
    canShowName: ((UUID?) -> Boolean)? = null,
): String {
    val sanitizedPeerId = peerId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
    val effectiveHideNames = if (canShowName == null) hideNames else hideNames && !canShowName(sanitizedPeerId)
    return NearbyChatNamePolicy.displaySender(
        name = name,
        senderId = sanitizedPeerId,
        selfId = selfId,
        isObject = false,
        canShowNames = !effectiveHideNames,
        localizedFallback = residentFallback,
    )
}

fun formatRedactedChatPreview(
    fromName: String?,
    fromId: UUID?,
    outgoing: Boolean,
    text: String,
    selfId: UUID?,
    hideNames: Boolean,
    residentFallback: String = "Resident",
): String {
    val sender = if (outgoing) {
        fromName?.trim().orEmpty().ifBlank { residentFallback }
    } else {
        redactPeerDisplayName(
            name = fromName,
            peerId = fromId,
            selfId = selfId,
            hideNames = hideNames,
            residentFallback = residentFallback,
        )
    }
    return "$sender: $text"
}

fun canSendImForMessage(
    readOnly: Boolean,
    hasSendImHandler: Boolean,
    msg: TranscriptMessage,
    selfId: UUID?,
): Boolean = !readOnly &&
    hasSendImHandler &&
    !msg.outgoing &&
    !msg.isObject &&
    !msg.isSystem &&
    msg.senderId != null &&
    msg.senderId != app.linkpoint.core.net.Messages.NULL_UUID &&
    msg.senderId != selfId

fun canFocusCameraForMessage(
    readOnly: Boolean,
    hasFocusCameraHandler: Boolean,
    msg: TranscriptMessage,
    selfId: UUID?,
    nearbyResidentIds: Set<UUID>,
    rlvaAllowsLookup: Boolean = true,
): Boolean = !readOnly &&
    hasFocusCameraHandler &&
    rlvaAllowsLookup &&
    !msg.outgoing &&
    !msg.isObject &&
    !msg.isSystem &&
    msg.mirroredReplyTarget == null &&
    msg.senderId != null &&
    msg.senderId != app.linkpoint.core.net.Messages.NULL_UUID &&
    msg.senderId != selfId &&
    msg.senderId in nearbyResidentIds

fun canQuoteReplyForMessage(
    readOnly: Boolean,
    hasQuoteReplyHandler: Boolean,
    msg: TranscriptMessage,
): Boolean = !readOnly &&
    hasQuoteReplyHandler &&
    !msg.isSystem &&
    msg.mirroredReplyTarget == null &&
    msg.bodyText.isNotBlank()

fun canMentionSenderForMessage(
    readOnly: Boolean,
    hasMentionSenderHandler: Boolean,
    msg: TranscriptMessage,
    selfId: UUID? = null,
): Boolean = !readOnly &&
    hasMentionSenderHandler &&
    !msg.isSystem &&
    msg.mirroredReplyTarget == null &&
    !msg.namesHidden &&
    !msg.isObject &&
    !msg.outgoing &&
    (selfId == null || msg.senderId != selfId) &&
    msg.actionSenderName.isNotBlank()

fun openDirectImThread(
    host: ViewerHost,
    id: UUID,
    name: String,
    residentFallback: String = "Resident",
) {
    host.imTarget.value = id to name.ifBlank { residentFallback }
    host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
}

fun openMirroredReplyTarget(
    host: ViewerHost,
    target: MirroredReplyTarget,
    residentFallback: String = "Resident",
) {
    when (target) {
        is MirroredReplyTarget.DirectIm -> {
            openDirectImThread(
                host = host,
                id = target.peerId,
                name = target.peerName,
                residentFallback = residentFallback,
            )
        }

        is MirroredReplyTarget.Group -> {
            host.groupTarget.value = target.groupId to target.groupName
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        }

        is MirroredReplyTarget.Conference -> {
            host.conferenceTarget.value = target.sessionId to target.sessionTitle
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        }
    }
}

fun filterLiveMirroredImEntries(chat: List<ChatEntry>): List<ChatEntry> = chat.filter {
    it.kind == ChatKind.IM && !it.isHistorical
}

fun mergeLocalAndMirroredMessages(
    localLines: List<ChatEntry>,
    showImsInLocalChat: Boolean,
    showGroupChatInLocalChat: Boolean,
    imLines: List<ChatEntry> = emptyList(),
    conferenceChat: Map<UUID, List<ConferenceChatEntry>> = emptyMap(),
    conferenceTitles: Map<UUID, String> = emptyMap(),
    groupChat: Map<UUID, List<GroupChatEntry>> = emptyMap(),
    groupNames: Map<UUID, String> = emptyMap(),
    mutedIds: Set<UUID> = emptySet(),
    hideLocalNames: Boolean = false,
    hideMirroredNames: Boolean = hideLocalNames,
    selfId: UUID? = null,
    residentFallback: String = "Resident",
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    imChannelLabel: String = "IM",
    groupFallbackLabel: String = "Group",
    conferenceFallbackLabel: String = "Conference",
    canShowLocalName: ((UUID?) -> Boolean)? = null,
    canShowMirroredName: ((UUID?) -> Boolean)? = canShowLocalName,
    sourceFilter: LocalChatSourceFilter = LocalChatSourceFilter.ALL,
): List<TranscriptMessage> {
    val localMessages = localLines.map {
        it.toTranscriptMessage(
            hideNames = hideLocalNames,
            localizedFallback = residentFallback,
            selfId = selfId,
            labels = labels,
            canShowName = canShowLocalName,
        )
    }
    if (!showImsInLocalChat && !showGroupChatInLocalChat) {
        return filterTranscriptMessagesBySource(localMessages, sourceFilter)
    }
    val mirrored = mutableListOf<TranscriptMessage>()
    if (showImsInLocalChat) {
        for (entry in imLines) {
            if (entry.kind != ChatKind.IM || entry.isHistorical) continue
            val sanitizedFrom = entry.fromId?.takeUnless { it == Messages.NULL_UUID }
            if (!entry.outgoing && sanitizedFrom != null && sanitizedFrom in mutedIds) continue
            val base = entry.toTranscriptMessage(
                hideNames = hideMirroredNames,
                localizedFallback = residentFallback,
                selfId = selfId,
                labels = labels,
                canShowName = canShowMirroredName,
            )
            val rawPeerName = if (entry.outgoing) {
                entry.peerName?.trim().orEmpty().ifBlank { residentFallback }
            } else {
                entry.fromName.trim().ifBlank { entry.peerName?.trim().orEmpty() }.ifBlank { residentFallback }
            }
            val hidePeerName = hideMirroredNames && canShowMirroredName?.invoke(sanitizedFrom) != true
            val accessiblePeer = if (hidePeerName) residentFallback else rawPeerName
            val replyTarget = sanitizedFrom?.let { peerId ->
                MirroredReplyTarget.DirectIm(
                    peerId = peerId,
                    peerName = rawPeerName,
                    channelLabel = imChannelLabel,
                    accessibleTargetLabel = accessiblePeer,
                )
            }
            val senderLabel = base.actionSenderName.ifBlank { base.senderHeader }
            mirrored.add(
                base.copy(
                    senderHeader = "$imChannelLabel · $senderLabel",
                    channel = TranscriptChatChannel.IM,
                    mirroredReplyTarget = replyTarget,
                ),
            )
        }
        for ((sessionId, entries) in conferenceChat) {
            if (entries.isEmpty()) continue
            val rawTitle = conferenceTitles[sessionId]?.trim().orEmpty().ifBlank { conferenceFallbackLabel }
            val displayTitle = if (hideMirroredNames) conferenceFallbackLabel else rawTitle
            val replyTarget = MirroredReplyTarget.Conference(
                sessionId = sessionId,
                sessionTitle = rawTitle,
                channelLabel = displayTitle,
                accessibleTargetLabel = displayTitle,
            )
            for (entry in entries) {
                val sanitizedFrom = entry.fromId?.takeUnless { it == Messages.NULL_UUID }
                if (!entry.outgoing && sanitizedFrom != null && sanitizedFrom in mutedIds) continue
                val base = entry.toTranscriptMessage(
                    labels = labels,
                    residentFallback = residentFallback,
                    hideNames = hideMirroredNames,
                    selfId = selfId,
                    canShowName = canShowMirroredName,
                )
                val senderLabel = base.actionSenderName.ifBlank { base.senderHeader }
                mirrored.add(
                    base.copy(
                        senderHeader = "$imChannelLabel · $displayTitle · $senderLabel",
                        channel = TranscriptChatChannel.IM,
                        mirroredReplyTarget = replyTarget,
                    ),
                )
            }
        }
    }
    if (showGroupChatInLocalChat) {
        for ((groupId, entries) in groupChat) {
            if (entries.isEmpty()) continue
            val groupName = groupNames[groupId]?.trim().orEmpty().ifBlank { groupFallbackLabel }
            val replyTarget = MirroredReplyTarget.Group(
                groupId = groupId,
                groupName = groupName,
            )
            for (entry in entries) {
                if (entry.isHistorical) continue
                val sanitizedFrom = entry.fromId?.takeUnless { it == Messages.NULL_UUID }
                if (!entry.outgoing && sanitizedFrom != null && sanitizedFrom in mutedIds) continue
                val base = entry.toTranscriptMessage(
                    labels = labels,
                    residentFallback = residentFallback,
                    hideNames = hideMirroredNames,
                    selfId = selfId,
                    canShowName = canShowMirroredName,
                )
                val senderLabel = base.actionSenderName.ifBlank { base.senderHeader }
                mirrored.add(
                    base.copy(
                        senderHeader = "$groupName · $senderLabel",
                        channel = TranscriptChatChannel.GROUP,
                        mirroredReplyTarget = replyTarget,
                    ),
                )
            }
        }
    }
    if (mirrored.isEmpty()) {
        return filterTranscriptMessagesBySource(localMessages, sourceFilter)
    }
    val merged = (localMessages + mirrored).sortedWith(
        compareBy<TranscriptMessage> { it.timestampMs }.thenBy { it.id },
    )
    return filterTranscriptMessagesBySource(merged, sourceFilter)
}

fun buildSearchableTranscriptItems(
    messages: List<TranscriptMessage>,
    translationStates: Map<Long, MessageTranslationState>,
    mutedIds: Set<UUID>,
    resolveContactSet: ((id: UUID, isBlocked: Boolean) -> ResolvedContactSetInfo)?,
): List<SearchableTranscriptItem> = messages.mapIndexed { idx, msg ->
    val senderId = msg.senderId
    val isMuted = senderId != null && senderId in mutedIds
    val senderSetInfo = if (!msg.outgoing && !msg.isObject && !msg.isSystem && senderId != null) {
        resolveContactSet?.invoke(senderId, isMuted)
    } else {
        null
    }
    val effectiveSenderHeader = if (msg.namesHidden) {
        msg.senderHeader
    } else {
        senderSetInfo?.alias?.takeIf { it.isNotBlank() } ?: msg.senderHeader
    }
    val translatedEntry = translationStates[msg.id] as? MessageTranslationState.Translated
    val displayBody = if (translatedEntry != null && !translatedEntry.showingOriginal) {
        translatedEntry.translatedText
    } else {
        msg.bodyText
    }
    SearchableTranscriptItem(
        messageIndex = idx,
        messageId = msg.id,
        senderHeader = effectiveSenderHeader,
        displayBody = displayBody,
    )
}

@Composable
fun rememberTranscriptSearchMatchesForMessages(
    messages: List<TranscriptMessage>,
    translationStates: Map<Long, MessageTranslationState>,
    mutedIds: Set<UUID>,
    resolveContactSet: ((id: UUID, isBlocked: Boolean) -> ResolvedContactSetInfo)?,
    searchState: TranscriptSearchState,
    listState: LazyListState,
    leadingLayoutItems: Int = 0,
): List<TranscriptSearchMatch> {
    ChatDraftRecompositionHooks.onTranscriptSearchMatchesEvaluated?.invoke()
    val reducedMotion = rememberReducedMotionEnabled()
    val searchableItems = remember(messages, translationStates, mutedIds, resolveContactSet) {
        buildSearchableTranscriptItems(
            messages = messages,
            translationStates = translationStates,
            mutedIds = mutedIds,
            resolveContactSet = resolveContactSet,
        )
    }
    val matches = remember(searchableItems, searchState.query, searchState.isOpen) {
        if (searchState.isOpen) {
            computeTranscriptSearchMatches(searchableItems, searchState.query)
        } else {
            emptyList()
        }
    }
    LaunchedEffect(searchState.isOpen, searchState.query, matches) {
        searchState.syncMatches(matches)
    }
    val activeMatch = matches.getOrNull(searchState.activeMatchIndex)
    val activeMatchMessageIndex = activeMatch?.messageIndex
    LaunchedEffect(searchState.isOpen, searchState.navigationRevision, activeMatchMessageIndex, leadingLayoutItems) {
        val targetIndex = activeMatchMessageIndex ?: return@LaunchedEffect
        if (searchState.isOpen && targetIndex in messages.indices) {
            val layoutIndex = targetIndex + leadingLayoutItems
            if (reducedMotion) {
                listState.scrollToItem(layoutIndex)
            } else {
                listState.animateScrollToItem(layoutIndex)
            }
        }
    }
    return matches
}

const val IM_THREAD_SWITCHER_MAX_INLINE = 6

/**
 * Whether the IM/conference switcher strip renders: on the list it
 * follows the chips look; inside an open thread it is navigation and
 * shows whenever another entry exists to switch to.
 */
fun imSwitcherStripVisible(
    totalEntries: Int,
    inThread: Boolean,
    chipsLook: Boolean,
): Boolean = totalEntries > 0 && if (inThread) totalEntries > 1 else chipsLook

/**
 * Index of the open entry in the switcher strip's combined
 * conferences-then-threads ordering, or null on the list / when the
 * open entry is no longer present.
 */
fun imSwitcherActiveIndex(
    conferenceIds: List<UUID>,
    threadPeerIds: List<UUID>,
    openConferenceId: UUID?,
    openPeerId: UUID?,
): Int? {
    if (openConferenceId != null) {
        return conferenceIds.indexOf(openConferenceId).takeIf { it >= 0 }
    }
    if (openPeerId != null) {
        return threadPeerIds.indexOf(openPeerId).takeIf { it >= 0 }
            ?.plus(conferenceIds.size)
    }
    return null
}

data class PartitionedSwitcherIndices(
    val inline: List<Int>,
    val overflow: List<Int>,
)

/**
 * Splits dynamic conversation switcher indices into inline wrapping chips (capped at [maxInline]
 * so the strip stays compact) and overflow entries for [ThemedOverflowActionMenu], always keeping
 * [activeIndex] visible inline when present.
 */
fun partitionImSwitcherIndices(
    totalCount: Int,
    activeIndex: Int?,
    maxInline: Int = IM_THREAD_SWITCHER_MAX_INLINE,
): PartitionedSwitcherIndices {
    if (totalCount <= 0) {
        return PartitionedSwitcherIndices(inline = emptyList(), overflow = emptyList())
    }
    val allIndices = (0 until totalCount).toList()
    if (maxInline <= 0 || totalCount <= maxInline) {
        return PartitionedSwitcherIndices(inline = allIndices, overflow = emptyList())
    }
    val inline = allIndices.take(maxInline).toMutableList()
    if (activeIndex != null && activeIndex in maxInline until totalCount) {
        inline[maxInline - 1] = activeIndex
    }
    val inlineSet = inline.toSet()
    val overflow = allIndices.filterNot { it in inlineSet }
    return PartitionedSwitcherIndices(inline = inline, overflow = overflow)
}
