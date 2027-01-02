package app.linkpoint.viewer.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.lsl.LslUnprocessedBlockCodec
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.script.ScriptDictationFormatter
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptOfflineLinter
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

class LslScriptDictationBindings(
    val speechRecognitionAvailable: Boolean,
    val isDictating: Boolean,
    val hasActiveDictation: () -> Boolean,
    val cancelActiveDictation: () -> Unit,
    val onToggleDictation: () -> Unit,
)

@Composable
fun rememberLslScriptDictationBindings(
    host: ViewerHost,
    itemId: UUID,
    readOnly: Boolean,
    scriptTarget: ScriptTarget,
    editorValueProvider: () -> TextFieldValue,
    onEditorValueChange: (TextFieldValue) -> Unit,
    updateSource: (String) -> Unit,
    editHistory: ScriptEditHistory,
    onHistoryMutated: () -> Unit,
    onClearPendingUploadConfirm: () -> Unit,
    statusIsErrorProvider: () -> Boolean,
    onStatusChange: (text: String?, isError: Boolean) -> Unit,
): LslScriptDictationBindings {
    val context = LocalContext.current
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
    val micPermissionDeniedMsg = stringResource(UiComponentsR.string.world_world_chat_bar_dictate_permission_denied)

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
        if (readOnly) return
        dictationBaseValue = editorValueProvider()
        dictationHasPreview = false
        dictationSessionActive = true
        performHaptic(HapticEffect.TOGGLE_ON)
        dictationController.startListening()
    }

    val dictateMicRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
        onGranted = { startScriptDictation() },
        onDenied = { onStatusChange(micPermissionDeniedMsg, true) },
    )

    val hasActiveDictation: () -> Boolean = {
        dictationSessionActive || dictationState is DictationState.Listening || dictationHasPreview
    }

    val cancelActiveDictation: () -> Unit = {
        if (hasActiveDictation()) {
            dictationSessionActive = false
            dictationController.cancel()
            if (dictationHasPreview && !readOnly) {
                onEditorValueChange(dictationBaseValue)
                updateSource(dictationBaseValue.text)
            }
            dictationHasPreview = false
            if (!statusIsErrorProvider()) {
                onStatusChange(null, false)
            }
        }
    }

    LaunchedEffect(readOnly) {
        if (readOnly && hasActiveDictation()) {
            dictationSessionActive = false
            dictationController.cancel()
            if (dictationHasPreview) {
                onEditorValueChange(dictationBaseValue)
                updateSource(dictationBaseValue.text)
            }
            dictationHasPreview = false
            if (!statusIsErrorProvider()) {
                onStatusChange(null, false)
            }
        }
    }

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                if (!dictationSessionActive) return@LaunchedEffect
                onStatusChange(
                    if (ds.voiceMicTemporarilyMuted) {
                        context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_dictate_listening_muted)
                    } else {
                        context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_dictate_listening)
                    },
                    false,
                )
                if (ds.partialText.isNotEmpty() && !readOnly) {
                    val preview = formatAndInsertDictation(dictationBaseValue, ds.partialText)
                    dictationHasPreview = true
                    onEditorValueChange(preview)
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
                            onHistoryMutated()
                            onClearPendingUploadConfirm()
                        }
                        onEditorValueChange(finalValue)
                        updateSource(finalValue.text)
                        onStatusChange(null, false)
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
                            onEditorValueChange(dictationBaseValue)
                            updateSource(dictationBaseValue.text)
                        }
                        performHaptic(HapticEffect.REJECT)
                        onStatusChange(ds.message.asString(context), true)
                    }
                    dictationSessionActive = false
                    dictationHasPreview = false
                    dictationController.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> {
                if (dictationSessionActive && dictationHasPreview && !readOnly) {
                    onEditorValueChange(dictationBaseValue)
                    updateSource(dictationBaseValue.text)
                }
                dictationSessionActive = false
                dictationHasPreview = false
            }
        }
    }

    return LslScriptDictationBindings(
        speechRecognitionAvailable = speechRecognitionAvailable,
        isDictating = dictationState is DictationState.Listening,
        hasActiveDictation = hasActiveDictation,
        cancelActiveDictation = cancelActiveDictation,
        onToggleDictation = {
            if (dictationState is DictationState.Listening) {
                dictationController.stopListening()
            } else if (!readOnly) {
                dictateMicRequester.request()
            }
        },
    )
}

@Composable
fun LslScriptLoadAndAnalysisEffects(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    assetId: UUID?,
    ownerId: UUID?,
    scriptName: String,
    loadMode: LslScriptLoadMode,
    loadAttempt: Int,
    source: String,
    scriptTarget: ScriptTarget,
    supportsSlua: Boolean,
    runState: ScriptRunStatus?,
    isLslTarget: Boolean,
    activeTab: LslEditorTab,
    preprocConfig: LslPreprocessorConfig,
    canShowEditorTools: Boolean,
    hasLoadedSourceProvider: () -> Boolean,
    missingRestoredDraftProvider: () -> Boolean,
    editHistory: ScriptEditHistory,
    updateSource: (String) -> Unit,
    onResetPreprocForNonLsl: () -> Unit,
    onPreprocResultChange: (LslPreprocessorResult?) -> Unit,
    onPreprocRunningChange: (Boolean) -> Unit,
    onLintDiagnosticsChange: (List<ScriptLintDiagnostic>) -> Unit,
    onClearPendingUploadConfirm: () -> Unit,
    onRunningChange: (Boolean) -> Unit,
    onScriptTargetChange: (ScriptTarget) -> Unit,
    onBaselineFingerprintChange: (String) -> Unit,
    onBaselineSourceChange: (String) -> Unit = {},
    onEditorValueChange: (TextFieldValue) -> Unit,
    onHistoryMutated: () -> Unit,
    onHasLoadedSourceChange: (Boolean) -> Unit,
    onClearSavedDraftToken: () -> Unit,
    onClearMissingRestoredDraft: () -> Unit,
    onLoadErrorChange: (String?) -> Unit,
    onLoadingChange: (Boolean) -> Unit,
    onStatusChange: (text: String?, isError: Boolean) -> Unit,
) {
    val context = LocalContext.current

    LaunchedEffect(isLslTarget) {
        if (!isLslTarget) {
            onResetPreprocForNonLsl()
        }
    }

    LaunchedEffect(source, preprocConfig, isLslTarget, activeTab, canShowEditorTools) {
        if (!canShowEditorTools || !isLslTarget) {
            onPreprocResultChange(null)
            onPreprocRunningChange(false)
            return@LaunchedEffect
        }
        if (activeTab != LslEditorTab.PREPROCESSED && !preprocConfig.enabled) {
            onPreprocRunningChange(false)
            return@LaunchedEffect
        }
        onPreprocRunningChange(true)
        try {
            onPreprocResultChange(
                host.session.preprocessLslScript(
                    source = source,
                    scriptName = scriptName,
                    assetId = assetId,
                    config = preprocConfig,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            onPreprocRunningChange(false)
        }
    }

    LaunchedEffect(source, scriptTarget.language, canShowEditorTools) {
        if (!canShowEditorTools) {
            onLintDiagnosticsChange(emptyList())
            onClearPendingUploadConfirm()
            return@LaunchedEffect
        }
        delay(250L)
        val diagnostics = withContext(Dispatchers.Default) {
            ScriptOfflineLinter.lint(source, scriptTarget.language)
        }
        onLintDiagnosticsChange(diagnostics)
        if (diagnostics.none { it.severity == ScriptLintSeverity.ERROR }) {
            onClearPendingUploadConfirm()
        }
    }

    LaunchedEffect(runState) {
        if (runState != null) {
            onRunningChange(runState.running)
            onScriptTargetChange(
                if (runState.target == ScriptTarget.SLUA && !supportsSlua) {
                    ScriptTarget.MONO
                } else {
                    runState.target
                },
            )
        }
    }

    LaunchedEffect(supportsSlua) {
        if (!supportsSlua && scriptTarget == ScriptTarget.SLUA) {
            onScriptTargetChange(ScriptTarget.MONO)
        }
    }

    LaunchedEffect(itemId, assetId, objectId, loadMode, loadAttempt) {
        if (objectId != null) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.queryScriptRunning(objectId, itemId)
            }
        }
        if (loadMode == LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY) {
            onHasLoadedSourceChange(false)
            onLoadErrorChange(null)
            onStatusChange(null, false)
            onLoadingChange(false)
            return@LaunchedEffect
        }
        if (missingRestoredDraftProvider()) {
            onHasLoadedSourceChange(false)
            onClearSavedDraftToken()
            onClearMissingRestoredDraft()
        }
        if (!LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = hasLoadedSourceProvider(), loadAttempt = loadAttempt)) {
            onLoadingChange(false)
            return@LaunchedEffect
        }
        when (loadMode) {
            LslScriptLoadMode.NEW_SCRIPT_TEMPLATE -> {
                val starter = LslScriptEditorLogic.defaultSourceFor(scriptTarget)
                updateSource(starter)
                onBaselineFingerprintChange(LslScriptEditorLogic.sourceFingerprint(starter))
                onBaselineSourceChange(starter)
                onEditorValueChange(TextFieldValue(starter))
                editHistory.clear()
                onHistoryMutated()
                onHasLoadedSourceChange(true)
                onLoadErrorChange(null)
                onStatusChange(null, false)
                onLoadingChange(false)
            }

            LslScriptLoadMode.MISSING_ASSET_ERROR -> {
                val detail = context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_missing_asset_error)
                onHasLoadedSourceChange(false)
                onLoadErrorChange(detail)
                onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_download_failed, detail), true)
                onLoadingChange(false)
            }

            LslScriptLoadMode.VIEWER_ASSET,
            LslScriptLoadMode.TASK_TRANSFER,
            -> {
                onLoadingChange(true)
                onLoadErrorChange(null)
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
                    onBaselineFingerprintChange(LslScriptEditorLogic.sourceFingerprint(text))
                    onBaselineSourceChange(text)
                    onEditorValueChange(TextFieldValue(text))
                    editHistory.clear()
                    onHistoryMutated()
                    onScriptTargetChange(detectedTarget)
                    onHasLoadedSourceChange(true)
                    onLoadErrorChange(null)
                    onStatusChange(null, false)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    val isRlvaBlocked = err is IllegalStateException && !host.session.rlva.canViewScript()
                    val detail = if (isRlvaBlocked) {
                        context.getString(UiComponentsR.string.core_notice_rlva_viewscript_restricted)
                    } else {
                        err.toUserFacingError(
                            context,
                            fallbackResId = FeatureWorldToolsR.string.world_lsl_script_editor_load_error_fallback,
                            logTag = "LslScriptEditorStateEffects",
                        )
                    }
                    onHasLoadedSourceChange(false)
                    onLoadErrorChange(detail)
                    onStatusChange(
                        if (isRlvaBlocked) {
                            detail
                        } else {
                            context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_download_failed, detail)
                        },
                        true,
                    )
                } finally {
                    onLoadingChange(false)
                }
            }

            LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY -> {
                onLoadingChange(false)
            }
        }
    }
}

class LslScriptFileTransferActions(
    val permissions: ScriptFilePermissions,
    val launchOpenScriptFile: () -> Unit,
    val requestLoadFromFile: () -> Unit,
    val requestSaveToFile: (ScriptExportKind) -> Unit,
)

@Composable
fun rememberLslScriptFileTransferActions(
    host: ViewerHost,
    scope: CoroutineScope,
    assetId: UUID?,
    scriptName: String,
    scriptTarget: ScriptTarget,
    sourceProvider: () -> String,
    isDirty: Boolean,
    canShowEditorTools: Boolean,
    readOnly: Boolean,
    canCopy: Boolean,
    activeTab: LslEditorTab,
    isLslTarget: Boolean,
    preprocConfig: LslPreprocessorConfig,
    preprocResult: LslPreprocessorResult?,
    onPreprocResultChange: (LslPreprocessorResult) -> Unit,
    preprocRunning: Boolean,
    pendingExportKindProvider: () -> ScriptExportKind,
    onPendingExportKindChange: (ScriptExportKind) -> Unit,
    pendingExportFileNameProvider: () -> String,
    onPendingExportFileNameChange: (String) -> Unit,
    cancelActiveDictation: () -> Unit,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    onClearCompileErrors: () -> Unit,
    onShowLoadOverwriteConfirm: () -> Unit,
    onStatusChange: (text: String?, isError: Boolean) -> Unit,
): LslScriptFileTransferActions {
    val context = LocalContext.current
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
                    onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_load_open_failed), true)
                } else {
                    when (val decoded = ScriptFileTransferLogic.decodeImportedScript(bytes)) {
                        is ScriptFileDecodeResult.Success -> {
                            cancelActiveDictation()
                            applyEditorEdit(TextFieldValue(text = decoded.text, selection = TextRange(0)), false)
                            onClearCompileErrors()
                            val label = displayName?.takeIf { it.isNotBlank() }
                                ?: ScriptFileTransferLogic.suggestedExportFileName(
                                    scriptName = scriptName,
                                    language = scriptTarget.language,
                                )
                            onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_loaded, label), false)
                        }

                        is ScriptFileDecodeResult.Error.TooLarge -> {
                            onStatusChange(
                                context.getString(
                                    FeatureWorldToolsR.string.world_lsl_script_editor_file_load_too_large,
                                    ScriptFileTransferLogic.MAX_SCRIPT_FILE_KIB,
                                ),
                                true,
                            )
                        }

                        ScriptFileDecodeResult.Error.InvalidUtf8 -> {
                            onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_load_invalid_utf8), true)
                        }

                        ScriptFileDecodeResult.Error.BinaryContent -> {
                            onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_load_binary), true)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                onStatusChange(
                    context.getString(
                        FeatureWorldToolsR.string.world_lsl_script_editor_file_load_failed,
                        e.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                    ),
                    true,
                )
            }
        }
    }

    val saveScriptFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null || !filePermissions.canSaveToFile) return@rememberLauncherForActivityResult
        val exportKind = pendingExportKindProvider()
        val fallbackName = pendingExportFileNameProvider().ifBlank {
            ScriptFileTransferLogic.suggestedExportFileName(
                scriptName = scriptName,
                language = scriptTarget.language,
                preprocessed = exportKind == ScriptExportKind.PREPROCESSED,
            )
        }
        val _ = scope.launch {
            val currentSource = sourceProvider()
            val exportText = if (exportKind == ScriptExportKind.PREPROCESSED) {
                val resolvedResult = preprocResult ?: try {
                    host.session.preprocessLslScript(
                        source = currentSource,
                        scriptName = scriptName,
                        assetId = assetId,
                        config = preprocConfig,
                    ).also(onPreprocResultChange)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    onStatusChange(
                        context.getString(
                            FeatureWorldToolsR.string.world_lsl_script_editor_file_save_failed,
                            e.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                        ),
                        true,
                    )
                    return@launch
                }
                if (resolvedResult.hasErrors || (resolvedResult.preprocessedCode.isEmpty() && currentSource.isNotEmpty())) {
                    val detail = resolvedResult.errors.firstOrNull()
                        ?.let { formatLslPreprocessorDiagnostic(context, it) }
                        ?: context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_save_open_failed)
                    onStatusChange(
                        context.getString(
                            FeatureWorldToolsR.string.world_lsl_script_editor_file_save_failed,
                            detail,
                        ),
                        true,
                    )
                    return@launch
                }
                resolvedResult.preprocessedCode
            } else {
                currentSource
            }
            val (result, displayName) = withContext(Dispatchers.IO) {
                val writeResult = SafDocumentWriter.writeText(
                    context = context,
                    uri = uri,
                    content = exportText,
                    openErrorMessage = context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_save_open_failed),
                )
                val name = resolveScriptDisplayFileName(context, uri)
                writeResult to name
            }
            result.fold(
                onSuccess = {
                    val label = displayName?.takeIf { it.isNotBlank() } ?: fallbackName
                    onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_file_saved, label), false)
                },
                onFailure = { err ->
                    onStatusChange(
                        context.getString(
                            FeatureWorldToolsR.string.world_lsl_script_editor_file_save_failed,
                            err.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                        ),
                        true,
                    )
                },
            )
        }
    }

    val launchOpenScriptFile: () -> Unit = {
        if (filePermissions.canLoadFromFile) {
            val _ = openScriptFileLauncher.safeLaunch(ScriptFileTransferLogic.OPEN_DOCUMENT_MIME_TYPES) {
                onStatusChange(context.getString(FeatureWorldToolsR.string.picker_file_unavailable), true)
            }
        }
    }

    val requestLoadFromFile: () -> Unit = {
        if (filePermissions.canLoadFromFile) {
            if (isDirty) {
                onShowLoadOverwriteConfirm()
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
            onPendingExportKindChange(kind)
            onPendingExportFileNameChange(suggested)
            val _ = saveScriptFileLauncher.safeLaunch(suggested) {
                onStatusChange(context.getString(FeatureWorldToolsR.string.picker_file_unavailable), true)
            }
        }
    }

    return LslScriptFileTransferActions(
        permissions = filePermissions,
        launchOpenScriptFile = launchOpenScriptFile,
        requestLoadFromFile = requestLoadFromFile,
        requestSaveToFile = requestSaveToFile,
    )
}

suspend fun executeLslSimulatorSave(
    context: Context,
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    scriptName: String,
    sourceToSave: String,
    scriptTarget: ScriptTarget,
    running: Boolean,
    isTaskScript: Boolean,
    isLslTarget: Boolean,
    preprocConfig: LslPreprocessorConfig,
    experienceController: TaskScriptExperienceController,
    disconnectedMsg: String,
    onCompileResults: (errors: List<String>, preprocessorDiagnostics: List<LslPreprocessorDiagnostic>) -> Unit,
    onBaselineFingerprintChange: (String) -> Unit,
    onBaselineSourceChange: (String) -> Unit = {},
    recordRevision: (suspend (source: String, kind: ScriptRevisionKind, outcome: ScriptCompileOutcome, errorCount: Int) -> Unit)? = null,
    onStatusChange: (text: String?, isError: Boolean) -> Unit,
    onSavingFinished: () -> Unit,
) {
    try {
        recordRevision?.invoke(sourceToSave, ScriptRevisionKind.PRE_SAVE, ScriptCompileOutcome.NONE, 0)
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
        onCompileResults(res.errors, res.preprocessorDiagnostics)
        if (res.compiled) {
            onBaselineFingerprintChange(LslScriptEditorLogic.sourceFingerprint(sourceToSave))
            onBaselineSourceChange(sourceToSave)
            recordRevision?.invoke(sourceToSave, ScriptRevisionKind.POST_COMPILE, ScriptCompileOutcome.SUCCESS, 0)
            if (objectId != null && experienceController.state.capabilitiesAvailable) {
                experienceController.onMarkSaved(selectedExperienceId)
            }
            onStatusChange(
                when {
                    isTaskScript && res.running ->
                        context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_status_compiled_running)

                    isTaskScript ->
                        context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_status_compiled_stopped)

                    else ->
                        context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_status_compiled_inventory)
                },
                false,
            )
        } else {
            val errorCount = if (res.preprocessorDiagnostics.isNotEmpty()) {
                res.preprocessorDiagnostics.size
            } else {
                res.errors.size
            }
            recordRevision?.invoke(sourceToSave, ScriptRevisionKind.POST_COMPILE, ScriptCompileOutcome.FAILURE, errorCount)
            onStatusChange(
                context.resources.getQuantityString(
                    FeatureWorldToolsR.plurals.world_lsl_script_editor_status_compile_failed,
                    errorCount,
                    errorCount,
                ),
                true,
            )
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        onStatusChange(
            when {
                err is IllegalStateException && !host.session.rlva.canViewScript() ->
                    context.getString(UiComponentsR.string.core_notice_rlva_viewscript_restricted)

                err is IllegalStateException ->
                    disconnectedMsg

                else ->
                    err.toUserFacingError(
                        context,
                        fallbackResId = FeatureWorldToolsR.string.world_lsl_script_editor_status_save_failed,
                        logTag = "LslScriptEditorStateEffects",
                    )
            },
            true,
        )
    } finally {
        onSavingFinished()
    }
}
