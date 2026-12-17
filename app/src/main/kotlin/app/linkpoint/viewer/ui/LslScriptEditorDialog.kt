package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

internal enum class LslEditorDismissAction {
    DISMISS,
    CONFIRM_DISCARD,
    BLOCK,
}

internal enum class LslScriptLoadMode {
    /** Explicitly created brand-new script item; seed with DEFAULT_LSL_SOURCE. */
    NEW_SCRIPT_TEMPLATE,

    /** Non-modifiable task script; do not fetch source or inject boilerplate. */
    TASK_RESTRICTED_READ_ONLY,

    /** Existing script with a concrete non-zero asset UUID; fetch via ViewerAsset. */
    VIEWER_ASSET,

    /** Existing modifiable task script with a masked asset UUID; fetch via UDP SIM_INV_ITEM transfer. */
    TASK_TRANSFER,

    /** Existing non-task script whose asset UUID is missing/masked; fail closed without boilerplate. */
    MISSING_ASSET_ERROR,
}

internal data class LslErrorLocation(
    val line: Int,
    val col: Int,
)

internal data class LslReplaceResult(
    val text: String,
    val cursorOffset: Int,
    val replacedCount: Int,
)

internal object LslScriptEditorLogic {
    const val DEFAULT_LSL_SOURCE =
        "// New LSL Script\ndefault\n{\n    state_entry()\n    {\n        llSay(0, \"Hello, Avatar!\");\n    }\n}\n"

    private val PAREN_LINE_COL_REGEX = Regex("""\(\s*(\d+)\s*,\s*(\d+)\s*\)""")
    private val WORD_LINE_COL_REGEX = Regex("""\bline\s+(\d+)\s*[:,]\s*(?:col(?:umn)?\s*)?(\d+)\b""", RegexOption.IGNORE_CASE)
    private val WORD_LINE_ONLY_REGEX = Regex("""\bline\s+(\d+)\b""", RegexOption.IGNORE_CASE)

    fun canSave(
        saving: Boolean,
        loading: Boolean,
        loadError: String?,
        hasLoadedSource: Boolean = true,
        readOnly: Boolean = false,
    ): Boolean = !readOnly && hasLoadedSource && !saving && !loading && loadError == null

    fun isDirty(
        hasLoadedSource: Boolean,
        loadError: String?,
        source: String,
        initialSource: String,
    ): Boolean = hasLoadedSource && loadError == null && source != initialSource

    fun dismissAction(saving: Boolean, isDirty: Boolean): LslEditorDismissAction = when {
        saving -> LslEditorDismissAction.BLOCK
        isDirty -> LslEditorDismissAction.CONFIRM_DISCARD
        else -> LslEditorDismissAction.DISMISS
    }

    fun shouldFetchSource(hasLoadedSource: Boolean, loadAttempt: Int): Boolean = !hasLoadedSource || loadAttempt > 0

    fun isMaskedOrMissingAssetId(assetId: UUID?): Boolean = assetId == null || (assetId.mostSignificantBits == 0L && assetId.leastSignificantBits == 0L)

    fun resolveLoadMode(
        isTaskScript: Boolean,
        assetId: UUID?,
        isNewScript: Boolean = false,
        readOnly: Boolean = false,
    ): LslScriptLoadMode = when {
        isNewScript && !readOnly -> LslScriptLoadMode.NEW_SCRIPT_TEMPLATE
        isTaskScript && readOnly -> LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY
        !isMaskedOrMissingAssetId(assetId) -> LslScriptLoadMode.VIEWER_ASSET
        isTaskScript -> LslScriptLoadMode.TASK_TRANSFER
        else -> LslScriptLoadMode.MISSING_ASSET_ERROR
    }

    fun findMatches(source: String, query: String, matchCase: Boolean = false): List<IntRange> {
        if (query.isEmpty() || source.isEmpty()) return emptyList()
        val matches = mutableListOf<IntRange>()
        var startIndex = 0
        while (startIndex <= source.length - query.length) {
            val found = source.indexOf(query, startIndex = startIndex, ignoreCase = !matchCase)
            if (found < 0) break
            matches.add(found until (found + query.length))
            startIndex = found + query.length
        }
        return matches
    }

    fun stepMatchIndex(currentIndex: Int, matchCount: Int, delta: Int): Int {
        if (matchCount <= 0) return -1
        if (currentIndex !in 0 until matchCount) {
            return if (delta >= 0) 0 else matchCount - 1
        }
        return Math.floorMod(currentIndex + delta, matchCount)
    }

    fun formatMatchCounter(activeIndex: Int, matchCount: Int): String = if (matchCount <= 0 || activeIndex !in 0 until matchCount) {
        "0 / 0"
    } else {
        "${activeIndex + 1} / $matchCount"
    }

    fun replaceMatch(
        source: String,
        matches: List<IntRange>,
        activeIndex: Int,
        replacement: String,
    ): LslReplaceResult {
        if (activeIndex !in matches.indices) {
            return LslReplaceResult(text = source, cursorOffset = 0, replacedCount = 0)
        }
        val range = matches[activeIndex]
        if (range.first < 0 || range.last >= source.length || range.first > range.last) {
            return LslReplaceResult(text = source, cursorOffset = 0, replacedCount = 0)
        }
        val updated = buildString(source.length - (range.last - range.first + 1) + replacement.length) {
            append(source, 0, range.first)
            append(replacement)
            append(source, range.last + 1, source.length)
        }
        return LslReplaceResult(
            text = updated,
            cursorOffset = range.first + replacement.length,
            replacedCount = 1,
        )
    }

    fun replaceAll(
        source: String,
        query: String,
        replacement: String,
        matchCase: Boolean = false,
    ): LslReplaceResult {
        val matches = findMatches(source, query, matchCase)
        if (matches.isEmpty()) {
            return LslReplaceResult(text = source, cursorOffset = 0, replacedCount = 0)
        }
        val sb = StringBuilder(source.length)
        var cursor = 0
        var lastCursor = 0
        for (range in matches) {
            sb.append(source, cursor, range.first)
            sb.append(replacement)
            lastCursor = sb.length
            cursor = range.last + 1
        }
        sb.append(source, cursor, source.length)
        return LslReplaceResult(
            text = sb.toString(),
            cursorOffset = lastCursor,
            replacedCount = matches.size,
        )
    }

    fun lineCount(source: String): Int = maxOf(1, source.count { it == '\n' } + 1)

    fun lineColToOffset(source: String, line: Int, col: Int = 1): Int {
        if (source.isEmpty()) return 0
        val targetLine = line.coerceAtLeast(1)
        var currentLine = 1
        var lineStart = 0
        while (true) {
            val nlIndex = source.indexOf('\n', startIndex = lineStart)
            if (currentLine == targetLine || nlIndex < 0) {
                val rawLineEnd = if (nlIndex >= 0) nlIndex else source.length
                val effectiveEnd = if (rawLineEnd > lineStart && source[rawLineEnd - 1] == '\r') {
                    rawLineEnd - 1
                } else {
                    rawLineEnd
                }
                val lineLength = (effectiveEnd - lineStart).coerceAtLeast(0)
                val colOffset = (col - 1).coerceIn(0, lineLength)
                return lineStart + colOffset
            }
            lineStart = nlIndex + 1
            currentLine++
        }
    }

    fun lineIndexForOffset(source: String, offset: Int): Int {
        val clamped = offset.coerceIn(0, source.length)
        var lines = 0
        for (i in 0 until clamped) {
            if (source[i] == '\n') lines++
        }
        return lines
    }

    /**
     * Parses simulator compile error coordinates from Second Life and OpenSimulator diagnostics:
     * - `(0, 15) : ERROR : Syntax error` (0-indexed Second Life LSL compiler)
     * - `(12, 4) : Error CS1002: ; expected` (1-indexed OpenSim / SL compiler)
     * - `Line 12, Column 4: ...` / `line 12:4 ...`
     * - `Syntax error on line 12`
     *
     * Clamps line and column to at least `1` so 0-indexed coordinates land safely on valid 1-based bounds.
     */
    fun parseCompileErrorLocation(errorLine: String): LslErrorLocation? {
        PAREN_LINE_COL_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            val rawCol = match.groupValues[2].toIntOrNull() ?: return null
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = rawCol.coerceAtLeast(1),
            )
        }
        WORD_LINE_COL_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            val rawCol = match.groupValues[2].toIntOrNull() ?: return null
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = rawCol.coerceAtLeast(1),
            )
        }
        WORD_LINE_ONLY_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = 1,
            )
        }
        return null
    }
}

/**
 * Full-screen/adaptive LSL Script Editor IDE modal for reading, editing, syntax-highlighting,
 * resetting, toggling Running state, and saving/compiling scripts inside an in-world object.
 */
@Composable
fun LslScriptEditorDialog(
    host: ViewerHost,
    objectId: UUID,
    scriptItem: TaskInventoryItem,
    onDismiss: () -> Unit,
    canModify: Boolean = scriptItem.canModify,
    isNewScript: Boolean = false,
) {
    LslScriptEditorDialogContent(
        host = host,
        objectId = objectId,
        itemId = scriptItem.itemId,
        assetId = scriptItem.assetId,
        ownerId = scriptItem.ownerId,
        scriptName = scriptItem.name,
        onDismiss = onDismiss,
        readOnly = !canModify,
        isNewScript = isNewScript,
    )
}

/**
 * Full-screen/adaptive LSL Script Editor IDE modal for reading, editing, syntax-highlighting,
 * and saving/compiling LSL scripts stored in the resident's Inventory via `UpdateScriptAgent`.
 */
@Composable
fun LslScriptEditorDialog(
    host: ViewerHost,
    inventoryItem: InventoryItem,
    onDismiss: () -> Unit,
    readOnly: Boolean = !inventoryItem.canOwnerModify || inventoryItem.isLink,
    isNewScript: Boolean = false,
) {
    LslScriptEditorDialogContent(
        host = host,
        objectId = null,
        itemId = inventoryItem.id,
        assetId = inventoryItem.assetId,
        ownerId = null,
        scriptName = inventoryItem.name,
        onDismiss = onDismiss,
        readOnly = readOnly,
        isNewScript = isNewScript,
    )
}

@Composable
private fun LslScriptEditorDialogContent(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    assetId: UUID?,
    ownerId: UUID?,
    scriptName: String,
    onDismiss: () -> Unit,
    readOnly: Boolean = false,
    isNewScript: Boolean = false,
) {
    val isTaskScript = objectId != null
    val loadMode = LslScriptEditorLogic.resolveLoadMode(
        isTaskScript = isTaskScript,
        assetId = assetId,
        isNewScript = isNewScript,
        readOnly = readOnly,
    )
    val isRestrictedTaskReadOnly = loadMode == LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionState by host.session.state.collectAsState()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val runningMap by host.session.scriptRunningStates.collectAsState()
    val runState = if (objectId != null) runningMap[objectId to itemId] else null

    var source by rememberSaveable(itemId) { mutableStateOf("") }
    var initialSource by rememberSaveable(itemId) { mutableStateOf("") }
    var hasLoadedSource by rememberSaveable(itemId) { mutableStateOf(false) }
    var isMono by rememberSaveable(itemId) { mutableStateOf(runState?.mono ?: true) }
    var running by rememberSaveable(itemId) { mutableStateOf(runState?.running ?: true) }

    var editorValue by remember(itemId) { mutableStateOf(TextFieldValue(source)) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    var textLayoutResult by remember(itemId) { mutableStateOf<TextLayoutResult?>(null) }

    var showSearchToolbar by rememberSaveable(itemId) { mutableStateOf(false) }
    var showReplaceRow by rememberSaveable(itemId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(itemId) { mutableStateOf("") }
    var replaceQuery by rememberSaveable(itemId) { mutableStateOf("") }
    var matchCase by rememberSaveable(itemId) { mutableStateOf(false) }
    var activeMatchIndex by rememberSaveable(itemId) { mutableIntStateOf(0) }
    var goToLineInput by rememberSaveable(itemId) { mutableStateOf("") }

    var loading by remember(itemId) { mutableStateOf(!hasLoadedSource && !isRestrictedTaskReadOnly) }
    var saving by remember(itemId) { mutableStateOf(false) }
    var loadError by remember(itemId) { mutableStateOf<String?>(null) }
    var loadAttempt by remember(itemId) { mutableIntStateOf(0) }
    var compileErrors by remember(itemId) { mutableStateOf<List<String>>(emptyList()) }
    var statusText by remember(itemId) { mutableStateOf<String?>(null) }
    var statusIsError by remember(itemId) { mutableStateOf(false) }
    var showDiscardConfirm by remember(itemId) { mutableStateOf(false) }

    LaunchedEffect(source) {
        if (editorValue.text != source) {
            val clampedStart = editorValue.selection.start.coerceIn(0, source.length)
            val clampedEnd = editorValue.selection.end.coerceIn(clampedStart, source.length)
            editorValue = TextFieldValue(text = source, selection = TextRange(clampedStart, clampedEnd))
        }
    }

    val lineCount = remember(source) { LslScriptEditorLogic.lineCount(source) }
    val searchMatches = remember(source, searchQuery, matchCase) {
        LslScriptEditorLogic.findMatches(source, searchQuery, matchCase)
    }
    val resolvedMatchIndex = if (searchMatches.isEmpty()) -1 else activeMatchIndex.coerceIn(0, searchMatches.lastIndex)
    val canShowEditorTools = hasLoadedSource && !isRestrictedTaskReadOnly && loadError == null && !loading

    val scrollToOffset: (Int, Int) -> Unit = { startOffset, endOffset ->
        val safeStart = startOffset.coerceIn(0, source.length)
        val safeEnd = endOffset.coerceIn(safeStart, source.length)
        editorValue = editorValue.copy(text = source, selection = TextRange(safeStart, safeEnd))
        val _ = scope.launch {
            val layout = textLayoutResult
            if (layout != null) {
                val layoutOffset = safeStart.coerceIn(0, layout.layoutInput.text.length)
                val targetLine = layout.getLineForOffset(layoutOffset)
                val lineTop = layout.getLineTop(targetLine)
                val cursorRect = layout.getCursorRect(layoutOffset)
                vScroll.animateScrollTo((lineTop - 48f).roundToInt().coerceIn(0, vScroll.maxValue))
                hScroll.animateScrollTo((cursorRect.left - 32f).roundToInt().coerceIn(0, hScroll.maxValue))
            } else if (vScroll.maxValue > 0 && lineCount > 1) {
                val targetLineIndex = LslScriptEditorLogic.lineIndexForOffset(source, safeStart)
                val fraction = targetLineIndex.toFloat() / (lineCount - 1).toFloat()
                vScroll.animateScrollTo((fraction * vScroll.maxValue).roundToInt().coerceIn(0, vScroll.maxValue))
            }
        }
    }

    val jumpToMatch: (Int) -> Unit = { targetIndex ->
        if (targetIndex in searchMatches.indices) {
            activeMatchIndex = targetIndex
            val range = searchMatches[targetIndex]
            scrollToOffset(range.first, range.last + 1)
        }
    }

    val performGoToLine: () -> Unit = {
        val requestedLine = goToLineInput.trim().toIntOrNull()
        if (requestedLine != null) {
            val offset = LslScriptEditorLogic.lineColToOffset(source, line = requestedLine, col = 1)
            scrollToOffset(offset, offset)
        }
    }

    val isDirty = !readOnly && LslScriptEditorLogic.isDirty(
        hasLoadedSource = hasLoadedSource,
        loadError = loadError,
        source = source,
        initialSource = initialSource,
    )
    val canSave = LslScriptEditorLogic.canSave(
        saving = saving,
        loading = loading,
        loadError = loadError,
        hasLoadedSource = hasLoadedSource,
        readOnly = readOnly,
    )
    val dismissAction = LslScriptEditorLogic.dismissAction(saving = saving, isDirty = isDirty)
    val requestDismiss = {
        when (dismissAction) {
            LslEditorDismissAction.BLOCK -> Unit
            LslEditorDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true
            LslEditorDismissAction.DISMISS -> onDismiss()
        }
    }

    LaunchedEffect(runState) {
        if (runState != null) {
            running = runState.running
            isMono = runState.mono
        }
    }

    LaunchedEffect(itemId, assetId, objectId, loadMode, loadAttempt) {
        if (objectId != null) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.queryScriptRunning(objectId, itemId)
            }
        }
        if (loadMode == LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY) {
            hasLoadedSource = false
            loadError = null
            statusText = null
            statusIsError = false
            loading = false
            return@LaunchedEffect
        }
        if (!LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = hasLoadedSource, loadAttempt = loadAttempt)) {
            loading = false
            return@LaunchedEffect
        }
        when (loadMode) {
            LslScriptLoadMode.NEW_SCRIPT_TEMPLATE -> {
                source = LslScriptEditorLogic.DEFAULT_LSL_SOURCE
                initialSource = LslScriptEditorLogic.DEFAULT_LSL_SOURCE
                hasLoadedSource = true
                loadError = null
                statusText = null
                statusIsError = false
                loading = false
            }

            LslScriptLoadMode.MISSING_ASSET_ERROR -> {
                val detail = context.getString(R.string.world_lsl_script_editor_missing_asset_error)
                hasLoadedSource = false
                loadError = detail
                statusText = context.getString(R.string.world_lsl_script_editor_download_failed, detail)
                statusIsError = true
                loading = false
            }

            LslScriptLoadMode.VIEWER_ASSET,
            LslScriptLoadMode.TASK_TRANSFER,
            -> {
                loading = true
                loadError = null
                try {
                    val text = if (loadMode == LslScriptLoadMode.TASK_TRANSFER) {
                        host.session.fetchTaskAssetText(
                            taskId = requireNotNull(objectId),
                            itemId = itemId,
                            assetType = 10,
                            ownerId = ownerId,
                            assetId = assetId,
                        )
                    } else {
                        host.session.fetchAssetText(requireNotNull(assetId), assetType = 10)
                    }
                    source = text
                    initialSource = text
                    hasLoadedSource = true
                    loadError = null
                    statusText = null
                    statusIsError = false
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    val detail = err.message?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.world_lsl_script_editor_load_error_fallback)
                    hasLoadedSource = false
                    loadError = detail
                    statusText = context.getString(R.string.world_lsl_script_editor_download_failed, detail)
                    statusIsError = true
                } finally {
                    loading = false
                }
            }

            LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY -> {
                loading = false
            }
        }
    }

    val activeHighlightRanges = if (showSearchToolbar) searchMatches else emptyList()
    val syntaxCache = remember { LslSyntaxSpanCache() }
    val lslTransformation = remember(
        cs.primary,
        cs.secondary,
        cs.tertiary,
        cs.onSurfaceVariant,
        cs.secondaryContainer,
        activeHighlightRanges,
        resolvedMatchIndex,
        syntaxCache,
    ) {
        LslSyntaxTransformation(
            keywordColor = cs.primary,
            eventColor = cs.secondary,
            builtinColor = cs.tertiary,
            stringColor = cs.secondary.copy(alpha = 0.9f),
            commentColor = cs.onSurfaceVariant.copy(alpha = 0.72f),
            matchRanges = activeHighlightRanges,
            activeMatchIndex = resolvedMatchIndex,
            matchHighlightColor = cs.secondaryContainer.copy(alpha = 0.55f),
            activeMatchHighlightColor = cs.primary.copy(alpha = 0.35f),
            syntaxCache = syntaxCache,
        )
    }

    val vmLabel = if (isMono) {
        stringResource(R.string.world_lsl_script_editor_mono)
    } else {
        stringResource(R.string.world_lsl_script_editor_lsl2)
    }
    val scriptStatusLabel = if (isTaskScript) {
        if (running) {
            stringResource(R.string.world_lsl_script_editor_status_running, vmLabel)
        } else {
            stringResource(R.string.world_lsl_script_editor_status_stopped, vmLabel)
        }
    } else {
        stringResource(R.string.world_lsl_script_editor_status_inventory, vmLabel)
    }

    ThemedDialog(
        title = scriptName,
        subtitle = scriptStatusLabel,
        onDismissRequest = requestDismiss,
        canDismiss = dismissAction == LslEditorDismissAction.DISMISS,
        onDismissBlocked = {
            if (dismissAction == LslEditorDismissAction.CONFIRM_DISCARD) {
                showDiscardConfirm = true
            }
        },
        accentColor = if (!isTaskScript || running) cs.primary else cs.error,
        widthFraction = 0.96f,
        maxWidth = 920.dp,
        maxHeight = Dp.Unspecified,
        fillMaxHeight = true,
        scrollableBody = false,
        closeTestTag = "lsl_close_button",
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
        headerActions = {
            if (readOnly) {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_read_only_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.testTag("lsl_read_only_badge"),
                )
            }
            if (isDirty) {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_unsaved_changes),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.tertiary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.testTag("lsl_unsaved_indicator"),
                )
            }
            if (objectId != null) {
                ThemedChip(
                    selected = running,
                    enabled = isConnected,
                    onClick = {
                        val next = !running
                        if (runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = {
                                    statusText = it
                                    statusIsError = true
                                },
                            ) {
                                host.session.setScriptRunning(objectId, itemId, next)
                            }
                        ) {
                            running = next
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (running) Icons.Filled.PlayArrow else Icons.Filled.Stop,
                            contentDescription = if (running) {
                                stringResource(R.string.world_lsl_script_editor_running)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_stopped)
                            },
                        )
                    },
                    label = {
                        Text(
                            if (running) {
                                stringResource(R.string.world_lsl_script_editor_running)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_stopped)
                            },
                        )
                    },
                    modifier = Modifier.testTag("lsl_running_toggle"),
                )
            }
            if (!readOnly) {
                ThemedChip(
                    selected = isMono,
                    onClick = { isMono = !isMono },
                    label = {
                        Text(
                            if (isMono) {
                                stringResource(R.string.world_lsl_script_editor_mono)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_lsl2)
                            },
                        )
                    },
                    modifier = Modifier.testTag("lsl_mono_toggle"),
                )
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (!isConnected) {
                SimulatorReconnectingBanner(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    testTag = "lsl_reconnecting_banner",
                )
            }

            // Persistent label strip for the LSL source editor (WCAG 2.2 SC 3.3.2) + Find/Replace toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "LSL",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = 4.dp)
                        .testTag("lsl_source_label"),
                )
                if (canShowEditorTools) {
                    if (showSearchToolbar) {
                        ThemedFilledTonalIconButton(
                            onClick = { showSearchToolbar = false },
                            modifier = Modifier.testTag("lsl_search_toggle_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_find_toggle),
                            )
                        }
                    } else {
                        ThemedIconButton(
                            onClick = { showSearchToolbar = true },
                            modifier = Modifier.testTag("lsl_search_toggle_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_find_toggle),
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showSearchToolbar && canShowEditorTools) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerLow)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("lsl_search_toolbar"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Find row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ThemedTextField(
                            value = searchQuery,
                            onValueChange = { next ->
                                searchQuery = next
                                activeMatchIndex = 0
                                val nextMatches = LslScriptEditorLogic.findMatches(source, next, matchCase)
                                if (nextMatches.isNotEmpty()) {
                                    val first = nextMatches.first()
                                    scrollToOffset(first.first, first.last + 1)
                                }
                            },
                            singleLine = true,
                            accessibilityLabel = stringResource(R.string.world_lsl_script_editor_find_placeholder),
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_find_placeholder),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val nextIdx = LslScriptEditorLogic.stepMatchIndex(
                                        currentIndex = resolvedMatchIndex,
                                        matchCount = searchMatches.size,
                                        delta = 1,
                                    )
                                    jumpToMatch(nextIdx)
                                },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .worldTextInputFocus(host.worldInput)
                                .testTag("lsl_find_input"),
                        )
                        ThemedChip(
                            selected = matchCase,
                            onClick = {
                                matchCase = !matchCase
                                activeMatchIndex = 0
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_match_case_short),
                                    maxLines = 1,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    contentDescription = context.getString(R.string.world_lsl_script_editor_match_case)
                                }
                                .testTag("lsl_match_case_toggle"),
                        )
                        Text(
                            text = LslScriptEditorLogic.formatMatchCounter(resolvedMatchIndex, searchMatches.size),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum",
                            ),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .testTag("lsl_match_counter"),
                        )
                        ThemedIconButton(
                            enabled = searchMatches.isNotEmpty(),
                            onClick = {
                                val prevIdx = LslScriptEditorLogic.stepMatchIndex(
                                    currentIndex = resolvedMatchIndex,
                                    matchCount = searchMatches.size,
                                    delta = -1,
                                )
                                jumpToMatch(prevIdx)
                            },
                            modifier = Modifier.testTag("lsl_find_prev_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_find_prev),
                            )
                        }
                        ThemedIconButton(
                            enabled = searchMatches.isNotEmpty(),
                            onClick = {
                                val nextIdx = LslScriptEditorLogic.stepMatchIndex(
                                    currentIndex = resolvedMatchIndex,
                                    matchCount = searchMatches.size,
                                    delta = 1,
                                )
                                jumpToMatch(nextIdx)
                            },
                            modifier = Modifier.testTag("lsl_find_next_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_find_next),
                            )
                        }
                        if (!readOnly) {
                            if (showReplaceRow) {
                                ThemedFilledTonalIconButton(
                                    onClick = { showReplaceRow = false },
                                    modifier = Modifier.testTag("lsl_replace_toggle_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FindReplace,
                                        contentDescription = stringResource(R.string.world_lsl_script_editor_replace_toggle),
                                    )
                                }
                            } else {
                                ThemedIconButton(
                                    onClick = { showReplaceRow = true },
                                    modifier = Modifier.testTag("lsl_replace_toggle_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FindReplace,
                                        contentDescription = stringResource(R.string.world_lsl_script_editor_replace_toggle),
                                    )
                                }
                            }
                        }
                        ThemedIconButton(
                            onClick = { showSearchToolbar = false },
                            modifier = Modifier.testTag("lsl_search_close_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_close_search),
                            )
                        }
                    }

                    // Replace row (hidden in read-only mode)
                    AnimatedVisibility(visible = showReplaceRow && !readOnly) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lsl_replace_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThemedTextField(
                                value = replaceQuery,
                                onValueChange = { replaceQuery = it },
                                singleLine = true,
                                accessibilityLabel = stringResource(R.string.world_lsl_script_editor_replace_placeholder),
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.world_lsl_script_editor_replace_placeholder),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("lsl_replace_input"),
                            )
                            ThemedButton(
                                enabled = searchMatches.isNotEmpty(),
                                onClick = {
                                    val result = LslScriptEditorLogic.replaceMatch(
                                        source = source,
                                        matches = searchMatches,
                                        activeIndex = resolvedMatchIndex,
                                        replacement = replaceQuery,
                                    )
                                    if (result.replacedCount > 0) {
                                        source = result.text
                                        val remaining = LslScriptEditorLogic.findMatches(result.text, searchQuery, matchCase)
                                        val nextIdx = if (remaining.isEmpty()) 0 else resolvedMatchIndex.coerceIn(0, remaining.lastIndex)
                                        activeMatchIndex = nextIdx
                                        editorValue = TextFieldValue(
                                            text = result.text,
                                            selection = TextRange(result.cursorOffset.coerceIn(0, result.text.length)),
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("lsl_replace_button"),
                            ) {
                                Text(stringResource(R.string.world_lsl_script_editor_replace_action))
                            }
                            ThemedButton(
                                enabled = searchMatches.isNotEmpty(),
                                onClick = {
                                    val result = LslScriptEditorLogic.replaceAll(
                                        source = source,
                                        query = searchQuery,
                                        replacement = replaceQuery,
                                        matchCase = matchCase,
                                    )
                                    if (result.replacedCount > 0) {
                                        source = result.text
                                        activeMatchIndex = 0
                                        editorValue = TextFieldValue(
                                            text = result.text,
                                            selection = TextRange(result.cursorOffset.coerceIn(0, result.text.length)),
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.TONAL,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("lsl_replace_all_button"),
                            ) {
                                Text(stringResource(R.string.world_lsl_script_editor_replace_all_action))
                            }
                        }
                    }

                    // Go-to-Line row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemedTextField(
                            value = goToLineInput,
                            onValueChange = { raw ->
                                goToLineInput = raw.filter(Char::isDigit).take(7)
                            },
                            singleLine = true,
                            accessibilityLabel = stringResource(R.string.world_lsl_script_editor_goto_line_placeholder),
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_goto_line_placeholder),
                                    maxLines = 1,
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(onGo = { performGoToLine() }),
                            modifier = Modifier
                                .widthIn(min = 104.dp, max = 148.dp)
                                .worldTextInputFocus(host.worldInput)
                                .testTag("lsl_goto_line_input"),
                        )
                        ThemedButton(
                            enabled = goToLineInput.isNotBlank(),
                            onClick = performGoToLine,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lsl_goto_line_button"),
                        ) {
                            Text(stringResource(R.string.world_lsl_script_editor_goto_action))
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                }
            }

            // Code editor body with tabular line numbers or non-destructive load recovery
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLowest),
            ) {
                val currentLoadError = loadError
                when {
                    isRestrictedTaskReadOnly -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .widthIn(max = 340.dp)
                                .padding(horizontal = 24.dp, vertical = 16.dp)
                                .testTag("lsl_read_only_state"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(cs.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.world_lsl_script_editor_read_only_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.world_lsl_script_editor_read_only_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    loading -> {
                        LinkpointLoadingState(
                            label = stringResource(R.string.world_lsl_script_editor_loading),
                            layout = LinkpointLoadingLayout.Block,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    currentLoadError != null -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .widthIn(max = 320.dp)
                                .padding(horizontal = 24.dp, vertical = 16.dp)
                                .testTag("lsl_load_error_state"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(cs.errorContainer.copy(alpha = 0.35f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = cs.error,
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.world_lsl_script_editor_load_error_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.world_lsl_script_editor_load_error_body,
                                    currentLoadError.trimEnd('.'),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(20.dp))
                            ThemedButton(
                                onClick = {
                                    loadError = null
                                    statusText = null
                                    statusIsError = false
                                    loading = true
                                    loadAttempt += 1
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("lsl_retry_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                                Text(stringResource(R.string.world_lsl_script_editor_retry))
                            }
                        }
                    }

                    else -> {
                        val lineNumbersText = remember(lineCount) {
                            (1..lineCount).joinToString("\n")
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(vScroll)
                                .padding(vertical = 8.dp),
                        ) {
                            Text(
                                text = lineNumbersText,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    fontFeatureSettings = "tnum",
                                    color = lp.mutedOnSurface,
                                ),
                                modifier = Modifier
                                    .width(44.dp)
                                    .padding(horizontal = 8.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(cs.outlineVariant.copy(alpha = 0.4f)),
                            )
                            val lslSourceCd = stringResource(R.string.world_lsl_source_code_cd)
                            BasicTextField(
                                value = editorValue,
                                onValueChange = { next ->
                                    if (!readOnly) {
                                        editorValue = next
                                        if (next.text != source) {
                                            source = next.text
                                        }
                                    } else {
                                        editorValue = next.copy(text = source)
                                    }
                                },
                                readOnly = readOnly,
                                onTextLayout = { textLayoutResult = it },
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = cs.onSurface,
                                ),
                                cursorBrush = SolidColor(cs.primary),
                                visualTransformation = lslTransformation,
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(hScroll)
                                    .padding(horizontal = 10.dp)
                                    .worldTextInputFocus(host.worldInput)
                                    .semantics {
                                        contentDescription = lslSourceCd
                                    }
                                    .testTag("lsl_source_input"),
                            )
                        }
                    }
                }
            }

            if (compileErrors.isNotEmpty() || !statusText.isNullOrBlank()) {
                val hasErrorStatus = statusIsError || compileErrors.isNotEmpty()
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .verticalScroll(rememberScrollState())
                        .background(
                            if (hasErrorStatus) cs.errorContainer.copy(alpha = 0.4f) else cs.surfaceContainerLow,
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .linkpointPoliteStatus()
                        .testTag("lsl_status_banner"),
                ) {
                    statusText?.let { status ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasErrorStatus) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = cs.error,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Text(
                                text = status,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (hasErrorStatus) cs.error else cs.primary,
                            )
                        }
                    }
                    compileErrors.forEachIndexed { index, err ->
                        val parsedLocation = remember(err) {
                            LslScriptEditorLogic.parseCompileErrorLocation(err)
                        }
                        if (parsedLocation != null) {
                            val jumpLabel = stringResource(
                                R.string.world_lsl_script_editor_jump_to_error_action,
                                parsedLocation.line,
                                parsedLocation.col,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = jumpLabel,
                                    ) {
                                        val offset = LslScriptEditorLogic.lineColToOffset(
                                            source = source,
                                            line = parsedLocation.line,
                                            col = parsedLocation.col,
                                        )
                                        scrollToOffset(offset, offset)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp)
                                    .testTag("lsl_compile_error_row_$index"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = cs.error,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = cs.error.copy(alpha = 0.8f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = cs.error,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (objectId != null) {
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = {
                                        statusText = it
                                        statusIsError = true
                                    },
                                ) {
                                    host.session.resetScript(objectId, itemId)
                                }
                            ) {
                                statusText = context.getString(R.string.world_lsl_script_editor_status_reset_sent)
                                statusIsError = false
                            }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_reset_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                        Text(stringResource(R.string.world_lsl_script_editor_reset))
                    }
                }
                if (readOnly) {
                    ThemedButton(
                        onClick = requestDismiss,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.world_lsl_script_editor_close))
                    }
                } else {
                    ThemedButton(
                        enabled = isConnected && canSave,
                        onClick = {
                            if (!host.session.isConnected()) {
                                statusText = disconnectedMsg
                                statusIsError = true
                                return@ThemedButton
                            }
                            saving = true
                            compileErrors = emptyList()
                            statusText = context.getString(R.string.world_lsl_script_editor_status_compiling)
                            statusIsError = false
                            scope.launch {
                                try {
                                    val res = if (objectId != null) {
                                        host.session.saveTaskScript(
                                            taskId = objectId,
                                            itemId = itemId,
                                            source = source,
                                            isMono = isMono,
                                            running = running,
                                        )
                                    } else {
                                        host.session.saveAgentScript(
                                            itemId = itemId,
                                            source = source,
                                            isMono = isMono,
                                        )
                                    }
                                    compileErrors = res.errors
                                    if (res.compiled) {
                                        initialSource = source
                                        statusIsError = false
                                        statusText = when {
                                            isTaskScript && res.running ->
                                                context.getString(R.string.world_lsl_script_editor_status_compiled_running)

                                            isTaskScript ->
                                                context.getString(R.string.world_lsl_script_editor_status_compiled_stopped)

                                            else ->
                                                context.getString(R.string.world_lsl_script_editor_status_compiled_inventory)
                                        }
                                    } else {
                                        statusIsError = true
                                        statusText = context.resources.getQuantityString(
                                            R.plurals.world_lsl_script_editor_status_compile_failed,
                                            res.errors.size,
                                            res.errors.size,
                                        )
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (err: Exception) {
                                    statusIsError = true
                                    statusText = if (err is IllegalStateException) {
                                        disconnectedMsg
                                    } else {
                                        err.message?.takeIf { it.isNotBlank() }
                                            ?: context.getString(R.string.world_lsl_script_editor_status_save_failed)
                                    }
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_save_compile_button"),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                        Text(
                            if (saving) {
                                stringResource(R.string.world_lsl_script_editor_saving)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_save_compile)
                            },
                        )
                    }
                }
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_lsl_script_editor_discard_title),
            message = stringResource(R.string.world_lsl_script_editor_discard_body, scriptName),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
            onConfirm = {
                showDiscardConfirm = false
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "lsl_discard_confirm",
            dismissTestTag = "lsl_discard_cancel",
        )
    }
}

internal class LslSyntaxSpanCache {
    private var cachedText: String? = null
    private var cachedKeywordColor: Color = Color.Unspecified
    private var cachedEventColor: Color = Color.Unspecified
    private var cachedBuiltinColor: Color = Color.Unspecified
    private var cachedStringColor: Color = Color.Unspecified
    private var cachedCommentColor: Color = Color.Unspecified
    private var cachedSpans: List<AnnotatedString.Range<SpanStyle>> = emptyList()

    internal var lexCount: Int = 0
        private set

    fun getOrLex(
        raw: String,
        keywordColor: Color,
        eventColor: Color,
        builtinColor: Color,
        stringColor: Color,
        commentColor: Color,
        keywordStyle: SpanStyle,
        eventStyle: SpanStyle,
        builtinStyle: SpanStyle,
        stringStyle: SpanStyle,
        commentStyle: SpanStyle,
    ): List<AnnotatedString.Range<SpanStyle>> {
        if (cachedText == raw &&
            cachedKeywordColor == keywordColor &&
            cachedEventColor == eventColor &&
            cachedBuiltinColor == builtinColor &&
            cachedStringColor == stringColor &&
            cachedCommentColor == commentColor
        ) {
            return cachedSpans
        }
        lexCount++
        val spans = LslSyntaxTransformation.lexSyntaxSpans(
            raw = raw,
            keywordStyle = keywordStyle,
            eventStyle = eventStyle,
            builtinStyle = builtinStyle,
            stringStyle = stringStyle,
            commentStyle = commentStyle,
        )
        cachedText = raw
        cachedKeywordColor = keywordColor
        cachedEventColor = eventColor
        cachedBuiltinColor = builtinColor
        cachedStringColor = stringColor
        cachedCommentColor = commentColor
        cachedSpans = spans
        return spans
    }
}

internal class LslSyntaxTransformation(
    private val keywordColor: Color,
    private val eventColor: Color,
    private val builtinColor: Color,
    private val stringColor: Color,
    private val commentColor: Color,
    private val matchRanges: List<IntRange> = emptyList(),
    private val activeMatchIndex: Int = -1,
    private val matchHighlightColor: Color = Color.Unspecified,
    private val activeMatchHighlightColor: Color = Color.Unspecified,
    private val syntaxCache: LslSyntaxSpanCache = LslSyntaxSpanCache(),
) : VisualTransformation {
    private val commentStyle = SpanStyle(color = commentColor)
    private val stringStyle = SpanStyle(color = stringColor)
    private val keywordStyle = SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)
    private val eventStyle = SpanStyle(color = eventColor, fontWeight = FontWeight.SemiBold)
    private val builtinStyle = SpanStyle(color = builtinColor)
    private val matchHighlightStyle = if (matchHighlightColor != Color.Unspecified) {
        SpanStyle(background = matchHighlightColor)
    } else {
        null
    }
    private val activeMatchHighlightStyle = if (activeMatchHighlightColor != Color.Unspecified) {
        SpanStyle(background = activeMatchHighlightColor)
    } else {
        null
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val baseSpans = syntaxCache.getOrLex(
            raw = raw,
            keywordColor = keywordColor,
            eventColor = eventColor,
            builtinColor = builtinColor,
            stringColor = stringColor,
            commentColor = commentColor,
            keywordStyle = keywordStyle,
            eventStyle = eventStyle,
            builtinStyle = builtinStyle,
            stringStyle = stringStyle,
            commentStyle = commentStyle,
        )
        if (matchRanges.isEmpty() || (matchHighlightStyle == null && activeMatchHighlightStyle == null)) {
            return TransformedText(
                AnnotatedString(text = raw, spanStyles = baseSpans),
                OffsetMapping.Identity,
            )
        }
        val allSpans = ArrayList<AnnotatedString.Range<SpanStyle>>(baseSpans.size + matchRanges.size)
        allSpans.addAll(baseSpans)
        matchRanges.forEachIndexed { index, range ->
            val start = range.first.coerceIn(0, raw.length)
            val end = (range.last + 1).coerceIn(start, raw.length)
            if (start < end) {
                val style = if (index == activeMatchIndex && activeMatchHighlightStyle != null) {
                    activeMatchHighlightStyle
                } else {
                    matchHighlightStyle
                }
                if (style != null) {
                    allSpans.add(AnnotatedString.Range(item = style, start = start, end = end))
                }
            }
        }
        return TransformedText(
            AnnotatedString(text = raw, spanStyles = allSpans),
            OffsetMapping.Identity,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LslSyntaxTransformation) return false
        return keywordColor == other.keywordColor &&
            eventColor == other.eventColor &&
            builtinColor == other.builtinColor &&
            stringColor == other.stringColor &&
            commentColor == other.commentColor &&
            matchRanges == other.matchRanges &&
            activeMatchIndex == other.activeMatchIndex &&
            matchHighlightColor == other.matchHighlightColor &&
            activeMatchHighlightColor == other.activeMatchHighlightColor
    }

    override fun hashCode(): Int {
        var result = keywordColor.hashCode()
        result = 31 * result + eventColor.hashCode()
        result = 31 * result + builtinColor.hashCode()
        result = 31 * result + stringColor.hashCode()
        result = 31 * result + commentColor.hashCode()
        result = 31 * result + matchRanges.hashCode()
        result = 31 * result + activeMatchIndex
        result = 31 * result + matchHighlightColor.hashCode()
        result = 31 * result + activeMatchHighlightColor.hashCode()
        return result
    }

    companion object {
        private const val MIN_KEYWORD_LEN = 2
        private const val MAX_KEYWORD_LEN = 8
        private const val MIN_EVENT_LEN = 5
        private const val MAX_EVENT_LEN = 20

        private val KEYWORDS: HashSet<String> = hashSetOf(
            "default",
            "state",
            "integer",
            "float",
            "string",
            "key",
            "vector",
            "rotation",
            "list",
            "if",
            "else",
            "for",
            "do",
            "while",
            "jump",
            "return",
            "TRUE",
            "FALSE",
            "NULL_KEY",
        )

        private val EVENTS: HashSet<String> = hashSetOf(
            "state_entry",
            "state_exit",
            "touch_start",
            "touch",
            "touch_end",
            "collision_start",
            "collision",
            "collision_end",
            "listen",
            "timer",
            "on_rez",
            "changed",
            "attach",
            "dataserver",
            "http_response",
            "link_message",
            "money",
            "run_time_permissions",
            "control",
            "sensor",
            "no_sensor",
            "moving_start",
            "moving_end",
            "object_rez",
        )

        private fun isIdentifierStart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || ch == '_'

        private fun isIdentifierPart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_'

        internal fun lexSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
        ): List<AnnotatedString.Range<SpanStyle>> {
            val len = raw.length
            if (len == 0) return emptyList()
            val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
            var i = 0
            while (i < len) {
                val ch = raw[i]
                when {
                    ch == '/' && i + 1 < len && raw[i + 1] == '/' -> {
                        var j = i + 2
                        while (j < len && raw[j] != '\n') {
                            j++
                        }
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = j))
                        i = j
                    }

                    ch == '/' && i + 1 < len && raw[i + 1] == '*' -> {
                        var j = i + 2
                        while (j + 1 < len && !(raw[j] == '*' && raw[j + 1] == '/')) {
                            j++
                        }
                        val end = if (j + 1 < len) j + 2 else len
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = end))
                        i = end
                    }

                    ch == '"' -> {
                        var j = i + 1
                        while (j < len) {
                            val c = raw[j]
                            if (c == '\\') {
                                j += 2
                            } else if (c == '"') {
                                j++
                                break
                            } else {
                                j++
                            }
                        }
                        val end = minOf(j, len)
                        spans.add(AnnotatedString.Range(item = stringStyle, start = i, end = end))
                        i = end
                    }

                    ch in '0'..'9' -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        i = j
                    }

                    isIdentifierStart(ch) -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        val tokenLen = j - i
                        val style = when {
                            tokenLen >= 3 &&
                                ((ch == 'l' && raw[i + 1] == 'l') || (ch == 'o' && raw[i + 1] == 's')) &&
                                raw[i + 2] in 'A'..'Z' -> builtinStyle

                            tokenLen in MIN_KEYWORD_LEN..MAX_EVENT_LEN -> {
                                val word = raw.substring(i, j)
                                when {
                                    tokenLen <= MAX_KEYWORD_LEN && word in KEYWORDS -> keywordStyle
                                    tokenLen >= MIN_EVENT_LEN && word in EVENTS -> eventStyle
                                    else -> null
                                }
                            }

                            else -> null
                        }
                        if (style != null) {
                            spans.add(AnnotatedString.Range(item = style, start = i, end = j))
                        }
                        i = j
                    }

                    else -> i++
                }
            }
            return spans
        }
    }
}
