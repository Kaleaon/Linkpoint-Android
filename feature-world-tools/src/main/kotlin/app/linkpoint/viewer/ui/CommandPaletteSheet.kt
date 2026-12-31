package app.linkpoint.viewer.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.CommandEntryKind
import app.linkpoint.core.mcp.CommandPaletteCategory
import app.linkpoint.core.mcp.CommandPaletteEntry
import app.linkpoint.core.mcp.CommandPaletteMatch
import app.linkpoint.core.mcp.CommandPaletteMatcher
import app.linkpoint.core.mcp.CommandPaletteRegistry
import app.linkpoint.core.mcp.CommandSlotExtractor
import app.linkpoint.core.mcp.CommandSlotKind
import app.linkpoint.core.mcp.CommandSlotSpec
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointInlineTextField
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedAudioSelectable
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Inline status banner displayed inside [CommandPaletteSheet] after running a command or routine.
 */
data class CommandPaletteFeedback(
    val message: String,
    val isError: Boolean = false,
    val canUndo: Boolean = false,
)

/**
 * Pack-aware modal Command Palette sheet backed by [ViewerHost] and [CommandPaletteRegistry].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldCommandPaletteSheet(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    startVoiceOnOpen: Boolean = false,
    playTransitionSound: Boolean = true,
    onDismiss: () -> Unit,
    onDispatchShortcutAction: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val allRoutines by host.allRoutines.collectAsStateWithLifecycle()
    val permissions by host.mcpPolicy.permissions.collectAsStateWithLifecycle()
    val killSwitchEngaged by host.mcpPolicy.killSwitchEngaged.collectAsStateWithLifecycle()
    val pendingApprovals by host.mcpPolicy.pendingApprovals.collectAsStateWithLifecycle()
    val recentIds by host.recentCommandPaletteIds.collectAsStateWithLifecycle()
    val canUndo by host.canUndoQuickRoutine.collectAsStateWithLifecycle()
    val quickRoutineStatus by host.quickRoutineStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val dictationController = remember(
        context,
        host.session.voice,
        host.spokenReadout,
        host.audioFocusCoordinator,
        host.systemAudioPolicyGate,
    ) {
        ChatVoiceDictationController(
            context = context,
            voiceController = host.session.voice,
            onListeningStateChanged = host::onDictationStateChanged,
            audioFocusCoordinator = host.audioFocusCoordinator,
            systemAudioPolicyGate = host.systemAudioPolicyGate,
        )
    }

    DisposableEffect(lifecycleOwner, dictationController) {
        lifecycleOwner.lifecycle.addObserver(dictationController)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(dictationController)
            dictationController.release()
        }
    }

    val performHaptic = rememberHapticPerformer()
    val micRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
        onGranted = {
            performHaptic(HapticEffect.TOGGLE_ON)
            dictationController.startListening()
        },
    )
    val speechRecognitionAvailable = remember(context) {
        AndroidSpeechRecognizerClient.isRecognitionAvailable(context)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val commandPaletteTitle = stringResource(WorldToolsR.string.world_command_palette_title)
    val commandPaletteApprovals = remember(pendingApprovals) {
        pendingApprovals.filter { it.clientName == CommandPaletteRegistry.CLIENT_NAME }
    }
    val hasConditionalBanner = killSwitchEngaged ||
        commandPaletteApprovals.isNotEmpty() ||
        quickRoutineStatus is QuickRoutineStatus.Running
    ThemedBottomSheet(
        onDismissRequest = {
            dictationController.cancel()
            onDismiss()
        },
        title = commandPaletteTitle,
        paneTitleText = commandPaletteTitle,
        sheetState = sheetState,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = if (hasConditionalBanner) 240.dp else 160.dp,
        playTransitionSound = playTransitionSound,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        modifier = modifier.testTag("command_palette_sheet"),
    ) {
        val resolvedWorldInput = LocalWorldInputController.current ?: host.worldInput
        CompositionLocalProvider(LocalWorldInputController provides resolvedWorldInput) {
            CommandPaletteSheetContent(
                routines = allRoutines,
                toolPermissions = permissions,
                killSwitchEngaged = killSwitchEngaged,
                pendingApprovals = commandPaletteApprovals,
                recentIds = recentIds,
                canUndo = canUndo,
                dictationController = dictationController,
                quickRoutineStatus = quickRoutineStatus,
                speechRecognitionAvailable = speechRecognitionAvailable,
                startVoiceOnOpen = startVoiceOnOpen,
                onRequestVoiceListening = {
                    micRequester.request()
                },
                onExecuteTool = { toolName, args ->
                    host.executeCommandPaletteTool(toolName, args)
                },
                onStartRoutine = { routine ->
                    host.startQuickRoutine(routine)
                },
                onDispatchShortcut = onDispatchShortcutAction,
                onRecordRecent = { id -> host.recordRecentCommandPaletteId(id) },
                onResolveApproval = { id, choice -> host.resolveMcpApproval(id, choice) },
                onUndo = { host.undoLastQuickRoutine() },
                onDismissSheet = {
                    dictationController.cancel()
                    scope.launch {
                        sheetState.hide()
                        onDismiss()
                    }
                },
            )
        }
    }
}

/**
 * Pure, testable content composable for the Command Palette sheet so Robolectric Compose tests
 * can verify search, slot editing, policy guards, Kill Switch, confirmation prompts, and
 * [ChatVoiceDictationController] integration directly.
 */
@Composable
fun CommandPaletteSheetContent(
    routines: List<QuickRoutine>,
    toolPermissions: Map<String, McpToolPermission>,
    killSwitchEngaged: Boolean,
    pendingApprovals: List<McpPendingApproval>,
    recentIds: List<String>,
    canUndo: Boolean,
    dictationController: ChatVoiceDictationController?,
    modifier: Modifier = Modifier,
    quickRoutineStatus: QuickRoutineStatus = QuickRoutineStatus.Idle,
    speechRecognitionAvailable: Boolean = true,
    startVoiceOnOpen: Boolean = false,
    onRequestVoiceListening: (() -> Unit)? = null,
    onExecuteTool: suspend (toolName: String, arguments: JsonObject) -> McpExecutionResult,
    onStartRoutine: (QuickRoutine) -> QuickRoutineStartResult,
    onDispatchShortcut: (String) -> Unit,
    onRecordRecent: (String) -> Unit,
    onResolveApproval: (requestId: String, choice: McpApprovalChoice) -> Unit,
    onUndo: () -> Unit,
    onDismissSheet: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activeLocale = remember(configuration) {
        val locales = configuration.locales
        if (!locales.isEmpty) locales[0] else Locale.getDefault()
    }
    val activeLocaleTags = remember(configuration) {
        configuration.locales.toLanguageTags()
    }
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(CommandPaletteCategory.ALL) }
    var selectedEntryId by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<CommandPaletteFeedback?>(null) }
    var executingEntryId by remember { mutableStateOf<String?>(null) }
    val slotOverrides = remember { mutableStateMapOf<String, Map<String, String>>() }

    val localizedCatalog = remember(context, routines, activeLocaleTags) {
        LocalizedCommandPalette.buildLocalizedCatalog(
            context = context,
            routines = routines,
        )
    }
    val entries = localizedCatalog.entries
    val matches = remember(query, localizedCatalog, selectedCategory, recentIds, activeLocale) {
        CommandPaletteMatcher.search(
            query = query,
            entries = entries,
            category = selectedCategory,
            recentIds = recentIds,
            locale = activeLocale,
            slotAliases = localizedCatalog.slotAliases,
        )
    }

    // Voice dictation state integration (never auto-sends to local chat)
    val dictationState by (
        dictationController?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow<DictationState>(DictationState.Idle) }
        ).collectAsStateWithLifecycle()
    var lastHandledDictationSeq by remember { mutableLongStateOf(0L) }
    val isListening = dictationState is DictationState.Listening

    fun startVoiceInput() {
        val controller = dictationController ?: return
        if (controller.state.value is DictationState.Listening) {
            controller.stopListening()
            return
        }
        if (onRequestVoiceListening != null) {
            onRequestVoiceListening()
        } else {
            performHaptic(HapticEffect.TOGGLE_ON)
            controller.startListening()
        }
    }

    LaunchedEffect(startVoiceOnOpen, speechRecognitionAvailable, dictationController) {
        if (startVoiceOnOpen && speechRecognitionAvailable && dictationController != null) {
            startVoiceInput()
        }
    }

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                if (ds.partialText.isNotEmpty()) {
                    query = ds.partialText
                }
            }

            is DictationState.Result -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    query = ds.finalText
                    performHaptic(HapticEffect.CONFIRM)
                    dictationController?.acknowledgeOutcome()
                }
            }

            is DictationState.Error -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    performHaptic(HapticEffect.REJECT)
                    val msg = ds.message.asString(context).ifBlank {
                        context.getString(WorldToolsR.string.world_command_palette_no_matches_announcement)
                    }
                    feedback = CommandPaletteFeedback(message = msg, isError = true)
                    dictationController?.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> Unit
        }
    }

    DisposableEffect(dictationController) {
        onDispose {
            dictationController?.cancel()
        }
    }

    val runningRoutine = quickRoutineStatus as? QuickRoutineStatus.Running
    val isRoutineRunning = runningRoutine != null

    fun effectivePermission(entry: CommandPaletteEntry): McpToolPermission? {
        val tool = (entry.kind as? CommandEntryKind.McpTool)?.tool ?: return null
        return toolPermissions[tool.name] ?: tool.defaultPermission
    }

    fun isEntryDisabled(entry: CommandPaletteEntry): Boolean {
        if (killSwitchEngaged) return true
        if (entry.kind is CommandEntryKind.Routine && isRoutineRunning) return true
        val perm = effectivePermission(entry)
        return perm == McpToolPermission.OFF
    }

    fun isToolExecutionBlocked(entry: CommandPaletteEntry): Boolean = executingEntryId != null && entry.kind is CommandEntryKind.McpTool

    fun resolvedSlotsFor(match: CommandPaletteMatch): Map<String, String> {
        val defaults = buildMap {
            for (slot in match.entry.slots) {
                slot.defaultValue?.let { put(slot.key, it) }
            }
        }
        val manual = slotOverrides[match.entry.id].orEmpty()
        return defaults + match.extractedArgs + manual
    }

    fun executeMatch(match: CommandPaletteMatch) {
        val entry = match.entry
        if (isEntryDisabled(entry)) {
            performHaptic(HapticEffect.REJECT)
            return
        }
        when (val kind = entry.kind) {
            is CommandEntryKind.Routine -> {
                when (val result = onStartRoutine(kind.routine)) {
                    QuickRoutineStartResult.Started -> {
                        performHaptic(HapticEffect.CONFIRM)
                        onRecordRecent(entry.id)
                        feedback = CommandPaletteFeedback(
                            message = context.getString(WorldToolsR.string.world_command_palette_routine_started, entry.title),
                            isError = false,
                        )
                    }

                    is QuickRoutineStartResult.AlreadyRunning -> {
                        performHaptic(HapticEffect.REJECT)
                        val activeName = result.activeRoutineName?.takeIf { it.isNotBlank() }?.let { rawName ->
                            result.activeRoutineId?.takeIf { it.isNotBlank() }?.let { id ->
                                LocalizedQuickRoutines.localizedName(context, id, rawName)
                            } ?: rawName
                        }
                        val message = if (activeName != null) {
                            context.getString(WorldToolsR.string.world_command_palette_routine_busy_named, activeName)
                        } else {
                            context.getString(WorldToolsR.string.world_command_palette_routine_busy)
                        }
                        feedback = CommandPaletteFeedback(
                            message = message,
                            isError = true,
                            canUndo = false,
                        )
                    }

                    QuickRoutineStartResult.BlockedByKillSwitch -> {
                        performHaptic(HapticEffect.REJECT)
                        feedback = CommandPaletteFeedback(
                            message = context.getString(WorldToolsR.string.world_command_palette_kill_switch_banner),
                            isError = true,
                            canUndo = false,
                        )
                    }
                }
            }

            is CommandEntryKind.McpTool -> {
                if (executingEntryId != null) {
                    return
                }
                val args = CommandSlotExtractor.buildArgumentsJson(entry, resolvedSlotsFor(match))
                executingEntryId = entry.id
                scope.launch {
                    try {
                        val result = onExecuteTool(kind.tool.name, args)
                        if (!result.isError) {
                            performHaptic(HapticEffect.CONFIRM)
                            onRecordRecent(entry.id)
                        } else {
                            performHaptic(HapticEffect.REJECT)
                        }
                        feedback = CommandPaletteFeedback(
                            message = result.text,
                            isError = result.isError,
                            canUndo = !result.isError && canUndo,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        performHaptic(HapticEffect.REJECT)
                        val detail = e.toUserFacingError(context)
                        val message = if (detail != context.getString(UiComponentsR.string.core_error_generic)) {
                            context.getString(WorldToolsR.string.world_command_palette_tool_failed_detail, entry.title, detail)
                        } else {
                            context.getString(WorldToolsR.string.world_command_palette_tool_failed, entry.title)
                        }
                        feedback = CommandPaletteFeedback(
                            message = message,
                            isError = true,
                            canUndo = false,
                        )
                    } finally {
                        if (executingEntryId == entry.id) {
                            executingEntryId = null
                        }
                    }
                }
            }

            is CommandEntryKind.Shortcut -> {
                performHaptic(HapticEffect.CHIP_TAP)
                onRecordRecent(entry.id)
                onDispatchShortcut(kind.actionId)
                feedback = CommandPaletteFeedback(
                    message = context.getString(WorldToolsR.string.world_command_palette_shortcut_triggered, entry.title),
                    isError = false,
                )
                onDismissSheet()
            }
        }
    }

    // Partition results to match the approved Stitch layout hierarchy:
    // Best Match card (when query is non-empty or an entry is explicitly focused),
    // Recent section (when query is empty and recents exist),
    // Quick Routines section, and More Actions section.
    val explicitSelectedMatch = selectedEntryId?.let { id -> matches.firstOrNull { it.entry.id == id } }
    val bestMatch: CommandPaletteMatch? = when {
        explicitSelectedMatch != null -> explicitSelectedMatch
        query.isNotBlank() -> matches.firstOrNull()
        else -> null
    }
    val remainingMatches = if (bestMatch != null) {
        matches.filterNot { it.entry.id == bestMatch.entry.id }
    } else {
        matches
    }
    val recentMatches = if (query.isBlank() && selectedCategory == CommandPaletteCategory.ALL) {
        recentIds.mapNotNull { id -> remainingMatches.firstOrNull { it.entry.id == id } }
    } else {
        emptyList()
    }
    val routineMatches = remainingMatches.filter { it.entry.kind is CommandEntryKind.Routine }
    val actionMatches = remainingMatches.filter { it.entry.kind !is CommandEntryKind.Routine }

    val announcementText = if (matches.isEmpty()) {
        stringResource(WorldToolsR.string.world_command_palette_no_matches_announcement)
    } else {
        pluralStringResource(
            WorldToolsR.plurals.world_command_palette_matches_announcement,
            matches.size,
            matches.size,
            matches.first().entry.title,
        )
    }

    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val headerContent: @Composable ColumnScope.() -> Unit = {
        // Polite TalkBack live region announcing match count and top match
        Box(
            modifier = Modifier
                .size(1.dp)
                .alpha(0f)
                .linkpointPoliteStatus(announcementText)
                .testTag("command_palette_polite_status"),
        )

        // Search & Voice Input Bar
        CommandPaletteSearchBar(
            query = query,
            onQueryChange = { next ->
                query = next
                selectedEntryId = null
            },
            onClear = {
                query = ""
                selectedEntryId = null
            },
            onSubmit = {
                bestMatch?.let(::executeMatch)
            },
            isListening = isListening,
            speechRecognitionAvailable = speechRecognitionAvailable && dictationController != null,
            onVoiceClick = ::startVoiceInput,
        )

        // Active listening subtitle
        val listeningState = dictationState as? DictationState.Listening
        if (listeningState != null) {
            Spacer(Modifier.height(density.compactSpacing))
            Text(
                text = if (listeningState.voiceMicTemporarilyMuted) {
                    stringResource(WorldToolsR.string.world_command_palette_listening_muted_voice)
                } else {
                    stringResource(WorldToolsR.string.world_command_palette_listening)
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier
                    .padding(horizontal = density.microSpacing)
                    .linkpointPoliteStatus(
                        if (listeningState.voiceMicTemporarilyMuted) {
                            stringResource(WorldToolsR.string.world_command_palette_listening_muted_voice)
                        } else {
                            stringResource(WorldToolsR.string.world_command_palette_listening)
                        },
                    )
                    .testTag("command_palette_listening_status"),
            )
        }

        Spacer(Modifier.height(density.listSpacing))

        // Horizontal Scrollable Category Filter Chips
        CommandPaletteCategoryRow(
            selected = selectedCategory,
            onSelect = { cat ->
                selectedCategory = cat
                selectedEntryId = null
            },
        )

        // Emergency Kill Switch status banner
        if (killSwitchEngaged) {
            val killSwitchText = stringResource(WorldToolsR.string.world_command_palette_kill_switch_banner)
            Spacer(Modifier.height(density.listSpacing))
            ThemedInlineStatusBanner(
                message = killSwitchText,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.Warning,
                liveRegionAnnouncement = killSwitchText,
                modifier = Modifier.testTag("command_palette_kill_switch_banner"),
            )
        }

        // Active Quick Routine status banner
        if (runningRoutine != null) {
            val activeRoutineBannerText = stringResource(
                UiComponentsR.string.quick_routines_running_banner,
                LocalizedQuickRoutines.localizedName(
                    context = context,
                    routineId = runningRoutine.routineId,
                    fallbackName = runningRoutine.routineName,
                ),
                runningRoutine.stepIndex,
                runningRoutine.totalSteps,
                LocalizedQuickRoutines.localizedStepLabelByRunningBanner(
                    context = context,
                    routineId = runningRoutine.routineId,
                    oneBasedStepIndex = runningRoutine.stepIndex,
                    fallbackLabel = runningRoutine.stepLabel,
                ),
            )
            Spacer(Modifier.height(density.listSpacing))
            ThemedInlineStatusBanner(
                message = activeRoutineBannerText,
                tone = StatusBadgeTone.PRIMARY,
                icon = LinkpointIcons.Media.Play,
                liveRegionAnnouncement = activeRoutineBannerText,
                modifier = Modifier.testTag("command_palette_active_routine_banner"),
            )
        }

        // Inline McpPolicyController confirmation prompt (for WORLD_BUILD tools)
        val activeApproval = pendingApprovals.firstOrNull()
        if (activeApproval != null) {
            Spacer(Modifier.height(density.listSpacing))
            CommandPaletteApprovalCard(
                approval = activeApproval,
                onApprove = { onResolveApproval(activeApproval.id, McpApprovalChoice.APPROVE_ONCE) },
                onDeny = { onResolveApproval(activeApproval.id, McpApprovalChoice.DENY) },
            )
        }

        // Inline execution feedback banner with optional Undo
        feedback?.let { fb ->
            Spacer(Modifier.height(density.listSpacing))
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = if (fb.isError) cs.errorContainer else cs.secondaryContainer,
                contentColor = if (fb.isError) cs.onErrorContainer else cs.onSecondaryContainer,
                shape = look.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("command_palette_feedback_banner"),
            ) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .alpha(0f)
                            .then(
                                if (fb.isError) {
                                    Modifier.linkpointAssertiveAlert(fb.message)
                                } else {
                                    Modifier.linkpointPoliteStatus(fb.message)
                                },
                            )
                            .testTag("command_palette_feedback_live_region"),
                    )
                    Row(
                        modifier = Modifier.padding(
                            horizontal = density.screenPadding,
                            vertical = density.menuItemVerticalPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Icon(
                            imageVector = if (fb.isError) LinkpointIcons.Status.BadgeAlert else LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = fb.message,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (canUndo && (fb.canUndo || !fb.isError)) {
                            ThemedButton(
                                onClick = {
                                    performHaptic(HapticEffect.CONFIRM)
                                    onUndo()
                                    feedback = CommandPaletteFeedback(
                                        message = context.getString(WorldToolsR.string.world_command_palette_undone),
                                        isError = false,
                                        canUndo = false,
                                    )
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                contentPadding = PaddingValues(horizontal = density.screenPadding, vertical = density.microSpacing),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("command_palette_undo_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Undo,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(density.microSpacing))
                                Text(
                                    text = stringResource(WorldToolsR.string.world_command_palette_undo),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(density.listSpacing))
    }

    val emptyResultsContent: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = density.sectionSpacing * 2)
                .testTag("command_palette_empty_state"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(WorldToolsR.string.world_command_palette_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
        }
    }
    val bestMatchSectionContent: @Composable (CommandPaletteMatch) -> Unit = { topMatch ->
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            SectionHeading(
                text = stringResource(WorldToolsR.string.world_command_palette_section_best_match),
                color = cs.primary,
            )
            BestMatchCard(
                match = topMatch,
                slotValues = resolvedSlotsFor(topMatch),
                permission = effectivePermission(topMatch.entry),
                disabled = isEntryDisabled(topMatch.entry),
                isExecuting = isToolExecutionBlocked(topMatch.entry),
                onSlotValueChange = { key, value ->
                    val existing = slotOverrides[topMatch.entry.id].orEmpty()
                    slotOverrides[topMatch.entry.id] = existing + (key to value)
                },
                onRun = { executeMatch(topMatch) },
            )
        }
    }
    val recentSectionContent: @Composable () -> Unit = {
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            modifier = Modifier.testTag("command_palette_recent_section"),
        ) {
            SectionHeading(
                text = stringResource(WorldToolsR.string.world_command_palette_section_recent),
                color = cs.onSurfaceVariant,
            )
            GroupedCommandContainer {
                recentMatches.forEachIndexed { idx, match ->
                    if (idx > 0) {
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    }
                    CommandActionRow(
                        match = match,
                        permission = effectivePermission(match.entry),
                        disabled = isEntryDisabled(match.entry) || isToolExecutionBlocked(match.entry),
                        leadingIconOverride = LinkpointIcons.Nav.History,
                        onSelectOrRun = {
                            if (match.entry.slots.isNotEmpty()) {
                                selectedEntryId = match.entry.id
                            } else {
                                executeMatch(match)
                            }
                        },
                    )
                }
            }
        }
    }
    val routinesGroupContent: @Composable () -> Unit = {
        GroupedCommandContainer(
            modifier = Modifier.testTag("command_palette_routines_section"),
        ) {
            routineMatches.forEachIndexed { idx, match ->
                if (idx > 0) {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
                CommandRoutineRow(
                    match = match,
                    disabled = isEntryDisabled(match.entry),
                    onRun = { executeMatch(match) },
                )
            }
        }
    }
    val actionCardContent: @Composable (CommandPaletteMatch) -> Unit = { match ->
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainer,
            shape = look.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            CommandActionRow(
                match = match,
                permission = effectivePermission(match.entry),
                disabled = isEntryDisabled(match.entry) || isToolExecutionBlocked(match.entry),
                onSelectOrRun = {
                    if (match.entry.slots.isNotEmpty()) {
                        selectedEntryId = match.entry.id
                    } else {
                        executeMatch(match)
                    }
                },
            )
        }
    }

    val headerFocusController = rememberMovableFocusController(unifiedScroll)
    val currentHeaderFocusController = rememberUpdatedState(headerFocusController)
    val bestMatchFocusController = rememberMovableFocusController(unifiedScroll)
    val currentBestMatchFocusController = rememberUpdatedState(bestMatchFocusController)

    val latestHeaderContent by rememberUpdatedState(headerContent)
    val movableHeaderContent = remember {
        movableContentOf<ColumnScope> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .movableFocusPreserving(currentHeaderFocusController.value),
            ) {
                latestHeaderContent()
            }
        }
    }
    val latestEmptyResultsContent by rememberUpdatedState(emptyResultsContent)
    val movableEmptyResultsContent = remember {
        movableContentOf { latestEmptyResultsContent() }
    }
    val latestBestMatchSectionContent by rememberUpdatedState(bestMatchSectionContent)
    val movableBestMatchSectionContent = remember {
        movableContentOf<CommandPaletteMatch> { topMatch ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .movableFocusPreserving(currentBestMatchFocusController.value),
            ) {
                latestBestMatchSectionContent(topMatch)
            }
        }
    }
    val latestRecentSectionContent by rememberUpdatedState(recentSectionContent)
    val movableRecentSectionContent = remember {
        movableContentOf { latestRecentSectionContent() }
    }
    val latestRoutinesGroupContent by rememberUpdatedState(routinesGroupContent)
    val movableRoutinesGroupContent = remember {
        movableContentOf { latestRoutinesGroupContent() }
    }

    if (unifiedScroll) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = density.sectionSpacing)
                .testTag("command_palette_content"),
        ) {
            movableHeaderContent(this)
            if (matches.isEmpty()) {
                movableEmptyResultsContent()
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = density.sectionSpacing)
                        .testTag("command_palette_results_list"),
                    verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                ) {
                    if (bestMatch != null) {
                        key("best_match_${bestMatch.entry.id}") {
                            movableBestMatchSectionContent(bestMatch)
                        }
                    }
                    if (recentMatches.isNotEmpty()) {
                        movableRecentSectionContent()
                    }
                    if (routineMatches.isNotEmpty()) {
                        SectionHeading(
                            text = stringResource(WorldToolsR.string.world_command_palette_section_quick_routines),
                            color = cs.onSurfaceVariant,
                        )
                        movableRoutinesGroupContent()
                    }
                    if (actionMatches.isNotEmpty()) {
                        SectionHeading(
                            text = stringResource(WorldToolsR.string.world_command_palette_section_more_actions),
                            color = cs.onSurfaceVariant,
                        )
                        for (match in actionMatches) {
                            key("action_${match.entry.id}") {
                                actionCardContent(match)
                            }
                        }
                    }
                }
            }
        }
    } else {
        ViewportBoundedSheetBody(
            modifier = modifier.testTag("command_palette_content"),
            maxHeight = 620.dp,
            horizontalPadding = density.sectionSpacing,
            header = { movableHeaderContent(this) },
            body = { listModifier ->
                // Scrollable Command Results
                if (matches.isEmpty()) {
                    movableEmptyResultsContent()
                } else {
                    val listState = rememberLazyListState()
                    val bestMatchEntryId = bestMatch?.entry?.id
                    LaunchedEffect(query, selectedCategory, bestMatchEntryId) {
                        listState.scrollToItem(0)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = listModifier.testTag("command_palette_results_list"),
                        contentPadding = PaddingValues(bottom = density.sectionSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                    ) {
                        if (bestMatch != null) {
                            item(key = "best_match_${bestMatch.entry.id}") {
                                movableBestMatchSectionContent(bestMatch)
                            }
                        }
                        if (recentMatches.isNotEmpty()) {
                            item(key = "recent_section") {
                                movableRecentSectionContent()
                            }
                        }
                        if (routineMatches.isNotEmpty()) {
                            item(key = "routines_heading") {
                                SectionHeading(
                                    text = stringResource(WorldToolsR.string.world_command_palette_section_quick_routines),
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            item(key = "routines_group") {
                                movableRoutinesGroupContent()
                            }
                        }
                        if (actionMatches.isNotEmpty()) {
                            item(key = "actions_heading") {
                                SectionHeading(
                                    text = stringResource(WorldToolsR.string.world_command_palette_section_more_actions),
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            items(
                                items = actionMatches,
                                key = { "action_${it.entry.id}" },
                            ) { match ->
                                actionCardContent(match)
                            }
                        }
                    }
                }
            },
        )
    }
}

fun resolveCommandPaletteSearchBarBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isListening: Boolean,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(color = if (isListening) colorScheme.primary else colorScheme.outlineVariant)
}

@Composable
private fun CommandPaletteSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    isListening: Boolean,
    speechRecognitionAvailable: Boolean,
    onVoiceClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val clearCd = stringResource(WorldToolsR.string.world_command_palette_clear_cd)
    val voiceCd = if (isListening) {
        stringResource(WorldToolsR.string.world_command_palette_voice_stop_cd)
    } else {
        stringResource(UiComponentsR.string.world_command_palette_voice_cd)
    }
    val voiceStateDesc = if (isListening) {
        stringResource(WorldToolsR.string.world_command_palette_voice_state_listening)
    } else {
        stringResource(WorldToolsR.string.world_command_palette_voice_state_idle)
    }

    val motion = rememberEffectiveLinkpointMotion()
    val pulseScale = if (isListening && !motion.isMotionCollapsed) {
        val transition = rememberInfiniteTransition(label = "micPulse")
        val animated by transition.animateFloat(
            initialValue = 0.96f,
            targetValue = 1.24f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200),
                repeatMode = RepeatMode.Restart,
            ),
            label = "micPulseScale",
        )
        animated
    } else {
        1f
    }

    val searchPlaceholder = stringResource(WorldToolsR.string.world_command_palette_search_placeholder)
    val tonalListening = isListening && look.look.card == CardStyle.TONAL && !look.highContrast
    LinkpointInlineTextField(
        value = query,
        onValueChange = onQueryChange,
        fieldLabel = searchPlaceholder,
        modifier = Modifier.fillMaxWidth(),
        inputModifier = Modifier.testTag("command_palette_search_input"),
        placeholder = searchPlaceholder,
        textStyle = MaterialTheme.typography.bodyMedium,
        imeAction = ImeAction.Go,
        onSubmit = onSubmit,
        containerColor = if (tonalListening) cs.secondaryContainer else null,
        border = resolveCommandPaletteSearchBarBorder(
            look = look,
            colorScheme = cs,
            isListening = isListening,
        ),
        contentPadding = PaddingValues(
            start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
            end = LocalLinkpointDensity.current.microSpacing,
        ),
        minHeight = 52.dp,
        leadingContent = {
            Icon(
                imageVector = LinkpointIcons.Action.Search,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingContent = {
            if (query.isNotEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .themedAudioClickable(
                            role = Role.Button,
                            shape = look.buttonShape,
                            onClick = onClear,
                        )
                        .semantics { contentDescription = clearCd }
                        .testTag("command_palette_clear_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (speechRecognitionAvailable) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .themedAudioClickable(
                            role = Role.Button,
                            shape = look.buttonShape,
                            sound = if (isListening) UiInteractionSound.TOGGLE_OFF else null,
                            onClick = onVoiceClick,
                        )
                        .semantics {
                            contentDescription = voiceCd
                            stateDescription = voiceStateDesc
                        }
                        .testTag("command_palette_voice_button"),
                ) {
                    if (isListening) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .scale(pulseScale)
                                .alpha(0.4f)
                                .clip(look.buttonShape)
                                .background(cs.primaryContainer),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(look.buttonShape)
                            .background(if (isListening) cs.error else cs.primaryContainer),
                    ) {
                        Icon(
                            imageVector = if (isListening) LinkpointIcons.Action.Close else LinkpointIcons.Media.VoiceMic,
                            contentDescription = null,
                            tint = if (isListening) cs.onError else cs.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun CommandPaletteCategoryRow(
    selected: CommandPaletteCategory,
    onSelect: (CommandPaletteCategory) -> Unit,
) {
    val options = CommandPaletteCategory.entries.map { cat ->
        ThemedSegmentedOption(
            value = cat,
            label = stringResource(categoryLabelRes(cat)),
            testTag = "command_palette_category_${cat.name.lowercase()}",
        )
    }
    ThemedSegmentedSelector(
        options = options,
        selectedValue = selected,
        onSelect = onSelect,
        modifier = Modifier.fillMaxWidth(),
        role = Role.Tab,
        fillMaxWidth = true,
        scrollable = true,
        compact = true,
        sound = UiInteractionSound.SELECTION_TICK,
        hapticEffect = HapticEffect.CHIP_TAP,
    )
}

@Composable
private fun BestMatchCard(
    match: CommandPaletteMatch,
    slotValues: Map<String, String>,
    permission: McpToolPermission?,
    disabled: Boolean,
    isExecuting: Boolean,
    onSlotValueChange: (key: String, value: String) -> Unit,
    onRun: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val entry = match.entry

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("command_palette_best_match"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            // Leading primary accent bar matching approved Stitch design
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(contentCs.primary),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = contentCs.primaryContainer,
                        contentColor = contentCs.onPrimaryContainer,
                        border = look.borderStroke(contentCs.primary),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = iconForEntry(entry),
                                contentDescription = null,
                                tint = contentCs.onPrimaryContainer,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = contentCs.onSurface,
                        )
                        Text(
                            text = entry.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        if (permission == McpToolPermission.OFF || entry.requireConfirmationFloor) {
                            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                            GuardBadge(
                                entryId = entry.id,
                                isOff = permission == McpToolPermission.OFF,
                                requiresConfirm = entry.requireConfirmationFloor,
                            )
                        }
                    }
                    ThemedButton(
                        onClick = onRun,
                        enabled = !disabled && !isExecuting,
                        shape = look.buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = contentCs.primaryContainer,
                            contentColor = contentCs.onPrimaryContainer,
                        ),
                        contentPadding = LocalLinkpointDensity.current.buttonContentPadding,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                            .testTag("command_palette_run_${entry.id}"),
                    ) {
                        Text(
                            text = stringResource(WorldToolsR.string.world_command_palette_run),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Inline editable parameter chips
                if (entry.slots.isNotEmpty()) {
                    Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                    Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                        for (slot in entry.slots) {
                            SlotEditorRow(
                                entryId = entry.id,
                                slot = slot,
                                currentValue = slotValues[slot.key].orEmpty(),
                                onValueChange = { next -> onSlotValueChange(slot.key, next) },
                                onSubmit = if (!disabled && !isExecuting) onRun else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlotEditorRow(
    entryId: String,
    slot: CommandSlotSpec,
    currentValue: String,
    onValueChange: (String) -> Unit,
    onSubmit: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    when (slot.kind) {
        CommandSlotKind.CHOICE -> {
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("command_palette_slot_group_${entryId}_${slot.key}"),
                horizontalArrangement = Arrangement.spacedBy(look.spacingUnit),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (opt in slot.options) {
                    val isSelected = currentValue.equals(opt.value, ignoreCase = true)
                    val chipText = if (isSelected) "${slot.label}: ${opt.label}" else opt.label
                    val chipCd = "${slot.label}: ${opt.label}"
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(look.chipShape)
                            .linkpointBringIntoViewOnFocus()
                            .themedAudioSelectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                shape = look.chipShape,
                                onClick = { onValueChange(opt.value) },
                            )
                            .semantics {
                                contentDescription = chipCd
                            }
                            .testTag("command_palette_slot_${entryId}_${slot.key}_${opt.value}"),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            shape = look.chipShape,
                            containerColor = if (isSelected) cs.primaryContainer else cs.surfaceContainerLow,
                            borderColor = if (isSelected) cs.primary else null,
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Text(
                                text = chipText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    horizontal = LocalLinkpointDensity.current.screenPadding,
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
                                ),
                            )
                        }
                    }
                }
            }
        }

        CommandSlotKind.TEXT,
        CommandSlotKind.NUMBER,
        CommandSlotKind.BOOLEAN,
        -> {
            LinkpointInlineTextField(
                value = currentValue,
                onValueChange = onValueChange,
                fieldLabel = slot.label,
                modifier = Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("command_palette_slot_input_${entryId}_${slot.key}"),
                placeholder = slot.placeholder,
                textStyle = MaterialTheme.typography.bodySmall,
                imeAction = ImeAction.Go,
                onSubmit = onSubmit,
                leadingContent = {
                    Text(
                        text = "${slot.label}:",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                },
            )
        }
    }
}

@Composable
private fun CommandRoutineRow(
    match: CommandPaletteMatch,
    disabled: Boolean,
    onRun: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val entry = match.entry
    val runCd = stringResource(WorldToolsR.string.world_command_palette_run_cd, entry.title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .themedAudioClickable(
                enabled = !disabled,
                role = Role.Button,
                shape = look.tileShape,
                stateTokens = stateTokens,
                onClick = onRun,
            )
            .semantics(mergeDescendants = false) { contentDescription = runCd }
            .padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
            )
            .testTag("command_palette_row_${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(look.badgeShape)
                .background(cs.surfaceContainerHigh),
        ) {
            Icon(
                imageVector = iconForEntry(entry),
                contentDescription = null,
                tint = if (disabled) stateTokens.listRowDisabledIconColor else cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (disabled) stateTokens.listRowDisabledTitleColor else cs.onSurface,
            )
            Text(
                text = entry.description,
                style = MaterialTheme.typography.bodySmall,
                color = if (disabled) stateTokens.listRowDisabledIconColor else cs.onSurfaceVariant,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(look.buttonShape)
                .semantics { if (disabled) disabled() }
                .testTag("command_palette_run_${entry.id}"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.Play,
                contentDescription = null,
                tint = if (disabled) stateTokens.listRowDisabledIconColor else cs.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun CommandActionRow(
    match: CommandPaletteMatch,
    permission: McpToolPermission?,
    disabled: Boolean,
    leadingIconOverride: ImageVector? = null,
    onSelectOrRun: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val entry = match.entry
    val isOff = permission == McpToolPermission.OFF
    val stackBadgeBelow = currentEffectiveFontScale() >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
    val shortcutLabel = entry.shortcutLabel
    val hasTrailingBadge = isOff || entry.requireConfirmationFloor || !shortcutLabel.isNullOrBlank()
    val badgeContent: @Composable () -> Unit = {
        when {
            isOff || entry.requireConfirmationFloor -> {
                GuardBadge(
                    entryId = entry.id,
                    isOff = isOff,
                    requiresConfirm = entry.requireConfirmationFloor,
                )
            }

            !shortcutLabel.isNullOrBlank() -> {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = cs.surfaceContainerHigh,
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = shortcutLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                    )
                }
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .themedAudioClickable(
                enabled = !disabled,
                role = Role.Button,
                shape = look.tileShape,
                stateTokens = stateTokens,
                onClick = onSelectOrRun,
            )
            .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
            .testTag("command_palette_row_${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(look.badgeShape)
                .background(cs.surfaceContainerHigh),
        ) {
            Icon(
                imageVector = leadingIconOverride ?: iconForEntry(entry),
                contentDescription = null,
                tint = if (disabled) stateTokens.listRowDisabledIconColor else cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (disabled) stateTokens.listRowDisabledTitleColor else cs.onSurface,
            )
            Text(
                text = entry.description,
                style = MaterialTheme.typography.bodySmall,
                color = if (disabled) stateTokens.listRowDisabledIconColor else cs.onSurfaceVariant,
            )
            if (stackBadgeBelow && hasTrailingBadge) {
                badgeContent()
            }
        }
        if (!stackBadgeBelow && hasTrailingBadge) {
            badgeContent()
        } else {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun GuardBadge(
    entryId: String,
    isOff: Boolean,
    requiresConfirm: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    if (isOff) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = look.badgeShape,
            containerColor = cs.surfaceContainerHighest,
            modifier = Modifier.testTag("command_palette_badge_off_$entryId"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.spacingUnit),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.BlockBan,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(WorldToolsR.string.world_command_palette_badge_off),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    } else if (requiresConfirm) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = look.badgeShape,
            containerColor = cs.tertiaryContainer,
            contentColor = cs.onTertiaryContainer,
            border = look.borderStroke(cs.tertiary),
            modifier = Modifier.testTag("command_palette_badge_confirm_$entryId"),
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.spacingUnit),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = null,
                    tint = cs.onTertiaryContainer,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(WorldToolsR.string.world_command_palette_badge_confirm),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onTertiaryContainer,
                )
            }
        }
    }
}

@Composable
private fun CommandPaletteApprovalCard(
    approval: McpPendingApproval,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val context = LocalContext.current
    val localizedToolTitle = LocalizedCommandPalette.localizedToolTitle(
        context = context,
        toolName = approval.toolName,
        fallbackTitle = approval.toolTitle,
    )
    val title = stringResource(WorldToolsR.string.world_command_palette_confirm_title, localizedToolTitle)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.tertiaryContainer,
        contentColor = cs.onTertiaryContainer,
        border = look.borderStroke(cs.tertiary),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("command_palette_approval_prompt"),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .linkpointAssertiveAlert(title)
                    .testTag("command_palette_approval_live_alert"),
            )
            Column(
                modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = cs.onTertiaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onTertiaryContainer,
                    )
                }
                if (approval.argumentsSummary.isNotBlank()) {
                    Text(
                        text = approval.argumentsSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onTertiaryContainer,
                    )
                }
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
                    verticalSpacing = density.listSpacing,
                ) {
                    ThemedButton(
                        onClick = onDeny,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("command_palette_approval_deny"),
                    ) {
                        Text(stringResource(WorldToolsR.string.world_command_palette_deny))
                    }
                    ThemedButton(
                        onClick = onApprove,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("command_palette_approval_approve"),
                    ) {
                        Text(stringResource(WorldToolsR.string.world_command_palette_approve_once))
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupedCommandContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun SectionHeading(
    text: String,
    color: Color,
) {
    val configuration = LocalConfiguration.current
    val activeLocale = remember(configuration) {
        val locales = configuration.locales
        if (!locales.isEmpty) locales[0] else Locale.getDefault()
    }
    Text(
        text = text.uppercase(activeLocale),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .semantics { heading() },
    )
}

private fun categoryLabelRes(category: CommandPaletteCategory): Int = when (category) {
    CommandPaletteCategory.ALL -> WorldToolsR.string.world_command_palette_category_all
    CommandPaletteCategory.ROUTINES -> WorldToolsR.string.world_command_palette_category_routines
    CommandPaletteCategory.CAMERA_AND_SKY -> WorldToolsR.string.world_command_palette_category_camera_sky
    CommandPaletteCategory.NAVIGATION -> WorldToolsR.string.world_command_palette_category_navigation
    CommandPaletteCategory.SOCIAL -> WorldToolsR.string.world_command_palette_category_social
    CommandPaletteCategory.SETTINGS -> WorldToolsR.string.world_command_palette_category_settings
}

private fun iconForEntry(entry: CommandPaletteEntry): ImageVector = when (entry.id) {
    "tool:set_weather" -> LinkpointIcons.System.WeatherRain

    "tool:set_eep_environment" -> LinkpointIcons.World.EnvironmentSun

    "tool:set_camera_preset", "tool:set_cinematic_look", "routine:photo_studio" -> LinkpointIcons.Media.Camera

    "routine:privacy_shield", "routine:safety_check" -> LinkpointIcons.System.PermissionsShield

    "tool:rez_prim", "tool:rename_object", "tool:edit_object" -> LinkpointIcons.World.BuildTools

    else -> when (entry.category) {
        CommandPaletteCategory.ROUTINES -> LinkpointIcons.System.EffectsSparkle
        CommandPaletteCategory.CAMERA_AND_SKY -> LinkpointIcons.Media.Camera
        CommandPaletteCategory.NAVIGATION -> LinkpointIcons.World.Compass
        CommandPaletteCategory.SOCIAL -> LinkpointIcons.Comms.Chat
        CommandPaletteCategory.SETTINGS, CommandPaletteCategory.ALL -> LinkpointIcons.System.Sliders
    }
}
