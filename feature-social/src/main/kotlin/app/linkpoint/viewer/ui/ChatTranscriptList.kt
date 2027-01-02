package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.chat.TranslationExclusionPolicy
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH
import app.linkpoint.viewer.ui.components.KeywordAlertBadge
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PipBoyTerminalLogRow
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptJumpToBottomOverlay
import app.linkpoint.viewer.ui.components.TranscriptScrollItem
import app.linkpoint.viewer.ui.components.TranscriptSearchField
import app.linkpoint.viewer.ui.components.TranscriptSearchMatch
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.buildSearchHighlightedText
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberTranscriptAutoScrollState
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import java.time.Clock
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun TranscriptList(
    messages: List<TranscriptMessage>,
    emptyMessage: String,
    clipboardLabel: String,
    rowTestTagPrefix: String,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    onCopiedMessage: ((String) -> Unit)? = null,
    selfId: UUID? = null,
    mutedIds: Set<UUID> = emptySet(),
    lures: List<TranscriptLureItem> = emptyList(),
    onAcceptLure: ((PendingOffer.Lure) -> Unit)? = null,
    onDeclineLure: ((PendingOffer.Lure) -> Unit)? = null,
    onToggleBlock: ((id: UUID, name: String, isObject: Boolean, currentlyMuted: Boolean) -> Unit)? = null,
    onOpenProfile: ((id: UUID, name: String) -> Unit)? = null,
    onSendIm: ((id: UUID, name: String) -> Unit)? = null,
    onFocusCamera: ((id: UUID, name: String) -> Unit)? = null,
    onQuoteReply: ((ChatMessageActionTarget) -> Unit)? = null,
    onMentionSender: ((ChatMessageActionTarget) -> Unit)? = null,
    nearbyResidentIds: Set<UUID> = emptySet(),
    rlvaAllowsCameraLookup: Boolean = true,
    onTeleportLandmark: ((SlurlDestination) -> Unit)? = null,
    onViewLandmarkOnMap: ((SlurlDestination) -> Unit)? = null,
    onSaveLandmark: ((SlurlDestination) -> Unit)? = null,
    isConnected: Boolean = true,
    savedLandmarks: List<TeleportHistoryEntry> = emptyList(),
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo> = emptyMap(),
    mapServerUrl: String? = null,
    mapTileLoader: MapTileLoader? = null,
    onLinkClick: ((uri: String, sender: String) -> Unit)? = null,
    resolveAgentName: ((UUID) -> String?)? = null,
    resolveGroupName: ((UUID) -> String?)? = null,
    resolveContactSet: ((id: UUID, isBlocked: Boolean) -> ResolvedContactSetInfo)? = null,
    onOpenFullLog: (() -> Unit)? = null,
    translationStates: Map<Long, MessageTranslationState> = emptyMap(),
    onTranslateMessage: ((messageId: Long, bodyText: String) -> Unit)? = null,
    onToggleOriginal: ((messageId: Long) -> Unit)? = null,
    queuedMessages: List<QueuedChatMessage> = emptyList(),
    onCancelQueued: ((clientId: String) -> Unit)? = null,
    keywordMatcher: KeywordAlertMatcher? = null,
    keywordScope: KeywordAlertScope? = null,
    keywordHighlightColor: Color = MaterialTheme.colorScheme.secondary,
    keywordAlertStyle: ResolvedKeywordAlertStyle? = null,
    conversationKey: Any? = null,
    listState: LazyListState = rememberLazyListState(),
    initialAtBottom: Boolean = true,
    searchQuery: String = "",
    activeSearchMatch: TranscriptSearchMatch? = null,
    searchPausedAutoScroll: Boolean = false,
    headerContent: (@Composable () -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    showChatTimestamps: Boolean = true,
    showChatTimestampSeconds: Boolean = false,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
    chatTextColors: Map<ChatColorSource, Long> = emptyMap(),
    friendIds: Set<UUID> = emptySet(),
    onQuickReplyMirrored: ((MirroredReplyTarget) -> Unit)? = null,
    onClipToEvidenceLocker: ((ChatMessageActionTarget) -> Unit)? = null,
    isMessageBookmarked: ((TranscriptMessage) -> Boolean)? = null,
    onToggleBookmark: ((ChatMessageActionTarget) -> Unit)? = null,
    clock: Clock = Clock.systemDefaultZone(),
) {
    ChatDraftRecompositionHooks.onTranscriptListComposed?.invoke()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current
    val isCommandPromptChrome = look.isCommandPromptChrome
    val resolvedAlertStyle = remember(keywordAlertStyle, keywordHighlightColor, cs.surfaceContainer, cs.onSurface, highContrast) {
        keywordAlertStyle ?: KeywordAlertStyleResolver.resolveFromAccent(
            rawAccent = keywordHighlightColor,
            baseSurface = cs.surfaceContainer,
            onSurface = cs.onSurface,
            highContrast = highContrast,
        )
    }
    val keywordAlertStateA11y = stringResource(FeatureSocialR.string.chat_keyword_alert_state_a11y)
    val imeOpen = rememberEffectiveImeVisible()
    var actionTarget by remember { mutableStateOf<ChatMessageActionTarget?>(null) }
    val dividerIndex = remember(messages) { findHistoryDividerIndex(messages.map { it.isHistorical }) }
    val mapBlocksByName = remember(mapBlocks) { indexMapBlocksByRegionName(mapBlocks) }

    val scrollItems = remember(messages, queuedMessages, lures) {
        buildTranscriptScrollItems(messages, queuedMessages, lures)
    }
    val autoScroll = rememberTranscriptAutoScrollState(
        listState = listState,
        items = scrollItems,
        imeOpen = imeOpen,
        conversationKey = conversationKey,
        paused = searchPausedAutoScroll,
        initialAtBottom = initialAtBottom,
        extraLayoutItems = (if (headerContent != null) 1 else 0) + (if (footerContent != null) 1 else 0),
    )

    val activeActionTarget = if (!readOnly) actionTarget else null
    if (activeActionTarget != null) {
        TranscriptActionSheetHost(
            target = activeActionTarget,
            clipboardLabel = clipboardLabel,
            onDismiss = { actionTarget = null },
            onOpenProfile = onOpenProfile,
            onToggleBlock = onToggleBlock,
            onSendIm = onSendIm,
            onFocusCamera = onFocusCamera,
            onQuoteReply = onQuoteReply,
            onMentionSender = onMentionSender,
            onTranslateMessage = onTranslateMessage,
            onToggleOriginal = onToggleOriginal,
            onLinkClick = onLinkClick,
            onClipToEvidenceLocker = onClipToEvidenceLocker,
            onToggleBookmark = onToggleBookmark,
        )
    }

    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
        lookMeasure = look.measure,
    )
    val isUnifiedCompactScroll = LocalCompactChromeUnifiedScroll.current
    val isEmptyTranscript = messages.isEmpty() && queuedMessages.isEmpty() && lures.isEmpty()
    if (isEmptyTranscript && headerContent == null && footerContent == null) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LinkpointStateBlock(
                message = emptyMessage,
                modifier = Modifier
                    .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                    .then(if (isUnifiedCompactScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize()),
            )
        }
        return
    }
    val renderMessageItem: @Composable (Int, TranscriptMessage) -> Unit = { idx, msg ->
        val locale = LocalConfiguration.current.locales.get(0)
            ?: LocaleFormatters.defaultLocale()
        val time = remember(msg.timestampMs, showChatTimestamps, showChatTimestampSeconds, clockDisplayMode, locale, clock) {
            formatChatTimestamp(
                timestampMs = msg.timestampMs,
                showTimestamps = showChatTimestamps,
                showSeconds = showChatTimestampSeconds,
                zoneId = clock.zone,
                locale = locale,
                clockDisplayMode = clockDisplayMode,
            )
        }
        val senderId = msg.senderId
        val canBlock = !readOnly && onToggleBlock != null && !msg.outgoing && senderId != null && senderId != selfId
        val canSendIm = canSendImForMessage(
            readOnly = readOnly,
            hasSendImHandler = onSendIm != null,
            msg = msg,
            selfId = selfId,
        )
        val canFocusCamera = canFocusCameraForMessage(
            readOnly = readOnly,
            hasFocusCameraHandler = onFocusCamera != null,
            msg = msg,
            selfId = selfId,
            nearbyResidentIds = nearbyResidentIds,
            rlvaAllowsLookup = rlvaAllowsCameraLookup,
        )

        val canQuoteReply = canQuoteReplyForMessage(readOnly = readOnly, hasQuoteReplyHandler = onQuoteReply != null, msg = msg)
        val canMentionSender = canMentionSenderForMessage(readOnly = readOnly, hasMentionSenderHandler = onMentionSender != null, msg = msg, selfId = selfId)
        val isMuted = senderId != null && senderId in mutedIds
        val landmarks = remember(msg.bodyText, readOnly) {
            if (readOnly) emptyList() else extractSlurlDestinations(msg.bodyText)
        }
        val sltConversions = remember(msg.bodyText, readOnly, clock) {
            if (readOnly) {
                emptyList()
            } else {
                extractSltTimeConversions(
                    text = msg.bodyText,
                    clock = clock,
                    localZone = clock.zone,
                )
            }
        }
        val translationState = if (readOnly) null else translationStates[msg.id]
        val translatedEntry = translationState as? MessageTranslationState.Translated
        val canTranslate = !readOnly && onTranslateMessage != null && !TranslationExclusionPolicy.shouldExclude(
            text = msg.bodyText,
            isSystemMessage = msg.isSystem,
        )
        val displayBody = if (translatedEntry != null && !translatedEntry.showingOriginal) {
            translatedEntry.translatedText
        } else {
            msg.bodyText
        }
        val copyMessage = {
            if (copyTextToClipboard(context, clipboardLabel, msg.bodyText)) {
                onCopiedMessage?.invoke(msg.bodyText)
            }
        }
        val openActions = {
            if (readOnly) {
                copyMessage()
            } else {
                actionTarget = buildChatMessageActionTarget(
                    msg = msg,
                    senderId = senderId,
                    canBlock = canBlock,
                    isMuted = isMuted,
                    canSendIm = canSendIm,
                    canFocusCamera = canFocusCamera,
                    canQuoteReply = canQuoteReply,
                    canMentionSender = canMentionSender,
                    canTranslate = canTranslate,
                    translatedEntry = translatedEntry,
                    isBookmarked = isMessageBookmarked?.invoke(msg) == true,
                )
            }
        }
        val isKeywordMatch = remember(
            msg.id,
            msg.bodyText,
            msg.outgoing,
            isMuted,
            keywordMatcher,
            keywordScope,
        ) {
            !msg.outgoing &&
                !isMuted &&
                keywordMatcher != null &&
                keywordScope != null &&
                keywordMatcher.matches(msg.bodyText, keywordScope)
        }
        val senderSetInfo = if (!msg.outgoing && !msg.isObject && !msg.isSystem && senderId != null) {
            resolveContactSet?.invoke(senderId, isMuted)
        } else {
            null
        }
        val effectiveSenderHeader = if (msg.namesHidden) {
            msg.senderHeader
        } else {
            val alias = senderSetInfo?.alias?.takeIf { it.isNotBlank() }
            val mirroredTarget = msg.mirroredReplyTarget
            when {
                alias == null -> msg.senderHeader
                mirroredTarget != null -> "${mirroredTarget.channelLabel} · $alias"
                else -> alias
            }
        }
        val isActiveSearchMessage = activeSearchMatch != null && activeSearchMatch.messageId == msg.id
        val activeSenderOccurrence = if (
            isActiveSearchMessage && activeSearchMatch.field == TranscriptSearchField.SENDER
        ) {
            activeSearchMatch.occurrenceIndex
        } else {
            null
        }
        val activeBodyOccurrence = if (
            isActiveSearchMessage && activeSearchMatch.field == TranscriptSearchField.BODY
        ) {
            activeSearchMatch.occurrenceIndex
        } else {
            null
        }

        val messageActionLabel = stringResource(
            if (readOnly) FeatureSocialR.string.chat_link_copy_message else FeatureSocialR.string.social_chat_message_actions,
        )
        val highlightedSender = buildSearchHighlightedText(
            text = effectiveSenderHeader,
            searchQuery = searchQuery,
            activeOccurrenceIndex = activeSenderOccurrence,
        )
        val primarySet = senderSetInfo?.primarySet
        val dyslexiaReadingModeEnabled = app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled.current
        val messageBodyStyle = resolveTranscriptMessageBodyStyle(
            baseStyle = MaterialTheme.typography.bodyMedium,
            monoFontFamily = look.monoFontFamily,
            isCommandPromptChrome = isCommandPromptChrome,
            chatFontSize = chatFontSize,
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
            msg = msg,
        )
        val sourceColorArgb = if (chatTextColors.isNotEmpty()) {
            chatTextColors[msg.chatColorSource(friendIds)]
        } else {
            null
        }
        val rawSourceColor = ChatDisplayPrefs.sanitizeColorArgb(sourceColorArgb)?.let(::Color)
        val (baseSurfaceStyle, baseBodyColor) = resolveChatTranscriptRowVisuals(
            look = look,
            colorScheme = cs,
            resolvedAlertStyle = resolvedAlertStyle,
            isKeywordMatch = isKeywordMatch,
            isHistorical = msg.isHistorical,
            isOutgoing = msg.outgoing,
            isActiveSearchMessage = isActiveSearchMessage,
            customBodyColor = rawSourceColor,
            highContrast = highContrast,
        )
        val mirroredTarget = msg.mirroredReplyTarget
        val isMirroredGroup = mirroredTarget != null && msg.channel == TranscriptChatChannel.GROUP
        val mirroredAccentRaw = when {
            mirroredTarget == null -> null
            rawSourceColor != null -> rawSourceColor
            isMirroredGroup -> cs.secondary
            else -> cs.primary
        }
        val rowSurfaceStyle = if (mirroredAccentRaw != null && !isKeywordMatch && !isCommandPromptChrome) {
            val mirroredTone = if (isMirroredGroup) ContainerTone.SECONDARY else ContainerTone.PRIMARY
            val mirroredContainer = cs.subtleContainerTint(
                tone = mirroredTone,
                alpha = if (isMirroredGroup) 0.16f else 0.12f,
                highContrast = highContrast,
            )
            val mirroredBgOpaque = ColorContrast.compositeOver(mirroredContainer, cs.surface)
            val accentBarColor = ColorContrast.ensureMinContrast(
                fg = mirroredAccentRaw,
                bg = mirroredBgOpaque,
                minRatio = look.chromeFloor,
            )
            baseSurfaceStyle.copy(
                containerColor = mirroredContainer,
                border = look.borderStroke(
                    color = cs.themedBorderTint(accentBarColor, alpha = 0.35f),
                    width = look.controlBorderWidth.coerceAtLeast(1.dp),
                ),
                startAccentBarWidth = 3.dp,
                startAccentBarColor = accentBarColor,
            )
        } else {
            baseSurfaceStyle
        }
        val effectiveBodyColor = baseBodyColor
        val effectiveBubbleSurface = when {
            rowSurfaceStyle.containerColor == Color.Transparent -> cs.surface
            rowSurfaceStyle.containerColor.alpha < 1f -> ColorContrast.compositeOver(rowSurfaceStyle.containerColor, cs.surface)
            else -> rowSurfaceStyle.containerColor
        }
        val senderColor = when {
            !isMuted && !msg.isHistorical && senderSetInfo?.colorArgb != null -> {
                rememberContrastSafeContactColor(
                    colorArgb = senderSetInfo.colorArgb!!,
                    surface = cs.background,
                )
            }

            msg.isHistorical -> cs.onSurfaceVariant

            sourceColorArgb != null -> {
                resolveContrastSafeChatTextColor(
                    colorArgb = sourceColorArgb,
                    surface = effectiveBubbleSurface,
                    highContrast = highContrast,
                ) ?: if (msg.outgoing) cs.primary else cs.onSurface
            }

            mirroredAccentRaw != null -> {
                ColorContrast.ensureMinContrast(
                    fg = mirroredAccentRaw,
                    bg = cs.background,
                    minRatio = ColorContrast.textFloor(highContrast),
                )
            }

            msg.outgoing -> cs.primary

            else -> cs.onSurface
        }
        val replyButtonLabel = stringResource(FeatureSocialR.string.notif_action_reply)
        val renderQuickReplyButton: (@Composable () -> Unit)? = if (
            mirroredTarget != null &&
            onQuickReplyMirrored != null &&
            !readOnly
        ) {
            {
                val replyCd = stringResource(
                    FeatureSocialR.string.chat_mirrored_reply_cd,
                    mirroredTarget.accessibleTargetLabel,
                )
                val buttonBg = if (isMirroredGroup) cs.secondaryContainer else cs.primaryContainer
                val buttonFg = if (isMirroredGroup) cs.onSecondaryContainer else cs.onPrimaryContainer
                ThemedSurface(
                    onClick = { onQuickReplyMirrored(mirroredTarget) },
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = buttonBg,
                    contentColor = buttonFg,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics {
                            contentDescription = replyCd
                        }
                        .testTag("chat_mirrored_reply_${msg.id}"),
                ) {
                    Box(
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = replyButtonLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = buttonFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            null
        }
        val renderMessageBody: @Composable () -> Unit = {
            if (readOnly) {
                Text(
                    text = buildSearchHighlightedText(
                        text = msg.bodyText,
                        searchQuery = searchQuery,
                        activeOccurrenceIndex = activeBodyOccurrence,
                    ),
                    style = messageBodyStyle,
                    color = effectiveBodyColor,
                )
            } else {
                LinkifiedMessageText(
                    messageId = msg.id,
                    rawText = displayBody,
                    onLinkClick = { uri -> onLinkClick?.invoke(uri, msg.senderHeader) },
                    style = messageBodyStyle,
                    color = effectiveBodyColor,
                    resolveAgentName = resolveAgentName,
                    resolveGroupName = resolveGroupName,
                    keywordMatcher = if (!msg.outgoing && !isMuted) keywordMatcher else null,
                    keywordScope = keywordScope,
                    keywordHighlightColor = resolvedAlertStyle.spanForeground,
                    keywordAlertStyle = resolvedAlertStyle,
                    searchQuery = searchQuery,
                    activeSearchOccurrenceIndex = activeBodyOccurrence,
                )
                if (translationState != null) {
                    InlineTranslationFooter(
                        messageId = msg.id,
                        state = translationState,
                        onToggleOriginal = { onToggleOriginal?.invoke(msg.id) },
                        onRetry = { onTranslateMessage?.invoke(msg.id, msg.bodyText) },
                    )
                }
                for (dest in landmarks) {
                    LandmarkCard(
                        destination = dest,
                        onTeleport = { onTeleportLandmark?.invoke(dest) },
                        onViewOnMap = { onViewLandmarkOnMap?.invoke(dest) },
                        onSave = { onSaveLandmark?.invoke(dest) },
                        isConnected = isConnected,
                        isSaved = isLandmarkDestinationSaved(dest, savedLandmarks),
                        regionBlock = findLandmarkMapBlock(dest, mapBlocksByName),
                        mapServerUrl = mapServerUrl,
                        mapTileLoader = mapTileLoader,
                    )
                }
            }
            if (sltConversions.isNotEmpty()) {
                InlineSltTimeConversionChips(
                    conversions = sltConversions,
                    eventSummary = msg.actionSenderName,
                    eventDescription = msg.bodyText,
                    testTagPrefix = "chat_slt_chip_${msg.id}",
                )
            }
        }

        if (isCommandPromptChrome) {
            val terminalBorderColor = resolveTranscriptBubbleBorder(
                colorScheme = cs,
                resolvedAlertStyle = resolvedAlertStyle,
                isKeywordMatch = isKeywordMatch,
                isHistorical = msg.isHistorical,
                isOutgoing = msg.outgoing,
                isCommandPromptChrome = true,
                highContrast = look.highContrast,
                brutalist = look.usesWireframeChromePolicy,
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                PipBoyTerminalLogRow(
                    formattedTime = time,
                    highlightedSender = highlightedSender,
                    senderColor = senderColor,
                    isOutgoing = msg.outgoing,
                    isHistorical = msg.isHistorical,
                    isKeywordMatch = isKeywordMatch,
                    isActiveSearchMessage = isActiveSearchMessage,
                    containerColor = rowSurfaceStyle.containerColor,
                    borderColor = terminalBorderColor,
                    border = rowSurfaceStyle.border,
                    keywordAlertStateA11y = keywordAlertStateA11y,
                    messageActionLabel = messageActionLabel,
                    rowTestTag = "$rowTestTagPrefix${msg.id}",
                    actionsRowTestTag = "${rowTestTagPrefix}actions_${msg.id}",
                    onOpenActions = openActions,
                    badges = {
                        if (!isMuted && primarySet != null) {
                            ContactSetBadge(
                                set = primarySet,
                                modifier = Modifier.testTag("chat_set_badge_${msg.id}"),
                            )
                        }
                        if (isKeywordMatch) {
                            KeywordAlertBadge(
                                style = resolvedAlertStyle,
                                modifier = Modifier.testTag("chat_keyword_alert_badge_${msg.id}"),
                            )
                        }
                    },
                    bodyContent = {
                        if (renderQuickReplyButton != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    renderMessageBody()
                                }
                                renderQuickReplyButton()
                            }
                        } else {
                            renderMessageBody()
                        }
                    },
                )
                if (dividerIndex == idx) {
                    PreviousSessionDivider(onOpenFullLog = onOpenFullLog)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = if (msg.outgoing) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (msg.outgoing) Arrangement.End else Arrangement.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioCombinedClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = messageActionLabel,
                            onLongClickLabel = messageActionLabel,
                            onClick = openActions,
                            onLongClick = openActions,
                        )
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
                        .testTag("${rowTestTagPrefix}actions_${msg.id}"),
                ) {
                    Text(
                        text = highlightedSender,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = senderColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!isMuted && primarySet != null) {
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        ContactSetBadge(
                            set = primarySet,
                            modifier = Modifier.testTag("chat_set_badge_${msg.id}"),
                        )
                    }
                    if (time != null) {
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            text = "· $time",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                    if (isKeywordMatch) {
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        KeywordAlertBadge(
                            style = resolvedAlertStyle,
                            modifier = Modifier.testTag("chat_keyword_alert_badge_${msg.id}"),
                        )
                    }
                }
                val messageCustomAction = audioCustomAccessibilityAction(label = messageActionLabel) {
                    openActions()
                    true
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = rowSurfaceStyle.containerColor,
                    border = rowSurfaceStyle.border,
                    borderColor = rowSurfaceStyle.borderColor,
                    useDefaultBorder = rowSurfaceStyle.useDefaultBorder,
                    modifier = Modifier
                        .then(if (msg.outgoing) Modifier.widthIn(max = 320.dp) else Modifier.fillMaxWidth())
                        .clip(look.cardShape)
                        .chatTranscriptRowDecoration(rowSurfaceStyle)
                        .semantics {
                            if (isKeywordMatch) {
                                stateDescription = keywordAlertStateA11y
                            }
                            customActions = listOf(messageCustomAction)
                        }
                        .testTag("$rowTestTagPrefix${msg.id}"),
                ) {
                    if (renderQuickReplyButton != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = rowSurfaceStyle.startAccentBarWidth)
                                .padding(LocalLinkpointDensity.current.cardPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                renderMessageBody()
                            }
                            renderQuickReplyButton()
                        }
                    } else {
                        Column(
                            modifier = Modifier.padding(start = rowSurfaceStyle.startAccentBarWidth).padding(LocalLinkpointDensity.current.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            renderMessageBody()
                        }
                    }
                }
                if (dividerIndex == idx) {
                    PreviousSessionDivider(onOpenFullLog = onOpenFullLog)
                }
            }
        }
    }
    val movableEmptyState = rememberMovableSlot {
        LinkpointStateBlock(message = emptyMessage, modifier = Modifier.fillMaxWidth())
    }
    val movableFooter = rememberMovableSlot { footerContent?.invoke() }
    val renderCompactItems: @Composable () -> Unit = {
        CompactTranscriptItems(
            messages = messages,
            queuedMessages = queuedMessages,
            lures = lures,
            isConnected = isConnected,
            onCancelQueued = onCancelQueued,
            onAcceptLure = onAcceptLure,
            onDeclineLure = onDeclineLure,
            chatFontSize = chatFontSize,
            showChatTimestamps = showChatTimestamps,
            showChatTimestampSeconds = showChatTimestampSeconds,
            clockDisplayMode = clockDisplayMode,
            renderMessageItem = renderMessageItem,
        )
    }
    val compactColumnModifier = Modifier
        .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
        .fillMaxWidth()
        .testTag("chat_transcript_list")
        .padding(LocalLinkpointDensity.current.cardContentPadding)
    if (isUnifiedCompactScroll) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = compactColumnModifier,
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                if (headerContent != null) headerContent()
                if (isEmptyTranscript) movableEmptyState()
                renderCompactItems()
                if (footerContent != null) movableFooter()
            }
        }
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
            val availableHeight = maxHeight
            if (!constraints.hasBoundedHeight) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier = compactColumnModifier,
                        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    ) {
                        if (headerContent != null) headerContent()
                        if (isEmptyTranscript) movableEmptyState()
                        renderCompactItems()
                        if (footerContent != null) movableFooter()
                    }
                }
            } else {
                ResponsiveLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    listModifier = Modifier.testTag("chat_transcript_list"),
                    state = listState,
                    contentPadding = LocalLinkpointDensity.current.cardContentPadding,
                ) {
                    if (headerContent != null) item(key = "transcript_header") { headerContent() }
                    if (isEmptyTranscript) {
                        item(key = "transcript_empty_state") {
                            TranscriptEmptyStateSlot(emptyMessage, headerContent != null, availableHeight, movableEmptyState)
                        }
                    }
                    itemsIndexed(
                        messages,
                        key = { _, msg -> "${msg.mirroredReplyTarget?.keyTag ?: "local"}_${msg.id}" },
                    ) { idx, msg ->
                        renderMessageItem(idx, msg)
                    }
                    items(queuedMessages, key = { "queued_${it.clientId}" }) { queued ->
                        QueuedChatBubble(
                            queued = queued,
                            onCancel = onCancelQueued?.let { cancel -> { cancel(queued.clientId) } },
                            chatFontSize = chatFontSize,
                            showChatTimestamps = showChatTimestamps,
                            showChatTimestampSeconds = showChatTimestampSeconds,
                            clockDisplayMode = clockDisplayMode,
                        )
                    }
                    items(lures, key = { "lure_${it.id}" }) { item ->
                        LureCard(
                            lure = item.lure,
                            status = item.status,
                            isConnected = isConnected,
                            onAccept = { onAcceptLure?.invoke(item.lure) },
                            onDecline = { onDeclineLure?.invoke(item.lure) },
                        )
                    }
                    if (footerContent != null) item(key = "transcript_footer") { movableFooter() }
                }
                TranscriptJumpToBottomOverlay(
                    visible = !isEmptyTranscript && autoScroll.showJumpPill,
                    unreadBelowCount = autoScroll.unreadBelowCount,
                    onClick = autoScroll.jumpToBottom,
                    availableHeight = availableHeight,
                )
            }
        }
    }
}

@Composable
private fun CompactTranscriptItems(
    messages: List<TranscriptMessage>,
    queuedMessages: List<QueuedChatMessage>,
    lures: List<TranscriptLureItem>,
    isConnected: Boolean,
    onCancelQueued: ((String) -> Unit)?,
    onAcceptLure: ((PendingOffer.Lure) -> Unit)?,
    onDeclineLure: ((PendingOffer.Lure) -> Unit)?,
    chatFontSize: ChatFontSize,
    showChatTimestamps: Boolean,
    showChatTimestampSeconds: Boolean,
    clockDisplayMode: ClockDisplayMode,
    renderMessageItem: @Composable (Int, TranscriptMessage) -> Unit,
) {
    messages.forEachIndexed { idx, msg ->
        key("${msg.mirroredReplyTarget?.keyTag ?: "local"}_${msg.id}") {
            renderMessageItem(idx, msg)
        }
    }
    queuedMessages.forEach { queued ->
        key("queued_${queued.clientId}") {
            QueuedChatBubble(
                queued = queued,
                onCancel = onCancelQueued?.let { cancel -> { cancel(queued.clientId) } },
                chatFontSize = chatFontSize,
                showChatTimestamps = showChatTimestamps,
                showChatTimestampSeconds = showChatTimestampSeconds,
                clockDisplayMode = clockDisplayMode,
            )
        }
    }
    lures.forEach { item ->
        key("lure_${item.id}") {
            LureCard(
                lure = item.lure,
                status = item.status,
                isConnected = isConnected,
                onAccept = { onAcceptLure?.invoke(item.lure) },
                onDecline = { onDeclineLure?.invoke(item.lure) },
            )
        }
    }
}

@Composable
private fun TranscriptActionSheetHost(
    target: ChatMessageActionTarget,
    clipboardLabel: String,
    onDismiss: () -> Unit,
    onOpenProfile: ((id: UUID, name: String) -> Unit)?,
    onToggleBlock: ((id: UUID, name: String, isObject: Boolean, currentlyMuted: Boolean) -> Unit)?,
    onSendIm: ((id: UUID, name: String) -> Unit)?,
    onFocusCamera: ((id: UUID, name: String) -> Unit)?,
    onQuoteReply: ((ChatMessageActionTarget) -> Unit)?,
    onMentionSender: ((ChatMessageActionTarget) -> Unit)?,
    onTranslateMessage: ((messageId: Long, bodyText: String) -> Unit)?,
    onToggleOriginal: ((messageId: Long) -> Unit)?,
    onLinkClick: ((uri: String, sender: String) -> Unit)?,
    onClipToEvidenceLocker: ((ChatMessageActionTarget) -> Unit)?,
    onToggleBookmark: ((ChatMessageActionTarget) -> Unit)?,
) {
    val context = LocalContext.current
    val linkClipboardLabel = stringResource(FeatureSocialR.string.chat_link_clipboard_link_label)
    ChatMessageActionSheet(
        target = target,
        onDismiss = onDismiss,
        onOpenProfile = { id, name -> onOpenProfile?.invoke(id, name) },
        onCopyMessage = { body -> copyTextToClipboard(context, clipboardLabel, body) },
        onToggleBlock = { id, name, isObject, currentlyMuted ->
            onToggleBlock?.invoke(id, name, isObject, currentlyMuted)
        },
        onSendIm = onSendIm,
        onFocusCamera = onFocusCamera,
        onQuoteReply = onQuoteReply,
        onMentionSender = onMentionSender,
        onTranslateMessage = onTranslateMessage?.let { translate ->
            { action -> translate(action.messageId, action.bodyText) }
        },
        onToggleOriginal = onToggleOriginal,
        onOpenLink = onLinkClick?.let { handler ->
            { uri -> handler(uri, target.senderName) }
        },
        onCopyLink = { uri -> copyTextToClipboard(context, linkClipboardLabel, uri) },
        onClipToEvidenceLocker = onClipToEvidenceLocker,
        onToggleBookmark = onToggleBookmark,
    )
}

private fun buildChatMessageActionTarget(
    msg: TranscriptMessage,
    senderId: UUID?,
    canBlock: Boolean,
    isMuted: Boolean,
    canSendIm: Boolean,
    canFocusCamera: Boolean,
    canQuoteReply: Boolean,
    canMentionSender: Boolean,
    canTranslate: Boolean,
    translatedEntry: MessageTranslationState.Translated?,
    isBookmarked: Boolean,
): ChatMessageActionTarget = ChatMessageActionTarget(
    messageId = msg.id,
    senderId = senderId,
    senderName = msg.actionSenderName,
    bodyText = msg.bodyText,
    isOutgoing = msg.outgoing,
    isObject = msg.isObject,
    canBlock = canBlock,
    isMuted = isMuted,
    canSendIm = canSendIm,
    canFocusCamera = canFocusCamera,
    canQuoteReply = canQuoteReply,
    canMentionSender = canMentionSender,
    namesHidden = msg.namesHidden,
    canTranslate = canTranslate,
    isTranslated = translatedEntry != null,
    showingOriginal = translatedEntry?.showingOriginal == true,
    timestampMs = msg.timestampMs,
    channelLabel = when (msg.channel) {
        TranscriptChatChannel.LOCAL -> "Local"
        TranscriptChatChannel.IM -> "IM"
        TranscriptChatChannel.GROUP -> "Group"
    },
    isBookmarked = isBookmarked,
)

private fun buildTranscriptScrollItems(
    messages: List<TranscriptMessage>,
    queuedMessages: List<QueuedChatMessage>,
    lures: List<TranscriptLureItem>,
): List<TranscriptScrollItem> = buildList(messages.size + queuedMessages.size + lures.size) {
    messages.forEach {
        val scopeTag = it.mirroredReplyTarget?.keyTag ?: "local"
        add(TranscriptScrollItem(id = "msg_${scopeTag}_${it.id}", isOutgoing = it.outgoing))
    }
    queuedMessages.forEach { add(TranscriptScrollItem(id = "queued_${it.clientId}", isOutgoing = true)) }
    lures.forEach { add(TranscriptScrollItem(id = "lure_${it.id}", isOutgoing = false)) }
}

@Composable
@ReadOnlyComposable
private fun resolveTranscriptMessageBodyStyle(
    baseStyle: TextStyle,
    monoFontFamily: FontFamily,
    isCommandPromptChrome: Boolean,
    chatFontSize: ChatFontSize,
    dyslexiaReadingModeEnabled: Boolean,
    msg: TranscriptMessage,
): TextStyle = (
    if (isCommandPromptChrome && !dyslexiaReadingModeEnabled) {
        baseStyle.copy(fontFamily = monoFontFamily)
    } else {
        baseStyle
    }
    ).scaledBy(
    chatFontSize = chatFontSize,
    dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
).withChatRangeTypography(
    chatType = msg.chatType,
    channel = msg.channel,
    isSystem = msg.isSystem,
    dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
)

private val COMPACT_EMPTY_STATE_HEIGHT_THRESHOLD = 200.dp

@Composable
private fun TranscriptEmptyStateSlot(
    message: String,
    hasHeaderContent: Boolean,
    availableHeight: Dp,
    fallbackContent: @Composable () -> Unit,
) {
    if (hasHeaderContent && availableHeight < COMPACT_EMPTY_STATE_HEIGHT_THRESHOLD) {
        CompactTranscriptEmptyState(message = message)
    } else {
        fallbackContent()
    }
}

@Composable
private fun CompactTranscriptEmptyState(
    message: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_transcript_compact_empty_state")
            .padding(
                horizontal = look.densityTokens.compactSpacing,
                vertical = look.densityTokens.microSpacing,
            ),
        horizontalArrangement = Arrangement.spacedBy(
            look.densityTokens.compactSpacing,
            Alignment.CenterHorizontally,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = StatePrimitivesDefaults.defaultIcon(StateBlockKind.EMPTY),
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .weight(1f, fill = false)
                .linkpointPoliteStatus(),
        )
    }
}
