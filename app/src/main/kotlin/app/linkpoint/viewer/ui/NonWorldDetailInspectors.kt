package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
private fun DetailMetadataRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(0.38f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value.ifBlank { "—" },
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            modifier = Modifier.weight(0.62f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailEmptySummaryCard(
    message: String,
    metrics: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("detail_inspector_empty"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                if (metrics.isNotEmpty()) {
                    ThemedHorizontalDivider()
                    metrics.forEach { (label, value) ->
                        DetailMetadataRow(label = label, value = value)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val chat by host.session.chat.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val thread = selectionState.selectedChatThread
    var replyDraft by rememberSaveable { mutableStateOf("") }

    val threadTitle = when (thread) {
        ChatDetailSelection.Local -> stringResource(R.string.inbound_share_dest_local_chat)
        is ChatDetailSelection.Im -> thread.peerName.ifBlank { "—" }
        is ChatDetailSelection.Conference -> thread.name.ifBlank { "—" }
        is ChatDetailSelection.Group -> thread.groupName.ifBlank { "—" }
    }

    val recentMessages = remember(chat, thread) {
        chat.filter { entry ->
            when (thread) {
                ChatDetailSelection.Local -> entry.kind == ChatKind.LOCAL || entry.kind == ChatKind.OBJECT_IM
                is ChatDetailSelection.Im -> entry.kind == ChatKind.IM && entry.sessionId == thread.peerId
                is ChatDetailSelection.Conference -> entry.kind == ChatKind.IM && entry.sessionId == thread.sessionId
                is ChatDetailSelection.Group -> entry.kind == ChatKind.IM && entry.sessionId == thread.groupId
            }
        }.takeLast(8)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_chat"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = threadTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_chat_thread_title"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_region),
                        value = region?.name ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_share_tab_nearby),
                        value = LocaleFormatters.formatInteger(nearby.size),
                    )
                }
            }
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    if (recentMessages.isEmpty()) {
                        Text(
                            text = stringResource(R.string.split_detail_chat_no_messages),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        recentMessages.forEach { msg ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                            ) {
                                Text(
                                    text = msg.fromName.ifBlank { "—" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = msg.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedTextField(
                value = replyDraft,
                onValueChange = { replyDraft = it },
                placeholder = { Text(stringResource(R.string.split_detail_chat_reply_hint)) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("detail_chat_reply_input"),
            )
            ThemedButton(
                onClick = {
                    val text = replyDraft.trim()
                    if (text.isNotEmpty() && isConnected) {
                        when (thread) {
                            ChatDetailSelection.Local -> host.session.sendChat(text)

                            is ChatDetailSelection.Im -> host.session.sendInstantMessage(
                                toId = thread.peerId,
                                text = text,
                                peerName = thread.peerName,
                            )

                            is ChatDetailSelection.Conference -> host.session.sendConferenceChat(
                                conferenceSessionId = thread.sessionId,
                                text = text,
                            )

                            is ChatDetailSelection.Group -> host.session.sendGroupChat(
                                groupId = thread.groupId,
                                text = text,
                            )
                        }
                        replyDraft = ""
                    }
                },
                enabled = isConnected && replyDraft.isNotBlank(),
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_chat_reply_send"),
            ) {
                Text(stringResource(R.string.quick_reply_send))
            }
        }
    }
}

@Composable
internal fun InventoryDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val scope = rememberCoroutineScope()

    LaunchedEffect(inv) {
        selectionState.pruneStaleInventory(inv)
    }

    val selectedId = selectionState.selectedInventoryItemId
    val selectedItem = remember(inv, selectedId) {
        selectedId?.let { inv.findItem(it) }
    }

    var isRenaming by remember(selectedId) { mutableStateOf(false) }
    var renameDraft by remember(selectedId) { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_inventory"),
    ) {
        if (selectedItem == null) {
            val totalItems = remember(inv) { inv.items.values.sumOf { it.size } }
            val wornCount = remember(wornWearables, wornAttachmentIds) {
                wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
            }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_inventory),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_folders) to LocaleFormatters.formatInteger(inv.folders.size),
                    stringResource(R.string.split_detail_label_items) to LocaleFormatters.formatInteger(totalItems),
                    stringResource(R.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
                ),
            )
            return@Column
        }

        val resolved = remember(inv, selectedItem) { inv.resolveItem(selectedItem) }
        val creatorName = remember(resolved.creatorId) {
            if (resolved.creatorId == UUID(0L, 0L)) "—" else host.session.knownName(resolved.creatorId) ?: resolved.creatorId.toString()
        }
        val acquiredText = remember(resolved.creationDate) {
            if (resolved.creationDate > 0) {
                LocaleFormatters.formatLocalizedDateTime(resolved.creationDate.toLong() * 1000L)
            } else {
                "—"
            }
        }
        val permLabels = buildList {
            if (resolved.canModify) add(stringResource(R.string.inventory_properties_perm_modify))
            if (resolved.canCopy) add(stringResource(R.string.inventory_properties_perm_copy))
            if (resolved.canTransfer) add(stringResource(R.string.inventory_properties_perm_transfer))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = resolved.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_inventory_item_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_type),
                        value = InventoryActionLogic.assetTypeLabel(resolved.assetType, ctx),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_creator),
                        value = creatorName,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_acquired),
                        value = acquiredText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_owner_perms),
                        value = permLabels.joinToString(", ").ifBlank { "—" },
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_description),
                        value = resolved.description.ifBlank { "—" },
                    )
                }
            }

            if (isRenaming) {
                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it },
                            label = { Text(stringResource(R.string.split_detail_rename_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("detail_inventory_rename_input"),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            ThemedButton(
                                onClick = {
                                    val trimmed = renameDraft.trim()
                                    if (trimmed.isNotEmpty() && isConnected) {
                                        scope.launch {
                                            try {
                                                host.session.renameInventoryItemAsync(selectedItem.id, trimmed)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                // Error surfaced via session state
                                            }
                                            isRenaming = false
                                        }
                                    }
                                },
                                enabled = isConnected && renameDraft.isNotBlank(),
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.outfits_save_in_place))
                            }
                            ThemedButton(
                                onClick = { isRenaming = false },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            val _ = host.session.wearItem(resolved, replace = false)
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_wear"),
                ) {
                    Text(stringResource(R.string.bom_wardrobe_action_wear))
                }
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            val _ = host.session.rezInventoryItem(resolved)
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_rez"),
                ) {
                    Text(stringResource(R.string.split_detail_action_rez))
                }
                ThemedButton(
                    onClick = {
                        renameDraft = selectedItem.name
                        isRenaming = true
                    },
                    enabled = isConnected && !selectedItem.isLink,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_rename"),
                ) {
                    Text(stringResource(R.string.outfits_action_rename))
                }
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            scope.launch {
                                try {
                                    host.session.trashInventoryItemAsync(selectedItem.id)
                                    selectionState.selectInventoryItemId(null)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Error surfaced via session state
                                }
                            }
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_trash"),
                ) {
                    Text(stringResource(R.string.inventory_bulk_delete_confirm), color = cs.error)
                }
            }
        }
    }
}

@Composable
internal fun OutfitsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val scope = rememberCoroutineScope()

    LaunchedEffect(inv) {
        selectionState.pruneStaleInventory(inv)
    }

    val folderId = selectionState.selectedOutfitFolderId
    val folder = remember(inv, folderId) { folderId?.let { inv.folders[it] } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_outfits"),
    ) {
        if (folder == null) {
            val wornCount = remember(wornWearables, wornAttachmentIds) {
                wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
            }
            val myOutfitsId = host.session.myOutfitsFolderId()
            val savedCount = remember(inv, myOutfitsId) {
                myOutfitsId?.let { inv.children(it).size } ?: 0
            }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_outfits),
                metrics = listOf(
                    stringResource(R.string.tab_outfits) to LocaleFormatters.formatInteger(savedCount),
                    stringResource(R.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
                ),
            )
            return@Column
        }

        val items = remember(inv, folder.id) {
            inv.items[folder.id].orEmpty().filter { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
        }
        val isPinned = folder.id in pinnedIds
        val tags = outfitTagsByFolder[folder.id].orEmpty()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = folder.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_outfit_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_items),
                        value = LocaleFormatters.formatInteger(items.size),
                    )
                    if (tags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            tags.forEach { tag ->
                                ThemedStatusBadge(
                                    label = tag.formatted,
                                    tone = StatusBadgeTone.PRIMARY,
                                )
                            }
                        }
                    }
                    if (items.isNotEmpty()) {
                        ThemedHorizontalDivider()
                        items.take(8).forEach { entry ->
                            val resolved = inv.resolveItem(entry)
                            Text(
                                text = resolved.name.ifBlank { entry.name.ifBlank { "—" } },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            scope.launch {
                                val _ = host.session.wearOutfitFolderResult(folder.id, replace = true)
                            }
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_wear"),
                ) {
                    Text(stringResource(R.string.bom_wardrobe_action_wear))
                }
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            scope.launch {
                                val _ = host.session.wearOutfitFolderResult(folder.id, replace = false)
                            }
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_add"),
                ) {
                    Text(stringResource(R.string.settings_land_experiences_add_item_action))
                }
                ThemedButton(
                    onClick = { val _ = host.togglePinnedOutfit(folder.id) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_pin"),
                ) {
                    Text(
                        stringResource(
                            if (isPinned) R.string.split_detail_action_unpin else R.string.split_detail_action_pin,
                        ),
                    )
                }
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            scope.launch {
                                val _ = host.session.removeOutfitFolderResult(folder.id)
                            }
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_remove"),
                ) {
                    Text(stringResource(R.string.settings_land_experiences_remove))
                }
            }
        }
    }
}

@Composable
internal fun ObjectsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val connState by host.session.state.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val sceneRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED

    LaunchedEffect(sceneRevision) {
        selectionState.pruneStaleObject(host.session.scene)
    }

    val selected = selectionState.selectedObjectSnapshot

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_objects"),
    ) {
        if (selected == null) {
            val objectCount = remember(sceneRevision) { host.session.scene.size }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_objects),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_nearby_objects) to LocaleFormatters.formatInteger(objectCount),
                    stringResource(R.string.tab_parcel) to (parcel?.name?.ifBlank { "—" } ?: "—"),
                ),
            )
            return@Column
        }

        val posText = "${LocaleFormatters.formatInteger(selected.worldPos.x.toInt())}, " +
            "${LocaleFormatters.formatInteger(selected.worldPos.y.toInt())}, " +
            LocaleFormatters.formatInteger(selected.worldPos.z.toInt())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = selected.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_object_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_owner),
                        value = selected.ownerName ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_creator),
                        value = selected.creatorName ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_distance),
                        value = LocaleFormatters.formatMeters(selected.distanceMeters),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_position),
                        value = posText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_prims),
                        value = LocaleFormatters.formatInteger(selected.landImpact ?: selected.primCount),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_description),
                        value = selected.description?.ifBlank { "—" } ?: "—",
                    )
                }
            }

            val selectedFullId = selected.fullId
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            val _ = host.session.touchObject(
                                selected.localId,
                                0,
                                selected.worldPos,
                                Vec3.ZERO,
                                Vec3.ZERO,
                            )
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_object_action_touch"),
                ) {
                    Text(stringResource(R.string.world_action_touch_fallback))
                }
                if (selectedFullId != null) {
                    ThemedButton(
                        onClick = {
                            if (isConnected) {
                                val _ = host.session.sitOn(selectedFullId)
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_sit"),
                    ) {
                        Text(stringResource(R.string.world_area_search_action_sit))
                    }
                }
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            host.session.takeObject(selected.localId)
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_object_action_take"),
                ) {
                    Text(stringResource(R.string.world_action_take_chip))
                }
                if (selectedFullId != null) {
                    ThemedButton(
                        onClick = {
                            host.session.muteEntity(
                                id = selectedFullId,
                                name = selected.name,
                                isObject = true,
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_mute"),
                    ) {
                        Text(stringResource(R.string.group_mute_chip_label))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ParcelDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val audioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val objectOwners by host.session.parcelObjectOwners.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_parcel"),
    ) {
        val currentParcel = parcel
        if (currentParcel == null) {
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_parcel),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_region) to (region?.name ?: "—"),
                ),
            )
            return@Column
        }

        val ownerText = remember(currentParcel.ownerId) {
            currentParcel.ownerId?.let { host.session.knownName(it) ?: it.toString() } ?: "—"
        }
        val primText = remember(currentParcel.totalPrims, currentParcel.maxPrims) {
            val used = currentParcel.totalPrims?.let { LocaleFormatters.formatInteger(it) } ?: "—"
            val cap = currentParcel.maxPrims?.let { LocaleFormatters.formatInteger(it) } ?: "—"
            "$used / $cap"
        }
        val audioStreamText = when {
            currentParcel.obscureMusic -> stringResource(R.string.parcel_audio_url_hidden)
            currentParcel.musicUrl.isNotBlank() -> currentParcel.musicUrl
            else -> stringResource(R.string.parcel_audio_no_stream)
        }
        val flagBadges = buildList {
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_FLY) != 0L) {
                add(stringResource(R.string.world_parcel_flag_allow_fly))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L) {
                add(stringResource(R.string.world_parcel_flag_create_objects))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS) != 0L) {
                add(stringResource(R.string.world_parcel_flag_allow_other_scripts))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L) {
                add(stringResource(R.string.world_parcel_flag_allow_voice_chat))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.RESTRICT_PUSHOBJECT) != 0L) {
                add(stringResource(R.string.world_parcel_flag_restrict_pushobject))
            }
        }
        val selectedOwner = selectionState.selectedParcelObjectOwnerId?.let { ownerId ->
            objectOwners.firstOrNull { it.ownerId == ownerId }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = currentParcel.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_parcel_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_owner),
                        value = ownerText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_area),
                        value = "${LocaleFormatters.formatInteger(currentParcel.areaSqm)} m²",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_prims),
                        value = primText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.parcel_audio_stream_card_title),
                        value = audioStreamText,
                    )
                    if (currentParcel.description.isNotBlank()) {
                        DetailMetadataRow(
                            label = stringResource(R.string.inventory_properties_description),
                            value = currentParcel.description,
                        )
                    }
                    if (selectedOwner != null) {
                        ThemedHorizontalDivider()
                        DetailMetadataRow(
                            label = stringResource(R.string.inventory_properties_owner),
                            value = host.session.knownName(selectedOwner.ownerId) ?: selectedOwner.ownerId.toString(),
                        )
                        DetailMetadataRow(
                            label = stringResource(R.string.split_detail_label_prims),
                            value = LocaleFormatters.formatInteger(selectedOwner.count),
                        )
                    }
                    if (flagBadges.isNotEmpty()) {
                        ThemedHorizontalDivider()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            flagBadges.forEach { flagLabel ->
                                ThemedStatusBadge(
                                    label = flagLabel,
                                    tone = StatusBadgeTone.PRIMARY,
                                )
                            }
                        }
                    }
                }
            }

            if (currentParcel.musicUrl.isNotBlank()) {
                val isMusicPlaying = audioState.music == StreamStatus.PLAYING || audioState.music == StreamStatus.PREPARING
                ThemedButton(
                    onClick = { host.parcelAudio.togglePlayPause() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_parcel_audio_toggle"),
                ) {
                    Text(
                        stringResource(
                            if (isMusicPlaying) R.string.parcel_audio_stop else R.string.parcel_audio_play,
                        ),
                    )
                }
            }
        }
    }
}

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
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = selected.targetName.ifBlank { "—" },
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
                        label = stringResource(R.string.transactions_receipt_status, ""),
                        value = selected.status.name,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_timestamp, ""),
                        value = LocaleFormatters.formatLocalizedDateTime(selected.timestampMs),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_details, ""),
                        value = detailsText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_balance_after, ""),
                        value = balanceAfterText,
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
                        val summary = "${selected.targetName} | $signedAmount | $detailsText"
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
                val residentId = selected.targetId?.takeIf { selected.isResident }
                if (residentId != null) {
                    ThemedButton(
                        onClick = { host.openProfile(residentId, selected.targetName) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_transaction_view_profile"),
                    ) {
                        Text(stringResource(R.string.transactions_action_view_profile))
                    }
                    ThemedButton(
                        onClick = { host.openPaymentModal(PaymentTarget.Resident(residentId, selected.targetName)) },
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
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val mutes by host.session.muteList.collectAsStateWithLifecycle()
    val blacklist by host.assetBlacklist.collectAsStateWithLifecycle()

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
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            when (selected) {
                is MuteDetailSelection.Mute -> {
                    val liveEntry = mutes.firstOrNull {
                        it.id == selected.id && it.name == selected.name && it.type == selected.type
                    }
                    val displayName = (liveEntry?.name ?: selected.name).ifBlank {
                        host.session.knownName(selected.id) ?: "—"
                    }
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
                            if (selected.id != MuteListCodec.NULL_UUID) {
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
                                if (liveEntry != null) {
                                    host.session.unmuteEntry(liveEntry)
                                }
                                selectionState.clearMuteSelection()
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_unblock"),
                        ) {
                            Text(stringResource(R.string.shell_more_unblock))
                        }
                        if (selected.id != MuteListCodec.NULL_UUID) {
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
                                value = liveSound?.regionName?.ifBlank { "—" } ?: "—",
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
                                val _ = host.removeFromAssetBlacklist(selected.id)
                                selectionState.clearMuteSelection()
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
