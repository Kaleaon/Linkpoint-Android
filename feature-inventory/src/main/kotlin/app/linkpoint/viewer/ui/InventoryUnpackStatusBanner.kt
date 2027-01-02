package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveInventoryUnpackInlineAlertColors
import kotlinx.coroutines.launch
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Compact themed progress/status banner shown at the top of the Inventory tab while
 * unpacking a boxed object (`Unpack Box`).
 */
@Composable
fun InventoryUnpackStatusBanner(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val state by host.unpackProgress.collectAsStateWithLifecycle()
    if (state is UnpackProgressState.Idle) return
    val cs = MaterialTheme.colorScheme

    val (container, content, border) = when (state) {
        is UnpackProgressState.Working -> Triple(cs.secondaryContainer, cs.onSecondaryContainer, cs.secondary)
        is UnpackProgressState.Done -> Triple(cs.primaryContainer, cs.onPrimaryContainer, cs.primary)
        is UnpackProgressState.Unconfirmed -> Triple(cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary)
        is UnpackProgressState.Error -> Triple(cs.errorContainer, cs.onErrorContainer, cs.error)
        UnpackProgressState.Idle -> return
    }

    val unconfirmedState = state as? UnpackProgressState.Unconfirmed
    val doneState = state as? UnpackProgressState.Done
    val doneDestFolderId = doneState?.destFolderId
    var confirmDeleteUnpackedBox by remember(unconfirmedState) { mutableStateOf(false) }
    var showTriageSheet by remember(doneDestFolderId) { mutableStateOf(false) }
    var triageSheetOpenKey by remember(doneDestFolderId) { mutableIntStateOf(0) }
    var lastTriageResult by remember(doneDestFolderId) { mutableStateOf<TriageBatchExecutionResult?>(null) }
    var undoBusy by remember(doneDestFolderId) { mutableStateOf(false) }
    var undoFeedback by remember(doneDestFolderId) { mutableStateOf<String?>(null) }
    val bannerScope = rememberCoroutineScope()
    val undoExecutor = remember(host.session) { ViewerSessionInventoryUndoExecutor(host.session) }
    val undoState by host.inventoryUndoCoordinator.state.collectAsStateWithLifecycle()

    val look = LocalLinkpointLook.current
    val context = LocalContext.current
    val inlineAlertColors = resolveInventoryUnpackInlineAlertColors(
        colorScheme = cs,
        parentContainer = container,
        highContrast = look.highContrast,
    )

    ThemedSurface(
        containerColor = container,
        contentColor = content,
        border = look.borderStroke(color = MaterialTheme.colorScheme.themedBorderTint(border, alpha = 0.65f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .linkpointPoliteStatus()
            .testTag("inventory_unpack_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            when (state) {
                is UnpackProgressState.Working -> LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 20.dp,
                    label = stringResource(FeatureInventoryR.string.unpack_banner_working_label),
                )

                is UnpackProgressState.Done -> Icon(
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = null,
                    tint = content,
                )

                is UnpackProgressState.Unconfirmed -> Icon(
                    imageVector = LinkpointIcons.Status.ErrorOutline,
                    contentDescription = null,
                    tint = content,
                )

                is UnpackProgressState.Error -> Icon(
                    imageVector = LinkpointIcons.Inventory.Object,
                    contentDescription = null,
                    tint = content,
                )

                UnpackProgressState.Idle -> Unit
            }
            Column(modifier = Modifier.weight(1f)) {
                val title = when (val s = state) {
                    is UnpackProgressState.Working -> stringResource(FeatureInventoryR.string.unpack_banner_working_title, s.itemName)
                    is UnpackProgressState.Done -> stringResource(FeatureInventoryR.string.unpack_banner_done_title, s.itemName)
                    is UnpackProgressState.Unconfirmed -> stringResource(FeatureInventoryR.string.unpack_banner_unconfirmed_title)
                    is UnpackProgressState.Error -> stringResource(FeatureInventoryR.string.unpack_banner_error_title, s.itemName)
                    UnpackProgressState.Idle -> ""
                }
                val detail = when (val s = state) {
                    is UnpackProgressState.Working -> s.stepLabel.asString()

                    is UnpackProgressState.Done ->
                        undoFeedback
                            ?: lastTriageResult?.let { result ->
                                when {
                                    result.movedFolderCount > 0 && result.trashedCount > 0 -> pluralStringResource(
                                        FeatureInventoryR.plurals.unpack_triage_done_filed_and_trashed,
                                        result.trashedCount,
                                        result.trashedCount,
                                    )

                                    result.movedFolderCount > 0 -> stringResource(FeatureInventoryR.string.unpack_triage_done_filed)

                                    result.trashedCount > 0 -> pluralStringResource(
                                        FeatureInventoryR.plurals.unpack_triage_done_trashed,
                                        result.trashedCount,
                                        result.trashedCount,
                                    )

                                    else -> s.summary.asString()
                                }
                            }
                            ?: s.summary.asString()

                    is UnpackProgressState.Unconfirmed -> s.reason.asString()

                    is UnpackProgressState.Error -> s.reason.asString()

                    UnpackProgressState.Idle -> ""
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = content,
                )
                val wearWarningText = if (doneState != null && lastTriageResult == null && undoFeedback == null) {
                    doneState.wearWarning?.asString()
                } else {
                    null
                }
                if (!wearWarningText.isNullOrBlank()) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = inlineAlertColors.containerColor,
                        contentColor = inlineAlertColors.contentColor,
                        borderColor = inlineAlertColors.borderColor,
                        allowSurfaceTreatment = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = LocalLinkpointDensity.current.compactSpacing)
                            .linkpointAssertiveAlert()
                            .testTag("inventory_unpack_banner_wear_warning"),
                    ) {
                        Text(
                            text = wearWarningText,
                            style = MaterialTheme.typography.bodySmall,
                            color = inlineAlertColors.contentColor,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.compactSpacing,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            ),
                        )
                    }
                }
                val triageErrorText = if (doneState != null && undoFeedback == null) {
                    lastTriageResult
                        ?.takeIf { it.failedCount > 0 || it.failureDetails.isNotEmpty() }
                        ?.let { result ->
                            result.failureDetails.joinToString("\n").ifBlank {
                                stringResource(FeatureInventoryR.string.world_action_error_request_failed)
                            }
                        }
                } else {
                    null
                }
                if (!triageErrorText.isNullOrBlank()) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = inlineAlertColors.containerColor,
                        contentColor = inlineAlertColors.contentColor,
                        borderColor = inlineAlertColors.borderColor,
                        allowSurfaceTreatment = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = LocalLinkpointDensity.current.compactSpacing)
                            .linkpointAssertiveAlert()
                            .testTag("inventory_unpack_banner_triage_error"),
                    ) {
                        Text(
                            text = triageErrorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = inlineAlertColors.contentColor,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.compactSpacing,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            ),
                        )
                    }
                }
                if (doneState != null && doneState.destFolderId != null) {
                    lastTriageResult?.takeIf { it.failedCount > 0 }?.let { result ->
                        Text(
                            text = if (result.folderMoveFailed) {
                                stringResource(FeatureInventoryR.string.core_notice_inv_move_folder_failed)
                            } else {
                                stringResource(FeatureInventoryR.string.world_action_error_request_failed)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = content,
                        )
                        if (result.folderMoveFailed && result.failedCount > 1) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.world_action_error_request_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = content,
                            )
                        }
                    }
                    val triageCommand = lastTriageResult?.recordedUndoCommand
                    val canUndoTriage = triageCommand != null && undoState.peekUndo === triageCommand
                    val canOpenTriage = lastTriageResult == null ||
                        (lastTriageResult?.failedCount ?: 0) > 0 ||
                        lastTriageResult?.failureDetails?.isNotEmpty() == true
                    FlowRow(
                        modifier = Modifier.padding(top = LocalLinkpointDensity.current.compactSpacing),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        if (canOpenTriage) {
                            ThemedButton(
                                onClick = {
                                    triageSheetOpenKey += 1
                                    showTriageSheet = true
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_unpack_banner_triage_file"),
                                variant = ThemedButtonVariant.PRIMARY,
                                playInteractionSound = false,
                            ) {
                                Text(stringResource(FeatureInventoryR.string.unpack_triage_action_button))
                            }
                        }
                        if (canUndoTriage) {
                            ThemedButton(
                                onClick = {
                                    if (undoBusy) return@ThemedButton
                                    bannerScope.launch {
                                        undoBusy = true
                                        try {
                                            val expected = triageCommand
                                            val outcome = host.inventoryUndoCoordinator.undo(undoExecutor, expected)
                                            if (outcome is InventoryUndoOutcome.Applied) {
                                                lastTriageResult = null
                                                undoFeedback = context.getString(FeatureInventoryR.string.unpack_triage_undone)
                                            }
                                        } finally {
                                            undoBusy = false
                                        }
                                    }
                                },
                                enabled = !undoBusy,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_unpack_banner_undo"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(FeatureInventoryR.string.action_undo), color = content)
                            }
                        }
                    }
                }
                val unconfirmed = state as? UnpackProgressState.Unconfirmed
                if (unconfirmed != null) {
                    FlowRow(
                        modifier = Modifier.padding(top = LocalLinkpointDensity.current.compactSpacing),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = { host.takeUnpackedBox(unconfirmed) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_unpack_banner_take_box"),
                            variant = ThemedButtonVariant.PRIMARY,
                        ) {
                            Text(stringResource(FeatureInventoryR.string.social_info_take_box))
                        }
                        ThemedButton(
                            onClick = { confirmDeleteUnpackedBox = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_unpack_banner_delete_box"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(FeatureInventoryR.string.social_info_delete_box), color = content)
                        }
                    }
                }
            }
            if (state !is UnpackProgressState.Working) {
                ThemedIconButton(
                    onClick = host::dismissUnpackProgress,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("inventory_unpack_banner_dismiss"),
                ) {
                    Icon(LinkpointIcons.Action.Close, contentDescription = stringResource(FeatureInventoryR.string.commerce_inv_dismiss_unpack_cd), tint = content)
                }
            }
        }
    }

    val destFolderId = doneState?.destFolderId
    if (showTriageSheet && destFolderId != null) {
        key(destFolderId, triageSheetOpenKey) {
            PostUnpackTriageSheet(
                host = host,
                folderId = destFolderId,
                sourceBoxItemId = doneState.sourceBoxItemId,
                skippedItemCount = doneState.skippedItemCount,
                onDismiss = { showTriageSheet = false },
                onCompleted = { result ->
                    showTriageSheet = false
                    if (result.hasChanges || result.failedCount > 0 || result.failureDetails.isNotEmpty()) {
                        undoFeedback = null
                        lastTriageResult = result
                    }
                },
            )
        }
    }

    if (confirmDeleteUnpackedBox && unconfirmedState != null) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureInventoryR.string.social_info_delete_box_confirm_title),
            message = if (unconfirmedState.hasNoCopyContents) {
                stringResource(FeatureInventoryR.string.social_info_delete_box_confirm_no_copy_message, unconfirmedState.itemName)
            } else {
                stringResource(FeatureInventoryR.string.social_info_delete_box_confirm_message, unconfirmedState.itemName)
            },
            confirmLabel = stringResource(FeatureInventoryR.string.social_info_delete_box),
            onConfirm = {
                confirmDeleteUnpackedBox = false
                host.deleteUnpackedBox(unconfirmedState)
            },
            onDismiss = { confirmDeleteUnpackedBox = false },
            confirmTestTag = "inventory_unpack_delete_box_confirm",
            dismissTestTag = "inventory_unpack_delete_box_dismiss",
        )
    }
}
