package app.linkpoint.viewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.searchHighlightColors
import app.linkpoint.viewer.ui.BackHandlerWithSoftKey
import app.linkpoint.viewer.ui.ImInboxFilter
import app.linkpoint.viewer.ui.SoftKeyPriority
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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
fun findCaseInsensitiveRanges(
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
fun computeTranscriptSearchMatches(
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
fun formatSearchMatchCounter(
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

/**
 * Hardware keyboard shortcut modifier: `Ctrl+F` opens inline search; `Escape` closes it when open.
 */
@Composable
fun Modifier.transcriptSearchKeyShortcuts(
    isOpen: Boolean,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit = LocalUiAudioFeedback.current,
): Modifier = this.onPreviewKeyEvent { keyEvent ->
    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when {
        keyEvent.isCtrlPressed && keyEvent.key == Key.F -> {
            performUiAudio(UiInteractionSound.DRAWER_OPEN)
            onOpen()
            true
        }

        shouldDismissOverlayOnKeyEvent(keyEvent.key, keyEvent.type, canDismiss = isOpen) -> {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            onClose()
            true
        }

        else -> false
    }
}

/**
 * Header Search toggle button matching the 48 dp touch target and active themed container design.
 */
@Composable
fun TranscriptSearchHeaderButton(
    isOpen: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val stateLabel = stringResource(
        if (isOpen) {
            ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")
        } else {
            ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")
        },
    )
    ThemedIconButton(
        onClick = onClick,
        stateDescription = stateLabel,
        activeContainer = isOpen,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag),
    ) {
        Icon(
            imageVector = LinkpointIcons.Action.Search,
            contentDescription = stringResource(
                if (isOpen) {
                    ViewerResourceBridge.stringResByName("chat_inline_search_close_cd", "Close search")
                } else {
                    ViewerResourceBridge.stringResByName("chat_inline_search_open_cd", "Search in conversation")
                },
            ),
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
    val highContrast = LocalHighContrastEnabled.current
    val searchHighlight = remember(
        cs.secondary,
        cs.onSecondary,
        cs.secondaryContainer,
        cs.onSecondaryContainer,
        cs.surface,
        cs.surfaceContainerLow,
        cs.surfaceContainer,
        cs.surfaceContainerHigh,
        cs.onSurface,
        cs.onSurfaceVariant,
        highContrast,
    ) {
        cs.searchHighlightColors(highContrast = highContrast)
    }
    return remember(text, searchQuery, activeOccurrenceIndex, searchHighlight) {
        val ranges = findCaseInsensitiveRanges(text, searchQuery)
        if (ranges.isEmpty()) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                append(text)
                ranges.forEachIndexed { idx, range ->
                    val style = if (idx == activeOccurrenceIndex) {
                        SpanStyle(
                            background = searchHighlight.activeBackground,
                            color = searchHighlight.activeForeground,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        SpanStyle(
                            background = searchHighlight.inactiveBackground,
                            color = searchHighlight.inactiveForeground,
                        )
                    }
                    addStyle(style = style, start = range.first, end = range.last + 1)
                }
            }
        }
    }
}

private val INLINE_TRANSCRIPT_SEARCH_STACK_BREAKPOINT = 380.dp
private const val INLINE_TRANSCRIPT_SEARCH_STACK_FONT_SCALE = 1.3f

fun shouldStackInlineTranscriptSearchControls(
    maxWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = maxWidth < INLINE_TRANSCRIPT_SEARCH_STACK_BREAKPOINT ||
    effectiveFontScale(fontScale, largeTypeEnabled) >= INLINE_TRANSCRIPT_SEARCH_STACK_FONT_SCALE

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
    worldInput: TextInputFocusController,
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

        !hasMatches -> stringResource(UiComponentsR.string.chat_inline_search_no_matches_announcement)

        else -> pluralStringResource(
            UiComponentsR.plurals.chat_inline_search_match_announcement,
            totalMatches,
            activeMatchIndex + 1,
            totalMatches,
        )
    }

    BackHandlerWithSoftKey(
        enabled = visible,
        softKeyRightLabel = viewerStringResource("shell_soft_key_close", "Close"),
        softKeyRightSound = UiInteractionSound.DRAWER_CLOSE,
        priority = if (LocalInsideModalWindow.current) SoftKeyPriority.MODAL else SoftKeyPriority.SCREEN,
        onBack = onClose,
    )

    LaunchedEffect(visible) {
        if (visible) {
            try {
                focusRequester.requestFocus()
            } catch (_: Exception) {
                // Focus target may not be attached yet in headless tests.
            }
        }
    }

    val motion = rememberEffectiveLinkpointMotion()
    AnimatedVisibility(
        visible = visible,
        enter = motion.expandEnterTransition(),
        exit = motion.shrinkExitTransition(),
        modifier = modifier,
    ) {
        val currentQuery = rememberUpdatedState(query)
        val currentOnQueryChange = rememberUpdatedState(onQueryChange)
        val currentHasQuery = rememberUpdatedState(hasQuery)
        val currentHasMatches = rememberUpdatedState(hasMatches)
        val currentOnPrevious = rememberUpdatedState(onPrevious)
        val currentWorldInput = rememberUpdatedState(worldInput)
        val currentTestTagPrefix = rememberUpdatedState(testTagPrefix)

        // Keep the input in a focus-preserving movable slot so switching between single-row and
        // stacked layouts preserves BasicTextField identity, FocusRequester, and soft keyboard focus.
        val searchFocusController = remember { MovableFocusController(null) }
        val searchInputField = rememberMovableSlot(focusController = searchFocusController) { inputModifier ->
            val inputCs = MaterialTheme.colorScheme
            val inputLook = LocalLinkpointLook.current
            val inputShape = inputLook.inputShape
            val placeholderText = viewerStringResource("chat_inline_search_placeholder", "Search messages…")
            val queryValue = currentQuery.value
            val searchEndPadding = resolveTranscriptSearchInputEndPadding(
                look = inputLook,
                isQueryEmpty = queryValue.isEmpty(),
            )
            val searchInteractionSource = remember { MutableInteractionSource() }
            Row(
                modifier = inputModifier
                    .heightIn(min = 48.dp)
                    .linkpointFocusRing(
                        interactionSource = searchInteractionSource,
                        shape = inputShape,
                    )
                    .themedInlineInputWell(
                        look = inputLook,
                        shape = inputShape,
                        containerColor = resolveLinkpointInlineTextFieldContainerColor(
                            look = inputLook,
                            colorScheme = inputCs,
                            explicitContainerColor = if (inputLook.look.card == CardStyle.TONAL) {
                                null
                            } else {
                                inputCs.surfaceContainerHigh
                            },
                        ),
                        borderColor = if (currentHasQuery.value) inputCs.secondary else inputCs.outlineVariant,
                        contentPadding = PaddingValues(
                            start = LocalLinkpointDensity.current.screenPadding,
                            end = searchEndPadding,
                        ),
                        testTag = "${currentTestTagPrefix.value}_search_input_well",
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(
                    LocalWorldInputController provides (LocalWorldInputController.current ?: currentWorldInput.value),
                ) {
                    BasicTextField(
                        value = queryValue,
                        onValueChange = { currentOnQueryChange.value(it) },
                        singleLine = true,
                        interactionSource = searchInteractionSource,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = inputCs.onSurface),
                        cursorBrush = SolidColor(inputCs.secondary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (currentHasMatches.value) currentOnPrevious.value()
                            },
                        ),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (queryValue.isEmpty()) {
                                    Text(
                                        text = placeholderText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = inputCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .linkpointFieldLabel(placeholderText)
                            .focusRequester(focusRequester)
                            .autoWorldTextInputFocus()
                            .testTag("${currentTestTagPrefix.value}_search_input"),
                    )
                }
                if (queryValue.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { currentOnQueryChange.value("") },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${currentTestTagPrefix.value}_search_clear"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(UiComponentsR.string.chat_inline_search_clear_cd),
                            tint = inputCs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_search_bar"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            val searchHorizontalPadding = resolveThemedCardRuleAwareHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (statusAnnouncement.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .linkpointPoliteStatus(statusAnnouncement)
                            .testTag("${testTagPrefix}_search_status_announcement"),
                    )
                }
                Column(
                    modifier = Modifier
                        .widthIn(
                            max = effectiveResponsiveMaxWidth(
                                maxWidth = 760.dp,
                                lookMeasure = LocalLinkpointLook.current.measure,
                            ),
                        )
                        .fillMaxWidth(),
                ) {
                    val bottomPadding = if (showSearchOlderLogs && onSearchOlderLogs != null) 2.dp else 6.dp
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val useStackedLayout = shouldStackInlineTranscriptSearchControls(
                            maxWidth = maxWidth,
                            fontScale = currentEffectiveFontScale(),
                        )
                        searchFocusController.onTransitionKey(useStackedLayout)
                        if (useStackedLayout) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = LocalLinkpointDensity.current.compactSpacing, bottom = bottomPadding),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                searchInputField(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = searchHorizontalPadding),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = searchHorizontalPadding, end = LocalLinkpointDensity.current.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Text(
                                        text = counterText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = LocalLinkpointDensity.current.compactSpacing)
                                            .testTag("${testTagPrefix}_search_counter"),
                                    )
                                    InlineTranscriptSearchNavigationButtons(
                                        hasMatches = hasMatches,
                                        onPrevious = onPrevious,
                                        onNext = onNext,
                                        onClose = onClose,
                                        testTagPrefix = testTagPrefix,
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = searchHorizontalPadding,
                                        end = LocalLinkpointDensity.current.microSpacing,
                                        top = LocalLinkpointDensity.current.compactSpacing,
                                        bottom = bottomPadding,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                searchInputField(Modifier.weight(1f))

                                Text(
                                    text = counterText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .padding(horizontal = LocalLinkpointDensity.current.compactSpacing)
                                        .testTag("${testTagPrefix}_search_counter"),
                                )

                                InlineTranscriptSearchNavigationButtons(
                                    hasMatches = hasMatches,
                                    onPrevious = onPrevious,
                                    onNext = onNext,
                                    onClose = onClose,
                                    testTagPrefix = testTagPrefix,
                                )
                            }
                        }
                    }

                    if (showSearchOlderLogs && onSearchOlderLogs != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LocalLinkpointDensity.current.microSpacing),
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
                                    text = stringResource(UiComponentsR.string.chat_inline_search_older_logs),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.primary,
                                )
                            }
                        }
                    }
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }
        }
    }
}

@Composable
private fun InlineTranscriptSearchNavigationButtons(
    hasMatches: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    testTagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    ThemedIconButton(
        onClick = onPrevious,
        enabled = hasMatches,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("${testTagPrefix}_search_prev"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.ChevronUp,
            contentDescription = stringResource(UiComponentsR.string.chat_inline_search_prev_cd),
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
            imageVector = LinkpointIcons.Nav.ChevronDown,
            contentDescription = stringResource(UiComponentsR.string.chat_inline_search_next_cd),
        )
    }

    ThemedIconButton(
        onClick = onClose,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("${testTagPrefix}_search_close"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Action.Close,
            contentDescription = viewerStringResource("chat_inline_search_close_cd", "Close search"),
            tint = cs.onSurfaceVariant,
        )
    }
}

/**
 * Pure-Kotlin filter predicate for 1:1 IM threads in the Messages inbox.
 */
fun matchesImInboxQuery(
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
fun matchesConferenceInboxQuery(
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
fun matchesConferenceInviteInboxQuery(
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
fun ImInboxFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    worldInput: TextInputFocusController,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = LocalLinkpointDensity.current.screenPadding,
    selectedFilter: ImInboxFilter = ImInboxFilter.ALL,
    onSelectFilter: ((ImInboxFilter) -> Unit)? = null,
    unreadCount: Int = 0,
    pinnedCount: Int = 0,
    snoozedCount: Int = 0,
    savedCount: Int = 0,
) {
    val density = LocalLinkpointDensity.current
    val filterLabel = viewerStringResource("chat_im_inbox_filter_placeholder", "Filter conversations…")
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        ThemedSearchTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text(filterLabel) },
            accessibilityLabel = filterLabel,
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    ThemedIconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("im_inbox_search_clear"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(UiComponentsR.string.chat_im_inbox_filter_clear_cd),
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = density.microSpacing)
                .worldTextInputFocus(worldInput)
                .testTag("im_inbox_search_input"),
        )
        if (onSelectFilter != null) {
            val filtersCd = stringResource(UiComponentsR.string.chat_im_inbox_filters_cd)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = filtersCd }
                    .testTag("im_inbox_filter_chips"),
                contentPadding = PaddingValues(horizontal = horizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(ImInboxFilter.entries, key = { it.wireKey }) { filter ->
                    val isSelected = selectedFilter == filter
                    val count = when (filter) {
                        ImInboxFilter.ALL -> 0
                        ImInboxFilter.UNREAD -> unreadCount
                        ImInboxFilter.PINNED -> pinnedCount
                        ImInboxFilter.SNOOZED -> snoozedCount
                        ImInboxFilter.SAVED -> savedCount
                    }
                    val baseLabel = when (filter) {
                        ImInboxFilter.ALL -> stringResource(UiComponentsR.string.chat_im_inbox_filter_all)
                        ImInboxFilter.UNREAD -> stringResource(UiComponentsR.string.chat_im_inbox_filter_unread)
                        ImInboxFilter.PINNED -> stringResource(UiComponentsR.string.chat_im_inbox_filter_pinned)
                        ImInboxFilter.SNOOZED -> stringResource(UiComponentsR.string.chat_im_inbox_filter_snoozed)
                        ImInboxFilter.SAVED -> stringResource(UiComponentsR.string.chat_im_inbox_filter_saved)
                    }
                    val chipText = if (count > 0) "$baseLabel ($count)" else baseLabel
                    ThemedChip(
                        onClick = { onSelectFilter(filter) },
                        selected = isSelected,
                        role = Role.Tab,
                        contentDescription = chipText,
                        leadingIcon = if (isSelected && filter == ImInboxFilter.ALL) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        label = {
                            Text(
                                text = chipText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("im_inbox_filter_chip_${filter.wireKey}"),
                    )
                }
            }
        }
    }
}

@Composable
fun ImInboxEmptyFilterState(
    query: String,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    emptyMessageOverride: String? = null,
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = density.screenPadding, vertical = density.sectionSpacing)
            .testTag("im_inbox_empty_filter_state"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = emptyMessageOverride ?: stringResource(UiComponentsR.string.chat_im_inbox_filter_empty, query.trim()),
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
            Text(stringResource(UiComponentsR.string.chat_im_inbox_filter_reset))
        }
    }
}

/**
 * Resolves the trailing end padding for the inline transcript search input row.
 * Under LCARS (`CardStyle.CAP`) with an empty query, applies `LcarsChromeTokens.pillInputEndClearance`
 * so placeholder text and cursor stay clear of the curved pill cap; when the 48 dp clear button is
 * visible or under non-LCARS styles, keeps `2.dp` end padding.
 */
fun resolveTranscriptSearchInputEndPadding(
    look: ResolvedLook,
    isQueryEmpty: Boolean,
): Dp = if (look.look.card == CardStyle.CAP && isQueryEmpty) {
    look.lcars.pillInputEndClearance
} else {
    2.dp
}
