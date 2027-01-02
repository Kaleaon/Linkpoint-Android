package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.script.ScriptAssistantEngine
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKey
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.autoWorldTextInputFocus
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val SCRIPT_REVISION_AUTOSAVE_DEBOUNCE_MS = 1_500L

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
    canControlScript: Boolean = canModify,
    isNewScript: Boolean = false,
    canCopy: Boolean = scriptItem.canCopy,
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
        allowScriptControl = canControlScript,
        isNewScript = isNewScript,
        canCopy = canCopy,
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
    canCopy: Boolean = inventoryItem.canCopy,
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
        canCopy = canCopy,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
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
    allowScriptControl: Boolean = !readOnly,
    isNewScript: Boolean = false,
    canCopy: Boolean = true,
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
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsEdit = if (objectId != null) {
        rememberRlvaAllowsEdit(
            session = host.session,
            rlvaEnabled = rlvaEnabled,
            rlvaRestrictions = rlvaRestrictions,
            objectId = objectId,
        )
    } else {
        true
    }
    val effectiveReadOnly = readOnly || !rlvaAllowsEdit
    val canControlScript = allowScriptControl && rlvaAllowsEdit
    val runningMap by host.session.scriptRunningStates.collectAsStateWithLifecycle()
    val runState = if (objectId != null) runningMap[objectId to itemId] else null
    val capabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val supportsSlua = capabilityProfile.supportsSlua

    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val scriptEditorTrimEvent by host.scriptEditorTrimEvent.collectAsStateWithLifecycle()

    var savedInlineSource by rememberSaveable(itemId) { mutableStateOf("") }
    var savedDraftToken by rememberSaveable(itemId) { mutableStateOf<String?>(null) }
    var baselineFingerprint by rememberSaveable(itemId) {
        mutableStateOf(LslScriptEditorLogic.sourceFingerprint(""))
    }
    var baselineSource by remember(itemId) { mutableStateOf<String?>(null) }
    var hasLoadedSource by rememberSaveable(itemId) { mutableStateOf(false) }
    var scriptTarget by rememberSaveable(itemId) {
        mutableStateOf(
            when (val t = runState?.target) {
                ScriptTarget.SLUA -> if (supportsSlua) ScriptTarget.SLUA else ScriptTarget.MONO
                null -> ScriptTarget.MONO
                else -> t
            },
        )
    }
    var running by rememberSaveable(itemId) { mutableStateOf(runState?.running ?: true) }

    val initialDraftResolution = remember(itemId) {
        LslScriptEditorLogic.resolveRestoredSource(
            hasLoadedSource = hasLoadedSource,
            savedInlineSource = savedInlineSource,
            savedDraftToken = savedDraftToken,
            sessionDraft = host.scriptEditorDrafts.get(itemId),
        )
    }
    // Only a failed initial restoration is missing source. Once this editor owns live text,
    // the bounded draft cache is a backup, not authority over the loaded/dirty state.
    var missingRestoredDraft by remember(itemId) {
        mutableStateOf(hasLoadedSource && !initialDraftResolution.hasLoadedSource)
    }
    var source by remember(itemId) { mutableStateOf(initialDraftResolution.source) }
    val updateSource: (String) -> Unit = { nextSource ->
        source = nextSource
        if (nextSource.length <= LslScriptEditorLogic.INLINE_SAVEABLE_SOURCE_MAX_CHARS) {
            savedInlineSource = nextSource
            savedDraftToken = null
            host.scriptEditorDrafts.remove(itemId)
        } else {
            savedInlineSource = ""
            savedDraftToken = itemId.toString()
            host.scriptEditorDrafts.put(itemId, nextSource)
        }
    }

    var editorValue by remember(itemId) { mutableStateOf(TextFieldValue(source)) }
    val editHistory = remember(itemId) { ScriptEditHistory.forDeviceTier(deviceTier) }
    var historyVersion by remember(itemId) { mutableIntStateOf(0) }
    LaunchedEffect(editHistory, deviceTier) {
        if (editHistory.applyDeviceTier(deviceTier) > 0) {
            historyVersion += 1
        }
    }
    var lastHandledTrimSeq by remember(itemId) { mutableLongStateOf(scriptEditorTrimEvent.sequence) }
    LaunchedEffect(scriptEditorTrimEvent.sequence) {
        if (scriptEditorTrimEvent.sequence > lastHandledTrimSeq) {
            lastHandledTrimSeq = scriptEditorTrimEvent.sequence
            val evicted = editHistory.trim(aggressive = scriptEditorTrimEvent.tier.isAggressive)
            host.scriptEditorDrafts.trim(
                aggressive = scriptEditorTrimEvent.tier.isAggressive,
                protectedItemId = itemId,
            )
            if (evicted > 0) {
                historyVersion += 1
            }
        }
    }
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
    var searchFocusRequestToken by remember(itemId) { mutableIntStateOf(0) }
    val editorFocusRequester = remember(itemId) { FocusRequester() }

    var loading by remember(itemId) {
        mutableStateOf(!initialDraftResolution.hasLoadedSource && !isRestrictedTaskReadOnly)
    }
    var saving by remember(itemId) { mutableStateOf(false) }
    var loadError by remember(itemId) { mutableStateOf<String?>(null) }
    var loadAttempt by remember(itemId) { mutableIntStateOf(0) }
    var compileErrors by remember(itemId) { mutableStateOf<List<String>>(emptyList()) }
    var compilePreprocessorDiagnostics by remember(itemId) { mutableStateOf<List<LslPreprocessorDiagnostic>>(emptyList()) }
    var lintDiagnostics by remember(itemId) { mutableStateOf<List<ScriptLintDiagnostic>>(emptyList()) }
    var showLocalLintBanner by remember(itemId) { mutableStateOf(false) }
    var pendingUploadConfirm by remember(itemId) { mutableStateOf(false) }
    var statusText by remember(itemId) { mutableStateOf<String?>(null) }
    var statusIsError by remember(itemId) { mutableStateOf(false) }
    var showDiscardConfirm by remember(itemId) { mutableStateOf(false) }
    var showLoadOverwriteConfirm by remember(itemId) { mutableStateOf(false) }
    var showHistoryDialog by remember(itemId) { mutableStateOf(false) }
    var historyRevisions by remember(itemId) { mutableStateOf<List<ScriptRevision>>(emptyList()) }
    var historyInitialRevisionId by remember(itemId) { mutableStateOf<String?>(null) }
    var pendingRecoveredRevision by remember(itemId) { mutableStateOf<ScriptRevision?>(null) }
    var checkedRecoveryForBaseline by remember(itemId) { mutableStateOf(false) }
    var pendingExportKind by rememberSaveable(itemId) { mutableStateOf(ScriptExportKind.SOURCE) }
    var pendingExportFileName by rememberSaveable(itemId) { mutableStateOf("") }

    val preprocConfig by host.lslPreprocessorConfig.collectAsStateWithLifecycle()
    val isLslTarget = scriptTarget.language == ScriptLanguage.LSL
    var activeTab by rememberSaveable(itemId) { mutableStateOf(LslEditorTab.SOURCE) }
    var showPreprocStrip by rememberSaveable(itemId) { mutableStateOf(false) }
    var preprocResult by remember(itemId) { mutableStateOf<LslPreprocessorResult?>(null) }
    var preprocRunning by remember(itemId) { mutableStateOf(false) }

    val updateStatus: (String?, Boolean) -> Unit = { text, isError ->
        statusText = text
        statusIsError = isError
    }

    val dictationBindings = rememberLslScriptDictationBindings(
        host = host,
        itemId = itemId,
        readOnly = readOnly,
        scriptTarget = scriptTarget,
        editorValueProvider = { editorValue },
        onEditorValueChange = { editorValue = it },
        updateSource = updateSource,
        editHistory = editHistory,
        onHistoryMutated = { historyVersion += 1 },
        onClearPendingUploadConfirm = { pendingUploadConfirm = false },
        statusIsErrorProvider = { statusIsError },
        onStatusChange = updateStatus,
    )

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
    val openSearch: () -> Unit = {
        if (canShowEditorTools) {
            showSearchToolbar = true
            searchFocusRequestToken += 1
        }
    }
    val closeSearch: () -> Unit = {
        showSearchToolbar = false
        showReplaceRow = false
        searchQuery = ""
        activeMatchIndex = 0
        editorFocusRequester.tryRequestFocus()
    }

    val activeCursorOffset = editorValue.selection.end.coerceIn(0, editorValue.text.length)
    val autocompleteSuggestions = remember(
        editorValue.text,
        activeCursorOffset,
        scriptTarget.language,
        canShowEditorTools,
        readOnly,
    ) {
        if (!canShowEditorTools || readOnly) {
            emptyList()
        } else {
            ScriptAssistantEngine.suggestCompletions(
                source = editorValue.text,
                cursorOffset = activeCursorOffset,
                language = scriptTarget.language,
            )
        }
    }
    val activeSignatureHint = remember(
        editorValue.text,
        activeCursorOffset,
        scriptTarget.language,
        canShowEditorTools,
        readOnly,
    ) {
        if (!canShowEditorTools || readOnly) {
            null
        } else {
            ScriptAssistantEngine.activeSignatureHint(
                source = editorValue.text,
                cursorOffset = activeCursorOffset,
                language = scriptTarget.language,
            )
        }
    }

    val applyEditorEdit: (TextFieldValue, Boolean) -> Unit = { next, coalesce ->
        if (!readOnly) {
            val textChangedFromCurrent = next.text != editorValue.text
            val hadDictation = dictationBindings.hasActiveDictation()
            if (hadDictation) {
                dictationBindings.cancelActiveDictation()
            }
            if (!textChangedFromCurrent && hadDictation) {
                val clampedStart = next.selection.start.coerceIn(0, editorValue.text.length)
                val clampedEnd = next.selection.end.coerceIn(clampedStart, editorValue.text.length)
                editorValue = editorValue.copy(selection = TextRange(clampedStart, clampedEnd))
            } else {
                if (next.text != editorValue.text) {
                    editHistory.record(editorValue, next, coalesce = coalesce)
                    historyVersion += 1
                    pendingUploadConfirm = false
                }
                editorValue = next
                if (next.text != source) {
                    updateSource(next.text)
                }
            }
        }
    }

    val performUndo: () -> Unit = {
        if (!readOnly) {
            dictationBindings.cancelActiveDictation()
            editHistory.undo(editorValue)?.let { restored ->
                editorValue = restored
                updateSource(restored.text)
                historyVersion += 1
            }
        }
    }

    val performRedo: () -> Unit = {
        if (!readOnly) {
            dictationBindings.cancelActiveDictation()
            editHistory.redo(editorValue)?.let { restored ->
                editorValue = restored
                updateSource(restored.text)
                historyVersion += 1
            }
        }
    }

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

    val experienceController = rememberTaskScriptExperienceController(
        host = host,
        objectId = objectId,
        itemId = itemId,
        isConnected = isConnected,
    )
    val rlvaAllowsViewScript = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewScript()
    }
    val revisionKey = remember(objectId, itemId) {
        if (objectId != null) {
            ScriptRevisionKey.Task(taskId = objectId, itemId = itemId)
        } else {
            ScriptRevisionKey.Inventory(itemId = itemId)
        }
    }
    val revisionAccountKey = remember(itemId, objectId) { host.activeAccountKey() }
    val canUseRevisions = canShowEditorTools &&
        !isRestrictedTaskReadOnly &&
        !effectiveReadOnly &&
        rlvaAllowsViewScript &&
        revisionAccountKey.isNotBlank()
    val effectiveHasLoadedSource = hasLoadedSource && !missingRestoredDraft
    val isDirty = !readOnly && (
        LslScriptEditorLogic.isDirty(
            hasLoadedSource = effectiveHasLoadedSource,
            loadError = loadError,
            source = source,
            baselineFingerprint = baselineFingerprint,
        ) || experienceController.state.isDirty
        )

    // Detect a persisted local draft that differs from the fetched live baseline so the resident
    // can restore or compare it after a process kill or disconnect without silently overwriting live source.
    LaunchedEffect(canUseRevisions, baselineSource, checkedRecoveryForBaseline, revisionAccountKey, revisionKey) {
        if (!canUseRevisions || baselineSource == null || checkedRecoveryForBaseline) return@LaunchedEffect
        val latest = withContext(Dispatchers.IO) {
            host.scriptRevisionStore.latestRevision(revisionAccountKey, revisionKey)
        }
        checkedRecoveryForBaseline = true
        if (latest != null && latest.source != baselineSource && latest.source != source) {
            pendingRecoveredRevision = latest
        }
    }

    // Debounced local draft autosave to disk (survives process kills, disconnects, and memory trims).
    LaunchedEffect(canUseRevisions, isDirty, source, scriptTarget, revisionAccountKey, revisionKey) {
        if (!canUseRevisions || !isDirty) return@LaunchedEffect
        delay(SCRIPT_REVISION_AUTOSAVE_DEBOUNCE_MS)
        val snapshotSource = source
        val snapshotTarget = scriptTarget.name
        val _ = withContext(Dispatchers.IO) {
            host.scriptRevisionStore.record(
                accountKey = revisionAccountKey,
                key = revisionKey,
                source = snapshotSource,
                kind = ScriptRevisionKind.AUTOSAVE,
                target = snapshotTarget,
            )
        }
    }

    val latestCanUseRevisions by rememberUpdatedState(canUseRevisions)
    val latestIsDirty by rememberUpdatedState(isDirty)
    val latestSourceForDispose by rememberUpdatedState(source)
    val latestTargetForDispose by rememberUpdatedState(scriptTarget.name)
    DisposableEffect(revisionAccountKey, revisionKey) {
        onDispose {
            if (latestCanUseRevisions && latestIsDirty) {
                val flushSource = latestSourceForDispose
                val flushTarget = latestTargetForDispose
                val _ = host.scope.launch(Dispatchers.IO) {
                    val _ = host.scriptRevisionStore.record(
                        accountKey = revisionAccountKey,
                        key = revisionKey,
                        source = flushSource,
                        kind = ScriptRevisionKind.AUTOSAVE,
                        target = flushTarget,
                    )
                }
            }
        }
    }

    val openHistoryDialog: (String?) -> Unit = { initialRevisionId ->
        if (canUseRevisions) {
            historyInitialRevisionId = initialRevisionId
            val _ = scope.launch {
                historyRevisions = withContext(Dispatchers.IO) {
                    host.scriptRevisionStore.listRevisions(revisionAccountKey, revisionKey)
                }
                showHistoryDialog = true
            }
        }
    }

    val performRevisionRollback: (ScriptRevision) -> Unit = { revision ->
        if (!effectiveReadOnly) {
            dictationBindings.cancelActiveDictation()
            applyEditorEdit(TextFieldValue(text = revision.source, selection = TextRange(0)), false)
            compileErrors = emptyList()
            compilePreprocessorDiagnostics = emptyList()
            pendingRecoveredRevision = null
            showHistoryDialog = false
            updateStatus(
                context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_history_rolled_back),
                false,
            )
        }
    }
    val canSave = LslScriptEditorLogic.canSave(
        saving = saving,
        loading = loading,
        loadError = loadError,
        hasLoadedSource = effectiveHasLoadedSource,
        readOnly = effectiveReadOnly,
    ) && !experienceController.state.blocksSave
    val dismissAction = LslScriptEditorLogic.dismissAction(saving = saving, isDirty = isDirty)
    val requestDismiss = {
        when (dismissAction) {
            LslEditorDismissAction.BLOCK -> Unit

            LslEditorDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true

            LslEditorDismissAction.DISMISS -> {
                host.scriptEditorDrafts.remove(itemId)
                onDismiss()
            }
        }
    }

    LslScriptLoadAndAnalysisEffects(
        host = host,
        objectId = objectId,
        itemId = itemId,
        assetId = assetId,
        ownerId = ownerId,
        scriptName = scriptName,
        loadMode = loadMode,
        loadAttempt = loadAttempt,
        source = source,
        scriptTarget = scriptTarget,
        supportsSlua = supportsSlua,
        runState = runState,
        isLslTarget = isLslTarget,
        activeTab = activeTab,
        preprocConfig = preprocConfig,
        canShowEditorTools = canShowEditorTools,
        hasLoadedSourceProvider = { hasLoadedSource },
        missingRestoredDraftProvider = { missingRestoredDraft },
        editHistory = editHistory,
        updateSource = updateSource,
        onResetPreprocForNonLsl = {
            activeTab = LslEditorTab.SOURCE
            preprocResult = null
            preprocRunning = false
        },
        onPreprocResultChange = { preprocResult = it },
        onPreprocRunningChange = { preprocRunning = it },
        onLintDiagnosticsChange = { lintDiagnostics = it },
        onClearPendingUploadConfirm = { pendingUploadConfirm = false },
        onRunningChange = { running = it },
        onScriptTargetChange = { scriptTarget = it },
        onBaselineFingerprintChange = { baselineFingerprint = it },
        onBaselineSourceChange = { baselineSource = it },
        onEditorValueChange = { editorValue = it },
        onHistoryMutated = { historyVersion += 1 },
        onHasLoadedSourceChange = { hasLoadedSource = it },
        onClearSavedDraftToken = { savedDraftToken = null },
        onClearMissingRestoredDraft = { missingRestoredDraft = false },
        onLoadErrorChange = { loadError = it },
        onLoadingChange = { loading = it },
        onStatusChange = updateStatus,
    )

    val activeHighlightRanges = if (showSearchToolbar) searchMatches else emptyList()
    val warningUnderlineRanges = remember(lintDiagnostics, source.length) {
        lintDiagnostics.mapNotNull { diag ->
            if (diag.severity != ScriptLintSeverity.WARNING) return@mapNotNull null
            val start = diag.startOffset ?: return@mapNotNull null
            val end = diag.endOffset ?: return@mapNotNull null
            if (start in 0 until end && end <= source.length) start until end else null
        }
    }
    val syntaxCache = remember { LslSyntaxSpanCache() }
    val lslTransformation = remember(
        scriptTarget.language,
        cs.primary,
        cs.onPrimary,
        cs.secondary,
        cs.tertiary,
        cs.secondaryContainer,
        cs.onSecondaryContainer,
        lp.ok,
        lp.mutedOnSurface,
        activeHighlightRanges,
        resolvedMatchIndex,
        warningUnderlineRanges,
        syntaxCache,
    ) {
        LslSyntaxTransformation.fromTheme(
            colorScheme = cs,
            linkpointColors = lp,
            language = scriptTarget.language,
            matchRanges = activeHighlightRanges,
            activeMatchIndex = resolvedMatchIndex,
            warningUnderlineRanges = warningUnderlineRanges,
            syntaxCache = syntaxCache,
        )
    }

    val vmLabel = when (scriptTarget) {
        ScriptTarget.MONO -> stringResource(R.string.world_lsl_script_editor_mono)
        ScriptTarget.LSL2 -> stringResource(R.string.world_lsl_script_editor_lsl2)
        ScriptTarget.SLUA -> stringResource(R.string.world_lsl_script_editor_slua)
    }
    val activeLanguageLabel = when (scriptTarget) {
        ScriptTarget.MONO -> stringResource(R.string.world_lsl_script_editor_lang_mono)
        ScriptTarget.LSL2 -> stringResource(R.string.world_lsl_script_editor_lang_lsl2)
        ScriptTarget.SLUA -> stringResource(R.string.world_lsl_script_editor_lang_slua)
    }
    val selectScriptTarget: (ScriptTarget) -> Unit = { nextTarget ->
        if (nextTarget != ScriptTarget.SLUA || supportsSlua) {
            val previousLanguage = scriptTarget.language
            scriptTarget = nextTarget
            if (previousLanguage != nextTarget.language &&
                !isDirty &&
                LslScriptEditorLogic.isStarterTemplate(source)
            ) {
                val starter = LslScriptEditorLogic.defaultSourceFor(nextTarget)
                updateSource(starter)
                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(starter)
                baselineSource = starter
                editorValue = TextFieldValue(starter)
                editHistory.clear()
                historyVersion += 1
            }
        }
    }

    val fileTransferActions = rememberLslScriptFileTransferActions(
        host = host,
        scope = scope,
        assetId = assetId,
        scriptName = scriptName,
        scriptTarget = scriptTarget,
        sourceProvider = { source },
        isDirty = isDirty,
        canShowEditorTools = canShowEditorTools,
        readOnly = readOnly,
        canCopy = canCopy,
        activeTab = activeTab,
        isLslTarget = isLslTarget,
        preprocConfig = preprocConfig,
        preprocResult = preprocResult,
        onPreprocResultChange = { preprocResult = it },
        preprocRunning = preprocRunning,
        pendingExportKindProvider = { pendingExportKind },
        onPendingExportKindChange = { pendingExportKind = it },
        pendingExportFileNameProvider = { pendingExportFileName },
        onPendingExportFileNameChange = { pendingExportFileName = it },
        cancelActiveDictation = dictationBindings.cancelActiveDictation,
        applyEditorEdit = applyEditorEdit,
        onClearCompileErrors = {
            compileErrors = emptyList()
            compilePreprocessorDiagnostics = emptyList()
        },
        onShowLoadOverwriteConfirm = { showLoadOverwriteConfirm = true },
        onStatusChange = updateStatus,
    )

    val scriptStatusLabel = if (isTaskScript) {
        if (running) {
            stringResource(R.string.world_lsl_script_editor_status_running, vmLabel)
        } else {
            stringResource(R.string.world_lsl_script_editor_status_stopped, vmLabel)
        }
    } else {
        stringResource(R.string.world_lsl_script_editor_status_inventory, vmLabel)
    }

    ThemedBottomSheet(
        title = scriptName,
        subtitle = scriptStatusLabel,
        onDismissRequest = requestDismiss,
        onClose = requestDismiss,
        canDismiss = dismissAction == LslEditorDismissAction.DISMISS,
        onDismissBlocked = {
            if (dismissAction == LslEditorDismissAction.CONFIRM_DISCARD) {
                showDiscardConfirm = true
            }
        },
        accentColor = if (!isTaskScript || running) cs.primary else cs.error,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        closeTestTag = "lsl_close_button",
        modifier = Modifier.transcriptSearchKeyShortcuts(
            isOpen = showSearchToolbar && canShowEditorTools,
            onOpen = openSearch,
            onClose = closeSearch,
        ),
        headerActions = {
            LslScriptEditorHeaderActions(
                host = host,
                context = context,
                objectId = objectId,
                itemId = itemId,
                readOnly = readOnly,
                isDirty = isDirty,
                running = running,
                onRunningChange = { running = it },
                isConnected = isConnected,
                canControlScript = canControlScript,
                disconnectedMsg = disconnectedMsg,
                scriptTarget = scriptTarget,
                vmLabel = vmLabel,
                supportsSlua = supportsSlua,
                onSelectTarget = selectScriptTarget,
                experienceController = experienceController,
                onStatusChange = updateStatus,
            )
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
            val hostUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            val useTwoColumnLayout = shouldUseTwoColumnScriptEditorLayout(
                adaptiveDialogTwoColumn = adaptiveSheetSpec.twoColumn,
                availableHeight = maxHeight,
                hostUnifiedScroll = hostUnifiedScroll,
            )
            val hasExpandedSingleColumnChrome = (showSearchToolbar && showReplaceRow) ||
                showLocalLintBanner
            val useCompactBodyScroll = !hostUnifiedScroll && (
                shouldUseCompactScriptEditorBodyScroll(maxHeight) ||
                    (!useTwoColumnLayout && hasExpandedSingleColumnChrome)
                )
            val editorPaneFocusController = rememberMovableFocusController(useTwoColumnLayout)
            val codeEditorSlot = rememberMovableSlot<Modifier> { paneModifier ->
                LslScriptEditorCodePane(
                    modifier = paneModifier,
                    scope = scope,
                    isRestrictedTaskReadOnly = isRestrictedTaskReadOnly,
                    loading = loading,
                    loadError = loadError,
                    onRetryLoad = {
                        loadError = null
                        statusText = null
                        statusIsError = false
                        loading = true
                        loadAttempt += 1
                    },
                    hostUnifiedScroll = hostUnifiedScroll,
                    useCompactBodyScroll = useCompactBodyScroll,
                    isLslTarget = isLslTarget,
                    activeTab = activeTab,
                    preprocConfig = preprocConfig,
                    preprocResult = preprocResult,
                    preprocRunning = preprocRunning,
                    lslTransformation = lslTransformation,
                    lineCount = lineCount,
                    vScroll = vScroll,
                    hScroll = hScroll,
                    editorValue = editorValue,
                    source = source,
                    readOnly = readOnly,
                    textLayoutResult = textLayoutResult,
                    onTextLayout = { textLayoutResult = it },
                    onEditorValueChange = { next ->
                        if (!readOnly) {
                            applyEditorEdit(next, true)
                        } else {
                            editorValue = next.copy(text = source)
                        }
                    },
                    editorPaneFocusController = editorPaneFocusController,
                    editorFocusRequester = editorFocusRequester,
                )
            }

            val assistantBarsSlot: @Composable () -> Unit = {
                // IME-docked assistant bars (signature hint + autocomplete) & symbol accessory bar
                if (canShowEditorTools && !readOnly && activeTab == LslEditorTab.SOURCE) {
                    LslScriptEditorAssistantBars(
                        activeSignatureHint = activeSignatureHint,
                        autocompleteSuggestions = autocompleteSuggestions,
                        editorValue = editorValue,
                        cancelActiveDictation = dictationBindings.cancelActiveDictation,
                        applyEditorEdit = applyEditorEdit,
                    )
                }
            }

            val performSimulatorSave: () -> Unit = {
                dictationBindings.cancelActiveDictation()
                val sourceToSave = source
                pendingUploadConfirm = false
                showLocalLintBanner = false
                saving = true
                compileErrors = emptyList()
                compilePreprocessorDiagnostics = emptyList()
                statusText = context.getString(R.string.world_lsl_script_editor_status_compiling)
                statusIsError = false
                val _ = scope.launch {
                    executeLslSimulatorSave(
                        context = context,
                        host = host,
                        objectId = objectId,
                        itemId = itemId,
                        scriptName = scriptName,
                        sourceToSave = sourceToSave,
                        scriptTarget = scriptTarget,
                        running = running,
                        isTaskScript = isTaskScript,
                        isLslTarget = isLslTarget,
                        preprocConfig = preprocConfig,
                        experienceController = experienceController,
                        disconnectedMsg = disconnectedMsg,
                        onCompileResults = { errors, preprocDiagnostics ->
                            compileErrors = errors
                            compilePreprocessorDiagnostics = preprocDiagnostics
                        },
                        onBaselineFingerprintChange = { baselineFingerprint = it },
                        onBaselineSourceChange = { baselineSource = it },
                        recordRevision = if (canUseRevisions) {
                            { snapSource, kind, outcome, errCount ->
                                val _ = withContext(Dispatchers.IO) {
                                    host.scriptRevisionStore.record(
                                        accountKey = revisionAccountKey,
                                        key = revisionKey,
                                        source = snapSource,
                                        kind = kind,
                                        target = scriptTarget.name,
                                        compileOutcome = outcome,
                                        errorCount = errCount,
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        onStatusChange = updateStatus,
                        onSavingFinished = { saving = false },
                    )
                }
            }

            val topStripsSlot: @Composable () -> Unit = {
                LslScriptEditorTopStrips(
                    host = host,
                    objectId = objectId,
                    isConnected = isConnected,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    activeLanguageLabel = activeLanguageLabel,
                    scriptTarget = scriptTarget,
                    canShowEditorTools = canShowEditorTools,
                    readOnly = readOnly,
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    isLslTarget = isLslTarget,
                    editHistory = editHistory,
                    historyVersion = historyVersion,
                    lintDiagnostics = lintDiagnostics,
                    showLocalLintBanner = showLocalLintBanner,
                    onShowLocalLintBannerChange = { showLocalLintBanner = it },
                    dictationBindings = dictationBindings,
                    performUndo = performUndo,
                    performRedo = performRedo,
                    editorValue = editorValue,
                    applyEditorEdit = applyEditorEdit,
                    preprocConfig = preprocConfig,
                    preprocResult = preprocResult,
                    showPreprocStrip = showPreprocStrip,
                    onTogglePreprocStrip = { showPreprocStrip = !showPreprocStrip },
                    fileTransferActions = fileTransferActions,
                    experienceController = experienceController,
                    source = source,
                    showSearchToolbar = showSearchToolbar,
                    onOpenSearch = openSearch,
                    onCloseSearch = closeSearch,
                    searchFocusRequestToken = searchFocusRequestToken,
                    showReplaceRow = showReplaceRow,
                    onToggleReplaceRow = { showReplaceRow = !showReplaceRow },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    replaceQuery = replaceQuery,
                    onReplaceQueryChange = { replaceQuery = it },
                    matchCase = matchCase,
                    onToggleMatchCase = { matchCase = !matchCase },
                    searchMatches = searchMatches,
                    resolvedMatchIndex = resolvedMatchIndex,
                    onActiveMatchIndexChange = { activeMatchIndex = it },
                    scrollToOffset = scrollToOffset,
                    jumpToMatch = jumpToMatch,
                    goToLineInput = goToLineInput,
                    onGoToLineInputChange = { goToLineInput = it },
                    performGoToLine = performGoToLine,
                    showHistoryControl = canUseRevisions,
                    onOpenHistory = { openHistoryDialog(null) },
                    recoveredDraftTimestampMs = if (canUseRevisions) pendingRecoveredRevision?.timestampMs else null,
                    onRestoreRecoveredDraft = {
                        pendingRecoveredRevision?.let(performRevisionRollback)
                    },
                    onCompareRecoveredDraft = {
                        val recovered = pendingRecoveredRevision
                        if (recovered != null) {
                            openHistoryDialog(recovered.id)
                        }
                    },
                    onDismissRecoveredDraft = { pendingRecoveredRevision = null },
                )
            }

            val statusBannerSlot: @Composable (Boolean, Modifier) -> Unit = { sidePane, bannerModifier ->
                LslScriptEditorStatusBanner(
                    context = context,
                    compilePreprocessorDiagnostics = compilePreprocessorDiagnostics,
                    compileErrors = compileErrors,
                    isLslTarget = isLslTarget,
                    preprocConfig = preprocConfig,
                    activeTab = activeTab,
                    preprocResult = preprocResult,
                    showLocalLintBanner = showLocalLintBanner,
                    lintDiagnostics = lintDiagnostics,
                    statusText = statusText,
                    statusIsError = statusIsError,
                    rlvaAllowsViewScript = rlvaAllowsViewScript,
                    pendingUploadConfirm = pendingUploadConfirm,
                    readOnly = readOnly,
                    isConnected = isConnected,
                    canSave = canSave,
                    source = source,
                    editorValue = editorValue,
                    onPerformSimulatorSave = performSimulatorSave,
                    onSelectSourceTab = { activeTab = LslEditorTab.SOURCE },
                    scrollToOffset = scrollToOffset,
                    cancelActiveDictation = dictationBindings.cancelActiveDictation,
                    applyEditorEdit = applyEditorEdit,
                    sidePane = sidePane,
                    modifier = bannerModifier,
                )
            }

            Column(
                modifier = if (useCompactBodyScroll) {
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxSize()
                },
            ) {
                topStripsSlot()

                if (useTwoColumnLayout) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(0.65f)
                                .fillMaxHeight(),
                        ) {
                            codeEditorSlot(Modifier.weight(1f))
                            assistantBarsSlot()
                        }
                        ThemedVerticalDivider(style = ThemedDividerStyle.SUBTLE)
                        statusBannerSlot(
                            true,
                            Modifier
                                .weight(0.35f)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    codeEditorSlot(
                        if (useCompactBodyScroll) Modifier.heightIn(min = 120.dp) else Modifier.weight(1f),
                    )
                    assistantBarsSlot()
                    statusBannerSlot(false, Modifier)
                }

                LslScriptEditorBottomActionBar(
                    context = context,
                    host = host,
                    objectId = objectId,
                    itemId = itemId,
                    isConnected = isConnected,
                    canControlScript = canControlScript,
                    readOnly = readOnly,
                    canSave = canSave,
                    saving = saving,
                    source = source,
                    scriptTarget = scriptTarget,
                    disconnectedMsg = disconnectedMsg,
                    requestDismiss = requestDismiss,
                    cancelActiveDictation = dictationBindings.cancelActiveDictation,
                    onLintDiagnosticsBeforeSave = { lintDiagnostics = it },
                    onBlockSaveForLintErrors = {
                        compileErrors = emptyList()
                        compilePreprocessorDiagnostics = emptyList()
                        statusText = null
                        statusIsError = false
                        showLocalLintBanner = true
                        pendingUploadConfirm = true
                    },
                    onPerformSimulatorSave = performSimulatorSave,
                    onStatusChange = updateStatus,
                )
            }
        }
    }

    LslScriptEditorSecondaryOverlays(
        host = host,
        itemId = itemId,
        scriptName = scriptName,
        source = source,
        baselineSource = baselineSource,
        effectiveReadOnly = effectiveReadOnly,
        canUseRevisions = canUseRevisions,
        showDiscardConfirm = showDiscardConfirm,
        onDismissDiscard = { showDiscardConfirm = false },
        onConfirmDiscard = {
            showDiscardConfirm = false
            host.scriptEditorDrafts.remove(itemId)
            onDismiss()
        },
        showLoadOverwriteConfirm = showLoadOverwriteConfirm,
        onDismissLoadOverwrite = { showLoadOverwriteConfirm = false },
        onConfirmLoadOverwrite = {
            showLoadOverwriteConfirm = false
            fileTransferActions.launchOpenScriptFile()
        },
        experienceController = experienceController,
        showHistoryDialog = showHistoryDialog,
        historyRevisions = historyRevisions,
        historyInitialRevisionId = historyInitialRevisionId,
        onRollbackRevision = performRevisionRollback,
        onDismissHistory = { showHistoryDialog = false },
    )
}

@Composable
private fun LslScriptEditorSecondaryOverlays(
    host: ViewerHost,
    itemId: UUID,
    scriptName: String,
    source: String,
    baselineSource: String?,
    effectiveReadOnly: Boolean,
    canUseRevisions: Boolean,
    showDiscardConfirm: Boolean,
    onDismissDiscard: () -> Unit,
    onConfirmDiscard: () -> Unit,
    showLoadOverwriteConfirm: Boolean,
    onDismissLoadOverwrite: () -> Unit,
    onConfirmLoadOverwrite: () -> Unit,
    experienceController: TaskScriptExperienceController,
    showHistoryDialog: Boolean,
    historyRevisions: List<ScriptRevision>,
    historyInitialRevisionId: String?,
    onRollbackRevision: (ScriptRevision) -> Unit,
    onDismissHistory: () -> Unit,
) {
    LslScriptEditorConfirmDialogs(
        scriptName = scriptName,
        showDiscardConfirm = showDiscardConfirm,
        onConfirmDiscard = onConfirmDiscard,
        onDismissDiscard = onDismissDiscard,
        showLoadOverwriteConfirm = showLoadOverwriteConfirm,
        onConfirmLoadOverwrite = onConfirmLoadOverwrite,
        onDismissLoadOverwrite = onDismissLoadOverwrite,
    )

    LslExperienceProfileSheet(
        host = host,
        experienceId = experienceController.profileExperienceId,
        state = experienceController.state,
        onDismiss = experienceController.onDismissProfile,
    )

    if (showHistoryDialog && canUseRevisions) {
        LslScriptRevisionHistoryDialog(
            scriptName = scriptName,
            revisions = historyRevisions,
            currentSource = source,
            baselineSource = baselineSource,
            readOnly = effectiveReadOnly,
            initialSelectedRevisionId = historyInitialRevisionId,
            onRollback = onRollbackRevision,
            onDismiss = onDismissHistory,
        )
    }
}

@Composable
private fun LslScriptEditorHeaderActions(
    host: ViewerHost,
    context: android.content.Context,
    objectId: UUID?,
    itemId: UUID,
    readOnly: Boolean,
    isDirty: Boolean,
    running: Boolean,
    onRunningChange: (Boolean) -> Unit,
    isConnected: Boolean,
    canControlScript: Boolean,
    disconnectedMsg: String,
    scriptTarget: ScriptTarget,
    vmLabel: String,
    supportsSlua: Boolean,
    onSelectTarget: (ScriptTarget) -> Unit,
    experienceController: TaskScriptExperienceController,
    onStatusChange: (String?, Boolean) -> Unit,
) {
    LslScriptEditorHeaderBadges(
        readOnly = readOnly,
        isDirty = isDirty,
    )
    if (objectId != null) {
        ThemedChip(
            selected = running,
            enabled = isConnected && canControlScript,
            onClick = {
                if (!canControlScript) return@ThemedChip
                val next = !running
                try {
                    var dispatched = false
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = {
                                onStatusChange(it, true)
                            },
                        ) {
                            dispatched = host.session.setScriptRunning(objectId, itemId, next)
                        }
                    ) {
                        if (dispatched) {
                            onRunningChange(next)
                        } else {
                            onStatusChange(context.getString(R.string.core_notice_rlva_edit_restricted), true)
                        }
                    }
                } catch (e: IllegalArgumentException) {
                    onStatusChange(
                        e.toUserFacingError(
                            context,
                            fallbackResId = R.string.world_build_studio_features_read_only,
                            logTag = "LslScriptEditorDialog",
                        ),
                        true,
                    )
                }
            },
            leadingIcon = {
                Icon(
                    imageVector = if (running) LinkpointIcons.Media.Play else LinkpointIcons.Media.Stop,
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
        ScriptTargetSelectorChip(
            scriptTarget = scriptTarget,
            vmLabel = vmLabel,
            supportsSlua = supportsSlua,
            onSelectTarget = onSelectTarget,
        )
    }
    if (objectId != null) {
        LslExperienceHeaderChip(
            state = experienceController.state,
            cachedSummaries = experienceController.cachedSummaries,
            onClick = experienceController.onToggleStrip,
        )
    }
}

@Composable
private fun LslScriptEditorCodePane(
    scope: kotlinx.coroutines.CoroutineScope,
    isRestrictedTaskReadOnly: Boolean,
    loading: Boolean,
    loadError: String?,
    onRetryLoad: () -> Unit,
    hostUnifiedScroll: Boolean,
    useCompactBodyScroll: Boolean,
    isLslTarget: Boolean,
    activeTab: LslEditorTab,
    preprocConfig: app.linkpoint.core.lsl.LslPreprocessorConfig,
    preprocResult: LslPreprocessorResult?,
    preprocRunning: Boolean,
    lslTransformation: LslSyntaxTransformation,
    lineCount: Int,
    vScroll: androidx.compose.foundation.ScrollState,
    hScroll: androidx.compose.foundation.ScrollState,
    editorValue: TextFieldValue,
    source: String,
    readOnly: Boolean,
    textLayoutResult: TextLayoutResult?,
    onTextLayout: (TextLayoutResult) -> Unit,
    onEditorValueChange: (TextFieldValue) -> Unit,
    editorPaneFocusController: app.linkpoint.viewer.ui.components.MovableFocusController?,
    editorFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val frostedCs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(frostedCs.surfaceContainerLowest),
    ) {
        when {
            isRestrictedTaskReadOnly -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 340.dp)
                        .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.sectionSpacing)
                        .testTag("lsl_read_only_state"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(LocalLinkpointLook.current.badgeShape)
                            .background(frostedCs.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = null,
                            tint = frostedCs.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                    Text(
                        text = stringResource(R.string.world_lsl_script_editor_read_only_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = frostedCs.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.linkpointHeading(),
                    )
                    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        text = stringResource(R.string.world_lsl_script_editor_read_only_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = frostedCs.onSurfaceVariant,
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

            loadError != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                        .then(if (hostUnifiedScroll || useCompactBodyScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.sectionSpacing)
                        .testTag("lsl_load_error_state"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(LocalLinkpointLook.current.badgeShape)
                            .background(frostedCs.themedSubtleContainerTint(ContainerTone.ERROR)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = frostedCs.error,
                        )
                    }
                    Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                    Text(
                        text = stringResource(R.string.world_lsl_script_editor_load_error_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = frostedCs.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointHeading(),
                    )
                    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        text = stringResource(
                            R.string.world_lsl_script_editor_load_error_body,
                            loadError.trimEnd('.'),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = frostedCs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                    ThemedButton(
                        onClick = onRetryLoad,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lsl_retry_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = null,
                            modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                        )
                        Text(stringResource(R.string.world_lsl_script_editor_retry))
                    }
                }
            }

            else -> {
                if (isLslTarget && activeTab == LslEditorTab.PREPROCESSED) {
                    LslPreprocessedPreviewPane(
                        config = preprocConfig,
                        result = preprocResult,
                        isRunning = preprocRunning,
                        lslTransformation = lslTransformation,
                    )
                } else {
                    val lineNumbersText = remember(lineCount) {
                        (1..lineCount).joinToString("\n")
                    }
                    val editorCodeStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (hostUnifiedScroll || useCompactBodyScroll) Modifier else Modifier.verticalScroll(vScroll))
                            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    ) {
                        Text(
                            text = lineNumbersText,
                            style = editorCodeStyle.copy(
                                fontFeatureSettings = "tnum",
                                color = lp.mutedOnSurface,
                            ),
                            modifier = Modifier
                                .width(44.dp)
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                        )
                        ThemedVerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                        )
                        val lslSourceCd = stringResource(R.string.world_lsl_source_code_cd)
                        val editorBringIntoViewRequester = remember { BringIntoViewRequester() }
                        var editorHasFocus by remember { mutableStateOf(false) }
                        LaunchedEffect(editorHasFocus, editorValue.selection, textLayoutResult) {
                            if (!editorHasFocus) return@LaunchedEffect
                            val layout = textLayoutResult
                            if (layout != null) {
                                val cursorOffset = editorValue.selection.end.coerceIn(0, layout.layoutInput.text.length)
                                val cursorRect = layout.getCursorRect(cursorOffset)
                                editorBringIntoViewRequester.bringIntoView(cursorRect)
                            } else {
                                editorBringIntoViewRequester.bringIntoView()
                            }
                        }
                        val editorInteractionSource = remember { MutableInteractionSource() }
                        BasicTextField(
                            value = editorValue,
                            onValueChange = onEditorValueChange,
                            readOnly = readOnly,
                            interactionSource = editorInteractionSource,
                            onTextLayout = onTextLayout,
                            textStyle = editorCodeStyle.copy(
                                color = frostedCs.onSurface,
                            ),
                            cursorBrush = SolidColor(frostedCs.primary),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                            ),
                            visualTransformation = lslTransformation,
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(editorFocusRequester)
                                .movableFocusPreserving(editorPaneFocusController)
                                .linkpointFocusRing(interactionSource = editorInteractionSource)
                                .horizontalScroll(hScroll)
                                .bringIntoViewRequester(editorBringIntoViewRequester)
                                .onFocusChanged { focusState ->
                                    editorHasFocus = focusState.hasFocus
                                    if (focusState.hasFocus) {
                                        val _ = scope.launch {
                                            val layout = textLayoutResult
                                            if (layout != null) {
                                                val cursorOffset = editorValue.selection.end
                                                    .coerceIn(0, layout.layoutInput.text.length)
                                                editorBringIntoViewRequester.bringIntoView(
                                                    layout.getCursorRect(cursorOffset),
                                                )
                                            } else {
                                                editorBringIntoViewRequester.bringIntoView()
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = LocalLinkpointDensity.current.listSpacing)
                                .then(if (!readOnly) Modifier.autoWorldTextInputFocus() else Modifier)
                                .semantics {
                                    contentDescription = lslSourceCd
                                }
                                .testTag("lsl_source_input"),
                        )
                    }
                }
            }
        }
    }
}

private fun FocusRequester.tryRequestFocus() {
    try {
        requestFocus()
    } catch (_: Exception) {
        // Focus target may not be attached (e.g., Preprocessed tab or headless test).
    }
}

/**
 * Pure, JVM-testable breakpoint helper returning `true` when [LslScriptEditorDialog] should render
 * its two-column tablet/desktop layout (code editor + assistant bars on the left, compiler log and
 * lint diagnostics pane on the right).
 *
 * Delegates width, compact-height, and foldable pane clamping to [LocalAdaptiveSheetSpec] via
 * [adaptiveDialogTwoColumn] while preserving the local compact body height and host unified scroll
 * guards.
 */
internal fun shouldUseTwoColumnScriptEditorLayout(
    adaptiveDialogTwoColumn: Boolean,
    availableHeight: Dp,
    hostUnifiedScroll: Boolean = false,
): Boolean {
    if (!adaptiveDialogTwoColumn || hostUnifiedScroll) return false
    if (availableHeight != Dp.Unspecified && shouldUseCompactScriptEditorBodyScroll(availableHeight)) {
        return false
    }
    return true
}
