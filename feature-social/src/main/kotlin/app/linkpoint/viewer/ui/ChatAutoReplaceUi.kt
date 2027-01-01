package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.AutoReplaceEdit
import app.linkpoint.core.chat.AutoReplaceSuppression
import app.linkpoint.core.chat.ChatAutoReplaceEngine
import app.linkpoint.core.chat.ChatEmojiShortcodeMatcher
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveAccessibleTimeoutMs
import kotlinx.coroutines.delay
import app.linkpoint.feature.social.R as FeatureSocialR

private const val AUTO_REPLACE_UNDO_TIMEOUT_MS = 6_000L
private const val MAX_PENDING_TEXT_DISPATCHES = 32

private class ExternalTextSyncState(
    var lastObservedExternalText: String,
    var lastDispatchedText: String? = null,
    val pendingDispatches: ArrayDeque<String> = ArrayDeque(),
) {
    fun recordDispatch(dispatched: String) {
        lastDispatchedText = dispatched
        if (pendingDispatches.lastOrNull() != dispatched) {
            if (pendingDispatches.size >= MAX_PENDING_TEXT_DISPATCHES) {
                val _ = pendingDispatches.removeFirst()
            }
            pendingDispatches.addLast(dispatched)
        }
    }

    fun consumeInFlightMatch(externalText: String): Boolean {
        val matchIndex = pendingDispatches.indexOf(externalText)
        if (matchIndex < 0) return false
        repeat(matchIndex + 1) {
            val _ = pendingDispatches.removeFirst()
        }
        return true
    }

    fun consumeBlankEcho(activeBlankText: String) {
        while (pendingDispatches.isNotEmpty() && pendingDispatches.first() != activeBlankText) {
            val _ = pendingDispatches.removeFirst()
        }
        if (pendingDispatches.firstOrNull() == activeBlankText) {
            val _ = pendingDispatches.removeFirst()
        }
    }

    fun clearPending() {
        lastDispatchedText = null
        pendingDispatches.clear()
    }
}

/**
 * Coordinates live word-boundary auto-replace, IME composing-span deferral, one-tap Undo,
 * undone-token suppression, and send-time final-word expansion for a chat input field.
 */
class ChatAutoReplaceController(
    val fieldValue: TextFieldValue,
    val pendingUndo: AutoReplaceEdit?,
    val onFieldValueChange: (TextFieldValue) -> Unit,
    val replaceFieldValue: (TextFieldValue) -> Unit,
    val onUndo: () -> Unit,
    val expandForSend: (String) -> String,
    val resetTransientState: () -> Unit,
    val clearFieldValue: () -> Unit = {},
)

@Composable
fun rememberChatAutoReplaceController(
    host: ViewerHost,
    text: String,
    onTextChange: (String) -> Unit,
    isLocalChat: Boolean,
    resetKey: Any = Unit,
): ChatAutoReplaceController {
    val autoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val autoReplaceLists by host.chatAutoReplaceLists.collectAsStateWithLifecycle()
    val commandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()

    var fieldValue by remember(resetKey) {
        mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length)))
    }
    var pendingUndo by remember(resetKey) { mutableStateOf<AutoReplaceEdit?>(null) }
    var suppressed by remember(resetKey) { mutableStateOf<AutoReplaceSuppression?>(null) }
    val syncState = remember(resetKey) {
        ExternalTextSyncState(lastObservedExternalText = text)
    }

    // Reconcile only genuine external state changes (e.g. clear on send, dictation, smart reply,
    // SLURL drop, or draft switch). Ignore stale async draft emissions and empty echoes for active
    // whitespace-only drafts pruned by ChatDraftStore.
    if (text != syncState.lastObservedExternalText) {
        syncState.lastObservedExternalText = text
        val isInFlightEcho = syncState.consumeInFlightMatch(text)
        val isBlankDraftEcho = text.isEmpty() &&
            fieldValue.text.isBlank() &&
            fieldValue.text == syncState.lastDispatchedText
        if (isBlankDraftEcho) {
            syncState.consumeBlankEcho(fieldValue.text)
        } else if (!isInFlightEcho && fieldValue.text != text) {
            fieldValue = TextFieldValue(text = text, selection = TextRange(text.length))
            syncState.clearPending()
            if (text.isEmpty()) {
                pendingUndo = null
                suppressed = null
            }
        }
    }

    // Clear pending Undo chip when Auto-Replace is turned off.
    LaunchedEffect(autoReplaceEnabled) {
        if (!autoReplaceEnabled) {
            pendingUndo = null
        }
    }

    // Auto-dismiss Undo banner after an accessible timeout so it stays unobtrusive.
    val accessibilityManager = LocalAccessibilityManager.current
    val undoTimeoutMs = resolveAccessibleTimeoutMs(
        baseTimeoutMs = AUTO_REPLACE_UNDO_TIMEOUT_MS,
        accessibilityManager = accessibilityManager,
        containsText = true,
        containsControls = true,
    )
    LaunchedEffect(pendingUndo, undoTimeoutMs) {
        if (pendingUndo != null) {
            delay(undoTimeoutMs)
            pendingUndo = null
        }
    }

    val isViewerCommand: (String) -> Boolean = remember(commandLineEnabled) {
        { raw -> isViewerChatBarCommandInput(raw, commandLineEnabled) }
    }

    val dispatchText: (String) -> Unit = { updatedText ->
        syncState.recordDispatch(updatedText)
        onTextChange(updatedText)
    }

    val handleValueChange: (TextFieldValue) -> Unit = { incoming ->
        val previousText = fieldValue.text
        val currentSuppression = suppressed?.takeIf { sup ->
            sup.startIndex + sup.keyword.length <= incoming.text.length &&
                incoming.text.regionMatches(sup.startIndex, sup.keyword, 0, sup.keyword.length)
        }
        if (currentSuppression != suppressed) {
            suppressed = currentSuppression
        }

        // Never mutate text while an Android IME composing span is active.
        if (incoming.composition != null) {
            fieldValue = incoming
            if (incoming.text != previousText) {
                dispatchText(incoming.text)
            }
        } else {
            // Intercept exact :shortcode: completion before ChatAutoReplaceEngine runs so the closing
            // colon (in TRAILING_BOUNDARY_PUNCTUATION) never triggers conflicting word replacements
            // or auto-replace undo banners.
            val emojiCommit = ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
                previousText = previousText,
                currentText = incoming.text,
                cursorPosition = incoming.selection.end,
                selectionStart = incoming.selection.start,
            )
            if (emojiCommit != null) {
                fieldValue = TextFieldValue(
                    text = emojiCommit.text,
                    selection = TextRange(emojiCommit.cursorPosition),
                    composition = null,
                )
                pendingUndo = null
                host.recordRecentEmoji(emojiCommit.entry.shortcode)
                dispatchText(emojiCommit.text)
            } else if (!autoReplaceEnabled || autoReplaceLists.isEmpty()) {
                fieldValue = incoming
                if (incoming.text != previousText) {
                    dispatchText(incoming.text)
                }
            } else {
                val edit = ChatAutoReplaceEngine.tryLiveReplace(
                    previousText = previousText,
                    currentText = incoming.text,
                    cursorPosition = incoming.selection.end,
                    lists = autoReplaceLists,
                    isLocalChat = isLocalChat,
                    commandLineEnabled = commandLineEnabled,
                    isViewerCommandInput = isViewerCommand,
                    suppressed = currentSuppression,
                )
                if (edit != null) {
                    fieldValue = TextFieldValue(
                        text = edit.text,
                        selection = TextRange(edit.cursorPosition),
                    )
                    pendingUndo = edit
                    dispatchText(edit.text)
                } else {
                    fieldValue = incoming
                    if (incoming.text != previousText) {
                        if (pendingUndo != null && incoming.text.length < previousText.length) {
                            pendingUndo = null
                        }
                        dispatchText(incoming.text)
                    }
                }
            }
        }
    }

    val handleUndo: () -> Unit = {
        val edit = pendingUndo
        if (edit != null) {
            fieldValue = TextFieldValue(
                text = edit.originalText,
                selection = TextRange(edit.originalCursorPosition.coerceIn(0, edit.originalText.length)),
            )
            suppressed = AutoReplaceSuppression(
                startIndex = edit.replacementStart,
                keyword = edit.originalKeyword,
            )
            pendingUndo = null
            dispatchText(edit.originalText)
        }
    }

    val expandForSend: (String) -> String = { outgoing ->
        if (!autoReplaceEnabled || autoReplaceLists.isEmpty()) {
            outgoing
        } else {
            ChatAutoReplaceEngine.expandFinalWordOnSend(
                text = outgoing,
                lists = autoReplaceLists,
                isLocalChat = isLocalChat,
                commandLineEnabled = commandLineEnabled,
                isViewerCommandInput = isViewerCommand,
                suppressed = suppressed,
            )
        }
    }

    val replaceFieldValue: (TextFieldValue) -> Unit = { updated ->
        val previousText = fieldValue.text
        fieldValue = updated
        pendingUndo = null
        if (updated.text != previousText || updated.text != text) {
            dispatchText(updated.text)
        }
    }

    val resetTransient: () -> Unit = {
        pendingUndo = null
        suppressed = null
    }

    val clearFieldValue: () -> Unit = {
        fieldValue = TextFieldValue("")
        pendingUndo = null
        suppressed = null
        syncState.clearPending()
    }

    return ChatAutoReplaceController(
        fieldValue = fieldValue,
        pendingUndo = pendingUndo,
        onFieldValueChange = handleValueChange,
        replaceFieldValue = replaceFieldValue,
        onUndo = handleUndo,
        expandForSend = expandForSend,
        resetTransientState = resetTransient,
        clearFieldValue = clearFieldValue,
    )
}

/**
 * Compact transient one-tap Undo banner shown above chat composers after a live auto-replace.
 * Keeps the Undo action at a 48dp minimum touch target to match [AccessibleControlsDefaults].
 */
@Composable
fun ChatAutoReplaceUndoBanner(
    edit: AutoReplaceEdit?,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    surfaceRole: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
) {
    if (edit == null) return
    val summary = stringResource(
        FeatureSocialR.string.social_chat_auto_replace_banner_summary,
        edit.originalKeyword,
        edit.replacementText,
    )
    ThemedInlineStatusBanner(
        message = summary,
        tone = StatusBadgeTone.NEUTRAL,
        icon = null,
        textStyle = MaterialTheme.typography.labelMedium,
        liveRegionAnnouncement = summary,
        modifier = modifier.testTag("chat_autoreplace_undo_banner"),
        trailingAction = {
            ThemedButton(
                onClick = onUndo,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("chat_autoreplace_undo_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Undo,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(FeatureSocialR.string.social_chat_auto_replace_undo),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = LocalLinkpointDensity.current.microSpacing),
                )
            }
        },
    )
}
