package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ScriptDialogMacroEngine
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogRecordingState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.data.ScriptDialogObjectShortcuts
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun ScriptDialogSheetContent(
    host: ViewerHost,
    dialog: ScriptDialog,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val mutedIds by session.mutedIds.collectAsStateWithLifecycle()
    val muteList by session.muteList.collectAsStateWithLifecycle()
    val dialogHistory by session.dialogHistory.collectAsStateWithLifecycle()
    val recordingState by session.scriptDialogRecording.collectAsStateWithLifecycle()
    val macroReplayState by session.scriptDialogMacroReplay.collectAsStateWithLifecycle()
    val shortcutsRevision by host.scriptDialogShortcutsStore.revision.collectAsStateWithLifecycle()

    val accountScope = remember(host, isConnected) { host.activeScriptDialogAccountScope() }
    val objectShortcuts by produceState(
        initialValue = ScriptDialogObjectShortcuts(),
        accountScope,
        dialog.objectId,
        dialog.objectName,
        dialog.ownerId,
        shortcutsRevision,
    ) {
        value = withContext(ScriptDialogShortcutsIo.dispatcher) {
            host.scriptDialogShortcutsStore.loadForDialog(
                accountScope = accountScope,
                objectId = dialog.objectId,
                objectName = dialog.objectName,
                ownerId = dialog.ownerId,
            )
        }
    }
    val pinnedLabels = remember(objectShortcuts) { objectShortcuts.pinnedButtons.map { it.label } }

    var showHistoryTab by remember { mutableStateOf(false) }
    var showSaveMacroForm by remember { mutableStateOf(false) }
    var macroNameInput by remember { mutableStateOf("") }
    var historyMutedNotice by remember { mutableStateOf<String?>(null) }

    val activeRecording = (recordingState as? ScriptDialogRecordingState.Recording)
        ?.takeIf { it.objectId == dialog.objectId }

    val objectMuted = dialog.objectId in mutedIds ||
        muteList.any { it.type == MuteType.BY_NAME && it.name.equals(dialog.objectName, ignoreCase = true) }
    val ownerId = dialog.ownerId?.takeIf { it != UUID(0, 0) && it != session.selfId }
    val ownerMuted = ownerId != null && ownerId in mutedIds

    val objectFallback = stringResource(R.string.system_dialog_object_fallback)
    val residentFallback = stringResource(UiComponentsR.string.notif_fallback_resident)
    val mutedHistoryMessage = stringResource(R.string.script_dialog_history_muted_notice)
    val stalenessNotice = if (dialog.isReopenedFromHistory) {
        stringResource(R.string.script_dialog_history_staleness_notice)
    } else {
        null
    }

    SystemDialogSheetContainer(
        categoryLabel = if (dialog.isTextBox) {
            stringResource(R.string.system_dialog_category_script_text_box)
        } else {
            stringResource(R.string.system_dialog_category_script_dialog)
        },
        icon = LinkpointIcons.System.DebugConsole,
        queueSize = queueSize,
        onClose = { session.dismissDialog(dialog) },
        modifier = modifier,
        sheetTestTag = "script_dialog_card",
        transitionAudioKey = "script_dialog:${dialog.objectId}:${dialog.channel}",
    ) {
        // Stacked control row below the title bar so labels never truncate on narrow phones.
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("script_dialog_control_bar"),
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = false,
                        label = stringResource(R.string.script_dialog_tab_active),
                        testTag = "script_dialog_tab_active",
                    ),
                    ThemedSegmentedOption(
                        value = true,
                        label = stringResource(R.string.script_dialog_tab_history, dialogHistory.size),
                        testTag = "script_dialog_tab_history",
                    ),
                ),
                selectedValue = showHistoryTab,
                onSelect = { history ->
                    showHistoryTab = history
                    historyMutedNotice = null
                },
                fillMaxWidth = false,
                scrollable = false,
                compact = true,
                minTouchTargetHeight = 48.dp,
            )

            if (!showHistoryTab) {
                val activeRecordingColors = if (activeRecording != null && look.usesWireframeHudChrome) cs.opaqueContainerColors(ContainerTone.TERTIARY) else null
                ThemedSurface(
                    onClick = {
                        if (activeRecording == null) {
                            showSaveMacroForm = false
                            session.startScriptDialogMacroRecording(dialog)
                        } else if (activeRecording.steps.isEmpty()) {
                            session.cancelScriptDialogMacroRecording()
                            showSaveMacroForm = false
                        } else {
                            macroNameInput = activeRecording.steps.last().value.take(ScriptDialogMacroEngine.MAX_MACRO_NAME_CHARS)
                            showSaveMacroForm = true
                        }
                    },
                    shape = look.chipShape,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = activeRecordingColors?.container ?: if (activeRecording != null) cs.themedSubtleContainerTint(ContainerTone.TERTIARY) else cs.surfaceContainerHigh,
                    contentColor = activeRecordingColors?.content ?: if (activeRecording != null) cs.tertiary else cs.onSurface,
                    borderColor = if (activeRecording != null) cs.tertiary else null,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(look.chipShape)
                        .semantics { role = Role.Button }
                        .testTag("script_dialog_record_macro"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(horizontal = look.densityTokens.controlHorizontalPadding, vertical = look.densityTokens.controlVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(look.statusDotShape)
                                .background(activeRecordingColors?.content ?: contentCs.tertiary)
                                .testTag("script_dialog_record_macro_dot"),
                        )
                        Text(
                            text = if (activeRecording != null) {
                                stringResource(R.string.script_dialog_recording_stop_save, activeRecording.steps.size)
                            } else {
                                stringResource(R.string.script_dialog_record_macro)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (activeRecording != null && !showHistoryTab) {
            ThemedSurface(
                shape = look.cardShape,
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerHigh,
                contentColor = cs.onSurface,
                border = look.borderStroke(color = cs.tertiary),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("script_dialog_recording_panel"),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.padding(look.densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
                ) {
                    val stepCount = activeRecording.steps.size
                    Text(
                        text = pluralStringResource(R.plurals.script_dialog_recording_banner, stepCount, stepCount, ScriptDialogMacroEngine.MAX_MACRO_STEPS),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = frostedCs.tertiary,
                    )
                    if (activeRecording.steps.isEmpty()) {
                        Text(
                            text = stringResource(R.string.script_dialog_recording_empty_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = activeRecording.steps.joinToString(" → ") { it.value },
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showSaveMacroForm && activeRecording.steps.isNotEmpty()) {
                        ThemedTextField(
                            value = macroNameInput,
                            onValueChange = { macroNameInput = it.take(ScriptDialogMacroEngine.MAX_MACRO_NAME_CHARS) },
                            label = { Text(stringResource(R.string.script_dialog_macro_name_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("script_dialog_macro_name_input"),
                        )
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = look.densityTokens.itemSpacing,
                            verticalSpacing = look.densityTokens.itemSpacing,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing, Alignment.End),
                        ) {
                            ThemedButton(
                                onClick = {
                                    showSaveMacroForm = false
                                    session.cancelScriptDialogMacroRecording()
                                },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("script_dialog_macro_cancel_save"),
                            ) {
                                Text(stringResource(R.string.script_dialog_macro_cancel))
                            }
                            ThemedButton(
                                onClick = {
                                    val draft = session.finishScriptDialogMacroRecording(macroNameInput)
                                    if (draft != null) {
                                        val macro = ScriptDialogMacro(
                                            id = UUID.randomUUID(),
                                            name = draft.name,
                                            objectId = draft.objectId,
                                            objectName = draft.objectName,
                                            ownerId = draft.ownerId,
                                            steps = draft.steps,
                                            updatedAtEpochMs = System.currentTimeMillis(),
                                        )
                                        host.scope.launch(ScriptDialogShortcutsIo.dispatcher) {
                                            val _ = host.scriptDialogShortcutsStore.saveMacro(
                                                accountScope = accountScope,
                                                macro = macro,
                                            )
                                        }
                                    }
                                    showSaveMacroForm = false
                                    macroNameInput = ""
                                },
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("script_dialog_macro_confirm_save"),
                            ) {
                                Text(stringResource(R.string.script_dialog_macro_save))
                            }
                        }
                    }
                }
            }
        }

        if (showHistoryTab) {
            ScriptDialogHistoryList(
                entries = dialogHistory,
                mutedNotice = historyMutedNotice,
                onReopen = { entry ->
                    if (session.reopenDialogFromHistory(entry)) {
                        historyMutedNotice = null
                        showHistoryTab = false
                    } else {
                        historyMutedNotice = mutedHistoryMessage
                    }
                },
            )
        } else {
            Text(
                text = dialog.objectName.ifBlank { objectFallback },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.linkpointHeading(),
            )
            SystemDialogMetadataBox(
                text = if (dialog.ownerName.isNotBlank()) {
                    stringResource(R.string.shell_root_by, dialog.ownerName)
                } else {
                    ""
                },
            )
            if (dialog.message.isNotBlank()) {
                TranslatableTextBlock(
                    contentKey = "script_dialog:${dialog.objectId}:${dialog.channel}:${dialog.message.hashCode()}",
                    rawText = dialog.message,
                    controller = host.chatTranslationController,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    textColor = cs.onSurface,
                    textModifier = Modifier.testTag("script_dialog_message_text"),
                )
            }
            ScriptDialogInteractionContent(
                dialog = dialog,
                worldInput = host.worldInput,
                isConnected = isConnected,
                reconnectingNotice = reconnectingNotice,
                onSelectButton = { wireIndex ->
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        val _ = session.answerDialog(dialog, wireIndex)
                    }
                },
                onSubmitText = { text ->
                    var sent = false
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        sent = session.answerDialogText(dialog, text)
                    }
                    sent
                },
                pinnedLabels = pinnedLabels,
                onTogglePin = { label ->
                    host.scope.launch(ScriptDialogShortcutsIo.dispatcher) {
                        val _ = host.scriptDialogShortcutsStore.togglePinnedButton(
                            accountScope = accountScope,
                            objectId = dialog.objectId,
                            objectName = dialog.objectName,
                            ownerId = dialog.ownerId,
                            label = label,
                        )
                    }
                },
                macros = objectShortcuts.macros,
                onRunMacro = { macro ->
                    val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                        session.startScriptDialogMacroReplay(
                            macroName = macro.name,
                            steps = macro.steps,
                            activeDialog = dialog,
                        )
                    }
                },
                onDeleteMacro = { macro ->
                    host.scope.launch(ScriptDialogShortcutsIo.dispatcher) {
                        val _ = host.scriptDialogShortcutsStore.deleteMacro(accountScope, macro.id)
                    }
                },
                macroReplayState = macroReplayState,
                onCancelMacroReplay = { session.cancelScriptDialogMacroReplay() },
                onDismissMacroStatus = { session.clearScriptDialogMacroReplayStatus() },
                stalenessNotice = stalenessNotice,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                            if (objectMuted) {
                                session.unmuteEntity(dialog.objectId, dialog.objectName)
                            } else {
                                session.muteEntity(dialog.objectId, dialog.objectName.ifBlank { objectFallback }, isObject = true)
                            }
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_block_object"),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        if (objectMuted) {
                            stringResource(R.string.system_dialog_unblock_object)
                        } else {
                            stringResource(R.string.system_dialog_block_object)
                        },
                    )
                }
                if (ownerId != null) {
                    ThemedButton(
                        onClick = {
                            val _ = runConnectedSessionAction(session, disconnectedMsg, onDisconnected) {
                                if (ownerMuted) {
                                    session.unmuteEntity(ownerId, dialog.ownerName)
                                } else {
                                    session.muteEntity(ownerId, dialog.ownerName.ifBlank { residentFallback }, isObject = false)
                                }
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("script_dialog_block_owner"),
                    ) {
                        Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            if (ownerMuted) {
                                stringResource(R.string.system_dialog_unblock_owner)
                            } else {
                                stringResource(R.string.system_dialog_block_owner)
                            },
                        )
                    }
                }
                ThemedButton(
                    onClick = { session.dismissDialog(dialog) },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_ignore"),
                ) {
                    Text(stringResource(R.string.shell_root_ignore))
                }
            }
        }
    }
}
