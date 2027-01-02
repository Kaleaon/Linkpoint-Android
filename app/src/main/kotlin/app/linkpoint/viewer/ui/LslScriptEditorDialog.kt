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
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.script.ScriptAssistantEngine
import app.linkpoint.core.script.ScriptCompletionItem
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptSignatureHint
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKey
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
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
import kotlinx.coroutines.CoroutineScope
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

private class LslScriptEditorRuntimeState(
    initialLoading: Boolean,
    initialSource: String,
    initialMissingRestoredDraft: Boolean,
) {
    var baselineSource by mutableStateOf<String?>(null)
    var missingRestoredDraft by mutableStateOf(initialMissingRestoredDraft)
    var source by mutableStateOf(initialSource)
    var editorValue by mutableStateOf(TextFieldValue(initialSource))
    var historyVersion by mutableIntStateOf(0)
    var textLayoutResult by mutableStateOf<TextLayoutResult?>(null)
    var loading by mutableStateOf(initialLoading)
    var saving by mutableStateOf(false)
    var loadError by mutableStateOf<String?>(null)
    var loadAttempt by mutableIntStateOf(0)
    var compileErrors by mutableStateOf<List<String>>(emptyList())
    var compilePreprocessorDiagnostics by mutableStateOf<List<LslPreprocessorDiagnostic>>(emptyList())
    var lintDiagnostics by mutableStateOf<List<ScriptLintDiagnostic>>(emptyList())
    var showLocalLintBanner by mutableStateOf(false)
    var pendingUploadConfirm by mutableStateOf(false)
    var statusText by mutableStateOf<String?>(null)
    var statusIsError by mutableStateOf(false)
    var showDiscardConfirm by mutableStateOf(false)
    var showLoadOverwriteConfirm by mutableStateOf(false)
    var showHistoryDialog by mutableStateOf(false)
    var historyRevisions by mutableStateOf<List<ScriptRevision>>(emptyList())
    var historyInitialRevisionId by mutableStateOf<String?>(null)
    var pendingRecoveredRevision by mutableStateOf<ScriptRevision?>(null)
    var checkedRecoveryForBaseline by mutableStateOf(false)
    var preprocResult by mutableStateOf<LslPreprocessorResult?>(null)
    var preprocRunning by mutableStateOf(false)

    fun updateStatus(text: String?, isError: Boolean) {
        statusText = text
        statusIsError = isError
    }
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
    val runtime = remember(itemId) {
        LslScriptEditorRuntimeState(
            initialLoading = !initialDraftResolution.hasLoadedSource && !isRestrictedTaskReadOnly,
            initialSource = initialDraftResolution.source,
            initialMissingRestoredDraft = hasLoadedSource && !initialDraftResolution.hasLoadedSource,
        )
    }
    val updateSource: (String) -> Unit = { nextSource ->
        runtime.source = nextSource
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

    val editHistory = remember(itemId) { ScriptEditHistory.forDeviceTier(deviceTier) }
    LslScriptEditorTrimAndTierEffects(
        host = host,
        itemId = itemId,
        editHistory = editHistory,
        deviceTier = deviceTier,
        scriptEditorTrimEvent = scriptEditorTrimEvent,
        onHistoryMutated = { runtime.historyVersion += 1 },
    )
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()

    var showSearchToolbar by rememberSaveable(itemId) { mutableStateOf(false) }
    var showReplaceRow by rememberSaveable(itemId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(itemId) { mutableStateOf("") }
    var replaceQuery by rememberSaveable(itemId) { mutableStateOf("") }
    var matchCase by rememberSaveable(itemId) { mutableStateOf(false) }
    var activeMatchIndex by rememberSaveable(itemId) { mutableIntStateOf(0) }
    var goToLineInput by rememberSaveable(itemId) { mutableStateOf("") }

    var pendingExportKind by rememberSaveable(itemId) { mutableStateOf(ScriptExportKind.SOURCE) }
    var pendingExportFileName by rememberSaveable(itemId) { mutableStateOf("") }

    val preprocConfig by host.lslPreprocessorConfig.collectAsStateWithLifecycle()
    val isLslTarget = scriptTarget.language == ScriptLanguage.LSL
    var activeTab by rememberSaveable(itemId) { mutableStateOf(LslEditorTab.SOURCE) }
    var showPreprocStrip by rememberSaveable(itemId) { mutableStateOf(false) }

    val dictationBindings = rememberLslScriptDictationBindings(
        host = host,
        itemId = itemId,
        readOnly = readOnly,
        scriptTarget = scriptTarget,
        editorValueProvider = { runtime.editorValue },
        onEditorValueChange = { runtime.editorValue = it },
        updateSource = updateSource,
        editHistory = editHistory,
        onHistoryMutated = { runtime.historyVersion += 1 },
        onClearPendingUploadConfirm = { runtime.pendingUploadConfirm = false },
        statusIsErrorProvider = { runtime.statusIsError },
        onStatusChange = runtime::updateStatus,
    )

    LaunchedEffect(runtime.source) {
        if (runtime.editorValue.text != runtime.source) {
            val clampedStart = runtime.editorValue.selection.start.coerceIn(0, runtime.source.length)
            val clampedEnd = runtime.editorValue.selection.end.coerceIn(clampedStart, runtime.source.length)
            runtime.editorValue = TextFieldValue(
                text = runtime.source,
                selection = TextRange(clampedStart, clampedEnd),
            )
        }
    }

    val lineCount = remember(runtime.source) { LslScriptEditorLogic.lineCount(runtime.source) }
    val searchMatches = remember(runtime.source, searchQuery, matchCase) {
        LslScriptEditorLogic.findMatches(runtime.source, searchQuery, matchCase)
    }
    val resolvedMatchIndex = if (searchMatches.isEmpty()) -1 else activeMatchIndex.coerceIn(0, searchMatches.lastIndex)
    val canShowEditorTools = hasLoadedSource && !isRestrictedTaskReadOnly && runtime.loadError == null && !runtime.loading

    val (autocompleteSuggestions, activeSignatureHint) = rememberLslScriptAssistantHints(
        editorValue = runtime.editorValue,
        language = scriptTarget.language,
        canShowEditorTools = canShowEditorTools,
        readOnly = readOnly,
    )

    val applyEditorEdit: (TextFieldValue, Boolean) -> Unit = { next, coalesce ->
        applyLslEditorEdit(readOnly, next, coalesce, runtime, dictationBindings, editHistory, updateSource)
    }
    val performUndo: () -> Unit = {
        performLslHistoryStep(readOnly, true, runtime, dictationBindings, editHistory, updateSource)
    }
    val performRedo: () -> Unit = {
        performLslHistoryStep(readOnly, false, runtime, dictationBindings, editHistory, updateSource)
    }
    val scrollToOffset: (Int, Int) -> Unit = { startOffset, endOffset ->
        scrollLslEditorToOffset(
            scope = scope,
            source = runtime.source,
            lineCount = lineCount,
            editorValue = runtime.editorValue,
            textLayoutResult = runtime.textLayoutResult,
            vScroll = vScroll,
            hScroll = hScroll,
            startOffset = startOffset,
            endOffset = endOffset,
            onEditorValueChange = { runtime.editorValue = it },
        )
    }
    val jumpToMatch: (Int) -> Unit = { targetIndex ->
        if (targetIndex in searchMatches.indices) {
            activeMatchIndex = targetIndex
            val range = searchMatches[targetIndex]
            scrollToOffset(range.first, range.last + 1)
        }
    }
    val performGoToLine: () -> Unit = {
        goToLineInput.trim().toIntOrNull()?.let { requestedLine ->
            val offset = LslScriptEditorLogic.lineColToOffset(runtime.source, line = requestedLine, col = 1)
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
    val effectiveHasLoadedSource = hasLoadedSource && !runtime.missingRestoredDraft
    val isDirty = !readOnly && (
        LslScriptEditorLogic.isDirty(
            hasLoadedSource = effectiveHasLoadedSource,
            loadError = runtime.loadError,
            source = runtime.source,
            baselineFingerprint = baselineFingerprint,
        ) || experienceController.state.isDirty
        )

    LslScriptRevisionEffects(
        host = host,
        canUseRevisions = canUseRevisions,
        isDirty = isDirty,
        runtime = runtime,
        scriptTargetName = scriptTarget.name,
        revisionAccountKey = revisionAccountKey,
        revisionKey = revisionKey,
    )

    val openHistoryDialog: (String?) -> Unit = { initialRevisionId ->
        if (canUseRevisions) {
            runtime.historyInitialRevisionId = initialRevisionId
            val _ = scope.launch {
                runtime.historyRevisions = withContext(Dispatchers.IO) {
                    host.scriptRevisionStore.listRevisions(revisionAccountKey, revisionKey)
                }
                runtime.showHistoryDialog = true
            }
        }
    }
    val performRevisionRollback: (ScriptRevision) -> Unit = { revision ->
        performLslRevisionRollback(effectiveReadOnly, revision, runtime, dictationBindings, applyEditorEdit, context)
    }
    val canSave = LslScriptEditorLogic.canSave(
        saving = runtime.saving,
        loading = runtime.loading,
        loadError = runtime.loadError,
        hasLoadedSource = effectiveHasLoadedSource,
        readOnly = effectiveReadOnly,
    ) && !experienceController.state.blocksSave
    val dismissAction = LslScriptEditorLogic.dismissAction(saving = runtime.saving, isDirty = isDirty)
    val requestDismiss = {
        when (dismissAction) {
            LslEditorDismissAction.BLOCK -> Unit

            LslEditorDismissAction.CONFIRM_DISCARD -> runtime.showDiscardConfirm = true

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
        loadAttempt = runtime.loadAttempt,
        source = runtime.source,
        scriptTarget = scriptTarget,
        supportsSlua = supportsSlua,
        runState = runState,
        isLslTarget = isLslTarget,
        activeTab = activeTab,
        preprocConfig = preprocConfig,
        canShowEditorTools = canShowEditorTools,
        hasLoadedSourceProvider = { hasLoadedSource },
        missingRestoredDraftProvider = { runtime.missingRestoredDraft },
        editHistory = editHistory,
        updateSource = updateSource,
        onResetPreprocForNonLsl = {
            activeTab = LslEditorTab.SOURCE
            runtime.preprocResult = null
            runtime.preprocRunning = false
        },
        onPreprocResultChange = { runtime.preprocResult = it },
        onPreprocRunningChange = { runtime.preprocRunning = it },
        onLintDiagnosticsChange = { runtime.lintDiagnostics = it },
        onClearPendingUploadConfirm = { runtime.pendingUploadConfirm = false },
        onRunningChange = { running = it },
        onScriptTargetChange = { scriptTarget = it },
        onBaselineFingerprintChange = { baselineFingerprint = it },
        onBaselineSourceChange = { runtime.baselineSource = it },
        onEditorValueChange = { runtime.editorValue = it },
        onHistoryMutated = { runtime.historyVersion += 1 },
        onHasLoadedSourceChange = { hasLoadedSource = it },
        onClearSavedDraftToken = { savedDraftToken = null },
        onClearMissingRestoredDraft = { runtime.missingRestoredDraft = false },
        onLoadErrorChange = { runtime.loadError = it },
        onLoadingChange = { runtime.loading = it },
        onStatusChange = runtime::updateStatus,
    )

    val lslTransformation = rememberLslSyntaxTransformation(
        language = scriptTarget.language,
        cs = cs,
        lp = lp,
        showSearchToolbar = showSearchToolbar,
        searchMatches = searchMatches,
        resolvedMatchIndex = resolvedMatchIndex,
        lintDiagnostics = runtime.lintDiagnostics,
        sourceLength = runtime.source.length,
    )

    val (vmLabel, activeLanguageLabel, scriptStatusLabel) = rememberLslScriptEditorLabels(
        scriptTarget = scriptTarget,
        isTaskScript = isTaskScript,
        running = running,
    )
    val selectScriptTarget: (ScriptTarget) -> Unit = { nextTarget ->
        selectLslScriptTarget(
            nextTarget = nextTarget,
            currentTarget = scriptTarget,
            supportsSlua = supportsSlua,
            isDirty = isDirty,
            runtime = runtime,
            editHistory = editHistory,
            onScriptTargetChange = { scriptTarget = it },
            updateSource = updateSource,
            onBaselineFingerprintChange = { baselineFingerprint = it },
        )
    }

    val fileTransferActions = rememberLslScriptFileTransferActions(
        host = host,
        scope = scope,
        assetId = assetId,
        scriptName = scriptName,
        scriptTarget = scriptTarget,
        sourceProvider = { runtime.source },
        isDirty = isDirty,
        canShowEditorTools = canShowEditorTools,
        readOnly = readOnly,
        canCopy = canCopy,
        activeTab = activeTab,
        isLslTarget = isLslTarget,
        preprocConfig = preprocConfig,
        preprocResult = runtime.preprocResult,
        onPreprocResultChange = { runtime.preprocResult = it },
        preprocRunning = runtime.preprocRunning,
        pendingExportKindProvider = { pendingExportKind },
        onPendingExportKindChange = { pendingExportKind = it },
        pendingExportFileNameProvider = { pendingExportFileName },
        onPendingExportFileNameChange = { pendingExportFileName = it },
        cancelActiveDictation = dictationBindings.cancelActiveDictation,
        applyEditorEdit = applyEditorEdit,
        onClearCompileErrors = {
            runtime.compileErrors = emptyList()
            runtime.compilePreprocessorDiagnostics = emptyList()
        },
        onShowLoadOverwriteConfirm = { runtime.showLoadOverwriteConfirm = true },
        onStatusChange = runtime::updateStatus,
    )

    val performSimulatorSave: () -> Unit = {
        dictationBindings.cancelActiveDictation()
        launchLslSimulatorSave(
            scope = scope,
            context = context,
            host = host,
            objectId = objectId,
            itemId = itemId,
            scriptName = scriptName,
            scriptTarget = scriptTarget,
            running = running,
            isTaskScript = isTaskScript,
            isLslTarget = isLslTarget,
            preprocConfig = preprocConfig,
            experienceController = experienceController,
            disconnectedMsg = disconnectedMsg,
            canUseRevisions = canUseRevisions,
            revisionAccountKey = revisionAccountKey,
            revisionKey = revisionKey,
            runtime = runtime,
            onBaselineFingerprintChange = { baselineFingerprint = it },
        )
    }

    LslScriptEditorSheetHost(
        host = host,
        context = context,
        scope = scope,
        objectId = objectId,
        itemId = itemId,
        scriptName = scriptName,
        scriptStatusLabel = scriptStatusLabel,
        isTaskScript = isTaskScript,
        running = running,
        onRunningChange = { running = it },
        readOnly = readOnly,
        effectiveReadOnly = effectiveReadOnly,
        isDirty = isDirty,
        isConnected = isConnected,
        canControlScript = canControlScript,
        rlvaAllowsEdit = rlvaAllowsEdit,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        disconnectedMsg = disconnectedMsg,
        scriptTarget = scriptTarget,
        vmLabel = vmLabel,
        activeLanguageLabel = activeLanguageLabel,
        supportsSlua = supportsSlua,
        onSelectTarget = selectScriptTarget,
        experienceController = experienceController,
        dismissAction = dismissAction,
        requestDismiss = requestDismiss,
        isRestrictedTaskReadOnly = isRestrictedTaskReadOnly,
        isLslTarget = isLslTarget,
        activeTab = activeTab,
        onSelectTab = { activeTab = it },
        preprocConfig = preprocConfig,
        showPreprocStrip = showPreprocStrip,
        onTogglePreprocStrip = { showPreprocStrip = !showPreprocStrip },
        lslTransformation = lslTransformation,
        lineCount = lineCount,
        vScroll = vScroll,
        hScroll = hScroll,
        applyEditorEdit = applyEditorEdit,
        canShowEditorTools = canShowEditorTools,
        activeSignatureHint = activeSignatureHint,
        autocompleteSuggestions = autocompleteSuggestions,
        dictationBindings = dictationBindings,
        editHistory = editHistory,
        performUndo = performUndo,
        performRedo = performRedo,
        fileTransferActions = fileTransferActions,
        showSearchToolbar = showSearchToolbar,
        onOpenSearchToolbar = { showSearchToolbar = true },
        onClearSearch = {
            showSearchToolbar = false
            showReplaceRow = false
            searchQuery = ""
            activeMatchIndex = 0
        },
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
        canUseRevisions = canUseRevisions,
        onOpenHistory = openHistoryDialog,
        onRestoreRecoveredDraft = performRevisionRollback,
        canSave = canSave,
        onPerformSimulatorSave = performSimulatorSave,
        onConfirmDiscard = {
            runtime.showDiscardConfirm = false
            host.scriptEditorDrafts.remove(itemId)
            onDismiss()
        },
        runtime = runtime,
    )
}

@Composable
private fun LslScriptEditorTrimAndTierEffects(
    host: ViewerHost,
    itemId: UUID,
    editHistory: ScriptEditHistory,
    deviceTier: DeviceTier,
    scriptEditorTrimEvent: ViewerHost.MemoryTrimEvent,
    onHistoryMutated: () -> Unit,
) {
    LaunchedEffect(editHistory, deviceTier) {
        if (editHistory.applyDeviceTier(deviceTier) > 0) {
            onHistoryMutated()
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
                onHistoryMutated()
            }
        }
    }
}

@Composable
private fun rememberLslScriptEditorLabels(
    scriptTarget: ScriptTarget,
    isTaskScript: Boolean,
    running: Boolean,
): Triple<String, String, String> {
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
    val scriptStatusLabel = if (isTaskScript) {
        if (running) {
            stringResource(R.string.world_lsl_script_editor_status_running, vmLabel)
        } else {
            stringResource(R.string.world_lsl_script_editor_status_stopped, vmLabel)
        }
    } else {
        stringResource(R.string.world_lsl_script_editor_status_inventory, vmLabel)
    }
    return Triple(vmLabel, activeLanguageLabel, scriptStatusLabel)
}

@Composable
private fun rememberLslScriptAssistantHints(
    editorValue: TextFieldValue,
    language: ScriptLanguage,
    canShowEditorTools: Boolean,
    readOnly: Boolean,
): Pair<List<ScriptCompletionItem>, ScriptSignatureHint?> {
    val activeCursorOffset = editorValue.selection.end.coerceIn(0, editorValue.text.length)
    val autocompleteSuggestions = remember(
        editorValue.text,
        activeCursorOffset,
        language,
        canShowEditorTools,
        readOnly,
    ) {
        if (!canShowEditorTools || readOnly) {
            emptyList()
        } else {
            ScriptAssistantEngine.suggestCompletions(
                source = editorValue.text,
                cursorOffset = activeCursorOffset,
                language = language,
            )
        }
    }
    val activeSignatureHint = remember(
        editorValue.text,
        activeCursorOffset,
        language,
        canShowEditorTools,
        readOnly,
    ) {
        if (!canShowEditorTools || readOnly) {
            null
        } else {
            ScriptAssistantEngine.activeSignatureHint(
                source = editorValue.text,
                cursorOffset = activeCursorOffset,
                language = language,
            )
        }
    }
    return autocompleteSuggestions to activeSignatureHint
}

private fun applyLslEditorEdit(
    readOnly: Boolean,
    next: TextFieldValue,
    coalesce: Boolean,
    runtime: LslScriptEditorRuntimeState,
    dictationBindings: LslScriptDictationBindings,
    editHistory: ScriptEditHistory,
    updateSource: (String) -> Unit,
) {
    if (readOnly) return
    val currentEditorValue = runtime.editorValue
    val textChangedFromCurrent = next.text != currentEditorValue.text
    val hadDictation = dictationBindings.hasActiveDictation()
    if (hadDictation) {
        dictationBindings.cancelActiveDictation()
    }
    if (!textChangedFromCurrent && hadDictation) {
        val clampedStart = next.selection.start.coerceIn(0, currentEditorValue.text.length)
        val clampedEnd = next.selection.end.coerceIn(clampedStart, currentEditorValue.text.length)
        runtime.editorValue = currentEditorValue.copy(selection = TextRange(clampedStart, clampedEnd))
    } else {
        if (next.text != currentEditorValue.text) {
            editHistory.record(currentEditorValue, next, coalesce = coalesce)
            runtime.historyVersion += 1
            runtime.pendingUploadConfirm = false
        }
        runtime.editorValue = next
        if (next.text != runtime.source) {
            updateSource(next.text)
        }
    }
}

private fun performLslHistoryStep(
    readOnly: Boolean,
    isUndo: Boolean,
    runtime: LslScriptEditorRuntimeState,
    dictationBindings: LslScriptDictationBindings,
    editHistory: ScriptEditHistory,
    updateSource: (String) -> Unit,
) {
    if (readOnly) return
    dictationBindings.cancelActiveDictation()
    val restored = if (isUndo) {
        editHistory.undo(runtime.editorValue)
    } else {
        editHistory.redo(runtime.editorValue)
    }
    if (restored != null) {
        runtime.editorValue = restored
        updateSource(restored.text)
        runtime.historyVersion += 1
    }
}

private fun performLslRevisionRollback(
    effectiveReadOnly: Boolean,
    revision: ScriptRevision,
    runtime: LslScriptEditorRuntimeState,
    dictationBindings: LslScriptDictationBindings,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    context: android.content.Context,
) {
    if (effectiveReadOnly) return
    dictationBindings.cancelActiveDictation()
    applyEditorEdit(TextFieldValue(text = revision.source, selection = TextRange(0)), false)
    runtime.compileErrors = emptyList()
    runtime.compilePreprocessorDiagnostics = emptyList()
    runtime.pendingRecoveredRevision = null
    runtime.showHistoryDialog = false
    runtime.updateStatus(
        context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_history_rolled_back),
        false,
    )
}

private fun selectLslScriptTarget(
    nextTarget: ScriptTarget,
    currentTarget: ScriptTarget,
    supportsSlua: Boolean,
    isDirty: Boolean,
    runtime: LslScriptEditorRuntimeState,
    editHistory: ScriptEditHistory,
    onScriptTargetChange: (ScriptTarget) -> Unit,
    updateSource: (String) -> Unit,
    onBaselineFingerprintChange: (String) -> Unit,
) {
    if (nextTarget != ScriptTarget.SLUA || supportsSlua) {
        val previousLanguage = currentTarget.language
        onScriptTargetChange(nextTarget)
        if (previousLanguage != nextTarget.language &&
            !isDirty &&
            LslScriptEditorLogic.isStarterTemplate(runtime.source)
        ) {
            val starter = LslScriptEditorLogic.defaultSourceFor(nextTarget)
            updateSource(starter)
            onBaselineFingerprintChange(LslScriptEditorLogic.sourceFingerprint(starter))
            runtime.baselineSource = starter
            runtime.editorValue = TextFieldValue(starter)
            editHistory.clear()
            runtime.historyVersion += 1
        }
    }
}

private fun scrollLslEditorToOffset(
    scope: CoroutineScope,
    source: String,
    lineCount: Int,
    editorValue: TextFieldValue,
    textLayoutResult: TextLayoutResult?,
    vScroll: androidx.compose.foundation.ScrollState,
    hScroll: androidx.compose.foundation.ScrollState,
    startOffset: Int,
    endOffset: Int,
    onEditorValueChange: (TextFieldValue) -> Unit,
) {
    val safeStart = startOffset.coerceIn(0, source.length)
    val safeEnd = endOffset.coerceIn(safeStart, source.length)
    onEditorValueChange(editorValue.copy(text = source, selection = TextRange(safeStart, safeEnd)))
    val _ = scope.launch {
        if (textLayoutResult != null) {
            val layoutOffset = safeStart.coerceIn(0, textLayoutResult.layoutInput.text.length)
            val targetLine = textLayoutResult.getLineForOffset(layoutOffset)
            val lineTop = textLayoutResult.getLineTop(targetLine)
            val cursorRect = textLayoutResult.getCursorRect(layoutOffset)
            vScroll.animateScrollTo((lineTop - 48f).roundToInt().coerceIn(0, vScroll.maxValue))
            hScroll.animateScrollTo((cursorRect.left - 32f).roundToInt().coerceIn(0, hScroll.maxValue))
        } else if (vScroll.maxValue > 0 && lineCount > 1) {
            val targetLineIndex = LslScriptEditorLogic.lineIndexForOffset(source, safeStart)
            val fraction = targetLineIndex.toFloat() / (lineCount - 1).toFloat()
            vScroll.animateScrollTo((fraction * vScroll.maxValue).roundToInt().coerceIn(0, vScroll.maxValue))
        }
    }
}

@Composable
private fun LslScriptRevisionEffects(
    host: ViewerHost,
    canUseRevisions: Boolean,
    isDirty: Boolean,
    runtime: LslScriptEditorRuntimeState,
    scriptTargetName: String,
    revisionAccountKey: String,
    revisionKey: ScriptRevisionKey,
) {
    val baselineSource = runtime.baselineSource
    val checkedRecoveryForBaseline = runtime.checkedRecoveryForBaseline
    val source = runtime.source
    // Detect a persisted local draft that differs from the fetched live baseline so the resident
    // can restore or compare it after a process kill or disconnect without silently overwriting live source.
    LaunchedEffect(canUseRevisions, baselineSource, checkedRecoveryForBaseline, revisionAccountKey, revisionKey) {
        if (!canUseRevisions || baselineSource == null || checkedRecoveryForBaseline) return@LaunchedEffect
        val latest = withContext(Dispatchers.IO) {
            host.scriptRevisionStore.latestRevision(revisionAccountKey, revisionKey)
        }
        runtime.checkedRecoveryForBaseline = true
        if (latest != null && latest.source != baselineSource && latest.source != source) {
            runtime.pendingRecoveredRevision = latest
        }
    }

    // Debounced local draft autosave to disk (survives process kills, disconnects, and memory trims).
    LaunchedEffect(canUseRevisions, isDirty, source, scriptTargetName, revisionAccountKey, revisionKey) {
        if (!canUseRevisions || !isDirty) return@LaunchedEffect
        delay(SCRIPT_REVISION_AUTOSAVE_DEBOUNCE_MS)
        val snapshotSource = source
        val snapshotTarget = scriptTargetName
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
    val latestTargetForDispose by rememberUpdatedState(scriptTargetName)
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
}

@Composable
private fun rememberLslSyntaxTransformation(
    language: ScriptLanguage,
    cs: androidx.compose.material3.ColorScheme,
    lp: LinkpointColors,
    showSearchToolbar: Boolean,
    searchMatches: List<IntRange>,
    resolvedMatchIndex: Int,
    lintDiagnostics: List<ScriptLintDiagnostic>,
    sourceLength: Int,
): LslSyntaxTransformation {
    val activeHighlightRanges = if (showSearchToolbar) searchMatches else emptyList()
    val warningUnderlineRanges = remember(lintDiagnostics, sourceLength) {
        lintDiagnostics.mapNotNull { diag ->
            if (diag.severity != ScriptLintSeverity.WARNING) return@mapNotNull null
            val start = diag.startOffset ?: return@mapNotNull null
            val end = diag.endOffset ?: return@mapNotNull null
            if (start in 0 until end && end <= sourceLength) start until end else null
        }
    }
    val syntaxCache = remember { LslSyntaxSpanCache() }
    return remember(
        language,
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
            language = language,
            matchRanges = activeHighlightRanges,
            activeMatchIndex = resolvedMatchIndex,
            warningUnderlineRanges = warningUnderlineRanges,
            syntaxCache = syntaxCache,
        )
    }
}

private fun launchLslSimulatorSave(
    scope: CoroutineScope,
    context: android.content.Context,
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    scriptName: String,
    scriptTarget: ScriptTarget,
    running: Boolean,
    isTaskScript: Boolean,
    isLslTarget: Boolean,
    preprocConfig: LslPreprocessorConfig,
    experienceController: TaskScriptExperienceController,
    disconnectedMsg: String,
    canUseRevisions: Boolean,
    revisionAccountKey: String,
    revisionKey: ScriptRevisionKey,
    runtime: LslScriptEditorRuntimeState,
    onBaselineFingerprintChange: (String) -> Unit,
) {
    val sourceToSave = runtime.source
    runtime.pendingUploadConfirm = false
    runtime.showLocalLintBanner = false
    runtime.saving = true
    runtime.compileErrors = emptyList()
    runtime.compilePreprocessorDiagnostics = emptyList()
    runtime.statusText = context.getString(R.string.world_lsl_script_editor_status_compiling)
    runtime.statusIsError = false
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
                runtime.compileErrors = errors
                runtime.compilePreprocessorDiagnostics = preprocDiagnostics
            },
            onBaselineFingerprintChange = onBaselineFingerprintChange,
            onBaselineSourceChange = { runtime.baselineSource = it },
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
            onStatusChange = runtime::updateStatus,
            onSavingFinished = { runtime.saving = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LslScriptEditorSheetHost(
    host: ViewerHost,
    context: android.content.Context,
    scope: CoroutineScope,
    objectId: UUID?,
    itemId: UUID,
    scriptName: String,
    scriptStatusLabel: String,
    isTaskScript: Boolean,
    running: Boolean,
    onRunningChange: (Boolean) -> Unit,
    readOnly: Boolean,
    effectiveReadOnly: Boolean,
    isDirty: Boolean,
    isConnected: Boolean,
    canControlScript: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsViewScript: Boolean,
    disconnectedMsg: String,
    scriptTarget: ScriptTarget,
    vmLabel: String,
    activeLanguageLabel: String,
    supportsSlua: Boolean,
    onSelectTarget: (ScriptTarget) -> Unit,
    experienceController: TaskScriptExperienceController,
    dismissAction: LslEditorDismissAction,
    requestDismiss: () -> Unit,
    isRestrictedTaskReadOnly: Boolean,
    isLslTarget: Boolean,
    activeTab: LslEditorTab,
    onSelectTab: (LslEditorTab) -> Unit,
    preprocConfig: LslPreprocessorConfig,
    showPreprocStrip: Boolean,
    onTogglePreprocStrip: () -> Unit,
    lslTransformation: LslSyntaxTransformation,
    lineCount: Int,
    vScroll: androidx.compose.foundation.ScrollState,
    hScroll: androidx.compose.foundation.ScrollState,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    canShowEditorTools: Boolean,
    activeSignatureHint: ScriptSignatureHint?,
    autocompleteSuggestions: List<ScriptCompletionItem>,
    dictationBindings: LslScriptDictationBindings,
    editHistory: ScriptEditHistory,
    performUndo: () -> Unit,
    performRedo: () -> Unit,
    fileTransferActions: LslScriptFileTransferActions,
    showSearchToolbar: Boolean,
    onOpenSearchToolbar: () -> Unit,
    onClearSearch: () -> Unit,
    showReplaceRow: Boolean,
    onToggleReplaceRow: () -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    searchMatches: List<IntRange>,
    resolvedMatchIndex: Int,
    onActiveMatchIndexChange: (Int) -> Unit,
    scrollToOffset: (Int, Int) -> Unit,
    jumpToMatch: (Int) -> Unit,
    goToLineInput: String,
    onGoToLineInputChange: (String) -> Unit,
    performGoToLine: () -> Unit,
    canUseRevisions: Boolean,
    onOpenHistory: (String?) -> Unit,
    onRestoreRecoveredDraft: (ScriptRevision) -> Unit,
    canSave: Boolean,
    onPerformSimulatorSave: () -> Unit,
    onConfirmDiscard: () -> Unit,
    runtime: LslScriptEditorRuntimeState,
) {
    val cs = MaterialTheme.colorScheme
    var searchFocusRequestToken by remember(itemId) { mutableIntStateOf(0) }
    val editorFocusRequester = remember(itemId) { FocusRequester() }
    val openSearch: () -> Unit = {
        if (canShowEditorTools) {
            onOpenSearchToolbar()
            searchFocusRequestToken += 1
        }
    }
    val closeSearch: () -> Unit = {
        onClearSearch()
        editorFocusRequester.tryRequestFocus()
    }
    ThemedBottomSheet(
        title = scriptName,
        subtitle = scriptStatusLabel,
        onDismissRequest = requestDismiss,
        onClose = requestDismiss,
        canDismiss = dismissAction == LslEditorDismissAction.DISMISS,
        onDismissBlocked = {
            if (dismissAction == LslEditorDismissAction.CONFIRM_DISCARD) {
                runtime.showDiscardConfirm = true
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
                onRunningChange = onRunningChange,
                isConnected = isConnected,
                canControlScript = canControlScript,
                disconnectedMsg = disconnectedMsg,
                scriptTarget = scriptTarget,
                vmLabel = vmLabel,
                supportsSlua = supportsSlua,
                onSelectTarget = onSelectTarget,
                experienceController = experienceController,
                onStatusChange = runtime::updateStatus,
            )
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
            val hostUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            val useTwoColumnLayout = shouldUseTwoColumnScriptEditorLayout(
                adaptiveDialogTwoColumn = adaptiveSheetSpec.twoColumn,
                availableHeight = maxHeight,
                hostUnifiedScroll = hostUnifiedScroll,
            )
            val hasExpandedSingleColumnChrome = (showSearchToolbar && showReplaceRow) ||
                runtime.showLocalLintBanner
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
                    loading = runtime.loading,
                    loadError = runtime.loadError,
                    onRetryLoad = {
                        runtime.loadError = null
                        runtime.statusText = null
                        runtime.statusIsError = false
                        runtime.loading = true
                        runtime.loadAttempt += 1
                    },
                    hostUnifiedScroll = hostUnifiedScroll,
                    useCompactBodyScroll = useCompactBodyScroll,
                    isLslTarget = isLslTarget,
                    activeTab = activeTab,
                    preprocConfig = preprocConfig,
                    preprocResult = runtime.preprocResult,
                    preprocRunning = runtime.preprocRunning,
                    lslTransformation = lslTransformation,
                    lineCount = lineCount,
                    vScroll = vScroll,
                    hScroll = hScroll,
                    editorValue = runtime.editorValue,
                    source = runtime.source,
                    readOnly = readOnly,
                    textLayoutResult = runtime.textLayoutResult,
                    onTextLayout = { runtime.textLayoutResult = it },
                    onEditorValueChange = { next ->
                        if (!readOnly) {
                            applyEditorEdit(next, true)
                        } else {
                            runtime.editorValue = next.copy(text = runtime.source)
                        }
                    },
                    editorPaneFocusController = editorPaneFocusController,
                    editorFocusRequester = editorFocusRequester,
                )
            }

            val assistantBarsSlot: @Composable () -> Unit = {
                if (canShowEditorTools && !readOnly && activeTab == LslEditorTab.SOURCE) {
                    LslScriptEditorAssistantBars(
                        activeSignatureHint = activeSignatureHint,
                        autocompleteSuggestions = autocompleteSuggestions,
                        editorValue = runtime.editorValue,
                        cancelActiveDictation = dictationBindings.cancelActiveDictation,
                        applyEditorEdit = applyEditorEdit,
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
                    onSelectTab = onSelectTab,
                    isLslTarget = isLslTarget,
                    editHistory = editHistory,
                    historyVersion = runtime.historyVersion,
                    lintDiagnostics = runtime.lintDiagnostics,
                    showLocalLintBanner = runtime.showLocalLintBanner,
                    onShowLocalLintBannerChange = { runtime.showLocalLintBanner = it },
                    dictationBindings = dictationBindings,
                    performUndo = performUndo,
                    performRedo = performRedo,
                    editorValue = runtime.editorValue,
                    applyEditorEdit = applyEditorEdit,
                    preprocConfig = preprocConfig,
                    preprocResult = runtime.preprocResult,
                    showPreprocStrip = showPreprocStrip,
                    onTogglePreprocStrip = onTogglePreprocStrip,
                    fileTransferActions = fileTransferActions,
                    experienceController = experienceController,
                    source = runtime.source,
                    showSearchToolbar = showSearchToolbar,
                    onOpenSearch = openSearch,
                    onCloseSearch = closeSearch,
                    searchFocusRequestToken = searchFocusRequestToken,
                    showReplaceRow = showReplaceRow,
                    onToggleReplaceRow = onToggleReplaceRow,
                    searchQuery = searchQuery,
                    onSearchQueryChange = onSearchQueryChange,
                    replaceQuery = replaceQuery,
                    onReplaceQueryChange = onReplaceQueryChange,
                    matchCase = matchCase,
                    onToggleMatchCase = onToggleMatchCase,
                    searchMatches = searchMatches,
                    resolvedMatchIndex = resolvedMatchIndex,
                    onActiveMatchIndexChange = onActiveMatchIndexChange,
                    scrollToOffset = scrollToOffset,
                    jumpToMatch = jumpToMatch,
                    goToLineInput = goToLineInput,
                    onGoToLineInputChange = onGoToLineInputChange,
                    performGoToLine = performGoToLine,
                    showHistoryControl = canUseRevisions,
                    onOpenHistory = { onOpenHistory(null) },
                    recoveredDraftTimestampMs = if (canUseRevisions) runtime.pendingRecoveredRevision?.timestampMs else null,
                    onRestoreRecoveredDraft = {
                        runtime.pendingRecoveredRevision?.let(onRestoreRecoveredDraft)
                    },
                    onCompareRecoveredDraft = {
                        val recovered = runtime.pendingRecoveredRevision
                        if (recovered != null) {
                            onOpenHistory(recovered.id)
                        }
                    },
                    onDismissRecoveredDraft = { runtime.pendingRecoveredRevision = null },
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
                        LslScriptEditorStatusBanner(
                            context = context,
                            compilePreprocessorDiagnostics = runtime.compilePreprocessorDiagnostics,
                            compileErrors = runtime.compileErrors,
                            isLslTarget = isLslTarget,
                            preprocConfig = preprocConfig,
                            activeTab = activeTab,
                            preprocResult = runtime.preprocResult,
                            showLocalLintBanner = runtime.showLocalLintBanner,
                            lintDiagnostics = runtime.lintDiagnostics,
                            statusText = runtime.statusText,
                            statusIsError = runtime.statusIsError,
                            rlvaAllowsViewScript = rlvaAllowsViewScript,
                            pendingUploadConfirm = runtime.pendingUploadConfirm,
                            readOnly = readOnly,
                            isConnected = isConnected,
                            canSave = canSave,
                            source = runtime.source,
                            editorValue = runtime.editorValue,
                            onPerformSimulatorSave = onPerformSimulatorSave,
                            onSelectSourceTab = { onSelectTab(LslEditorTab.SOURCE) },
                            scrollToOffset = scrollToOffset,
                            cancelActiveDictation = dictationBindings.cancelActiveDictation,
                            applyEditorEdit = applyEditorEdit,
                            sidePane = true,
                            modifier = Modifier
                                .weight(0.35f)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    codeEditorSlot(
                        if (useCompactBodyScroll) Modifier.heightIn(min = 120.dp) else Modifier.weight(1f),
                    )
                    assistantBarsSlot()
                    LslScriptEditorStatusBanner(
                        context = context,
                        compilePreprocessorDiagnostics = runtime.compilePreprocessorDiagnostics,
                        compileErrors = runtime.compileErrors,
                        isLslTarget = isLslTarget,
                        preprocConfig = preprocConfig,
                        activeTab = activeTab,
                        preprocResult = runtime.preprocResult,
                        showLocalLintBanner = runtime.showLocalLintBanner,
                        lintDiagnostics = runtime.lintDiagnostics,
                        statusText = runtime.statusText,
                        statusIsError = runtime.statusIsError,
                        rlvaAllowsViewScript = rlvaAllowsViewScript,
                        pendingUploadConfirm = runtime.pendingUploadConfirm,
                        readOnly = readOnly,
                        isConnected = isConnected,
                        canSave = canSave,
                        source = runtime.source,
                        editorValue = runtime.editorValue,
                        onPerformSimulatorSave = onPerformSimulatorSave,
                        onSelectSourceTab = { onSelectTab(LslEditorTab.SOURCE) },
                        scrollToOffset = scrollToOffset,
                        cancelActiveDictation = dictationBindings.cancelActiveDictation,
                        applyEditorEdit = applyEditorEdit,
                        sidePane = false,
                    )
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
                    saving = runtime.saving,
                    source = runtime.source,
                    scriptTarget = scriptTarget,
                    disconnectedMsg = disconnectedMsg,
                    requestDismiss = requestDismiss,
                    cancelActiveDictation = dictationBindings.cancelActiveDictation,
                    onLintDiagnosticsBeforeSave = { runtime.lintDiagnostics = it },
                    onBlockSaveForLintErrors = {
                        runtime.compileErrors = emptyList()
                        runtime.compilePreprocessorDiagnostics = emptyList()
                        runtime.statusText = null
                        runtime.statusIsError = false
                        runtime.showLocalLintBanner = true
                        runtime.pendingUploadConfirm = true
                    },
                    onPerformSimulatorSave = onPerformSimulatorSave,
                    onStatusChange = runtime::updateStatus,
                )
            }
        }
    }

    LslScriptEditorConfirmDialogs(
        scriptName = scriptName,
        showDiscardConfirm = runtime.showDiscardConfirm,
        onConfirmDiscard = onConfirmDiscard,
        onDismissDiscard = { runtime.showDiscardConfirm = false },
        showLoadOverwriteConfirm = runtime.showLoadOverwriteConfirm,
        onConfirmLoadOverwrite = {
            runtime.showLoadOverwriteConfirm = false
            fileTransferActions.launchOpenScriptFile()
        },
        onDismissLoadOverwrite = { runtime.showLoadOverwriteConfirm = false },
    )

    LslExperienceProfileSheet(
        host = host,
        experienceId = experienceController.profileExperienceId,
        state = experienceController.state,
        onDismiss = experienceController.onDismissProfile,
    )

    if (runtime.showHistoryDialog && canUseRevisions) {
        LslScriptRevisionHistoryDialog(
            scriptName = scriptName,
            revisions = runtime.historyRevisions,
            currentSource = runtime.source,
            baselineSource = runtime.baselineSource,
            readOnly = effectiveReadOnly,
            initialSelectedRevisionId = runtime.historyInitialRevisionId,
            onRollback = onRestoreRecoveredDraft,
            onDismiss = { runtime.showHistoryDialog = false },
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
