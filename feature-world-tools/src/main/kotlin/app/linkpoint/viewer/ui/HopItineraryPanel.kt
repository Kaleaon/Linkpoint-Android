package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.DecodedHopTour
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * PlacesDrawer "Tours" tab content for creating, renaming, reordering, duplicating, deleting,
 * running, sharing (QR / SLURL list), and importing persistent multi-stop hop itineraries.
 */
@Composable
fun ColumnScope.HopItineraryPanel(
    state: HopItineraryUiState,
    canTeleport: Boolean,
    onCreateItinerary: (String) -> Unit,
    onRenameItinerary: (String, String) -> Unit,
    onMoveItinerary: (String, Int) -> Unit,
    onDuplicateItinerary: (String) -> Unit,
    onDeleteItinerary: (String) -> Unit,
    onStartItinerary: (String) -> Unit,
    onExitItinerary: () -> Unit,
    onToggleStopVisited: (String, String) -> Unit,
    onMoveStop: (String, String, Int) -> Unit,
    onRemoveStop: (String, String) -> Unit,
    onTeleportToStop: (String, String) -> Unit,
    onImportTour: (DecodedHopTour) -> Unit,
    onStatusMessage: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<HopItinerary?>(null) }
    var shareTarget by remember { mutableStateOf<HopItinerary?>(null) }
    var deleteTarget by remember { mutableStateOf<HopItinerary?>(null) }
    var showImportDialog by rememberSaveable { mutableStateOf(false) }

    val importedStatusTemplate = stringResource(WorldToolsR.string.hop_itinerary_imported_status_template)
    val copiedBundleMsg = stringResource(WorldToolsR.string.hop_itinerary_copied_bundle)
    val invalidImportMsg = stringResource(WorldToolsR.string.hop_itinerary_import_invalid)

    val launchTourQrScanner = FeatureSettingsHostBridge.host.rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            when (payload) {
                is PairingPayload.HopTour -> {
                    onImportTour(payload.tour)
                    showImportDialog = false
                    onStatusMessage(
                        importedStatusTemplate.format(payload.tour.name, payload.tour.stops.size),
                        false,
                    )
                }

                is PairingPayload.Slurl -> {
                    val decoded = HopTourShareCodec.decode(payload.rawUrl)
                    if (decoded != null) {
                        onImportTour(decoded)
                        showImportDialog = false
                        onStatusMessage(
                            importedStatusTemplate.format(decoded.name, decoded.stops.size),
                            false,
                        )
                    } else {
                        onStatusMessage(invalidImportMsg, true)
                    }
                }

                else -> onStatusMessage(invalidImportMsg, true)
            }
        },
        onScanError = { msg -> onStatusMessage(msg, true) },
    )

    ThemedFlowActionRow(
        modifier = modifier.fillMaxWidth(),
        horizontalSpacing = 8.dp,
        verticalSpacing = 8.dp,
    ) {
        ThemedButton(
            onClick = { showCreateDialog = true },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("hop_itinerary_create_button"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(WorldToolsR.string.hop_itinerary_new_tour))
        }
        ThemedButton(
            onClick = { showImportDialog = true },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("hop_itinerary_import_button"),
        ) {
            Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(WorldToolsR.string.hop_itinerary_import_tour))
        }
    }

    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))

    if (state.itineraries.isEmpty()) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("hop_itinerary_empty_state"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(WorldToolsR.string.hop_itinerary_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
            )
        }
    } else {
        val renderItineraryCard: @Composable (Int, HopItinerary) -> Unit = { index, itinerary ->
            val isActive = state.activeItineraryId == itinerary.id
            HopItineraryCard(
                itinerary = itinerary,
                index = index,
                totalCount = state.itineraries.size,
                isActive = isActive,
                canTeleport = canTeleport,
                onStart = { onStartItinerary(itinerary.id) },
                onExit = onExitItinerary,
                onShare = { shareTarget = itinerary },
                onRename = { renameTarget = itinerary },
                onMoveUp = { onMoveItinerary(itinerary.id, -1) },
                onMoveDown = { onMoveItinerary(itinerary.id, 1) },
                onDuplicate = { onDuplicateItinerary(itinerary.id) },
                onDelete = { deleteTarget = itinerary },
                onToggleStopVisited = { stopId -> onToggleStopVisited(itinerary.id, stopId) },
                onMoveStop = { stopId, delta -> onMoveStop(itinerary.id, stopId, delta) },
                onRemoveStop = { stopId -> onRemoveStop(itinerary.id, stopId) },
                onTeleportToStop = { stopId -> onTeleportToStop(itinerary.id, stopId) },
            )
        }
        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        val bottomPadding = LocalLinkpointDensity.current.cardPadding
        if (LocalCompactChromeUnifiedScroll.current) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = bottomPadding)
                    .testTag("hop_itinerary_list"),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                state.itineraries.forEachIndexed { index, itinerary ->
                    renderItineraryCard(index, itinerary)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("hop_itinerary_list"),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
                contentPadding = PaddingValues(bottom = bottomPadding),
            ) {
                itemsIndexed(state.itineraries, key = { _, item -> item.id }) { index, itinerary ->
                    renderItineraryCard(index, itinerary)
                }
            }
        }
    }

    if (showCreateDialog) {
        HopItineraryNameDialog(
            title = stringResource(WorldToolsR.string.hop_itinerary_create_dialog_title),
            initialName = "",
            confirmLabel = stringResource(WorldToolsR.string.hop_itinerary_create_confirm),
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                onCreateItinerary(name)
                showCreateDialog = false
            },
        )
    }

    renameTarget?.let { target ->
        HopItineraryNameDialog(
            title = stringResource(WorldToolsR.string.hop_itinerary_rename_dialog_title),
            initialName = target.name,
            confirmLabel = stringResource(UiComponentsR.string.world_map_bookmark_save),
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRenameItinerary(target.id, newName)
                renameTarget = null
            },
        )
    }

    if (showImportDialog) {
        HopItineraryImportDialog(
            onDismiss = { showImportDialog = false },
            onScanQr = launchTourQrScanner,
            onImportRawText = { rawText ->
                val decoded = HopTourShareCodec.decode(rawText)
                if (decoded != null) {
                    onImportTour(decoded)
                    showImportDialog = false
                    onStatusMessage(
                        importedStatusTemplate.format(decoded.name, decoded.stops.size),
                        false,
                    )
                    true
                } else {
                    false
                }
            },
        )
    }

    deleteTarget?.let { target ->
        val isActiveTarget = state.activeItineraryId == target.id
        val stopCount = target.stops.size
        val baseMessage = if (stopCount == 0) {
            stringResource(WorldToolsR.string.hop_itinerary_delete_confirm_message_empty, target.name)
        } else {
            pluralStringResource(
                WorldToolsR.plurals.hop_itinerary_delete_confirm_message,
                stopCount,
                target.name,
                stopCount,
            )
        }
        val message = if (isActiveTarget) {
            stringResource(WorldToolsR.string.hop_itinerary_delete_confirm_active_warning, baseMessage)
        } else {
            baseMessage
        }
        ConfirmDestructiveDialog(
            title = stringResource(WorldToolsR.string.hop_itinerary_delete_confirm_title),
            message = message,
            confirmLabel = stringResource(WorldToolsR.string.hop_itinerary_action_delete),
            dismissLabel = stringResource(UiComponentsR.string.action_cancel),
            confirmTestTag = "hop_itinerary_delete_confirm",
            dismissTestTag = "hop_itinerary_delete_dismiss",
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDeleteItinerary(target.id)
            },
        )
    }

    shareTarget?.let { itinerary ->
        val plainTextBundle = remember(itinerary) { HopTourShareCodec.encodePlainText(itinerary) }
        val qrPayload = remember(itinerary) { HopTourShareCodec.encodeQrPayload(itinerary) }
        QrPairingSheet(
            title = stringResource(WorldToolsR.string.hop_itinerary_share_sheet_title, itinerary.name),
            qrPayload = qrPayload,
            summaryRows = listOf(
                QrSummaryRow(
                    stringResource(WorldToolsR.string.hop_itinerary_share_summary_stops),
                    itinerary.stops.size.toString(),
                ),
                QrSummaryRow(
                    stringResource(WorldToolsR.string.hop_itinerary_share_summary_preview),
                    itinerary.stops.take(3).joinToString(" -> ") { it.title },
                ),
            ),
            isSensitive = false,
            copyActionLabel = stringResource(WorldToolsR.string.hop_itinerary_copy_slurl_list),
            onCopyClick = {
                scope.launch {
                    clipboard.setClipEntry(
                        ClipData.newPlainText(itinerary.name, plainTextBundle).toClipEntry(),
                    )
                }
                onStatusMessage(copiedBundleMsg, false)
            },
            onDismiss = { shareTarget = null },
        )
    }
}

@Composable
private fun HopItineraryCard(
    itinerary: HopItinerary,
    index: Int,
    totalCount: Int,
    isActive: Boolean,
    canTeleport: Boolean,
    onStart: () -> Unit,
    onExit: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onToggleStopVisited: (String) -> Unit,
    onMoveStop: (String, Int) -> Unit,
    onRemoveStop: (String) -> Unit,
    onTeleportToStop: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    var menuExpanded by remember { mutableStateOf(false) }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = if (isActive) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow,
        border = if (isActive) {
            look.borderStroke(color = cs.primary, width = look.emphasisBorderWidth(1.5.dp))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hop_itinerary_card_${itinerary.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            AdaptiveContentActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                content = {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = itinerary.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                WorldToolsR.string.hop_itinerary_progress_summary,
                                itinerary.visitedCount,
                                itinerary.stops.size,
                                itinerary.deferredCount,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    ThemedButton(
                        onClick = if (isActive) onExit else onStart,
                        enabled = isActive || itinerary.stops.isNotEmpty(),
                        variant = if (isActive) ThemedButtonVariant.OUTLINED else ThemedButtonVariant.PRIMARY,
                        selected = isActive,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 0.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("hop_itinerary_start_${itinerary.id}"),
                    ) {
                        Icon(
                            imageVector = if (isActive) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                if (isActive) WorldToolsR.string.hop_itinerary_hud_exit else WorldToolsR.string.hop_itinerary_start_tour,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    ThemedIconButton(
                        onClick = onShare,
                        enabled = itinerary.stops.isNotEmpty(),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("hop_itinerary_share_${itinerary.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.QrCode,
                            contentDescription = stringResource(WorldToolsR.string.hop_itinerary_share_tour_cd, itinerary.name),
                            tint = contentCs.primary,
                        )
                    }

                    Box {
                        ThemedIconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("hop_itinerary_more_${itinerary.id}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoreVertical,
                                contentDescription = stringResource(WorldToolsR.string.hop_itinerary_actions_cd, itinerary.name),
                                tint = contentCs.onSurfaceVariant,
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_rename)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onRename()
                                },
                            )
                            if (index > 0) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_move_up)) },
                                    leadingIcon = { Icon(LinkpointIcons.Nav.ArrowUpward, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onMoveUp()
                                    },
                                )
                            }
                            if (index < totalCount - 1) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_move_down)) },
                                    leadingIcon = { Icon(LinkpointIcons.Nav.ArrowDownward, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onMoveDown()
                                    },
                                )
                            }
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_duplicate)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onDuplicate()
                                },
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_delete)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Trash, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                modifier = Modifier.testTag("hop_itinerary_delete_action_${itinerary.id}"),
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                },
                            )
                        }
                    }
                },
            )

            if (itinerary.stops.isEmpty()) {
                LinkpointStateBlock(
                    kind = StateBlockKind.EMPTY,
                    surface = StateBlockSurface.INLINE,
                    icon = LinkpointIcons.World.DestinationGuide,
                    title = stringResource(WorldToolsR.string.hop_itinerary_no_stops_title),
                    message = stringResource(WorldToolsR.string.hop_itinerary_no_stops_hint),
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hop_itinerary_stops_empty_${itinerary.id}"),
                )
            } else {
                itinerary.stops.forEachIndexed { stopIndex, stop ->
                    HopItineraryStopRow(
                        stop = stop,
                        index = stopIndex,
                        totalStops = itinerary.stops.size,
                        canTeleport = canTeleport,
                        onToggleVisited = { onToggleStopVisited(stop.id) },
                        onTeleport = { onTeleportToStop(stop.id) },
                        onMoveUp = { onMoveStop(stop.id, -1) },
                        onMoveDown = { onMoveStop(stop.id, 1) },
                        onRemove = { onRemoveStop(stop.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HopItineraryStopRow(
    stop: HopItineraryStop,
    index: Int,
    totalStops: Int,
    canTeleport: Boolean,
    onToggleVisited: () -> Unit,
    onTeleport: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isVisited = stop.status == HopStopStatus.VISITED
    val isDeferred = stop.status == HopStopStatus.DEFERRED
    var stopMenuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hop_stop_row_${stop.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedIconButton(
            onClick = onToggleVisited,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("hop_stop_toggle_visited_${stop.id}"),
        ) {
            Icon(
                imageVector = when {
                    isVisited -> LinkpointIcons.Action.SelectChecked
                    isDeferred -> LinkpointIcons.Status.PresenceAway
                    else -> LinkpointIcons.Action.SelectUnchecked
                },
                contentDescription = stringResource(
                    if (isVisited) {
                        WorldToolsR.string.hop_itinerary_mark_unvisited_cd
                    } else {
                        WorldToolsR.string.hop_itinerary_mark_visited_cd
                    },
                    stop.title,
                ),
                tint = when {
                    isVisited -> cs.primary
                    isDeferred -> cs.secondary
                    else -> cs.onSurfaceVariant
                },
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${index + 1}. ${stop.title}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                textDecoration = if (isVisited) TextDecoration.LineThrough else TextDecoration.None,
                color = if (isVisited) cs.onSurfaceVariant else cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = buildString {
                append("${stop.regionName} (${stop.x}, ${stop.y}, ${stop.z})")
                if (isDeferred) {
                    append(" · ")
                    append(stringResource(WorldToolsR.string.hop_itinerary_stop_deferred_tag))
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (isDeferred) cs.secondary else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        ThemedIconButton(
            onClick = onTeleport,
            enabled = canTeleport,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("hop_stop_teleport_${stop.id}"),
        ) {
            val stateTokens = rememberThemedControlStateTokens()
            Icon(
                imageVector = LinkpointIcons.World.Compass,
                contentDescription = stringResource(WorldToolsR.string.hop_itinerary_teleport_stop_cd, stop.title),
                tint = if (canTeleport) cs.primary else stateTokens.iconButtonDisabledContentColor,
            )
        }

        Box {
            ThemedIconButton(
                onClick = { stopMenuExpanded = true },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("hop_stop_more_${stop.id}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = stringResource(WorldToolsR.string.hop_itinerary_stop_actions_cd, stop.title),
                    tint = cs.onSurfaceVariant,
                )
            }
            ThemedDropdownMenu(
                expanded = stopMenuExpanded,
                onDismissRequest = { stopMenuExpanded = false },
            ) {
                val contentCs = MaterialTheme.colorScheme
                if (index > 0) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_move_up)) },
                        leadingIcon = { Icon(LinkpointIcons.Nav.ArrowUpward, contentDescription = null) },
                        onClick = {
                            stopMenuExpanded = false
                            onMoveUp()
                        },
                    )
                }
                if (index < totalStops - 1) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_move_down)) },
                        leadingIcon = { Icon(LinkpointIcons.Nav.ArrowDownward, contentDescription = null) },
                        onClick = {
                            stopMenuExpanded = false
                            onMoveDown()
                        },
                    )
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(WorldToolsR.string.hop_itinerary_action_remove_stop)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Trash, contentDescription = null, tint = contentCs.error) },
                    modifier = Modifier.testTag("hop_stop_remove_action_${stop.id}"),
                    onClick = {
                        stopMenuExpanded = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun HopItineraryNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("hop_itinerary_name_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.trim().isNotEmpty(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("hop_itinerary_name_confirm"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = name,
            onValueChange = { name = it.take(80) },
            label = { Text(stringResource(WorldToolsR.string.hop_itinerary_name_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("hop_itinerary_name_input"),
        )
    }
}

@Composable
private fun HopItineraryImportDialog(
    onDismiss: () -> Unit,
    onScanQr: () -> Unit,
    onImportRawText: (String) -> Boolean,
) {
    var rawText by rememberSaveable { mutableStateOf("") }
    var errorMsg by rememberSaveable { mutableStateOf<String?>(null) }
    val invalidMsg = stringResource(WorldToolsR.string.hop_itinerary_import_invalid)

    ThemedDialog(
        title = stringResource(WorldToolsR.string.hop_itinerary_import_dialog_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("hop_itinerary_import_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (!onImportRawText(rawText)) {
                        errorMsg = invalidMsg
                    }
                },
                enabled = rawText.isNotBlank(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("hop_itinerary_import_confirm"),
            ) {
                Text(stringResource(WorldToolsR.string.hop_itinerary_import_confirm))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedButton(
                onClick = onScanQr,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("hop_itinerary_import_scan_qr"),
            ) {
                Icon(LinkpointIcons.Action.QrScan, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(WorldToolsR.string.hop_itinerary_import_scan_qr))
            }
            ThemedTextField(
                value = rawText,
                onValueChange = {
                    rawText = it
                    errorMsg = null
                },
                label = { Text(stringResource(WorldToolsR.string.hop_itinerary_import_input_label)) },
                isError = errorMsg != null,
                errorMessage = errorMsg,
                singleLine = false,
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hop_itinerary_import_input"),
            )
        }
    }
}
