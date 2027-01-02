package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.script.ScriptAssistantEngine
import app.linkpoint.core.script.ScriptCompletionItem
import app.linkpoint.core.script.ScriptEditorTypography
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptOfflineLinter
import app.linkpoint.core.script.ScriptSignatureHint
import app.linkpoint.core.script.ScriptWikiHelpLinks
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun LslScriptEditorHeaderBadges(
    readOnly: Boolean,
    isDirty: Boolean,
) {
    val cs = MaterialTheme.colorScheme

    if (readOnly) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_read_only_badge),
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
            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_unsaved_changes),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("lsl_unsaved_indicator"),
        )
    }
}

@Composable
fun LslScriptEditorTopStrips(
    host: ViewerHost,
    objectId: UUID?,
    isConnected: Boolean,
    rlvaAllowsEdit: Boolean,
    activeLanguageLabel: String,
    scriptTarget: ScriptTarget,
    canShowEditorTools: Boolean,
    readOnly: Boolean,
    activeTab: LslEditorTab,
    onSelectTab: (LslEditorTab) -> Unit,
    isLslTarget: Boolean,
    editHistory: ScriptEditHistory,
    historyVersion: Int,
    lintDiagnostics: List<ScriptLintDiagnostic>,
    showLocalLintBanner: Boolean,
    onShowLocalLintBannerChange: (Boolean) -> Unit,
    dictationBindings: LslScriptDictationBindings,
    performUndo: () -> Unit,
    performRedo: () -> Unit,
    editorValue: TextFieldValue,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    preprocConfig: LslPreprocessorConfig,
    preprocResult: LslPreprocessorResult?,
    showPreprocStrip: Boolean,
    onTogglePreprocStrip: () -> Unit,
    fileTransferActions: LslScriptFileTransferActions,
    experienceController: TaskScriptExperienceController,
    source: String,
    showSearchToolbar: Boolean,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    searchFocusRequestToken: Int = 0,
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
    showHistoryControl: Boolean = false,
    onOpenHistory: () -> Unit = {},
    editorFontSizeSp: Int = ScriptEditorTypography.DEFAULT_FONT_SIZE_SP,
    onStatusChange: (String?, Boolean) -> Unit = { _, _ -> },
    recoveredDraftTimestampMs: Long? = null,
    onRestoreRecoveredDraft: () -> Unit = {},
    onCompareRecoveredDraft: () -> Unit = {},
    onDismissRecoveredDraft: () -> Unit = {},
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
    val context = LocalContext.current
    var showFontSizeStrip by rememberSaveable { mutableStateOf(false) }
    val activeCursorOffset = editorValue.selection.end.coerceIn(0, editorValue.text.length)
    val detectedHelpSymbol = remember(editorValue.text, activeCursorOffset, scriptTarget.language, canShowEditorTools) {
        if (!canShowEditorTools) {
            null
        } else {
            ScriptAssistantEngine.identifierAtCursor(editorValue.text, activeCursorOffset, scriptTarget.language)
        }
    }
    val openScriptWikiHelp: (String) -> Unit = { url ->
        if (!launchScriptWikiUrl(context, url)) {
            onStatusChange(
                context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_help_browser_unavailable),
                true,
            )
        }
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
        showDictateButton = !readOnly && dictationBindings.speechRecognitionAvailable,
        isDictating = dictationBindings.isDictating,
        onToggleLintBanner = {
            if (lintDiagnostics.isNotEmpty()) {
                onShowLocalLintBannerChange(!showLocalLintBanner)
            } else {
                onShowLocalLintBannerChange(false)
            }
        },
        onToggleDictation = dictationBindings.onToggleDictation,
        onUndo = performUndo,
        onRedo = performRedo,
        onInsertSnippet = { snippet ->
            dictationBindings.cancelActiveDictation()
            applyEditorEdit(LslScriptEditorLogic.insertAtCursor(editorValue, snippet.body), false)
        },
        onToggleSearch = { if (showSearchToolbar) onCloseSearch() else onOpenSearch() },
        showPreprocessorControl = canShowEditorTools && isLslTarget,
        preprocConfig = preprocConfig,
        preprocStripVisible = showPreprocStrip || activeTab == LslEditorTab.PREPROCESSED,
        onTogglePreprocStrip = onTogglePreprocStrip,
        onUpdatePreprocConfig = { host.updateLslPreprocessorConfig(it) },
        canLoadFromFile = fileTransferActions.permissions.canLoadFromFile,
        canSaveToFile = fileTransferActions.permissions.canSaveToFile,
        showSavePreprocessed = fileTransferActions.permissions.showSavePreprocessed,
        canSavePreprocessed = fileTransferActions.permissions.canSavePreprocessed,
        onLoadFromFile = fileTransferActions.requestLoadFromFile,
        onSaveToFile = { fileTransferActions.requestSaveToFile(ScriptExportKind.SOURCE) },
        onSavePreprocessedLsl = { fileTransferActions.requestSaveToFile(ScriptExportKind.PREPROCESSED) },
        showHistoryControl = showHistoryControl,
        onOpenHistory = onOpenHistory,
        showFontSizeStrip = showFontSizeStrip,
        onToggleFontSizeStrip = { showFontSizeStrip = !showFontSizeStrip },
        detectedHelpSymbol = detectedHelpSymbol,
        onOpenKeywordHelp = { openScriptWikiHelp(ScriptWikiHelpLinks.keywordHelpUrl(detectedHelpSymbol)) },
        onOpenLslPortalHelp = { openScriptWikiHelp(ScriptWikiHelpLinks.LSL_PORTAL_URL) },
        onOpenScriptLibrary = { openScriptWikiHelp(ScriptWikiHelpLinks.SCRIPT_LIBRARY_URL) },
    )

    val motion = rememberEffectiveLinkpointMotion()
    AnimatedVisibility(
        visible = showFontSizeStrip && canShowEditorTools,
        enter = motion.expandEnterTransition(),
        exit = motion.shrinkExitTransition(),
    ) {
        LslEditorFontSizeStrip(
            fontSizeSp = editorFontSizeSp,
            onDecrease = { host.setScriptEditorFontSizeSp(editorFontSizeSp - ScriptEditorTypography.FONT_SIZE_STEP_SP) },
            onIncrease = { host.setScriptEditorFontSizeSp(editorFontSizeSp + ScriptEditorTypography.FONT_SIZE_STEP_SP) },
            onReset = { host.setScriptEditorFontSizeSp(ScriptEditorTypography.DEFAULT_FONT_SIZE_SP) },
        )
    }

    if (recoveredDraftTimestampMs != null) {
        LslRecoveredDraftBanner(
            timestampMs = recoveredDraftTimestampMs,
            onRestore = onRestoreRecoveredDraft,
            onCompare = onCompareRecoveredDraft,
            onDismiss = onDismissRecoveredDraft,
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
        )
    }

    if (canShowEditorTools && isLslTarget) {
        LslEditorSegmentedTabs(
            activeTab = activeTab,
            onSelectTab = onSelectTab,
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
                onSearchQueryChange(next)
                onActiveMatchIndexChange(0)
                val nextMatches = LslScriptEditorLogic.findMatches(source, next, matchCase)
                if (nextMatches.isNotEmpty()) {
                    val first = nextMatches.first()
                    scrollToOffset(first.first, first.last + 1)
                }
            },
            matchCase = matchCase,
            onToggleMatchCase = {
                onToggleMatchCase()
                onActiveMatchIndexChange(0)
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
            onToggleReplaceRow = onToggleReplaceRow,
            onCloseSearch = onCloseSearch,
            findFocusRequestToken = searchFocusRequestToken,
            replaceQuery = replaceQuery,
            onReplaceQueryChange = onReplaceQueryChange,
            onReplaceCurrent = {
                dictationBindings.cancelActiveDictation()
                val result = LslScriptEditorLogic.replaceMatch(
                    source = source,
                    matches = searchMatches,
                    activeIndex = resolvedMatchIndex,
                    replacement = replaceQuery,
                )
                if (result.replacedCount > 0) {
                    val remaining = LslScriptEditorLogic.findMatches(result.text, searchQuery, matchCase)
                    val nextIdx = if (remaining.isEmpty()) 0 else resolvedMatchIndex.coerceIn(0, remaining.lastIndex)
                    onActiveMatchIndexChange(nextIdx)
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
                dictationBindings.cancelActiveDictation()
                val result = LslScriptEditorLogic.replaceAll(
                    source = source,
                    query = searchQuery,
                    replacement = replaceQuery,
                    matchCase = matchCase,
                )
                if (result.replacedCount > 0) {
                    onActiveMatchIndexChange(0)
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
                onGoToLineInputChange(raw.filter(Char::isDigit).take(7))
            },
            onGoToLine = performGoToLine,
        )
    }
}

@Composable
fun LslScriptEditorAssistantBars(
    activeSignatureHint: ScriptSignatureHint?,
    autocompleteSuggestions: List<ScriptCompletionItem>,
    editorValue: TextFieldValue,
    cancelActiveDictation: () -> Unit,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
) {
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

@Composable
fun LslScriptEditorStatusBanner(
    context: Context,
    compilePreprocessorDiagnostics: List<LslPreprocessorDiagnostic>,
    compileErrors: List<String>,
    isLslTarget: Boolean,
    preprocConfig: LslPreprocessorConfig,
    activeTab: LslEditorTab,
    preprocResult: LslPreprocessorResult?,
    showLocalLintBanner: Boolean,
    lintDiagnostics: List<ScriptLintDiagnostic>,
    statusText: String?,
    statusIsError: Boolean,
    rlvaAllowsViewScript: Boolean,
    pendingUploadConfirm: Boolean,
    readOnly: Boolean,
    isConnected: Boolean,
    canSave: Boolean,
    source: String,
    editorValue: TextFieldValue,
    onPerformSimulatorSave: () -> Unit,
    onSelectSourceTab: () -> Unit,
    scrollToOffset: (Int, Int) -> Unit,
    cancelActiveDictation: () -> Unit,
    applyEditorEdit: (TextFieldValue, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    sidePane: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current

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
    val showingLocalLint = (showLocalLintBanner || sidePane) && lintDiagnostics.isNotEmpty() && displayedErrors.isEmpty()
    val effectiveStatusText = statusText ?: if (!rlvaAllowsViewScript) {
        stringResource(UiComponentsR.string.core_notice_rlva_viewscript_restricted)
    } else {
        null
    }
    val hasActiveContent = displayedErrors.isNotEmpty() || !effectiveStatusText.isNullOrBlank() || showingLocalLint
    if (sidePane || hasActiveContent) {
        val hasLocalLintError = showingLocalLint && lintDiagnostics.any { it.severity == ScriptLintSeverity.ERROR }
        val hasErrorStatus = statusIsError || !rlvaAllowsViewScript || displayedErrors.isNotEmpty() || hasLocalLintError
        if (!sidePane) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }
        val sizingModifier = if (sidePane) {
            modifier
        } else {
            modifier
                .fillMaxWidth()
                // guardrail-allow-fixed-dialog-height: compact LSL compile error and lint status banner above code editor
                .heightIn(max = 220.dp)
        }
        Column(
            modifier = sizingModifier
                .verticalScroll(rememberScrollState())
                .background(
                    when {
                        hasErrorStatus -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
                        showingLocalLint -> cs.surfaceContainerHigh
                        else -> cs.surfaceContainerLow
                    },
                )
                .padding(
                    horizontal = density.screenPadding,
                    vertical = if (sidePane) density.listSpacing else LocalLinkpointDensity.current.compactSpacing,
                )
                .then(
                    when {
                        hasErrorStatus -> Modifier.linkpointAssertiveAlert()
                        hasActiveContent -> Modifier.linkpointPoliteStatus()
                        else -> Modifier
                    },
                )
                .testTag("lsl_status_banner"),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            if (!hasActiveContent) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.testTag("lsl_status_idle_state"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = lp.ok,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lint_badge_clean),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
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
                    onPerformSimulatorSave = onPerformSimulatorSave,
                    onJumpToOffset = { offset ->
                        onSelectSourceTab()
                        scrollToOffset(offset, offset)
                    },
                    onApplyQuickFix = { diag ->
                        val quickFix = diag.quickFix ?: return@LslScriptDiagnosticsList
                        val patched = LslScriptEditorLogic.applyQuickFix(editorValue, quickFix)
                            ?: return@LslScriptDiagnosticsList
                        onSelectSourceTab()
                        cancelActiveDictation()
                        applyEditorEdit(patched, false)
                    },
                )
            }
        }
    }
}

@Composable
fun LslScriptEditorBottomActionBar(
    context: Context,
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    isConnected: Boolean,
    canControlScript: Boolean,
    readOnly: Boolean,
    canSave: Boolean,
    saving: Boolean,
    source: String,
    scriptTarget: ScriptTarget,
    disconnectedMsg: String,
    requestDismiss: () -> Unit,
    cancelActiveDictation: () -> Unit,
    onLintDiagnosticsBeforeSave: (List<ScriptLintDiagnostic>) -> Unit,
    onBlockSaveForLintErrors: () -> Unit,
    onPerformSimulatorSave: () -> Unit,
    onStatusChange: (text: String?, isError: Boolean) -> Unit,
) {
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
                                onDisconnected = { onStatusChange(it, true) },
                            ) {
                                dispatched = host.session.resetScript(objectId, itemId)
                            }
                        ) {
                            if (dispatched) {
                                onStatusChange(context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_status_reset_sent), false)
                            } else {
                                onStatusChange(context.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted), true)
                            }
                        }
                    } catch (e: IllegalArgumentException) {
                        onStatusChange(
                            e.toUserFacingError(
                                context,
                                fallbackResId = FeatureWorldToolsR.string.world_build_studio_features_read_only,
                                logTag = "LslScriptEditorPanels",
                            ),
                            true,
                        )
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_reset_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_reset))
            }
        }
        if (readOnly) {
            ThemedButton(
                onClick = requestDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_close))
            }
        } else {
            ThemedButton(
                enabled = isConnected && canSave,
                onClick = {
                    if (!host.session.isConnected()) {
                        onStatusChange(disconnectedMsg, true)
                        return@ThemedButton
                    }
                    cancelActiveDictation()
                    val currentDiagnostics = ScriptOfflineLinter.lint(source, scriptTarget.language)
                    onLintDiagnosticsBeforeSave(currentDiagnostics)
                    if (currentDiagnostics.any { it.severity == ScriptLintSeverity.ERROR }) {
                        onBlockSaveForLintErrors()
                        return@ThemedButton
                    }
                    onPerformSimulatorSave()
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_save_compile_button"),
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing))
                Text(
                    if (saving) {
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_saving)
                    } else {
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_save_compile)
                    },
                )
            }
        }
    }
}
