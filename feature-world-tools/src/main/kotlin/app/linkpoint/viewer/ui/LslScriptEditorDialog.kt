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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.script.ScriptEditorTypography
import app.linkpoint.viewer.ViewerHost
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
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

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
    val cs = MaterialTheme.colorScheme
    val ui = rememberLslScriptEditorUiState(
        host = host,
        objectId = objectId,
        itemId = itemId,
        assetId = assetId,
        ownerId = ownerId,
        scriptName = scriptName,
        onDismiss = onDismiss,
        readOnly = readOnly,
        allowScriptControl = allowScriptControl,
        isNewScript = isNewScript,
        canCopy = canCopy,
    )

    var searchFocusRequestToken by remember(itemId) { mutableIntStateOf(0) }
    val editorFocusRequester = remember(itemId) { FocusRequester() }
    val openSearch: () -> Unit = {
        if (ui.canShowEditorTools) {
            ui.onOpenSearchToolbar()
            searchFocusRequestToken += 1
        }
    }
    val closeSearch: () -> Unit = {
        ui.onClearSearch()
        editorFocusRequester.tryRequestFocus()
    }

    ThemedBottomSheet(
        title = scriptName,
        subtitle = ui.scriptStatusLabel,
        onDismissRequest = ui.requestDismiss,
        onClose = ui.requestDismiss,
        canDismiss = ui.dismissAction == LslEditorDismissAction.DISMISS,
        onDismissBlocked = {
            if (ui.dismissAction == LslEditorDismissAction.CONFIRM_DISCARD) {
                ui.onShowDiscardConfirmChange(true)
            }
        },
        accentColor = if (!ui.isTaskScript || ui.running) cs.primary else cs.error,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        closeTestTag = "lsl_close_button",
        modifier = Modifier.transcriptSearchKeyShortcuts(
            isOpen = ui.showSearchToolbar && ui.canShowEditorTools,
            onOpen = openSearch,
            onClose = closeSearch,
        ),
        headerActions = {
            LslScriptEditorHeaderActions(
                host = host,
                context = ui.context,
                objectId = objectId,
                itemId = itemId,
                readOnly = ui.effectiveReadOnly,
                isDirty = ui.isDirty,
                running = ui.running,
                onRunningChange = ui.onRunningChange,
                isConnected = ui.isConnected,
                canControlScript = ui.canControlScript,
                disconnectedMsg = ui.disconnectedMsg,
                scriptTarget = ui.scriptTarget,
                vmLabel = ui.vmLabel,
                supportsSlua = ui.supportsSlua,
                onSelectTarget = ui.onSelectScriptTarget,
                experienceController = ui.experienceController,
                onStatusChange = ui.updateStatus,
            )
        },
    ) {
        val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
        LslScriptEditorSheetBody(
            host = host,
            objectId = objectId,
            itemId = itemId,
            readOnly = ui.effectiveReadOnly,
            adaptiveDialogTwoColumn = adaptiveSheetSpec.twoColumn,
            ui = ui,
            editorFocusRequester = editorFocusRequester,
            searchFocusRequestToken = searchFocusRequestToken,
            onOpenSearch = openSearch,
            onCloseSearch = closeSearch,
        )
    }

    LslScriptEditorConfirmDialogs(
        scriptName = scriptName,
        showDiscardConfirm = ui.showDiscardConfirm,
        onConfirmDiscard = {
            ui.onShowDiscardConfirmChange(false)
            host.scriptEditorDrafts.remove(itemId)
            onDismiss()
        },
        onDismissDiscard = { ui.onShowDiscardConfirmChange(false) },
        showLoadOverwriteConfirm = ui.showLoadOverwriteConfirm,
        onConfirmLoadOverwrite = {
            ui.onShowLoadOverwriteConfirmChange(false)
            ui.fileTransferActions.launchOpenScriptFile()
        },
        onDismissLoadOverwrite = { ui.onShowLoadOverwriteConfirmChange(false) },
    )

    LslExperienceProfileSheet(
        host = host,
        experienceId = ui.experienceController.profileExperienceId,
        state = ui.experienceController.state,
        onDismiss = ui.experienceController.onDismissProfile,
    )

    if (ui.showHistoryDialog && ui.canUseRevisions) {
        LslScriptRevisionHistoryDialog(
            scriptName = scriptName,
            revisions = ui.historyRevisions,
            currentSource = ui.source,
            baselineSource = ui.baselineSource,
            readOnly = ui.effectiveReadOnly,
            initialSelectedRevisionId = ui.historyInitialRevisionId,
            onRollback = ui.performRevisionRollback,
            onDismiss = { ui.onShowHistoryDialogChange(false) },
        )
    }
}

@Composable
private fun LslScriptEditorSheetBody(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    readOnly: Boolean,
    adaptiveDialogTwoColumn: Boolean,
    ui: LslScriptEditorUiState,
    editorFocusRequester: FocusRequester,
    searchFocusRequestToken: Int,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val hostUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val useTwoColumnLayout = shouldUseTwoColumnScriptEditorLayout(
            adaptiveDialogTwoColumn = adaptiveDialogTwoColumn,
            availableHeight = maxHeight,
            hostUnifiedScroll = hostUnifiedScroll,
        )
        val hasExpandedSingleColumnChrome = (ui.showSearchToolbar && ui.showReplaceRow) ||
            ui.showLocalLintBanner
        val useCompactBodyScroll = !hostUnifiedScroll && (
            shouldUseCompactScriptEditorBodyScroll(maxHeight) ||
                (!useTwoColumnLayout && hasExpandedSingleColumnChrome)
            )
        val editorPaneFocusController = rememberMovableFocusController(useTwoColumnLayout)
        val codeEditorSlot = rememberMovableSlot<Modifier> { paneModifier ->
            LslScriptEditorCodePane(
                modifier = paneModifier,
                scope = ui.scope,
                isRestrictedTaskReadOnly = ui.isRestrictedTaskReadOnly,
                loading = ui.loading,
                loadError = ui.loadError,
                onRetryLoad = ui.onRetryLoad,
                hostUnifiedScroll = hostUnifiedScroll,
                useCompactBodyScroll = useCompactBodyScroll,
                isLslTarget = ui.isLslTarget,
                activeTab = ui.activeTab,
                preprocConfig = ui.preprocConfig,
                preprocResult = ui.preprocResult,
                preprocRunning = ui.preprocRunning,
                lslTransformation = ui.lslTransformation,
                editorFontSizeSp = ui.editorFontSizeSp,
                lineCount = ui.lineCount,
                vScroll = ui.vScroll,
                hScroll = ui.hScroll,
                editorValue = ui.editorValue,
                source = ui.source,
                readOnly = readOnly,
                textLayoutResult = ui.textLayoutResult,
                onTextLayout = ui.onTextLayoutResultChange,
                onEditorValueChange = { next ->
                    if (!readOnly) {
                        ui.applyEditorEdit(next, true)
                    } else {
                        ui.onEditorValueChange(next.copy(text = ui.source))
                    }
                },
                editorPaneFocusController = editorPaneFocusController,
                editorFocusRequester = editorFocusRequester,
            )
        }

        val assistantBarsSlot: @Composable () -> Unit = {
            // IME-docked assistant bars (signature hint + autocomplete) & symbol accessory bar
            if (ui.canShowEditorTools && !readOnly && ui.activeTab == LslEditorTab.SOURCE) {
                LslScriptEditorAssistantBars(
                    activeSignatureHint = ui.activeSignatureHint,
                    autocompleteSuggestions = ui.autocompleteSuggestions,
                    editorValue = ui.editorValue,
                    cancelActiveDictation = ui.dictationBindings.cancelActiveDictation,
                    applyEditorEdit = ui.applyEditorEdit,
                )
            }
        }

        val topStripsSlot: @Composable () -> Unit = {
            LslScriptEditorTopStrips(
                host = host,
                objectId = objectId,
                isConnected = ui.isConnected,
                rlvaAllowsEdit = ui.rlvaAllowsEdit,
                activeLanguageLabel = ui.activeLanguageLabel,
                scriptTarget = ui.scriptTarget,
                canShowEditorTools = ui.canShowEditorTools,
                readOnly = readOnly,
                activeTab = ui.activeTab,
                onSelectTab = ui.onSelectTab,
                isLslTarget = ui.isLslTarget,
                editHistory = ui.editHistory,
                historyVersion = ui.historyVersion,
                lintDiagnostics = ui.lintDiagnostics,
                showLocalLintBanner = ui.showLocalLintBanner,
                onShowLocalLintBannerChange = ui.onShowLocalLintBannerChange,
                dictationBindings = ui.dictationBindings,
                performUndo = ui.performUndo,
                performRedo = ui.performRedo,
                editorValue = ui.editorValue,
                applyEditorEdit = ui.applyEditorEdit,
                preprocConfig = ui.preprocConfig,
                preprocResult = ui.preprocResult,
                showPreprocStrip = ui.showPreprocStrip,
                onTogglePreprocStrip = ui.onTogglePreprocStrip,
                fileTransferActions = ui.fileTransferActions,
                experienceController = ui.experienceController,
                source = ui.source,
                showSearchToolbar = ui.showSearchToolbar,
                onOpenSearch = onOpenSearch,
                onCloseSearch = onCloseSearch,
                searchFocusRequestToken = searchFocusRequestToken,
                showReplaceRow = ui.showReplaceRow,
                onToggleReplaceRow = ui.onToggleReplaceRow,
                searchQuery = ui.searchQuery,
                onSearchQueryChange = ui.onSearchQueryChange,
                replaceQuery = ui.replaceQuery,
                onReplaceQueryChange = ui.onReplaceQueryChange,
                matchCase = ui.matchCase,
                onToggleMatchCase = ui.onToggleMatchCase,
                searchMatches = ui.searchMatches,
                resolvedMatchIndex = ui.resolvedMatchIndex,
                onActiveMatchIndexChange = ui.onActiveMatchIndexChange,
                scrollToOffset = ui.scrollToOffset,
                jumpToMatch = ui.jumpToMatch,
                goToLineInput = ui.goToLineInput,
                onGoToLineInputChange = ui.onGoToLineInputChange,
                performGoToLine = ui.performGoToLine,
                showHistoryControl = ui.canUseRevisions,
                onOpenHistory = { ui.openHistoryDialog(null) },
                editorFontSizeSp = ui.editorFontSizeSp,
                onStatusChange = ui.updateStatus,
                recoveredDraftTimestampMs = if (ui.canUseRevisions) ui.pendingRecoveredRevision?.timestampMs else null,
                onRestoreRecoveredDraft = {
                    ui.pendingRecoveredRevision?.let(ui.performRevisionRollback)
                },
                onCompareRecoveredDraft = {
                    val recovered = ui.pendingRecoveredRevision
                    if (recovered != null) {
                        ui.openHistoryDialog(recovered.id)
                    }
                },
                onDismissRecoveredDraft = ui.onDismissRecoveredDraft,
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
                        context = ui.context,
                        compilePreprocessorDiagnostics = ui.compilePreprocessorDiagnostics,
                        compileErrors = ui.compileErrors,
                        isLslTarget = ui.isLslTarget,
                        preprocConfig = ui.preprocConfig,
                        activeTab = ui.activeTab,
                        preprocResult = ui.preprocResult,
                        showLocalLintBanner = ui.showLocalLintBanner,
                        lintDiagnostics = ui.lintDiagnostics,
                        statusText = ui.statusText,
                        statusIsError = ui.statusIsError,
                        rlvaAllowsViewScript = ui.rlvaAllowsViewScript,
                        pendingUploadConfirm = ui.pendingUploadConfirm,
                        readOnly = readOnly,
                        isConnected = ui.isConnected,
                        canSave = ui.canSave,
                        source = ui.source,
                        editorValue = ui.editorValue,
                        onPerformSimulatorSave = ui.performSimulatorSave,
                        onSelectSourceTab = { ui.onSelectTab(LslEditorTab.SOURCE) },
                        scrollToOffset = ui.scrollToOffset,
                        cancelActiveDictation = ui.dictationBindings.cancelActiveDictation,
                        applyEditorEdit = ui.applyEditorEdit,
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
                    context = ui.context,
                    compilePreprocessorDiagnostics = ui.compilePreprocessorDiagnostics,
                    compileErrors = ui.compileErrors,
                    isLslTarget = ui.isLslTarget,
                    preprocConfig = ui.preprocConfig,
                    activeTab = ui.activeTab,
                    preprocResult = ui.preprocResult,
                    showLocalLintBanner = ui.showLocalLintBanner,
                    lintDiagnostics = ui.lintDiagnostics,
                    statusText = ui.statusText,
                    statusIsError = ui.statusIsError,
                    rlvaAllowsViewScript = ui.rlvaAllowsViewScript,
                    pendingUploadConfirm = ui.pendingUploadConfirm,
                    readOnly = readOnly,
                    isConnected = ui.isConnected,
                    canSave = ui.canSave,
                    source = ui.source,
                    editorValue = ui.editorValue,
                    onPerformSimulatorSave = ui.performSimulatorSave,
                    onSelectSourceTab = { ui.onSelectTab(LslEditorTab.SOURCE) },
                    scrollToOffset = ui.scrollToOffset,
                    cancelActiveDictation = ui.dictationBindings.cancelActiveDictation,
                    applyEditorEdit = ui.applyEditorEdit,
                    sidePane = false,
                )
            }

            LslScriptEditorBottomActionBar(
                context = ui.context,
                host = host,
                objectId = objectId,
                itemId = itemId,
                isConnected = ui.isConnected,
                canControlScript = ui.canControlScript,
                readOnly = readOnly,
                canSave = ui.canSave,
                saving = ui.saving,
                source = ui.source,
                scriptTarget = ui.scriptTarget,
                disconnectedMsg = ui.disconnectedMsg,
                requestDismiss = ui.requestDismiss,
                cancelActiveDictation = ui.dictationBindings.cancelActiveDictation,
                onLintDiagnosticsBeforeSave = ui.onLintDiagnosticsBeforeSave,
                onBlockSaveForLintErrors = ui.onBlockSaveForLintErrors,
                onPerformSimulatorSave = ui.performSimulatorSave,
                onStatusChange = ui.updateStatus,
            )
        }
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
                            onStatusChange(context.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted), true)
                        }
                    }
                } catch (e: IllegalArgumentException) {
                    onStatusChange(
                        e.toUserFacingError(
                            context,
                            fallbackResId = FeatureWorldToolsR.string.world_build_studio_features_read_only,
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
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_running)
                    } else {
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_stopped)
                    },
                )
            },
            label = {
                Text(
                    if (running) {
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_running)
                    } else {
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_stopped)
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
    editorFontSizeSp: Int,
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
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_read_only_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = frostedCs.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.linkpointHeading(),
                    )
                    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_read_only_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = frostedCs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            loading -> {
                LinkpointLoadingState(
                    label = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_loading),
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
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_load_error_title),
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
                            FeatureWorldToolsR.string.world_lsl_script_editor_load_error_body,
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
                        Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_retry))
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
                        editorFontSizeSp = editorFontSizeSp,
                    )
                } else {
                    val lineNumbersText = remember(lineCount) {
                        (1..lineCount).joinToString("\n")
                    }
                    val clampedFontSizeSp = ScriptEditorTypography.clampFontSizeSp(editorFontSizeSp)
                    val editorCodeStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        fontSize = clampedFontSizeSp.sp,
                        lineHeight = ScriptEditorTypography.lineHeightSpFor(clampedFontSizeSp).sp,
                    )
                    val gutterWidth = ScriptEditorTypography.lineNumberGutterWidthDp(clampedFontSizeSp).dp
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
                                .width(gutterWidth)
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                        )
                        ThemedVerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                        )
                        val lslSourceCd = stringResource(FeatureWorldToolsR.string.world_lsl_source_code_cd)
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
fun shouldUseTwoColumnScriptEditorLayout(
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
