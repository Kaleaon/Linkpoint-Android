package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.lsl.LslUnprocessedBlockCodec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.script.ScriptAssistantEngine
import app.linkpoint.core.script.ScriptDictationFormatter
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptOfflineLinter
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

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
    var pendingExportKind by rememberSaveable(itemId) { mutableStateOf(ScriptExportKind.SOURCE) }
    var pendingExportFileName by rememberSaveable(itemId) { mutableStateOf("") }

    val preprocConfig by host.lslPreprocessorConfig.collectAsStateWithLifecycle()
    val isLslTarget = scriptTarget.language == ScriptLanguage.LSL
    var activeTab by rememberSaveable(itemId) { mutableStateOf(LslEditorTab.SOURCE) }
    var showPreprocStrip by rememberSaveable(itemId) { mutableStateOf(false) }
    var preprocResult by remember(itemId) { mutableStateOf<LslPreprocessorResult?>(null) }
    var preprocRunning by remember(itemId) { mutableStateOf(false) }

    LaunchedEffect(isLslTarget) {
        if (!isLslTarget) {
            activeTab = LslEditorTab.SOURCE
            preprocResult = null
            preprocRunning = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val performHaptic = rememberHapticPerformer()
    val dictationTestHooks = LocalComposerDictationTestHooks.current
    val speechRecognitionAvailable = remember(context, dictationTestHooks) {
        dictationTestHooks?.isAvailable ?: AndroidSpeechRecognizerClient.isRecognitionAvailable(context)
    }
    val dictationController = remember(
        context,
        host.session.voice,
        host.spokenReadout,
        host.audioFocusCoordinator,
        host.systemAudioPolicyGate,
        dictationTestHooks,
    ) {
        dictationTestHooks?.controllerFactory?.invoke()
            ?: ChatVoiceDictationController(
                context = context,
                voiceController = host.session.voice,
                onListeningStateChanged = host::onDictationStateChanged,
                audioFocusCoordinator = host.audioFocusCoordinator,
                systemAudioPolicyGate = host.systemAudioPolicyGate,
            )
    }
    val dictationState by dictationController.state.collectAsStateWithLifecycle()
    var dictationBaseValue by remember(itemId) { mutableStateOf(TextFieldValue("")) }
    var dictationHasPreview by remember(itemId) { mutableStateOf(false) }
    var dictationSessionActive by remember(itemId, dictationController) { mutableStateOf(false) }
    var lastHandledDictationSeq by remember(dictationController) { mutableLongStateOf(0L) }
    val micPermissionDeniedMsg = stringResource(R.string.world_world_chat_bar_dictate_permission_denied)

    DisposableEffect(lifecycleOwner, dictationController) {
        lifecycleOwner.lifecycle.addObserver(dictationController)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(dictationController)
            dictationController.release()
        }
    }
    DisposableEffect(itemId, dictationController) {
        onDispose {
            dictationController.cancel()
        }
    }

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

    LaunchedEffect(source, preprocConfig, isLslTarget, activeTab, canShowEditorTools) {
        if (!canShowEditorTools || !isLslTarget) {
            preprocResult = null
            preprocRunning = false
            return@LaunchedEffect
        }
        if (activeTab != LslEditorTab.PREPROCESSED && !preprocConfig.enabled) {
            preprocRunning = false
            return@LaunchedEffect
        }
        preprocRunning = true
        try {
            preprocResult = host.session.preprocessLslScript(
                source = source,
                scriptName = scriptName,
                assetId = assetId,
                config = preprocConfig,
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            preprocRunning = false
        }
    }

    LaunchedEffect(source, scriptTarget.language, canShowEditorTools) {
        if (!canShowEditorTools) {
            lintDiagnostics = emptyList()
            pendingUploadConfirm = false
            return@LaunchedEffect
        }
        delay(250L)
        val diagnostics = withContext(Dispatchers.Default) {
            ScriptOfflineLinter.lint(source, scriptTarget.language)
        }
        lintDiagnostics = diagnostics
        if (diagnostics.none { it.severity == ScriptLintSeverity.ERROR }) {
            pendingUploadConfirm = false
        }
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

    fun cancelActiveDictation() {
        val hasActiveDictation = dictationSessionActive ||
            dictationState is DictationState.Listening ||
            dictationHasPreview
        if (!hasActiveDictation) return
        dictationSessionActive = false
        dictationController.cancel()
        if (dictationHasPreview && !readOnly) {
            editorValue = dictationBaseValue
            updateSource(dictationBaseValue.text)
        }
        dictationHasPreview = false
        if (!statusIsError) {
            statusText = null
        }
    }

    val applyEditorEdit: (TextFieldValue, Boolean) -> Unit = { next, coalesce ->
        if (!readOnly) {
            val textChangedFromCurrent = next.text != editorValue.text
            val hadDictation = dictationSessionActive ||
                dictationState is DictationState.Listening ||
                dictationHasPreview
            if (hadDictation) {
                cancelActiveDictation()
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

    fun formatAndInsertDictation(base: TextFieldValue, transcript: String): TextFieldValue {
        val cursor = minOf(base.selection.start, base.selection.end).coerceIn(0, base.text.length)
        val formatted = ScriptDictationFormatter.format(
            source = base.text,
            cursorOffset = cursor,
            transcript = transcript,
            language = scriptTarget.language,
        )
        return LslScriptEditorLogic.insertAtCursor(base, formatted.textToInsert)
    }

    fun startScriptDictation() {
        dictationBaseValue = editorValue
        dictationHasPreview = false
        dictationSessionActive = true
        performHaptic(HapticEffect.TOGGLE_ON)
        dictationController.startListening()
    }

    val dictateMicRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
        onGranted = { startScriptDictation() },
        onDenied = {
            statusText = micPermissionDeniedMsg
            statusIsError = true
        },
    )

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                if (!dictationSessionActive) return@LaunchedEffect
                statusIsError = false
                statusText = if (ds.voiceMicTemporarilyMuted) {
                    context.getString(R.string.world_lsl_script_editor_dictate_listening_muted)
                } else {
                    context.getString(R.string.world_lsl_script_editor_dictate_listening)
                }
                if (ds.partialText.isNotEmpty() && !readOnly) {
                    val preview = formatAndInsertDictation(dictationBaseValue, ds.partialText)
                    dictationHasPreview = true
                    editorValue = preview
                    updateSource(preview.text)
                }
            }

            is DictationState.Result -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    if (dictationSessionActive && !readOnly) {
                        val finalValue = formatAndInsertDictation(dictationBaseValue, ds.finalText)
                        if (finalValue.text != dictationBaseValue.text) {
                            editHistory.record(dictationBaseValue, finalValue, coalesce = false)
                            historyVersion += 1
                            pendingUploadConfirm = false
                        }
                        editorValue = finalValue
                        updateSource(finalValue.text)
                        statusText = null
                        statusIsError = false
                        performHaptic(HapticEffect.CONFIRM)
                    }
                    dictationSessionActive = false
                    dictationHasPreview = false
                    dictationController.acknowledgeOutcome()
                }
            }

            is DictationState.Error -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    if (dictationSessionActive) {
                        if (dictationHasPreview && !readOnly) {
                            editorValue = dictationBaseValue
                            updateSource(dictationBaseValue.text)
                        }
                        performHaptic(HapticEffect.REJECT)
                        statusText = ds.message.asString(context)
                        statusIsError = true
                    }
                    dictationSessionActive = false
                    dictationHasPreview = false
                    dictationController.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> {
                if (dictationSessionActive && dictationHasPreview && !readOnly) {
                    editorValue = dictationBaseValue
                    updateSource(dictationBaseValue.text)
                }
                dictationSessionActive = false
                dictationHasPreview = false
            }
        }
    }

    val performUndo: () -> Unit = {
        if (!readOnly) {
            cancelActiveDictation()
            editHistory.undo(editorValue)?.let { restored ->
                editorValue = restored
                updateSource(restored.text)
                historyVersion += 1
            }
        }
    }

    val performRedo: () -> Unit = {
        if (!readOnly) {
            cancelActiveDictation()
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
    val effectiveHasLoadedSource = hasLoadedSource && !missingRestoredDraft
    val isDirty = !readOnly && (
        LslScriptEditorLogic.isDirty(
            hasLoadedSource = effectiveHasLoadedSource,
            loadError = loadError,
            source = source,
            baselineFingerprint = baselineFingerprint,
        ) || experienceController.state.isDirty
        )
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

    LaunchedEffect(runState) {
        if (runState != null) {
            running = runState.running
            scriptTarget = if (runState.target == ScriptTarget.SLUA && !supportsSlua) {
                ScriptTarget.MONO
            } else {
                runState.target
            }
        }
    }

    LaunchedEffect(supportsSlua) {
        if (!supportsSlua && scriptTarget == ScriptTarget.SLUA) {
            scriptTarget = ScriptTarget.MONO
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
        if (missingRestoredDraft) {
            hasLoadedSource = false
            savedDraftToken = null
            missingRestoredDraft = false
        }
        if (!LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = hasLoadedSource, loadAttempt = loadAttempt)) {
            loading = false
            return@LaunchedEffect
        }
        when (loadMode) {
            LslScriptLoadMode.NEW_SCRIPT_TEMPLATE -> {
                val starter = LslScriptEditorLogic.defaultSourceFor(scriptTarget)
                updateSource(starter)
                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(starter)
                editorValue = TextFieldValue(starter)
                editHistory.clear()
                historyVersion += 1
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
                    val rawText = if (loadMode == LslScriptLoadMode.TASK_TRANSFER) {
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
                    val decoded = LslUnprocessedBlockCodec.decode(rawText)
                    val detectedTarget = LslScriptEditorLogic.detectLikelyTarget(
                        source = decoded.unprocessedSource,
                        scriptName = scriptName,
                        supportsSlua = supportsSlua,
                        fallback = scriptTarget,
                    )
                    val text = if (detectedTarget.language == ScriptLanguage.LSL && decoded.hasUnprocessedBlock) {
                        decoded.unprocessedSource
                    } else {
                        rawText
                    }
                    updateSource(text)
                    baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(text)
                    editorValue = TextFieldValue(text)
                    editHistory.clear()
                    historyVersion += 1
                    scriptTarget = detectedTarget
                    hasLoadedSource = true
                    loadError = null
                    statusText = null
                    statusIsError = false
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    val isRlvaBlocked = err is IllegalStateException && !host.session.rlva.canViewScript()
                    val detail = if (isRlvaBlocked) {
                        context.getString(R.string.core_notice_rlva_viewscript_restricted)
                    } else {
                        err.message?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.world_lsl_script_editor_load_error_fallback)
                    }
                    hasLoadedSource = false
                    loadError = detail
                    statusText = if (isRlvaBlocked) {
                        detail
                    } else {
                        context.getString(R.string.world_lsl_script_editor_download_failed, detail)
                    }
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
                editorValue = TextFieldValue(starter)
                editHistory.clear()
                historyVersion += 1
            }
        }
    }
    val filePermissions = ScriptFileTransferLogic.resolvePermissions(
        canShowEditorTools = canShowEditorTools,
        readOnly = readOnly,
        canCopy = canCopy,
        activeTab = activeTab,
        isLslTarget = isLslTarget,
        preprocessorEnabled = preprocConfig.enabled,
        hasPreprocessedOutput = preprocResult?.preprocessedCode != null,
        preprocessorRunning = preprocRunning,
    )

    val openScriptFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || !filePermissions.canLoadFromFile) return@rememberLauncherForActivityResult
        val _ = scope.launch {
            try {
                val (bytes, displayName) = withContext(Dispatchers.IO) {
                    val data = context.contentResolver.openInputStream(uri)?.use { stream ->
                        ScriptFileTransferLogic.readBoundedBytes(stream)
                    }
                    val name = resolveScriptDisplayFileName(context, uri)
                    data to name
                }
                if (bytes == null) {
                    statusText = context.getString(R.string.world_lsl_script_editor_file_load_open_failed)
                    statusIsError = true
                } else {
                    when (val decoded = ScriptFileTransferLogic.decodeImportedScript(bytes)) {
                        is ScriptFileDecodeResult.Success -> {
                            cancelActiveDictation()
                            applyEditorEdit(TextFieldValue(text = decoded.text, selection = TextRange(0)), false)
                            compileErrors = emptyList()
                            compilePreprocessorDiagnostics = emptyList()
                            val label = displayName?.takeIf { it.isNotBlank() }
                                ?: ScriptFileTransferLogic.suggestedExportFileName(
                                    scriptName = scriptName,
                                    language = scriptTarget.language,
                                )
                            statusText = context.getString(R.string.world_lsl_script_editor_file_loaded, label)
                            statusIsError = false
                        }

                        is ScriptFileDecodeResult.Error.TooLarge -> {
                            statusText = context.getString(
                                R.string.world_lsl_script_editor_file_load_too_large,
                                ScriptFileTransferLogic.MAX_SCRIPT_FILE_KIB,
                            )
                            statusIsError = true
                        }

                        ScriptFileDecodeResult.Error.InvalidUtf8 -> {
                            statusText = context.getString(R.string.world_lsl_script_editor_file_load_invalid_utf8)
                            statusIsError = true
                        }

                        ScriptFileDecodeResult.Error.BinaryContent -> {
                            statusText = context.getString(R.string.world_lsl_script_editor_file_load_binary)
                            statusIsError = true
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                statusText = context.getString(
                    R.string.world_lsl_script_editor_file_load_failed,
                    e.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                )
                statusIsError = true
            }
        }
    }

    val saveScriptFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null || !filePermissions.canSaveToFile) return@rememberLauncherForActivityResult
        val exportKind = pendingExportKind
        val fallbackName = pendingExportFileName.ifBlank {
            ScriptFileTransferLogic.suggestedExportFileName(
                scriptName = scriptName,
                language = scriptTarget.language,
                preprocessed = exportKind == ScriptExportKind.PREPROCESSED,
            )
        }
        val _ = scope.launch {
            val exportText = if (exportKind == ScriptExportKind.PREPROCESSED) {
                val resolvedResult = preprocResult ?: try {
                    host.session.preprocessLslScript(
                        source = source,
                        scriptName = scriptName,
                        assetId = assetId,
                        config = preprocConfig,
                    ).also { preprocResult = it }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    statusText = context.getString(
                        R.string.world_lsl_script_editor_file_save_failed,
                        e.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                    )
                    statusIsError = true
                    return@launch
                }
                if (resolvedResult.hasErrors || (resolvedResult.preprocessedCode.isEmpty() && source.isNotEmpty())) {
                    val detail = resolvedResult.errors.firstOrNull()
                        ?.let { formatLslPreprocessorDiagnostic(context, it) }
                        ?: context.getString(R.string.world_lsl_script_editor_file_save_open_failed)
                    statusText = context.getString(
                        R.string.world_lsl_script_editor_file_save_failed,
                        detail,
                    )
                    statusIsError = true
                    return@launch
                }
                resolvedResult.preprocessedCode
            } else {
                source
            }
            val (result, displayName) = withContext(Dispatchers.IO) {
                val writeResult = SafDocumentWriter.writeText(
                    context = context,
                    uri = uri,
                    content = exportText,
                    openErrorMessage = context.getString(R.string.world_lsl_script_editor_file_save_open_failed),
                )
                val name = resolveScriptDisplayFileName(context, uri)
                writeResult to name
            }
            result.fold(
                onSuccess = {
                    val label = displayName?.takeIf { it.isNotBlank() } ?: fallbackName
                    statusText = context.getString(R.string.world_lsl_script_editor_file_saved, label)
                    statusIsError = false
                },
                onFailure = { err ->
                    statusText = context.getString(
                        R.string.world_lsl_script_editor_file_save_failed,
                        err.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                    )
                    statusIsError = true
                },
            )
        }
    }

    val launchOpenScriptFile: () -> Unit = {
        val _ = openScriptFileLauncher.safeLaunch(ScriptFileTransferLogic.OPEN_DOCUMENT_MIME_TYPES) {
            statusText = context.getString(R.string.picker_file_unavailable)
            statusIsError = true
        }
    }

    val requestLoadFromFile: () -> Unit = {
        if (filePermissions.canLoadFromFile) {
            if (isDirty) {
                showLoadOverwriteConfirm = true
            } else {
                launchOpenScriptFile()
            }
        }
    }

    val requestSaveToFile: (ScriptExportKind) -> Unit = { kind ->
        val allowed = when (kind) {
            ScriptExportKind.SOURCE -> filePermissions.canSaveToFile
            ScriptExportKind.PREPROCESSED -> filePermissions.canSavePreprocessed
        }
        if (allowed) {
            val suggested = ScriptFileTransferLogic.suggestedExportFileName(
                scriptName = scriptName,
                language = scriptTarget.language,
                preprocessed = kind == ScriptExportKind.PREPROCESSED,
            )
            pendingExportKind = kind
            pendingExportFileName = suggested
            val _ = saveScriptFileLauncher.safeLaunch(suggested) {
                statusText = context.getString(R.string.picker_file_unavailable)
                statusIsError = true
            }
        }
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
        applyReadingMeasure = false,
        maxHeight = Dp.Unspecified,
        fillMaxHeight = true,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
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
                    overflow = TextOverflow.Ellipsis,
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
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("lsl_unsaved_indicator"),
                )
            }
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
                                        statusText = it
                                        statusIsError = true
                                    },
                                ) {
                                    dispatched = host.session.setScriptRunning(objectId, itemId, next)
                                }
                            ) {
                                if (dispatched) {
                                    running = next
                                } else {
                                    statusText = context.getString(R.string.core_notice_rlva_edit_restricted)
                                    statusIsError = true
                                }
                            }
                        } catch (e: IllegalArgumentException) {
                            statusText = e.message?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.world_build_studio_features_read_only)
                            statusIsError = true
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
                    onSelectTarget = selectScriptTarget,
                )
            }
            if (objectId != null) {
                LslExperienceHeaderChip(
                    state = experienceController.state,
                    cachedSummaries = experienceController.cachedSummaries,
                    onClick = experienceController.onToggleStrip,
                )
            }
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val hostUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            val useCompactBodyScroll = !hostUnifiedScroll && shouldUseCompactScriptEditorBodyScroll(maxHeight)
            Column(
                modifier = if (useCompactBodyScroll) {
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxSize()
                },
            ) {
                if (!isConnected) {
                    SimulatorReconnectingBanner(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        testTag = "lsl_reconnecting_banner",
                    )
                }
                if (objectId != null && !rlvaAllowsEdit) {
                    BuildStudioRlvaEditBlockedBanner(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }

                // Persistent language label strip (WCAG 2.2 SC 3.3.2) + Undo/Redo/Snippets/Find toolbar
                val canUndo = remember(historyVersion) { editHistory.canUndo }
                val canRedo = remember(historyVersion) { editHistory.canRedo }
                val availableSnippets = remember(scriptTarget.language) {
                    LslScriptEditorLogic.snippetsFor(scriptTarget.language)
                }
                val lintErrorCount = remember(lintDiagnostics) {
                    lintDiagnostics.count { it.severity == ScriptLintSeverity.ERROR }
                }
                val lintWarningCount = remember(lintDiagnostics) {
                    lintDiagnostics.count { it.severity == ScriptLintSeverity.WARNING }
                }
                ScriptEditorToolbar(
                    activeLanguageLabel = activeLanguageLabel,
                    canShowEditorTools = canShowEditorTools,
                    readOnly = readOnly || activeTab == LslEditorTab.PREPROCESSED,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    availableSnippets = availableSnippets,
                    showSearchToolbar = showSearchToolbar,
                    lintErrorCount = lintErrorCount,
                    lintWarningCount = lintWarningCount,
                    lintBannerExpanded = showLocalLintBanner && lintDiagnostics.isNotEmpty(),
                    showDictateButton = !readOnly && speechRecognitionAvailable,
                    isDictating = dictationState is DictationState.Listening,
                    onToggleLintBanner = {
                        if (lintDiagnostics.isNotEmpty()) {
                            showLocalLintBanner = !showLocalLintBanner
                        } else {
                            showLocalLintBanner = false
                        }
                    },
                    onToggleDictation = {
                        if (dictationState is DictationState.Listening) {
                            dictationController.stopListening()
                        } else {
                            dictateMicRequester.request()
                        }
                    },
                    onUndo = performUndo,
                    onRedo = performRedo,
                    onInsertSnippet = { snippet ->
                        cancelActiveDictation()
                        applyEditorEdit(LslScriptEditorLogic.insertAtCursor(editorValue, snippet.body), false)
                    },
                    onToggleSearch = { showSearchToolbar = !showSearchToolbar },
                    showPreprocessorControl = canShowEditorTools && isLslTarget,
                    preprocConfig = preprocConfig,
                    preprocStripVisible = showPreprocStrip || activeTab == LslEditorTab.PREPROCESSED,
                    onTogglePreprocStrip = { showPreprocStrip = !showPreprocStrip },
                    onUpdatePreprocConfig = { host.updateLslPreprocessorConfig(it) },
                    canLoadFromFile = filePermissions.canLoadFromFile,
                    canSaveToFile = filePermissions.canSaveToFile,
                    showSavePreprocessed = filePermissions.showSavePreprocessed,
                    canSavePreprocessed = filePermissions.canSavePreprocessed,
                    onLoadFromFile = requestLoadFromFile,
                    onSaveToFile = { requestSaveToFile(ScriptExportKind.SOURCE) },
                    onSavePreprocessedLsl = { requestSaveToFile(ScriptExportKind.PREPROCESSED) },
                )

                val motion = rememberEffectiveLinkpointMotion()
                if (canShowEditorTools && isLslTarget) {
                    LslEditorSegmentedTabs(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                    )
                    AnimatedVisibility(
                        visible = showPreprocStrip || activeTab == LslEditorTab.PREPROCESSED,
                        enter = motion.expandEnterTransition(),
                        exit = motion.shrinkExitTransition(),
                    ) {
                        LslPreprocessorSummaryStrip(
                            config = preprocConfig,
                            resolvedIncludesCount = preprocResult?.resolvedIncludes?.size ?: 0,
                            onUpdateConfig = { host.updateLslPreprocessorConfig(it) },
                        )
                    }
                }

                if (objectId != null) {
                    LslExperienceBindingStrip(
                        state = experienceController.state,
                        cachedSummaries = experienceController.cachedSummaries,
                        readOnly = readOnly,
                        isConnected = isConnected,
                        onToggleUseExperience = experienceController.onToggleUseExperience,
                        onSelectExperience = experienceController.onSelectExperience,
                        onOpenProfile = experienceController.onOpenProfile,
                        onRetryMetadata = experienceController.onRetryMetadata,
                    )
                }

                AnimatedVisibility(
                    visible = showSearchToolbar && canShowEditorTools,
                    enter = motion.expandEnterTransition(),
                    exit = motion.shrinkExitTransition(),
                ) {
                    LslSearchAndReplaceToolbar(
                        host = host,
                        readOnly = readOnly,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { next ->
                            searchQuery = next
                            activeMatchIndex = 0
                            val nextMatches = LslScriptEditorLogic.findMatches(source, next, matchCase)
                            if (nextMatches.isNotEmpty()) {
                                val first = nextMatches.first()
                                scrollToOffset(first.first, first.last + 1)
                            }
                        },
                        matchCase = matchCase,
                        onToggleMatchCase = {
                            matchCase = !matchCase
                            activeMatchIndex = 0
                        },
                        resolvedMatchIndex = resolvedMatchIndex,
                        matchCount = searchMatches.size,
                        onPrevMatch = {
                            val prevIdx = LslScriptEditorLogic.stepMatchIndex(
                                currentIndex = resolvedMatchIndex,
                                matchCount = searchMatches.size,
                                delta = -1,
                            )
                            jumpToMatch(prevIdx)
                        },
                        onNextMatch = {
                            val nextIdx = LslScriptEditorLogic.stepMatchIndex(
                                currentIndex = resolvedMatchIndex,
                                matchCount = searchMatches.size,
                                delta = 1,
                            )
                            jumpToMatch(nextIdx)
                        },
                        showReplaceRow = showReplaceRow,
                        onToggleReplaceRow = { showReplaceRow = !showReplaceRow },
                        onCloseSearch = { showSearchToolbar = false },
                        replaceQuery = replaceQuery,
                        onReplaceQueryChange = { replaceQuery = it },
                        onReplaceCurrent = {
                            cancelActiveDictation()
                            val result = LslScriptEditorLogic.replaceMatch(
                                source = source,
                                matches = searchMatches,
                                activeIndex = resolvedMatchIndex,
                                replacement = replaceQuery,
                            )
                            if (result.replacedCount > 0) {
                                val remaining = LslScriptEditorLogic.findMatches(result.text, searchQuery, matchCase)
                                val nextIdx = if (remaining.isEmpty()) 0 else resolvedMatchIndex.coerceIn(0, remaining.lastIndex)
                                activeMatchIndex = nextIdx
                                applyEditorEdit(
                                    TextFieldValue(
                                        text = result.text,
                                        selection = TextRange(result.cursorOffset.coerceIn(0, result.text.length)),
                                    ),
                                    false,
                                )
                            }
                        },
                        onReplaceAll = {
                            cancelActiveDictation()
                            val result = LslScriptEditorLogic.replaceAll(
                                source = source,
                                query = searchQuery,
                                replacement = replaceQuery,
                                matchCase = matchCase,
                            )
                            if (result.replacedCount > 0) {
                                activeMatchIndex = 0
                                applyEditorEdit(
                                    TextFieldValue(
                                        text = result.text,
                                        selection = TextRange(result.cursorOffset.coerceIn(0, result.text.length)),
                                    ),
                                    false,
                                )
                            }
                        },
                        goToLineInput = goToLineInput,
                        onGoToLineInputChange = { raw ->
                            goToLineInput = raw.filter(Char::isDigit).take(7)
                        },
                        onGoToLine = performGoToLine,
                    )
                }

                // Code editor body with tabular line numbers or non-destructive load recovery
                Box(
                    modifier = (if (useCompactBodyScroll) Modifier.heightIn(min = 160.dp) else Modifier.weight(1f))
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
                                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.sectionSpacing)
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
                                        imageVector = LinkpointIcons.System.Locked,
                                        contentDescription = null,
                                        tint = cs.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_read_only_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.linkpointHeading(),
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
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
                                        .background(cs.themedSubtleContainerTint(ContainerTone.ERROR)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Warning,
                                        contentDescription = null,
                                        tint = cs.error,
                                    )
                                }
                                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_load_error_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .linkpointHeading(),
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                                Text(
                                    text = stringResource(
                                        R.string.world_lsl_script_editor_load_error_body,
                                        currentLoadError.trimEnd('.'),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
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
                                        imageVector = LinkpointIcons.Action.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 6.dp),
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
                                        .then(if (hostUnifiedScroll) Modifier else Modifier.verticalScroll(vScroll))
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
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .fillMaxHeight()
                                            .background(cs.outlineVariant.copy(alpha = 0.4f)),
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
                                        onValueChange = { next ->
                                            if (!readOnly) {
                                                applyEditorEdit(next, true)
                                            } else {
                                                editorValue = next.copy(text = source)
                                            }
                                        },
                                        readOnly = readOnly,
                                        interactionSource = editorInteractionSource,
                                        onTextLayout = { textLayoutResult = it },
                                        textStyle = editorCodeStyle.copy(
                                            color = cs.onSurface,
                                        ),
                                        cursorBrush = SolidColor(cs.primary),
                                        visualTransformation = lslTransformation,
                                        modifier = Modifier
                                            .weight(1f)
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
                }

                // IME-docked assistant bars (signature hint + autocomplete) & symbol accessory bar
                if (canShowEditorTools && !readOnly && activeTab == LslEditorTab.SOURCE) {
                    activeSignatureHint?.let { hint ->
                        ScriptSignatureHintBar(hint = hint)
                    }
                    if (autocompleteSuggestions.isNotEmpty()) {
                        ScriptAutocompleteStrip(
                            suggestions = autocompleteSuggestions,
                            onSelectSuggestion = { item ->
                                val applied = ScriptAssistantEngine.applyCompletion(editorValue.text, item)
                                applyEditorEdit(
                                    TextFieldValue(
                                        text = applied.text,
                                        selection = TextRange(applied.cursorOffset),
                                    ),
                                    false,
                                )
                            },
                        )
                    }
                    ScriptSymbolAccessoryBar(
                        onIndent = {
                            cancelActiveDictation()
                            applyEditorEdit(LslScriptEditorLogic.indentSelection(editorValue), false)
                        },
                        onOutdent = {
                            cancelActiveDictation()
                            applyEditorEdit(LslScriptEditorLogic.outdentSelection(editorValue), false)
                        },
                        onInsertSymbol = { symbol ->
                            cancelActiveDictation()
                            applyEditorEdit(LslScriptEditorLogic.insertAtCursor(editorValue, symbol), false)
                        },
                    )
                }

                val performSimulatorSave: () -> Unit = {
                    cancelActiveDictation()
                    val sourceToSave = source
                    pendingUploadConfirm = false
                    showLocalLintBanner = false
                    saving = true
                    compileErrors = emptyList()
                    compilePreprocessorDiagnostics = emptyList()
                    statusText = context.getString(R.string.world_lsl_script_editor_status_compiling)
                    statusIsError = false
                    scope.launch {
                        try {
                            val selectedExperienceId = experienceController.state.effectiveExperienceId
                            val res = if (objectId != null) {
                                host.session.saveTaskScript(
                                    taskId = objectId,
                                    itemId = itemId,
                                    source = sourceToSave,
                                    target = scriptTarget,
                                    running = running,
                                    scriptName = scriptName,
                                    preprocess = isLslTarget,
                                    preprocessorConfig = preprocConfig,
                                    experienceId = selectedExperienceId,
                                )
                            } else {
                                host.session.saveAgentScript(
                                    itemId = itemId,
                                    source = sourceToSave,
                                    target = scriptTarget,
                                    scriptName = scriptName,
                                    preprocess = isLslTarget,
                                    preprocessorConfig = preprocConfig,
                                )
                            }
                            compileErrors = res.errors
                            compilePreprocessorDiagnostics = res.preprocessorDiagnostics
                            if (res.compiled) {
                                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(sourceToSave)
                                if (objectId != null && experienceController.state.capabilitiesAvailable) {
                                    experienceController.onMarkSaved(selectedExperienceId)
                                }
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
                                val errorCount = if (res.preprocessorDiagnostics.isNotEmpty()) {
                                    res.preprocessorDiagnostics.size
                                } else {
                                    res.errors.size
                                }
                                statusText = context.resources.getQuantityString(
                                    R.plurals.world_lsl_script_editor_status_compile_failed,
                                    errorCount,
                                    errorCount,
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            statusIsError = true
                            statusText = when {
                                err is IllegalStateException && !host.session.rlva.canViewScript() ->
                                    context.getString(R.string.core_notice_rlva_viewscript_restricted)

                                err is IllegalStateException ->
                                    disconnectedMsg

                                else ->
                                    err.message?.takeIf { it.isNotBlank() }
                                        ?: context.getString(R.string.world_lsl_script_editor_status_save_failed)
                            }
                        } finally {
                            saving = false
                        }
                    }
                }

                val formattedCompileErrors = if (compilePreprocessorDiagnostics.isNotEmpty()) {
                    compilePreprocessorDiagnostics.map { formatLslPreprocessorDiagnostic(context, it) }
                } else {
                    compileErrors
                }
                val previewDiagnostics = if (isLslTarget && preprocConfig.enabled && activeTab == LslEditorTab.PREPROCESSED) {
                    preprocResult?.diagnostics.orEmpty().map { formatLslPreprocessorDiagnostic(context, it) }
                } else {
                    emptyList()
                }
                val displayedErrors = if (formattedCompileErrors.isNotEmpty()) formattedCompileErrors else previewDiagnostics
                val showingLocalLint = showLocalLintBanner && lintDiagnostics.isNotEmpty() && displayedErrors.isEmpty()
                val effectiveStatusText = statusText ?: if (!rlvaAllowsViewScript) {
                    stringResource(R.string.core_notice_rlva_viewscript_restricted)
                } else {
                    null
                }
                if (displayedErrors.isNotEmpty() || !effectiveStatusText.isNullOrBlank() || showingLocalLint) {
                    val hasLocalLintError = showingLocalLint && lintDiagnostics.any { it.severity == ScriptLintSeverity.ERROR }
                    val hasErrorStatus = statusIsError || !rlvaAllowsViewScript || displayedErrors.isNotEmpty() || hasLocalLintError
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            // guardrail-allow-fixed-dialog-height: compact LSL compile error and lint status banner above code editor
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .background(
                                when {
                                    hasErrorStatus -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
                                    showingLocalLint -> cs.surfaceContainerHigh
                                    else -> cs.surfaceContainerLow
                                },
                            )
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp)
                            .then(
                                if (hasErrorStatus) {
                                    Modifier.linkpointAssertiveAlert()
                                } else {
                                    Modifier.linkpointPoliteStatus()
                                },
                            )
                            .testTag("lsl_status_banner"),
                    ) {
                        effectiveStatusText?.let { status ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (hasErrorStatus) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.ErrorOutline,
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
                        LslScriptDiagnosticsList(
                            showingLocalLint = showingLocalLint,
                            lintDiagnostics = lintDiagnostics,
                            displayedErrors = displayedErrors,
                            pendingUploadConfirm = pendingUploadConfirm,
                            readOnly = readOnly,
                            isConnected = isConnected,
                            canSave = canSave,
                            source = source,
                            onPerformSimulatorSave = performSimulatorSave,
                            onJumpToOffset = { offset ->
                                activeTab = LslEditorTab.SOURCE
                                scrollToOffset(offset, offset)
                            },
                            onApplyQuickFix = { diag ->
                                val quickFix = diag.quickFix ?: return@LslScriptDiagnosticsList
                                val patched = LslScriptEditorLogic.applyQuickFix(editorValue, quickFix)
                                    ?: return@LslScriptDiagnosticsList
                                activeTab = LslEditorTab.SOURCE
                                cancelActiveDictation()
                                applyEditorEdit(patched, false)
                            },
                        )
                    }
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                ThemedFlowActionRow(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                ) {
                    if (objectId != null) {
                        ThemedButton(
                            enabled = isConnected && canControlScript,
                            onClick = {
                                if (!canControlScript) return@ThemedButton
                                try {
                                    var dispatched = false
                                    if (runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = {
                                                statusText = it
                                                statusIsError = true
                                            },
                                        ) {
                                            dispatched = host.session.resetScript(objectId, itemId)
                                        }
                                    ) {
                                        if (dispatched) {
                                            statusText = context.getString(R.string.world_lsl_script_editor_status_reset_sent)
                                            statusIsError = false
                                        } else {
                                            statusText = context.getString(R.string.core_notice_rlva_edit_restricted)
                                            statusIsError = true
                                        }
                                    }
                                } catch (e: IllegalArgumentException) {
                                    statusText = e.message?.takeIf { it.isNotBlank() }
                                        ?: context.getString(R.string.world_build_studio_features_read_only)
                                    statusIsError = true
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_reset_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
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
                                cancelActiveDictation()
                                val currentDiagnostics = ScriptOfflineLinter.lint(source, scriptTarget.language)
                                lintDiagnostics = currentDiagnostics
                                if (currentDiagnostics.any { it.severity == ScriptLintSeverity.ERROR }) {
                                    compileErrors = emptyList()
                                    compilePreprocessorDiagnostics = emptyList()
                                    statusText = null
                                    statusIsError = false
                                    showLocalLintBanner = true
                                    pendingUploadConfirm = true
                                    return@ThemedButton
                                }
                                performSimulatorSave()
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_save_compile_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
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
    }

    LslScriptEditorConfirmDialogs(
        scriptName = scriptName,
        showDiscardConfirm = showDiscardConfirm,
        onConfirmDiscard = {
            showDiscardConfirm = false
            host.scriptEditorDrafts.remove(itemId)
            onDismiss()
        },
        onDismissDiscard = { showDiscardConfirm = false },
        showLoadOverwriteConfirm = showLoadOverwriteConfirm,
        onConfirmLoadOverwrite = {
            showLoadOverwriteConfirm = false
            launchOpenScriptFile()
        },
        onDismissLoadOverwrite = { showLoadOverwriteConfirm = false },
    )

    LslExperienceProfileSheet(
        host = host,
        experienceId = experienceController.profileExperienceId,
        state = experienceController.state,
        onDismiss = experienceController.onDismissProfile,
    )
}
