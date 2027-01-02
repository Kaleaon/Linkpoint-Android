package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.script.ScriptAssistantEngine
import app.linkpoint.core.script.ScriptCompletionItem
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptSignatureHint
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKey
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val SCRIPT_REVISION_AUTOSAVE_DEBOUNCE_MS = 1_500L

internal class LslScriptEditorUiState(
    val context: Context,
    val scope: CoroutineScope,
    val isTaskScript: Boolean,
    val isRestrictedTaskReadOnly: Boolean,
    val isConnected: Boolean,
    val disconnectedMsg: String,
    val rlvaAllowsEdit: Boolean,
    val rlvaAllowsViewScript: Boolean,
    val effectiveReadOnly: Boolean,
    val canControlScript: Boolean,
    val supportsSlua: Boolean,
    val running: Boolean,
    val onRunningChange: (Boolean) -> Unit,
    val scriptTarget: ScriptTarget,
    val onSelectScriptTarget: (ScriptTarget) -> Unit,
    val source: String,
    val baselineSource: String?,
    val editorValue: TextFieldValue,
    val onEditorValueChange: (TextFieldValue) -> Unit,
    val editHistory: ScriptEditHistory,
    val historyVersion: Int,
    val vScroll: ScrollState,
    val hScroll: ScrollState,
    val textLayoutResult: TextLayoutResult?,
    val onTextLayoutResultChange: (TextLayoutResult?) -> Unit,
    val showSearchToolbar: Boolean,
    val onOpenSearchToolbar: () -> Unit,
    val onClearSearch: () -> Unit,
    val showReplaceRow: Boolean,
    val onToggleReplaceRow: () -> Unit,
    val searchQuery: String,
    val onSearchQueryChange: (String) -> Unit,
    val replaceQuery: String,
    val onReplaceQueryChange: (String) -> Unit,
    val matchCase: Boolean,
    val onToggleMatchCase: () -> Unit,
    val searchMatches: List<IntRange>,
    val resolvedMatchIndex: Int,
    val onActiveMatchIndexChange: (Int) -> Unit,
    val goToLineInput: String,
    val onGoToLineInputChange: (String) -> Unit,
    val loading: Boolean,
    val saving: Boolean,
    val loadError: String?,
    val onRetryLoad: () -> Unit,
    val compileErrors: List<String>,
    val compilePreprocessorDiagnostics: List<LslPreprocessorDiagnostic>,
    val lintDiagnostics: List<ScriptLintDiagnostic>,
    val onLintDiagnosticsBeforeSave: (List<ScriptLintDiagnostic>) -> Unit,
    val showLocalLintBanner: Boolean,
    val onShowLocalLintBannerChange: (Boolean) -> Unit,
    val pendingUploadConfirm: Boolean,
    val onBlockSaveForLintErrors: () -> Unit,
    val statusText: String?,
    val statusIsError: Boolean,
    val updateStatus: (String?, Boolean) -> Unit,
    val showDiscardConfirm: Boolean,
    val onShowDiscardConfirmChange: (Boolean) -> Unit,
    val showLoadOverwriteConfirm: Boolean,
    val onShowLoadOverwriteConfirmChange: (Boolean) -> Unit,
    val showHistoryDialog: Boolean,
    val onShowHistoryDialogChange: (Boolean) -> Unit,
    val historyRevisions: List<ScriptRevision>,
    val historyInitialRevisionId: String?,
    val pendingRecoveredRevision: ScriptRevision?,
    val onDismissRecoveredDraft: () -> Unit,
    val preprocConfig: LslPreprocessorConfig,
    val editorFontSizeSp: Int,
    val isLslTarget: Boolean,
    val activeTab: LslEditorTab,
    val onSelectTab: (LslEditorTab) -> Unit,
    val showPreprocStrip: Boolean,
    val onTogglePreprocStrip: () -> Unit,
    val preprocResult: LslPreprocessorResult?,
    val preprocRunning: Boolean,
    val lineCount: Int,
    val canShowEditorTools: Boolean,
    val canUseRevisions: Boolean,
    val isDirty: Boolean,
    val canSave: Boolean,
    val dismissAction: LslEditorDismissAction,
    val requestDismiss: () -> Unit,
    val autocompleteSuggestions: List<ScriptCompletionItem>,
    val activeSignatureHint: ScriptSignatureHint?,
    val dictationBindings: LslScriptDictationBindings,
    val experienceController: TaskScriptExperienceController,
    val fileTransferActions: LslScriptFileTransferActions,
    val lslTransformation: LslSyntaxTransformation,
    val vmLabel: String,
    val activeLanguageLabel: String,
    val scriptStatusLabel: String,
    val applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    val performUndo: () -> Unit,
    val performRedo: () -> Unit,
    val scrollToOffset: (Int, Int) -> Unit,
    val jumpToMatch: (Int) -> Unit,
    val performGoToLine: () -> Unit,
    val openHistoryDialog: (String?) -> Unit,
    val performRevisionRollback: (ScriptRevision) -> Unit,
    val performSimulatorSave: () -> Unit,
)

private class LslScriptEditorCoreState(
    val context: Context,
    val scope: CoroutineScope,
    val isTaskScript: Boolean,
    val loadMode: LslScriptLoadMode,
    val isRestrictedTaskReadOnly: Boolean,
    val isConnected: Boolean,
    val disconnectedMsg: String,
    val rlvaAllowsEdit: Boolean,
    val rlvaAllowsViewScript: Boolean,
    val effectiveReadOnly: Boolean,
    val canControlScript: Boolean,
    val runState: ScriptRunStatus?,
    val supportsSlua: Boolean,
    val preprocConfig: LslPreprocessorConfig,
    val editorFontSizeSp: Int,
    val editHistory: ScriptEditHistory,
    val vScroll: ScrollState,
    val hScroll: ScrollState,
    val updateSource: (String) -> Unit,
    val getSavedDraftToken: () -> String?,
    val setSavedDraftToken: (String?) -> Unit,
    val getBaselineFingerprint: () -> String,
    val setBaselineFingerprint: (String) -> Unit,
    val getBaselineSource: () -> String?,
    val setBaselineSource: (String?) -> Unit,
    val getHasLoadedSource: () -> Boolean,
    val setHasLoadedSource: (Boolean) -> Unit,
    val getScriptTarget: () -> ScriptTarget,
    val setScriptTarget: (ScriptTarget) -> Unit,
    val getRunning: () -> Boolean,
    val setRunning: (Boolean) -> Unit,
    val getMissingRestoredDraft: () -> Boolean,
    val setMissingRestoredDraft: (Boolean) -> Unit,
    val getSource: () -> String,
    val getEditorValue: () -> TextFieldValue,
    val setEditorValue: (TextFieldValue) -> Unit,
    val getHistoryVersion: () -> Int,
    val bumpHistoryVersion: () -> Unit,
    val getTextLayoutResult: () -> TextLayoutResult?,
    val setTextLayoutResult: (TextLayoutResult?) -> Unit,
    val getShowSearchToolbar: () -> Boolean,
    val setShowSearchToolbar: (Boolean) -> Unit,
    val getShowReplaceRow: () -> Boolean,
    val setShowReplaceRow: (Boolean) -> Unit,
    val getSearchQuery: () -> String,
    val setSearchQuery: (String) -> Unit,
    val getReplaceQuery: () -> String,
    val setReplaceQuery: (String) -> Unit,
    val getMatchCase: () -> Boolean,
    val setMatchCase: (Boolean) -> Unit,
    val getActiveMatchIndex: () -> Int,
    val setActiveMatchIndex: (Int) -> Unit,
    val getGoToLineInput: () -> String,
    val setGoToLineInput: (String) -> Unit,
    val getLoading: () -> Boolean,
    val setLoading: (Boolean) -> Unit,
    val getSaving: () -> Boolean,
    val setSaving: (Boolean) -> Unit,
    val getLoadError: () -> String?,
    val setLoadError: (String?) -> Unit,
    val getLoadAttempt: () -> Int,
    val bumpLoadAttempt: () -> Unit,
    val getCompileErrors: () -> List<String>,
    val setCompileErrors: (List<String>) -> Unit,
    val getCompilePreprocessorDiagnostics: () -> List<LslPreprocessorDiagnostic>,
    val setCompilePreprocessorDiagnostics: (List<LslPreprocessorDiagnostic>) -> Unit,
    val getLintDiagnostics: () -> List<ScriptLintDiagnostic>,
    val setLintDiagnostics: (List<ScriptLintDiagnostic>) -> Unit,
    val getShowLocalLintBanner: () -> Boolean,
    val setShowLocalLintBanner: (Boolean) -> Unit,
    val getPendingUploadConfirm: () -> Boolean,
    val setPendingUploadConfirm: (Boolean) -> Unit,
    val getStatusText: () -> String?,
    val setStatusText: (String?) -> Unit,
    val getStatusIsError: () -> Boolean,
    val setStatusIsError: (Boolean) -> Unit,
    val getShowDiscardConfirm: () -> Boolean,
    val setShowDiscardConfirm: (Boolean) -> Unit,
    val getShowLoadOverwriteConfirm: () -> Boolean,
    val setShowLoadOverwriteConfirm: (Boolean) -> Unit,
    val getShowHistoryDialog: () -> Boolean,
    val setShowHistoryDialog: (Boolean) -> Unit,
    val getHistoryRevisions: () -> List<ScriptRevision>,
    val setHistoryRevisions: (List<ScriptRevision>) -> Unit,
    val getHistoryInitialRevisionId: () -> String?,
    val setHistoryInitialRevisionId: (String?) -> Unit,
    val getPendingRecoveredRevision: () -> ScriptRevision?,
    val setPendingRecoveredRevision: (ScriptRevision?) -> Unit,
    val getCheckedRecoveryForBaseline: () -> Boolean,
    val setCheckedRecoveryForBaseline: (Boolean) -> Unit,
    val getPendingExportKind: () -> ScriptExportKind,
    val setPendingExportKind: (ScriptExportKind) -> Unit,
    val getPendingExportFileName: () -> String,
    val setPendingExportFileName: (String) -> Unit,
    val getActiveTab: () -> LslEditorTab,
    val setActiveTab: (LslEditorTab) -> Unit,
    val getShowPreprocStrip: () -> Boolean,
    val setShowPreprocStrip: (Boolean) -> Unit,
    val getPreprocResult: () -> LslPreprocessorResult?,
    val setPreprocResult: (LslPreprocessorResult?) -> Unit,
    val getPreprocRunning: () -> Boolean,
    val setPreprocRunning: (Boolean) -> Unit,
)

@Composable
private fun rememberLslScriptEditorCoreState(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    assetId: UUID?,
    readOnly: Boolean,
    allowScriptControl: Boolean,
    isNewScript: Boolean,
): LslScriptEditorCoreState {
    val isTaskScript = objectId != null
    val loadMode = LslScriptEditorLogic.resolveLoadMode(
        isTaskScript = isTaskScript,
        assetId = assetId,
        isNewScript = isNewScript,
        readOnly = readOnly,
    )
    val isRestrictedTaskReadOnly = loadMode == LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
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
    val rlvaAllowsViewScript = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewScript()
    }
    val effectiveReadOnly = readOnly || !rlvaAllowsEdit
    val canControlScript = allowScriptControl && rlvaAllowsEdit
    val runningMap by host.session.scriptRunningStates.collectAsStateWithLifecycle()
    val runState = if (objectId != null) runningMap[objectId to itemId] else null
    val capabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val supportsSlua = capabilityProfile.supportsSlua
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val scriptEditorTrimEvent by host.scriptEditorTrimEvent.collectAsStateWithLifecycle()
    val preprocConfig by host.lslPreprocessorConfig.collectAsStateWithLifecycle()
    val editorFontSizeSp by host.scriptEditorFontSizeSp.collectAsStateWithLifecycle()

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
    LaunchedEffect(source) {
        if (editorValue.text != source) {
            val clampedStart = editorValue.selection.start.coerceIn(0, source.length)
            val clampedEnd = editorValue.selection.end.coerceIn(clampedStart, source.length)
            editorValue = TextFieldValue(text = source, selection = TextRange(clampedStart, clampedEnd))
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
    var activeTab by rememberSaveable(itemId) { mutableStateOf(LslEditorTab.SOURCE) }
    var showPreprocStrip by rememberSaveable(itemId) { mutableStateOf(false) }
    var preprocResult by remember(itemId) { mutableStateOf<LslPreprocessorResult?>(null) }
    var preprocRunning by remember(itemId) { mutableStateOf(false) }

    return LslScriptEditorCoreState(
        context = context,
        scope = scope,
        isTaskScript = isTaskScript,
        loadMode = loadMode,
        isRestrictedTaskReadOnly = isRestrictedTaskReadOnly,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        rlvaAllowsEdit = rlvaAllowsEdit,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        effectiveReadOnly = effectiveReadOnly,
        canControlScript = canControlScript,
        runState = runState,
        supportsSlua = supportsSlua,
        preprocConfig = preprocConfig,
        editorFontSizeSp = editorFontSizeSp,
        editHistory = editHistory,
        vScroll = vScroll,
        hScroll = hScroll,
        updateSource = updateSource,
        getSavedDraftToken = { savedDraftToken },
        setSavedDraftToken = { savedDraftToken = it },
        getBaselineFingerprint = { baselineFingerprint },
        setBaselineFingerprint = { baselineFingerprint = it },
        getBaselineSource = { baselineSource },
        setBaselineSource = { baselineSource = it },
        getHasLoadedSource = { hasLoadedSource },
        setHasLoadedSource = { hasLoadedSource = it },
        getScriptTarget = { scriptTarget },
        setScriptTarget = { scriptTarget = it },
        getRunning = { running },
        setRunning = { running = it },
        getMissingRestoredDraft = { missingRestoredDraft },
        setMissingRestoredDraft = { missingRestoredDraft = it },
        getSource = { source },
        getEditorValue = { editorValue },
        setEditorValue = { editorValue = it },
        getHistoryVersion = { historyVersion },
        bumpHistoryVersion = { historyVersion += 1 },
        getTextLayoutResult = { textLayoutResult },
        setTextLayoutResult = { textLayoutResult = it },
        getShowSearchToolbar = { showSearchToolbar },
        setShowSearchToolbar = { showSearchToolbar = it },
        getShowReplaceRow = { showReplaceRow },
        setShowReplaceRow = { showReplaceRow = it },
        getSearchQuery = { searchQuery },
        setSearchQuery = { searchQuery = it },
        getReplaceQuery = { replaceQuery },
        setReplaceQuery = { replaceQuery = it },
        getMatchCase = { matchCase },
        setMatchCase = { matchCase = it },
        getActiveMatchIndex = { activeMatchIndex },
        setActiveMatchIndex = { activeMatchIndex = it },
        getGoToLineInput = { goToLineInput },
        setGoToLineInput = { goToLineInput = it },
        getLoading = { loading },
        setLoading = { loading = it },
        getSaving = { saving },
        setSaving = { saving = it },
        getLoadError = { loadError },
        setLoadError = { loadError = it },
        getLoadAttempt = { loadAttempt },
        bumpLoadAttempt = { loadAttempt += 1 },
        getCompileErrors = { compileErrors },
        setCompileErrors = { compileErrors = it },
        getCompilePreprocessorDiagnostics = { compilePreprocessorDiagnostics },
        setCompilePreprocessorDiagnostics = { compilePreprocessorDiagnostics = it },
        getLintDiagnostics = { lintDiagnostics },
        setLintDiagnostics = { lintDiagnostics = it },
        getShowLocalLintBanner = { showLocalLintBanner },
        setShowLocalLintBanner = { showLocalLintBanner = it },
        getPendingUploadConfirm = { pendingUploadConfirm },
        setPendingUploadConfirm = { pendingUploadConfirm = it },
        getStatusText = { statusText },
        setStatusText = { statusText = it },
        getStatusIsError = { statusIsError },
        setStatusIsError = { statusIsError = it },
        getShowDiscardConfirm = { showDiscardConfirm },
        setShowDiscardConfirm = { showDiscardConfirm = it },
        getShowLoadOverwriteConfirm = { showLoadOverwriteConfirm },
        setShowLoadOverwriteConfirm = { showLoadOverwriteConfirm = it },
        getShowHistoryDialog = { showHistoryDialog },
        setShowHistoryDialog = { showHistoryDialog = it },
        getHistoryRevisions = { historyRevisions },
        setHistoryRevisions = { historyRevisions = it },
        getHistoryInitialRevisionId = { historyInitialRevisionId },
        setHistoryInitialRevisionId = { historyInitialRevisionId = it },
        getPendingRecoveredRevision = { pendingRecoveredRevision },
        setPendingRecoveredRevision = { pendingRecoveredRevision = it },
        getCheckedRecoveryForBaseline = { checkedRecoveryForBaseline },
        setCheckedRecoveryForBaseline = { checkedRecoveryForBaseline = it },
        getPendingExportKind = { pendingExportKind },
        setPendingExportKind = { pendingExportKind = it },
        getPendingExportFileName = { pendingExportFileName },
        setPendingExportFileName = { pendingExportFileName = it },
        getActiveTab = { activeTab },
        setActiveTab = { activeTab = it },
        getShowPreprocStrip = { showPreprocStrip },
        setShowPreprocStrip = { showPreprocStrip = it },
        getPreprocResult = { preprocResult },
        setPreprocResult = { preprocResult = it },
        getPreprocRunning = { preprocRunning },
        setPreprocRunning = { preprocRunning = it },
    )
}

@Composable
internal fun rememberLslScriptEditorUiState(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    assetId: UUID?,
    ownerId: UUID?,
    scriptName: String,
    onDismiss: () -> Unit,
    readOnly: Boolean,
    allowScriptControl: Boolean,
    isNewScript: Boolean,
    canCopy: Boolean,
): LslScriptEditorUiState {
    val core = rememberLslScriptEditorCoreState(
        host = host,
        objectId = objectId,
        itemId = itemId,
        assetId = assetId,
        readOnly = readOnly,
        allowScriptControl = allowScriptControl,
        isNewScript = isNewScript,
    )
    val source = core.getSource()
    val editorValue = core.getEditorValue()
    val scriptTarget = core.getScriptTarget()
    val running = core.getRunning()
    val activeTab = core.getActiveTab()
    val isLslTarget = scriptTarget.language == ScriptLanguage.LSL
    val updateStatus: (String?, Boolean) -> Unit = { text, isError ->
        core.setStatusText(text)
        core.setStatusIsError(isError)
    }

    val dictationBindings = rememberLslScriptDictationBindings(
        host = host,
        itemId = itemId,
        readOnly = core.effectiveReadOnly,
        scriptTarget = scriptTarget,
        editorValueProvider = core.getEditorValue,
        onEditorValueChange = core.setEditorValue,
        updateSource = core.updateSource,
        editHistory = core.editHistory,
        onHistoryMutated = core.bumpHistoryVersion,
        onClearPendingUploadConfirm = { core.setPendingUploadConfirm(false) },
        statusIsErrorProvider = core.getStatusIsError,
        onStatusChange = updateStatus,
    )

    val lineCount = remember(source) { LslScriptEditorLogic.lineCount(source) }
    val searchQuery = core.getSearchQuery()
    val matchCase = core.getMatchCase()
    val searchMatches = remember(source, searchQuery, matchCase) {
        LslScriptEditorLogic.findMatches(source, searchQuery, matchCase)
    }
    val resolvedMatchIndex = if (searchMatches.isEmpty()) -1 else core.getActiveMatchIndex().coerceIn(0, searchMatches.lastIndex)
    val canShowEditorTools = core.getHasLoadedSource() && !core.isRestrictedTaskReadOnly && core.getLoadError() == null && !core.getLoading()

    val activeCursorOffset = editorValue.selection.end.coerceIn(0, editorValue.text.length)
    val autocompleteSuggestions = remember(
        editorValue.text,
        activeCursorOffset,
        scriptTarget.language,
        canShowEditorTools,
        core.effectiveReadOnly,
    ) {
        if (!canShowEditorTools || core.effectiveReadOnly) {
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
        core.effectiveReadOnly,
    ) {
        if (!canShowEditorTools || core.effectiveReadOnly) {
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
        if (!core.effectiveReadOnly) {
            val currentEditorValue = core.getEditorValue()
            val textChangedFromCurrent = next.text != currentEditorValue.text
            val hadDictation = dictationBindings.hasActiveDictation()
            if (hadDictation) {
                dictationBindings.cancelActiveDictation()
            }
            if (!textChangedFromCurrent && hadDictation) {
                val clampedStart = next.selection.start.coerceIn(0, currentEditorValue.text.length)
                val clampedEnd = next.selection.end.coerceIn(clampedStart, currentEditorValue.text.length)
                core.setEditorValue(currentEditorValue.copy(selection = TextRange(clampedStart, clampedEnd)))
            } else {
                if (next.text != currentEditorValue.text) {
                    core.editHistory.record(currentEditorValue, next, coalesce = coalesce)
                    core.bumpHistoryVersion()
                    core.setPendingUploadConfirm(false)
                }
                core.setEditorValue(next)
                if (next.text != core.getSource()) {
                    core.updateSource(next.text)
                }
            }
        }
    }

    val performUndo: () -> Unit = {
        if (!core.effectiveReadOnly) {
            dictationBindings.cancelActiveDictation()
            core.editHistory.undo(core.getEditorValue())?.let { restored ->
                core.setEditorValue(restored)
                core.updateSource(restored.text)
                core.bumpHistoryVersion()
            }
        }
    }

    val performRedo: () -> Unit = {
        if (!core.effectiveReadOnly) {
            dictationBindings.cancelActiveDictation()
            core.editHistory.redo(core.getEditorValue())?.let { restored ->
                core.setEditorValue(restored)
                core.updateSource(restored.text)
                core.bumpHistoryVersion()
            }
        }
    }

    val scrollToOffset: (Int, Int) -> Unit = { startOffset, endOffset ->
        val currentSource = core.getSource()
        val safeStart = startOffset.coerceIn(0, currentSource.length)
        val safeEnd = endOffset.coerceIn(safeStart, currentSource.length)
        core.setEditorValue(core.getEditorValue().copy(text = currentSource, selection = TextRange(safeStart, safeEnd)))
        val _ = core.scope.launch {
            val layout = core.getTextLayoutResult()
            if (layout != null) {
                val layoutOffset = safeStart.coerceIn(0, layout.layoutInput.text.length)
                val targetLine = layout.getLineForOffset(layoutOffset)
                val lineTop = layout.getLineTop(targetLine)
                val cursorRect = layout.getCursorRect(layoutOffset)
                core.vScroll.animateScrollTo((lineTop - 48f).roundToInt().coerceIn(0, core.vScroll.maxValue))
                core.hScroll.animateScrollTo((cursorRect.left - 32f).roundToInt().coerceIn(0, core.hScroll.maxValue))
            } else if (core.vScroll.maxValue > 0 && lineCount > 1) {
                val targetLineIndex = LslScriptEditorLogic.lineIndexForOffset(currentSource, safeStart)
                val fraction = targetLineIndex.toFloat() / (lineCount - 1).toFloat()
                core.vScroll.animateScrollTo((fraction * core.vScroll.maxValue).roundToInt().coerceIn(0, core.vScroll.maxValue))
            }
        }
    }

    val jumpToMatch: (Int) -> Unit = { targetIndex ->
        if (targetIndex in searchMatches.indices) {
            core.setActiveMatchIndex(targetIndex)
            val range = searchMatches[targetIndex]
            scrollToOffset(range.first, range.last + 1)
        }
    }

    val performGoToLine: () -> Unit = {
        val requestedLine = core.getGoToLineInput().trim().toIntOrNull()
        if (requestedLine != null) {
            val offset = LslScriptEditorLogic.lineColToOffset(core.getSource(), line = requestedLine, col = 1)
            scrollToOffset(offset, offset)
        }
    }

    val experienceController = rememberTaskScriptExperienceController(
        host = host,
        objectId = objectId,
        itemId = itemId,
        isConnected = core.isConnected,
    )
    val rlvaAllowsViewScript = core.rlvaAllowsViewScript
    val revisionKey = remember(objectId, itemId) {
        if (objectId != null) {
            ScriptRevisionKey.Task(taskId = objectId, itemId = itemId)
        } else {
            ScriptRevisionKey.Inventory(itemId = itemId)
        }
    }
    val revisionAccountKey = remember(itemId, objectId) { host.activeAccountKey() }
    val canUseRevisions = canShowEditorTools &&
        !core.isRestrictedTaskReadOnly &&
        !core.effectiveReadOnly &&
        rlvaAllowsViewScript &&
        revisionAccountKey.isNotBlank()
    val effectiveHasLoadedSource = core.getHasLoadedSource() && !core.getMissingRestoredDraft()
    val isDirty = !core.effectiveReadOnly && (
        LslScriptEditorLogic.isDirty(
            hasLoadedSource = effectiveHasLoadedSource,
            loadError = core.getLoadError(),
            source = source,
            baselineFingerprint = core.getBaselineFingerprint(),
        ) || experienceController.state.isDirty
        )

    LslScriptRevisionEffects(
        host = host,
        canUseRevisions = canUseRevisions,
        isDirty = isDirty,
        source = source,
        baselineSource = core.getBaselineSource(),
        checkedRecoveryForBaseline = core.getCheckedRecoveryForBaseline(),
        scriptTarget = scriptTarget,
        revisionAccountKey = revisionAccountKey,
        objectId = objectId,
        itemId = itemId,
        onCheckedRecovery = { core.setCheckedRecoveryForBaseline(true) },
        onPendingRecoveredRevision = core.setPendingRecoveredRevision,
    )

    val openHistoryDialog: (String?) -> Unit = { initialRevisionId ->
        if (canUseRevisions) {
            core.setHistoryInitialRevisionId(initialRevisionId)
            val _ = core.scope.launch {
                core.setHistoryRevisions(
                    withContext(Dispatchers.IO) {
                        host.scriptRevisionStore.listRevisions(revisionAccountKey, revisionKey)
                    },
                )
                core.setShowHistoryDialog(true)
            }
        }
    }

    val performRevisionRollback: (ScriptRevision) -> Unit = { revision ->
        if (!core.effectiveReadOnly) {
            dictationBindings.cancelActiveDictation()
            applyEditorEdit(TextFieldValue(text = revision.source, selection = TextRange(0)), false)
            core.setCompileErrors(emptyList())
            core.setCompilePreprocessorDiagnostics(emptyList())
            core.setPendingRecoveredRevision(null)
            core.setShowHistoryDialog(false)
            updateStatus(
                core.context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_history_rolled_back),
                false,
            )
        }
    }
    val canSave = LslScriptEditorLogic.canSave(
        saving = core.getSaving(),
        loading = core.getLoading(),
        loadError = core.getLoadError(),
        hasLoadedSource = effectiveHasLoadedSource,
        readOnly = core.effectiveReadOnly,
    ) && !experienceController.state.blocksSave
    val dismissAction = LslScriptEditorLogic.dismissAction(saving = core.getSaving(), isDirty = isDirty)
    val requestDismiss = {
        when (dismissAction) {
            LslEditorDismissAction.BLOCK -> Unit

            LslEditorDismissAction.CONFIRM_DISCARD -> core.setShowDiscardConfirm(true)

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
        loadMode = core.loadMode,
        loadAttempt = core.getLoadAttempt(),
        source = source,
        scriptTarget = scriptTarget,
        supportsSlua = core.supportsSlua,
        runState = core.runState,
        isLslTarget = isLslTarget,
        activeTab = activeTab,
        preprocConfig = core.preprocConfig,
        canShowEditorTools = canShowEditorTools,
        hasLoadedSourceProvider = core.getHasLoadedSource,
        missingRestoredDraftProvider = core.getMissingRestoredDraft,
        editHistory = core.editHistory,
        updateSource = core.updateSource,
        onResetPreprocForNonLsl = {
            core.setActiveTab(LslEditorTab.SOURCE)
            core.setPreprocResult(null)
            core.setPreprocRunning(false)
        },
        onPreprocResultChange = core.setPreprocResult,
        onPreprocRunningChange = core.setPreprocRunning,
        onLintDiagnosticsChange = core.setLintDiagnostics,
        onClearPendingUploadConfirm = { core.setPendingUploadConfirm(false) },
        onRunningChange = core.setRunning,
        onScriptTargetChange = core.setScriptTarget,
        onBaselineFingerprintChange = core.setBaselineFingerprint,
        onBaselineSourceChange = core.setBaselineSource,
        onEditorValueChange = core.setEditorValue,
        onHistoryMutated = core.bumpHistoryVersion,
        onHasLoadedSourceChange = core.setHasLoadedSource,
        onClearSavedDraftToken = { core.setSavedDraftToken(null) },
        onClearMissingRestoredDraft = { core.setMissingRestoredDraft(false) },
        onLoadErrorChange = core.setLoadError,
        onLoadingChange = core.setLoading,
        onStatusChange = updateStatus,
    )

    val lslTransformation = rememberLslSyntaxTransformation(
        scriptLanguage = scriptTarget.language,
        showSearchToolbar = core.getShowSearchToolbar(),
        searchMatches = searchMatches,
        resolvedMatchIndex = resolvedMatchIndex,
        lintDiagnostics = core.getLintDiagnostics(),
        sourceLength = source.length,
    )

    val vmLabel = when (scriptTarget) {
        ScriptTarget.MONO -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_mono)
        ScriptTarget.LSL2 -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lsl2)
        ScriptTarget.SLUA -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_slua)
    }
    val activeLanguageLabel = when (scriptTarget) {
        ScriptTarget.MONO -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lang_mono)
        ScriptTarget.LSL2 -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lang_lsl2)
        ScriptTarget.SLUA -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lang_slua)
    }
    val selectScriptTarget: (ScriptTarget) -> Unit = { nextTarget ->
        if (!core.effectiveReadOnly && (nextTarget != ScriptTarget.SLUA || core.supportsSlua)) {
            val previousLanguage = scriptTarget.language
            core.setScriptTarget(nextTarget)
            if (previousLanguage != nextTarget.language &&
                !isDirty &&
                LslScriptEditorLogic.isStarterTemplate(source)
            ) {
                val starter = LslScriptEditorLogic.defaultSourceFor(nextTarget)
                core.updateSource(starter)
                core.setBaselineFingerprint(LslScriptEditorLogic.sourceFingerprint(starter))
                core.setBaselineSource(starter)
                core.setEditorValue(TextFieldValue(starter))
                core.editHistory.clear()
                core.bumpHistoryVersion()
            }
        }
    }

    val fileTransferActions = rememberLslScriptFileTransferActions(
        host = host,
        scope = core.scope,
        assetId = assetId,
        scriptName = scriptName,
        scriptTarget = scriptTarget,
        sourceProvider = core.getSource,
        isDirty = isDirty,
        canShowEditorTools = canShowEditorTools,
        readOnly = core.effectiveReadOnly,
        canCopy = canCopy,
        activeTab = activeTab,
        isLslTarget = isLslTarget,
        preprocConfig = core.preprocConfig,
        preprocResult = core.getPreprocResult(),
        onPreprocResultChange = core.setPreprocResult,
        preprocRunning = core.getPreprocRunning(),
        pendingExportKindProvider = core.getPendingExportKind,
        onPendingExportKindChange = core.setPendingExportKind,
        pendingExportFileNameProvider = core.getPendingExportFileName,
        onPendingExportFileNameChange = core.setPendingExportFileName,
        cancelActiveDictation = dictationBindings.cancelActiveDictation,
        applyEditorEdit = applyEditorEdit,
        onClearCompileErrors = {
            core.setCompileErrors(emptyList())
            core.setCompilePreprocessorDiagnostics(emptyList())
        },
        onShowLoadOverwriteConfirm = { core.setShowLoadOverwriteConfirm(true) },
        onStatusChange = updateStatus,
    )

    val scriptStatusLabel = if (core.isTaskScript) {
        if (running) {
            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_status_running, vmLabel)
        } else {
            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_status_stopped, vmLabel)
        }
    } else {
        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_status_inventory, vmLabel)
    }

    val performSimulatorSave: () -> Unit = {
        dictationBindings.cancelActiveDictation()
        val sourceToSave = core.getSource()
        core.setPendingUploadConfirm(false)
        core.setShowLocalLintBanner(false)
        core.setSaving(true)
        core.setCompileErrors(emptyList())
        core.setCompilePreprocessorDiagnostics(emptyList())
        core.setStatusText(core.context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_status_compiling))
        core.setStatusIsError(false)
        val _ = core.scope.launch {
            executeLslSimulatorSave(
                context = core.context,
                host = host,
                objectId = objectId,
                itemId = itemId,
                scriptName = scriptName,
                sourceToSave = sourceToSave,
                scriptTarget = scriptTarget,
                running = running,
                isTaskScript = core.isTaskScript,
                isLslTarget = isLslTarget,
                preprocConfig = core.preprocConfig,
                experienceController = experienceController,
                disconnectedMsg = core.disconnectedMsg,
                onCompileResults = { errors, preprocDiagnostics ->
                    core.setCompileErrors(errors)
                    core.setCompilePreprocessorDiagnostics(preprocDiagnostics)
                },
                onBaselineFingerprintChange = core.setBaselineFingerprint,
                onBaselineSourceChange = core.setBaselineSource,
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
                onSavingFinished = { core.setSaving(false) },
            )
        }
    }

    return assembleLslScriptEditorUiState(
        core = core,
        source = source,
        editorValue = editorValue,
        scriptTarget = scriptTarget,
        running = running,
        activeTab = activeTab,
        isLslTarget = isLslTarget,
        searchQuery = searchQuery,
        matchCase = matchCase,
        searchMatches = searchMatches,
        resolvedMatchIndex = resolvedMatchIndex,
        lineCount = lineCount,
        canShowEditorTools = canShowEditorTools,
        canUseRevisions = canUseRevisions,
        isDirty = isDirty,
        canSave = canSave,
        dismissAction = dismissAction,
        requestDismiss = requestDismiss,
        autocompleteSuggestions = autocompleteSuggestions,
        activeSignatureHint = activeSignatureHint,
        dictationBindings = dictationBindings,
        experienceController = experienceController,
        fileTransferActions = fileTransferActions,
        lslTransformation = lslTransformation,
        vmLabel = vmLabel,
        activeLanguageLabel = activeLanguageLabel,
        scriptStatusLabel = scriptStatusLabel,
        updateStatus = updateStatus,
        selectScriptTarget = selectScriptTarget,
        applyEditorEdit = applyEditorEdit,
        performUndo = performUndo,
        performRedo = performRedo,
        scrollToOffset = scrollToOffset,
        jumpToMatch = jumpToMatch,
        performGoToLine = performGoToLine,
        openHistoryDialog = openHistoryDialog,
        performRevisionRollback = performRevisionRollback,
        performSimulatorSave = performSimulatorSave,
    )
}

private fun assembleLslScriptEditorUiState(
    core: LslScriptEditorCoreState,
    source: String,
    editorValue: TextFieldValue,
    scriptTarget: ScriptTarget,
    running: Boolean,
    activeTab: LslEditorTab,
    isLslTarget: Boolean,
    searchQuery: String,
    matchCase: Boolean,
    searchMatches: List<IntRange>,
    resolvedMatchIndex: Int,
    lineCount: Int,
    canShowEditorTools: Boolean,
    canUseRevisions: Boolean,
    isDirty: Boolean,
    canSave: Boolean,
    dismissAction: LslEditorDismissAction,
    requestDismiss: () -> Unit,
    autocompleteSuggestions: List<ScriptCompletionItem>,
    activeSignatureHint: ScriptSignatureHint?,
    dictationBindings: LslScriptDictationBindings,
    experienceController: TaskScriptExperienceController,
    fileTransferActions: LslScriptFileTransferActions,
    lslTransformation: LslSyntaxTransformation,
    vmLabel: String,
    activeLanguageLabel: String,
    scriptStatusLabel: String,
    updateStatus: (String?, Boolean) -> Unit,
    selectScriptTarget: (ScriptTarget) -> Unit,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    performUndo: () -> Unit,
    performRedo: () -> Unit,
    scrollToOffset: (Int, Int) -> Unit,
    jumpToMatch: (Int) -> Unit,
    performGoToLine: () -> Unit,
    openHistoryDialog: (String?) -> Unit,
    performRevisionRollback: (ScriptRevision) -> Unit,
    performSimulatorSave: () -> Unit,
): LslScriptEditorUiState = LslScriptEditorUiState(
    context = core.context,
    scope = core.scope,
    isTaskScript = core.isTaskScript,
    isRestrictedTaskReadOnly = core.isRestrictedTaskReadOnly,
    isConnected = core.isConnected,
    disconnectedMsg = core.disconnectedMsg,
    rlvaAllowsEdit = core.rlvaAllowsEdit,
    rlvaAllowsViewScript = core.rlvaAllowsViewScript,
    effectiveReadOnly = core.effectiveReadOnly,
    canControlScript = core.canControlScript,
    supportsSlua = core.supportsSlua,
    running = running,
    onRunningChange = core.setRunning,
    scriptTarget = scriptTarget,
    onSelectScriptTarget = selectScriptTarget,
    source = source,
    baselineSource = core.getBaselineSource(),
    editorValue = editorValue,
    onEditorValueChange = core.setEditorValue,
    editHistory = core.editHistory,
    historyVersion = core.getHistoryVersion(),
    vScroll = core.vScroll,
    hScroll = core.hScroll,
    textLayoutResult = core.getTextLayoutResult(),
    onTextLayoutResultChange = core.setTextLayoutResult,
    showSearchToolbar = core.getShowSearchToolbar(),
    onOpenSearchToolbar = { core.setShowSearchToolbar(true) },
    onClearSearch = {
        core.setShowSearchToolbar(false)
        core.setShowReplaceRow(false)
        core.setSearchQuery("")
        core.setActiveMatchIndex(0)
    },
    showReplaceRow = core.getShowReplaceRow(),
    onToggleReplaceRow = { core.setShowReplaceRow(!core.getShowReplaceRow()) },
    searchQuery = searchQuery,
    onSearchQueryChange = core.setSearchQuery,
    replaceQuery = core.getReplaceQuery(),
    onReplaceQueryChange = core.setReplaceQuery,
    matchCase = matchCase,
    onToggleMatchCase = { core.setMatchCase(!core.getMatchCase()) },
    searchMatches = searchMatches,
    resolvedMatchIndex = resolvedMatchIndex,
    onActiveMatchIndexChange = core.setActiveMatchIndex,
    goToLineInput = core.getGoToLineInput(),
    onGoToLineInputChange = core.setGoToLineInput,
    loading = core.getLoading(),
    saving = core.getSaving(),
    loadError = core.getLoadError(),
    onRetryLoad = {
        core.setLoadError(null)
        core.setStatusText(null)
        core.setStatusIsError(false)
        core.setLoading(true)
        core.bumpLoadAttempt()
    },
    compileErrors = core.getCompileErrors(),
    compilePreprocessorDiagnostics = core.getCompilePreprocessorDiagnostics(),
    lintDiagnostics = core.getLintDiagnostics(),
    onLintDiagnosticsBeforeSave = core.setLintDiagnostics,
    showLocalLintBanner = core.getShowLocalLintBanner(),
    onShowLocalLintBannerChange = core.setShowLocalLintBanner,
    pendingUploadConfirm = core.getPendingUploadConfirm(),
    onBlockSaveForLintErrors = {
        core.setCompileErrors(emptyList())
        core.setCompilePreprocessorDiagnostics(emptyList())
        core.setStatusText(null)
        core.setStatusIsError(false)
        core.setShowLocalLintBanner(true)
        core.setPendingUploadConfirm(true)
    },
    statusText = core.getStatusText(),
    statusIsError = core.getStatusIsError(),
    updateStatus = updateStatus,
    showDiscardConfirm = core.getShowDiscardConfirm(),
    onShowDiscardConfirmChange = core.setShowDiscardConfirm,
    showLoadOverwriteConfirm = core.getShowLoadOverwriteConfirm(),
    onShowLoadOverwriteConfirmChange = core.setShowLoadOverwriteConfirm,
    showHistoryDialog = core.getShowHistoryDialog(),
    onShowHistoryDialogChange = core.setShowHistoryDialog,
    historyRevisions = core.getHistoryRevisions(),
    historyInitialRevisionId = core.getHistoryInitialRevisionId(),
    pendingRecoveredRevision = core.getPendingRecoveredRevision(),
    onDismissRecoveredDraft = { core.setPendingRecoveredRevision(null) },
    preprocConfig = core.preprocConfig,
    editorFontSizeSp = core.editorFontSizeSp,
    isLslTarget = isLslTarget,
    activeTab = activeTab,
    onSelectTab = core.setActiveTab,
    showPreprocStrip = core.getShowPreprocStrip(),
    onTogglePreprocStrip = { core.setShowPreprocStrip(!core.getShowPreprocStrip()) },
    preprocResult = core.getPreprocResult(),
    preprocRunning = core.getPreprocRunning(),
    lineCount = lineCount,
    canShowEditorTools = canShowEditorTools,
    canUseRevisions = canUseRevisions,
    isDirty = isDirty,
    canSave = canSave,
    dismissAction = dismissAction,
    requestDismiss = requestDismiss,
    autocompleteSuggestions = autocompleteSuggestions,
    activeSignatureHint = activeSignatureHint,
    dictationBindings = dictationBindings,
    experienceController = experienceController,
    fileTransferActions = fileTransferActions,
    lslTransformation = lslTransformation,
    vmLabel = vmLabel,
    activeLanguageLabel = activeLanguageLabel,
    scriptStatusLabel = scriptStatusLabel,
    applyEditorEdit = applyEditorEdit,
    performUndo = performUndo,
    performRedo = performRedo,
    scrollToOffset = scrollToOffset,
    jumpToMatch = jumpToMatch,
    performGoToLine = performGoToLine,
    openHistoryDialog = openHistoryDialog,
    performRevisionRollback = performRevisionRollback,
    performSimulatorSave = performSimulatorSave,
)

@Composable
private fun LslScriptRevisionEffects(
    host: ViewerHost,
    canUseRevisions: Boolean,
    isDirty: Boolean,
    source: String,
    baselineSource: String?,
    checkedRecoveryForBaseline: Boolean,
    scriptTarget: ScriptTarget,
    revisionAccountKey: String,
    objectId: UUID?,
    itemId: UUID,
    onCheckedRecovery: () -> Unit,
    onPendingRecoveredRevision: (ScriptRevision) -> Unit,
) {
    val revisionKey = remember(objectId, itemId) {
        if (objectId != null) {
            ScriptRevisionKey.Task(taskId = objectId, itemId = itemId)
        } else {
            ScriptRevisionKey.Inventory(itemId = itemId)
        }
    }
    // Detect a persisted local draft that differs from the fetched live baseline so the resident
    // can restore or compare it after a process kill or disconnect without silently overwriting live source.
    LaunchedEffect(canUseRevisions, baselineSource, checkedRecoveryForBaseline, revisionAccountKey, revisionKey) {
        if (!canUseRevisions || baselineSource == null || checkedRecoveryForBaseline) return@LaunchedEffect
        val latest = withContext(Dispatchers.IO) {
            host.scriptRevisionStore.latestRevision(revisionAccountKey, revisionKey)
        }
        onCheckedRecovery()
        if (latest != null && latest.source != baselineSource && latest.source != source) {
            onPendingRecoveredRevision(latest)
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
}

@Composable
private fun rememberLslSyntaxTransformation(
    scriptLanguage: ScriptLanguage,
    showSearchToolbar: Boolean,
    searchMatches: List<IntRange>,
    resolvedMatchIndex: Int,
    lintDiagnostics: List<ScriptLintDiagnostic>,
    sourceLength: Int,
): LslSyntaxTransformation {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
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
        scriptLanguage,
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
            language = scriptLanguage,
            matchRanges = activeHighlightRanges,
            activeMatchIndex = resolvedMatchIndex,
            warningUnderlineRanges = warningUnderlineRanges,
            syntaxCache = syntaxCache,
        )
    }
}
