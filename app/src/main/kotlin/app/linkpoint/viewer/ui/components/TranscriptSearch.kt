package app.linkpoint.viewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.R
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.subtleContainerTint
import java.util.UUID

enum class TranscriptSearchField {
    SENDER,
    BODY,
}

data class SearchableTranscriptItem(
    val messageIndex: Int,
    val messageId: Any,
    val senderHeader: String,
    val displayBody: String,
)

data class TranscriptSearchMatch(
    val messageIndex: Int,
    val messageId: Any,
    val field: TranscriptSearchField,
    val occurrenceIndex: Int,
    val start: Int,
    val end: Int,
)

/**
 * Finds all non-overlapping case-insensitive substring match ranges for [query] in [text].
 * Uses literal substring search (no regex syntax).
 */
internal fun findCaseInsensitiveRanges(
    text: String,
    query: String,
): List<IntRange> {
    val needle = query.trim()
    if (needle.isEmpty() || text.isEmpty() || needle.length > text.length) return emptyList()
    val ranges = ArrayList<IntRange>()
    var startIndex = 0
    while (startIndex <= text.length - needle.length) {
        val found = text.indexOf(needle, startIndex = startIndex, ignoreCase = true)
        if (found < 0) break
        ranges.add(found until (found + needle.length))
        startIndex = found + needle.length
    }
    return ranges
}

/**
 * Computes ordered in-memory search matches across sender headers and rendered message bodies.
 */
internal fun computeTranscriptSearchMatches(
    items: List<SearchableTranscriptItem>,
    query: String,
): List<TranscriptSearchMatch> {
    val needle = query.trim()
    if (needle.isEmpty() || items.isEmpty()) return emptyList()
    val matches = ArrayList<TranscriptSearchMatch>()
    for (item in items) {
        findCaseInsensitiveRanges(item.senderHeader, needle).forEachIndexed { occurrence, range ->
            matches.add(
                TranscriptSearchMatch(
                    messageIndex = item.messageIndex,
                    messageId = item.messageId,
                    field = TranscriptSearchField.SENDER,
                    occurrenceIndex = occurrence,
                    start = range.first,
                    end = range.last + 1,
                ),
            )
        }
        findCaseInsensitiveRanges(item.displayBody, needle).forEachIndexed { occurrence, range ->
            matches.add(
                TranscriptSearchMatch(
                    messageIndex = item.messageIndex,
                    messageId = item.messageId,
                    field = TranscriptSearchField.BODY,
                    occurrenceIndex = occurrence,
                    start = range.first,
                    end = range.last + 1,
                ),
            )
        }
    }
    return matches
}

/**
 * Formats the inline match position counter (1-based), e.g. `"2 / 5"` or `"0 / 0"`.
 */
internal fun formatSearchMatchCounter(
    activeIndex: Int,
    totalMatches: Int,
): String {
    if (totalMatches <= 0 || activeIndex !in 0 until totalMatches) return "0 / 0"
    return "${activeIndex + 1} / $totalMatches"
}

/**
 * Pure-Kotlin state holder for in-thread transcript search.
 */
@Stable
class TranscriptSearchState(
    initialOpen: Boolean = false,
    initialQuery: String = "",
    initialActiveMatchIndex: Int = -1,
    private val onStateChanged: ((isOpen: Boolean, query: String, activeMatchIndex: Int) -> Unit)? = null,
) {
    var isOpen: Boolean by mutableStateOf(initialOpen)
        private set

    var query: String by mutableStateOf(if (initialOpen) initialQuery else "")
        private set

    var activeMatchIndex: Int by mutableIntStateOf(
        if (initialOpen && initialQuery.isNotBlank()) initialActiveMatchIndex.coerceAtLeast(-1) else -1,
    )
        private set

    var navigationRevision: Int by mutableIntStateOf(0)
        private set

    private var lastSyncedQuery: String = if (initialOpen && initialQuery.isNotBlank() && initialActiveMatchIndex >= 0) {
        initialQuery.trim()
    } else {
        ""
    }

    private fun notifyStateChanged() {
        onStateChanged?.invoke(isOpen, query, activeMatchIndex)
    }

    fun open() {
        if (!isOpen) {
            isOpen = true
            notifyStateChanged()
        }
    }

    fun close() {
        val changed = isOpen || query.isNotEmpty() || activeMatchIndex != -1
        isOpen = false
        query = ""
        activeMatchIndex = -1
        lastSyncedQuery = ""
        if (changed) {
            notifyStateChanged()
        }
    }

    fun toggle() {
        if (isOpen) close() else open()
    }

    fun updateQuery(newQuery: String) {
        val prevQuery = query
        val prevIndex = activeMatchIndex
        query = newQuery
        if (newQuery.isBlank()) {
            activeMatchIndex = -1
            lastSyncedQuery = ""
        }
        if (query != prevQuery || activeMatchIndex != prevIndex) {
            notifyStateChanged()
        }
    }

    /**
     * Synchronizes [activeMatchIndex] with the latest computed [matches].
     * When the trimmed query changes, jumps to the newest match (`matches.lastIndex`).
     */
    fun syncMatches(matches: List<TranscriptSearchMatch>) {
        val prevIndex = activeMatchIndex
        val trimmed = query.trim()
        if (!isOpen || trimmed.isEmpty() || matches.isEmpty()) {
            activeMatchIndex = -1
            lastSyncedQuery = trimmed
            if (activeMatchIndex != prevIndex) {
                notifyStateChanged()
            }
            return
        }
        if (trimmed != lastSyncedQuery || activeMatchIndex !in matches.indices) {
            activeMatchIndex = matches.lastIndex
            lastSyncedQuery = trimmed
            navigationRevision++
            if (activeMatchIndex != prevIndex) {
                notifyStateChanged()
            }
        }
    }

    /**
     * Moves to the previous (older) match, wrapping from the first match to the last.
     */
    fun previousMatch(totalMatches: Int) {
        val prevIndex = activeMatchIndex
        if (totalMatches <= 0) {
            activeMatchIndex = -1
            if (activeMatchIndex != prevIndex) {
                notifyStateChanged()
            }
            return
        }
        activeMatchIndex = if (activeMatchIndex <= 0) {
            totalMatches - 1
        } else {
            activeMatchIndex - 1
        }
        navigationRevision++
        notifyStateChanged()
    }

    /**
     * Moves to the next (newer) match, wrapping from the last match to the first.
     */
    fun nextMatch(totalMatches: Int) {
        val prevIndex = activeMatchIndex
        if (totalMatches <= 0) {
            activeMatchIndex = -1
            if (activeMatchIndex != prevIndex) {
                notifyStateChanged()
            }
            return
        }
        activeMatchIndex = if (activeMatchIndex < 0 || activeMatchIndex >= totalMatches - 1) {
            0
        } else {
            activeMatchIndex + 1
        }
        navigationRevision++
        notifyStateChanged()
    }
}

@Composable
fun rememberTranscriptSearchState(conversationKey: Any?): TranscriptSearchState = remember(conversationKey) {
    TranscriptSearchState()
}

@Composable
fun rememberPersistedTranscriptSearchState(
    store: ChatNavigationStateStore,
    conversationKey: ChatConversationKey,
): TranscriptSearchState {
    val resetEpoch by store.resetEpoch.collectAsState()
    return remember(store, conversationKey, resetEpoch) {
        val persisted = store.transcriptSearchFor(conversationKey)
        TranscriptSearchState(
            initialOpen = persisted.isOpen,
            initialQuery = persisted.query,
            initialActiveMatchIndex = persisted.activeMatchIndex,
            onStateChanged = { isOpen, query, activeMatchIndex ->
                store.setTranscriptSearch(
                    key = conversationKey,
                    isOpen = isOpen,
                    query = query,
                    activeMatchIndex = activeMatchIndex,
                    expectedResetEpoch = resetEpoch,
                )
            },
        )
    }
}

/**
 * Hardware keyboard shortcut modifier: `Ctrl+F` opens inline search; `Escape` closes it when open.
 */
fun Modifier.transcriptSearchKeyShortcuts(
    isOpen: Boolean,
    onOpen: () -> Unit,
    onClose: () -> Unit,
): Modifier = onPreviewKeyEvent { keyEvent ->
    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when {
        keyEvent.isCtrlPressed && keyEvent.key == Key.F -> {
            onOpen()
            true
        }

        isOpen && keyEvent.key == Key.Escape -> {
            onClose()
            true
        }

        else -> false
    }
}

/**
 * Header Search toggle button matching the 48 dp touch target and active tinted circle design.
 */
@Composable
fun TranscriptSearchHeaderButton(
    isOpen: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedIconButton(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(
                if (isOpen) {
                    Modifier
                        .clip(CircleShape)
                        .background(cs.subtleContainerTint(ContainerTone.PRIMARY))
                } else {
                    Modifier
                },
            )
            .testTag(testTag),
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = stringResource(R.string.chat_inline_search_open_cd),
            tint = if (isOpen) cs.primary else cs.onSurfaceVariant,
        )
    }
}

/**
 * Builds an [AnnotatedString] with soft and active inline search highlights for plain text
 * such as sender headers or read-only message bodies.
 */
@Composable
fun buildSearchHighlightedText(
    text: String,
    searchQuery: String,
    activeOccurrenceIndex: Int?,
): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    val softBg = cs.secondary.copy(alpha = 0.25f)
    val activeBg = cs.secondary
    val activeFg = cs.onSecondary
    return remember(text, searchQuery, activeOccurrenceIndex, softBg, activeBg, activeFg) {
        val ranges = findCaseInsensitiveRanges(text, searchQuery)
        if (ranges.isEmpty()) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                append(text)
                ranges.forEachIndexed { idx, range ->
                    val style = if (idx == activeOccurrenceIndex) {
                        SpanStyle(
                            background = activeBg,
                            color = activeFg,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        SpanStyle(background = softBg)
                    }
                    addStyle(style = style, start = range.first, end = range.last + 1)
                }
            }
        }
    }
}

/**
 * Collapsible inline transcript search bar rendered above a live chat transcript.
 */
@Composable
fun InlineTranscriptSearchBar(
    visible: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    activeMatchIndex: Int,
    totalMatches: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    worldInput: WorldInputController,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    showSearchOlderLogs: Boolean = false,
    onSearchOlderLogs: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    val counterText = remember(activeMatchIndex, totalMatches) {
        formatSearchMatchCounter(activeMatchIndex, totalMatches)
    }
    val hasQuery = query.trim().isNotEmpty()
    val hasMatches = totalMatches > 0
    val statusAnnouncement = when {
        !visible || !hasQuery -> ""

        !hasMatches -> stringResource(R.string.chat_inline_search_no_matches_announcement)

        else -> pluralStringResource(
            R.plurals.chat_inline_search_match_announcement,
            totalMatches,
            activeMatchIndex + 1,
            totalMatches,
        )
    }

    LaunchedEffect(visible) {
        if (visible) {
            try {
                focusRequester.requestFocus()
            } catch (_: Exception) {
                // Focus target may not be attached yet in headless tests.
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        Surface(
            color = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_search_bar"),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (statusAnnouncement.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .linkpointPoliteStatus(statusAnnouncement)
                            .testTag("${testTagPrefix}_search_status_announcement"),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = if (showSearchOlderLogs && onSearchOlderLogs != null) 2.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val inputShape = MaterialTheme.shapes.small
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(inputShape)
                            .background(cs.surfaceContainerHigh)
                            .border(
                                width = 1.dp,
                                color = if (hasQuery) cs.secondary else cs.outlineVariant,
                                shape = inputShape,
                            )
                            .padding(start = 12.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.chat_inline_search_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = onQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                                cursorBrush = SolidColor(cs.secondary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        if (hasMatches) onPrevious()
                                    },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .worldTextInputFocus(worldInput)
                                    .testTag("${testTagPrefix}_search_input"),
                            )
                        }
                        if (query.isNotEmpty()) {
                            ThemedIconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("${testTagPrefix}_search_clear"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Cancel,
                                    contentDescription = stringResource(R.string.chat_inline_search_clear_cd),
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = counterText,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .testTag("${testTagPrefix}_search_counter"),
                    )

                    ThemedIconButton(
                        onClick = onPrevious,
                        enabled = hasMatches,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTagPrefix}_search_prev"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.chat_inline_search_prev_cd),
                        )
                    }

                    ThemedIconButton(
                        onClick = onNext,
                        enabled = hasMatches,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTagPrefix}_search_next"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.chat_inline_search_next_cd),
                        )
                    }

                    ThemedIconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTagPrefix}_search_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.chat_inline_search_close_cd),
                            tint = cs.onSurfaceVariant,
                        )
                    }
                }

                if (showSearchOlderLogs && onSearchOlderLogs != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedButton(
                            onClick = onSearchOlderLogs,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${testTagPrefix}_search_older_logs"),
                        ) {
                            Text(
                                text = stringResource(R.string.chat_inline_search_older_logs),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                            )
                        }
                    }
                }

                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

/**
 * Pure-Kotlin filter predicate for 1:1 IM threads in the Messages inbox.
 */
internal fun matchesImInboxQuery(
    query: String,
    displayName: String,
    peerName: String,
    preview: String,
): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return displayName.contains(needle, ignoreCase = true) ||
        peerName.contains(needle, ignoreCase = true) ||
        preview.contains(needle, ignoreCase = true)
}

/**
 * Pure-Kotlin filter predicate for Conference sessions in the Messages inbox.
 */
internal fun matchesConferenceInboxQuery(
    query: String,
    conference: ConferenceSession,
    knownNames: Map<UUID, String>,
    latestPreview: String?,
): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    if (conference.title.contains(needle, ignoreCase = true)) return true
    if (latestPreview != null && latestPreview.contains(needle, ignoreCase = true)) return true
    return conference.participantIds.any { pid ->
        knownNames[pid]?.contains(needle, ignoreCase = true) == true
    }
}

/**
 * Pure-Kotlin filter predicate for pending Conference invitations in the Messages inbox.
 */
internal fun matchesConferenceInviteInboxQuery(
    query: String,
    invite: PendingOffer.ConferenceInvitation,
): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return invite.fromName.contains(needle, ignoreCase = true) ||
        invite.sessionName.contains(needle, ignoreCase = true) ||
        invite.text.contains(needle, ignoreCase = true)
}

@Composable
internal fun ImInboxFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    worldInput: WorldInputController,
    modifier: Modifier = Modifier,
) {
    ThemedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.chat_im_inbox_filter_placeholder)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                ThemedIconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_inbox_search_clear"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Clear,
                        contentDescription = stringResource(R.string.chat_im_inbox_filter_clear_cd),
                    )
                }
            }
        } else {
            null
        },
        singleLine = true,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .worldTextInputFocus(worldInput)
            .testTag("im_inbox_search_input"),
    )
}

@Composable
internal fun ImInboxEmptyFilterState(
    query: String,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .testTag("im_inbox_empty_filter_state"),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.chat_im_inbox_filter_empty, query.trim()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        ThemedButton(
            onClick = onReset,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("im_inbox_filter_reset_button"),
        ) {
            Text(stringResource(R.string.chat_im_inbox_filter_reset))
        }
    }
}
