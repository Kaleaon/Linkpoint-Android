package app.linkpoint.viewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SearchHighlightColors
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.searchHighlightColors
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val EMBEDDED_TOKEN_PREFIX = "[[Embedded #"
private const val EMBEDDED_TOKEN_SEPARATOR = ": "
private const val EMBEDDED_TOKEN_SUFFIX = "]]"

/**
 * Ordered search match inside a notecard body or paragraph list.
 */
data class NotecardSearchMatch(
    val start: Int,
    val end: Int,
    val paragraphIndex: Int = 0,
    val occurrenceInParagraph: Int = 0,
) {
    val range: IntRange get() = start until end
}

/**
 * Result of a single-match or replace-all operation on an editable notecard body.
 */
data class NotecardReplaceResult(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
    val replacedCount: Int,
    val rejectedForByteLimit: Boolean = false,
    val resultingByteCount: Int = NotecardParser.utf8ByteCount(text),
)

/**
 * Finds all `[[Embedded #<index>: <name>]]` placeholder token ranges produced by
 * [NotecardParser.encodeBodyForEditing]. Uses a single linear scan without regex.
 */
fun findNotecardEmbeddedTokenRanges(text: String): List<IntRange> {
    if (text.length < EMBEDDED_TOKEN_PREFIX.length + EMBEDDED_TOKEN_SEPARATOR.length + EMBEDDED_TOKEN_SUFFIX.length + 2) {
        return emptyList()
    }
    val ranges = ArrayList<IntRange>()
    var pos = 0
    while (pos < text.length) {
        val start = text.indexOf(EMBEDDED_TOKEN_PREFIX, startIndex = pos)
        if (start < 0) break
        var digitIdx = start + EMBEDDED_TOKEN_PREFIX.length
        val digitsStart = digitIdx
        while (digitIdx < text.length && text[digitIdx] in '0'..'9') {
            digitIdx++
        }
        if (digitIdx == digitsStart || !text.startsWith(EMBEDDED_TOKEN_SEPARATOR, startIndex = digitIdx)) {
            pos = start + 1
            continue
        }
        val labelStart = digitIdx + EMBEDDED_TOKEN_SEPARATOR.length
        val closeIdx = text.indexOf(EMBEDDED_TOKEN_SUFFIX, startIndex = labelStart)
        if (closeIdx <= labelStart) {
            pos = start + 1
            continue
        }
        var hasLineBreak = false
        for (i in labelStart until closeIdx) {
            val ch = text[i]
            if (ch == '\n' || ch == '\r') {
                hasLineBreak = true
                break
            }
        }
        if (hasLineBreak) {
            pos = start + 1
            continue
        }
        val endExclusive = closeIdx + EMBEDDED_TOKEN_SUFFIX.length
        ranges.add(start until endExclusive)
        pos = endExclusive
    }
    return ranges
}

private fun rangesOverlap(a: IntRange, b: IntRange): Boolean = a.first <= b.last && b.first <= a.last

private fun findCaseSensitiveRanges(
    text: String,
    query: String,
): List<IntRange> {
    val needle = query.trim()
    if (needle.isEmpty() || text.isEmpty() || needle.length > text.length) return emptyList()
    val ranges = ArrayList<IntRange>()
    var startIndex = 0
    while (startIndex <= text.length - needle.length) {
        val found = text.indexOf(needle, startIndex = startIndex, ignoreCase = false)
        if (found < 0) break
        ranges.add(found until (found + needle.length))
        startIndex = found + needle.length
    }
    return ranges
}

/**
 * Finds all non-overlapping literal substring match ranges for [query] in [text].
 * Reuses [findCaseInsensitiveRanges] when [matchCase] is `false`.
 * When [protectEmbeddedTokens] is `true`, skips any match overlapping an
 * `[[Embedded #<index>: <name>]]` placeholder token.
 */
fun findNotecardMatchRanges(
    text: String,
    query: String,
    matchCase: Boolean = false,
    protectEmbeddedTokens: Boolean = false,
): List<IntRange> {
    val rawRanges = if (matchCase) {
        findCaseSensitiveRanges(text, query)
    } else {
        findCaseInsensitiveRanges(text, query)
    }
    if (!protectEmbeddedTokens || rawRanges.isEmpty()) return rawRanges
    val protectedRanges = findNotecardEmbeddedTokenRanges(text)
    if (protectedRanges.isEmpty()) return rawRanges
    return rawRanges.filter { matchRange ->
        protectedRanges.none { tokenRange -> rangesOverlap(matchRange, tokenRange) }
    }
}

/**
 * Computes ordered matches across paragraph strings for `NotecardReaderBottomSheet`.
 */
fun computeNotecardParagraphMatches(
    paragraphs: List<String>,
    query: String,
    matchCase: Boolean = false,
): List<NotecardSearchMatch> {
    if (query.trim().isEmpty() || paragraphs.isEmpty()) return emptyList()
    val matches = ArrayList<NotecardSearchMatch>()
    paragraphs.forEachIndexed { paragraphIndex, paragraph ->
        findNotecardMatchRanges(
            text = paragraph,
            query = query,
            matchCase = matchCase,
            protectEmbeddedTokens = false,
        ).forEachIndexed { occurrence, range ->
            matches.add(
                NotecardSearchMatch(
                    start = range.first,
                    end = range.last + 1,
                    paragraphIndex = paragraphIndex,
                    occurrenceInParagraph = occurrence,
                ),
            )
        }
    }
    return matches
}

/**
 * Replaces a single [matchRange] inside [text] with [replacement], skipping protected
 * `[[Embedded #<index>: <name>]]` tokens when [protectEmbeddedTokens] is `true` and validating
 * UTF-8 size against [maxUtf8Bytes] when supplied.
 */
fun replaceNotecardMatch(
    text: String,
    matchRange: IntRange,
    replacement: String,
    protectEmbeddedTokens: Boolean = true,
    maxUtf8Bytes: Int? = null,
    wireBodyResolver: ((String) -> String)? = null,
): NotecardReplaceResult {
    val start = matchRange.first
    val endExclusive = matchRange.last + 1
    if (start < 0 || endExclusive > text.length || start >= endExclusive) {
        return NotecardReplaceResult(
            text = text,
            selectionStart = text.length,
            selectionEnd = text.length,
            replacedCount = 0,
        )
    }
    if (protectEmbeddedTokens) {
        val protectedRanges = findNotecardEmbeddedTokenRanges(text)
        if (protectedRanges.any { tokenRange -> rangesOverlap(matchRange, tokenRange) }) {
            return NotecardReplaceResult(
                text = text,
                selectionStart = start,
                selectionEnd = endExclusive,
                replacedCount = 0,
            )
        }
    }
    val candidate = buildString(text.length - (endExclusive - start) + replacement.length) {
        append(text, 0, start)
        append(replacement)
        append(text, endExclusive, text.length)
    }
    val resolvedPayload = wireBodyResolver?.invoke(candidate) ?: candidate
    val byteCount = NotecardParser.utf8ByteCount(resolvedPayload)
    if (maxUtf8Bytes != null && byteCount > maxUtf8Bytes) {
        return NotecardReplaceResult(
            text = text,
            selectionStart = start,
            selectionEnd = endExclusive,
            replacedCount = 0,
            rejectedForByteLimit = true,
            resultingByteCount = byteCount,
        )
    }
    val cursorEnd = start + replacement.length
    return NotecardReplaceResult(
        text = candidate,
        selectionStart = cursorEnd,
        selectionEnd = cursorEnd,
        replacedCount = 1,
        rejectedForByteLimit = false,
        resultingByteCount = byteCount,
    )
}

/**
 * Replaces all literal matches for [query] in [text] with [replacement], skipping protected
 * `[[Embedded #<index>: <name>]]` tokens when [protectEmbeddedTokens] is `true` and validating
 * UTF-8 size against [maxUtf8Bytes] when supplied.
 */
fun replaceAllNotecardMatches(
    text: String,
    query: String,
    replacement: String,
    matchCase: Boolean = false,
    protectEmbeddedTokens: Boolean = true,
    maxUtf8Bytes: Int? = null,
    wireBodyResolver: ((String) -> String)? = null,
): NotecardReplaceResult {
    val matches = findNotecardMatchRanges(
        text = text,
        query = query,
        matchCase = matchCase,
        protectEmbeddedTokens = protectEmbeddedTokens,
    )
    if (matches.isEmpty()) {
        val currentPayload = wireBodyResolver?.invoke(text) ?: text
        return NotecardReplaceResult(
            text = text,
            selectionStart = text.length,
            selectionEnd = text.length,
            replacedCount = 0,
            rejectedForByteLimit = false,
            resultingByteCount = NotecardParser.utf8ByteCount(currentPayload),
        )
    }
    val sb = StringBuilder(text.length + matches.size * (replacement.length - query.trim().length).coerceAtLeast(0))
    var lastCopied = 0
    var lastCursorEnd = 0
    for (range in matches) {
        sb.append(text, lastCopied, range.first)
        sb.append(replacement)
        lastCursorEnd = sb.length
        lastCopied = range.last + 1
    }
    sb.append(text, lastCopied, text.length)
    val candidate = sb.toString()
    val resolvedPayload = wireBodyResolver?.invoke(candidate) ?: candidate
    val byteCount = NotecardParser.utf8ByteCount(resolvedPayload)
    if (maxUtf8Bytes != null && byteCount > maxUtf8Bytes) {
        return NotecardReplaceResult(
            text = text,
            selectionStart = matches.first().first,
            selectionEnd = matches.first().last + 1,
            replacedCount = 0,
            rejectedForByteLimit = true,
            resultingByteCount = byteCount,
        )
    }
    return NotecardReplaceResult(
        text = candidate,
        selectionStart = lastCursorEnd,
        selectionEnd = lastCursorEnd,
        replacedCount = matches.size,
        rejectedForByteLimit = false,
        resultingByteCount = byteCount,
    )
}

/**
 * Pure-Kotlin state holder for notecard find and find-and-replace bars.
 */
@Stable
class NotecardFindReplaceState(
    initialOpen: Boolean = false,
    initialQuery: String = "",
    initialReplacement: String = "",
    initialMatchCase: Boolean = false,
) {
    var isOpen: Boolean by mutableStateOf(initialOpen)
        private set

    var query: String by mutableStateOf(if (initialOpen) initialQuery else "")
        private set

    var replacement: String by mutableStateOf(if (initialOpen) initialReplacement else "")
        private set

    var matchCase: Boolean by mutableStateOf(initialMatchCase)
        private set

    var activeMatchIndex: Int by mutableIntStateOf(-1)
        private set

    var navigationRevision: Int by mutableIntStateOf(0)
        private set

    private var lastSyncedQuery: String = ""
    private var lastSyncedMatchCase: Boolean = initialMatchCase

    fun open() {
        isOpen = true
    }

    fun close() {
        isOpen = false
        query = ""
        activeMatchIndex = -1
        lastSyncedQuery = ""
    }

    fun toggle() {
        if (isOpen) close() else open()
    }

    fun updateQuery(newQuery: String) {
        query = newQuery
        if (newQuery.isBlank()) {
            activeMatchIndex = -1
            lastSyncedQuery = ""
        }
    }

    fun updateReplacement(newReplacement: String) {
        replacement = newReplacement
    }

    fun toggleMatchCase() {
        matchCase = !matchCase
    }

    fun setActiveMatchIndex(index: Int, totalMatches: Int) {
        activeMatchIndex = if (totalMatches <= 0 || index !in 0 until totalMatches) {
            -1
        } else {
            index
        }
        navigationRevision++
    }

    /**
     * Synchronizes [activeMatchIndex] against the latest match count.
     * Defaults to the first match (`0`) when the query or case-sensitivity changes.
     */
    fun syncMatches(totalMatches: Int) {
        val trimmed = query.trim()
        if (!isOpen || trimmed.isEmpty() || totalMatches <= 0) {
            activeMatchIndex = -1
            lastSyncedQuery = trimmed
            lastSyncedMatchCase = matchCase
            return
        }
        if (trimmed != lastSyncedQuery || matchCase != lastSyncedMatchCase || activeMatchIndex !in 0 until totalMatches) {
            activeMatchIndex = 0
            lastSyncedQuery = trimmed
            lastSyncedMatchCase = matchCase
            navigationRevision++
        }
    }

    /** Moves to the previous match, wrapping from the first match to the last. */
    fun previousMatch(totalMatches: Int) {
        if (totalMatches <= 0) {
            activeMatchIndex = -1
            return
        }
        activeMatchIndex = if (activeMatchIndex <= 0) {
            totalMatches - 1
        } else {
            activeMatchIndex - 1
        }
        navigationRevision++
    }

    /** Moves to the next match, wrapping from the last match to the first. */
    fun nextMatch(totalMatches: Int) {
        if (totalMatches <= 0) {
            activeMatchIndex = -1
            return
        }
        activeMatchIndex = if (activeMatchIndex < 0 || activeMatchIndex >= totalMatches - 1) {
            0
        } else {
            activeMatchIndex + 1
        }
        navigationRevision++
    }
}

/**
 * Builds an [AnnotatedString] with WCAG-checked search highlights, reusing
 * [buildSearchHighlightedText] for standard case-insensitive plain text and adding optional
 * case-sensitive matching and protected embedded-token styling.
 */
@Composable
fun buildNotecardHighlightedText(
    text: String,
    searchQuery: String,
    matchCase: Boolean,
    activeOccurrenceIndex: Int?,
    protectEmbeddedTokens: Boolean = false,
): AnnotatedString {
    if (!matchCase && !protectEmbeddedTokens) {
        return buildSearchHighlightedText(
            text = text,
            searchQuery = searchQuery,
            activeOccurrenceIndex = activeOccurrenceIndex,
        )
    }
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
    val tokenTint = cs.primary
    return remember(text, searchQuery, matchCase, activeOccurrenceIndex, protectEmbeddedTokens, searchHighlight, tokenTint) {
        buildNotecardHighlightedAnnotatedString(
            text = text,
            searchQuery = searchQuery,
            matchCase = matchCase,
            activeOccurrenceIndex = activeOccurrenceIndex,
            protectEmbeddedTokens = protectEmbeddedTokens,
            searchHighlight = searchHighlight,
            embeddedTokenTint = tokenTint,
        )
    }
}

internal fun buildNotecardHighlightedAnnotatedString(
    text: String,
    searchQuery: String,
    matchCase: Boolean,
    activeOccurrenceIndex: Int?,
    protectEmbeddedTokens: Boolean,
    searchHighlight: SearchHighlightColors,
    embeddedTokenTint: Color,
): AnnotatedString {
    val ranges = findNotecardMatchRanges(
        text = text,
        query = searchQuery,
        matchCase = matchCase,
        protectEmbeddedTokens = protectEmbeddedTokens,
    )
    val tokenRanges = if (protectEmbeddedTokens) findNotecardEmbeddedTokenRanges(text) else emptyList()
    if (ranges.isEmpty() && tokenRanges.isEmpty()) {
        return AnnotatedString(text)
    }
    return buildAnnotatedString {
        append(text)
        tokenRanges.forEach { range ->
            addStyle(
                style = SpanStyle(color = embeddedTokenTint),
                start = range.first,
                end = range.last + 1,
            )
        }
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

/**
 * [VisualTransformation] that renders live match highlights and protected embedded-token styling
 * inside `NotecardEditorDialog`'s body `ThemedTextField` without altering offsets.
 */
class NotecardSearchHighlightVisualTransformation(
    private val searchQuery: String,
    private val matchCase: Boolean,
    private val activeMatchIndex: Int?,
    private val searchHighlight: SearchHighlightColors,
    private val embeddedTokenTint: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText = TransformedText(
        text = buildNotecardHighlightedAnnotatedString(
            text = text.text,
            searchQuery = searchQuery,
            matchCase = matchCase,
            activeOccurrenceIndex = activeMatchIndex,
            protectEmbeddedTokens = true,
            searchHighlight = searchHighlight,
            embeddedTokenTint = embeddedTokenTint,
        ),
        offsetMapping = OffsetMapping.Identity,
    )
}

/**
 * Header Search toggle button for `NotecardReaderBottomSheet` and `NotecardEditorDialog`.
 * Maintains a 48 dp minimum touch target and active container styling.
 */
@Composable
fun NotecardSearchHeaderButton(
    isOpen: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    supportsReplace: Boolean = false,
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
                when {
                    isOpen -> ViewerResourceBridge.stringResByName("chat_inline_search_close_cd", "Close search")
                    supportsReplace -> UiComponentsR.string.notecard_find_replace_open_cd
                    else -> UiComponentsR.string.notecard_find_open_cd
                },
            ),
            tint = if (isOpen) cs.primary else cs.onSurfaceVariant,
        )
    }
}

/**
 * Collapsible inline Find (and optional Replace) bar shared by `NotecardReaderBottomSheet` and
 * `NotecardEditorDialog`. Preserves 48 dp touch targets, stacks cleanly below 380 dp width or at
 * large font scales, and keeps `worldTextInputFocus` attached to text inputs.
 */
@Composable
fun NotecardFindReplaceBar(
    visible: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    activeMatchIndex: Int,
    totalMatches: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    worldInput: TextInputFocusController? = LocalWorldInputController.current,
    showReplace: Boolean = false,
    replacement: String = "",
    onReplacementChange: ((String) -> Unit)? = null,
    onReplace: (() -> Unit)? = null,
    onReplaceAll: (() -> Unit)? = null,
    replaceEnabled: Boolean = true,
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

    LaunchedEffect(visible) {
        if (visible) {
            focusRequester.requestFocusSafely()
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
        val currentOnNext = rememberUpdatedState(onNext)
        val currentCounterText = rememberUpdatedState(counterText)
        val currentWorldInput = rememberUpdatedState(worldInput)
        val currentTestTagPrefix = rememberUpdatedState(testTagPrefix)
        val currentReplacement = rememberUpdatedState(replacement)
        val currentOnReplacementChange = rememberUpdatedState(onReplacementChange)
        val currentOnReplace = rememberUpdatedState(onReplace)
        val currentReplaceEnabled = rememberUpdatedState(replaceEnabled)

        val findFocusController = remember { MovableFocusController(null) }
        val findInputField = rememberMovableSlot(focusController = findFocusController) { inputModifier ->
            NotecardInlineInputWell(
                value = currentQuery.value,
                onValueChange = { currentOnQueryChange.value(it) },
                placeholder = stringResource(UiComponentsR.string.notecard_find_placeholder),
                hasAccentBorder = currentHasQuery.value,
                imeAction = ImeAction.Search,
                onImeAction = {
                    if (currentHasMatches.value) currentOnNext.value()
                },
                worldInput = currentWorldInput.value,
                inputTestTag = "${currentTestTagPrefix.value}_find_input",
                wellTestTag = "${currentTestTagPrefix.value}_find_input_well",
                focusRequester = focusRequester,
                trailingContent = {
                    val trailingCs = MaterialTheme.colorScheme
                    Text(
                        text = currentCounterText.value,
                        style = MaterialTheme.typography.labelSmall,
                        color = trailingCs.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = LocalLinkpointDensity.current.compactSpacing)
                            .testTag("${currentTestTagPrefix.value}_find_counter"),
                    )
                    if (currentQuery.value.isNotEmpty()) {
                        ThemedIconButton(
                            onClick = { currentOnQueryChange.value("") },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("${currentTestTagPrefix.value}_find_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(UiComponentsR.string.chat_inline_search_clear_cd),
                                tint = trailingCs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                modifier = inputModifier,
            )
        }

        val replaceFocusController = remember { MovableFocusController(null) }
        val replaceInputField = rememberMovableSlot(focusController = replaceFocusController) { inputModifier ->
            NotecardInlineInputWell(
                value = currentReplacement.value,
                onValueChange = { currentOnReplacementChange.value?.invoke(it) },
                placeholder = stringResource(UiComponentsR.string.notecard_replace_placeholder),
                hasAccentBorder = false,
                imeAction = ImeAction.Done,
                onImeAction = {
                    if (currentReplaceEnabled.value && currentHasMatches.value) {
                        currentOnReplace.value?.invoke()
                    }
                },
                worldInput = currentWorldInput.value,
                inputTestTag = "${currentTestTagPrefix.value}_replace_input",
                wellTestTag = "${currentTestTagPrefix.value}_replace_input_well",
                enabled = currentReplaceEnabled.value,
                modifier = inputModifier,
            )
        }

        val density = LocalLinkpointDensity.current
        val look = LocalLinkpointLook.current
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_find_bar"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                if (statusAnnouncement.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .linkpointPoliteStatus(statusAnnouncement)
                            .testTag("${testTagPrefix}_find_status_announcement"),
                    )
                }

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val useStackedLayout = shouldStackInlineTranscriptSearchControls(
                        maxWidth = maxWidth,
                        fontScale = currentEffectiveFontScale(),
                    )
                    findFocusController.onTransitionKey(useStackedLayout)
                    replaceFocusController.onTransitionKey(useStackedLayout)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        if (useStackedLayout) {
                            findInputField(Modifier.fillMaxWidth())
                            ThemedFlowActionRow(
                                horizontalArrangement = Arrangement.End,
                                verticalSpacing = density.microSpacing,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                NotecardFindControls(
                                    matchCase = matchCase,
                                    onToggleMatchCase = onToggleMatchCase,
                                    hasMatches = hasMatches,
                                    onPrevious = onPrevious,
                                    onNext = onNext,
                                    onClose = onClose,
                                    testTagPrefix = testTagPrefix,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                            ) {
                                findInputField(Modifier.weight(1f))
                                NotecardFindControls(
                                    matchCase = matchCase,
                                    onToggleMatchCase = onToggleMatchCase,
                                    hasMatches = hasMatches,
                                    onPrevious = onPrevious,
                                    onNext = onNext,
                                    onClose = onClose,
                                    testTagPrefix = testTagPrefix,
                                )
                            }
                        }

                        if (showReplace && onReplacementChange != null && onReplace != null && onReplaceAll != null) {
                            val canReplace = replaceEnabled && hasMatches
                            if (useStackedLayout) {
                                replaceInputField(Modifier.fillMaxWidth())
                                ThemedFlowActionRow(
                                    horizontalArrangement = Arrangement.End,
                                    verticalSpacing = density.microSpacing,
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    NotecardReplaceActionButtons(
                                        canReplace = canReplace,
                                        onReplace = onReplace,
                                        onReplaceAll = onReplaceAll,
                                        testTagPrefix = testTagPrefix,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                ) {
                                    replaceInputField(Modifier.weight(1f))
                                    NotecardReplaceActionButtons(
                                        canReplace = canReplace,
                                        onReplace = onReplace,
                                        onReplaceAll = onReplaceAll,
                                        testTagPrefix = testTagPrefix,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotecardInlineInputWell(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    hasAccentBorder: Boolean,
    imeAction: ImeAction,
    onImeAction: () -> Unit,
    worldInput: TextInputFocusController?,
    inputTestTag: String,
    wellTestTag: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    enabled: Boolean = true,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val inputCs = MaterialTheme.colorScheme
    val inputLook = LocalLinkpointLook.current
    val inputShape = inputLook.inputShape
    val density = LocalLinkpointDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedWorldInput = worldInput ?: LocalWorldInputController.current

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .linkpointFocusRing(
                interactionSource = interactionSource,
                shape = inputShape,
            )
            .then(
                if (inputLook.retroControlBevel.enabled) {
                    Modifier.retroInputWell(
                        look = inputLook,
                        testTag = wellTestTag,
                    )
                } else {
                    Modifier
                        .clip(inputShape)
                        .background(
                            resolveLinkpointInlineTextFieldContainerColor(
                                look = inputLook,
                                colorScheme = inputCs,
                                explicitContainerColor = if (inputLook.look.card == CardStyle.TONAL) {
                                    null
                                } else {
                                    inputCs.surfaceContainerLowest
                                },
                            ),
                        )
                        .themedBorder(
                            color = if (hasAccentBorder) inputCs.primary else inputCs.outlineVariant,
                            shape = inputShape,
                        )
                        .padding(
                            start = density.listSpacing,
                            end = if (trailingContent != null && value.isNotEmpty()) density.microSpacing else density.listSpacing,
                        )
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalWorldInputController provides resolvedWorldInput,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                interactionSource = interactionSource,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = inputCs.onSurface),
                cursorBrush = SolidColor(inputCs.primary),
                keyboardOptions = KeyboardOptions(imeAction = imeAction),
                keyboardActions = KeyboardActions(
                    onSearch = { onImeAction() },
                    onDone = { onImeAction() },
                ),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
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
                    .linkpointFieldLabel(placeholder)
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .then(
                        if (resolvedWorldInput != null) {
                            Modifier.worldTextInputFocus(resolvedWorldInput)
                        } else {
                            Modifier.autoWorldTextInputFocus()
                        },
                    )
                    .testTag(inputTestTag),
            )
        }
        trailingContent?.invoke()
    }
}

@Composable
private fun NotecardFindControls(
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    hasMatches: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    testTagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val matchCaseCd = stringResource(UiComponentsR.string.notecard_find_match_case_cd)
    val matchCaseState = stringResource(
        if (matchCase) {
            ViewerResourceBridge.stringResByName("a11y_state_on", "On")
        } else {
            ViewerResourceBridge.stringResByName("a11y_state_off", "Off")
        },
    )

    ThemedIconButton(
        onClick = onToggleMatchCase,
        activeContainer = matchCase,
        stateDescription = matchCaseState,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics {
                contentDescription = matchCaseCd
                role = Role.Checkbox
                selected = matchCase
                stateDescription = matchCaseState
            }
            .testTag("${testTagPrefix}_find_match_case"),
    ) {
        Text(
            text = stringResource(UiComponentsR.string.notecard_find_match_case_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (matchCase) FontWeight.SemiBold else FontWeight.Medium,
            color = if (matchCase) cs.primary else cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }

    ThemedIconButton(
        onClick = onPrevious,
        enabled = hasMatches,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("${testTagPrefix}_find_prev"),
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
            .testTag("${testTagPrefix}_find_next"),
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
            .testTag("${testTagPrefix}_find_close"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Action.Close,
            contentDescription = viewerStringResource("chat_inline_search_close_cd", "Close search"),
            tint = cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun NotecardReplaceActionButtons(
    canReplace: Boolean,
    onReplace: () -> Unit,
    onReplaceAll: () -> Unit,
    testTagPrefix: String,
) {
    ThemedButton(
        onClick = onReplace,
        enabled = canReplace,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("${testTagPrefix}_replace_button"),
    ) {
        Text(
            text = stringResource(UiComponentsR.string.notecard_replace_action),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }

    ThemedButton(
        onClick = onReplaceAll,
        enabled = canReplace,
        variant = ThemedButtonVariant.TONAL,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("${testTagPrefix}_replace_all_button"),
    ) {
        Text(
            text = stringResource(UiComponentsR.string.notecard_replace_all_action),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
