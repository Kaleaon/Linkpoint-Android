package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroHaltReason
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.worldTextInputFocus

internal data class ScriptDialogButtonItem(
    val wireIndex: Int,
    val label: String,
)

internal data class ScriptTextBoxByteState(
    val byteCount: Int,
    val maxBytes: Int = ScriptDialog.MAX_REPLY_BYTES,
) {
    val isOverLimit: Boolean get() = byteCount > maxBytes
    val canSubmit: Boolean get() = byteCount in 0..maxBytes
}

internal object ScriptDialogLayoutLogic {
    const val GRID_COLUMNS = 3

    /**
     * Arrange visible `llDialog` buttons into rows of up to [GRID_COLUMNS] columns ordered
     * bottom-to-top, matching the official Second Life viewer:
     * - Wire indices `0, 1, 2` sit on the bottom row (left to right)
     * - Wire indices `3, 4, 5` sit on the next row up, etc.
     * - For 12 buttons, the top row is `[9, 10, 11]` and the bottom row is `[0, 1, 2]`.
     * Each item retains its original wire index in [ScriptDialog.effectiveButtons].
     */
    fun buildButtonRows(dialog: ScriptDialog): List<List<ScriptDialogButtonItem>> {
        val items = dialog.effectiveButtons.mapIndexedNotNull { index, label ->
            if (dialog.isTextBox && index == dialog.textBoxIndex) {
                null
            } else {
                ScriptDialogButtonItem(wireIndex = index, label = label)
            }
        }
        if (items.isEmpty()) return emptyList()
        return items.chunked(GRID_COLUMNS).asReversed()
    }

    /**
     * Resolves pinned button labels that match buttons present on [dialog], preserving the
     * pinned order and each button's original wire index.
     */
    fun resolvePinnedItems(
        dialog: ScriptDialog,
        pinnedLabels: List<String>,
    ): List<ScriptDialogButtonItem> {
        if (dialog.isTextBox || pinnedLabels.isEmpty()) return emptyList()
        val indexByLabel = LinkedHashMap<String, Int>()
        dialog.effectiveButtons.forEachIndexed { index, label ->
            if (!indexByLabel.containsKey(label)) {
                indexByLabel[label] = index
            }
        }
        return pinnedLabels.mapNotNull { label ->
            val wireIndex = indexByLabel[label] ?: return@mapNotNull null
            ScriptDialogButtonItem(wireIndex = wireIndex, label = label)
        }
    }

    fun measureTextBoxBytes(
        text: String,
        maxBytes: Int = ScriptDialog.MAX_REPLY_BYTES,
    ): ScriptTextBoxByteState = ScriptTextBoxByteState(
        byteCount = text.toByteArray(Charsets.UTF_8).size,
        maxBytes = maxBytes,
    )
}

/**
 * Shared interactive body for both `llDialog` (3-column bottom-to-top button grid) and
 * `llTextBox` (live UTF-8 byte counter against [ScriptDialog.MAX_REPLY_BYTES] with inline error).
 * Reused by both [SystemDialogSheetHost] and [NotificationCenterUi] to prevent UI drift.
 */
@Composable
internal fun ScriptDialogInteractionContent(
    dialog: ScriptDialog,
    worldInput: WorldInputController,
    isConnected: Boolean,
    onSelectButton: (wireIndex: Int) -> Unit,
    onSubmitText: (text: String) -> Boolean,
    modifier: Modifier = Modifier,
    reconnectingNotice: String? = null,
    secondaryTextBoxAction: (@Composable RowScope.() -> Unit)? = null,
    pinnedLabels: List<String> = emptyList(),
    onTogglePin: ((label: String) -> Unit)? = null,
    macros: List<ScriptDialogMacro> = emptyList(),
    onRunMacro: ((ScriptDialogMacro) -> Unit)? = null,
    onDeleteMacro: ((ScriptDialogMacro) -> Unit)? = null,
    macroReplayState: ScriptDialogMacroReplayState = ScriptDialogMacroReplayState.Idle,
    onCancelMacroReplay: (() -> Unit)? = null,
    onDismissMacroStatus: (() -> Unit)? = null,
    stalenessNotice: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pinnedSet = remember(pinnedLabels) { pinnedLabels.toSet() }
    val pinnedItems = remember(dialog, pinnedLabels) {
        ScriptDialogLayoutLogic.resolvePinnedItems(dialog, pinnedLabels)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "script_dialog_reconnecting_banner")
        } else if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = reconnectingNotice,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("script_dialog_disconnected_notice"),
            )
        }

        if (!stalenessNotice.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = stalenessNotice,
                tone = StatusBadgeTone.NEUTRAL,
                icon = LinkpointIcons.Nav.History,
                liveRegionMode = null,
                modifier = Modifier
                    .semantics(mergeDescendants = true) {}
                    .testTag("script_dialog_staleness_notice"),
            )
        }

        ScriptDialogMacroReplayBanner(
            replayState = macroReplayState,
            onCancel = onCancelMacroReplay,
            onDismissStatus = onDismissMacroStatus,
        )

        if (dialog.isTextBox) {
            var typed by remember(dialog) { mutableStateOf("") }
            val byteState = remember(typed) { ScriptDialogLayoutLogic.measureTextBoxBytes(typed) }
            val overLimitMessage = if (byteState.isOverLimit) {
                "Reply exceeds the ${byteState.maxBytes}-byte UTF-8 limit."
            } else {
                null
            }

            ThemedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text(stringResource(R.string.shell_notification_center_response)) },
                singleLine = false,
                minLines = 2,
                maxLines = 6,
                isError = byteState.isOverLimit,
                errorMessage = overLimitMessage,
                supportingText = {
                    Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.world_script_dialog_byte_count,
                                byteState.maxBytes,
                                byteState.byteCount,
                                byteState.maxBytes,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (byteState.isOverLimit) {
                                cs.error
                            } else {
                                cs.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("script_dialog_textbox_byte_counter"),
                        )
                        if (byteState.isOverLimit) {
                            ThemedInlineStatusBanner(
                                message = overLimitMessage.orEmpty(),
                                tone = StatusBadgeTone.ERROR,
                                textStyle = MaterialTheme.typography.labelSmall,
                                liveRegionMode = LiveRegionMode.Polite,
                                modifier = Modifier.testTag("script_dialog_textbox_error"),
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(worldInput)
                    .testTag("script_dialog_textbox_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (isConnected && byteState.canSubmit && onSubmitText(typed)) {
                            typed = ""
                        }
                    },
                    enabled = isConnected && byteState.canSubmit,
                    modifier = Modifier
                        .then(if (secondaryTextBoxAction != null) Modifier.weight(1f) else Modifier)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_textbox_submit"),
                ) {
                    Text(stringResource(R.string.shell_notification_center_submit))
                }
                secondaryTextBoxAction?.invoke(this)
            }
        } else {
            if (macros.isNotEmpty() || pinnedItems.isNotEmpty()) {
                ScriptDialogShortcutDeck(
                    macros = macros,
                    pinnedItems = pinnedItems,
                    isConnected = isConnected,
                    isReplayRunning = macroReplayState is ScriptDialogMacroReplayState.Running,
                    onRunMacro = onRunMacro,
                    onDeleteMacro = onDeleteMacro,
                    onSelectButton = onSelectButton,
                    onUnpinLabel = onTogglePin,
                )
            }

            val rows = remember(dialog) { ScriptDialogLayoutLogic.buildButtonRows(dialog) }
            val pinnedIndicatorCd = stringResource(R.string.script_dialog_pinned_indicator_cd)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("script_dialog_button_grid"),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                rows.forEachIndexed { rowIndex, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("script_dialog_button_row_$rowIndex"),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        row.forEach { item ->
                            val isPinned = item.label in pinnedSet
                            if (onTogglePin != null) {
                                val selectButtonCd = stringResource(R.string.script_dialog_select_button_cd, item.label)
                                val longClickLabel = if (isPinned) {
                                    stringResource(R.string.script_dialog_unpin_action_cd, item.label)
                                } else {
                                    stringResource(R.string.script_dialog_pin_action_cd, item.label)
                                }
                                val buttonInteractionSource = remember { MutableInteractionSource() }
                                ThemedSurface(
                                    shape = look.buttonShape,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = if (isConnected) {
                                        cs.surfaceContainerHigh
                                    } else {
                                        cs.surfaceContainerLow
                                    },
                                    contentColor = if (isConnected) {
                                        cs.onSurface
                                    } else {
                                        cs.onSurface.copy(alpha = 0.38f)
                                    },
                                    border = if (isPinned) {
                                        look.borderStroke(
                                            color = cs.primary,
                                            enforceContrast = isConnected,
                                        )
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(look.buttonShape),
                                ) {
                                    val contentCs = MaterialTheme.colorScheme
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp),
                                        verticalAlignment = Alignment.CenterVertically,

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                                .themedInteractiveState(
                                                    interactionSource = buttonInteractionSource,
                                                    enabled = isConnected,
                                                    shape = look.buttonShape,
                                                )
                                                .audioCombinedClickable(
                                                    interactionSource = buttonInteractionSource,
                                                    indication = LocalIndication.current,
                                                    enabled = isConnected,
                                                    role = Role.Button,
                                                    onClickLabel = selectButtonCd,
                                                    onLongClickLabel = longClickLabel,
                                                    onClick = { onSelectButton(item.wireIndex) },
                                                    onLongClick = { onTogglePin(item.label) },
                                                )
                                                .padding(
                                                    start = look.densityTokens.compactSpacing,
                                                    end = look.densityTokens.microSpacing,
                                                    top = look.densityTokens.controlVerticalPadding,
                                                    bottom = look.densityTokens.controlVerticalPadding,
                                                )
                                                .testTag("script_dialog_button_${item.wireIndex}"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = item.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = { onTogglePin(item.label) },
                                            enabled = isConnected,
                                            checked = isPinned,
                                            stateDescription = if (isPinned) pinnedIndicatorCd else null,
                                            activeContainer = false,
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("script_dialog_button_pin_${item.wireIndex}"),
                                        ) {

                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                                .themedInteractiveState(
                                                    interactionSource = buttonInteractionSource,
                                                    enabled = isConnected,
                                                    shape = look.buttonShape,
                                                )
                                                .audioCombinedClickable(
                                                    interactionSource = buttonInteractionSource,
                                                    indication = LocalIndication.current,
                                                    enabled = isConnected,
                                                    role = Role.Button,
                                                    onClickLabel = selectButtonCd,
                                                    onLongClickLabel = longClickLabel,
                                                    onClick = { onSelectButton(item.wireIndex) },
                                                    onLongClick = { onTogglePin(item.label) },
                                                )
                                                .padding(
                                                    start = look.densityTokens.itemSpacing,
                                                    end = look.densityTokens.microSpacing,
                                                    top = look.densityTokens.controlVerticalPadding,
                                                    bottom = look.densityTokens.controlVerticalPadding,
                                                )
                                                .testTag("script_dialog_button_${item.wireIndex}"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = item.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = { onTogglePin(item.label) },
                                            enabled = isConnected,
                                            checked = isPinned,
                                            stateDescription = if (isPinned) pinnedIndicatorCd else null,
                                            activeContainer = false,
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("script_dialog_button_pin_${item.wireIndex}"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.Pin,
                                                contentDescription = longClickLabel,
                                                tint = when {
                                                    !isConnected -> contentCs.onSurface.copy(alpha = 0.38f)
                                                    isPinned -> contentCs.primary
                                                    else -> contentCs.onSurfaceVariant
                                                },

                                                contentDescription = longClickLabel,
                                                tint = if (isPinned) contentCs.primary else contentCs.onSurfaceVariant,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .then(
                                                        if (isPinned) {
                                                            Modifier.testTag("script_dialog_button_pin_indicator_${item.wireIndex}")
                                                        } else {
                                                            Modifier
                                                        },
                                                    ),
                                            )
                                        }
                                    }
                                }
                            } else {
                                ThemedButton(
                                    onClick = { onSelectButton(item.wireIndex) },
                                    enabled = isConnected,
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("script_dialog_button_${item.wireIndex}"),
                                ) {
                                    Text(
                                        text = item.label,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        repeat(ScriptDialogLayoutLogic.GRID_COLUMNS - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScriptDialogShortcutDeck(
    macros: List<ScriptDialogMacro>,
    pinnedItems: List<ScriptDialogButtonItem>,
    isConnected: Boolean,
    isReplayRunning: Boolean,
    onRunMacro: ((ScriptDialogMacro) -> Unit)?,
    onDeleteMacro: ((ScriptDialogMacro) -> Unit)?,
    onSelectButton: (wireIndex: Int) -> Unit,
    onUnpinLabel: ((label: String) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("script_dialog_shortcut_deck"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        Text(
            text = stringResource(R.string.script_dialog_shortcuts_heading),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        if (macros.isNotEmpty()) {
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("script_dialog_macro_row"),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
            ) {
                macros.forEachIndexed { index, macro ->
                    val runMacroCd = stringResource(R.string.script_dialog_run_macro_cd, macro.name)
                    val deleteCd = stringResource(R.string.script_dialog_delete_macro_cd, macro.name)
                    val chipEnabled = isConnected && !isReplayRunning && onRunMacro != null
                    val macroInteractionSource = remember { MutableInteractionSource() }
                    val macroContentColor = if (chipEnabled) cs.primary else cs.onSurfaceVariant

                        contentColor = chipContentColor,
                        border = look.borderStroke(color = cs.primary, enforceContrast = chipEnabled),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(look.chipShape),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .linkpointBringIntoViewOnFocus()
                                    .themedInteractiveState(
                                        interactionSource = macroInteractionSource,
                                        enabled = chipEnabled,
                                        shape = look.chipShape,
                                    )
                                    .audioCombinedClickable(
                                        interactionSource = macroInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = chipEnabled,
                                        role = Role.Button,
                                        onClickLabel = runMacroCd,
                                        onLongClickLabel = if (onDeleteMacro != null) deleteCd else null,
                                        onClick = { onRunMacro?.invoke(macro) },
                                        onLongClick = onDeleteMacro?.let { { it(macro) } },
                                    )
                                    .padding(
                                        start = look.densityTokens.controlHorizontalPadding,
                                        end = if (onDeleteMacro != null) look.densityTokens.microSpacing else look.densityTokens.controlHorizontalPadding,
                                        top = look.densityTokens.controlVerticalPadding,
                                        bottom = look.densityTokens.controlVerticalPadding,
                                    )
                                    .testTag("script_dialog_macro_chip_$index"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Media.Play,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.script_dialog_macro_chip_label,
                                        macro.steps.size,
                                        macro.name,
                                        macro.steps.size,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (onDeleteMacro != null) {
                                ThemedIconButton(
                                    onClick = { onDeleteMacro(macro) },
                                    enabled = chipEnabled,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .linkpointBringIntoViewOnFocus()
                                        .testTag("script_dialog_macro_delete_$index"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = deleteCd,
                                        tint = macroContentColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .linkpointBringIntoViewOnFocus()
                                    .themedInteractiveState(
                                        interactionSource = macroInteractionSource,
                                        enabled = chipEnabled,
                                        shape = look.chipShape,
                                    )
                                    .audioCombinedClickable(
                                        interactionSource = macroInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = chipEnabled,
                                        role = Role.Button,
                                        onClickLabel = runMacroCd,
                                        onLongClickLabel = if (onDeleteMacro != null) deleteCd else null,
                                        onClick = { onRunMacro?.invoke(macro) },
                                        onLongClick = onDeleteMacro?.let { { it(macro) } },
                                    )
                                    .padding(
                                        start = look.densityTokens.controlHorizontalPadding,
                                        end = if (onDeleteMacro != null) {
                                            look.densityTokens.microSpacing
                                        } else {
                                            look.densityTokens.controlHorizontalPadding
                                        },
                                        top = look.densityTokens.controlVerticalPadding,
                                        bottom = look.densityTokens.controlVerticalPadding,
                                    )
                                    .testTag("script_dialog_macro_chip_$index"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Media.Play,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.script_dialog_macro_chip_label,
                                        macro.steps.size,
                                        macro.name,
                                        macro.steps.size,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (onDeleteMacro != null) {
                                ThemedIconButton(
                                    onClick = { onDeleteMacro(macro) },
                                    enabled = chipEnabled,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .linkpointBringIntoViewOnFocus()
                                        .testTag("script_dialog_macro_delete_$index"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = deleteCd,
                                        tint = chipContentColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (pinnedItems.isNotEmpty()) {
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("script_dialog_pinned_row"),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.itemSpacing),
            ) {
                pinnedItems.forEach { item ->
                    val selectButtonCd = stringResource(R.string.script_dialog_select_button_cd, item.label)
                    val unpinCd = stringResource(R.string.script_dialog_unpin_action_cd, item.label)
                    val pinnedInteractionSource = remember { MutableInteractionSource() }
                    val pinnedContentColor = if (isConnected) cs.primary else cs.onSurfaceVariant
                    ThemedSurface(
                        shape = look.chipShape,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.themedSurfaceTint(cs.primaryContainer, alpha = if (isConnected) 0.20f else 0.10f),
                        contentColor = pinnedContentColor,
                        border = look.borderStroke(color = cs.primary, enforceContrast = isConnected),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(look.chipShape),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .linkpointBringIntoViewOnFocus()
                                    .themedInteractiveState(
                                        interactionSource = pinnedInteractionSource,
                                        enabled = isConnected,
                                        shape = look.chipShape,
                                    )
                                    .audioCombinedClickable(
                                        interactionSource = pinnedInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = isConnected,
                                        role = Role.Button,
                                        onClickLabel = selectButtonCd,
                                        onLongClickLabel = if (onUnpinLabel != null) unpinCd else null,
                                        onClick = { onSelectButton(item.wireIndex) },
                                        onLongClick = onUnpinLabel?.let { { it(item.label) } },
                                    )
                                    .padding(
                                        start = look.densityTokens.controlHorizontalPadding,
                                        end = if (onUnpinLabel != null) look.densityTokens.microSpacing else look.densityTokens.controlHorizontalPadding,
                                        top = look.densityTokens.controlVerticalPadding,
                                        bottom = look.densityTokens.controlVerticalPadding,
                                    )
                                    .testTag("script_dialog_pinned_chip_${item.wireIndex}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Pin,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (onUnpinLabel != null) {
                                ThemedIconButton(
                                    onClick = { onUnpinLabel(item.label) },
                                    enabled = isConnected,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .linkpointBringIntoViewOnFocus()
                                        .testTag("script_dialog_pinned_unpin_${item.wireIndex}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = unpinCd,
                                        tint = pinnedContentColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .linkpointBringIntoViewOnFocus()
                                    .themedInteractiveState(
                                        interactionSource = pinnedInteractionSource,
                                        enabled = isConnected,
                                        shape = look.chipShape,
                                    )
                                    .audioCombinedClickable(
                                        interactionSource = pinnedInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = isConnected,
                                        role = Role.Button,
                                        onClickLabel = selectButtonCd,
                                        onLongClickLabel = if (onUnpinLabel != null) unpinCd else null,
                                        onClick = { onSelectButton(item.wireIndex) },
                                        onLongClick = onUnpinLabel?.let { { it(item.label) } },
                                    )
                                    .padding(
                                        start = look.densityTokens.controlHorizontalPadding,
                                        end = if (onUnpinLabel != null) {
                                            look.densityTokens.microSpacing
                                        } else {
                                            look.densityTokens.controlHorizontalPadding
                                        },
                                        top = look.densityTokens.controlVerticalPadding,
                                        bottom = look.densityTokens.controlVerticalPadding,
                                    )
                                    .testTag("script_dialog_pinned_chip_${item.wireIndex}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Pin,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (onUnpinLabel != null) {
                                ThemedIconButton(
                                    onClick = { onUnpinLabel(item.label) },
                                    enabled = isConnected,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .linkpointBringIntoViewOnFocus()
                                        .testTag("script_dialog_pinned_unpin_${item.wireIndex}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = unpinCd,
                                        tint = pinnedContentColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScriptDialogMacroReplayBanner(
    replayState: ScriptDialogMacroReplayState,
    onCancel: (() -> Unit)?,
    onDismissStatus: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (replayState is ScriptDialogMacroReplayState.Idle) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isError = replayState is ScriptDialogMacroReplayState.Halted &&
        replayState.reason != ScriptDialogMacroHaltReason.CANCELLED
    val message = when (replayState) {
        ScriptDialogMacroReplayState.Idle -> ""

        is ScriptDialogMacroReplayState.Running -> stringResource(
            R.string.script_dialog_macro_running,
            replayState.macroName,
            replayState.displayStepNumber,
            replayState.totalSteps,
        )

        is ScriptDialogMacroReplayState.Completed -> pluralStringResource(
            R.plurals.script_dialog_macro_completed,
            replayState.stepsExecuted,
            replayState.macroName,
            replayState.stepsExecuted,
        )

        is ScriptDialogMacroReplayState.Halted -> when (replayState.reason) {
            ScriptDialogMacroHaltReason.MISSING_BUTTON -> stringResource(
                R.string.script_dialog_macro_halted_missing,
                replayState.macroName,
                replayState.expectedValue.orEmpty(),
            )

            ScriptDialogMacroHaltReason.TEXT_BOX_MISMATCH -> stringResource(
                R.string.script_dialog_macro_halted_textbox,
                replayState.macroName,
            )

            ScriptDialogMacroHaltReason.TIMEOUT -> stringResource(
                R.string.script_dialog_macro_halted_timeout,
                replayState.macroName,
            )

            ScriptDialogMacroHaltReason.DISCONNECTED -> stringResource(
                R.string.script_dialog_macro_halted_disconnected,
                replayState.macroName,
            )

            ScriptDialogMacroHaltReason.DIFFERENT_OBJECT -> stringResource(
                R.string.script_dialog_macro_halted_different_object,
                replayState.macroName,
            )

            ScriptDialogMacroHaltReason.MUTED -> stringResource(
                R.string.script_dialog_macro_halted_muted,
                replayState.macroName,
            )

            ScriptDialogMacroHaltReason.REPLY_FAILED -> stringResource(
                R.string.script_dialog_macro_halted_failed,
                replayState.macroName,
            )

            ScriptDialogMacroHaltReason.CANCELLED -> stringResource(
                R.string.script_dialog_macro_halted_cancelled,
                replayState.macroName,
            )
        }
    }
    ThemedInlineStatusBanner(
        message = message,
        tone = if (isError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
        icon = null,
        liveRegionMode = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
        modifier = modifier.testTag("script_dialog_macro_replay_status"),
        trailingAction = if (replayState is ScriptDialogMacroReplayState.Running && onCancel != null) {
            {
                ThemedButton(
                    onClick = onCancel,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_macro_stop"),
                ) {
                    Text(stringResource(R.string.script_dialog_macro_stop))
                }
            }
        } else if (replayState !is ScriptDialogMacroReplayState.Running && onDismissStatus != null) {
            {
                ThemedButton(
                    onClick = onDismissStatus,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_dialog_macro_dismiss_status"),
                ) {
                    Text(stringResource(R.string.shell_notification_center_dismiss))
                }
            }
        } else {
            null
        },
    )
}
