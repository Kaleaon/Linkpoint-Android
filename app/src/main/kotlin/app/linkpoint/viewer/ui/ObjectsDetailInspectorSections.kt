package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun canShowObjectDetailMuteAction(
    targetId: UUID?,
    isSelfAvatar: Boolean,
): Boolean = targetId != null && !isSelfAvatar

internal fun resolveObjectDetailMuteIsObject(isAvatar: Boolean): Boolean = !isAvatar

@Composable
internal fun ObjectsDetailActionRow(
    host: ViewerHost,
    selected: AreaSearchItem,
    selectedFullId: UUID?,
    targetFullId: UUID?,
    ownerId: UUID?,
    ownerName: String,
    displayName: String,
    liveWorldPos: Vec3,
    isConnected: Boolean,
    disconnectedMsg: String,
    canSitSelected: Boolean,
    isSelfAvatar: Boolean,
    isOwnerSelf: Boolean,
    isForSale: Boolean,
    salePrice: Int,
    saleType: Int,
    scripts: List<TaskInventoryItem>,
    actionCoordinator: DetailInspectorActionCoordinator,
    liveProps: ObjectInspectInfo? = null,
    canShowOwnerProfile: Boolean = true,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsEdit = if (!selected.isAvatar) {
        rememberRlvaAllowsEdit(host.session, rlvaEnabled, rlvaRestrictions, selected.localId, targetFullId)
    } else {
        true
    }
    val commerceRlva = rememberWorldCommerceRlvaUiState(host.session, rlvaEnabled, rlvaRestrictions)
    var derenderMenuExpanded by remember(selected.localId, targetFullId) {
        mutableStateOf(false)
    }
    var showBuySheet by remember(selected.localId, targetFullId) {
        mutableStateOf(false)
    }
    val isolatedObjectName = LocaleFormatters.isolateBidi(displayName)
    val isConnectedState by rememberUpdatedState(isConnected)
    val _ = saleType

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedButton(
            onClick = {
                if (isConnected) {
                    try {
                        val touched = host.session.touchObject(
                            selected.localId,
                            0,
                            liveWorldPos,
                            Vec3.ZERO,
                            Vec3.ZERO,
                        )
                        if (touched) {
                            actionCoordinator.showStatus(
                                message = ctx.getString(
                                    R.string.split_detail_object_touched_notice,
                                    isolatedObjectName,
                                ),
                                tone = DetailInspectorStatusTone.SUCCESS,
                            )
                        } else {
                            actionCoordinator.showError(
                                ctx.getString(
                                    R.string.split_detail_object_touch_failed,
                                    isolatedObjectName,
                                ),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        actionCoordinator.showError(
                            e.toUserFacingError(
                                ctx,
                                fallbackMessage = ctx.getString(
                                    R.string.split_detail_object_touch_failed,
                                    isolatedObjectName,
                                ),
                            ),
                        )
                    }
                }
            },
            enabled = isConnected,
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("detail_object_action_touch"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.world_action_touch_fallback))
        }
        if (selectedFullId != null && canSitSelected) {
            ThemedButton(
                onClick = {
                    if (isConnected) {
                        try {
                            val sat = host.session.sitOn(selectedFullId)
                            if (sat) {
                                actionCoordinator.showStatus(
                                    message = ctx.getString(
                                        R.string.split_detail_object_sat_notice,
                                        isolatedObjectName,
                                    ),
                                    tone = DetailInspectorStatusTone.SUCCESS,
                                )
                            } else {
                                actionCoordinator.showError(
                                    ctx.getString(
                                        R.string.split_detail_object_sit_failed,
                                        isolatedObjectName,
                                    ),
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionCoordinator.showError(
                                e.toUserFacingError(
                                    ctx,
                                    fallbackMessage = ctx.getString(
                                        R.string.split_detail_object_sit_failed,
                                        isolatedObjectName,
                                    ),
                                ),
                            )
                        }
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_sit"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_area_search_action_sit))
            }
        }
        if (isOwnerSelf) {
            ThemedButton(
                onClick = {
                    if (isConnected) {
                        actionCoordinator.requestConfirmation(
                            DetailInspectorConfirmation(
                                title = ctx.resources.getQuantityString(
                                    FeatureWorldToolsR.plurals.world_area_search_confirm_take_title,
                                    1,
                                    1,
                                ),
                                message = ctx.resources.getQuantityString(
                                    FeatureWorldToolsR.plurals.world_area_search_confirm_take_message,
                                    1,
                                    1,
                                ),
                                confirmLabel = ctx.getString(FeatureWorldToolsR.string.world_action_take_chip),
                                onConfirm = {
                                    if (host.session.state.value != ConnectionState.CONNECTED) {
                                        actionCoordinator.showError(disconnectedMsg)
                                        return@DetailInspectorConfirmation
                                    }
                                    try {
                                        val taken = host.session.takeObject(selected.localId)
                                        if (taken) {
                                            actionCoordinator.showStatus(
                                                message = ctx.getString(
                                                    R.string.split_detail_object_take_requested_notice,
                                                    isolatedObjectName,
                                                ),
                                                tone = DetailInspectorStatusTone.INFO,
                                            )
                                        } else {
                                            actionCoordinator.showError(
                                                ctx.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted),
                                            )
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        actionCoordinator.showError(
                                            e.toUserFacingError(
                                                ctx,
                                                fallbackMessage = ctx.getString(
                                                    R.string.split_detail_object_take_failed,
                                                    isolatedObjectName,
                                                ),
                                            ),
                                        )
                                    }
                                },
                            ),
                        )
                    }
                },
                enabled = isConnected && rlvaAllowsEdit,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_take"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_action_take_chip))
            }
        }
        if (targetFullId != null && !isSelfAvatar) {
            ThemedButton(
                onClick = {
                    ObjectInspectorActions.openPaymentModal(
                        host = host,
                        targetId = targetFullId,
                        displayName = displayName,
                        localId = selected.localId,
                        isAvatar = selected.isAvatar,
                        ownerId = ownerId,
                    )
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_pay"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_area_search_action_pay))
            }
        }
        if (isForSale) {
            val buyLabel = stringResource(
                FeatureWorldToolsR.string.commerce_area_search_buy_price,
                LocaleFormatters.formatLinden(salePrice),
            )
            val rlvaBuyBlockedFallback = stringResource(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)
            // ui-audio-modal-intentional: suppresses tap audio when opening buy sheet while keeping tap audio on blocked/error branch
            ThemedButton(
                onClick = {
                    if (!isConnected) {
                        actionCoordinator.showError(disconnectedMsg)
                    } else if (commerceRlva.buyBlockedByRlva) {
                        actionCoordinator.showError(commerceRlva.buyBlockedMessage ?: rlvaBuyBlockedFallback)
                    } else {
                        showBuySheet = true
                    }
                },
                enabled = isConnected,
                playInteractionSound = !isConnected || commerceRlva.buyBlockedByRlva,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_buy"),
            ) {
                Text(buyLabel)
            }
        }
        if (targetFullId != null && !selected.isAvatar) {
            ThemedButton(
                onClick = {
                    val runReset = {
                        val outcome = ObjectInspectorActions.resetScripts(
                            session = host.session,
                            context = ctx,
                            targetId = targetFullId,
                            scripts = scripts,
                            disconnectedMsg = disconnectedMsg,
                        )
                        actionCoordinator.showStatus(
                            message = outcome.message,
                            tone = if (outcome.isError) DetailInspectorStatusTone.ERROR else DetailInspectorStatusTone.INFO,
                        )
                    }
                    if (scripts.isEmpty()) {
                        runReset()
                    } else {
                        actionCoordinator.requestConfirmation(
                            DetailInspectorConfirmation(
                                title = ctx.getString(R.string.world_confirm_reset_scripts_title),
                                message = ctx.resources.getQuantityString(
                                    R.plurals.world_confirm_reset_scripts_message,
                                    scripts.size,
                                    displayName,
                                    scripts.size,
                                ),
                                confirmLabel = ctx.getString(FeatureWorldToolsR.string.world_inspector_action_reset_scripts),
                                onConfirm = runReset,
                            ),
                        )
                    }
                },
                enabled = isConnected && rlvaAllowsEdit,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_reset_scripts"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_inspector_action_reset_scripts))
            }
        }
        if (targetFullId != null && !isSelfAvatar) {
            Box {
                ThemedButton(
                    onClick = { derenderMenuExpanded = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_object_action_derender"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_inspector_action_derender))
                }
                ThemedDropdownMenu(
                    expanded = derenderMenuExpanded,
                    onDismissRequest = { derenderMenuExpanded = false },
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureWorldToolsR.string.world_action_derender_temp)) },
                        onClick = {
                            derenderMenuExpanded = false
                            ObjectInspectorActions.derenderTemporary(
                                host = host,
                                context = ctx,
                                targetId = targetFullId,
                                displayName = displayName,
                                isAvatar = selected.isAvatar,
                            )?.let { outcome ->
                                actionCoordinator.showStatus(
                                    message = outcome.message,
                                    tone = DetailInspectorStatusTone.INFO,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("detail_object_action_derender_temp"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureWorldToolsR.string.world_action_derender_perm), color = contentCs.error) },
                        onClick = {
                            derenderMenuExpanded = false
                            actionCoordinator.requestConfirmation(
                                DetailInspectorConfirmation(
                                    title = ctx.getString(FeatureWorldToolsR.string.world_confirm_derender_perm_title),
                                    message = ctx.getString(
                                        FeatureWorldToolsR.string.world_confirm_derender_perm_message,
                                        displayName,
                                    ),
                                    confirmLabel = ctx.getString(FeatureWorldToolsR.string.world_confirm_derender_perm_action),
                                    onConfirm = {
                                        ObjectInspectorActions.derenderPermanent(
                                            host = host,
                                            context = ctx,
                                            targetId = targetFullId,
                                            displayName = displayName,
                                            isAvatar = selected.isAvatar,
                                        )?.let { outcome ->
                                            actionCoordinator.showStatus(
                                                message = outcome.message,
                                                tone = DetailInspectorStatusTone.INFO,
                                            )
                                        }
                                    },
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("detail_object_action_derender_perm"),
                    )
                }
            }
        }
        ThemedButton(
            onClick = {
                ObjectInspectorActions.focusCamera(
                    host = host,
                    fallbackPosition = liveWorldPos,
                    localId = selected.localId,
                    fullId = targetFullId,
                    displayName = displayName,
                )
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("detail_object_action_focus"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.world_area_search_action_focus))
        }
        if (ownerId != null && canShowOwnerProfile) {
            ThemedButton(
                onClick = {
                    ObjectInspectorActions.openOwnerProfile(host, ownerId, ownerName)
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_owner_profile"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_area_search_action_owner_profile))
            }
        }
        if (canShowObjectDetailMuteAction(selectedFullId, isSelfAvatar)) {
            ThemedButton(
                onClick = {
                    if (isConnected) {
                        val muteId = selectedFullId ?: return@ThemedButton
                        val muteName = displayName.takeUnless { it == "—" } ?: selected.name
                        try {
                            host.session.muteEntity(
                                id = muteId,
                                name = muteName,
                                isObject = resolveObjectDetailMuteIsObject(selected.isAvatar),
                            )
                            actionCoordinator.showUndo(
                                message = ctx.getString(
                                    R.string.split_detail_object_muted_notice,
                                    isolatedObjectName,
                                ),
                                undoLabel = ctx.getString(UiComponentsR.string.shell_undo_action),
                            ) {
                                if (!isConnectedState) return@showUndo
                                try {
                                    host.session.unmuteEntity(
                                        id = muteId,
                                        name = muteName,
                                    )
                                    actionCoordinator.showStatus(
                                        message = ctx.getString(
                                            R.string.split_detail_object_unmuted_notice,
                                            isolatedObjectName,
                                        ),
                                        tone = DetailInspectorStatusTone.SUCCESS,
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionCoordinator.showError(
                                        e.toUserFacingError(
                                            ctx,
                                            fallbackMessage = ctx.getString(
                                                R.string.split_detail_object_unmute_failed,
                                                isolatedObjectName,
                                            ),
                                        ),
                                    )
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionCoordinator.showError(
                                e.toUserFacingError(
                                    ctx,
                                    fallbackMessage = ctx.getString(
                                        R.string.split_detail_object_mute_failed,
                                        isolatedObjectName,
                                    ),
                                ),
                            )
                        }
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_object_action_mute"),
            ) {
                Text(stringResource(UiComponentsR.string.group_mute_chip_label))
            }
        }
    }

    if (showBuySheet) {
        ObjectsDetailObjectBuyHost(
            host = host,
            localId = selected.localId,
            targetFullId = targetFullId,
            displayName = displayName,
            liveProps = liveProps,
            commerceRlva = commerceRlva,
            actionCoordinator = actionCoordinator,
            onDismiss = { showBuySheet = false },
        )
    }
}

@Composable
private fun ObjectsDetailObjectBuyHost(
    host: ViewerHost,
    localId: Long,
    targetFullId: UUID?,
    displayName: String,
    liveProps: ObjectInspectInfo?,
    commerceRlva: WorldCommerceRlvaUiState,
    actionCoordinator: DetailInspectorActionCoordinator,
    onDismiss: () -> Unit,
) {
    val observedProps by rememberScopedValueState(host.session.objectProperties, targetFullId)
    val buyProps = liveProps ?: observedProps ?: host.session.objectPropertiesFor(localId, targetFullId)
    val saleDetailsFailedMsg = stringResource(FeatureWorldToolsR.string.world_quick_buy_sale_details_failed, displayName)
    val notForSaleMsg = stringResource(FeatureWorldToolsR.string.world_quick_buy_not_for_sale, displayName)
    val rlvaBuyBlockedFallback = stringResource(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)

    LaunchedEffect(localId, targetFullId, buyProps, commerceRlva.buyBlockedByRlva) {
        if (commerceRlva.buyBlockedByRlva) {
            onDismiss()
            actionCoordinator.showError(commerceRlva.buyBlockedMessage ?: rlvaBuyBlockedFallback)
            return@LaunchedEffect
        }
        if (buyProps == null) {
            host.session.requestObjectProperties(localId, targetFullId, force = true)
            delay(5_000L)
            onDismiss()
            actionCoordinator.showError(saleDetailsFailedMsg)
        } else if (!buyProps.isForSale) {
            onDismiss()
            actionCoordinator.showError(notForSaleMsg)
        }
    }

    if (!commerceRlva.buyBlockedByRlva && buyProps != null && buyProps.isForSale) {
        ObjectBuySheet(
            host = host,
            localId = localId,
            props = buyProps,
            displayName = displayName,
            onDismiss = onDismiss,
            onPurchased = { message ->
                onDismiss()
                actionCoordinator.showOutcome(message = message, isError = false)
            },
        )
    }
}

@Composable
internal fun ObjectsDetailTaskInventoryCard(
    host: ViewerHost,
    localId: Long,
    isConnected: Boolean,
    taskInventoryState: TaskInventoryLoadState?,
    scripts: List<TaskInventoryItem>,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_object_task_inventory_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                title = {
                    Text(
                        text = stringResource(R.string.split_detail_object_task_inventory_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = {
                            if (isConnected) {
                                try {
                                    host.session.requestTaskInventory(localId)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionCoordinator.showError(e.toUserFacingError(ctx))
                                }
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_task_inventory_refresh"),
                    ) {
                        Text(stringResource(R.string.split_detail_object_task_inventory_refresh))
                    }
                },
            )
            when (taskInventoryState) {
                is TaskInventoryLoadState.Loading -> {
                    Text(
                        text = stringResource(R.string.split_detail_object_task_inventory_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }

                is TaskInventoryLoadState.Failed -> {
                    Text(
                        text = taskInventoryState.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                    )
                }

                is TaskInventoryLoadState.Loaded -> {
                    val taskItems = taskInventoryState.items
                    if (taskItems.isEmpty()) {
                        Text(
                            text = stringResource(R.string.split_detail_object_task_inventory_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    } else {
                        DetailMetadataRow(
                            label = stringResource(R.string.split_detail_label_items),
                            value = LocaleFormatters.formatInteger(taskItems.size),
                        )
                        DetailMetadataRow(
                            label = stringResource(FeatureWorldToolsR.string.world_inspector_script_count_label),
                            value = LocaleFormatters.formatInteger(scripts.size),
                        )
                        ThemedHorizontalDivider()
                        taskItems.take(8).forEach { taskItem ->
                            Text(
                                text = taskItem.name.ifBlank { "—" },
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                null -> {
                    Text(
                        text = stringResource(R.string.split_detail_object_task_inventory_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
