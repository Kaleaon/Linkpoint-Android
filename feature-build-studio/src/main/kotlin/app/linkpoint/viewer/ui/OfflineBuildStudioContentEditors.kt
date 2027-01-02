package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.resolveAdaptiveEditorLineBounds
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Target reference for an offline staged task-inventory item (prim `localId` + item `itemId`).
 */
data class OfflineTaskContentTarget(
    val localId: Long,
    val itemId: UUID,
)

/**
 * Coordinates the decoupled offline LSL script editor, offline notecard reader
 * ([NotecardReaderBottomSheet]), and offline notecard editor for [OfflineBuildStudioScreen].
 */
@Composable
fun OfflineBuildStudioContentEditorsHost(
    state: OfflineBuildStudioState,
    backend: OfflineSceneBuildBackend,
    editingScriptTarget: OfflineTaskContentTarget?,
    viewingNotecardTarget: OfflineTaskContentTarget?,
    editingNotecardTarget: OfflineTaskContentTarget?,
    onDismissScriptEditor: () -> Unit,
    onDismissNotecardReader: () -> Unit,
    onOpenNotecardEditor: (OfflineTaskContentTarget) -> Unit,
    onDismissNotecardEditor: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    if (editingScriptTarget != null) {
        val item = state.taskInventoryFor(editingScriptTarget.localId)
            .firstOrNull { it.itemId == editingScriptTarget.itemId && it.isScript }
        if (item == null) {
            onDismissScriptEditor()
        } else {
            val isLocked = state.isPrimLocked(editingScriptTarget.localId)
            val initialSource = remember(editingScriptTarget, item.assetId) {
                backend.taskScriptSourceFor(item)
            }
            OfflineLslScriptEditorModal(
                scriptName = item.name,
                initialSource = initialSource,
                readOnly = isLocked,
                onDismiss = onDismissScriptEditor,
                onSave = { updatedSource, onError ->
                    val saved = backend.updateTaskScriptSource(
                        localId = editingScriptTarget.localId,
                        itemId = editingScriptTarget.itemId,
                        source = updatedSource,
                        onError = onError,
                    )
                    if (saved) {
                        onDismissScriptEditor()
                    }
                    saved
                },
            )
        }
    }

    if (viewingNotecardTarget != null) {
        val item = state.taskInventoryFor(viewingNotecardTarget.localId)
            .firstOrNull { it.itemId == viewingNotecardTarget.itemId && it.isNotecard }
        if (item == null) {
            onDismissNotecardReader()
        } else {
            val isLocked = state.isPrimLocked(viewingNotecardTarget.localId)
            val lockedObjectMsg = stringResource(BuildStudioR.string.offline_build_error_locked_object)
            val rawBody = backend.taskNotecardBodyFor(item)
            val parsed = remember(rawBody) {
                NotecardParser.parse(rawBody.toByteArray(Charsets.UTF_8))
            }
            FeatureBuildStudioHostBridge.modals.NotecardReader(
                notecardKey = viewingNotecardTarget to item.assetId,
                title = item.name,
                loading = false,
                error = null,
                body = parsed.bodyText,
                embeddedItems = parsed.embeddedItems,
                canEdit = !isLocked,
                onDismiss = onDismissNotecardReader,
                onRetryLoad = {},
                onEdit = {
                    if (isLocked) {
                        onStatus(lockedObjectMsg, true)
                    } else {
                        onDismissNotecardReader()
                        onOpenNotecardEditor(viewingNotecardTarget)
                    }
                },
                onTeleportSlurl = {},
                onCopyItem = {},
            )
        }
    }

    if (editingNotecardTarget != null) {
        val item = state.taskInventoryFor(editingNotecardTarget.localId)
            .firstOrNull { it.itemId == editingNotecardTarget.itemId && it.isNotecard }
        if (item == null) {
            onDismissNotecardEditor()
        } else {
            val isLocked = state.isPrimLocked(editingNotecardTarget.localId)
            val initialBody = remember(editingNotecardTarget, item.assetId) {
                val raw = backend.taskNotecardBodyFor(item)
                NotecardParser.parse(raw.toByteArray(Charsets.UTF_8)).bodyText
            }
            OfflineNotecardEditorModal(
                notecardName = item.name,
                initialBody = initialBody,
                readOnly = isLocked,
                onDismiss = onDismissNotecardEditor,
                onSave = { updatedBody, onError ->
                    val saved = backend.updateTaskNotecardBody(
                        localId = editingNotecardTarget.localId,
                        itemId = editingNotecardTarget.itemId,
                        body = updatedBody,
                        onError = onError,
                    )
                    if (saved) {
                        onDismissNotecardEditor()
                    }
                    saved
                },
            )
        }
    }
}

/**
 * `ViewerHost`-free offline LSL script editor modal backed by [OfflineSceneBuildBackend].
 *
 * Reuses [LslScriptEditorLogic] for starter templates, line counting, snippet insertion,
 * Find & Replace, in-editor undo/redo ([ScriptEditHistory]), and unsaved-change confirmation.
 */
@Composable
fun OfflineLslScriptEditorModal(
    scriptName: String,
    initialSource: String,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onSave: (source: String, onError: (String) -> Unit) -> Boolean,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val hostWindowHeightDp = rememberWindowHeightDp()
    val hostImeVisible = rememberImeVisible()
    val effectiveFontScale = currentEffectiveFontScale()
    val savedSource = remember(initialSource) { initialSource }
    var editorValue by remember(initialSource) {
        mutableStateOf(
            TextFieldValue(
                text = initialSource,
                selection = TextRange(initialSource.length),
            ),
        )
    }
    val editHistory = remember(initialSource) { ScriptEditHistory() }
    var historyVersion by remember(initialSource) { mutableIntStateOf(0) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    var searchFocusRequestToken by remember { mutableIntStateOf(0) }
    val editorFocusRequester = remember { FocusRequester() }
    var showSnippetsMenu by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val savedFingerprint = remember(savedSource) {
        LslScriptEditorLogic.sourceFingerprint(savedSource)
    }
    val isDirty = remember(editorValue.text, savedFingerprint, readOnly) {
        !readOnly && LslScriptEditorLogic.isDirty(
            hasLoadedSource = true,
            loadError = null,
            source = editorValue.text,
            baselineFingerprint = savedFingerprint,
        )
    }
    val lineCount = remember(editorValue.text) {
        LslScriptEditorLogic.lineCount(editorValue.text)
    }
    val matches = remember(editorValue.text, searchQuery, matchCase, showSearchBar) {
        if (showSearchBar && searchQuery.isNotEmpty()) {
            LslScriptEditorLogic.findMatches(editorValue.text, searchQuery, matchCase)
        } else {
            emptyList()
        }
    }
    val resolvedMatchIndex = if (matches.isEmpty()) 0 else activeMatchIndex.coerceIn(0, matches.lastIndex)

    fun applyEdit(next: TextFieldValue, coalesce: Boolean = false) {
        if (readOnly) return
        if (next.text != editorValue.text) {
            editHistory.record(previous = editorValue, next = next, coalesce = coalesce)
            historyVersion++
        }
        editorValue = next
        errorMessage = null
    }

    fun openSearch() {
        showSearchBar = true
        searchFocusRequestToken += 1
    }

    fun closeSearch() {
        showSearchBar = false
        searchQuery = ""
        activeMatchIndex = 0
        try {
            editorFocusRequester.requestFocus()
        } catch (_: Exception) {
            // Focus target may not be attached yet in headless tests.
        }
    }

    fun requestDismiss() {
        when (LslScriptEditorLogic.dismissAction(saving = false, isDirty = isDirty)) {
            LslEditorDismissAction.DISMISS -> onDismiss()
            LslEditorDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true
            LslEditorDismissAction.BLOCK -> Unit
        }
    }

    ThemedDialog(
        title = scriptName,
        onDismissRequest = { requestDismiss() },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        modifier = Modifier
            .testTag("offline_script_editor_dialog")
            .transcriptSearchKeyShortcuts(
                isOpen = showSearchBar,
                onOpen = { openSearch() },
                onClose = { closeSearch() },
            ),
        dismissButton = {
            ThemedButton(
                onClick = { requestDismiss() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_script_editor_cancel"),
            ) {
                Text(
                    stringResource(
                        if (readOnly) {
                            ViewerResourceBridge.stringResByName("commerce_inventory_shopping_too_close", "Close")
                        } else {
                            ViewerResourceBridge.stringResByName("offline_outbox_action_cancel", "Cancel")
                        },
                    ),
                )
            }
        },
        confirmButton = {
            if (!readOnly) {
                ThemedButton(
                    onClick = {
                        errorMessage = null
                        val _ = onSave(editorValue.text) { err -> errorMessage = err }
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_script_editor_save"),
                ) {
                    Text(viewerStringResource("commerce_notecard_save_action", "Save"))
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (readOnly) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object."),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("offline_script_editor_locked_notice"),
                )
            }

            // Status metadata + helper toolbar
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                if (readOnly) {
                    ThemedChip(
                        selected = true,
                        onClick = {},
                        enabled = false,
                        label = { Text(viewerStringResource("world_lsl_script_editor_read_only_badge", "Read-only")) },
                        modifier = Modifier.testTag("offline_script_editor_read_only_badge"),
                    )
                }
                Text(
                    text = viewerPluralStringResource("world_script_debug_line_count", "%1\$d line", "%1\$d lines", lineCount, lineCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .testTag("offline_script_editor_line_count"),
                )
                if (isDirty) {
                    Text(
                        text = viewerStringResource("world_lsl_script_editor_unsaved_changes", "Unsaved changes"),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.primary,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedIconButton(
                    onClick = { if (showSearchBar) closeSearch() else openSearch() },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("offline_script_editor_find_toggle"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = viewerStringResource("world_lsl_script_editor_find_toggle", "Find and Replace"),
                    )
                }

                if (!readOnly) {
                    // Read historyVersion to recompose enabled states after undo/redo/record.
                    val canUndo = historyVersion >= 0 && editHistory.canUndo
                    val canRedo = historyVersion >= 0 && editHistory.canRedo
                    ThemedIconButton(
                        enabled = canUndo,
                        onClick = {
                            editHistory.undo(editorValue)?.let { restored ->
                                editorValue = restored
                                historyVersion++
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("offline_script_editor_undo_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Undo,
                            contentDescription = viewerStringResource("world_lsl_script_editor_undo", "Undo"),
                        )
                    }
                    ThemedIconButton(
                        enabled = canRedo,
                        onClick = {
                            editHistory.redo(editorValue)?.let { restored ->
                                editorValue = restored
                                historyVersion++
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("offline_script_editor_redo_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Redo,
                            contentDescription = viewerStringResource("world_lsl_script_editor_redo", "Redo"),
                        )
                    }
                    Box {
                        ThemedButton(
                            onClick = { showSnippetsMenu = true },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_script_editor_snippet_button"),
                        ) {
                            Text(
                                text = viewerStringResource("world_lsl_script_editor_snippets", "Insert snippet"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = showSnippetsMenu,
                            onDismissRequest = { showSnippetsMenu = false },
                        ) {
                            LslScriptEditorLogic.LSL_SNIPPETS.forEach { snippet ->
                                ThemedDropdownMenuItem(
                                    text = { Text(snippet.label) },
                                    onClick = {
                                        showSnippetsMenu = false
                                        applyEdit(
                                            LslScriptEditorLogic.insertAtCursor(editorValue, snippet.body),
                                            coalesce = false,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }

            val motion = rememberEffectiveLinkpointMotion()
            AnimatedVisibility(
                visible = showSearchBar,
                enter = motion.expandEnterTransition(),
                exit = motion.shrinkExitTransition(),
            ) {
                OfflineScriptSearchBar(
                    readOnly = readOnly,
                    searchQuery = searchQuery,
                    findFocusRequestToken = searchFocusRequestToken,
                    onSearchQueryChange = {
                        searchQuery = it
                        activeMatchIndex = 0
                    },
                    matchCase = matchCase,
                    onToggleMatchCase = {
                        matchCase = !matchCase
                        activeMatchIndex = 0
                    },
                    resolvedMatchIndex = resolvedMatchIndex,
                    matches = matches,
                    onStepMatch = { delta ->
                        val nextIdx = LslScriptEditorLogic.stepMatchIndex(resolvedMatchIndex, matches.size, delta)
                        activeMatchIndex = nextIdx
                        matches.getOrNull(nextIdx)?.let { range ->
                            editorValue = editorValue.copy(selection = TextRange(range.first, range.last + 1))
                        }
                    },
                    replaceQuery = replaceQuery,
                    onReplaceQueryChange = { replaceQuery = it },
                    onReplaceCurrent = {
                        val result = LslScriptEditorLogic.replaceMatch(
                            source = editorValue.text,
                            matches = matches,
                            activeIndex = resolvedMatchIndex,
                            replacement = replaceQuery,
                        )
                        if (result.replacedCount > 0) {
                            applyEdit(
                                TextFieldValue(
                                    text = result.text,
                                    selection = TextRange(result.cursorOffset),
                                ),
                                coalesce = false,
                            )
                        }
                    },
                    onReplaceAll = {
                        val result = LslScriptEditorLogic.replaceAll(
                            source = editorValue.text,
                            query = searchQuery,
                            replacement = replaceQuery,
                            matchCase = matchCase,
                        )
                        if (result.replacedCount > 0) {
                            applyEdit(
                                TextFieldValue(
                                    text = result.text,
                                    selection = TextRange(result.cursorOffset),
                                ),
                                coalesce = false,
                            )
                        }
                    },
                )
            }

            val editorLineBounds = resolveAdaptiveEditorLineBounds(
                windowHeightDp = hostWindowHeightDp,
                isImeVisible = hostImeVisible || rememberImeVisible(),
                effectiveFontScale = effectiveFontScale,
                standardMinLines = 8,
                standardMaxLines = 14,
                compactMinLines = 3,
                compactMaxLines = 6,
            )
            val isCompactEditor = editorLineBounds.minLines < 8
            ThemedTextField(
                value = editorValue,
                onValueChange = { next ->
                    if (!readOnly) {
                        applyEdit(next, coalesce = true)
                    } else {
                        editorValue = editorValue.copy(selection = next.selection)
                    }
                },
                readOnly = readOnly,
                accessibilityLabel = scriptName,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                ),
                minLines = editorLineBounds.minLines,
                maxLines = editorLineBounds.maxLines,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(editorFocusRequester)
                    .then(if (isCompactEditor) Modifier else Modifier.heightIn(min = 180.dp))
                    .testTag("offline_script_editor_input"),
            )

            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_script_editor_error"),
                )
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("world_lsl_script_editor_discard_title", "Discard unsaved changes?"),
            message = viewerStringResource("commerce_notecard_discard_body", "Your edits to \"%1\$s\" have not been saved yet. Closing now will discard them.", scriptName),
            confirmLabel = viewerStringResource("world_lsl_script_editor_discard_confirm", "Discard"),
            dismissLabel = viewerStringResource("world_lsl_script_editor_discard_keep", "Keep editing"),
            onConfirm = {
                showDiscardConfirm = false
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "offline_script_editor_discard_confirm",
            dismissTestTag = "offline_script_editor_discard_keep",
        )
    }
}

/**
 * `ViewerHost`-free offline notecard editor modal backed by [OfflineSceneBuildBackend].
 *
 * Enforces [NotecardParser.MAX_NOTECARD_BODY_BYTES] and prompts before discarding unsaved edits.
 */
@Composable
fun OfflineNotecardEditorModal(
    notecardName: String,
    initialBody: String,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onSave: (body: String, onError: (String) -> Unit) -> Boolean,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val hostWindowHeightDp = rememberWindowHeightDp()
    val hostImeVisible = rememberImeVisible()
    val effectiveFontScale = currentEffectiveFontScale()
    var body by remember(initialBody) { mutableStateOf(initialBody) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by remember { mutableStateOf(false) }

    val byteCount = remember(body) { NotecardParser.utf8ByteCount(body) }
    val isOverLimit = byteCount > NotecardParser.MAX_NOTECARD_BODY_BYTES
    val isDirty = !readOnly && body != initialBody

    fun requestDismiss() {
        if (isDirty) {
            showDiscardConfirm = true
        } else {
            onDismiss()
        }
    }

    ThemedDialog(
        title = viewerStringResource("commerce_notecard_edit_title", "Edit: %1\$s", notecardName),
        onDismissRequest = ::requestDismiss,
        modifier = Modifier.testTag("offline_notecard_editor_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = ::requestDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_notecard_editor_cancel"),
            ) {
                Text(viewerStringResource("offline_outbox_action_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    errorMessage = null
                    val _ = onSave(body) { err -> errorMessage = err }
                },
                enabled = !readOnly && !isOverLimit,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_notecard_editor_save"),
            ) {
                Text(viewerStringResource("commerce_notecard_save_action", "Save"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (readOnly) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object."),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("offline_notecard_editor_locked_notice"),
                )
            }

            val editorLineBounds = resolveAdaptiveEditorLineBounds(
                windowHeightDp = hostWindowHeightDp,
                isImeVisible = hostImeVisible || rememberImeVisible(),
                effectiveFontScale = effectiveFontScale,
                standardMinLines = 6,
                standardMaxLines = 12,
                compactMinLines = 3,
                compactMaxLines = 6,
            )
            ThemedTextField(
                value = body,
                onValueChange = {
                    if (!readOnly) {
                        body = it
                        errorMessage = null
                    }
                },
                readOnly = readOnly,
                label = { Text(viewerStringResource("commerce_inventory_shopping_too_notecard_body_utf_8", "Notecard body")) },
                minLines = editorLineBounds.minLines,
                maxLines = editorLineBounds.maxLines,
                isError = isOverLimit,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_notecard_editor_input"),
            )

            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = viewerPluralStringResource(
                        "commerce_inventory_shopping_too_bytes_utf_8",
                        "%1\$d / %2\$d byte",
                        "%1\$d / %2\$d bytes",
                        byteCount,
                        byteCount,
                        NotecardParser.MAX_NOTECARD_BODY_BYTES,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isOverLimit) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("offline_notecard_editor_byte_count"),
                )
                if (isDirty) {
                    Text(
                        text = viewerStringResource("commerce_notecard_unsaved_changes", "Unsaved changes"),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.primary,
                    )
                }
            }

            val displayedError = if (isOverLimit) {
                viewerStringResource("offline_outbox_notecard_too_large", "Notecard exceeds the %1\$d-byte UTF-8 limit.", NotecardParser.MAX_NOTECARD_BODY_BYTES)
            } else {
                errorMessage
            }
            displayedError?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_notecard_editor_error"),
                )
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("commerce_notecard_discard_title", "Discard unsaved changes?"),
            message = viewerStringResource("commerce_notecard_discard_body", "Your edits to \"%1\$s\" have not been saved yet. Closing now will discard them.", notecardName),
            confirmLabel = viewerStringResource("world_lsl_script_editor_discard_confirm", "Discard"),
            dismissLabel = viewerStringResource("world_lsl_script_editor_discard_keep", "Keep editing"),
            onConfirm = {
                showDiscardConfirm = false
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "offline_notecard_editor_discard_confirm",
            dismissTestTag = "offline_notecard_editor_discard_keep",
        )
    }
}

@Composable
private fun OfflineScriptSearchBar(
    readOnly: Boolean,
    searchQuery: String,
    findFocusRequestToken: Int = 0,
    onSearchQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    resolvedMatchIndex: Int,
    matches: List<IntRange>,
    onStepMatch: (Int) -> Unit,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val findFocusRequester = remember { FocusRequester() }
    LaunchedEffect(findFocusRequestToken) {
        try {
            findFocusRequester.requestFocus()
        } catch (_: Exception) {
            // Focus target may not be attached yet in headless tests.
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            onSearch = {
                if (matches.isNotEmpty()) {
                    onStepMatch(1)
                }
            },
            singleLine = true,
            accessibilityLabel = viewerStringResource("world_lsl_script_editor_find_placeholder", "Find…"),
            placeholder = { Text(viewerStringResource("world_lsl_script_editor_find_placeholder", "Find…")) },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(findFocusRequester)
                .testTag("offline_script_editor_find_input"),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ThemedChip(
                selected = matchCase,
                onClick = onToggleMatchCase,
                label = { Text(viewerStringResource("world_lsl_script_editor_match_case_short", "Aa")) },
            )
            Text(
                text = LslScriptEditorLogic.formatMatchCounter(resolvedMatchIndex, matches.size),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            ThemedButton(
                enabled = matches.isNotEmpty(),
                onClick = { onStepMatch(-1) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(viewerStringResource("world_lsl_script_editor_find_prev", "Previous match"))
            }
            ThemedButton(
                enabled = matches.isNotEmpty(),
                onClick = { onStepMatch(1) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(viewerStringResource("world_lsl_script_editor_find_next", "Next match"))
            }
        }
        if (!readOnly) {
            ThemedTextField(
                value = replaceQuery,
                onValueChange = onReplaceQueryChange,
                singleLine = true,
                accessibilityLabel = viewerStringResource("world_lsl_script_editor_replace_placeholder", "Replace with…"),
                placeholder = { Text(viewerStringResource("world_lsl_script_editor_replace_placeholder", "Replace with…")) },
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (matches.isNotEmpty()) {
                            onReplaceCurrent()
                        }
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_script_editor_replace_input"),
            )
            ThemedFlowActionRow(
                horizontalSpacing = density.compactSpacing,
            ) {
                ThemedButton(
                    enabled = matches.isNotEmpty(),
                    onClick = onReplaceCurrent,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_script_editor_replace_button"),
                ) {
                    Text(viewerStringResource("world_lsl_script_editor_replace_action", "Replace"))
                }
                ThemedButton(
                    enabled = matches.isNotEmpty(),
                    onClick = onReplaceAll,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_script_editor_replace_all_button"),
                ) {
                    Text(viewerStringResource("world_lsl_script_editor_replace_all_action", "All"))
                }
            }
        }
    }
}
