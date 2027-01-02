package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.ChatEmojiShortcodeMatcher
import app.linkpoint.core.chat.ChatGestureTriggerMatcher
import app.linkpoint.core.chat.ChatMentionMatcher
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.chat.EmojiEntry
import app.linkpoint.core.chat.EmojiShortcodeQuery
import app.linkpoint.core.chat.GestureTriggerQuery
import app.linkpoint.core.chat.GestureTriggerSuggestion
import app.linkpoint.core.chat.MentionCandidate
import app.linkpoint.core.chat.MentionQuery
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GestureSoundboardState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.voice.DictationState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Coordinates per-thread sent-message history recall (hardware Up/Down or Ctrl+Up/Down and touch
 * controls), `@mention` resident autocomplete, `:shortcode:` emoji autocomplete, `/trigger`
 * active gesture autocomplete, and local-chat slash / Firestorm command autocomplete for a chat
 * composer.
 */
class ChatComposerAssistController(
    val mentionSuggestions: List<MentionCandidate>,
    val activeMentionQuery: MentionQuery?,
    val emojiSuggestions: List<EmojiEntry>,
    val activeEmojiQuery: EmojiShortcodeQuery?,
    val gestureTriggerSuggestions: List<GestureTriggerSuggestion> = emptyList(),
    val activeGestureTriggerQuery: GestureTriggerQuery? = null,
    val slashCommandSuggestions: List<ChatSlashCommandSuggestion> = emptyList(),
    val activeSlashCommandQuery: ChatSlashCommandQuery? = null,
    val hasHistory: Boolean,
    val isRecalling: Boolean,
    val canRecallPrevious: Boolean,
    val canRecallNext: Boolean,
    val onFieldValueChange: (TextFieldValue) -> Unit,
    val handlePreviewKeyEvent: (KeyEvent) -> Boolean,
    val onRecallPrevious: () -> Unit,
    val onRecallNext: () -> Unit,
    val onSelectMention: (MentionCandidate) -> Unit,
    val onSelectEmoji: (EmojiEntry) -> Unit,
    val onInsertEmoji: (EmojiEntry) -> Unit,
    val onSelectGestureTrigger: (GestureTriggerSuggestion) -> Unit = {},
    val onPlayGestureTrigger: (GestureTriggerSuggestion) -> Unit = {},
    val onSelectSlashCommand: (ChatSlashCommandSuggestion) -> Unit = {},
    val recordSent: (String) -> Unit,
    private val handlePreviewKeyEventWithAudio: (KeyEvent, (UiInteractionSound) -> Unit) -> Boolean = { keyEvent, _ ->
        handlePreviewKeyEvent(keyEvent)
    },
) {
    fun handlePreviewKeyEvent(
        keyEvent: KeyEvent,
        performUiAudio: (UiInteractionSound) -> Unit,
    ): Boolean = handlePreviewKeyEventWithAudio(keyEvent, performUiAudio)
}

@Composable
fun rememberChatComposerAssistController(
    host: ViewerHost,
    threadKey: ChatDraftKey,
    autoReplace: ChatAutoReplaceController,
    performUiAudio: (UiInteractionSound) -> Unit = LocalUiAudioFeedback.current,
): ChatComposerAssistController {
    val isKeypadMode = LocalKeypadMode.current.isKeypadActive
    val focusManager = LocalFocusManager.current
    val allHistory by host.chatSentHistory.history.collectAsStateWithLifecycle()
    val recentEmojiShortcodes by host.recentEmojiShortcodes.collectAsStateWithLifecycle()
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val gesturesEnabled by host.gesturesEnabled.collectAsStateWithLifecycle()
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val soundboardRevision by host.gestureSoundboardStore.revision.collectAsStateWithLifecycle()
    val accountScope = host.activeAccountKey()
    val soundboardState by produceState(
        initialValue = GestureSoundboardState(),
        key1 = accountScope,
        key2 = soundboardRevision,
    ) {
        value = withContext(GestureSoundboardIo.dispatcher) {
            host.gestureSoundboardStore.load(accountScope)
        }
    }
    val historyLines = allHistory[threadKey].orEmpty()

    var recallIndex by remember(threadKey, historyLines) { mutableStateOf<Int?>(null) }
    var savedDraft by remember(threadKey, historyLines) { mutableStateOf<String?>(null) }

    val fieldValue = autoReplace.fieldValue

    val activeMentionQuery = remember(fieldValue.text, fieldValue.selection) {
        ChatMentionMatcher.extractMentionQuery(
            text = fieldValue.text,
            cursorPosition = fieldValue.selection.end,
            selectionStart = fieldValue.selection.start,
        )
    }

    val mentionSuggestions = if (activeMentionQuery == null) {
        emptyList()
    } else {
        rememberActiveMentionSuggestions(
            host = host,
            threadKey = threadKey,
            query = activeMentionQuery,
        )
    }

    // Preserve @mention priority and never suggest/mutate while IME composition is active.
    val activeEmojiQuery = remember(
        fieldValue.text,
        fieldValue.selection,
        fieldValue.composition,
        activeMentionQuery,
    ) {
        if (activeMentionQuery != null || fieldValue.composition != null) {
            null
        } else {
            ChatEmojiShortcodeMatcher.extractShortcodeQuery(
                text = fieldValue.text,
                cursorPosition = fieldValue.selection.end,
                selectionStart = fieldValue.selection.start,
            )
        }
    }

    val emojiSuggestions = remember(activeEmojiQuery, recentEmojiShortcodes) {
        val query = activeEmojiQuery ?: return@remember emptyList()
        EmojiDictionary.search(
            query = query.query,
            recentShortcodes = recentEmojiShortcodes,
            maxResults = ChatEmojiShortcodeMatcher.DEFAULT_MAX_RESULTS,
        )
    }

    val activeGestureTriggerQuery = remember(
        fieldValue.text,
        fieldValue.selection,
        fieldValue.composition,
        activeMentionQuery,
        activeEmojiQuery,
        gesturesEnabled,
        activeGestures,
    ) {
        if (
            !gesturesEnabled ||
            activeMentionQuery != null ||
            activeEmojiQuery != null ||
            fieldValue.composition != null ||
            activeGestures.isEmpty()
        ) {
            null
        } else {
            ChatGestureTriggerMatcher.extractTriggerQuery(
                text = fieldValue.text,
                cursorPosition = fieldValue.selection.end,
                selectionStart = fieldValue.selection.start,
                activeGestures = activeGestures,
            )
        }
    }

    val gestureTriggerSuggestions = remember(
        activeGestureTriggerQuery,
        activeGestures,
        soundboardState,
    ) {
        val query = activeGestureTriggerQuery ?: return@remember emptyList()
        ChatGestureTriggerMatcher.matchSuggestions(
            query = query,
            activeGestures = activeGestures,
            favoriteIds = soundboardState.favoriteIdSet,
            recentUsedAtMs = soundboardState.recentUsedAtMs,
            maxResults = ChatGestureTriggerMatcher.DEFAULT_MAX_RESULTS,
        )
    }

    val activeSlashCommandQuery = remember(
        threadKey,
        fieldValue.text,
        fieldValue.selection,
        fieldValue.composition,
        activeMentionQuery,
        activeEmojiQuery,
        chatBarCommandLineEnabled,
    ) {
        if (
            threadKey != ChatDraftKey.Local ||
            activeMentionQuery != null ||
            activeEmojiQuery != null ||
            fieldValue.composition != null
        ) {
            null
        } else {
            extractChatSlashCommandQuery(
                text = fieldValue.text,
                cursorPosition = fieldValue.selection.end,
                selectionStart = fieldValue.selection.start,
                commandLineEnabled = chatBarCommandLineEnabled,
            )
        }
    }

    val slashCommandSuggestions = remember(
        activeSlashCommandQuery,
        chatBarCommandLineEnabled,
    ) {
        val query = activeSlashCommandQuery ?: return@remember emptyList()
        matchChatSlashCommandSuggestions(
            query = query,
            commandLineEnabled = chatBarCommandLineEnabled,
            maxResults = DEFAULT_SLASH_COMMAND_MAX_RESULTS,
        )
    }

    val applyMentionNow: (TextFieldValue, MentionCandidate) -> Unit = { currentValue, candidate ->
        val query = ChatMentionMatcher.extractMentionQuery(
            text = currentValue.text,
            cursorPosition = currentValue.selection.end,
            selectionStart = currentValue.selection.start,
        )
        if (query != null) {
            val replacement = ChatMentionMatcher.applyMention(
                text = currentValue.text,
                query = query,
                candidate = candidate,
            )
            recallIndex = null
            savedDraft = null
            autoReplace.replaceFieldValue(
                TextFieldValue(
                    text = replacement.text,
                    selection = TextRange(replacement.cursorPosition),
                    composition = null,
                ),
            )
        }
    }

    val handleValueChange: (TextFieldValue) -> Unit = { incoming ->
        if (incoming.text != fieldValue.text) {
            recallIndex = null
            savedDraft = null
        }
        autoReplace.onFieldValueChange(incoming)
    }

    val canRecallPrevious = historyLines.isNotEmpty() && (recallIndex == null || recallIndex!! > 0)
    val canRecallNext = recallIndex != null

    val onRecallPrevious: () -> Unit = {
        if (historyLines.isNotEmpty()) {
            val current = recallIndex
            val targetIndex = when {
                current == null -> {
                    savedDraft = fieldValue.text
                    historyLines.lastIndex
                }

                current > 0 -> current - 1

                else -> null
            }
            if (targetIndex != null) {
                recallIndex = targetIndex
                val line = historyLines[targetIndex]
                autoReplace.replaceFieldValue(
                    TextFieldValue(
                        text = line,
                        selection = TextRange(line.length),
                    ),
                )
            }
        }
    }

    val onRecallNext: () -> Unit = {
        val current = recallIndex
        if (current != null) {
            if (current < historyLines.lastIndex) {
                val nextIndex = current + 1
                recallIndex = nextIndex
                val line = historyLines[nextIndex]
                autoReplace.replaceFieldValue(
                    TextFieldValue(
                        text = line,
                        selection = TextRange(line.length),
                    ),
                )
            } else {
                val restored = savedDraft.orEmpty()
                recallIndex = null
                savedDraft = null
                autoReplace.replaceFieldValue(
                    TextFieldValue(
                        text = restored,
                        selection = TextRange(restored.length),
                    ),
                )
            }
        }
    }

    val onSelectMention: (MentionCandidate) -> Unit = { candidate ->
        applyMentionNow(fieldValue, candidate)
    }

    val onSelectEmoji: (EmojiEntry) -> Unit = { entry ->
        if (fieldValue.composition == null) {
            val query = ChatEmojiShortcodeMatcher.extractShortcodeQuery(
                text = fieldValue.text,
                cursorPosition = fieldValue.selection.end,
                selectionStart = fieldValue.selection.start,
            )
            if (query != null) {
                val replacement = ChatEmojiShortcodeMatcher.applyShortcode(
                    text = fieldValue.text,
                    query = query,
                    entry = entry,
                )
                recallIndex = null
                savedDraft = null
                host.recordRecentEmoji(entry.shortcode)
                autoReplace.replaceFieldValue(
                    TextFieldValue(
                        text = replacement.text,
                        selection = TextRange(replacement.cursorPosition),
                        composition = null,
                    ),
                )
            }
        }
    }

    val onInsertEmoji: (EmojiEntry) -> Unit = { entry ->
        val replacement = ChatEmojiShortcodeMatcher.insertGlyph(
            text = fieldValue.text,
            selectionStart = fieldValue.selection.start,
            selectionEnd = fieldValue.selection.end,
            entry = entry,
        )
        recallIndex = null
        savedDraft = null
        host.recordRecentEmoji(entry.shortcode)
        autoReplace.replaceFieldValue(
            TextFieldValue(
                text = replacement.text,
                selection = TextRange(replacement.cursorPosition),
                composition = null,
            ),
        )
    }

    val onSelectGestureTrigger: (GestureTriggerSuggestion) -> Unit = { suggestion ->
        if (fieldValue.composition == null) {
            val query = ChatGestureTriggerMatcher.extractTriggerQuery(
                text = fieldValue.text,
                cursorPosition = fieldValue.selection.end,
                selectionStart = fieldValue.selection.start,
                activeGestures = activeGestures,
            )
            if (query != null) {
                val replacement = ChatGestureTriggerMatcher.applyTrigger(
                    text = fieldValue.text,
                    query = query,
                    suggestion = suggestion,
                )
                recallIndex = null
                savedDraft = null
                val usedAtMs = System.currentTimeMillis()
                host.scope.launch(GestureSoundboardIo.dispatcher) {
                    val _ = host.gestureSoundboardStore.recordUsage(
                        accountScope = accountScope,
                        gestureId = suggestion.gesture.itemId,
                        usedAtMs = usedAtMs,
                    )
                }
                autoReplace.replaceFieldValue(
                    TextFieldValue(
                        text = replacement.text,
                        selection = TextRange(replacement.cursorPosition),
                        composition = null,
                    ),
                )
            }
        }
    }

    val actionDispatcher = rememberWorldActionResultDispatcher()

    val onPlayGestureTrigger: (GestureTriggerSuggestion) -> Unit = { suggestion ->
        actionDispatcher.dispatchPlayGesture(
            host = host,
            gesture = suggestion.gesture,
            accountScope = accountScope,
            onSuccess = {
                if (fieldValue.composition == null) {
                    val query = ChatGestureTriggerMatcher.extractTriggerQuery(
                        text = fieldValue.text,
                        cursorPosition = fieldValue.selection.end,
                        selectionStart = fieldValue.selection.start,
                        activeGestures = activeGestures,
                    )
                    if (query != null) {
                        val (updatedText, updatedCursor) = ChatGestureTriggerMatcher.removeTriggerToken(
                            text = fieldValue.text,
                            query = query,
                        )
                        recallIndex = null
                        savedDraft = null
                        autoReplace.replaceFieldValue(
                            TextFieldValue(
                                text = updatedText,
                                selection = TextRange(updatedCursor),
                                composition = null,
                            ),
                        )
                    }
                }
            },
        )
    }

    val onSelectSlashCommand: (ChatSlashCommandSuggestion) -> Unit = { suggestion ->
        if (fieldValue.composition == null && !suggestion.isArgumentHint) {
            val query = extractChatSlashCommandQuery(
                text = fieldValue.text,
                cursorPosition = fieldValue.selection.end,
                selectionStart = fieldValue.selection.start,
                commandLineEnabled = chatBarCommandLineEnabled,
            )
            if (query != null && !query.isTypingArguments) {
                val replacement = applyChatSlashCommand(
                    text = fieldValue.text,
                    query = query,
                    suggestion = suggestion,
                )
                recallIndex = null
                savedDraft = null
                autoReplace.replaceFieldValue(
                    TextFieldValue(
                        text = replacement.text,
                        selection = TextRange(replacement.cursorPosition),
                        composition = null,
                    ),
                )
            }
        }
    }

    val handlePreviewKeyEventWithAudio: (KeyEvent, (UiInteractionSound) -> Unit) -> Boolean = { keyEvent, dispatchAudio ->
        dispatchChatComposerPreviewKeyEvent(
            keyEvent = keyEvent,
            dispatchAudio = dispatchAudio,
            fieldValue = fieldValue,
            mentionSuggestions = mentionSuggestions,
            emojiSuggestions = emojiSuggestions,
            gestureTriggerSuggestions = gestureTriggerSuggestions,
            slashCommandSuggestions = slashCommandSuggestions,
            isKeypadMode = isKeypadMode,
            focusManager = focusManager,
            canRecallPrevious = canRecallPrevious,
            canRecallNext = canRecallNext,
            onSelectMention = onSelectMention,
            onSelectEmoji = onSelectEmoji,
            onSelectGestureTrigger = onSelectGestureTrigger,
            onSelectSlashCommand = onSelectSlashCommand,
            onRecallPrevious = onRecallPrevious,
            onRecallNext = onRecallNext,
        )
    }

    val handlePreviewKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        handlePreviewKeyEventWithAudio(keyEvent, performUiAudio)
    }

    val recordSent: (String) -> Unit = { sentText ->
        recallIndex = null
        savedDraft = null
        host.chatSentHistory.record(threadKey, sentText)
    }

    return ChatComposerAssistController(
        mentionSuggestions = mentionSuggestions,
        activeMentionQuery = activeMentionQuery,
        emojiSuggestions = emojiSuggestions,
        activeEmojiQuery = activeEmojiQuery,
        gestureTriggerSuggestions = gestureTriggerSuggestions,
        activeGestureTriggerQuery = activeGestureTriggerQuery,
        slashCommandSuggestions = slashCommandSuggestions,
        activeSlashCommandQuery = activeSlashCommandQuery,
        hasHistory = historyLines.isNotEmpty(),
        isRecalling = recallIndex != null,
        canRecallPrevious = canRecallPrevious,
        canRecallNext = canRecallNext,
        onFieldValueChange = handleValueChange,
        handlePreviewKeyEvent = handlePreviewKeyEvent,
        onRecallPrevious = onRecallPrevious,
        onRecallNext = onRecallNext,
        onSelectMention = onSelectMention,
        onSelectEmoji = onSelectEmoji,
        onInsertEmoji = onInsertEmoji,
        onSelectGestureTrigger = onSelectGestureTrigger,
        onPlayGestureTrigger = onPlayGestureTrigger,
        onSelectSlashCommand = onSelectSlashCommand,
        recordSent = recordSent,
        handlePreviewKeyEventWithAudio = handlePreviewKeyEventWithAudio,
    )
}

private fun dispatchChatComposerPreviewKeyEvent(
    keyEvent: KeyEvent,
    dispatchAudio: (UiInteractionSound) -> Unit,
    fieldValue: TextFieldValue,
    mentionSuggestions: List<MentionCandidate>,
    emojiSuggestions: List<EmojiEntry>,
    gestureTriggerSuggestions: List<GestureTriggerSuggestion>,
    slashCommandSuggestions: List<ChatSlashCommandSuggestion>,
    isKeypadMode: Boolean,
    focusManager: FocusManager,
    canRecallPrevious: Boolean,
    canRecallNext: Boolean,
    onSelectMention: (MentionCandidate) -> Unit,
    onSelectEmoji: (EmojiEntry) -> Unit,
    onSelectGestureTrigger: (GestureTriggerSuggestion) -> Unit,
    onSelectSlashCommand: (ChatSlashCommandSuggestion) -> Unit,
    onRecallPrevious: () -> Unit,
    onRecallNext: () -> Unit,
): Boolean = if (keyEvent.type != KeyEventType.KeyDown) {
    false
} else if (
    mentionSuggestions.isNotEmpty() &&
    fieldValue.composition == null &&
    !keyEvent.isShiftPressed &&
    !keyEvent.isCtrlPressed &&
    !keyEvent.isAltPressed &&
    !keyEvent.isMetaPressed &&
    (keyEvent.key == Key.Tab || keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
) {
    dispatchAudio(UiInteractionSound.SELECTION_TICK)
    onSelectMention(mentionSuggestions.first())
    true
} else if (
    mentionSuggestions.isEmpty() &&
    emojiSuggestions.isNotEmpty() &&
    fieldValue.composition == null &&
    (keyEvent.key == Key.Tab || keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
) {
    dispatchAudio(UiInteractionSound.SELECTION_TICK)
    onSelectEmoji(emojiSuggestions.first())
    true
} else if (
    mentionSuggestions.isEmpty() &&
    emojiSuggestions.isEmpty() &&
    gestureTriggerSuggestions.isNotEmpty() &&
    fieldValue.composition == null &&
    keyEvent.key == Key.Tab
) {
    dispatchAudio(UiInteractionSound.SELECTION_TICK)
    onSelectGestureTrigger(gestureTriggerSuggestions.first())
    true
} else if (
    mentionSuggestions.isEmpty() &&
    emojiSuggestions.isEmpty() &&
    gestureTriggerSuggestions.isEmpty() &&
    slashCommandSuggestions.isNotEmpty() &&
    !slashCommandSuggestions.first().isArgumentHint &&
    fieldValue.composition == null &&
    keyEvent.key == Key.Tab
) {
    dispatchAudio(UiInteractionSound.SELECTION_TICK)
    onSelectSlashCommand(slashCommandSuggestions.first())
    true
} else if (
    !ChatMentionMatcher.shouldHandleHistoryKey(
        text = fieldValue.text,
        isCtrlPressed = keyEvent.isCtrlPressed,
        isKeypadMode = isKeypadMode,
    )
) {
    if (isKeypadMode && !keyEvent.isCtrlPressed && !fieldValue.text.contains('\n')) {
        when (keyEvent.key) {
            Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
            Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
            else -> false
        }
    } else {
        false
    }
} else {
    when (keyEvent.key) {
        Key.DirectionUp -> {
            if (canRecallPrevious) {
                dispatchAudio(UiInteractionSound.BUTTON_TAP)
                onRecallPrevious()
                true
            } else {
                false
            }
        }

        Key.DirectionDown -> {
            if (canRecallNext) {
                dispatchAudio(UiInteractionSound.BUTTON_TAP)
                onRecallNext()
                true
            } else {
                false
            }
        }

        else -> false
    }
}

@Composable
private fun rememberActiveMentionSuggestions(
    host: ViewerHost,
    threadKey: ChatDraftKey,
    query: MentionQuery,
): List<MentionCandidate> {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val canShowNames = if (rlvaEnabled) {
        val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
        remember(rlvaRestrictions) { host.session.rlva.canShowNames() }
    } else {
        true
    }
    if (!canShowNames) {
        return emptyList()
    }

    val selfId = host.session.selfId
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val groupRosters = if (threadKey is ChatDraftKey.Group) {
        host.session.groupSessionRosters.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val groupMembers = if (threadKey is ChatDraftKey.Group) {
        host.session.groupMembers.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val conferenceSessions = if (threadKey is ChatDraftKey.Conference) {
        host.session.conferenceSessions.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }

    val visibleCandidates = remember(
        threadKey,
        selfId,
        nearby,
        knownNames,
        groupRosters,
        groupMembers,
        conferenceSessions,
        canShowNames,
    ) {
        NearbyChatNamePolicy.mentionCandidates(
            buildMentionCandidates(
                threadKey = threadKey,
                selfId = selfId,
                nearby = nearby,
                knownNames = knownNames,
                groupRosters = groupRosters,
                groupMembers = groupMembers,
                conferenceSessions = conferenceSessions,
            ),
            canShowNames = canShowNames,
        )
    }

    return remember(query, visibleCandidates) {
        ChatMentionMatcher.matchCandidates(
            query = query.query,
            candidates = visibleCandidates,
        )
    }
}

private fun buildMentionCandidates(
    threadKey: ChatDraftKey,
    selfId: UUID?,
    nearby: List<app.linkpoint.core.model.NearbyAvatar>,
    knownNames: Map<UUID, String>,
    groupRosters: Map<UUID, Map<UUID, app.linkpoint.core.model.GroupSessionParticipant>>,
    groupMembers: Map<UUID, app.linkpoint.core.model.GroupMembersState>,
    conferenceSessions: Map<UUID, app.linkpoint.core.model.ConferenceSession>,
): List<MentionCandidate> {
    val result = ArrayList<MentionCandidate>()
    val nearbyDistanceById = HashMap<UUID, Double>(nearby.size)
    for (avatar in nearby) {
        if (avatar.id == selfId) continue
        val dist = avatar.distance?.takeIf { it.isFinite() && it >= 0.0 }
        if (dist != null) {
            nearbyDistanceById[avatar.id] = dist
        }
        val name = avatar.name?.takeIf { it.isNotBlank() } ?: knownNames[avatar.id]
        if (!name.isNullOrBlank()) {
            result.add(
                MentionCandidate(
                    id = avatar.id,
                    displayName = name,
                    distanceMeters = dist,
                ),
            )
        }
    }

    when (threadKey) {
        ChatDraftKey.Local -> Unit

        is ChatDraftKey.Im -> {
            if (threadKey.peerId != selfId) {
                val peerName = knownNames[threadKey.peerId]
                if (!peerName.isNullOrBlank()) {
                    result.add(
                        MentionCandidate(
                            id = threadKey.peerId,
                            displayName = peerName,
                            distanceMeters = nearbyDistanceById[threadKey.peerId],
                        ),
                    )
                }
            }
        }

        is ChatDraftKey.Group -> {
            val activeRoster = groupRosters[threadKey.groupId].orEmpty()
            for (participant in activeRoster.values) {
                if (participant.agentId == selfId) continue
                val resolved = participant.name.takeIf { it.isNotBlank() && it != "—" }
                    ?: knownNames[participant.agentId]
                if (!resolved.isNullOrBlank()) {
                    result.add(
                        MentionCandidate(
                            id = participant.agentId,
                            displayName = resolved,
                            distanceMeters = nearbyDistanceById[participant.agentId],
                        ),
                    )
                }
            }
            val rosterState = groupMembers[threadKey.groupId]
            if (rosterState != null) {
                for (member in rosterState.members) {
                    if (member.agentId == selfId) continue
                    val resolved = knownNames[member.agentId]
                    if (!resolved.isNullOrBlank()) {
                        result.add(
                            MentionCandidate(
                                id = member.agentId,
                                displayName = resolved,
                                distanceMeters = nearbyDistanceById[member.agentId],
                            ),
                        )
                    }
                }
            }
        }

        is ChatDraftKey.Conference -> {
            val conference = conferenceSessions[threadKey.sessionId]
            if (conference != null) {
                for (pid in conference.participantIds) {
                    if (pid == selfId) continue
                    val resolved = conference.participantNames[pid]?.takeIf { it.isNotBlank() && it != "—" }
                        ?: knownNames[pid]
                    if (!resolved.isNullOrBlank()) {
                        result.add(
                            MentionCandidate(
                                id = pid,
                                displayName = resolved,
                                distanceMeters = nearbyDistanceById[pid],
                            ),
                        )
                    }
                }
            }
        }
    }

    return result
}

fun shouldShowChatComposerAssistStrip(
    showMentions: Boolean,
    showEmojis: Boolean,
    showGestureTriggers: Boolean,
    showHistory: Boolean,
    showSlashCommands: Boolean = false,
): Boolean = showMentions || showEmojis || showGestureTriggers || showSlashCommands || showHistory

/**
 * Compact suggestion and history-recall strip sitting above chat composers.
 *
 * Renders only while autocomplete suggestions (`@mention`, `:emoji:`, `/gesture`, or local slash
 * commands) or active sent-message history recall are present, collapsing to zero height when idle.
 */
@Composable
fun ChatComposerAssistStrip(
    controller: ChatComposerAssistController,
    modifier: Modifier = Modifier,
    surfaceRole: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
) {
    val showMentions = controller.mentionSuggestions.isNotEmpty()
    val showEmojis = !showMentions && controller.emojiSuggestions.isNotEmpty()
    val showGestureTriggers = !showMentions && !showEmojis && controller.gestureTriggerSuggestions.isNotEmpty()
    val showSlashCommands = !showMentions && !showEmojis && controller.slashCommandSuggestions.isNotEmpty()
    val showHistory = controller.isRecalling
    if (!shouldShowChatComposerAssistStrip(showMentions, showEmojis, showGestureTriggers, showHistory, showSlashCommands)) return

    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = surfaceRole,
        containerColor = cs.surfaceContainer,
        contentColor = cs.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_composer_assist_strip"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            if (showMentions) {
                ThemedFlowActionRow(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_mention_strip"),
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.listSpacing / 2,
                ) {
                    controller.mentionSuggestions.forEachIndexed { index, candidate ->
                        MentionSuggestionChip(
                            candidate = candidate,
                            highlighted = index == 0,
                            onClick = { controller.onSelectMention(candidate) },
                        )
                    }
                }
            } else if (showEmojis) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_emoji_strip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    controller.emojiSuggestions.forEachIndexed { index, entry ->
                        EmojiSuggestionChip(
                            entry = entry,
                            highlighted = index == 0,
                            onClick = { controller.onSelectEmoji(entry) },
                        )
                    }
                }
            } else if (showGestureTriggers && showSlashCommands) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.testTag("chat_gesture_trigger_strip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        controller.gestureTriggerSuggestions.forEachIndexed { index, suggestion ->
                            GestureTriggerSuggestionChip(
                                suggestion = suggestion,
                                highlighted = index == 0,
                                onInsert = { controller.onSelectGestureTrigger(suggestion) },
                                onPlayNow = { controller.onPlayGestureTrigger(suggestion) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.testTag("chat_slash_command_strip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        controller.slashCommandSuggestions.forEach { suggestion ->
                            SlashCommandSuggestionChip(
                                suggestion = suggestion,
                                highlighted = false,
                                onClick = { controller.onSelectSlashCommand(suggestion) },
                            )
                        }
                    }
                }
            } else if (showGestureTriggers) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_gesture_trigger_strip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    controller.gestureTriggerSuggestions.forEachIndexed { index, suggestion ->
                        GestureTriggerSuggestionChip(
                            suggestion = suggestion,
                            highlighted = index == 0,
                            onInsert = { controller.onSelectGestureTrigger(suggestion) },
                            onPlayNow = { controller.onPlayGestureTrigger(suggestion) },
                        )
                    }
                }
            } else if (showSlashCommands) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_slash_command_strip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    controller.slashCommandSuggestions.forEachIndexed { index, suggestion ->
                        SlashCommandSuggestionChip(
                            suggestion = suggestion,
                            highlighted = index == 0,
                            onClick = { controller.onSelectSlashCommand(suggestion) },
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(FeatureSocialR.string.social_chat_history_recalling),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = density.listSpacing / 2),
                )
            }

            if (showHistory) {
                val stateTokens = rememberThemedControlStateTokens()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start,
                ) {
                    ThemedIconButton(
                        onClick = controller.onRecallPrevious,
                        enabled = controller.canRecallPrevious,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("chat_history_recall_prev"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronUp,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_chat_history_prev_cd", "Previous sent message")),
                            tint = if (controller.canRecallPrevious) {
                                contentCs.onSurface
                            } else {
                                stateTokens.iconButtonDisabledContentColor
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = controller.onRecallNext,
                        enabled = controller.canRecallNext,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("chat_history_recall_next"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = stringResource(FeatureSocialR.string.social_chat_history_next_cd),
                            tint = if (controller.canRecallNext) {
                                contentCs.onSurface
                            } else {
                                stateTokens.iconButtonDisabledContentColor
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MentionSuggestionChip(
    candidate: MentionCandidate,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val roundedMeters = candidate.distanceMeters?.roundToInt()
    val chipDescription = if (roundedMeters != null) {
        pluralStringResource(FeatureSocialR.plurals.social_chat_mention_chip_distance_cd, roundedMeters, candidate.displayName, roundedMeters)
    } else {
        stringResource(FeatureSocialR.string.social_chat_mention_chip_cd, candidate.displayName)
    }

    ThemedChip(
        onClick = onClick,
        selected = highlighted,
        label = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
            ) {
                Text(
                    text = "@${candidate.displayName}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (roundedMeters != null) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("social_chat_mention_distance_short", "· %1\$dm"), roundedMeters),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = chipDescription
            }
            .testTag("chat_mention_chip_${candidate.id}"),
    )
}

@Composable
private fun EmojiSuggestionChip(
    entry: EmojiEntry,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val chipDescription = stringResource(
        FeatureSocialR.string.social_chat_emoji_chip_cd,
        entry.glyph,
        entry.formattedShortcode,
    )
    ThemedChip(
        onClick = onClick,
        selected = highlighted,
        label = {
            Text(
                text = "${entry.glyph} ${entry.formattedShortcode}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = chipDescription
            }
            .testTag("chat_emoji_chip_${entry.shortcode}"),
    )
}

@Composable
private fun GestureTriggerSuggestionChip(
    suggestion: GestureTriggerSuggestion,
    highlighted: Boolean,
    onInsert: () -> Unit,
    onPlayNow: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val chipDescription = stringResource(
        FeatureSocialR.string.social_chat_gesture_chip_cd,
        suggestion.trigger,
        suggestion.displayName,
    )
    val playDescription = stringResource(
        FeatureSocialR.string.social_chat_gesture_play_cd,
        suggestion.displayName,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        ThemedChip(
            onClick = onInsert,
            selected = highlighted,
            leadingIcon = if (suggestion.isFavorite) {
                {
                    Icon(
                        imageVector = LinkpointIcons.Action.Favorite,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
            } else {
                null
            },
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = suggestion.trigger,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!suggestion.displayName.equals(suggestion.trigger, ignoreCase = true)) {
                        Text(
                            text = suggestion.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = chipDescription
                }
                .testTag("chat_gesture_chip_${suggestion.gesture.itemId}"),
        )
        ThemedIconButton(
            onClick = onPlayNow,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("chat_gesture_play_${suggestion.gesture.itemId}"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.Play,
                contentDescription = playDescription,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SlashCommandSuggestionChip(
    suggestion: ChatSlashCommandSuggestion,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val chipDescription = if (suggestion.isArgumentHint) {
        stringResource(
            FeatureSocialR.string.social_chat_slash_command_hint_cd,
            suggestion.syntaxTemplate,
            suggestion.description,
        )
    } else {
        stringResource(
            FeatureSocialR.string.social_chat_slash_command_chip_cd,
            suggestion.syntaxTemplate,
            suggestion.description,
        )
    }
    ThemedChip(
        onClick = { if (!suggestion.isArgumentHint) onClick() },
        selected = highlighted,
        label = {
            Column(
                verticalArrangement = Arrangement.spacedBy(density.microSpacing / 2),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = suggestion.displayToken,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (suggestion.argsSyntax.isNotEmpty()) {
                        Text(
                            text = suggestion.argsSyntax,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = suggestion.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = chipDescription
            }
            .testTag(
                if (suggestion.isArgumentHint) {
                    "chat_slash_command_hint_${suggestion.spec.token}"
                } else {
                    "chat_slash_command_chip_${suggestion.spec.token}"
                },
            ),
    )
}

fun filterLocalChatEntries(chat: List<ChatEntry>): List<ChatEntry> = chat.filter {
    it.kind == ChatKind.LOCAL ||
        it.kind == ChatKind.OBJECT_IM ||
        it.kind == ChatKind.SYSTEM
}

fun filterImChatEntries(chat: List<ChatEntry>): List<ChatEntry> = chat.filter { it.kind == ChatKind.IM }

@Composable
fun ScopedChatStreamCollector(
    chatFlow: StateFlow<List<ChatEntry>>,
    filter: (List<ChatEntry>) -> List<ChatEntry>,
    onComposed: (() -> Unit)? = null,
    content: @Composable (List<ChatEntry>) -> Unit,
) {
    onComposed?.invoke()
    val initial = remember(chatFlow, filter) { filter(chatFlow.value) }
    val filteredFlow = remember(chatFlow, filter) {
        chatFlow.map(filter).distinctUntilChanged()
    }
    val lines by filteredFlow.collectAsStateWithLifecycle(initialValue = initial)
    content(lines)
}

@Composable
fun ChatRootLiveRegionAnnouncer(host: ViewerHost) {
    val chat by host.session.chat.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNearbyNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val hiddenSenderFallback = stringResource(ViewerResourceBridge.stringResByName("social_people_radar_legend_resident", "Resident"))
    val chatAnnounceLabels = chatAnnouncementLabels()
    val coalescer = remember(chatAnnounceLabels) { ChatAnnouncementCoalescer(labels = chatAnnounceLabels) }
    var liveAnnouncement by remember { mutableStateOf("") }
    var pendingVersion by remember { mutableIntStateOf(0) }

    val unknownSenderFallback = stringResource(ViewerResourceBridge.stringResByName("system_dialog_unknown_fallback", "Unknown"))

    LaunchedEffect(chat, mutedIds, hideNearbyNames, hiddenSenderFallback, unknownSenderFallback) {
        val announceSender: (ChatEntry) -> String = { entry ->
            if (entry.kind == ChatKind.LOCAL || entry.kind == ChatKind.OBJECT_IM) {
                NearbyChatNamePolicy.displaySender(
                    name = entry.fromName,
                    senderId = entry.fromId,
                    selfId = host.session.selfId,
                    isObject = entry.kind == ChatKind.OBJECT_IM,
                    canShowNames = !hideNearbyNames,
                    localizedFallback = hiddenSenderFallback,
                )
            } else {
                entry.fromName.ifBlank { unknownSenderFallback }
            }
        }
        if (coalescer.ingest(chat, mutedIds, senderDisplay = announceSender)) {
            val now = System.currentTimeMillis()
            val immediate = coalescer.flush(now)
            if (immediate != null) {
                liveAnnouncement = immediate
            } else {
                pendingVersion++
            }
        }
    }

    LaunchedEffect(pendingVersion) {
        if (coalescer.hasPending) {
            val waitMs = coalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            coalescer.flush(System.currentTimeMillis(), force = true)?.let {
                liveAnnouncement = it
            }
        }
    }

    if (liveAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(liveAnnouncement),
        )
    }
}

@Composable
fun ChatComposerDictationBanner(
    listeningState: DictationState.Listening,
) {
    val cs = MaterialTheme.colorScheme
    val listeningLabel = if (listeningState.voiceMicTemporarilyMuted) {
        stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_listening_voice_muted)
    } else {
        stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_listening)
    }
    ThemedInlineStatusBanner(
        message = listeningLabel,
        tone = StatusBadgeTone.PRIMARY,
        icon = LinkpointIcons.Media.VoiceMic,
        textStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        liveRegionAnnouncement = listeningLabel,
        modifier = Modifier
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("chat_composer_dictate_status"),
    )
}

@Composable
fun WorldChatBarBanners(
    commandError: String?,
    autoReplace: ChatAutoReplaceController,
    composerAssist: ChatComposerAssistController,
    replyTranslateEnabled: Boolean,
    effectiveReplyLanguage: String,
    outgoingPreview: OutgoingTranslationPreviewState,
    onPickLanguage: () -> Unit,
    onCloseReplyTranslate: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    commandError?.let { err ->
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = LocalLinkpointLook.current.tileShape,
            containerColor = cs.errorContainer,
            contentColor = cs.onErrorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("world_chat_error")
                .linkpointAssertiveAlert(),
        ) {
            Text(
                text = err,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            )
        }
    }

    ChatAutoReplaceUndoBanner(
        edit = autoReplace.pendingUndo,
        onUndo = autoReplace.onUndo,
        surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
    )

    if (replyTranslateEnabled) {
        OutgoingTranslationPreviewStrip(
            replyLanguageCode = effectiveReplyLanguage,
            previewState = outgoingPreview,
            onPickLanguage = onPickLanguage,
            onClose = onCloseReplyTranslate,
            surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        )
    }

    ChatComposerAssistStrip(
        controller = composerAssist,
        surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
    )
}
