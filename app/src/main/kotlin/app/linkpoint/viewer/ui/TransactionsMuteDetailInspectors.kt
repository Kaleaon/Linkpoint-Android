package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.viewer.LindenLedgerController
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Collects [LindenLedgerController.ledgerEntries] while binding the panel open/close lifecycle so
 * disk hydration triggers on demand and aggressive memory trims preserve the open panel.
 */
@Composable
internal fun rememberHydratedLindenLedgerEntries(
    ledger: LindenLedgerController,
): State<List<PaymentNotice>> {
    DisposableEffect(ledger) {
        ledger.onPanelOpened()
        onDispose { ledger.onPanelClosed() }
    }
    return ledger.ledgerEntries.collectAsStateWithLifecycle()
}

/**
 * Transactions and mute-list detail inspectors, extracted verbatim from
 * NonWorldDetailInspectors.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 */
@Composable
internal fun TransactionsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val balance by host.session.balance.collectAsStateWithLifecycle()
    val notices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val privacy = rememberDetailInspectorPrivacyPolicy(host)
    val redactedResidentLabel = stringResource(R.string.social_people_radar_legend_resident)

    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    LaunchedEffect(notices) {
        selectionState.pruneStaleTransaction(notices)
    }

    val selectedId = selectionState.selectedTransactionId
    val selected = remember(notices, selectedId) {
        selectedId?.let { id -> notices.firstOrNull { it.id == id } }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_transactions"),
    ) {
        if (selected == null) {
            val balanceText = balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback()
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_transactions),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_balance) to balanceText,
                    stringResource(R.string.split_detail_label_transactions) to LocaleFormatters.formatInteger(notices.size),
                ),
            )
            return@Column
        }

        val receiptLabels = rememberReceiptLabels()
        val residentId = selected.targetId?.takeIf { selected.isResident }
        val displayCounterpartyName = if (selected.isResident) {
            privacy.redactResidentName(
                rawName = selected.targetName,
                avatarId = residentId,
                fallback = redactedResidentLabel,
            )
        } else {
            selected.targetName.ifBlank { "—" }
        }
        val signedAmount = if (selected.direction == PaymentDirection.INCOMING) {
            LocaleFormatters.formatSignedLinden(selected.amount)
        } else {
            LocaleFormatters.formatSignedLinden(-selected.amount)
        }
        val receiptClipLabel = stringResource(R.string.transactions_receipt_clip_label)
        val detailsText = selected.description.ifBlank { selected.simulatorMessage }.ifBlank { "—" }
        val balanceAfterText = selected.balanceAfter?.let { LocaleFormatters.formatLinden(it) } ?: "—"

        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = displayCounterpartyName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_transaction_counterparty"),
                    )
                    Text(
                        text = signedAmount,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("detail_transaction_amount"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_status),
                        value = receiptLabels.statusLabel(selected.status),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_timestamp),
                        value = LocaleFormatters.formatLocalizedDateTime(selected.timestampMs),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_details),
                        value = detailsText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_balance_after),
                        value = balanceAfterText,
                    )
                    ReceiptCategoryOverrideSection(
                        notice = selected,
                        onSelectCategory = { chosen ->
                            scope.launch {
                                host.updateLindenTransactionCategory(selected.id, chosen)
                            }
                        },
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val summary = privacy.redactTransactionReceiptSummary(
                            counterpartyName = selected.targetName,
                            signedAmount = signedAmount,
                            detailsText = detailsText,
                            targetId = residentId,
                            isResident = selected.isResident,
                            residentFallback = redactedResidentLabel,
                        )
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(receiptClipLabel, summary).toClipEntry(),
                            )
                        }
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_transaction_copy_receipt"),
                ) {
                    Text(stringResource(R.string.transactions_receipt_copy))
                }
                if (residentId != null) {
                    if (privacy.canOpenProfile(residentId)) {
                        ThemedButton(
                            onClick = { host.openProfile(residentId, displayCounterpartyName) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_transaction_view_profile"),
                        ) {
                            Text(stringResource(R.string.transactions_action_view_profile))
                        }
                    }
                    ThemedButton(
                        onClick = { host.openPaymentModal(PaymentTarget.Resident(residentId, displayCounterpartyName)) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_transaction_pay_again"),
                    ) {
                        Text(stringResource(R.string.split_detail_action_pay_again))
                    }
                }
            }
        }
    }
}

@Composable
internal fun MuteListDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isConnectedState by rememberUpdatedState(isConnected)
    val mutes by host.session.muteList.collectAsStateWithLifecycle()
    val blacklist by host.assetBlacklist.collectAsStateWithLifecycle()
    val privacy = rememberDetailInspectorPrivacyPolicy(host)
    val hiddenLocationLabel = stringResource(R.string.shell_root_location_hidden)
    val redactedResidentLabel = stringResource(R.string.social_people_radar_legend_resident)

    LaunchedEffect(mutes, blacklist) {
        selectionState.pruneStaleMute(mutes, blacklist)
    }

    val selected = selectionState.selectedMuteEntry
    val clipLabel = stringResource(R.string.shell_more_block_uuid_clip_label)

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_mute_list"),
    ) {
        if (selected == null) {
            val residentCount = remember(mutes) {
                mutes.count { it.type == MuteType.AGENT || it.type == MuteType.BY_NAME }
            }
            val objectCount = remember(mutes) {
                mutes.count { it.type == MuteType.OBJECT }
            }
            val soundCount = remember(blacklist) {
                blacklist.temporaryEntries.count { it.type == AssetBlacklistType.SOUND } +
                    blacklist.permanentEntries.count { it.type == AssetBlacklistType.SOUND }
            }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_mute_list),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_blocked_residents) to LocaleFormatters.formatInteger(residentCount),
                    stringResource(R.string.split_detail_label_blocked_objects) to LocaleFormatters.formatInteger(objectCount),
                    stringResource(R.string.split_detail_label_blocked_sounds) to LocaleFormatters.formatInteger(soundCount),
                ),
            )
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            when (selected) {
                is MuteDetailSelection.Mute -> {
                    val liveEntry = mutes.firstOrNull {
                        it.id == selected.id && it.name == selected.name && it.type == selected.type
                    }
                    val isResidentMute = selected.type == MuteType.AGENT || selected.type == MuteType.BY_NAME
                    val residentMuteId = selected.id.takeIf {
                        selected.type == MuteType.AGENT && it != MuteListCodec.NULL_UUID
                    }
                    val muteAgentId = residentMuteId?.takeIf {
                        (liveEntry?.name ?: selected.name).isBlank() && privacy.canShowNameFor(it)
                    }
                    val knownNames = rememberResolvedAgentNames(host, muteAgentId)
                    val rawDisplayName = (liveEntry?.name ?: selected.name).ifBlank {
                        knownNames.resolveAgentName(selected.id)
                    }
                    val displayName = if (isResidentMute) {
                        privacy.redactResidentName(
                            rawName = rawDisplayName,
                            avatarId = residentMuteId,
                            fallback = redactedResidentLabel,
                        )
                    } else {
                        rawDisplayName
                    }
                    val showUuid = privacy.canShowMuteUuid(selected.type, selected.id)
                    val entryFlags = liveEntry?.flags ?: MuteFlags.DEFAULT
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("detail_mute_name"),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_type),
                                value = stringResource(selected.type.labelRes()),
                            )
                            if (showUuid) {
                                DetailMetadataRow(
                                    label = stringResource(R.string.inventory_properties_item_uuid),
                                    value = selected.id.toString(),
                                )
                            }
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_flags),
                                value = LocaleFormatters.formatInteger(entryFlags),
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = {
                                if (!isConnected) return@ThemedButton
                                val entrySnapshot = liveEntry
                                if (entrySnapshot == null) {
                                    selectionState.clearMuteSelection()
                                    return@ThemedButton
                                }
                                val isolatedName = LocaleFormatters.isolateBidi(displayName)
                                try {
                                    host.session.unmuteEntry(entrySnapshot)
                                    selectionState.clearMuteSelection()
                                    actionCoordinator.showUndo(
                                        message = ctx.getString(
                                            R.string.split_detail_mute_unblocked_notice,
                                            isolatedName,
                                        ),
                                        undoLabel = ctx.getString(R.string.shell_undo_action),
                                        clearOnNullSelection = false,
                                    ) {
                                        if (!isConnectedState) return@showUndo
                                        try {
                                            host.session.muteEntity(
                                                id = entrySnapshot.id,
                                                name = entrySnapshot.name,
                                                isObject = entrySnapshot.type == MuteType.OBJECT,
                                                flags = entrySnapshot.flags,
                                                muteType = entrySnapshot.type,
                                            )
                                            selectionState.selectMuteEntry(entrySnapshot)
                                            actionCoordinator.showStatus(
                                                message = ctx.getString(
                                                    R.string.split_detail_mute_restored_notice,
                                                    isolatedName,
                                                ),
                                                tone = DetailInspectorStatusTone.SUCCESS,
                                                preserveAcrossNextSelectionChange = true,
                                            )
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            actionCoordinator.showError(
                                                e.toUserFacingError(
                                                    ctx,
                                                    fallbackMessage = ctx.getString(
                                                        R.string.split_detail_mute_restore_failed,
                                                        isolatedName,
                                                    ),
                                                ),
                                                clearOnNullSelection = false,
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
                                                R.string.split_detail_mute_unblock_failed,
                                                isolatedName,
                                            ),
                                        ),
                                    )
                                }
                            },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_unblock"),
                        ) {
                            Text(stringResource(R.string.shell_more_unblock))
                        }
                        if (showUuid) {
                            ThemedButton(
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(
                                            ClipData.newPlainText(clipLabel, selected.id.toString()).toClipEntry(),
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_mute_action_copy_uuid"),
                            ) {
                                Text(stringResource(R.string.commerce_upload_copy_uuid))
                            }
                        }
                    }
                }

                is MuteDetailSelection.Sound -> {
                    val entries = if (selected.isPermanent) blacklist.permanentEntries else blacklist.temporaryEntries
                    val liveSound = entries.firstOrNull {
                        it.type == AssetBlacklistType.SOUND && it.id == selected.id
                    }
                    val displayName = liveSound?.name?.ifBlank { "—" } ?: "—"
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("detail_mute_name"),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_type),
                                value = stringResource(R.string.split_detail_label_blocked_sounds),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.inventory_properties_asset_uuid),
                                value = selected.id.toString(),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_region),
                                value = privacy.redactRegionName(
                                    rawRegionName = liveSound?.regionName,
                                    hiddenFallback = hiddenLocationLabel,
                                ),
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = {
                                val soundSnapshot = liveSound
                                val soundId = selected.id
                                val isPermanent = selected.isPermanent
                                val soundName = soundSnapshot?.name.orEmpty()
                                val soundType = soundSnapshot?.type ?: AssetBlacklistType.SOUND
                                val isolatedName = LocaleFormatters.isolateBidi(displayName)
                                val removed = host.removeFromAssetBlacklist(soundId)
                                selectionState.clearMuteSelection()
                                if (removed) {
                                    actionCoordinator.showUndo(
                                        message = ctx.getString(
                                            R.string.split_detail_mute_unblocked_notice,
                                            isolatedName,
                                        ),
                                        undoLabel = ctx.getString(R.string.shell_undo_action),
                                        clearOnNullSelection = false,
                                    ) {
                                        val restored = if (isPermanent) {
                                            host.derenderPermanent(
                                                id = soundId,
                                                name = soundName,
                                                type = soundType,
                                            )
                                        } else {
                                            host.derenderTemporary(
                                                id = soundId,
                                                name = soundName,
                                                type = soundType,
                                            )
                                        }
                                        if (restored) {
                                            selectionState.selectBlockedSound(
                                                soundId = soundId,
                                                isPermanent = isPermanent,
                                            )
                                            actionCoordinator.showStatus(
                                                message = ctx.getString(
                                                    R.string.split_detail_mute_restored_notice,
                                                    isolatedName,
                                                ),
                                                tone = DetailInspectorStatusTone.SUCCESS,
                                                preserveAcrossNextSelectionChange = true,
                                            )
                                        } else {
                                            actionCoordinator.showError(
                                                ctx.getString(
                                                    R.string.split_detail_mute_restore_failed,
                                                    isolatedName,
                                                ),
                                                clearOnNullSelection = false,
                                            )
                                        }
                                    }
                                }
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_unblock"),
                        ) {
                            Text(stringResource(R.string.group_mute_option_unmute))
                        }
                        ThemedButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipData.newPlainText(clipLabel, selected.id.toString()).toClipEntry(),
                                    )
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_copy_uuid"),
                        ) {
                            Text(stringResource(R.string.commerce_upload_copy_uuid))
                        }
                    }
                }
            }
        }
    }
}
